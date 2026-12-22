# simd_sn

English | [日本語](README.ja.md)

A library to make SIMD usage via `@extern` as easy as possible in Scala Native.
Aims for "AVX2 SIMD while writing only Scala".

- Design doc: [SPEC.md](SPEC.md) (v0.3: verified with duet)
- Design decision rationale (ADR): [docs/design-decisions.md](docs/design-decisions.md)
- duet verification record: [docs/duet/2026-12-17-spec-v0.2-duet.md](docs/duet/2026-12-17-spec-v0.2-duet.md)
- Literature survey summary: [docs/literature-survey-2026-12-17.md](docs/literature-survey-2026-12-17.md)
- C++ SIMD library structure analysis: [docs/cpp-simd-libraries-analysis-2026-12-17.md](docs/cpp-simd-libraries-analysis-2026-12-17.md)

## Features

- Pure Scala-style DSL (opaque type + extension + inline) compiles into `@extern` C wrapper calls at compile time (pointer ABI)
- C side is AVX2 intrinsics. The FFI boundary passes pointers; in release, ThinLTO inlines into the C side too
- Bindings are auto-generated with sn-bindgen; generated code is verified by tests
- Performance comes from the batch API (processes a whole array in a single C call, especially reductions like dot). Per-element operations also run at the same speed as C auto-vectorization, and faster than Scala loops (not vectorized). The per-operation DSL is for ease of use; do not use it for performance (see the guidance section below)
- v0.1–v0.3 are fixed AVX2 + FMA. AVX-512 (Vec16) is opt-in with no performance claims. Planned staged migration to 2b (NIR extension) and adoption in Fluorite

## Requirements

- CPU: AVX2 + FMA required. On CPUs without AVX2 it crashes with an illegal instruction (SIGILL). Startup check from v0.2 onward
- AVX-512 required only when using Vec16. x86-only for now (NEON out of scope)
- JDK 17+, sbt 1.10+, Scala 3.3.6, clang
- OS: Linux / macOS (Windows out of scope for now)

## Usage

Available on Maven Central (published 2026-12-23, T11):

```scala
libraryDependencies += "io.github.sh-sunfaded" %%% "simd_sn_native0.5_3" % "0.1.0"
```

The consuming project must also pass the SIMD flags to its own native build (add `-ffp-contract=off` too, to keep results bit-identical):

```scala
nativeConfig ~= { _.withCompileOptions(Seq("-mavx2", "-mfma", "-ffp-contract=off")) }
```

Artifacts: https://repo1.maven.org/maven2/io/github/sh-sunfaded/simd_sn_native0.5_3/0.1.0/

Examples of the Vec8f series (alloc → operation → store → free) and Batch. Both were executed and confirmed on devhost (2026-12-17) with `sbt "Compile / run"`.

```scala
import scala.scalanative.unsafe.*
import scala.scalanative.unsigned.*
import simd.*
import simd.VecOps.*

object ReadmeSample {

  /* Vec8f: alloc (needs Zone) → operation → store → free */
  def vecDemo(): Unit = Zone {
    val x = Vec8f(1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f)
    val y = Vec8f.fill(2f)
    val s = x + y           // allocates a new Vec
    val z = s.fma(x, y)     // s * x + y (single rounding)
    val d = z.dot(x)        // sum by fixed reduction tree (Float)
    val out = alloc[Float](8)
    z.store(out)            // can write even when unaligned
    println(s"lanes: ${(0 until 8).map(i => out(i)).mkString(", ")}")
    println(s"dot: $d")
    s.free; z.free; x.free; y.free
  }

  /* Batch: inputs must be 32-byte aligned (violation is SIGSEGV).
     There is no public aligned buffer allocation API, so use the gen functions directly. */
  def alignedFloats(n: Int): Ptr[Float] = {
    val bytes = (n * 4).toUSize.asInstanceOf[simd.gen.common.aliases.size_t]
    val align = 32.toUSize.asInstanceOf[simd.gen.common.aliases.size_t]
    simd.gen.common.functions.simdsn_alloc_aligned(bytes, align).asInstanceOf[Ptr[Float]]
  }

  def freeFloats(p: Ptr[Float]): Unit =
    simd.gen.common.functions.simdsn_free_aligned(p.asInstanceOf[Ptr[Byte]])

  def batchDemo(): Unit = {
    val n = 21              // need not be a multiple of 8 (remainder handled in batch)
    val a = alignedFloats(n)
    val b = alignedFloats(n)
    val c = alignedFloats(n)
    val out = alignedFloats(n)
    for i <- 0 until n do { a(i) = i.toFloat; b(i) = 1f; c(i) = 0.5f }
    println(s"dot: ${Batch.dot(a, b, n)}")
    Batch.add(a, b, out, n)
    println(s"add[20]: ${out(20)}")
    Batch.fma(a, b, c, out, n)
    println(s"fma[20]: ${out(20)}")
    freeFloats(a); freeFloats(b); freeFloats(c); freeFloats(out)
  }

  def main(args: Array[String]): Unit = {
    vecDemo()
    batchDemo()
  }
}
```

Output:

```
lanes: 5.0, 10.0, 17.0, 26.0, 37.0, 50.0, 65.0, 82.0
dot: 1776.0
dot: 210.0
add[20]: 21.0
fma[20]: 20.5
```

Notes:

- `Vec8f.alloc` allocates on the C heap. `Zone` does not manage release, so always `free` Vectors when done (including intermediate results like `x + y`).
- Batch inputs and outputs must be 32-byte aligned (`Batch.dot16` 64 bytes). Passing unaligned memory causes SIGSEGV on aligned load instructions (same even with NDEBUG).
- Known differences (SPEC §4): `Batch.dot`'s reduction order is the sequential sum of `Vec8f.dot` every 8 elements plus scalar addition of the remainder, which differs from ADR-013's fixed tree (n whole). Results may not match even for the same n when `Vec8f`s are lined up. `Batch.fma` rounds the remainder with single rounding (`fmaf`) and is bit-identical in all elements to `Vec8f.fma` (resolved in T10; previously the remainder differed by 1 ulp).

## Explicit SIMD vs auto-vectorization division of labor (devhost measurements, updated T7 → T10)

Measured on devhost (AMD Ryzen AI 7 350). Values are medians of ns/element after T10 Batch (processes the whole array in a single C call). L1 is clang's auto-vectorized C scalar reference loop.
Before/after T10 table and measurement conditions: [docs/measurements/2026-12-18-devhost-t10-opt.md](docs/measurements/2026-12-18-devhost-t10-opt.md). Record at the T7 point (Batch called C every 8 lanes): [docs/measurements/2026-12-17-devhost-t7-bench.md](docs/measurements/2026-12-17-devhost-t7-bench.md)

| Operation | Guidance | Measured (n=64 or more, except where noted) |
|---|---|---|
| Per-element add / fma | If using from Scala, use `Batch.add` / `Batch.fma`. If writable in C, C auto-vectorized loops are the same speed | Batch is the same as L1 (C auto-vectorization) (0.99–1.08×). vs Scala `a*b+c` loop (not vectorized), fma is 3.8–11.5× for n=64–1M (11.5× at n=1024) |
| dot (reduction) | Use `Batch.dot` | 2.5–5.8× of L1 (C sequential sum) (2.46× at n=64, 5.4–5.8× at n=1024–1M). 2.5–5.5× vs Scala sequential sum loop |
| 1 chunk (n=8) | Use the batch | Batch is 1.2–1.4× faster than L1 (add 1.23 / fma 1.41 / dot 1.33). vs Scala loop fma 2.9×, dot 1.1×. n=8 is lower-bounded by one call (~1.5 ns), unchanged even after T10 |
| Per-operation DSL (`Vec8f` `+` etc.) | Do not use for performance | add is about 1/100 of L1 at n=1024, dot about 1/5. Also about 1/10 (fma) of Scala `a*b+c` loop |

- Naive C loops are vectorized by clang for add / fma (bench L1). Loops written in Scala (`Ptr[Float]` / `Array[Float]`) are not auto-vectorized (confirmed with objdump). Measured by consuming-side apps: [docs/measurements/2026-12-18-devhost-consumer-bench.md](docs/measurements/2026-12-18-devhost-consumer-bench.md) (numbers before T10; after T10 see the T10 record above).
- Breakdown of DSL slowness (T10 measurements): about 42 ns for fma of 1 chunk (8 lanes). 5 FFI calls are about 5 ns, and the remaining ~90% is Vec allocation and release. `@extern` calls are not inlined even with thin LTO (confirmed with a minimal reproduction because the caller's IR has no target-features). A prototype reusing Vec allocations reached only about 1.9× and did not reach plain Scala loops, so it was not adopted.
- Vec16 (AVX-512) has no performance claims (ADR-002). devhost numbers are kept in records but not generalized.
- Old descriptions "per-element operations have almost no difference" and "dot is 17× scalar" did not reproduce on devhost (dot is 5–6× vs C sequential sum, slightly over 5× vs Scala sequential sum). 17× is the duet (Xeon) value.

## Instruction sets

- v0.1–v0.3: fixed AVX2 + FMA (compileOptions with -mavx2 -mfma)
- Vec16 (AVX-512) is opt-in with no performance claims. Note: AVX-512 clock reduction is Intel-only knowledge; Zen 5 has no fixed reduction (ADR-002/003)
- AVX-512 instructions in binaries are only inside `simdsn_vec16f_*` (avx512.c) (static confirmation; execution on AVX2-only CPUs unconfirmed): [docs/measurements/2026-12-17-devhost-avx2-only.md](docs/measurements/2026-12-17-devhost-avx2-only.md)
- runtime dispatch (cpuid switching) from v0.2 onward. ARM NEON out of scope

## Project structure

```
build.sbt / project/               sbt config (-mavx2 -mfma -ffp-contract=off -DNDEBUG, releaseFull、LTO thin)
src/main/scala/simd/               DSL (Vec.scala, VecOps.scala, Batch.scala, package.scala)
src/main/scala/simd/gen/           sn-bindgen generated bindings
src/main/resources/scala-native/simd/  C wrapper (.h/.c of common / sse / avx2 / avx512)
src/test/scala/simd/               tests (VecSpec, BatchSpec, BindingsSpec)
src/test/resources/c/simd/         C-side test harness
bench/                             benchmarks
docs/                              ADRs・duet verification・various procedures・survey materials
.github/workflows/ci.yml           CI (sbt test)
```

## Documents

- [SPEC.md](SPEC.md) — design doc (canonical)
- [docs/design-decisions.md](docs/design-decisions.md) — design decision log (ADR)
- [docs/duet/2026-12-17-spec-v0.2-duet.md](docs/duet/2026-12-17-spec-v0.2-duet.md) — duet verification record
- [docs/testing-strategy.md](docs/testing-strategy.md) — test strategy
- [docs/benchmark-plan.md](docs/benchmark-plan.md) — benchmark plan
- [bench/README.md](bench/README.md) — how to run benchmarks (`bench/run.sh`), [docs/measurements/](docs/measurements/) — measurement records
- [CHANGELOG.md](CHANGELOG.md) — changelog (Keep a Changelog format)
- [docs/release-process.md](docs/release-process.md) — release procedure

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md). CI (GitHub Actions) runs sbt test automatically.

## License

LGPL-3.0-only. See [LICENSE](LICENSE) for details.
