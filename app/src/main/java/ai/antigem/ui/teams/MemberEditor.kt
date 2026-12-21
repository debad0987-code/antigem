package ai.antigem.ui.teams

import ai.antigem.ui.components.AppDropdownMenu
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ai.antigem.data.teams.Access
import ai.antigem.data.teams.Member
import ai.antigem.data.teams.MemberLook
import ai.antigem.data.teams.ModelChoice
import ai.antigem.data.teams.TeamCore
import ai.antigem.data.teams.health.MemberHealth
import ai.antigem.domain.model.AgentKind
import ai.antigem.ui.chat.ChatViewModel
import ai.antigem.ui.components.pet.PetKind
import ai.antigem.i18n.L
import ai.antigem.ui.components.mergedIntoRow
import ai.antigem.ui.components.toggleRowSemantics

/** Roles to start from: the soul text they suggest (the user can rewrite it). */
private val ROLES = listOf(
    L.teams.memberEditor.lead to L.teams.memberEditor.youLeadTheTeamYouSplit,
    L.teams.memberEditor.developer to L.teams.memberEditor.youWriteCleanWorkingCodeAnd,
    L.teams.memberEditor.reviewer to L.teams.memberEditor.youReviewWorkCarefullyCorrectnessFirst,
    L.teams.memberEditor.tester to L.teams.memberEditor.youFindBugsYouTryEdge,
    L.teams.memberEditor.researcher to L.teams.memberEditor.youFindFactsAndCompareOptions,
    L.teams.memberEditor.writer to L.teams.memberEditor.youWriteClearFriendlyTextFor
)

/** Create or edit a member (docs/teams/08-ui.md § Creating). One page with sensible defaults; advanced parts folded. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MemberEditor(vm: ChatViewModel, memberId: String?, onDone: (createdId: String?) -> Unit) {
    val members by TeamCore.members.collectAsState()
    val old = members.firstOrNull { it.id == memberId }
    if (memberId != null && old == null) {
        val active = ai.antigem.ui.navigation.LocalBranchActive.current
        androidx.compose.runtime.LaunchedEffect(active) {
            if (active) {
                ai.antigem.ui.components.AppToastHelper.showToast(L.teams.screen.targetUnavailable)
                onDone(null)
            }
        }
        return
    }
    val enabled by vm.enabledAgents.collectAsState()
    val agents = AgentKind.entries.filter { it != AgentKind.LOCAL && it != AgentKind.KIRO && it in enabled }
    var name by remember { mutableStateOf(old?.name.orEmpty()) }
    var role by remember { mutableStateOf(old?.role.orEmpty()) }
    var about by remember { mutableStateOf(old?.about.orEmpty()) }
    var agent by remember { mutableStateOf(old?.agentKind ?: agents.firstOrNull() ?: AgentKind.CLAUDE) }
    var model by remember { mutableStateOf(old?.talk?.model.orEmpty()) }
    var effort by remember { mutableStateOf(old?.talk?.effort.orEmpty()) }
    var separateWork by remember { mutableStateOf(old?.work != null) }
    var workModel by remember { mutableStateOf(old?.work?.model.orEmpty()) }
    var workEffort by remember { mutableStateOf(old?.work?.effort.orEmpty()) }
    var access by remember { mutableStateOf(old?.access ?: Access.EDIT) }
    var folder by remember { mutableStateOf(old?.folder.orEmpty()) }
    var look by remember { mutableStateOf(old?.look ?: MemberLook(pet = MEMBER_PETS[members.size % MEMBER_PETS.size].name, colorSet = members.size % 4)) }
    var soul by remember { mutableStateOf(memberId?.let { TeamCore.readFile(it, "SOUL.md") }.orEmpty()) }
    var advanced by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
        TeamsTopBar(title = if (old == null) L.teams.memberEditor.newMember else L.teams.memberEditor.editName(old.name), onBack = { onDone(null) }) {
            TextButton(onClick = {
                val preview = Member(id = old?.id ?: "", name = TeamCore.cleanName(name), role = role.trim(), about = about.trim(), look = look,
                    agent = agent.name, talk = ModelChoice(model, effort),
                    work = if (separateWork) ModelChoice(workModel, workEffort) else null, access = access,
                    accessCeiling = if (Access.rank(access) > Access.rank(old?.accessCeiling ?: Access.EDIT)) access else old?.accessCeiling ?: Access.EDIT,
                    folder = folder.trim().ifBlank { null })
                if (old == null) {
                    TeamCore.createMember(TeamCore.NewMember(name = name, agent = agent, role = role, about = about, model = model, effort = effort,
                        soul = soul, access = access, folder = preview.folder, look = look,
                        workModel = if (separateWork) workModel else "", workEffort = if (separateWork) workEffort else ""))
                        .onSuccess { onDone(it.id) }.onFailure { error = it.message }
                } else {
                    TeamCore.updateMember(old.copy(name = preview.name, role = preview.role, about = preview.about, look = look, agent = agent.name,
                        talk = preview.talk, work = preview.work, access = access, accessCeiling = preview.accessCeiling, folder = preview.folder))
                        .onSuccess {
                            TeamCore.writeFile(old.id, "SOUL.md", soul.trim() + "\n")
                            onDone(null)
                        }.onFailure { error = it.message }
                }
            }) { Text(L.teams.memberEditor.save) }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(vertical = 4.dp)) }
            OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(L.teams.memberEditor.nameOneWord) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Label(L.teams.memberEditor.face)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MEMBER_PETS.forEach { k ->
                    val selected = look.kind == "pet" && look.pet == k.name
                    Box(
                        Modifier.size(52.dp).clip(CircleShape)
                            .border(if (selected) 3.dp else 0.dp, if (selected) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent, CircleShape)
                            .selectable(selected = selected, role = Role.RadioButton) { look = look.copy(kind = "pet", pet = k.name) },
                        contentAlignment = Alignment.Center
                    ) {
                        FaceArt(MemberLook(kind = "pet", pet = k.name, colorSet = look.colorSet), if (selected) 50.dp else 40.dp, name)
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(L.teams.memberEditor.colours, style = MaterialTheme.typography.bodySmall)
                (0..3).forEach { i ->
                    FilterChip(selected = look.colorSet == i, onClick = { look = look.copy(colorSet = i) }, label = { Text("${i + 1}") })
                }
            }
            Label(L.teams.memberEditor.role)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ROLES.forEach { (r, s) ->
                    FilterChip(selected = role == r, onClick = {
                        role = r
                        if (soul.isBlank() || ROLES.any { it.second == soul.trim() }) soul = s
                    }, label = { Text(r) })
                }
            }
            OutlinedTextField(value = role, onValueChange = { role = it }, label = { Text(L.teams.memberEditor.role) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = about, onValueChange = { about = it }, label = { Text(L.teams.memberEditor.oneLineColleaguesSee) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Label(L.teams.memberEditor.wordAgent)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                agents.forEach { a ->
                    FilterChip(selected = agent == a, onClick = {
                        if (agent != a) { agent = a; model = ""; effort = ""; workModel = ""; workEffort = "" }
                    }, label = { Text(MemberHealth.agentName(a)) })
                }
            }
            if (old != null && old.agentKind != agent) {
                Text(L.teams.memberEditor.changingTheAgentStartsNewChats(old.name),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            ModelPicker(vm, agent, L.teams.memberEditor.modelForChats, model, effort, { model = it; effort = "" }, { effort = it })
            Row(Modifier.fillMaxWidth().toggleRowSemantics(separateWork, { separateWork = it }).padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(L.teams.memberEditor.aDifferentModelForTasks, style = MaterialTheme.typography.bodyMedium)
                    Text(L.teams.memberEditor.talkFastWorkDeepAQuick, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = separateWork, onCheckedChange = { separateWork = it }, modifier = Modifier.mergedIntoRow())
            }
            if (separateWork) ModelPicker(vm, agent, L.teams.memberEditor.modelForTasks, workModel, workEffort, { workModel = it; workEffort = "" }, { workEffort = it })
            Label(L.teams.memberEditor.personalitySoul)
            OutlinedTextField(value = soul, onValueChange = { soul = it }, placeholder = { Text(L.teams.memberEditor.whoIsThisMemberHowDo) },
                minLines = 4, modifier = Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth().clickable { advanced = !advanced }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (advanced) L.teams.memberEditor.hideAdvanced else L.teams.memberEditor.advancedAccessAndFolder, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
            if (advanced) {
                Label(L.teams.memberEditor.whatItMayDoWithoutAsking)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(Access.TALK to L.teams.memberEditor.talkOnly, Access.READ to L.teams.memberEditor.wordRead, Access.EDIT to L.teams.memberEditor.wordEdit, Access.AUTO to L.teams.memberEditor.auto, Access.FULL to L.teams.memberEditor.full).forEach { (k, label) ->
                        FilterChip(selected = access == k, onClick = { access = k }, label = { Text(label) })
                    }
                }
                Text(
                    when (access) {
                        Access.TALK -> L.teams.memberEditor.onlyTalksAndUsesItsTeam
                        Access.READ -> L.teams.memberEditor.readsFilesAndSearchesChangesNothing
                        Access.EDIT -> L.teams.memberEditor.changesFilesAndRunsEverydayCommands
                        Access.AUTO -> L.teams.memberEditor.onlyRiskyActionsAsk
                        else -> L.teams.memberEditor.everythingExceptActionsThatReachOutside
                    },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(value = folder, onValueChange = { folder = it }, label = { Text(L.teams.memberEditor.workFolderEmptyHome) }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
            Spacer(Modifier.height(32.dp))
        }
    }
}

@Composable
private fun Label(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 14.dp, bottom = 6.dp))
}

/** A model of the agent (only what it offers now; "Agent's default" = none chosen) and its thinking level. */
@Composable
internal fun ModelPicker(vm: ChatViewModel, agent: AgentKind, label: String, model: String, effort: String, onModel: (String) -> Unit, onEffort: (String) -> Unit) {
    val models = MemberHealth.modelsOf(vm, agent)
    var open by remember { mutableStateOf(false) }
    var openEffort by remember { mutableStateOf(false) }
    Label(label)
    Box {
        val shown = models.firstOrNull { it.id == model }?.displayName ?: model.ifBlank { L.teams.memberEditor.agentsDefault }
        val missing = model.isNotBlank() && models.isNotEmpty() && models.none { it.id == model }
        TextButton(onClick = { open = true }) { Text(if (missing) L.teams.memberEditor.shownNoLongerOffered(shown) else shown, color = if (missing) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) }
        AppDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(L.teams.memberEditor.agentsDefault) }, onClick = { open = false; onModel("") })
            models.forEach { m -> DropdownMenuItem(text = { Text(m.displayName.ifBlank { m.id }) }, onClick = { open = false; onModel(m.id) }) }
            if (models.isEmpty()) DropdownMenuItem(text = { Text(L.teams.memberEditor.theModelListIsNotLoaded) }, onClick = { open = false }, enabled = false)
        }
    }
    val levels = MemberHealth.effortLevels(vm, agent, model)
    if (levels.isNotEmpty()) Box {
        TextButton(onClick = { openEffort = true }) { Text(L.teams.memberEditor.thinkingValue(effort.ifBlank { L.teams.memberEditor.modelDefault2 })) }
        AppDropdownMenu(expanded = openEffort, onDismissRequest = { openEffort = false }) {
            DropdownMenuItem(text = { Text(L.teams.memberEditor.modelDefault) }, onClick = { openEffort = false; onEffort("") })
            levels.forEach { l -> DropdownMenuItem(text = { Text(l) }, onClick = { openEffort = false; onEffort(l) }) }
        }
    }
}
