package ai.antigem.data.agent

import ai.antigem.domain.model.AgentKind
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.transformLatest

enum class RunningCommandKillScope { COMMAND, TURN, NONE }
enum class CommandState { RUNNING, STOPPING, UNCONFIRMED }

/** IDs belong to the agent and conversation. A turn interrupt must also match [turnId]. */
data class RunningCommand(
    val agent: AgentKind,
    val conversationId: String,
    val id: String,
    val command: String,
    val startedAtMs: Long,
    val isBackground: Boolean,
    val killScope: RunningCommandKillScope = RunningCommandKillScope.NONE,
    val turnId: String? = null,
    val toolCallId: String? = null,
    val stepIndex: Int? = null,
    val state: CommandState = CommandState.RUNNING,
    val startTimeEstimated: Boolean = false,
)

internal val noCommands: StateFlow<List<RunningCommand>> = MutableStateFlow(emptyList())

internal fun AgentChatBackend.canStop(command: RunningCommand, scope: RunningCommandKillScope): Boolean {
    val chat = currentConversation.value ?: return false
    return !chat.readOnly && chat.agent == kind && command.agent == kind && chat.id == command.conversationId &&
        command.state == CommandState.RUNNING && command.killScope == scope && command in runningCommands.value
}

/** Wake only at the next visibility boundary. A new snapshot cancels the previous delay. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
internal fun Flow<List<RunningCommand>>.afterCommandDelay(
    now: () -> Long = System::currentTimeMillis,
): Flow<List<RunningCommand>> = transformLatest { commands ->
    while (true) {
        val time = now()
        val (visible, pending) = commands.partition { time - it.startedAtMs >= 5_000L }
        emit(visible)
        val next = pending.minOfOrNull { it.startedAtMs } ?: break
        delay((next + 5_000L - time).coerceAtLeast(1L))
    }
}.distinctUntilChanged()
