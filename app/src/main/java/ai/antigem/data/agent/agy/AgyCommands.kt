package ai.antigem.data.agent.agy

import ai.antigem.data.agent.CommandState
import ai.antigem.data.agent.RunningCommand
import ai.antigem.data.agent.RunningCommandKillScope
import ai.antigem.domain.model.AgentKind
import exa.language_server_pb.AgentStateUpdate
import exa.language_server_pb.CascadeRunStatus
import exa.language_server_pb.CortexStepStatus
import exa.language_server_pb.CortexStepType
import exa.language_server_pb.Step
import exa.language_server_pb.TaskSnapshot
import exa.language_server_pb.Timestamp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Lives across trajectory resets. The task list's slot numbers are unrelated to trajectory step indices. */
internal class AgyCommands {
    private val current = MutableStateFlow<List<RunningCommand>>(emptyList())
    val commands = current.asStateFlow()
    private var chat: String? = null
    private var revision = 0L
    private val foreground = mutableMapOf<Int, RunningCommand>()
    private val background = mutableMapOf<String, RunningCommand>()
    private val slots = mutableMapOf<Int, String>()

    @Synchronized fun select(id: String?) {
        if (chat == id) return
        chat = id
        revision++
        foreground.clear()
        background.clear()
        slots.clear()
        current.value = emptyList()
    }

    @Synchronized fun disconnected(id: String) {
        if (id != chat) return
        revision++
        slots.clear()
        for (entry in foreground.entries) entry.setValue(entry.value.copy(state = CommandState.UNCONFIRMED))
        for (entry in background.entries) entry.setValue(entry.value.copy(state = CommandState.UNCONFIRMED))
        publish()
    }

    /** Return a token if the caller should fetch a fresh list. A later push supersedes that request. */
    @Synchronized fun accept(id: String, update: AgentStateUpdate, initial: Boolean): Long? {
        if (chat != id || (update.conversation_id.isNotBlank() && update.conversation_id != id)) return null
        if (initial) {
            revision++
            slots.clear()
        }
        if (update.fully_idle) {
            revision++
            foreground.clear()
            background.clear()
            slots.clear()
            publish()
            return null
        }
        val running = update.status == CascadeRunStatus.CASCADE_RUN_STATUS_RUNNING
        val steps = update.main_trajectory_update?.steps_update
        var refresh = initial
        val previousSteps = if (update.background_tasks_update == null) emptyMap() else foreground.toMap()
        if (!running) foreground.clear()
        if (running && steps != null) {
            // An initial page may omit an older call. Only a step update or the end of
            // the run settles that call. Never treat the history boundary as an exit.
            if (steps.total_length > 0) foreground.keys.removeAll { it >= steps.total_length }
            steps.steps.forEachIndexed { i, step ->
                val index = steps.indices.getOrNull(i) ?: i
                val old = foreground[index]
                if (step.status != CortexStepStatus.CORTEX_STEP_STATUS_RUNNING || !step.isCommand() ||
                    !step.task_details?.id.isNullOrBlank()) {
                    foreground.remove(index)
                    if (!initial && !step.task_details?.id.isNullOrBlank() && step.isCommand()) refresh = true
                } else {
                    val meta = step.metadata
                    val key = step.run_command?.command_id.orEmpty().ifBlank {
                        meta?.tool_call?.id.orEmpty().ifBlank { "${update.trajectory_id}:$index" }
                    }
                    val start = meta?.started_at.ms()
                    foreground[index] = RunningCommand(
                        AgentKind.AGY, id, key, step.label().ifBlank { "run_command" },
                        start ?: old?.takeIf { it.id == key }?.startedAtMs ?: System.currentTimeMillis(),
                        false, RunningCommandKillScope.COMMAND, toolCallId = meta?.tool_call?.id,
                        stepIndex = index, startTimeEstimated = start == null
                    )
                }
            }
        }
        update.background_tasks_update?.let { delta ->
            revision++
            val full = delta.background_tasks.size == delta.total_length
            if (full) slots.clear()
            slots.keys.removeAll { it >= delta.total_length }
            val incoming = mutableMapOf<String, RunningCommand>()
            delta.background_tasks.forEachIndexed { i, row ->
                val slot = delta.indices.getOrNull(i) ?: i
                val task = row.task_snapshot
                slots[slot] = task?.task_id.orEmpty()
                if (task != null) {
                    task.command(id, row.step, previousSteps[task.step_index])?.let { incoming[it.id] = it }
                }
            }
            if (slots.size == delta.total_length) {
                background.keys.retainAll(slots.values.toSet())
                refresh = false
            } else {
                // A unary list doesn't promise the same order as the stream.
                refresh = true
            }
            background.putAll(incoming)
        }
        publish()
        if (!refresh) return null
        revision++
        return revision
    }

    @Synchronized fun snapshot(id: String, token: Long, tasks: List<TaskSnapshot>) {
        if (id != chat || token != revision) return
        val next = tasks.mapNotNull { it.command(id, null) }
        background.clear()
        for (command in next) background[command.id] = command
        publish()
    }

    private fun publish() {
        for (job in background.values) job.stepIndex?.let { foreground.remove(it) }
        current.value = (foreground.values + background.values).sortedBy { it.startedAtMs }
    }

    private fun TaskSnapshot.command(chatId: String, step: Step?, handoff: RunningCommand? = null): RunningCommand? {
        if (task_id.isBlank() || (tool_name.lowercase() !in shellTools && step?.isCommand() != true)) return null
        val previous = background[task_id] ?: foreground[step_index] ?: handoff
        val start = previous?.takeUnless { it.startTimeEstimated }?.startedAtMs
            ?: step?.metadata?.started_at.ms() ?: start_time.ms()
        return RunningCommand(
            AgentKind.AGY, chatId, task_id,
            step?.label().orEmpty().ifBlank { previous?.command ?: tool_summary.ifBlank { description.ifBlank { tool_name } } },
            start ?: previous?.startedAtMs ?: System.currentTimeMillis(), true,
            stepIndex = step_index, toolCallId = previous?.toolCallId ?: step?.metadata?.tool_call?.id,
            startTimeEstimated = start == null && previous?.startTimeEstimated != false
        )
    }

    private val shellTools = setOf("run_command", "bash", "terminal", "shell_exec")
    private fun Step.isCommand() = run_command != null || type == CortexStepType.CORTEX_STEP_TYPE_RUN_COMMAND ||
        metadata?.tool_call?.name.orEmpty().lowercase() in shellTools
    private fun Step.label() = run_command?.command_line.orEmpty()
        .ifBlank { run_command?.proposed_command_line.orEmpty() }
        .ifBlank { run_command?.command.orEmpty() }
        .ifBlank { metadata?.tool_summary.orEmpty() }
    private fun Timestamp?.ms() = this?.let { it.seconds * 1000L + it.nanos / 1_000_000L }?.takeIf { it > 0 }
}
