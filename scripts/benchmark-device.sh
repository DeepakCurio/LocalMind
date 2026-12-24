#!/usr/bin/env bash
# Collects the numbers the blueprint asks for, on a connected device.
#
# Usage: ./scripts/benchmark-device.sh [package]
# Requires adb in PATH and a device with USB debugging enabled.
set -euo pipefail

PKG="${1:-dev.localmind.debug}"
ADB="${ADB:-adb}"

if ! command -v "$ADB" >/dev/null 2>&1; then
  echo "adb not found. Install platform-tools and put adb in PATH." >&2
  exit 2
fi

echo "== device =="
"$ADB" shell getprop ro.product.model
"$ADB" shell getprop ro.build.version.release
"$ADB" shell getprop ro.soc.model || true
echo -n "MemTotal: "
"$ADB" shell cat /proc/meminfo | head -1
echo -n "free storage: "
"$ADB" shell df -h /data | tail -1

echo
echo "== package =="
"$ADB" shell dumpsys package "$PKG" | grep -E "versionName|firstInstallTime" || echo "package not installed"

echo
echo "== peak RSS (run a task first) =="
"$ADB" shell dumpsys meminfo "$PKG" | grep -E "TOTAL|Native Heap|Java Heap" || true

echo
echo "== thermal =="
"$ADB" shell dumpsys thermalservice | grep -E "Thermal Status|mStatus" | head -5 || true

cat <<'NOTE'

Record these in docs/BENCHMARKS.md with the date and the exact model file:
- model load duration, first-token latency, decode tok/s (shown in the app)
- peak RSS after a 10 minute generation
- thermal status after 10 minutes
Never publish a tok/s target you have not measured on the phone.
NOTE
