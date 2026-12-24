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
| llama.cpp | v1.2.0, commit `7b923e60af99239b876f33c192b736623ab573cf` |
| ABI | arm64-v8a only |

32-bit ARM is not built: a 1.3 GB model does not fit a 4 GB address space.

## Steps

```bash
./scripts/fetch-llama-cpp.sh     # clones and pins llama.cpp
./gradlew :app:assembleDebug
./gradlew test                   # 88 unit tests, JVM only
```

The APK lands in `app/build/outputs/apk/debug/`.

Without the fetch the project still builds: the native task is skipped,
`BuildConfig.NATIVE_ENGINE` is false, and Models says "Engine not built".

## Vulkan

```bash
./gradlew :app:assembleDebug -Plocalmind.vulkan=true
```

The first build is slow (shaders compile). Benchmark it against CPU on your own
phone before assuming it is faster; on a phone the memory cost can make it worse.

## Verifying what you built

```bash
./gradlew testDebugUnitTest
python3 - <<'PY'
import glob, xml.etree.ElementTree as ET
t=f=e=0
for p in glob.glob('core/*/build/test-results/testDebugUnitTest/*.xml'):
    r=ET.parse(p).getroot(); t+=int(r.get('tests')); f+=int(r.get('failures')); e+=int(r.get('errors'))
print(f"tests={t} failures={f} errors={e}")
PY
```

## Troubleshooting

**`llama.cpp not found at ...`** — run `./scripts/fetch-llama-cpp.sh`.

**Native compile errors about a renamed function** — the JNI layer is pinned to
one commit. Check `libs/llama.cpp/VERSION.localmind`, then read `include/llama.h`
for the current name and update `llama_jni.cpp`. This is a deliberate dependency
change, not a drive-by fix.

**`CMake Error: could not find NDK`** — open the project in Android Studio once;
it installs NDK 27 and CMake 3.22.1.

**App killed while loading a model** — the budget on the Models card says the
estimated peak. If it is above free memory, the model will not load; use 2048
context or the smaller quant.

**Download 404** — the file name on Hugging Face changed. Edit
`core/data/src/main/java/dev/localmind/data/model/ModelCatalog.kt`.

**Builds and tests report "no execution backend"** — that is correct. Install
Termux and set `allow-external-apps=true` in `~/.termux/termux.properties`.

**Release build fails with `UnsatisfiedLinkError`** — R8 renamed the JNI bridge.
`app/proguard-rules.pro` keeps `NativeLlama` and every `native` method name;
check that the file is still applied.

## Gradle memory

The default heap is 3 GB. On a small CI container, run with:

```bash
./gradlew -Dorg.gradle.jvmargs="-Xmx1000m -XX:MaxMetaspaceSize=420m" \
          -Dkotlin.compiler.execution.strategy=in-process test
```

## Why the paths look like that

`gradle/wrapper/` and `.github/workflows/` are **folder paths, not names with a
slash in them**. Each is a directory containing files:

| Path | Contains | Who requires it |
|---|---|---|
| `gradle/wrapper/` | `gradle-wrapper.jar`, `gradle-wrapper.properties` | `./gradlew` reads exactly this path to download and pin Gradle 8.9. Renaming it breaks the wrapper. |
| `.github/workflows/` | `android-ci.yml` | GitHub Actions only looks here. Any other folder is ignored. |

So there is nothing to rename: the slash is the separator between two folders, and
both locations are fixed by the tools that read them. A single flat name such as
`gradle-wrapper` would stop `./gradlew` from working, and `.github/workflows` has
no configurable alternative.
