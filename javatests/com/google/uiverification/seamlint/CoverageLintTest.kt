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
import java.io.File
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Checks the coverage part of R2 ([CoverageLint]): reading reports, scoping, and the threshold. */
@RunWith(JUnit4::class)
class CoverageLintTest {

  @get:Rule val folder = TemporaryFolder()

  private val dir: File
    get() = folder.root

  // Reading JaCoCo XML reports.

  @Test
  fun aJacocoReportIsReadByLineWithoutLoadingItsDtd() {
    val files = CoverageLint.parse(jacoco(JACOCO_DOCTYPE, NOTES_ACTIVITY_LINES))

    assertThat(files)
      .containsExactly(
        FileCoverage(
          NOTES_ACTIVITY,
          coveredLines = 2,
          totalLines = 3,
          coveredBranches = 3,
          totalBranches = 4,
          uncoveredLines = listOf(11),
        )
      )
  }

  @Test
  fun aJacocoDtdOnTheNetworkIsNotFetched() {
    val doctype =
      "<!DOCTYPE report PUBLIC \"-//JACOCO//DTD Report 1.1//EN\" " +
        "\"http://unreachable.invalid/report.dtd\">"

    val files = CoverageLint.parse(jacoco(doctype, NOTES_ACTIVITY_LINES))

    assertThat(files.single().coveredLines).isEqualTo(2)
  }

  @Test
  fun anExternalEntityIsNotRead() {
    val secret = File(dir, "secret.txt")
    secret.writeText(SECRET)
    val doctype = """<!DOCTYPE report [<!ENTITY xxe SYSTEM "${secret.toURI()}">]>"""
    val report =
      """
      <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
      $doctype
      <report name="notes"><package name="com/example">
        <sourcefile name="A.kt"><line nr="1" mi="0" ci="1" mb="0" cb="0"/></sourcefile>
      </package><group name="&xxe;"/></report>
      """
        .trimIndent()

    val thrown = assertThrows(IllegalArgumentException::class.java) { CoverageLint.parse(report) }

    assertThat(thrown).hasMessageThat().doesNotContain(SECRET)
  }

  @Test
  fun jacocoCountersCountAFileWithoutLines() {
    val files =
      CoverageLint.parse(
        jacoco(
          JACOCO_DOCTYPE,
          """
          <counter type="INSTRUCTION" missed="40" covered="60"/>
          <counter type="LINE" missed="6" covered="4"/>
          <counter type="BRANCH" missed="1" covered="3"/>
          """,
        )
      )

    assertThat(files)
      .containsExactly(FileCoverage(NOTES_ACTIVITY, 4, 10, 3, 4, uncoveredLines = emptyList()))
  }

  @Test
  fun jacocoGroupsAndTheDefaultPackageAreRead() {
    val report =
      """
      <report name="all">
        <group name="app"><package name="">
          <sourcefile name="Main.kt"><line nr="3" mi="1" ci="0" mb="0" cb="0"/></sourcefile>
        </package></group>
      </report>
      """
        .trimIndent()

    val files = CoverageLint.parse(report)

    assertThat(files).containsExactly(FileCoverage("Main.kt", 0, 1, 0, 0, listOf(3)))
  }

  @Test
  fun aMalformedJacocoReportIsAnArgumentError() {
    assertThrows(IllegalArgumentException::class.java) { CoverageLint.parse("<report><package>") }
    assertThrows(IllegalArgumentException::class.java) {
      CoverageLint.parse(jacoco(JACOCO_DOCTYPE, """<line nr="x" mi="0" ci="1"/>"""))
    }
  }

  // Reading LCOV files.

  @Test
  fun anLcovFileIsReadByLineAndBranch() {
    val files =
      CoverageLint.parse(
        """
        TN:
        SF:app/src/main/java/com/example/notes/NotesActivity.kt
        FN:10,onCreate
        DA:10,4
        DA:11,0
        DA:12,1
        DA:13,0
        BRDA:12,0,0,1
        BRDA:12,0,1,0
        BRDA:13,0,0,-
        LF:4
        LH:2
        end_of_record
        SF:app/src/main/java/com/example/notes/NotesStore.kt
        DA:5,1
        end_of_record
        """
          .trimIndent()
      )

    assertThat(files)
      .containsExactly(
        FileCoverage(
          "app/src/main/java/com/example/notes/NotesActivity.kt",
          2,
          4,
          1,
          3,
          listOf(11, 13),
        ),
        FileCoverage("app/src/main/java/com/example/notes/NotesStore.kt", 1, 1, 0, 0, emptyList()),
      )
      .inOrder()
  }

  @Test
  fun lcovSummaryCountsCountARecordWithoutLines() {
    val files = CoverageLint.parse("SF:./Store.kt\nLF:8\nLH:2\nBRF:4\nBRH:1\nend_of_record\n")

    assertThat(files).containsExactly(FileCoverage("Store.kt", 2, 8, 1, 4, emptyList()))
  }

  @Test
  fun reportsOfOneFileMergeLineByLine() {
    val first = file("first.dat", "SF:A.kt\nDA:1,1\nDA:2,0\nBRDA:2,0,0,0\nend_of_record\n")
    val second = file("second.dat", "SF:A.kt\nDA:1,0\nDA:2,3\nBRDA:2,0,0,1\nend_of_record\n")

    val files = CoverageLint.read(listOf(first, second))

    assertThat(files).containsExactly(FileCoverage("A.kt", 2, 2, 1, 1, emptyList()))
  }

  @Test
  fun anEmptyLcovFileListsNoFiles() {
    assertThat(CoverageLint.parse("")).isEmpty()
  }

  @Test
  fun aFileOfAnotherFormatOrABadCountIsAnArgumentError() {
    assertThrows(IllegalArgumentException::class.java) { CoverageLint.parse("{\"lines\": 3}") }
    assertThrows(IllegalArgumentException::class.java) {
      CoverageLint.parse("SF:A.kt\nDA:1,many\nend_of_record\n")
    }
    assertThrows(IllegalArgumentException::class.java) {
      CoverageLint.read(listOf(File(dir, "missing.dat")))
    }
  }

  @Test
  fun anXmlReportThatIsNotJacocoIsAnArgumentError() {
    val cobertura =
      """<?xml version="1.0"?><coverage line-rate="0.5"><packages><package name="a">""" +
        "</package></packages></coverage>"

    val e = assertThrows(IllegalArgumentException::class.java) { CoverageLint.parse(cobertura) }
    assertThat(e).hasMessageThat().contains("not a JaCoCo report (root <coverage>)")
  }

  @Test
  fun anLcovCountTooLargeOrASummaryAboveItsTotalIsAnArgumentError() {
    assertThrows(IllegalArgumentException::class.java) {
      CoverageLint.parse("SF:A.kt\nDA:3000000000,1\nend_of_record\n")
    }
    assertThrows(IllegalArgumentException::class.java) {
      CoverageLint.parse("SF:A.kt\nLF:2\nLH:3\nend_of_record\n")
    }
    assertThrows(IllegalArgumentException::class.java) {
      CoverageLint.parse("SF:A.kt\nBRF:2\nBRH:3\nend_of_record\n")
    }
  }

  // Scoping to the screen sources.

  @Test
  fun aScreenSourcePathPicksTheFileOfItsPackage() {
    val report = CoverageLint.check(SAME_NAMES, listOf("/ws/app/src/main/java/com/a/Foo.kt"))

    val coverage = checkNotNull(report.coverage) { "No coverage in the report" }
    assertThat(coverage.files.map { it.path }).containsExactly("com/a/Foo.kt")
    assertThat(coverage.coveredLines).isEqualTo(9)
    assertThat(coverage.totalLines).isEqualTo(10)
  }

  @Test
  fun aScreenSourcePathOfAnotherPackageMatchesNoFile() {
    val report = CoverageLint.check(SAME_NAMES, listOf("com/c/Foo.kt"))

    assertThat(checkNotNull(report.coverage) { "No coverage in the report" }.files).isEmpty()
    assertThat(report.findings.map { it.message })
      .contains("the screen source com/c/Foo.kt is not in the coverage report")
  }

  @Test
  fun aScreenSourceFileNameMatchesEveryFileOfThatNameWithANote() {
    val report = CoverageLint.check(SAME_NAMES, listOf("Foo.kt"))

    val coverage = checkNotNull(report.coverage) { "No coverage in the report" }
    assertThat(coverage.files.map { it.path }).containsExactly("com/a/Foo.kt", "com/b/Foo.kt")
    assertThat(report.findings.map { it.message })
      .contains(
        "the screen source Foo.kt matches 2 files of the coverage report, which all count: " +
          "com/a/Foo.kt, com/b/Foo.kt"
      )
  }

  @Test
  fun aScreenSourceThatTheReportLacksIsANote() {
    val report = CoverageLint.check(SAME_NAMES, listOf("com/a/Bar.kt", "NotesView.kt"))

    assertThat(checkNotNull(report.coverage) { "No coverage in the report" }.files.map { it.path })
      .containsExactly("com/a/Bar.kt")
    val missing = report.findings.single { it.message.contains("NotesView.kt") }
    assertThat(missing.severity).isEqualTo(Severity.INFO)
    assertThat(missing.message)
      .isEqualTo("the screen source NotesView.kt is not in the coverage report")
  }

  @Test
  fun withoutScreenSourcesEveryFileCounts() {
    val report = CoverageLint.check(SAME_NAMES, emptyList())

    val coverage = checkNotNull(report.coverage) { "No coverage in the report" }
    assertThat(coverage.files).hasSize(3)
    assertThat(coverage.summary()).isEqualTo("19/40 lines (47%), 3/8 branches (37%) across 3 files")
  }

  // The threshold.

  @Test
  fun coverageBelowTheMinimumIsAWarningThatNamesTheLeastCoveredFiles() {
    val findings = CoverageLint.check(SAME_NAMES, emptyList(), minCoverage = 50).findings

    val warning = findings.single()
    assertThat(warning.rule).isEqualTo(SeamRule.R2)
    assertThat(warning.severity).isEqualTo(Severity.WARN)
    assertThat(warning.message)
      .isEqualTo(
        "the reference capture ran 19/40 lines (47%), 3/8 branches (37%) across 3 files of the " +
          "coverage report, below the recommended 50% of lines; enrich the mock data of seed() " +
          "so that the screen runs more of its code"
      )
    assertThat(checkNotNull(warning.details) { "The warning has no details" }.lines())
      .containsExactly(
        "com/b/Foo.kt: 0/10 lines (0%), 0/4 branches (0%); uncovered lines 1-10",
        "com/a/Bar.kt: 10/20 lines (50%), 3/4 branches (75%); uncovered lines 3, 5-9, 30-33",
        "com/a/Foo.kt: 9/10 lines (90%), 0/0 branches; uncovered lines 7",
      )
      .inOrder()
  }

  @Test
  fun coverageAtTheMinimumIsANote() {
    val files = listOf(FileCoverage("A.kt", 30, 60, 0, 0), FileCoverage("B.kt", 29, 60, 0, 0))

    val atMinimum = CoverageLint.check(files, listOf("A.kt"), minCoverage = 50).findings.single()
    val below = CoverageLint.check(files, listOf("B.kt"), minCoverage = 50).findings.single()

    assertThat(atMinimum.severity).isEqualTo(Severity.INFO)
    assertThat(atMinimum.message)
      .isEqualTo(
        "the reference capture ran 30/60 lines (50%), 0/0 branches across 1 file of the screen " +
          "sources, at least the recommended 50% of lines"
      )
    assertThat(below.severity).isEqualTo(Severity.WARN)
    assertThat(below.message).contains("29/60 lines (48%)")
  }

  @Test
  fun noExecutableLineOfTheScreenSourcesIsAWarning() {
    val findings = CoverageLint.check(SAME_NAMES, listOf("Missing.kt")).findings

    val warning = findings.single { it.severity == Severity.WARN }
    assertThat(warning.rule).isEqualTo(SeamRule.R2)
    assertThat(warning.message)
      .isEqualTo(
        "the coverage report has no executable lines of the screen sources; check that the " +
          "reference capture ran with coverage and that --screen-source names the screen's files"
      )
    assertThat(warning.details)
      .isEqualTo("the coverage report lists 3 files: com/a/Bar.kt, com/a/Foo.kt, com/b/Foo.kt")
  }

  @Test
  fun anEmptyReportIsAWarning() {
    val warning = CoverageLint.check(emptyList(), emptyList()).findings.single()

    assertThat(warning.severity).isEqualTo(Severity.WARN)
    assertThat(warning.message)
      .isEqualTo(
        "the coverage report has no executable lines; check that the reference capture ran " +
          "with coverage"
      )
    assertThat(warning.details).isEqualTo("the coverage report lists no source files")
  }

  @Test
  fun aMinimumOutsideZeroToHundredIsAnArgumentError() {
    assertThrows(IllegalArgumentException::class.java) {
      CoverageLint.check(SAME_NAMES, emptyList(), minCoverage = 101)
    }
  }

  @Test
  fun aReportFileIsCheckedEndToEnd() {
    val report = file("jacoco.xml", jacoco(JACOCO_DOCTYPE, NOTES_ACTIVITY_LINES))

    val result =
      CoverageLint.checkReports(listOf(report), listOf("NotesActivity.kt"), minCoverage = 70)

    assertThat(checkNotNull(result.coverage) { "No coverage in the result" }.summary())
      .isEqualTo("2/3 lines (66%), 3/4 branches (75%) across 1 file")
    assertThat(result.findings.single().severity).isEqualTo(Severity.WARN)
  }

  private fun file(name: String, text: String): File {
    val file = File(dir, name)
    file.writeText(text)
    return file
  }

  /** A JaCoCo XML report with [doctype] and one source file, [NOTES_ACTIVITY], of [content]. */
  private fun jacoco(doctype: String, content: String): String =
    """
    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
    $doctype
    <report name="notes">
      <sessioninfo id="host-1" start="1" dump="2"/>
      <package name="com/example/notes">
        <class name="com/example/notes/NotesActivity" sourcefilename="NotesActivity.kt">
          <method name="onCreate" desc="()V" line="10">
            <counter type="LINE" missed="1" covered="2"/>
          </method>
        </class>
        <sourcefile name="NotesActivity.kt">
          $content
        </sourcefile>
      </package>
    </report>
    """
      .trimIndent()

  private companion object {
    const val NOTES_ACTIVITY = "com/example/notes/NotesActivity.kt"
    const val SECRET = "top-secret-token"
    const val JACOCO_DOCTYPE =
      """<!DOCTYPE report PUBLIC "-//JACOCO//DTD Report 1.1//EN" "report.dtd">"""

    /** Lines 10 and 12 ran (line 12 partly), line 11 did not; 3 of the 4 branches were taken. */
    const val NOTES_ACTIVITY_LINES =
      """
      <line nr="10" mi="0" ci="3" mb="1" cb="1"/>
      <line nr="11" mi="2" ci="0" mb="0" cb="0"/>
      <line nr="12" mi="1" ci="1" mb="0" cb="2"/>
      <counter type="LINE" missed="1" covered="2"/>
      <counter type="BRANCH" missed="1" covered="3"/>
      """

    /** Two files named `Foo.kt` in different packages, and a third file. */
    val SAME_NAMES =
      listOf(
        FileCoverage("com/a/Bar.kt", 10, 20, 3, 4, listOf(3, 5, 6, 7, 8, 9, 30, 31, 32, 33)),
        FileCoverage("com/a/Foo.kt", 9, 10, 0, 0, listOf(7)),
        FileCoverage("com/b/Foo.kt", 0, 10, 0, 4, (1..10).toList()),
      )
  }
}
