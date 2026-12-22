package ai.antigem.data.audio

import ai.antigem.data.audio.speech.*
import ai.antigem.data.jarvis.JarvisText
import ai.antigem.data.jarvis.JarvisVoice
import ai.antigem.i18n.L
import ai.antigem.ui.components.MemoryBlocks
import android.content.Context
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** One spoken sentence/segment, preserving whether a paragraph break preceded it for the full-screen reader. */
data class SpeechSegment(
    val text: String,
    val paragraphBreakBefore: Boolean = false
)

/** Real-time word-level progress observed only by the full-screen reader overlay (avoids recomposing chat rows per word). */
data class ReadAloudProgress(
    val segmentIndex: Int = 0,
    val wordStart: Int = 0,
    val wordEnd: Int = 0,
    val audioFraction: Float? = null
)

/** Live playback state of chat Read Aloud (observed by message footers and the chat mini-bar). */
data class ReadAloudState(
    /** Message id for an assistant reply, [ChatReadAloud.SELECTION_TARGET_ID] for selected text, or null when idle. */
    val targetId: String? = null,
    val isPlaying: Boolean = false,
    val isPaused: Boolean = false,
    val isLoading: Boolean = false,
    val speed: Float = 1.0f,
    /** Short line currently being read (for the active mini-bar). */
    val preview: String = "",
    val segmentIndex: Int = 0,
    val segmentCount: Int = 0,
    val segments: List<SpeechSegment> = emptyList(),
    val online: Boolean = false,
    /** Online playback reached the end. Leave the reader open for replay until Stop. */
    val isFinished: Boolean = false
) {
    val isActive: Boolean get() = targetId != null && (isPlaying || isPaused || isLoading)
    val isSelection: Boolean get() = targetId == ChatReadAloud.SELECTION_TARGET_ID
}

/**
 * On-demand Read Aloud for chat replies and selected text, using the chat voice profile.
 *
 * Kept separate from [JarvisVoice] so reading a reply never activates Jarvis's orb or microphone state machine,
 * while stopping Jarvis first if Jarvis happens to be speaking.
 *
 * Android's [TextToSpeech] has no native pause/resume; this splits cleaned text into sentences and tracks the
 * active sentence + character offset via [UtteranceProgressListener.onRangeStart] (API 26+; sentence start on
 * API 24–25) so Pause/Resume and live Speed changes continue right where you left off.
 */
object ChatReadAloud {
    private const val TAG = "ChatReadAloud"
    private const val PREFS_NAME = "anti_gem_sync_prefs"
    private const val KEY_SPEED = "read_aloud_speed"
    private const val MAX_SEGMENT_CHARS = 800
    /** Keep at most 2 segments queued in Android TTS at once: gapless between sentences without overflowing OEM queues. */
    private const val QUEUE_WINDOW = 2
    const val SELECTION_TARGET_ID = "__selection__"

    val SPEEDS: List<Float> = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val lock = Any()

    private var appContext: Context? = null
    private var prefs: SharedPreferences? = null
    private var chatHosts = 0

    /** Main and floating chat share one player. Compose attaches and releases hosts on Main. */
    internal fun attachHost(): () -> Unit {
        chatHosts++
        return {
            chatHosts--
            if (chatHosts == 0 && _state.value.isActive) stop()
        }
    }

    private enum class EngineState { IDLE, INITIALIZING, READY }

    private var engineState = EngineState.IDLE
    private var tts: TextToSpeech? = null

    // Playback session state (guarded by lock)
    private var activeToken = 0L
    private var prepareJob: Job? = null
    private var online: OnlineReader? = null
    private var deviceProfile = VoiceProfile(VoiceProvider.DEVICE)
    private var configuredProfile: VoiceProfile? = null
    private val deviceSetup = Mutex()
    private var segments: List<SpeechSegment> = emptyList()
    private var currentSegmentIndex = 0
    private var currentCharOffset = 0
    private var nextToEnqueue = 0
    private var retriedDeadEngine = false
    private var consecutiveErrors = 0

    private var focusRequest: AudioFocusRequest? = null

    private val _state = MutableStateFlow(ReadAloudState())
    val state: StateFlow<ReadAloudState> = _state.asStateFlow()

    private val _progress = MutableStateFlow(ReadAloudProgress())
    val progress: StateFlow<ReadAloudProgress> = _progress.asStateFlow()

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            pause()
        }
    }

    /** Formats e.g. 1.0f → "1x", 1.25f → "1.25x", 0.5f → "0.5x". */
    fun formatSpeed(speed: Float): String = when {
        speed == speed.toInt().toFloat() -> "${speed.toInt()}x"
        (speed * 10f) == (speed * 10f).toInt().toFloat() -> "${"%.1f".format(java.util.Locale.US, speed)}x"
        else -> "${"%.2f".format(java.util.Locale.US, speed)}x"
    }

    /** Loads the saved reading speed once; safe to call repeatedly from any composable. */
    fun ensurePrefs(context: Context) {
        synchronized(lock) {
            if (appContext == null) appContext = context.applicationContext
            if (prefs == null) {
                val p = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                prefs = p
                val saved = p.getFloat(KEY_SPEED, 1.0f).coerceIn(SPEEDS.first(), SPEEDS.last())
                if (_state.value.speed != saved) {
                    _state.value = _state.value.copy(speed = saved)
                }
            }
        }
    }

    /** Reads an assistant reply aloud (strips thinking/tool/memory markers, code blocks, URLs, and Markdown). */
    fun playMessage(context: Context, messageId: String, rawContent: String) {
        ensurePrefs(context)
        startTargetAsync(context, messageId, rawContent, fromSelection = false)
    }

    /** Reads user-selected chat text aloud (keeps the text the user highlighted, with light cleanup only). */
    fun playSelection(context: Context, selectedText: String) {
        ensurePrefs(context)
        startTargetAsync(context, SELECTION_TARGET_ID, selectedText, fromSelection = true)
    }

    /** Pauses playback while remembering the exact sentence and word offset. */
    fun pause() {
        val engineToStop: TextToSpeech?
        synchronized(lock) {
            val cur = _state.value
            if (!cur.isActive || cur.isPaused) return
            prepareJob?.cancel()
            prepareJob = null
            if (online == null) activeToken++ else online?.controls?.paused?.value = true
            engineToStop = tts
            if (segments.isEmpty()) {
                // Still preparing text on the background thread: nothing to resume yet, so reset cleanly to idle.
                _state.value = ReadAloudState(speed = cur.speed)
                _progress.value = ReadAloudProgress()
            } else {
                _state.value = cur.copy(isPlaying = false, isPaused = true, isLoading = false)
            }
        }
        abandonAudioFocus()
        runOnMain { runCatching { engineToStop?.stop() } }
    }

    /** Resumes paused playback from the saved position at the current speed. */
    fun resume(context: Context) {
        ensurePrefs(context)
        if (_state.value.isFinished) {
            seekTo(context, 0)
            return
        }
        val token: Long
        synchronized(lock) {
            val cur = _state.value
            if (!cur.isPaused || segments.isEmpty()) return
            if (online == null) activeToken++
            token = activeToken
            retriedDeadEngine = false
            val ready = online?.isReady(currentSegmentIndex) ?: (engineState == EngineState.READY && tts != null)
            _state.value = cur.copy(
                isPlaying = ready,
                isPaused = false,
                isLoading = !ready,
                preview = segments.getOrNull(currentSegmentIndex)?.text ?: cur.preview
            )
        }
        JarvisVoice.stop()
        requestAudioFocus()
        runOnMain { startSpeakingOnMain(token, resume = true) }
    }

    /** Stops playback completely and resets UI state back to idle (keeps the chosen speed). */
    fun stop() {
        val engineToStop: TextToSpeech?
        synchronized(lock) {
            prepareJob?.cancel()
            prepareJob = null
            online?.stop()
            online = null
            activeToken++
            segments = emptyList()
            currentSegmentIndex = 0
            currentCharOffset = 0
            nextToEnqueue = 0
            retriedDeadEngine = false
            consecutiveErrors = 0
            engineToStop = tts
            val speed = _state.value.speed
            if (_state.value.isActive) {
                _state.value = ReadAloudState(speed = speed)
            }
            _progress.value = ReadAloudProgress()
        }
        abandonAudioFocus()
        runOnMain { runCatching { engineToStop?.stop() } }
    }

    /**
     * Jumps playback to [segmentIndex]. When [playIfPaused] is true (e.g. tapping a sentence directly),
     * starts speaking immediately even if currently paused; when false (e.g. Previous/Next while paused),
     * moves the cursor without auto-resuming.
     */
    fun seekTo(context: Context, segmentIndex: Int, playIfPaused: Boolean = true) {
        ensurePrefs(context)
        val tokenToSpeak: Long?
        val engineToStop: TextToSpeech?
        synchronized(lock) {
            val cur = _state.value
            if (!cur.isActive || segments.isEmpty()) return
            val targetIdx = segmentIndex.coerceIn(0, segments.lastIndex)
            activeToken++
            currentSegmentIndex = targetIdx
            currentCharOffset = 0
            nextToEnqueue = 0
            retriedDeadEngine = false
            consecutiveErrors = 0
            val text = segments[targetIdx].text
            _progress.value = ReadAloudProgress(segmentIndex = targetIdx, wordStart = 0, wordEnd = 0)
            if (cur.isPaused && !playIfPaused) {
                tokenToSpeak = if (online != null) activeToken else null
                engineToStop = tts
                _state.value = cur.copy(
                    isFinished = false,
                    preview = text,
                    segmentIndex = targetIdx
                )
            } else {
                tokenToSpeak = activeToken
                engineToStop = null
                val ready = online?.isReady(targetIdx) ?: (engineState == EngineState.READY && tts != null)
                _state.value = cur.copy(
                    isFinished = false,
                    isPlaying = ready,
                    isPaused = false,
                    isLoading = !ready,
                    preview = text,
                    segmentIndex = targetIdx
                )
            }
        }
        if (tokenToSpeak != null) {
            if (!_state.value.isPaused) {
                JarvisVoice.stop()
                requestAudioFocus()
            }
            runOnMain { startSpeakingOnMain(tokenToSpeak) }
        } else {
            runOnMain { runCatching { engineToStop?.stop() } }
        }
    }

    /** Updates and persists the playback speed; if currently playing, restarts immediately from the current word. */
    fun setSpeed(context: Context, newSpeed: Float) {
        ensurePrefs(context)
        val clamped = newSpeed.coerceIn(SPEEDS.first(), SPEEDS.last())
        val tokenToRestart: Long?
        synchronized(lock) {
            prefs?.edit()?.putFloat(KEY_SPEED, clamped)?.apply()
            val cur = _state.value
            if (cur.speed == clamped) return
            online?.controls?.speed = clamped
            if (online == null && cur.isPlaying && segments.isNotEmpty()) {
                activeToken++
                tokenToRestart = activeToken
                retriedDeadEngine = false
                _state.value = cur.copy(speed = clamped)
            } else {
                tokenToRestart = null
                _state.value = cur.copy(speed = clamped)
            }
        }
        if (tokenToRestart != null) {
            runOnMain { startSpeakingOnMain(tokenToRestart) }
        }
    }

    // ------------------------------------------------------------------ internal playback

    private fun startTargetAsync(context: Context, targetId: String, rawText: String, fromSelection: Boolean) {
        if (rawText.isBlank()) {
            showToast(context, L.components.readAloud.nothingToRead)
            return
        }
        val app = context.applicationContext
        val token: Long
        val engineToStop: TextToSpeech?
        synchronized(lock) {
            prepareJob?.cancel()
            prepareJob = null
            online?.stop()
            online = null
            activeToken++
            token = activeToken
            segments = emptyList()
            currentSegmentIndex = 0
            currentCharOffset = 0
            nextToEnqueue = 0
            retriedDeadEngine = false
            consecutiveErrors = 0
            engineToStop = tts
            _state.value = ReadAloudState(
                targetId = targetId,
                isPlaying = false,
                isPaused = false,
                isLoading = true,
                speed = _state.value.speed,
                preview = "",
                segmentIndex = 0,
                segmentCount = 0
            )
        }
        runOnMain { runCatching { engineToStop?.stop() } }

        val job = scope.launch {
            val cleaned = if (fromSelection) cleanSelectionForSpeech(rawText) else cleanMessageForSpeech(rawText)
            val profiles = VoiceProfiles.chat(app)
            val profile = profiles.current.value
            val sentences = segmentText(cleaned)
            val parts = if (profile.online) onlineBlocks(sentences) else sentences
            val cacheDir = if (profile.online) app.cacheDir else null
            var empty = false
            val proceed = synchronized(lock) {
                if (token != activeToken) return@synchronized false
                if (parts.isEmpty()) {
                    finishPlaybackLocked()
                    empty = true
                    return@synchronized false
                }
                if (profile.online) online = OnlineReader(profiles, profile, parts, _state.value.speed, cacheDir)
                else deviceProfile = profile
                segments = parts
                currentSegmentIndex = 0
                currentCharOffset = 0
                nextToEnqueue = 0
                val ready = online == null && engineState == EngineState.READY && tts != null
                _state.value = _state.value.copy(
                    isPlaying = ready,
                    isPaused = false,
                    isLoading = !ready,
                    preview = parts.first().text,
                    segmentIndex = 0,
                    segmentCount = parts.size,
                    segments = parts,
                    online = profile.online
                )
                _progress.value = ReadAloudProgress(segmentIndex = 0, wordStart = 0, wordEnd = 0)
                true
            }
            if (empty) {
                abandonAudioFocus()
                showToast(app, L.components.readAloud.nothingToRead)
                return@launch
            }
            if (!proceed) return@launch
            runOnMain {
                if (synchronized(lock) { token != activeToken || _state.value.isPaused }) return@runOnMain
                JarvisVoice.stop()
                requestAudioFocus()
                startSpeakingOnMain(token)
            }
        }
        synchronized(lock) {
            if (token == activeToken) prepareJob = job else job.cancel()
        }
    }

    private fun startOnline(reader: OnlineReader, token: Long, resume: Boolean) {
        reader.seek(currentSegmentIndex, _state.value.isPaused, resume, position = { index, loading, fraction ->
            synchronized(lock) {
                if (token == activeToken && !_state.value.isPaused) {
                    currentSegmentIndex = index
                    val cur = _state.value
                    if (cur.segmentIndex != index || cur.isLoading != loading) {
                        _state.value = cur.copy(isPlaying = !loading, isLoading = loading,
                            preview = segments[index].text, segmentIndex = index)
                    }
                    // The audio provides time, not word offsets.
                    _progress.value = ReadAloudProgress(index, audioFraction = fraction)
                }
            }
        }, finished = { failure ->
            synchronized(lock) {
                if (token == activeToken) {
                    // Only Stop or a different target ends the session. Replaying
                    // after completion or a failed later request reuses earlier clips.
                    if (failure != null && !reader.hasAudio()) {
                        finishPlaybackLocked()
                    } else {
                        _state.value = _state.value.copy(isPlaying = false, isLoading = false,
                            isPaused = true, isFinished = failure == null)
                        if (failure == null) {
                            _progress.value = ReadAloudProgress(currentSegmentIndex, audioFraction = 1f)
                        }
                    }
                    abandonAudioFocus()
                    if (failure != null) appContext?.let { showToast(it, failure.speechMessage()) }
                }
            }
        })
    }

    /** All player and engine transitions run on the main thread. */
    private fun startSpeakingOnMain(token: Long, resume: Boolean = false) {
        val engine: TextToSpeech?
        val needInit: Boolean
        synchronized(lock) {
            if (token != activeToken) return
            online?.let { startOnline(it, token, resume); return }
            when {
                engineState == EngineState.READY && tts != null -> {
                    engine = tts
                    needInit = false
                }
                engineState == EngineState.INITIALIZING -> {
                    // Already binding; its onInit callback will pick up the latest activeToken.
                    return
                }
                else -> {
                    engine = null
                    needInit = true
                    engineState = EngineState.INITIALIZING
                }
            }
        }

        if (needInit) {
            val ctx = appContext ?: return
            try {
                var instance: TextToSpeech? = null
                instance = TextToSpeech(ctx) { status ->
                    // Always post so the constructor returns and `instance` / `tts` are assigned first,
                    // even if an OEM engine invokes OnInitListener synchronously inside the constructor.
                    mainHandler.post { onEngineInitialized(instance, status) }
                }
                synchronized(lock) { tts = instance }
            } catch (t: Throwable) {
                Log.w(TAG, "TextToSpeech creation failed: ${t.message}")
                onEngineInitFailed()
            }
            return
        }

        if (engine != null) {
            enqueueFromSavedPositionOnMain(engine, token)
        }
    }

    private fun onEngineInitialized(instance: TextToSpeech?, status: Int) {
        if (status != TextToSpeech.SUCCESS || instance == null) {
            Log.w(TAG, "TextToSpeech init failed with status=$status")
            runCatching { instance?.shutdown() }
            onEngineInitFailed()
            return
        }

        runCatching {
            instance.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
        }
        instance.setOnUtteranceProgressListener(utteranceListener)

        val tokenToSpeak: Long?
        synchronized(lock) {
            if (tts !== instance) {
                // Superseded by another instance
                runCatching { instance.shutdown() }
                return
            }
            engineState = EngineState.READY
            configuredProfile = VoiceProfile(VoiceProvider.DEVICE)
            val cur = _state.value
            if (online == null && cur.isActive && !cur.isPaused && segments.isNotEmpty()) {
                _state.value = cur.copy(isPlaying = true, isLoading = false)
                tokenToSpeak = activeToken
            } else {
                tokenToSpeak = null
            }
        }

        if (tokenToSpeak != null) {
            enqueueFromSavedPositionOnMain(instance, tokenToSpeak)
        }
    }

    private fun onEngineInitFailed() {
        val ctx: Context?
        synchronized(lock) {
            tts = null
            engineState = EngineState.IDLE
            if (online != null || segments.isEmpty()) return
            activeToken++
            segments = emptyList()
            currentSegmentIndex = 0
            currentCharOffset = 0
            nextToEnqueue = 0
            ctx = appContext
            val speed = _state.value.speed
            if (_state.value.isActive) {
                _state.value = ReadAloudState(speed = speed)
            }
            _progress.value = ReadAloudProgress()
        }
        abandonAudioFocus()
        if (ctx != null) showToast(ctx, L.components.readAloud.ttsUnavailable)
    }

    private class EnqueuePlan(
        val firstSlice: String,
        val firstIdx: Int,
        val firstOffset: Int,
        val extraSegments: List<Pair<Int, String>>,
        val speed: Float
    )

    private fun enqueueFromSavedPositionOnMain(engine: TextToSpeech, token: Long) {
        val profile = synchronized(lock) {
            if (token != activeToken || online != null) return
            deviceProfile
        }
        // Serialize binder calls so a superseded choice cannot replace a newer one mid-reply.
        if (profile != configuredProfile) {
            configuredProfile = null
            scope.launch {
                deviceSetup.withLock {
                    if (synchronized(lock) { token != activeToken || tts !== engine }) return@withLock
                    val ok = runCatching { engine.applyVoice(profile, profile.pitch) }.getOrDefault(false)
                    withContext(Dispatchers.Main) {
                        if (synchronized(lock) { token != activeToken || tts !== engine }) return@withContext
                        if (ok) configuredProfile = profile
                        else appContext?.let { showToast(it, L.speech.voiceError) }
                        queueDeviceOnMain(engine, token)
                    }
                }
            }
            return
        }
        queueDeviceOnMain(engine, token)
    }

    private fun queueDeviceOnMain(engine: TextToSpeech, token: Long) {
        val plan: EnqueuePlan? = synchronized(lock) {
            if (token != activeToken || segments.isEmpty()) return
            var segIdx = currentSegmentIndex.coerceIn(0, segments.lastIndex)
            var offset = currentCharOffset.coerceIn(0, segments[segIdx].text.length)

            // If saved offset is at the trailing whitespace/end of a segment, advance to the next segment.
            while (segIdx < segments.size && segments[segIdx].text.substring(offset).isBlank()) {
                segIdx++
                offset = 0
            }
            if (segIdx >= segments.size) {
                finishPlaybackLocked()
                return@synchronized null
            }

            currentSegmentIndex = segIdx
            currentCharOffset = offset
            val segText = segments[segIdx].text
            val firstSlice = segText.substring(offset)
            val extraSegments = ArrayList<Pair<Int, String>>(QUEUE_WINDOW)
            nextToEnqueue = segIdx + 1
            while (nextToEnqueue < segments.size && nextToEnqueue < segIdx + QUEUE_WINDOW) {
                extraSegments.add(nextToEnqueue to segments[nextToEnqueue].text)
                nextToEnqueue++
            }
            val speed = _state.value.speed
            _state.value = _state.value.copy(
                isPlaying = true,
                isPaused = false,
                isLoading = false,
                preview = segText,
                segmentIndex = segIdx,
                segmentCount = segments.size
            )
            _progress.value = ReadAloudProgress(segmentIndex = segIdx, wordStart = offset, wordEnd = offset)
            EnqueuePlan(firstSlice, segIdx, offset, extraSegments, speed)
        }

        if (plan == null) {
            abandonAudioFocus()
            return
        }

        runCatching { engine.setSpeechRate(plan.speed) }
        val firstResult = runCatching {
            engine.speak(plan.firstSlice, TextToSpeech.QUEUE_FLUSH, null, utteranceId(token, plan.firstIdx, plan.firstOffset))
        }.getOrDefault(TextToSpeech.ERROR)

        if (firstResult != TextToSpeech.SUCCESS) {
            Log.w(TAG, "TTS speak refused ($firstResult); recreating engine once")
            handleDeadEngineOnMain(engine, token)
            return
        }

        for ((idx, text) in plan.extraSegments) {
            runCatching {
                engine.speak(text, TextToSpeech.QUEUE_ADD, null, utteranceId(token, idx, 0))
            }
        }
    }

    private fun handleDeadEngineOnMain(dead: TextToSpeech, token: Long) {
        val shouldRetry: Boolean
        synchronized(lock) {
            if (token != activeToken) return
            if (tts === dead) {
                tts = null
                engineState = EngineState.IDLE
            }
            shouldRetry = !retriedDeadEngine
            retriedDeadEngine = true
            if (shouldRetry) {
                _state.value = _state.value.copy(isPlaying = false, isLoading = true)
            }
        }
        runCatching { dead.shutdown() }
        if (shouldRetry) {
            startSpeakingOnMain(token)
        } else {
            onEngineInitFailed()
        }
    }

    private val utteranceListener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {
            val parsed = parseUtteranceId(utteranceId) ?: return
            synchronized(lock) {
                if (parsed.token != activeToken) return
                if (parsed.segmentIndex !in segments.indices) return
                consecutiveErrors = 0
                currentSegmentIndex = parsed.segmentIndex
                currentCharOffset = parsed.baseOffset
                val cur = _state.value
                if (cur.isActive && !cur.isPaused) {
                    _state.value = cur.copy(
                        isPlaying = true,
                        isLoading = false,
                        preview = segments[parsed.segmentIndex].text,
                        segmentIndex = parsed.segmentIndex,
                        segmentCount = segments.size
                    )
                    _progress.value = ReadAloudProgress(
                        segmentIndex = parsed.segmentIndex,
                        wordStart = parsed.baseOffset,
                        wordEnd = parsed.baseOffset
                    )
                }
            }
        }

        override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
            val parsed = parseUtteranceId(utteranceId) ?: return
            synchronized(lock) {
                if (parsed.token != activeToken) return
                val seg = segments.getOrNull(parsed.segmentIndex)?.text ?: return
                val wStart = (parsed.baseOffset + start).coerceIn(0, seg.length)
                val wEnd = (parsed.baseOffset + end).coerceIn(wStart, seg.length)
                currentSegmentIndex = parsed.segmentIndex
                currentCharOffset = wStart
                _progress.value = ReadAloudProgress(
                    segmentIndex = parsed.segmentIndex,
                    wordStart = wStart,
                    wordEnd = wEnd
                )
            }
        }

        override fun onDone(utteranceId: String?) {
            val parsed = parseUtteranceId(utteranceId) ?: return
            var nextPair: Pair<Int, String>? = null
            var finished = false
            synchronized(lock) {
                if (parsed.token != activeToken) return
                consecutiveErrors = 0
                if (parsed.segmentIndex >= segments.lastIndex) {
                    finishPlaybackLocked()
                    finished = true
                } else {
                    if (currentSegmentIndex <= parsed.segmentIndex) {
                        currentSegmentIndex = parsed.segmentIndex + 1
                        currentCharOffset = 0
                    }
                    if (nextToEnqueue < segments.size) {
                        nextPair = nextToEnqueue to segments[nextToEnqueue].text
                        nextToEnqueue++
                    }
                }
            }
            if (finished) {
                abandonAudioFocus()
            } else {
                nextPair?.let { (idx, text) ->
                    runOnMain {
                        val engine = synchronized(lock) { if (parsed.token == activeToken) tts else null }
                        if (engine != null) {
                            runCatching { engine.speak(text, TextToSpeech.QUEUE_ADD, null, utteranceId(parsed.token, idx, 0)) }
                        }
                    }
                }
            }
        }

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) = handleError(utteranceId)

        override fun onError(utteranceId: String?, errorCode: Int) = handleError(utteranceId)

        private fun handleError(utteranceId: String?) {
            val parsed = parseUtteranceId(utteranceId) ?: return
            var nextPair: Pair<Int, String>? = null
            var finished = false
            synchronized(lock) {
                if (parsed.token != activeToken) return
                consecutiveErrors++
                if (parsed.segmentIndex >= segments.lastIndex || consecutiveErrors >= 2) {
                    finishPlaybackLocked()
                    finished = true
                } else {
                    if (currentSegmentIndex <= parsed.segmentIndex) {
                        currentSegmentIndex = parsed.segmentIndex + 1
                        currentCharOffset = 0
                    }
                    if (nextToEnqueue < segments.size) {
                        nextPair = nextToEnqueue to segments[nextToEnqueue].text
                        nextToEnqueue++
                    }
                }
            }
            if (finished) {
                abandonAudioFocus()
            } else {
                nextPair?.let { (idx, text) ->
                    runOnMain {
                        val engine = synchronized(lock) { if (parsed.token == activeToken) tts else null }
                        if (engine != null) {
                            runCatching { engine.speak(text, TextToSpeech.QUEUE_ADD, null, utteranceId(parsed.token, idx, 0)) }
                        }
                    }
                }
            }
        }
    }

    private fun finishPlaybackLocked() {
        online?.stop()
        online = null
        activeToken++
        segments = emptyList()
        currentSegmentIndex = 0
        currentCharOffset = 0
        nextToEnqueue = 0
        retriedDeadEngine = false
        consecutiveErrors = 0
        _state.value = ReadAloudState(speed = _state.value.speed)
        _progress.value = ReadAloudProgress()
    }

    private data class ParsedUtterance(val token: Long, val segmentIndex: Int, val baseOffset: Int)

    private fun utteranceId(token: Long, segmentIndex: Int, baseOffset: Int): String =
        "ra_${token}_${segmentIndex}_${baseOffset}"

    private fun parseUtteranceId(id: String?): ParsedUtterance? {
        if (id == null || !id.startsWith("ra_")) return null
        val parts = id.split('_')
        if (parts.size != 4) return null
        val token = parts[1].toLongOrNull() ?: return null
        val seg = parts[2].toIntOrNull() ?: return null
        val off = parts[3].toIntOrNull() ?: return null
        return ParsedUtterance(token, seg, off)
    }

    // ------------------------------------------------------------------ audio focus

    private fun requestAudioFocus() {
        val ctx = appContext ?: return
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= 26) {
                focusRequest?.let { am.abandonAudioFocusRequest(it) }
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setOnAudioFocusChangeListener(focusListener, mainHandler)
                    .build()
                focusRequest = req
                am.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            }
        }
    }

    private fun abandonAudioFocus() {
        val ctx = appContext ?: return
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= 26) {
                focusRequest?.let { am.abandonAudioFocusRequest(it) }
                focusRequest = null
            } else {
                @Suppress("DEPRECATION")
                am.abandonAudioFocus(focusListener)
            }
        }
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }

    private fun showToast(context: Context, message: String) {
        val app = context.applicationContext
        runOnMain { Toast.makeText(app, message, Toast.LENGTH_SHORT).show() }
    }

    // ------------------------------------------------------------------ text cleaning & segmentation

    private val fencedBacktick = Regex("```[\\s\\S]*?(?:```|$)")
    private val fencedTilde = Regex("~~~[\\s\\S]*?(?:~~~|$)")
    private val mdImage = Regex("!\\[[^\\]]*\\]\\([^)]*\\)")
    private val mdLink = Regex("\\[([^\\]]+)\\]\\([^)]*\\)")
    private val mdRefLink = Regex("\\[([^\\]]+)\\]\\[[^\\]]*\\]")
    private val mdRefDef = Regex("(?m)^\\s*\\[[^\\]]+\\]:\\s*\\S+.*$")
    private val htmlComment = Regex("<!--[\\s\\S]*?-->")
    private val htmlTag = Regex("</?[a-zA-Z][^>]*>")
    private val bareUrl = Regex("(?:https?|file)://\\S+")
    private val tableDivider = Regex("(?m)^\\s*\\|?[\\s:\\-|]+\\|[\\s:\\-|]*$")
    private val headingPrefix = Regex("(?m)^\\s{0,3}#{1,6}\\s+")
    private val blockquotePrefix = Regex("(?m)^\\s*>+\\s?")
    private val horizontalRule = Regex("(?m)^\\s*([-*_])(?:\\s*\\1){2,}\\s*$")
    private val taskBox = Regex("(?m)^\\s*[-*+]\\s+\\[[ xX]\\]\\s+")
    private val bulletPrefix = Regex("(?m)^\\s*[-*•◦+]\\s+")
    private val boldItalic = Regex("\\*{3}([^*\\n]+)\\*{3}")
    private val boldStar = Regex("\\*{2}([^*\\n]+)\\*{2}")
    private val boldUnder = Regex("(?<!\\w)__([^_\\n]+)__(?!\\w)")
    private val italicStar = Regex("\\*([^\\s*][^\\n*]*?[^\\s*]|[^\\s*])\\*")
    private val italicUnder = Regex("(?<!\\w)_([^\\s_][^\\n_]*?[^\\s_]|[^\\s_])_(?!\\w)")
    private val strike = Regex("~~([^~\\n]+)~~")
    private val inlineCode = Regex("`([^`\\n]+)`")
    private val latexDelims = Regex("\\$\\$|\\\\\\[|\\\\\\]|\\\\\\(|\\\\\\)")
    private val sentenceSplit = Regex("(?<=[.!?])(?:\\s+|$)|(?<=[।॥。！？؟])\\s*")
    private val softClauseSplit = Regex("(?<=[,;:])\\s+")

    /** Cleans a full assistant Markdown reply so it sounds natural when spoken. */
    internal fun cleanMessageForSpeech(raw: String): String {
        if (raw.isBlank()) return ""
        var s = MemoryBlocks.strip(raw)
        s = JarvisText.report(s)
        if (s.isBlank()) return ""

        s = fencedBacktick.replace(s, "\n")
        s = fencedTilde.replace(s, "\n")
        s = mdImage.replace(s, " ")
        s = mdLink.replace(s, "$1")
        s = mdRefLink.replace(s, "$1")
        s = mdRefDef.replace(s, "")
        s = htmlTag.replace(s, " ")
        s = bareUrl.replace(s, " ")
        s = tableDivider.replace(s, "")
        s = s.replace("|", ", ")
        s = horizontalRule.replace(s, "\n")
        s = headingPrefix.replace(s, "")
        s = blockquotePrefix.replace(s, "")
        s = taskBox.replace(s, "")
        s = bulletPrefix.replace(s, "")
        s = boldItalic.replace(s, "$1")
        s = boldStar.replace(s, "$1")
        s = boldUnder.replace(s, "$1")
        s = italicStar.replace(s, "$1")
        s = italicUnder.replace(s, "$1")
        s = strike.replace(s, "$1")
        s = inlineCode.replace(s, "$1")
        s = latexDelims.replace(s, " ")
        s = s.replace("`", "")
        s = s.replace(Regex("[ \\t]+"), " ")
        s = s.replace(Regex(" ?\\n ?"), "\n")
        s = s.replace(Regex("\\n{2,}"), "\n")
        return s.trim()
    }

    /** Light cleanup for text the user explicitly highlighted in the chat feed. */
    internal fun cleanSelectionForSpeech(raw: String): String {
        if (raw.isBlank()) return ""
        return htmlComment.replace(raw, " ")
            .replace("\t", ", ")
            .replace(Regex("[ ]{2,}"), " ")
            .replace(Regex("\\n{2,}"), "\n")
            .trim()
    }

    /** Splits cleaned text into TTS-safe sentence segments (preserving paragraph breaks for the reader overlay). */
    internal fun segmentText(text: String): List<SpeechSegment> {
        if (text.isBlank()) return emptyList()
        val out = ArrayList<SpeechSegment>()
        for (line in text.split('\n')) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            var isFirstInParagraph = out.isNotEmpty()
            val sentences = sentenceSplit.split(trimmed)
            for (sentence in sentences) {
                val s = sentence.trim()
                if (s.isEmpty() || !hasSpeakableContent(s)) continue
                if (s.length <= MAX_SEGMENT_CHARS) {
                    out.add(SpeechSegment(s, paragraphBreakBefore = isFirstInParagraph))
                    isFirstInParagraph = false
                } else {
                    val beforeSize = out.size
                    val pieces = ArrayList<String>()
                    appendBounded(s, pieces)
                    for (piece in pieces) {
                        out.add(SpeechSegment(piece, paragraphBreakBefore = isFirstInParagraph && out.size == beforeSize))
                        isFirstInParagraph = false
                    }
                }
            }
        }
        return out
    }

    private fun hasSpeakableContent(s: String): Boolean = s.any { it.isLetterOrDigit() }

    private fun appendBounded(longText: String, out: MutableList<String>) {
        val clauses = softClauseSplit.split(longText)
        val sb = StringBuilder()
        for (clause in clauses) {
            val c = clause.trim()
            if (c.isEmpty()) continue
            if (c.length > MAX_SEGMENT_CHARS) {
                if (sb.isNotEmpty()) {
                    out.add(sb.toString().trim())
                    sb.clear()
                }
                for (word in c.split(' ')) {
                    if (word.isEmpty()) continue
                    if (sb.length + word.length + 1 > MAX_SEGMENT_CHARS && sb.isNotEmpty()) {
                        out.add(sb.toString().trim())
                        sb.clear()
                    }
                    if (word.length > MAX_SEGMENT_CHARS) {
                        var pos = 0
                        while (pos < word.length) {
                            var end = (pos + MAX_SEGMENT_CHARS).coerceAtMost(word.length)
                            if (end < word.length && word[end].isLowSurrogate()) end--
                            out.add(word.substring(pos, end))
                            pos = end
                        }
                    } else {
                        if (sb.isNotEmpty()) sb.append(' ')
                        sb.append(word)
                    }
                }
            } else {
                if (sb.length + c.length + 1 > MAX_SEGMENT_CHARS && sb.isNotEmpty()) {
                    out.add(sb.toString().trim())
                    sb.clear()
                }
                if (sb.isNotEmpty()) sb.append(' ')
                sb.append(c)
            }
        }
        if (sb.isNotBlank()) out.add(sb.toString().trim())
    }
}
