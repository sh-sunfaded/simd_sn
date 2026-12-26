# simd_sn

English | [日本語](README.ja.md)

A library for using SIMD instructions (AVX2) from Scala Native. It adds, multiply-adds and takes dot products of `Float` arrays faster than a Scala loop.

## Requirements

- An x86-64 CPU with AVX2 and FMA. **On other CPUs the program crashes at run time**
- Linux or macOS
- JDK 17 or later, sbt 1.10 or later, Scala 3.3.6, clang

## Installation

Add this to `build.sbt`.

```scala
libraryDependencies += "io.github.sh-sunfaded" %%% "simd_sn_native0.5_3" % "0.1.0"

nativeConfig ~= { _.withCompileOptions(Seq("-mavx2", "-mfma", "-ffp-contract=off")) }
```

## Usage

Use `Batch`, which processes whole arrays at once.

```scala
import scala.scalanative.unsafe.*
import scala.scalanative.unsigned.*
import simd.*
import simd.gen.common.functions.{simdsn_alloc_aligned, simdsn_free_aligned}
import simd.gen.common.aliases.size_t

def alignedFloats(n: Int): Ptr[Float] =
  simdsn_alloc_aligned((n * 4).toUSize.asInstanceOf[size_t], 32.toUSize.asInstanceOf[size_t])
    .asInstanceOf[Ptr[Float]]

@main def sample(): Unit =
  val n = 21
  val a = alignedFloats(n)
  val b = alignedFloats(n)
  for i <- 0 until n do { a(i) = i.toFloat; b(i) = 1f }
  println(Batch.dot(a, b, n)) // 210.0
  simdsn_free_aligned(a.asInstanceOf[Ptr[Byte]])
  simdsn_free_aligned(b.asInstanceOf[Ptr[Byte]])
```

| Function | Computes |
|---|---|
| `Batch.dot(a, b, n)` | Dot product |
| `Batch.add(a, b, out, n)` | `a + b` |
| `Batch.fma(a, b, c, out, n)` | `a * b + c` |

- **Memory must be aligned to 32 bytes.** Allocate it as `alignedFloats` does above. Unaligned memory crashes the program.
- Allocated memory is not freed automatically.

`Vec8f` lets you write code on 8 elements at a time, but it allocates memory for every operation and is slower than a Scala loop. Use `Batch` when you want speed.

## Performance

Compared with a Scala loop on an AMD Ryzen AI 7 350.

| Operation | Speedup |
|---|---|
| `Batch.fma` | 3.8 to 11.5 times (64 to 1M elements) |
| `Batch.dot` | 2.5 to 5.5 times |

`add` and `fma` run at about the same speed as a C loop that clang vectorizes on its own. The conditions are in the [measurement record](docs/measurements/2026-12-18-devhost-t10-opt.md) (Japanese).

## Documentation

- [Specification](SPEC.md) (Japanese)
- [Design decisions](docs/design-decisions.md) (Japanese)
- [Running the benchmarks](bench/README.md)
- [Changelog](CHANGELOG.md)
- [Contributing](CONTRIBUTING.md)

## License

[LGPL-3.0-only](LICENSE)
