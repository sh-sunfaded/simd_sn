# simd_sn 性能検証・最適化レポート (利用側ベンチ + T10)

対象: https://github.com/sh-sunfaded/simd_sn (main = `b4431bb`)。機: devhost (AMD Ryzen AI 7 350, AVX2+FMA)。
詳細記録: `docs/measurements/2026-12-18-devhost-consumer-bench.md`、`docs/measurements/2026-12-18-devhost-t10-opt.md`。

## 1. 実施内容

| 項目 | PR | 内容 |
|---|---|---|
| 利用側ベンチ | #1 | `examples/consumer-bench/`: simd_sn を source dependency で使う別アプリ。Batch / Vec8f DSL / Scala の素のループを同一バイナリで計測 (ADR-021) |
| T10 性能最適化 | #2 | `Batch.dot/add/fma` を配列全体 1 回の C 呼び出しに変更。DSL は計測して内訳を特定 |

## 2. 主な結果 (5 プロセスの中央値の中央値)

### 利用側ベンチ (T10 前)
- Scala のループは自動ベクトル化されない (objdump でスカラ命令のみ)。
- `Batch.fma` は Scala の `a*b+c` ループの 2.3〜3.6 倍、`Batch.dot` は約 2 倍 (n ≥ 64)。
- per-Vec DSL は全 n でスカラより遅い (0.08〜0.24 倍)。

### T10 後
| 項目 | 結果 |
|---|---|
| n ≥ 64 の Batch | T10 前の 1.5〜3.7 倍 (n=1024: add 3.70x / fma 3.35x / dot 2.66x) |
| add / fma | C の自動ベクトル化ループと同速 (0.99〜1.08 倍) |
| dot | C の逐次和の 2.5〜5.8 倍 |
| Scala ループ比 | fma 約 3〜11 倍、dot 2.5〜5.5 倍 (n ≥ 64) |
| n=8 | 改善なし (1 回の `@extern` 呼び出し約 1.5 ns が下限)。n=64 は 2.3〜2.9 倍 |

ノイズ: 同一コードの 2 回計測の差は中央値 2.7%、最大 17.7%。1.5 倍未満の差は根拠にしていない。

### DSL の内訳
- `@extern` は LTO thin でインライン化されていない。C 側の関数には `target-features` が付き、Scala Native の IR には付かないため (小さな C の再現で確認。Scala Native 内では未確認)。
- fma 1 チャンク (8 レーン) 約 42 ns のうち約 9 割が alloc / free。
- alloc 再利用の試作は約 1.9 倍にとどまり不採用 (ローカルブランチ `exp/t10-vec32-cache`、未 push)。

## 3. ビット結果の変化
- dot: T7 実装とビット一致。ADR-013 は変更なし。
- `Batch.fma` の端数 (n mod 8): 二重丸め → `fmaf` の単丸め。SPEC §4 の既知の差を解消。回帰テストあり。

## 4. 検証
- `sbt test`: 45 件合格 (マージ後の main で再実行)。
- C 側テスト: ASan + UBSan 下で合格。端数の読み過ぎを検出できることを対照実験で確認。
- ベンチ内の検証: fma はビット一致、dot は ADR-020 の `(n/16+5)·u·Σ|ab|` 以内。前後とも全プロセスで合格。
- GitHub Actions の CI は、課金設定の問題でジョブが開始せず未確認。

## 5. 未解決・要判断
1. **dot の縮約順**: ベクトル累算にすると n ≤ 32768 で約 3.4 倍の余地。ただし木とビットが変わり、ADR-013 の更新が必要。今回は変更せず選択肢として記録 (`bench/dot_variants.c`)。
2. **n=8 のレイテンシ**: 未達。呼び出しを消す (インライン化) には Scala Native 側の対応か 2b が必要。
3. **未計測**: add (利用側ベンチ)、端数 (n mod 8 ≠ 0) の速度、Scala ループを書き換えてベクトル化する試み。
4. **CI**: GitHub の Billing & plans の確認が必要。
5. 計測は 1 台のみ。周波数固定なし、計測中に別プロセスあり (load average 0.9〜3.8)。

## 6. 変更していないもの
`build.sbt` (compileOptions / LTO thin / releaseFull)、Vec16 (性能主張なし)、2b。`simd.gen` は bindgen 再生成のみ (+18 行)。
