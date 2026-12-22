package ai.antigem.data.agent

import ai.antigem.data.agent.opencode.bool
import ai.antigem.data.agent.opencode.long
import ai.antigem.data.agent.opencode.obj
import ai.antigem.data.agent.opencode.str
import ai.antigem.domain.model.AgentKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/** Subscribe only while a consumer is interested in this chat. A page reload never resubscribes. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
internal fun AgentChatBackend.bridgeCommands(
    scope: CoroutineScope,
    watch: (String) -> Flow<List<RunningCommand>>,
) = currentConversation.map { it?.takeIf { c -> c.agent == kind && !c.readOnly }?.id }
    .distinctUntilChanged().flatMapLatest { id ->
        if (id.isNullOrBlank()) flowOf(emptyList<RunningCommand>())
        else combine(watch(id).onStart { emit(emptyList()) }, queueTurn) { rows, turn ->
            rows.map { row ->
                if (row.isBackground || row.state != CommandState.RUNNING || turn == null || turn.chat != id) row
                else row.copy(turnId = turn.id, killScope = RunningCommandKillScope.TURN)
            }
        }
    }.stateIn(scope, SharingStarted.WhileSubscribed(0, 0), emptyList())

/** Each line is the entire active set for this session. Cancel the HTTP call on a chat switch. */
internal fun watchBridgeCommands(
    http: OkHttpClient, endpoint: String, agent: AgentKind, chat: String,
): Flow<List<RunningCommand>> = callbackFlow<List<RunningCommand>> {
    val url = endpoint.toHttpUrl().newBuilder().addQueryParameter("session_id", chat).build()
    val call = http.newCall(Request.Builder().url(url).build())
    launch(Dispatchers.IO) {
        try {
            call.execute().use { response ->
                if (response.code == 404 || response.code == 400) {
                    close()
                    return@launch
                }
                if (!response.isSuccessful) throw IOException("Command stream HTTP ${response.code}")
                val source = response.body?.source() ?: throw IOException("Missing command stream")
                while (isActive) {
                    val line = source.readUtf8Line() ?: throw IOException("Command stream ended")
                    if (line.isBlank()) continue
                    val rows = Json.parseToJsonElement(line).jsonArray.mapNotNull { item ->
                        val data = item.obj()
                        val tool = data.str("call") ?: return@mapNotNull null
                        val task = data.str("task")
                        RunningCommand(
                            agent, chat, task ?: tool, data.str("label") ?: tool,
                            data.long("started") ?: return@mapNotNull null, task != null, toolCallId = tool,
                            state = if (data.bool("uncertain") == true) CommandState.UNCONFIRMED else CommandState.RUNNING,
                            startTimeEstimated = true
                        )
                    }
                    trySend(rows)
                }
            }
        } catch (e: Exception) {
            close(e)
        }
    }
    awaitClose { call.cancel() }
}.conflate().retryWhen { _, attempt ->
    // A disconnected snapshot can't authorize a stop. Reconnect with a fresh snapshot.
    emit(emptyList())
    delay(1_000L shl attempt.coerceAtMost(4).toInt())
    true
}
