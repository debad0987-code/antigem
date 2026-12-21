package ai.antigem.ui.components

import ai.antigem.domain.model.AgentKind
import ai.antigem.i18n.L
import androidx.compose.foundation.Image
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.painter.Painter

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

/** Platform slot supplying the raster/vector [Painter] for each [AgentKind] logo. */
internal fun interface AgentLogoPainter {
    @Composable
    fun painterFor(agent: AgentKind, onDark: Boolean): Painter?
}

internal val LocalAgentLogoPainter = staticCompositionLocalOf<AgentLogoPainter?> { null }

/**
 * Artwork that identifies an agent.
 *
 * - [Antigravity press icon](https://antigravity.google/press/)
 * - [Claude Code site icon](https://claude.com/icon.svg)
 * - [OpenCode transparent logos](https://opencode.ai/brand#logo)
 * - `codex-app-ga-logo` from [OpenAI's VS Code extension](https://marketplace.visualstudio.com/items?itemName=openai.chatgpt)
 * - [DeepSeek Harness site icon](https://www.deepseek.com/harness/favicon.svg)
 */
@Composable
internal fun AgentLogo(
    agent: AgentKind,
    modifier: Modifier = Modifier,
    background: Color = MaterialTheme.colorScheme.surface,
    contentDescription: String? = null,
    monochrome: Boolean = false
) {
    val dark = background.luminance() < 0.2f
    val painter = LocalAgentLogoPainter.current?.painterFor(agent, dark)
    if (painter == null) {
        val tint = if (monochrome) {
            (if (dark) Color.White else Color.Black).copy(alpha = .8f)
        } else agent.accent()
        Icon(Icons.Outlined.Memory, contentDescription, tint = tint, modifier = modifier)
    } else {
        Image(
            painter, contentDescription, modifier = modifier,
            colorFilter = if (!monochrome) null else if (dark) onDarkLogoFilter else onLightLogoFilter
        )
    }
}

// Soften repeated session marks in the color filter to avoid an extra alpha layer per row.
private fun greyLogo(offset: Float) = ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
    .15f, .50f, .05f, 0f, offset,
    .15f, .50f, .05f, 0f, offset,
    .15f, .50f, .05f, 0f, offset,
    0f, 0f, 0f, .72f, 0f
)))

private val onDarkLogoFilter = greyLogo(68f)
private val onLightLogoFilter = greyLogo(0f)
