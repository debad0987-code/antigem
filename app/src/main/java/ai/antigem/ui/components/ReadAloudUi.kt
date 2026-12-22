// Adapted from Mangi-11/Eta 0fbbd4b, SpeechControls.kt and ChatMessageItem.kt,
// 2026-12-16, GPL-3.0. AntiGem also supports selection playback, speed and seeking.
package ai.antigem.ui.components

import ai.antigem.data.audio.ChatReadAloud
import ai.antigem.data.audio.ReadAloudState
import ai.antigem.i18n.L
import ai.antigem.theme.ChatType
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.squircle.squircleSurface

@Composable
internal fun ReadAloudSpeedChip(speed: Float, compact: Boolean = false) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val anchor = rememberChatAnchor()
    var expanded by remember(anchor) { mutableStateOf(false) }
    val label = ChatReadAloud.formatSpeed(speed)
    val description = "${L.components.readAloud.playbackSpeed}, $label"
    val feedback = LocalHapticFeedback.current
    val visual: @Composable () -> Unit = {
        Text(label, fontSize = if (compact) 12.sp else 13.sp, lineHeight = 18.sp,
            fontWeight = FontWeight.Medium, color = colors.primary, maxLines = 1)
    }
    Box {
        Box(
            Modifier.chatAnchor(anchor, if (compact) 14.dp else 18.dp)
                .clip(CircleShape).background(colors.primary.copy(alpha = if (expanded) .16f else .09f))
                .clickable(role = Role.Button) {
                    feedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                    expanded = true
                }
                .a11yMinTouchTarget(LocalTalkBackOn.current)
                .heightIn(min = if (compact) 28.dp else 36.dp)
                .padding(horizontal = if (compact) 8.dp else 11.dp)
                .semantics { contentDescription = description },
            contentAlignment = Alignment.Center
        ) {
            Box(Modifier.chatAnchorContent(anchor).clearAndSetSemantics {}) { visual() }
        }
        ChatDropdownMenu(
            anchor = anchor, expanded = expanded, onDismissRequest = { expanded = false },
            maxWidth = 148.dp, maxHeight = 368.dp, horizontalAlignment = Alignment.CenterHorizontally,
            visual = visual
        ) {
            ChatReadAloud.SPEEDS.forEach { preset ->
                ChatMenuRow(ChatReadAloud.formatSpeed(preset), active = preset == speed) {
                    expanded = false
                    if (preset != speed) {
                        ChatReadAloud.setSpeed(context, preset)
                        feedback.performHapticFeedback(HapticFeedbackType.Confirm)
                    }
                }
            }
        }
    }
}

@Composable
internal fun ReadAloudToggle(state: ReadAloudState, diameter: Dp) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val label = when {
        state.isLoading -> L.common.stop
        state.isPlaying -> L.common.pause
        state.isFinished -> L.speech.playAgain
        else -> L.components.readAloud.resume
    }
    Box(
        Modifier.a11yMinTouchTarget(LocalTalkBackOn.current).size(diameter)
            .clip(CircleShape).background(colors.primary)
            .clickable(role = Role.Button) {
                when {
                    state.isLoading -> ChatReadAloud.stop()
                    state.isPlaying -> ChatReadAloud.pause()
                    else -> ChatReadAloud.resume(context)
                }
            }.semantics { contentDescription = label },
        contentAlignment = Alignment.Center
    ) {
        if (state.isLoading) {
            CircularProgressIndicator(Modifier.size(diameter * .48f), color = colors.onPrimary, strokeWidth = 2.dp)
        } else {
            Icon(if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                null, Modifier.size(diameter * .60f), tint = colors.onPrimary)
        }
    }
}

@Composable
internal fun ReadAloudStop(size: Dp) {
    IconButton(onClick = ChatReadAloud::stop,
        modifier = Modifier.a11yMinTouchTarget(LocalTalkBackOn.current).size(size)) {
        Icon(ChatActionIcons.Stop, L.common.stop, Modifier.size(if (size < 36.dp) 16.dp else 20.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun MessageReadAloudControls(messageId: String, content: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val playback = ChatReadAloud.state.collectAsState()
    // An advancing sentence should not recompose every other reply's controls.
    val active by remember(messageId, playback) {
        derivedStateOf { playback.value.takeIf { it.isActive && it.targetId == messageId } }
    }
    val state = active
    if (state == null) {
        IconButton(
            onClick = { ChatReadAloud.playMessage(context, messageId, content) },
            modifier = modifier.a11yMinTouchTarget(LocalTalkBackOn.current).size(28.dp)
        ) {
            Icon(Icons.Rounded.PlayArrow, L.components.readAloud.readAloud,
                Modifier.size(18.dp), tint = colors.onSurfaceVariant)
        }
    } else {
        Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            ReadAloudToggle(state, 28.dp)
            ReadAloudStop(28.dp)
            ReadAloudSpeedChip(state.speed, compact = true)
        }
    }
}

internal fun ReadAloudState.readingTitle(): String =
    if (isSelection) L.components.readAloud.readingSelection else L.components.readAloud.readingReply

internal fun ReadAloudState.positionLabel(): String {
    val count = segments.size
    if (count == 0) return L.common.loading
    val position = "${segmentIndex.coerceIn(0, count - 1) + 1} / $count"
    return when {
        isFinished -> "${L.speech.finished} · $position"
        isPaused -> "${L.common.paused} · $position"
        else -> position
    }
}

/** Device progress uses sentence and word offsets. Online progress uses the audio position within a block. */
internal fun readingProgress(index: Int, count: Int, end: Int, length: Int): Float {
    if (count <= 0) return 0f
    val part = if (length > 0) end.coerceIn(0, length).toFloat() / length else 0f
    return (index.coerceIn(0, count - 1) + part) / count
}

@Composable
internal fun ReadAloudProgressTrack(state: ReadAloudState, modifier: Modifier = Modifier) {
    val word = ChatReadAloud.progress.collectAsState()
    val colors = MaterialTheme.colorScheme
    val index = state.segmentIndex
    val length = state.segments.getOrNull(index)?.text?.length ?: 0
    Spacer(modifier.fillMaxWidth().height(3.dp).drawBehind {
        val position = word.value
        val audio = position.audioFraction
        val fraction = if (position.segmentIndex == index && audio != null) {
            (index + audio) / state.segments.size.coerceAtLeast(1)
        } else readingProgress(index, state.segments.size,
            if (position.segmentIndex == index) position.wordEnd else 0, length)
        val corner = CornerRadius(size.height / 2)
        drawRoundRect(colors.onSurface.copy(alpha = .09f), cornerRadius = corner)
        val width = size.width * fraction
        if (width > 0f) {
            val start = if (layoutDirection == LayoutDirection.Rtl) size.width - width else 0f
            drawRoundRect(colors.primary, Offset(start, 0f), Size(width, size.height), corner)
        }
    })
}

@Composable
internal fun Modifier.readerPanel(): Modifier {
    val colors = MaterialTheme.colorScheme
    return squircleSurface(color = colors.surfaceContainer, cornerRadius = 22.dp)
        .squircleBorder(width = .5.dp, color = colors.onSurface.copy(alpha = .12f), cornerRadius = 22.dp)
}

/** Both selected text and full replies keep their controls when the source scrolls out of view. */
@Composable
fun ChatReadAloudBar(visible: Boolean = true, modifier: Modifier = Modifier) {
    val state by ChatReadAloud.state.collectAsState()
    if (!state.isActive) return
    var showReader by remember(state.targetId) { mutableStateOf(false) }
    if (showReader) {
        key(state.targetId) { ReadAloudReaderOverlay(state) { showReader = false } }
    }
    if (!visible) return
    BoxWithConstraints(
        modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)
            .readerPanel().padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        val controls: @Composable () -> Unit = {
            ReadAloudSpeedChip(state.speed)
            ReadAloudToggle(state, 38.dp)
            ReadAloudStop(38.dp)
        }
        if (maxWidth < 268.dp || LocalTalkBackOn.current || LocalDensity.current.fontScale > 1.35f) {
            Column {
                ReaderPreview(state, Modifier.fillMaxWidth()) { showReader = true }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically) { controls() }
            }
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ReaderPreview(state, Modifier.weight(1f)) { showReader = true }
                controls()
            }
        }
    }
}

@Composable
private fun ReaderPreview(state: ReadAloudState, modifier: Modifier, open: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier.clip(RoundedCornerShape(14.dp)).clickable(role = Role.Button,
            onClickLabel = L.components.readAloud.openReader, onClick = open)
            .heightIn(min = 48.dp).padding(start = 8.dp, end = 3.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(ChatActionIcons.Volume, state.readingTitle(), Modifier.size(14.dp), tint = colors.primary)
                Text(state.positionLabel(), style = ChatType.subtitle, color = colors.primary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(state.preview.ifBlank { state.readingTitle() }, fontSize = 13.sp, lineHeight = 18.sp,
                color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            ReadAloudProgressTrack(state)
        }
        Icon(Icons.Rounded.KeyboardArrowUp, L.components.readAloud.openReader,
            Modifier.size(18.dp), tint = colors.onSurfaceVariant)
    }
}
