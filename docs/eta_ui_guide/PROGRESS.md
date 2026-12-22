# Eta UI progress

[Implementation plan](README.md) · [AI workflow and phone testing](README.md#ai-workflow-and-phone-testing)

**Current implementation · [8.11 · Data, app and support](08-settings/system.md) · source changes awaiting compilation and phone review.** See the [8.11 handoff](#2026-12-17--811--data-app-and-support). The user requested 8.11 while the [8.10 review](#2026-12-17--810--jarvis-and-teams), [Jarvis compile follow-up](#2026-12-17--810--jarvis-context-compile-failure), [8.9 review](#2026-12-17--89--extensions-and-agent-tools) and [provider and repository compile follow-up](#2026-12-17--8889--provider-and-repository-compile-failure) remain open. Keep the [8.8 review](#2026-12-17--88--agents-and-shared-context), [8.7 checks](#2026-12-17--87--terminal) and [compile follow-up](#2026-12-17--87--terminal-compile-failure), [8.6 checklist](#2026-12-17--86--connections), [Ubuntu compile follow-up](#2026-12-17--86--ubuntu-compile-failure), [8.5 checks](#2026-12-17--85--installation-and-device-tools) and earlier outstanding checks. Hold 8.12.

**[8.alpha · One choice at a time](08-settings/alpha.md).** The [shared Settings rules](08-settings/design.md) apply to all new and migrated pages. The [six screen studies](08-settings/alpha-preview.html) illustrate the proposal. α1–α8 implemented in source. Awaiting manual review.

**[8.4 · Conversations and personal tools](#2026-12-17--84--conversations-and-personal-tools) implemented in source · awaiting phone test.** The user requested continuation after the [8.3 text size fix](#2026-12-17--83--text-size-dragging). Appearance and Custom fonts remain unverified. The 8.2 checks remain open. The N09 source fix is in place. The user approved proceeding without a further 8.0B phone test. Keep the [physical navigation results](#2026-12-16--80b-physical-navigation-results) and outstanding cases open. Cold and prepared gear measurements, earlier sidebar and [Phase 7 device results](07-verification.md#results--2026-12-16), retests and the neutral Play check remain open. Build, compile, test, lint, install and other verification commands require an explicit request in the current prompt.

| Phase | Status | Phone test |
| --- | --- | --- |
| [0 · Baseline](00-baseline.md) | Complete | User requested Phase 1 after retest |
| [1 · Appearance and type](01-appearance.md) | Awaiting phone test | Pending, uncompiled |
| [2 · Glass and interactions](02-glass-and-interactions.md) | Complete | User approved proceeding to Phase 3 |
| [3 · Chat frame and header](03-chat-frame.md) | Complete | User approved proceeding to Phase 4 |
| [4 · Message rendering](04-messages.md) | Awaiting retest | Reply details, reader and work controls exercised on API 36. [Tool image grouping](#2026-12-21--tool-image-grouping) passed unit tests. Phone review and longer cases pending |
| [5 · Composer and footer](05-composer.md) | Awaiting retest | User reported the reinstall working. Slow loading unconfirmed |
| [Running processes](#2026-12-21--process-count-theme-and-placement) | Android source updated | Theme, placement and dismissal awaiting phone review |
| [Chat questions](#2026-12-21--chat-questions) | Collapsible Android panel and Codex async questions in source | Local CLI replies confirmed. Android compilation, unit tests and phone review pending |
| [Reading voices](#2026-12-21--reading-voices) | Independent chat and Jarvis profiles, account voices and [online replay](#2026-12-21--online-replay) | 25 targeted tests passed. Back and playback need phone review |
| [Live chat recovery](#2026-12-21--live-chat-recovery) | Debug compilation and targeted regression tests passed | Phone and peak memory review pending |
| [6 · Sidebar](06-sidebar.md) | Awaiting retest | Settings preparation, fade and paired slide uncompiled |
| [7 · Verification](07-verification.md) | Awaiting retest | User reported the previous update working. Remaining device and automation cases open |
| [8 · Settings redesign](08-settings.md) | 8.0–8.0A complete · 8.0B implemented · 8.1 home inspected · 8.2 implemented · 8.3 and 8.4 implemented · 8.5–8.11 source passes | 8.2–8.11 awaiting compilation and phone review. Partial 8.0B main-window coverage. N09 fix and wider 8.1 checks pending |
| [8.alpha · One choice at a time](08-settings/alpha.md) | α1–α8 in source | Pending manual review, uncompiled |
| [Navigation pill customization](#2026-12-20--navigation-pill-customization) | Six handles, four layouts, independent sizing and [tap actions in Settings](#2026-12-20--pill-tap-actions-and-settings) | Compilation and phone review pending |
| [Liquid glass and preview](#2026-12-20--liquid-glass-and-preview) | Optional Android rendering and [percentage blur](#2026-12-20--percentage-blur) in source | Compilation and phone review pending |
| [Teams and group chat](#2026-12-17--teams-and-group-chat) | Phases 2–5 applied to the hub, team tabs and group conversations | Pending compilation and phone review |
| [Notes, Private Space, File Explorer and Browser](#2026-12-18--notes-private-space-file-explorer-and-browser) | Shared tool headers and surfaces implemented in source | Pending compilation and phone review |
| [Termux setup](#2026-12-20--termux-setup) | Official bootstrap, package choices, live terminal, [onboarding actions](#2026-12-20--onboarding-actions), [skip and recovery](#2026-12-20--linux-setup-skip-and-recovery), [Termux updates](#2026-12-20--termux-updates) and [minimized updates](#2026-12-20--minimized-updates) in source | Compilation and phone review pending |
| [IDE Find in Files](#2026-12-20--ide-find-in-files) | Project search, replacement preview and anchored menus implemented in source | Pending compilation and phone review |
| [OpenCode browser access](#2026-12-20--opencode-browser-access) | Browser action in the composer controls and one-time sign-in implemented in source | Pending compilation and phone review |

[Alpha onboarding](#2026-12-16--alpha-onboarding) and the [first-launch warning](#2026-12-17--alpha-onboarding--first-launch-warning) are separate changes. Source changes only, awaiting authorized verification.

## Phase log

### 2026-12-21 · Phase 5 · Slash search

Compared the pinned Eta [model picker](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/AgentModelPicker.kt#L654-L684) and [provider filtering](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/model/AgentModelPickerUiState.kt#L168-L178) (GPLv3). AntiGem keeps grouped browsing for `/` and the plugin browser. Typed searches rank skills and commands together, with exact names first. The popup returns to the top when a late agent response changes the leading match.

Typing `/` at the start of a message puts the built-in `/antigem` guide above the sections. It appears once and keeps its usual question hint. A pre-existing custom command of the same name retains priority.

Added ranking cases in `ComposerCommandsTest` and cases for guide placement and delayed skill selection in `ComposerOverlayTest`. Compilation, tests and phone review pending.

### 2026-12-21 · Inline chat wallpaper gallery

Settings → Appearance → Chat wallpaper shows Preview and Fade above the background choices and all 18 selectable scenes. The gallery adapts the labeled, selectable theme samples in Mangi-11’s [Eta AppearanceSettingsScreen.kt at 0fbbd4b](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/screens/settings/AppearanceSettingsScreen.kt#L388-L451) (GPLv3) to one lazy list with one to three columns, individual Settings search targets and a checkmark. None remains the default. Adjusting Fade with None selected presets the built-in scenes without enabling one.

The page shows a loading row during entry and waits for the Settings transition to settle before loading the catalog in the background. Thumbnail rendering uses at most two workers, a 480 px limit on the longer edge and the existing 12 MiB cache. Visible rows retain their thumbnail through cache eviction.

Source only. Compilation and phone review pending. Check first and repeat opens, a quick Back during loading, scrolling and searching for a scene near the end, large text, rotation, photo picker return and separate fade values for photos and scenes.

### 2026-12-21 · 8.2 · Settings search refresh

Compared query and list state in the pinned [Eta model picker](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/AgentModelPicker.kt#L654-L684) (GPLv3). AntiGem keeps its background index and the current query’s matches available while the index refreshes. New input searches the last successful index. A failed initial load still offers Retry.

Added `SettingsSearchRefreshTest` for a server list change followed by another query in the same search. Compilation, test execution and phone review pending.

### 2026-12-21 · Chat wallpaper

Android chat now supports the 18 drawings from AntiGem’s `standalone` merge base `a8045999`. The drawings and photo decoder survived the Phase 1 migration. Only chat uses the new selection. The gallery keeps each scene’s sky color while Eta supplies the controls and text. After the user reported an unexpected wallpaper, the default changed to None. Missing or invalid selections leave chat plain. Explicit selections persist, including Follow light and dark mode. Legacy personal photos stay hidden until picked again.

Compared the local [Mangi-11/Eta source at 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui) (GPLv3) in `AgentAppShell`, `TopBarBackdrop`, `AgentModelPicker`, `GlassBackdrop`, `AgentChatBody`, `AgentChatInputBar` and `SettingsScreen`. AntiGem draws the wallpaper inside the captured page, behind the scrolling content and before the header and composer sample it. The footer gradient, project and agent controls and taller editor keep their layout. Settings → Appearance → Chat wallpaper has a separate preview and the system photo picker.

Source changes only. Compilation and phone review pending.

1. Open empty, populated, floating and team chats. Scroll behind the header and composer, toggle glass, open the keyboard and rotate. Check the sidebar, terminal and other pages stay plain.
2. With no saved selection, check that chat stays plain in both light and dark mode. Choose Follow light and dark mode, restart and switch modes, then pin a scene and repeat. Check Fade, None, large text, Settings search and Back.
3. Cancel a photo pick, choose and replace a photo, toggle Soften the picture, switch to a scene and return to My picture. Reopen after a cold launch. Check an unreadable replacement leaves the previous photo in place.

### 2026-12-21 · Phase 5 · AntiGem guide in chat

The Android slash picker now offers `/antigem` at the start of a message. It uses the existing skill row and leaves the composer open for a question. This extends AntiGem's command list around the composer from [Mangi-11’s Eta AgentChatInputBar.kt at 0fbbd4b](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentChatInputBar.kt) (GPLv3). The layout and motion are unchanged.

`generateSettingsIndex` packages the guide, reference paths, tagged rows and common workflows. On send, the app copies public documentation through the active IDE bridge and includes a hidden path in the prompt. Cloud and On-device use excerpts. A pre-existing custom command named `antigem` retains priority.

The app caches the bundled documentation and each host's verified guide path in memory until process exit. On 2026-12-21 the first test run stopped at missing generated wallpaper strings. The retry regenerated the strings and compiled successfully. All 8 `AntiGemGuideTest` and 7 `PromptExpansionTest` cases passed, including concurrent cache access and retries after cancellation. The packaged asset test and phone review remain pending for a new draft, a queued question, cancellation with attachments, follow-ups, remote paths, cloud and offline answers.

### 2026-12-21 · Phase 5 · Model dropdown size and alignment

Compared the popup and searchable sheet in the local checkout of [Mangi-11’s Eta AgentModelPicker.kt at 0fbbd4b](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/AgentModelPicker.kt#L345-L358) (GPLv3). AntiGem keeps a single searchable dropdown. `ChatMenuHost.kt` centers it between the safe left and right edges while keeping the animation anchored to the model label. The dropdown uses at most half the app window height. Short lists, the keyboard and available space can reduce it further. Prompts retains its previous sizing and alignment.

Updated `ChatMenuPositionTest.kt` with sizing and placement cases. No compilation or tests run. Phone review pending for portrait, landscape, keyboard search and short lists.

### 2026-12-21 · Phase 5 · Agent settings from chat

Compared the anchored effort menu in the local checkout of [Mangi-11’s Eta AgentChatInputBar.kt at 0fbbd4b](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentChatInputBar.kt#L784-L816) (GPLv3). AntiGem keeps its sliders menu and dismisses it on selection. The final Settings row in `AgentControlMenu.kt` uses the same agent destinations as Settings → Agents. Antigravity cloud chats keep the shortcut even when no other controls apply. On-device keeps its quick adjustment sheet under Chat settings.

Source only. Compilation and phone review pending. Check all six destinations, Back to the same draft in both windows, and the separate On-device Chat settings sheet.

Append a dated entry for each phase and retest. Keep earlier results. Update the table and next action whenever work pauses or the status changes.

### 2026-12-21 · Process count theme and placement

The count now uses the same floating surface and text color as the chat controls. It follows [Eta’s floating button](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentChatBody.kt#L911-L960) with AntiGem’s static count and 48 dp target. The process list opens above the button and scrolls within that space, using the full safe window only when there is too little room for an action. Process labels replace colored dots. Added placement cases for short lists and short windows. Compilation, tests and phone review pending.

### 2026-12-21 · Running process count

Android chat shares the floating jump row with a static process count. Adapted the 40 dp control and footer clearance from [Mangi-11/Eta, AgentChatBody.kt](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentChatBody.kt#L911-L960) (GPL-3.0). AntiGem uses a 48 dp touch target, a contrasting count over the theme success color, and an anchored process list without motion. The existing jump button keeps its configured position and behavior. The count disappears when no confirmed jobs remain visible. The list leaves the feed, project controls and taller editor in place.

The backend regression tests preceded this UI change. UI compilation and phone review are pending. Check chat switching, right-aligned jump controls, TalkBack, Stop scope, and the last command finishing while the list is open.

### 2026-12-21 · Chat questions

Compared Mangi-11’s pinned Eta [AgentWorkProcess.kt](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentWorkProcess.kt#L498-L545), [AgentChatQueueStrip.kt](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentChatQueueStrip.kt#L80-L180), AgentChatBody.kt and AgentChatInputBar.kt (GPLv3). AntiGem reuses its work chevron and transitions in the docked question header. The entire heading toggles the body. Close remains a separate action. The page, selections and typed answers stay in memory while collapsed. The editor and agent controls stay in place.

Local Codex CLI 0.177.3 sent structured questions in async agent messages, including an options list and a free response. The CLI accepted answers during a turn and after completion. Full history retained the structured fields. A late steer returned `-32600` with “no active turn to steer”. Android keeps the text in chat, offers the panel while Codex continues, and uses a follow-up when the turn has ended. Skip and Close dismiss async questions for this session. Blocking requests retain their existing reply path.

Added transcript and answer formatting cases. Android compilation, unit tests and phone review remain pending. Check collapse while typing, scrolling back through chat, reopening on page two, submitting during and after work, approval priority, a chat switch, TalkBack and a narrow screen with the keyboard open.

### 2026-12-21 · Online replay

The phone trial found a wait after a long paragraph and another loading indicator when returning to earlier audio. Compared the download and playback queues in Mangi-11’s pinned Eta [SpeechPlaybackController.kt](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/agent/voice/tts/SpeechPlaybackController.kt) and the reply action in [SpeechControls.kt](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/SpeechControls.kt#L838) (GPLv3). AntiGem keeps one block ahead and uses elapsed playback when duration is unavailable. Ready audio skips the loading state. Online reading stays open at the end for replay, with all successful blocks available until Stop or a replacement session. Audio beyond 8 MiB uses an unlinked private temporary file.

On December 21 all 25 targeted debug unit tests passed without skips. They covered early prefetch, missing durations, shared downloads, replay, Stop while paused or fetching, invalidating memory and temporary file handles, provider requests and reply controls. Stop immediately releases the cache. Following [Eta’s playback host](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/SpeechControls.kt#L802-L820), closing the last chat host also ends the session. AntiGem shares one player across the main and floating windows.

The reader Back handler was restored after the test build compiled the app. Back dismisses an open speed menu first, then collapses the reader like the down arrow. Both playback and replay data survive collapse. This UI path still needs a phone check along with a slow provider, jumping back several blocks, Play after completion and Stop.

### 2026-12-21 · Reading voices

Compared Mangi-11’s pinned Eta [SpeechAccountVoiceSheet.kt](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/screens/voice/SpeechAccountVoiceSheet.kt), [SpeechTtsProviderFields.kt](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/screens/voice/SpeechTtsProviderFields.kt), [ChatMessageItem.kt](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/ChatMessageItem.kt#L925) and AgentChatBody.kt (GPLv3). AntiGem keeps the reply action, manual playback, Android range highlighting and full-screen reader. Online audio highlights the playing block. The Settings sheet uses the shared Settings surface and searchable voice names and IDs. Jarvis keeps its quiet mode, delivery controls and device fallback. Chat & navigation → Read aloud has its own provider selection, keys and voice preferences.

Android debug compilation succeeded on December 21. All 18 targeted unit tests passed with no skips (3 OnlineReader, 6 SpeechApi, 6 SpeechChunks and 3 ReplyControls). Live services and phone playback remain untested. Check new and upgraded profiles, key copy and removal, account pagination, custom JSON, a failed test, stopping during a request, pause and seek during prefetch, audio focus loss, narrow screens, large type, RTL and TalkBack. Review billing with a short sample before trying a long reply.

### 2026-12-21 · Tool image grouping

For [#415](https://github.com/antigem/antigem/issues/415), compared the work grouping rule in Mangi-11’s [Eta AgentChatBody.kt](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentChatBody.kt#L1074-L1077) (GPLv3). AntiGem now folds tool attachments with the surrounding work while keeping generated images, direct image outputs, decisions and notices visible. This applies to every agent using the Android chat feed.

Android debug compilation succeeded on December 21. All three `StepGroupsTest` cases passed with no skips. Phone review remains pending. With Fold after set to 2, check that alternating thoughts and screenshots collapse into one pill and that opening the pill and tool card reveals the screenshot.

### 2026-12-21 · Live chat recovery

Automated follow-up on December 21. The Android debug unit test run passed 154 cases, including all eight AGY recovery cases. Two OpenCode tests skipped missing recordings. Three self-contained Codex transcript tests passed and nine requiring absent recordings were excluded. Go tests for the hub, Claude, Codex, DeepSeek Harness and OpenCode passed 117 cases with the live Codex voice test skipped. The phone scenarios and memory measurements below remain open.

Local 3.0.0-beta.1 follow-up. A chat returning after at least 15 seconds in the background requests a fresh page if recent progress is missing. A successful send without a prompt echo or running state gets one read refresh after 10 seconds. Stop and queue actions retain the Phase 5 behavior below. Test an Android task switch lasting two minutes, a new chat with both subscriptions stalled and a local hub exit while replying. Include a manual server stop and confirm it stays stopped. Source changes only.

Compared [Eta’s AgentChatInputBar.kt](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentChatInputBar.kt#L511-L575) and AgentChatBody.kt (GPLv3) with [Phase 5](05-composer.md). AntiGem keeps its taller editor and separate Stop action. The existing banner announces recovery of the open Antigravity chat. The composer keeps drafts and the queue waits for a fresh page before sending. The last confirmed turn stays visible through a temporary disconnect.

Source tests added. Compilation and phone review remain pending. Check a silent build, a connection cut while tools run, a reply completed offline, Stop, switching chats during backoff and an older page open during recovery. Compare peak memory and loaded step ranges on a long chat.

### 2026-12-20 · Shared chat previews and remote reconnects

Compared [Eta’s ChatHistoryPaging.kt](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/ChatHistoryPaging.kt) and AgentChatBody.kt (GPLv3) with [Phase 4](04-messages.md). AntiGem keeps the read-only dialog and uses explicit page controls for a disk-backed JSONL file. Each page prepares its Markdown off the UI thread and displays lazy blocks with the existing gaps and reply actions. Very long messages use selectable text chunks. An entry over 8 MiB has its own warning page. The normal chat keeps automatic history paging.

A disconnected remote monitor shows reconnecting, then offers retry while monitoring continues. A reported stop retains the existing stopped screen. Source tests added. Compilation, tests and phone review remain pending. Review cancellation and replacement, large archives, paging in both directions and switching to an uncached chat during a large server upload.

### 2026-12-20 · Pill tap actions and Settings

Navigation pills opens with Tap action & overview, Main pill & icons, Pages & order, and Position & lock. The Current setup diagram pairs each active pill with the page icons or overview it opens. One radio group replaces the overview switch and access menu. The three saved values keep their meanings. In two-pill mode the position trial can show either control. Dragging inside the trial stays local.

Removed the Settings-only edge grips. The regular pills keep their saved positions, styles and gestures across Settings visits. The active scaffold shares its page with the pill glass. Compared the grouped choices in [Eta SettingsScreen.kt](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/screens/settings/SettingsScreen.kt) and the floating control in [AgentChatBody.kt](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentChatBody.kt#L943-L962) (GPLv3). AntiGem retains its Settings cards, physical edge anchoring and separate overview shortcut.

Added source tests for the saved modes and old search results. Compilation, tests and phone review remain pending. Check all three tap actions, switching while expanded, opening Settings from each pane, drag versus trial drag, lock, Back, TalkBack, RTL, search and glass with both pills visible.

### 2026-12-20 · Navigation pill customization

Settings → Chat & navigation → Navigation pills → Handle & size now offers six designs and four layouts for the right edge. Capsule, Anchored dock and 100% idle opacity preserve the default presentation. The old shared scale seeds the floating pill and expanded icon sizes independently. The edge handle uses its saved size directly. The separate overview pill retains its own size. Direct access to overview hides the layout and icon controls.

The [submitted Sidepill demo](https://github.com/user-attachments/files/36371324/antigempill1.html) supplied the handle silhouettes, layout choices and horizontal swipe interaction. Compared glass, sizing and motion with [Mangi-11’s Eta at 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui) (GPLv3), especially AgentChatBody.kt, AgentChatInputBar.kt, AgentAppShell.kt and GlassBackdrop.kt. AntiGem keeps its own navigation glass, page order, orientation, saved height, locking and double-tap Back. The dock scrolls when needed and keeps the closer reachable. The preview shows overflow counts and handles selections locally.

Added source tests for all 24 preference combinations, migration and bounds. Compilation, tests and phone review remain pending. Check restored sizes, search dependencies, TalkBack, RTL, solid and glass surfaces, opening from both screen extremes, swipe versus drag, and ten pages with the keyboard open in landscape.

### 2026-12-20 · OpenCode browser access

Compared the composer action row in [Mangi-11’s Eta AgentChatInputBar.kt at 0fbbd4b](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentChatInputBar.kt#L447-L483) (GPLv3). AntiGem keeps the taller editor and puts Browser in the existing sliders menu with the globe and dialog actions used for Antigravity and DeepSeek Harness.

The bridge requests a fresh [OpenCode pairing link](https://opencode.ai/docs/cli/web/) only after an action is chosen. The built-in browser follows sign-in to an existing chat. Drafts, external browsers and copied links open the home page. With a remote bridge, only copying is available for use on the server machine.

Source tests added. Compilation, tests and phone review are pending. Check all three actions, the current chat and draft, cancelled pairing, browser choice, expiry and reuse, anonymous API denial and revocation on OpenCode restart.

### 2026-12-20 · Minimized updates

The Termux update header shows the title and Minimize during an upgrade. The terminal provides the output directly, so the separate status row is omitted. REA and the first-install terminal retain their collapsible status. Phone review is pending.

The update terminal opens from the reminder or Terminal settings. Minimize and Back return to the current screen. A static, draggable terminal icon reopens the running session across screen changes. Success clears the icon and shows a message. A failed update keeps an exclamation badge until opened.

Compared the floating icon in [Mangi-11’s Eta AgentChatBody.kt at 0fbbd4b](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentChatBody.kt#L943-L962) (GPLv3). AntiGem uses a stationary 48 dp touch target and stores its dragged position relative to the usable window. Compilation and phone review are pending. Check both entry points, rotation, the keyboard, return from another screen and completion while minimized.

### 2026-12-20 · Termux updates

Settings → Terminal has a searchable Update Linux system action for the installed local Termux runtime. A 30-day notice joins the startup queue. Both routes request consent and open the same live upgrade terminal. The reminder requires typing `iknowtherisk` to skip for 30 days. Outside taps leave both dialogs open. A successful upgrade or confirmed skip starts a new interval.

Compared the update action and confirmation in [Mangi-11’s Eta SettingsScreen.kt at 0fbbd4b](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/screens/settings/SettingsScreen.kt#L392-L424) (GPLv3). AntiGem uses an in-card action and the existing setup terminal overlay. Compilation and device review are pending. Check the time boundary, cancellation, typed skip, runtime changes, search visibility, rotation, terminal reattachment and retry.

### 2026-12-20 · Installer progress

Both installation screens use the standard setup terminal icon. Progress stays in the active checklist row. Compared the separate icon and title in [Mangi-11’s Eta ListEmptyState.kt at 0fbbd4b](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/ListEmptyState.kt#L46-L67) (GPLv3). AntiGem keeps its existing terminal symbol. Compilation and phone review of both screens are pending.

### 2026-12-20 · Linux setup skip and recovery

On 64-bit phones, skipping before installation requires typing `iwillinstallmyselflater` after a warning about unavailable local tools and agents. The 32-bit path keeps one-tap skipping. Choosing a remote connection still goes straight to its setup. After bootstrap, the package picker and recovery screen have no skip action. A short, neutral error message offers Retry and Back. The terminal keyboard retains Ctrl+C and the overlay header has no interrupt shortcut.

Compared the confirm and dismiss actions in [Mangi-11’s Eta SettingsScreen.kt at 0fbbd4b](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/screens/settings/SettingsScreen.kt#L392-L424) (GPLv3). AntiGem uses its setup footer for retry and a scrollable confirmation dialog for skipping. Compilation and phone review are pending. Check incorrect input, dismissal, the 32-bit exception, interrupting through the keyboard, selection retention and retry.

### 2026-12-20 · Required terminal tools

Git, Zsh, ripgrep, OpenSSH, zip and unzip stay locked for new installations. Python and Node.js start checked. Turning off either tool, including through the core-only preset, opens a warning for the affected runtime before applying the change. Cancel keeps the entire previous selection. The typed unlock has been removed.

Compared the grouped choices and confirm/cancel actions in [Mangi-11’s Eta SettingsScreen.kt at 0fbbd4b](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/screens/settings/SettingsScreen.kt#L392-L424) (GPLv3). AntiGem uses its existing setup cards and a single warning when both runtimes are deselected. Compilation and phone review are pending. Check individual and combined warnings, cancellation, restore defaults and retry.

### 2026-12-20 · Onboarding actions

The Welcome feature card uses a 1 dp theme outline over the page background. Primary actions keep their glass capsule. Secondary setup actions, including Change source, Skip for now and Skip safety check, use plain text with press feedback and a 48 dp minimum target. The safety confirmation and skip behavior are unchanged.

Compared the secondary text colors and action hierarchy in Mangi-11’s [Eta SpeechControls.kt at 0fbbd4b](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/SpeechControls.kt#L730-L752) (GPLv3). The unfilled secondary actions and outlined Welcome card follow the requested AntiGem treatment. Compilation and phone review are pending. Check both themes, paired actions with long translations and the safety confirmation.

### 2026-12-20 · Termux setup

New installations use the latest compatible official Termux APT bootstrap for the APK architecture. The installer checks release size and SHA-256 before extraction. Onboarding and the local tools dialog share the package picker, locked core tools and typed warning. An unfinished package step keeps the base available for retry. Archive restores and Ubuntu retain their own flows.

Compared Mangi-11’s [Eta at 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui) (GPLv3), including AgentAppShell.kt, TopBarBackdrop.kt, GlassBackdrop.kt, AgentModelPicker.kt, AgentChatBody.kt, AgentChatInputBar.kt and SettingsScreen.kt. AntiGem keeps SetupPage’s scroll capture, glass action capsules, solid fallback and step indicator. The preview reads the existing emulator. Only the expanded dialog attaches the native terminal, using the same controls as REA. Download and extraction retain a read-only log.

The Zsh profile and plugin revisions came from the requested read-only ADB access to ai.antidev. Package paths adapt to each build. Compilation, tests and installation were not requested. Next review covers both ABIs, incorrect confirmation, Ctrl+C during upgrade and install, manual recovery, rotation, restart, resuming through Settings, ZIP restore and glass disabled.

### 2026-12-20 · Percentage blur

Android’s Glass & motion slider now adjusts blur from 0% to 160% in 1% steps. Existing Light, Standard and Strong preferences map to 45%, 100% and 160%. Reset works in both glass styles. Desktop keeps its preset menu and supplies the equivalent percentage to the shared renderer.

Compared the separate header band and button backdrops in Mangi-11’s [Eta TopBarBackdrop.kt at 0fbbd4b](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/TopBarBackdrop.kt) (GPLv3). AntiGem scales the radius and avoids adding Miuix’s fixed underlay blur to the custom band. At 0% the header keeps its readable solid backing. Other panels retain glass color and any enabled refraction.

Added source tests for saved values, limits and panel radii. Compilation, tests and phone review are pending. Check the preview while dragging, persistence after release, reset and header readability at 0%.

### 2026-12-20 · Liquid glass and preview

For [issue #394](https://github.com/antigem/antigem/issues/394), Android keeps the saved Glass effects choice and the three blur strengths. Liquid glass starts off, including after migration from the old LIQUID preference. Enabling it requires typing `iknowitmaycauselag` after a performance warning. Turning off either switch clears consent and retains the adjustment values.

The shared renderer applies saturation, refraction and tint to existing sampled controls, menus, sheets, composer and navigation pills. Liquid uses 30% of the standard panel radius at each strength to retain detail at the rim. Progressive bands keep their existing blur. Miuix 0.9.5-rc06 disables shading inside GlassIconButton, so Liquid uses a shaded panel in the shared circle button. Ordinary Material controls and surfaces without a backdrop retain their existing treatment.

Compared Mangi-11’s [Eta revision 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui) (GPLv3), particularly AgentAppShell.kt, GlassBackdrop.kt, TopBarBackdrop.kt, AgentChatBody.kt and AgentChatInputBar.kt. AntiGem retains its header controls, editor size and separate backdrop layers. The optical adjustments and paired sunset preview are local additions using [Miuix glass](https://compose-miuix-ui.github.io/miuix/guide/glass) and its material API (Apache 2.0). The preview draws its synthetic scene directly into the blur pass and keeps slider drafts local until release.

Added source tests for defaults and optical units. Compilation, tests and device review remain pending. Check the first visible frame, rejection of incorrect confirmation text, toggling either switch, restart persistence, search redirects, text contrast and scrolling performance with both glass styles.

### 2026-12-20 · 8.6–8.7 follow-up · Installer scrolling and terminal drawer

[Issue #350](https://github.com/antigem/antigem/issues/350) shows the v2.0.9 installer clipping the Base Minimum option and hiding the bottom actions. The old dialog scrolls only its log. Since the 8.6 rewrite, the Settings entry uses the shared installer with a vertically scrollable body that includes the source choices and bottom actions. Reviewed the released and current source. Phone review is pending.

The shared terminal drawer now shows Keyboard, New session and Close all in the main app, floating window and standalone terminal. Terminal preferences are available from Settings → Terminal. The drawer keeps its Termux layout. Compared the installer’s scroll structure with the bounded dialog content in [Mangi-11’s Eta ItemDescriptionDialog.kt at 0fbbd4b](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/ItemDescriptionDialog.kt#L38-L68) (GPLv3).

Phone review should compare the drawer across terminal entry points and scroll the installer to Install and Cancel with large text or a short window.

### 2026-12-20 · Phase 4 follow-up · Chat text direction

The English replies shown in [issue #330](https://github.com/antigem/antigem/issues/330) inherited the Arabic interface’s RTL direction. Reply prose now uses the first strong character to determine its direction, with the interface direction as a fallback. Code uses a left-to-right base direction. Code blocks scroll from the first column in chat and fullscreen, and fullscreen line numbers sit on the left.

Compared the horizontal code viewport in Mangi-11’s [Eta MarkdownContent.kt at 0fbbd4b](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/markdown/MarkdownContent.kt#L288-L334) (GPLv3). AntiGem applies its own text-direction rules and scopes the left-to-right layout to the code viewport.

The user confirmed the floating page switcher is visible. The text changes await compilation and a phone retest with English and Arabic replies, a number-leading code line, and a long code line in both code views.

### 2026-12-20 · Phase 4 follow-up · Copy reply text

The Android chat copy action keeps the reply’s Markdown and code and omits embedded thinking, tool calls, structured errors and memory blocks. Eta copies the answer field directly. AntiGem uses the same marker and fence rules as its Markdown renderer to extract text from stored replies. [Mangi-11’s Eta ChatMessageItem.kt at 0fbbd4b](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/ChatMessageItem.kt#L895-L925) (GPLv3).

Like Read Aloud, Copy prepares the reply on a background dispatcher. Copy counts only retained text against the existing 250,000-character clipboard limit and skips metadata payloads by reading their delimiters. Added source coverage for large hidden payloads and oversized visible replies.

Source changes await a build and phone retest. Copy a reply with thinking, tool calls and fenced code, then paste it into an editor and compare the text and indentation.

### 2026-12-20 · Phase 5 follow-up · Codex queue steering

The queued-row arrow sends one selected message to the active Codex turn. The optional Codex choice in Message queue settings also steers new composer sends. Queue is the default and existing rows continue to wait for normal delivery. The other agent backends offer Stop and send when they expose an interruptible reply. Codex binds each steering attempt to the current thread and turn, keeps a message queued if the target changes before delivery, and retains unconfirmed messages for review.

Compared the per-row action with `ui/components/chat/AgentChatQueueStrip.kt` and the composer controls in `ui/components/chat/AgentChatInputBar.kt` from Mangi-11’s [Eta revision 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95), GPLv3. AntiGem keeps its existing arrow, separate Stop button and taller editor. Codex uses AntiGem’s existing Codex `turn/steer` request.

Added source tests for a selected row, composer steering and turn changes. Builds, tests and device checks are pending.

### 2026-12-17 · Phase 5 follow-up · Stop and send

AntiGem’s app queue keeps the row-specific action from Mangi-11’s [Eta revision 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95), in `ui/components/chat/AgentChatQueueStrip.kt`, `ui/state/AgentAppState.kt` and `ui/state/AgentMessageQueueReducer.kt`. AntiGem keeps the existing ↑, composer and taller editor. During a live reply the arrow uses AntiGem’s Stop dialog with a tool interruption warning. Confirming reserves only the chosen row, waits for cancellation and sends it with its attachments. Automatic delivery waits for the replacement reply. Idle ↑ sends directly. DSH requires the updated bridge and companion plugin for turn-only cancellation.

Source changes and queue unit tests added. No builds, tests or device checks run. Next review should cover Cancel, Stop and send during a long tool call, and the remaining queue after the replacement reply on each agent.

### 2026-12-15 · Phase 0

The [baseline record](00-baseline.md) covers the existing header, composer, agent controls and history, plus the dependency checks. Added a standalone [debug sample](../../scripts/eta-ui-probe) and [measurement helper](../../scripts/eta-ui-probe/measure.py). AntiGem's main project and app sources are unchanged.

- **Build.** The pinned Miuix version failed with compile SDK 37.1 and Kotlin 2.3.20. The isolated project built with compile SDK 37.2 and Kotlin 2.5.0. The merged manifest retains min SDK 24 and target 28.
- **Integration risk.** In a temporary AntiGem copy the dependency, manifest and search index checks passed. The extra full-source Kotlin compile was stopped under sustained 4 GiB heap pressure. Repeat that check with sufficient compiler memory before changing the app toolchain.
- **Measurements.** The one-line AntiGem composer has a calculated 120 dp minimum. The helper passed a synthetic histogram and log-filter test and rejected an idle interval. A live AntiGem Dev run, matched phone captures and pre-Android 13 runtime coverage remain outstanding.
- **Phone steps.** Use synthetic content in the separate **AntiGem UI Probe** app.
  1. Scroll the sample behind the title. In Live glass mode, only the background should soften. The title and input should stay sharp.
  2. Type three lines. Tap the top-left theme icon. The colors should switch without losing the draft. Compare the one-line input with the existing AntiGem composer.
  3. Open the three dots and turn blur off. The menu should open from the button. Basic surface should keep the same layout and scroll position. Reopen the menu to turn blur back on. On unsupported devices expect Blur unavailable and a usable solid menu.
  4. Add a local note with the arrow and use both jump actions. The note should appear once, and the first and last messages should be readable clear of the controls.
- **User result.** The sample worked, but a solid strip interrupted the blur behind the status bar.

### 2026-12-15 · Phase 0 status bar retest

- **Fix.** In `ProbeActivity.kt`, let the scrolling layer and header fade reach the top of the window. Reserve the status bar inset for the header controls and the list’s initial padding. Keep side, keyboard and bottom insets.
- **Checks.** Built, verified the APK signature, updated only `ai.antigem.uiprobe` on the physical Android 16 phone and launched it. Observed scrolled text soften behind the system icons in light and dark mode. Header controls stayed below the icons.
- **Phone check.** Scroll a message behind the clock in both themes. Check for a continuous fade and legible system icons. Awaiting user confirmation.

### 2026-12-15 · Phase 1 appearance and type

The user requested Phase 1 after the Phase 0 retest. The baseline measurements and older-device coverage in [the baseline record](00-baseline.md) are still outstanding.

- **Toolchain.** Updated the shared version catalog and app build configuration to Kotlin 2.5.0 and compile SDK 37.2 for Miuix UI 0.9.5-rc06. Removed the probe’s redundant Kotlin override. Minimum SDK 24 and target 28 remain unchanged. The shipping app does not yet depend on the live blur or glass modules. The single Glass effects switch currently controls the existing surface treatment. Phase 2 adds live sampling and runtime shader gating.
- **Appearance.** `EtaAppearance.kt`, `Theme.kt`, `ThemeManager.kt` and `AuthPreferences.kt` provide System by default, two classic schemes and ten Monet palettes with System or eight accent seeds. Pre-Android 12 System accents use Blue. Miuix uses purple on those systems by default, so AntiGem passes Blue explicitly. Dark Monet supports pure black. Chat and history share the local scheme, while Settings uses the base scheme.
- **Migration.** The Themes and Appearance pages, quick panel, onboarding, widgets, mini apps, Jarvis and Theme MCP use the new choices. The old IDs, custom presets and pictures remain on disk. Wallpaper loading, picker links and search entries were disconnected. Terminal colors and independent text and agent settings retain their existing adapters.
- **Type.** `ChatType.kt`, the header, history rows, user messages, Markdown, thought summaries, code blocks and composer use the Phase 1 metrics. The shared renderer uses the new prose metrics inside the feed. Streaming thoughts and mixed blocks outside the read-only thought renderer keep a plain text fallback. Highlight caches include palette changes.
- **Source and licenses.** Adapted the theme selection, palette mappings, chat overrides and text metrics from Mangi-11’s [Eta revision 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95) on 2026-12-15. Upstream files under `app/src/main/kotlin/io/github/mangi/eta/` are `data/model/AppearanceSettings.kt`, `ui/app/AgentAppTheme.kt`, `ui/screens/settings/AppearanceSettingsScreen.kt`, `ui/markdown/MarkdownStyle.kt` and `ui/components/EtaFonts.kt`. The adaptations use AntiGem preferences, Material components and existing rendering paths. Both projects include GPLv3. The two unmodified JetBrains Mono NL fonts from Eta’s `app/src/main/res/font` are covered by [SIL OFL 1.1](../../app/src/main/assets/licenses/jetbrains-mono-OFL.txt). Miuix is by the compose-miuix-ui contributors, [Apache 2.0](../../app/src/main/assets/licenses/miuix-Apache-2.0.txt).
- **Verification status.** Source review only. Added `EtaAppearanceTest.kt` for legacy keys, hidden selections, classic colors and Monet interpolation. No tests, Gradle tasks, compilation, APK generation or phone runs were performed for Phase 1. The previous full-source compiler memory issue remains unresolved. Do not infer a passing build from the probe.

**Phone checklist for AntiGem Dev**

1. Open a chat with a code block, leave a draft, open the sidebar and use its theme panel to switch Light, Dark and Auto. Expect a pale gray or charcoal chat, a distinct sidebar, readable code and icons, and the same draft and scroll position.
2. Open Settings → Themes and enable Monet. Try a palette and accent. Turn on pure black in Dark, then switch to Light. Only dark Monet should become black. Turn Monet off and on and check that the choices return in the drawer too.
3. In Settings → Appearance change app and chat text sizes separately. Check a popup, the editor and history against the messages. Inspect a heading, a table, an expanded thought and code containing `!=`, `->`, wide characters and emoji.
4. Restart twice. Expect saved mode, sizes, palette and agent choices to persist. On an upgrade, the old wallpaper should stay hidden. Search for “accent color” and confirm it leads to the control or the Monet switch.

**User result** — The user requested Phase 2 without reporting individual phone results.

### 2026-12-15 · Phase 2 glass and interactions

- **Control and compatibility.** Reused the migrated `chat_effects` preference in `ModernUi.kt`. The searchable Appearance switch now says **Blur effects**. Added the pinned Miuix glass, blur and material modules in the catalog and app dependencies, and the blur-only manifest override. API 33, window acceleration and runtime shader support gate live rendering. The saved choice remains independent of the current window.
- **Rendering.** `ChatBackdrop.kt`, `ChatGlass.kt`, `ChatScreen.kt`, `ChatHistoryDrawer.kt` and `PromptNavigator.kt` measure the existing bars, extend the lists under them and account for the covered rows. Chat and history use separate page sources. The window records a scene below the menu host on demand. Menu and sheet lifetimes signal demand directly, with a single 350 ms idle timeout and immediate disposal on blur-off. `MainActivity.kt` and `FloatingChatActivity.kt` report when chat is hidden. `ChatWebViewCache.kt`, `CodeBlock.kt`, `MarkdownContent.kt` and `VideoPlayerUi.kt` mark embedded content for local fallback.
- **Interactions.** `ChatMenuHost.kt`, `ChatMenu.kt`, `ChatChoices.kt`, `ChatInputBar.kt`, `AttachmentSelectorBottomSheet.kt`, `ModernUiCard.kt`, `ThemeGallery.kt` and the agent control strips and model pickers share anchored actions and selection feedback. Large, grouped or restricted model lists retain their full picker. Short lists offer the full picker as well. Basic menus use Compose scale and fade because the library can blur transitions even without a backdrop. Existing Material dialogs stay solid. `BouncyOverscroll.kt` uses the existing fling remainder for chat and history. Successful copy feedback covers messages, code, feed selection and conversation IDs.
- **Reference.** Adapted the layer separation, on-demand scene and band treatment from Mangi-11’s [Eta revision 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95), `ui/components/GlassBackdrop.kt` and `TopBarBackdrop.kt`, on 2026-12-15. The implementation uses AntiGem’s existing Material scaffold and picker callbacks. Miuix 0.9.5-rc06 is covered by the existing [Apache 2.0 notice](../../app/src/main/assets/licenses/miuix-Apache-2.0.txt).
- **Verification outstanding.** No verification commands or device runs. The production manifest merge, full debug build, API 24 cold launch, shader-free basic-mode trace, sheet sampling across windows, popup focus and fling feedback are unverified. The phase 0 probe does not cover these app changes. Keep minimum-API compatibility as a release blocker.

**Phone checklist for AntiGem Dev**

1. In Settings → Appearance, enable **Blur effects** on a supported Android 13+ phone. Scroll a long chat and open history. Text should soften behind the header, composer and history bars. Controls, caret and system icons should stay sharp. A short history should have no active edge bands.
2. Leave a draft and scroll up during a reply. Turn blur off, then return. Check the same reading position, draft and legible solid controls. Reopen the app and check persistence. On older or unsupported devices expect a disabled switch with an explanation and usable menus.
3. With the keyboard up, tap **+**, model and effort. Check the selected value, scrolling and access to full pickers. Try header More, long-press a history row and change an Appearance value. Dismiss by tapping outside, Back or Escape. Check D-pad focus return and repeat with animations disabled.
4. Copy a selection, change a switch and fling into each list edge. With system feedback enabled, expect one cue per action and no repeated buzzing. Repeat in the floating chat. If both windows are available, toggle blur in one with a menu open in the other and check selection and focus.

**User result** — Awaiting reply. Record failures and retest before continuing to Phase 3.

### 2026-12-15 · Phase 2 debug manifest failure

- The user reported `NOT_FOUND_ERR` in `:app:processDebugMainManifest`. The existing daemon log contains no stack trace.
- Removed the comment directly above `<uses-sdk>` in `app/src/main/AndroidManifest.xml`. With the empty debug overlay as the merge root, the imported comment can become the first child. Manifest merger 32.5.1's `PostValidator.reOrderUsesSdk` can then remove its own insertion reference. Keep the blur override as the first child without a leading comment. SDK levels and the debug shared-user rule are unchanged.
- No Gradle or verification commands run. Retest `:app:processDebugMainManifest` first, then resume the Phase 2 build and phone checklist.

### 2026-12-15 · Phase 2 D8 failure

- The user's next debug build reached `:app:dexBuilderDebug`. D8 rejected a `NON_LOCAL_RETURN` marker with the method name `<anonymous>` in `ChatMenuHostKt.class`.
- Replaced the two labeled returns in `ChatMenuHost.kt` with conditional rendering around the anchor and panel measurement steps. The exact source of the marker and the fix remain unconfirmed.
- No verification commands run. The next affected task is `:app:dexBuilderDebug`.

### 2026-12-15 · Phase 2 chat startup crash

- AntiGem Dev launched on the user's Android 16 OnePlus CPH2487 and crashed while creating `ChatScreenKt$$ExternalSyntheticLambda82` at the outer `CompositionLocalProvider` in `ChatScreen.kt:2143`. OpenCode was the active agent.
- Split the main chat into a separate composable lambda alongside the drawer content. This reduces the number of values passed to each generated constructor while retaining the same providers, drawer and overlay order. An oversized constructor is the suspected cause.
- No build or runtime verification performed. On the updated debug build, start with the same OpenCode chat, open history and Settings, then return to chat. If startup succeeds, resume the Phase 2 checklist.

### 2026-12-15 · Phase 2 new-chat comparison

- Captured Eta first and AntiGem Dev second in the dark theme on the OnePlus CPH2487. The running Dev app showed the OpenCode welcome screen. This does not establish a cold-start result. The original 1240 × 2772 screenshots and comparison viewer are local in `output/eta-ui/comparison-KXiCkz/`.
- The user reported good blur but flatter buttons and input. Eta’s `AgentChatBody.kt` records the chat canvas before choosing empty or populated content. AntiGem’s `ChatScreen.kt` required a nonempty message list and attached the page source only to the list. Updated it and `ChatBackdrop.kt` to give welcome, setup, error and empty loading states the same glass source while preserving the current insets. Source reference is Mangi-11’s Eta revision `0fbbd4b` in the ignored `.references/Eta/` checkout.
- Phase 3 still owns the circular side buttons and centered title and project. Eta’s empty screen actually shows a centered model pill and More. Adapt those slots for AntiGem’s project, agent dot and New chat action. Phase 5 owns the input shape, gradient, padding and action icons while retaining the taller editor.
- The screenshots predate the change. No build, install or post-change verification. On a supported phone, enable Blur effects and compare the editor rim and project pill before and after the first message. Turn blur off and confirm that both use the solid fallback without moving the welcome content.

### 2026-12-15 · Phase 2 sidebar status bar

- The user saw the history blur stop below the status bar. In `ChatHistoryDrawer.kt` the drawer now handles only the side and bottom insets. In `ChatBackdrop.kt` the measured header controls take the safe top inset and existing 3 dp gap. The list and blur extend behind the system icons, following Mangi-11’s Eta revision `0fbbd4b` in `ConversationPaneChrome.kt` and `ConversationPanePanel.kt`.
- No verification commands or device run. With blur enabled, scroll a long history behind the clock. Expect a continuous fade, sharp system icons and controls below the status bar. Return to the top and confirm the first row remains clear of the header.

### 2026-12-15 · Phase 2 approval and Phase 3 dependencies

- The user approved moving on from Phase 2. The sidebar and empty-chat retests have no separate reported outcome.
- At the user's request, reviewed Phases 0–7 together. The app and probe now use the same `libs.bundles.eta.chat` in `gradle/libs.versions.toml`, `app/build.gradle.kts` and `scripts/eta-ui-probe/build.gradle.kts`. It includes Miuix UI, icons-symbol, glass, blur, material, squircle and core at 0.9.5-rc06 and AndroidX Navigation Event Compose 1.2.0. Several were already transitive dependencies. Symbols are used throughout the pass, squircle surfaces in Phases 4–6 and navigation events in Eta's pane Back handling. The existing Markdown, math, media and test libraries cover the other planned work. No further dependency edits are planned for this guide.

### 2026-12-15 · Phase 3 chat frame and header

- **Reference and attribution.** Adapted Mangi-11's [Eta revision 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95) on 2026-12-15, GPLv3. Under `app/src/main/kotlin/io/github/mangi/eta/ui/` the sources are `app/AgentAppShell.kt`, `components/{TopBarBackdrop,TopBarButtons,AgentModelPicker,SymbolIcons,GlassBackdrop}.kt`, `components/pane/ConversationPaneChrome.kt`, `components/chat/AgentChatBody.kt` and `layout/AdaptivePageLayout.kt`. The symbols and controls use the pinned Miuix modules under the [Apache 2.0 notice](../../app/src/main/assets/licenses/miuix-Apache-2.0.txt). The pre-change images in `output/eta-ui/comparison-KXiCkz/` informed the work. No updated capture was made.
- **Header.** `ChatHeader.kt`, `ChatCircleButton.kt` and `ChatBackdrop.kt` use Eta's 60 dp row, 12 dp margins, 44 dp glass buttons and 28 dp symbols. Buttons sample the progressive band. Basic mode uses a solid rimmed circle. The larger measured action group reserves space on both sides. AntiGem's fading title and project/status replace Eta's model pill, including in a fresh draft. The dot, project picker, eligible title long press, nested Back, setup tip and running indicators remain. The screen-awake explanation opens in a scrollable dialog. Compact layouts also offer secondary actions in More.
- **Navigation.** `ChatScreen.kt`, `ChatHistoryDrawer.kt`, `TeamChatScreen.kt`, `AuthPreferences.kt`, `SettingsDialog.kt` and the English header hint use More by default and retain saved shortcuts. New chat is first in More, direct in history and available as a pinned button. Extra buttons move to More in saved order. Conversation actions keep their original eligibility and confirmations. `ChatViewModel.kt` keeps pending copies and unsent attachments with the in-memory draft across switches. Agent handoffs retain their existing carry behavior.
- **Frame.** `ChatFrame.kt` and `ChatScreen.kt` measure the header and complete footer through the scaffold. The list extends behind both, with 10/14 dp additional clearance, a 1 dp end marker and an 820 dp content cap. Selection, prompt controls and suggestions use the clear area. The keyboard and navigation bar share one bottom inset. The frame uses Eta's footer fade now, leaving capsule styling and the taller editor for Phase 5. Welcome content has a 620 dp cap and yields artwork below 420 dp. `PromptNavigator.kt`, `ChatJumpButton.kt` and `JumpButtonSetting.kt` use the scroll limit and a centered 40 dp default control with an 18 dp arrow, 8 dp clearance, Regular shadow and Eta's fade and scale timings. Saved offsets, opacity and idle settings remain available.
- **Outstanding.** No builds, compilation, tests, installs, verification commands or device runs. Dependency resolution, older Android behavior, gesture handling, draft switches during uploads and visual parity are unverified.

**Phone checklist for AntiGem Dev**

1. Enable Blur effects on a supported phone. Open a new chat. Check the circular sidebar and More buttons, centered title and project line. Tap the dot for status and the project for the picker. Send a message. The project should now open status where available and never switch the active workspace.
2. Leave a draft with a file in an existing chat. Try More → New chat and the history New Message button. Each should switch once without carrying that file or stopping work. Return to the previous chat and check the draft. Pin New chat and several shortcuts in Appearance. Check the title stays centered and surplus actions are reachable in More.
3. Scroll a long reply from start to end. Both ends should clear the bars. Open the keyboard, grow and expand the editor, then collapse it while reading older text. Check the same passage, selection and horizontal code scrolling. Jump to latest during streaming and check the tail follows once.
4. Long-press an eligible title, inspect the running-work explanation, open a subagent and use Back. Check the read-only note, floating window controls and a narrow window. Disable blur and check the same actions with solid circles.

**User result** — Awaiting reply. Record issues and retest before starting Phase 4.

### 2026-12-15 · Keyboard movement while opening menus

- The user reported that opening a chip with the keyboard visible causes a second movement across the app. The symptom predates the redesign. A likely cause is a popup or sheet measuring its opening position while the keyboard changes the available space.
- Added shared Material dropdown and bottom sheet handling in `ui/components/ImeOverlays.kt`. Touch dropdowns keep the editor's keyboard where possible. Focus-taking menus and full sheets request dismissal and wait for current and target insets to settle before opening. The wait applies only at entry, with a 700 ms fallback for stale insets. An already closed keyboard adds no delay. The terminal's existing non-focusable menu remains independent.
- `ChatMenuHost.kt` uses the same timing for the anchored glass and basic paths. `ChatScreen.kt` delegates model and thinking sheet dismissal timing to the shared implementation. No dependencies changed.
- No build, verification commands or device runs. The reported motion and fix remain unconfirmed on a phone.
1. Type a draft in a new chat. Open a short Effort menu or **+**. Expect the keyboard to remain visible and the menu to open once. Dismiss and check the draft.
2. With the keyboard up, open the agent, approvals and full model pickers. Expect the keyboard to close and each sheet to settle in one motion. Use model search and confirm the sheet stays open.
3. Repeat with the keyboard down, with blur off, and in another screen such as Files or Settings. Check immediate opening, outside tap, Back and selection.

### 2026-12-15 · Dropdown compile failure and composer controls trial

- **Reported build failure.** The user's `:app:compileDebugKotlin` failed in `GitSourceControlView.kt` at lines 229 and 325. The shared dropdown migration renamed two early returns inside ordinary Material menu items. Restored both labels to `return@DropdownMenuItem`. Compilation after the correction remains unconfirmed.
- **User choice.** Implemented option 1 ahead of the rest of Phase 5. `AgentControlMenu.kt`, `ChatChoices.kt`, `AgentPicker.kt`, `ChatInputBar.kt` and `ChatScreen.kt` replace the scrolling chip strip with a sliders button next to **+**. The new-chat agent picker remains separate. The menu uses the existing anchored glass or solid host. Short effort lists and the Claude subagent tree expand inside it. Binary switches stay open. Detailed pickers retain the keyboard handoff. The model label stacks quota below the name when space is tight.
- **Agent behavior.** Adapted `AgyChatControls.kt`, `ClaudeChatControls.kt`, `OpenCodeChatUi.kt`, `CodexChatUi.kt`, `DshChatUi.kt`, `LocalChatUi.kt` and `PromptNavigator.kt`. Mode indicators use agent-specific colors and status descriptions. The agent listeners, full pickers, approval checks and dialogs live outside the popup. Tap Prompts for the list or hold for the arrows. The rest of Phase 5 and Phase 4 are still pending.
- **Attribution.** AntiGem's popup layout is original. The Tune symbol and press, anchored popup and selection patterns follow Mangi-11's [Eta revision 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95), GPLv3, `ui/screens/providers/ProviderModelsTab.kt` and `ui/components/chat/AgentChatInputBar.kt`, adapted 2026-12-15. Uses the existing Miuix symbols and glass bundle. No dependency changes.
- **Verification outstanding.** Updated `NewChatAgentPickerTest.kt` for the composer button, toggle, and single action. No builds, tests, installs, verification commands or device runs.

**Phone checklist**

1. In a new chat, type a draft and tap the sliders next to **+**. Expect a single popup, no horizontal control strip, and no change to the keyboard or draft. Try a toggle and expand Effort. Check selected values, the full picker and return to the editor.
2. Switch agents. Check that only supported actions appear, including permission modes, context, local settings or subagents as applicable. In an existing chat, tap Prompts and then try its long press.
3. Scroll and open the controls during a reply. Check Stop, queueing, restricted actions, large text and a narrow window. Repeat with blur off and check Back and outside dismissal.

**User result** — Awaiting the user's build and phone results.

### 2026-12-15 · Revised dropdowns, floating navigation and input surround

- **User feedback.** Inline reasoning choices were hard to scroll and tap. The user requested short dropdowns for simple choices, a taller controls menu, a narrower and taller header More menu, glass navigation pills and a seamless background around the curved composer.
- **Controls.** `AgentControlMenu.kt`, `ChatMenu.kt`, `ChatMenuHost.kt` and the Antigravity, Claude Code, OpenCode, Codex and DeepSeek Harness controls now show one list at a time at the sliders anchor. Choice names and a checkmark replace inline expansion and explanatory sheets. Back and Escape return to the main controls. The agent controls cap is 620 dp with 44 dp rows or 48 dp with TalkBack. Antigravity Custom opens Settings. Running restrictions, model-specific options, subagents and provider confirmations remain. The full model picker, local configuration and context dialogs remain separate.
- **More.** `ChatHeader.kt` and `ChatHistoryDrawer.kt` request 176 dp for New chat alone or 248 dp for longer lists at normal text size, allowing up to 304 dp as text scales. The height cap is 720 dp. Both menu hosts constrain these sizes to the available window and keyboard space.
- **Navigation.** `MainActivity.kt`, `ChatBackdrop.kt`, `PageOverview.kt`, `FloatingSwitcherWidget.kt` and `PromptNavigator.kt` share the header button material, stroke and Regular shadow. The main and overview pills sample the visible Compose page. Chat and history reuse their existing sources. Private Space, the overview, native IDE, browser and terminal pages, and unsupported or blur-off windows use a themed solid fallback. The widget retains its gestures and saved position.
- **Input.** In `ChatInputBar.kt` removed the full-width surface color under the capsule. The margins now expose the existing chat fade. The input keeps its taller editor, with 24 dp corners, 14 dp top and side margins and 10 dp bottom margin.
- **Attribution.** Adapted the control glass and input surround from Mangi-11's [Eta revision 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95), GPLv3, `ui/components/pane/ConversationPaneChrome.kt`, `ui/components/chat/AgentChatBody.kt` and `AgentChatInputBar.kt`. Menu dimensions and choice navigation are AntiGem adaptations. No dependency changes.
- **Verification outstanding.** Extended `NewChatAgentPickerTest.kt` with choice navigation and selection. No builds, tests, installs or verification commands were run.

**Phone checklist**

1. With a draft and keyboard open, tap sliders and choose Reasoning. Only its choices should remain. Use Back, then select a value and reopen to check the mark. Repeat with permissions or mode. In Antigravity check Default, Full machine, Turbo and Custom. Custom should open Settings.
2. Open More on a new chat and a long existing chat. Check width, bottom action access and keyboard clearance. Repeat in a narrow window.
3. Scroll behind the editor in light and dark modes. Check all four corners for a continuous fade without a rectangular cutoff.
4. Move the navigation pill across text. Try expand, double-tap, drag and lock. Check prompt arrows and the solid fallback with Blur effects disabled.

**User result** — Awaiting reply.

### 2026-12-15 · Header More menu height

- The user confirmed the agent dropdowns work and requested a taller header More menu only. Miuix 0.9.5-rc06's `GlassPopupColumn.kt` samples eight direct children for intrinsic height. Dividers and the title counted toward that limit, so increasing only the maximum height left later actions behind a scroll.
- In `ChatHistoryDrawer.kt`, `ChatHeaderActionsMenu` now groups all its rows in one measured column. Menus with conversation actions request at least half the window height when space permits. The shared host still limits the menu to the safe area and keyboard. A fresh chat with only New chat stays compact. Width and agent menus are unchanged.
- No build, test or verification commands run. On an existing chat, open More with the keyboard closed and then open. Check that the action list uses the available height and the last action stays reachable. Repeat with blur off.

### 2026-12-15 · Chat sidebar icon

- At the user's request, restored AntiGem's three-line Material Menu icon in the chat and Teams headers. `ChatCircleButton.kt`, `ChatHeader.kt` and `TeamChatScreen.kt` keep the 28 dp icon slot and 44 dp glass circle adapted from Mangi-11's [Eta AgentAppShell.kt](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/app/AgentAppShell.kt). Nested chats still use Back.
- No verification commands run. On the phone, tap the three lines to open history from chat and Teams.

### 2026-12-15 · New-chat agent dropdown

- Replaced the compact selector's bottom sheet in `CompactAgentPicker.kt` with the shared anchored menu. `ChatMenuHost.kt` supports centered placement in glass and solid modes. Other menus retain end alignment. The picker keeps the current selection, agent status, hold-and-slide gesture and Teams and Jarvis shortcuts. The full badge row remains unchanged.
- Adapted the centered anchor and matching trigger visual from Mangi-11's [Eta AgentModelPicker.kt at 0fbbd4b](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/AgentModelPicker.kt), GPLv3. AntiGem uses a 280 dp width and a 520 dp height cap, constrained by available space.
- No builds, tests, installs or verification commands run. In a new chat, type a draft and tap the agent pill. Check centered placement, keyboard retention, selection and draft preservation. Try Back, hold and slide, and the solid fallback.

### 2026-12-15 · Instant jump to latest

- The user reported lag when tapping the down arrow far from the end of a long chat. Restored AntiGem's instant `scrollToItem` in `ChatScreen.kt` in place of the animated scroll adapted from Mangi-11's [Eta AgentChatBody.kt](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentChatBody.kt). Kept the bottom anchor after the optional working row, the button's fade and scale, and stream following.
- No build, tests or verification commands run. From the first message of a long chat, tap the down arrow. Expect the latest message immediately and continued following during a reply.

### 2026-12-15 · Agent picker close animation

- The user saw selection close immediately while outside dismissal animated. Switching agents recreated the draft and removed the conversation-scoped anchor. In `CompactAgentPicker.kt` the checkmark and pill preview now update immediately. The selection runs once when the popup releases its anchor after the exit animation. Switching chats or removing the picker cancels the pending choice. Hold-and-slide keeps its direct action.
- Adapted the pending selection pattern from Mangi-11's [Eta AgentModelPicker.kt](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/AgentModelPicker.kt), GPLv3, using AntiGem's menu lifecycle for timing.
- Added a regression case to `NewChatAgentPickerTest.kt`. No build, tests or verification commands run. Compare selecting a different agent with tapping outside in both blur modes. Check the return animation, draft retention and single selection with system animations disabled.

### 2026-12-15 · Phase 4 message rendering

**Phase 3 result.** The user approved proceeding to Phase 4. Keep the three-line glass header, project and navigation controls, sliders dropdown, animated new-chat picker dismissal, transparent input surround and instantaneous jump to latest. During Phase 4 the user explicitly requested keeping AntiGem’s animated “-ing” working indicator. Its implementation and the working-row visibility rule are unchanged.

- **Prompt and actions.** `MessageBubble.kt`, `ChatActionIcons.kt` and `ReadAloudUi.kt` use the 20 dp inset, 316/520 dp cap at 600 dp, asymmetric 22/4 dp corners, 16/10.5 dp text padding and 6 dp attachment gaps. One image uses its decoded aspect ratio. Multiple images retain AntiGem’s grid, audio and file cards retain their handlers, and attachment-only posts have a separate actions control. A tap shows actions. Long press remains reserved for feed selection, with TalkBack actions available directly. The outline marks the edit confirmation while the prompt is still present. AntiGem rewinds the prompt into the editor on confirmation. Prompt retry is limited to Antigravity and Local, which accept prompt IDs. Other agents regenerate from the answer. Standalone prompt deletion has no equivalent callback. Checkpoint restore and edit retain their own eligibility and confirmation.
- **Answer and Markdown.** `ChatScreen.kt`, `MessageMotion.kt`, `MessageStyle.kt`, `MarkdownContent.kt` and `CodeBlock.kt` apply shared type, ink, inline styles and density-scaled gaps across keyed blocks. Continuations and nested list markers keep their depth. The feed uses measured 72–260 dp table columns, one horizontal scroller, start-side quote rails, labeled alerts and 12 dp code squircles. Code keeps the original highlighting cache, collapsed preview, copy, run and fullscreen controls. The compact horizontal footer includes actual input/output counts and optional cost. Tap counts for full usage, model, timing and cost details. The row scrolls on narrow screens and uses enlarged TalkBack targets.
- **Streaming.** `SmoothTextReveal.kt` and `MessageMotion.kt` use Android ICU grapheme boundaries, inline placeholders and a shared draw clock for the active answer’s mounted text. The clock advances in block and cell order at a minimum of 36 graphemes/s, catches up over a 0.20 s horizon and caps frame time at 50 ms. It clips existing layouts and requests measurement on line changes. Detached layouts are dropped. The completion handoff waits for the final layout and reveal before the 160 ms action entrance. Exit uses 120 ms. Stop, backgrounding, selection, navigation, TalkBack and disabled animations bypass or end the reveal. Restored history skips the entrance. New rows use a 180 ms fade with no placement or removal animation. The existing feed keys, content types, off-thread snapshot parser, window, retained tails, selection islands and announcer remain in use.
- **Work and decisions.** `ChatFeedCache.kt`, `StepGroupPill.kt`, `ThinkingAccordion.kt`, `WorkTimeline.kt` and `ToolCallExpansionCache.kt` keep grouping preferences, timers and manual open and closed choices. The last work run stays open between tools until prose arrives. The four-line thought preview opens to full text on tap. Reasoning is parsed off the main thread with a plain-text fallback for unsupported mixes, so it cannot instantiate tools, apps or media. Group children retain their lazy keys while fading and changing height with the top-aligned spring. Opening work releases tail following. Decisions, pictures and system notices stay outside groups. `AgentApprovalPanel.kt`, `AgentQuestionPanel.kt` and `ChoiceQuestionnaireCard.kt` preserve agent choices and feedback. Only the current approval owns controls, outgoing panels stop accepting decisions, and submission has a short duplicate-tap guard.
- **Tools and embedded content.** `AgentToolCallCard.kt`, `ToolOutputText.kt` and `ToolOutputDialog.kt` use the code typography and retain lazy full output, file actions, signs, line gutters, exit codes and failure states. The existing `DiffHighlight.kt` algorithm is unchanged. `ContextSummaryCard.kt`, `WaveDivider.kt`, `JarvisCommandCenter.kt`, `InteractiveUiView.kt`, `MemoryChip.kt`, `StemBlocks.kt`, `VideoPlayerUi.kt` and the Markdown media views use the shared feed spacing. The history loader, voice-call destinations, media engines, WebView sandbox and Phase 2 fallback remain in place.
- **Attribution.** Adapted on 2026-12-15 from Mangi-11’s [Eta revision 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95), GPLv3. Under `app/src/main/kotlin/io/github/mangi/eta/ui/`, sources are `components/chat/ChatMessageItem.kt`, `ChatActionIcons.kt`, `AgentChatBody.kt`, `AgentWorkProcess.kt`, `AgentToolActivity.kt`, and `markdown/MarkdownStyle.kt`, `MarkdownInline.kt`, `MarkdownContent.kt` and `SmoothTextReveal.kt`. Adaptations include the selected line vectors, per-lazy-item reveal keys, recycling, selection integration and AntiGem’s tool model. The existing [Miuix Apache 2.0](../../app/src/main/assets/licenses/miuix-Apache-2.0.txt) and [JetBrains Mono NL OFL](../../app/src/main/assets/licenses/jetbrains-mono-OFL.txt) notices apply. No dependency or Gradle changes.
- **Verification status.** Source work only. No builds, compilation, tests, lint, installs, emulator, device runs or verification commands. Compilation, appearance, animation timing, accessibility, performance and scroll anchoring still need confirmation.

**Phone checklist for AntiGem Dev**

1. Send a multiline prompt with a link, two images and a file. Try an attachment-only post and audio. Open each preview, tap for actions and long-press text. Expect one selection toolbar, no competing menu and no empty bubble. Check Show more, full prompt and edit confirmation.
2. Stream an answer with headings, paragraphs, emoji, nested lists, tasks, a quote, an alert, math, code and a wide table. Reopen it in light and dark themes. Compare wrapping and gaps. Scroll the table sideways, expand and copy code, and check indentation. Try larger text or a wide window.
3. During a tool run, check the original animated working word. Expand a thought, close and reopen the group, then scroll back. Expect manual choices to stick, no flicker between tools and no pull to the end. Repeat with grouping off. Open a large diff and full output, then check file links, signs and exit status.
4. Respond to a question and an approval once each. Check that pending controls remain visible and each action submits once. Try a failed tool and any available agent-specific choices. Open an embedded page, diagram, image or video and return to the same row.
5. Select across paragraphs, load older history and tap jump to latest. Expect a stable reading position and an instant jump. Stop one stream and switch chats during another. Expect no stale replay. With TalkBack or animations disabled, text should appear immediately. On unsupported blur devices expect solid fallback controls over embedded views.
6. After a reply finishes, try copy, read aloud, token and cost details, raw payload and artifacts where available. Cancel retry, then confirm once on a disposable chat. Expect one replacement and no duplicate actions. Check the glass header, sliders menu, picker dismissal and transparent composer surround.

**User result** — Awaiting Phase 4 phone feedback and approval. Do not proceed to Phase 5 yet.

### 2026-12-15 · Phase 4 debug compilation failure

- The user reported two unresolved references to `workContext` in `ChatScreen.kt` during `:app:compileDebugKotlin`.
- Added the missing `WorkContext` beside `shouldAutoScroll`, keyed by conversation. The feed provider and step-group toggle now share the same expansion callback and thought state.
- No build or verification commands run. After the debug build succeeds, repeat phone step 3 and confirm that manually opening work pauses automatic scrolling. The animated working indicator is unchanged.

### 2026-12-15 · Phase 4 file link readability

- The user found the colored background and underline on file paths hard to read. In `MarkdownContent.kt`, Markdown, HTML and bare file links now share an explicit chat link style with no background or underline. Kept the primary color, visible path labels, selection and open-file callbacks. Web links and inline code are unchanged.
- Adapted the explicit link styling from Mangi-11’s [Eta MarkdownInline.kt at 0fbbd4b](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/markdown/MarkdownInline.kt), GPLv3. AntiGem omits the pressed background as requested.
- No build or verification commands run. Reopen the npm-lib answer, check a wrapped file link against the plain chat canvas and tap it to open the file.

### 2026-12-15 · Phase 4 tool and inline code colors

- The user’s OpenCode screen showed the Phase 4 timeline with gray file-read icons and neutral inline code. The user requested distinct tool colors, syntax highlighting for expanded files and softer inline code. Keep file links in the primary color without an underline or background.
- In `AgentToolCallCard.kt`, file reads, edits, folders, searches, shell commands and other tools use the theme’s syntax and accent colors. Approvals, failures, rejections and cancellations retain their status icons. `MessageStyle.kt` and `MarkdownContent.kt` give ordinary inline code regular-weight monospace text, a soft violet tint and a neutral background at 4.5% light or 7% dark. File-link styling is unchanged.
- `ToolSourceHighlight.kt`, `ToolOutputText.kt` and `ToolOutputDialog.kt` use AntiGem’s cached code-block highlighter off the main thread. File reads use the path or command to identify the language. The preview applies line numbers after highlighting to keep the copy and selection offsets. The full viewer colors visible batches in both wrap modes. Unknown languages use the general tokenizer. A multiline token spanning a batch boundary may lose its color on the next batch. Tool logs and edit diffs keep their existing renderers.
- Intentional adaptations from Mangi-11’s [Eta revision 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95), GPLv3, `ui/components/chat/AgentWorkProcess.kt`, `FileActivityCard.kt`, `ui/markdown/MarkdownStyle.kt` and `MarkdownInline.kt`. Eta uses neutral completed icons and plain file contents. No new dependencies or changes to the working indicator.
- No build, test, install, emulator or verification commands run for these edits.

**Phone retest**

1. In the npm-lib chat, expand a read of a JavaScript file. Check the blue file icon, colored keywords, strings, numbers, calls and comments. Expand more lines and copy across two lines. Line numbers should stay out of the copied text.
2. Open full output on a long read. Scroll, toggle wrapping and switch themes. Check contrast, scroll position and that copy still returns the original source. Compare a file edit, search and shell command and check that errors and diff signs remain clear.
3. Compare a backtick filename with a clickable file link. Inline code should have a faint neutral background. The link should open the file and have no underline or fill.

### 2026-12-16 · Phase 4 DeepSeek Harness history loading

- The user reported “Loading earlier messages…” sometimes staying on screen until switching chats and returning. The phone capture showed the loader in DeepSeek Harness. Source inspection found that a foreground or reconnect refresh could clear the transcript’s older-history flag while the screen still expected more pages. The bridge only calculates that flag for paged history. The old five-second retry also depended on another change in list position or size.
- `DshTranscript.kt` now merges new events separately from older pages and preserves the oldest loaded position. `DshChatBackend.kt` publishes the current chat’s page position, loading state and failure count together. It ignores stale responses, prevents concurrent page and trim requests and rejects pages that repeat the same position. `DshBridgeClient.kt` uses the ordinary bridge read timeout for older pages. The newest-page size stays at 40 turns with the existing 400,000-byte soft limit and tool previews.
- `ChatScreen.kt`, `ChatFeedCache.kt`, `ChatViewModel.kt` and `FeedWindow.kt` wait for the displayed history window to catch up before requesting more. The screen can react to page completion even if the row count stays unchanged. One failed request retries after five seconds near the top, then the same loader row offers **Retry**. Leaving the area cancels the pending retry. Existing memory limits, keyed scroll anchors and other agents’ paging policies remain in place.
- Compared the boundary and retry behavior with Mangi-11’s [Eta revision 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95), GPLv3, `ui/components/chat/ChatHistoryPaging.kt` and `AgentConversationLoading.kt`. The DeepSeek page handling and automatic retry are AntiGem adaptations.
- Added `DshHistoryPagingTest.kt` for empty and nonempty refreshes, older-page progress, end of history and stale responses. No build, tests, installation, device run or verification commands performed for this fix.

**Phone retest**

1. Open a long DeepSeek Harness chat. Expect the newest messages first. Scroll up through several pages and check that the message you were reading stays in place.
2. Switch to another app, return to the same chat and scroll to the top. Older messages should keep loading without switching chats. At the beginning of the conversation the spinner should disappear.
3. If an older page fails, stay near the top. Expect one automatic retry after five seconds. If it fails again, reconnect and tap **Retry**. Switch chats during a load and check that the other chat keeps its own messages and position.

### 2026-12-16 · Phase 5 composer and footer

- **Frame and editor.** `ChatFrame.kt`, `ChatScreen.kt`, `ChatInputBar.kt` and `ComposerEditor.kt` keep the four-stop fade and page sampling separate. The 820 dp column uses one safe bottom inset with a 42% corner allowance, clamped to 12–26 dp including the fixed 10 dp. The corner lookup is for API 31 and newer. The 24 dp glass panel has a Regular shadow, thin material and a solid outlined fallback, including when the expanded editor has no visible page to sample. The native field keeps AntiGem’s state, focus requester and paste receiver. The 56 dp minimum editor region plus 48 dp controls and 16 dp vertical padding preserve the calculated 120 dp one-line baseline. The phone measurement is still pending. Line three reserves an expand slot and the collapsed field scrolls after six lines.
- **Actions and queues.** `ComposerActions.kt`, `ChatInputBar.kt`, `AppQueueCard.kt` and `QueuedMessagesCard.kt` keep the model, agent sliders and attachment button accessible. Narrow layouts combine secondary voice actions or move the model onto its own row. The action glyph animates separately from the click target. A draft leaves Stop available beside Send or Queue. Recording uses two rows, a voice rim and cancel feedback. Cancelling live dictation restores the original text and selection. The notices and previews share a bounded scroll area above the editor. Both queues have ID-keyed rows with a 148 dp list cap. The frame reserves 56 dp for the reply when the available height permits. In very short windows the controls take priority and closing the keyboard may be needed to see all notices.
- **Files and commands.** `ComposerAttachments.kt`, `AttachmentSelectorBottomSheet.kt`, `ChatViewModel.kt` and `ChatScreen.kt` keep image, audio and file previews, progress and removal. A failed bridge copy remains as a retryable chip with its original ID. Retry needs continued access to the local URI. Invalid paths block sending. Rejected Claude media leaves the text intact. Suggestions use the measured clear space, or a bounded area above the expanded editor. Back dismisses suggestions. `SlashCommandsCache.kt`, `ClaudeChatBackend.kt`, `CodexChatBackend.kt` and `OpenCodeChatBackend.kt` clear or filter stale workspace commands and discard late results.
- **Pickers.** `ChatChoices.kt`, `AgentControlMenu.kt`, `AgyChatControls.kt`, `ModelPickerSheet.kt`, `ModelSelectorBottomSheet.kt`, `ClaudeChatControls.kt`, `CodexChatUi.kt`, `DshChatUi.kt`, `OpenCodeChatUi.kt`, `OpenCodeModelSheet.kt` and `LocalChatUi.kt` retain the earlier anchored agent picker and sliders menu. Simple model lists use up to eight distinct IDs, with provider names and a 300 × 380 dp popup cap. Tiers, quotas, restricted accounts, Claude’s per-model controls and local model management retain full sheets. Sheets target 68% of the window, open near the selected model and reset on filtering. The local picker now includes search. Supported binary Off choices use the existing one-tick switch. Full sheets restore a previously focused editor on return.
- **Attribution.** Adapted 2026-12-16 from Mangi-11’s [Eta revision 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95), GPLv3. Restored the missing ignored reference from the pinned source archive. Files under `app/src/main/kotlin/io/github/mangi/eta/ui/` are `layout/AdaptivePageLayout.kt`, `components/GlassBackdrop.kt`, `components/AgentModelPicker.kt`, `components/chat/AgentChatBody.kt`, `AgentChatInputBar.kt`, `AgentChatFileAttachments.kt` and `AgentChatQueueStrip.kt`. The Miuix Add, Send and Close1 symbols use the existing [Apache 2.0 notice](../../app/src/main/assets/licenses/miuix-Apache-2.0.txt). No dependency changes.
- **Verification pending.** Added source cases to `ModelPickerTest.kt` and `NewChatAgentPickerTest.kt` for popup eligibility, grouped selection positions, expansion, offline Send and Stop. No compile, build, tests, lint, install, emulator, phone run or verification commands. Layout, keyboard behavior, motion, accessibility and the changes to draft and command handling are unverified.

**Phone checklist for AntiGem Dev**

1. Scroll a long reply behind the input in light and dark modes. Toggle Appearance → Blur effects. Look for a continuous fade, sharp text and a one-line editor at least as tall as before. Older or unsupported devices should show a solid outlined panel.
2. Type three, six and twenty lines. Select text, expand, rotate and collapse. Check the expand button, internal scrolling, selection, reading position and reachable actions. Try `/` and `@file`, Back and a project switch. Suggestions should dismiss first and stay in the right project.
3. With the keyboard open, try **+**, sliders, the agent picker and a model change. Check the short popup, full sheet search, selected row, quotas, Back and draft focus. Repeat in a narrow window or with larger text and TalkBack.
4. Paste an image, attach a file and open or remove previews. Check progress and a failed copy if available. Retry or remove it. Try Send offline. The reason should appear and the draft should remain.
5. Try dictation, pause, resume and cancel with selected text. The original draft should return. On Antigravity also try recording, attaching and previewing a voice note. Check the separate live call control when available.
6. Reconnect and queue several follow-ups during a reply. Scroll the queue, edit or remove one item and check the latest reply stays clear. Check separate Stop and Queue actions, cancel Stop once and try Send now on a disposable chat.

**User result** — Awaiting Phase 5 phone feedback. Keep Phase 6 pending.

### 2026-12-16 · Phase 5 menu position after rotation

- **User report.** In landscape, More and other menus opened in the wrong direction. After returning to portrait, the agent switcher and permission menus moved toward the top until the app was restarted.
- **Source diagnosis.** The chat activities handle rotation without recreation. AntiGem measured the buttons in window coordinates and sized the host using safe padding. Miuix separately intersected that host with Compose’s reported window size. A retained landscape height can clamp a portrait menu to the top, and a retained portrait width can pull More to the wrong side in landscape. The solid fallback also used a different rule for its animation pivot and its final position, and always placed compact menus at the bottom. The exact phone metrics during rotation have not been captured.
- **Changes.** `ChatBackdrop.kt` records the laid-out Android window dimensions even with menus closed. `ChatMenuHost.kt` supplies those dimensions and the current system, cutout and keyboard insets to the full-window popup layer. Resizing replaces the cached glass coordinates while keeping the logical anchor, focus and pending selection. Solid menus align to the measured button and scale from its position in the final panel. `ChatChoices.kt`, `ChatHistoryDrawer.kt` and `ModelPickerSheet.kt` use the same dimensions to decide whether a popup fits and size More and the model sheet.
- **Attribution.** Adapted the top-layer frame on 2026-12-16 from Mangi-11’s [Eta revision 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95), GPLv3, `ui/components/TopLayer.kt`, `AgentModelPicker.kt`, `chat/AgentChatFileAttachments.kt` and `ui/app/AgentAppShell.kt`. Compared against the compose-miuix-ui contributors’ Miuix 0.9.5-rc06 `GlassTransformPopup.kt` and `GlassPopupSurface.kt`, adapting placement for the solid panel under the existing [Apache 2.0 notice](../../app/src/main/assets/licenses/miuix-Apache-2.0.txt).
- **Verification pending.** Added `ChatMenuPositionTest.kt` and `ChatMenuResizeTest.kt` for cutouts, keyboard clearance, short windows, right-to-left placement, resizing and reopening with stale window metrics. No compilation, builds, tests, installs, device runs or verification commands.

**Phone retest**

1. In portrait, open the new-chat agent picker. Rotate to landscape with it open. Close and reopen it. The menu should stay centered on the agent pill with all options reachable by scrolling.
2. In landscape, open the three dots, then sliders → Permissions. More should extend down from its button. The controls should open from the sliders and stay clear of the cutout and navigation bar. Try both landscape directions.
3. Rotate back to portrait with Permissions open. Dismiss and reopen the agent picker, sliders, **+** and model picker without leaving the app. Each should follow its button. Repeat with the keyboard visible and Blur effects off. Check that Back and selection still work.

**User result** — Awaiting the rotation retest and remaining Phase 5 feedback.

### 2026-12-16 · Phase 5 searchable model dropdown and subscription usage

- **User decision.** Replace the full chat model sheet with the same anchored experience as the other menus. Keep the picker focused on search, provider filters, models and remaining subscription usage. This supersedes the earlier two-step quick menu and 68% sheet design in [Phase 5](05-composer.md).
- **Menu and keyboard.** `ChatMenuHost.kt`, `ChatChoices.kt`, `ComposerActions.kt`, `ComposerEditor.kt`, `ChatInputBar.kt` and `ChatScreen.kt` open the searchable picker directly, including from supported model commands. The panel expands from the model label, targeting 90% of the safe width and up to 75% of the visible height, capped at 480 × 620 dp and reduced for short lists. The fixed panel answers Miuix measurement requests before they reach lazy content. The full menu borrows an open keyboard for search and restores a previously focused draft. The solid fallback uses the same limits.
- **Contents.** `ModelPickerDropdown.kt` replaces `ModelPickerSheet.kt`. `ModelSearch.kt`, `ProviderFilterRow.kt`, `QuotaGroupUi.kt`, `ModelSelectorBottomSheet.kt`, `ClaudeChatControls.kt`, `CodexChatUi.kt`, `OpenCodeModelSheet.kt`, `DshChatUi.kt` and `LocalChatUi.kt` use a pinned search field and scrolling results. Antigravity, Claude and Codex show available group or plan limits with remaining percentages, bars and reset countdowns. In small landscape windows the provider and usage rows can scroll with the results. Other providers get no invented limits. Existing account restrictions, disabled reasons, provider confirmations and group overrides still apply.
- **Other controls.** Thinking, effort and variants remain in sliders. `AgyChatControls.kt` also offers family tiers from older hubs there. Sliders now holds the Antigravity and Claude quota grouping and chat display preferences. Account setup, provider management and on-device downloads and unloading remain in Settings. No changes to provider protocols or build dependencies.
- **Attribution.** Adapted on 2026-12-16 from Mangi-11’s [Eta revision 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95), GPLv3, `ui/components/AgentModelPicker.kt`, `TopLayer.kt` and `chat/AgentChatFileAttachments.kt`. Combined the transform popup with the searchable list and provider filters for AntiGem. Miuix 0.9.5-rc06 `GlassTransformPopup.kt`, `GlassPopupSurface.kt` and `GlassPopupColumn.kt` were the positioning and sizing references, covered by the existing [Apache 2.0 notice](../../app/src/main/assets/licenses/miuix-Apache-2.0.txt).
- **Verification pending.** Added source cases in `ChatMenuPositionTest.kt`, `ModelPickerTest.kt` and `ModelPickerDropdownTest.kt` for sizing, quota display and filtering a 100-model list without changing a selected draft. No compilation, build, tests, lint, device run, install or verification commands.

**Phone checklist**

1. Select part of a draft with the keyboard open. Tap the model name. Expect the menu to grow from the label and the keyboard to stay up. Type in search, clear it and tap outside. Check that the draft, selection and keyboard return. Repeat with the keyboard closed.
2. On a subscription, check the available 5h and 7d percentages left and reset countdowns. Refresh and switch provider filters. Plan limits should stay with the subscription and disappear for unrelated API providers. Check that search and the selected model remain easy to find.
3. Pick one model and reopen the menu. Check the tick, provider confirmation if applicable and the running-agent restriction. No thinking or account settings should appear. Check effort and any supported quota preferences under sliders.
4. Rotate with the picker open, then close and reopen in portrait. Check scrolling in a short window and the same placement with Blur effects disabled. Continue the previous rotation retest for More, permissions and the agent picker.

**User result** — Awaiting phone feedback. Keep Phase 6 pending.

### 2026-12-16 · Phase 5 prompts, context and slash commands

- **Prompts.** `PromptNavigator.kt`, `ChatChoices.kt`, `ChatJumpButton.kt` and `AgentControlMenu.kt` open the jump list from sliders or the prompt counter. The prompt state belongs to the current chat window and agent. The list keeps numbered previews, times, current selection and the older-history note. Picking a prompt resolves its current row by key and pauses following the reply. Holding Prompts still shows the arrows.
- **Context.** `ComposerDetailMenu.kt`, `ChatMenuHost.kt` and `ModelPickerDropdown.kt` share the menu host and sizing for fixed lists. Context details use natural height with internal scrolling. `AgyChatControls.kt`, `ClaudeChatControls.kt`, `DshChatUi.kt`, `LocalChatUi.kt` and `ChatScreen.kt` preserve the agent-specific token and cache breakdowns, limits, Claude refresh, local sizing and explicit compaction confirmations. Antigravity and Claude use the same menu for sliders and `/context`. Other agents without a context dialog have no new context control.
- **Slash commands.** `ChatFrame.kt`, `ChatScreen.kt` and `SlashCommandOverlay.kt` place matching commands over the chat header, below the system inset and above the measured footer. The expanded editor reserves its action row and typing area. The list uses the popup material over the page with a solid fallback when there is no live source. The grouped results keep command hints, plugin icons, highlighted matches and localized Run and Open labels. Closing, Back or Escape leaves the typed command intact. File mentions retain their own smaller limit. No new libraries.
- **Attribution.** Adapted on 2026-12-16 from Mangi-11’s [Eta revision 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95), GPLv3, `ui/components/chat/AgentChatModelControls.kt`, `ChatStatsPopover.kt`, `AgentChatInputBar.kt`, `AgentChatFileAttachments.kt` and `ui/components/TopLayer.kt`. The full-height slash list and prompt navigation are AntiGem adaptations. Popup materials follow the compose-miuix-ui contributors’ Miuix 0.9.5-rc06 `GlassPopup.kt` and `GlassPanel.kt`, covered by the existing [Apache 2.0 notice](../../app/src/main/assets/licenses/miuix-Apache-2.0.txt).
- **Verification pending.** Added source cases in `ComposerOverlayTest.kt` for header coverage and changing footer height, context refresh and prompt jumps after paging. Adjusted the shared picker sizing references in `ChatMenuPositionTest.kt`. No compilation, build, test, lint, install, verification commands or device runs.

**Phone checklist**

1. In a long chat with the keyboard open, tap sliders → Prompts. Check the current highlight, scroll and jump to an older prompt. Tap the counter to reopen. Try the arrows and holding Prompts. A streaming answer should leave the selected prompt in view.
2. Open sliders → Context and scroll through the breakdown. Try Claude refresh, local context sizes or cancelling Compact where supported. On Claude or Antigravity, try `/context` and check that the same panel opens.
3. Type `/` in a chat with content. The frosted panel should cover the chat header, leave the system icons and editor clear and resize with the keyboard. Filter commands, open a plugin, check Run versus Open and dismiss with Close or Back. The draft should stay intact.
4. Rotate, expand and collapse the editor, and try a file mention. Reopen Prompts and the model picker. Check scrolling on a short screen and the themed solid fallback with Blur effects disabled.

**User result** — Awaiting phone feedback. Phase 6 remains pending.

### 2026-12-16 · Phase 5 slash commands in a new chat

- The user reported that the command panel stopped above the agent picker. `ChatFrame.kt` used the full footer measurement, which includes the picker. `ChatInputBar.kt` now reports the input and its outer padding separately through `ChatMenuHost.kt`. The command panel extends over the picker to that edge. The covered rows stay measured but are hidden from touch and accessibility until dismissal. File mentions and feed padding continue to use the full footer.
- Adapted the input-edge anchoring from Mangi-11’s [Eta revision 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95), GPLv3, `ui/components/chat/AgentChatInputBar.kt` and `AgentChatFileAttachments.kt`. AntiGem uses the bottom-aligned input height within the already inset frame.
- Added a placement and dismissal case to `ComposerOverlayTest.kt`. No builds, tests, installs, verification commands or device runs.
- **Phone retest.** In a fresh chat, type `/`. Expect the panel to cover the picker and end just above the editor, as in an existing conversation. Dismiss it and check that the same selected agent returns and the draft remains. Repeat with the full badge row and with the keyboard open.

**User result** — Awaiting retest.

### 2026-12-16 · Phase 5 instant chat resizing with the keyboard

- **User report.** Opening and closing the keyboard moved the input and chat gradually, which felt slow on less powerful phones. AntiGem’s pre-Eta `ChatScreen.kt` at `b57fddc7` used `WindowInsets.imeAnimationTarget`. The redesigned frame used `safeDrawing`, which includes the intermediate keyboard heights.
- **Change.** `ChatFrame.kt` now combines the keyboard target with system bars and cutouts. `ChatHeader.kt` and `ChatScreen.kt` use the same insets for the header and slash panel. `FloatingChatActivity.kt` uses the target for both the outer card’s padding and its open state in chat. Other floating destinations keep their previous behavior. The existing corner allowance, tail following, prompt hold and scroll anchors are unchanged. Android still controls the keyboard’s own motion.
- **Reference.** Intentional adaptation of Mangi-11’s [Eta revision 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95), GPLv3, `ui/components/chat/AgentChatBody.kt` and `ui/layout/AdaptivePageLayout.kt`. AntiGem uses its original target inset in place of Eta’s animated keyboard padding.
- **Verification pending.** Source comparison only. No builds, compilation, tests, installs, device runs or verification commands.

**Phone retest**

1. Open a long chat at the latest reply. Tap the editor and dismiss the keyboard with Back several times. The input and feed should jump together on open and close. The last message should remain visible above the input.
2. Scroll up during a reply, then open and close the keyboard. Check that the same message stays in view. Repeat in a fresh chat and in floating chat, including landscape, and look for gaps or a second movement.

**User result** — Awaiting phone feedback.

### 2026-12-16 · Phase 6 conversation sidebar

- **User decisions.** The user requested Phase 6 with prior retests outstanding. Keep the sidebar and its menus solid even with chat blur enabled. Default to **Titles only**, retain explicit saved choices and show text menus instead of an agent icon strip. Projects are existing workspace folders. The [plan](README.md), [sidebar guide](06-sidebar.md) and [comparison criteria](07-verification.md) reflect these changes.
- **Motion and navigation.** `HistoryPane.kt`, `ChatScreen.kt` and `ChatHeader.kt` replace the modal sheet and rotation workaround with one anchored position. Narrow windows slide the full-width chat with the list and block the dimmed chat. At 840 dp the pane docks and resizes the feed. A fresh wide window starts expanded. Resizing retains the previous target. Start follows the layout direction. The existing three-line button, tip, nested Back, Teams, draft-safe New chat, artifacts and floating terminal paths remain. A closed pane skips measurement and placement. Empty and low-memory lists release their contents.
- **Solid controls.** `ChatBackdrop.kt`, `HistoryChrome.kt`, `ChatFrame.kt`, `ChatMenuHost.kt`, `ChatMenu.kt`, `AccountsUi.kt` and `ConnectPcScreen.kt` give history opaque bars, a scroll-dependent color fade, solid anchored menus and a solid accounts sheet. History creates no backdrop. The navigation pill uses its solid fallback while history is revealed. The chat keeps its own effects. The search dock shares the composer’s safe corner and keyboard target handling.
- **History.** `ModernUi.kt`, `ChatHistoryDrawer.kt`, `ChatHistoryFilters.kt`, `HistoryRows.kt` and `HistoryListState.kt` use the displayed session keys for navigation, including Teams, nested sessions and workspace previews. **All chats** selects an agent, Teams or Jarvis and holds grouping and archive. **All projects** compares normalized paths and disambiguates matching folder names. Chats without a folder appear under General, including Teams groups. Filtering never changes the active project. Waiting, failure and running indications use the existing attention feed and current agent state independently of the label preference.
- **Search.** The old Advanced Search matched titles, roles, summaries and models only. `HistorySearchDialog.kt`, `ChatViewModel.kt` and `en.json` add an explicit, cancellable transcript search to the shared query and existing time and workspace filters. It reads one eligible conversation at a time through the existing agent loaders. It keeps short previews in memory and opens the matching conversation. Availability and history depth depend on those loaders. Group chat titles and members remain in inline search. Closing search restores the original filters and list state.
- **Attribution.** Adapted 2026-12-16 from Mangi-11’s [Eta revision 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95), GPLv3, under `app/src/main/kotlin/io/github/mangi/eta/ui/` in `app/AgentAppShell.kt` and `components/pane/{ConversationSidePaneScaffold,ConversationPaneMotion,ConversationPaneState,ConversationPaneChrome,ConversationPanePanel}.kt`. The RTL layout, shared docked anchor, solid surfaces, 20 dp dock glyphs, folder and agent menus and AntiGem actions are adaptations. Miuix symbols and squircle surfaces use the existing [Apache 2.0 notice](../../app/src/main/assets/licenses/miuix-Apache-2.0.txt). No new dependencies.
- **Verification pending.** Added source cases to `HistoryPaneTest.kt`, `ChatMenuPositionTest.kt` and `ChatMenuTest.kt` for width, displacement, nested and pinned rows, folder identity, filtering, snippets and menu placement. No compile, build, test, lint, install, emulator, device run or verification commands. Gesture arbitration, focus, keyboard behavior, performance and visual results remain unverified.

**Phone checklist for AntiGem Dev**

1. During a reply, leave a draft and swipe from the start edge. Pause halfway, then cancel or tap the dimmed chat. The chat should move without rewrapping, keep its place and draft and ignore taps underneath. Try scrolling code sideways too.
2. Open history with the three lines. Scroll shortcuts and filters away. The header and search dock should stay solid even with Blur effects on. Try Settings → Appearance → Sidebar agent labels. Titles only should hide routine details while selection and pending decisions remain visible.
3. Choose an agent from **All chats** and a folder from **All projects**. Check the intersection and reset each. Try grouping, archive, Teams or Jarvis when available, and More → Current Chat with a nested chat.
4. Search, clear, try Advanced Search and its time, folder and message options, then close. Check the earlier position and filters. Long-press the last chat and scroll to Delete, then cancel. The active chat should stay unchanged.
5. If available, resize across 840 dp. The pane should keep its open or closed state. Select a chat while docked and toggle the column with the three lines. Try the floating window, TalkBack or RTL when available.

**User result** — Awaiting Phase 6 feedback. Keep Phase 7 pending.

### 2026-12-16 · Phase 6 stationary chat and New chat button

- **User feedback.** The user reported lag when history pushed the chat aside and requested the previous overlay behavior. The user chose a plus for New chat and confirmed that Exit App should stay in the bottom three-dot menu. This supersedes the earlier movement and docking checks.
- **Changes.** `HistoryPane.kt` keeps the chat at full width and its original position at every window size. Only the overlay placement and scrim opacity follow the drag. A fresh wide window starts closed. `ChatScreen.kt` observes the settled anchor for the existing account check. That callback does not request conversation history. `ChatHeader.kt` drops the docked tint animation. `HistoryChrome.kt` uses the Add symbol in the existing solid circle. The filters, search, marker preferences and exit confirmation are unchanged.
- **Reference.** Compared with Mangi-11’s [Eta revision 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95), GPLv3, `ui/app/AgentAppShell.kt` and `ui/components/pane/{ConversationSidePaneScaffold,ConversationPaneMotion,ConversationPaneChrome}.kt`. Retained the panel widths and narrow spring, adapting the placement to AntiGem’s modal overlay. The Add symbol uses the existing Miuix Apache 2.0 notice.
- **Verification pending.** Updated the width cases in `HistoryPaneTest.kt` and added `HistoryOverlayTest.kt` for chat position and size during phone and wide RTL drags. No verification commands, builds, tests, installs or device runs. Frame times and first-open latency remain unmeasured.

**Phone retest**

1. While a reply streams, open history with the three lines. Drag it halfway, close it and reopen it. The chat should stay in place with unchanged wrapping. Compare the first opening and later openings.
2. Tap the dimmed area or press Back. Check the same draft and reading position. Repeat in landscape or a wide window if available. Selecting a conversation should dismiss the overlay.
3. Tap **+** in the sidebar header. Expect one new chat. Open the bottom three dots and check that **Exit App** still asks for confirmation. Cancel it.

**User result** — Awaiting feedback. Phase 7 remains pending.

### 2026-12-16 · Phase 6 instant sidebar opening and dismissal

- **User feedback.** The remaining sidebar animation felt slow, especially when switching chats. The user requested immediate opening and dismissal.
- **Change.** `HistoryPane.kt` replaces the opening and closing spring with `snapTo` and uses a zero-duration snap on swipe release. Direct drags still follow the finger. `ChatScreen.kt` starts the snap in the tap handler before selecting a session, opening a Teams chat, starting a new chat or forking. The stationary chat, solid sidebar, plus icon and bottom Exit App action remain.
- **Reference.** Compared with AntiGem’s `ChatScreen.kt` at `b57fddc7` and Mangi-11’s [Eta revision 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95), GPLv3, `ui/components/pane/ConversationSidePaneScaffold.kt` and `ConversationPaneMotion.kt`. The baseline used Material open and close calls. AntiGem now explicitly snaps both ways.
- **Verification pending.** Added a paused-clock case to `HistoryOverlayTest.kt`. No compilation, tests, builds, installs, verification commands or device runs. Transcript loading time is unmeasured.

**Phone retest**

1. Tap the three lines and close with Back or the dimmed area. The sidebar should appear and disappear in one step with the chat fixed in place.
2. Select a long conversation, then try **+**. The overlay should disappear immediately without sliding while the chat loads.
3. Drag partway and release on either side of halfway. Check that it snaps to the corresponding end without easing.

**User result** — Awaiting feedback.

### 2026-12-16 · Phase 4 reply dropdown and read aloud

- **User request.** Replace the reply usage sheet with an anchored dropdown and update the message playback controls and expanded player. Earlier message rendering and instant sidebar retests remain outstanding.
- **Reply usage.** `MessageBubble.kt` and `TokenUsageDropdown.kt` replace `TokenUsageDetailsSheet.kt` with a message-keyed trigger and the existing chat menu host. The 328 dp maximum panel keeps the model, provider, copy action, exact counts, estimates, time, cost, stop and permission details, request information and raw payload when available. API calls expand in groups of 12. A reply with entirely cached input reports 100% cache read. Totals use the reported value or a 64-bit sum that counts reasoning only within output.
- **Playback.** `ReadAloudUi.kt` uses a themed play button, inline transport, speed dropdown and mini-player for the reply or selected text. `ReadAloudReader.kt` provides the expanded reader with a separate menu host in its dialog window, fixed sentence padding, word highlighting, previous and next, auto-scroll and a return-to-current action. Progress uses sentence position and available word ranges. The speech engine, speed preferences and audio focus code are unchanged.
- **Attribution.** Adapted 2026-12-16 from Mangi-11’s [Eta revision 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95), GPLv3, `ui/components/chat/ChatStatsPopover.kt`, `ChatMessageItem.kt` and `ui/components/SpeechControls.kt`. Kept the centered popup, 8 dp trigger corners, 12/18 sp tabular text, 6 dp row spacing and compact answer actions. The detailed per-call display, active transport and full-screen reader adapt AntiGem’s existing features. Miuix squircle surfaces use the existing Apache 2.0 notice. No dependency changes.
- **Verification pending.** Added source cases in `ReplyControlsTest.kt` and `ReplyControlsUiTest.kt` for cache and total calculations, progress bounds, dropdown actions, and paused reader controls. No compilation, tests, builds, lint, installs, emulator, device runs or verification commands.

**Phone retest**

1. Tap the counts under a completed reply. Check the dropdown grows from that reply, copy the model ID and compare the token counts, time and cost. Expand API calls or view the raw payload if present. Try Back and an outside tap.
2. Tap Play, then pause, resume and change speed in the message and the mini-player. Scroll the message away and open the reader from the preview. The same playback position should remain active.
3. Tap a sentence, try previous and next, scroll away and return to the current sentence. Toggle auto-scroll and collapse the reader. Playback should continue until Stop. Repeat with selected text, a narrow window and blur off. Word highlighting depends on the device’s speech engine.

**User result** — Awaiting feedback.

### 2026-12-16 · Phase 6 original Material drawer with instant chat selection

- **User clarification.** Keep the immediate dismissal when picking a chat. Restore the original swipe and regular open/close behavior. This supersedes the previous all-snap and custom movement checks.
- **Source.** AntiGem `b57fddc7`, `ChatScreen.kt` and `ChatHistoryDrawer.kt`, used Material 3’s `ModalNavigationDrawer`, `ModalDrawerSheet`, `open()` and `close()`. Even the old session tap called `close()` after selection. Compared with Mangi-11’s [Eta revision 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95), GPLv3, `ui/components/pane/ConversationSidePaneScaffold.kt` and `ConversationPaneMotion.kt`. AntiGem now uses its own pre-Eta drawer for motion.
- **Changes.** `HistoryPane.kt` restores Material’s drawer state, scrim, 82% sheet, 24 dp end corners and two-frame resize correction. Removed custom positioning, anchors and fling behavior. `ChatHistoryDrawer.kt` retains the list for partial swipes. `ChatScreen.kt` keeps an explicit instant close for switching conversations, Teams, New chat and forks. The solid sidebar, plus button, filters, search dock and bottom overflow remain.
- **Verification pending.** Updated `HistoryOverlayTest.kt` for Material swipes, stationary chat, RTL and the chat-selection exception. Removed obsolete custom geometry cases from `HistoryPaneTest.kt`. Read the baseline and reference sources only. No build, compilation, tests, lint, install, emulator, device runs or verification commands. The on-device feel and frame timing are unverified.

**Phone retest**

1. Open with the three lines. Close with Back and then by tapping outside. The drawer should use the original Material motion over a stationary chat.
2. Slowly drag partway and release, then fling in both directions. The sheet should follow the finger and settle naturally. Rotate once with it open and once closed.
3. Tap a chat, a Teams conversation or **+**. The overlay should disappear immediately. Check that the previous draft survives.

**User result** — Awaiting feedback.

### 2026-12-16 · Phases 5 and 6 loading glass and sidebar focus

- **User report.** A brief pale flash appeared on the editor when opening a chat that showed shimmer. History also opened with search focused and the keyboard visible.
- **Loading.** In `ChatScreen.kt`, keep the same page source available while messages are being converted to feed rows. Previously `feedNotReady` removed the glass source even though the loading placeholder already captures the page. The 150 ms delay, shimmer, feed loading, conversation isolation, blur preference and unsupported-device fallback are unchanged.
- **Focus.** In `HistoryChrome.kt`, collapsed Search is a button. The editable field mounts for the search session and stays mounted during expansion. Tapping the capsule or activating it by keyboard requests focus and the IME. Opening the drawer and navigating to the button no longer start search. Advanced Search has its own field. Material motion and immediate chat selection are unchanged.
- **Reference.** Compared with Mangi-11’s [Eta revision 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95), GPLv3, `ui/components/chat/AgentChatBody.kt`, `AgentChatInputBar.kt`, `ui/components/pane/ConversationSidePaneScaffold.kt` and `ConversationPaneChrome.kt`. AntiGem keeps the shared page across loading and uses explicit search activation with its Material drawer.
- **Verification pending.** Added a source case to `HistoryOverlayTest.kt` covering first open, explicit search and reopen. No builds, tests, installs, device runs or verification commands. The visual cause and fixes remain unconfirmed on a phone.

**Phone retest**

1. With Blur effects on, open a slow chat that shows shimmer. Watch the input as the messages appear. It should keep its glass surface without the pale flash. Compare a cached chat.
2. Open the sidebar by button and swipe, both with the keyboard closed and after typing a draft. Search should stay collapsed and the keyboard should stay down once the drawer opens.
3. Tap Search, type, close the drawer and reopen it. Search should only bring up the keyboard after you activate it again.

**User result** — Awaiting feedback.

### 2026-12-16 · Phase 6 keep history still when opening Search

- **User report.** Tapping Search removed Mini Apps and Accounts, moving the sessions at the same time as the keyboard. The user requested that the shortcuts and chat list stay in place while the search bar moves up.
- **List.** `ChatHistoryDrawer.kt` keeps the same shortcut, filter, Jarvis and Teams rows during search. `HistoryListState.kt` starts the search list at the existing first visible item and pixel offset, with the same expanded groups and parents. Search still has independent state so closing it can restore the prior list. `HistoryChrome.kt` places the result count and Advanced Search action inside the capsule.
- **Keyboard.** The dock follows the live IME inset and keeps its horizontal expansion spring. `ChatScreen.kt` and `ChatFrame.kt` keep the covered chat from resizing to the search keyboard. In `FloatingChatActivity.kt` the outer card already consumes the keyboard inset. It follows the keyboard while history is open without switching card layouts. The chat editor keeps its instant target inset.
- **Attribution.** Adapted from Mangi-11’s [Eta revision 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95), GPLv3, `ui/components/pane/ConversationPaneChrome.kt`, `ConversationPanePanel.kt` and `ui/layout/AdaptivePageLayout.kt`. AntiGem keeps its shortcuts even while filtering.
- **Verification pending.** Extended `HistoryOverlayTest.kt` with position assertions for Mini Apps, Accounts and a matching chat before focus, after focus and after typing. No verification commands, builds, tests, installs or device runs.

**Phone retest**

1. Open history and tap Search. The search bar should rise with the keyboard. Mini Apps, Accounts, the filters and the first chat should stay in place.
2. Type a query. Check the count, open Advanced Search from the sliders in the field and return. Clear the text and close Search.
3. Scroll down, expand a group and tap Search again. Check that the list stays at the same position until filtering. Repeat in floating chat if available. The ordinary chat input should still resize immediately.

**User result** — Awaiting feedback.

### 2026-12-16 · Phase 7 regression coverage and comparison fixture

- **Scope.** The user requested Phase 7 while earlier phone retests were outstanding. No earlier result is inferred. Keep AntiGem’s project and agent controls, taller editor, unified searchable model dropdown, solid Material drawer and instant chat selection.
- **Tests.** Selected the existing AndroidX JUnit runner in `app/build.gradle.kts` with no new dependencies. Extracted the existing mode, seed, migration, shader, font scale and gap decisions in `EtaAppearance.kt`, `ThemeManager.kt`, `ModernUi.kt`, `AppFontScale.kt`, `ChatScreen.kt` and `MessageStyle.kt` for direct testing. No Settings rows or intentional visual changes. The [coverage list](07-verification.md#4-add-regression-coverage) links the JVM and physical test sources. It covers the 90 palette and accent pairs, legacy restore, rejected shader probes, mixed Markdown, both sides of Eta’s eight-model cutoff, real menu anchors, sheet touches, text sizes and search from a scrolled drawer.
- **Fixture and measurements.** Added `ChatComparisonTest.kt` and [a fixed assistant answer](../../app/src/androidTest/assets/eta-comparison.md). The test checks parsed row reuse, bar clearance and overlay lifetime. Optional synthetic PNGs cover the beginning, striped list, More and end. [The measurement helper](../../scripts/eta-ui-probe/measure.py) can record individual JSON trials with the observed refresh rate, histogram summaries, memory and numeric chat events. Added synthetic cases in `test_measure.py`. GPU histograms are optional. Traces and same-device runs are still needed.
- **Reference.** Compared on 2026-12-16 with Mangi-11’s [Eta revision 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95), GPLv3, in the ignored checkout under `app/src/main/kotlin/io/github/mangi/eta/ui/`. Sources were `app/{AgentAppShell,AgentAppTheme}.kt`, `components/{AgentModelPicker,GlassBackdrop,TopBarBackdrop}.kt`, `components/chat/{AgentChatBody,AgentChatInputBar}.kt` and `markdown/{MarkdownStyle,MarkdownContent}.kt`. AntiGem tests its blue seed fallback before API 31, one dropdown at both 8 and 9 models, separate lazy list blocks and 120 dp calculated composer minimum. The sample answer is original.
- **Results.** Source work only. No build, compilation, test, lint, Settings index, measurement, install, device, emulator or other verification commands. No screenshots or traces collected. Minimum API startup, accessibility, the matched comparisons and performance sign-off remain open.

**Phone checklist for AntiGem Dev**

1. With Blur effects on, open a slow chat and watch the editor through loading. Check for a steady rim and no pale flash. Scroll a long reply behind the bars. The text behind them should soften while the title and draft stay sharp. On unsupported phones expect solid controls.
2. Open history by button and swipe. Search should stay inactive. Scroll partway, tap Search and watch the dock rise with the keyboard. The list should stay put until filtering. Type, close Search and check the previous position. Pick a chat and expect immediate dismissal over a stationary feed.
3. Select part of a multiline draft. Open the model dropdown, filter, then dismiss it. Check the original text, selection and focus. Expand and collapse the editor and toggle the keyboard while reading an older reply. The same passage should stay visible.
4. Tap reply counts, dismiss the dropdown and try Play, pause and the expanded reader. Return to chat and stop playback. Repeat the menu and scrolling checks with blur off and larger text.

**User result** — Awaiting feedback. Record any failure by step, device and rendering mode. Keep [the remaining comparison and cost runs](07-verification.md#5-measure-the-cost-and-close-the-phase) open even if the short checklist passes.

### 2026-12-16 · Phase 7 physical ADB run and two fixes

- **Phone.** The user installed AntiGem Dev and requested testing over ADB. Tested the installed Android 16 app on CPH2487. See [measurements and outstanding cases](07-verification.md#results--2026-12-16) for geometry, screenshot comparisons, the 24 timed trials and two supplemental frame samples. No sends, provider changes or new conversations. Restored the original conversation, empty editor, collapsed work, 1× playback speed, dark theme and blur on. Pixels below the status area matched the opening capture. The app process stayed alive. No Gradle tasks, compile, installs, emulator or test APK runs.
- **Model search.** The selected word collapsed to a caret after filtering and dismissing the dropdown. In `ComposerEditor.kt` save the selected range when a picker borrows focus. Restore it only for the same chat and field, unchanged text and a collapsed cursor at a previous endpoint, outside IME composition. `ModelPickerDropdownTest.kt` covers outside dismissal and selection, then types replacement text.
- **Header.** The basic band left scrolling text readable across the title and project. In `ChatBackdrop.kt` keep the surface opaque through the measured header, fading over its existing overhang. The live path is unchanged. Added a contrasting underlay case at two heights to `ChatComparisonTest.kt`.
- **Reference.** Compared with Mangi-11’s [Eta revision 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95), GPLv3, `ui/app/AgentAppShell.kt`, `ui/components/TopBarBackdrop.kt`, `AgentModelPicker.kt` and `chat/AgentChatInputBar.kt`. AntiGem protects the extra project line and preserves draft selection through its searchable overlay.
- **Limitations.** No post-fix build or retest. The phone denied a recording file and a one-second raw video attempt returned zero bytes. The ADB client was closed. Android left its recorder process asleep and denied shell signals. Used screenshots and sampled scanlines instead. Keep transition checks open.

**Retest on the next build**

1. Select a word in the middle of a draft. Tap the model, filter and tap outside. Type a letter. It should replace just that word. Repeat after choosing a model in a disposable chat and with the other blur setting.
2. Disable blur, expand a tool group and scroll text under the title and project. In light and dark, both labels should stay clear and the fade should start below the controls. Re-enable blur and check the softened band.
3. On a chat slow enough to show shimmer, watch the editor rim until the reply appears. Check for any brief pale flash.

**User result** — Awaiting retest. Keep the remaining physical and automation cases open.

### 2026-12-16 · Phase 6 sidebar to Settings

- **Feedback.** The user reinstalled and reported the previous update working, without individual results for each Phase 7 case. The Settings gear felt disjointed. The previous handler launched an independent Material drawer close at the same time as the full-screen slide and fade.
- **Change.** In `ChatScreen.kt` and `HistorySettingsTransition.kt`, the sidebar gear keeps the drawer open. The whole page moves toward the start at one quarter the incoming Settings displacement. The page stays opaque, with chat glass retained until covered. The covered drawer stops drawing and cannot receive taps or accessibility navigation. Back at the root or Done reverses the slide to the same history. Other Settings entry points, Settings subpages and immediate conversation selection retain their previous transitions.
- **Attribution.** Adapted 2026-12-16 from Mangi-11’s [Eta revision 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95), GPLv3, `ui/components/pane/ConversationPaneChrome.kt`, `ui/app/AgentAppShell.kt` and `ui/app/AgentAppRoot.kt` (`pushRoute` and `RootOpaqueSlideTransition`). AntiGem uses its existing 320/280 ms timings and a shared Compose transition with mirrored RTL motion over the Material drawer.
- **Verification pending.** Added a case in `HistoryOverlayTest.kt` for open history, scroll retention and interrupted motion. Source work only. No builds, tests, ADB commands, installs or other verification commands for this change.

**Phone retest**

1. Filter history and scroll down. Tap the gear. Settings should enter in sync with the drawer moving slightly aside, with no flash of the chat.
2. Open Appearance. Back should return to Settings, then to the same open history with the same filter and scroll position. Try Done from a subpage and Back during opening.
3. Select a chat. The drawer should still disappear immediately. Reopen and dismiss it normally by swipe or Back.

**User result** — Awaiting retest.

### 2026-12-16 · Phase 4 neutral read-aloud action

- In `ReadAloudUi.kt`, removed the tinted disc and matched idle Play to Copy. Kept the 18 dp play glyph, touch target and active controls. This follows the idle and active tint distinction in Mangi-11’s [Eta revision 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95), GPLv3, `ui/components/SpeechControls.kt` and `ui/components/chat/ChatMessageItem.kt`.
- Source change only. No verification commands. Awaiting phone feedback.
1. In light and dark mode, check that Play is neutral beside Copy. Start and stop playback. The active controls should retain their accent and return to neutral when stopped.

### 2026-12-16 · Phase 6 stationary drawer under Settings

- **Feedback.** The user reported more lag and requested that only Settings move. This supersedes the earlier quarter-width drawer motion.
- **Change.** Removed the drawer translation layer in `HistorySettingsTransition.kt` and `ChatScreen.kt`. Keep the open drawer in place while the opaque Settings page enters and leaves. Covered history skips drawing. The Material drawer still owns ordinary swipes and the existing chat-selection shortcut still closes immediately.
- **Opening work.** The previous Settings animation was idle on ordinary drawer opens. Separately, `ChatHistoryDrawer.kt` rebuilt the tree and rows on every visibility change. Reuse them for unchanged data, filters, pins, grouping and local date. `HistoryRows.kt` shares the local midnight calculation so reopening on a new day refreshes the headings. The impact on frame times remains unmeasured.
- **Reference.** Compared with Mangi-11’s [Eta revision 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95), GPLv3, `ui/app/AgentAppRoot.kt`. Keep Eta’s open history state and opaque foreground slide, omitting movement of the underlying page.
- **Verification pending.** Updated `HistoryOverlayTest.kt` to check a fixed drawer during entry, interruption and return. No build, tests, ADB or other verification commands.

**Phone retest**

1. Open and close history several times by button and swipe. Compare the first open with later opens.
2. Scroll partway, tap the gear and use Back or Done. Only Settings should move. Check that the same rows remain in place, including when pressing Back during entry.

**User result** — Awaiting retest.

### 2026-12-16 · Phase 6 large history performance

- **Request.** Reduce lag opening the drawer and avoid sorting or replacing every session row for one changed conversation. Leave Material gestures, solid history, instant selection and the stationary drawer under Settings in place.
- **Sources.** `ChatViewModel.kt` and `ConversationOrder.kt` merge up to six agents on a background dispatcher. Equal timestamps retain provider order, the newest copy of a duplicate ID wins and an out-of-order provider is sorted independently. `ChatScreen.kt` prepares Claude descendants only for the Claude controls. `TeamCore.kt` and `TeamsDb.kt` share a background query for chats and unread counts using the existing line index. No schema changes.
- **Rows.** `HistorySnapshot.kt`, `HistoryRows.kt`, `HistoryListState.kt` and `ChatHistoryDrawer.kt` prepare the list while closed. A newer request cancels publication of an older result. Normal and search views keep separate snapshots and scroll offsets. Unchanged ordering permits replacing individual session slots with the same key index. New order, membership, pins, filters and expansion can rebuild the index in the background while reusing unchanged session objects. Full provider lists still require a linear scan. Visible rows read their own status. `ChatHistoryFilters.kt` uses prepared project labels. `HistorySearchDialog.kt` filters on a worker and uses lazy project chips. Transcript reads still require explicit activation.
- **Reference.** Compared with Mangi-11’s [Eta revision 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95), GPLv3, `ui/components/pane/ConversationPanePanel.kt`, on 2026-12-16. The keyed history, grouping and retained scroll state correspond to Eta’s pane. The cross-agent merge, archive inheritance, Teams read and reusable rows are AntiGem implementations.
- **Verification pending.** Added `HistorySnapshotTest.kt` for up to 10,000 synthetic conversations, merges, row identity, filtering, pins, deletion, nested archives, Teams and midnight. Updated `HistoryPaneTest.kt`, `HistoryOverlayTest.kt` and `ChatMenuTest.kt` including a 1,000-chat closed-drawer update. `TeamChatListTest.kt` compares the batch query with the existing single-chat counts in a disposable database. No builds, tests, ADB, installs or verification commands. Earlier frame histograms predate this change. Initial population, low-memory behavior and speedup remain unmeasured.

**Phone retest**

1. Open a long history by button and by swipe. Compare first open after startup and repeated opens. Scroll down, close, then reopen. The visible chats should stay in place.
2. While another chat updates, open history and scroll. Check the running indicator, order and a pinned row. Toggle grouping, expand a parent, then jump to the current chat. It should reveal the right session.
3. Type and clear a search quickly. Try an agent, project, archive and Advanced Search. Check that the final query wins and closing Search restores the original list. Check Teams unread badges when available.
4. Open Settings and return. The drawer should stay put. Selecting a conversation should dismiss it immediately.

**User result** — Awaiting retest. Repeat the Phase 7 drawer and fling workloads on an updated build before claiming a speedup.

### 2026-12-16 · Phase 6 faster Settings entry

- **Feedback.** The user reported that the previous changes helped, but opening Settings still felt slow. The earlier physical timings covered the drawer and More menu. They did not measure the gear transition.
- **Entry.** `HistorySettingsTransition.kt` prepares the Settings homepage after the drawer and history list settle and the UI queue is idle. The prepared page is measured in its eventual slot but stays unplaced with Back and accessibility disabled. A direct gear tap proceeds immediately. The foreground layer alone reads the animated offset. The drawer remains stationary, stops drawing when fully covered and keeps its scroll position. `ChatScreen.kt` waits for the sidebar slide to finish before requesting security and project data. Direct Settings routes keep their existing timing.
- **Content.** `SettingsDialog.kt` keeps the same cards and search links in a keyed lazy list. `SettingsHomeCache.kt` keeps display hints per chat window and reads the file provider, runtime and pet preferences off the UI thread. On the first visit, uncached labels can appear after the slide. Live status subscriptions, search indexing, language preparation and card checks wait for entry. One-shot card refreshes run at most once per homepage visit, even after scrolling away and back. No new Settings rows, dependencies or persistent preferences.
- **Reference.** Adapted 2026-12-16 from Mangi-11’s [Eta revision 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95), GPLv3, `ui/screens/settings/SettingsScreen.kt` (keyed groups, cached status and asynchronous queries) and `ui/app/AgentAppRoot.kt` (opaque foreground slide). Idle preparation, the fixed Material drawer and the refresh lifetime are AntiGem adaptations.
- **Verification pending.** Added a preparation, reuse and one-time refresh case to `HistoryOverlayTest.kt`. No compilation, builds, tests, installs, ADB or verification commands. First-frame latency and animation smoothness remain unmeasured.

**Phone retest**

1. Open history and immediately tap the gear. Return, wait one second in history, then tap it again. Compare the first movement and the rest of each slide. History should stay fixed.
2. Try Back halfway through entry, then reopen. Back at the Settings root and Done from a subpage should return to the same history position. Back from idle history should close the drawer.
3. Scroll Settings to the bottom and back. Check the status labels, open a subpage, return to the same card and try Settings search. Repeat during a reply or in floating chat if available.

**User result** — Awaiting feedback.

### 2026-12-16 · Phase 6 original Settings fade and Mini Apps motion

- **Request.** Restore the pre-Eta Settings animation and move the sidebar with it. This supersedes the stationary Settings transition. The drawer’s ordinary opening and chat selection are unchanged.
- **Foreground.** Matched AntiGem `b57fddc7`, `ChatScreen.kt`, with a full-width 320 ms FastOutSlowIn slide and 250 ms fade on entry, and a 280 ms FastOutLinearIn slide and 200 ms fade on exit. `HistorySettingsTransition.kt` keeps the premeasured foreground layer, RTL mirroring and deferred refreshes.
- **Background.** The Mini Apps launcher uses Android’s activity transition. The explicit page animations in `MiniAppActivity.kt` and `res/anim/miniapp_push_out.xml` and `miniapp_pop_in.xml` supply the quarter-width drift and 15% dim. In `ChatScreen.kt` the open drawer and covered chat follow the Settings clock, with a separate scrim to avoid fading the live chat layer. Unlike the old independent Material close, Back and Done restore the same open history. Compared with Mangi-11’s [Eta revision 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95), GPLv3, `ui/app/AgentAppRoot.kt`, for the shared displacement and retained pane.
- **Verification pending.** Updated `HistoryOverlayTest.kt` for paired offsets, fade, interruption and scroll retention. Source comparison only. No builds, tests, ADB or other verification commands.

**Phone retest**

1. Tap the gear immediately after opening history, then after a short pause. Settings should slide and fade in while the open drawer shifts slightly aside and dims.
2. Press Back during entry, then try Done from a subpage. The drawer should return smoothly with the same filters and scroll position. Check that Settings search still works.

**User result** — Awaiting feedback.

### 2026-12-16 · Phase 8 Settings redesign plan

- **Request.** Reorganize Settings throughout, match Eta’s collapsing glass header and page pushes, open search from a trailing icon, show immediate rows, unify components and make installation progress, output and recovery clear. This supersedes the earlier staged row concept. The Phase 6 fade remains in the app until the new shell is implemented.
- **Plan.** [Overview and order](08-settings.md), [8.0–8.2 shell, search and navigation](08-settings/foundation.md), [8.3–8.4 personal settings](08-settings/personal.md), [8.5 guided setup and device tools](08-settings/setup.md), [8.6–8.7 runtime and terminal](08-settings/runtime.md), [8.8–8.9 agents and extensions](08-settings/agents.md), [8.10 Jarvis and Teams](08-settings/assistants.md), [8.11 data and support](08-settings/system.md) and [8.12 coverage and acceptance](08-settings/acceptance.md). Updated the guide index and Phase 7 navigation.
- **Source.** Compared the pinned local checkout of Mangi-11’s [Eta 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95), GPLv3, especially `ui/screens/settings/SettingsScreen.kt`, `ui/components/ScaffoldPage.kt`, `AdaptiveTopAppBar.kt`, `TopBarButtons.kt`, `GlassBackdrop.kt`, `TopBarBackdrop.kt`, `pane/ConversationPaneChrome.kt`, `ui/layout/AdaptivePageLayout.kt` and `ui/app/AgentAppRoot.kt`. Adaptations include the Search action, AntiGem’s effects fallback and solid history, individually lazy rows, existing deep links and searchable controls, and the setup terminal presentation. No upstream code copied into the app.
- **Findings.** Home currently composes whole groups lazily. Some child pages build large scrolling columns. Current search relies on a mounted row for focus. REA already has a live PTY for installation and removal. The redesign keeps it and distinguishes other manager logs. The cause and scale of any Settings frame stalls remain unmeasured.
- **Checks and phone test.** Source study and documentation only. Phone test N/A for planning. No Android changes, builds, tests, installs, emulator, ADB or verification commands. No runtime outcome claimed.
- **Next action.** Start 8.0 when implementing Settings. Preserve the open Phase 6 and 7 results. Record each 8.x slice and its phone feedback here.

### 2026-12-16 · Phase 8 architecture and navigation requirements

- **Planning change.** Added [8.0A](08-settings/architecture.md) for the feature-by-feature split of `SettingsDialog.kt`, host dependencies, shared components, state ownership and removal of migrated code. Apply the completion rule to every 8.x slice. The suggested 150–400 lines per file is a guideline.
- **Back order.** Added [8.0B](08-settings/navigation.md) with per-window visit history, a Settings host above retained panes, direct-entry boundaries, visible-only Back handling and restoration of suspended callers. This updates the original Settings-only scope for navigation. Keep the visual redesign scoped to Settings.
- **Reports.** Consolidated the supplied 2.0.9-beta.7 (168), `a8045999` examples and references to #326–328. The hidden-handler report appeared twice. [N01–N18](08-settings/navigation.md#return-cases) cover the supplied paths plus interruption and restoration. All cases are pending. Use the [sign-off record](08-settings/acceptance.md#refactoring-and-navigation-sign-off).
- **Source and status.** Reviewed current AntiGem activity, Settings, Chat, Teams and nested handler sources. The current Settings handler checks presentation, which does not establish foreground pane ownership. The existing Phase 8 Eta attribution still applies. No Android changes, builds, tests, installs, ADB, emulator or verification commands. Phone test N/A for this documentation change. Runtime behavior remains unverified.
- **Next action.** Record the 8.0 route inventory and baseline before implementing 8.0A and 8.0B. Keep the open Phase 6 and Phase 7 work recorded above.

### 2026-12-16 · Phases 3–4 · Arabic chat selection and floating page controls

- **Report.** On an Arabic interface, the custom message selection bar extended beyond the screen and the floating page controls could disappear. The selection bar also overlapped the header fade near the top of chat.
- **Change.** In `FeedSelectionLayer.kt` and `FloatingSwitcherWidget.kt` anchor the overlays at the physical top left before applying coordinates measured from that edge. Keep the actions in reading order, retain saved pill positions and keep the right-edge handle and collapse button at their physical anchors. In `ChatBackdrop.kt` share the band overhang with the selection bar. The chat frame already clears the measured header. Reserve the remaining blur or solid fade when choosing above, below or the first clear position. Android’s editable-field toolbar is unchanged.
- **Reference.** Compared Mangi-11’s [Eta 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95), GPLv3, `ui/components/TopBarBackdrop.kt`, `ui/components/chat/AgentChatBody.kt` and `ChatMessageItem.kt`. AntiGem retains its custom cross-message selection and draggable page controls.
- **Status.** Source changes only. No builds, tests, installs, emulator, ADB or verification commands. Awaiting phone feedback. Phase 8 remains at planning.

**Phone retest**

1. Choose Arabic in AntiGem. Select message text at the left, center and right of the chat. Check Copy, Play and Select all, including horizontal scrolling with large text.
2. Select the first visible lines just below the header. Check that the menu moves below the selection when needed and stays clear of the fade with glass on and off. Try Select all and a selection near the composer.
3. Open and drag the page switcher, expand it horizontally and vertically and try the separate overview pill and right-edge handle. Switch to English and confirm the saved position and selection menu still work.

### 2026-12-16 · Phase 8.0 · Settings route inventory

- **Work.** [Inventory](08-settings/inventory.md) and [coverage map](08-settings/acceptance.md#coverage-map) connect the section names, four agent enums and Jarvis pages to their current bodies, callers, parents, conditions, search anchors and feature owners. Recorded the server guard gap, conditional route differences, cross-links, setup, launcher, system returns and direct-entry expectations.
- **Baseline.** The transition values are from `HistorySettingsTransition.kt` and the previous `SettingsDialog.kt`. Actual latency, frame cost, memory and the cold versus prepared comparison remain unknown. Preserve the fade until 8.1. No verification or device commands.
- **Phone test N/A** for the source inventory itself. Continue to 8.0A. Record authorized timing runs separately before changing motion.

### 2026-12-16 · Phase 8.0A · Settings launch and host

- **Entry.** Replaced the old `SettingsDialog` call and competing launch flags in `ChatScreen.kt` with one `SettingsLaunch`. `ChatSettingsRequests.kt` handles incoming links, reconnect and font restart. `ChatViewModel.kt` still accepts section names. The request now carries the typed page from `DshChatUi.kt` without a process-wide DSH page variable. The VM and `JarvisController.kt` consume only the matching request. The shared request bridge is temporary until 8.0B can address a specific window and visit.
- **Routing.** `SettingsSection.kt` retains the public package, names, titles, Jarvis mapping and runtime-dependent parent. `SettingsSearchData.kt` shares the cycle-checked parent walk. In `ui/settings/navigation/`, `SettingsRoute.kt` carries agent enums, language ID, pet or pack ID and Ubuntu path. `SettingsAvailability.kt` gates indexing and opening. Invalid links keep the current valid page or land on home with a localized notice in `en.json`. The chroot editor no longer substitutes another installation for a missing explicit path in `ChrootSettingsScreens.kt`.
- **Host.** `SettingsScreen.kt`, `SettingsChrome.kt` and `SettingsNavigation.kt` own the existing header, search, local Back, dismissal and unsaved-server prompt, including incoming requests. Removed the extra Back handler from `ClaudeSettingsScreen.kt`. `SettingsSearchApi.kt`, `SettingsSearchScreen.kt` and `ThemeGallery.kt` use presentation-local targets and return focus state. Existing row tags, preferences, callbacks for actual writes, setup jobs and the Phase 6 transition remain. No Settings rows added.
- **Temporary bindings.** `ChatSettingsContent.kt` binds existing pages to the selected route. Keep the home and pet list anchors here until 8.0B–8.3. Move app handoffs, Teams and terminal presentation to the window in 8.0B. Replace `SettingsChrome` with the 8.1 scaffold. Migrate home and search in 8.2, appearance and switcher bindings in 8.3–8.4, and device tools in 8.5. `LegacyRuntimeSettings.kt` supplies server and terminal drafts from loaded preferences until 8.6–8.7. `LegacyAgentSettings.kt` binds MCP, skills and permissions until 8.8–8.9. Security and project reads now start on Commands & Permissions. Jarvis, shared Teams settings, installer and inspector callbacks, data, diagnostics and support move with their [feature owners](08-settings/inventory.md) by 8.11. Removed unused model, quota, account, local tool and command callbacks. `SettingsDialog.kt` remains large because it holds the existing feature bodies and their dialogs until each moves. It no longer implements the host.
- **Reference.** Compared Mangi-11’s [Eta 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95), GPLv3, on 2026-12-16. Under `ui/`, `app/AgentAppRoot.kt` keeps the pane when pushing Settings, `app/AgentAppShell.kt` leaves its header to the page and `screens/settings/SettingsScreen.kt` and `components/ScaffoldPage.kt` separate navigation callbacks and page content. AntiGem retains its current Material presentation and uses its own request, search and editor contracts.
- **Evidence.** Added `SettingsNavigationTest.kt` for agent page resolution, stale targets, repeated delivery, server guards, entity returns, availability and breadcrumbs. No builds, compilation, tests, lint, installs, ADB, emulator or verification commands. All N01–N18 remain pending. In particular N04–N07 still need caller restoration, N08 still needs cross-link history and offscreen focus, N12 still needs exclusive nested Back ownership and N18 still needs focused-window, interruption and recreation evidence. The existing search focus delays and expiry remain until 8.2.

**Phone checklist for AntiGem Dev**

1. Scroll history, tap the gear immediately and try again after a pause. Open Appearance, use Back twice and check the same open history and scroll position. The existing slide and fade should remain.
2. From Settings search for an enabled agent's MCP page. Open it, use system Back to return to the results, then Back to the original page. Repeat with the arrow. Try Claude Code if enabled.
3. In Where agents run, change an editable field without saving. Select another page through search. Choose Keep editing, close search and check that the draft remains. Use Done and discard only the temporary edit.
4. Open Terminal settings from its gear and check the saved terminal choices. Try an enabled agent shortcut and confirm the correct page opens. Avoid starting an install or changing credentials.

**User result** — The user tested the update, reported good results so far and requested 8.0B. Individual cases were not reported separately. Keep the earlier Phase 6 and 7 retests open.

### 2026-12-16 · Phase 8.0B · App history and Back

- **Starting point.** User tested the 8.0A update, reported good results so far and requested this phase. The original [reports and paths](08-settings/navigation.md#return-cases) are still the comparison cases. The old report revision is not a result for this work.
- **Windows.** `ui/navigation/WindowHistory.kt`, `WindowState.kt`, `WindowNavigation.kt`, `DrawerAnchor.kt`, `BackPreview.kt` and `WindowSettings.kt` replace the single previous page and independent switcher target. `MainActivity.kt`, `FloatingChatActivity.kt` and the compatibility entry in `Navigation.kt` supply window-local owners. `PageOverview.kt` and `FloatingSwitcherWidget.kt` accept no selected pane while Settings is foremost. The window captures the page being left. The active visit controls input. Retained branches get a detached dispatcher when covered. Predictive Back can reveal retained callers without mounting a form or opening Private Space. Cancel abandons the gesture.
- **Settings.** `ChatScreen.kt` contributes live account and drawer state. The overlay now sits above the panes. `HistorySettingsTransition.kt`, `HistoryPane.kt`, `ChatHistoryDrawer.kt` and the window adapter retain the gear path, including idle preparation. `ChatSettingsContent.kt` launches Terminal and supported Teams visits without dismissing Settings. Home links, pet, Jarvis, chat agent and reconnect actions use the direct request bridge in `ChatSettingsRequests.kt` or their own window. See `HomeRouter.kt`, `PetFloating.kt`, `JarvisController.kt`, `ChatViewModel.kt`, `AgyChatControls.kt`, `DshChatUi.kt`, `DshReinstallDialog.kt` and `LocalChatUi.kt`. GitHub Clone and open still closes its Settings visit.
- **Local steps.** `SettingsNavigation.kt` tracks actual visits, the direct root, return to results and guarded departures. `SettingsScreen.kt`, `SettingsChrome.kt`, `SettingsSection.kt` and `SettingsDialog.kt` use visit identity for Back, direction, restoration and terminal display preferences. Static parents remain for breadcrumbs. Existing section names, agent page keys and search tags remain. No new settings rows.
- **Teams.** `TeamsNav.kt` sends one typed request. `TeamsHistory.kt` and `TeamsScreen.kt` own the local path and Needs. `TeamPage.kt` opens board tasks locally. `MemberPage.kt`, `MemberEditor.kt`, `TasksUi.kt` and `TeamChatScreen.kt` account for unavailable content. Added user-facing fallback text in `en.json`. Original chat IDs and agents are captured before switching. The existing chat backend remains shared between windows.
- **Nested handlers.** `IdeScreen.kt`, `LocalTerminalDialog.kt`, `BrowserScreen.kt`, `ImeOverlays.kt`, `NetworkScreen.kt`, `ApiRequest.kt`, `ApiScreens.kt`, `NotesScreen.kt`, `PrivateSpaceScreen.kt`, `SpaceSettingsUi.kt` and `AgyVoiceCallUi.kt` handle local dismissal, editor guards and the order of temporary UI. Both recovery exits use the existing saved-key acknowledgment. No credential, recovery key or editor body is added to the navigation Bundle.
- **Attribution.** Compared Mangi-11’s [Eta 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95), GPLv3, on 2026-12-16. `ui/app/AgentAppRoot.kt` retains pane state on push and distinguishes detail routes. `ui/components/pane/ConversationSidePaneScaffold.kt` gates Back by active pane and lifecycle. AntiGem uses its own per-window stack, retained views and drawer fade. The opaque Settings transition remains in 8.1.
- **Checks and limits.** Added `WindowHistoryTest.kt` and extended `SettingsNavigationTest.kt`. No build, compilation, lint, test, install, emulator, ADB or verification commands. Live drafts are retained while their Settings visit is suspended. Recreation restores identifiers and saveable controls. In-memory drawer queries, imported plan contents and secrets are excluded. A visual predictive preview is limited to safe retained window callers. Local forms, two visits using one pane and Private Space need separate device coverage. Independent Android dialogs, two windows sharing the chat backend, focus restoration, animated interruption and memory under repeated suspension remain unverified. Search row positioning and fixed focus delays remain in 8.2.

**Return-case ledger** for the 2026-12-16 working tree. Each row awaits device evidence for the [full walk](08-settings/navigation.md#return-cases), including the equivalent arrow where present, focus, drafts and hidden side effects. M is main and F is floating.

| Case | Host | Starting path and expected action | Observed |
| --- | --- | --- | --- |
| N01 | M | Chat → IDE → Files → Notes reverses one visit at a time | Pending |
| N02 | M, F where supported | Browser → another pane returns to Browser, then local tab and web history | Pending |
| N03 | F | IDE → Terminal or Browser returns to IDE, then floating Chat | Pending |
| N04 | M | Settings → Teams → Open Teams returns to Teams settings, home and history | Pending |
| N05 | M, F | Ubuntu → Terminal returns to the chosen instance and position | Pending |
| N06 | M, F | Terminal → Settings → Terminal restores Settings first, then the caller | Pending |
| N07 | M, F where supported | Direct Terminal, Network and Pets entries exit to the invoker | Pending |
| N08 | M, F | Search → result → cross-link unwinds to result, results and origin | Pending |
| N09 | M | Teams → DM or work chat returns to its member or task, then prior chat | Pending |
| N10 | M | External Teams detail skips stale routes. Needs closes onto fresh Home | Pending |
| N11 | M | Team board → task returns to the same team and tab | Pending |
| N12 | M, F | Switch panes with local UI open. Hidden handlers leave it untouched | Pending |
| N13 | M | Covered Network request or environment editor stays unchanged | Pending |
| N14 | M | Notes search closes and clears before leaving Notes | Pending |
| N15 | M | Recovery keeps acknowledgment mandatory. Quick unlock Back follows Finish | Pending |
| N16 | M, Network window | Traffic clears selection, then scope, then uses capture or root policy | Pending |
| N17 | M, F | Voice controls, picker and log close before minimizing a call | Pending |
| N18 | M, F | Cancel, interrupt, rotate, switch windows and repeat a callback without replay | Pending |

**Phone checklist for AntiGem Dev**

1. Switch Chat → IDE → Files → Notes. Start a search. Back should clear search, then return through Files and IDE to Chat. Open a page from Browser and return once.
2. Open Terminal settings from the gear. Tap Launch Terminal Now. Back should return to Terminal settings. Back again should return to the original Terminal session. Repeat in floating chat if available.
3. Scroll history, open Settings → Teams → Open Teams. Return to Teams settings, then Settings home, then the same open history. Try a Teams member chat or a board task if available.
4. From Settings search, open an agent MCP page and follow a setup link. Back should retrace the link, result, query and starting page. Cancel a Back gesture halfway and check nothing was dismissed.
5. With a disposable unsaved Network request or a chat selection open, switch to another page and press Back. The original state should remain, with no hidden save, discard or prompt. No recovery reset, pairing or installation is needed.

**User result** — Awaiting feedback. Record actual device outcomes and retest failures before starting 8.1.

### 2026-12-16 · Phase 8 · Settings localization requirement

All user-facing Settings text must use i18n. [Every slice](08-settings/architecture.md#settings-localization) must migrate hardcoded text encountered during implementation. [Final acceptance](08-settings/acceptance.md#acceptance-checklist) also covers earlier pages and shared components.

Phone test N/A for this plan update. No Android code or translations changed. No verification commands run. The 8.0B phone test remains pending.

### 2026-12-16 · 8.0B physical navigation results

User-authorized ADB run on OnePlus CPH2487, Android 16 (API 36), portrait 1240 × 2772, 476 dpi, gesture navigation, font scale 0.90 and animator scale 0.5×. Installed AntiGem Dev `ai.antidev` 2.0.9-beta.7 (168), last updated 19:35:47 local time. Exact APK source revision unknown. Main window only. No build, install or source changes. These results update the earlier pending ledger.

| Case | Observation |
| --- | --- |
| N01, N14 | Back hid the keyboard, then cleared Notes search. Further Back steps returned to Files, IDE and Chat. The Notes arrow also cleared search and then returned to its caller. |
| N02 | Browser returned to the same new tab from Notes, Files, IDE, Terminal and Teams. Back closed the tab overview. Address focus, web history and Private Space paths remain open. |
| N04 | System Back and arrows returned through Teams settings, Settings home and the open drawer. The scrolled Settings and drawer positions were retained. |
| N06, N07 | Terminal gear → Terminal settings → Launch Terminal Now → Back restored the scrolled Terminal settings. Back, arrow and Done returned to the terminal in separate attempts. Pets and Network direct entry untested. |
| N08 | Search for MCP → Claude Code MCP → REA setup → ADB Connect unwound to REA, Claude MCP and the original scrolled results with query and cursor. Codex MCP opened separately and returned to results, then Settings home. No installs or pairing. |
| **N09 failed twice** | Starting with empty New Chat, opening an existing member conversation and unwinding through Teams left the member conversation selected. Reproduced with and without Browser in the path. Back to the member itself worked. Starting with an existing conversation restored it correctly through Settings and history. |
| N11, N12, N18 | A detour through a member and DM restored the team Board and Done filter. No task available in the inspected filters. Switching to Notes and Files restored the same scrolled Appearance page. An injected edge gesture cancellation left ADB Connect visible. Full predictive animation, rotation, duplicate callbacks and other nested states remain unverified. |
| N03, N05, N10, N13, N15–N17 | No completed run. No Ubuntu instance was installed, Network Interceptor was off and Private Space was unset. Floating, external Teams links and voice panels remain untested. |

**Next action.** Investigate how `restoreVisitedChat` handles an unsent chat absent from `allConversations`. Retest New Chat → Teams → member → existing DM → Back through member and Teams to the original empty chat. Repeat with a saved conversation as a control. No full sign-off yet.

### 2026-12-16 · 8.0B · N09 unsent caller

- The visit saved the ID, but the missing-history guard rejected the unsent chat. With no saved chats for that agent the external-link loader could instead wait for history and request a nonexistent transcript.
- `WindowNavigation.kt`, `WindowHistory.kt` and `WindowState.kt` retain the unsent identity and shared draft choice. Only IDs and workspace information join saved state. `ChatViewModel.kt` cancels outstanding link selection and reattaches the original unsent session via `AgentChatBackend.startNewChat` and the six existing backend reset paths. Existing conversations still go through history, including availability checks. Text and files stay with the existing composer draft keys.
- Source changes only. The user waived the phone gate for moving into 8.1. Repeat N09 from an empty chat, then a draft with attachment and chosen project, then a saved chat. Check same-agent and cross-agent DMs and task chat. Keep all gaps in the physical ledger above, including floating and N18. No verification commands.

### 2026-12-16 · 8.1 · Shell and list migration in progress

- Compared Mangi-11’s [Eta 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95), GPLv3. Under `ui/`, used `components/ScaffoldPage.kt`, `AdaptiveTopAppBar.kt`, `TopBarButtons.kt`, `pane/ConversationPaneChrome.kt`, `layout/AdaptivePageLayout.kt`, `screens/settings/SettingsScreen.kt`, `app/AgentAppShell.kt` and `AgentAppRoot.kt`. Miuix 0.9.5-rc06 provides measurement, title state, spring and bar material. AntiGem keeps the hardware gate, one window-local visit owner, a separate 15% dim and the drawer’s idle preparation slot.
- `SettingsScreen.kt`, `components/SettingsScaffold.kt`, `SettingsHeader.kt` and `SettingsMotion.kt` replace the fixed `SettingsChrome` bar and fading bodies. `navigation/ServerLeaveDialog.kt` keeps the existing guard. `HistorySettingsTransition.kt`, `WindowSettings.kt` and `BackPreview.kt` coordinate the opaque cover with the pane. No fresh timing measurements authorized.
- Removed the permanent search pill, home status probes and cache. `home/SettingsHome.kt` preserves the pre-8.2 links and availability. `SettingsRows.kt` and search results draw separately keyed rows. Themes and Termux Support moved from `SettingsDialog.kt` into feature files. Next work covers form rows and remaining shared controls. No verification commands.

### 2026-12-16 · 8.1 · Settings shell and shared components

- **Shell.** Both windows use `WindowSettings.kt` and `SettingsScreen.kt`. Each local visit owns the Miuix bar, measured insets, menu host, list and bar state in its saveable scope. `SettingsHeader.kt` uses 28 dp Back and Search symbols with 48 dp minimum action space. Long-press Back or use its accessibility action for Close Settings, through the existing Done guard. The compact threshold is 600 dp and the reading width is capped at 840 dp. `SettingsScaffold.kt` reuses `ChatBackdrop.kt` for the page. Only a scrolled bar or overlay requests capture. Inactive branches lose live glass, input, accessibility and the active Back owner. Basic mode uses the same Miuix title path, a themed fade and solid circle controls. Title blur is disabled for legibility.
- **Motion.** The Phase 6 Settings fade is superseded. `SettingsMotion.kt` and `HistorySettingsTransition.kt` use the opaque full and quarter-width RTL-aware translations from Eta, a single 15% scrim per transition and a synchronous zero-scale path. Programmatic timing follows the 500 ms response 0.8, damping 0.95 curve from compose-miuix-ui contributors’ `miuix-nav` 0.9.5-rc06 `NavMotion.kt`, `NavDriver.kt` and `NavSettleEasing.kt` ([Apache 2.0](../../app/src/main/assets/licenses/miuix-Apache-2.0.txt)). No navigation dependency added. Local transitions retain a pair and reverse on interrupted Back. The window retains the two newest Settings sessions plus an optional unplaced preparation slot. Older visits rely on saveable state and separately held Terminal drafts. A direct shortcut bypasses a prepared Home root. Predictive preview remains limited to the safe window callers in 8.0B.
- **Pages and controls.** `SettingsCards.kt`, `SettingsRows.kt`, `SettingsChoices.kt`, `SettingsForm.kt`, `SettingsStatus.kt` and `SettingsOverlays.kt` provide individually keyed navigation rows, grouped fills and dividers, switches, anchored options, larger choice sheets, sliders, editor fields, pinned actions, progress, filtered collections and removal confirmation. `ThemeGallery.kt` and `ModernUiCard.kt` use shared controls. `appearance/ThemesPage.kt` and `runtime/TermuxSupportMenu.kt` replace the previous small pages. Appearance now uses lazy sections and keeps pending text size outside them. Existing appearance preview, launcher, jump and header editor implementations remain in the large `SettingsDialog.kt` until 8.3–8.4. The guide’s feature ownership map still applies to other legacy bodies.
- **Forms.** Moved `TerminalSubScreen` to `terminal/TerminalPage.kt`, `TerminalFontRow.kt` and `SshFields.kt`. Font picker ownership stays with the visit. The password is masked. Cancel resets the SSH draft, Save remains explicit and the form flags ports outside 1–65535 instead of silently substituting the stored port. SSH drafts are held in memory by window and visit, never in saved state. `connections/ServerDefaults.kt` reads initial paths, profile data and defaults on IO. `ServersSettingsScreen.kt` uses the profile collection and removal confirmation. `LegacyRuntimeSettings.kt` keeps its preference bindings until 8.6–8.7. The server guard ignores disposal from another visit.
- **Work and search.** `ChatSettingsContent.kt` and `SettingsVisibility.kt` replace the old home cache and heavy live summaries. Agent menus defer refreshes. Language loading moved to the language page. The ADB and REA pages gate refreshes and stop their polling when covered. The existing Settings search index is built on demand after settlement. Results and recent items are independently keyed and the saved list is detached during pending reads. `SettingsSearchApi.kt` uses settlement and placement for focus and one flash. Appearance and Terminal map search titles to lazy sections before requesting the mounted row. Existing IDs, agent page enums and literal tags remain. New and encountered labels, counts, hints, confirmations and status messages moved to `L` and `en.json`. No separate search data file.
- **Limits.** `LegacySettingsBody` gives custom unmigrated bodies the measured bar inset, so their scroll clips below the bar until they adopt the edge-to-edge list or scroll modifier in their feature slice. Some legacy forms still compose eagerly, start their own work and manage independent dialogs. Deep suspension cannot restore arbitrary non-saveable legacy editor state. 8.2 still owns the new home hierarchy, search expansion, full offscreen and hidden-target resolution, and focus across every result type. The full localization audit remains in 8.12. The early timing baseline, frame cost, shader fallback on older devices and memory under repeated suspension are unmeasured.
- **Evidence.** Source changes only. No build, compile, test, lint, install, ADB, emulator or verification commands. Preserve all untested cases in the physical results above and prior Phase 6–7 work. No device sign-off.

**Phone checklist for AntiGem Dev**

1. Repeat N09 with the original empty chat, a draft with a file and a saved chat. Check selected agent and project, then repeat through Browser or Settings.
2. Compare an immediate gear tap and a prepared tap. Check opaque entry, reverse during entry, Home scroll, search and the same open drawer on exit. Repeat at zero animation scale and in RTL.
3. Compare short Themes or Termux Support, long Appearance, and editable Terminal. Scroll to both ends with effects enabled and disabled. Check title, buttons, status-bar fade, last row, keyboard, wide window and large text. Try a short choice and a palette sheet, including Back and keyboard focus return.
4. Repeat N04 and N06–N08 with system Back, arrow and Close Settings. Search for offscreen text, launcher, cursor and keyboard settings. Check the query, cursor, scroll, title position and TalkBack on return. Keep or discard a disposable server edit, and scroll an SSH draft offscreen and back without saving.
5. Repeat in floating where supported. Interrupt a push, cancel a predictive gesture, rotate and revisit during a live update. Check that only one surface responds, no service action repeats and the same draft returns. Record N12 and N18 gaps separately.

**User result** — Awaiting feedback. The user waived the 8.0B retest gate only. Next action is the authorized 8.1 phone comparison, then [8.2](08-settings/foundation.md#82--home-search-and-navigation).

### 2026-12-16 · 8.1 · Settings home screenshots

User-requested ADB screenshots on the physical OnePlus CPH2487, 1240 × 2772, dark theme, main window. AntiGem Dev `ai.antidev` 2.0.9-beta.7 was already open to Settings. Last package update 20:41:51 local time. Exact source revision unknown.

- [Expanded](../../output/eta-ui/settings-qj9zne/expanded.png) and [scrolled](../../output/eta-ui/settings-qj9zne/scrolled.png) captures show the title moving from the start to the center. Content softens behind the pinned controls through the status area. Scrolling back restored the expanded header.
- At rest the button circles are indistinct against black. The floating sparkle control overlaps the Themes chevron. Home still uses the pre-8.2 groups. No settings changed. These captures cover only home scroll, leaving the rest of the 8.1 checklist and N09 open.

### 2026-12-16 · 8.2 · Home comparison

Compared both 8.1 OnePlus captures with `docs/readme/screens/settings.webp`, `docs/resources/settings_preferences.jpg` and the pinned Eta Settings screenshot. Restore distinct theme-based icon colors and shorter labels. Keep the collapsing title and glass. Mangi-11’s [Eta 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95), GPLv3, supplies the group rhythm and small titles in `ui/screens/settings/SettingsScreen.kt`, the body and summary hierarchy in `components/AgentModelPicker.kt`, capture behavior in `components/ScaffoldPage.kt` and the coordinated search spring in `components/pane/ConversationPaneChrome.kt`. Adapt for wrapping text, AntiGem tiles, the header search origin and individually keyed rows. No verification commands.

### 2026-12-16 · 8.2 · Destinations and search migration

- `SettingsHome` and `SettingsDirectories` replace the long menu. The new section identifiers are CHAT_NAVIGATION, NOTIFICATIONS, AGENT_SELECTION, CONNECTIONS, DEVICE_TOOLS, EXTENSIONS, DATA_RECOVERY and ABOUT_HELP. The old sections still accept direct entry. `SettingsSection` defines the canonical parent tree. `ChatSettingsContent` binds each actual destination. The switcher uses an edge grip in Settings, keeping its normal position outside the page.
- `AppearanceSubScreen` now links to Themes and Pets. Its message controls moved once to `chat/ChatNavigationPage.kt`, with the existing Jump and Header editors still in the compatibility file for 8.4. `AgentsSettingsPage` owns selection and Apply. Alert and vibration tags moved from AGENTS to NOTIFICATIONS in `ChatAlertsSettings` and `notifications/NotificationsPage.kt`. `TerminalPage` links to Termux Support or X11. Directory links have no row tags. Search recents translate previous static IDs for the two split sections.
- The host hands presentation, recents, loading and result return to `search/`. Search navigation uses visit IDs, generated keys and dynamic entity IDs. `SearchList` counts lazy intervals from the actual filtered declarations. Form parts reference stable keys. No device or compiler evidence. Remaining work in this slice covers conditional disclosures, access changes, focus and final handoff.

### 2026-12-16 · 8.2 · Home, search and navigation

**Source changes only, both window hosts.** The user approved proceeding after the main-window 8.1 captures. No compilation, builds, tests, lint, Gradle tasks, installs, ADB, emulator or verification commands. No post-change screenshot. The earlier N09 fix, wider 8.0B and 8.1 cases, and previous verification gaps remain open. No timing or device sign-off.

**Home and routing**

| Destination | Ownership and access |
| --- | --- |
| MAIN | `home/SettingsHome.kt`, `SettingsRows.kt` and `components/SettingsCards.kt` show Personalize, AI, Workspace and App. Only unlocked users see Developer options. No service status or runtime queries in the home list. |
| APPEARANCE, CHAT_NAVIGATION, NOTIFICATIONS | Themes and Pets link from Appearance. Chat links to Floating pills, Message queue and STEM, and owns the original message, jump, header and URL controls. Notifications uses the original AgentNotifier and ChatCompletionMonitor setters. The Appearance sample is decorative and uses the current base scheme. |
| AGENTS, AGENT_SELECTION, EXTENSIONS | Enabled agent pages use their own routes and logos. Selection keeps its existing confirmation and restart. The shared links replace `GlobalContextEntryRow`, `AgentMemoryEntryRow`, `EgmEntryRow` and the old queue summary. Extensions links to commands, plugins and individual MCP editors. Typed pages keep their agent enums. |
| TERMINAL, CONNECTIONS, DEVICE_TOOLS | Terminal links to Termux Support or X11. The phone runtime still controls the Termux-only notice. Servers retains the PC notice and dirty editor guard. Connections links to Servers, PC and GitHub. Device tools retains the Android development ABI gate and links to ADB, automation, REA and Network. |
| DATA_RECOVERY, ABOUT_HELP | Files, local-only Backups, Checkpoints and Protection keep their existing storage and destructive guards. About retains the unlock gesture, with links to Updates, Changelog, Troubleshoot and conditional Donate. |
| Direct entries and returns | `navigation/SettingsNavigation.kt` keeps a local root and actual visits. `SettingsAvailability.kt`, `SettingsRoute.kt`, `SettingsSection.kt`, `JarvisMcp` and `JarvisAppGuide` share route metadata and access checks. Missing entities can fall back to their parent. Existing window history, visits, direct-launch boundaries and service callbacks remain in place. |

**Adaptations.** In addition to the pinned GPLv3 sources in the comparison above, used Eta’s `ui/app/AgentAppShell.kt` and `ui/components/TopBarButtons.kt` for action geometry. Preserve the existing Miuix collapse, capture and motion. Use 12 dp gutters, 32 dp tinted tiles, 20 dp symbols, 16/21 sp medium titles, 13/18 sp supporting copy, a 4 dp text gap and inset separators. AntiGem lets labels wrap. The palette sample disappears on narrow layouts or at increased font scale. In the main window `MainActivity` requests the Settings-only edge grip from `FloatingSwitcherWidget`. The optional overview grip uses the opposite edge. Normal icon, size and horizontal position are retained outside Settings.

**Search and guards.** `SettingsScreen` delegates to `SearchPresentation`, `SettingsSearchField`, `SettingsSearchSession`, `SettingsSearchScreen` and `SettingsResultRow`. The field reveals from the trailing edge with Eta’s 0.88 / 360 spring. Index creation waits for settlement. Matching runs off the UI thread. The generated index remains authoritative. Names, localized paths, language versions, runtime, PC and agent availability feed results. The result list stays detached during pending reads. Last selection, editor selection and lazy offsets are scoped to the visit. A new search replaces the old one. Recent-item writes follow successful navigation. Jarvis result values and switches still use existing actions.

`SearchTargets`, `SettingsSearchApi`, `SearchList` and `SettingsForm` use generated IDs, agent pages, entity IDs and visit tokens. Language, pet, plugin, REA group and troubleshooting lists account for conditional items. Agent marketplace, plugin repository and skills tabs, manual setup and removal disclosures open without running their actions. Examples of hidden destinations include Monet, SSH, launcher style, message grouping, queue, vibration and notification options, pet speech and overlay, switcher layout, cloud, server mode and Jarvis voice. The final mounted static control is matched within the page using its localized accessor and tag metadata. A manual interaction or navigation can cancel a pending jump. Placement and settlement govern the tint and focus. Search result selection, Manage, Back, Done and new launches pass through the server leave guard. Credentials remain out of saved route state. Text changes use `en.json` and `L`, including counts, prompts, descriptions, search feedback and encountered legacy strings.

**Remaining risks.** The code has not been compiled or exercised. Confirm the generated index, translated collisions within one page, async availability and the actual focus target for legacy controls. Non-saveable legacy editor state on deep suspension still needs the owning feature migration. Existing jump and header dialogs remain in `SettingsDialog.kt` for 8.4. Retain the broader localization audit for 8.12. Cold and prepared entry, repeated search, motion, frame deadlines, memory and accessibility are unmeasured.

**Phone checklist when authorized**

1. N04 and N12. Compare the same expanded and scrolled positions on AntiGem Dev. Check the four groups, short copy, Aa sample, edge grip, optional overview, switches and chevrons. Return through Teams and the same open drawer. Repeat with large text, long translations, RTL, split screen, both glass paths and zero motion.
2. N08. From a scrolled Terminal SSH draft open Search during entry. Type immediately, change the cursor and select text. Visit a deep result and a child. Back should return to the child’s caller, then the same focused result and offsets, then the original header, draft and scroll. Repeat with keyboard, TalkBack, Clear, Escape, recents and a new search.
3. N05–N08. Try both MCP labels, an unavailable agent, languages, pets, a removed server, plugin marketplaces, a hidden switch, hardware restrictions and the PC notice. Check that no setting toggles itself. From an unsaved Servers edit try search, Manage, a new link and Close Settings. Cancel the guard and confirm the draft remains.
4. N06, N07, N12 and N18. Repeat direct Terminal, Network and Pet entries, foreground changes, repeated callbacks, interrupted slides, rotation and predictive cancellation in both supported windows. Include N09’s empty chat, draft, attachment and saved-chat controls from the earlier ledger.

**Next action.** Await explicit authorization for verification. Phase 8.3 has not begun.

### 2026-12-16 · 8.2 · Theme & appearance card

The user requested a more prominent first destination. `home/AppearanceCard.kt` replaces the Aa row with a separate card above Personalize. The whole card opens APPEARANCE and has one button action. The localized mode follows the resolved app theme, including System. `SettingsHome.kt` keeps the original lazy key. `SettingsRows.kt` no longer needs a preview slot. Navigation-only cards use the existing section search result.

Adapted the container-aware, theme-colored drawing in `ThemeModePreview` and `ThemeModeIllustration` from Mangi-11’s [Eta 0fbbd4b](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/screens/settings/AppearanceSettingsScreen.kt), GPLv3. AntiGem uses an original static sun and cloud or crescent and stars over hills. Brushes and paths use Compose’s drawing cache. No image loading, animation, new preference or service. Mirror the art in RTL and omit it on narrow layouts or at larger scales.

No verification commands or phone capture. In the 8.2 checklist, replace the Aa comparison with the following checks.

1. Compare Light, Dark and System with classic and Monet colors. Check the landscape, mode text and scroll under the existing header.
2. Tap both the text and illustration. Expect the same Appearance page and a single TalkBack action. Return to the same position.
3. Try RTL, a long translation, a narrow floating window and large text. Check wrapping and that the artwork gives way to labels.

Phase 8.3 remains untouched.

### 2026-12-16 · 8.2 · Header flash during page changes

The user reported a brief circle behind Back and Search when opening a child from the top of Settings. Losing input ownership switched the outgoing header to the filled, outlined fallback while it was still visible. `components/SettingsScaffold.kt` keeps the header style tied to the effects preference and window capability. Active ownership still gates backdrop capture, overlays and input. Scroll thresholds, title collapse and page motion are unchanged.

Compared Mangi-11’s [Eta 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95), GPLv3, in `ui/components/ScaffoldPage.kt`, `AdaptiveTopAppBar.kt` and `TopBarButtons.kt`. Eta keeps the same button component when the page backdrop is absent.

Source change only. No verification commands. On a future authorized phone run, open a child at the top, return and reverse a partial push. Neither icon should gain a circle during the slide. Repeat while scrolled to check the existing glass and with effects off to check the solid fallback.

### 2026-12-16 · 8.2 · Main Settings icon comparison

At the user’s request, `SettingsHome.kt` opts out of the tinted icon backgrounds for its four groups. `SettingsRows.kt` and `SettingsCards.kt` keep the 32 dp slot and 20 dp colored symbol. Compared the unboxed marks in Mangi-11’s [Eta 0fbbd4b](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/AgentModelPicker.kt) with its grouped Settings cards. Nested lists retain the tinted tiles.

No verification commands. Phone comparison pending in light and dark modes.

### 2026-12-16 · Alpha onboarding

The user paused Settings before 8.3 to refresh first launch. Welcome, the five numbered steps, the optional server or PC branch and the final summary keep the existing setup state, callbacks and completion rules. No Settings destination or preference was added.

- **Visuals.** `OnboardingHost.kt`, `SetupFrame.kt` and `SetupKit.kt` add a themed background, a compact progress row, glass controls and a floating action area. Only the scrolling body supplies the action backdrop. Use the existing effects and window capability gates, a solid fallback, and inline actions on short screens. Shared Linux and safety components also appear in their standalone flows.
- **First launch.** `SetupArtwork.kt` and `OnboardingSteps.kt` use the launcher prism, agent marks and two miniature chat illustrations. The resolved system mode stays active until a card is tapped. Light and Dark use the existing mode setter. The final summary shows the resolved mode. Advanced theme controls stay in Settings. Gemmy and the standalone Terminal icon remain independent choices.
- **Other pages.** Updated `LanguagePicker.kt`, `LinuxSetup.kt`, `SecurityReviewDialog.kt` and English strings in `en.json`. Reused the existing rows in `AppPermissionsDialog.kt` and `AgentsSetupUi.kt` with optional panel styling. The quiz retains its shuffled questions, pass requirement and explicit skip confirmation.
- **Reference.** Compared Mangi-11’s [Eta 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui), GPLv3, in `app/AgentAppShell.kt`, `components/TopBarBackdrop.kt`, `components/AgentModelPicker.kt`, `components/GlassBackdrop.kt`, `components/chat/AgentChatBody.kt`, `components/chat/AgentChatInputBar.kt` and `screens/settings/AppearanceSettingsScreen.kt`. Adapted Eta’s separate page capture, thin glass material, paired radio cards, 26 dp outer corners, 6 dp inset and 180 ms selection tint. AntiGem draws its own sky, conversation, composer and selection check.
- **Status.** No verification commands, build, tests, emulator or phone run. Awaiting user feedback.

**Phone checklist when authorized**

1. Open first launch in both modes. Try the language sheet and keyboard, large text, RTL and landscape. Check that the final item clears the actions with effects on and off.
2. Return from Android permission prompts, try local, skip and remote setup, and change agent selections. Check Back and resume after closing partway through.
3. Leave System untouched, then separately choose Light and Dark. Check the preview, final summary, restart and Settings. Toggle Gemmy and Terminal independently.
4. Check the quiz, retake, confirmed skip and final launch. Verify remote choices still lead to the appropriate Settings page. Compare standalone Linux and security review screens.

**Next action.** Keep 8.3 paused. The earlier 8.2 checks remain open.

### 2026-12-16 · Alpha onboarding · Language controls

The user reported that the Welcome language control and bottom sheet lacked visible glass. The original button had no page source, and an opaque sheet covered the scene behind the list.

- `SetupFrame.kt` and `OnboardingSteps.kt` place the globe, current language and chevron over the scrolling Welcome body. `OnboardingHost.kt` records the finished page while the language overlay is showing, including the exit animation. The scrim and sheet stay outside that source.
- `LanguageGlass.kt` uses AntiGem’s thin glass material for the button and floating sheet, with a directional highlight, a solid fallback, a draggable header and Close. `LanguagePicker.kt` keeps one search field in the list and shows native names first, with language codes, selected state, translation progress and download actions. The English download hint is in `en.json`.
- Compared Mangi-11’s [Eta 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components), GPLv3, in `AgentModelPicker.kt`, `GlassBackdrop.kt` and `chat/MessageSourcesSheet.kt`. Adapted its distinct page and overlay samples and grouped rows for AntiGem’s in-window picker.
- Source changes only. No verification commands. When authorized, scroll behind the button, compare both modes and effects off, then try search with the keyboard open, download, retry, RTL, Back, Close and drag dismissal. Check that the selected language updates and the Welcome scroll position survives. Awaiting feedback. Settings 8.3 remains paused.

### 2026-12-16 · Alpha onboarding · Glass actions and original logo

At the user’s request, restored the single 104 dp AntiGem launcher icon, its gentle 6 dp float and breathing glow in `SetupArtwork.kt`. Removed the orbit, surrounding agent marks and step-count caption from Welcome in `OnboardingSteps.kt` and `en.json`. The numbered progress indicator remains on the actual steps.

- `SetupFrame.kt` and `SetupKit.kt` give each floating action its own glass backing over the shared scroll capture. Primary actions have a stronger tint. Inline controls draw the tint, rim and highlight without sampling their own layer. The solid fallback keeps the same geometry. Applied the shared styling to language, permission, installer, Terminal shortcut and safety actions. The optional Allow button slot in `AppPermissionsDialog.kt` keeps the standalone permission prompt independent.
- Compared the capsule, press interaction and glass icon controls in Mangi-11’s [Eta 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components), GPLv3, in `AgentModelPicker.kt`, `TopBarButtons.kt` and `chat/AgentChatInputBar.kt`. The tinted actions and launcher animation are AntiGem adaptations.
- Source only. No verification commands. When authorized, compare the logo, Get Started, paired installer actions and disabled quiz controls in both themes, with effects off and on. Check long labels, reduced motion and the inline layout in landscape. Awaiting user feedback. Settings 8.3 remains paused.

### 2026-12-16 · Alpha onboarding · Welcome screen color correction

The user requested an ADB screenshot. The physical CPH2487 showed the previous dark Welcome page with a multicolor background, a blue-to-teal Get Started capsule, a tinted globe and three different feature badges. The user rejected those additions.

- `OnboardingHost.kt` now provides the existing chat scheme. `SetupFrame.kt` captures the opaque chat surface with the scrolling body, uses the chat footer fade and passes the backdrop directly to `livePanel`. Removed the custom color washes and painted highlights. `SetupKit.kt`, `OnboardingSteps.kt` and `LanguageGlass.kt` use neutral card and ink roles and unboxed Welcome icons. The original floating logo remains.
- Compared the pinned [Eta source](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui), GPLv3, in `components/AgentModelPicker.kt` and `components/chat/AgentChatInputBar.kt` with AntiGem’s `ChatFrame.kt` and `ChatBackdrop.kt`. The 40 dp language capsule uses the picker geometry. Floating actions share the composer material.
- The screenshot predates this fix. No build, install or post-change verification. On a future authorized run, compare Welcome, the language sheet and the actions over scrolled content in both modes and with effects disabled. Settings 8.3 remains paused.

### 2026-12-16 · Alpha onboarding · Permission buttons

The requested ADB screenshot on the CPH2487 showed Files with a short Allow label inside a 48 dp high capsule with a 24 dp radius. Notifications and Microphone showed granted checks. The installed screen still showed the previous color treatment.

`OnboardingSteps.kt` and `SetupKit.kt` now give the three inline permission actions a rectangular button with square corners, a 72 × 36 dp minimum visible area and a 48 dp minimum tap height. This adapts the press feedback in Mangi-11’s [Eta AgentModelPicker.kt](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/AgentModelPicker.kt), GPLv3, to the user’s requested shape. The footer, granted state and permission callbacks are unchanged.

The capture preceded this source change. No build or installation. On the next authorized run, compare the pending and granted rows at normal and enlarged text sizes. Settings 8.3 remains paused.

### 2026-12-16 · 8.3 · Appearance

The user requested the [Appearance slice](08-settings/personal.md#83--appearance) after the onboarding work. This is a source handoff. No build, compile, search index generation, tests, lint, installation, emulator, device commands or measurements. Awaiting phone results and user feedback.

**Ownership and routing**

- `ChatSettingsContent.kt` now binds `APPEARANCE` to `appearance/AppearancePage.kt`, `THEMES` to `ThemesPage.kt` and `TEXT_SIZE` to `TextSizePage.kt`. Removed `AppearanceSubScreen` and the launcher body from `SettingsDialog.kt`. Retired `ModernUiCard.kt`. The agent picker, filter icons and marker choices now live in `chat/ChatNavigationPage.kt`. `LauncherSettings.kt` keeps the Android launcher aliases, style previews and preference writes on `HOME_SCREEN`. The broader Chat and Home screen work remains in 8.4.
- The hub uses the chat scheme, chat text styles and `NewChatEmblem` with a local patterned glass sample. Only the background supplies its capture. Effects use the existing global switch and window gate. No chat, parser, account, editor or pet service starts for the sample. Theme examples share the drawing in `home/AppearanceCard.kt`. Settings renders `ThemeGallery.kt` only in Theme & colors. The drawer still shares the gallery and onboarding still uses the same mode owner. Old wallpaper and theme data are untouched.
- App size uses a saved pending value, Reset and Apply. Keep the original activity recreation and one-time return to Appearance. Chat presets and the chat slider change the saved scale immediately. Samples use the existing `AppFontScale.forMessages` calculation to substitute the chosen scale while retaining Android font size. `SettingsForm.kt` labels the sliders for accessibility.
- `appearance/PetDestination.kt` replaces the old Pets binding. `PETS` has the selected pet, Show pet and conditional Show now. `PetCollection.kt` owns `MY_PETS` with lazy rows. `PetDetails.kt` and `SettingsPetSample.kt` share the bounded stage for built-ins and `pack:` IDs under `PET_EDIT`. Keep individual looks, actions, state coverage, source, notes, export and confirmed deletion. The work animation choice is global for picture pets. `PetBehavior.kt` owns `PET_BEHAVIOR`, `PET_OUTSIDE` and `PET_POWER`. Reset keeps the selection, installed packs, names and looks. Overlay access has a separate Allow action and a resume check.
- `AddPetPage.kt` owns `PET_ADD`, its picker, inspection, errors and the AI prompt dialog. `PetPacks.kt` stages a picked ZIP and presents its manifest, warnings and any replacement before installation. It releases temporary files on cancellation. The existing parser, import limits, installer and noninteractive API remain. Only Start chat explicitly requests a new draft. The old `PetsSettingsScreen.kt` is retired.
- `appearance/PetStoreScreen.kt` owns `PET_STORE`. The selected grid supplies the header scroll state via `SettingsScaffold.kt`. The source, pager and detail key belong to the visit. Installed includes local packs absent from catalogs. A replacement across sources and deletion both require confirmation. The store and editor share selection repair after deletion.
- `SettingsSection.kt`, `navigation/SettingsRoute.kt`, `SettingsSearchData.kt`, `SettingsSearchSession.kt` and `SettingsSearchIndex.kt` cover breadcrumbs, installed pack IDs, static tags and recent results under the old Appearance and Pets prefixes. Hidden palette, speech, overlay and launcher rows lead to their prerequisites. Search never enables them. New copy and the pet prompt use `en.json` and `L`. User data, manifest notes, remote diagnostics and identifiers retain their source text.

**Reference and adaptations**

Compared Mangi-11’s [Eta 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui), GPLv3, on 2026-12-16. In `screens/settings/AppearanceSettingsScreen.kt` the two resolved mode examples use a 4 dp gap, 26 dp outer corners, 6 dp inset, 3 dp selection border and 180 ms tint. AntiGem uses those cues with shorter landscape illustrations, an explicit three-mode choice and saved accent. Compared `app/AgentAppShell.kt`, `components/TopBarBackdrop.kt`, `AgentModelPicker.kt`, `GlassBackdrop.kt`, `chat/AgentChatBody.kt` and `chat/AgentChatInputBar.kt` for layer ownership and glass. The hub reuses AntiGem’s header capability gate and thin glass. Preview text and pet controls are AntiGem adaptations. Real project and agent controls and the taller composer are unchanged.

**Phone checklist when authorized**

1. Leave a draft. From the drawer quick panel choose Monet, a palette and an accent. Open Appearance → Theme & colors. Compare System, Light, Dark and pure black. Turn Monet off and search for Accent color. Expect the switch and an explanation. Return to the same search and drawer.
2. Compare both Text size samples. Drag App text, Reset, then Apply a different size. Expect one recreation back to Appearance. Change Chat text and a preset. Only messages should resize immediately. Check enlarged Android text and a long translation.
3. Scroll Appearance and toggle Glass effects. Compare the patterned glyph and header with effects off and on. On unsupported hardware expect a disabled switch with a reason. Toggle Welcome artwork and return to Chat with the selector. Expect the diamond to follow the switch, a single announcement and the original draft unchanged.
4. From Pets open My pets, try a built-in and inspect a test ZIP. Cancel before installation, then import a disposable pack. Rename it, try actions and colors, open Pet store and return. Check the same pet, scroll and source filter. Try offline Installed, export, cancellation of replacement and deletion, and a failed import. Copying an AI prompt must leave the conversation alone.
5. Try Behavior, cancel Restore pet defaults, visit Outside the app and return from Android permission settings. Check status and power presets. Search for a pet, a hidden speech duration, sidebar labels and launcher style. Repeat Back and interruption checks in both windows with TalkBack, RTL and reduced motion. Cover N07, N08, N12 and N18.

**Remaining risks and next action.** Generated strings and index, actual preview sizing, hardware fallback, restored scroll and focus, interrupted import or download, Android handoffs and device performance are unverified. A pending ZIP review belongs to the page and cancels on disposal. Re-select the file if that page is recreated. Await explicit authorization for verification and the user’s phone result before 8.4.

### 2026-12-16 · 8.3 · Custom fonts

Added Appearance → Custom fonts (`CUSTOM_FONTS`) on request. Each of the four searchable selectors has a sample, built-ins, a default and one imported file slot. A saved file can be selected again after trying a built-in. Choosing another file replaces that area’s copy. Deletion requires confirmation.

- `CustomFontsPage.kt`, `AppearancePage.kt`, `SettingsSection.kt`, `ChatSettingsContent.kt` and `en.json` own the visit, picker, controls and labels. The old `TerminalFontRow.kt` was replaced by a link in `TerminalPage.kt`. `SettingsSearchIndex.kt` resolves the former terminal font recent to its new owner.
- `CustomFonts.kt` and `AntiGemApplication.kt` restore independent choices. `FontFiles.kt` extracts the Termux size limit, header checks, decoding and file replacement for reuse. App, chat and editor files have separate private paths. The interactive terminal still uses `ThemeTerminal.kt` and `~/.termux/font.ttf`. A built-in override leaves that file intact. Re-select the file to follow external changes again. Run output with a custom session keeps its previous fixed typeface in `LocalTerminalDialog.kt`.
- `Type.kt` and `EtaAppearance.kt` set Material and Miuix families. Retired the inactive theme-ID font mapping from `ThemeExtras.kt`. `ChatType.kt` and `ReadAloudReader.kt` separate chat prose, composer and reader from app controls. `CodeEditorView.kt`, `IdeScreen.kt`, `ApiRequest.kt` and `NetComposer.kt` apply the editor family to text and line numbers in place. Font size and zoom preferences are unchanged.
- Compared Mangi-11’s [Eta 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui), GPLv3, in `components/EtaFonts.kt`, `markdown/MarkdownStyle.kt` and `app/AgentAppTheme.kt`, plus Miuix 0.9.5-rc06 theme text styles. AntiGem keeps the bundled JetBrains Mono NL for inline code and blocks in chat. The four selectors and imports are AntiGem additions. The terminal and editor warn when sample glyph widths differ.
- No compile, build, generated index, test, lint, install, emulator or phone run. Device fallback, long labels, picker cancellation, import persistence and live layout updates remain unverified.

**Phone checklist when authorized**

1. Choose different app and chat families. Check Settings, history, a draft, a Markdown reply and a code block. The code block should remain monospace. Change text size and restart. Both families should persist.
2. Import a TTF or OTF for one area. Try a different built-in, reselect the file, cancel a replacement and try an invalid file. Expect the working selection to remain. Removing the private copy should leave the original document and other choices intact.
3. From Terminal settings and search, open the same font controls. Try JetBrains Mono with a session open. Compare the terminal and a zoomed editor with unsaved edits, including line numbers and undo. Try a proportional font and check the warning. Return with Back in both windows and check the original caller and search position (N07, N08, N12, N18).

Awaiting user feedback. Phase 8.4 remains paused.

### 2026-12-17 · Alpha onboarding · First launch warning

Alpha releases show a full-screen testing notice before onboarding. The primary action opens the AntiGem 2.0.9 release on GitHub. The testing action opens a Python output question. A correct answer saves a local acceptance flag independently of onboarding progress. Cancelling or opening GitHub leaves the app at the notice. Alternate launchers route to the notice while acceptance is pending.

`AlphaPreviewScreen.kt` uses the existing scrolling setup body, glass footer and a scrollable dialog. The Welcome feature card in `OnboardingSteps.kt` shares the permissions card’s glass modifier and solid fallback. Its original logo, text and actions stay in place. Compared Mangi-11’s [Eta 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components), GPLv3, in `GlassBackdrop.kt`, `AgentModelPicker.kt` and `chat/AgentChatInputBar.kt`. Floating actions sample the page. Inline cards and the dialog draw independently of their own content.

Source changes only. No verification commands or device runs. The following phone checks await authorization.

1. Open a fresh Alpha release. Follow the stable link and return, then try Cancel and a wrong answer. The notice should remain in place.
2. Enter the printed number. Expect Welcome, then close and reopen during setup. The saved step should resume without the question. Check that Dev and stable skip the notice.
3. Compare Welcome with Permissions in light and dark modes, with effects on and off. Try landscape, large text and the numeric keyboard. The question and actions should remain reachable.

### 2026-12-17 · 8.3 · Text size dragging

The user reported coarse increments and a chat slider that took about five seconds to catch up. In `TextSizePage.kt` and `SettingsForm.kt`, both sliders now round to one percentage point. App text retains 75–130%, Reset and Apply. Chat text retains 75–160% and the presets. The slider sits above its sample so wrapping text does not push the track down during a drag. Chat reads a local draft for the thumb, percentage, preset and sample. It writes once on release and immediately for a preset. The page observes the preference without waiting for the chat window to relay the new size.

Compared Mangi-11’s [Eta appearance slider at 0fbbd4b](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/screens/settings/AppearanceSettingsScreen.kt), GPLv3. Adapted its page-local draft and end-of-gesture commit to separate app and message scales. AntiGem retains Android system text scaling and the app recreation on Apply.

**Phone checks pending**

1. Drag each slider slowly through 99%, 100% and 101%. Check both endpoints, tap the track and use TalkBack adjustments. The label and sample should follow immediately.
2. Drag Chat text rapidly in both directions, release, select a preset and return to the conversation. Reopen Settings and check persistence. Repeat with a long chat open and enlarged Android text.
3. Reset App text, then apply a different size. Expect one recreation and a return to Appearance. Confirm Chat text is unchanged.

### 2026-12-17 · 8.4 · Conversations and personal tools

- `SettingsSection.kt`, `ChatSettingsContent.kt`, `SettingsDirectories.kt` and `SettingsSearchIndex.kt` connect chat, navigation pills, language and launcher pages. Ordinary links reuse existing owners. Moved settings retain searchable labels, recent-result fallbacks and existing preference keys.
- `settings/chat/` owns previews, message details, grouping, link destinations, header shortcuts, sidebar markers, the jump editor, queue controls and pill pages. `ChatJumpButton.kt` and its preview keep physical left and right in RTL. `SwitcherOverviewSettings.kt` retains the overview and lock settings. Page order has drag handles and accessibility actions. Preview dragging is local. Position reset uses the existing callback. `StemRenderingScreen.kt` groups built-in and optional libraries with a local example.
- `NotificationsPage.kt`, `ChatAlertsSettings.kt` and `AgentNotifier.kt` reuse the original event and vibration owners. The page refreshes Android channel information on resume and links to Teams and Jarvis tasks. Channel importance indicates eligibility only. The sample dispatches no event.
- `LanguageScreen.kt` separates installed languages and AI replies from community downloads and creation/import. `language/LanguageTextsScreen.kt` keeps filters, list state and save feedback by key. The existing pack dialogs stay together with the picker and import callbacks so returning from Android delivers the result to the same visit.
- `HomeScreenSettings.kt`, `HomeShortcuts.kt`, `LauncherSettings.kt` and `TerminalPage.kt` separate widgets, appearance, shortcuts, app icon menu, scripts, terminal icon and key replacement. The launcher task pages share the existing script picker, permission and shortcut callbacks. Samples use invented chats. The menu uses the same capacity calculation as shortcut publication. New copy lives in `en.json`.

**Reference and adaptations**

Compared Mangi-11’s [Eta UI at 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui), GPLv3, including `screens/settings/SettingsScreen.kt`, `app/AgentAppShell.kt`, `components/TopBarBackdrop.kt`, `AgentModelPicker.kt`, `GlassBackdrop.kt`, `chat/AgentChatBody.kt` and `chat/AgentChatInputBar.kt`. Reused the shared Settings shell and grouped spacing. The small previews use solid surfaces and synthetic data. AntiGem keeps project and agent context, shortcut overflow, the solid sidebar and its taller composer. Pill, launcher and queue controls are AntiGem adaptations.

**Checks and open cases**

Source changes only. No build, generated index, compile, test, lint, install, emulator or physical-device run. Performance, generated strings and search, long translations, device integrations and restoration remain unverified.

1. Search for sidebar labels and header buttons from an old Appearance recent. Change markers, reorder shortcuts and inspect a narrow header. Back should restore the caller and search position.
2. Compare stats with cost enabled and disabled. Change the agent step threshold across three. Check Links, the offline rendering guide and manual vs automatic queue delivery from both Chat and Agents.
3. Move a pill page with touch and TalkBack. Check the last enabled page, Network visibility, overview layouts, lock, preview dragging and right-center reset. Check both physical jump edges in RTL, idle fade and Done.
4. Return from Android notification settings. Check app and channel state, vibration choices and links to Teams and Jarvis without sending an event.
5. Search installed languages, inspect a community pack offline, duplicate a read-only translation, filter texts and edit a disposable copy. Check invalid placeholders, save feedback, Back and return offset.
6. Inspect widget examples, chat shortcuts, menu slots, scripts and both terminal aliases. Cancel key replacement. Repeat navigation in both windows with large text, TalkBack and RTL.

**Next action.** Await phone feedback and explicit verification requests before 8.5. Prior phone and performance checks remain open.

### 2026-12-17 · 8.2 · Title-only Settings home

At the user's request, captured the installed main Settings screen on the physical CPH2487 before editing. The unboxed 20 dp icons still occupied 32 dp slots. The second lines pushed Workspace near the bottom of the first screen.

`SettingsHome.kt`, `SettingsRows.kt` and `SettingsCards.kt` use titles only, 24 dp unboxed symbols, a 12 dp gap, dividers aligned to the 52 dp title inset and 50% chevron tint on home. Nested tiles, search summaries, route titles and availability rules stay unchanged. `en.json` adds Notifications & alerts and Language & AI replies for home. `AppearanceCard.kt` keeps the landscape and spoken mode on a shorter title-only card.

Compared the grouped cards and title-only ArrowPreference in Mangi-11’s [Eta SettingsScreen.kt at 0fbbd4b](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/screens/settings/SettingsScreen.kt), GPLv3. Icon sizing and the theme card are AntiGem adaptations to the phone screenshot.

Only the requested pre-change screenshot was taken. No builds, installs or tests. On the next authorized phone pass, compare the first screen in light and dark, check wrapped titles at large text sizes and confirm TalkBack announces the current mode. Phase 8.5 remains paused.

### 2026-12-17 · 8.2 · Home spacing and icon color

The user chose the phone's native Settings screenshot as the reference for row density, accents and alignment. Compared Mangi-11’s [Eta SettingsScreen.kt](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/screens/settings/SettingsScreen.kt) and [ChatActionIcons.kt](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/ChatActionIcons.kt), GPLv3. Kept Eta’s grouped cards and uniform rounded strokes. The approved phone layout supersedes the previous 12 dp icon gap and Eta’s 12 dp outer inset on this page.

`SettingsHomeIcons.kt` supplies original 24 dp outlines with 1.7 dp strokes and a slim mirrored chevron. `SettingsHome.kt` and `AppearanceCard.kt` use five accent families with light and dark variants, the existing landscape and 16 dp margins. Black surfaces use #1B1B1B cards. `SettingsRows.kt` and `SettingsCards.kt` align separators with the text and keep a 52 dp minimum on home. Nested lists retain their existing defaults.

Source only. No build, install or device verification. Compare the next installed version against the reference on the phone, including dark and light colors, large text, RTL and wrapped titles. Check a nested list for its original spacing. 8.5 remains paused.

### 2026-12-17 · 8.2 · Theme shortcut and Personalize

`ThemeCard.kt` now opens the existing Theme & colors page directly. `SettingsHome.kt` groups Appearance, Chat & navigation, Notifications & alerts, Languages and Home screen in that order. Home screen is the fifth row because widgets and shortcuts personalize the launcher. `SettingsHomeIcons.kt` distinguishes the palette from the new Appearance sliders. The shorter Languages label in `en.json` leaves the reply language controls and search context intact.

Compared Mangi-11’s [Eta settings screens](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/screens/settings), GPLv3, for grouped navigation and theme choices. The featured shortcut and five-row group are AntiGem adaptations.

Source changes only. No verification commands. On the next authorized phone pass, check that Back from the shortcut returns to Settings home and Back from Appearance → Theme & colors returns to Appearance.

### 2026-12-17 · 8.alpha · One choice at a time

- **User feedback.** Keep the clarity of Theme and the title-only home list. Nested icon tiles, inconsistent surfaces, bare controls, the simulated conversation on Appearance, crowded font selectors and dropdown motion when glass is off need another pass. Retire the welcome artwork.
- **Design completed.** Reviewed the routes, shared components, child pages and preview behavior for Appearance, Pets, Chat & navigation, Navigation pills and shared shortcuts. Added the [screen plan and delivery order](08-settings/alpha.md), [design rules](08-settings/design.md) and [six interactive studies](08-settings/alpha-preview.html). Linked the rules from `AGENTS.md` and aligned the guide. The studies use local sample data and approximate typography and effects. They cover selected interactions only.
- **Source and adaptations.** Compared Mangi-11’s [Eta 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui), GPLv3. Sources include `screens/settings/SettingsScreen.kt`, `AppearanceSettingsScreen.kt`, `app/AgentAppShell.kt`, `components/TopBarBackdrop.kt`, `AgentModelPicker.kt`, `GlassBackdrop.kt`, `chat/AgentChatBody.kt` and `chat/AgentChatInputBar.kt`. Keep Eta’s grouped preferences, labeled visual choices and local slider draft. Use AntiGem home’s 16 dp margins, unboxed icons, title-only links and black-surface card rule throughout. Independent menu motion, blur strength, per-target typography and focused previews are proposed adaptations. Retain AntiGem’s project and agent controls and taller editor.
- **Checks and phone test.** N/A for the documentation pass. No Android code changes, verification commands, browser runs, builds, installs or device tests. The prototype is untested. Existing phone cases remain open. Once implemented, use the [8.alpha review](08-settings/alpha.md#future-phone-review) in place of older checks that expect artwork, the Appearance conversation sample or tinted nested icons.
- **Next action.** Await the user’s direction on implementation. Begin with shared cards and destination rows, then migrate the two branches in order. No 8.5 work started.

### 2026-12-17 · 8.alpha · α1

Promoted the home grid, separator, palette and charcoal resolver to shared Settings cards, rows and list insets. Lazy groups own their last gap. Inline groups rely on the form. Removed tiles and summary arguments from destination rows. Search and the linked controls retain details. Compare home, nested lists and pinned actions in both windows. Source only.

### 2026-12-17 · 8.alpha · α2

AppearancePage now lists five destinations. Glass has its own route and search owner. ThemesPage groups the landscape choices with mode and distinguishes System from a manual override. Retired NewChatEmblem, its spacer and ModernUi accessors in shared chat. Existing disk values are ignored. Check both Theme callers, old recents and empty chat with the keyboard open. No device results.

### 2026-12-17 · 8.alpha · α3

SettingsForm supplies the tick-free track and exact text steps. TextSizePage reserves its maximum specimen and retains the app draft separately from chat release writes. CustomFontsPage keeps one picker and one target. SettingsNavigation exposes the visit caller for Chat and Terminal shortcuts. Exercise search, recreation, 99–101%, preset writes, import cancellation and external terminal font changes. Source only.

### 2026-12-17 · 8.alpha · α4

ModernUi persists menu motion and Light, Standard and Strong independently. Applied 0.45×, 1× and 1.6× to Miuix 0.9.5-rc06 GlassMaterial.blurRadius and progressive bands. GlassTopAppBar fixes its band at 32 dp, so SettingsHeader uses ChatHeaderBand for the two other levels and keeps title blur at zero. ChatMenuHost uses one measured transform with independent backing, including solid mode. Composer, pills, sheets and onboarding share the resolver. Exercise reversal, focus, IME, zero animation scale and unsupported devices. No runs.

### 2026-12-17 · 8.alpha · α5

ChatNavigationPage groups reply detail controls, models folding at 0–6 and shows inert link choices. MessageQueueSettings previews the local delay and keeps manual persistence and pause. StemRenderingScreen splits bundle and instructions into routed tasks, renders lightweight format samples and opens guide chapters on demand. The RenderBundle job remains application-owned. Review thresholds 3/4, manual delivery, hidden dependencies, download cancellation and selectable instruction text. Source only.

### 2026-12-17 · 8.alpha · α6

Shared ChatHeader sizing, eligibility and drawer marker rendering with the layout samples. Agent picker is a separate route. Jump uses physical alignment, one local fade and immediate changes. OrderGroups measures rows by ID for touch, keyboard and accessible moves. PillPages and SwitcherOverviewSettings separate icon panel, overview and lock dependencies. Only Reset writes coordinates. Review narrow windows, floating restrictions, RTL, disabled Network, the last page, keyboard moves and lock recovery. Source only.

### 2026-12-17 · 8.alpha · α7

PetDestination, PetCollection, PetDetails, PetBehavior, AddPetPage and PetStoreScreen share grouped controls and bounded samples. ZIP review decodes the staged idle cell with the baker limits. PackLook persists optional state sources in PetKinds, resolved by SpritePetArt before fallback. Sources moved into a sheet. ChatAlertsSettings separates eligibility from Android navigation. CustomSlashCommandsScreen uses a local substitution example and confirms default replacement. Review offline collection, invalid ZIPs, missing packs, permission returns, global reset, store interruption, notification channels and command drafts. Source only.

### 2026-12-17 · 8.alpha · α8

**Source review and handoff** · [8.alpha](08-settings/alpha.md) · [return cases](08-settings/navigation.md#return-cases) · [acceptance](08-settings/acceptance.md)

Both WindowSettings hosts pass their window mode into the same visit tree. SettingsNavigation supplies the actual caller for text and terminal font targets. SettingsSearchIndex translates the old glass, picker, artwork and rendering IDs. Search keeps its own hints and the original jump preview ID. Static pet settings use the current pet. Pack-only hits with a built-in active open My pets with a choice prompt. Pet records retain their individual IDs. The jump example stays above the controls in taller windows and joins the scroll in short or enlarged layouts. Disabled guide chapters display selectable source. Pack loading and missing-pack recovery are distinct.

**Reference and adaptations** · Compared Mangi-11’s [Eta 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui), GPLv3, on 2026-12-17. Used screens/settings/SettingsScreen.kt and AppearanceSettingsScreen.kt for grouped choices, mode landscapes and local drafts, plus app/AgentAppShell.kt, components/TopBarBackdrop.kt, AgentModelPicker.kt, GlassBackdrop.kt, chat/AgentChatBody.kt and chat/AgentChatInputBar.kt for layer ownership, handoff and material. The AntiGem grid, target selectors, menu transform, strength factors, synthetic layout examples, pet mappings and measured reorder handles adapt those patterns. Preserved project and agent controls, the taller editor, solid drawer and native-surface fallback. Consulted compose-miuix-ui 0.9.5-rc06 GlassMaterial.kt, GlassMaterials.kt, GlassIconButton.kt and GlassTopAppBar.kt under the existing Apache 2.0 notice.

**Evidence** · Source edits and reading only. No compile, build, generated localization or search run, test, lint, installation, emulator, device or verification command. No phone sign-off. The 8.0B ledger and previous open cases still apply. Runtime rendering, component API compatibility, index generation, motion and capture performance, and restoration across process death are unverified. A pending ZIP review is visit-owned and cancels if disposed before confirmation.

**Manual review pending**

1. Compare both Theme entry points, five Appearance links, Chat and pill directories in Light, Dark, pure black and Monet. Try RTL, large type, TalkBack and a narrow floating window.
2. Follow Chat and Terminal shortcuts and old search recents. Drag 99–101%, try a preset, switch targets, rotate, cancel a font replacement and Apply app size. Confirm the expected draft, target and caller (N06–N08, N18).
3. Compare four glass and menu motion combinations, all three strengths, Android motion disabled and unsupported hardware. Check anchoring, IME, reversal, focus and empty chat with both old artwork values.
4. Compare the reply metrics, fold thresholds, queue delay and manual mode. Try a disabled library, guide, offline bundle cancellation and instruction selection. Check header overflow, drawer markers, physical jump edges, Network, lock and keyboard reordering.
5. Try a missing pack, canceled ZIP, state mapping, store offline and permission return. Inspect notification eligibility, preview a command and cancel edits. Confirm no synthetic action reaches a chat or system service. Repeat with covered pages and both windows (N04, N07, N08, N12, N18).

**Next action** · Await the user’s manual results. Phase 8.5 remains paused.

### 2026-12-17 · 8.alpha · Slider and slash menu compile errors

The user reported a failed debug Kotlin compile. Material 3 1.5.0 exposes custom thumb and track slots on the state overload. `SettingsForm.kt` now follows the controlled slider implementation in Material's `Slider.kt`, remembering state by steps and range and synchronizing the caller's value. `SlashCommandOverlay.kt` adjusts the popup material only when present, preserving the library's null fallback.

Source changes only. No rebuild or verification commands. On the next manual pass, check drag, presets, Reset and the slash menu with glass enabled and disabled. Keep 8.5 paused.

### 2026-12-17 · 8.alpha · Pet serialization and checked choices

The next user-reported debug compile failed in `PetKinds.kt` and `SettingsChoices.kt`. Restored the built-in pet look fields and kept state animation mappings exclusive to imported packs. Checked rows now pass the selection callback by name so Compose receives it as `onClick`.

Source changes only. No rebuild or verification commands. Manual review remains pending for built-in and imported pet persistence and checked row selection. Phase 8.5 remains paused.

### 2026-12-17 · 8.5 · Installation and device tools

**Status** · Source pass, awaiting phone test. The user requested 8.5 after the 8.alpha fixes. This does not close earlier acceptance cases.

- **8.5a** · `SetupFiles`, `SetupParts` and `SetupOutput` replace the duplicate source editors, component controls and per-task output boxes in REA and Android development. The manager owns the operation, selected environment, wake lock, terminal and bounded history. `UbuntuSetup` reserves the shared environment before dispatch. Both managers distinguish setup file origin, run identity, stopping and health results. The reader supports text selection, pause, latest, collapse and expansion. Error summary copy uses fixed labels only. X11, GitHub, EGM, ADB and certificate logs use the reader. Byte-only installers retain their real progress displays.
- **8.5b** · `ReaScreen`, `ReaTerminalDialog`, `ReaSetupTerminal` and `ReaManager` show the environment, dependencies, checks and optional integrations. Kept the existing auto-open full-screen PTY with an explicit runtime label and a compact summary. Only a matching session can reopen. `SetupAgents`, `ReaServerDialog`, the five MCP hosts and `SettingsNavigation` retain a preset draft through prerequisite visits. `ReaGroupsScreen` uses a saved `SettingsRoute.ReaGroup` ID in `WindowState` instead of a local Back handler. Group membership, filters, unknown tools and confirmations retain the existing store.
- **8.5c–d** · `SettingsDirectories`, `SettingsSection`, `ChatSettingsContent`, `AdbConnectScreen`, `AdbConnectManager`, `RootShell`, `AndroidAutomationScreen`, `AndroidAutomation` and `VScreenSettingsCard` retain the old route IDs. Device access uses radio rows, an explicit ADB check, separate ports, transient masked codes, a connected view and independent reconnect preferences. Android automation distinguishes grant, running service, screenshot capability and optional shell access. The shell action uses the chosen method. Existing system handoffs and user-configured reconnect behavior remain.
- **8.5e** · `AndroidDevScreen` and `AndroidDevManager` retain framework defaults, optional parts, reinstall, manual commands, sample builds, APK installation and scoped removal. Review lists the manager plan and size estimates. A passive chroot visit reads cached status. The explicit Ubuntu check can request root and copy files. Check for update is user-initiated.
- **8.5f** · `NetcapSettingsScreen`, `NetcapCertSection` and `NetcapCertTask` separate engine startup, capture scope, privacy, trust and advanced controls. The picker enumerates packages only while open and applies a draft. Removed the engine start effect on entry. Existing VPN, certificate, root, overlay and removal paths retain their handlers. Static strings and search tags use `en.json` and the existing index generator.
- **Source and adaptations** · Compared Mangi-11’s [Eta 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui) (GPLv3), especially `screens/settings/SettingsScreen.kt`, `AppearanceSettingsScreen.kt` and `components/TopBarBackdrop.kt`. Retained the shared AntiGem header and home card metrics. The current design rules override the older purpose lines and status labels on directory links. Tool state lives inside each destination. The setup steps, permission states and real PTY adapt the grouped controls to AntiGem. Large feature files still host their existing manager-specific actions and dialogs.
- **Evidence and limits** · Source reading and edits only. No build, Kotlin compile, generated search or localization run, tests, lint, install, device, emulator or verification command. No runtime or performance claims. The reader batches text formatting, while managers still publish line snapshots. History is process-local. The full-screen REA terminal remains the interactive view. A dedicated wide split layout and migration of other installer families (Ubuntu setup, local tools, agent CLIs, plugins and imports) remain open. Agent connection state is available in each agent’s own editor. Device, search and recreation behavior remain unverified.

**Phone checklist** · [Return cases N06–N08, N12 and N18](08-settings/navigation.md#return-cases)

1. In Device tools, open REA and Android development. Check the missing Terminal link and Back, or review the source, selected environment, parts and sizes. Cancel review. Nothing should install or build.
2. During an intended setup, hide output, leave, return and reopen. Expect the same job. Scroll up in a log, expand and jump to latest. Check Stop on a disposable setup, then review the refreshed remaining plan. Try a missing source and recovery.
3. Open an enabled agent from REA, change a draft and visit tool groups. Back from a group should restore the list, then the draft. Cancel without changing the server.
4. Search for ADB Connect. Switch methods and return from Android settings. Check a missed pairing, manual retry, remembered versus connected, and disconnect. In automation compare permission with actual service state. Optional access must not block readiness.
5. Open Network interceptor disabled. Expect no download or capture. With the engine available, review the app picker, cancel a change, and check privacy and certificate controls. Return to the calling pane. Repeat key paths in a narrow floating window, at large text size and with the keyboard visible.

**Next action** · The user authorized 8.6 before phone testing. Keep this checklist and all outstanding 8.5 work open.

### 2026-12-17 · 8.6 · Connections

**Status** · Source changes only. The user authorized this slice before the 8.5 phone pass. No earlier acceptance item is closed. Phase 8.7 has not started.

- **Entry and history** · `SettingsDirectories` places the active runtime and cached Bridge and Hub state above the Connections links. Device access opens the existing method picker. Terminal connection opens Terminal at its existing first group. Data & recovery links to Ubuntu backup and app reset. `SettingsSection`, `SettingsRoute`, `SettingsAvailability`, `WindowState`, `SettingsNavigation`, `SettingsScreen`, `WindowSettings` and `ChatSettingsContent` route both windows. The old SERVERS, UBUNTU_CHROOT, CONNECT_PC, GITHUB and contextual TERMUX_ONLY entries remain. Editor IDs and Ubuntu paths travel with visits. `SettingsSearchIndex` maps old row IDs to their new owners. Page links stay title-only.
- **Server editor** · Retired `LegacyServersPage` and `ServersSettingsScreen.kt`. The terminal adapter remains for 8.7. `connections/ServerPage`, `ServerDraft`, `ServerDefaults`, `ServerProfiles`, `ServerAccess`, `ServerProbes`, `ServerSecurity`, `ServerPaths`, `ServerControl` and `ServerApply` separate the visit, fields, profile dialogs, probes, operations and apply flow. Back within an editor keeps its draft. Manage, Close, leaving the editor, selecting a result and new requests pass through the discard guard. Credentials stay in memory. Profile overwrite asks for confirmation and secret inclusion defaults off. A profile without credentials clears credential fields in the draft. The shared save lock detects another editor’s commit. Save validates the selected plan, focuses invalid fields, reviews a move, checks each cleartext host and offers the existing reopen action. `ChatViewModel.persistServerUrls` lets Save await URL persistence. SSH probes pass credentials through `RemoteServerManager` and `SshSessionFactory` without temporarily replacing the running connection’s key. Host pinning, guarded forgetting, secret clipboard, key rotation, immediate forwards and server-controlled bridge installation remain under the existing owners.
- **Phone** · `LocalToolsInstallDialog` shares the source, progress, details, output, retry, cleanup and background flow with existing callers. `LocalEnvironmentManager` retains the last attempted source in process for retry. Installing the built-in environment still switches the phone and can stop Ubuntu sessions. The dialog warns before that operation. `FactoryResetDialogs` moved from `SettingsDialog.kt` to `connections/FactoryReset.kt`. Kept the typed phrase, countdown and Android wipe. The reset page requires installed local tools and no remote or PC takeover.
- **Ubuntu** · `ChrootSettingsScreens`, `UbuntuEditors`, `ChrootUi`, `ChrootFoldersEditor`, `ChrootBuildScreen` and `ChrootSetupScreen` handle selection, the alternate APK, guided setup, adoption, restore and six management pages. Status and root checks are explicit. Settings uses the installer’s non-activating path. Selection is staged until Save. Onboarding retains its activation handoff. Shared folders, package choices and the selected instance survive pickers. A failed mount inventory blocks deletion. Root shell is restricted to the active Ubuntu runtime with direct terminal SSH off. X11 and Terminal use existing callers. The setup and management files still coordinate multiple related installer and root operations. They retain the existing manager jobs, shared output reader and Android result launchers.
- **PC and GitHub** · `ConnectPcScreen`, the quick sheet, Add PC dialog, unreachable prompt and PC notice retain switching and restart rules. Instructions and discovery live in Add. The pairing job survives rotation in memory. `PcConnect.PairingException` identifies the exact saved record when SSH needs repair. `GitHubScreen` shares runtime identity, CLI setup and sign-in with separate Account, Git identity and Repositories destinations. The manager’s existing Git initialization remains in effect. The repository list loads on demand, filters and pages locally. `GitCloneDialog` shares the editor body and keeps a Settings clone in memory through rotation. A reported project path is required for the existing Clone and open replacement handoff.
- **Reference and adaptations** · Compared Mangi-11’s [Eta 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/screens/settings) (GPLv3), especially `SettingsScreen.kt` and `AppearanceSettingsScreen.kt`. Kept the grouped tasks and 12 dp group gap. Used AntiGem’s 8.alpha header, 16 dp gutters, shared card color and corners, unboxed outlines and mirrored title-only links. Real status, warnings, radio selections and logs sit with their controls. English source strings and protected confirmations use `en.json` and `ProtectedTexts`. Raw tool output, protocol literals, paths and user names remain verbatim.

**Evidence and remaining issues** · Read source and edited files only. No builds, compile checks, tests, lint, Gradle, generated index or localization checks, installs, emulator, device runs or other verification commands. Compilation, index generation, translated layouts, actual Back behavior and manager handoffs are unconfirmed. In-memory drafts, live jobs and pending dialog confirmations do not guarantee recovery after process death. The Ubuntu prebuilt option remains gated on a published trusted checksum. The local installer retains the manager’s existing cancellation limits. Actual downloads and extraction can continue in the background. Terminal’s standalone connection redesign belongs to 8.7. Earlier 8.5 manager, wide-layout and phone checks, N01–N18 gaps and Phase 7 retests remain pending.

**Phone checklist** · Repeat applicable paths in main and floating windows. Compare the arrow and system Back. Include [N05–N08, N12 and N18](08-settings/navigation.md#return-cases).

1. Open Connections from history. Expect the saved location and last known status without discovery or root prompts. Follow Device access and Terminal connection and return to the same caller. Compare a direct Servers entry and a PC-controlled entry.
2. Choose a different location. Open Addresses, SSH, Security and Paths, return between forms, rotate and cancel the key picker. Expect one draft and a separate In use mark. Fail each test independently. Try invalid ports, a conflicting tunnel, a missing key and a short token. Expect the relevant editor and field. Cancel review and each HTTP warning.
3. Save a disposable profile with secrets off. Load, update, cancel overwrite and delete. Confirm that loading does not commit anything. Try Keep editing and Discard through Back, Close, Manage, a search result and a new request. Check independent drafts in both windows and a stale save after the other window commits.
4. On an approved test server, inspect the saved target, log, refresh and interrupted SSH states. Try a conflicting forward and a valid temporary mapping, copy, disable and remove it. Inspect host-key and phone-key warnings without rotating a real key. Verify no secret appears in a toast, breadcrumb or recent search.
5. Review all phone installer sources. Cancel a ZIP picker, recover from an invalid ZIP, change source and reattach to a background job. On a normal build check the rooted-build instructions, download failure and Android permission return. Inspect both app-reset entry paths and cancel before typing the phrase.
6. On a disposable rooted setup, explicitly check access, deny and retry. Inspect adoption and restore separately from a fresh install. Try invalid names, URL, checksum and folder conflicts. Review user, sudo, DNS, namespace, shared folders and packages. Check Cancel where offered, retry, background progress and success without an implicit Settings runtime change.
7. Select two different Ubuntu installations. Check each path through Session, Storage, Network, Packages, Backup and Maintenance. Return from the terminal, X11 and file pickers to the same instance. Check read-only dependencies, root unavailability, package validation, output and backup formats. Review unmount, process, Forget and Delete scope. Cancel destructive confirmations. Try Termux-only guards on local Ubuntu.
8. From Settings and the drawer, test discovery retry, manual address, invalid and expired codes, rotation, paired-but-SSH-failed recovery, Connect now, Later, rename, removal and switch-back confirmation. Compare offline Retry and Keep waiting. Check shell availability and the unchanged original server profile.
9. Compare phone and remote GitHub locations. Test missing CLI, install output, browser approval, cancellation, token masking, account refresh, identity validation, private email, sign-out cancellation and a repository search with no results. Check paging and reload failure. Clone a disposable repository, cancel or retry a failure and confirm success opens the project once.
10. Search old and new labels, return to results at the previous position and check the last row with the keyboard open. Include TalkBack, large type, RTL, narrow floating, wide, light, dark, black and Monet.

**User result** · Awaiting phone results. **Next action** · Address reported 8.6 issues and retain outstanding earlier checks. Stop before 8.7.

### 2026-12-17 · 8.6 · Ubuntu compile failure

The user reported that `:app:compileDebugKotlin` failed in `ChrootSettingsScreens.kt` and `ChrootUi.kt`. Wrapped the nullable installation path in saveable mutable state so the no-installation case remains valid. Named the switch row’s `onValueChange` argument so Compose receives the callback in the correct parameter. No compile or verification command was run after the edits. Compilation and the existing phone checklist remain pending.

### 2026-12-17 · 8.7 · Terminal

**Status** · Source changes only. The user authorized this phase before 8.6 phone testing. The earlier phase entries describe their own handoffs. No earlier check is closed by this change. Phase 8.8 has not started.

- **Routes and callers** · Retired `LegacyRuntimeSettings.kt`, its VM forwarding methods, the full-screen `ExtraKeysEditorDialog`, the old `runtime/TermuxSupportMenu`, the Termux handler and command dialog in `SettingsDialog.kt` and the old `X11DesktopScreen`. The existing `TERMINAL` gear and direct entry now open `terminal/TerminalPage`. `SettingsSection`, `ChatSettingsContent`, `SettingsDirectories` and Settings search route Connection, Text & cursor, Sessions & history, Keyboard & shortcuts, Extra keys and shortcuts, Gestures and Linux integrations. Connections opens the connection page directly. The Linux and gesture links use the existing Where agents run, Device access and Home screen destinations. Old row recents resolve through `SettingsSearchIndex`. The Termux-only guard and legacy section IDs remain.
- **History and drafts** · Both hosts use `WindowSettings`, the shared window navigation and local Settings visits. A Terminal gear records its tab ID. Only returning to a live caller selects that tab. Launching Terminal above Settings leaves the Settings caller in history. The retained terminal defers initial shell creation while hidden and gates its drawer, dialogs, menu and pending focus. `RuntimeEditors` owns terminal drafts by window, Settings session and visit. Credentials, pasted properties and macros stay out of saved navigation state. `SettingsNavigation` and `SettingsLeaveDialog` share the server and terminal leave check across Back, Close, links, results and incoming requests. Ordinary immediate preference changes have no second Apply.
- **Connection** · `TerminalPage` distinguishes a server, a PC with or without shell access, local direct SSH, AntiGem and Ubuntu. It shows the saved new-tab target separately from the draft. `SshFields` loads one login snapshot, masks the password, validates host, port and user, shares host verification with `connections/ServerAccess` and saves through the existing credential store under the Connections write lock. A changed login needs a reload. Direct SSH enablement retains the terminal-tool side effect. `SshSessionManager.testConnection` uses an isolated connection with the same session factory, pin checks and probe commands. It releases that connection without replacing the pooled command session.
- **Display** · `TerminalDisplay` draws a synthetic prompt with the resolved `CustomFonts.terminalFace`, terminal pixel clamp, foreground, background, cursor palette and caret proportions. `CustomFontsPage` shares this sample and retains the Android picker, file validation, replacement and removal confirmations. `SettingsSlider` supports exact whole steps. Independent display writes in `AuthPreferences` retain the existing keys, theme and sync mirrors. The history choice preserves the manager’s 100,000-line ceiling. The pill example has a synthetic title. Gestures share the drawer’s left-edge band calculation and have a local swipe and button alternative. No sample opens a PTY, reads session output, sends keys, reads the clipboard or launches setup.
- **Keyboard** · `ExtraKeysEditor` reuses the real extra-key renderer for a bounded label-only simulation. The editor selects keys and rows, offers drag and button moves, moves keys across rows, confirms deletion and keeps one key. `KeyDraft` and `KeyDialogs` retain category, macro, custom text, label and swipe-up edits. Key edits apply on confirmation. Shortcut fields stage together so swaps can be saved once, with conflicts naming both actions. Import uses `TerminalExtraKeys`, reports parsing and assignment errors, and commits rows and shortcuts together only against the source layout. Copy keeps the Termux properties format. Reset requires confirmation.
- **Integrations** · `TermuxApiPage` separates provider selection from the command package and companion records. `TermuxApiInstall` owns one live package command, stop request and bounded output across windows and rotation. It restores the dispatcher on completion, failure or cancellation. The page refreshes on companion changes and uses shared setup output. `X11DesktopPage` and `X11Setup` observe `X11DesktopManager` for readiness, build compatibility, the matching companion, desktop and browser packages, Start, Open, Stop, repair, progress, logs and unexpected exits. Ubuntu skips the companion and shares the manager’s package list for manual setup. The persistent Android process-limit change identifies the connected device and requires confirmation. System installer and uninstaller handoffs remain with the manager.
- **Reference and adaptations** · Compared Mangi-11’s [Eta 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui) (GPLv3), including `app/AgentAppShell.kt`, `screens/settings/SettingsScreen.kt` and `AppearanceSettingsScreen.kt`. Kept one page header, group spacing and previews beside choices. AntiGem uses 8.alpha home gutters, card fill, plain outline links and mirrored chevrons, including the Connections column and card components. Terminal colors stay within the sample. Static copy, spoken labels and error messages use `en.json` and `L`. Security-sensitive confirmations are in `ProtectedTexts`. Protocol tokens, commands, package identifiers, user content and tool output stay verbatim.

**Evidence and remaining issues** · Source reading and edits only. No builds, compile checks, tests, lint, generated index or localization checks, Gradle tasks, installs, emulator, device runs or other verification commands. Compilation, generated resources, layouts and actual returns are unconfirmed. Drafts and live jobs are memory-only across configuration changes, with no promise of recovery after process death. The terminal manager still shares live sessions across windows. A closed caller tab is never recreated for a history return. Package cancellation can wait for the existing command runner to return from a blocking read. The separate Termux:X11 APK’s saved-state crash remains tracked in [notes.md](../../notes.md). Keep the 8.6 Ubuntu compilation follow-up and phone list, earlier 8.5 and 8.alpha checks, outstanding N01–N18 cases, Phase 7 retests and prior performance checks open.

**Phone checklist** · Run the applicable cases in main and floating windows. Compare system Back, the header arrow, predictive cancellation and Close. Include [N05–N08, N12 and N18](08-settings/navigation.md#return-cases).

1. From history open Terminal and every child without opening a shell. Compare live session count, clipboard and network activity before and after previews. Open terminal explicitly and return to the same scroll position. From a terminal gear repeat with another tab selected in the new Terminal visit. Close Settings and expect the original live tab. Repeat after closing that caller tab and after rotating.
2. Compare phone, Ubuntu, remote server and paired PC with and without shell access. Check the new-tab target and hidden overrides. Follow Connections → Terminal connection → Where agents run and reverse the actual visits. Repeat from a selected Ubuntu installation and preserve its path. Keep the 8.6 failed-test, profile and canceled-discard cases in scope.
3. On a disposable endpoint try blank fields, invalid ports, failed and successful SSH tests, pin mismatch and retry. Confirm testing does not switch a running connection. Cancel, Save and reopen. Rotate mid-edit. Exercise Keep editing and Discard through Back, Close, links, search and an incoming request. Change the login in the other window and check stale-save recovery. Inspect history and messages for credentials.
4. Adjust size by drag, buttons and Reset. Compare block, bar and underline, both palette modes and a custom colors file. Try the default, JetBrains and imported faces. Cancel the picker, submit an invalid file, replace and remove a disposable file. Compare the sample to the terminal. Check all buffer choices, the memory warning and the pill on and off.
5. Try all three edge zones, hint on and off, swipe and button simulation, actual system Back and the launcher link. Try ordinary input, character mode, clipboard keyboards and the live toolbar text page. Tap and swipe preview keys including Paste, Drawer and a macro. Expect only the label to change.
6. Add, edit, move within and across rows, drag, use buttons, cancel deletion and attempt to remove the last key. Exercise each key category, custom text, label, macro, swipe-up and rotation with the IME open. Swap Ctrl assignments, clear one and attempt a conflict. Import malformed, continued and partial properties. Check export, confirmed reset, stale edits from another window and that only saved values reach a real session.
7. Check missing environment, absent package, missing companion, both handlers and return from Get app. Install on a disposable setup, inspect output, expand, stop, retry, rotate and reopen in the other window. Confirm one job and the selected handler after package and companion changes. On local Ubuntu follow old Termux-only links to the notice and back.
8. Check X11 without a runtime, wrong app build, Android installer denial and return, update, companion mismatch and repair. Compare XFCE and LXQt, optional browsers, failed downloads, manual commands, copying, progress and logs. On Ubuntu expect no companion install or Termux package commands. Try Start, Open, cancel Stop, intentional Stop and unexpected closure. Check the Device access round trip and cancel the device-wide change.
9. Search old recents, hidden prerequisites, key actions, direct SSH, font and desktop rows. Verify the highlight, original query, cursor, list offset, scroll restoration and final row with the keyboard open. Check TalkBack, hardware keys, RTL, large text, narrow floating, wide layout, light, dark, pure black and Monet.

**User result** · Awaiting phone results. **Next action** · Resolve reported 8.7 issues and retain outstanding earlier checks. Stop before 8.8.

### 2026-12-17 · 8.7 · Terminal compile failure

The user reported a Kotlin compilation failure during `installDebug`. Added the missing `SearchableSetting` import in `ServerAccess.kt` so the host verification block has a composable context. In `ExtraKeysEditor.kt`, read `LocalLayoutDirection` in composition and restart the drag handler when direction changes. Compilation and the 8.7 phone checklist remain pending. No verification commands were run.

### 2026-12-17 · Phases 3 and 6 · New chat icon

The user superseded the earlier sidebar plus and header symbol. Compared [Mangi-11/Eta 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95) (GPLv3), `ConversationPaneChrome.kt` and `AgentAppShell.kt`. Kept Eta’s 28 dp action size and shared icon placement. AntiGem now uses an original speech bubble and pencil vector in `ChatCircleButton.kt`, shared by history, the pinned header action, More and the Settings picker and preview. The solid sidebar circle, optional header glass, shortcut order, descriptions and callbacks stay unchanged.

Phone check pending. Compare the icon in light and dark themes, pin and unpin New chat, check the narrow header overflow and confirm one new chat per tap. No build or verification commands run.

### 2026-12-17 · Phases 3 and 6 · Restore the pre-Eta New chat symbol

The user requested the original icon. Both pre-Eta revisions `a8045999` and `b57fddc7` used `Icons.Outlined.AddComment` in the drawer, chat header and shortcut picker. Removed the custom pencil vector and restored that symbol through the shared `NewChatIcon` reference, including More and the header preview. Button styling and behavior stay unchanged. The preceding phone checklist remains pending. No builds or tests run.

### 2026-12-17 · Phases 3 and 6 · Compact chat actions

Compared the pinned [Eta header and pane](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui) (GPLv3). Per user preference, `ChatCircleButton.kt` now gives chat header controls and the sidebar New chat button a 40 dp circle, 24 dp icon and 48 dp slot for Compose touch expansion. The More anchor follows the visual circle. `ChatHeader.kt` uses the slot width for shortcut capacity and centered title clearance. `ChatNavigationPage.kt` scales its preview from the same dimensions. Shared Teams drawer and New chat buttons inherit the change. Settings and reader circle defaults stay unchanged.

Phone check pending. Check edge taps, adjacent shortcuts, glass and solid rendering, More animation, centered titles, narrow overflow, TalkBack and the Settings preview. No verification commands run.

### 2026-12-17 · Phase 3 and 8.alpha · Jump placement in chat

The user reported that the live down-arrow stayed centered. The standalone arrow already read the saved position. The prompt navigator had a separate centered anchor and opening it forced a 60 dp bottom offset. `ChatScreen.kt` now supplies the prompt controls to the measured stack in `ChatJumpButton.kt`. Each control uses its own measured width, the full chat lane and the selected physical edge. The stack applies the saved bottom gap once above the composer and reports its top to the floating switcher. `JumpButtonPage.kt` shares the same placement modifier. Compared [Mangi-11/Eta 0fbbd4b, AgentChatBody.kt](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentChatBody.kt) (GPLv3). Retained the 40 dp circle and 18 dp arrow, with AntiGem’s saved placement and instant jump.

No verification commands run. Phone check pending. In both windows compare Left, Center and Right against the preview with and without prompt arrows. Check side and bottom offsets, RTL, keyboard, large text, idle fade, return to latest and switcher clearance. The standalone symptom has not been reproduced on a phone.

### 2026-12-17 · 8.8 · Agents and shared context

**Reference and adaptation** · Compared [Mangi-11/Eta 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95) (GPLv3), specifically `ui/screens/settings/SettingsScreen.kt` and `ui/app/AgentAppShell.kt`. Kept the single Settings header, grouped cards and 12 dp group spacing. AntiGem uses the [home rules](08-settings/design.md) for 16 dp gutters, card fill, title-only links, 24 dp identity marks and 52 dp rows. Agent status and location appear on arrival. The chooser keeps its onboarding presentation outside Settings.

**Ownership and routes**

- `ChatScreen`, `WindowNavigation` and `WindowSettings` supply the existing status entries to both windows. `ChatSettingsContent` delegates the agent routes to `settings/agents/AgentDestination.kt`. `AgentDirectory.kt` replaces `AntigravitySettingsMenu` and the four vendor row lists. The directory reads cached status, separates incomplete setup from working accounts and leaves actual sign-in and installation to their owners. The vendor page enums, direct links and agent availability predicates remain in use.
- `AgentsSetupUi.kt` retains pending membership, the last-agent rule, DSH explanations, restart confirmation and the existing apply operation. `GlobalContextScreen.kt` uses the normal chat prompt builders on demand. `AgentMemoryScreen.kt` separates preferences and Manage memories. `AgentHistoryScreen.kt` retains filtering, grouped records, edit limits and guarded removal. The saved list remains reachable while capture is off.
- `EgmScreen.kt` splits Setup, Review process, Reports and Instructions. `EgmGuide.kt` previews each supported command with synthetic arguments via the existing expansion function. The saved templates are shared across commands for each role. No command is sent by previewing. Only Setup requests an update check on entry.
- Antigravity keeps `AGY_CLI` for update and troubleshooting callers. Google account, saved accounts and connection privacy have their own destinations. Cloud projects and connections use the shared cloud manager. Creating a project from Settings does not start a chat automatically. New chat here is explicit. `AgentPermissions.kt` and `PermissionRules.kt` replace `LegacyCommandsPage` and `CommandsSubScreen` from the legacy bindings and `SettingsDialog.kt`. They retain the hub operations and separate live review policy, rules, project overrides and approval duration.
- The five CLI pages share `AgentJob` and `InstallationLog`. `ClaudeEditors.kt` owns CLAUDE.md, project notes and validated JSON. `ClaudeConfigManager` isolates memory responses per editor and compares JSON against the manager’s current value under the existing write lock. Claude rules link to Defaults. Codex keeps usage windows separate. OpenCode drops the unused duplicate integration fetch. DSH browser access and new-chat permissions keep their own backend behavior.
- `ProviderEditor.kt` shares Connection, Models and Advanced for Claude, Codex and DSH. OpenCode keeps its lazy manual model picker. Vendor provider files still own their different connection methods, draft fields, mapping and validation, model capabilities and restart behavior. These large files remain together where the dialogs share a save operation. `LocalChatUi.kt` and `LocalModelsPage.kt` split Runtime, Models and Chat defaults, retaining chat-specific controls and using the window’s backend for refresh.
- `SettingsSection`, `SettingsRoute`, `SettingsAvailability` and search handle the new children and previous recent IDs. Old cloud dialog rows resolve to Cloud agents. Static settings have local search tags. Navigation, account records and individual models use their existing page or record identity. `SettingsNavigation` and `SettingsLeaveDialog` handle live dirty agent forms. Modal Back and Close share discard prompts. English copy and protected choices are in `en.json` and `ProtectedTexts.kt`. The remaining legacy MCP and skills adapters belong to 8.9.

**Evidence and limitations** · Source work only. No compilation, builds, tests, lint, generated index, resource checks, installs, emulator or device verification. The UI and generated accessors remain unconfirmed. Credentials and full editor contents are kept in memory and may be lost if their composition is destroyed. The JSON comparison detects changes observed by the manager, with no cross-process file lock. Command previews use the two existing templates. Keep all earlier outstanding items open.

**Phone checklist** · Repeat in main and floating windows, including [N08, N12 and N18](08-settings/navigation.md#return-cases).

1. Open Agents from history and Troubleshoot. Check the enabled rows, the final checkbox, unsupported DSH on x86 and Ubuntu, cancel and apply restart. Verify a single stop and restart. Compare pending, offline, signed-out, API-only and ready accounts. Confirm opening the directory starts no installation or provider refresh.
2. Search matching labels under different agents and open earlier recent results. Follow a link, return to the query and check highlighting, focus and scroll. Try Back, header Back, predictive cancellation, Close and incoming links with changed forms. Inspect the last control with the IME open, RTL, large text, TalkBack, narrow and wide layouts, light, dark, pure black and Monet.
3. Compare built-in and personal context against the current runtime. Try first, every message and Jarvis. Turn memory off and inspect retained records. Search, retry offline, edit project and global memories, inspect a large saved chat and cancel both removals. Exercise confirmed deletion only on disposable data.
4. Try EGM with no installation, release, development and no lite skill. Check output, reviewer minimum, rounds, parallelism, reports path, both templates and command previews. Cancel removal. Confirm previews start no jobs.
5. Follow Antigravity install and update links. Try saved account switching, pending login cancellation, privacy changes, cloud project creation, explicit new chat, connections, voice permission return and unavailable hub retry. Check the actual project and daemon policy after changes, then restore the original policy.
6. Check Claude, Codex, OpenCode and DSH account and service states. Exercise supported login methods, missing usage, job output and restart warnings. In disposable providers try import, unchanged key, manual IDs, fetch, failure, model capabilities, advanced fields, cancel and save. Check the test request notice before testing. Verify Codex limits, OpenCode account and visibility settings, and DSH browser and idle behavior.
7. Switch Claude instruction scopes with unsaved edits, open a different project in the other window, check note removal cancellation, invalid JSON, reload, concurrent change and successful save. Confirm there is no draft or key in navigation arguments.
8. Check on-device compatibility, missing runtime, downloads, cancellation, token and custom link failures, model load and unload, context limits, sampling defaults and removal confirmation. Compare the model picker and chat-specific Compact now after changes.

**User result** · Awaiting review. **Next action** · Address reported 8.8 issues before 8.9. Retain the 8.7 compilation follow-up and earlier phone cases.

### 2026-12-17 · 8.8–8.9 · Provider and repository compile failure

The user reported three unresolved references in `compileDebugKotlin`. `OpenCodeProvidersPage.kt` now uses the shared `McpPresetRow` for the available sign-in methods. The Connect card follows the grouped presentation in [Mangi-11/Eta 0fbbd4b](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/screens/settings/SettingsScreen.kt) (GPLv3), with AntiGem’s existing connected status and add-another-account action. `PluginInstallProgress` now captures `LocalContext.current` for file size formatting. The current `ui/browser/PluginRepositories.kt` already defines `replace(previous: PluginRepo, replacement: PluginRepo)` on the imported object. The cause of that diagnostic remains unconfirmed.

No verification commands run. Compilation remains pending. On the phone, open OpenCode → Providers, try a connected provider, edit a repository and inspect the byte counts during a plugin download.

### 2026-12-17 · 8.9 · Extensions and agent tools

**Reference and adaptation** · Compared Mangi-11’s [Eta revision 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95) (GPLv3), specifically `ui/screens/settings/SettingsScreen.kt` and `ui/app/AgentAppShell.kt`. Reused the existing shell, grouped cards and 12 dp group spacing. The [AntiGem home rules](08-settings/design.md) supply the 16 dp gutters, shared pure-black fill, title-only links and 24 dp outline icons. The agent-specific forms, project scopes and installation paths belong to AntiGem.

**Ownership and routes**

- `SettingsDirectories`, `SettingsSection`, `SettingsRoute`, `SettingsAvailability` and search now distinguish Custom commands, App plugins and Agent tools. The chooser groups supported pages by enabled agent and reuses the same destinations as Agents. OpenCode has no plugin page. On-device chat has no tool integrations. The previous `SKILLS_PLUGINS` opens Antigravity skills. Installed plugins and Google Store use `AGY_PLUGINS`. Previous repository and store results redirect to their new owners.
- `ChatSettingsContent` sends both windows to `settings/extensions/ExtensionDestination.kt`. Removed `LegacyAgentSettings.kt` and moved the former `McpSubScreen` and editor out of `SettingsDialog.kt` into `AntigravityMcp` and `AntigravityServerEditor`. The existing hub, raw JSON and catalog operations stay with their owners. Dynamic server names still target individual records. Late raw configuration reads yield to edits.
- `McpControls`, `ToolDialogs`, the five MCP pages and `ReaServerDialog` handle preset groups, search targets, agent context, device warnings, supported connection states, removal and discard. REA uses prerequisite visits and saved choices. The app plugin picker can open App plugins and return without adding a server. Claude has a separate MCP session per visit in `ClaudeConfigManager`, with a global session for Jarvis. Claude supports scope selection at creation and its existing device ID repair. The other vendors retain their own update, transport and restart rules.
- `AntigravityLibrary` replaces `SkillsAndPluginsSubScreen`. `AgentSkillsPanel` retains the bridge operations, adds filtering and explicit replacement confirmation, and reads Markdown on demand. `AgentSkillsClient` localizes fallback failures. `ClaudeMcpPage` and `ClaudePluginsPage` leave `ClaudeSettingsScreen`. Claude and Codex use searchable Installed, Discover and Marketplaces choices, lazy lists and removal confirmation. DSH retains version selection, build approval and live jobs. `SetupWithAiDialog` starts on the invoking agent and relevant task. Copying the prompt never starts a chat.
- `WebViewExtensionsScreen`, `PluginRepositoriesTab`, `PluginDetailsDialog` and `PluginUi` now live under `settings/extensions` with the existing Settings package. Installed and ZIP details reuse the permission display. `PLUGIN_REPOSITORIES` provides editable sources, per-source errors and lazy plugin records. `PLUGIN_AUTHORS` owns the Markdown guide and downloads. `PluginRepositories` persists replacements and clears refresh state on cancellation. The bridge and extension manager retain installation, approval, export and optional data deletion.
- `CustomSlashCommandsScreen` shows source and guards changed drafts. `PromptExpansion.commandPreview` shares argument substitution with sending and omits plugin instructions from preview. The existing /plu reservation, editable seeded commands and Restore defaults semantics remain in force. New copy and sensitive warnings are in `en.json` and `ProtectedTexts.kt`.

**Evidence and limitations** · Source work only. No compilation, builds, tests, lint, generated index, resource checks, installs, emulator or device verification. The installed-plugin details can only show full file and website information when the manifest is accessible locally. A remote update may flag site access that cannot be compared locally. Credentials and raw configuration drafts stay in memory and may be lost if the editor is destroyed. No new backend support for editing arbitrary Claude servers or probing unsupported transports was added.

**Phone checklist** · Repeat in the main and floating windows. Include [N08, N12 and N18](08-settings/navigation.md#return-cases).

1. Open Extensions from history and search. Compare identically named presets for two agents, a disabled agent, an on-device-only configuration, and an old repository or store result. Back should restore the query, list and caller. Repeat with a direct link from chat, REA and Android development.
2. Open a searched Antigravity server. Inspect tools and errors, refresh that server and check identity. Try offline, signed-out, API-only, disabled, empty and device ID mismatch states. Edit JSON while the saved configuration loads. Check validation, formatting and discard. Try the catalog and README without installing.
3. On each supported agent, edit a REA name and groups, open setup, then return. Check project, draft and remote warning. Try Claude in two projects and open Jarvis setup separately. Test Codex and OpenCode local and remote fields, OpenCode external records and DSH restart status. Cancel removal before using disposable servers.
4. Inspect skill scope, source and Markdown. Try GitHub inspection, a different-source collision, update, disabled skills and folder deletion cancellation. Check the copy-only AI fallback for skills and plugins. Compare the Google catalog, large Claude and Codex marketplaces, failures, version details and DSH jobs.
5. In App plugins try a broken source beside a working one, edit, refresh and cancel removal. View and download the author guide and SDK. Review a ZIP with new permissions, website scope and a folder conflict. Compare update and separate copy, approval, reload, export and optional data deletion. Confirm that installation alone adds no MCP server.
6. Preview a command with and without the argument token. Try plugin and skill selection, duplicate and reserved names, draft cancellation, delete and Restore defaults. Check narrow widths, large type, RTL, light, dark, pure black, Monet, TalkBack, keyboard clearance and predictive Back cancellation.

**User result** · Awaiting review. **Next action** · Address reported 8.9 issues before 8.10. Keep the previous compilation and phone cases open.

### 2026-12-17 · 8.10 · Jarvis and Teams

**Reference and adaptation** · Compared the local [Mangi-11/Eta revision 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95) (GPLv3), especially `ui/screens/settings/SettingsScreen.kt` and `ui/app/AgentAppShell.kt`. Kept Eta’s single Settings header and 12 dp group spacing. Used [AntiGem’s shared Settings rules](08-settings/design.md) for 16 dp gutters and corners, outline icons, title-only navigation, controls and pure-black cards. Jarvis’s orb, voice controls and Teams’ rule and memory editors are AntiGem features.

**Ownership and behavior**

- `SettingsSection`, `SettingsAvailability`, `ChatSettingsContent`, `SettingsDirectories`, `SettingsSearchData` and `SettingsSearchIndex` retain the ten original Jarvis destinations and Teams root. Added 16 Jarvis and seven Teams destinations, including the nested editors. Moved row tags and redirected old result IDs. The global alerts page links to Teams notifications. `en.json` and `ProtectedTexts` supply labels and protected decision text.
- `JarvisSettingsScreen` now hosts the overview, agent and model choices and directories. `JarvisSetup` rechecks the selected agent, Claude’s actual allow rule, applicable microphone permission and optional skill. `JarvisController` exposes attachment after initialization and `ClaudeConfigManager` exposes the existing global MCP session. Server presence alone does not establish authorization. The overview uses the last check in this Settings session. An unchecked connection points to Setup.
- `JarvisListeningSettings`, `JarvisPhraseSettings`, `JarvisVoiceSettings`, `JarvisTaskSettings`, `JarvisDisplaySettings` and `JarvisChatSettings` replace the former long sections. Kept preference owners, Jarvis MCP keys, broad-policy confirmation, permission launchers, avatar cropping and chat rotation. The existing Test voice phrase runs only on tap. Online engines still share the saved voice name and key. The overview and conversation examples reuse the read-only orb and idle sizing from `JarvisOverlay`. Updated the listening and setup paths in `JarvisAppGuide`.
- `TeamsScreen` now opens the window’s Settings visit at Teams. Retired the internal Settings step in `TeamsHistory` and its separate top bar. `TeamsSettings` owns the five task links, history example, notification schedule, budget and access, and shared notes. The Open Teams handoff remains main-window only. `Growth` prepares redacted global excerpts with duplicate counts and checks markers again on import. The existing admin tool keeps its one-call import.
- `TeamRuleSettings` lists agent defaults and model overrides, with one explicit Save for a rule and its Carry over changes. Always start fresh uses the first idle threshold, as in `FreshChats.shouldStartFresh`. `RuntimeEditors`, `WindowSettings`, `SettingsScreen`, `SettingsNavigation` and `SettingsLeaveDialog` keep drafts per window session and editor. Returning from nested Carry over retains edits. Leaving the editor guards unsaved changes. Direct visits ask which rule to edit. A duplicate ID or a changed saved rule blocks replacement.

**Evidence and limitations** · Source work only. No compilation, build, test, lint, generated index, install, emulator, phone or other verification commands. Rule drafts and import previews remain in memory and can be lost on process death. The comparison before saving uses the current company state without a cross-process lock. The quiet-hours example reflects the Teams policy. Actual delivery also depends on Android, the foreground chat and member-specific settings.

**Phone checklist** · Exercise both windows where supported, including [N04, N08, N12 and N18](08-settings/navigation.md#return-cases).

1. Open Jarvis disabled, then try chat only and voice. Check the status, agent availability, saved and default models, a disabled agent and Manage agents. Inspect each supported setup with and without tools. Verify the Claude grant independently, deny and grant microphone access, and return from system settings. Opening an example should never start recording or change permissions.
2. Search a live Jarvis switch, old listening and chat results and hidden engine or follow-up fields. Check the prerequisite, highlight, Back and query restoration. Try duplicate, short and last phrases, automatic and manual send, follow-up waits and both recognition paths. Test voice explicitly with a suitable account. Check device fallback and verify quiet mode leaves approvals alone.
3. Compare task results, announcements and per-chat voice choices. Cancel broad approval. Inspect the orb, overlay permission return, missing avatar states, crop, folder import and removal cancellation. Compare both synthetic history lists, shared memory, Jarvis memory, disabled fresh-chat thresholds and the current count.
4. Open Teams settings from both the gear and Teams menu. In the main window open Teams and return to the caller. Try empty storage, long model IDs, duplicate models, all modes, reordered thresholds by removing and adding rows, zero limits and all four scopes. Edit Carry over and go Back. Check Save, discard cancellation, Close, search entry, a concurrent edit, rotation and scoped reset or removal on disposable rules.
5. Try an overnight period, invalid time, Do Not Disturb, work waiting on the user, morning summary and global alerts. Compare used and remaining turns, an unlimited budget, member ceilings and individual exceptions. Check empty memory, failed reads, excluded project records, preview cancellation, duplicate imports and note removal.
6. Review light, dark, pure black and Monet, large text, RTL, TalkBack, narrow windows, keyboard clearance, scroll restoration and predictive Back cancellation.

**User result** · Awaiting review. **Next action** · Address reported 8.10 issues before 8.11. Keep all earlier compile and phone cases open.

### 2026-12-17 · 8.10 · Jarvis context compile failure

The user’s `installDebug` stopped in `compileDebugKotlin` at `JarvisSettingsScreen.kt:78`. The Context & memory branch now passes the existing `open` callback to `JarvisContext` for its Agent memory link. No verification commands run. Compilation remains pending. On the phone, open Jarvis → Jarvis chat → Context & memory → Agent memory and check that Back restores Context & memory.

### 2026-12-17 · 8.11 · Data, app and support

**Reference and adaptation** · Compared the grouped backup, version and update entries in Mangi-11’s [Eta revision 0fbbd4b](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/screens/settings/SettingsScreen.kt) (GPLv3) in the pinned local checkout. Kept the single Settings header and 12 dp group spacing. AntiGem’s [shared rules](08-settings/design.md) supply the 16 dp gutters and corners, pure-black card fill, outline symbols and title-only navigation. Its backup formats, checkpoint history, developer tools and hidden gestures remain app-specific.

**Ownership and behavior**

- Retired `SettingsDialog.kt`. Both windows use `ChatSettingsContent`. The new files in `ui/settings/system` keep the Settings package. `DataProtection.kt` and `AboutHelp.kt` take the two directories out of `SettingsDirectories`. `SettingsSection`, `SettingsRoute`, `SettingsScreen`, `SettingsAvailability`, `SettingsSearchSession` and `SettingsSearchIndex` handle direct links, availability, search and the old manual update result. Labels and protected warnings live in `en.json` and `ProtectedTexts`.
- `BACKUPS` uses `Backups.kt`, `ChatBackupsDialog`, `ProjectArchives` and `BackupRun`. Direct entry can show local setup or the selected Ubuntu backup route. The local scripts remain responsible for execution. Stop server still requires a separate retry. `ChatBackups` uses central directory flags to identify encryption before confirmation. Passwords stay out of navigation and command summaries. Project review distinguishes a plain ZIP from a manifest, shows destination conflicts, defaults to moving existing data aside and warns before overwrite. The runner uses `SettingsStatus` and `InstallationLog`.
- `PROJECT_CHECKPOINTS` uses a lazy form, mode and retention choices and project records. History opens over the list. `CheckpointRestoreSheet` retains restore ownership. `FILE_PICKER` shows an example of exposed roots. `DATA_PROTECTION` reads administrator and component state on resume. The Android entry to `ManageSpaceActivity` keeps its own measurements, cache cleanup and typed wipe. `APP_RESET` keeps the separate `ResetPage` and `FactoryResetDialogs` guards, typed check and countdown. Search only navigates to Settings.
- Legacy About launches open `ABOUT_HELP`. The version and product mark retain independent seven-tap and five-tap behavior. `ABOUT` owns package and device information, Bridge compatibility and external links. `UPDATES` owns the manual check, channel and schedule, retaining `AppUpdateDialog`. `CHANGELOG` keeps the installed preview and lazy timeline. `TROUBLESHOOT` allows cancellation and places actionable findings first. `DONATE` remains conditional on `Donate.enabled`.
- `DEVELOPER` keeps the master switch, display and update choices, diagnostic links and app actions. `DIAGNOSTICS` uses separate Settings viewer and HUD ownership in `AntiGemLiveDiagnostics`. The intentional crash now requires confirmation. `DEV_LOGS` keeps a bounded selectable view and pauses following while reading. `DEV_RUNTIME` measures folders only on request.

**Evidence and limitations** · Source work only. No compilation, build, test, lint, index generation, installation, emulator, phone or other verification commands. Archive previews reflect the files seen at inspection time. The scripts still determine integrity, password validity and final paths. A picker copy or draft held by a dialog can be lost if Android destroys its host. Cancellation can wait for a blocking read. Debug builds disable release checks in the existing updater.

**Phone checklist** · Pending in main and floating windows, including [N08, N12 and N18](08-settings/navigation.md#return-cases).

1. Open Data & recovery locally, with Ubuntu selected, from a PC connection and without installed tools. Try direct links and search. Check the selected Ubuntu instance and return to the original query. Stop a running server only in an authorized scenario and check that no backup starts automatically.
2. Preview Linux secrets and folder choices, encrypted and plain chat archives, DeepSeek Harness, an invalid archive, nested workspaces, Git and full modes, custom targets and collisions. Cancel each picker and each review before making changes. Check long paths, keyboard clearance, accessible state and that passwords never enter summaries. Use separately authorized disposable data for execution, failures and recovery.
3. Inspect checkpoints with the bridge offline and online. Compare missing and non-Git folders, all limits, undo points and cleanup cancellation. Check file picker roots, permission denial and revocation. Open the manager from Android and from Settings. Cancel both reset paths and rotate. Neither path should resume a confirmation automatically.
4. Follow an old About link, open the timeline and return. Try both hidden gestures, reduced motion, Bridge mismatch, support disabled, update channels, invalid intervals and offline results. Check the debug restriction. Cancel Troubleshoot, rerun and inspect the privacy notice and return from each finding.
5. Compare Diagnostics with and without the HUD in both windows. Cancel inspector restart and crash warnings. Read older log lines during incoming traffic, return to latest, filter, pause and clear. Check Runtime before and after Measure. Turn off developer options and check search, recents and direct links. Check that home starts no diagnostics or update requests.
6. Repeat Back, predictive cancellation, Close, rotation and permission return with large text, RTL, TalkBack, narrow and wide layouts, light, dark, pure black and Monet.

**User result** · The user reported lost donation animation and release colors, oversized technical details and an unwanted binary export card. See the follow-up below.

### 2026-12-17 · 8.11 · About artwork and technical details

Compared the grouped version, feedback and repository entries in Mangi-11’s [Eta SettingsScreen.kt at 0fbbd4b](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/screens/settings/SettingsScreen.kt#L693-L721) (GPLv3) with AntiGem’s pre-8.11 `DonatePage.kt`, `ChangelogScreen.kt` and `SettingsDialog.kt`. Kept the Settings groups and title-only links. The artwork and compact diagnostic readings come from AntiGem.

- Support AntiGem brings back the steaming momo, floating hearts, moving border and press feedback. The animation follows visibility, foreground state and reduced motion. The support button uses the active theme.
- What’s new and its installed preview share the colored release artwork. The three statistics stack for narrow windows and larger fonts.
- App information separates the build and live IDE Bridge status from model, Android version, API and native architecture. Removed the AGY IDE Bridge Binary export card and its search targets. The server’s own binary handling is unchanged.
- App information, Runtime and Diagnostics share compact label–value rows. Diagnostics highlights queues and lag and gives thread details a full line. Developer controls use smaller text and preserve touch targets.

**Evidence and next action** · Source edits only. Compilation and phone review remain pending. Check animation on scroll and return, reduced motion, donation handoff, release stats, long device names, queue and latency colors, and search in both windows. Keep 8.12 on hold.

### 2026-12-17 · 8.8–8.9 · Agent menus and MCP visibility

Compared Mangi-11’s [Eta provider settings group at 0fbbd4b](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/screens/settings/SettingsScreen.kt#L418-L448) (GPLv3) with AntiGem’s earlier MCP grids in `SettingsDialog.kt` and `CodexMcpPage.kt` at `9ee8defe`. The user requested a single card for each agent, visible presets and a separate AGY installation page.

- The six agent directories keep identity, status and destinations in one card. An unmet prerequisite moves to the top of the links.
- All five MCP pages show the presets immediately. The grid adjusts to width and font scale. The count jumps to the configured list. Setup links follow the list. AGY, Codex, OpenCode and DSH share compact server rows and a touch and accessibility handler for the switch. Claude keeps its project and user scopes.
- `AGY_MCP_CATALOG` is a sibling of `MCP` in the Antigravity menu and Agent tools. It owns Add Server, Custom Plugin MCP, catalog search, package installation and README preview. Previous search entries redirect there. Configured servers, built-in presets, REA and dynamic server search stay on `MCP`.

**Evidence and next action** · Source edits only. Compilation, generated search index and device review remain pending. Check narrow windows, larger fonts, touch and TalkBack, count jumps, old search entries, agent gates, saved and offline servers, REA and app plugin returns, and Back from the catalog. Retain the outstanding 8.11 review.

### 2026-12-17 · 8.2, 8.8 and 8.11 · Settings card spacing

Compared Mangi-11’s [Eta SettingsScreen.kt](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/screens/settings/SettingsScreen.kt#L418-L459) and [AppearanceSettingsScreen.kt](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/screens/settings/AppearanceSettingsScreen.kt#L388-L450) at 0fbbd4b (GPLv3). AntiGem’s home Theme shortcut now has a 104 dp minimum height, up from 84 dp. Its illustration follows the measured height.

The latest user feedback supersedes the single agent card and About preview above. Agent identity and status have a separate card. Two unlabeled groups split at MCP Servers with a 12 dp gap. On-device keeps its three links together. About & help retains the What’s new link and omits the bottom preview. The timeline keeps its colored header.

Source edits only. Compilation and device review remain pending.

### 2026-12-17 · Crash screen

Compared the grouped actions in Mangi-11’s [Eta SettingsScreen.kt at 0fbbd4b](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/screens/settings/SettingsScreen.kt#L693-L721) (GPLv3). AntiGem keeps its interactive cat and separate crash process. The screen uses the shared card shape, spacing and separators with a standalone light and dark palette. Restart is primary. The report card groups the error, expandable selectable text, privacy notice, Copy, Share and GitHub handoff.

Source edits only. Compilation and device review remain pending. No crash was triggered.

### 2026-12-17 · Phase 4 · Errors, compacted context and submitted answers

Compared Mangi-11’s [Eta context marker](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/ContextCompactionSheet.kt#L153-L255) and [system notices](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/ChatMessageItem.kt#L313-L350) at 0fbbd4b (GPLv3). AntiGem keeps summary details inline, with copy and owner-specific edit and delete controls. Both checkpoint paths use the same centered marker. Live compaction retains the model name and queued prompt.

Model errors use the shared chat surface, a small error icon, copy, optional reconnect and expandable trace. Submitted answers use a single panel with one question above each answer. The docked question panel retains submission ownership. The crash report card adds Join Discord below GitHub, using the same invite as App information. The invite opens without report data.

Source edits only. Compilation and device review are pending. Check long errors, reconnect, checkpoint actions, multiple answers, skipped items and the Discord handoff.

### 2026-12-17 · Alpha onboarding · Rounded Allow buttons

The user requested rounded corners on Choose what to allow. `PermissionAllowButton` now uses an 18 dp radius for its 36 dp visible height, following the capsule proportions in Mangi-11’s [Eta AgentModelPicker.kt at 0fbbd4b](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/AgentModelPicker.kt#L269-L292) (GPLv3). The 48 dp tap target, granted state, footer and permission callbacks remain unchanged. Source edit only, pending device review.

### 2026-12-17 · Phase 4 · Fold live steps at the configured count

The user reported that live tool groups stayed open until work ended. The active-work default in Mangi-11’s [Eta AgentWorkProcess.kt at 0fbbd4b](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentWorkProcess.kt#L100-L129) overrode AntiGem’s Fold after setting. `StepGroups.apply` now folds at the threshold during streaming. Live state still drives progress and timing. Manual expansion stays in effect as more steps arrive. The existing step exclusions and grouping-off behavior remain in place.

Source edit only. Compilation and device review remain pending.

### 2026-12-17 · Phases 3 and 6 · Fixed More and one direct shortcut

Compared Mangi-11’s [Eta header](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/app/AgentAppShell.kt#L365-L412) and [pane controls](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/pane/ConversationPaneChrome.kt#L389-L410) at 0fbbd4b (GPLv3). AntiGem keeps More last. The first eligible shortcut appears beside it when it fits. New chat defaults on and uses a 22 dp glyph in the unchanged 40 dp circle and 48 dp touch slot. The header preview follows the same layout. An otherwise empty menu offers Header shortcuts.

Source edits only. Check existing and empty chats, saved order, narrow layouts, floating actions and the Settings preview during the next authorized review.

### 2026-12-17 · 8.4 · Languages and language menus

Compared Mangi-11’s [Eta LanguagePreference.kt at 0fbbd4b](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/LanguagePreference.kt) (GPLv3) for native names and anchored selection. AntiGem keeps its installed records, translation coverage, author information and independent reply language.

Installed language search and rows share the first card. The next card links to Download more languages and Create or import. AI replies comes last. The installed search field retains the app language binding and old search results redirect to it. The three-dot actions, import menu and text filters use the Settings menu host. Details use the shared sheet. The new-language dialog keeps its Start from popup in the dialog window with shared menu rows.

Source changes only. Compilation and device review remain pending. Check selection during an update, search, menus in narrow windows, read-only packs, text filters, import and return from editing.

### 2026-12-17 · 8.4 · Shorter language lists

Following the native-name presentation in Mangi-11’s [Eta LanguagePreference.kt at 0fbbd4b](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/LanguagePreference.kt#L44-L54) (GPLv3), both lists now start with names. The user requested removal of the installed search field and the short codes in both lists. Download search and codes in details stay available. Settings search retains individual language targets. Older app language and installed search results open Languages. Source changes only, pending device review.

### 2026-12-17 · Phase 3 · Pages overview

In `PageOverview.kt`, matched the user’s neutral phone reference for Large cards and Fit screen. Both use the New Chat surface behind the grid, full-width previews, a quieter caption with a leading icon and a single outline. List icons share the neutral treatment. The active page keeps its accent and spoken state.

The three-way layout selector uses AntiGem’s `navigationPillGlass` with the header button material from Mangi-11’s [Eta AgentAppShell.kt at 0fbbd4b](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/app/AgentAppShell.kt#L320-L397) (GPLv3). Its fixed header samples only the canvas behind the selector and uses the solid fallback when effects are unavailable.

The reference screenshots predate these edits. No build or install. Pending phone review of the three layouts, the New Chat background match and the selector with blur on and off.

### 2026-12-17 · Teams and group chat

Compared the local checkout of Mangi-11’s [Eta revision 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95) (GPLv3), including `AgentAppShell.kt`, `AgentModelPicker.kt`, `TopBarBackdrop.kt`, `GlassBackdrop.kt`, `AgentChatBody.kt`, `AgentChatInputBar.kt` and the groups in `SettingsScreen.kt`. This follow-up covers the Teams destination and conversations. The earlier 8.10 Settings review stays open.

- `ChatScreen.kt` and `TeamChatScreen.kt` give the drawer’s group conversation its own backdrop key. Group, team and side chats use the main chat frame, progressive header, footer fade, taller glass editor, expandable draft, send and stop controls, and jump button. The header opens member controls. The composer keeps mentions, tasks, replies, the Teams queue and the side-chat warning. A final marker lets a tall reply scroll clear of the editor.
- `TeamsFrame.kt`, `TeamsScreen.kt`, `TeamsHomeLists.kt`, `TeamPage.kt` and `TasksUi.kt` share the chat palette, anchored actions and measured bars. The active tab supplies the backdrop. The hub keeps New above the lists. Notices, the office strip, team purpose and task filters scroll with their pages. The team Chat tab reserves the shared header height and captures its own conversation below the glass.

Source edits only. No builds, tests, installs or device checks. Next phone review is pending.

1. Open the same conversation from history and Teams. Scroll behind the header and editor with blur on and off. Check both themes, a narrow window, long names, the member sheet, mute actions and Back.
2. Read an older message during a reply, then jump to the end of a long answer. Open the keyboard, expand a draft, collapse it and send. Check mentions, reply cancellation, Stop, the queue, task creation and the side-chat warning.
3. Switch between all hub and team tabs. Check the last row clears New, the office strip scrolls away, and pending decisions, filters, notes, creation, export and Settings return still work.

### 2026-12-17 · Teams and group chat · Member sheet compile failure

The user's `installDebug` stopped at `compileDebugKotlin` on the `ChatPickerSheet` call in `TeamChatScreen.kt`. Restored the Material 3 opt-in on `MembersControlSheet` because the shared picker exposes the experimental `SheetState` type. Compilation and phone review remain pending.

### 2026-12-17 · Teams · Header seam

The phone screenshot showed a dark vertical seam between Tasks and Activity and a shifted copy of the first chat card. In `TeamsFrame.kt`, the header and New now sample the fixed pager viewport across tab changes. The embedded chat keeps a separate message layer for the editor and jump button. This follows the separate header and list sources in Mangi-11’s [Eta revision 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95), in `AgentAppShell.kt`, `TopBarBackdrop.kt` and `AgentChatBody.kt` (GPLv3).

Source change only. Compilation and phone review remain pending. Switch tabs by tap and swipe on the hub and team page, then scroll beneath the header. Check that the first card stays aligned throughout and the composer still samples the conversation.

### 2026-12-17 · 8.2 · Settings home without group headings

At the user's request, `SettingsHome.kt` omits the four headings above the navigation cards. The groups follow the order in AntiGem's existing home layout and use the shared 12 dp gap, including below Theme. This adapts the separate heading and card pattern in Mangi-11’s [Eta SettingsScreen.kt at 0fbbd4b](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/screens/settings/SettingsScreen.kt#L418-L459) (GPLv3). Search and nested pages are unchanged.

Source edit only. Compilation and phone review are pending. Check the spacing below Theme and between groups on Settings home.

### 2026-12-18 · Notes, Private Space, File Explorer and Browser

Compared the local copy of Mangi-11’s [Eta revision 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95) (GPLv3), including `AgentAppShell.kt`, `AgentModelPicker.kt`, `TopBarBackdrop.kt`, `GlassBackdrop.kt`, `AgentChatBody.kt` and `AgentChatInputBar.kt`. This extends phases 2 and 3 to these destinations. The Settings review stays separate.

- `ToolHeader.kt` uses the chat type, mirrored Back, More, 40 dp circles in 48 dp slots and a 60 dp minimum row. Titles use the space between measured actions when a centered label would overlap them. Notes and Private Space share filters and the circular Add action.
- `NotesScreen.kt` places the list behind the measured header. Only the visible list supplies a glass layer when effects are supported and enabled. The editor keeps its own scroll and keyboard handling.
- `PrivateSpaceScreen.kt`, `SpaceCommon.kt` and `SpaceItemsUi.kt` use solid controls without recording a backdrop. Search sits beside Back. Lock stays directly available and More contains Sort and Settings. Setup, unlock, items and fields use theme surfaces.
- `FileExplorer.kt` keeps the toolbar slots, breadcrumb, tabs, grid, list and selection flow. Only toolbar controls, type, search and tab styling change.
- `BrowserScreen.kt` uses solid address and navigation pills around the native WebView, adaptive shortcut columns, themed history and menu surfaces and a shared header over tab previews.

Source only. No build, tests, installs or device checks. Next phone review, when authorized, should cover light and dark themes, large type and narrow windows.

1. Scroll Notes behind the header with effects on and off. Search, pin, edit a checklist and reopen it after switching pages.
2. Use synthetic Private Space data. Check unlock, Search, Sort, Settings, Lock, copy, trash and Back. Confirm the page overview still omits private content.
3. Switch file tabs and list/grid modes. Try folder search, selection, paste and a picker dialog. Check the existing layout and hit areas.
4. Open a shortcut, focus the address, select a history result, navigate and switch tabs. Check the bottom of the web page clears navigation and swipe-to-close still offers undo.

### 2026-12-18 · Three-dot menus in tools

Followed the anchored More popup in Mangi-11’s [Eta AgentAppShell.kt at 0fbbd4b](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/app/AgentAppShell.kt#L443-L493) (GPLv3). The first pass changed the buttons but kept the old dropdowns. `ToolHeader.kt` now hosts the shared chat menu in each tool window. Notes and Files supply a scene during the popup when effects are available. Private Space stays inside its protected surface and supplies no capture layer.

The Notes list and editor, Private Space list and item viewer, and File Explorer toolbar, selection bar and individual file rows use the shared anchored menu. File rows keep flat triggers. Their previous action sheet is a scrolling dropdown with the file name, metadata, action details and warnings. Add menus are unchanged.

Source only. Compilation and phone review pending. Check opening from the pressed icon, Back, outside taps, long menus near the bottom edge, the file picker dialog, repeated hidden-file toggles and disabled actions. Try menu animation and glass independently.

### 2026-12-18 · Tool menu compile failure

The user's `installDebug` stopped at `FileExplorer.kt` lines 861–862. `ToolScaffold` now accepts and forwards the composable `floatingActionButton` slot to Material 3. File Explorer retains its Create button and visibility animation. Compilation and phone review remain pending.

### 2026-12-18 · Tool menu sizing, Create and Browser

The user reported excessive popup width and the old Add dropdowns, and requested restoration of the file and folder action layout. This supersedes the per-entry dropdown in the preceding menu pass. Based on Mangi-11’s [Eta AgentAppShell.kt at 0fbbd4b](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/app/AgentAppShell.kt#L443-L493) (GPLv3), AntiGem’s tool menus measure their contents within the available bounds. Other popups keep their current sizing.

- Notes and Files use neutral floating Add circles sampling the list with the shared solid fallback. Create and multi-source folder tabs open anchored choices. Private Space uses the same popup sizing and neutral Add control with capture disabled.
- Restored the file and folder sheet, metadata, horizontal quick actions, original rows and warnings. Toolbar and selection menus still open from their buttons.
- Browser uses the shared picker sheet with the current page, New tab and Reload, page controls, developer tools, data actions and Close browser. The sheet scrolls on short windows.

Source changes only. No build, install or tests. Next phone review should cover short and translated labels, text scaling, opening the lower menus above their anchors, both glass settings, file and folder actions, and the Browser menu in portrait and landscape.

### 2026-12-18 · Browser menu contrast

The three-line trigger uses the plain Browser toolbar button. The grouped rows and Reload blend the theme foreground over the sheet color, avoiding the black canvas fallback. This refines the preceding Eta adaptation. Source only. Phone review in black, dark and light themes remains pending.

### 2026-12-20 · 8.8 · Context variables

Compared the grouped Settings controls and the composer queue strip in the local checkout of [Mangi-11/Eta 0fbbd4b](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95) (GPLv3), in `ui/screens/settings/SettingsScreen.kt` and `ui/components/chat/AgentChatInputBar.kt`. AntiGem uses the shared Settings card and switch for the opt-in control and puts sending progress in the existing composer accessory area. The context preview shows the template. The variable editor offers an explicit script preview.

Variables apply to saved personal context in ordinary agent chats. First-message delivery compares templates and saved definitions. A send bounds the number of substitutions, script runs, script output and wait time. Cancel restores the composer draft or keeps a queued message available for retry.

Source changes only. Android compilation, device review and the slow-script send path remain unverified.

### 2026-12-20 · 8.9 follow-up · Antigravity’s Custom Plugin MCP preset

Compared the grouped Settings controls in the local [Mangi-11/Eta SettingsScreen.kt at 0fbbd4b](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/screens/settings/SettingsScreen.kt#L418-L445) (GPLv3). AntiGem reuses its existing preset grid and the Custom Plugin MCP icon, title and hint used by the other four agents. Antigravity offers the same picker and server editor from Quick presets and Cascade MCP Catalog. Both use the saved configuration if the selected plugin already has a server.

Source changes only. Phone review should open the picker from both locations, visit App plugins and return, and select a new and an already configured plugin to check the editor and Save.

### 2026-12-20 · IDE Find in Files

The project drawer adds Search beside Explorer and Git for [issue #353](https://github.com/antigem/antigem/issues/353). Search groups saved-file matches and selects the matching text when a result opens in the editor. The replacement dialog shows changed lines per file and asks which files to apply. The bridge limits search results, respects ignore rules, and checks the file again before committing each replacement.

The IDE adapts the Sidebar and More symbols and anchored popup from the local checkout of Mangi-11’s [Eta AgentAppShell.kt at 0fbbd4b](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/app/AgentAppShell.kt#L365-L493) (GPLv3). The editor and file-row overflow reuse the Notes menu host with its solid surface. The drawer keeps its width and the editor keeps its layout. The IDE toolbar chat shortcut was removed from the main and floating windows.

Find in Files now offers Stop and retains completed results when the drawer closes and reopens. Search cancels through the HTTP request, groups matches off the main thread and renders them in a lazy list. The Android bridge uses two ripgrep threads. The bridge scan has a 15-second deadline and a 500-match limit. The app caps the search and preview calls at 22 seconds including connection time.

Source changes only. Android and bridge compilation and phone review are pending. Check the Search and file menus in a short window, open a result in an existing source or preview tab, and review replacements with a dirty tab and a file changed after preview.

### Entry template

- **Date and phase** — …
- **Work completed and files changed** — …
- **Checks run, results and remaining issues** — …
- **Phone checklist** — Number each action and its expected result, or record N/A and explain why.
- **User’s result** — Awaiting reply, confirmed, or issue reported. Include any fixes and retest result.
- **Next action** — …

### 2026-12-20 · 8.8 and 5 follow-up · Antigravity custom provider

Compared the pinned [Eta SettingsScreen](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/screens/settings/SettingsScreen.kt#L418-L445), [AgentModelPicker](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/AgentModelPicker.kt) and [AgentChatBody](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentChatBody.kt#L457-L465) by Mangi-11 (GPLv3). AntiGem uses a title-only link and shared checked rows for its two phone-wide choices. Saving a key and activating it are separate actions. The existing picker detail identifies key billing. In key mode, the existing empty-chat and account surfaces suppress Google sign-in. The taller composer and project and agent controls keep their layout.

Source changes only. No build, generated index, tests, installation or device checks. Phone follow-up covers saving without activation, switching and replacing an active key with a single hub process, cold launch, missing or incompatible CLI, rejected keys, model refresh, both windows, and returning to the saved account.
