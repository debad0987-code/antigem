package ai.antigem.ui.settings.agents

import ai.antigem.data.agent.agy.AgyCloud
import ai.antigem.domain.model.AgentKind
import ai.antigem.ui.agents.*
import ai.antigem.ui.chat.ChatViewModel
import ai.antigem.ui.claude.ClaudeSettingsDeps
import ai.antigem.ui.claude.ClaudeSettingsScreen
import ai.antigem.ui.codex.CodexSettingsScreen
import ai.antigem.ui.dsh.DshSettingsScreen
import ai.antigem.ui.kiro.KiroSettingsScreen
import ai.antigem.ui.opencode.OpenCodeSettingsScreen
import ai.antigem.ui.settings.*
import ai.antigem.ui.settings.SettingsSection.*
import ai.antigem.ui.settings.navigation.*
import androidx.compose.runtime.*

@Composable
internal fun AgentDestination(
    vm: ChatViewModel,
    visit: SettingsVisit,
    nav: SettingsNavigation,
    statuses: List<AgentStatusEntry>
) {
    val route = visit.route
    val section = route.section
    val rea = { nav.openPrerequisite(REA) }
    val groups = { nav.openPrerequisite(REA_GROUPS) }
    val owner = remember(visit.id, nav) { AgentEditor(visit.id, nav) }
    CompositionLocalProvider(LocalAgentEditor provides owner) {
        when (section) {
            AGENT_SELECTION -> AgentsSettingsPage(vm.enabledAgents.homeValue(), vm.isApplyingAgents.homeValue(), vm::applyAgents)
            GLOBAL_CONTEXT -> GlobalContextScreen()
            AGENT_MEMORY -> AgentMemoryScreen(nav::open)
            MEMORY_LIST -> ManageMemories()
            AGENT_HISTORY -> AgentHistoryScreen()
            EGM, EGM_SETUP, EGM_REPORTS, EGM_REVIEW, EGM_INSTRUCTIONS -> EgmScreen(section, nav::open)
            ANTIGRAVITY, CLAUDE, OPENCODE, CODEX, DSH, KIRO, LOCAL -> AgentDirectory(section, statuses, if (section == LOCAL) vm.localBackend.state.homeValue() else null, nav::open)
            LOCAL_RUNTIME, LOCAL_MODELS, LOCAL_DEFAULTS ->
                ai.antigem.ui.local.LocalAgentSettingsScreen(section, nav::open) { vm.localBackend.refreshModels() }
            AGY_CLI -> AgentColumn {
                AgentTarget(ai.antigem.i18n.L.common.antigravity)
                AgyCliCard()
                AgyUninstallCard()
            }
            AGY_ACCOUNT, AGY_ACCOUNTS -> AgentColumn {
                val status = statuses.firstOrNull { it.agent == AgentKind.AGY }
                val auth = vm.agyAuthInfo.homeValue()
                AgentTarget(ai.antigem.i18n.L.common.antigravity)
                val provider = ai.antigem.data.agent.agy.AgyProvider.state.homeValue()
                if ((provider.enabled || provider.pending) && ai.antigem.data.agent.agy.AgyProvider.local()) {
                    AgentCard {
                        androidx.compose.material3.Text(when {
                            provider.busy -> ai.antigem.i18n.L.common.restarting
                            provider.pending -> ai.antigem.i18n.L.agyProvider.failed
                            else -> ai.antigem.i18n.L.agyProvider.active
                        })
                    }
                } else if (section == AGY_ACCOUNT) AgyAccountCard(status, auth, { vm.logoutFromAgyHub() }, { vm.cancelAgyLogin() })
                else AgyAccountsCard(status, auth)
            }
            AGY_PROVIDER -> AgyProviderPage(vm.agyBackend)
            AGY_PRIVACY -> AgentColumn {
                AgyHubConnectionCard()
                AgyTelemetryCard()
                AgyBrowserAccessCard()
            }
            AGY_CLOUD -> AgentColumn {
                if (ai.antigem.data.agent.agy.AgyProvider.state.homeValue().enabled && ai.antigem.data.agent.agy.AgyProvider.local()) {
                    AgentCard { androidx.compose.material3.Text(ai.antigem.i18n.L.agyProvider.cloud) }
                } else ai.antigem.ui.cloud.AgyCloudSettingsCard { project ->
                    if (nav.visit.id == visit.id && !nav.searchOpen && AgyCloud.enabled.value) {
                        AgyCloud.select(project)
                        vm.startNewChat(AgentKind.AGY, useSharedDraft = true)
                        vm.agyBackend.setNewChatCloudProject(project)
                        nav.done()
                    }
                }
            }
            AGY_VOICE -> AgentColumn { ai.antigem.ui.voice.AgyVoiceCallSettingsCard() }
            COMMANDS, AGY_RULES, AGY_PROJECTS, AGY_APPROVAL -> AgentPermissions(vm, section, nav::open)
            CLAUDE_PAGE -> {
                val deps = remember(vm) { ClaudeSettingsDeps(vm.claudeAccount, vm.claudeConfig, vm.claudeBackend, vm.claudePrefs) }
                ClaudeSettingsScreen(deps, (route as SettingsRoute.Claude).page, rea, groups,
                    onDefaults = { nav.open(SettingsRoute.Claude(ai.antigem.ui.claude.ClaudeSettingsPage.DEFAULTS)) })
            }
            OPENCODE_PAGE -> OpenCodeSettingsScreen(vm.openCodeBackend, (route as SettingsRoute.OpenCode).page, rea, groups)
            CODEX_PAGE -> CodexSettingsScreen(vm.codexBackend, (route as SettingsRoute.Codex).page, rea, groups)
            DSH_PAGE -> DshSettingsScreen(vm.dshBackend, (route as SettingsRoute.Dsh).page, rea, groups)
            KIRO_PAGE -> KiroSettingsScreen(vm.kiroBackend, (route as SettingsRoute.Kiro).page)
            else -> error("Unexpected agent section $section")
        }
    }
}

private class AgentEditor(val id: Long, val nav: SettingsNavigation)
private val LocalAgentEditor = compositionLocalOf<AgentEditor?> { null }

/** At most one dirty form per agent visit. Search overlays keep its guard installed. */
@Composable
internal fun AgentEditGuard(dirty: Boolean, discard: () -> Unit) {
    val owner = LocalAgentEditor.current ?: return
    val currentDiscard by rememberUpdatedState(discard)
    if (dirty) DisposableEffect(owner) {
        owner.nav.agentEdits[owner.id] = { currentDiscard() }
        onDispose { owner.nav.agentEdits.remove(owner.id) }
    }
}
