package ai.antigem.ui.teams

import android.net.Uri
import ai.antigem.ui.components.rememberFilePickerLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ai.antigem.data.teams.MemberLook
import ai.antigem.data.teams.TeamCore
import ai.antigem.data.teams.health.MemberHealth
import ai.antigem.data.teams.share.PlanMember
import ai.antigem.data.teams.share.PlanTeam
import ai.antigem.data.teams.share.TeamPlan
import ai.antigem.data.teams.share.TeamShare
import ai.antigem.domain.model.AgentKind
import ai.antigem.ui.chat.ChatViewModel
import ai.antigem.ui.components.AppToastHelper
import ai.antigem.ui.components.ChatToastType
import ai.antigem.i18n.L
import ai.antigem.ui.components.mergedIntoRow
import ai.antigem.ui.components.toggleRowSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription

/** The built-in templates (docs/teams/08-ui.md § Creating): (title, description, plan). Souls are the editor's role texts. */
private fun templates(): List<Triple<String, String, TeamPlan>> {
    val e = L.teams.memberEditor
    fun m(name: String, role: String, soul: String, pet: String, color: Int) =
        PlanMember(name = name, role = role, soul = soul, look = MemberLook(pet = pet, colorSet = color))
    return listOf(
        Triple(L.teams.planUi.devSquad, L.teams.planUi.buildsAndShipsFeaturesALead, TeamPlan(
            teams = listOf(PlanTeam(L.teams.planUi.devSquad, L.teams.planUi.buildsAndShipsFeaturesALead, "Maya", listOf("Maya", "Theo", "Nina", "Tess"))),
            members = listOf(m("Maya", e.lead, e.youLeadTheTeamYouSplit, "GEMMY", 1), m("Theo", L.teams.planUi.backendDeveloper, e.youWriteCleanWorkingCodeAnd, "GEMMY", 2),
                m("Nina", L.teams.planUi.frontendDeveloper, e.youWriteCleanWorkingCodeAnd, "GEMMY", 3), m("Tess", e.tester, e.youFindBugsYouTryEdge, "GEMMY", 4)))),
        Triple(L.teams.planUi.researchDesk, L.teams.planUi.findsAndComparesFactsAndWrites, TeamPlan(
            teams = listOf(PlanTeam(L.teams.planUi.researchDesk, L.teams.planUi.findsAndComparesFactsAndWrites, "Iris", listOf("Iris", "Omar", "Lena", "Paul"))),
            members = listOf(m("Iris", L.teams.planUi.leadResearcher, e.youLeadTheTeamYouSplit + " " + e.youFindFactsAndCompareOptions, "GEMMY", 1),
                m("Omar", e.researcher, e.youFindFactsAndCompareOptions, "GEMMY", 2), m("Lena", e.researcher, e.youFindFactsAndCompareOptions, "GEMMY", 3),
                m("Paul", e.writer, e.youWriteClearFriendlyTextFor, "GEMMY", 4)))),
        Triple(L.teams.planUi.reviewPair, L.teams.planUi.oneBuildsOneReviewsStrictly, TeamPlan(
            teams = listOf(PlanTeam(L.teams.planUi.reviewPair, L.teams.planUi.oneBuildsOneReviewsStrictly, "Ben", listOf("Ben", "Vera"))),
            members = listOf(m("Ben", L.teams.planUi.builder, e.youWriteCleanWorkingCodeAnd, "GEMMY", 2), m("Vera", e.reviewer, e.youReviewWorkCarefullyCorrectnessFirst, "GEMMY", 5))))
    )
}

/**
 * A team from a template, or an imported file: every member with its name, agent and model for the user to check.
 * Agents start as the file's suggestion when that agent is on, else the user's new-chat agent; models start as the
 * agent's default (what the user already uses). Nothing exists until Create.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TeamPlanPage(vm: ChatViewModel, imported: TeamPlan?, onBack: () -> Unit, onCreated: (memberId: String?) -> Unit) {
    val enabled by vm.enabledAgents.collectAsState()
    val agents = AgentKind.entries.filter { it != AgentKind.LOCAL && it != AgentKind.KIRO && it in enabled }
    val fallback = vm.newChatAgent.value.takeIf { it in agents } ?: agents.firstOrNull() ?: AgentKind.CLAUDE
    val choices = remember { if (imported == null) templates() else emptyList() }
    var which by remember { mutableStateOf(0) }
    val plan = imported ?: choices[which].third
    val rows = remember(plan) {
        val taken = ArrayList<String>()
        mutableStateListOf<RowState>().apply {
            plan.members.forEach { pm ->
                val suggested = AgentKind.entries.firstOrNull { it.name == pm.agent }
                val agent = suggested?.takeIf { it in agents } ?: fallback
                val name = TeamShare.freeName(pm.name, taken).also { taken += it }
                add(RowState(pm, true, name, agent, if (agent == suggested) pm.model else "", if (agent == suggested) pm.effort else "",
                    suggested?.takeIf { it !in agents }))
            }
        }
    }
    var teamName by remember(plan) { mutableStateOf(plan.teams.firstOrNull()?.name.orEmpty()) }
    var purpose by remember(plan) { mutableStateOf(plan.teams.firstOrNull()?.purpose.orEmpty()) }
    val hasMemory = plan.members.any { it.self.isNotBlank() || it.people.isNotBlank() || it.memory.isNotBlank() }
    var withMemory by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
        Column(Modifier.fillMaxSize()) {
            TeamsTopBar(title = if (imported == null) L.teams.planUi.newTeamFromATemplate else L.teams.planUi.importATeam, onBack = onBack)
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 110.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    if (choices.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        choices.forEachIndexed { i, (title, _, _) -> FilterChip(selected = which == i, onClick = { which = i }, label = { Text(title) }) }
                    }
                    Text(L.teams.planUi.youPickEachMembersAgentAnd, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 6.dp))
                    if (plan.teams.size <= 1 && plan.teams.isNotEmpty()) {
                        OutlinedTextField(value = teamName, onValueChange = { teamName = it }, label = { Text(L.teams.planUi.teamName) }, singleLine = true,
                            modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = purpose, onValueChange = { purpose = it }, label = { Text(L.teams.planUi.purpose) },
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                    }
                    if (hasMemory) Row(Modifier.fillMaxWidth().toggleRowSemantics(withMemory, { withMemory = it }).padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(L.teams.planUi.bringTheirMemoryAndLessonsToo, modifier = Modifier.weight(1f))
                        Switch(checked = withMemory, onCheckedChange = { withMemory = it }, modifier = Modifier.mergedIntoRow())
                    }
                    if (plan.routines.isNotEmpty()) Text(L.teams.planUi.countRoutinesComePausedTurnThem(plan.routines.size),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                }
                itemsIndexed(rows, key = { i, r -> i.toString() + r.plan.name }) { i, r ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = r.include, onCheckedChange = { rows[i] = r.copy(include = it) },
                                    // TalkBack: named after the member (its label is the name field next to it)
                                    modifier = Modifier.semantics { contentDescription = r.name })
                                OutlinedTextField(value = r.name, onValueChange = { v -> rows[i] = r.copy(name = v) }, label = { Text(L.teams.planUi.name) },
                                    singleLine = true, modifier = Modifier.weight(1f))
                            }
                            if (r.plan.role.isNotBlank()) Text(r.plan.role, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(top = 4.dp))
                            if (r.include) {
                                Text(L.teams.planUi.agent, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 6.dp))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    agents.forEach { a ->
                                        FilterChip(selected = r.agent == a, onClick = { rows[i] = r.copy(agent = a, model = "", effort = "") },
                                            label = { Text(MemberHealth.agentName(a)) })
                                    }
                                }
                                r.offAgent?.let { off ->
                                    Text(L.teams.planUi.theFileSuggestedAgentWhichIs(MemberHealth.agentName(off)), style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error)
                                }
                                ModelPicker(vm, r.agent, L.teams.memberEditor.modelForChats, r.model, r.effort,
                                    { m -> rows[i] = rows[i].copy(model = m, effort = "") }, { ef -> rows[i] = rows[i].copy(effort = ef) })
                            }
                        }
                    }
                }
            }
        }
        ExtendedFloatingActionButton(
            onClick = {
                val p = if (plan.teams.size == 1) plan.copy(teams = listOf(plan.teams[0].copy(name = teamName.trim().ifBlank { plan.teams[0].name }, purpose = purpose.trim())))
                    else plan
                // the review may have renamed members: the teams and routines follow the new names
                val renames = rows.associate { it.plan.name.lowercase() to TeamCore.cleanName(it.name) }
                val renamed = p.copy(
                    teams = p.teams.map { t -> t.copy(lead = t.lead?.let { renames[it.lowercase()] ?: it }, members = t.members.map { renames[it.lowercase()] ?: it }) },
                    members = p.members.map { it.copy(name = renames[it.name.lowercase()] ?: it.name) },
                    routines = p.routines.map { it.copy(member = renames[it.member.lowercase()] ?: it.member) })
                val picks = rows.map { r -> TeamShare.Pick(r.plan.copy(name = renames[r.plan.name.lowercase()] ?: r.plan.name), r.include, r.name, r.agent, r.model, r.effort) }
                TeamShare.create(renamed, picks, withMemory).fold(
                    { ids -> onCreated(ids.firstOrNull()) },
                    { AppToastHelper.showToast(it.message ?: "", ChatToastType.ERROR) })
            },
            icon = { Icon(Icons.Outlined.Check, contentDescription = null) },
            text = { Text(L.teams.planUi.create) },
            modifier = Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(16.dp)
        )
    }
}

private data class RowState(val plan: PlanMember, val include: Boolean, val name: String, val agent: AgentKind, val model: String, val effort: String,
                            /** The file suggested this agent, which is off here. */ val offAgent: AgentKind?)

/** Export [teamIds] (empty = everyone) to a file the user picks: memory only when ticked. */
@Composable
fun ExportDialog(teamIds: List<String>, title: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var withMemory by remember { mutableStateOf(false) }
    val save = rememberFilePickerLauncher(ActivityResultContracts.CreateDocument("text/markdown")) { uri: Uri? ->
        if (uri != null) runCatching {
            val text = TeamShare.toMarkdown(title, TeamShare.planOf(teamIds, withMemory))
            context.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) } ?: error("no file")
        }.fold({ AppToastHelper.showToast(L.teams.planUi.saved, ChatToastType.SUCCESS) },
            { AppToastHelper.showToast(L.teams.planUi.couldntSaveItError(it.message ?: ""), ChatToastType.ERROR) })
        onDismiss()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(L.teams.planUi.exportName(title)) },
        text = {
            Column {
                Text(L.teams.planUi.chatsTasksAndActivityAreNever, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.fillMaxWidth().toggleRowSemantics(withMemory, { withMemory = it }).padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(L.teams.planUi.includeMemoryAndLessons, modifier = Modifier.weight(1f))
                    Switch(checked = withMemory, onCheckedChange = { withMemory = it }, modifier = Modifier.mergedIntoRow())
                }
            }
        },
        confirmButton = { TextButton(onClick = { save.launch(title.filter { it.isLetterOrDigit() || it == ' ' }.trim().replace(' ', '-').ifBlank { "team" } + ".antigem-team.md") }) { Text(L.teams.planUi.export) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(L.teams.planUi.cancel) } }
    )
}
