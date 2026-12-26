# simd_sn

[English](README.md) | 日本語

Scala Nativeから、CPUのSIMD命令(AVX2)を使うためのライブラリです。`Float` の配列の足し算、積和、内積を、Scalaのループより速く計算できます。

## 必要環境

- AVX2とFMAに対応したx86-64のCPU。**対応していないCPUでは、実行時に異常終了します**
- LinuxまたはmacOS
- JDK 17以上、sbt 1.10以上、Scala 3.3.6、clang

## 導入

`build.sbt` に追加します。

```scala
libraryDependencies += "io.github.sh-sunfaded" %%% "simd_sn_native0.5_3" % "0.1.0"

nativeConfig ~= { _.withCompileOptions(Seq("-mavx2", "-mfma", "-ffp-contract=off")) }
```

## 使い方

配列全体をまとめて計算する `Batch` を使います。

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

| 関数 | 計算 |
|---|---|
| `Batch.dot(a, b, n)` | 内積 |
| `Batch.add(a, b, out, n)` | `a + b` |
| `Batch.fma(a, b, c, out, n)` | `a * b + c` |

- **メモリは32バイト境界にそろえてください。** 上の `alignedFloats` のように確保します。そろっていないと異常終了します。
- 確保したメモリは自動では解放されません。

8要素ずつ書ける `Vec8f` もありますが、1演算ごとにメモリを確保するため、Scalaのループより遅くなります。速さが目的なら `Batch` を使ってください。

## 速さ

AMD Ryzen AI 7 350での、Scalaのループとの比較です。

| 計算 | 速さ |
|---|---|
| `Batch.fma` | 3.8〜11.5倍(64〜100万要素) |
| `Batch.dot` | 2.5〜5.5倍 |

`add` と `fma` は、clangが自動で最適化したCのループとほぼ同じ速さです。測定条件は[測定記録](docs/measurements/2026-12-18-devhost-t10-opt.md)にあります。

## ドキュメント

- [設計書](SPEC.md)
- [設計判断の記録](docs/design-decisions.md)
- [ベンチマークの実行方法](bench/README.md)
- [変更履歴](CHANGELOG.md)
- [開発への参加](CONTRIBUTING.md)

## ライセンス

[LGPL-3.0-only](LICENSE)
