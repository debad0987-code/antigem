# AntiGem changelog

Every change in every AntiGem release, newest first. Prereleases are marked *alpha* or *beta*.
This file is made from the history of `version.json` by `scripts/changelog_history.py` after each release: don't
edit it by hand.

For what the app can do today, see the [README](README.md) and the [docs](https://antigem.github.io/docs/). The whole
documentation as one text file, for AI tools: [llms-full.txt](https://antigem.github.io/llms-full.txt).

## 3.0.0-beta.2 (beta) · 2026-12-21

1. Customize your chat background in Settings → Appearance → Chat wallpaper. Preview 18 built-in scenes, follow light and dark mode, or choose your own photo. Adjust the fade or soften your photo
2. Type /antigem followed by a question in chat to get help with settings, shortcuts and troubleshooting from the built-in guide for your version of AntiGem
3. Choose and test voices from Fish Audio, ElevenLabs or a custom API in Settings → Chat & navigation → Read aloud. Chat and Jarvis can use separate voices and providers
4. Read aloud now loads the next part of a reply while you listen and caches online audio so you can skip back or replay it without another API request during the same session
5. A counter appears in chat when commands run for more than five seconds. Tap it to see each command, its status and elapsed time, or stop it where supported
6. Open the current agent's settings directly from the chat controls menu
7. The model picker is now centered and takes up at most half the window height
8. Fixed missing Codex questions so you can answer while Codex works or after it finishes. Tap an agent question's heading to collapse or expand it without losing your selections or typed answers
9. Chats now reconnect after a dropped connection and catch up on missed replies when you return to the app. Fixed Antigravity chats getting stuck after sending a message
10. Screenshots and other images returned by tools now stay grouped with the surrounding agent steps
11. Fixed large OpenCode screenshots failing to load. Expand the tool card to load the full image and tap to retry if needed
12. Settings search now keeps results visible and accepts new searches while the index refreshes

## 3.0.0-beta.1 (beta) · 2026-12-20

1. First AntiGem v3 beta with a redesigned UI across the app
2. Added opt-in Liquid Glass with blur, saturation, refraction, and tint controls and a live preview in Settings → Appearance → Glass & motion
3. Added Custom fonts in Settings → Appearance → Custom fonts to set separate fonts for the app, chat, code editor, and terminal
4. Updated Navigation pills in Settings → Chat & navigation → Navigation pills with six edge handle styles, four expansion layouts, idle opacity, independent handle and icon sizing, and three clear tap modes
5. Added two-way realtime voice calls for Codex directly from chat
6. Added Codex turn steering to the message queue (steer an active turn from a queued message or directly from the composer in Settings → Chat & navigation → Message queue), and fixed sending queued messages while an agent is busy
7. Added GitLab integration in Settings → Connections → GitLab (OAuth or token sign-in, git identity, repositories, self-hosted GitLab support, and Jarvis GitLab tools), enabled GitHub and GitLab CLI support in Ubuntu chroot, and updated repository cloning to switch between GitHub and GitLab
8. Restored background YouTube and media playback in the built-in browser with notification and lock-screen Play/Pause/Next/Previous/Seek controls
9. Added Gemini API key support for Antigravity in Settings → Agents → Antigravity → Custom provider (experimental)
10. Added OpenCode web mode (Browser access from chat controls) with one-time sign-in links
11. Replaced the custom rootfs installer with the official Termux bootstrap (SHA-256 verified) with selectable packages, Zsh autosuggestions and syntax highlighting, an interactive installation terminal, and retry without re-downloading
12. Added monthly Termux system update reminders and manual Update Linux system in Settings → Terminal, running in an interactive terminal overlay that can be minimized to a floating icon
13. Added opt-in Context variables in Settings → Agents → Global context with built-in date/time/language variables, custom text variables, and async Bash script variables with preview
14. Added project-wide Find in Files in the IDE project drawer with match highlighting when opening results and replacement previews
15. Fixed Claude Code chats not restoring live turns: reopening a running chat now restores the latest prompt, partial reply, and pending approvals and resumes streaming
16. Improved local server recovery after Android kills background processes: automatically recovers exited servers and the Antigravity hub on return to foreground while respecting manual stops
17. Fixed freezes when importing large shared chats (disk streaming, paginated previews, progress, and cancel) and prevented false Antigravity stopped errors during uploads or brief bridge disconnects
18. Fixed OpenCode compacting notices getting stuck, failed or aborted compactions showing as summary cards, and notices leaking across switched chats
19. Reduced out-of-memory crashes in long chats and fixed Codex chat/thread display issues and DeepSeek Harness history loading
20. Fixed reply text direction so English and Arabic messages read naturally regardless of app language, kept code blocks left-to-right, fixed Copy to copy only reply text without thinking or tool calls, and supported Markdown media paths with spaces or angle brackets
21. Normalized Android paths (/data/user/0) in the local Termux environment and stabilized the chat project chooser at startup across all enabled agents
22. Plugins now refresh MCP schemas automatically after updates and show clearer errors when missing approval cancels an install or update
23. Fixed a UI focus crash when removing focused views in lists, fixed sidebar lag when opening Settings, and fixed floating text selection and navigation pill positioning in right-to-left (Arabic) layouts

## 3.0.0-alpha.2 (alpha) · 2026-12-21

1. Added more options to Settings. The update is still in progress.

## 3.0.0-alpha.1 (alpha) · 2026-12-17

1. First AntiGem v3 alpha preview (installs side-by-side as Alpha / ai.antialp)
2. Improved chat screen,sidebar(setting is in partial pending)

## 2.0.9 · 2026-12-21

1. This is the final update for AntiGem v2: development is now shifting to AntiGem v3 (alpha testing starting soon), and the next update will go straight to v3
2. Queue follow-up messages while any agent is replying. Edit, reorder or remove messages, pause the queue, or send each one manually
3. In Settings → Agents → Message queue, choose how long to wait before sending the next message and whether to keep queued messages and attachments after a restart. Restored queues start paused for review
4. Use Read aloud on a chat reply or selected text. Pause, resume, stop, or change the playback speed from 0.5× to 2×
5. The full-screen reader highlights the current sentence and word as it reads. Tap a sentence to jump to it, skip to the previous or next sentence, or turn auto-scroll off
6. Redesigned group and team chats. They now appear alongside other conversations in the sidebar, and the sidebar and New Chat offer shortcuts to start a group, message a member, or open Teams Hub
7. Teams members can now look up older decisions and exact messages in chats they have access to, including earlier DMs after a fresh start. They can also check their own work history and read the messages around a match
8. One-to-one Teams chats now use the agent and model you choose in New Chat. Group chats and tasks keep each member's configured agent and model, and changing a member's model or provider takes effect on their next reply in an existing chat
9. Your first message and a working indicator now appear while a Teams DM opens, group chats have more space around the text you type, picking an @mention places the cursor after the name and a space, and Teams overflow menus open next to their buttons
10. Built-in browser now supports file uploads with the system file picker (single and multiple files, accept-type filtering, and camera capture). Toggle it anytime under File uploads in the browser menu; the menu button now uses a three-line menu icon
11. Plain web links in chat are now tappable. Choose AntiGem's built-in browser or your phone's default browser and optionally remember your choice. Change it in Settings → Appearance → Open chat links in
12. Added a draggable button that opens the live Virtual screen preview while the display is running. Minimize the preview to return to the button
13. Preview and choose a custom font in Settings → Terminal. The terminal also reads ~/.termux/font.ttf and uses ~/.termux/colors.properties when Use app theme is off
14. Fixed accidental Page Up and Page Down presses when swiping across the terminal's extra keys to the text input page. The sessions drawer now has one Settings button, and you can hide the left-edge marker in Settings → Terminal → Show drawer swipe hint
15. Uninstall the CLI for Antigravity, Claude Code, Codex, OpenCode, or DeepSeek Harness from that agent's settings to free up storage. AntiGem keeps your chats, settings, and saved logins unless you choose to delete them too
16. Agent logos now appear in New Chat, Settings, onboarding, and the Sessions drawer (with icon filters), and Jarvis is available in the New Chat agent picker
17. Unsent New Chat drafts are now preserved when switching conversations, and the chat input card is slightly translucent when a theme wallpaper is active
18. Added a 0+ option for tool call grouping (previously 1+), and refreshed the token usage pill with a borderless look, softer colors, and exact cache counts for input, output, cache hits, cost, and model name
19. Jump-to-bottom button (↓) in chats now sits on the bottom-right by default with a translucent look, gently fades after 1s while you read, brightens as you scroll, and stays at full contrast with TalkBack on. Customize its position, edge distance, height above the input box, background/idle opacity, and fade delay with a live preview in Settings → Appearance → Jump to Bottom Button
20. Floating switcher and page overview settings are now in Settings → Appearance → Navigation pills. The switcher has a sparkles icon by default, an optional resizable right-edge handle you can drag up or down, and long-press to lock or unlock its position (with adjustable hold duration and panel lock button)
21. Added a configurable Response timeout setting under Providers for OpenCode, Claude Code, Codex, and DeepSeek Harness (with quick presets, custom duration, and per-provider overrides)
22. Fixed model thinking and reasoning effort controls across Codex, Claude Code, DeepSeek Harness, and OpenCode, including custom provider reasoning effort levels in OpenCode
23. OpenCode now loads its models automatically even when you use another agent by default, applies model and provider switches before the next message (including after a rate-limit error), and lets you name or rename connected provider accounts under Custom providers
24. Codex and Claude Code now show when a custom API is configured. If your selected model requires sign-in, New Chat offers configured API models and keeps your draft. Codex also shows when you're using an OpenAI API key and offers Switch to ChatGPT in Account & CLI
25. You can open the model picker and check usage during a reply, then switch models once the reply finishes or you stop it. Fixed idle chats showing a reply in progress after switching conversations in OpenCode, Codex, or DeepSeek Harness
26. Antigravity now refreshes its model list and quotas on account switch, clears stale quotas on sign-out, lets you retry sign-in cleanly after canceling the browser prompt, and adds an optional Disable AGY telemetry uploads setting for metered connections
27. If you skipped Linux setup during onboarding, Antigravity chat now offers to install the bootstrap. On devices without local setup support, it offers a shortcut to Connect to PC
28. The floating pet now comes back after Android closes AntiGem or you swipe the app out of Recents, and opens the floating chat properly. With Always enabled, it also returns after a reboot; choosing Exit hides it until you reopen AntiGem
29. Fixed a startup crash and an issue that prevented agents from starting when you opened AntiGem through a floating chat
30. Fixed crashes that could happen when AntiGem ran out of memory while loading long Antigravity chats, displaying large images or using the browser
31. Chats now load smaller image previews in the background so scrolling stays responsive. Antigravity shows previews of long notices and task results and frees memory when a reply finishes
32. Agent Memory now skips unchanged history and saves only new exchanges. Fixed duplicate saves and cases where an older copy could overwrite newer messages
33. Fixed missing prompts in OpenCode and brief flashes of the previous conversation when starting a new chat
34. MCP servers using an outdated device ID now show a warning, and editing and saving the server updates it to this phone's current device ID
35. Menus and dialogs now follow the layout direction of your chosen app language even when your phone uses a different direction. Fixed crashes in cloud previews and mini apps in some languages
36. Fixed Android foreground service startup crashes affecting the terminal, ADB, Jarvis, Network Interceptor, and voice calls, as well as startup crashes on some Android WebView versions, during beta update initialization, and when the Teams database fails to open (with a new Retry button on the Teams page)
37. Added file picker fallbacks for chat attachments, browser uploads, and imports (with a message if no picker can open), and fixed crashes when installing or updating AntiGem plugins from ZIP files on devices without a file picker
38. Fixed an error when the connection to the agent bridge closed while a request was finishing
39. Security hardening: prevented git argument injection and diff path traversal in the bridge, added size limits and staged extraction for archive installs and conversation restores, and updated the bridge and netcap Go toolchain to 1.26.12

## 2.0.9-beta.7 (beta) · 2026-12-17

1. Fixed crashes that could happen when AntiGem ran out of memory while loading long Antigravity chats, displaying large images or using the browser
2. Chats now load smaller image previews in the background so scrolling stays responsive. Antigravity shows previews of long notices and task results and frees memory when a reply finishes
3. Your first message and a working indicator now appear while a Teams DM opens. Fixed missing prompts in OpenCode and brief flashes of the previous conversation when starting a new chat
4. Queue follow-up messages while any agent is replying. Edit, reorder or remove messages, pause the queue, or send each one manually
5. In Settings → Agents → Message queue, choose how long to wait before sending the next message and whether to keep queued messages and attachments after a restart. Restored queues start paused for review
6. Teams members can now look up older decisions and exact messages in chats they have access to, including earlier DMs after a fresh start. They can also check their own work history and read the messages around a match
7. One-to-one Teams chats now use the agent and model you choose in New Chat. Group chats and tasks keep each member's configured agent and model
8. Group chats have more space around the text you type. Picking an @mention now places the cursor after the name and a space
9. You can name an OpenCode provider account when connecting it or rename it later in OpenCode settings under Custom providers
10. Preview and choose a custom font in Settings → Terminal. The terminal also reads ~/.termux/font.ttf and uses ~/.termux/colors.properties when Use app theme is off
11. Agent Memory now skips unchanged history and saves only new exchanges. Fixed duplicate saves and cases where an older copy could overwrite newer messages
12. Menus and dialogs now follow the layout direction of your chosen app language even when your phone uses a different direction. Fixed crashes in cloud previews and mini apps in some languages

## 2.0.9-beta.6 (beta) · 2026-12-13

1. Redesigned group and team chats. They now appear alongside other conversations in the sidebar, and the sidebar and New Chat offer shortcuts to start a group, message a member, or open Teams Hub
2. Changing a team member's model or provider now takes effect on their next reply in an existing chat. Teams overflow menus now open next to their buttons
3. Added a draggable button that opens the live Virtual screen preview while the display is running. Minimize the preview to return to the button
4. The floating pet now comes back after Android closes AntiGem or you swipe the app out of Recents. With Always enabled, it also returns after a reboot. Choosing Exit hides it until you reopen AntiGem
5. Fixed a startup crash and an issue that prevented agents from starting when you opened AntiGem through a floating chat
6. Codex and Claude Code now show when a custom API is configured. If your selected model requires sign-in, New Chat offers configured API models and keeps your draft. Codex also shows when you're using an OpenAI API key and offers Switch to ChatGPT in Account & CLI
7. OpenCode now loads its models automatically, including when you use another agent by default. Model and provider switches take effect before the next message, including after a rate-limit error
8. You can open the model picker and check usage during a reply, then switch models once the reply finishes or you stop it. Fixed idle chats showing a reply in progress after switching conversations in OpenCode, Codex, or DeepSeek Harness
9. The token usage pill now has a borderless look and softer colors for input, output, cache hits, cost, and model name

## 2.0.9-beta.5 (beta) · 2026-12-13

1. Fixed Android foreground service startup crashes affecting the terminal, ADB, Jarvis, Network Interceptor, and voice calls
2. Fixed a startup crash when the Teams database fails to open and added a Retry button on the Teams page
3. Added file picker fallbacks for chat attachments, browser uploads, and imports, with a message if no picker can open
4. Fixed crashes when installing or updating AntiGem plugins from ZIP files on devices without a file picker
5. Added 0+ option for tool call grouping(previously it was 1+)
6. Added refresh stale device ids warning and on edit to fix it
7. Fixed token usage styling to netural color and better icon

## 2.0.9-beta.4 (beta) · 2026-12-12

1. Fixed model thinking and reasoning effort controls across Codex, Claude Code, DeepSeek Harness, and OpenCode, including custom provider reasoning effort levels in OpenCode
2. Added a configurable Response timeout setting under Providers for OpenCode, Claude Code, Codex, and DeepSeek Harness (with quick presets, custom duration, and per-provider overrides)

## 2.0.9-beta.3 (beta) · 2026-12-12

1. Built-in browser now supports file uploads with the system file picker (single and multiple files, accept-type filtering, and camera capture). Toggle it anytime under File uploads in the browser menu; the menu button now uses a three-line menu icon
2. Agent logos now appear in New Chat, Settings, onboarding, and the Sessions drawer (with icon filters), and Jarvis is available in the New Chat agent picker
3. Added an optional Disable AGY telemetry uploads setting for Antigravity to block Clearcut uploads on metered connections
4. Antigravity sign-in can now be retried cleanly after canceling the browser prompt
5. Unsent New Chat drafts are now preserved when switching conversations
6. Chat input card is now slightly translucent when a theme wallpaper is active
7. Fixed a crash on some devices during beta update initialization

## 2.0.9-beta.2 (beta) · 2026-12-11

1. Use Read aloud on a chat reply or selected text. Pause, resume, stop, or change the playback speed from 0.5× to 2×
2. The full-screen reader highlights the current sentence and word as it reads. Tap a sentence to jump to it, skip to the previous or next sentence, or turn auto-scroll off
3. Uninstall the CLI for Antigravity, Claude Code, Codex, OpenCode, or DeepSeek Harness from that agent's settings to free up storage. AntiGem keeps your chats, settings, and saved logins unless you choose to delete them too
4. Plain web links in chat are now tappable. Choose AntiGem's built-in browser or your phone's default browser and optionally remember your choice. Change it in Settings → Appearance → Open chat links in
5. Floating switcher and page overview settings are now in Settings → Appearance → Navigation pills. The switcher has a sparkles icon by default and an optional right-edge handle you can resize and drag up or down
6. You can long-press the navigation pill to lock or unlock its position, adjust the hold duration, and choose whether to show the lock button in the open panel
7. Fixed accidental Page Up and Page Down presses when swiping across the terminal's extra keys to the text input page. The sessions drawer now has one Settings button, and you can hide the left-edge marker in Settings → Terminal → Show drawer swipe hint
8. Antigravity now refreshes its model list and quotas when you switch accounts and clears stale quotas when you sign out
9. If you skipped Linux setup during onboarding, Antigravity chat now offers to install the bootstrap. On devices without local setup support, it offers a shortcut to Connect to PC
10. Fixed a startup crash on devices with some versions of Android WebView
11. Fixed an error when the connection to the agent bridge closed while a request was finishing

## 2.0.9-beta.1 (beta) · 2026-12-09

1. Jump-to-bottom button (↓) in chats: now sits on the bottom-right by default with a translucent look, gently fades after 1s while you read, brightens again as soon as you scroll, and stays at full contrast with TalkBack on
2. Customize the jump-to-bottom button in Settings → Appearance → Jump to Bottom Button: set Left, Center or Right, edge distance, height above the input box, background opacity, idle opacity and fade delay with a live preview

## 2.0.8 · 2026-12-14

1. New way of loading chats, made so long chats open fast and can't crash the app by running out of memory: a chat now opens on its newest messages and loads older ones as you scroll up, for every agent (Antigravity, Claude Code, Codex, OpenCode and DeepSeek Harness). Chats you opened recently show at once while they load, and once you are back at the end of a chat its older part is let go again
2. Big tool outputs in a chat come in shortened, and the full text loads when you open the tool's card. Opening a chat no longer flashes or jumps up and down while it loads
3. Chats always open at their end (the remembered scroll position is gone). Whenever you have scrolled up, a ↓ button in the middle takes you back to the end; the ↑ button is gone
4. Scrolling very far up a huge chat now stops loading older messages before the app could run out of memory, with a note saying so. Going back to the end of the chat frees that memory again
5. Fixed "Loading earlier messages" spinning forever in some long chats: Claude Code chats whose process is still running (also after Stop), and Claude Code, Codex and OpenCode chats with very big turns (for Claude Code over Connect to PC, the PC side needs updating too)
6. Custom AntiGem Plugins: a plugin now has a details page before you install it: who made and listed it, its source, license, size and links, and in plain words what it can do (the websites it can act on, its permissions, tools and skills). An update shows what it asks for that is new
7. Developer options (tap the version in Settings → About 7 times): always get beta updates, the app's live log with a filter (shared logs hide keys, e-mail and IP addresses), runtime info (memory, threads, open ports, folder sizes), a CPU & processes pill, a pseudo-language to check translations, replay the first-run setup, show one-time notices again and restart the app. And a small surprise
8. TalkBack: small buttons all over the app (chat, agents, Settings, Teams) are at least 48dp while TalkBack is on, every row with a switch, checkbox or radio button is one item with its name and state, and Settings search reads the number of results and keeps your place when you go back
9. Teams: approvals now judge a member's whole command, not just its first line (a commit message followed by git push on a later line now asks first), the Needs you row shows all of it, and Always remembers chained or multi-line commands exactly
10. Connect to PC: the PC lists each paired app by phone and app ("… · AntiGem" or "… · AntiGem Dev"), so both apps on one phone can be paired and told apart
11. Settings search: Clear recent searches
12. Fixed Jarvis reporting an error after it had changed a setting successfully
13. Notes: export and import your notes from the Notes menu to back them up or move them to another phone
14. Terminal: now uses Termux's classic black look by default; turn on Use app theme in Settings → Terminal to use the app's theme colors and wallpaper again
15. Antigravity: if Google asks to verify your account while chatting (HTTP 403 VALIDATION_REQUIRED), AntiGem now opens the Verify Account dialog to verify in your browser
16. Teams: Codex members using a custom provider model now run even when signed out of ChatGPT
17. Voice call: fixed speakerphone echo loops on Qualcomm and other phones by enabling hardware echo cancellation and 48 kHz playback
18. Terminal: fixed crashes on 16 KB page-size Android devices and emulators with 16 KB-aligned Termux native libraries
19. Fixed crashes when Android restores screens after the app is killed in the background
20. Added a Support / Donate page in Settings, and removed TelemetryDeck analytics from the app

## 2.0.8-beta.1 (beta) · 2026-12-09

1. New way of loading chats, made so long chats open fast and can't crash the app by running out of memory: a chat now opens on its newest messages and loads older ones as you scroll up, for every agent (Antigravity, Claude Code, Codex, OpenCode and DeepSeek Harness). Chats you opened recently show at once while they load, and once you are back at the end of a chat its older part is let go again. This is a big change and it may bring new bugs: if a chat looks or behaves oddly, please report it
2. Big tool outputs in a chat come in shortened, and the full text loads when you open the tool's card. Opening a chat no longer flashes or jumps up and down while it loads
3. Chats always open at their end (the remembered scroll position is gone). Whenever you have scrolled up, a ↓ button in the middle takes you back to the end; the ↑ button is gone
4. Scrolling very far up a huge chat now stops loading older messages before the app could run out of memory, with a note saying so. Going back to the end of the chat frees that memory again
5. Fixed "Loading earlier messages" spinning forever in some long chats: Claude Code chats whose process is still running (also after Stop), and Claude Code, Codex and OpenCode chats with very big turns (for Claude Code over Connect to PC, the PC side needs updating too)
6. Custom AntiGem Plugins: a plugin now has a details page before you install it: who made and listed it, its source, license, size and links, and in plain words what it can do (the websites it can act on, its permissions, tools and skills). An update shows what it asks for that is new
7. Developer options (tap the version in Settings → About 7 times): always get beta updates, the app's live log with a filter (shared logs hide keys, e-mail and IP addresses), runtime info (memory, threads, open ports, folder sizes), a CPU & processes pill, a pseudo-language to check translations, replay the first-run setup, show one-time notices again and restart the app. And a small surprise
8. TalkBack: small buttons all over the app (chat, agents, Settings, Teams) are at least 48dp while TalkBack is on, every row with a switch, checkbox or radio button is one item with its name and state, and Settings search reads the number of results and keeps your place when you go back
9. Teams: approvals now judge a member's whole command, not just its first line (a commit message followed by git push on a later line now asks first), the Needs you row shows all of it, and Always remembers chained or multi-line commands exactly
10. Connect to PC: the PC lists each paired app by phone and app ("… · AntiGem" or "… · AntiGem Dev"), so both apps on one phone can be paired and told apart
11. Settings search: Clear recent searches
12. Fixed Jarvis reporting an error after it had changed a setting successfully

## 2.0.7 · 2026-12-07

1. Added Teams (page switcher → Teams): AI members you work with like colleagues. Each member has a name, a face, a role, a personality, its own agent and model, and its own memory. Members belong to teams, talk with you one to one, in groups and team chats, hand each other work and slowly learn from your feedback. Start from a template (Dev squad, Research desk, Review pair) or make your own. Nothing in Teams runs on its own: members only work when you write to them, give them a task or set up a routine. Its settings are in Settings → Teams
2. Added DeepSeek Harness (dsh), DeepSeek's coding agent, as a new chat agent. Use DeepSeek or any other provider: 24 are built in, or add your own OpenAI, Anthropic or Gemini compatible endpoint. The app installs it for you (about half a minute, 0.7 GB) in Settings → DeepSeek Harness, which also has providers and models, MCP servers, plugins and skills. For now it is only in the normal build, not yet in the Ubuntu chroot or x86_64 builds
3. Browser access for DeepSeek Harness and Antigravity (off by default): the Browser chip in a chat opens the agent's own web page, with the same chats, in a browser on this phone. For Antigravity, turn it on in Settings → Antigravity → Account & CLI → Browser access. Only a browser that opened the app's one-time link gets in
4. Chat notifications for all the agents: when a chat needs your approval or an answer (with Approve and Deny right in the notification), and when a chat finishes or stops with an error (with the start of its answer and a Reply field). While AntiGem is open, a small banner at the top shows it instead; swipe it away to the left, right or up. Settings → Agents → Chat notifications turns them on or off
5. Your pet can now leave the app: Settings → Pets → Outside AntiGem shows it over the home screen and other apps, always or only while an agent works. It needs the "Display over other apps" permission, and Hide on its menu puts it away until you open AntiGem again
6. Your pet shows how many chats wait for you with a badge, and reacts when another chat needs you, finishes or fails. Over other apps, Settings → Pets → Outside AntiGem → Double-tap can open the chat that needs you most in a floating window or in AntiGem, and its long-press menu has Open chat and Float
7. Long-press the pet over other apps for a glance panel without leaving the app you are in: the chats that are waiting, working or just finished, with their status, current step or the start of their answer. Approve, Deny or answer a simple question right there, or open, float or stop the chat
8. Picture pets: import pet packs (dsh-Go zips and Codex pets) or let an AI agent make one, in Settings → Pets → Picture pets. Each pack has its own page to try every state and change its name, looks, colors, speed and size, or export it. While an agent works they can move Full, Calm or Still, and they keep still on Battery Saver
9. AI agents can create, change and play pets through the new Pets MCP (a Pets preset on every agent's MCP page), from pixel grids, SVG, pictures, sprite sheets, GIF or APNG
10. Added the Pet Store (Settings → Pets → Pet Store): get community pets from the AntiGem Pets repository on GitHub (6 new pets to start: Pip, Inky, Sprout, Hoot, Capy and Nibble), update them when a new version is out, or add other pet repositories by link. Make your own and share it there
11. Community plugins, pets and mini apps: Custom AntiGem Plugins, the Pet Store and Get apps can now list items that stay in their makers' GitHub repositories, reviewed and pinned to one version. The app downloads them from the maker's repository and refuses any file that differs from the reviewed one. Community plugins show who made them
12. Codex: Settings → Codex → Custom providers runs Codex chats on other OpenAI-compatible APIs (Sail, OpenRouter, Ollama, LM Studio or your own endpoint). Their models show in the Codex model picker next to ChatGPT's. Presets, Fetch models, Test connection, and import of a provider set up by hand in config.toml. A chat can also move to another provider. For relays that only accept the official Codex app, turn on Official Codex client identity (edit a provider → Advanced)
13. Android Automation: added Virtual screen (Settings → Android Automation, Android 11 and newer, needs ADB, Shizuku or root). The AI opens and uses apps on a hidden second screen while you keep using your phone. Watch it live, touch it, type into it, and move an app to your screen or back. Works best on Android 14 and newer
14. Added a one-time Security Review: a short quiz on the risks of AI agents (destructive commands, secrets and unknown free APIs, untrusted MCP servers, plugins and prompt injection), with a Safety Guide to read if you miss some answers
15. Added an expand button to the chat's text box: from the third line of text, a button in its top-right corner makes the box fill the screen for long prompts, and shrinks it again
16. Added a Chat menu (⋮) to the chat header, with the same actions as a long press on the chat in the sidebar (rename, pin, share, export, delete…). Turn it on in Settings → Appearance → Chat Header Icons
17. Browser: an Automation endpoint in the browser's menu lets Playwright, Puppeteer and other DevTools scripts drive its tabs, in the terminal or from a computer over adb. A secret token in its URL keeps other apps out
18. Browser MCP: agents can read a page as Markdown (headings, lists, links, tables and code) or as a list of its links, and can skip loading images, media, fonts and trackers on pages they only read
19. REA: the browser connection for website analysis now uses a secret URL that only the agent gets, so other apps on the phone can no longer reach the browser's tabs through it
20. REA: installing it can show its terminal (Show terminal), so you can follow each step. A step that hangs is stopped, and its output stays in the terminal
21. OpenCode: custom providers can use the OpenAI Responses API, for gateways that only serve /responses
22. OpenCode installed by the app now also runs in the terminal: type opencode
23. ripgrep (rg) is now installed in the built-in environment, so agents can search code faster. If you remove it, it stays removed
24. The theme wallpaper now also shows on Notes, Private Space, Files, the Network Interceptor, Settings, the sidebar and the terminal (following Settings → Themes → Chat wallpaper). It is drawn once for the whole app, so it uses less memory
25. Theme cards in Settings → Themes now show the theme's wallpaper, your own picture too
26. Floating App Switcher: the first switcher's arrow pill is back as a pill icon, and while you type in a chat the pills stay just above the keyboard again. Keep above the input box (Settings → Appearance → Floating App Switcher) moves them above the input box instead
27. If the installed agy is older than 1.5.20, AntiGem asks once to update the Antigravity CLI
28. The Context Memory card (after /compact) has a copy button when it is open
29. An Antigravity step that read a picture shows the picture badge on its card before you open it
30. ADB Connect now tells you when the Shizuku app is frozen or disabled, and opens its App info
31. The app update, Beta off, shared files, settings reset and IDE bridge update dialogs no longer close from a stray tap outside them
32. If the phone turns off while AntiGem saves its settings and the file gets damaged, the app no longer crashes at every start: it rebuilds the settings, brings back the ones it has a copy of, and tells you which to check
33. AntiGem moved to the antigem organization on GitHub (github.com/antigem): the update check, downloads and links in the app now use it. Old links keep working
34. Fixed a crash on some phones when the app showed a notification
35. Fixed the keyboard closing in chat or Jarvis while an agent or a plugin used the browser in the background
36. Fixed voice dictation repeating the text twice when you stop it
37. Fixed a crash in the file explorer when Android lists the same file twice (seen with the Android folder in internal storage)
38. Fixed a crash when the phone refuses AntiGem's Wi-Fi search for wireless debugging: it now says which permission to allow
39. Fixed a crash when termux-open or xdg-open opened a file from a folder Android doesn't let AntiGem share: it now says to copy the file to Download first
40. Fixed On-device models saying a link is invalid when adding your own model, and the Hugging Face token not being saved
41. Fixed the home-screen Terminal window shortcut doing nothing
42. Fixed agents failing to run system commands like which, toybox and wm in Termux mode
43. Search in Settings: find any setting by its name, what it does or another word for it. A result opens its page with the setting scrolled into view and flashed. Works with TalkBack too
44. Select text across several messages and blocks at once in chats: long-press a word, drag on or move the handles, then Copy or Select all. A selection started in a tool card stays in it, thinking isn't selected, and line numbers are left out when you copy. With a mouse: drag, double or triple click, Shift+click, right-click, Ctrl+C and Ctrl+A
45. New installs get one full-screen setup (welcome and language, permissions, the Linux environment, agents, the look and the Security Review) instead of separate pop-ups. Other start-up notices now come one at a time after it
46. Vibrate when a chat needs you (Settings → Agents, on by default): two short buzzes when any agent asks a question or waits for an approval, on any screen
47. Floating App Switcher: a lock button next to the collapse arrow keeps both pills in place, so dragging them moves nothing. Also in Settings → Appearance → Floating App Switcher → Lock the pills in place
48. Add to home screen (pages, chats, scripts, browser, mini apps, Jarvis, Voice call) now lets you pick the icon first: the default one, one of 17 built-in icons in a color you choose, or your own picture
49. Settings → Home screen → Scripts: sort scripts by name, date or size, ascending or descending
50. Files: add files and folders to Favorites from their menu; they show at the top of Places
51. termux-toast now supports -b, -c and -g (background color, text color, top / middle / bottom), like Termux:API
52. Shizuku mode now works when a root manager (like FolkPatch) runs the Shizuku service without the Shizuku app
53. The Update button of the Antigravity CLI update prompt now starts the update right away
54. TalkBack: the floating switcher's pill is read as a button, its buttons are big enough to tap, the page under the page overview is hidden, and numbered and task list items in chats are read as one item
55. Fixed terminal text that was hard to read in some themes: the light themes with a wallpaper now have a light terminal, and ls no longer draws colored boxes behind some folder and file names
56. Fixed a Claude Code chat staying on "Claude Code is starting…" after the bridge restarted, until the chat was opened again
57. Ubuntu chroot: fixed internet lookups hanging or failing after switching between Wi-Fi, mobile data and a VPN, until the Linux environment was restarted

## 2.0.7-beta.4 (beta) · 2026-12-06

1. Added Teams (page switcher → Teams): AI members you work with like colleagues. Each member has a name, a face, a role, a personality, its own agent and model, and its own memory. Members belong to teams, talk with you one to one, in groups and team chats, hand each other work and slowly learn from your feedback. Start from a template (Dev squad, Research desk, Review pair) or make your own. Nothing in Teams runs on its own: members only work when you write to them, give them a task or set up a routine. Its settings are in Settings → Teams
2. Community plugins, pets and mini apps: Custom AntiGem Plugins, the Pet Store and Get apps can now list items that stay in their makers' GitHub repositories, reviewed and pinned to one version. The app downloads them from the maker's repository and refuses any file that differs from the reviewed one. Community plugins show who made them
3. DeepSeek Harness now installs with pnpm: installing and updating take about half a minute instead of about 6 minutes, it starts 2 to 2.5 times faster, and it takes 0.7 GB instead of 1.1 GB. If you installed it with the previous beta, the app offers to reinstall it (or later: Settings → DeepSeek Harness → Install & server → Check / repair). Your chats, settings, keys and plugins stay
4. The banner that tells you a chat needs you can now be swiped away to the left, right or up. A short swipe springs back, and swiping no longer presses its buttons
5. AntiGem moved to the antigem organization on GitHub (github.com/antigem): the update check, downloads and links in the app now use it. Old links keep working
6. Fixed a crash on some phones when the app showed a notification

## 2.0.7-beta.3 (beta) · 2026-12-04

1. Added antigravity website mode too to use antigravity in a browser(people who dont like antigem for them
2. Added DeepSeek Harness (dsh), DeepSeek's coding agent, as a new chat agent. Use DeepSeek or any other provider: 24 are built in, or add your own OpenAI, Anthropic or Gemini compatible endpoint. The app installs it for you (about 6 minutes, 1.1 GB) in Settings → DeepSeek Harness, which also has providers and models, MCP servers, plugins and skills. For now it is only in the normal build, not yet in the Ubuntu chroot or x86_64 builds
3. Browser access for DeepSeek Harness and Antigravity (off by default): the Browser chip in a chat opens the agent's own web page, with the same chats, in a browser on this phone. For Antigravity, turn it on in Settings → Antigravity → Account & CLI → Browser access. Only a browser that opened the app's one-time link gets in
4. Android Automation: added Virtual screen (Settings → Android Automation, Android 11 and newer, needs ADB, Shizuku or root). The AI opens and uses apps on a hidden second screen while you keep using your phone. Watch it live, touch it, type into it, and move an app to your screen or back. Works best on Android 14 and newer
5. Added a one-time Security Review: a short quiz on the risks of AI agents (destructive commands, secrets and unknown free APIs, untrusted MCP servers, plugins and prompt injection), with a Safety Guide to read if you miss some answers
6. Codex custom providers: an Official Codex client identity switch (edit a provider → Advanced) for relays that only accept the official Codex app
7. ADB Connect now tells you when the Shizuku app is frozen or disabled, and opens its App info
8. The app update, Beta off, shared files, settings reset and IDE bridge update dialogs no longer close from a stray tap outside them

## 2.0.7-beta.2 (beta) · 2026-12-03

1. Chat notifications for all the agents: when a chat needs your approval or an answer (with Approve and Deny right in the notification), and when a chat finishes or stops with an error (with the start of its answer and a Reply field). While AntiGem is open, a small banner at the top shows it instead. Settings → Agents → Chat notifications turns them on or off
2. Your pet shows how many chats wait for you with a badge, and reacts when another chat needs you, finishes or fails. Over other apps, Settings → Pets → Outside AntiGem → Double-tap can open the chat that needs you most in a floating window or in AntiGem, and its long-press menu has Open chat and Float
3. Long-press the pet over other apps for a glance panel without leaving the app you are in: the chats that are waiting, working or just finished, with their status, current step or the start of their answer. Approve, Deny or answer a simple question right there, or open, float or stop the chat
4. Picture pets: import pet packs (dsh-Go zips and Codex pets) or let an AI agent make one, in Settings → Pets → Picture pets. Each pack has its own page to try every state and change its name, looks, colors, speed and size, or export it. While an agent works they can move Full, Calm or Still, and they keep still on Battery Saver
5. AI agents can create, change and play pets through the new Pets MCP (a Pets preset on every agent's MCP page), from pixel grids, SVG, pictures, sprite sheets, GIF or APNG
6. Added the Pet Store (Settings → Pets → Pet Store): get community pets from the AntiGem Pets repository on GitHub (6 new pets to start: Pip, Inky, Sprout, Hoot, Capy and Nibble), update them when a new version is out, or add other pet repositories by link. Make your own and share it there
7. Codex: Settings → Codex → Custom providers runs Codex chats on other OpenAI-compatible APIs (Sail, OpenRouter, Ollama, LM Studio or your own endpoint). Their models show in the Codex model picker next to ChatGPT's. Presets, Fetch models, Test connection, and import of a provider set up by hand in config.toml. A chat can also move to another provider
8. The theme wallpaper now also shows on Notes, Private Space, Files, the Network Interceptor, Settings, the sidebar and the terminal (following Settings → Themes → Chat wallpaper). It is drawn once for the whole app, so it uses less memory
9. Theme cards in Settings → Themes now show the theme's wallpaper, your own picture too
10. If the installed agy is older than 1.5.20, AntiGem asks once to update the Antigravity CLI
11. The wallpaper themes intro no longer closes from a stray tap outside it
12. Fixed the keyboard closing in chat or Jarvis while an agent or a plugin used the browser in the background
13. Fixed a crash when termux-open or xdg-open opened a file from a folder Android doesn't let AntiGem share: it now says to copy the file to Download first
14. Fixed On-device models saying a link is invalid when adding your own model, and the Hugging Face token not being saved

## 2.0.7-beta.1 (beta) · 2026-12-02

1. Your pet can now leave the app: Settings → Pets → Outside AntiGem shows it over the home screen and other apps, always or only while an agent works. It needs the "Display over other apps" permission, and Hide on its menu puts it away until you open AntiGem again
2. Added an expand button to the chat's text box: from the third line of text, a button in its top-right corner makes the box fill the screen for long prompts, and shrinks it again
3. Added a Chat menu (⋮) to the chat header, with the same actions as a long press on the chat in the sidebar (rename, pin, share, export, delete…). Turn it on in Settings → Appearance → Chat Header Icons
4. Browser: an Automation endpoint in the browser's menu lets Playwright, Puppeteer and other DevTools scripts drive its tabs, in the terminal or from a computer over adb. A secret token in its URL keeps other apps out
5. Browser MCP: agents can read a page as Markdown (headings, lists, links, tables and code) or as a list of its links, and can skip loading images, media, fonts and trackers on pages they only read
6. REA: the browser connection for website analysis now uses a secret URL that only the agent gets, so other apps on the phone can no longer reach the browser's tabs through it
7. REA: installing it can show its terminal (Show terminal), so you can follow each step. A step that hangs is stopped, and its output stays in the terminal
8. OpenCode: custom providers can use the OpenAI Responses API, for gateways that only serve /responses
9. OpenCode installed by the app now also runs in the terminal: type opencode
10. ripgrep (rg) is now installed in the built-in environment, so agents can search code faster. If you remove it, it stays removed
11. Floating App Switcher: the first switcher's arrow pill is back as a pill icon, and while you type in a chat the pills stay just above the keyboard again. Keep above the input box (Settings → Appearance → Floating App Switcher) moves them above the input box instead
12. The Context Memory card (after /compact) has a copy button when it is open
13. An Antigravity step that read a picture shows the picture badge on its card before you open it
14. If the phone turns off while AntiGem saves its settings and the file gets damaged, the app no longer crashes at every start: it rebuilds the settings, brings back the ones it has a copy of, and tells you which to check
15. Fixed voice dictation repeating the text twice when you stop it
16. Fixed a crash in the file explorer when Android lists the same file twice (seen with the Android folder in internal storage)
17. Fixed a crash when the phone refuses AntiGem's Wi-Fi search for wireless debugging: it now says which permission to allow
18. Fixed the home-screen Terminal window shortcut doing nothing
19. Fixed agents failing to run system commands like which, toybox and wm in Termux mode

## 2.0.6 · 2026-12-05

1. Added themes with a wallpaper, drawn behind the chat, the sidebar and the terminal: 11 dark worlds (Starry Night, Nebula, Moonlit Lake, Ocean Dusk, Firefly Forest, Dune Night, Neon Skyline, Deep Sea, Ember Peaks, Winter Night, Twilight Peaks) and 7 light ones (Mountain Mist, Sunny Sky, Green Meadow, Seaside, Desert Dawn, Lavender Fields, Autumn Leaves). They have a picture badge in Settings → Themes
2. Use your own picture as the chat wallpaper: Settings → Themes → Chat wallpaper. It is always faded enough for the text to stay readable, and softened by default; a Fade slider and a Soften switch adjust it
3. AI agents can make themes with a wallpaper through the Theme MCP: one of the drawn ones, or their own picture (a file on the phone, a link or an inline image)
4. Added On-device models: chat offline with a model that runs on this phone's GPU (Termux mode). Download the runtime and a model in Settings → On-device. Models that can see images can read attached pictures
5. Added the Network Interceptor (Settings → Network Interceptor, off by default): see what the apps on your phone send and receive, edit and replay requests, try your own API calls, get a privacy report, and let AI agents look at the traffic. Works through a VPN, or without one on rooted phones (Root mode). The engine downloads when you press Download
6. Antigravity: /compact now really compacts the chat and shows a Context Memory row where it happened, /context shows what fills the context window, and new chips above the input show the permission preset, the thinking level and how full the context is (tap it for details; Compact now asks first). The slash menu lists the hub's own commands and skills
7. Added Settings → Antigravity → Account & CLI → WebSocket connection (off by default): Google's Antigravity is moving to a WebSocket connection, and a future agy version may drop the current one (gRPC). If Antigravity stops connecting after an agy update, turn it on
8. Added chat backups for all the agents
9. Added Prompts at the end of the chips above the chat's input box: tap it for a list of your prompts in this chat and jump to any of them, or long-press it for previous / next arrows
10. Tool cards in chats now show what the agent really did (Claude Code, OpenCode, Antigravity): the real tool name and exit code, pictures the tool made or read, colored diffs with line numbers, files it created, and file reads with their line numbers
11. File cards show the file's full path and an Open file button, long commands fold on their card, and one eye button switches a code block between code and preview
12. Subagents and background tasks: the card that started one now shows its result and links to the subagent's chat. Back from a subagent chat returns to where you tapped it, with open cards, code blocks and step groups as you left them
13. Notices like task notifications, retries, model switches and permission decisions show as their own rows, and failed, interrupted or invalid Antigravity steps keep their card
14. A reply's details show what it cost and what each model call used; the cost can also show under each reply (Settings → Appearance → Show cost). Very small costs no longer show as $0.0000
15. Paste images into the chat box from the keyboard (Gboard clipboard, image insert) or with Paste. On Android 9 and older, adding an image now lets you pick several
16. Jarvis: use your own pictures as its avatar instead of the robot, one per state (idle, listening, thinking, speaking, needs you), with crop, zoom, rotate and size. Settings → Jarvis → Screen & look → Custom avatar
17. Added App Text Size in Settings → Appearance: make the app's own text (settings, lists, menus, dialogs) smaller or bigger without changing other apps. Chat messages keep their own size from Chat Text Scaling. Apply restarts the screen once
18. Added Two-finger tap: tap anywhere with two fingers to open or close the page overview. Turn it on or off in Settings → Appearance → Floating App Switcher
19. The IDE's code editor now remembers your pinch zoom: it stays when you switch files or pages, and after restarting the app
20. Added a Close all button to the terminal's sessions drawer
21. @ file mentions in the chat now insert the path relative to the project instead of the full path, only start at the beginning of the text or after a space (no more popups on email addresses), work anywhere in the text and keep the text after the cursor
22. Web pages in chat (interactive apps, Mermaid diagrams) now scroll smoothly, and a crashed web page no longer closes the whole app
23. Chat cards load faster: an Antigravity step's diff or file is loaded only when you open its card
24. The floating switcher can no longer be dragged behind the status bar, where it couldn't be grabbed again
25. The Uninstall Protection description now explains that some phone makers' launchers can still uninstall the app
26. The selected chat's icon in the sidebar keeps its agent's color
27. Antigravity cloud agents: fixed switching between cloud accounts, and a clearer message when cloud agents aren't available for an account
28. Fixed a rare Antigravity "missing CSRF" error
29. Fixed crashes when selecting text (smart text selection is turned off for now)
30. Fixed a rare crash when opening the browser after AntiGem was closed by Android
31. Fixed a crash when Android starts AntiGem in the background in an unusual way
32. Fixed file paths when connected to a Windows PC
33. Fixed a crash when two skills with the same name showed in the slash menu
34. Fixed prices like $5 and $6 being shown as a math formula

## 2.0.6-beta.4 (beta) · 2026-12-01

1. Added themes with a wallpaper, drawn behind the chat, the sidebar and the terminal: 11 dark worlds (Starry Night, Nebula, Moonlit Lake, Ocean Dusk, Firefly Forest, Dune Night, Neon Skyline, Deep Sea, Ember Peaks, Winter Night, Twilight Peaks) and 7 light ones (Mountain Mist, Sunny Sky, Green Meadow, Seaside, Desert Dawn, Lavender Fields, Autumn Leaves). They have a picture badge in Settings → Themes
2. Use your own picture as the chat wallpaper: Settings → Themes → Chat wallpaper. It is always faded enough for the text to stay readable, and softened by default; a Fade slider and a Soften switch adjust it
3. AI agents can make themes with a wallpaper through the Theme MCP: one of the drawn ones, or their own picture (a file on the phone, a link or an inline image)
4. Added Prompts at the end of the chips above the chat's input box: tap it for a list of your prompts in this chat and jump to any of them, or long-press it for previous / next arrows
5. Tool cards in chats now show what the agent really did (Claude Code, OpenCode, Antigravity): the real tool name and exit code, pictures the tool made or read, colored diffs with line numbers, files it created, and file reads with their line numbers
6. File cards show the file's full path and an Open file button, long commands fold on their card, and one eye button switches a code block between code and preview
7. Subagents and background tasks: the card that started one now shows its result and links to the subagent's chat. Back from a subagent chat returns to where you tapped it, with open cards, code blocks and step groups as you left them
8. Notices like task notifications, retries, model switches and permission decisions show as their own rows, and failed, interrupted or invalid Antigravity steps keep their card
9. Replies show what they cost, and their details show what each model call used. Very small costs no longer show as $0.0000
10. Paste images into the chat box from the keyboard (Gboard clipboard, image insert) or with Paste. On Android 9 and older, adding an image now lets you pick several
11. Jarvis: use your own pictures as its avatar instead of the robot, one per state (idle, listening, thinking, speaking, needs you), with crop, zoom, rotate and size. Settings → Jarvis → Screen & look → Custom avatar
12. Web pages in chat (interactive apps, Mermaid diagrams) now scroll smoothly, and a crashed web page no longer closes the whole app
13. Antigravity cloud agents: fixed cloud agents after switching accounts, and a clearer message when cloud agents aren't available for an account
14. Chat cards load faster: an Antigravity step's diff or file is loaded only when you open its card
15. Fixed a crash when two skills with the same name showed in the slash menu
16. Fixed prices like $5 and $6 being shown as a math formula
17. The selected chat's icon in the sidebar keeps its agent's color

## 2.0.6-beta.3 (beta) · 2026-11-30

1. Added On-device models: chat offline with a model that runs on this phone's GPU (Termux mode). Download the runtime and a model in Settings → On-device. Models that can see images can read attached pictures
2. Added Two-finger tap: tap anywhere with two fingers to open or close the page overview. Turn it on or off in Settings → Appearance → Floating App Switcher
3. Added a Close all button to the terminal's sessions drawer
4. @ file mentions in the chat now insert the path relative to the project instead of the full path, only start at the beginning of the text or after a space (no more popups on email addresses), work anywhere in the text and keep the text after the cursor
5. The floating switcher can no longer be dragged behind the status bar, where it couldn't be grabbed again
6. The Uninstall Protection description now explains that some phone makers' launchers can still uninstall the app
7. Fixed switching between Antigravity cloud accounts
8. Fixed a rare Antigravity "missing CSRF" error
9. Fixed crashes when selecting text (smart text selection is turned off for now)

## 2.0.6-beta.2 (beta) · 2026-11-29

1. Antigravity: /compact now really compacts the chat and shows a Context Memory row where it happened, /context shows what fills the context window, and new chips above the input show the permission preset, the thinking level and how full the context is (tap it for details; Compact now asks first). The slash menu lists the hub's own commands and skills
2. Added Settings → Antigravity → Account & CLI → WebSocket connection (off by default): Google's Antigravity is moving to a WebSocket connection, and a future agy version may drop the current one (gRPC). If Antigravity stops connecting after an agy update, turn it on
3. Added the Network Interceptor (Settings → Network Interceptor, off by default): see what the apps on your phone send and receive, edit and replay requests, try your own API calls, get a privacy report, and let AI agents look at the traffic. Works through a VPN, or without one on rooted phones (Root mode). The engine downloads when you press Download
4. Fixed a rare crash when opening the browser after AntiGem was closed by Android
5. Fixed a crash when Android starts AntiGem in the background in an unusual way
6. Fixed connect to pc file path issue in windows
7. Added backup for chats for all the agents

## 2.0.6-beta.1 (beta) · 2026-11-28

1. Added App Text Size in Settings → Appearance: make the app's own text (settings, lists, menus, dialogs) smaller or bigger without changing other apps. Chat messages keep their own size from Chat Text Scaling. Apply restarts the screen once
2. The IDE's code editor now remembers your pinch zoom: it stays when you switch files or pages, and after restarting the app

## 2.0.5 · 2026-12-01

1. Added Private Space: an encrypted page for passwords, API keys, 2FA codes and private notes that AI agents can't read. Open it with a master password, fingerprint or PIN, and make encrypted backups
2. Added the page overview: every page (Chat, IDE, Terminal, Browser, Notes, Files) as a card showing how it looked when you left it and what it is doing now. Tap a card to open it, hold and drag to reorder. Layouts: Large cards, Fit screen or List, and it remembers where you scrolled
3. A tap on the floating switcher's pill now opens the page overview. In Settings → Appearance you can give the overview its own pill instead (the switcher keeps its icon panel) or turn it off, change the size of both pills, and choose the icon of the collapsed switcher
4. With the keyboard open, the floating switcher now stays above the chat's input bar instead of covering it, and its pill shows a ripple when you press it
5. Added home-screen widgets: Chats (your newest chats), Quick actions, and Scripts
6. Put any chat on your home screen as its own icon: ⋮ on a chat in the sidebar → Add to home screen, or long-press the chat's title. Browser pages, pages of the app and scripts can get an icon too
7. Long-press AntiGem's app icon to jump straight into your recent chats
8. Added Settings → Home screen: add widgets and icons, widget colors (AntiGem theme or wallpaper), background opacity, and an option to hide chat names
9. Home-screen scripts, like Termux:Widget: run your ~/.shortcuts scripts from the Scripts widget, a home-screen icon or "AntiGem script" in your launcher's widget list (Settings → Home screen). Scripts can stay in ~/scripts through a link, get their own icons from ~/.shortcuts/icons, and work in the Ubuntu chroot too
10. Scripts can also go in the AntiGem icon's long-press menu, and on Android 11+ be Device controls buttons that show when a background script is done
11. Your AntiGem files now show up in Android's file picker and Files app, so other apps can open and save them. The Ubuntu chroot's home folder shows up too. Turn it on or off in Settings → Files in other apps
12. Added Settings → Troubleshoot: check the bridge, agents, ports and logs, and share a report
13. Added Settings → Pets: Gemmy now has 7 friends: Kitsu the nine-tailed fox, Frost the polar bear cub, Beep the robot, Mochi the cat, Cinder the baby dragon, Mist the ghost and Lotl the axolotl. Each has its own reactions, a signature move and a favourite treat
14. Added the Discord theme: Discord's dark look with deep greys and a blurple accent. It's now the default dark theme, followed by Obsidian and Midnight Aurora (a dark theme you already picked stays)
15. Added Settings → Language: make your own language for the app, edit its texts, and import, export or share language files. Switching languages changes the app at once, no restart
16. Added Get more languages in Settings → Language: download languages made by people who use AntiGem from the AntiGem Languages repository on GitHub. They show who made them and get updates right in the app. The app itself now ships only English
17. Downloaded languages can't be edited, so an update never overwrites your changes: duplicate one to change it
18. Name & details of your own language lists everyone who made it (with GitHub usernames), plus a description and a variant like Formal
19. Added Send to the community in a language's ⋮ menu: share a language you made so everyone can download it
20. AI agents can translate the app for you with the new Language MCP server (in each agent's MCP settings), and list and download community languages; you watch the app change while they work
21. Added a sessions drawer to the terminal, like Termux: swipe right from the left edge to switch, rename or close sessions (each has Rename and Close buttons), show the keyboard, start a new session or open terminal settings. With gesture navigation, choose where on the left edge the swipe works (top, middle or bottom)
22. The terminal's floating session pill is now off by default (turn it on in Settings → Terminal)
23. Terminal: change the extra keys above the keyboard (more rows, any keys, a ☰ key for the sessions menu, swipe-up keys, macros) and the CTRL shortcuts for sessions in Settings → Terminal → Extra keys and shortcuts. Your Termux settings can be imported
24. Swipe the terminal's extra-keys bar sideways for a text box where any keyboard works fully (Bangla/Japanese drafts, suggestions, voice typing)
25. The terminal keyboard now shows its toolbar and clipboard. For keyboards that misbehave there, turn on Character-Based Input in Settings → Terminal
26. Pasting into the terminal from the keyboard is now one quick paste instead of typing every character, and pasted lines aren't run one by one
27. Renaming a tmux session also renames its tmux window, so the name stays after reconnecting
28. With the Termux-style terminal icon, Recents now shows the terminal with the Termux icon and name
29. Fixed words lost when typing in the terminal with phonetic or Japanese keyboards, Bangla/Hindi marks shown as <09cd> in zsh, and fast typing getting scrambled in SSH/tmux terminals
30. Fixed the terminal keyboard sometimes not opening on tap (quick double taps, older Android); the sessions drawer also has a button to show it
31. Fixed SSH terminals skipping the server's host key check and your saved SSH key when opening or closing remote tmux windows
32. Fixed termux-tts-speak staying silent on its first text
33. Fixed crashes when the terminal starts on Android 8 and when opening a new terminal session
34. Added on/off switches for each skill, MCP server and plugin of Antigravity, Claude Code, Codex and OpenCode: turn one off without removing it
35. Antigravity: when a model's weekly limit is used up, the chat shows "7d 0%" instead of the 5-hour share, which could still read 100% while the model can't run
36. Added a Switch account button for Antigravity in the accounts dialog (tap your profile): save, switch, add or delete accounts without opening Settings
37. Antigravity subagent chats now sit under the chat that started them, and opening a chat no longer unfolds its subagents
38. Claude Code subagents can now be renamed, deleted and exported too
39. Antigravity cloud agents: fixed attachments (files up to 20 MB) and the chat list
40. Added provider chips to the Claude Code and OpenCode model pickers, to find a provider's models in one tap
41. "Clauding" now shows only in Claude Code chats while the agent works
42. Signing out of Antigravity, Claude Code or Codex now asks you to confirm first
43. Jarvis: approve a command by voice ("yes, run it"), see everything Jarvis approved for you, and it asks before switching Claude Code to a mode that asks you less
44. Fixed Claude Code sometimes losing the last reply or error line at the end of a turn
45. Fixed exporting and sharing OpenCode chats from the chat list ("conversation not found")
46. Fixed undoing the first message of an Antigravity chat leaving the input box empty, and attachments going missing when editing an Antigravity message
47. Fixed Antigravity sometimes failing to start with "text file busy"
48. Fixed huge agent error messages crashing the chat
49. Web pages in chat can now be sites made of several files (HTML, CSS, JS) or a page saved on the phone, and the new /playground command makes live HTML/CSS/JS pages
50. Long chats full of images use much less memory: pictures and voice notes are kept as files instead of in memory
51. Chats open faster and stay smooth: the message list is built in the background, scrolling no longer redraws the whole screen, and home-screen widgets no longer slow the chat while an agent is answering
52. The chat keeps following the agent when it asks for approval
53. Fixed voice messages in chat sometimes playing the wrong recording
54. The IDE can show Markdown files as a formatted preview and preview HTML files, and a path bar shows the open file's full path with its folders
55. Added Go to Line in the IDE's editor menu
56. The IDE's file tree now reads a folder only when you open it, so big projects open fast and use much less memory, and it updates by itself while the sidebar is open: new, deleted and renamed files show up within a few seconds
57. Fixed the phone freezing when opening a very big file in the IDE. Files too big for it (text over 5 MB, pictures over 15 MB) are refused before anything is downloaded, with a Share button to open them in another app
58. The IDE now asks before opening a file that isn't text, before downloading it
59. The file open in the IDE now reloads only when it changed on disk, instead of being downloaded again every few seconds
60. Tapping another file while one is still opening in the IDE now cancels the first one, and the file being opened shows a spinner
61. Saving a file in the IDE now keeps its permissions (scripts stay executable), and moving a folder into its parent folder no longer deletes it
62. Loading spinners in the IDE's file tree and when opening the terminal now show only when loading is actually slow, instead of flashing every time
63. Fixed a strip of a different color next to the IDE's sidebar and behind the status bar
64. Fixed Notes not scrolling to the cursor when you move it with the keyboard's arrow keys (Gboard, Ridmik), and note text no longer hides behind the keyboard
65. AntiGem now checks free storage before installing the Linux environment, Android dev tools, REA, the desktop or an app update, and tells you how much to free up instead of failing halfway
66. Running out of storage during an install now says so clearly, and the half-finished install is removed so it doesn't keep the phone full
67. Fixed AntiGem crashing when the phone's storage is full
68. Commands and scripts now show a clear message when the local environment isn't installed yet, instead of failing
69. More security: plugins ask before every install and update, other apps can no longer make AntiGem open its private files, and home-screen shortcuts and widgets are signed (Settings → Home screen → Link key)
70. Plugins in /sdcard/antiGem/extensions no longer load, because any app could put code there: install them again in Settings → Plugins
71. Backups without "include secrets" now leave out SSH keys, API keys, logins and shell histories, and crash reports hide paths, addresses and tokens before you see or send them
72. Added a Phone tools key in Settings → Where agents run: make a new key if you think yours leaked. On servers, the bridge token no longer shows in the process list
73. Wireless debugging that AntiGem turned on now turns itself off after 10 idle minutes, and a changed SSH host key now shows the new key's fingerprint
74. Better TalkBack and keyboard support across the app: labelled buttons and keys, show/hide password buttons, and hidden pages are no longer read out
75. TalkBack in chat: it says when a reply is finished, when the agent needs your approval or asks a question; your prompts are headings so you can jump between them; scrolling up stops following the agent; numbered and checklist items are read as one item each; choices and tabs say which one is selected; sign-in, setup and more screens read clearly
76. Better Android 7 support: Java file features missing on Android 7 now come with the app
77. Fixed the app icon on Android 7: it showed as a big dark square, now it's a rounded icon the same size as other apps
78. Fixed connection (SSL) errors and a crash on Android 7 and 7.1
79. Fixed the app showing its bridge offline on mobile data with a carrier proxy
80. Fixed a crash when changing the app's language while an agent was working
81. Fixed crashes when coming back to the app, in app previews, in the chat list when the same chat showed up twice, in half-open bottom sheets, and when dragging something onto a page in the browser
82. Settings: removed the On/Off badges next to switches (the switch already shows it), and long names no longer push the switch off the screen
83. Beta updates now turn off by themselves once the next stable version is installed; turn them on again in Settings → Updates

## 2.0.5-beta.11 (beta) · 2026-11-28

1. Home-screen scripts, like Termux:Widget: run your ~/.shortcuts scripts from the Scripts widget, a home-screen icon or "AntiGem script" in your launcher's widget list (Settings → Home screen). Scripts can stay in ~/scripts through a link, get their own icons from ~/.shortcuts/icons, and work in the Ubuntu chroot too
2. Scripts can also go in the AntiGem icon's long-press menu, and on Android 11+ be Device controls buttons that show when a background script is done
3. Terminal: change the extra keys above the keyboard (more rows, any keys, a ☰ key for the sessions menu, swipe-up keys, macros) and the CTRL shortcuts for sessions in Settings → Terminal → Extra keys and shortcuts. Your Termux settings can be imported
4. Beta updates now turn off by themselves once the next stable version is installed; turn them on again in Settings → Updates
5. Fixed the home-screen widgets all turning into the Chats widget after a while
6. The Scripts widget shows long script names in full when it's narrow
7. Antigravity cloud agents: fixed attachments (files up to 20 MB) and the chat list
8. Fixed a crash on long press in Private Space, and a crash when dragging something onto a page in the browser

## 2.0.5-beta.10 (beta) · 2026-11-27

1. Added Private Space: an encrypted page for passwords, API keys, 2FA codes and private notes that AI agents can't read. Open it with a master password, fingerprint or PIN, and make encrypted backups
2. Added Settings → Troubleshoot: check the bridge, agents, ports and logs, and share a report
3. IDE: preview HTML files, and a path bar shows the open file's full path with its folders
4. Added provider chips to the Claude Code and OpenCode model pickers, to find a provider's models in one tap
5. Your community language now gets updates right in the app
6. The page overview remembers where you scrolled (turn it off in Settings → Appearance)
7. TalkBack: scrolling up in a chat now stops it from following the agent, and numbered and checklist items in replies are read as one item each
8. Fixed a crash when coming back to the app, and attachments going missing when editing an Antigravity message
9. Fixed the app showing its bridge offline on mobile data with a carrier proxy, and Antigravity sometimes failing to start with "text file busy"
10. The chat keeps following the agent when it asks for approval

## 2.0.5-beta.9 (beta) · 2026-11-27

1. Fixed a crash when opening a new terminal session
2. Fixed a crash in the chat list when the same chat showed up twice
3. Fixed a crash in half-open bottom sheets

## 2.0.5-beta.8 (beta) · 2026-11-26

1. More TalkBack support: the chat says when a reply is finished, when the agent needs your approval or asks a question; your prompts are headings so you can jump between them; choices and tabs say which one is selected; sign-in, setup and more screens read clearly
2. Fixed the app running out of memory: the chat home-screen widget is removed for now. It isn't needed much right now; it could be fixed, but we decided to remove it

## 2.0.5-beta.7 (beta) · 2026-11-26

1. Antigravity: when a model's weekly limit is used up, the chat shows "7d 0%" instead of the 5-hour share, which could still read 100% while the model can't run
2. Added a Switch account button for Antigravity in the accounts dialog (tap your profile): save, switch, add or delete accounts without opening Settings
3. Long chats full of images use much less memory: pictures and voice notes are kept as files instead of in memory
4. Chats open faster and stay smooth: the message list is built in the background, scrolling no longer redraws the whole screen, and home-screen widgets no longer slow the chat while an agent is answering
5. "Clauding" now shows only in Claude Code chats while the agent works
6. Better TalkBack and keyboard support across the app: labelled buttons and keys, show/hide password buttons, and hidden pages are no longer read out
7. Added Go to Line in the IDE's editor menu
8. Fixed a crash in app previews
9. Fixed first message undo causing empty in input box for agy
10. Added rename,delete and export of claude code subagents too

## 2.0.5-beta.6 (beta) · 2026-11-25

1. Added Settings → Pets: Gemmy now has 7 friends: Kitsu the nine-tailed fox, Frost the polar bear cub, Beep the robot, Mochi the cat, Cinder the baby dragon, Mist the ghost and Lotl the axolotl. Each has its own reactions, a signature move and a favourite treat
2. Added on/off switches for each skill, MCP server and plugin of Antigravity, Claude Code, Codex and OpenCode: turn one off without removing it
3. Web pages in chat can now be sites made of several files (HTML, CSS, JS) or a page saved on the phone, and the new /playground command makes live HTML/CSS/JS pages
4. The IDE can show Markdown files as a formatted preview, and switch back to editing the source
5. More security: plugins ask before every install and update, other apps can no longer make AntiGem open its private files, and home-screen shortcuts and widgets are signed (Settings → Home screen → Link key)
6. Plugins in /sdcard/antiGem/extensions no longer load, because any app could put code there: install them again in Settings → Plugins
7. Jarvis: approve a command by voice ("yes, run it"), see everything Jarvis approved for you, and it asks before switching Claude Code to a mode that asks you less
8. Backups without "include secrets" now leave out SSH keys, API keys, logins and shell histories, and crash reports hide paths, addresses and tokens before you see or send them
9. Added a Phone tools key in Settings → Where agents run: make a new key if you think yours leaked. On servers, the bridge token no longer shows in the process list
10. Wireless debugging that AntiGem turned on now turns itself off after 10 idle minutes, and a changed SSH host key now shows the new key's fingerprint
11. Fixed connection (SSL) errors and a crash on Android 7 and 7.1
12. Fixed a crash when changing the app's language while an agent was working
13. Fixed exporting and sharing OpenCode chats from the chat list ("conversation not found")
14. Fixed Claude Code sometimes losing the last reply or error line at the end of a turn
15. Saving a file in the IDE now keeps its permissions (scripts stay executable), and moving a folder into its parent folder no longer deletes it
16. Antigravity subagent chats now sit under the chat that started them, and opening a chat no longer unfolds its subagents
17. Fixed termux-tts-speak staying silent on its first text, and voice messages in chat sometimes playing the wrong recording

## 2.0.5-beta.5 (beta) · 2026-11-25

1. Added Get more languages in Settings → Language: download languages made by people who use AntiGem from the new AntiGem Languages repository on GitHub. The app itself now ships only English
2. Downloaded languages show who made them, and show Update when their translation gets better. They can't be edited, so an update never overwrites your changes: duplicate one to change it
3. Name & details of your own language now lists everyone who made it (with GitHub usernames), plus a description and a variant like Formal
4. Added Send to the community in a language's ⋮ menu: share a language you made so everyone can download it
5. AI agents can list and download community languages through the Language MCP server
6. Fixed SSH terminals skipping the server's host key check and your saved SSH key when opening or closing remote tmux windows

## 2.0.5-beta.4 (beta) · 2026-11-24

1. Added Settings → Language: make your own language for the app, edit its texts, and import, export or share language files. Switching languages changes the app at once, no restart
2. AI agents can translate the app for you with the new Language MCP server (in each agent's MCP settings); you watch the app change while they work
3. Signing out of Antigravity, Claude Code or Codex now asks you to confirm first
4. Fixed a crash when the terminal starts on Android 8
5. fix: stop huge agent error messages from crashing the chat (cap error card text, escape AGY error JSON)

## 2.0.5-beta.3 (beta) · 2026-11-24

1. Added the Discord theme: Discord's dark look with deep greys and a blurple accent. It's now the default dark theme, followed by Obsidian and Midnight Aurora (a dark theme you already picked stays)
2. Each session in the terminal's sessions drawer now has Rename and Close buttons, no long press needed
3. With the Termux-style terminal icon, Recents now shows the terminal with the Termux icon and name
4. Loading spinners in the IDE's file tree and when opening the terminal now show only when loading is actually slow, instead of flashing every time
5. Fixed a strip of a different color next to the IDE's sidebar and behind the status bar
6. Settings: removed the On/Off badges next to switches (the switch already shows it), and long names no longer push the switch off the screen

## 2.0.5-beta.2 (beta) · 2026-11-24

1. Added home screen widgets: Chats (your newest chats), Quick actions, One chat, and Scripts (runs your ~/.shortcuts scripts, like Termux:Widget)
2. Put any chat on your home screen as its own icon: ⋮ on a chat in the sidebar → Add to home screen, or long-press the chat's title. Browser pages, pages of the app and scripts can get an icon too
3. Long-press AntiGem's app icon to jump straight into your recent chats
4. Added Settings → Home screen: add widgets and icons, widget colors (AntiGem theme or wallpaper), background opacity, and an option to hide chat names
5. Your AntiGem files now show up in Android's file picker and Files app, so other apps can open and save them. The Ubuntu chroot's home folder shows up too. Turn it on or off in Settings → Files in other apps
6. AntiGem now checks free storage before installing the Linux environment, Android dev tools, REA, the desktop or an app update, and tells you how much to free up instead of failing halfway
7. Running out of storage during an install now says so clearly, and the half-finished install is removed so it doesn't keep the phone full
8. Fixed AntiGem crashing when the phone's storage is full
9. Commands and scripts now show a clear message when the local environment isn't installed yet, instead of failing
10. Better Android 7 support: Java file features missing on Android 7 now come with the app
11. Fixed the app icon on Android 7: it showed as a big dark square, now it's a rounded icon the same size as other apps
12. The IDE's file tree now reads a folder only when you open it, so big projects open fast and use much less memory
13. The IDE's file tree now updates by itself while the sidebar is open: new, deleted and renamed files show up within a few seconds
14. Fixed the phone freezing when opening a very big file in the IDE. Files too big for it (text over 5 MB, pictures over 15 MB) are refused before anything is downloaded, with a Share button to open them in another app
15. The IDE now asks before opening a file that isn't text, before downloading it
16. The file open in the IDE now reloads only when it changed on disk, instead of being downloaded again every few seconds
17. Tapping another file while one is still opening in the IDE now cancels the first one, and the file being opened shows a spinner
18. The floating switcher's pill now shows a ripple when you press it

## 2.0.5-beta.1 (beta) · 2026-11-24

1. Added the page overview: every page (Chat, IDE, Terminal, Browser, Notes, Files) as a card showing how it looked when you left it and what it is doing now. Tap a card to open it, hold and drag to reorder
2. A tap on the floating switcher's pill now opens the page overview. In Settings → Appearance you can give the overview its own pill instead (the switcher keeps its icon panel) or turn it off
3. Page overview layouts: Large cards, Fit screen or List, switchable from its header or in Settings
4. Added size sliders for the floating switcher pill and the overview's pill
5. Choose the icon of the collapsed floating switcher in Settings → Appearance (it no longer shows an arrow that looked like the chat's jump button)
6. With the keyboard open, the floating switcher now stays above the chat's input bar instead of covering it
7. Added a sessions drawer to the terminal, like Termux: swipe right from the left edge to switch, rename or close sessions, show the keyboard, start a new session or open terminal settings
8. The terminal's floating session pill is now off by default (turn it on in Settings → Terminal). With gesture navigation, choose where on the left edge the drawer swipe works (top, middle or bottom)
9. The terminal keyboard now shows its toolbar and clipboard. For keyboards that misbehave there, turn on Character-Based Input in Settings → Terminal
10. Pasting into the terminal from the keyboard is now one quick paste instead of typing every character, and pasted lines aren't run one by one
11. Swipe the terminal's extra-keys bar sideways for a text box where any keyboard works fully (Bangla/Japanese drafts, suggestions, voice typing)
12. Renaming a tmux session also renames its tmux window, so the name stays after reconnecting
13. Fixed words lost when typing in the terminal with phonetic or Japanese keyboards
14. Fixed Bangla/Hindi marks shown as <09cd> in the terminal's zsh
15. Fixed the terminal keyboard sometimes not opening on tap (quick double taps, older Android)(added in sidebar of terminal for manual keyboard showing too)
16. Fixed fast typing getting scrambled in SSH/tmux terminals
17. Fixed Notes not scrolling to the cursor when you move it with the keyboard's arrow keys (Gboard, Ridmik), and note text no longer hides behind the keyboard

## 2.0.4 · 2026-11-28

1. Added Shizuku and root next to ADB: choose how agents reach your phone in Settings → ADB Connect. Agents use adb, Shizuku (rish) or root only when you ask
2. ADB Connect now reconnects a paired phone by itself when you open it or tap refresh
3. Fixed Antigravity sign-in: when your Google account isn't allowed, the app now shows why instead of waiting forever
4. Fixed OpenCode custom providers whose models didn't show up in the model list or in chat (newer OpenCode versions)
5. Redesigned OpenCode's custom provider editor: full screen, fast with hundreds of models, with search, filters and select all
6. Added Images, Reasoning and Tools switches for each model of an OpenCode custom provider; "Fetch from endpoint" fills them in from the endpoint, Ollama or models.dev
7. Added Effort and Thinking controls to OpenCode chats for models that support them, and a warning when you attach an image to a model that can't read images
8. Added a "Fold after" option for grouped agent steps: how many steps fold into one pill (2 by default)
9. Agent memory is now on by default; saving chats for agents to look up is now off by default
10. Added Settings → Updates: get beta updates, and choose how often AntiGem checks for updates in the background
11. Fixed the app not starting on Android 7 and 8
12. Back on the main chat screen now moves AntiGem to the background instead of closing it
13. Fixed a crash on the Claude Code and Codex Plugins pages when the same plugin was installed more than once
14. Added a Discord community link in Settings → About

## 2.0.4-beta.2 (beta) · 2026-11-23

1. Fixed OpenCode custom providers whose models didn't show up in the model list or in chat (newer OpenCode versions)
2. Added Images, Reasoning and Tools switches for each model of an OpenCode custom provider
3. "Fetch from endpoint" now detects which models read images, think or use tools (from the endpoint, Ollama or models.dev)
4. Redesigned the custom provider editor: full screen, fast with hundreds of models, with search, filters and select all
5. Added Effort and Thinking controls to OpenCode chats for models that support them
6. The chat now warns when you attach an image to an OpenCode model that can't read images
7. Fixed the app not starting on Android 7 and 8
8. Back on the main chat screen now moves AntiGem to the background instead of closing it

## 2.0.4-beta.1 (beta) · 2026-11-22

1. Added Shizuku and root access next to ADB: choose how agents reach your phone in Settings → ADB Connect
2. Agents now know about adb, Shizuku (rish) and root on your phone, and use them only when you ask
3. ADB Connect now reconnects a paired phone by itself when you open it or tap refresh
4. Fixed Antigravity sign-in: when your Google account isn't allowed, the app now shows why instead of waiting forever
5. Added a "Fold after" option for grouped agent steps: how many steps fold into one pill (2 by default)
6. Agent memory is now on by default; saving chats for agents to look up is now off by default
7. Added Settings → Updates: get beta updates, and choose how often AntiGem checks for updates in the background
8. Added a Discord community link in Settings → About

## 2.0.3 · 2026-11-23

1. Fixed crashing bugs
2. Added collapse/expand card for tool calls to make chat more readable
3. Added voice calling and jarvis outside the app using tiles,shortcuts to open

## 2.0.2 · 2026-11-21

1. Added chroot support for Linux environments.(rooted android)
2. Fixed notification causing app crash in android 7

## 2.0.1 · 2026-11-21

1. Added chroot support for Linux environments.(rooted android)

## 2.0.0 · 2026-11-19

1. New app package ai.antigem: AntiGem now runs its own Linux environment, the separate com.termux build is no longer needed
2. Added rootfs v2 (Nov 19) with a choice of GitHub or Hugging Face download, and a link to each page to download the zip by hand
3. Added on-the-fly rewriting of Termux packages for AntiGem, so pkg/apt installs work under the new package name
4. Added Skills and Plugins management for Codex, OpenCode and Claude: install, update and remove from GitHub
5. Added Setup with AI for skill and plugin repositories that cannot be added directly
6. Added project checkpoints: snapshot a project and restore it later
7. Added agent memory and chat history screens
8. Added STEM rendering: math, chemistry notation and figures in chat
9. Added m3u8 (HLS) video playback in chat
10. Added website analysis tools and browser connection settings in REA
11. Added crash screen with details to report the crash
12. Added GitHub issue templates for bugs, crashes, install problems, agents and feature requests
13. Fixed chat crashes when a web view renderer died, chat web views are now cached and reused
14. Improved file search and file tree speed, with symlink support
15. Improved mini app permissions: hidden folders handling and official app verification
16. Improved Android dev, REA and X11 desktop setup to work with the new package name
17. Improved chat context instructions for the agents
18. Improved anonymous install and update counting, session tracking is off

## 2.0.0 · 2026-11-18

1. Testing to work antigem without termux package name

## 1.2.0 · 2026-11-12

1. Added support for uploading image in chat using camera
2. Added antigem mini app support to create app and install inside antigem or share to other(in beta state)

## 1.1.8 · 2026-11-11

1. Added Connect to PC: use the agents running in AntiGem for VS Code on your PC from your phone, with the same chats live on both. Pair once in Settings → Connect to PC (pick the PC from Nearby PCs and type the 6-digit code VS Code shows), then switch between your PCs and this phone from the new PC button in the side bar
2. Added folder tabs in Files: open several folders side by side and copy between them (always on with a PC or server, turn them on with the new tabs button otherwise)
3. Claude Code subagents are listed under their chat in the side bar and open read-only; the agents chip in the Claude strip shows how many run and lists them as a tree, nested ones under the agent that started them. OpenCode child sessions and Codex spawned agents nest under their chat too
4. Fixed answered question cards: Claude Code no longer repeats every question in each answer, and OpenCode now shows each question with its own answer
5. Fixed OpenCode questions (single-choice options were missing, question and header were swapped, the card repeated in every reply). Custom providers now select all fetched models by default, with Select all / Select none
6. File links written relative to the project (like src/Main.kt) are now clickable; [text](photo.png) stays a link and only ![...](...) shows an image or video player. Open with: images open in the built-in viewer, and Share is last for every file
7. Fixed: images and subagents of chats on a PC or server now load, the terminal uses the phone when the PC does not allow a shell, "Go there" after saving a shared file no longer loads forever, and the side bar no longer opens by itself after a full-screen video
8. Jarvis can now set the effort when it starts Claude Code or Codex tasks and new chats

## 1.1.7 · 2026-11-11

1. Improved browser mcp connection stability and performance.

## 1.1.6 · 2026-11-10

1. Fixed file upload: files from your phone are now streamed to the agent's machine with progress (big files no longer have to fit in memory), big photos are shrunk first, and the new "From Files" option attaches any file of any size without copying it
2. Added Antigravity cloud agents: run Antigravity chats on a Google cloud machine with your GitHub repos, and preview the apps they serve (off by default, enable it in Settings → Antigravity → Cloud agents) (and wont work with free pro account may be)
3. Added an error log for Antigravity voice calls: when a call fails, tap Details to see the full error and what the Antigravity server logged, then copy it or send a screenshot

## 1.1.5 · 2026-11-09

1. Antigravity live call feature added(with all different voice etc same like in gemini app voice call)
2. Added 32 bit .so for at least install the app for 32 bit phone(to run in server mode only)

## 1.1.4 · 2026-11-09

1. New agent: Codex — chat, settings, MCP servers, accounts, and works with Jarvis
2. REA (Reverse Engineering Anything): reverse engineer APKs, Flutter, React Native and native code with any agent
3. Android Development: build Kotlin/Compose, Flutter and React Native apps on the phone itself (com.termux build)
4. Global context: tell every agent about the app and add your own notes, for the first message or every message
5. Rewritten video player and better opening of file links in chat
6. Archive support for chats
7. Settings: Themes and Appearance are now separate sections
8. Some bugs fixes that you never noticed.

## 1.1.3 · 2026-11-09

1. New app icon and animated splash screen
2. Jarvis: update and fix more to work without voice for performing complex long term coding tasks
3. Fix Claude quota groups and antigravity fable usage limits  in the model selector
4. Rename AGY conversations; the selected AGY model is now remembered
5. Bug fixes in agy chat if model is running and coming from other chat it show not running for few seconds
6. Rename of conversation list support in all three models
7. Some bugs fixes that you never noticed.

## 1.1.2 · 2026-11-08

1. Fix the bug that show all agents name in sidebar

## 1.1.1 · 2026-11-07

1. Added support for OpenCode
2. 200+ third party api provider support using opencode
3. Fix to show argon proper usage limit(Not sure if it work though)

## 1.1.0 · 2026-11-07

1. Added Jarvis: hands-free voice control of the whole app, with tasks, voice approvals and a wake phrase
2. Added Server mode: run the agents on your own server (VPS/PC) and use AntiGem as the app for it
3. Added X11 Desktop: run a Linux desktop (XFCE or LXQt) and GUI apps with Termux:X11 (Shared UID build)
4. Added github integration: clone, pull, push and manage your repositories from the app
5. Added Termux Support in Settings: Termux:API and X11 Desktop in one place
6. Added a theme gallery and a quick theme picker in the sidebar
7. Added better file explorer with a new file picker and a new file viewer
8. Added a What's new page with the changes of every version (Settings → About & Info)
9. Bugs fixed related to chat
10. And redesigned the app to be more user-friendly and intuitive

## 1.0.19 · 2026-11-04

1. Added notes and todos in the app(see in floating one) and its mcp
2. Fix bug of copying on expand of code causing crash
3. Added video better preview support

## 1.0.18 · 2026-11-01

1. Added android automation support(MCP) in settings/utilities to let model control the phone
2. Added adb connect and pairing support in settings/utilities
3. WebView Extensions are now called Custom AntiGem Plugins
4. Plugins can include skills (guides that teach the model how to use the plugin's tools); a plugin can also be skills only
5. New /plu: slash command in chat to point the model at a plugin or one of its skills
6. New Settings → Slash Commands: create your own / commands, plus a built-in /custom_plugin that helps you create a plugin
7. Plugin repositories: add a GitHub repository to browse, install and update its plugins; includes a guide to host your own
8. Plugins now show their icon and version, and updates show the installed and new version
9. Installing a plugin that is already installed asks whether to update it or install it as a separate copy
10. Remove a plugin, or download it as a ZIP to share
11. Download the Plugin SDK as a ZIP to build plugins on your PC

## 1.0.17 · 2026-10-31

1. Added google account verification for login option(it detect accouunt need verificaton after that user will figure out and login again once verified)

## 1.0.16 · 2026-10-31

1. Fixing google sign in issue in some phone(might still not work though)
2. Fixed padding issue in ide in phone with no gesture navigation
3. Fixed show more/show less not working in chat for messages

## 1.0.15 · 2026-10-28

1. Added real browser user agent for inbuilt webview browser to avoid issue related to google sign in.(Not sure if it works)
2. Added CUSTOM API KEY support for claude agent(check in settings for claude in app)
3. Added support for git clone passing repo(in new chat in choosing project)
4. Fixed analytics initialization causing to show many repeated users

## 1.0.14 · 2026-10-25

1. Add GNU V3 license to the project
2. Add analytics to the project

## 1.0.13 · 2026-10-20

1. Fix lag in scroll for videos

## 1.0.12 · 2026-10-19

1. Added support for browser extensions(Not chrome extensions), it has it own apis for mcp to create by user

## 1.0.11 · 2026-10-18

1. Improve google flow more faster for batch

## 1.0.10 · 2026-10-18

1. Improve google flow mcp faster so that adding references wont need reload
2. Seperated the mcp into terminal,browser and google_flow instead of single mcp

## 1.0.9 · 2026-10-10

1. Added google flow video generation mcp
2. Added claude animation on chat(can be disabled in settings)
3. Add claude integration(beta)
4. Few bug fixes and performance improvements
5. UI improvements
6. Fix little bugs in browser
7. Added support for ubunutu proot in standard build(apk not provided though)
8. Added curly divider for date in chat

## 1.0.8 · 2026-10-05

1. Added chat sharing to share open and chat in another phone
2. Fix minor issues

## 1.0.7 · 2026-10-05

1. Added chat sharing to share open and chat in another phone
2. Fix minor issues

## 1.0.6 · 2026-10-03

1. Almost finalilzed all the stuff

## 1.0.5 · 2026-10-01

1. Improved security

## 1.0.4 · 2026-10-01

1. Improved security

## 1.0.3 · 2026-10-01

1. Fix update system and testing github workflow to do release

## 1.0.2 · 2026-10-01

1. Initial release with centralized versioning system
2. Support for com.antigem and com.termux packages
3. In-app seamless auto-updater with live download progress

## 1.0.1 · 2026-09-30

1. Initial release with centralized versioning system
2. Support for com.antigem and com.termux packages
3. In-app seamless auto-updater with live download progress

## 1.0.0 · 2026-09-30

1. Initial release with centralized versioning system
2. Support for com.antigem and com.termux packages
3. In-app seamless auto-updater with live download progress
