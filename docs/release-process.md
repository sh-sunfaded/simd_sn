# simd_sn リリース手順

## バージョニング

- SemVer を採用する。v0.1.0 = 2a (DSL + C wrapper + sn-bindgen) が動く最初の版
- 0.x 期間中の破壊的変更はマイナーバージョンで行い、CHANGELOG.md に必ず明記する
- CHANGELOG.md は Keep a Changelog 形式 (Added/Changed/Fixed/Removed)

## リリース手順

1. CI (sbt test) が全緑であることを確認
2. ベンチマーク (bench/) を実機で回し、結果を bench/results/ にコミット
3. SPEC.md / README.md / CHANGELOG.md の整合を確認 (バージョン表記、API一覧、手順)
4. 機密語 grep (秘密鍵・トークン・内部情報が混入していないか)
5. タグ vX.Y.Z を付与し、GitHub Releases でリリースノートを公開 (当面はソース一式を添付)
6. v0.2 以降で Maven Central publish を検討 (ADR-010)

## ロールバック

- 問題が出たリリースはタグを削除し Release を非公開にして戻す
- 修正は新しいパッチバージョンで行う
