# Integration audit

Each integration, traced from the UI action to the final result, with what was
verified and what was not. Statuses use the brief's vocabulary: Available,
Not installed, Permission required, Disabled by user, Initializing, Failed,
Not tested, Not integrated.

| Integration | Status | Evidence |
|---|---|---|
| llama.cpp (native) | **Packaged, not initialised** | 5 libraries in `lib/arm64-v8a/`, `System.loadLibrary` guarded, `ModelLifecycleManagerTest` covers the absent-library path. No device: no load, no generation. |
| Termux backend | **Not tested** | Package detection and `RUN_COMMAND` exist; nothing ran on a device. |
| WebView browser | **Not tested** | URL validation, redirect validation, action approval are in code and unit-tested; the WebView itself never ran. |
| SafeFetcher | **Available (unit-tested)** | `DnsGuard` 11 cases, redirect and size limits covered; no live fetch. |
| Room database | **Packaged, not exercised** | Schema builds at compile time via KSP; no device ran a query. |
| DataStore | **Packaged, not exercised** | Same. |
| FileStore (SAF) | **Not tested** | Requires a user-granted tree; the no-workspace error path is unit-visible only. |
| ModelStore / downloader | **Available (integration-tested)** | 19 tests against a controlled HTTP server: resume, 416, redirects, digest mismatch, architecture mismatch, cancellation. |
| Audit log | **Available (unit-tested)** | Records tool calls and approvals; export is a JSON string the user copies. |
| Claude / Gemini / Firebase / any cloud LLM | **NOT INTEGRATED** | No client, no API key, no endpoint, no dependency. `grep` over the tree finds no such SDK, and the only network calls are the model download and the optional research fetch. |

## Per-integration notes

**llama.cpp.** Pinned at `7b923e60af99239b876f33c192b736623ab573cf`, built by
`scripts/build-native.sh` with NDK 27 for arm64-v8a only. `NativeLlama` loads the
library inside `runCatching`; when it is absent, `ModelLifecycleManager.load`
returns `FAILED` with "The native engine is not in this build" rather than
crashing. That path is covered by a test. Everything past it is NOT RUN.

**Termux.** Three failure modes are distinguished in code — package missing,
`allow-external-apps` not enabled, command failed — but only by inspecting the
broadcast result, which requires Termux installed and a device. NOT TESTED.

**WebView.** JavaScript is enabled only for pages the user opened through the
controlled path; every click that would leave the page becomes an approval card.
Session cookies are cleared from the settings action. NOT TESTED at runtime.

**Cloud.** There is no cloud LLM integration. The app is local-only by design and
the manifest sets `allowBackup=false`. This is stated because the brief asks for
an explicit answer, not because one exists.

## What "Available" means here

A row marked Available is backed by tests that ran on this machine (JVM). A row
marked Packaged has its bytes in the APK and its code compiled. Nothing is marked
Available on the strength of its source presence alone.
