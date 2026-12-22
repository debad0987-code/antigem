package ai.antigem.data.agent.dsh

import android.app.Application
import android.util.Log
import ai.antigem.data.agent.queue.QueueDelivery
import ai.antigem.data.agent.queue.PendingMessage
import ai.antigem.data.agent.queue.QueueTurn
import ai.antigem.data.agent.AgentChatBackend
import ai.antigem.data.agent.RunningCommand
import ai.antigem.data.agent.RunningCommandKillScope
import ai.antigem.data.agent.canStop
import ai.antigem.data.agent.ChatSessionStore
import ai.antigem.data.agent.claude.isBridgeUnreachable
import ai.antigem.data.agent.opencode.a
import ai.antigem.data.agent.opencode.bool
import ai.antigem.data.agent.opencode.long
import ai.antigem.data.agent.opencode.o
import ai.antigem.data.agent.opencode.obj
import ai.antigem.data.agent.opencode.str
import ai.antigem.data.memory.MemoryPageTooLarge
import ai.antigem.data.remote.dto.AskQuestionResponseItemDto
import ai.antigem.domain.chat.BridgeEventCursor
import ai.antigem.domain.model.AgentKind
import ai.antigem.domain.model.AiModel
import ai.antigem.domain.model.ChatAttachment
import ai.antigem.domain.model.ChatMessage
import ai.antigem.domain.model.Conversation
import ai.antigem.domain.model.ModelFamily
import ai.antigem.domain.model.QueuedMessage
import ai.antigem.domain.model.ToolCall
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID
import ai.antigem.i18n.L

/** Whether DeepSeek Harness can be used, as the chat screen and the settings show it. */
enum class DshState(private val labelText: () -> String) {
    CHECKING({ L.agent.dshChatBackend.checking }),
    READY({ L.agent.dshChatBackend.ready }),
    NOT_INSTALLED({ L.agent.dshChatBackend.notInstalled }),
    DISABLED({ L.agent.dshChatBackend.turnedOffOnTheServer }),
    OUTDATED({ L.agent.dshChatBackend.serverUpdateNeeded }),
    OFFLINE({ L.agent.dshChatBackend.serverOffline }),
    ERROR({ "Error" });
    val label: String get() = labelText()

    /** Sending a message cannot work in this state. */
    val isBlocking get() = this == NOT_INSTALLED || this == DISABLED || this == OUTDATED || this == OFFLINE
}

/** A request dsh is waiting on: a question or an approval (answered through the bridge by [key]). */
data class DshPending(val key: String, val method: String, val params: JsonObject, val sessionId: String?) {
    val isQuestion get() = method == "user-question/ask"
    /** dsh's plan review (`exit_plan_mode`): shown in the approval panel with the plan, not as a question. */
    val planReview: JsonObject? get() = if (!isQuestion) null else
        params.a("questions")?.firstOrNull().obj()?.takeIf { it.o("intent").str("kind") == "plan-review" }
    val isPlanReview get() = planReview != null
    /** The tool call an approval (or a plan review) is for (null: dsh did not say). */
    val callId: String? get() = params.str("callId") ?: params.o("toolCall").str("callId") ?: planReview?.o("intent").str("callId")
    val toolName: String get() = params.str("toolName") ?: params.o("toolCall").str("name").orEmpty()
    val reason: String? get() = params.str("reason")
}

/**
 * DeepSeek Harness chat backend. The bridge runs one `dsh` (its SDK JSON-RPC app) for every dsh chat; this class lists
 * the chats (read from disk by the bridge, so before dsh starts), opens one page by page (`/transcript`), follows the
 * event stream (one WebSocket for all chats, replayed after a reconnect, plus the live typing), and sends prompts,
 * stops turns and answers questions and approvals. [DshTranscript] turns the open chat into the chat UI's messages.
 *
 * dsh starts on first use (11–16 s, ~300 MB) and the bridge stops it when it has been idle for a while: nothing here
 * starts it before a dsh chat is opened or written in.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DshChatBackend(
    private val application: Application,
    private val backendScope: CoroutineScope,
    private val store: ChatSessionStore,
    val prefs: DshPreferences,
    val client: DshBridgeClient = DshBridgeClient(),
    /** Model and effort picked in this backend become the defaults for new chats (false for Jarvis' own chats). */
    private val rememberChoices: Boolean = true,
    /** dsh's questions are answered "cancelled" at once (a chat nobody looks at: Jarvis asks through jarvis_ask). */
    private val skipQuestions: Boolean = false,
    /** Big tool results of a loaded page come as previews, read whole when their card is opened (the chat screen's chats only). */
    private val toolPreviews: Boolean = false
) : AgentChatBackend {

    override val kind = AgentKind.DSH
    private val jobs = DshCommands()
    override val runningCommands = jobs.commands

    private var jobLookup: Job? = null

    private fun refreshJobs(coalesce: Boolean = false) {
        jobLookup?.cancel()
        val id = attachedId ?: return
        jobLookup = backendScope.launch(worker) {
            // A burst of job events needs just one live snapshot, even for parallel commands.
            if (coalesce) delay(250)
            jobs.refresh(id, { id in running || transcript.isTurnActive }) { client.listJobs(id).getOrNull() }
        }
    }

    override suspend fun killRunningCommand(command: RunningCommand): Boolean = withContext(worker) {
        val id = command.conversationId
        if (attachedId != id || wantedId != id || !canStop(command, RunningCommandKillScope.COMMAND)) return@withContext false
        client.killJob(id, command.id).isSuccess.also { if (attachedId == id) refreshJobs() }
    }

    private val _conversations = MutableStateFlow<List<Conversation>>(emptyList())
    override val conversations: StateFlow<List<Conversation>> = _conversations.asStateFlow()
    override val currentConversation: StateFlow<Conversation?> = store.currentConversation.asStateFlow()
    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    override val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()
    private val _conversationError = MutableStateFlow<String?>(null)
    override val conversationError: StateFlow<String?> = _conversationError.asStateFlow()
    private val _isStreaming = MutableStateFlow(false)
    override val isStreaming: StateFlow<Boolean> = _isStreaming.asStateFlow()
    private val _queueTurn = MutableStateFlow<QueueTurn?>(null)
    override val queueTurn: StateFlow<QueueTurn?> = _queueTurn.asStateFlow()
    private val _isLoadingConversation = MutableStateFlow(false)
    override val isLoadingConversation: StateFlow<Boolean> = _isLoadingConversation.asStateFlow()

    /** A turn of the chat on screen is running (also while it waits for an answer). */
    val isCurrentChatActivelyRunning: StateFlow<Boolean> = _isStreaming.asStateFlow()

    private val _state = MutableStateFlow(DshState.CHECKING)
    val state: StateFlow<DshState> = _state.asStateFlow()
    private val _status = MutableStateFlow<DshStatus?>(null)
    /** The bridge's last status answer (install, versions, running, log). */
    val status: StateFlow<DshStatus?> = _status.asStateFlow()

    /** Keys, providers, MCP servers, browser access… (the bridge's config). */
    val settings = DshSettings(backendScope, client)

    private val _models = MutableStateFlow<List<DshModel>>(emptyList())
    /** Every provider's models as the running dsh lists them (empty until dsh ran once in this app session). */
    val models: StateFlow<List<DshModel>> = _models.asStateFlow()
    private val _availableModels = MutableStateFlow<List<AiModel>>(emptyList())
    val availableModels: StateFlow<List<AiModel>> = _availableModels.asStateFlow()
    private val _modelsError = MutableStateFlow<String?>(null)
    val modelsError: StateFlow<String?> = _modelsError.asStateFlow()
    private val _isRefreshingModels = MutableStateFlow(false)
    val isRefreshingModels: StateFlow<Boolean> = _isRefreshingModels.asStateFlow()
    private val _selectedModelId = MutableStateFlow(prefs.model.value)
    /** "provider/model" of the chat on screen (blank: dsh's default route). */
    val selectedModelId: StateFlow<String> = _selectedModelId.asStateFlow()
    private val _efforts = MutableStateFlow<List<String>>(emptyList())
    /** Reasoning efforts the selected model supports. */
    val efforts: StateFlow<List<String>> = _efforts.asStateFlow()
    private val _effort = MutableStateFlow(prefs.effort.value)
    /** Reasoning effort of the chat on screen (blank: the model's default). */
    val effort: StateFlow<String> = _effort.asStateFlow()

    private val _pendingApprovals = MutableStateFlow<List<DshPending>>(emptyList())
    /** Approvals the chat on screen waits on (questions are shown in the chat instead). */
    val pendingApprovals: StateFlow<List<DshPending>> = _pendingApprovals.asStateFlow()
    private val _queuedMessages = MutableStateFlow<List<QueuedMessage>>(emptyList())
    /** Messages written while the chat on screen was replying: sent one by one after it ("Send now": steered in). */
    val queuedMessages: StateFlow<List<QueuedMessage>> = _queuedMessages.asStateFlow()

    private val _planMode = MutableStateFlow(false)
    /** dsh's plan mode of the chat on screen (it plans and asks for a review before changing anything). */
    val planMode: StateFlow<Boolean> = _planMode.asStateFlow()
    private val _todos = MutableStateFlow<List<Pair<String, String>>>(emptyList())
    /** The chat's newest todo list: (text, pending | in_progress | completed). */
    val todos: StateFlow<List<Pair<String, String>>> = _todos.asStateFlow()
    private val _contextInfo = MutableStateFlow(DshTranscript.ContextInfo())
    /** What filled the context in the chat's last model request (tokens 0 when unknown). */
    val contextInfo: StateFlow<DshTranscript.ContextInfo> = _contextInfo.asStateFlow()

    private val _approvals = MutableStateFlow(DshApprovals())
    /** What every chat may do before it asks (the bridge's approvals.json). */
    val approvals: StateFlow<DshApprovals> = _approvals.asStateFlow()
    private val _approvalMode = MutableStateFlow(DshApprovals.ASK)
    /** The approval mode of the chat on screen ([DshApprovals.ASK], [DshApprovals.EDITS], [DshApprovals.FULL]). */
    val approvalMode: StateFlow<String> = _approvalMode.asStateFlow()

    /** The bridge is starting dsh (10–30 s): the prompt waiting for it says so. */
    @Volatile private var serverStarting = false
    /** dsh just started: the line stays until the model answers, at most until then (its first request is slow too). */
    @Volatile private var startLineUntil = 0L

    /** dsh is up (or did not start): the starting line stays for a few more seconds unless the model answers first. */
    private fun serverStarted() {
        if (!serverStarting) return
        serverStarting = false
        startLineUntil = System.currentTimeMillis() + START_LINE_LINGER_MS
        backendScope.launch(worker) {
            delay(START_LINE_LINGER_MS + 50)
            emitNow()
        }
    }

    private val _slashCommands = MutableStateFlow(BUILTIN_COMMANDS)
    /** dsh's commands and the app's, for the "/" menu of a dsh chat. */
    val slashCommands: StateFlow<List<ai.antigem.data.remote.SlashCommandItem>> = _slashCommands.asStateFlow()

    private val _cliJob = MutableStateFlow<DshCliJob?>(null)
    /** The last install / update / remove of dsh started from the app. */
    val cliJob: StateFlow<DshCliJob?> = _cliJob.asStateFlow()

    private val _toasts = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toasts: SharedFlow<String> = _toasts

    /** Called after each finished turn of the chat on screen. */
    var onTurnFinished: () -> Unit = {}

    // ---- below: only touched on [worker]
    private val worker = Dispatchers.Default.limitedParallelism(1)
    private var transcript = DshTranscript()
    /** The chat's history is loading: nothing half loaded goes on screen meanwhile. */
    private var loadingHistory = false
    private var attachedId: String? = null
    /** The chat the screen asked for last (set at once on the caller's thread; the worker catches up). */
    @Volatile private var wantedId: String? = null
    /** Chats that exist in dsh (a new chat exists only in the app until its first message or command). */
    private val known = HashSet<String>()
    private val running = HashSet<String>()
    private val localConversations = LinkedHashMap<String, Conversation>()
    private val pendingAll = LinkedHashMap<String, DshPending>()
    private var lastServerList: List<Conversation> = emptyList()
    /** Chats renamed in the app: dsh's own title events no longer replace their title. */
    private val customTitles = HashSet<String>()
    /** Each chat's model and effort from its session entry, transcript or last successful switch. */
    private val sessionModels = HashMap<String, SessionModel>()
    private data class SessionModel(val selection: DshTranscript.ModelSelection, val observedAt: Long)
    /** Messages waiting for a chat's reply to end, by chat. */
    private val queues = HashMap<String, MutableList<Queued>>()
    private val eventsCursor = BridgeEventCursor()
    private var loopJob: Job? = null
    private var eventsJob: Job? = null
    private var emitJob: Job? = null
    private var refreshJob: Job? = null
    private var startJob: Job? = null
    /** Chats whose newest page was loaded with older turns left (the prompt list says so). */
    private val olderNotLoaded: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    // reasoning efforts per model id, and each model's default
    @Volatile private var modelEfforts: Map<String, List<String>> = emptyMap()
    @Volatile private var modelDefaultEffort: Map<String, String> = emptyMap()

    private class Queued(val id: String, val text: String, val attachments: List<ChatAttachment>)

    /** Whether the chat [id] has older turns than the ones loaded. */
    override fun hasOlderHistory(id: String): Boolean {
        val open = _olderPage.value
        return if (open.chatId == id) open.beforeSeq != null else id in olderNotLoaded
    }

    /** One observable boundary per open transcript. A page can advance without
     * adding any visible messages, or finish history without changing the list. */
    internal data class OlderPage(
        val chatId: String? = null,
        val beforeSeq: Long? = null,
        val loading: Boolean = false,
        val failures: Int = 0
    )
    private val _olderPage = MutableStateFlow(OlderPage())
    internal val olderPage: StateFlow<OlderPage> = _olderPage.asStateFlow()

    private fun publishBoundary(id: String) {
        val before = transcript.firstSeq.takeIf { transcript.hasOlder }
        if (before != null) olderNotLoaded.add(id) else olderNotLoaded.remove(id)
        _olderPage.value = OlderPage(id, before)
    }

    init {
        settings.onProvidersChanged = { backendScope.launch { refreshModelsNow(start = false) } }
        backendScope.launch { settings.config.collect { if (_models.value.isEmpty()) publishModels() } }
    }

    // ------------------------------------------------------------------ lifecycle

    /** dsh is enabled: check the server, read the chats, follow the event stream (dsh itself is not started). */
    fun start() {
        if (loopJob?.isActive == true) return
        loopJob = backendScope.launch {
            refreshStatus()
            if (_status.value?.installed == true) {
                settings.load()
                refreshSkills()
                refreshApprovals()
            }
            while (isActive) {
                refreshSessions()
                delay(if (_state.value == DshState.READY) 60_000 else 15_000)
                if (_state.value != DshState.READY) refreshStatus()
            }
        }
        eventsJob = backendScope.launch(worker) {
            var backoff = 1_000L
            while (isActive) {
                var off = false
                client.events(eventsCursor.since).collect { ev ->
                    when (ev) {
                        is DshSocketEvent.Opened -> backoff = 1_000L
                        is DshSocketEvent.Frame -> handleFrame(ev.frame)
                        is DshSocketEvent.Closed -> {
                            jobLookup?.cancel()
                            jobs.disconnected()
                            if (ev.disabled) { _state.value = DshState.DISABLED; off = true }
                            if (ev.outdated) { _state.value = DshState.OUTDATED; off = true }
                            if (!off && _state.value == DshState.READY) backendScope.launch { refreshStatus() }
                        }
                    }
                }
                // the live partial step can't be finished from here: the saved events replace it after the reconnect
                if (transcript.clearLive()) emitNow()
                delay(if (off) 60_000 else backoff)
                backoff = (backoff * 2).coerceAtMost(15_000L)
            }
        }
    }

    /** dsh was turned off: stop everything and forget its chats. */
    fun stop() {
        loopJob?.cancel(); loopJob = null
        eventsJob?.cancel(); eventsJob = null
        detach()
        _conversations.value = emptyList()
        backendScope.launch(worker) { localConversations.clear() }
    }

    /** Leaves the chat on screen (another agent's chat opens). */
    fun detach() {
        wantedId = null
        _isStreaming.value = false
        _isLoadingConversation.value = false
        _pendingApprovals.value = emptyList()
        _queuedMessages.value = emptyList()
        backendScope.launch(worker) {
            switchTo(null)
            _messages.value = emptyList()
        }
    }

    override fun retryConnections() {
        backendScope.launch {
            refreshStatus(showProgress = true)
            settings.load()
            refreshApprovals()
            refreshSessions()
            if (_status.value?.running == true) refreshModelsNow(start = false)
        }
    }

    override fun onAppForegrounded() {
        backendScope.launch {
            if (_state.value != DshState.READY) refreshStatus()
            refreshSessions()
            backendScope.launch(worker) {
                refreshJobs()
                attachedId?.takeIf { synchronized(known) { it in known } }?.let { catchUp(it) }
            }
        }
    }

    /**
     * Asks the bridge whether dsh is installed. An unreachable bridge right after the app starts keeps "Checking…" and
     * is asked again every 2 s (the local server is still coming up).
     */
    suspend fun refreshStatus(showProgress: Boolean = false) {
        if (showProgress && _state.value != DshState.READY) _state.value = DshState.CHECKING
        var result = client.status()
        while (result.exceptionOrNull()?.isBridgeUnreachable() == true && ai.antigem.data.agent.claude.BridgeStartup.isStartingUp()) {
            if (_state.value != DshState.READY) _state.value = DshState.CHECKING
            delay(2_000)
            result = client.status()
        }
        if (result.isSuccess) ai.antigem.data.agent.claude.BridgeStartup.markReached()
        result
            .onSuccess { st ->
                _status.value = st
                settings.setRestartPending(st.restart_pending)
                _state.value = when {
                    !st.installed -> DshState.NOT_INSTALLED
                    else -> DshState.READY
                }
            }
            .onFailure { e ->
                _state.value = when {
                    e is DshUnavailableException && e.disabled -> DshState.DISABLED
                    e is DshUnavailableException && e.outdated -> DshState.OUTDATED
                    e is java.io.IOException -> DshState.OFFLINE
                    else -> DshState.ERROR
                }
                _status.value = DshStatus(error = e.message)
            }
    }

    suspend fun uninstallInfo(): Result<ai.antigem.ui.agents.AgentUninstallInfo> = client.uninstallInfo()

    /** Installs ([action] "install"), updates ("update") or removes ("remove" / "uninstall") dsh on the server and follows the log. */
    fun startCliJob(action: String, deleteData: Boolean = false) {
        backendScope.launch {
            client.startCliJob(action, deleteData)
                .onSuccess { job ->
                    _cliJob.value = job
                    while (isActive) {
                        delay(1_500)
                        val j = client.cliJob().getOrNull() ?: continue
                        _cliJob.value = j
                        if (!j.running) {
                            val ok = j.exit_code == 0
                            val isRemove = action == "remove" || action == "uninstall"
                            _toasts.tryEmit(
                                if (!ok) L.agent.dshChatBackend.jobFailed
                                else when {
                                    action == "install" -> L.agent.dshChatBackend.deepseekHarnessInstalled
                                    isRemove -> L.agent.dshChatBackend.deepseekHarnessRemoved
                                    else -> L.agent.dshChatBackend.deepseekHarnessIsUpToDate
                                }
                            )
                            refreshStatus()
                            if (ok) {
                                if (!isRemove || deleteData) {
                                    settings.load()
                                    refreshSessions()
                                }
                            }
                            break
                        }
                    }
                }
                .onFailure { _toasts.tryEmit(L.agent.dshChatBackend.couldNotStartIt(it.message)) }
        }
    }

    /** Picks up a job that is still running (the settings page was reopened). */
    fun refreshCliJob() {
        backendScope.launch { client.cliJob().getOrNull()?.let { _cliJob.value = it } }
    }

    /** Restarts dsh now (running replies stop); [onDone] (main thread) gets the error or null. */
    fun restartServer(onDone: (String?) -> Unit = {}) {
        backendScope.launch {
            val r = client.restart()
            refreshStatus()
            if (r.isSuccess) refreshModelsNow(start = false)
            withContext(Dispatchers.Main) { onDone(r.exceptionOrNull()?.message) }
        }
    }

    /** Stops dsh now (it starts again on the next use). */
    fun stopServer(onDone: (String?) -> Unit = {}) {
        backendScope.launch {
            val r = client.stopProcess()
            refreshStatus()
            withContext(Dispatchers.Main) { onDone(r.exceptionOrNull()?.message) }
        }
    }

    /** The user started typing in a dsh chat: dsh starts now (10–15 s), so the message doesn't wait for it. */
    fun warmUp() = ensureStarted()

    private var skillsJob: Job? = null

    /**
     * The user's dsh skills (`~/.dsh/skills`, read by the bridge without dsh) for the "/" menu: dsh runs "/name …" as
     * that skill. Read when the menu opens and after a skill was added or removed in the app.
     */
    fun refreshSkills() {
        if (skillsJob?.isActive == true) return
        skillsJob = backendScope.launch {
            val list = ai.antigem.data.skills.AgentSkillsClient.list(AgentKind.DSH).getOrNull() ?: return@launch
            _slashCommands.value = BUILTIN_COMMANDS + list.skills.filter { it.enabled && it.kind == "skill" }.map { sk ->
                val n = sk.name.ifBlank { sk.id }
                ai.antigem.data.remote.SlashCommandItem(name = n, command = "/$n", description = sk.description, type = "skill",
                    argumentHint = L.agent.codexChatBackend.whatToDo)
            }
        }
    }

    /** Starts dsh in the background when it is not running (a dsh chat was opened): the first message is faster then. */
    private fun ensureStarted() {
        if (_state.value != DshState.READY || startJob?.isActive == true) return
        if (_status.value?.running == true) {
            if (_models.value.isEmpty()) startJob = backendScope.launch { refreshModelsNow(start = false) }
            return
        }
        startJob = backendScope.launch {
            client.start().onFailure { Log.w(TAG, "start failed: ${it.message}") }
            refreshStatus()
            refreshModelsNow(start = false)
        }
    }

    // ------------------------------------------------------------------ models

    /** Reads every provider's models (starts dsh when it is not running). */
    fun refreshModels() {
        backendScope.launch { refreshModelsNow(start = _state.value == DshState.READY) }
    }

    private suspend fun refreshModelsNow(start: Boolean) {
        _isRefreshingModels.value = true
        try {
            client.models(start).onSuccess { list ->
                _models.value = list.filter { it.error == null && it.id.isNotBlank() }
                _modelsError.value = list.filter { it.error != null }.takeIf { it.isNotEmpty() }
                    ?.joinToString("\n") { "${it.providerName.ifBlank { it.provider }}: ${it.error}" }
                publishModels()
            }.onFailure {
                _modelsError.value = it.message
                publishModels()
            }
        } finally {
            _isRefreshingModels.value = false
        }
    }

    /**
     * The model list: dsh's own (all providers it can use), or before dsh ran, what the settings name (the default
     * route and the custom providers' models).
     */
    @Synchronized
    private fun publishModels() {
        val liveModels = _models.value
        val raw = liveModels.ifEmpty { fallbackModels() }
        // providers as the settings name them ("OpenRouter", a custom provider's own name), else as dsh does
        val cfg = settings.config.value
        fun providerName(m: DshModel) = cfg?.providers?.find { it.id == m.provider }?.name
            ?: cfg?.custom_providers?.find { it.id == m.provider }?.name?.ifBlank { null }
            ?: m.providerName.ifBlank { m.provider }
        // The built-in default in fallbackModels has no capability data until dsh lists it.
        val effortModels = liveModels.ifEmpty { raw.filter { m -> cfg?.custom_providers?.any { it.id == m.provider } == true } }
        modelEfforts = effortModels.associate { DshPreferences.join(it.provider, it.id) to it.efforts }
        modelDefaultEffort = raw.associate { DshPreferences.join(it.provider, it.id) to it.defaultEffort }
        _availableModels.value = raw.map { m ->
            val id = DshPreferences.join(m.provider, m.id)
            AiModel(
                id = id,
                displayName = m.name.ifBlank { m.id },
                family = ModelFamily.OTHER,
                supportsThinking = m.efforts.isNotEmpty(),
                description = listOfNotNull(providerName(m), m.contextWindow.takeIf { it > 0 }?.let { L.agent.dshChatBackend.contextTokens(tokenLabel(it)) })
                    .joinToString(" · "),
                key = id,
                baseName = providerName(m),
                supportsImages = if (m.input.isEmpty()) null else "image" in m.input,
                contextLimit = m.contextWindow.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            )
        }
        val cur = _selectedModelId.value
        val conv = store.currentConversation.value
        if (cur.isBlank() && (conv?.agent != AgentKind.DSH || conv.id !in knownSnapshot())) {
            _selectedModelId.value = defaultModelId()
        }
        syncEfforts()
    }

    private fun fallbackModels(): List<DshModel> {
        val cfg = settings.config.value ?: return emptyList()
        val out = mutableListOf<DshModel>()
        if (cfg.provider.isNotBlank() && cfg.model.isNotBlank() && cfg.custom_providers.none { it.id == cfg.provider }) {
            out.add(DshModel(provider = cfg.provider, providerName = cfg.providers.find { it.id == cfg.provider }?.name ?: cfg.provider,
                id = cfg.model, name = cfg.model))
        }
        for (p in cfg.custom_providers) for (m in p.models) {
            out.add(DshModel(provider = p.id, providerName = p.name.ifBlank { p.id }, id = m.id, name = m.name.ifBlank { m.id },
                input = if (m.images) listOf("text", "image") else listOf("text"), contextWindow = m.context.toLong(),
                maxTokens = m.max_tokens.toLong(), efforts = m.efforts))
        }
        return out
    }

    /** The model of a new chat: the one picked last, else dsh's default route. */
    private fun defaultModelId(): String =
        prefs.model.value.ifBlank { settings.config.value?.let { DshPreferences.join(it.provider, it.model) }.orEmpty() }
            .ifBlank { _status.value?.let { DshPreferences.join(it.provider, it.model) }.orEmpty() }

    /** The effort list of the selected model; an effort it does not support falls back to its default. */
    private fun syncEfforts() {
        val model = _selectedModelId.value
        val knownModel = model in modelEfforts
        val list = modelEfforts[model].orEmpty()
        _efforts.value = list
        when {
            knownModel && list.isEmpty() -> _effort.value = ""
            list.isNotEmpty() && _effort.value.isNotBlank() && _effort.value !in list ->
                _effort.value = prefs.effort.value.takeIf { it in list } ?: modelDefaultEffort[model]?.takeIf { it.isNotBlank() }.orEmpty()
        }
    }

    /** Readable name of a model id ("DeepSeek V4.1 Flash · Sail"). */
    fun modelLabel(modelId: String): String {
        if (modelId.isBlank()) return L.agent.dshChatBackend.deepseekHarness
        val m = _availableModels.value.find { it.id == modelId }
        val provider = DshPreferences.providerOf(modelId)
        val providerName = m?.baseName ?: settings.config.value?.let { c ->
            c.providers.find { it.id == provider }?.name ?: c.custom_providers.find { it.id == provider }?.name
        } ?: provider
        return (m?.displayName ?: DshPreferences.modelOf(modelId)) + if (providerName.isNotBlank()) " · $providerName" else ""
    }

    /** True when the caller explicitly picked a model/effort on the open chat (prevents async load from overwriting it). */
    @Volatile
    private var controlsOverridden = false

    /** The model DeepSeek Harness uses when no explicit model is chosen. */
    fun resolvedDefaultModel(): String = defaultModelId()

    fun selectModel(modelId: String) {
        controlsOverridden = true
        _selectedModelId.value = modelId
        if (rememberChoices) prefs.setModel(modelId)
        syncEfforts()
        val conv = store.currentConversation.value?.takeIf { it.agent == AgentKind.DSH } ?: return
        store.currentConversation.value = conv.copy(modelId = modelId)
    }

    fun selectEffort(effort: String) {
        controlsOverridden = true
        _effort.value = effort
        if (rememberChoices) prefs.setEffort(effort)
    }

    /** Reasoning efforts [modelId] supports (empty until the models are loaded). */
    fun effortsOf(modelId: String): List<String> = modelEfforts[modelId].orEmpty()

    /** The effort [modelId] uses by default, null when not known. */
    fun defaultEffortOf(modelId: String): String? = modelDefaultEffort[modelId]?.takeIf { it.isNotBlank() }

    /** Switches the model of any chat (open or not); applies to its next message. */
    suspend fun switchModelOf(sessionId: String, modelId: String, effort: String? = null): Result<Unit> {
        val provider = DshPreferences.providerOf(modelId)
        val model = DshPreferences.modelOf(modelId)
        if (provider.isBlank() || model.isBlank()) return Result.failure(IllegalArgumentException("Pick a model as provider/model"))
        return client.setModel(sessionId, provider, model, effort).onSuccess {
            val observedAt = System.nanoTime()
            withContext(worker) {
                rememberSessionModel(sessionId, DshTranscript.ModelSelection(modelId, effort.orEmpty()), observedAt)
            }
        }
    }

    // ------------------------------------------------------------------ chats

    suspend fun refreshSessions() {
        val requestedAt = System.nanoTime()
        val list = client.sessions().getOrElse { return }
        val convs = list.map { conversationOf(it) }
        backendScope.launch(worker) {
            synchronized(known) { list.forEach { known.add(it.id) } }
            for (s in list) {
                if (s.custom_title) customTitles.add(s.id) else customTitles.remove(s.id)
                if (s.running) running.add(s.id) else if (s.id != attachedId || !transcript.isTurnActive) running.remove(s.id)
                s.modelSelection()?.let { rememberSessionModel(s.id, it, requestedAt) }
            }
            localConversations.keys.removeAll(list.map { it.id }.toSet())
            publishConversations(convs)
        }
    }

    private fun publishConversations(serverList: List<Conversation>? = null) {
        if (serverList != null) lastServerList = serverList
        // a new chat is local until dsh lists it
        _conversations.value = (localConversations.values.map { c -> c.copy(isRunning = c.id in running) } +
            lastServerList.map { c -> c.copy(isRunning = c.id in running) })
            .distinctBy { it.id }
            .sortedByDescending { it.updatedAt }
    }

    private fun conversationOf(s: DshSession): Conversation {
        val title = ai.antigem.data.remote.PromptExpansion.cleanTitle(s.title).lines().firstOrNull { it.isNotBlank() }?.trim()
            ?.let { if (it.length > 80) it.take(80) + "…" else it }
            // ("New Chat" means a fresh chat to the chat screen: a listed chat whose title was all hidden text is not one)
            ?: if (s.turns > 0) L.agent.dshChatBackend.deepseekHarnessChat else "New Chat"
        val parent = s.parent_session.takeIf { it.isNotBlank() }
        return Conversation(
            id = s.id,
            title = title,
            modelId = DshPreferences.join(s.provider, s.model),
            sessionId = s.id,
            createdAt = millis(s.created_at),
            updatedAt = millis(s.updated_at).takeIf { it > 0 } ?: millis(s.created_at),
            isRunning = s.running,
            workspaceUri = if (s.cwd.isBlank()) "" else "file://${s.cwd}",
            parentConversationId = parent,
            subagentRole = if (parent != null) "subagent" else null,
            nestingDepth = if (parent != null) 1 else 0,
            agent = AgentKind.DSH,
            archived = s.archived
        )
    }

    private fun millis(t: Long) = if (t in 1..99_999_999_999L) t * 1000 else t

    private fun knownSnapshot(): Set<String> = synchronized(known) { known.toSet() }

    private fun DshSession.modelSelection(): DshTranscript.ModelSelection? {
        val modelId = DshPreferences.join(provider, model)
        return modelId.takeIf { it.isNotBlank() }?.let { DshTranscript.ModelSelection(it, reasoning_effort) }
    }

    /** A read started before a model switch may complete after the switch has been confirmed. */
    private fun rememberSessionModel(id: String, selection: DshTranscript.ModelSelection, observedAt: Long) {
        val current = sessionModels[id]
        if (current == null || current.observedAt <= observedAt) sessionModels[id] = SessionModel(selection, observedAt)
    }

    override fun startNewChat(draft: Conversation?) {
        val id = draft?.id ?: "session-" + UUID.randomUUID()
        _selectedModelId.value = draft?.modelId?.takeIf { it.isNotBlank() } ?: defaultModelId()
        _effort.value = prefs.effort.value
        syncEfforts()
        // The worker resets the transcript later. Never publish the new id with the old messages.
        _messages.value = emptyList()
        store.currentConversation.value = draft ?: Conversation(
            id = id, title = "New Chat", modelId = _selectedModelId.value, sessionId = id,
            workspaceUri = defaultWorkspaceUri(), agent = AgentKind.DSH
        )
        _planMode.value = false
        _todos.value = emptyList()
        _contextInfo.value = DshTranscript.ContextInfo()
        _approvalMode.value = _approvals.value.default
        wantedId = id
        _conversationError.value = null
        _isLoadingConversation.value = false
        _isStreaming.value = false
        _pendingApprovals.value = emptyList()
        _queuedMessages.value = emptyList()
        backendScope.launch(worker) {
            switchTo(id)
            emitNow()
        }
    }

    /** The folder of the fresh chat (nothing sent yet). */
    fun setWorkspaceOfNewChat(path: String) {
        val conv = store.currentConversation.value ?: return
        if (conv.agent != AgentKind.DSH || conv.id in knownSnapshot() || path.isBlank()) return
        store.currentConversation.value = conv.copy(workspaceUri = if (path.startsWith("file://")) path else "file://$path")
    }

    override fun selectConversation(id: String) {
        controlsOverridden = false
        val conv = _conversations.value.find { it.id == id }
            ?: Conversation(id = id, title = L.agent.dshChatBackend.deepseekHarnessChat, sessionId = id, agent = AgentKind.DSH)
        store.currentConversation.value = conv
        showModelSelection(DshTranscript.ModelSelection(conv.modelId))
        _planMode.value = false
        _todos.value = emptyList()
        _contextInfo.value = DshTranscript.ContextInfo()
        _approvalMode.value = _approvals.value.modeOf(id)
        wantedId = id
        _conversationError.value = null
        _isLoadingConversation.value = true
        _isStreaming.value = conv.isRunning
        _pendingApprovals.value = emptyList()
        _queuedMessages.value = emptyList()
        _messages.value = emptyList()
        backendScope.launch(worker) {
            if (wantedId != id) return@launch
            switchTo(id)
            val opened = transcript
            sessionModels[id]?.selection?.let(::showModelSelection)
            if (synchronized(known) { id in known } || localConversations[id] == null) {
                loadingHistory = true
                try {
                    load(id)
                } finally {
                    if (transcript === opened) loadingHistory = false
                }
            }
            if (wantedId != id || transcript !== opened) return@launch
            emitNow()
            publishBoundary(id)
            _isLoadingConversation.value = false
        }
        ensureStarted()
    }

    /** Reads the newest turns of the chat on screen (on [worker]). */
    private suspend fun load(id: String) {
        val opened = transcript
        val requestedAt = System.nanoTime()
        val page = client.transcript(id, tail = TAIL_TURNS, maxBytes = PAGE_BYTES, previews = toolPreviews).getOrElse { e ->
            // a chat that was never written in (opened from a link right after it was made) has no log yet
            if (transcript === opened && wantedId == id && e.message?.contains("does not exist") != true) {
                _conversationError.value = L.agent.dshChatBackend.couldNotLoadThisChatMessage(e.message)
            }
            return
        }
        if (transcript !== opened || wantedId != id) return
        // A chat opened directly can reach its transcript before the sidebar has loaded its saved selection.
        if (id !in sessionModels && lastServerList.none { it.id == id }) {
            val saved = client.sessions().getOrNull()?.find { it.id == id }?.modelSelection()
            if (transcript !== opened || wantedId != id) return
            if (saved != null) rememberSessionModel(id, saved, requestedAt)
        }
        synchronized(known) { known.add(id) }
        transcript.loadHistory(page, active = id in running)
        ai.antigem.ui.chat.ChatPerf.mark("history applied", "has_more=${page.has_more}", id)
        val cached = sessionModels[id]
        val selection = if (cached != null && cached.observedAt > requestedAt) cached.selection
            else transcript.modelSelection(cached?.selection)
        selection?.let {
            rememberSessionModel(id, it, requestedAt)
            if (!controlsOverridden) showModelSelection(it)
        }
        refreshFacts()
        emitNow()
        if (!loadingHistory) publishBoundary(id)
    }

    private fun showModelSelection(selection: DshTranscript.ModelSelection) {
        _selectedModelId.value = selection.modelId
        _effort.value = selection.effort
        syncEfforts()
    }

    override fun loadOlder() = loadOlderHistory()

    /** Cards whose full result is being read (each once at a time). */
    private val detailsLoading: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    override fun requestToolDetail(toolCall: ToolCall) {
        if (!toolPreviews || !toolCall.detailPending) return
        val id = attachedId ?: return
        if (!detailsLoading.add(toolCall.id)) return
        backendScope.launch(worker) {
            try {
                val seq = transcript.resultSeqOf(toolCall.id) ?: return@launch
                val ev = client.event(id, seq).getOrNull() ?: return@launch
                if (attachedId == id && transcript.replaceEvent(ev)) emitNow()
            } finally {
                detailsLoading.remove(toolCall.id)
            }
        }
    }

    override fun trimToNewest() {
        val id = wantedId ?: return
        backendScope.launch(worker) {
            val boundary = _olderPage.value
            if (attachedId != id || wantedId != id || loadingHistory || boundary.loading ||
                transcript.isTurnActive || _messages.value.size <= TRIM_MESSAGES) return@launch
            val request = boundary.copy(loading = true)
            _olderPage.value = request
            try {
                val page = client.transcript(id, tail = TAIL_TURNS, maxBytes = PAGE_BYTES, previews = toolPreviews).getOrNull() ?: return@launch
                if (_olderPage.value !== request || wantedId != id || transcript.isTurnActive) return@launch
                // a fresh transcript with the newest page only (made on this thread: no update sees it half made)
                transcript = DshTranscript(id).also { it.loadHistory(page, active = id in running) }
                emitNow()
                publishBoundary(id)
            } finally {
                if (_olderPage.value === request) _olderPage.value = boundary
            }
        }
    }

    /** Older turns of the chat on screen (one page before the oldest loaded); false when there are none. */
    fun loadOlderHistory(onDone: (Boolean) -> Unit = {}) {
        val boundary = _olderPage.value
        val id = boundary.chatId ?: return
        val before = boundary.beforeSeq ?: return
        if (boundary.loading || wantedId != id) return
        backendScope.launch(worker) {
            // A fling, a retry and a trim may all be queued before the worker runs.
            // Only one can claim this exact boundary, including across A -> B -> A.
            if (_olderPage.value !== boundary || attachedId != id || wantedId != id || loadingHistory) return@launch
            val request = boundary.copy(loading = true)
            _olderPage.value = request
            var loaded = false
            try {
                val page = client.transcript(id, tail = TAIL_TURNS, beforeSeq = before,
                    maxBytes = PAGE_BYTES, previews = toolPreviews).getOrNull()
                if (_olderPage.value !== request || wantedId != id) return@launch
                if (page != null && transcript.prepend(page)) {
                    emitNow()
                    publishBoundary(id)
                    loaded = true
                }
            } finally {
                if (_olderPage.value === request) {
                    _olderPage.value = boundary.copy(failures = boundary.failures + 1)
                }
            }
            withContext(Dispatchers.Main) { onDone(loaded) }
        }
    }

    /** Events the chat on screen may have missed (the stream was down, the app was in the background). On [worker]. */
    private suspend fun catchUp(id: String) {
        if (wantedId != id || loadingHistory) return
        val current = transcript
        var after = current.lastSeq
        if (after < 0) { load(id); return }
        var previews = false
        while (true) {
            val result = client.transcript(id, afterSeq = after, maxBytes = PAGE_BYTES, previews = previews)
            if (attachedId != id || transcript !== current || wantedId != id) return
            val page = result.getOrNull()
            if (page == null) {
                val error = result.exceptionOrNull()
                if (error is MemoryPageTooLarge) {
                    if (toolPreviews && !previews) {
                        previews = true
                        continue
                    }
                    _conversationError.value = L.agent.dshChatBackend.couldNotLoadThisChatMessage(error.message)
                }
                break
            }
            current.catchUp(page, active = id in running)
            if (!page.has_more || page.last_seq <= after) break
            after = page.last_seq
        }
        refreshFacts()
        emitNow()
    }

    /** Makes [id] the chat on screen (null: none). On [worker]. */
    private fun switchTo(id: String?) {
        if (attachedId == id && id != null) return
        transcript = DshTranscript(id.orEmpty())
        _queueTurn.value = null
        attachedId = id
        jobs.select(id)
        refreshJobs()
        loadingHistory = false
        _olderPage.value = OlderPage(id)
    }

    override fun sendMessage(content: String, delivery: QueueDelivery?) {
        val atts = delivery?.message?.attachments ?: store.attachments.value
        if (content.isBlank() && atts.isEmpty()) return
        val conv = store.currentConversation.value ?: return
        if (conv.agent != AgentKind.DSH) return
        val st = _state.value
        if (st.isBlocking) {
            _toasts.tryEmit(L.agent.dshChatBackend.notAvailableState(st.label))
            return
        }
        if (delivery == null) store.attachments.value = emptyList()
        val text = content.trim()
        val command = commandOf(text)
        if (command != null && _status.value?.running != true) _toasts.tryEmit(L.agent.dshChatBackend.startingFirst)
        val title = if (command == null && (conv.title == "New Chat" || conv.title.isBlank())) {
            val first = ai.antigem.data.remote.PromptExpansion.collapse(text.ifBlank { L.agent.dshChatBackend.attachment }).lines().firstOrNull { it.isNotBlank() } ?: L.agent.dshChatBackend.chat
            first.take(40) + if (first.length > 40) "..." else ""
        } else conv.title
        val updated = conv.copy(title = title, updatedAt = System.currentTimeMillis(), modelId = _selectedModelId.value)
        store.currentConversation.value = updated
        _conversationError.value = null
        if (command == null) _isStreaming.value = true
        backendScope.launch(worker) {
            if (delivery?.immediate == true && (attachedId != conv.id ||
                    store.currentConversation.value?.id != conv.id || delivery.result.isCompleted)) {
                delivery.rejected()
                return@launch
            }
            if (attachedId != conv.id) switchTo(conv.id)
            // a message while the chat replies waits in the app's queue (a command goes at once: dsh runs it beside)
            if (delivery != null && transcript.isTurnActive) {
                delivery.rejected()
                return@launch
            }
            if (command == null && transcript.isTurnActive) {
                val q = Queued("q_" + UUID.randomUUID(), text, atts)
                queues.getOrPut(conv.id) { mutableListOf() }.add(q)
                publishQueue()
                return@launch
            }
            send(updated, text, atts, command, delivery)
        }
    }

    /** dsh's own command at the start of [text] ("/compact", "/plan …"), as typed; null when it is not one. */
    private fun commandOf(text: String): String? {
        val t = ai.antigem.data.remote.PromptExpansion.collapse(text).trim()
        val name = t.substringBefore(' ').substringBefore('\n').lowercase()
        return if (name in DSH_COMMANDS) t else null
    }

    /** Sends a prompt (or a dsh command) to chat [conv] now (on [worker]). */
    private suspend fun send(conv: Conversation, text: String, atts: List<ChatAttachment>, command: String?, delivery: QueueDelivery? = null) {
        val id = conv.id
        val clientId = "agm_" + UUID.randomUUID()
        // every picture that goes to the model shows at once (a file by path too, when it carries its shrunk copy)
        val images = atts.filter { it.isImage && (!it.base64.isNullOrBlank() || !it.localUri.isNullOrBlank()) }
        // dsh is not running: the bridge starts it for this message (10–30 s), which the chat says
        val coldStart = _status.value?.running != true
        if (coldStart) { serverStarting = true; startLineUntil = 0L }
        if (command == null) {
            transcript.addLocalPrompt(clientId, text, atts.filter { !it.reference && it !in images }.map { it.name }, images)
            _isStreaming.value = true
            emitNow()
        }
        if (!ensureCreated(conv)) {
            delivery?.rejected()
            if (coldStart) { serverStarting = false; startLineUntil = 0L }
            if (command == null) fail(clientId, L.agent.dshChatBackend.couldNotStartTheDeepseekHarness, null)
            return
        }
        applyChatModel(id)
        val blocks = mutableListOf<JsonObject>()
        if (command != null) {
            blocks.add(buildJsonObject { put("type", "text"); put("text", command) })
        } else {
            val notes = mutableListOf<String>()
            val media = mutableListOf<JsonObject>()
            for (a in atts) attachmentBlock(a, workspacePath(conv).orEmpty(), media, notes)
            val prompt = (listOf(text) + notes).filter { it.isNotBlank() }.joinToString("\n\n").ifBlank { "See the attached file." } // i18n: keep (the model reads it)
            // the app's hidden context (global context, memory) goes in front of what was typed; dsh names the chat after
            // the first lines of the message, so the typed text goes first and the context after it, as its own block
            val lead = LEADING_HIDDEN.find(prompt)?.value
            val typed = lead?.let { prompt.substring(it.length) }
            if (lead != null && !typed.isNullOrBlank()) {
                blocks.add(buildJsonObject { put("type", "text"); put("text", typed) })
                blocks.add(buildJsonObject { put("type", "text"); put("text", lead.trim()) })
            } else {
                blocks.add(buildJsonObject { put("type", "text"); put("text", prompt) })
            }
            blocks.addAll(media)
            running.add(id)
            publishConversations()
        }
        // project checkpoint (when on): the files right before dsh gets the message
        val checkpoint = if (command == null) ai.antigem.data.checkpoint.ProjectCheckpoints.beforePrompt(
            AgentKind.DSH, id, conv.workspaceUri, clientId, text, delivery?.immediate == true
        ) else null
        if (delivery?.immediate == true && (delivery.result.isCompleted || attachedId != id ||
                store.currentConversation.value?.id != id || transcript.activeTurnSeq != null)) {
            if (attachedId == id) {
                transcript.removeLocalPrompt(clientId)
                emitNow()
            }
            delivery.rejected()
            return
        }
        val compacting = isCompact(command) && attachedId == id
        if (compacting) {
            transcript.compactPending = true
            emitNow()
        }
        val r = try {
            client.rpc("session/query", buildJsonObject {
                put("sessionId", id)
                put("contentBlocks", JsonArray(blocks))
            })
        } finally {
            if (compacting) transcript.compactPending = false
            if (coldStart) serverStarted()
        }
        // messages written while it compacted (or was stopped) go out now
        if (compacting && !transcript.isTurnActive) {
            emitNow()
            drainQueue(id)
        }
        if (r.isSuccess) delivery?.accepted() else delivery?.rejected()
        r.onFailure { e ->
            if (command == null) fail(clientId, L.agent.dshChatBackend.deepseekHarnessDidNotTakeThe, e)
            else _toasts.tryEmit(L.agent.dshChatBackend.commandFailedMessage(command, e.message))
            return
        }
        val res = r.getOrNull().obj()
        when (res.str("kind")) {
            "command" -> {
                val result = res.o("execution").o("result")
                val msg = result.str("text")?.trim().orEmpty()
                store.onTurnEnded(kind, id, result.str("kind") == "error", false)
                // (stopped by the user: the chat says so, no toast)
                if (result.str("kind") == "error") { if (!(compacting && msg.contains("cancelled", true))) _toasts.tryEmit(msg.ifBlank { "$command failed" }.take(300)) }
                else if (msg.isNotBlank()) _toasts.tryEmit(msg.take(300))
                if (command == null) transcript.removeLocalPrompt(clientId)
            }
            else -> res.str("messageId")?.let { messageId ->
                transcript.bindLocalPrompt(clientId, messageId)
                if (checkpoint != null) backendScope.launch {
                    checkpoint.await()?.let { ai.antigem.data.checkpoint.ProjectCheckpoints.bind(conv.workspaceUri, it, messageId) }
                }
            }
        }
        if (command != null) {
            // plan mode and the like answer as events; read the chat's state again
            refreshFacts()
        }
        emitNow()
    }

    /** A new chat is created in dsh (its folder, then its model): before its first message or command. On [worker]. */
    private suspend fun ensureCreated(conv: Conversation): Boolean {
        if (synchronized(known) { conv.id in known }) return true
        localConversations[conv.id] = conv
        publishConversations()
        val path = workspacePath(conv)
        if (path != null) {
            val r = client.rpc("session/working-directory/set", buildJsonObject { put("sessionId", conv.id); put("path", path) })
            if (r.isFailure) {
                _toasts.tryEmit(L.agent.dshChatBackend.couldNotOpenTheFolder(r.exceptionOrNull()?.message))
                return false
            }
        }
        synchronized(known) { known.add(conv.id) }
        // the chat keeps the approval mode it was started with (a later default does not change it)
        val mode = _approvalMode.value
        client.setApprovals(sessionId = conv.id, mode = mode).onSuccess { _approvals.value = it }
        scheduleRefresh()
        return true
    }

    /** Puts chat [id] on the model and effort picked in the app, when they differ from what it runs on. On [worker]. */
    private suspend fun applyChatModel(id: String) {
        val model = _selectedModelId.value
        if (model.isBlank()) return
        val effort = if (model in modelEfforts && modelEfforts[model].isNullOrEmpty()) "" else _effort.value
        val want = DshTranscript.ModelSelection(model, effort)
        if (!shouldApplyChatModel(sessionModels[id]?.selection, want)) return
        client.setModel(id, DshPreferences.providerOf(model), DshPreferences.modelOf(model), effort.ifBlank { null })
            .onSuccess { rememberSessionModel(id, want, System.nanoTime()) }
            .onFailure { _toasts.tryEmit(L.agent.dshChatBackend.couldNotSwitchToModel(modelLabel(model), it.message)) }
    }

    private suspend fun attachmentBlock(a: ChatAttachment, project: String, media: MutableList<JsonObject>, notes: MutableList<String>) {
        val b64 = ai.antigem.data.media.InlineMediaStore.base64Of(a)
        // a file by path is already listed in the message's text; only an image's shrunk copy is sent itself
        if (a.reference && b64.isNullOrBlank()) return
        val mime = (a.mimeType ?: ai.antigem.data.files.AttachedFiles.mimeOf(a.name)).orEmpty().lowercase()
        if (!b64.isNullOrBlank() && (a.isImage || mime.startsWith("image/")) && mime in IMAGE_TYPES) {
            media.add(buildJsonObject { put("type", "image"); put("data", b64); put("mimeType", mime); put("name", a.name) })
            return
        }
        if (b64.isNullOrBlank()) {
            if (a.path.startsWith("/")) notes.add("Attached file: ${a.path}") // i18n: keep (the model reads it)
            return
        }
        // the file is saved on the server, where dsh can open it
        client.upload(a.name, b64, project)
            .onSuccess { path -> notes.add("Attached file `${a.name}` (saved at $path)") } // i18n: keep (the model reads it)
            .onFailure { notes.add("(The attachment ${a.name} could not be saved on the server: ${it.message})") } // i18n: keep
    }

    private fun fail(clientId: String, title: String, e: Throwable?) {
        attachedId?.let { store.onTurnEnded(kind, it, true, false) }
        Log.w(TAG, "$title: ${e?.message}")
        transcript.removeLocalPrompt(clientId)
        val notInstalled = (e as? DshRpcException)?.notInstalled == true
        transcript.addError(title, if (notInstalled) L.agent.dshChatBackend.notInstalledOnServer else e?.message ?: L.agent.dshChatBackend.unknownError)
        attachedId?.let { if (!transcript.isTurnActive) running.remove(it) }
        publishConversations()
        emitNow()
    }

    /** Stops a chat's turn and its shell commands, open or not. */
    suspend fun interrupt(sessionId: String): Result<Unit> = client.cancel(sessionId).map { }

    override suspend fun interruptForQueue(turn: QueueTurn, message: PendingMessage): Boolean = withContext(worker) {
        if (attachedId != turn.chat || store.currentConversation.value?.id != turn.chat ||
            pendingApprovals.value.isNotEmpty() || !queues[turn.chat].isNullOrEmpty()) return@withContext false
        if (!transcript.isTurnActive) return@withContext true
        if (transcript.activeTurnSeq?.toString() != turn.id) return@withContext false
        client.cancelTurn(turn.chat).isSuccess
    }

    override fun stopStreaming() {
        val id = store.currentConversation.value?.takeIf { it.agent == AgentKind.DSH }?.id ?: return
        backendScope.launch(worker) {
            // messages still waiting in the app's queue stay there; only what runs stops
            interrupt(id).onFailure { _toasts.tryEmit(L.agent.dshChatBackend.couldNotStopMessage(it.message)) }
        }
    }

    override fun deleteConversation(id: String) {
        backendScope.launch {
            if (id in knownSnapshot()) {
                val r = client.deleteSession(id)
                if (r.isFailure) {
                    _toasts.tryEmit(L.agent.dshChatBackend.couldNotDeleteMessage(r.exceptionOrNull()?.message))
                    return@launch
                }
            }
            backendScope.launch(worker) {
                localConversations.remove(id)
                lastServerList = lastServerList.filter { it.id != id && it.parentConversationId != id }
                synchronized(known) { known.remove(id) }
                sessionModels.remove(id)
                queues.remove(id)
                publishConversations()
            }
            if (store.currentConversation.value?.id == id) startNewChat()
        }
    }

    override fun forkConversation(id: String) {
        _toasts.tryEmit(L.agent.dshChatBackend.cantBeCopied)
    }

    fun renameConversation(id: String, title: String) {
        backendScope.launch {
            if (id !in knownSnapshot()) {
                backendScope.launch(worker) {
                    localConversations[id]?.let { localConversations[id] = it.copy(title = title) }
                    publishConversations()
                }
                store.currentConversation.value?.takeIf { it.id == id }?.let { store.currentConversation.value = it.copy(title = title) }
                return@launch
            }
            client.renameSession(id, title)
                .onSuccess {
                    backendScope.launch(worker) {
                        if (title.isBlank()) customTitles.remove(id) else customTitles.add(id)
                        if (title.isNotBlank()) applyTitle(id, title, force = true) else scheduleRefresh()
                    }
                }
                .onFailure { _toasts.tryEmit(L.agent.dshChatBackend.couldNotRenameMessage(it.message)) }
        }
    }

    /** Archives / unarchives a chat. */
    fun setArchived(id: String, archived: Boolean) {
        backendScope.launch {
            if (id !in knownSnapshot()) return@launch
            client.archiveSession(id, archived)
                .onSuccess { refreshSessions() }
                .onFailure { _toasts.tryEmit(if (archived) L.agent.dshChatBackend.couldNotArchiveMessage(it.message) else L.agent.dshChatBackend.couldNotUnarchiveMessage(it.message)) }
        }
    }

    /** Newest page first. Discard each transcript once memory has extracted its text. */
    internal suspend fun memoryPages(id: String, tailOnly: Boolean, consume: (List<ChatMessage>) -> Boolean) {
        var before = -1L
        while (true) {
            val page = client.transcript(id, tail = if (tailOnly) 6 else 64, beforeSeq = before,
                maxBytes = if (tailOnly) PAGE_BYTES else 4_000_000, previews = true, memory = true).getOrThrow()
            val t = DshTranscript(id)
            t.loadHistory(page, active = false)
            if (consume(t.toChatMessages(id, emptySet(), null))) return
            if (tailOnly || !page.has_more) return
            check(page.first_seq >= 0 && (before < 0 || page.first_seq < before))
            before = page.first_seq
        }
    }

    /** Messages of a chat that is not open (export / share from the sidebar, Jarvis, memory). */
    suspend fun loadMessages(id: String): List<ChatMessage> {
        val page = client.transcript(id).getOrNull() ?: return emptyList()
        val t = DshTranscript(id)
        t.loadHistory(page, active = false)
        return t.toChatMessages(id, emptySet(), null)
    }

    // ------------------------------------------------------------------ chat controls

    /** Plan mode on / off for the chat on screen (dsh's `/plan`, `/plan off`). */
    fun setPlanMode(on: Boolean) {
        val conv = store.currentConversation.value?.takeIf { it.agent == AgentKind.DSH } ?: return
        _planMode.value = on
        if (_status.value?.running != true) _toasts.tryEmit(L.agent.dshChatBackend.startingFirst)
        backendScope.launch(worker) { send(conv, if (on) "/plan" else "/plan off", emptyList(), if (on) "/plan" else "/plan off") }
    }

    /** Summarizes the chat so far (dsh's /compact): frees the context window. */
    fun compact() {
        val conv = store.currentConversation.value?.takeIf { it.agent == AgentKind.DSH } ?: return
        backendScope.launch(worker) {
            if (conv.id !in knownSnapshot()) { _toasts.tryEmit(L.agent.dshChatBackend.nothingToCompactYet); return@launch }
            if (_status.value?.running != true) _toasts.tryEmit(L.agent.dshChatBackend.startingFirst)
            send(conv, "/compact", emptyList(), "/compact")
        }
    }

    /** Whether [command] ("/compact …") is dsh's compaction (the chat shows the summarizing card while it runs). */
    private fun isCompact(command: String?) = command?.substringBefore(' ')?.substringBefore('\n')?.lowercase() == "/compact"

    /** Reads what the chats may do before they ask (approvals.json on the bridge). */
    fun refreshApprovals() {
        backendScope.launch {
            client.approvals().onSuccess { a ->
                _approvals.value = a
                val conv = store.currentConversation.value?.takeIf { it.agent == AgentKind.DSH }
                _approvalMode.value = if (conv == null || conv.id !in knownSnapshot()) a.default else a.modeOf(conv.id)
            }
        }
    }

    /**
     * The approval mode of the chat on screen (applies to its next tool call, also while it replies); it is also the
     * mode new chats start with.
     */
    fun setApprovalMode(mode: String) {
        if (mode !in DshApprovals.MODES) return
        _approvalMode.value = mode
        val conv = store.currentConversation.value?.takeIf { it.agent == AgentKind.DSH }
        backendScope.launch {
            val known = conv != null && conv.id in knownSnapshot()
            client.setApprovals(sessionId = if (known) conv!!.id else null, mode = if (known) mode else null,
                default = if (rememberChoices) mode else null)
                .onSuccess { _approvals.value = it }
                .onFailure { _toasts.tryEmit(L.agent.dshChatBackend.couldNotChangeApprovals(it.message)) }
        }
    }

    /** The mode new chats start with (Settings → DeepSeek Harness → Permissions). */
    fun setDefaultApprovalMode(mode: String) {
        if (mode !in DshApprovals.MODES) return
        backendScope.launch {
            client.setApprovals(default = mode)
                .onSuccess { _approvals.value = it }
                .onFailure { _toasts.tryEmit(L.agent.dshChatBackend.couldNotChangeApprovals(it.message)) }
        }
    }

    /** What a "/" command opens in the app instead of being sent (the chat screen handles it). */
    enum class AppCommand { MODEL_PICKER, SETTINGS, MCP, NEW_CHAT }

    /** The app action of [text] ("/model", "/settings"…), or null when it is not one. */
    fun appCommand(text: String): AppCommand? = when (text.trim().lowercase()) {
        "/model", "/models" -> AppCommand.MODEL_PICKER
        "/settings", "/status", "/providers", "/keys", "/plugins" -> AppCommand.SETTINGS
        "/mcp" -> AppCommand.MCP
        "/new", "/clear" -> AppCommand.NEW_CHAT
        else -> null
    }

    /**
     * Starts a new chat and creates it in dsh right away (Jarvis and its tasks need it before the first message).
     * [projectPath] null = the active project.
     */
    suspend fun createChatNow(projectPath: String? = null, modelId: String? = null): String {
        startNewChat()
        projectPath?.takeIf { it.isNotBlank() }?.let { setWorkspaceOfNewChat(it) }
        modelId?.takeIf { it.isNotBlank() }?.let { selectModel(it) }
        val conv = store.currentConversation.value ?: error("Could not create the chat")
        return withContext(worker) {
            if (!ensureCreated(conv)) error("Could not create the DeepSeek Harness chat")
            applyChatModel(conv.id)
            conv.id
        }
    }

    /** Asks again: the prompt of reply [assistantMessageId] is sent once more (dsh can't take a turn back). */
    fun regenerate(assistantMessageId: String) {
        backendScope.launch(worker) {
            if (transcript.isTurnActive) { _toasts.tryEmit(L.agent.dshChatBackend.stopTheReplyFirst); return@launch }
            val prompt = promptBefore(assistantMessageId)
            if (prompt.isNullOrBlank()) { _toasts.tryEmit(L.agent.dshChatBackend.nothingToRetryHere); return@launch }
            withContext(Dispatchers.Main) { sendMessage(prompt) }
        }
    }

    /** The prompt the reply [assistantMessageId] answered (as sent). */
    private fun promptBefore(assistantMessageId: String): String? {
        val list = _messages.value
        val i = list.indexOfFirst { it.id == assistantMessageId }
        if (i < 0) return null
        val user = list.subList(0, i).lastOrNull { it.role == ai.antigem.domain.model.MessageRole.USER } ?: return null
        return transcript.promptText(user.id) ?: user.content
    }

    // ------------------------------------------------------------------ questions & approvals

    /** Allows the action an approval asks for (once); a plan review: approves the plan. */
    fun approve(key: String) {
        backendScope.launch(worker) {
            val p = pendingAll[key] ?: return@launch
            val review = p.planReview
            if (review != null) {
                val label = review.o("intent").str("approve") ?: review.a("options")?.firstOrNull().obj().str("label") ?: "Approve"
                answer(p, planAnswer(review, label, null))
            } else answer(p, buildJsonObject { put("outcome", "allowed-once") })
        }
    }

    /** Allows the action and every later use of the same tool in that chat (its subagents included). */
    fun allowAlways(key: String) {
        backendScope.launch(worker) {
            val p = pendingAll[key] ?: return@launch
            val tool = p.toolName
            val chat = p.sessionId?.let { rootChatOf(it) }
            if (tool.isNotBlank() && chat != null) {
                client.setApprovals(sessionId = chat, allowTool = tool)
                    .onSuccess { _approvals.value = it }
                    .onFailure { _toasts.tryEmit(L.agent.dshChatBackend.couldNotChangeApprovals(it.message)) }
            }
            answer(p, buildJsonObject { put("outcome", "allowed-once") })
        }
    }

    /** The chat a subagent's chat belongs to (its own id for a chat that is no subagent's). */
    private fun rootChatOf(id: String): String {
        var cur = id
        repeat(16) {
            val parent = lastServerList.firstOrNull { it.id == cur }?.parentConversationId
                ?: localConversations[cur]?.parentConversationId
                ?: (if (cur != attachedId && cur in transcript.childIds()) attachedId else null)
                ?: return cur
            cur = parent
        }
        return cur
    }

    /** A plan review's answer: [label] picked, [note] sent along (dsh gives it to the model with "Keep planning"). */
    private fun planAnswer(review: JsonObject, label: String, note: String?) = buildJsonObject {
        put("answers", JsonArray(listOf(buildJsonObject {
            put("id", review.str("id") ?: "plan-review")
            put("selected", JsonArray(listOf(JsonPrimitive(label))))
            note?.takeIf { it.isNotBlank() }?.let { put("custom", it.trim()) }
        })))
    }

    /** Declines it; [feedback] (optional) goes to dsh right after, steered into the running turn. */
    fun deny(key: String, feedback: String? = null) {
        backendScope.launch(worker) {
            val p = pendingAll[key] ?: return@launch
            // a plan review: keep planning, the note goes with the answer
            p.planReview?.let { review ->
                val approve = review.o("intent").str("approve")
                val keep = review.a("options").orEmpty().mapNotNull { it.obj().str("label") }.firstOrNull { it != approve } ?: "Keep planning"
                answer(p, planAnswer(review, keep, feedback))
                return@launch
            }
            if (!answer(p, buildJsonObject { put("outcome", "rejected") })) return@launch
            val note = feedback?.trim().orEmpty()
            val sid = p.sessionId ?: return@launch
            if (note.isNotBlank()) {
                client.rpc("session/query", buildJsonObject {
                    put("sessionId", sid)
                    put("contentBlocks", JsonArray(listOf(buildJsonObject { put("type", "text"); put("text", note) })))
                }).onFailure { _toasts.tryEmit(L.agent.dshChatBackend.didNotGetYourNote(it.message)) }
            }
        }
    }

    private suspend fun answer(p: DshPending, result: JsonElement): Boolean {
        pendingAll.remove(p.key)
        emitNow()
        val r = client.reply(p.key, result)
        r.onFailure { _toasts.tryEmit(L.agent.dshChatBackend.couldNotAnswerMessage(it.message)) }
        return r.isSuccess
    }

    fun approveTool(toolCall: ToolCall) = pendingForTool(toolCall.id) { approve(it) }
    fun rejectTool(toolCall: ToolCall, reason: String?) = pendingForTool(toolCall.id) { deny(it, reason) }

    private fun pendingForTool(toolCallId: String, action: (String) -> Unit) {
        backendScope.launch(worker) {
            pendingAll.values.firstOrNull { !it.isQuestion && (it.callId?.let { c -> DshTranscript.safeId(c) == toolCallId } == true || toolCallId == approvalToolId(it.key)) }
                ?.let { action(it.key) }
        }
    }

    fun submitChoices(toolCall: ToolCall, responses: List<AskQuestionResponseItemDto>) {
        backendScope.launch(worker) {
            val p = pendingAll.values.firstOrNull { it.isQuestion && DshTranscript.questionToolId(it.key) == toolCall.id } ?: return@launch
            val questions = p.params.a("questions").orEmpty().mapNotNull { it.obj() }
            val answers = questions.mapNotNull { q ->
                val qid = q.str("id") ?: return@mapNotNull null
                val prompt = q.str("question") ?: q.str("header") ?: qid
                val r = responses.firstOrNull { it.question == prompt }
                val custom = r?.writeInResponse?.trim()?.takeIf { it.isNotBlank() }
                var selected = if (r?.skipped == true) emptyList() else r?.selectedOptionIds.orEmpty()
                // a plan review answered with a note only: the note goes with "Keep planning"
                val approve = q.o("intent").str("approve")
                if (selected.isEmpty() && custom != null && q.o("intent").str("kind") == "plan-review") {
                    q.a("options").orEmpty().mapNotNull { it.obj().str("label") }.firstOrNull { it != approve }?.let { selected = listOf(it) }
                }
                buildJsonObject {
                    put("id", qid)
                    put("selected", JsonArray(selected.map { JsonPrimitive(it) }))
                    custom?.let { put("custom", it) }
                }
            }
            answer(p, buildJsonObject { put("answers", JsonArray(answers)) })
        }
    }

    fun cancelChoices(toolCall: ToolCall) {
        backendScope.launch(worker) {
            val p = pendingAll.values.firstOrNull { it.isQuestion && DshTranscript.questionToolId(it.key) == toolCall.id } ?: return@launch
            answer(p, buildJsonObject { put("cancelled", true) })
        }
    }

    // ------------------------------------------------------------------ queue

    private fun publishQueue() {
        val id = attachedId
        _queuedMessages.value = if (id == null) emptyList() else queues[id].orEmpty().map { q ->
            QueuedMessage(id = q.id, text = q.text, attachmentCount = q.attachments.size)
        }
    }

    /** "Send now": the queued message is steered into the running reply (dsh reads it at its next step). */
    fun sendQueuedNow(id: String) {
        backendScope.launch(worker) {
            val sid = attachedId ?: return@launch
            val q = queues[sid]?.firstOrNull { it.id == id } ?: return@launch
            queues[sid]?.remove(q)
            publishQueue()
            val conv = store.currentConversation.value?.takeIf { it.id == sid } ?: return@launch
            send(conv, q.text, q.attachments, null)
        }
    }

    fun deleteQueued(id: String) {
        backendScope.launch(worker) {
            val sid = attachedId ?: return@launch
            queues[sid]?.removeAll { it.id == id }
            publishQueue()
        }
    }

    /** Chat [sid] went idle: the next queued message goes out (on [worker]). */
    private suspend fun drainQueue(sid: String) {
        val q = queues[sid]?.firstOrNull() ?: return
        if (sid == attachedId && transcript.isTurnActive) return
        queues[sid]?.removeAt(0)
        if (queues[sid].isNullOrEmpty()) queues.remove(sid)
        publishQueue()
        val conv = store.currentConversation.value?.takeIf { it.id == sid }
            ?: _conversations.value.find { it.id == sid } ?: return
        if (sid == attachedId) send(conv, q.text, q.attachments, null)
        else client.rpc("session/query", buildJsonObject {
            put("sessionId", sid)
            put("contentBlocks", JsonArray(listOf(buildJsonObject { put("type", "text"); put("text", q.text) })))
        })
    }

    // ------------------------------------------------------------------ events

    private suspend fun handleFrame(f: JsonObject) {
        when (f.str("type")) {
            "bridge_state" -> {
                val st = f.o("state")
                pendingAll.clear()
                st.a("pending").orEmpty().mapNotNull { it.obj() }.forEach { r ->
                    val key = r.str("key") ?: return@forEach
                    pendingAll[key] = pendingOf(key, r.str("method").orEmpty(), r.o("params") ?: JsonObject(emptyMap()))
                }
                st.o("statuses")?.let { statuses ->
                    for ((sid, v) in statuses) if (v.toString().contains("running")) running.add(sid) else running.remove(sid)
                }
                val next = st.long("next_seq") ?: 0L
                val bufStart = st.long("buffer_start") ?: 0L
                val starting = f.str("event") == "starting" || (f.str("event") != "spawned" && f.str("event") != "exited" && st.bool("starting") == true)
                if (starting) { serverStarting = true; startLineUntil = 0L } else serverStarted()
                when (f.str("event")) {
                    "attached" -> {
                        val missed = eventsCursor.attached(bufStart, next)
                        if (!missed) refreshJobs()
                        if (missed) resync() else attachedId?.takeIf { it in knownSnapshot() && next > 0 }?.let { catchUp(it) }
                        if (_state.value != DshState.READY) backendScope.launch { refreshStatus() }
                    }
                    "exited" -> {
                        jobLookup?.cancel()
                        jobs.select(attachedId)
                        // every running turn ended with the process
                        running.clear()
                        transcript.settleAll()
                        f.str("error")?.takeIf { it.isNotBlank() }?.let { _toasts.tryEmit(L.agent.dshChatBackend.stoppedError(it.take(160))) }
                        backendScope.launch { refreshStatus() }
                    }
                    "spawned" -> backendScope.launch(worker) {
                        refreshJobs()
                        refreshStatus()
                        refreshModelsNow(start = false)
                    }
                    "installed" -> backendScope.launch { refreshStatus() }
                }
                publishConversations()
                emitNow()
            }
            "bridge_line" -> {
                f.long("seq")?.let { seq ->
                    val expected = eventsCursor.since
                    if (!eventsCursor.accept(seq)) return
                    if (expected >= 0 && seq > expected) resync()
                }
                val d = f.o("data") ?: return
                val method = d.str("method") ?: return
                val params = d.o("params") ?: JsonObject(emptyMap())
                val key = f.str("key")
                if (d.containsKey("id") && key != null) {
                    val p = pendingOf(key, method, params)
                    if (skipQuestions && p.isQuestion && !p.isPlanReview && p.sessionId == attachedId) {
                        client.reply(key, buildJsonObject { put("cancelled", true) })
                        return
                    }
                    pendingAll[key] = p
                    // (a subagent's request shows in its parent chat)
                    emitNow()
                } else {
                    handleNotification(method, params, key)
                }
            }
            "bridge_live" -> {
                val items = f.o("data").o("params").a("items") ?: return
                var changed = false
                for (it in items) {
                    val item = it.obj() ?: continue
                    if (item.str("type") == "plugin") {
                        settings.emitPluginEvent(item)
                        continue
                    }
                    if (item.str("sessionId") == attachedId && transcript.applyLive(item)) changed = true
                }
                if (changed) emitSoon()
            }
        }
    }

    private fun pendingOf(key: String, method: String, params: JsonObject) = DshPending(key, method, params, params.str("sessionId"))

    private suspend fun handleNotification(method: String, p: JsonObject, key: String?) {
        val sid = p.str("sessionId")
        when (method) {
            "antigem/request-resolved", "user-question.cancelled" -> {
                val k = key ?: p.str("key")
                if (k != null && pendingAll.remove(k) != null) emitNow()
                return
            }
            "subagent.started", "subagent.finished" -> {
                scheduleRefresh()
                return
            }
            "session.status" -> {
                if (sid == null) return
                val busy = p.str("status") == "running"
                val changed = if (busy) running.add(sid) else running.remove(sid)
                if (changed) publishConversations()
                if (sid == attachedId) {
                    if (!busy) jobs.event(sid, "turn/end", null, null)
                    transcript.running = busy
                    emitNow()
                }
                if (!busy) {
                    if (changed) store.onTurnEnded(kind, sid, false, false)
                    if (sid == attachedId) onTurnFinished()
                    scheduleRefresh()
                    drainQueue(sid)
                }
                return
            }
            "session.event" -> {
                if (sid == null) return
                val ev = p.o("event") ?: return
                val type = ev.str("type").orEmpty()
                val d = ev.o("data")
                if (type == "turn/end") {
                    val reason = d.o("reason").str("kind")
                    store.onTurnEnded(kind, sid, reason == "error" || reason == "max-tokens", reason == "aborted" || reason == "interrupted")
                }
                // context for the model only: never shown, never kept
                if (type == "user/message" && d.o("source").str("kind") in HIDDEN_USER_KINDS) return
                if (type == "session/title" && sid !in customTitles) d.str("title")?.takeIf { it.isNotBlank() }?.let { applyTitle(sid, it) }
                if (sid != attachedId) return
                jobs.event(sid, type, d, ev.long("time"))
                if (type == "job/registered" || type == "job/settled") refreshJobs(coalesce = true)
                val changed = transcript.apply(ev)
                if (type in FACT_EVENTS) refreshFacts(type)
                if (type == "turn/end") {
                    emitNow()
                    return
                }
                if (changed) emitSoon()
            }
        }
    }

    /**
     * The chat's plan mode, todo list and context use, read again from its events (on [worker]); [type]: only what an
     * event of that type changes (null: all of them).
     */
    private fun refreshFacts(type: String? = null) {
        if (type == null || type == "plan/mode") transcript.planMode()?.let { _planMode.value = it }
        if (type == null || type == "todo/write") _todos.value = transcript.todos().orEmpty()
        if (type == null || type == "assistant/message" || type == "request/context" || type == "compaction/end") _contextInfo.value = transcript.contextInfo()
    }

    private fun applyTitle(id: String, title: String, force: Boolean = false) {
        if (!force && id in customTitles) return
        val clean = ai.antigem.data.remote.PromptExpansion.cleanTitle(title).trim().take(80).ifBlank { return }
        lastServerList = lastServerList.map { if (it.id == id) it.copy(title = clean) else it }
        localConversations[id]?.let { localConversations[id] = it.copy(title = clean) }
        publishConversations()
        store.currentConversation.value?.takeIf { it.id == id }?.let { store.currentConversation.value = it.copy(title = clean) }
    }

    /** Everything that may have been missed while the event stream was down (on [worker]). */
    private suspend fun resync() {
        refreshJobs()
        scheduleRefresh()
        attachedId?.takeIf { it in knownSnapshot() }?.let { catchUp(it) }
    }

    private fun scheduleRefresh() {
        if (refreshJob?.isActive == true) return
        refreshJob = backendScope.launch {
            delay(700)
            refreshSessions()
        }
    }

    // streaming deltas arrive many times a second: the UI is updated at most every 80 ms
    private fun emitSoon() {
        if (emitJob?.isActive == true) return
        emitJob = backendScope.launch(worker) {
            delay(80)
            emitNow()
        }
    }

    private fun emitNow() {
        val id = attachedId ?: return
        // a chat opened before the one now wanted: nothing of it goes on screen
        if (wantedId != null && wantedId != id) return
        if (loadingHistory) return
        // a subagent's questions and approvals are answered in its parent chat
        val mine = pendingAll.values.filter { p -> p.sessionId == id || (p.sessionId != null && rootChatOf(p.sessionId) == id) }
        transcript.startLine = if (serverStarting || System.currentTimeMillis() < startLineUntil) L.agent.dshTranscript.startingDsh else null
        // a plan review is approved in the approval panel (the plan shows as markdown there)
        val approvals = mine.filter { !it.isQuestion || it.isPlanReview }
        val awaiting = approvals.mapNotNull { it.callId }.toSet()
        val question = mine.firstOrNull { it.isQuestion && !it.isPlanReview }?.let { q ->
            DshTranscript.Question(q.key, q.params.a("questions").orEmpty().mapNotNull { it.obj() })
        }
        _messages.value = ai.antigem.ui.chat.ChatPerf.emit { transcript.toChatMessages(id, awaiting, question) }
        _pendingApprovals.value = approvals
        _isStreaming.value = transcript.isTurnActive
        _queueTurn.value = transcript.activeTurnSeq?.takeIf { mine.isEmpty() }?.let { QueueTurn(id, it.toString()) }
        publishQueue()
    }

    // ------------------------------------------------------------------ helpers

    private fun defaultWorkspaceUri(): String {
        val path = ai.antigem.data.daemon.IdeDaemonManager.activeProject.value?.path.orEmpty()
        return if (path.isBlank()) "" else if (path.startsWith("file://")) path else "file://$path"
    }

    private fun workspacePath(conv: Conversation): String? = conv.workspaceUri.removePrefix("file://").takeIf { it.startsWith("/") }

    companion object {
        private const val TAG = "DshBackend"
        /** How long the starting line stays after dsh started, unless the model answers first. */
        private const val START_LINE_LINGER_MS = 10_000L
        /** Turns read when a chat opens (older ones: [loadOlderHistory]). */
        private const val TAIL_TURNS = 40
        /** ...or fewer, when those turns are bigger than this (tool output): a page stays quick to load and convert. */
        private const val PAGE_BYTES = 400_000
        /** Messages of the open chat above which [trimToNewest] goes back to its newest turns. */
        private const val TRIM_MESSAGES = 80

        /** dsh's own commands (the SDK's only ones): sent as the message's only text. */
        // (no /permission: dsh mounts its permission presets only with a confining sandbox, which Android has not)
        private val DSH_COMMANDS = setOf("/compact", "/plan", "/goal")
        private val IMAGE_TYPES = setOf("image/png", "image/jpeg", "image/webp", "image/gif")
        /** The app's hidden blocks (no visible label) at the start of a prompt. */
        private val LEADING_HIDDEN = Regex("^(\\s*<antigem-expansion command=\"\">[\\s\\S]*?</antigem-expansion>)+\\s*")
        /** `user/message` kinds that are context for the model only. */
        private val HIDDEN_USER_KINDS = setOf("runtime-context", "skill-catalog", "time-context", "working-directory", "compact-checkpoint")
        /** Events that change the chat's plan mode, todo list or context use. */
        private val FACT_EVENTS = setOf("plan/mode", "todo/write", "assistant/message", "request/context", "compaction/end")

        /** The approval card's id when dsh named no tool call. */
        fun approvalToolId(key: String) = "dsha_" + DshTranscript.safeId(key)

        /** Whether dsh needs to change the model or effort, including resetting the effort to its default. */
        internal fun shouldApplyChatModel(current: DshTranscript.ModelSelection?, want: DshTranscript.ModelSelection): Boolean = current != want

        /** "1M" / "128K". */
        fun tokenLabel(n: Long): String = when {
            n >= 1_000_000 -> {
                val m = Math.round(n / 100_000.0) / 10.0
                if (m % 1.0 == 0.0) "${m.toLong()}M" else String.format(java.util.Locale.US, "%.1fM", m)
            }
            n >= 1000 -> "${(n + 500) / 1000}K"
            else -> n.toString()
        }

        /** dsh's commands and the app's in the "/" menu of a dsh chat. */
        val BUILTIN_COMMANDS get() = listOf(
            ai.antigem.data.remote.SlashCommandItem("compact", "/compact", L.agent.dshChatBackend.summarizeTheChatSoFarTo, "command"),
            ai.antigem.data.remote.SlashCommandItem("plan", "/plan", L.agent.dshChatBackend.planModePlanAndAskFor, "command"),
            // (takes the goal after it: never run on a tap)
            ai.antigem.data.remote.SlashCommandItem("goal", "/goal", L.agent.dshChatBackend.setTheChatsGoalDshWorks, "command", argumentHint = L.agent.codexChatBackend.whatToDo),
            ai.antigem.data.remote.SlashCommandItem("model", "/model", L.agent.dshChatBackend.pickTheModel, "app"),
            ai.antigem.data.remote.SlashCommandItem("settings", "/settings", L.agent.dshChatBackend.providersKeysMcpServersAndPlugins, "app"),
            ai.antigem.data.remote.SlashCommandItem("mcp", "/mcp", L.agent.dshChatBackend.mcpServersDeepseekHarnessCanUse, "app"),
            ai.antigem.data.remote.SlashCommandItem("new", "/new", L.agent.dshChatBackend.startANewDeepseekHarnessChat, "app")
        )
    }
}
