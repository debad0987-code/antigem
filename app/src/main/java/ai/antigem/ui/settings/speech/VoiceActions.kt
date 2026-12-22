package ai.antigem.ui.settings.speech

import ai.antigem.data.audio.ChatReadAloud
import ai.antigem.data.audio.speech.*
import ai.antigem.data.jarvis.JarvisPreferences
import ai.antigem.i18n.L
import ai.antigem.ui.settings.LocalSettingsPresented
import ai.antigem.ui.settings.SettingsSection
import ai.antigem.ui.settings.components.*
import ai.antigem.ui.settings.search.searchableSetting
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
internal fun VoiceKey(store: VoiceProfiles, p: VoiceProfile, chat: Boolean) {
    var editing by remember { mutableStateOf(false) }
    val tag = if (chat) Modifier.searchableSetting(SettingsSection.READ_ALOUD, L.common.apiKey, keywords = "tts token fish elevenlabs")
        else Modifier.searchableSetting(SettingsSection.JARVIS_ENGINE, L.common.apiKey, keywords = "tts token fish elevenlabs")
    Row(tag.fillMaxWidth().settingsFocusRing().clickable(role = Role.Button) { editing = true }
        .heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(L.common.apiKey, fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium)
            VoiceHint(when {
                p.hasKey -> L.speech.savedFor(p.keyOrigin)
                p.keyOrigin.isNotEmpty() -> L.speech.differentHost(p.keyOrigin)
                p.provider == VoiceProvider.CUSTOM -> L.speech.optional
                else -> L.speech.addKey
            }, error = p.keyOrigin.isNotEmpty() && !p.hasKey)
        }
        Icon(Icons.Outlined.Edit, null, tint = MaterialTheme.colorScheme.primary)
    }
    if (editing && LocalSettingsPresented.current) KeyDialog(store, p, chat) { editing = false }
}

@Composable
private fun KeyDialog(store: VoiceProfiles, p: VoiceProfile, chat: Boolean, close: () -> Unit) {
    val context = LocalContext.current
    val other = if (chat) JarvisPreferences.savedVoices() else VoiceProfiles.chat(context)
    val source = remember(other, p) { other?.load(p.provider) }
    val scope = rememberCoroutineScope()
    // A draft must never enter saved instance state, navigation history or the settings index.
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    fun save(copy: Boolean = false, remove: Boolean = false) {
        busy = true
        scope.launch {
            try {
                val key = when {
                    remove -> ""
                    copy -> requireNotNull(other).key(requireNotNull(source))
                    else -> input
                }
                store.saveKey(p, key)
                if (chat) ChatReadAloud.stop()
                close()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = L.speech.keySaveError
            } finally {
                busy = false
            }
        }
    }
    if (removing) {
        SettingsRemoval(L.speech.removeKey, L.speech.removeImpact(p.keyOrigin), { removing = false }) {
            removing = false
            save(remove = true)
        }
        return
    }
    AlertDialog(onDismissRequest = { if (!busy) close() }, title = { Text(L.common.apiKey) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            VoiceHint(p.origin ?: L.speech.urlError, error = p.origin == null)
            SettingsField(L.common.apiKey, input, Modifier.fillMaxWidth(), secret = true) { input = it }
            if (p.keyOrigin.isEmpty() && source?.hasKey == true && p.origin == source.keyOrigin && input.isEmpty()) {
                TextButton(enabled = !busy, onClick = { save(copy = true) }) {
                    Text(if (chat) L.speech.copyJarvis else L.speech.copyChat)
                }
            }
            if (p.keyOrigin.isNotEmpty()) TextButton(enabled = !busy, onClick = { removing = true }) {
                Text(L.speech.removeKey, color = MaterialTheme.colorScheme.error)
            }
            error?.let { VoiceHint(it, error = true) }
        }
    }, confirmButton = {
        TextButton(onClick = { save() }, enabled = !busy && input.isNotBlank() && p.origin != null) {
            if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else Text(L.common.save)
        }
    }, dismissButton = { TextButton(onClick = close, enabled = !busy) { Text(L.common.cancel) } })
}

@Composable
internal fun VoiceTest(store: VoiceProfiles, p: VoiceProfile, speed: Float, pitch: Float, section: SettingsSection) {
    val chat = section == SettingsSection.READ_ALOUD
    val context = LocalContext.current
    val defaultSample = if (chat) L.speech.sample else L.jarvis.settings.helloImJarvisThisIsHow
    var sample by remember(defaultSample) { mutableStateOf(defaultSample) }
    val visible = LocalSettingsPresented.current
    SettingsCardRow {
        VoiceInset {
            if (section == SettingsSection.JARVIS_VOICE) {
                val voice = p.voiceLabel.ifBlank { p.voice }.trim()
                Text(listOf(p.provider.title, voice).filter { it.isNotEmpty() }.joinToString(" · "),
                    style = MaterialTheme.typography.titleMedium)
            }
            val field = when (section) {
                SettingsSection.READ_ALOUD -> Modifier.searchableSetting(SettingsSection.READ_ALOUD, L.speech.sampleText)
                SettingsSection.JARVIS_ENGINE -> Modifier.searchableSetting(SettingsSection.JARVIS_ENGINE, L.speech.sampleText)
                else -> Modifier.searchableSetting(SettingsSection.JARVIS_VOICE, L.speech.sampleText)
            }
            SettingsField(L.speech.sampleText, sample, field.fillMaxWidth()) { if (it.length <= 200) sample = it }
            if (p.online) VoiceHint(p.origin?.let { L.speech.testWarning(it) } ?: L.speech.urlError, error = p.origin == null)
            key(p.copy(encryptedKey = ""), speed, pitch, visible) {
                val scope = rememberCoroutineScope()
                var playing by remember { mutableStateOf<Job?>(null) }
                var error by remember { mutableStateOf<String?>(null) }
                val action = when (section) {
                    SettingsSection.READ_ALOUD -> Modifier.searchableSetting(SettingsSection.READ_ALOUD, L.jarvis.settings.testVoice)
                    SettingsSection.JARVIS_ENGINE -> Modifier.searchableSetting(SettingsSection.JARVIS_ENGINE, L.jarvis.settings.testVoice)
                    else -> Modifier.searchableSetting(SettingsSection.JARVIS_VOICE, L.jarvis.settings.testVoice)
                }
                TextButton(modifier = action.heightIn(min = 48.dp),
                    enabled = visible && (playing != null || (sample.isNotBlank() && (!p.online || p.origin != null))),
                    onClick = {
                        if (playing != null) playing?.cancel() else {
                            error = null
                            ChatReadAloud.pause()
                            playing = scope.launch {
                                try {
                                    testSpeech(context, store, p, sample.trim(), speed, pitch, chat)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    error = e.speechMessage()
                                } finally {
                                    playing = null
                                }
                            }
                        }
                    }) {
                    Icon(if (playing == null) Icons.Outlined.PlayArrow else Icons.Outlined.Stop, null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (playing == null) L.jarvis.settings.testVoice else L.common.stop)
                }
                if (playing != null) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let {
                    Box(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) { VoiceHint(it, error = true) }
                }
            }
        }
    }
}
