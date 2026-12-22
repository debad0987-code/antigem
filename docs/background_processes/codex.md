# Codex (`CODEX`) — Running & Background Command Detection

## Implemented backend

[CodexTranscript](../../app/src/main/java/ai/antigem/data/agent/codex/CodexTranscript.kt) indexes active command items by turn and item ID, preserving the first observed start time across history merges. Only in-progress items with an in-progress parent qualify. Pending approvals are hidden. A completed item, finished turn, idle notification or server exit clears the corresponding state.

The backend rechecks the selected thread, original turn and live item before sending `turn/interrupt` with that exact turn ID. It never resolves an old command to the newest turn. Detached commands remain unsupported. A live item that the server has not saved cannot always be recovered after a lost event stream.

## Original protocol study

The following evidence describes the code before command tracking was added. File line numbers and gap descriptions are historical.

## 1. Protocol & Transport (Evidence)
- **Subprocess:** One `codex app-server --listen stdio://` process speaking JSON-RPC over stdin/stdout (`agy_ide_bridge/pkg/codex/manager.go:425`).
- **Bridge endpoints (`agy_ide_bridge/pkg/codex/handlers.go:22-70`):**
  - `POST /api/codex/rpc` (`?preview=1` cuts large outputs for `thread/turns/list`).
  - `GET /api/codex/ws?since=N` streaming `bridge_state` and sequence-numbered `bridge_line` events (ring buffer: 20,000 events / 48 MiB, `manager.go:39-40`).
  - `GET /api/codex/requests` & `POST /api/codex/requests/{key}/reply` (approval/question requests).
  - `GET /api/codex/status`, `POST /api/codex/start`, `POST /api/codex/restart`, `GET /api/codex/turns-meta?thread=ID`.
- **Android client:** `app/src/main/java/ai/antigem/data/agent/codex/CodexBridgeClient.kt` and `CodexChatBackend.kt`.
- **Experimental API enabled:** `capabilities.experimentalApi = true` (`manager.go:474`).

## 2. Foreground Command Detection
- **Live notifications (`CodexTranscript.kt:393-438`, `CodexChatBackend.kt:2254-2320`):**
  - `item/started` / `item/completed` with `params.turnId` and `params.item` (`type: "commandExecution"`).
  - `item/commandExecution/outputDelta` (`params.turnId`, `params.itemId`, `params.delta`).
  - Approval requests: `item/commandExecution/requestApproval` and legacy `execCommandApproval` (`manager.go:59-67`, `CodexChatBackend.kt:1954-1999`).
- **Item fields read (`CodexTranscript.kt:287-306, 750-776`, `turns_preview.go:14-17`):**
  - `id`, `type` (`"commandExecution"`), `status` (`"inProgress"`, `"completed"`, `"failed"`, `"declined"`).
  - `command` (shell wrapper stripped by `unwrapShell`), `commandActions`, `cwd`.
  - `aggregatedOutput`, `exitCode`, `durationMs`.
  - `startedAtMs`, `completedAtMs` (`CodexTranscript.kt:291-292`).
  - `processId`: **not read or stored anywhere**.
- **UI mapping (`CodexTranscript.kt:752-775`):** `status == "inProgress"` maps to `"RUNNING"` (when `turnRunning`) or `"TERMINATED"` (otherwise).
- **Shadow transcripts:** Inactive/non-selected threads keep a `CodexTranscript` in `shadows` while active (`CodexChatBackend.kt:2298-2305`).

## 3. Background Command Detection
- **None implemented in AntiGem.** Zero occurrences of `command/exec`, `write_stdin`, `unified_exec`, `terminalInteraction`, `processId`, or `pty` exist in `app/src/main/java/ai/antigem/data/agent/codex/` or `agy_ide_bridge/pkg/codex/`.
- `thread/shellCommand` appears only in `needsSubscription` (`manager.go:75`), meaning the bridge would auto-subscribe if called, but nothing calls it.
- **No process-listing endpoint** exists on the bridge (the idle `reaper` at `manager.go:845-895` only checks `thread.status.type == "active"` via `thread/read`).

## 4. Elapsed Time (`>= 5s`)
- **Item level (`CodexTranscript.kt:291-292, 750`):**
  - `item.startedAt` is set only if `startedAtMs` is present in Codex's JSON payload.
  - **Gap:** Unlike `Turn` (which initializes `startedAt = System.currentTimeMillis()` at `CodexTranscript.kt:333`), `Item` has **no local wall-clock fallback** when `startedAtMs` is absent on `item/started`.
  - `duration` is `null` while running (`durationMs` or `completedAt - startedAt`).
- **Turn level:** `turn.startedAt` uses `t.long("startedAt") * 1000` or `System.currentTimeMillis()`.

## 5. Killing / Stopping Commands
### Already Implemented
- **Interrupt active turn (stops foreground command):**
  - `CodexChatBackend.interrupt(threadId)` (`CodexChatBackend.kt:1411-1417`) calls `POST /api/codex/rpc` with `method: "turn/interrupt"`, `params: {threadId, turnId}`.
  - Used by `stopStreaming()` (`1419`), `stopTurn(turn)` (`1485`), and `interruptForQueue()` (`1395`).
- **Decline approval:** `CodexChatBackend.deny(...)` (`lines 1982-2004`).
- **Kill entire Codex server process group:** `POST /api/codex/restart` (`handlers.go:57-64`) → `Manager.Stop()` → `procgroup.Terminate(pgid, false/true)` (`manager.go:535-558`). Kills **all** threads, child shells, and MCP servers.

### Gaps
- **No per-command / background process kill** exists in `CodexBridgeClient`, `CodexChatBackend`, or `agy_ide_bridge/pkg/codex`.
- Note: Because `codex app-server` is an external binary not vendored in this repo, any Codex-native RPCs beyond what AntiGem calls (e.g. `command/exec/terminate`, `write_stdin`) are unverified until checked against the installed binary's schema.
