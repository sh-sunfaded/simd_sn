# TASK-T2: C wrapper コア実装 (avx2.c + common allocator + C側assertテスト)

## 0. 現在地と次の仕事

- repo: https://github.com/sh-sunfaded/simd_sn (branch: main)
- T1 (sbtスキャフォールド) は完了済み。本タスクは T2「C wrapper コア」のみを行う
- 手順: (1) git pull して tip を確認する (2) 本書 §1〜§8 を実行する (3) 完了報告を §9 へ追記して push する

## 1. 目的と範囲

- 目的: SPEC.md §4 の v0.1 演算に対応する C 側カーネルを AVX2 intrinsics で実装する
- 範囲内: src/main/resources/c/simd/avx2.c (新規), src/main/resources/c/simd/common.c (新規: allocator実装), C単体テストハーネス (新規ファイルのみ)
- 範囲外 (禁止): Scala 側 DSL (T4), sn-bindgen統合 (T3), avx512.c / Vec16 (T5), SPEC.md・README.md・docs/・build.sbt の変更

## 2. 用語と契約 (SPEC.md §3・§4 参照)

- vec8f = 8xFloat32 = __m256。整列は 32B (AVX-512時代の 64B は common allocator が対応すること)
- 関数命名 (common.h に宣言を追加する): simdsn_vec8f_fill / load / loadu / store / storeu / add / sub / mul / fma / dot
- load/store は整列必須 (assert で検査)、loadu/storeu は非整列許容
- dot は hsum して float を返す (加算順序は実装依存でもよい。テストは epsilon 比較)
- fma は融合単丸め (_mm256_fmadd_ps)

## 3. 材料

- SPEC.md (設計正本。§4 がAPI仕様、§12 が参考文献)
- src/main/resources/c/simd/common.h (既存: allocator宣言のみ。宣言追加は可)
- docs/design-decisions.md (ADR-006: アライメントはC側で確保、stackalloc禁止)
- docs/testing-strategy.md (C単体テストの方針)

## 4. 実装手順

1. common.c: simdsn_alloc_aligned (C11 aligned_alloc) / simdsn_free_aligned (free) を実装する
2. avx2.c: §2 の関数群を _mm256_* intrinsics で実装する
3. C テストハーネスを新規作成 (例: src/main/resources/c/simd/test_avx2.c とコンパイルスクリプト)
4. ローカル検証: clang -mavx2 -mfma -O2 でテストをコンパイル・リンクし実行して全緑を確認する
   - 実行マシンが AVX2 非対応の場合は §7 の判断ゲートへ従う
5. conventional commits (feat: ...) で push する

## 5. テスト方針

- add/sub/mul: ゴールデン値との正確一致
- fma/dot: epsilon=1e-6 の相対誤差で比較
- loadu/storeu が非整列アドレスで正しく動くこと
- allocator が要求整列 (32B/64B) を満たすこと (アドレス % alignment == 0 を検査)

## 6. 禁止事項

- SPEC.md / README.md / docs/ / build.sbt の変更禁止 (設計は凍結。変更が必要なら §9 に「要変更」と書いて止まる)
- 公開repoのため機密情報 (鍵・トークン・個人情報) の混入禁止
- 既存の凍結ファイル (common.h の既存宣言内容) は変えず、追加のみ

## 7. 判断ゲート

- (a) 実行マシンが AVX2+FMA 非対応 (/proc/cpuinfo で avx2 と fma を確認): テスト実行不可。実装とコンパイル検証のみ行い、§9 に「実行時テスト未実施 (マシン非対応)」と明記する
- (b) clang が無い: インストールする。不可能なら報告して停止する
- (c) 設計 (SPEC.md) と矛盾する問題が出た: push せず §9 に記録して停止する

## 8. 参照

- SPEC.md §3 (アーキテクチャ), §4 (API仕様), §10 (T1〜T9), §12 (参考文献: Intel AVX-512 TG の hsum の落とし穴等)
- docs/design-decisions.md, docs/testing-strategy.md, docs/release-process.md

## 9. 完了報告 (ここに追記して push)

(未記入)
