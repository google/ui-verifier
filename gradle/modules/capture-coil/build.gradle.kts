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

// Names the source of the images that Coil loads (capture/coil/). Separate
// from :capture so that apps without Coil do not depend on it.

plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.kotlin.compose)
  `maven-publish`
}

description = "UI Verification Oracle: names the source of the images that Coil loads."

val src = rootDir.resolve("java/com/google/uiverification/capture/coil")
val testSrc = rootDir.resolve("javatests/com/google/uiverification/capture/coil")
// The helpers shared by the Robolectric tests (TestMainLooper, RedInk).
val testingSrc = rootDir.resolve("javatests/com/google/uiverification/testing")

android {
  namespace = "com.google.uiverification.capture.coil"
  sourceSets {
    getByName("main") { kotlin.directories.add(src.path) }
    // The test resources go to the debug variant, which the unit tests use and
    // which is not published.
    getByName("debug") { res.directories.add(testSrc.resolve("res").path) }
    getByName("test") {
      kotlin.directories.add(testSrc.path)
      kotlin.directories.add(testingSrc.path)
    }
  }
}

dependencies {
  api(project(":capture"))
  implementation(libs.coil.core)
  implementation(libs.coil.compose.core)

  testImplementation(libs.androidx.activity)
  testImplementation(libs.androidx.test.ext.junit)
  testImplementation(libs.coil.compose)
  testImplementation(libs.coil.test)
  testImplementation(libs.compose.foundation)
  testImplementation(libs.compose.foundation.layout)
  testImplementation(libs.compose.ui.test.junit4)
  testImplementation(libs.compose.ui.test.manifest)
  testImplementation(libs.junit)
  testImplementation(libs.robolectric)
  testImplementation(libs.truth)
}

afterEvaluate {
  publishing {
    publications {
      create<MavenPublication>("release") {
        artifactId = "capture-coil"
        from(components["release"])
      }
    }
  }
}
