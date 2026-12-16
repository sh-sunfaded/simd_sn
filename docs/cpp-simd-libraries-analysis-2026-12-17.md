# C++ SIMD命令ライブラリの構造分析 (2026-12-17)

対象: google/highway, xsimd, std::simd (C++26, P1928), eve (jfalcou/eve), Agner Fog VCL, (参考: TSLGen)。
目的: simd_sn に求められる構造を引き出す。

## 各ライブラリの構造上の特徴

| ライブラリ | ベクトル型の表現 | 幅/ cardinal | dispatch | マスク | 主な設計上の流儀 |
|---|---|---|---|---|---|
| highway | ターゲット別の不透明Vec型 | 関数引数で長さ抽象 (length-agnostic) | HWY_DYNAMIC_DISPATCH + HWY_NAMESPACE/HWY_ATTR でターゲット別コンパイル | 専用マスク型 |単一コードから複数ISAへ多版本化 |
| xsimd | batch<T,A> : simd_register<T,A> (テンプレート) | A=default_arch など型で指定 | テンプレート引数でアーキテクチャ指定 | batch_bool | 演算子オーバーロードで数式が書ける |
| std::simd (P1928) | basic_fixed_size<T,N> / simd<T> | N は型レベル (fixed_size / dynamic_extent) | 実装依存 (通常コンパイル時) | simd_mask | 標準化API。ただし「テンプレート越しでコンパイラにベクトル命令が見えにくい」「コンパイルが遅い」等の批判あり |
| eve | eve::wide<T, Cardinal> | Cardinal を型レベルで | 実行時に最適幅へ (wide は実 widths を隠蔽) | eve::logical | 関数オブジェクト (eve::sqrt 等) で統一的API |
| VCL (Agner Fog) | Vec4f 等の具象クラス + 演算子オーバーロード | 具象クラス (Vec4f/Vec8f/Vec16d...) | マクロでISA切替 | Vec4fb 等のマスククラス | 薄いラッパ + 手動制御重視 |

## simd_sn に求められる構造 (結論)

1. **ベクトル型はネイティブレジスタの薄い第一級ラッパ**: Scala 3 なら `opaque type Vec8 = CStruct8[CFloat,...]` 等。C++各ライブラリと同じく「型=レジスタ」対応を明示する
2. **レーン数は型レベルで**: Vec4/Vec8/Vec16 を別々のopaque typeにするか、type-level lanes (Vec[L, T]) にするかは設計未決だが、std::simd/eve 流の「幅は型で持つ」が筋
3. **マスクはベクトルと別型**: select/where 用の Mask 型を用意 (VCLのVec4fb, std::simd_mask相当)
4. **演算はextension/演算子で数式風に**: +,-,*,/, 比較→Mask。Scalaなので extension methods + inline でDSL化 (2a)
5. **load/store はアライメント別に分ける**: aligned/unaligned を区別し、アライメントはC側で確保 (C11 aligned_alloc)。gather/scatter は後回し
6. **reduction (hsum/dot) は演算子ではなく関数として分離**: Intel TGの落とし穴どおり安易に畳まない
7. **命令セット選択はdispatch層で**: v0.1はAVX2固定 + 将来runtime dispatch (highway型) 。C側はtarget_clones相当も検討
8. **テール処理 (残りレーン) の方針**: highway流のlength-agnosticか、末尾スカラー処理か。v0.1は「バッチ化APIで吸収」寄り
9. **差別化ポイント**: C++のテンプレート系 (std::simd等) は「コンパイラにベクトル命令が見えにくい」批判がある。simd_snは inline展開で @extern 呼び出しが見える構造なので、そこを長所にできる
10. **数学関数 (sqrt/exp/sin等) は別レイヤ**: まずコア演算のみ、SLEEF相当は後続フェーズ

## 参考リンク

- highway: https://github.com/google/highway (g3doc/quick_reference.md, std_simd_comparison.md)
- xsimd: https://github.com/xtensor-stack/xsimd, https://xsimd.readthedocs.io/
- std::simd: P1928R15 https://isocpp.org/files/papers/P1928R15.pdf, VCL比較 P3691R0 https://www.open-std.org/jtc1/sc22/wg21/docs/papers/2025/p3691r0.pdf
- eve: https://github.com/jfalcou/eve, https://jfalcou.github.io/eve/
- VCL: https://www.agner.org/optimize/vcl_manual.pdf
- 批判的観点 (std::simdのコンパイル時間/性能): https://news.ycombinator.com/item?id=48144584
