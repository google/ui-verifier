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

import com.google.uiverification.aspect.CaptureFiles
import com.google.uiverification.aspect.Comparison
import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.aspect.ProfileCaptures
import com.google.uiverification.diff.DiffConfig
import com.google.uiverification.diff.EquivalenceMatcher
import com.google.uiverification.diff.EquivalenceReport
import com.google.uiverification.diff.ReportText
import com.google.uiverification.diff.ScreenshotReport
import com.google.uiverification.diff.Verdict
import com.google.uiverification.diff.VerifierConfigFile
import java.io.File
import java.util.logging.Logger
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The diff step of a migration check: a JVM test that compares the capture files of the legacy app
 * ([legacyDirectory]) with those of the migrated app ([migratedDirectory]), both written by a
 * [VerifierCaptureTest], and fails unless the screens, the traces, and the migration gate all pass
 * ([EquivalenceMatcher]). It needs neither app; `EquivalenceMatcherMain` does the same from a
 * command line.
 *
 * ```
 * @RunWith(JUnit4::class)
 * class ArticleDiffTest : VerifierDiffTest()
 * ```
 *
 * run with `--jvmopt=-Dui_verification.legacy_dir=<dir>
 * --jvmopt=-Dui_verification.migrated_dir=<dir>`. Every option can also come from the configuration
 * file named by `-Dui.verifier.config=<file>` ([VerifierConfigFile], docs/config.md).
 */
abstract class VerifierDiffTest {

  /** The captures of the legacy app: the system property [LEGACY_DIRECTORY_PROPERTY]. */
  open fun legacyDirectory(): File = File(property(LEGACY_DIRECTORY_PROPERTY))

  /** The captures of the migrated app: the system property [MIGRATED_DIRECTORY_PROPERTY]. */
  open fun migratedDirectory(): File = File(property(MIGRATED_DIRECTORY_PROPERTY))

  /**
   * Whether to compare in strict mode: the system property `ui_verification.strict` is `true` (
   * [VerifierCaptureTest.STRICT_PROPERTY]). The captures must then be strict too.
   */
  open fun strict(): Boolean = System.getProperty(VerifierCaptureTest.STRICT_PROPERTY) == "true"

  /** Whether the other windows of the migrated screens decide the gate; by default they do not. */
  open fun gateWindows(): Boolean = false

  /** The tolerances: by default from the `ui.verifier.*` system properties ([DiffConfig.load]). */
  open fun config(): DiffConfig = DiffConfig.load(System.getProperties())

  /**
   * Where to write the report too, or `null` for nowhere: the system property
   * [REPORT_FILE_PROPERTY]. The compact summary at the top of the report names this file for the
   * lines that it leaves out.
   */
  open fun reportFile(): File? =
    System.getProperty(REPORT_FILE_PROPERTY)?.takeIf { it.isNotEmpty() }?.let(::File)

  /**
   * Where to write the screenshots of both sides side by side as an HTML page ([ScreenshotReport],
   * docs/screenshots.md), or `null` for nowhere: the system property [HTML_FILE_PROPERTY]. The page
   * shows screenshots only when both captures took them (`ui_verification.screenshots`); it decides
   * nothing.
   */
  open fun htmlFile(): File? =
    System.getProperty(HTML_FILE_PROPERTY)?.takeIf { it.isNotEmpty() }?.let(::File)

  /**
   * How capture directory paths appear in the HTML report header (`absolute`, `relative`, or
   * `hide`): the system property [HTML_PATHS_PROPERTY], defaulting to
   * [ScreenshotReport.PathDisplay.RELATIVE].
   */
  open fun htmlPaths(): ScreenshotReport.PathDisplay {
    val raw =
      System.getProperty(HTML_PATHS_PROPERTY)?.takeIf { it.isNotEmpty() }
        ?: return ScreenshotReport.PathDisplay.RELATIVE
    return requireNotNull(ScreenshotReport.PathDisplay.parse(raw)) {
      "$HTML_PATHS_PROPERTY must be absolute, relative, or hide: '$raw'"
    }
  }

  /**
   * Compares the two directories, prints the report ([EquivalenceMatcher.summary]: the compact
   * summary, then the full report), writes it to [reportFile] and the screenshot page to [htmlFile]
   * when they are set, and returns it.
   */
  fun compare(): EquivalenceReport {
    // The configuration file sets the options that the methods below read.
    VerifierConfigFile.install()
    val legacy = legacyDirectory()
    val migrated = migratedDirectory()
    val report = EquivalenceMatcher.match(legacy, migrated, config(), strict(), gateWindows())
    val file = reportFile()
    val text = EquivalenceMatcher.summary(report, file?.path)
    file?.absoluteFile?.parentFile?.mkdirs()
    file?.writeText(text + "\n")
    logger.info(text)
    htmlFile()?.let { page ->
      val legacyCaptures = CaptureFiles.read(legacy)
      val migratedCaptures = CaptureFiles.read(migrated)
      val labels =
        if (isComposeToCompose(legacyCaptures) && isComposeToCompose(migratedCaptures)) {
          Pair("base", "fixed")
        } else {
          Pair("legacy", "migrated")
        }
      page.absoluteFile.parentFile?.mkdirs()
      page.writeText(
        ScreenshotReport.html(
          report,
          legacyCaptures,
          migratedCaptures,
          legacy,
          migrated,
          page,
          labels,
          htmlPaths(),
        )
      )
      logger.info("screenshot page: ${page.path}")
    }
    return report
  }

  @Test
  fun diff() {
    val report = compare()
    assertEquals(ReportText.compact(report, reportFile()?.path), Verdict.MATCHED, report.overall)
  }

  private fun property(name: String): String =
    checkNotNull(System.getProperty(name)) { "Set -D$name=<dir>" }

  private fun isComposeToCompose(captures: Map<DisplayProfile, ProfileCaptures>): Boolean =
    captures.values.any { profile ->
      profile.screen.comparison == Comparison.COMPOSE_TO_COMPOSE ||
        profile.traces.any { trace ->
          trace.initial.comparison == Comparison.COMPOSE_TO_COMPOSE ||
            trace.steps.any { it.settled?.comparison == Comparison.COMPOSE_TO_COMPOSE }
        }
    }

  companion object {
    private val logger = Logger.getLogger(VerifierDiffTest::class.java.name)

    /** The system property that names the directory of the legacy captures. */
    const val LEGACY_DIRECTORY_PROPERTY = "ui_verification.legacy_dir"

    /** The system property that names the directory of the migrated captures. */
    const val MIGRATED_DIRECTORY_PROPERTY = "ui_verification.migrated_dir"

    /** The system property that names a file to write the report to, as well as printing it. */
    const val REPORT_FILE_PROPERTY = "ui_verification.report_file"

    /** The system property that names an HTML file for the screenshots of both sides. */
    const val HTML_FILE_PROPERTY = "ui_verification.html_file"
    const val HTML_PATHS_PROPERTY = "ui_verification.html_paths"
  }
}
