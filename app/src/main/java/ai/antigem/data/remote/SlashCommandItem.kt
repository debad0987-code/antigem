package ai.antigem.data.remote

data class SlashCommandItem(
    val name: String,
    val command: String,
    val description: String,
    val type: String = "skill", // "skill" or "command"
    val pluginName: String? = null,
    val path: String = "",
    /** What the command expects after its name (Claude's `argumentHint`); blank = it runs as is. */
    val argumentHint: String = "",
    /** Show above the sections when browsing the bare slash menu. */
    val pinned: Boolean = false
)
