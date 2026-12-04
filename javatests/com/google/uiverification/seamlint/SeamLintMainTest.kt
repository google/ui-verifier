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

package com.google.uiverification.seamlint

import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.CaptureConditions
import com.google.uiverification.aspect.CaptureFiles
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.aspect.ProbedState
import com.google.uiverification.aspect.ProfileCaptures
import com.google.uiverification.aspect.ScreenState
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.nio.charset.StandardCharsets
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Checks [SeamLintMain]: arguments, the printed report, the JSON file, and the exit codes. */
@RunWith(JUnit4::class)
class SeamLintMainTest {

  @get:Rule val folder = TemporaryFolder()

  private val dir: File
    get() = folder.root

  private val out = ByteArrayOutputStream()
  private val err = ByteArrayOutputStream()

  @Test
  fun aCleanSeamPasses() {
    val seam = file("CleanSeam.kt", CLEAN_SEAM)

    assertThat(run("--seam", seam)).isEqualTo(SeamLintMain.EXIT_PASS)
    assertThat(out.toString().trim().lines().last())
      .isEqualTo("seam lint: PASS (0 errors, 0 warnings, 0 notes)")
  }

  @Test
  fun anErrorFailsAndTheJsonListsItWithTheMetrics() {
    val seam = file("Seam.kt", CLEAN_SEAM.replace("idleMainLooper()", "idleMainLooper(1000)"))
    val json = File(dir, "report.json")

    val exit = run("--seam", seam, "--data-storage", "room, prefs", "--json", json.path)

    assertThat(exit).isEqualTo(SeamLintMain.EXIT_FAIL)
    assertThat(out.toString()).contains("ERROR S2 symmetric idling (line 5)")
    val text = json.readText()
    assertThat(text).contains("\"passed\":false")
    assertThat(text).contains("\"rule\":\"S2\"")
    assertThat(text).contains("\"hookLines\":{\"seed\":1,\"awaitIdle\":3,\"stateProbe\":1}")
  }

  @Test
  fun theTaskDeclarationsReachTheRules() {
    val seam =
      file(
        "Seam.kt",
        CLEAN_SEAM.replace("NotesDb.titles().map { Fact(\"note\", it) }", "emptyList()"),
      )

    assertThat(run("--seam", seam)).isEqualTo(SeamLintMain.EXIT_PASS)
    assertThat(run("--seam", seam, "--data-storage", "room")).isEqualTo(SeamLintMain.EXIT_FAIL)
  }

  @Test
  fun screenSourcesAreReadByFileName() {
    val seam =
      file(
        "Seam.kt",
        CLEAN_SEAM.replace("NotesDb.titles().map { Fact(\"note\", it) }", "emptyList()"),
      )
    val activity = file("NotesActivity.kt", "fun save() { prefs.edit().clear().apply() }")

    assertThat(run("--seam", seam, "--screen-source", activity)).isEqualTo(SeamLintMain.EXIT_FAIL)
    assertThat(out.toString()).contains("line 1 of NotesActivity.kt")
  }

  @Test
  fun screenSourcesWithTheSameFileNameAreAllRead() {
    val seam =
      file(
        "Seam.kt",
        CLEAN_SEAM.replace("NotesDb.titles().map { Fact(\"note\", it) }", "emptyList()"),
      )
    val clean = File(File(dir, "legacy").apply { mkdirs() }, "NotesActivity.kt")
    clean.writeText("fun show() {}")
    val writing = File(File(dir, "ui").apply { mkdirs() }, "NotesActivity.kt")
    writing.writeText("fun save() { prefs.edit().clear().apply() }")

    val exit = run("--seam", seam, "--screen-source", writing.path, "--screen-source", clean.path)

    assertThat(exit).isEqualTo(SeamLintMain.EXIT_FAIL)
    assertThat(out.toString()).contains("line 1 of ${writing.path}")
  }

  @Test
  fun referenceCapturesAreChecked() {
    val empty = captures("empty")

    assertThat(run("--reference", empty, "--reference-again", empty, "--profiles", "compact"))
      .isEqualTo(SeamLintMain.EXIT_FAIL)
    assertThat(out.toString()).contains("ERROR R2 non-vacuous seed (profile compact)")
  }

  @Test
  fun wrongArgumentsAreAUsageError() {
    assertUsageError()
    assertUsageError("--seam")
    assertUsageError("--bogus")
    assertThat(run("--seam", File(dir, "missing.kt").path)).isEqualTo(SeamLintMain.EXIT_USAGE)
    assertThat(err.toString(StandardCharsets.UTF_8)).contains("No file")
    assertUsageError("--reference-again", dir.path, "--seam", file("Seam.kt", CLEAN_SEAM))
    val empty = captures("empty")
    assertUsageError("--reference", empty, "--reference-again", empty, "--accessibility", "loud")
    assertUsageError("--reference", empty, "--test-selectors", "loud")
    // The diff flags configure the Ref == Ref diff, so they need --reference-again.
    assertUsageError("--reference", empty, "--strict")
    assertUsageError("--reference", empty, "--accessibility", "strict")
    assertUsageError("--reference", empty, "--test-selectors", "strict")
  }

  @Test
  fun lowCoverageOfTheScreenSourcesIsAWarningInTheTextAndTheJson() {
    val lcov = file("coverage.dat", LCOV)
    val json = File(dir, "coverage.json")

    val exit =
      run(
        "--coverage",
        lcov,
        "--screen-source",
        "app/src/main/java/com/example/NotesActivity.kt",
        "--json",
        json.path,
      )

    assertThat(exit).isEqualTo(SeamLintMain.EXIT_PASS)
    val lines = out.toString().trim().lines()
    assertThat(lines.first())
      .isEqualTo("coverage: 1/4 lines (25%), 1/2 branches (50%) across 1 file")
    assertThat(lines[1]).startsWith("WARN R2 non-vacuous seed: the reference capture ran 1/4 lines")
    assertThat(lines[1]).contains("below the recommended 50% of lines")
    assertThat(lines[2])
      .isEqualTo(
        "    com/example/NotesActivity.kt: 1/4 lines (25%), 1/2 branches (50%); " +
          "uncovered lines 11-13"
      )
    val text = json.readText()
    assertThat(text)
      .contains(
        "\"coverage\":{\"coveredLines\":1,\"totalLines\":4,\"coveredBranches\":1," +
          "\"totalBranches\":2,\"files\":[{\"path\":\"com/example/NotesActivity.kt\"," +
          "\"coveredLines\":1,\"totalLines\":4,\"coveredBranches\":1,\"totalBranches\":2," +
          "\"uncoveredLines\":[11,12,13]}]}"
      )
    assertThat(text).contains("\"severity\":\"WARN\"")
  }

  @Test
  fun theMinimumCoverageIsConfigurable() {
    val lcov = file("coverage.dat", LCOV)

    assertThat(run("--coverage", lcov, "--min-coverage", "20")).isEqualTo(SeamLintMain.EXIT_PASS)
    assertThat(out.toString()).contains("INFO R2 non-vacuous seed")
    assertThat(out.toString()).contains("at least the recommended 20% of lines")
    assertThat(out.toString()).doesNotContain("WARN")
  }

  @Test
  fun wrongCoverageArgumentsAreAUsageError() {
    val lcov = file("coverage.dat", LCOV)

    assertThat(run("--coverage")).isEqualTo(SeamLintMain.EXIT_USAGE)
    assertThat(run("--coverage", lcov, "--min-coverage")).isEqualTo(SeamLintMain.EXIT_USAGE)
    assertThat(run("--coverage", lcov, "--min-coverage", "101")).isEqualTo(SeamLintMain.EXIT_USAGE)
    assertThat(run("--coverage", lcov, "--min-coverage", "-1")).isEqualTo(SeamLintMain.EXIT_USAGE)
    assertThat(run("--coverage", lcov, "--min-coverage", "50.5")).isEqualTo(SeamLintMain.EXIT_USAGE)
    assertThat(run("--seam", file("Seam.kt", CLEAN_SEAM), "--min-coverage", "50"))
      .isEqualTo(SeamLintMain.EXIT_USAGE)
    assertThat(err.toString()).contains("--min-coverage needs --coverage")
    assertThat(run("--coverage", File(dir, "missing.dat").path)).isEqualTo(SeamLintMain.EXIT_USAGE)
    assertThat(run("--coverage", file("bad.json", "{}"))).isEqualTo(SeamLintMain.EXIT_USAGE)
  }

  /**
   * A file that cannot be written is a usage error, never a lint failure (exit 1); unreadable
   * reference captures are an error finding of their rule.
   */
  @Test
  fun anUnwritableJsonFileIsAUsageErrorAndBrokenCapturesFail() {
    val seam = file("Seam.kt", CLEAN_SEAM)
    assertThat(run("--seam", seam, "--json", dir.path)).isEqualTo(SeamLintMain.EXIT_USAGE)
    assertThat(err.toString(StandardCharsets.UTF_8)).contains("cannot write")

    val broken = captures("broken")
    File(broken, "compact/screen.json").writeText("{")
    assertThat(run("--reference", broken)).isEqualTo(SeamLintMain.EXIT_FAIL)
    assertThat(out.toString()).contains("the reference captures cannot be read")
  }

  private fun assertUsageError(vararg args: String) {
    assertThat(run(*args)).isEqualTo(SeamLintMain.EXIT_USAGE)
    assertThat(err.toString(StandardCharsets.UTF_8)).contains(SeamLintMain.USAGE)
  }

  private fun run(vararg args: String): Int {
    out.reset()
    err.reset()
    return SeamLintMain.run(
      arrayOf(*args),
      PrintStream(out, true, StandardCharsets.UTF_8),
      PrintStream(err, true, StandardCharsets.UTF_8),
    )
  }

  private fun file(name: String, text: String): String {
    val file = File(dir, name)
    file.writeText(text)
    return file.path
  }

  /** A capture directory named [name] of one profile whose screen shows nothing. */
  private fun captures(name: String): String {
    val sideDir = File(dir, name)
    val state = ScreenState(emptyList())
    val conditions = CaptureConditions(360, 640, 1f, CaptureConditions.LayoutDirection.LTR, false)
    val screen = CaptureResult(2f, conditions, state, ProbedState(state, emptyList(), null, true))
    CaptureFiles.write(
      sideDir,
      DisplayProfile("compact", 360, 640, "xhdpi"),
      ProfileCaptures(screen),
    )
    return sideDir.path
  }

  private companion object {
    val CLEAN_SEAM =
      """
      class NotesSeam : VerifierSeam() {
        override fun seed() = NotesDb.reset()

        override fun awaitIdle() {
          ShadowLooper.idleMainLooper()
        }

        override fun stateProbe(): List<Fact> = NotesDb.titles().map { Fact("note", it) }
      }
      """
        .trimIndent()

    /** An LCOV file of two source files; one of the four lines of `NotesActivity.kt` ran. */
    val LCOV =
      """
      SF:com/example/NotesActivity.kt
      DA:10,1
      DA:11,0
      DA:12,0
      DA:13,0
      BRDA:10,0,0,1
      BRDA:10,0,1,0
      end_of_record
      SF:com/example/NotesStore.kt
      DA:1,1
      end_of_record
      """
        .trimIndent()
  }
}
