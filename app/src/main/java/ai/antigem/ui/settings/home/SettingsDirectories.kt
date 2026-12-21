package ai.antigem.ui.settings.home

import ai.antigem.domain.model.AgentKind
import ai.antigem.i18n.L
import ai.antigem.ui.components.AgentLogo
import ai.antigem.ui.settings.*
import ai.antigem.ui.settings.SettingsSection.*
import ai.antigem.ui.settings.components.SettingsGroupLabel
import ai.antigem.ui.settings.components.SettingsList
import ai.antigem.ui.settings.navigation.SettingsAvailability
import ai.antigem.ui.settings.navigation.SettingsRoute
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.height
import androidx.compose.ui.graphics.vector.ImageVector

/** Direct links only. Features retain their editors, stores, guards and action handlers. */
@Composable
internal fun SettingsDirectory(
    section: SettingsSection,
    access: SettingsAvailability,
    open: (SettingsRoute) -> Unit,
    preview: @Composable () -> Unit = {}
) {
    val color = ai.antigem.ui.settings.components.settingsCardColor()
    val accents = homeAccents()
    fun link(id: SettingsSection, icon: ImageVector) = SettingsRowItem(
        icon, accents[id.accentIndex], id.title, id = id.name
    ) { open(SettingsRoute.of(id)) }
    val agents = listOf(
        ANTIGRAVITY to AgentKind.AGY, CLAUDE to AgentKind.CLAUDE, OPENCODE to AgentKind.OPENCODE,
        CODEX to AgentKind.CODEX, DSH to AgentKind.DSH, KIRO to AgentKind.KIRO, LOCAL to AgentKind.LOCAL
    ).filter { access.allows(it.first) }
    fun agentLinks() = agents.map { (id, kind) ->
        SettingsRowItem({ AgentLogo(kind, it) }, id.title, id = id.name) { open(SettingsRoute.of(id)) }
    }
    val groups: List<Pair<String?, List<SettingsRowItem>>> = when (section) {
        FLOATING_PILLS -> listOf(
            null to listOf(
                link(PILL_OVERVIEW, Icons.Outlined.TouchApp),
                link(PILL_HANDLE, SettingsHomeIcons.Pills),
                link(PILL_PAGES, SettingsHomeIcons.Order),
                link(PILL_POSITION, Icons.Outlined.Lock)
            )
        )
        HOME_SCREEN -> listOf(
            null to listOf(
                link(HOME_WIDGETS, Icons.Outlined.Widgets),
                link(HOME_LOOK, Icons.Outlined.Palette),
                link(HOME_CHATS, Icons.Outlined.ChatBubbleOutline),
                link(HOME_MENU, Icons.Outlined.MoreVert),
                link(HOME_SCRIPTS, Icons.Outlined.Code),
                link(HOME_TERMINAL, Icons.Outlined.Terminal),
                link(HOME_SECURITY, Icons.Outlined.Key)
            ),
            L.settings.personal.manage to buildList {
                add(link(JARVIS, Icons.Outlined.Mic))
                if (access.allows(AGY_VOICE)) add(link(AGY_VOICE, Icons.Outlined.RecordVoiceOver))
                add(link(NETWORK_INTERCEPTOR, Icons.Outlined.NetworkCheck))
            }
        )
        CHAT_NAVIGATION -> listOf(
            L.settings.personal.messages to listOf(
                link(MESSAGE_DETAILS, SettingsHomeIcons.Info), link(AGENT_STEPS, SettingsHomeIcons.Order),
                link(CHAT_LINKS, SettingsHomeIcons.Link), link(STEM_RENDERING, SettingsHomeIcons.Math),
                link(MESSAGE_QUEUE, SettingsHomeIcons.Clock)
            ),
            L.settings.personal.layout to listOf(
                link(CHAT_HEADER, SettingsHomeIcons.Appearance), link(AGENT_PICKER, SettingsHomeIcons.Agents), link(CHAT_SIDEBAR, SettingsHomeIcons.Sidebar),
                link(CHAT_JUMP, SettingsHomeIcons.Jump), link(FLOATING_PILLS, SettingsHomeIcons.Pills)
            ),
            L.settings.personal.shortcuts to listOf(
                link(TEXT_SIZE, SettingsHomeIcons.TextSize), link(NOTIFICATIONS, SettingsHomeIcons.Alerts),
                link(SLASH_COMMANDS, SettingsHomeIcons.Slash)
            )
        )
        AGENTS -> listOf(
            null to listOf(link(AGENT_SELECTION, Icons.Outlined.Tune)),
            null to agentLinks(),
            L.settings.home.shared to listOf(
                link(GLOBAL_CONTEXT, Icons.Outlined.Subject), link(AGENT_MEMORY, Icons.Outlined.History),
                link(EGM, Icons.Outlined.Groups), link(MESSAGE_QUEUE, SettingsHomeIcons.Clock),
                link(NOTIFICATIONS, SettingsHomeIcons.Alerts)
            )
        )
        CONNECTIONS -> listOf(null to listOf(
            link(SERVERS, Icons.Outlined.Dns), link(CONNECT_PC, Icons.Outlined.Computer),
            link(GITHUB, Icons.Outlined.AccountTree), link(GITLAB, Icons.Outlined.AccountTree)
        ), null to listOf(link(ADB_CONNECT, Icons.Outlined.PhonelinkSetup),
            link(TERMINAL_CONNECTION, Icons.Outlined.Terminal)
        ))
        DEVICE_TOOLS -> listOf(
            L.settings.setup.usePhone to listOf(link(ADB_CONNECT, Icons.Outlined.PhonelinkSetup),
                link(ANDROID_AUTOMATION, Icons.Outlined.TouchApp)),
            L.settings.setup.development to buildList {
                add(link(REA, Icons.Outlined.BugReport))
                if (access.allows(ANDROID_DEV)) add(link(ANDROID_DEV, Icons.Outlined.Android))
                add(link(NETWORK_INTERCEPTOR, Icons.Outlined.NetworkCheck))
            }
        )
        EXTENSIONS -> listOf(null to listOf(
            link(SLASH_COMMANDS, SettingsHomeIcons.Slash),
            link(WEBVIEW_EXTENSIONS, SettingsHomeIcons.Extensions),
            link(AGENT_TOOLS, SettingsHomeIcons.Agents)
        ))
        AGENT_TOOLS -> buildList {
            if (access.allows(MCP)) add(ANTIGRAVITY.title to listOf(
                link(MCP, Icons.Outlined.Hub), link(AGY_MCP_CATALOG, Icons.Outlined.Storefront),
                link(SKILLS_PLUGINS, Icons.Outlined.Psychology),
                link(AGY_PLUGINS, Icons.Outlined.Extension)
            ))
            for (id in listOf(CLAUDE_PAGE, OPENCODE_PAGE, CODEX_PAGE, DSH_PAGE)) {
                if (!access.allows(id)) continue
                val rows = listOf("MCP" to Icons.Outlined.Hub, "SKILLS" to Icons.Outlined.Psychology,
                    "PLUGINS" to Icons.Outlined.Extension).mapNotNull { (page, icon) ->
                    val route = SettingsRoute.fromSearch(id, page) ?: return@mapNotNull null
                    val title = ai.antigem.ui.settings.search.SettingsSearchData.pageTitle(id, page) ?: return@mapNotNull null
                    SettingsRowItem(icon, accents[0], title, id = "${id.name}:$page") { open(route) }
                }
                add(id.parent.title to rows)
            }
            add(null to listOf(link(AGENT_SELECTION, Icons.Outlined.Tune)))
        }
        else -> emptyList()
    }
    SettingsList {
        if (section == CONNECTIONS) item("runtime") { preview(); androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.height(ai.antigem.ui.settings.components.SettingsGap)) }
        groups.forEachIndexed { index, (heading, rows) ->
            if (heading != null && rows.isNotEmpty()) item("label:$index", "heading") { SettingsGroupLabel(heading) }
            navigationGroup(section.name + index, rows, color)
        }
        if (section == CHAT_NAVIGATION || section == FLOATING_PILLS) item("layout") { preview() }
    }
}

@Composable
internal fun DirectoryLinks(vararg destinations: Pair<SettingsSection, ImageVector>, open: (SettingsSection) -> Unit) {
    val accents = homeAccents()
    SettingsRowGroup(destinations.map { (id, icon) ->
        SettingsRowItem(icon, accents[id.accentIndex], id.title, id = id.name) { open(id) }
    })
}

private val SettingsSection.accentIndex: Int get() = when (this) {
    PROJECT_CHECKPOINTS, TERMINAL_CONNECTION, TERMINAL_GESTURES, ANDROID_AUTOMATION, TEXT_SIZE, PILL_PAGES, TEAMS, TEAMS_HISTORY, JARVIS_SETUP, JARVIS_SEND, JARVIS_CONTEXT, MESSAGE_QUEUE, PET_ADD, PET_POWER -> 1
    FILE_PICKER, TERMINAL_SESSIONS, TERMINAL_KEYS, REA, TEAMS_NOTIFICATIONS, JARVIS_WAKE, JARVIS_APPROVALS, JARVIS_FOLLOW_UP, JARVIS_ANNOUNCEMENTS, NOTIFICATIONS, AGENT_STEPS, PILL_POSITION, MY_PETS -> 2
    DATA_PROTECTION, TERMINAL_LINUX, TERMUX_SUPPORT, ANDROID_DEV, CHAT_SIDEBAR, PET_STORE, SLASH_COMMANDS, CHAT_LINKS, GITLAB -> 3
    TERMINAL_TEXT, X11_DESKTOP, NETWORK_INTERCEPTOR, CUSTOM_FONTS, STEM_RENDERING, PILL_OVERVIEW, PET_OUTSIDE, JARVIS_TASKS, JARVIS_VOICE, TEAMS_KNOWLEDGE, JARVIS_SHORTCUTS, JARVIS_PERSONALITY, JARVIS_AVATAR -> 4
    else -> 0
}
