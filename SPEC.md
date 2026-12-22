# simd_sn 設計書 v0.3

Scala Native で `@extern` 経由の SIMD 利用を極力楽にするライブラリ。
ユーザーが書くコードは純粋な Scala に見えることを理想とする。

- repo: https://github.com/sh-sunfaded/simd_sn
- 作成日: 2026-12-17 / v0.2更新日: 2026-12-17 / v0.3更新日: 2026-12-17
- ステータス: 設計確定済み (v0.3 で duet検証の未決14件をすべて決定)。実装は T2〜T8・T10 完了 (9a602aa/68a7c18/23fce41/ffb904c/37ead5f、T7: 394e192〜f76ad6a、T8: 643e36d〜1bc4dfb、T10: 9246e7f〜)、T9 着手中 (2026-12-18。CHANGELOG・bench 実測・バージョン表記は済み。tag と Release は未)
- 後続採用先: Fluorite (ai-terminal-mcp プロジェクト) への採用を予定

v0.3の変更点: docs/duet/2026-12-17-spec-v0.2-duet.md の検証結果を反映した。
6判断すべて方向は維持 (1件は採用、5件は条件付き採用) され、条件として挙がった
14件の未決を本版で決定した (§2〜§8)。根拠の詳細は duet記録と docs/design-decisions.md (ADR) にある。

## 1. 目的

Scala Native には組み込みの SIMD intrinsics が無いため、現状で SIMD を使うには
C/C++ ラッパーを `@extern` で呼ぶか、LLVM の自動ベクトル化に頼るしかない。
本ライブラリは前者を DSL で包み、「Scala だけ書いているのに SIMD が出る」
体験を提供する。

## 2. 方針 (ADR-001、duet判断1: 条件付き採用)

案2「Scala DSL + コンパイル時生成」、2a → 2b の段階移行を維持する。duet検証で確定した条件:

- **2a (最初に実装)**: opaque type + extension + inline の DSL がコンパイル時に `@extern` C wrapper 呼び出しへ展開される層。C 側は AVX2 intrinsics
- **FFIのABIはポインタ渡し** (ADR-012)。Scala Native の `@extern` はベクトル型を持たず、struct の値渡しも非対応のため、`__m256` の値渡しは不可能。Vec はアライン済みバッファへの参照として表現し、C wrapper にはポインタで渡す
- **性能の主役はバッチAPI** (配列単位のカーネル)。演算ごとの `@extern` 呼び出しは LTO なしでは 2.5〜3 倍遅い (duet実測 M-FFI)。ただし release では ThinLTO を有効にする (ADR-014) ので、演算ごとの呼び出しも許容範囲に収める
- **2b (後続)**: コンパイラプラグインで NIR レベルのベクトル intrinsic を追加する層 (「明示SIMD型をコンパイラが知る」唯一の道。Panama/WASM-SIMDの事例が支持)。v0.1〜v0.3 では拡張ポイントのみ

## 3. アーキテクチャとビルド設定

ユーザーコード (純Scala風) -> inline展開 -> `@extern` 呼び出し (sn-bindgen生成、ポインタABI) -> Cコンパイル -> AVX2 intrinsics

層の責務:

| 層 | 場所 | 責務 |
|---|---|---|
| DSL 表層 | src/main/scala/simd/ | opaque type + extension + inline。ゼロコスト抽象 |
| バインディング | src/main/scala/simd/gen/ (sn-bindgen生成) | Cヘッダとの橋。手編集禁止 |
| C wrapper | src/main/resources/scala-native/simd/ (T3で移動。Scala Native の自動コンパイル対象) | intrinsics実装 + アライメント確保 |
| テスト | src/test/scala/simd/ + C側テスト | docs/testing-strategy.md |
| ベンチ | bench/ | docs/benchmark-plan.md |

ビルド設定 (v0.3で確定、duet未決1を反映):

- `-mavx2 -mfma` は **compileOptions** に置く (linkingOptions だけでは C intrinsics がコンパイルできない。duet実測 M-build)。Scala 側の .ll にも渡るので自動ベクトル化との比較も公平になる
- `-ffp-contract=off` を C 側に付け、mul+add が勝手に fma に縮約されないようにする (duet判断6)
- release は `releaseFull` + **LTO thin** (ADR-014。T10 実測: 呼び出し側の IR に target-features がないため、`@extern` の AVX2 wrapper は LTO thin でもインライン化されない)。release の compileOptions に `-DNDEBUG` を付けて C の assert は消す。契約検査はバッチ API の入口で1回だけ行う (ADR-017。T8 時点で未実装、§4 の既知の差を参照)
- アライメントは C 側で確保 (ADR-006、根拠文は duetで修正済み: stackalloc は文書がアライメントを保証していない)。アロケータはサイズを alignment の倍数に切り上げて `aligned_alloc` する (ADR-016)

## 4. API仕様 (v0.1スコープ、v0.3で確定)

型はすべて Float32 レーン (整数型・Float64はv0.2以降):

| 型 | レーン数 | 命令幅 | 要件 |
|---|---|---|---|
| Vec4f | 4 | 128bit | AVX2ビルドで動く |
| Vec8f | 8 | 256bit | AVX2 + FMA (既定エントリ) |
| Vec16f | 16 | 512bit | AVX-512必須。オプトイン、性能主張なし (duet判断2) |

(型名は `src/main/scala/simd/Vec.scala` の opaque type。`f` は Float32 レーンを示す。以下の表記は Vec8f 等を指す)

Vec はアライン済みバッファ (32B/64B整列) への参照として表現する。C wrapper との受け渡しはすべてポインタ。

演算 (v0.1):

| 操作 | 意味 |
|---|---|
| load(p) | 既定は非整列許容 (loadUnaligned相当) (ADR-018) |
| loadAligned(p) | 32B整列必須 (Vec16は64B)。契約違反はデバッグ時のみ検出 |
| store(p) / storeAligned(p) | 同上 |
| fill(x) | 全レーンブロードキャスト |
| alloc(using Zone) / free | 整列確保 (C 側 aligned_alloc) と解放。Zone は解放を管理しないため、使い終えた Vec は `free` を呼ぶ (ADR-016) |
| apply(f0, …) / lane(i) / ptr | 要素指定の生成 / レーン読み出し / 生ポインタ取得 (実装で追加。v0.1 の補足) |
| add / sub / mul | 要素ごと |
| fma(b, c) | a*b+c、単丸め (ADR-015) |
| dot(b) | 固定の縮約木による総和を Float で返す (ADR-013) |
| バッチAPI | `Batch.dot(a, b, n)` / `Batch.dot16(a, b, n)` (AVX-512) / `Batch.add(a, b, dst, n)` / `Batch.fma(a, b, c, dst, n)`。入力は `Ptr[Float]`。dot / add / fma は 32B、dot16 は 64B の整列が必要 (非整列は SIGSEGV)。dot / add / fma は配列全体を C の 1 回の呼び出しで処理し (T10)、端数 (n mod 8) も同じ呼び出しの中でスカラー処理する (fma の端数も単丸め)。dot16 は 16 レーンごとに C を呼ぶ。バッチの sub / mul は v0.1 では未提供 |

実装との既知の差 (T8 時点の記録。T10 で解消したものは各項目に書く):

- バッチ入口の整列検査 (ADR-017) は未実装。`Batch` に整列違反を渡すと、NDEBUG でも整列ロードで SIGSEGV になる。
- (T10 で解消: 端数も C の `fmaf` で単丸めになり、`Vec8f.fma` と全要素ビット一致する。再現例は `BatchSpec` の回帰テスト) `Batch.fma` の端数 (n mod 8) は `Math.fma` を double 経由で使うため二重丸めになり、まれに `fmaf` (ADR-015) と 1 ulp 違った。再現例: a=0x1.3508aap+0, b=0x1.2cb1fap+0, c=0x1.9cdf8cp+8 で、Batch は 0x43cf2544、Vec8f.fma は 0x43cf2545。
- `Batch.dot` は Vec8f.dot を 8 要素ごとに逐次加算する縮約順 (+ 端数のスカラー加算) で、ADR-013 の固定木 (n 全体) とは別。同じ n でも Vec8f の結果と一致するとは限らない。T10 の C カーネルも同じ縮約順で、T7 の実装とビット一致する。
- 任意長の整列バッファを確保する公開 API はない。テスト・ベンチ・使い方サンプルは `simd.gen.common.functions.simdsn_alloc_aligned` を直接使う。
- clang は CI で版を固定していない (ADR-020 の要件未達)。sbt・Scala Native・sn-bindgen のプラグインは `project/` で固定済み。

セマンティクス (v0.3で確定):

- 要素ごとの演算 (add/sub/mul/fma/load/store) は書いた順に展開され、コンパイラは並べ替えない。同じ入力・同じVec幅なら常にビット一致する
- この「書いた順」保証は **dot には適用されない**。dot の縮約順は「レーン数と n だけで決まる固定の木」と定義し (ADR-013)、v0.1では幅ごとに固定 (Vec8とVec16では結果が異なりうることを明記)。同じ幅・同じnならビット一致
- fma は1回丸め、mul+add は2回丸め。この違いは仕様の一部であり、C側は `-ffp-contract=off` でビルドする (ADR-015)
- Mask型はv0.1に入れないが、後から足せるよう名前の場所を空けておく (cpp分析 要件3)
- アライメント契約: loadAligned/storeAligned の違反は未定義動作ではなく契約違反。デバッグビルドではC側assertで検出、releaseではバッチAPI入口で1回だけ検査 (ADR-017)
- v0.2以降の拡張候補: div, sqrt, min/max, compare+mask, select, gather/scatter, 整数型, Vec64(Float64), runtime dispatch

## 5. ファイル構成

```
build.sbt / project/               sbt設定 (compileOptions: -mavx2 -mfma -ffp-contract=off -DNDEBUG、releaseFull 固定、LTO thin)
src/main/scala/simd/               Vec.scala, VecOps.scala, Batch.scala, package.scala
src/main/scala/simd/gen/           sn-bindgen 生成バインディング
src/main/resources/scala-native/simd/  C wrapper (common / sse / avx2 / avx512 の .h/.c)
src/test/scala/simd/               単体テスト (VecSpec, BatchSpec, BindingsSpec)
src/test/resources/c/simd/         C 側テストハーネス
bench/                             ベンチマーク
docs/                              ADR・duet検証・テスト戦略・ベンチ計画・リリース手順・調査資料
.github/workflows/ci.yml           CI (sbt test。JDK 17。sbt・Scala Native・sn-bindgen のプラグインは project/ で固定、clang は未固定)
```

## 6. 命令セット・ディスパッチ・ライセンス

- v0.1〜v0.3: AVX2 + FMA が必須要件。AVX2非対応CPUでは不正命令で落ちる (SIGILL) ことは README に明記する。起動時チェックは行わない (ADR-019)
- AVX-512 (Vec16) はオプトイン・性能主張なし。duetで判明したとおり、AVX-512 downclocking の根拠は Intel 限定で、Zen 5 には固定のクロック低下がない (ADR-002/003 根拠文を修正済み)。実装上のopt-inはグローバルflagsではなく `avx512.c` の各関数への `target("avx512f,avx512vl")` attribute で行う (グローバルflagsは `-mavx2 -mfma` のみ。T6で修正)
- runtime dispatch (cpuid切替) は v0.2以降。ただし C 側はターゲットごとの関数群という構造にしておき、後で差し込めるようにする
- ARM NEON はスコープ外 (ADR-009)
- ライセンス: LGPL-3.0-only (ADR-004)

## 7. バージョニング・公開

- SemVer。v0.1.0 = 2a が動く最初の版。0.x の破壊的変更はマイナーで行い CHANGELOG に明記
- 公開: GitHub (ソース配布 + Release) に加え、2026-12-23 採決で v0.1.0 をそのまま Maven Central へ公開 (ADR-010 の時期を前倒し、ADR-022 として記録。T11)
- リリース手順: docs/release-process.md

## 8. テスト・ベンチマーク (v0.3で確定)

- テスト判定基準 (ADR-020、duet判断4): 要素ごとの演算はスカラー参照と **ビット一致** (参照は fmaf 明示 + `-ffp-contract=off` でビルド)。dot は高精度参照に対する n 依存の絶対上限 `(n/16+5)·u·Σ|ab|`、または固定順序スカラー参照とのビット一致。打ち消しを含む入力を必須で入れる。ASan/UBSan下でも回す。LLVM/Scala Native/sn-bindgen のバージョンは CI で固定する。詳細は docs/testing-strategy.md
- ベンチ比較条件 (ADR-021): 両側に同じ compileOptions (-mavx2 -mfma 込み)・同じ LTO モード・同じツールチェーンを使う。詳細は docs/benchmark-plan.md

## 9. マイルストーン

- M1: T1〜T6完了 (DSL + wrapper + bindgen + 整列) — T2の最初に devhost で FFI/LTO/自動ベクトル化の実測を行う (duet未決12)
- M2: ベンチマーク3水準比較 = T7 (devhost実測、演算ごと・nごとの表をREADMEに)
- M3: ドキュメント完全版 = T8
- M4: リリース準備 = T9。2b および Fluorite 採用は M4以降

## 10. 実装タスク分割 T1〜T9

| ID | 内容 | 状態 |
|---|---|---|
| T1 | sbtスキャフォールド + build.sbt修正 (compileOptions/LTO/NDEBUG) | 完了 (v0.3で修正済み) |
| T2 | C wrapperコア (avx2.c + common.c allocator + C側テスト)。着手前に sn-bindgen Limitations を読む (duet未決14)。冒頭で devhost 実測 (duet未決12) | 完了 (9a602aa。実測は docs/measurements/2026-12-17-devhost-pre-t2.md) |
| T3 | sn-bindgen統合 (Manualモード、生成コードをチェックイン) + munit検証テスト | 完了 (68a7c18) |
| T4 | Scala DSL Vec8 (opaque type + extension + inline → @extern、ポインタABI) | 完了 (23fce41)。レビュー指摘: alloc はCヒープなのに free 無し → T5で修正 |
| T5 | Vec4/Vec16 + load/loadAligned/store系 + バッチAPI。Vec16 は AVX-512 opt-in・性能主張なし (ADR-002。devhost実測で256bitデータパス確認済み) | 完了 (ffb904c)。レビュー指摘2件: (a) free extension 未実装、(b) -mavx512f/-mavx512vl がグローバルflagsに入りAVX-512VL必須化 → ともにT6で修正 |
| T6 | アライメント契約 + T5指摘の修正2件 (avx512 target attribute化・グローバルflagsからのAVX-512除去、Vecへfree追加) | 完了 (37ead5f) |
| T7 | ベンチマーク3水準比較 (bench/)。水準: (1) スカラー参照 (-O3、自動ベクトル化あり) (2) per-Vec DSL呼び出し (2a構成) (3) バッチAPI。比較条件はADR-021どおり両側同じcompileOptions/LTO/ツールチェーン。devhost (Ryzen AI 7 350) で実測し、演算ごと×nごとの表を作成。結果は README の指針節へ反映し、AVX-512 (Vec16) は性能主張なし (256bitデータパス実測済み、docs/measurements/2026-12-17-devhost-pre-t2.md)。あわせてT6で残した「バイナリがAVX2のみで動くこと」の確認 (AVX-512命令を含まないことのobjdump確認を含む) もここで実施 | 完了 (394e192〜fca13dc)。結果は docs/measurements/2026-12-17-devhost-t7-bench.md、AVX2-only 確認は docs/measurements/2026-12-17-devhost-avx2-only.md。M2 合格基準は dot のみ達成、add / fma のバッチは自動ベクトル化に届かず (同文書の判定) |
| T8 | ドキュメント整備: README が T7 実測表 (docs/measurements/2026-12-17-devhost-t7-bench.md) と一致しているか検証し、SPEC §4 の API 表と実装 (Vec.scala/VecOps.scala/Batch.scala) の対応を取る。使い方サンプル (alloc→演算→store→free の一連、Batch.dot の使い方) を README に追加。AVX2非対応CPUはSIGILLの旨、ライセンス (LGPL-3.0-only)、貢献方法 (CONTRIBUTING) の記載漏れを点検。docs/ 内の記録 (ADR・実測・duet) との齟齬がないか確認 | 完了 (643e36d〜1bc4dfb)。API 表と使い方サンプルを実装に合わせた (サンプルは devhost で実行確認)。実装との既知の差 (バッチ入口の整列検査、Batch.fma の二重丸め など) は §4 に記録し、コードは未変更 |
| T9 | リリース準備 (CHANGELOG, タグ, Release) | 完了 (2026-12-18)。CHANGELOG.md v0.1.0 (9b702921)、bench 実測コミット (f38afbb1)、version 0.1.0 化 (f3f9e1d)、tag v0.1.0 + GitHub Release 作成 (リリースノートに CI未確認を明記、ローカル sbt test 45件緑)。手順は docs/release-process.md |
| T10 | 性能最適化 (測定駆動): (1) Batch カーネルの C 直書き化 — avx2.c に配列全体を1回で処理するバッチ関数 (batch dot/add/fma 等) を追加し Batch.scala から呼び、FFI 呼び出し回数を削減。(2) per-Vec DSL のオーバーヘッド削減 — LTO thin が @extern を実際にインライン化しているか devhost で確認し、alloc と FFI 呼び出しのどちらが支配的か計測して対策 («演算ごとの DSL は性能目的に使わない» 指針の徹底＋一時バッファ削減の余地検討)。目標: 大きい n のスループット向上と小さい n (8〜64) のレイテンシ改善の両方。最適化前後で既存 bench/ と examples/consumer-bench を同条件 (ADR-021) に回して比較し、結果を docs/measurements/ に記録、README 指針を更新 | 完了 (9246e7f〜)。(1) `simdsn_batch8_dot/add/fma` (avx2.c) で配列全体を1回の呼び出しに。n≥64 で T10 前の 1.5〜3.7 倍、add/fma は C の自動ベクトル化と同速、dot は C の逐次和の 2.5〜5.8 倍。dot はビット互換 (ADR-013 変更なし)、fma の端数は単丸めに (§4 の差を解消)。n=8 は改善なし (1回の呼び出しが下限)。(2) 計測の結果、`@extern` は LTO thin でインライン化されておらず (呼び出し側 IR に target-features がないため、最小再現で確認)、DSL は alloc/free が約9割。alloc 再利用の試作は約1.9倍で結論を変えないため不採用。README 指針を更新。記録: docs/measurements/2026-12-18-devhost-t10-opt.md 
| T11 | パッケージ化: Maven Central (Sonatype) へ v0.1.0 を公開。GPG鍵作成・sbt publish設定 (organization=io.github.sh-sunfaded、pom に LGPL-3.0-only/scm/開発者情報)・publishSigned + bundle release・README に libraryDependencies 追記・機密語grep・ADR-022記録 | 完了 (2026-12-23。デプロイメント 61acca89-2a89-414d-9eed-1c4038749f86 が PUBLISHED。repo1.maven.org/maven2/io/github/sh-sunfaded/simd_sn_native0.5_3/0.1.0/ で pom と署名を確認。gpg は nix-shell に gnupg 追加で解決) |

## 11. リスク

- 小ループではFFIコストが乗る -> バッチAPIが性能の主役、READMEに演算ごとの指針 (ADR-007、duet判断5)
- 2b はコンパイラ追従コストが高い -> 段階移行で吸収
- sn-bindgen生成コードのバグ -> 生成コードへのテスト検証 (ADR-005、duet判断4で範囲拡大)
- Scala Native 上の実測がまだない -> T2冒頭で devhost 実測を行う (duet未決12)

## 12. 参考文献

(2026-12-17調査ループ1〜7の27件 + duet検証で追加の論文は docs/duet/2026-12-17-spec-v0.2-duet.md に Q1〜Q30 として記録。代表27件はv0.2と同一のため省略せず以下に再掲)

- Kruppe, Oppermann, Sommer, Koch. "Extending LLVM for Lightweight SPMD Vectorization." CGO 2019. https://ieeexplore.ieee.org/document/8661165/
- Stojanov, Ofenbeck, Rompf, Püschel. "Abstracting Vector Architectures in Library Generators." ARRAY@PLDI 2014. https://dl.acm.org/doi/10.1145/2627373.2627376
- Amiri, Shahbahrami, Pohl, Juurlink. "Performance evaluation of implicit and explicit SIMDization." Microprocessors and Microsystems 63:158-168, 2018. https://www.sciencedirect.com/science/article/abs/pii/S0141933117304970
- Halli, Charles, Méhaut. "Performance comparison between Java and JNI for optimal implementation of computational micro-kernels." arXiv:1412.6765. https://arxiv.org/abs/1412.6765
- Rompf & Odersky. "Lightweight modular staging." CACM 55(6), 2012. https://dl.acm.org/doi/10.1145/2184319.2184345
- Pietrzyk et al. (TSLGen). arXiv:2407.18728. https://arxiv.org/abs/2407.18728
- Cai et al. "Fortifying the Seams Between C/C++ and Rust." ACM TOSEM 2026. https://dl.acm.org/doi/10.1145/3795532
- Stucki et al. "A Practical Unification of Multi-stage Programming and Macros." GPCE 2018. http://biboudis.github.io/papers/pcp-gpce18.pdf
- Shabalin. "Just-in-time performance without warm-up." EPFL thesis 2020. https://infoscience.epfl.ch/record/275338
- Wang et al. "Simple, portable and fast SIMD intrinsic programming." WPMVP 2014. https://dl.acm.org/doi/10.1145/2568058.2568059
- Martínez-Davies et al. "Code Rejuvenation." IJPP 2025.
- Lemire et al. "Mechanism to Mitigate AVX-Induced Frequency Reduction." arXiv:1901.04982. https://ar5iv.labs.arxiv.org/html/1901.04982 (Intel限定の知見。Zen 5 は固定低下なし)
- Scala Native 公式 sbt ドキュメント. https://scala-native.org/en/latest/user/sbt.html
- rust-lang/stdarch runtime CPU feature detection. https://deepwiki.com/rust-lang/stdarch/8-runtime-cpu-feature-detection
- C11 aligned_alloc / DR 460. https://www.open-std.org/
- Stucki. "Semantics-Preserving Inlining for Metaprogramming." Scala 2020. http://biboudis.github.io/papers/inlining-scala20.pdf
- sn-bindgen 公式. https://github.com/indoorvivants/sn-bindgen
- Dolbeau. "Theoretical Peak FLOPS per instruction set on modern Intel CPUs." http://dolbeau.name/dolbeau/publications/peak.pdf
- Porpodas et al. "Throttling Automatic Vectorization." PACT 2015. https://www.cl.cam.ac.uk/~tmj32/papers/docs/porpodas15-pact.pdf
- dyu/ffi-overhead. https://github.com/dyu/ffi-overhead
- AVX-512圧縮命令の実用例. arXiv:2508.19891. https://arxiv.org/html/2508.19891
- 関数マルチバージョニング: MaskRay blog https://maskray.me/blog/2023-02-05-function-multi-versioning と LLVM RFC https://discourse.llvm.org/t/rfc-compiler-driven-cpu-dispatch-for-x86-fauto-target-clones/92960
- Scala Native 0.5.x changelog. https://scala-native.org/en/latest/changelog/0.5.x/0.5.10.html
- Scala 3 macros/quotes 公式. https://docs.scala-lang.org/scala3/guides/macros/quotes.html
- Scala Native contrib compiler plugin ドキュメント (NIR=LLVM asmサブセット). https://scala-native.org/en/latest/contrib/compiler.html
- Intel AVX-512 Technology Guide. https://cdrdv2-public.intel.com/742407/742407_Intel_AVX-512_Permuting_Data_AVX_Registers_TG_Rev1p0.pdf
- generic_simd https://github.com/genericsimd/generic_simd、Shnatsel "State of SIMD in Rust 2026" https://shnatsel.github.io/state-of-simd-rust-2026/、P3287R3 https://www.open-std.org/jtc1/sc22/wg21/docs/papers/2025/p3287r3.pdf
