# Running commands by conversation

AntiGem tracks active shell commands separately from chat rows. A long chat can open at the end, fetch older history or discard an older page without searching the transcript for background work. Completed commands and output stay in the existing tool cards.

## Sources and Stop behavior

| Agent | Foreground | Background and recovery | Stop |
| --- | --- | --- | --- |
| [Antigravity](agy.md) | Running steps by absolute index | Indexed task updates and the hub's `ListBackgroundTasks` filtered by conversation | One foreground step. Detached tasks are read-only. |
| [DeepSeek Harness](dsh.md) | Native job registration | Session jobs endpoint and settlement events | One job by session and job ID |
| [OpenCode](opencode.md) | Shell calls on the bridge's global event stream | A shell ID survives tool success and turn end until its synthetic result arrives | Whole foreground turn only |
| [Claude Code](claude.md) | Bash tool uses from the session process | Task events correlated with Bash, cleared on notification or process exit | Whole foreground turn only |
| [Codex](codex.md) | In-progress command items of live turns | No detached process inventory in this integration | Original foreground turn only |
| Local | No shell execution | None | None |

The new paths still need runtime validation against the installed agent versions. A bridge update is needed for the new HTTP routes.

## Android chat

[RunningCommandButton](../../app/src/main/java/ai/antigem/ui/chat/RunningCommandButton.kt) shows the count of confirmed processes that have reached five seconds. The circle uses the chat theme and sits above the composer on the right, switching sides when the jump button occupies the right edge. Tapping it opens a scrollable list directly above the circle when space allows. Each row shows foreground or background status and elapsed time. An approximate time is prefixed with ≈. The circle and list disappear together when the last entry clears.

Stop actions inside the list ask for confirmation and distinguish a single command from a whole turn. The original tool cards and composer retain their existing Stop behavior.

## Backend contract

- [RunningCommand.kt](../../app/src/main/java/ai/antigem/data/agent/RunningCommand.kt) carries the agent, conversation, native ID, command label, start time, foreground/background flag, state, stop scope and optional correlation IDs.
- [AgentChatBackend](../../app/src/main/java/ai/antigem/data/agent/AgentChatBackend.kt) exposes an unfiltered `runningCommands` state flow. [ChatViewModel](../../app/src/main/java/ai/antigem/ui/chat/ChatViewModel.kt) selects by agent and conversation and exposes commands after five seconds. Collection starts on demand. The timer wakes at the next visibility threshold and never refreshes the feed.
- `killRunningCommand` accepts the previously observed record. Recheck membership, ownership, read-only state and scope. For `TURN`, also check the exact active turn. Label this action **Stop turn**. A successful request does not confirm exit. A terminal event or fresh authoritative snapshot does.
- `UNCONFIRMED` and `STOPPING` entries cannot be stopped. `NONE` means no supported action. Session shutdown, server restart and PIDs parsed from output are never substitutes for a single-command stop.

## Pagination and recovery

The chat feed renders a window over a backend history window. Neither is a process inventory. Keep pagination cursors, message IDs, scroll anchors and output previews independent of command updates. Avoid loading old pages to find launch events.

AGY and DSH accept snapshots only if a later event or chat switch has not superseded the request. Claude and OpenCode maintain active metadata in the bridge while the phone is disconnected. Their command streams send a full per-session snapshot at subscription and on changes. The bridge retains no command output in this tracker. A bridge restart or upstream event gap can lose work that those CLIs cannot enumerate. Codex retains observed active items across page merges and cannot recover an item never saved or observed.

Start times can be estimates. A job seen for the first time after reconnect may need another five seconds to appear. DSH infers detachment from a tool result or an idle turn when the job remains active. A shell that outlives a turn does not become foreground merely because a new turn starts.

## Regression scenarios

1. Launch a background shell, move its original message beyond the loaded window, reopen the chat and page up and down. Its timer and identity should remain stable when the source preserves them.
2. Finish the job during a snapshot request. The late response must not revive it. Switch chats while a response is pending and verify that a previous Stop request cannot reach the new chat.
3. Wait on approval for more than five seconds. An approval request alone should not appear as a running command.
4. Interrupt a turn, receive a detached shell result and replay an old page. A completed shell must stay gone.
5. Disconnect the app, then separately restart the bridge. Only an authoritative inventory can guarantee complete recovery in the second case.

The original SSH inspector in commit `a26745e7` kept an in-memory list of commands it launched and updated each entry at exit. AGY's native list RPC entered the full schema in `37e83873`. It returns running background tasks across conversations. It does not return completed commands or all host processes.
