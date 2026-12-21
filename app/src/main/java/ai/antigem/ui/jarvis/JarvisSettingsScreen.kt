package ai.antigem.ui.jarvis

import ai.antigem.data.jarvis.JarvisController
import ai.antigem.data.jarvis.JarvisPreferences as P
import ai.antigem.domain.model.AgentKind
import ai.antigem.i18n.L
import ai.antigem.ui.agents.AgentStatusEntry
import ai.antigem.ui.settings.SettingsSection
import ai.antigem.ui.settings.SettingsSection.*
import ai.antigem.ui.settings.components.*
import ai.antigem.ui.settings.home.DirectoryLinks
import ai.antigem.ui.settings.search.SearchableSetting
import ai.antigem.ui.settings.search.searchDependency
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

enum class JarvisSettingsPage {
    AGENT, PERSONALITY, SETUP, WAKE, LISTEN, VOICE, TASKS, APPROVALS, SCREEN, CHAT,
    SEND, FOLLOW_UP, INTERRUPTIONS, RECOGNITION, SHORTCUTS, ENGINE, DELIVERY,
    RESULTS, ANNOUNCEMENTS, COMMAND_CENTER, CONVERSATION, OUTSIDE, AVATAR, VISIBILITY, CONTEXT, FRESH
}

@Composable
internal fun JarvisSettingsScreen(section: SettingsSection, statuses: List<AgentStatusEntry>, checks: MutableMap<AgentKind, Boolean>, open: (SettingsSection) -> Unit) {
    val icons = Icons.Outlined
    val attached by JarvisController.attachment.collectAsState()
    Column(Modifier.fillMaxSize().settingsScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = SettingsGap),
        verticalArrangement = Arrangement.spacedBy(SettingsGap)) {
        if (!attached) {
            JarvisNote(L.jarvis.settings.jarvisIsStarting)
            return@Column
        }
        when (section.jarvisPage) {
            null -> Overview(checks, open)
            JarvisSettingsPage.AGENT -> AgentModel(statuses, open)
            JarvisSettingsPage.SETUP -> JarvisSetup(checks, open)
            JarvisSettingsPage.PERSONALITY -> Personality()
            JarvisSettingsPage.WAKE -> WakeJarvis(open)
            JarvisSettingsPage.LISTEN -> {
                PausePreview()
                DirectoryLinks(JARVIS_SEND to icons.Schedule, JARVIS_FOLLOW_UP to icons.QuestionAnswer,
                    JARVIS_INTERRUPTIONS to icons.PauseCircle, JARVIS_RECOGNITION to icons.Hearing,
                    JARVIS_SHORTCUTS to icons.KeyboardVoice, open = open)
            }
            JarvisSettingsPage.SEND -> WhenToSend()
            JarvisSettingsPage.FOLLOW_UP -> FollowUp()
            JarvisSettingsPage.INTERRUPTIONS -> Interruptions(open)
            JarvisSettingsPage.RECOGNITION -> Recognition()
            JarvisSettingsPage.SHORTCUTS -> Shortcuts()
            JarvisSettingsPage.VOICE -> VoiceOutput(open)
            JarvisSettingsPage.ENGINE -> VoiceEngine()
            JarvisSettingsPage.DELIVERY -> Delivery()
            JarvisSettingsPage.TASKS -> DirectoryLinks(JARVIS_RESULTS to icons.TaskAlt,
                JARVIS_ANNOUNCEMENTS to icons.Campaign, JARVIS_COMMAND_CENTER to icons.Tune,
                JARVIS_APPROVALS to icons.VerifiedUser, open = open)
            JarvisSettingsPage.RESULTS -> TaskResults(open)
            JarvisSettingsPage.ANNOUNCEMENTS -> Announcements()
            JarvisSettingsPage.COMMAND_CENTER -> CommandCenter()
            JarvisSettingsPage.APPROVALS -> Approvals()
            JarvisSettingsPage.SCREEN -> {
                ScreenPreview()
                DirectoryLinks(JARVIS_CONVERSATION to icons.ChatBubbleOutline, JARVIS_OUTSIDE to icons.Layers,
                    JARVIS_AVATAR to icons.Face, open = open)
            }
            JarvisSettingsPage.CONVERSATION -> ConversationDisplay()
            JarvisSettingsPage.OUTSIDE -> OutsideApp()
            JarvisSettingsPage.AVATAR -> JarvisAvatarSection()
            JarvisSettingsPage.CHAT -> DirectoryLinks(JARVIS_VISIBILITY to icons.Visibility,
                JARVIS_CONTEXT to icons.Psychology, JARVIS_FRESH to icons.History, open = open)
            JarvisSettingsPage.VISIBILITY -> Visibility()
            JarvisSettingsPage.CONTEXT -> JarvisContext(open)
            JarvisSettingsPage.FRESH -> FreshChat()
        }
    }
}

@Composable
private fun Overview(checks: Map<AgentKind, Boolean>, open: (SettingsSection) -> Unit) {
    val enabled by P.enabled.state.collectAsState()
    val voice by P.voiceAssistant.state.collectAsState()
    val icons = Icons.Outlined
    searchDependency(!enabled, "jarvis.settings.turnOnJarvis", L.jarvis.settings.turnOnJarvis) {
        it == "jarvis.settings.floatingButtonVoice"
    }
    SettingsCardRow {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            IdleOrb(40.dp, 0, false)
            Column {
                Text(when {
                    !enabled -> L.common.off
                    voice -> L.settings.assistants.voiceAndChat
                    else -> L.settings.assistants.chatOnly
                }, style = MaterialTheme.typography.titleMedium)
                if (enabled) SetupNextStep(voice, checks)
            }
        }
        SettingsRule()
        SearchableSetting(SettingsSection.JARVIS, L.jarvis.settings.turnOnJarvis, hint = L.jarvis.settings.aHandsFreeAssistantForThe,
            keywords = "enable assistant voice") {
            SettingsSwitch(L.jarvis.settings.turnOnJarvis, enabled, JarvisController::setEnabled)
        }
        if (enabled) {
            SettingsRule()
            SearchableSetting(SettingsSection.JARVIS, L.jarvis.settings.floatingButtonVoice, hint = L.jarvis.settings.offChatOnlyNoFloatingButton,
                keywords = "orb chat only") {
                SettingsSwitch(L.jarvis.settings.floatingButtonVoice, voice, JarvisController::setVoiceAssistant,
                    hint = if (!voice) L.settings.assistants.chatOnlyHint else null)
            }
        }
    }
    Column {
        SettingsGroupLabel(L.settings.assistants.start)
        val links = listOfNotNull(JARVIS_AGENT to icons.SmartToy,
            if (enabled) JARVIS_SETUP to icons.Checklist else null, JARVIS_PERSONALITY to icons.Face)
        DirectoryLinks(*links.toTypedArray(), open = open)
    }
    if (voice) Column {
        SettingsGroupLabel(L.settings.assistants.talk)
        DirectoryLinks(JARVIS_WAKE to icons.Hearing, JARVIS_LISTEN to icons.Mic, JARVIS_VOICE to icons.RecordVoiceOver, open = open)
    }
    Column {
        SettingsGroupLabel(L.settings.assistants.work)
        DirectoryLinks(JARVIS_TASKS to icons.TaskAlt, JARVIS_APPROVALS to icons.VerifiedUser, open = open)
    }
    Column {
        SettingsGroupLabel(L.settings.assistants.experience)
        DirectoryLinks(JARVIS_SCREEN to icons.Visibility, JARVIS_CHAT to icons.ChatBubbleOutline, open = open)
    }
}

@Composable
private fun AgentModel(statuses: List<AgentStatusEntry>, open: (SettingsSection) -> Unit) {
    val vm = JarvisController.vm
    val enabled by vm.enabledAgents.collectAsState()
    val name by P.agent.state.collectAsState()
    val agent = AgentKind.entries.firstOrNull { it.name == name && it != AgentKind.LOCAL }
    val options = listOf(AgentKind.CLAUDE to L.common.claudeCode, AgentKind.AGY to L.common.antigravity,
        AgentKind.OPENCODE to L.drawer.chatHistoryDrawer.opencode, AgentKind.CODEX to L.common.codex,
        AgentKind.DSH to L.common.deepseekHarness, AgentKind.KIRO to L.common.kiro)
    SettingsCardRow {
        SearchableSetting(SettingsSection.JARVIS_AGENT, L.settings.assistants.agent, jarvis = "jarvis_agent") {
            SettingsChoice(L.settings.assistants.agent, name, options.map { it.first.name to it.second }, L.jarvis.settings.notSet) {
                if (it != name) {
                    P.agent.set(it)
                    P.modelId.set("")
                }
            }
        }
        JarvisHint(L.settings.assistants.agentChange)
        when {
            agent == null -> JarvisHint(L.jarvis.settings.pickTheAgentJarvisTalksTo)
            agent !in enabled -> JarvisHint(L.jarvis.settings.agenttitleIsTurnedOffInSettings(options.first { it.first == agent }.second))
            else -> {
                val status = statuses.firstOrNull { it.agent == agent }
                JarvisHint(status?.let { listOfNotNull(it.label, it.detail).joinToString(" · ") } ?: L.claude.settings.unknown)
            }
        }
    }
    searchDependency(agent == null, "settings.assistants.agent", L.settings.assistants.agent) { it == "settings.assistants.model" }
    if (agent != null && agent !in enabled) DirectoryLinks(AGENT_SELECTION to Icons.Outlined.Tune, open = open)
    if (agent != null) {
        val models by (when (agent) {
            AgentKind.CLAUDE -> vm.claudeBackend.availableModels
            AgentKind.OPENCODE -> vm.openCodeBackend.availableModels
            AgentKind.CODEX -> vm.codexBackend.availableModels
            AgentKind.DSH -> vm.dshBackend.availableModels
            AgentKind.KIRO -> vm.kiroBackend.availableModels
            else -> vm.agyBackend.enabledModels
        }).collectAsState()
        val model by P.modelId.state.collectAsState()
        SettingsCardRow {
            SearchableSetting(SettingsSection.JARVIS_AGENT, L.settings.assistants.model, jarvis = "jarvis_model") {
                SettingsChoice(L.settings.assistants.model, model,
                    listOf("" to L.jarvis.settings.defaultModel) + models.map { it.id to it.displayName.ifBlank { it.id } },
                    model, P.modelId::set)
            }
            if (model.isNotBlank() && models.none { it.id == model }) JarvisHint(L.settings.assistants.modelMissing)
        }
    }
}

@Composable
internal fun JarvisHint(text: String) {
    Text(text, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun JarvisNote(text: String) = SettingsCardRow { JarvisHint(text) }

@Composable
internal fun JarvisInset(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
}
