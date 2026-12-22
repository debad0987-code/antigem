package ai.antigem.data.audio.speech

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

/** Give the player a single clip without creating a named audio file. */
private class MemoryAudio(private val bytes: ByteArray) : MediaDataSource() {
    override fun getSize() = bytes.size.toLong()
    override fun close() = Unit
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position < 0 || position >= bytes.size) return -1
        val count = minOf(size, bytes.size - position.toInt())
        bytes.copyInto(buffer, offset, position.toInt(), position.toInt() + count)
        return count
    }
}

internal class PlaybackControls(speed: Float) {
    val paused = MutableStateFlow(false)
    @Volatile var speed = speed
}

internal suspend fun playSpeechAudio(
    bytes: ByteArray,
    controls: PlaybackControls = PlaybackControls(1f),
    usage: Int = AudioAttributes.USAGE_MEDIA,
    onPosition: (position: Int, duration: Int) -> Unit = { _, _ -> }
) = withContext(Dispatchers.Main.immediate) {
    val player = MediaPlayer()
    val ready = CompletableDeferred<Unit>()
    val done = CompletableDeferred<Unit>()
    try {
        player.setAudioAttributes(AudioAttributes.Builder().setUsage(usage)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        player.setOnPreparedListener { ready.complete(Unit) }
        player.setOnCompletionListener { done.complete(Unit) }
        player.setOnErrorListener { _, _, _ ->
            val failure = SpeechFailure(SpeechProblem.AUDIO)
            ready.completeExceptionally(failure)
            done.completeExceptionally(failure)
            true
        }
        player.setDataSource(MemoryAudio(bytes))
        player.prepareAsync()
        withTimeoutOrNull(15_000) { ready.await() } ?: throw SpeechFailure(SpeechProblem.AUDIO)
        var started = false
        var speed = 1f
        val duration = player.duration
        var lastPosition = -1
        var stalled = 0
        while (!done.isCompleted) {
            ensureActive()
            if (controls.paused.value) {
                if (started) player.pause()
                started = false
                controls.paused.first { !it }
                continue
            }
            if (speed != controls.speed) {
                speed = controls.speed
                player.playbackParams = player.playbackParams.setSpeed(speed)
            }
            if (!started) {
                player.start()
                started = true
            }
            val position = player.currentPosition
            if (lastPosition == position) stalled++ else stalled = 0
            if (stalled > 100) throw SpeechFailure(SpeechProblem.AUDIO)
            lastPosition = position
            onPosition(position, duration)
            withTimeoutOrNull(100) { done.await() }
        }
        done.await()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        throw SpeechFailure(SpeechProblem.AUDIO)
    } finally {
        player.release()
    }
}

/** Bind only for the lifetime of an explicit Settings action. Never start Jarvis for a voice test. */
private suspend fun <T> withDevice(context: Context, block: suspend (TextToSpeech) -> T): T =
    withContext(Dispatchers.Main.immediate) {
        val ready = CompletableDeferred<Boolean>()
        val engine = TextToSpeech(context.applicationContext) { ready.complete(it == TextToSpeech.SUCCESS) }
        try {
            if (withTimeoutOrNull(10_000) { ready.await() } != true) throw SpeechFailure(SpeechProblem.DEVICE)
            withContext(Dispatchers.IO) { block(engine) }
        } finally {
            engine.shutdown()
        }
    }

internal suspend fun deviceVoices(context: Context): List<SpeechVoice> = withDevice(context) { engine ->
    engine.voices.orEmpty().map {
        SpeechVoice(it.name, "${it.locale.displayName} · ${it.name}", it.locale.toLanguageTag())
    }.sortedBy { it.name }
}

internal fun TextToSpeech.applyVoice(profile: VoiceProfile, pitch: Float): Boolean {
    setPitch(pitch)
    val id = profile.voice.trim()
    val languageTag = profile.language.trim()
    return when {
        id.isNotEmpty() -> voices?.firstOrNull { it.name == id }?.let { setVoice(it) == TextToSpeech.SUCCESS } == true
        languageTag.isNotEmpty() -> setLanguage(Locale.forLanguageTag(languageTag)) >= TextToSpeech.LANG_AVAILABLE
        else -> defaultVoice?.let { setVoice(it) == TextToSpeech.SUCCESS } ?: true
    }
}

internal suspend fun testSpeech(
    context: Context, profiles: VoiceProfiles, profile: VoiceProfile, text: String, speed: Float, pitch: Float, chat: Boolean
) {
    if (profile.online) {
        val bytes = SpeechApi.synthesize(profiles, profile, text, if (chat) 1f else speed, pitch)
        playSpeechAudio(bytes, PlaybackControls(if (chat) speed else 1f))
    } else withDevice(context) { engine ->
        if (!engine.applyVoice(profile, pitch)) throw SpeechFailure(SpeechProblem.VOICE)
        engine.setSpeechRate(speed)
        val done = CompletableDeferred<Boolean>()
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) { done.complete(true) }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) { done.complete(false) }
            override fun onStop(utteranceId: String?, interrupted: Boolean) { done.complete(false) }
        })
        if (engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "voice-test") != TextToSpeech.SUCCESS ||
            withTimeoutOrNull(60_000) { done.await() } != true) throw SpeechFailure(SpeechProblem.DEVICE)
    }
}
