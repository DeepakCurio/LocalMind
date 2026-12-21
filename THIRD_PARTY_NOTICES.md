# Third-party software notices

This file is an initial inventory of dependencies explicitly declared in the
Gradle build files inspected for this documentation change. It is not yet a
complete Software Bill of Materials (SBOM), and it does not claim to enumerate
every transitive, build-plugin, toolchain, or generated component.

Keep notices aligned with the resolved dependency graph for each release.

## Application and Android dependencies

| Component | Declared version | License recorded for upstream project | Scope |
|---|---:|---|---|
| AndroidX Core KTX | 1.15.0 | Apache-2.0 | Android app/core |
| AndroidX Activity Compose | 1.9.3 | Apache-2.0 | App |
| AndroidX Lifecycle | 2.8.7 | Apache-2.0 | App |
| AndroidX Navigation Compose | 2.8.5 | Apache-2.0 | App |
| AndroidX DocumentFile | 1.0.1 | Apache-2.0 | App/core |
| Jetpack Compose BOM/UI/Material 3 | 2024.12.01 BOM | Apache-2.0 | App |
| Kotlin Coroutines | 1.9.0 | Apache-2.0 | App/core |
| Kotlin Serialization JSON | 1.7.3 | Apache-2.0 | App/core |
| AndroidX DataStore Preferences | 1.1.1 | Apache-2.0 | Data |
| AndroidX Room Runtime/KTX/Compiler | 2.6.1 | Apache-2.0 | Data |
| OkHttp | 4.12.0 | Apache-2.0 | Data/tools |
| Jsoup | 1.18.3 | MIT | Tools |
| PDFBox Android | 2.0.27.0 | Apache-2.0 | Tools |
| JUnit 4 | 4.13.2 | EPL-1.0 | Test |
| OkHttp MockWebServer | 4.12.0 | Apache-2.0 | Test |

The license identifiers above are based on the upstream projects' published
license information and must be checked against the exact resolved artifacts
before each public release. Transitive dependencies inherit their own licenses;
do not assume the direct dependency's license applies to them.

## Native inference engine

| Component | Pin | License | Acquisition |
|---|---|---|---|
| llama.cpp | v1.2.0, commit `7b923e60af99239b876f33c192b736623ab573cf` | MIT | Fetched by `scripts/fetch-llama-cpp.sh`; source is not vendored by default |

The fetch script writes `libs/llama.cpp/VERSION.localmind`. When building or
redistributing an APK containing llama.cpp-derived native code, include the
upstream llama.cpp license and any applicable notices with the release.

## Build and test tooling

The repository also uses Gradle, Android Gradle Plugin, Kotlin Gradle plugins,
KSP, Android SDK, NDK, CMake, and other build-time tools. Their full versions,
transitive components, and license texts must be included in the release SBOM
and checked from the actual resolved build environment. This document does not
pretend that the runtime dependency declarations cover build tooling.

## Model artifacts

Model weights and GGUF files are not software dependencies licensed by this
file. See [Model licenses and provenance](docs/MODEL_LICENSES.md). The app's
Apache-2.0 license does not relicense model weights.

## How to update this inventory

1. Resolve dependencies for all modules and release variants.
2. Generate an SBOM (CycloneDX or SPDX) from the resolved graph.
3. Include direct and transitive runtime and relevant build dependencies.
4. Verify license metadata against upstream license files, not package-name
   guesses alone.
5. Investigate custom, dual, missing, or incompatible license expressions.
6. Include required license texts and attribution notices in the distributed
   APK/release materials.
7. Record the tool version, command, date, variant, and output artifact.
8. Do not silently discard unknown-license findings. Resolve or document them.

This inventory is a starting point, not legal advice or a release-compliance
certificate.
