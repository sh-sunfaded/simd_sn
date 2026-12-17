#!/usr/bin/env bash
# AVX2-only check (T6 residue, verified in T7). See bench/avx2-check.py for the rule.
#
# 1. Compiles every C source of the library and of bench/ to an ELF object with
#    the production flags (-mavx2 -mfma -ffp-contract=off -DNDEBUG). Scala Native
#    builds with LTO thin, which leaves LLVM bitcode in its .o files, so these
#    separate objects are compiled here to get a per-source disassembly.
# 2. Runs the checker on those objects and on the linked binaries given as
#    arguments (default: the bench binary and the test binary, if built).
#
# Usage: bench/avx2-check.sh [binary ...]
# Output: bench/results/avx2-check-<date>/ (objs/, report.txt)
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"   # all paths below are relative, so the report contains no machine-specific prefix
OUT="${OUT:-bench/results/avx2-check-$(date +%F)}"
INC="src/main/resources/scala-native/simd"

mkdir -p "$OUT/objs"

SRCS=(
  "src/main/resources/scala-native/simd/avx2.c"
  "src/main/resources/scala-native/simd/avx512.c"
  "src/main/resources/scala-native/simd/sse.c"
  "src/main/resources/scala-native/simd/common.c"
  "bench/src/main/resources/scala-native/simd_bench_ref.c"
)
for src in "${SRCS[@]}"; do
  clang -O2 -mavx2 -mfma -ffp-contract=off -DNDEBUG -I "$INC" -c "$src" -o "$OUT/objs/$(basename "$src").o"
done

BINS=("$@")
if [ ${#BINS[@]} -eq 0 ]; then
  for b in bench/target/scala-3.3.6/simd_sn-bench target/scala-3.3.6/simd_sn-test; do
    [ -f "$b" ] && BINS+=("$b")
  done
fi

{
  echo "# AVX2-only check $(date -Iseconds) (git $(git rev-parse --short HEAD))"
  echo "clang: $(clang --version | head -1)"
  echo
  echo "## Per-source objects (compiled here, -O2 -mavx2 -mfma -ffp-contract=off -DNDEBUG)"
  python3 bench/avx2-check.py "$OUT"/objs/*.o || true
  echo
  echo "## Linked binaries"
  for b in "${BINS[@]}"; do
    python3 bench/avx2-check.py "$b" || true
    echo
  done
} > "$OUT/report.txt"

if grep -q "^VERDICT: FAIL" "$OUT/report.txt"; then
  echo "[avx2-check] FAIL, see $OUT/report.txt" >&2
  exit 1
fi
echo "[avx2-check] PASS, report: $OUT/report.txt"
