package ai.antigem.ui.components

import ai.antigem.data.clipboard.SafeClipboard
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Functions
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import ai.antigem.data.remote.dto.AskQuestionResponseItemDto
import ai.antigem.domain.model.ToolCall
import ai.antigem.domain.model.ToolType
import ai.antigem.theme.*
import ai.antigem.i18n.L

private val IMAGE_FILE_REGEX = Regex(".*\\.(png|jpe?g|webp|gif)(\\?.*)?$", RegexOption.IGNORE_CASE)
// image files whose read counts toward the header's picture badge before the step's detail is loaded
private val BADGE_IMAGE_EXTS = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")

// Use the same light/dark palette as the source preview. Status icons keep
// their own warning, failure and cancellation colors.
@Composable
private fun toolIconTint(type: ToolType): Color {
    val colors = MaterialTheme.colorScheme
    val accent = when (type) {
        ToolType.VIEW_FILE -> AppColors.syntaxFunction
        ToolType.EDIT_FILE -> AppColors.syntaxNumber
        ToolType.LIST_DIR -> AppColors.syntaxType
        ToolType.FIND, ToolType.GREP_SEARCH -> AppColors.syntaxKeyword
        ToolType.BASH -> AppColors.syntaxString
        ToolType.SEARCH_WEB, ToolType.READ_URL -> AppColors.accentTeal
        ToolType.GENERATE_IMAGE -> AppColors.syntaxTag
        ToolType.MATH, ToolType.MCP -> AppColors.accentAlt
        else -> colors.primary
    }
    return lerp(accent, colors.onSurface, .16f)
}

/**
 * Clean, professional inline tool call component matching Cursor & Claude developer UI.
 * Rendered without heavy bordered boxes — features an animated frontend chevron (->), status icon,
 * concise action description, and smoothly expandable terminal stdout output.
 */
@Composable
fun AgentToolCallCard(
    toolCall: ToolCall,
    modifier: Modifier = Modifier,
    onApprove: ((ToolCall) -> Unit)? = null,
    onReject: ((ToolCall) -> Unit)? = null,
    onTerminate: ((ToolCall) -> Unit)? = null,
    onSubmitChoices: ((ToolCall, List<AskQuestionResponseItemDto>, String) -> Unit)? = null,
    onSkipChoices: ((ToolCall, List<AskQuestionResponseItemDto>) -> Unit)? = null
) {
    val isChoice = toolCall.toolType == ToolType.ASK_CHOICE
    if (isChoice) {
        ChoiceQuestionnaireCard(
            toolCall = toolCall,
            onSubmit = { responses, summary -> onSubmitChoices?.invoke(toolCall, responses, summary) },
            onSkip = { responses -> onSkipChoices?.invoke(toolCall, responses) },
            onCancel = { onReject?.invoke(toolCall) },
            modifier = modifier
        )
        return
    }

    val context = LocalContext.current
    val isExpanded = ToolCallExpansionCache.isExpanded(toolCall, default = false)

    val isSearch = toolCall.toolType == ToolType.SEARCH_WEB
    val isReader = toolCall.toolType == ToolType.READ_URL
    val isMath = toolCall.toolType == ToolType.MATH
    val isViewFile = toolCall.toolType == ToolType.VIEW_FILE
    val isEditFile = toolCall.toolType == ToolType.EDIT_FILE
    val isListDir = toolCall.toolType == ToolType.LIST_DIR
    val isFind = toolCall.toolType == ToolType.FIND
    val isGrep = toolCall.toolType == ToolType.GREP_SEARCH
    val isGenImg = toolCall.toolType == ToolType.GENERATE_IMAGE
    val isMcp = toolCall.toolType == ToolType.MCP
    val isBash = toolCall.toolType == ToolType.BASH
    val isSystemNotice = toolCall.toolType == ToolType.SYSTEM_NOTIFICATION || toolCall.name == "system_notice"
    // a tool the app has no card type for: show its own name instead of passing it off as a shell command
    val isUnknownTool = toolCall.toolType == ToolType.UNKNOWN && !isSystemNotice
    val toolDisplayName = remember(toolCall.name) { readableToolName(toolCall.name) }
    // the pictures: those the tool returned, or (a finished shell command) image files it made or looked at on this
    // phone. Those are searched for off the main thread, once per card and output (ShellImageCache)
    val shellKey = remember(toolCall.id, toolCall.command, toolCall.output, toolCall.status, isBash, toolCall.images.isEmpty()) {
        if (isBash && toolCall.images.isEmpty() && toolCall.status != "RUNNING") ShellImageCache.key(toolCall.id, toolCall.command, toolCall.output) else null
    }
    // (other cards don't search at all: no coroutine, no work)
    val shellFound: List<ai.antigem.domain.model.ChatAttachment> =
        if (shellKey == null) emptyList() else shellPictures(shellKey, toolCall.command, toolCall.output)
    val shownImages = toolCall.images.ifEmpty { shellFound }
    // a card whose step came without its detail (Antigravity / preview-cut agents): opening it reads that full entry.
    // Keying on ChatTails.handOvers re-requests if the card was opened while a kept tail was still handing over.
    if (isExpanded && toolCall.detailPending) {
        val handOvers = ai.antigem.ui.chat.ChatTails.handOvers.intValue
        LaunchedEffect(toolCall.id, handOvers) { ai.antigem.domain.model.ToolDetailRequests.request(toolCall) }
    }
    // the file or folder of a file card, shortened (relative to the chat's project, "~/…" in the home folder)
    val project = LocalChatWorkspace.current
    val shownPath = remember(toolCall.filePath, project) {
        toolCall.filePath?.takeIf { isViewFile || isEditFile || isListDir || isGrep || isFind }?.let { splitPath(shortPath(it, project)) }
    }
    val pictureNames = remember(shownImages, toolCall.command) { shownImages.map { pictureLabel(it.name, toolCall.command, shownImages.size) } }
    val pictureFolder = remember(shownImages, project) {
        if (shownImages.size > 1) commonFolder(shownImages.mapNotNull { it.path.takeIf { p -> p.startsWith("/") } }.takeIf { it.size == shownImages.size }.orEmpty(), project) else null
    }

    val isImageOutput = remember(toolCall.output, isGenImg) {
        isGenImg || toolCall.output.startsWith("data:image/") ||
        (toolCall.output.startsWith("file://") && toolCall.output.matches(IMAGE_FILE_REGEX))
    }

    val resolvedImageUri = if (isImageOutput) chatImageSource(toolCall.output) else ""
    val isResolvingImage = resolvedImageUri == null
    var showFullScreenViewer by remember { mutableStateOf(false) }
    var showFullOutput by remember { mutableStateOf(false) }

    val isPendingApproval = toolCall.status == "PENDING_APPROVAL"
    val isRunning = toolCall.status == "RUNNING"
    val isTerminated = toolCall.status == "TERMINATED"
    val isRejected = toolCall.status == "REJECTED"
    val isSuccess = toolCall.status == "SUCCESS" || (toolCall.status != "FAILED" && !isTerminated && !isRejected && !isPendingApproval && toolCall.exitCode == 0)
    val isFailed = toolCall.status == "FAILED" || (toolCall.exitCode != null && toolCall.exitCode != 0 && !isTerminated && !isRejected)
    // the header's picture count: an image file read whose step came without its detail (Antigravity) counts as 1
    // until opening it reads the real pictures (no fetch, just the file name)
    val badgeCount = remember(shownImages.size, isViewFile, toolCall.detailPending, isSuccess, toolCall.filePath) {
        when {
            shownImages.isNotEmpty() -> shownImages.size
            isViewFile && toolCall.detailPending && isSuccess &&
                toolCall.filePath?.substringAfterLast('/')?.substringAfterLast('.', "")?.lowercase() in BADGE_IMAGE_EXTS -> 1
            else -> 0
        }
    }

    val actionPrefix = when {
        isPendingApproval && isMcp -> L.components.agentToolCallCard.approveMcp
        isPendingApproval -> L.components.agentToolCallCard.approveCommand
        isRunning && isSearch -> L.components.agentToolCallCard.searchingWeb
        isRunning && isReader -> L.components.agentToolCallCard.fetchingPage
        isRunning && isMath -> L.components.agentToolCallCard.evaluatingMath
        isRunning && isViewFile -> L.components.agentToolCallCard.readingFile
        isRunning && isEditFile -> L.components.agentToolCallCard.editingFile
        isRunning && isListDir -> L.components.agentToolCallCard.listingDirectory
        isRunning && (isFind || isGrep) -> L.components.agentToolCallCard.searchingCode
        isRunning && isGenImg -> L.components.agentToolCallCard.generatingImage
        isRunning && isMcp -> L.components.agentToolCallCard.executingMcpTool
        isRunning && isSystemNotice -> L.components.agentToolCallCard.systemEvent
        isRunning && isUnknownTool -> L.components.agentToolCallCard.runningTool(toolDisplayName)
        isRunning -> L.components.agentToolCallCard.executingInTermux

        isSuccess && isSystemNotice -> L.components.agentToolCallCard.system
        isSuccess && isSearch -> L.components.agentToolCallCard.webSearch
        isSuccess && isReader -> L.components.agentToolCallCard.readPage
        isSuccess && isMath -> L.components.agentToolCallCard.mathEvaluated
        isSuccess && isViewFile -> L.components.agentToolCallCard.readFile
        isSuccess && isEditFile -> if (toolCall.createdFile) L.components.agentToolCallCard.createdFile else L.components.agentToolCallCard.editedFile
        isSuccess && isListDir -> L.components.agentToolCallCard.listedDirectory
        isSuccess && (isFind || isGrep) -> L.components.agentToolCallCard.searchedCode
        isSuccess && isGenImg -> L.components.agentToolCallCard.generatedImage
        isSuccess && isMcp -> L.components.agentToolCallCard.mcpTool
        isSuccess && isUnknownTool -> L.components.agentToolCallCard.ranTool(toolDisplayName)
        isSuccess -> L.components.agentToolCallCard.ranBash

        isTerminated -> L.components.agentToolCallCard.stopped
        isRejected -> L.components.agentToolCallCard.rejected
        isFailed -> L.components.agentToolCallCard.failed
        else -> L.components.agentToolCallCard.tool
    }

    val actionColor = when {
        isPendingApproval -> ai.antigem.theme.AppColors.warning
        isRunning -> ClaudeTerracotta
        isSuccess -> MaterialTheme.colorScheme.onSurface
        isTerminated || isFailed -> ai.antigem.theme.AppColors.danger
        isRejected -> Color.Gray
        else -> MaterialTheme.colorScheme.onSurface
    }

    val panel = messageInk()
    val work = LocalWorkContext.current
    val active = isRunning && LocalWorkStep.current?.active != false
    Column(
        modifier = modifier.fillMaxWidth().blockMargin(2.dp).workConnector(isExpanded)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 30.dp)
                .a11yMinTouchTarget(LocalTalkBackOn.current)
                .clip(RoundedCornerShape(8.dp))
                .semantics { stateDescription = if (isExpanded) L.components.a11y.expanded else L.components.a11y.collapsed }
                .clickable(onClickLabel = if (isExpanded) L.common.collapse else L.common.expand) {
                    if (!isExpanded) work?.onExpand?.invoke()
                    ToolCallExpansionCache.setExpanded(toolCall, !isExpanded)
                },
            verticalAlignment = Alignment.CenterVertically
        ) {
            val isTimer = toolCall.command.contains("timer", ignoreCase = true) || toolCall.command.contains("schedule", ignoreCase = true)
            val toolIcon = when {
                isSystemNotice -> if (isTimer) Icons.Outlined.Schedule else Icons.Outlined.Notifications
                isSearch -> Icons.Outlined.Search
                isReader -> Icons.Outlined.Language
                isMath -> Icons.Outlined.Functions
                isViewFile -> Icons.Default.Description
                isEditFile -> Icons.Default.Edit
                isListDir -> Icons.Default.Folder
                isFind || isGrep -> Icons.Default.Search
                isGenImg -> Icons.Default.Image
                isMcp -> Icons.Default.Build
                isUnknownTool -> Icons.Default.Extension
                else -> Icons.Default.Terminal
            }

            // Tool / State Icon
            Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
                if (isPendingApproval) {
                    Icon(
                        imageVector = Icons.Default.HourglassEmpty,
                        contentDescription = L.components.agentToolCallCard.pendingApproval,
                        tint = ai.antigem.theme.AppColors.warning,
                        modifier = Modifier.size(14.dp)
                    )
                } else if (isTerminated) {
                    Icon(
                        imageVector = Icons.Default.Cancel,
                        contentDescription = L.components.agentToolCallCard.terminated,
                        tint = ai.antigem.theme.AppColors.danger,
                        modifier = Modifier.size(14.dp)
                    )
                } else if (isRejected) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = L.components.agentToolCallCard.rejected2,
                        tint = Color.Gray,
                        modifier = Modifier.size(14.dp)
                    )
                } else if (isFailed) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = L.common.failed,
                        tint = Color.Red,
                        modifier = Modifier.size(14.dp)
                    )
                } else {
                    Icon(
                        imageVector = toolIcon,
                        contentDescription = if (isRunning) L.common.running else null,
                        tint = toolIconTint(toolCall.toolType),
                        modifier = Modifier.size(14.dp)
                    )
                }

            }
            Spacer(modifier = Modifier.width(8.dp))

            // Action Verb
            Text(
                text = actionPrefix, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = ai.antigem.theme.ChatType.thinking.body,
                modifier = Modifier.workShimmer(active),
                color = if (isSuccess) MaterialTheme.colorScheme.onSurfaceVariant else actionColor
            )

            Spacer(modifier = Modifier.width(6.dp))

            // Command / Target argument
            Text(
                text = toolCall.command,
                style = if (isBash || isMcp || isViewFile || isEditFile) ai.antigem.theme.ChatType.thinking.code
                    else ai.antigem.theme.ChatType.thinking.body,
                fontWeight = FontWeight.Normal,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )

            // an Android Automation tool while the virtual screen runs: watch it live
            if (isMcp && toolCall.name.contains("android_")) ai.antigem.ui.vscreen.VScreenWatchLink()

            // Pristine Circular Terminate (Stop) Button while Running
            if (isRunning && onTerminate != null && isBash) {
                Box(
                    modifier = Modifier
                        .a11yMinTouchTarget(LocalTalkBackOn.current)
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(ai.antigem.theme.AppColors.danger.copy(alpha = 0.18f))
                        .clickable(
                            role = androidx.compose.ui.semantics.Role.Button,
                            onClick = { onTerminate(toolCall) }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Stop,
                        contentDescription = L.components.agentToolCallCard.stopCommand,
                        tint = ai.antigem.theme.AppColors.danger,
                        modifier = Modifier.size(12.dp)
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
            }

            // the tool returned pictures: shown framed when the card is opened
            if (badgeCount > 0) {
                Row(
                    modifier = Modifier
                        .padding(horizontal = 4.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.12f))
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Image, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(11.dp))
                    Spacer(modifier = Modifier.width(3.dp))
                    Text(badgeCount.toString(), fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            // Duration
            val duration = toolCall.durationMs
            if (duration != null && duration > 0) {
                Text(
                    text = formatDuration(duration),
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }

            // Exit Code Badge
            if (isTerminated) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color.Red.copy(alpha = 0.12f))
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                ) {
                    Text(
                        text = L.components.agentToolCallCard.stopped2,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.Red
                    )
                }
            } else if (toolCall.exitCode != null && !isRunning && !isPendingApproval && !isRejected) {
                // green only for exit 0: a command that ran but exited non-zero is not a success
                val exitOk = isSuccess && toolCall.exitCode == 0
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(if (exitOk) QuotaGreen.copy(alpha = 0.12f) else Color.Red.copy(alpha = 0.12f))
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                ) {
                    Text(
                        text = "exit ${toolCall.exitCode}",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (exitOk) QuotaGreen else Color.Red
                    )
                }
            }
            WorkChevron(isExpanded)
        }

        // Always-visible Image Preview for Generate Image tool (once generated)
        if (isImageOutput && !isRunning && (toolCall.output.isNotBlank() || isSuccess)) {
            val displayUri = resolvedImageUri.orEmpty()
            val coilData = displayUri.takeIf { it.isNotBlank() }
            Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = ai.antigem.theme.AppColors.terminalBg,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, top = 4.dp, bottom = 4.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(ai.antigem.theme.AppColors.editorBg)
                                .clickable(onClickLabel = L.components.agentToolCallCard.fullView) {
                                    if (displayUri.isNotBlank()) showFullScreenViewer = true
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            if (isResolvingImage) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(180.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = L.components.agentToolCallCard.loadingImage,
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            } else {
                                AsyncImage(
                                    model = ImageRequest.Builder(context)
                                        .chatData(coilData)
                                        .size(1024)
                                        .crossfade(true)
                                        .build(),
                                    contentDescription = toolCall.command,
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 140.dp, max = 340.dp)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(6.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = L.components.agentToolCallCard.tapImageToEnlargeDoubleTap,
                                fontSize = 11.sp,
                                color = Color.Gray,
                                modifier = Modifier.weight(1f)
                            )

                            IconButton(
                                onClick = { showFullScreenViewer = true },
                                modifier = Modifier.a11yMinTouchTarget(LocalTalkBackOn.current).size(26.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Fullscreen,
                                    contentDescription = L.components.agentToolCallCard.fullView,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                            }

                            val snackbarHostState = LocalSnackbarHostState.current
                            val coroutineScope = rememberCoroutineScope()
                            IconButton(
                                onClick = {
                                    ImageDownloadHelper.downloadImage(
                                        context = context,
                                        imageSource = displayUri,
                                        title = toolCall.command,
                                        coroutineScope = coroutineScope,
                                        snackbarHostState = snackbarHostState
                                    )
                                },
                                modifier = Modifier.a11yMinTouchTarget(LocalTalkBackOn.current).size(26.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Download,
                                    contentDescription = L.components.agentToolCallCard.downloadImage,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }

        // The chat a subagent call ran in (or a subagent's reply came from): opens it
        toolCall.linkedConversationId?.takeIf { it.isNotBlank() }?.let { linked ->
            val links = LocalFileLinkHandler.current
            Row(
                modifier = Modifier
                    .padding(start = 24.dp, bottom = 2.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(role = Role.Button) { links.onOpenConversation(linked) }
                    .padding(horizontal = 6.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Forum,
                    contentDescription = null,
                    tint = ClaudeTerracotta,
                    modifier = Modifier.size(13.dp)
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = L.components.agentToolCallCard.openSubagentChat,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ClaudeTerracotta
                )
            }
        }

        // Expanded Terminal / Tool Output
        AnimatedVisibility(
            visible = isExpanded,
            enter = WorkEnter,
            exit = WorkExit
        ) {
            Box(
                modifier = Modifier.fillMaxWidth()
                    .padding(start = 26.dp, top = 4.dp, bottom = 6.dp)
                    .messagePanel(MaterialTheme.colorScheme.surfaceContainer,
                        panel?.border ?: MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 11.dp)
                ) {
                    // Command Bar with copy
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top
                    ) {
                        val commandPrefix = when {
                            isSystemNotice -> L.components.agentToolCallCard.notificationCommand(toolCall.command)
                            isSearch -> L.components.agentToolCallCard.searchQueryCommand(toolCall.command)
                            isReader -> "URL: ${toolCall.command}"
                            isMath -> L.components.agentToolCallCard.casExprCommand(toolCall.command)
                            isViewFile -> L.components.agentToolCallCard.fileCommand(toolCall.command)
                            isEditFile -> L.components.agentToolCallCard.fileCommand(toolCall.command)
                            isListDir -> L.components.agentToolCallCard.directoryCommand(toolCall.command)
                            isGrep -> L.components.agentToolCallCard.grepCommand(toolCall.command)
                            isFind -> L.components.agentToolCallCard.findCommand(toolCall.command)
                            isGenImg -> L.components.agentToolCallCard.promptCommand(toolCall.command)
                            isMcp -> "MCP: ${toolCall.command}"
                            else -> if (isBash) "$ ${toolCall.command}" else toolCall.command
                        }
                        if (shownPath != null && (isViewFile || isEditFile || isListDir)) {
                            // "File: ~/projects/app/ main.kt": the folder dim, the name bold; tap copies the whole path,
                            // a long press shows the file's details
                            val (folder, name) = shownPath
                            val range = remember(toolCall.command) { LINE_RANGE.find(toolCall.command)?.value.orEmpty() }
                            Text(
                                text = buildAnnotatedString {
                                    append((if (isListDir) L.components.agentToolCallCard.folderLabel else L.components.agentToolCallCard.fileLabel) + " ")
                                    withStyle(SpanStyle(color = Color.Gray, fontWeight = FontWeight.Normal)) { append(folder) }
                                    append(name.ifBlank { folder.ifBlank { toolCall.command } })
                                    if (range.isNotBlank()) withStyle(SpanStyle(color = Color.Gray, fontWeight = FontWeight.Normal)) { append(range) }
                                },
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.5.sp,
                                color = ClaudeTerracotta,
                                modifier = Modifier.weight(1f).pathGestures(toolCall.filePath.orEmpty())
                            )
                        } else {
                            // a long command (a heredoc, a script in one line) shows its first lines until it is opened;
                            // the time it took is in the card's header
                            val commandOpen = ToolCallExpansionCache.isPartOpen(toolCall, "command")
                            var commandLong by remember(toolCall.id) { mutableStateOf(false) }
                            Column(Modifier.weight(1f)) {
                                // the chat's text selection: the command is the card's first text (its island)
                                val commandFeed = ai.antigem.ui.components.feedselect.rememberFeedText(0L)
                                Text(
                                    text = commandPrefix,
                                    style = ai.antigem.theme.ChatType.answer.code,
                                    fontWeight = FontWeight.Bold,
                                    color = ClaudeTerracotta,
                                    maxLines = if (commandOpen) Int.MAX_VALUE else COMMAND_FOLD_LINES,
                                    overflow = TextOverflow.Ellipsis,
                                    onTextLayout = {
                                        commandFeed?.onTextLayout?.invoke(it)
                                        if (!commandOpen) commandLong = it.hasVisualOverflow
                                    },
                                    modifier = commandFeed?.modifier ?: Modifier
                                )
                                if (commandLong || commandOpen) {
                                    Text(
                                        text = if (commandOpen) L.components.agentToolCallCard.showLess else L.components.agentToolCallCard.showFullCommand,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = ClaudeTerracotta.copy(alpha = 0.75f),
                                        modifier = Modifier
                                            .padding(top = 2.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .clickable(role = Role.Button) { ToolCallExpansionCache.togglePart(toolCall, "command") }
                                            .padding(vertical = 4.dp)
                                    )
                                }
                            }
                        }

                        // a file card: straight to the file
                        val openPath = toolCall.filePath?.takeIf { it.isNotBlank() && (isViewFile || isEditFile) }
                        if (openPath != null) {
                            val fileLinks = LocalFileLinkHandler.current
                            IconButton(
                                onClick = { fileLinks.onOpenFile(java.net.URLEncoder.encode(openPath, "UTF-8")) },
                                modifier = Modifier.a11yMinTouchTarget(LocalTalkBackOn.current).size(24.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                                    contentDescription = L.components.agentToolCallCard.openFile,
                                    tint = Color.Gray,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                            Spacer(Modifier.width(4.dp))
                        }

                        IconButton(
                            onClick = {
                                if (SafeClipboard.copy(context, "Tool Output", toolCall.output)) Toast.makeText(context, L.components.agentToolCallCard.outputCopied, Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.a11yMinTouchTarget(LocalTalkBackOn.current).size(24.dp)
                        ) {
                            Icon(
                                imageVector = ChatActionIcons.Copy,
                                contentDescription = L.components.agentToolCallCard.copyOutput,
                                tint = Color.Gray,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    // a search: the folder it ran in
                    if (shownPath != null && (isGrep || isFind)) {
                        Text(
                            text = L.components.agentToolCallCard.searchedIn(shownPath.first + shownPath.second),
                            fontSize = 10.5.sp,
                            color = Color.Gray,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(bottom = 4.dp).pathGestures(toolCall.filePath.orEmpty())
                        )
                    }

                    // how the call was allowed (Claude): about the call, so before its result
                    toolCall.permission?.takeIf { it.isNotBlank() }?.let {
                        Text(
                            text = L.components.agentToolCallCard.permissionLine(it),
                            fontSize = 10.5.sp,
                            color = Color.Gray,
                            modifier = Modifier.padding(bottom = 4.dp)
                        )
                    }

                    // the text under the pictures: none when it only says a picture was read; a web page without its
                    // blank space. Made here, in the opened card only: a closed card scrolled past does no work on it
                    val shownText = remember(toolCall.output, shownImages, isReader) {
                        when {
                            shownImages.isNotEmpty() && isImageFiller(toolCall.output) -> ""
                            isReader -> tidyPageText(toolCall.output)
                            else -> toolCall.output
                        }
                    }

                    // a read's or an image tool's pictures are its result: first. A shell command's come after its text.
                    val retryToolDetail: (() -> Unit)? = if (toolCall.detailPending) {
                        { ai.antigem.domain.model.ToolDetailRequests.request(toolCall) }
                    } else null
                    if (!isBash) ToolPictures(shownImages, pictureNames, pictureFolder, detailPending = toolCall.detailPending, onRetryDetail = retryToolDetail)

                    if (shownText.isEmpty() && shownImages.isNotEmpty() && !isRunning) {
                        // the pictures are the result
                    } else if (shownText.isEmpty()) {
                        val emptyMessage = when {
                            // its detail is being read (see ToolDetailRequests)
                            toolCall.detailPending -> L.common.loading
                            isRunning && isViewFile -> L.components.agentToolCallCard.readingFileContents
                            isRunning && isEditFile -> L.components.agentToolCallCard.applyingFileModifications
                            isRunning && isListDir -> L.components.agentToolCallCard.scanningDirectory
                            isRunning && (isFind || isGrep) -> L.components.agentToolCallCard.searching
                            isRunning && isGenImg -> L.components.agentToolCallCard.generatingImage
                            isRunning && isMcp -> L.components.agentToolCallCard.executingMcpTool
                            isRunning && isBash -> L.components.agentToolCallCard.runningInTermux
                            isRunning -> L.components.agentToolCallCard.processing
                            isPendingApproval -> L.components.agentToolCallCard.waitingForApproval
                            // how it ended comes first: a failed or stopped call did not "complete"
                            isRejected -> L.components.agentToolCallCard.rejectedNoOutput
                            isTerminated -> L.components.agentToolCallCard.stoppedNoOutput
                            isFailed -> L.components.agentToolCallCard.failedNoOutput
                            isViewFile -> L.components.agentToolCallCard.fileInspectedByModel
                            isEditFile -> L.components.agentToolCallCard.fileModificationCompleted
                            isListDir -> L.components.agentToolCallCard.directoryContentsScanned
                            isFind || isGrep -> L.components.agentToolCallCard.searchCompletedNoOutput
                            isGenImg -> L.components.agentToolCallCard.imageGenerationCompleted
                            isMcp -> L.components.agentToolCallCard.mcpToolExecutedNoOutput
                            else -> L.components.agentToolCallCard.noOutputReturned
                        }
                        Text(
                            text = emptyMessage,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = Color.Gray
                        )
                    } else {
                        ToolOutputText(
                            toolCall = toolCall,
                            shownText = shownText,
                            isEditFile = isEditFile,
                            isViewFile = isViewFile,
                            isFailed = isFailed,
                            onOpenFullOutput = { showFullOutput = true }
                        )
                    }

                    if (isBash) ToolPictures(shownImages, pictureNames, pictureFolder, Modifier.padding(top = 8.dp), detailPending = toolCall.detailPending, onRetryDetail = retryToolDetail)
                }
            }
        }
    }

    if (showFullOutput) {
        // a window of its own: never part of the chat's text selection (it has its own)
        androidx.compose.runtime.CompositionLocalProvider(ai.antigem.ui.components.feedselect.LocalFeedItem provides null) {
            ToolOutputDialog(
                title = toolCall.command,
                output = toolCall.output,
                sourceLanguage = toolCall.readLanguage(),
                onDismiss = { showFullOutput = false }
            )
        }
    }

    if (showFullScreenViewer) {
        val displayUri = resolvedImageUri.orEmpty()
        FullScreenImageDialog(
            imageUrl = displayUri,
            title = toolCall.command,
            onDismiss = { showFullScreenViewer = false }
        )
    }
}

/**
 * The image files a finished shell command made or looked at on this phone (see [shellImages]): found off the main
 * thread, once per card and output ([ShellImageCache]); a card scrolled back into view gets them at once.
 */
@Composable
private fun shellPictures(key: String, command: String, output: String): List<ai.antigem.domain.model.ChatAttachment> {
    val context = LocalContext.current
    val found by produceState(initialValue = ShellImageCache.get(key) ?: emptyList(), key) {
        ShellImageCache.get(key)?.let {
            value = it
            return@produceState
        }
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val home = ai.antigem.data.local.LocalEnvironmentManager.getHomeDir(context).absolutePath
            shellImages(command, output.takeLast(SHELL_PICTURE_SCAN_CHARS), home).also { ShellImageCache.put(key, it) }
        }
    }
    return found
}

/** Runs of white space in a tool name (made once, not per card). */
private val NAME_SPACES = Regex("\\s+")

/** A tool name as words for the card label: "invoke_subagent" → "invoke subagent", "CronCreate" stays. */
internal fun readableToolName(name: String): String =
    name.trim().replace('_', ' ').replace(NAME_SPACES, " ").ifBlank { L.components.agentToolCallCard.unnamedTool }

/**
 * A path on a card: a tap copies the whole path, a long press shows the file's details. Both are also actions for
 * screen readers.
 */
@Composable
private fun Modifier.pathGestures(path: String): Modifier {
    if (path.isBlank()) return this
    val context = LocalContext.current
    val links = LocalFileLinkHandler.current
    val copy = {
        if (SafeClipboard.copy(context, "Path", path)) Toast.makeText(context, L.components.agentToolCallCard.pathCopied, Toast.LENGTH_SHORT).show()
    }
    val details = { links.onShowDetails(java.net.URLEncoder.encode(path, "UTF-8")) }
    return this
        .semantics {
            onClick { copy(); true }
            onLongClick { details(); true }
        }
        .pointerInput(path, links) {
            detectTapGestures(onTap = { copy() }, onLongPress = { details() })
        }
}

/** Lines of a card's command shown before "Show full command". */
private const val COMMAND_FOLD_LINES = 3
