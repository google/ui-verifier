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

// View.verifierSkip (marker/ViewVerifierSkip.kt), without any Compose
// dependency, so pure-View modules at minSdk 21 can depend on it directly.

import com.android.build.api.variant.HasHostTestsBuilder
import com.android.build.api.variant.HostTestBuilder
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
  alias(libs.plugins.android.library)
  `maven-publish`
}

description = "UI Verification Oracle: View.verifierSkip for Android View modules (minSdk 21)."

val src = rootDir.resolve("java/com/google/uiverification/marker")

android {
  namespace = "com.google.uiverification.marker.view"
  compileSdk = libs.versions.markerCompileSdk.get().toInt()
  defaultConfig { minSdk = libs.versions.markerMinSdk.get().toInt() }
  sourceSets {
    getByName("main") { kotlin.directories.add(src.path) }
  }
}

androidComponents {
  beforeVariants { variant ->
    (variant as HasHostTestsBuilder).hostTests[HostTestBuilder.UNIT_TEST_TYPE]?.enable = false
  }
}

tasks.withType<KotlinCompile>().configureEach { exclude("Skip.kt", "VerifierSkip.kt") }

tasks
  .withType<Jar>()
  .matching { it.name == "sourceReleaseJar" }
  .configureEach { exclude("Skip.kt", "VerifierSkip.kt") }

dependencies {
  api(project(":marker-skip"))
}

afterEvaluate {
  publishing {
    publications {
      create<MavenPublication>("release") {
        artifactId = "marker-view"
        from(components["release"])
      }
    }
  }
}
