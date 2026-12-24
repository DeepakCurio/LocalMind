# Bug-fix pass — 1.12.1

Baseline: `main` at `7d36d73` (1.12.0). Every finding below was read in the
source, traced through its call path, and — where a test could pin it — proven by
a test that failed before the fix and passes after it.

This pass also ran the build and the test suite for the first time in this
environment: JDK 17, Android SDK 35, `./gradlew testDebugUnitTest`.
**347 tests, 0 failures** (335 before, 12 new), and `:app:assembleDebug`
packages the debug APK.

## Findings

| ID | Severity | Finding | Where | Status |
|---|---|---|---|---|
| P1 | P1 | A `<tool_call>` or `<think>` that arrives in the same token piece as the prose before it was printed as text: the parser stripped the prose and then fell through to the "literal `<`" branch instead of re-checking for a tag. The tool call was lost and the model's reasoning leaked into the answer. | `core/inference/.../ChatStreamParser.kt` | **fixed** + 2 tests |
| P1 | P1 | The thermal pause was invisible. The loop emitted `StateChanged(state, "Phone is 44°C — paused until it cools…")`, but `ChatViewModel` kept only `event.state` and dropped the detail, and no screen drew it. The pause the 1.12.0 commit describes read as a hang. | `ChatViewModel.kt`, `ChatScreen.kt`, `Activity.kt` | **fixed** |
| P1 | P1 | `streaming` could stick at `true` forever. If the orchestrator flow threw (engine death, a cancelled flow, a bad read), `send()` never reached the line that clears it, so the composer showed Stop and `send()` refused every later message until a new chat. | `ChatViewModel.kt` | **fixed** |
| P1 | P1 | Scoped workspace rules (`.localmind/rules`) were read once per process and never again: the cache flag was set on the first read and never cleared. A newly picked folder ran under the previous folder's deny / read-only rules, and a new folder's own rules were never loaded. | `FileStore.kt` | **fixed** |
| P2 | P2 | Absolute-path roots (Download / LocalModel) worked for `read`, `list` and `write` only. `exists`, `sha256`, `lineCount` and `delete` resolved through the SAF tree, so: `fs_write` over an existing Download file was recorded as "Created" with no previous content, and **Undo deleted the file** instead of restoring it; `fs_share` said "No such file"; `fs_delete` deleted through a mangled relative path and failed with a wrong "No such file". | `FileStore.kt`, `FsTools.kt` | **fixed** |
| P2 | P2 | After any failed task the loop called `moveTo(VERIFY)` unconditionally. `MODEL_ERROR`, `TOOL_ERROR` and `BUDGET_EXCEEDED` are terminal and cannot move to `VERIFY`, so every failure also emitted a `"refused transition … -> VERIFY"` event. | `AgentOrchestrator.kt` | **fixed** + test |
| P2 | P2 | A round budget that ran out before the first `EXECUTE` (the deadline check runs before the first round) could not move `PLAN -> BUDGET_EXCEEDED`; the transition was refused and the task then reported `COMPLETE`. | `AgentState.kt` | **fixed** + test |
| P2 | P2 | The pre-send preflight planned with hardcoded `6 / 10` rounds while the orchestrator used the user's `toolRoundsOrdinary` / `toolRoundsComplex`, so the two plans could disagree. | `ChatViewModel.kt` | **fixed** |
| P3 | P3 | `AppRoot` built four view models with the Activity context. A ViewModel outlives the Activity, so that kept it alive across rotation and tab changes. | `AppRoot.kt` | **fixed** |
| P3 | P3 | The `EXECUTE` state detail repeated the round number that `RoundStarted` already carries, which would have duplicated the "step N of M" line once the detail is shown. | `AgentOrchestrator.kt` | **fixed** |

## Not changed (noted, not a confirmed defect)

* `TaskCommands.run` never passes a working directory to `ExecutionCoordinator`,
  so a Termux build runs in Termux's own directory rather than the workspace.
  The workspace is a SAF tree with no absolute path, so there is nothing correct
  to pass yet — a design gap, not a one-line fix.
* `ProjectIndexer` keeps its own copy of the ignore/secret rules next to
  `WorkspaceFilePolicy`. The two agree today; a future rule added to one will
  not reach the other.
* `TermuxBackend` sends `RUN_COMMAND_WORKDIR` as an empty string. Termux's own
  handling of an empty value was not verified here.

## Verification

* `./gradlew testDebugUnitTest` — 347 tests, 0 failures (JDK 17, SDK 35).
* `./gradlew :app:assembleDebug` — debug APK built.
* New tests: `ChatStreamParserTest` (a tool call and a think block that follow
  prose in the same piece), `AgentStateTest` (`PLAN -> BUDGET_EXCEEDED` allowed,
  failure states cannot move to `VERIFY`). Both parser tests failed before the
  fix with the exact symptom (no `ToolCall`; the reasoning came back as text).
* Not verified on a device: the thermal pause message on screen, the
  Download-folder undo, and the scoped-rules reload after picking a new folder
  all need an Android runtime.
