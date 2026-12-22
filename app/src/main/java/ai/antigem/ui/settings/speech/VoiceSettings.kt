package ai.antigem.ui.settings.speech

import ai.antigem.data.audio.ChatReadAloud
import ai.antigem.data.audio.speech.*
import ai.antigem.data.jarvis.JarvisPreferences as Jarvis
import ai.antigem.i18n.L
import ai.antigem.ui.settings.LocalSettingsPresented
import ai.antigem.ui.settings.SettingsSection
import ai.antigem.ui.settings.components.*
import ai.antigem.ui.settings.search.SearchableSetting
import ai.antigem.ui.settings.search.searchDependency
import ai.antigem.ui.settings.search.searchableSetting
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

@Composable
internal fun ReadAloudSettings() {
    val context = LocalContext.current
    LaunchedEffect(context) { ChatReadAloud.ensurePrefs(context) }
    Column(Modifier.fillMaxSize().settingsScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = SettingsGap),
        verticalArrangement = Arrangement.spacedBy(SettingsGap)) {
        VoiceSettings(VoiceProfiles.chat(context), chat = true)
    }
}

internal val VoiceProvider.title: String get() = when (this) {
    VoiceProvider.DEVICE -> L.jarvis.settings.thisDevice
    VoiceProvider.GOOGLE -> L.jarvis.settings.googleCloud
    VoiceProvider.OPENAI -> L.settings.targets.openAi
    VoiceProvider.FISH -> L.speech.fish
    VoiceProvider.ELEVEN -> L.speech.eleven
    VoiceProvider.CUSTOM -> L.speech.custom
}

@Composable
internal fun VoiceInset(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
}

@Composable
internal fun VoiceHint(message: String, error: Boolean = false) {
    Text(message, style = MaterialTheme.typography.bodySmall, color = if (error)
        MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun VoiceSettings(store: VoiceProfiles, chat: Boolean) {
    val context = LocalContext.current
    val p by store.current.collectAsState()
    val provider = p.provider
    val custom = provider == VoiceProvider.CUSTOM
    val speed = if (chat) ChatReadAloud.state.collectAsState().value.speed else Jarvis.ttsRate.state.collectAsState().value
    val pitch = if (chat) p.pitch else Jarvis.ttsPitch.state.collectAsState().value
    fun edit(change: (VoiceProfile) -> VoiceProfile) = store.edit(provider, change)
    searchDependency(provider == VoiceProvider.DEVICE, "common.voice", L.common.voice) { it == "speech.browse" }
    searchDependency(provider == VoiceProvider.ELEVEN && !p.hasLanguage, "speech.model", L.speech.model) {
        it == "common.language"
    }
    searchDependency(true, "settings.targets.voiceEngine", L.settings.targets.voiceEngine) {
        when (it) {
            "common.apiKey", "speech.model" -> !p.online || (it == "speech.model" && provider == VoiceProvider.GOOGLE)
            "common.language" -> provider == VoiceProvider.OPENAI
            "speech.bitrate" -> !p.hasBitrate
            "speech.browse" -> custom
            "speech.mine" -> provider != VoiceProvider.FISH
            "settings.targets.voiceUrl" -> provider != VoiceProvider.OPENAI
            "speech.endpoint", "speech.header", "speech.bearer", "speech.body", "speech.path" -> !custom
            "jarvis.settings.pitch" -> !p.hasPitch
            else -> false
        }
    }
    SettingsCardRow {
        val choice: @Composable () -> Unit = {
            SettingsChoice(L.settings.targets.voiceEngine, provider, VoiceProvider.entries.map { it to it.title }) {
                if (chat && provider != it) ChatReadAloud.stop()
                store.select(it)
            }
        }
        if (chat) SearchableSetting(SettingsSection.READ_ALOUD, L.settings.targets.voiceEngine,
            keywords = "speech text to speech tts android fish audio elevenlabs openai google custom", content = choice)
        else SearchableSetting(SettingsSection.JARVIS_ENGINE, L.settings.targets.voiceEngine,
            keywords = "text to speech tts android fish audio elevenlabs openai google custom",
            jarvis = "jarvis_voice_engine", content = choice)
        if (p.online) VoiceInset {
            VoiceHint(if (chat) L.speech.chatDisclosure else L.speech.jarvisDisclosure)
            if (!chat) VoiceHint(L.jarvis.settings.ifTheOnlineVoiceFailsJarvis)
        }
    }
    key(provider) {
        if (p.online) SettingsCardRow {
            if (custom || provider == VoiceProvider.OPENAI) {
                VoiceInset {
                    val modifier = if (custom) {
                        if (chat) Modifier.searchableSetting(SettingsSection.READ_ALOUD, L.speech.endpoint)
                        else Modifier.searchableSetting(SettingsSection.JARVIS_ENGINE, L.speech.endpoint)
                    } else {
                        if (chat) Modifier.searchableSetting(SettingsSection.READ_ALOUD, L.settings.targets.voiceUrl)
                        else Modifier.searchableSetting(SettingsSection.JARVIS_ENGINE, L.settings.targets.voiceUrl)
                    }
                    SettingsField(if (custom) L.speech.endpoint else L.settings.targets.voiceUrl, p.url,
                        modifier.fillMaxWidth(), error = if (p.origin == null && p.url.isNotEmpty()) L.speech.urlError else null,
                        example = if (custom) L.speech.endpointHint else null) { value -> edit { it.copy(url = value) } }
                }
                SettingsRule()
            }
            VoiceKey(store, p, chat)
            if (custom) {
                SettingsRule()
                VoiceInset {
                    val tag = if (chat) Modifier.searchableSetting(SettingsSection.READ_ALOUD, L.speech.header)
                        else Modifier.searchableSetting(SettingsSection.JARVIS_ENGINE, L.speech.header)
                    SettingsField(L.speech.header, p.authHeader, tag.fillMaxWidth(), example = L.speech.headerHint) { value ->
                        edit { it.copy(authHeader = value) }
                    }
                }
                SettingsRule()
                val bearer: @Composable () -> Unit = {
                    SettingsSwitch(L.speech.bearer, p.bearer, { on -> edit { it.copy(bearer = on) } })
                }
                if (chat) SearchableSetting(SettingsSection.READ_ALOUD, L.speech.bearer, content = bearer)
                else SearchableSetting(SettingsSection.JARVIS_ENGINE, L.speech.bearer, content = bearer)
            }
        }
        SettingsCardRow {
            if (provider.models.isNotEmpty() || custom) {
                VoiceModel(store, p, chat)
                if (provider == VoiceProvider.ELEVEN && !p.hasLanguage) VoiceInset { VoiceHint(L.speech.elevenAuto) }
                SettingsRule()
            }
            if (provider == VoiceProvider.FISH) {
                val mine: @Composable () -> Unit = {
                    SettingsSwitch(L.speech.mine, p.workspaceOnly, { on -> edit { it.copy(workspaceOnly = on) } })
                }
                if (chat) SearchableSetting(SettingsSection.READ_ALOUD, L.speech.mine, keywords = "fish private voices", content = mine)
                else SearchableSetting(SettingsSection.JARVIS_ENGINE, L.speech.mine, keywords = "fish private voices", content = mine)
                SettingsRule()
            }
            VoiceSelection(store, p, chat)
            if (p.hasLanguage) {
                SettingsRule()
                LanguageSelection(store, p, chat)
                if (provider == VoiceProvider.FISH) VoiceInset { VoiceHint(L.speech.normalization) }
            }
            if (p.hasBitrate) {
                SettingsRule()
                val bitrate: @Composable () -> Unit = {
                    val values = when (provider) {
                        VoiceProvider.FISH -> listOf(64, 128, 192)
                        VoiceProvider.ELEVEN -> listOf(32, 64, 96, 128, 192)
                        else -> listOf(32, 48, 64, 96, 128, 160, 192, 256, 320)
                    }
                    SettingsChoice(L.speech.bitrate, p.bitrate, values.map { it to L.speech.kbps(it.toString()) }) { rate ->
                        edit { it.copy(bitrate = rate) }
                    }
                }
                if (chat) SearchableSetting(SettingsSection.READ_ALOUD, L.speech.bitrate, keywords = "mp3 quality kbps", content = bitrate)
                else SearchableSetting(SettingsSection.JARVIS_ENGINE, L.speech.bitrate, keywords = "mp3 quality kbps", content = bitrate)
                if (provider == VoiceProvider.ELEVEN && p.bitrate == 192) VoiceInset { VoiceHint(L.speech.creator) }
            }
        }
        if (custom) CustomRequest(store, p, chat)
        if (chat) SettingsCardRow {
            SearchableSetting(SettingsSection.READ_ALOUD, L.components.readAloud.playbackSpeed, keywords = "speech rate") {
                SettingsChoice(L.components.readAloud.playbackSpeed, speed,
                    ChatReadAloud.SPEEDS.map { it to ChatReadAloud.formatSpeed(it) }, ChatReadAloud.formatSpeed(speed)) {
                    ChatReadAloud.setSpeed(context, it)
                }
            }
            if (p.hasPitch) {
                SettingsRule()
                SearchableSetting(SettingsSection.READ_ALOUD, L.jarvis.settings.pitch, keywords = "voice tone high low") {
                    VoiceInset {
                        SettingsSlider(L.jarvis.settings.pitch, pitch, .5f..2f, 14, format = { "%.1f".format(it) },
                            adjustment = .1f, numericButtons = true, onChange = { value -> edit { it.copy(pitch = value) } })
                    }
                }
            }
        }
    }
    VoiceTest(store, p, speed, pitch, if (chat) SettingsSection.READ_ALOUD else SettingsSection.JARVIS_ENGINE)
}

@Composable
private fun VoiceModel(store: VoiceProfiles, p: VoiceProfile, chat: Boolean) {
    var custom by remember { mutableStateOf(false) }
    val model: @Composable () -> Unit = {
        if (p.provider.models.isEmpty()) VoiceInset {
            SettingsField(L.speech.model, p.model, Modifier.fillMaxWidth()) { value -> store.edit(p.provider) { it.copy(model = value) } }
        } else {
            val models = (p.provider.models + p.modelId).distinct().map { id ->
                id to when (id) {
                    "eleven_multilingual_v2" -> L.speech.multilingual
                    "eleven_flash_v2_5" -> L.speech.flash
                    "eleven_turbo_v2_5" -> L.speech.turbo
                    "eleven_v3" -> L.speech.elevenV3
                    "s3-pro" -> L.speech.sThree
                    "s3-pro-free" -> L.speech.sThreeFree
                    else -> id
                }
            }
            SettingsChoice(L.speech.model, p.modelId, models + ("" to L.speech.otherModel)) { value ->
                if (value.isEmpty()) custom = true else store.edit(p.provider) { it.copy(model = value) }
            }
        }
    }
    if (chat) SearchableSetting(SettingsSection.READ_ALOUD, L.speech.model, keywords = "tts-1 flash multilingual s3 pro", content = model)
    else SearchableSetting(SettingsSection.JARVIS_ENGINE, L.speech.model, keywords = "tts-1 flash multilingual s3 pro", content = model)
    if (custom && LocalSettingsPresented.current) {
        var value by remember { mutableStateOf(p.modelId) }
        AlertDialog(onDismissRequest = { custom = false }, title = { Text(L.speech.otherModel) },
            text = { SettingsField(L.speech.model, value, Modifier.fillMaxWidth()) { value = it } },
            confirmButton = { TextButton(enabled = value.isNotBlank(), onClick = {
                store.edit(p.provider) { it.copy(model = value.trim()) }
                custom = false
            }) { Text(L.common.save) } },
            dismissButton = { TextButton({ custom = false }) { Text(L.common.cancel) } })
    }
}

@Composable
private fun CustomRequest(store: VoiceProfiles, p: VoiceProfile, chat: Boolean) {
    SettingsCardRow {
        VoiceInset {
            val body = if (chat) Modifier.searchableSetting(SettingsSection.READ_ALOUD, L.speech.body, keywords = "custom json template")
                else Modifier.searchableSetting(SettingsSection.JARVIS_ENGINE, L.speech.body, keywords = "custom json template")
            OutlinedTextField(p.template, { value -> store.edit(p.provider) { it.copy(template = value) } },
                modifier = body.fillMaxWidth(), minLines = 3, maxLines = 9, label = { Text(L.speech.body) },
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace))
            VoiceHint(L.speech.bodyHint)
        }
        SettingsRule()
        VoiceInset {
            val path = if (chat) Modifier.searchableSetting(SettingsSection.READ_ALOUD, L.speech.path, keywords = "base64 audio response")
                else Modifier.searchableSetting(SettingsSection.JARVIS_ENGINE, L.speech.path, keywords = "base64 audio response")
            SettingsField(L.speech.path, p.audioPath, path.fillMaxWidth(), example = L.speech.pathHint) { value ->
                store.edit(p.provider) { it.copy(audioPath = value) }
            }
        }
    }
}
