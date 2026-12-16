successfully downloaded text file (SHA: 4e2eefde2e44d3f1b6b248d609d7c3c46b0033a3)successfully downloaded text file (SHA: ad36ce99be4d5de1ada2fd059e3fcbce7be5b721)successfully downloaded text file (SHA: a8d1563a49fd4cc60d457dba0b99edd7dcf69e21)successfully downloaded text file (SHA: e1e6740297b41268c35367e5dfa9bff8af213a06)successfully downloaded text file (SHA: aa2fa35858711497bbcd65588dc5b11fa89581fb)successfully downloaded text file (SHA: 4a86ffdcb136b8287119879abc0f8d8ad2b72c8f)successfully downloaded text file (SHA: 0e0f2c30b6d4c0b318a04c04bfa24ff0dea192e0)# simd_sn 設計書 v0.1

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
## 9. 参考文献 (2026-12-17 調査ループ1, Semantic Scholar経由で収集)

- Kruppe, Oppermann, Sommer, Koch. "Extending LLVM for Lightweight SPMD Vectorization: Using SIMD and Vector Instructions Easily from Any Language." CGO 2019. https://ieeexplore.ieee.org/document/8661165/ — 2b (コンパイラ/LLVM拡張で任意言語からSIMDを叩く) の直接の先行研究。フロントエンド別コード29〜37行でC/C++/RustにSIMDを足せると主張
- Stojanov, Ofenbeck, Rompf, Püschel. "Abstracting Vector Architectures in Library Generators: Case Study Convolution Filters." ARRAY@PLDI 2014. https://dl.acm.org/doi/10.1145/2627373.2627376 — 2a (DSL/ジェネレータ側でベクトルアーキテクチャを抽象化する) 設計の参考
- Amiri, Shahbahrami, Pohl, Juurlink. "Performance evaluation of implicit and explicit SIMDization." Microprocessors and Microsystems 63:158-168, 2018. https://www.sciencedirect.com/science/article/abs/pii/S0141933117304970 — 自動ベクトル化 vs 明示intrinsicsの性能比較。棲み分け指針の根拠
- Halli, Charles, Méhaut. "Performance comparison between Java and JNI for optimal implementation of computational micro-kernels." arXiv:1412.6765, 2014. https://arxiv.org/abs/1412.6765 — FFI (JNI) 経由マイクロカーネルの呼び出しコストとアライメント等の最適化。2aのFFIオーバーヘッド見積もりの根拠
- (ループ2追加) Rompf & Odersky. "Lightweight modular staging: a pragmatic approach to runtime code generation and compiled DSLs." Communications of the ACM 55(6), 2012. https://dl.acm.org/doi/10.1145/2184319.2184345 — Scalaのstaging/DSLの理論的基盤
- (ループ2追加) Pietrzyk, Krause, Habich, Lehner. "Designing and Implementing a Generator Framework for a SIMD Abstraction Library" (TSLGen). arXiv:2407.18728, 2024. https://arxiv.org/abs/2407.18728 — SIMD抽象化ライブラリをジェネレータで丸ごと生成する end-to-end フレームワーク。2aの構成の直接参考
- (ループ2追加) Cai et al. "Fortifying the Seams Between C/C++ and Rust: Characterizing Bugs in Interop Tools." ACM TOSEM, 2026. https://dl.acm.org/doi/10.1145/3795532 — bindgen等の相互運用ツール320件のバグ分析。生成コードの正しさが主課題 (sn-bindgen採用時の検査設計の根拠)
- (ループ3追加) Stucki, Biboudis, Doeraene, Odersky. "A Practical Unification of Multi-stage Programming and Macros." GPCE 2018. http://biboudis.github.io/papers/pcp-gpce18.pdf — Scala 3のquotes/splices (DSLのコンパイル時展開) の理論的基盤
- (ループ3追加) Shabalin. "Just-in-time performance without warm-up" (博士論文, EPFL 2020). https://infoscience.epfl.ch/record/275338?ln=en — Scala NativeのNIR設計。HotSpotを上回るベンチ多数。2b (NIR拡張) の実現可能性の根拠
- (ループ3追加) Wang, Wu, Tanase, Serrano, Moreira. "Simple, portable and fast SIMD intrinsic programming: generic simd library." WPMVP 2014. https://dl.acm.org/doi/10.1145/2568058.2568059 — ポータブルなSIMD抽象化ライブラリの古典的実例
- (ループ3追加) Martínez-Davies et al. "Code Rejuvenation: From Vector Compiler Intrinsics to Portable Standardized SIMD." Int. J. Parallel Programming, 2025 — intrinsicsから標準化SIMDへの移植手法。ポータビリティ設計の参考
- (ループ4追加) Lemire et al. "Technical Report: Mechanism to Mitigate AVX-Induced Frequency Reduction." arXiv:1901.04982, 2019. https://ar5iv.labs.arxiv.org/html/1901.04982 — AVX-512の重い命令で周波数が落ちる問題と緩和策。AVX2優先・AVX-512はオプトインにする設計根拠
- (ループ4追加) Scala Native 公式ドキュメント "Building projects with sbt" (nativeConfig / Cコードの同梱とリンク). https://scala-native.org/en/latest/user/sbt.html — build.sbtでのC wrapper同梱・linkingOptions設定の根拠
- (ループ4追加) rust-lang/stdarch の runtime CPU feature detection (関数マルチバージョニング). https://deepwiki.com/rust-lang/stdarch/8-runtime-cpu-feature-detection — 起動時にcpuidでAVX2/AVX-512等を判定してカーネルをディスパッチする方式。本ライブラリの命令セット選択層の参考
- (ループ4追加) C11 の整列確保 (aligned_alloc / alignas) による64Bアライメント (AVX-512要件). C側アロケータ設計の根拠
- (ループ5追加) Stucki. "Semantics-Preserving Inlining for Metaprogramming" (Scala 2020). http://biboudis.github.io/papers/inlining-scala20.pdf と SIP-35 opaque types (https://docs.scala-lang.org/scala3/book/types-opaque-types.html) — Scala 3のinline/opaque typeによるゼロコスト抽象の基盤。DSL表層の根拠
- (ループ5追加) sn-bindgen 公式 (indoorvivants/sn-bindgen): https://github.com/indoorvivants/sn-bindgen と設定ドキュメント https://sn-bindgen.indoorvivants.com/quickstart/ — sbtプラグインとしてCヘッダーからScala 3 Nativeバインディングを自動生成。T3の実装根拠
- (ループ5追加) Dolbeau. "Theoretical Peak FLOPS per instruction set on modern Intel CPUs." http://dolbeau.name/dolbeau/publications/peak.pdf — 命令セット別の理論ピークFLOPS。ベンチマーク(M2)の上限見積もりの根拠
- (ループ5追加) Porpodas et al. "Throttling Automatic Vectorization: When Less Is More." PACT 2015. https://www.cl.cam.ac.uk/~tmj32/papers/docs/porpodas15-pact.pdf — LLVMの自動ベクトル化は過剰だと逆効果な場合がある (TSLP)。自動ベクトル化との棲み分け指針の根拠
- (ループ6追加) dyu/ffi-overhead: https://github.com/dyu/ffi-overhead — 各言語のC FFI呼び出しコスト比較データ。@extern呼び出しコスト見積もりの実測参考
- (ループ6追加) AVX-512圧縮命令 (vpcompressd/VPCMPUQマスク) の実用例: arXiv:2508.19891 (https://arxiv.org/html/2508.19891) と loonatick-src blog "Accelerating copy_if using SIMD" (https://loonatick-src.github.io/posts/vectorized-copy-if-analysis/) — マスク一括圧縮の使いどころの参考
- (ループ6追加) 関数マルチバージョニング: MaskRay blog (https://maskray.me/blog/2023-02-05-function-multi-versioning) と LLVM RFC "-fauto-target-clones" (https://discourse.llvm.org/t/rfc-compiler-driven-cpu-dispatch-for-x86-fauto-target-clones/92960) — C側カーネルのISA別クローン自動生成とディスパッチ。命令セット選択層の実装参考
- (ループ6追加) Scala Native 0.5.x changelog: https://scala-native.org/en/latest/changelog/0.5.x/0.5.10.html 他 — GC (Immix/Commix) とリリースノート。0.5系の性能・安定性の前提確認
- (ループ7追加) Scala 3 公式 macros/quotes ドキュメント: https://docs.scala-lang.org/scala3/guides/macros/quotes.html と https://docs.scala-lang.org/scala3/reference/metaprogramming/macros.html — quotes/splicesによるコンパイル時コード生成の公式根拠
- (ループ7追加) Scala Native contrib ドキュメント "The compiler plugin and code generator": https://scala-native.org/en/latest/contrib/compiler.html — nscpluginがNIR (LLVM asmのサブセット) を生成することの公式確認。2b (NIR拡張) の入口
- (ループ7追加) Intel AVX-512 Technology Guide (データpermute): https://cdrdv2-public.intel.com/742407/742407_Intel_AVX-512_Permuting_Data_AVX_Registers_TG_Rev1p0.pdf — hsum/reduce系の落とし穴と回避策。dot/hsum実装の参考
- (ループ7追加) レーン汎用SIMD API設計: generic_simd (https://github.com/genericsimd/generic_simd), Shnatsel "The state of SIMD in Rust in 2026" (https://shnatsel.github.io/state-of-simd-rust-2026/), C++ P3287R3 std::simd (https://www.open-std.org/jtc1/sc22/wg21/docs/papers/2025/p3287r3.pdf) — Vec4/8/16をレーン数で汎用化するAPI設計の参考
