package ai.antigem.data.agent.opencode

import android.app.Application
import android.util.Log
import ai.antigem.data.agent.queue.QueueDelivery
import ai.antigem.data.agent.queue.PendingMessage
import ai.antigem.data.agent.queue.QueueTurn
import ai.antigem.data.agent.AgentChatBackend
import ai.antigem.data.agent.RunningCommand
import ai.antigem.data.agent.RunningCommandKillScope
import ai.antigem.data.agent.bridgeCommands
import ai.antigem.data.agent.canStop
import ai.antigem.data.agent.ChatSessionStore
import ai.antigem.data.memory.MAX_CHAT_PAGE_BYTES
import ai.antigem.data.memory.MemoryPageTooLarge
import ai.antigem.data.remote.dto.AskQuestionResponseItemDto
import ai.antigem.domain.model.AgentKind
import ai.antigem.domain.model.AiModel
import ai.antigem.domain.model.ChatAttachment
import ai.antigem.domain.model.ChatMessage
import ai.antigem.domain.model.Conversation
import ai.antigem.domain.model.ToolCall
import ai.antigem.data.agent.claude.isBridgeUnreachable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.security.SecureRandom
import ai.antigem.i18n.L

/** Whether OpenCode can be used, as the chat screen and the settings show it. */
enum class OpenCodeState(private val labelText: () -> String) {
    CHECKING({ L.agent.openCodeChatBackend.checking }),
    READY({ L.agent.openCodeChatBackend.ready }),
    NOT_INSTALLED({ L.agent.openCodeChatBackend.notInstalled }),
    DISABLED({ L.agent.openCodeChatBackend.turnedOffOnTheServer }),
    OUTDATED({ L.agent.openCodeChatBackend.serverUpdateNeeded }),
    OFFLINE({ L.agent.openCodeChatBackend.serverOffline }),
    ERROR({ L.agent.openCodeChatBackend.error });
    val label: String get() = labelText()

    /** Sending a message cannot work in this state. */
    val isBlocking get() = this == NOT_INSTALLED || this == DISABLED || this == OUTDATED || this == OFFLINE
}

/** One agent of OpenCode (build, plan, or the user's own). */
data class OpenCodeAgent(val id: String, val name: String, val description: String)

/** A provider OpenCode knows (built-in integration or a custom one). */
data class OpenCodeProviderInfo(val id: String, val name: String)

/**
 * OpenCode chat backend. The bridge runs one `opencode serve` for every OpenCode chat; this class reads sessions and
 * their messages from its API, follows its live event stream (one connection for all chats), and sends prompts,
 * stops, approvals and answers. [OpenCodeTranscript] turns the open chat into the shared chat UI's messages.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OpenCodeChatBackend(
    private val application: Application,
    private val backendScope: CoroutineScope,
    private val store: ChatSessionStore,
    val prefs: OpenCodePreferences,
    val client: OpenCodeBridgeClient = OpenCodeBridgeClient(),
    /** Model and agent picked in this backend become the defaults for new chats (false for Jarvis' own chat). */
    private val rememberChoices: Boolean = true,
    /** Extra permission rules for every chat of this backend (Jarvis' chat: no question forms nobody sees). */
    private val extraRules: List<JsonObject> = emptyList(),
    /** Big tool outputs of a loaded history come as previews, read whole when their card is opened (the chat screen's chats only). */
    private val toolPreviews: Boolean = false
) : AgentChatBackend {

    override val kind = AgentKind.OPENCODE

    private val _conversations = MutableStateFlow<List<Conversation>>(emptyList())
    override val conversations: StateFlow<List<Conversation>> = _conversations.asStateFlow()
    override val currentConversation: StateFlow<Conversation?> = store.currentConversation.asStateFlow()
    // OpenCode keeps its own message state like Claude: the other agents never touch it
    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    override val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()
    private val _conversationError = MutableStateFlow<String?>(null)
    override val conversationError: StateFlow<String?> = _conversationError.asStateFlow()
    private val _isStreaming = MutableStateFlow(false)
    override val isStreaming: StateFlow<Boolean> = _isStreaming.asStateFlow()
    private val _queueTurn = MutableStateFlow<QueueTurn?>(null)
    override val queueTurn: StateFlow<QueueTurn?> = _queueTurn.asStateFlow()
    override val runningCommands = bridgeCommands(backendScope, client::commands)
    private val _isLoadingConversation = MutableStateFlow(false)
    override val isLoadingConversation: StateFlow<Boolean> = _isLoadingConversation.asStateFlow()

    /** A turn of the chat on screen is running (also while it waits for an approval). */
    val isCurrentChatActivelyRunning: StateFlow<Boolean> = _isStreaming.asStateFlow()

    private val _state = MutableStateFlow(OpenCodeState.CHECKING)
    val state: StateFlow<OpenCodeState> = _state.asStateFlow()

    /** Set by Teams for a member's chat: the bridge's hidden `crew-…` agent the session is created with. */
    @Volatile
    var teamAgent: String? = null
    private val _status = MutableStateFlow<OpenCodeStatus?>(null)
    /** The bridge's last status answer (version, binary, error). */
    val status: StateFlow<OpenCodeStatus?> = _status.asStateFlow()

    private val _allModels = MutableStateFlow<List<AiModel>>(emptyList())
    /** Every model OpenCode offers, including the ones turned off in Settings → OpenCode → Providers. */
    val allModels: StateFlow<List<AiModel>> = _allModels.asStateFlow()
    private val _availableModels = MutableStateFlow<List<AiModel>>(emptyList())
    /** The models in the picker: [allModels] minus the turned-off models and providers. */
    val availableModels: StateFlow<List<AiModel>> = _availableModels.asStateFlow()
    /** OpenCode's default model ("provider/model"), from the last model refresh. */
    private var defaultModelId: String? = null
    val hiddenModels: StateFlow<Set<String>> = prefs.hiddenModels
    val hiddenProviders: StateFlow<Set<String>> = prefs.hiddenProviders
    private val _modelsError = MutableStateFlow<String?>(null)
    val modelsError: StateFlow<String?> = _modelsError.asStateFlow()
    private val _isRefreshingModels = MutableStateFlow(false)
    val isRefreshingModels: StateFlow<Boolean> = _isRefreshingModels.asStateFlow()
    private val _selectedModelId = MutableStateFlow(prefs.model.value)
    /** "provider/model" of the chat on screen (blank until OpenCode's default is known). */
    val selectedModelId: StateFlow<String> = _selectedModelId.asStateFlow()
    private val _providers = MutableStateFlow<List<OpenCodeProviderInfo>>(emptyList())
    val providers: StateFlow<List<OpenCodeProviderInfo>> = _providers.asStateFlow()

    private val _modelVariants = MutableStateFlow<Map<String, List<String>>>(emptyMap())
    /** Each model's thinking levels ("provider/model" → OpenCode's variant ids: "low", "high", "none"…), from the model list. */
    val modelVariants: StateFlow<Map<String, List<String>>> = _modelVariants.asStateFlow()
    private val _variant = MutableStateFlow<String?>(null)
    /** Thinking level of the chat on screen (a variant of its model); null = the model's default. */
    val variant: StateFlow<String?> = _variant.asStateFlow()

    private val _agents = MutableStateFlow<List<OpenCodeAgent>>(emptyList())
    val agents: StateFlow<List<OpenCodeAgent>> = _agents.asStateFlow()
    private val _agent = MutableStateFlow(prefs.agent.value)
    /** Agent of the chat on screen (build / plan / …). */
    val agent: StateFlow<String> = _agent.asStateFlow()
    val permissionMode: StateFlow<String> = prefs.permissionMode

    private val _pendingPermissions = MutableStateFlow<List<OpenCodeTranscript.Permission>>(emptyList())
    val pendingPermissions: StateFlow<List<OpenCodeTranscript.Permission>> = _pendingPermissions.asStateFlow()

    private val _notice = MutableStateFlow<Pair<String, String>?>(null)
    /** Retry / compaction notice of the chat on screen, scoped to its session id so it never leaks across chats. */
    val notice: StateFlow<String?> = combine(_notice, store.currentConversation) { n, conv ->
        if (n != null && conv != null && conv.agent == AgentKind.OPENCODE && conv.id == n.first) n.second else null
    }.stateIn(backendScope, SharingStarted.Eagerly, null)

    private val _cliJob = MutableStateFlow<OpenCodeCliJob?>(null)
    /** The last install / update of OpenCode started from the app. */
    val cliJob: StateFlow<OpenCodeCliJob?> = _cliJob.asStateFlow()

    private val _connectedProviders = MutableStateFlow<List<String>>(emptyList())
    /** Names of the built-in providers that have a saved key (OpenCode's own free models need none). */
    val connectedProviders: StateFlow<List<String>> = _connectedProviders.asStateFlow()

    private val _toasts = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toasts: SharedFlow<String> = _toasts

    /** Called after each finished turn. */
    var onTurnFinished: () -> Unit = {}

    // ---- below: only touched on [worker]
    private val worker = Dispatchers.Default.limitedParallelism(1)
    private val transcript = OpenCodeTranscript()
    private var attachedId: String? = null
    private var attachmentVersion = 0L
    /** Chats whose last full load stopped at its page limit: their older messages are not in the chat (the prompt list says so). */
    private val olderNotLoaded: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** Whether the chat [id] has older messages than the ones loaded (read by the prompt list when it opens). */
    override fun hasOlderHistory(id: String): Boolean = id in olderNotLoaded

    /** Target bytes for a chat's newest messages (absent: [PAGE_BYTES]); [loadOlder] raises it. */
    private val bytesWanted = java.util.concurrent.ConcurrentHashMap<String, Int>()
    /** Bytes received by the last full load. [loadOlder] wants more than that. */
    private val bytesLoaded = java.util.concurrent.ConcurrentHashMap<String, Int>()
    @Volatile private var loadingOlder = false

    override fun trimToNewest() {
        val id = store.currentConversation.value?.id ?: return
        if (loadingOlder || transcript.isTurnActive || _messages.value.size <= TRIM_MESSAGES) return
        loadingOlder = true
        backendScope.launch(worker) {
            try {
                if (attachedId != id || transcript.isTurnActive) return@launch
                bytesWanted.remove(id)
                bytesLoaded.remove(id)
                reload(id)
            } finally {
                loadingOlder = false
            }
        }
    }

    /** Cards whose full message is being read (each once at a time). */
    private val detailsLoading: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    override fun requestToolDetail(toolCall: ToolCall) {
        if (!toolPreviews || !toolCall.detailPending) return
        val id = store.currentConversation.value?.id ?: return
        if (!detailsLoading.add(toolCall.id)) return
        backendScope.launch(worker) {
            try {
                if (attachedId != id) return@launch
                val msgId = transcript.messageOfTool(toolCall.id) ?: return@launch
                // OpenCode's own read of one message: whole (no preview)
                val full = client.get("/session/$id/message/$msgId").getOrNull().obj().o("data") ?: return@launch
                if (attachedId == id && transcript.applyFullMessage(full)) emitNow()
            } finally {
                detailsLoading.remove(toolCall.id)
            }
        }
    }

    override fun loadOlder() {
        val id = store.currentConversation.value?.id ?: return
        if (id !in olderNotLoaded || loadingOlder) return
        loadingOlder = true
        backendScope.launch(worker) {
            try {
                if (attachedId != id) return@launch
                bytesWanted[id] = maxOf(bytesWanted[id] ?: PAGE_BYTES, bytesLoaded[id] ?: 0) + PAGE_BYTES
                reload(id)
            } finally {
                loadingOlder = false
            }
        }
    }
    /** Sessions that exist on the server (a new chat exists only in the app until its first message). */
    private val created = HashSet<String>()
    private val running = HashSet<String>()
    private val localConversations = LinkedHashMap<String, Conversation>()
    private var loopJob: Job? = null
    private var eventsJob: Job? = null
    private var emitJob: Job? = null
    private var refreshJob: Job? = null
    @Volatile private var modelsJob: Job? = null
    private val modelsRefreshSeq = java.util.concurrent.atomic.AtomicLong(0)
    @Volatile private var agentsJob: Job? = null
    private var connected = false
    private val activeTurns = HashMap<String, ActiveTurn>()
    private var watchdogJob: Job? = null

    private data class ModelChoice(val modelId: String, val variant: String?, val seq: Long)
    private val modelSyncLock = Any()
    /** Latest model/variant chosen locally for a session, kept until confirmed by the server. */
    private val pendingModels = HashMap<String, ModelChoice>()
    /** Model/variant last confirmed on the OpenCode server for a session. */
    private val syncedModels = HashMap<String, ModelChoice>()
    /** In-flight `POST /session/{id}/model` request per session, awaited before `/prompt` or `/command`. */
    private val pendingModelJobs = HashMap<String, Job>()
    private var modelChangeSeq = 0L

    internal class ActiveTurn(val startedAt: Long, private var selectedModelId: String?) {
        var lastActivityAt = startedAt
        var stepModelId: String? = null
        val modelId: String? get() = stepModelId ?: selectedModelId
        var timeoutReported = false
        var timeoutInterruptAccepted = false

        /** Restores missing information on attach while keeping the known model and activity time. */
        fun restoreModel(historyModelId: String?, sessionModelId: String?) {
            if (stepModelId == null) stepModelId = historyModelId
            if (selectedModelId.isNullOrBlank()) selectedModelId = sessionModelId
        }
    }
    /** Custom provider id → per-provider timeout_sec (> 0), kept in sync when models/providers refresh. */
    @Volatile private var customProviderTimeouts: Map<String, Int> = emptyMap()
    // retries counted for chats that are not open (the open one counts in its transcript)
    private val retriesBySession = HashMap<String, Int>()

    // ------------------------------------------------------------------ "/" menu: OpenCode's commands and skills

    private val _slashCommands = MutableStateFlow<List<ai.antigem.data.remote.SlashCommandItem>>(emptyList())
    /** OpenCode's commands (/init, /review…) and skills for the "/" menu, of the open chat's folder. */
    val slashCommands: StateFlow<List<ai.antigem.data.remote.SlashCommandItem>> = _slashCommands.asStateFlow()
    @Volatile private var commandNames: Set<String> = emptySet()
    @Volatile private var skillIds: Set<String> = emptySet()
    private var slashJob: Job? = null
    private var slashDirectory: String? = null

    private fun commandDirectory() =
        store.currentConversation.value?.takeIf { it.agent == AgentKind.OPENCODE }?.let { workspacePath(it) }
            ?: defaultWorkspaceUri().removePrefix("file://").takeIf { it.startsWith("/") }

    /**
     * Reads OpenCode's commands and skills for the open chat's folder (else the active project). OpenCode builds its skill
     * list a few seconds after it starts, so an empty answer is asked again.
     */
    fun refreshSlashCommands() {
        slashJob?.cancel()
        val dir = commandDirectory()
        if (dir != slashDirectory) {
            slashDirectory = dir
            commandNames = emptySet()
            skillIds = emptySet()
            _slashCommands.value = emptyList()
        }
        slashJob = backendScope.launch {
            delay(300) // a burst of skill.updated / command.updated events makes one read
            val q = dir?.let { "?directory=" + java.net.URLEncoder.encode(it, "UTF-8") }.orEmpty()
            for (attempt in 0 until 4) {
                val commands = client.get("/command$q").getOrNull()?.obj()?.a("data").orEmpty().mapNotNull { it.obj() }
                val skills = client.get("/skill$q").getOrNull()?.obj()?.a("data").orEmpty().mapNotNull { it.obj() }
                if (skills.isEmpty() && attempt < 3) {
                    delay(3_000)
                    continue
                }
                val cmdItems = commands.mapNotNull { c ->
                    val n = c.str("name") ?: return@mapNotNull null
                    ai.antigem.data.remote.SlashCommandItem(n, "/$n", c.str("description").orEmpty(), type = "command")
                }
                val skillItems = skills.mapNotNull { sk ->
                    val id = sk.str("id") ?: return@mapNotNull null
                    if (cmdItems.any { it.name == id }) return@mapNotNull null
                    ai.antigem.data.remote.SlashCommandItem(
                        id, "/$id",
                        (sk.str("description").orEmpty()).lines().firstOrNull { it.isNotBlank() }.orEmpty(),
                        type = "skill", argumentHint = L.agent.openCodeChatBackend.whatToDo
                    )
                }
                if (!isActive || dir != commandDirectory()) return@launch
                commandNames = cmdItems.map { it.name }.toSet()
                skillIds = skillItems.map { it.name }.toSet()
                _slashCommands.value = cmdItems + skillItems.sortedBy { it.name.lowercase() }
                break
            }
        }
    }

    // ------------------------------------------------------------------ lifecycle

    /** OpenCode is enabled: check the server, load models and chats, follow the event stream. */
    fun start() {
        if (loopJob?.isActive == true) return
        loopJob = backendScope.launch {
            refreshStatus()
            refreshModels()
            refreshAgents()
            refreshSlashCommands()
            while (isActive) {
                refreshSessions()
                delay(if (_state.value == OpenCodeState.READY) 60_000 else 15_000)
                if (_state.value != OpenCodeState.READY) refreshStatus()
            }
        }
        eventsJob = backendScope.launch(worker) {
            client.events(
                onConnected = {
                    backendScope.launch(worker) {
                        connected = true
                        if (_state.value != OpenCodeState.READY) refreshStatus()
                        if ((_allModels.value.isEmpty() || _modelsError.value != null) && modelsJob?.isActive != true) refreshModels()
                        if (_agents.value.isEmpty() && agentsJob?.isActive != true) refreshAgents()
                        resync()
                    }
                },
                onDisconnected = { e ->
                    connected = false
                    if (e is OpenCodeUnavailableException) {
                        _state.value = if (e.disabled) OpenCodeState.DISABLED else OpenCodeState.OUTDATED
                    } else if (_state.value == OpenCodeState.READY) {
                        // the stream dropped (bridge stopped?): READY is never re-checked otherwise, so the dot stayed green
                        backendScope.launch(worker) { if (_state.value == OpenCodeState.READY) refreshStatus() }
                    }
                }
            ).collect { handleEvent(it) }
        }
    }

    /** OpenCode was turned off: stop everything and forget its chats. */
    fun stop() {
        loopJob?.cancel(); loopJob = null
        eventsJob?.cancel(); eventsJob = null
        modelsJob?.cancel(); modelsJob = null
        agentsJob?.cancel(); agentsJob = null
        detach()
        _conversations.value = emptyList()
        synchronized(modelSyncLock) {
            pendingModelJobs.values.forEach { it.cancel() }
            pendingModelJobs.clear()
            pendingModels.clear()
            syncedModels.clear()
        }
        backendScope.launch(worker) {
            localConversations.clear()
            activeTurns.clear()
        }
    }

    /** Leaves the chat on screen (another agent's chat opens). */
    fun detach() {
        _isStreaming.value = false
        _isLoadingConversation.value = false
        _pendingPermissions.value = emptyList()
        _notice.value = null
        backendScope.launch(worker) {
            attachTranscript(null)
            _messages.value = emptyList()
            _isStreaming.value = false
            _pendingPermissions.value = emptyList()
            _notice.value = null
        }
    }

    private fun attachTranscript(id: String?) {
        emitJob?.cancel()
        emitJob = null
        _queueTurn.value = null
        watchdogJob?.cancel()
        watchdogJob = null
        attachedId = id
        attachmentVersion++
        transcript.reset(id.orEmpty())
    }

    override fun retryConnections() {
        backendScope.launch {
            refreshStatus(showProgress = true)
            refreshModels()
            refreshSessions()
        }
    }

    override fun checkpointKey(message: ChatMessage): String? =
        message.id.takeIf { message.role == ai.antigem.domain.model.MessageRole.USER && it.isNotBlank() }

    override fun onAppForegrounded() {
        backendScope.launch {
            if (_state.value != OpenCodeState.READY) refreshStatus()
            if ((_allModels.value.isEmpty() || _modelsError.value != null) && modelsJob?.isActive != true) refreshModels()
            if (_agents.value.isEmpty() && agentsJob?.isActive != true) refreshAgents()
            refreshSessions()
            backendScope.launch(worker) { attachedId?.takeIf { it in created }?.let { reload(it, latestOnly = true) } }
        }
    }

    /**
     * Asks the bridge whether OpenCode is there. Right after the app starts the local server is still coming up: an
     * unreachable bridge then keeps "Checking…" and is asked again every 2 s (like Claude Code and Antigravity's
     * start-up grace) instead of showing OpenCode as unavailable. [showProgress]: a re-check the user asked for shows
     * "Checking…" meanwhile (the periodic one does not, so the state does not flicker).
     */
    suspend fun refreshStatus(showProgress: Boolean = false) {
        if (showProgress && _state.value != OpenCodeState.READY) _state.value = OpenCodeState.CHECKING
        var result = client.status()
        while (result.exceptionOrNull()?.isBridgeUnreachable() == true &&
            ai.antigem.data.agent.claude.BridgeStartup.isStartingUp()
        ) {
            if (_state.value != OpenCodeState.READY) _state.value = OpenCodeState.CHECKING
            delay(2_000)
            result = client.status()
        }
        if (result.isSuccess) ai.antigem.data.agent.claude.BridgeStartup.markReached()
        result
            .onSuccess { st ->
                _status.value = st
                _state.value = if (st.installed) OpenCodeState.READY else OpenCodeState.NOT_INSTALLED
            }
            .onFailure { e ->
                _state.value = when {
                    e is OpenCodeUnavailableException && e.disabled -> OpenCodeState.DISABLED
                    e is OpenCodeUnavailableException && e.outdated -> OpenCodeState.OUTDATED
                    e is java.io.IOException -> OpenCodeState.OFFLINE
                    else -> OpenCodeState.ERROR
                }
                _status.value = OpenCodeStatus(error = e.message)
            }
    }

    suspend fun uninstallInfo(): Result<ai.antigem.ui.agents.AgentUninstallInfo> = client.uninstallInfo()

    /** Installs ("install"), updates ("update"), or uninstalls ("uninstall") OpenCode on the server and follows the job's log. */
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
                            _toasts.tryEmit(
                                if (!ok) "OpenCode $action failed"
                                else when (action) {
                                    "install" -> "OpenCode installed"
                                    "uninstall" -> "OpenCode uninstalled"
                                    else -> "OpenCode is up to date"
                                }
                            )
                            refreshStatus()
                            if (ok) {
                                // syncs or removes `$PREFIX/bin/opencode` right away, not only after the next restart
                                ai.antigem.data.local.LocalEnvironmentManager.ensureOpenCodeWrapper(application)
                                if (action == "uninstall") {
                                    _allModels.value = emptyList()
                                    _availableModels.value = emptyList()
                                    _providers.value = emptyList()
                                    _connectedProviders.value = emptyList()
                                    _agents.value = emptyList()
                                    if (deleteData) _conversations.value = emptyList()
                                } else {
                                    refreshModels()
                                    refreshAgents()
                                    refreshSessions()
                                }
                            }
                            break
                        }
                    }
                }
                .onFailure { _toasts.tryEmit("Could not start the $action: ${it.message}") }
        }
    }

    /** Picks up a job that is still running (the settings page was reopened). */
    fun refreshCliJob() {
        backendScope.launch { client.cliJob().getOrNull()?.let { _cliJob.value = it } }
    }

    fun restartServer(onDone: (String?) -> Unit = {}) {
        backendScope.launch {
            val r = client.restart()
            refreshStatus()
            refreshModels()
            onDone(r.exceptionOrNull()?.message)
        }
    }

    // ------------------------------------------------------------------ models, agents, sessions

    fun refreshModels(delayMs: Long = 0L) {
        val seq = modelsRefreshSeq.incrementAndGet()
        modelsJob?.cancel()
        modelsJob = backendScope.launch {
            _isRefreshingModels.value = true
            try {
                if (delayMs > 0L) delay(delayMs)
                for (attempt in 0 until 4) {
                    if (modelsRefreshSeq.get() != seq) return@launch
                    client.get("/integration").getOrNull().obj().a("data")?.let { list ->
                        _connectedProviders.value = list.mapNotNull { it.obj() }
                            .filter { it.a("connections").orEmpty().isNotEmpty() }
                            .map { it.str("name") ?: it.str("id").orEmpty() }
                    }
                    client.customProviders().getOrNull()?.let { list ->
                        customProviderTimeouts = list.filter { it.timeout_sec > 0 }.associate { it.id to it.timeout_sec }
                    }
                    val providerNames = client.get("/provider").getOrNull().obj().a("data").orEmpty()
                        .mapNotNull { p -> p.obj()?.let { OpenCodeProviderInfo(it.str("id") ?: return@mapNotNull null, it.str("name") ?: it.str("id")!!) } }
                    if (providerNames.isNotEmpty() || attempt == 3) _providers.value = providerNames
                    val names = providerNames.associate { it.id to it.name }
                    val default = client.get("/model/default").getOrNull().obj().o("data")
                    val defaultId = default?.let { "${it.str("providerID")}/${it.str("id")}" }
                    val modelRes = client.get("/model")
                    if (modelsRefreshSeq.get() != seq) return@launch
                    val res = modelRes.getOrNull()
                    val list = res?.obj()?.a("data").orEmpty().mapNotNull { it.obj() }
                        .filter { (it.str("type") ?: "chat") == "chat" && it.bool("enabled") != false && it.str("status") != "deprecated" }
                        .map { m ->
                            val provider = m.str("providerID").orEmpty()
                            val id = "$provider/${m.str("id")}"
                            val free = m.a("cost").orEmpty().firstOrNull().obj()?.let { c -> (c.dbl("input") ?: 1.0) == 0.0 && (c.dbl("output") ?: 1.0) == 0.0 } == true
                            AiModel(
                                id = id,
                                displayName = m.str("name") ?: m.str("id").orEmpty(),
                                description = buildString {
                                    append(names[provider] ?: provider)
                                    m.o("limit").long("context")?.takeIf { it > 0 }?.let { append(L.agent.openCodeChatBackend.valueKContext(it / 1000)) }
                                    if (free) append(L.agent.openCodeChatBackend.free)
                                },
                                isDefault = id == defaultId,
                                key = id,
                                baseName = names[provider] ?: provider,
                                supportsThinking = m.o("capabilities").bool("reasoning") == true || m.o("compatibility").str("reasoningField") != null || m.a("variants").orEmpty().isNotEmpty(),
                                // OpenCode does not pass images to a model whose input lacks "image" (it tells the model it cannot read them)
                                supportsImages = m.o("capabilities").a("input")?.let { input ->
                                    input.any { (it as? JsonPrimitive)?.content?.startsWith("image") == true }
                                }
                            )
                        }
                        .sortedWith(compareBy({ !it.isDefault }, { it.baseName.lowercase() }, { it.displayName.lowercase() }))
                    // OpenCode answers /api/info before its providers and models finish booting; retry briefly on empty or transient failure.
                    if ((res == null || list.isEmpty()) && attempt < 3) {
                        delay(1_500)
                        continue
                    }
                    if (res != null) {
                        _modelVariants.value = res.obj().a("data").orEmpty().mapNotNull { it.obj() }.associate { m ->
                            "${m.str("providerID").orEmpty()}/${m.str("id")}" to m.a("variants").orEmpty().mapNotNull { v -> v.obj().str("id") }
                        }.filterValues { it.isNotEmpty() }
                        _allModels.value = list
                        defaultModelId = defaultId
                        publishModels()
                    } else {
                        _modelsError.value = modelRes.exceptionOrNull()?.message
                    }
                    break
                }
            } finally {
                if (modelsRefreshSeq.get() == seq) _isRefreshingModels.value = false
            }
        }
    }

    /** The provider id of a "provider/model" id. */
    fun providerOf(modelId: String): String = modelId.substringBefore('/')

    /** The model OpenCode uses when no explicit model is chosen (server default, else saved preference). */
    fun resolvedDefaultModel(): String =
        defaultModelId?.takeIf { it.isNotBlank() }
            ?: prefs.model.value.takeIf { it.isNotBlank() }
            ?: _availableModels.value.firstOrNull()?.id.orEmpty()

    fun isModelVisible(modelId: String): Boolean =
        providerOf(modelId) !in prefs.hiddenProviders.value && modelId !in prefs.hiddenModels.value

    /** Turns one model on or off in the picker. */
    fun setModelEnabled(modelId: String, enabled: Boolean) {
        prefs.setHiddenModels(if (enabled) prefs.hiddenModels.value - modelId else prefs.hiddenModels.value + modelId)
        publishModels()
    }

    /** Turns a whole provider on or off in the picker; its models keep their own on/off for when it is back on. */
    fun setProviderEnabled(providerId: String, enabled: Boolean) {
        prefs.setHiddenProviders(if (enabled) prefs.hiddenProviders.value - providerId else prefs.hiddenProviders.value + providerId)
        publishModels()
    }

    /** Turns every model of a provider on or off at once. */
    fun setProviderModelsEnabled(providerId: String, enabled: Boolean) {
        val ids = _allModels.value.map { it.id }.filter { providerOf(it) == providerId }.toSet()
        prefs.setHiddenModels(if (enabled) prefs.hiddenModels.value - ids else prefs.hiddenModels.value + ids)
        publishModels()
    }

    /**
     * Puts the turned-on models of [allModels] in the picker, and picks the chat's model again when it is gone:
     * what was picked before (if still there), else OpenCode's default, else the first one.
     */
    private fun publishModels() {
        val all = _allModels.value
        val list = all.filter { isModelVisible(it.id) }
        _availableModels.value = list
        _modelsError.value = when {
            all.isEmpty() -> L.agent.openCodeChatBackend.noModelsConnectAProviderIn
            list.isEmpty() -> L.agent.openCodeChatBackend.allModelsAreTurnedOffTurn
            else -> null
        }
        val cur = _selectedModelId.value
        if (cur.isBlank() || list.none { it.id == cur }) {
            val pick = prefs.model.value.takeIf { p -> list.any { it.id == p } }
                ?: defaultModelId?.takeIf { d -> list.any { it.id == d } }
                ?: list.firstOrNull()?.id.orEmpty()
            if (store.currentConversation.value?.agent != AgentKind.OPENCODE || store.currentConversation.value?.id !in createdSnapshot()) {
                _selectedModelId.value = pick
                _variant.value = rememberedVariant(pick)
            }
        }
    }

    private fun createdSnapshot(): Set<String> = synchronized(created) { created.toSet() }

    /** A fresh local draft has no web page until OpenCode creates its session. */
    fun webSessionId(): String? = currentConversation.value?.id?.takeIf { id -> synchronized(created) { id in created } }

    fun refreshAgents(delayMs: Long = 0L) {
        agentsJob?.cancel()
        agentsJob = backendScope.launch {
            if (delayMs > 0L) delay(delayMs)
            client.get("/agent").onSuccess { res ->
                _agents.value = res.obj().a("data").orEmpty().mapNotNull { it.obj() }
                    .filter { it.bool("hidden") != true && it.str("mode") != "subagent" }
                    .map { OpenCodeAgent(it.str("id").orEmpty(), it.str("name") ?: it.str("id").orEmpty(), it.str("description").orEmpty()) }
            }
        }
    }

    suspend fun refreshSessions() {
        val res = client.get("/session?limit=200&parentID=null").getOrElse { return }
        // sub-agent sessions (made by the task tool) have a parentID: the sidebar nests them under their chat
        val all = client.get("/session?limit=300").getOrNull()
        val pollStartedAt = System.nanoTime()
        val active = client.get("/session/active").getOrNull().obj().o("data")
        val roots = res.obj().a("data").orEmpty().mapNotNull { it.obj() }
        val children = all.obj().a("data").orEmpty().mapNotNull { it.obj() }.filter { !it.str("parentID").isNullOrBlank() }
        val list = (roots + children).mapNotNull { s -> conversationOf(s, active) }.distinctBy { it.id }
        backendScope.launch(worker) {
            synchronized(created) { list.forEach { created.add(it.id) } }
            running.clear()
            active?.keys?.let { running.addAll(it) }
            val serverIds = list.map { it.id }.toSet()
            localConversations.keys.removeAll(serverIds)
            publishConversations(list)
            // Self-heal if a compaction or turn end event was missed while the SSE stream stayed open.
            val currentId = attachedId
            if (active != null && currentId != null && currentId in serverIds && currentId !in running &&
                (transcript.isTurnActive || transcript.compacting)
            ) {
                val turn = activeTurns[currentId]
                if (turn == null || turn.startedAt < pollStartedAt) reload(currentId, latestOnly = true)
            }
        }
    }

    private var lastServerList: List<Conversation> = emptyList()

    private fun publishConversations(serverList: List<Conversation>? = null) {
        if (serverList != null) lastServerList = serverList
        val merged = (localConversations.values + lastServerList.map { c -> c.copy(isRunning = c.id in running) })
            .distinctBy { it.id }
            .sortedByDescending { it.updatedAt }
        _conversations.value = merged
    }

    private fun conversationOf(s: JsonObject, active: JsonObject?): Conversation? {
        val id = s.str("id") ?: return null
        val dir = s.o("location").str("directory").orEmpty()
        return Conversation(
            id = id,
            title = s.str("title")?.let { ai.antigem.data.remote.PromptExpansion.cleanTitle(it) }?.takeIf { it.isNotBlank() } ?: "New Chat",
            modelId = OpenCodeTranscript.modelRef(s.o("model")).orEmpty(),
            sessionId = id,
            createdAt = s.o("time").long("created") ?: 0L,
            updatedAt = s.o("time").long("updated") ?: 0L,
            isRunning = active?.containsKey(id) == true,
            workspaceUri = if (dir.isBlank()) "" else "file://$dir",
            parentConversationId = s.str("parentID")?.takeIf { it.isNotBlank() },
            // a sub-agent session is named after its task; the agent that ran it (e.g. "explore") labels it
            subagentRole = s.str("parentID")?.takeIf { it.isNotBlank() }?.let { s.str("title")?.takeIf { t -> t.isNotBlank() } ?: s.str("agent") },
            subagentTypeName = s.str("parentID")?.takeIf { it.isNotBlank() }?.let { s.str("agent") },
            agent = AgentKind.OPENCODE,
            archived = s.o("time").long("archived") != null
        )
    }

    // ------------------------------------------------------------------ AgentChatBackend

    override fun startNewChat(draft: Conversation?) {
        val id = draft?.id ?: newId("ses", descending = true)
        val conv = draft ?: Conversation(
            id = id,
            title = "New Chat",
            modelId = _selectedModelId.value,
            sessionId = id,
            workspaceUri = defaultWorkspaceUri(),
            agent = AgentKind.OPENCODE
        )
        _selectedModelId.value = draft?.modelId?.takeIf { it.isNotBlank() } ?: prefs.model.value.takeIf { p -> _availableModels.value.any { it.id == p } } ?: _selectedModelId.value
        _variant.value = rememberedVariant(_selectedModelId.value)
        _agent.value = prefs.agent.value
        // The worker resets the transcript later. Never publish the new id with the old messages.
        _messages.value = emptyList()
        store.currentConversation.value = conv.copy(modelId = _selectedModelId.value)
        _conversationError.value = null
        _isLoadingConversation.value = false
        _isStreaming.value = false
        _pendingPermissions.value = emptyList()
        _notice.value = null
        backendScope.launch(worker) {
            attachTranscript(id)
            emitNow()
        }
        if ((_allModels.value.isEmpty() || _modelsError.value != null) && modelsJob?.isActive != true) refreshModels()
        if (_agents.value.isEmpty() && agentsJob?.isActive != true) refreshAgents()
    }

    /** The folder of the fresh chat (nothing sent yet). */
    fun setWorkspaceOfNewChat(path: String) {
        val conv = store.currentConversation.value ?: return
        if (conv.agent != AgentKind.OPENCODE || conv.id in createdSnapshot() || path.isBlank()) return
        store.currentConversation.value = conv.copy(workspaceUri = if (path.startsWith("file://")) path else "file://$path")
    }

    override fun selectConversation(id: String) {
        val conv = _conversations.value.find { it.id == id }
            ?: Conversation(id = id, title = L.agent.openCodeChatBackend.opencodeChat, sessionId = id, agent = AgentKind.OPENCODE)
        synchronized(created) { created.add(id) }
        store.currentConversation.value = conv
        val pending = synchronized(modelSyncLock) { pendingModels[id] }
        if (pending != null) {
            _selectedModelId.value = pending.modelId
            _variant.value = pending.variant
        } else {
            if (conv.modelId.isNotBlank()) _selectedModelId.value = conv.modelId
            _variant.value = null
        }
        _conversationError.value = null
        _isLoadingConversation.value = true
        _isStreaming.value = conv.isRunning
        _pendingPermissions.value = emptyList()
        _notice.value = null
        _messages.value = emptyList()
        // opened again: its newest messages only, as on a first open
        bytesWanted.remove(id)
        bytesLoaded.remove(id)
        backendScope.launch(worker) {
            attachTranscript(id)
            val attachment = attachmentVersion
            synchronized(created) { created.add(id) }
            reload(id)
            if (attachmentVersion == attachment) _isLoadingConversation.value = false
        }
        if ((_allModels.value.isEmpty() || _modelsError.value != null) && modelsJob?.isActive != true) refreshModels()
        if (_agents.value.isEmpty() && agentsJob?.isActive != true) refreshAgents()
    }

    /**
     * Loads the chat's messages, pending approvals and questions from OpenCode (on [worker]).
     *
     * [latestOnly] (a reply just ended, the app came back, the event stream reconnected): read back to a stored
     * message the transcript already holds and merge the fetched pages. If the loaded window never reaches a
     * known message, use it as a fresh snapshot.
     */
    private suspend fun reload(id: String, latestOnly: Boolean = false) {
        val attachment = attachmentVersion
        val reloadStartedAt = System.nanoTime()
        val modelSeqAtStart = synchronized(modelSyncLock) { modelChangeSeq }
        val compactionSeqAtStart = transcript.compactionEventSeq
        // what the messages don't depend on is asked at the same time as them, not one call after another (a chat that
        // is left meanwhile just drops the answers)
        val sessionInfoQ = backendScope.async(worker) { client.get("/session/$id").getOrNull().obj().o("data") }
        val permsQ = backendScope.async(worker) { client.get("/session/$id/permission").getOrNull().obj().a("data").orEmpty().mapNotNull { it.obj() } }
        val formsQ = backendScope.async(worker) { client.get("/session/$id/form").getOrNull().obj().a("data").orEmpty().mapNotNull { it.obj() } }
        val items = mutableListOf<JsonObject>()
        // Open on the newest messages, cut back to a prompt below. Grow the page size while the responses fit.
        val wanted = bytesWanted[id] ?: PAGE_BYTES
        var size = 0
        var step = FIRST_MESSAGES
        var maxStep = MESSAGE_PAGE
        var query = "order=desc"
        // Keep recent tool results whole after a reply when they fit.
        var previews = toolPreviews && !latestOnly
        var pages = 0
        var merge = false
        // stopped at the page limit with pages left: older messages were not read
        var olderLeft = false
        while (true) {
            val previewParam = if (previews) "&antigem_preview=1" else ""
            val res = client.messagePage("/session/$id/message?limit=$step&$query$previewParam")
            if (attachedId != id || attachmentVersion != attachment) return
            if (res.exceptionOrNull() is MemoryPageTooLarge) {
                if (toolPreviews && !previews) {
                    previews = true
                    continue
                }
                if (step > 1) {
                    step /= 2
                    maxStep = step
                    continue
                }
            }
            val (body, bytes) = res.getOrElse { e ->
                _conversationError.value = L.agent.openCodeChatBackend.couldNotLoadThisChatMessage(e.message)
                return
            }
            size += bytes
            val page = body.a("data").orEmpty().mapNotNull { it.obj() }
            items.addAll(page)
            val next = body.o("cursor").str("next")
            if (page.isEmpty() || next.isNullOrBlank()) break
            ++pages
            // A long turn may span several pages before reaching the stored transcript.
            if (latestOnly && transcript.reachesKnown(page)) {
                merge = true
                break
            }
            if (size >= wanted) {
                olderLeft = true
                break
            }
            step = (step * 2).coerceAtMost(maxStep)
            query = "cursor=${java.net.URLEncoder.encode(next, "UTF-8")}"
        }
        // older messages are left: the loaded part starts at a prompt (a reply is never shown half loaded; newest first)
        if (!merge) bytesLoaded[id] = size
        if (olderLeft && !merge) {
            val oldestPrompt = items.indexOfLast { it.str("type") == "user" }
            if (oldestPrompt > 0) while (items.size > oldestPrompt + 1) items.removeAt(items.lastIndex)
        }
        // (read after the messages, as the check below expects)
        val turnAtQuery = activeTurns[id]
        val activeOnServer = client.get("/session/active").getOrNull().obj().o("data")?.containsKey(id)
        val sessionInfo = sessionInfoQ.await()
        val perms = permsQ.await()
        val forms = formsQ.await()
        if (attachedId != id || attachmentVersion != attachment) return
        val currentTurn = activeTurns[id]
        val active = when {
            turnAtQuery != null && currentTurn == null -> false // a live end event arrived during the request
            activeOnServer != null -> activeOnServer
            else -> currentTurn != null || transcript.isTurnActive
        }
        // a turn started while this was loading (a message sent right after the last reply): the snapshot is older than
        // what is on screen, and the turn's end loads it again
        if (!active && currentTurn != null && currentTurn.startedAt > reloadStartedAt) return
        val preserveLiveCompacting = transcript.compactionEventSeq != compactionSeqAtStart
        if (merge) transcript.mergeHistory(items, active, preserveLiveCompacting) else {
            transcript.loadHistory(items, active, preserveLiveCompacting)
            if (olderLeft) olderNotLoaded.add(id) else olderNotLoaded.remove(id)
        }
        ai.antigem.ui.chat.ChatPerf.mark("history applied", "items=${items.size} pages=$pages merge=$merge", id)
        transcript.pendingPermissions.clear()
        transcript.pendingForms.clear()
        for (p in perms) permissionOf(p)?.let { transcript.addPermission(it) }
        for (f in forms) {
            if (f.o("state").str("status")?.let { it != "pending" } == true) continue
            val fid = f.str("id") ?: continue
            transcript.addForm(OpenCodeTranscript.Form(fid, id, f.str("title").orEmpty(), f.a("fields").orEmpty().mapNotNull { it.obj() },
                f.o("metadata") ?: JsonObject(emptyMap())))
        }
        sessionInfo?.let { s ->
            OpenCodeTranscript.modelRef(s.o("model"))?.let { serverModel ->
                val serverVariant = normalizeVariant(s.o("model").str("variant"))
                // Only adopt the server's model if no local switch happened since reload started or is still unsynced.
                val adoptServerModel = synchronized(modelSyncLock) {
                    if (pendingModels[id] == null && modelChangeSeq == modelSeqAtStart) {
                        val prev = syncedModels[id]
                        if (prev == null || modelSeqAtStart >= prev.seq) {
                            syncedModels[id] = ModelChoice(serverModel, serverVariant, modelSeqAtStart)
                        }
                        true
                    } else false
                }
                if (adoptServerModel) {
                    _selectedModelId.value = serverModel
                    _variant.value = serverVariant
                }
            }
            s.str("agent")?.let { _agent.value = it }
        }
        if (active) {
            running.add(id)
            val turn = activeTurns.getOrPut(id) { ActiveTurn(System.nanoTime(), null) }
            turn.restoreModel(turn.stepModelId ?: transcript.currentTurnModel(), _selectedModelId.value)
            startWatchdog(id)
        } else {
            running.remove(id)
            activeTurns.remove(id)
        }
        emitNow()
    }

    private fun permissionOf(p: JsonObject): OpenCodeTranscript.Permission? {
        val id = p.str("id") ?: return null
        return OpenCodeTranscript.Permission(
            id = id,
            sessionId = p.str("sessionID").orEmpty(),
            action = p.str("action").orEmpty(),
            resources = p.a("resources").orEmpty().mapNotNull { (it as? JsonPrimitive)?.content },
            save = p.a("save").orEmpty().mapNotNull { (it as? JsonPrimitive)?.content },
            toolCallId = p.o("source").str("id"),
            messageId = p.o("source").str("messageID"),
            metadata = p.o("metadata") ?: JsonObject(emptyMap())
        )
    }

    /** Everything that may have been missed while the event stream was down. */
    private suspend fun resync() {
        refreshSessions()
        attachedId?.takeIf { it in createdSnapshot() }?.let { reload(it, latestOnly = true) }
    }

    override fun sendMessage(content: String, delivery: QueueDelivery?) {
        dispatchPrompt(content, delivery)
    }

    /** Opening this chat on a separate screen backend requires a real session and an accepted prompt. */
    internal suspend fun sendForDisplay(content: String) {
        var accepted = false
        dispatchPrompt(content, null) { accepted = true }?.join()
        check(accepted) { _conversationError.value ?: L.agent.openCodeChatBackend.opencodeDidNotTakeTheMessage }
    }

    private fun dispatchPrompt(content: String, delivery: QueueDelivery?, onAccepted: (() -> Unit)? = null): Job? {
        val atts = delivery?.message?.attachments ?: store.attachments.value
        if (content.isBlank() && atts.isEmpty()) return null
        val conv = store.currentConversation.value ?: return null
        if (conv.agent != AgentKind.OPENCODE) return null
        if (_state.value.isBlocking) {
            _toasts.tryEmit("OpenCode is not available: ${_state.value.label}. Check Settings → OpenCode.")
            return null
        }
        if (delivery == null) store.attachments.value = emptyList()
        val text = content.trim()
        val title = if (conv.title == "New Chat" || conv.title.isBlank()) {
            val first = ai.antigem.data.remote.PromptExpansion.collapse(text.ifBlank { L.agent.openCodeChatBackend.attachment }).lines().firstOrNull { it.isNotBlank() } ?: L.agent.openCodeChatBackend.chat
            first.take(40) + if (first.length > 40) "..." else ""
        } else conv.title
        val updated = conv.copy(title = title, updatedAt = System.currentTimeMillis(), modelId = _selectedModelId.value)
        store.currentConversation.value = updated
        _isStreaming.value = true
        _conversationError.value = null
        val msgId = newId("msg", descending = false)
        val variant = _variant.value
        return backendScope.launch(worker) {
            if (delivery?.immediate == true && (attachedId != conv.id ||
                    store.currentConversation.value?.id != conv.id || delivery.result.isCompleted)) {
                delivery.rejected()
                return@launch
            }
            if (attachedId != conv.id) attachTranscript(conv.id)
            // OpenCode was still replying in this chat: the message waits in its queue (its checkpoint is mid-turn)
            val busy = transcript.isTurnActive || conv.id in activeTurns
            if (busy && delivery != null) {
                delivery.rejected()
                return@launch
            }
            // images show as previews, other files sent by the app by name; files by path come from the text's list
            val images = atts.filter { it.isImage && !it.base64.isNullOrBlank() }
            transcript.addLocalPrompt(msgId, text, atts.filter { !it.reference && it !in images }.map { it.name }, images)
            val pendingTurn = if (busy) null else ActiveTurn(System.nanoTime(), updated.modelId).also { activeTurns[conv.id] = it }
            startWatchdog(conv.id)
            emitNow()
            if (conv.id !in createdSnapshot()) {
                localConversations[conv.id] = updated
                running.add(conv.id)
                publishConversations()
                val body = buildJsonObject {
                    put("id", conv.id)
                    workspacePath(conv)?.let { dir -> put("location", buildJsonObject { put("directory", dir) }) }
                    modelRefJson(updated.modelId, variant)?.let { put("model", it) }
                    val team = teamAgent
                    if (team != null) {
                        // a Teams member: its hidden agent holds the persona and the tool rules; session rules would
                        // override the agent's, so none are given
                        put("agent", team)
                    } else {
                        if (_agent.value.isNotBlank() && _agent.value != "build") put("agent", _agent.value)
                        sessionRules(prefs.permissionMode.value, _agent.value)?.let { put("permissions", it) }
                    }
                }
                val r = client.post("/session", body)
                if (r.isFailure) {
                    delivery?.rejected()
                    fail(conv.id, msgId, pendingTurn, L.agent.openCodeChatBackend.couldNotStartTheOpencodeChat, r.exceptionOrNull())
                    return@launch
                }
                synchronized(created) { created.add(conv.id) }
                if (updated.modelId.isNotBlank()) {
                    val seq = synchronized(modelSyncLock) { modelChangeSeq }
                    recordSyncedModel(conv.id, updated.modelId, variant, seq)
                }
            } else {
                running.add(conv.id)
                publishConversations()
                // Wait for any in-flight model switch and ensure OpenCode's session uses the picked model before prompting.
                synchronized(modelSyncLock) { pendingModelJobs[conv.id] }?.join()
                val wantedModel = updated.modelId
                val syncSeq = synchronized(modelSyncLock) {
                    val pending = pendingModels[conv.id]
                    val synced = syncedModels[conv.id]
                    val needsSync = wantedModel.isNotBlank() && (
                        pending != null ||
                        synced == null ||
                        synced.modelId != wantedModel ||
                        synced.variant != variant
                    )
                    if (needsSync) pending?.seq ?: ++modelChangeSeq else null
                }
                if (syncSeq != null && modelRefJson(wantedModel, variant) != null) {
                    val switched = syncSessionModel(conv.id, wantedModel, variant, syncSeq)
                    if (switched.isFailure) {
                        delivery?.rejected()
                    fail(conv.id, msgId, pendingTurn, "Could not switch the model", switched.exceptionOrNull())
                        return@launch
                    }
                }
            }
            // project checkpoint (when on): the files right before OpenCode gets the message
            if (busy || delivery?.immediate == true) ai.antigem.data.checkpoint.ProjectCheckpoints.beforeTurnInBackground(AgentKind.OPENCODE, conv.id, updated.workspaceUri, msgId, text)
            else ai.antigem.data.checkpoint.ProjectCheckpoints.beforeTurn(AgentKind.OPENCODE, conv.id, updated.workspaceUri, msgId, text)
            val files = mutableListOf<JsonObject>()
            val notes = mutableListOf<String>()
            for (a in atts) attachmentPart(a, files, notes)
            if (delivery?.immediate == true && (delivery.result.isCompleted || attachedId != conv.id ||
                    store.currentConversation.value?.id != conv.id || activeTurns[conv.id] !== pendingTurn)) {
                delivery.rejected()
                fail(conv.id, msgId, pendingTurn, L.queue.unconfirmed, null)
                return@launch
            }
            val promptText = (listOf(text) + notes).filter { it.isNotBlank() }.joinToString("\n\n")
            // "/name …" picked from the "/" menu: one of OpenCode's commands runs through its command call (OpenCode
            // stores the command's own prompt as the message, so the typed one is dropped); a skill is attached
            val typed = ai.antigem.data.remote.PromptExpansion.collapse(text).trim()
            val slashName = Regex("^/([A-Za-z0-9_.:-]+)(\\s|$)").find(typed)?.groupValues?.get(1)
            if (slashName != null && slashName in commandNames) {
                val args = typed.removePrefix("/$slashName").trim()
                val r = client.post("/session/${conv.id}/command", buildJsonObject {
                    put("name", slashName)
                    put("text", (listOf(args) + notes).filter { it.isNotBlank() }.joinToString("\n\n"))
                    if (files.isNotEmpty()) put("files", JsonArray(files))
                })
                if (r.isSuccess) { delivery?.accepted(); onAccepted?.invoke() } else delivery?.rejected()
                if (r.isFailure) fail(conv.id, msgId, pendingTurn, L.agent.openCodeChatBackend.opencodeDidNotRunSlashname(slashName), r.exceptionOrNull())
                else if (attachedId == conv.id) {
                    transcript.dropLocal(msgId)
                    emitNow()
                }
                return@launch
            }
            val r = client.post("/session/${conv.id}/prompt", buildJsonObject {
                put("id", msgId)
                put("text", promptText.ifBlank { "See the attached file." })
                if (files.isNotEmpty()) put("files", JsonArray(files))
                if (slashName != null && slashName in skillIds) put("skills", buildJsonArray { add(buildJsonObject { put("id", slashName) }) })
            })
            if (r.isSuccess) { delivery?.accepted(); onAccepted?.invoke() } else delivery?.rejected()
            if (r.isFailure) fail(conv.id, msgId, pendingTurn, L.agent.openCodeChatBackend.opencodeDidNotTakeTheMessage, r.exceptionOrNull())
        }
    }

    private fun attachmentPart(a: ChatAttachment, files: MutableList<JsonObject>, notes: MutableList<String>) {
        // its own data, or (a picture shown from a saved file) the file's
        val b64 = ai.antigem.data.media.InlineMediaStore.base64Of(a)
        // a file by path is already listed in the message's text; only an image's shrunk copy is sent itself
        if (a.reference && b64.isNullOrBlank()) return
        val mime = a.mimeType ?: if (a.isImage) "image/png" else "application/octet-stream"
        if (b64.isNullOrBlank()) {
            if (a.path.startsWith("/")) notes.add("Attached file: ${a.path}")
            return
        }
        if (a.isImage || mime.startsWith("image/")) {
            files.add(buildJsonObject {
                put("uri", "data:$mime;base64,$b64")
                put("name", a.name)
                put("source", buildJsonObject { put("type", "inline") })
            })
            return
        }
        // other files never come inline any more: they go by path (see AttachedFiles)
        notes.add("(The attachment ${a.name} could not be sent)")
    }

    private fun fail(id: String, msgId: String, pendingTurn: ActiveTurn?, title: String, e: Throwable?) {
        store.onTurnEnded(kind, id, true, false)
        Log.w(TAG, "$title: ${e?.message}")
        val abandonedTurn = pendingTurn != null && activeTurns[id] === pendingTurn
        if (abandonedTurn) {
            activeTurns.remove(id)
            running.remove(id)
            publishConversations()
        }
        if (attachedId != id) return
        transcript.removeLocalPrompt(msgId)
        if (abandonedTurn) transcript.apply("session.idle", JsonObject(emptyMap()))
        transcript.addError(title, e?.message ?: L.agent.openCodeChatBackend.unknownError)
        emitNow()
    }

    /** Stops a chat's turn, open or not. */
    suspend fun interrupt(id: String): Result<Unit> = client.post("/session/$id/interrupt").map { }

    override suspend fun killRunningCommand(command: RunningCommand): Boolean = withContext(worker) {
        val id = command.conversationId
        val turn = command.turnId ?: return@withContext false
        if (!canStop(command, RunningCommandKillScope.TURN) || command.isBackground || attachedId != id ||
            queueTurn.value != QueueTurn(id, turn) || !transcript.isLiveShell(command.toolCallId)) return@withContext false
        if (activeTurns[id]?.startedAt?.toString() != turn || transcript.compacting ||
            transcript.pendingPermissions.isNotEmpty() || transcript.pendingForms.isNotEmpty()) return@withContext false
        interrupt(id).isSuccess
    }

    override suspend fun interruptForQueue(turn: QueueTurn, message: PendingMessage): Boolean = withContext(worker) {
        if (attachedId != turn.chat || store.currentConversation.value?.id != turn.chat ||
            transcript.pendingPermissions.isNotEmpty() || transcript.pendingForms.isNotEmpty() ||
            transcript.compacting) return@withContext false
        val active = activeTurns[turn.chat] ?: return@withContext !transcript.isTurnActive
        if (active.startedAt.toString() != turn.id) return@withContext false
        interrupt(turn.chat).isSuccess
    }

    override fun stopStreaming() {
        val id = store.currentConversation.value?.takeIf { it.agent == AgentKind.OPENCODE }?.id ?: return
        backendScope.launch {
            client.post("/session/$id/interrupt").onFailure { _toasts.tryEmit("Could not stop: ${it.message}") }
        }
    }

    override fun deleteConversation(id: String) {
        backendScope.launch {
            val existed = id in createdSnapshot()
            val r = if (existed) client.api("DELETE", "/session/$id") else Result.success(JsonNull)
            if (r.isFailure) {
                _toasts.tryEmit("Could not delete the chat: ${r.exceptionOrNull()?.message}")
                return@launch
            }
            backendScope.launch(worker) {
                localConversations.remove(id)
                lastServerList = lastServerList.filter { it.id != id }
                synchronized(created) { created.remove(id) }
                synchronized(modelSyncLock) {
                    pendingModelJobs.remove(id)?.cancel()
                    pendingModels.remove(id)
                    syncedModels.remove(id)
                }
                publishConversations()
            }
            if (store.currentConversation.value?.id == id) startNewChat()
        }
    }

    override fun forkConversation(id: String) {
        backendScope.launch {
            client.post("/session/$id/fork", buildJsonObject { })
                .onSuccess { res ->
                    val newId = res.obj().o("data").str("id") ?: res.obj().str("id")
                    refreshSessions()
                    if (newId != null) selectConversation(newId)
                }
                .onFailure { _toasts.tryEmit("Could not copy the chat: ${it.message}") }
        }
    }

    /** Chats already checked for a title in this run of the app. */
    private val titleChecked = java.util.Collections.synchronizedSet(HashSet<String>())

    /**
     * OpenCode names a new chat itself right after the first message, but only when its title call works: when it fails
     * (no small model, quota, …) the chat keeps no title and the app's first-message title stays. After the first reply,
     * once: if OpenCode set no title by then, one is made with the chat's own model in a single stateless call (only the
     * first message, no chat context) and saved as the chat's title.
     */
    private fun titleIfMissing(sessionId: String) {
        val prompts = transcript.userPrompts()
        if (prompts.size != 1 || !titleChecked.add(sessionId)) return
        val raw = prompts.first()
        val typed = ai.antigem.data.remote.PromptExpansion.cleanTitle(raw).trim()
        val files = ai.antigem.data.files.AttachedFiles.parse(raw).map { it.path.substringAfterLast('/') }
        val subject = listOfNotNull(
            typed.takeIf { it.isNotBlank() },
            files.takeIf { it.isNotEmpty() }?.let { "Attached files: " + it.joinToString(", ") }
        ).joinToString("\n").take(900)
        if (subject.isBlank()) return
        val model = modelRefJson(_selectedModelId.value)
        backendScope.launch {
            delay(6_000)
            val current = client.get("/session/$sessionId").getOrNull().obj().o("data").str("title")
            if (!current.isNullOrBlank()) return@launch
            // one stateless call with just this prompt (the chat's own context would be its whole system prompt, tools
            // and history); an OpenCode without it gets no title rather than that heavy call
            val text = client.post("/experimental/generate/text", buildJsonObject {
                put("prompt", "Name this conversation for a list of past chats: reply with a title of three to five words and " +
                    "nothing else (one line, no quotes, no trailing period). Name the subject; do not answer the request.\n\n" +
                    "First message:\n$subject")
                model?.let { put("model", it) }
            }).getOrNull().obj().o("data").str("text") ?: return@launch
            val title = ai.antigem.data.remote.PromptExpansion.cleanTitle(text).lines().firstOrNull { it.isNotBlank() }
                ?.trim()?.trim('"', '\'', '`')?.removeSuffix(".")?.take(60)?.takeIf { it.isNotBlank() } ?: return@launch
            client.api("PATCH", "/session/$sessionId", buildJsonObject { put("title", title) })
                .onSuccess { backendScope.launch(worker) { applyTitle(sessionId, title) } }
                .onFailure { Log.w(TAG, "could not save the title of $sessionId: ${it.message}") }
        }
    }

    /** A chat's new title, in the list and on the open chat. */
    private fun applyTitle(sessionId: String, title: String) {
        lastServerList = lastServerList.map { if (it.id == sessionId) it.copy(title = title) else it }
        localConversations[sessionId]?.let { localConversations[sessionId] = it.copy(title = title) }
        publishConversations()
        store.currentConversation.value?.takeIf { it.id == sessionId }?.let { store.currentConversation.value = it.copy(title = title) }
    }

    fun renameConversation(id: String, title: String) {
        backendScope.launch {
            client.api("PATCH", "/session/$id", buildJsonObject { put("title", title) })
                .onSuccess { refreshSessions() }
                .onFailure { _toasts.tryEmit("Could not rename: ${it.message}") }
        }
    }

    /** Archives / unarchives a chat (`PATCH /session/{id}` with `archived`); the session.(un)archived event refreshes the list. */
    fun setArchived(id: String, archived: Boolean) {
        backendScope.launch {
            if (id !in createdSnapshot()) return@launch
            client.api("PATCH", "/session/$id", buildJsonObject { put("archived", archived) })
                .onSuccess { refreshSessions() }
                .onFailure { _toasts.tryEmit("Could not ${if (archived) "archive" else "unarchive"} the chat: ${it.message}") }
        }
    }

    /** Newest page first. Discard each transcript once memory has extracted its text. */
    internal suspend fun memoryPages(id: String, tailOnly: Boolean, consume: (List<ChatMessage>) -> Boolean) {
        var limit = if (tailOnly) 32 else 100
        var carriedBytes = 0L
        val seen = mutableSetOf<String>()
        val items = mutableListOf<JsonObject>()
        var query = "order=desc"
        while (true) {
            var pageBytes = 0L
            val page = try {
                client.memoryMessages("/session/$id/message?limit=$limit&$query&antigem_preview=1") { pageBytes = it }
            } catch (e: MemoryPageTooLarge) {
                if (limit == 1) throw e
                limit /= 2
                continue
            }
            items.addAll(checkNotNull(page.a("data")).map { checkNotNull(it.obj()) })
            val next = page.o("cursor").str("next")?.takeIf { it.isNotBlank() }
            // A page may split a reply. Carry the partial exchange to the next older page.
            val end = if (tailOnly || next == null) items.size else items.indexOfLast { it.str("type") == "user" } + 1
            if (end > 0) {
                val t = OpenCodeTranscript(id)
                t.loadHistory(items.subList(0, end), active = false)
                if (consume(t.toChatMessages(id))) return
                items.subList(0, end).clear()
                carriedBytes = if (items.isEmpty()) 0 else pageBytes
            } else {
                // A single reply can span many pages of tool events.
                carriedBytes += pageBytes
                if (carriedBytes > MAX_CHAT_PAGE_BYTES) throw MemoryPageTooLarge()
            }
            if (tailOnly || next == null) return
            check(seen.add(next))
            query = "cursor=" + java.net.URLEncoder.encode(next, "UTF-8")
        }
    }

    /**
     * Messages of a chat that is not open (export / share from the sidebar). Paged like [reload]: OpenCode rejects a
     * `limit` above 200. Throws when OpenCode can not be reached or refuses, so callers show the real error.
     */
    suspend fun loadMessages(id: String): List<ChatMessage> {
        val items = mutableListOf<JsonObject>()
        var body = client.get("/session/$id/message?limit=200&order=desc").getOrThrow().obj()
        var pages = 0
        while (true) {
            val page = body.a("data").orEmpty().mapNotNull { it.obj() }
            items.addAll(page)
            val next = body.o("cursor").str("next")
            if (page.isEmpty() || next.isNullOrBlank() || ++pages >= 10) break
            body = client.get("/session/$id/message?limit=200&cursor=${java.net.URLEncoder.encode(next, "UTF-8")}").getOrThrow().obj()
        }
        val t = OpenCodeTranscript(id)
        t.loadHistory(items, active = false)
        return t.toChatMessages(id)
    }

    // ------------------------------------------------------------------ chat controls

    private fun recordPendingModel(sessionId: String, modelId: String, variant: String?): Long =
        synchronized(modelSyncLock) {
            val seq = ++modelChangeSeq
            pendingModels[sessionId] = ModelChoice(modelId, variant, seq)
            pendingModelJobs.remove(sessionId)?.cancel()
            seq
        }

    private fun recordSyncedModel(sessionId: String, modelId: String, variant: String?, seq: Long) =
        synchronized(modelSyncLock) {
            val prev = syncedModels[sessionId]
            if (prev == null || seq >= prev.seq) {
                syncedModels[sessionId] = ModelChoice(modelId, variant, seq)
            }
            val pending = pendingModels[sessionId]
            if (pending != null && pending.seq <= seq && pending.modelId == modelId && pending.variant == variant) {
                pendingModels.remove(sessionId)
            }
        }

    private suspend fun syncSessionModel(sessionId: String, modelId: String, variant: String?, seq: Long): Result<Unit> {
        val ref = modelRefJson(modelId, variant)
            ?: return Result.failure(IllegalArgumentException("Not an OpenCode model id: $modelId"))
        return client.post("/session/$sessionId/model", buildJsonObject { put("model", ref) }).map { }.onSuccess {
            recordSyncedModel(sessionId, modelId, variant, seq)
        }
    }

    private fun launchModelSync(sessionId: String, modelId: String, variant: String?, seq: Long, interruptActive: Boolean, errorPrefix: String) {
        if (sessionId !in createdSnapshot()) return
        if (modelRefJson(modelId, variant) == null) return
        val job = backendScope.launch {
            if (interruptActive) interrupt(sessionId)
            syncSessionModel(sessionId, modelId, variant, seq)
                .onFailure { _toasts.tryEmit("$errorPrefix: ${it.message}") }
        }
        synchronized(modelSyncLock) {
            if (pendingModels[sessionId]?.seq == seq) pendingModelJobs[sessionId] = job
        }
        job.invokeOnCompletion {
            synchronized(modelSyncLock) {
                if (pendingModelJobs[sessionId] === job) pendingModelJobs.remove(sessionId)
            }
        }
    }

    fun selectModel(modelId: String) {
        val variant = rememberedVariant(modelId)
        _selectedModelId.value = modelId
        _variant.value = variant
        if (rememberChoices) prefs.setModel(modelId)
        val conv = store.currentConversation.value?.takeIf { it.agent == AgentKind.OPENCODE } ?: return
        store.currentConversation.value = conv.copy(modelId = modelId)
        val seq = recordPendingModel(conv.id, modelId, variant)
        launchModelSync(
            sessionId = conv.id,
            modelId = modelId,
            variant = variant,
            seq = seq,
            interruptActive = _isStreaming.value,
            errorPrefix = "Could not switch the model"
        )
    }

    /**
     * Sets how much the chat's model thinks: one of its variants ([modelVariants]), "none" for no thinking where the model
     * has it, null for its default. Remembered per model for new chats; applies to the next message of this chat.
     */
    fun setVariant(variant: String?) {
        val modelId = _selectedModelId.value
        _variant.value = variant
        if (rememberChoices) prefs.setVariant(modelId, variant)
        val conv = store.currentConversation.value?.takeIf { it.agent == AgentKind.OPENCODE } ?: return
        val seq = recordPendingModel(conv.id, modelId, variant)
        launchModelSync(
            sessionId = conv.id,
            modelId = modelId,
            variant = variant,
            seq = seq,
            interruptActive = false,
            errorPrefix = "Could not change thinking"
        )
    }

    /** The level last picked for [modelId], while the model still has it. */
    private fun rememberedVariant(modelId: String): String? =
        prefs.variantFor(modelId)?.takeIf { v -> _modelVariants.value[modelId]?.contains(v) != false }

    /** Cancels a provider sign-in that was left open (the settings sheet closed). */
    fun cancelSignIn(integrationId: String, attemptId: String) {
        backendScope.launch { client.cancelOAuth(integrationId, attemptId) }
    }

    /** Switches the model of any chat (open or not); applies to its next message. */
    suspend fun switchModelOf(sessionId: String, modelId: String): Result<Unit> {
        val variant = rememberedVariant(modelId)
        val seq = recordPendingModel(sessionId, modelId, variant)
        return syncSessionModel(sessionId, modelId, variant, seq)
    }

    fun selectAgent(agentId: String) {
        _agent.value = agentId
        if (rememberChoices) prefs.setAgent(agentId)
        val conv = store.currentConversation.value?.takeIf { it.agent == AgentKind.OPENCODE } ?: return
        if (conv.id !in createdSnapshot()) return
        backendScope.launch {
            client.post("/session/${conv.id}/agent", buildJsonObject { put("agent", agentId) })
                .onFailure { _toasts.tryEmit("Could not switch to $agentId: ${it.message}") }
            client.api("PATCH", "/session/${conv.id}", buildJsonObject { put("permissions", sessionRules(prefs.permissionMode.value, agentId) ?: JsonArray(emptyList())) })
        }
    }

    fun setPermissionMode(mode: String) {
        prefs.setPermissionMode(mode)
        val conv = store.currentConversation.value?.takeIf { it.agent == AgentKind.OPENCODE } ?: return
        if (conv.id !in createdSnapshot()) return
        backendScope.launch {
            client.api("PATCH", "/session/${conv.id}", buildJsonObject { put("permissions", sessionRules(mode, _agent.value) ?: JsonArray(emptyList())) })
                .onFailure { _toasts.tryEmit("Could not change approvals: ${it.message}") }
        }
    }

    // ------------------------------------------------------------------ approvals & questions

    /** [decision]: "once", "always" or "reject". */
    fun replyPermission(requestId: String, decision: String, message: String? = null) {
        backendScope.launch(worker) {
            val perm = transcript.pendingPermissions[requestId]
            val sid = perm?.sessionId?.ifBlank { null } ?: attachedId ?: return@launch
            transcript.removePermission(requestId, rejected = decision == "reject")
            emitNow()
            client.post("/session/$sid/permission/$requestId/reply", buildJsonObject {
                put("decision", decision)
                if (!message.isNullOrBlank()) put("message", message)
            }).onFailure { e ->
                _toasts.tryEmit("Could not answer the request: ${e.message}")
                reload(sid)
            }
        }
    }

    fun approveTool(toolCall: ToolCall) = permissionForTool(toolCall.id) { replyPermission(it, "once") }
    fun rejectTool(toolCall: ToolCall, reason: String?) = permissionForTool(toolCall.id) { replyPermission(it, "reject", reason) }

    private fun permissionForTool(toolCallId: String, action: (String) -> Unit) {
        backendScope.launch(worker) {
            transcript.pendingPermissions.values
                .firstOrNull { it.toolCallId != null && OpenCodeTranscript.safeId(it.toolCallId) == toolCallId }
                ?.let { action(it.id) }
        }
    }

    fun submitChoices(toolCall: ToolCall, responses: List<AskQuestionResponseItemDto>) {
        backendScope.launch(worker) {
            val form = transcript.pendingForms.values.firstOrNull { OpenCodeTranscript.formToolId(it.id) == toolCall.id } ?: return@launch
            val answer = buildJsonObject {
                // the answers come in the order of the questions (two questions may have the same text)
                val byPosition = responses.size == form.questionKeys.size
                for ((i, r) in responses.withIndex()) {
                    if (r.skipped == true) continue
                    val key = (if (byPosition) form.questionKeys[i] else null) ?: form.keyByPrompt[r.question] ?: continue
                    val field = form.fields.firstOrNull { it.str("key") == key } ?: continue
                    val picked = r.selectedOptionIds.orEmpty()
                    val write = r.writeInResponse?.trim().orEmpty()
                    when (field.str("type")) {
                        "multiselect" -> put(key, buildJsonArray {
                            picked.forEach { add(JsonPrimitive(it)) }
                            if (write.isNotBlank()) add(JsonPrimitive(write))
                        })
                        "boolean" -> picked.firstOrNull()?.let { put(key, it == "true") }
                        "number", "integer" -> write.toDoubleOrNull()?.let { n ->
                            if (field.str("type") == "integer") put(key, n.toLong()) else put(key, n)
                        }
                        else -> {
                            val v = write.ifBlank { picked.joinToString(", ") }
                            if (v.isNotBlank()) put(key, v)
                        }
                    }
                }
            }
            transcript.removeForm(form.id)
            emitNow()
            client.post("/session/${form.sessionId}/form/${form.id}/reply", buildJsonObject { put("answer", answer) })
                .onFailure { e ->
                    _toasts.tryEmit("Could not send the answer: ${e.message}")
                    reload(form.sessionId)
                }
        }
    }

    fun cancelChoices(toolCall: ToolCall) {
        backendScope.launch(worker) {
            val form = transcript.pendingForms.values.firstOrNull { OpenCodeTranscript.formToolId(it.id) == toolCall.id } ?: return@launch
            transcript.removeForm(form.id)
            emitNow()
            client.api("DELETE", "/session/${form.sessionId}/form/${form.id}")
        }
    }

    // ------------------------------------------------------------------ stuck turns

    /** Silence limit in ms for the running turn's provider; 0 = watchdog off. */
    private fun stallLimitMs(modelId: String?): Long {
        val provider = modelId.orEmpty().substringBefore('/', "")
        val perProvider = if (provider.isNotBlank()) customProviderTimeouts[provider] else null
        val sec = perProvider?.takeIf { it > 0 } ?: prefs.responseTimeoutSec.value
        return if (sec <= 0) 0L else sec * 1000L
    }

    /**
     * Watches the open chat's turn while it waits for the model: some providers (e.g. a busy NVIDIA NIM model) never
     * answer and OpenCode waits forever. After [STALL_NOTICE_MS] of silence the notice says so. After [stallLimitMs] the
     * turn is stopped with an error card (0 = disabled). Running commands and requests waiting for the user do not count.
     */
    private fun startWatchdog(id: String) {
        if (watchdogJob?.isActive == true) return
        watchdogJob = backendScope.launch(worker) {
            var shownNotice: String? = null
            while (isActive && attachedId == id && transcript.isTurnActive) {
                delay(5_000)
                if (attachedId != id || !transcript.isTurnActive) break
                val turn = activeTurns[id] ?: break
                if (turn.timeoutInterruptAccepted) break
                val stallMs = stallLimitMs(turn.modelId)
                if (stallMs <= 0L || !transcript.isWaitingOnModel) {
                    if (canClearWatchdogNotice(transcript.retryNotice, shownNotice)) {
                        transcript.setNotice(null)
                        emitNow()
                    }
                    shownNotice = null
                    continue
                }
                val quiet = (System.nanoTime() - turn.lastActivityAt) / 1_000_000L
                val noticeAt = STALL_NOTICE_MS.coerceAtMost(stallMs / 2)
                when {
                    quiet >= stallMs -> {
                        if (!turn.timeoutReported) {
                            val model = turn.modelId.orEmpty().substringAfter('/').ifBlank { L.agent.openCodeChatBackend.theModel }
                            transcript.addError(
                                L.agent.openCodeChatBackend.noAnswerFromTheModel,
                                L.agent.openCodeChatBackend.modelDidNotAnswerForSeconds(model, stallMs / 1000)
                            )
                            transcript.setNotice(null)
                            shownNotice = null
                            turn.timeoutReported = true
                            emitNow()
                        }
                        // Retry on a later tick if the bridge could not stop this turn.
                        turn.timeoutInterruptAccepted = interrupt(id).isSuccess
                    }
                    quiet >= noticeAt -> {
                        if (canShowWatchdogNotice(transcript.retryNotice, shownNotice)) {
                            val msg = L.agent.openCodeChatBackend.waitingForTheModelToAnswer(quiet / 1000)
                            transcript.setNotice(msg)
                            shownNotice = msg
                            emitNow()
                        } else {
                            shownNotice = null
                        }
                    }
                    shownNotice != null -> {
                        if (canClearWatchdogNotice(transcript.retryNotice, shownNotice)) {
                            transcript.setNotice(null)
                            emitNow()
                        }
                        shownNotice = null
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ retry & edit (OpenCode's revert)

    /** Asks again: the chat goes back to right before the prompt of reply [assistantMessageId] and sends it again. */
    fun regenerate(assistantMessageId: String) {
        backendScope.launch(worker) {
            val sid = attachedId ?: return@launch
            if (transcript.isTurnActive) { _toasts.tryEmit("Stop the reply first"); return@launch }
            val prompt = transcript.promptBefore(assistantMessageId)
            if (prompt == null || prompt.local) { _toasts.tryEmit("Nothing to retry here"); return@launch }
            if (!revertTo(sid, prompt.id, restoreFiles = false)) return@launch
            reload(sid)
            withContextMain { sendMessage(prompt.text) }
        }
    }

    /** Edits a sent prompt: the chat goes back to right before it (optionally restoring the files changed since) and its text returns to the input. */
    fun editMessage(userMessageId: String, restoreFiles: Boolean, onRestored: (String) -> Unit) {
        backendScope.launch(worker) {
            val sid = attachedId ?: return@launch
            if (transcript.isTurnActive) { _toasts.tryEmit("Stop the reply first"); return@launch }
            val prompt = transcript.userMessage(userMessageId)
            if (prompt == null || prompt.local) { _toasts.tryEmit("This message can't be edited yet"); return@launch }
            if (!revertTo(sid, prompt.id, restoreFiles)) return@launch
            reload(sid)
            withContextMain { onRestored(prompt.text) }
        }
    }

    private suspend fun revertTo(sid: String, messageId: String, restoreFiles: Boolean): Boolean {
        val staged = client.post("/session/$sid/revert/stage", buildJsonObject {
            put("messageID", messageId)
            put("files", restoreFiles)
        })
        val committed = if (staged.isSuccess) client.post("/session/$sid/revert/commit") else staged
        committed.onFailure {
            client.api("DELETE", "/session/$sid/revert")
            _toasts.tryEmit("Could not go back in the chat: ${it.message}")
        }
        return committed.isSuccess
    }

    private suspend fun withContextMain(block: () -> Unit) = kotlinx.coroutines.withContext(Dispatchers.Main) { block() }

    // ------------------------------------------------------------------ events

    private fun selectedModelOf(id: String): String? =
        if (id == attachedId) _selectedModelId.value else lastServerList.find { it.id == id }?.modelId

    private fun handleEvent(e: JsonObject) {
        val type = e.str("type") ?: return
        val d = e.o("data") ?: JsonObject(emptyMap())
        val sid = d.str("sessionID") ?: d.o("form").str("sessionID")
        when (type) {
            "server.connected" -> return
            "provider.updated", "model.updated" -> refreshModels(delayMs = 200L)
            "agent.updated" -> refreshAgents(delayMs = 200L)
            "skill.updated", "command.updated" -> refreshSlashCommands()
            "session.created", "session.forked", "session.archived", "session.unarchived", "session.moved" -> scheduleRefresh()
            "session.deleted" -> {
                sid?.let { activeTurns.remove(it) }
                scheduleRefresh()
            }
            "session.execution.started" -> sid?.let {
                retriesBySession.remove(it)
                val selected = OpenCodeTranscript.modelRef(d.o("model")) ?: activeTurns[it]?.modelId ?: selectedModelOf(it)
                activeTurns[it] = ActiveTurn(System.nanoTime(), selected)
                if (running.add(it)) publishConversations()
            }
            "session.step.started" -> sid?.let {
                val turn = activeTurns.getOrPut(it) { ActiveTurn(System.nanoTime(), selectedModelOf(it)) }
                OpenCodeTranscript.modelRef(d.o("model"))?.let { model -> turn.stepModelId = model }
                if (running.add(it)) publishConversations()
            }
            "session.compaction.started" -> sid?.let {
                if (it !in activeTurns) activeTurns[it] = ActiveTurn(System.nanoTime(), selectedModelOf(it))
                if (running.add(it)) publishConversations()
            }
            "session.retry.scheduled" -> if (sid != null && sid != attachedId) {
                val n = d.long("attempt")?.let { (it - 1).toInt() } ?: ((retriesBySession[sid] ?: 0) + 1)
                retriesBySession[sid] = n
                if (n > OpenCodeTranscript.MAX_RETRIES) backendScope.launch { interrupt(sid) }
            }
            "session.execution.succeeded", "session.execution.failed", "session.execution.interrupted", "session.idle" ->
                sid?.let {
                    store.onTurnEnded(kind, it, type == "session.execution.failed", type == "session.execution.interrupted")
                    activeTurns.remove(it)
                    if (running.remove(it)) publishConversations()
                }
            "session.renamed" -> {
                val title = d.str("title")?.let { ai.antigem.data.remote.PromptExpansion.cleanTitle(it) }?.takeIf { it.isNotBlank() }
                if (sid != null && title != null) applyTitle(sid, title)
            }
        }
        if (sid == null) return
        if (type !in NON_ACTIVITY_EVENTS) activeTurns[sid]?.lastActivityAt = System.nanoTime()
        if (sid != attachedId) return
        val changed = transcript.apply(type, d)
        if (type == "session.execution.started" || type == "session.step.started") startWatchdog(sid)
        if (type == "session.retry.scheduled" && transcript.retries > OpenCodeTranscript.MAX_RETRIES) {
            // OpenCode would keep retrying a provider that keeps failing: stop after a few tries and say why
            val why = transcript.lastRetryError
            transcript.addError(
                "Gave up after ${OpenCodeTranscript.MAX_RETRIES} retries",
                "The provider kept failing" + (if (why.isNotBlank()) ": $why" else ".") + " Try again later or pick another model."
            )
            transcript.setNotice(null)
            transcript.clearCompacting()
            emitNow()
            backendScope.launch { interrupt(sid) }
            return
        }
        when (type) {
            "session.execution.succeeded", "session.execution.failed", "session.execution.interrupted" -> {
                emitNow()
                if (type == "session.execution.succeeded") titleIfMissing(sid)
                onTurnFinished()
                // the stored chat is the reference (ids, final texts, usage): reload it once the turn is over
                val id = sid
                backendScope.launch(worker) {
                    delay(400)
                    if (attachedId == id && !transcript.isTurnActive) reload(id, latestOnly = true)
                    scheduleRefresh()
                }
                return
            }
            "session.model.selected" -> OpenCodeTranscript.modelRef(d.o("model"))?.let { model ->
                val v = normalizeVariant(d.o("model").str("variant"))
                val adopt = synchronized(modelSyncLock) {
                    val pending = pendingModels[sid]
                    if (pending == null || (pending.modelId == model && pending.variant == v)) {
                        val seq = pending?.seq ?: modelChangeSeq
                        val prev = syncedModels[sid]
                        if (prev == null || seq >= prev.seq) syncedModels[sid] = ModelChoice(model, v, seq)
                        if (pending != null) pendingModels.remove(sid)
                        true
                    } else false
                }
                if (adopt) {
                    _selectedModelId.value = model
                    _variant.value = v
                }
            }
            "session.agent.selected" -> d.str("agent")?.let { _agent.value = it }
        }
        if (changed) emitSoon()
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
        val messages = ai.antigem.ui.chat.ChatPerf.emit { transcript.toChatMessages(id) }
        if (store.currentConversation.value?.id != id) return
        _messages.value = messages
        _pendingPermissions.value = transcript.pendingPermissions.values.toList()
        _isStreaming.value = transcript.isTurnActive
        _queueTurn.value = activeTurns[id]?.takeIf {
            transcript.isTurnActive && !transcript.compacting && transcript.pendingForms.isEmpty() &&
                synchronized(created) { id in created }
        }?.let { QueueTurn(id, it.startedAt.toString()) }
        val noticeText = when {
            transcript.compacting && !transcript.retryNotice.isNullOrBlank() ->
                "${L.agent.openCodeChatBackend.compactingTheConversation} · ${transcript.retryNotice}"
            transcript.compacting -> L.agent.openCodeChatBackend.compactingTheConversation
            else -> transcript.retryNotice
        }
        _notice.value = noticeText?.let { id to it }
    }

    // ------------------------------------------------------------------ helpers

    private fun sessionRules(mode: String, agent: String): JsonArray? {
        val base = rules(mode, agent)
        if (extraRules.isEmpty()) return base
        return JsonArray(base.orEmpty() + extraRules)
    }

    private fun defaultWorkspaceUri(): String {
        val path = ai.antigem.data.daemon.IdeDaemonManager.activeProject.value?.path.orEmpty()
        return if (path.isBlank()) "" else if (path.startsWith("file://")) path else "file://$path"
    }

    private fun workspacePath(conv: Conversation): String? = conv.workspaceUri.removePrefix("file://").takeIf { it.startsWith("/") }

    /** OpenCode's model reference: {id, providerID, variant}; no variant = the model's default thinking. */
    private fun modelRefJson(modelId: String, variant: String? = null): JsonObject? {
        val provider = modelId.substringBefore('/', "")
        val model = modelId.substringAfter('/', "")
        if (provider.isBlank() || model.isBlank()) return null
        return buildJsonObject {
            put("id", model)
            put("providerID", provider)
            if (!variant.isNullOrBlank()) put("variant", variant)
        }
    }

    companion object {
        /** OpenCode reports "default" when no custom variant is active; normalize that to null for the UI. */
        internal fun normalizeVariant(variant: String?): String? =
            variant?.trim()?.takeIf { it.isNotEmpty() && !it.equals("default", ignoreCase = true) }

        /** Whether the watchdog owns [currentNotice] and may clear it without clobbering a real retry banner. */
        internal fun canClearWatchdogNotice(currentNotice: String?, shownNotice: String?): Boolean =
            shownNotice != null && currentNotice == shownNotice

        /** Whether the watchdog may display/update its waiting notice without overwriting a real retry banner. */
        internal fun canShowWatchdogNotice(currentNotice: String?, shownNotice: String?): Boolean =
            currentNotice == null || currentNotice == shownNotice

        /** Target bytes for the first window and each [loadOlder] increment. */
        private const val PAGE_BYTES = 400_000
        /** Messages asked in the first call of a load (OpenCode stores one per model step); then twice as many each call. */
        private const val FIRST_MESSAGES = 20
        /** Most messages asked in one call. */
        private const val MESSAGE_PAGE = 200
        /** Messages of the open chat (as shown) above which [trimToNewest] goes back to its newest ones. */
        private const val TRIM_MESSAGES = 80
        private const val TAG = "OpenCodeBackend"
        /** Silence while waiting for the model before the notice shows (the stall timeout itself is user-configurable). */
        private const val STALL_NOTICE_MS = 20_000L
        private val NON_ACTIVITY_EVENTS = setOf(
            "session.model.selected", "session.agent.selected", "session.renamed", "session.inbox.enqueued", "session.inbox.cancelled"
        )
        private val random = SecureRandom()
        private const val BASE62 = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
        private var lastMs = 0L
        private var counter = 0L

        /**
         * An id in OpenCode's own format ("ses_" / "msg_" + 12 hex digits of time + 14 random characters), so ids made
         * by the app sort like OpenCode's: sessions newest first (descending), messages oldest first.
         */
        @Synchronized
        fun newId(prefix: String, descending: Boolean): String {
            val now = System.currentTimeMillis()
            if (now != lastMs) { lastMs = now; counter = 0 }
            counter++
            var value = now * 0x1000 + counter
            if (descending) value = value.inv()
            val hex = StringBuilder()
            for (i in 5 downTo 0) hex.append(String.format("%02x", (value shr (i * 8)) and 0xff))
            val rnd = StringBuilder()
            repeat(14) { rnd.append(BASE62[random.nextInt(BASE62.length)]) }
            return "${prefix}_$hex$rnd"
        }

        /**
         * Session permission rules for an approval mode. Session rules are checked after the agent's, so they win;
         * the plan agent keeps its "no edits" rule.
         */
        fun rules(mode: String, agent: String): JsonArray? {
            fun rule(action: String, effect: String, resource: String = "*") = buildJsonObject {
                put("action", action); put("resource", resource); put("effect", effect)
            }
            val plan = agent == "plan"
            return when (mode) {
                OpenCodePreferences.MODE_AUTO -> JsonArray(listOfNotNull(rule("*", "allow"), if (plan) rule("edit", "deny") else null))
                OpenCodePreferences.MODE_ASK -> JsonArray(listOfNotNull(
                    rule("shell", "ask"),
                    if (plan) null else rule("edit", "ask"),
                    rule("webfetch", "ask"),
                    rule("websearch", "ask"),
                    rule("external_directory", "ask"),
                    // files the app copied for the chat (OpenCode's `*` also matches across folders; last match wins)
                    rule("external_directory", "allow", "*/.antigem/uploads/*"),
                    // Agent memory: memory files and past chats it reads when the app tells it about them
                    rule("external_directory", "allow", "*/.antigem/memory/*")
                ))
                else -> null
            }
        }
    }
}
