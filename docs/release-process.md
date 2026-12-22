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
6. Maven Central へ公開する (ADR-022、下の節)

## Maven Central への公開

公開した版は削除も上書きもできない。先に `sbt publishLocal` の成果物を別プロジェクトから使って確認する。

前提:

- central.sonatype.com で namespace `io.github.sh-sunfaded` が Verified
- Central Portal の user token を環境変数 `SONATYPE_USERNAME` / `SONATYPE_PASSWORD` に設定
- 署名鍵 (RSA4096、fingerprint `1555 4174 6423 780E 6F43  8755 8F2E D7FE 32A6 6A72`) の公開鍵が keyserver.ubuntu.com にある
- 鍵のパスフレーズを環境変数 `PGP_PASSPHRASE` に設定 (コマンドラインに直接書かない)

```bash
sbt -batch publishSigned sonatypeBundleRelease
```

成果物名は Scala Native のため `simd_sn_native0.5_3` になる。

## ロールバック

- 問題が出たリリースはタグを削除し Release を非公開にして戻す
- 修正は新しいパッチバージョンで行う
