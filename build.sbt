ThisBuild / scalaVersion := "3.3.6"

lazy val root = (project in file("."))
  .enablePlugins(ScalaNativePlugin)
  .settings(
    name := "simd_sn"
    version := "0.1.0-SNAPSHOT"
    // releaseFull = -O3 (LLVM自動ベクトル化も効く) を既定にし、
    // 明示SIMD側は -mavx2 -mfma をリンク時に付与する (AVX-512はオプトイン)
    nativeConfig ~= { _
      .withMode(scalanative.build.Mode.releaseFull)
      .withLinkingOptions(Seq("-mavx2", "-mfma"))
    }
  )
