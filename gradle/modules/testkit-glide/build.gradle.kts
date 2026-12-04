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

// Lets a seam's awaitIdle wait for the images that Glide loads
// (testkit/glide/). Separate from :testkit so that apps without Glide do not
// depend on it. See docs/test_kit.md.

plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.kotlin.compose)
  `maven-publish`
}

description = "UI Verification Oracle: lets a seam wait for the images that Glide loads."

val src = rootDir.resolve("java/com/google/uiverification/testkit/glide")
val testSrc = rootDir.resolve("javatests/com/google/uiverification/testkit/glide")

android {
  namespace = "com.google.uiverification.testkit.glide"
  sourceSets {
    getByName("main") { kotlin.directories.add(src.path) }
    // The test manifest declares the test activities. It goes to the debug
    // variant, which the unit tests use and which is not published.
    getByName("debug") { manifest.srcFile(testSrc.resolve("AndroidManifest.xml")) }
    getByName("test") { kotlin.directories.add(testSrc.path) }
  }
  testOptions {
    unitTests.all { it.systemProperty("robolectric.windowManager.useRequestedSize", "true") }
  }
}

dependencies {
  api(libs.glide)
  implementation(libs.robolectric)
  // The tests have composables, so the module applies the Compose compiler,
  // which needs the runtime on every classpath it compiles, and which marks
  // the classes of the module with the runtime's @StabilityInferred.
  implementation(libs.compose.runtime)

  testImplementation(project(":testkit"))
  testImplementation(libs.androidx.test.ext.junit)
  testImplementation(libs.compose.foundation)
  testImplementation(libs.compose.foundation.layout)
  testImplementation(libs.compose.ui.test.manifest)
  testImplementation(libs.glide.compose)
  testImplementation(libs.truth)
}

afterEvaluate {
  publishing {
    publications {
      create<MavenPublication>("release") {
        artifactId = "testkit-glide"
        from(components["release"])
      }
    }
  }
}
