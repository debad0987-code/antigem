package ai.antigem.ui.settings.search

import ai.antigem.ui.settings.SettingsSection
import ai.antigem.ui.settings.search.SettingsIndexEntry.Kind
import android.content.Context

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
        if (section == SettingsSection.PET_EDIT) return runCatching { ai.antigem.ui.components.pet.PetKind.of(page).displayName }.getOrNull()
        return subPages(section).firstOrNull { it.first == page }?.second
    }

    /** The pages from the top down to [section] (the main page left out). */
    fun chain(section: SettingsSection): List<SettingsSection> {
        val out = ArrayList<SettingsSection>()
        var s = section
        var guard = 0
        while (s != SettingsSection.MAIN && guard++ < 8) {
            out.add(0, s)
            s = s.parent
        }
        return out
    }

    /** "Agents › Chat alerts": [section]'s place, its sub-page's title instead of the generic one. */
    fun path(section: SettingsSection, page: String?, includeSelf: Boolean = true): String {
        val c = chain(section).let { if (includeSelf) it else it.dropLast(1) }
        return c.mapIndexed { i, s -> if (i == c.lastIndex && s == section) pageTitle(s, page) ?: s.title else s.title }
            .joinToString(" › ")
    }

    /** The top page [section] is under (the group a result shows in). */
    fun top(section: SettingsSection): SettingsSection = chain(section).firstOrNull() ?: section

    /**
     * Everything searchable now: the rows the build found, every page and sub-page, and [dynamic] items. [available]
     * leaves out pages the user can't open now (an agent that is off).
     */
    fun build(available: (SettingsSection) -> Boolean, dynamic: List<SettingsIndexEntry>): SettingsSearchIndex {
        val out = ArrayList<SettingsIndexEntry>(GeneratedSettingsIndex.COUNT + 120 + dynamic.size)
        // pages
        for (s in SettingsSection.entries) {
            if (s in NOT_PAGES || !available(s)) continue
            out += SettingsIndexEntry("page:${s.name}", s, null, s.title, s.subtitle, "", null, Kind.PAGE, path(s, null, includeSelf = false))
        }
        for (s in listOf(SettingsSection.CLAUDE_PAGE, SettingsSection.OPENCODE_PAGE, SettingsSection.CODEX_PAGE, SettingsSection.DSH_PAGE, SettingsSection.KIRO_PAGE)) {
            if (!available(s)) continue
            for ((name, title, subtitle) in subPages(s)) {
                out += SettingsIndexEntry("page:${s.name}:$name", s, name, title, subtitle, "", null, Kind.PAGE, path(s, null, includeSelf = false))
            }
        }
        // rows (written by the build from every searchableSetting(…) / SearchableSetting(…))
        val lines = GeneratedSettingsIndex.DATA.split('\n')
        for (i in 0 until GeneratedSettingsIndex.COUNT) {
            val f = lines.getOrNull(i)?.split('\t') ?: continue
            val section = GeneratedSettingsIndex.section(i)
            if (!available(section)) continue
            val page = f.getOrNull(1)?.takeIf { it.isNotEmpty() }
            out += SettingsIndexEntry(
                id = f[0], section = section, page = page,
                title = GeneratedSettingsIndex.title(i), hint = GeneratedSettingsIndex.hint(i),
                keywords = f.getOrNull(2).orEmpty(), jarvis = f.getOrNull(3)?.takeIf { it.isNotEmpty() },
                kind = Kind.SETTING, path = path(section, page)
            )
        }
        out += dynamic.filter { available(it.section) }
        return SettingsSearchIndex(out)
    }

    /** Things the app has now: themes, languages, pets and the Antigravity MCP servers ([mcpNames]). */
    fun dynamic(context: Context, mcpNames: List<String>): List<SettingsIndexEntry> {
        val out = ArrayList<SettingsIndexEntry>()
        runCatching {
            for (t in ai.antigem.theme.ThemeManager.all()) {
                out += SettingsIndexEntry("theme:${t.id}", SettingsSection.THEMES, null, t.name, t.about.ifBlank { null }, "theme",
                    null, Kind.ITEM, path(SettingsSection.THEMES, null))
            }
        }
        runCatching {
            for (l in ai.antigem.i18n.LanguageManager.languages) {
                out += SettingsIndexEntry("lang:${l.id}", SettingsSection.LANGUAGE, null, l.name,
                    l.nativeName.takeIf { it.isNotBlank() && it != l.name }, "language ${l.code}", null, Kind.ITEM,
                    path(SettingsSection.LANGUAGE, null))
            }
        }
        runCatching {
            for (p in ai.antigem.ui.components.pet.PetKind.entries) {
                if (p == ai.antigem.ui.components.pet.PetKind.PACK) continue
                out += SettingsIndexEntry("pet:${p.id}", SettingsSection.PET_EDIT, p.id, p.displayName, null, "pet",
                    null, Kind.ITEM, path(SettingsSection.PETS, null))
            }
        }
        for (name in mcpNames.distinct()) {
            out += SettingsIndexEntry("mcp:$name", SettingsSection.MCP, null, name, null, "mcp server", null, Kind.ITEM,
                path(SettingsSection.MCP, null))
        }
        return out
    }
}
