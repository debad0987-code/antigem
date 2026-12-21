package ai.antigem.ui.settings.search

import ai.antigem.BuildConfig
import ai.antigem.ui.settings.SettingsSection
import ai.antigem.i18n.LanguageManager
import ai.antigem.ui.settings.chain
import ai.antigem.ui.settings.termuxOnly
import ai.antigem.i18n.L
import ai.antigem.ui.settings.search.SettingsIndexEntry.Kind

/** Builds what Settings search finds, in the app's language now. */
internal object SettingsSearchData {
    /** Not pages to open from search: the main page, notices, and pages that need a choice first (their sub-pages are in). */
    private val NOT_PAGES = setOf(
        SettingsSection.MAIN, SettingsSection.TERMUX_ONLY, SettingsSection.LANGUAGE_TEXTS, SettingsSection.PET_EDIT,
        SettingsSection.CLAUDE_PAGE, SettingsSection.OPENCODE_PAGE, SettingsSection.CODEX_PAGE, SettingsSection.DSH_PAGE,
        SettingsSection.KIRO_PAGE,
    )

    /** The sub-page enums' titles and subtitles: (name, title, subtitle). */
    private fun subPages(section: SettingsSection): List<Triple<String, String, String>> = when (section) {
        SettingsSection.CLAUDE_PAGE -> ai.antigem.ui.claude.ClaudeSettingsPage.entries.map { Triple(it.name, it.title, it.subtitle) }
        SettingsSection.OPENCODE_PAGE -> ai.antigem.ui.opencode.OpenCodeSettingsPage.entries.map { Triple(it.name, it.title, it.subtitle) }
        SettingsSection.CODEX_PAGE -> ai.antigem.ui.codex.CodexSettingsPage.entries.map { Triple(it.name, it.title, it.subtitle) }
        SettingsSection.DSH_PAGE -> ai.antigem.ui.dsh.DshSettingsPage.entries.map { Triple(it.name, it.title, it.subtitle) }
        SettingsSection.KIRO_PAGE -> ai.antigem.ui.kiro.KiroSettingsPage.entries.map { Triple(it.name, it.title, it.subtitle) }
        else -> emptyList()
    }

    /** A sub-page's title (a pet's name for a pet's page), null when [page] is none or unknown. */
    fun pageTitle(section: SettingsSection, page: String?): String? {
        if (page == null) return null
        if (section == SettingsSection.PET_EDIT) {
            if (page.startsWith("pack:")) return ai.antigem.ui.components.pet.pack.PetPacks.info(page.removePrefix("pack:"))?.name
            return ai.antigem.ui.components.pet.PetKind.entries.firstOrNull { it.id == page }?.displayName
        }
        return subPages(section).firstOrNull { it.first == page }?.second
    }

    /** The pages from the top down to [section] (the main page left out). */
    fun chain(section: SettingsSection): List<SettingsSection> = section.chain()

    /** "Agents › Chat alerts": [section]'s place, its sub-page's title instead of the generic one. */
    fun path(section: SettingsSection, page: String?, includeSelf: Boolean = true, chroot: Boolean = false): String {
        val c = section.chain(chroot).let { if (includeSelf) it else it.dropLast(1) }
        return c.mapIndexed { i, s -> if (i == c.lastIndex && s == section) pageTitle(s, page) ?: s.title else s.title }
            .reduceOrNull { parent, child -> L.settings.home.path(parent, child) }.orEmpty()
    }

    /** The top page [section] is under (the group a result shows in). */
    fun top(section: SettingsSection): SettingsSection = section.chain(false).firstOrNull() ?: section

    /**
     * Everything searchable now: the rows the build found, every page and sub-page, and [dynamic] items. [available]
     * leaves out pages the user can't open now (an agent that is off).
     */
    fun build(available: (SettingsSection) -> Boolean, dynamic: List<SettingsIndexEntry>, chroot: Boolean = false,
              pcActive: Boolean = false, localTermux: Boolean = false): SettingsSearchIndex {
        val out = ArrayList<SettingsIndexEntry>(GeneratedSettingsIndex.COUNT + 120 + dynamic.size)
        // pages
        for (s in SettingsSection.entries) {
            if (s in NOT_PAGES || !available(s)) continue
            val aliases = when (s) {
                SettingsSection.JARVIS_AGENT -> "voice agent backend model"
                SettingsSection.JARVIS_AVATAR -> "custom avatar images orb"
                SettingsSection.JARVIS_SHORTCUTS -> "voice commands phrases stop repeat interrupt"
                SettingsSection.JARVIS_COMMAND_CENTER -> "manager autopilot"
                SettingsSection.TEAMS_FRESH -> "new chat context reset summary"
                SettingsSection.TEAMS_RULE -> "idle tokens smart always continue"
                SettingsSection.TEAMS_NOTIFICATIONS -> "alerts quiet hours schedule"
                SettingsSection.TEAMS_KNOWLEDGE -> "profile facts growth agent memory"
                SettingsSection.AGY_CLOUD -> "cloud projects repositories github drive connections"
                SettingsSection.TERMINAL_TEXT -> "terminal customization font appearance look style"
                SettingsSection.TERMINAL_KEYS -> "keyboard ctrl esc toolbar termux extra keys"
                SettingsSection.TERMINAL_LINUX -> "termux ubuntu chroot linux desktop X11"
                SettingsSection.STEM_RENDERING -> "STEM syntax examples guide"
                SettingsSection.CHAT_HEADER -> "chat header icons buttons shortcuts"
                SettingsSection.LANGUAGE -> "app language installed languages translation locale english"
                SettingsSection.AGENT_PICKER -> "new chat compact agents row"
                SettingsSection.FLOATING_PILLS -> "floating switcher"
                SettingsSection.GLASS_MOTION -> "blur effects dropdown animations"
                SettingsSection.SLASH_COMMANDS -> "slash commands"
                SettingsSection.WEBVIEW_EXTENSIONS -> "custom antigem plugins zip"
                SettingsSection.PLUGIN_REPOSITORIES -> "github plugin store sdk"
                SettingsSection.CHAT_JUMP -> "jump to bottom button"
                SettingsSection.STEM_BUNDLE -> "download remove cache libraries"
                SettingsSection.GITLAB -> "glab gitlab git clone repo self hosted"
                else -> ""
            }
            val jarvis = if (s == SettingsSection.LANGUAGE) "app_language" else null
            out += SettingsIndexEntry("page:${s.name}", s, null, s.title, s.subtitle, aliases, jarvis, Kind.PAGE, path(s, null, includeSelf = false, chroot = chroot))
        }
        for (s in listOf(SettingsSection.CLAUDE_PAGE, SettingsSection.OPENCODE_PAGE, SettingsSection.CODEX_PAGE, SettingsSection.DSH_PAGE, SettingsSection.KIRO_PAGE)) {
            if (!available(s)) continue
            for ((name, title, subtitle) in subPages(s)) {
                out += SettingsIndexEntry("page:${s.name}:$name", s, name, title, subtitle, "", null, Kind.PAGE, path(s, null, includeSelf = false, chroot = chroot))
            }
        }
        // rows (written by the build from every searchableSetting(…) / SearchableSetting(…))
        val lines = GeneratedSettingsIndex.DATA.split('\n')
        for (i in 0 until GeneratedSettingsIndex.COUNT) {
            val f = lines.getOrNull(i)?.split('\t') ?: continue
            // The index scans source, including the two beta switches hidden on the Alpha channel.
            if (BuildConfig.IS_ALPHA && (f[0] == "UPDATES/settings.updateSettings.getBetaUpdates2" ||
                    f[0] == "DEVELOPER/settings.developer.alwaysBeta")) continue
            val section = GeneratedSettingsIndex.section(i)
            if (f[0] == "TERMINAL/settings.terminal.updateLinux" && !localTermux) continue
            if (!available(section) || (chroot && section.termuxOnly) ||
                (pcActive && section == SettingsSection.SERVERS)) continue
            val page = f.getOrNull(1)?.takeIf { it.isNotEmpty() }
            out += SettingsIndexEntry(
                id = f[0], section = section, page = page,
                title = GeneratedSettingsIndex.title(i), hint = GeneratedSettingsIndex.hint(i),
                keywords = f.getOrNull(2).orEmpty(), jarvis = f.getOrNull(3)?.takeIf { it.isNotEmpty() },
                kind = Kind.SETTING, path = path(section, page, chroot = chroot), generatedRow = i
            )
        }
        out += dynamic.filter { available(it.section) }
        return SettingsSearchIndex(out)
    }

    @Suppress("UNUSED_PARAMETER")
    fun dynamic(context: android.content.Context, mcpNames: List<String>): List<SettingsIndexEntry> =
        dynamic(mcpNames, LanguageManager.languages)

    /** Things the app has now: languages, pets and the Antigravity MCP servers ([mcpNames]). */
    fun dynamic(mcpNames: List<String>, languages: List<LanguageManager.Info>,
        packs: List<ai.antigem.ui.components.pet.pack.PackInfo> = ai.antigem.ui.components.pet.pack.PetPacks.packs.value): List<SettingsIndexEntry> {
        val out = ArrayList<SettingsIndexEntry>()
        runCatching {
            for (l in languages) {
                out += SettingsIndexEntry("lang:${l.id}", SettingsSection.LANGUAGE, null, l.name,
                    l.nativeName.takeIf { it.isNotBlank() && it != l.name }, "language ${l.code}", null, Kind.ITEM,
                    path(SettingsSection.LANGUAGE, null))
            }
        }
        runCatching {
            for (p in ai.antigem.ui.components.pet.PetKind.entries) {
                if (p == ai.antigem.ui.components.pet.PetKind.PACK) continue
                out += SettingsIndexEntry("pet:${p.id}", SettingsSection.PET_EDIT, p.id, p.displayName, null, "pet",
                    null, Kind.ITEM, path(SettingsSection.MY_PETS, null))
            }
            for (pack in packs) {
                out += SettingsIndexEntry("pet:pack:${pack.id}", SettingsSection.PET_EDIT, "pack:${pack.id}",
                    pack.name, pack.author.takeIf { it.isNotBlank() }, "pet pack", null, Kind.ITEM,
                    path(SettingsSection.MY_PETS, null))
            }
        }
        for (name in mcpNames.distinct()) {
            out += SettingsIndexEntry("mcp:$name", SettingsSection.MCP, null, name, null, "mcp server", null, Kind.ITEM,
                path(SettingsSection.MCP, null))
        }
        return out
    }
}
