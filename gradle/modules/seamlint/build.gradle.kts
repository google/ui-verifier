/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

// SeamLint (seamlint/): checks a VerifierSeam and the captures of its reference
// screen. Pure Kotlin on the JVM. It reads the seam source with the Kotlin
// compiler's parser, so it is a module of its own: nothing else depends on the
// compiler.

plugins {
  alias(libs.plugins.kotlin.jvm)
  `java-library`
  `maven-publish`
}

description = "UI Verification Oracle: SeamLint, which checks a seam and its reference captures."

val src = rootDir.resolve("java/com/google/uiverification")
val testSrc = rootDir.resolve("javatests/com/google/uiverification")

sourceSets {
  main {
    kotlin {
      setSrcDirs(listOf(src))
      include("seamlint/*.kt")
      exclude("seamlint/SeamLintReport.kt")
    }
  }
  test {
    kotlin {
      setSrcDirs(listOf(testSrc))
      include("seamlint/*.kt")
      exclude("seamlint/SeamLintReportTest.kt")
    }
  }
}

val compilerRuntime: Configuration = configurations.create("compilerRuntime")

dependencies {
  api(project(":core"))
  api(project(":seamlint-report"))
  // Kept out of the published Maven runtime POM so downstream classpaths are not polluted with
  // ~60 MB unshaded com.intellij.* classes; provided to the CLI JavaExec task and unit tests via
  // compilerRuntime / testImplementation.
  compileOnly(libs.kotlin.compiler)
  compilerRuntime(libs.kotlin.compiler)
  testImplementation(libs.kotlin.compiler)
  testImplementation(libs.junit)
  testImplementation(libs.truth)
}

tasks.register<JavaExec>("seamLint") {
  description = "Runs SeamLintMain; pass its arguments with --args."
  classpath = sourceSets["main"].runtimeClasspath + compilerRuntime
  mainClass.set("com.google.uiverification.seamlint.SeamLintMain")
  // Relative paths in --args name files of the directory Gradle was called from.
  workingDir = gradle.startParameter.currentDir
}

publishing {
  publications {
    create<MavenPublication>("maven") {
      artifactId = "seamlint"
      from(components["java"])
    }
  }
}
