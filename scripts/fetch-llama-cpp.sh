#!/usr/bin/env bash
# Clones llama.cpp into libs/llama.cpp and checks out the pinned tag.
#
# The engine is NOT committed to this repository. It is ~250 MB of C++ and
# moves fast, so it is fetched instead. Re-run after a `git clean`.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DEST="$ROOT/libs/llama.cpp"
TAG="${LLAMA_CPP_TAG:-master}"

if [ -d "$DEST/.git" ]; then
  echo "llama.cpp already present at $DEST (tag: $(git -C "$DEST" describe --tags --always))"
  exit 0
fi

mkdir -p "$ROOT/libs"
git clone --depth 1 --branch "$TAG" https://github.com/ggml-org/llama.cpp.git "$DEST"
echo "Fetched llama.cpp at $DEST"
echo "Now rebuild: ./gradlew :app:assembleDebug"
