#!/usr/bin/env bash
# Fetches llama.cpp at the pinned commit.
#
# Pinned, not "master": the JNI layer in core/inference/src/main/cpp is written
# against one exact API (llama_process / llama_batch_ext_* / no use_mmap in
# llama_model_params). A moving upstream branch would break the build silently
# on someone else's machine.
#
# Updating is a deliberate change: bump PIN and TAG, read include/llama.h,
# update llama_jni.cpp, run the unit tests and a device build.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DEST="$ROOT/libs/llama.cpp"

TAG="v1.2.0"
PIN="7b923e60af99239b876f33c192b736623ab573cf"

if [ -d "$DEST/.git" ]; then
  CURRENT="$(git -C "$DEST" rev-parse HEAD)"
  if [ "$CURRENT" = "$PIN" ]; then
    echo "llama.cpp already at the pinned commit ($PIN)"
    exit 0
  fi
  echo "llama.cpp is at $CURRENT, moving to the pinned $PIN"
  git -C "$DEST" fetch --depth 1 origin "$PIN"
  git -C "$DEST" checkout --detach "$PIN"
else
  mkdir -p "$ROOT/libs"
  git clone --filter=blob:none --no-checkout https://github.com/ggml-org/llama.cpp "$DEST"
  git -C "$DEST" checkout --detach "$PIN"
fi

# Verify, do not assume.
ACTUAL="$(git -C "$DEST" rev-parse HEAD)"
if [ "$ACTUAL" != "$PIN" ]; then
  echo "ERROR: expected $PIN, found $ACTUAL" >&2
  exit 1
fi

{
  echo "llama.cpp"
  echo "tag:     $TAG"
  echo "commit:  $PIN"
  echo "license: MIT (see libs/llama.cpp/LICENSE)"
  echo "fetched: $(date -u +%Y-%m-%dT%H:%M:%SZ)"
} > "$DEST/VERSION.localmind"

echo "llama.cpp at $PIN ($TAG), license MIT"
echo "Now build: ./gradlew :app:assembleDebug"
