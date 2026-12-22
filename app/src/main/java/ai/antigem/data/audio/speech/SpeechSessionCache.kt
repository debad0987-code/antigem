package ai.antigem.data.audio.speech

import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The session keeps a handle to every synthesized clip, including blocks behind the playhead. */
internal fun interface SpeechClip {
    suspend fun read(): ByteArray
}

/**
 * Short reads stay entirely in RAM. For longer reads, keep additional audio in one
 * app-private file unlinked before writing any bytes. Closing it (also on process death)
 * discards the audio. Only the offsets and lengths of these clips live in the map.
 */
internal class SpeechSessionCache(
    private val directory: File? = null,
    private val memoryLimit: Int = 8 * 1024 * 1024
) : Closeable {
    // Clip handles only capture a slot or an offset. Closing the cache releases
    // the bytes even if a cancelled request still holds one of those handles.
    private val memory = ArrayList<ByteArray>()
    private var memoryUsed = 0
    private var closed = false
    private val ioLock = Any()
    private var file: RandomAccessFile? = null

    suspend fun keep(bytes: ByteArray): SpeechClip {
        synchronized(this) {
            check(!closed)
            if (directory == null || bytes.size <= memoryLimit - memoryUsed) {
                val slot = memory.size
                memory.add(bytes)
                memoryUsed += bytes.size
                return SpeechClip { readSlot(slot) }
            }
        }
        return withContext(Dispatchers.IO) { append(bytes) }
    }

    @Synchronized private fun readSlot(slot: Int): ByteArray {
        check(!closed)
        return memory[slot]
    }

    @Synchronized private fun outputFile(): RandomAccessFile {
        check(!closed)
        return file ?: run {
            val path = File.createTempFile("read-aloud-", ".tmp", directory)
            val handle = RandomAccessFile(path, "rw")
            if (!path.delete()) {
                handle.close()
                throw IOException("Cannot unlink speech cache")
            }
            file = handle
            handle
        }
    }

    // Serialize seeks without making Stop wait for the entire read or write.
    private fun append(bytes: ByteArray): SpeechClip = synchronized(ioLock) {
        val output = outputFile()
        val offset = output.length()
        val length = bytes.size
        output.seek(offset)
        output.write(bytes)
        SpeechClip { withContext(Dispatchers.IO) { readAt(offset, length) } }
    }

    private fun readAt(offset: Long, length: Int): ByteArray = synchronized(ioLock) {
        val input = synchronized(this) { checkNotNull(file) }
        input.seek(offset)
        ByteArray(length).also { input.readFully(it) }
    }

    @Synchronized override fun close() {
        closed = true
        memory.clear()
        memoryUsed = 0
        val handle = file
        file = null
        handle?.close()
    }
}
