package ai.antigem.data.audio.speech

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SpeechSessionCacheTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun closeInvalidatesMemoryAndFileClipsAndRejectsLateWrites() = runTest {
        val cache = SpeechSessionCache(folder.root, memoryLimit = 4)
        val memory = cache.keep("one".encodeToByteArray())
        val disk = cache.keep("second".encodeToByteArray())
        cache.close()
        cache.close()
        assertTrue(runCatching { memory.read() }.exceptionOrNull() is IllegalStateException)
        assertTrue(runCatching { disk.read() }.exceptionOrNull() is IllegalStateException)
        assertTrue(runCatching { cache.keep(byteArrayOf(1)) }.exceptionOrNull() is IllegalStateException)
        assertTrue(runCatching { cache.keep(ByteArray(10)) }.exceptionOrNull() is IllegalStateException)
        assertTrue(folder.root.listFiles().orEmpty().isEmpty())
    }

    @Test fun overflowAudioCanBeReplayedWithoutLeavingNamedFiles() = runTest {
        val cache = SpeechSessionCache(folder.root, memoryLimit = 4)
        try {
            val clips = listOf("one", "second", "third").map { cache.keep(it.encodeToByteArray()) }
            assertTrue(folder.root.listFiles().orEmpty().isEmpty())
            assertArrayEquals("third".encodeToByteArray(), clips[2].read())
            assertArrayEquals("one".encodeToByteArray(), clips[0].read())
            assertArrayEquals("second".encodeToByteArray(), clips[1].read())
            assertArrayEquals("third".encodeToByteArray(), clips[2].read())
        } finally {
            cache.close()
        }
    }
}
