package ai.antigem.ui.kiro

import ai.antigem.data.agent.kiro.KiroChatBackend
import ai.antigem.data.agent.kiro.KiroMcpServer
import ai.antigem.data.agent.kiro.KiroPower
import ai.antigem.domain.model.AgentKind
import ai.antigem.i18n.L
import ai.antigem.ui.claude.ClaudeCard
import ai.antigem.ui.components.AppToastHelper
import ai.antigem.ui.components.ChatToastType
import ai.antigem.ui.components.KiroAccent
import ai.antigem.ui.settings.AgentSkillsPanel
import ai.antigem.ui.settings.SettingsSection
import ai.antigem.ui.settings.search.searchableSetting
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

@Composable
private fun KiroMuted(text: String, modifier: Modifier = Modifier) =
    Text(text, fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f), modifier = modifier)

private fun parseEnvLines(text: String): Map<String, String> =
    text.lines().mapNotNull { line ->
        val t = line.trim()
        if (t.isEmpty() || t.startsWith("#")) return@mapNotNull null
        val i = t.indexOf('=')
        if (i <= 0) null else t.substring(0, i).trim() to t.substring(i + 1).trim()
    }.toMap()

private fun parseHeaderLines(text: String): Map<String, String> =
    text.lines().mapNotNull { line ->
        val t = line.trim()
        if (t.isEmpty() || t.startsWith("#")) return@mapNotNull null
        val i = t.indexOf(':').let { if (it > 0) it else t.indexOf('=') }
        if (i <= 0) null else t.substring(0, i).trim() to t.substring(i + 1).trim()
    }.toMap()

private fun envLines(map: Map<String, String>): String = map.entries.joinToString("\n") { "${it.key}=${it.value}" }
private fun headerLines(map: Map<String, String>): String = map.entries.joinToString("\n") { "${it.key}: ${it.value}" }

/** MCP servers in `~/.kiro/settings/mcp.json`. */
@Composable
fun KiroMcpPage(backend: KiroChatBackend) {
    val scope = rememberCoroutineScope()
    var servers by remember { mutableStateOf<List<KiroMcpServer>?>(null) }
    var path by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf(KiroMcpServer()) }
    var draftNameLocked by remember { mutableStateOf(false) }
    var envText by remember { mutableStateOf("") }
    var headersText by remember { mutableStateOf("") }
    var toRemove by remember { mutableStateOf<KiroMcpServer?>(null) }

    suspend fun reload() {
        loading = true
        backend.client.mcpServers()
            .onSuccess { servers = it; loadError = null }
            .onFailure { loadError = it.message ?: L.kiro.settings.mcpLoadFailed }
        loading = false
    }
    LaunchedEffect(Unit) { reload() }

    fun toast(text: String, ok: Boolean) {
        AppToastHelper.showToast(text, if (ok) ChatToastType.SUCCESS else ChatToastType.ERROR)
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ClaudeCard(Modifier.searchableSetting(
            SettingsSection.KIRO_PAGE, L.kiro.settings.mcpServers, hint = L.kiro.settings.mcpServersSubtitle,
            keywords = "mcp model context protocol servers tools stdio http", page = "MCP"
        )) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(L.kiro.settings.mcpServers, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    if (path.isNotBlank()) Text(path, fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (loading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else IconButton(onClick = { scope.launch { reload() } }) { Icon(Icons.Outlined.Refresh, L.kiro.settings.refresh) }
            }
            Spacer(Modifier.height(8.dp))
            val list = servers
            when {
                loadError != null -> Text(loadError!!, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                list == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = KiroAccent)
                    Spacer(Modifier.width(8.dp))
                    KiroMuted(L.kiro.settings.mcpLoadFailed)
                }
                list.isEmpty() -> KiroMuted(L.kiro.settings.noMcpServers)
                else -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    list.forEach { srv ->
                        val isBusy = busy == srv.name
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(srv.name, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                                val detail = if (srv.type == "http") srv.url else (listOf(srv.command) + srv.args).joinToString(" ")
                                Text(detail, fontSize = 11.5.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            if (isBusy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = KiroAccent)
                            else {
                                Switch(
                                    checked = !srv.disabled,
                                    onCheckedChange = { on ->
                                        busy = srv.name
                                        scope.launch {
                                            backend.client.toggleMcpServer(srv.name, !on)
                                                .onSuccess { reload(); toast(L.kiro.settings.saved, true) }
                                                .onFailure { toast(it.message ?: L.kiro.settings.mcpLoadFailed, false) }
                                            busy = null
                                        }
                                    },
                                    colors = SwitchDefaults.colors(checkedTrackColor = KiroAccent)
                                )
                                TextButton(onClick = {
                                    draft = srv
                                    draftNameLocked = true
                                    envText = envLines(srv.env)
                                    headersText = headerLines(srv.headers)
                                    showEditor = true
                                }) { Text(L.common.edit) }
                                IconButton(onClick = { toRemove = srv }) {
                                    Icon(Icons.Outlined.Delete, L.kiro.settings.delete, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = {
                    draft = KiroMcpServer()
                    draftNameLocked = false
                    envText = ""
                    headersText = ""
                    showEditor = true
                },
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Outlined.Add, null, Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(L.kiro.settings.addServer)
            }
            KiroMuted(L.kiro.settings.mcpRestartHint, Modifier.padding(top = 8.dp))
        }

        if (showEditor) ClaudeCard {
            Text(if (draftNameLocked) L.kiro.settings.editServer else L.kiro.settings.addServer, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = draft.name,
                onValueChange = { if (!draftNameLocked) draft = draft.copy(name = it) },
                label = { Text(L.kiro.settings.serverName) },
                singleLine = true,
                enabled = !draftNameLocked && busy == null,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = draft.type != "http",
                    enabled = busy == null,
                    onClick = { draft = draft.copy(type = "stdio") },
                    label = { Text(L.kiro.settings.localStdio, fontSize = 12.sp) }
                )
                FilterChip(
                    selected = draft.type == "http",
                    enabled = busy == null,
                    onClick = { draft = draft.copy(type = "http") },
                    label = { Text(L.kiro.settings.remoteHttp, fontSize = 12.sp) }
                )
            }
            Spacer(Modifier.height(8.dp))
            if (draft.type == "http") {
                OutlinedTextField(
                    value = draft.url,
                    onValueChange = { draft = draft.copy(url = it) },
                    label = { Text(L.kiro.settings.serverUrl) },
                    placeholder = { Text("https://example.com/mcp") },
                    singleLine = true,
                    enabled = busy == null,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = headersText,
                    onValueChange = { headersText = it },
                    label = { Text(L.kiro.settings.headers) },
                    placeholder = { Text(L.kiro.settings.headersHint) },
                    enabled = busy == null,
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                OutlinedTextField(
                    value = draft.command,
                    onValueChange = { draft = draft.copy(command = it) },
                    label = { Text(L.kiro.settings.command) },
                    placeholder = { Text("npx") },
                    singleLine = true,
                    enabled = busy == null,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(4.dp))
                KiroMuted(L.kiro.settings.commandArgsHint)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = draft.args.joinToString(" "),
                    onValueChange = { draft = draft.copy(args = it.trim().split(Regex("\\s+")).filter { a -> a.isNotBlank() }) },
                    label = { Text(L.kiro.settings.arguments) },
                    placeholder = { Text("-y @modelcontextprotocol/server-filesystem /sdcard") },
                    singleLine = true,
                    enabled = busy == null,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = envText,
                    onValueChange = { envText = it },
                    label = { Text(L.kiro.settings.environmentVariables) },
                    placeholder = { Text(L.kiro.settings.envHint) },
                    enabled = busy == null,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        val s = draft.copy(
                            name = draft.name.trim(), command = draft.command.trim(), url = draft.url.trim(),
                            env = parseEnvLines(envText), headers = parseHeaderLines(headersText)
                        )
                        val err = when {
                            s.name.isBlank() -> L.kiro.settings.serverNameRequired
                            s.type == "http" && !(s.url.startsWith("http://") || s.url.startsWith("https://")) -> L.kiro.settings.urlRequired
                            s.type != "http" && s.command.isBlank() -> L.kiro.settings.commandRequired
                            else -> null
                        }
                        if (err != null) {
                            toast(err, false)
                            return@Button
                        }
                        busy = s.name
                        scope.launch {
                            backend.client.saveMcpServer(s)
                                .onSuccess {
                                    showEditor = false
                                    toast(L.kiro.settings.saved, true)
                                    reload()
                                }
                                .onFailure { toast(it.message ?: L.kiro.settings.mcpLoadFailed, false) }
                            busy = null
                        }
                    },
                    enabled = busy == null,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)
                ) {
                    if (busy != null) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                    else Text(L.kiro.settings.save)
                }
                OutlinedButton(onClick = { showEditor = false }, enabled = busy == null, shape = RoundedCornerShape(12.dp)) {
                    Text(L.common.cancel)
                }
            }
        }
    }

    toRemove?.let { srv ->
        AlertDialog(
            onDismissRequest = { toRemove = null },
            title = { Text(L.kiro.settings.delete, fontWeight = FontWeight.Bold) },
            text = { Text(L.kiro.settings.removeServerConfirm(srv.name)) },
            confirmButton = {
                TextButton(onClick = {
                    toRemove = null
                    busy = srv.name
                    scope.launch {
                        backend.client.removeMcpServer(srv.name)
                            .onSuccess { reload(); toast(L.kiro.settings.saved, true) }
                            .onFailure { toast(it.message ?: L.kiro.settings.mcpLoadFailed, false) }
                        busy = null
                    }
                }) { Text(L.kiro.settings.delete, color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { toRemove = null }) { Text(L.common.cancel) } }
        )
    }
}

/** Skills (`~/.kiro/skills`) and Kiro Powers (`~/.kiro/powers`). */
@Composable
fun KiroSkillsPowersPage(backend: KiroChatBackend) {
    val scope = rememberCoroutineScope()
    var powers by remember { mutableStateOf<List<KiroPower>?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var source by remember { mutableStateOf("") }
    var installing by remember { mutableStateOf(false) }
    var busyName by remember { mutableStateOf<String?>(null) }
    var toRemove by remember { mutableStateOf<KiroPower?>(null) }

    suspend fun reload() {
        loading = true
        backend.client.powers()
            .onSuccess { powers = it; loadError = null }
            .onFailure { loadError = it.message ?: L.kiro.settings.powersLoadFailed }
        loading = false
    }
    LaunchedEffect(Unit) { reload() }

    fun toast(text: String, ok: Boolean) {
        AppToastHelper.showToast(text, if (ok) ChatToastType.SUCCESS else ChatToastType.ERROR)
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AgentSkillsPanel(AgentKind.KIRO, KiroAccent)

        ClaudeCard(Modifier.searchableSetting(
            SettingsSection.KIRO_PAGE, L.kiro.settings.powers, hint = L.kiro.settings.skillsPowersSubtitle,
            keywords = "powers plugins skills mcp install uninstall kiro powers", page = "SKILLS"
        )) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(L.kiro.settings.powers, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    KiroMuted(L.kiro.settings.powersHint)
                }
                if (loading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else IconButton(onClick = { scope.launch { reload() } }) { Icon(Icons.Outlined.Refresh, L.kiro.settings.refresh) }
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = source,
                    onValueChange = { source = it },
                    placeholder = { Text(L.kiro.settings.powerSource) },
                    singleLine = true,
                    enabled = !installing,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = {
                        val src = source.trim()
                        if (src.isBlank() || installing) return@Button
                        installing = true
                        scope.launch {
                            backend.client.installPower(src)
                                .onSuccess {
                                    source = ""
                                    toast(L.kiro.settings.powerInstalled, true)
                                    reload()
                                }
                                .onFailure { toast(it.message ?: L.kiro.settings.powersLoadFailed, false) }
                            installing = false
                        }
                    },
                    enabled = source.isNotBlank() && !installing,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)
                ) {
                    if (installing) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                    else Text(L.kiro.settings.installPower, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(L.kiro.settings.powersInstalled, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Spacer(Modifier.height(4.dp))
            val list = powers
            when {
                loadError != null -> Text(loadError!!, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                list == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = KiroAccent)
                    Spacer(Modifier.width(8.dp))
                    KiroMuted(L.kiro.settings.powersLoadFailed)
                }
                list.isEmpty() -> KiroMuted(L.kiro.settings.noPowers)
                else -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    list.forEach { p ->
                        val isBusy = busyName == p.name
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(p.title.ifBlank { p.name }, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                                if (p.description.isNotBlank()) KiroMuted(p.description, Modifier.padding(top = 1.dp))
                                if (p.name.isNotBlank() && p.name != p.title) Text(p.name, fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f))
                            }
                            if (isBusy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = KiroAccent)
                            else TextButton(onClick = { toRemove = p }, enabled = busyName == null) {
                                Text(L.kiro.settings.uninstall, color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
    }

    toRemove?.let { p ->
        AlertDialog(
            onDismissRequest = { toRemove = null },
            title = { Text(L.kiro.settings.uninstall, fontWeight = FontWeight.Bold) },
            text = { Text(L.kiro.settings.uninstallPowerConfirm(p.title.ifBlank { p.name })) },
            confirmButton = {
                TextButton(onClick = {
                    val name = p.name.ifBlank { p.title }
                    toRemove = null
                    busyName = name
                    scope.launch {
                        backend.client.uninstallPower(name)
                            .onSuccess { reload(); toast(L.kiro.settings.powerUninstalled, true) }
                            .onFailure { toast(it.message ?: L.kiro.settings.powersLoadFailed, false) }
                        busyName = null
                    }
                }) { Text(L.kiro.settings.uninstall, color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { toRemove = null }) { Text(L.common.cancel) } }
        )
    }
}

/** `~/.kiro/settings/permissions.yaml` (user-scoped rules for what Kiro may do without asking). */
@Composable
fun KiroPermissionsPage(backend: KiroChatBackend) {
    val scope = rememberCoroutineScope()
    val allowAll by backend.prefs.allowAll.collectAsState()
    var text by remember { mutableStateOf<String?>(null) }
    var path by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }

    suspend fun reload() {
        loading = true
        backend.client.permissions()
            .onSuccess {
                text = it.content
                path = it.path
                loadError = null
            }
            .onFailure { loadError = it.message ?: L.kiro.settings.permissionsLoadFailed }
        loading = false
    }
    LaunchedEffect(Unit) { reload() }

    fun toast(msg: String, ok: Boolean) = AppToastHelper.showToast(msg, if (ok) ChatToastType.SUCCESS else ChatToastType.ERROR)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ClaudeCard(Modifier.searchableSetting(
            SettingsSection.KIRO_PAGE, L.kiro.settings.allowEverything, hint = L.kiro.settings.allowEverythingHint,
            keywords = "yolo allow everything full control no ask auto approve trust-all-tools", page = "PERMISSIONS"
        )) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(L.kiro.settings.allowEverything, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    KiroMuted(L.kiro.settings.allowEverythingHint)
                }
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = allowAll,
                    onCheckedChange = { on ->
                        backend.setAllowAll(on)
                        toast(if (on) L.kiro.settings.allowEverythingOn else L.kiro.settings.allowEverythingOff, true)
                    },
                    colors = SwitchDefaults.colors(checkedTrackColor = KiroAccent)
                )
            }
            if (allowAll) {
                Spacer(Modifier.height(8.dp))
                KiroMuted(L.kiro.settings.allowEverythingNewChats)
            }
        }

        ClaudeCard(Modifier.searchableSetting(
            SettingsSection.KIRO_PAGE, L.kiro.settings.commandsPermissions, hint = L.kiro.settings.commandsPermissionsSubtitle,
            keywords = "permissions commands allow deny ask rules yaml shell tools permission", page = "PERMISSIONS"
        )) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(L.kiro.settings.commandsPermissions, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    if (path.isNotBlank()) Text(path, fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (loading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else IconButton(onClick = { scope.launch { reload() } }) { Icon(Icons.Outlined.Refresh, L.kiro.settings.refresh) }
            }
            Spacer(Modifier.height(8.dp))
            KiroMuted(L.kiro.settings.permissionsExplain)
            Spacer(Modifier.height(8.dp))
            Text(
                L.kiro.settings.permissionsExample,
                fontSize = 11.sp, lineHeight = 16.sp, fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f)).padding(10.dp)
            )
            Spacer(Modifier.height(10.dp))
            when {
                loadError != null -> Column {
                    Text(loadError!!, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { scope.launch { reload() } }) { Text(L.kiro.settings.refresh) }
                }
                text == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = KiroAccent)
                    Spacer(Modifier.width(8.dp))
                    KiroMuted(L.kiro.settings.permissionsLoadFailed)
                }
                else -> {
                    OutlinedTextField(
                        value = text.orEmpty(),
                        onValueChange = { text = it },
                        enabled = !saving,
                        textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.5.sp, lineHeight = 18.sp),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 190.dp)
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                saving = true
                                scope.launch {
                                    backend.client.savePermissions(text.orEmpty())
                                        .onSuccess { toast(L.kiro.settings.permissionsSaved, true); reload() }
                                        .onFailure { toast(it.message ?: L.kiro.settings.permissionsLoadFailed, false) }
                                    saving = false
                                }
                            },
                            enabled = !saving,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)
                        ) {
                            if (saving) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                            else Text(L.kiro.settings.save)
                        }
                        if (saving) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = KiroAccent)
                    }
                    if (text.isNullOrBlank()) {
                        KiroMuted(
                            if (allowAll) L.kiro.settings.emptyPermissionsYolo else L.kiro.settings.emptyPermissions,
                            Modifier.padding(top = 8.dp)
                        )
                    } else KiroMuted(L.kiro.settings.permissionsSavedHint, Modifier.padding(top = 8.dp))
                }
            }
        }
    }
}
