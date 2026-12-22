package ai.antigem.data.agent.claude

import ai.antigem.data.media.InlineMediaStore
import ai.antigem.data.preferences.AuthPreferences
import ai.antigem.domain.model.ChatAttachment
import ai.antigem.domain.model.ChatMessage
import ai.antigem.domain.model.ChoiceOption
import ai.antigem.domain.model.ChoiceQuestion
import ai.antigem.domain.model.ChoiceQuestionnaire
import ai.antigem.domain.model.MessageRole
import ai.antigem.domain.model.TokenUsage
import ai.antigem.domain.model.ToolCall
import ai.antigem.domain.model.ToolType
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import ai.antigem.i18n.L

/**
 * Builds the chat feed of one Claude conversation from stream-json events (live) and transcript entries (history),
 * producing the same [ChatMessage] / [ToolCall] shapes the Antigravity engine produces so the chat UI renders both.
 * Also tracks what the chat controls need: permission mode, model, prompt-cache timing, plan limits.
 *
 * Not thread-safe: the owner serializes access.
 */
class ClaudeTranscript {

    /** Replaying a subagent's transcript, where every entry is a sidechain (they are skipped in a normal chat). */
    private var acceptSidechain = false

    /** A permission prompt (`can_use_tool`) waiting for the user. */
    data class PendingPermission(
        val requestId: String,
        val toolUseId: String,
        val toolName: String,
        val input: JsonObject,
        val suggestions: JsonArray?,
        val reason: String?,
        val blockedPath: String?
    )

    /** Prompt-cache state for the "cache warm, N min left" indicator. */
    data class CacheInfo(
        val anchorMs: Long,
        val ttlMs: Long,
        val recacheTokens: Long,
        val compacted: Boolean = false
    )

    private sealed class Turn {
        var version = 0
        var cached: ChatMessage? = null
        var cachedVersion = -1
    }

    private class UserTurn(
        val uuid: String,
        val text: String,
        val attachments: List<ChatAttachment>,
        val createdAt: Long,
        val stepIndex: Int,
        /** Transcript message right before this prompt; rewinding to it drops this prompt and everything after. */
        val parentUuid: String?
    ) : Turn()

    private class SummaryTurn(val id: String, val text: String) : Turn()

    private class AssistantTurn(val id: String) : Turn() {
        /** When this transcript made the reply (its time when no row of it carries one). */
        val madeAt = System.currentTimeMillis()
        val parts = mutableListOf<Part>()
        val partByKey = HashMap<String, Part>()
        val blockCounts = HashMap<String, Int>()
        var isStreaming = false
        var lastMessageUsage: ClaudeUsage? = null
        /** The model that wrote this reply, as the API reported it (`assistant.message.model`). */
        var model: String? = null
        var resultUsage: TokenUsage? = null
        /** History: the first and last row of the reply (its duration when no `result` says it). */
        var firstAt: Long? = null
        var lastAt: Long? = null
        /** Why the model stopped its last message, the API requests it made, the mode its prompt was sent in. */
        var stopReason: String? = null
        val requestIds = LinkedHashSet<String>()
        /** Each API call's usage, by message id (a message's rows repeat its usage: the last one counts). */
        val callUsage = LinkedHashMap<String, Pair<ClaudeUsage, String?>>()
        var permissionMode: String? = null
    }

    private sealed class Part {
        class Thinking(val text: StringBuilder = StringBuilder(), var streaming: Boolean = false) : Part()
        class Text(val text: StringBuilder = StringBuilder()) : Part()
        class Tool(val toolUseId: String) : Part()
        class Error(val title: String, val message: String) : Part()
    }

    private class ToolState(
        val id: String,
        var name: String,
        var input: JsonObject?,
        val stepIndex: Int,
        val turn: AssistantTurn
    ) {
        /** The card made last time ([stableCall]): given again while nothing in it changed. */
        var lastCall: ToolCall? = null
        var status = "RUNNING"
        var output = ""
        var progress: String? = null
        var exitCode: Int? = null
        var startedAt = System.currentTimeMillis()
        var durationMs: Long? = null
        /** Pictures in the tool's result (an image Read, an MCP screenshot). */
        var images: List<ChatAttachment> = emptyList()
        /** A Read: the number of its first line, and " (lines a-b)" when only a part of the file was read. */
        var firstLine: Int? = null
        var lineRange: String = ""
        /** [output] was made from a preview of the result (big outputs come cut in a history page): opening the card reads it whole. */
        var detailPending = false
        /** How the background task this call started ended (from its task notification). */
        var backgroundResult: String? = null
        /** A Write that made a new file (its result says type "create"). */
        var createdFile = false
        /** The subagent chat an Agent / Task call ran in ("agent-<id>"). */
        var linkedConversationId: String? = null
        /** How the call was allowed (history: permissionDecision). */
        var permission: String? = null
    }

    var conversationId: String = ""
        private set
    var sessionModel: String? = null
        private set
    var permissionMode: String? = null
        private set
    var cacheInfo: CacheInfo? = null
        private set
    /** Live plan-limit windows from `rate_limit_event` (key → utilization 0..1, resetsAt seconds). */
    var rateLimits: Map<String, ClaudeUnifiedWindow> = emptyMap()
        private set
    /** Cumulative session cost reported by the last `result`. */
    var sessionCostUsd: Double = 0.0
        private set
    /** True while the chat runs on a custom provider's model: its errors are the provider's, not a Claude sign-in problem. */
    var isCustomProvider: () -> Boolean = { false }

    /** The last turn failed because the CLI is not signed in. */
    var needsLogin: Boolean = false
        private set

    private val turns = mutableListOf<Turn>()
    private val seenUuids = HashSet<String>()
    private val tools = LinkedHashMap<String, ToolState>()
    private val pending = LinkedHashMap<String, PendingPermission>()
    private val taskToTool = HashMap<String, String>()
    private var activeTurn: AssistantTurn? = null
    private var currentStreamMessageId: String? = null
    private var stepCounter = 0
    private var afterCompactBoundary = false
    private var lastEventUuid: String? = null
    private var lastResultCost = 0.0

    fun reset(convId: String) {
        conversationId = convId
        // a subagent's own transcript: every entry is a sidechain
        acceptSidechain = isSubagentId(convId)
        turns.clear()
        seenUuids.clear()
        tools.clear()
        pending.clear()
        taskToTool.clear()
        activeTurn = null
        resumable = false
        skillResult = null
        promptMode = null
        currentStreamMessageId = null
        stepCounter = 0
        afterCompactBoundary = false
        lastEventUuid = null
        lastResultCost = 0.0
        sessionModel = null
        permissionMode = null
        cacheInfo = null
        rateLimits = emptyMap()
        sessionCostUsd = 0.0
        needsLogin = false
    }

    val isTurnActive: Boolean get() = activeTurn?.isStreaming == true
    internal fun isLiveShell(call: String?): Boolean = call != null && tools[call]?.let {
        it.turn === activeTurn && it.name == "Bash" && it.status == "RUNNING"
    } == true

    val activeTurnId: String? get() = activeTurn?.takeIf { it.isStreaming }?.id

    fun pendingFor(toolUseId: String): PendingPermission? = pending[toolUseId]

    fun pendingList(): List<PendingPermission> = pending.values.toList()

    fun hasPending(): Boolean = pending.isNotEmpty()

    /** uuid of the transcript message right before the prompt with [userUuid] (null for the first prompt). */
    fun parentOfUser(userUuid: String): String? =
        turns.filterIsInstance<UserTurn>().firstOrNull { it.uuid == userUuid }?.parentUuid

    /** The prompt text of the user message with [userUuid]. */
    fun userText(userUuid: String): String? =
        turns.filterIsInstance<UserTurn>().firstOrNull { it.uuid == userUuid }?.text

    /** The last user prompt before the assistant message [assistantMessageId]. */
    fun userBefore(assistantMessageId: String): String? {
        val idx = turns.indexOfFirst { it is AssistantTurn && it.id == assistantMessageId }
        if (idx < 0) return null
        return (turns.subList(0, idx).lastOrNull { it is UserTurn } as? UserTurn)?.uuid
    }

    // ------------------------------------------------------------------ local actions

    /** Shows the user's message immediately; the CLI's replay with the same uuid is ignored later. */
    fun addLocalUserMessage(uuid: String, text: String, attachments: List<ChatAttachment>) {
        addUserTurn(uuid, text, attachments, System.currentTimeMillis(), lastEventUuid)
        beginAssistantTurn()
        needsLogin = false
    }

    fun markPermissionAnswered(toolUseId: String, newStatus: String, output: String? = null) {
        pending.remove(toolUseId)
        tools[toolUseId]?.let { tool ->
            tool.status = newStatus
            if (output != null) tool.output = output
            touch(tool.turn)
        }
    }

    fun addError(title: String, message: String) {
        val turn = activeTurn ?: beginAssistantTurn()
        turn.parts.add(Part.Error(title, message))
        turn.isStreaming = false
        touch(turn)
    }

    /** The turn is over without a `result` (process exited, interrupted while disconnected…). */
    fun endTurn() {
        activeTurn?.let {
            it.isStreaming = false
            touch(it)
        }
        pending.clear()
    }

    // ------------------------------------------------------------------ incoming events

    /** Applies one stream-json line (live). Returns the event type for the caller's bookkeeping. */
    fun applyLive(data: JsonObject): String {
        val type = data["type"]?.jsonPrimitive?.contentOrNull ?: return ""
        when (type) {
            "stream_event" -> onStreamEvent(decode(data) ?: return type)
            "assistant" -> {
                // the CLI marks a refused sign-in on the message itself ("Not logged in · Please run /login", "Failed to
                // authenticate: OAuth session expired and could not be refreshed"); a provider's rejected key is not a
                // Claude sign-in problem
                if ((data["error"] as? JsonPrimitive)?.contentOrNull == "authentication_failed" && !isCustomProvider()) needsLogin = true
                onAssistant(decode(data) ?: return type)
            }
            "antigem_prompt", "user" -> onUser(decode(data) ?: return type, live = true, preview = data["antigem_full_size"] != null)
            "result" -> onResult(decode(data) ?: return type)
            "system" -> onSystem(decode(data) ?: return type)
            "control_request" -> onControlRequest(decode(data) ?: return type)
            "control_cancel_request" -> decode<ClaudeControlCancelEvent>(data)?.let { cancel ->
                val entry = pending.entries.firstOrNull { it.value.requestId == cancel.request_id }
                if (entry != null) markPermissionAnswered(entry.key, "RUNNING")
            }
            "rate_limit_event" -> onRateLimit(data)
        }
        return type
    }

    /** Applies one transcript entry from `/history`. */
    fun applyHistory(entry: JsonObject) {
        applyEntry(entry)
    }

    /**
     * [entry] is a tool result line in full, read when a card whose result came as a preview was opened: its tools'
     * outputs are made again from it, as when the line was first read. Nothing else of the chat moves.
     */
    fun applyFullResult(entry: JsonObject) {
        entry["uuid"]?.jsonPrimitive?.contentOrNull?.let { seenUuids.remove(it) }
        val keepLast = lastEventUuid
        val keepSkill = skillResult
        applyEntry(entry)
        lastEventUuid = keepLast
        skillResult = keepSkill
    }

    private fun applyEntry(entry: JsonObject) {
        when (entry["type"]?.jsonPrimitive?.contentOrNull) {
            "assistant" -> onAssistant(decode(entry) ?: return)
            "user" -> onUser(decode(entry) ?: return, live = false, preview = entry["antigem_full_size"] != null)
            "system" -> {
                val sys = decode<ClaudeSystemEvent>(entry) ?: return
                when (sys.subtype) {
                    "local_command" -> sys.content?.let { addLocalCommandOutput(it) }
                    "compact_boundary" -> {
                        afterCompactBoundary = true
                        cacheInfo = cacheInfo?.copy(compacted = true)
                    }
                }
            }
        }
        entry["uuid"]?.jsonPrimitive?.contentOrNull?.let { lastEventUuid = it }
    }

    /**
     * Merge after applying the page, while its last assistant and block keys
     * are still available. Disk and stdout may overlap by any number of rows.
     * Never replay a result through the backend's notification/queue callbacks.
     */
    fun restoreTurn(state: BridgeSessionState) {
        val live = state.turn
        if (live == null) {
            if (state.live && state.busy && state.process_id != null) {
                finishHistoryExcept(activeTurn ?: beginAssistantTurn())
            } else finishHistory()
            return
        }
        live.previous?.let { restoreTurn(state.copy(turn = it)) }
        live.prompt?.let { prompt ->
            if (prompt["uuid"]?.jsonPrimitive?.contentOrNull !in seenUuids) applyHistory(prompt)
        }
        val running = state.live && live.state != "finished"
        val tail = activeTurn ?: if (running || live.recent.isNotEmpty() || live.partial != null ||
            live.result != null) beginAssistantTurn() else null
        finishHistoryExcept(tail)
        live.recent.forEach { applyLive(it) }
        currentStreamMessageId = live.message_id
        live.partial?.let { block ->
            currentStreamMessageId = block.message_id
            val turn = activeTurn ?: beginAssistantTurn()
            // The next canonical assistant row replaces this same streamed
            // block, even if earlier blocks have fallen out of the record.
            val key = blockKey(block.message_id, block.index)
            if (key !in turn.partByKey) {
                turn.blockCounts[block.message_id] = maxOf(block.index, turn.blockCounts[block.message_id] ?: 0)
                val part = when (block.type) {
                    "text" -> Part.Text(StringBuilder(block.text))
                    "thinking" -> Part.Thinking(StringBuilder(block.text), !block.stopped)
                    "tool_use" -> block.id?.let {
                        ensureTool(it, block.name ?: "tool", null, turn)
                        Part.Tool(it)
                    }
                    else -> null
                }
                if (part != null) {
                    turn.partByKey[key] = part
                    turn.parts.add(part)
                    touch(turn)
                }
            }
        }
        if (running) {
            live.waiting.forEach { request ->
                val id = (request["request"] as? JsonObject)?.get("tool_use_id")?.jsonPrimitive?.contentOrNull
                // The transcript can already include the answer's tool result.
                if (id != null && (tools[id] == null || tools[id]?.status == "RUNNING")) applyLive(request)
            }
        } else {
            live.result?.let { applyLive(it) }
            finishHistory()
        }
    }

    fun finishHistory() = finishHistoryExcept(null)

    private fun finishHistoryExcept(current: AssistantTurn?) {
        turns.filterIsInstance<AssistantTurn>().forEach {
            if (it !== current && it.isStreaming) {
                it.isStreaming = false
                touch(it)
            }
        }
        tools.values.filter { it.turn !== current &&
            (it.status == "RUNNING" || it.status == "PENDING_APPROVAL" || it.status == "AWAITING_CHOICE") }
            .forEach {
                it.status = "TERMINATED"
                touch(it.turn)
            }
        activeTurn = current
    }

    private fun onStreamEvent(e: ClaudeStreamEvent) {
        if (e.parent_tool_use_id != null) return
        val ev = e.event
        when (ev.type) {
            "message_start" -> {
                currentStreamMessageId = ev.message?.id
                skillResult = null
                ev.message?.usage?.let { recordCache(it, System.currentTimeMillis()) }
                val turn = activeTurn ?: resumeOrBeginTurn()
                turn.isStreaming = true
                touch(turn)
            }
            "content_block_start" -> {
                val turn = activeTurn ?: resumeOrBeginTurn()
                val key = blockKey(currentStreamMessageId, ev.index ?: return)
                if (turn.partByKey.containsKey(key)) return
                val block = ev.content_block ?: return
                val part = when (block.type) {
                    "thinking" -> Part.Thinking(streaming = true)
                    "text" -> Part.Text(StringBuilder(block.text.orEmpty()))
                    "tool_use" -> {
                        val id = block.id ?: return
                        ensureTool(id, block.name ?: "tool", block.input, turn)
                        Part.Tool(id)
                    }
                    else -> return
                }
                turn.partByKey[key] = part
                if (part !is Part.Tool || turn.parts.none { it is Part.Tool && it.toolUseId == part.toolUseId }) {
                    turn.parts.add(part)
                }
                touch(turn)
            }
            "content_block_delta" -> {
                val turn = activeTurn ?: return
                val index = ev.index ?: return
                // A flushed canonical row can precede its last stdout deltas.
                if (index < (turn.blockCounts[currentStreamMessageId ?: "msg"] ?: 0)) return
                val part = turn.partByKey[blockKey(currentStreamMessageId, index)] ?: return
                val delta = ev.delta ?: return
                when {
                    part is Part.Text && delta.type == "text_delta" -> part.text.append(delta.text.orEmpty())
                    part is Part.Thinking && delta.type == "thinking_delta" -> part.text.append(delta.thinking.orEmpty())
                    else -> return
                }
                touch(turn)
            }
            "content_block_stop" -> {
                val turn = activeTurn ?: return
                val part = turn.partByKey[blockKey(currentStreamMessageId, ev.index ?: return)]
                if (part is Part.Thinking && part.streaming) {
                    part.streaming = false
                    touch(turn)
                }
            }
        }
    }

    private fun onAssistant(e: ClaudeAssistantEvent) {
        if (e.parent_tool_use_id != null || (e.isSidechain && !acceptSidechain)) return
        // events re-emitted after /compact carry the uuids we already showed
        if (e.uuid != null && !seenUuids.add(e.uuid)) return
        e.uuid?.let { lastEventUuid = it }
        skillResult = null
        val synthetic = e.message.model == "<synthetic>"
        // a synthetic message outside a turn (e.g. output of a live model switch) is complete on arrival
        val turn = activeTurn ?: (if (synthetic) beginAssistantTurn() else resumeOrBeginTurn()).also {
            if (synthetic) {
                it.isStreaming = false
                activeTurn = null
            }
        }
        // history: when the reply ran, why it stopped, which API requests made it
        parseTime(e.timestamp)?.let { t ->
            if (turn.firstAt == null) turn.firstAt = t
            turn.lastAt = t
        }
        e.message.stop_reason?.let { turn.stopReason = it }
        val requestId = e.requestId ?: e.request_id
        requestId?.let { turn.requestIds.add(it) }
        if (!synthetic) e.message.model?.let {
            sessionModel = it
            turn.model = it
        }
        val msgId = e.message.id ?: e.uuid ?: "msg"
        e.message.usage?.let { u ->
            if (!synthetic) {
                turn.lastMessageUsage = u
                turn.callUsage[msgId] = u to (requestId ?: turn.callUsage[msgId]?.second)
                // history: no message_start events, so the cache timer comes from the stored timestamps
                parseTime(e.timestamp)?.let { recordCache(u, it) }
            }
        }
        for (block in e.message.content) {
            val index = turn.blockCounts.getOrDefault(msgId, 0)
            turn.blockCounts[msgId] = index + 1
            val key = blockKey(msgId, index)
            val existing = turn.partByKey[key]
            when (block.type) {
                "thinking" -> {
                    val text = block.thinking.orEmpty()
                    val part = existing as? Part.Thinking ?: Part.Thinking().also { turn.partByKey[key] = it; turn.parts.add(it) }
                    if (text.isNotEmpty()) {
                        part.text.setLength(0)
                        part.text.append(text)
                    }
                    part.streaming = false
                }
                "text" -> {
                    val part = existing as? Part.Text ?: Part.Text().also { turn.partByKey[key] = it; turn.parts.add(it) }
                    part.text.setLength(0)
                    part.text.append(block.text.orEmpty())
                }
                "tool_use" -> {
                    val id = block.id ?: continue
                    ensureTool(id, block.name ?: "tool", block.input, turn).also { t ->
                        // history: the call started when its row was written (its duration ends at its result's row)
                        if (t.status == "RUNNING") parseTime(e.timestamp)?.let { t.startedAt = it }
                    }
                    if (existing == null && turn.parts.none { it is Part.Tool && it.toolUseId == id }) {
                        val part = Part.Tool(id)
                        turn.partByKey[key] = part
                        turn.parts.add(part)
                    }
                }
            }
        }
        touch(turn)
    }

    private fun onUser(e: ClaudeUserEvent, live: Boolean, preview: Boolean) {
        if (e.parent_tool_use_id != null || (e.isSidechain && !acceptSidechain)) return
        if (e.uuid != null && e.uuid in seenUuids) return
        e.uuid?.let { seenUuids.add(it) }
        val content = e.message.content ?: return
        // transcripts flag the compaction summary; the live stream sends it as a synthetic message after the boundary
        if (e.isCompactSummary || (e.isSynthetic && afterCompactBoundary)) {
            afterCompactBoundary = false
            val text = contentText(content).trim()
            if (text.isNotBlank()) turns.add(SummaryTurn("summary_${e.uuid ?: turns.size}", text))
            e.uuid?.let { lastEventUuid = it }
            return
        }
        val blocks: List<ClaudeContentBlock> = when (content) {
            is JsonPrimitive -> listOf(ClaudeContentBlock(type = "text", text = content.contentOrNull.orEmpty()))
            is JsonArray -> content.mapNotNull { runCatching { ClaudeJson.decodeFromJsonElement<ClaudeContentBlock>(it) }.getOrNull() }
            else -> return
        }

        val toolResults = blocks.filter { it.type == "tool_result" }
        if (toolResults.isNotEmpty()) {
            val structured = e.tool_use_result ?: e.toolUseResult
            for (r in toolResults) applyToolResult(
                r, if (toolResults.size == 1) structured else null,
                parseTime(e.timestamp), (e.permissionDecision as? JsonObject)?.takeIf { toolResults.size == 1 }, preview
            )
            e.uuid?.let { lastEventUuid = it }
            return
        }
        val texts = blocks.filter { it.type == "text" }.mapNotNull { it.text }
        val joined = texts.joinToString("\n").trim()
        // rows the CLI writes itself: history marks them isMeta, the live stream isSynthetic (the CLI sets it for
        // exactly those rows, replays of queued ones included). They are never a prompt of the user.
        val cliRow = e.isMeta || e.isSynthetic
        // background task results and subagent reports are delivered as user rows: show them as system cards,
        // not as the user's own bubble (and don't split the reply around them). A report can come as a meta row
        // under a header line ("Another Claude session sent a message:").
        if (joined.startsWith("<task-notification>") || joined.startsWith("<agent-message ") ||
            (cliRow && joined.startsWith("<agent-message ", joined.indexOf('\n') + 1))
        ) {
            addSystemCard(joined)
            e.uuid?.let { lastEventUuid = it }
            return
        }
        if (joined.startsWith("[Request interrupted by user")) {
            addNotice(L.agent.claudeTranscript.interruptedByUser)
            endTurn()
            e.uuid?.let { lastEventUuid = it }
            return
        }
        if (joined.contains("<local-command-stdout>") || joined.contains("<local-command-stderr>")) {
            addLocalCommandOutput(joined)
            e.uuid?.let { lastEventUuid = it }
            return
        }
        if (joined.startsWith("<local-command-caveat>")) return
        if (cliRow) {
            addCliText(joined, e.sourceToolUseID)
            e.uuid?.let { lastEventUuid = it }
            return
        }

        val uuid = e.uuid ?: "u_${turns.size}"
        // files sent by path are listed in an <attached-files> block: show them as attachments, not text
        val (promptText, savedFiles) = ai.antigem.data.files.AttachedFiles.extract(joined, uuid)
        val displayText = commandDisplay(promptText) ?: stripContextTags(promptText)
        val attachments = blocks.mapIndexedNotNull { i, b -> b.toAttachment(uuid, i) } + savedFiles
        if (displayText.isBlank() && attachments.isEmpty()) return
        val createdAt = parseTime(e.timestamp) ?: System.currentTimeMillis()
        // a message sent while Claude was replying arrives inside that turn (at a tool boundary): the reply so far
        // stops streaming and continues in a new turn below the message
        if (live) activeTurn?.let {
            it.isStreaming = false
            touch(it)
        }
        promptMode = e.permissionMode ?: promptMode
        addUserTurn(uuid, displayText, attachments, createdAt, e.parentUuid ?: lastEventUuid)
        lastEventUuid = uuid
        if (live) beginAssistantTurn() else activeTurn = null
    }

    private fun onResult(r: ClaudeResultEvent) {
        val turn = activeTurn
        val turnCost = (r.total_cost_usd - lastResultCost).takeIf { it > 0.0 }
        if (r.total_cost_usd > 0.0) {
            lastResultCost = r.total_cost_usd
            sessionCostUsd = r.total_cost_usd
        }
        if (turn != null) {
            turn.isStreaming = false
            // a reply continued after its first result (see resumeOrBeginTurn) adds its own result to the turn's
            r.usage?.toTokenUsage(r.duration_ms, turnCost)?.let { u -> turn.resultUsage = turn.resultUsage?.let { plusUsage(it, u) } ?: u }
            val interrupted = r.terminal_reason?.startsWith("aborted") == true
            if (!r.is_error && !interrupted && !r.result.isNullOrBlank()) {
                // A result may be the only copy of the final text before the transcript flushes.
                val last = turn.parts.lastOrNull() as? Part.Text
                if (last == null) {
                    turn.parts.add(Part.Text(StringBuilder(r.result)))
                } else if (r.result.length > last.text.length && r.result.startsWith(last.text)) {
                    last.text.setLength(0)
                    last.text.append(r.result)
                }
            }
            if (r.is_error && !interrupted) {
                val msg = r.errors.joinToString("\n").ifBlank { r.result.orEmpty() }.ifBlank { r.subtype }
                val custom = isCustomProvider()
                // a provider's rejected key is not a Claude sign-in problem
                // "authenticat": "authentication_error" and "Failed to authenticate: OAuth session expired…"
                if (!custom && (msg.contains("/login", ignoreCase = true) || msg.contains("not logged in", ignoreCase = true) ||
                        msg.contains("authenticat", ignoreCase = true) || msg.contains("OAuth", ignoreCase = true))
                ) needsLogin = true
                // the CLI also writes the same text as a message of its own: show it once
                (turn.parts.lastOrNull() as? Part.Text)?.takeIf { it.text.toString().trim() == msg.trim() }?.let { turn.parts.remove(it) }
                turn.parts.add(Part.Error(if (custom) providerErrorTitle(msg) else errorTitle(r.subtype, msg), msg))
            }
            touch(turn)
        }
        pending.clear()
        // tools that never got a result in this turn are no longer running
        tools.values.filter { it.turn === turn && (it.status == "RUNNING" || it.status == "PENDING_APPROVAL" || it.status == "AWAITING_CHOICE") }
            .forEach { it.status = "TERMINATED" }
        activeTurn = null
        resumable = turn != null
    }

    /** The permission mode of the latest prompt (history rows carry it), for the reply's details. */
    private var promptMode: String? = null

    /**
     * A turn just ended with a `result` and no prompt came since: a reply the CLI starts on its own continues it. Any
     * new turn after it (a prompt, a synthetic message of a model switch, an error card) ends this.
     */
    private var resumable = false

    /**
     * The Skill call whose result was the last tool result: the instructions the CLI writes right after it (live rows
     * don't name their tool) belong to its card. Cleared by the next assistant row and once used.
     */
    private var skillResult: ToolState? = null

    /**
     * The turn for a reply that starts while none is open. The CLI answers a background task's notification (or a
     * subagent's report) on its own after the turn's `result`: that reply continues the last turn, as the history shows
     * it, instead of opening a new one with a footer of its own.
     */
    private fun resumeOrBeginTurn(): AssistantTurn {
        val last = turns.lastOrNull() as? AssistantTurn
        if (resumable && last != null) {
            resumable = false
            last.isStreaming = true
            activeTurn = last
            return last
        }
        return beginAssistantTurn()
    }

    private fun onSystem(s: ClaudeSystemEvent) {
        when (s.subtype) {
            "init" -> {
                sessionModel = s.model ?: sessionModel
                permissionMode = s.permissionMode ?: permissionMode
            }
            "status" -> s.permissionMode?.let { permissionMode = it }
            "compact_boundary" -> {
                afterCompactBoundary = true
                cacheInfo = cacheInfo?.copy(compacted = true) ?: CacheInfo(System.currentTimeMillis(), 0, 0, compacted = true)
            }
            "permission_denied" -> {
                val text = s.message?.substringBefore(" IMPORTANT:")?.trim().orEmpty()
                if (text.isNotBlank()) addNotice(text)
            }
            "task_started" -> {
                val toolId = s.tool_use_id ?: return
                s.task_id?.let { taskToTool[it] = toolId }
                tools[toolId]?.let {
                    it.progress = L.agent.claudeTranscript.runningDescription(s.description.orEmpty()).trimEnd(':', ' ')
                    touch(it.turn)
                }
            }
            "task_notification" -> {
                val toolId = s.tool_use_id ?: s.task_id?.let { taskToTool[it] } ?: return
                tools[toolId]?.let {
                    it.progress = listOfNotNull(s.status?.replaceFirstChar { c -> c.uppercase() }, s.summary).joinToString(": ")
                    touch(it.turn)
                }
            }
        }
    }

    private fun onRateLimit(data: JsonObject) {
        val windows = (data["rate_limit_info"] as? JsonObject)?.get("unifiedWindows") as? JsonObject ?: return
        rateLimits = windows.mapNotNull { (k, v) ->
            val o = v as? JsonObject ?: return@mapNotNull null
            k to ClaudeUnifiedWindow(
                utilization = o["utilization"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
                resetsAt = o["resetsAt"]?.jsonPrimitive?.longOrNull
            )
        }.toMap()
    }

    private fun onControlRequest(c: ClaudeControlRequestEvent) {
        val req = c.request
        if (req.subtype != "can_use_tool") return
        val toolUseId = req.tool_use_id ?: return
        val toolName = req.tool_name ?: "tool"
        val input = req.input ?: JsonObject(emptyMap())
        val turn = activeTurn ?: beginAssistantTurn()
        val tool = ensureTool(toolUseId, toolName, input, turn)
        if (tool.turn.parts.none { it is Part.Tool && it.toolUseId == toolUseId }) {
            tool.turn.parts.add(Part.Tool(toolUseId))
        }
        tool.input = input
        tool.status = if (toolName == "AskUserQuestion") "AWAITING_CHOICE" else "PENDING_APPROVAL"
        pending[toolUseId] = PendingPermission(
            requestId = c.request_id,
            toolUseId = toolUseId,
            toolName = toolName,
            input = input,
            suggestions = req.permission_suggestions,
            reason = req.decision_reason ?: req.description,
            blockedPath = req.blocked_path
        )
        touch(tool.turn)
    }

    // ------------------------------------------------------------------ helpers

    private fun recordCache(u: ClaudeUsage, atMs: Long) {
        val cached = u.cache_read_input_tokens + u.cache_creation_input_tokens
        if (cached <= 0) return
        val cc = u.cache_creation
        val ttl = when {
            cc != null && cc.ephemeral_1h_input_tokens > 0 -> 3_600_000L
            cc != null && cc.ephemeral_5m_input_tokens > 0 -> 300_000L
            else -> cacheInfo?.ttlMs?.takeIf { it > 0 } ?: 300_000L
        }
        cacheInfo = CacheInfo(
            anchorMs = atMs,
            ttlMs = ttl,
            recacheTokens = (u.input_tokens + u.cache_read_input_tokens + u.cache_creation_input_tokens).toLong()
        )
    }

    private fun beginAssistantTurn(): AssistantTurn {
        val lastUser = turns.lastOrNull { it is UserTurn } as? UserTurn
        val base = "claude_asst_${lastUser?.uuid ?: "start"}"
        var id = base
        var n = 1
        while (turns.any { it is AssistantTurn && it.id == id }) id = "${base}_${n++}"
        val turn = AssistantTurn(id).also {
            it.isStreaming = true
            it.permissionMode = promptMode
        }
        turns.add(turn)
        activeTurn = turn
        // the turn that ended with a `result` is no longer the last one (see resumable)
        resumable = false
        return turn
    }

    private fun addUserTurn(uuid: String, text: String, attachments: List<ChatAttachment>, createdAt: Long, parentUuid: String?) {
        resumable = false
        seenUuids.add(uuid)
        turns.add(UserTurn(uuid, text, attachments, createdAt, stepCounter++, parentUuid))
    }

    private fun ensureTool(id: String, name: String, input: JsonObject?, turn: AssistantTurn): ToolState {
        val existing = tools[id]
        if (existing != null) {
            if (input != null && input.isNotEmpty()) existing.input = input
            if (name.isNotBlank()) existing.name = name
            return existing
        }
        return ToolState(id, name, input, stepCounter++, turn).also { tools[id] = it }
    }

    private fun applyToolResult(r: ClaudeContentBlock, structured: JsonElement?, at: Long?, permission: JsonObject?, preview: Boolean) {
        val id = r.tool_use_id ?: return
        val tool = tools[id] ?: return
        // pictures in the result are shown on the card: no "[image]" line for them in the text
        tool.images = resultImages(r.content, id).ifEmpty {
            // a picture the bridge left out of the history: the read file is on this phone, shown from there
            if (tool.name == "Read") localImage((tool.input?.get("file_path") as? JsonPrimitive)?.contentOrNull, id) else emptyList()
        }
        // a loaded skill's instructions come in the next row (see skillResult)
        skillResult = tool.takeIf { it.name == "Skill" }
        val text = contentText(r.content, imagePlaceholder = tool.images.isEmpty()).replace(TOOL_USE_ERROR_TAG, "")
        val isError = r.is_error == true
        tool.createdFile = tool.name == "Write" && !isError &&
            ((structured as? JsonObject)?.get("type") as? JsonPrimitive)?.contentOrNull == "create"
        // a subagent's call links to its chat ("agent-<id>", as the bridge lists subagent chats)
        if (tool.name == "Agent" || tool.name == "Task") {
            ((structured as? JsonObject)?.get("agentId") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
                ?.let { tool.linkedConversationId = "agent-$it" }
        }
        // a call your mode or settings simply allowed says nothing new on every card: only the other answers show
        permission?.takeUnless { isRoutinePermission(it) }?.let { tool.permission = permissionText(it) }
        // A compact preview may omit structuredPatch. Do not reconstruct a
        // whole Write diff from its input just to render a closed card.
        tool.output = if (preview && structured == null) text else toolOutput(tool, text, structured)
        tool.detailPending = preview
        if (tool.name == "Read" && !isError && tool.images.isEmpty()) readLines(tool, structured as? JsonObject)
        // the output is made: keep only the small fields the card still shows (a Write's whole file, an Edit's old and
        // new text are not kept for the rest of the chat)
        tool.input = slimInput(tool.name, tool.input)
        tool.progress = null
        tool.status = when {
            !isError -> "SUCCESS"
            text.contains("rejected", ignoreCase = true) || text.contains("denied", ignoreCase = true) ||
                text.contains("doesn't want to proceed", ignoreCase = true) -> "REJECTED"
            else -> "FAILED"
        }
        tool.exitCode = when {
            // only a shell command has an exit code; other tools get no badge
            tool.name != "Bash" || tool.status == "REJECTED" -> null
            !isError -> 0
            else -> BASH_EXIT_CODE.find(text)?.groupValues?.get(1)?.toIntOrNull() ?: 1
        }
        tool.durationMs = ((at ?: System.currentTimeMillis()) - tool.startedAt).takeIf { it >= 0 }
        tool.turn.lastAt = maxOf(tool.turn.lastAt ?: 0L, at ?: 0L).takeIf { it > 0 }
        pending.remove(id)
        touch(tool.turn)
    }

    /** A Read's text without its line numbers (kept as [ToolState.firstLine]), and the range when a part was read. */
    private fun readLines(tool: ToolState, structured: JsonObject?) {
        val file = structured?.get("file") as? JsonObject
        val raw = (file?.get("content") as? JsonPrimitive)?.contentOrNull
        val start = (file?.get("startLine") as? JsonPrimitive)?.intOrNull
        val (first, body) = if (raw != null && start != null) start to raw.trimEnd('\n')
            else ai.antigem.domain.chat.NumberedLines.strip(tool.output) ?: return
        tool.firstLine = first
        tool.output = body
        val partial = tool.input?.let { it["offset"] != null || it["limit"] != null } == true
        if (partial) tool.lineRange = ai.antigem.domain.chat.NumberedLines.range(first, body.count { it == '\n' } + 1)
    }

    private fun addNotice(text: String) {
        val turn = activeTurn ?: (turns.lastOrNull() as? AssistantTurn) ?: beginAssistantTurn().also { it.isStreaming = false }
        turn.parts.add(Part.Text(StringBuilder("_${text}_")))
        touch(turn)
    }

    /**
     * A `<task-notification>` or `<agent-message>` row as a system card in the current (or last) reply; [card] gives the
     * title and body of any other note the CLI wrote (see addCliText).
     */
    private fun addSystemCard(raw: String, card: Pair<String, String>? = null) {
        val turn = activeTurn ?: (turns.lastOrNull() as? AssistantTurn) ?: beginAssistantTurn().also { it.isStreaming = false }
        val (title, body) = card ?: systemCardText(raw)
        // a background task's notification: its outcome also goes on the card of the call that started the task
        if (card == null) TOOL_USE_ID.find(raw)?.groupValues?.get(1)?.trim()?.let { tools[it] }?.let { started ->
            started.backgroundResult = title
            touch(started.turn)
        }
        val id = "sys_${turn.parts.size}_${stepCounter}"
        val tool = ToolState(id, SYSTEM_TOOL, JsonObject(mapOf("description" to JsonPrimitive(title))), stepCounter++, turn)
        tool.status = "SUCCESS"
        tool.output = body
        tools[id] = tool
        turn.parts.add(Part.Tool(id))
        touch(turn)
    }

    /**
     * A row the CLI wrote itself (not a prompt of the user):
     *  - a skill's instructions go under the Skill card that loaded them (history names it in sourceToolUseID; live
     *    rows don't, there it is the Skill call whose result came right before, see skillResult);
     *  - notes meant only for the model are left out: system reminders, picture sizes, the instructions of a skill run
     *    by a slash command;
     *  - anything else is shown as a system card, as it tells what happened in the chat: a message of the coordinator
     *    or of another session, a reply stopped by the safety classifier, a retry the CLI asked for.
     */
    private fun addCliText(text: String, sourceToolUseId: String?) {
        if (text.isBlank() || text.startsWith("<system-reminder>") || text.startsWith("[Image: original")) return
        val skill = (sourceToolUseId?.let { tools[it] } ?: skillResult)?.takeIf { it.name == "Skill" }
        skillResult = null
        if (skill != null) {
            skill.output = listOf(skill.output, text).filter { it.isNotBlank() }.joinToString("\n\n")
            touch(skill.turn)
            return
        }
        if (text.startsWith("Base directory for this skill:")) return
        addSystemCard(text, cliNoteCardText(text))
    }

    private fun addLocalCommandOutput(raw: String) {
        val out = raw.replace(Regex("</?local-command-(stdout|stderr)>"), "").trim()
        if (out.isBlank()) return
        // output outside a turn (e.g. a live model switch) is complete on arrival
        val turn = activeTurn ?: beginAssistantTurn().also {
            it.isStreaming = false
            activeTurn = null
        }
        turn.parts.add(Part.Text(StringBuilder(out)))
        touch(turn)
    }

    private fun touch(turn: Turn) {
        turn.version++
    }

    private fun blockKey(messageId: String?, index: Int) = "${messageId ?: "msg"}#$index"

    private inline fun <reified T> decode(obj: JsonObject): T? =
        runCatching { ClaudeJson.decodeFromJsonElement<T>(obj) }.getOrNull()

    // ------------------------------------------------------------------ output

    fun toChatMessages(): List<ChatMessage> = turns.map { turn ->
        val cached = turn.cached
        if (cached != null && turn.cachedVersion == turn.version) return@map cached
        val msg = when (turn) {
            is UserTurn -> ChatMessage(
                id = "user_${turn.uuid}",
                conversationId = conversationId,
                role = MessageRole.USER,
                content = turn.text,
                attachments = turn.attachments,
                // (no stepIndex: Claude's counter starts at the loaded page, so it would change with every page size and
                // the same message would never look the same again; nothing reads it for Claude)
                createdAt = turn.createdAt
            )
            is AssistantTurn -> assistantMessage(turn)
            is SummaryTurn -> ChatMessage(
                id = turn.id,
                conversationId = conversationId,
                role = MessageRole.SUMMARY,
                content = turn.text,
                contextSummary = turn.text
            )
        }
        turn.cached = msg
        turn.cachedVersion = turn.version
        msg
    }

    private fun assistantMessage(turn: AssistantTurn): ChatMessage {
        val contentParts = mutableListOf<String>()
        val thoughts = mutableListOf<String>()
        val toolCalls = mutableListOf<ToolCall>()
        // (a set: a long reply has hundreds of calls, and this runs on every streamed token)
        val shownToolIds = HashSet<String>()
        for (part in turn.parts) {
            when (part) {
                is Part.Thinking -> {
                    val t = part.text.toString().trim()
                    if (t.isNotBlank()) {
                        val tag = if (part.streaming && turn.isStreaming) ":streaming" else ""
                        contentParts.add("<!-- thought$tag -->\n$t\n<!-- /thought -->")
                        thoughts.add(t)
                    }
                }
                is Part.Text -> part.text.toString().trim().takeIf { it.isNotBlank() }?.let { contentParts.add(it) }
                is Part.Tool -> {
                    val tool = tools[part.toolUseId] ?: continue
                    if (tool.name in HIDDEN_TOOLS) continue
                    if (shownToolIds.add(tool.id)) {
                        toolCalls.add(tool.stableCall())
                        contentParts.add("<!-- tool_call:${tool.id} -->")
                    }
                }
                is Part.Error -> {
                    val err = buildJsonObject {
                        put("title", part.title)
                        put("userMessage", part.message)
                        put("shortError", part.message)
                        put("fullError", "")
                    }
                    contentParts.add("<!-- error -->\n${ClaudeJson.encodeToString(err)}\n<!-- /error -->")
                }
            }
        }
        // a reopened chat has no `result`: its time comes from the rows' timestamps
        val rowsTime = turn.firstAt?.let { f -> turn.lastAt?.let { l -> (l - f).takeIf { it > 0 } } } ?: 0L
        val usage = (turn.resultUsage ?: turn.lastMessageUsage?.toTokenUsage(durationMs = rowsTime))?.copy(
            model = turn.model,
            stopReason = turn.stopReason,
            requestIds = turn.requestIds.toList(),
            permissionMode = turn.permissionMode,
            apiCalls = turn.callUsage.values.takeIf { it.size > 1 }?.map { (u, req) ->
                ai.antigem.domain.model.ApiCallUsage(u.input_tokens, u.output_tokens, u.cache_read_input_tokens, u.cache_creation_input_tokens, req)
            }.orEmpty()
        )
        return ChatMessage(
            id = turn.id,
            conversationId = conversationId,
            role = MessageRole.ASSISTANT,
            content = contentParts.joinToString("\n\n").trim(),
            thoughtText = thoughts.joinToString("\n\n").trim().takeIf { it.isNotBlank() },
            toolCalls = toolCalls,
            isStreaming = turn.isStreaming,
            tokenUsage = if (turn.isStreaming) null else usage,
            modelId = turn.model,
            // the reply's own time (its first row), the same on every load: not the moment the message object was made
            createdAt = turn.firstAt ?: turn.madeAt
        )
    }

    /**
     * [toToolCall], or the very same object as last time when nothing in it changed: the reply is made again on every
     * streamed token, and a card handed the same object is skipped by the chat instead of drawn again. (The comparison
     * runs here, on the transcript's worker, not on the main thread.)
     */
    private fun ToolState.stableCall(): ToolCall {
        val next = toToolCall()
        val prev = lastCall
        if (prev != null && prev == next) return prev
        lastCall = next
        return next
    }

    private fun ToolState.toToolCall(): ToolCall {
        val obj = input ?: JsonObject(emptyMap())
        val shownOutput = when {
            output.isNotBlank() -> output
            name == "TodoWrite" -> todoChecklist(obj)
            name == "ExitPlanMode" -> (obj["plan"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            else -> progress.orEmpty()
        }.let { out -> backgroundResult?.let { r -> listOf(out, L.agent.claudeTranscript.backgroundResultHeader + "\n" + r).filter { it.isNotBlank() }.joinToString("\n\n") } ?: out }
        return ToolCall(
            id = id,
            name = name,
            toolType = toolTypeFor(name),
            command = describeTool(name, obj) + lineRange,
            status = status,
            output = shownOutput,
            exitCode = exitCode,
            durationMs = durationMs,
            // (no stepIndex, as for the prompts: an opened card is remembered by its tool id, which never changes)
            interactionType = "claude",
            questionnaire = if (name == "AskUserQuestion") questionnaireFrom(obj) else null,
            images = images,
            createdFile = createdFile,
            linkedConversationId = linkedConversationId,
            permission = permission,
            filePath = toolPath(name, obj),
            firstLine = firstLine,
            detailPending = detailPending
        )
    }

    companion object {
        /** A Claude Code subagent's transcript id ("agent-<agentId>", listed by the bridge): read-only. */
        fun isSubagentId(id: String?): Boolean = id?.startsWith("agent-") == true

        /** The name of the cards made from task notifications, subagent reports and other CLI notes (see addSystemCard). */
        const val SYSTEM_TOOL = "system_notice"
        private val TOOL_USE_ERROR_TAG = Regex("</?tool_use_error>")
        private val NOTIFICATION_HIDDEN = setOf("summary", "tool-use-id", "note")
        private val TOOL_USE_ID = Regex("<tool-use-id>(.*?)</tool-use-id>", RegexOption.DOT_MATCHES_ALL)
        private val BASH_EXIT_CODE = Regex("^\\s*(?:Error: )?Exit code (-?\\d+)")
        private val XML_FIELD = Regex("<([a-z][a-z-]*)>(.*?)</\\1>", RegexOption.DOT_MATCHES_ALL)
        private val AGENT_MESSAGE = Regex("<agent-message from=\"([^\"]+)\">(.*?)(?:</agent-message>|\\z)", RegexOption.DOT_MATCHES_ALL)
        private val SUBAGENT_TOKENS = Regex("<subagent_tokens>(\\d+)")
        private val SUBAGENT_TOOL_USES = Regex("<tool_uses>(\\d+)")
        private val SUBAGENT_DURATION = Regex("<duration_ms>(\\d+)")

        /** XML character references back to their characters (&amp; last, so "&amp;lt;" stays "&lt;"). */
        fun unescapeXml(v: String): String = if ('&' !in v) v else
            v.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&#39;", "'").replace("&amp;", "&")

        /** Title and body of a system card: a notification's summary and fields, or a subagent's report. */
        fun systemCardText(raw: String): Pair<String, String> {
            val agent = AGENT_MESSAGE.find(raw)
            if (agent != null) {
                val report = agent.groupValues[2].substringAfter("The report follows:", agent.groupValues[2])
                    .lines().joinToString("\n") { it.removePrefix("  ") }.trim()
                return L.agent.claudeTranscript.subagentReport(agent.groupValues[1]) to report
            }
            val fields = XML_FIELD.findAll(raw.removePrefix("<task-notification>").substringBeforeLast("</task-notification>"))
                // the CLI escapes the values like XML ("cd x &amp;&amp; make"): shown as written
                .associate { it.groupValues[1] to unescapeXml(it.groupValues[2].trim()) }
            val summary = fields["summary"] ?: L.agent.claudeTranscript.taskNotification
            // the status only when the summary doesn't already say it ("… completed (exit code 0)")
            val status = fields["status"]?.takeIf { !summary.contains(it, ignoreCase = true) }
            val title = listOfNotNull(summary, status).joinToString(" · ")
            // ids and notes meant for the model are left out; a subagent's usage becomes one readable line
            val body = fields.entries.filter { it.key !in NOTIFICATION_HIDDEN && !(it.key == "result" && it.value.startsWith("This agent's report was delivered")) }
                .joinToString("\n") { (k, v) ->
                    if (k != "usage") "$k: $v" else "usage: " + listOfNotNull(
                        SUBAGENT_TOKENS.find(v)?.groupValues?.get(1)?.toLongOrNull()?.let { L.agent.claudeTranscript.agentTokens(compactCount(it)) },
                        SUBAGENT_TOOL_USES.find(v)?.groupValues?.get(1)?.toLongOrNull()?.let { L.agent.claudeTranscript.agentToolUses(it) },
                        SUBAGENT_DURATION.find(v)?.groupValues?.get(1)?.toLongOrNull()?.let { String.format(java.util.Locale.US, "%.1fs", it / 1000.0) }
                    ).joinToString(" · ").ifBlank { v }
                }
            return title to body.ifBlank { raw }
        }

        /**
         * Title and body of a system card for another note the CLI wrote (see addCliText): its first line is the title
         * ("The coordinator sent a message while you were working"); the body is the rest under such a header line,
         * else the whole note.
         */
        internal fun cliNoteCardText(text: String): Pair<String, String> {
            val note = text.trim()
            val first = note.substringBefore('\n').trim()
            val rest = note.substringAfter('\n', "").trim()
            val title = first.removeSuffix(":").let { if (it.length > 80) it.take(79).trimEnd() + "…" else it }
            return title to (if (first.endsWith(":") && rest.isNotEmpty()) rest else note)
        }

        /** Internal tools that are not interesting to show as cards. */
        // ToolSearch shows as a card of its own now (it was hidden: "which tools got loaded" is worth seeing)
        private val HIDDEN_TOOLS = emptySet<String>()

        /** Tools whose whole input is shown after they ran (a todo list, a plan, questions): kept as it is. */
        private val SHOWN_INPUT_TOOLS = setOf("TodoWrite", "ExitPlanMode", "AskUserQuestion")

        /** The input fields [describeTool] reads; everything else of a finished tool's input is dropped. */
        private val DESCRIBED_KEYS = setOf("command", "file_path", "notebook_path", "pattern", "path", "query", "url", "description")

        /** A finished tool's input with only what its card shows ([describeTool]). */
        private fun slimInput(name: String, input: JsonObject?): JsonObject? {
            if (input == null || name in SHOWN_INPUT_TOOLS) return input
            if (input.keys.all { it in DESCRIBED_KEYS }) return input
            return JsonObject(input.filterKeys { it in DESCRIBED_KEYS })
        }

        /** The file or folder a file tool worked on (a read, an edit, the folder a search ran in). */
        internal fun toolPath(name: String, input: JsonObject): String? {
            fun s(k: String) = (input[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            return when (name) {
                "Read", "Write", "Edit", "MultiEdit" -> s("file_path")
                "NotebookEdit" -> s("notebook_path")
                "Glob", "Grep", "LS" -> s("path")
                else -> null
            }
        }

        fun toolTypeFor(name: String): ToolType = when {
            name == "Bash" || name == "BashOutput" || name == "KillShell" -> ToolType.BASH
            name == "Read" -> ToolType.VIEW_FILE
            name == "Write" || name == "Edit" || name == "MultiEdit" || name == "NotebookEdit" -> ToolType.EDIT_FILE
            name == "Glob" -> ToolType.FIND
            name == "Grep" -> ToolType.GREP_SEARCH
            name == "LS" -> ToolType.LIST_DIR
            name == "WebSearch" -> ToolType.SEARCH_WEB
            name == "WebFetch" -> ToolType.READ_URL
            name == "AskUserQuestion" -> ToolType.ASK_CHOICE
            name == SYSTEM_TOOL -> ToolType.SYSTEM_NOTIFICATION
            name.startsWith("mcp__") -> ToolType.MCP
            else -> ToolType.UNKNOWN
        }

        fun describeTool(name: String, input: JsonObject): String {
            fun str(key: String) = (input[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
            fun file(key: String) = str(key).substringAfterLast('/').ifBlank { str(key) }
            return when (name) {
                "Bash" -> str("command")
                "Read" -> file("file_path")
                "Write", "Edit", "MultiEdit" -> file("file_path")
                "NotebookEdit" -> file("notebook_path")
                "Glob" -> str("pattern")
                "Grep" -> str("pattern") + str("path").takeIf { it.isNotBlank() }?.let { " in $it" }.orEmpty()
                "WebSearch" -> str("query")
                "ToolSearch" -> str("query")
                "WebFetch" -> str("url")
                "Agent", "Task" -> str("description").ifBlank { L.agent.claudeTranscript.subagent }
                "TodoWrite" -> {
                    val todos = (input["todos"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
                    val done = todos.count { (it["status"] as? JsonPrimitive)?.contentOrNull == "completed" }
                    L.agent.claudeTranscript.todoListDoneTodoscountDone(done, todos.size)
                }
                "ExitPlanMode" -> L.agent.claudeTranscript.planReadyForReview
                SYSTEM_TOOL -> str("description")
                "AskUserQuestion" -> (input["questions"] as? JsonArray)?.firstOrNull()?.jsonObject
                    ?.get("question")?.jsonPrimitive?.contentOrNull ?: L.agent.claudeTranscript.question
                else -> if (name.startsWith("mcp__")) name.removePrefix("mcp__").replace("__", " · ") else name
            }.ifBlank { name }
        }

        fun todoChecklist(input: JsonObject): String =
            (input["todos"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.joinToString("\n") { t ->
                val mark = when ((t["status"] as? JsonPrimitive)?.contentOrNull) {
                    "completed" -> "☑"
                    "in_progress" -> "◐"
                    else -> "☐"
                }
                "$mark ${(t["content"] as? JsonPrimitive)?.contentOrNull.orEmpty()}"
            }

        fun questionnaireFrom(input: JsonObject): ChoiceQuestionnaire {
            val questions = (input["questions"] as? JsonArray).orEmpty().mapIndexedNotNull { i, el ->
                val q = el as? JsonObject ?: return@mapIndexedNotNull null
                ChoiceQuestion(
                    id = (i + 1).toString(),
                    prompt = q["question"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    description = q["header"]?.jsonPrimitive?.contentOrNull,
                    isMultiSelect = q["multiSelect"]?.jsonPrimitive?.contentOrNull == "true",
                    options = (q["options"] as? JsonArray).orEmpty().mapIndexedNotNull { j, o ->
                        val opt = o as? JsonObject ?: return@mapIndexedNotNull null
                        ChoiceOption(
                            id = (j + 1).toString(),
                            label = opt["label"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                            description = opt["description"]?.jsonPrimitive?.contentOrNull
                        )
                    }
                )
            }
            val header = (input["questions"] as? JsonArray)?.firstOrNull()?.jsonObject?.get("header")?.jsonPrimitive?.contentOrNull
            return ChoiceQuestionnaire(title = header ?: L.agent.claudeTranscript.claudeHasAQuestion, questions = questions)
        }

        /** A tool result's text; a picture in it is an "[image]" line unless [imagePlaceholder] is false (shown on the card). */
        /** True for a call that was allowed by the permission mode or the settings: no prompt, no auto-mode check, no hook. */
        fun isRoutinePermission(d: JsonObject): Boolean {
            fun f(k: String) = (d[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            if (f("decision") != "accept" && f("decision") != "allow") return false
            val source = f("source").orEmpty()
            val reason = f("reasonType") ?: f("reasonCode")?.takeIf { it != "unknown" }
            if (source.startsWith("user") || source == "hook" || reason == "hook" || reason == "classifier") return false
            return reason == "mode" || source == "config" || source.isBlank()
        }

        /**
         * A tool's permissionDecision as words: "Allowed by your settings (permission mode)", "Allowed by the auto-mode
         * check", "You allowed it (once)", "Denied by your settings".
         */
        fun permissionText(d: JsonObject): String? {
            fun f(k: String) = (d[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            val t = L.agent.claudeTranscript
            val allowed = when (f("decision")) {
                "accept", "allow" -> true
                "reject", "deny" -> false
                null -> return null
                else -> return listOfNotNull(f("decision"), f("source")).joinToString(" · ")
            }
            val source = f("source").orEmpty()
            val reason = f("reasonType") ?: f("reasonCode")?.takeIf { it != "unknown" }
            val scope = when (f("grantScope")) {
                "once" -> t.permOnce
                "session" -> t.permSession
                "always", "permanent", "project", "user", "local" -> t.permAlways
                null -> null
                else -> "(" + f("grantScope") + ")"
            }
            val text = when {
                source.startsWith("user") -> if (allowed) t.permYouAllowed else t.permYouDenied
                reason == "classifier" -> if (allowed) t.permAllowedClassifier else t.permDeniedClassifier
                source == "hook" || reason == "hook" -> if (allowed) t.permAllowedHook else t.permDeniedHook
                reason == "mode" -> if (allowed) t.permAllowedMode else t.permDeniedMode
                source == "config" || source.isBlank() -> if (allowed) t.permAllowedSettings else t.permDeniedSettings
                else -> (if (allowed) t.permissionAllowed else t.permissionDenied) + " · " + source
            }
            return listOfNotNull(text, scope).joinToString(" ")
        }

        /** Two results of one turn added up (a reply the CLI continued on its own after the turn's first result). */
        private fun plusUsage(a: TokenUsage, b: TokenUsage) = b.copy(
            promptTokens = a.promptTokens + b.promptTokens,
            outputTokens = a.outputTokens + b.outputTokens,
            cachedTokens = a.cachedTokens + b.cachedTokens,
            cacheCreationTokens = a.cacheCreationTokens + b.cacheCreationTokens,
            totalTokens = a.totalTokens + b.totalTokens,
            durationMs = a.durationMs + b.durationMs,
            costUsd = if (a.costUsd == null && b.costUsd == null) null else (a.costUsd ?: 0.0) + (b.costUsd ?: 0.0)
        )

        fun contentText(content: JsonElement?, imagePlaceholder: Boolean = true): String = when (content) {
            null -> ""
            is JsonPrimitive -> content.contentOrNull.orEmpty()
            is JsonArray -> content.mapNotNull { el ->
                val o = el as? JsonObject ?: return@mapNotNull null
                // (safe casts: a field of another shape is skipped, it never fails the whole row)
                when ((o["type"] as? JsonPrimitive)?.contentOrNull) {
                    "text" -> (o["text"] as? JsonPrimitive)?.contentOrNull
                    "image" -> if (imagePlaceholder) "[image]" else null
                    // ToolSearch answers with the tools it loaded
                    "tool_reference" -> (o["tool_name"] as? JsonPrimitive)?.contentOrNull?.let { L.agent.claudeTranscript.loadedTool(it) }
                    else -> null
                }
            }.joinToString("\n")
            else -> content.toString()
        }

        /**
         * The pictures inside a tool result (base64 live; a saved file when the bridge sent the history with
         * media=refs). One the bridge left out ("omitted") has nothing to show and is skipped.
         */
        private fun resultImages(content: JsonElement?, toolUseId: String): List<ChatAttachment> {
            val items = content as? JsonArray ?: return emptyList()
            return items.mapIndexedNotNull { i, el ->
                val o = el as? JsonObject ?: return@mapIndexedNotNull null
                if ((o["type"] as? JsonPrimitive)?.contentOrNull != "image") return@mapIndexedNotNull null
                val block = runCatching { ClaudeJson.decodeFromJsonElement<ClaudeContentBlock>(o) }.getOrNull() ?: return@mapIndexedNotNull null
                block.toAttachment("tool_$toolUseId", i)
                    ?.takeIf { !it.url.isNullOrBlank() || !it.base64.isNullOrBlank() || !it.localUri.isNullOrBlank() }
            }
        }

        private fun toolOutput(tool: ToolState, text: String, structured: JsonElement?): String {
            val obj = structured as? JsonObject
            when (tool.name) {
                "Edit", "MultiEdit", "Write" -> {
                    val patch = obj?.get("structuredPatch") as? JsonArray
                    if (patch != null && patch.isNotEmpty()) {
                        return patch.joinToString("\n") { hunkEl ->
                            val h = hunkEl.jsonObject
                            fun n(k: String) = h[k]?.jsonPrimitive?.intOrNull ?: 0
                            val lines = (h["lines"] as? JsonArray).orEmpty().mapNotNull { it.jsonPrimitive.contentOrNull }
                            "@@ -${n("oldStart")},${n("oldLines")} +${n("newStart")},${n("newLines")} @@\n" + lines.joinToString("\n")
                        }
                    }
                    if (tool.name == "Write") {
                        val content = obj?.get("content")?.jsonPrimitive?.contentOrNull
                            ?: tool.input?.get("content")?.jsonPrimitive?.contentOrNull
                        if (!content.isNullOrEmpty()) return content.lines().joinToString("\n") { "+$it" }
                    }
                }
                "Bash" -> {
                    val stdout = obj?.get("stdout")?.jsonPrimitive?.contentOrNull
                    val stderr = obj?.get("stderr")?.jsonPrimitive?.contentOrNull
                    if (stdout != null || stderr != null) {
                        return listOfNotNull(stdout?.takeIf { it.isNotEmpty() }, stderr?.takeIf { it.isNotEmpty() })
                            .joinToString("\n").ifEmpty { text }
                    }
                }
                "TodoWrite" -> tool.input?.let { return todoChecklist(it) }
                "Agent", "Task" -> return agentResultText(text, obj)
                "WebSearch" -> return webSearchText(text)
            }
            return text
        }

        private val IMAGE_FILE = Regex(".+\\.(png|jpe?g|webp|gif)$", RegexOption.IGNORE_CASE)

        /** A picture file on this phone as a tool picture (a Read whose picture the history left out). */
        internal fun localImage(path: String?, toolUseId: String): List<ChatAttachment> {
            val p = path?.takeIf { it.startsWith("/") && IMAGE_FILE.matches(it) } ?: return emptyList()
            val ok = runCatching { java.io.File(p).let { it.isFile && it.canRead() && it.length() > 0 } }.getOrDefault(false)
            if (!ok) return emptyList()
            return listOf(ChatAttachment(
                id = "tool_${toolUseId}_local", name = p.substringAfterLast('/'), path = p, isImage = true,
                localUri = "file://$p",
                mimeType = when (p.substringAfterLast('.').lowercase()) { "png" -> "image/png"; "webp" -> "image/webp"; "gif" -> "image/gif"; else -> "image/jpeg" }
            ))
        }

        private val HANDBACK_NOTE = Regex("(?s)^\\s*This agent's report was delivered to you as a message from.*?(?=\\n\\s*\\n|\\n\\s*\\[Harness note|\\nagentId:|$)")
        private val HARNESS_NOTE = Regex("(?s)\\[Harness note, not part of the agent's report:.*?]\\s*(?=\\nagentId:|\\n\\s*\\n|$)")
        private val AGENT_ID_LINE = Regex("(?m)^agentId: .*$")
        private val USAGE_BLOCK = Regex("(?s)<usage>(.*?)</usage>")
        private val BLANK_LINES = Regex("\\n{3,}")
        private val USAGE_NUMBERS = listOf("subagent_tokens", "total_tokens", "tool_uses", "duration_ms")
            .associateWith { k -> Regex("(?m)^\\s*$k:\\s*(\\d+)") }

        /**
         * A subagent's result as the card shows it: its report (the CLI's hand-back notes, its id line and the raw usage
         * block taken off) and one line of what it used: "20.7k tokens · 2 tool uses · 11.5s".
         */
        internal fun agentResultText(text: String, structured: JsonObject?): String {
            val report = ((structured?.get("handbackReport") as? JsonObject)?.get("text") as? JsonPrimitive)?.contentOrNull
                ?.takeIf { it.isNotBlank() }
            var body = if (text.startsWith("[Subagent hand-back]")) text.substringAfter("\n\n", text) else text
            val usage = USAGE_BLOCK.find(body)?.groupValues?.get(1)
            body = body.replace(USAGE_BLOCK, "").replace(HANDBACK_NOTE, "").replace(HARNESS_NOTE, "").replace(AGENT_ID_LINE, "")
                .lines().joinToString("\n") { it.trimEnd() }.replace(BLANK_LINES, "\n\n").trim()
            val usageLine = usage?.let { u ->
                fun num(k: String) = USAGE_NUMBERS.getValue(k).find(u)?.groupValues?.get(1)?.toLongOrNull()
                listOfNotNull(
                    (num("subagent_tokens") ?: num("total_tokens"))?.let { L.agent.claudeTranscript.agentTokens(compactCount(it)) },
                    num("tool_uses")?.let { L.agent.claudeTranscript.agentToolUses(it) },
                    num("duration_ms")?.let { ms -> if (ms >= 60_000) "${ms / 60_000}m ${(ms % 60_000) / 1000}s" else String.format(java.util.Locale.US, "%.1fs", ms / 1000.0) }
                ).joinToString(" · ").takeIf { it.isNotBlank() }
            }
            return listOfNotNull(report ?: body.takeIf { it.isNotBlank() }, usageLine).joinToString("\n\n").ifBlank { text }
        }

        private fun compactCount(n: Long): String = when {
            n >= 1_000_000 -> String.format(java.util.Locale.US, "%.1fM", n / 1_000_000.0)
            n >= 1_000 -> String.format(java.util.Locale.US, "%.1fk", n / 1_000.0)
            else -> n.toString()
        }

        private val LINKS_LINE = Regex("(?m)^Links: (\\[.*])[ \\t]*$")
        private val SOURCES_REMINDER = Regex("(?s)\\s*REMINDER: You MUST include the sources above.*$")

        /** WebSearch's result: its links as a list ("• title: url") instead of raw JSON, without the note to the model. */
        internal fun webSearchText(text: String): String {
            var out = text.replace(SOURCES_REMINDER, "")
            LINKS_LINE.find(out)?.let { m ->
                val links = runCatching { ClaudeJson.parseToJsonElement(m.groupValues[1]) as? JsonArray }.getOrNull()
                if (links != null) {
                    val list = links.mapNotNull { el ->
                        val o = el as? JsonObject ?: return@mapNotNull null
                        val url = (o["url"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
                        val title = (o["title"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                        url to title
                    }.distinctBy { it.first }.joinToString("\n") { (url, title) -> if (title.isBlank()) "• $url" else "• $title: $url" }
                    out = out.replaceRange(m.range, L.agent.claudeTranscript.searchLinks + "\n" + list)
                }
            }
            return out.trim()
        }

        /** A short title for an error of a custom provider ("API Error: 429 …", "Connection refused…"). */
        private fun providerErrorTitle(msg: String): String {
            val status = Regex("""\b(?:API Error:?|HTTP|status)\s*(?:Request rejected\s*)?\(?(\d{3})\b""", RegexOption.IGNORE_CASE).find(msg)?.groupValues?.get(1)?.toIntOrNull()
            return when {
                status == 429 || msg.contains("rate limit", ignoreCase = true) -> L.agent.claudeTranscript.providerRateLimit
                status == 401 || status == 403 -> L.agent.claudeTranscript.providerRejectedTheKey
                status == 402 || msg.contains("insufficient", ignoreCase = true) || msg.contains("balance", ignoreCase = true) -> L.agent.claudeTranscript.providerAccountProblem
                status == 404 || (status == 400 && msg.contains("model", ignoreCase = true)) -> L.agent.claudeTranscript.modelNotAvailable
                status != null && status >= 500 || msg.contains("overloaded", ignoreCase = true) -> L.agent.claudeTranscript.providerIsHavingProblems
                msg.contains("Connection refused", ignoreCase = true) || msg.contains("ECONN", ignoreCase = true) ||
                    msg.contains("timed out", ignoreCase = true) || msg.contains("ENOTFOUND", ignoreCase = true) -> L.agent.claudeTranscript.cannotReachTheProvider
                else -> L.agent.claudeTranscript.providerError
            }
        }

        private fun errorTitle(subtype: String, msg: String): String = when {
            msg.contains("login", ignoreCase = true) || msg.contains("auth", ignoreCase = true) -> L.agent.claudeTranscript.signInRequired
            msg.contains("rate", ignoreCase = true) || msg.contains("limit", ignoreCase = true) -> L.agent.claudeTranscript.usageLimitReached
            subtype == "error_max_turns" -> L.agent.claudeTranscript.turnLimitReached
            else -> L.agent.claudeTranscript.claudeError
        }

        private fun commandDisplay(text: String): String? {
            val name = Regex("<command-name>(.*?)</command-name>", RegexOption.DOT_MATCHES_ALL).find(text)?.groupValues?.get(1)?.trim()
                ?: return null
            val args = Regex("<command-args>(.*?)</command-args>", RegexOption.DOT_MATCHES_ALL).find(text)?.groupValues?.get(1)?.trim().orEmpty()
            return if (args.isBlank()) name else "$name $args"
        }

        private val contextTagRe = Regex(
            "<(ide_selection|ide_opened_file|system-reminder)>.*?</(ide_selection|ide_opened_file|system-reminder)>",
            RegexOption.DOT_MATCHES_ALL
        )

        private fun stripContextTags(text: String) = text.replace(contextTagRe, "").trim()

        private fun parseTime(ts: String?): Long? = ts?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() }

        /** Claude reports cache reads separately; the token pill shows prompt (uncached) + cached + output. */
        private fun ClaudeUsage.toTokenUsage(durationMs: Long = 0, costUsd: Double? = null): TokenUsage? {
            val prompt = input_tokens + cache_creation_input_tokens
            if (prompt + cache_read_input_tokens + output_tokens == 0) return null
            return TokenUsage(
                promptTokens = prompt,
                outputTokens = output_tokens,
                cachedTokens = cache_read_input_tokens,
                cacheCreationTokens = cache_creation_input_tokens,
                totalTokens = prompt + cache_read_input_tokens + output_tokens,
                durationMs = durationMs,
                costUsd = costUsd
            )
        }

        private fun ClaudeContentBlock.toAttachment(uuid: String, index: Int): ChatAttachment? {
            val src = source ?: return null
            // a bridge asked for media=refs saved the prompt's picture as a file of the chat: shown from there
            val savedPath = src.path?.takeIf { src.type == "path" && it.isNotBlank() }
            val savedUrl = savedPath?.let {
                AuthPreferences.currentBridgeHttpUrl.trimEnd('/') + "/api/claude/attachments/raw?path=" +
                    java.net.URLEncoder.encode(it, "UTF-8")
            }
            return when (type) {
                "image" -> InlineMediaStore.stored(ChatAttachment(
                    id = "${uuid}_att_$index",
                    name = "image_${index + 1}",
                    path = "",
                    isImage = true,
                    url = savedUrl,
                    mimeType = src.media_type,
                    base64 = if (src.type == "base64") src.data else null
                ))
                "document" -> InlineMediaStore.stored(ChatAttachment(
                    id = "${uuid}_att_$index",
                    name = title ?: "document_${index + 1}",
                    path = "",
                    url = savedUrl,
                    mimeType = src.media_type,
                    base64 = if (src.type == "base64") src.data else null
                ))
                else -> null
            }
        }
    }
}
