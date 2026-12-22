package ai.antigem.ui.settings.speech

import ai.antigem.data.audio.speech.*
import ai.antigem.i18n.L
import ai.antigem.ui.settings.LocalSettingsPresented
import ai.antigem.ui.settings.SettingsSection
import ai.antigem.ui.settings.components.*
import ai.antigem.ui.settings.search.SearchableSetting
import ai.antigem.ui.settings.search.searchableSetting
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlinx.coroutines.CancellationException

@Composable
internal fun VoiceSelection(store: VoiceProfiles, p: VoiceProfile, chat: Boolean) {
    var browsing by remember { mutableStateOf(false) }
    val provider = p.provider
    val tag = if (chat) Modifier.searchableSetting(SettingsSection.READ_ALOUD, L.common.voice, keywords = "voice id reference name")
        else Modifier.searchableSetting(SettingsSection.JARVIS_ENGINE, L.common.voice, keywords = "voice id reference name")
    fun select(item: SpeechVoice) {
        store.edit(provider) {
            it.copy(voice = item.id, voiceLabel = item.name,
                language = item.language.ifBlank { it.language })
        }
        browsing = false
    }
    if (provider == VoiceProvider.DEVICE) {
        Row(tag.fillMaxWidth().settingsFocusRing().clickable(role = Role.Button) { browsing = true }
            .heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(L.common.voice, Modifier.weight(1f).padding(end = 8.dp),
                fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium)
            Text(p.voiceLabel.ifBlank { p.voice.ifBlank { L.jarvis.settings.systemDefault } },
                Modifier.weight(1f, fill = false), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Icon(Icons.Default.KeyboardArrowDown, null, Modifier.size(18.dp))
        }
    } else {
        VoiceInset {
            val example = p.voiceLabel.takeIf { it.isNotBlank() && it != p.voice } ?: when (provider) {
                VoiceProvider.GOOGLE -> L.speech.googleHint
                VoiceProvider.FISH -> L.speech.fishHint
                VoiceProvider.ELEVEN -> L.speech.elevenHint
                VoiceProvider.OPENAI -> L.speech.openaiHint
                else -> null
            }
            SettingsField(L.common.voice, p.voice, tag.fillMaxWidth(), example = example) { value ->
                store.edit(provider) { it.copy(voice = value, voiceLabel = "") }
            }
            if (provider != VoiceProvider.CUSTOM) {
                val browse = if (chat) Modifier.searchableSetting(SettingsSection.READ_ALOUD, L.speech.browse, keywords = "load voices catalog")
                    else Modifier.searchableSetting(SettingsSection.JARVIS_ENGINE, L.speech.browse, keywords = "load voices catalog")
                TextButton({ browsing = true }, browse.heightIn(min = 48.dp)) { Text(L.speech.browse) }
            }
        }
    }
    if (browsing && LocalSettingsPresented.current) VoiceBrowser(store, p, { browsing = false }, ::select)
}

@Composable
internal fun LanguageSelection(store: VoiceProfiles, p: VoiceProfile, chat: Boolean) {
    var manual by remember { mutableStateOf(false) }
    val short = p.provider == VoiceProvider.ELEVEN
    val codes = listOf("en-US", "en-GB", "es-ES", "es-MX", "fr-FR", "de-DE", "hi-IN", "ne-NP", "bn-IN", "ur-PK",
        "pt-BR", "it-IT", "zh-CN", "zh-TW", "ja-JP", "ko-KR", "ar-SA", "ru-RU", "nl-NL", "tr-TR", "id-ID", "vi-VN")
    val locales = (listOf(Locale.getDefault().toLanguageTag()) + codes).map { if (short) it.substringBefore('-') else it }
    val options = (locales + p.language).filter { it.isNotBlank() }.distinct().map {
        it to Locale.forLanguageTag(it).displayName.ifBlank { it }
    }
    val default = when (p.provider) {
        VoiceProvider.DEVICE -> L.jarvis.settings.systemDefault
        VoiceProvider.GOOGLE -> Locale.US.displayName
        else -> L.speech.automatic
    }
    fun setLanguage(tag: String) {
        store.edit(p.provider) {
            // On these engines the voice fixes the locale. A new locale must clear the old voice.
            if (tag != it.language && it.provider in listOf(VoiceProvider.DEVICE, VoiceProvider.GOOGLE))
                it.copy(language = tag, voice = "", voiceLabel = "")
            else it.copy(language = tag)
        }
    }
    val choice: @Composable () -> Unit = {
        SettingsChoice(L.common.language, p.language, listOf("" to default) + options + ("*" to L.speech.otherLanguage)) {
            if (it == "*") manual = true else setLanguage(it)
        }
    }
    if (chat) SearchableSetting(SettingsSection.READ_ALOUD, L.common.language, keywords = "voice locale accent", content = choice)
    else SearchableSetting(SettingsSection.JARVIS_ENGINE, L.common.language, keywords = "voice locale accent", content = choice)
    if (manual && LocalSettingsPresented.current) {
        var code by remember { mutableStateOf(p.language) }
        val valid = if (short) code.trim().matches(Regex("[a-zA-Z]{2}"))
            else runCatching { Locale.Builder().setLanguageTag(code.trim()).build().language.isNotBlank() }.getOrDefault(false)
        AlertDialog(onDismissRequest = { manual = false }, title = { Text(L.speech.otherLanguage) },
            text = { SettingsField(L.common.language, code, Modifier.fillMaxWidth(),
                example = if (short) L.speech.shortCode else L.speech.longCode) { code = it } },
            confirmButton = { TextButton(enabled = valid, onClick = { setLanguage(code.trim()); manual = false }) { Text(L.common.save) } },
            dismissButton = { TextButton({ manual = false }) { Text(L.common.cancel) } })
    }
}

private fun openAiVoices(model: String): List<SpeechVoice> {
    val standard = listOf("alloy", "ash", "coral", "echo", "fable", "onyx", "nova", "sage", "shimmer")
    val extra = if (model.startsWith("tts-1")) emptyList() else listOf("ballad", "marin", "cedar", "verse")
    return (standard + extra).map { SpeechVoice(it, it) }
}

@Composable
private fun VoiceBrowser(
    store: VoiceProfiles, p: VoiceProfile, dismiss: () -> Unit, select: (SpeechVoice) -> Unit
) {
    val context = LocalContext.current
    val remoteSearch = p.provider == VoiceProvider.FISH || p.provider == VoiceProvider.ELEVEN
    var query by remember { mutableStateOf("") }
    var submitted by remember { mutableStateOf("") }
    val mine = p.workspaceOnly
    var page by remember { mutableStateOf<String?>(null) }
    var next by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var entries by remember { mutableStateOf(emptyList<SpeechVoice>()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    val list = rememberLazyListState()
    LaunchedEffect(p.copy(encryptedKey = ""), submitted, mine, page, retry) {
        loading = true
        error = null
        next = null
        if (page == null) {
            entries = emptyList()
            list.scrollToItem(0)
        }
        try {
            val data = when (p.provider) {
                VoiceProvider.DEVICE -> VoicePage(deviceVoices(context))
                VoiceProvider.OPENAI -> VoicePage(openAiVoices(p.modelId))
                else -> SpeechApi.voices(store, p, submitted, mine, page)
            }
            entries = (entries + data.voices).distinctBy { it.id }
            next = data.next
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.speechMessage()
        } finally {
            loading = false
        }
    }
    val visible = remember(entries, query, remoteSearch) {
        if (remoteSearch) entries else entries.filter {
            it.name.contains(query.trim(), true) || it.id.contains(query.trim(), true) || it.language.contains(query.trim(), true)
        }
    }
    SettingsSheet(dismiss) {
        SettingsGroupLabel(L.speech.browse)
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            SettingsField(L.common.search, query, Modifier.weight(1f)) { query = it }
            if (remoteSearch) TextButton(onClick = {
                submitted = query.trim()
                page = null
                retry++
            }) { Text(L.common.search) }
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).imePadding().selectableGroup(), state = list,
            contentPadding = PaddingValues(vertical = 12.dp)) {
            if (p.provider == VoiceProvider.DEVICE) item {
                CheckedSetting(L.jarvis.settings.systemDefault, p.voice.isEmpty()) { select(SpeechVoice("", "")) }
            }
            items(visible, key = { it.id }) { voice ->
                val label = if (voice.name.contains(voice.id)) voice.name else "${voice.name}\n${voice.id}"
                CheckedSetting(label, voice.id == p.voice) { select(voice) }
            }
            item {
                VoiceInset {
                    when {
                        loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                        error != null -> {
                            VoiceHint(error.orEmpty(), error = true)
                            TextButton({ retry++ }) { Text(L.common.retry) }
                        }
                        visible.isEmpty() -> VoiceHint(L.speech.noVoices)
                        next != null -> TextButton({ page = next }) { Text(L.common.more) }
                    }
                }
            }
        }
    }
}
