# Phase 4 · Inside the conversation

[Plan](README.md) · [Previous · Chat frame](03-chat-frame.md) · [Next · Composer](05-composer.md)

**Goal.** Read a long coding answer as one document. Distinguish the user’s prompt, the agent’s work, the answer and its actions without a stack of competing cards. Keep text sharp while the controls above it use glass.

Eta references — [ChatMessageItem](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/ChatMessageItem.kt), [MarkdownStyle](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/markdown/MarkdownStyle.kt), [MarkdownContent](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/markdown/MarkdownContent.kt), [SmoothTextReveal](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/markdown/SmoothTextReveal.kt), [AgentWorkProcess](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentWorkProcess.kt) and [AgentToolActivity](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentToolActivity.kt).

## 1. Keep the rendering pipeline intact

1. Map [ChatFeedCache](../../app/src/main/java/ai/antigem/ui/chat/ChatFeedCache.kt)’s existing keyed rows to the table below. Keep `LazyColumn` item keys and content types, [FeedWindow](../../app/src/main/java/ai/antigem/ui/chat/FeedWindow.kt), [ChatTails](../../app/src/main/java/ai/antigem/ui/chat/ChatTails.kt), background parsing, retained outputs and trimmed history. Apply style at render time. Theme changes must not trigger a full conversation parse.
2. Share one set of [text styles](01-appearance.md) across streaming, restored and completed rows. In [MarkdownContent](../../app/src/main/java/ai/antigem/ui/components/MarkdownContent.kt), audit cached attributed text for theme, scale and font changes. Invalidate affected style and layout caches without invalidating unchanged parsed blocks.
3. In [MessageBubble](../../app/src/main/java/ai/antigem/ui/components/MessageBubble.kt) and the separate block renderers, apply outer margins once per logical message. Use the existing first and last block flags. A 12-paragraph reply should have one top gap, 11 paragraph gaps and one action row.

| Feed item | Presentation and behavior |
| --- | --- |
| `OlderLoader`, `Divider` | Quiet centered labels and progress. Preserve retry, boundary key and history position. |
| `User` | End-aligned compact bubble. Group attachments and references with their prompt. |
| `AssistantThinking`, `StepGroup` | Muted work heading and expandable steps with stable manual state. |
| `AssistantTyping` | Small working indicator until real content arrives. Keep existing state and announcement logic. |
| `StreamingMessage`, `AssistantBlock` | One open column. Use identical widths, styles, code and table renderers. |
| `AssistantFooter` | One compact action row with actual usage and supported actions. |
| `Summary` | Center a compact marker in the transcript. Show progress and any queued prompt while running. Expand the finished marker in place for the summary and its available actions. Preserve checkpoint captions and edit eligibility. |
| `JarvisEvent`, `VoiceCall` | Compact event or call row. Open the live call or correct transcript. |

## 2. Draw the prompt and answer

- **Prompt.** Use 20 dp horizontal outer margins, 16 dp above and 6 dp below. Cap the bubble at the available width or 316 dp, increasing to 520 dp on Eta’s wide layout (600 dp and above). Fill with `surfaceContainerHigh`. Round both top corners and bottom-start to 22 dp, bottom-end to 4 dp. Pad text 16 dp horizontally and 10.5 dp vertically. Use 16/23 sp. Preserve newlines. Use a 1 dp primary outline when editing.
- **Attachments.** Keep the 6 dp group gap. Render image grids, documents, audio and references with their real previews, progress and open handlers. An attachment-only post needs no empty text bubble. Keep links selectable and distinguish visible labels from the full payload.
- **Prompt actions.** Offer the applicable copy, edit, retry or delete actions near the bubble. Coordinate long press with [FeedSelectionLayer](../../app/src/main/java/ai/antigem/ui/components/feedselect/FeedSelectionLayer.kt). A text-selection gesture owns the handles and toolbar. The bubble menu must not also open. Keep actions available to TalkBack without requiring a long press.
- **Answer.** Use 20 dp side margins, 4 dp above and 6 dp below. Draw directly on the chat canvas. Keep the first line aligned with the work summary and the action icons below. Regular text is 16/25 sp with 0.1 sp tracking. Normalize `onSurface` to opaque ink before applying the table’s opacity.

| Ink role | Answer light / dark | Thinking light / dark |
| --- | --- | --- |
| Body | 86% / 88% | 56% / 66% |
| Strong | 95% / 95% | 74% / 80% |
| Quoted | 76% / 80% | 52% / 62% |
| Secondary | 52% / 65% | 44% / 54% |

## 3. Reproduce the spacing between blocks

Use the previous and current parsed block, even across lazy items. Resolve the first matching rule, convert sp with the effective message density and apply the gap only once. Markdown blank lines delimit blocks.

| Boundary | Answer gap |
| --- | --- |
| First block | 0 sp |
| Either neighbor is a rule | 16 sp |
| Two headings | 8 sp |
| Before H1 / H2 / smaller heading | 22 / 20 / 16 sp |
| Heading followed by math / other content | 10 / 6 sp |
| Math followed by math / one math neighbor | 12 / 14 sp |
| Paragraph followed by list / paragraph | 8 / 11 sp |
| Remaining pairs | 13 sp |

Multiply these gaps by 0.75 for thinking. Inside compact list items use 5 sp for text and 8 sp adjacent to a structured block, or 3.5 and 6 sp for thinking. Preserve nesting, task state, list numbering and RTL alignment. Compare the same document both streaming and reopened.

## 4. Style structured and AntiGem-specific content

1. **Code.** In [CodeBlock](../../app/src/main/java/ai/antigem/ui/components/CodeBlock.kt), use a 12 dp squircle, `surfaceContainer` fill and 0.5 dp border at 7.5% light or 13% dark ink. Give the language and actions a 34 dp minimum header, 11.5 sp label and 0.5 dp divider. Pad code 14 dp horizontally and 11 dp vertically. Keep original whitespace, syntax spans, copy, run, expand, wrap and horizontal movement as supported. Code stays opaque.
2. **Tables and quotes.** Size table columns between 72 and 260 dp using measured cell content. Preserve alignment and one shared horizontal scroll. Apply header ink at 3.8% light or 7.5% dark. Use a 2.5 dp start rail for a boxed quote. Keep alerts labeled and separately tinted. Links use primary. Inline code gets a 6% light or 12% dark ink wash.
3. **Tools and diffs.** Keep [AgentToolCallCard](../../app/src/main/java/ai/antigem/ui/components/AgentToolCallCard.kt), [DiffHighlight](../../app/src/main/java/ai/antigem/ui/components/DiffHighlight.kt), file actions, exit codes, elapsed time and expanded output. Use the same typography and container edges as code. Keep addition and deletion signs, warnings and error labels. Fetch large output only on demand.
4. **Rich content.** Preserve math, Mermaid, STEM, details, memory, interactive pages, local and remote images, video and YouTube. Restyle only their surrounding margins, captions and controls. Maintain intrinsic dimensions, scrolling, playback, sandboxing and selection exclusions. A view that cannot be sampled uses the local solid fallback from Phase 2.
5. **Decisions.** Keep approvals, questions and errors visible and actionable. Keep the actual agent’s choices, disabled state and running progress. Never let automatic folding hide a pending action or let a transition submit it twice.
6. **Results.** Use the neutral chat panel for model errors and submitted answers. Give errors a small error-colored icon, readable message, copy action and optional details. Keep any offered reconnect action visible. Set each question in secondary ink directly above its answer. Separate multiple pairs with thin rules and distinguish skipped answers from selections.

## 5. Coordinate streaming and work

1. Fade genuinely new items in over 180 ms. Skip placement and removal animations when an answer is regenerated. Restored, paged-in and unchanged messages should appear immediately.
2. For new answer text only, follow Eta’s grapheme-aware reveal. Advance in source order at the greater of 36 graphemes/s or pending graphemes divided by 0.20 s. Limit the time step to 50 ms. Keep emoji clusters, combined characters and atomic spans whole. Reuse layout and reveal in drawing. Do not repeatedly parse a growing prefix.
3. Let visible text catch up on completion. On cancellation or navigation discard stale animation work. Show restored text immediately. Disable reveal for reduced motion and avoid partial-text accessibility chatter. Keep [ChatTalkBackAnnouncer](../../app/src/main/java/ai/antigem/ui/chat/ChatTalkBackAnnouncer.kt) and actual agent state independent of the effect.
4. Use [StepGroupPill](../../app/src/main/java/ai/antigem/ui/chat/StepGroupPill.kt) and [ThinkingAccordion](../../app/src/main/java/ai/antigem/ui/components/ThinkingAccordion.kt) for the work timeline. With grouping enabled, fold consecutive thinking and tool steps as soon as the configured count is reached, even while work is running. Fold screenshots and other image attachments with their tool. Keep approvals, questions, generated images, direct image outputs and system notices outside groups. Keep the live count and elapsed time updating through gaps between tools. Preserve user toggles by stable step ID. Use a 13.5 sp summary, 90° rotating arrow and subtle vertical connector.
5. Expand from the top with a non-bouncy medium-low spring and 160 ms fade. Collapse toward the top with a 120 ms fade. Keep the tapped heading in view. Stop shimmer and clocks on completion or disposal.
6. Once the answer is nonempty, complete and fully revealed, show its actions with a 160 ms fade/expand and 120 ms fade/shrink. Eta’s visual slots are 28 dp with 16 dp icons, 2 dp gaps, 4 dp top padding and a 6 dp start offset toward the margin. Expand hit areas or group overflow actions when necessary. Keep safe copy, read aloud, retry confirmation, token and cost details, raw payload and artifacts as available. Preserve precise values in detail views.

## 6. Reply details and read aloud

- Tap a reply’s usage counts to open a dropdown anchored to that message. Follow Eta’s [ChatStatsPopover](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/ChatStatsPopover.kt). Keep the full model ID available to copy, exact counts, estimated status, provider-reported cost, duration, call details and the raw payload action where available. Thinking is part of output.
- Keep the compact action slot from [SpeechControls](https://github.com/Mangi-11/Eta/blob/0fbbd4b0b1a3559815bbc3f2cb830db529775e95/app/src/main/kotlin/io/github/mangi/eta/ui/components/SpeechControls.kt). AntiGem uses a play glyph, inline controls and a mini-player for replies or selected text. The expanded reader shares the same speech session. Changing the active word should leave sentence layout stable. Show progress in sentences and use word positions where the engine provides them.

**Exit check.** Compare a live and reopened answer with the same text. Scroll back during a tool stream, select across paragraphs, load older history, open a large diff, answer a question and retry once. No anchor jumps, stale duplicate text, hidden approvals or repeated actions.

[Next · Composer and footer →](05-composer.md)
