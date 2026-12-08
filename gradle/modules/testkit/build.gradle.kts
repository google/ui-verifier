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

// The test kit (testkit/): the seam, the capture test base, and the diff test
// base that a project's Robolectric tests extend. See docs/test_kit.md.

import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.kotlin.compose)
  `maven-publish`
}

description = "UI Verification Oracle: the seam and the test bases that Robolectric tests extend."

val src = rootDir.resolve("java/com/google/uiverification/testkit")
val testSrc = rootDir.resolve("javatests/com/google/uiverification/testkit")

android {
  namespace = "com.google.uiverification.testkit"
  sourceSets {
    getByName("main") { kotlin.directories.add(src.path) }
    // The test manifest declares SampleActivity. It goes to the debug variant,
    // which the unit tests use and which is not published.
    getByName("debug") { manifest.srcFile(testSrc.resolve("AndroidManifest.xml")) }
    getByName("test") { kotlin.directories.add(testSrc.path) }
  }
  testOptions {
    unitTests.all { it.systemProperty("robolectric.windowManager.useRequestedSize", "true") }
  }
}

// The Glide idling helper and its test are in :testkit-glide, so neither the
// classes nor the sources jar of :testkit has them.
tasks.withType<KotlinCompile>().configureEach { exclude("glide/**") }

tasks
  .withType<Jar>()
  .matching { it.name == "sourceReleaseJar" }
  .configureEach { exclude("glide/**") }

// The tests whose Bazel targets do not set
// -Drobolectric.windowManager.useRequestedSize=true in jvm_flags
// (javatests/com/google/uiverification/testkit/BUILD); every other test of the
// module runs with it. Keep in sync with those targets.
val defaultSizeTests =
  listOf(
      "AutoTraceGenerationTest",
      "GestureProbesTest",
      "ParallelExploreTest",
      "ReflectionAllowlistTest",
      "RefusingProxyTest",
      "SuggestedTraceCheckTest",
    )
    .map { "com.google.uiverification.testkit.$it" }

afterEvaluate {
  val unitTest = tasks.named<Test>("testDebugUnitTest")
  unitTest.configure {
    filter {
      for (name in defaultSizeTests) {
        excludeTestsMatching(name)
      }
      // Capture tests nested in VerifierCaptureFilesTest are fixtures that it
      // only constructs: they inherit @Test capture() but have no Robolectric
      // runner. Bazel runs only the test_class of each target; Gradle would run
      // every class with a @Test method.
      excludeTestsMatching("com.google.uiverification.testkit.VerifierCaptureFilesTest$*")
    }
  }
  // Not a unit test task of the variant, so unitTests.all above does not apply.
  // The settings that every Test task shares are in the root build.gradle.kts.
  val defaultSize =
    tasks.register<Test>("testDebugUnitTestDefaultSize") {
      description = "Runs the unit tests that do not use the requested window size."
      testClassesDirs = unitTest.get().testClassesDirs
      classpath = unitTest.get().classpath
      filter {
        for (name in defaultSizeTests) {
          includeTestsMatching(name)
        }
      }
    }
  tasks.named("test") { dependsOn(defaultSize) }
}

dependencies {
  api(project(":capture"))
  api(libs.androidx.activity)
  api(libs.compose.ui.test)
  api(libs.compose.ui.test.junit4)
  api(libs.junit)
  api(libs.robolectric)
  implementation(libs.material)

  testImplementation(libs.androidx.test.ext.junit)
  testImplementation(libs.compose.foundation)
  testImplementation(libs.compose.foundation.layout)
  testImplementation(libs.compose.material3)
  testImplementation(libs.compose.ui.test.manifest)
  testImplementation(libs.truth)
}

afterEvaluate {
  publishing {
    publications {
      create<MavenPublication>("release") {
        artifactId = "testkit"
        from(components["release"])
      }
    }
  }
}
