# simd_sn

Scala Native で `@extern` 経由の SIMD 利用を極力楽にするライブラリ。
設計書は [SPEC.md](SPEC.md)、文献調査まとめは [docs/literature-survey-2026-12-17.md](docs/literature-survey-2026-12-17.md)。

- v0.1: 2a (Scala DSL + @extern C wrapper + sn-bindgen) のみ。AVX2 既定、AVX-512 はオプトイン
- 2b (NIR/LLVM 拡張) は後続。後に Fluorite へ採用予定
- ライセンス: 未決 (他プロジェクトは LGPL-3.0-only が多い)
