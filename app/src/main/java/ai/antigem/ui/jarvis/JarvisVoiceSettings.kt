package ai.antigem.ui.jarvis

import ai.antigem.data.jarvis.JarvisPreferences as P
import ai.antigem.i18n.L
import ai.antigem.ui.settings.SettingsSection
import ai.antigem.ui.settings.components.*
import ai.antigem.ui.settings.search.SearchableSetting
import androidx.compose.runtime.*
import ai.antigem.ui.settings.home.DirectoryLinks
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import ai.antigem.data.jarvis.JarvisVoice
import ai.antigem.ui.settings.speech.VoiceSettings
import ai.antigem.ui.settings.speech.VoiceTest

@Composable
internal fun VoiceOutput(open: (SettingsSection) -> Unit) {
    SettingsCardRow {
        SearchableSetting(SettingsSection.JARVIS_VOICE, L.jarvis.settings.quietMode, hint = L.jarvis.settings.jarvisShowsItsAnswersOnThe, keywords = "silent mute text only", jarvis = "jarvis_quiet_mode") {
            SettingsSwitch(L.jarvis.settings.quietMode, P.quietMode.state.collectAsState().value, P.quietMode::set, hint = L.jarvis.settings.jarvisShowsItsAnswersOnThe)
        }
    }
    val voice by P.voices.current.collectAsState()
    VoiceTest(P.voices, voice, P.ttsRate.state.collectAsState().value, P.ttsPitch.state.collectAsState().value,
        SettingsSection.JARVIS_VOICE)
    JarvisVoice.lastError.collectAsState().value?.let { JarvisNote(L.speech.lastJarvis(it)) }
    DirectoryLinks(SettingsSection.JARVIS_ENGINE to Icons.Outlined.SettingsVoice,
        SettingsSection.JARVIS_DELIVERY to Icons.Outlined.Speed, open = open)
}

@Composable
internal fun VoiceEngine() {
    VoiceSettings(P.voices, chat = false)
}

@Composable
internal fun Delivery() {
    val profile by P.voices.current.collectAsState()
    SettingsCardRow {
        SearchableSetting(SettingsSection.JARVIS_DELIVERY, L.common.speed, keywords = "voice rate talking fast slow", jarvis = "jarvis_voice_speed") {
            JarvisInset {
                if (profile.provider == ai.antigem.data.audio.speech.VoiceProvider.ELEVEN) JarvisHint(L.speech.elevenSpeed)
                SettingsSlider(L.common.speed, P.ttsRate.state.collectAsState().value.toFloat(), 0.5f..2f, 0,
                    format = { L.settings.assistants.speedValue("%.1f".format(it)) }, adjustment = .1f, numericButtons = true, onChange = { P.ttsRate.set(it) })
            }
        }
        SettingsRule()
        SearchableSetting(SettingsSection.JARVIS_DELIVERY, L.jarvis.settings.pitch, keywords = "voice tone high low", jarvis = "jarvis_voice_pitch") {
            JarvisInset {
                if (!profile.hasPitch) JarvisHint(L.speech.pitchFallback)
                SettingsSlider(L.jarvis.settings.pitch, P.ttsPitch.state.collectAsState().value.toFloat(), 0.5f..2f, 0,
                    format = { "%.1f".format(it) }, adjustment = .1f, numericButtons = true, onChange = { P.ttsPitch.set(it) })
            }
        }
    }
    SettingsCardRow {
        SearchableSetting(SettingsSection.JARVIS_DELIVERY, L.jarvis.settings.speakProgressUpdates, hint = L.jarvis.settings.jarvisSaysAShortLineWhile, keywords = "status announce long work", jarvis = "jarvis_speak_progress") {
            SettingsSwitch(L.jarvis.settings.speakProgressUpdates, P.speakProgress.state.collectAsState().value, P.speakProgress::set, hint = L.jarvis.settings.jarvisSaysAShortLineWhile)
        }
    }
}
