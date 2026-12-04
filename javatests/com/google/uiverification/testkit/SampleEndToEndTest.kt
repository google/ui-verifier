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

package com.google.uiverification.testkit

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.diff.DiffConfig
import com.google.uiverification.diff.EquivalenceMatcher
import com.google.uiverification.diff.EquivalenceMatcherMain
import com.google.uiverification.diff.Verdict
import com.google.uiverification.diff.VerifierConfigFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/**
 * The two steps of a migration check on the sample screen, through files: step 1 captures the
 * legacy app, step 2 captures the migrated app and compares the two directories with
 * [VerifierDiffTest] (and `EquivalenceMatcherMain`). A wrong migration fails the diff, and an embedded legacy
 * View fails the migration gate.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SampleEndToEndTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
  @get:Rule val folder = TemporaryFolder()

  @Test
  fun migrationMatchesUnderEveryStandardProfile() {
    val profiles = DisplayProfile.STANDARD
    // Step 1, before the migration.
    val legacy = capture(SampleActivity.LEGACY, profiles)
    // Step 2, after it: capture the migrated app, then compare the files.
    val migrated = capture(SampleActivity.MIGRATED, profiles)

    val diffTest = diffTest(legacy, migrated)
    val report = diffTest.compare()

    val summary = EquivalenceMatcher.summary(report)
    assertWithMessage(summary).that(report.overall).isEqualTo(Verdict.MATCHED)
    assertThat(report.screens.reports.keys).containsExactlyElementsIn(profiles)
    for (suite in report.traces.values) {
      assertWithMessage(summary).that(suite.reports.single().gateVerdict).isEqualTo(Verdict.MATCHED)
    }
    diffTest.diff()
    val code =
      EquivalenceMatcherMain.run(
        arrayOf("--legacy", legacy.path, "--migrated", migrated.path),
        PrintStream(ByteArrayOutputStream()),
        PrintStream(ByteArrayOutputStream()),
      )
    assertThat(code).isEqualTo(EquivalenceMatcherMain.EXIT_MATCHED)
  }

  @Test
  fun wrongTextFailsTheDiff() {
    val report =
      diffTest(capture(SampleActivity.LEGACY), capture(SampleActivity.WRONG_TEXT)).compare()

    val summary = EquivalenceMatcher.summary(report)
    assertWithMessage(summary).that(report.screens.verdict).isEqualTo(Verdict.MATCHED)
    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.UNMATCHED)
    assertWithMessage(summary).that(report.gateVerdict).isEqualTo(Verdict.MATCHED)
  }

  @Test
  fun embeddedLegacyViewFailsTheGateAtTheStep() {
    val diffTest = diffTest(capture(SampleActivity.LEGACY), capture(SampleActivity.EMBEDDED_VIEW))
    val report = diffTest.compare()

    val summary = EquivalenceMatcher.summary(report)
    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.MATCHED)
    assertWithMessage(summary).that(report.gateVerdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(summary).contains("not compose: embedded View [")
    assertThrows(AssertionError::class.java) { diffTest.diff() }
  }

  @Test
  fun legacyCapturedAsMigratedFailsTheGate() {
    val legacy = capture(SampleActivity.LEGACY)

    val report = diffTest(legacy, legacy).compare()

    assertThat(report.verdict).isEqualTo(Verdict.MATCHED)
    assertThat(report.gateVerdict).isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun strictCapturesCompareInStrictMode() {
    val legacy = capture(SampleActivity.LEGACY, strict = true)
    val migrated = capture(SampleActivity.MIGRATED, strict = true)
    val plain = capture(SampleActivity.MIGRATED)

    assertThat(diffTest(legacy, migrated, strict = true).compare().overall)
      .isEqualTo(Verdict.MATCHED)
    assertThat(diffTest(legacy, plain, strict = true).compare().overall)
      .isEqualTo(Verdict.UNVERIFIED)
  }

  @Test
  fun configurationFileDrivesTheDiffTest() {
    val legacy = capture(SampleActivity.LEGACY)
    val migrated = capture(SampleActivity.MIGRATED)
    // Relative paths are resolved against the directory of the file.
    val config = folder.newFile("verifier.config")
    config.writeText(
      """
      # The diff step, all from the file.
      ui_verification.legacy_dir = ${legacy.name}
      ui_verification.migrated_dir = ${migrated.name}
      ui_verification.report_file = out/report.txt
      ui_verification.html_file = out/page.html
      position_tolerance = 3px or 1dp
      """
        .trimIndent()
    )
    val names =
      listOf(DiffConfig.CONFIG_FILE_PROPERTY) +
        VerifierConfigFile.RunKey.entries.map { it.property }
    val saved = names.associateWith { System.getProperty(it) }
    System.setProperty(DiffConfig.CONFIG_FILE_PROPERTY, config.path)
    try {
      val report = object : VerifierDiffTest() {}.compare()

      assertWithMessage(EquivalenceMatcher.summary(report)).that(report.overall).isEqualTo(Verdict.MATCHED)
      assertThat(File(folder.root, "out/report.txt").readText())
        .contains("position_tolerance 3px or 1dp")
      assertThat(File(folder.root, "out/page.html").isFile).isTrue()
    } finally {
      for ((name, value) in saved) {
        if (value == null) System.clearProperty(name) else System.setProperty(name, value)
      }
    }
  }

  private var captured = 0

  /** Captures [variant] of the sample under [profiles] into a new directory. */
  private fun capture(
    variant: String,
    profiles: List<DisplayProfile> = listOf(DisplayProfile.PHONE_COMPACT),
    strict: Boolean = false,
  ): File {
    val dir = folder.newFolder("${variant}_${captured++}")
    val unused = VerifierCapture(rule).capture(SampleSeam(variant, profiles), dir, strict)
    return dir
  }

  private fun diffTest(legacy: File, migrated: File, strict: Boolean = false) =
    object : VerifierDiffTest() {
      override fun legacyDirectory() = legacy

      override fun migratedDirectory() = migrated

      override fun strict() = strict
    }
}
