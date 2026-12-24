# UI/UX audit

Baseline `5058d9e` (1.1.0), branch `ui/settings-and-design-system`.

Every finding below was read out of the code, not inferred from a screenshot. Where
a finding needs a device to confirm, it says so.

## Findings

| ID | Screen | File | Sev | Root cause | User impact | Change | Status |
|---|---|---|---|---|---|---|---|
| U1 | Settings | `ui/settings/SettingsScreen.kt` | P0 | One long scroll mixing agent permissions, runtime knobs, workspace links and destructive actions in the order they were written | A user cannot find a setting, and destructive actions sit next to ordinary ones | Replaced with an eight-category index and one page per category | **fixed** |
| U2 | Settings | same | P0 | No appearance control at all: the light palette existed in `Color.kt` but nothing could reach it | Light-mode users got a dark app | `themeMode` setting (System / Light / Dark), persisted and applied in `MainActivity` | **fixed** |
| U3 | Settings | same | P1 | Workspace destinations were shoved into Settings as a stopgap when the bottom bar was removed | Settings read as a link list, not configuration | Moved under `Workspace`, with the project grant explained | **fixed** |
| U4 | Settings | same | P1 | No About, no Diagnostics | Version, engine state and device health were unreachable | Added both pages with real data from `SettingsUiState` | **fixed** |
| U5 | Settings | same | P1 | Context offered 8192 with no explanation of the RAM cost; GPU layers offered without saying what happens when the backend refuses | Users could pick a value that fails and blame the app | Each option now carries the consequence in one line, and a failed load names its reason | **fixed** |
| U6 | Chat | `ui/chat/ChatScreen.kt` | P1 | Three numbers under every answer (`tokens · tok/s · first token`) | Noise on every message | One line, copy icon beside it | fixed in 1.0.11 |
| U7 | Chat | `ui/chat/ChatScreen.kt` | P1 | "Nothing was executed or changed, so nothing is verified." after every reply that did no work | A sentence about the absence of news | Removed | fixed in 1.0.12 |
| U8 | Chat | `ui/chat/MarkdownView.kt` | P1 | Answers rendered as one `Text`: fenced code arrived as backticks, tables as pipes | Code could not be copied or read | Markdown renderer with copy, tables, lists, headings | fixed in 1.0.7 |
| U9 | Models | `ui/models/ModelsScreen.kt` | P1 | Load failures were shown in the download-error card | "Download failed" for a file that was on disk | Separate load-error card with diagnostics | fixed in 1.0.5 |
| U10 | All | `ui/theme/Color.kt` | P1 | Tertiary text was 4.14:1 on canvas and 3.49:1 on raised surfaces while carrying subtitles and URLs | Below WCAG AA for body text | Re-graded palette; every role now measured against every surface | fixed in 1.0.9 |
| U11 | All | `ui/theme/LMIcons.kt` | P2 | Material's core set has no icon for this product: Chat was a paper plane, Model an "i" | The app read as a generic shell | Own 18-icon set, 24×24, explicit path commands | fixed in 1.0.6 |
| U12 | Chat | `ui/chat/ChatScreen.kt` | P2 | No way to copy an answer | Manual selection on a phone | Copy action per answer | fixed in 1.0.11 |
| U13 | Models | `ui/models/ModelsScreen.kt` | P2 | `installed()` parses every GGUF header on the calling thread | Main-thread stall on open | Moved to IO in 1.0.5 | fixed |
| U14 | All | — | P2 | No UI tests at all; the only tests are JVM unit tests | Regressions in layout and navigation go unnoticed | See `docs/UI_TEST_PLAN.md`; not implemented here | **open** |
| U15 | All | — | P2 | No reduced-motion handling, no haptics | Accessibility gap | Not implemented | **open** |
| U16 | Changes | `ui/changes/ChangesScreen.kt` | P3 | Diff preview was capped at 80 lines with no indication | A long patch looks complete when it is not | Line count shown; full expansion still open | **partial** |
| U17 | All | — | P3 | Back from a settings page returns to the index only by the header arrow | Hardware back would leave Settings entirely | `BackHandler` added for the page stack | **fixed** |

## What was not verified

- No device or emulator: nothing here was seen rendered. Contrast is measured
  numerically, layout is reasoned from the code, and that is all.
- Screen rotation, font scale 200%, and TalkBack traversal are unverified.
- Light mode has never been looked at. The tokens are the dark set inverted and
  pass the same contrast maths, but that is not the same as seeing it.

## Confirmed by code, not by device

U1–U5, U11, U12, U16, U17. Everything marked **fixed** is in the tree; everything
marked **open** is in the remaining-issues list of the final report.

## Review update for 1.10.2

| ID | Screen | File | Sev | Root cause | User impact | Change | Status |
|---|---|---|---|---|---|---|---|
| U18 | Diagnostics | `ui/nav/AppRoot.kt`, `ui/settings/SettingsScreen.kt` | P1 | `POST_NOTIFICATIONS` was requested on launch and the callback was discarded | Users saw an unexplained prompt; denial was invisible | Request only from Diagnostics after an explanation; show actual state and link to system notification settings | **fixed in code; device flow unverified** |
| U19 | Settings index | `ui/settings/SettingsScreen.kt` | P2 | Version text was hardcoded to `1.1.0` | The category index reported an obsolete app version | Read `BuildConfig.VERSION_NAME` | **fixed** |

No UI test runner, emulator or device was available in this environment. The
permission dialog, system-settings return path, screen-reader traversal and font
scaling still need Android-device verification.
