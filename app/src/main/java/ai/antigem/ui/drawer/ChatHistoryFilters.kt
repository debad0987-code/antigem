package ai.antigem.ui.drawer

import ai.antigem.domain.model.AgentKind
import ai.antigem.i18n.L
import ai.antigem.theme.ModernUi
import ai.antigem.ui.components.*
import ai.antigem.ui.jarvis.JarvisBotIcon
import ai.antigem.ui.teams.TeamsEmblemIcon
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderCopy
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ExpandList
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter

/** Only the selected names live in the heading. Logo color applies inside the agent menu. */
@Composable
internal fun ChatHistoryFilters(
    agents: List<AgentKind>,
    jarvisEnabled: Boolean,
    teamsEnabled: Boolean,
    teamsHasUnread: Boolean,
    folders: HistoryFolders,
    filter: HistoryFilter,
    onFilter: (HistoryFilter) -> Unit,
    grouped: Boolean,
    archived: Boolean,
    onToggleGrouping: () -> Unit,
    onToggleArchive: () -> Unit
) {
    val source = filter.source
    val title = when (source) {
        HistorySource.All -> L.drawer.chatHistoryDrawer.allChats
        HistorySource.Jarvis -> L.common.jarvis
        HistorySource.Teams -> L.common.teams
        is HistorySource.Agent -> source.kind.label()
    }
    val mono = ModernUi.monochromeFilters
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    val primary = MaterialTheme.colorScheme.primary
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        FilterTitle(
            title, Modifier.weight(1f), primary = true,
            unread = teamsHasUnread && source != HistorySource.Teams
        ) { pick ->
            fun select(value: HistorySource) = pick { onFilter(filter.copy(source = value)) }
            FilterOption(L.drawer.chatHistoryDrawer.allChats, source == HistorySource.All, { select(HistorySource.All) }) {
                Icon(Icons.Outlined.Forum, null, Modifier.size(20.dp), tint = if (source == HistorySource.All) primary else ink)
            }
            agents.forEach { kind ->
                val option = HistorySource.Agent(kind)
                FilterOption(kind.label(), source == option, { select(option) }) {
                    AgentLogo(kind, Modifier.size(20.dp), monochrome = mono)
                }
            }
            if (jarvisEnabled) {
                FilterOption(L.common.jarvis, source == HistorySource.Jarvis, { select(HistorySource.Jarvis) }) {
                    JarvisBotIcon(20.dp, if (mono) ink else ai.antigem.ui.jarvis.Cyan, jarvisTint(mono))
                }
            }
            if (teamsEnabled) {
                FilterOption(L.common.teams, source == HistorySource.Teams, { select(HistorySource.Teams) }) {
                    TeamsEmblemIcon(20.dp, if (mono) ink else ai.antigem.ui.teams.TeamsAccent)
                }
            }
            ChatMenuDivider()
            ChatMenuRow(
                if (grouped) L.drawer.chatHistoryDrawer.disableWorkspaceGrouping else L.drawer.chatHistoryDrawer.groupByWorkspace,
                Icons.Outlined.FolderOpen, active = grouped
            ) { pick(onToggleGrouping) }
            ChatMenuRow(
                if (archived) L.drawer.chatHistoryDrawer.showChats else L.drawer.chatHistoryDrawer.showArchivedChats,
                Icons.Outlined.Archive, active = archived
            ) { pick(onToggleArchive) }
        }
        if (folders.labels.isNotEmpty() || filter.folder != null) {
            val label = when (val key = filter.folder) {
                null -> L.common.allProjects
                NO_FOLDER -> L.drawer.chatHistoryDrawer.general
                else -> folders.labels[key] ?: key
            }
            FilterTitle(label, Modifier.weight(1f), primary = false) { pick ->
                fun select(key: String?) = pick { onFilter(filter.copy(folder = key)) }
                FilterOption(L.common.allProjects, filter.folder == null, { select(null) }) {
                    Icon(Icons.Outlined.FolderCopy, null, Modifier.size(20.dp), tint = if (filter.folder == null) primary else ink)
                }
                if (folders.hasGeneral || teamsEnabled) {
                    FilterOption(L.drawer.chatHistoryDrawer.general, filter.folder == NO_FOLDER, { select(NO_FOLDER) }) {
                        Icon(Icons.Outlined.Public, null, Modifier.size(20.dp), tint = if (filter.folder == NO_FOLDER) primary else ink)
                    }
                }
                folders.menu.forEach { (key, name) ->
                    FilterOption(name, filter.folder == key, { select(key) }) {
                        Icon(Icons.Outlined.Folder, null, Modifier.size(20.dp), tint = if (filter.folder == key) primary else ink)
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterTitle(
    title: String,
    modifier: Modifier,
    primary: Boolean,
    unread: Boolean = false,
    choices: @Composable (pick: (() -> Unit) -> Unit) -> Unit
) {
    val anchor = rememberChatAnchor()
    var open by remember(anchor) { mutableStateOf(false) }
    val feedback = LocalHapticFeedback.current
    val color = if (primary) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier.chatAnchor(anchor).clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button) {
                feedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                open = true
            }.heightIn(min = 48.dp).padding(horizontal = 8.dp).semantics { heading() },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (primary) Arrangement.Start else Arrangement.End
    ) {
        Text(
            title, Modifier.weight(1f, fill = false), fontSize = if (primary) 16.sp else 14.sp,
            fontWeight = FontWeight.Medium, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis
        )
        Icon(rememberSymbolPainter(MiuixIcons.Symbol.ExpandList), null, Modifier.padding(start = 4.dp).size(16.dp), tint = color)
        if (unread) Spacer(Modifier.size(6.dp).background(ai.antigem.ui.teams.TeamsAccent, CircleShape))
    }
    ChatDropdownMenu(
        anchor = anchor, expanded = open, kind = ChatMenuKind.History,
        horizontalAlignment = if (primary) Alignment.Start else Alignment.End,
        onDismissRequest = { open = false }
    ) {
        choices { action ->
            if (open) {
                open = false
                feedback.performHapticFeedback(HapticFeedbackType.Confirm)
                action()
            }
        }
    }
}

@Composable
private fun FilterOption(label: String, active: Boolean, onClick: () -> Unit, icon: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val entry = LocalMenuEntry.current
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(active) { if (active) requester.bringIntoView() }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 6.dp).bringIntoViewRequester(requester)
            .clip(RoundedCornerShape(14.dp))
            .background(if (active) colors.primary.copy(alpha = .10f) else Color.Transparent)
            .semantics { selected = active }
            .clickable(role = Role.Button) {
                if (entry == null || (entry.shown && !entry.accepted)) {
                    entry?.accepted = true
                    onClick()
                }
            }
            .heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        icon()
        Text(
            label, Modifier.weight(1f), fontSize = 14.sp, lineHeight = 19.sp,
            fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
            color = if (active) colors.primary else colors.onSurface,
            maxLines = 1, overflow = TextOverflow.Ellipsis
        )
        if (active) Icon(Icons.Default.Check, null, Modifier.size(19.dp), tint = colors.primary)
    }
}


// Custom Jarvis pictures ignore the robot tint.
@Composable
internal fun jarvisTint(monochrome: Boolean): Modifier {
    if (!monochrome) return Modifier
    val grey = remember { ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }) }
    return Modifier.graphicsLayer { colorFilter = grey }
}
