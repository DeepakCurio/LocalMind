# Settings architecture

## Shape

A category index, one page per category, one value per row.

| Category | Contents |
|---|---|
| General | Appearance (System / Light / Dark), language note |
| AI & Model | Active model, engine phase, context window, thinking mode, GPU layers, unload |
| Agent | Patch approval, auto-write, delete/share confirmation, unverified-model acceptance |
| Workspace | Project grant, change folder, links to Changes and Jobs |
| Network & Browser | Web research, browser automation, what the checks do, open browser |
| Storage & Data | Audit export/clear, model management, background exemption, delete all data |
| Diagnostics | RAM, storage, battery, thermal, engine phase and error |
| About | Version, version code, package, engine, licences, privacy |

`SettingsPage` (an enum in `SettingsScreen.kt`) is the whole navigation model: the
index renders it, a page is `page == SettingsPage.X`, and `BackHandler` returns to
the index instead of leaving Settings.

## Persistence

One `DataStore` (`SettingsRepository`), one key per setting, one `Flow<AppSettings>`
for the app. Defaults are in `AppSettings`, and every default is the safe one:
network off, auto-write off, patch approval on, unverified models refused.

| Setting | Key | Type | Applied where |
|---|---|---|---|
| `themeMode` | `theme_mode` | string | `MainActivity` → `LocalMindTheme(darkTheme = …)` |
| `contextSize` | `context_size` | int 1024–8192 | `AgentConfig.contextBudget` → `ContextAssembler.build()` |
| `thinkingEnabled` | `thinking` | bool | `ContextAssembler` + `SamplingParams` |
| `gpuLayers` | `gpu_layers` | int | `ModelRuntime.load` → JNI |
| `requirePatchApproval` | `patch_approval` | bool | `PolicyGate` |
| `allowAutoWrite` | `auto_write` | bool | `AutoWritePolicy` |
| `allowNetwork` | `allow_network` | bool | `SafeFetcher` |
| `allowBrowserAutomation` | `browser_automation` | bool | `BrowserActionPolicy` |
| `workspaceUri` | `workspace_uri` | string | `FileStore` |

## Rules

1. A setting exists only if something reads it. `themeMode` is read in
   `MainActivity`; `contextSize` is read in the orchestrator; nothing is stored
   "for later".
2. A setting that changes what the agent may do is enforced in code
   (`PolicyGate`, `AutoWritePolicy`), never by asking the model to behave.
3. A value that cannot work is explained on the row, not discovered at load time.
4. Destructive actions sit on their own card, with the retention rule spelled out
   ("Models stay, because they are a download you already paid for").

## What is not here

- **Notifications settings** — the app posts one foreground notification and
  nothing else, so there is nothing to configure.
- **Haptics, reduced motion, default landing screen, accent colour choice,
  language switch** — listed in the brief, not implemented. Each needs code that
  does not exist yet; a row that writes a preference nothing reads is the thing
  this document exists to prevent.
- **Settings search** — the index is eight rows; a search field over eight rows is
  chrome.
