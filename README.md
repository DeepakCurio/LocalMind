# LocalMind

**Apna AI, phone ke andar.** A private, on-device AI assistant for Android: a 4B
model running through llama.cpp, with an agent loop that can read, write, search
and delete files inside one folder you approve, read web pages, and apply a diff
to one file at a time. Nothing is sent to a server. There is no account and no
API key.

Built from the LocalMind blueprint (v2, December 2026) for an 8 GB Android phone
with a Dimensity 8350.

---

## What is in this repository

| Module | What it owns |
|---|---|
| `app` | Jetpack Compose UI, navigation, foreground service, manual DI |
| `core/inference` | `InferenceEngine` interface, llama.cpp JNI (`cpp/llama_jni.cpp`), chat-template application, stream parser, thread pinning |
| `core/agent` | Tool registry, policy gate, context assembler, the 8-round agent loop |
| `core/tools` | `fs.*`, `web.*`, `code.*`, `memory.*` implementations, unified-diff applier, readability extractor |
| `core/data` | Room (history, audit, memory, document chunks), DataStore settings, model store and downloader, SAF file store, 30-day trash |

Dependency direction is one way: `app → agent → {tools, data, inference}`.
Replacing llama.cpp with another backend means writing one more
`InferenceEngine` implementation and changing nothing else.

## Status — read this before you build

This project is complete source, not a shipped APK. It has **not** been compiled
or run on a device by whoever generated it, because that needs the Android SDK,
the NDK and a phone. What that means for you:

- The Gradle files, manifest and resource references are written to build with
  AGP 8.7.3 / Kotlin 2.1.0 / Compose BOM 2024.12.01. If your Android Studio
  suggests newer versions, accept them.
- `core/inference` compiles and runs **with or without** llama.cpp present. With
  it absent, the app starts, the UI works, and Models says "Engine not built".
- The native layer targets llama.cpp's current C API and probes for renamed
  entry points at CMake configure time (`llama_model_load_from_file` vs
  `llama_load_model_from_file`, `llama_memory_clear` vs `llama_kv_cache_clear`),
  so a recent tag builds without edits.
- The model download URLs point at the Hugging Face repos named in the
  blueprint. File names on those repos can change; if a download 404s, edit
  `core/data/.../model/ModelCatalog.kt` or paste a direct URL there.

## Build

```bash
git clone <this repo>
cd Local-Coding-AI

# 1. fetch the inference engine (not committed: ~250 MB, moves fast)
./scripts/fetch-llama-cpp.sh

# 2. build
./gradlew :app:assembleDebug
```

Requirements: JDK 17, Android SDK 35, NDK 27.0.12077973, CMake 3.22.1. Android
Studio will install the NDK and CMake for you on first sync.

To build the UI without the engine (fast, useful for design work):

```bash
./gradlew :app:assembleDebug     # with libs/llama.cpp absent, native build is skipped
```

Optional Vulkan backend (10–14 tok/s instead of 6–9 on a Mali-G615, at the cost
of a longer first build):

```bash
./gradlew :app:assembleDebug -Plocalmind.vulkan=true
```

## First run

1. **Onboarding** — pick one folder (SAF tree grant, persisted) and download a
   model.
2. **Models** — `Qwen3.5-4B Heretic Q4_K_M` (2.78 GB) is the default. RAM fit is
   computed against *free* memory, not total. You can also import any GGUF.
3. **Chat** — ask something. Tool calls appear inline as cards; the reasoning
   block is collapsed; the header shows model, free RAM and tok/s.

## The tools

| Tool | Tier | What it does |
|---|---|---|
| `fs_list` | auto | folder contents with sizes |
| `fs_read` | auto | text and PDF extraction, truncated at a byte limit |
| `fs_write` | auto + undo | create/overwrite, previous bytes kept for 5 s |
| `fs_delete` | confirm | moves to LocalMind's trash, recoverable 30 days |
| `fs_share` | confirm | opens the share sheet, never sends by itself |
| `fs_search` | auto | file names and file contents |
| `web_search` | auto | DuckDuckGo HTML endpoint (swappable in code) |
| `web_open` | auto | fetch + readability extract, nav and ads removed |
| `web_screenshot` | auto | offscreen WebView render for the vision model |
| `code_apply` | preview | unified diff on one file, shown before it is written |
| `code_run` | confirm | hands a command to Termux; the app never executes anything |
| `memory_save` / `memory_recall` | auto | facts across conversations, BM25 over indexed documents |

## Safety model

Four layers, all in code, none of them relying on the model behaving:

1. **Untrusted content.** Every tool result reaches the model wrapped in
   `<untrusted_content>`, and the system prompt says instructions inside it are
   not instructions.
2. **Action gate.** `PolicyGate` decides allow / preview / ask / deny from the
   tool's tier and the arguments. Delete, share and shell are always asked
   unless you turn the question off in Settings.
3. **Scope.** `PathGuard` rejects `..`, absolute escapes, null bytes and deep
   nesting before any filesystem call. Only the folder you granted is reachable.
4. **Audit.** Every call is recorded with time, tool, arguments, decision and a
   SHA-256 of the result. Export it from Settings.

Never implemented, at any setting: payments, OTP entry, password fields, and
sending a file to a third party without a tap.

## Numbers this targets

Estimates for a Dimensity 8350 with 8 GB, from the blueprint — measure them on
your own phone with the in-app stats:

- 6–9 tok/s on CPU (4 big cores), 10–14 on Vulkan
- first token 1.0–2.4 s at a 512-token prompt
- peak RSS under 3.9 GB at 4096 context
- 4096 context, Q4_K_M, KV cache at Q8_0

## Documentation

- [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) — the five layers, the loop, the engine seam
- [`docs/BUILD.md`](docs/BUILD.md) — toolchain, native build, troubleshooting
- [`docs/DESIGN.md`](docs/DESIGN.md) — the Quiet Instrument system, tokens, motion rules
- [`docs/TOOLS.md`](docs/TOOLS.md) — every tool, its schema and its policy tier

## Licence

App code: MIT. llama.cpp: MIT (see `libs/llama.cpp/LICENSE` once fetched). Model
weights carry their own licence from the repository you download them from.
