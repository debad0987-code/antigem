package ai.antigem.data.agent.agy

import ai.antigem.data.remote.services.AgyRpcError
import com.squareup.wire.GrpcStatus
import java.io.IOException
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgyStreamRecoveryTest {
    @Test fun resumeAfterSilenceRequestsOneSnapshotEvenIfBothStreamsLookActive() {
        val guard = AgyResumeGuard()
        assertFalse(guard.resumed(1_000))
        guard.progressed(2_000)
        guard.hidden(3_000)
        assertTrue(guard.resumed(123_000))
        assertFalse(guard.resumed(123_001))
    }

    @Test fun shortOverlayOrCurrentLiveFramesDoNotReopenThePage() {
        val guard = AgyResumeGuard()
        guard.hidden(1_000)
        assertFalse(guard.resumed(4_000))
        guard.hidden(5_000)
        guard.progressed(64_500)
        assertFalse(guard.resumed(65_000))
        guard.hidden(66_000)
        guard.progressed(70_000)
        assertTrue(guard.resumed(126_000))
    }

    @Test fun disconnectsBackOffAndStayCapped() {
        assertEquals(listOf(1000L, 2000L, 4000L, 8000L, 16000L, 30000L, 30000L),
            (0..6).map { liveReadRetryDelay(null, it) })
        assertEquals(1000L, liveReadRetryDelay(IOException(), 0))
        assertEquals(30000L, liveReadRetryDelay(AgyRpcError.DaemonOffline(), 100))
        assertEquals(2000L, liveReadRetryDelay(AgyRpcError.ServerError(GrpcStatus.UNAVAILABLE, "overflow"), 1))
    }

    @Test fun cancellationAndPermanentErrorsDoNotReopen() {
        assertNull(liveReadRetryDelay(CancellationException(), 0))
        assertNull(liveReadRetryDelay(AgyRpcError.ServerError(GrpcStatus.NOT_FOUND, "deleted"), 0))
        assertNull(liveReadRetryDelay(AgyRpcError.ServerError(GrpcStatus.PERMISSION_DENIED, "denied"), 0))
        assertEquals(1000L, liveReadRetryDelay(AgyRpcError.Unauthenticated(), 0))
        assertNull(liveReadRetryDelay(AgyRpcError.Unauthenticated(), 1))
    }

    @Test fun longTurnOutgrowsBothHintsButRetriesStayPaged() {
        for (tail in listOf(120, 270)) {
            val page = AgyHistoryRequest(1000, tail, 80)
            assertTrue(page.adjust(50_000, 1039, 500, 95))
            assertEquals(50_000 - tail, page.steps.start_index)
            assertEquals(50_040, page.steps.end_index_exclusive)
            assertTrue(page.adjust(50_000, 49_999, 500, 95))
            assertEquals(484, page.executors?.start_index)
            assertFalse(page.adjust(50_000, 49_999, 500, 499))
            assertTrue(page.omitMetadataBounds())
            assertFalse(page.omitMetadataBounds())
            assertEquals(50_000 - tail, page.steps.start_index)
        }
    }

    @Test fun compatibilityFallbackCannotLoopOrRemoveStepBounds() {
        val page = AgyHistoryRequest(10_000, 120, 0)
        assertTrue(page.adjust(25, -1, 0, -1))
        assertEquals(25, page.steps.end_index_exclusive)
        assertTrue(page.adjust(25, -1, 0, -1))
        assertTrue(runCatching { page.adjust(25, -1, 0, -1) }.exceptionOrNull() is IllegalStateException)
        assertEquals(25, page.steps.end_index_exclusive)
        assertFalse(AgyHistoryRequest(0, 120, 0).adjust(0, -1, 0, -1))
    }

    @Test fun quietBuildAndIdleChatDoNotCauseReads() {
        for (running in listOf(true, false)) {
            val watch = AgyStreamWatchdog()
            for (now in listOf(5_000L, 60_000L, 600_000L)) {
                assertFalse(watch.shouldRefresh(now, now, running, 99, running, 99))
                assertFalse(watch.shouldRefresh(now, now, running, 99, running, 98))
            }
        }
    }

    @Test fun aSustainedMismatchInEitherDirectionOrMissingStepsTriggersOneRead() {
        for (running in listOf(true, false)) {
            for (statusMismatch in listOf(true, false)) {
                val watch = AgyStreamWatchdog()
                val summaryRunning = if (statusMismatch) !running else running
                val count = if (statusMismatch) 50 else 51
                fun checkAt(now: Long, silent: Long = now, steps: Int = count) =
                    watch.shouldRefresh(now, silent, running, 50, summaryRunning, steps)

                assertFalse(checkAt(5_000))
                assertFalse(checkAt(9_000, silent = 500))
                assertFalse(checkAt(14_000))
                assertTrue(checkAt(18_000))
                assertFalse(checkAt(30_000))
                assertFalse(checkAt(80_000))
                assertFalse(checkAt(81_000, steps = count + 1))
                assertTrue(checkAt(85_000, steps = count + 2))
            }
        }
    }
}
