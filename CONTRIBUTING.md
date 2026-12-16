# CONTRIBUTING

simd_sn へのコントリビュート方法をまとめる。設計の背景は [SPEC.md](SPEC.md) と [docs/design-decisions.md](docs/design-decisions.md) を参照。

## 前提環境

- JDK 17+, sbt 1.10+, Scala 3.3.6
- clang (Scala Native の C コンパイル用)
- CPU は AVX2 + FMA 必須でテストを実行すること (Vec16 のテストは AVX-512 必須)

## セットアップ

```bash
git clone https://github.com/sh-sunfaded/simd_sn.git
cd simd_sn
sbt test
```

## ブランチとPR

- main 直 push は禁止。トピックブランチ (例: feat/vec16-ops) から PR を出す
- PR には変更の意図・テスト結果 (sbt test の結果)・性能影響 (該当する場合) を書く
- CI (GitHub Actions の sbt test) が全緑であること

## コミットメッセージ

Conventional Commits 形式 (例: feat: Vec8.dot の実装, fix: avx2.c のアライメント, docs: README の棲み分け指針)

## コード規約

- Scala 側: DSL 表層は opaque type + extension + inline で書く (書いた順に展開されることを意識する)
- C 側: C11 + intrinsics。アライメントは common.h のアロケータで確保 (stackalloc 禁止)
- ドキュメントは日本語でよい。コード中のコメントは英語でも日本語でもよいが統一する
- テスト必須: 新しい演算にはスカラー参照実装との比較テストを付ける (docs/testing-strategy.md)

## レビュー観点

- 性能影響 (FFI境界でベクトルをスカラー化していないか)
- アライメント契約 (load/store の整列要件) の逸反がないか
- sn-bindgen 生成コードを直接手編集していないか (生成元のヘッダを直す)
