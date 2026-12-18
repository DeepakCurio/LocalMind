# Implementation plan and status

Phases from the blueprint, with what is actually done in this repository. A box
is ticked only when the code exists and compiles; device-dependent items are
listed under "needs a device".

## Phase 0 — Baseline and reproducibility

- [x] Repo recorded (branch `main`)
- [x] Unit tests run (88 passing, `./gradlew test`)
- [x] Debug build compiles (Kotlin + resources + dex)
- [x] SDK levels recorded: min 26, target/compile 35
- [ ] Test device recorded — **needs a device**
- [x] llama.cpp pinned to `v1.2.0` / `7b923e60af99239b876f33c192b736623ab573cf`
- [ ] Baseline model load and speed — **needs a device**

## Phase 1 — Native reliability and privacy

- [x] JNI string pointer use-after-release fixed (path copied before release)
- [x] Load/generate/cancel/unload serialised (mutex + registry + wait)
- [x] Handle ownership: registry ids, `shared_ptr`, RAII destructor
- [x] Unload waits for generation to finish (5 s bound)
- [x] Cancellation reaches the decoder via `abort_callback`
- [ ] Concurrent lifecycle stress test on device — **needs a device**
- [x] Backup policy enforced (`allowBackup=false` + both rule files)
- [x] Foreground service type corrected to `specialUse` with a declared subtype
- [x] Crash-safe model state: a failed load leaves `FAILED` with the reason

## Phase 2 — Model catalog and resource manager

- [x] Qwen3.5-2B Q4_K_M is the default, pinned to a revision and a SHA-256
- [x] Heretic removed as a recommendation
- [x] SHA-256 + GGUF header/architecture validation on install
- [x] Resumable download (Range), atomic install, `.part` cleanup
- [x] Resource budget replaces the `freeMb - modelMb` test
- [x] 2048 default context, 4096 available after validation
- [x] One model at a time enforced
- [ ] Checksum pinned for the real artifact — **needs the file**
- [ ] CPU vs Vulkan benchmark — **needs a device**

## Phase 3 — Coding agent foundation

- [x] Explicit state machine with refused transitions
- [x] Strict tool-call validation against the schema
- [x] Round, retry, deadline and output budgets
- [x] Cancellation for every tool (timeout + engine stop)
- [x] Project type detection, ignore rules, bounded indexing
- [x] Symbol search (regex per language)
- [x] Relevant-context retrieval (attached blocks + BM25 memory)
- [x] Patch preview with content-hash conflict detection
- [x] Approval token required for the write path
- [x] Patch rollback and stale-patch rejection
- [x] Structured job results with exit code, stdout, stderr

## Phase 4 — Git and execution backend

- [x] Git status / diff / log (read-only, loose objects, honest when packed)
- [ ] Isolated agent branch / worktree — not implemented (no git write path)
- [x] Command policy: argument arrays, shell syntax refused
- [x] Termux backend with result retrieval (PendingIntent broadcast)
- [x] Local backend (grep, find, count-lines, tree) with no shell
- [ ] Remote runner — contract only, nothing uploads code
- [x] Process timeout and cancellation

## Phase 5 — Browser research

- [x] Separate search / open / find / fetch-document / docs tools
- [x] URL, title and retrieval time retained in every response
- [x] Response size and timeout limits
- [x] Redirect chain and resolved-IP validation, address pinning
- [x] Private / loopback / link-local / metadata blocked
- [x] Page content wrapped as untrusted
- [x] Network toggle with a visible indicator

## Phase 6 — Browser automation

- [x] WebView controller, snapshot, stable element ids
- [x] Click / type / scroll / back / reload
- [x] Sensitive-field refusal at the controller
- [x] Origin-bound navigation validation
- [x] Session clear
- [ ] Tabs, downloads, uploads — not implemented
- [ ] Hostile-redirect and injection tests on device — **needs a device**

## Phase 7 — Vision and advanced coding

- [ ] Image-capable inference contract — **not implemented, not advertised**
- [ ] Projector support
- [ ] Multi-file patch groups
- [ ] Build-failure diagnosis loop (the tools exist; the loop is model-driven)

## Phase 8 — Release hardening

- [x] CI build and unit tests (`.github/workflows/android-ci.yml`)
- [ ] Instrumentation tests — **needs a device**
- [ ] Download-interruption, OOM and thermal soak tests — **needs a device**
- [x] SSRF and workspace-escape unit tests
- [x] Backup/privacy rules
- [ ] Accessibility review — **needs a device**
- [ ] Third-party notices file
- [ ] Release signing

## Remediation pass (audit of the previous commit)

| # | Finding | Fix |
|---|---|---|
| 1 | `open()` replaced the WebViewClient, dropping `shouldOverrideUrlLoading` | one persistent client owns navigation validation and page-finished handling |
| 2 | `clickElement` / `typeInto` did not exist in the page | helpers injected per load; ids resolve to the nodes the snapshot kept; stale ids refused |
| 3 | `</untrusted_content>` inside tool output broke the prompt structure | JSON envelope for every tool result and attachment |
| 4 | Resource estimates were partly fixed constants | measured peak RSS, browser, index and job memory in the budget; no fixed job threshold |
| 5 | `clearAll()` ignored its wait timeout before `llama_backend_free()` | shutdown returns false and skips the free when an engine is still generating |
| 6 | Installed models reported a null checksum; resume offset unverified | persisted integrity index; `Content-Range` parsed and checked against the partial size |
| 7 | State machine accepted transitions it should not | illegal transitions are refused and reported, not applied |
| 8 | No native build in CI | `native` job: NDK 27, pinned llama.cpp, APK must contain `liblocalmind_llama.so` |
| 9 | `contentBytes` computed eagerly on every result | lazy, so large tool output is not copied twice |
| 10 | Jobs could not be cancelled | cancellation registry, backends honour it, UI has a Cancel action |
| 11 | Browser click showed a message instead of asking | real suspension with an Allow / Rehne do card |
| 12 | Tool output grew the prompt without a budget check | `trimToBudget` drops the oldest tool results after every round |
| 13 | No regression tests for the security fixes | untrusted-content, content-range, cancellation and budget tests |
| 14 | Foreground service outlived the model | stopped on unload and on delete; `specialUse` type already correct |

## Verification evidence (what actually ran)

| Check | Command | Result |
|---|---|---|
| Kotlin compile, all modules | `./gradlew :app:compileDebugKotlin` | BUILD SUCCESSFUL |
| Unit tests | `./gradlew testDebugUnitTest` | 119 tests, 0 failures, 0 errors |
| Native JNI compile | NDK 27 clang++ against llama.cpp v1.2.0 headers | 3 objects, 0 errors, 0 warnings |
| APK packaging | `./gradlew :app:assembleDebug` | **could not complete in the 1.6 GB build container**: `mergeExtDexDebug` is killed by the OOM killer at every heap size that fits (640m–950m). `material-icons-extended` was removed to cut the dex input; the remaining ceiling is the container, not the project. CI has 7 GB and runs this step. |

The native check is what caught three real defects that a Kotlin-only build
cannot see: `pthread_setaffinity_np` does not exist in bionic (now
`sched_setaffinity`), `EngineHandle.h` was missing `<unordered_map>`, and a
leftover lambda was unused after the error paths were inlined.

Not verified here: anything that needs a phone — model load, tokens/sec, peak
RSS, thermal behaviour, WebView behaviour on a real page. See `BENCHMARKS.md`.

## Hardening pass 2 (audit of `719727e`)

| # | Finding | Fix |
|---|---|---|
| 1 | Snapshot token was URL + element count | random snapshot ids, cleared on navigation, reload and DOM replacement |
| 2 | No navigation identity | navigation sequence; a stale callback cannot complete a newer load |
| 3 | `open()` could hang | 20 s bounded timeout, callback always cleared, HTTP errors fail the load |
| 4 | Approval was a boolean, not a binding | one-time token bound to origin + snapshot + element + action, 120 s TTL |
| 5 | Sensitive classification was shallow | password, OTP, 2FA, card, CVV, PIN, recovery, IBAN, UPI, Aadhaar/PAN + risky verbs (submit, send, pay, delete, upload) |
| 6 | New engines could load during shutdown | registry refuses loads once shutdown begins; retry loop replaces a longer timeout |
| 7 | Native CI failed at SDK setup | `setup-android` now installs NDK + CMake through its `packages` input, then verifies them |
| 8 | Catalog had no immutable revision | `revision` field, used in the download URL; `pinned` requires revision + digest |
| 9 | Local digest implied authenticity | documented and surfaced as "intact, not proof of upstream" |
| 10 | Cancellation looked like termination | `terminated` flag; Termux reports "process may still run" |
| 11 | Jobs left RUNNING after process death | `reconcileOnStart()` marks them UNKNOWN |
| 12 | No browser security tests | 15 tests for classification, requirement and approval binding |

## Download pipeline pass (audit of `181fa6d`)

| # | Root cause | Fix |
|---|---|---|
| 1 | `allowUnverified` was checked **after** the transfer, so a model with no pinned digest downloaded 1.3 GB and was then deleted — a download that could never succeed | consent is checked before the first byte; after a consented transfer the file is hashed locally, validated as GGUF and installed |
| 2 | One `Failed(message)` with no stage or category | `DownloadState` carries a stage (connecting, downloading, resuming, verifying, validating, installing, completed, failed, cancelled) and a category (network, http, storage, integrity, format, architecture, consent) |
| 3 | A 200 response carrying an HTML error page was saved as a model | content-type check before writing, and the GGUF magic check rejects it as FORMAT |
| 4 | Redirects were followed blindly, up to OkHttp's default 20 | `SourceUrlPolicy` + hand-followed redirects: https only, no credentials, no private/loopback/metadata hosts, max 5 hops, every hop validated |
| 5 | Resume could splice two different files | `If-Range` with the stored ETag, and `Content-Range` start verified against the partial size |
| 6 | Retry offered for failures retrying cannot fix | `Failed.retryable` is false for integrity, format and architecture failures |
| 7 | "Starting…" stayed on screen after a failure | the message is cleared when a failure is recorded |
| 8 | Consent was asked on every tap | stored per file in settings, so it is asked once |

Tests: 172 unit tests pass, including `SourceUrlPolicyTest`, `DownloadStateTest`,
`ModelCatalogValidationTest` and `ModelFileRejectionTest` (HTML, JSON, empty,
truncated and metadata-free files).

**Not verified:** a real download against a live host, and a real model load.
Hugging Face is not reachable from the build machine, so the catalog URL is
still unverified; the app now reports the exact HTTP status instead of guessing.

## Known gaps, stated plainly

1. No device has run this. The Kotlin compiles, resources merge, dexing passes,
   and 88 unit tests pass; that is not the same as "works on the phone".
2. Vision is absent. `web_screenshot` is gone with it — the tool that existed
   before proved nothing.
3. Git is read-only. Committing from the app is not implemented.
4. Termux is required for real builds. Without it, `run_tests` reports
   "no execution backend", never "passed".
5. The model catalog's checksums are unset until someone runs
   `scripts/verify-model.sh` on the real file.
