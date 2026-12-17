# Design — Quiet Instrument

The app's job is to tell you something, not to perform. One signal colour, as
little chrome as possible, and type chosen for reading rather than for a
screenshot.

## Palette

The base is near-black with a faint green undertone, so white text does not
prick the eye. Exactly one thing takes colour: whatever is alive right now.

| Role | Dark | Light |
|---|---|---|
| Canvas | `#101413` | `#F7F6F1` |
| Surface | `#171C1A` | `#FFFFFF` |
| Surface 2 | `#1E2523` | `#F0EEE7` |
| Text | `#E9EDE7` | `#14181A` |
| Text 2 | `#A3ADA5` | `#55605A` |
| Text 3 | `#6E7A72` | `#8A938D` |
| Line | 10% text | 10% text |
| Line 2 | 18% text | 18% text |
| Signal | `#8FBFA3` | `#2E6B52` |
| Waiting | `#D6A75C` | `#8A6F1E` |
| Destructive | `#D2765E` | `#A9503A` |

Light mode is not a second palette: it is the same roles, inverted. Both come
from one `LMColors` data class, provided through `LocalLMColors`.

## Type

| Token | Size / line | Use |
|---|---|---|
| Title | 22 / 25 | screen titles, the one hero line |
| Heading | 16 / 21 | card titles, buttons |
| Body | 13 / 19.5 | everything you read |
| Caption | 11.5 / 16 | metadata, timestamps, sizes |
| Mono | 12 / 18 | tool names, diffs, paths |

Line height is 1.14× on headings (tight reads as deliberate) and 1.5× on body
(loose reads as comfortable).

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
