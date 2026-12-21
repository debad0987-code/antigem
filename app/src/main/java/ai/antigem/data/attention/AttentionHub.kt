package ai.antigem.data.attention

import ai.antigem.data.preferences.AuthPreferences
import ai.antigem.data.remote.AgyBridgeService
import ai.antigem.domain.model.AgentKind
import android.util.Log
import exa.language_server_pb.CascadeRunStatus
import exa.language_server_pb.CascadeTrajectorySummary
import exa.language_server_pb.Step as AgyStep
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * What every agent chat needs the user for, without opening it: working, waiting for an approval or an answer,
 * finished or failed, the step it is on. Claude, OpenCode and Codex chats come from the bridge's attention feed (pushed
 * over the bridge socket the app keeps open anyway, only when something changes); Antigravity chats from the chat-list
 * stream the app already follows. Nothing here polls or reads a chat.
 *
 * [AgentNotifier] turns it into notifications and the in-app banner; the floating pet reads it too.
 */
object AttentionHub {
    private const val TAG = "AttentionHub"

    const val APPROVAL = "approval"
    const val QUESTION = "question"
    const val PLAN = "plan"

    const val WORKING = "working"
    const val DONE = "done"
    const val FAILED = "error"
    const val STOPPED = "stopped"

    data class Item(
        val id: String,
        val kind: String,
        val tool: String,
        /** The command, file, address or question. */
        val text: String,
        val detail: String,
        /** A simple question's answers; empty: answered in the chat. */
        val options: List<String>,
        val since: Long,
        /**
         * The whole command when [text] (one line, clipped for showing) is not all of it: a command of several lines or a
         * long one. Teams' approval policy judges this ("git commit -m …" on line one can end in "&& git push" further down).
         */
        val full: String = ""
    ) {
        /** What the request really runs: [full], else [text]. */
        val whole: String get() = full.ifBlank { text }
    }

    /** What the chat does now; [kind]: run, read, edit, search, web, agent, plan, tool. */
    data class Step(val kind: String, val text: String)

    data class ChatState(
        val agent: AgentKind,
        val id: String,
        val state: String,
        val step: Step?,
        val waiting: List<Item>,
        val started: Long,
        val ended: Long,
        /** The start of the last answer (finished chats). */
        val final: String,
        val error: String,
        val seq: Long,
        /** Antigravity: the trajectory its waiting steps belong to (needed to answer them). */
        val trajectoryId: String = ""
    ) {
        val isWaiting get() = waiting.isNotEmpty()
    }

    // one thread: the maps are only changed from here
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))

    private val _chats = MutableStateFlow<Map<String, ChatState>>(emptyMap())
    /** Every chat the app heard about, by id. */
    val chats: StateFlow<Map<String, ChatState>> = _chats.asStateFlow()

    private val _appVisible = MutableStateFlow(false)
    /** An AntiGem screen is in front. */
    val appVisible: StateFlow<Boolean> = _appVisible.asStateFlow()

    fun setAppVisible(visible: Boolean) {
        _appVisible.value = visible
    }

    // ------------------------------------------------------------------ the bridge's feed

    /** One `attention` message from the bridge socket (any thread). */
    fun onBridgeMessage(root: JSONObject) {
        val c = root.optJSONObject("chat")?.let(::parseChat) ?: return
        scope.launch {
            val cur = _chats.value[c.id]
            if (cur != null && cur.agent == c.agent && cur.seq >= c.seq) return@launch
            _chats.value = _chats.value + (c.id to c)
        }
    }

    /** The bridge socket (re)connected: everything it knows, which replaces what the app had from it. */
    fun onBridgeConnected() {
        scope.launch {
            val list = withContext(Dispatchers.IO) {
                runCatching {
                    val req = Request.Builder().url(base() + "/api/attention").get().build()
                    AgyBridgeService.instance.client.newCall(req).execute().use { resp ->
                        // a bridge from before the feed answers 404: nothing to read
                        if (!resp.isSuccessful) return@use null
                        val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("chats") ?: JSONArray()
                        (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(::parseChat) }
                    }
                }.onFailure { Log.w(TAG, "reading the attention feed failed: ${it.message}") }.getOrNull()
            } ?: return@launch
            val kept = _chats.value.filterValues { it.agent == AgentKind.AGY }
            _chats.value = kept + list.associateBy { it.id }
        }
    }

    private fun base() = AuthPreferences.currentBridgeHttpUrl.trimEnd('/')

    private fun agentOf(name: String): AgentKind? = when (name) {
        "claude" -> AgentKind.CLAUDE
        "opencode" -> AgentKind.OPENCODE
        "codex" -> AgentKind.CODEX
        "dsh" -> AgentKind.DSH
        "kiro" -> AgentKind.KIRO
        else -> null
    }

    private fun bridgeName(agent: AgentKind) = when (agent) {
        AgentKind.CLAUDE -> "claude"
        AgentKind.OPENCODE -> "opencode"
        AgentKind.CODEX -> "codex"
        AgentKind.DSH -> "dsh"
        AgentKind.KIRO -> "kiro"
        else -> ""
    }

    private fun parseChat(o: JSONObject): ChatState? {
        val agent = agentOf(o.optString("agent")) ?: return null
        val id = o.optString("id").takeIf { it.isNotBlank() } ?: return null
        val items = o.optJSONArray("waiting")?.let { arr ->
            (0 until arr.length()).mapNotNull { i ->
                val w = arr.optJSONObject(i) ?: return@mapNotNull null
                Item(
                    id = w.optString("id").takeIf { it.isNotBlank() } ?: return@mapNotNull null,
                    kind = w.optString("kind", APPROVAL),
                    tool = w.optString("tool"),
                    text = w.optString("text"),
                    detail = w.optString("detail"),
                    options = w.optJSONArray("options")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() } }.orEmpty(),
                    since = w.optLong("since"),
                    full = w.optString("full")
                )
            }
        }.orEmpty()
        return ChatState(
            agent = agent, id = id, state = o.optString("state"),
            step = o.optJSONObject("step")?.let { s -> s.optString("kind").takeIf { it.isNotBlank() }?.let { Step(it, s.optString("text")) } },
            waiting = items, started = o.optLong("started"), ended = o.optLong("ended"),
            final = o.optString("final"), error = o.optString("error"), seq = o.optLong("seq")
        )
    }

    // ------------------------------------------------------------------ Antigravity (its own chat-list stream)

    private val agyEnd = HashMap<String, Job>()
    private var agySeq = 0L

    /** One chat of Antigravity's summaries stream (an IO thread). Idle chats nobody waits on cost one map read. */
    fun onAgySummary(id: String, s: CascadeTrajectorySummary) {
        val running = s.status == CascadeRunStatus.CASCADE_RUN_STATUS_RUNNING || s.not_fully_idle
        val waitingSteps = s.waiting_steps
        if (!running && waitingSteps.isEmpty() && _chats.value[id] == null) return
        val found = waitingSteps.mapNotNull { w -> w.step?.let { agyItem(it, w.step_index) } }
        val boundary = s.latest_task_boundary_step?.step?.task_boundary
        val stepText = boundary?.task_status?.takeIf { it.isNotBlank() } ?: boundary?.task_name.orEmpty()
        val trajectory = s.trajectory_id
        scope.launch {
            val cur = _chats.value[id]
            val now = System.currentTimeMillis()
            // an item keeps the time it started waiting (the stream repeats it with every update)
            val waiting = found.map { w -> cur?.waiting?.find { it.id == w.id }?.let { w.copy(since = it.since) } ?: w }
            if (running || waiting.isNotEmpty()) {
                agyEnd.remove(id)?.cancel()
                val working = cur?.state == WORKING
                val next = ChatState(
                    agent = AgentKind.AGY, id = id, state = WORKING,
                    step = stepText.takeIf { it.isNotBlank() }?.let { Step("plan", it) } ?: cur?.step?.takeIf { working },
                    waiting = waiting, started = if (working) cur!!.started else now, ended = 0L,
                    final = "", error = "", seq = cur?.seq ?: 0L, trajectoryId = trajectory
                )
                if (next.copy(seq = 0) != cur?.copy(seq = 0)) _chats.value = _chats.value + (id to next.copy(seq = ++agySeq))
            } else if (cur != null && (cur.state == WORKING || cur.isWaiting) && agyEnd[id] == null) {
                // the running flag can blink off between steps: finished only when it stays off
                agyEnd[id] = scope.launch {
                    delay(1500)
                    agyEnd.remove(id)
                    val c = _chats.value[id] ?: return@launch
                    _chats.value = _chats.value + (id to c.copy(state = DONE, step = null, waiting = emptyList(), ended = System.currentTimeMillis(), seq = ++agySeq))
                }
            }
        }
    }

    fun onAgyRemoved(ids: Collection<String>) {
        if (ids.isEmpty() || ids.none { _chats.value[it]?.agent == AgentKind.AGY }) return
        scope.launch { _chats.value = _chats.value.filterKeys { k -> k !in ids || _chats.value[k]?.agent != AgentKind.AGY } }
    }

    private fun agyItem(step: AgyStep, index: Int): Item {
        val meta = step.metadata
        val name = meta?.tool_call?.name.orEmpty()
        val run = step.run_command
        val question = step.ask_question != null || step.requested_interaction?.ask_question != null
        val mcp = step.mcp_tool != null || name.startsWith("mcp_") || name == "call_mcp_tool"
        val text = run?.command_line?.takeIf { it.isNotBlank() }
            ?: run?.proposed_command_line?.takeIf { it.isNotBlank() }
            ?: meta?.tool_summary?.takeIf { it.isNotBlank() }
            ?: name
        return Item(
            id = index.toString(), kind = if (question) QUESTION else APPROVAL,
            tool = when {
                mcp -> "mcp"
                run != null -> "run_command"
                else -> name
            },
            text = text.lineSequence().firstOrNull()?.take(300).orEmpty(), detail = "", options = emptyList(), since = System.currentTimeMillis(),
            full = text.trim().takeIf { it.contains('\n') || it.length > 300 }?.take(16_000).orEmpty()
        )
    }

    // ------------------------------------------------------------------ acting on it

    /**
     * The item can be answered without opening the chat ([action] approve / deny, a simple question's option, or a
     * DeepSeek Harness plan review: approve, or deny = keep planning).
     */
    fun canAnswerOutside(c: ChatState, item: Item): Boolean = when (item.kind) {
        APPROVAL -> true
        QUESTION -> (c.agent == AgentKind.CLAUDE || c.agent == AgentKind.DSH) && item.options.isNotEmpty()
        PLAN -> c.agent == AgentKind.DSH
        else -> false
    }

    /** Answered with approve / deny buttons (an approval, or a plan review: approve or keep planning). */
    fun isYesNo(item: Item): Boolean = item.kind == APPROVAL || item.kind == PLAN

    /** Approves, denies or answers [itemId] of [chatId]. [action]: "approve", "deny" or "answer" (with [answer]). */
    suspend fun answer(
        chatId: String, itemId: String, action: String, answer: String? = null, message: String? = null,
        /** The chat's agent when the app has no state for it (a notification answered after the app was restarted). */
        agentHint: AgentKind? = null
    ): Result<Unit> {
        val gone = Result.failure<Unit>(IllegalStateException("This request is no longer waiting."))
        val c = _chats.value[chatId]
        val agent = c?.agent ?: agentHint ?: return gone
        val result = if (agent == AgentKind.AGY) {
            val item = c?.waiting?.find { it.id == itemId } ?: return gone
            if (item.kind != APPROVAL) return Result.failure(IllegalStateException("Open the chat to answer this question."))
            val allow = action == "approve"
            ai.antigem.data.remote.AgyHubClient().handleCascadeUserInteraction(
                cascadeId = chatId, stepIndex = item.id.toIntOrNull() ?: return Result.failure(IllegalStateException("no step")),
                trajectoryId = c?.trajectoryId.orEmpty(), allow = allow, scope = "PERMISSION_SCOPE_ONCE",
                userDenyInstruction = if (allow) "" else (message ?: "The user rejected this."),
                interactionType = if (item.tool == "mcp") "mcp" else "permission"
            )
        } else withContext(Dispatchers.IO) {
            runCatching {
                val body = JSONObject()
                    .put("agent", bridgeName(agent)).put("chat_id", chatId).put("item_id", itemId).put("action", action)
                    .apply { answer?.let { put("answer", it) }; message?.let { put("message", it) } }
                val req = Request.Builder().url(base() + "/api/attention/answer")
                    .post(body.toString().toRequestBody("application/json".toMediaType())).build()
                AgyBridgeService.instance.client.newCall(req).execute().use { resp ->
                    val text = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        error(runCatching { JSONObject(text).optString("error") }.getOrNull()?.takeIf { it.isNotBlank() } ?: "HTTP ${resp.code}")
                    }
                }
            }
        }
        // shown as answered at once (the feed says the same a moment later)
        if (result.isSuccess) scope.launch {
            val cur = _chats.value[chatId] ?: return@launch
            _chats.value = _chats.value + (chatId to cur.copy(waiting = cur.waiting.filter { it.id != itemId }))
        }
        return result
    }

    /** Sends [text] to the chat as the user's next message (the chat need not be open). */
    suspend fun reply(chatId: String, text: String): Result<Unit> {
        if (!ai.antigem.data.jarvis.JarvisController.isAttached) return Result.failure(IllegalStateException("Open AntiGem first."))
        return ai.antigem.data.jarvis.JarvisDriver.send(chatId, text)
    }

    /** Opens the chat in AntiGem (the app is in front). */
    fun openInApp(chatId: String, agent: AgentKind) {
        val vm = ai.antigem.ui.chat.ChatViewModelHolder.peek() ?: return
        vm.requestViewMode("CHAT")
        vm.openChatFromOutside(chatId, agent)
    }
}
