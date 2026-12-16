# simd_sn 設計書 v0.1

Scala Native で `@extern` 経由の SIMD 利用を極力楽にするライブラリ。
ユーザーが書くコードは純粋な Scala に見えることを理想とする。

- repo: https://github.com/sh-sunfaded/simd_sn
- 作成日: 2026-12-17
- ステータス: 設計のみ。実装は未着手
- 後続採用先: Fluorite (ai-terminal-mcp プロジェクト) への採用を予定

## 1. 目的

Scala Native には組み込みの SIMD intrinsics が無いため、現状で SIMD を使うには
C/C++ ラッパーを `@extern` で呼ぶか、LLVM の自動ベクトル化に頼るしかない。
本ライブラリは前者を DSL で包み、「Scala だけ書いているのに SIMD が出る」
体験を提供する。

## 2. 方針 (採択済み)

案2「Scala DSL + コンパイル時生成」を採択し、段階移行で進める。

- **2a (最初に実装)**: Scala 3 の `opaque type` / `AnyVal` + `extension` + `inline`
  による DSL がコンパイル時に `@extern` の C wrapper 呼び出しへ展開される層。
  C 側は AVX2/AVX-512 intrinsics で記述し C++ 並みの性能を確保する。
  Scala と C のバインディングは sn-bindgen で C ヘッダーから自動生成する。
- **2b (後続)**: コミュニティが育ってから、Scala Native コンパイラプラグインで
  NIR レベルのベクトル intrinsic を追加し、DSL から直接 NIR を発行する層へ移行する。

## 3. アーキテクチャ

ユーザーコード (純Scala風) 例: `Vec8(...).add(other).dot()`
  -> Scala 3 inline / macro によるコンパイル時展開
  -> @extern C wrapper 呼び出し (sn-bindgen が自動生成)
  -> C コンパイル (clang, -mavx2 等) -> AVX2/AVX-512 intrinsics

- アライメント (AVX2=32B, AVX-512=64B) は C 側で確保する。`stackalloc` の
  ABI 依存のアライメントは使わない (Scala 3 での誤割当 issue あり)。
- `nativeConfig` の `releaseFull` (-O3) 時の LLVM 自動ベクトル化も併用し、
  明示 SIMD との棲み分けは README で指針を示す。

## 4. API 例 (目標形)

    import simd_sn.*

    val a = Vec8(1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f)
    val b = Vec8.fill(2f)
    val c = a.add(b).mul(a)   // すべて inline 展開され @extern 呼び出しへ
    val d = a.dot(b)          // hsum まで含めた dot product

## 5. ファイル構成 (計画)

    build.sbt                        nativeConfig (releaseFull, linkingOptions)
    src/main/resources/c/simd/       common.h, avx2.c, avx512.c
    src/main/scala/simd/             Vec.scala, VecOps.scala, package.scala
    src/main/scala/simd/gen/         sn-bindgen 生成バインディング
    src/test/scala/simd/            単体テスト
    bench/                           ベンチマーク (スカラー/自動ベクトル化/DSL)
    README.md
    SPEC.md                          本書

## 6. マイルストーン

- M1: DSL の型と API 骨格 (Vec4/Vec8/Vec16, add/sub/mul/fma/dot) + C wrapper + sn-bindgen 統合
- M2: ベンチマーク 3 水準比較 (スカラー / 自動ベクトル化 / DSL 経由)
- M3: ドキュメント (命令セット要件、棲み分け指針、2b 拡張ポイント)
- M4以降: 2b への段階移行、および Fluorite への採用

## 7. 未決事項

- ライセンス (他プロジェクトは LGPL-3.0-only が多い)
- 命令セット優先順 (AVX2 先行か AVX-512 先行か)
- ARM NEON 対応の時期

## 8. リスク

- 小さいループでは FFI 越しの呼び出しコストが乗りスカラーが勝つ場合がある -> README で棲み分け指針を明記
- 2b はコンパイラバージョン追従コストが高い -> 段階移行で吸収する
