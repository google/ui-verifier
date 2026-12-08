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
import org.gradle.plugins.signing.SigningExtension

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

  // Every published artifact carries what Maven Central requires: a POM with
  // the project, license, developers, and source control; a sources jar (set
  // per module kind below); a javadoc jar; and, when a signing key is given,
  // a PGP signature of each file. See docs/gradle.md, "Publishing".
  plugins.withId("maven-publish") {
    // The API documentation is the KDoc in the sources jar and the documents
    // under docs/, so the javadoc jar that Maven Central asks for only points
    // there.
    val javadocJar =
      tasks.register<Jar>("emptyJavadocJar") {
        description = "Builds the javadoc jar that Maven Central requires."
        archiveClassifier.set("javadoc")
        from(rootProject.file("README.md"))
      }
    extensions.configure<PublishingExtension> {
      publications.withType<MavenPublication>().configureEach {
        artifact(javadocJar)
        pom {
          name.set("UI Verification Oracle: ${project.name}")
          description.set(provider { project.description })
          url.set("https://github.com/google/ui-verifier")
          licenses {
            license {
              name.set("The Apache License, Version 2.0")
              url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
            }
          }
          developers {
            developer {
              id.set("google")
              name.set("UI Verifier Authors")
              organization.set("Google LLC")
              organizationUrl.set("https://github.com/google/ui-verifier")
            }
          }
          scm {
            url.set("https://github.com/google/ui-verifier")
            connection.set("scm:git:https://github.com/google/ui-verifier.git")
            developerConnection.set("scm:git:ssh://git@github.com/google/ui-verifier.git")
          }
        }
      }
      // A local Maven repository that a release uploads to Maven Central as
      // one bundle (.github/workflows/release.yml).
      repositories {
        maven {
          name = "staging"
          url = uri(rootProject.layout.buildDirectory.dir("staging-deploy"))
        }
      }
    }
    // Signs only when a key is given (in a release), so that
    // publishToMavenLocal works without one.
    val signingKey = providers.environmentVariable("SIGNING_KEY").orNull
    if (!signingKey.isNullOrEmpty()) {
      apply(plugin = "signing")
      extensions.configure<SigningExtension> {
        useInMemoryPgpKeys(signingKey, providers.environmentVariable("SIGNING_PASSWORD").orNull)
        sign(extensions.getByType<PublishingExtension>().publications)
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
