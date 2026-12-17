import bindgen.plugin.BindgenMode
import bindgen.interface.Binding

ThisBuild / scalaVersion := "3.3.6"

lazy val root = (project in file("."))
  .enablePlugins(ScalaNativePlugin, BindgenPlugin)
  .settings(
    name := "simd_sn",
    version := "0.1.0-SNAPSHOT",
    // T3: sn-bindgen manual mode – generated sources are checked in.
    bindgenMode := BindgenMode.Manual(
      (Compile / sourceDirectory).value / "scala" / "simd" / "gen",
      (Compile / resourceDirectory).value / "scala-native" / "simd" / "generated"
    ),
    bindgenBindings := Seq(
      Binding(
        (Compile / resourceDirectory).value / "scala-native" / "simd" / "avx2.h",
        "simd.gen"
      )
        .addCImport("avx2.h")
        .withClangFlags(
          Seq("-I" + ((Compile / resourceDirectory).value / "scala-native" / "simd").toString)
        ),
      Binding(
        (Compile / resourceDirectory).value / "scala-native" / "simd" / "common.h",
        "simd.gen.common"
      )
        .addCImport("common.h")
        .withClangFlags(
          Seq("-I" + ((Compile / resourceDirectory).value / "scala-native" / "simd").toString)
        ),
      Binding(
        (Compile / resourceDirectory).value / "scala-native" / "simd" / "sse.h",
        "simd.gen.sse"
      )
        .addCImport("sse.h")
        .withClangFlags(
          Seq("-I" + ((Compile / resourceDirectory).value / "scala-native" / "simd").toString)
        ),
      Binding(
        (Compile / resourceDirectory).value / "scala-native" / "simd" / "avx512.h",
        "simd.gen.avx512"
      )
        .addCImport("avx512.h")
        .withClangFlags(
          Seq(
            "-I" + ((Compile / resourceDirectory).value / "scala-native" / "simd").toString,
            "-mavx512f",
            "-mavx512vl"
          )
        )
    ),
    // v0.3 (duet検証 反映、ADR-014/015/017):
    // - -mavx2 -mfma は C intrinsics のコンパイルに必要なので compileOptions へ (linkingOptions だけでは不可、duet実測 M-build)
    // - -ffp-contract=off: mul+add が勝手に fma に縮約されないように (ADR-015)
    // - LTO thin: @extern 呼び出しを C 側までインライン化する (ADR-014)
    // - release では -DNDEBUG で C の assert を消す。契約検査はバッチ API 入口で行う (ADR-017)
    // T3: verification tests for sn-bindgen-generated bindings.
    libraryDependencies += "org.scalameta" %%% "munit" % "1.3.4" % Test,
    nativeConfig ~= { _
      .withMode(scalanative.build.Mode.releaseFull)
      .withLTO(scalanative.build.LTO.thin)
      // -mavx512f -mavx512vl for Vec16f (SPEC §4 / T5).
      // SSE intrinsics compile fine under -mavx2 so no extra flag needed for Vec4f.
      .withCompileOptions(Seq("-mavx2", "-mfma", "-mavx512f", "-mavx512vl", "-ffp-contract=off", "-DNDEBUG"))
      .withLinkingOptions(Seq("-mavx2", "-mfma", "-mavx512f", "-mavx512vl"))
    }
  )
