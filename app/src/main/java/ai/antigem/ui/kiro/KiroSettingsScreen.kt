package ai.antigem.ui.kiro

import ai.antigem.data.agent.kiro.KiroChatBackend
import ai.antigem.data.agent.kiro.KiroState
import ai.antigem.i18n.L
import ai.antigem.ui.agents.AgentMark
import ai.antigem.ui.claude.ClaudeCard
import ai.antigem.ui.components.AppToastHelper
import ai.antigem.ui.components.ChatToastType
import ai.antigem.ui.components.KiroAccent
import ai.antigem.ui.settings.SettingsRowItem
import ai.antigem.ui.settings.SettingsRowList
import ai.antigem.ui.settings.SettingsSection
import ai.antigem.ui.settings.search.searchableSetting
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/** The pages of Settings → Kiro (each opens from its row list). */
enum class KiroSettingsPage(private val titleText: () -> String, private val subtitleText: () -> String) {
    SERVER({ L.kiro.settings.kiroCli }, { L.kiro.settings.installUpdateOrRestartKiro }),
    ACCOUNT({ L.kiro.settings.account }, { L.kiro.settings.signInWithBuilderIdOrLog }),
    MCP({ L.kiro.settings.mcpServers }, { L.kiro.settings.mcpServersSubtitle }),
    SKILLS({ L.kiro.settings.skillsPowers }, { L.kiro.settings.skillsPowersSubtitle }),
    PERMISSIONS({ L.kiro.settings.commandsPermissions }, { L.kiro.settings.commandsPermissionsSubtitle });
    val title: String get() = titleText()
    val subtitle: String get() = subtitleText()
}

/** Settings → Kiro: one row per page, each with its current state. */
@Composable
fun KiroSettingsGroup(backend: KiroChatBackend, cardBg: Color, onOpen: (KiroSettingsPage) -> Unit) {
    val state by backend.state.collectAsState()
    val status by backend.status.collectAsState()
    val allowAll by backend.prefs.allowAll.collectAsState()
    var mcpServers by remember { mutableStateOf<List<ai.antigem.data.agent.kiro.KiroMcpServer>?>(null) }
    var skillCount by remember { mutableStateOf<Int?>(null) }
    var powerCount by remember { mutableStateOf<Int?>(null) }
    var customPermissions by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(Unit) {
        backend.refreshStatus()
        backend.client.mcpServers().onSuccess { mcpServers = it }
        ai.antigem.data.skills.AgentSkillsClient.list(ai.antigem.domain.model.AgentKind.KIRO).onSuccess { skillCount = it.skills.size }
        backend.client.powers().onSuccess { powerCount = it.size }
        backend.client.permissions().onSuccess { customPermissions = it.exists && it.content.isNotBlank() }
    }
    val st = status
    val serverValue = if (state == KiroState.READY) listOfNotNull(
        st?.version?.ifBlank { null }?.let { "kiro-cli $it" },
        when {
            st?.running == true -> L.kiro.settings.stateRunning
            st?.starting == true -> L.kiro.settings.stateStarting
            else -> L.kiro.settings.startsWhenNeeded
        }
    ).joinToString(" · ").ifBlank { state.label } else state.label
    val accountValue = when {
        state == KiroState.CHECKING || st?.auth_checked == false -> L.kiro.settings.checkingAccount
        st?.logged_in == true -> L.kiro.settings.signedInAs(st.account.ifBlank { "Builder ID" })
        else -> L.kiro.settings.notSignedIn
    }
    val accountColor = when {
        st?.logged_in == true -> KiroAccent
        state == KiroState.CHECKING || st?.auth_checked == false -> null
        else -> ai.antigem.theme.AppColors.warning
    }
    val mcpValue = when {
        mcpServers == null -> null
        mcpServers!!.isEmpty() -> L.kiro.settings.noMcpServers
        else -> {
            val on = mcpServers!!.count { !it.disabled }
            if (on > 0) L.kiro.settings.mcpServersOn(on) else L.common.off
        }
    }
    val skillsPowersValue = if (skillCount == null && powerCount == null) null
        else L.kiro.settings.powersSkillCount(skillCount ?: 0, powerCount ?: 0)
    val permissionsValue = if (allowAll) L.kiro.settings.yoloOn
        else customPermissions?.let { if (it) L.kiro.settings.custom else L.kiro.settings.defaultPolicy }
    SettingsRowList(
        cardBg = cardBg,
        groups = listOf(
            listOf(
                SettingsRowItem(
                    Icons.Outlined.Dns, KiroAccent, KiroSettingsPage.SERVER.title, serverValue,
                    if (state == KiroState.READY) KiroAccent else MaterialTheme.colorScheme.error
                ) { onOpen(KiroSettingsPage.SERVER) },
                SettingsRowItem(
                    Icons.Outlined.AccountCircle, KiroAccent, KiroSettingsPage.ACCOUNT.title, accountValue, accountColor
                ) { onOpen(KiroSettingsPage.ACCOUNT) }
            ),
            listOf(
                SettingsRowItem(Icons.Outlined.Hub, KiroAccent, KiroSettingsPage.MCP.title, mcpValue) { onOpen(KiroSettingsPage.MCP) },
                SettingsRowItem(Icons.Outlined.AutoAwesome, KiroAccent, KiroSettingsPage.SKILLS.title, skillsPowersValue) { onOpen(KiroSettingsPage.SKILLS) },
                SettingsRowItem(Icons.Outlined.Security, KiroAccent, KiroSettingsPage.PERMISSIONS.title, permissionsValue) { onOpen(KiroSettingsPage.PERMISSIONS) }
            )
        )
    )
}

/** One page of Settings → Kiro. */
@Composable
fun KiroSettingsScreen(
    backend: KiroChatBackend,
    page: KiroSettingsPage = KiroSettingsPage.SERVER
) {
    when (page) {
        KiroSettingsPage.SERVER -> KiroServerPage(backend)
        KiroSettingsPage.ACCOUNT -> KiroAccountPage(backend)
        KiroSettingsPage.MCP -> KiroMcpPage(backend)
        KiroSettingsPage.SKILLS -> KiroSkillsPowersPage(backend)
        KiroSettingsPage.PERMISSIONS -> KiroPermissionsPage(backend)
    }
}

@Composable
private fun Muted(text: String, modifier: Modifier = Modifier) =
    Text(text, fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f), modifier = modifier)

/** Install / update the Kiro CLI, start / restart / stop Kiro, its version and log. */
@Composable
private fun KiroServerPage(backend: KiroChatBackend) {
    val scope = rememberCoroutineScope()
    val state by backend.state.collectAsState()
    val status by backend.status.collectAsState()
    val job by backend.cliJob.collectAsState()
    val jobRunning = job?.running == true
    var loading by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }

    suspend fun reload() {
        loading = true
        backend.refreshStatus()
        backend.refreshCliJob()
        loading = false
    }
    LaunchedEffect(Unit) { reload() }
    LaunchedEffect(jobRunning) { if (!jobRunning && job != null) backend.refreshStatus() }
    fun done(okText: String): (String?) -> Unit = { err ->
        busy = false
        AppToastHelper.showToast(err ?: okText, if (err == null) ChatToastType.SUCCESS else ChatToastType.ERROR)
        scope.launch { reload() }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val st = status
        ClaudeCard(Modifier.searchableSetting(
            SettingsSection.KIRO_PAGE, L.kiro.settings.kiroCli, hint = L.kiro.settings.restartingOrStoppingEndsRepliesThat,
            keywords = "install update restart stop version cli", page = "SERVER"
        )) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AgentMark(ai.antigem.domain.model.AgentKind.KIRO, size = 40.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(L.kiro.settings.kiroCli, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text(
                        when {
                            st?.installed == true -> listOfNotNull(
                                st.version.ifBlank { null }?.let { "kiro-cli $it" },
                                when {
                                    st.starting -> L.kiro.settings.stateStarting
                                    st.running -> L.kiro.settings.stateRunning
                                    else -> L.kiro.settings.startsWhenNeeded
                                }
                            ).joinToString(" · ")
                            else -> state.label
                        },
                        fontSize = 12.sp, color = if (state == KiroState.READY) KiroAccent else MaterialTheme.colorScheme.error
                    )
                }
                if (loading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else IconButton(onClick = { scope.launch { reload() } }) { Icon(Icons.Outlined.Refresh, L.kiro.settings.refresh) }
            }
            st?.binary?.takeIf { it.isNotBlank() }?.let {
                Spacer(Modifier.height(4.dp))
                Text(it, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f))
                Muted(L.kiro.settings.theServerRunsThisKiroCli)
            }
            st?.start_error?.takeIf { it.isNotBlank() }?.let {
                Spacer(Modifier.height(6.dp))
                Text(it, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.error, maxLines = 4, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (st != null && !st.installed) {
                    Button(
                        onClick = { backend.startCliJob("install") },
                        enabled = !jobRunning,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)
                    ) { Text(if (jobRunning) L.kiro.settings.installing else L.kiro.settings.install) }
                } else if (st?.installed == true) {
                    OutlinedButton(onClick = { backend.startCliJob("update") }, enabled = !jobRunning, shape = RoundedCornerShape(12.dp)) {
                        Text(if (jobRunning && job?.kind == "update") L.kiro.settings.updating else L.kiro.settings.checkRepair)
                    }
                    OutlinedButton(
                        onClick = { busy = true; backend.restartServer(done(L.kiro.settings.kiroRestarted)) },
                        enabled = !busy && !jobRunning, shape = RoundedCornerShape(12.dp)
                    ) { Text(if (st.running) L.kiro.settings.restart else L.kiro.settings.start) }
                    if (st.running) OutlinedButton(
                        onClick = { busy = true; backend.stopServer(done(L.kiro.settings.kiroStopped)) },
                        enabled = !busy && !jobRunning, shape = RoundedCornerShape(12.dp)
                    ) { Text(L.kiro.settings.stop) }
                }
                if (jobRunning || busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = KiroAccent)
            }
            if (st?.installed == true) Muted(L.kiro.settings.restartingOrStoppingEndsRepliesThat, Modifier.padding(top = 8.dp))
            st?.error?.takeIf { it.isNotBlank() }?.let {
                Spacer(Modifier.height(6.dp))
                Text(it, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.error, maxLines = 6, overflow = TextOverflow.Ellipsis)
            }
            job?.let { j ->
                Spacer(Modifier.height(10.dp))
                Text(
                    "${when (j.kind) { "update" -> "Update"; else -> "Install" }}: " + when {
                        j.running -> "running…"
                        j.exit_code == 0 -> "done"
                        else -> "failed"
                    },
                    fontSize = 12.sp,
                    color = if (!j.running && j.exit_code != 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                )
                Text(
                    j.log.trim().lines().takeLast(if (showLog) 200 else 14).joinToString("\n"),
                    fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, lineHeight = 14.sp,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp).clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f)).padding(8.dp)
                )
                TextButton(onClick = { showLog = !showLog }) { Text(if (showLog) L.dsh.settings.showLess else L.dsh.settings.showTheWholeLog) }
            }
        }

        if (st != null && st.installed) ClaudeCard {
            Text(L.kiro.settings.thisDevice, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Spacer(Modifier.height(6.dp))
            Fact(L.kiro.settings.version, st.version.ifBlank { "—" }, true)
            if (st.sessions_dir.isNotBlank()) Fact(L.kiro.settings.sessionsFolder, st.sessions_dir, true)
            if (st.running) {
                Fact(L.kiro.settings.runningChats, st.running_sessions.toString(), true)
                if (st.pending_requests > 0) Fact(L.kiro.settings.pendingApprovals, st.pending_requests.toString(), true)
                if (st.uptime_seconds > 0) Fact(L.kiro.settings.upFor, L.kiro.settings.mMin(st.uptime_seconds / 60), true)
            }
        }

        if (st != null && st.logs.isNotEmpty()) ClaudeCard {
            Text(L.kiro.settings.recentLog, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Text(
                st.logs.takeLast(30).joinToString("\n"),
                fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, lineHeight = 14.sp,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp).clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f)).padding(8.dp)
            )
        }
    }
}

@Composable
private fun Fact(label: String, value: String, ok: Boolean) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 12.5.sp, modifier = Modifier.weight(1f))
        Text(
            value, fontSize = 12.5.sp, color = if (ok) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f) else MaterialTheme.colorScheme.error,
            maxLines = 1, overflow = TextOverflow.Ellipsis
        )
    }
}

/** Builder ID sign-in (device code) and sign-out. */
@Composable
private fun KiroAccountPage(backend: KiroChatBackend) {
    val context = LocalContext.current
    val state by backend.state.collectAsState()
    val status by backend.status.collectAsState()
    val job by backend.loginJob.collectAsState()
    val running = job?.running == true
    var loading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        backend.refreshStatus()
        backend.refreshLoginJob()
    }
    LaunchedEffect(running) { if (!running && job != null) backend.refreshStatus() }
    fun copy(label: String, text: String, toast: String) {
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.setPrimaryClip(ClipData.newPlainText(label, text))
        AppToastHelper.showToast(toast, ChatToastType.SUCCESS)
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val st = status
        ClaudeCard(Modifier.searchableSetting(
            SettingsSection.KIRO_PAGE, L.kiro.settings.account, hint = L.kiro.settings.signInWithBuilderIdOrLog,
            keywords = "login logout sign in builder id google github social subscription device code account", page = "ACCOUNT"
        )) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AgentMark(ai.antigem.domain.model.AgentKind.KIRO, size = 40.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(L.kiro.settings.account, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    when {
                        state == KiroState.CHECKING || st?.auth_checked == false -> Text(L.kiro.settings.checkingAccount, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                        st?.logged_in == true -> Text(L.kiro.settings.signedInAs(st.account.ifBlank { "Builder ID" }), fontSize = 12.sp, color = KiroAccent)
                        else -> Text(L.kiro.settings.notSignedIn, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                    }
                }
                if (loading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else IconButton(onClick = {
                    scope.launch {
                        loading = true
                        backend.refreshStatus()
                        backend.refreshLoginJob()
                        loading = false
                    }
                }) { Icon(Icons.Outlined.Refresh, L.kiro.settings.refresh) }
            }
            Spacer(Modifier.height(10.dp))
            val runningProvider = if (running) job?.provider.orEmpty() else ""
            fun loginLabel(provider: String, normal: String) = if (runningProvider == provider) L.kiro.settings.waitingForSignIn else normal
            if (st?.logged_in == true) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { backend.logout() }, enabled = !running, shape = RoundedCornerShape(12.dp)) { Text(L.kiro.settings.signOut) }
                    if (running) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = KiroAccent)
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { backend.startLogin("builder") },
                        enabled = !running && state != KiroState.CHECKING,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(loginLabel("builder", L.kiro.settings.signInWithBuilderId)) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { backend.startLogin("google") },
                            enabled = !running && state != KiroState.CHECKING,
                            shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f)
                        ) { Text(loginLabel("google", L.kiro.settings.signInWithGoogle), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        OutlinedButton(
                            onClick = { backend.startLogin("github") },
                            enabled = !running && state != KiroState.CHECKING,
                            shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f)
                        ) { Text(loginLabel("github", L.kiro.settings.signInWithGitHub), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                    if (running) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = KiroAccent)
                        Text(L.kiro.settings.waitingForSignIn, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                    }
                }
            }
            Muted(L.kiro.settings.signInMethodsHint, Modifier.padding(top = 8.dp))
        }

        val j = job
        if (j != null && (j.running || j.code.isNotBlank() || j.error.isNotBlank())) {
            ClaudeCard {
                Text(
                    when (j.provider) {
                        "google" -> L.kiro.settings.signInWithGoogle
                        "github" -> L.kiro.settings.signInWithGitHub
                        else -> L.kiro.settings.signInWithBuilderId
                    },
                    fontWeight = FontWeight.Bold, fontSize = 14.sp
                )
                if (j.running && j.code.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(L.kiro.settings.openTheLinkAndEnterTheCode, fontSize = 12.5.sp, lineHeight = 17.sp)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        j.code, fontSize = 24.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace,
                        color = KiroAccent, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .background(KiroAccent.copy(alpha = 0.10f)).padding(vertical = 10.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { copy(L.common.kiro, j.code, L.kiro.settings.codeCopied) }, shape = RoundedCornerShape(12.dp)) {
                            Icon(Icons.Outlined.ContentCopy, null, Modifier.size(15.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(L.kiro.settings.copyCode)
                        }
                        if (j.url.isNotBlank()) OutlinedButton(
                            onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(j.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } },
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Outlined.OpenInBrowser, null, Modifier.size(15.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(L.kiro.settings.openLink)
                        }
                    }
                    if (j.url.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(j.url, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                        TextButton(onClick = { copy(L.common.kiro, j.url, L.kiro.settings.linkCopied) }) { Text(L.kiro.settings.copyLink) }
                    }
                }
                if (j.error.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(j.error.take(400), fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                }
                if (j.log.isNotBlank() && !j.running) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        j.log.takeLast(1200), fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, lineHeight = 14.sp,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f)).padding(8.dp)
                    )
                }
            }
        }
    }
}
