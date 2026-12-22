# simd_sn 設計決定ログ (ADR)

設計上の決定とその根拠を ADR 形式で記録する。新しい決定はここへ追記し、SPEC.md の関連節を更新する。
v0.3 (2026-12-17) で duet検証 (docs/duet/2026-12-17-spec-v0.2-duet.md) の結果を反映し、
ADR-002/003/006 の根拠文を修正し、ADR-012〜021 を追加した。

## ADR-001: 方針は案2「Scala DSL + コンパイル時生成」、2a → 2b の段階移行
- 決定: 2a (DSL が inline 展開され @extern C wrapper を呼ぶ層 + sn-bindgen) から実装し、後から 2b (コンパイラプラグインで NIR ベクトル intrinsic) へ移行する
- 根拠: プロデューサーさんの発言「2aから2bをだんだん着手する方にするのは、その頃にはコミュニティも付いてくるし」。技術的根拠は TSLGen (arXiv:2407.18728) と Krupke et al. CGO2019。duet判断1: 条件付き採用 (ADR-012/014参照)
- 影響: v0.1 は 2a のみ。2b は拡張ポイントだけ確保

## ADR-002: AVX2 を既定・必須要件にし、AVX-512 はオプトイン (根拠文 v0.3で修正)
- 決定: v0.1〜v0.3 は -mavx2 -mfma 固定。Vec16 (AVX-512) はオプトイン・性能主張なし
- 根拠: 当初は AVX-512 のクロック低下 (arXiv:1901.04982) を根拠にしたが、duetで判明したとおりこの知見は **Intel 限定** であり、Zen 5 には固定のクロック低下がない (chipsandcheese/numberworld)。AVX2既定の根拠は「対応CPUの幅を広く取る (x86-64-v3)」「Vec16はdevhost(モバイルZen 5系、256bitデータパスの可能性)で利得を示せない」に更新した
- 影響: README に命令セット要件を明記

## ADR-003: runtime dispatch 層は v0.2 以降 (v0.1 は構造だけ残す) (根拠文 v0.3で修正)
- 決定: v0.1〜v0.3 は AVX2 固定。cpuid ディスパッチ層 (stdarch方式) は v0.2以降
- 根拠: まず単一ISAで性能を確定する。ただし C 側はターゲットごとの関数群という構造にしておき、後で差し込めるようにする
- 影響: v0.2 で dispatch 層を追加する際の拡張ポイントを SPEC に確保

## ADR-004: ライセンスは LGPL-3.0-only
- 根拠: Fluorite/mikoto/scala-linear と整合

## ADR-005: バインディングは sn-bindgen 自動生成 + 生成コードのテスト検証
- 根拠: bindgen 系ツールのバグ分析 (Cai et al., ACM TOSEM 2026)。duet判断4で検証範囲を拡大 (ADR-020): 構造体レイアウト・シグネチャ一致、ASan/UBSan、ツールチェーンversion固定
- 影響: T3 で生成コードへの検査テストを実装。T2前に sn-bindgen の Limitations ページを読む

## ADR-006: アライメントは C 側で確保。stackalloc は使わない (根拠文 v0.3で修正)
- 決定: AVX2=32B / AVX-512=64B の整列は C 側アロケータ (aligned_alloc、サイズは alignment の倍数に切り上げ) で確保 (ADR-016)
- 根拠: **v0.3で修正**。旧根拠「stackalloc の ABI 依存誤割当 issue あり」は出典が見つからず削除。現根拠は「Scala Native の文書が stackalloc のアライメントを保証していない」こと
- 影響: ユーザー確保バッファは既定 load (非整列) 経由で渡す契約

## ADR-007: FFI オーバーヘッドはバッチAPIで吸収、棲み分け指針を README に (v0.3で具体化)
- 決定: 性能の主役は配列単位のバッチAPI (特に縮約)。単純な要素演算は自動ベクトル化で十分と README に明記。指針は devhost で演算ごと・nごとに測った表で示す
- 根拠: duet実測 M-FFI/M-dot (dot は AVX2 バッチがスカラの17倍、単純fmaは自動ベクトル化と同等)、Halli arXiv:1412.6765、dyu/ffi-overhead
- 影響: bench で演算ごとの表を取り README に反映
- 追記 (T8、devhost 実測): 上の duet 値 (dot 17 倍、fma は自動ベクトル化と同等) は devhost では再現しなかった。実測では dot はスカラー比で約 2 倍、単純 fma はバッチが L1 より 1.7〜3.4 倍遅い (n=64〜65536)。決定 (指針を実測表で示す) は変更しない。出典: docs/measurements/2026-12-17-devhost-t7-bench.md
- 追記 (T10): バッチAPIを配列単位の C 1 回呼び出しにした結果、add / fma は C の自動ベクトル化と同じ速度 (0.99〜1.08 倍、n ≥ 64) になり、dot は C の逐次和の 2.5〜5.8 倍になった。上の T8 追記 (fma はバッチが L1 より遅い) は T7 時点 (8 レーンごとに C を呼ぶ実装) の話で、T10 で解消した。決定は変更しない。出典: docs/measurements/2026-12-18-devhost-t10-opt.md

## ADR-008: 2b (NIR拡張) は v0.1〜v0.3 では拡張ポイントのみ
- 根拠: Shabalin 博士論文 + Scala Native contrib ドキュメント (NIR = LLVM asm サブセット)。duet判断1: Panama/WASM-SIMD の事例は「明示SIMD型をコンパイラが知る」ことの価値を示す

## ADR-009: ARM NEON はスコープ外
## ADR-010: 公開は当面 GitHub。Maven publish は v0.2以降
- 更新: Maven publish の時期の決定は ADR-022 で置き換えた
## ADR-011: 後続の採用先は Fluorite (ai-terminal-mcp)

## ADR-012 (v0.3): FFI の ABI はポインタ渡し
- 決定: Vec はアライン済みバッファへの参照として表現し、C wrapper にはポインタで渡す。`__m256` の値渡し・struct の値渡しは Scala Native の `@extern` では不可能
- 根拠: Scala Native interop 文書 (struct 値渡しは Not supported)、duet実測 M-FFI (値渡しはメモリ経由で約5倍遅い)
- 影響: SPEC §4 の旧「ベクトルを __m256 のまま受け渡し」を書き換え済み

## ADR-013 (v0.3): dot の縮約順は「レーン数と n で決まる固定の木」
- 決定: 同じVec幅・同じnならビット一致。v0.1では幅ごとに固定 (Vec8とVec16で結果が異なりうることを仕様に明記)。「書いた順」の保証は要素演算にのみ適用
- 根拠: duet判断6、arXiv:2609.25624・2609.11356・2611.10334・2612.11575
- 影響: テストの判定基準 (ADR-020) と整合
- 追記 (T10): `Batch.dot` の C カーネル (`simdsn_batch8_dot`) は、8 要素ごとに `Vec8f.dot` と同じ hadd の木で縮約し、チャンクの結果を index 順に Float の累算器へ加算して、端数をスカラーで足す。T7 の実装 (チャンクごとに `Vec8f.dot` を呼ぶ) とビット一致するので、この ADR の決定は変えない (「n 全体で固定の木」ではなく「8 要素ごとの木 + 逐次加算」であることは SPEC §4 の既知の差のまま)。4 チャンクを展開しても加算の順序は同じ。縮約をベクトル累算に変えれば n ≤ 32768 で約 3.4 倍の余地があるが、木とビット結果が変わるため採用していない (docs/measurements/2026-12-18-devhost-t10-opt.md、bench/dot_variants.c)

## ADR-014 (v0.3): release は LTO thin を有効化
- 追記 (T10、devhost 実測): 「`@extern` 呼び出しを C 側までインライン化する」は現構成では成り立っていない。バイナリでは `call simdsn_vec8f_fma` などが残る。C 側の関数には `target-features=+avx2,+fma,...` が付くが、Scala Native が生成する IR には付かず、LLVM は callee の target-features を満たさない呼び出し側へインライン化しない (最小再現: 呼び出し側に `-mavx2 -mfma` を付けると 0 回、付けないと呼び出しが残る)。決定 (LTO thin) は変えない。性能は配列単位のバッチAPI (ADR-007) で確保する。出典: docs/measurements/2026-12-18-devhost-t10-opt.md
- 決定: nativeConfig で Mode.releaseFull + LTO.thin。演算ごとの `@extern` 呼び出しを C 側までインライン化するため。性能の主役は依然バッチAPI
- 根拠: Scala Native LTO 文書 (lto=none は境界を越えてインライン化しない)、duet実測 M-FFI の -flto 版 (差が1.2〜1.5倍に縮小)
- 影響: build.sbt に反映済み

## ADR-015 (v0.3): fma は単丸め、C 側は -ffp-contract=off でビルド
- 決定: fma と mul+add は結果が異なりうる (duet実測: 2.64% で相違)。仕様として「fma=1回丸め、mul/add=各丸め」を明記し、C wrapper は `-ffp-contract=off` でコンパイルする
- 根拠: duet実測 M-bitexact
- 影響: テスト参照実装も fmaf 明示 + -ffp-contract=off
- 追記 (T10): `Batch.fma` の端数 (n mod 8) も `fmaf` (C) で単丸めにした。T8 時点では `Math.fma` を double 経由で使うため二重丸めで、`Vec8f.fma` と 1 ulp 違うことがあった。T10 後は全要素でビット一致する (BatchSpec に回帰テスト)

## ADR-016 (v0.3): アロケータはサイズを alignment の倍数に切り上げて aligned_alloc
- 根拠: C11 aligned_alloc の「size は alignment の倍数」規則は DR 460/C17 で緩和されたが、古い環境では NULL を返しうる (glibc bug 20137)
- 影響: common.c の実装仕様

## ADR-017 (v0.3): assert はデバッグのみ。release では -DNDEBUG + バッチ入口で1回検査
- 決定: release の compileOptions に -DNDEBUG を付け C の assert を消す。アライメント等の契約検査はバッチ API の入口で1回だけ行う
- 根拠: Scala Native は release でも NDEBUG を自動で付けない (LLVM.scala)。演算ごとの呼び出しで毎回 assert が走るコストを避ける (duet判断3)
- 影響: SPEC §4 の契約記述を更新済み
- 実装注記 (T8): バッチ入口の検査は `Batch.scala` にまだない。整列違反は NDEBUG でも整列ロードで SIGSEGV になる (SPEC §4 既知の差)

## ADR-018 (v0.3): 既定の load/store は非整列許容。整列版は loadAligned/storeAligned
- 根拠: duet実測 M-align (この測定ではアライメント差はほぼなし)。使いやすさ優先で既定を非整列にし、整列版は明示的な最適化として残す
- 影響: SPEC §4 の演算表を更新済み

## ADR-019 (v0.3): AVX2非対応CPUでは不正命令で落ちることを明記、起動時チェックはしない
- 決定: v0.1〜v0.3 は AVX2+FMA 必須環境でのみ動作する (非対応なら SIGILL)。runtime detection は v0.2 の dispatch 層で行う
- 根拠: duet判断2
- 影響: README の要件に明記済み

## ADR-020 (v0.3): テスト判定基準 (duet判断4、testing-strategy を更新)
- 要素ごとの演算 (add/sub/mul/fma/load/store) はスカラー参照と **ビット一致**。参照は fmaf 明示 + `-ffp-contract=off` でビルド
- dot は高精度参照 (double/long double) に対する n 依存の絶対上限 `(n/16+5)·u·Σ|ab|`、または固定順序スカラー参照とのビット一致 (ADR-013)
- 打ち消しを含む入力 (正負混在) を必ず入れる。ASan/UBSan 下でも回す。構造体レイアウト・関数シグネチャ一致テストを足す。LLVM/Scala Native/sn-bindgen の version を CI で固定
- 根拠: duet実測 M-epsilon/M-bound/M-bitexact、arXiv:2611.10394・2610.28429・2610.05683・2611.04701・2609.11356
- 影響: 旧「相対 ε=1e-6」基準を置き換え (dot は n が大きいと正しい実装でも落ちるため)

## ADR-021 (v0.3): ベンチ比較条件を固定
- 決定: 自動ベクトル化側と DSL 側で同じ compileOptions (-mavx2 -mfma 込み)・同じ LTO モード・同じツールチェーン version を使う
- 根拠: duet判断5、arXiv:2611.16376・2611.03917 (フラグ次第で結果が大きく変わる)
- 影響: docs/benchmark-plan.md に反映済み

## ADR-022 (v0.3): Maven publish を v0.1.0 から前倒し
- 決定: v0.1.0 を Maven Central (Sonatype Central Portal) に公開する。座標は `io.github.sh-sunfaded:simd_sn_native0.5_3:0.1.0` (利用側は `"io.github.sh-sunfaded" %%% "simd_sn" % "0.1.0"`)
- 根拠: 2026-12-23 ユーザー採決。ADR-010 の時期決定を更新する
- 実装: sbt-pgp 2.4.0 + sbt-sonatype 3.12.2 (sbt 1.10.7 には Central Portal への組み込み publish がない)。認証情報と署名鍵のパスフレーズは環境変数で渡し、リポジトリに置かない
- 影響: jar には C ソースが入り、利用側の nativeConfig でコンパイルされる。利用側は compileOptions に `-mavx2 -mfma` の指定が必要 (ないとコンパイルエラー)。ビット一致の性質を保つには `-ffp-contract=off` も必要 (ADR-015)
