package ai.antigem.data.teams.engine

import android.app.Application
import android.util.Log
import ai.antigem.data.agent.ChatSessionStore
import ai.antigem.data.agent.claude.ClaudeBridgeClient
import ai.antigem.data.agent.claude.ClaudeChatBackend
import ai.antigem.data.agent.claude.CrewSpawnFrame
import ai.antigem.data.agent.codex.CodexChatBackend
import ai.antigem.data.agent.codex.androidCodexBackend
import ai.antigem.data.agent.codex.androidCodexBridgeClient
import ai.antigem.data.agent.codex.CodexState
import ai.antigem.data.agent.codex.codexProviderOf
import ai.antigem.data.agent.dsh.DshBridgeClient
import ai.antigem.data.agent.dsh.DshChatBackend
import ai.antigem.data.agent.dsh.DshMcpServer
import ai.antigem.data.agent.opencode.OpenCodeBridgeClient
import ai.antigem.data.agent.opencode.OpenCodeChatBackend
import ai.antigem.data.remote.AgyHubClient
import ai.antigem.data.remote.AndroidLocalBridgeServer
import ai.antigem.data.remote.LocalServerAuth
import ai.antigem.data.teams.Access
import ai.antigem.data.teams.TeamSession
import ai.antigem.domain.chat.TrajectoryEngine
import ai.antigem.domain.model.ChatMessage
import ai.antigem.domain.model.Conversation
import ai.antigem.domain.model.AgentKind
import ai.antigem.ui.chat.ChatViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Starts and re-attaches member sessions on every agent, each with the member's setup (docs/teams/02-runtime.md § Engine
 * adapters): persona, its own `team_mcp` identity, tool limits. Uses the agents' own chat backends without a screen, like
 * Jarvis' task chats, but never touches the user's defaults (choices are not remembered).
 */
class EngineRunner(private val app: Application, private val scope: CoroutineScope, private val vm: ChatViewModel) {

    /** Everything an agent needs to run a member's session. */
    data class Setup(
        /** Changes whenever anything below changes (persona, access, model or effort). */
        val key: String,
        /** Our session id (`team_mcp` identity and OpenCode's agent name). */
        val sessionId: String,
        val persona: String,
        /** `<sessionId>.<mac>` for `/team/s/<token>` or the `me` argument. */
        val token: String,
        val access: String,
        val folder: String?,
        val model: String,
        val effort: String,
        val title: String,
        /** Hash of persona + access only (so a model-only switch skips expensive agent config reloads). */
        val personaKey: String = key
    )

    private val hub by lazy { AgyHubClient() }

    /** Read existing messages without attaching, starting a turn or changing the chat on screen. */
    internal suspend fun historyPages(session: TeamSession, consume: (List<ChatMessage>) -> Boolean) {
        val id = session.nativeChatId
        when (session.agent) {
            AgentKind.AGY -> {
                val steps = hub.getCascadeTrajectorySteps(id).getOrThrow()
                consume(TrajectoryEngine().ingestStepsDirect(steps, id))
            }
            AgentKind.LOCAL -> error("Unsupported Teams agent")
            else -> vm.memoryPages(Conversation(id = id, agent = session.agent), false, consume)
        }
    }

    private val baseUrl get() = "http://127.0.0.1:${AndroidLocalBridgeServer.DEFAULT_PORT}"
    private val deviceHeaders: Map<String, String>
        get() = LocalServerAuth.key(app).takeIf { it.isNotBlank() }?.let { mapOf("X-Device-Id" to it) }.orEmpty()

    // ------------------------------------------------------------------ start a new native chat

    /** Creates the member's native chat with [s] and returns it (nothing sent yet, except on AGY where the chat exists at once). */
    suspend fun start(agent: AgentKind, s: Setup, allowGlobal: Boolean): EngineSession = when (agent) {
        AgentKind.CLAUDE -> {
            val b = newClaude()
            b.startNewChat()
            delay(150)
            val id = b.currentConversation.value?.id ?: error("Could not create the Claude chat")
            s.folder?.let { b.setWorkspaceOfNewChat(it) }
            val targetModel = s.model.ifBlank { "default" }
            b.selectModelDirect(targetModel)
            s.effort.takeIf { it.isNotBlank() }?.let { b.setEffort(it) }
            // edits run, everything else asks and the team's broker decides by the member's level (09-safety.md)
            if (s.access != Access.TALK && s.access != Access.READ) b.setPermissionMode("acceptEdits")
            b.teamSetup = claudeSetup(s)
            ClaudeSession(b, id).apply { appliedModel = targetModel; appliedEffort = s.effort; appliedPersonaKey = s.personaKey }
        }
        AgentKind.CODEX -> {
            val b = newCodex()
            if (b.state.value.isBlocking) b.refreshStatus()
            // signed out of ChatGPT: a custom provider's model ("@provider/model") still works, as in Codex chats
            val custom = codexProviderOf(s.model.ifBlank { vm.codexPrefs.model.value }).isNotEmpty()
            if (b.state.value.isBlocking && !(b.state.value == CodexState.SIGNED_OUT && custom)) { b.stop(); error("Codex is not available: ${b.state.value.label}") }
            b.teamSetup = codexSetup(s)
            val targetModel = s.model.ifBlank { defaultModelFor(AgentKind.CODEX, b.resolvedDefaultModel()) }
            val id = runCatching { b.createChatNow(s.folder, targetModel.ifBlank { null }) }.getOrElse { b.stop(); throw it }
            s.effort.takeIf { it.isNotBlank() }?.let { b.selectEffort(it) }
            CodexSession(b, id).apply { appliedModel = targetModel; appliedEffort = s.effort; appliedPersonaKey = s.personaKey }
        }
        AgentKind.OPENCODE -> {
            val b = newOpenCode()
            if (b.state.value.isBlocking) b.refreshStatus()
            if (b.state.value.isBlocking) { b.stop(); error("OpenCode is not available: ${b.state.value.label}") }
            try { applyOpenCodeAgent(s) } catch (e: Throwable) { b.stop(); throw e }
            b.teamAgent = openCodeAgentId(s.sessionId)
            b.startNewChat()
            val id = b.currentConversation.value?.id ?: run { b.stop(); error("Could not create the OpenCode chat") }
            s.folder?.let { b.setWorkspaceOfNewChat(it) }
            val targetModel = s.model.ifBlank { defaultModelFor(AgentKind.OPENCODE, b.resolvedDefaultModel()) }
            if (targetModel.isNotBlank()) b.selectModel(targetModel)
            OpenCodeSession(b, id).apply { appliedModel = targetModel; appliedEffort = s.effort; appliedPersonaKey = s.personaKey }
        }
        AgentKind.DSH -> {
            if (allowGlobal) ensureDshTools()
            val b = newDsh()
            if (b.state.value.isBlocking) b.refreshStatus()
            if (b.state.value.isBlocking) { b.stop(); error("DeepSeek Harness is not available: ${b.state.value.label}") }
            val targetModel = s.model.ifBlank { defaultModelFor(AgentKind.DSH, b.resolvedDefaultModel()) }
            val id = runCatching { b.createChatNow(s.folder, targetModel.ifBlank { null }) }.getOrElse { b.stop(); throw it }
            s.effort.takeIf { it.isNotBlank() }?.let { b.selectEffort(it) }
            DshSession(b, id).apply { appliedModel = targetModel; appliedEffort = s.effort; appliedPersonaKey = s.personaKey }
        }
        AgentKind.AGY -> {
            if (allowGlobal) ensureAgyTools()
            val id = java.util.UUID.randomUUID().toString()
            val chosen = s.model.ifBlank { vm.agyBackend.selectedModelId.value }
            val enum = AgyHubClient.resolveModelEnum(chosen)
            val ws = s.folder ?: ai.antigem.data.local.LocalEnvironmentManager.getHomeDir(app).absolutePath
            hub.startCascade(id, enum, if (ws.startsWith("file://")) ws else "file://$ws").getOrThrow()
            vm.agyBackend.rememberChatModel(id, chosen)
            AgySession(vm, hub, id, enum).apply { appliedModel = chosen; appliedEffort = s.effort; appliedPersonaKey = s.personaKey }
        }
        AgentKind.KIRO -> error("Kiro chats can't be team members yet")
        AgentKind.LOCAL -> error("On-device chats can't be team members")
    }

    /** Listens to an existing member chat again (after an app restart) with the current [s]. */
    fun attach(agent: AgentKind, nativeId: String, s: Setup): EngineSession = when (agent) {
        AgentKind.CLAUDE -> newClaude().let { b ->
            b.teamSetup = claudeSetup(s)
            b.selectConversation(nativeId)
            val targetModel = s.model.ifBlank { "default" }
            b.selectModelDirect(targetModel)
            b.setEffort(s.effort.ifBlank { null })
            ClaudeSession(b, nativeId).apply { appliedModel = targetModel; appliedEffort = s.effort; appliedPersonaKey = s.personaKey }
        }
        AgentKind.CODEX -> newCodex().let { b ->
            b.teamSetup = codexSetup(s)
            b.selectConversation(nativeId)
            val targetModel = s.model.ifBlank { defaultModelFor(AgentKind.CODEX, b.resolvedDefaultModel()) }
            if (targetModel.isNotBlank()) b.selectModelDirect(targetModel)
            if (s.effort.isNotBlank()) b.selectEffort(s.effort)
            CodexSession(b, nativeId).apply { appliedModel = targetModel; appliedEffort = s.effort; appliedPersonaKey = s.personaKey }
        }
        AgentKind.OPENCODE -> newOpenCode().let { b ->
            b.teamAgent = openCodeAgentId(s.sessionId)
            b.selectConversation(nativeId)
            val targetModel = s.model.ifBlank { defaultModelFor(AgentKind.OPENCODE, b.resolvedDefaultModel()) }
            if (targetModel.isNotBlank()) b.selectModel(targetModel)
            OpenCodeSession(b, nativeId).apply { appliedModel = targetModel; appliedEffort = s.effort; appliedPersonaKey = s.personaKey }
        }
        AgentKind.DSH -> newDsh().let { b ->
            b.selectConversation(nativeId)
            val targetModel = s.model.ifBlank { defaultModelFor(AgentKind.DSH, b.resolvedDefaultModel()) }
            if (targetModel.isNotBlank()) b.selectModel(targetModel)
            if (s.effort.isNotBlank()) b.selectEffort(s.effort)
            DshSession(b, nativeId).apply { appliedModel = targetModel; appliedEffort = s.effort; appliedPersonaKey = s.personaKey }
        }
        AgentKind.AGY -> {
            val chosen = s.model.ifBlank { vm.agyBackend.selectedModelId.value }
            AgySession(vm, hub, nativeId, AgyHubClient.resolveModelEnum(chosen)).apply {
                appliedModel = chosen; appliedEffort = s.effort; appliedPersonaKey = s.personaKey
            }
        }
        AgentKind.KIRO -> error("Kiro chats can't be team members yet")
        AgentKind.LOCAL -> error("On-device chats can't be team members")
    }

    /**
     * Applies any member changes (model, effort, persona/tools) to an already-live or re-attached session before its
     * next turn runs, so switching models or providers works seamlessly without losing the conversation.
     */
    suspend fun sync(session: EngineSession, s: Setup, storedSetupHash: String = "") {
        val personaChanged = session.appliedPersonaKey != s.personaKey ||
            (session.appliedPersonaKey.isEmpty() && storedSetupHash.isNotBlank() && storedSetupHash != s.key)
        when (session) {
            is ClaudeSession -> {
                if (personaChanged) session.b.updateTeamSetup(claudeSetup(s))
                val targetModel = s.model.ifBlank { "default" }
                if (session.appliedModel != targetModel || session.b.selectedModelId.value != targetModel) {
                    session.b.selectModelDirect(targetModel)
                }
                val targetEffort = s.effort.ifBlank { null }
                if (session.appliedEffort != s.effort || session.b.effort.value != targetEffort) {
                    session.b.setEffort(targetEffort)
                }
                session.appliedModel = targetModel
            }
            is CodexSession -> {
                if (personaChanged) session.b.teamSetup = codexSetup(s)
                val targetModel = s.model.ifBlank { defaultModelFor(AgentKind.CODEX, session.b.resolvedDefaultModel()) }
                if (targetModel.isNotBlank() && (session.appliedModel != targetModel || session.b.selectedModelId.value != targetModel)) {
                    session.b.selectModelDirect(targetModel)
                }
                if (s.effort.isNotBlank() && (session.appliedEffort != s.effort || session.b.effort.value != s.effort)) {
                    session.b.selectEffort(s.effort)
                }
                session.appliedModel = targetModel
            }
            is OpenCodeSession -> {
                if (personaChanged) applyOpenCodeAgent(s)
                session.b.teamAgent = openCodeAgentId(s.sessionId)
                val targetModel = s.model.ifBlank { defaultModelFor(AgentKind.OPENCODE, session.b.resolvedDefaultModel()) }
                if (targetModel.isNotBlank() && (session.appliedModel != targetModel || session.b.selectedModelId.value != targetModel)) {
                    session.b.selectModel(targetModel)
                }
                session.appliedModel = targetModel
            }
            is DshSession -> {
                val targetModel = s.model.ifBlank { defaultModelFor(AgentKind.DSH, session.b.resolvedDefaultModel()) }
                if (targetModel.isNotBlank() && (session.appliedModel != targetModel || session.b.selectedModelId.value != targetModel)) {
                    session.b.selectModel(targetModel)
                }
                if (s.effort.isNotBlank() && (session.appliedEffort != s.effort || session.b.effort.value != s.effort)) {
                    session.b.selectEffort(s.effort)
                }
                session.appliedModel = targetModel
            }
            is AgySession -> {
                val chosen = s.model.ifBlank { vm.agyBackend.selectedModelId.value }
                if (session.appliedModel != chosen) {
                    session.updateModelEnum(AgyHubClient.resolveModelEnum(chosen))
                    vm.agyBackend.rememberChatModel(session.currentNativeId, chosen)
                }
                session.appliedModel = chosen
            }
        }
        session.appliedEffort = s.effort
        session.appliedPersonaKey = s.personaKey
    }

    /** Resolves "Agent's default" using the main already-loaded backend when a newly created headless backend hasn't loaded models yet. */
    private fun defaultModelFor(agent: AgentKind, localFallback: String): String = when (agent) {
        AgentKind.OPENCODE -> vm.openCodeBackend.resolvedDefaultModel().ifBlank { localFallback }
        AgentKind.CODEX -> vm.codexBackend.resolvedDefaultModel().ifBlank { localFallback }
        AgentKind.DSH -> vm.dshBackend.resolvedDefaultModel().ifBlank { localFallback }
        AgentKind.AGY -> vm.agyBackend.selectedModelId.value.ifBlank { localFallback }
        AgentKind.CLAUDE -> "default"
        AgentKind.KIRO -> vm.kiroBackend.resolvedDefaultModel().ifBlank { localFallback }
        AgentKind.LOCAL -> localFallback
    }

    /** Agents that only get the persona as a hidden block in the message (no system prompt of their own). */
    fun personaInMessage(agent: AgentKind) = agent == AgentKind.AGY || agent == AgentKind.DSH

    /** Agents whose `team_mcp` is one shared entry: calls carry `me`. */
    fun sharedTools(agent: AgentKind) = agent == AgentKind.AGY || agent == AgentKind.DSH

    // ------------------------------------------------------------------ per agent setup

    private fun newClaude() = ClaudeChatBackend(app, scope, ChatSessionStore(), vm.claudePrefs, ClaudeBridgeClient())

    private fun newCodex() = androidCodexBackend(app, scope, ChatSessionStore(), vm.codexPrefs, androidCodexBridgeClient(),
        rememberChoices = false, skipQuestions = true).also { it.start() }

    private fun newOpenCode() = OpenCodeChatBackend(app, scope, ChatSessionStore(), vm.openCodePrefs, OpenCodeBridgeClient(),
        rememberChoices = false,
        extraRules = listOf(buildJsonObject { put("action", "question"); put("resource", "*"); put("effect", "deny") })
    ).also { it.start() }

    private fun newDsh() = DshChatBackend(app, scope, ChatSessionStore(), vm.dshPrefs, DshBridgeClient(),
        rememberChoices = false, skipQuestions = true).also { it.start() }

    private fun headersJson() = JsonObject(deviceHeaders.mapValues { JsonPrimitive(it.value) })

    /** Claude: the bridge's CrewSpawn. Team tools never ask; Talk = no built-in tools; Read = read tools only. */
    fun claudeSetup(s: Setup) = CrewSpawnFrame(
        key = s.key,
        append_system_prompt = s.persona,
        mcp_servers = buildJsonObject {
            put(MCP_NAME, buildJsonObject {
                put("type", "http")
                put("url", "$baseUrl/team/s/${s.token}")
                put("headers", headersJson())
            })
        },
        strict_mcp = if (s.access == Access.TALK) true else null,
        tools = when (s.access) {
            Access.TALK -> emptyList()
            Access.READ -> listOf("Read", "Grep", "Glob", "WebSearch", "WebFetch", "TodoWrite")
            else -> null
        },
        allowed_tools = listOf("mcp__$MCP_NAME"),
        // outward commands ask even in auto modes: the broker sends them to Needs you
        ask_tools = ai.antigem.data.teams.safety.Policy.CLAUDE_ASK_RULES
    )

    /** Codex: developer instructions + its own MCP server whose tools are approved without asking. */
    fun codexSetup(s: Setup) = CodexChatBackend.TeamThreadSetup(
        instructions = s.persona,
        config = buildJsonObject {
            put("mcp_servers", buildJsonObject {
                put(MCP_NAME, buildJsonObject {
                    put("url", "$baseUrl/team/s/${s.token}")
                    if (deviceHeaders.isNotEmpty()) put("http_headers", headersJson())
                    put("default_tools_approval_mode", "approve")
                })
            })
        }
    )

    /** OpenCode: a hidden agent per session (persona + rules); one shared `antigem_team` server denied to other chats. */
    private suspend fun applyOpenCodeAgent(s: Setup) {
        val rules = buildJsonArray {
            if (s.access == Access.TALK) add(rule("*", "deny"))
            if (s.access == Access.READ) {
                add(rule("*", "deny"))
                listOf("read", "glob", "grep", "webfetch", "websearch", "skill").forEach { add(rule(it, "allow")) }
            }
            add(rule("${OPENCODE_SERVER}_*", "allow"))
            // outward commands ask (last match wins): the broker sends them to Needs you
            ai.antigem.data.teams.safety.Policy.OPENCODE_ASK_PREFIXES.forEach { p ->
                add(buildJsonObject { put("action", "shell"); put("resource", "$p*"); put("effect", "ask") })
            }
        }
        val change = buildJsonObject {
            put("agents", buildJsonObject {
                put(openCodeAgentId(s.sessionId), buildJsonObject {
                    put("system", s.persona)
                    put("mode", "primary")
                    put("hidden", true)
                    put("permissions", rules)
                })
            })
            put("servers", buildJsonObject {
                put(OPENCODE_SERVER, buildJsonObject {
                    put("type", "remote")
                    put("url", "$baseUrl/team")
                    put("headers", headersJson())
                })
            })
            put("deny", JsonArray(listOf(JsonPrimitive("${OPENCODE_SERVER}_*"))))
        }
        val client = OpenCodeBridgeClient()
        client.crew(change).getOrThrow()
        // The bridge already awaited the config reload. Only wait while the Teams MCP is reconnecting.
        // A missing live entry can mean OpenCode connects it on the first session.
        val deadline = android.os.SystemClock.elapsedRealtime() + 1_500L
        while (true) {
            val left = deadline - android.os.SystemClock.elapsedRealtime()
            if (left <= 0L) break
            val server = client.mcpList(timeoutMs = left).getOrNull()?.firstOrNull { it.name == OPENCODE_SERVER }
            if (server?.status != "pending") break
            delay(100)
        }
    }

    /** Removes a session's hidden OpenCode agent (the session was deleted). */
    suspend fun removeOpenCodeAgent(sessionId: String) {
        OpenCodeBridgeClient().crew(buildJsonObject { put("agents", buildJsonObject { put(openCodeAgentId(sessionId), JsonNull) }) })
            .onFailure { Log.w(TAG, "remove OpenCode agent: ${it.message}") }
    }

    private fun rule(action: String, effect: String) = buildJsonObject { put("action", action); put("resource", "*"); put("effect", effect) }

    /** Antigravity's global `antigem_team` MCP entry (only after the user allowed it). */
    private fun ensureAgyTools() {
        val spec = ai.antigem.domain.model.McpServerSpec(serverName = GLOBAL_NAME, serverUrl = "$baseUrl/team", headers = deviceHeaders)
        runCatching { vm.saveMcpServer(spec) }.onFailure { Log.w(TAG, "AGY team tools: ${it.message}") }
    }

    /** DeepSeek Harness' global `antigem_team` MCP entry (only after the user allowed it). */
    private suspend fun ensureDshTools() {
        val settings = vm.dshBackend.settings
        val cfg = settings.load() ?: return
        val wanted = DshMcpServer(name = GLOBAL_NAME, transport = "streamable-http", url = "$baseUrl/team", headers = deviceHeaders)
        if (cfg.mcp.any { it.name == GLOBAL_NAME && it.url == wanted.url && it.headers == wanted.headers && !it.disabled }) return
        settings.saveMcp(cfg.mcp.filter { it.name != GLOBAL_NAME } + wanted)
        delay(500)
    }

    companion object {
        private const val TAG = "TeamsEngine"
        /** Server name in a member's own MCP config (Claude, Codex): tools show as mcp__team__team_info etc. */
        const val MCP_NAME = "team"
        /** OpenCode's shared server: tool ids antigem_team_team_info etc. */
        const val OPENCODE_SERVER = "antigem_team"
        /** Antigravity's and DeepSeek Harness' global entry. */
        const val GLOBAL_NAME = "antigem_team"

        fun openCodeAgentId(sessionId: String) = "crew-" + sessionId.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(60)
    }
}
