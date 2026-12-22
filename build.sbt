import bindgen.plugin.BindgenMode
import bindgen.interface.Binding

ThisBuild / scalaVersion := "3.3.6"

// T11 (ADR-022): Maven Central (Sonatype Central Portal) publish settings.
// Credentials are never stored in the repository: sbt-sonatype reads
// SONATYPE_USERNAME / SONATYPE_PASSWORD, sbt-pgp reads PGP_PASSPHRASE.
ThisBuild / organization := "io.github.sh-sunfaded"
ThisBuild / versionScheme := Some("early-semver")
ThisBuild / description := "SIMD (AVX2+FMA) for Scala Native through a Scala DSL over C intrinsics"
ThisBuild / homepage := Some(url("https://github.com/sh-sunfaded/simd_sn"))
ThisBuild / licenses := Seq("LGPL-3.0-only" -> url("https://www.gnu.org/licenses/lgpl-3.0.html"))
ThisBuild / scmInfo := Some(
  ScmInfo(
    url("https://github.com/sh-sunfaded/simd_sn"),
    "scm:git:https://github.com/sh-sunfaded/simd_sn.git",
    "scm:git:git@github.com:sh-sunfaded/simd_sn.git"
  )
)
ThisBuild / developers := List(
  Developer("sh-sunfaded", "sh-sunfaded", "", url("https://github.com/sh-sunfaded"))
)
ThisBuild / sonatypeCredentialHost := xerial.sbt.Sonatype.sonatypeCentralHost

lazy val root = (project in file("."))
  .enablePlugins(ScalaNativePlugin, BindgenPlugin)
  .settings(
    name := "simd_sn",
    version := "0.1.0",
    publishMavenStyle := true,
    publishTo := sonatypePublishToBundle.value,
    pomIncludeRepository := { _ => false },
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
      // SPEC §6: AVX2+FMA is the baseline; AVX-512 is opt-in via target attributes
      .withCompileOptions(Seq("-mavx2", "-mfma", "-ffp-contract=off", "-DNDEBUG"))
      .withLinkingOptions(Seq("-mavx2", "-mfma"))
    }
  )

// T7: ベンチマーク (bench/)。3水準 (スカラー参照 / per-Vec DSL / バッチAPI) を
// 同一バイナリで計測する。nativeConfig は root の値をそのまま使い、ここでは上書きしない
// (ADR-021: 両側に同じ compileOptions・同じ LTO モード・同じツールチェーン)。
lazy val bench = (project in file("bench"))
  .enablePlugins(ScalaNativePlugin)
  .dependsOn(root)
  .settings(
    name := "simd_sn-bench",
    publish / skip := true,
    nativeConfig := (root / nativeConfig).value
  )
