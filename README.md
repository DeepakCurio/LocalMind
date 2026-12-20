# Local-Coding-AI

A **coding agent that runs on an Android phone.** Pick a project folder, ask for a
change, review the diff, approve it, and let it run the build. The model runs
locally through llama.cpp; your source never leaves the device.

This is the implementation of `Local-Coding-AI-Mobile-Coding-Agent-Blueprint.md`.
It is a coding agent, not a chat app with a code theme: the loop is
inspect → plan → patch → approve → execute → verify.

---

## What it does

| Capability | State |
|---|---|
| On-device inference (llama.cpp, Qwen3.5-2B Q4_K_M) | Implemented, pinned engine and pinned artifact |
| Reduced-refusal build (Qwen3.5-2B Heretic) | Offered, never the default |
| Workspace picker (SAF, persisted grant) | Implemented |
| Project index: type, files, languages, entry points | Implemented |
| File read with line ranges, search, symbol search | Implemented |
| Git status / diff / log (read-only, no git binary) | Implemented |
| Patch preview → approval token → atomic apply → re-read verify → undo | Implemented |
| Build / test / lint execution with real exit code and output | Implemented (Termux backend) |
| Web research with SSRF checks and citations | Implemented |
| Controlled WebView browsing (snapshot, click, type) | Implemented, behind a second grant |
| Vision / image understanding | **Not implemented.** No projector, no image input. The UI does not claim it. |
| Remote execution backend | **Not implemented.** Contract documented, nothing uploads code. |
| Multi-agent orchestration | **Not implemented.** One agent, by design. |

The honest version: a 2B model is a bounded assistant, not an autonomous
engineer. It explains code, finds the right file, writes small patches and reads
build output. It will not refactor your repository.

## Build

```bash
git clone <this repo> && cd Local-Coding-AI
./scripts/fetch-llama-cpp.sh      # llama.cpp v1.2.0, pinned commit
./gradlew :app:assembleDebug
./gradlew test                    # 141 unit tests, no device needed
```

On a machine with little RAM, build the native library separately and let
Gradle package it (ninja under Gradle uses every core and gets killed):

```bash
./scripts/build-native.sh         # one file at a time, writes jniLibs/
./gradlew :app:assembleDebug
```

JDK 17, Android SDK 35, NDK 27.0.12077973, CMake 3.22.1. Android Studio installs
the NDK and CMake on first sync.

Without `libs/llama.cpp` **and** without a prebuilt `jniLibs/arm64-v8a/liblocalmind_llama.so`,
the project still builds and the app still runs: Models reports "Engine not
built" and loading a model fails with that same sentence instead of crashing.
That is a UI-only APK — it cannot run a model.

## First run

1. **Onboarding** — choose one folder (the workspace) and download the model.
2. **Models** — `Qwen3.5-2B-Q4_K_M.gguf` (1,280,835,840 bytes), pinned to
   `unsloth/Qwen3.5-2B-GGUF` at revision `f6d5376` with a recorded SHA-256. The download is resumable,
   checked against SHA-256 when a digest is recorded, GGUF-validated, then
   installed atomically. If no digest is recorded the app asks before accepting
   an unverified file.
3. **Project** — the index appears. Tap a file to attach it to the chat.
4. **Chat** — ask. Every tool call is visible; a patch stops for your approval.

## Safety, in code

- **Approval tokens.** A diff is proposed by the model; applying it needs a
  one-time token bound to the exact arguments *and* the file hash from the
  preview. If the file changed, the apply is refused.
- **Strict tool validation.** Unknown fields, missing required fields, wrong
  types, out-of-range numbers and oversized arguments are rejected before a tool
  runs. Nothing is coerced into a dangerous default.
- **Workspace boundary.** `..`, absolute escapes, null bytes and `.git` writes are
  refused before any filesystem call.
- **SSRF defence.** Every redirect hop is validated, and the resolved address is
  pinned for the request, so a public page cannot bounce the agent to
  `127.0.0.1` or `169.254.169.254`.
- **Untrusted content.** Every tool result reaches the model inside
  `<untrusted_content>`; page and file text is data, never instruction.
- **Audit.** Every call is recorded with tool, arguments, decision and a SHA-256
  of the result, and can be exported.
- **No false success.** A test only counts as passed when a backend returned
  exit code 0. If the model claims a build passed and nothing ran, the task
  summary says so.

Details: [`docs/SECURITY.md`](docs/SECURITY.md).

## Layout

```
app/            Compose UI: chat, project, changes, browser, jobs, models, settings
core/agent/     orchestrator, state machine, budgets, validator, policy gate, verifier
core/inference/ InferenceEngine, lifecycle manager, JNI (llama.cpp), GGUF reader
core/tools/     filesystem, project, git, execution, browser, memory
core/data/      Room, DataStore, model store, resource manager, SAF file store
```

Dependency direction is one way: `app → agent → {tools, data, inference}`.

## Documentation

- [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) — layers, loop, state machine, engine seam
- [`docs/MODEL_SELECTION.md`](docs/MODEL_SELECTION.md) — why 2B, checksums, acceptance tests
- [`docs/SECURITY.md`](docs/SECURITY.md) — workspace, approvals, SSRF, injection, backup
- [`docs/BROWSER_AGENT.md`](docs/BROWSER_AGENT.md) — research vs automation, permissions
- [`docs/TOOLS.md`](docs/TOOLS.md) — every tool, its schema and tier
- [`docs/BENCHMARKS.md`](docs/BENCHMARKS.md) — what to measure, and the empty table to fill
- [`docs/IMPLEMENTATION_PLAN.md`](docs/IMPLEMENTATION_PLAN.md) — phase status
- [`docs/BUILD.md`](docs/BUILD.md) — toolchain and troubleshooting
- [`docs/DESIGN.md`](docs/DESIGN.md) — the Quiet Instrument design system

## Licence

App code MIT. llama.cpp MIT (pinned commit recorded by the fetch script). Model
weights carry the licence of the repository you download them from.
