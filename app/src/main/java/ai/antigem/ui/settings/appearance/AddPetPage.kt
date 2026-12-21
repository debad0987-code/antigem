package ai.antigem.ui.settings.appearance

import ai.antigem.i18n.L
import ai.antigem.ui.components.pet.pack.PackManifest
import ai.antigem.ui.components.pet.pack.PetPacks
import ai.antigem.ui.components.rememberFilePickerLauncher
import ai.antigem.ui.settings.*
import ai.antigem.ui.settings.components.*
import ai.antigem.ui.settings.search.searchableSetting
import ai.antigem.ui.settings.search.SearchableSetting
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Store
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class PackReview(val manifest: PackManifest, val notes: List<String>, val replacing: Boolean, val art: android.graphics.Bitmap?) {
    val decision = CompletableDeferred<Boolean>()
}

@Composable
private fun InspectPack(review: PackReview) {
    val pack = review.manifest
    AlertDialog(
        onDismissRequest = { review.decision.complete(false) },
        title = { Text(pack.name) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                review.art?.let { androidx.compose.foundation.Image(it.asImageBitmap(), pack.name, Modifier.fillMaxWidth().height(112.dp)) }
                if (pack.author.isNotBlank()) Text(L.pets.packs.by(pack.author))
                if (pack.license.isNotBlank()) Text(pack.license)
                Text(L.pets.store.stats(pack.animations.size, pack.animations.values.sumOf { it.frames.size }, pack.states.size))
                if (review.replacing) Text(L.pets.store.replaceHint, color = MaterialTheme.colorScheme.error)
                if (review.notes.isNotEmpty()) {
                    Text(L.pets.packs.notes, style = MaterialTheme.typography.titleSmall)
                    review.notes.take(8).forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
            }
        },
        confirmButton = {
            Button({ review.decision.complete(true) }) {
                Text(if (review.replacing) L.pets.store.replace else L.pets.packs.importPack)
            }
        },
        dismissButton = { TextButton({ review.decision.complete(false) }) { Text(L.common.cancel) } }
    )
}

@Composable
internal fun AddPetPage(update: PetUpdate, onCloseSettings: () -> Unit, store: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var review by remember { mutableStateOf<PackReview?>(null) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<PetPacks.ImportResult?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    val row = ai.antigem.ui.settings.search.LocalSettingsSearchNav.current?.target?.row
    var showAi by rememberSaveable { mutableStateOf(row in setOf("pets.packs.aiIdea", "pets.packs.aiAgent",
        "pets.packs.aiStart", "pets.packs.aiCopy")) }
    val picker = rememberFilePickerLauncher(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberFilePickerLauncher
        busy = true
        scope.launch {
            try {
                result = PetPacks.importWithReview(context, uri) { pack, notes, replacing, art ->
                    withContext(Dispatchers.Main.immediate) {
                        val pending = PackReview(pack, notes, replacing, art)
                        review = pending
                        try { pending.decision.await() } finally { review = null }
                    }
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (e: ai.antigem.ui.components.pet.pack.PackError) {
                failure = when (e.code) {
                    "pack-size" -> L.pets.packs.tooLarge
                    "pack-changed" -> L.pets.packs.changed
                    "storage" -> L.pets.packs.storageError
                    else -> L.pets.packs.invalid(e.code)
                }
            } catch (e: Throwable) {
                failure = L.pets.packs.invalid(e.javaClass.simpleName)
            } finally {
                busy = false
            }
        }
    }

    SettingsList {
        item("actions") {
            SettingsCardRow(0, 2) {
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                TextButton({
                    picker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
                }, Modifier.searchableSetting(SettingsSection.PET_ADD, L.pets.packs.importPack,
                    hint = L.pets.packs.importSub, keywords = "zip picture codex").fillMaxWidth(), enabled = !busy) {
                    Text(if (busy) L.pets.packs.importing else L.pets.packs.importPack)
                }
                SettingsRule()
                TextButton({ showAi = true }, Modifier.searchableSetting(SettingsSection.PET_ADD, L.pets.packs.makeWithAi,
                    hint = L.pets.packs.makeWithAiSub, keywords = "create draw agent picture").fillMaxWidth(), enabled = !busy) {
                    Text(L.pets.packs.makeWithAi)
                }
            }
            SettingsRow(SettingsRowItem(ai.antigem.ui.settings.home.SettingsHomeIcons.Store, ai.antigem.ui.settings.home.homeAccents()[3],
                L.pets.store.title, onClick = store), 1, 2, settingsCardColor())
        }
    }
    if (!LocalSettingsPresented.current) return
    review?.let { InspectPack(it) }
    result?.let { r ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { result = null },
            title = { Text(L.pets.packs.imported(r.info.name)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(L.pets.packs.statsLine(r.info.animations, r.info.frames, "%.1f".format(r.info.bakedBytes / 1048576.0)), fontSize = 13.sp)
                    if (r.warnings.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(L.pets.packs.notes, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        r.warnings.take(8).forEach { Text("• $it", fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        if (r.warnings.size > 8) Text("…", fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    update { it.withPack(r.info.id) }
                    result = null
                }) { Text(L.pets.settings.useName(r.info.name)) }
            },
            dismissButton = { TextButton(onClick = { result = null }) { Text(L.common.close) } }
        )
    }
    failure?.let { f ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { failure = null },
            title = { Text(L.pets.packs.importFailedTitle) },
            text = { Text(f, fontSize = 13.sp) },
            confirmButton = { TextButton(onClick = { failure = null }) { Text(L.common.close) } }
        )
    }
    if (showAi && !busy) MakePetWithAiDialog(onDismiss = { showAi = false }, onStarted = {
        showAi = false
        onCloseSettings()
    })
}

private fun petPrompt(idea: String) = L.pets.packs.prompt(idea.trim().ifEmpty { L.pets.packs.defaultIdea })

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MakePetWithAiDialog(onDismiss: () -> Unit, onStarted: () -> Unit) {
    val context = LocalContext.current
    val vm = remember(context) { ai.antigem.ui.chat.ChatViewModelHolder.get(context.applicationContext as android.app.Application) }
    val enabled by vm.enabledAgents.collectAsState()
    val agents = remember(enabled) {
        listOf(ai.antigem.domain.model.AgentKind.CLAUDE, ai.antigem.domain.model.AgentKind.CODEX, ai.antigem.domain.model.AgentKind.OPENCODE, ai.antigem.domain.model.AgentKind.DSH, ai.antigem.domain.model.AgentKind.KIRO, ai.antigem.domain.model.AgentKind.AGY)
            .filter { it in enabled }
    }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val agent = agents.firstOrNull { it.name == selected } ?: agents.firstOrNull()
    var idea by rememberSaveable { mutableStateOf("") }
    var copied by remember { mutableStateOf(false) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(L.pets.packs.aiTitle) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = idea,
                    onValueChange = { idea = it.take(400); copied = false },
                    label = { Text(L.pets.packs.aiIdea) },
                    placeholder = { Text(L.pets.packs.aiIdeaHint) },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth().searchableSetting(SettingsSection.PET_ADD, L.pets.packs.aiIdea)
                )
                Spacer(Modifier.height(8.dp))
                ai.antigem.ui.settings.search.searchDependency(agents.isEmpty(), "pets.packs.aiIdea", L.pets.packs.aiIdea) {
                    it == "pets.packs.aiAgent"
                }
                if (agents.isNotEmpty()) {
                    Text(L.pets.packs.aiAgent, Modifier.searchableSetting(SettingsSection.PET_ADD, L.pets.packs.aiAgent), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        agents.forEach { a ->
                            FilterChip(selected = agent == a, onClick = { selected = a.name }, label = { Text(ai.antigem.data.homescreen.HomeIcons.agentLabel(a), fontSize = 12.sp) })
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                SettingsGroupLabel(L.settings.alpha.preview)
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(petPrompt(idea), style = MaterialTheme.typography.bodySmall)
                }
                if (agents.isEmpty()) Text(L.pets.packs.enableAgent)
                Text(L.pets.packs.aiNeedsMcp, fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            Button(modifier = Modifier.searchableSetting(SettingsSection.PET_ADD, L.pets.packs.aiStart), enabled = agent != null, onClick = {
                val a = agent ?: return@Button
                vm.startNewChat(a)
                vm.currentConversation.value?.id?.let { id ->
                    vm.setDraft(id, androidx.compose.ui.text.input.TextFieldValue(petPrompt(idea)))
                }
                vm.requestViewMode("CHAT")
                onStarted()
            }) { Text(L.pets.packs.aiStart) }
        },
        dismissButton = {
            TextButton(modifier = Modifier.searchableSetting(SettingsSection.PET_ADD, L.pets.packs.aiCopy), onClick = {
                copied = ai.antigem.data.clipboard.SafeClipboard.copy(context, L.pets.packs.aiTitle, petPrompt(idea))
            }) { Text(if (copied) L.common.copied else L.pets.packs.aiCopy) }
        }
    )
}
