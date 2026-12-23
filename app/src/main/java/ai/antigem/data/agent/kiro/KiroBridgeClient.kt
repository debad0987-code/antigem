package ai.antigem.data.agent.kiro

import ai.antigem.data.agent.opencode.obj
import ai.antigem.data.agent.opencode.str
import ai.antigem.data.preferences.AuthPreferences
import ai.antigem.data.remote.AgyBridgeService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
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
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import ai.antigem.i18n.L

/** (A Go nil slice or map comes as null: [coerceInputValues] reads it as the field's default.) */
val KiroJson = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true; isLenient = true; coerceInputValues = true }

/** Kiro is turned off on the bridge (`--no-kiro`), or the bridge has no Kiro support yet. */
class KiroUnavailableException(message: String, val disabled: Boolean = false, val outdated: Boolean = false) : Exception(message)

/** An error Kiro answered (a JSON-RPC error), or the bridge could not reach kiro-cli at all ([unavailable]). */
class KiroRpcException(message: String, val code: Int? = null, val unavailable: Boolean = false) : Exception(message)

/** `GET /api/kiro/status`: install, version, login, the running acp process. */
@Serializable
data class KiroStatus(
    val success: Boolean = false,
    val installed: Boolean = false,
    val binary: String = "",
    val version: String = "",
    val install_root: String = "",
    val sessions_dir: String = "",
    val logged_in: Boolean = false,
    val account: String = "",
    val auth_checked: Boolean = false,
    val auth_at: String = "",
    val starting: Boolean = false,
    val running: Boolean = false,
    val start_error: String = "",
    val uptime_seconds: Long = 0L,
    val server: JsonObject? = null,
    val pending_requests: Int = 0,
    val running_sessions: Int = 0,
    val logs: List<String> = emptyList(),
    val error: String? = null
)

/** `GET /api/kiro/auth`: the cached `kiro-cli whoami` answer. */
@Serializable
data class KiroAuth(
    val success: Boolean = false,
    val logged_in: Boolean = false,
    val account: String = "",
    val auth_checked: Boolean = false,
    val auth_at: String = "",
    val error: String? = null
)

/** A running or finished `kiro-cli login --use-device-flow` job (the code and URL appear while it runs). */
@Serializable
data class KiroLoginJob(
    val running: Boolean = false,
    val provider: String = "",
    val code: String = "",
    val url: String = "",
    val error: String = "",
    val log: String = "",
    val exit_code: Int? = null,
    val started: String = ""
)

/** A running or finished Kiro CLI install / update job on the bridge. */
@Serializable
data class KiroCliJob(
    val kind: String = "",
    val running: Boolean = false,
    val exit_code: Int? = null,
    val log: String = "",
    val started: String = ""
)

/** One Kiro chat on disk (`~/.kiro/sessions/cli/<id>.json`). */
@Serializable
data class KiroSession(
    val id: String = "",
    val title: String = "",
    val cwd: String = "",
    val created_at: String = "",
    val updated_at: String = "",
    val created_ms: Long = 0L,
    val updated_ms: Long = 0L,
    val model: String = "",
    val mode: String = "",
    val running: Boolean = false
)

/** One MCP server from `~/.kiro/settings/mcp.json`. */
@Serializable
data class KiroMcpServer(
    val name: String = "",
    val type: String = "stdio",
    val command: String = "",
    val args: List<String> = emptyList(),
    val env: Map<String, String> = emptyMap(),
    val url: String = "",
    val headers: Map<String, String> = emptyMap(),
    val disabled: Boolean = false
)

@Serializable
private data class KiroMcpListResponse(
    val success: Boolean = false,
    val error: String? = null,
    val path: String = "",
    val servers: List<KiroMcpServer> = emptyList()
)

/** One installed Kiro Power (a plugin folder under `~/.kiro/powers/`). */
@Serializable
data class KiroPower(
    val name: String = "",
    val title: String = "",
    val description: String = "",
    val path: String = ""
)

@Serializable
private data class KiroPowersListResponse(
    val success: Boolean = false,
    val error: String? = null,
    val powers: List<KiroPower> = emptyList()
)

/** `~/.kiro/settings/permissions.yaml` (the user's permission rules). */
@Serializable
data class KiroPermissions(
    val success: Boolean = false,
    val error: String? = null,
    val path: String = "",
    val content: String = "",
    val exists: Boolean = false
)

/** A server→client request waiting for an answer (an approval: `session/request_permission`). */
@Serializable
data class KiroPending(
    val key: String = "",
    val method: String = "",
    val params: JsonElement = JsonObject(emptyMap()),
    val session_id: String = "",
    val seq: Long = 0L,
    val received: String = ""
) {
    val paramsObj: JsonObject get() = params.obj() ?: JsonObject(emptyMap())
    val sessionId: String get() = session_id.ifBlank { paramsObj.str("sessionId").orEmpty() }
    val toolCall: JsonObject? get() = paramsObj.o2("toolCall")
    val callId: String? get() = toolCall?.str("toolCallId")
    val toolName: String get() = toolCall?.str("title").orEmpty()
    val reason: String? get() = paramsObj.str("reason")
}

private fun JsonObject.o2(key: String): JsonObject? = this[key] as? JsonObject

@Serializable
private data class SimpleResponse(val success: Boolean = false, val error: String? = null, val message: String? = null)

@Serializable
private data class LoginResponse(val success: Boolean = false, val error: String? = null, val job: KiroLoginJob? = null)

@Serializable
private data class CliJobResponse(val success: Boolean = false, val error: String? = null, val job: KiroCliJob? = null)

@Serializable
private data class SessionsResponse(val success: Boolean = false, val error: String? = null, val sessions: List<KiroSession> = emptyList())

@Serializable
private data class RequestsResponse(val success: Boolean = false, val requests: List<KiroPending> = emptyList())

/** One frame of the bridge's Kiro event stream (see the bridge's pkg/kiro/handlers.go). */
sealed class KiroSocketEvent {
    data object Opened : KiroSocketEvent()
    /** `bridge_state` or `bridge_line` (one ACP notification or server→client request). */
    data class Frame(val frame: JsonObject) : KiroSocketEvent()
    data class Closed(val error: String?, val disabled: Boolean = false, val outdated: Boolean = false) : KiroSocketEvent()
}

/**
 * Talks to the bridge's `/api/kiro/` endpoints. The bridge runs one `kiro-cli acp` (Agent Client Protocol) for every
 * Kiro chat: [rpc] calls one ACP method (`session/new`, `session/load`, `session/prompt`…), [events] follows every
 * notification and request it sends, [reply] answers an approval. Chats are read from disk by the bridge ([sessions]).
 */
class KiroBridgeClient(private val bridge: AgyBridgeService = AgyBridgeService.instance) {
    private val jsonType = "application/json".toMediaType()

    private fun base() = AuthPreferences.currentBridgeHttpUrl.trimEnd('/')
    private fun url(path: String) = base() + "/api/kiro" + path

    /** A cold kiro-cli start can take a while on a phone. */
    private val client by lazy { bridge.client.newBuilder().readTimeout(300, TimeUnit.SECONDS).build() }

    /** `session/prompt` waits for the whole turn (up to 60 minutes on the bridge). */
    private val rpcClient by lazy { bridge.client.newBuilder().readTimeout(65, TimeUnit.MINUTES).build() }

    private suspend fun execute(request: Request, http: OkHttpClient = client): String = withContext(Dispatchers.IO) {
        http.newCall(request).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) checkHttpError(resp.code, text)
            text
        }
    }

    private fun checkHttpError(code: Int, text: String) {
        val isJson = text.trimStart().let { it.startsWith("{") || it.startsWith("[") }
        if (code == 404 && !isJson) throw KiroUnavailableException("This server has no Kiro support yet. Update and restart the server.", outdated = true)
        if (code == 503 && text.contains("\"disabled\":true")) {
            throw KiroUnavailableException("The server was started with Kiro turned off. Restart it to use it.", disabled = true)
        }
        if (!isJson) error(text.trim().take(200).ifBlank { "HTTP $code" })
    }

    private fun get(path: String) = Request.Builder().url(url(path)).get().build()

    private fun post(path: String, body: JsonElement = JsonObject(emptyMap())) =
        Request.Builder().url(url(path)).post(KiroJson.encodeToString(JsonElement.serializer(), body).toRequestBody(jsonType)).build()

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun answer(text: String): JsonObject = KiroJson.parseToJsonElement(text).obj() ?: error("bad answer from the server")

    private fun checked(text: String, what: String): JsonObject {
        val o = answer(text)
        if (o["success"]?.toString() != "true") error(o.str("error")?.take(400) ?: what)
        return o
    }

    // ---- ACP (relayed)

    /** Calls one ACP method (`session/new`, `session/load`, `session/prompt`…); its result (JsonNull when none). */
    suspend fun rpc(method: String, params: JsonElement? = null, timeoutMs: Long? = null): Result<JsonElement> = runCatching {
        val body = buildJsonObject {
            put("method", method)
            put("params", params ?: JsonObject(emptyMap()))
            timeoutMs?.let { put("timeout_ms", it) }
        }
        val o = answer(execute(post("/rpc", body), rpcClient))
        if (o["success"]?.toString() != "true") {
            throw KiroRpcException(
                o.str("error")?.take(400) ?: "Kiro did not answer",
                code = o.str("code")?.toIntOrNull(),
                unavailable = o.str("kiro_unavailable") == "true"
            )
        }
        o["result"] ?: JsonNull
    }

    /** Answers a waiting request (an approval) with [result]. */
    suspend fun reply(key: String, result: JsonElement): Result<Unit> = runCatching {
        checked(execute(post("/requests/$key/reply", buildJsonObject { put("result", result) })), "Kiro did not take the answer")
        Unit
    }

    /** Requests waiting for an answer (approvals). */
    suspend fun pendingRequests(): Result<List<KiroPending>> = runCatching {
        val r = withContext(Dispatchers.Default) { KiroJson.decodeFromString<RequestsResponse>(execute(get("/requests"))) }
        if (!r.success) error("no requests")
        r.requests
    }

    /**
     * Kiro's events (every chat) from bridge sequence number [since] on. The flow ends when the socket closes; the
     * caller reconnects with the last sequence number it saw.
     */
    fun events(since: Long): Flow<KiroSocketEvent> = callbackFlow {
        val wsUrl = url("/ws?since=$since").replaceFirst("http", "ws")
        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                trySend(KiroSocketEvent.Opened)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching { KiroJson.parseToJsonElement(text).obj() }.getOrNull()?.let { trySend(KiroSocketEvent.Frame(it)) }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                trySend(KiroSocketEvent.Closed(null))
                close()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val body = runCatching { response?.peekBody(4096)?.string() }.getOrNull().orEmpty()
                trySend(
                    KiroSocketEvent.Closed(
                        t.message ?: L.agent.kiroBridgeClient.connectionFailed,
                        disabled = response?.code == 503 && body.contains("\"disabled\":true"),
                        outdated = response?.code == 404
                    )
                )
                close()
            }
        }
        val ws = bridge.wsClient.newWebSocket(Request.Builder().url(wsUrl).build(), listener)
        awaitClose { ws.close(1000, null) }
        // never drop a frame: a lost update would leave the chat stuck
    }.buffer(Channel.UNLIMITED)

    // ---- process, install, login

    suspend fun status(): Result<KiroStatus> = runCatching {
        withContext(Dispatchers.Default) { KiroJson.decodeFromString<KiroStatus>(execute(get("/status"))) }
    }

    suspend fun start(): Result<Unit> = runCatching { checked(execute(post("/start")), "Kiro did not start"); Unit }

    suspend fun restart(): Result<Unit> = runCatching { checked(execute(post("/restart")), "Kiro did not restart"); Unit }

    suspend fun stopProcess(): Result<Unit> = runCatching { checked(execute(post("/stop")), "Kiro did not stop"); Unit }

    /** YOLO: the bridge starts kiro-cli acp with `--trust-all-tools` (it restarts a running process when changed). */
    suspend fun setTrustAll(enabled: Boolean): Result<Unit> = runCatching {
        checked(execute(post("/trust-all", buildJsonObject { put("enabled", enabled) })), "Could not change YOLO")
        Unit
    }

    suspend fun auth(): Result<KiroAuth> = runCatching {
        withContext(Dispatchers.Default) { KiroJson.decodeFromString<KiroAuth>(execute(get("/auth"))) }
    }

    /** Starts a device-code login: "builder" (the free Builder ID plan), "google" or "github" (a paid account's login). */
    suspend fun startLogin(provider: String = "builder"): Result<KiroLoginJob> = runCatching {
        val r = KiroJson.decodeFromString<LoginResponse>(execute(post("/login", buildJsonObject { put("provider", provider) })))
        if (!r.success) error(r.error ?: "Could not start the login")
        r.job ?: KiroLoginJob(running = true, provider = provider)
    }

    suspend fun loginJob(): Result<KiroLoginJob?> = runCatching {
        KiroJson.decodeFromString<LoginResponse>(execute(get("/login/job"))).job
    }

    suspend fun logout(): Result<String> = runCatching {
        val r = KiroJson.decodeFromString<SimpleResponse>(execute(post("/logout")))
        if (!r.success) error(r.error ?: "Could not log out")
        r.message.orEmpty()
    }

    /** Starts installing or updating the Kiro CLI on the bridge. */
    suspend fun startInstall(): Result<KiroCliJob> = runCatching {
        val r = KiroJson.decodeFromString<CliJobResponse>(execute(post("/cli/install")))
        if (!r.success) error(r.error ?: "Could not start the install")
        r.job ?: KiroCliJob(kind = "install", running = true)
    }

    suspend fun cliJob(): Result<KiroCliJob?> = runCatching {
        KiroJson.decodeFromString<CliJobResponse>(execute(get("/cli/job"))).job
    }

    // ---- chats on disk

    suspend fun sessions(): Result<List<KiroSession>> = runCatching {
        val r = withContext(Dispatchers.Default) { KiroJson.decodeFromString<SessionsResponse>(execute(get("/sessions"))) }
        if (!r.success) error(r.error ?: "no chats")
        r.sessions
    }

    suspend fun renameSession(id: String, title: String): Result<Unit> = runCatching {
        checked(execute(post("/sessions/${enc(id)}/rename", buildJsonObject { put("title", title) })), "Could not rename the chat")
        Unit
    }

    suspend fun deleteSession(id: String): Result<Unit> = runCatching {
        checked(execute(post("/sessions/${enc(id)}/delete")), "Could not delete the chat")
        Unit
    }

    // ---- MCP servers, powers (plugins), permissions

    /** The MCP servers in `~/.kiro/settings/mcp.json`. */
    suspend fun mcpServers(): Result<List<KiroMcpServer>> = runCatching {
        val r = withContext(Dispatchers.Default) { KiroJson.decodeFromString<KiroMcpListResponse>(execute(get("/mcp"))) }
        if (!r.success) error(r.error ?: "Could not load MCP servers")
        r.servers
    }

    suspend fun saveMcpServer(server: KiroMcpServer): Result<Unit> = runCatching {
        val body = buildJsonObject {
            put("action", "save")
            put("server", buildJsonObject {
                put("name", server.name)
                put("type", server.type)
                put("command", server.command)
                put("args", JsonArray(server.args.map { JsonPrimitive(it) }))
                put("env", JsonObject(server.env.mapValues { JsonPrimitive(it.value) }))
                put("url", server.url)
                put("headers", JsonObject(server.headers.mapValues { JsonPrimitive(it.value) }))
                put("disabled", server.disabled)
            })
        }
        checked(execute(post("/mcp", body)), "Could not save the MCP server")
        Unit
    }

    suspend fun toggleMcpServer(name: String, disabled: Boolean): Result<Unit> = runCatching {
        checked(execute(post("/mcp", buildJsonObject {
            put("action", "toggle")
            put("name", name)
            put("disabled", disabled)
        })), "Could not update the MCP server")
        Unit
    }

    suspend fun removeMcpServer(name: String): Result<Unit> = runCatching {
        checked(execute(post("/mcp", buildJsonObject {
            put("action", "remove")
            put("name", name)
        })), "Could not remove the MCP server")
        Unit
    }

    /** The Kiro Powers (plugins) installed in `~/.kiro/powers/`. */
    suspend fun powers(): Result<List<KiroPower>> = runCatching {
        val r = withContext(Dispatchers.Default) { KiroJson.decodeFromString<KiroPowersListResponse>(execute(get("/powers"))) }
        if (!r.success) error(r.error ?: "Could not load powers")
        r.powers
    }

    suspend fun installPower(source: String): Result<String> = runCatching {
        val o = checked(execute(post("/powers", buildJsonObject {
            put("action", "install")
            put("source", source)
        })), "Could not install the power")
        o.str("output").orEmpty()
    }

    suspend fun uninstallPower(name: String): Result<String> = runCatching {
        val o = checked(execute(post("/powers", buildJsonObject {
            put("action", "uninstall")
            put("name", name)
        })), "Could not uninstall the power")
        o.str("output").orEmpty()
    }

    /** The user's permission rules (`~/.kiro/settings/permissions.yaml`). */
    suspend fun permissions(): Result<KiroPermissions> = runCatching {
        val r = withContext(Dispatchers.Default) { KiroJson.decodeFromString<KiroPermissions>(execute(get("/permissions"))) }
        if (!r.success) error(r.error ?: "Could not load permissions")
        r
    }

    suspend fun savePermissions(content: String): Result<Unit> = runCatching {
        checked(execute(post("/permissions", buildJsonObject { put("content", content) })), "Could not save permissions")
        Unit
    }
}
