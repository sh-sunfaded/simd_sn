# simd_sn 設計書 v0.2

Scala Native で `@extern` 経由の SIMD 利用を極力楽にするライブラリ。
ユーザーが書くコードは純粋な Scala に見えることを理想とする。

- repo: https://github.com/sh-sunfaded/simd_sn
- 作成日: 2026-12-17 / v0.2更新日: 2026-12-17
- ステータス: 設計確定済み。実装は未着手 (T2以降が実装タスク。T1は完了)
- 後続採用先: Fluorite (ai-terminal-mcp プロジェクト) への採用を予定

v0.1からの変更点: 旧§7の未決事項をすべて決定し (§6〜§8)、API仕様 (§4) と
実装タスク分割 (§10) を追加した。決定の根拠は docs/design-decisions.md (ADR) に記録する。

## 1. 目的

Scala Native には組み込みの SIMD intrinsics が無いため、現状で SIMD を使うには
C/C++ ラッパーを `@extern` で呼ぶか、LLVM の自動ベクトル化に頼るしかない。
本ライブラリは前者を DSL で包み、「Scala だけ書いているのに SIMD が出る」
体験を提供する。

## 2. 方針 (採択済み、ADR-001)

案2「Scala DSL + コンパイル時生成」を採択し、段階移行で進める。

- **2a (最初に実装)**: Scala 3 の `opaque type` / `AnyVal` + `extension` + `inline`
  による DSL がコンパイル時に `@extern` の C wrapper 呼び出しへ展開される層。
  C 側は AVX2/AVX-512 intrinsics で記述し C++ 並みの性能を確保する。
  Scala と C のバインディングは sn-bindgen で C ヘッダーから自動生成し、
  生成コードはテストで検証する (ADR-005)。
- **2b (後続)**: コミュニティが育ってから、Scala Native コンパイラプラグインで
  NIR レベルのベクトル intrinsic を追加し、DSL から直接 NIR を発行する層へ移行する。
  v0.1 では拡張ポイントのみ確保 (ADR-008)。

## 3. アーキテクチャ

ユーザーコード (純Scala風) 例: `Vec8(...).add(other).dot()`
  -> Scala 3 inline / macro によるコンパイル時展開 (書いた順に展開される)
  -> @extern C wrapper 呼び出し (sn-bindgen が自動生成)
  -> C コンパイル (clang, -mavx2 -mfma 等) -> AVX2/AVX-512 intrinsics

層の責務:

| 層 | 場所 | 責務 |
|---|---|---|
| DSL 表層 | src/main/scala/simd/ (Vec.scala, VecOps.scala) | opaque type + extension + inline。ゼロコスト抽象 |
| バインディング | src/main/scala/simd/gen/ (sn-bindgen生成) | C ヘッダとの橋。直接手編集しない |
| C wrapper | src/main/resources/c/simd/ (common.h, avx2.c, avx512.c) | intrinsics による実装 + アライメント確保 |
| テスト | src/test/scala/simd/ + C側assert | docs/testing-strategy.md 参照 |
| ベンチ | bench/ | 3水準比較 (docs/benchmark-plan.md) |

- アライメント (AVX2=32B, AVX-512=64B) は C 側で確保する (C11 aligned_alloc)。
  `stackalloc` の ABI 依存のアライメントは使わない (ADR-006)。
- `nativeConfig` の `releaseFull` (-O3) 時の LLVM 自動ベクトル化も併用し、
  明示 SIMD との棲み分けは README で指針を示す (ADR-007)。

## 4. API仕様 (v0.1スコープ)

型はすべて Float32 レーン (整数型は v0.2以降):

| 型 | レーン数 | 命令幅 | 要件 |
|---|---|---|---|
| Vec4 | 4 | 128bit | AVX2 ビルドで動く (必須要件はAVX2) |
| Vec8 | 8 | 256bit | AVX2 + FMA (v0.1の既定エントリ) |
| Vec16 | 16 | 512bit | AVX-512 必須 (オプトイン、実行時判定なし) |

演算 (v0.1で実装するもの):

| 操作 | 意味 |
|---|---|
| load(p: Ptr[Float]) | 整列必須ロード (Vec8=32B, Vec16=64B) |
| loadUnaligned(p: Ptr[Float]) | 非整列許容ロード |
| store(p: Ptr[Float]) / storeUnaligned(p) | 上に同じ |
| fill(x: Float) | 全レーンに x をブロードキャスト |
| add / sub / mul (b) | 要素ごとの演算 |
| fma(b, c) | a*b+c (融合単丸め) |
| dot(b) | レーン積の総和を hsum して Float で返す |

セマンティクス:

- 呼び出しは extension メソッド名で書く (a.add(b) 形式)。すべて inline 展開され @extern 呼び出しになる
- 書いた順に展開されるため、浮動小数点の演算順序はユーザーが制御できる (コンパイラは並べ替えない)
- FFI 境界ではベクトルを __m256/__m512 のまま受け渡し、スカラー化しない
- load/store の整列契約違反は未定義動作ではなく、C側アサートで検出する (テストで検証)
- v0.2以降の拡張候補: div, sqrt, min/max, compare+mask, select, gather/scatter, 整数型 (Vec8I等), reduce各種

## 5. ファイル構成

```
build.sbt / project/               sbt設定 (Scala 3.3.6, sbt-scala-native 0.5.11, releaseFull, -mavx2 -mfma)
src/main/scala/simd/               Vec.scala, VecOps.scala, package.scala
src/main/scala/simd/gen/           sn-bindgen 生成バインディング
src/main/resources/c/simd/          common.h, avx2.c, avx512.c
src/test/scala/simd/               単体テスト
bench/                             ベンチマーク (スカラー/自動ベクトル化/DSL)
docs/                              ADR・テスト戦略・ベンチ計画・リリース手順・文献調査
.github/workflows/ci.yml           CI (sbt test)
.github/ISSUE_TEMPLATE/            bug_report / feature_request
README.md / SPEC.md / LICENSE / CONTRIBUTING.md / CHANGELOG.md (T9で追加)
```

## 6. 命令セット・ディスパッチ・ライセンス (旧未決を決定)

- 命令セット優先順 (ADR-002): AVX2 を v0.1 の既定かつ唯一の必須要件とする (-mavx2 -mfma)。
  AVX-512 は Vec16 のオプトイン。根拠: AVX-512 downclocking (arXiv:1901.04982)
- runtime dispatch (ADR-003): v0.1 は AVX2 固定。cpuid ディスパッチ層 (stdarch方式) は
  v0.2以降の拡張ポイントとして構造だけ残す
- ARM NEON (ADR-009): v0.1〜v0.2 のスコープ外。2b以降の検討課題
- ライセンス (ADR-004): LGPL-3.0-only (Fluorite/mikoto/scala-linear と整合)

## 7. バージョニング・公開 (ADR-010)

- SemVer。v0.1.0 = 2a が動く最初の版。0.x 期間の破壊的変更はマイナーで行い CHANGELOG.md に明記
- 公開: 当面は GitHub (ソース配布 + Release)。Maven Central publish は v0.2以降に検討
- リリース手順: docs/release-process.md

## 8. テスト・ベンチマーク

- テスト戦略: docs/testing-strategy.md (C側assert + Scala側スカラー参照比較 + sn-bindgen生成コード検証 + アライメント契約)
- ベンチマーク計画 (M2: スカラー/自動ベクトル化/DSL の3水準比較): docs/benchmark-plan.md

## 9. マイルストーン

- M1: DSL の型と API 骨格 (Vec4/Vec8/Vec16, add/sub/mul/fma/dot) + C wrapper + sn-bindgen 統合 = T1〜T6
- M2: ベンチマーク 3 水準比較 = T7
- M3: ドキュメント完全版 = T8
- M4: リリース準備 = T9。2b への段階移行および Fluorite への採用は M4以降

## 10. 実装タスク分割 T1〜T9

| ID | 内容 | 状態 |
|---|---|---|
| T1 | sbtスキャフォールド (build.sbt, plugins.sbt, build.properties, package.scala, common.h雛形, README) | 完了 |
| T2 | C wrapperコア (avx2.c: vec8f add/sub/mul/fma/dot + common.h allocator実装 + C側assertテスト) | 未着手 |
| T3 | sn-bindgen統合 (生成バインディング + 生成コードの検証テスト) | 未着手 |
| T4 | Scala DSL Vec8 (opaque type + extension + inline → @extern) | 未着手 |
| T5 | Vec4/Vec16 と load/store 系の追加 | 未着手 |
| T6 | アライメント契約の実装と検証 (32B/64B, loadUnaligned/storeUnaligned) | 未着手 |
| T7 | ベンチマーク3水準比較 (bench/) | 未着手 |
| T8 | ドキュメント整備 (README完全版, 棲み分け指針, 命令セット要件) | 未着手 |
| T9 | リリース準備 (CHANGELOG.md, タグ, GitHub Release) | 未着手 |

## 11. リスク

- 小さいループでは FFI 越しの呼び出しコストが乗りスカラーが勝つ場合がある -> バッチAPI設計 + README で棲み分け指針を明記 (ADR-007)
- 2b はコンパイラバージョン追従コストが高い -> 段階移行で吸収 (ADR-001/008)
- sn-bindgen 生成コードのバグ -> 生成コードへのテスト検証で吸収 (ADR-005, Cai et al. TOSEM 2026)
- hsum の加算順序は実装依存 -> テストは epsilon 比較で吸収 (docs/testing-strategy.md)

## 12. 参考文献 (2026-12-17 調査ループ1〜7, Semantic Scholar経由で収集, 計27件)

- Kruppe, Oppermann, Sommer, Koch. "Extending LLVM for Lightweight SPMD Vectorization: Using SIMD and Vector Instructions Easily from Any Language." CGO 2019. https://ieeexplore.ieee.org/document/8661165/ — 2b (コンパイラ/LLVM拡張で任意言語からSIMDを叩く) の直接の先行研究。フロントエンド別コード29〜37行でC/C++/RustにSIMDを足せると主張
- Stojanov, Ofenbeck, Rompf, Püschel. "Abstracting Vector Architectures in Library Generators: Case Study Convolution Filters." ARRAY@PLDI 2014. https://dl.acm.org/doi/10.1145/2627373.2627376 — 2a (DSL/ジェネレータ側でベクトルアーキテクチャを抽象化する) 設計の参考
- Amiri, Shahbahrami, Pohl, Juurlink. "Performance evaluation of implicit and explicit SIMDization." Microprocessors and Microsystems 63:158-168, 2018. https://www.sciencedirect.com/science/article/abs/pii/S0141933117304970 — 自動ベクトル化 vs 明示intrinsicsの性能比較。棲み分け指針の根拠
- Halli, Charles, Méhaut. "Performance comparison between Java and JNI for optimal implementation of computational micro-kernels." arXiv:1412.6765, 2014. https://arxiv.org/abs/1412.6765 — FFI (JNI) 経由マイクロカーネルの呼び出しコストとアライメント等の最適化。2aのFFIオーバーヘッド見積もりの根拠
- Rompf & Odersky. "Lightweight modular staging: a pragmatic approach to runtime code generation and compiled DSLs." Communications of the ACM 55(6), 2012. https://dl.acm.org/doi/10.1145/2184319.2184345 — Scalaのstaging/DSLの理論的基盤
- Pietrzyk, Krause, Habich, Lehner. "Designing and Implementing a Generator Framework for a SIMD Abstraction Library" (TSLGen). arXiv:2407.18728, 2024. https://arxiv.org/abs/2407.18728 — SIMD抽象化ライブラリをジェネレータで丸ごと生成する end-to-end フレームワーク。2aの構成の直接参考
- Cai et al. "Fortifying the Seams Between C/C++ and Rust: Characterizing Bugs in Interop Tools." ACM TOSEM, 2026. https://dl.acm.org/doi/10.1145/3795532 — bindgen等の相互運用ツール320件のバグ分析。生成コードの正しさが主課題 (sn-bindgen採用時の検査設計の根拠)
- Stucki, Biboudis, Doeraene, Odersky. "A Practical Unification of Multi-stage Programming and Macros." GPCE 2018. http://biboudis.github.io/papers/pcp-gpce18.pdf — Scala 3のquotes/splices (DSLのコンパイル時展開) の理論的基盤
- Shabalin. "Just-in-time performance without warm-up" (博士論文, EPFL 2020). https://infoscience.epfl.ch/record/275338?ln=en — Scala NativeのNIR設計。HotSpotを上回るベンチ多数。2b (NIR拡張) の実現可能性の根拠
- Wang, Wu, Tanase, Serrano, Moreira. "Simple, portable and fast SIMD intrinsic programming: generic simd library." WPMVP 2014. https://dl.acm.org/doi/10.1145/2568058.2568059 — ポータブルなSIMD抽象化ライブラリの古典的実例
- Martínez-Davies et al. "Code Rejuvenation: From Vector Compiler Intrinsics to Portable Standardized SIMD." Int. J. Parallel Programming, 2025 — intrinsicsから標準化SIMDへの移植手法。ポータビリティ設計の参考
- Lemire et al. "Technical Report: Mechanism to Mitigate AVX-Induced Frequency Reduction." arXiv:1901.04982, 2019. https://ar5iv.labs.arxiv.org/html/1901.04982 — AVX-512の重い命令で周波数が落ちる問題と緩和策。AVX2優先・AVX-512はオプトインにする設計根拠
- Scala Native 公式ドキュメント "Building projects with sbt" (nativeConfig / Cコードの同梱とリンク). https://scala-native.org/en/latest/user/sbt.html — build.sbtでのC wrapper同梱・linkingOptions設定の根拠
- rust-lang/stdarch の runtime CPU feature detection (関数マルチバージョニング). https://deepwiki.com/rust-lang/stdarch/8-runtime-cpu-feature-detection — 起動時にcpuidでAVX2/AVX-512等を判定してカーネルをディスパッチする方式。命令セット選択層の参考
- C11 の整列確保 (aligned_alloc / alignas) による64Bアライメント (AVX-512要件). C側アロケータ設計の根拠
- Stucki. "Semantics-Preserving Inlining for Metaprogramming" (Scala 2020). http://biboudis.github.io/papers/inlining-scala20.pdf と SIP-35 opaque types (https://docs.scala-lang.org/scala3/book/types-opaque-types.html) — Scala 3のinline/opaque typeによるゼロコスト抽象の基盤。DSL表層の根拠
- sn-bindgen 公式 (indoorvivants/sn-bindgen): https://github.com/indoorvivants/sn-bindgen と設定ドキュメント https://sn-bindgen.indoorvivants.com/quickstart/ — sbtプラグインとしてCヘッダーからScala 3 Nativeバインディングを自動生成。T3の実装根拠
- Dolbeau. "Theoretical Peak FLOPS per instruction set on modern Intel CPUs." http://dolbeau.name/dolbeau/publications/peak.pdf — 命令セット別の理論ピークFLOPS。ベンチマーク(M2)の上限見積もりの根拠
- Porpodas et al. "Throttling Automatic Vectorization: When Less Is More." PACT 2015. https://www.cl.cam.ac.uk/~tmj32/papers/docs/porpodas15-pact.pdf — LLVMの自動ベクトル化は過剰だと逆効果な場合がある。自動ベクトル化との棲み分け指針の根拠
- dyu/ffi-overhead: https://github.com/dyu/ffi-overhead — 各言語のC FFI呼び出しコスト比較データ。@extern呼び出しコスト見積もりの実測参考
- AVX-512圧縮命令 (vpcompressd/VPCMPUQマスク) の実用例: arXiv:2508.19891 (https://arxiv.org/html/2508.19891) と loonatick-src blog "Accelerating copy_if using SIMD" (https://loonatick-src.github.io/posts/vectorized-copy-if-analysis/) — マスク一括圧縮の使いどころの参考
- 関数マルチバージョニング: MaskRay blog (https://maskray.me/blog/2023-02-05-function-multi-versioning) と LLVM RFC "-fauto-target-clones" (https://discourse.llvm.org/t/rfc-compiler-driven-cpu-dispatch-for-x86-fauto-target-clones/92960) — C側カーネルのISA別クローン自動生成とディスパッチ。命令セット選択層の実装参考
- Scala Native 0.5.x changelog: https://scala-native.org/en/latest/changelog/0.5.x/0.5.10.html 他 — GC (Immix/Commix) とリリースノート。0.5系の性能・安定性の前提確認
- Scala 3 公式 macros/quotes ドキュメント: https://docs.scala-lang.org/scala3/guides/macros/quotes.html と https://docs.scala-lang.org/scala3/reference/metaprogramming/macros.html — quotes/splicesによるコンパイル時コード生成の公式根拠
- Scala Native contrib ドキュメント "The compiler plugin and code generator": https://scala-native.org/en/latest/contrib/compiler.html — nscpluginがNIR (LLVM asmのサブセット) を生成することの公式確認。2b (NIR拡張) の入口
- Intel AVX-512 Technology Guide (データpermute): https://cdrdv2-public.intel.com/742407/742407_Intel_AVX-512_Permuting_Data_AVX_Registers_TG_Rev1p0.pdf — hsum/reduce系の落とし穴と回避策。dot/hsum実装の参考
- レーン汎用SIMD API設計: generic_simd (https://github.com/genericsimd/generic_simd), Shnatsel "The state of SIMD in Rust in 2026" (https://shnatsel.github.io/state-of-simd-rust-2026/), C++ P3287R3 std::simd (https://www.open-std.org/jtc1/sc22/wg21/docs/papers/2025/p3287r3.pdf) — Vec4/8/16をレーン数で汎用化するAPI設計の参考
