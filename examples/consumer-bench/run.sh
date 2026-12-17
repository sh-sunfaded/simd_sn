#!/usr/bin/env bash
# Consumer-side benchmark runner (ADR-021).
#
# Builds this app (simd_sn as a source dependency), runs the binary RUNS times pinned to one CPU
# and writes everything under examples/consumer-bench/results/<tag>/:
#   env.txt       host, CPU, toolchain, build configuration
#   build.log     sbt output (git-ignored)
#   run<k>.csv    raw measurements, run<k>.err verification lines
#   summary.md    aggregated tables (report.py)
#
# Usage:  examples/consumer-bench/run.sh [tag]
# Env:    SBT=<sbt launcher> (default: sbt)   RUNS=5   CPU=2   JAVA_HOME=...
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SIMD_ROOT="$(cd "$HERE/../.." && pwd)"
TAG="${1:-$(date +%F)-$(hostname)}"
SBT="${SBT:-sbt}"
RUNS="${RUNS:-5}"
CPU="${CPU:-2}"
OUT="$HERE/results/$TAG"
BIN="$HERE/target/scala-3.3.6/consumer-bench"

mkdir -p "$OUT"
cd "$HERE"

echo "[consumer-bench] building (sbt app/nativeLink)"
if ! "$SBT" -batch "show app/nativeConfig" "app/nativeLink" > "$OUT/build.log" 2>&1; then
  echo "[consumer-bench] build failed, see $OUT/build.log" >&2
  exit 1
fi
[ -x "$BIN" ] || { echo "[consumer-bench] binary not found: $BIN" >&2; exit 1; }

{
  echo "date:        $(date -Iseconds)"
  echo "host:        $(hostname)"
  echo "simd_sn git HEAD: $(git -C "$SIMD_ROOT" rev-parse --short HEAD) (uncommitted paths: $(git -C "$SIMD_ROOT" status --porcelain | wc -l))"
  echo "cpu:         $(grep -m1 'model name' /proc/cpuinfo | cut -d: -f2- | sed 's/^ *//')"
  echo "cores/threads: $(nproc) logical, pinned to cpu $CPU"
  echo "kernel:      $(uname -sr)"
  echo "governor:    $(cat /sys/devices/system/cpu/cpu$CPU/cpufreq/scaling_governor 2>/dev/null || echo n/a)"
  echo "clang:       $(clang --version | head -1)"
  echo "sbt project: $(grep -m1 'sbt.version' project/build.properties)"
  echo "scala:       $(grep -m1 'scalaVersion' build.sbt | sed 's/^ *//')"
  echo "scala-native plugin: $(grep -o 'sbt-scala-native" % "[^"]*"' project/plugins.sbt)"
  echo "scala-native runtime (resolved): $(ls target/scala-3.3.6/native/dependencies 2>/dev/null | grep nativelib | sed 's/^nativelib_//' || true)"
  echo "jvm (sbt):   $(grep -m1 'welcome to sbt' "$OUT/build.log" | sed 's/.*(N\/A //; s/)$//')"
  echo "build config (sbt show app/nativeConfig):"
  awk '/\[info\] NativeConfig\(/{f=1} f{print} /linkStubs/{exit}' "$OUT/build.log" | sed 's/^\[info\] /  /'
} > "$OUT/env.txt"

for k in $(seq 1 "$RUNS"); do
  echo "[consumer-bench] run $k/$RUNS (cpu $CPU)"
  taskset -c "$CPU" "$BIN" > "$OUT/run$k.csv" 2> "$OUT/run$k.err"
done

python3 "$HERE/report.py" "$OUT" > "$OUT/summary.md"
echo "[consumer-bench] done: $OUT/summary.md"
