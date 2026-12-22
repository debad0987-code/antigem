package ai.antigem.guide

import ai.antigem.build.StrictJson
import java.io.File

/** The APK and Settings search consume the same deduplicated rows. No device or account data. */
object GuideWriter {
    class Row(val section: String, val page: String?, val title: String, val hint: String?, val keywords: String)
    private class Page(val title: String, val hint: String)

    fun write(
        assets: File, version: String, alpha: Boolean, english: File, notes: File,
        sources: Set<File>, rows: List<Row>
    ) {
        fun source(name: String) = sources.single { it.name == "$name.kt" }.readText()
        val strings = (StrictJson.parse(english.readText()) as Map<*, *>)["strings"] as Map<*, *>
        fun label(key: String): String {
            val value = strings[key.removePrefix("L.")] as? String ?: error("AntiGem guide: missing text $key")
            return value.replace(Regex("""\s+"""), " ").trim()
        }

        // The public title and description lambdas are plain L references, except for
        // empty hints and the channel-specific Updates hint. Never execute app code.
        fun pages(text: String, type: String): Map<String, Page> {
            val entries = text.substringAfter("enum class $type(").substringBefore("val title:")
                .replace(Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL), "")
            val declaration = Regex("""(?m)^\s*([A-Z][A-Z0-9_]*)\s*\(""")
            val entry = Regex("""(?m)^\s*([A-Z][A-Z0-9_]*)\s*\(\s*\{\s*(L\.[\w.]+)\s*}\s*,\s*\{([^}]*)}\s*\)""")
            val result = entry.findAll(entries).associate { match ->
                val (id, title, hint) = match.destructured
                val key = if (id == "UPDATES") {
                    if (alpha) hint.substringAfter(") ").substringBefore(" else ") else hint.substringAfter(" else ")
                } else hint
                id to Page(label(title), if (key.trim() == "\"\"") "" else label(key.trim()))
            }
            val missing = declaration.findAll(entries).map { it.groupValues[1] }.toSet() - result.keys
            check(result.isNotEmpty() && missing.isEmpty()) { "AntiGem guide: unsupported $type entries $missing" }
            return result
        }

        val sections = source("SettingsSection")
        val main = pages(sections, "SettingsSection").toMutableMap()
        // The Settings home link uses the plural label, unlike the page title.
        main["LANGUAGE"] = Page(label("settings.home.language"), main.getValue("LANGUAGE").hint)
        val agents = listOf("Claude", "OpenCode", "Codex", "Dsh", "Kiro").associate { agent ->
            "${agent.uppercase()}_PAGE" to pages(source("${agent}SettingsScreen"), "${agent}SettingsPage")
        }
        val parents = mutableMapOf<String, String>()
        val jarvis = sections.substringAfter("val jarvisPage:").substringBefore("else ->")
        Regex("""(JARVIS_\w+)\s*->""").findAll(jarvis).forEach { parents[it.groupValues[1]] = "JARVIS" }
        // Use the same canonical breadcrumbs as Settings search. Handle grouped, wrapped branches.
        val branches = sections.substringAfter("internal fun parentFor(").substringAfter("when (this) {")
            .substringBefore("else ->").replace(Regex("""//[^\n]*"""), "").replace(Regex(""",\s*"""), ",")
        for (line in branches.lines().map { it.trim() }.filter { it.isNotEmpty() }) {
            val target = line.substringAfter("->").trim().substringAfter(" else ")
            check("->" in line && target in main) { "AntiGem guide: unsupported Settings parent $line" }
            for (id in line.substringBefore("->").trim().split(',')) parents[id.trim()] = target
        }
        fun path(section: String, page: String? = null): String {
            val names = mutableListOf(page ?: main.getValue(section).title)
            val seen = mutableSetOf<String>()
            var id = section
            while (id != "MAIN") {
                check(seen.add(id)) { "AntiGem guide: cyclic Settings path at $id" }
                id = parents[id] ?: "MAIN"
                names.add(main.getValue(id).title)
            }
            return names.asReversed().joinToString(" → ")
        }

        val entries = linkedMapOf<Pair<String, String?>, Pair<String, String>>()
        for ((id, section) in main) {
            val subpages = agents[id]
            if (subpages != null) {
                for ((key, sub) in subpages) entries[id to key] = path(id, sub.title) to sub.hint
            } else if (id !in setOf("TERMUX_ONLY", "UTILITIES")) {
                entries[id to null] = path(id) to section.hint
            }
        }
        val grouped = rows.filterNot { alpha && it.title in setOf(
            "L.settings.updateSettings.getBetaUpdates2", "L.settings.developer.alwaysBeta"
        ) }.groupBy { it.section to it.page }
        for ((id, page) in grouped.keys) {
            if ((id to page) !in entries) {
                check(page == null) { "AntiGem guide: unknown Settings subpage $id/$page" }
                entries[id to null] = path(id) to main.getValue(id).hint
            }
        }
        val settings = buildString {
            appendLine("# AntiGem $version · Settings")
            appendLine("English labels follow Settings search. Some controls depend on the device, provider, enabled agents or connection.")
            appendLine("Choose a language or pet before opening its editor. With Ubuntu chroot active, X11 Desktop is directly under Linux integrations.")
            for ((key, info) in entries.entries.sortedBy { it.value.first }) {
                appendLine()
                appendLine("## ${info.first}")
                if (info.second.isNotEmpty()) appendLine(info.second)
                for (row in grouped[key].orEmpty().sortedBy { it.title }) {
                    append("- ").append(label(row.title))
                    row.hint?.let { append(" — ").append(label(it)) }
                    if (row.keywords.isNotBlank()) append(" (search terms: ").append(row.keywords).append(')')
                    appendLine()
                }
            }
        }
        val commands = source("CustomSlashCommands").substringAfter("val DEFAULTS =").substringBefore("val commands =")
        val app = buildString {
            appendLine(notes.readText().trim())
            appendLine()
            appendLine("## Default slash commands")
            appendLine("Users can edit or delete these presets. Some require an MCP server for the active agent.")
            Regex("""name\s*=\s*"([\w-]+)",\s*description\s*=\s*"([^"]+)"\s*,""").findAll(commands).forEach {
                appendLine("- /${it.groupValues[1]} — ${it.groupValues[2]}")
            }
        }
        val skill = """
            ---
            name: antigem
            description: Answer questions about AntiGem for Android, find settings, explain chat controls and guide users through common workflows.
            ---

            # AntiGem $version

            Answer in the user's language. Start with the shortest useful action. If there is no question, offer a short tour and ask what they want to do.

            - For a setting, search [Settings](references/settings.md) for the option or a related term. Read the nearest preceding heading for its full path. Search terms are aliases. Quote the actual label and suggest Settings search when a page is hard to find.
            - For workflows, shortcuts and missing options, read [Using AntiGem](references/app.md). Prefer the active agent's own controls. Distinguish the agent, its provider and its selected model.
            - These files describe the build. They cannot tell you the user's current values or credentials. Check prerequisites before diagnosing a missing feature. If evidence is missing, say what is uncertain instead of inventing a control.
            - Explain how to make a change unless the user asks you to perform it and you have appropriate tools. Never ask for secrets or claim to have changed settings from reading this guide.
        """.trimIndent() + "\n"
        val root = assets.resolve("skills/antigem")
        root.resolve("references").mkdirs()
        root.resolve("references/settings.md").writeText(settings)
        root.resolve("references/app.md").writeText(app)
        root.resolve("SKILL.md").writeText(skill)
    }
}
