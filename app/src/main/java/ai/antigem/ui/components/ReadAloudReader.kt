// AntiGem's full-screen reader uses the chat typography and controls adapted from
// Mangi-11/Eta 0fbbd4b, ChatMessageItem.kt and SpeechControls.kt, 2026-12-16, GPL-3.0.
package ai.antigem.ui.components

import ai.antigem.data.audio.ChatReadAloud
import ai.antigem.data.audio.ReadAloudState
import ai.antigem.i18n.L
import ai.antigem.theme.ChatType
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.VerticalAlignCenter
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@Composable
internal fun ReadAloudReaderOverlay(state: ReadAloudState, onCollapse: () -> Unit) {
    // A dialog lives in another Android window. Keep the speed menu and its focus in that window.
    val menus = remember { ChatOverlays() }
    Dialog(
        // Back closes the menu first, then collapses the reader into the mini-player.
        onDismissRequest = { menus.menu?.dismiss?.invoke() ?: onCollapse() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        CompositionLocalProvider(
            LocalChatOverlays provides menus, LocalChatLive provides false,
            LocalChatPage provides null, LocalChatScene provides null
        ) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)
                .onSizeChanged { menus.windowSize = it }.onPreviewKeyEvent(menus::onKey)) {
                Box(Modifier.fillMaxSize().safeDrawingPadding().hiddenWhileOffscreen(menus.menu == null),
                    contentAlignment = Alignment.TopCenter) {
                    ReaderPage(state, onCollapse)
                }
                ChatMenuHost(menus, null)
            }
        }
    }
}

@Composable
private fun ReaderPage(state: ReadAloudState, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val segments = state.segments
    val current = state.segmentIndex.coerceIn(0, segments.lastIndex.coerceAtLeast(0))
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (current - 1).coerceAtLeast(0))
    val dragging by list.interactionSource.collectIsDraggedAsState()
    var follow by remember { mutableStateOf(true) }
    var detached by remember { mutableStateOf(false) }
    var scrollingToSentence by remember { mutableStateOf(false) }
    var positioned by remember { mutableStateOf(false) }
    val offscreen by remember(list, current) {
        derivedStateOf {
            val visible = list.layoutInfo.visibleItemsInfo
            when {
                visible.isEmpty() -> 0
                current < visible.first().index -> -1
                current > visible.last().index -> 1
                else -> 0
            }
        }
    }

    suspend fun bringIntoView(index: Int, animate: Boolean) {
        if (index !in segments.indices) return
        val height = snapshotFlow { list.layoutInfo.viewportSize.height }.first { it > 0 }
        scrollingToSentence = true
        try {
            if (animate) list.animateScrollToItem(index, -height / 4)
            else list.scrollToItem(index, -height / 4)
        } finally {
            scrollingToSentence = false
        }
    }

    LaunchedEffect(dragging, list.isScrollInProgress, offscreen) {
        if ((dragging || (list.isScrollInProgress && !scrollingToSentence)) && offscreen != 0) {
            detached = true
        } else if (!list.isScrollInProgress && !dragging && offscreen == 0) {
            detached = false
        }
    }
    LaunchedEffect(current, segments.size, follow, detached, dragging) {
        if (segments.isEmpty() || dragging || detached || !follow) return@LaunchedEffect
        if (!positioned) {
            bringIntoView(current, animate = false)
            positioned = true
        } else {
            val layout = list.layoutInfo
            val item = layout.visibleItemsInfo.firstOrNull { it.index == current }
            val height = layout.viewportSize.height
            if (item == null || item.offset < layout.viewportStartOffset + height * .08f ||
                item.offset + item.size > layout.viewportEndOffset - height * .18f) {
                bringIntoView(current, animate = true)
            }
        }
    }
    fun recenter() {
        // When reattaching, the effect above already owns the scroll.
        val willFollow = follow && detached
        detached = false
        if (!willFollow) scope.launch { bringIntoView(current, animate = true) }
    }
    fun seek(index: Int, play: Boolean) {
        detached = false
        ChatReadAloud.seekTo(context, index, playIfPaused = play)
        if (!follow && !play) scope.launch { bringIntoView(index, animate = true) }
    }

    Column(Modifier.widthIn(max = 680.dp).fillMaxSize()) {
        ReaderHeader(state, onDismiss, follow) { enabled ->
            follow = enabled
            if (enabled) detached = false
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (segments.isEmpty()) {
                CircularProgressIndicator(Modifier.align(Alignment.Center).size(28.dp), strokeWidth = 2.5.dp)
            } else {
                LazyColumn(
                    state = list, modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 72.dp)
                ) {
                    itemsIndexed(segments, key = { index, _ -> index }) { index, segment ->
                        ReaderSentence(
                            text = segment.text, index = index, active = current == index && !state.isFinished,
                            played = index < current || state.isFinished,
                            paragraph = segment.paragraphBreakBefore, online = state.online, onClick = { seek(index, play = true) }
                        )
                    }
                }
                if (offscreen != 0) {
                    FilledTonalButton(
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp),
                        onClick = ::recenter
                    ) {
                        Icon(if (offscreen < 0) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                            null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(L.components.readAloud.backToCurrent, style = ChatType.section)
                    }
                }
            }
        }
        ReaderTransport(state, current) { seek(it, play = false) }
    }
}

@Composable
private fun ReaderHeader(
    state: ReadAloudState, collapse: () -> Unit, follow: Boolean, onFollow: (Boolean) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        val showLabel = maxWidth >= 340.dp && LocalDensity.current.fontScale <= 1.25f
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ChatCircleButton(onClick = collapse, backdrop = null) {
                Icon(Icons.Rounded.KeyboardArrowDown, L.components.readAloud.collapseReader,
                    Modifier.size(26.dp), tint = colors.onSurface)
            }
            Column(Modifier.weight(1f)) {
                Text(state.readingTitle(), style = ChatType.title, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, color = colors.onSurface, modifier = Modifier.semantics { heading() })
                Text(state.positionLabel(), style = ChatType.subtitle, color = colors.onSurfaceVariant)
            }
            val label = L.components.readAloud.autoScroll
            val tint = if (follow) colors.primary else colors.onSurfaceVariant
            Row(
                Modifier.clip(CircleShape)
                    .background(if (follow) colors.primary.copy(alpha = .11f) else colors.surfaceContainer)
                    .toggleable(value = follow, role = Role.Switch, onValueChange = onFollow)
                    .a11yMinTouchTarget(LocalTalkBackOn.current).heightIn(min = 44.dp).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(Icons.Rounded.VerticalAlignCenter, if (showLabel) null else label, Modifier.size(20.dp), tint = tint)
                if (showLabel) Text(label, style = ChatType.section, color = tint, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 120.dp))
            }
        }
    }
}

private val readerText get() = ChatType.answer.body.copy(fontSize = 18.sp, lineHeight = 29.sp)

@Composable
private fun ReaderSentence(
    text: String, index: Int, active: Boolean, played: Boolean, paragraph: Boolean, online: Boolean, onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    // Keep exactly the same line breaks and padding when the highlight moves.
    Box(
        Modifier.fillMaxWidth().padding(top = if (paragraph) 14.dp else 2.dp)
            .clip(RoundedCornerShape(14.dp)).background(if (active) colors.primary.copy(alpha = .08f) else Color.Transparent)
            .semantics { selected = active }.clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        if (active && !online) {
            ActiveSegmentText(text, index)
        } else {
            Text(text, style = readerText, color = when {
                active -> colors.onSurface
                played -> colors.onSurfaceVariant
                else -> colors.onSurface.copy(alpha = .86f)
            })
        }
    }
}

@Composable
private fun ActiveSegmentText(text: String, index: Int) {
    val progress by ChatReadAloud.progress.collectAsState()
    val colors = MaterialTheme.colorScheme
    val start = if (progress.segmentIndex == index) progress.wordStart.coerceIn(0, text.length) else 0
    val end = if (progress.segmentIndex == index) progress.wordEnd.coerceIn(start, text.length) else 0
    val played = colors.onSurfaceVariant
    val word = colors.onPrimary
    val highlight = colors.primary
    val annotated = remember(text, start, end, played, word, highlight) {
        buildAnnotatedString {
            append(text)
            if (start > 0) addStyle(SpanStyle(color = played), 0, start)
            if (end > start) addStyle(SpanStyle(background = highlight, color = word), start, end)
        }
    }
    Text(annotated, style = readerText, color = colors.onSurface)
}

@Composable
private fun ReaderTransport(state: ReadAloudState, current: Int, seek: (Int) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)
        .readerPanel().padding(horizontal = 10.dp, vertical = 10.dp)) {
        val narrow = maxWidth < 280.dp || LocalDensity.current.fontScale > 1.4f
        val skipControls: @Composable () -> Unit = {
            IconButton(onClick = { seek(current - 1) }, enabled = current > 0) {
                Icon(Icons.Rounded.SkipPrevious, if (state.online) L.speech.previousBlock else L.components.readAloud.previousSentence, Modifier.size(26.dp))
            }
            ReadAloudToggle(state, 50.dp)
            IconButton(onClick = { seek(current + 1) }, enabled = current < state.segments.lastIndex) {
                Icon(Icons.Rounded.SkipNext, if (state.online) L.speech.nextBlock else L.components.readAloud.nextSentence, Modifier.size(26.dp))
            }
        }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (narrow) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ReadAloudSpeedChip(state.speed)
                    ReadAloudProgressTrack(state, Modifier.weight(1f))
                    ReadAloudStop(44.dp)
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceEvenly) { skipControls() }
            } else {
                ReadAloudProgressTrack(state, Modifier.padding(horizontal = 10.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    ReadAloudSpeedChip(state.speed)
                    Row(verticalAlignment = Alignment.CenterVertically) { skipControls() }
                    ReadAloudStop(44.dp)
                }
            }
        }
    }
}
