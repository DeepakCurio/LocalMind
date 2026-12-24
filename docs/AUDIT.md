# Audit — model lifecycle and repository (baseline 4befc4b)

Scope: `DeepakCurio/Local-Coding-AI` at `4befc4b72ac2ed07729d330ecab5ce76e1d0724d`.
123 Kotlin files / 16,385 lines, 4 C++ files, 5 Gradle modules.

What this document is: the defects I confirmed, the root cause of each, what I
changed, and — separately and without softening — what I could not verify here.

## How much of the code was actually read

| Area | Depth |
|---|---|
| `core/inference` (engine, lifecycle, GGUF, runtime) | read in full |
| `core/data/model` (store, downloader, catalog, integrity index) | read in full |
| `app/ui/models`, `app/ui/chat`, `app/AppContainer`, `LocalMindApp`, `MainActivity`, `ui/nav` | read in full |
| `core/data/settings`, `core/data/device/ResourceManager` | read in full |
| `core/agent`, `core/tools`, `app/ui/{browser,project,jobs,changes,settings}` | read at the call sites and heads, plus pattern scans; **not** line-by-line |
| `core/inference/src/main/cpp` | read the JNI entry points, not the full llama.cpp glue |

Pattern scans over every tracked file: empty `catch` blocks, `GlobalScope`,
`Thread.sleep`, `TODO`/`FIXME`, empty `onClick`, `lateinit`, `!!`. No `GlobalScope`,
no `Thread.sleep`, no `TODO`, no button with an empty action.

## 1. Confirmed defects

| # | Defect | Root cause | Status |
|---|---|---|---|
| 1 | Two screens load the same model, and the second load unloads the first | `ModelsViewModel.activate` called `engine.load`; `ChatViewModel` collected the settings flow and called it again on every emission | fixed — one `ModelRuntime` |
| 2 | `settings.activeModelFile` was read as proof that inference was loaded | the setting is a preference; nothing tied it to the engine handle | fixed — `ModelState` is the only answer |
| 3 | A finished download loaded the model by itself | `Done` → `setActiveModel` → settings flow → `maybeLoadModel` | fixed — download ends in `INSTALLED` |
| 4 | Tapping Load twice unloaded and reloaded | `ModelLifecycleManager.load` unconditionally unloads a live handle | fixed — `load` is idempotent per file+context+GPU layers |
| 5 | A load failure was displayed under "Download failed" | one `error: String?` field served both paths | fixed — `loadError` + `errorTitle` |
| 6 | A stale success line survived into the next operation | `message` was only cleared on some paths | fixed — cleared at the start of load and download |
| 7 | Deleting any model unloaded the live one and stopped its service | `delete()` unloaded unconditionally | fixed (1.0.4), re-verified by test |
| 8 | A stale `activeModelFile` surfaced as a mysterious load failure | nothing reconciled the setting against the disk at startup | fixed — `reconcile()` reports `NOT_INSTALLED` with a reason |
| 9 | No way to tell why a load failed | the engine error was a single string, and the rest was lost | fixed — `LoadDiagnostics` + a card in the Models screen |
| 10 | `installed()` and the project index walk ran on the main thread on every settings emission | `refresh()` had no dispatcher switch | fixed — one `withContext(Dispatchers.IO)` hop |
| 11 | Verify hashed up to 1.2 GB on the main thread | `ModelStore.verify` is `suspend` but never switched | fixed — moves itself to IO |
| 12 | Importing a GGUF copied it on the main thread | same | fixed — moves itself to IO |
| 13 | Deleting a model that was not loaded erased the loaded model's state | `onDeleted` wrote `DELETED` unconditionally | fixed — found by `ModelRuntimeTest`, not by reading |
| 14 | The Models screen's Unload button called the Settings view model | two owners for one engine | fixed — `ModelsViewModel.unload` → coordinator |

Defects 1–6 and 8–14 are in this change. 7 was fixed in 1.0.4.

## 2. Dead and unwired code

- `ModelsUiState.needsUnverifiedConfirm` and `ModelsViewModel.dismissUnverified()`
  were never read or called; the screen uses `consentEntry`. **Removed**, with the
  `onDismissUnverified` parameter that carried them.
- `ModelCardState.active` is only ever copied from itself and is never set to
  true. Reported, not removed: it needs a decision (drop it, or drive it from
  `ModelRuntimeState`).
- `EngineState.isBusy` / `canGenerate` are used only by `LlamaEngine`'s own
  bookkeeping; the UI reads `ModelState` now. Harmless, left alone.

## 3. Security

Reviewed and unchanged:

- `SourceUrlPolicy`: https only, no credentials in the URL, no loopback, private
  or link-local hosts, no cloud metadata endpoints, at most 5 redirects with every
  hop checked. 10 tests.
- The digest gate is the only thing that decides a file is the pinned artifact,
  and the architecture gate compares against the GGUF header, not the file name.

**Not reviewed in depth**: `PolicyGate` approval-token binding,
`BrowserApproval`, `PathGuard` traversal rules and `SafeFetcher`'s SSRF handling.
They have unit tests, but I did not re-derive their threat models in this pass.

## 4. Performance

- `ModelStore.installed()` parses the GGUF header of every installed file on every
  refresh. Off the main thread now, but still repeated. Caching on
  (name, size, lastModified) is the obvious next step.
- `ModelIntegrityIndex` rewrites the whole JSON file on every record. Bounded by
  the number of models, so not urgent.
- `load` measures its own duration and reports it; nothing else in the load path
  does per-token allocation.

## 5. Cross-module paths

| Path | Result |
|---|---|
| UI → ViewModel → ModelStore → ModelDownloader | **verified** — 19 integration tests against a real HTTP server |
| ModelStore → GGUF parser → catalog | **verified** — `ModelArtifactTest` on the real 1.2 GB file |
| ModelStore → GGUF parser → native engine | **not verified** — needs a device |
| Settings → runtime configuration (context, GPU layers) | **verified** — both flow into `ModelRuntime.load` and the engine call |
| UI → ViewModel → Repository → database | read; not executed on a device |
| Chat → AgentOrchestrator → ToolRegistry | read; not executed on a device |
| Browser UI → WebView → BrowserActionPolicy | read at the boundary; not verified |
| Project UI → FileStore → PatchEngine → approval | read; not verified |
| Jobs UI → ExecutionCoordinator → backend | read; not verified |

Every visible button has a real callback (no empty `onClick` in the tree).

## 6. Test results

Run on the build machine with JDK 17, Gradle 8.9, AGP 8.7.3, SDK 35, NDK 27:

- 224 unit tests across the four library modules, 0 failures, 3 skipped
  (`ModelArtifactTest`, which needs `-Dlocalmind.modelFile`). Those 3 were then
  run separately against the real 1.2 GB file and passed.
- New this pass: `ModelRuntimeTest` (24), `ModelLifecycleManagerTest` (6).
- `:app:assembleDebug` succeeds; the APK contains the arm64 llama.cpp libraries.

## 7. Device-only limitations

None of the following was executed, and nothing in this change claims otherwise:

- loading a real GGUF into llama.cpp, and generating from it;
- the download → restart → detect → load → generate → restart sequence on a
  phone;
- memory behaviour of a 1.2 GB model on an 8 GB device;
- the JNI paths that need the shared library (the host test covers the
  library-absent path only).

## 8. Remaining work

1. Cache `installed()`'s GGUF header parses by (name, size, mtime).
2. Decide on `ModelCardState.active`, or delete it.
3. Deep-audit `PolicyGate`, `PathGuard`, `SafeFetcher` and `BrowserApproval`
   against their threat models.
4. Device pass over the sequence in §7, with a log of each step.
5. A JNI test that runs on a device (instrumented), covering handle reuse,
   unload-during-generation and double unload.

---

# Round 2 — audit branch `audit/fix-agent-and-heretic-integration`

Baseline `88ba37b` (1.0.12). Findings re-opened against the real code before any
change; two of the ten were already fixed and are marked as such.

| # | Finding | Root cause | State |
|---|---|---|---|
| B1 | Context budget mismatch | `AppContainer` built `ContextAssembler(engine, budget = 2048)` while Settings offered 2048/4096/8192, so prompts were planned against half the loaded window | **fixed** — budget now flows from `AgentConfig.contextBudget` into `build()` |
| B2 | Native completion result ignored | `NativeLlama.completion` returns a Boolean; `LlamaEngine` discarded it and always emitted `Chunk.Done(stopped = false)` | **fixed** — a false return is a failure unless the user asked to stop |
| B3 | Native prompt truncation | JNI trims the token tail when the prompt exceeds the budget | **mitigated** — the assembler now budgets against the real window, so the JNI path is a backstop; not removed |
| B4 | TaskPlanner English-only | Substring matching on English keywords | **open** — see remaining work |
| B5 | Downloader call registry | `activeCalls` entries were never removed | **fixed** — removed in `onCompletion`, on every exit path |
| B6 | Direct URL preflight | `sizeBytes = 0` meant the storage gate used only the 400 MB margin | **fixed** — HEAD probe, 4 GiB cap, 2 GiB floor when the host will not say |
| B7 | Unverified consent bypass | `downloadFromUrl` passed `allowUnverified = true` | **fixed** — goes through the consent card like any unpinned artifact |
| B8 | DNS / SSRF | Only hostname strings were checked | **fixed** — `DnsGuard` resolves the host and rejects loopback, private, link-local, CGNAT, metadata and ULA addresses, on the first request and on every redirect |
| B9 | Activation dispatcher | Installed-model scanning and GGUF parsing on the UI dispatcher | **fixed in round 1** — `refresh()` and `verify()` run on IO |
| B10 | Documentation drift | README and AUDIT reported different test counts | **fixed** — both now quote the measured total |

## New findings this round

| Finding | File | Severity | State |
|---|---|---|---|
| Attachments were dropped from the prompt whenever a tool schema was present (context share collapsed to 0) | `ContextAssembler` | Critical | fixed in 1.0.12 |
| `fs_read` reported "No such file" when no project folder was chosen | `FileStore` | High | fixed in 1.0.12 |
| `DnsGuard` blocks the loopback test server, so the download suite needed an injectable guard | `ModelDownloader` | Low (test-only) | fixed — guard is a constructor parameter, `DnsGuardTest` covers the guard itself |

## Test totals, measured

`245 unit tests, 0 failures, 3 skipped` on this branch, run with JDK 17 +
Gradle 8.9 against compileSdk 35. The three skipped are `ModelArtifactTest`,
which needs the real 1.2 GB file; run separately against it, they pass.

## Remaining work

- **B4 TaskPlanner multilingual classification.** The classifier still matches
  English substrings, so a Hinglish edit request ("is file ko theek kar do") is
  classified as GENERAL and gets read-only tools. The fix is a normalised token
  classifier over Hindi/Hinglish/English edit and search verbs with tests for
  each language, and it is deliberately not half-done here: a wrong classifier
  that grants edit tools to an explain request is worse than the current
  conservative behaviour. `PolicyGate` is unchanged either way.
- **Device verification.** No Android device was available. Everything in
  `docs/MODEL_EVALUATION.md` that needs hardware is NOT RUN.
