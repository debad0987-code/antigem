# OpenCode (`OPENCODE`) — Running & Background Command Detection

## Implemented backend

[commands.go](../../agy_ide_bridge/pkg/opencode/commands.go) consumes the bridge's global event stream. OpenCode can send the tool name in `session.tool.input.started` and only the parsed arguments in `session.tool.called`. The bridge pairs them by session, assistant message and call ID. Timing begins at the call, pauses for approval and restarts on acceptance. A successful tool carrying a running shell ID transfers the same record to the background. Only a shell result, process reset or other explicit terminal evidence settles it. A gap in the upstream event stream marks existing commands unconfirmed.

`GET /api/opencode/commands?session_id=ID` streams newline-delimited JSON snapshots while observed. A new subscriber gets the current active set without reading any messages. The bridge can miss launches during an upstream outage. History reloads are bounded and cannot guarantee recovery. Stop interrupts the active foreground turn after validating the current call. Detached shells remain read-only.

## Original protocol study

The following evidence describes the code before command tracking was added. File line numbers and gap descriptions are historical.

## 1. Protocol & Transport (Evidence)
- **Server:** One managed `opencode serve` process serves all OpenCode chats (`agy_ide_bridge/pkg/opencode/manager.go:3-8, 358`).
- **Bridge proxy:** `/api/opencode/x/{path}` → OpenCode v2 `/api/{path}` with `FlushInterval: -1` for SSE (`manager.go:478, 566-604`).
- **Android client:** `OpenCodeBridgeClient` (`app/src/main/java/ai/antigem/data/agent/opencode/OpenCodeBridgeClient.kt:106-237`) sends REST calls to `/api/opencode/x/...` and reads a single global SSE stream at `GET /api/opencode/x/event`.
- **Attention watcher:** `agy_ide_bridge/pkg/opencode/attention.go:53` also subscribes to `GET /api/event`.

## 2. Foreground Command Detection
- **Tool names:** `shell`, `bash`, `pty`, `terminal` (`ToolType.BASH` in `OpenCodeTranscript.kt:1322-1335`; `"run"` in `attention.go:228-229`).
- **Command text:** extracted from `input.command` or `input.cmd` (`OpenCodeTranscript.kt:1352`).
- **Live SSE events (`OpenCodeTranscript.kt:488-524`):**
  - `session.tool.input.started` → sets `toolStatus = "RUNNING"`, `startedAt = System.currentTimeMillis()`.
  - `session.tool.input.ended` → parses `d.text` JSON into `toolInput`.
  - `session.tool.called` → sets `toolInput = d.input`.
  - `session.tool.progress` → updates `toolOutput` from `d.metadata.output` or `d.metadata.stdout`.
  - `session.tool.success` → sets `toolStatus = "SUCCESS"`, `exitCode`, `toolMeta`, `endedAt`.
  - `session.tool.failed` → sets `toolStatus = "FAILED"`, `toolError`, `toolMeta`, `endedAt`.
- **Permission wait:** `permission.asked` matches a tool call via `source.id` (`OpenCodeTranscript.kt:561`), setting `awaitingPermission = true` (`"PENDING_APPROVAL"`).
- **Stored messages (`GET /session/{id}/message`, lines `296-315`):**
  - Part `type: "tool"`, `state: { status, input, content, error, metadata }`.
  - `metadata` fields (`toolMetaOf`, lines `1292-1307`): `exit`, `signal` (overrides to `"TERMINATED"`), `error` (bool), `truncated`, `outputPath`, `shellID`, `status`, `toolCalls`.
  - Timing: `time.created`, `time.ran`, `time.completed` (epoch ms).

## 3. Background Command Detection
- **No `/pty` or `/shell` endpoints exist** anywhere in `app/src/main/java/ai/antigem/data/agent/opencode/` or `agy_ide_bridge/pkg/opencode/`.
- **How OpenCode v2 reports background shells** (`OpenCodeTranscript.kt:1297, 1037-1039` & `OpenCodeP4Test.kt`):
  - The `shell` tool call finishes immediately with `state.status == "completed"`:
    - `state.content[0].text`: `"Command moved to the background (shell ID: sh_7)\nPID: 1\nYou will be notified automatically when the command finishes."`
    - `state.metadata`: `{ "shellID": "sh_7", "status": "running" }`
  - `toolMetaOf` (`OpenCodeTranscript.kt:1297`) extracts:
    ```kotlin
    val background = md.str("shellID")?.takeIf { md.str("status") == "running" && it.isNotBlank() }
    ```
  - Note: Once detached, `part.toolStatus` is `"SUCCESS"` (not `"RUNNING"`), so you must track `toolMeta.backgroundShell` separately.
  - **Completion:** OpenCode emits a `synthetic` message (live SSE event `"session.synthetic"`, stored as `type: "synthetic"`, lines `583-586, 643-668`):
    - `metadata`: `{ source: "shell", shellID: "sh_7", state: "completed"|"error"|"cancelled", exit?: int, signal?: string }`
    - `text`: wrapped in `<background-result kind="shell" id="sh_7" state="completed">...</background-result>`
  - `OpenCodeTranscript` stores results in `shellResults[shellID]` (`lines 639, 663-666`) and considers a background shell running iff `shell !in shellResults`.
- **Gap:** `OpenCodeTranscript` does **not** parse or store the `PID: <n>` from the `"Command moved to the background..."` message. (`OpenCodeP4Test.kt:35` explicitly checks that `"PID"` is stripped from the rendered card text.)
- **Background subagents** use the same `synthetic` pattern (`metadata.source == "subagent"`, `metadata.childID`).

## 4. Elapsed Time (`>= 5s`)
- **History messages:** authoritative server timestamps `startedAt = time.ran ?: time.created`, `endedAt = time.completed`, `waitedMs = time.ran - time.created` (`OpenCodeTranscript.kt:311-313`).
- **Live SSE gap:** `OpenCodeTranscript.kt:496` sets `startedAt = System.currentTimeMillis()` on `session.tool.input.started` — **before** the LLM finishes streaming the JSON arguments and before any permission approval wait.
  - Fix: track a separate `execStartedAtMs` set on `session.tool.called` (or when `permission.replied` approves it), and reuse that value when a command moves to the background.
- `ToolCall.durationMs` (`OpenCodeTranscript.kt:1070`) is `null` while running.

## 5. Killing / Stopping Commands
### Already Implemented
- **Interrupt whole session turn:** `POST /session/{id}/interrupt` (`OpenCodeChatBackend.kt:1168, 1180-1184`).
- **Server-wide shutdown:** `Manager.Stop()` (`manager.go:431-446`) terminates the entire `opencode serve` process group (`procgroup.Terminate(pgid, false/true)`).

### Gaps
- **No per-command or per-background-shell kill endpoint** is wired in the app or bridge.
- `POST /session/{id}/interrupt` does **not** guarantee killing already-detached `shellID` background shells.
- No bridge PID tracking or process-tree inspection exists for individual shells.
