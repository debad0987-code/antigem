package ai.antigem.data.agent.dsh

import ai.antigem.data.agent.CommandState
import ai.antigem.data.agent.RunningCommand
import ai.antigem.data.agent.RunningCommandKillScope
import ai.antigem.data.agent.opencode.long
import ai.antigem.data.agent.opencode.o
import ai.antigem.data.agent.opencode.str
import ai.antigem.domain.model.AgentKind
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonObject

/** Updated on the backend worker. History pages and live argument deltas never enter this reducer. */
internal class DshCommands {
    private val current = MutableStateFlow<List<RunningCommand>>(emptyList())
    val commands = current.asStateFlow()
    private var revision = 0L
    private var chat: String? = null

    fun select(id: String?) {
        chat = id
        revision++
        current.value = emptyList()
    }

    fun disconnected() {
        revision++
        current.value = current.value.map { it.copy(state = CommandState.UNCONFIRMED) }
    }

    suspend fun refresh(id: String, busy: () -> Boolean, load: suspend () -> List<JsonObject>?) {
        if (chat != id) return
        val version = ++revision
        val rows = load() ?: return
        currentCoroutineContext().ensureActive()
        if (version != revision || chat != id) return
        val existing = current.value.associateBy { it.id }
        current.value = rows.mapNotNull { row ->
            val job = row.str("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val old = existing[job]
            val start = row.long("startedAt")?.takeIf { it > 0 }
            RunningCommand(
                AgentKind.DSH, id, job, row.str("label")?.takeIf { it.isNotBlank() } ?: old?.command ?: job,
                start ?: old?.startedAtMs ?: System.currentTimeMillis(), old?.isBackground == true || !busy(),
                RunningCommandKillScope.COMMAND, toolCallId = row.str("callId") ?: old?.toolCallId,
                state = if (row.str("status") == "stopping") CommandState.STOPPING else CommandState.RUNNING,
                startTimeEstimated = start == null && old?.startTimeEstimated != false
            )
        }.sortedBy { it.startedAtMs }
    }

    fun event(id: String, type: String, data: JsonObject?, time: Long?) {
        if (id != chat) return
        when (type) {
            "job/registered" -> {
                val job = data.str("jobId")?.takeIf { it.isNotBlank() } ?: return
                if (current.value.any { it.id == job }) return
                val tool = data.o("toolCall")
                val label = tool.o("arguments").str("command") ?: data.str("label") ?: job
                val start = data.long("startedAt")?.takeIf { it > 0 }
                revision++
                current.value += RunningCommand(
                    AgentKind.DSH, id, job, label, start ?: time?.takeIf { it > 0 } ?: System.currentTimeMillis(),
                    false, RunningCommandKillScope.COMMAND, toolCallId = tool.str("callId") ?: data.str("callId"),
                    startTimeEstimated = start == null
                )
            }
            "job/settled" -> {
                revision++
                current.value = current.value.filterNot { it.id == data.str("jobId") }
            }
            "turn/end", "tool/result" -> {
                val call = data.o("message").str("toolCallId") ?: data.str("callId")
                current.value = current.value.map {
                    if (type == "turn/end" || (call != null && it.toolCallId == call)) it.copy(isBackground = true) else it
                }
            }
        }
    }
}
