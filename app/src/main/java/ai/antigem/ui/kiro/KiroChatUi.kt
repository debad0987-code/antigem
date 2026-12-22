package ai.antigem.ui.kiro

import ai.antigem.data.agent.kiro.KiroChatBackend
import ai.antigem.data.agent.kiro.KiroPending
import ai.antigem.data.agent.kiro.KiroState
import ai.antigem.data.agent.kiro.KiroTranscript
import ai.antigem.data.agent.opencode.a
import ai.antigem.data.agent.opencode.obj
import ai.antigem.data.agent.opencode.str
import ai.antigem.domain.model.AgentKind
import ai.antigem.domain.model.AiModel
import ai.antigem.domain.model.ChatMessage
import ai.antigem.domain.model.ToolCall
import ai.antigem.domain.model.ToolType
import ai.antigem.i18n.L
import ai.antigem.ui.agents.AgentSetupPrompt
import ai.antigem.ui.agents.AgentSheetHeader
import ai.antigem.ui.agents.AgentStatusEntry
import ai.antigem.ui.agents.ApprovalChoice
import ai.antigem.ui.agents.ApprovalItem
import ai.antigem.ui.claude.ControlChip
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DataUsage
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.serialization.json.JsonObject

/**
 * Kiro's permission requests as approval-panel items: allow once, allow always (the same tool in this chat) or deny
 * with an optional note that Kiro gets as the next message.
 */
fun kiroApprovalItems(pending: List<KiroPending>, backend: KiroChatBackend, messages: List<ChatMessage>): List<ApprovalItem> =
    pending.map { p ->
        val raw = p.toolCall?.o2("rawInput") ?: JsonObject(emptyMap())
        val tool = p.callId?.let { KiroTranscript.safeId(it) }?.let { id ->
            messages.asReversed().firstNotNullOfOrNull { m -> m.toolCalls.firstOrNull { it.id == id } }
        }
        val type = tool?.toolType ?: typeOfRaw(raw)
        val (icon, title) = kiroApprovalTitle(type, tool)
        val command = tool?.command ?: raw.str("command").orEmpty()
        val label = tool?.name?.takeIf { it.isNotBlank() }
            ?: p.toolName.substringBefore(':').trim().takeIf { it.isNotBlank() }
            ?: L.kiro.chatUi.thisTool
        ApprovalItem(
            key = p.key,
            agent = AgentKind.KIRO,
            icon = icon,
            title = title,
            subtitle = tool?.name?.takeIf { it.isNotBlank() },
            target = tool?.filePath,
            preview = when (type) {
                ToolType.BASH -> command.takeIf { it.isNotBlank() }?.let { "$ $it" }
                ToolType.EDIT_FILE -> tool?.output?.takeIf { it.isNotBlank() }?.lines()?.take(40)?.joinToString("\n")
                else -> command.takeIf { it.isNotBlank() && it != tool?.filePath }
            },
            reason = raw.str("__tool_use_purpose")?.takeIf { it.isNotBlank() },
            primary = ApprovalChoice(L.kiro.chatUi.allowOnce) { backend.approve(p.key) },
            always = listOf(ApprovalChoice(L.kiro.chatUi.alwaysAllow(label), L.kiro.chatUi.asksAgainInOtherChats) { backend.allowAlways(p.key) }),
            denyPlaceholder = L.kiro.chatUi.tellKiroWhatToDo,
            onDeny = { backend.deny(p.key, it) }
        )
    }

private fun JsonObject?.o2(key: String): JsonObject? = this?.get(key) as? JsonObject

private fun typeOfRaw(raw: JsonObject): ToolType = when {
    raw.str("command") != null && raw.str("command") != "create" && raw.str("command") != "edit" -> ToolType.BASH
    raw.a("operations") != null || raw.str("content") != null -> ToolType.EDIT_FILE
    raw.str("url") != null -> ToolType.READ_URL
    raw.str("query") != null || raw.str("pattern") != null -> ToolType.SEARCH_WEB
    raw.str("server") != null -> ToolType.MCP
    else -> ToolType.UNKNOWN
}

/** Icon and title of an approval for a Kiro tool of [type]. */
private fun kiroApprovalTitle(type: ToolType, tool: ToolCall?): Pair<ImageVector, String> = when (type) {
    ToolType.BASH -> Icons.Outlined.Terminal to L.kiro.chatUi.runACommand
    ToolType.EDIT_FILE -> Icons.Outlined.EditNote to if (tool?.createdFile == true) L.kiro.chatUi.createAFile else L.kiro.chatUi.changeAFile
    ToolType.VIEW_FILE -> Icons.Outlined.Search to L.kiro.chatUi.readAFile
    ToolType.GREP_SEARCH, ToolType.FIND, ToolType.LIST_DIR -> Icons.Outlined.Search to L.kiro.chatUi.searchFiles
    ToolType.READ_URL, ToolType.SEARCH_WEB -> Icons.Outlined.Language to L.kiro.chatUi.useTheWeb
    ToolType.MCP -> Icons.Outlined.Hub to L.kiro.chatUi.useAnMcpTool
    else -> Icons.Outlined.Shield to L.kiro.chatUi.allowThis
}

/**
 * Kiro chat controls above the input: the model and how full the context window is. (Kiro's slash commands in the
 * "/" menu are the app's own: /model, /settings, /new.)
 */
@Composable
fun KiroControlsStrip(backend: KiroChatBackend) {
    val model by backend.selectedModelId.collectAsState()
    val context by backend.contextUsage.collectAsState()
    val state by backend.state.collectAsState()
    var modelSheet by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            ControlChip(
                text = "${L.kiro.chatUi.model}: ${backend.modelLabel(model)}",
                icon = Icons.Outlined.Psychology,
                color = ai.antigem.ui.components.KiroAccent,
                highlighted = true,
                onClick = { modelSheet = true }
            )
            context?.let { percent ->
                ControlChip(
                    text = "${L.kiro.chatUi.context} $percent%",
                    icon = Icons.Outlined.DataUsage,
                    color = if (percent >= 80) ai.antigem.theme.AppColors.warning else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f),
                    highlighted = percent >= 80
                )
            }
            if (state != KiroState.READY) ControlChip(
                text = "${L.kiro.chatUi.status}: ${state.label}",
                icon = Icons.Outlined.Info,
                color = MaterialTheme.colorScheme.error,
                onClick = { openKiroSettings(null) }
            )
            ai.antigem.ui.chat.PromptsChip()
        }
    }
    if (modelSheet) KiroModelPicker(backend) { modelSheet = false }
}

/** Kiro's model picker: the models the running Kiro reports (its list as of CLI 3.13 until then). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KiroModelPicker(backend: KiroChatBackend, onDismiss: () -> Unit) {
    val models by backend.availableModels.collectAsState()
    val selected by backend.selectedModelId.collectAsState()
    val isRunning by backend.isCurrentChatActivelyRunning.collectAsState()
    val context = LocalContext.current
    val refreshing by backend.isRefreshingModels.collectAsState()
    val error by backend.modelsError.collectAsState()
    var query by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { backend.refreshModels() }
    val shown = remember(models, query) {
        models.filter { m ->
            query.isBlank() || m.displayName.contains(query, true) || m.id.contains(query, true) || m.description.contains(query, true)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.background,
        tonalElevation = 0.dp,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(bottom = 16.dp).navigationBarsPadding()) {
            AgentSheetHeader(
                AgentKind.KIRO,
                title = L.dsh.chatUi.selectModel,
                detail = if (models.isNotEmpty()) L.models.quotaGroupUi.countModels(models.size) else null,
                refreshing = refreshing,
                onRefresh = { backend.refreshModels() }
            )
            Spacer(Modifier.height(10.dp))
            if (models.size > 8) {
                OutlinedTextField(
                    value = query, onValueChange = { query = it }, singleLine = true,
                    leadingIcon = { Icon(Icons.Outlined.Search, null) }, placeholder = { Text(L.dsh.chatUi.searchModels) },
                    shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
            }
            error?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error, maxLines = 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(vertical = 6.dp)) }
            if (models.isEmpty() && !refreshing) Text(
                L.chat.screen.noModels,
                fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp)
            )
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 520.dp)) {
                items(shown, key = { it.id }) { m ->
                    KiroModelRow(m, m.id == selected) {
                        if (isRunning) {
                            android.widget.Toast.makeText(
                                context,
                                "Wait for the reply to finish or stop it to switch models",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            backend.selectModel(m.id)
                            onDismiss()
                        }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            TextButton(onClick = { onDismiss(); openKiroSettings(KiroSettingsPage.ACCOUNT) }) {
                Icon(Icons.Outlined.Settings, null, Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(L.agent.kiroChatBackend.settingsAndAccount)
            }
        }
    }
}

@Composable
private fun KiroModelRow(m: AiModel, isOn: Boolean, onPick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (isOn) ai.antigem.ui.components.KiroAccent.copy(alpha = 0.1f) else MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, if (isOn) ai.antigem.ui.components.KiroAccent.copy(alpha = 0.6f) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)),
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(14.dp)).selectable(selected = isOn, role = Role.RadioButton, onClick = onPick)
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(m.displayName, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                m.description.takeIf { it.isNotBlank() }?.let {
                    Text(it, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (isOn) {
                Spacer(Modifier.width(6.dp))
                Icon(Icons.Outlined.Check, null, tint = ai.antigem.ui.components.KiroAccent, modifier = Modifier.size(20.dp))
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------------
// ChatScreen's content lambdas already hold as many values as the JVM allows (255): one more captured local there
// breaks the app at runtime. So ChatScreen reaches Kiro through these, which read the app's one ChatViewModel (or
// app-wide state) and capture nothing.

/** What ChatScreen asks of the settings dialog for Kiro (the page to open on). */
object KiroScreen {
    /** The Kiro page Settings opens on next (null: its page list). */
    var settingsPage by mutableStateOf<KiroSettingsPage?>(null)
}

/** Opens Settings → Kiro ([page]: one of its pages). */
fun openKiroSettings(page: KiroSettingsPage? = null) {
    KiroScreen.settingsPage = page
    ai.antigem.ui.chat.ChatViewModelHolder.peek()?.requestSettingsSection(
        (if (page != null) ai.antigem.ui.settings.SettingsSection.KIRO_PAGE else ai.antigem.ui.settings.SettingsSection.KIRO).name
    )
}

/** The chat on screen is a Kiro chat. */
@Composable
fun isKiroChatOnScreen(): Boolean =
    ai.antigem.ui.chat.ChatViewModelHolder.peek()?.activeAgent?.collectAsState()?.value == AgentKind.KIRO

/** The same, outside composition (a click or send handler). */
fun kiroChatOnScreenNow(): Boolean =
    ai.antigem.ui.chat.ChatViewModelHolder.peek()?.currentConversation?.value?.agent == AgentKind.KIRO

/** Where Kiro stands (installed, signed in, server), for the chat screen. */
@Composable
fun kiroStateOnScreen(): KiroState =
    ai.antigem.ui.chat.ChatViewModelHolder.peek()?.kiroBackend?.state?.collectAsState()?.value ?: KiroState.CHECKING

/** The Kiro chat's controls strip, for the chat screen. */
@Composable
fun KiroControlsStripOnScreen() {
    ai.antigem.ui.chat.ChatViewModelHolder.peek()?.kiroBackend?.let { KiroControlsStrip(it) }
}

/** Kiro's model picker, for the chat screen. */
@Composable
fun KiroModelPickerOnScreen(onDismiss: () -> Unit) {
    val b = ai.antigem.ui.chat.ChatViewModelHolder.peek()?.kiroBackend ?: return
    KiroModelPicker(b, onDismiss = onDismiss)
}

/**
 * A Kiro "/" command of the app ("/model", "/settings", "/new") typed or picked in a Kiro chat: done here.
 * [openModelPicker] shows the model menu. False when [text] is not one (or the chat on screen is not Kiro's).
 */
fun runKiroAppCommand(text: String, openModelPicker: () -> Unit): Boolean {
    if (!kiroChatOnScreenNow()) return false
    val vm = ai.antigem.ui.chat.ChatViewModelHolder.peek() ?: return false
    val cmd = vm.kiroBackend.appCommand(text) ?: return false
    when (cmd) {
        KiroChatBackend.AppCommand.MODEL_PICKER -> openModelPicker()
        KiroChatBackend.AppCommand.SETTINGS -> openKiroSettings(null)
        KiroChatBackend.AppCommand.NEW_CHAT -> vm.startNewChat(AgentKind.KIRO)
    }
    return true
}

/** The setup card a fresh Kiro chat shows while Kiro can't be used (not installed, not signed in, server off…). */
@Composable
fun KiroSetupPromptOnScreen(entry: AgentStatusEntry?, onServerLogs: () -> Unit) {
    val state = kiroStateOnScreen()
    AgentSetupPrompt(
        agent = AgentKind.KIRO,
        title = when (state) {
            KiroState.CHECKING -> L.kiro.chatUi.startingKiro
            KiroState.NOT_INSTALLED -> L.kiro.chatUi.kiroIsNotInstalled
            KiroState.NOT_LOGGED_IN -> L.kiro.chatUi.signInToKiro
            else -> L.kiro.chatUi.kiroIsUnavailable
        },
        message = if (state == KiroState.CHECKING) L.kiro.chatUi.waitingForTheServerToCome else entry?.detail ?: state.label,
        statusColor = entry?.color,
        actionLabel = entry?.action?.label,
        onAction = { entry?.action?.onClick?.invoke() },
        secondaryLabel = if (state == KiroState.CHECKING) null else L.kiro.chatUi.serverLogs,
        onSecondary = onServerLogs
    )
}
