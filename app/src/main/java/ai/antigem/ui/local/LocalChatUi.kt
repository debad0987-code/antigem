package ai.antigem.ui.local

import ai.antigem.ui.components.AgentControlMenu
import ai.antigem.ui.components.ContextDropdown
import ai.antigem.ui.components.ContextMeter
import ai.antigem.ui.models.ModelPickerPanel
import ai.antigem.ui.models.ModelResults
import androidx.compose.foundation.lazy.items
import ai.antigem.ui.models.NoModelMatches
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Compress
import androidx.compose.material.icons.outlined.DataUsage
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.antigem.data.agent.local.LocalAgentPreferences
import ai.antigem.data.agent.local.LocalChatBackend
import ai.antigem.data.agent.local.LocalChatSettings
import ai.antigem.data.localllm.LocalLlmEngine
import ai.antigem.data.localllm.LocalLlmModel
import ai.antigem.domain.model.AgentKind
import ai.antigem.ui.claude.ClaudeCard
import ai.antigem.ui.claude.ClaudePickerSheet
import ai.antigem.ui.claude.PickerOption
import ai.antigem.ui.components.LocalAccent
import ai.antigem.i18n.L
import ai.antigem.ui.settings.SettingsSection
import ai.antigem.ui.settings.search.SearchableSetting
import ai.antigem.ui.settings.agents.AgentEditGuard
import ai.antigem.ui.settings.components.SettingsSlider
import ai.antigem.ui.settings.search.searchableSetting

/** 8192 → "8K", 32000 → "32K", 2140 → "2.1K", 512 → "512". */
private fun short(tokens: Int): String = when {
    tokens >= 1000 && tokens % 1024 == 0 -> "${tokens / 1024}K"
    tokens >= 10_000 -> "${tokens / 1000}K"
    tokens >= 1000 -> "%.1fK".format(tokens / 1000.0)
    else -> tokens.toString()
}

private val CONTEXT_SIZES = listOf(2048, 4096, 8192, 16384, 32000)
private val REPLY_SIZES = listOf(512, 1024, 2048, 4096, 0)

/** The color of a fill level: calm, then a warning near the compaction point, then full. */
@Composable
private fun levelColor(fraction: Float, compactAt: Float): Color = when {
    fraction >= 0.95f -> MaterialTheme.colorScheme.error
    fraction >= compactAt - 0.1f -> ai.antigem.theme.AppColors.warning
    else -> LocalAccent
}

/**
 * The Local chat's controls above the input: how full the model's context is (tap for details and Compact), Compact,
 * Thinking (models that can), and the chat settings (system prompt, sampling, context size, auto-compact).
 */
@Composable
fun LocalControlsStrip(backend: LocalChatBackend) {
    val used by backend.contextUsed.collectAsState()
    val status by backend.status.collectAsState()
    val selected by backend.selectedModelId.collectAsState()
    val settings by backend.prefs.settings.collectAsState()
    val streaming by backend.isStreaming.collectAsState()
    val messages by backend.messages.collectAsState()
    val model = status?.models?.firstOrNull { it.id == selected && it.installed }
    val ctx = model?.context ?: 0
    var contextOpen by remember(ai.antigem.ui.components.LocalChatKey.current) { mutableStateOf(false) }
    var settingsSheet by remember { mutableStateOf(false) }
    var confirmCompact by remember { mutableStateOf(false) }

    val fraction = if (ctx > 0) (used.toFloat() / ctx).coerceIn(0f, 1f) else 0f
    val nearLimit = ctx > 0 && fraction >= settings.compactAtPercent / 100f - 0.1f
    AgentControlMenu(
        AgentKind.LOCAL,
        indicator = if (nearLimit) levelColor(fraction, settings.compactAtPercent / 100f) else null,
        status = if (ctx > 0) "${L.local.chatUi.context} ${(fraction * 100).toInt()}%" else null
    ) {
        if (model?.thinking == true) {
            Toggle(L.local.chatUi.thinking, Icons.Outlined.Lightbulb, settings.thinking) { enabled ->
                backend.prefs.update { it.copy(thinking = enabled) }
            }
        }
        if (ctx > 0) {
            Action(
                L.local.chatUi.context, Icons.Outlined.DataUsage,
                "${short(used)} / ${short(ctx)} · ${(fraction * 100).toInt()}%",
                levelColor(fraction, settings.compactAtPercent / 100f)
            ) { contextOpen = true }
        }
        if (messages.size > 1) {
            Action(L.local.chatUi.compact, Icons.Outlined.Compress, enabled = !streaming) { confirmCompact = true }
        }
        Action(L.local.chatUi.chatSettings, Icons.Outlined.Tune) { settingsSheet = true }
    }

    ContextDropdown(contextOpen, { contextOpen = false }) {
        ContextMeter(
            L.local.chatUi.thisChatHoldsAboutValueOf("%,d".format(used), "%,d".format(ctx), (fraction * 100).toInt()),
            fraction.toDouble()
        )
        Note(
            if (settings.autoCompact) L.local.chatUi.whenItReachesCompactatpercentOlder(settings.compactAtPercent)
            else L.local.chatUi.autoCompactIsOffWhenThe
        )
        if (model != null) {
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            ContextSizePicker(model) { backend.setContextSize(it) }
        }
        TextButton(
            onClick = { contextOpen = false; confirmCompact = true },
            enabled = !streaming && messages.size > 1,
            modifier = Modifier.align(Alignment.End)
        ) { Text(L.local.chatUi.compactNow) }
    }
    if (settingsSheet) {
        ClaudePickerSheet(L.local.chatUi.chatSettings, L.local.chatUi.howTheOnDeviceModelAnswers, { settingsSheet = false }, agent = AgentKind.LOCAL) {
            LocalChatSettingsPanel(backend.prefs, model, onContextSize = { backend.setContextSize(it) })
        }
    }
    if (confirmCompact) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmCompact = false },
            icon = { androidx.compose.material3.Icon(Icons.Outlined.Compress, null, tint = LocalAccent) },
            title = { Text(L.local.chatUi.compactThisChat) },
            text = {
                Text(
                    L.local.chatUi.theModelWritesAShortSummary,
                    fontSize = 13.5.sp, lineHeight = 19.sp
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmCompact = false; backend.compact() }) { Text(L.local.chatUi.compact, color = LocalAccent) }
            },
            dismissButton = { TextButton(onClick = { confirmCompact = false }) { Text(L.local.chatUi.cancel) } }
        )
    }
}

@Composable
private fun Note(text: String) {
    Text(text, fontSize = 11.5.sp, lineHeight = 15.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
}

@Composable
private fun SectionTitle(title: String, detail: String) {
    Text(title, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
    Note(detail)
    Spacer(Modifier.height(4.dp))
}

@Composable
private fun ChoiceChips(options: List<Pair<Int, String>>, selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { (value, label) ->
            FilterChip(
                selected = value == selected,
                onClick = { if (value != selected) onSelect(value) },
                label = { Text(label, fontSize = 12.sp) },
                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = LocalAccent.copy(alpha = 0.2f))
            )
        }
    }
}

@Composable
private fun ContextSizePicker(model: LocalLlmModel, onSelect: (Int) -> Unit) {
    SectionTitle(
        L.local.chatUi.contextWindow,
        L.local.chatUi.howMuchOfTheChatThe(model.name, short(model.max_context))
    )
    val options = (CONTEXT_SIZES.filter { it <= model.max_context } + listOfNotNull(model.max_context.takeIf { it in 1..32000 } )).distinct().sorted()
    ChoiceChips(options.map { it to short(it) }, model.context, onSelect)
}

/**
 * A sampling setting with a slider; "Default" leaves it to the model (its value from Google's model list is shown).
 */
@Composable
private fun SamplingRow(
    title: String,
    detail: String,
    value: Float?,
    modelDefault: Float?,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    format: (Float) -> String,
    onChange: (Float?) -> Unit
) {
    if (ai.antigem.ui.settings.components.inSettingsPage()) {
        SettingsSlider(title, value ?: range.start, range, steps,
            format = { if (value == null) L.common.default else format(it) },
            onChange = { onChange(it) }, onReset = if (value == null) null else ({ onChange(null) }),
            adjustment = (range.endInclusive - range.start) / (steps + 1))
        Note(detail)
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, modifier = Modifier.weight(1f))
        Text(
            if (value == null) L.local.chatUi.defaultValue((modelDefault?.let { " (${format(it)})" } ?: "")) else format(value),
            fontSize = 12.5.sp, color = if (value == null) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f) else LocalAccent
        )
        if (value != null) TextButton(onClick = { onChange(null) }) { Text(L.local.chatUi.reset, fontSize = 12.sp) }
    }
    Note(detail)
    Slider(
        value = (value ?: modelDefault ?: range.start).coerceIn(range),
        onValueChange = { onChange(it) },
        valueRange = range,
        steps = steps,
        colors = SliderDefaults.colors(thumbColor = LocalAccent, activeTrackColor = LocalAccent)
    )
}

@Composable
private fun SwitchRow(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    if (ai.antigem.ui.settings.components.inSettingsPage()) {
        ai.antigem.ui.settings.components.SettingsSwitch(title, checked, onChange, hint = detail)
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
            Note(detail)
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onChange, colors = SwitchDefaults.colors(checkedTrackColor = LocalAccent))
    }
}

/**
 * Every setting of the Local chat, explained. [model]: the open chat's model (its defaults and context size; null in
 * Settings, where the context size is set per model in the model list instead).
 */
@Composable
fun LocalChatSettingsPanel(prefs: LocalAgentPreferences, model: LocalLlmModel?, onContextSize: ((Int) -> Unit)? = null) {
    val s by prefs.settings.collectAsState()
    var draft by remember(s.systemPrompt) { mutableStateOf(s.systemPrompt) }
    val settingsPage = ai.antigem.ui.settings.components.inSettingsPage()
    AgentEditGuard(draft.trim() != s.systemPrompt) { draft = s.systemPrompt }
    var advanced by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    fun set(change: (LocalChatSettings) -> LocalChatSettings) = prefs.update(change)

    if (settingsPage) {
        ai.antigem.ui.settings.search.searchDependency(!s.autoCompact, "local.chatUi.autoCompact", L.local.chatUi.autoCompact) {
            it == "settings.agents.compactAt"
        }
        Text(L.local.chatUi.chatSettings, modifier = Modifier.searchableSetting(
            SettingsSection.LOCAL_DEFAULTS, L.local.chatUi.chatSettings, keywords = "system prompt reply length temperature compact"
        ), style = MaterialTheme.typography.titleMedium)
    }
    LocalGroup(settingsPage) {
        SearchableSetting(SettingsSection.LOCAL_DEFAULTS, L.local.chatUi.systemPrompt) {
            Column {
                // ---- what the model is told
                SectionTitle(L.local.chatUi.systemPrompt, L.local.chatUi.whatTheModelReadsBeforeEvery)
                OutlinedTextField(
                    value = draft, onValueChange = { draft = it },
                    modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 8, textStyle = MaterialTheme.typography.bodySmall
                )
                Row {
                    TextButton(modifier = Modifier.searchableSetting(SettingsSection.LOCAL_DEFAULTS, L.local.chatUi.save), enabled = draft.trim() != s.systemPrompt, onClick = { set { it.copy(systemPrompt = draft.trim()) } }) { Text(L.local.chatUi.save) }
                    TextButton(modifier = Modifier.searchableSetting(SettingsSection.LOCAL_DEFAULTS, L.local.chatUi.resetToDefault), enabled = s.systemPrompt != LocalChatSettings.DEFAULT_SYSTEM_PROMPT, onClick = {
                        set { it.copy(systemPrompt = LocalChatSettings.DEFAULT_SYSTEM_PROMPT) }
                    }) { Text(L.local.chatUi.resetToDefault) }
                }
            }
        }
    }
    LocalGroup(settingsPage) {
        SearchableSetting(SettingsSection.LOCAL_DEFAULTS, L.local.chatUi.replyLength) {
            Column {
                // ---- how much it holds and writes
                if (model != null && onContextSize != null) {
                    ContextSizePicker(model, onContextSize)
                    Spacer(Modifier.height(4.dp))
                }
                SectionTitle(L.local.chatUi.replyLength, L.local.chatUi.theLongestAnswerTheModelWrites)
                ChoiceChips(REPLY_SIZES.map { it to if (it == 0) L.local.chatUi.noLimit else short(it) }, s.maxOutput) { v -> set { it.copy(maxOutput = v) } }

                // ---- thinking and compaction
            }
        }
        SearchableSetting(SettingsSection.LOCAL_DEFAULTS, L.local.chatUi.thinking) {
            Column {
                if (model == null || model.thinking) {
                    SwitchRow(
                        L.local.chatUi.thinking,
                        L.local.chatUi.theModelReasonsStepByStep,
                        s.thinking
                    ) { v -> set { it.copy(thinking = v) } }
                }
            }
        }
    }
    LocalGroup(settingsPage) {
        SearchableSetting(SettingsSection.LOCAL_DEFAULTS, L.local.chatUi.autoCompact) {
            Column {
                SwitchRow(
                    L.local.chatUi.autoCompact,
                    L.local.chatUi.whenTheChatFillsCompactatpercentOf(s.compactAtPercent),
                    s.autoCompact
                ) { v -> set { it.copy(autoCompact = v) } }
            }
        }
        if (s.autoCompact && settingsPage) {
            SearchableSetting(SettingsSection.LOCAL_DEFAULTS, L.settings.agents.compactAt) {
                SettingsSlider(L.settings.agents.compactAt, s.compactAtPercent.toFloat(), 50f..95f, 8,
                    { "${it.toInt()}%" }, { v -> set { it.copy(compactAtPercent = v.toInt()) } }, adjustment = 5f)
            }
        } else if (s.autoCompact) {
            Slider(
                value = s.compactAtPercent.toFloat(),
                onValueChange = { v -> set { it.copy(compactAtPercent = v.toInt()) } },
                valueRange = 50f..95f, steps = 8,
                colors = SliderDefaults.colors(thumbColor = LocalAccent, activeTrackColor = LocalAccent)
            )
        }


    }
    LocalGroup(settingsPage) {
        val custom = s.temperature != null || s.topK != null || s.topP != null
        if (!settingsPage) Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { advanced = !advanced }.padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(L.local.chatUi.advancedWordChoice, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                Note(if (custom) L.local.chatUi.customTemperatureTopKOrTop else L.local.chatUi.temperatureTopKAndTopP)
            }
            androidx.compose.material3.Icon(
                if (advanced) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null,
                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
            )
        }
        if (settingsPage) Text(L.settings.agents.advanced, style = MaterialTheme.typography.titleMedium)
        if (settingsPage || advanced) {
            SearchableSetting(SettingsSection.LOCAL_DEFAULTS, L.local.chatUi.temperature) {
                Column {
                    SamplingRow(
                        L.local.chatUi.temperature,
                        L.local.chatUi.howRandomTheWordsAreLow,
                        s.temperature?.toFloat(), model?.temperature?.toFloat()?.takeIf { it > 0f }, 0f..2f, 39, { "%.2f".format(it) }
                    ) { v -> set { it.copy(temperature = v?.toDouble()) } }
                }
            }
            SearchableSetting(SettingsSection.LOCAL_DEFAULTS, L.settings.agents.topK) {
                Column {
                    SamplingRow(
                        L.settings.agents.topK,
                        L.local.chatUi.eachNextWordIsPickedFrom,
                        s.topK?.toFloat(), model?.top_k?.toFloat()?.takeIf { it > 0f }, 1f..100f, 98, { it.toInt().toString() }
                    ) { v -> set { it.copy(topK = v?.toInt()) } }
                }
            }
            SearchableSetting(SettingsSection.LOCAL_DEFAULTS, L.settings.agents.topP) {
                Column {
                    SamplingRow(
                        L.settings.agents.topP,
                        L.local.chatUi.eachNextWordIsPickedFrom2,
                        s.topP?.toFloat(), model?.top_p?.toFloat()?.takeIf { it > 0f }, 0.05f..1f, 18, { "%.2f".format(it) }
                    ) { v -> set { it.copy(topP = v?.toDouble()) } }
                }
            }
            Note(L.local.chatUi.aChangeHereStartsTheModels)
            if (custom || settingsPage) {
                TextButton(modifier = Modifier.searchableSetting(SettingsSection.LOCAL_DEFAULTS, L.local.chatUi.resetAllToTheModelsDefaults), enabled = custom, onClick = { set { it.copy(temperature = null, topK = null, topP = null) } }) { Text(L.local.chatUi.resetAllToTheModelsDefaults) }
            }
        }
    }
}

@Composable
private fun LocalGroup(settings: Boolean, content: @Composable () -> Unit) {
    if (settings) ClaudeCard { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { content() } }
    else Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
}

/** What a model reads, in a few words ("Text, images"); audio is not used by the app yet. */
fun localModelInputs(m: LocalLlmModel): String =
    if (m.images) L.local.chatUi.readsTextAndImagesValue((if (m.audio) L.local.chatUi.audioNotInTheAppYet else "")) else L.local.chatUi.textOnly

/** The model picker of a Local chat: the downloaded models, what each reads, and which one is in memory. */
@Composable
fun LocalModelPicker(backend: LocalChatBackend, onDismiss: () -> Unit) {
    val confirmChoice = ai.antigem.ui.components.rememberChatConfirmation()
    val models by backend.availableModels.collectAsState()
    val selected by backend.selectedModelId.collectAsState()
    val isRunning by backend.isStreaming.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    val status by backend.status.collectAsState()
    val engine by LocalLlmEngine.state.collectAsState()
    LaunchedEffect(Unit) { backend.refreshModels() }
    val search = rememberTextFieldState()
    val term = search.text.toString().trim()
    val shown = models.filter { term.isEmpty() || it.displayName.contains(term, true) || it.id.contains(term, true) }
    ModelPickerPanel(
        agent = AgentKind.LOCAL, search = search,
        detail = L.models.quotaGroupUi.countModels(models.size),
        onRefresh = { backend.refreshModels() }
    ) {
        ModelResults(shown.indexOfFirst { it.id == selected }, term, "", null) {
            if (models.isEmpty()) item { Note(L.local.chatUi.noModelDownloadedYet) }
            else if (shown.isEmpty()) item { NoModelMatches() }
            items(shown, key = { it.id }) { m ->
                val info = status?.models?.firstOrNull { it.id == m.id }
                PickerOption(
                    title = m.displayName,
                    description = listOfNotNull(
                        info?.let { localModelInputs(it) },
                        info?.let { L.local.chatUi.contextShort(short(it.context)) },
                        when (m.displayName) {
                            engine.loading -> L.local.chatUi.loading
                            engine.loadedModel -> L.local.chatUi.inMemory
                            else -> null
                        }
                    ).joinToString(" · "),
                    color = LocalAccent,
                    selected = m.id == selected,
                    icon = Icons.Outlined.Memory,
                    onClick = {
                        if (isRunning) {
                            android.widget.Toast.makeText(
                                context,
                                L.models.modelSelectorBottom.waitForReply,
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            backend.selectModel(m.id)
                            confirmChoice()
                            onDismiss()
                        }
                    }
                )
            }
        }
    }
}

@Composable
internal fun LocalAgentSettingsScreen(section: SettingsSection, open: (SettingsSection) -> Unit, refresh: () -> Unit) {
    val context = LocalContext.current
    ai.antigem.ui.settings.agents.AgentColumn {
        if (section == SettingsSection.LOCAL_DEFAULTS) {
            val prefs = remember(context) { LocalAgentPreferences.get(context) }
            LocalChatSettingsPanel(prefs, model = null)
        } else LocalModelsPage(section == SettingsSection.LOCAL_RUNTIME, open, refresh)
    }
}

// ChatScreen's content lambdas already hold as many values as the JVM allows (255): one more captured local there
// breaks the app at runtime (a NullPointerException in a generated lambda). So ChatScreen reaches the Local agent
// through these, which read the app's one ChatViewModel and capture nothing.

/** The chat on screen is an on-device chat. */
@Composable
fun isLocalChatOnScreen(): Boolean =
    ai.antigem.ui.chat.ChatViewModelHolder.peek()?.activeAgent?.collectAsState()?.value == AgentKind.LOCAL

/** Where the Local agent stands (downloads, server), for the chat screen. */
@Composable
fun localStateOnScreen(): ai.antigem.data.agent.local.LocalState =
    ai.antigem.ui.chat.ChatViewModelHolder.peek()?.localBackend?.state?.collectAsState()?.value
        ?: ai.antigem.data.agent.local.LocalState.CHECKING

/** The Local chat's controls strip, for the chat screen. */
@Composable
fun LocalControlsStripOnScreen() {
    ai.antigem.ui.chat.ChatViewModelHolder.peek()?.localBackend?.let { LocalControlsStrip(it) }
}
