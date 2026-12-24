# UI test plan

Status: **written, not executed**. No device or emulator was available for this
work, and Compose UI tests were not added. This file is the matrix to run, not a
record of passing tests.

## Automated (to implement)

| Test | Type | Covers |
|---|---|---|
| `AppSettings.isDark` for all three modes | unit | appearance mapping |
| `setThemeMode` round-trip through DataStore | unit | persistence |
| Settings index renders eight categories | compose | U1 |
| Selecting a category opens its page; back returns to the index | compose | U1, U17 |
| Every `ToggleRow` flips its setting | compose | U5 |
| A `SecondaryButton` with no handler is impossible | lint | dead controls |
| `Markdown.parse` on a streaming fence | unit | already exists |
| Contrast of every token pair | unit | U10, extend the existing script |

## Manual, per screen

Run at 360dp and 411dp wide, font scale 1.0 and 2.0, dark and light.

| # | Workflow | Expected |
|---|---|---|
| 1 | Open app | Chat, drawer disc top-left, composer focused |
| 2 | Send a message | Streaming text, stop turns into a square, one stat line after |
| 3 | Attach a file | Chip above the field, answer refers to its content |
| 4 | Hold a chat in the drawer | Rename and Delete |
| 5 | Settings → General → Light | Whole app switches, survives restart |
| 6 | Settings → AI & Model → 8192 | Context row updates; load uses it |
| 7 | Settings → Agent → turn approval off | A patch applies without the card (and back on) |
| 8 | Models → download → cancel → resume | Partial kept, resume continues |
| 9 | Models → load a corrupt file | Load-failed card names the reason |
| 10 | Rotate on every screen | No state loss, no crash |
| 11 | TalkBack through Settings | Every row announces label, value and role |
| 12 | Back from a settings page | Returns to the index, not out of Settings |

## Device-only

Model load, generation, tool calls, download resume and thermal behaviour are
**NOT RUN** and are recorded as such in `docs/MODEL_EVALUATION.md`.
