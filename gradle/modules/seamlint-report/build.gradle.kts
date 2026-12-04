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

// Pure-Kotlin SeamLint report, rule, and coverage data model
// (seamlint/SeamLintReport.kt), published without any Kotlin compiler
// dependency so callers and dashboards can consume SeamLintReport lightly.

plugins {
  alias(libs.plugins.kotlin.jvm)
  `java-library`
  `maven-publish`
}

description = "UI Verification Oracle: pure-Kotlin SeamLint report and metric model."

val src = rootDir.resolve("java/com/google/uiverification")
val testSrc = rootDir.resolve("javatests/com/google/uiverification")

sourceSets {
  main {
    kotlin {
      setSrcDirs(listOf(src))
      include("seamlint/SeamLintReport.kt")
    }
  }
  test {
    kotlin {
      setSrcDirs(listOf(testSrc))
      include("seamlint/SeamLintReportTest.kt")
    }
  }
}

dependencies {
  testImplementation(libs.junit)
  testImplementation(libs.truth)
}

publishing {
  publications {
    create<MavenPublication>("maven") {
      artifactId = "seamlint-report"
      from(components["java"])
    }
  }
}
