package ai.antigem.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.antigem.domain.model.AgentKind
import ai.antigem.i18n.L
import ai.antigem.ui.jarvis.Cyan
import ai.antigem.ui.jarvis.JarvisBotIcon

val ClaudeAccent = Color(0xFFD97757)

/** Antigravity's color across the app (same blue as its settings group). */
val AgyAccent = Color(0xFF3B82F6)

/** OpenCode's color across the app. */
val OpenCodeAccent = Color(0xFF10B981)

/** Codex's color across the app. */
val CodexAccent = Color(0xFF8B5CF6)

/** The Local agent's (on-device models) color across the app. */
val LocalAccent = Color(0xFF0EA5E9)

/** DeepSeek Harness's color across the app (DeepSeek's blue). */
val DshAccent = Color(0xFF4D6BFE)

/** Kiro's color across the app. */
val KiroAccent = Color(0xFF7B61FF)

fun AgentKind.label(): String = when (this) {
    AgentKind.AGY -> L.common.antigravity
    AgentKind.CLAUDE -> L.common.claudeCode
    AgentKind.OPENCODE -> "OpenCode"
    AgentKind.CODEX -> L.common.codex
    AgentKind.LOCAL -> L.common.onDevice
    AgentKind.DSH -> L.common.deepseekHarness
    AgentKind.KIRO -> L.common.kiro
}

fun AgentKind.accent(): Color = when (this) {
    AgentKind.AGY -> AgyAccent
    AgentKind.CLAUDE -> ClaudeAccent
    AgentKind.OPENCODE -> OpenCodeAccent
    AgentKind.CODEX -> CodexAccent
    AgentKind.LOCAL -> LocalAccent
    AgentKind.DSH -> DshAccent
    AgentKind.KIRO -> KiroAccent
}

/**
 * Picker for the agent of a new chat: a row of round badges (the agent's logo, its name below, a ring
 * on the chosen one). [statusColors] adds each agent's status dot and [statusLabels] its status for TalkBack.
 * [onNewJarvisChat] adds a Jarvis button at the end. The row appears when there are at least two agent choices
 * or a Jarvis button. All badges scroll together when the row exceeds the available width.
 */
@Composable
fun AgentPicker(
    selected: AgentKind,
    onSelect: (AgentKind) -> Unit,
    modifier: Modifier = Modifier,
    agents: Collection<AgentKind> = AgentKind.entries,
    statusColors: Map<AgentKind, Color> = emptyMap(),
    statusLabels: Map<AgentKind, String> = emptyMap(),
    onNewJarvisChat: (() -> Unit)? = null,
    teamsSelected: Boolean = false,
    onOpenTeams: (() -> Unit)? = null
) {
    if (agents.size < 2 && onNewJarvisChat == null && onOpenTeams == null) return
    val visibleAgents = AgentKind.entries.filter { it in agents }
    val itemCount = visibleAgents.size + (if (onNewJarvisChat != null) 1 else 0) + (if (onOpenTeams != null) 1 else 0)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .bouncyHorizontalScroll(rememberScrollState())
            .padding(horizontal = 2.dp)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(if (itemCount >= 6) 2.dp else 6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.Top
    ) {
        visibleAgents.forEach { agent ->
            AgentBadge(
                agent = agent,
                isSelected = agent == selected,
                statusColor = statusColors[agent],
                statusLabel = statusLabels[agent],
                onClick = { onSelect(agent) }
            )
        }
        if (onNewJarvisChat != null) {
            val description = L.drawer.chatHistoryDrawer.newJarvisChat
            ChatPickerBadge(
                label = L.common.jarvis,
                background = Cyan.copy(alpha = 0.14f).compositeOver(MaterialTheme.colorScheme.surface),
                modifier = Modifier
                    .clickable(role = Role.Button, onClick = onNewJarvisChat)
                    .semantics { contentDescription = description }
            ) {
                JarvisBotIcon(28.dp)
            }
        }
        if (onOpenTeams != null) {
            val teamsAccent = ai.antigem.ui.teams.TeamsAccent
            val teamsBg = teamsAccent.copy(alpha = if (teamsSelected) 0.22f else 0.14f)
                .compositeOver(MaterialTheme.colorScheme.surface)
            val description = L.common.teams
            ChatPickerBadge(
                label = L.common.teams,
                background = teamsBg,
                selectionColor = teamsAccent.takeIf { teamsSelected },
                modifier = Modifier
                    .clickable(role = Role.Button, onClick = onOpenTeams)
                    .semantics { contentDescription = description }
            ) {
                ai.antigem.ui.teams.TeamsEmblemIcon(26.dp, teamsAccent)
            }
        }
    }
}

/**
 * The empty chat's column: its last child (the slot of the new chat's [AgentPicker]) at the bottom, the others centered
 * as a group in the space above it, so the picker doesn't move when the card above it changes. Stacked from the top
 * when they don't fit (the column then scrolls).
 */
val CenteredAbovePinnedLast: Arrangement.Vertical = object : Arrangement.Vertical {
    override fun Density.arrange(totalSize: Int, sizes: IntArray, outPositions: IntArray) {
        if (sizes.isEmpty()) return
        val last = sizes.size - 1
        var group = 0
        for (i in 0 until last) group += sizes[i]
        var y = ((totalSize - sizes[last] - group) / 2).coerceAtLeast(0)
        for (i in 0 until last) {
            outPositions[i] = y
            y += sizes[i]
        }
        outPositions[last] = (totalSize - sizes[last]).coerceAtLeast(y)
    }
}

@Composable
private fun AgentBadge(
    agent: AgentKind,
    isSelected: Boolean,
    statusColor: Color?,
    statusLabel: String?,
    onClick: () -> Unit
) {
    val accent = agent.accent()
    val badgeColor = when {
        agent == AgentKind.LOCAL -> if (isSelected) accent else accent.copy(alpha = 0.14f)
        else -> accent.copy(alpha = if (isSelected) 0.22f else 0.14f)
            .compositeOver(MaterialTheme.colorScheme.surface)
    }
    val name = agent.label()
    val badgeLabel = when (agent) {
        AgentKind.CLAUDE -> L.common.claude
        AgentKind.DSH -> "DeepSeek"
        AgentKind.KIRO -> "Kiro"
        else -> name
    }
    val description = if (statusLabel.isNullOrBlank()) name else "$name, $statusLabel"
    ChatPickerBadge(
        label = badgeLabel,
        background = badgeColor,
        selectionColor = accent.takeIf { isSelected },
        statusColor = statusColor,
        modifier = Modifier
            .selectable(selected = isSelected, role = Role.Tab, onClick = onClick)
            .semantics { contentDescription = description }
    ) {
        if (agent == AgentKind.LOCAL) {
            Icon(Icons.Outlined.PhoneAndroid, null, tint = if (isSelected) Color.White else accent, modifier = Modifier.size(20.dp))
        } else {
            AgentLogo(agent, Modifier.size(28.dp), background = badgeColor)
        }
    }
}

@Composable
private fun ChatPickerBadge(
    label: String,
    background: Color,
    modifier: Modifier,
    selectionColor: Color? = null,
    statusColor: Color? = null,
    icon: @Composable () -> Unit
) {
    val isSelected = selectionColor != null
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(58.dp)
            .clip(RoundedCornerShape(12.dp))
            .then(modifier)
            .padding(vertical = 4.dp)
    ) {
        // the ring around the chosen agent, 2dp off its circle
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(52.dp)
                .clearAndSetSemantics {}
                .then(if (selectionColor != null) Modifier.border(2.dp, selectionColor, CircleShape) else Modifier)
        ) {
            Box(Modifier.size(44.dp)) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                        .background(background)
                ) {
                    icon()
                }
                statusColor?.let { dot ->
                    // the dot sits on the circle's edge, cut out of it by a ring of the page's color
                    Box(
                        Modifier
                            .align(Alignment.BottomEnd)
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.background)
                            .padding(2.dp)
                            .clip(CircleShape)
                            .background(dot)
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = label,
            fontSize = 10.5.sp,
            lineHeight = 12.sp,
            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 2,
            modifier = Modifier.clearAndSetSemantics {}
        )
    }
}

/** Small badge marking a Claude Code conversation in lists. */
@Composable
fun ClaudeBadge(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .background(ClaudeAccent.copy(alpha = 0.16f))
            .padding(horizontal = 5.dp, vertical = 1.dp)
    ) {
        Text(text = L.common.claude, fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold, color = ClaudeAccent)
    }
}
