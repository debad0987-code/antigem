package ai.antigem.data.jarvis

import ai.antigem.data.audio.speech.*
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.sin
import ai.antigem.i18n.L

/**
 * Jarvis' voice: queues what is to be said and plays it with the device's text-to-speech or an online voice
 * from the Jarvis profile. A failing online voice falls back to the configured device voice.
 */
object JarvisVoice {
    private const val TAG = "JarvisVoice"
    /** Longest piece handed to a voice engine at once (the device engine refuses more than about 4000). */
    private const val CHUNK = 1500

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var app: Context
    private var inited = false

    private val _speaking = MutableStateFlow(false)
    val speaking: StateFlow<Boolean> = _speaking.asStateFlow()

    private val _level = MutableStateFlow(0f)
    /** 0..1, a lively pulse while speaking (the speech engines do not expose the real signal). */
    val level: StateFlow<Float> = _level.asStateFlow()

    private val _lastSpoken = MutableStateFlow("")
    val lastSpoken: StateFlow<String> = _lastSpoken.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private class Utterance(val text: String, val done: CompletableDeferred<Unit>)

    private val queue = Channel<Utterance>(Channel.UNLIMITED)
    private var consumer: Job? = null
    private val pending = java.util.concurrent.atomic.AtomicInteger(0)
    private var pulse: Job? = null
    @Volatile private var current: Job? = null

    // ---- Android TTS
    private var tts: TextToSpeech? = null
    private var ttsReady: CompletableDeferred<Boolean>? = null
    private val ttsWaiters = HashMap<String, CompletableDeferred<Unit>>()

    private var focusRequest: AudioFocusRequest? = null

    fun init(context: Context) {
        if (inited) return
        inited = true
        app = context.applicationContext
        consumer = scope.launch {
            for (u in queue) {
                try {
                    _speaking.value = true
                    startPulse()
                    val job = launch {
                        try {
                            playOne(u.text)
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            // A disconnected Android engine must not cancel the queue consumer.
                            _lastError.value = L.components.readAloud.ttsUnavailable
                        }
                    }
                    current = job
                    job.join()
                } catch (e: Exception) {
                    Log.w(TAG, "speak failed: ${e.message}")
                } finally {
                    current = null
                    u.done.complete(Unit)
                    if (pending.decrementAndGet() <= 0) {
                        pending.set(0)
                        _speaking.value = false
                        stopPulse()
                        abandonFocus()
                    }
                }
            }
        }
    }

    /** Queues [text]; with [wait] the call returns when it has been said. */
    suspend fun speak(text: String, wait: Boolean = true) {
        val clean = clean(text)
        if (clean.isBlank()) return
        _lastSpoken.value = clean
        val done = CompletableDeferred<Unit>()
        pending.incrementAndGet()
        queue.trySend(Utterance(clean, done))
        if (wait) done.await()
    }

    /** Stops speaking at once and drops what is queued (the user spoke over Jarvis, or said stop). */
    fun stop() {
        while (true) {
            val u = queue.tryReceive().getOrNull() ?: break
            pending.decrementAndGet()
            u.done.complete(Unit)
        }
        current?.cancel()
        runCatching { tts?.stop() }
        _speaking.value = false
        stopPulse()
    }

    private fun clean(text: String): String = text
        .replace(Regex("```[\\s\\S]*?```"), " code omitted ")
        .replace(Regex("[*_`#>]+"), "")
        .replace(Regex("https?://\\S+"), " link ")
        .replace(Regex("\\s+"), " ")
        .trim()

    private fun startPulse() {
        if (pulse?.isActive == true) return
        pulse = scope.launch {
            var t = 0.0
            while (isActive) {
                t += 0.35
                _level.value = (0.35 + 0.45 * abs(sin(t)) + 0.2 * abs(sin(t * 2.7))).toFloat().coerceIn(0f, 1f)
                delay(60)
            }
        }
    }

    private fun stopPulse() {
        pulse?.cancel()
        pulse = null
        _level.value = 0f
    }

    // ------------------------------------------------------------------ playback

    private suspend fun playOne(text: String) {
        requestFocus()
        val profiles = JarvisPreferences.voices
        val profile = profiles.current.value
        var online = profile.online
        _lastError.value = null
        for (chunk in chunks(text)) {
            if (online) {
                try {
                    val bytes = SpeechApi.synthesize(profiles, profile, chunk,
                        JarvisPreferences.ttsRate.value, JarvisPreferences.ttsPitch.value)
                    playSpeechAudio(bytes, usage = AudioAttributes.USAGE_ASSISTANT)
                    continue
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _lastError.value = e.speechMessage()
                    online = false
                }
            }
            speakAndroid(chunk)
        }
    }

    // Keep even UTF-8 text below Google's byte limit without dropping long unbroken words.
    private fun chunks(text: String): Sequence<String> = sequence {
        var start = 0
        while (start < text.length) {
            var end = minOf(start + CHUNK, text.length)
            if (end < text.length) {
                val sentence = text.lastIndexOfAny(charArrayOf('.', '!', '?', '。', '！', '？', '।'), end - 1)
                val space = text.lastIndexOf(' ', end)
                if (sentence >= start + CHUNK / 2) end = sentence + 1
                else if (space > start + CHUNK / 2) end = space
                else if (text[end].isLowSurrogate()) end--
            }
            yield(text.substring(start, end).trim())
            start = end
            while (start < text.length && text[start].isWhitespace()) start++
        }
    }

    // ---- device voice

    private suspend fun ensureTts(): TextToSpeech? {
        tts?.let { if (ttsReady?.isCompleted == true) return it }
        val ready = ttsReady ?: CompletableDeferred<Boolean>().also { d ->
            ttsReady = d
            withContext(Dispatchers.Main) {
                tts = TextToSpeech(app) { status -> d.complete(status == TextToSpeech.SUCCESS) }
            }
        }
        val ok = ready.await()
        val engine = tts
        if (!ok || engine == null) {
            _lastError.value = L.jarvis.voice.theDevicesTextToSpeechIs
            ttsReady = null
            tts = null
            return null
        }
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { finishUtterance(utteranceId) }
            @Deprecated("Deprecated in Java") override fun onError(utteranceId: String?) { finishUtterance(utteranceId) }
            override fun onError(utteranceId: String?, errorCode: Int) { finishUtterance(utteranceId) }
            override fun onStop(utteranceId: String?, interrupted: Boolean) { finishUtterance(utteranceId) }
        })
        return engine
    }

    private fun finishUtterance(id: String?) {
        val d = synchronized(ttsWaiters) { ttsWaiters.remove(id) }
        d?.complete(Unit)
    }

    private suspend fun speakAndroid(text: String) {
        val engine = ensureTts() ?: return
        val device = JarvisPreferences.voices.load(VoiceProvider.DEVICE)
        withContext(Dispatchers.IO) {
            engine.setSpeechRate(JarvisPreferences.ttsRate.value.coerceIn(0.4f, 2.5f))
            engine.applyVoice(device, JarvisPreferences.ttsPitch.value.coerceIn(0.4f, 2f))
        }
        val id = "jarvis-" + System.nanoTime()
        val done = CompletableDeferred<Unit>()
        synchronized(ttsWaiters) { ttsWaiters[id] = done }
        try {
            val queued = withContext(Dispatchers.Main) { engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) }
            // refused (too long, engine gone): no callback ever comes, so do not wait for one
            if (queued != TextToSpeech.SUCCESS) {
                Log.w(TAG, "device voice refused ${text.length} chars ($queued)")
                // most likely the engine died: the next piece starts a fresh one
                withContext(Dispatchers.Main) { runCatching { engine.shutdown() } }
                tts = null; ttsReady = null
                return
            }
            // the "done" callback can also go missing (the engine restarted, another app took it): also watch whether
            // it is still talking, and give up after far longer than the text could take
            val started = System.currentTimeMillis()
            val cap = 20_000L + (text.length * 140L / JarvisPreferences.ttsRate.value.coerceIn(0.4f, 2.5f)).toLong()
            var silentFor = 0
            while (true) {
                if (withTimeoutOrNull(1000) { done.await() } != null) break
                val talking = runCatching { engine.isSpeaking }.getOrDefault(false)
                silentFor = if (talking) 0 else silentFor + 1
                val elapsed = System.currentTimeMillis() - started
                if (silentFor >= 3 && elapsed > 4000) { Log.w(TAG, "device voice ended without telling"); break }
                if (elapsed > cap) { Log.w(TAG, "device voice timed out"); runCatching { engine.stop() }; break }
            }
        } finally {
            synchronized(ttsWaiters) { ttsWaiters.remove(id) }
        }
    }

    // ---- audio focus (other audio ducks while Jarvis talks)

    private fun requestFocus() {
        val am = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .build()
            focusRequest = req
            am.requestAudioFocus(req)
        } else {
            @Suppress("DEPRECATION")
            am.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        }
    }

    private var holdRequest: AudioFocusRequest? = null

    /**
     * While the user answers an approval question, other audio (music, videos, the browser) pauses instead of only
     * getting quieter, so it can't answer for them. [on] = false gives the focus back.
     */
    fun holdMedia(on: Boolean) {
        if (!inited) return
        val am = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= 26) {
                if (on) {
                    if (holdRequest != null) return
                    val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                        .setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build()
                        )
                        .build()
                    holdRequest = req
                    am.requestAudioFocus(req)
                } else {
                    holdRequest?.let { am.abandonAudioFocusRequest(it) }
                    holdRequest = null
                }
            } else {
                @Suppress("DEPRECATION")
                if (on) am.requestAudioFocus(holdListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                else am.abandonAudioFocus(holdListener)
            }
        }
    }

    private val holdListener = AudioManager.OnAudioFocusChangeListener { }

    private fun abandonFocus() {
        val am = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            focusRequest?.let { am.abandonAudioFocusRequest(it) }
            focusRequest = null
        } else {
            @Suppress("DEPRECATION")
            am.abandonAudioFocus(null)
        }
    }
}
