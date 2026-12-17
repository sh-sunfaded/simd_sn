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
- 性能の主役は配列単位のバッチAPI (特に縮約)。演算ごとの呼び出しは手軽さ担当
- v0.1〜v0.3 は AVX2 + FMA 固定。AVX-512 (Vec16) はオプトイン・性能主張なし。2b (NIR拡張) へ段階移行し Fluorite へ採用予定

## 要件

- CPU: AVX2 + FMA 必須。AVX2非対応CPUでは不正命令で落ちる (SIGILL)。起動時チェックは v0.2以降
- Vec16 を使う場合のみ AVX-512 必須。当面 x86 専用 (NEON はスコープ外)
- JDK 17+, sbt 1.10+, Scala 3.3.6, clang
- OS: Linux / macOS (当面 Windows 対象外)

## 使い方

当面は source dependency (GitHub からの取得)。Maven publish は v0.2以降。

```scala
import simd_sn.*

val a = Vec8(1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f)
val b = Vec8.fill(2f)
val c = a.add(b).mul(a)   // 要素ごとの演算。書いた順に展開・ビット一致
val d = a.dot(b)          // 固定の縮約木による dot product (仕様で順序を定義)
```

## 明示SIMDと自動ベクトル化の棲み分け (v0.3で確定)

- 縮約 (dot) や依存の強い処理はバッチAPIが効く (duet実測: AVX2バッチのdotはスカラの17倍)
- 単純な要素ごとの演算 (fmaなど) では明示SIMDと自動ベクトル化に差はほぼない。そちらは自動ベクトル化に任せてよい
- 演算ごとの `@extern` 呼び出し (8レーンごと等) は LTO なしでは2.5〜3倍遅い。release(ThinLTO)では差は縮まるが、性能目的ならバッチAPIを使う
- 小さいnや単発の演算ではFFIコストが乗る。迷ったらバッチAPI
- 実測の表 (devhost、演算ごと・nごと) は bench/ 完了後にここへ載せる (計画: docs/benchmark-plan.md)

## 命令セット

- v0.1〜v0.3: AVX2 + FMA 固定 (compileOptions に -mavx2 -mfma)
- Vec16 (AVX-512) はオプトイン・性能主張なし。なお AVX-512 のクロック低下は Intel 限定の知見で、Zen 5 には固定の低下がない (ADR-002/003)
- runtime dispatch (cpuid切替) は v0.2以降。ARM NEON はスコープ外

## プロジェクト構成

```
build.sbt / project/               sbt設定 (compileOptions/LTO thin/-DNDEBUGはrelease)
src/main/scala/simd/               DSL (Vec.scala, VecOps.scala, package.scala)
src/main/scala/simd/gen/           sn-bindgen 生成バインディング
src/main/resources/c/simd/          C wrapper (common.h/.c, avx2.c, avx512.c)
src/test/scala/simd/               テスト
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
- [docs/release-process.md](docs/release-process.md) — リリース手順

## 開発に参加する

[CONTRIBUTING.md](CONTRIBUTING.md) を参照。CI (GitHub Actions) で sbt test が自動で走る。

## ライセンス

LGPL-3.0-only。詳細は [LICENSE](LICENSE) を参照。
