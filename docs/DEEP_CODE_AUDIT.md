# Deep code audit — ledger

Baseline `9f24618` (1.2.0 + audit docs). Branch `audit/workspace-and-file-security`.

This is a ledger of what was read, what was found, and what was done. A file is
listed as read in full only if it was.

## Inventory

| Category | Count |
|---|---|
| Tracked files | 1,180 |
| Kotlin source (main) | 123 files, ~16,400 lines |
| Kotlin tests | 12 files |
| C++ | 4 files (`llama_jni.cpp` and headers) |
| Docs | 23 |
| Gradle/config | 9 |
| Excluded from code review | `build/`, `.gradle/`, `libs/llama.cpp/` (vendored 286 MB), `app/src/main/jniLibs/` (built `.so`), `*.apk`, `res/font/*.ttf` |

## Ledger

| File | Purpose | Inspected | Findings | Status |
|---|---|---|---|---|
| `core/data/.../files/FileStore.kt` | the only path into the workspace | full | SEC-001 (read had no secret check), SEC-002 (search returned secrets), WS-001 (revoked reads as missing) | SEC-001/002 **fixed**, WS-001 deferred |
| `core/data/.../files/PathGuard.kt` | traversal guard | full | none — segments reject `..` and absolute paths | clean |
| `core/tools/.../filesystem/FsTools.kt` | `fs_read`/`fs_list`/`fs_search` | full | all three relied on FileStore alone; no local policy | fixed at FileStore, the shared choke point |
| `core/tools/.../project/ProjectIndexer.kt` | bounded index + symbol search | full | had secret/ignore rules the tools did not share | rules moved to `WorkspaceFilePolicy` |
| `core/data/.../files/WorkspaceFilePolicy.kt` | **new** — one classifier | new file | — | added |
| `core/agent/.../ContextAssembler.kt` | prompt + budget | full | no workspace fact in the prompt (AG-001) | **fixed** |
| `core/agent/.../AgentOrchestrator.kt` | task loop, budgets, approval | full | — | passes workspace state now |
| `core/agent/.../TaskPlanner.kt` | intent classification | full | English-only, negation-blind, GENERAL unreachable (AG-002) | deferred with reason |
| `core/agent/.../PolicyGate.kt` | authorisation | full | unchanged, still the authority | clean |
| `app/.../ui/chat/ChatViewModel.kt` | send flow | full | no workspace preflight (WS-001 dependency) | deferred |
| `app/.../ui/project/ProjectScreen.kt` | folder picker + attach | full | no empty/revoked states (WS-001, WS-002) | deferred |
| `app/.../ui/settings/SettingsScreen.kt` | settings | full (rewritten in 1.2.0) | — | clean |
| `core/data/.../settings/SettingsRepository.kt` | persistence | full | — | clean |
| `core/data/.../model/ModelDownloader.kt` | transfer | full | — (B5/B6/B8 fixed in 1.1.0) | clean |
| `core/inference/.../LlamaEngine.kt` | generation | full | — (B2 fixed in 1.1.0) | clean |
| `core/inference/src/main/cpp/llama_jni.cpp` | JNI | **partial** — the completion and load paths only | B3 (native prompt trim) still a backstop | partial |

## Findings summary

| ID | Severity | Finding | Status |
|---|---|---|---|
| SEC-001 | P0 | `fs_read` could read `.env`, keys and keystores by path | **fixed** + 6 tests |
| SEC-002 | P1 | `fs_search` returned snippets of secret files | **fixed** |
| AG-001 | P1 | the model asked the user for a folder path (no workspace fact in the prompt) | **fixed** |
| WS-001 | P1 | revoked folder access reported as "No such file" | deferred (needs recovery UI) |
| AG-002 | P1 | planner is English-only and negation-blind | deferred (needs a real classifier) |
| WS-002 | P2 | an empty or wrong folder looks like an empty project | deferred |
| WS-003 | P2 | no `.gitignore` support | deferred (needs a library or a careful parser) |
| AG-003 | P2 | task classification not visible in the UI | deferred |

## Not audited

`llama_jni.cpp` beyond the completion and load paths; the browser stack
(`SafeFetcher` was covered in the 1.1.0 audit); the tool implementations other
than the filesystem ones; the Compose layout of screens other than Settings.

## Method

Every finding above came from reading the file and tracing the call path. The
static greps (`grep -rn "secret"`, `grep -rn "bypass karna"`) were used to *find*
candidates, never to conclude one — a search hit is a place to look, not a
finding.
