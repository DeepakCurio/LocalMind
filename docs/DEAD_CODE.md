# Dead code

Found by scanning every tracked Kotlin file: a function is dead when it is
declared once and referenced nowhere else — not in production, not in tests, not
in its own file.

## Removed in 1.12.3

| What | Where | Why it was dead |
|---|---|---|
| `StatePill`, `IconAction`, `StatusRow` | `ui/common/Components.kt` | declared and referenced nowhere; the screens draw their own pills and rows |
| `DangerButton` (the private copy in `SettingsScreen`) | `ui/settings/SettingsScreen.kt` | shadowed the shared `Components.DangerButton` with a different height and no pressed state |

`ChatViewModel.dismissError` was on this list and is no longer dead: the chat's
error banner now has a dismiss target (1.12.3).

## Removed in 1.10.1

| What | Where | Why it was dead |
|---|---|---|
| `colors.xml` (whole file) | `app/src/main/res/values/` | one colour, `ic_launcher_background`, unused since the launcher background became a drawable in 1.7.1 |
| `ToolCardRow` | `ui/chat/ChatScreen.kt` | left behind when tool cards became the activity rail in 1.8.0 |
| `Daos.kt` → `DatabaseDaos.kt` | `core/data/.../db/` | a rename: the file holds five DAOs and the plural said nothing |

## Found, not removed

Each of these has no caller anywhere. They are left in place because removing
them by script damaged neighbouring functions twice, and a broken build is worse
than an unused setter.

| Function | File |
|---|---|
| `setTemperature` | `SettingsRepository` |
| `setSearchEndpoint` | `SettingsRepository` |
| `setOnboardingDone` | `SettingsRepository` |
| `setAllFilesAccess` | `SettingsRepository` |
| `isPowerSaverOn` | `DeviceProbe` |
| `memoryClassMb`, `ramTierGb`, `shouldSuggestLiteMode`, `networkAvailable` | `DeviceProbe` |
| `hasSpaceFor` | `ModelStore` |
| `jobEstimateMb`, `measuredPeak` | `ResourceManager` |
| `indexDocument`, `clearIndex` | `MemoryRepository` |
| `updateContent`, `forSource` | `DatabaseDaos` |
| `setRounds` | `SettingsViewModel` |
| `clearMessages` | `ModelsViewModel` |
| `tierOf` | `ToolRegistry` |
| `sawToolCall` | `ChatStreamParser` |
| `toBytes` | `TextExtract` |

The honest way to finish this list: one file at a time, compile after each. The
`setOnboardingDone` and `setAllFilesAccess` setters are dead *because their
features went away* (onboarding was removed, all-files access is now read from
the platform by `StorageAccess`), so they are the safest of the set.

## Not dead, checked

- All three JetBrains Mono weights are used by `Type.kt`.
- `TestGguf` is used by `ModelDownloadIntegrationTest`.
- `app_name` in `strings.xml` is used by the manifest label — a string search
  alone reports it as unused.
- `docs/reports/deps-debugRuntimeClasspath.txt` is generated, but the dependency
  audit cites it as evidence, so it stays.
