package ai.antigem.data.agent.agy

import ai.antigem.data.remote.services.AgyRpcError
import com.squareup.wire.GrpcStatus
import exa.language_server_pb.Slice
import java.io.IOException

/** Each subscription starts with a snapshot. Recalculate its bounds after every disconnect.
 * The sidebar can be behind the stream, or ahead of it if events were missed. */
internal class AgyHistoryRequest(
    val count: Int,
    private val tail: Int,
    executorCount: Int
) {
    var steps = historyPage(count, tail)
        private set
    var executors: Slice? = if (executorCount > 64) Slice(executorCount - 16, executorCount.coerceAtMost(Int.MAX_VALUE - 16) + 16) else Slice(0, 64)
        private set
    private var correctedExecutors = false
    var corrected = false
        private set

    /** Older hubs can reject the metadata bounds. Never remove the step bounds. */
    fun omitMetadataBounds(): Boolean {
        if (executors == null) return false
        executors = null
        return true
    }

    /** True means discard this snapshot and try the corrected slice. Each fallback is finite. */
    fun adjust(total: Int, lastStep: Int, executorTotal: Int, lastExecutor: Int): Boolean {
        if ((total == 0 && count > 0) || lastStep < total - 1) {
            if (!corrected && total > 0) {
                val next = if (total <= tail) Slice(0, total) else historyPage(total, tail)
                corrected = true
                if (next != steps) {
                    steps = next
                    return true
                }
            }
            if (omitMetadataBounds()) return true
            error("The hub did not return the requested history page")
        }
        if (executors == null || lastExecutor >= executorTotal - 1) return false
        // A long turn can outgrow a previously valid executor hint.
        val exact = Slice((executorTotal - 16).coerceAtLeast(0), executorTotal)
        executors = if (!correctedExecutors && executors != exact) exact else null
        correctedExecutors = true
        return true
    }
}

/** Only the read subscription is retried. A closed stream is not a turn completion. */
internal fun liveReadRetryDelay(failure: Exception?, attempt: Int): Long? {
    val transient = when (failure) {
        null, is IOException, is AgyRpcError.DaemonOffline -> true
        is AgyRpcError.Unauthenticated -> attempt == 0 // the transport just invalidated the token
        is AgyRpcError.ServerError -> when (failure.status) {
            GrpcStatus.CANCELLED, GrpcStatus.DEADLINE_EXCEEDED, GrpcStatus.UNAVAILABLE,
            GrpcStatus.ABORTED, GrpcStatus.INTERNAL, GrpcStatus.UNKNOWN, GrpcStatus.RESOURCE_EXHAUSTED -> true
            else -> false
        }
        else -> false
    }
    return if (transient) (1_000L shl attempt.coerceIn(0, 5)).coerceAtMost(30_000L) else null
}

/** One per open chat. A quiet tool is fine. Require independent evidence of a missed
 * update and probe an unchanged disagreement only once (e.g. background work). */
internal class AgyStreamWatchdog {
    private var mismatchSince = -1L
    private var lastProbe = -1L
    private var probedSteps = -1
    private var probedRunning = false

    fun resetTimer() {
        mismatchSince = -1L
    }

    fun shouldRefresh(
        now: Long, silentMs: Long, running: Boolean, steps: Int, summaryRunning: Boolean, summarySteps: Int
    ): Boolean {
        if (running == summaryRunning && steps >= summarySteps) {
            resetTimer()
            probedSteps = -1
            return false
        }
        if (silentMs < 5_000L || (probedRunning == summaryRunning && summarySteps == probedSteps)) {
            resetTimer()
            return false
        }
        if (mismatchSince < 0) mismatchSince = now
        if (now - mismatchSince < 4_000L || (lastProbe >= 0 && now - lastProbe < 20_000L)) return false
        lastProbe = now
        probedSteps = summarySteps
        probedRunning = summaryRunning
        resetTimer()
        return true
    }
}

/** Main-thread state for one selected chat. A surviving ViewModel can outlive its Activity.
 * A foreground event is consumed once, including when the two chat windows share it. */
internal class AgyResumeGuard {
    private var hiddenAt: Long? = null
    private var progressAt: Long? = null

    fun hidden(now: Long) {
        hiddenAt = now
    }

    fun progressed(now: Long) {
        progressAt = now
    }

    fun resumed(now: Long): Boolean {
        val left = hiddenAt ?: return false
        hiddenAt = null
        if (now - left < 15_000L) return false
        // Live frames still arriving as the window opens already cover the gap.
        return progressAt?.let { now - it >= 5_000L } ?: true
    }
}
