package ai.antigem.data.agent.codex

import ai.antigem.data.memory.readChatPage
import ai.antigem.data.agent.opencode.bool
import ai.antigem.data.agent.opencode.long
import ai.antigem.data.agent.opencode.o
import ai.antigem.data.agent.opencode.obj
import ai.antigem.data.agent.opencode.str
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

val CodexJson = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true; isLenient = true }

/** Codex is turned off on the bridge, or the bridge has no Codex support yet. */
class CodexUnavailableException(message: String, val disabled: Boolean = false, val outdated: Boolean = false) : Exception(message)

/** An error Codex answered (a JSON-RPC error), or the bridge could not reach Codex at all ([unavailable]). */
class CodexRpcException(message: String, val code: Int? = null, val unavailable: Boolean = false) : Exception(message)

@Serializable
data class CodexStatus(
    val success: Boolean = false,
    val installed: Boolean = false,
    val running: Boolean = false,
    val starting: Boolean = false,
    val binary: String? = null,
    val version: String? = null,
    val error: String? = null,
    val logs: List<String>? = null,
    val uptime_seconds: Long? = null,
    /** Codex comes from the Termux package repository (`pkg install codex`). */
    val termux_package: Boolean = false
)

/** An install / update of Codex running on the bridge (its log grows while it runs). */
@Serializable
data class CodexCliJob(
    val kind: String = "",
    val running: Boolean = false,
    val exit_code: Int? = null,
    val log: String = ""
)

@Serializable
private data class CliJobResponse(val success: Boolean = false, val error: String? = null, val job: CodexCliJob? = null)

@Serializable
private data class SimpleResponse(val success: Boolean = false, val error: String? = null)

/** A turn's model and token use as Codex recorded them (history has neither). */
data class CodexTurnMeta(
    val model: String?,
    val effort: String?,
    val usage: ai.antigem.domain.model.TokenUsage?,
    val durationMs: Long?
)

/** One frame of the bridge's Codex event stream (see the bridge's pkg/codex). */
sealed class CodexSocketEvent {
    data object Opened : CodexSocketEvent()
    /** `bridge_state` (attached / spawned / exited) or `bridge_line` (one Codex notification or request). */
    data class Frame(val frame: JsonObject) : CodexSocketEvent()
    data class Closed(val error: String?, val disabled: Boolean = false, val outdated: Boolean = false) : CodexSocketEvent()
}

/** Platform-owned HTTP/WebSocket clients and base URL for one bridge generation. */
interface CodexBridgeTransport {
    val httpClient: OkHttpClient
    val wsClient: OkHttpClient
    fun baseHttpUrl(): String
    fun openWebSocket(request: Request, listener: WebSocketListener): WebSocket = wsClient.newWebSocket(request, listener)
    val perfEnabled: Boolean get() = false
    fun perfNet(what: String, size: Long, fetchMs: Long, decodeMs: Long) {}
}

/**
 * Talks to the bridge's `/api/codex/` endpoints. The bridge runs one `codex app-server` (OpenAI's JSON-RPC protocol,
 * the one the VSCode extension speaks) for every Codex chat: [rpc] calls one of its methods, [events] follows every
 * notification and request it sends, and [reply] answers a request (approval, question).
 */
class CodexBridgeClient(
    private val transport: CodexBridgeTransport,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val jsonType = "application/json".toMediaType()

    private fun url(path: String) = transport.baseHttpUrl().trimEnd('/') + "/api/codex" + path

    /** A cold app-server start can take a while on a phone (the bridge waits up to 45 s). */
    private val client by lazy { transport.httpClient.newBuilder().readTimeout(150, TimeUnit.SECONDS).build() }

    private suspend fun execute(request: Request): String = withContext(ioDispatcher) {
        client.newCall(request).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) checkHttpError(resp.code, text)
            text
        }
    }

    private fun checkHttpError(code: Int, text: String) {
        val isJson = text.trimStart().let { it.startsWith("{") || it.startsWith("[") }
        if (code == 401 || code == 403) error("Unauthorized (HTTP $code)")
        if (code == 404 && !isJson) throw CodexUnavailableException("This server has no Codex support yet. Update and restart the server.", outdated = true)
        if (code == 503 && text.contains("\"disabled\":true")) {
            throw CodexUnavailableException("The server was started with Codex turned off. Restart it to use Codex.", disabled = true)
        }
        if (!isJson) error(text.trim().take(200).ifBlank { "HTTP $code" })
    }

    private fun post(path: String, body: JsonElement) =
        Request.Builder().url(url(path)).post(CodexJson.encodeToString(JsonElement.serializer(), body).toRequestBody(jsonType)).build()

    // ---- Codex protocol (relayed)

    /** Calls one app-server method; its result (JsonNull when it has none). */
    suspend fun rpc(method: String, params: JsonElement? = null, timeoutMs: Long? = null): Result<JsonElement> =
        rpcSized(method, params, timeoutMs).map { it.first }

    /** [rpc] with a response size. For bounded history pages the size is in decompressed bytes. */
    suspend fun rpcSized(method: String, params: JsonElement? = null, timeoutMs: Long? = null, preview: Boolean = false, bounded: Boolean = false): Result<Pair<JsonElement, Int>> = runCatching {
        val body = buildJsonObject {
            put("method", method)
            put("params", params ?: JsonObject(emptyMap()))
            timeoutMs?.let { put("timeout_ms", it) }
        }
        val perfStart = if (transport.perfEnabled) System.nanoTime() else 0L
        // preview: big tool outputs of a history page come cut (read whole when a card is opened)
        val request = post(if (preview) "/rpc?preview=1" else "/rpc", body)
        var perfFetched = 0L
        var size = 0
        val o = if (bounded) withContext(ioDispatcher) {
            client.newCall(request).execute().use { response ->
                if (transport.perfEnabled) perfFetched = System.nanoTime()
                if (!response.isSuccessful) checkHttpError(response.code, response.peekBody(4096).string())
                checkNotNull(response.body).readChatPage<JsonObject>(CodexJson) { size = it.toInt() }
            }
        } else {
            val text = execute(request)
            if (transport.perfEnabled) perfFetched = System.nanoTime()
            size = text.length
            CodexJson.parseToJsonElement(text).obj() ?: error("bad answer from the server")
        }
        if (transport.perfEnabled) transport.perfNet("codex $method", size.toLong(), (perfFetched - perfStart) / 1_000_000, (System.nanoTime() - perfFetched) / 1_000_000)
        if (o.bool("success") != true) {
            throw CodexRpcException(
                o.str("error")?.take(400) ?: "Codex did not answer",
                code = o.long("code")?.toInt(),
                unavailable = o.bool("codex_unavailable") == true
            )
        }
        (o["result"] ?: JsonNull) to size
    }

    /** Answers a waiting request (approval, question) with [result]. */
    suspend fun reply(key: String, result: JsonElement): Result<Unit> = runCatching {
        val o = CodexJson.parseToJsonElement(execute(post("/requests/$key/reply", buildJsonObject { put("result", result) }))).obj()
        if (o.bool("success") != true) error(o.str("error") ?: "Codex did not take the answer")
    }

    /**
     * Codex's live events (every chat) from bridge sequence number [since] on (-1: only new ones). The flow ends when
     * the socket closes; the caller reconnects with the last sequence number it saw.
     */
    fun events(since: Long): Flow<CodexSocketEvent> = callbackFlow {
        val wsUrl = url("/ws?since=$since").replaceFirst("http", "ws")
        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                trySend(CodexSocketEvent.Opened)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching { CodexJson.parseToJsonElement(text).obj() }.getOrNull()?.let { trySendBlocking(CodexSocketEvent.Frame(it)) }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                // Reply to the peer's close so onClosed can finish the flow and trigger reconnect.
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                trySendBlocking(CodexSocketEvent.Closed(null))
                close()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val body = runCatching { response?.peekBody(4096)?.string() }.getOrNull().orEmpty()
                trySend(
                    CodexSocketEvent.Closed(
                        t.message ?: "connection failed",
                        disabled = response?.code == 503 && body.contains("\"disabled\":true"),
                        outdated = response?.code == 404
                    )
                )
                close()
            }
        }
        val ws = transport.openWebSocket(Request.Builder().url(wsUrl).build(), listener)
        awaitClose { ws.close(1000, null) }
        // Bound decoded frames during replay or a slow page read. Backpressure the
        // socket reader instead of dropping deltas or accumulating tool output.
    }.buffer(8)

    /** Opens a live two-way Codex voice WebSocket (`/api/codex/voice/ws?threadId=...`) through the bridge. */
    fun openVoiceWebSocket(threadId: String, listener: WebSocketListener): WebSocket {
        val q = java.net.URLEncoder.encode(threadId, "UTF-8")
        val wsUrl = url("/voice/ws?threadId=$q").replaceFirst("http", "ws")
        return transport.openWebSocket(Request.Builder().url(wsUrl).build(), listener)
    }

    /** Each turn's model, effort, token use and duration (read by the bridge from the thread's record on disk). */
    suspend fun turnsMeta(threadId: String): Result<Map<String, CodexTurnMeta>> = runCatching {
        val o = CodexJson.parseToJsonElement(execute(Request.Builder().url(url("/turns-meta?thread=" + java.net.URLEncoder.encode(threadId, "UTF-8"))).get().build())).obj()
        if (o.bool("success") != true) error(o.str("error") ?: "no turn data")
        parseTurnsMeta(o)
    }

    companion object {
        /** The bridge's turns-meta answer → turn id → model, effort, usage and duration. */
        fun parseTurnsMeta(o: JsonObject?): Map<String, CodexTurnMeta> =
            o.o("turns")?.mapValues { (_, v) ->
                val t = v.obj()
                val u = t.o("usage")
                val model = t.str("model")?.ifBlank { null }
                CodexTurnMeta(
                    model = model,
                    effort = t.str("effort")?.ifBlank { null },
                    usage = u?.let {
                        val input = it.long("input_tokens") ?: 0
                        val cached = it.long("cached_input_tokens") ?: 0
                        ai.antigem.domain.model.TokenUsage(
                            promptTokens = (input - cached).coerceAtLeast(0).toInt(),
                            outputTokens = (it.long("output_tokens") ?: 0).toInt(),
                            cachedTokens = cached.toInt(),
                            cacheCreationTokens = (it.long("cache_write_input_tokens") ?: 0).toInt(),
                            totalTokens = (it.long("total_tokens") ?: 0).toInt(),
                            durationMs = t.long("duration_ms") ?: 0L,
                            model = model
                        )
                    },
                    durationMs = t.long("duration_ms")
                )
            }.orEmpty()
    }

    // ---- bridge endpoints

    suspend fun status(): Result<CodexStatus> = runCatching {
        CodexJson.decodeFromString<CodexStatus>(execute(Request.Builder().url(url("/status")).get().build()))
    }

    suspend fun restart(): Result<Unit> = runCatching {
        val r = CodexJson.decodeFromString<SimpleResponse>(execute(post("/restart", JsonObject(emptyMap()))))
        if (!r.success) error(r.error ?: "Codex did not restart")
    }

    /** Inspects what uninstalling Codex will remove (binary/package size/paths and optional ~/.codex data). */
    suspend fun uninstallInfo(): Result<ai.antigem.ui.agents.AgentUninstallInfo> = runCatching {
        val text = execute(Request.Builder().url(url("/cli/uninstall-info")).get().build())
        val info = CodexJson.decodeFromString<ai.antigem.ui.agents.AgentUninstallInfo>(text)
        if (info.success && !info.installed && info.reason.isBlank() && info.method.isBlank()) {
            error("The bridge is older than the app (no Codex uninstall). Update the bridge.")
        }
        info
    }

    /** Starts installing ("install"), updating ("update"), or uninstalling ("uninstall") Codex on the server. */
    suspend fun startCliJob(action: String, deleteData: Boolean = false): Result<CodexCliJob> = runCatching {
        val body = if (action == "uninstall") {
            kotlinx.serialization.json.buildJsonObject { put("delete_data", kotlinx.serialization.json.JsonPrimitive(deleteData)) }
        } else JsonObject(emptyMap())
        val r = CodexJson.decodeFromString<CliJobResponse>(execute(post("/cli/$action", body)))
        if (!r.success) error(r.error ?: "Could not start the $action")
        r.job ?: CodexCliJob(kind = action, running = true)
    }

    suspend fun cliJob(): Result<CodexCliJob?> = runCatching {
        CodexJson.decodeFromString<CliJobResponse>(execute(Request.Builder().url(url("/cli/job")).get().build())).job
    }

    // ---- custom providers (the bridge's pkg/codex/providers.go)

    /** The custom providers; [detect] also reads config.toml's own providers (starts Codex if it is not running). */
    suspend fun providers(detect: Boolean = false): Result<CodexProvidersResponse> = runCatching {
        CodexJson.decodeFromString<CodexProvidersResponse>(execute(Request.Builder().url(url("/providers" + if (detect) "?detect=1" else "")).get().build()))
    }

    /** Saves the default stream idle timeout (seconds; 0 = Codex's default) for custom providers without their own. */
    suspend fun saveDefaultIdleTimeout(seconds: Int): Result<Int> = runCatching {
        val body = kotlinx.serialization.json.buildJsonObject {
            put("default_idle_timeout_sec", kotlinx.serialization.json.JsonPrimitive(seconds.coerceAtLeast(0)))
        }.toString().toRequestBody(jsonType)
        val o = CodexJson.parseToJsonElement(execute(Request.Builder().url(url("/providers/_defaults")).put(body).build())).obj()
        if (o.bool("success") != true) error(o.str("error") ?: "Could not save the timeout")
        o.long("default_idle_timeout_sec")?.toInt() ?: seconds.coerceAtLeast(0)
    }

    /** Adds (blank id) or updates [provider]; a blank key keeps the saved one. */
    suspend fun saveProvider(provider: CodexProvider): Result<CodexProviderResponse> = runCatching {
        val body = CodexJson.encodeToString(CodexProvider.serializer(), provider).toRequestBody(jsonType)
        val req = if (provider.id.isBlank()) Request.Builder().url(url("/providers")).post(body).build()
        else Request.Builder().url(url("/providers/${provider.id}")).put(body).build()
        CodexJson.decodeFromString<CodexProviderResponse>(execute(req))
    }

    suspend fun deleteProvider(id: String): Result<Unit> = runCatching {
        val r = CodexJson.decodeFromString<SimpleResponse>(execute(Request.Builder().url(url("/providers/$id")).delete().build()))
        if (!r.success) error(r.error ?: "Could not remove the provider")
    }

    /** One short request to [model] with the form's values (saved or not). */
    suspend fun testProvider(provider: CodexProvider, model: String): Result<CodexProviderTestResult> = runCatching {
        val body = JsonObject(CodexJson.encodeToJsonElement(CodexProvider.serializer(), provider).obj().orEmpty() + ("model" to JsonPrimitive(model)))
        val r = CodexJson.decodeFromString<CodexProviderTestResponse>(execute(post("/providers/_test", body)))
        r.result ?: error(r.error ?: "No answer")
    }

    /** The endpoint's model list and what each model can do, with the form's values (saved or not). */
    suspend fun fetchProviderModels(provider: CodexProvider): Result<CodexFetchModelsResponse> = runCatching {
        CodexJson.decodeFromString<CodexFetchModelsResponse>(execute(post("/providers/_fetch", CodexJson.encodeToJsonElement(CodexProvider.serializer(), provider))))
    }

    /** Copies config.toml's provider [id] in; [chatgptDefault] also makes the ChatGPT login Codex's default again. */
    suspend fun importConfigProvider(id: String, chatgptDefault: Boolean): Result<CodexProviderResponse> = runCatching {
        CodexJson.decodeFromString<CodexProviderResponse>(execute(post("/providers/import-config", buildJsonObject {
            put("id", id); put("chatgpt_default", chatgptDefault)
        })))
    }

    /** Moves chat [threadId] to the provider of [model] (a copy of the chat on it; the old one is archived). */
    suspend fun switchThread(threadId: String, model: String): Result<CodexSwitchResponse> = runCatching {
        val r = CodexJson.decodeFromString<CodexSwitchResponse>(execute(post("/providers/switch", buildJsonObject {
            put("threadId", threadId); put("model", model)
        })))
        if (!r.success) error(r.error ?: "Could not move the chat")
        r
    }

    /** Saves a file on the server (the bridge's `/api/upload`: `<project>/.gemini/attachments`); its path there. */
    suspend fun upload(fileName: String, base64: String, projectPath: String): Result<String> = runCatching {
        val body = buildJsonObject {
            put("filename", JsonPrimitive(fileName))
            put("base64Data", JsonPrimitive(base64))
            if (projectPath.isNotBlank()) put("projectPath", JsonPrimitive(projectPath))
        }
        val req = Request.Builder().url(transport.baseHttpUrl().trimEnd('/') + "/api/upload")
            .post(CodexJson.encodeToString(JsonElement.serializer(), body).toRequestBody(jsonType)).build()
        CodexJson.parseToJsonElement(execute(req)).obj().str("path") ?: error("the server did not save the file")
    }
}
