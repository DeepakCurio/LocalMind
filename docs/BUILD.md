# Build

## Toolchain

| Piece | Version |
|---|---|
| JDK | 17 |
| Android Gradle Plugin | 8.7.3 |
| Gradle | 8.9 (wrapper included) |
| Kotlin | 2.1.0 |
| compileSdk / targetSdk | 35 |
| minSdk | 26 |
| NDK | 27.0.12077973 |
| CMake | 3.22.1 |
| ABI | arm64-v8a only |

32-bit ARM is not built: a 2.78 GB model does not fit a 4 GB address space, so
an `armeabi-v7a` APK could never load one.

## Steps

```bash
./scripts/fetch-llama-cpp.sh     # clones llama.cpp into libs/llama.cpp
./gradlew :app:assembleDebug
```

The APK lands in `app/build/outputs/apk/debug/`.

`scripts/fetch-llama-cpp.sh` accepts a tag:

```bash
LLAMA_CPP_TAG=b4900 ./scripts/fetch-llama-cpp.sh
```

If you skip the fetch entirely, the project still builds and the app still
runs. Models then reports "Engine not built" and loading a model throws
`EngineUnavailableException` with that same sentence.

## Vulkan

```bash
./gradlew :app:assembleDebug -Plocalmind.vulkan=true
```

First build is slow (shaders are compiled). On a Mali-G615 the blueprint's
estimate is 10–14 tok/s against 6–9 on CPU. `n_gpu_layers` is 99 by default; set
it to 0 in Settings to force CPU.

## Tests

```bash
./gradlew test
```

Pure-logic tests only, no device needed: the stream parser (including tags split
across tokens), the unified-diff applier, `PathGuard`, BM25 ranking, the policy
gate, the refusal detector and the CPU-list parser.

## Troubleshooting

**`llama.cpp not found at ...`** — run the fetch script, or sync Gradle again
after it finishes.

**`CMake Error: could not find NDK`** — open the project in Android Studio once;
it installs NDK 27 and CMake 3.22.1 to the paths `local.properties` expects.

**Native compile errors about a renamed function** — the CMake file probes for
the common renames, but a very new llama.cpp can add more. Check
`llama.h` for the current name and extend the `#if defined(LM_HAVE_...)` block in
`llama_jni.cpp`.

**App killed while loading a model** — the model is bigger than free RAM.
`Models` shows free memory and marks a download "tight" or "too big" before you
start. Lite mode (IQ4_XS + 2048 context) exists for this.

**Download 404** — the file name on Hugging Face changed. Edit
`core/data/src/main/java/dev/localmind/data/model/ModelCatalog.kt` and put the
real file name (or a direct URL) in `fileName` / `source`.

**No share sheet after `fs_share`** — the FileProvider authority is
`${applicationId}.files`; if you rename the application id, the manifest and
`AndroidSharer` both derive it from `packageName`, so no change is needed unless
you hardcoded it somewhere.

## Release build

```bash
./gradlew :app:assembleRelease
```

Minified with the ProGuard rules in `app/proguard-rules.pro`, which keep the JNI
bridge (`NativeLlama`) and its `native` method names — R8 renames them
otherwise and every JNI call fails with `UnsatisfiedLinkError`.
