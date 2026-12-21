package ai.antigem.ui.settings.agents

import ai.antigem.data.context.GlobalContext
import ai.antigem.data.agent.local.LocalState
import ai.antigem.domain.model.AgentKind
import ai.antigem.i18n.L
import ai.antigem.ui.agents.AgentStatusEntry
import ai.antigem.ui.claude.ClaudeSettingsPage as Claude
import ai.antigem.ui.codex.CodexSettingsPage as Codex
import ai.antigem.ui.components.AgentLogo
import ai.antigem.ui.dsh.DshSettingsPage as Dsh
import ai.antigem.ui.kiro.KiroSettingsPage as Kiro
import ai.antigem.ui.opencode.OpenCodeSettingsPage as OpenCode
import ai.antigem.ui.settings.*
import ai.antigem.ui.settings.SettingsSection.*
import ai.antigem.ui.settings.components.*
import ai.antigem.ui.settings.home.homeAccents
import ai.antigem.ui.settings.navigation.SettingsRoute
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

/** Only cached status is used here. Login, installation and provider discovery belong to the child. */
@Composable
internal fun AgentDirectory(
    section: SettingsSection,
    statuses: List<AgentStatusEntry>,
    localState: LocalState?,
    open: (SettingsRoute) -> Unit
) {
    val accents = homeAccents()
    val rows = mutableListOf<SettingsRowItem>()
    fun link(icon: ImageVector, route: SettingsRoute, title: String) {
        val id = when (route) {
            is SettingsRoute.Claude -> route.page.name
            is SettingsRoute.Codex -> route.page.name
            is SettingsRoute.Dsh -> route.page.name
            is SettingsRoute.Kiro -> route.page.name
            is SettingsRoute.OpenCode -> route.page.name
            else -> route.section.name
        }
        rows += SettingsRowItem(icon, accents[rows.size % accents.size], title, id) { open(route) }
    }
    fun child(icon: ImageVector, page: SettingsSection) =
        link(icon, SettingsRoute.of(page), page.title)
    val agent = when (section) {
        CLAUDE -> {
            fun page(icon: ImageVector, p: Claude) = link(icon, SettingsRoute.Claude(p), p.title)
            page(Icons.Outlined.AccountCircle, Claude.ACCOUNT)
            page(Icons.Outlined.Cloud, Claude.PROVIDERS)
            page(Icons.Outlined.Tune, Claude.DEFAULTS)
            page(Icons.Outlined.Security, Claude.PERMISSIONS)
            page(Icons.Outlined.Description, Claude.MEMORY)
            page(Icons.Outlined.Hub, Claude.MCP)
            page(Icons.Outlined.Extension, Claude.PLUGINS)
            page(Icons.Outlined.Psychology, Claude.SKILLS)
            page(Icons.Outlined.Code, Claude.ADVANCED)
            AgentKind.CLAUDE
        }
        CODEX -> {
            fun page(icon: ImageVector, p: Codex) = link(icon, SettingsRoute.Codex(p), p.title)
            page(Icons.Outlined.AccountCircle, Codex.ACCOUNT)
            page(Icons.Outlined.Cloud, Codex.PROVIDERS)
            page(Icons.Outlined.DataUsage, Codex.USAGE)
            page(Icons.Outlined.Security, Codex.PERMISSIONS)
            page(Icons.Outlined.Hub, Codex.MCP)
            page(Icons.Outlined.Extension, Codex.PLUGINS)
            page(Icons.Outlined.Psychology, Codex.SKILLS)
            AgentKind.CODEX
        }
        OPENCODE -> {
            fun page(icon: ImageVector, p: OpenCode) = link(icon, SettingsRoute.OpenCode(p), p.title)
            page(Icons.Outlined.Dns, OpenCode.SERVER)
            page(Icons.Outlined.Cloud, OpenCode.PROVIDERS)
            page(Icons.Outlined.Tune, OpenCode.DEFAULTS)
            page(Icons.Outlined.Hub, OpenCode.MCP)
            page(Icons.Outlined.Psychology, OpenCode.SKILLS)
            AgentKind.OPENCODE
        }
        DSH -> {
            fun page(icon: ImageVector, p: Dsh) = link(icon, SettingsRoute.Dsh(p), p.title)
            page(Icons.Outlined.Dns, Dsh.SERVER)
            page(Icons.Outlined.Cloud, Dsh.PROVIDERS)
            page(Icons.Outlined.Security, Dsh.PERMISSIONS)
            page(Icons.Outlined.Hub, Dsh.MCP)
            page(Icons.Outlined.Extension, Dsh.PLUGINS)
            page(Icons.Outlined.Psychology, Dsh.SKILLS)
            page(Icons.Outlined.Language, Dsh.BROWSER)
            AgentKind.DSH
        }
        KIRO -> {
            fun page(icon: ImageVector, p: Kiro) = link(icon, SettingsRoute.Kiro(p), p.title)
            page(Icons.Outlined.Dns, Kiro.SERVER)
            page(Icons.Outlined.AccountCircle, Kiro.ACCOUNT)
            AgentKind.KIRO
        }
        LOCAL -> {
            child(Icons.Outlined.Memory, LOCAL_RUNTIME)
            child(Icons.Outlined.Download, LOCAL_MODELS)
            child(Icons.Outlined.Tune, LOCAL_DEFAULTS)
            AgentKind.LOCAL
        }
        ANTIGRAVITY -> {
            child(Icons.Outlined.Terminal, AGY_CLI)
            child(Icons.Outlined.AccountCircle, AGY_ACCOUNT)
            child(Icons.Outlined.People, AGY_ACCOUNTS)
            child(Icons.Outlined.Cloud, AGY_PROVIDER)
            child(Icons.Outlined.Cloud, AGY_CLOUD)
            child(Icons.Outlined.Lock, AGY_PRIVACY)
            child(Icons.Outlined.Security, COMMANDS)
            child(Icons.Outlined.Hub, MCP)
            child(Icons.Outlined.Storefront, AGY_MCP_CATALOG)
            child(Icons.Outlined.Psychology, SKILLS_PLUGINS)
            child(Icons.Outlined.Extension, AGY_PLUGINS)
            child(Icons.Outlined.HeadsetMic, AGY_VOICE)
            AgentKind.AGY
        }
        else -> return
    }
    val fill = settingsCardColor()
    val place = if (agent == AgentKind.LOCAL) L.common.thisPhone else agentLocation()
    val status = statuses.firstOrNull { it.agent == agent }
    val prerequisite = when {
        localState == LocalState.NO_MODEL -> rows.find { it.id == LOCAL_MODELS.name }
        localState == LocalState.NO_RUNTIME -> rows.find { it.id == LOCAL_RUNTIME.name }
        agent == AgentKind.AGY && status?.isSignedOut == true -> rows.find { it.id == AGY_ACCOUNT.name }
        status != null && !status.isReady && !status.pending -> rows.firstOrNull()
        else -> null
    }
    // Bring the missing prerequisite to the top without duplicating its row.
    if (prerequisite != null) {
        rows.remove(prerequisite)
        rows.add(0, prerequisite)
    }
    // Every tool-capable agent uses MCP as its first tool page.
    val toolsStart = rows.indexOfFirst { it.id == MCP.name }
        .takeIf { it >= 2 && rows.size - it >= 2 } ?: rows.size
    SettingsList {
        item("identity") {
            SettingsCardRow(color = fill) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    AgentLogo(agent, Modifier.size(24.dp))
                    Column(Modifier.weight(1f)) {
                        Text(L.settings.shell.agentPage(section.title, place), style = MaterialTheme.typography.titleMedium)
                        Text(status?.label ?: localState?.label ?: L.common.loading,
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        val detail = if (status?.isSignedOut == true && agent in listOf(AgentKind.CODEX, AgentKind.CLAUDE, AgentKind.KIRO))
                            L.settings.agents.signInOrApi else status?.detail
                        detail?.takeIf { it.isNotBlank() }?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            Spacer(Modifier.height(SettingsGap))
        }
        navigationGroup("agent", rows.take(toolsStart), fill)
        navigationGroup("tools", rows.drop(toolsStart), fill)
    }
}

internal fun agentLocation(): String = when (GlobalContext.runPlace) {
    GlobalContext.RunPlace.ANTIGEM -> L.common.thisPhone
    GlobalContext.RunPlace.CHROOT -> L.common.ubuntuChroot
    GlobalContext.RunPlace.SERVER -> L.common.server
    GlobalContext.RunPlace.PC -> ai.antigem.data.preferences.AuthPreferences.pcOverride?.pcName?.takeIf { it.isNotBlank() } ?: L.settings.agents.computer
}

@Composable
internal fun AgentCard(content: @Composable ColumnScope.() -> Unit) {
    SettingsCardRow {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
internal fun AgentColumn(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().settingsScroll(androidx.compose.foundation.rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(SettingsGap), content = content)
}

@Composable
internal fun AgentTarget(agent: String) {
    Text(L.settings.agents.location(agent, agentLocation()), style = MaterialTheme.typography.titleMedium)
}

@Composable
internal fun AgentJob(kind: String, running: Boolean, exit: Int?, log: String) {
    val action = when (kind) {
        "update" -> L.common.update
        "uninstall", "remove" -> L.common.uninstall
        else -> L.common.install
    }
    val result = when {
        running -> L.common.running
        exit == 0 -> L.common.done
        else -> L.claude.settings.finishedExitExitCode(exit)
    }
    Text(L.settings.agents.job(action, result), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = if (running || exit == 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error)
    if (running) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (log.isNotBlank()) InstallationLog(log.lines(), kind.hashCode().toLong(), running)
}
