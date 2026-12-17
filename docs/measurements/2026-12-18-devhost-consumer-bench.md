# simd_sn 利用側ベンチ (consumer bench): devhost 実測 (2026-12-18 記録、計測は 2026-12-17)

> **注 (T10)**: この記録は T10 前の `Batch` (8 レーンごとに C を呼ぶ実装) の数値。T10 後の `Batch` との前後比較は [2026-12-18-devhost-t10-opt.md](2026-12-18-devhost-t10-opt.md)。「`Batch.fma` の端数の不一致は 0 件」は、T10 で端数が単丸めになったため保証になった。

simd_sn を **source dependency として取り込む別アプリ**で、実利用に近い形の性能を測った。
アプリ: [examples/consumer-bench/](../../examples/consumer-bench/) (`examples/consumer-bench/run.sh`)。
生データと集計: [examples/consumer-bench/results/2026-12-17-devhost/](../../examples/consumer-bench/results/2026-12-17-devhost/)。
ファイル名の日付はタスク指定 (2026-12-18)。計測自体は 2026-12-17 22:34 (JST) に実施した。

T7 ([2026-12-17-devhost-t7-bench.md](2026-12-17-devhost-t7-bench.md)) との違い: T7 の「スカラー参照」(L1) は **C で書いたループ**で、clang が自動ベクトル化した。
今回の「スカラ」は **Scala で書いた素のループ** (Scala Native が生成した LLVM IR を clang が最適化) で、利用側が実際に書くコードに近い。

## 結論

| ワークロード | 実測 (Batch = `simd.Batch.*`、倍率はスカラ比で大きいほど速い) | 指針 |
|---|---|---|
| dot (縮約) | `Batch.dot` はスカラの 1.8〜2.1 倍 (n=64〜1M)。n=8 は 1.11 倍 | n ≥ 64 なら `Batch.dot` を使う |
| fma (要素ごと) | `Batch.fma` は Scala の `a*b+c` ループの 3.1〜3.6 倍 (n=8〜65536)、n=1M は 2.3 倍。`Math.fma` ループ (bit一致の参照) の 5.0〜9.3 倍 | Scala で書いたループなら Batch を使う価値がある |
| Scala の素のループ | `a*b+c` も dot も**ベクトル化されない** (objdump でスカラ命令 `mulss`/`addss` のみ) | 「自動ベクトル化に任せる」は C で書いたループの話。Scala のループには当てはまらない |
| DSL (`Vec8f` を演算ごとに alloc/free) | スカラの 0.08〜0.24 倍 (dot)、0.22〜0.24 倍 (fma)。全 n で負け | 性能目的には使わない (T7 と同じ結論) |
| `Batch.dot16` (AVX-512) | 数値は載せるが**性能主張なし** (ADR-002) | — |

注意: T7 の C ループ (L1) は同じ演算で fma 0.047 ns/要素、dot 0.58 ns/要素 (n=1024)。今回の Scala ループ (`a*b+c` 0.51、dot 0.58) と比べると、
fma は C の自動ベクトル化版の方が約 10 倍速い。C で書ける場面では C の自動ベクトル化が Batch より速いことは T7 から変わらない。今回示したのは「Scala だけで書く利用側」の比較である。

simd_sn 本体 (`src/main`) の不具合は見つからなかった。

## 測定条件

- 機: devhost。AMD Ryzen AI 7 350 w/ Radeon 860M (Zen 5, 8C/16T)、Linux 7.3.4。
- 周波数: governor は `powersave` (root なしでは固定できない)。CPU 2 に `taskset` でピン留め。
- **計測中に別のプロセスが動いていた** (開始時の load average 約 1.9)。ピン留めしているが、ばらつきの要因になりうる。run 間ばらつきは下に示す。
- ツールチェーン (記録: [env.txt](../../examples/consumer-bench/results/2026-12-17-devhost/env.txt)): clang 21.1.8、Scala 3.3.6、Scala Native プラグイン 0.5.11 (ランタイム解決先 `native0.5_3-0.5.11-1`)、sbt 1.10.7 (project 指定。起動に使った launcher は 1.12.4)、JVM 21.0.10。
- ビルド: アプリ側 `build.sbt` の `nativeConfig`。simd_sn 側の値と同じ: `compileOptions = [-mavx2, -mfma, -ffp-contract=off, -DNDEBUG]`、`LTO = thin`、`mode = release-full`、GC = immix。
  simd_sn は `RootProject(file("../.."))` で取り込む。simd_sn 側の C ファイル (`avx2.c` など) もこのアプリの `nativeConfig` でコンパイルされ、
  **simd_sn を使う側もスカラ側も同じバイナリ・同じ設定** (ADR-021)。`sbt show app/nativeConfig` の出力は env.txt にある。
- simd_sn の git HEAD: `d2c1d2b` (アプリ追加前の main)。
- 計測手順: (演算, n, 実装) ごとに 50 ms ウォームアップ → 1 サンプルが 2 ms 以上になる反復数を校正 → 31 サンプルの中央値。プロセスを 5 回走らせ、各プロセスの中央値の**中央値**を報告。
  反復ごとに `Sink(0)` へ結果を書き、LLVM が入力の読み出しを反復の外へ出せないようにしている。
- 入力: 64B 整列の配列 (`simdsn_alloc_aligned`。README の例と同じく公開の整列確保 API がないため gen の関数を直接使う)。n ∈ {8, 64, 1024, 65536, 1048576}。
  fma のワーキングセットは 4 配列 (a, b, c, dst)、n=1M で 16 MiB。dot は 2 配列 8 MiB。n=1M ではキャッシュ階層の影響を受ける (この機の L2/L3 容量は確認していない)。

## 実装の定義

| 名前 | 内容 |
|---|---|
| scalar | Scala の `while` ループ (`Ptr[Float]`)。dot は `s += a(i) * b(i)`。fma は `Math.fma(a(i), b(i), c(i))` (単丸め。bit 一致の比較対象) |
| scalar_muladd | fma ワークロードのみ。`dst(i) = a(i) * b(i) + c(i)` (2 回丸め、ADR-015 により fma と bit 一致しない。`-ffp-contract=off` なので縮約もされない) |
| scalar_arr / scalar_arr_muladd | 同じループを `Array[Float]` (非整列、GC 管理のコピー) で書いたもの。慣用的な Scala の形 |
| batch8 | `simd.Batch.dot` / `simd.Batch.fma` |
| dsl8 | `Vec8f.loadAligned` → 演算 → `storeAligned` → `free` を 8 レーンごとに実行 (公開 API どおり) |
| batch16 | `simd.Batch.dot16` (dot のみ、AVX-512)。性能主張なし |

## 計測前の検証 (全 5 プロセスで合格)

アプリは計測前に検証し、失敗すると exit 1 で止まる。入力は正のみと、正負混在で打ち消しを含むもの (線形合同法で生成) の 2 種類。

- fma: `batch8` と `dsl8` は `Math.fma` の参照と **bit 一致** (n = 8, 64, 1024, 65536, 1M × 2 入力種。不一致 0)。`Array` 版の `Math.fma` も Ptr 版と bit 一致。
- dot: `|結果 − 厳密値| ≤ (n/16 + 5) · u · Σ|aᵢbᵢ|` (ADR-020、u = 2⁻²⁴)。厳密値は double 累積 (aᵢbᵢ は double で厳密)。`batch8` / `dsl8` / `batch16` が合格。
  n に 21 と 1003 を足して端数も検査した (`batch16` は n が 16 の倍数のときのみ)。err/tol の最大は 0.1117 (batch8、n=21、正入力)。
  スカラ参照自体も古典的な上限 `n · u · Σ|aᵢbᵢ|` で検査して合格 (最大 0.0980)。
- `a*b+c` (2 回丸め): 厳密値に対し `2u(|ab| + |c|)` 以内 (最大 err/tol 0.970)。fma の結果と異なる要素は 22〜38% (n=8 は 25〜38%)。bit 一致を要求しない実装である。
- 参考: `Batch.fma` の端数 (SPEC §4 の既知の差、n mod 8) を n = 32775 の混在入力で調べたところ、不一致は 0 件だった。「まれに 1 ulp 違う」という既知の差と矛盾はしない (この入力では出なかったという意味)。

## 結果 (ns / 要素, 中央値, 5 プロセス)

全表 (run 間ばらつき含む): [summary.md](../../examples/consumer-bench/results/2026-12-17-devhost/summary.md)。

### dot (Σ aᵢ bᵢ, 戻り値 float)

| n | scalar | scalar_arr | batch8 | dsl8 | batch16 (主張なし) |
|---:|---:|---:|---:|---:|---:|
| 8 | 0.3072 | 0.3565 | 0.2767 | 3.7900 | n/a |
| 64 | 0.3202 | 0.4000 | 0.1736 | 2.9115 | 0.0845 |
| 1024 | 0.5750 | 0.5927 | 0.2774 | 2.5665 | 0.1279 |
| 65536 | 0.6103 | 0.6155 | 0.3069 | 2.5717 | 0.1553 |
| 1048576 | 0.6136 | 0.6183 | 0.3174 | 2.7712 | 0.1704 |

スカラ (`scalar`) 比 (大きいほど速い):

| n | scalar_arr | batch8 | dsl8 | batch16 (主張なし) |
|---:|---:|---:|---:|---:|
| 8 | 0.86x | 1.11x | 0.08x | n/a |
| 64 | 0.80x | 1.84x | 0.11x | 3.79x |
| 1024 | 0.97x | 2.07x | 0.22x | 4.49x |
| 65536 | 0.99x | 1.99x | 0.24x | 3.93x |
| 1048576 | 0.99x | 1.93x | 0.22x | 3.60x |

### fma (dst = a · b + c)

| n | scalar (Math.fma) | scalar_muladd | scalar_arr (Math.fma) | scalar_arr_muladd | batch8 | dsl8 |
|---:|---:|---:|---:|---:|---:|---:|
| 8 | 1.3440 | 0.5827 | 1.4952 | 0.6634 | 0.1879 | 6.1479 |
| 64 | 1.3009 | 0.5112 | 1.4087 | 0.5722 | 0.1403 | 5.3330 |
| 1024 | 1.1838 | 0.5093 | 1.2796 | 0.5654 | 0.1457 | 5.1026 |
| 65536 | 1.1824 | 0.5319 | 1.2891 | 0.5687 | 0.1477 | 5.1216 |
| 1048576 | 1.1930 | 0.5480 | 1.2991 | 0.5781 | 0.2393 | 5.4216 |

倍率 (大きいほど速い):

| n | batch8 / scalar | batch8 / scalar_muladd | batch8 / scalar_arr_muladd | dsl8 / scalar | dsl8 / scalar_muladd |
|---:|---:|---:|---:|---:|---:|
| 8 | 7.15x | 3.10x | 3.53x | 0.22x | 0.09x |
| 64 | 9.27x | 3.64x | 4.08x | 0.24x | 0.10x |
| 1024 | 8.12x | 3.49x | 3.88x | 0.23x | 0.10x |
| 65536 | 8.00x | 3.60x | 3.85x | 0.23x | 0.10x |
| 1048576 | 4.99x | 2.29x | 2.42x | 0.22x | 0.10x |

run 間ばらつき ((max − min) / 中央値) は多くが 1〜6%。大きかったもの: dot n=8 の dsl8 87%・scalar_arr 17%、fma の scalar_arr (n=65536 / 1M) 15〜17%、dsl8 は全般に 4〜10%。
これらの行は倍率を桁でしか読まないこと。10% 未満の差は根拠にしない。

## 観察

- **Scala のループはベクトル化されていない** (逆アセンブル `objdump -d` で確認)。`a*b+c` の Ptr 版・Array 版、dot の Ptr 版・Array 版の 4 関数とも、乗算・加算は `mulss` / `addss` (スカラ命令) だけで、ymm レジスタの使用は 0 件。
  Ptr 版のループは **反復ごとに `Ptr` オブジェクトの内部フィールドを読み直す** (`mov 0x8(%rsi),%r9` など、4 本のポインタ分の読み出しが 1 反復ごとにある。fma の `a*b+c` ループで確認)。
  Array 版はループ内に境界検査の失敗用と見られる `call` がある。これらがベクトル化を妨げていると推定する (原因の切り分けは未実施)。
  ループの書き方を変えればベクトル化できるかは調べていない。
- `Math.fma` (Float) は Scala Native では libm の `fmaf@plt` の呼び出しになっている (objdump で確認)。`-mfma` を付けても inline の `vfmadd` にはならず、1 要素 約 1.2〜1.3 ns かかる。
  bit 一致の参照が要る場面でも、この `scalar` を速度の基準にするのは過大評価になる。速度の比較は `scalar_muladd` を主にした (bit 一致はしない)。
- dot のスカラ (約 0.58〜0.61 ns/要素) は T7 の C 版 L1 (0.58〜0.61) とほぼ同じ。逐次和は C でも自動ベクトル化されないため、dot では C と Scala の差が出ない。Batch.dot が約 2 倍速いのは T7 と同じ傾向。
- Batch の 1 チャンク (n=8) は dot で 1.11 倍と、T7 の 1.47 倍より小さい。今回の `scalar` が C 関数ではなく Scala の関数 (Ptr の読み直しを含む) である点が違う。n=8 は run 間ばらつきも大きく、差の大きさは参考程度にする。
- fma の n=1M で Batch の倍率が下がる (3.5 → 2.3 倍) のは、ワーキングセット 16 MiB でメモリ帯域の影響を受けているためと見られる (未検証。キャッシュ容量を確認していない)。
- DSL (`dsl8`) は全 n・全演算でスカラより遅い (0.08〜0.24 倍)。T7 と同じく Vec ごとの確保・解放が主因と推定する (切り分けは未実施)。

## 未実施・限界

- add は測っていない (fma と dot のみ)。add の倍率は fma に近いと推測するが、数値の根拠はない。
- 1 台 (devhost) のみ。周波数固定なし。計測中に別プロセスあり。他機種へ一般化しない。
- Scala のループを書き換えてベクトル化させる試み (ポインタを局所化する等) は行っていない。「Scala のループはベクトル化されない」は今回の書き方に限った結果。
- Vec16 / `Batch.dot16` は数値のみ。性能主張はしない (ADR-002)。
- 再現: `SBT=<sbt launcher> RUNS=5 CPU=2 examples/consumer-bench/run.sh <tag>` (JDK 17 以上)。
