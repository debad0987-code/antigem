package ai.antigem.ui.teams

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import ai.antigem.data.teams.FreshCard
import ai.antigem.data.teams.FreshRule
import ai.antigem.data.teams.TeamCore
import ai.antigem.data.teams.health.MemberHealth
import ai.antigem.domain.model.AgentKind
import ai.antigem.ui.chat.ChatViewModel
import ai.antigem.i18n.L
import ai.antigem.ui.settings.SettingsSection
import ai.antigem.ui.settings.search.searchableSetting
import kotlinx.coroutines.launch
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import ai.antigem.ui.components.mergedIntoRow
import ai.antigem.ui.components.toggleRowSemantics

/** Settings → Teams (docs/teams/08-ui.md): fresh chats per agent and per model (02-runtime.md § Fresh chats), the chat list. */
@Composable
fun TeamsSettings(vm: ChatViewModel, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
        TeamsTopBar(title = L.teams.settings.teamsSettings, onBack = onBack)
        TeamsSettingsContent(vm, Modifier.weight(1f))
    }
}

/** The settings themselves: on the Teams page (Teams ⋮ → Settings) and in the app's Settings → Teams. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TeamsSettingsContent(vm: ChatViewModel, modifier: Modifier = Modifier, onOpenTeams: (() -> Unit)? = null) {
    val startupState by TeamCore.startupState.collectAsState()
    val company by TeamCore.company.collectAsState()
    val enabled by vm.enabledAgents.collectAsState()
    val agents = AgentKind.entries.filter { it != AgentKind.LOCAL && it != AgentKind.KIRO && it in enabled }
    var newModelCard by remember { mutableStateOf<AgentKind?>(null) }
    var newModelId by remember { mutableStateOf("") }
    fun save(key: String, card: FreshCard?) {
        TeamCore.saveCompany(company.copy(fresh = if (card == null) company.fresh - key else company.fresh + (key to card)))
    }
    Column(modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            // in the app's Settings: the way to the Teams page itself (members, teams, chats live there)
            onOpenTeams?.let { open ->
                Card(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp).clickable(onClick = open)) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Outlined.Groups, contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(L.teams.settings.openTheTeamsPage, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(L.teams.settings.addMembersAndTeamsSeeTheir, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                            contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (startupState != TeamCore.StartupState.READY) return@Column
            Row(Modifier.searchableSetting(
                SettingsSection.TEAMS, L.teams.settings.showTeamChatsInTheChat, hint = L.teams.settings.chatsMembersMakeThemselvesGroupsTasks,
                keywords = "list hide show"
            ).fillMaxWidth().toggleRowSemantics(company.showTeamChatsInList, { TeamCore.saveCompany(company.copy(showTeamChatsInList = it)) }).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(L.teams.settings.showTeamChatsInTheChat, style = MaterialTheme.typography.bodyLarge)
                    Text(L.teams.settings.chatsMembersMakeThemselvesGroupsTasks,
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = company.showTeamChatsInList, onCheckedChange = { TeamCore.saveCompany(company.copy(showTeamChatsInList = it)) }, modifier = Modifier.mergedIntoRow())
            }
            SafetySettings()
            GrowthSettings()
            Text(L.teams.settings.freshChats, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.searchableSetting(
                SettingsSection.TEAMS, L.teams.settings.freshChats, hint = L.teams.settings.aiProvidersKeepAChatsStart, keywords = "new chat context reset summary"
            ).padding(top = 12.dp))
            Text(
                L.teams.settings.aiProvidersKeepAChatsStart,
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            agents.forEach { a ->
                FreshCardEditor(MemberHealth.agentName(a), company.fresh[a.name], onChange = { save(a.name, it) })
            }
            val modelCards = company.fresh.keys.filter { ':' in it }.sorted()
            modelCards.forEach { key ->
                val agent = runCatching { AgentKind.valueOf(key.substringBefore(':')) }.getOrNull()
                FreshCardEditor("${agent?.let { MemberHealth.agentName(it) } ?: key.substringBefore(':')} · ${key.substringAfter(':')}",
                    company.fresh[key], onChange = { save(key, it) }, onRemove = { save(key, null) })
            }
            Text(L.teams.settings.addACardForOneModel, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.searchableSetting(
                SettingsSection.TEAMS, L.teams.settings.addACardForOneModel, keywords = "fresh chats per model"
            ).padding(top = 12.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                agents.forEach { a -> FilterChip(selected = newModelCard == a, onClick = { newModelCard = a }, label = { Text(MemberHealth.agentName(a)) }) }
            }
            newModelCard?.let { a ->
                val models = MemberHealth.modelsOf(vm, a)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    models.forEach { m -> FilterChip(selected = newModelId == m.id, onClick = { newModelId = m.id }, label = { Text(m.displayName.ifBlank { m.id }) }) }
                }
                OutlinedTextField(value = newModelId, onValueChange = { newModelId = it }, label = { Text(L.teams.settings.modelId) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                TextButton(enabled = newModelId.isNotBlank(), onClick = {
                    save("${a.name}:${newModelId.trim()}", company.fresh[a.name] ?: FreshCard())
                    newModelCard = null; newModelId = ""
                }) { Text(L.teams.settings.addCard) }
            }
            Spacer(Modifier.height(48.dp))
    }
}

/** One fresh-chat card: every setting of [FreshCard] (null = the defaults). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FreshCardEditor(title: String, card0: FreshCard?, onChange: (FreshCard?) -> Unit, onRemove: (() -> Unit)? = null) {
    val card = card0 ?: FreshCard()
    var open by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        Column(Modifier.padding(12.dp)) {
            Row(Modifier.fillMaxWidth().clickable { open = !open }, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(summaryOf(card) + if (card0 == null) " (default)" else "", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(if (open) L.teams.settings.close else L.teams.settings.change, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
            if (!open) return@Column
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                listOf("smart" to L.teams.settings.smart, "continue" to L.teams.settings.alwaysContinue, "fresh" to L.teams.settings.alwaysStartFresh).forEach { (k, label) ->
                    FilterChip(selected = card.mode == k, onClick = { onChange(card.copy(mode = k)) }, label = { Text(label) })
                }
            }
            Text(L.teams.settings.rulesTheFirstMatchStartsFresh, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
            card.rules.forEachIndexed { i, r ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    NumberField(L.teams.settings.idleMinutes, r.idleMinutes, Modifier.weight(1f)) { v -> onChange(card.copy(rules = card.rules.toMutableList().also { it[i] = r.copy(idleMinutes = v.coerceIn(1, 10_080)) })) }
                    Spacer(Modifier.width(8.dp))
                    NumberField(L.teams.settings.biggerThanTokens, r.minTokens, Modifier.weight(1f)) { v -> onChange(card.copy(rules = card.rules.toMutableList().also { it[i] = r.copy(minTokens = v.coerceAtLeast(0)) })) }
                    if (card.rules.size > 1) TextButton(onClick = { onChange(card.copy(rules = card.rules.filterIndexed { j, _ -> j != i })) }) { Text(L.teams.settings.remove) }
                }
            }
            TextButton(onClick = { onChange(card.copy(rules = card.rules + FreshRule(240, 0))) }) { Text(L.teams.settings.addRule) }
            Row {
                NumberField(L.teams.settings.alwaysContinueBelowTokens, card.neverBelowTokens, Modifier.weight(1f)) { onChange(card.copy(neverBelowTokens = it.coerceAtLeast(0))) }
                Spacer(Modifier.width(8.dp))
                NumberField(L.teams.settings.hardLimitTokens0Off, card.hardLimitTokens, Modifier.weight(1f)) { onChange(card.copy(hardLimitTokens = it.coerceAtLeast(0))) }
            }
            Text(L.teams.settings.appliesTo, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
            FlowRow {
                Check(L.teams.settings.yourChats, card.dms) { onChange(card.copy(dms = it)) }
                Check(L.teams.settings.groupsAndTeamChats, card.chats) { onChange(card.copy(chats = it)) }
                Check(L.teams.settings.membersSideChats, card.side) { onChange(card.copy(side = it)) }
                Check(L.teams.settings.tasks, card.tasks) { onChange(card.copy(tasks = it)) }
            }
            Row {
                NumberField(L.teams.settings.summarySizeTokens, card.summaryTokens, Modifier.weight(1f)) { onChange(card.copy(summaryTokens = it.coerceIn(300, 8_000))) }
                Spacer(Modifier.width(8.dp))
                NumberField(L.teams.settings.lastLinesKept, card.keepLines, Modifier.weight(1f)) { onChange(card.copy(keepLines = it.coerceIn(0, 50))) }
            }
            Text(L.teams.settings.theFreshChatAlsoGets, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
            FlowRow {
                Check(L.teams.settings.whatItDidElsewhere, card.withLifeLog) { onChange(card.copy(withLifeLog = it)) }
                Check(L.teams.settings.openTasks, card.withOpenTasks) { onChange(card.copy(withOpenTasks = it)) }
                Check(L.teams.settings.matchingNotes, card.withNotes) { onChange(card.copy(withNotes = it)) }
            }
            OutlinedTextField(value = card.summaryModel, onValueChange = { onChange(card.copy(summaryModel = it.trim())) },
                label = { Text(L.teams.settings.modelThatWritesTheSummaryEmpty) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth().toggleRowSemantics(card.showInChat, { onChange(card.copy(showInChat = it)) }), verticalAlignment = Alignment.CenterVertically) {
                Text(L.teams.settings.showWhenAChatStartedFresh, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Switch(checked = card.showInChat, onCheckedChange = { onChange(card.copy(showInChat = it)) }, modifier = Modifier.mergedIntoRow())
            }
            Row {
                TextButton(onClick = { onChange(null) }) { Text(L.teams.settings.backToDefaults) }
                onRemove?.let { TextButton(onClick = it) { Text(L.teams.settings.removeCard) } }
            }
        }
    }
}

private fun summaryOf(c: FreshCard): String = when (c.mode) {
    "continue" -> L.teams.settings.alwaysContinuesTheSameChat
    "fresh" -> L.teams.settings.startsFreshAfterValueMinIdle(c.rules.firstOrNull()?.idleMinutes ?: 60)
    else -> c.rules.joinToString("; ") { L.teams.settings.afterIdleminutesMinIdleWhenOver(it.idleMinutes, it.minTokens / 1000) }
        .replaceFirstChar { it.uppercase() } + if (c.hardLimitTokens > 0) L.teams.settings.alwaysOverValueK(c.hardLimitTokens / 1000) else ""
}

@Composable
private fun Check(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    // TalkBack: one item ("label, checked, checkbox"), the box itself isn't a second stop; touch is as before
    Row(Modifier.toggleable(value = checked, role = Role.Checkbox, onValueChange = onChange).padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = onChange, modifier = Modifier.mergedIntoRow())
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

/** A whole-number field that saves when the text is a number. */
@Composable
private fun NumberField(label: String, value: Int, modifier: Modifier = Modifier, onValue: (Int) -> Unit) {
    var text by remember(value) { mutableStateOf(value.toString()) }
    OutlinedTextField(
        value = text,
        onValueChange = { t -> text = t.filter { it.isDigit() }.take(7); text.toIntOrNull()?.let(onValue) },
        label = { Text(label) }, singleLine = true, modifier = modifier,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
    )
}


/** Notifications, quiet hours, the daily budget, access for everyone, "Always allow" rules (docs/teams/06 § Step 5, 09). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SafetySettings() {
    val company by TeamCore.company.collectAsState()
    val version by TeamCore.version.collectAsState()
    fun save(c: ai.antigem.data.teams.CompanySettings) = TeamCore.saveCompany(c)
    Text(L.teams.settings.notifications, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.searchableSetting(
        SettingsSection.TEAMS, L.teams.settings.notifications, hint = L.teams.settings.smartRepliesAndResultsYouAsked, keywords = "alerts notify"
    ).padding(top = 12.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("smart" to L.teams.settings.smart, "needs_you" to L.teams.settings.onlyWhenWorkWaitsOnMe, "off" to L.teams.settings.off).forEach { (k, label) ->
            FilterChip(selected = company.notifyMode == k, onClick = { save(company.copy(notifyMode = k)) }, label = { Text(label) })
        }
    }
    Text(L.teams.settings.smartRepliesAndResultsYouAsked,
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    val q = company.quiet
    Row(Modifier.searchableSetting(SettingsSection.TEAMS, L.teams.settings.quietWhileDoNotDisturbIs, keywords = "dnd silent")
        .fillMaxWidth().toggleRowSemantics(q.followDnd, { save(company.copy(quiet = q.copy(followDnd = it))) }).padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(L.teams.settings.quietWhileDoNotDisturbIs, modifier = Modifier.weight(1f))
        Switch(checked = q.followDnd, onCheckedChange = { save(company.copy(quiet = q.copy(followDnd = it))) }, modifier = Modifier.mergedIntoRow())
    }
    Row(Modifier.searchableSetting(SettingsSection.TEAMS, L.teams.settings.myOwnQuietHours, keywords = "schedule night silent")
        .fillMaxWidth().toggleRowSemantics(q.ownHours, { save(company.copy(quiet = q.copy(ownHours = it))) }), verticalAlignment = Alignment.CenterVertically) {
        Text(L.teams.settings.myOwnQuietHours, modifier = Modifier.weight(1f))
        Switch(checked = q.ownHours, onCheckedChange = { save(company.copy(quiet = q.copy(ownHours = it))) }, modifier = Modifier.mergedIntoRow())
    }
    if (q.ownHours) Row {
        OutlinedTextField(value = q.from, onValueChange = { v -> if (Regex("\\d{0,2}:?\\d{0,2}").matches(v)) save(company.copy(quiet = q.copy(from = v))) },
            label = { Text(L.teams.settings.fromHhMm) }, singleLine = true, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        OutlinedTextField(value = q.to, onValueChange = { v -> if (Regex("\\d{0,2}:?\\d{0,2}").matches(v)) save(company.copy(quiet = q.copy(to = v))) },
            label = { Text(L.teams.settings.toHhMm) }, singleLine = true, modifier = Modifier.weight(1f))
    }
    Row(Modifier.searchableSetting(
        SettingsSection.TEAMS, L.teams.settings.stillTellMeWhenWorkWaits, hint = L.teams.settings.duringQuietHoursEverythingElseWaits, keywords = "blocked approval"
    ).fillMaxWidth().toggleRowSemantics(q.stillBlocked, { save(company.copy(quiet = q.copy(stillBlocked = it))) }), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(L.teams.settings.stillTellMeWhenWorkWaits)
            Text(L.teams.settings.duringQuietHoursEverythingElseWaits, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = q.stillBlocked, onCheckedChange = { save(company.copy(quiet = q.copy(stillBlocked = it))) }, modifier = Modifier.mergedIntoRow())
    }
    // off unless the user turns it on (docs/teams/06-notifications.md § Step 5)
    val ms = company.morning
    Row(Modifier.searchableSetting(
        SettingsSection.TEAMS, L.teams.settings.morningSummary, hint = L.teams.settings.oneQuietNotificationAtThisTime, keywords = "daily digest"
    ).fillMaxWidth().toggleRowSemantics(ms.on, { save(company.copy(morning = ms.copy(on = it))) }).padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(L.teams.settings.morningSummary)
            Text(L.teams.settings.oneQuietNotificationAtThisTime, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = ms.on, onCheckedChange = { save(company.copy(morning = ms.copy(on = it))) }, modifier = Modifier.mergedIntoRow())
    }
    if (ms.on) OutlinedTextField(value = ms.at, onValueChange = { v -> if (Regex("\\d{0,2}:?\\d{0,2}").matches(v)) save(company.copy(morning = ms.copy(at = v))) },
        label = { Text(L.teams.settings.timeHhMm) }, singleLine = true, modifier = Modifier.fillMaxWidth())

    Text(L.teams.settings.dailyBudget, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.searchableSetting(
        SettingsSection.TEAMS, L.teams.settings.dailyBudget, hint = L.teams.settings.whenItIsUsedMembersStop, keywords = "turns limit cost day"
    ).padding(top = 16.dp))
    val used = remember(version) { runCatching { ai.antigem.data.teams.safety.Budget.usedToday() }.getOrDefault(0 to 0) }
    Text(L.teams.settings.todayFirstMemberTurnsSecondOf(used.first, used.second),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    NumberField(L.teams.settings.turnsADayForWorkMembers, company.dayTurnCap, Modifier.fillMaxWidth()) { save(company.copy(dayTurnCap = it.coerceAtLeast(0))) }
    Text(L.teams.settings.whenItIsUsedMembersStop,
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

    Text(L.teams.settings.fewerQuestionsForAWhile, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.searchableSetting(
        SettingsSection.TEAMS, L.teams.settings.fewerQuestionsForAWhile, hint = L.teams.settings.neverAboveAMembersHighestLevel, keywords = "approval autonomy permission"
    ).padding(top = 16.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(null to L.teams.settings.eachMembersOwnLevel, "auto" to L.teams.settings.autoForEveryone, "full" to L.teams.settings.fullForEveryone).forEach { (k, label) ->
            FilterChip(selected = company.raiseTo == k, onClick = { save(company.copy(raiseTo = k)) }, label = { Text(label) })
        }
    }
    Text(L.teams.settings.neverAboveAMembersHighestLevel,
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    val rules = remember(version) { if (TeamCore.attached) TeamCore.db.allowRules() else emptyList() }
    if (rules.isNotEmpty()) {
        Text(L.teams.settings.alwaysAllowed, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 10.dp))
        rules.forEach { (mid, key) ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("${TeamCore.member(mid)?.name ?: "?"} · $key", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { TeamCore.db.removeAllow(mid, key); TeamCore.bump() }) { Text(L.teams.settings.remove) }
            }
        }
    }
}

/** Growth (docs/teams/05-growth.md): Import from Agent Memory, and what every member knows about the user (YOU.md). */
@Composable
private fun GrowthSettings() {
    val version by TeamCore.version.collectAsState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var importing by remember { mutableStateOf(false) }
    val g = ai.antigem.data.teams.growth.Growth
    Text(L.teams.settings.growth, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 16.dp))
    Text(L.teams.settings.copiesYourGlobalAgentMemoryNotes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    TextButton(modifier = Modifier.searchableSetting(
        SettingsSection.TEAMS, L.teams.settings.importFromAgentMemory, hint = L.teams.settings.copiesYourGlobalAgentMemoryNotes, keywords = "growth notes copy"
    ), enabled = !importing, onClick = {
        importing = true
        scope.launch {
            g.importAgentMemory().fold(
                { n -> ai.antigem.ui.components.AppToastHelper.showToast(if (n > 0) L.teams.settings.importedCountNotes(n) else L.teams.settings.nothingNewToImport,
                    ai.antigem.ui.components.ChatToastType.SUCCESS) },
                { e -> ai.antigem.ui.components.AppToastHelper.showToast(L.teams.settings.importFailedError(e.message ?: ""), ai.antigem.ui.components.ChatToastType.ERROR) }
            )
            importing = false
        }
    }) { Text(L.teams.settings.importFromAgentMemory) }
    Text(L.teams.settings.whatMembersKnowAboutYou, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.searchableSetting(
        SettingsSection.TEAMS, L.teams.settings.whatMembersKnowAboutYou, keywords = "profile facts growth"
    ).padding(top = 8.dp))
    val lines = remember(version) { g.youLines() }
    if (lines.isEmpty()) Text(L.teams.settings.nothingYetMembersAddLinesWhen, style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    lines.forEach { line ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(line.removePrefix("- "), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = { g.removeYouLine(line) }) { Text(L.teams.settings.remove) }
        }
    }
}
