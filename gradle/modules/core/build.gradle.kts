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

// The aspect schema and the diff (aspect/ and diff/). Pure Kotlin; runs on the
// JVM without Android. EquivalenceMatcherMain compares two capture directories.

plugins {
  alias(libs.plugins.kotlin.jvm)
  `java-library`
  `maven-publish`
}

description = "UI Verification Oracle: the aspect schema and the diff, on the JVM without Android."

val src = rootDir.resolve("java/com/google/uiverification")
val testSrc = rootDir.resolve("javatests/com/google/uiverification")

sourceSets {
  main {
    kotlin {
      setSrcDirs(listOf(src))
      include("aspect/*.kt", "diff/*.kt")
    }
  }
  test {
    kotlin {
      setSrcDirs(listOf(testSrc))
      include(
        "aspect/*.kt",
        "diff/*.kt",
        "testing/RepoFiles.kt",
        "testing/TestCaptureConditions.kt",
      )
    }
  }
}

dependencies {
  api(project(":marker-skip"))
  api(libs.kotlinx.serialization.json)
  compileOnly(libs.error.prone.annotations)
  testImplementation(libs.junit)
  testImplementation(libs.truth)
}

// The tests that read files of this repository (RepoFiles) find them under
// this directory.
tasks.test { systemProperty("uiverifier.repo_root", rootDir.absolutePath) }

tasks.register<JavaExec>("equivalenceMatcher") {
  description = "Runs EquivalenceMatcherMain; pass its arguments with --args."
  classpath = sourceSets["main"].runtimeClasspath
  mainClass.set("com.google.uiverification.diff.EquivalenceMatcherMain")
  // Relative paths in --args name files of the directory Gradle was called from.
  workingDir = gradle.startParameter.currentDir
}

tasks.register<JavaExec>("legacyReplays") {
  description = "Writes nondeterminism.json from two legacy replays; pass arguments with --args."
  classpath = sourceSets["main"].runtimeClasspath
  mainClass.set("com.google.uiverification.diff.LegacyReplays")
  // Relative paths in --args name files of the directory Gradle was called from.
  workingDir = gradle.startParameter.currentDir
}

tasks.register<JavaExec>("mergeCaptures") {
  description = "Merges sharded captures; pass arguments with --args."
  classpath = sourceSets["main"].runtimeClasspath
  mainClass.set("com.google.uiverification.aspect.CaptureFiles")
  // Relative paths in --args name files of the directory Gradle was called from.
  workingDir = gradle.startParameter.currentDir
}

publishing {
  publications {
    create<MavenPublication>("maven") {
      artifactId = "core"
      from(components["java"])
    }
  }
}
