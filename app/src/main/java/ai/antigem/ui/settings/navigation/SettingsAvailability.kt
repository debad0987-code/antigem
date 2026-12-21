package ai.antigem.ui.settings.navigation

import ai.antigem.BuildConfig
import ai.antigem.domain.model.AgentKind
import ai.antigem.ui.donate.Donate
import ai.antigem.ui.settings.SettingsSection

/** Immutable inputs so background indexing and foreground navigation apply the same page gates.
 * The chat adapter supplies only enabled agents with bindings in this window. */
internal data class SettingsAvailability(
    val agents: Set<AgentKind>,
    val developer: Boolean,
    val remote: Boolean,
    val localInstalled: Boolean?,
    val jarvisEnabled: Boolean,
    val voiceAssistant: Boolean,
    val pcActive: Boolean = false,
) {
    fun allows(section: SettingsSection): Boolean = when (section) {
        SettingsSection.CLAUDE, SettingsSection.CLAUDE_PAGE -> AgentKind.CLAUDE in agents
        SettingsSection.OPENCODE, SettingsSection.OPENCODE_PAGE -> AgentKind.OPENCODE in agents
        SettingsSection.CODEX, SettingsSection.CODEX_PAGE -> AgentKind.CODEX in agents
        SettingsSection.DSH, SettingsSection.DSH_PAGE -> BuildConfig.TARGET_ABI != "x86_64" && AgentKind.DSH in agents
        SettingsSection.KIRO, SettingsSection.KIRO_PAGE -> AgentKind.KIRO in agents
        SettingsSection.LOCAL, SettingsSection.LOCAL_RUNTIME, SettingsSection.LOCAL_MODELS, SettingsSection.LOCAL_DEFAULTS -> AgentKind.LOCAL in agents
        SettingsSection.ANTIGRAVITY, SettingsSection.AGY_CLI, SettingsSection.AGY_CLOUD,
        SettingsSection.AGY_ACCOUNT, SettingsSection.AGY_ACCOUNTS, SettingsSection.AGY_PROVIDER, SettingsSection.AGY_PRIVACY,
        SettingsSection.AGY_RULES, SettingsSection.AGY_PROJECTS, SettingsSection.AGY_APPROVAL,
        SettingsSection.AGY_VOICE, SettingsSection.MCP, SettingsSection.AGY_MCP_CATALOG, SettingsSection.SKILLS_PLUGINS, SettingsSection.AGY_PLUGINS,
        SettingsSection.COMMANDS -> AgentKind.AGY in agents
        SettingsSection.DEVELOPER, SettingsSection.DIAGNOSTICS,
        SettingsSection.DEV_LOGS, SettingsSection.DEV_RUNTIME -> developer
        SettingsSection.DONATE -> Donate.enabled
        SettingsSection.ANDROID_DEV -> BuildConfig.TARGET_ABI != "x86_64"
        SettingsSection.UBUNTU_CHROOT, SettingsSection.UBUNTU_SESSION, SettingsSection.UBUNTU_STORAGE, SettingsSection.UBUNTU_NETWORK, SettingsSection.UBUNTU_PACKAGES, SettingsSection.UBUNTU_BACKUP, SettingsSection.UBUNTU_MAINTENANCE -> BuildConfig.HAS_CHROOT && !pcActive
        SettingsSection.SERVER_ADDRESSES, SettingsSection.SERVER_SSH, SettingsSection.SERVER_CONTROL, SettingsSection.SERVER_FORWARDS, SettingsSection.SERVER_SECURITY, SettingsSection.SERVER_PATHS -> !pcActive
        SettingsSection.BACKUPS -> !remote && !pcActive && localInstalled == true
        SettingsSection.APP_RESET -> !remote && !pcActive
        SettingsSection.JARVIS_SETUP -> jarvisEnabled
        SettingsSection.JARVIS_WAKE, SettingsSection.JARVIS_LISTEN, SettingsSection.JARVIS_VOICE,
        SettingsSection.JARVIS_SEND, SettingsSection.JARVIS_FOLLOW_UP, SettingsSection.JARVIS_INTERRUPTIONS, SettingsSection.JARVIS_RECOGNITION,
        SettingsSection.JARVIS_SHORTCUTS, SettingsSection.JARVIS_ENGINE, SettingsSection.JARVIS_DELIVERY -> voiceAssistant
        SettingsSection.UTILITIES, SettingsSection.TERMUX_ONLY -> false
        else -> true
    }
}

/** Jarvis lists only destinations that have a complete, public, section-only
 * address. Typed agent pages are still available to the existing launch adapters. */
internal fun jarvisSettingsPages(includeDefaults: Boolean = false): List<SettingsSection> {
    val controller = ai.antigem.data.jarvis.JarvisController
    if (!controller.isAttached) return emptyList()
    val prefs = ai.antigem.data.jarvis.JarvisPreferences
    val remote = ai.antigem.data.preferences.AuthPreferences.currentRemoteMode
    val access = SettingsAvailability(
        controller.vm.enabledAgents.value, ai.antigem.data.debug.DeveloperOptions.enabled,
        remote, !remote && ai.antigem.data.local.LocalEnvironmentManager.isInstalled(controller.app),
        prefs.enabled.state.value, prefs.voiceAssistant.state.value,
        ai.antigem.data.pc.PcConnect.active() != null
    )
    val parameterized = setOf(
        SettingsSection.CLAUDE_PAGE, SettingsSection.OPENCODE_PAGE, SettingsSection.CODEX_PAGE,
        SettingsSection.DSH_PAGE, SettingsSection.KIRO_PAGE, SettingsSection.PET_EDIT, SettingsSection.LANGUAGE_TEXTS)
    return SettingsSection.entries.filter { access.allows(it) && (includeDefaults || it !in parameterized) }
}
