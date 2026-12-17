#!/usr/bin/env bash
# T7 benchmark runner (ADR-021).
#
# Builds the sbt project `bench` (it shares root's nativeConfig, so the scalar
# reference, the per-Vec DSL and the batch API are compiled with the same
# compileOptions, LTO mode and toolchain), runs the binary RUNS times pinned to
# one CPU, and writes everything under bench/results/<tag>/:
#   env.txt       host, CPU, toolchain, build configuration
#   build.log     sbt output
#   run<k>.csv    raw measurements (one file per process run)
#   run<k>.err    verification lines (err/tol for dot)
#   summary.md    aggregated tables (report.py)
#   summary.csv   aggregated values with run-to-run spread (report.py)
#
# Usage:  bench/run.sh [tag]
# Env:    SBT=<sbt launcher> (default: sbt)   RUNS=3   CPU=2   JAVA_HOME=...
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TAG="${1:-$(date +%F)-$(hostname)}"
SBT="${SBT:-sbt}"
RUNS="${RUNS:-3}"
CPU="${CPU:-2}"
OUT="$ROOT/bench/results/$TAG"
BIN="$ROOT/bench/target/scala-3.3.6/simd_sn-bench"

mkdir -p "$OUT"
cd "$ROOT"

echo "[bench] building bench/ (sbt bench/nativeLink)"
if ! "$SBT" -batch "show bench/nativeConfig" "bench/nativeLink" > "$OUT/build.log" 2>&1; then
  echo "[bench] build failed, see $OUT/build.log" >&2
  exit 1
fi
[ -x "$BIN" ] || { echo "[bench] binary not found: $BIN" >&2; exit 1; }

{
  echo "date:        $(date -Iseconds)"
  echo "host:        $(hostname)"
  echo "git HEAD:    $(git rev-parse --short HEAD) (uncommitted paths: $(git status --porcelain | wc -l))"
  echo "cpu:         $(grep -m1 'model name' /proc/cpuinfo | cut -d: -f2- | sed 's/^ *//')"
  echo "cores/threads: $(nproc) logical, pinned to cpu $CPU"
  echo "kernel:      $(uname -sr)"
  echo "governor:    $(cat /sys/devices/system/cpu/cpu$CPU/cpufreq/scaling_governor 2>/dev/null || echo n/a)"
  echo "clang:       $(clang --version | head -1)"
  echo "sbt project: $(grep -m1 'sbt.version' project/build.properties)"
  echo "scala:       $(grep -m1 'scalaVersion' build.sbt | sed 's/^ *//')"
  echo "scala-native plugin: $(grep -o 'sbt-scala-native" % "[^"]*"' project/plugins.sbt)"
  echo "scala-native runtime (resolved): $(ls bench/target/scala-3.3.6/native/dependencies | grep nativelib | sed 's/^nativelib_//')"
  echo "jvm (sbt):   $(grep -m1 'welcome to sbt' "$OUT/build.log" | sed 's/.*(N\/A //; s/)$//')"
  echo "build config (sbt show bench/nativeConfig):"
  awk '/\[info\] NativeConfig\(/{f=1} f{print} /linkStubs/{exit}' "$OUT/build.log" | sed 's/^\[info\] /  /'
} > "$OUT/env.txt"

for k in $(seq 1 "$RUNS"); do
  echo "[bench] run $k/$RUNS (cpu $CPU)"
  taskset -c "$CPU" "$BIN" > "$OUT/run$k.csv" 2> "$OUT/run$k.err"
done

python3 "$ROOT/bench/report.py" "$OUT" > "$OUT/summary.md"
echo "[bench] done: $OUT/summary.md"
