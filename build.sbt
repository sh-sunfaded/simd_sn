ThisBuild / scalaVersion := "3.3.6"

lazy val root = (project in file("."))
  .enablePlugins(ScalaNativePlugin)
  .settings(
    name := "simd_sn",
    version := "0.1.0-SNAPSHOT",
    // v0.3 (duet検証 反映、ADR-014/015/017):
    // - -mavx2 -mfma は C intrinsics のコンパイルに必要なので compileOptions へ (linkingOptions だけでは不可、duet実測 M-build)
    // - -ffp-contract=off: mul+add が勝手に fma に縮約されないように (ADR-015)
    // - LTO thin: @extern 呼び出しを C 側までインライン化する (ADR-014)
    // - release では -DNDEBUG で C の assert を消す。契約検査はバッチ API 入口で行う (ADR-017)
    nativeConfig ~= { _
      .withMode(scalanative.build.Mode.releaseFull)
      .withLTO(scalanative.build.LTO.thin)
      .withCompileOptions(Seq("-mavx2", "-mfma", "-ffp-contract=off", "-DNDEBUG"))
      .withLinkingOptions(Seq("-mavx2", "-mfma"))
    }
  )
