#!/usr/bin/env python3
# SPDX-License-Identifier: LGPL-3.0-only
"""Aggregate the T7 benchmark runs (bench/run.sh) into markdown tables.

Usage: report.py <results-dir>
  reads  <results-dir>/run*.csv
  writes markdown to stdout and <results-dir>/summary.csv

Per (op, n, level):
  value  = median over runs of that run's median ns/elem
  spread = (max - min) / value over runs (run-to-run variation)
  GFLOPS = flops_per_elem / value   (add: 1, fma: 2, dot: 2)
  vs L1  = (ns/elem of L1 scalar) / (ns/elem of this level); >1 means faster
"""
import csv
import glob
import os
import statistics
import sys
from collections import defaultdict

FLOPS = {"add": 1, "fma": 2, "dot": 2}
OPS = ["add", "fma", "dot"]
BREAKDOWN_OP = "dslbreak_fma"
LEVEL_ORDER = ["scalar_novec", "scalar", "dsl8", "batch8", "dsl16", "batch16"]
LABEL = {
    "scalar_novec": "scalar, no vec",
    "scalar": "L1 scalar (auto-vec)",
    "dsl8": "L2 DSL Vec8f",
    "batch8": "L3 Batch (Vec8)",
    "dsl16": "DSL Vec16 (AVX-512)",
    "batch16": "Batch.dot16 (AVX-512)",
}


def load(results_dir):
    values = defaultdict(list)  # (op, n, level) -> [ns/elem per run]
    breakdown = defaultdict(list)  # (BREAKDOWN_OP, n, level) -> [ns/chunk per run]
    runs = sorted(glob.glob(os.path.join(results_dir, "run*.csv")))
    for path in runs:
        with open(path, newline="") as f:
            for row in csv.DictReader(f):
                key = (row["op"], int(row["n"]), row["level"])
                if row["op"] == BREAKDOWN_OP:
                    # T10 breakdown: kept as ns per 8-lane chunk (ns_per_elem * 8)
                    breakdown[key].append(float(row["ns_per_elem"]) * 8)
                else:
                    values[key].append(float(row["ns_per_elem"]))
    return values, len(runs), breakdown


def aggregate(values):
    agg = {}
    for key, runs in values.items():
        med = statistics.median(runs)
        spread = (max(runs) - min(runs)) / med if med > 0 else 0.0
        agg[key] = (med, spread, len(runs))
    return agg


def levels_for(agg, op):
    present = {lv for (o, _, lv) in agg if o == op}
    return [lv for lv in LEVEL_ORDER if lv in present]


def write_csv(agg, path):
    with open(path, "w", newline="") as f:
        w = csv.writer(f, lineterminator="\n")
        w.writerow(["op", "n", "level", "ns_per_elem_median", "spread_rel", "runs", "gflops"])
        for (op, n, lv) in sorted(agg, key=lambda k: (OPS.index(k[0]), k[1], LEVEL_ORDER.index(k[2]))):
            med, spread, runs = agg[(op, n, lv)]
            w.writerow([op, n, lv, f"{med:.5f}", f"{spread:.4f}", runs, f"{FLOPS[op] / med:.3f}"])


def table(agg, op, cell):
    lvls = levels_for(agg, op)
    ns = sorted({n for (o, n, _) in agg if o == op})
    head = "| n | " + " | ".join(LABEL[lv] for lv in lvls) + " |"
    sep = "|---:|" + "|".join("---:" for _ in lvls) + "|"
    lines = [head, sep]
    for n in ns:
        cells = []
        for lv in lvls:
            if (op, n, lv) in agg:
                cells.append(cell(op, n, lv))
            else:
                cells.append("n/a")
        lines.append(f"| {n} | " + " | ".join(cells) + " |")
    return "\n".join(lines)


def main():
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    results_dir = sys.argv[1]
    values, nruns, breakdown = load(results_dir)
    if nruns == 0:
        sys.exit(f"no run*.csv in {results_dir}")
    agg = aggregate(values)
    write_csv(agg, os.path.join(results_dir, "summary.csv"))

    def ns_cell(op, n, lv):
        med, spread, _ = agg[(op, n, lv)]
        return f"{med:.4f}"

    def vs_cell(op, n, lv):
        base = agg.get((op, n, "scalar"))
        if base is None:
            return "n/a"
        med = agg[(op, n, lv)][0]
        return f"{base[0] / med:.2f}x"

    def spread_cell(op, n, lv):
        return f"{agg[(op, n, lv)][1] * 100:.1f}%"

    def gflops_cell(op, n, lv):
        return f"{FLOPS[op] / agg[(op, n, lv)][0]:.1f}"

    print(f"Runs: {nruns} (each run = one process, all levels). Values: median over runs of the per-run median.\n")
    for op in OPS:
        print(f"### {op}: ns per element (lower is better)\n")
        print(table(agg, op, ns_cell))
        print()
        print(f"### {op}: speed relative to L1 scalar (higher is faster)\n")
        print(table(agg, op, vs_cell))
        print()
        print(f"### {op}: GFLOPS\n")
        print(table(agg, op, gflops_cell))
        print()
        print(f"### {op}: run-to-run spread (max-min)/median\n")
        print(table(agg, op, spread_cell))
        print()

    if breakdown:
        # fma through the DSL, per 8-lane chunk (ns). dsl8 / batch8 come from the fma op (ns/elem * 8).
        rows = {}
        for (op, n, lv), v in breakdown.items():
            rows[(n, lv)] = statistics.median(v)
        for n in sorted({n for (n, _) in rows}):
            for lv in ("dsl8", "batch8"):
                if ("fma", n, lv) in agg:
                    rows[(n, lv)] = agg[("fma", n, lv)][0] * 8
        cols = [("dsl8", "DSL (alloc + 5 FFI + free)"), ("alloc_only", "alloc/free only (4 Vec)"),
                ("noalloc5", "5 FFI calls, no alloc"), ("ffi1", "1 FFI call (fma on arrays)"),
                ("batch8", "Batch.fma (T7 per-chunk)")]
        print("### fma through the DSL: ns per 8-lane chunk\n")
        print("| n | " + " | ".join(label for _, label in cols) + " |")
        print("|---:|" + "---:|" * len(cols))
        for n in sorted({n for (n, _) in rows}):
            print(f"| {n} | " + " | ".join(f"{rows[(n, c)]:.2f}" if (n, c) in rows else "n/a" for c, _ in cols) + " |")
        print()


if __name__ == "__main__":
    main()
