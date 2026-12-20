# Diagnostics and integrations — specification

What the Diagnostics page shows today (1.2.0), and what a full
Diagnostics & Integrations screen must show.

## Today

`Settings → Diagnostics`, reading `SettingsUiState.health` and `.engine`:

| Row | Source | Real |
|---|---|---|
| RAM free / total | `ActivityManager.MemoryInfo` | yes |
| Storage free | `StatFs` on the files dir | yes |
| Battery % and °C | `BatteryManager` sticky intent | yes |
| Thermal | `PowerManager.currentThermalStatus` | yes |
| Low-RAM device | `ActivityManager.isLowRamDevice` | yes |
| Engine phase, model, context, error | `EngineState` | yes |

`Settings → About` shows version, version code, package and the engine
description, all from `BuildConfig` and the live engine.

## Required by the audit, not yet implemented

A dedicated screen with one row per integration, each row carrying one of:
**Available · Not installed · Permission required · Disabled by user ·
Initializing · Failed · Not tested · Not integrated**, and each status derived
from a real check, never from "the code exists".

| Row | Check to implement |
|---|---|
| Native engine | `NativeLlama.available` (already exists) |
| Active model + integrity | `ModelRuntime.state` + `ModelStore.digestStatus` |
| Termux | `PackageManager.getPackageInfo("com.termux")`, then a no-op command to test `RUN_COMMAND` |
| WebView / browser | session state from `BrowserViewModel` |
| Web research | `AppSettings.allowNetwork` + last fetch result |
| Network | `DeviceProbe.networkAvailable()` (exists, not yet surfaced) |
| Notification permission | `checkSelfPermission(POST_NOTIFICATIONS)` → granted / denied / not asked |
| Battery exemption | `PowerManager.isIgnoringBatteryOptimizations(packageName)` |
| Project folder | `FileStore.hasWorkspace()` + whether the tree is still readable |
| Database | one `SELECT 1` on a background thread |
| Storage | `DeviceProbe.storage()` |

## Rules

1. **No green for untested.** An integration with no device evidence says
   *Not tested*, not *Available*.
2. Every row that can fail carries the failure text, not a red dot alone.
3. A row that needs a permission offers the route to grant it.
4. The screen is read-only. Nothing here changes state.

## Permission-state model (P1 from the permission audit)

The notification permission currently discards its result. The fix is a small
state machine, not a dialog:

- `NotAsked` → show a rationale once, then request.
- `Granted` → start the foreground service with its notification.
- `Denied` → run without the notification, show a one-line notice in Diagnostics,
  and offer a deep link to the app's notification settings.
- `PermanentlyDenied` → same, without the request.

The same shape applies to the battery exemption: `NotAsked` / `Granted` /
`Denied`, requested only from the Settings row the user taps, never on launch.
