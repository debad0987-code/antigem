package ai.antigem.data.local

import ai.antigem.domain.model.AgentKind
import ai.antigem.i18n.L
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The agents' chats backup (scripts backup_chats / restore_chats): each agent's own folders and files in the home
 * folder, packed with their paths. Keep [Agent.paths] in sync with agent_paths in both scripts.
 */
object ChatBackups {
    enum class Agent(val id: String, val kind: AgentKind, val paths: List<String>) {
        AGY("agy", AgentKind.AGY, listOf(".gemini")),
        CLAUDE("claude", AgentKind.CLAUDE, listOf(".claude", ".claude.json", ".antigem/claude-rewinds", ".antigem/claude-attachments")),
        CODEX("codex", AgentKind.CODEX, listOf(".codex")),
        OPENCODE("opencode", AgentKind.OPENCODE, listOf(".local/share/opencode", ".config/opencode", ".antigem_bridge/opencode")),
        DSH("dsh", AgentKind.DSH, listOf(".dsh", ".local/share/dsh/config.json", ".local/share/dsh/meta.json")),
        KIRO("kiro", AgentKind.KIRO, listOf(".kiro"));

        /** The agent's main folder: without it, there is nothing of the agent to back up. */
        val mainPath: String get() = paths.first()

        val label: String
            get() = when (this) {
                AGY -> L.common.antigravity
                CLAUDE -> L.common.claudeCode
                CODEX -> L.common.codex
                OPENCODE -> "OpenCode"
                DSH -> L.common.deepseekHarness
                KIRO -> L.common.kiro
            }
    }

    /** The agent has data in [home] (its main folder exists). */
    fun hasData(home: File, agent: Agent): Boolean = File(home, agent.mainPath).exists()

    /** The script argument for [agents]: "agy,claude". */
    fun argument(agents: Collection<Agent>): String = Agent.entries.filter { it in agents }.joinToString(",") { it.id }

    /**
     * The agents in a chats backup, read from its file names (names are readable without the password). Older AGY
     * backups (only .gemini, or the inside of .gemini) count as AGY. Null: the file is not a zip.
     */
    fun agentsIn(zip: File): Set<Agent>? {
        val names = zipEntryNames(zip)?.map { it.removePrefix("./") } ?: return null
        val found = Agent.entries.filter { a -> names.any { it == a.mainPath || it.startsWith(a.mainPath + "/") } }.toMutableSet()
        if (Agent.AGY !in found) {
            val agyMarks = setOf("antigravity-cli", "conversations", "conversation_summaries.db")
            val legacy = names.any { n ->
                Agent.entries.none { n.startsWith(it.mainPath + "/") } && n.split('/').take(2).any { it in agyMarks }
            }
            if (legacy) found += Agent.AGY
        }
        return found
    }

    /**
     * The file names in a zip's central directory, ZIP64 included. java.util.zip.ZipFile refuses a zip with encrypted
     * entries ("invalid CEN header") and commons-compress' ZipFile crashes on Android 7, so the directory is read here.
     * Null: not a zip (or a damaged one).
     */
    internal fun zipEntryNames(file: File): List<String>? = try {
        RandomAccessFile(file, "r").use { raf ->
            val len = raf.length()
            // End of central directory record: 22 bytes plus a comment of up to 65535 bytes, at the end of the file
            val tailLen = minOf(len, 22L + 65535L).toInt()
            if (tailLen < 22) return@use null
            val tail = ByteArray(tailLen)
            raf.seek(len - tailLen)
            raf.readFully(tail)
            val t = ByteBuffer.wrap(tail).order(ByteOrder.LITTLE_ENDIAN)
            val eocd = (tailLen - 22 downTo 0).firstOrNull { t.getInt(it) == 0x06054b50 } ?: return@use null
            var count = (t.getShort(eocd + 10).toInt() and 0xFFFF).toLong()
            var cdSize = t.getInt(eocd + 12).toLong() and 0xFFFFFFFFL
            var cdOffset = t.getInt(eocd + 16).toLong() and 0xFFFFFFFFL
            if (count == 0xFFFFL || cdSize == 0xFFFFFFFFL || cdOffset == 0xFFFFFFFFL) {
                // ZIP64 (over 65535 files or 4 GB): a 20-byte locator right before the record points at the ZIP64 one
                val locatorAt = len - tailLen + eocd - 20
                if (locatorAt < 0) return@use null
                val loc = ByteArray(20)
                raf.seek(locatorAt)
                raf.readFully(loc)
                val l = ByteBuffer.wrap(loc).order(ByteOrder.LITTLE_ENDIAN)
                if (l.getInt(0) != 0x07064b50) return@use null
                val z64At = l.getLong(8)
                if (z64At < 0 || z64At + 56 > len) return@use null
                val z64 = ByteArray(56)
                raf.seek(z64At)
                raf.readFully(z64)
                val z = ByteBuffer.wrap(z64).order(ByteOrder.LITTLE_ENDIAN)
                if (z.getInt(0) != 0x06064b50) return@use null
                count = z.getLong(32)
                cdSize = z.getLong(40)
                cdOffset = z.getLong(48)
            }
            if (cdOffset < 0 || cdSize < 0 || cdOffset + cdSize > len || cdSize > (512L shl 20)) return@use null
            val cd = ByteArray(cdSize.toInt())
            raf.seek(cdOffset)
            raf.readFully(cd)
            val c = ByteBuffer.wrap(cd).order(ByteOrder.LITTLE_ENDIAN)
            val names = ArrayList<String>(count.coerceIn(0, 1_000_000).toInt())
            var p = 0
            // Central directory file headers: 46 fixed bytes, then the name, extra field and comment
            while (p + 46 <= cd.size && c.getInt(p) == 0x02014b50) {
                val nameLen = c.getShort(p + 28).toInt() and 0xFFFF
                val extraLen = c.getShort(p + 30).toInt() and 0xFFFF
                val commentLen = c.getShort(p + 32).toInt() and 0xFFFF
                if (p + 46 + nameLen > cd.size) break
                names += String(cd, p + 46, nameLen, Charsets.UTF_8)
                p += 46 + nameLen + extraLen + commentLen
            }
            names
        }
    } catch (_: Exception) {
        null
    }
}
