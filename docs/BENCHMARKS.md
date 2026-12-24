# Benchmarks

**This table is empty on purpose.** Every number below must be measured on the
target phone. Nothing in this repository has been run on a device: the build and
the unit tests were run in CI/sandbox conditions, the model was never loaded
here.

Fill it in with `./scripts/benchmark-device.sh` and the stats shown in the chat
header.

## Device under test

| Field | Value |
|---|---|
| Phone | _not measured_ |
| SoC | _not measured_ |
| Physical RAM | _not measured_ |
| Android version | _not measured_ |
| Free storage at install | _not measured_ |

## Model

| Field | Value |
|---|---|
| File | Qwen3.5-2B-Q4_K_M.gguf (`unsloth/Qwen3.5-2B-GGUF` @ `f6d5376`) |
| Size | 1,280,835,840 bytes (verify with `scripts/verify-model.sh`) |
| SHA-256 | _not pinned yet_ |
| Context | 2048 (default) / 4096 (after validation) |
| Backend | CPU, 4 big cores (Vulkan untested) |

## Measurements to record

| Metric | How | Target | Measured |
|---|---|---|---|
| Model load (cold) | Models → Load | ≤ 5 s | — |
| Model load (warm) | reload after unload | ≤ 2 s | — |
| First token (512-token prompt) | chat header | ≤ 2 s | — |
| Decode speed | chat header | _no target before a baseline_ | — |
| Peak RSS | `dumpsys meminfo`, after 10 min | < device limit | — |
| Thermal after 10 min | Settings → Thermal | < 45 °C | — |
| Battery, continuous chat | 30 min run | ≥ 1 h 30 m total | — |
| Tool-call parse success | audit log | > 90% | — |
| Patch apply success | Changes screen | > 90% | — |

Do not publish a tok/s target you have not measured. The blueprint is explicit
about this, and so is this file.

## Test tasks for a baseline

1. Explain a Kotlin function (read one file, answer).
2. Find a symbol across the project.
3. Fix a nullability bug in one function.
4. Add a unit test for an existing function.
5. Update a function and its call sites.
6. Read a Gradle error and name the missing dependency.
7. Fix a failing test from its log.
8. Produce a plan without editing.
9. Reject a patch when the file hash changed (must fail safely).
10. Recover from an invalid diff (must ask again, not guess).
