// Placement follows Eta's AgentChatBody.kt (Mangi-11/Eta 0fbbd4b, GPL-3.0).
// AntiGem keeps the count and its panel static and independent of the message list.
package ai.antigem.ui.chat

import ai.antigem.data.agent.CommandState
import ai.antigem.data.agent.RunningCommand
import ai.antigem.data.agent.RunningCommandKillScope
import ai.antigem.data.preferences.JumpButtonConfig
import ai.antigem.data.preferences.JumpButtonPosition
import ai.antigem.i18n.L
import ai.antigem.theme.ChatType
import ai.antigem.ui.components.ChatDropdownMenu
import ai.antigem.ui.components.ChatMenuDivider
import ai.antigem.ui.components.ChatMenuKind
import ai.antigem.ui.components.ChatSurface
import ai.antigem.ui.components.chatAnchor
import ai.antigem.ui.components.chatGlass
import ai.antigem.ui.components.formatDuration
import ai.antigem.ui.components.rememberChatAnchor
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun RunningCommandButton(viewModel: ChatViewModel, chat: String, config: JumpButtonConfig) {
    val commands by viewModel.runningCommands.collectAsState()
    // During a switch the previous chat can still have a value for one frame.
    val rows = remember(commands, chat) {
        commands.filter { it.conversationId == chat && it.state != CommandState.UNCONFIRMED }
    }
    if (rows.isEmpty()) return

    val anchor = rememberChatAnchor(chat)
    var open by remember(chat) { mutableStateOf(false) }
    // A confirmed stop may still be on the wire when the panel is dismissed.
    val scope = rememberCoroutineScope()
    var pending by remember(chat) { mutableStateOf<RunningCommand?>(null) }
    var failed by remember(chat) { mutableStateOf<RunningCommand?>(null) }
    val right = config.position != JumpButtonPosition.RIGHT
    val side = if (right) JumpButtonPosition.RIGHT else JumpButtonPosition.LEFT
    val label = L.chat.commands.running(rows.size)
    Box(
        Modifier.widthIn(max = 820.dp)
            .jumpPlacement(config.copy(position = side, sideOffsetDp = 10))
            .size(48.dp)
            .chatAnchor(anchor, 24.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() }, indication = null,
                role = Role.Button, onClick = { open = !open }
            )
            .semantics {
                contentDescription = label
                liveRegion = LiveRegionMode.Polite
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier.size(40.dp).shadow(2.dp, CircleShape)
                .chatGlass(CircleShape, ChatSurface.FLOATING).padding(5.dp),
            contentAlignment = Alignment.Center
        ) {
            BasicText(
                if (rows.size > 99) "99+" else rows.size.toString(),
                modifier = Modifier.clearAndSetSemantics {},
                style = ChatType.title.copy(color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold),
                autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = 17.sp),
                maxLines = 1
            )
        }
    }

    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    ChatDropdownMenu(
        anchor = anchor, expanded = open, onDismissRequest = { open = false },
        kind = ChatMenuKind.Commands, maxWidth = 304.dp, maxHeight = 400.dp,
        horizontalAlignment = if (right != rtl) Alignment.End else Alignment.Start
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)
                .semantics(mergeDescendants = true) { heading() },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Icon(Icons.Outlined.Terminal, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(label, style = ChatType.title, color = MaterialTheme.colorScheme.onSurface)
        }
        CommandRows(rows, pending, failed) { command ->
            if (pending == null) {
                failed = null
                pending = command
                scope.launch {
                    try {
                        if (!viewModel.killRunningCommand(command)) failed = command
                    } finally {
                        pending = null
                    }
                }
            }
        }
    }
}

@Composable
private fun CommandRows(
    rows: List<RunningCommand>,
    pending: RunningCommand?,
    failed: RunningCommand?,
    stopCommand: (RunningCommand) -> Unit
) {
    // One clock for the open panel only. The badge and chat feed never read this state.
    val now by produceState(initialValue = System.currentTimeMillis()) {
        while (true) {
            delay(1_000)
            value = System.currentTimeMillis()
        }
    }
    var confirming by remember { mutableStateOf<RunningCommand?>(null) }
    val colors = MaterialTheme.colorScheme
    for (command in rows) {
        key(command.agent, command.conversationId, command.id, command.startedAtMs) {
            ChatMenuDivider()
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                val turn = command.killScope == RunningCommandKillScope.TURN
                val stopping = command.state == CommandState.STOPPING || pending == command
                val confirm = confirming == command && !stopping
                val stop = if (turn) L.chat.commands.stopTurn else L.components.agentToolCallCard.stopCommand
                Text(
                    command.command, style = ChatType.answer.code, color = colors.onSurface,
                    maxLines = if (confirm) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis
                )
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 36.dp)) {
                    val mode = when {
                        stopping -> L.chat.commands.stopping
                        command.isBackground -> L.chat.commands.background
                        else -> L.chat.commands.foreground
                    }
                    val duration = formatDuration((now - command.startedAtMs).coerceAtLeast(1_000L))
                    val elapsed = if (command.startTimeEstimated) "≈$duration" else duration
                    Text(
                        "$mode · $elapsed", style = ChatType.effort, color = colors.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    if (!stopping && !confirm && pending == null && command.killScope != RunningCommandKillScope.NONE) {
                        CommandAction(stop, colors.onSurface) {
                            confirming = command
                        }
                    }
                }
                if (confirm) {
                    Text(
                        if (turn) L.chat.commands.confirmTurn else L.chat.commands.confirmCommand,
                        style = ChatType.section, color = colors.onSurface
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        CommandAction(L.common.cancel, colors.onSurfaceVariant) { confirming = null }
                        CommandAction(stop, colors.error) {
                            confirming = null
                            stopCommand(command)
                        }
                    }
                }
                if (failed == command && !confirm) {
                    Text(L.chat.commands.failed, style = ChatType.subtitle, color = colors.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
            }
        }
    }
}

@Composable
private fun CommandAction(label: String, color: Color, action: () -> Unit) {
    Box(
        Modifier.heightIn(min = 48.dp).clickable(
            interactionSource = remember { MutableInteractionSource() }, indication = null,
            role = Role.Button, onClick = action
        ).padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = color, style = ChatType.section)
    }
}
