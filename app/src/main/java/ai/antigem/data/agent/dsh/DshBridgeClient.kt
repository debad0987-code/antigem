package ai.antigem.data.agent.dsh

import ai.antigem.data.memory.memoryPage
import ai.antigem.data.memory.readChatPage
import ai.antigem.ui.chat.ChatPerf
import ai.antigem.data.agent.opencode.bool
import ai.antigem.data.agent.opencode.long
import ai.antigem.data.agent.opencode.o
import ai.antigem.data.agent.opencode.obj
import ai.antigem.data.agent.opencode.str
import ai.antigem.data.preferences.AuthPreferences
import ai.antigem.data.remote.AgyBridgeService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.trySendBlocking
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
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import ai.antigem.i18n.L

/** (A Go nil slice or map comes as null: [coerceInputValues] reads it as the field's default.) */
val DshJson = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true; isLenient = true; coerceInputValues = true }

/** DeepSeek Harness is turned off on the bridge (`--no-dsh`), or the bridge has no dsh support yet. */
class DshUnavailableException(message: String, val disabled: Boolean = false, val outdated: Boolean = false) : Exception(message)

/** An error dsh answered (a JSON-RPC error), or the bridge could not reach dsh at all ([unavailable], [notInstalled]). */
class DshRpcException(message: String, val code: Int? = null, val unavailable: Boolean = false, val notInstalled: Boolean = false) : Exception(message)

/** `GET /api/dsh/status`: install, versions, Node / ripgrep, the running process. */
@Serializable
data class DshStatus(
    val success: Boolean = false,
    val platform: String = "",
    val android: Boolean = false,
    val installed: Boolean = false,
    val version: String = "",
    val pinned_version: String = "",
    val update_available: Boolean = false,
    /** dsh was installed with npm (before 2026-12-05): ask the user to reinstall it, the "update" job does it with pnpm. */
    val reinstall_needed: Boolean = false,
    /** The bridge runs a dsh given with --dsh-bin (installed by hand, not by the app). */
    val custom_bin: String = "",
    val min_node_version: String = "",
    val install_size_bytes: Long = 0,
    val install_needed_bytes: Long = 0,
    val free_bytes: Long = 0,
    val provider: String = "",
    val model: String = "",
    val has_key: Boolean = false,
    val profile: String = "",
    val web: Boolean = false,
    val web_port: Int = 0,
    val node: String = "",
    val node_version: String = "",
    val node_ok: Boolean = false,
    /** Android only (null elsewhere): Termux's ripgrep is there for the grep / glob tools. */
    val ripgrep_ok: Boolean? = null,
    val starting: Boolean = false,
    val running: Boolean = false,
    val error: String? = null,
    val uptime_seconds: Long? = null,
    val route: String? = null,
    /** Settings changed since dsh started: they apply when it restarts (done on its next idle use). */
    val restart_pending: Boolean = false,
    val pending_requests: Int = 0,
    val running_jobs: Int = 0,
    val statuses: Map<String, String> = emptyMap(),
    val logs: List<String> = emptyList(),
    val job: DshCliJob? = null
)

/** An install / update / remove of dsh running on the bridge (its log grows while it runs; an install takes ~6 min). */
@Serializable
data class DshCliJob(
    val kind: String = "",
    val running: Boolean = false,
    val exit_code: Int? = null,
    val log: String = ""
)

@Serializable
private data class CliJobResponse(val success: Boolean = false, val error: String? = null, val job: DshCliJob? = null)

@Serializable
private data class SimpleResponse(val success: Boolean = false, val error: String? = null)

/** A built-in provider (a pi-ai route, or dsh's own DeepSeek adapter): its key goes in [env]. */
@Serializable
data class DshBuiltinProvider(
    val id: String = "",
    val name: String = "",
    val env: String = "",
    val default_model: String = "",
    val key_url: String = ""
)

/** One model of a custom provider. Efforts are pi-ai thinking levels: off, minimal, low, medium, high, xhigh, max. */
@Serializable
data class DshCustomModel(
    val id: String = "",
    val name: String = "",
    val context: Int = 0,
    val max_tokens: Int = 0,
    val images: Boolean = false,
    val efforts: List<String> = emptyList(),
    /** What this endpoint wants for an effort when it is not the effort's own name (e.g. "off" → "none"). */
    val effort_values: Map<String, String> = emptyMap()
)

/**
 * An endpoint the user adds (Sail, a gateway, a local server…), declared to dsh as a pi-ai route. Its key is saved
 * apart, under `keys[custom_key_envs[id]]` (never sent back). Every model id works, listed or not: the defaults
 * describe the ones that are not listed.
 */
@Serializable
data class DshCustomProvider(
    val id: String = "",
    val name: String = "",
    val base_url: String = "",
    /** [API_CHAT], [API_RESPONSES], [API_ANTHROPIC] or [API_GEMINI]; blank = chat completions. */
    val api: String = "",
    val headers: Map<String, String> = emptyMap(),
    /** pi-ai's switches for endpoints that differ from the API they copy (see [compatSwitches]); values are true/false or text. */
    val compat: Map<String, JsonElement> = emptyMap(),
    val models: List<DshCustomModel> = emptyList(),
    val default_context: Int = 0,
    val default_max_tokens: Int = 0,
    val default_images: Boolean = false,
    /** none | short | long (prompt caching where the API has it); blank = the API's default. */
    val cache_retention: String = "",
    val timeout_sec: Int = 0,
    val idle_timeout_sec: Int = 0
) {
    val apiType: String get() = api.ifBlank { API_CHAT }

    companion object {
        const val API_CHAT = "openai-completions"
        const val API_RESPONSES = "openai-responses"
        const val API_ANTHROPIC = "anthropic-messages"
        const val API_GEMINI = "google-generative-ai"
        val APIS = listOf(API_CHAT, API_RESPONSES, API_ANTHROPIC, API_GEMINI)

        /** Newer Claude models on an Anthropic-type provider need it (else 400 "thinking.type.enabled is not supported"). */
        const val COMPAT_ADAPTIVE_THINKING = "forceAdaptiveThinking"

        /** The on/off switches pi-ai lets a provider set, per API type (the bridge refuses others). */
        fun compatSwitches(api: String): List<String> = when (api.ifBlank { API_CHAT }) {
            API_CHAT -> listOf(
                "supportsStore", "supportsDeveloperRole", "supportsReasoningEffort", "supportsUsageInStreaming",
                "supportsFinishReason", "requiresToolResultName", "requiresAssistantAfterToolResult", "requiresThinkingAsText",
                "requiresReasoningContentOnAssistantMessages", "supportsThinkingTokenBudget", "supportsStrictMode",
                "supportsLongCacheRetention"
            )
            API_RESPONSES -> listOf("supportsDeveloperRole", "supportsMaxOutputTokens", "supportsStrictMode", "supportsLongCacheRetention")
            API_ANTHROPIC -> listOf(
                COMPAT_ADAPTIVE_THINKING, "supportsEagerToolInputStreaming", "supportsLongCacheRetention", "supportsCacheControlOnTools",
                "supportsTemperature", "allowEmptySignature", "supportsStrictTools"
            )
            else -> emptyList()
        }
    }
}

/** One MCP server mounted into every dsh chat; its tools are named `mcp__<name>__<tool>`. */
@Serializable
data class DshMcpServer(
    val name: String = "",
    /** "stdio" or "streamable-http". */
    val transport: String = "stdio",
    val command: String = "",
    val args: List<String> = emptyList(),
    val env: Map<String, String> = emptyMap(),
    val cwd: String = "",
    val url: String = "",
    val headers: Map<String, String> = emptyMap(),
    val disabled: Boolean = false
)

/** `GET /api/dsh/config`: what the app set for dsh (keys only by name). */
@Serializable
data class DshConfig(
    val provider: String = "",
    val model: String = "",
    val reasoning_effort: String = "",
    val max_tokens: Int = 0,
    /** Environment variables that hold a key (built-in providers' and custom providers' [custom_key_envs]). */
    val keys_set: List<String> = emptyList(),
    val custom_providers: List<DshCustomProvider> = emptyList(),
    /** Custom provider id → the variable its key is saved under. */
    val custom_key_envs: Map<String, String> = emptyMap(),
    val mcp: List<DshMcpServer> = emptyList(),
    val model_titles: Boolean = true,
    /** Stop dsh (~300 MB) after this long without a running chat; 0 = keep it running. */
    val idle_stop_minutes: Int = 30,
    /** Default stream idle timeout in seconds for built-in pi-ai routes and custom providers without their own; 0 = default. */
    val response_timeout_sec: Int = 0,
    /** Browser access: dsh also serves its web UI on 127.0.0.1:[web_port]. */
    val web: Boolean = false,
    val web_port: Int = 0,
    val providers: List<DshBuiltinProvider> = emptyList()
) {
    /** The provider (built-in or custom) has a key saved in the app. */
    fun hasKey(providerId: String): Boolean {
        val env = providers.find { it.id == providerId }?.env ?: custom_key_envs[providerId] ?: return false
        return env in keys_set
    }
}

@Serializable
private data class ConfigResponse(val success: Boolean = false, val error: String? = null, val config: DshConfig? = null, val restart_pending: Boolean = false)

/** A saved config and whether dsh has to restart for it (it does by itself on its next idle use). */
data class DshConfigSaved(val config: DshConfig, val restartPending: Boolean)

/** One model an endpoint offers ("Fetch models"), filled in as far as it is known. */
@Serializable
data class DshFetchedModel(
    val id: String = "",
    val name: String = "",
    val context: Long = 0,
    val max_tokens: Long = 0,
    val images: Boolean = false,
    val reasoning: Boolean = false,
    val efforts: List<String> = emptyList(),
    /** The endpoint says the model cannot call tools (dsh's agent needs them). */
    val no_tools: Boolean = false,
    /** Where its capabilities came from ("endpoint + models.dev"). */
    val detected: String = ""
)

@Serializable
data class DshFetchModelsResponse(val success: Boolean = false, val models: List<DshFetchedModel> = emptyList(), val error: String? = null)

/** "Test": one short message through the provider. */
@Serializable
data class DshProviderTestResult(
    val ok: Boolean = false,
    val status: Int = 0,
    val latency_ms: Long = 0,
    val model: String = "",
    val reply: String = "",
    val error: String = "",
    val hint: String = "",
    val url: String = ""
)

@Serializable
private data class ProviderTestResponse(val success: Boolean = false, val result: DshProviderTestResult? = null, val error: String? = null)

/** One model of `GET /models` (every provider dsh can use right now, with its context and reasoning efforts). */
@Serializable
data class DshModel(
    val provider: String = "",
    val providerName: String = "",
    val id: String = "",
    val name: String = "",
    val description: String = "",
    val input: List<String> = emptyList(),
    val contextWindow: Long = 0,
    val maxTokens: Long = 0,
    val efforts: List<String> = emptyList(),
    val defaultEffort: String = "",
    /** The provider's models could not be listed (no key, endpoint down…). */
    val error: String? = null
)

@Serializable
private data class ModelsResponse(val success: Boolean = false, val error: String? = null, val models: List<DshModel>? = null, val running: Boolean? = null)

@Serializable
data class DshTokenTotals(val uncached_input: Long = 0, val output: Long = 0, val cache_read: Long = 0, val cache_write: Long = 0)

@Serializable
data class DshContextUse(val tokens: Long = 0, val window: Long = 0)

/** One chat on disk (`GET /sessions`, works while dsh is stopped). */
@Serializable
data class DshSession(
    val id: String = "",
    val title: String = "",
    val custom_title: Boolean = false,
    val cwd: String = "",
    val created_at: Long = 0,
    val updated_at: Long = 0,
    val provider: String = "",
    val model: String = "",
    val reasoning_effort: String = "",
    val turns: Int = 0,
    val tokens: DshTokenTotals? = null,
    val context: DshContextUse? = null,
    val todos: JsonElement? = null,
    val plan_active: Boolean = false,
    val goal: JsonElement? = null,
    /** A subagent's chat: the chat that started it. */
    val parent_session: String = "",
    val origin: String = "",
    val archived: Boolean = false,
    val running: Boolean = false,
    val loaded: Boolean = false
)

@Serializable
private data class SessionsResponse(val success: Boolean = false, val error: String? = null, val sessions: List<DshSession> = emptyList())

/** A chat's events, or a page of them (`GET /transcript`). */
@Serializable
data class DshTranscriptPage(
    val session: String = "",
    val header: JsonObject? = null,
    val events: List<JsonObject> = emptyList(),
    /** Older events exist before [first_seq]. */
    val has_more: Boolean = false,
    val first_seq: Long = -1,
    val last_seq: Long = -1,
    val turns: Int = 0
)

@Serializable
private data class TranscriptResponse(val success: Boolean = false, val error: String? = null, val transcript: DshTranscriptPage? = null)

/** `GET /web`: browser access, dsh's login link opening a chat. */
@Serializable
data class DshWebLink(
    val success: Boolean = false,
    val web_enabled: Boolean = false,
    /** Browser access was just turned on while a reply runs: dsh restarts with it once idle (or now, which stops the reply). */
    val restart_required: Boolean = false,
    val url: String = "",
    val origin: String = "",
    val port: Int = 0,
    val error: String? = null
)

/**
 * A plugin manager answer (`/plugins/…`): dsh's own result, plus whether a restart is pending. [cached]: the list as it
 * was last read (dsh was not running; it is starting now and the live list follows).
 */
data class DshPluginsAnswer(val result: JsonElement, val restartPending: Boolean, val requestId: String?, val raw: JsonObject, val cached: Boolean = false)

/**
 * What dsh chats may do before they ask (the bridge's approvals.json): [default] for chats without their own mode,
 * [sessions] each chat's mode, [allow] the tools a chat's user allowed for the rest of that chat.
 * Modes: [ASK], [EDITS], [FULL].
 */
@Serializable
data class DshApprovals(
    val default: String = ASK,
    val sessions: Map<String, String> = emptyMap(),
    val allow: Map<String, List<String>> = emptyMap()
) {
    fun modeOf(sessionId: String?): String = sessionId?.let { sessions[it] } ?: default

    companion object {
        /** Asks before commands, file changes, web access and MCP tools (reads and searches run). */
        const val ASK = "ask"
        /** File changes run without asking; everything else that is not a read asks. */
        const val EDITS = "edits"
        /** Nothing asks. */
        const val FULL = "full"
        val MODES = listOf(ASK, EDITS, FULL)
    }
}

@Serializable
private data class ApprovalsResponse(val success: Boolean = false, val error: String? = null, val approvals: DshApprovals? = null)

/** One frame of the bridge's dsh event stream (see the bridge's pkg/dsh/handlers.go). */
sealed class DshSocketEvent {
    data object Opened : DshSocketEvent()
    /** `bridge_state`, `bridge_line` (one dsh notification or request) or `bridge_live` (typing, tool calls, plugin progress). */
    data class Frame(val frame: JsonObject) : DshSocketEvent()
    data class Closed(val error: String?, val disabled: Boolean = false, val outdated: Boolean = false) : DshSocketEvent()
}

/**
 * Talks to the bridge's `/api/dsh/` endpoints. The bridge runs one `dsh` (DeepSeek Harness, its SDK JSON-RPC app) for
 * every dsh chat: [rpc] calls one SDK method, [events] follows every notification and request it sends (plus live
 * typing), [reply] answers a question or an approval. Chats are read from disk by the bridge ([sessions],
 * [transcript]), so the list works before dsh starts.
 */
class DshBridgeClient(private val bridge: AgyBridgeService = AgyBridgeService.instance) {
    private val jsonType = "application/json".toMediaType()

    private fun base() = AuthPreferences.currentBridgeHttpUrl.trimEnd('/')
    private fun url(path: String) = base() + "/api/dsh" + path

    /** A cold dsh start can take a while on a phone (11–16 s, the bridge waits up to a few minutes). */
    private val client by lazy { bridge.client.newBuilder().readTimeout(300, TimeUnit.SECONDS).build() }

    private suspend fun execute(request: Request): String = withContext(Dispatchers.IO) {
        client.newCall(request).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) checkHttpError(resp.code, text)
            text
        }
    }

    private fun checkHttpError(code: Int, text: String) {
        val isJson = text.trimStart().let { it.startsWith("{") || it.startsWith("[") }
        if (code == 404 && !isJson) throw DshUnavailableException("This server has no DeepSeek Harness support yet. Update and restart the server.", outdated = true)
        if (code == 503 && text.contains("\"disabled\":true")) {
            throw DshUnavailableException("The server was started with DeepSeek Harness turned off. Restart it to use it.", disabled = true)
        }
        if (!isJson) error(text.trim().take(200).ifBlank { "HTTP $code" })
    }

    private fun get(path: String) = Request.Builder().url(url(path)).get().build()

    private fun post(path: String, body: JsonElement = JsonObject(emptyMap())) =
        Request.Builder().url(url(path)).post(DshJson.encodeToString(JsonElement.serializer(), body).toRequestBody(jsonType)).build()

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun answer(text: String): JsonObject = DshJson.parseToJsonElement(text).obj() ?: error("bad answer from the server")

    private fun checked(text: String, what: String): JsonObject {
        val o = answer(text)
        if (o.bool("success") != true) error(o.str("error")?.take(400) ?: what)
        return o
    }

    // ---- SDK (relayed)

    /** Calls one SDK method (`session/query`, `session/working-directory/set`…); its result (JsonNull when none). */
    suspend fun rpc(method: String, params: JsonElement? = null, timeoutMs: Long? = null): Result<JsonElement> = runCatching {
        val body = buildJsonObject {
            put("method", method)
            put("params", params ?: JsonObject(emptyMap()))
            timeoutMs?.let { put("timeout_ms", it) }
        }
        val o = answer(execute(post("/rpc", body)))
        if (o.bool("success") != true) {
            throw DshRpcException(
                o.str("error")?.take(400) ?: "DeepSeek Harness did not answer",
                code = o.long("code")?.toInt(),
                unavailable = o.bool("dsh_unavailable") == true,
                notInstalled = o.bool("not_installed") == true
            )
        }
        o["result"] ?: JsonNull
    }

    /** Answers a waiting request (question, approval) with [result]. */
    suspend fun reply(key: String, result: JsonElement): Result<Unit> = runCatching {
        checked(execute(post("/requests/$key/reply", buildJsonObject { put("result", result) })), L.agent.dshBridgeClient.deepseekHarnessDidNotTakeThe)
    }

    /** Requests waiting for an answer (questions, approvals), each `{key, method, params, session_id, seq}`. */
    suspend fun pendingRequests(): Result<List<JsonObject>> = runCatching {
        (checked(execute(get("/requests")), L.agent.dshBridgeClient.noRequests)["requests"] as? JsonArray).orEmpty().mapNotNull { it.obj() }
    }

    /**
     * dsh's events (every chat) from bridge sequence number [since] on (-1: only new ones). The flow ends when the
     * socket closes; the caller reconnects with the last sequence number it saw.
     */
    fun events(since: Long): Flow<DshSocketEvent> = callbackFlow {
        val wsUrl = url("/ws?since=$since").replaceFirst("http", "ws")
        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                trySend(DshSocketEvent.Opened)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching { DshJson.parseToJsonElement(text).obj() }.getOrNull()?.let { trySendBlocking(DshSocketEvent.Frame(it)) }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                // Reply to the peer's close so onClosed can finish the flow and trigger reconnect.
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                trySendBlocking(DshSocketEvent.Closed(null))
                close()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val body = runCatching { response?.peekBody(4096)?.string() }.getOrNull().orEmpty()
                trySend(
                    DshSocketEvent.Closed(
                        t.message ?: L.agent.dshBridgeClient.connectionFailed,
                        disabled = response?.code == 503 && body.contains("\"disabled\":true"),
                        outdated = response?.code == 404
                    )
                )
                close()
            }
        }
        val ws = bridge.wsClient.newWebSocket(Request.Builder().url(wsUrl).build(), listener)
        awaitClose { ws.close(1000, null) }
        // Bound decoded frames during replay or a slow page read. Backpressure the
        // socket reader instead of dropping deltas or accumulating tool output.
    }.buffer(8)

    // ---- process, install

    suspend fun status(): Result<DshStatus> = runCatching { DshJson.decodeFromString<DshStatus>(execute(get("/status"))) }

    suspend fun start(): Result<Unit> = runCatching { checked(execute(post("/start")), L.agent.dshBridgeClient.deepseekHarnessDidNotStart) }

    suspend fun restart(): Result<Unit> = runCatching { checked(execute(post("/restart")), L.agent.dshBridgeClient.deepseekHarnessDidNotRestart) }

    suspend fun stopProcess(): Result<Unit> = runCatching { checked(execute(post("/stop")), L.agent.dshBridgeClient.deepseekHarnessDidNotStop) }

    /** Inspects what uninstalling DeepSeek Harness will remove (runtime/packages and optional ~/.dsh + settings). */
    suspend fun uninstallInfo(): Result<ai.antigem.ui.agents.AgentUninstallInfo> = runCatching {
        val text = execute(get("/cli/uninstall-info"))
        val info = DshJson.decodeFromString<ai.antigem.ui.agents.AgentUninstallInfo>(text)
        if (info.success && !info.installed && info.reason.isBlank() && info.method.isBlank()) {
            error("The bridge is older than the app (no DeepSeek Harness uninstall info). Update the bridge.")
        }
        info
    }

    /** Starts installing ("install"), updating ("update") or removing ("remove" / "uninstall") dsh on the server. */
    suspend fun startCliJob(action: String, deleteData: Boolean = false): Result<DshCliJob> = runCatching {
        val body = if (action == "remove" || action == "uninstall") {
            buildJsonObject {
                put("delete_data", deleteData)
                put("delete_settings", deleteData)
            }
        } else JsonObject(emptyMap())
        val r = DshJson.decodeFromString<CliJobResponse>(execute(post("/cli/$action", body)))
        if (!r.success) error(r.error ?: "Could not start the $action")
        r.job ?: DshCliJob(kind = action, running = true)
    }

    suspend fun cliJob(): Result<DshCliJob?> = runCatching { DshJson.decodeFromString<CliJobResponse>(execute(get("/cli/job"))).job }

    // ---- settings

    suspend fun config(): Result<DshConfig> = runCatching {
        val r = DshJson.decodeFromString<ConfigResponse>(execute(get("/config")))
        if (!r.success) error(r.error ?: "no settings")
        r.config ?: DshConfig()
    }

    /**
     * Saves the fields in [patch] (provider, model, reasoning_effort, max_tokens, keys {ENV: value, "" deletes},
     * custom_providers (the whole list), mcp (the whole list), model_titles, idle_stop_minutes, web).
     */
    suspend fun saveConfig(patch: JsonObject): Result<DshConfigSaved> = runCatching {
        val r = DshJson.decodeFromString<ConfigResponse>(execute(post("/config", patch)))
        if (!r.success) error(r.error ?: "The server did not save the settings")
        DshConfigSaved(r.config ?: DshConfig(), r.restart_pending)
    }

    /** The endpoint's models and what each can do, with the editor's values ([provider] saved or not; blank [apiKey] = the saved one). */
    suspend fun fetchModels(provider: DshCustomProvider, apiKey: String = ""): Result<DshFetchModelsResponse> = runCatching {
        val body = providerBody(provider, apiKey, null)
        DshJson.decodeFromString<DshFetchModelsResponse>(execute(post("/providers/fetch-models", body)))
    }

    /** One short message through [provider] to [model] (blank: its first model). */
    suspend fun testProvider(provider: DshCustomProvider, apiKey: String = "", model: String = ""): Result<DshProviderTestResult> = runCatching {
        val r = DshJson.decodeFromString<ProviderTestResponse>(execute(post("/providers/test", providerBody(provider, apiKey, model))))
        r.result ?: error(r.error ?: "No answer")
    }

    private fun providerBody(provider: DshCustomProvider, apiKey: String, model: String?): JsonObject {
        val fields = DshJson.encodeToJsonElement(DshCustomProvider.serializer(), provider).obj().orEmpty()
        return JsonObject(fields + mapOf("api_key" to JsonPrimitive(apiKey.trim())) + (model?.let { mapOf("model" to JsonPrimitive(it)) } ?: emptyMap()))
    }

    /** Every provider's models (dsh must be running; [start] starts it first). */
    suspend fun models(start: Boolean = false): Result<List<DshModel>> = runCatching {
        val text = execute(get("/models" + if (start) "?start=1" else ""))
        // hundreds of models (OpenRouter alone has 400+): read off the main thread
        val r = withContext(Dispatchers.Default) { DshJson.decodeFromString<ModelsResponse>(text) }
        if (!r.success) error(r.error ?: "no models")
        r.models.orEmpty()
    }

    /** Switches one chat's model (a new chat is created by it). */
    suspend fun setModel(sessionId: String, provider: String, model: String, effort: String?): Result<Unit> = runCatching {
        checked(execute(post("/model", buildJsonObject {
            put("session_id", sessionId); put("provider", provider); put("model", model)
            effort?.takeIf { it.isNotBlank() }?.let { put("reasoning_effort", it) }
        })), L.agent.dshBridgeClient.couldNotSwitchTheModel)
    }

    /** Interrupt just this reply. Older bridges must never fall back to killing every session job. */
    suspend fun cancelTurn(sessionId: String): Result<Unit> = runCatching {
        checked(execute(post("/cancel-turn", buildJsonObject { put("session_id", sessionId) })),
            L.agent.dshBridgeClient.couldNotStop)
        Unit
    }

    /** Stop: the chat's turn and its shell jobs. */
    suspend fun cancel(sessionId: String): Result<JsonElement> = runCatching {
        checked(execute(post("/cancel", buildJsonObject { put("session_id", sessionId) })), L.agent.dshBridgeClient.couldNotStop)["result"] ?: JsonNull
    }

    internal suspend fun listJobs(sessionId: String): Result<List<JsonObject>> = runCatching {
        val reply = checked(execute(get("/jobs?session_id=${enc(sessionId)}")), "Could not read jobs")
        (reply["jobs"] as? JsonArray ?: error("Missing jobs")).mapNotNull { it.obj() }
    }

    suspend fun killJob(sessionId: String, jobId: String): Result<Unit> = runCatching {
        checked(execute(post("/kill-job", buildJsonObject { put("session_id", sessionId); put("job_id", jobId) })), L.agent.dshBridgeClient.couldNotStopTheCommand)
    }

    // ---- chats on disk

    suspend fun sessions(): Result<List<DshSession>> = runCatching {
        val text = execute(get("/sessions"))
        val r = withContext(Dispatchers.Default) { DshJson.decodeFromString<SessionsResponse>(text) }
        if (!r.success) error(r.error ?: "no chats")
        r.sessions
    }

    /**
     * The last [tail] turns ([beforeSeq]: older than that; [maxBytes] > 0: fewer when they are bigger than that, the
     * newest always), events after [afterSeq] (up to [maxBytes], if set), or the whole chat.
     */
    suspend fun transcript(sessionId: String, tail: Int = 0, beforeSeq: Long = -1, afterSeq: Long = -1, maxBytes: Int = 0, previews: Boolean = false, memory: Boolean = false): Result<DshTranscriptPage> = runCatching {
        val q = StringBuilder("/transcript?session=").append(enc(sessionId))
        if (memory) q.append("&memory=1")
        if (afterSeq >= 0) q.append("&after_seq=").append(afterSeq)
        else if (tail > 0) {
            q.append("&tail=").append(tail)
            if (beforeSeq >= 0) q.append("&before_seq=").append(beforeSeq)
        }
        if (maxBytes > 0) q.append("&max_bytes=").append(maxBytes)
        if (previews) q.append("&preview=1")
        val request = get(q.toString())
        val perfStart = if (ChatPerf.on) System.nanoTime() else 0L
        if (memory) {
            val page = client.memoryPage<TranscriptResponse>(request, DshJson)
            check(page.success) { page.error ?: "Could not read the chat" }
            return@runCatching checkNotNull(page.transcript)
        }
        val r = if (tail > 0 || afterSeq >= 0) withContext(Dispatchers.IO) {
            // Older pages read an existing log with the ordinary bridge timeout.
            val http = if (beforeSeq >= 0 && afterSeq < 0) bridge.client else client
            http.newCall(request).execute().use { response ->
                val headersAt = if (ChatPerf.on) System.nanoTime() else 0L
                if (!response.isSuccessful) checkHttpError(response.code, response.peekBody(4096).string())
                checkNotNull(response.body).readChatPage<TranscriptResponse>(DshJson) { bytes ->
                    if (ChatPerf.on) ChatPerf.net("dsh transcript tail=$tail before=$beforeSeq after=$afterSeq", bytes,
                        (headersAt - perfStart) / 1_000_000, (System.nanoTime() - headersAt) / 1_000_000)
                }
            }
        } else {
            val text = execute(request)
            withContext(Dispatchers.Default) { DshJson.decodeFromString<TranscriptResponse>(text) }
        }
        if (!r.success) error(r.error ?: "Could not read the chat")
        r.transcript ?: DshTranscriptPage(session = sessionId)
    }

    /** One event of a chat's log, whole (an opened card whose page carried a preview). */
    suspend fun event(sessionId: String, seq: Long): Result<JsonObject> = runCatching {
        val o = answer(execute(get("/event?session=" + enc(sessionId) + "&seq=" + seq)))
        if (o.bool("success") != true) error(o.str("error") ?: "no such event")
        o.o("event") ?: error("no such event")
    }

    /** Address of a picture sent in a chat (`sha256:<hex>` or the hex). */
    fun attachmentUrl(sha256: String): String = url("/attachment?sha256=" + enc(sha256.removePrefix("sha256:")))

    suspend fun renameSession(id: String, title: String): Result<Unit> = runCatching {
        checked(execute(post("/sessions/${enc(id)}/rename", buildJsonObject { put("title", title) })), L.agent.dshBridgeClient.couldNotRename)
    }

    suspend fun archiveSession(id: String, archived: Boolean): Result<Unit> = runCatching {
        checked(execute(post("/sessions/${enc(id)}/archive", buildJsonObject { put("archived", archived) })), L.agent.dshBridgeClient.couldNotArchive)
    }

    /** Deletes the chat and its subagents' chats. */
    suspend fun deleteSession(id: String): Result<Unit> = runCatching {
        checked(execute(post("/sessions/${enc(id)}/delete")), L.agent.dshBridgeClient.couldNotDeleteTheChat)
    }

    // ---- plugins (dsh's own plugin manager, in the running dsh)

    private fun pluginsAnswer(text: String, what: String): DshPluginsAnswer {
        val o = checked(text, what)
        return DshPluginsAnswer(o["result"] ?: JsonNull, o.bool("restart_pending") == true, o.str("request_id"), o, o.bool("cached") == true)
    }

    /** `{result:{bundles[], plugins[]}, managed[], unsupported[]}` (starts dsh when needed). */
    suspend fun plugins(): Result<DshPluginsAnswer> = runCatching { pluginsAnswer(execute(get("/plugins")), L.agent.dshBridgeClient.couldNotListThePlugins) }

    suspend fun inspectPlugin(spec: String): Result<DshPluginsAnswer> = runCatching {
        pluginsAnswer(execute(post("/plugins/inspect", buildJsonObject { put("spec", spec) })), L.agent.dshBridgeClient.couldNotReadThePlugin)
    }

    /** Installs [spec] (npm name, GitHub repo, URL); progress comes live as `plugin` items of the event stream under [requestId]. */
    suspend fun installPlugin(spec: String, requestId: String, approvedBuilds: List<String> = emptyList()): Result<DshPluginsAnswer> = runCatching {
        pluginsAnswer(execute(post("/plugins/install", buildJsonObject {
            put("spec", spec); put("request_id", requestId)
            if (approvedBuilds.isNotEmpty()) put("approved_builds", JsonArray(approvedBuilds.map { JsonPrimitive(it) }))
        })), L.agent.dshBridgeClient.couldNotInstallThePlugin)
    }

    suspend fun cancelPluginInstall(requestId: String): Result<DshPluginsAnswer> = runCatching {
        pluginsAnswer(execute(post("/plugins/cancel", buildJsonObject { put("request_id", requestId) })), L.agent.dshBridgeClient.couldNotCancel)
    }

    suspend fun setBundleEnabled(name: String, enabled: Boolean): Result<DshPluginsAnswer> = runCatching {
        pluginsAnswer(execute(post("/plugins/bundle", buildJsonObject { put("name", name); put("enabled", enabled) })), L.agent.dshBridgeClient.couldNotSwitchTheBundle)
    }

    suspend fun setPluginEnabled(id: String, enabled: Boolean): Result<DshPluginsAnswer> = runCatching {
        pluginsAnswer(execute(post("/plugins/plugin", buildJsonObject { put("id", id); put("enabled", enabled) })), L.agent.dshBridgeClient.couldNotSwitchThePlugin)
    }

    suspend fun updatePlugin(name: String, version: String, requestId: String): Result<DshPluginsAnswer> = runCatching {
        pluginsAnswer(execute(post("/plugins/update", buildJsonObject {
            put("name", name); put("version", version); put("request_id", requestId)
        })), L.agent.dshBridgeClient.couldNotUpdateThePlugin)
    }

    suspend fun removePlugin(name: String): Result<DshPluginsAnswer> = runCatching {
        pluginsAnswer(execute(post("/plugins/remove", buildJsonObject { put("name", name) })), L.agent.dshBridgeClient.couldNotRemoveThePlugin)
    }

    suspend fun pluginVersions(name: String): Result<DshPluginsAnswer> = runCatching {
        pluginsAnswer(execute(get("/plugins/versions?name=" + enc(name))), L.agent.dshBridgeClient.couldNotListTheVersions)
    }

    // ---- approvals

    suspend fun approvals(): Result<DshApprovals> = runCatching { approvalsOf(execute(get("/approvals"))) }

    /**
     * Changes what chats may do before they ask: [default] for new chats, [mode] of chat [sessionId], [allowTool]: a tool
     * that chat may run from now on without asking.
     */
    suspend fun setApprovals(sessionId: String? = null, mode: String? = null, default: String? = null, allowTool: String? = null): Result<DshApprovals> = runCatching {
        approvalsOf(execute(post("/approvals", buildJsonObject {
            sessionId?.let { put("session_id", it) }
            mode?.let { put("mode", it) }
            default?.let { put("default", it) }
            allowTool?.let { put("allow_tool", it) }
        })))
    }

    private fun approvalsOf(text: String): DshApprovals {
        val r = DshJson.decodeFromString<ApprovalsResponse>(text)
        if (!r.success) error(r.error ?: "the server did not answer")
        return r.approvals ?: DshApprovals()
    }

    // ---- browser access

    /** dsh's login link for the browser, opening chat [sessionId] (null: none). Never throws for "off": see [DshWebLink.web_enabled]. */
    suspend fun webLink(sessionId: String?): Result<DshWebLink> = runCatching {
        DshJson.decodeFromString<DshWebLink>(execute(get("/web" + (sessionId?.let { "?session=" + enc(it) } ?: ""))))
    }

    // ---- files

    /** Saves a file on the server (the bridge's `/api/upload`: `<project>/.gemini/attachments`); its path there. */
    suspend fun upload(fileName: String, base64: String, projectPath: String): Result<String> = runCatching {
        val body = buildJsonObject {
            put("filename", JsonPrimitive(fileName))
            put("base64Data", JsonPrimitive(base64))
            if (projectPath.isNotBlank()) put("projectPath", JsonPrimitive(projectPath))
        }
        val req = Request.Builder().url(base() + "/api/upload")
            .post(DshJson.encodeToString(JsonElement.serializer(), body).toRequestBody(jsonType)).build()
        DshJson.parseToJsonElement(execute(req)).obj().str("path") ?: error("the server did not save the file")
    }
}
