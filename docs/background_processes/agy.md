# Antigravity (`AGY`) — Running & Background Command Detection

## Implemented backend

[AgyCommands](../../app/src/main/java/ai/antigem/data/agent/agy/AgyCommands.kt) belongs to the chat backend and survives a trajectory engine reset. Foreground steps use absolute indices. Background task slots use their own indices and total length. A missing update leaves background state alone. An explicitly empty task list or fully idle frame clears it. Shell tasks are filtered by tool name or step type and replace their corresponding foreground command.

The full [service definition](../../proto_generator/protos/LanguageServerService.proto) includes `ListBackgroundTasks`. The Android schema and its filter now include this RPC. It takes an empty request and returns `RunningBackgroundTask(conversation_id, task)` entries. The chat service discards entries for other conversations. An initial frame without a complete task list or an incomplete indexed update can request a fresh list. A revision guard prevents a delayed response from undoing newer state.

Only foreground steps use `CancelCascadeSteps`. The action never sends `CancelCascadeInvocation` as a fallback. Detached task cancellation remains unverified.

## Original protocol study

The following evidence describes the code before command tracking was added. File line numbers and gap descriptions are historical.

## 1. Protocol & Transport (Evidence)
- **Wire protocol:** Typed gRPC over HTTP/2 via Square Wire (`GrpcLanguageServerServiceClient`), optionally tunneled over the hub WebSocket (`HubTransport.grpcClient`).
  - `app/src/main/java/ai/antigem/data/remote/services/AgyLanguageService.kt:27-36`
- **Service:** `/exa.language_server_pb.LanguageServerService/*` defined in `app/src/main/proto/LanguageServerService.proto`.
- **Live stream:** Server-streaming RPC `StreamAgentStateUpdates` (`AgyChatService.kt:269-286`), returning `StreamAgentStateUpdatesResponse` with `AgentStateUpdate` (`LanguageServerService.proto:4270-4295`).
  - Note: requests `CLIENTTRAJECTORYVERBOSITY_CLIENT_TRAJECTORY_VERBOSITY_PROD_UI` (`AgyChatService.kt:279`), which omits some heavy step details (requiring `GET /api/agy/step?cascade=<id>&index=<n>` in `agy_ide_bridge/pkg/handlers/agy_step.go:30-81` on expand).

## 2. Foreground `run_command` Detection
Proto `Step` (`LanguageServerService.proto:11360-11495`):
- `type = CORTEX_STEP_TYPE_RUN_COMMAND` (or `CORTEX_STEP_TYPE_GENERIC` with `tool_call.name = "run_command"`)
- `status: CortexStepStatus` (field `4`, lines `673-686`):
  - Key active values: `PENDING (1)`, `RUNNING (2)`, `WAITING (9)`, `QUEUED (11)`, `GENERATING (8)`
  - Terminal values: `DONE (3)`, `CANCELED (6)`, `ERROR (7)`, `INTERRUPTED (12)`, `INVALID (4)`, `CLEARED (5)`
- `metadata: CortexStepMetadata` (field `5`, lines `6709-6748`):
  - Timestamps: `created_at (1)`, `viewable_at (6)`, `finished_generating_at (7)`, `completed_at (8)`, `last_completed_chunk_at (22)`, `started_at (32)`
  - Tool metadata: `tool_call (4)`, `tool_summary (30)`, `tool_action (31)`, `execution_id (12)`
- `run_command: CortexStepRunCommand` (field `28`, lines `6894-6932`):
  - Command: `command (1)`, `args (3)`, `cwd (2)`, `command_line (23)`, `proposed_command_line (25)`
  - Output: `stdout (4)`, `stderr (5)`, `combined_output` / `combined_output_snapshot` (`RunCommandOutput`, lines `10816-10820`)
  - Result: `exit_code (6)`, `timed_out (37)`, `user_rejected (14)`
  - Async/ID fields: `blocking (11)`, `wait_ms_before_async (12)`, `command_id (13)`, `requested_terminal_id (17)`, `terminal_id (18)`, `used_ide_terminal (22)`, `run_persistent (28)`, `notification_timeout_seconds (30)`, `is_daemon (32)`
- **Current parsing gap:** `TrajectoryProcessor.kt:1808-1823` maps `run_command` to `ToolCall` (`chat-models/src/main/java/ai/antigem/domain/model/ChatModels.kt:32-62`), which drops `command_id`, `task_id`, `started_at`, `is_daemon`, and `terminal_id`. `CortexTrajectoryDto.kt:242-246` (`RunCommandResultDto`) also omits those fields.

## 3. Background Command Detection
### A. Live Push Channel in Proto (Best Source — Currently Ignored!)
`AgentStateUpdate` (`LanguageServerService.proto:4283`) already includes:
- `BackgroundTasksUpdate background_tasks_update = 17` (lines `4606-4615`):
  - `repeated uint32 indices`
  - `repeated BackgroundTask background_tasks` (each contains `TaskSnapshot task_snapshot` + `Step step`)
  - `uint32 total_length`
- `TaskSnapshot` (lines `11739-11748`):
  - `task_id`
  - `tool_name`
  - `tool_summary`
  - `description`
  - `start_time: Timestamp`
  - `step_index: uint32`
  - `log_uri`
  - `is_daemon: bool`
- Also `CortexStepCheckpoint.running_task_snapshots` (line `6313`).
- **Evidence that it is currently ignored:** Zero references to `background_tasks_update` exist outside the `.proto` file; `AgyChatBackend.kt:451-454, 1701-1923` only reads `main_trajectory_update.steps_update` and `executor_metadatas_update`.

### B. Trajectory Step Types (Currently Used Partially)
- `step.task_details: TaskDetails` (field `148`, lines `11719-11728`): `id` (e.g. `"task-24"`), `log_uri`, `progress`, `description`, `requires_input_approval`, `is_daemon`, `title`, `moved_to_background_at`.
  - `TrajectoryProcessor.kt:1818-1821` prepends localized `movedToBackground(taskId)` text to `output`.
  - Completion arrives via `CORTEX_STEP_TYPE_SYSTEM_MESSAGE` with `agent_message.sender` containing `task-<N>`. `TrajectoryProcessor.kt:959-984` (`patchTaskCards`) matches it back to the original card using regex `task-\d+` on the first line of `output`.
- Related step types:
  - `CortexStepCommandStatus` (field `37`, lines `6399-6412`): `command_id`, `status`, `exit_code`, `output`, `waited_duration_seconds`. Mapped at `TrajectoryProcessor.kt:1644-1648`.
  - `CortexStepSendCommandInput` (field `113`, lines `6963-6974`): `command_id`, `input`, `terminate (bool, field 6)`, `running (bool)`, `exit_code`. Mapped at `TrajectoryProcessor.kt:1649-1653`.
  - `CortexStepShellExec` (field `127`, lines `6997-7002`).
  - `ManageTaskCallStep` / `ManageTaskResultStep` (lines `9191-9200`): `ACTION_LIST`, `ACTION_STATUS`, `ACTION_SEND_INPUT`, `ACTION_KILL`; `STATUS_RUNNING`, `STATUS_COMPLETED`, `STATUS_FAILED`, `STATUS_CANCELLED`.
- Unused terminal RPCs (`LanguageServerService.proto:52-57, 9086-9094, 11796-11806`):
  - `ListTerminals` returns `TerminalInfo` (`terminal_id`, `pid`, `title`, `conversation_id`, `project_id`, `cwd`, `created_at`).
  - `CloseTerminal(terminal_id, force: bool)`.
  - Neither is called anywhere in app or bridge code today.

## 4. Elapsed Time (`>= 5s`)
- `TrajectoryProcessor.kt:2117-2121` computes `durationMs` **only after completion**:
  - `startMs = metadata.started_at ?: metadata.created_at`
  - `endMs = metadata.completed_at ?: metadata.finished_generating_at`
- For live `>= 5s` filtering, we already have authoritative timestamps in the proto:
  - **Foreground:** `step.metadata.started_at ?: step.metadata.created_at`.
  - **Background:** `TaskSnapshot.start_time` (or `step.task_details.moved_to_background_at`).

## 5. Killing / Stopping Commands
### Already Implemented
1. **Kill entire cascade + all background tasks:**
   - `AgyChatService.cancelCascadeInvocation` (`AgyChatService.kt:307-317`) → `CancelCascadeInvocationRequest(cascade_id, kill_background_tasks = true)`.
   - Exposed via `AgyHubClient.cancelCascadeInvocation` (`AgyHubClient.kt:241-245`).
   - Called by `AgyChatBackend.stopStreaming()` (`AgyChatBackend.kt:3057-3075`), `interruptForQueue()` (`line 3054`), and `cancelUserChoices()` (`line 3538`).
2. **Cancel specific step(s):**
   - `AgyChatService.cancelCascadeSteps` (`AgyChatService.kt:322-332`) → `CancelCascadeStepsRequest(cascade_id, step_indices)`.
   - Exposed via `AgyHubClient.cancelCascadeSteps` (`AgyHubClient.kt:247-252`).
   - Called by `AgyChatBackend.terminateRunningTerminalTool(toolCall, messageId)` (`AgyChatBackend.kt:3324-3349`).
3. **Terminate conversation instance (bridge level):**
   - `AgyBridgeService.terminateInstance` (`AgyBridgeService.kt:969-983`) → `POST /api/instances/$conversationId/terminate` (`handlers.go:161-168`).

### Gaps
- **No direct `KillBackgroundTask` RPC** exists in `LanguageServerService.proto`. The model uses `manage_task(ACTION_KILL)` or `send_command_input(terminate=true)` as tool calls.
- It is **unverified** from client code alone whether `CancelCascadeSteps(cascadeId, [stepIndex])` kills a command **after** it has detached into a background task.
- **No OS PID** on `CortexStepRunCommand` or `TaskSnapshot` (only on `TerminalInfo` from unused `ListTerminals`).
- **Server restarts:** `TrajectoryProcessor.kt:1483-1485` filters out notices containing `"subagents and background tasks have been stopped"` / `"server restart"`, so orphaned tasks need clean clearing on stream reset/restart.
