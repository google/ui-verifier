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

// Gradle build of the UI Verification Oracle, for projects that build with
// Gradle. Bazel ignores this file. See docs/gradle.md.

pluginManagement {
  repositories {
    google()
    mavenCentral()
    gradlePluginPortal()
  }
}

dependencyResolutionManagement {
  repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
  repositories {
    google()
    mavenCentral()
  }
  versionCatalogs {
    create("libs") {
      val composeOverride = providers.gradleProperty("ui_verification.compose_version").orNull
      if (!composeOverride.isNullOrBlank()) version("compose", composeOverride)
      val m3Override = providers.gradleProperty("ui_verification.compose_material3_version").orNull
      if (!m3Override.isNullOrBlank()) version("composeMaterial3", m3Override)
    }
  }
}

rootProject.name = "ui-verification-oracle"

// The sources stay in java/ and javatests/; each module only has a build file
// under gradle/modules/.
for (module in
  listOf(
    "marker-skip",
    "marker-view",
    "marker",
    "core",
    "seamlint-report",
    "seamlint",
    "capture",
    "capture-coil",
    "capture-glide",
    "testkit",
    "testkit-glide",
  )) {
  include(":$module")
  project(":$module").projectDir = file("gradle/modules/$module")
}
