package ai.antigem.data.teams.health

import ai.antigem.data.agent.codex.CodexState
import ai.antigem.data.agent.codex.codexProviderOf
import ai.antigem.data.teams.Member
import ai.antigem.domain.model.AgentKind
import ai.antigem.domain.model.AiModel
import ai.antigem.ui.chat.ChatViewModel

/**
 * Can this member work right now? (docs/teams/02-runtime.md § Health). Read from the agents' own states, so it costs
 * nothing; the answer names what is wrong and which fix the UI offers.
 */
object MemberHealth {

    /** What the user can do about it (the UI turns each into a button). */
    enum class Fix { NONE, TURN_ON_AGENT, OPEN_TROUBLESHOOT, INSTALL, SIGN_IN, PICK_MODEL, WAIT }

    data class Status(
        val ok: Boolean,
        /** One short sentence for the member's face ("Signed out of Claude"). Empty when ok. */
        val reason: String = "",
        val fix: Fix = Fix.NONE,
        /** The model the member will really run on (a backup when the main one is gone). */
        val model: String = "",
        val onBackup: Boolean = false,
        /** The thinking level was not offered for this model and was moved to the nearest one. */
        val effort: String = ""
    )

    fun check(vm: ChatViewModel, m: Member, work: Boolean = false, dm: Boolean = false): Status {
        val agent = m.agentKind
        val name = agentName(agent)
        if (agent == AgentKind.LOCAL) return Status(false, "On-device chats can't be team members", Fix.NONE)
        if (agent == AgentKind.KIRO) return Status(false, "Kiro chats can't be team members yet", Fix.NONE)
        if (agent !in vm.enabledAgents.value) return Status(false, "$name is turned off", Fix.TURN_ON_AGENT)
        if (!dm) ai.antigem.data.teams.TeamCore.blockedReason(m.id)?.let { why -> return Status(false, why, Fix.PICK_MODEL) }
        when (agent) {
            AgentKind.CLAUDE -> {
                val st = vm.claudeAccount.state.value
                if (st.isBlocking) return Status(false, st.label, if (st == ai.antigem.data.agent.claude.ClaudeStatus.NOT_INSTALLED) Fix.INSTALL else Fix.OPEN_TROUBLESHOOT)
                if (st == ai.antigem.data.agent.claude.ClaudeStatus.SIGNED_OUT) return Status(false, "Signed out of Claude", Fix.SIGN_IN)
            }
            // signed out of ChatGPT is checked below, once the model is known (a custom provider's model still works)
            AgentKind.CODEX -> vm.codexBackend.state.value.let { if (it.isBlocking && it != CodexState.SIGNED_OUT) return Status(false, "Codex: ${it.label}", fixOf(it.label)) }
            AgentKind.OPENCODE -> vm.openCodeBackend.state.value.let { if (it.isBlocking) return Status(false, "OpenCode: ${it.label}", fixOf(it.label)) }
            AgentKind.DSH -> vm.dshBackend.state.value.let { if (it.isBlocking) return Status(false, "DeepSeek Harness: ${it.label}", fixOf(it.label)) }
            AgentKind.AGY -> if (!vm.systemConnectionState.value.isHubOnline) return Status(false, "Antigravity is not reachable", Fix.OPEN_TROUBLESHOOT)
            AgentKind.KIRO -> {}
            AgentKind.LOCAL -> {}
        }
        // The normal DM picker can also select provider models outside the curated member list.
        val st = if (dm) Status(true, model = m.talk.model, effort = m.talk.effort) else pickModel(vm, m, agent, work)
        // signed out of ChatGPT: only a custom provider's model ("@provider/model") can answer, as in Codex chats
        // (no model chosen = Codex's default model)
        if (agent == AgentKind.CODEX && st.ok && vm.codexBackend.state.value == CodexState.SIGNED_OUT &&
            codexProviderOf(st.model.ifBlank { vm.codexPrefs.model.value }).isEmpty()
        ) return Status(false, "Codex: ${CodexState.SIGNED_OUT.label}", Fix.SIGN_IN)
        return st
    }

    /** The model the member will really run on (a backup when its own is gone), or why there is none. */
    private fun pickModel(vm: ChatViewModel, m: Member, agent: AgentKind, work: Boolean): Status {
        val choice = if (work) m.workChoice else m.talk
        val models = modelsOf(vm, agent)
        // the list is not loaded yet: trust the member's choice (the agent itself reports a wrong one)
        if (choice.model.isBlank() || models.isEmpty()) return Status(true, model = choice.model, effort = choice.effort)
        if (models.any { it.id == choice.model }) return Status(true, model = choice.model, effort = effortFor(vm, agent, choice.model, choice.effort))
        val backup = m.backupModels.firstOrNull { b -> models.any { it.id == b } }
        if (backup != null) return Status(true, model = backup, onBackup = true, effort = effortFor(vm, agent, backup, choice.effort))
        return Status(false, "Model ${choice.model} is no longer offered", Fix.PICK_MODEL)
    }

    fun modelsOf(vm: ChatViewModel, agent: AgentKind): List<AiModel> = when (agent) {
        AgentKind.CLAUDE -> vm.claudeBackend.availableModels.value
        AgentKind.OPENCODE -> vm.openCodeBackend.availableModels.value
        AgentKind.CODEX -> vm.codexBackend.availableModels.value
        AgentKind.DSH -> vm.dshBackend.availableModels.value
        AgentKind.AGY -> vm.agyBackend.enabledModels.value
        AgentKind.KIRO -> vm.kiroBackend.availableModels.value
        AgentKind.LOCAL -> emptyList()
    }

    /** The thinking levels the agent offers for [model] (empty: none to choose, e.g. Antigravity and OpenCode). */
    fun effortLevels(vm: ChatViewModel, agent: AgentKind, model: String): List<String> = when (agent) {
        AgentKind.CLAUDE -> vm.claudeBackend.modelInfos.value.find { it.value == model }?.supportedEffortLevels.orEmpty()
            .ifEmpty { listOf("low", "medium", "high", "xhigh", "max") }
        AgentKind.CODEX -> vm.codexBackend.effortsOf(model).ifEmpty { listOf("minimal", "low", "medium", "high", "xhigh") }
        AgentKind.DSH -> vm.dshBackend.effortsOf(model)
        else -> emptyList()
    }

    /** The member's thinking level if the model offers it, else the nearest offered one ("" = the model's default). */
    fun effortFor(vm: ChatViewModel, agent: AgentKind, model: String, wanted: String): String {
        if (wanted.isBlank()) return ""
        val levels = when (agent) {
            AgentKind.CLAUDE -> vm.claudeBackend.modelInfos.value.find { it.value == model }?.supportedEffortLevels.orEmpty()
            AgentKind.CODEX -> vm.codexBackend.effortsOf(model)
            AgentKind.DSH -> vm.dshBackend.effortsOf(model)
            else -> return ""
        }
        if (levels.isEmpty() || wanted in levels) return wanted
        val order = listOf("none", "minimal", "low", "medium", "high", "xhigh", "max")
        val w = order.indexOf(wanted)
        return levels.minByOrNull { kotlin.math.abs(order.indexOf(it) - w) } ?: ""
    }

    fun agentName(agent: AgentKind) = when (agent) {
        AgentKind.CLAUDE -> "Claude Code"
        AgentKind.CODEX -> "Codex"
        AgentKind.OPENCODE -> "OpenCode"
        AgentKind.AGY -> "Antigravity"
        AgentKind.DSH -> "DeepSeek Harness"
        AgentKind.KIRO -> "Kiro"
        AgentKind.LOCAL -> "On-device"
    }

    private fun fixOf(label: String): Fix {
        val l = label.lowercase()
        return when {
            "sign" in l || "log" in l -> Fix.SIGN_IN
            "install" in l || "not found" in l -> Fix.INSTALL
            else -> Fix.OPEN_TROUBLESHOOT
        }
    }
}
