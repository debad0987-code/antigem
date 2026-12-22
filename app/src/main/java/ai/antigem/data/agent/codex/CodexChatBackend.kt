package ai.antigem.data.agent.codex

import ai.antigem.data.agent.queue.QueueDelivery
import ai.antigem.data.agent.queue.QueueDeliveryResult
import ai.antigem.data.agent.queue.PendingMessage
import ai.antigem.data.agent.queue.QueueTurn
import ai.antigem.data.agent.AgentChatBackend
import ai.antigem.data.agent.RunningCommand
import ai.antigem.data.agent.CommandState
import ai.antigem.data.agent.RunningCommandKillScope
import ai.antigem.data.agent.canStop
import ai.antigem.data.agent.AttachedFileBlocks
import ai.antigem.data.agent.ChatSessionStore
import ai.antigem.data.agent.PromptText
import ai.antigem.data.agent.claude.isBridgeUnreachable
import ai.antigem.data.agent.opencode.a
import ai.antigem.data.agent.opencode.bool
import ai.antigem.data.agent.opencode.dbl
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
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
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
import kotlinx.coroutines.flow.update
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
import java.util.UUID
import ai.antigem.i18n.L

/** Whether Codex can be used, as the chat screen and the settings show it. */
enum class CodexState(private val labelText: () -> String) {
    CHECKING({ L.agent.codexChatBackend.checking }),
    READY({ L.agent.codexChatBackend.ready }),
    SIGNED_OUT({ L.agent.codexChatBackend.notSignedIn }),
    NOT_INSTALLED({ L.agent.codexChatBackend.notInstalled }),
    DISABLED({ L.agent.codexChatBackend.turnedOffOnTheServer }),
    OUTDATED({ L.agent.codexChatBackend.serverUpdateNeeded }),
    OFFLINE({ L.agent.codexChatBackend.serverOffline }),
    ERROR({ L.agent.codexChatBackend.error });
    val label: String get() = labelText()

    /** Sending a message cannot work in this state. */
    val isBlocking get() = this == NOT_INSTALLED || this == DISABLED || this == OUTDATED || this == OFFLINE || this == SIGNED_OUT

    internal fun withCustomModels(hasCustomModels: Boolean): CodexState =
        if (this == SIGNED_OUT && hasCustomModels) READY else this

    /** A saved API route can replace sign-in, but cannot fix an unavailable CLI or server. */
    internal fun isReadyViaApi(account: CodexAccount?, hasCustomModels: Boolean): Boolean =
        withCustomModels(hasCustomModels) == READY && (account?.isApiKey ?: hasCustomModels)
}

/** The signed-in account (`account/read`). */
data class CodexAccount(val type: String, val email: String?, val plan: String?) {
    val isApiKey: Boolean get() = type == "apiKey"
}

/** One usage-limit window (`account/rateLimits/read`): share used, its length and when it resets (epoch seconds). */
data class CodexLimitWindow(val usedPercent: Double, val windowMinutes: Long?, val resetsAt: Long?)

data class CodexRateLimits(val primary: CodexLimitWindow?, val secondary: CodexLimitWindow?, val plan: String?)

/** A sign-in in progress: open [url] (and type [code], for a device code sign-in). */
data class CodexLogin(val loginId: String, val url: String, val code: String?)

/** A request Codex is waiting on: an approval or a question (answered through the bridge by [key]). */
data class CodexPending(
    val key: String,
    val method: String,
    val params: JsonObject,
    val threadId: String?,
    val turnId: String?,
    val itemId: String?
) {
    val isQuestion get() = method == "item/tool/requestUserInput"
}

/** Platform-owned callbacks so [CodexChatBackend] stays free of Android singletons and Context. */
interface CodexBackendHost : CodexTranscriptHost {
    val supportsAsyncQuestions: Boolean get() = false
    /** A journal-backed host must retain the entire delivery if any file cannot be sent. */
    val durableComposer: Boolean get() = false
    fun logWarn(tag: String, message: String) {}
    fun isBridgeStartingUp(): Boolean = false
    fun markBridgeReached() {}
    fun defaultWorkspacePath(): String? = null
    fun base64Of(attachment: ChatAttachment): String? = attachment.base64?.takeIf { it.isNotBlank() }
    fun onThreadAdopted(oldId: String, newId: String, isProviderMove: Boolean) {}
    fun beforeTurnInBackground(threadId: String, workspaceUri: String, clientId: String, text: String) {}
    suspend fun beforePromptCheckpoint(threadId: String, workspaceUri: String, clientId: String, text: String, immediate: Boolean): (suspend (turnId: String) -> Unit)? = null
    fun teamThreadSetup(threadId: String): CodexChatBackend.TeamThreadSetup? = null
    fun isLocalAppMcpEndpoint(url: String?): Boolean = false
    fun isMcpDeviceIdHeader(name: String): Boolean = false
    val perfEnabled: Boolean get() = false
    fun perfMark(stage: String, detail: String = "", id: String? = null) {}
    fun perfEmitted(ns: Long, count: Int) {}

    object Default : CodexBackendHost
}

/**
 * Codex chat backend. The bridge runs one `codex app-server` for every Codex chat (thread); this class lists threads
 * and reads their turns through it, follows its event stream (one WebSocket for all chats, replayed after a
 * reconnect), and starts turns, stops them, and answers approvals and questions. [CodexTranscript] turns the open
 * chat into the shared chat UI's messages.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CodexChatBackend(
    private val backendScope: CoroutineScope,
    private val store: ChatSessionStore,
    val prefs: CodexSettings,
    val client: CodexBridgeClient,
    private val host: CodexBackendHost = CodexBackendHost.Default,
    /** Model and effort picked in this backend become the defaults for new chats (false for Jarvis' own chats). */
    private val rememberChoices: Boolean = true,
    /** Codex's questions are answered empty at once (a chat nobody looks at: Jarvis asks through jarvis_ask instead). */
    private val skipQuestions: Boolean = false,
    /** Big tool outputs of a loaded history come as previews, read whole when their card is opened (the chat screen's chats only). */
    private val toolPreviews: Boolean = false,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main,
    private val worker: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1)
) : AgentChatBackend {

    override val kind = AgentKind.CODEX
    private val commands = MutableStateFlow<List<RunningCommand>>(emptyList())
    override val runningCommands = commands.asStateFlow()
    private var commandsConnected = false

    override suspend fun killRunningCommand(command: RunningCommand): Boolean = withContext(worker) {
        val id = command.conversationId
        val turn = command.turnId ?: return@withContext false
        if (!commandsConnected || !isSelected(id) || attachedId != id || transcript.activeTurnId != turn ||
            !canStop(command, RunningCommandKillScope.TURN) || pendingAll.values.any { it.threadId == id } ||
            command !in transcript.runningCommands(emptySet())) return@withContext false
        client.rpc("turn/interrupt", buildJsonObject {
            put("threadId", id)
            put("turnId", turn)
        }).isSuccess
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
    // Queue interrupts are unavailable during approvals. Stop still targets the exact active turn.
    internal val activeTurn = MutableStateFlow<QueueTurn?>(null)
    internal val pendingQuestion = MutableStateFlow<CodexPending?>(null)
    private val _asyncQuestion = MutableStateFlow<CodexTranscript.AsyncQuestion?>(null)
    val asyncQuestion: StateFlow<CodexTranscript.AsyncQuestion?> = _asyncQuestion.asStateFlow()
    private val dismissedAsyncItems = linkedSetOf<String>()
    private val answeringAsync = mutableSetOf<String>()
    private val _queueTurn = MutableStateFlow<QueueTurn?>(null)
    override val queueTurn: StateFlow<QueueTurn?> = _queueTurn.asStateFlow()
    private val _isLoadingConversation = MutableStateFlow(false)
    override val isLoadingConversation: StateFlow<Boolean> = _isLoadingConversation.asStateFlow()

    /** A turn of the chat on screen is running (also while it waits for an approval). */
    val isCurrentChatActivelyRunning: StateFlow<Boolean> = _isStreaming.asStateFlow()

    private val _state = MutableStateFlow(CodexState.CHECKING)
    val state: StateFlow<CodexState> = _state.asStateFlow()

    /**
     * A Teams member's thread setup (set before its first message): [instructions] become the thread's developer
     * instructions; [config] (its own `mcp_servers.team` with approval mode "approve") is given on thread/start and again
     * by a thread/resume before every turn, because Codex keeps config overrides only while the thread is loaded.
     */
    data class TeamThreadSetup(val instructions: String, val config: JsonObject)

    @Volatile
    var teamSetup: TeamThreadSetup? = null
    /** True when the caller explicitly picked a model/effort on the open chat (prevents async reload from overwriting it). */
    @Volatile
    private var controlsOverridden = false

    // ---- custom providers (OpenAI Responses-compatible APIs; their models are "@provider/model")
    private val _providers = MutableStateFlow<List<CodexProvider>>(emptyList())
    val providers: StateFlow<List<CodexProvider>> = _providers.asStateFlow()
    private val _providersLoaded = MutableStateFlow(false)
    internal val providersLoaded: StateFlow<Boolean> = _providersLoaded.asStateFlow()
    private val _pendingProviderSwitch = MutableStateFlow<CodexProviderSwitch?>(null)
    /** A model of another provider was picked in a chat that already ran: the user is asked first. */
    val pendingProviderSwitch: StateFlow<CodexProviderSwitch?> = _pendingProviderSwitch.asStateFlow()

    /**
     * [state] as a chat sees it: when custom providers have models, a chat can use one while signed out of ChatGPT.
     */
    val chatState: StateFlow<CodexState> = combine(_state, _providers) { st, ps ->
        st.withCustomModels(ps.any { it.models.isNotEmpty() })
    }.stateIn(backendScope, SharingStarted.Eagerly, CodexState.CHECKING)
    private val _status = MutableStateFlow<CodexStatus?>(null)
    /** The bridge's last status answer (version, binary, error). */
    val status: StateFlow<CodexStatus?> = _status.asStateFlow()
    private val _account = MutableStateFlow<CodexAccount?>(null)
    val account: StateFlow<CodexAccount?> = _account.asStateFlow()
    private val _rateLimits = MutableStateFlow<CodexRateLimits?>(null)
    val rateLimits: StateFlow<CodexRateLimits?> = _rateLimits.asStateFlow()
    private val _login = MutableStateFlow<CodexLogin?>(null)
    /** The sign-in in progress, if any. */
    val login: StateFlow<CodexLogin?> = _login.asStateFlow()

    private val _availableModels = MutableStateFlow<List<AiModel>>(emptyList())
    val availableModels: StateFlow<List<AiModel>> = _availableModels.asStateFlow()
    private val _modelsError = MutableStateFlow<String?>(null)
    val modelsError: StateFlow<String?> = _modelsError.asStateFlow()
    private val _isRefreshingModels = MutableStateFlow(false)
    val isRefreshingModels: StateFlow<Boolean> = _isRefreshingModels.asStateFlow()
    private val _selectedModelId = MutableStateFlow(prefs.model.value)
    val selectedModelId: StateFlow<String> = _selectedModelId.asStateFlow()
    private val _efforts = MutableStateFlow<List<String>>(emptyList())
    /** Reasoning efforts the selected model supports. */
    val efforts: StateFlow<List<String>> = _efforts.asStateFlow()
    private val _effort = MutableStateFlow(prefs.effort.value)
    /** Reasoning effort of the chat on screen. */
    val effort: StateFlow<String> = _effort.asStateFlow()
    val permissionMode: StateFlow<String> = prefs.permissionMode

    private val _pendingApprovals = MutableStateFlow<List<CodexPending>>(emptyList())
    /** Approvals the chat on screen waits on (questions are shown in the chat instead). */
    val pendingApprovals: StateFlow<List<CodexPending>> = _pendingApprovals.asStateFlow()
    private val _queuedMessages = MutableStateFlow<List<QueuedMessage>>(emptyList())
    /** Messages queued in Codex for the chat on screen (they run after the current turn). */
    val queuedMessages: StateFlow<List<QueuedMessage>> = _queuedMessages.asStateFlow()

    private val _planMode = MutableStateFlow(false)
    /** Plan mode: Codex explores and proposes a plan (it may ask questions) instead of changing anything. */
    val planMode: StateFlow<Boolean> = _planMode.asStateFlow()
    private val _lastPlan = MutableStateFlow<String?>(null)
    /** The plan of the chat's newest finished turn (plan mode), offered for implementing. */
    val lastPlan: StateFlow<String?> = _lastPlan.asStateFlow()

    private val _slashCommands = MutableStateFlow(BUILTIN_COMMANDS)
    /** Codex's commands and the skills it has, for the "/" menu of a Codex chat. */
    val slashCommands: StateFlow<List<ai.antigem.data.remote.SlashCommandItem>> = _slashCommands.asStateFlow()
    // skill name → SKILL.md path (a "/name" message is sent as that skill)
    @Volatile private var skillPaths: Map<String, String> = emptyMap()

    private val _notice = MutableStateFlow<String?>(null)
    /** Retry / reroute notice of the chat on screen. */
    val notice: StateFlow<String?> = _notice.asStateFlow()

    private val _cliJob = MutableStateFlow<CodexCliJob?>(null)
    /** The last install / update of Codex started from the app. */
    val cliJob: StateFlow<CodexCliJob?> = _cliJob.asStateFlow()

    private val _toasts = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toasts: SharedFlow<String> = _toasts

    /** Called after each finished turn of the chat on screen. */
    var onTurnFinished: () -> Unit = {}

    // ---- below: only touched on [worker]
    private var transcript = CodexTranscript(host = host)
    /**
     * Live copies of chats that are not on screen but in the middle of a reply (left while it ran, or a reply that
     * started after leaving): Codex saves the answer only when it is finished, so coming back merges this in.
     */
    private val shadows = HashMap<String, CodexTranscript>()
    /** Chats this backend sent a message to (their replies get a live copy when they run while not on screen). */
    private val sentTo = HashSet<String>()
    /** Non-zero while the currently attached chat's history is loading: nothing half loaded goes on screen meanwhile. */
    private var loadingHistorySeq = 0L
    private var loadSeq = 0L
    private val loadingHistory: Boolean get() = loadingHistorySeq != 0L
    private var attachedId: String? = null
    /** Chats whose last full load stopped at its page limit: their older turns are not in the chat (the prompt list says so). */
    private val olderNotLoaded: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** Whether the chat [id] has older turns than the ones loaded (read by the prompt list when it opens). */
    override fun hasOlderHistory(id: String): Boolean = id in olderNotLoaded

    /** Target bytes for a chat's newest turns (absent: [PAGE_BYTES]); [loadOlder] raises it. */
    private val bytesWanted = java.util.concurrent.ConcurrentHashMap<String, Int>()
    /**
     * Bytes received by the last full load: [loadOlder] wants more than that. A target grown by a
     * fixed step from the start never got past a newest turn bigger than it (the first request alone passed the target
     * every time, so no older page was ever asked for).
     */
    private val bytesLoaded = java.util.concurrent.ConcurrentHashMap<String, Int>()
    @Volatile private var loadingOlder = false

    override fun trimToNewest() {
        val id = wantedId ?: return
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

    /** Cards whose full item is being read (each once at a time). */
    private val detailsLoading: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    override fun requestToolDetail(toolCall: ToolCall) {
        if (!toolPreviews || !toolCall.detailPending) return
        val id = wantedId ?: return
        if (!detailsLoading.add(toolCall.id)) return
        backendScope.launch(worker) {
            try {
                if (attachedId != id) return@launch
                val (turnId, itemId) = transcript.itemOf(toolCall.id) ?: return@launch
                // the turn's items in full (Codex's own call; no preview), up to the one opened
                var cursor: String? = null
                var pages = 0
                do {
                    val page = client.rpc("thread/items/list", buildJsonObject {
                        put("threadId", id); put("turnId", turnId); put("limit", 50)
                        cursor?.let { put("cursor", it) }
                    }).getOrNull()?.obj() ?: return@launch
                    val full = page.a("data").orEmpty().mapNotNull { it.obj()?.o("item") }.firstOrNull { it.str("id") == itemId }
                    if (full != null) {
                        if (attachedId == id && transcript.applyFullItem(turnId, full)) emitNow()
                        return@launch
                    }
                    cursor = page.str("nextCursor")
                } while (cursor != null && ++pages < 20)
            } finally {
                detailsLoading.remove(toolCall.id)
            }
        }
    }

    override fun loadOlder() {
        val id = wantedId ?: return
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
    /**
     * The chat the screen asked for last, set at once on the caller's thread. The worker catches up later: a slower load
     * of a chat opened before must not show its result (or end the loading state) for the chat opened after it.
     */
    private val wantedChat = MutableStateFlow<String?>(null)
    private var wantedId: String?
        get() = wantedChat.value
        set(value) { wantedChat.value = value }
    @Volatile private var adoptedDraft: Pair<String, String>? = null

    /** The two IDs of the same chat during its first send. */
    internal fun otherIdForDraft(chatId: String): String? {
        val (draftId, threadId) = adoptedDraft ?: return null
        return when (chatId) {
            draftId -> threadId
            threadId -> draftId
            else -> null
        }
    }
    /** Threads that exist in Codex (a new chat exists only in the app until its first message). */
    private val created = HashSet<String>()
    private val running = HashSet<String>()
    private val localConversations = LinkedHashMap<String, Conversation>()
    private val pendingAll = LinkedHashMap<String, CodexPending>()
    private var lastServerList: List<Conversation> = emptyList()
    private val eventsCursor = BridgeEventCursor()
    private var turnStartedAt = 0L
    private var loopJob: Job? = null
    private var eventsJob: Job? = null
    private var emitJob: Job? = null
    private var refreshJob: Job? = null
    // reasoning efforts per model id, and each model's default
    @Volatile private var modelEfforts: Map<String, List<String>> = emptyMap()
    @Volatile private var modelDefaultEffort: Map<String, String> = emptyMap()
    // Codex's own models (model/list); [publishModels] adds the custom providers' after them
    @Volatile private var officialModels: List<AiModel> = emptyList()
    @Volatile private var officialEfforts: Map<String, List<String>> = emptyMap()
    @Volatile private var officialDefaultEffort: Map<String, String> = emptyMap()
    @Volatile private var officialError: String? = null
    // model/list answered once: before that the picked model is not judged (only the providers' models are known)
    @Volatile private var officialLoaded = false

    // ------------------------------------------------------------------ lifecycle

    /** Codex is enabled: check the server, load account, models and chats, follow the event stream. */
    fun start() {
        if (loopJob?.isActive == true) return
        loopJob = backendScope.launch {
            refreshStatus()
            refreshProviders()
            if (_state.value == CodexState.READY || _state.value == CodexState.SIGNED_OUT) refreshModels()
            if (_state.value == CodexState.READY) refreshSkills()
            while (isActive) {
                refreshThreads()
                delay(if (_state.value == CodexState.READY) 60_000 else 15_000)
                if (_state.value != CodexState.READY) refreshStatus()
            }
        }
        eventsJob = backendScope.launch(worker) {
            var backoff = 1_000L
            while (isActive) {
                var off = false
                client.events(eventsCursor.since).collect { ev ->
                    when (ev) {
                        is CodexSocketEvent.Opened -> backoff = 1_000L
                        is CodexSocketEvent.Frame -> handleFrame(ev.frame)
                        is CodexSocketEvent.Closed -> {
                            commandsConnected = false
                            commands.value = commands.value.map { it.copy(state = CommandState.UNCONFIRMED) }
                            if (ev.disabled) { _state.value = CodexState.DISABLED; off = true }
                            if (ev.outdated) { _state.value = CodexState.OUTDATED; off = true }
                            if (!off && _state.value == CodexState.READY) {
                                // the stream dropped (bridge stopped?): READY is never re-checked otherwise, so the dot stayed green
                                backendScope.launch(worker) { if (_state.value == CodexState.READY) refreshStatus() }
                            }
                        }
                    }
                }
                delay(if (off) 60_000 else backoff)
                backoff = (backoff * 2).coerceAtMost(15_000L)
            }
        }
    }

    /** Codex was turned off: stop everything and forget its chats. */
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
        activeTurn.value = null
        pendingQuestion.value = null
        _asyncQuestion.value = null
        _pendingApprovals.value = emptyList()
        _queuedMessages.value = emptyList()
        _notice.value = null
        backendScope.launch(worker) {
            switchTo(null)
            _messages.value = emptyList()
        }
    }

    override fun retryConnections() {
        backendScope.launch {
            refreshStatus(showProgress = true)
            refreshProviders()
            refreshModels()
            refreshThreads()
        }
    }

    override fun onAppForegrounded() {
        backendScope.launch {
            if (_state.value != CodexState.READY) refreshStatus()
            refreshThreads()
            backendScope.launch(worker) { attachedId?.takeIf { it in created }?.let { reload(it, latestOnly = true) } }
        }
    }

    /**
     * Asks the bridge whether Codex is there and signed in. An unreachable bridge right after the app starts keeps
     * "Checking…" and is asked again every 2 s (the local server is still coming up).
     */
    suspend fun refreshStatus(showProgress: Boolean = false) {
        if (showProgress && _state.value != CodexState.READY) _state.value = CodexState.CHECKING
        var result = client.status()
        while (result.exceptionOrNull()?.isBridgeUnreachable() == true &&
            host.isBridgeStartingUp()
        ) {
            if (_state.value != CodexState.READY) _state.value = CodexState.CHECKING
            delay(2_000)
            result = client.status()
        }
        if (result.isSuccess) host.markBridgeReached()
        result
            .onSuccess { st ->
                _status.value = st
                if (!st.installed) {
                    _account.value = null
                    _rateLimits.value = null
                    _login.value = null
                    _state.value = CodexState.NOT_INSTALLED
                    return
                }
                refreshAccount()
            }
            .onFailure { e ->
                _state.value = when {
                    e is CodexUnavailableException && e.disabled -> CodexState.DISABLED
                    e is CodexUnavailableException && e.outdated -> CodexState.OUTDATED
                    e is java.io.IOException -> CodexState.OFFLINE
                    else -> CodexState.ERROR
                }
                _status.value = CodexStatus(error = e.message)
            }
    }

    /** Reads the account (starts Codex on the server if needed); READY or SIGNED_OUT. */
    suspend fun refreshAccount() {
        client.rpc("account/read", buildJsonObject { put("refreshToken", false) })
            .onSuccess { res ->
                val o = res.obj()
                val acc = o.o("account")
                _account.value = acc?.let { CodexAccount(it.str("type").orEmpty(), it.str("email"), it.str("planType")) }
                val needsAuth = o?.get("requiresOpenaiAuth")?.toString() == "true"
                _state.value = if (acc == null && needsAuth) CodexState.SIGNED_OUT else CodexState.READY
                if (acc != null) refreshRateLimits()
            }
            .onFailure { e ->
                // Codex did not start (or answer): the status shows why
                _state.value = CodexState.ERROR
                _status.value = (_status.value ?: CodexStatus()).copy(error = e.message)
            }
    }

    private var limitsJob: Job? = null

    /** Reads the usage limits again shortly (a burst of finished turns asks once). */
    private fun refreshRateLimitsSoon() {
        if (limitsJob?.isActive == true) return
        limitsJob = backendScope.launch {
            delay(1_500)
            refreshRateLimits()
        }
    }

    suspend fun refreshRateLimits() {
        client.rpc("account/rateLimits/read").onSuccess { res -> _rateLimits.value = limitsOf(res.obj().o("rateLimits")) }
    }

    private fun limitsOf(o: JsonObject?): CodexRateLimits? {
        if (o == null) return null
        fun window(w: JsonObject?) = w?.let { CodexLimitWindow(it.dbl("usedPercent") ?: 0.0, it.long("windowDurationMins"), it.long("resetsAt")) }
        return CodexRateLimits(window(o.o("primary")), window(o.o("secondary")), o.str("planType"))
    }

    suspend fun uninstallInfo(): Result<ai.antigem.ui.agents.AgentUninstallInfo> = client.uninstallInfo()

    /** Installs ("install"), updates ("update"), or uninstalls ("uninstall") Codex on the server and follows the job's log. */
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
                                if (!ok) "Codex $action failed"
                                else when (action) {
                                    "install" -> "Codex installed"
                                    "uninstall" -> "Codex uninstalled"
                                    else -> "Codex is up to date"
                                }
                            )
                            refreshStatus()
                            if (ok) {
                                if (action == "uninstall") {
                                    if (deleteData) {
                                        lastServerList = emptyList()
                                        _conversations.value = emptyList()
                                        _providers.value = emptyList()
                                    }
                                } else {
                                    refreshModels()
                                    refreshThreads()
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

    // ------------------------------------------------------------------ account

    /**
     * Starts a ChatGPT sign-in. [deviceCode]: a code to type on any device (works with a remote server too);
     * otherwise a browser sign-in that comes back to Codex on this device (local server only).
     */
    fun startLogin(deviceCode: Boolean) {
        backendScope.launch {
            val params = buildJsonObject { put("type", if (deviceCode) "chatgptDeviceCode" else "chatgpt") }
            client.rpc("account/login/start", params)
                .onSuccess { res ->
                    val o = res.obj()
                    val id = o.str("loginId") ?: return@onSuccess
                    val url = o.str("verificationUrl") ?: o.str("authUrl") ?: return@onSuccess
                    _login.value = CodexLogin(id, url, o.str("userCode"))
                }
                .onFailure { _toasts.tryEmit("Could not start the sign-in: ${it.message}") }
        }
    }

    fun cancelLogin() {
        val l = _login.value ?: return
        _login.value = null
        backendScope.launch { client.rpc("account/login/cancel", buildJsonObject { put("loginId", l.loginId) }) }
    }

    fun logout() {
        backendScope.launch {
            client.rpc("account/logout")
                .onSuccess { refreshAccount() }
                .onFailure { _toasts.tryEmit("Could not sign out: ${it.message}") }
        }
    }

    // ------------------------------------------------------------------ models, threads

    fun refreshModels() {
        backendScope.launch {
            _isRefreshingModels.value = true
            try {
                client.rpc("model/list", buildJsonObject { put("limit", 100) })
                    .onSuccess { res ->
                        allModelIds = res.obj().a("data").orEmpty().mapNotNull { it.obj().str("id") }.toSet()
                        val raw = res.obj().a("data").orEmpty().mapNotNull { it.obj() }.filter { it.str("hidden") != "true" }
                        officialEfforts = raw.associate { m ->
                            m.str("id").orEmpty() to m.a("supportedReasoningEfforts").orEmpty().mapNotNull { it.obj().str("reasoningEffort") }
                        }
                        officialDefaultEffort = raw.associate { m -> m.str("id").orEmpty() to m.str("defaultReasoningEffort").orEmpty() }
                        val list = raw.map { m ->
                            val id = m.str("id").orEmpty()
                            AiModel(
                                id = id,
                                displayName = m.str("displayName")?.ifBlank { null } ?: id,
                                family = ModelFamily.OTHER,
                                supportsThinking = true,
                                description = m.str("description").orEmpty(),
                                isDefault = m.str("isDefault") == "true",
                                key = id,
                                baseName = "OpenAI"
                            )
                        }
                        officialModels = list
                        officialError = if (list.isEmpty()) L.agent.codexChatBackend.noModelsSignInToCodex else null
                        officialLoaded = true
                        publishModels()
                    }
                    .onFailure {
                        officialError = it.message
                        officialLoaded = true
                        publishModels()
                    }
            } finally {
                _isRefreshingModels.value = false
            }
        }
    }

    /** Codex's own models, then every custom provider's ("@provider/model", described by the provider's name). */
    @Synchronized
    private fun publishModels() {
        val custom = _providers.value.flatMap { p ->
            p.models.map { m ->
                val ref = "@${p.id}/${m.id}"
                AiModel(
                    id = ref,
                    displayName = m.name?.takeIf { it.isNotBlank() } ?: m.id,
                    family = ModelFamily.OTHER,
                    supportsThinking = m.efforts.isNotEmpty(),
                    description = listOfNotNull(p.name, m.sizeLabel(p)).joinToString(" · "),
                    key = ref,
                    baseName = p.name,
                    supportsImages = m.images
                )
            }
        }
        val customEfforts = _providers.value.flatMap { p -> p.models.map { "@${p.id}/${it.id}" to it.efforts } }.toMap()
        val customDefaults = _providers.value.flatMap { p -> p.models.map { "@${p.id}/${it.id}" to it.default_effort } }.toMap()
        modelEfforts = officialEfforts + customEfforts
        modelDefaultEffort = officialDefaultEffort + customDefaults
        val list = officialModels + custom
        _availableModels.value = list
        _modelsError.value = if (list.isEmpty() && officialLoaded) officialError ?: L.agent.codexChatBackend.noModelsSignInToCodex else null
        if (list.isEmpty() || !officialLoaded) {
            syncEfforts()
            return
        }
        val cur = _selectedModelId.value
        if (cur.isBlank() || list.none { it.id == cur }) {
            val conv = store.currentConversation.value
            if (conv?.agent != AgentKind.CODEX || conv.id !in createdSnapshot()) {
                _selectedModelId.value = prefs.model.value.takeIf { p -> list.any { it.id == p } }
                    ?: list.firstOrNull { it.isDefault }?.id ?: list.firstOrNull()?.id.orEmpty()
            }
        }
        syncEfforts()
    }

    /** Reads the custom providers from the bridge (the model picker shows their models). */
    suspend fun refreshProviders() {
        client.providers().onSuccess { resp ->
            if (!resp.success) return@onSuccess
            _providers.value = resp.providers
            publishModels()
        }.onFailure { host.logWarn(TAG, "providers failed: ${it.message}") }
        _providersLoaded.value = true
    }

    /** Readable name of a model id, with the provider for a custom one ("GLM 5.3 · Sail"). */
    fun modelLabel(modelId: String): String {
        val provider = codexProviderOf(modelId)
        val model = _availableModels.value.find { it.id == modelId }
        if (provider.isEmpty()) return model?.displayName ?: modelId.ifBlank { "Codex" }
        val providerName = _providers.value.find { it.id == provider }?.name ?: provider
        return (model?.displayName ?: codexRawModel(modelId)) + " · " + providerName
    }

    /** Adds or updates [provider]; [onDone] gets the error, or null when it was saved. */
    fun saveProvider(provider: CodexProvider, onDone: (String?) -> Unit = {}) {
        backendScope.launch {
            val err = client.saveProvider(provider).fold({ if (it.success) null else it.error ?: L.codex.providers.theServerRefused }, { it.message ?: L.codex.providers.failed })
            if (err == null) refreshProviders()
            withContext(mainDispatcher) { onDone(err) }
        }
    }

    fun deleteProvider(id: String, onDone: (String?) -> Unit = {}) {
        backendScope.launch {
            val err = client.deleteProvider(id).exceptionOrNull()?.message
            refreshProviders()
            withContext(mainDispatcher) { onDone(err) }
        }
    }

    fun testProvider(provider: CodexProvider, model: String, onDone: (CodexProviderTestResult) -> Unit) {
        backendScope.launch {
            val res = client.testProvider(provider, model).getOrElse { CodexProviderTestResult(error = it.message ?: L.codex.providers.failed) }
            withContext(mainDispatcher) { onDone(res) }
        }
    }

    fun fetchProviderModels(provider: CodexProvider, onDone: (CodexFetchModelsResponse) -> Unit) {
        backendScope.launch {
            val res = client.fetchProviderModels(provider).getOrElse { CodexFetchModelsResponse(error = it.message ?: L.codex.providers.failed) }
            withContext(mainDispatcher) { onDone(res) }
        }
    }

    /** Copies config.toml's provider [id] in (see the bridge); [onDone] gets the answer. */
    fun importConfigProvider(id: String, chatgptDefault: Boolean, onDone: (CodexProviderResponse) -> Unit) {
        backendScope.launch {
            val res = client.importConfigProvider(id, chatgptDefault).getOrElse { CodexProviderResponse(error = it.message ?: L.codex.providers.failed) }
            refreshProviders()
            // the ChatGPT login may be Codex's default again: its models and account
            if (chatgptDefault && res.success) {
                refreshAccount()
                refreshModels()
            }
            withContext(mainDispatcher) { onDone(res) }
        }
    }

    /** The default effort set for custom model [modelId] on its provider page; null for Codex's own models or none set. */
    private fun customDefaultEffort(modelId: String): String? =
        if (codexProviderOf(modelId).isEmpty()) null else modelDefaultEffort[modelId]?.takeIf { it.isNotBlank() }

    /** The effort list of the selected model; an effort it does not support falls back to its default. */
    private fun syncEfforts() {
        val model = _selectedModelId.value
        val list = modelEfforts[model].orEmpty()
        _efforts.value = list
        if (list.isNotEmpty() && _effort.value !in list) {
            _effort.value = prefs.effort.value.takeIf { it in list } ?: modelDefaultEffort[model]?.takeIf { it.isNotBlank() } ?: list.first()
        }
    }

    /** Ensures the current Codex chat has a real app-server thread and returns `(threadId, openVoiceSocket)`. */
    suspend fun prepareVoiceCall(): Pair<String, (okhttp3.WebSocketListener) -> okhttp3.WebSocket> {
        val conv = store.currentConversation.value
        val isNew = conv == null || conv.id !in createdSnapshot()
        val tid = if (!isNew && conv != null) {
            conv.id
        } else {
            val mode = prefs.permissionMode.value
            val r = client.rpc("thread/start", buildJsonObject {
                if (conv != null) workspacePath(conv)?.let { put("cwd", it) }
                _selectedModelId.value.takeIf { it.isNotBlank() }?.let { put("model", it) }
                put("approvalPolicy", CodexPolicy.approvalPolicy(mode))
                put("sandbox", CodexPolicy.sandboxMode(mode))
                put("serviceName", "AntiGem")
            })
            val started = r.getOrNull().obj().o("thread").str("id")
                ?: throw IllegalStateException(r.exceptionOrNull()?.message ?: L.agent.codexChatBackend.couldNotStartTheCodexChat)
            if (conv != null) remap(conv.id, started)
            scheduleRefresh()
            started
        }
        return tid to { listener -> client.openVoiceWebSocket(tid, listener) }
    }

    private fun createdSnapshot(): Set<String> = synchronized(created) { created.toSet() }

    suspend fun refreshThreads() {
        val base = listOf("cli", "vscode", "exec", "appServer")
        // subAgentThreadSpawn: agents a chat spawned, nested under it in the sidebar (review / compact threads stay out).
        // A Codex that does not know that kind yet gets the old list.
        var sources = buildJsonArray { (base + "subAgentThreadSpawn").forEach { add(JsonPrimitive(it)) } }
        fun listCall(src: kotlinx.serialization.json.JsonArray) = buildJsonObject {
            put("limit", 100); put("sortKey", "updated_at"); put("sourceKinds", src)
        }
        val res = client.rpc("thread/list", listCall(sources)).getOrNull() ?: run {
            sources = buildJsonArray { base.forEach { add(JsonPrimitive(it)) } }
            client.rpc("thread/list", listCall(sources)).getOrElse { return }
        }
        val archived = client.rpc("thread/list", buildJsonObject {
            put("limit", 50); put("sortKey", "updated_at"); put("archived", true); put("sourceKinds", sources)
        }).getOrNull()
        val list = res.obj().a("data").orEmpty().mapNotNull { conversationOf(it.obj(), false) } +
            archived.obj().a("data").orEmpty().mapNotNull { conversationOf(it.obj(), true) }
        val active = res.obj().a("data").orEmpty().mapNotNull { it.obj() }.filter { it.o("status").str("type") == "active" }.mapNotNull { it.str("id") }
        backendScope.launch(worker) {
            synchronized(created) { list.forEach { created.add(it.id) } }
            running.removeAll { it !in active && list.any { c -> c.id == it } }
            running.addAll(active)
            localConversations.keys.removeAll(list.map { it.id }.toSet())
            publishConversations(list)
        }
    }

    private fun publishConversations(serverList: List<Conversation>? = null) {
        if (serverList != null) lastServerList = serverList
        // a new chat is local until Codex lists it: it is running too while its first reply runs
        _conversations.value = (localConversations.values.map { c -> c.copy(isRunning = c.id in running) } + lastServerList.map { c -> c.copy(isRunning = c.id in running) })
            .distinctBy { it.id }
            .sortedByDescending { it.updatedAt }
    }

    private fun conversationOf(t: JsonObject?, archived: Boolean): Conversation? {
        val id = t.str("id") ?: return null
        val cwd = t.str("cwd").orEmpty()
        // the preview is the first message as sent: its hidden blocks (even cut off) never become the title
        val title = t.str("name")?.let { PromptText.cleanTitle(it) }?.takeIf { it.isNotBlank() }
            ?: t.str("preview")?.let { PromptText.cleanTitle(it) }?.lines()?.firstOrNull { it.isNotBlank() }?.trim()?.let { if (it.length > 60) it.take(60) + "…" else it }
            ?: "New Chat"
        // a spawned sub-agent: {"source": {"subAgent": {"thread_spawn": {parent_thread_id, depth, agent_nickname, agent_role}}}}
        val spawn = t.o("source").o("subAgent").o("thread_spawn")
        val parent = (t.str("parentThreadId") ?: spawn.str("parent_thread_id"))?.takeIf { it.isNotBlank() }
        return Conversation(
            id = id,
            title = title,
            modelId = t.str("model").orEmpty(),
            sessionId = id,
            createdAt = (t.long("createdAt") ?: 0L) * 1000,
            updatedAt = (t.long("updatedAt") ?: t.long("createdAt") ?: 0L) * 1000,
            isRunning = t.o("status").str("type") == "active",
            workspaceUri = if (cwd.isBlank()) "" else "file://$cwd",
            parentConversationId = parent,
            subagentRole = if (parent == null) null else (t.str("agentNickname") ?: spawn.str("agent_nickname") ?: t.str("agentRole") ?: spawn.str("agent_role")),
            subagentTypeName = if (parent == null) null else (t.str("agentRole") ?: spawn.str("agent_role")),
            nestingDepth = (spawn.long("depth") ?: 0L).toInt(),
            agent = AgentKind.CODEX,
            archived = archived
        )
    }

    // ------------------------------------------------------------------ AgentChatBackend

    override fun startNewChat(draft: Conversation?) {
        val id = draft?.id ?: "codex-new-" + UUID.randomUUID()
        _selectedModelId.value = draft?.modelId?.takeIf { it.isNotBlank() } ?: prefs.model.value.takeIf { p -> _availableModels.value.any { it.id == p } }
            ?: _availableModels.value.firstOrNull { it.isDefault }?.id ?: _selectedModelId.value
        _effort.value = customDefaultEffort(_selectedModelId.value) ?: prefs.effort.value
        syncEfforts()
        wantedId = id
        // The worker resets the transcript later. Never publish the new id with the old messages.
        _messages.value = emptyList()
        store.currentConversation.value = draft ?: Conversation(
            id = id, title = "New Chat", modelId = _selectedModelId.value, sessionId = id,
            workspaceUri = defaultWorkspaceUri(), agent = AgentKind.CODEX
        )
        _planMode.value = false
        _conversationError.value = null
        _isLoadingConversation.value = false
        _isStreaming.value = false
        activeTurn.value = null
        pendingQuestion.value = null
        _asyncQuestion.value = null
        _pendingApprovals.value = emptyList()
        _queuedMessages.value = emptyList()
        _notice.value = null
        backendScope.launch(worker) {
            if (!isSelected(id)) return@launch
            switchTo(id)
            emitNow()
        }
    }

    /** The folder of the fresh chat (nothing sent yet). */
    fun setWorkspaceOfNewChat(path: String) {
        val conv = store.currentConversation.value ?: return
        if (conv.agent != AgentKind.CODEX || conv.id in createdSnapshot() || path.isBlank()) return
        updateSelectedChat(conv.id) { it.copy(workspaceUri = if (path.startsWith("file://")) path else "file://$path") }
    }

    override fun selectConversation(id: String) {
        controlsOverridden = false
        val conv = _conversations.value.find { it.id == id }
            ?: Conversation(id = id, title = L.agent.codexChatBackend.codexChat, sessionId = id, agent = AgentKind.CODEX)
        wantedId = id
        store.currentConversation.value = conv
        if (conv.modelId.isNotBlank()) { _selectedModelId.value = conv.modelId; syncEfforts() }
        _planMode.value = false
        // opened again: its newest turns only, as on a first open
        bytesWanted.remove(id)
        bytesLoaded.remove(id)
        _conversationError.value = null
        _isLoadingConversation.value = true
        _isStreaming.value = conv.isRunning
        activeTurn.value = null
        pendingQuestion.value = null
        _asyncQuestion.value = null
        _pendingApprovals.value = emptyList()
        _queuedMessages.value = emptyList()
        _notice.value = null
        _messages.value = emptyList()
        backendScope.launch(worker) {
            // another chat was opened meanwhile: this one's load is no longer wanted
            if (wantedId != id) return@launch
            // a chat left in the middle of a reply comes back with what was streamed meanwhile
            switchTo(id)
            if (id.startsWith("codex-new-")) {
                emitNow()
            } else {
                synchronized(created) { created.add(id) }
                val seq = ++loadSeq
                loadingHistorySeq = seq
                try {
                    reload(id, restoreChoices = true)
                } finally {
                    if (loadingHistorySeq == seq) loadingHistorySeq = 0L
                }
                if (attachedId == id && wantedId == id) emitNow()
            }
            if (wantedId == id) _isLoadingConversation.value = false
        }
    }

    /**
     * Reloads remote history for [threadId] and returns which [candidateClientIds] are confirmed present in stored
     * userMessage items. Fails if the thread could not be read or is no longer attached.
     */
    suspend fun reconcileHistory(threadId: String, candidateClientIds: Set<String>): Result<Set<String>> =
        withContext(worker) {
            if (attachedId != threadId || wantedId != threadId) {
                return@withContext Result.failure(IllegalStateException("Thread is no longer selected"))
            }
            val loaded = reload(threadId)
            if (!loaded || attachedId != threadId || wantedId != threadId) {
                return@withContext Result.failure(IllegalStateException(_conversationError.value ?: "Could not load remote history"))
            }
            val seen = transcript.seenClientIds()
            Result.success(candidateClientIds.filterTo(LinkedHashSet()) { it in seen })
        }

    /**
     * Loads the chat's turns (without loading the thread in Codex: reading needs no subscription). On [worker].
     *
     * [latestOnly] (a reply just ended, the app came back, the event stream reconnected): read back to a known turn
     * and merge the fetched pages. If the loaded window never reaches a known turn, use it as a fresh snapshot.
     */
    private suspend fun reload(id: String, restoreChoices: Boolean = false, latestOnly: Boolean = false): Boolean {
        val reloadStartedAt = System.nanoTime()
        val read = client.rpc("thread/read", buildJsonObject { put("threadId", id) }).getOrElse { e ->
            if (attachedId == id && wantedId == id) _conversationError.value = L.agent.codexChatBackend.couldNotLoadThisChatMessage(e.message)
            return false
        }.obj().o("thread")
        val turns = mutableListOf<JsonObject>()
        var cursor: String? = null
        var pages = 0
        var merge = false
        // Open on the newest whole turns and grow the page size while the responses fit.
        val wanted = bytesWanted[id] ?: PAGE_BYTES
        var size = 0
        var step = FIRST_TURNS
        var maxStep = TURN_PAGE
        var previews = toolPreviews && !latestOnly
        while (true) {
            val result = client.rpcSized("thread/turns/list", buildJsonObject {
                put("threadId", id); put("limit", step); put("itemsView", "full"); put("sortDirection", "desc")
                cursor?.let { put("cursor", it) }
            }, preview = previews, bounded = true)
            if (attachedId != id || wantedId != id) return false
            if (result.exceptionOrNull() is MemoryPageTooLarge) {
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
            val (pageJson, bytes) = result.getOrElse { e ->
                _conversationError.value = L.agent.codexChatBackend.couldNotLoadThisChatMessage(e.message)
                return false
            }
            val page = pageJson.obj()
            size += bytes
            val pageTurns = page.a("data").orEmpty().mapNotNull { it.obj() }
            turns.addAll(pageTurns)
            cursor = page.str("nextCursor")
            pages++
            if (latestOnly && cursor != null && transcript.reachesKnown(pageTurns)) {
                merge = true
                break
            }
            if (cursor == null || size >= wanted) break
            step = (step * 2).coerceAtMost(maxStep)
        }
        if (attachedId != id || wantedId != id) return false
        if (!merge) bytesLoaded[id] = size
        val active = read.o("status").str("type") == "active"
        // a turn started while this was loading: the snapshot is older than what is on screen, its end reloads again
        if (!active && transcript.isTurnActive && turnStartedAt > reloadStartedAt) return false
        // each turn's model and token use: Codex's record on disk (history has neither)
        val meta = client.turnsMeta(id).getOrNull()
        if (attachedId != id || wantedId != id) return false
        _conversationError.value = null
        transcript.model = read.str("model")
        if (merge) transcript.mergeHistory(turns.asReversed(), active) else {
            transcript.loadHistory(turns.asReversed(), active)
            // the loop stopped at its page limit with pages left: older turns were not read
            if (cursor != null) olderNotLoaded.add(id) else olderNotLoaded.remove(id)
        }
        host.perfMark("history applied", "turns=${turns.size} pages=$pages merge=$merge", id)
        meta?.let { transcript.applyMeta(it) }
        if (restoreChoices && !controlsOverridden) {
            // the picker shows what the chat last ran on: its newest turn's model and effort (the thread's own setting
            // can differ, e.g. changed elsewhere without a message)
            val last = turns.firstNotNullOfOrNull { t -> t.str("id")?.let { meta?.get(it) }?.takeIf { it.model != null } }
            (last?.model ?: read.str("model"))?.takeIf { it.isNotBlank() }?.let { _selectedModelId.value = it }
            (last?.effort ?: read.str("reasoningEffort"))?.takeIf { it.isNotBlank() }?.let { _effort.value = it }
            syncEfforts()
        }
        if (active) running.add(id) else running.remove(id)
        publishConversations()
        refreshQueue(id)
        emitNow()
        return true
    }

    override fun sendMessage(content: String, delivery: QueueDelivery?) {
        val atts = delivery?.message?.attachments ?: store.attachments.value
        if (content.isBlank() && atts.isEmpty()) {
            delivery?.rejected()
            return
        }
        val conv = store.currentConversation.value ?: run {
            delivery?.rejected()
            return
        }
        if (conv.agent != AgentKind.CODEX) {
            delivery?.rejected()
            return
        }
        if (delivery != null && delivery.steerTurn != null) {
            steerQueuedMessage(conv, content, delivery, delivery.steerTurn)
            return
        }
        // commands are read without the app's hidden notes (its global context goes in front of messages)
        val command = if (atts.isEmpty()) PromptText.collapse(content).trim() else ""
        val planTask = host.durableComposer && command.startsWith("/plan ", ignoreCase = true)
        // Session operations cannot be replayed by a queued message.
        if (host.durableComposer && command.substringBefore(' ').lowercase() in SESSION_COMMANDS) {
            delivery?.rejected()
            _toasts.tryEmit(L.desktopCodex.commandUnavailable)
            return
        }
        if (planTask) setPlanMode(true)
        if (!planTask && atts.isEmpty() && runCommand(conv, command)) {
            delivery?.accepted()
            return
        }
        val st = _state.value
        if (st.isBlocking && !(st == CodexState.SIGNED_OUT && codexProviderOf(_selectedModelId.value).isNotEmpty())) {
            delivery?.rejected()
            _toasts.tryEmit("Codex is not available: ${st.label}. Check Settings → Codex.")
            return
        }
        if (delivery == null) store.attachments.value = emptyList()
        val text = if (planTask) command.substringAfter(' ').trim() else content.trim()
        val title = if (conv.title == "New Chat" || conv.title.isBlank()) {
            val first = PromptText.collapse(text.ifBlank { L.agent.codexChatBackend.attachment }).lines().firstOrNull { it.isNotBlank() } ?: L.agent.codexChatBackend.chat
            first.take(40) + if (first.length > 40) "..." else ""
        } else conv.title
        val updated = conv.copy(title = title, updatedAt = System.currentTimeMillis(), modelId = _selectedModelId.value)
        updateSelectedChat(conv.id) { it.copy(title = updated.title, updatedAt = updated.updatedAt, modelId = updated.modelId) }
        _conversationError.value = null
        val clientId = delivery?.message?.id?.let { "agm_$it" } ?: ("agm_" + UUID.randomUUID())
        _isStreaming.value = true
        backendScope.launch(worker) {
            if (host.durableComposer && (wantedId != conv.id || delivery?.result?.isCompleted == true)) {
                delivery?.rejected()
                return@launch
            }
            if (delivery?.immediate == true && (attachedId != conv.id ||
                    store.currentConversation.value?.id != conv.id || delivery.result.isCompleted)) {
                if (attachedId == conv.id) _isStreaming.value = transcript.isTurnActive
                delivery.rejected()
                return@launch
            }
            if (attachedId != conv.id) switchTo(conv.id)
            val isNew = conv.id !in createdSnapshot()
            val busy = !isNew && transcript.isTurnActive
            if (busy && delivery != null) {
                delivery.rejected()
                return@launch
            }
            val notes = mutableListOf<String>()
            val inputs = mutableListOf<JsonObject>()
            for (a in atts) {
                val ok = attachmentInput(a, workspacePath(updated).orEmpty(), inputs, notes)
                if (host.durableComposer && (!ok || attachedId != conv.id || wantedId != conv.id ||
                        delivery?.result?.isCompleted == true)) {
                    delivery?.rejected()
                    if (attachedId == conv.id) {
                        _isStreaming.value = transcript.isTurnActive
                        if (!ok) _toasts.tryEmit(L.desktopCodex.uploadError)
                    }
                    return@launch
                }
            }
            val promptText = (listOf(text) + notes).filter { it.isNotBlank() }.joinToString("\n\n").ifBlank { "See the attached file." }
            // "/skill-name …": the skill goes along as Codex's own skill input
            val skill = Regex("^/([A-Za-z0-9_.:-]+)(\\s|$)").find(PromptText.collapse(text).trim())?.groupValues?.get(1)?.let { n -> skillPaths[n]?.let { n to it } }
            val skillInput = skill?.let { (n, path) -> buildJsonObject { put("type", "skill"); put("name", n); put("path", path) } }
            val input = JsonArray(listOf(textInput(promptText)) + listOfNotNull(skillInput) + inputs)
            if (busy) {
                // Codex is working on this chat: the message waits in Codex's queue and runs after the current turn
                // (its project checkpoint, when on, is marked mid-turn and never holds the reply up)
                host.beforeTurnInBackground(conv.id, updated.workspaceUri, clientId, text)
                sentTo.add(conv.id)
                client.rpc("thread/queue/add", buildJsonObject {
                    put("threadId", conv.id); put("input", input); put("clientUserMessageId", clientId)
                }).onSuccess {
                    if (!transcript.isTurnActive) client.rpc("thread/queue/start", buildJsonObject { put("threadId", conv.id) })
                    refreshQueue(conv.id)
                }.onFailure { _toasts.tryEmit("Could not queue the message: ${it.message}") }
                return@launch
            }
            // images show as previews, other files sent by the app by name; files by path come from the text's list
            val images = atts.filter { it.isImage && !it.base64.isNullOrBlank() }
            transcript.addLocalPrompt(
                clientId, text, atts.filter { !it.reference && it !in images }.map { it.name }, startsTurn = true, images = images
            )
            turnStartedAt = System.nanoTime()
            _isStreaming.value = true
            emitNow()
            var threadId = conv.id
            // a model of another provider: the chat moves there first (a Codex thread keeps its provider, so the bridge
            // continues it as a copy on the new one and archives the old)
            val sel = _selectedModelId.value
            val threadModel = transcript.model.orEmpty()
            if (!isNew && (codexProviderOf(sel) != codexProviderOf(threadModel) || (threadModel.isBlank() && codexProviderOf(sel).isNotEmpty()))) {
                _notice.value = L.codex.providers.movingTheChatToValue(modelLabel(sel))
                val sw = client.switchThread(conv.id, sel)
                _notice.value = null
                val newId = sw.getOrNull()?.threadId
                if (newId == null) {
                    delivery?.rejected()
                    fail(threadId, clientId, L.codex.providers.couldNotMoveTheChatToValue(modelLabel(sel)), sw.exceptionOrNull())
                    return@launch
                }
                if (newId != conv.id) {
                    rekey(conv.id, newId)
                    threadId = newId
                    scheduleRefresh()
                }
            }
            if (isNew) {
                localConversations[conv.id] = updated
                publishConversations()
                val mode = prefs.permissionMode.value
                val r = client.rpc("thread/start", buildJsonObject {
                    workspacePath(updated)?.let { put("cwd", it) }
                    _selectedModelId.value.takeIf { it.isNotBlank() }?.let { put("model", it) }
                    put("approvalPolicy", CodexPolicy.approvalPolicy(mode))
                    put("sandbox", CodexPolicy.sandboxMode(mode))
                    put("serviceName", "AntiGem")
                    teamSetup?.let { put("developerInstructions", it.instructions); put("config", it.config) }
                })
                val tid = r.getOrNull().obj().o("thread").str("id")
                if (tid == null) {
                    delivery?.rejected()
                    fail(threadId, clientId, L.agent.codexChatBackend.couldNotStartTheCodexChat, r.exceptionOrNull())
                    return@launch
                }
                threadId = tid
                remap(conv.id, tid)
            }
            running.add(threadId)
            sentTo.add(threadId)
            publishConversations()
            // the turn runs on the model picked now (its card and the "Switched to" divider show it)
            if (attachedId == threadId) _selectedModelId.value.takeIf { it.isNotBlank() }?.let { transcript.model = it }
            // project checkpoint (when on): the files right before Codex gets the message
            val checkpoint = host.beforePromptCheckpoint(
                threadId, updated.workspaceUri, clientId, text, delivery?.immediate == true
            )
            val mode = prefs.permissionMode.value
            // a Teams member's thread: its own MCP server again (lost when the app-server restarted since thread/start)
            if (!isNew) (teamSetup ?: host.teamThreadSetup(threadId))?.let { ts ->
                client.rpc("thread/resume", buildJsonObject { put("threadId", threadId); put("config", ts.config) })
                    .onFailure { host.logWarn(TAG, "team thread/resume: ${it.message}") }
            }
            if (host.durableComposer && delivery?.result?.isCompleted == true) {
                if (attachedId == threadId) {
                    transcript.removeLocalPrompt(clientId)
                    emitNow()
                }
                return@launch
            }
            if (delivery?.immediate == true && (delivery.result.isCompleted || attachedId != threadId ||
                    store.currentConversation.value?.id != threadId || transcript.activeTurnId != null)) {
                if (attachedId == threadId) {
                    transcript.removeLocalPrompt(clientId)
                    emitNow()
                }
                delivery.rejected()
                return@launch
            }
            val r = client.rpc("turn/start", buildJsonObject {
                put("threadId", threadId)
                put("input", input)
                put("clientUserMessageId", clientId)
                _selectedModelId.value.takeIf { it.isNotBlank() }?.let { put("model", it) }
                _effort.value.takeIf { it.isNotBlank() }?.let { put("effort", it) }
                // the model's thinking comes as a summary only when asked for: the chat shows it as the thinking block
                put("summary", "detailed")
                put("approvalPolicy", CodexPolicy.approvalPolicy(mode))
                put("sandboxPolicy", CodexPolicy.sandboxPolicy(mode))
                collaborationMode()?.let { put("collaborationMode", it) }
            })
            if (r.isSuccess) delivery?.accepted() else delivery?.rejected()
            if (r.isFailure) fail(threadId, clientId, L.agent.codexChatBackend.codexDidNotTakeTheMessage, r.exceptionOrNull())
            // the chat knows the message by its turn id once Codex has it
            else if (checkpoint != null) r.getOrNull().obj().o("turn").str("id")?.let { turnId ->
                backendScope.launch { checkpoint(turnId) }
            }
        }
    }

    /**
     * Makes [id] the chat on screen (null: none). The chat left keeps a live copy when its reply is still running; the
     * chat opened takes over its live copy, if it has one (on [worker]).
     */
    private fun switchTo(id: String?) {
        _queueTurn.value = null
        loadingHistorySeq = 0L
        val left = attachedId
        if (left != id) commands.value = emptyList()
        if (left != null && left != id && transcript.isTurnActive && !left.startsWith("codex-new-")) shadows[left] = transcript
        transcript = id?.let { shadows.remove(it) } ?: CodexTranscript(id.orEmpty(), host)
        transcript.threadId = id.orEmpty()
        attachedId = id
    }

    /** A new chat got its thread id: the app's temporary id is replaced everywhere (on [worker]). */
    private fun remap(tempId: String, threadId: String) {
        store.onThreadMoved(kind, tempId, threadId)
        synchronized(created) { created.add(threadId) }
        val local = localConversations.remove(tempId)
        if (attachedId == tempId) {
            attachedId = threadId
            transcript.threadId = threadId
        }
        if (wantedChat.compareAndSet(tempId, threadId)) {
            adoptedDraft = tempId to threadId
            updateSelectedChat(tempId) { it.copy(id = threadId, sessionId = threadId) }
            emitNow()
        }
        localConversations[threadId] = (local ?: Conversation(id = threadId, agent = AgentKind.CODEX)).copy(id = threadId, sessionId = threadId)
        host.onThreadAdopted(tempId, threadId, isProviderMove = false)
        publishConversations()
    }

    /** The chat on screen continues as thread [newId] (moved to another provider); its old id is replaced (on [worker]). */
    private fun rekey(oldId: String, newId: String) {
        store.onThreadMoved(kind, oldId, newId)
        synchronized(created) { created.add(newId) }
        if (attachedId == oldId) {
            attachedId = newId
            transcript.threadId = newId
        }
        val selected = wantedChat.compareAndSet(oldId, newId)
        shadows.remove(oldId)?.let { shadows[newId] = it }
        if (sentTo.remove(oldId)) sentTo.add(newId)
        if (running.remove(oldId)) running.add(newId)
        if (olderNotLoaded.remove(oldId)) olderNotLoaded.add(newId)
        val cur = store.currentConversation.value
        val conv = cur?.takeIf { it.id == oldId } ?: _conversations.value.find { it.id == oldId }
        if (selected) updateSelectedChat(oldId) { it.copy(id = newId, sessionId = newId) }
        localConversations.remove(oldId)
        conv?.let { localConversations[newId] = it.copy(id = newId, sessionId = newId, archived = false) }
        lastServerList = lastServerList.filter { it.id != oldId }
        host.onThreadAdopted(oldId, newId, isProviderMove = true)
        publishConversations()
    }

    private suspend fun attachmentInput(a: ChatAttachment, project: String, inputs: MutableList<JsonObject>, notes: MutableList<String>): Boolean {
        // its own data, or (a picture shown from a saved file) the file's
        val b64 = host.base64Of(a)
        // a file by path is already listed in the message's text; only an image's shrunk copy is sent itself
        if (a.reference && b64.isNullOrBlank() && !host.durableComposer) return true
        if (b64.isNullOrBlank()) {
            if (a.path.startsWith("/")) {
                if (a.isImage) inputs.add(buildJsonObject { put("type", "localImage"); put("path", a.path) })
                else notes.add("Attached file: ${a.path}")
            }
            return a.path.startsWith("/")
        }
        // the file is saved on the server, where Codex can open it
        return client.upload(a.name, b64, project)
            .onSuccess { path ->
                val mime = a.mimeType.orEmpty()
                if (a.isImage || mime.startsWith("image/")) inputs.add(buildJsonObject { put("type", "localImage"); put("path", path) })
                else notes.add("Attached file `${a.name}` (saved at $path)")
            }
            .onFailure { notes.add("(The attachment ${a.name} could not be saved on the server: ${it.message})") }.isSuccess
    }

    private fun fail(targetId: String, clientId: String, title: String, e: Throwable?) {
        store.onTurnEnded(kind, targetId, true, false)
        host.logWarn(TAG, "$title: ${e?.message}")
        running.remove(targetId)
        publishConversations()
        if (attachedId == targetId) {
            transcript.removeLocalPrompt(clientId)
            transcript.addError(title, e?.message ?: L.agent.codexChatBackend.unknownError)
            emitNow()
        } else {
            shadows[targetId]?.let { sh ->
                sh.removeLocalPrompt(clientId)
                sh.addError(title, e?.message ?: L.agent.codexChatBackend.unknownError)
            }
        }
    }

    private fun publishQueueTurn(id: String) {
        _queueTurn.value = transcript.activeTurnId?.takeIf {
            synchronized(created) { id in created } && pendingAll.values.none { it.threadId == id }
        }?.let { QueueTurn(id, it) }
    }

    override suspend fun interruptForQueue(turn: QueueTurn, message: PendingMessage): Boolean = withContext(worker) {
        // These commands have local side effects and don't acknowledge a turn/start.
        val command = PromptText.collapse(message.text).trim().substringBefore(' ').lowercase()
        if (command in setOf("/compact", "/review", "/fork", "/plan", "/stop")) return@withContext false
        if (attachedId != turn.chat || store.currentConversation.value?.id != turn.chat ||
            turn.chat !in createdSnapshot() || pendingAll.values.any { it.threadId == turn.chat } ||
            queuedMessages.value.isNotEmpty()) return@withContext false
        if (!transcript.isTurnActive) return@withContext true
        if (transcript.activeTurnId != turn.id) return@withContext false
        client.rpc("turn/interrupt", buildJsonObject {
            put("threadId", turn.chat)
            put("turnId", turn.id)
        }).isSuccess
    }

    /** Stops a chat's turn, open or not. */
    suspend fun interrupt(threadId: String): Result<Unit> {
        val turnId = (if (threadId == attachedId) transcript.activeTurnId else null)
            ?: client.rpc("thread/turns/list", buildJsonObject { put("threadId", threadId); put("limit", 1); put("sortDirection", "desc") })
                .getOrNull().obj().a("data").orEmpty().firstOrNull().obj()?.takeIf { it.str("status") == "inProgress" }?.str("id")
        if (turnId == null) return Result.success(Unit)
        return client.rpc("turn/interrupt", buildJsonObject { put("threadId", threadId); put("turnId", turnId) }).map { }
    }

    override fun stopStreaming() {
        val id = store.currentConversation.value?.takeIf { it.agent == AgentKind.CODEX }?.id ?: return
        backendScope.launch(worker) {
            interrupt(id).onFailure { _toasts.tryEmit("Could not stop: ${it.message}") }
        }
    }

    override fun deleteConversation(id: String) {
        backendScope.launch {
            if (id in createdSnapshot()) {
                val r = client.rpc("thread/delete", buildJsonObject { put("threadId", id) })
                if (r.isFailure) {
                    _toasts.tryEmit("Could not delete the chat: ${r.exceptionOrNull()?.message}")
                    return@launch
                }
            }
            backendScope.launch(worker) {
                localConversations.remove(id)
                lastServerList = lastServerList.filter { it.id != id }
                synchronized(created) { created.remove(id) }
                publishConversations()
            }
            if (store.currentConversation.value?.id == id) startNewChat()
        }
    }

    /** The editor retains these commands until the bridge accepts them. */
    internal suspend fun runSessionCommand(id: String, text: String): Boolean = withContext(worker) {
        if (id != wantedId || id != attachedId || id !in createdSnapshot() || transcript.isTurnActive) {
            return@withContext false
        }
        val command = text.substringBefore(' ').lowercase()
        val instructions = text.substringAfter(' ', "").trim()
        val method = when (command) {
            "/compact" -> "thread/compact/start"
            "/review" -> "review/start"
            else -> return@withContext false
        }
        _isStreaming.value = true
        val result = client.rpc(method, buildJsonObject {
            put("threadId", id)
            if (command == "/review") put("target", buildJsonObject {
                if (instructions.isEmpty()) put("type", "uncommittedChanges")
                else { put("type", "custom"); put("instructions", instructions) }
            })
        })
        if (result.isFailure && id == attachedId) _isStreaming.value = transcript.isTurnActive
        result.isSuccess
    }

    /** The session must select the fork through its journal, keeping the source draft intact. */
    internal suspend fun forkForComposer(id: String): String? {
        if (id != wantedId || id !in createdSnapshot()) return null
        return forkThread(id)
    }

    /** Forks any created thread (open or from the sidebar) and returns the new thread ID. */
    internal suspend fun forkThread(id: String): String? {
        if (id !in createdSnapshot()) return null
        val result = client.rpc("thread/fork", buildJsonObject { put("threadId", id); put("excludeTurns", true) })
        result.onFailure { _toasts.tryEmit("Could not copy the chat: ${it.message}") }
        val fork = result.getOrNull().obj().o("thread").str("id") ?: return null
        refreshThreads()
        return fork
    }

    internal fun stopTurn(turn: QueueTurn) {
        backendScope.launch(worker) {
            if (wantedId != turn.chat || attachedId != turn.chat || transcript.activeTurnId != turn.id) return@launch
            client.rpc("turn/interrupt", buildJsonObject {
                put("threadId", turn.chat)
                put("turnId", turn.id)
            }).onFailure { _toasts.tryEmit("Could not stop: ${it.message}") }
        }
    }

    override fun forkConversation(id: String) {
        backendScope.launch {
            if (id !in createdSnapshot()) return@launch
            client.rpc("thread/fork", buildJsonObject { put("threadId", id); put("excludeTurns", true) })
                .onSuccess { res ->
                    val newId = res.obj().o("thread").str("id")
                    refreshThreads()
                    if (newId != null) selectConversation(newId)
                }
                .onFailure { _toasts.tryEmit("Could not copy the chat: ${it.message}") }
        }
    }

    fun renameConversation(id: String, title: String) {
        backendScope.launch {
            if (id !in createdSnapshot()) {
                backendScope.launch(worker) {
                    localConversations[id]?.let { localConversations[id] = it.copy(title = title) }
                    publishConversations()
                }
                updateSelectedChat(id) { it.copy(title = title) }
                return@launch
            }
            client.rpc("thread/name/set", buildJsonObject { put("threadId", id); put("name", title) })
                .onSuccess { backendScope.launch(worker) { applyTitle(id, title) } }
                .onFailure { _toasts.tryEmit("Could not rename: ${it.message}") }
        }
    }

    /** Archives / unarchives a chat. */
    fun setArchived(id: String, archived: Boolean) {
        backendScope.launch {
            if (id !in createdSnapshot()) return@launch
            client.rpc(if (archived) "thread/archive" else "thread/unarchive", buildJsonObject { put("threadId", id) })
                .onSuccess { refreshThreads() }
                .onFailure { _toasts.tryEmit("Could not ${if (archived) "archive" else "unarchive"} the chat: ${it.message}") }
        }
    }

    /** Newest page first. Discard each transcript once memory has extracted its text. */
    internal suspend fun memoryPages(id: String, tailOnly: Boolean, consume: (List<ChatMessage>) -> Boolean) {
        var cursor: String? = null
        val seen = mutableSetOf<String>()
        var limit = if (tailOnly) 6 else 64
        while (true) {
            val page = client.rpcSized("thread/turns/list", buildJsonObject {
                put("threadId", id)
                put("limit", limit)
                put("itemsView", "summary")
                put("sortDirection", "desc")
                cursor?.let { put("cursor", it) }
            }, preview = true, bounded = true)
            if (page.exceptionOrNull() is MemoryPageTooLarge && limit > 1) {
                limit /= 2
                continue
            }
            val content = page.getOrThrow().first.obj()
            val turns = checkNotNull(content.a("data")).map { checkNotNull(it.obj()) }
            val t = CodexTranscript(id, host)
            t.loadHistory(turns.asReversed(), active = false)
            if (consume(t.toChatMessages(id, emptySet(), null)) || tailOnly) return
            cursor = content.str("nextCursor")?.takeIf { it.isNotBlank() } ?: return
            check(seen.add(cursor))
        }
    }

    /** Messages of a chat that is not open (export / share from the sidebar). */
    suspend fun loadMessages(id: String): List<ChatMessage> {
        val res = client.rpc("thread/turns/list", buildJsonObject {
            put("threadId", id); put("limit", 100); put("itemsView", "full"); put("sortDirection", "desc")
        }).getOrNull() ?: return emptyList()
        val t = CodexTranscript(id, host)
        t.loadHistory(res.obj().a("data").orEmpty().mapNotNull { it.obj() }.asReversed(), active = false)
        client.turnsMeta(id).getOrNull()?.let { t.applyMeta(it) }
        return t.toChatMessages(id, emptySet(), null)
    }

    // ------------------------------------------------------------------ chat controls

    fun selectModel(modelId: String) {
        val conv = store.currentConversation.value?.takeIf { it.agent == AgentKind.CODEX }
        // the chat's thread runs on [from]: a model of another provider moves the chat (a copy of it) when the next
        // message is sent, which sends its whole history to the new provider. Asked first, like Claude Code's switch.
        val from = transcript.takeIf { conv != null && it.threadId == conv.id }?.model ?: _selectedModelId.value
        if (conv != null && conv.id in createdSnapshot() && !conv.id.startsWith("codex-new-") && codexProviderOf(modelId) != codexProviderOf(from)) {
            _pendingProviderSwitch.value = CodexProviderSwitch(modelId, modelLabel(from), modelLabel(modelId))
            return
        }
        applyModel(modelId)
    }

    /** Headless model switch (Teams): applies [modelId] directly without prompting a provider-switch dialog. */
    fun selectModelDirect(modelId: String) {
        controlsOverridden = true
        applyModel(modelId)
    }

    /** The model Codex uses when no explicit model is chosen. */
    fun resolvedDefaultModel(): String = prefs.model.value.ifBlank { _availableModels.value.firstOrNull()?.id.orEmpty() }

    private fun applyModel(modelId: String) {
        val previous = _selectedModelId.value
        _selectedModelId.value = modelId
        if (rememberChoices) prefs.setModel(modelId)
        // a custom provider's model starts on the default effort set for it on its provider page; back on Codex's own
        // models, the effort picked for those comes back
        when {
            customDefaultEffort(modelId) != null -> _effort.value = customDefaultEffort(modelId)!!
            codexProviderOf(previous).isNotEmpty() && codexProviderOf(modelId).isEmpty() -> _effort.value = prefs.effort.value
        }
        syncEfforts()
        val conv = store.currentConversation.value?.takeIf { it.agent == AgentKind.CODEX } ?: return
        updateSelectedChat(conv.id) { it.copy(modelId = modelId) }
    }

    /** The user agreed to move this chat to the pending model's provider (it happens with the next message). */
    fun confirmProviderSwitch() {
        val sw = _pendingProviderSwitch.value ?: return
        _pendingProviderSwitch.value = null
        applyModel(sw.modelId)
    }

    fun cancelProviderSwitch() {
        _pendingProviderSwitch.value = null
    }

    /** Opens a new chat (same folder) on the pending model instead of moving this one. */
    fun startNewChatWithPendingModel() {
        val sw = _pendingProviderSwitch.value ?: return
        _pendingProviderSwitch.value = null
        val workspace = store.currentConversation.value?.workspaceUri
        startNewChat()
        if (!workspace.isNullOrBlank()) setWorkspaceOfNewChat(workspace)
        applyModel(sw.modelId)
    }

    /** Switches the model of any chat (open or not); applies to its next message. */
    suspend fun switchModelOf(threadId: String, modelId: String): Result<Unit> =
        client.rpc("thread/settings/update", buildJsonObject { put("threadId", threadId); put("model", modelId) }).map { }

    fun selectEffort(effort: String) {
        controlsOverridden = true
        _effort.value = effort
        if (rememberChoices) prefs.setEffort(effort)
    }

    /** Reasoning efforts [modelId] supports (empty until the models are loaded). */
    fun effortsOf(modelId: String): List<String> = modelEfforts[modelId].orEmpty()

    /** The effort [modelId] uses by default, null when not known. */
    fun defaultEffortOf(modelId: String): String? = modelDefaultEffort[modelId]?.takeIf { it.isNotBlank() }

    /** Plan mode on / off for the chat's next messages. */
    fun setPlanMode(on: Boolean) {
        _planMode.value = on
    }

    /** `collaborationMode` of a turn (plan or default), or null when the model is not known yet. */
    private fun collaborationMode(): JsonObject? {
        val model = _selectedModelId.value.ifBlank { return null }
        return buildCollaborationMode(model, _effort.value, _planMode.value)
    }

    /** Applies to the chat's next message (every turn carries the mode) and to new chats. */
    fun setPermissionMode(mode: String) = prefs.setPermissionMode(mode)

    // ------------------------------------------------------------------ commands, skills

    /** What a "/" command opens in the app instead of being sent (the chat screen handles it). */
    enum class AppCommand { MODEL_PICKER, SETTINGS, MCP, NEW_CHAT }

    /** The app action of [text] ("/model", "/status"…), or null when it is not one. */
    fun appCommand(text: String): AppCommand? = when (text.trim().lowercase()) {
        "/model", "/models" -> AppCommand.MODEL_PICKER
        "/status", "/usage", "/limits", "/account", "/login", "/logout" -> AppCommand.SETTINGS
        "/mcp" -> AppCommand.MCP
        "/new", "/clear" -> AppCommand.NEW_CHAT
        else -> null
    }

    private var skillsJob: Job? = null
    private var skillsDirectory: String? = null

    private fun skillDirectory() =
        store.currentConversation.value?.takeIf { it.agent == AgentKind.CODEX }?.let { workspacePath(it) }
            ?: host.defaultWorkspacePath()?.removePrefix("file://")?.takeIf { it.startsWith("/") }

    /**
     * Codex's skills (`skills/list`) for the "/" menu: the user's, the plugins' and the open chat's project ones (else the
     * active project's). [force] makes Codex read the skill folders again (a skill was added, or the menu opened).
     */
    fun refreshSkills(force: Boolean = true) {
        skillsJob?.cancel()
        val cwd = skillDirectory()
        if (cwd != skillsDirectory) {
            skillsDirectory = cwd
            skillPaths = emptyMap()
            _slashCommands.value = BUILTIN_COMMANDS
        }
        skillsJob = backendScope.launch {
            val res = client.rpc("skills/list", buildJsonObject {
                cwd?.let { put("cwds", JsonArray(listOf(JsonPrimitive(it)))) }
                if (force) put("forceReload", true)
            }).getOrNull() ?: return@launch
            val skills = res.obj().a("data").orEmpty().mapNotNull { it.obj() }.flatMap { e -> e.a("skills").orEmpty().mapNotNull { it.obj() } }
                .filter { it.str("enabled") != "false" }
                .distinctBy { it.str("name") }
            if (!isActive || cwd != skillDirectory()) return@launch
            skillPaths = skills.mapNotNull { sk -> sk.str("name")?.let { n -> sk.str("path")?.let { n to it } } }.toMap()
            _slashCommands.value = BUILTIN_COMMANDS + skills.mapNotNull { sk ->
                val n = sk.str("name") ?: return@mapNotNull null
                ai.antigem.data.remote.SlashCommandItem(
                    name = n, command = "/$n",
                    description = sk.str("shortDescription")?.ifBlank { null } ?: sk.str("description").orEmpty(),
                    type = "skill", argumentHint = L.agent.codexChatBackend.whatToDo
                )
            }
        }
    }

    /** Runs a Codex command typed as a message ("/compact", "/review …", "/plan …", "/fork"); false when it is not one. */
    private fun runCommand(conv: Conversation, text: String): Boolean {
        if (!text.startsWith("/")) return false
        val name = text.substringBefore(' ').lowercase()
        val arg = text.substringAfter(' ', "").trim()
        when (name) {
            "/compact" -> compact()
            "/review" -> startReview(arg.ifBlank { null })
            "/plan" -> {
                setPlanMode(true)
                if (arg.isBlank()) _toasts.tryEmit("Plan mode is on: Codex plans before changing anything.")
                // the task itself goes out as a normal message, now in plan mode
                else backendScope.launch(mainDispatcher) { sendMessage(arg) }
            }
            "/fork" -> if (conv.id in createdSnapshot()) forkConversation(conv.id) else _toasts.tryEmit("Send a message first: there is nothing to copy yet.")
            "/stop" -> stopStreaming()
            else -> return false
        }
        return true
    }

    /** Summarizes the chat so far (Codex's /compact): frees the context window. */
    fun compact() {
        val id = store.currentConversation.value?.takeIf { it.agent == AgentKind.CODEX }?.id ?: return
        backendScope.launch(worker) {
            if (id !in createdSnapshot()) { _toasts.tryEmit("Nothing to compact yet."); return@launch }
            if (transcript.isTurnActive) { _toasts.tryEmit("Wait for the reply to finish first"); return@launch }
            _isStreaming.value = true
            client.rpc("thread/compact/start", buildJsonObject { put("threadId", id) })
                .onFailure { _isStreaming.value = false; _toasts.tryEmit("Could not compact: ${it.message}") }
        }
    }

    /**
     * Codex's code review (/review) in this chat: [instructions] what to review, or null for the uncommitted changes of
     * the project.
     */
    fun startReview(instructions: String?) {
        val conv = store.currentConversation.value?.takeIf { it.agent == AgentKind.CODEX } ?: return
        backendScope.launch(worker) {
            if (transcript.isTurnActive) { _toasts.tryEmit("Wait for the reply to finish first"); return@launch }
            val id = if (conv.id in createdSnapshot()) conv.id else createThread(conv) ?: return@launch
            _isStreaming.value = true
            client.rpc("review/start", buildJsonObject {
                put("threadId", id)
                put("target", if (instructions == null) buildJsonObject { put("type", "uncommittedChanges") }
                else buildJsonObject { put("type", "custom"); put("instructions", instructions) })
            }).onFailure { _isStreaming.value = false; _toasts.tryEmit("Could not start the review: ${it.message}") }
        }
    }

    /** Creates the thread of the fresh chat [conv] now (on [worker]); its id, or null after a toast. */
    private suspend fun createThread(conv: Conversation): String? {
        val mode = prefs.permissionMode.value
        val r = client.rpc("thread/start", buildJsonObject {
            workspacePath(conv)?.let { put("cwd", it) }
            _selectedModelId.value.takeIf { it.isNotBlank() }?.let { put("model", it) }
            put("approvalPolicy", CodexPolicy.approvalPolicy(mode))
            put("sandbox", CodexPolicy.sandboxMode(mode))
            put("serviceName", "AntiGem")
            teamSetup?.let { put("developerInstructions", it.instructions); put("config", it.config) }
        })
        val tid = r.getOrNull().obj().o("thread").str("id")
        if (tid == null) {
            _toasts.tryEmit("Could not start the Codex chat: ${r.exceptionOrNull()?.message}")
            return null
        }
        localConversations[conv.id] = conv
        remap(conv.id, tid)
        return tid
    }

    /**
     * Starts a new chat and creates its thread right away (Jarvis and its tasks need the real id before the first
     * message). [projectPath] null = the active project.
     */
    suspend fun createChatNow(projectPath: String? = null, modelId: String? = null): String {
        startNewChat()
        projectPath?.takeIf { it.isNotBlank() }?.let { setWorkspaceOfNewChat(it) }
        modelId?.takeIf { it.isNotBlank() }?.let { selectModel(it) }
        val conv = store.currentConversation.value ?: error("Could not create the chat")
        return kotlinx.coroutines.withContext(worker) { createThread(conv) } ?: error("Could not create the Codex chat")
    }

    // ------------------------------------------------------------------ retry & edit (Codex's thread/revert)

    /** Persist the prompt before replacing history. Never send it to a later selection. */
    internal suspend fun prepareRetry(
        chat: String, assistant: ChatMessage, reserve: suspend (PendingMessage) -> Boolean,
    ): String? = withContext(worker) {
        fun current() = wantedId == chat && attachedId == chat && !transcript.isTurnActive &&
            currentConversation.value?.id == chat && assistant in _messages.value
        if (!current()) return@withContext null
        val turn = transcript.turnOfItem(assistant.id) ?: return@withContext null
        val prompt = transcript.promptOf(turn).orEmpty()
        // File references already live in the raw prompt. Images are separate Codex input parts.
        val images = _messages.value.firstOrNull { it.checkpointKey == turn.id }?.attachments.orEmpty()
            .filter { it.isImage && !it.reference }
        if (prompt.isBlank() && images.isEmpty()) return@withContext null
        val item = PendingMessage(prompt, images)
        if (!withContext(mainDispatcher) { reserve(item) } || !current()) return@withContext null
        if (!revertTo(chat, turn.id) || wantedId != chat || attachedId != chat || !reload(chat)) return@withContext null
        item.id
    }

    /** Asks again: the chat goes back to right before the turn of reply [assistantMessageId] and its prompt is sent again. */
    fun regenerate(assistantMessageId: String) {
        backendScope.launch(worker) {
            val sid = attachedId ?: return@launch
            if (transcript.isTurnActive) { _toasts.tryEmit("Stop the reply first"); return@launch }
            val turn = transcript.turnOfItem(assistantMessageId)
            val prompt = turn?.let { transcript.promptOf(it) }
            if (turn == null || prompt.isNullOrBlank()) { _toasts.tryEmit("Nothing to retry here"); return@launch }
            if (!revertTo(sid, turn.id)) return@launch
            reload(sid)
            withContext(mainDispatcher) { sendMessage(prompt) }
        }
    }

    /**
     * Edits a sent prompt: the chat goes back to right before its turn and the text returns to the input. Codex does not
     * undo file changes (only the chat history goes back).
     */
    fun editMessage(userMessageId: String, onRestored: (String) -> Unit) {
        backendScope.launch(worker) {
            val sid = attachedId ?: return@launch
            if (transcript.isTurnActive) { _toasts.tryEmit("Stop the reply first"); return@launch }
            val turn = transcript.turnOfItem(userMessageId)
            if (turn == null) { _toasts.tryEmit("This message can't be edited yet"); return@launch }
            val text = turn.items[userMessageId]?.json?.a("content").orEmpty().mapNotNull { it.obj() }
                .filter { it.str("type") == "text" }.joinToString("\n") { it.str("text").orEmpty() }
                .ifBlank { transcript.promptOf(turn).orEmpty() }
            if (!revertTo(sid, turn.id)) return@launch
            reload(sid)
            withContext(mainDispatcher) { onRestored(text) }
        }
    }

    private suspend fun revertTo(sid: String, turnId: String): Boolean {
        val r = client.rpc("thread/revert", buildJsonObject { put("threadId", sid); put("beforeTurnId", turnId) })
        r.onFailure { _toasts.tryEmit("Could not go back in the chat: ${it.message}") }
        return r.isSuccess
    }

    // ------------------------------------------------------------------ MCP servers (Codex's config.toml)

    /** One MCP server of Codex's config, with its live state (null until a chat connected it). */
    data class McpServer(val name: String, val config: JsonObject, val status: String?, val error: String?, val toolCount: Int)

    private suspend fun readMcpConfig(): JsonObject =
        client.rpc("config/read", buildJsonObject { put("includeLayers", false) }).getOrThrow()
            .obj().o("config").o("mcp_servers") ?: JsonObject(emptyMap())

    /** The MCP servers in Codex's config (`mcp_servers`), with their state. */
    suspend fun mcpList(): Result<List<McpServer>> = runCatching {
        val cfg = readMcpConfig()
        val live = client.rpc("mcpServerStatus/list", buildJsonObject { put("detail", "toolsAndAuthOnly") }, timeoutMs = 60_000).getOrNull()
            .obj().a("data").orEmpty().mapNotNull { it.obj() }.associateBy { it.str("name").orEmpty() }
        cfg.keys.sorted().map { name ->
            val st = live[name]
            val config = cfg[name].obj() ?: JsonObject(emptyMap())
            McpServer(
                name = name,
                config = config,
                // a turned-off server is still listed live, with no status and no error
                status = if (config.bool("enabled") == false) "disabled"
                    else st.str("runtimeStatus") ?: if (st != null && st.str("toolsError") == null) "connected" else if (st?.str("toolsError") != null) "failed" else null,
                error = st.str("toolsError"),
                toolCount = st.o("tools")?.size ?: 0
            )
        }
    }

    /** Names of the MCP servers in Codex's config. */
    suspend fun mcpServerNames(): Result<Set<String>> = runCatching { readMcpConfig().keys }

    private suspend fun writeMcp(name: String, value: JsonElement): Result<Unit> = runCatching {
        client.rpc("config/batchWrite", buildJsonObject {
            put("edits", JsonArray(listOf(buildJsonObject { put("keyPath", "mcp_servers.$name"); put("value", value); put("mergeStrategy", "replace") })))
            put("reloadUserConfig", true)
        }).getOrThrow()
        client.rpc("config/mcpServer/reload")
    }

    /** Adds (or replaces) a local MCP server (a command Codex starts) for every Codex chat. */
    suspend fun addLocalMcp(name: String, command: List<String>, env: Map<String, String>): Result<Unit> {
        if (command.isEmpty()) return Result.failure(IllegalArgumentException("The command is empty"))
        return writeMcp(name, buildJsonObject {
            put("command", command.first())
            if (command.size > 1) put("args", JsonArray(command.drop(1).map { JsonPrimitive(it) }))
            if (env.isNotEmpty()) put("env", JsonObject(env.mapValues { JsonPrimitive(it.value) }))
        })
    }

    /** Adds (or replaces) a remote (HTTP) MCP server for every Codex chat. */
    suspend fun addRemoteMcp(name: String, url: String, headers: Map<String, String>): Result<Unit> =
        writeMcp(name, buildJsonObject {
            put("url", url)
            if (headers.isNotEmpty()) put("http_headers", JsonObject(headers.mapValues { JsonPrimitive(it.value) }))
        })

    /** Edits the saved headers in place, including for a server that is turned off. */
    internal suspend fun updateMcpHeaders(name: String, url: String, headers: Map<String, String>): Result<Unit> = runCatching {
        val config = readMcpConfig().o(name)
        check('.' !in name && host.isLocalAppMcpEndpoint(url) && config.str("url") == url &&
            config.o("env_http_headers").orEmpty().keys.none(host::isMcpDeviceIdHeader)) { L.settings.mcpDeviceId.serverChanged }
        writeConfigValue("mcp_servers.$name.http_headers", JsonObject(headers.mapValues { JsonPrimitive(it.value) }))
        client.rpc("config/mcpServer/reload")
    }

    suspend fun removeMcp(name: String): Result<Unit> = writeMcp(name, JsonNull)

    /** Turns server [name] off or on for every Codex chat (`enabled` of its entry in config.toml). */
    suspend fun setMcpEnabled(name: String, enabled: Boolean): Result<Unit> = runCatching {
        writeConfigValue("mcp_servers.$name.enabled", JsonPrimitive(enabled))
        client.rpc("config/mcpServer/reload")
    }

    /** Turns installed plugin [pluginId] (name@marketplace) off or on: `[plugins."<id>"] enabled` in config.toml. */
    suspend fun setPluginEnabled(pluginId: String, enabled: Boolean): Result<Unit> = runCatching {
        writeConfigValue("plugins.$pluginId.enabled", JsonPrimitive(enabled))
    }

    private suspend fun writeConfigValue(keyPath: String, value: JsonElement) {
        client.rpc("config/batchWrite", buildJsonObject {
            put("edits", JsonArray(listOf(buildJsonObject { put("keyPath", keyPath); put("value", value); put("mergeStrategy", "replace") })))
            put("reloadUserConfig", true)
        }).getOrThrow()
    }

    // ------------------------------------------------------------------ approvals & questions

    private fun matchesRequest(p: CodexPending, expected: CodexPending?) =
        expected == null || (p == expected && p.threadId == wantedId && p.threadId == attachedId &&
            (p.turnId == null || p.turnId == transcript.activeTurnId))

    /** Allows a request once or for the rest of the session. */
    fun approve(key: String, always: Boolean = false, expected: CodexPending? = null) {
        backendScope.launch(worker) {
            val p = pendingAll[key] ?: return@launch
            if (!matchesRequest(p, expected)) return@launch
            val result: JsonElement = when (p.method) {
                "item/permissions/requestApproval" -> buildJsonObject {
                    put("permissions", p.params.o("permissions") ?: JsonObject(emptyMap()))
                    put("scope", if (always) "session" else "turn")
                }
                "mcpServer/elicitation/request" -> buildJsonObject { put("action", "accept"); put("content", JsonNull); put("_meta", JsonNull) }
                "applyPatchApproval", "execCommandApproval" -> buildJsonObject { put("decision", if (always) "approved_for_session" else "approved") }
                else -> buildJsonObject { put("decision", if (always) "acceptForSession" else "accept") }
            }
            answer(p, result)
        }
    }

    /** Allows a command and saves the rule Codex suggested (its command prefix), so it is never asked again. */
    fun approveRule(key: String, expected: CodexPending? = null) {
        backendScope.launch(worker) {
            val p = pendingAll[key] ?: return@launch
            if (!matchesRequest(p, expected)) return@launch
            val rule = p.params.a("proposedExecpolicyAmendment") ?: return@launch
            answer(p, buildJsonObject {
                put("decision", buildJsonObject { put("acceptWithExecpolicyAmendment", buildJsonObject { put("execpolicy_amendment", rule) }) })
            })
        }
    }

    /** Declines a request; [feedback] (optional) is sent to Codex right after, in the same turn. */
    fun deny(key: String, feedback: String? = null, expected: CodexPending? = null) {
        backendScope.launch(worker) {
            val p = pendingAll[key] ?: return@launch
            if (!matchesRequest(p, expected)) return@launch
            val result: JsonElement = when (p.method) {
                "item/permissions/requestApproval" -> buildJsonObject { put("permissions", JsonObject(emptyMap())); put("scope", "turn") }
                "mcpServer/elicitation/request" -> buildJsonObject { put("action", "decline"); put("content", JsonNull); put("_meta", JsonNull) }
                "applyPatchApproval", "execCommandApproval" -> buildJsonObject { put("decision", "denied") }
                else -> buildJsonObject { put("decision", "decline") }
            }
            if (!answer(p, result)) return@launch
            val note = feedback?.trim().orEmpty()
            val tid = p.threadId ?: return@launch
            if (note.isNotBlank() && p.turnId != null) {
                client.rpc("turn/steer", buildJsonObject {
                    put("threadId", tid); put("expectedTurnId", p.turnId); put("input", JsonArray(listOf(textInput(note))))
                }).onFailure { _toasts.tryEmit("Codex did not get your note: ${it.message}") }
            }
        }
    }

    private suspend fun answer(p: CodexPending, result: JsonElement): Boolean {
        pendingAll.remove(p.key)
        emitNow()
        val r = client.reply(p.key, result)
        r.onFailure { _toasts.tryEmit("Could not answer the request: ${it.message}") }
        return r.isSuccess
    }

    fun approveTool(toolCall: ToolCall) = pendingForTool(toolCall.id) { approve(it) }
    fun rejectTool(toolCall: ToolCall, reason: String?) = pendingForTool(toolCall.id) { deny(it, reason) }

    private fun pendingForTool(toolCallId: String, action: (String) -> Unit) {
        backendScope.launch(worker) {
            pendingAll.values.firstOrNull { it.itemId != null && CodexTranscript.safeId(it.itemId) == toolCallId }?.let { action(it.key) }
        }
    }

    fun submitChoices(toolCall: ToolCall, responses: List<AskQuestionResponseItemDto>, expected: CodexPending? = null) {
        backendScope.launch(worker) {
            if (toolCall.interactionType == CodexTranscript.ASYNC_QUESTION) {
                answerAsyncQuestion(toolCall, responses)
                return@launch
            }
            val p = pendingAll.values.firstOrNull { it.isQuestion && CodexTranscript.questionToolId(it.key) == toolCall.id } ?: return@launch
            if (!matchesRequest(p, expected)) return@launch
            val questions = p.params.a("questions").orEmpty().mapNotNull { it.obj() }
            val answers = buildJsonObject {
                for ((index, r) in responses.withIndex()) {
                    if (r.skipped == true) continue
                    val q = if (expected != null) {
                        val id = toolCall.questionnaire?.questions?.getOrNull(index)?.id ?: return@launch
                        questions.singleOrNull { it.str("id") == id } ?: return@launch
                    } else questions.firstOrNull { (it.str("question") ?: it.str("header")) == r.question } ?: continue
                    val qid = q.str("id") ?: continue
                    val list = r.selectedOptionIds.orEmpty() + listOfNotNull(r.writeInResponse?.trim()?.takeIf { it.isNotBlank() })
                    put(qid, buildJsonObject { put("answers", JsonArray(list.map { JsonPrimitive(it) })) })
                }
            }
            answer(p, buildJsonObject { put("answers", answers) })
        }
    }

    fun cancelChoices(toolCall: ToolCall, expected: CodexPending? = null) {
        backendScope.launch(worker) {
            if (toolCall.interactionType == CodexTranscript.ASYNC_QUESTION) {
                answerAsyncQuestion(toolCall, null)
                return@launch
            }
            val p = pendingAll.values.firstOrNull { it.isQuestion && CodexTranscript.questionToolId(it.key) == toolCall.id } ?: return@launch
            if (!matchesRequest(p, expected)) return@launch
            answer(p, buildJsonObject { put("answers", JsonObject(emptyMap())) })
        }
    }

    // Async messages have no RPC request to resolve. Dismiss locally, or send the answers as user input.
    private suspend fun answerAsyncQuestion(call: ToolCall, responses: List<AskQuestionResponseItemDto>?) {
        val q = _asyncQuestion.value ?: return
        val id = q.threadId
        if (call != q.call || !isCurrentQuestion(q) || !answeringAsync.add(call.id)) return
        try {
            if (responses != null) {
                val text = asyncAnswerText(responses)
                if (text.isBlank()) return
                if (!sendAsyncAnswer(q, text)) {
                    _toasts.tryEmit(L.agent.codexChatBackend.codexDidNotTakeTheMessage)
                    return
                }
            }
            dismissedAsyncItems.addAll(q.itemIds)
            while (dismissedAsyncItems.size > 256) dismissedAsyncItems.remove(dismissedAsyncItems.first())
            if (attachedId == id) emitNow()
        } finally {
            answeringAsync.remove(call.id)
        }
    }

    private fun isCurrentQuestion(q: CodexTranscript.AsyncQuestion): Boolean =
        attachedId == q.threadId && isSelected(q.threadId) && store.currentConversation.value?.readOnly == false &&
            pendingAll.values.none { it.threadId == q.threadId } && transcript.asyncQuestion(dismissedAsyncItems) == q

    private suspend fun sendAsyncAnswer(q: CodexTranscript.AsyncQuestion, text: String): Boolean {
        val id = q.threadId
        if (transcript.isTurnActive) {
            if (transcript.activeTurnId != q.turnId) return false
            val result = steerTurn(QueueTurn(id, q.turnId), JsonArray(listOf(textInput(text))), "agm_" + UUID.randomUUID())
            if (result.isSuccess) return true
            // The turn can end during Submit. Only retry an explicit rejection, never an uncertain delivery.
            val error = result.exceptionOrNull() as? CodexRpcException ?: return false
            if (error.code != -32600 || error.message != "no active turn to steer" || !isCurrentQuestion(q)) return false
            if (transcript.isTurnActive && !reload(id, latestOnly = true)) return false
            if (transcript.isTurnActive || !isCurrentQuestion(q)) return false
        }
        // Use the normal turn path with its own empty attachment list. Leave the editor draft untouched.
        val delivery = QueueDelivery(PendingMessage(text, emptyList()), immediate = true)
        withContext(mainDispatcher) {
            if (isSelected(id) && _asyncQuestion.value == q) sendMessage(text, delivery)
            else delivery.rejected()
        }
        return delivery.result.await() == QueueDeliveryResult.ACCEPTED
    }

    // ------------------------------------------------------------------ queue

    private suspend fun refreshQueue(threadId: String) {
        val res = client.rpc("thread/queue/list", buildJsonObject { put("threadId", threadId) }).getOrNull() ?: return
        if (attachedId != threadId) return
        _queuedMessages.value = res.obj().a("data").orEmpty().mapNotNull { it.obj() }.mapNotNull { q ->
            val id = q.str("id") ?: return@mapNotNull null
            val parts = q.a("input").orEmpty().mapNotNull { it.obj() }
            QueuedMessage(
                id = id,
                text = parts.filter { it.str("type") == "text" }.joinToString("\n") { it.str("text").orEmpty() },
                attachmentCount = parts.count { it.str("type") != "text" }
            )
        }
    }

    private fun steerQueuedMessage(conv: Conversation, content: String, delivery: QueueDelivery, turn: QueueTurn) {
        backendScope.launch(worker) {
            fun isCurrentTurn() = turn.chat == conv.id && attachedId == turn.chat && isSelected(turn.chat) &&
                transcript.isTurnActive && transcript.activeTurnId == turn.id &&
                pendingAll.values.none { it.threadId == turn.chat } && queuedMessages.value.isEmpty()

            if (!isCurrentTurn()) {
                delivery.defer()
                return@launch
            }
            val notes = mutableListOf<String>()
            val inputs = mutableListOf<JsonObject>()
            val workspace = workspacePath(conv).orEmpty()
            for (attachment in delivery.message.attachments) {
                if (delivery.result.isCompleted) return@launch
                if (!attachmentInput(attachment, workspace, inputs, notes)) {
                    delivery.rejected()
                    return@launch
                }
            }
            if (delivery.result.isCompleted) return@launch
            if (!isCurrentTurn()) {
                delivery.defer()
                return@launch
            }
            val text = (listOf(content.trim()) + notes).filter { it.isNotBlank() }.joinToString("\n\n")
            val input = JsonArray(listOf(textInput(text.ifBlank { "See the attached file." })) + inputs)
            steerTurn(turn, input, "agm_${delivery.message.id}")
                .onSuccess { delivery.accepted() }
                .onFailure { delivery.rejected() }
        }
    }

    private suspend fun steerTurn(turn: QueueTurn, input: JsonArray, clientId: String?) =
        client.rpc("turn/steer", buildJsonObject {
            put("threadId", turn.chat)
            put("expectedTurnId", turn.id)
            put("input", input)
            clientId?.let { put("clientUserMessageId", it) }
        })

    /** "Send now": the queued message joins the running turn (Codex reads it at its next step) instead of waiting. */
    fun sendQueuedNow(id: String) {
        backendScope.launch(worker) {
            val tid = attachedId ?: return@launch
            val turnId = transcript.activeTurnId
            if (turnId == null) {
                client.rpc("thread/queue/start", buildJsonObject { put("threadId", tid); put("queuedSubmissionId", id) })
                return@launch
            }
            val item = client.rpc("thread/queue/list", buildJsonObject { put("threadId", tid) }).getOrNull()
                .obj().a("data").orEmpty().mapNotNull { it.obj() }.firstOrNull { it.str("id") == id } ?: return@launch
            client.rpc("thread/queue/delete", buildJsonObject { put("threadId", tid); put("queuedSubmissionId", id) })
            steerTurn(QueueTurn(tid, turnId), item.a("input") ?: JsonArray(emptyList()), item.str("clientUserMessageId")).onFailure {
                // the turn ended meanwhile: queue it again so it runs next
                client.rpc("thread/queue/add", buildJsonObject {
                    put("threadId", tid); put("input", item.a("input") ?: JsonArray(emptyList()))
                    put("clientUserMessageId", item.str("clientUserMessageId") ?: ("agm_" + UUID.randomUUID()))
                })
            }
            refreshQueue(tid)
        }
    }

    fun deleteQueued(id: String) {
        backendScope.launch(worker) {
            val tid = attachedId ?: return@launch
            client.rpc("thread/queue/delete", buildJsonObject { put("threadId", tid); put("queuedSubmissionId", id) })
                .onFailure { _toasts.tryEmit("Could not remove the message: ${it.message}") }
            refreshQueue(tid)
        }
    }

    // ------------------------------------------------------------------ events

    private suspend fun handleFrame(f: JsonObject) {
        when (f.str("type")) {
            "bridge_state" -> {
                val st = f.o("state")
                commandsConnected = st.bool("running") != false && f.str("event") != "exited"
                pendingAll.clear()
                st.a("pending").orEmpty().mapNotNull { it.obj() }.forEach { r ->
                    val key = r.str("key") ?: return@forEach
                    pendingAll[key] = pendingOf(key, r.str("method").orEmpty(), r.o("params") ?: JsonObject(emptyMap()))
                }
                val next = st.long("next_seq") ?: 0L
                val bufStart = st.long("buffer_start") ?: 0L
                when (f.str("event")) {
                    "attached" -> {
                        val missed = eventsCursor.attached(bufStart, next)
                        if (missed) resync()
                        if (_state.value != CodexState.READY) backendScope.launch { refreshStatus() }
                    }
                    "exited" -> {
                        commands.value = emptyList()
                        shadows.clear()
                        transcript.settleAll()
                        // every running turn ended with the process
                        running.clear()
                        publishConversations()
                        attachedId?.takeIf { it in created && transcript.isTurnActive }?.let { reload(it) }
                        f.str("error")?.takeIf { it.isNotBlank() }?.let { _toasts.tryEmit("Codex stopped: ${it.take(160)}") }
                    }
                }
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
                    if (skipQuestions && p.isQuestion && p.threadId == attachedId) {
                        client.reply(key, buildJsonObject { put("answers", JsonObject(emptyMap())) })
                        return
                    }
                    pendingAll[key] = p
                    if (p.threadId == attachedId) emitNow()
                } else {
                    handleNotification(method, params, key)
                }
            }
        }
    }

    private fun pendingOf(key: String, method: String, params: JsonObject) = CodexPending(
        key = key, method = method, params = params,
        threadId = params.str("threadId") ?: params.str("conversationId"),
        turnId = params.str("turnId"),
        itemId = params.str("itemId") ?: params.str("callId")
    )

    private suspend fun handleNotification(method: String, p: JsonObject, key: String?) {
        val tid = p.str("threadId") ?: p.o("thread").str("id")
        // a hidden thread that only makes a title: its reply is the title, nothing of it shows anywhere
        if (tid != null && titleRuns.containsKey(tid)) {
            if (method == "item/completed" && p.o("item").str("type") == "agentMessage") p.o("item").str("text")?.let { titleAnswers[tid] = it }
            if (method == "turn/completed") titleRuns[tid]?.complete(titleAnswers.remove(tid))
            return
        }
        when (method) {
            "serverRequest/resolved" -> if (key != null) {
                val expired = pendingAll.remove(key)
                if (expired != null && expired.threadId == attachedId) {
                    if (host.durableComposer) _toasts.tryEmit(L.desktopCodex.expired)
                    emitNow()
                }
            }
            "thread/status/changed" -> if (tid != null) {
                val active = p.o("status").str("type") == "active"
                if (if (active) running.add(tid) else running.remove(tid)) publishConversations()
                if (!active && tid == attachedId && transcript.isTurnActive && p.o("status").str("type") == "idle") {
                    transcript.settleAll()
                    emitSoon()
                }
            }
            "thread/started", "thread/archived", "thread/unarchived", "thread/deleted" -> scheduleRefresh()
            "skills/changed" -> refreshSkills(force = false)
            "thread/name/updated" -> if (tid != null) p.str("threadName")?.let { applyTitle(tid, it) }
            "account/rateLimits/updated" -> limitsOf(p.o("rateLimits"))?.let { _rateLimits.value = it }
            "account/updated" -> backendScope.launch { refreshAccount() }
            "account/login/completed" -> {
                if (_login.value?.loginId == p.str("loginId")) _login.value = null
                if (p.str("success") == "true") {
                    _toasts.tryEmit("Signed in to Codex")
                    backendScope.launch { refreshAccount(); refreshModels(); refreshThreads() }
                } else p.str("error")?.takeIf { it != "Login was not completed" }?.let { _toasts.tryEmit("Codex sign-in failed: $it") }
            }
            "thread/queue/changed" -> if (tid != null && tid == attachedId) refreshQueue(tid)
            "model/rerouted" -> if (tid == attachedId) _toasts.tryEmit("Codex switched from ${p.str("fromModel")} to ${p.str("toModel")}")
        }
        if (tid != null && method == "turn/completed") {
            val turn = p.o("turn")
            store.onTurnEnded(kind, tid, turn.str("status") == "failed" || turn.o("error") != null, turn.str("status") == "interrupted")
        }
        if (tid != null && tid != attachedId) {
            // a reply running in a chat that is not on screen: keep its live copy current
            if (method == "turn/started" && tid in sentTo && shadows.size < MAX_SHADOWS) shadows.getOrPut(tid) { CodexTranscript(tid, host) }
            shadows[tid]?.let { sh ->
                sh.apply(method, p)
                val idle = method == "thread/status/changed" && p.o("status").str("type") != "active"
                if (method == "turn/completed" || idle) shadows.remove(tid)
            }
            return
        }
        if (tid == null) return
        when (method) {
            "turn/started" -> { turnStartedAt = System.nanoTime(); _notice.value = null }
            "error" -> if (p.str("willRetry") == "true") _notice.value = L.agent.codexChatBackend.reconnectingO(p.o("error").str("message").orEmpty().take(140))
        }
        val changed = transcript.apply(method, p)
        if (method == "turn/started") publishQueueTurn(tid)
        if (method == "turn/completed") {
            _notice.value = null
            emitNow()
            requestTitleOnce(tid)
            onTurnFinished()
            // the plan's usage after each reply (like Claude's and Antigravity's)
            refreshRateLimitsSoon()
            // the stored chat is the reference (final items): load it again once the turn is over
            val id = tid
            backendScope.launch(worker) {
                delay(500)
                if (attachedId == id && !transcript.isTurnActive) reload(id, latestOnly = true)
                scheduleRefresh()
            }
            return
        }
        if (changed) emitSoon()
    }

    /** Every model Codex offers, hidden ones included (the title model can be hidden). */
    @Volatile private var allModelIds: Set<String> = emptySet()
    /** Hidden title threads: their reply ends here. */
    private val titleRuns = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.CompletableDeferred<String?>>()
    private val titleAnswers = java.util.concurrent.ConcurrentHashMap<String, String>()
    /** Chats already asked for a title in this run of the app. */
    private val titleAsked = java.util.Collections.synchronizedSet(HashSet<String>())

    /**
     * Codex's app-server never names a chat: its own terminal app does, after the first message, by running one turn in
     * a hidden read-only thread (its small title model at low effort when the plan has it) and saving the answer with
     * `thread/name/set`. The same here, once, after the first reply of a new chat. The hidden thread gets no chat
     * history: only the title instructions and the first message (plus the tool text every Codex thread carries).
     */
    private fun requestTitleOnce(threadId: String) {
        if (threadId !in createdSnapshot()) return
        val prompts = transcript.prompts()
        if (prompts.size != 1 || !titleAsked.add(threadId)) return
        val raw = prompts.first()
        val typed = PromptText.cleanTitle(raw).trim()
        val files = AttachedFileBlocks.parse(raw).map { it.path.substringAfterLast('/') }
        val subject = listOfNotNull(
            typed.takeIf { it.isNotBlank() },
            files.takeIf { it.isNotEmpty() }?.let { "Attached files: " + it.joinToString(", ") }
        ).joinToString("\n")
        if (subject.isBlank()) return
        val model = if (TITLE_MODEL in allModelIds && _account.value != null) TITLE_MODEL else _selectedModelId.value
        backendScope.launch {
            // like Codex's own app: no MCP servers for the hidden thread (nothing to start, nothing it could call)
            val mcp = mcpServerNames().getOrDefault(emptySet())
            val temp = client.rpc("thread/start", buildJsonObject {
                if (model.isNotBlank()) put("model", model)
                put("sandbox", "read-only")
                put("approvalPolicy", "never")
                put("ephemeral", true)
                // as small as app-server allows (measured ~8.3k input tokens instead of ~12k): no environments, extra
                // tools or workspace roots (like Codex's own app), and a one-line base prompt instead of the coding one
                put("environments", JsonArray(emptyList()))
                put("dynamicTools", JsonArray(emptyList()))
                put("runtimeWorkspaceRoots", JsonArray(emptyList()))
                put("selectedCapabilityRoots", JsonArray(emptyList()))
                put("baseInstructions", "You write short titles for chats. Follow the user's instructions exactly.")
                if (mcp.isNotEmpty()) put("config", buildJsonObject {
                    put("mcp_servers", buildJsonObject { mcp.forEach { name -> put(name, buildJsonObject { put("enabled", false) }) } })
                })
            }).getOrNull().obj().o("thread").str("id") ?: return@launch
            val done = kotlinx.coroutines.CompletableDeferred<String?>()
            titleRuns[temp] = done
            try {
                val prompt = titlePrompt(subject)
                val started = client.rpc("turn/start", buildJsonObject {
                    put("threadId", temp)
                    put("input", JsonArray(listOf(textInput(prompt))))
                    put("outputSchema", TITLE_SCHEMA)
                    pickTitleEffort(model, modelEfforts[model].orEmpty())?.let { put("effort", it) }
                })
                if (started.isFailure) return@launch
                val answer = kotlinx.coroutines.withTimeoutOrNull(90_000) { done.await() } ?: return@launch
                val title = runCatching { CodexJson.parseToJsonElement(answer).obj().str("title") }.getOrNull()
                    ?.let { PromptText.cleanTitle(it).trim().take(60) }
                    ?.takeIf { it.isNotBlank() } ?: return@launch
                client.rpc("thread/name/set", buildJsonObject { put("threadId", threadId); put("name", title) })
                    .onSuccess { backendScope.launch(worker) { applyTitle(threadId, title) } }
            } finally {
                titleRuns.remove(temp)
                titleAnswers.remove(temp)
                client.rpc("thread/unsubscribe", buildJsonObject { put("threadId", temp) })
            }
        }
    }

    /** Codex's own title instructions (its terminal app), at most 960 bytes in all. */
    private fun titlePrompt(subject: String): String {
        val prefix = "Generate a concise, single-line task title of at most 36 characters and under five words where possible. " +
            "Start with an imperative verb. Capitalize only the first word unless the user's language, proper nouns, acronyms, " +
            "or code terms require otherwise. Preserve ticket references exactly. Write in the user's language. " +
            "Do not use quotes, markdown, or trailing punctuation. Do not answer the request.\n\nUser prompt:\n"
        val room = 960 - prefix.toByteArray().size
        val sb = StringBuilder()
        var used = 0
        for (ch in subject.trim()) {
            val n = ch.toString().toByteArray().size
            if (used + n > room) break
            sb.append(ch)
            used += n
        }
        return prefix + sb
    }

    private fun applyTitle(id: String, title: String) {
        lastServerList = lastServerList.map { if (it.id == id) it.copy(title = title) else it }
        localConversations[id]?.let { localConversations[id] = it.copy(title = title) }
        publishConversations()
        updateSelectedChat(id) { it.copy(title = title) }
    }

    private fun updateSelectedChat(id: String, update: (Conversation) -> Conversation) {
        store.currentConversation.update { chat ->
            if (chat?.id == id && chat.agent == kind) update(chat) else chat
        }
    }

    private fun isSelected(id: String): Boolean = wantedId == id &&
        store.currentConversation.value?.let { it.id == id && it.agent == kind } == true

    /** Everything that may have been missed while the event stream was down (on [worker]). */
    private suspend fun resync() {
        scheduleRefresh()
        attachedId?.takeIf { it in createdSnapshot() }?.let { reload(it, latestOnly = true) }
    }

    private fun scheduleRefresh() {
        if (refreshJob?.isActive == true) return
        refreshJob = backendScope.launch {
            delay(700)
            refreshThreads()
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
        if (!isSelected(id)) return
        if (loadingHistory) return
        val mine = pendingAll.values.filter { it.threadId == id }
        val awaiting = mine.filter { !it.isQuestion }.mapNotNull { it.itemId }.toSet()
        commands.value = transcript.runningCommands(awaiting).map {
            if (commandsConnected) it else it.copy(state = CommandState.UNCONFIRMED)
        }
        val question = mine.firstOrNull { it.isQuestion }?.let { q ->
            CodexTranscript.Question(q.key, q.turnId, q.params.a("questions").orEmpty().mapNotNull { it.obj() })
        }
        val messages = if (!host.perfEnabled) transcript.toChatMessages(id, awaiting, question)
        else {
            val t = System.nanoTime()
            transcript.toChatMessages(id, awaiting, question).also { host.perfEmitted(System.nanoTime() - t, it.size) }
        }
        if (!isSelected(id)) return
        _messages.value = messages
        if (host.supportsAsyncQuestions && !skipQuestions) {
            _asyncQuestion.value = transcript.asyncQuestion(dismissedAsyncItems)
        }
        if (host.durableComposer) {
            pendingQuestion.value = mine.firstOrNull { it.isQuestion }
            activeTurn.value = transcript.activeTurnId?.let { QueueTurn(id, it) }
        }
        _pendingApprovals.value = mine.filter { !it.isQuestion }
        _isStreaming.value = transcript.isTurnActive
        publishQueueTurn(id)
        _lastPlan.value = if (transcript.isTurnActive) null else transcript.lastPlan
    }

    /** Leaves plan mode and asks Codex to carry out the plan it proposed. */
    fun implementPlan() {
        setPlanMode(false)
        _lastPlan.value = null
        sendMessage("Implement the plan.")
    }

    // ------------------------------------------------------------------ helpers

    private fun textInput(text: String) = buildJsonObject {
        put("type", "text"); put("text", text); put("text_elements", JsonArray(emptyList()))
    }

    private fun defaultWorkspaceUri(): String {
        val path = host.defaultWorkspacePath().orEmpty()
        return if (path.isBlank()) "" else if (path.startsWith("file://")) path else "file://$path"
    }

    private fun workspacePath(conv: Conversation): String? = conv.workspaceUri.removePrefix("file://").takeIf { it.startsWith("/") }

    companion object {
        /** Target bytes for the first window and each [loadOlder] increment. */
        private const val PAGE_BYTES = 400_000
        /** Turns asked in the first `thread/turns/list` call of a load (then twice as many each call, up to [TURN_PAGE]). */
        private const val FIRST_TURNS = 3
        private const val TURN_PAGE = 30
        /** Messages of the open chat above which [trimToNewest] goes back to its newest turns. */
        private const val TRIM_MESSAGES = 80
        private const val TAG = "CodexBackend"
        /** Live copies kept of chats replying while not on screen. */
        private const val MAX_SHADOWS = 12

        /** The small model Codex's own app names chats with (when the plan offers it; else the chat's model). */
        private const val TITLE_MODEL = "gpt-5.6-luna"
        /** Lowest effort tried first when naming a chat with a model other than [TITLE_MODEL]. */
        private val TITLE_EFFORT_ORDER = listOf("none", "minimal", "low", "medium")

        internal fun asyncAnswerText(responses: List<AskQuestionResponseItemDto>): String =
            responses.mapNotNull { r ->
                if (r.skipped == true) return@mapNotNull null
                val answer = r.writeInResponse?.trim()?.takeIf { it.isNotEmpty() }
                    ?: r.selectedOptionIds.orEmpty().joinToString(", ").takeIf { it.isNotBlank() }
                    ?: return@mapNotNull null
                "• ${r.question} — $answer"
            }.joinToString("\n")

        internal fun buildCollaborationMode(model: String, effort: String, planMode: Boolean): JsonObject = buildJsonObject {
            put("mode", if (planMode) "plan" else "default")
            put("settings", buildJsonObject {
                put("model", model)
                put("reasoning_effort", effort.takeIf { it.isNotBlank() }?.let { JsonPrimitive(it) } ?: JsonNull)
                put("developer_instructions", JsonNull)
            })
        }

        internal fun pickTitleEffort(model: String, supportedEfforts: List<String>): String? =
            if (model == TITLE_MODEL) "low"
            else TITLE_EFFORT_ORDER.firstOrNull { it in supportedEfforts } ?: supportedEfforts.firstOrNull()
        /** One title of at most 36 characters, as Codex's own app asks for it. */
        private val TITLE_SCHEMA = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("title", buildJsonObject { put("type", "string"); put("minLength", 1); put("maxLength", 36) })
            })
            put("required", JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive("title"))))
            put("additionalProperties", false)
        }

        /** Codex's own commands in the "/" menu of a Codex chat. */
        internal val SESSION_COMMANDS = setOf("/fork", "/stop", "/compact", "/review")
        val BUILTIN_COMMANDS get() = listOf(
            ai.antigem.data.remote.SlashCommandItem("compact", "/compact", L.agent.codexChatBackend.summarizeTheChatSoFarTo, "command"),
            ai.antigem.data.remote.SlashCommandItem("review", "/review", L.agent.codexChatBackend.reviewTheUncommittedChangesOrReview, "command"),
            ai.antigem.data.remote.SlashCommandItem("plan", "/plan", L.agent.codexChatBackend.planModePlanBeforeChangingAnything, "command"),
            ai.antigem.data.remote.SlashCommandItem("fork", "/fork", L.agent.codexChatBackend.copyThisChatIntoANew, "command"),
            ai.antigem.data.remote.SlashCommandItem("model", "/model", L.agent.codexChatBackend.pickTheModel, "app"),
            ai.antigem.data.remote.SlashCommandItem("status", "/status", L.agent.codexChatBackend.accountUsageLimitsAndSettings, "app"),
            ai.antigem.data.remote.SlashCommandItem("mcp", "/mcp", L.agent.codexChatBackend.mcpServersCodexCanUse, "app"),
            ai.antigem.data.remote.SlashCommandItem("new", "/new", L.agent.codexChatBackend.startANewCodexChat, "app")
        )
    }
}
