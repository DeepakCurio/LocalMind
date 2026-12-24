# Competitor research — Android coding agents

Verified 2026-12-20 from the repositories themselves (GitHub pages, release notes,
feature docs). Stars and claims are the projects'; the "verified" column is what
the source and release notes actually show.

## The four

| | PocketCode | AndroidHarness | PhoneCode | OpenCode Mobile |
|---|---|---|---|---|
| Repo | `M1ssbe4r/PocketCode` | `Sanuu7/AndroidHarness` | `dttdrv/phonecode` | `Eslamasabry/opencode-mobile-next` |
| Stars | 5 | 335 | 14 | 248 |
| Created | 2026-08-26 | 2026-08-23 | 2026-06-24 | 2026-09-02 |
| Latest activity | commit 2026-08-26 (listed inactive) | v4.1-release, 25 Nov | v0.8.7, 24 Sep | v3.0.8, 09 Dec |
| Licence | **none declared** | MIT | Apache-2.0 | MIT |
| UI | React Native | Kotlin + Compose | Kotlin + Compose | Kotlin (was Flutter) |
| Agent runtime | Node sidecar on device, DeepSeek Harness base | Kotlin, native | Kotlin, 4 modules, pure-JVM core | Linux (proot/Ubuntu) running external CLIs |
| **Local GGUF model** | no — provider over HTTPS | **yes**, plus keyless and cloud providers | no — cloud providers only | no — remote agents |
| Shell | Node/PTY in-app | Shizuku, wireless ADB, root, Termux, toybox | Alpine/PRoot (sideload), QEMU (Play plan) | built-in Ubuntu, no Termux |
| On-device Android build | **yes** — `android_build` + `android_install` | yes (build & test dashboard) | no | no |
| Workspace | SAF-like capability provider | SAF + all-files option | linked folders, per-project | app-internal projects |
| Diff / approval | tool approval | diff + undo per chat | diff + approval, plan/build modes | diff + approve from notification/widget |
| Git | no | GitHub device flow, commit/push/PR | Git + GitHub device flow | Git + commit |
| Tests claimed | smoke scripts | — | 310 native + 11 instrumentation | — |
| RAM need | not stated | not stated | not stated | ~1.8 GB + 210 MB download |

## What is genuinely implemented, per the sources

- **PocketCode**: device-side Gradle build and system-installer handoff are real
  and documented in detail, but the SDK/JDK staging is deliberately **not** in the
  repo, so a clean checkout builds a "shell-only" APK. No licence file.
- **AndroidHarness**: the widest feature set of the four — local GGUF models,
  Shizuku/ADB shell, subagents, `/goal` loops, 21 languages, MCP. It is also the
  only one that runs a local model *and* a real shell.
- **PhoneCode**: the most conservative engineering. Pure-JVM agent/tools/provider
  modules with unit tests, bounded tools, keystore-held keys, and a release gate
  that blocks Play until the VM boundary passes. No local model.
- **OpenCode Mobile**: a launcher for other agents (Claude Code, Codex, OpenCode 2)
  inside an Ubuntu container. Its own README says the phone needs ~2 GB of memory
  and the first setup downloads ~210 MB.

## What this app should take

1. **Context-window gauge and compaction** (PhoneCode). We have a budget and an
   assembler but the user cannot see how full the window is. Cheap to add to the
   chat stat line.
2. **Project instruction files** (PhoneCode reads bounded `AGENTS.md` /
   `CLAUDE.md`). This fits our workspace exactly: one bounded file at the root,
   injected as a context block, never executed.
3. **Per-turn change summary** (AndroidHarness). We have a diff preview; a
   one-line "3 files, +40 −12" before the approval card would make the decision
   faster.
4. **Tool-card input/output inspection** (all four). We show tool results; showing
   the arguments too would answer "what did it actually ask for?".

## What this app should not take

1. **In-app Linux (PRoot/QEMU)**. 210–500 MB of runtime plus an emulated CPU on a
   device that is already holding a 1.3 GB model. It would make the app unusable
   on the phones this app targets.
2. **Root, Shizuku, wireless ADB**. Each one is a large permission surface for a
   shell we do not need: the app's value is that a coding agent works without
   handing over the device.
3. **Twenty model providers**. Local-first is the product. A provider list would
   turn a private tool into a key manager.
4. **On-device Android builds** (PocketCode). Impressive, and out of scope: it
   needs an SDK staging bundle measured in hundreds of MB.

## Where this app is ahead

- **Local model by default**, verified artifact with a pinned SHA-256, and a
  reduced-refusal option that is offered but never the default.
- **Deterministic policy outside the model**: `PolicyGate`, approval tokens, stale
  patch hashing, and a path-based secret policy that the file tools cannot bypass.
- **No shell at all**, so the security story is "the agent can only touch the one
  folder you picked".

## Caveats

Star counts and README claims were read, not benchmarked. None of these four was
installed or run; the comparison is of documented and source-visible behaviour.
