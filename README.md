<p align="center">
  <img src=".github/assets/banner.png" alt="LocalMind — a coding agent that runs on your phone" width="100%">
</p>

<p align="center">
  <a href="../../releases/latest"><img alt="Download the APK" src="https://img.shields.io/badge/%E2%AC%87%20Download%20APK-LocalMind%201.0.0-58A6FF?style=for-the-badge&labelColor=1A1918"></a>
</p>

<p align="center">
  <a href="#install"><b>Install</b></a> &nbsp;·&nbsp;
  <a href="#what-it-does"><b>What it does</b></a> &nbsp;·&nbsp;
  <a href="#safety-in-code"><b>Safety</b></a> &nbsp;·&nbsp;
  <a href="#build-from-source"><b>Build</b></a> &nbsp;·&nbsp;
  <a href="docs/"><b>Docs</b></a>
</p>

<p align="center">
  <img alt="Android 8+" src="https://img.shields.io/badge/Android-8%2B-58A6FF?style=flat-square&labelColor=1A1918">
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-2.1-58A6FF?style=flat-square&labelColor=1A1918">
  <img alt="llama.cpp" src="https://img.shields.io/badge/llama.cpp-on--device-5FBF8F?style=flat-square&labelColor=1A1918">
  <img alt="License" src="https://img.shields.io/badge/License-Apache--2.0-58A6FF?style=flat-square&labelColor=1A1918">
  <img alt="Tests" src="https://img.shields.io/badge/tests-349%20passing-5FBF8F?style=flat-square&labelColor=1A1918">
</p>

---

**A coding agent that runs on your phone, on your model, without your code leaving the device.**

LocalMind is an **Android coding agent with an on-device LLM** — llama.cpp running
Qwen3.5-2B on your phone. It reads a real project, explains it, writes a small
patch, shows you the diff before anything changes, and only says a test passed when
a test actually ran. Local AI, offline, private: no account, no API key, no server,
nothing uploaded.

It is a coding agent, not a chat app with a code theme. The loop is
**inspect → plan → patch → approve → execute → verify**.

---

## What it does

<p align="center">
  <img src=".github/assets/demo.gif" alt="Ask a question; the agent reads the file, shows the tool, answers" width="78%">
</p>

| Capability | State |
|---|---|
| On-device inference (llama.cpp, Qwen3.5-2B Q4_K_M) | Works, pinned engine and pinned artifact |
| Reduced-refusal build (Qwen3.5-2B Heretic) | Offered, never the default |
| Project folder access through Android's picker (SAF) | Works, grant survives a restart |
| Download and LocalModel folders by absolute path | Works, after the user grants all-files access |
| Project index: type, files, languages, entry points | Works |
| File read with line ranges, search, symbol search | Works |
| Git status / diff / log (read-only, no git binary) | Works |
| Patch preview → approval → atomic apply → re-read verify → undo | Works |
| Build / test / lint with the real exit code and output | Works, through Termux |
| Web research with SSRF checks and sources | Works, when internet is switched on |
| Controlled WebView browsing (snapshot, click, type) | Works, behind a second grant |
| API discovery and probing (`api_discover`, `api_probe`) | Works, GET only |
| Vision / image understanding | **Not implemented.** No projector, no image input. The UI does not claim it. |
| Remote execution | **Not implemented.** Nothing uploads code. |
| Multi-agent orchestration | **Not implemented.** One agent, by design. |

The honest version: a 2B model is a bounded assistant, not an autonomous engineer.
It explains code, finds the right file, writes small patches and reads build
output. It will not refactor your repository.

---

## Install

Download the APK from the [Releases](../../releases) page and install it. Android 8
(API 26) or newer, arm64.

The APK is debug-signed and published from this repository's releases; there is no
Play Store listing. First launch needs one download — the model — about 1.3 GB,
from the publisher's own repository.

---

## First run

1. **Models** — pick `Qwen3.5-2B-Q4_K_M.gguf` (1,280,835,840 bytes), pinned to
   `unsloth/Qwen3.5-2B-GGUF` at a fixed revision with a recorded SHA-256. The
   download is resumable, checked against the digest, validated as GGUF, then
   installed atomically. Without a recorded digest the app asks first.
2. **Workspace** — pick a project folder, or just use `Download` and `LocalModel`,
   which the agent may open after you grant all-files access.
3. **Chat** — ask. Every tool call is visible while it runs; a patch stops for your
   approval; the diff is shown before anything is written.

Settings has an eight-category index: General, AI & Model, Agent, Workspace,
Network & Browser, Storage & Data, Diagnostics, About.

---

## Build from source

```bash
git clone https://github.com/DeepakCurio/localmind.git
cd localmind

./scripts/fetch-llama-cpp.sh      # llama.cpp, pinned commit
./gradlew :app:assembleDebug
./gradlew test                    # JVM unit tests, no device needed
```

JDK 17, Android SDK 35, NDK 27.0.12077973, CMake 3.22.1.

On a machine with little RAM, build the native library separately and let Gradle
package it — ninja under Gradle uses every core and gets killed:

```bash
./scripts/build-native.sh         # one file at a time, writes jniLibs/
./gradlew :app:assembleDebug
```

Without `libs/llama.cpp` **and** without a prebuilt
`jniLibs/arm64-v8a/liblocalmind_llama.so` the project still builds and the app still
runs: Models says "Engine not built" and loading a model fails with that same
sentence instead of crashing. That is a UI-only APK — it cannot run a model.

---

## Safety, in code

- **Approval tokens.** A diff is proposed by the model; applying it needs a
  one-time token bound to the exact arguments *and* the file hash from the preview.
  If the file changed in between, the apply is refused.
- **Strict tool validation.** Unknown fields, missing required fields, wrong types,
  out-of-range numbers and oversized arguments are rejected before a tool runs.
- **Workspace boundary.** `..`, absolute escapes, null bytes and `.git` writes are
  refused before any filesystem call.
- **Secrets are not readable.** `.env`, `id_rsa`, keystores and the like are refused
  by path, in reads, listings and search — not merely hidden from the index.
- **Scoped rules.** A `.localmind-rules` file in the workspace can mark paths
  `approval`, `read-only` or `deny`; the last matching rule wins.
- **SSRF defence.** Every redirect hop is validated and the resolved address is
  pinned for the request, so a public page cannot bounce the agent to `127.0.0.1`
  or `169.254.169.254`.
- **Untrusted content.** Tool results are structured data; page and file text is
  never treated as an instruction.
- **Thermal pause.** A long run pauses between rounds when the battery passes
  43 °C and resumes by itself below 39 °C. The model stays loaded; nothing is
  killed.
- **Audit.** Every call is recorded with tool, arguments, decision and a SHA-256 of
  the result, and can be exported.
- **No false success.** A test counts as passed only when a backend returned exit
  code 0. If the model claims a build passed and nothing ran, the summary says so.

Details: [`docs/SECURITY.md`](docs/SECURITY.md).

---

## Layout

```
app/            Compose UI: chat, project, changes, browser, jobs, models, settings
core/agent/     orchestrator, state machine, budgets, validator, policy gate, verifier
core/inference/ InferenceEngine, lifecycle manager, JNI (llama.cpp), GGUF reader
core/tools/     filesystem, project, git, execution, browser, memory
core/data/      Room, DataStore, model store, resource manager, SAF file store
```

Dependency direction is one way: `app → agent → {tools, data, inference}`.

---

## Documentation

- [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) — layers, loop, state machine, engine seam
- [`docs/MODEL_SELECTION.md`](docs/MODEL_SELECTION.md) — why 2B, checksums, acceptance tests
- [`docs/MODEL_LICENSES.md`](docs/MODEL_LICENSES.md) — model provenance and licensing
- [`docs/SECURITY.md`](docs/SECURITY.md) — workspace, approvals, SSRF, injection, backup
- [`docs/TOOLS.md`](docs/TOOLS.md) — every tool, its schema and tier
- [`docs/BROWSER_AGENT.md`](docs/BROWSER_AGENT.md) — research vs automation, permissions
- [`docs/BUILD.md`](docs/BUILD.md) — toolchain and troubleshooting
- [`docs/DESIGN.md`](docs/DESIGN.md) — the Quiet Instrument design system
- [`docs/UI_UX_AUDIT.md`](docs/UI_UX_AUDIT.md) and [`docs/UI_UX_REVIEW_1.12.3.md`](docs/UI_UX_REVIEW_1.12.3.md) — what was measured and fixed
- [`docs/LATENCY_AUDIT.md`](docs/LATENCY_AUDIT.md) — where model-call time goes
- [`docs/DEAD_CODE.md`](docs/DEAD_CODE.md) — what is unused and what was removed
- [`docs/COMPETITOR_RESEARCH.md`](docs/COMPETITOR_RESEARCH.md) — four other Android coding agents
- [`docs/BENCHMARKS.md`](docs/BENCHMARKS.md) — what to measure, and the empty table to fill

## Project policies

- [`LICENSE`](LICENSE) — Apache License 2.0 for original project materials
- [`NOTICE`](NOTICE) and [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md) — third-party attribution
- [`PRIVACY.md`](PRIVACY.md) — what the app does with your data
- [`SECURITY.md`](SECURITY.md) — vulnerability reporting
- [`CONTRIBUTING.md`](CONTRIBUTING.md) and [`DCO`](DCO) — contribution process and sign-off
- [`CODE_OF_CONDUCT.md`](CODE_OF_CONDUCT.md) — community standards

---

## License

Original project materials in this repository are licensed under Apache-2.0; see
[`LICENSE`](LICENSE). This license does not relicense third-party dependencies,
llama.cpp, model weights, or other external artifacts — their terms remain
separate. See [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md), [`NOTICE`](NOTICE)
and [`docs/MODEL_LICENSES.md`](docs/MODEL_LICENSES.md).

## Credits

Built by [Deepak Danodia](https://github.com/DeepakCurio). Inference by
[llama.cpp](https://github.com/ggml-org/llama.cpp) (MIT). Model weights by Qwen via
[unsloth](https://huggingface.co/unsloth) (Apache-2.0). Type by
[JetBrains Mono](https://github.com/JetBrains/JetBrainsMono) (OFL).
