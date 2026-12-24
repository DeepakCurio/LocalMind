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

## Permission-state model

### Notifications — implemented in code; device flow still needs verification

- Permission is checked with `checkSelfPermission` and is no longer requested at
  app launch.
- Diagnostics explains why notifications matter and lets the user initiate the
  system permission request. The callback result is observed and the screen
  presents the current grant state.
- A link opens this app's notification settings for recovery after denial.
- Foreground-service behavior and Android-version-specific dialog behavior still
  require device/emulator verification; do not infer that from source inspection.

### Battery exemption — not implemented

Use the same user-initiated pattern if this is added: `NotAsked` / `Granted` /
`Denied`, requested only from the Settings row the user taps, never on launch.
