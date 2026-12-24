# Design system

The tokens live in `ui/theme/` and are the only source of colour, type and
spacing. A screen that hardcodes a colour or a size is a bug.

## Colour

Five warm neutral surfaces, one accent, three semantics. Full table with measured
contrast ratios: `docs/DESIGN.md` (palette section). The rule that matters:

- **The accent never means success.** `signal` is interactive (buttons, selection,
  focus). `ok` is "this worked", `waiting` is "not yet", `danger` is "this failed".
- Every text role is checked against all four surfaces it can land on. `text-3`
  fails AA on `raised` and `raised-2`, so it is not used for text there.
- Light mode is the same roles inverted, not a second design.

## Type

| Role | Size / line | Use |
|---|---|---|
| `title` | 24 / 29, −0.5 tracking | one per screen |
| `heading` | 16 / 21 | card and section titles |
| `body` | 14 / 21 | reading text |
| `caption` | 12 / 17 | subtitles, hints |
| `label` | 11 / 14, +1.1 tracking, uppercase | micro-heading above a group |
| `button` | 14 / 18, semibold | buttons |
| `code` | 12.5 / 19, JetBrains Mono | code blocks |
| `mono` | 12 / 18, JetBrains Mono | paths, hashes, URLs |
| `metric` | 15 / 19, mono medium | numbers that are the point of a row |

## Spacing and shape

`Space.xs` 4, `Space.s` 8, `Space.m` 12, `Space.l` 16, `Space.xl` 20, `Space.xxl` 28.
Cards 16dp radius, controls 12dp, pills full. Icon sizes 13/14/15/16/18/20.

## Components

`ui/common/Components.kt`: `LMCard` (flat / raised / accent), `SectionLabel`,
`ScreenTitle`, `PrimaryButton`, `SecondaryButton`, `DangerButton`, `IconAction`,
`ToggleRow`, `StatePill`, `EmptyState`, `Divider`, `Space`.

Every control has a 44–48dp target, a pressed state and a content description.
Toggles are `Modifier.toggleable` with the switch role, not a clickable box.

## Icons

`ui/theme/LMIcons.kt` — 18 icons on a 24×24 grid, built with explicit path
commands so a bad path is a compile error rather than a runtime crash.

## Motion

Restrained: colour and elevation changes only, 150–200ms. No bounce, no parallax,
no continuous animation. Reduced-motion support is **not implemented** — see
`docs/UI_UX_AUDIT.md` U15.

## Rules for new screens

1. Use the tokens; do not invent a colour, size or radius.
2. One `title` per screen, `SectionLabel` before each group.
3. An error names what failed and what to do; never a generic "Something went wrong".
4. An empty state has an icon, a title and one action.
5. If a control cannot do anything, it does not ship.
