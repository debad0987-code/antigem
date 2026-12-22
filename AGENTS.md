
## For every AI agent (all models)
- For work in the [multiplatform and Device Link roadmap](docs/multiplatform_guide/README.md#verification-permissions), the user grants standing permission to compile Kotlin and run automated tests that require no installation. The user handles installs.
- Outside that exception, do not run compile checks, builds, tests, lint, Gradle tasks, installs or other verification commands unless the user explicitly requests that specific action in the current prompt. Such permission applies only to that prompt.
- Never use emulator in the system for testing(only if user said you in prompt to start and run inside)
- Project notes & deferred fixes live in `notes.md`; check it for known follow-up items and add future deferred-fix notes there when asked.

### Keep the built-in /antigem guide current
- The Android build packages `skills/antigem/SKILL.md` and its references from `generateSettingsIndex`. Settings labels, hints, keywords and paths come from the existing search tags and page enums. Keep those accurate. Never edit generated assets.
- When adding or changing a user-facing workflow, shortcut, prerequisite or troubleshooting step that the settings index cannot describe, update `app/src/main/guide/app.md` in the same change. Use a short topic heading and concrete steps with the labels users see. Leave out credentials, account data, project paths and personal settings.
- When changing how Settings pages or parents are declared, keep `buildSrc/src/main/kotlin/ai/antigem/guide/GuideWriter.kt` aligned with the search breadcrumbs.

### Eta chat UI reference
- For Eta visual or interaction work, read `docs/eta_ui_guide/PROGRESS.md` and the relevant phase. Compare against the actual [pinned Eta source](https://github.com/Mangi-11/Eta/tree/0fbbd4b0b1a3559815bbc3f2cb830db529775e95) in `.references/Eta/` before choosing measurements, materials, icons or motion. This local checkout is ignored by Git and is for reference only.
- Under `.references/Eta/app/src/main/kotlin/io/github/mangi/eta/ui/`, start with `app/AgentAppShell.kt`, `components/TopBarBackdrop.kt` and `components/AgentModelPicker.kt` for the header. See `components/GlassBackdrop.kt`, `components/chat/AgentChatBody.kt` and `components/chat/AgentChatInputBar.kt` for the empty and populated chat backdrops, footer gradient and input glass.
- Keep AntiGem's project and agent controls and its taller editor as specified in the guide. Record adaptations and source attribution in the phase log.

### Settings design for every page and subpage
- Read [Settings design rules](docs/eta_ui_guide/08-settings/design.md) before changing Settings UI. Follow [8.alpha](docs/eta_ui_guide/08-settings/alpha.md) for Appearance and Chat & navigation. These rules supersede the earlier nested tile and summary designs.
- Match `SettingsHome` at every depth. Use shared card colors, spacing, plain 24 dp outline icons with no tile or colored background, and title-only links with a mirrored chevron. No subtitle, description, value or badge on a link. Keep search context in search.
- Put every option, checkbox, switch, choice, slider, reorder item, action and subsection in a grouped card, including single rows. Use theme roles for controls and actions. Keep previews small, clearly labeled, local to the choice and free of real side effects. Preserve necessary warnings, accessibility, search targets and caller history.

### Settings search: tag every new Settings row
Settings has a search (`app/src/main/java/ai/antigem/ui/settings/search/`). Pages are found automatically (the
`SettingsSection` enum and the agents' sub-page enums); a single row is found only when it is tagged.
When you add a row to any Settings page (switch, slider, choice, text field, action button, card title), tag it where
it is written, with the same `L.…` title text the row shows:

```kotlin
SearchableSetting(SettingsSection.TERMINAL, L.a.b.title, hint = L.a.b.description, keywords = "other words") {
    MyRow(title = L.a.b.title, …)
}
// or, when the row takes a modifier:
modifier = Modifier.searchableSetting(SettingsSection.TERMINAL, L.a.b.title)
```

- Arguments must be plain: `SettingsSection.X` (the page that shows the row), `L.a.b.c` texts (no L functions with
  `{placeholders}`, no templates, no variables), string literals for `keywords` / `page` / `jarvis`.
- Claude Code / OpenCode / Codex / DeepSeek Harness sub-pages: section `CLAUDE_PAGE` (`OPENCODE_PAGE`, `CODEX_PAGE`,
  `DSH_PAGE`) plus `page = "ENUM_NAME"`. `jarvis = "key"` only for a key of JarvisMcp's `settings` list (search then
  shows its value, a switch for true/false ones).
- No separate search file and no extra en.json text: the `generateSettingsIndex` build task writes the index from these
  tags and stops the build on a wrong argument (it names the file and line).
- Don't tag rows of user data (each server, theme, plugin) or rows that only open another page. Full notes:
  `ui/settings/search/SettingsSearchApi.kt`.
