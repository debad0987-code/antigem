package ai.antigem.data.remote.core

import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Protocol
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.TimeUnit.MINUTES
import java.util.concurrent.TimeUnit.SECONDS

/** Construct once per owner. Auth and inspection belong to the platform composition root. */
internal object TransportPolicy {
    private fun base() = OkHttpClient.Builder().proxySelector(LocalDirectProxySelector)
        .followRedirects(false).followSslRedirects(false)

    fun bridge(remote: Boolean) = base()
        .connectTimeout(if (remote) 12 else 5, SECONDS)
        .readTimeout(if (remote) 60 else 30, SECONDS)
        .writeTimeout(if (remote) 60 else 30, SECONDS)
        .retryOnConnectionFailure(true)

    fun fast(remote: Boolean) = base()
        .connectTimeout(if (remote) 8000 else 500, MILLISECONDS)
        .readTimeout(if (remote) 10000 else 1000, MILLISECONDS)
        .writeTimeout(if (remote) 10000 else 1000, MILLISECONDS)
        .retryOnConnectionFailure(false)

    fun monitor(remote: Boolean) = base()
        .connectTimeout(if (remote) 10000 else 1000, MILLISECONDS)
        .readTimeout(0, MILLISECONDS)
        .writeTimeout(if (remote) 10 else 3, SECONDS)
        .pingInterval(if (remote) 15 else 1, SECONDS)
        .retryOnConnectionFailure(false)

    fun hub(tls: Boolean, remote: Boolean) = base()
        .dispatcher(Dispatcher().apply { maxRequests = 256; maxRequestsPerHost = 256 })
        .connectionPool(ConnectionPool(32, 5, MINUTES))
        .protocols(if (tls) listOf(Protocol.HTTP_2, Protocol.HTTP_1_1) else listOf(Protocol.H2_PRIOR_KNOWLEDGE))
        // The hub socket is shared across chats and independent of the bridge
        // monitor. Detect a dead peer even on loopback, without timing out a tool.
        .pingInterval(if (remote) 25 else 30, SECONDS)
        .connectTimeout(15, SECONDS)
        .readTimeout(0, MILLISECONDS)
        .writeTimeout(30, SECONDS)
        .retryOnConnectionFailure(true)
}
