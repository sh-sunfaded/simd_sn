# simd_sn

Scala Native で `@extern` 経由の SIMD 利用を極力楽にするライブラリ。
「Scala だけ書いているのに AVX2 の SIMD が出る」を目指す。

- 設計書: [SPEC.md](SPEC.md) (v0.3: duet検証済み)
- 設計決定の根拠 (ADR): [docs/design-decisions.md](docs/design-decisions.md)
- duet検証記録: [docs/duet/2026-12-17-spec-v0.2-duet.md](docs/duet/2026-12-17-spec-v0.2-duet.md)
- 文献調査まとめ: [docs/literature-survey-2026-12-17.md](docs/literature-survey-2026-12-17.md)
- C++ SIMDライブラリ構造分析: [docs/cpp-simd-libraries-analysis-2026-12-17.md](docs/cpp-simd-libraries-analysis-2026-12-17.md)

## 特徴

- 純Scala風DSL (opaque type + extension + inline) がコンパイル時に `@extern` の C wrapper 呼び出しへ展開される (ポインタABI)
- C 側は AVX2 intrinsics。FFI境界はポインタ渡し、release では ThinLTO で C 側までインライン化
- バインディングは sn-bindgen で自動生成し、生成コードはテストで検証する
- 性能が出るのは縮約 (dot) のバッチAPI。C で書いた要素ごとのループは自動ベクトル化の方が速い (Scala のループはベクトル化されず Batch が速い)。演算ごとの DSL は手軽さ担当 (下の指針節)
- v0.1〜v0.3 は AVX2 + FMA 固定。AVX-512 (Vec16) はオプトイン・性能主張なし。2b (NIR拡張) へ段階移行し Fluorite へ採用予定

## 要件

- CPU: AVX2 + FMA 必須。AVX2非対応CPUでは不正命令で落ちる (SIGILL)。起動時チェックは v0.2以降
- Vec16 を使う場合のみ AVX-512 必須。当面 x86 専用 (NEON はスコープ外)
- JDK 17+, sbt 1.10+, Scala 3.3.6, clang
- OS: Linux / macOS (当面 Windows 対象外)

## 使い方

当面は source dependency (GitHub からの取得)。Maven publish は v0.2以降。

Vec8f の一連 (alloc → 演算 → store → free) と Batch の例。どちらも devhost (2026-12-17) で `sbt "Compile / run"` により実行して確認。

```scala
import scala.scalanative.unsafe.*
import scala.scalanative.unsigned.*
import simd.*
import simd.VecOps.*

object ReadmeSample {

  /* Vec8f: alloc (Zone が必要) → 演算 → store → free */
  def vecDemo(): Unit = Zone {
    val x = Vec8f(1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f)
    val y = Vec8f.fill(2f)
    val s = x + y           // 新しい Vec を確保する
    val z = s.fma(x, y)     // s * x + y (単丸め)
    val d = z.dot(x)        // 固定の縮約木による総和 (Float)
    val out = alloc[Float](8)
    z.store(out)            // 非整列でも書ける
    println(s"lanes: ${(0 until 8).map(i => out(i)).mkString(", ")}")
    println(s"dot: $d")
    s.free; z.free; x.free; y.free
  }

  /* Batch: 入力は 32 バイト整列が必要 (違反は SIGSEGV)。
     公開の整列バッファ確保 API はないため、gen の関数を直接使う。 */
  def alignedFloats(n: Int): Ptr[Float] = {
    val bytes = (n * 4).toUSize.asInstanceOf[simd.gen.common.aliases.size_t]
    val align = 32.toUSize.asInstanceOf[simd.gen.common.aliases.size_t]
    simd.gen.common.functions.simdsn_alloc_aligned(bytes, align).asInstanceOf[Ptr[Float]]
  }

  def freeFloats(p: Ptr[Float]): Unit =
    simd.gen.common.functions.simdsn_free_aligned(p.asInstanceOf[Ptr[Byte]])

  def batchDemo(): Unit = {
    val n = 21              // 8 の倍数でなくてよい (端数はバッチ内で処理)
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

出力:

```
lanes: 5.0, 10.0, 17.0, 26.0, 37.0, 50.0, 65.0, 82.0
dot: 1776.0
dot: 210.0
add[20]: 21.0
fma[20]: 20.5
```

注意:

- `Vec8f.alloc` は C ヒープに確保する。`Zone` は解放を管理しないので、使い終えた Vec (中間結果の `x + y` も含む) は必ず `free` する。
- Batch の入力と出力は 32 バイト整列が必要 (`Batch.dot16` は 64 バイト)。非整列を渡すと整列ロード命令で SIGSEGV になる (NDEBUG でも同じ)。
- 既知の差 (SPEC §4): `Batch.fma` の端数 (n mod 8) は、まれに `Vec8f.fma` と 1 ulp 違う結果になる。`Batch.dot` の縮約順は 8 要素ごとの `Vec8f.dot` の逐次和で、ADR-013 の固定木とは別。Batch と DSL の結果が一致するとは限らない。

## 明示SIMDと自動ベクトル化の棲み分け (devhost 実測, T7)

devhost (AMD Ryzen AI 7 350) での実測。値は ns/要素 の中央値。L1 は clang が自動ベクトル化したスカラー参照ループ。
全 n の表と測定条件: [docs/measurements/2026-12-17-devhost-t7-bench.md](docs/measurements/2026-12-17-devhost-t7-bench.md)

| 演算 | 指針 | 実測 |
|---|---|---|
| 要素ごとの add / fma | C で書けるなら自動ベクトル化に任せる。バッチ・DSL は使わない (n=8 を除く)。Scala のループなら下の注を見る | n=64〜65536 で L1 より遅い。バッチは 1.7〜3.4 倍遅い (n=1024 では 0.034 / 0.047 ns の L1 に対し 3.4 / 3.1 倍)。DSL は n=1024 で L1 の約 1/100 |
| dot (縮約) | `Batch.dot` を使う | n=64〜1M で L1 の 1.75〜2.3 倍速い (n=1024〜1M では 2.08〜1.93 倍) |
| 1 チャンク (n=8) | バッチを使う | バッチは L1 より 1.35〜1.71 倍速い (add 1.71 / fma 1.35 / dot 1.47) |
| 演算ごとの DSL (`Vec8f` の `+` 等) | 性能目的には使わない | add は n=1024 で L1 の約 1/100、dot は約 1/5 |

- 素朴な C ループは clang が add / fma をベクトル化する (ベンチの L1)。Scala で書いたループ (`Ptr[Float]` / `Array[Float]`) は自動ベクトル化されない (objdump で確認)。利用側アプリの実測では、fma は `Batch.fma` が Scala の `a*b+c` ループの 2.3〜3.6 倍、dot は `Batch.dot` が約 2 倍 (n=64 以上): [docs/measurements/2026-12-18-devhost-consumer-bench.md](docs/measurements/2026-12-18-devhost-consumer-bench.md)
- DSL の遅さは主に演算ごとの Vec の確保・解放によると推定する (切り分けの測定は未実施)。
- Vec16 (AVX-512) は性能主張なし (ADR-002)。devhost の数値は記録に残すが、一般化しない。
- 旧記述の「要素ごとの演算は差がほぼない」「dot はスカラの 17 倍」は devhost では再現しなかった (dot は約 2 倍)。17 倍は duet (Xeon) の値。

## 命令セット

- v0.1〜v0.3: AVX2 + FMA 固定 (compileOptions に -mavx2 -mfma)
- Vec16 (AVX-512) はオプトイン・性能主張なし。なお AVX-512 のクロック低下は Intel 限定の知見で、Zen 5 には固定の低下がない (ADR-002/003)
- バイナリ中の AVX-512 命令は `simdsn_vec16f_*` (avx512.c) の中だけ (静的確認、AVX2 のみの CPU での実行は未確認): [docs/measurements/2026-12-17-devhost-avx2-only.md](docs/measurements/2026-12-17-devhost-avx2-only.md)
- runtime dispatch (cpuid切替) は v0.2以降。ARM NEON はスコープ外

## プロジェクト構成

```
build.sbt / project/               sbt設定 (-mavx2 -mfma -ffp-contract=off -DNDEBUG、releaseFull、LTO thin)
src/main/scala/simd/               DSL (Vec.scala, VecOps.scala, Batch.scala, package.scala)
src/main/scala/simd/gen/           sn-bindgen 生成バインディング
src/main/resources/scala-native/simd/  C wrapper (common / sse / avx2 / avx512 の .h/.c)
src/test/scala/simd/               テスト (VecSpec, BatchSpec, BindingsSpec)
src/test/resources/c/simd/         C 側テストハーネス
bench/                             ベンチマーク
docs/                              ADR・duet検証・各種手順・調査資料
.github/workflows/ci.yml           CI (sbt test)
```

## ドキュメント

- [SPEC.md](SPEC.md) — 設計書 (正本)
- [docs/design-decisions.md](docs/design-decisions.md) — 設計決定ログ (ADR)
- [docs/duet/2026-12-17-spec-v0.2-duet.md](docs/duet/2026-12-17-spec-v0.2-duet.md) — duet検証記録
- [docs/testing-strategy.md](docs/testing-strategy.md) — テスト戦略
- [docs/benchmark-plan.md](docs/benchmark-plan.md) — ベンチマーク計画
- [bench/README.md](bench/README.md) — ベンチの実行方法 (`bench/run.sh`)、[docs/measurements/](docs/measurements/) — 実測記録
- [docs/release-process.md](docs/release-process.md) — リリース手順

## 開発に参加する

[CONTRIBUTING.md](CONTRIBUTING.md) を参照。CI (GitHub Actions) で sbt test が自動で走る。

## ライセンス

LGPL-3.0-only。詳細は [LICENSE](LICENSE) を参照。
