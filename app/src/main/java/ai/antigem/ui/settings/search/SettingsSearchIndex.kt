package ai.antigem.ui.settings.search

import ai.antigem.ui.settings.SettingsSection
import java.text.Normalizer

/**
 * Settings search: what can be found and how a query finds it. Everything is in memory: the rows come from the index
 * the build writes (GeneratedSettingsIndex), the pages from [SettingsSection] and the agents' page enums, a few lists
 * (themes, languages, pets, MCP servers) from the app. The search texts are folded once per language; a keystroke
 * then scans about a thousand short strings, well under a millisecond.
 */
internal class SettingsIndexEntry(
    /** The same in every language (recently opened results are kept by it). */
    val id: String,
    val section: SettingsSection,
    /** A sub-page of [section]: a ClaudeSettingsPage / OpenCodeSettingsPage / CodexSettingsPage / DshSettingsPage name, or a pet id. */
    val page: String?,
    val title: String,
    val hint: String?,
    val keywords: String,
    /** The Jarvis setting key whose value the result shows. */
    val jarvis: String?,
    val kind: Kind,
    /** Where it is, e.g. "Agents › Chat alerts"; the page itself is not in it for [Kind.PAGE]. */
    val path: String,
    val generatedRow: Int? = null,
) {
    enum class Kind { PAGE, SETTING, ITEM }
}

/** One search result: [ranges] are the matched parts of the title (for highlighting). */
internal class SettingsHit(val entry: SettingsIndexEntry, val score: Int, val ranges: List<IntRange>)

internal class SettingsSearchIndex(entries: List<SettingsIndexEntry>) {
    private class Item(val e: SettingsIndexEntry) {
        val title = fold(e.title)
        val titleStarts = wordStarts(title)
        val keywords = fold(e.keywords)
        val keywordStarts = wordStarts(keywords)
        val path = fold(e.path)
        val pathStarts = wordStarts(path)
        val hint = e.hint?.let { fold(it) } ?: ""
        val hintStarts = wordStarts(hint)
        // the words a typo may be in: the title's and the keywords'
        val words: List<String> = (splitWords(title) + splitWords(keywords)).filter { it.length >= 3 }
    }

    private val items = entries.map { Item(it) }
    // Retain row IDs for older recents while showing a single result for a page and its matching title.
    private val sharedTitles = setOf(SettingsSection.JARVIS_AVATAR, SettingsSection.JARVIS_SHORTCUTS, SettingsSection.JARVIS_COMMAND_CENTER,
        SettingsSection.TEAMS_FRESH, SettingsSection.TEAMS_NOTIFICATIONS, SettingsSection.TEAMS_KNOWLEDGE,
        SettingsSection.AGY_ACCOUNTS, SettingsSection.AGY_CLOUD,
        SettingsSection.LOCAL_RUNTIME, SettingsSection.LOCAL_MODELS, SettingsSection.EGM_INSTRUCTIONS,
        SettingsSection.SERVER_ADDRESSES, SettingsSection.SERVER_SSH, SettingsSection.SERVER_CONTROL, SettingsSection.SERVER_FORWARDS, SettingsSection.SERVER_SECURITY, SettingsSection.SERVER_PATHS, SettingsSection.UBUNTU_SESSION, SettingsSection.UBUNTU_STORAGE, SettingsSection.UBUNTU_NETWORK, SettingsSection.UBUNTU_PACKAGES, SettingsSection.UBUNTU_BACKUP, SettingsSection.UBUNTU_MAINTENANCE, SettingsSection.GITHUB_ACCOUNT, SettingsSection.GITHUB_IDENTITY, SettingsSection.GITHUB_REPOS, SettingsSection.GITLAB_ACCOUNT, SettingsSection.GITLAB_IDENTITY, SettingsSection.GITLAB_REPOS, SettingsSection.STEM_BUNDLE, SettingsSection.AGENT_PICKER, SettingsSection.PILL_OVERVIEW, SettingsSection.LANGUAGE_STORE, SettingsSection.HOME_WIDGETS,
        SettingsSection.HOME_LOOK, SettingsSection.HOME_MENU)
    private val pageTitles = entries.filter { it.kind == SettingsIndexEntry.Kind.PAGE && it.page == null }
        .associate { it.section to it.title }
    val size: Int get() = items.size

    fun byId(id: String): SettingsIndexEntry? {
        items.firstOrNull { it.e.id == id }?.let { return it.e }
        if (id.startsWith("JARVIS_ENGINE/jarvis.settings.")) {
            val row = when (id.substringAfter('/')) {
                "jarvis.settings.languageOptionalEGEnUs", "jarvis.settings.languageCodeEGEnUs" -> "common.language"
                "jarvis.settings.voiceNameEGEnUs", "jarvis.settings.voiceDefaultAlloy" -> "common.voice"
                "jarvis.settings.modelDefaultTts1" -> "speech.model"
                else -> null
            }
            if (row != null) return byId("JARVIS_ENGINE/$row")
        }
        if (id == "PILL_OVERVIEW/settings.switcherOverviewSettings.openItWith" ||
            id == "FLOATING_PILLS/settings.switcherOverviewSettings.openItWith")
            return byId("PILL_OVERVIEW/settings.switcherOverviewSettings.pageOverview")
        if (id == "STEM_RENDERING/settings.stemRendering.guideSyntaxAndLiveExamples") return byId("page:STEM_RENDERING")
        if (id == "APPEARANCE/settings.dialog.livePreview" || id == "APPEARANCE/settings.modern.art")
            return byId("page:APPEARANCE")
        if (id.substringBefore('/') in setOf("CHAT_NAVIGATION", "APPEARANCE")) {
            val page = when (id.substringAfter('/')) {
                "settings.dialog.jumpToBottomButton" -> "CHAT_JUMP"
                "settings.modern.title" -> "CHAT_NAVIGATION"
                else -> null
            }
            if (page != null) return items.firstOrNull { it.e.id == "page:$page" }?.e
        }
        if (id.startsWith("AGY_CLOUD/cloud.agyCloudUi.")) return byId("page:AGY_CLOUD")
        if (id == "TERMINAL/settings.extraKeys.extraKeysAndShortcuts") return byId("page:TERMINAL_KEYS")
        if (id == "TERMINAL/settings.dialog.terminalCustomization") return byId("page:TERMINAL_TEXT")
        if (id == "WEBVIEW_EXTENSIONS/settings.webViewExtensions.repositories") return byId("page:PLUGIN_REPOSITORIES")
        if (id == "MCP/settings.dialog.browseMcpCatalogMarketplace1Click") return byId("page:AGY_MCP_CATALOG")
        if (id == "CHAT_HEADER/settings.dialog.chatMenuHeaderItem") return byId("page:CHAT_HEADER")
        if (id == "LANGUAGE/settings.language.appLanguage" || id == "LANGUAGE/settings.personal.installed")
            return byId("page:LANGUAGE")
        if (id == "ABOUT/settings.dialog.softwareUpdates") return byId("UPDATES/settings.dialog.checkForUpdates")
        // Recently opened rows from before the home split.
        val owners = when (id.substringBefore('/')) {
            "JARVIS_LISTEN" -> listOf("JARVIS_SEND", "JARVIS_FOLLOW_UP", "JARVIS_INTERRUPTIONS", "JARVIS_RECOGNITION", "JARVIS_SHORTCUTS")
            "JARVIS_VOICE" -> listOf("JARVIS_ENGINE", "JARVIS_DELIVERY")
            "JARVIS_TASKS" -> listOf("JARVIS_RESULTS", "JARVIS_ANNOUNCEMENTS", "JARVIS_COMMAND_CENTER")
            "JARVIS_SCREEN" -> listOf("JARVIS_CONVERSATION", "JARVIS_OUTSIDE", "JARVIS_AVATAR")
            "JARVIS_CHAT" -> listOf("JARVIS_VISIBILITY", "JARVIS_CONTEXT", "JARVIS_FRESH")
            "TEAMS" -> listOf("TEAMS_HISTORY", "TEAMS_FRESH", "TEAMS_NOTIFICATIONS", "TEAMS_BUDGET", "TEAMS_KNOWLEDGE")
            "JARVIS" -> listOf("JARVIS_VISIBILITY")
            "WEBVIEW_EXTENSIONS" -> listOf("PLUGIN_REPOSITORIES", "PLUGIN_AUTHORS")
            "SKILLS_PLUGINS" -> listOf("AGY_PLUGINS")
            "MCP" -> listOf("AGY_MCP_CATALOG")
            "EGM" -> listOf("EGM_SETUP", "EGM_REVIEW", "EGM_REPORTS", "EGM_INSTRUCTIONS")
            "COMMANDS" -> listOf("AGY_RULES", "AGY_PROJECTS", "AGY_APPROVAL")
            "AGY_CLI" -> listOf("AGY_ACCOUNT", "AGY_ACCOUNTS", "AGY_PRIVACY")
            "AGENT_MEMORY" -> listOf("MEMORY_LIST")
            "LOCAL" -> listOf("LOCAL_DEFAULTS")
            "SERVERS" -> listOf("SERVER_ADDRESSES", "SERVER_SSH", "SERVER_CONTROL", "SERVER_FORWARDS", "SERVER_SECURITY", "SERVER_PATHS", "APP_RESET")
            "UBUNTU_CHROOT" -> listOf("UBUNTU_SESSION", "UBUNTU_STORAGE", "UBUNTU_NETWORK", "UBUNTU_PACKAGES", "UBUNTU_BACKUP", "UBUNTU_MAINTENANCE")
            "GITHUB" -> listOf("GITHUB_ACCOUNT", "GITHUB_IDENTITY", "GITHUB_REPOS")
            "GITLAB" -> listOf("GITLAB_ACCOUNT", "GITLAB_IDENTITY", "GITLAB_REPOS")
            "CHAT_HEADER" -> listOf("AGENT_PICKER")
            "CHAT_NAVIGATION" -> listOf("MESSAGE_DETAILS", "AGENT_STEPS", "CHAT_LINKS", "CHAT_HEADER", "AGENT_PICKER", "CHAT_SIDEBAR", "CHAT_JUMP")
            "FLOATING_PILLS" -> listOf("PILL_HANDLE", "PILL_PAGES", "PILL_OVERVIEW", "PILL_POSITION")
            "LANGUAGE" -> listOf("LANGUAGE_STORE", "LANGUAGE_CREATE")
            "HOME_SCREEN" -> listOf("HOME_WIDGETS", "HOME_LOOK", "HOME_CHATS", "HOME_MENU", "HOME_SCRIPTS", "HOME_TERMINAL", "HOME_SECURITY")
            "STEM_RENDERING" -> listOf("STEM_BUNDLE", "STEM_INSTRUCTIONS")
            "AGENTS" -> listOf("NOTIFICATIONS")
            "TERMINAL" -> listOf("TERMINAL_CONNECTION", "TERMINAL_TEXT", "TERMINAL_SESSIONS", "TERMINAL_KEYBOARD", "TERMINAL_GESTURES", "CUSTOM_FONTS")
            "APPEARANCE" -> listOf("GLASS_MOTION", "CHAT_HEADER", "AGENT_PICKER", "CHAT_SIDEBAR", "CHAT_JUMP", "MESSAGE_DETAILS", "AGENT_STEPS", "CHAT_LINKS", "THEMES", "TEXT_SIZE", "HOME_TERMINAL")
            "PETS" -> listOf("PET_ADD", "PET_BEHAVIOR", "PET_OUTSIDE", "PET_POWER")
            else -> return null
        }
        return owners.firstNotNullOfOrNull { owner ->
            items.firstOrNull { it.e.id == owner + "/" + id.substringAfter('/') }?.e
        }
    }

    /** The best [limit] results for [query]: every word of it must match somewhere. */
    fun search(query: String, limit: Int = 80): List<SettingsHit> {
        val tokens = splitWords(fold(query))
        if (tokens.isEmpty()) return emptyList()
        val hits = ArrayList<SettingsHit>()
        for (it in items) {
            if (it.e.kind == SettingsIndexEntry.Kind.SETTING && it.e.section in sharedTitles &&
                it.e.title == pageTitles[it.e.section]) continue
            var total = 0
            var ranges: MutableList<IntRange>? = null
            var ok = true
            for (t in tokens) {
                val s = score(it, t)
                if (s == 0) { ok = false; break }
                total += s
                titleRange(it, t)?.let { r -> (ranges ?: ArrayList<IntRange>().also { l -> ranges = l }).add(r) }
            }
            if (!ok) continue
            // the page itself before the rows in it; shorter titles first among equals ("Theme" before "Theme mode")
            if (it.e.kind == SettingsIndexEntry.Kind.PAGE) total += 6
            total -= (it.title.length / 12).coerceAtMost(5)
            hits += SettingsHit(it.e, total, ranges.orEmpty())
        }
        hits.sortWith(compareByDescending<SettingsHit> { it.score }.thenBy { it.entry.title.length })
        return if (hits.size > limit) hits.subList(0, limit) else hits
    }

    private fun score(it: Item, t: String): Int = when {
        it.title.startsWith(t) -> 120
        startsAWord(it.title, it.titleStarts, t) -> 100
        it.title.contains(t) -> 60
        startsAWord(it.keywords, it.keywordStarts, t) -> 55
        startsAWord(it.path, it.pathStarts, t) -> 35
        startsAWord(it.hint, it.hintStarts, t) -> 25
        it.keywords.contains(t) || it.path.contains(t) -> 20
        t.length >= 3 && it.hint.contains(t) -> 12
        t.length >= 4 && it.words.any { w -> oneTypo(t, w) } -> 8
        else -> 0
    }

    /** Where [t] shows in the title: at a word's start if it can, else anywhere. */
    private fun titleRange(it: Item, t: String): IntRange? {
        for (s in it.titleStarts) if (it.title.startsWith(t, s)) return s until s + t.length
        val i = it.title.indexOf(t)
        return if (i >= 0) i until i + t.length else null
    }

    companion object {
        /**
         * Lowercase without accents, one char for one char (so a match's place is the same in the shown title).
         * ASCII directly; other letters through Unicode decomposition.
         */
        fun fold(s: String): String {
            val out = CharArray(s.length)
            for (i in s.indices) {
                val c = s[i]
                out[i] = if (c.code < 128) c.lowercaseChar() else foldCache.getOrPut(c) {
                    Normalizer.normalize(c.toString(), Normalizer.Form.NFD).firstOrNull()?.lowercaseChar() ?: c
                }
            }
            return String(out)
        }

        /** Non-ASCII letters folded so far (a translated index has thousands of them, from a few dozen letters). */
        private val foldCache = java.util.concurrent.ConcurrentHashMap<Char, Char>()

        private fun isWordChar(c: Char) = c.isLetterOrDigit()

        fun splitWords(s: String): List<String> {
            val out = ArrayList<String>()
            var start = -1
            for (i in s.indices) {
                if (isWordChar(s[i])) { if (start < 0) start = i }
                else if (start >= 0) { out += s.substring(start, i); start = -1 }
            }
            if (start >= 0) out += s.substring(start)
            return out
        }

        fun wordStarts(s: String): IntArray {
            val out = ArrayList<Int>()
            for (i in s.indices) if (isWordChar(s[i]) && (i == 0 || !isWordChar(s[i - 1]))) out += i
            return out.toIntArray()
        }

        private fun startsAWord(s: String, starts: IntArray, t: String): Boolean {
            for (i in starts) if (s.startsWith(t, i)) return true
            return false
        }

        /** [t] is [w]'s start (or all of [w]) with one letter wrong, missing, extra or two swapped. */
        fun oneTypo(t: String, w: String): Boolean {
            for (len in intArrayOf(t.length, t.length - 1, t.length + 1)) {
                if (len < 3 || len > w.length) continue
                if (within1(t, w, len)) return true
            }
            return false
        }

        private fun within1(a: String, w: String, bLen: Int): Boolean {
            var i = 0
            var j = 0
            var edits = 0
            while (i < a.length && j < bLen) {
                if (a[i] == w[j]) { i++; j++; continue }
                if (++edits > 1) return false
                when {
                    // two letters swapped
                    i + 1 < a.length && j + 1 < bLen && a[i] == w[j + 1] && a[i + 1] == w[j] -> { i += 2; j += 2 }
                    a.length > bLen -> i++
                    a.length < bLen -> j++
                    else -> { i++; j++ }
                }
            }
            return edits + (a.length - i) + (bLen - j) <= 1
        }
    }
}
