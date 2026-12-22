package ai.antigem.data.agent

import ai.antigem.domain.chat.BridgeEventCursor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BridgeEventCursorTest {
    @Test fun firstEventCanBeReplayedAfterAnEmptyAttach() {
        val cursor = BridgeEventCursor()
        assertEquals(-1L, cursor.since)
        assertFalse(cursor.attached(0, 0))
        assertEquals(0L, cursor.since)
        assertFalse(cursor.attached(0, 12))
        assertTrue(cursor.accept(0))
        assertFalse(cursor.accept(0))
        assertEquals(1L, cursor.since)
    }

    @Test fun disconnectDuringReplayStartsAtFirstUnseenEvent() {
        val cursor = BridgeEventCursor()
        assertFalse(cursor.attached(0, 20))
        assertEquals(20L, cursor.since)
        assertFalse(cursor.attached(0, 80))
        assertTrue(cursor.accept(20))
        assertFalse(cursor.attached(0, 90))
        assertEquals(21L, cursor.since)
    }

    @Test fun expiredBufferAndRestartRequestReconciliation() {
        val cursor = BridgeEventCursor()
        cursor.attached(0, 0)
        assertTrue(cursor.attached(15, 40))
        assertEquals(15L, cursor.since)
        assertTrue(cursor.accept(15))
        assertTrue(cursor.attached(0, 0))
        assertEquals(0L, cursor.since)
    }
}
