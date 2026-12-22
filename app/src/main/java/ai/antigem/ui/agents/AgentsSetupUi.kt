package ai.antigem.ui.agents

import ai.antigem.ui.components.bouncyVerticalScroll
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import ai.antigem.domain.model.AgentKind
import ai.antigem.ui.components.accent
import ai.antigem.ui.components.label
import ai.antigem.ui.components.mergedIntoRow
import ai.antigem.ui.components.toggleRowSemantics
import ai.antigem.i18n.L
import ai.antigem.ui.settings.SettingsSection
import ai.antigem.ui.settings.search.SearchableSetting

private data class AgentOption(val agent: AgentKind, val title: String, val description: String)

private val AGENT_OPTIONS get() = listOf(
    AgentOption(
        AgentKind.AGY,
        L.common.antigravity,
        L.agents.setupUi.googlesCodingAgentThroughTheAgy
    ),
    AgentOption(
        AgentKind.CLAUDE,
        L.common.claudeCode,
        L.agents.setupUi.anthropicsClaudeCodeCliOnThis
    ),
    AgentOption(
        AgentKind.OPENCODE,
        "OpenCode",
        L.agents.setupUi.openSourceCodingAgent200Providers
    ),
    AgentOption(
        AgentKind.CODEX,
        L.common.codex,
        L.agents.setupUi.openaisCodexCliOnThisDevice
    ),
    AgentOption(
        AgentKind.DSH,
        L.common.deepseekHarness,
        L.agents.setupUi.deepseeksCodingAgentAnyProviderOr
    ),
    AgentOption(
        AgentKind.KIRO,
        L.common.kiro,
        L.agents.setupUi.kirosCodingAgentCliOnThisDevice
    ),
    AgentOption(
        AgentKind.LOCAL,
        L.common.onDevice,
        L.agents.setupUi.chatWithAModelThatRuns
    )
)

/** Why [agent] can't run with this build or where agents run (short label, dialog text), null when it can. */
private class Unavailable(val label: String, val detail: String)

@Composable
private fun unavailable(agent: AgentKind): Unavailable? {
    if (agent != AgentKind.DSH) return null
    val context = androidx.compose.ui.platform.LocalContext.current
    // DeepSeek Harness runs on Termux's Node.js on arm64 phones only (see docs/dsh: chroot and x86_64 are later phases)
    val chroot = remember { ai.antigem.BuildConfig.HAS_CHROOT && ai.antigem.data.preferences.AuthPreferences(context).isChrootModeSync() }
    return when {
        ai.antigem.BuildConfig.TARGET_ABI == "x86_64" -> Unavailable(L.agents.setupUi.notAvailableOnThisDevice, L.agents.setupUi.dshNotOnX86)
        chroot -> Unavailable(L.agents.setupUi.notAvailableInChroot, L.agents.setupUi.dshNotInChroot)
        else -> null
    }
}

/**
 * The agents to run: tap to turn each on or off (at least one stays on). With several on, the new-chat screen
 * lets you pick the agent per chat; they share the chat list, status and accounts. An agent this build (or where
 * agents run) can't run yet is greyed out: tapping it says why (one already on can still be turned off).
 */
@Composable
fun AgentSelector(selected: Set<AgentKind>, onSelect: (Set<AgentKind>) -> Unit, modifier: Modifier = Modifier, allowEmpty: Boolean = false) {
    var explain by remember { mutableStateOf<Pair<String, Unavailable>?>(null) }
    explain?.let { (title, why) ->
        AlertDialog(
            onDismissRequest = { explain = null },
            title = { Text(L.agents.setupUi.notAvailableYetTitle(title), fontWeight = FontWeight.Bold) },
            text = { Text(why.detail, fontSize = 13.5.sp, lineHeight = 19.sp) },
            confirmButton = { TextButton(onClick = { explain = null }) { Text(L.common.ok) } }
        )
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AGENT_OPTIONS.forEach { option ->
            val isOn = option.agent in selected
            val accent = option.agent.accent()
            val blocked = unavailable(option.agent)?.takeIf { !isOn }
            Surface(
                onClick = {
                    if (blocked != null) explain = option.title to blocked
                    else {
                        val next = if (isOn) selected - option.agent else selected + option.agent
                        if (allowEmpty || next.isNotEmpty()) onSelect(next)
                    }
                },
                shape = RoundedCornerShape(16.dp),
                color = if (isOn) accent.copy(alpha = 0.08f) else MaterialTheme.colorScheme.surface,
                border = BorderStroke(if (isOn) 1.5.dp else 1.dp, if (isOn) accent.copy(alpha = 0.8f) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)),
                modifier = Modifier.fillMaxWidth().semantics {
                    this.role = Role.Checkbox
                    toggleableState = ToggleableState(isOn)
                }
            ) {
                Row(Modifier.padding(14.dp).alpha(if (blocked != null) 0.5f else 1f), verticalAlignment = Alignment.CenterVertically) {
                    AgentMark(option.agent, size = 40.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(option.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Text(blocked?.label ?: option.description, fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f))
                    }
                    Spacer(Modifier.width(10.dp))
                    Box(
                        Modifier
                            .size(20.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .border(1.5.dp, if (isOn) accent else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f), RoundedCornerShape(6.dp))
                            .background(if (isOn) accent else Color.Transparent)
                            .clearAndSetSemantics { },
                        contentAlignment = Alignment.Center
                    ) {
                        if (isOn) Text("✓", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        if (selected.size > 1) {
            Text(
                L.agents.setupUi.withSeveralAgentsOnPickThe,
                fontSize = 11.5.sp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }
    }
}

/** Settings → Agents: change the selection; applying stops the local server and restarts the app with the new agents. */
@Composable
fun AgentsSettingsPage(
    enabled: Set<AgentKind>,
    isApplying: Boolean,
    onApply: (Set<AgentKind>) -> Unit,
    modifier: Modifier = Modifier,
    onOpenGlobalContext: (() -> Unit)? = null,
    onOpenAgentMemory: (() -> Unit)? = null,
    onOpenQueue: (() -> Unit)? = null,
    onOpenEgm: (() -> Unit)? = null
) {
    var selected by remember(enabled) { mutableStateOf(enabled) }
    var confirm by remember { mutableStateOf(false) }
    Column(modifier.fillMaxSize().bouncyVerticalScroll(rememberScrollState()).padding(16.dp)) {
        Text(
            L.agents.setupUi.agentsYouTurnOffDoNot,
            fontSize = 12.5.sp,
            lineHeight = 17.sp,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
        )
        Spacer(Modifier.height(14.dp))
        AgentSelector(selected, { selected = it })
        Spacer(Modifier.height(18.dp))
        Button(
            onClick = { confirm = true },
            enabled = selected != enabled && !isApplying,
            shape = RoundedCornerShape(14.dp),
            contentPadding = PaddingValues(vertical = 12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            if (isApplying) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                Spacer(Modifier.width(10.dp))
                Text(L.common.restarting)
            } else {
                Text(if (selected == enabled) L.agents.setupUi.noChanges else L.agents.setupUi.applyAndRestartApp, fontWeight = FontWeight.SemiBold)
            }
        }
        if (onOpenGlobalContext != null) {
            Spacer(Modifier.height(24.dp))
            ai.antigem.ui.settings.GlobalContextEntryRow(onClick = onOpenGlobalContext)
        }
        if (onOpenAgentMemory != null) {
            Spacer(Modifier.height(12.dp))
            ai.antigem.ui.settings.AgentMemoryEntryRow(onClick = onOpenAgentMemory)
        }
        if (onOpenEgm != null) {
            Spacer(Modifier.height(12.dp))
            ai.antigem.ui.settings.EgmEntryRow(onClick = onOpenEgm)
        }
        Spacer(Modifier.height(12.dp))
        if (onOpenQueue != null) {
            val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as android.app.Application
            val settings by ai.antigem.ui.chat.ChatViewModelHolder.get(app).messageQueue.settings.collectAsState()
            Surface(onClick = onOpenQueue, shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                        contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.Schedule, null, tint = MaterialTheme.colorScheme.primary)
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(L.queue.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Text(when {
                            !settings.enabled -> L.settings.agentMemory.off
                            settings.automatic -> L.queue.auto + " · " + L.queue.seconds(settings.delaySeconds)
                            else -> L.queue.manual
                        }, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        val vibrateOnDone by ai.antigem.data.agent.ChatCompletionMonitor.vibrate.collectAsState()
        val vibrateNeedsYou by ai.antigem.data.attention.AgentNotifier.vibrateNeedsYou.collectAsState()
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column {
                SearchableSetting(
                    SettingsSection.AGENTS, L.agents.setupUi.vibrateWhenAChatFinishes, hint = L.agents.setupUi.oneLightBuzzWhenAChat,
                    keywords = "buzz haptic done", jarvis = "vibrate_when_chat_done"
                ) {
                    AgentSwitchRow(
                        L.agents.setupUi.vibrateWhenAChatFinishes, L.agents.setupUi.oneLightBuzzWhenAChat,
                        vibrateOnDone, { ai.antigem.data.agent.ChatCompletionMonitor.setVibrate(it) }
                    )
                }
                SearchableSetting(
                    SettingsSection.AGENTS, L.agents.setupUi.vibrateWhenAChatNeedsYou, hint = L.agents.setupUi.twoShortBuzzesWhenAChat,
                    keywords = "buzz haptic question approval"
                ) {
                    AgentSwitchRow(
                        L.agents.setupUi.vibrateWhenAChatNeedsYou, L.agents.setupUi.twoShortBuzzesWhenAChat,
                        vibrateNeedsYou, { ai.antigem.data.attention.AgentNotifier.setVibrateNeedsYou(it) }
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        ai.antigem.ui.attention.ChatAlertsSettings()
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(L.agents.setupUi.restartToApply, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() }) },
            text = {
                Text(
                    L.agents.setupUi.theLocalServerStopsAndThe,
                    fontSize = 13.5.sp
                )
            },
            confirmButton = {
                Button(onClick = {
                    confirm = false
                    onApply(selected)
                }) { Text(L.agents.setupUi.restartApp) }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(L.common.cancel) } }
        )
    }
}

/** Shown while the server stops before the app restarts for a new agent selection. */
@Composable
fun AgentsApplyingDialog() {
    Dialog(onDismissRequest = {}, properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)) {
        Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Row(Modifier.padding(horizontal = 22.dp, vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(22.dp).clearAndSetSemantics { }, strokeWidth = 2.5.dp)
                Spacer(Modifier.width(14.dp))
                Column {
                    Text(L.agents.setupUi.applyingAgents, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Text(L.agents.setupUi.stoppingTheLocalServerThenRestarting, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                }
            }
        }
    }
}

@Composable
fun MessageQueueSettings() {
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as android.app.Application
    val manager = remember(app) { ai.antigem.ui.chat.ChatViewModelHolder.get(app).messageQueue }
    val settings by manager.settings.collectAsState()
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth().bouncyVerticalScroll(rememberScrollState()).padding(16.dp)
    ) {
        Column {
            SearchableSetting(SettingsSection.MESSAGE_QUEUE, L.queue.enable, hint = L.queue.about, keywords = "pending follow ups queue prompts") {
                AgentSwitchRow(L.queue.enable, L.queue.about, settings.enabled) { manager.configure(settings.copy(enabled = it)) }
            }
            if (settings.enabled) {
                SearchableSetting(SettingsSection.MESSAGE_QUEUE, L.queue.automatic, hint = L.queue.deliveryInfo, keywords = "manual queue delivery") {
                    AgentSwitchRow(L.queue.automatic, L.queue.deliveryInfo, settings.automatic) { manager.configure(settings.copy(automatic = it)) }
                }
                SearchableSetting(SettingsSection.MESSAGE_QUEUE, L.queue.delay, keywords = "queue seconds automatic") {
                    var seconds by remember(settings.delaySeconds) { mutableStateOf(settings.delaySeconds) }
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(L.queue.delay, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            Text(L.queue.seconds(seconds), color = MaterialTheme.colorScheme.primary)
                        }
                        androidx.compose.material3.Slider(
                            value = seconds.toFloat(), valueRange = 0f..10f, steps = 9,
                            onValueChange = { seconds = it.toInt() },
                            onValueChangeFinished = { manager.configure(settings.copy(delaySeconds = seconds)) }
                        )
                    }
                }
                SearchableSetting(SettingsSection.MESSAGE_QUEUE, L.queue.persist, hint = L.queue.persistInfo, keywords = "queue save restore") {
                    AgentSwitchRow(L.queue.persist, L.queue.persistInfo, settings.persist) { manager.configure(settings.copy(persist = it)) }
                }
                SearchableSetting(SettingsSection.MESSAGE_QUEUE, L.queue.pauseError, hint = L.queue.errorInfo, keywords = "queue failure") {
                    AgentSwitchRow(L.queue.pauseError, L.queue.errorInfo, settings.pauseOnError) { manager.configure(settings.copy(pauseOnError = it)) }
                }
                SearchableSetting(SettingsSection.MESSAGE_QUEUE, L.queue.pauseStop, hint = L.queue.stopInfo, keywords = "queue cancel") {
                    AgentSwitchRow(L.queue.pauseStop, L.queue.stopInfo, settings.pauseOnStop) { manager.configure(settings.copy(pauseOnStop = it)) }
                }
            }
        }
    }
}

@Composable
private fun AgentSwitchRow(title: String, info: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .toggleRowSemantics(checked, onChange)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(info, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange, modifier = Modifier.mergedIntoRow())
    }
}
