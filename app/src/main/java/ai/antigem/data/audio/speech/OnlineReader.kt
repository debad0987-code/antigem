package ai.antigem.data.audio.speech

import ai.antigem.data.audio.SpeechSegment
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.TimeSource
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

/**
 * One immutable provider snapshot per reading. Requests belong to the session, so
 * seeking never cancels a download that the new playback job is about to use.
 */
internal class OnlineReader(
    private val blocks: List<SpeechSegment>,
    speed: Float,
    dispatcher: CoroutineDispatcher,
    private val synthesize: suspend (String) -> ByteArray,
    private val cache: SpeechSessionCache = SpeechSessionCache(),
    private val play: suspend (ByteArray, PlaybackControls, (Int, Int) -> Unit) -> Unit
) {
    constructor(profiles: VoiceProfiles, profile: VoiceProfile, blocks: List<SpeechSegment>, speed: Float, cacheDir: File?) :
        this(blocks, speed, Dispatchers.Main.immediate,
            { text -> SpeechApi.synthesize(profiles, profile, text) },
            SpeechSessionCache(cacheDir),
            { audio, controls, position -> playSpeechAudio(audio, controls, onPosition = position) })

    val controls = PlaybackControls(speed)
    private val session = SupervisorJob()
    private val scope = CoroutineScope(session + dispatcher)
    private var playback: Job? = null
    private val audio = ConcurrentHashMap<Int, Deferred<SpeechClip>>()
    private val pending = ArrayDeque<Int>()
    private var latency = 2500L
    private var measuredChars = blocks.firstOrNull()?.text?.length ?: 1

    fun isReady(index: Int): Boolean = audio[index]?.let { it.isCompleted && !it.isCancelled } == true
    fun hasAudio(): Boolean = audio.values.any { it.isCompleted && !it.isCancelled }

    private fun fetch(index: Int) = audio.getOrPut(index) {
        // Don't throw away an already submitted request when rewinding. A burst
        // of manual jumps can displace an older unfinished request, never a result.
        pending.removeAll { audio[it]?.isActive != true }
        if (pending.size >= 2) audio.remove(pending.removeFirst())?.cancel()
        pending.addLast(index)
        scope.async {
            val started = TimeSource.Monotonic.markNow()
            val text = blocks[index].text
            val bytes = synthesize(text)
            ensureActive()
            latency = started.elapsedNow().inWholeMilliseconds
            measuredChars = text.length
            cache.keep(bytes)
        }
    }

    fun stop() {
        // Drop all replay data immediately, even if cancellation of a download
        // or the media player has yet to finish on its dispatcher.
        session.cancel()
        audio.clear()
        runCatching { cache.close() }
    }

    fun seek(
        index: Int, paused: Boolean, resume: Boolean,
        position: (index: Int, loading: Boolean, fraction: Float) -> Unit,
        finished: (Throwable?) -> Unit
    ) {
        if (!session.isActive) return
        if (resume && playback?.isActive == true) {
            controls.paused.value = false
            return
        }
        playback?.cancel()
        playback = null
        controls.paused.value = paused
        if (paused) return
        playback = scope.launch {
            try {
                for (i in index..blocks.lastIndex) {
                    ensureActive()
                    controls.paused.first { !it }
                    val request = fetch(i)
                    if (!request.isCompleted) position(i, true, 0f)
                    val clip = try {
                        request.await()
                    } catch (e: Exception) {
                        // Allow an explicit retry of this block without dropping earlier successes.
                        if (request.isCancelled) audio.remove(i, request)
                        throw e
                    }
                    val bytes = clip.read()
                    ensureActive()
                    controls.paused.first { !it }
                    position(i, false, 0f)
                    var needsNext = i < blocks.lastIndex && !audio.containsKey(i + 1)
                    play(bytes, controls) { elapsed, duration ->
                        position(i, false, if (duration > 0) (elapsed.toFloat() / duration).coerceIn(0f, 1f) else 0f)
                        if (needsNext && isActive && !controls.paused.value && shouldPrefetch(
                                elapsed, duration, controls.speed, latency, measuredChars, blocks[i + 1].text.length
                            )) {
                            needsNext = false
                            fetch(i + 1)
                        }
                    }
                }
                finished(null)
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                finished(SpeechFailure(SpeechProblem.AUDIO))
            } catch (e: Exception) {
                finished(e)
            }
        }
    }
}
