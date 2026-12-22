package ai.antigem.ui.chat

import ai.antigem.theme.ChatMono
import ai.antigem.ui.components.ChatMenuDivider
import ai.antigem.ui.components.LocalChatOverlays
import ai.antigem.ui.components.LocalChatPage
import ai.antigem.ui.components.PickerHeading
import ai.antigem.ui.components.rememberChatConfirmation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.pointerInput
import top.yukonga.miuix.kmp.glass.GlassPopupDefaults
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.antigem.data.remote.SlashCommandItem
import ai.antigem.theme.QuotaGreen
import ai.antigem.ui.components.AgyAccent
import ai.antigem.theme.ClaudeTerracotta
import ai.antigem.i18n.L
import ai.antigem.ui.components.appGlassPanel

private data class SlashGroup(val title: String, val icon: ImageVector, val color: Color)

private fun groupOf(type: String): SlashGroup = when (type) {
    "app" -> SlashGroup(L.chat.slashCommandOverlay.opensInTheApp, Icons.AutoMirrored.Outlined.OpenInNew, AgyAccent)
    "command" -> SlashGroup(L.chat.slashCommandOverlay.commands, Icons.Outlined.Terminal, ClaudeTerracotta)
    "custom" -> SlashGroup(L.chat.slashCommandOverlay.customCommands, Icons.Outlined.AutoAwesome, ClaudeTerracotta)
    "plugin" -> SlashGroup(L.chat.slashCommandOverlay.customAntigemPlugins, Icons.Outlined.Extension, AgyAccent)
    else -> SlashGroup(L.chat.slashCommandOverlay.skillsPlugins, Icons.Outlined.Extension, QuotaGreen)
}

/**
 * The `/` picker groups commands while browsing and shows typed matches in relevance order.
 * [runsOnTap] tells whether a tap runs the command right away (shown as "runs") or puts it in the input.
 */
@Composable
fun SlashCommandOverlay(
    items: List<SlashCommandItem>,
    query: String,
    runsOnTap: (SlashCommandItem) -> Boolean,
    onPick: (SlashCommandItem) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val host = LocalChatOverlays.current
    val close by rememberUpdatedState(onDismiss)
    DisposableEffect(host) {
        val dismiss = { close() }
        host?.dismissSlash = dismiss
        onDispose { if (host != null && host.dismissSlash === dismiss) host.dismissSlash = null }
    }
    // Keep the outgoing labels stable during the short closing animation.
    val retained = remember { arrayOf(items to query) }
    if (items.isNotEmpty()) SideEffect { retained[0] = items to query }
    val (visibleItems, filter) = if (items.isEmpty()) retained[0] else items to query
    val browsing = slashSearchTerm(filter).isEmpty()
    val groups: List<Pair<String?, List<SlashCommandItem>>> = remember(visibleItems, filter) {
        val rows = visibleItems.distinctBy { it.type to it.command }
        // A single untitled list preserves the ranking across skills, commands and plugins.
        if (!browsing) return@remember listOf(null to rows)
        val order = listOf(null, "plugin", "custom", "app", "command", "skill")
        val sections = rows.groupBy {
            when {
                filter.isEmpty() && it.pinned -> null
                it.type in order -> it.type
                else -> "skill"
            }
        }
        order.mapNotNull { type -> sections[type]?.let { type to it } }
    }
    val state = rememberLazyListState()
    // The agent can supply a better match after the user has finished typing.
    LaunchedEffect(filter, if (browsing) null else visibleItems.firstOrNull()?.command) { state.scrollToItem(0) }
    val confirm = rememberChatConfirmation()
    val title = L.chat.slashCommandOverlay.commands
    val panelTitle = "$title · ${groups.sumOf { it.second.size }}"
    val colors = MaterialTheme.colorScheme
    // The editor remains interactive. Sample the page below this panel, never
    // the surrounding overlay scene which already includes the command rows.
    val page = LocalChatPage.current
    val shape = GlassPopupDefaults.shape()
    val panel = if (page != null) {
        val visuals = GlassPopupDefaults.visuals()
        Modifier.appGlassPanel(
            backdrop = page, shape = shape, style = visuals.style, material = visuals.material,
            stroke = visuals.stroke, shadow = visuals.shadow, alpha = visuals.alpha
        )
    } else {
        Modifier.shadow(8.dp, shape).clip(shape).background(colors.surfaceContainer)
    }
    BoxWithConstraints(
        modifier.fillMaxSize().then(panel).semantics { paneTitle = title }
            .pointerInput(Unit) { detectTapGestures { } }
    ) {
        val short = maxHeight < 128.dp
        Column(Modifier.fillMaxSize()) {
            if (!short) {
                PickerHeading(panelTitle, Icons.Outlined.Terminal, onDismiss)
                ChatMenuDivider()
            }
            LazyColumn(
                state = state,
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(bottom = 10.dp)
            ) {
                if (short) item { PickerHeading(panelTitle, Icons.Outlined.Terminal, onDismiss) }
                groups.forEach { (type, list) ->
                    if (type != null) item(key = "header:$type") {
                        val group = groupOf(type)
                        Row(
                            Modifier.fillMaxWidth().clearAndSetSemantics {
                                heading()
                                contentDescription = "${group.title}, ${list.size}"
                            }.padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(group.title, Modifier.weight(1f), fontSize = 12.sp, lineHeight = 16.sp,
                                fontWeight = FontWeight.SemiBold, color = colors.onSurfaceVariant)
                            Text(list.size.toString(), fontSize = 11.sp, color = colors.onSurfaceVariant)
                        }
                    }
                    items(list, key = { "${it.type}:${it.command}" }) { item ->
                        SlashRow(item, groupOf(item.type), filter, runsOnTap(item)) {
                            if (items.isNotEmpty()) {
                                confirm()
                                onPick(item)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SlashRow(item: SlashCommandItem, group: SlashGroup, query: String, runs: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 7.dp)
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(15.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(34.dp).clip(RoundedCornerShape(11.dp)).background(group.color.copy(alpha = 0.13f)),
            contentAlignment = Alignment.Center
        ) {
            // Custom AntiGem plugins carry their icon file in path
            if (item.type == "plugin" && item.path.isNotBlank()) ai.antigem.ui.settings.PluginIcon(item.path, 34.dp)
            else Icon(if (item.type == "skill" && item.pluginName == null) Icons.Outlined.AutoAwesome else group.icon, null, tint = group.color, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                buildAnnotatedString {
                    val name = item.command
                    val i = if (query.isBlank()) -1 else name.indexOf(query, ignoreCase = true)
                    if (i < 0) append(name) else {
                        append(name.substring(0, i))
                        withStyle(SpanStyle(color = MaterialTheme.colorScheme.primary, background = MaterialTheme.colorScheme.primary.copy(alpha = .1f))) { append(name.substring(i, i + query.length)) }
                        append(name.substring(i + query.length))
                    }
                    if (item.argumentHint.isNotBlank()) {
                        withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f), fontWeight = FontWeight.Normal)) {
                            append(" ${item.argumentHint}")
                        }
                    }
                },
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = ChatMono,
                color = MaterialTheme.colorScheme.onSurface,
                lineHeight = 19.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (item.description.isNotBlank()) {
                Text(
                    item.description,
                    modifier = Modifier.padding(top = 2.dp),
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        val tag = item.pluginName ?: when {
            item.type == "app" -> L.common.open
            runs -> L.common.run
            else -> null
        }
        tag?.let {
            Spacer(Modifier.width(8.dp))
            Surface(modifier = Modifier.widthIn(max = 92.dp), shape = RoundedCornerShape(10.dp), color = group.color.copy(alpha = 0.12f)) {
                Text(
                    it,
                    fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }
    }
}
