successfully downloaded text file (SHA: cf6bbc77238d1ba98128a4f6d60927c3a08ee705)# C++ SIMD命令ライブラリの構造分析 (2026-12-17)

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

## 詳細分析 (2026-12-17 追記)

### highway の多版本化の仕組み (dispatch層の手本)
- 1つの実装ファイルを HWY_BEFORE_NAMESPACE/HWY_AFTER_NAMESPACE と HWY_ATTR 付き関数で囲み、ターゲット (SSE4/AVX2/AVX3/AVX3_ZEN4...) ごとに再インクルードして別名前空間に焼き直す
- 実行時にサポートするターゲットのビットマスクを調べ、優先度順 (AVX3_ZEN4 > AVX3_DL > AVX3 > AVX2 > SSE4 > baseline) にディスパッチテーブルへ関数ポインタを格納
- HWY_SCALAR (スカラーfallback) も必ず用意する設計。simd_sn でも「最悪スカラー」の逃げ道は構造に入れる
- 根拠: https://github.com/google/highway (README, g3doc/quick_reference.md)

### xsimd の構造
- batch<T, A> が simd_register<T, A> を継承し、A (avx2 等) ごとに __m256 等のネイティブ型へ1:1対応。演算子オーバーロードで数式が書ける
- アーキテクチャ指定は型引数で、既定は default_arch (コンパイル時ターゲット)。Velox 等の実プロダクトで採用例あり
- 根拠: https://github.com/xtensor-stack/xsimd, https://xsimd.readthedocs.io/en/latest/api/xsimd_batch.html

### std::simd (P1928, C++26) の構造と批判
- basic_fixed_size<T,N> / basic_mask、ABIタグ (native ABI) でサイズと二進表現を規定。load/store に element_aligned / vector_aligned 等のアライメントタグを付けて安全にする設計
- reduce は二項演算子にしない設計判断あり (P1928R11 poll) → simd_sn でも reduction は関数として分離するのが標準路線と一致
- 批判: テンプレート越しでコンパイラにベクトル命令が見えにくく、コンパイル時間増・性能がスカラーより遅いケースあり (HN議論)。simd_sn の inline+@extern 方式はこの点で優位になれる
- 根拠: P1928R15 https://isocpp.org/files/papers/P1928R15.pdf, https://en.cppreference.com/cpp/numeric/simd, https://news.ycombinator.com/item?id=48144584

### eve の構造
- eve::wide<T, Cardinal> がアーキテクチャ非依存のレジスタ表現。Cardinal は型レベルで、実行時の最適幅を wide が吸収
- 関数オブジェクト (eve::sqrt 等) による統一API、logical<T> がマスク。compress/copy_if 等のマスク圧縮系も整備
- 根拠: https://github.com/jfalcou/eve, https://jfalcou.github.io/eve/structeve_1_1wide.html

### VCL (Agner Fog) の構造
- Vec4f 等の具象クラス + 演算子オーバーロード + 具象マスククラス (Vec4fb)。select(a>=0, sqrt(a), 0) のように三項演算風API
- FMA時の中間精度 (mul_sub_x 等) まで面倒を見る徹底ぶり。P3691R0 で std::simd との比較対象にもなっている
- 根拠: https://www.agner.org/optimize/vcl_manual.pdf, P3691R0 https://www.open-std.org/jtc1/sc22/wg21/docs/papers/2025/p3691r0.pdf

### SLEEF (数学関数レイヤの手本)
- C標準libmのベクトル化版。アーキテクチャ別 (SSE2/AVX2/AVX512...) に生成された関数群を1ファイルに集約し、実行時dispatch。スカラーfallbackも同梱
- simd_sn の将来の math レイヤ (sqrt/exp/sin 等) はこの構造をC wrapper側で真似る
- 根拠: https://sleef.org/, https://github.com/shibatch/sleef

### simd_sn への詳細構造要件 (10点の補足)
- (1) opaque type は CStruct8[CFloat,...] 等への1:1対応。アライメントはC側 (aligned_alloc) で吸収し、Scala側はポインタだけ持つ
- (2) レーン数: v0.1は Vec4/Vec8/Vec16 の3具象opaque type (VCL流) で始め、将来 Vec[L, T] へ一般化 (std::simd/eve流)
- (3) Mask は Vec と別の opaque type。select/where は Mask を受ける関数として設計
- (4) 演算は extension + inline。ただし「全部inlineで巨大化」を避けるため、ホットな組合せ (fma等) だけ特別扱いも検討
- (5) load/store: loadAligned/loadUnaligned を分ける。gather/scatterはv0.1スコープ外
- (6) dot/hsum/reduce は関数。reduce に二項演算子は使わない (std::simdと同じ判断)
- (7) dispatch層: v0.1はAVX2固定。将来は highway型 (ターゲット別再コンパイル + 優先度テーブル) か、C側 target_clones で吸収。HWY_SCALAR相当のスカラーfallbackは構造に残す
- (8) テール: v0.1は「呼び出し側でバッチ化して残りはスカラー」をREADMEで明示
- (9) 差別化: inline展開で @extern 呼び出しが見えること。C++勢の「見えにくい」批判を回避
- (10) math関数レイヤは SLEEF型 (アーキ別生成 + runtime dispatch + スカラーfallback) をC wrapper側で採用予定
