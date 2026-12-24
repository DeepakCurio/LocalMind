#!/usr/bin/env bash
# Computes the SHA-256 of a GGUF and checks its header, so the digest can be
# pinned in core/data/.../model/ModelCatalog.kt before release.
#
# Usage: ./scripts/verify-model.sh path/to/model.gguf
set -euo pipefail

if [ $# -lt 1 ]; then
  echo "usage: $0 <model.gguf>" >&2
  exit 2
fi

FILE="$1"
if [ ! -f "$FILE" ]; then
  echo "no such file: $FILE" >&2
  exit 2
fi

SIZE=$(stat -c %s "$FILE" 2>/dev/null || stat -f %z "$FILE")
MAGIC=$(head -c 4 "$FILE" | od -An -tx1 | tr -d ' \n')

echo "file:   $FILE"
echo "bytes:  $SIZE"
echo "magic:  $MAGIC (47475546 is GGUF)"

if [ "$MAGIC" != "47475546" ]; then
  echo "WARNING: the first four bytes are not GGUF magic. This is not a GGUF file." >&2
fi

echo -n "sha256: "
if command -v sha256sum >/dev/null 2>&1; then
  sha256sum "$FILE" | cut -d' ' -f1
else
  shasum -a 256 "$FILE" | cut -d' ' -f1
fi

cat <<'NOTE'

Next: put that digest in ModelEntry.sha256 for this model in
core/data/src/main/java/dev/localmind/data/model/ModelCatalog.kt.
Until then the app treats the artifact as unverified and asks the user before
downloading it.
NOTE
