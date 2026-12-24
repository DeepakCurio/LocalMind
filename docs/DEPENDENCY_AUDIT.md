# Dependency audit

Evidence: `gradle :app:dependencies --configuration debugRuntimeClasspath` on this
machine (JDK 17, Gradle 8.9, AGP 8.7.3). The raw output is committed at
`docs/reports/deps-debugRuntimeClasspath.txt`.

**What this document can and cannot say.** It reports what resolved, what is
packaged in the APK (inspected with `unzip -l`), and what the source uses. It
does **not** report runtime initialisation: no device or emulator was available,
so "initialises correctly at runtime" is NOT TESTED for every entry below.

## Numbers

| | |
|---|---|
| Direct dependencies in `:app` | 14 |
| Distinct resolved modules | 219 |
| Dex files in the APK | 22 |
| Native libraries in the APK | 7 |
| Font assets bundled | 3 weights, ~825 KB |

## Direct dependencies

| Artifact | Module | Purpose | Used in source | Packaged | Decision |
|---|---|---|---|---|---|
| `kotlin-stdlib:2.1.0` | app, core/* | language runtime | yes | yes | keep |
| `androidx.compose:compose-bom:2024.12.01` | app | pins Compose to one set | yes | yes | keep |
| `compose.material3` | app | Material 3 surfaces, menus, dialogs | yes | yes | keep |
| `compose.ui` / `ui-tooling-preview` | app | UI toolkit | yes | yes | keep |
| `compose.ui:ui-tooling` | app | **debug only** (`debugImplementation`) | previews | debug APK only | keep |
| `activity-compose:1.9.3` | app | `setContent`, result contracts | yes | yes | keep |
| `lifecycle-runtime-compose` / `viewmodel-compose:2.8.7` | app | `collectAsState`, `viewModel()` | yes | yes | keep |
| `navigation-compose:2.8.5` | app | the NavHost | yes | yes | keep |
| `documentfile:1.0.1` | app, core:data | SAF tree access | yes | yes | keep |
| `kotlinx-coroutines-android:1.9.0` | app | Dispatchers.Main | yes | yes | keep |
| `kotlinx-serialization-json:1.7.3` | app, core:data | tool-call JSON, integrity index | yes | yes | keep |
| `okhttp:4.12.0` | core:data | model download | yes | yes | keep |
| `mockwebserver:4.12.0` | core:data | **test only** | 19 integration tests | no | keep |
| `junit:4.13.2` | app, core/* | **test only** | 245 tests | no | keep |

## Transitive findings

1. **`DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` appears in the merged manifest**
   and is not declared by this app. It is injected by a transitive AndroidX
   library. It is signature-level and harmless, but it is exactly the kind of
   permission the audit asks about, so it is listed in
   `docs/ANDROID_PERMISSION_AUDIT.md` rather than ignored.
2. **`androidx.room.MultiInstanceInvalidationService` is in the merged manifest.**
   Room adds it automatically. The app never uses multi-instance invalidation, so
   the service is dead weight; it is inert, and removing it would mean excluding a
   Room component, which is more risk than the few KB are worth. Recorded, not
   changed.
3. **`androidx.startup.InitializationProvider`** is present for DataStore/Room
   initialisers. Expected.
4. **PDFBox-Android (`com.tom_roush.fontbox`) contributes 93 asset files** to the
   APK for PDF text extraction. That is the single largest asset group and it is
   justified: the app reads PDFs the user attaches. If that feature is ever
   dropped, this dependency goes with it.
5. **`libdatastore_shared_counter.so` and `libandroidx.graphics.path.so`** are
   transitive native libraries packaged alongside the five llama.cpp libraries.

## Native libraries in the APK

| Library | Source | Size (stripped) |
|---|---|---|
| `libllama.so` | pinned llama.cpp `7b923e6` | 5.2 MB |
| `libggml.so` | same | 121 KB |
| `libggml-base.so` | same | 1.2 MB |
| `libggml-cpu.so` | same | 1.0 MB |
| `liblocalmind_llama.so` | this repo's JNI | 69 KB |
| `libdatastore_shared_counter.so` | AndroidX DataStore | transitive |
| `libandroidx.graphics.path.so` | AndroidX Graphics | transitive |

Built by `scripts/build-native.sh` with NDK 27, arm64-v8a only.

## Licences

| Component | Licence | Obligation |
|---|---|---|
| llama.cpp | MIT | attribution |
| GGUF models | Apache-2.0 (each catalog entry states its own) | attribution, licence copy |
| JetBrains Mono | SIL OFL 1.1 | keep the licence with the font |
| AndroidX, Compose, OkHttp, kotlinx | Apache-2.0 | attribution |
| PDFBox-Android | Apache-2.0 | attribution |

`docs/MODEL_SELECTION.md` carries the per-model licence and revision.

## Not verified

- Runtime initialisation of any dependency (no device).
- Whether any transitive module is unused at runtime — the source scan says the
  ones listed above are used; a release build with R8 would be the honest check.
- Dependency freshness against upstream: versions were not compared with latest
  releases, because a version bump is a change, not an audit.
