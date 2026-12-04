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

import com.android.build.api.dsl.LibraryExtension
import com.android.build.api.variant.HasHostTestsBuilder
import com.android.build.api.variant.HostTestBuilder
import com.android.build.api.variant.LibraryAndroidComponentsExtension
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension
import org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile

plugins {
  alias(libs.plugins.android.library) apply false
  alias(libs.plugins.kotlin.jvm) apply false
  alias(libs.plugins.kotlin.compose) apply false
}

val catalog = versionCatalogs.named("libs")

fun catalogInt(name: String): Int = catalog.findVersion(name).get().requiredVersion.toInt()

subprojects {
  group = property("GROUP") as String
  version = property("VERSION_NAME") as String

  // The options of the oracle given on the Gradle command line
  // (-Dui_verification.<name> for the run options, -Dui.verifier.<name> for the
  // diff options and the configuration file) reach every test and tool JVM
  // that Gradle starts, which do not get the system properties of Gradle.
  val oracleProperties =
    providers.systemPropertiesPrefixedBy("ui_verification.").get() +
      providers.systemPropertiesPrefixedBy("ui.verifier.").get()
  tasks.withType<Test>().configureEach { systemProperties(oracleProperties) }
  tasks.withType<JavaExec>().configureEach { systemProperties(oracleProperties) }

  // The POM of every published artifact names the project and its license.
  plugins.withId("maven-publish") {
    extensions.configure<PublishingExtension> {
      publications.withType<MavenPublication>().configureEach {
        pom {
          name.set("UI Verification Oracle: ${project.name}")
          description.set(provider { project.description })
          licenses {
            license {
              name.set("The Apache License, Version 2.0")
              url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
            }
          }
        }
      }
    }
  }

  plugins.withId("org.jetbrains.kotlin.jvm") {
    extensions.configure<KotlinJvmProjectExtension> { jvmToolchain(17) }
    extensions.configure<JavaPluginExtension> { withSourcesJar() }
  }

  // The settings that all Android library modules share.
  plugins.withId("com.android.library") {
    extensions.configure<LibraryExtension> {
      compileSdk {
        version =
          release(catalogInt("compileSdk")) { minorApiLevel = catalogInt("compileSdkMinor") }
      }
      defaultConfig { minSdk = catalogInt("minSdk") }
      compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
      }
      testOptions {
        // As manifest_values in the BUILD files of javatests/.
        targetSdk = catalogInt("testTargetSdk")
        unitTests.isIncludeAndroidResources = true
      }
      publishing { singleVariant("release") { withSourcesJar() } }
    }
    // The Kotlin classes target Java 17 as the Java classes do (compileOptions
    // above).
    tasks.withType<KotlinJvmCompile>().configureEach {
      compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        freeCompilerArgs.add("-Xjdk-release=17")
      }
    }
    // Robolectric runs as in this repository's Bazel build, where the tests pass:
    // - with native graphics, which its test targets make the default
    //   (Robolectric defaults to legacy graphics, whose fake text measurement
    //   and drawing the text capture cannot be tested on);
    // - every test class in a JVM of its own, as each test target of Bazel.
    // These settings are on every Test task, so that the tasks a module adds
    // for a subset of its unit tests (as :capture does) have them too.
    val requestedForks =
      providers.systemProperty("ui_verification.parallel_forks").orNull?.toIntOrNull()
    tasks.withType<Test>().configureEach {
      systemProperty("robolectric.graphicsMode", "NATIVE")
      forkEvery = 1
      maxParallelForks =
        (requestedForks ?: (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4))
          .coerceAtLeast(1)
      maxHeapSize = "4g"
      // Where Bazel tests write files; the test kit writes its captures there.
      environment(
        "TEST_UNDECLARED_OUTPUTS_DIR",
        layout.buildDirectory.dir("test-outputs/$name").get().asFile.path,
      )
    }
    // The unit tests run on the debug variant only, which has the test
    // resources.
    extensions.configure<LibraryAndroidComponentsExtension> {
      beforeVariants(selector().withBuildType("release")) { variant ->
        (variant as HasHostTestsBuilder).hostTests[HostTestBuilder.UNIT_TEST_TYPE]?.enable = false
      }
    }
  }
}
