package ai.antigem.data.agent.opencode

import ai.antigem.domain.model.ChatMessage
import ai.antigem.domain.model.ChoiceOption
import ai.antigem.domain.model.ChoiceQuestion
import ai.antigem.domain.model.ChoiceQuestionnaire
import ai.antigem.domain.model.MessageRole
import ai.antigem.domain.model.TokenUsage
import ai.antigem.domain.model.ToolCall
import ai.antigem.domain.model.ToolType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import ai.antigem.i18n.L

val OpenCodeJson = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true; isLenient = true }

/**
 * One OpenCode chat as the app shows it. OpenCode's v2 messages (`GET /session/{id}/message`) and its live events
 * (`/event`) describe the same thing — user prompts, assistant steps made of text / reasoning / tool parts — so both
 * are folded into the same model here and rendered into [ChatMessage]s. Consecutive assistant steps after a prompt
 * become one assistant message (like a Claude turn), with their token usage summed.
 *
 * Not thread safe: the backend only touches it on its single worker.
 */
class OpenCodeTranscript(var sessionId: String = "") {

    class Part(val key: String, val kind: Kind) {
        enum class Kind { TEXT, REASONING, TOOL }
        val text = StringBuilder()
        /** Bumped when [text] is replaced (not appended to): with its length it tells whether the text changed. */
        var textRev = 0
        var streaming = false
        // tool
        var toolName: String = ""
        var toolStatus: String = "RUNNING"
        var toolInput: JsonObject = JsonObject(emptyMap())
        var toolOutput: String = ""
        var toolError: String? = null
        var startedAt: Long? = null
        var endedAt: Long? = null
        /** How long the call waited before it ran (stored chats: time.ran − time.created). */
        var waitedMs: Long? = null
        var exitCode: Int? = null
        /** Waiting for a permission reply (status shown as such; the request itself is in [pendingPermissions]). */
        var awaitingPermission = false
        /** Its big texts came cut (a message list's preview): opening its card reads the message whole ([applyFullMessage]). */
        var detailPending = false
        /** The question tool's answers, one list per question (its result's metadata.answers). */
        var toolAnswers: List<List<String>>? = null
        /** What the tool's metadata tells beyond its text (stored and live alike): see [ToolMeta]. */
        var toolMeta: ToolMeta? = null
        /** Pictures in the result (an image read), kept as files. */
        var toolImages: List<ai.antigem.domain.model.ChatAttachment> = emptyList()
        /** A notice about another chat (a subagent's result): its card links there. */
        var linkedSession: String? = null
        /**
         * A read whose [toolOutput] had its line numbers taken off when it arrived ([keepReadLines]): the number of its
         * first line, and how many lines it has. Done once there, not on every update the newest reply is made anew.
         */
        var readFirstLine: Int? = null
        var readLineCount = 0
        /** The card made last time: given again while nothing in it changed (see stableToolCall). */
        var lastCall: ToolCall? = null
    }

    /**
     * A tool's metadata, as far as the card shows it: the signal that killed a shell, the id of a shell left running in
     * the background, a code-mode run (execute) that failed although its status says completed, a cut output (and
     * where the whole of it is), the calls a code-mode run made, and an edit's diff (metadata.files[].patch).
     */
    class ToolMeta(
        val signal: String?,
        val backgroundShell: String?,
        val failed: Boolean,
        val truncated: Boolean,
        val truncatedPath: String?,
        val innerCalls: List<String>,
        val diff: String?,
        /** A subagent call's child session (metadata.sessionID). */
        val childSession: String? = null
    )

    class Msg(val id: String, val role: String, var created: Long) {
        // user
        var text: String = ""
        var attachmentNames: List<String> = emptyList()
        /** Images sent with the prompt, shown as previews (OpenCode keeps their data with the message). */
        var images: List<ai.antigem.domain.model.ChatAttachment> = emptyList()
        // assistant
        val parts = mutableListOf<Part>()
        var model: String? = null
        var agent: String? = null
        var inputTokens = 0L
        var outputTokens = 0L
        var reasoningTokens = 0L
        var cacheRead = 0L
        var cacheWrite = 0L
        var cost = 0.0
        var completed: Long? = null
        var finish: String? = null
        var error: String? = null
        var errorTitle: String? = null
        /** The provider rejected the account (expired sign-in, invalid key): the card offers to reconnect. */
        var errorAuth = false
        /** The user message was sent from the app and is not confirmed by OpenCode yet. */
        var pending = false
        /** Made in the app (a prompt just sent, an error card): kept until the stored history has it. */
        var local = false
    }

    class Permission(
        val id: String,
        val sessionId: String,
        val action: String,
        val resources: List<String>,
        val save: List<String>,
        val toolCallId: String?,
        val messageId: String?,
        val metadata: JsonObject
    )

    class Form(
        val id: String, val sessionId: String, val title: String, val fields: List<JsonObject>,
        val metadata: JsonObject = JsonObject(emptyMap())
    ) {
        /** Question prompt → field key (the question panel answers by prompt text). */
        val keyByPrompt = HashMap<String, String>()
        /** Keys of the fields shown as questions, in order (answers come back in this order). */
        var questionKeys: List<String> = emptyList()
        /** Made by OpenCode's question tool: each field is one question (title = its short header). */
        val isQuestion: Boolean get() = metadata.str("kind") == "question"
        /** Id of the question tool call that asked it, null for other forms. */
        val toolCallId: String? get() = metadata.o("tool").str("id")?.takeIf { it.isNotBlank() }
    }

    private val messages = LinkedHashMap<String, Msg>()
    val pendingPermissions = LinkedHashMap<String, Permission>()
    val pendingForms = LinkedHashMap<String, Form>()

    /** A turn is running (OpenCode's execution.started … succeeded / failed / interrupted). */
    var isTurnActive = false
        private set

    /** Last retry notice while the provider is busy ("Retrying (attempt 3): overloaded"). */
    var retryNotice: String? = null
        private set
    var compacting = false
        private set
    /** Bumped on live compaction lifecycle changes so an older in-flight reload won't clobber live state. */
    var compactionEventSeq = 0L
        private set
    var lastTitle: String? = null
        private set

    fun reset(id: String) {
        sessionId = id
        messages.clear(); shellResults.clear(); subagentResults.clear()
        made = HashMap()
        pendingPermissions.clear()
        pendingForms.clear()
        isTurnActive = false
        retryNotice = null
        compacting = false
        lastTitle = null
    }

    val isEmpty get() = messages.isEmpty()

    // ------------------------------------------------------------------ history

    /** Replaces everything with the stored messages ([items] newest or oldest first, both work). */
    fun loadHistory(items: List<JsonObject>, active: Boolean, preserveLiveCompacting: Boolean = false) {
        // prompts sent a moment ago (and the app's own error cards) that the stored list does not show yet stay visible:
        // without this a prompt sent while the previous turn's history was loading vanished, and its reply was glued
        // to the answer before it
        val storedIds = items.mapNotNull { it.str("id") }.toHashSet()
        val keep = messages.values.filter { (it.local || it.pending) && it.id !in storedIds }
        messages.clear(); shellResults.clear(); subagentResults.clear()
        val sorted = items.sortedWith(STORED_ORDER)
        for (m in sorted) applyStored(m)
        if (keep.isNotEmpty()) {
            val merged = (messages.values + keep).sortedBy { it.created }
            messages.clear()
            for (m in merged) messages[m.id] = m
        }
        syncActiveState(sorted, active, preserveLiveCompacting)
    }

    /**
     * True when [page] (the newest stored messages) reaches back to a message this transcript already holds from the
     * stored list: then [mergeHistory] with it is enough, nothing between is missing.
     */
    fun reachesKnown(page: List<JsonObject>): Boolean {
        val oldest = page.filter { it.str("type") in MESSAGE_TYPES }.minWithOrNull(STORED_ORDER) ?: return false
        val known = messages[oldest.str("id") ?: return false] ?: return false
        return !known.local && !known.pending
    }

    /**
     * Brings the transcript up to date with the newest stored messages only ([items], see [reachesKnown]): they replace
     * what is held from the oldest of them on (a message removed there since, e.g. by a revert in another client, goes
     * too), older messages stay as they are. Prompts sent a moment ago and the app's own error cards stay until the
     * stored list has them, as in [loadHistory].
     */
    fun mergeHistory(items: List<JsonObject>, active: Boolean, preserveLiveCompacting: Boolean = false) {
        val sorted = items.sortedWith(STORED_ORDER)
        val from = sorted.firstOrNull { it.str("type") in MESSAGE_TYPES }?.o("time").long("created")
        if (from == null) {
            loadHistory(items, active, preserveLiveCompacting)
            return
        }
        val storedIds = items.mapNotNull { it.str("id") }.toHashSet()
        val held = messages.values.iterator()
        while (held.hasNext()) {
            val m = held.next()
            if (m.id in storedIds || (!m.local && !m.pending && m.created > from)) held.remove()
        }
        for (m in sorted) applyStored(m)
        // the merged messages came last: back in time order (a stable sort keeps the stored order of equal times)
        val ordered = messages.values.sortedBy { it.created }
        messages.clear()
        for (m in ordered) messages[m.id] = m
        syncActiveState(sorted, active, preserveLiveCompacting)
    }

    private fun syncActiveState(sorted: List<JsonObject>, active: Boolean, preserveLiveCompacting: Boolean) {
        isTurnActive = active
        val hasRunningCompaction = sorted.any { it.str("type") == "compaction" && it.str("status") == "running" }
        compacting = when {
            !active -> false
            preserveLiveCompacting -> compacting
            else -> hasRunningCompaction
        }
        if (!active) {
            retryNotice = null
            for (msg in messages.values) for (part in msg.parts) {
                part.streaming = false
                if (part.kind == Part.Kind.TOOL && part.toolStatus == "RUNNING") part.toolStatus = "TERMINATED"
            }
        }
    }

    private fun applyStored(m: JsonObject) {
        val id = m.str("id") ?: return
        val created = m.o("time").long("created") ?: 0L
        when (m.str("type")) {
            "user" -> {
                val msg = Msg(id, "user", created)
                msg.text = m.str("text") ?: m.o("payload").str("text") ?: ""
                val files = (m.a("files") ?: m.o("payload").a("files")).orEmpty().mapNotNull { it.obj() }
                // a stored file is {data (base64), mime, source, name}: images become previews, the rest a name
                val images = files.mapIndexedNotNull { i, f ->
                    val mime = f.str("mime").orEmpty()
                    val data = f.str("data").orEmpty()
                    if (!mime.startsWith("image/") || data.isBlank()) null
                    else ai.antigem.domain.model.ChatAttachment(
                        id = "${id}_img_$i", name = f.str("name") ?: "image", path = "", isImage = true, mimeType = mime, base64 = data
                    )
                }
                // their data is kept as files: the message holds only the paths for the rest of the chat
                msg.images = ai.antigem.data.media.InlineMediaStore.stored(images)
                msg.attachmentNames = files.filter { f -> !(f.str("mime").orEmpty().startsWith("image/") && !f.str("data").isNullOrBlank()) }
                    .mapNotNull { it.str("name") ?: it.str("uri")?.substringAfterLast('/') }
                messages[id] = msg
            }
            "assistant" -> {
                val msg = Msg(id, "assistant", created)
                msg.model = modelRef(m.o("model"))
                msg.agent = m.str("agent")
                msg.completed = m.o("time").long("completed")
                msg.finish = m.str("finish")
                applyTokens(msg, m.o("tokens"), m.dbl("cost"))
                m.o("error")?.let { setError(msg, it) }
                // the provider failed and OpenCode tried again: say so (live it was only a passing notice)
                m.o("retry")?.let { r ->
                    msg.parts.add(noticePart("retry:$id", L.agent.openCodeTranscript.retriedAttempt(r.long("attempt") ?: 2),
                        r.o("error").str("message").orEmpty(), "SUCCESS"))
                }
                var textN = 0
                var reasoningN = 0
                for (c in m.a("content").orEmpty()) {
                    val co = c.obj() ?: continue
                    when (co.str("type")) {
                        "text" -> Part("text:${textN++}", Part.Kind.TEXT).also { it.text.append(co.str("text").orEmpty()); msg.parts.add(it) }
                        "reasoning" -> Part("reasoning:${reasoningN++}", Part.Kind.REASONING).also { it.text.append(co.str("text").orEmpty()); msg.parts.add(it) }
                        "tool" -> {
                            val p = Part("tool:${co.str("id")}", Part.Kind.TOOL)
                            p.detailPending = co.containsKey("antigem_full_size")
                            p.toolName = co.str("name").orEmpty()
                            val state = co.o("state")
                            state.o("input")?.let { p.toolInput = it }
                            p.toolOutput = contentText(state.a("content"))
                            p.toolStatus = when (state.str("status")) {
                                "completed" -> "SUCCESS"
                                "error", "failed" -> "FAILED"
                                else -> "RUNNING"
                            }
                            state.o("error")?.let { p.toolError = it.str("message"); if (p.toolStatus == "RUNNING") p.toolStatus = "FAILED" }
                            state.o("metadata").long("exit")?.let { p.exitCode = it.toInt() }
                            p.toolAnswers = answersOf(state.o("metadata"))
                            p.toolMeta = toolMetaOf(state.o("metadata"))
                            p.toolImages = contentImages(state.a("content"), p.key, detailPending = p.detailPending)
                            keepReadLines(p)
                            p.startedAt = co.o("time").long("ran") ?: co.o("time").long("created")
                            p.waitedMs = co.o("time").long("ran")?.let { ran -> co.o("time").long("created")?.let { ran - it } }?.takeIf { it > 0 }
                            p.endedAt = co.o("time").long("completed")
                            msg.parts.add(p)
                        }
                    }
                }
                messages[id] = msg
            }
            "idle" -> {
                // a failed run leaves its error on the idle marker
                if (m.str("outcome") == "failed") {
                    m.o("error")?.let { err -> lastAssistant()?.let { setError(it, err) } }
                }
            }
            // background results, subagent results, model / agent switches: a System card each (they were dropped)
            "synthetic" -> messages[id] = syntheticNotice(id, created, m)
            "system" -> if (m.o("metadata").str("notice") != "instructions") {
                // instruction updates ("Today's date is…", AGENTS.md changed) come with every prompt: not shown
                messages[id] = noticeMsg(id, created, m.str("description") ?: L.agent.openCodeTranscript.systemNote, m.str("text").orEmpty())
            }
            "model-switched" -> messages[id] = switchNotice(id, created, L.agent.openCodeTranscript.modelSwitched,
                modelRef(m.o("previous")), modelRef(m.o("model")))
            "agent-switched" -> messages[id] = switchNotice(id, created, L.agent.openCodeTranscript.agentSwitched,
                m.str("previous"), m.str("agent"))
            "compaction", "summary" -> {
                when (m.str("status")) {
                    "running" -> {
                        // Still running: tracked via `compacting`, not rendered as a completed summary card.
                    }
                    "failed" -> {
                        messages[id] = compactionFailedNotice(id, created, m.o("error"))
                    }
                    "completed", null -> {
                        val msg = Msg(id, "summary", created)
                        msg.text = m.str("text")?.takeIf { it.isNotBlank() }
                            ?: m.str("summary")?.takeIf { it.isNotBlank() }
                            ?: L.agent.openCodeTranscript.theConversationWasCompacted
                        messages[id] = msg
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ live events

    /** The prompt was sent from the app: shown at once (OpenCode confirms it with the same id). */
    fun addLocalPrompt(id: String, text: String, attachmentNames: List<String>, images: List<ai.antigem.domain.model.ChatAttachment> = emptyList()) {
        val msg = Msg(id, "user", System.currentTimeMillis())
        msg.text = text
        msg.attachmentNames = attachmentNames
        msg.images = images
        msg.pending = true
        msg.local = true
        messages[id] = msg
        isTurnActive = true
        retries = 0
    }

    /** Removes a prompt shown before OpenCode had it (a command: OpenCode adds its own message for it). */
    fun dropLocal(id: String) {
        if (messages[id]?.local == true) messages.remove(id)
    }

    /** Retries OpenCode scheduled in the current turn (provider busy / rate limited). */
    var retries = 0
        private set

    /** The prompt the assistant message [assistantId] answers (the user message right before its turn). */
    fun promptBefore(assistantId: String): Msg? {
        var lastUser: Msg? = null
        for (m in messages.values) {
            if (m.id == assistantId) return lastUser
            if (m.role == "user") lastUser = m
        }
        return null
    }

    fun userMessage(id: String): Msg? = messages[id]?.takeIf { it.role == "user" }

    /** The newest step model since the last prompt delivered to OpenCode, if it has started a step. */
    internal fun currentTurnModel(): String? {
        var model: String? = null
        for (message in messages.values) {
            if (message.role == "user" && !message.local) model = null
            if (message.role == "assistant" && message.model != null) model = message.model
        }
        return model
    }

    /** The user's prompts in this chat, oldest first (as sent: hidden blocks included). */
    fun userPrompts(): List<String> = messages.values.filter { it.role == "user" }.map { it.text }

    /**
     * The turn waits for the model itself: no command or tool is running, nothing waits for the user. Only then does
     * a long silence mean the provider is stuck.
     */
    val isWaitingOnModel: Boolean
        get() = isTurnActive && pendingPermissions.isEmpty() && pendingForms.isEmpty() && !compacting &&
            messages.values.none { m -> m.parts.any { it.kind == Part.Kind.TOOL && it.toolStatus == "RUNNING" && !it.awaitingPermission } }

    fun setNotice(text: String?) { retryNotice = text }

    fun clearCompacting() {
        if (compacting) compactionEventSeq++
        compacting = false
    }

    fun removeLocalPrompt(id: String) {
        if (messages[id]?.pending == true) messages.remove(id)
    }

    /** Applies one event of this session; returns true when something visible changed. */
    fun apply(type: String, d: JsonObject): Boolean {
        when (type) {
            "session.execution.started" -> { isTurnActive = true; retryNotice = null; retries = 0 }
            "session.execution.succeeded", "session.idle" -> endTurn(null)
            "session.execution.interrupted" -> endTurn(null)
            "session.execution.failed" -> endTurn(d.o("error"))
            "session.inbox.enqueued" -> {
                val id = d.str("inboxID") ?: return false
                val item = d.o("item")
                if (item.str("type") != "user") return false
                val existing = messages[id]
                if (existing != null) {
                    existing.pending = false
                    return false
                }
                val msg = Msg(id, "user", System.currentTimeMillis())
                msg.text = item.o("payload").str("text").orEmpty()
                messages[id] = msg
            }
            "session.inbox.delivered" -> messages[d.str("inboxID")]?.pending = false
            "session.inbox.cancelled" -> messages.remove(d.str("inboxID"))
            "session.step.started" -> {
                isTurnActive = true
                retryNotice = null
                if (compacting) {
                    compacting = false
                    compactionEventSeq++
                }
                val msg = assistant(d.str("assistantMessageID") ?: return false, d.long("started"))
                msg.model = modelRef(d.o("model")) ?: msg.model
                msg.agent = d.str("agent") ?: msg.agent
            }
            "session.step.ended" -> {
                val msg = messages[d.str("assistantMessageID")] ?: return false
                msg.finish = d.str("finish")
                msg.completed = System.currentTimeMillis()
                applyTokens(msg, d.o("tokens"), d.dbl("cost"))
                msg.parts.forEach { it.streaming = false }
            }
            "session.step.failed" -> {
                val msg = messages[d.str("assistantMessageID")] ?: return false
                d.o("error")?.let { setError(msg, it) }
                msg.parts.forEach { it.streaming = false }
            }
            "session.text.started", "session.text.delta", "session.text.ended",
            "session.reasoning.started", "session.reasoning.delta", "session.reasoning.ended" -> {
                val msg = assistant(d.str("assistantMessageID") ?: return false, null)
                val reasoning = type.startsWith("session.reasoning")
                val key = (if (reasoning) "reasoning:" else "text:") + (d.long("ordinal") ?: 0L)
                val part = msg.parts.find { it.key == key }
                    ?: Part(key, if (reasoning) Part.Kind.REASONING else Part.Kind.TEXT).also { msg.parts.add(it) }
                when {
                    type.endsWith(".started") -> { part.streaming = true; retryNotice = null }
                    type.endsWith(".delta") -> { part.text.append(d.str("delta").orEmpty()); part.streaming = true; retryNotice = null }
                    else -> {
                        d.str("text")?.let { part.text.setLength(0); part.text.append(it); part.textRev++ }
                        part.streaming = false
                    }
                }
            }
            "session.tool.input.started", "session.tool.input.ended", "session.tool.called",
            "session.tool.progress", "session.tool.success", "session.tool.failed" -> {
                val msg = assistant(d.str("assistantMessageID") ?: return false, null)
                val toolId = d.str("id") ?: return false
                val key = "tool:$toolId"
                val part = msg.parts.find { it.key == key } ?: Part(key, Part.Kind.TOOL).also { msg.parts.add(it) }
                d.str("name")?.let { part.toolName = it }
                when (type) {
                    "session.tool.input.started" -> { part.toolStatus = "RUNNING"; part.startedAt = System.currentTimeMillis() }
                    "session.tool.input.ended" -> d.str("text")?.let { t ->
                        runCatching { OpenCodeJson.parseToJsonElement(t) }.getOrNull().obj()?.let { part.toolInput = it }
                    }
                    "session.tool.called" -> d.o("input")?.let { part.toolInput = it }
                    "session.tool.progress" -> d.o("metadata").let { md ->
                        (md.str("output") ?: md.str("stdout"))?.let { part.toolOutput = it }
                    }
                    "session.tool.success" -> {
                        part.toolStatus = "SUCCESS"
                        part.awaitingPermission = false
                        part.toolOutput = contentText(d.a("content")).ifBlank { part.toolOutput }
                        d.o("metadata").long("exit")?.let { part.exitCode = it.toInt() }
                        answersOf(d.o("metadata"))?.let { part.toolAnswers = it }
                        toolMetaOf(d.o("metadata"))?.let { part.toolMeta = it }
                        contentImages(d.a("content"), part.key).takeIf { it.isNotEmpty() }?.let { part.toolImages = it }
                        keepReadLines(part)
                        part.endedAt = System.currentTimeMillis()
                    }
                    "session.tool.failed" -> {
                        part.toolStatus = "FAILED"
                        part.awaitingPermission = false
                        part.toolError = d.o("error").str("message")
                        part.toolOutput = contentText(d.a("content")).ifBlank { part.toolOutput }
                        toolMetaOf(d.o("metadata"))?.let { part.toolMeta = it }
                        part.endedAt = System.currentTimeMillis()
                    }
                }
            }
            "session.retry.scheduled" -> {
                // "attempt" is the attempt about to run: attempt 2 is the first retry
                retries = d.long("attempt")?.let { (it - 1).toInt() } ?: (retries + 1)
                val why = d.o("error").str("message").orEmpty().take(160)
                retryNotice = L.agent.openCodeTranscript.theProviderIsBusyRetryRetries(retries, MAX_RETRIES) + if (why.isNotBlank()) ": $why" else ""
                lastRetryError = why
            }
            "session.compaction.started" -> {
                isTurnActive = true
                compacting = true
                retryNotice = null
                compactionEventSeq++
            }
            "session.compaction.ended" -> {
                compacting = false
                retryNotice = null
                compactionEventSeq++
            }
            "session.compaction.failed" -> {
                compacting = false
                retryNotice = null
                compactionEventSeq++
                d.str("inputID")?.takeIf { it.isNotBlank() }?.let { id ->
                    messages[id] = compactionFailedNotice(id, System.currentTimeMillis(), d.o("error"))
                }
            }
            "session.renamed" -> lastTitle = d.str("title")
            "permission.asked" -> {
                val id = d.str("id") ?: return false
                val src = d.o("source")
                val perm = Permission(
                    id = id,
                    sessionId = d.str("sessionID") ?: sessionId,
                    action = d.str("action").orEmpty(),
                    resources = d.a("resources").orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
                    save = d.a("save").orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
                    toolCallId = src.str("id"),
                    messageId = src.str("messageID"),
                    metadata = d.o("metadata") ?: JsonObject(emptyMap())
                )
                pendingPermissions[id] = perm
                findTool(perm.toolCallId)?.awaitingPermission = true
            }
            "permission.replied" -> {
                val perm = pendingPermissions.remove(d.str("requestID")) ?: return false
                findTool(perm.toolCallId)?.let {
                    it.awaitingPermission = false
                    if (d.str("reply") == "reject") { it.toolStatus = "REJECTED"; it.endedAt = System.currentTimeMillis() }
                }
            }
            "form.created" -> {
                val f = d.o("form") ?: return false
                val id = f.str("id") ?: return false
                pendingForms[id] = Form(id, f.str("sessionID") ?: sessionId, f.str("title").orEmpty(), f.a("fields").orEmpty().mapNotNull { it.obj() },
                    f.o("metadata") ?: JsonObject(emptyMap()))
            }
            "form.replied", "form.cancelled" -> pendingForms.remove(d.str("formID") ?: d.str("id") ?: d.o("form").str("id"))
            // the same notices as the stored ones (the reloaded history replaces them)
            "session.synthetic" -> {
                val id = "live_syn_${++liveNotices}"
                messages[id] = syntheticNotice(id, System.currentTimeMillis(), d)
            }
            "session.model.selected" -> {
                val id = "live_model_${++liveNotices}"
                messages[id] = switchNotice(id, System.currentTimeMillis(), L.agent.openCodeTranscript.modelSwitched,
                    modelRef(d.o("previous")), modelRef(d.o("model")) ?: return false)
            }
            "session.agent.selected" -> {
                val id = "live_agent_${++liveNotices}"
                messages[id] = switchNotice(id, System.currentTimeMillis(), L.agent.openCodeTranscript.agentSwitched,
                    d.str("previous"), d.str("agent") ?: return false)
            }
            else -> return false
        }
        return true
    }

    private var liveNotices = 0

    /** A System card part: [title] on the card, [body] when it is opened. */
    private fun noticePart(key: String, title: String, body: String, status: String, linked: String? = null, exit: Int? = null): Part =
        Part(key, Part.Kind.TOOL).also {
            it.toolName = SYSTEM_TOOL
            it.toolStatus = status
            it.toolInput = buildJsonObject { put("description", title) }
            it.toolOutput = body
            it.linkedSession = linked
            it.exitCode = exit
        }

    /** A message that is only a System card (role "notice": shown with the replies around it). */
    private fun noticeMsg(id: String, created: Long, title: String, body: String, status: String = "SUCCESS",
                          linked: String? = null, exit: Int? = null): Msg =
        Msg(id, "notice", created).also {
            it.completed = created
            it.parts.add(noticePart("tool:$id", title, body, status, linked, exit))
        }

    private fun switchNotice(id: String, created: Long, title: String, from: String?, to: String?): Msg =
        noticeMsg(id, created, title + ": " + listOfNotNull(from, to).joinToString(" → "), listOfNotNull(from, to).joinToString(" → "))

    private fun compactionFailedNotice(id: String, created: Long, err: JsonObject?): Msg {
        val errType = err.str("type")
        val aborted = errType == "aborted" || errType == "compaction.interrupted"
        val title = if (aborted) L.agent.dshTranscript.compactionStopped else L.agent.dshTranscript.couldNotCompactTheChat
        val body = err.str("message").orEmpty()
        return noticeMsg(id, created, title, body, status = if (aborted) "TERMINATED" else "FAILED")
    }

    /**
     * A synthetic message: a background shell's or image job's result, a subagent's result (linked to its chat), or a
     * note OpenCode put into the chat (plan-mode reminders, a fork notice, loaded instructions).
     */
    /** A background shell's result (by shell id), shown on the card of the command that started it too. */
    private val shellResults = HashMap<String, String>()
    /** A background subagent's result (by its child session), shown on the subagent card too. */
    private val subagentResults = HashMap<String, String>()

    private fun syntheticNotice(id: String, created: Long, m: JsonObject): Msg {
        val md = m.o("metadata")
        val description = m.str("description")?.takeIf { it.isNotBlank() }
        val body = m.str("text").orEmpty().replace(BACKGROUND_RESULT_TAG, "").trim()
        val state = md.str("state")
        val signal = md.str("signal")
        val exit = md.long("exit")?.toInt()
        val status = when {
            state == "error" || (exit != null && exit != 0) -> "FAILED"
            state == "cancelled" || signal != null -> "TERMINATED"
            else -> "SUCCESS"
        }
        val title = when (md.str("source")) {
            "shell" -> L.agent.openCodeTranscript.backgroundShellResult(description ?: md.str("shellID").orEmpty())
            "subagent" -> L.agent.openCodeTranscript.subagentResult(md.str("agent") ?: description ?: "subagent")
            "generate_image" -> L.agent.openCodeTranscript.imageJobResult
            else -> description ?: L.agent.openCodeTranscript.systemNote
        }
        val note = signal?.let { L.agent.openCodeTranscript.endedBySignal(it) + "\n\n" }.orEmpty()
        if (md.str("source") == "subagent" && body.isNotBlank()) md.str("childID")?.takeIf { it.isNotBlank() }?.let { subagentResults[it] = body }
        if (md.str("source") == "shell") md.str("shellID")?.takeIf { it.isNotBlank() }?.let { shell ->
            val end = listOfNotNull(exit?.let { L.agent.openCodeTranscript.exitCodeLine(it) }, signal?.let { L.agent.openCodeTranscript.endedBySignal(it) })
            shellResults[shell] = (end + listOf(body).filter { it.isNotBlank() }).joinToString("\n")
        }
        return noticeMsg(id, created, title, note + body, status, linked = md.str("childID"), exit = exit)
    }

    fun addPermission(p: Permission) {
        pendingPermissions[p.id] = p
        findTool(p.toolCallId)?.awaitingPermission = true
    }

    fun addForm(f: Form) { pendingForms[f.id] = f }

    fun removePermission(id: String, rejected: Boolean) {
        val perm = pendingPermissions.remove(id) ?: return
        findTool(perm.toolCallId)?.let {
            it.awaitingPermission = false
            if (rejected) { it.toolStatus = "REJECTED"; it.endedAt = System.currentTimeMillis() }
        }
    }

    fun removeForm(id: String) { pendingForms.remove(id) }

    /** The last retry's reason (shown when the app gives up). */
    var lastRetryError: String = ""
        private set

    /** A failure the app found itself (could not send, gave up after retries, no answer): an error card at the end. */
    fun addError(title: String, message: String) {
        val id = "err_" + System.nanoTime()
        val msg = Msg(id, "assistant", System.currentTimeMillis())
        msg.errorTitle = title
        msg.error = message
        msg.local = true
        messages[id] = msg
    }

    private fun endTurn(error: JsonObject?) {
        isTurnActive = false
        retryNotice = null
        if (compacting) compactionEventSeq++
        compacting = false
        for (msg in messages.values) {
            msg.pending = false
            for (p in msg.parts) {
                p.streaming = false
                if (p.kind == Part.Kind.TOOL && p.toolStatus == "RUNNING") p.toolStatus = "TERMINATED"
            }
        }
        if (error != null) {
            val target = lastAssistant()
            if (target != null && target.error == null) setError(target, error) else if (target == null) {
                addError(errorTitle(error), error.str("message").orEmpty())
            }
        }
    }

    private fun assistant(id: String, started: Long?): Msg =
        messages[id] ?: Msg(id, "assistant", started ?: System.currentTimeMillis()).also { messages[id] = it }

    private fun lastAssistant(): Msg? = messages.values.lastOrNull { it.role == "assistant" }

    internal fun isLiveShell(call: String?): Boolean {
        if (!isTurnActive || call == null) return false
        for (msg in messages.values.reversed()) {
            if (msg.role == "user") break
            val p = msg.parts.find { it.key == "tool:$call" } ?: continue
            return p.toolStatus == "RUNNING" && !p.awaitingPermission && p.toolMeta?.backgroundShell == null
        }
        return false
    }

    private fun findTool(toolId: String?): Part? {
        if (toolId == null) return null
        val key = "tool:$toolId"
        for (msg in messages.values.reversed()) msg.parts.find { it.key == key }?.let { return it }
        return null
    }

    private fun applyTokens(msg: Msg, t: JsonObject?, cost: Double?) {
        if (t == null) return
        msg.inputTokens = t.long("input") ?: 0
        msg.outputTokens = t.long("output") ?: 0
        msg.reasoningTokens = t.long("reasoning") ?: 0
        msg.cacheRead = t.o("cache").long("read") ?: 0
        msg.cacheWrite = t.o("cache").long("write") ?: 0
        if (cost != null) msg.cost = cost
    }

    private fun setError(msg: Msg, err: JsonObject) {
        msg.errorTitle = errorTitle(err)
        msg.error = err.str("message") ?: err.toString()
        msg.errorAuth = isAuthError(err)
    }

    private fun isAuthError(err: JsonObject): Boolean {
        val type = err.str("type").orEmpty().lowercase()
        val status = err.long("status")
        val text = (err.str("message").orEmpty() + " " + err.o("response").str("body").orEmpty()).lowercase()
        return type.contains("auth") || status == 401L || status == 403L ||
            listOf("unauthorized", "invalid api key", "invalid_api_key", "incorrect api key", "expired", "not signed in", "invalid token", "authentication").any { text.contains(it) }
    }

    private fun errorTitle(err: JsonObject): String = when {
        err.str("type")?.contains("rate-limit") == true -> L.agent.openCodeTranscript.rateLimited
        err.str("type")?.contains("auth") == true -> L.agent.openCodeTranscript.notSignedInToTheProvider
        err.str("type")?.startsWith("provider") == true -> L.agent.openCodeTranscript.providerError
        else -> L.agent.openCodeTranscript.opencodeError
    }

    // ------------------------------------------------------------------ output

    /** A message made last time and what it was made from ([fingerprint]), by the id of its first OpenCode message. */
    private class Made(val fingerprint: Long, val message: ChatMessage)

    /**
     * Messages made by the last [toChatMessages]. A prompt, or a finished reply that is not the newest and has no tool
     * still running, whose OpenCode messages did not change since is handed out again as the very same object: the
     * chat then skips it instead of joining its text and comparing it again on every update. Anything that changes
     * (a late tool result, an error, a reload that makes new messages) changes the fingerprint, and it is made anew.
     */
    private var made = HashMap<String, Made>()

    fun toChatMessages(conversationId: String): List<ChatMessage> {
        val out = mutableListOf<ChatMessage>()
        val group = mutableListOf<Msg>()
        val lastMade = made
        val nextMade = HashMap<String, Made>(lastMade.size + 8)
        fun reuse(key: String, fingerprint: Long, make: () -> ChatMessage): ChatMessage {
            val known = lastMade[key]
            val msg = if (known != null && known.fingerprint == fingerprint && known.message.conversationId == conversationId) known.message else make()
            nextMade[key] = Made(fingerprint, msg)
            return msg
        }
        // [trailing]: the replies after the last prompt (only those can be the one streaming now)
        fun flush(trailing: Boolean = false) {
            if (group.isNotEmpty()) {
                val steps = group.toList()
                // the newest reply and one with a tool still running depend on more than its messages (the running
                // turn, a question form): always made anew
                val settled = !trailing && steps.none { m -> m.parts.any { it.kind == Part.Kind.TOOL && it.toolStatus == "RUNNING" } }
                out.add(
                    if (settled) reuse(steps.first().id, fingerprint(steps)) { assistantMessage(conversationId, steps, false) }
                    else assistantMessage(conversationId, steps, trailing)
                )
            }
            group.clear()
        }
        for (m in messages.values) {
            when (m.role) {
                "user" -> {
                    flush()
                    out.add(reuse(m.id, fingerprint(listOf(m))) {
                        // files sent by path are listed in the message's hidden text: shown as cards
                        val (text, files) = ai.antigem.data.files.AttachedFiles.extract(m.text, m.id)
                        ChatMessage(
                            id = m.id,
                            conversationId = conversationId,
                            role = MessageRole.USER,
                            content = text + m.attachmentNames.takeIf { it.isNotEmpty() }?.let { "\n\n📎 " + it.joinToString(", ") }.orEmpty(),
                            attachments = m.images + files,
                            createdAt = m.created
                        )
                    })
                }
                "summary" -> {
                    flush()
                    out.add(ChatMessage(id = m.id, conversationId = conversationId, role = MessageRole.SUMMARY, content = m.text, contextSummary = m.text, createdAt = m.created))
                }
                else -> group.add(m)
            }
        }
        flush(trailing = true)
        made = nextMade
        // the last assistant block streams while the turn runs
        if (isTurnActive) {
            val i = out.indexOfLast { it.role == MessageRole.ASSISTANT }
            if (i >= 0 && i == out.lastIndex) out[i] = out[i].copy(isStreaming = true, tokenUsage = null)
        }
        return out
    }

    /**
     * What a message is made from, as one number: the OpenCode messages and parts (by object), their state and the
     * length of their text (a text replaced, not appended to, bumps [Part.textRev]). Cheap: no text is read.
     */
    private fun fingerprint(steps: List<Msg>): Long {
        var h = -0x3c5a3c5a3c5a3c5bL
        fun mixLong(v: Long) {
            h = (h xor v) * -0x61c8864680b583ebL
            h = h xor (h ushr 31)
        }
        fun mixInt(v: Int) = mixLong(v.toLong())
        fun mixBool(v: Boolean) = mixLong(if (v) 1L else 0L)
        fun mixRef(v: Any?) = mixLong(if (v == null) 0L else System.identityHashCode(v).toLong())
        fun mixStr(v: String?) = mixLong((v?.hashCode() ?: 0).toLong())
        for (m in steps) {
            mixRef(m)
            mixLong(m.created)
            mixRef(m.text); mixInt(m.text.length)
            mixRef(m.attachmentNames)
            mixRef(m.images)
            mixStr(m.model); mixStr(m.agent)
            mixLong(m.inputTokens); mixLong(m.outputTokens); mixLong(m.reasoningTokens); mixLong(m.cacheRead); mixLong(m.cacheWrite)
            mixLong(m.cost.toRawBits())
            mixLong(m.completed ?: -1L)
            mixStr(m.finish); mixRef(m.error); mixRef(m.errorTitle)
            mixBool(m.errorAuth); mixBool(m.pending); mixBool(m.local)
            mixInt(m.parts.size)
            for (p in m.parts) {
                mixRef(p)
                mixInt(p.text.length); mixInt(p.textRev)
                mixBool(p.streaming)
                mixStr(p.toolName); mixStr(p.toolStatus)
                mixRef(p.toolInput)
                mixRef(p.toolOutput); mixInt(p.toolOutput.length)
                mixStr(p.toolMeta?.backgroundShell?.let { shellResults[it] })
                mixStr(p.toolMeta?.childSession?.let { subagentResults[it] })
                mixRef(p.toolError)
                mixLong(p.startedAt ?: -1L); mixLong(p.endedAt ?: -1L); mixInt(p.exitCode ?: Int.MIN_VALUE)
                mixBool(p.awaitingPermission)
                mixRef(p.toolAnswers)
                mixRef(p.toolMeta); mixRef(p.toolImages); mixStr(p.linkedSession)
            }
        }
        return h
    }

    private fun assistantMessage(conversationId: String, steps: List<Msg>, trailing: Boolean): ChatMessage {
        val content = mutableListOf<String>()
        val thoughts = mutableListOf<String>()
        val tools = mutableListOf<ToolCall>()
        // (a set: a long reply has hundreds of calls, and the newest reply is made again on every streaming update)
        val shownToolIds = HashSet<String>()
        var usage = TokenUsage()
        val calls = ArrayList<ai.antigem.domain.model.ApiCallUsage>()
        var cost = 0.0
        var model: String? = null
        // only the reply after the newest prompt streams: right after a new prompt (before its reply has a step) the
        // previous reply is finished and keeps its usage card and actions
        val active = isTurnActive && trailing
        for (step in steps) {
            model = step.model ?: model
            for (p in step.parts) {
                when (p.kind) {
                    Part.Kind.REASONING -> {
                        val t = p.text.toString().trim()
                        if (t.isNotBlank()) {
                            val tag = if (p.streaming && active) ":streaming" else ""
                            content.add("<!-- thought$tag -->\n$t\n<!-- /thought -->")
                            thoughts.add(t)
                        }
                    }
                    Part.Kind.TEXT -> p.text.toString().trim().takeIf { it.isNotBlank() }?.let { content.add(it) }
                    Part.Kind.TOOL -> {
                        // a question waiting for its answer: the form's card takes the tool card's place (once the tool
                        // has finished it is answered, even if the form's "replied" event never came)
                        val form = if (p.toolStatus != "RUNNING") null
                            else pendingForms.values.firstOrNull { it.toolCallId != null && "tool:${it.toolCallId}" == p.key }
                        val call = form?.let { formCall(it) } ?: stableToolCall(p)
                        if (shownToolIds.add(call.id)) {
                            tools.add(call)
                            content.add("<!-- tool_call:${call.id} -->")
                        }
                    }
                }
            }
            step.error?.let { e ->
                val err = buildJsonObject {
                    put("title", step.errorTitle ?: "OpenCode error")
                    put("userMessage", e)
                    put("shortError", e)
                    put("fullError", "")
                    if (step.errorAuth) put("action", "opencode_providers")
                }
                content.add("<!-- error -->\n${OpenCodeJson.encodeToString(JsonObject.serializer(), err)}\n<!-- /error -->")
            }
            usage = usage.copy(
                promptTokens = usage.promptTokens + step.inputTokens.toInt(),
                outputTokens = usage.outputTokens + step.outputTokens.toInt() + step.reasoningTokens.toInt(),
                cachedTokens = usage.cachedTokens + step.cacheRead.toInt(),
                cacheCreationTokens = usage.cacheCreationTokens + step.cacheWrite.toInt(),
                reasoningTokens = usage.reasoningTokens + step.reasoningTokens.toInt()
            )
            cost += step.cost
            // each step with tokens is one API call of the reply
            if (step.inputTokens + step.outputTokens + step.cacheRead > 0) {
                calls.add(ai.antigem.domain.model.ApiCallUsage(step.inputTokens.toInt(), (step.outputTokens + step.reasoningTokens).toInt(), step.cacheRead.toInt(), step.cacheWrite.toInt(), cost = step.cost.takeIf { it > 0 }))
            }
        }
        if (calls.size > 1) usage = usage.copy(apiCalls = calls)
        // any other question (form) is shown as a choice card at the end of the newest reply only
        // (the tool keys of the whole chat only when a question is waiting: this runs on every streaming update)
        if (trailing && pendingForms.isNotEmpty()) {
            val toolKeys = messages.values.flatMap { m -> m.parts.map { it.key } }.toSet()
            for (f in pendingForms.values) {
                if (f.toolCallId != null && "tool:${f.toolCallId}" in toolKeys) continue // shown in place of its tool call
                val call = formCall(f) ?: continue
                if (tools.any { it.id == call.id }) continue
                tools.add(call)
                content.add("<!-- tool_call:${call.id} -->")
            }
        }
        val first = steps.first()
        val started = first.created
        // the reply's time is its own steps': a notice in it (a background result, a model switch) can come long after
        val timed = steps.filter { it.role != "notice" }.ifEmpty { steps }
        val timedFrom = timed.first().created
        val ended = timed.mapNotNull { it.completed }.maxOrNull()
        val total = usage.promptTokens + usage.outputTokens + usage.cachedTokens + usage.cacheCreationTokens
        return ChatMessage(
            id = first.id,
            conversationId = conversationId,
            role = MessageRole.ASSISTANT,
            content = content.joinToString("\n\n").trim(),
            thoughtText = thoughts.joinToString("\n\n").trim().takeIf { it.isNotBlank() },
            toolCalls = tools,
            isStreaming = active,
            tokenUsage = if (active || total == 0) null else usage.copy(
                totalTokens = total,
                costUsd = cost.takeIf { it > 0 },
                durationMs = if (ended != null && ended > timedFrom) ended - timedFrom else 0L,
                model = model
            ),
            createdAt = started,
            modelId = model
        )
    }

    /**
     * A finished read's output ("Read file …, lines 1-23" then numbered lines) as the text alone, its first line number
     * kept: once, when the output arrives, so making the newest reply again on each streaming update parses nothing.
     */
    private fun keepReadLines(p: Part) {
        if (p.toolStatus != "SUCCESS" || p.toolImages.isNotEmpty() || p.toolName.lowercase() !in READ_TOOLS) return
        val (first, text) = readLines(p.toolOutput) ?: return
        p.toolOutput = text
        p.readFirstLine = first
        p.readLineCount = text.count { it == '\n' } + 1
    }

    /**
     * [toolCall], or the very same object as last time when nothing in it changed: the newest reply is made again on
     * every streaming update, and a card handed the same object is skipped by the chat instead of drawn again. (The
     * comparison runs where the transcript is made, not on the main thread.)
     */
    private fun stableToolCall(p: Part): ToolCall {
        val next = toolCall(p)
        val prev = p.lastCall
        if (prev != null && prev == next) return prev
        p.lastCall = next
        return next
    }

    private fun toolCall(p: Part): ToolCall {
        val status = when {
            p.awaitingPermission && p.toolStatus == "RUNNING" -> "PENDING_APPROVAL"
            else -> p.toolStatus
        }
        if (p.toolName == "question") questionToolCall(p, status)?.let { return it }
        val meta = p.toolMeta
        val done = status == "SUCCESS" || status == "FAILED"
        // the metadata knows better than "completed": a shell killed by a signal stopped, a code-mode run that threw failed
        val shownStatus = when {
            done && meta?.signal != null -> "TERMINATED"
            status == "SUCCESS" && meta?.failed == true -> "FAILED"
            else -> status
        }
        // a new file (OpenCode's write says "Created file…"): its contents as added lines
        val created = p.toolName.equals("write", true) && status == "SUCCESS" && p.toolOutput.startsWith("Created file")
        val body = when {
            meta?.diff != null -> meta.diff
            created -> p.toolInput.str("content")?.takeIf { it.isNotEmpty() }?.trimEnd('\n')?.lines()?.joinToString("\n") { "+$it" } ?: p.toolOutput
            else -> toolText(p.toolName, p.toolOutput, meta)
        }
        // a read: its output is the text without line numbers already (keepReadLines), the first line number kept
        val readFirst = p.readFirstLine?.takeIf { status == "SUCCESS" }
        val partialRead = p.toolInput["offset"] != null || p.toolInput["limit"] != null
        val notes = buildList {
            // it waited (for an approval, or for the calls before it) before it ran
            // (not above a diff: a note line there would be read as a line of the file)
            p.waitedMs?.takeIf { it >= 3000 && meta?.diff == null && !created }?.let { add(L.agent.openCodeTranscript.waitedBeforeRunning(formatWait(it))) }
            meta?.signal?.let { add(L.agent.openCodeTranscript.endedBySignal(it)) }
            if (status == "SUCCESS") meta?.backgroundShell?.let { shell ->
                add(if (shell in shellResults) L.agent.openCodeTranscript.ranInBackground(shell) else L.agent.openCodeTranscript.runningInBackground(shell))
            }
            if (meta?.truncated == true) add(meta.truncatedPath?.let { L.agent.openCodeTranscript.outputTruncatedAt(it) } ?: L.agent.openCodeTranscript.outputTruncated)
            if (meta != null && meta.innerCalls.isNotEmpty()) {
                add(L.agent.openCodeTranscript.innerToolCalls(meta.innerCalls.size) + "\n" + meta.innerCalls.joinToString("\n"))
            }
        }
        val output = buildString {
            // notes first: they say how the call really ended, before its (possibly long) output
            if (notes.isNotEmpty()) append(notes.joinToString("\n"))
            if (body.isNotEmpty()) { if (isNotEmpty()) append("\n\n"); append(body) }
            p.toolError?.takeIf { it.isNotBlank() && !body.contains(it) }?.let { if (isNotEmpty()) append("\n"); append(it) }
            if (isEmpty() && p.toolName.equals("todowrite", true)) append(todoChecklist(p.toolInput))
            // a background subagent's result, when it came
            meta?.childSession?.takeIf { p.toolName.lowercase() in SUBAGENT_TOOLS }?.let { subagentResults[it] }?.let { r ->
                if (isNotEmpty()) append("\n\n")
                append(L.agent.openCodeTranscript.subagentResultHeader).append("\n").append(r)
            }
            // the background shell's result, when it came
            meta?.backgroundShell?.let { shellResults[it] }?.let { r ->
                if (isNotEmpty()) append("\n\n")
                append(L.agent.openCodeTranscript.backgroundShellOutput).append("\n").append(r)
            }
        }
        return ToolCall(
            id = safeId(p.key.removePrefix("tool:")),
            name = p.toolName.ifBlank { "tool" },
            toolType = toolTypeFor(p.toolName),
            command = describeTool(p.toolName, p.toolInput) +
                (if (readFirst != null && partialRead) ai.antigem.domain.chat.NumberedLines.range(readFirst, p.readLineCount) else ""),
            status = shownStatus,
            output = output,
            exitCode = p.exitCode,
            durationMs = p.startedAt?.let { s -> p.endedAt?.let { e -> (e - s).coerceAtLeast(0) } },
            interactionType = "opencode",
            images = p.toolImages,
            createdFile = created,
            // a subagent call (and a subagent's result notice) opens the child chat
            linkedConversationId = p.linkedSession
                ?: meta?.childSession?.takeIf { p.toolName.lowercase() in SUBAGENT_TOOLS },
            filePath = toolPath(p.toolName, p.toolInput),
            // line numbers only when the text starts the output (no note lines before it)
            firstLine = readFirst?.takeIf { notes.isEmpty() },
            detailPending = p.detailPending
        )
    }

    /** The id of the stored message holding the tool shown as card [toolId] (null: none). */
    fun messageOfTool(toolId: String): String? = messages.values.firstOrNull { m ->
        m.parts.any { it.kind == Part.Kind.TOOL && safeId(it.key.removePrefix("tool:")) == toolId }
    }?.id

    /** [m] is a stored message in full (a card of it was opened, see [Part.detailPending]): it replaces the preview. */
    fun applyFullMessage(m: JsonObject): Boolean {
        val id = m.str("id") ?: return false
        if (messages[id]?.let { it.local || it.pending } != false) return false
        applyStored(m)
        return true
    }

    /** The choice card of a pending form. */
    private fun formCall(f: Form): ToolCall? {
        val q = questionnaireOf(f) ?: return null
        return ToolCall(id = formToolId(f.id), name = "question", toolType = ToolType.ASK_CHOICE, command = f.title.ifBlank { L.agent.openCodeTranscript.question },
            status = "AWAITING_CHOICE", interactionType = "opencode", questionnaire = q)
    }

    /** The question tool's card once asked: its questions, and the answers when there are some. */
    private fun questionToolCall(p: Part, status: String): ToolCall? {
        val qs = p.toolInput.a("questions").orEmpty().mapNotNull { it.obj() }
        if (qs.isEmpty()) return null
        val questions = qs.mapIndexed { i, q ->
            ChoiceQuestion(
                id = "q$i",
                prompt = q.str("question")?.takeIf { it.isNotBlank() } ?: q.str("header").orEmpty(),
                description = q.str("header")?.takeIf { it.isNotBlank() && it != q.str("question") },
                isMultiSelect = q.bool("multiple") == true,
                options = q.a("options").orEmpty().mapNotNull { o ->
                    val oo = o.obj() ?: return@mapNotNull null
                    val label = oo.str("label") ?: return@mapNotNull null
                    ChoiceOption(id = label, label = label, description = oo.str("description"))
                },
                allowCustomAnswer = true
            )
        }
        // the answers as OpenCode writes them ("Q"="A"): the card pairs each question with its own answer, also when a
        // question has a ":" in it
        val answers = p.toolAnswers
        fun q(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        val output = if (answers != null) questions.mapIndexed { i, qq ->
            q(qq.prompt) + "=" + q(answers.getOrNull(i)?.takeIf { it.isNotEmpty() }?.joinToString(", ") ?: "Skipped")
        }.joinToString(", ") else listOfNotNull(p.toolOutput.takeIf { it.isNotBlank() }, p.toolError).joinToString("\n")
        return ToolCall(
            id = safeId(p.key.removePrefix("tool:")),
            name = "question",
            toolType = ToolType.ASK_CHOICE,
            command = questions.first().prompt,
            status = status,
            output = output,
            durationMs = p.startedAt?.let { s -> p.endedAt?.let { e -> (e - s).coerceAtLeast(0) } },
            interactionType = "opencode",
            questionnaire = ChoiceQuestionnaire(title = L.agent.openCodeTranscript.questions, questions = questions, allowCustomNote = false)
        )
    }

    /** metadata.answers of the question tool: one list of chosen labels / typed answers per question. */
    private fun answersOf(md: JsonObject?): List<List<String>>? = md?.a("answers")?.map { a ->
        (a as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: listOfNotNull((a as? JsonPrimitive)?.contentOrNull)
    }

    private fun optionsOf(field: JsonObject): List<ChoiceOption> = field.a("options").orEmpty().mapNotNull { o ->
        val oo = o.obj() ?: return@mapNotNull null
        val value = oo.str("value") ?: return@mapNotNull null
        ChoiceOption(id = value, label = oo.str("label") ?: value, description = oo.str("description"))
    }

    private fun questionnaireOf(f: Form): ChoiceQuestionnaire? {
        val keys = mutableListOf<String>()
        val questions = f.fields.mapNotNull { field ->
            if (field.bool("hidden") == true) return@mapNotNull null
            val key = field.str("key") ?: return@mapNotNull null
            val title = field.str("title")?.takeIf { it.isNotBlank() }
            val about = field.str("description")?.takeIf { it.isNotBlank() }
            // a question form: the field's description is the question, its title the short header (like Claude's and Codex's)
            val prompt = (if (f.isQuestion) about ?: title else title ?: about) ?: key
            val description = (if (f.isQuestion) title else about)?.takeIf { it != prompt }
            val q = when (field.str("type")) {
                "multiselect" -> {
                    val max = field.long("maxItems")
                    ChoiceQuestion(
                        id = key, prompt = prompt, description = description,
                        isMultiSelect = max == null || max > 1,
                        options = optionsOf(field),
                        allowCustomAnswer = field.bool("custom") == true
                    )
                }
                "boolean" -> ChoiceQuestion(
                    id = key, prompt = prompt, description = description,
                    options = listOf(ChoiceOption(id = "true", label = "Yes"), ChoiceOption(id = "false", label = "No")),
                    allowCustomAnswer = false
                )
                "string" -> {
                    // a single-choice question is a string field with options
                    val options = optionsOf(field)
                    ChoiceQuestion(
                        id = key, prompt = prompt, description = description ?: field.str("placeholder").takeIf { options.isEmpty() },
                        options = options, allowCustomAnswer = options.isEmpty() || field.bool("custom") == true
                    )
                }
                "number", "integer" -> ChoiceQuestion(
                    id = key, prompt = prompt, description = description ?: field.str("placeholder"),
                    options = emptyList(), allowCustomAnswer = true
                )
                else -> null
            } ?: return@mapNotNull null
            f.keyByPrompt[prompt] = key
            keys += key
            q
        }
        f.questionKeys = keys
        if (questions.isEmpty()) return null
        return ChoiceQuestionnaire(title = f.title.ifBlank { L.agent.openCodeTranscript.opencodeHasAQuestion }, questions = questions, allowCustomNote = false)
    }

    companion object {
        /** The tool name of the System cards made from OpenCode's own messages (see noticeMsg). */
        const val SYSTEM_TOOL = "system_notice"

        private val SUBAGENT_TOOLS = setOf("subagent", "task", "agent")

        private val READ_TOOLS = setOf("read", "view")
        private val READ_HEADER = Regex("^Read file [^\\n]*\\n")
        /** "[Output truncated. Continue reading with offset: 61]" after a part of a file. */
        private val READ_FOOTER = Regex("\\n\\[[^\\n\\]]*]\\s*$")

        /** A read's numbered text as (first line number, text); null when it is not numbered lines. */
        internal fun readLines(output: String): Pair<Int, String>? =
            ai.antigem.domain.chat.NumberedLines.strip(output.replace(READ_HEADER, "").replace(READ_FOOTER, ""))

        private val SKILL_TAG = Regex("(?s)^\\s*<skill_content[^>]*>\\s*(.*?)\\s*(?:</skill_content>\\s*)?$")
        private val BACKGROUND_SUBAGENT = Regex("^The subagent is working in the background \\(sessionID: ([^)\\s]+)\\)")

        /**
         * A tool's text as the card shows it: a skill's instructions without their `<skill_content>` wrapper; a subagent
         * sent to the background says so (instead of OpenCode's instructions to the model about it).
         */
        internal fun toolText(tool: String, output: String, meta: ToolMeta?): String {
            val name = tool.lowercase()
            if (name == "skill") SKILL_TAG.find(output)?.let { return it.groupValues[1] }
            // a shell sent to the background: the card's own note says so; OpenCode's lines to the model are left out
            if (meta?.backgroundShell != null && output.startsWith("Command moved to the background")) return ""
            if (name in SUBAGENT_TOOLS) BACKGROUND_SUBAGENT.find(output)?.let { m ->
                return L.agent.openCodeTranscript.subagentInBackground(meta?.childSession ?: m.groupValues[1])
            }
            return output
        }

        private fun formatWait(ms: Long): String = when {
            ms >= 60_000 -> "${ms / 60_000}m ${(ms % 60_000) / 1000}s"
            else -> String.format(java.util.Locale.US, "%.1fs", ms / 1000.0)
        }

        /** The wrapper OpenCode puts around a background result: `<background-result kind=… state=…>` … `</background-result>`. */
        private val BACKGROUND_RESULT_TAG = Regex("</?background-result[^>]*>")

        /** Retries of a busy / rate-limited provider before the app stops the turn (OpenCode itself keeps going). */
        const val MAX_RETRIES = 3

        /** Stored items that are messages (others, like the idle marker, only change the message before them). */
        private val MESSAGE_TYPES = setOf("user", "assistant", "compaction", "summary")

        /** The order of the stored list: oldest first, ties by id. */
        private val STORED_ORDER: Comparator<JsonObject> = compareBy({ it.o("time").long("created") ?: 0L }, { it.str("id") ?: "" })

        private val UNSAFE_ID = Regex("[^A-Za-z0-9_-]")

        /** Tool ids as the chat renderer's markers accept them (some providers use ':' or '.'). */
        fun safeId(raw: String): String = raw.replace(UNSAFE_ID, "_")

        fun formToolId(formId: String) = "form_" + safeId(formId)

        fun modelRef(m: JsonObject?): String? {
            val id = m.str("id") ?: return null
            val provider = m.str("providerID") ?: return id
            return "$provider/$id"
        }

        fun contentText(content: JsonArray?): String =
            content.orEmpty().mapNotNull { c -> c.obj()?.takeIf { it.str("type") == "text" }?.str("text") }.joinToString("\n").trim()

        /** Marker [preview.Text] inserts when the bridge cuts a long string in a message-list preview. */
        private const val PREVIEW_CUT_MARKER = "\n⋯ "

        /** The pictures of a tool result: its `file` items with an image type (a data uri, or a file / web address). */
        fun contentImages(
            content: JsonArray?,
            idBase: String,
            detailPending: Boolean = false
        ): List<ai.antigem.domain.model.ChatAttachment> =
            content.orEmpty().mapIndexedNotNull { i, c ->
                val o = c.obj() ?: return@mapIndexedNotNull null
                if (o.str("type") != "file") return@mapIndexedNotNull null
                val uri = o.str("uri").orEmpty()
                val mime = o.str("mime")?.takeIf { it.isNotBlank() }
                    ?: uri.takeIf { it.startsWith("data:") }?.removePrefix("data:")?.substringBefore(';')
                    ?: ""
                if (!mime.startsWith("image/")) return@mapIndexedNotNull null
                val name = o.str("name")?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "image_${i + 1}"
                val id = safeId("${idBase}_img_$i")
                val previewOmitted = uri.isBlank() || (uri.startsWith("data:") && uri.contains(PREVIEW_CUT_MARKER))
                when {
                    previewOmitted -> if (detailPending) {
                        // The bridge omitted or preview-cut this inline image; keep a lightweight placeholder
                        // (no bytes in RAM) so the collapsed card keeps its picture badge and loads on expand.
                        ai.antigem.domain.model.ChatAttachment(id = id, name = name, path = "", isImage = true, mimeType = mime)
                    } else null
                    uri.startsWith("data:") && uri.contains(";base64,") -> ai.antigem.data.media.InlineMediaStore.stored(
                        ai.antigem.domain.model.ChatAttachment(
                            id = id, name = name, path = "", isImage = true, mimeType = mime, base64 = uri.substringAfter(";base64,")
                        )
                    )
                    uri.startsWith("file://") || uri.startsWith("http://") || uri.startsWith("https://") ->
                        ai.antigem.domain.model.ChatAttachment(id = id, name = name, path = "", isImage = true, mimeType = mime, localUri = uri)
                    uri.startsWith("/") ->
                        ai.antigem.domain.model.ChatAttachment(id = id, name = name, path = "", isImage = true, mimeType = mime, localUri = "file://$uri")
                    else -> null
                }
            }

        /** What the card shows of a tool's metadata (see [ToolMeta]); null when there is nothing. */
        fun toolMetaOf(md: JsonObject?): ToolMeta? {
            if (md == null) return null
            val signal = md.str("signal")?.takeIf { it.isNotBlank() }
            // a shell sent to the background: its call completed while the shell itself keeps running
            val background = md.str("shellID")?.takeIf { md.str("status") == "running" && it.isNotBlank() }
            val failed = md.bool("error") == true
            val truncated = md.bool("truncated") == true
            val inner = md.a("toolCalls").orEmpty().mapNotNull { it.obj() }.map { c ->
                "↳ ${c.str("tool") ?: c.str("name") ?: "?"} (${c.str("status") ?: "?"})"
            }
            val diff = diffOfFiles(md.a("files"))
            val child = md.str("sessionID")?.takeIf { it.isNotBlank() }
            if (signal == null && background == null && !failed && !truncated && inner.isEmpty() && diff == null && child == null) return null
            return ToolMeta(signal, background, failed, truncated, md.str("outputPath")?.takeIf { truncated }, inner, diff, child)
        }

        /**
         * An edit's diff from metadata.files[]: each file's patch from its first hunk on (the "Index:", "====", "---" and
         * "+++" header lines dropped), with the file's name above it when several files changed.
         */
        fun diffOfFiles(files: JsonArray?): String? {
            val list = files.orEmpty().mapNotNull { it.obj() }.filter { !it.str("patch").isNullOrBlank() }
            if (list.isEmpty()) return null
            val parts = list.mapNotNull { f ->
                val lines = f.str("patch").orEmpty().trimEnd('\n').lines()
                val firstHunk = lines.indexOfFirst { it.startsWith("@@") }
                if (firstHunk < 0) return@mapNotNull null
                val body = lines.drop(firstHunk).joinToString("\n")
                if (list.size > 1) "▸ ${f.str("file").orEmpty()}\n$body" else body
            }
            return parts.takeIf { it.isNotEmpty() }?.joinToString("\n")
        }

        fun toolTypeFor(name: String): ToolType = when (name.lowercase()) {
            "shell", "bash", "pty", "terminal" -> ToolType.BASH
            "read", "view" -> ToolType.VIEW_FILE
            "edit", "write", "patch", "apply_patch", "multiedit" -> ToolType.EDIT_FILE
            "glob", "find" -> ToolType.FIND
            "grep", "search", "codesearch" -> ToolType.GREP_SEARCH
            "list", "ls" -> ToolType.LIST_DIR
            "websearch", "web_search" -> ToolType.SEARCH_WEB
            "webfetch", "fetch", "web_fetch" -> ToolType.READ_URL
            "question" -> ToolType.ASK_CHOICE
            "generate_image" -> ToolType.GENERATE_IMAGE
            SYSTEM_TOOL -> ToolType.SYSTEM_NOTIFICATION
            else -> if (name.contains("_") && !name.startsWith("todo")) ToolType.MCP else ToolType.UNKNOWN
        }

        /** The file or folder a file tool worked on (a read, an edit, the folder a search or listing ran in). */
        internal fun toolPath(name: String, input: JsonObject): String? {
            fun s(vararg keys: String) = keys.firstNotNullOfOrNull { input.str(it)?.takeIf { v -> v.isNotBlank() } }
            return when (name.lowercase()) {
                "read", "view", "edit", "write", "patch", "multiedit" -> s("filePath", "path", "file_path")
                "glob", "find", "grep", "search", "list", "ls" -> s("path")
                else -> null
            }
        }

        fun describeTool(name: String, input: JsonObject): String {
            fun s(vararg keys: String) = keys.firstNotNullOfOrNull { input.str(it)?.takeIf { v -> v.isNotBlank() } }.orEmpty()
            fun file(vararg keys: String) = s(*keys).let { p -> p.substringAfterLast('/').ifBlank { p } }
            return when (name.lowercase()) {
                "shell", "bash" -> s("command", "cmd")
                "read", "view" -> file("path", "filePath", "file_path")
                "edit", "write", "patch", "multiedit" -> file("path", "filePath", "file_path")
                "apply_patch" -> L.agent.openCodeTranscript.applyAPatch
                "glob", "find" -> s("pattern", "glob")
                "grep", "search" -> s("pattern", "query") + s("path").takeIf { it.isNotBlank() }?.let { " in $it" }.orEmpty()
                "list", "ls" -> s("path").ifBlank { "." }
                "websearch", "web_search" -> s("query")
                "webfetch", "fetch" -> s("url")
                "task", "agent", "subagent" -> s("description", "prompt").take(80).ifBlank { L.agent.openCodeTranscript.subagent }
                "todowrite" -> {
                    val todos = input.a("todos").orEmpty().mapNotNull { it.obj() }
                    L.agent.openCodeTranscript.todoListValueTodoscountDone(todos.count { it.str("status") == "completed" }, todos.size)
                }
                "skill" -> s("name", "id")
                SYSTEM_TOOL -> s("description")
                else -> input.entries.firstOrNull { it.value is JsonPrimitive }?.let { (it.value as JsonPrimitive).contentOrNull?.take(80) }.orEmpty()
            }.ifBlank { name }
        }

        fun todoChecklist(input: JsonObject): String =
            input.a("todos").orEmpty().mapNotNull { it.obj() }.joinToString("\n") { t ->
                val mark = when (t.str("status")) {
                    "completed" -> "☑"
                    "in_progress" -> "◐"
                    else -> "☐"
                }
                "$mark ${t.str("content").orEmpty()}"
            }
    }
}
