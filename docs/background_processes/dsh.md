# DeepSeek Harness (`DSH`) — Running & Background Command Detection

## Implemented backend

[DshCommands](../../app/src/main/java/ai/antigem/data/agent/dsh/DshCommands.kt) receives job registration and settlement from the existing WebSocket before transcript rendering. The bridge already relayed registration even though the visible event filter omitted it. Argument deltas do not start timers. The native job ID remains stable when the tool returns or the turn ends.

`GET /api/dsh/jobs?session_id=ID` reads the control plugin's session-owned running and stopping jobs. It returns optional start and call IDs. The backend refreshes on attach, reconnect, foregrounding and job changes, coalescing bursts. A delayed list cannot supersede a newer event. A failed read is not an empty snapshot. Single-job Stop uses the existing `killJob(sessionId, jobId)` and requests a fresh list.

## Original protocol study

The following evidence describes the code before command tracking was added. File line numbers and gap descriptions are historical.

## 1. Protocol & Transport (Evidence)
- **Bridge ↔ `dsh`:** Single `dsh --profile sdk` process speaking JSON-RPC 2.0 over stdin/stdout (`agy_ide_bridge/pkg/dsh/manager.go:7-15`).
- **Control plugin:** `antigem-dsh-control` injected via profile patch (`agy_ide_bridge/pkg/dsh/runtime.go:400-668`), listening on Unix socket `ANTIGEM_DSH_CONTROL`.
- **App ↔ Bridge:**
  - REST under `/api/dsh/*` (`agy_ide_bridge/pkg/dsh/handlers.go:29-111`).
  - WebSocket `/api/dsh/ws?since=N` (`handlers.go:794-828`) emitting `bridge_state`, `bridge_line` (`session.event`, `session.status`, `subagent.*`), and unbuffered `bridge_live` (`antigem/stream`).

## 2. Foreground Command Detection
- **Tool name:** `bash` (`ToolType.BASH` in `DshTranscript.kt:869, 912`; step kind `"run"` in `attention.go:185-186`).
- **Live streaming before `tool/call` lands:** `controlPluginJS` batches `tool-call-delta` every ~80 ms (`runtime.go:449-478`) as `{sessionId, type: "tool", callId, name, argsSoFar}` (`ARGS_CAP = 2048`). `DshTranscript.liveToolCall` (`DshTranscript.kt:863-881`) extracts `"command"` via regex and marks `status = "RUNNING"`.
- **Session events:**
  - `assistant/message` or `tool/call`: `data.callId`, `data.name`, `data.arguments`, `ev.time` (epoch ms).
  - `tool/result`: `data.message.toolCallId` / `data.callId`, `content`, `isError`, `error`, `meta`, `ev.time`.
- **Exit code:** parsed from `job/settled` `data.detail` using `Regex("exit code:?\\s*(-?\\d+)")` (`DshTranscript.kt:450-455, 1098`).
- **No live stdout/stderr streaming:** output arrives only on `tool/result`.

## 3. Background & Unified Job Model
In DSH, *"a shell command is a job the chat owns from its start; a cancelled turn does not end it by itself"* (`runtime.go:483`).
- **Bridge tracking (already exists!):**
  - `job/registered` (contains `data.jobId`): bridge records `m.jobs[job.JobID] = prm.SessionID` (`manager.go:797-802`).
  - `job/settled` (contains `data.toolCall.callId`, `data.jobId`, `data.detail`, `data.startedAt`, `data.finishedAt`): bridge deletes from `m.jobs` (`manager.go:803-806`).
  - `GET /api/dsh/status` exposes `running_jobs: len(m.jobs)` (`handlers.go:195`, `DshBridgeClient.kt:86`). `m.busy()` treats `len(m.jobs) > 0` as busy.
- **Control plugin job listing (already exists on Unix socket, NOT exposed over HTTP):**
  - `runtime.go:608`:
    ```js
    jobs.list(sessionId)
      .filter(j => j.owner === sessionId && (j.status === "running" || j.status === "stopping"))
      .map(j => ({ id: j.id, label: j.label, status: j.status }))
    ```
  - **Gap:** `handlers.go` has no `/api/dsh/jobs` route.
- **Transcript gap:** `job/registered` is not in `VISIBLE` (`DshTranscript.kt:1105-1109`), so Android does not learn a running `bash` call's `jobId` until `job/settled` arrives.
- **Agent-facing tools:** `job_list`, `job_output`, `job_kill`, `terminal_list`, `terminal_read` (`runtime.go:547-552`).

## 4. Elapsed Time (`>= 5s`)
- `ev.time` on `tool/call` / `assistant/message` is already captured as `calledAt` (`DshTranscript.kt:716, 723, 884`).
- Settled `durationMs` uses `(finishedAt - startedAt)` from `job/settled`, else `tool/result.time - calledAt` (`DshTranscript.kt:902`).
- **Gaps:**
  - `ToolCall` does not store `calledAt` / `startedAt` while running (`durationMs` is `null`).
  - `m.jobs` stores only `jobId -> sessionId` (no start time or label).
  - Control plugin `jobs` returns `{ id, label, status }` without `startedAt`.

## 5. Killing / Stopping Commands
### Already Implemented
- **Kill a single job (ready to wire, currently unused):**
  - Control plugin `killJob` (`runtime.go:609-614`): `jobs.kill(jobId, sessionId, "stopped from AntiGem")`.
  - Bridge: `POST /api/dsh/kill-job {"session_id","job_id"}` (`handlers.go:46, 89-90, 441-455`).
  - Client: `DshBridgeClient.killJob(sessionId, jobId)` (`DshBridgeClient.kt:614-616`).
- **Cancel turn AND all session jobs (Stop button):**
  - `POST /api/dsh/cancel {"session_id"}` → `agent.cancel({kind:"user"})` + `killJobs(sessionId)` + 1500 ms retry (`runtime.go:600-607`, `DshChatBackend.kt:1135, 1145-1151`).
- **Cancel turn ONLY (leave shell jobs running):**
  - `POST /api/dsh/cancel-turn {"session_id"}` → `DshBridgeClient.cancelTurn()` (used by `interruptForQueue`, `DshChatBackend.kt:1137-1143`).
- **Kill entire `dsh` process group:**
  - `POST /api/dsh/stop` → `procgroup.Terminate(pgid, false/true)` (`manager.go:527-552`).
