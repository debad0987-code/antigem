# Phase 5 · Taller glass composer and footer

[Plan](README.md) · [Previous · Messages](04-messages.md) · [Next · Sidebar](06-sidebar.md)

**Goal.** Keep the room to type that AntiGem has today. Match Eta’s material, typography, icon weight and motion around it. The model stays within thumb reach. A long draft or queue must never cover the latest answer or hide Stop.

Compare [AgentChatInputBar](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentChatInputBar.kt), [AgentChatBody](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentChatBody.kt), [AgentChatFileAttachments](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentChatFileAttachments.kt), [AgentChatQueueStrip](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentChatQueueStrip.kt) and [AgentModelPicker](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/AgentModelPicker.kt). Start in [ChatInputBar](../../app/src/main/java/ai/antigem/ui/components/ChatInputBar.kt) and its parent [ChatScreen](../../app/src/main/java/ai/antigem/ui/chat/ChatScreen.kt).

## 1. Build the footer from the outside in

1. Replace the opaque full-width footer paint with Eta’s vertical fade. From the top to the bottom, use transparent at 0%, chat surface at 86% opacity at 26%, 98% opacity at 55% and fully opaque at 100%. Let the glass input sample the underlying chat directly, before drawing the gradient. A solid band across the top of this area is a defect.
2. Center the footer in the same 820 dp maximum column as the feed. Use 14 dp horizontal and top padding, 10 dp bottom padding, plus the safe bottom allowance. Follow Eta’s floating inset calculation for curved corners. Consume keyboard and navigation overlap once in the [chat frame](03-chat-frame.md). Recompute when a queue, expanded editor or transcription banner changes height.
3. Keep the agent sliders button beside **+**. Binary toggles stay on the main menu. Tapping mode, permissions, approvals or effort replaces the menu with a label-only list at the same anchor. Mark the selection and offer Back. Keep disabled reasons, confirmation dialogs and detailed views for actions such as context and local model configuration. Keep new-chat agent selection, Teams and Jarvis actions, cloud project controls, call pill, account notices and read-only states above the editor as applicable. Omit space for absent rows.
4. Place the [queue](../../app/src/main/java/ai/antigem/ui/components/QueuedMessagesCard.kt) directly above the capsule. Use the same alignment as the capsule, a small gap and a short expansion from the bottom. Keep send-now and delete tied to the queued item ID. Bound tall lists so they scroll independently before the editor becomes unusable.

## 2. Reproduce Eta’s input surface

| Part | Target |
| --- | --- |
| Outer shape | `GlassShape(24.dp)`, clipped once, external shadow allowed to extend |
| Live paint | `GlassDefaults.style(isDark)`, `GlassMaterials.puredThinGlass(isDark)`, SmallLight or SmallDark edge stroke, Regular shadow |
| Basic paint | `surfaceContainer` with 0.5 dp outline at 50% opacity. Use `#F5F6F8` when light surface and container coincide. |
| Interior | 10 dp horizontal and 8 dp vertical padding. Editor inset 6 dp horizontal and 5 dp vertical. |
| Type | Hint and text share 16/22 sp, aligned center, no trim. Cursor uses primary. Hint uses summary ink. |
| Action row | Keep AntiGem’s 48 dp minimum row. Eta’s action visual boxes are 40 dp, glyphs 24 dp and primary circle 32 dp. |

**Intentional height difference.** Measure the existing AntiGem capsule as specified in Phase 0. At the same width and scale, use the larger of its one-line height and the new content’s natural height. Apply the extra space to the editor region, keeping the action row at the bottom. Start with Eta’s 36 dp minimum text area. Keep that minimum separate from queue, agent strips, attachment previews and system insets. Never enlarge the font to fill space or lock the entire capsule to a fixed height.

## 3. Keep editing native

1. Preserve the existing `TextFieldState`, focus requester, draft key and draft handoff. Keep a single editor mounted through blur and color changes. Typing and selection should not wait for the whole chat to recompose.
2. Reserve the top-right expand slot as soon as the third line appears. Grow naturally through six lines, then scroll inside the field. Expanded mode uses the available height with the actions pinned. Preserve the cursor, selection, keyboard composition and the previous feed anchor on collapse.
3. Keep rich paste, file drops, image keyboard input, multiline text, mentions, path suggestions and [slash commands](../../app/src/main/java/ai/antigem/ui/chat/SlashCommandOverlay.kt). Anchor suggestions to the measured composer top and current project. Slash commands use the full safe height above the input capsule, covering the chat header and new-chat agent picker. File suggestions retain the smaller clear area. Close the topmost suggestion first on Back. Avoid mixing a command from one project into another.
4. Preserve removable thumbnails, file labels, upload percentages, progress, errors, retries and audio previews. Animate insertions with a non-bouncy spring. Give previews stable attachment keys. Keep the send guard active until required work completes.
5. On narrow phones, remove decorative icons first. Ellipsize the visible model label with its full name in semantics. Let secondary controls use a compact overflow if necessary. Keep the editor, current mode, send and stop reachable with large text and TalkBack.

## 4. Choose the right interaction for each control

| Press | Presentation | AntiGem behavior to preserve |
| --- | --- | --- |
| Compact new-chat agent picker | Centered dropdown anchored to the selected agent | Status, selection, hold and slide, Teams, Jarvis and the optional full badge row |
| Prompts and context | Anchored glass dropdown from sliders or the prompt counter | Current prompt, timestamps, previous and next navigation, token breakdowns, model limits, refresh and compaction confirmation |
| Plus | Anchored transform popup for short choices, sheet for a long list | Use the existing [attachment picker](../../app/src/main/java/ai/antigem/ui/components/AttachmentSelectorBottomSheet.kt), supported sources, permissions and workspace |
| Model, including short lists | One searchable glass dropdown from the composer label. Center it horizontally at 90% of the safe width. Limit height to 50% of the window and 75% of the space visible above the keyboard. Keep the 480 × 620 dp cap. | [Model groups and search](../../app/src/main/java/ai/antigem/ui/models/ModelSelectorBottomSheet.kt), provider filters, selected model, remaining usage, weekly labels and reset times |
| Thinking with exactly Off and one other choice | Toggle directly with one light tick | Existing supported values and persistence |
| More effort choices | Replace the sliders menu with the choice list and a Back arrow | Current selection, agent limits and disabled reasons |
| Voice, dictation or call | Keep distinct actions with clear recording state | Only modes supported by the active agent, including text transcription |

**User update, 2026-12-16.** Open search and usage in one tap. Keep the search field pinned and preserve the open keyboard. Use shorter panels for small lists. Position the selected model near the top when possible. Keep provider and usage rows above results when space allows and let them scroll on short screens. Show only limits reported by the provider. Thinking, effort and quota preferences belong in sliders. Keep account and local model management in Settings. Restore a previously focused draft on dismissal.

## 5. Verify every action state

- **Empty draft.** Show the enabled voice action or an inactive send button. Distinguish dictation, voice-note recording and live call. Keep existing permission prompts.
- **Text or attachment ready.** Use the normal send action. Check account, connectivity, upload and agent state. A failed attempt keeps the draft and gives the actual reason. Clear only after the existing handler consumes it.
- **Agent running.** Preserve AntiGem’s separate Stop and queue behavior. When both are available, display both with clear spacing and separate accessible names. Keep warning colors for actions that change ongoing work. A transition must not change which command a tap sends.
- **Recording and transcribing.** Keep timer, waveform, pause, resume, cancel and send. Use a primary rim for active voice and an error rim for cancellation. Eta animates border width from 0.5 to 1 dp over 160 ms, color over 180 ms and hint color over 150 ms. Keep the original draft on cancel.
- **Action changes.** For the primary glyph use Eta’s 0.72-to-1 scale over 160 ms with 130 ms fade-in. Exit over 110 ms with 90 ms fade-out. Disable outgoing targets immediately. Honor reduced motion.

**Exit check.** At one line, compare the measured editor height with the saved AntiGem baseline and the text baseline with Eta. Type three, six and twenty lines. Rotate while expanded, paste an image, change model, record and cancel, send while offline, then reconnect and queue a message during streaming. Verify the live answer, selections and draft survive all transitions.

[Next · Sidebar →](06-sidebar.md)
