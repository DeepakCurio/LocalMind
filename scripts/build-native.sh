#!/usr/bin/env bash
# Builds liblocalmind_llama.so (and the llama.cpp libraries it needs) for
# arm64-v8a and installs them into app/src/main/jniLibs, so an APK can be
# packaged without Gradle running CMake.
#
# Why this exists: on a machine with very little RAM, the Gradle-driven CMake
# build runs ninja with all cores and gets killed. This builds one file at a
# time instead, and the result is a plain .so that `assembleDebug` packages.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
CMAKE="$SDK/cmake/3.22.1/bin/cmake"
NINJA="$SDK/cmake/3.22.1/bin/ninja"
NDK="${ANDROID_NDK_HOME:-$(ls -d "$SDK"/ndk/27.* 2>/dev/null | head -1)}"
OUT="$ROOT/build/native-arm64"
JOBS="${JOBS:-1}"

[ -x "$CMAKE" ] || { echo "cmake 3.22.1 not found under $SDK/cmake" >&2; exit 1; }
[ -n "$NDK" ]   || { echo "NDK 27 not found under $SDK/ndk" >&2; exit 1; }
[ -f "$ROOT/libs/llama.cpp/CMakeLists.txt" ] || {
  echo "llama.cpp missing. Run scripts/fetch-llama-cpp.sh first." >&2; exit 1; }

"$CMAKE" -S "$ROOT/core/inference/src/main/cpp" -B "$OUT" \
  -G Ninja -DCMAKE_MAKE_PROGRAM="$NINJA" \
  -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-26 \
  -DANDROID_STL=c++_static -DCMAKE_BUILD_TYPE=Release \
  -DLLAMA_CPP_DIR="$ROOT/libs/llama.cpp" \
  -DLLAMA_BUILD_TESTS=OFF -DLLAMA_BUILD_EXAMPLES=OFF -DLLAMA_BUILD_SERVER=OFF \
  -DLLAMA_BUILD_TOOLS=OFF -DLLAMA_CURL=OFF -DGGML_OPENMP=OFF

"$CMAKE" --build "$OUT" --target localmind_llama -j "$JOBS"

DEST="$ROOT/app/src/main/jniLibs/arm64-v8a"
mkdir -p "$DEST"
for lib in liblocalmind_llama.so libllama.so libggml.so libggml-cpu.so libggml-base.so; do
  found="$(find "$OUT" -name "$lib" -print -quit)"
  [ -n "$found" ] || { echo "missing $lib in $OUT" >&2; exit 1; }
  cp "$found" "$DEST/"
  echo "installed $lib"
done

echo "Now package: ./gradlew :app:assembleDebug"
