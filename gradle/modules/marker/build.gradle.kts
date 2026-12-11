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

// Modifier.verifierSkip and View.verifierSkip (marker/). Production apps
// depend on this artifact only; it does not depend on the oracle. Its test is
// in :capture, which it needs.

import com.android.build.api.variant.HasHostTestsBuilder
import com.android.build.api.variant.HostTestBuilder
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.kotlin.compose)
  `maven-publish`
}

description = "UI Verification Oracle: Modifier.verifierSkip and View.verifierSkip for app code."

val src = rootDir.resolve("java/com/google/uiverification/marker")

android {
  namespace = "com.google.uiverification.marker"
  // Apps depend on the marker from production code: a low minSdk, and a
  // compileSdk that apps on compileSdk 35 can build with (the AAR asks apps
  // for at least its own compileSdk). Compose 1.12+ requires compileSdk 37+,
  // so only downgrade when building against Compose < 1.12; newer overrides
  // inherit compileSdk 37.2 from the root build.
  val (composeMajor, composeMinor) =
    libs.versions.compose.get().split('.', '-').take(2).map(String::toInt)
  if (composeMajor < 1 || (composeMajor == 1 && composeMinor < 12)) {
    compileSdk = libs.versions.markerCompileSdk.get().toInt()
  }
  defaultConfig { minSdk = libs.versions.markerComposeMinSdk.get().toInt() }
  sourceSets {
    // No manifest.srcFile: the manifest of the Bazel build only sets the
    // package, which the namespace above gives the Gradle build.
    getByName("main") { kotlin.directories.add(src.path) }
  }
}

// The marker has no unit tests of its own (its test is in :capture). Without
// the unit test variant, its compileSdk is not checked against the newer
// Compose that a test classpath may resolve.
androidComponents {
  beforeVariants { variant ->
    (variant as HasHostTestsBuilder).hostTests[HostTestBuilder.UNIT_TEST_TYPE]?.enable = false
  }
}

// Skip.kt and ViewVerifierSkip.kt are published as :marker-skip and
// :marker-view, which :marker re-exports as API dependencies.
tasks.withType<KotlinCompile>().configureEach { exclude("Skip.kt", "ViewVerifierSkip.kt") }

tasks
  .withType<Jar>()
  .matching { it.name == "sourceReleaseJar" }
  .configureEach { exclude("Skip.kt", "ViewVerifierSkip.kt") }

dependencies {
  api(project(":marker-skip"))
  api(project(":marker-view"))
  api(libs.compose.ui)
}

afterEvaluate {
  publishing {
    publications {
      create<MavenPublication>("release") {
        artifactId = "marker"
        from(components["release"])
      }
    }
  }
}
