# consumer-bench — simd_sn を source dependency で使う側のベンチ

simd_sn を `RootProject(file("../.."))` で取り込む別ビルド。`simd.Batch` / `Vec8f` DSL と、Scala で書いた素のループを同じバイナリで計測する。
結果と解釈: [docs/measurements/2026-12-18-devhost-consumer-bench.md](../../docs/measurements/2026-12-18-devhost-consumer-bench.md)。

```sh
SBT=<sbt launcher> RUNS=5 CPU=2 examples/consumer-bench/run.sh <tag>   # results/<tag>/ に出力
```

- `build.sbt` の `nativeConfig` は simd_sn 本体と同じ値 (ADR-021: 両側に同じ compileOptions・LTO・ツールチェーン)。変えるときは両方そろえる。
- 計測前に検証する (fma は `Math.fma` 参照と bit 一致、dot は ADR-020 の上限)。失敗すると exit 1。
- JDK 17 以上が必要。`CPU` は `taskset` でピン留めする CPU 番号。
