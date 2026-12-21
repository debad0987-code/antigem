package ai.antigem.ui.settings.navigation

import ai.antigem.i18n.L
import ai.antigem.i18n.LanguageManager
import ai.antigem.ui.claude.ClaudeSettingsPage
import ai.antigem.ui.codex.CodexSettingsPage
import ai.antigem.ui.components.pet.PetKind
import ai.antigem.ui.dsh.DshSettingsPage
import ai.antigem.ui.kiro.KiroSettingsPage
import ai.antigem.ui.opencode.OpenCodeSettingsPage
import ai.antigem.ui.settings.SettingsSection

/** The page and its argument travel together, including while the previous page slides out. */
internal sealed class SettingsRoute(val section: SettingsSection) {
    private data class Simple(val id: SettingsSection) : SettingsRoute(id)
    data class Claude(val page: ClaudeSettingsPage) : SettingsRoute(SettingsSection.CLAUDE_PAGE)
    data class OpenCode(val page: OpenCodeSettingsPage) : SettingsRoute(SettingsSection.OPENCODE_PAGE)
    data class Codex(val page: CodexSettingsPage) : SettingsRoute(SettingsSection.CODEX_PAGE)
    data class Dsh(val page: DshSettingsPage) : SettingsRoute(SettingsSection.DSH_PAGE)
    data class Kiro(val page: KiroSettingsPage) : SettingsRoute(SettingsSection.KIRO_PAGE)
    data class LanguageTexts(val id: String) : SettingsRoute(SettingsSection.LANGUAGE_TEXTS)
    data class Pet(val id: String) : SettingsRoute(SettingsSection.PET_EDIT)
    data class ReaGroup(val id: String) : SettingsRoute(SettingsSection.REA_GROUPS)
    data class Ubuntu(val path: String?, val destination: SettingsSection = SettingsSection.UBUNTU_CHROOT) : SettingsRoute(destination)

    val title: String get() = when (this) {
        is Claude -> L.settings.dialog.claudeCodeTitle(page.title)
        is OpenCode -> L.settings.shell.agentPage(section.title, page.title)
        is Codex -> L.settings.shell.agentPage(section.title, page.title)
        is Dsh -> L.settings.shell.agentPage(section.title, page.title)
        is Kiro -> L.settings.shell.agentPage(section.title, page.title)
        is ReaGroup -> L.settings.reaGroups.editTools
        is Pet -> if (id.startsWith("pack:")) {
            ai.antigem.ui.components.pet.pack.PetPacks.info(id.removePrefix("pack:"))?.name ?: section.title
        } else PetKind.entries.firstOrNull { it.id == id && it != PetKind.PACK }?.displayName ?: section.title
        else -> when (section) {
            SettingsSection.MCP, SettingsSection.AGY_MCP_CATALOG, SettingsSection.SKILLS_PLUGINS, SettingsSection.AGY_PLUGINS,
            SettingsSection.AGY_CLI, SettingsSection.AGY_ACCOUNT, SettingsSection.AGY_ACCOUNTS,
            SettingsSection.AGY_PROVIDER, SettingsSection.AGY_PRIVACY, SettingsSection.AGY_RULES, SettingsSection.AGY_PROJECTS,
            SettingsSection.AGY_APPROVAL, SettingsSection.COMMANDS, SettingsSection.AGY_CLOUD, SettingsSection.AGY_VOICE -> L.settings.shell.agentPage(L.common.antigravity, section.title)
            SettingsSection.LOCAL_RUNTIME, SettingsSection.LOCAL_MODELS, SettingsSection.LOCAL_DEFAULTS -> L.settings.shell.agentPage(L.common.onDevice, section.title)
            SettingsSection.EGM_SETUP, SettingsSection.EGM_REVIEW, SettingsSection.EGM_REPORTS, SettingsSection.EGM_INSTRUCTIONS -> L.settings.shell.agentPage(SettingsSection.EGM.title, section.title)
            else -> section.title
        }
    }

    val subtitle: String get() = when (this) {
        is Claude -> page.subtitle
        is OpenCode -> page.subtitle
        is Codex -> page.subtitle
        is Dsh -> page.subtitle
        is Kiro -> page.subtitle
        else -> section.subtitle
    }

    companion object {
        val Home: SettingsRoute = Simple(SettingsSection.MAIN)

        /** Defaults for old links that carry only a section name. Never reuse another request's argument. */
        fun of(section: SettingsSection): SettingsRoute = when (section) {
            SettingsSection.MAIN -> Home
            SettingsSection.CLAUDE_PAGE -> Claude(ClaudeSettingsPage.ACCOUNT)
            SettingsSection.OPENCODE_PAGE -> OpenCode(OpenCodeSettingsPage.SERVER)
            SettingsSection.CODEX_PAGE -> Codex(CodexSettingsPage.ACCOUNT)
            SettingsSection.DSH_PAGE -> Dsh(DshSettingsPage.SERVER)
            SettingsSection.KIRO_PAGE -> Kiro(KiroSettingsPage.SERVER)
            SettingsSection.PET_EDIT -> Pet(PetKind.GEMMY.id)
            SettingsSection.LANGUAGE_TEXTS -> LanguageTexts(LanguageManager.currentId)
            SettingsSection.UBUNTU_CHROOT, SettingsSection.UBUNTU_SESSION, SettingsSection.UBUNTU_STORAGE, SettingsSection.UBUNTU_NETWORK, SettingsSection.UBUNTU_PACKAGES, SettingsSection.UBUNTU_BACKUP, SettingsSection.UBUNTU_MAINTENANCE -> Ubuntu(ai.antigem.data.local.chroot.ChrootManager.activePath.value, section)
            else -> Simple(section)
        }

        /** A stale result must not silently select the default agent page or a different pet. */
        fun fromSearch(section: SettingsSection, page: String?): SettingsRoute? = when (section) {
            SettingsSection.CLAUDE_PAGE -> ClaudeSettingsPage.entries.find { it.name == page }?.let { Claude(it) }
            SettingsSection.OPENCODE_PAGE -> OpenCodeSettingsPage.entries.find { it.name == page }?.let { OpenCode(it) }
            SettingsSection.CODEX_PAGE -> CodexSettingsPage.entries.find { it.name == page }?.let { Codex(it) }
            SettingsSection.DSH_PAGE -> DshSettingsPage.entries.find { it.name == page }?.let { Dsh(it) }
            SettingsSection.KIRO_PAGE -> KiroSettingsPage.entries.find { it.name == page }?.let { Kiro(it) }
            SettingsSection.PET_EDIT -> if (page != null && page.startsWith("pack:")) {
                ai.antigem.ui.components.pet.pack.PetPacks.info(page.removePrefix("pack:"))?.let { Pet(page) }
            } else PetKind.entries.find { it != PetKind.PACK && it.id == page }?.let { Pet(it.id) }
            else -> of(section)
        }
    }
}

/**
 * One delivery, distinct even if the same link is requested again after local navigation.
 * A null route means an unknown link. A null launch means no request (including premeasurement).
 */
internal class SettingsLaunch(val route: SettingsRoute?) {
    constructor(section: SettingsSection) : this(SettingsRoute.of(if (section == SettingsSection.ABOUT) SettingsSection.ABOUT_HELP else section))

    companion object {
        fun named(name: String): SettingsLaunch =
            SettingsSection.entries.find { it.name == name }?.let { SettingsLaunch(it) } ?: SettingsLaunch(null)
    }
}
