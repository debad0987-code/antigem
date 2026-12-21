package ai.antigem.ui.teams

import ai.antigem.data.teams.FreshCard
import ai.antigem.data.teams.FreshRule
import ai.antigem.data.teams.TeamCore
import ai.antigem.data.teams.health.MemberHealth
import ai.antigem.domain.model.AgentKind
import ai.antigem.i18n.L
import ai.antigem.ui.chat.ChatViewModel
import ai.antigem.ui.settings.SettingsSection
import ai.antigem.ui.settings.components.*
import ai.antigem.ui.settings.home.DirectoryLinks
import ai.antigem.ui.settings.navigation.SettingsNavigation
import ai.antigem.ui.settings.navigation.SettingsVisit
import ai.antigem.ui.settings.search.LocalSettingsSearchNav
import ai.antigem.ui.settings.search.SearchableSetting
import ai.antigem.ui.settings.search.searchDependency
import ai.antigem.ui.settings.search.searchableSetting
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Summarize
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/** One mutable copy for both editor visits. A new model inherits its agent's values on creation. */
internal class TeamRuleDraft(val agent: String, val original: String?, val saved: FreshCard?, initial: FreshCard) {
    val modelRule = original == null || ':' in original
    var model by mutableStateOf(original?.substringAfter(':', "").orEmpty())
    var card by mutableStateOf(initial)
    val key get() = if (modelRule) "$agent:${model.trim()}" else agent
    val dirty get() = original == null || key != original || card != (saved ?: FreshCard())
}

private fun ruleTitle(key: String): String {
    val name = key.substringBefore(':')
    val agent = AgentKind.entries.find { it.name == name }?.let { MemberHealth.agentName(it) } ?: name
    return if (':' in key) L.settings.shell.agentPage(agent, key.substringAfter(':')) else agent
}

private fun summary(card: FreshCard): String {
    val first = card.rules.firstOrNull()
    return when {
        card.mode == "continue" || first == null -> L.teams.settings.alwaysContinuesTheSameChat
        card.mode == "fresh" -> L.teams.settings.startsFreshAfterValueMinIdle(first.idleMinutes)
        else -> buildList {
            if (card.hardLimitTokens > 0) add(L.settings.assistants.hardLimit(card.hardLimitTokens))
            card.rules.forEach { add(L.settings.assistants.idleRule(it.idleMinutes, maxOf(it.minTokens, card.neverBelowTokens))) }
        }.joinToString("\n")
    }
}

@Composable
internal fun FreshChatsPage(vm: ChatViewModel, nav: SettingsNavigation) {
    val company by TeamCore.company.collectAsState()
    val enabled by vm.enabledAgents.collectAsState()
    val agents = AgentKind.entries.filter { it != AgentKind.LOCAL && it != AgentKind.KIRO && it in enabled }
    val keys = agents.map { it.name } + company.fresh.keys.filter { ':' in it }.sorted()
    SettingsForm {
        part("overview", "overview", "teams.settings.freshChats") {
            TeamCard {
                Text(L.teams.settings.freshChats, Modifier.searchableSetting(SettingsSection.TEAMS_FRESH, L.teams.settings.freshChats,
                    hint = L.teams.settings.aiProvidersKeepAChatsStart, keywords = "new chat context reset summary"),
                    style = MaterialTheme.typography.titleMedium)
                Text(L.settings.assistants.precedence)
            }
        }
        part("new", "add", "teams.settings.addACardForOneModel") {
            SettingsCardRow {
                SearchableSetting(SettingsSection.TEAMS_FRESH, L.teams.settings.addACardForOneModel, keywords = "fresh chats per model") {
                    if (agents.isEmpty()) Text(L.settings.assistants.noAgents, Modifier.padding(16.dp))
                    else SettingsChoice(L.teams.settings.addACardForOneModel, "", agents.map { it.name to MemberHealth.agentName(it) },
                        L.settings.assistants.agent) { agent ->
                        nav.openRule(TeamRuleDraft(agent, null, null, company.fresh[agent] ?: FreshCard()))
                    }
                }
            }
            if (agents.isEmpty()) {
                Spacer(Modifier.height(SettingsGap))
                DirectoryLinks(SettingsSection.AGENT_SELECTION to Icons.Outlined.Tune, open = nav::open)
            }
        }
        keys.forEach { key ->
            part("rule:$key", "rule") {
                val saved = company.fresh[key]
                TeamCard {
                    Text(ruleTitle(key), style = MaterialTheme.typography.titleMedium)
                    if (saved == null) Text(L.settings.assistants.defaults, style = MaterialTheme.typography.labelLarge)
                    Text(summary(saved ?: FreshCard()))
                    TextButton(onClick = {
                        nav.openRule(TeamRuleDraft(key.substringBefore(':'), key, saved, saved ?: FreshCard()))
                    }) { Text(L.teams.settings.change) }
                }
            }
        }
    }
}

@Composable
internal fun ModelRule(vm: ChatViewModel, visit: SettingsVisit, nav: SettingsNavigation) {
    val company by TeamCore.company.collectAsState()
    val enabled by vm.enabledAgents.collectAsState()
    val carry = visit.route.section == SettingsSection.TEAMS_CARRY
    val nested = visit.editor != visit.id
    val draft = nav.teamRules[visit.editor]
    // Search, Jarvis and restored routes must never silently edit an arbitrary model.
    if (draft == null) {
        val keys = AgentKind.entries.filter { it != AgentKind.LOCAL && it != AgentKind.KIRO && it in enabled }.map { it.name } +
            company.fresh.keys.filter { ':' in it }.sorted()
        val label = L.settings.assistants.selectRule
        val search = LocalSettingsSearchNav.current
        val target = remember(visit.id) { search?.target?.takeIf { it.token == visit.id } }
        searchDependency(true, "settings.assistants.selectRule", label) { true }
        ai.antigem.ui.settings.search.missingSearchItem(keys.isEmpty())
        SettingsCardRow {
            if (keys.isEmpty()) Text(L.settings.assistants.noAgents, Modifier.padding(16.dp))
            else {
                val select: (String) -> Unit = { key ->
                    val saved = company.fresh[key]
                    if (target != null && target.row != "settings.assistants.selectRule") search?.target = target
                    nav.teamRules[visit.editor] = TeamRuleDraft(key.substringBefore(':'), key, saved, saved ?: FreshCard())
                }
                val choices = keys.map { it to ruleTitle(it) }
                if (carry) SearchableSetting(SettingsSection.TEAMS_CARRY, L.settings.assistants.selectRule) {
                    SettingsChoice(label, "", choices, L.jarvis.settings.notSet, select)
                } else SearchableSetting(SettingsSection.TEAMS_RULE, L.settings.assistants.selectRule) {
                    SettingsChoice(label, "", choices, L.jarvis.settings.notSet, select)
                }
            }
        }
        if (keys.isEmpty()) DirectoryLinks(SettingsSection.AGENT_SELECTION to Icons.Outlined.Tune, open = nav::open)
        return
    }
    val original = draft.original
    val stale = original != null && company.fresh[original] != draft.saved
    val duplicate = draft.key != original && draft.key in company.fresh
    val missing = draft.modelRule && draft.model.isBlank()
    var operation by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    fun commit(remove: Boolean) {
        if (nav.visit.id != visit.id || nav.searchOpen) return
        val current = TeamCore.company.value
        if ((original != null && current.fresh[original] != draft.saved) ||
            (!remove && draft.key != original && draft.key in current.fresh)) {
            failed = true
            return
        }
        val next = current.fresh.toMutableMap()
        if (original != null) next.remove(original)
        if (!remove) next[draft.key] = draft.card.copy(summaryModel = draft.card.summaryModel.trim())
        failed = runCatching {
            TeamCore.saveCompany(current.copy(fresh = next))
            TeamCore.company.value.fresh != next
        }.getOrDefault(true)
        if (!failed) {
            nav.teamRules.remove(visit.editor)
            nav.back()
        }
    }
    TeamCard {
        Text(ruleTitle(if (carry) draft.key else draft.agent), style = MaterialTheme.typography.titleMedium)
        if (stale || failed) Text(L.settings.assistants.ruleConflict, color = MaterialTheme.colorScheme.error)
    }
    if (carry) {
        CarryOver(draft)
        if (nested) {
            TeamCard {
                Text(L.settings.assistants.returnDraft)
                TextButton(onClick = nav::back) { Text(L.settings.assistants.returnRule) }
            }
            return
        }
    } else {
        searchDependency(!draft.modelRule, "settings.assistants.mode", L.settings.assistants.mode) {
            it == "teams.settings.modelId" || it == "settings.assistants.pickModel"
        }
        if (draft.modelRule) {
            val agent = AgentKind.entries.firstOrNull { it.name == draft.agent }
            val models = agent?.let { MemberHealth.modelsOf(vm, it) }.orEmpty()
            searchDependency(models.isEmpty(), "teams.settings.modelId", L.teams.settings.modelId) { it == "settings.assistants.pickModel" }
            SettingsCardRow {
                if (models.isNotEmpty()) SearchableSetting(SettingsSection.TEAMS_RULE, L.settings.assistants.pickModel) {
                    SettingsChoice(L.settings.assistants.pickModel, draft.model,
                        models.map { it.id to it.displayName.ifBlank { it.id } }, L.jarvis.settings.notSet) { draft.model = it }
                }
                SettingsField(L.teams.settings.modelId, draft.model,
                    Modifier.fillMaxWidth().padding(16.dp).searchableSetting(SettingsSection.TEAMS_RULE, L.teams.settings.modelId),
                    error = if (duplicate) L.settings.assistants.duplicateModel else null) { draft.model = it }
            }
        }
        searchDependency(!draft.modelRule || original == null, "settings.assistants.mode", L.settings.assistants.mode) {
            it == "teams.settings.removeCard"
        }
        RuleControls(draft)
        DirectoryLinks(SettingsSection.TEAMS_CARRY to Icons.Outlined.Summarize, open = { nav.carryOver() })
    }
    TeamCard {
        val save: @Composable () -> Unit = {
            Button(enabled = draft.dirty && !missing && !duplicate && !stale, onClick = { commit(false) }) { Text(L.common.save) }
        }
        if (carry) SearchableSetting(SettingsSection.TEAMS_CARRY, L.common.save) { save() }
        else SearchableSetting(SettingsSection.TEAMS_RULE, L.common.save) { save() }
        if (!carry) {
            TextButton(modifier = Modifier.searchableSetting(SettingsSection.TEAMS_RULE, L.teams.settings.backToDefaults),
                enabled = draft.saved != null || draft.dirty, onClick = { operation = L.teams.settings.backToDefaults }) {
                Text(L.teams.settings.backToDefaults)
            }
            if (draft.modelRule && original != null) TextButton(onClick = { operation = L.teams.settings.removeCard },
                modifier = Modifier.searchableSetting(SettingsSection.TEAMS_RULE, L.teams.settings.removeCard)) {
                Text(L.teams.settings.removeCard)
            }
        }
    }
    operation?.let { action ->
        AlertDialog(onDismissRequest = { operation = null }, title = { Text(action) },
            text = { Text(if (original == null) L.settings.assistants.resetDraft else
                L.settings.assistants.resetRule(ruleTitle(original))) },
            confirmButton = { TextButton(onClick = {
                operation = null
                if (original == null) draft.card = company.fresh[draft.agent] ?: FreshCard()
                else commit(true)
            }) { Text(action) } },
            dismissButton = { TextButton(onClick = { operation = null }) { Text(L.common.cancel) } })
    }
}

@Composable
private fun RuleControls(draft: TeamRuleDraft) {
    val card = draft.card
    val smart = card.mode == "smart"
    searchDependency(!smart, "settings.assistants.mode", L.settings.assistants.mode) {
        it in setOf("teams.settings.biggerThanTokens", "teams.settings.addRule", "teams.settings.alwaysContinueBelowTokens",
            "teams.settings.hardLimitTokens0Off", "teams.settings.rulesTheFirstMatchStartsFresh") ||
            (card.mode == "continue" && it == "teams.settings.idleMinutes")
    }
    SettingsCardRow {
        SearchableSetting(SettingsSection.TEAMS_RULE, L.settings.assistants.mode) {
            SettingsChoice(L.settings.assistants.mode, card.mode, listOf("smart" to L.teams.settings.smart,
                "continue" to L.teams.settings.alwaysContinue, "fresh" to L.teams.settings.alwaysStartFresh)) {
                draft.card = card.copy(mode = it, rules = card.rules.ifEmpty { listOf(FreshRule()) })
            }
        }
    }
    if (card.mode != "continue") TeamCard {
        if (smart) {
            Text(L.teams.settings.rulesTheFirstMatchStartsFresh, Modifier.searchableSetting(SettingsSection.TEAMS_RULE,
                L.teams.settings.rulesTheFirstMatchStartsFresh), style = MaterialTheme.typography.titleMedium)
            Text(L.settings.assistants.ruleOrder, style = MaterialTheme.typography.bodySmall)
        }
        val rules = card.rules.ifEmpty { listOf(FreshRule()) }
        rules.take(if (smart) rules.size else 1).forEachIndexed { index, rule ->
            fun update(next: FreshRule) {
                draft.card = card.copy(rules = rules.toMutableList().also { it[index] = next })
            }
            if (smart) Text(L.settings.assistants.ruleNumber(index + 1), style = MaterialTheme.typography.labelLarge)
            TeamNumber(L.teams.settings.idleMinutes, rule.idleMinutes, 1..10080,
                if (index == 0) Modifier.searchableSetting(SettingsSection.TEAMS_RULE, L.teams.settings.idleMinutes) else Modifier) {
                update(rule.copy(idleMinutes = it))
            }
            if (smart) {
                TeamNumber(L.teams.settings.biggerThanTokens, rule.minTokens, modifier =
                    if (index == 0) Modifier.searchableSetting(SettingsSection.TEAMS_RULE, L.teams.settings.biggerThanTokens) else Modifier) {
                    update(rule.copy(minTokens = it))
                }
                if (rules.size > 1) TextButton(onClick = {
                    draft.card = card.copy(rules = rules.filterIndexed { i, _ -> i != index })
                }) { Text(L.teams.settings.remove) }
            }
        }
        if (smart) TextButton(onClick = { draft.card = card.copy(rules = rules + FreshRule(240, 0)) },
            modifier = Modifier.searchableSetting(SettingsSection.TEAMS_RULE, L.teams.settings.addRule)) { Text(L.teams.settings.addRule) }
    }
    if (smart) TeamCard {
        TeamNumber(L.teams.settings.alwaysContinueBelowTokens, card.neverBelowTokens,
            modifier = Modifier.searchableSetting(SettingsSection.TEAMS_RULE, L.teams.settings.alwaysContinueBelowTokens)) {
            draft.card = card.copy(neverBelowTokens = it)
        }
        TeamNumber(L.teams.settings.hardLimitTokens0Off, card.hardLimitTokens,
            modifier = Modifier.searchableSetting(SettingsSection.TEAMS_RULE, L.teams.settings.hardLimitTokens0Off)) {
            draft.card = card.copy(hardLimitTokens = it)
        }
    }
    SettingsCardRow {
        SearchableSetting(SettingsSection.TEAMS_RULE, L.teams.settings.appliesTo) { SettingsGroupLabel(L.teams.settings.appliesTo) }
        SearchableSetting(SettingsSection.TEAMS_RULE, L.teams.settings.yourChats) {
            Membership(L.teams.settings.yourChats, card.dms) { draft.card = card.copy(dms = it) }
        }
        SettingsRule()
        SearchableSetting(SettingsSection.TEAMS_RULE, L.teams.settings.groupsAndTeamChats) {
            Membership(L.teams.settings.groupsAndTeamChats, card.chats) { draft.card = card.copy(chats = it) }
        }
        SettingsRule()
        SearchableSetting(SettingsSection.TEAMS_RULE, L.teams.settings.membersSideChats) {
            Membership(L.teams.settings.membersSideChats, card.side) { draft.card = card.copy(side = it) }
        }
        SettingsRule()
        SearchableSetting(SettingsSection.TEAMS_RULE, L.teams.settings.tasks) {
            Membership(L.teams.settings.tasks, card.tasks) { draft.card = card.copy(tasks = it) }
        }
    }
}

@Composable
private fun CarryOver(draft: TeamRuleDraft) {
    val card = draft.card
    TeamCard {
        TeamNumber(L.teams.settings.summarySizeTokens, card.summaryTokens, 300..8000,
            Modifier.searchableSetting(SettingsSection.TEAMS_CARRY, L.teams.settings.summarySizeTokens)) {
            draft.card = card.copy(summaryTokens = it)
        }
        TeamNumber(L.teams.settings.lastLinesKept, card.keepLines, 0..50,
            Modifier.searchableSetting(SettingsSection.TEAMS_CARRY, L.teams.settings.lastLinesKept)) {
            draft.card = card.copy(keepLines = it)
        }
        SettingsField(L.teams.settings.modelThatWritesTheSummaryEmpty, card.summaryModel,
            Modifier.fillMaxWidth().searchableSetting(SettingsSection.TEAMS_CARRY, L.teams.settings.modelThatWritesTheSummaryEmpty)) {
            draft.card = card.copy(summaryModel = it)
        }
    }
    SettingsCardRow {
        SearchableSetting(SettingsSection.TEAMS_CARRY, L.teams.settings.theFreshChatAlsoGets) {
            SettingsGroupLabel(L.teams.settings.theFreshChatAlsoGets)
        }
        SearchableSetting(SettingsSection.TEAMS_CARRY, L.teams.settings.whatItDidElsewhere) {
            Membership(L.teams.settings.whatItDidElsewhere, card.withLifeLog) { draft.card = card.copy(withLifeLog = it) }
        }
        SettingsRule()
        SearchableSetting(SettingsSection.TEAMS_CARRY, L.teams.settings.openTasks) {
            Membership(L.teams.settings.openTasks, card.withOpenTasks) { draft.card = card.copy(withOpenTasks = it) }
        }
        SettingsRule()
        SearchableSetting(SettingsSection.TEAMS_CARRY, L.teams.settings.matchingNotes) {
            Membership(L.teams.settings.matchingNotes, card.withNotes) { draft.card = card.copy(withNotes = it) }
        }
    }
    SettingsCardRow {
        SearchableSetting(SettingsSection.TEAMS_CARRY, L.teams.settings.showWhenAChatStartedFresh) {
            SettingsSwitch(L.teams.settings.showWhenAChatStartedFresh, card.showInChat, { draft.card = card.copy(showInChat = it) })
        }
    }
}

@Composable
private fun Membership(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().settingsFocusRing().toggleable(checked, role = Role.Checkbox, onValueChange = change)
        .heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        Checkbox(checked, onCheckedChange = null)
    }
}

@Composable
internal fun TeamNumber(label: String, value: Int, range: IntRange = 0..9_999_999,
    modifier: Modifier = Modifier, change: (Int) -> Unit) {
    var text by rememberSaveable { mutableStateOf<String?>(null) }
    Row(modifier.fillMaxWidth().settingsFocusRing().clickable(role = Role.Button) { text = value.toString() }
        .heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f).padding(end = 12.dp), style = MaterialTheme.typography.titleMedium)
        Text(value.toString(), color = MaterialTheme.colorScheme.primary)
    }
    text?.let { input ->
        val number = input.toIntOrNull()?.takeIf { it in range }
        AlertDialog(onDismissRequest = { text = null }, title = { Text(label) },
            text = {
                SettingsField(label, input, Modifier.fillMaxWidth(), number = true,
                    error = if (number == null) L.settings.assistants.bounds(range.first, range.last) else null) { text = it }
            },
            confirmButton = { TextButton(enabled = number != null, onClick = {
                number?.let(change)
                text = null
            }) { Text(L.common.done) } },
            dismissButton = { TextButton(onClick = { text = null }) { Text(L.common.cancel) } })
    }
}
