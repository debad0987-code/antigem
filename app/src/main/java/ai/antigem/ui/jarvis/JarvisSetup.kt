package ai.antigem.ui.jarvis

import ai.antigem.data.agent.claude.ClaudeMcpAddRequest
import ai.antigem.data.agent.dsh.DshMcpServer
import ai.antigem.data.jarvis.JarvisController
import ai.antigem.data.jarvis.JarvisPreferences as P
import ai.antigem.data.jarvis.JarvisSkill
import ai.antigem.data.remote.AndroidLocalBridgeServer
import ai.antigem.data.remote.LocalServerAuth
import ai.antigem.data.teams.health.MemberHealth
import ai.antigem.domain.model.AgentKind
import ai.antigem.domain.model.McpServerSpec
import ai.antigem.i18n.L
import ai.antigem.ui.settings.LocalSettingsReady
import ai.antigem.ui.settings.SettingsSection
import ai.antigem.ui.settings.components.*
import ai.antigem.ui.settings.home.DirectoryLinks
import ai.antigem.ui.settings.search.SearchableSetting
import ai.antigem.ui.settings.search.searchDependency
import ai.antigem.ui.settings.search.searchableSetting
import android.Manifest
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.launch

@Composable
private fun resumeCount(): Int {
    val owner = LocalLifecycleOwner.current
    var count by remember { mutableIntStateOf(0) }
    DisposableEffect(owner) {
        val listener = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) count++ }
        owner.lifecycle.addObserver(listener)
        onDispose { owner.lifecycle.removeObserver(listener) }
    }
    return count
}

@Composable
internal fun SetupNextStep(voice: Boolean, checks: Map<AgentKind, Boolean>) {
    val vm = JarvisController.vm
    val id by P.agent.state.collectAsState()
    val agent = AgentKind.entries.firstOrNull { it.name == id && it != AgentKind.LOCAL }
    val enabled by vm.enabledAgents.collectAsState()
    val next = when {
        agent == null -> L.jarvis.settings.pickTheAgentJarvisTalksTo
        agent !in enabled -> L.jarvis.settings.agenttitleIsTurnedOffInSettings(MemberHealth.agentName(agent))
        JarvisController.mcpProblem.collectAsState().value || checks[agent] == false -> L.jarvis.settings.n1AddTheJarvisMcpServer
        checks[agent] == null -> L.settings.assistants.checkTools
        agent == AgentKind.CLAUDE && vm.claudeConfig.settingsError.collectAsState().value != null -> L.settings.assistants.connectionProblem
        agent == AgentKind.CLAUDE && (vm.claudeConfig.settings.collectAsState().value == null ||
            "mcp__${AndroidLocalBridgeServer.JARVIS_MCP_NAME}" !in vm.claudeConfig.rules("allow")) ->
            L.jarvis.settings.n2LetJarvisToolsRunWithout
        voice && !remember(resumeCount()) { JarvisController.hasMic() } -> L.settings.assistants.microphone
        else -> L.settings.assistants.setupChecked
    }
    Text(next, style = MaterialTheme.typography.bodySmall)
}

@Composable
internal fun JarvisSetup(checks: MutableMap<AgentKind, Boolean>, open: (SettingsSection) -> Unit) {
    val id by P.agent.state.collectAsState()
    val agent = AgentKind.entries.firstOrNull { it.name == id && it != AgentKind.LOCAL }
    val enabled by JarvisController.vm.enabledAgents.collectAsState()
    val voice by P.voiceAssistant.state.collectAsState()
    searchDependency(agent == null || agent !in enabled, "settings.assistants.setupAgent", L.settings.assistants.setupAgent) { true }
    SettingsCardRow {
        SearchableSetting(SettingsSection.JARVIS_SETUP, L.settings.assistants.setupAgent) {
            JarvisInset {
                Text(L.settings.assistants.setupAgent, style = MaterialTheme.typography.labelLarge)
                Text(when {
                    agent == null -> L.jarvis.settings.pickTheAgentJarvisTalksTo
                    agent !in enabled -> L.jarvis.settings.agenttitleIsTurnedOffInSettings(MemberHealth.agentName(agent))
                    else -> MemberHealth.agentName(agent)
                })
            }
        }
    }
    if (agent == null || agent !in enabled) {
        DirectoryLinks(SettingsSection.JARVIS_AGENT to Icons.Outlined.SmartToy,
            SettingsSection.AGENT_SELECTION to Icons.Outlined.Tune, open = open)
        return
    }
    searchDependency(!voice, "settings.assistants.setupAgent", L.settings.assistants.setupAgent) {
        it == "settings.assistants.microphone"
    }
    searchDependency(agent != AgentKind.CLAUDE, "settings.assistants.setupAgent", L.settings.assistants.setupAgent) {
        it == "jarvis.settings.n2LetJarvisToolsRunWithout"
    }
    key(agent) {
        var refresh by remember { mutableIntStateOf(0) }
        val resume = resumeCount()
        val ready = LocalSettingsReady.current && ai.antigem.ui.settings.search.LocalSettingsSearchNav.current != null
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        var installed by remember { mutableStateOf<Boolean?>(null) }
        var installing by remember { mutableStateOf(false) }
        var mic by remember(resume, refresh, ready) { mutableStateOf(JarvisController.hasMic()) }
        val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { mic = it }
        SettingsCardRow {
            JarvisInset {
                TextButton(onClick = { refresh++ }, modifier = Modifier.searchableSetting(
                    SettingsSection.JARVIS_SETUP, L.settings.assistants.refresh)) { Text(L.settings.assistants.refresh) }
            }
        }
        LaunchedEffect(ready, refresh, resume) {
            if (!ready) return@LaunchedEffect
            if (agent == AgentKind.CLAUDE) JarvisController.vm.claudeConfig.loadSettings()
            installed = runCatching { JarvisSkill.isInstalled(agent) }.getOrDefault(false)
        }
        ToolConnection(agent, ready, resume, refresh, checks) { refresh++ }
        if (agent == AgentKind.CLAUDE) {
            val config = JarvisController.vm.claudeConfig
            val settings by config.settings.collectAsState()
            val error by config.settingsError.collectAsState()
            val rule = "mcp__${AndroidLocalBridgeServer.JARVIS_MCP_NAME}"
            val allowed = settings != null && rule in config.rules("allow")
            SettingsCardRow {
                SearchableSetting(SettingsSection.JARVIS_SETUP, L.jarvis.settings.n2LetJarvisToolsRunWithout,
                    hint = L.jarvis.settings.otherwiseEverySpokenAnswerWouldNeed, keywords = "permission allow approval") {
                    Step(L.jarvis.settings.n2LetJarvisToolsRunWithout, error ?: when {
                        settings == null -> L.common.checking
                        allowed -> L.common.allowed
                        else -> L.jarvis.settings.otherwiseEverySpokenAnswerWouldNeed
                    }, if (error != null) L.common.retry else L.common.allow, error != null || (!allowed && settings != null)) {
                        if (error != null) config.loadSettings() else config.addRule("allow", rule)
                    }
                }
            }
        } else JarvisNote(L.settings.assistants.agentAuthorization)
        if (voice) SettingsCardRow {
            SearchableSetting(SettingsSection.JARVIS_SETUP, L.settings.assistants.microphone) {
                Step(L.settings.assistants.microphone, if (mic) L.common.allowed else L.jarvis.settings.neededToHearYou,
                    L.common.allow, !mic) { request.launch(Manifest.permission.RECORD_AUDIO) }
            }
        }
        SettingsCardRow {
            SearchableSetting(SettingsSection.JARVIS_SETUP, L.jarvis.settings.optionalInstallTheJarvisSkill, keywords = "guide reinstall") {
                Step(L.jarvis.settings.optionalInstallTheJarvisSkill, when {
                    installing || installed == null -> L.common.checking
                    installed == true -> L.common.installed
                    else -> L.jarvis.settings.notNeededTheGuideGoesWith
                }, if (installed == true) L.common.reinstall else L.common.install, !installing && installed != null) {
                    installing = true
                    scope.launch {
                        val result = JarvisSkill.install(agent)
                        installing = false
                        result.onSuccess { installed = true }
                        Toast.makeText(context, result.fold({ L.jarvis.settings.installedValue(it) },
                            { it.message ?: L.jarvis.settings.installFailed }), Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }
}

@Composable
private fun Step(title: String, status: String, action: String, enabled: Boolean, click: () -> Unit) {
    JarvisInset {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(status, style = MaterialTheme.typography.bodyMedium)
        if (enabled) TextButton(onClick = click) { Text(action) }
    }
}

@Composable
private fun ToolConnection(
    agent: AgentKind, ready: Boolean, resume: Int, refresh: Int,
    checks: MutableMap<AgentKind, Boolean>, retry: () -> Unit
) {
    val vm = JarvisController.vm
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val name = AndroidLocalBridgeServer.JARVIS_MCP_NAME
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var found by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(ready, resume, refresh) {
        if (!ready) return@LaunchedEffect
        busy = true
        error = null
        when (agent) {
            AgentKind.CLAUDE -> vm.claudeConfig.loadMcp(null)
            AgentKind.AGY -> vm.loadMcpServers()
            AgentKind.DSH -> vm.dshBackend.settings.load()
            AgentKind.OPENCODE -> vm.openCodeBackend.client.mcpList().onSuccess { servers ->
                val server = servers.find { it.name == name }
                found = server != null
                status = server?.error ?: server?.status
            }.onFailure { error = it.message ?: L.settings.dialog.pageUnavailable }
            AgentKind.CODEX -> vm.codexBackend.mcpList().onSuccess { servers ->
                val server = servers.find { it.name == name }
                found = server != null
                status = server?.error ?: server?.status
            }.onFailure { error = it.message ?: L.settings.dialog.pageUnavailable }
            AgentKind.KIRO -> Unit
            AgentKind.LOCAL -> Unit
        }
        busy = false
    }
    var added = found
    var detail = status
    var failure = error
    var loading = busy || !ready
    when (agent) {
        AgentKind.CLAUDE -> {
            val session = vm.claudeConfig.jarvisMcp
            val server = session.mcpServers.collectAsState().value.find { it.name == name }
            added = server != null
            detail = server?.error ?: server?.status ?: session.mcpAddError.collectAsState().value?.second
            failure = session.loadError.collectAsState().value
            loading = loading || session.mcpLoading.collectAsState().value || name in session.mcpOps.collectAsState().value
        }
        AgentKind.AGY -> {
            val server = vm.mcpServers.collectAsState().value.find { it.name == name }
            added = server != null
            detail = if (server?.isEnabled == false) L.common.disabled else server?.error ?: server?.status
            failure = vm.mcpErrorMessage.collectAsState().value
            loading = loading || vm.isMcpLoading.collectAsState().value
        }
        AgentKind.DSH -> {
            val settings = vm.dshBackend.settings
            val config by settings.config.collectAsState()
            added = config?.mcp?.any { it.name == name && !it.disabled } == true
            failure = settings.error.collectAsState().value ?: if (config == null) L.settings.dialog.pageUnavailable else null
            detail = if (settings.restartPending.collectAsState().value) L.settings.assistants.restart else null
        }
        else -> Unit
    }
    SideEffect {
        if (ready) {
            if (loading || failure != null || (added && (detail == L.common.disabled ||
                    detail?.lowercase() in listOf("disabled", "failed", "error", "disconnected")))) checks.remove(agent)
            else checks[agent] = added
        }
    }
    val problem by JarvisController.mcpProblem.collectAsState()
    SettingsCardRow {
        if (problem) JarvisHint(L.jarvis.settings.jarvisReportedThatItsAppTools(MemberHealth.agentName(agent)))
        SearchableSetting(SettingsSection.JARVIS_SETUP, L.jarvis.settings.n1AddTheJarvisMcpServer,
            hint = L.jarvis.settings.requiredTheseAreTheToolsJarvis, keywords = "tools connect") {
            Step(L.jarvis.settings.n1AddTheJarvisMcpServer, when {
                loading -> L.common.checking
                failure != null -> failure.orEmpty()
                added -> listOfNotNull(L.common.added, detail).joinToString(" · ")
                else -> detail ?: L.jarvis.settings.requiredTheseAreTheToolsJarvis
            }, if (failure != null || added) L.common.refresh else L.common.add, !loading) {
                if (failure != null || added) retry()
                else {
                    val key = LocalServerAuth.key(context)
                    val headers = if (key.isBlank()) emptyMap() else mapOf("X-Device-Id" to key)
                    val url = "http://127.0.0.1:${AndroidLocalBridgeServer.DEFAULT_PORT}/jarvis"
                    when (agent) {
                        AgentKind.CLAUDE -> vm.claudeConfig.addMcp(ClaudeMcpAddRequest(name = name, transport = "http", url = url, headers = headers), null)
                        AgentKind.AGY -> vm.saveMcpServer(McpServerSpec(serverName = name, serverUrl = url, headers = headers))
                        AgentKind.DSH -> vm.dshBackend.settings.config.value?.let { config ->
                            val server = DshMcpServer(name = name, transport = "streamable-http", url = url, headers = headers)
                            busy = true
                            vm.dshBackend.settings.saveMcp(config.mcp.filter { it.name != name } + server) { message ->
                                busy = false
                                Toast.makeText(context, message ?: L.jarvis.settings.addedToDsh, Toast.LENGTH_SHORT).show()
                            }
                        }
                        AgentKind.CODEX, AgentKind.OPENCODE -> {
                            busy = true
                            scope.launch {
                                val result = if (agent == AgentKind.CODEX) vm.codexBackend.addRemoteMcp(name, url, headers)
                                    else vm.openCodeBackend.client.addRemoteMcp(name, url, headers)
                                result.onSuccess { retry() }.onFailure {
                                    Toast.makeText(context, it.message ?: L.jarvis.settings.couldNotAddIt, Toast.LENGTH_LONG).show()
                                }
                                busy = false
                            }
                        }
                        AgentKind.KIRO -> Toast.makeText(context, L.jarvis.settings.addKiroMcpWithCli, Toast.LENGTH_LONG).show()
                        AgentKind.LOCAL -> Unit
                    }
                }
            }
        }
    }
}
