# simd_sn 設計決定ログ (ADR)

設計上の決定とその根拠を ADR 形式で記録する。新しい決定はここへ追記し、SPEC.md の関連節を更新する。
決定日はすべて 2026-12-17 (設計フェーズ)。

## ADR-001: 方針は案2「Scala DSL + コンパイル時生成」、2a → 2b の段階移行
- 決定: 2a (DSL が inline 展開され @extern C wrapper を呼ぶ層 + sn-bindgen) から実装し、後から 2b (コンパイラプラグインで NIR ベクトル intrinsic) へ移行する
- 根拠: プロデューサーさんの発言「2aから2bをだんだん着手する方にするのは、その頃にはコミュニティも付いてくるし」。技術的根拠は TSLGen (arXiv:2407.18728, 2a路線) と Krupke et al. CGO2019 (2b路線) の両論文 (SPEC.md §12)
- 影響: v0.1 は 2a のみ。2b は拡張ポイントだけ確保

## ADR-002: AVX2 を既定・必須要件にし、AVX-512 はオプトイン
- 決定: v0.1 は -mavx2 -mfma 固定。Vec16 (AVX-512) のみオプトインで、使用時に AVX-512 CPU が必要 (実行時判定なし)
- 根拠: AVX-512 の重い命令による周波数低下 (arXiv:1901.04982)。まず単一ISAで性能を固める
- 影響: README に命令セット要件を明記。AVX-512 は周波数低下リスクを承知のうえで使う

## ADR-003: runtime dispatch 層は v0.2 以降 (v0.1 は構造だけ残す)
- 決定: cpuid でカーネルを切り替える dispatch 層 (stdarch 方式) は v0.1 では実装しない。v0.1 は AVX2 固定
- 根拠:まず単一ISAでDSLとC wrapperの性能を確定させてから多ISA化する
- 影響: v0.2 で dispatch 層を追加する際の拡張ポイントを SPEC に確保

## ADR-004: ライセンスは LGPL-3.0-only
- 決定: LGPL-3.0-only (LICENSE ファイル同梱)
- 根拠: 本人の他プロジェクト (Fluorite, mikoto, scala-linear) が LGPL-3.0-only を採用しており整合する
- 影響: 公開時のライセンス表記は LGPL-3.0-only 一択

## ADR-005: バインディングは sn-bindgen 自動生成 + 生成コードのテスト検証
- 決定: C ヘッダから sn-bindgen (sbt プラグイン) で Scala Native バインディングを自動生成し、生成コードをテストで検証する
- 根拠: bindgen 系ツールのバグ分析 (Cai et al., ACM TOSEM 2026, DOI 10.1145/3795532) が示すように生成コードの正しさが主課題のため、検査を必須化
- 影響: T3 で生成コードへの検査テストを実装

## ADR-006: アライメントは C 側で確保 (C11 aligned_alloc)。stackalloc は使わない
- 決定: AVX2=32B / AVX-512=64B の整列は C 側のアロケータ (common.h の simdsn_alloc_aligned) で確保
- 根拠: Scala 3 の stackalloc には ABI 依存のアライメント誤割当 issue があるため、C 側で確実に確保する
- 影響: ユーザーが確保したバッファは loadUnaligned 経由で渡す契約

## ADR-007: FFI オーバーヘッドはバッチAPIで吸収し、棲み分け指針を README に明記
- 決定: 小さいループでは FFI コストが乗ることを前提に、1呼び出しで多要素を処理する設計にし、棲み分け指針を README に書く
- 根拠: FFI マイクロカーネルのコスト実測 (Halli et al. arXiv:1412.6765, dyu/ffi-overhead)
- 影響: bench で小nの劣化も計測して指針の根拠にする

## ADR-008: 2b (NIR拡張) は v0.1 では拡張ポイントのみ
- 決定: v0.1 ではコンパイラプラグインを作らない。NIR = LLVM asm のサブセットであることを確認済みのうえ、2b の入口だけ SPEC に記す
- 根拠: Shabalin 博士論文 (EPFL 2020) + Scala Native contrib ドキュメント。コミュニティが育ってから着手 (ADR-001)
- 影響: SPEC.md §2 に 2b の位置づけを明記

## ADR-009: ARM NEON は v0.1〜v0.2 のスコープ外
- 決定: NEON 対応は 2b 以降の検討課題。v0.1/v0.2 は x86 (AVX2/AVX-512) のみ
- 根拠: まず主戦場の x86 で完成させる
- 影響: README の要件に「当面 x86 専用」と明記

## ADR-010: 公開は当面 GitHub (ソース配布 + Release)。Maven publish は v0.2 以降
- 決定: v0.1.0 は GitHub Release のソース一式で配布。Sonatype/Maven Central publish は v0.2 以降に検討
- 根拠: まず動くものを出してフィードバックを得る
- 影響: README の導入手順は source dependency 前提

## ADR-011: 後続の採用先は Fluorite (ai-terminal-mcp)
- 決定: 本ライブラリはまず単体で完成させ、後に Fluorite の SIMD 層として採用する
- 根拠: プロジェクトの当初目的
- 影響: API 設計は Fluorite の端末描画カーネル (セル一括更新等) を念頭に置く
