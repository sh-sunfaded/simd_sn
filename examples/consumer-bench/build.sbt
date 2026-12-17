// simd_sn を source dependency として取り込む利用側アプリ (最終性能検証、ADR-021)。
//
// simd_sn は RootProject(file("../..")) で取り込む。bindgen プラグインなど simd_sn 側の
// ビルド定義はそのビルド自身が持つので、このビルドに必要なのは Scala Native プラグインだけ。
//
// ADR-021: simd_sn を使う側 (Batch / Vec8f) もスカラ参照側 (素の Scala ループ) も同じ
// バイナリに入るので、下の nativeConfig が両方に同じように効く。値は simd_sn の build.sbt と同じ。
ThisBuild / scalaVersion := "3.3.6"

lazy val simdSn = RootProject(file("../.."))

lazy val app = (project in file("."))
  .enablePlugins(ScalaNativePlugin)
  .dependsOn(simdSn)
  .settings(
    name := "consumer-bench",
    nativeConfig ~= { _
      .withMode(scalanative.build.Mode.releaseFull)
      .withLTO(scalanative.build.LTO.thin)
      .withCompileOptions(Seq("-mavx2", "-mfma", "-ffp-contract=off", "-DNDEBUG"))
      .withLinkingOptions(Seq("-mavx2", "-mfma"))
    }
  )
