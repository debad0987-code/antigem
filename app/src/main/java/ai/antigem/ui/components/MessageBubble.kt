package ai.antigem.ui.components

import ai.antigem.data.clipboard.SafeClipboard
import ai.antigem.theme.ChatType
import ai.antigem.ui.components.feedselect.isInFeedSelection
import ai.antigem.ui.components.feedselect.rememberFeedText
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DataObject
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import coil.compose.AsyncImage
import android.net.Uri
import android.content.Intent
import java.io.File
import ai.antigem.data.remote.HubMediaResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ai.antigem.domain.model.ChatMessage
import ai.antigem.domain.model.MessageRole
import ai.antigem.theme.ClaudeTerracotta
import ai.antigem.theme.GeminiBlue
import androidx.compose.material.icons.rounded.HeadsetMic
import kotlinx.coroutines.delay
import java.util.Locale
import ai.antigem.i18n.L

@Composable
fun MessageBubble(
    message: ChatMessage,
    modelId: String = "gemini",
    isDevModeEnabled: Boolean = false,
    onEdit: (ChatMessage) -> Unit = {},
    onRetry: (ChatMessage) -> Unit = {},
    onApproveTool: ((ai.antigem.domain.model.ToolCall, String) -> Unit)? = null,
    onRejectTool: ((ai.antigem.domain.model.ToolCall, String) -> Unit)? = null,
    onTerminateTool: ((ai.antigem.domain.model.ToolCall, String) -> Unit)? = null,
    onSubmitChoices: ((ai.antigem.domain.model.ToolCall, String, List<ai.antigem.data.remote.dto.AskQuestionResponseItemDto>, String) -> Unit)? = null,
    onSkipChoices: ((ai.antigem.domain.model.ToolCall, String, List<ai.antigem.data.remote.dto.AskQuestionResponseItemDto>) -> Unit)? = null,
    onUpdateSummary: ((String) -> Unit)? = null,
    onDeleteSummary: (() -> Unit)? = null,
    onViewRawPayload: ((String) -> Unit)? = null,
    onShowArtifacts: (() -> Unit)? = null,
    artifactsCount: Int = 0,
    summarizingModelName: String = "AI",
    pendingQueuedUserMessage: String? = null,
    /** The token, cache and time stats under the reply (Settings → Appearance). */
    showStats: Boolean = true,
    modifier: Modifier = Modifier
) {
    val copyText = ai.antigem.ui.components.rememberChatCopy()
    val context = LocalContext.current

    if (message.role == MessageRole.SUMMARY) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 6.dp)
        ) {
            if (message.isStreaming) {
                LiveSummarizingCard(
                    modelName = summarizingModelName,
                    pendingQueuedMessage = pendingQueuedUserMessage
                )
            } else {
                ActiveContextSummaryCard(
                    summaryText = message.content,
                    onEditSummary = onUpdateSummary?.let { cb -> { text: String -> cb(text) } },
                    onDeleteSummary = onDeleteSummary
                )
            }
        }
        return
    }

    val isUser = message.role == MessageRole.USER
    val inChat = ai.antigem.theme.LocalChatType.current != null
    var showUserActions by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                start = if (inChat) 20.dp else 16.dp,
                end = if (inChat) 20.dp else 16.dp,
                top = if (isUser) 20.dp else 4.dp,
                bottom = if (isUser || inChat) 6.dp else 10.dp
            ),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
    ) {
        val hasActiveRunningTool = message.toolCalls.any { it.status == "RUNNING" || it.status == "PENDING_APPROVAL" || it.status == "AWAITING_CHOICE" }

        // Thinking block (for assistant responses)
        val thoughtText = message.thoughtText
        if (!isUser && !thoughtText.isNullOrEmpty()) {
            ThinkingAccordion(
                thoughtText = thoughtText,
                durationMs = message.thoughtDurationMs,
                isStreaming = message.isStreaming && !hasActiveRunningTool
            )
            Spacer(modifier = Modifier.height(4.dp))
        }

        // Context Compaction / Summary Banner (if this turn contains a summary)
        val summary = message.contextSummary
        if (!summary.isNullOrBlank() && summary != "null") {
            ContextSummaryCheckpointBanner(summaryText = summary)
        }

        // Message Content Bubble
        if (isUser) {
            Column(horizontalAlignment = Alignment.End) {
                Box(
                    modifier = Modifier
                        .widthIn(max = 320.dp)
                        .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 5.dp))
                        .background(ai.antigem.theme.AppColors.userBubble)
                        // TalkBack: the actions under the bubble are also in its actions menu (no need to open the row).
                        // A heading: TalkBack's heading navigation jumps prompt to prompt in a long chat (the reply follows each)
                        .semantics {
                            heading()
                            customActions = buildList {
                                add(CustomAccessibilityAction(L.common.copy) {
                                    if (copyText("Copied Prompt", message.content)) Toast.makeText(context, L.components.messageBubble.copiedPrompt, Toast.LENGTH_SHORT).show()
                                    true
                                })
                                add(CustomAccessibilityAction(L.components.messageBubble.editPrompt) { onEdit(message); true })
                                add(CustomAccessibilityAction(L.components.messageBubble.retryPrompt) { onRetry(message); true })
                                val payload = message.rawContent ?: message.rawPayload
                                if (!payload.isNullOrBlank()) {
                                    add(CustomAccessibilityAction(L.components.messageBubble.viewRawRequestPayload) { onViewRawPayload?.invoke(payload); true })
                                }
                            }
                        }
                        .clickable(onClickLabel = if (showUserActions) L.components.a11y.hideMessageActions else L.components.a11y.showMessageActions) { showUserActions = !showUserActions }
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    val userFeed = rememberFeedText(0L)
                    val userText: @Composable () -> Unit = {
                        Text(
                            text = message.content,
                            style = ChatType.user,
                            color = MaterialTheme.colorScheme.onSurface,
                            onTextLayout = { userFeed?.onTextLayout?.invoke(it) },
                            modifier = userFeed?.modifier ?: Modifier
                        )
                    }
                    if (isInFeedSelection()) userText() else SelectionContainer { userText() }
                }

                // Action icons shown on tap/press below sent user message
                AnimatedVisibility(
                    visible = showUserActions,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    Row(
                        modifier = Modifier.padding(top = 4.dp, end = 2.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Copy Prompt
                        IconButton(
                            onClick = {
                                if (copyText("Copied Prompt", message.content)) Toast.makeText(context, L.components.messageBubble.copiedPrompt, Toast.LENGTH_SHORT).show()
                                showUserActions = false
                            },
                            modifier = Modifier.a11yMinTouchTarget(LocalTalkBackOn.current).size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ContentCopy,
                                contentDescription = L.common.copy,
                                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                                modifier = Modifier.size(15.dp)
                            )
                        }

                        Spacer(modifier = Modifier.width(4.dp))

                        // Edit Prompt
                        IconButton(
                            onClick = {
                                onEdit(message)
                                showUserActions = false
                            },
                            modifier = Modifier.a11yMinTouchTarget(LocalTalkBackOn.current).size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Edit,
                                contentDescription = L.components.messageBubble.editPrompt,
                                tint = ClaudeTerracotta,
                                modifier = Modifier.size(15.dp)
                            )
                        }

                        Spacer(modifier = Modifier.width(4.dp))

                        // Retry Prompt
                        IconButton(
                            onClick = {
                                onRetry(message)
                                showUserActions = false
                            },
                            modifier = Modifier.a11yMinTouchTarget(LocalTalkBackOn.current).size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription = L.components.messageBubble.retryPrompt,
                                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                                modifier = Modifier.size(16.dp)
                            )
                        }

                        val payloadToShow = message.rawContent ?: message.rawPayload
                        if (!payloadToShow.isNullOrBlank()) {
                            Spacer(modifier = Modifier.width(4.dp))
                            IconButton(
                                onClick = {
                                    onViewRawPayload?.invoke(payloadToShow)
                                    showUserActions = false
                                },
                                modifier = Modifier.a11yMinTouchTarget(LocalTalkBackOn.current).size(28.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.DataObject,
                                    contentDescription = L.components.messageBubble.viewRawRequestPayload,
                                    tint = ai.antigem.theme.AppColors.accentTeal,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }
        } else {
            // Assistant response
            Column(modifier = Modifier.fillMaxWidth()) {
                if (message.content.isNotEmpty() || message.toolCalls.isNotEmpty()) {
                    val body: @Composable () -> Unit = {
                        MarkdownContent(
                            content = message.content,
                            toolCalls = message.toolCalls,
                            onApproveTool = if (onApproveTool != null) { toolCall -> onApproveTool(toolCall, message.id) } else null,
                            onRejectTool = if (onRejectTool != null) { toolCall -> onRejectTool(toolCall, message.id) } else null,
                            onTerminateTool = if (onTerminateTool != null) { toolCall -> onTerminateTool(toolCall, message.id) } else null,
                            onSubmitChoices = if (onSubmitChoices != null) { toolCall, responses, summary -> onSubmitChoices(toolCall, message.id, responses, summary) } else null,
                            onSkipChoices = if (onSkipChoices != null) { toolCall, responses -> onSkipChoices(toolCall, message.id, responses) } else null
                        )
                    }
                    if (isInFeedSelection()) body() else SelectionContainer { body() }

                } else if (message.isStreaming && !hasActiveRunningTool && message.content.isEmpty() && message.thoughtText.isNullOrEmpty() && message.toolCalls.isEmpty()) {
                    ModelTypingIndicator(modelId = modelId)
                }

                // Token Telemetry and Action Icons (Copy, Retry, Raw Payload, Artifacts)
                if (!message.isStreaming && message.content.isNotEmpty()) {
                    val copyReply = rememberAssistantReplyCopy(message.content)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp)
                    ) {
                        // Token & Cache Telemetry Badge (Displayed just above action icons)
                        val usage = message.tokenUsage
                        if (showStats && usage != null) {
                            val payloadToShow = message.rawContent ?: message.rawPayload
                            TokenUsageTelemetryPill(
                                messageId = message.id, usage = usage, modelId = message.modelId,
                                onViewPayload = if (!payloadToShow.isNullOrBlank() && onViewRawPayload != null) {
                                    { onViewRawPayload(payloadToShow) }
                                } else null
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.Start,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = copyReply,
                                modifier = Modifier.a11yMinTouchTarget(LocalTalkBackOn.current).size(28.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.ContentCopy,
                                    contentDescription = L.components.messageBubble.copyMessage,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(15.dp)
                                )
                            }

                            Spacer(modifier = Modifier.width(4.dp))

                            MessageReadAloudControls(
                                messageId = message.id,
                                content = message.content
                            )

                            Spacer(modifier = Modifier.width(4.dp))

                            IconButton(
                                onClick = { onRetry(message) },
                                modifier = Modifier.a11yMinTouchTarget(LocalTalkBackOn.current).size(28.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Refresh,
                                    contentDescription = L.components.messageBubble.regenerateResponse,
                                    tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f),
                                    modifier = Modifier.size(16.dp)
                                )
                            }

                            val payloadToShow = message.rawContent ?: message.rawPayload
                            if (!payloadToShow.isNullOrBlank()) {
                                Spacer(modifier = Modifier.width(4.dp))
                                IconButton(
                                    onClick = { onViewRawPayload?.invoke(payloadToShow) },
                                    modifier = Modifier.a11yMinTouchTarget(LocalTalkBackOn.current).size(28.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.DataObject,
                                        contentDescription = L.components.messageBubble.viewRawRequestPayload,
                                        tint = ai.antigem.theme.AppColors.accentTeal,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }

                            if (onShowArtifacts != null && artifactsCount > 0) {
                                Spacer(modifier = Modifier.width(4.dp))
                                IconButton(
                                    onClick = onShowArtifacts,
                                    modifier = Modifier.a11yMinTouchTarget(LocalTalkBackOn.current).size(28.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Layers,
                                        contentDescription = L.components.a11y.viewArtifacts(artifactsCount),
                                        tint = ClaudeTerracotta,
                                        modifier = Modifier.size(16.dp)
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

@Composable
fun UserMessageBubble(
    message: ChatMessage,
    isLastUserMessage: Boolean = false,
    isDevModeEnabled: Boolean = false,
    onEdit: (ChatMessage) -> Unit = {},
    onRetry: (ChatMessage) -> Unit = {},
    onViewRawPayload: ((String) -> Unit)? = null,
    /** false in a read-only chat: no "undo and edit". */
    canEdit: Boolean = true,
    /** The project checkpoint saved right before this message (Settings → Project checkpoints), if any. */
    checkpoint: ai.antigem.data.checkpoint.CheckpointSummary? = null,
    /** Opens "go back to before this message" (files and/or chat). */
    onRestoreCheckpoint: ((ChatMessage) -> Unit)? = null,
    modifier: Modifier = Modifier,
    editing: Boolean = false,
    canRetry: Boolean = false
) {
    val copyText = ai.antigem.ui.components.rememberChatCopy()
    val context = LocalContext.current
    var showUserActions by remember(message.id) { mutableStateOf(false) }
    var previewImageUrl by remember { mutableStateOf<String?>(null) }
    // the prompt as it was sent, hidden parts included (for debugging)
    var showFullPrompt by remember { mutableStateOf(false) }
    // how many hidden blocks AntiGem added to this prompt (memory, app context, an expanded command)
    // (a plain search, no regex: a prompt with its context can be long, and this runs each time the bubble comes
    // back on screen)
    val contextBlocks = remember(message.sentContent) { message.sentContent?.let { countContextBlocks(it) } ?: 0 }
    if (showFullPrompt) {
        FullPromptDialog(prompt = fullPromptOf(message), attachmentCount = message.attachments.size, onDismiss = { showFullPrompt = false })
    }

    if (previewImageUrl != null) {
        FullScreenImageDialog(
            imageUrl = previewImageUrl!!,
            title = L.components.messageBubble.imagePreview,
            onDismiss = { previewImageUrl = null }
        )
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 6.dp),
        horizontalAlignment = Alignment.End
    ) {
        val summary = message.contextSummary
        if (!summary.isNullOrBlank() && summary != "null") {
            ContextSummaryCheckpointBanner(summaryText = summary)
        }

        // After "Show less" on a message taller than the screen, the list would otherwise be left
        // scrolled past it, so collapsing looks like it did nothing
        val bubbleBringIntoView = remember { BringIntoViewRequester() }
        var collapseRequests by remember { mutableIntStateOf(0) }
        LaunchedEffect(collapseRequests) {
            if (collapseRequests > 0) {
                withFrameNanos { }
                bubbleBringIntoView.bringIntoView()
            }
        }

        val displayContent = message.content
        val hasText = remember(displayContent, message.attachments) {
            displayContent.isNotBlank() && !(message.attachments.any { it.isAudio } &&
                displayContent.trim() in setOf("Voice note", "Voice message"))
        }
        val bubble = RoundedCornerShape(22.dp, 22.dp, 4.dp, 22.dp)
        val maxWidth = if (LocalConfiguration.current.screenWidthDp >= 600) 520.dp else 316.dp
        // Tap opens actions. Long press is exclusively owned by FeedSelectionLayer.
        val actions = Modifier
                // TalkBack: the actions under the bubble are also in its actions menu (no need to open the row).
                // A heading: TalkBack's heading navigation jumps prompt to prompt in a long chat (the reply follows each)
                .semantics {
                    heading()
                    customActions = buildList {
                        add(CustomAccessibilityAction(L.common.copy) {
                            if (copyText("Copied Prompt", message.content)) Toast.makeText(context, L.components.messageBubble.copiedPrompt, Toast.LENGTH_SHORT).show()
                            true
                        })
                        add(CustomAccessibilityAction(L.components.messageBubble.viewFullPrompt) { showFullPrompt = true; true })
                        if (canRetry) add(CustomAccessibilityAction(L.components.messageBubble.retryPrompt) { onRetry(message); true })
                        if (canEdit) add(CustomAccessibilityAction(L.components.messageBubble.undoAndEditPrompt) { onEdit(message); true })
                        if (checkpoint != null && onRestoreCheckpoint != null) {
                            add(CustomAccessibilityAction(L.components.messageBubble.restoreToBeforeThisMessage) { onRestoreCheckpoint(message); true })
                        }
                        val payload = message.rawContent ?: message.rawPayload
                        if (isDevModeEnabled && !payload.isNullOrBlank()) {
                            add(CustomAccessibilityAction(L.components.messageBubble.viewRawRequestPayload) { onViewRawPayload?.invoke(payload); true })
                        }
                    }
                }
                .clickable(onClickLabel = if (showUserActions) L.components.a11y.hideMessageActions else L.components.a11y.showMessageActions) { showUserActions = !showUserActions }
        Column(
            modifier = Modifier.widthIn(max = maxWidth).bringIntoViewRequester(bubbleBringIntoView)
                .then(if (editing && !hasText && !message.viaVoice)
                    Modifier.border(1.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(16.dp)) else Modifier),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // 1. Audio attachments player
            val audioAtts = remember(message.attachments) { message.attachments.filter { it.isAudio } }
            for (att in audioAtts) {
                ChatAudioPlayer(attachment = att)
            }

            // 2. Image attachments preview
            val imageAtts = remember(message.attachments) {
                message.attachments.filter {
                    // an image sent only by path (too big to shrink, TIFF, …) is a file card that opens it
                    !(it.reference && it.base64.isNullOrBlank()) && (
                        it.isImage || it.name.endsWith(".jpg", true) || it.name.endsWith(".png", true) ||
                            it.name.endsWith(".jpeg", true) || it.name.endsWith(".webp", true) ||
                            it.name.endsWith(".gif", true) || it.mimeType?.startsWith("image/") == true
                    )
                }
            }
            if (imageAtts.isNotEmpty()) {
                UserMessageImagesGrid(
                    attachments = imageAtts,
                    onImageClick = { previewImageUrl = it }
                )
            }

            // 3. Document / other attachments
            val docAtts = remember(message.attachments, imageAtts) {
                message.attachments.filter { !it.isAudio && !imageAtts.contains(it) }
            }
            if (docAtts.isNotEmpty()) {
                for (doc in docAtts) {
                    UserMessageDocumentItem(attachment = doc)
                }
            }

            if (hasText || message.viaVoice) {
                Column(
                    modifier = Modifier.clip(bubble).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .then(if (editing) Modifier.border(1.dp, MaterialTheme.colorScheme.primary, bubble) else Modifier)
                        .then(actions)
                        .padding(horizontal = 16.dp, vertical = 10.5.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    // a request said in an Antigravity voice call (the bubble shows what was said, not the call's prompt)
                    if (message.viaVoice) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.HeadsetMic,
                                contentDescription = null,
                                tint = GeminiBlue,
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(modifier = Modifier.width(2.dp))
                            Text(L.common.voice, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = GeminiBlue)
                        }
                    }

                    // 4. Text content (if not just placeholder "Voice note")
                    val lineCount = remember(displayContent) { displayContent.lines().size }
                    // Keyed on the message so an edited/resent prompt always starts collapsed
                    var isTextExpanded by remember(message.id, displayContent) { mutableStateOf(false) }
                    // Measured, not guessed: wrapped lines count too, and short text never gets the toggle. Read in the same
                    // layout pass that measures the text (see the Layout below): the bubble has its final height in its first
                    // frame (a toggle added a frame later made the chat jump when it opened or a long prompt came into view)
                    val textOverflows = remember(message.id, displayContent) { booleanArrayOf(false) }

                    // Slash commands that expanded (plugins, custom commands) stand out from the typed text
                    val linkColor = MaterialTheme.colorScheme.primary
                    val styledContent = remember(displayContent, linkColor, ClaudeTerracotta) {
                        val ranges = ai.antigem.data.remote.PromptExpansion.commandRanges(displayContent)
                        androidx.compose.ui.text.buildAnnotatedString {
                            append(displayContent)
                            if ("://" in displayContent) {
                                val matcher = android.util.Patterns.WEB_URL.matcher(displayContent)
                                while (matcher.find()) {
                                    val url = matcher.group()
                                    if (url.startsWith("https://", true) || url.startsWith("http://", true)) {
                                        addLink(androidx.compose.ui.text.LinkAnnotation.Url(url), matcher.start(), matcher.end())
                                        addStyle(androidx.compose.ui.text.SpanStyle(color = linkColor), matcher.start(), matcher.end())
                                    }
                                }
                            }
                            ranges.forEach {
                                addStyle(
                                    androidx.compose.ui.text.SpanStyle(
                                        color = ClaudeTerracotta,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    it.first, it.last + 1
                                )
                            }
                        }
                    }
                    if (hasText) {
                        // the text, and under it the Show more / Show less toggle, placed only when the text is cut (known
                        // while the text is measured, so both come in the same frame)
                        androidx.compose.ui.layout.Layout(content = {
                            val userFeed = rememberFeedText(0L)
                            val userText: @Composable () -> Unit = {
                                Text(
                                    text = styledContent,
                                    style = ChatType.user,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = if (isTextExpanded) Int.MAX_VALUE else 6,
                                    overflow = TextOverflow.Ellipsis,
                                    onTextLayout = {
                                        userFeed?.onTextLayout?.invoke(it)
                                        if (!isTextExpanded) textOverflows[0] = it.hasVisualOverflow
                                    },
                                    modifier = userFeed?.modifier ?: Modifier
                                )
                            }
                            Box { if (isInFeedSelection()) userText() else SelectionContainer { userText() } }
                            Column {
                                Spacer(modifier = Modifier.height(4.dp))
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        // TalkBack: "Expanded" / "Collapsed"
                                        .semantics { stateDescription = if (isTextExpanded) L.components.a11y.expanded else L.components.a11y.collapsed }
                                        .clickable(role = Role.Button) {
                                            if (isTextExpanded) collapseRequests++
                                            isTextExpanded = !isTextExpanded
                                        }
                                        .padding(vertical = 2.dp, horizontal = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    val toggleText = if (isTextExpanded) L.components.messageBubble.showLess else L.components.messageBubble.showMoreLinecountLines(lineCount)
                                    Text(
                                        text = toggleText,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = ClaudeTerracotta,
                                        // read without the ▲ / ▼ ("black down-pointing triangle")
                                        modifier = Modifier.clearAndSetSemantics { contentDescription = toggleText.replace("▲", "").replace("▼", "").trim() }
                                    )
                                }
                            }
                        }) { measurables, constraints ->
                            // the text first: measuring it reports whether it is cut (onTextLayout, above)
                            // (each child as in the Column this was: no minimum size of its own)
                            val loose = constraints.copy(minWidth = 0, minHeight = 0)
                            val text = measurables[0].measure(loose)
                            val toggle = if (isTextExpanded || textOverflows[0]) measurables[1].measure(loose) else null
                            val width = maxOf(text.width, toggle?.width ?: 0).coerceIn(constraints.minWidth, constraints.maxWidth)
                            val height = (text.height + (toggle?.height ?: 0)).coerceIn(constraints.minHeight, constraints.maxHeight)
                            layout(width, height) {
                                text.placeRelative(0, 0)
                                toggle?.placeRelative(0, text.height)
                            }
                        }
                    }
                    // what the voice said while handing the request to the agent
                    if (message.viaVoice && !message.voiceLine.isNullOrBlank()) {
                        Text(
                            text = "“${message.voiceLine}…”",
                            fontSize = 12.5.sp,
                            lineHeight = 17.sp,
                            fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
                        )
                    }
                }
            } else {
                Box(Modifier.clip(CircleShape).then(actions).a11yMinTouchTarget(LocalTalkBackOn.current).size(28.dp),
                    contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.MoreHoriz, L.components.a11y.showMessageActions,
                        Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        // a project checkpoint was saved right before this message: one tap to go back to it
        if (checkpoint != null && onRestoreCheckpoint != null) {
            Row(
                modifier = Modifier
                    .padding(top = 5.dp, end = 2.dp)
                    .clip(RoundedCornerShape(50))
                    .clickable(role = Role.Button) { onRestoreCheckpoint(message) }
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Outlined.History,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f),
                    modifier = Modifier.size(12.dp)
                )
                Spacer(modifier = Modifier.width(2.dp))
                Text(
                    text = L.components.messageBubble.restorePoint,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
                )
            }
        }

        // Action icons shown on tap/press below sent user message
        AnimatedVisibility(
            visible = showUserActions,
            enter = ActionEnter,
            exit = ActionExit
        ) {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()).padding(top = 4.dp, end = 2.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Copy Prompt
                IconButton(
                    onClick = {
                        if (copyText("Copied Prompt", message.content)) Toast.makeText(context, L.components.messageBubble.copiedPrompt, Toast.LENGTH_SHORT).show()
                        showUserActions = false
                    },
                    modifier = Modifier.a11yMinTouchTarget(LocalTalkBackOn.current).size(28.dp)
                ) {
                    Icon(
                        imageVector = ChatActionIcons.Copy,
                        contentDescription = L.common.copy,
                        tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                        modifier = Modifier.size(16.dp)
                    )
                }

                // The full prompt as sent, hidden parts included
                Spacer(modifier = Modifier.width(2.dp))
                IconButton(
                    onClick = {
                        showFullPrompt = true
                        showUserActions = false
                    },
                    modifier = Modifier.a11yMinTouchTarget(LocalTalkBackOn.current).size(28.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Visibility,
                        contentDescription = L.components.messageBubble.viewFullPrompt,
                        // coloured when AntiGem added context to this prompt
                        tint = if (contextBlocks > 0) ClaudeTerracotta else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                        modifier = Modifier.size(16.dp)
                    )
                }
                // "+2": the hidden blocks sent along (the eye shows them)
                if (contextBlocks > 0) {
                    Text(
                        text = L.components.messageBubble.contextSent(contextBlocks),
                        fontSize = 10.5.sp,
                        color = ClaudeTerracotta,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable(role = Role.Button, onClickLabel = L.components.messageBubble.viewFullPrompt) {
                                showFullPrompt = true
                                showUserActions = false
                            }
                            .padding(horizontal = 3.dp, vertical = 2.dp)
                    )
                }

                if (canRetry) {
                    Spacer(Modifier.width(2.dp))
                    IconButton(
                        onClick = { showUserActions = false; onRetry(message) },
                        modifier = Modifier.a11yMinTouchTarget(LocalTalkBackOn.current).size(28.dp)
                    ) {
                        Icon(ChatActionIcons.Refresh, L.components.messageBubble.retryPrompt,
                            Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                // Edit Prompt
                if (canEdit) Spacer(modifier = Modifier.width(2.dp))
                if (canEdit) IconButton(
                    onClick = {
                        onEdit(message)
                        showUserActions = false
                    },
                    modifier = Modifier.a11yMinTouchTarget(LocalTalkBackOn.current).size(28.dp)
                ) {
                    Icon(
                        imageVector = ChatActionIcons.Edit,
                        contentDescription = L.components.messageBubble.undoAndEditPrompt,
                        tint = ClaudeTerracotta,
                        modifier = Modifier.size(16.dp)
                    )
                }

                // Go back to the project checkpoint saved before this message
                if (checkpoint != null && onRestoreCheckpoint != null) {
                    Spacer(modifier = Modifier.width(2.dp))
                    IconButton(
                        onClick = {
                            onRestoreCheckpoint(message)
                            showUserActions = false
                        },
                        modifier = Modifier.a11yMinTouchTarget(LocalTalkBackOn.current).size(28.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.History,
                            contentDescription = L.components.messageBubble.restoreToBeforeThisMessage,
                            tint = ai.antigem.theme.AppColors.info,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                val payloadToShow = message.rawContent ?: message.rawPayload
                if (isDevModeEnabled && !payloadToShow.isNullOrBlank()) {
                    Spacer(modifier = Modifier.width(2.dp))
                    IconButton(
                        onClick = {
                            onViewRawPayload?.invoke(payloadToShow)
                            showUserActions = false
                        },
                        modifier = Modifier.a11yMinTouchTarget(LocalTalkBackOn.current).size(28.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DataObject,
                            contentDescription = L.components.messageBubble.viewRawRequestPayload,
                            tint = ai.antigem.theme.AppColors.accentTeal,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

private val ActionEnter = fadeIn(tween(160)) + expandVertically(tween(160), expandFrom = Alignment.Top)
private val ActionExit = fadeOut(tween(120)) + shrinkVertically(tween(120), shrinkTowards = Alignment.Top)

// Copy clicks start on the UI thread. The latest reply copy owns the clipboard write.
private var pendingAssistantCopy: Job? = null

@Composable
private fun rememberAssistantReplyCopy(content: String, onCopied: () -> Unit = {}): () -> Unit {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val copyText = rememberChatCopy()
    return {
        pendingAssistantCopy?.cancel()
        pendingAssistantCopy = scope.launch {
            val reply = withContext(Dispatchers.Default) {
                assistantReplyMarkdown(content, SafeClipboard.MAX_CHARS)
            }
            val text = reply.text
            if (text == null) {
                SafeClipboard.checkSize(context, reply.length)
                return@launch
            }
            if (text.isBlank() || !copyText("Copied Response", text)) return@launch
            onCopied()
            Toast.makeText(context, L.components.messageBubble.copiedResponse, Toast.LENGTH_SHORT).show()
        }
    }
}

@Composable
fun AssistantMessageFooter(
    message: ChatMessage,
    isDevModeEnabled: Boolean = false,
    onRetry: (ChatMessage) -> Unit = {},
    onViewRawPayload: ((String) -> Unit)? = null,
    onShowArtifacts: (() -> Unit)? = null,
    artifactsCount: Int = 0,
    /** false in a read-only chat: no "regenerate". */
    canRetry: Boolean = true,
    /** The token, cache and time stats alongside the actions (Settings → Appearance). */
    showStats: Boolean = true,
    modifier: Modifier = Modifier,
    visible: Boolean = true
) {
    var copied by remember(message.id) { mutableStateOf(false) }
    val copyReply = rememberAssistantReplyCopy(message.content) { copied = true }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1_400)
            copied = false
        }
    }
    AnimatedVisibility(
        visible = visible && !message.isStreaming && message.content.isNotBlank(),
        enter = ActionEnter, exit = ActionExit, modifier = modifier
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 6.dp)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = copyReply,
                modifier = Modifier.a11yMinTouchTarget(LocalTalkBackOn.current).size(28.dp)
            ) {
                Icon(
                    imageVector = if (copied) ChatActionIcons.Check else ChatActionIcons.Copy,
                    contentDescription = if (copied) L.common.copied else L.components.messageBubble.copyMessage,
                    tint = if (copied) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp)
                )
            }

            MessageReadAloudControls(
                messageId = message.id,
                content = message.content
            )

            // a mistaken tap must not replace the reply: ask first
            var confirmRetry by remember { mutableStateOf(false) }
            if (canRetry) IconButton(
                onClick = { confirmRetry = true },
                modifier = Modifier.a11yMinTouchTarget(LocalTalkBackOn.current).size(28.dp)
            ) {
                Icon(
                    imageVector = ChatActionIcons.Refresh,
                    contentDescription = L.components.messageBubble.regenerateResponse,
                    tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f),
                    modifier = Modifier.size(16.dp)
                )
            }
            if (confirmRetry) {
                AlertDialog(
                    onDismissRequest = { confirmRetry = false },
                    title = { Text(L.components.messageBubble.regenerateResponse2, fontWeight = FontWeight.Bold) },
                    text = {
                        Text(
                            L.components.messageBubble.theSameMessageIsSentAgain,
                            fontSize = 14.sp
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            if (confirmRetry) {
                                confirmRetry = false
                                onRetry(message)
                            }
                        }) { Text(L.components.messageBubble.regenerate, color = ClaudeTerracotta, fontWeight = FontWeight.Bold) }
                    },
                    dismissButton = { TextButton(onClick = { confirmRetry = false }) { Text(L.common.cancel) } }
                )
            }

            val payloadToShow = message.rawContent ?: message.rawPayload
            if (!payloadToShow.isNullOrBlank()) {
                IconButton(
                    onClick = { onViewRawPayload?.invoke(payloadToShow) },
                    modifier = Modifier.a11yMinTouchTarget(LocalTalkBackOn.current).size(28.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DataObject,
                        contentDescription = L.components.messageBubble.viewRawRequestPayload,
                        tint = ai.antigem.theme.AppColors.accentTeal,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            if (onShowArtifacts != null && artifactsCount > 0) {
                IconButton(
                    onClick = onShowArtifacts,
                    modifier = Modifier.a11yMinTouchTarget(LocalTalkBackOn.current).size(28.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Layers,
                        contentDescription = L.components.a11y.viewArtifacts(artifactsCount),
                        tint = ClaudeTerracotta,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            val usage = message.tokenUsage
            if (showStats && usage != null) {
                TokenUsageTelemetryPill(
                    messageId = message.id, usage = usage, modelId = message.modelId,
                    compact = true,
                    onViewPayload = if (!payloadToShow.isNullOrBlank() && onViewRawPayload != null) {
                        { onViewRawPayload(payloadToShow) }
                    } else null
                )
            }
        }
    }
}

private val WAITING_PHRASES get() = listOf(
    L.components.messageBubble.consultingAgy,
    L.components.messageBubble.cookingResponse,
    L.components.messageBubble.craftingAnswer,
    L.components.messageBubble.gatheringContext,
    L.components.messageBubble.workingOnIt,
    L.components.messageBubble.synthesizing,
    L.components.messageBubble.connectingDots,
    L.components.messageBubble.analyzingRequest,
    L.components.messageBubble.formulatingResponse
)

@Composable
fun ModelTypingIndicator(
    modelId: String,
    modifier: Modifier = Modifier
) {
    var phraseIndex by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        phraseIndex = (0 until WAITING_PHRASES.size).random()
        while (true) {
            delay(3500L)
            phraseIndex = (phraseIndex + 1) % WAITING_PHRASES.size
        }
    }

    val phrase = WAITING_PHRASES.getOrElse(phraseIndex) { WAITING_PHRASES[0] }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = ClaudeTerracotta.copy(alpha = 0.08f),
        border = BorderStroke(1.dp, ClaudeTerracotta.copy(alpha = 0.22f))
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            WaitingDotsText(phrase = phrase)
        }
    }
}

@Composable
private fun WaitingDotsText(phrase: String) {
    val dots by produceState(initialValue = ".") {
        var count = 1
        while (true) {
            delay(500L)
            count = (count % 3) + 1
            value = ".".repeat(count)
        }
    }

    Text(
        text = "$phrase$dots",
        fontSize = 12.5.sp,
        fontWeight = FontWeight.SemiBold,
        color = ClaudeTerracotta,
        letterSpacing = 0.2.sp,
        // the dots change every half second: TalkBack gets the phrase only
        modifier = Modifier.clearAndSetSemantics { contentDescription = phrase }
    )
}

fun formatDuration(durationMs: Long): String {
    if (durationMs <= 0) return ""
    val totalSeconds = (durationMs + 500) / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return when {
        minutes > 0 && seconds > 0 -> L.components.messageBubble.minutesMSecondsS(minutes, seconds)
        minutes > 0 -> "${minutes}m"
        durationMs < 1000 -> "${durationMs}ms"
        totalSeconds < 10 -> String.format(Locale.US, "%.1fs", durationMs / 1000f)
        else -> "${seconds}s"
    }
}

@Composable
fun ContextSummaryCheckpointBanner(
    summaryText: String,
    modifier: Modifier = Modifier
) {
    ActiveContextSummaryCard(
        summaryText = summaryText,
        onEditSummary = null,
        onDeleteSummary = null,
        modifier = modifier.padding(bottom = 8.dp)
    )
}

private fun formatUserDisplayContent(content: String): String = content.trim()

/** Where a picture attachment is read from: its local copy, its bridge address, or its path. */
internal fun attachmentRawUri(attachment: ai.antigem.domain.model.ChatAttachment, includeData: Boolean = true): String {
    val path = attachment.path
    val localUri = attachment.localUri
    val url = attachment.url
    return when {
        !localUri.isNullOrBlank() -> localUri
        !url.isNullOrBlank() -> ai.antigem.data.preferences.AuthPreferences.rebaseBridgeUrl(url)
        path.startsWith("data:image/") || path.startsWith("http://") || path.startsWith("https://") || path.startsWith("content://") -> path
        path.startsWith("file://") -> path
        path.isNotBlank() -> "file://$path"
        includeData && !attachment.base64.isNullOrBlank() -> "data:${attachment.mimeType ?: "image/jpeg"};base64,${attachment.base64}"
        else -> ""
    }
}

/**
 * One picture. [contentScale] Crop fills a tile; Fit shows the whole picture (with [imageModifier] sizing it).
 * [sizePx] loads it no larger than that (thumbnails). [onFailed] says when it cannot be shown (gone, not readable),
 * never while it is still being fetched. [onImageClick] null: not tappable itself (a parent takes the tap).
 */
@Composable
internal fun UserMessageImageItem(
    attachment: ai.antigem.domain.model.ChatAttachment,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    imageModifier: Modifier = Modifier.fillMaxSize(),
    sizePx: Int? = null,
    onFailed: (() -> Unit)? = null,
    singlePromptImage: Boolean = false,
    promptGrid: Boolean = false,
    onImageClick: ((String) -> Unit)?
) {
    val context = LocalContext.current
    val rawUri = remember(attachment) { attachmentRawUri(attachment, includeData = false) }
    val finalUri = chatImageSource(rawUri, attachment.base64, attachment.mimeType)
    val coilData = finalUri?.takeIf { it.isNotBlank() }
    val memKey = remember(coilData) { if (coilData?.startsWith("data:") == true) "" else HubMediaResolver.normalizeKey(coilData.orEmpty()) }
    val load = if (onFailed != null) remember(attachment) { ImageLoadState() } else null

    var ratio by androidx.compose.runtime.saveable.rememberSaveable(attachment.id) { mutableFloatStateOf(1f) }
    val cardWidth = minOf(if (ratio > 1.15f) 204.dp else 176.dp, 216.dp * ratio)
    Box(
        modifier = modifier
            .then(if (singlePromptImage) Modifier.width(cardWidth).aspectRatio(ratio) else Modifier)
            .clip(RoundedCornerShape(when {
                singlePromptImage -> 16.dp
                promptGrid -> 14.dp
                else -> 10.dp
            }))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            .then(if (onImageClick == null) Modifier else Modifier.clickable(role = Role.Button, onClickLabel = L.components.a11y.viewImage) {
                coilData?.let(onImageClick)
            })
    ) {
        if (coilData != null) {
            AsyncImage(
                model = coil.request.ImageRequest.Builder(context)
                    .chatData(coilData)
                    .memoryCacheKey(memKey.ifBlank { null }?.let { k -> sizePx?.let { "$k@$it" } ?: k })
                    .apply { sizePx?.let { size(it) } }
                    .crossfade(false)
                    .listener(
                        onSuccess = { _, result ->
                            if (singlePromptImage) {
                                val image = result.drawable
                                ratio = (image.intrinsicWidth.toFloat() / image.intrinsicHeight.coerceAtLeast(1)).coerceIn(.54f, 1.85f)
                            }
                        },
                        onError = { _, res ->
                            val sourceKind = when {
                                coilData.startsWith("data:") -> "data-uri(${coilData.length} chars)"
                                coilData.startsWith("file://") -> "file(exists=${java.io.File(coilData.removePrefix("file://")).isFile})"
                                coilData.startsWith("http://") || coilData.startsWith("https://") -> "http"
                                coilData.startsWith("content://") -> "content"
                                else -> "other"
                            }
                            android.util.Log.e(
                                "ANTI_MEDIA",
                                "AsyncImage: Failed for ${attachment.name} [$sourceKind]: ${res.throwable::class.java.simpleName}: ${res.throwable.message}"
                            )
                            load?.failedOn?.value = coilData
                        }
                    )
                    .build(),
                contentDescription = attachment.name,
                contentScale = contentScale,
                modifier = imageModifier
            )
        }
    }
    if (load != null && onFailed != null && finalUri != null) ImageFailureWatch(load, coilData, onFailed)
}

/** The source Coil could not draw. */
private class ImageLoadState {
    val failedOn = mutableStateOf<Any?>(null)
}

/**
 * Called once resolution has finished. An empty source or a Coil failure means the picture cannot be shown.
 */
@Composable
private fun ImageFailureWatch(load: ImageLoadState, data: Any?, onFailed: () -> Unit) {
    if (data == null || load.failedOn.value == data) {
        LaunchedEffect(data, load.failedOn.value) { onFailed() }
    }
}

/** Pictures as a grid (one large, two side by side, more in rows of two). */
@Composable
private fun UserMessageImagesGrid(
    attachments: List<ai.antigem.domain.model.ChatAttachment>,
    onImageClick: (String) -> Unit
) {
    if (attachments.isEmpty()) return

    if (attachments.size == 1) {
        UserMessageImageItem(
            attachment = attachments.first(),
            sizePx = 720,
            singlePromptImage = true,
            onImageClick = onImageClick
        )
    } else if (attachments.size == 2) {
        Row(
            modifier = Modifier.width(242.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            for (att in attachments) {
                UserMessageImageItem(
                    attachment = att,
                    sizePx = 480, promptGrid = true,
                    modifier = Modifier
                        .weight(1f)
                        .height(148.dp),
                    onImageClick = onImageClick
                )
            }
        }
    } else {
        // 3 or more images: chunked in rows of 2
        Column(
            modifier = Modifier.width(202.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val chunks = attachments.chunked(2)
            for (row in chunks) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    for (att in row) {
                        UserMessageImageItem(
                            attachment = att,
                            sizePx = 480, promptGrid = true,
                            modifier = Modifier
                                .weight(1f)
                                .height(124.dp),
                            onImageClick = onImageClick
                        )
                    }
                    if (row.size == 1) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun UserMessageDocumentItem(
    attachment: ai.antigem.domain.model.ChatAttachment
) {
    val context = LocalContext.current
    val fileLinkHandler = LocalFileLinkHandler.current
    val scope = rememberCoroutineScope()

    val isText = remember(attachment) {
        val mime = attachment.mimeType?.lowercase() ?: ""
        val ext = (attachment.name.ifBlank { attachment.path }).substringAfterLast('.', "").lowercase()
        mime.startsWith("text/") || mime.contains("json") || mime.contains("javascript") ||
                mime.contains("xml") || mime.contains("yaml") || mime.contains("toml") ||
                mime.contains("markdown") || ext in listOf(
            "txt", "md", "markdown", "kt", "kts", "java", "py", "js", "ts", "jsx", "tsx",
            "html", "css", "json", "xml", "yaml", "yml", "toml", "sh", "bash", "c", "cpp",
            "h", "hpp", "rs", "go", "sql", "gradle", "properties", "conf", "ini", "log", "env"
        )
    }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.background.copy(alpha = 0.55f),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClickLabel = L.components.messageBubble.openName(attachment.name)) {
                if (attachment.reference && attachment.path.isNotBlank()) {
                    // a file on the agent's machine (sent by path): opened like any file link (encoded, the handler decodes)
                    fileLinkHandler.onOpenFile(java.net.URLEncoder.encode(attachment.path, "UTF-8"))
                    return@clickable
                }
                val bridgeUrl = attachment.url?.takeIf { HubMediaResolver.isBridgeFileUrl(it) }
                if (bridgeUrl != null && attachment.localUri.isNullOrBlank()) {
                    // saved on the bridge (Claude chat): fetch it, then open like a local file
                    scope.launch {
                        val file = HubMediaResolver.downloadBridgeFile(context, bridgeUrl, attachment.name)
                        if (file == null) {
                            Toast.makeText(context, L.components.messageBubble.nameIsNoLongerAvailable(attachment.name), Toast.LENGTH_SHORT).show()
                        } else if (isText) {
                            fileLinkHandler.onOpenFile(file.absolutePath)
                        } else {
                            try {
                                val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                                val intent = Intent(Intent.ACTION_VIEW).apply {
                                    setDataAndType(uri, attachment.mimeType ?: "*/*")
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(Intent.createChooser(intent, L.components.messageBubble.openName(attachment.name)))
                            } catch (e: Exception) {
                                Toast.makeText(context, L.components.messageBubble.cannotOpenMessage(e.message), Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    return@clickable
                }
                val localUri = attachment.localUri
                if (isText) {
                    val targetPath = when {
                        attachment.path.isNotBlank() -> attachment.path
                        !localUri.isNullOrBlank() -> localUri
                        else -> attachment.name
                    }
                    fileLinkHandler.onOpenFile(targetPath)
                } else {
                    try {
                        val uri = when {
                            !localUri.isNullOrBlank() -> Uri.parse(localUri)
                            attachment.path.isNotBlank() && File(attachment.path).exists() -> {
                                val file = File(attachment.path)
                                androidx.core.content.FileProvider.getUriForFile(
                                    context,
                                    "${context.packageName}.fileprovider",
                                    file
                                )
                            }
                            else -> null
                        }
                        if (uri != null) {
                            val intent = Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(uri, attachment.mimeType ?: "*/*")
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(intent, L.components.messageBubble.openName(attachment.name)))
                        } else {
                            Toast.makeText(context, attachment.name, Toast.LENGTH_SHORT).show()
                        }
                    } catch (e: Exception) {
                        Toast.makeText(context, L.components.messageBubble.cannotOpenMessage(e.message), Toast.LENGTH_SHORT).show()
                    }
                }
            }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.InsertDriveFile,
                contentDescription = null,
                tint = ClaudeTerracotta,
                modifier = Modifier.size(24.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = attachment.name,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (attachment.size > 0L) {
                    val sizeKb = attachment.size / 1024.0
                    val sizeStr = if (sizeKb >= 1024) String.format("%.1f MB", sizeKb / 1024.0) else String.format("%.0f KB", sizeKb)
                    Text(
                        text = sizeStr,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                    )
                }
            }
        }
    }
}


/**
 * A cost as money: "$0.22", "$0.0055"; a tiny one keeps its first two digits however small it is ("$0.000032",
 * "$0.00000041") instead of "$0.0000".
 */
/** How many `<antigem-expansion` blocks (context AntiGem added) a sent prompt has. */
internal fun countContextBlocks(sent: String): Int {
    val tag = "<antigem-expansion"
    var n = 0
    var at = sent.indexOf(tag)
    while (at >= 0) {
        val next = sent.getOrNull(at + tag.length)
        // the whole tag name, not a longer one ("<antigem-expansions")
        if (next == null || !(next.isLetterOrDigit() || next == '_')) n++
        at = sent.indexOf(tag, at + tag.length)
    }
    return n
}
