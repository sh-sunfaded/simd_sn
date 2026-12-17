#!/usr/bin/env python3
"""Aggregate run*.csv: median over processes of each process's median (ns/elem), with spread."""
import csv, glob, os, statistics, sys
from collections import defaultdict

out = sys.argv[1]
runs = sorted(glob.glob(os.path.join(out, "run*.csv")))
data = defaultdict(list)  # (op, n, impl) -> [ns_per_elem per run]
for f in runs:
    with open(f) as fh:
        for row in csv.DictReader(fh):
            data[(row["op"], int(row["n"]), row["impl"])].append(float(row["ns_per_elem"]))

def med(op, n, impl):
    v = data.get((op, n, impl))
    return statistics.median(v) if v else None

def spread(op, n, impl):
    v = data.get((op, n, impl))
    return (max(v) - min(v)) / statistics.median(v) if v else None

ops = {
    "dot": ["scalar", "scalar_arr", "batch8", "dsl8", "batch16"],
    "fma": ["scalar", "scalar_muladd", "scalar_arr", "scalar_arr_muladd", "batch8", "dsl8"],
}
sizes = sorted({k[1] for k in data})
print(f"runs: {len(runs)} processes (median of per-process medians)\n")
for op, impls in ops.items():
    print(f"### {op}: ns / element\n")
    print("| n | " + " | ".join(impls) + " |")
    print("|---:|" + "---:|" * len(impls))
    for n in sizes:
        cells = []
        for i in impls:
            m = med(op, n, i)
            cells.append("n/a" if m is None else f"{m:.4f}")
        print(f"| {n} | " + " | ".join(cells) + " |")
    print()
    for base in (["scalar"] if op == "dot" else ["scalar", "scalar_muladd"]):
        print(f"### {op}: speed vs `{base}` (>1 = faster than `{base}`)\n")
        cmp = [i for i in impls if i != base]
        print("| n | " + " | ".join(cmp) + " |")
        print("|---:|" + "---:|" * len(cmp))
        for n in sizes:
            b = med(op, n, base)
            cells = []
            for i in cmp:
                m = med(op, n, i)
                cells.append("n/a" if (m is None or b is None) else f"{b / m:.2f}x")
            print(f"| {n} | " + " | ".join(cells) + " |")
        print()
    print(f"### {op}: run-to-run spread (max-min)/median\n")
    print("| n | " + " | ".join(impls) + " |")
    print("|---:|" + "---:|" * len(impls))
    for n in sizes:
        cells = []
        for i in impls:
            s = spread(op, n, i)
            cells.append("n/a" if s is None else f"{100 * s:.1f}%")
        print(f"| {n} | " + " | ".join(cells) + " |")
    print()
