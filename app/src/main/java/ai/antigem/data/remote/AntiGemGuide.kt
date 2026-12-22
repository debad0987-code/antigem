package ai.antigem.data.remote

import ai.antigem.data.daemon.FileReadOutcome
import ai.antigem.data.daemon.IdeApiClient
import ai.antigem.data.daemon.computeSha256
import ai.antigem.data.preferences.AuthPreferences
import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** An explicit help request. Nothing is sent to the bridge until the user invokes it. */
internal object AntiGemGuide {
    const val COMMAND = "antigem"
    private const val ROOT = "skills/antigem"
    private val command = Regex("""^\s*/antigem(?=\s|$)""", RegexOption.IGNORE_CASE)

    fun question(text: String): String? {
        val match = command.find(text) ?: return null
        // Preserve any custom command the user had already created with this name.
        if (CustomSlashCommands.find(COMMAND) != null) return null
        return text.substring(match.range.last + 1).trim()
    }

    // One APK per process. Keep only public documentation and successfully verified paths.
    internal class ProcessCache {
        private var documents: Map<String, String>? = null
        private val paths = mutableMapOf<String, String>()
        private val syncLock = Mutex()

        @Synchronized
        fun files(load: () -> Map<String, String>): Map<String, String> =
            documents ?: load().also { documents = it }

        suspend fun path(host: String, sync: suspend () -> String?): String? = syncLock.withLock {
            paths[host] ?: sync()?.also {
                currentCoroutineContext().ensureActive()
                paths[host] = it
            }
        }
    }

    private val cache = ProcessCache()

    private fun files(context: Context): Map<String, String> = cache.files {
        listOf("references/app.md", "references/settings.md", "SKILL.md").associateWith { name ->
            context.assets.open("$ROOT/$name").bufferedReader().use { it.readText() }
        }
    }

    // Different SSH tunnels can expose the same loopback URL. Never cache credentials or sessions.
    private fun activeHost(): String? {
        val url = IdeApiClient.baseUrl
        AuthPreferences.pcOverride?.let { return "pc:${it.pcId}:${it.user}:$url" }
        if (!AuthPreferences.currentRemoteMode) return "phone:$url"
        if (!AuthPreferences.currentRemoteTunnel) return "server:$url"
        val ssh = RemoteServerManager.controlSession() ?: return null
        return "ssh:${ssh.userName}@${ssh.host}:${ssh.port}:$url"
    }

    // The bridge expands ~ in the agent's environment, including a server, PC or chroot.
    // Content-specific directories let two app versions share a host without replacing each other.
    internal suspend fun publish(
        files: Map<String, String>,
        read: suspend (String, Long) -> String?,
        save: suspend (String, String) -> Boolean
    ): String? {
        val revision = computeSha256(files.values.joinToString("\u0000")).take(20)
        val dir = "~/.antigem/guides/$revision/antigem"
        for ((name, body) in files) {
            val path = "$dir/$name"
            val size = body.toByteArray().size.toLong()
            val existing = read(path, size)
            if (existing == body) continue
            if (existing != null || !save(path, body) || read(path, size) != body) return null
        }
        return "$dir/SKILL.md"
    }

    suspend fun prepare(context: Context, question: String, cloud: Boolean): String = withContext(Dispatchers.IO) {
        val docs = try {
            files(context)
        } catch (_: java.io.IOException) {
            return@withContext UNAVAILABLE
        }
        val host = if (cloud) null else activeHost()
        val path = if (host == null) null else try {
            withTimeoutOrNull(8_000) {
                cache.path(host) {
                    publish(docs, read = { file, limit ->
                        check(host == activeHost())
                        when (val read = IdeApiClient.readFileLimited(file, limit)) {
                            is FileReadOutcome.Ok -> read.result.content
                            is FileReadOutcome.TooLarge -> error("Unexpected guide file size")
                            is FileReadOutcome.Failed -> null
                        }
                    }, save = { file, body ->
                        // If another window created the file, accept only the same guide.
                        host == activeHost() && IdeApiClient.saveFile(file, body, expectedHash = computeSha256(body))
                    })?.takeIf { host == activeHost() }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (path != null && host == activeHost()) {
            "Use the AntiGem app guide for this request. Read `$path` first (expand ~ to your home directory). " +
                "Search its references for relevant labels and steps. If the file is inaccessible, use the excerpts below.\n" +
                excerpts(docs, question, 950)
        } else excerpts(docs, question, 4600)
    }

    /** Called from local inference on its IO dispatcher. Never contact a bridge or store the excerpts in history. */
    fun local(context: Context, question: String, budget: Int): String = try {
        excerpts(files(context), question, budget)
    } catch (_: java.io.IOException) {
        UNAVAILABLE
    }

    private const val UNAVAILABLE = "The AntiGem guide is unavailable. Explain what you know and flag any uncertain steps."
    private val words = Regex("""[\p{L}\p{N}]+""")
    private val common = setOf("the", "for", "can", "how", "what", "where", "antigem", "settings", "change",
        "with", "from", "this", "and", "any", "app", "do", "to", "in", "is", "my", "an", "on", "of", "it", "me")

    /** Keep the page path attached to every matching control, even on models with no file tools. */
    internal fun excerpts(docs: Map<String, String>, question: String, budget: Int): String {
        val terms = words.findAll(question.lowercase()).map { it.value }
            .filter { it.length > 1 && it !in common }.distinct().take(16).toList()
        val hits = mutableListOf<Pair<Int, String>>()
        for ((name, body) in docs) {
            if (name == "SKILL.md") continue
            var heading = ""
            for (line in body.lineSequence()) {
                if (line.startsWith("## ")) {
                    heading = line.removePrefix("## ")
                    continue
                }
                if (heading.isBlank() || line.isBlank()) continue
                val path = heading.lowercase()
                val content = line.lowercase()
                val score = terms.fold(0) { total, term ->
                    total + (if (term in path) 6 else 0) + (if (term in content) 5 else 0)
                }
                if (score > 0) hits.add(score to "$heading — ${line.removePrefix("- ")}")
            }
        }
        return buildString {
            appendLine("Answer about AntiGem in the user's language. These excerpts describe available features. Current values are unknown. If unsure, suggest Settings search.")
            if (question.isBlank()) appendLine("Offer a short tour and ask what the user wants to do.")
            val selected = hits.sortedByDescending { it.first }.map { it.second }.ifEmpty {
                docs.getValue("references/app.md").lineSequence().filter { it.startsWith("## ") }
                    .map { it.removePrefix("## ") }.toList()
            }
            for (hit in selected) {
                if (length + hit.length + 3 > budget) continue
                appendLine("- $hit")
            }
        }.trimEnd()
    }
}
