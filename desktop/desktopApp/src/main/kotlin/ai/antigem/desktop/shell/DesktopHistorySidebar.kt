// Sidebar layout, solid card styling and bottom search dock adapted from Mangi-11/Eta 0fbbd4b,
// ConversationPaneChrome.kt and ConversationPanePanel.kt, GPL-3.0.
package ai.antigem.desktop.shell

import ai.antigem.data.agent.HiddenChats
import ai.antigem.data.remote.HostFileUri
import ai.antigem.desktop.render.DesktopConversationExporter
import ai.antigem.desktop.session.DesktopCodexController
import ai.antigem.desktop.session.DesktopCodexSnapshot
import ai.antigem.domain.model.AgentKind
import ai.antigem.domain.model.ChatMessage
import ai.antigem.domain.model.Conversation
import ai.antigem.i18n.L
import ai.antigem.theme.AppColors
import ai.antigem.theme.ChatType
import ai.antigem.ui.components.AgentLogo
import ai.antigem.ui.components.ChatDropdownMenu
import ai.antigem.ui.components.ChatMenuDivider
import ai.antigem.ui.components.ChatMenuKind
import ai.antigem.ui.components.ChatMenuRow
import ai.antigem.ui.components.LocalMenuEntry
import ai.antigem.ui.components.chatAnchor
import ai.antigem.ui.components.label
import ai.antigem.ui.components.rememberChatAnchor
import ai.antigem.ui.drawer.DateSection
import ai.antigem.ui.drawer.HistoryFilter
import ai.antigem.ui.drawer.HistoryFolders
import ai.antigem.ui.drawer.HistoryListEffects
import ai.antigem.ui.drawer.HistoryListState
import ai.antigem.ui.drawer.HistoryOptions
import ai.antigem.ui.drawer.HistoryRef
import ai.antigem.ui.drawer.HistoryRow
import ai.antigem.ui.drawer.HistorySearchScope
import ai.antigem.ui.drawer.HistorySource
import ai.antigem.ui.drawer.NO_FOLDER
import ai.antigem.ui.drawer.PINNED_GROUP
import ai.antigem.ui.drawer.RestoreRowFocus
import ai.antigem.ui.drawer.filterHistorySearchCandidates
import ai.antigem.ui.drawer.findFirstMessageMatch
import ai.antigem.ui.drawer.formatRelativeTime
import ai.antigem.ui.drawer.matchesHistorySearch
import ai.antigem.ui.drawer.rememberHistorySnapshot
import ai.antigem.ui.foundation.LocalUiSelectionHost
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallSplit
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.AddComment
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderCopy
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.awt.Component
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import javax.swing.JFileChooser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ExpandList
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter

@Composable
internal fun desktopHistoryCardColor(): Color {
    val colors = MaterialTheme.colorScheme
    return if (colors.surface.luminance() < 0.5f) colors.surfaceContainer else colors.background
}

@Composable
internal fun DesktopHistorySidebar(
    nav: DesktopNavigationController,
    workspaceState: WorkspaceState,
    codexSnapshot: DesktopCodexSnapshot,
    codex: DesktopCodexController,
    parent: Component?,
    isOpen: Boolean,
    onConversationSelected: (String) -> Unit,
    onNewChat: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenConnections: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val selectionHost = LocalUiSelectionHost.current
    val scope = rememberCoroutineScope()

    val history = nav.historyList
    val state = nav.searchList ?: history
    val searching = nav.searchList != null
    val query = state.query
    val grouped = state.groupedOverride ?: nav.groupByWorkspace
    val archived = state.archiveOverride ?: nav.showArchived

    val pinnedIds by nav.pinnedStore.ids.collectAsState()
    val hiddenIds by HiddenChats.hiddenFromList.collectAsState()

    // Merge remote threads with unsent local drafts so local drafts appear cleanly in the unified list.
    val allConversations = remember(codexSnapshot.conversations, codexSnapshot.savedDrafts) {
        val remoteIds = codexSnapshot.conversations.mapTo(HashSet()) { it.id }
        val localDrafts = codexSnapshot.savedDrafts
            .mapNotNull { it.local }
            .filter { it.id !in remoteIds }
        if (localDrafts.isEmpty()) codexSnapshot.conversations else localDrafts + codexSnapshot.conversations
    }

    val filter = state.filter
    val options = HistoryOptions(
        filter = filter,
        query = query,
        grouped = grouped,
        archived = archived,
        parents = state.parents,
        groups = state.groups,
        teamsEnabled = false,
        accountScope = codexSnapshot.ownerScopeKey,
    )
    val snapshot = rememberHistorySnapshot(
        state = state,
        conversations = allConversations,
        jarvis = emptyList(),
        teams = emptyList(),
        pinned = pinnedIds,
        options = options,
        isOpen = isOpen,
        hiddenIds = hiddenIds,
    )

    val folders = snapshot.catalog.folders
    val rows = snapshot.rows.items
    val count = snapshot.count
    val currentId = codexSnapshot.currentConversation?.id?.takeIf { it.isNotBlank() }
    val ancestors = remember(snapshot.navigation, currentId) {
        if (currentId != null) snapshot.navigation.ancestors(currentId) else emptyList()
    }
    val ready = state.snapshot != null && snapshot.input.options == options
    HistoryListEffects(isOpen, searching, state, snapshot, ready, currentId, ancestors)

    var showAdvancedSearch by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<Conversation?>(null) }
    var deleteTarget by remember { mutableStateOf<Conversation?>(null) }
    var statusNotice by remember { mutableStateOf<String?>(null) }

    fun rememberRemoval(key: String) {
        state.removed = key to snapshot.rows.index(key)
    }

    fun jumpToCurrent() {
        val needsArchive = currentId != null && currentId in snapshot.catalog.archivedIds
        if (archived != needsArchive) nav.setShowArchivedPref(needsArchive)
        if (snapshot.rows.index(currentId) < 0 && !snapshot.navigation.hasHidden(currentId)) {
            history.filter = HistoryFilter(HistorySource.All)
        }
        history.jump++
    }

    fun exportConversationToClipboard(conv: Conversation) {
        scope.launch {
            val messages = withContext(Dispatchers.IO) { codex.loadHistoryMessages(conv) }
            val md = DesktopConversationExporter.exportMarkdown(conv.title, conv.id, messages)
            statusNotice = if (selectionHost.copyText(conv.title, md)) L.common.copied else L.desktopNav.exportFailed
        }
    }

    fun exportConversationToFile(conv: Conversation) {
        scope.launch {
            val messages = withContext(Dispatchers.IO) { codex.loadHistoryMessages(conv) }
            val md = DesktopConversationExporter.exportMarkdown(conv.title, conv.id, messages)
            val safeName = conv.title.ifBlank { "conversation" }
                .replace(Regex("[^A-Za-z0-9._ -]"), "_")
                .take(64)
                .trim()
                .ifBlank { "conversation" } + ".md"
            val target = withContext(Dispatchers.IO) { pickMarkdownSaveFile(parent, safeName) }
            if (target != null) {
                val ok = withContext(Dispatchers.IO) {
                    runCatching { target.writeText(md, Charsets.UTF_8); true }.getOrDefault(false)
                }
                statusNotice = if (ok) L.desktopNav.exportedFile else L.desktopNav.exportFailed
            }
        }
    }

    Column(
        modifier
            .fillMaxHeight()
            .background(colors.surfaceVariant)
            .testTag("desktop-history-sidebar")
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.Escape && searching) {
                    nav.closeSearch()
                    true
                } else false
            }
    ) {
        // Header (56 dp, Eta Phase 6 solid sidebar header)
        Row(
            Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                L.settings.shell.antigem,
                Modifier.weight(1f).semantics { heading() },
                color = colors.onSurface,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (codexSnapshot.sessionReady) {
                IconButton(
                    onClick = { codex.refreshThreads() },
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        Icons.Outlined.Refresh,
                        contentDescription = L.desktopCodex.refresh,
                        modifier = Modifier.size(18.dp),
                        tint = colors.onSurfaceVariant,
                    )
                }
                IconButton(
                    onClick = {
                        nav.closeSearch()
                        onNewChat()
                    },
                    modifier = Modifier.size(36.dp).testTag("sidebar-new-chat"),
                ) {
                    Icon(
                        Icons.Outlined.AddComment,
                        contentDescription = L.desktopCodex.newChat,
                        modifier = Modifier.size(20.dp),
                        tint = colors.onSurface,
                    )
                }
            }
        }

        statusNotice?.let { notice ->
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    notice,
                    style = ChatType.subtitle,
                    color = colors.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { statusNotice = null }, modifier = Modifier.size(24.dp)) {
                    Icon(Icons.Default.Close, L.common.close, Modifier.size(14.dp), tint = colors.onSurfaceVariant)
                }
            }
        }

        // Scrollable history list
        LazyColumn(
            state = state.list,
            modifier = Modifier.weight(1f).fillMaxWidth().testTag("desktop-history-list"),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            items(rows, key = { it.key }, contentType = { it.javaClass }) { row ->
                when (row) {
                    HistoryRow.Controls -> Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        // Connections shortcut card (no Mini Apps on desktop)
                        Column(
                            Modifier.fillMaxWidth()
                                .squircleSurface(color = desktopHistoryCardColor(), cornerRadius = 16.dp)
                        ) {
                            Row(
                                Modifier.fillMaxWidth()
                                    .clickable(role = Role.Button, onClick = onOpenConnections)
                                    .heightIn(min = 44.dp)
                                    .padding(horizontal = 12.dp)
                                    .testTag("sidebar-connections-shortcut"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(Icons.Outlined.Hub, null, Modifier.size(20.dp), tint = colors.onSurface)
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        L.desktopNav.connections,
                                        style = ChatType.history,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        when {
                                            workspaceState.attached && workspaceState.peer != null -> L.desktopAttach.peer
                                            workspaceState.attached -> L.desktopAttach.local
                                            workspaceState.loading -> L.desktopAttach.loading
                                            else -> L.desktopAttach.offline
                                        },
                                        style = ChatType.subtitle,
                                        color = colors.onSurfaceVariant,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }

                        if (codexSnapshot.sessionReady) {
                            DesktopHistoryFiltersBar(
                                agents = remember(snapshot.catalog.agents) {
                                    val base = snapshot.catalog.agents.ifEmpty { setOf(AgentKind.CODEX) }
                                    AgentKind.entries.filter { it in base }
                                },
                                folders = folders,
                                filter = filter,
                                grouped = grouped,
                                archived = archived,
                                onFilter = state::changeFilter,
                                onToggleGrouping = {
                                    if (searching) state.groupedOverride = !grouped
                                    else nav.setGroupByWorkspacePref(!grouped)
                                },
                                onToggleArchive = {
                                    if (searching) state.archiveOverride = !archived
                                    else nav.setShowArchivedPref(!archived)
                                },
                            )
                            if (archived) {
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        L.drawer.chatHistoryDrawer.archivedChatsToplevelchatscount(count),
                                        style = ChatType.subtitle,
                                        color = colors.onSurfaceVariant,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(onClick = {
                                        if (searching) state.archiveOverride = false
                                        else nav.setShowArchivedPref(false)
                                    }) {
                                        Text(L.drawer.chatHistoryDrawer.backToChats, style = ChatType.subtitle)
                                    }
                                }
                            }
                        }
                    }

                    is HistoryRow.Date -> DesktopHistorySectionHeader(
                        title = row.section.desktopLabel(),
                        first = row === rows.getOrNull(1),
                    )

                    HistoryRow.Teams -> DesktopHistorySectionHeader(
                        title = L.common.teams,
                        first = row === rows.getOrNull(1),
                    )

                    HistoryRow.SideChats -> DesktopHistorySectionHeader(
                        title = L.teams.drawer.sideChats,
                        first = row === rows.getOrNull(1),
                    )

                    is HistoryRow.Workspace -> DesktopHistorySectionHeader(
                        title = when (row.folder) {
                            PINNED_GROUP -> L.drawer.chatHistoryDrawer.pinned
                            NO_FOLDER -> L.drawer.chatHistoryDrawer.general
                            else -> folders.labels[row.folder] ?: row.folder
                        },
                        first = row === rows.getOrNull(1),
                        group = row,
                        onToggle = { state.toggleGroup(row.folder) },
                    )

                    is HistoryRow.More -> Text(
                        if (row.group.expanded) L.drawer.chatHistoryDrawer.showLess
                        else L.drawer.chatHistoryDrawer.showValueMore(row.remaining),
                        modifier = Modifier.fillMaxWidth()
                            .clickable(role = Role.Button) { state.toggleGroup(row.group.folder) }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        fontSize = 12.5.sp,
                        color = colors.primary,
                    )

                    is HistoryRow.Team -> Unit // Teams desktop store arrives in Phase 33

                    is HistoryRow.Session -> {
                        val conv = row.chat
                        val selectedRow = currentId == conv.id
                        val isDraft = codexSnapshot.savedDrafts.any { it.id == conv.id && it.local != null }
                        val topLevel = conv.parentConversationId == null || conv.parentConversationId == conv.id
                        DesktopHistorySessionRow(
                            row = row,
                            state = state,
                            isSelected = selectedRow,
                            isPinned = conv.id in pinnedIds,
                            isDraft = isDraft,
                            project = folders.path(conv),
                            showProject = !grouped && filter.folder == null,
                            running = conv.isRunning || (selectedRow && codexSnapshot.isStreaming),
                            waiting = selectedRow && (codexSnapshot.pendingApprovals.isNotEmpty() || codexSnapshot.question != null),
                            onSelect = {
                                nav.closeSearch()
                                onConversationSelected(conv.id)
                            },
                            onTogglePin = if (topLevel) ({ nav.pinnedStore.setPinned(conv.id, conv.id !in pinnedIds) }) else null,
                            onRename = { renameTarget = conv },
                            onFork = if (!isDraft && !conv.readOnly) ({
                                nav.closeSearch()
                                codex.forkConversation(conv.id)
                            }) else null,
                            onToggleArchive = if (!isDraft && !conv.readOnly) ({
                                codex.setArchived(conv.id, !conv.archived)
                            }) else null,
                            onExportClipboard = { exportConversationToClipboard(conv) },
                            onExportFile = { exportConversationToFile(conv) },
                            onCopyId = {
                                if (selectionHost.copyText("Conversation ID", conv.id)) {
                                    statusNotice = L.drawer.chatHistoryDrawer.conversationIdCopied
                                }
                            },
                            onRequestDelete = { deleteTarget = conv },
                        )
                    }
                }
            }

            if (!codexSnapshot.sessionReady) {
                item(key = "desktop_unattached_hint") {
                    Text(
                        L.desktopNav.attachToBrowse,
                        style = ChatType.subtitle,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 20.dp),
                    )
                }
            } else if (count == 0 && ready) {
                item(key = "desktop_empty_history") {
                    Text(
                        when {
                            query.isNotBlank() -> L.drawer.chatHistoryDrawer.noChatsMatchQueryTryDifferent(query)
                            filter.folder != null || filter.source != HistorySource.All -> L.drawer.chatHistoryDrawer.noChatsInThisCategory
                            archived -> L.drawer.chatHistoryDrawer.noArchivedChatsArchiveAChat
                            else -> L.drawer.chatHistoryDrawer.noRecentChats
                        },
                        style = ChatType.subtitle,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 24.dp),
                    )
                }
            }
        }

        // Bottom solid search & actions dock (Eta Phase 6 geometry: 44 dp bar, 10 dp padding, 8 dp gap)
        DesktopHistoryDock(
            query = query,
            searching = searching,
            resultCount = count,
            canJump = currentId != null,
            onStartSearch = nav::startSearch,
            onQueryChange = { next ->
                nav.startSearch()
                nav.searchList?.changeQuery(next)
            },
            onCloseSearch = nav::closeSearch,
            onAdvancedSearch = {
                nav.startSearch()
                showAdvancedSearch = true
            },
            onJump = if (currentId != null) ::jumpToCurrent else null,
            onOpenSettings = onOpenSettings,
        )
    }

    renameTarget?.let { target ->
        DesktopRenameChatDialog(
            conversation = target,
            onDismiss = { renameTarget = null },
            onSave = { newTitle ->
                codex.renameConversation(target.id, newTitle)
                renameTarget = null
            },
        )
    }

    deleteTarget?.let { target ->
        DesktopDeleteChatDialog(
            conversation = target,
            onDismiss = { deleteTarget = null },
            onConfirm = {
                val id = target.id
                deleteTarget = null
                rememberRemoval(id)
                nav.pinnedStore.setPinned(id, false)
                codex.deleteConversation(id)
            },
        )
    }

    if (showAdvancedSearch) {
        DesktopHistorySearchDialog(
            conversations = snapshot.candidates,
            currentConversationId = currentId,
            query = query,
            onQuery = state::changeQuery,
            folders = folders,
            loadMessages = codex::loadHistoryMessages,
            onSelectConversation = { id ->
                showAdvancedSearch = false
                nav.closeSearch()
                onConversationSelected(id)
            },
            onDismiss = { showAdvancedSearch = false },
        )
    }
}

@Composable
private fun DesktopHistoryFiltersBar(
    agents: List<AgentKind>,
    folders: HistoryFolders,
    filter: HistoryFilter,
    grouped: Boolean,
    archived: Boolean,
    onFilter: (HistoryFilter) -> Unit,
    onToggleGrouping: () -> Unit,
    onToggleArchive: () -> Unit,
) {
    val source = filter.source
    val sourceTitle = when (source) {
        HistorySource.All -> L.drawer.chatHistoryDrawer.allChats
        HistorySource.Jarvis -> L.common.jarvis
        HistorySource.Teams -> L.common.teams
        is HistorySource.Agent -> source.kind.label()
    }
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    val primary = MaterialTheme.colorScheme.primary
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        DesktopFilterTrigger(sourceTitle, Modifier.weight(1f), primary = true) { pick ->
            DesktopFilterOption(L.drawer.chatHistoryDrawer.allChats, source == HistorySource.All, {
                pick { onFilter(filter.copy(source = HistorySource.All)) }
            }) {
                Icon(Icons.Outlined.Forum, null, Modifier.size(18.dp), tint = if (source == HistorySource.All) primary else ink)
            }
            agents.forEach { kind ->
                val option = HistorySource.Agent(kind)
                DesktopFilterOption(kind.label(), source == option, {
                    pick { onFilter(filter.copy(source = option)) }
                }) {
                    AgentLogo(kind, Modifier.size(18.dp))
                }
            }
            ChatMenuDivider()
            ChatMenuRow(
                if (grouped) L.drawer.chatHistoryDrawer.disableWorkspaceGrouping
                else L.drawer.chatHistoryDrawer.groupByWorkspace,
                Icons.Outlined.FolderOpen,
                active = grouped,
            ) { pick(onToggleGrouping) }
            ChatMenuRow(
                if (archived) L.drawer.chatHistoryDrawer.showChats
                else L.drawer.chatHistoryDrawer.showArchivedChats,
                Icons.Outlined.Archive,
                active = archived,
            ) { pick(onToggleArchive) }
        }
        if (folders.labels.isNotEmpty() || filter.folder != null) {
            val folderLabel = when (val key = filter.folder) {
                null -> L.common.allProjects
                NO_FOLDER -> L.drawer.chatHistoryDrawer.general
                else -> folders.labels[key] ?: key
            }
            DesktopFilterTrigger(folderLabel, Modifier.weight(1f), primary = false) { pick ->
                DesktopFilterOption(L.common.allProjects, filter.folder == null, {
                    pick { onFilter(filter.copy(folder = null)) }
                }) {
                    Icon(Icons.Outlined.FolderCopy, null, Modifier.size(18.dp), tint = if (filter.folder == null) primary else ink)
                }
                if (folders.hasGeneral) {
                    DesktopFilterOption(L.drawer.chatHistoryDrawer.general, filter.folder == NO_FOLDER, {
                        pick { onFilter(filter.copy(folder = NO_FOLDER)) }
                    }) {
                        Icon(Icons.Outlined.Public, null, Modifier.size(18.dp), tint = if (filter.folder == NO_FOLDER) primary else ink)
                    }
                }
                folders.menu.forEach { (key, name) ->
                    DesktopFilterOption(name, filter.folder == key, {
                        pick { onFilter(filter.copy(folder = key)) }
                    }) {
                        Icon(Icons.Outlined.Folder, null, Modifier.size(18.dp), tint = if (filter.folder == key) primary else ink)
                    }
                }
            }
        }
    }
}

@Composable
private fun DesktopFilterOption(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val entry = LocalMenuEntry.current
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(active) { if (active) requester.bringIntoView() }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp)
            .bringIntoViewRequester(requester)
            .clip(RoundedCornerShape(12.dp))
            .background(if (active) colors.primary.copy(alpha = 0.10f) else Color.Transparent)
            .semantics { selected = active }
            .clickable(role = Role.Button) {
                if (entry == null || (entry.shown && !entry.accepted)) {
                    entry?.accepted = true
                    onClick()
                }
            }
            .heightIn(min = 42.dp)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon()
        Text(
            label,
            Modifier.weight(1f),
            fontSize = 14.sp,
            lineHeight = 19.sp,
            fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
            color = if (active) colors.primary else colors.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (active) Icon(Icons.Default.Check, null, Modifier.size(18.dp), tint = colors.primary)
    }
}

@Composable
private fun DesktopFilterTrigger(
    title: String,
    modifier: Modifier,
    primary: Boolean,
    choices: @Composable (pick: (() -> Unit) -> Unit) -> Unit,
) {
    val anchor = rememberChatAnchor()
    var open by remember(anchor) { mutableStateOf(false) }
    val color = if (primary) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier
            .chatAnchor(anchor)
            .clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button) { open = true }
            .heightIn(min = 40.dp)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (primary) Arrangement.Start else Arrangement.End,
    ) {
        Text(
            title,
            Modifier.weight(1f, fill = false),
            fontSize = if (primary) 14.sp else 13.sp,
            fontWeight = FontWeight.Medium,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Icon(
            rememberSymbolPainter(MiuixIcons.Symbol.ExpandList),
            null,
            Modifier.padding(start = 4.dp).size(14.dp),
            tint = color,
        )
    }
    ChatDropdownMenu(
        anchor = anchor,
        expanded = open,
        kind = ChatMenuKind.History,
        horizontalAlignment = if (primary) Alignment.Start else Alignment.End,
        onDismissRequest = { open = false },
    ) {
        choices { action ->
            open = false
            action()
        }
    }
}

@Composable
private fun DesktopHistorySectionHeader(
    title: String,
    first: Boolean,
    group: HistoryRow.Workspace? = null,
    onToggle: () -> Unit = {},
) {
    val expandable = group?.expandable == true
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth()
            .semantics { heading() }
            .then(if (expandable) Modifier.clickable(role = Role.Button, onClick = onToggle) else Modifier)
            .padding(start = 10.dp, end = 10.dp, top = if (first) 14.dp else 18.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (group != null && group.folder != PINNED_GROUP && group.folder != NO_FOLDER) {
            Icon(Icons.Default.Folder, null, Modifier.size(14.dp), tint = colors.onSurfaceVariant)
        }
        Text(
            title,
            Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = ChatType.section,
            color = colors.onSurfaceVariant,
        )
        if (group != null) {
            Text(group.count.toString(), style = ChatType.subtitle, color = colors.onSurfaceVariant)
        }
        if (expandable) {
            Icon(
                if (group.expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                null,
                Modifier.size(16.dp),
                tint = colors.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun DesktopHistorySessionRow(
    row: HistoryRow.Session,
    state: HistoryListState,
    isSelected: Boolean,
    isPinned: Boolean,
    isDraft: Boolean,
    project: String?,
    showProject: Boolean,
    running: Boolean,
    waiting: Boolean,
    onSelect: () -> Unit,
    onTogglePin: (() -> Unit)?,
    onRename: () -> Unit,
    onFork: (() -> Unit)?,
    onToggleArchive: (() -> Unit)?,
    onExportClipboard: () -> Unit,
    onExportFile: () -> Unit,
    onCopyId: () -> Unit,
    onRequestDelete: () -> Unit,
) {
    val conv = row.chat
    val nested = row.depth > 0
    val colors = MaterialTheme.colorScheme
    val menuAnchor = rememberChatAnchor(conv.id)
    var menuOpen by remember(conv.id) { mutableStateOf(false) }

    RestoreRowFocus(state, row.key, menuAnchor.focus)

    val rowBg = when {
        menuOpen -> colors.primary.copy(alpha = 0.16f)
        !isSelected -> Color.Transparent
        colors.surface.luminance() < 0.5f -> Color.White.copy(alpha = 0.09f)
        else -> desktopHistoryCardColor()
    }
    val title = if (nested) conv.subagentRole?.takeIf { it.isNotBlank() } ?: conv.title else conv.title
    val subtitleParts = buildList {
        if (isDraft) add(L.desktopCodex.drafts)
        if (showProject && !nested && !project.isNullOrBlank()) {
            HostFileUri.name(project).takeIf { it.isNotBlank() }?.let { add(it) }
        }
        formatRelativeTime(conv.updatedAt).takeIf { it.isNotBlank() }?.let { add(it) }
    }
    val subtitle = subtitleParts.joinToString(" · ").takeIf { it.isNotBlank() }
    val dotColor = when {
        waiting -> AppColors.warning
        running -> colors.primary
        else -> null
    }

    Box(Modifier.fillMaxWidth().padding(start = (row.depth.coerceAtMost(4) * 14).dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 46.dp)
                .chatAnchor(menuAnchor, 14.dp, active = menuOpen)
                .squircleSurface(color = rowBg, cornerRadius = 14.dp)
                .semantics { selected = isSelected }
                .clickable(role = Role.Button, onClick = onSelect)
                .padding(start = 12.dp, end = 6.dp)
                .testTag("history-row-${conv.id}"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (nested) {
                Icon(
                    Icons.AutoMirrored.Filled.CallSplit,
                    L.drawer.chatHistoryDrawer.subagent,
                    Modifier.size(14.dp),
                    tint = colors.onSurfaceVariant,
                )
                Spacer(Modifier.width(6.dp))
            }
            Column(Modifier.weight(1f).padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    title.ifBlank { L.desktopCodex.newChat },
                    style = ChatType.history,
                    fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = colors.onSurface,
                )
                if (subtitle != null) {
                    Text(
                        subtitle,
                        style = ChatType.subtitle,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (row.children > 0) {
                Row(
                    Modifier.clip(CircleShape)
                        .clickable(role = Role.Button) { state.toggleParent(conv.id) }
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(row.children.toString(), style = ChatType.subtitle, color = colors.onSurfaceVariant)
                    Icon(
                        if (row.expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                        if (row.expanded) L.drawer.chatHistoryDrawer.collapseSubagents
                        else L.drawer.chatHistoryDrawer.expandSubagents,
                        Modifier.size(15.dp),
                        tint = colors.onSurfaceVariant,
                    )
                }
            }
            if (isPinned) {
                Icon(
                    Icons.Outlined.PushPin,
                    L.drawer.chatHistoryDrawer.pinned,
                    Modifier.padding(horizontal = 3.dp).size(13.dp),
                    tint = colors.onSurfaceVariant,
                )
            }
            if (dotColor != null) {
                Spacer(Modifier.padding(horizontal = 4.dp).size(6.dp).background(dotColor, CircleShape))
            }
            IconButton(
                onClick = { menuOpen = true },
                modifier = Modifier.size(30.dp).testTag("history-row-menu-${conv.id}"),
            ) {
                Icon(
                    Icons.Default.MoreHoriz,
                    contentDescription = L.common.options,
                    modifier = Modifier.size(16.dp),
                    tint = colors.onSurfaceVariant,
                )
            }
        }

        ChatDropdownMenu(
            anchor = menuAnchor,
            expanded = menuOpen,
            kind = ChatMenuKind.History,
            horizontalAlignment = Alignment.End,
            onDismissRequest = { menuOpen = false },
        ) {
            if (onTogglePin != null) {
                ChatMenuRow(
                    if (isPinned) L.drawer.chatHistoryDrawer.unpin else L.drawer.chatHistoryDrawer.pinToTop,
                    Icons.Outlined.PushPin,
                ) {
                    menuOpen = false
                    onTogglePin()
                }
            }
            ChatMenuRow(L.common.rename, Icons.Outlined.Edit) {
                menuOpen = false
                onRename()
            }
            if (onToggleArchive != null) {
                ChatMenuRow(
                    if (conv.archived) L.drawer.chatHistoryDrawer.unarchive else L.drawer.chatHistoryDrawer.archive,
                    if (conv.archived) Icons.Outlined.Unarchive else Icons.Outlined.Archive,
                ) {
                    menuOpen = false
                    onToggleArchive()
                }
            }
            ChatMenuDivider()
            if (onFork != null) {
                ChatMenuRow(L.drawer.chatHistoryDrawer.forkConversation, Icons.AutoMirrored.Filled.CallSplit) {
                    menuOpen = false
                    onFork()
                }
            }
            ChatMenuRow(L.desktopRender.exportMarkdown, Icons.Outlined.Description) {
                menuOpen = false
                onExportClipboard()
            }
            ChatMenuRow(L.desktopNav.exportToFile, Icons.Outlined.Save) {
                menuOpen = false
                onExportFile()
            }
            ChatMenuRow(L.drawer.chatHistoryDrawer.copyConversationId, Icons.Outlined.ContentCopy) {
                menuOpen = false
                onCopyId()
            }
            ChatMenuDivider()
            ChatMenuRow(L.drawer.chatHistoryDrawer.deleteConversation2, Icons.Default.Delete, danger = true) {
                menuOpen = false
                onRequestDelete()
            }
        }
    }
}

@Composable
private fun DesktopHistoryDock(
    query: String,
    searching: Boolean,
    resultCount: Int,
    canJump: Boolean,
    onStartSearch: () -> Unit,
    onQueryChange: (String) -> Unit,
    onCloseSearch: () -> Unit,
    onAdvancedSearch: () -> Unit,
    onJump: (() -> Unit)?,
    onOpenSettings: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val searchFocus = remember { FocusRequester() }
    LaunchedEffect(searching) {
        if (searching) {
            try { searchFocus.requestFocus() } catch (_: Exception) { }
        }
    }
    val capsule = Modifier
        .clip(CircleShape)
        .background(desktopHistoryCardColor())
        .border(0.5.dp, colors.outline.copy(alpha = 0.28f), CircleShape)

    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp).height(44.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .then(capsule)
                .then(
                    if (searching) Modifier
                    else Modifier.clickable(role = Role.Button, onClick = onStartSearch)
                        .testTag("sidebar-search-activate")
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (searching) {
                IconButton(
                    onClick = onAdvancedSearch,
                    modifier = Modifier.size(40.dp).testTag("sidebar-advanced-search"),
                ) {
                    Icon(
                        Icons.Default.Tune,
                        contentDescription = L.drawer.chatHistoryDrawer.advancedSearch,
                        modifier = Modifier.size(18.dp),
                        tint = colors.primary,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = TextStyle(color = colors.onSurface, fontSize = 14.sp),
                    cursorBrush = SolidColor(colors.primary),
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(searchFocus)
                        .testTag("sidebar-search-input")
                        .semantics { contentDescription = L.drawer.chatHistoryDrawer.searchChats },
                    decorationBox = { inner ->
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                            if (query.isEmpty()) {
                                Text(
                                    L.drawer.chatHistoryDrawer.searchChats,
                                    fontSize = 14.sp,
                                    color = colors.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            inner()
                        }
                    },
                )
                if (query.isNotBlank()) {
                    Text(
                        resultCount.toString(),
                        style = ChatType.subtitle,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
                if (query.isNotEmpty()) {
                    IconButton(onClick = { onQueryChange("") }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.Close, L.common.clear, Modifier.size(16.dp), tint = colors.onSurfaceVariant)
                    }
                }
            } else {
                Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Search, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant)
                }
                Text(
                    L.common.search,
                    fontSize = 14.sp,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        if (searching) {
            DesktopDockCircleButton(
                icon = Icons.Default.Close,
                label = L.common.close,
                tag = "sidebar-search-close",
                onClick = onCloseSearch,
            )
        } else {
            if (canJump && onJump != null) {
                DesktopDockCircleButton(
                    icon = Icons.Outlined.ChatBubbleOutline,
                    label = L.components.chatTelemetry.currentChat,
                    tag = "sidebar-jump-current",
                    onClick = onJump,
                )
            }
            DesktopDockCircleButton(
                icon = Icons.Outlined.Settings,
                label = L.common.settings,
                tag = "sidebar-open-settings",
                onClick = onOpenSettings,
            )
        }
    }
}

@Composable
private fun DesktopDockCircleButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tag: String,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(desktopHistoryCardColor())
            .border(0.5.dp, colors.outline.copy(alpha = 0.28f), CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = label, modifier = Modifier.size(19.dp), tint = colors.onSurface)
    }
}

@Composable
internal fun DesktopRenameChatDialog(
    conversation: Conversation,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var title by remember(conversation.id) { mutableStateOf(conversation.title) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(L.drawer.chatHistoryDrawer.renameChat, fontWeight = FontWeight.SemiBold) },
        text = {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("rename-chat-input"),
            )
        },
        confirmButton = {
            Button(
                onClick = { onSave(title.trim()) },
                enabled = title.isNotBlank(),
            ) { Text(L.common.save) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(L.common.cancel) }
        },
    )
}

@Composable
internal fun DesktopDeleteChatDialog(
    conversation: Conversation,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(L.drawer.chatHistoryDrawer.deleteConversation, fontWeight = FontWeight.SemiBold) },
        text = {
            Text(
                L.drawer.chatHistoryDrawer.areYouSureYouWantTo(
                    conversation.title.ifBlank { L.drawer.chatHistoryDrawer.thisConversation }
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(containerColor = colors.error, contentColor = colors.onError),
            ) { Text(L.common.delete) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(L.common.cancel) }
        },
    )
}

private class DesktopMessageScan(val chats: List<Conversation>) {
    val snippets = mutableStateMapOf<String, String>()
    var read by mutableIntStateOf(0)
    var unavailable by mutableIntStateOf(0)
    var stopped by mutableStateOf(false)
    val running get() = !stopped && read < chats.size
}

@Composable
internal fun DesktopHistorySearchDialog(
    conversations: List<Conversation>,
    currentConversationId: String?,
    query: String,
    onQuery: (String) -> Unit,
    folders: HistoryFolders,
    loadMessages: (suspend (Conversation) -> List<ChatMessage>)?,
    onSelectConversation: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var days by remember { mutableIntStateOf(0) }
    var project by remember { mutableStateOf<String?>(null) }
    val period = days
    val folder = project
    val scope by produceState<HistorySearchScope?>(null, HistoryRef(conversations), period, folder, folders) {
        value = withContext(Dispatchers.Default) {
            filterHistorySearchCandidates(conversations, folders, period, folder)
        }
    }
    val workspaces = scope?.workspaces.orEmpty()
    val currentScope = scope?.takeIf { it.days == period && it.folder == folder }
    val candidates = currentScope?.candidates.orEmpty()
    val term = query.trim()
    var scan by remember(term, days, project) { mutableStateOf<DesktopMessageScan?>(null) }
    val job = scan
    LaunchedEffect(job, job?.stopped) {
        if (job == null || !job.running || loadMessages == null) return@LaunchedEffect
        for (chat in job.chats) {
            ensureActive()
            try {
                val hit = withContext(Dispatchers.IO) { findFirstMessageMatch(loadMessages(chat), term) }
                if (hit != null) job.snippets[chat.id] = hit
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                job.unavailable++
            }
            job.read++
        }
    }
    val hits = job?.snippets?.toMap().orEmpty()
    var matches by remember(term, period, folder) {
        mutableStateOf<List<Conversation>?>(null, referentialEqualityPolicy())
    }
    LaunchedEffect(currentScope, term, period, folder, job, hits.size) {
        if (currentScope == null) return@LaunchedEffect
        matches = withContext(Dispatchers.Default) {
            candidates.filter { chat -> matchesHistorySearch(chat, term, hits.keys) }
        }
    }
    val results = matches.orEmpty()
    val colors = MaterialTheme.colorScheme
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            Modifier.widthIn(max = 580.dp).fillMaxWidth(0.92f).fillMaxHeight(0.84f).testTag("desktop-search-dialog"),
            shape = RoundedCornerShape(20.dp),
            color = colors.surface,
        ) {
            Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = onQuery,
                        singleLine = true,
                        label = { Text(L.drawer.chatHistoryDrawer.searchConversations, maxLines = 1) },
                        placeholder = { Text(L.drawer.chatHistoryDrawer.searchByTitleTopicOrModel, maxLines = 1) },
                        modifier = Modifier.weight(1f).testTag("advanced-search-input"),
                        shape = RoundedCornerShape(14.dp),
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.testTag("advanced-search-close")) {
                        Icon(Icons.Default.Close, L.common.close)
                    }
                }
                LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                for (duration in listOf(0, 1, 7, 30)) {
                                    val label = when (duration) {
                                        1 -> L.drawer.chatHistoryDrawer.today
                                        7 -> L.drawer.chatHistoryDrawer.past7d
                                        30 -> L.drawer.chatHistoryDrawer.past30d
                                        else -> L.drawer.chatHistoryDrawer.all
                                    }
                                    FilterChip(
                                        selected = days == duration,
                                        onClick = { days = duration },
                                        label = { Text(label) },
                                    )
                                }
                            }
                            if (workspaces.isNotEmpty()) {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    item {
                                        FilterChip(
                                            selected = project == null,
                                            onClick = { project = null },
                                            label = { Text(L.common.allProjects) },
                                        )
                                    }
                                    items(workspaces, key = { it }) { path ->
                                        FilterChip(
                                            selected = project == path,
                                            onClick = { project = path },
                                            label = { Text(folders.labels[path] ?: path) },
                                        )
                                    }
                                }
                            }
                            if (loadMessages != null) {
                                TextButton(
                                    enabled = term.isNotEmpty() && candidates.isNotEmpty(),
                                    onClick = {
                                        if (job?.running == true) job.stopped = true
                                        else scan = DesktopMessageScan(candidates)
                                    },
                                    modifier = Modifier.testTag("advanced-search-messages-btn"),
                                ) {
                                    Text(
                                        if (job?.running == true) "${L.common.stop}  ${job.read}/${job.chats.size}"
                                        else L.drawer.chatHistoryDrawer.searchMessages
                                    )
                                }
                                if (job?.running == true) LinearProgressIndicator(Modifier.fillMaxWidth())
                                if (job != null && job.unavailable > 0) {
                                    Text(
                                        L.drawer.chatHistoryDrawer.unavailableChats(job.unavailable),
                                        style = ChatType.subtitle,
                                        color = colors.error,
                                    )
                                }
                            }
                            if (matches != null) {
                                Text(
                                    L.drawer.chatHistoryDrawer.chatsFound(results.size),
                                    style = ChatType.section,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                            if (matches != null && results.isEmpty() && job?.running != true) {
                                Text(
                                    if (term.isBlank()) L.drawer.chatHistoryDrawer.noChatsInThisCategory
                                    else L.drawer.chatHistoryDrawer.noChatsMatchQueryTryDifferent(term),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    items(results, key = { it.id }) { chat ->
                        val preview = job?.snippets?.get(chat.id) ?: chat.summary
                        Surface(
                            onClick = { onSelectConversation(chat.id) },
                            shape = RoundedCornerShape(12.dp),
                            color = if (currentConversationId == chat.id) colors.secondaryContainer else colors.surfaceContainer,
                        ) {
                            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    AgentLogo(chat.agent, Modifier.size(16.dp))
                                    Text(
                                        chat.title.ifBlank { L.desktopCodex.newChat },
                                        style = ChatType.history,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                if (!preview.isNullOrBlank()) {
                                    Text(
                                        preview,
                                        style = ChatType.subtitle,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        color = colors.onSurfaceVariant,
                                    )
                                }
                                val details = listOfNotNull(
                                    folders.labels[folders.key(chat)],
                                    chat.modelId.substringAfterLast('/').takeIf { it.isNotBlank() },
                                    formatRelativeTime(chat.updatedAt).takeIf { it.isNotBlank() },
                                )
                                if (details.isNotEmpty()) {
                                    Text(
                                        details.joinToString(" · "),
                                        style = ChatType.subtitle,
                                        color = colors.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun DateSection.desktopLabel(): String = when (this) {
    DateSection.PINNED -> L.drawer.chatHistoryDrawer.pinned
    DateSection.TODAY -> L.drawer.chatHistoryDrawer.today
    DateSection.YESTERDAY -> L.drawer.chatHistoryDrawer.yesterday
    DateSection.WEEK -> L.drawer.chatHistoryDrawer.previous7Days
    DateSection.MONTH -> L.drawer.chatHistoryDrawer.previous30Days
    DateSection.OLDER -> L.drawer.chatHistoryDrawer.older
}

private fun pickMarkdownSaveFile(parent: Component?, defaultName: String): File? {
    return runCatching {
        val frame = parent as? Frame
        if (frame != null) {
            val dialog = FileDialog(frame, L.desktopNav.exportToFile, FileDialog.SAVE)
            dialog.file = defaultName
            dialog.isVisible = true
            val dir = dialog.directory
            val file = dialog.file
            if (dir != null && file != null) File(dir, file) else null
        } else {
            val chooser = JFileChooser()
            chooser.selectedFile = File(defaultName)
            if (chooser.showSaveDialog(parent) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
        }
    }.getOrNull()
}
