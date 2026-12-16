# simd_sn

Scala Native で `@extern` 経由の SIMD 利用を極力楽にするライブラリ。
「Scala だけ書いているのに AVX2 の SIMD が出る」を目指す。

- 設計書: [SPEC.md](SPEC.md)
- 設計決定の根拠 (ADR): [docs/design-decisions.md](docs/design-decisions.md)
- 文献調査まとめ: [docs/literature-survey-2026-12-17.md](docs/literature-survey-2026-12-17.md)
- C++ SIMDライブラリ構造分析: [docs/cpp-simd-libraries-analysis-2026-12-17.md](docs/cpp-simd-libraries-analysis-2026-12-17.md)

## 特徴

- 純Scala風DSL (opaque type + extension + inline) がコンパイル時に `@extern` の C wrapper 呼び出しへ展開される
- C 側は AVX2 intrinsics で記述し、C++並みの性能を確保
- Scala⇄C のバインディングは sn-bindgen で C ヘッダから自動生成 (生成コードはテストで検証)
- v0.1 は AVX2 + FMA 固定。AVX-512 (Vec16) はオプトイン
- 将来は NIR レベルの拡張 (2b) へ段階移行し、Fluorite (ai-terminal-mcp) へ採用予定

## 要件

- CPU: AVX2 + FMA 必須 (Vec16 を使う場合のみ AVX-512 必須。当面 x86 専用、ARM NEON はスコープ外)
- JDK 17+, sbt 1.10+, Scala 3.3.6, clang
- OS: Linux / macOS (当面 Windows は対象外)

## 使い方

当面は source dependency (GitHub からの取得) を想定。Maven Central publish は v0.2以降に検討 (ADR-010)。

```scala
import simd_sn.*

val a = Vec8(1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f)
val b = Vec8.fill(2f)
val c = a.add(b).mul(a)   // すべて inline 展開され @extern 呼び出しへ
val d = a.dot(b)          // hsum まで含めた dot product
```

## 明示SIMDと自動ベクトル化の棲み分け

- 小さいループや単発の演算では FFI (`@extern`) 越しの呼び出しコストが乗り、スカラーが勝つ場合がある
- 本ライブラリは「1回の呼び出しで多要素をまとめて処理する」使い方を前提に設計している (FFIコストを吸収するため)
- `releaseFull` (-O3) では LLVM の自動ベクトル化も効くため、単純なループは自動ベクトル化に任せ、DSL は複雑なカーネル (fma/dot/mask等) に使うのが基本指針
- 実測による3水準比較は bench/ を参照 (計画: docs/benchmark-plan.md)

## 命令セット

- v0.1: AVX2 + FMA 固定 (ビルド時に -mavx2 -mfma を付与)
- Vec16 (AVX-512) はオプトイン。使う場合は AVX-512 対応 CPU で実行すること (実行時判定は行わない)
- runtime dispatch (cpuid でカーネル切替) は v0.2以降に追加予定。ARM NEON は当面スコープ外

## プロジェクト構成

```
build.sbt / project/               sbt設定
src/main/scala/simd/               DSL (Vec.scala, VecOps.scala, package.scala)
src/main/scala/simd/gen/           sn-bindgen 生成バインディング
src/main/resources/c/simd/          C wrapper (common.h, avx2.c, avx512.c)
src/test/scala/simd/               テスト
bench/                             ベンチマーク
docs/                              ADR・テスト戦略・ベンチ計画・リリース手順・調査資料
.github/workflows/ci.yml           CI (sbt test)
```

## ドキュメント

- [SPEC.md](SPEC.md) — 設計書 (正本)
- [docs/design-decisions.md](docs/design-decisions.md) — 設計決定ログ (ADR)
- [docs/testing-strategy.md](docs/testing-strategy.md) — テスト戦略
- [docs/benchmark-plan.md](docs/benchmark-plan.md) — ベンチマーク計画
- [docs/release-process.md](docs/release-process.md) — リリース手順

## 開発に参加する

[CONTRIBUTING.md](CONTRIBUTING.md) を参照。CI (GitHub Actions) で sbt test が自動で走る。

## ライセンス

LGPL-3.0-only。詳細は [LICENSE](LICENSE) を参照。
