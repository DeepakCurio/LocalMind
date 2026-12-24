# Design — Quiet Instrument

The app's job is to tell you something, not to perform. One signal colour, as
little chrome as possible, and type chosen for reading rather than for a
screenshot.

## Palette

Five warm neutral surfaces, one blue accent for anything interactive, and three
semantic colours kept strictly apart from it. The accent never says "success":
green is for that, amber for waiting, red for failure.

| Token | Value | Role |
|---|---|---|
| bg | `#141413` | canvas |
| panel | `#1A1918` | bottom bar, flat cards |
| surface | `#1F1E1D` | raised cards |
| raised | `#262523` | inputs, chips, table headers, switch off |
| raised-2 | `#2E2D2A` | code blocks, pressed states |
| border | `#F4F3EE` @ 9% | card borders |
| hairline | `#F4F3EE` @ 7% | dividers |
| hairline-2 | `#F4F3EE` @ 14% | control borders |
| text | `#F4F3EE` | primary |
| text-2 | `#B4B1A8` | secondary |
| text-3 | `#8A877E` | tertiary — canvas, panel and surface only |
| accent | `#58A6FF` | interactive: buttons, selection, focus |
| accent-2 | `#79B8FF` | brighter accent for a selected icon |
| on-accent | `#071018` | text on the accent |
| ok | `#5FBF8F` | verified, loaded, applied |
| warn | `#D9A05B` | waiting, tight |
| bad | `#E4695E` | failure |
| add-bg / del-bg | ok / bad @ 11% | diff lines |

Contrast, measured against every surface the token can land on:

| Token | bg | surface | raised | raised-2 |
|---|---|---|---|---|
| text | 16.6 | 15.0 | 13.8 | 12.4 |
| text-2 | 8.6 | 7.8 | 7.1 | 6.4 |
| text-3 | 5.1 | 4.6 | 4.3 | 3.8 |
| accent | 7.3 | 6.6 | 6.1 | 5.5 |
| ok | 8.2 | 7.4 | 6.8 | 6.1 |
| warn | 8.0 | 7.2 | 6.7 | 6.0 |
| bad | 5.7 | 5.1 | 4.7 | 4.3 |

`text-3` is below AA on `raised` and `raised-2`, so it is not used for text
there: the code block's language label uses `text-2` (6.4:1).

## Type

Seven roles, each with one job. Four sizes 1.5sp apart was the reason a title, a
label and a note looked the same.

| Role | Size / line | Weight | Used for |
|---|---|---|---|
| `title` | 24 / 29 | 600, −0.5 tracking | the one heading per screen |
| `heading` | 16 / 21 | 600, −0.2 | card titles, section headings |
| `body` | 14 / 20 | 400 | chat, notes, explanations |
| `caption` | 12 / 17 | 400 | subtitles, hints, timestamps |
| `label` | 11 / 14 | 600, +1.1 tracking, uppercase | the micro-heading above a group |
| `button` | 14 / 18 | 600 | button text |
| `mono` | 12 / 18 | mono | paths, hashes, URLs |
| `metric` | 15 / 19 | mono 500 | numbers that are the point of a row |

## Icons

The app draws its own, in `ui/theme/LMIcons.kt`: chat, folder, diff, globe,
terminal, chip, check, warning, download, chevron, stop, play. On a 24×24 grid,
built with explicit path commands so a typo is a compile error rather than a
runtime crash. Material's core set has no icon for any of this product's six
destinations, which is why Chat was a paper plane and Model was an "i".

## Spacing and shape

One scale — 4, 8, 12, 16, 20, 28 — in `Space`. Cards use a 16dp radius, controls
12dp, pills a full circle. Two radii and a pill is the whole shape language.

## Components

`LMCard` has three emphases (flat, raised, accent) so a card can say how much it
wants to be noticed. Buttons have three tiers: primary (filled, one per region),
secondary (outline), danger (soft red). Every target is at least 44–48dp.

## Grid and touch

- 8 pt spacing scale, screen side padding 20 dp.
- Card radius 14, button radius 11, chips full round.
- Every tappable thing is at least 48 dp. Two targets never sit closer than
  8 dp.
- Bottom nav: five items, 48 dp each, 8 dp above the gesture bar.

## Motion

Only when something changed.

- Streaming text arrives token by token. There is no spinner while the model
  thinks.
- A tool card slides in over 180 ms; the status dot pops in 120 ms.
- A delete is a haptic plus a 5 second undo, not a confirmation dialog on top of
  a confirmation dialog.
- One orchestrated reveal per screen load. Cards do not fade in one by one.

## Navigation

Six destinations, one bar: **Chat · Project · Changes · Browser · Jobs · Model**.
Settings is a modal behind the header gear, not a seventh tab, so the bar stays
readable at 360 dp with labels.

## Task presentation

A coding task is not a chat bubble. Every task shows its state in the header
(`understanding`, `inspecting`, `planning`, `waiting for you`, `working`,
`verifying`, `done`) with the round count, and every task ends with a
verification line: what was executed, what was changed, or an explicit "nothing
is verified".

## The six UX rules

1. **State is always visible.** Model, speed, RAM, battery in the header. The
   user should never wonder whether the AI is working or stuck.
2. **Thinking is separate from the answer.** Reasoning collapses by default;
   the user wants the answer, not the process.
3. **Tool calls are shown.** Which file was read, which site was opened, live.
   No black box.
4. **Destructive actions pause.** A patch stops for a tap. Delete and share
   always confirm. Every write offers 5 seconds of undo.
5. **Offline is the point.** Every screen carries the on-device signal.
6. **Fail gracefully.** Low RAM suggests Lite mode. It does not crash and does
   not blame the user.

## Copy rules

- A button says what happens: "Model download karo", not "Save".
- An error does not apologise. It says what happened and what to do next.
- An empty screen is an invitation: "Koi file nahi — folder chuno".
- Sentence case everywhere. Never ALL CAPS.
- Icon plus label in the bottom nav; inside cards, a label is enough.

## What was left out on purpose

- Gradients, glows and neon — the most common AI-app look and the fastest to
  date.
- Pill shapes on everything — they flatten hierarchy.
- More than two accent colours — then no colour means anything.
