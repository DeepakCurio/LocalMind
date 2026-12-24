# UI/UX review — every screen, every layer (1.12.3)

Baseline `6f5df11` (1.12.3). Every Compose file was read line by line and every
colour pair was run through the WCAG contrast formula in code. No screenshots:
this environment has no device or emulator, so nothing here is a claim about how
a pixel looks — it is what the code draws, with the numbers measured.

## Grades at 1.12.1

| Area | Grade | One line |
|---|---|---|
| Visual identity & colour | 8.0 | A real design system; dark was measured, light never was. |
| Typography | 8.0 | Eight roles, bundled JetBrains Mono, good line heights. |
| Layout & spacing | 7.0 | The `Space` rhythm exists; screens still hardcode values. |
| Components | 7.0 | Good primitives; one duplicated button, three dead components. |
| Navigation & flow | 6.0 | Back on the Settings index exited the app; fields hid under the keyboard. |
| States & feedback | 6.5 | Good empty/error cards; stale messages, a double error, no delete confirm. |
| Accessibility | 5.0 | 11 touch targets under 44 dp; light accent text failed AA; no roles. |
| Motion | 4.5 | Four animations in the whole app. |
| Copy | 6.5 | Three Hinglish strings, a dev note shipped to users, one wrong licence claim. |
| **Overall** | **6.5 / 10** | Careful dark-first UI, never checked in light mode or for touch. |

## What was fixed in 1.12.3

| # | Finding | Fix |
|---|---|---|
| A1 | **Light-mode accent failed AA**: `signal` `#1F6FEB` was 4.32:1 on the canvas and 3.48:1 on its own tint, so every accent label ("Undo", "New chat", "Save", the selected chip) failed. | Light `signal` → `#1758C4` (6.06 canvas · 5.75 raised-2 · 4.75 on signal-soft · white label 6.50). Dark numbers unchanged. |
| A2 | Primary button label used `canvas`, not the `onSignal` token → 4.32:1 in light. | `PrimaryButton` → `LM.colors.onSignal`. |
| A3 | `danger` on `dangerSoft` was 4.33:1 in both themes (DangerButton label). | Dark `danger` → `#EE7C71` (5.03), light → `#A2342A` (4.99). |
| A4 | **11 touch targets under 44 dp** — send 40, attach 34, copy 30, attachment `×` 17, Undo 29, both chips 29, code Copy 29, Models Stop 29, Browser element action 25, Settings Option 33, Settings DangerButton 42. | All → `44.dp` / `heightIn(min = 44.dp)`; the Settings DangerButton is now the shared 48 dp component. |
| A5 | Toggles and option chips announced no state. | `toggleable(role = Role.Switch)`; `Option` → `selectable(role = Role.RadioButton)`. |
| N1 | **Back on the Settings index closed the app** (Settings is an overlay outside the NavHost, and the BackHandler only covered sub-pages). | `BackHandler` now goes sub-page → index → `onClose()`, wired from `AppRoot`. |
| N2 | Models, Project and Browser text fields had no `imePadding` — the keyboard could cover them. | Added to all three. |
| N3 | The floating chat button covered the last row on every non-chat screen. | 58–72 dp bottom clearance on Models, Project, Browser, Jobs, Changes. |
| S1 | The chat error banner could not be dismissed (`dismissError()` had no caller). | Wired to a 44 dp `×` on the banner. |
| S2 | Stale messages never cleared (Project, Browser, Jobs) and the Changes error stayed. | Cleared on refresh / query change / URL change / next apply or undo. |
| S3 | **Models showed the same installed model twice** (CATALOG and INSTALLED) with different buttons; "Unload" on every card unloaded the global model; the error message appeared twice. | One card per model: catalog cards now carry Load / Verify / Delete and show Unload only for the loaded one; the INSTALLED section only lists files the catalog does not know; the duplicate bottom error line is gone. |
| S4 | **Deleting a model had no confirmation** (up to 1.3 GB, irreversible). | `AlertDialog` naming the file, with Delete / Keep. |
| S5 | Jobs coloured a succeeded job with the accent instead of green, contradicting the colour rule in `Color.kt`. | `JobState.SUCCEEDED -> LM.colors.ok`. |
| S6 | Job output showed `stdout.ifBlank { stderr }` — stderr never appeared when stdout did. | Both are shown, stdout first. |
| S7 | Browser "Read page" turned into "…" while loading and the button width jumped. | "Reading…". |
| S8 | Browser: no hint for why "Control page" was disabled; the article stopped at 2400 chars with no way to read on. | A caption when automation is off; Show more / Show less. |
| S9 | Project: a revoked folder read as "No project folder yet". | `ProjectUiState.unreadable` from `FileStore.workspaceState()`; distinct title, body and button label. |
| S10 | Project search had no clear button; list rows had no keys. | 44 dp clear `×`; stable keys on both lists. |
| M1 | Toggle knob, download progress and the tool-rail dot all snapped. | `animateDpAsState`/`animateColorAsState` 160 ms on the toggle; `animateFloatAsState(tween(300, LinearEasing))` on progress; `animateColorAsState` 150 ms on the dot. |
| M2 | The code block's Copy gave no feedback at all. | "Copied" + `ok` colour for 1.5 s, like the answer-level copy. |
| C1 | `inline()` turned `2 * 3 * 4` into "2 " + italic " 3 " + " 4". | Emphasis needs a non-space character just inside both asterisks; two regression tests added. |
| C2 | Three Hinglish strings in an English interface ("Rehne do" ×2, "Chat mein jodo"). | "Decline", "Decline", "Add to chat". |
| C3 | Copy: "Appearance and motion" summary with no motion setting; a developer note (`docs/AUDIT.md (B4)`) shipped in the Language card; the licence sentence said every model is Apache-2.0. | Corrected all three. |
| C4 | A private `DangerButton` in `SettingsScreen` shadowed the shared one. | Deleted; the shared component is used. |
| C5 | `StatePill`, `IconAction`, `StatusRow` were declared and never used. | Removed (see `docs/DEAD_CODE.md`). |

## Still open (needs a device, or was left alone on purpose)

* **Font scale 200 %** — chips and the composer row still use `maxLines = 1`;
  they will clip at large scales. Needs a device to tune, not a guess.
* **TalkBack traversal order** and announcements — the roles are there now, but
  nothing was read aloud on a device.
* **Reduced motion** — the pulsing dots and the reasoning expand still animate
  when the system animation scale is 0.
* Browser element ids (`e3`) are still shown as a chip; they are internal.
* The chat has no "jump to bottom" affordance after scrolling up.
* No `rememberSaveable` anywhere: a process death loses the typed URL fields.
