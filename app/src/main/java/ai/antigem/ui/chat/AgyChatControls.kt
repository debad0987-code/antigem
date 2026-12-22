package ai.antigem.ui.chat

import ai.antigem.ui.components.AgentControlMenu
import ai.antigem.ui.components.ContextDropdown
import ai.antigem.ui.components.ContextMeter
import ai.antigem.ui.components.ContextTokenRow
import ai.antigem.domain.model.AgyQuotaGroups
import ai.antigem.domain.model.QuotaAgent
import ai.antigem.ui.models.QuotaControls
import ai.antigem.ui.models.QuotaModel
import ai.antigem.ui.models.groupModelsByBaseName
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.DataUsage
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.antigem.data.remote.AgyHubClient
import ai.antigem.domain.model.AgentKind
import ai.antigem.domain.model.AiModel
import ai.antigem.i18n.L
import ai.antigem.theme.AppColors
import ai.antigem.theme.QuotaGreen
import ai.antigem.ui.claude.usageColor
import ai.antigem.ui.components.AgyAccent
import exa.language_server_pb.ContextWindowUsage

/** Antigravity's command permission presets, as Settings → Commands & Permissions sets them. */
private enum class AgyPreset { DEFAULT, FULL_MACHINE, TURBO, CUSTOM }

private fun presetOf(s: AgyHubClient.GlobalUserSettings): AgyPreset {
    val exec = s.autoExecutionPolicy
    val files = s.nonWorkspaceFileAccessPolicy
    return when {
        exec.contains("OFF", ignoreCase = true) && files.contains("ASK", ignoreCase = true) -> AgyPreset.DEFAULT
        exec.contains("OFF", ignoreCase = true) && files.contains("ALLOW", ignoreCase = true) -> AgyPreset.FULL_MACHINE
        exec.contains("EAGER", ignoreCase = true) && files.contains("ALLOW", ignoreCase = true) -> AgyPreset.TURBO
        else -> AgyPreset.CUSTOM
    }
}

private fun presetLabel(p: AgyPreset): String = when (p) {
    AgyPreset.DEFAULT -> L.common.default
    AgyPreset.FULL_MACHINE -> L.chat.agyChatControls.fullMachine
    AgyPreset.TURBO -> L.chat.agyChatControls.turbo
    AgyPreset.CUSTOM -> L.settings.dialog.custom
}

private fun presetIcon(p: AgyPreset): ImageVector = when (p) {
    AgyPreset.DEFAULT -> Icons.Outlined.Shield
    AgyPreset.FULL_MACHINE -> Icons.Outlined.FolderOpen
    AgyPreset.TURBO -> Icons.Outlined.Bolt
    AgyPreset.CUSTOM -> Icons.Outlined.Tune
}

// the colours of the presets' badges in Settings
private fun presetColor(p: AgyPreset): Color = when (p) {
    AgyPreset.DEFAULT -> AppColors.accentTeal
    AgyPreset.FULL_MACHINE -> AppColors.warning
    AgyPreset.TURBO -> QuotaGreen
    AgyPreset.CUSTOM -> AppColors.accentAlt
}

/** (auto-execution policy, file access policy) of a preset, the values Settings writes. */
private fun presetValues(p: AgyPreset): Pair<String, String>? = when (p) {
    AgyPreset.DEFAULT -> "CASCADE_COMMANDS_AUTO_EXECUTION_OFF" to "AGENT_SETTING_POLICY_ASK"
    AgyPreset.FULL_MACHINE -> "CASCADE_COMMANDS_AUTO_EXECUTION_OFF" to "AGENT_SETTING_POLICY_ALLOW"
    AgyPreset.TURBO -> "CASCADE_COMMANDS_AUTO_EXECUTION_EAGER" to "AGENT_SETTING_POLICY_ALLOW"
    AgyPreset.CUSTOM -> null
}

// thinking levels low to high; one the app doesn't know goes last
private fun levelRank(m: AiModel): Int = when (m.levelKey.lowercase()) {
    "minimal" -> 0
    "low" -> 1
    "medium", "med" -> 2
    "high" -> 3
    "xhigh" -> 4
    "max" -> 5
    else -> 6
}

private fun tokens(n: Int): String = when {
    n >= 1_000_000 -> String.format(java.util.Locale.US, "%.1fM", n / 1_000_000.0)
    n >= 1000 -> "${n / 1000}k"
    else -> n.toString()
}

/**
 * Antigravity composer controls: the command permission preset, the model's
 * thinking level and the context window. Each entry shows what the hub reported, and one it has not reported yet is
 * left out: the preset once the hub's settings are read, the level only for a model the hub groups by level (Gemini 4
 * Hydrogen: Low … Extra High), the context once the chat has a reading.
 *
 * [isCloud]: a cloud chat runs in Google's cloud, where the hub's command presets don't apply (no preset chip).
 * [hubOnline]: the hub answers; the presets are read once it does.
 * [onOpenContext] opens the same breakdown as the chat’s /context command.
 */
@Composable
fun AgyControlsStrip(
    viewModel: ChatViewModel,
    isCloud: Boolean,
    hubOnline: Boolean,
    onOpenPermissionSettings: () -> Unit,
    onOpenContext: () -> Unit
) {
    val security by viewModel.globalSecuritySettings.collectAsState()
    val models by viewModel.enabledModels.collectAsState()
    val selectedId by viewModel.selectedModelId.collectAsState()
    val isRunning by viewModel.isCurrentChatActivelyRunning.collectAsState()
    val context by viewModel.agyBackend.contextUsage.collectAsState()
    // the presets are the hub's settings: read here once the hub answers (the Settings page reads them again when it
    // opens). A hub that just started can miss the first read, so it is tried a few times.
    LaunchedEffect(hubOnline) {
        if (!hubOnline) return@LaunchedEffect
        repeat(3) {
            if (viewModel.globalSecuritySettings.value != null) return@LaunchedEffect
            viewModel.loadSecurityAndProjectSettings()
            kotlinx.coroutines.delay(10_000)
        }
    }
    var browserDialog by remember { mutableStateOf(false) }

    val model = models.firstOrNull { it.id == selectedId }
    // Older hubs can supply tiers without a groupKey. Keep those tiers in
    // sliders too, using the same family and labels as the model picker.
    val families = remember(models) { groupModelsByBaseName(models) }
    val family = model?.let { active -> families.firstOrNull { it.baseId == AgyQuotaGroups.modelKey(active) } }
    val levels = remember(models, family, model?.groupKey) {
        model?.groupKey?.takeIf { it.isNotBlank() }?.let { group ->
            models.filter { it.groupKey == group }.sortedBy(::levelRank)
        }?.takeIf { it.size > 1 } ?: family?.variants.orEmpty().map { it.model }
    }
    fun levelLabel(option: AiModel) = option.tier?.takeIf { it.isNotBlank() }
        ?: option.levelKey.takeIf { it.isNotBlank() }
        ?: family?.variants?.firstOrNull { it.model.id == option.id }?.tierLabel?.takeIf { it.isNotBlank() }
        ?: option.displayName
    val summary by viewModel.quotaSummary.collectAsState()
    val groups = remember(summary) { AgyQuotaGroups.groups(summary) }
    val preset = if (isCloud) null else security?.let(::presetOf)
    val usage = context?.usage?.takeIf { it.max_context_tokens > 0 }
    // the chosen model's own limit: switching models changes it at once (the hub's reading follows with the next reply)
    val maxTokens = model?.contextLimit?.takeIf { it > 0 } ?: usage?.max_context_tokens ?: 0
    // Older agy versions can be updated through Settings → Account & CLI.
    val window = ai.antigem.ui.navigation.LocalWindowNavigation.current
    if (ai.antigem.ui.navigation.LocalBranchActive.current) {
        ai.antigem.ui.agents.AgyUpdateDialog(hubOnline) { window.settings(ai.antigem.ui.settings.SettingsSection.AGY_CLI) }
    }
    // Browser chip: agy's own web page for local chats (a cloud chat runs in Google's cloud)
    val browserChip = !isCloud

    AgentControlMenu(
        AgentKind.AGY,
        indicator = preset?.takeUnless { it == AgyPreset.DEFAULT }?.let { presetColor(it) },
        status = preset?.let { presetLabel(it) }
    ) {
        preset?.let { p ->
            Choice(
                L.common.permissions, presetIcon(p), presetLabel(p), presetColor(p),
                options = AgyPreset.entries, selected = p, label = ::presetLabel
            ) { option ->
                val values = presetValues(option)
                if (values == null) onOpenPermissionSettings()
                else viewModel.updateGlobalSecurityPreset(values.first, values.second)
            }
        }
        if (model != null && levels.size > 1) {
            Choice(
                L.common.thinking, Icons.Outlined.Psychology, levelLabel(model), AgyAccent,
                options = levels, selected = model, enabled = !isRunning,
                off = { it.levelKey.ifBlank { it.tier.orEmpty() }.lowercase() in setOf("off", "none") },
                label = ::levelLabel, select = { viewModel.selectModel(it.id) }
            )
        }
        QuotaControls(QuotaAgent.AGY, groups, AgyAccent) {
            families.map { group ->
                val first = group.variants.first().model
                QuotaModel(group.baseId, group.baseName, AgyQuotaGroups.autoGroup(first, groups))
            }
        }
        usage?.let { u ->
            val fraction = u.estimated_tokens_used.toDouble() / maxTokens
            Action(L.local.chatUi.context, Icons.Outlined.DataUsage, "${(fraction * 100).toInt()}%", usageColor(fraction)) {
                onOpenContext()
            }
        }
        if (browserChip) Action(L.chat.agyChatControls.browser, Icons.Outlined.Language) { browserDialog = true }
    }


    if (browserDialog) {
        // a chat the hub knows (one with messages) opens at /c/<id>; a new one at the web page's home
        val cascadeId = viewModel.currentConversation.value?.id?.takeIf { viewModel.messages.value.isNotEmpty() }
        AgyBrowserDialog(cascadeId) { browserDialog = false }
    }
}

/**
 * The Antigravity chat's context window (`/context`, the context chip): tokens used of the model's window and what
 * fills it, as the hub last reported. [modelLimit]: the chosen model's window when known (0: the hub's), so a model
 * switch shows its window before its first reply. [onCompact]: a button that sends `/compact`, after a confirmation
 * (an accidental tap would summarize the chat).
 */
@Composable
fun AgyContextDropdown(
    expanded: Boolean,
    usage: ContextWindowUsage?,
    modelLimit: Int,
    onCompact: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    ContextDropdown(expanded, onDismiss) {
        var confirm by remember { mutableStateOf(false) }
        val limit = modelLimit.takeIf { it > 0 } ?: usage?.max_context_tokens ?: 0
        if (usage == null || limit <= 0) {
            Text(L.claude.chatControls.contextUsageShowsOnceThisChat, fontSize = 13.sp)
        } else {
            val fraction = usage.estimated_tokens_used.toDouble() / limit
            ContextMeter(
                L.claude.chatControls.compacttokensOfCompacttokens2TokensUsed(
                    tokens(usage.estimated_tokens_used), tokens(limit), (fraction * 100).toInt()
                ), fraction
            )
            if (usage.estimated_after_compaction) {
                Text(L.chat.agyChatControls.estimatedAfterTheLastCompactionExact,
                    fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            usage.token_groups.filter { it.num_tokens > 0 }.sortedByDescending { it.num_tokens }.forEach { group ->
                ContextTokenRow(group.name, tokens(group.num_tokens))
                group.children.filter { it.num_tokens > 0 }.sortedByDescending { it.num_tokens }.forEach { child ->
                    ContextTokenRow(child.name, tokens(child.num_tokens), nested = true)
                }
            }
            if (onCompact != null) {
                Text(L.claude.chatControls.sendCompactToSummarizeTheConversation,
                    fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { confirm = true }, modifier = Modifier.align(Alignment.End)) {
                    Text(L.chat.agyChatControls.compactNow)
                }
                if (expanded && confirm) AlertDialog(
                    onDismissRequest = { confirm = false },
                    title = { Text(L.chat.agyChatControls.compactThisChat, fontWeight = FontWeight.Bold) },
                    text = { Text(L.chat.agyChatControls.antigravitySummarizesTheConversationSo, fontSize = 13.sp) },
                    confirmButton = {
                        TextButton(onClick = { confirm = false; onDismiss(); onCompact() }) { Text(L.chat.agyChatControls.compact) }
                    },
                    dismissButton = { TextButton(onClick = { confirm = false }) { Text(L.common.cancel) } }
                )
            }
        }
    }
}
