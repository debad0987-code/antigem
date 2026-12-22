package ai.antigem.data.local

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class ForegroundRecoveryTest {
    @Test fun stoppedByUserOrChangedServer() = runBlocking {
        var eligible = false
        var probes = 0
        suspend fun check() = foregroundRecovery(
            eligible = { eligible },
            listening = { probes++; false },
            hubStatus = { error("No live bridge") },
            settle = { eligible = false }
        )
        assertEquals(ForegroundRecovery.NONE, check())
        assertEquals(0, probes)
        eligible = true
        assertEquals(ForegroundRecovery.NONE, check())
        assertEquals(1, probes)
    }

    @Test fun twoRefusalsGiveOneBridgeRestart() = runBlocking {
        var probes = 0
        val result = foregroundRecovery({ true }, { probes++; false }, { error("No live bridge") }, {})
        assertEquals(ForegroundRecovery.BRIDGE, result)
        assertEquals(2, probes)
    }

    @Test fun listenerReturnsOnWake() = runBlocking {
        var probes = 0
        val result = foregroundRecovery({ true }, { ++probes == 2 }, { "online" }, {})
        assertEquals(ForegroundRecovery.NONE, result)
    }

    @Test fun lostStatusOnWakeNeedsAConfirmedExit() = runBlocking {
        for (next in listOf(null, "online", "error")) {
            var reads = 0
            val result = foregroundRecovery({ true }, { true }, { if (++reads == 1) null else next }, {})
            assertEquals(if (next == "error") ForegroundRecovery.HUB else ForegroundRecovery.NONE, result)
            assertEquals(2, reads)
        }
        var eligible = true
        assertEquals(ForegroundRecovery.NONE, foregroundRecovery({ eligible }, { true }, { null }, { eligible = false }))
    }

    @Test fun liveBridgeNeverRestartsForHubProblems() = runBlocking {
        for (status in listOf("starting", "online", "idle", null)) {
            assertEquals(ForegroundRecovery.NONE, foregroundRecovery({ true }, { true }, { status }))
        }
        for (status in listOf("error", "stopped")) {
            assertEquals(ForegroundRecovery.HUB, foregroundRecovery({ true }, { true }, { status }))
        }
    }
}
