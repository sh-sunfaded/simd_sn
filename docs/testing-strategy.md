# simd_sn テスト戦略

実装 (T2以降) と並行してテストを整備する。CI (GitHub Actions) の sbt test 全緑が PR の必須条件。

## テストの層

1. C 単体テスト
   - src/main/resources/c/simd/ の各 wrapper 関数について、assert ベースのテストハーネスを用意する
   - 期待値は事前計算済みのゴールデン値 (add/sub/mul は正確一致、fma/dot は丸め誤差あり)
2. Scala DSL テスト (src/test/scala/simd/)
   - 各演算をスカラー参照実装と比較する (全レーン一致、浮動小数点は epsilon=1e-6 相対誤差または ULP換算)
   - プロパティテスト: 交換則 a.add(b) == b.add(a)、fma の定義 a.fma(b,c) == a*b+c の検証
   - 浮動小数点は非結合なので「結合法則テスト」は行わない (DSL は書いた順に展開される契約)
3. sn-bindgen 生成コードの検証
   - 生成バインディングが C ヘッダのシグネチャと一致するか (レーン数・型・関数名) をテストで検査
   - 根拠: bindgen 系ツールのバグ分析 (Cai et al. ACM TOSEM 2026) — 生成コードの正しさが主課題 (ADR-005)
4. アライメント契約テスト
   - loadUnaligned が非整列アドレスで正しく動くこと
   - load/store の整列契約 (Vec8=32B, Vec16=64B) が C 側アサートで守られること

## 既知の落とし穴

- hsum (dot の横方向総和) の加算順序は実装依存 — Intel AVX-512 TG を参照し、期待値は epsilon 比較で吸収する
- FMA は単独の丸めなので a*b+c とは微妙に異なる — テストは fma 単独の期待値で検証する
- releaseFull (-O3) の自動ベクトル化がテストコード自体に影響しないよう、参照実装は自動ベクトル化を抑制して書くか、結果比較のみを行う

## CI ゲート

- sbt test 全緑 (必須)
- ベンチマークは手動実行 (結果は bench/results/ に記録してコミット)
