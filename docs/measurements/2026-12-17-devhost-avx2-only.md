# simd_sn AVX2-only 確認 (devhost, 2026-12-17)

SPEC §10 T6 の残件「バイナリが AVX2 のみで動くことの確認は T7 実測で」の記録。
生の出力: [bench/results/avx2-check-2026-12-17/report.txt](../../bench/results/avx2-check-2026-12-17/report.txt)。再実行: `bench/avx2-check.sh`。

## 判定基準

- AVX-512 命令 = EVEX 符号化 (先頭バイト 0x62)、または `%zmm`、マスクレジスタ `%k0`〜`%k7`、`xmm16`〜`xmm31` / `ymm16`〜`ymm31` を含む命令。
- 許されるのは `avx512.c` の関数 (`simdsn_vec16f_*`。`__attribute__((target("avx512f,avx512vl")))` 付き) のみ。それ以外に 1 命令でもあれば FAIL。
- 併せて、VEX 符号化の命令ニーモニックの一覧を出し、AVX / AVX2 / FMA 以外が混じっていないか確認する。

## 手順

1. 各 C ソース (`avx2.c` / `avx512.c` / `sse.c` / `common.c` / `simd_bench_ref.c`) を本番と同じフラグでコンパイルした ELF オブジェクトを `objdump -d` で見る (`-O2 -mavx2 -mfma -ffp-contract=off -DNDEBUG`)。Scala Native の `.o` は LTO thin のため LLVM bitcode で、`objdump` では読めない。
2. リンク済みバイナリを `objdump -d` で見る。対象: `bench/target/scala-3.3.6/simd_sn-bench` (T7 ベンチ) と `target/scala-3.3.6/simd_sn-test` (テスト)。`sbt test` の直後に作られたもの。

## 結果

| 対象 | 命令数 | AVX-512 を含む関数 | 許可関数の外の AVX-512 |
|---|---:|---|---:|
| `avx512.c` (ELF) | — | 10: `simdsn_vec16f_{add, dot, fill, fma, load, loadu, mul, store, storeu, sub}` | 0 |
| `avx2.c` (ELF) | — | 0 | 0 |
| `sse.c` (ELF) | — | 0 | 0 |
| `common.c` (ELF) | — | 0 | 0 |
| `simd_bench_ref.c` (ELF) | — | 0 | 0 |
| `simd_sn-bench` (リンク済み) | 271,828 | 5: `simdsn_vec16f_{add, dot, fma, load, store}` | 0 |
| `simd_sn-test` (リンク済み) | 1,230,520 | 8 (Vec16 の入口のみ) | 0 |

判定: **PASS**。AVX-512 命令は `simdsn_vec16f_*` 以外の関数に現れない。リンク済みバイナリに入るのは、そのバイナリが呼ぶ Vec16 入口だけ (ベンチは 5 関数、テストは 8 関数)。

### VEX 符号化のニーモニック (リンク済みバイナリ)

ベンチ (`simd_sn-bench`) と テスト (`simd_sn-test`) の両方で、VEX 符号化の命令は次の AVX / AVX2 / FMA だけだった。

- AVX / AVX2: `vaddps`, `vaddss`, `vaddsd`, `vsubps`, `vsubpd`, `vmulps`, `vmulss`, `vmulsd`, `vdivsd`, `vhaddps`, `vmovaps`, `vmovups`, `vmovupd`, `vmovss`, `vmovsd`, `vmovq`, `vmovdqa`, `vmovdqu`, `vmovshdup`, `vmovapd`, `vxorps`, `vxorpd`, `vzeroupper`, `vbroadcastss`, `vextractf128`, `vcvtsi2sd`, `vcvttsd2si`, `vpand`, `vpcmpeqb`, `vpermilps`, `vpunpckldq`, `vshufpd`
- FMA: `vfmadd213ps`, `vfmadd213ss`
- AVX-512 (許可関数の中のみ): `vextractf64x4` は `simdsn_vec16f_dot` の中だけに現れる

AVX-VNNI / AVX-IFMA / F16C など AVX2 の外の VEX 命令は無い。

### 非 VEX 命令 (参考)

- テストバイナリに `tzcnt` が 8 箇所あり、すべて Scala 標準ライブラリの関数 (`BigInt` / 集合ノード系) の中。`tzcnt` は BMI1 命令だが、符号化は `rep bsf` と同じで、BMI1 のない CPU では BSF として実行される。実行不能にはならない。ただし入力 0 の結果は BSF と TZCNT で異なりうる。0 入力の扱いは未確認。ベンチバイナリには無い。判定基準 (AVX-512 の有無) の外の項目。
- `lock`、`prefetcht0`、`endbr64` などは通常の x86-64 命令。

## 分かること・分からないこと

- **分かること**: AVX-512 命令のうち、このビルドのバイナリ・C オブジェクトに現れるものは `simdsn_vec16f_*` (avx512.c) の中だけ。Vec4 / Vec8 / Batch8 / スカラー参照の実行経路は AVX / AVX2 / FMA の命令だけで動く (Vec16 は AVX-512 必須で、AVX2 のみの CPU で呼ぶと SIGILL: SPEC §4、ADR-019 のとおり)。
- **分からないこと (限界)**:
  - AVX2 のみの CPU で実際に動かしてはいない。devhost は AVX-512 対応 CPU で、命令を実行して確かめる手段は無い (Intel SDE や QEMU の CPU マスクを試せる環境が無かった)。判定は静的な逆アセンブルによるもの。
  - 動的リンクされる libc / ld.so は計測対象ではない。glibc の AVX-512 版 memcpy 等は CPUID に従う ifunc で選ばれるため、AVX2 のみの CPU では AVX2 版が使われる (一般的な glibc の挙動、本環境では未確認)。
  - 判定は 2026-12-17 時点の HEAD (37ead5f) と、ベンチ用の未コミット変更 (`bench/`, `build.sbt`) に対するもの。

## 結論

T6 の残件 (バイナリ全体の AVX2 専用性の確認) は、静的な逆アセンブルで **PASS** とした。ただし AVX2 のみの CPU での実行確認は未了 (上記の限界を参照)。
