package ai.antigem.data.agent.kiro

import android.app.Application
import android.util.Log
import ai.antigem.data.agent.AgentChatBackend
import ai.antigem.data.agent.ChatSessionStore
import ai.antigem.data.agent.claude.BridgeStartup
import ai.antigem.data.agent.claude.isBridgeUnreachable
import ai.antigem.data.agent.opencode.a
import ai.antigem.data.agent.opencode.bool
import ai.antigem.data.agent.opencode.dbl
import ai.antigem.data.agent.opencode.long
import ai.antigem.data.agent.opencode.o
import ai.antigem.data.agent.opencode.obj
import ai.antigem.data.agent.opencode.str
import ai.antigem.data.agent.queue.QueueDelivery
import ai.antigem.data.remote.dto.AskQuestionResponseItemDto
import ai.antigem.domain.model.AgentKind
import ai.antigem.domain.model.AiModel
import ai.antigem.domain.model.ChatAttachment
import ai.antigem.domain.model.ChatMessage
import ai.antigem.domain.model.Conversation
import ai.antigem.domain.model.MessageRole
import ai.antigem.domain.model.ModelFamily
import ai.antigem.domain.model.QueuedMessage
import ai.antigem.domain.model.ToolCall
import ai.antigem.i18n.L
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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Whether Kiro can be used, as the chat screen and the settings show it. */
enum class KiroState(private val labelText: () -> String) {
    CHECKING({ L.agent.kiroChatBackend.checking }),
    READY({ L.agent.kiroChatBackend.ready }),
    NOT_INSTALLED({ L.agent.kiroChatBackend.notInstalled }),
    NOT_LOGGED_IN({ L.agent.kiroChatBackend.notLoggedIn }),
    DISABLED({ L.agent.kiroChatBackend.turnedOffOnTheServer }),
    OUTDATED({ L.agent.kiroChatBackend.serverUpdateNeeded }),
    OFFLINE({ L.agent.kiroChatBackend.serverOffline }),
    ERROR({ L.agent.kiroChatBackend.error });
    val label: String get() = labelText()

    /** Sending a message cannot work in this state. */
    val isBlocking get() = this == NOT_INSTALLED || this == NOT_LOGGED_IN || this == DISABLED || this == OUTDATED || this == OFFLINE
}

/**
 * Kiro chat backend. The bridge runs one `kiro-cli acp` (Agent Client Protocol) for every Kiro chat; this class lists
 * the chats (read from disk by the bridge, so before Kiro starts), opens one by `session/load` (Kiro replays its whole
 * transcript as `session/update` notifications), follows the event stream (one WebSocket for all chats, replayed after
 * a reconnect), sends prompts, stops turns and answers permission requests. [KiroTranscript] turns the open chat into
 * the chat UI's messages.
 *
 * Kiro starts on first use (the bridge starts it for the first call) and stops when the bridge has been idle for a
 * while: nothing here starts it before a Kiro chat is opened or written in.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class KiroChatBackend(
    private val application: Application,
    private val backendScope: CoroutineScope,
    private val store: ChatSessionStore,
    val prefs: KiroPreferences,
    val client: KiroBridgeClient = KiroBridgeClient(),
    /** Model picked in this backend becomes the default for new chats (false for Jarvis' own chats). */
    private val rememberChoices: Boolean = true
) : AgentChatBackend {

    override val kind = AgentKind.KIRO

    private val _conversations = MutableStateFlow<List<Conversation>>(emptyList())
    override val conversations: StateFlow<List<Conversation>> = _conversations.asStateFlow()
    override val currentConversation: StateFlow<Conversation?> = store.currentConversation.asStateFlow()
    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    override val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()
    private val _conversationError = MutableStateFlow<String?>(null)
    override val conversationError: StateFlow<String?> = _conversationError.asStateFlow()
    private val _isStreaming = MutableStateFlow(false)
    override val isStreaming: StateFlow<Boolean> = _isStreaming.asStateFlow()
    private val _isLoadingConversation = MutableStateFlow(false)
    override val isLoadingConversation: StateFlow<Boolean> = _isLoadingConversation.asStateFlow()

    /** A turn of the chat on screen is running (also while it waits for an approval). */
    val isCurrentChatActivelyRunning: StateFlow<Boolean> = _isStreaming.asStateFlow()

    private val _state = MutableStateFlow(KiroState.CHECKING)
    val state: StateFlow<KiroState> = _state.asStateFlow()
    private val _status = MutableStateFlow<KiroStatus?>(null)
    /** The bridge's last status answer (install, version, login, running, log). */
    val status: StateFlow<KiroStatus?> = _status.asStateFlow()

    private val _availableModels = MutableStateFlow(fallbackModels())
    val availableModels: StateFlow<List<AiModel>> = _availableModels.asStateFlow()
    private val _modelsError = MutableStateFlow<String?>(null)
    val modelsError: StateFlow<String?> = _modelsError.asStateFlow()
    private val _isRefreshingModels = MutableStateFlow(false)
    val isRefreshingModels: StateFlow<Boolean> = _isRefreshingModels.asStateFlow()
    private val _selectedModelId = MutableStateFlow(prefs.model.value.ifBlank { KiroPreferences.DEFAULT_MODEL })
    val selectedModelId: StateFlow<String> = _selectedModelId.asStateFlow()

    /** How full the open chat's context window is (from `_kiro.dev/metadata`), null when Kiro did not say. */
    private val _contextUsage = MutableStateFlow<Int?>(null)
    val contextUsage: StateFlow<Int?> = _contextUsage.asStateFlow()

    private val _pendingApprovals = MutableStateFlow<List<KiroPending>>(emptyList())
    val pendingApprovals: StateFlow<List<KiroPending>> = _pendingApprovals.asStateFlow()
    private val _queuedMessages = MutableStateFlow<List<QueuedMessage>>(emptyList())
    val queuedMessages: StateFlow<List<QueuedMessage>> = _queuedMessages.asStateFlow()

    private val _loginJob = MutableStateFlow<KiroLoginJob?>(null)
    val loginJob: StateFlow<KiroLoginJob?> = _loginJob.asStateFlow()
    private val _cliJob = MutableStateFlow<KiroCliJob?>(null)
    val cliJob: StateFlow<KiroCliJob?> = _cliJob.asStateFlow()

    private val _slashCommands = MutableStateFlow(BUILTIN_COMMANDS)
    val slashCommands: StateFlow<List<ai.antigem.data.remote.SlashCommandItem>> = _slashCommands.asStateFlow()

    private val _toasts = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toasts: SharedFlow<String> = _toasts

    var onTurnFinished: () -> Unit = {}

    private val worker = Dispatchers.Default.limitedParallelism(1)
    private val loadMutex = Mutex()
    private var transcript = KiroTranscript()
    private var loadingHistory = false
    private var attachedId: String? = null

    /** The chat the screen asked for last, set at once on the caller's thread. */
    private val wantedChat = MutableStateFlow<String?>(null)
    private var wantedId: String?
        get() = wantedChat.value
        set(value) { wantedChat.value = value }
    @Volatile private var adoptedDraft: Pair<String, String>? = null

    /** The two IDs of the same chat during its first send (the app's draft id and Kiro's session id). */
    internal fun otherIdForDraft(chatId: String): String? {
        val (draftId, sessionId) = adoptedDraft ?: return null
        return when (chatId) {
            draftId -> sessionId
            sessionId -> draftId
            else -> null
        }
    }

    // ---- worker-owned state
    private val known: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val created = HashSet<String>()
    private val running = HashSet<String>()
    private val loadedSessions = HashSet<String>()
    private val customTitles = HashSet<String>()
    private val archivedLocal: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val localConversations = LinkedHashMap<String, Conversation>()
    private var lastServerCache: List<Conversation> = emptyList()
    private val pendingAll = LinkedHashMap<String, KiroPending>()
    /** Prompt clientId in flight for each chat (a late answer of an old prompt must not end a newer turn). */
    private val activePrompts = HashMap<String, String>()
    /** Chats the user stopped locally: the bridge may still report their prompt as running until Kiro answers. */
    private val stoppedLocally = HashSet<String>()
    private val sessionModels = HashMap<String, String>()
    private val queues = HashMap<String, MutableList<Queued>>()
    private var captureId: String? = null
    private var captureTranscript: KiroTranscript? = null
    private var captureLastAt = 0L
    private var serverStarting = false
    private var processGen: Long? = null
    private var lastSeq = -1L
    private var connectedSince = 0L
    private var skipUntilSeq = -1L

    // ---- cross-thread state
    private var loopJob: Job? = null
    private var eventsJob: Job? = null
    private var emitJob: Job? = null
    private var refreshJob: Job? = null
    private var startJob: Job? = null
    private var loginPollJob: Job? = null
    private var cliPollJob: Job? = null
    @Volatile private var loginStarting = false

    /** True when the caller explicitly picked a model on the open chat (prevents async load from overwriting it). */
    @Volatile
    private var controlsOverridden = false

    private class Queued(val id: String, val text: String, val attachments: List<ChatAttachment>)

    // ------------------------------------------------------------------ lifecycle

    /** Kiro is enabled: check the server, read the chats, follow the event stream (Kiro itself is not started). */
    fun start() {
        if (loopJob?.isActive == true) return
        loopJob = backendScope.launch {
            client.setTrustAll(prefs.allowAll.value)
            refreshStatus()
            while (isActive) {
                refreshSessions()
                if (_loginJob.value?.running == true) pollLoginJob()
                if (_cliJob.value?.running == true) pollCliJob()
                delay(if (_state.value == KiroState.READY) 60_000 else 15_000)
                if (_state.value != KiroState.READY) refreshStatus()
            }
        }
        eventsJob = backendScope.launch(worker) {
            var backoff = 1_000L
            while (isActive) {
                var off = false
                val since = lastSeq + 1
                connectedSince = since
                client.events(since).collect { ev ->
                    when (ev) {
                        is KiroSocketEvent.Opened -> backoff = 1_000L
                        is KiroSocketEvent.Frame -> handleFrame(ev.frame)
                        is KiroSocketEvent.Closed -> {
                            if (ev.disabled) { _state.value = KiroState.DISABLED; off = true }
                            if (ev.outdated) { _state.value = KiroState.OUTDATED; off = true }
                            if (!off && _state.value == KiroState.READY) backendScope.launch { refreshStatus() }
                        }
                    }
                }
                if (off) {
                    // the server refused Kiro: nothing to listen to until it is restarted
                    _toasts.tryEmit(L.agent.kiroChatBackend.serverOff)
                }
                delay(if (off) 60_000 else backoff)
                backoff = (backoff * 2).coerceAtMost(15_000L)
            }
        }
    }

    /** Kiro was turned off: stop everything and forget its chats. */
    fun stop() {
        loopJob?.cancel(); loopJob = null
        eventsJob?.cancel(); eventsJob = null
        emitJob?.cancel(); emitJob = null
        refreshJob?.cancel(); refreshJob = null
        startJob?.cancel(); startJob = null
        loginPollJob?.cancel(); loginPollJob = null
        cliPollJob?.cancel(); cliPollJob = null
        detach()
        _conversations.value = emptyList()
        _state.value = KiroState.CHECKING
        _status.value = null
        _pendingApprovals.value = emptyList()
        _queuedMessages.value = emptyList()
        backendScope.launch(worker) {
            localConversations.clear()
            lastServerCache = emptyList()
            known.clear()
            created.clear()
            running.clear()
            loadedSessions.clear()
            customTitles.clear()
            archivedLocal.clear()
            pendingAll.clear()
            activePrompts.clear()
            stoppedLocally.clear()
            queues.clear()
            sessionModels.clear()
            captureId = null
            captureTranscript = null
            serverStarting = false
            processGen = null
            lastSeq = -1L
            skipUntilSeq = -1L
        }
    }

    /** Leaves the chat on screen (another agent's chat opens). */
    fun detach() {
        wantedChat.value = null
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
            refreshSessions()
            refreshLoginJob()
            refreshCliJob()
        }
    }

    override fun onAppForegrounded() {
        backendScope.launch {
            client.setTrustAll(prefs.allowAll.value)
            if (_state.value != KiroState.READY) refreshStatus()
            refreshSessions()
            refreshLoginJob()
            refreshCliJob()
        }
    }

    /**
     * Asks the bridge whether Kiro is installed and signed in. An unreachable bridge right after the app starts keeps
     * "Checking…" and is asked again every 2 s (the local server is still coming up).
     */
    suspend fun refreshStatus(showProgress: Boolean = false) {
        if (showProgress && _state.value != KiroState.READY) _state.value = KiroState.CHECKING
        var result = client.status()
        while (result.exceptionOrNull()?.isBridgeUnreachable() == true && BridgeStartup.isStartingUp()) {
            if (_state.value != KiroState.READY) _state.value = KiroState.CHECKING
            delay(2_000)
            result = client.status()
        }
        if (result.isSuccess) BridgeStartup.markReached()
        result
            .onSuccess { st ->
                _status.value = st
                _state.value = when {
                    !st.installed -> KiroState.NOT_INSTALLED
                    st.auth_checked && !st.logged_in -> KiroState.NOT_LOGGED_IN
                    !st.auth_checked -> KiroState.CHECKING
                    else -> KiroState.READY
                }
            }
            .onFailure { e ->
                _state.value = when {
                    e is KiroUnavailableException && e.disabled -> KiroState.DISABLED
                    e is KiroUnavailableException && e.outdated -> KiroState.OUTDATED
                    e is java.io.IOException -> KiroState.OFFLINE
                    else -> KiroState.ERROR
                }
                _status.value = KiroStatus(error = e.message)
            }
    }

    /** After login or install the bridge's `whoami` may still be refreshing: poll briefly until the state settles. */
    private fun awaitReady() {
        backendScope.launch {
            repeat(15) {
                refreshStatus()
                if (_state.value == KiroState.READY || _state.value == KiroState.NOT_LOGGED_IN) {
                    refreshSessions()
                    return@launch
                }
                delay(2_000)
            }
        }
    }

    /** Installs or updates the Kiro CLI on the server and follows the log. */
    fun startCliJob(@Suppress("UNUSED_PARAMETER") action: String = "install") {
        if (cliPollJob?.isActive == true) return
        backendScope.launch {
            client.cliJob().getOrNull()?.takeIf { it.running }?.let { existing ->
                _cliJob.value = existing
                pollCliJob()
                return@launch
            }
            client.startInstall()
                .onSuccess { job ->
                    _cliJob.value = job
                    if (job.running) pollCliJob() else finishCliJob(job)
                }
                .onFailure { _toasts.tryEmit(L.agent.kiroChatBackend.couldNotStartInstall(it.message)) }
        }
    }

    private fun pollCliJob() {
        if (cliPollJob?.isActive == true) return
        cliPollJob = backendScope.launch {
            while (isActive) {
                delay(1_500)
                val j = client.cliJob().getOrNull() ?: continue
                _cliJob.value = j
                if (!j.running) {
                    finishCliJob(j)
                    break
                }
            }
        }
    }

    private fun finishCliJob(j: KiroCliJob) {
        val ok = j.exit_code == 0
        _toasts.tryEmit(if (ok) L.agent.kiroChatBackend.kiroCliInstalled else L.agent.kiroChatBackend.installFailed)
        if (ok) awaitReady() else backendScope.launch { refreshStatus() }
    }

    /** Picks up an install job that is still running (the settings page was reopened). */
    fun refreshCliJob() {
        backendScope.launch {
            val j = client.cliJob().getOrNull() ?: return@launch
            _cliJob.value = j
            if (j.running) pollCliJob()
        }
    }

    /** Starts a device-code login on the bridge and follows it: Builder ID (free), Google or GitHub (paid accounts). */
    fun startLogin(provider: String = "builder") {
        if (loginPollJob?.isActive == true || loginStarting) return
        loginStarting = true
        backendScope.launch {
            try {
                client.loginJob().getOrNull()?.takeIf { it.running }?.let { existing ->
                    _loginJob.value = existing
                    pollLoginJob()
                    return@launch
                }
                client.startLogin(provider)
                    .onSuccess { job ->
                        _loginJob.value = job
                        if (job.running) pollLoginJob() else finishLoginJob(job)
                    }
                    .onFailure { _toasts.tryEmit(L.agent.kiroChatBackend.couldNotStartLogin(it.message)) }
            } finally {
                loginStarting = false
            }
        }
    }

    private fun pollLoginJob() {
        if (loginPollJob?.isActive == true) return
        loginPollJob = backendScope.launch {
            while (isActive) {
                delay(1_500)
                val j = client.loginJob().getOrNull() ?: continue
                _loginJob.value = j
                if (!j.running) {
                    finishLoginJob(j)
                    break
                }
            }
        }
    }

    private fun finishLoginJob(j: KiroLoginJob) {
        if (j.exit_code == 0) {
            _toasts.tryEmit(L.agent.kiroChatBackend.loggedIn)
            awaitReady()
        } else if (j.error.isNotBlank()) {
            _toasts.tryEmit(L.agent.kiroChatBackend.loginFailed(j.error.take(160)))
        }
    }

    /** Picks up a login that is still running (the settings page was reopened). */
    fun refreshLoginJob() {
        backendScope.launch {
            val j = client.loginJob().getOrNull() ?: return@launch
            _loginJob.value = j
            if (j.running) pollLoginJob()
        }
    }

    fun logout() {
        backendScope.launch {
            client.logout()
                .onSuccess {
                    _loginJob.value = null
                    _toasts.tryEmit(L.agent.kiroChatBackend.loggedOut)
                    refreshStatus(showProgress = true)
                }
                .onFailure { _toasts.tryEmit(L.agent.kiroChatBackend.couldNotLogout(it.message)) }
        }
    }

    /** Restarts Kiro now (running replies stop); [onDone] (main thread) gets the error or null. */
    fun restartServer(onDone: (String?) -> Unit = {}) {
        backendScope.launch {
            val r = client.restart()
            withContext(worker) {
                loadedSessions.clear()
                running.clear()
                activePrompts.clear()
                transcript.settleAll()
                serverStarting = false
                emitNow()
            }
            refreshStatus()
            withContext(Dispatchers.Main) { onDone(r.exceptionOrNull()?.message) }
        }
    }

    /** Stops Kiro now (it starts again on the next use). */
    fun stopServer(onDone: (String?) -> Unit = {}) {
        backendScope.launch {
            val r = client.stopProcess()
            withContext(worker) {
                loadedSessions.clear()
                running.clear()
                activePrompts.clear()
                transcript.settleAll()
                serverStarting = false
                emitNow()
            }
            refreshStatus()
            withContext(Dispatchers.Main) { onDone(r.exceptionOrNull()?.message) }
        }
    }

    /** The user started typing in a Kiro chat: Kiro starts now, so the message doesn't wait for it. */
    fun warmUp() = ensureStarted()

    /** Kiro's slash commands are its own app commands; no extra skills are listed here. */
    fun refreshSkills() {}

    /** Starts Kiro in the background when it is not running (a Kiro chat was opened). */
    private fun ensureStarted() {
        if (_state.value != KiroState.READY || startJob?.isActive == true) return
        if (_status.value?.running == true) return
        startJob = backendScope.launch {
            client.start().onFailure { Log.w(TAG, "start failed: ${it.message}") }
            refreshStatus()
        }
    }

    // ------------------------------------------------------------------ models

    /** Kiro's models come with every `session/new` / `session/load`; the known list shows meanwhile. */
    fun refreshModels() {
        backendScope.launch {
            _isRefreshingModels.value = true
            try {
                if (_availableModels.value.isEmpty()) _availableModels.value = fallbackModels()
                _modelsError.value = null
                if (_state.value == KiroState.READY) ensureStarted()
            } finally {
                _isRefreshingModels.value = false
            }
        }
    }

    private fun modelsFrom(models: JsonObject?): List<AiModel> {
        val arr = models?.a("availableModels") ?: return emptyList()
        return arr.mapNotNull { e ->
            val m = e.obj() ?: return@mapNotNull null
            val id = m.str("modelId") ?: return@mapNotNull null
            if (id.isBlank()) return@mapNotNull null
            AiModel(
                id = id,
                displayName = kiroModelName(id, m.str("name").orEmpty()),
                family = ModelFamily.OTHER,
                supportsThinking = false,
                description = m.str("description").orEmpty(),
                key = id,
                baseName = "Kiro"
            )
        }
    }

    private fun kiroModelName(id: String, name: String): String = when (id) {
        "auto" -> L.agent.kiroChatBackend.modelAuto
        "claude-sonnet-4.5" -> "Claude Sonnet 4.5"
        "claude-haiku-4.5" -> "Claude Haiku 4.5"
        "deepseek-3.2" -> "DeepSeek 3.2"
        "minimax-m2.5" -> "MiniMax M2.5"
        "minimax-m2.1" -> "MiniMax M2.1"
        "glm-5" -> "GLM-5"
        "qwen3-coder-next" -> "Qwen3 Coder Next"
        else -> name.takeIf { it.isNotBlank() && it != id } ?: id
    }

    /** The model of a new chat: the one picked last, else Kiro's default ("auto"). */
    private fun defaultModelId(): String = prefs.model.value.ifBlank { KiroPreferences.DEFAULT_MODEL }

    /** Readable name of a model id. */
    fun modelLabel(modelId: String): String {
        if (modelId.isBlank()) return L.agent.kiroChatBackend.modelAuto
        return _availableModels.value.find { it.id == modelId }?.displayName ?: kiroModelName(modelId, "")
    }

    fun resolvedDefaultModel(): String = defaultModelId()

    fun selectModel(modelId: String) {
        controlsOverridden = true
        _selectedModelId.value = modelId
        if (rememberChoices) prefs.setModel(modelId)
        val conv = store.currentConversation.value?.takeIf { it.agent == AgentKind.KIRO } ?: return
        store.currentConversation.value = conv.copy(modelId = modelId)
        backendScope.launch(worker) {
            val id = attachedId ?: return@launch
            if (id.startsWith(NEW_PREFIX) || id !in loadedSessions) return@launch
            if (sessionModels[id] == modelId) return@launch
            client.rpc("session/set_model", buildJsonObject {
                put("sessionId", id)
                put("modelId", modelId)
            }).onSuccess { sessionModels[id] = modelId }
                .onFailure { _toasts.tryEmit(L.agent.kiroChatBackend.couldNotSwitchToModel(modelLabel(modelId), it.message)) }
        }
    }

    /** Kiro's reasoning effort list is not exposed over ACP (its metadata reports reasoning as unavailable). */
    fun selectEffort(@Suppress("UNUSED_PARAMETER") effort: String) {}

    fun effortsOf(@Suppress("UNUSED_PARAMETER") modelId: String): List<String> = emptyList()

    fun defaultEffortOf(@Suppress("UNUSED_PARAMETER") modelId: String): String? = null

    /** Switches the model of any chat (open or not); applies to its next message. */
    suspend fun switchModelOf(sessionId: String, modelId: String, @Suppress("UNUSED_PARAMETER") effort: String? = null): Result<Unit> = withContext(worker) {
        if (sessionId !in loadedSessions) captureSession(sessionId, applyToUi = false)
        val r = client.rpc("session/set_model", buildJsonObject {
            put("sessionId", sessionId)
            put("modelId", modelId)
        })
        if (r.isSuccess) {
            sessionModels[sessionId] = modelId
            lastServerCache = lastServerCache.map { if (it.id == sessionId) it.copy(modelId = modelId) else it }
            localConversations[sessionId]?.let { localConversations[sessionId] = it.copy(modelId = modelId) }
            if (attachedId == sessionId && !controlsOverridden) {
                _selectedModelId.value = modelId
                updateSelectedChat(sessionId) { it.copy(modelId = modelId) }
            }
            publishConversations()
        }
        r.map { }
    }

    /** Applies the model picked in the app to chat [sid] when it differs from what the chat runs on (on worker). */
    private suspend fun applyChatModel(sid: String) {
        val model = _selectedModelId.value.ifBlank { KiroPreferences.DEFAULT_MODEL }
        if (sessionModels[sid] == model) return
        client.rpc("session/set_model", buildJsonObject {
            put("sessionId", sid)
            put("modelId", model)
        }).onSuccess { sessionModels[sid] = model }
            .onFailure { _toasts.tryEmit(L.agent.kiroChatBackend.couldNotSwitchToModel(modelLabel(model), it.message)) }
    }

    /** Reads a session's model and modes from a `session/new` or `session/load` result (on worker). */
    private fun applySessionInfo(sid: String, res: JsonObject?, applySelection: Boolean) {
        if (res == null) return
        val models = res.o("models") ?: return
        val list = modelsFrom(models)
        if (list.isNotEmpty()) _availableModels.value = list
        val current = models.str("currentModelId")
        if (!current.isNullOrBlank()) {
            sessionModels[sid] = current
            if (applySelection && !controlsOverridden && attachedId == sid && wantedId == sid) {
                _selectedModelId.value = current
                updateSelectedChat(sid) { if (it.modelId != current) it.copy(modelId = current) else it }
            }
        }
    }

    // ------------------------------------------------------------------ chats

    suspend fun refreshSessions() {
        val list = client.sessions().getOrElse { return }
        val convs = list.map { conversationOf(it) }
        val archived = archivedLocal.toSet()
        val convsShown = convs.map { if (it.id in archived) it.copy(archived = true) else it }
        withContext(worker) {
            for (s in list) {
                known.add(s.id)
                if (s.running && s.id !in stoppedLocally) running.add(s.id)
                else if (s.id != attachedId || !transcript.isTurnActive) running.remove(s.id)
                if (s.model.isNotBlank() && s.id !in sessionModels) sessionModels[s.id] = s.model
            }
            val ids = list.map { it.id }.toSet()
            localConversations.keys.removeAll(ids)
            lastServerCache = convsShown
            publishConversations()
            val sid = attachedId
            if (sid != null && sid !in running && !transcript.isTurnActive && !queues[sid].isNullOrEmpty()) {
                backendScope.launch(worker) { drainQueue(sid) }
            }
        }
    }

    private fun publishConversations() {
        val archived = archivedLocal.toSet()
        _conversations.value = (localConversations.values.map { c ->
            c.copy(isRunning = c.id in running, archived = c.id in archived)
        } + lastServerCache.map { c ->
            c.copy(isRunning = c.id in running, archived = c.id in archived)
        })
            .distinctBy { it.id }
            .sortedByDescending { it.updatedAt }
    }

    private fun conversationOf(s: KiroSession): Conversation {
        val title = ai.antigem.data.remote.PromptExpansion.cleanTitle(s.title).lines().firstOrNull { it.isNotBlank() }?.trim()
            ?.let { if (it.length > 80) it.take(80) + "…" else it }
            ?: L.agent.kiroChatBackend.kiroChat
        return Conversation(
            id = s.id,
            title = title,
            modelId = s.model,
            sessionId = s.id,
            createdAt = s.created_ms.takeIf { it > 0 } ?: System.currentTimeMillis(),
            updatedAt = s.updated_ms.takeIf { it > 0 } ?: s.created_ms.takeIf { it > 0 } ?: System.currentTimeMillis(),
            isRunning = s.running,
            workspaceUri = if (s.cwd.isBlank()) "" else "file://${s.cwd}",
            agent = AgentKind.KIRO
        )
    }

    override fun startNewChat() {
        val id = NEW_PREFIX + UUID.randomUUID()
        _selectedModelId.value = defaultModelId()
        // The worker resets the transcript later. Never publish the new id with the old messages.
        _messages.value = emptyList()
        store.currentConversation.value = Conversation(
            id = id, title = "New Chat", modelId = _selectedModelId.value, sessionId = id,
            workspaceUri = defaultWorkspaceUri(), agent = AgentKind.KIRO
        )
        wantedChat.value = id
        _conversationError.value = null
        _isLoadingConversation.value = false
        _isStreaming.value = false
        _pendingApprovals.value = emptyList()
        _queuedMessages.value = emptyList()
        _contextUsage.value = null
        backendScope.launch(worker) {
            if (!isSelected(id)) return@launch
            switchTo(id)
            emitNow()
        }
    }

    /** The folder of the fresh chat (nothing sent yet). */
    fun setWorkspaceOfNewChat(path: String) {
        val conv = store.currentConversation.value ?: return
        if (conv.agent != AgentKind.KIRO || conv.id in known || path.isBlank()) return
        updateSelectedChat(conv.id) { it.copy(workspaceUri = if (path.startsWith("file://")) path else "file://$path") }
    }

    override fun selectConversation(id: String) {
        controlsOverridden = false
        val conv = _conversations.value.find { it.id == id }
            ?: Conversation(id = id, title = L.agent.kiroChatBackend.kiroChat, sessionId = id, agent = AgentKind.KIRO)
        store.currentConversation.value = conv
        if (conv.modelId.isNotBlank()) _selectedModelId.value = conv.modelId
        wantedChat.value = id
        _conversationError.value = null
        _isLoadingConversation.value = true
        _isStreaming.value = conv.isRunning
        _pendingApprovals.value = emptyList()
        _queuedMessages.value = emptyList()
        _contextUsage.value = null
        _messages.value = emptyList()
        backendScope.launch(worker) {
            if (wantedId != id) return@launch
            switchTo(id)
            if (id.startsWith(NEW_PREFIX)) {
                emitNow()
            } else {
                loadingHistory = true
                try {
                    val loaded = captureSession(id, applyToUi = true)
                    if (loaded != null) {
                        known.add(id)
                        loadedSessions.add(id)
                        if (attachedId == id && wantedId == id && transcript.sessionId == id && !transcript.isTurnActive) {
                            transcript = loaded
                        }
                    } else if (wantedId == id && attachedId == id) {
                        _conversationError.value = L.agent.kiroChatBackend.couldNotLoadThisChat
                    }
                } finally {
                    if (attachedId == id) loadingHistory = false
                }
            }
            if (wantedId != id || attachedId != id) return@launch
            emitNow()
            _isLoadingConversation.value = false
            drainQueue(id)
        }
        ensureStarted()
    }

    /** Makes [id] the chat on screen (null: none). On [worker]. */
    private fun switchTo(id: String?) {
        if (id != null && attachedId == id && transcript.sessionId == id) {
            loadingHistory = false
            return
        }
        transcript = KiroTranscript(id.orEmpty())
        _pendingApprovals.value = emptyList()
        _contextUsage.value = null
        attachedId = id
        loadingHistory = false
    }

    /**
     * Loads [sessionId] into the acp process with `session/load` and collects the replay Kiro sends for it (marked
     * `_meta.kiro.replay`). Replay updates arriving on the event stream are routed into the returned transcript while
     * this runs, so the chat on screen is not touched when [applyToUi] is false. Null when the load failed. On [worker].
     */
    private suspend fun captureSession(sessionId: String, applyToUi: Boolean): KiroTranscript? = loadMutex.withLock {
        val t = KiroTranscript(sessionId)
        t.beginReplay()
        captureId = sessionId
        captureTranscript = t
        captureLastAt = 0L
        val r = try {
            client.rpc("session/load", buildJsonObject {
                put("sessionId", sessionId)
                put("cwd", workspacePathFor(sessionId))
                put("mcpServers", JsonArray(emptyList()))
            }, timeoutMs = LOAD_TIMEOUT_MS)
        } catch (e: Throwable) {
            captureId = null
            captureTranscript = null
            return@withLock null
        }
        // Kiro streams the replay notifications around its `session/load` answer: wait until they go quiet
        val started = System.currentTimeMillis()
        var last = captureLastAt
        while (true) {
            val now = System.currentTimeMillis()
            if (now - started >= REPLAY_MAX_MS) break
            if (last == 0L) {
                if (now - started >= REPLAY_MIN_MS) break
            } else if (now - last >= REPLAY_QUIET_MS) break
            delay(100)
            val seen = captureLastAt
            if (seen != last) last = seen
        }
        captureId = null
        captureTranscript = null
        if (r.isFailure) {
            Log.w(TAG, "session/load $sessionId failed: ${r.exceptionOrNull()?.message}")
            return@withLock null
        }
        val res = r.getOrNull().obj()
        applySessionInfo(sessionId, res, applySelection = applyToUi)
        t.endReplay()
        t
    }

    /** A new chat got its Kiro session id: the app's temporary id is replaced everywhere (on [worker]). */
    private fun remap(tempId: String, sessionId: String) {
        store.onThreadMoved(kind, tempId, sessionId)
        known.add(sessionId)
        created.add(sessionId)
        val local = localConversations.remove(tempId)
        if (running.remove(tempId)) running.add(sessionId)
        queues.remove(tempId)?.let { old -> queues.getOrPut(sessionId) { mutableListOf() }.addAll(0, old) }
        if (attachedId == tempId) {
            attachedId = sessionId
            transcript.sessionId = sessionId
        }
        if (wantedChat.compareAndSet(tempId, sessionId)) {
            adoptedDraft = tempId to sessionId
            updateSelectedChat(tempId) { it.copy(id = sessionId, sessionId = sessionId) }
        }
        localConversations[sessionId] = (local ?: Conversation(id = sessionId, agent = AgentKind.KIRO)).copy(
            id = sessionId, sessionId = sessionId, agent = AgentKind.KIRO
        )
        publishConversations()
    }

    private fun updateSelectedChat(id: String, update: (Conversation) -> Conversation) {
        store.currentConversation.update { chat ->
            if (chat?.id == id && chat.agent == kind) update(chat) else chat
        }
    }

    private fun isSelected(id: String): Boolean = wantedId == id &&
        store.currentConversation.value?.let { it.id == id && it.agent == kind } == true

    override fun sendMessage(content: String, delivery: QueueDelivery?) {
        val atts = delivery?.message?.attachments ?: store.attachments.value
        if (content.isBlank() && atts.isEmpty()) return
        val conv = store.currentConversation.value ?: return
        if (conv.agent != AgentKind.KIRO) return
        val st = _state.value
        if (st.isBlocking) {
            delivery?.rejected()
            _toasts.tryEmit(L.agent.kiroChatBackend.notAvailableState(st.label))
            return
        }
        if (delivery == null) store.attachments.value = emptyList()
        val text = content.trim()
        val first = ai.antigem.data.remote.PromptExpansion.collapse(text.ifBlank { L.agent.kiroChatBackend.attachment })
            .lines().firstOrNull { it.isNotBlank() } ?: L.agent.kiroChatBackend.chat
        val title = if (conv.title == "New Chat" || conv.title.isBlank()) {
            first.take(40) + if (first.length > 40) "..." else ""
        } else conv.title
        val updated = conv.copy(title = title, updatedAt = System.currentTimeMillis(), modelId = _selectedModelId.value)
        store.currentConversation.value = updated
        _conversationError.value = null
        backendScope.launch(worker) {
            if (attachedId != conv.id) switchTo(conv.id)
            if (delivery != null && transcript.isTurnActive) {
                delivery.rejected()
                return@launch
            }
            if (transcript.isTurnActive) {
                val q = Queued("q_" + UUID.randomUUID(), text, atts)
                queues.getOrPut(conv.id) { mutableListOf() }.add(q)
                publishQueue()
                return@launch
            }
            send(updated, text, atts, delivery)
        }
    }

    /** Sends a prompt to chat [conv] now (on [worker]). */
    private suspend fun send(conv: Conversation, text: String, atts: List<ChatAttachment>, delivery: QueueDelivery? = null) {
        var id = conv.id
        val coldStart = _status.value?.running != true
        if (coldStart) serverStarting = true
        localConversations[id] = conv
        running.add(id)
        publishConversations()

        // an older chat the acp process does not hold: read its history first, so the reply joins it
        if (!id.startsWith(NEW_PREFIX) && id !in loadedSessions) {
            loadingHistory = true
            val loaded = try {
                captureSession(id, applyToUi = true)
            } finally {
                if (attachedId == id) loadingHistory = false
            }
            if (loaded == null) {
                if (coldStart) serverStarting = false
                running.remove(id)
                delivery?.rejected()
                failTurn(transcript, id, null, L.agent.kiroChatBackend.couldNotStartChat, null)
                return
            }
            known.add(id)
            loadedSessions.add(id)
            if (attachedId == id) transcript = loaded
            localConversations[id] = conv
        }
        val t = transcript
        val clientId = "agm_" + UUID.randomUUID()
        val images = atts.filter { it.isImage && (!it.base64.isNullOrBlank() || !it.localUri.isNullOrBlank()) }
        t.addLocalPrompt(clientId, text, atts.filter { !it.reference && it !in images }.map { it.name }, images)
        emitNow()

        // a fresh chat gets its Kiro session first
        if (id.startsWith(NEW_PREFIX)) {
            val r = client.rpc("session/new", buildJsonObject {
                put("cwd", workspacePath(conv) ?: defaultWorkspacePath())
                put("mcpServers", JsonArray(emptyList()))
            }, timeoutMs = LOAD_TIMEOUT_MS)
            val res = r.getOrNull().obj()
            val sid = res.str("sessionId")
            if (r.isFailure || sid.isNullOrBlank()) {
                if (coldStart) serverStarting = false
                running.remove(id)
                delivery?.rejected()
                failTurn(t, id, clientId, L.agent.kiroChatBackend.couldNotStartChat, r.exceptionOrNull())
                return
            }
            applySessionInfo(sid, res, applySelection = false)
            val tempId = id
            id = sid
            remap(tempId, sid)
            loadedSessions.add(sid)
            emitNow()
        }
        applyChatModel(id)
        // Stop pressed while a new chat was still being created: its turn is already over
        if (t === transcript && !t.isTurnActive) {
            running.remove(id)
            emitNow()
            return
        }
        stoppedLocally.remove(id)
        activePrompts[id] = clientId

        val blocks = mutableListOf<JsonObject>()
        val notes = mutableListOf<String>()
        for (a in atts) {
            val b64 = ai.antigem.data.media.InlineMediaStore.base64Of(a)
            val mime = (a.mimeType ?: ai.antigem.data.files.AttachedFiles.mimeOf(a.name)).orEmpty().lowercase()
            if (!b64.isNullOrBlank() && (a.isImage || mime.startsWith("image/")) && mime in IMAGE_TYPES) {
                blocks.add(buildJsonObject { put("type", "image"); put("data", b64); put("mimeType", mime) })
            } else if (!a.reference && a.path.startsWith("/")) {
                notes.add("Attached file: ${a.path}") // i18n: keep (the model reads it)
            }
        }
        val promptText = (listOf(text) + notes).filter { it.isNotBlank() }.joinToString("\n\n")
            .ifBlank { "See the attached file." } // i18n: keep (the model reads it)
        blocks.add(0, buildJsonObject { put("type", "text"); put("text", promptText) })

        // project checkpoint (when on): the files right before Kiro gets the message
        val messageKey = "u_" + KiroTranscript.safeId(clientId)
        // project checkpoint (when on): the files right before Kiro gets the message
        ai.antigem.data.checkpoint.ProjectCheckpoints.beforeTurn(
            AgentKind.KIRO, id, conv.workspaceUri, messageKey, text, midTurn = delivery != null
        )
        val promptParams = buildJsonObject {
            put("sessionId", id)
            put("prompt", JsonArray(blocks))
        }
        var r = client.rpc("session/prompt", promptParams, timeoutMs = PROMPT_TIMEOUT_MS)
        val firstError = r.exceptionOrNull()
        if (r.isFailure && firstError != null && looksLikeUnknownSession(firstError)) {
            // Kiro forgot the session (the process restarted): load it back and try once more
            Log.w(TAG, "prompt failed (${firstError.message}); reloading session $id and retrying")
            if (captureSession(id, applyToUi = false) != null) {
                loadedSessions.add(id)
                r = client.rpc("session/prompt", promptParams, timeoutMs = PROMPT_TIMEOUT_MS)
            }
        }
        if (r.isSuccess) delivery?.accepted() else delivery?.rejected()
        if (coldStart) serverStarting = false
        val error = r.exceptionOrNull()
        val stopReason = r.getOrNull().obj().str("stopReason")
        // the user may have pressed Stop (or sent a new prompt) while this prompt was waiting: only the prompt that
        // is still the chat's current one updates the chat state
        val currentPrompt = activePrompts[id] == clientId
        if (currentPrompt) {
            activePrompts.remove(id)
            running.remove(id)
        }
        if (r.isFailure) {
            if (currentPrompt) {
                if ((error as? KiroRpcException)?.unavailable == true) refreshStatus()
                failTurn(t, id, clientId, L.agent.kiroChatBackend.kiroDidNotTakeTheMessage, error)
            }
            return
        }
        val cancelled = stopReason == "cancelled"
        val failed = stopReason == "max_tokens" || stopReason == "refusal"
        val endedHere = t.finishTurn(stopReason, clientId)
        if (t === transcript && attachedId == id) emitNow()
        if (currentPrompt && endedHere && (store.currentConversation.value?.id == id || id == attachedId)) {
            store.onTurnEnded(kind, id, failed, cancelled)
            if (store.currentConversation.value?.id == id) onTurnFinished()
        }
        publishConversations()
        scheduleRefresh()
        if (attachedId == id && currentPrompt) backendScope.launch(worker) { drainQueue(id) }
    }

    private fun looksLikeUnknownSession(e: Throwable): Boolean {
        val m = e.message.orEmpty().lowercase()
        return ("session" in m && ("not found" in m || "no session" in m || "unknown" in m || "invalid" in m || "expired" in m || "not loaded" in m)) ||
            "no session found" in m
    }

    private fun failTurn(t: KiroTranscript, sid: String, clientId: String?, title: String, e: Throwable?) {
        Log.w(TAG, "$title: ${e?.message}")
        if (attachedId == sid && transcript === t) {
            if (clientId != null) t.removeLocalPrompt(clientId)
            t.failTurn(clientId, title, e?.message ?: L.agent.kiroChatBackend.unknownError)
            emitNow()
        } else if (t === transcript) {
            if (clientId != null) t.removeLocalPrompt(clientId)
            t.addError(title, e?.message ?: L.agent.kiroChatBackend.unknownError)
            if (wantedId == sid) emitNow()
        }
        if (store.currentConversation.value?.id == sid || sid == attachedId) {
            store.onTurnEnded(kind, sid, true, false)
            if (store.currentConversation.value?.id == sid) onTurnFinished()
        }
        publishConversations()
        scheduleRefresh()
        if (attachedId == sid && clientId != null) backendScope.launch(worker) { drainQueue(sid) }
    }

    /** Stops a chat's turn, open or not. */
    suspend fun interrupt(sessionId: String): Result<Unit> =
        client.rpc("session/cancel", buildJsonObject { put("sessionId", sessionId) }).map { }

    override fun stopStreaming() {
        val id = store.currentConversation.value?.takeIf { it.agent == AgentKind.KIRO }?.id ?: return
        backendScope.launch(worker) {
            // a waiting approval would keep Kiro blocked after the cancel: decline them first
            val waiting = pendingAll.values.filter { it.sessionId == id || it.sessionId.isBlank() }
            for (p in waiting) {
                pendingAll.remove(p.key)
                client.reply(p.key, cancelledReply())
            }
            // End the turn on screen at once: Kiro's prompt answer can take a while (or never come), and Stop must
            // always clear the spinner and free the chat.
            val hadPrompt = activePrompts.remove(id) != null || id in running
            running.remove(id)
            val hadTurn = transcript.sessionId == id && transcript.isTurnActive
            if (hadTurn) {
                transcript.finishTurn("cancelled")
                stoppedLocally.add(id)
            } else if (hadPrompt) {
                stoppedLocally.add(id)
            }
            if (hadTurn || hadPrompt || waiting.isNotEmpty()) {
                emitNow()
                if (hadTurn || hadPrompt) {
                    store.onTurnEnded(kind, id, false, true)
                    if (store.currentConversation.value?.id == id) onTurnFinished()
                    publishConversations()
                    scheduleRefresh()
                }
            }
            interrupt(id).onFailure { _toasts.tryEmit(L.agent.kiroChatBackend.couldNotStopMessage(it.message)) }
        }
    }

    override fun deleteConversation(id: String) {
        backendScope.launch {
            if (id in known) {
                val r = client.deleteSession(id)
                if (r.isFailure) {
                    _toasts.tryEmit(L.agent.kiroChatBackend.couldNotDeleteMessage(r.exceptionOrNull()?.message))
                    return@launch
                }
            }
            withContext(worker) {
                localConversations.remove(id)
                lastServerCache = lastServerCache.filter { it.id != id }
                known.remove(id)
                created.remove(id)
                sessionModels.remove(id)
                queues.remove(id)
                archivedLocal.remove(id)
                publishConversations()
            }
            if (store.currentConversation.value?.id == id) startNewChat()
        }
    }

    override fun forkConversation(@Suppress("UNUSED_PARAMETER") id: String) {
        _toasts.tryEmit(L.agent.kiroChatBackend.cantBeCopied)
    }

    fun renameConversation(id: String, title: String) {
        backendScope.launch {
            val clean = title.trim()
            if (id !in known) {
                withContext(worker) { applyTitle(id, clean.ifBlank { L.agent.kiroChatBackend.kiroChat }, force = true) }
                return@launch
            }
            client.renameSession(id, clean)
                .onSuccess {
                    withContext(worker) {
                        if (clean.isBlank()) customTitles.remove(id) else customTitles.add(id)
                        if (clean.isNotBlank()) applyTitle(id, clean, force = true) else scheduleRefresh()
                    }
                }
                .onFailure { _toasts.tryEmit(L.agent.kiroChatBackend.couldNotRenameMessage(it.message)) }
        }
    }

    /** Archives / unarchives a chat. Kiro keeps no archive flag: the app remembers it for this run. */
    fun setArchived(id: String, archived: Boolean) {
        backendScope.launch(worker) {
            if (archived) archivedLocal.add(id) else archivedLocal.remove(id)
            publishConversations()
            store.currentConversation.value?.takeIf { it.id == id }?.let { store.currentConversation.value = it.copy(archived = archived) }
        }
    }

    /** Messages of a chat for memory: the whole Kiro chat is one replay, read through `session/load`. */
    internal suspend fun memoryPages(id: String, @Suppress("UNUSED_PARAMETER") tailOnly: Boolean, consume: (List<ChatMessage>) -> Boolean) {
        if (_status.value?.installed != true) error("Kiro is not installed")
        val messages = withContext(worker) {
            val loaded = captureSession(id, applyToUi = false) ?: error("Could not load the Kiro chat")
            loaded.toChatMessages(id, emptySet())
        }
        consume(messages)
    }

    /** Messages of a chat that is not open (export / share from the sidebar, Jarvis, memory). */
    suspend fun loadMessages(id: String): List<ChatMessage> = withContext(worker) {
        val loaded = captureSession(id, applyToUi = false) ?: return@withContext emptyList()
        loaded.toChatMessages(id, emptySet())
    }

    // ------------------------------------------------------------------ app commands

    enum class AppCommand { MODEL_PICKER, SETTINGS, NEW_CHAT }

    fun appCommand(text: String): AppCommand? = when (text.trim().lowercase()) {
        "/model", "/models" -> AppCommand.MODEL_PICKER
        "/settings", "/status" -> AppCommand.SETTINGS
        "/new", "/clear" -> AppCommand.NEW_CHAT
        else -> null
    }

    /** Starts a new chat and creates its Kiro session right away (Jarvis and its tasks need it before the first message). */
    suspend fun createChatNow(projectPath: String? = null, modelId: String? = null): String {
        startNewChat()
        projectPath?.takeIf { it.isNotBlank() }?.let { setWorkspaceOfNewChat(it) }
        modelId?.takeIf { it.isNotBlank() }?.let { selectModel(it) }
        val conv = store.currentConversation.value ?: error("Could not create the chat")
        return withContext(worker) {
            val tempId = conv.id
            if (attachedId != tempId) switchTo(tempId)
            localConversations[tempId] = conv
            publishConversations()
            val r = client.rpc("session/new", buildJsonObject {
                put("cwd", workspacePath(conv) ?: defaultWorkspacePath())
                put("mcpServers", JsonArray(emptyList()))
            }, timeoutMs = LOAD_TIMEOUT_MS)
            val res = r.getOrNull().obj()
            val sid = res.str("sessionId")
            if (r.isFailure || sid.isNullOrBlank()) error("Could not create the Kiro chat: ${r.exceptionOrNull()?.message ?: "no session id"}")
            applySessionInfo(sid, res, applySelection = false)
            remap(tempId, sid)
            loadedSessions.add(sid)
            applyChatModel(sid)
            emitNow()
            sid
        }
    }

    /** Asks again: the prompt of reply [assistantMessageId] is sent once more. */
    fun regenerate(assistantMessageId: String) {
        backendScope.launch(worker) {
            if (transcript.isTurnActive) { _toasts.tryEmit(L.agent.kiroChatBackend.stopTheReplyFirst); return@launch }
            val prompt = promptBefore(assistantMessageId)
            if (prompt.isNullOrBlank()) { _toasts.tryEmit(L.agent.kiroChatBackend.nothingToRetryHere); return@launch }
            withContext(Dispatchers.Main) { sendMessage(prompt) }
        }
    }

    private fun promptBefore(assistantMessageId: String): String? {
        val list = _messages.value
        val i = list.indexOfFirst { it.id == assistantMessageId }
        if (i < 0) return null
        val user = list.subList(0, i).lastOrNull { it.role == MessageRole.USER } ?: return null
        return user.content
    }

    // ------------------------------------------------------------------ approvals

    /**
     * YOLO: remembers the switch, tells the bridge to start Kiro CLI with `--trust-all-tools` (a running Kiro stops
     * and starts again with it) and allows anything that was already waiting.
     */
    fun setAllowAll(on: Boolean) {
        prefs.setAllowAll(on)
        backendScope.launch {
            client.setTrustAll(on).onFailure { Log.w(TAG, "trust-all sync failed: ${it.message}") }
            if (on) withContext(worker) { approveAllPendingForYolo() }
        }
    }

    /** YOLO: allows a waiting permission request at once instead of showing an approval card. */
    private suspend fun autoApproveYolo(p: KiroPending) {
        if (!prefs.allowAll.value) return
        pendingAll.remove(p.key)
        emitNow()
        client.reply(p.key, permissionReply(p, "allow_always"))
            .onFailure { Log.w(TAG, "YOLO auto-approve failed: ${it.message}") }
    }

    private suspend fun approveAllPendingForYolo() {
        if (!prefs.allowAll.value) return
        for (p in pendingAll.values.toList()) autoApproveYolo(p)
    }

    /** Allows the action Kiro asks for (once). */
    fun approve(key: String) {
        backendScope.launch(worker) {
            val p = pendingAll[key] ?: return@launch
            answer(p, permissionReply(p, "allow_once"))
        }
    }

    /** Allows the action and every later use of the same tool in that chat. */
    fun allowAlways(key: String) {
        backendScope.launch(worker) {
            val p = pendingAll[key] ?: return@launch
            answer(p, permissionReply(p, "allow_always"))
        }
    }

    /** Declines it; [feedback] (optional) becomes the chat's next message. */
    fun deny(key: String, feedback: String? = null) {
        backendScope.launch(worker) {
            val p = pendingAll[key] ?: return@launch
            if (!answer(p, permissionReply(p, "reject"))) return@launch
            val note = feedback?.trim().orEmpty()
            if (note.isBlank()) return@launch
            val sid = p.sessionId.takeIf { it.isNotBlank() }
            if (sid != null) {
                queues.getOrPut(sid) { mutableListOf() }.add(Queued("q_" + UUID.randomUUID(), note, emptyList()))
                if (sid == attachedId) {
                    publishQueue()
                    if (!transcript.isTurnActive && sid !in running) backendScope.launch(worker) { drainQueue(sid) }
                }
            } else {
                withContext(Dispatchers.Main) { sendMessage(note) }
            }
        }
    }

    private suspend fun answer(p: KiroPending, result: JsonElement): Boolean {
        pendingAll.remove(p.key)
        emitNow()
        val r = client.reply(p.key, result)
        r.onFailure { _toasts.tryEmit(L.agent.kiroChatBackend.couldNotAnswerMessage(it.message)) }
        return r.isSuccess
    }

    private fun cancelledReply(): JsonElement = buildJsonObject {
        put("outcome", buildJsonObject { put("outcome", "cancelled") })
    }

    /** Kiro's `session/request_permission` answer: the option of the asked [kind], or cancelled when there is none. */
    private fun permissionReply(p: KiroPending, kind: String): JsonElement {
        val options = p.paramsObj.a("options").orEmpty().mapNotNull { it.obj() }
        fun pick(kinds: List<String>): String? {
            for (k in kinds) {
                val id = options.firstOrNull { it.str("kind") == k }?.str("optionId")
                if (!id.isNullOrBlank()) return id
            }
            return null
        }
        val optionId = when (kind) {
            "allow_always" -> pick(listOf("allow_always", "allow_once", "allow"))
            "allow_once" -> pick(listOf("allow_once", "allow"))
            else -> pick(listOf("reject_once", "reject_always", "reject"))
        } ?: return cancelledReply()
        return buildJsonObject {
            put("outcome", buildJsonObject {
                put("outcome", "selected")
                put("optionId", optionId)
            })
        }
    }

    fun approveTool(toolCall: ToolCall) = pendingForTool(toolCall.id) { approve(it) }

    fun rejectTool(toolCall: ToolCall, reason: String?) = pendingForTool(toolCall.id) { deny(it, reason) }

    private fun pendingForTool(toolCallId: String, action: (String) -> Unit) {
        backendScope.launch(worker) {
            pendingAll.values.firstOrNull { p ->
                p.callId?.let { KiroTranscript.safeId(it) == toolCallId } == true || toolCallId == approvalToolId(p.key)
            }?.let { action(it.key) }
        }
    }

    /** Kiro asks no multiple-choice questions through ACP. */
    fun submitChoices(@Suppress("UNUSED_PARAMETER") toolCall: ToolCall, @Suppress("UNUSED_PARAMETER") responses: List<AskQuestionResponseItemDto>) {}

    fun cancelChoices(@Suppress("UNUSED_PARAMETER") toolCall: ToolCall) {}

    // ------------------------------------------------------------------ queue

    private fun publishQueue() {
        val id = attachedId
        _queuedMessages.value = if (id == null) emptyList() else queues[id].orEmpty().map { q ->
            QueuedMessage(id = q.id, text = q.text, attachmentCount = q.attachments.size)
        }
    }

    /** "Send now": Kiro can't take a second prompt mid-turn, so the running turn stops and this message goes first. */
    fun sendQueuedNow(id: String) {
        backendScope.launch(worker) {
            val sid = attachedId ?: return@launch
            val list = queues[sid] ?: return@launch
            val q = list.firstOrNull { it.id == id } ?: return@launch
            list.remove(q)
            list.add(0, q)
            publishQueue()
            if (!transcript.isTurnActive && sid !in running) {
                drainQueue(sid)
            } else {
                client.rpc("session/cancel", buildJsonObject { put("sessionId", sid) })
            }
        }
    }

    fun deleteQueued(id: String) {
        backendScope.launch(worker) {
            val sid = attachedId ?: return@launch
            queues[sid]?.removeAll { it.id == id }
            if (queues[sid].isNullOrEmpty()) queues.remove(sid)
            publishQueue()
        }
    }

    /** Chat [sid] went idle: the next queued message goes out (on [worker]). */
    private suspend fun drainQueue(sid: String) {
        if (sid != attachedId) return
        if (transcript.isTurnActive || sid in running) return
        val q = queues[sid]?.firstOrNull() ?: return
        queues[sid]?.removeAt(0)
        if (queues[sid].isNullOrEmpty()) queues.remove(sid)
        publishQueue()
        val conv = store.currentConversation.value?.takeIf { it.id == sid && it.agent == AgentKind.KIRO }
            ?: _conversations.value.find { it.id == sid && it.agent == AgentKind.KIRO } ?: return
        if (attachedId != sid || transcript.isTurnActive) return
        send(conv, q.text, q.attachments, null)
    }

    // ------------------------------------------------------------------ events

    private suspend fun handleFrame(f: JsonObject) {
        when (f.str("type")) {
            "bridge_state" -> {
                val event = f.str("event").orEmpty()
                val st = f.o("state")
                val pendingList = st.a("pending").orEmpty().mapNotNull { it.obj() }
                pendingAll.clear()
                for (r in pendingList) {
                    val key = r.str("key") ?: continue
                    val params = r.o("params") ?: JsonObject(emptyMap())
                    pendingAll[key] = KiroPending(
                        key = key, method = r.str("method").orEmpty(), params = params,
                        session_id = r.str("session_id") ?: (params.str("sessionId") ?: ""),
                        seq = r.long("seq") ?: 0L, received = r.str("received").orEmpty()
                    )
                }
                if (prefs.allowAll.value && pendingAll.isNotEmpty()) {
                    for (p in pendingAll.values.toList()) autoApproveYolo(p)
                }
                val gen = st.long("generation")
                if (gen != null && gen != processGen) {
                    processGen = gen
                    loadedSessions.clear()
                }
                val nowRunning = st.bool("running") == true && event != "exited"
                if (!nowRunning) loadedSessions.clear()
                if (nowRunning) serverStarting = false
                val next = st.long("next_seq") ?: 0L
                val bufStart = st.long("buffer_start") ?: 0L
                when (event) {
                    "attached" -> {
                        val missed = connectedSince < bufStart || next < connectedSince
                        lastSeq = next - 1
                        if (missed) {
                            skipUntilSeq = next - 1
                            resync()
                        }
                        if (_state.value != KiroState.READY) backendScope.launch { refreshStatus() }
                    }
                    "exited" -> {
                        running.clear()
                        activePrompts.clear()
                        stoppedLocally.clear()
                        transcript.settleAll()
                        serverStarting = false
                        f.str("error")?.takeIf { it.isNotBlank() }?.let {
                            _toasts.tryEmit(L.agent.kiroChatBackend.kiroStopped(it.take(160)))
                        }
                        backendScope.launch { refreshStatus() }
                    }
                    "spawned" -> {
                        serverStarting = false
                        backendScope.launch { refreshStatus() }
                    }
                    "installed", "login" -> backendScope.launch { refreshStatus() }
                }
                publishConversations()
                emitNow()
            }
            "bridge_line" -> {
                val seq = f.long("seq") ?: 0L
                if (seq > lastSeq) lastSeq = seq
                if (seq <= skipUntilSeq) return
                skipUntilSeq = -1L
                val d = f.o("data") ?: return
                val method = d.str("method") ?: return
                val params = d.o("params") ?: JsonObject(emptyMap())
                val key = f.str("key")
                if (d.containsKey("id") && key != null) {
                    val p = KiroPending(
                        key = key, method = method, params = params,
                        session_id = params.str("sessionId").orEmpty(),
                        seq = seq, received = ""
                    )
                    pendingAll[key] = p
                    if (prefs.allowAll.value) autoApproveYolo(p) else emitNow()
                } else {
                    handleNotification(method, params)
                }
            }
        }
    }

    private suspend fun handleNotification(method: String, p: JsonObject) {
        when (method) {
            "session/update", "_kiro.dev/session/update" -> {
                val sid = p.str("sessionId") ?: return
                val update = p.o("update") ?: return
                val cap = captureTranscript
                if (cap != null && sid == captureId) {
                    captureLastAt = System.currentTimeMillis()
                    cap.applyUpdate(update, replay = true)
                    return
                }
                if (sid != attachedId || loadingHistory) return
                val replay = update.o("_meta").o("kiro").bool("replay") == true
                val changed = transcript.applyUpdate(update, replay)
                if (changed) {
                    if (serverStarting && !replay) serverStarting = false
                    emitSoon()
                }
            }
            "_kiro.dev/metadata" -> {
                val sid = p.str("sessionId") ?: return
                if (sid == attachedId) {
                    val percent = p.dbl("contextUsagePercentage")
                    _contextUsage.value = percent?.coerceIn(0.0, 100.0)?.toInt()
                }
            }
        }
    }

    /** Everything that may have been missed while the event stream was down (on [worker]). */
    private fun resync() {
        scheduleRefresh()
        startReloadAttached()
    }

    /** Reads the open chat's transcript again (`session/load`), e.g. after the event stream missed updates. */
    private fun startReloadAttached() {
        val id = attachedId ?: return
        if (id.startsWith(NEW_PREFIX) || wantedId != id) return
        if (loadingHistory || captureId != null) return
        if (transcript.isTurnActive || id in running) return
        loadingHistory = true
        backendScope.launch(worker) {
            var loaded: KiroTranscript? = null
            try {
                loaded = captureSession(id, applyToUi = true)
            } finally {
                if (attachedId == id) {
                    if (loaded != null && wantedId == id && transcript.sessionId == id && !transcript.isTurnActive) {
                        transcript = loaded
                        loadedSessions.add(id)
                        known.add(id)
                    }
                    loadingHistory = false
                }
            }
            if (attachedId == id && wantedId == id) emitNow()
        }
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
        if (wantedId != id) return
        if (loadingHistory) return
        transcript.startLine = if (serverStarting && transcript.isTurnActive) L.agent.kiroTranscript.startingKiro else null
        val mine = pendingAll.values.filter { it.sessionId == id || it.sessionId.isBlank() }
        val awaiting = mine.mapNotNull { it.callId }.toSet()
        _messages.value = ai.antigem.ui.chat.ChatPerf.emit { transcript.toChatMessages(id, awaiting) }
        _pendingApprovals.value = mine
        _isStreaming.value = transcript.isTurnActive || id in running
        publishQueue()
    }

    // ------------------------------------------------------------------ helpers

    private fun defaultWorkspaceUri(): String {
        val path = ai.antigem.data.daemon.IdeDaemonManager.activeProject.value?.path.orEmpty()
        return if (path.isBlank()) "" else if (path.startsWith("file://")) path else "file://$path"
    }

    private fun workspacePath(conv: Conversation): String? =
        conv.workspaceUri.removePrefix("file://").takeIf { it.startsWith("/") }

    private fun defaultWorkspacePath(): String {
        val project = ai.antigem.data.daemon.IdeDaemonManager.activeProject.value?.path.orEmpty().removePrefix("file://")
        if (project.startsWith("/")) return project
        return application.filesDir.absolutePath
    }

    private fun workspacePathFor(sessionId: String): String {
        val uri = lastServerCache.find { it.id == sessionId }?.workspaceUri
            ?: localConversations[sessionId]?.workspaceUri
            ?: store.currentConversation.value?.takeIf { it.id == sessionId }?.workspaceUri
        val path = uri?.removePrefix("file://")
        if (!path.isNullOrBlank() && path.startsWith("/")) return path
        return defaultWorkspacePath()
    }

    private fun applyTitle(id: String, title: String, force: Boolean = false) {
        if (!force && id in customTitles) return
        val clean = ai.antigem.data.remote.PromptExpansion.cleanTitle(title).trim().take(80).ifBlank { return }
        lastServerCache = lastServerCache.map { if (it.id == id) it.copy(title = clean) else it }
        localConversations[id]?.let { localConversations[id] = it.copy(title = clean) }
        publishConversations()
        store.currentConversation.value?.takeIf { it.id == id }?.let { store.currentConversation.value = it.copy(title = clean) }
    }

    companion object {
        private const val TAG = "KiroBackend"
        const val NEW_PREFIX = "kiro-new-"
        private const val LOAD_TIMEOUT_MS = 180_000L
        private const val PROMPT_TIMEOUT_MS = 3_600_000L

        /** How long the replay of `session/load` may stay quiet (or take at most) after the load answered. */
        private const val REPLAY_MIN_MS = 250L
        private const val REPLAY_QUIET_MS = 300L
        private const val REPLAY_MAX_MS = 5_000L
        private val IMAGE_TYPES = setOf("image/png", "image/jpeg", "image/webp", "image/gif")

        /** The approval card's id when Kiro named no tool call. */
        fun approvalToolId(key: String) = "kiroa_" + KiroTranscript.safeId(key)

        /** Kiro's model list as of CLI 3.13, shown until a session reports the live list. */
        private fun fallbackModels(): List<AiModel> {
            val ids = listOf(
                "auto" to L.agent.kiroChatBackend.modelAuto,
                "claude-sonnet-4.5" to "Claude Sonnet 4.5",
                "claude-haiku-4.5" to "Claude Haiku 4.5",
                "deepseek-3.2" to "DeepSeek 3.2",
                "minimax-m2.5" to "MiniMax M2.5",
                "minimax-m2.1" to "MiniMax M2.1",
                "glm-5" to "GLM-5",
                "qwen3-coder-next" to "Qwen3 Coder Next"
            )
            return ids.map { (id, name) ->
                AiModel(
                    id = id, displayName = name, family = ModelFamily.OTHER, supportsThinking = false,
                    description = if (id == "auto") L.agent.kiroChatBackend.modelAutoDescription else "",
                    key = id, baseName = "Kiro"
                )
            }
        }

        /** Kiro's commands and the app's in the "/" menu of a Kiro chat. */
        val BUILTIN_COMMANDS get() = listOf(
            ai.antigem.data.remote.SlashCommandItem("model", "/model", L.agent.kiroChatBackend.pickTheModel, "app"),
            ai.antigem.data.remote.SlashCommandItem("settings", "/settings", L.agent.kiroChatBackend.settingsAndAccount, "app"),
            ai.antigem.data.remote.SlashCommandItem("new", "/new", L.agent.kiroChatBackend.startANewKiroChat, "app")
        )
    }
}
