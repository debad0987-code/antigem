package ai.antigem.data.agent.opencode

import ai.antigem.data.memory.memoryPage
import ai.antigem.data.memory.readChatPage
import ai.antigem.ui.chat.ChatPerf
import ai.antigem.data.preferences.AuthPreferences
import ai.antigem.data.remote.AgyBridgeService
import ai.antigem.data.remote.McpDeviceId
import ai.antigem.i18n.L
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/** OpenCode is turned off on the bridge, or the bridge has no OpenCode support yet. */
class OpenCodeUnavailableException(message: String, val disabled: Boolean = false, val outdated: Boolean = false) : Exception(message)

@Serializable
data class OpenCodeStatus(
    val success: Boolean = false,
    val installed: Boolean = false,
    val running: Boolean = false,
    val starting: Boolean = false,
    val binary: String? = null,
    val version: String? = null,
    val error: String? = null,
    val logs: List<String>? = null,
    val uptime_seconds: Long? = null
)

@Serializable
data class OpenCodeCustomModel(
    val id: String,
    val name: String? = null,
    val context_length: Long? = null,
    val max_output_tokens: Long? = null,
    val reasoning: Boolean = false,
    val efforts: List<String> = emptyList(),
    val no_tools: Boolean = false,
    val images: Boolean = false,
    /** Fetched models only: where the bridge found what the model can do ("endpoint", "ollama", "models.dev"); never saved. */
    val detected: String? = null
)

@Serializable
data class OpenCodeCustomProvider(
    val id: String = "",
    val name: String = "",
    /** "openai" (chat/completions) or "anthropic" (messages). */
    val kind: String = "openai",
    val base_url: String = "",
    /** Only sent when saving (blank keeps the saved key, "-" clears it); the bridge never returns it. */
    val api_key: String? = null,
    val has_api_key: Boolean = false,
    val api_key_hint: String? = null,
    val headers: Map<String, String>? = null,
    /** Response header / stream chunk timeout in seconds; 0 = default. */
    val timeout_sec: Int = 0,
    val models: List<OpenCodeCustomModel> = emptyList()
)

@Serializable
private data class CustomProvidersResponse(
    val success: Boolean = false,
    val error: String? = null,
    val providers: List<OpenCodeCustomProvider> = emptyList()
)

@Serializable
private data class CustomProviderResponse(val success: Boolean = false, val error: String? = null, val provider: OpenCodeCustomProvider? = null)

@Serializable
private data class FetchModelsResponse(val success: Boolean = false, val error: String? = null, val models: List<OpenCodeCustomModel> = emptyList())

@Serializable
private data class FetchModelsRequest(val kind: String, val base_url: String, val api_key: String, val id: String)

/** An install / update of OpenCode running on the bridge (its log grows while it runs). */
@Serializable
data class OpenCodeCliJob(
    val kind: String = "",
    val running: Boolean = false,
    val exit_code: Int? = null,
    val log: String = ""
)

@Serializable
private data class CliJobResponse(val success: Boolean = false, val error: String? = null, val job: OpenCodeCliJob? = null)

@Serializable
private data class SimpleResponse(val success: Boolean = false, val error: String? = null)

/**
 * Talks to the bridge's `/api/opencode/` endpoints. `/x/...` is OpenCode's own v2 API relayed by the bridge (which
 * runs `opencode serve` and adds its password); the rest is the bridge's own (status, custom providers).
 */
class OpenCodeBridgeClient(private val bridge: AgyBridgeService = AgyBridgeService.instance) {
    private val jsonType = "application/json".toMediaType()

    internal fun commands(chat: String) = ai.antigem.data.agent.watchBridgeCommands(
        streamClient, url("/commands"), ai.antigem.domain.model.AgentKind.OPENCODE, chat
    )

    private fun url(path: String) = AuthPreferences.currentBridgeHttpUrl.trimEnd('/') + "/api/opencode" + path

    /** Cold starts of `opencode serve` can take a while on a phone. */
    private val client by lazy { bridge.client.newBuilder().readTimeout(75, TimeUnit.SECONDS).build() }

    /** The event stream: OpenCode sends a heartbeat every 15 s, so a minute of silence means the connection is dead. */
    private val streamClient by lazy { bridge.client.newBuilder().readTimeout(60, TimeUnit.SECONDS).retryOnConnectionFailure(true).build() }

    private suspend fun execute(request: Request, timeoutMs: Long? = null): String = withContext(Dispatchers.IO) {
        val call = client.newCall(request)
        if (timeoutMs != null) call.timeout().timeout(timeoutMs, TimeUnit.MILLISECONDS)
        call.execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) failRequest(resp.code, text)
            text
        }
    }

    private fun failRequest(code: Int, text: String): Nothing {
        val isJson = text.trimStart().let { it.startsWith("{") || it.startsWith("[") }
        if (code == 404 && !isJson) throw OpenCodeUnavailableException("This server has no OpenCode support yet. Update and restart the server.", outdated = true)
        if (code == 503 && text.contains("\"disabled\":true")) {
            throw OpenCodeUnavailableException("The server was started with OpenCode turned off. Restart it to use OpenCode.", disabled = true)
        }
        val msg = runCatching { OpenCodeJson.parseToJsonElement(text).obj() }.getOrNull()
            ?.let { it.str("error") ?: it.str("message") }
            ?: text.trim().take(200)
        error(msg.ifBlank { "HTTP $code" })
    }

    // ---- OpenCode API (relayed)

    /** One request to OpenCode's `/api{path}`; the JSON answer (JsonNull for an empty one). */
    suspend fun api(method: String, path: String, body: JsonElement? = null): Result<JsonElement> = runCatching {
        val rb = when {
            body != null -> OpenCodeJson.encodeToString(JsonElement.serializer(), body).toRequestBody(jsonType)
            method == "POST" || method == "PUT" || method == "PATCH" -> "{}".toRequestBody(jsonType)
            else -> null
        }
        val perfStart = if (ChatPerf.on) System.nanoTime() else 0L
        val text = execute(Request.Builder().url(url("/x$path")).method(method, rb).build())
        if (!ChatPerf.on) return@runCatching if (text.isBlank()) JsonNull else OpenCodeJson.parseToJsonElement(text)
        val perfFetched = System.nanoTime()
        val parsed = if (text.isBlank()) JsonNull else OpenCodeJson.parseToJsonElement(text)
        ChatPerf.net("opencode $method ${path.substringBefore('?')}", text.length.toLong(), (perfFetched - perfStart) / 1_000_000, (System.nanoTime() - perfFetched) / 1_000_000)
        parsed
    }

    suspend fun get(path: String) = api("GET", path)

    internal suspend fun memoryMessages(path: String, onRead: (Long) -> Unit): JsonObject =
        client.memoryPage(Request.Builder().url(url("/x$path")).get().build(), OpenCodeJson, onRead)

    /** Decode one bounded message page and report its decompressed size. */
    internal suspend fun messagePage(path: String): Result<Pair<JsonObject, Int>> = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder().url(url("/x$path")).get().build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) failRequest(response.code, response.peekBody(4096).string())
                var bytes = 0
                val page = checkNotNull(response.body).readChatPage<JsonObject>(OpenCodeJson) { bytes = it.toInt() }
                page to bytes
            }
        }
    }
    suspend fun post(path: String, body: JsonElement? = null) = api("POST", path, body)

    /** Pair with the foreground server that owns our chats. The CLI's pair command targets a different service. */
    suspend fun webLink(): OpenCodeWebLink {
        val endpoint = url("/web")
        val request = Request.Builder().url(endpoint).post("{}".toRequestBody(jsonType)).build()
        val pair = OpenCodeJson.parseToJsonElement(execute(request)).obj()
        check(url("/web") == endpoint)
        return OpenCodeWebLink.fromPair(pair) ?: error("Invalid OpenCode pairing response")
    }

    /**
     * OpenCode's live events (every session), reconnecting until the collector stops. [onConnected] runs after each
     * (re)connection so the caller can resync what it may have missed.
     */
    fun events(onConnected: suspend () -> Unit, onDisconnected: (Throwable?) -> Unit): Flow<JsonObject> = flow {
        var backoff = 1_000L
        while (currentCoroutineContext().isActive) {
            var failure: Throwable? = null
            try {
                val req = Request.Builder().url(url("/x/event")).header("Accept", "text/event-stream").get().build()
                streamClient.newCall(req).execute().use { resp ->
                    if (resp.code == 503 && resp.peekBody(4096).string().contains("\"disabled\":true")) {
                        throw OpenCodeUnavailableException("OpenCode is turned off on the server.", disabled = true)
                    }
                    if (!resp.isSuccessful) error("HTTP ${resp.code}")
                    val source = resp.body?.source() ?: error("no body")
                    backoff = 1_000L
                    onConnected()
                    val data = StringBuilder()
                    while (currentCoroutineContext().isActive) {
                        val line = source.readUtf8Line() ?: break
                        when {
                            line.isEmpty() -> {
                                if (data.isNotEmpty()) {
                                    runCatching { OpenCodeJson.parseToJsonElement(data.toString()).obj() }.getOrNull()?.let { emit(it) }
                                    data.setLength(0)
                                }
                            }
                            line.startsWith("data:") -> {
                                if (data.isNotEmpty()) data.append('\n')
                                data.append(line.removePrefix("data:").removePrefix(" "))
                            }
                            // ": heartbeat" comments and other fields are ignored
                        }
                    }
                }
            } catch (e: OpenCodeUnavailableException) {
                onDisconnected(e)
                if (e.disabled || e.outdated) delay(60_000) else delay(backoff)
                continue
            } catch (e: Exception) {
                if (!currentCoroutineContext().isActive) break
                failure = e
            }
            onDisconnected(failure)
            delay(backoff)
            backoff = (backoff * 2).coerceAtMost(15_000L)
        }
    }.flowOn(Dispatchers.IO)

    // ---- bridge endpoints

    suspend fun status(): Result<OpenCodeStatus> = runCatching {
        OpenCodeJson.decodeFromString<OpenCodeStatus>(execute(Request.Builder().url(url("/status")).get().build()))
    }

    suspend fun restart(): Result<Unit> = runCatching {
        val r = OpenCodeJson.decodeFromString<SimpleResponse>(execute(Request.Builder().url(url("/restart")).post("{}".toRequestBody(jsonType)).build()))
        if (!r.success) error(r.error ?: "OpenCode did not restart")
    }

    /** Inspects what uninstalling OpenCode will remove (binary size/paths and optional dot/XDG data). */
    suspend fun uninstallInfo(): Result<ai.antigem.ui.agents.AgentUninstallInfo> = runCatching {
        val text = execute(Request.Builder().url(url("/cli/uninstall-info")).get().build())
        val info = OpenCodeJson.decodeFromString<ai.antigem.ui.agents.AgentUninstallInfo>(text)
        if (info.success && !info.installed && info.reason.isBlank() && info.method.isBlank()) {
            error("The bridge is older than the app (no OpenCode uninstall). Update the bridge.")
        }
        info
    }

    /** Starts installing ("install"), updating ("update"), or uninstalling ("uninstall") OpenCode on the server. */
    suspend fun startCliJob(action: String, deleteData: Boolean = false): Result<OpenCodeCliJob> = runCatching {
        val body = if (action == "uninstall") {
            kotlinx.serialization.json.buildJsonObject { put("delete_data", kotlinx.serialization.json.JsonPrimitive(deleteData)) }.toString()
        } else "{}"
        val r = OpenCodeJson.decodeFromString<CliJobResponse>(execute(Request.Builder().url(url("/cli/$action")).post(body.toRequestBody(jsonType)).build()))
        if (!r.success) error(r.error ?: "Could not start the $action")
        r.job ?: OpenCodeCliJob(kind = action, running = true)
    }

    suspend fun cliJob(): Result<OpenCodeCliJob?> = runCatching {
        OpenCodeJson.decodeFromString<CliJobResponse>(execute(Request.Builder().url(url("/cli/job")).get().build())).job
    }

    // ---- provider sign-in

    suspend fun integrations(): Result<List<OpenCodeAuth.Integration>> =
        get("/integration").map { OpenCodeAuth.integrations(it.obj().a("data")) }

    /** Starts an OAuth sign-in ([answer]: the method's form; [label]: optional custom account name). */
    suspend fun startOAuth(integrationId: String, methodId: String, answer: Map<String, JsonElement>, label: String? = null): Result<OpenCodeAuth.Attempt> =
        post("/integration/$integrationId/connect/oauth", kotlinx.serialization.json.buildJsonObject {
            put("methodID", kotlinx.serialization.json.JsonPrimitive(methodId))
            if (answer.isNotEmpty()) put("answer", JsonObject(answer))
            label?.trim()?.takeIf { it.isNotEmpty() }?.let { put("label", kotlinx.serialization.json.JsonPrimitive(it)) }
        }).mapCatching { OpenCodeAuth.attempt(it.obj()) ?: error("OpenCode did not start the sign-in") }

    suspend fun oauthStatus(integrationId: String, attemptId: String): Result<OpenCodeAuth.AttemptStatus> =
        get("/integration/$integrationId/connect/oauth/$attemptId").map { OpenCodeAuth.status(it.obj()) }

    /** Finishes a sign-in that gave a code to paste. */
    suspend fun completeOAuth(integrationId: String, attemptId: String, code: String): Result<Unit> =
        post("/integration/$integrationId/connect/oauth/$attemptId/complete", kotlinx.serialization.json.buildJsonObject {
            put("code", kotlinx.serialization.json.JsonPrimitive(code))
        }).map { }

    suspend fun cancelOAuth(integrationId: String, attemptId: String): Result<Unit> =
        api("DELETE", "/integration/$integrationId/connect/oauth/$attemptId").map { }

    /** Uses credentials already on the server (Claude Code's login, an AWS profile, gcloud). */
    suspend fun connectExternal(integrationId: String, methodId: String, answer: Map<String, JsonElement>, label: String? = null): Result<Unit> =
        post("/integration/$integrationId/connect/external", kotlinx.serialization.json.buildJsonObject {
            put("methodID", kotlinx.serialization.json.JsonPrimitive(methodId))
            if (answer.isNotEmpty()) put("answer", JsonObject(answer))
            label?.trim()?.takeIf { it.isNotEmpty() }?.let { put("label", kotlinx.serialization.json.JsonPrimitive(it)) }
        }).map { }

    suspend fun connectKey(integrationId: String, key: String, answer: Map<String, JsonElement> = emptyMap(), label: String? = null): Result<Unit> =
        post("/integration/$integrationId/connect/key", kotlinx.serialization.json.buildJsonObject {
            put("key", kotlinx.serialization.json.JsonPrimitive(key))
            if (answer.isNotEmpty()) put("answer", JsonObject(answer))
            label?.trim()?.takeIf { it.isNotEmpty() }?.let { put("label", kotlinx.serialization.json.JsonPrimitive(it)) }
        }).map { }

    /** The saved accounts (the bridge leaves their secrets out). */
    suspend fun credentials(): Result<List<OpenCodeAuth.Credential>> = runCatching {
        val o = OpenCodeJson.parseToJsonElement(execute(Request.Builder().url(url("/credentials")).get().build())).obj()
        if (o.bool("success") == false) error(o.str("error") ?: "Could not list the accounts")
        OpenCodeAuth.credentials(o.a("credentials"))
    }

    suspend fun activateCredential(id: String): Result<Unit> = post("/credential/$id/activate").map { }

    /** Renames a saved account credential (`PATCH /api/credential/{id}`). */
    suspend fun renameCredential(id: String, label: String): Result<Unit> {
        val clean = label.trim()
        if (clean.isEmpty()) return Result.failure(IllegalArgumentException("Account name cannot be empty"))
        val encoded = java.net.URLEncoder.encode(id, "UTF-8").replace("+", "%20")
        return api("PATCH", "/credential/$encoded", kotlinx.serialization.json.buildJsonObject {
            put("label", kotlinx.serialization.json.JsonPrimitive(clean))
        }).map { }
    }

    suspend fun removeCredential(id: String): Result<Unit> = api("DELETE", "/credential/$id").map { }

    /** Server mode: hands the 127.0.0.1 address a browser sign-in came back to over to the server (see the bridge). */
    suspend fun forwardOAuthCallback(callbackUrl: String): Result<Unit> = runCatching {
        val body = OpenCodeJson.encodeToString(JsonElement.serializer(), kotlinx.serialization.json.buildJsonObject {
            put("url", kotlinx.serialization.json.JsonPrimitive(callbackUrl))
        }).toRequestBody(jsonType)
        val o = OpenCodeJson.parseToJsonElement(execute(Request.Builder().url(url("/oauth-callback")).post(body).build())).obj()
        if (o.bool("success") != true) error(o.str("error") ?: "The server could not finish the sign-in")
    }

    /** Names of the MCP servers the app added (kept in the bridge's OpenCode config). */
    suspend fun mcpServers(): Result<Set<String>> = runCatching {
        val o = OpenCodeJson.parseToJsonElement(execute(Request.Builder().url(url("/mcp")).get().build())).obj()
        if (o.bool("success") == false) error(o.str("error") ?: "Could not list the MCP servers")
        o.o("servers")?.keys ?: emptySet()
    }

    /** One MCP server as Settings shows it. [saved]: added from the app (it can be removed there). */
    data class McpServer(val name: String, val saved: Boolean, val config: JsonObject?, val status: String?, val error: String?)

    /** The servers the app added plus every server OpenCode reports (the user's own config included), with their status. */
    suspend fun mcpList(timeoutMs: Long? = null): Result<List<McpServer>> = runCatching {
        val o = OpenCodeJson.parseToJsonElement(execute(Request.Builder().url(url("/mcp")).get().build(), timeoutMs)).obj()
        if (o.bool("success") == false) error(o.str("error") ?: "Could not list the MCP servers")
        val saved = o.o("servers") ?: JsonObject(emptyMap())
        val live = o.o("status").a("data").orEmpty().mapNotNull { it.obj() }.associateBy { it.str("name").orEmpty() }
        // turned off in the app: OpenCode leaves them out of its live list, the bridge names them
        val off = o.a("off").orEmpty().mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }.toSet()
        (saved.keys + live.keys + off).filter { it.isNotBlank() }.distinct().sorted().map { name ->
            val st = live[name]?.o("status")
            if (name in off) McpServer(name, name in saved.keys, saved[name]?.obj(), "disabled", null)
            else McpServer(name, name in saved.keys, saved[name]?.obj(), st.str("status"), st.str("error"))
        }
    }

    /** Turns server [name] off or on for every OpenCode chat (an OpenCode policy; works for the user's own config's servers too). */
    suspend fun setMcpEnabled(name: String, enabled: Boolean): Result<Unit> = runCatching {
        val body = kotlinx.serialization.json.buildJsonObject { put("enabled", kotlinx.serialization.json.JsonPrimitive(enabled)) }
        val o = OpenCodeJson.parseToJsonElement(execute(Request.Builder().url(url("/mcp/" + java.net.URLEncoder.encode(name, "UTF-8").replace("+", "%20")))
            .patch(OpenCodeJson.encodeToString(JsonElement.serializer(), body).toRequestBody(jsonType)).build())).obj()
        if (o.bool("success") != true) error(o.str("error") ?: "Could not change the MCP server")
    }

    /** Adds (or replaces) a local MCP server (a command OpenCode starts) for every OpenCode chat. */
    suspend fun addLocalMcp(name: String, command: List<String>, env: Map<String, String>): Result<Unit> = runCatching {
        val body = kotlinx.serialization.json.buildJsonObject {
            put("type", kotlinx.serialization.json.JsonPrimitive("local"))
            put("command", kotlinx.serialization.json.JsonArray(command.map { kotlinx.serialization.json.JsonPrimitive(it) }))
            if (env.isNotEmpty()) put("environment", JsonObject(env.mapValues { kotlinx.serialization.json.JsonPrimitive(it.value) }))
        }
        val o = OpenCodeJson.parseToJsonElement(execute(Request.Builder().url(url("/mcp/$name"))
            .put(OpenCodeJson.encodeToString(JsonElement.serializer(), body).toRequestBody(jsonType)).build())).obj()
        if (o.bool("success") != true) error(o.str("error") ?: "Could not add the MCP server")
    }

    suspend fun removeMcp(name: String): Result<Unit> = runCatching {
        val o = OpenCodeJson.parseToJsonElement(execute(Request.Builder().url(url("/mcp/$name")).delete().build())).obj()
        if (o.bool("success") != true) error(o.str("error") ?: "Could not remove the MCP server")
    }

    /**
     * Teams: hidden `crew-…` agents (a member's persona and tool rules), extra MCP servers and tool patterns denied to every
     * other chat (the bridge's /api/opencode/crew; a null value removes an entry). The bridge rewrites the config and reloads.
     */
    suspend fun crew(change: JsonObject): Result<Unit> = runCatching {
        val o = OpenCodeJson.parseToJsonElement(execute(Request.Builder().url(url("/crew"))
            .post(OpenCodeJson.encodeToString(JsonElement.serializer(), change).toRequestBody(jsonType)).build())).obj()
        if (o.bool("success") != true) error(o.str("error") ?: "Could not set up the team member")
    }

    /** Adds (or replaces) a remote MCP server for every OpenCode chat. */
    suspend fun addRemoteMcp(name: String, url: String, headers: Map<String, String>): Result<Unit> = runCatching {
        val body = kotlinx.serialization.json.buildJsonObject {
            put("type", kotlinx.serialization.json.JsonPrimitive("remote"))
            put("url", kotlinx.serialization.json.JsonPrimitive(url))
            if (headers.isNotEmpty()) put("headers", kotlinx.serialization.json.JsonObject(headers.mapValues { kotlinx.serialization.json.JsonPrimitive(it.value) }))
        }
        putMcp(name, body)
    }

    internal suspend fun updateMcpHeaders(name: String, url: String, headers: Map<String, String>): Result<Unit> = runCatching {
        val config = mcpList().getOrThrow().firstOrNull { it.name == name && it.saved }?.config
        check(config != null && config.str("type") == "remote" && config.str("url") == url && McpDeviceId.isAppEndpoint(url)) {
            L.settings.mcpDeviceId.serverChanged
        }
        val updated = JsonObject(headers.mapValues { kotlinx.serialization.json.JsonPrimitive(it.value) })
        putMcp(name, JsonObject(config + ("headers" to updated)))
    }

    private suspend fun putMcp(name: String, body: JsonObject) {
        val o = OpenCodeJson.parseToJsonElement(execute(Request.Builder().url(url("/mcp/$name"))
            .put(OpenCodeJson.encodeToString(JsonElement.serializer(), body).toRequestBody(jsonType)).build())).obj()
        if (o.bool("success") != true) error(o.str("error") ?: "Could not add the MCP server")
    }

    suspend fun customProviders(): Result<List<OpenCodeCustomProvider>> = runCatching {
        val r = OpenCodeJson.decodeFromString<CustomProvidersResponse>(execute(Request.Builder().url(url("/custom-providers")).get().build()))
        if (!r.success) error(r.error ?: "Could not load the custom providers")
        r.providers
    }

    /** Adds [p] (blank id) or updates it. */
    suspend fun saveCustomProvider(p: OpenCodeCustomProvider): Result<OpenCodeCustomProvider> = runCatching {
        val body = OpenCodeJson.encodeToString(p).toRequestBody(jsonType)
        val req = if (p.id.isBlank()) Request.Builder().url(url("/custom-providers")).post(body).build()
        else Request.Builder().url(url("/custom-providers/${p.id}")).put(body).build()
        val r = OpenCodeJson.decodeFromString<CustomProviderResponse>(execute(req))
        if (!r.success) error(r.error ?: "Could not save the provider")
        r.provider ?: p
    }

    suspend fun deleteCustomProvider(id: String): Result<Unit> = runCatching {
        val r = OpenCodeJson.decodeFromString<SimpleResponse>(execute(Request.Builder().url(url("/custom-providers/$id")).delete().build()))
        if (!r.success) error(r.error ?: "Could not remove the provider")
    }

    /** Saves a file on the server (the bridge's `/api/upload`: `<project>/.gemini/attachments`); its path there. */
    suspend fun upload(fileName: String, base64: String, projectPath: String): Result<String> = runCatching {
        val body = kotlinx.serialization.json.buildJsonObject {
            put("filename", kotlinx.serialization.json.JsonPrimitive(fileName))
            put("base64Data", kotlinx.serialization.json.JsonPrimitive(base64))
            if (projectPath.isNotBlank()) put("projectPath", kotlinx.serialization.json.JsonPrimitive(projectPath))
        }
        val req = Request.Builder().url(AuthPreferences.currentBridgeHttpUrl.trimEnd('/') + "/api/upload")
            .post(OpenCodeJson.encodeToString(JsonElement.serializer(), body).toRequestBody(jsonType)).build()
        OpenCodeJson.parseToJsonElement(execute(req)).obj().str("path") ?: error("the server did not save the file")
    }

    /** The model ids an endpoint lists (`GET {base}/models`). [savedId]: use that provider's saved key when [apiKey] is blank. */
    suspend fun fetchModels(kind: String, baseUrl: String, apiKey: String, savedId: String = ""): Result<List<OpenCodeCustomModel>> = runCatching {
        val body = OpenCodeJson.encodeToString(FetchModelsRequest(kind, baseUrl, apiKey, savedId)).toRequestBody(jsonType)
        val r = OpenCodeJson.decodeFromString<FetchModelsResponse>(execute(Request.Builder().url(url("/custom-providers/fetch-models")).post(body).build()))
        if (!r.success) error(r.error ?: "Could not list the models")
        r.models
    }
}
