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

// The capture of View and Compose screens (capture/, with view/, material/,
// and compose/), and the Robolectric tests of the capture, of the marker, and
// of the diff end to end.

import com.android.build.api.variant.HasHostTests
import com.android.build.api.variant.HostTestBuilder
import java.util.SortedMap
import java.util.SortedSet
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.kotlin.compose)
  `maven-publish`
}

description = "UI Verification Oracle: the capture of View and Compose screens."

val src = rootDir.resolve("java/com/google/uiverification")
val testSrc = rootDir.resolve("javatests/com/google/uiverification")
val testDirs =
  listOf("capture", "endtoend", "marker", "testing").map { testSrc.resolve(it) } +
    src.resolve("testkit/touchmode")

/**
 * The source of LayoutNodeBridgeCompat that this build leaves out. Each of its two sources calls
 * the internal members of Compose UI that one range of Compose versions has, and the build compiles
 * the one for the Compose version it is compiled against (docs/gradle.md, "Members that only newer
 * Compose versions have").
 */
val composeCompatExclude: String = run {
  val (major, minor) = libs.versions.compose.get().split('.', '-').take(2).map(String::toInt)
  if (major > 1 || (major == 1 && minor >= 13)) {
    "compose/before_compose_1_13/**"
  } else {
    "compose/LayoutNodeBridgeCompat.kt"
  }
}

android {
  namespace = "com.google.uiverification.capture"
  sourceSets {
    getByName("main") { kotlin.directories.add(src.resolve("capture").path) }
    // The test drawables go to the debug variant, which the unit tests use and
    // which is not published. capture/res has all the drawables of endtoend/res
    // and view/material/res.
    getByName("debug") { res.directories.add(testSrc.resolve("capture/res").path) }
    getByName("test") {
      for (dir in testDirs) {
        kotlin.directories.add(dir.path)
      }
    }
  }
}

// The Coil and Glide adapters and their tests are in :capture-coil and
// :capture-glide, so neither the classes nor the sources jar of :capture has
// them.
tasks.withType<KotlinCompile>().configureEach {
  exclude("coil/**", "glide/**", composeCompatExclude)
}

tasks
  .withType<Jar>()
  .matching { it.name == "sourceReleaseJar" }
  .configureEach { exclude("coil/**", "glide/**", composeCompatExclude) }

/**
 * Writes an R class for each test package other than the namespace, with the resources that its
 * tests use, as Bazel does for the custom_package of each test. The fields refer to the R class of
 * the namespace.
 */
abstract class TestRClasses : DefaultTask() {
  @get:InputFiles abstract val sources: ConfigurableFileCollection
  @get:Input abstract val namespace: Property<String>
  @get:OutputDirectory abstract val outputDir: DirectoryProperty

  @TaskAction
  fun write() {
    val ref = Regex("""(?<![\w.])R\.(\w+)\.(\w+)""")
    val used = sortedMapOf<String, SortedMap<String, SortedSet<String>>>()
    for (file in sources.asFileTree.matching { include("**/*.kt") }) {
      val text = file.readText()
      val pkg =
        Regex("""^package ([\w.]+)""", RegexOption.MULTILINE).find(text)?.groupValues?.get(1)
      if (pkg == null || pkg == namespace.get()) continue
      for (match in ref.findAll(text)) {
        val (type, name) = match.destructured
        val types = used.getOrPut(pkg) { sortedMapOf() }
        val names = types.getOrPut(type) { sortedSetOf() }
        names.add(name)
      }
    }
    val out = outputDir.get().asFile
    out.deleteRecursively()
    for ((pkg, types) in used) {
      val body = buildString {
        appendLine("package $pkg;")
        appendLine("public final class R {")
        for ((type, names) in types) {
          appendLine("  public static final class $type {")
          for (name in names) {
            appendLine("    public static final int $name = ${namespace.get()}.R.$type.$name;")
          }
          appendLine("  }")
        }
        appendLine("}")
      }
      val file = out.resolve(pkg.replace('.', '/') + "/R.java")
      file.parentFile.mkdirs()
      file.writeText(body)
    }
  }
}

val testRClasses =
  tasks.register<TestRClasses>("generateTestRClasses") {
    sources.from(testDirs)
    namespace.set(android.namespace)
    outputDir.set(layout.buildDirectory.dir("generated/testRClasses"))
  }

androidComponents {
  onVariants { variant ->
    val unitTest = (variant as HasHostTests).hostTests[HostTestBuilder.UNIT_TEST_TYPE]
    unitTest?.sources?.java?.addGeneratedSourceDirectory(testRClasses, TestRClasses::outputDir)
  }
}

// The tests whose Bazel targets set -Drobolectric.windowManager.useRequestedSize=true in
// jvm_flags (javatests/com/google/uiverification/*/BUILD). Keep in sync with those targets.
val requestedSizeTests =
  listOf(
      "capture.ActionExecutorTest",
      "endtoend.GestureAnchorEndToEndTest",
      "endtoend.MotionEndToEndTest",
      "endtoend.TextInputLayoutLargeScaleExperimentTest",
      "endtoend.TouchModeFocusTest",
      "endtoend.TraceEndToEndTest",
      "endtoend.TraceFieldIconEndToEndTest",
      "endtoend.TraceGateEndToEndTest",
      "endtoend.TraceImeEndToEndTest",
      "endtoend.TraceListAndTextEndToEndTest",
      "endtoend.TraceOverlayEndToEndTest",
      "endtoend.TraceWindowFocusEndToEndTest",
    )
    .map { "com.google.uiverification.$it" }

// The diagnostic experiments whose Bazel targets are tagged manual, so that `bazel test` of the
// repository does not run them: they print their findings and assert little. `gradle test` does
// not run them either; testDebugUnitTestManual does. Keep in sync with those targets.
val manualTests =
  listOf(
      "CollectionExperimentMdpiTest",
      "CollectionExperimentTest",
      "CollectionExperimentXxhdpiTest",
      "ContentDescriptionExperimentMdpiTest",
      "ContentDescriptionExperimentTest",
      "ContentDescriptionExperimentXxhdpiTest",
      "ScopingExperimentMdpiTest",
      "ScopingExperimentTest",
      "ScopingExperimentXxhdpiTest",
      "StrictAccessibilityExperimentTest",
      "ToggleStateExperimentMdpiTest",
      "ToggleStateExperimentTest",
      "ToggleStateExperimentXxhdpiTest",
    )
    .map { "com.google.uiverification.endtoend.$it" }

afterEvaluate {
  val unitTest = tasks.named<Test>("testDebugUnitTest")
  unitTest.configure {
    filter {
      for (name in requestedSizeTests + manualTests) {
        excludeTestsMatching(name)
      }
    }
  }
  // Each task runs some of the tests of testDebugUnitTest. The settings that every Test task
  // shares (heap, forks, graphics mode, forwarded system properties) are in the root
  // build.gradle.kts.
  fun registerSubset(taskName: String, about: String, tests: List<String>) =
    tasks.register<Test>(taskName) {
      description = about
      testClassesDirs = unitTest.get().testClassesDirs
      classpath = unitTest.get().classpath
      filter {
        for (name in tests) {
          includeTestsMatching(name)
        }
      }
    }
  val requestedSize =
    registerSubset(
      "testDebugUnitTestRequestedSize",
      "Runs the unit tests that need the requested window size.",
      requestedSizeTests,
    )
  requestedSize.configure { systemProperty("robolectric.windowManager.useRequestedSize", "true") }
  registerSubset(
    "testDebugUnitTestManual",
    "Runs the diagnostic experiments that the Bazel build tags manual.",
    manualTests,
  )
  tasks.named("test") { dependsOn(requestedSize) }
}

dependencies {
  api(project(":core"))
  api(project(":marker"))
  api(libs.compose.runtime)
  api(libs.compose.ui)
  // AppExceptions.coroutineHandler is a CoroutineExceptionHandler.
  api(libs.kotlinx.coroutines.core)
  implementation(libs.compose.ui.geometry)
  implementation(libs.compose.ui.graphics)
  implementation(libs.compose.ui.text)
  implementation(libs.compose.ui.unit)
  implementation(libs.material)

  testImplementation(libs.androidx.activity)
  testImplementation(libs.androidx.activity.compose)
  testImplementation(libs.androidx.appcompat)
  testImplementation(libs.androidx.camera.view)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.recyclerview)
  testImplementation(libs.androidx.swiperefreshlayout)
  testImplementation(libs.androidx.test.ext.junit)
  testImplementation(libs.androidx.viewpager2)
  testImplementation(libs.coil.compose)
  testImplementation(libs.coil.test)
  testImplementation(libs.compose.animation)
  testImplementation(libs.compose.animation.core)
  testImplementation(libs.compose.foundation)
  testImplementation(libs.compose.foundation.layout)
  testImplementation(libs.compose.material)
  testImplementation(libs.compose.material.icons.core)
  testImplementation(libs.compose.material3)
  testImplementation(libs.compose.ui.test)
  testImplementation(libs.compose.ui.test.junit4)
  testImplementation(libs.compose.ui.test.manifest)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.android)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  testImplementation(libs.truth)
}

afterEvaluate {
  publishing {
    publications {
      create<MavenPublication>("release") {
        artifactId = "capture"
        from(components["release"])
      }
    }
  }
}
