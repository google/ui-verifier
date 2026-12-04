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

// The categories a declared exclusion skips (marker/Skip.kt). Pure Kotlin, so
// that the JVM-only :core and the Android :marker can share it.

plugins {
  alias(libs.plugins.kotlin.jvm)
  `java-library`
  `maven-publish`
}

description = "UI Verification Oracle: the categories that a declared exclusion skips."

sourceSets {
  main {
    kotlin {
      setSrcDirs(listOf(rootDir.resolve("java/com/google/uiverification/marker")))
      include("Skip.kt")
    }
  }
}

publishing {
  publications {
    create<MavenPublication>("maven") {
      artifactId = "marker-skip"
      from(components["java"])
    }
  }
}
