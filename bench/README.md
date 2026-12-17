# bench/ — T7 ベンチマーク

3 水準 (スカラー参照 / per-Vec DSL / バッチ API) を devhost で比較する。比較条件は ADR-021 (同じ compileOptions・同じ LTO・同じツールチェーン)。結果と解釈は [docs/measurements/2026-12-17-devhost-t7-bench.md](../docs/measurements/2026-12-17-devhost-t7-bench.md)。

## 実行

```sh
SBT=<sbt launcher> RUNS=5 CPU=2 bench/run.sh <tag>      # bench/results/<tag>/ に出力
bench/avx2-check.sh                                      # AVX2-only の静的確認 (bench/results/avx2-check-<date>/)
```

- `SBT` の既定は `sbt`。JDK 17 以上が必要 (本環境では JDK 21)。
- `CPU` はピン留めする CPU 番号 (`taskset`)。`RUNS` は独立プロセスの回数 (既定 3)。
- 1 回の実行は約 1〜2 分 (ビルド込み、LTO thin)。

## 構成

| ファイル | 役割 |
|---|---|
| `src/main/scala/simd/bench/Main.scala` | ベンチ本体。水準の定義、計測、計測前の検証、CSV 出力 |
| `src/main/resources/scala-native/simd_bench_ref.c` | 水準 1 (スカラー参照)。自動ベクトル化版と、ベクトル化を禁止した版 (文脈用) |
| `run.sh` | ビルド (`sbt bench/nativeLink`)、環境の記録 (`env.txt`)、複数プロセスの実行、集計 |
| `report.py` | `run*.csv` を集計して `summary.md` / `summary.csv` を作る (中央値とばらつき) |
| `dot_variants.c` | T10: dot の縮約方式の比較 (ビルドには含まれない単体 C。先頭のコメントにビルドコマンド) |
| `avx2-check.py` / `avx2-check.sh` | AVX-512 命令が `simdsn_vec16f_*` 以外に無いことを objdump で確認 |

sbt の `bench` プロジェクトは `build.sbt` で定義する。`nativeConfig` は root の値をそのまま共有しており、ここで上書きしない (ADR-021)。

## 水準

- **L1 scalar (auto-vec)**: 素朴な C ループ。clang が add / fma をベクトル化する。dot は逐次和のため自動ベクトル化されない。
- **L2 DSL (Vec8f / Vec16f)**: 演算ごとに `loadAligned` → 演算 → `free` (公開 API どおり、Vec ごとに確保と解放をする)。
- **L3 Batch (Vec8 / Vec16)**: `simd.Batch.add` / `fma` / `dot` / `dot16`。T10 以降、Vec8 の add / fma / dot は配列全体を C の 1 回の呼び出しで処理する。`dot16` (Vec16) は 16 レーンごとに C 関数を呼ぶ (T10 の対象外)。T7 時点の数値 (8 レーンごとに呼ぶ実装) は `docs/measurements/2026-12-17-devhost-t7-bench.md`。

T10: `dslbreak_fma` (演算 `fma` を DSL で 1 チャンクずつ処理するときの内訳: alloc のみ / FFI 呼び出し 5 回 (alloc なし) / FFI 呼び出し 1 回) を出力する。`report.py` は 8 レーンあたりの ns で別表にする。

計測前に各水準の出力を L1 の参照値と照合する (add / fma はビット一致、dot は n · u · Σ|aᵢbᵢ| の範囲)。照合に失敗すると実行は止まる。

## 注意

- 計測値は周波数スケーリング (governor) の影響を受ける。`env.txt` に governor を記録している。比較は桁や倍率で読み、10% 未満の差は根拠にしない。
- ビルドログ (`build.log`) は `bench/results/<tag>/` に残す。
