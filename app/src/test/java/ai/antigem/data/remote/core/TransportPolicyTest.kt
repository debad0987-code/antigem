package ai.antigem.data.remote.core

import ai.antigem.data.remote.core.hubws.HubBindings
import ai.antigem.data.remote.core.hubws.HubWebSocket
import ai.antigem.data.remote.inspector.NetworkInspectorInterceptor
import ai.antigem.data.remote.inspector.NetworkInspectorManager
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class TransportPolicyTest {
    @Test fun androidBudgetsAndFraming() {
        val local = TransportPolicy.bridge(false).build()
        assertEquals(5000, local.connectTimeoutMillis)
        assertEquals(30000, local.readTimeoutMillis)
        assertTrue(local.retryOnConnectionFailure)
        assertFalse(local.followRedirects)
        assertSame(LocalDirectProxySelector, local.proxySelector)
        val localHub = TransportPolicy.hub(tls = false, remote = false).build()
        assertEquals(30000, localHub.pingIntervalMillis)
        assertEquals(0, localHub.readTimeoutMillis)
        val remote = TransportPolicy.hub(tls = true, remote = true).build()
        assertEquals(256, remote.dispatcher.maxRequestsPerHost)
        assertEquals(25000, remote.pingIntervalMillis)
        assertEquals(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1), remote.protocols)
        assertEquals(500, TransportPolicy.fast(false).build().connectTimeoutMillis)
        assertEquals(1000, TransportPolicy.monitor(false).build().pingIntervalMillis)
        assertEquals("ws://localhost/ws?hub_csrf=1", BridgeProtocol.wsEndpoint("ws://localhost/ws?old=1", true))
        assertEquals("x-agabcdef123456_9qx", BridgeProtocol.framedHeader("abcdef123456"))
    }

    @Test fun hubReadsCurrentCredentialsOnEachCallAndPreservesPcCompatibility() {
        val bindings = object : HubBindings {
            override val userAgent = "fixture"
            override val framedHeader = BridgeProtocol.framedHeader("abcdef123456")
            override var standardCsrf = false
            var token = "first"
            override fun csrf() = token
        }
        val socket = HubWebSocket("http://127.0.0.1", TransportPolicy.monitor(false).build(), bindings)
        fun headers() = Json.parseToJsonElement(socket.startFrame("id", "/test", false, "{}", emptyMap(), null))
            .jsonObject.getValue("headers").jsonObject
        assertEquals("first", headers().getValue(bindings.framedHeader).jsonArray.single().jsonPrimitive.content)
        assertFalse(headers().containsKey("x-codeium-csrf-token"))
        bindings.standardCsrf = true
        bindings.token = "next"
        assertEquals("next", headers().getValue("x-codeium-csrf-token").jsonArray.single().jsonPrimitive.content)
        socket.close()
    }

    @Test fun optInInspectorOmitsFramedNameEdgeHeaderCookiesAndQuery() {
        val inspector = NetworkInspectorManager
        val original = inspector.isEnabled
        try {
            inspector.isEnabled = false
            val http = TransportPolicy.bridge(false).addInterceptor(NetworkInspectorInterceptor())
                .addInterceptor {
                    Response.Builder().request(it.request()).protocol(Protocol.HTTP_1_1).code(200)
                        .message("fixture").body("synthetic".toResponseBody()).build()
                }.build()
            val request = Request.Builder().url("http://localhost/api/status?token=synthetic")
                .header("x-agsynthetic123_9qx", "true").header("Custom-Edge", "synthetic")
                .header("Cookie", "synthetic").header("Authorization", "synthetic").build()
            val before = inspector.logs.value.size
            http.newCall(request).execute().use { it.body?.string() }
            assertEquals(before, inspector.logs.value.size)
            inspector.isEnabled = true
            http.newCall(request).execute().use { it.body?.string() }
            val record = inspector.logs.value.first()
            assertEquals("/api/status", record.path)
            assertFalse(record.toString().contains("synthetic"))
        } finally {
            inspector.clearLogs()
            inspector.isEnabled = original
        }
    }
}
