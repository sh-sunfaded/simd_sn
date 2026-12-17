#!/usr/bin/env python3
# SPDX-License-Identifier: LGPL-3.0-only
"""AVX2-only check for simd_sn build artifacts (T6 residue, verified in T7).

Usage: avx2-check.py <file> [<file> ...]
  Each file is a linked binary or a compiled object (.o). `objdump -d` is run
  on each, and every instruction is classified:

  AVX-512 instruction  = EVEX-encoded (first byte 0x62), or operands use %zmm,
                         a mask register %k0-%k7, or xmm/ymm 16-31.
  VEX mnemonic         = mnemonic starting with 'v' (AVX, AVX2, FMA, F16C, ...).

  Rule: AVX-512 instructions may only occur inside functions whose name starts
  with `simdsn_vec16f_` (the entry points of avx512.c, which carry
  __attribute__((target("avx512f,avx512vl")))). Any other AVX-512 instruction
  fails the check (exit 1).

  The VEX mnemonic census is printed so the ISA set can be reviewed by hand.
"""
import re
import subprocess
import sys
from collections import Counter, defaultdict

ALLOWED_PREFIX = "simdsn_vec16f_"
FUNC_RE = re.compile(r"^[0-9a-f]+ <(.+)>:$")
# objdump -d line: "  401000:\t55 \tpush   %rbp" (bytes, then optional mnemonic)
INSN_RE = re.compile(r"^\s*[0-9a-f]+:\t((?:[0-9a-f]{2} )+)\s*(?:\t(.*))?$")
X16_RE = re.compile(r"%[xy]mm(1[6-9]|2[0-9]|3[01])\b")
MASK_RE = re.compile(r"%k[0-7]\b")
PREFIXES = {"lock", "rex", "rex.W", "rex.B", "rex.X", "rex.R", "data16", "addr32",
            "notrack", "bnd", "repz", "repnz", "rep", "xacquire", "xrelease", "cs", "ds"}


def scan(path):
    out = subprocess.run(["objdump", "-d", path], check=True, capture_output=True, text=True).stdout
    func = "<none>"
    funcs = defaultdict(lambda: {"insns": 0, "avx512": 0, "ymm": 0})
    vex = Counter()
    avx512_hits = []
    total = 0
    for line in out.splitlines():
        m = FUNC_RE.match(line)
        if m:
            func = m.group(1)
            continue
        m = INSN_RE.match(line)
        if not m or m.group(2) is None:
            continue
        total += 1
        first = m.group(1).split()[0]
        text = m.group(2).strip()
        toks = [t for t in text.split() if t not in PREFIXES]
        mnem = toks[0] if toks else ""
        funcs[func]["insns"] += 1
        is_avx512 = (first == "62" or "%zmm" in text or MASK_RE.search(text)
                     or X16_RE.search(text))
        if is_avx512:
            funcs[func]["avx512"] += 1
            avx512_hits.append((func, mnem))
        if "%ymm" in text:
            funcs[func]["ymm"] += 1
        if mnem.startswith("v"):
            vex[mnem] += 1
    return total, funcs, vex, avx512_hits


def main(paths):
    if not paths:
        sys.exit(__doc__)
    violations = 0
    for path in paths:
        total, funcs, vex, hits = scan(path)
        bad = sorted({f for f, _ in hits if not f.startswith(ALLOWED_PREFIX)})
        avx512_funcs = sorted({f for f, _ in hits})
        print(f"## {path}")
        print(f"- instructions: {total}")
        print(f"- functions with AVX-512 instructions: {len(avx512_funcs)}")
        for f in avx512_funcs:
            n = sum(1 for g, _ in hits if g == f)
            print(f"  - `{f}`: {n} AVX-512 instructions")
        print(f"- AVX-512 instructions outside `{ALLOWED_PREFIX}*`: {len(bad)}")
        for f in bad:
            print(f"  - VIOLATION: `{f}`")
        violations += len(bad)
        ymm_funcs = sum(1 for v in funcs.values() if v["ymm"] > 0)
        print(f"- functions using ymm (AVX/AVX2 256-bit): {ymm_funcs}")
        print(f"- VEX-encoded (v*) mnemonics, distinct: {len(vex)}; instructions: {sum(vex.values())}")
        print("  " + ", ".join(f"{m}({c})" for m, c in sorted(vex.items())))
        print()
    print("VERDICT: " + ("PASS: AVX-512 code is confined to simdsn_vec16f_* (avx512.c)"
                         if violations == 0 else f"FAIL: {violations} violating function(s)"))
    sys.exit(1 if violations else 0)


if __name__ == "__main__":
    main(sys.argv[1:])
