# Android permission audit

Evidence: the **merged** manifest, read out of the built APK with
`aapt2 dump permissions` and `aapt2 dump xmltree`, not from the source manifest.

```
uses-permission: android.permission.INTERNET
uses-permission: android.permission.FOREGROUND_SERVICE
uses-permission: android.permission.FOREGROUND_SERVICE_SPECIAL_USE
uses-permission: android.permission.POST_NOTIFICATIONS
uses-permission: android.permission.WAKE_LOCK
uses-permission: android.permission.ACCESS_NETWORK_STATE
uses-permission: android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS
uses-permission: com.termux.permission.RUN_COMMAND
uses-permission: dev.localmind.debug.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION
```

## Matrix

| Permission | Protection | Declared by | Needed for | Used in source | Runtime request | Denial handled | Play policy |
|---|---|---|---|---|---|---|---|
| `INTERNET` | normal | app | model download, optional research | `ModelDownloader`, `SafeFetcher` | n/a (granted at install) | n/a | none |
| `ACCESS_NETWORK_STATE` | normal | app | name a dead connection before a 1.2 GB transfer | `DeviceProbe.networkAvailable()` | n/a | n/a | none |
| `FOREGROUND_SERVICE` | normal | app | inference and jobs outlive the screen | `InferenceService` | n/a | n/a | none |
| `FOREGROUND_SERVICE_SPECIAL_USE` | normal | app | honest subtype declaration | `InferenceService` | n/a | n/a | Play requires the subtype property; it is set |
| `POST_NOTIFICATIONS` | **dangerous** (API 33+) | app | the foreground notification | `InferenceService` | yes, at launch in `AppRoot` | **partial** — the result is discarded | none |
| `WAKE_LOCK` | normal | app | the job backend during a build | `ExecutionCoordinator` | n/a | n/a | none |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | normal (special access) | app | some OEM builds stop a foreground service | `SettingsViewModel.requestBatteryExemption()` | **yes, user-initiated from Settings only** | n/a | Play restricts the *direct request* dialog; it is only opened from a settings row the user tapped |
| `com.termux.permission.RUN_COMMAND` | dangerous (3rd-party) | app | the optional Termux backend | `TermuxBackend` | granted by Termux when the user enables it | detection exists; see `docs/INTEGRATION_AUDIT.md` | none |
| `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` | signature | **a transitive library** | internal broadcast receivers | none of ours | n/a | n/a | none |
| `MANAGE_EXTERNAL_STORAGE` | **special access** | app (1.9.2) | reading a project folder SAF cannot reach | `StorageAccess`, `FileStore` | **user-initiated only**, from Settings → Workspace → File access | n/a — the system screen owns it | **restricted**: Play allows it for file managers and similar tools; this app ships outside Play and the row says so |

Deliberately **not** declared: `READ/WRITE_EXTERNAL_STORAGE`,
`VIBRATE`, `RECEIVE_BOOT_COMPLETED`, `SYSTEM_ALERT_WINDOW`, camera, microphone,
contacts, location, SMS. The project folder arrives through the Storage Access
Framework, which grants exactly one tree.

## Components in the merged manifest

| Component | Origin | Note |
|---|---|---|
| `dev.localmind.service.InferenceService` | this app | `foregroundServiceType="specialUse"`, `exported=false` |
| `androidx.core.content.FileProvider` | this app | `exported=false`, `grantUriPermissions=true` |
| `androidx.startup.InitializationProvider` | AndroidX | DataStore/Room initialisers |
| `androidx.room.MultiInstanceInvalidationService` | Room | injected automatically, unused by this app |

## Defects found

**P1 — the notification permission result is discarded.**
`AppRoot` launches `RequestPermission()` for `POST_NOTIFICATIONS` with an empty
result callback. If the user denies it, the app still starts the foreground
service; on API 33+ the service runs without a visible notification, which is a
confusing state and is the one the brief's section C is about. There is no
explanation of why the permission is wanted, no route to the system settings, and
no record of the denial.

Not fixed in this pass: a correct fix is a permission-state model (granted /
denied / permanently denied, with a settings deep link and a one-time rationale),
which is a screen, not a line. It is specified in `docs/DIAGNOSTICS_SPEC.md` and
listed as remaining.

**P3 — a library-injected permission.**
`DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` is not ours. Recorded so the next
audit does not chase it.

## Verified

- The merged manifest was inspected, not the source one: `aapt2 dump permissions`
  on the built APK.
- No storage, camera, microphone, contacts, location or SMS permission is present.
- `FileProvider` is not exported.
- The foreground service is `exported=false` with the `specialUse` subtype set.

## Not verified

- Runtime grant/denial flows on a device (NOT RUN).
- Whether the foreground notification actually appears on API 33+ with the
  permission denied (NOT RUN — and per the P1 above, the code path suggests it
  does not).

## Change in 1.9.2: all-files access

The project folder arrives through the Storage Access Framework, which grants one
tree and is still the default. It is not enough everywhere: a project inside
`Download/`, or under `Android/data` on some OEM builds, lists as empty through
SAF, and the Project screen shows `0 files` for a folder that plainly has files.

`MANAGE_EXTERNAL_STORAGE` is now declared, with `tools:ignore="ScopedStorage"`.
It is **never requested at launch**. `StorageAccess` reads the real state from
`Environment.isExternalStorageManager()` — never from a stored flag, which would
drift the moment the user revoked it — and the Settings row opens the system
screen at the point of use. The row explains what it fixes and that it is special
access.

Play policy restricts this permission to file managers and similar tools. This app
is distributed through GitHub releases, not Play, and the documentation says so
rather than pretending the restriction does not exist.

## Approval before write, delete and share

Checked in code, not assumed: `PolicyGate` puts `fs_write` behind
`Tier.APPROVAL_WRITE` (a diff and a tap), and `fs_delete` and `fs_share` behind
`Tier.HIGH_RISK`, which always asks — "The agent wants to move a file to the
trash", "The agent wants to open the share sheet for a file". No setting can turn
those two into silent operations.
