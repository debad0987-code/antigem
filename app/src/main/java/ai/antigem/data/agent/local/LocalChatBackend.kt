package ai.antigem.data.agent.local

import android.app.Application
import android.util.Log
import ai.antigem.data.agent.queue.QueueDelivery
import ai.antigem.data.agent.queue.PendingMessage
import ai.antigem.data.agent.queue.QueueTurn
import ai.antigem.data.agent.AgentChatBackend
import ai.antigem.data.agent.ChatSessionStore
import ai.antigem.data.localllm.LocalLlmBridgeClient
import ai.antigem.data.localllm.LocalLlmEngine
import ai.antigem.data.localllm.LocalLlmModel
import ai.antigem.data.localllm.LocalLlm
import ai.antigem.data.localllm.LocalLlmStatus
import ai.antigem.data.remote.AntiGemGuide
import ai.antigem.domain.model.AgentKind
import ai.antigem.domain.model.AiModel
import ai.antigem.domain.model.ChatMessage
import ai.antigem.domain.model.Conversation
import ai.antigem.domain.model.MessageRole
import ai.antigem.domain.model.TokenUsage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import ai.antigem.i18n.L

/** Where the Local agent stands. */
enum class LocalState(private val labelText: () -> String) {
    CHECKING({ L.agent.localChatBackend.checking }),
    READY({ L.agent.localChatBackend.ready }),
    /** The server is not this phone's Termux: the models (downloaded by it) are not reachable. */
    UNAVAILABLE({ L.agent.localChatBackend.termuxModeOnly }),
    OFFLINE({ L.agent.localChatBackend.serverOffline }),
    NO_RUNTIME({ L.agent.localChatBackend.runtimeNotDownloaded }),
    NO_MODEL({ L.agent.localChatBackend.noModelDownloaded });

    val label: String get() = labelText()
}

/**
 * The Local agent: plain chat with an on-device model (LiteRT-LM on the phone's GPU, see LocalLlmEngine). No tools,
 * no automatic app context or memory. Explicit /antigem requests include offline guide excerpts. Chats are kept on the phone
 * (LocalChatStore). When a chat fills the model's context, older messages are summarized ("compacted") by the model
 * itself, by hand or automatically.
 *
 * The bridge only provides the files (runtime and models, Settings → On-device); everything else runs here.
 */
class LocalChatBackend(
    private val application: Application,
    private val backendScope: CoroutineScope,
    private val store: ChatSessionStore,
    val prefs: LocalAgentPreferences = LocalAgentPreferences.get(application)
) : AgentChatBackend {

    override val kind = AgentKind.LOCAL

    private val chats = LocalChatStore(application)
    private val bridge = LocalLlmBridgeClient()

    private val _conversations = MutableStateFlow<List<Conversation>>(emptyList())
    override val conversations: StateFlow<List<Conversation>> = _conversations.asStateFlow()
    override val currentConversation: StateFlow<Conversation?> = store.currentConversation.asStateFlow()
    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    override val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()
    private val _isStreaming = MutableStateFlow(false)
    override val isStreaming: StateFlow<Boolean> = _isStreaming.asStateFlow()
    private val _queueTurn = MutableStateFlow<QueueTurn?>(null)
    override val queueTurn: StateFlow<QueueTurn?> = _queueTurn.asStateFlow()
    private val _isLoadingConversation = MutableStateFlow(false)
    override val isLoadingConversation: StateFlow<Boolean> = _isLoadingConversation.asStateFlow()
    private val _conversationError = MutableStateFlow<String?>(null)
    override val conversationError: StateFlow<String?> = _conversationError.asStateFlow()

    private val _state = MutableStateFlow(LocalState.CHECKING)
    val state: StateFlow<LocalState> = _state.asStateFlow()
    private val _status = MutableStateFlow<LocalLlmStatus?>(null)
    /** The bridge's runtime and model list (downloaded or not). */
    val status: StateFlow<LocalLlmStatus?> = _status.asStateFlow()
    private val _availableModels = MutableStateFlow<List<AiModel>>(emptyList())
    /** The downloaded models, for the model picker. */
    val availableModels: StateFlow<List<AiModel>> = _availableModels.asStateFlow()
    private val _selectedModelId = MutableStateFlow(prefs.model.value)
    val selectedModelId: StateFlow<String> = _selectedModelId.asStateFlow()
    private val _isRefreshingModels = MutableStateFlow(false)
    val isRefreshingModels: StateFlow<Boolean> = _isRefreshingModels.asStateFlow()

    private val _contextUsed = MutableStateFlow(0)
    /** Tokens the open chat takes in the model's context (after the last answer, or an estimate). */
    val contextUsed: StateFlow<Int> = _contextUsed.asStateFlow()
    private val _notice = MutableStateFlow<String?>(null)
    /** What the agent is doing besides answering ("Compacting the chat…"). */
    val notice: StateFlow<String?> = _notice.asStateFlow()

    /** The open chat as saved (null: a new chat, nothing sent yet). */
    private var chat: LocalChat? = null
    /** The chat the screen shows; a turn that finishes in another chat only saves. */
    @Volatile private var openId: String? = null
    private var turnJob: Job? = null
    private val turnLock = Mutex()
    /** The answer being written: shown while it streams (only in its own chat). */
    @Volatile private var live: ChatMessage? = null
    /** The chat whose answer (or compaction) is running; the engine does one at a time. */
    @Volatile private var streamingId: String? = null

    /** "Working" (Stop button, spinner) only for the chat on screen, like the other agents. */
    internal val engineBusy = MutableStateFlow(false)
    private fun syncStreaming() {
        engineBusy.value = streamingId != null
        _isStreaming.value = streamingId != null && streamingId == openId
    }

    fun selectedModel(): LocalLlmModel? = _status.value?.models?.firstOrNull { it.id == _selectedModelId.value && it.installed }

    // ------------------------------------------------------------------ lifecycle

    fun start() {
        reloadList()
        refreshModels()
    }

    fun stop() {
        stopStreaming()
    }

    /** Leaves the chat on screen (another agent's chat opens). */
    fun detach() {
        openId = null
        chat = null
        syncStreaming()
        _isLoadingConversation.value = false
        _messages.value = emptyList()
        _conversationError.value = null
        _notice.value = null
    }

    private fun reloadList() {
        backendScope.launch(Dispatchers.IO) {
            _conversations.value = chats.list().map { it.toConversation() }
        }
    }

    private fun LocalChat.toConversation() = Conversation(
        id = id, title = title, modelId = modelId, sessionId = id, createdAt = createdAt, updatedAt = updatedAt,
        agent = AgentKind.LOCAL, archived = archived
    )

    /** Asks the bridge which models are downloaded. */
    fun refreshModels() {
        backendScope.launch(Dispatchers.IO) {
            if (!LocalLlm.availableHere(application)) {
                _state.value = LocalState.UNAVAILABLE
                return@launch
            }
            _isRefreshingModels.value = true
            bridge.status()
                .onSuccess { s ->
                    _status.value = s
                    val installed = s.models.filter { it.installed }
                    _availableModels.value = installed.map { m ->
                        AiModel(
                            id = m.id, displayName = m.name, description = m.description.orEmpty(),
                            supportsThinking = m.thinking, supportsImages = m.images, contextLimit = m.context
                        )
                    }
                    if (installed.none { it.id == _selectedModelId.value }) {
                        (installed.firstOrNull { it.id == prefs.model.value } ?: installed.firstOrNull())?.let { _selectedModelId.value = it.id }
                    }
                    _state.value = when {
                        !s.runtime.installed -> LocalState.NO_RUNTIME
                        installed.isEmpty() -> LocalState.NO_MODEL
                        else -> LocalState.READY
                    }
                }
                .onFailure {
                    if (_status.value == null) _state.value = LocalState.OFFLINE
                    Log.w(TAG, "status failed: ${it.message}")
                }
            _isRefreshingModels.value = false
        }
    }

    // ------------------------------------------------------------------ chats

    override fun startNewChat(draft: Conversation?) {
        val id = draft?.id ?: NEW_PREFIX + UUID.randomUUID()
        chat = null
        openId = id
        _selectedModelId.value = draft?.modelId?.takeIf { it.isNotBlank() } ?: prefs.model.value.takeIf { p -> _availableModels.value.any { it.id == p } }
            ?: _availableModels.value.firstOrNull()?.id ?: _selectedModelId.value
        store.currentConversation.value = draft ?: Conversation(id = id, title = "New Chat", modelId = _selectedModelId.value, sessionId = id, agent = AgentKind.LOCAL)
        syncStreaming()
        _isLoadingConversation.value = false
        _messages.value = emptyList()
        _contextUsed.value = 0
        _conversationError.value = null
        _notice.value = null
        if (_status.value == null) refreshModels()
    }

    override fun selectConversation(id: String) {
        // the chat on screen changes now: never the previous chat's messages while this one loads
        openId = id
        chat = null
        _messages.value = emptyList()
        _contextUsed.value = 0
        _conversationError.value = null
        _notice.value = null
        _isLoadingConversation.value = true
        _conversations.value.find { it.id == id }?.let { conv ->
            store.currentConversation.value = conv
            if (conv.modelId.isNotBlank()) _selectedModelId.value = conv.modelId
        }
        syncStreaming()
        backendScope.launch(Dispatchers.IO) {
            ai.antigem.ui.chat.ChatPerf.mark("request", "read file", id)
            val c = chats.load(id)
            ai.antigem.ui.chat.ChatPerf.mark("history applied", "read + decoded, messages=${c?.messages?.size}", id)
            if (openId != id) return@launch
            if (c == null) {
                startNewChat()
                return@launch
            }
            chat = c
            store.currentConversation.value = c.toConversation()
            if (c.modelId.isNotBlank()) _selectedModelId.value = c.modelId
            _contextUsed.value = c.lastTokens.takeIf { it > 0 } ?: estimate(c)
            emit()
            _isLoadingConversation.value = false
        }
    }

    override fun deleteConversation(id: String) {
        backendScope.launch(Dispatchers.IO) {
            chats.delete(id)
            LocalLlmEngine.forget(id)
            reloadList()
        }
        if (openId == id) startNewChat()
    }

    override fun forkConversation(id: String) {
        backendScope.launch(Dispatchers.IO) {
            val src = chats.load(id) ?: return@launch
            // its own copies of the images: deleting one chat never takes the other's
            val messages = src.messages.map { m ->
                if (m.images.isEmpty()) m else m.copy(images = m.images.mapNotNull { p -> runCatching { java.io.File(p).readBytes() }.getOrNull()?.let { chats.saveImage(it) } })
            }
            val copy = src.copy(id = CHAT_PREFIX + UUID.randomUUID(), title = src.title + " (fork)", createdAt = now(), updatedAt = now(), messages = messages)
            chats.save(copy)
            reloadList()
            selectConversation(copy.id)
        }
    }

    fun renameConversation(id: String, title: String) = edit(id) { it.copy(title = title) }

    fun setArchived(id: String, archived: Boolean) = edit(id) { it.copy(archived = archived) }

    private fun edit(id: String, change: (LocalChat) -> LocalChat) {
        backendScope.launch(Dispatchers.IO) {
            val c = (if (chat?.id == id) chat else chats.load(id)) ?: return@launch
            val changed = change(c)
            chats.save(changed)
            if (chat?.id == id) {
                chat = changed
                store.currentConversation.value = changed.toConversation()
            }
            reloadList()
        }
    }

    /** Messages of a chat that is not open (sidebar export / share). */
    suspend fun loadMessages(id: String): List<ChatMessage> = chats.load(id)?.messages?.map { it.toChatMessage(id) }.orEmpty()

    fun selectModel(modelId: String) {
        _selectedModelId.value = modelId
        prefs.setModel(modelId)
        val c = chat
        if (c != null) {
            chat = c.copy(modelId = modelId)
            backendScope.launch(Dispatchers.IO) { chats.save(chat!!); reloadList() }
            store.currentConversation.value = chat!!.toConversation()
        } else {
            store.currentConversation.value?.takeIf { it.agent == AgentKind.LOCAL }?.let { store.currentConversation.value = it.copy(modelId = modelId) }
        }
        selectedModel()?.let { warmUp(it) }
    }

    /** The context size of the open chat's model (the bridge keeps it per model; the next answer reloads the model). */
    fun setContextSize(tokens: Int) {
        val id = _selectedModelId.value
        backendScope.launch(Dispatchers.IO) {
            bridge.setContext(id, tokens).onFailure { _conversationError.value = L.agent.localChatBackend.couldNotChangeTheContextMessage(it.message) }
            refreshModels()
        }
    }

    /** Frees [modelId]'s memory (or stops it loading). */
    fun unloadModel(modelId: String) {
        _status.value?.models?.firstOrNull { it.id == modelId }?.path?.let { LocalLlmEngine.unload(it) }
    }

    private fun warmUp(m: LocalLlmModel) {
        val s = _status.value ?: return
        val rt = s.runtime.path ?: return
        LocalLlmEngine.warmUp(LocalLlmEngine.Request(m, rt, s.backend, "", emptyList(), null, null, null))
    }

    // ------------------------------------------------------------------ sending

    override fun sendMessage(content: String, delivery: QueueDelivery?) {
        val text = content.trim()
        val attachments = delivery?.message?.attachments ?: store.attachments.value
        if (text.isEmpty() && attachments.isEmpty()) return
        if (streamingId != null) {
            delivery?.rejected()
            _conversationError.value = if (streamingId == openId) L.agent.localChatBackend.waitForTheAnswerToFinish
                else L.agent.localChatBackend.anotherOnDeviceChatIsStill
            return
        }
        // what the model can take: text, and images when it sees them; audio and other files never (the attachments
        // stay in the box, so nothing is lost)
        val model = selectedModel()
        val images = attachments.filter { it.isImage }
        val problem = when {
            attachments.any { it.isAudio } -> L.agent.localChatBackend.onDeviceChatsCantTakeAudio
            attachments.any { !it.isImage } -> L.agent.localChatBackend.onDeviceChatsReadTextAnd
            images.isNotEmpty() && model != null && !model.images -> L.agent.localChatBackend.nameCantSeeImagesPickA(model.name)
            else -> null
        }
        if (problem != null) {
            delivery?.rejected()
            _conversationError.value = problem
            return
        }
        val conv = store.currentConversation.value?.takeIf { it.agent == AgentKind.LOCAL } ?: return
        if (delivery == null) store.attachments.value = emptyList()
        val base = chat ?: LocalChat(
            id = if (conv.id.startsWith(NEW_PREFIX)) CHAT_PREFIX + conv.id.removePrefix(NEW_PREFIX) else conv.id,
            title = text.lineSequence().firstOrNull()?.take(48)?.takeIf { it.isNotBlank() } ?: L.agent.localChatBackend.image,
            modelId = _selectedModelId.value
        )
        val withUser = base.copy(
            messages = base.messages + LocalMessage(id = UUID.randomUUID().toString(), role = "user", content = text),
            updatedAt = now(), modelId = _selectedModelId.value
        )
        runTurn(withUser, images, delivery)
    }

    /** The bytes of an attached image: its shrunk copy, the file, or the picked content. */
    private fun imageBytes(a: ai.antigem.domain.model.ChatAttachment): ByteArray? =
        a.base64?.takeIf { it.isNotBlank() }?.let { runCatching { android.util.Base64.decode(it.substringAfter("base64,"), android.util.Base64.DEFAULT) }.getOrNull() }
            ?: java.io.File(a.path).takeIf { a.path.isNotBlank() && it.isFile }?.readBytes()
            ?: a.localUri?.let { u -> runCatching { application.contentResolver.openInputStream(android.net.Uri.parse(u))?.use { it.readBytes() } }.getOrNull() }

    /** Writes the answer to the last user message again (the old answer and anything after it go). */
    fun regenerate(messageId: String) {
        val c = chat ?: return
        if (streamingId != null) return
        val i = c.messages.indexOfFirst { it.id == messageId }
        if (i < 0 || i <= c.summaryIndex) return
        // an assistant message: drop it and what follows; a user message: keep it and answer it again
        val cut = if (c.messages[i].role == "assistant") i else i + 1
        val kept = c.messages.take(cut)
        if (kept.lastOrNull()?.role != "user") return
        runTurn(c.copy(messages = kept, updatedAt = now()))
    }

    /** Takes back a sent message and what came after it; its text goes back to the input box. */
    fun editMessage(messageId: String, onRestored: (String) -> Unit) {
        val c = chat ?: return
        if (streamingId != null) return
        val i = c.messages.indexOfFirst { it.id == messageId && it.role == "user" }
        if (i < 0 || i <= c.summaryIndex) return
        val text = c.messages[i].content
        val changed = c.copy(messages = c.messages.take(i), updatedAt = now())
        chat = changed
        backendScope.launch(Dispatchers.IO) { chats.save(changed); reloadList() }
        _contextUsed.value = estimate(changed)
        emit()
        onRestored(text)
    }

    override suspend fun interruptForQueue(turn: QueueTurn, message: PendingMessage): Boolean {
        if (openId != turn.chat || store.currentConversation.value?.id != turn.chat ||
            _queueTurn.value != turn || streamingId != turn.chat) return false
        if (message.attachments.any { !it.isImage } ||
            (message.attachments.isNotEmpty() && selectedModel()?.images != true)) return false
        val job = turnJob ?: return false
        // Cancellation during image preparation or model loading can precede the native call.
        // Keep this tied to the same job so a later generation can never be cancelled here.
        while (job.isActive && _queueTurn.value == turn && openId == turn.chat) {
            LocalLlmEngine.cancel()
            kotlinx.coroutines.withTimeoutOrNull(250) { job.join() }
        }
        job.join()
        return openId == turn.chat && streamingId == null
    }

    override fun stopStreaming() {
        LocalLlmEngine.cancel()
    }

    /** Summarizes the chat so far (Compact): the model then sees only the summary and what comes next. */
    fun compact() {
        val c = chat ?: return
        if (streamingId != null) return
        streamingId = c.id
        syncStreaming()
        turnJob = backendScope.launch(Dispatchers.IO) {
            turnLock.withLock {
                try {
                    val done = compactNow(c, reason = "manual")
                    if (done == null) _conversationError.value = L.agent.localChatBackend.nothingToCompactYet
                } finally {
                    streamingId = null
                    syncStreaming()
                    _notice.value = null
                }
            }
        }
    }

    private fun runTurn(start0: LocalChat, images: List<ai.antigem.domain.model.ChatAttachment> = emptyList(), delivery: QueueDelivery? = null) {
        val previousChat = chat
        var start = start0
        chat = start
        openId = start.id
        val conv = start.toConversation()
        store.currentConversation.value = conv
        _conversationError.value = null
        streamingId = start.id
        syncStreaming()
        live = ChatMessage(id = UUID.randomUUID().toString(), conversationId = start.id, role = MessageRole.ASSISTANT, content = "", isStreaming = true)
        _queueTurn.value = QueueTurn(start.id, requireNotNull(live).id)
        emit()
        turnJob = backendScope.launch(Dispatchers.IO) {
            turnLock.withLock {
                try {
                    if (images.isNotEmpty()) {
                        // the images go with the user message: copies the chat keeps (shown again, sent again after a rebuild)
                        val paths = images.mapNotNull { a -> imageBytes(a)?.let { chats.saveImage(it) } }
                        if (delivery != null && paths.size != images.size) {
                            if (openId == start.id) chat = previousChat
                            throw java.io.IOException(L.queue.storageError)
                        }
                        val last = start.messages.last()
                        start = start.copy(messages = start.messages.dropLast(1) + last.copy(images = paths))
                        chat = start
                        emit()
                    }
                    chats.save(start)
                    delivery?.accepted()
                    reloadList()
                    answer(start)
                } catch (e: java.io.IOException) {
                    delivery?.rejected()
                    if (openId == start.id) _conversationError.value = e.message ?: L.agent.localChatBackend.theModelFailed
                    store.onTurnEnded(kind, start.id, true, false)
                } finally {
                    live = null
                    _queueTurn.value = null
                    streamingId = null
                    syncStreaming()
                    _notice.value = null
                    if (openId == start.id) emit()
                }
            }
        }
    }

    /** One answer: compacts first when the chat is about to fill the context, retries once after a compaction. */
    private suspend fun answer(start: LocalChat) {
        var c = start
        val settings = prefs.settings.value
        if (_status.value == null) refreshStatusNow()
        val s = _status.value
        val model = selectedModel()
        if (s == null || model == null || s.runtime.path == null || !s.runtime.installed) {
            fail(c, when {
                !LocalLlm.availableHere(application) -> L.agent.localChatBackend.onDeviceModelsNeedTheServer
                s == null -> L.agent.localChatBackend.theServerDidNotAnswerStart
                !s.runtime.installed -> L.agent.localChatBackend.downloadTheRuntimeFirstSettingsOn
                else -> L.agent.localChatBackend.downloadAModelFirstSettingsOn
            })
            return
        }
        // the chat is about to fill the context: summarize first
        val lastUser = c.messages.lastOrNull()?.content.orEmpty()
        val limit = model.context * settings.compactAtPercent / 100
        if (settings.autoCompact && c.visible().second.size > 1 && (c.lastTokens.takeIf { it > 0 } ?: estimate(c)) + tokens(lastUser) > limit) {
            compactNow(c.copy(messages = c.messages.dropLast(1)), reason = "auto")?.let { compacted ->
                c = compacted.copy(messages = compacted.messages + c.messages.last())
                chat = c
                chats.save(c)
            }
        }
        var retried = false
        while (true) {
            val outcome = generate(c, model, s, settings)
            if (outcome is Outcome.Overflow && !retried && c.visible().second.size > 1) {
                retried = true
                val compacted = compactNow(c.copy(messages = c.messages.dropLast(1)), reason = "overflow")
                if (compacted != null) {
                    c = compacted.copy(messages = compacted.messages + c.messages.last())
                    chat = c
                    chats.save(c)
                    continue
                }
            }
            if (outcome is Outcome.Overflow) fail(c, outcome.message)
            return
        }
    }

    private sealed class Outcome {
        object Done : Outcome()
        class Overflow(val message: String) : Outcome()
    }

    private suspend fun generate(c: LocalChat, model: LocalLlmModel, s: LocalLlmStatus, settings: LocalChatSettings): Outcome {
        val (summary, visible) = c.visible()
        val last = visible.lastOrNull()?.takeIf { it.role == "user" }
        val input = if (last == null) visible else AntiGemGuide.question(last.content)?.let { question ->
            // Only enrich this inference. The user's original text stays editable and compactable.
            val guide = AntiGemGuide.local(application, question, model.context.coerceIn(600, 2600))
            visible.dropLast(1) + last.copy(content = "Active AntiGem agent: On-device.\n$guide\n\n$question")
        } ?: visible
        val req = LocalLlmEngine.Request(
            model = model,
            runtimePath = s.runtime.path!!,
            backend = s.backend,
            system = systemPrompt(settings, summary),
            messages = engineMessages(input, model),
            temperature = settings.temperature,
            topP = settings.topP,
            maxTokens = settings.maxOutput.takeIf { it > 0 },
            topK = settings.topK,
            thinking = settings.thinking && model.thinking,
            slotId = c.id,
            vision = model.images && visible.any { it.images.isNotEmpty() }
        )
        val text = StringBuilder()
        val thought = StringBuilder()
        val dirty = java.util.concurrent.atomic.AtomicBoolean(false)
        val started = System.currentTimeMillis()
        // the screen gets the answer as it grows, a few times a second
        val ticker = backendScope.launch {
            while (isActive) {
                delay(80)
                if (dirty.getAndSet(false)) {
                    live = synchronized(text) { live?.copy(content = text.toString(), thoughtText = thought.toString().ifEmpty { null }) }
                    if (openId == c.id) emit()
                }
            }
        }
        try {
            val r = LocalLlmEngine.generate(req, object : LocalLlmEngine.Sink {
                override fun onText(delta: String) { synchronized(text) { text.append(delta) }; dirty.set(true) }
                override fun onThought(delta: String) { synchronized(text) { thought.append(delta) }; dirty.set(true) }
            })
            val msg = LocalMessage(
                id = live?.id ?: UUID.randomUUID().toString(), role = "assistant", content = r.text.trim(),
                thought = r.thought.trim().ifEmpty { null }, totalTokens = r.totalTokens, outputTokens = r.completionTokens,
                durationMs = System.currentTimeMillis() - started, modelId = model.id
            )
            val withAnswer = c.copy(messages = c.messages + msg, updatedAt = now())
            // a stopped answer has no count: estimate it (the next answer measures again)
            val total = r.totalTokens.takeIf { it > 0 } ?: estimate(withAnswer)
            val done = withAnswer.copy(lastTokens = total)
            live = null
            save(done)
            store.onTurnEnded(kind, c.id, false, false)
            _contextUsed.value = total
            return Outcome.Done
        } catch (e: java.util.concurrent.CancellationException) {
            // Stop (while loading or answering): nothing is saved, the message can be sent again
            live = null
            if (text.isNotEmpty()) save(c.copy(messages = c.messages + LocalMessage(id = UUID.randomUUID().toString(), role = "assistant", content = text.toString().trim(), modelId = model.id), updatedAt = now()))
            return Outcome.Done
        } catch (e: LocalLlmEngine.ContextOverflowException) {
            return Outcome.Overflow(e.message ?: L.agent.localChatBackend.theChatNoLongerFitsIn)
        } catch (e: Exception) {
            Log.w(TAG, "generate failed", e)
            fail(c, e.message ?: L.agent.localChatBackend.theModelFailed, partial = text.toString())
            return Outcome.Done
        } finally {
            ticker.cancel()
        }
    }

    /**
     * Has the model summarize [c] (its messages after the last summary), and returns the chat with a new summary
     * message at the end, or null when there is nothing to summarize or it failed. The request goes to the chat's own
     * conversation, which already holds those messages: only the instruction is new, so it is quick.
     */
    private suspend fun compactNow(c: LocalChat, reason: String): LocalChat? {
        val (summary, visible) = c.visible()
        if (visible.size < 2) return null
        val s = _status.value ?: return null
        val model = selectedModel() ?: return null
        val rt = s.runtime.path ?: return null
        val settings = prefs.settings.value
        if (openId == c.id) _notice.value = L.agent.localChatBackend.compactingTheChat
        // i18n: off (prompts the model reads)
        val instruction = "Summarize our conversation so far so it can continue from the summary alone. Keep every fact, " +
            "decision, name, number, code snippet and open question, and the user's latest request in detail. " +
            "Write it as notes, under 300 words. Reply with the summary only."
        // i18n: on
        val vision = model.images && visible.any { it.images.isNotEmpty() }
        fun request(system: String, messages: List<LocalLlmEngine.ChatMessage>, slot: String) = LocalLlmEngine.Request(
            model = model, runtimePath = rt, backend = s.backend, system = system, messages = messages,
            temperature = settings.temperature, topP = settings.topP, maxTokens = 700, topK = settings.topK, thinking = false, slotId = slot,
            vision = vision
        )
        val quiet = object : LocalLlmEngine.Sink {
            override fun onText(delta: String) {}
            override fun onThought(delta: String) {}
        }
        val raw: String? = try {
            // in the chat's own conversation (same prompt and sampler: its tokens are reused)
            LocalLlmEngine.generate(request(
                systemPrompt(settings, summary),
                engineMessages(visible, model) + LocalLlmEngine.ChatMessage("user", instruction),
                c.id
            ), quiet).text
        } catch (e: LocalLlmEngine.ContextOverflowException) {
            // no room left even for that: summarize the newest part of a transcript instead
            val budget = model.context * 2  // ~ characters for half the context
            // i18n: off (a transcript for the model)
            val transcript = buildString {
                summary?.let { append("Earlier summary: ").append(it).append("\n\n") }
                visible.forEach { append(if (it.role == "user") "User: " else "Assistant: ").append(it.content).append("\n\n") }
            }.takeLast(budget)
            // i18n: on
            runCatching {
                LocalLlmEngine.generate(request("You summarize conversations.", listOf(LocalLlmEngine.ChatMessage("user", "$instruction\n\n<conversation>\n$transcript\n</conversation>")), "compact"), quiet).text
            }.getOrNull()
        } catch (e: Exception) {
            Log.w(TAG, "compact failed ($reason)", e)
            null
        }
        val text = raw?.trim()
        LocalLlmEngine.forget(c.id)
        _notice.value = null
        if (text.isNullOrBlank()) {
            _conversationError.value = L.agent.localChatBackend.couldNotCompactTheChat
            return null
        }
        val compacted = c.copy(
            messages = c.messages + LocalMessage(id = UUID.randomUUID().toString(), role = "summary", content = text),
            updatedAt = now()
        )
        val est = tokens(systemPrompt(settings, text))
        save(compacted.copy(lastTokens = est))
        _contextUsed.value = est
        return compacted.copy(lastTokens = est)
    }

    // i18n: off (the model's system prompt)
    /** TGA images by file, so a chat's images are encoded once (and compare equal turn after turn). */
    private val imageCache = object : LinkedHashMap<String, ByteArray>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?) = size > 12
    }

    /** The chat as the engine takes it; images only for a model that sees them. */
    private fun engineMessages(visible: List<LocalMessage>, model: LocalLlmModel): List<LocalLlmEngine.ChatMessage> = visible.map { m ->
        val images = if (!model.images) emptyList() else m.images.mapNotNull { p ->
            synchronized(imageCache) { imageCache[p] } ?: runCatching { java.io.File(p).readBytes() }.getOrNull()
                ?.let { LocalLlmEngine.encodeImage(it) }?.also { synchronized(imageCache) { imageCache[p] = it } }
        }
        LocalLlmEngine.ChatMessage(m.role, m.content, images)
    }

    private fun systemPrompt(settings: LocalChatSettings, summary: String?): String =
        if (summary == null) settings.systemPrompt
        else settings.systemPrompt + "\n\nSummary of the earlier part of this conversation:\n" + summary
    // i18n: on

    private suspend fun refreshStatusNow() {
        bridge.status().onSuccess { _status.value = it }
    }

    private fun fail(c: LocalChat, message: String, partial: String = "") {
        val msg = LocalMessage(id = live?.id ?: UUID.randomUUID().toString(), role = "assistant", content = partial.trim(), error = true, modelId = _selectedModelId.value)
        live = null
        save(c.copy(messages = c.messages + msg, updatedAt = now()))
        store.onTurnEnded(kind, c.id, true, false)
        if (openId == c.id) _conversationError.value = message
    }

    private fun save(c: LocalChat) {
        chats.save(c)
        if (openId == c.id || chat?.id == c.id) chat = c
        reloadList()
        if (openId == c.id) emit()
    }

    /** The open chat's messages on screen (with the answer being written). */
    private fun emit() {
        val c = chat
        _messages.value = ai.antigem.ui.chat.ChatPerf.emit {
            // a saved message that did not change is the same object as last time (this runs every 80 ms while an answer
            // streams: new copies made the chat compare every message's text again)
            val last = madeMessages
            val next = java.util.IdentityHashMap<LocalMessage, ChatMessage>(c?.messages?.size ?: 0)
            val list = c?.messages?.map { m ->
                (last[m]?.takeIf { it.conversationId == c.id } ?: m.toChatMessage(c.id)).also { next[m] = it }
            }.orEmpty()
            madeMessages = next
            live?.takeIf { c != null && it.conversationId == c.id }?.let { list + it } ?: list
        }
    }

    /** The message made for each saved message by [emit], by object (a changed message is a new object). */
    @Volatile private var madeMessages = java.util.IdentityHashMap<LocalMessage, ChatMessage>()

    private fun LocalMessage.toChatMessage(chatId: String) = ChatMessage(
        id = id,
        conversationId = chatId,
        role = when (role) { "user" -> MessageRole.USER; "summary" -> MessageRole.SUMMARY; else -> MessageRole.ASSISTANT },
        content = if (error && content.isBlank()) L.agent.localChatBackend.noAnswerError else content,
        thoughtText = thought,
        attachments = images.map { p ->
            ai.antigem.domain.model.ChatAttachment(name = java.io.File(p).name, path = p, isImage = true, localUri = android.net.Uri.fromFile(java.io.File(p)).toString(), mimeType = "image/jpeg")
        },
        tokenUsage = if (role == "assistant" && totalTokens > 0) TokenUsage(
            promptTokens = (totalTokens - outputTokens).coerceAtLeast(0), outputTokens = outputTokens,
            totalTokens = totalTokens, durationMs = durationMs, isEstimated = true
        ) else null,
        createdAt = createdAt,
        modelId = modelId
    )

    /** A rough token count (about 3 characters each, on the safe side). */
    private fun tokens(text: String) = text.length / 3 + 1

    private fun estimate(c: LocalChat): Int {
        val (summary, visible) = c.visible()
        return tokens(systemPrompt(prefs.settings.value, summary)) + visible.sumOf { tokens(it.content) + 4 }
    }

    override fun retryConnections() = refreshModels()

    override fun onAppForegrounded() {
        if (_status.value == null || _state.value != LocalState.READY) refreshModels()
    }

    private fun now() = System.currentTimeMillis()

    companion object {
        private const val TAG = "LocalChatBackend"
        const val NEW_PREFIX = "local-new-"
        const val CHAT_PREFIX = "local-"
    }
}
