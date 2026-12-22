# Claude Code (`CLAUDE`) — Running & Background Command Detection

## Implemented backend

[commands.go](../../agy_ide_bridge/pkg/claude/commands.go) tracks Bash on the session independently of transcript paging and bounded replay. It correlates task events with a known Bash call, ignores sidechains and subagents, hides pending approvals and accepts either system notifications or XML completion notices. A detached task can survive the original tool result. Session process reset clears its inventory.

`GET /api/claude/commands?session_id=ID` streams the current session snapshot and later changes as newline-delimited JSON. Reconnecting does not require the launching message. Stop requires an active matching foreground call and interrupts the turn. Detached jobs remain read-only. No native per-task stop or persistent process inventory is assumed.

## Original protocol study

The following evidence describes the code before command tracking was added. File line numbers and gap descriptions are historical.

## 1. Protocol & Transport (Evidence)
- **Go bridge (`agy_ide_bridge/pkg/claude/manager.go:36-46`):** Spawns one long-lived `claude` subprocess per session speaking NDJSON `stream-json` over stdin/stdout (`--output-format stream-json --verbose --input-format stream-json --permission-prompt-tool stdio --include-partial-messages --replay-user-messages`).
- **App ↔ Bridge:**
  - WebSocket `GET /api/claude/session?id=..&since=..` (`handlers.go:370-486`, `ClaudeBridgeClient.kt:381-428`). Relays CLI stdout lines as `{"type":"bridge_line","seq":N,"data":{...}}` and state transitions as `bridge_state` (`manager.go:801-819`).
  - REST `/api/claude/sessions/{id}/{history,kill,restart,rewind,fork,title,archive,tool-result,subagents}` (`handlers.go:33-63`).
  - Control protocol: WS `{"type":"control_request","request_id":"...","request":{"subtype":"..."}}` (`ClaudeProtocol.kt:131-177`, `manager.go:337-391`).

## 2. Foreground `Bash` Detection
- **Creation / Live streaming:**
  - `assistant` event `tool_use` content block with `name == "Bash"` (`input.command`), or early via `control_request` `subtype == "can_use_tool"` (`ClaudeTranscript.kt:727-735`).
  - Tracked in `ClaudeTranscript.ToolState` (`ClaudeTranscript.kt:115-139`): `status = "RUNNING"`, `startedAt = System.currentTimeMillis()`.
  - On history load, `startedAt` is overwritten from the assistant row's ISO `timestamp` (`ClaudeTranscript.kt:514-515`).
- **Completion:**
  - `user` event `tool_result` block (`tool_use_id`, `content`, `is_error`) plus optional `tool_use_result` (`stdout`, `stderr`) (`ClaudeTranscript.kt:805-848, 1338-1344`).
  - `exitCode` parsed via `BASH_EXIT_CODE` regex (`^(?:Error: )?Exit code (-?\d+)`) (`ClaudeTranscript.kt:840-845, 1080`).
  - `durationMs` computed only on completion (`ClaudeTranscript.kt:846`).
- **Tool mapping (`ClaudeTranscript.kt:1041-1065, 1158-1178`):** `"Bash"`, `"BashOutput"`, `"KillShell"` → `ToolType.BASH`.

## 3. Background Command Detection
- **Protocol model (`ClaudeProtocol.kt:311-325`):** `ClaudeSystemEvent` decodes `subtype`, `status`, `title`, `content`, `message`, `tool_name`, `task_id`, `tool_use_id`, `description`, `summary`.
- **Stream events handled (`ClaudeTranscript.kt:699-713`):**
  - `"task_started"`: maps `taskToTool[s.task_id] = s.tool_use_id`, sets `tool.progress = runningDescription(s.description)`.
  - `"task_notification"`: resolves `s.tool_use_id ?: taskToTool[s.task_id]`, sets `tool.progress = "<Status>: <summary>"`.
  - **Gap:** `"task_progress"` is **not handled** anywhere.
- **Delivered background results (`ClaudeTranscript.kt:562, 875-888, 1091-1114`):**
  - CLI delivers `<task-notification>...</task-notification>` XML inside a `user` row.
  - `addSystemCard()` parses XML (`summary`, `status`, `tool-use-id`, etc.), stores `started.backgroundResult = title`, and appends a `SYSTEM_TOOL` (`"system_notice"`) card.
- **Gaps in tracking:**
  - Neither Kotlin nor Go checks `input["run_in_background"]` on `Bash` tool calls.
  - `TaskStop`, `TaskOutput`, `BashOutput`, `KillShell` have no special tracking (`agy_ide_bridge/pkg/claude/attention.go:313` ignores them for attention badges).
  - `agy_ide_bridge/pkg/claude/live.go` does **not** retain `system` `task_*` events in its live cache across WS reconnects.

## 4. Elapsed Time (`>= 5s`)
- `ToolState.startedAt` (`ClaudeTranscript.kt:122`) is populated live via `System.currentTimeMillis()` and from ISO `timestamp` on history load (`line 515`).
- **Gaps:**
  - `startedAt` is private to `ToolState` and not exposed on `ToolCall` (`toToolCall()` passes only `durationMs`, which is `null` while running).
  - `ClaudeSystemEvent` does not decode a `timestamp` field, so `task_started` has no server start time.

## 5. Killing / Stopping Commands
### Already Implemented
- **Interrupt foreground turn:** `ClaudeChatBackend.stopStreaming()` (`ClaudeChatBackend.kt:472-481`) and `interruptForQueue()` (`lines 461-470`) send `ClaudeControlRequestBody(subtype = "interrupt")` over WS.
- **Kill entire session `claude` process:**
  - REST `POST /api/claude/sessions/{id}/kill` (`handlers.go:315-319`) and WS `{"type":"bridge_kill"}` (`handlers.go:473-474`) call `Session.Kill()` (`manager.go:753-771`).
  - `ClaudeBridgeClient.kill(sessionId)` (`ClaudeBridgeClient.kt:198`) exists **but is never called** in `ClaudeChatBackend.kt`.
  - **POSIX caveat:** On Linux/Android, `Session.Kill()` signals only `cmd.Process` (`SIGINT`, then `SIGKILL` after 3 s) — **not** a process group (`manager.go:765-770`), so child processes can survive if they ignore SIGHUP/closed pipes.

### Gaps
- **No per-task/shell stop API:** There is no `stop_task` control request in `ClaudeProtocol.kt` / `ClaudeChatBackend.kt`, no `TaskStop`/`KillShell` trigger, and no per-command PID tracking in the Go bridge.
