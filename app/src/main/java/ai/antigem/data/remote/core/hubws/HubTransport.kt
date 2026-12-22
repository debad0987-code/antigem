package ai.antigem.data.remote.core.hubws

import ai.antigem.data.remote.core.AgyOkHttpClient
import ai.antigem.data.preferences.AuthPreferences
import ai.antigem.data.remote.inspector.NetworkInspectorManager
import ai.antigem.data.remote.inspector.NetworkLogEntry
import com.squareup.wire.GrpcStatus
import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.squareup.wire.GrpcClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient

/**
 * Which transport the app uses to talk to the Antigravity hub: gRPC over HTTP/2 (the default, what it always used), or
 * the hub's WebSocket (`/connect-websocket`, what the hub's own web UI uses since agy 1.5.19). Google may drop the HTTP
 * gRPC routes one day; then the user turns the WebSocket on (Settings → Antigravity → Account & CLI → WebSocket
 * connection). Nothing switches by itself.
 *
 * The choice is read once, when AgyLanguageService is created: the setting restarts the app to apply it.
 */
object HubTransport {
    private const val TAG = "HubTransport"
    private const val PREFS = "agy_hub_transport"
    private const val KEY_MODE = "mode"

    enum class Mode(val key: String) {
        HTTP2("http2"), WEBSOCKET("websocket");
        // anything else (nothing saved, or an older "auto") is gRPC
        companion object { fun of(key: String?): Mode = if (key == WEBSOCKET.key) WEBSOCKET else HTTP2 }
    }

    private var prefs: SharedPreferences? = null

    private val _mode = MutableStateFlow(Mode.HTTP2)
    /** The saved choice (the one in use: it is only saved when the app restarts for it). */
    val mode: StateFlow<Mode> = _mode.asStateFlow()

    fun init(context: Context) {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        _mode.value = Mode.of(p.getString(KEY_MODE, null))
    }

    /** Saves [newMode] (synchronously: the app restarts right after). It is used from the next start. */
    fun setMode(newMode: Mode) {
        _mode.value = newMode
        prefs?.edit()?.putString(KEY_MODE, newMode.key)?.commit()
        Log.i(TAG, "mode: ${newMode.key}")
    }

    /** The client AgyLanguageService uses for [hubUrl] ("http://127.0.0.1:1239"). */
    fun grpcClient(hubUrl: String): GrpcClient = when (_mode.value) {
        Mode.HTTP2 -> GrpcClient.Builder().client(AgyOkHttpClient.client).baseUrl(hubUrl).build()
        Mode.WEBSOCKET -> WebSocketGrpcClient(HubWebSocket(hubUrl, wsClient(), AndroidHubBindings))
    }

    /**
     * The WebSocket's client: the same proxy selector, timeouts, pool and ping interval as gRPC, without
     * its interceptors (they are for HTTP calls; the edge header is set on the upgrade, the token inside each call).
     */
    private fun wsClient(): OkHttpClient = AgyOkHttpClient.client.newBuilder().apply {
        interceptors().clear()
        networkInterceptors().clear()
    }.build()
}

private object AndroidHubBindings : HubBindings {
    override val userAgent = "antiGem-Android-Native"
    override val framedHeader get() = AuthPreferences.currentFramedHeader
    override val standardCsrf get() = AuthPreferences.pcOverride != null
    override fun csrf() = AgyOkHttpClient.resolveCsrfToken()
    override fun edgeHeader() = AuthPreferences.edgeHeader()

    override fun inspectStart(url: String, id: String, procedure: String, stream: Boolean, now: Long) {
        if (!NetworkInspectorManager.isEnabled) return
        runCatching {
            NetworkInspectorManager.recordStart(
                NetworkLogEntry(
                    id = id, timestamp = now, url = url + procedure, path = procedure, method = "WS",
                    protocol = "WebSocket", serviceType = "AGY Daemon (WebSocket)", startTimeMs = now, isStreaming = stream,
                    requestHeaders = mapOf("Content-Type" to if (stream) "application/connect+json" else "application/json"),
                ),
            )
        }
    }

    override fun inspectEnd(id: String, startedAt: Long, statusCode: Int, status: GrpcStatus, failed: Boolean) {
        if (!NetworkInspectorManager.isEnabled) return
        runCatching {
            val ms = System.currentTimeMillis() - startedAt
            if (failed && status != GrpcStatus.OK) NetworkInspectorManager.recordError(id, status.code.toString(), ms)
            else NetworkInspectorManager.recordComplete(id, statusCode, status.code.toString(), ms)
        }
    }

}
