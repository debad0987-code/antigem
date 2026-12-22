package ai.antigem.data.audio.speech

import ai.antigem.data.audio.SpeechSegment
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OnlineReaderTest {
    private val blocks = listOf("first", "second", "third").map { SpeechSegment(it) }

    private fun OnlineReader.startAt(index: Int, paused: Boolean = false, resume: Boolean = false) =
        seek(index, paused, resume, { _, _, _ -> }, { error -> if (error != null) throw error })

    @Test fun stoppingEarlyNeverRequestsTheRest() = runTest {
        val requests = mutableListOf<String>()
        val reader = OnlineReader(blocks, 1f, StandardTestDispatcher(testScheduler), { text ->
            requests.add(text)
            text.encodeToByteArray()
        }) { _, _, tick ->
            tick(500, 10_000)
            awaitCancellation()
        }
        reader.startAt(0)
        runCurrent()
        reader.stop()
        runCurrent()
        assertEquals(listOf("first"), requests)
    }

    @Test fun pauseAndSeekReuseTheCurrentAndPrefetchedAudio() = runTest {
        val frames = Channel<Int>(Channel.UNLIMITED)
        val requests = mutableListOf<String>()
        val played = mutableListOf<String>()
        val reader = OnlineReader(blocks, 1f, StandardTestDispatcher(testScheduler), { text ->
            requests.add(text)
            text.encodeToByteArray()
        }) { audio, _, tick ->
            played.add(audio.decodeToString())
            while (true) tick(frames.receive(), 10_000)
        }
        try {
            reader.startAt(0)
            runCurrent()
            reader.controls.paused.value = true
            frames.send(9900)
            runCurrent()
            assertEquals(listOf("first"), requests)
            reader.controls.speed = 2f
            reader.startAt(0, resume = true)
            frames.send(9900)
            frames.send(9950)
            runCurrent()
            assertEquals(listOf("first", "second"), requests)
            assertEquals(listOf("first"), played)
            reader.startAt(1)
            runCurrent()
            reader.startAt(0)
            runCurrent()
            assertEquals(listOf("first", "second", "first"), played)
            assertEquals(listOf("first", "second"), requests)
            reader.startAt(2, paused = true)
            runCurrent()
            assertEquals(2, requests.size)
        } finally {
            reader.stop()
        }
    }

    @Test fun stopCancelsAnInFlightPrefetch() = runTest {
        var cancelled = false
        val reader = OnlineReader(blocks, 1f, StandardTestDispatcher(testScheduler), { text ->
            if (text != "first") {
                try { awaitCancellation() } finally { cancelled = true }
            }
            text.encodeToByteArray()
        }) { _, _, tick ->
            tick(9700, 10_000)
            awaitCancellation()
        }
        reader.startAt(0)
        runCurrent()
        assertFalse(cancelled)
        assertTrue(reader.isReady(0))
        reader.stop()
        assertFalse(reader.hasAudio())
        runCurrent()
        assertTrue(cancelled)
        assertFalse(reader.hasAudio())
    }

    @Test fun stopWhilePausedDropsBothPlayedAndPrefetchedClipsBeforeReturning() = runTest {
        val cache = SpeechSessionCache()
        val requests = mutableListOf<String>()
        val reader = OnlineReader(blocks, 1f, StandardTestDispatcher(testScheduler), { text ->
            requests.add(text)
            text.encodeToByteArray()
        }, cache) { _, _, tick ->
            tick(8000, 30_000)
            awaitCancellation()
        }
        reader.startAt(0)
        runCurrent()
        reader.controls.paused.value = true
        assertTrue(reader.isReady(0))
        assertTrue(reader.isReady(1))
        reader.stop()
        assertFalse(reader.hasAudio())
        assertTrue(runCatching { cache.keep(byteArrayOf(1)) }.exceptionOrNull() is IllegalStateException)
        reader.startAt(0, resume = true)
        reader.stop()
        runCurrent()
        assertEquals(listOf("first", "second"), requests)
        assertFalse(reader.hasAudio())
    }

    @Test fun thirtySecondClipHasNextAudioReadyBeforeTheTransition() = runTest {
        val requests = mutableListOf<String>()
        val loading = mutableListOf<Int>()
        val played = mutableListOf<String>()
        val advance = CompletableDeferred<Unit>()
        val reader = OnlineReader(blocks, 1f, StandardTestDispatcher(testScheduler), { text ->
            requests.add(text)
            text.encodeToByteArray()
        }) { audio, _, tick ->
            played.add(audio.decodeToString())
            if (played.size == 1) {
                tick(8000, 30_000)
                tick(8100, 30_000)
                advance.await()
            } else awaitCancellation()
        }
        try {
            reader.seek(0, false, false, { i, waiting, _ -> if (waiting) loading.add(i) }, { it?.let { e -> throw e } })
            runCurrent()
            assertEquals(listOf("first"), played)
            assertEquals(listOf("first", "second"), requests)
            assertTrue(reader.isReady(1))
            advance.complete(Unit)
            runCurrent()
            assertEquals(listOf("first", "second"), played)
            assertEquals(listOf(0), loading)
        } finally {
            reader.stop()
        }
    }

    @Test fun unknownDurationPrefetchIsSharedWithASeekToThatBlock() = runTest {
        val requests = mutableListOf<String>()
        val response = CompletableDeferred<Unit>()
        val reader = OnlineReader(blocks, 1f, StandardTestDispatcher(testScheduler), { text ->
            requests.add(text)
            if (text == "second") response.await()
            text.encodeToByteArray()
        }) { bytes, _, tick ->
            if (bytes.decodeToString() == "first") tick(2500, -1)
            awaitCancellation()
        }
        try {
            reader.startAt(0)
            runCurrent()
            assertEquals(listOf("first", "second"), requests)
            assertFalse(reader.isReady(1))
            reader.startAt(1)
            runCurrent()
            response.complete(Unit)
            runCurrent()
            assertTrue(reader.isReady(1))
            assertEquals(listOf("first", "second"), requests)
        } finally {
            reader.stop()
        }
    }

    @Test fun replayAcrossTheWholeReplyKeepsEveryBlockUntilStop() = runTest {
        val requests = mutableListOf<String>()
        val played = mutableListOf<String>()
        val replayWaits = mutableListOf<Int>()
        val reader = OnlineReader(blocks, 1f, StandardTestDispatcher(testScheduler), { text ->
            requests.add(text)
            text.encodeToByteArray()
        }) { bytes, _, _ -> played.add(bytes.decodeToString()) }
        reader.startAt(0)
        runCurrent()
        assertTrue(blocks.indices.all(reader::isReady))
        reader.seek(0, false, false, { i, waiting, _ -> if (waiting) replayWaits.add(i) }, { it?.let { e -> throw e } })
        runCurrent()
        assertTrue(replayWaits.isEmpty())
        assertEquals(blocks.map { it.text }, requests)
        assertEquals(requests + requests, played)
        reader.stop()
        runCurrent()
        assertFalse(reader.hasAudio())
    }
}
