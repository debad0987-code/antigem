package ai.antigem.data.agent.kiro

import ai.antigem.data.agent.RunningCommand
import ai.antigem.data.agent.RunningCommandKillScope
import ai.antigem.data.agent.opencode.a
import ai.antigem.data.agent.opencode.long
import ai.antigem.data.agent.opencode.o
import ai.antigem.data.agent.opencode.obj
import ai.antigem.data.agent.opencode.str
import ai.antigem.domain.model.AgentKind
import ai.antigem.domain.model.ChatAttachment
import ai.antigem.domain.model.ChatMessage
import ai.antigem.domain.model.MessageRole
import ai.antigem.domain.model.ToolCall
import ai.antigem.domain.model.ToolType
import ai.antigem.i18n.L
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * One Kiro chat as the app shows it. Kiro speaks ACP: a turn starts with the user's prompt and the agent sends
 * `session/update` notifications for the text, its thinking and the tool cards (`tool_call`, `tool_call_update`).
 * Opening a chat calls `session/load`, which replays every update of the session (marked `_meta.kiro.replay`) with
 * whole texts, so the same [applyUpdate] fills both the live chat and a reopened one.
 *
 * Each prompt is one user message and everything Kiro did for it is one assistant message (the text, thoughts and
 * tool cards in the order they came). Not thread safe: the backend only touches it on its single worker.
 */
class KiroTranscript(var sessionId: String = "") {

    private class Turn(
        val id: String,
        val assistantId: String,
        var userText: String,
        val userAt: Long,
        val assistantAt: Long = userAt,
        val localClientId: String? = null,
        val attachmentNames: List<String> = emptyList(),
        val images: List<ChatAttachment> = emptyList(),
        val checkpointKey: String? = null
    ) {
        val blocks = mutableListOf<Block>()
        var ended = false
        var aborted = false
        var failed = false
        var stopReason: String? = null
        var model: String? = null
    }

    private sealed class Block {
        class Text(val sb: StringBuilder = StringBuilder()) : Block()
        class Thought(val sb: StringBuilder = StringBuilder()) : Block()
        class Tool(val callId: String) : Block()
        class Plan(var entries: JsonArray) : Block()
    }

    private class ToolInfo(val callId: String) {
        var title: String = ""
        var kind: String = ""
        var toolName: String = ""
        var rawInput: JsonObject? = null
        var locations: List<JsonObject> = emptyList()
        var content: JsonArray? = null
        var rawOutput: JsonObject? = null
        var status: String = ""
        var output: String = ""
        var isError: Boolean = false
        var startedAt: Long = 0L
    }

    private val turns = mutableListOf<Turn>()
    private val tools = LinkedHashMap<String, ToolInfo>()
    private var activeTurn: Turn? = null

    /** The chat's history is being replayed by `session/load`: live notifications are ignored meanwhile. */
    var replaying = false
        private set

    /** The assistant message the running turn is still writing (null when no turn runs). */
    var activeTurnKey: String? = null
        private set

    /** A line under the prompt that waits (Kiro is starting). */
    var startLine: String? = null

    /** Kiro is working on a turn (a prompt is in flight). */
    val isTurnActive: Boolean get() = activeTurn != null

    val isEmpty: Boolean get() = turns.isEmpty()

    private val errorCards = mutableListOf<Pair<Long, Pair<String, String>>>()

    // ------------------------------------------------------------------ input: the app's prompts

    /** A prompt sent from the app: shown at once; Kiro's live updates fill its reply. */
    fun addLocalPrompt(clientId: String, text: String, attachmentNames: List<String>, images: List<ChatAttachment> = emptyList(), checkpointKey: String? = null): String {
        val at = System.currentTimeMillis()
        val safe = safeId(clientId)
        val turn = Turn(id = "u_$safe", assistantId = "a_$safe", userText = text, userAt = at, localClientId = clientId,
            attachmentNames = attachmentNames, images = images, checkpointKey = checkpointKey)
        turns.add(turn)
        activeTurn = turn
        activeTurnKey = turn.assistantId
        return turn.assistantId
    }

    fun removeLocalPrompt(clientId: String) {
        if (clientId.isBlank()) return
        turns.removeAll { it.localClientId == clientId }
        if (activeTurn?.localClientId == clientId) {
            activeTurn = null
            activeTurnKey = null
        }
    }

    /** Kiro's `session/prompt` answered with [stopReason]. */
    fun finishTurn(stopReason: String?) {
        activeTurn?.let {
            it.ended = true
            it.stopReason = stopReason
            it.aborted = stopReason == "cancelled"
        }
        activeTurn = null
        activeTurnKey = null
    }

    /** Kiro failed the running turn (or it could not start): the turn ends and an error card is added. */
    fun failTurn(clientId: String?, title: String, message: String) {
        activeTurn?.let {
            it.ended = true
            it.failed = true
            it.stopReason = "error"
        }
        activeTurn = null
        activeTurnKey = null
        if (!clientId.isNullOrBlank()) {
            turns.firstOrNull { it.localClientId == clientId && !it.ended }?.let {
                it.ended = true
                it.failed = true
                it.stopReason = "error"
            }
        }
        addError(title, message)
    }

    /** The acp process exited (or the stream settled): nothing can still be running. */
    fun settleAll() {
        activeTurn?.let {
            it.ended = true
            it.stopReason = it.stopReason ?: "exited"
        }
        activeTurn = null
        activeTurnKey = null
    }

    /** A failure the app found itself: an error card at the end. */
    fun addError(title: String, message: String) {
        errorCards.add(System.currentTimeMillis() to (title to message))
    }

    // ------------------------------------------------------------------ input: Kiro's updates

    /** Drops what was shown and reads the replay of `session/load` afresh. */
    fun beginReplay() {
        turns.clear()
        tools.clear()
        activeTurn = null
        activeTurnKey = null
        errorCards.clear()
        replaying = true
    }

    fun endReplay() {
        replaying = false
        for (t in turns) t.ended = true
    }

    /** Applies one `session/update`'s `update` (or a normalized `tool_call_chunk`); true when something visible changed. */
    fun applyUpdate(update: JsonObject, replay: Boolean): Boolean {
        val su = update.str("sessionUpdate") ?: return false
        if (!replay && replaying) return false
        val now = System.currentTimeMillis()
        return when (su) {
            "user_message_chunk" -> {
                val text = update.o("content").str("text") ?: return false
                if (replay) {
                    val last = turns.lastOrNull()
                    if (last != null && last.blocks.isEmpty() && !last.ended && last.userText.isNotEmpty() && last.localClientId == null) {
                        last.userText += text
                    } else {
                        val n = turns.size
                        turns.add(Turn(id = "u_$n", assistantId = "a_$n", userText = text, userAt = now))
                    }
                    true
                } else {
                    // live, Kiro does not echo the prompt (the app already shows it); one from elsewhere starts a turn
                    if (activeTurn == null) {
                        val n = turns.size
                        val t = Turn(id = "u_live_$n", assistantId = "a_live_$n", userText = text, userAt = now)
                        turns.add(t)
                        activeTurn = t
                        activeTurnKey = t.assistantId
                        true
                    } else false
                }
            }
            "agent_message_chunk" -> {
                val text = update.o("content").str("text") ?: return false
                if (text.isEmpty()) return false
                val t = targetTurn(replay, now)
                val last = t.blocks.lastOrNull()
                if (last is Block.Text) last.sb.append(text) else t.blocks.add(Block.Text(StringBuilder(text)))
                true
            }
            "agent_thought_chunk" -> {
                val text = update.o("content").str("text") ?: return false
                if (text.isEmpty()) return false
                val t = targetTurn(replay, now)
                val last = t.blocks.lastOrNull()
                if (last is Block.Thought) last.sb.append(text) else t.blocks.add(Block.Thought(StringBuilder(text)))
                true
            }
            "tool_call_chunk", "tool_call" -> {
                val id = update.str("toolCallId") ?: return false
                val info = tools.getOrPut(id) { ToolInfo(id) }
                if (info.startedAt == 0L) info.startedAt = now
                update.str("title")?.takeIf { it.isNotBlank() }?.let { info.title = it }
                update.str("kind")?.takeIf { it.isNotBlank() }?.let { info.kind = it }
                if (su == "tool_call") {
                    update.o("rawInput")?.let { info.rawInput = it }
                    update.a("locations")?.let { info.locations = it.mapNotNull { e -> e.obj() } }
                    update.a("content")?.let { info.content = it }
                    update.o("_meta").o("kiro").str("toolName")?.takeIf { it.isNotBlank() }?.let { info.toolName = it }
                }
                ensureToolBlock(targetTurn(replay, now), id)
                true
            }
            "tool_call_update" -> {
                val id = update.str("toolCallId") ?: return false
                val info = tools.getOrPut(id) { ToolInfo(id) }
                update.str("title")?.takeIf { it.isNotBlank() }?.let { info.title = it }
                update.str("kind")?.takeIf { it.isNotBlank() }?.let { info.kind = it }
                update.str("status")?.takeIf { it.isNotBlank() }?.let { info.status = it }
                update.o("rawInput")?.let { info.rawInput = it }
                update.a("locations")?.let { if (it.isNotEmpty()) info.locations = it.mapNotNull { e -> e.obj() } }
                update.a("content")?.let { info.content = it }
                update.o("rawOutput")?.let {
                    info.rawOutput = it
                    val text = outputText(it)
                    if (text.isNotBlank()) info.output = text
                    if (it.containsKey("error") || it.str("isError") == "true") info.isError = true
                }
                if (info.output.isBlank()) contentText(info.content)?.takeIf { it.isNotBlank() }?.let { info.output = it }
                ensureToolBlock(targetTurn(replay, now), id)
                true
            }
            "plan" -> {
                val entries = update.a("entries") ?: JsonArray(emptyList())
                val t = targetTurn(replay, now)
                val last = t.blocks.lastOrNull()
                if (last is Block.Plan) last.entries = entries else t.blocks.add(Block.Plan(entries))
                true
            }
            else -> false
        }
    }

    private fun targetTurn(replay: Boolean, now: Long): Turn {
        if (replay) return turns.lastOrNull() ?: Turn(id = "u_r", assistantId = "a_r", userText = "", userAt = now).also { turns.add(it) }
        activeTurn?.let { return it }
        // live updates after the prompt call returned (or a turn started elsewhere): keep them at the end
        val t = turns.lastOrNull()?.takeIf { !it.ended && it.localClientId != null }
            ?: Turn(id = "u_live", assistantId = "a_live", userText = "", userAt = now).also { turns.add(it) }
        activeTurn = t
        activeTurnKey = t.assistantId
        return t
    }

    private fun ensureToolBlock(t: Turn, callId: String) {
        if (t.blocks.any { it is Block.Tool && it.callId == callId }) return
        t.blocks.add(Block.Tool(callId))
    }

    // ------------------------------------------------------------------ output

    /** The chat as messages. [awaiting]: tool call ids waiting for an approval (their cards say so). */
    fun toChatMessages(conversationId: String, awaiting: Set<String>): List<ChatMessage> {
        val out = ArrayList<ChatMessage>(turns.size * 2 + errorCards.size + 1)
        for (t in turns) {
            val live = t === activeTurn || (t.localClientId != null && !t.ended && activeTurnKey == t.assistantId)
            if (t.userText.isNotEmpty() || t.localClientId != null) {
                val (text, files) = ai.antigem.data.files.AttachedFiles.extract(t.userText, t.id)
                out.add(ChatMessage(
                    id = t.id, conversationId = conversationId, role = MessageRole.USER,
                    content = text + attachmentsSuffix(t.attachmentNames),
                    attachments = t.images + files, createdAt = t.userAt, checkpointKey = t.checkpointKey ?: t.id
                ))
            }
            val hasBlocks = t.blocks.isNotEmpty()
            if (hasBlocks || live) {
                val content = mutableListOf<String>()
                val thoughts = mutableListOf<String>()
                val toolCalls = mutableListOf<ToolCall>()
                val seen = HashSet<String>()
                for ((i, b) in t.blocks.withIndex()) {
                    when (b) {
                        is Block.Text -> b.sb.toString().trim().takeIf { it.isNotBlank() }?.let { content.add(it) }
                        is Block.Thought -> b.sb.toString().trim().takeIf { it.isNotBlank() }?.let {
                            val streaming = live && i == t.blocks.lastIndex
                            content.add("<!-- thought${if (streaming) ":streaming" else ""} -->\n$it\n<!-- /thought -->")
                            thoughts.add(it)
                        }
                        is Block.Tool -> {
                            if (!seen.add(b.callId)) continue
                            val info = tools[b.callId] ?: continue
                            val call = toolCall(info, awaiting, live)
                            toolCalls.add(call)
                            content.add("<!-- tool_call:${call.id} -->")
                        }
                        is Block.Plan -> planText(b.entries)?.let { content.add(it) }
                    }
                }
                if (live && content.isEmpty() && thoughts.isEmpty()) {
                    content.add("*${L.agent.kiroTranscript.working}*")
                }
                out.add(ChatMessage(
                    id = t.assistantId, conversationId = conversationId, role = MessageRole.ASSISTANT,
                    content = content.joinToString("\n\n").trim(),
                    thoughtText = thoughts.joinToString("\n\n").trim().takeIf { it.isNotBlank() },
                    toolCalls = toolCalls,
                    isStreaming = live, createdAt = t.assistantAt, modelId = t.model
                ))
            }
        }
        if (startLine != null && isTurnActive) {
            out.add(ChatMessage(
                id = "kiro_starting", conversationId = conversationId, role = MessageRole.ASSISTANT,
                content = "*$startLine*", createdAt = System.currentTimeMillis(), isStreaming = true
            ))
        }
        for ((at, e) in errorCards) {
            out.add(ChatMessage(
                id = "err_$at", conversationId = conversationId, role = MessageRole.ASSISTANT,
                content = errorMarker(e.first, e.second), createdAt = at
            ))
        }
        return out
    }

    private fun attachmentsSuffix(names: List<String>) =
        names.takeIf { it.isNotEmpty() }?.let { "\n\n📎 " + it.joinToString(", ") }.orEmpty()

    private fun planText(entries: JsonArray): String? {
        val lines = entries.mapNotNull { it.obj() }.mapNotNull { e ->
            val text = e.str("content")?.trim()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val mark = when (e.str("status")) {
                "completed" -> "☑"
                "in_progress", "inProgress" -> "◐"
                else -> "☐"
            }
            "$mark $text"
        }
        return lines.takeIf { it.isNotEmpty() }?.joinToString("\n")
    }

    // ------------------------------------------------------------------ tools

    /** Shell tool calls of the running turn that are still executing (not awaiting approval). */
    fun runningCommands(conversationId: String, awaiting: Set<String>): List<RunningCommand> {
        val turn = activeTurn ?: return emptyList()
        if (turn.ended) return emptyList()
        return turn.blocks.mapNotNull { block ->
            if (block !is Block.Tool) return@mapNotNull null
            val info = tools[block.callId] ?: return@mapNotNull null
            if (info.callId in awaiting || !isShellInfo(info)) return@mapNotNull null
            if (info.isError) return@mapNotNull null
            val stillRunning = info.status.isBlank() || info.status.equals("in_progress", true) || info.status.equals("pending", true)
            if (!stillRunning) return@mapNotNull null
            val raw = info.rawInput
            val title = info.title.removePrefix("Running:").trim()
            val command = raw.str("command") ?: title.ifBlank { info.toolName.ifBlank { "shell" } }
            RunningCommand(
                agent = AgentKind.KIRO, conversationId = conversationId, id = safeId(info.callId),
                command = command, startedAtMs = info.startedAt.takeIf { it > 0 } ?: System.currentTimeMillis(),
                isBackground = false, killScope = RunningCommandKillScope.TURN, turnId = activeTurnKey,
                toolCallId = safeId(info.callId), startTimeEstimated = info.startedAt == 0L
            )
        }
    }

    private fun isShellInfo(info: ToolInfo): Boolean {
        val toolName = info.toolName.ifBlank { info.rawInput.str("__tool_name").orEmpty() }.lowercase()
        return toolName == "shell" || info.kind.equals("execute", true)
    }

    private fun toolCall(info: ToolInfo, awaiting: Set<String>, live: Boolean): ToolCall {
        val raw = info.rawInput
        val toolName = info.toolName.ifBlank { raw.str("__tool_name").orEmpty() }
        val kind = info.kind.lowercase()
        val n = toolName.lowercase()
        val loc = info.locations.firstOrNull()
        val locPath = loc.str("path")
        val rawPath = raw.str("path") ?: raw.str("file_path") ?: raw.str("filePath")
        val path = locPath ?: rawPath
        val status = when {
            info.callId in awaiting -> "PENDING_APPROVAL"
            info.status.equals("failed", true) || info.status.equals("error", true) || info.isError -> "FAILED"
            info.status.equals("completed", true) -> "SUCCESS"
            info.status.equals("in_progress", true) || info.status.equals("pending", true) || info.status.isBlank() ->
                if (live) "RUNNING" else "TERMINATED"
            else -> if (live) "RUNNING" else "SUCCESS"
        }
        val output = info.output.let { if (it.length > MAX_OUTPUT) it.take(MAX_OUTPUT) + "\n…" else it }
        val id = safeId(info.callId)
        val title = info.title.trim()
        val fileName = path?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        fun card(type: ToolType, command: String, out: String = output, shownName: String = toolName.ifBlank { "tool" },
                 filePath: String? = path, firstLine: Int? = null, created: Boolean = false,
                 st: String = status) =
            ToolCall(id = id, name = shownName, toolType = type, command = command.ifBlank { shownName }, status = st, output = out,
                interactionType = "kiro", filePath = filePath, firstLine = firstLine, createdFile = created)

        return when {
            n == "shell" || kind == "execute" ->
                card(ToolType.BASH, raw.str("command") ?: title.removePrefix("Running:").trim().ifBlank { title })
            n == "read" || kind == "read" -> {
                val operations = raw.a("operations").orEmpty().mapNotNull { it.obj() }
                val cmd = fileName ?: path ?: operations.firstOrNull()?.str("path")?.substringAfterLast('/') ?: title
                card(ToolType.VIEW_FILE, cmd, filePath = path ?: operations.firstOrNull()?.str("path"), firstLine = loc.long("line")?.toInt())
            }
            n == "write" -> {
                val diff = diffOf(info).ifBlank {
                    raw.str("content")?.trimEnd('\n')?.lines()?.take(MAX_DIFF_LINES)?.joinToString("\n") { "+$it" }.orEmpty()
                }.ifBlank { output }
                val created = raw.str("command") == "create" || info.content.orEmpty().any { b ->
                    val d = b.obj() ?: return@any false
                    d.str("type") == "diff" && d.str("oldText").isNullOrBlank()
                }
                card(ToolType.EDIT_FILE, fileName ?: L.agent.kiroTranscript.writeFile, out = diff, created = created)
            }
            n == "edit" || n == "str_replace" || n == "multi_edit" || kind == "edit" -> {
                val diff = diffOf(info).ifBlank { editDiff(raw) }.ifBlank { output }
                card(ToolType.EDIT_FILE, fileName ?: L.agent.kiroTranscript.editFile, out = diff)
            }
            n == "grep" || n == "search" || n == "grep_search" || (kind == "search" && n != "glob" && n != "find") ->
                card(ToolType.GREP_SEARCH, listOfNotNull(raw.str("pattern") ?: raw.str("query") ?: title.takeIf { it.isNotBlank() }, raw.str("path") ?: path).joinToString(" · "))
            n == "glob" || n == "find" || n == "list" || n == "ls" || n == "file_search" ->
                card(ToolType.FIND, raw.str("pattern") ?: raw.str("query") ?: path ?: title)
            n == "web_fetch" || kind == "fetch" ->
                card(ToolType.READ_URL, raw.str("url") ?: title)
            n == "web_search" || n == "websearch" ->
                card(ToolType.SEARCH_WEB, raw.str("query") ?: title)
            n.startsWith("mcp__") || n.startsWith("mcp_") || raw.str("server") != null -> {
                val server = raw.str("server").orEmpty()
                val tool = raw.str("tool") ?: raw.str("name") ?: toolName
                card(ToolType.MCP, if (server.isNotBlank()) "$server · $tool" else tool)
            }
            else -> card(ToolType.UNKNOWN, title.ifBlank { toolName.ifBlank { "tool" } })
        }
    }

    private fun diffOf(info: ToolInfo): String {
        val parts = info.content.orEmpty().mapNotNull { it.obj() }
            .filter { it.str("type") == "diff" }
            .map { (it.str("oldText") ?: "") to (it.str("newText") ?: "") }
        if (parts.isEmpty()) return ""
        return parts.joinToString("\n …\n") { (old, new) -> diffLines(old, new) }
    }

    private fun editDiff(raw: JsonObject?): String {
        if (raw == null) return ""
        val old = raw.str("oldText") ?: raw.str("oldStr") ?: raw.str("old_string") ?: raw.str("oldString")
        val new = raw.str("newText") ?: raw.str("newStr") ?: raw.str("new_string") ?: raw.str("newString")
        if (old == null && new == null) return ""
        return diffLines(old.orEmpty(), new.orEmpty())
    }

    private fun diffLines(old: String, new: String): String =
        (old.trimEnd('\n').takeIf { it.isNotEmpty() }?.lines()?.map { "-$it" }.orEmpty() +
            new.trimEnd('\n').takeIf { it.isNotEmpty() }?.lines()?.map { "+$it" }.orEmpty())
            .take(MAX_DIFF_LINES).joinToString("\n")

    /** Text of a `rawOutput` (`{items:[{Text:"…"}]}` for most tools). */
    private fun outputText(raw: JsonObject?): String {
        if (raw == null) return ""
        val items = raw.a("items")
        if (items != null) {
            val parts = items.mapNotNull { item ->
                val o = item.obj() ?: return@mapNotNull item.toString().takeIf { it.isNotBlank() }
                o.str("Text") ?: o.str("text") ?: o.toString().takeIf { it != "{}" }
            }
            if (parts.isNotEmpty()) return parts.joinToString("\n")
        }
        raw.str("text")?.let { return it }
        raw.str("Text")?.let { return it }
        raw.str("output")?.let { return it }
        raw.str("error")?.let { return it }
        return ""
    }

    private fun contentText(content: JsonArray?): String? {
        val parts = content.orEmpty().mapNotNull { it.obj() }.mapNotNull { b ->
            when (b.str("type")) {
                "content" -> b.o("content").str("text") ?: b.str("text")
                "text" -> b.str("text")
                "diff" -> (b.str("path")?.let { "$it\n" } ?: "") + diffLines(b.str("oldText") ?: "", b.str("newText") ?: "")
                else -> null
            }?.takeIf { it.isNotBlank() }
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString("\n")
    }

    companion object {
        private const val MAX_OUTPUT = 200_000
        private const val MAX_DIFF_LINES = 400
        private val UNSAFE_ID = Regex("[^A-Za-z0-9_-]")

        /** Ids as the chat renderer's markers accept them. */
        fun safeId(raw: String): String = raw.replace(UNSAFE_ID, "_")

        fun errorMarker(title: String, message: String): String {
            val err = buildJsonObject {
                put("title", title)
                put("userMessage", message)
                put("shortError", message)
                put("fullError", "")
            }
            return "<!-- error -->\n${KiroJson.encodeToString(JsonObject.serializer(), err)}\n<!-- /error -->"
        }
    }
}
