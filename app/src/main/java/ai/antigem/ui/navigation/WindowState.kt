package ai.antigem.ui.navigation

import ai.antigem.AppViewMode
import ai.antigem.domain.model.AgentKind
import ai.antigem.ui.settings.SettingsSection
import ai.antigem.ui.settings.navigation.SettingsLaunch
import ai.antigem.ui.settings.navigation.SettingsRoute
import ai.antigem.ui.teams.TeamsEntry
import android.os.Bundle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable

/** Only identifiers travel through saved instance state. Never serialize a page, editor or manager. */
internal fun SettingsRoute.saveRoute() = Bundle().apply {
    putString("section", section.name)
    val argument = when (val route = this@saveRoute) {
        is SettingsRoute.Claude -> route.page.name
        is SettingsRoute.Codex -> route.page.name
        is SettingsRoute.OpenCode -> route.page.name
        is SettingsRoute.Dsh -> route.page.name
        is SettingsRoute.Kiro -> route.page.name
        is SettingsRoute.LanguageTexts -> route.id
        is SettingsRoute.Pet -> route.id
        is SettingsRoute.ReaGroup -> route.id
        is SettingsRoute.Ubuntu -> route.path
        else -> null
    }
    putString("arg", argument)
}

internal fun Bundle.restoreRoute(): SettingsRoute? {
    val section = SettingsSection.entries.find { it.name == getString("section") } ?: return null
    val argument = getString("arg")
    return when (section) {
        SettingsSection.LANGUAGE_TEXTS -> argument?.let { SettingsRoute.LanguageTexts(it) }
        SettingsSection.REA_GROUPS -> argument?.let { SettingsRoute.ReaGroup(it) } ?: SettingsRoute.of(section)
        SettingsSection.PET_EDIT -> argument?.let { SettingsRoute.Pet(it) }
        SettingsSection.UBUNTU_CHROOT, SettingsSection.UBUNTU_SESSION, SettingsSection.UBUNTU_STORAGE, SettingsSection.UBUNTU_NETWORK, SettingsSection.UBUNTU_PACKAGES, SettingsSection.UBUNTU_BACKUP, SettingsSection.UBUNTU_MAINTENANCE -> SettingsRoute.Ubuntu(argument, section)
        else -> SettingsRoute.fromSearch(section, argument)
    }
}

private fun WindowVisit.saveVisit() = Bundle().apply {
    putLong("visit", id)
    putString("pane", RouteCodec.serializeViewMode(pane))
    terminalSessionId?.let { putString("terminalSession", it) }
    putBoolean("drawer", fromDrawer)
    putBoolean("open", drawerOpen)
    teamsHistory?.let { putBundle("teamHistory", it.save()) }
    settings?.let { putBundle("settings", it.route?.saveRoute() ?: Bundle()) }
    teams?.let {
        putString("teams", it.kind.name)
        putString("target", it.id)
    }
    chat?.let {
        putString("chat", it.id)
        putString("agent", it.agent.name)
        putString("team", it.team)
    }
    unsent?.let {
        putString("draftSession", it.sessionId)
        putString("model", it.modelId)
        putString("workspace", it.workspaceUri)
        putString("cloud", it.cloudProjectId)
        putBoolean("sharedDraft", sharedDraft)
    }
    putStringArrayList("conversations", ArrayList(conversations))
}

private fun Bundle.restoreVisit(): WindowVisit? {
    val mode = RouteCodec.parseViewMode(getString("pane")) ?: return null
    val launch = getBundle("settings")?.let { SettingsLaunch(it.restoreRoute()) }
    val teams = TeamsEntry.Kind.entries.find { it.name == getString("teams") }?.let { TeamsEntry(it, getString("target")) }
    return WindowVisit(getLong("visit"), mode, launch, getBoolean("drawer"), teams).also { visit ->
        val agent = AgentKind.entries.find { it.name == getString("agent") }
        val chat = getString("chat")
        if (agent != null && chat != null) {
            visit.chat = ChatTarget(chat, agent, getString("team"))
            visit.sharedDraft = getBoolean("sharedDraft")
            visit.unsent = getString("draftSession")?.let { session ->
                ai.antigem.domain.model.Conversation(
                    id = chat, agent = agent, sessionId = session, modelId = getString("model").orEmpty(),
                    workspaceUri = getString("workspace").orEmpty(), cloudProjectId = getString("cloud")
                )
            }
        }
        visit.terminalSessionId = getString("terminalSession")
        visit.drawerOpen = getBoolean("open")
        getBundle("teamHistory")?.let { visit.teamsHistory?.restore(it) }
        getStringArrayList("conversations")?.let { visit.conversations.addAll(it) }
    }
}

@Composable
internal fun rememberWindowHistory(initial: AppViewMode, floating: Boolean = false): WindowHistory =
    rememberSaveable(floating, saver = listSaver<WindowHistory, Bundle>(
        save = { history -> history.stack.map { it.saveVisit() } },
        restore = { entries -> WindowHistory(initial, floating, entries.mapNotNull { it.restoreVisit() }) }
    )) { WindowHistory(initial, floating) }
