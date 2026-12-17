# simd_sn devhost 事前実測 (T2 着手前)

Date: 2026-12-17
Environment: AMD Ryzen AI 7 350 w/ Radeon 860M, NixOS, clang 21.1.8

## 測定項目

### 1. Scala Native FFI 呼び出しコストの代理測定

実際の Scala Native 上では測定できなかったため、同じ構造の C 呼び出しで代理測定した。
- 「percall_fma」: 8 要素ごとに別関数 (`avx2_vec8f_fma`) を呼ぶ構成。これは `@extern` で演算ごとに C wrapper を呼ぶ 2a 構成の代理。
- 「avx2_fma batch」: 配列全体を 1 回の C 関数で処理するカーネル。

| 構成 | ns/要素 | vs batch |
|---|---|---|
| scalar_dot (clang -O3、自動ベクトル化探針) | 1.23 | 7.1x |
| percall_fma (extern-style、8 要素ごと呼び出し) | 1.23 | 7.1x |
| avx2_fma batch | 0.174 | 1.0x |

結論: 8 要素ごとの細粒度呼び出しでは関数呼び出しコストが支配的であり、バッチカーネルが性能の主役 (ADR-007 と整合)。LTO thin を有効化すれば境界越しインライン化で差が縮む可能性があるが、devhost での Scala Native 実測は T7 で行う。

### 2. 自動ベクトル化の挙動

`scalar_dot` は `-O3 -mavx2 -mfma` 下でも clang 21.1.8 は自動ベクトル化しない (ns/要素が 1.23 とスカラー並み)。
内積のような FP 縮約は fast-math なしでは自動ベクトル化されにくく、明示カーネルの優位が大きい。

### 3. この CPU の AVX-512 データパス実効幅

AVX-512 命令は使用可能だが、512-bit カーネルは AVX2 カーネルに対して大した優位を示さない:
- avx512_fma batch: 0.185 ns/elem (AVX2 0.174 に対して 0.94x、ほぼ同等)
- avx512_dot batch: 0.116 ns/elem (AVX2 0.141 に対して 1.21x、僅か)

推定: この CPU (モバイル Zen 5 系 Krackan) は AVX-512 を 256-bit データパスで実行しているため、Vec16 の性能主張はできない (ADR-002 整合)。Vec16 はオプトイン・性能主張なしでよい。

## sn-bindgen Limitations の要点

- struct 値渡しは非対応。ポインタ渡しの wrapper が必要 (ADR-012 と整合)。
- `const`/`volatile`/`restrict` はサポートされていない。
- `#define` はリテラル・extern 変数エイリアスのみ対応。
- 単純関数は直接 `@extern` に変換される。

## 参照

- SPEC.md §10 T2
- docs/design-decisions.md ADR-012〜021
- docs/testing-strategy.md
