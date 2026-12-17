# simd_sn テスト戦略 (v0.3: duet検証を反映)

実装 (T2以降) と並行してテストを整備する。CI (GitHub Actions) の sbt test 全緑が PR の必須条件。
判定基準は SPEC v0.3 §8 / ADR-020 で確定したものを使う (旧「相対 ε=1e-6 一律」は廃止)。

## テストの層

1. C 単体テスト
   - src/main/resources/c/simd/ の各 wrapper 関数について、assert ベースのテストハーネスを用意する
   - デバッグビルドでは assert が有効 (release では -DNDEBUG で消えるため、契約検査はバッチ API 入口で別途行う。ADR-017)
2. Scala DSL テスト (src/test/scala/simd/)
   - 各演算をスカラー参照実装と比較する。参照実装は fmaf を明示し、-ffp-contract=off でビルドする (ADR-015)
3. sn-bindgen 生成コードの検証 (ADR-005)
   - 生成バインディングが C ヘッダのシグネチャ・構造体レイアウトと一致するかをテストで検査
   - 根拠: bindgen 系ツールのバグ分析 (Cai et al. ACM TOSEM 2026)。sn-bindgen の Limitations ページは T2 前に読む
4. アライメント契約テスト
   - load (既定=非整列) が非整列アドレスで正しく動くこと (ADR-018)
   - loadAligned/storeAligned の整列契約 (Vec8=32B, Vec16=64B)。違反検出はデバッグ時の assert + バッチ入口の1回検査 (バッチ入口の検査は T8 時点で未実装。SPEC §4 参照)

## 判定基準 (ADR-020、duet実測に基づく)

- 要素ごとの演算 (add/sub/mul/fma/load/store): スカラー参照と **ビット一致**。duet実測 M-bitexact で約419万レーン全ビット一致を確認済みの水準
- dot: 高精度参照 (double または long double) に対し、n に応じた絶対上限 `(n/16+5)·u·Σ|ab|` で判定 (u = 2^-24)。または ADR-013 の固定縮約順のスカラー参照とビット一致で判定。固定の相対 ε (旧 1e-6) は使わない。n が大きいと正しい実装でも相対誤差が伸びるため (duet実測 M-epsilon/M-bound)
- 打ち消しを含む入力 (正負混在の一様乱数) を必ずテストに入れる。打ち消しで相対誤差が膨らむ (duet実測: n=64 でも旧1e-6基準が 3/100 落ちる)
- 浮動小数点は非結合なので「結合法則テスト」は行わない。書いた順に展開されるのは要素演算のみ (dot は ADR-013)

## サニタイザとツールチェーン

- ASan/UBSan 下でもテストを回す (生成コードの未定義動作は値一致では見えない。Crustify の事例で213件のUBバグ)
- LLVM / Scala Native / sn-bindgen のバージョンを CI で固定し、その組み合わせで差分テストを回す (T8 時点: clang は CI で未固定。SPEC §4 既知の差)

## 既知の落とし穴

- hsum (dot の横方向総和) の加算順序は実装依存 — ADR-013 で固定の木として仕様化済み
- FMA は単独丸めなので a*b+c と微妙に異なる — fma は fmaf 参照とビット一致で検証
- releaseFull (-O3) の自動ベクトル化がテストコード自体を変える可能性 — 参照実装は -ffp-contract=off + 結果比較のみで吸収

## CI ゲート

- sbt test 全緑 (必須)。ツールチェーン version は .github/workflows/ci.yml で固定
- ベンチマークは手動実行 (結果は bench/results/ に記録してコミット)
