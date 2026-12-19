# Design — Quiet Instrument

The app's job is to tell you something, not to perform. One signal colour, as
little chrome as possible, and type chosen for reading rather than for a
screenshot.

## Palette

The base is near-black with a faint green undertone, so white text does not
prick the eye. Exactly one thing takes colour: whatever is alive right now.

Contrast is a constraint, not a taste: every text role is checked against both
surfaces it can appear on, and each one clears WCAG AA for body text (4.5:1).
The previous tertiary text was 4.14:1 on the canvas and 3.49:1 on raised
surfaces while carrying subtitles, URLs and empty-state copy.

| Role | Dark | Light | Contrast (dark) |
|---|---|---|---|
| Canvas | `#0E1211` | `#F8F7F2` | — |
| Surface | `#161B1A` | `#FFFFFF` | — |
| Surface 2 | `#1D2422` | `#F1EFE8` | — |
| Surface 3 | `#242C29` | `#E9E6DC` | — |
| Text | `#EDF1EB` | `#12161A` | 15.4:1 |
| Text 2 | `#B3BDB5` | `#4E5A54` | 9.1:1 |
| Text 3 | `#8D998F` | `#6C7671` | 5.6:1 canvas · 4.9:1 surface 2 |
| Line | 10% text | 10% text | — |
| Line 2 | 20% text | 20% text | — |
| Line 3 | 35% text | 35% text | — |
| Signal | `#9AD0B0` | `#23664C` | 9.9:1 |
| Waiting | `#E0B268` | `#7A5E12` | 9.2:1 |
| Destructive | `#E08A72` | `#9C3F2C` | 6.6:1 |

Light mode is not a second palette: it is the same roles, inverted. Both come
from one `LMColors` data class, provided through `LocalLMColors`.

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
