# Changelog

このファイルは [Keep a Changelog](https://keepachangelog.com/ja/1.1.0/) 形式で書く。バージョンは [SemVer](https://semver.org/lang/ja/)。0.x の間の破壊的変更はマイナーバージョンで行い、ここに明記する。

## [0.1.0] - 2026-12-18

v0.1.0 = 2a (DSL + C wrapper + sn-bindgen) が動く最初の版。

### 要件

- **CPU: AVX2 + FMA 必須。** 非対応の CPU では不正命令で落ちる (SIGILL)。起動時のチェックはない (v0.2 以降)。
- `Vec16f` / `Batch.dot16` を使う場合のみ AVX-512 が必要。
- x86 のみ (ARM NEON は対象外)。OS は Linux / macOS (Windows は当面対象外)。
- ビルド: JDK 17+、sbt 1.10+、Scala 3.3.6、clang。
- ライセンス: **LGPL-3.0-only**。
- 配布: Maven Central (2026-12-23 に v0.1.0 を公開、T11) と GitHub Release (ソース配布)。

### Added

- `Vec4f` / `Vec8f` / `Vec16f` DSL。opaque type + extension + inline で書き、`@extern` の C wrapper 呼び出し (ポインタ ABI) に展開される。
  - `Vec4f` は 128bit、`Vec8f` は 256bit (AVX2 + FMA)、`Vec16f` は 512bit (AVX-512 必須、オプトイン、性能主張なし)。
- 読み書き: `load` / `store` (既定は非整列を許容)、`loadAligned` / `storeAligned` (32B 整列。`Vec16f` は 64B)、`fill`、`apply(f0, …)`、`lane(i)`、`ptr`。
- 整列確保: `alloc(using Zone)` と `free` (C 側の `aligned_alloc`)。`Zone` は解放を管理しないので、使い終えた Vec は `free` を呼ぶ。
- 演算: `add` / `sub` / `mul` (`+` `-` `*`)、`fma` (`a*b+c`、**単丸め**)、`dot` (固定の縮約木による総和、`Float` を返す)。要素ごとの演算はスカラ参照とビット一致する。C 側は `-ffp-contract=off` でビルドする。
- バッチ API: `Batch.dot` / `Batch.dot16` (AVX-512) / `Batch.add` / `Batch.fma`。入力は `Ptr[Float]`。
  - `dot` / `add` / `fma` は C で書かれたバッチカーネルで、**配列全体を 1 回の呼び出しで処理する**。端数 (n mod 8) も同じ呼び出しの中で処理し、`fma` の端数も単丸め。
  - `dot16` は 16 レーンごとに C を呼ぶ。バッチの `sub` / `mul` は未提供。
- sn-bindgen による生成バインディング (`src/main/scala/simd/gen/`) と、その検査テスト。単体テスト 45 件 (`sbt test`)。C 側のテストは ASan / UBSan 下でも実行した。
- ベンチマーク (`bench/`、利用側アプリ `examples/consumer-bench/`)。devhost での実測記録は `docs/measurements/`。
- Maven Central (Sonatype Central Portal) への公開。`io.github.sh-sunfaded %%% simd_sn_native0.5_3 % 0.1.0`。デプロイメント ID 61acca89-2a89-414d-9eed-1c4038749f86 (PUBLISHED)。

### Changed

- 初回リリースのため、該当なし。

### Fixed

- 初回リリースのため、該当なし。

### Removed

- 初回リリースのため、該当なし。

### Known limitations

- **バッチ入口の整列検査は未実装** (ADR-017)。32B (`dot16` は 64B) 整列でない入力を `Batch` に渡すと、`-DNDEBUG` でも整列ロードで SIGSEGV になる。
- **dot の縮約順は幅ごとに固定**で、`Vec8f` と `Vec16f` で結果が異なりうる (ADR-013)。`Batch.dot` は 8 要素ごとの木 + チャンクの逐次加算 + 端数のスカラー加算で、n 全体の固定木とは別。同じ n でも `Vec8f` を並べた結果と一致するとは限らない。
- **per-Vec DSL (`Vec8f` の `+` など) は性能目的に使わない。** 演算ごとに確保と FFI 呼び出しがあり、devhost の実測では C のスカラ参照に対し大きく負ける (FFI コスト。T10 の計測で内訳を記録)。性能が必要なら `Batch` を使う。
- `@extern` の呼び出しは LTO thin でもインライン化されない (devhost の実測、原因は T10 の記録)。
- 任意長の整列バッファを確保する公開 API はない。`simd.gen.common.functions.simdsn_alloc_aligned` を直接使う。
- `Vec16f` / `Batch.dot16` は性能主張をしない。AVX-512 命令は `avx512.c` の `simdsn_vec16f_*` の中だけにある (静的確認。AVX2 のみの CPU での実行は未確認)。
- CI で clang の版を固定していない。sbt・Scala Native・sn-bindgen のプラグインは `project/` で固定している。
- 計測は devhost (AMD Ryzen AI 7 350) の 1 台のみ。他機種へ一般化しない。

[0.1.0]: https://github.com/sh-sunfaded/simd_sn/releases/tag/v0.1.0
