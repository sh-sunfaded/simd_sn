# simd_sn 文献調査まとめ (2026-12-17, ループ1〜7)

Scholar Gateway 無料枠が枯渇していた (2027-01-01 リセット) ため、Semantic Scholar (ブラウザ検索) と Web を併用。計27件。詳細リンクは SPEC.md §9 に反映済み。

## ループ別対応表

| ループ | 狙った問い | 引っかかった本 | 設計への反映 |
|---|---|---|---|
| 1 | DSL→SIMDの性能/FFIコスト、自動ベクトル化比較、NIR拡張、bindgen | Kruppe CGO2019, Stojanov ARRAY2014, Amiri 2018, Halli arXiv:1412.6765 | 2b根拠 (Kruppe), 2a設計参考 (Stojanov), 棲み分け (Amiri), FFIバッチ化 (Halli) |
| 2 | LMS理論、SIMDジェネレータ、interopバグ | Rompf&Odersky LMS CACM2012, Pietrzyk TSLGen arXiv:2407.18728, Cai TOSEM2026 | 2aをジェネレータ路線で固める、sn-bindgenは生成コード検査必須 |
| 3 | Scala3 meta基盤、NIR実現性、portable SIMD | Stucki GPCE2018, Shabalin論文 EPFL2020, Wang WPMVP2014, Martínez-Davies IJPP2025 | 2bはNIR拡張で継続が妥当と確定 |
| 4 | AVX-512 downclocking、sbt設定、runtime dispatch、整列 | Lemire arXiv:1901.04982, scala-native sbt docs, stdarch dispatch, C11 aligned_alloc | AVX2優先・AVX-512オプトイン、runtime dispatch層を入れる、C側64B整列 |
| 5 | inline/opaque基盤、sn-bindgen公式、ピークFLOPS、自動ベクトル化逆効果 | Stucki inlining, SIP-35, sn-bindgen docs, Dolbeau peak.pdf, Porpodas PACT2015 | DSL表層はinline+opaque typeで確定、M2の上限見積もり手法確定 |
| 6 | FFI実測、AVX-512圧縮命令、multiversioning、0.5 changelog | dyu/ffi-overhead, arXiv:2508.19891, MaskRay blog + LLVM RFC, Scala Native changelog | バッチ化の損益ライン、C側はtarget_clones系でISA別クローン化も検討 |
| 7 | Scala3 macros公式、compiler plugin公式、hsum落とし穴、レーン汎用API | Scala3 docs, scala-native contrib docs, Intel AVX-512 TG, generic_simd 等 | 2a/2bの公式入口を確認、Vec4/8/16のレーン汎用API設計の参考確保 |

## 空振りクエリ (記録)

- ループ1: 長すぎるクエリ2件 (0件)
- ループ2: bindgen系長クエリ、staging系長クエリ (0件)
- ループ3: AVX-512 downclocking 系2件 (0件、後にWebで補完)

## 設計への確定含意 (突き合わせ結果)

1. 2a (DSL表層 + @extern C wrapper + sn-bindgen) をv0.1の本体にする。先行例 (TSLGen, generic simd library) がある構成なのでリスク低
2. 2b (NIR/LLVM拡張) はKruppe CGO2019とShabalin論文で根拠あり。ただしv0.1では plugin のスケルトンだけ残し、実装はコミュニティ後
3. AVX2優先、AVX-512はオプトイン (downclocking根拠あり)。命令セット選択はruntime dispatch層で
4. 小カーネルのFFI損はバッチ化APIで吸収 (Halli/ffi-overhead準拠)
5. sn-bindgen採用時は生成コードのテスト検査を必須化 (Cai TOSEM2026の結論)
6. メモリはC側で64B整列 (C11 aligned_alloc)。stackalloc頼みは不可
