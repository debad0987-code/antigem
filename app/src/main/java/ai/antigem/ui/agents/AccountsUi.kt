package ai.antigem.ui.agents

import ai.antigem.data.agent.claude.ClaudeCliStatus
import ai.antigem.data.agent.codex.CodexAccount
import ai.antigem.data.remote.AgyHubClient
import ai.antigem.domain.model.AgentKind
import ai.antigem.i18n.L
import ai.antigem.ui.components.AgentLogo
import ai.antigem.ui.components.AppModalBottomSheet
import ai.antigem.ui.components.label
import ai.antigem.ui.drawer.parseProfileAvatarModel
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SwitchAccount
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import coil.compose.SubcomposeAsyncImage

/**
 * "Sign out of [agentName]?" with Sign out / Cancel, shown before every agent sign-out (a sign-out button can appear right
 * where Check or Sign in was a moment ago, so a quick extra tap must not sign the user out). [account]: the email, if known.
 */
@Composable
fun ConfirmSignOutDialog(agentName: String, account: String?, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(L.agents.accountsUi.signOutOfAgent(agentName)) },
        text = {
            Column {
                account?.takeIf { it.isNotBlank() }?.let {
                    Text(it, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                }
                Text(L.agents.accountsUi.youWillHaveToSignIn(agentName))
            }
        },
        confirmButton = {
            TextButton(onClick = { onDismiss(); onConfirm() }) { Text(L.common.signOut, color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(L.common.cancel) } }
    )
}

private class Profile(
    val entry: AgentStatusEntry,
    val facts: List<String>,
    val onSettings: () -> Unit,
    val identity: String? = null,
    val displayName: String? = null,
    val picture: String? = null,
    val canSignOut: Boolean = false
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountsDialog(
    currentAgent: AgentKind,
    agy: AgentStatusEntry?,
    claude: AgentStatusEntry?,
    agyAuth: AgyHubClient.AgyAuthInfo,
    claudeStatus: ClaudeCliStatus?,
    onAgySignOut: () -> Unit,
    onAgyCancelSignIn: () -> Unit,
    onAgySettings: () -> Unit = {},
    onClaudeSignOut: () -> Unit,
    onClaudeSettings: () -> Unit,
    onDismiss: () -> Unit,
    openCode: AgentStatusEntry? = null,
    /** Version, connected providers, model count. */
    openCodeFacts: List<String> = emptyList(),
    onOpenCodeSettings: () -> Unit = {},
    codex: AgentStatusEntry? = null,
    codexAccount: CodexAccount? = null,
    /** Plan, version, usage. */
    codexFacts: List<String> = emptyList(),
    onCodexSignOut: () -> Unit = {},
    onCodexSettings: () -> Unit = {},
    dsh: AgentStatusEntry? = null,
    /** Version, default provider. */
    dshFacts: List<String> = emptyList(),
    onDshSettings: () -> Unit = {},
    kiro: AgentStatusEntry? = null,
    /** CLI version, binary. */
    kiroFacts: List<String> = emptyList(),
    onKiroSettings: () -> Unit = {}
) {
    // the agent whose Sign out was tapped: asks first
    var confirmSignOut by remember { mutableStateOf<AgentKind?>(null) }
    // Antigravity saved accounts (save / switch / add / delete) in a popup, without going through Settings
    var showAgyAccounts by remember { mutableStateOf(false) }
    val provider by ai.antigem.data.agent.agy.AgyProvider.state.collectAsState()
    val customAgy = (provider.enabled || provider.pending) && ai.antigem.data.agent.agy.AgyProvider.local()
    val profiles = listOfNotNull(
        agy?.let { entry ->
            // Only ask the bridge for a CLI version when this provider is enabled.
            val agyCli by ai.antigem.data.remote.BridgeInfo.agyCli.collectAsState()
            LaunchedEffect(Unit) { ai.antigem.data.remote.BridgeInfo.refreshAgyCli() }
            val agyVersion = agyCli?.takeIf { it.installed }?.version?.let { v ->
                Regex("\\d+(\\.\\d+)+\\S*").find(v)?.value ?: v.takeIf { it.isNotBlank() }
            }
            Profile(
                entry,
                facts = listOfNotNull(
                    agyAuth.userTier.ifBlank { agyAuth.planName }.takeIf { entry.isReady && it.isNotBlank() },
                    agyVersion?.let { "CLI $it" }
                ),
                onSettings = onAgySettings,
                identity = agyAuth.email.takeIf { entry.isReady },
                displayName = agyAuth.displayName.takeIf { entry.isReady },
                picture = agyAuth.profilePictureUrl?.takeIf { entry.isReady && it.isNotBlank() },
                canSignOut = entry.isReady && !customAgy
            )
        },
        claude?.let { entry ->
            val auth = claudeStatus?.auth
            val signedIn = entry.isReady && auth?.loggedIn == true
            Profile(
                entry,
                facts = listOfNotNull(
                    auth?.subscriptionType?.takeIf { signedIn }?.let { claudePlanLabel(it) },
                    claudeStatus?.version?.substringBefore(" ")?.let { "CLI $it" }
                ),
                onSettings = onClaudeSettings,
                identity = when {
                    signedIn -> auth?.email
                    entry.isReady -> L.common.apiConfigured
                    else -> null
                },
                canSignOut = signedIn
            )
        },
        openCode?.let { Profile(it, openCodeFacts, onOpenCodeSettings) },
        codex?.let { entry ->
            Profile(
                entry,
                facts = if (entry.isReady && codexAccount == null) emptyList() else codexFacts,
                onSettings = onCodexSettings,
                identity = when {
                    !entry.isReady -> null
                    codexAccount == null -> entry.detail
                    codexAccount.isApiKey -> L.codex.settings.openaiApiKey
                    else -> codexAccount.email
                },
                canSignOut = entry.isReady && codexAccount != null
            )
        },
        dsh?.let { Profile(it, dshFacts, onDshSettings) },
        kiro?.let { Profile(it, kiroFacts, onKiroSettings) }
    ).sortedByDescending { it.entry.agent == currentAgent }
    val first = profiles.firstOrNull()?.entry?.agent
    if (first == null) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    var expanded by rememberSaveable(first) { mutableStateOf<AgentKind?>(first) }
    AppModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)),
        shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 22.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                L.agents.accountsUi.accounts, fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f).semantics { heading() }
            )
            IconButton(onClick = onDismiss) {
                Icon(Icons.Outlined.Close, L.common.close, Modifier.size(20.dp))
            }
        }
        Column(
            Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp).padding(top = 6.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            profiles.forEach { profile ->
                val agent = profile.entry.agent
                key(agent) {
                    ProfileRow(
                        profile = profile,
                        expanded = expanded == agent,
                        onToggle = { expanded = if (expanded == agent) null else agent },
                        onSwitch = if (customAgy) null else ({ showAgyAccounts = true }),
                        onCancelSignIn = onAgyCancelSignIn,
                        onSignOut = { confirmSignOut = agent },
                        onDismiss = onDismiss
                    )
                }
            }
        }
    }
    if (!customAgy && showAgyAccounts && agy != null) {
        Dialog(onDismissRequest = { showAgyAccounts = false }) {
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(10.dp)) {
                    // same card as Settings > Antigravity > Account & CLI: save, switch, add, delete, with its prompts
                    AgyAccountsCard(agy, agyAuth)
                    TextButton(onClick = { showAgyAccounts = false }, modifier = Modifier.align(Alignment.End)) { Text(L.common.close) }
                }
            }
        }
    }
    confirmSignOut?.let { agent ->
        ConfirmSignOutDialog(
            agentName = agent.label(),
            account = when (agent) {
                AgentKind.AGY -> agyAuth.email
                AgentKind.CLAUDE -> claudeStatus?.auth?.email
                AgentKind.CODEX -> codexAccount?.email
                else -> null
            },
            onConfirm = {
                when (agent) {
                    AgentKind.AGY -> { onAgySignOut(); onDismiss() }
                    AgentKind.CLAUDE -> onClaudeSignOut()
                    AgentKind.CODEX -> onCodexSignOut()
                    else -> {}
                }
            },
            onDismiss = { confirmSignOut = null }
        )
    }
}

@Composable
private fun ProfileImage(profile: Profile) {
    val agent = profile.entry.agent
    val picture = profile.picture
    if (picture != null) {
        SubcomposeAsyncImage(
            model = remember(picture) { parseProfileAvatarModel(picture) },
            contentDescription = null,
            modifier = Modifier.size(38.dp).clip(CircleShape),
            contentScale = ContentScale.Crop,
            loading = { AgentLogo(agent, Modifier.padding(6.dp).size(26.dp)) },
            error = { AgentLogo(agent, Modifier.padding(6.dp).size(26.dp)) }
        )
    } else {
        Box(Modifier.size(38.dp), contentAlignment = Alignment.Center) {
            AgentLogo(agent, Modifier.size(26.dp))
        }
    }
}

/** The header remains readable when a long provider status wraps onto its own line. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProfileRow(
    profile: Profile,
    expanded: Boolean,
    onToggle: () -> Unit,
    onSwitch: (() -> Unit)?,
    onCancelSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onDismiss: () -> Unit
) {
    val entry = profile.entry
    val agy = entry.agent == AgentKind.AGY
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(18.dp)
    val state = if (expanded) L.components.a11y.expanded else L.components.a11y.collapsed
    Column(
        Modifier.fillMaxWidth().clip(shape)
            .background(if (expanded) colors.onSurface.copy(alpha = .055f) else Color.Transparent)
    ) {
        Row(
            Modifier.fillMaxWidth().semantics { stateDescription = state }
                .clickable(
                    role = Role.Button, onClickLabel = if (expanded) L.common.collapse else L.common.expand,
                    onClick = onToggle
                )
                .padding(horizontal = 10.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ProfileImage(profile)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(entry.agent.label(), fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
                    Row(Modifier.heightIn(min = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(6.dp).background(entry.color, CircleShape))
                        Spacer(Modifier.width(5.dp))
                        Text(entry.label, color = colors.onSurfaceVariant, fontSize = 12.sp, lineHeight = 16.sp)
                    }
                }
                val name = profile.displayName?.takeIf { it.isNotBlank() && it != profile.identity }
                if (name != null) Text(name, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                profile.identity?.takeIf { it.isNotBlank() }?.let {
                    Text(
                        it, fontSize = 12.5.sp, color = colors.onSurfaceVariant,
                        maxLines = if (expanded) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Icon(
                if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                null, Modifier.size(18.dp), tint = colors.onSurfaceVariant
            )
        }
        if (expanded) {
            val details = profile.facts.filter { it.isNotBlank() }.joinToString("  ·  ")
            if (details.isNotEmpty()) {
                Text(
                    details, fontSize = 12.sp, lineHeight = 17.sp, color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(start = 58.dp, end = 12.dp, bottom = 10.dp)
                )
            }
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 14.dp),
                thickness = .5.dp, color = colors.onSurface.copy(alpha = .1f)
            )
            FlowRow(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (!profile.canSignOut) {
                    entry.action?.let { action ->
                        AccountAction(action.label, primary = true) {
                            action.onClick()
                            if (!(agy && entry.pending)) onDismiss()
                        }
                        if (agy && onSwitch != null && entry.pending) AccountAction(L.common.cancel, onClick = onCancelSignIn)
                    }
                }
                if (agy && onSwitch != null) {
                    AccountAction(L.agents.agyAccountsUi.switch, Icons.Outlined.SwitchAccount, primary = entry.isReady, onClick = onSwitch)
                }
                AccountAction(L.common.settings, Icons.Outlined.Settings) {
                    profile.onSettings()
                    onDismiss()
                }
                if (profile.canSignOut) {
                    AccountAction(L.common.signOut, Icons.AutoMirrored.Outlined.Logout, danger = true, onClick = onSignOut)
                }
            }
        }
    }
}

@Composable
private fun AccountAction(
    label: String,
    icon: ImageVector? = null,
    primary: Boolean = false,
    danger: Boolean = false,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    TextButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
        colors = ButtonDefaults.textButtonColors(
            containerColor = if (primary) colors.primary else Color.Transparent,
            contentColor = when {
                danger -> colors.error
                primary -> colors.onPrimary
                else -> colors.onSurface
            }
        )
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(16.dp))
            Spacer(Modifier.width(5.dp))
        }
        Text(label, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
    }
}
