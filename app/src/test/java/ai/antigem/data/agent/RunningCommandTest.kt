package ai.antigem.data.agent

import ai.antigem.data.agent.agy.AgyCommands
import ai.antigem.data.agent.codex.CodexTranscript
import ai.antigem.data.agent.dsh.DshCommands
import ai.antigem.domain.model.AgentKind
import exa.language_server_pb.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RunningCommandTest {
    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

    @Test fun visibilityChangesWithoutAnotherServerEvent() = runTest {
        val command = RunningCommand(AgentKind.DSH, "chat", "job", "sleep", 1_000L, true)
        val rows = flowOf(listOf(command)).afterCommandDelay { currentTime + 1_000L }.toList()
        assertEquals(listOf(emptyList(), listOf(command)), rows)
        assertEquals(5_000L, currentTime)
    }

    @Test fun agyTaskSurvivesPagingAndLateListCannotUndoExit() {
        val live = AgyCommands()
        live.select("a")
        val task = TaskSnapshot(task_id = "task-3", tool_name = "run_command", step_index = 7,
            start_time = Timestamp(seconds = 10))
        val page = AgentStateUpdate(conversation_id = "a", main_trajectory_update = TrajectoryUpdate(
            steps_update = StepsUpdate(indices = listOf(990), steps = listOf(Step()), total_length = 991)))
        val token = requireNotNull(live.accept("a", page, true))
        live.snapshot("a", token, listOf(task, task.copy(task_id = "other", tool_name = "subagent")))
        assertEquals(10_000L, live.commands.value.single().startedAtMs)
        val pending = requireNotNull(live.accept("a", page, true))
        assertEquals("task-3", live.commands.value.single().id)
        live.accept("a", page.copy(background_tasks_update = BackgroundTasksUpdate(total_length = 0)), false)
        live.snapshot("a", pending, listOf(task))
        assertTrue(live.commands.value.isEmpty())
    }

    @Test fun agyDetachmentKeepsOneCommandAndAbsoluteStep() {
        val live = AgyCommands()
        live.select("a")
        val step = Step(type = CortexStepType.CORTEX_STEP_TYPE_RUN_COMMAND,
            status = CortexStepStatus.CORTEX_STEP_STATUS_RUNNING,
            metadata = CortexStepMetadata(started_at = Timestamp(seconds = 3)),
            run_command = CortexStepRunCommand(command_line = "npm run dev"))
        val frame = AgentStateUpdate(conversation_id = "a", status = CascadeRunStatus.CASCADE_RUN_STATUS_RUNNING,
            main_trajectory_update = TrajectoryUpdate(steps_update =
                StepsUpdate(indices = listOf(587), steps = listOf(step), total_length = 588)))
        live.accept("a", frame, true)
        assertEquals(587, live.commands.value.single().stepIndex)
        val task = TaskSnapshot(task_id = "one", tool_name = "run_command", step_index = 587)
        val finished = step.copy(status = CortexStepStatus.CORTEX_STEP_STATUS_DONE)
        live.accept("a", frame.copy(main_trajectory_update = TrajectoryUpdate(steps_update =
            StepsUpdate(indices = listOf(587), steps = listOf(finished), total_length = 588)),
            background_tasks_update = BackgroundTasksUpdate(
            indices = listOf(0), total_length = 1, background_tasks = listOf(BackgroundTask(task_snapshot = task)))), false)
        val detached = live.commands.value.single()
        assertTrue(detached.isBackground)
        assertEquals(3_000L, detached.startedAtMs)
        assertEquals(RunningCommandKillScope.NONE, detached.killScope)
    }

    @Test fun dshSettlementWinsOverInFlightSnapshot() = runTest {
        val live = DshCommands()
        live.select("a")
        val job = json("""{"jobId":"j","label":"sleep"}""")
        live.event("a", "job/registered", job, 100L)
        live.event("a", "turn/end", null, null)
        assertTrue(live.commands.value.single().isBackground)
        live.refresh("a", { false }) {
            live.event("a", "job/settled", job, 200L)
            listOf(json("""{"id":"j","label":"sleep"}"""))
        }
        assertTrue(live.commands.value.isEmpty())
        live.select("b")
        live.event("a", "job/registered", job, 300L)
        assertTrue(live.commands.value.isEmpty())
    }

    @Test fun codexInterruptedTurnDoesNotReviveOnHistoryLoad() {
        val chat = CodexTranscript("thread")
        val item = """{"id":"c","type":"commandExecution","command":"sleep 30","status":"inProgress"}"""
        val turn = json("""{"id":"t","status":"inProgress","items":[$item]}""")
        chat.loadHistory(listOf(turn), active = true)
        val first = chat.runningCommands(emptySet()).single()
        assertTrue(chat.runningCommands(setOf("c")).isEmpty())
        chat.loadHistory(listOf(turn), active = true)
        assertEquals(first, chat.runningCommands(emptySet()).single())
        chat.loadHistory(listOf(turn), active = false)
        assertTrue(chat.runningCommands(emptySet()).isEmpty())
    }
}
