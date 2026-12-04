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
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Checks [SeamLintReport]: its verdict, how reports combine, and its text. */
@RunWith(JUnit4::class)
class SeamLintReportTest {

  @Test
  fun onlyAnErrorFailsTheReport() {
    val warning = SeamFinding(SeamRule.S3, Severity.WARN, "anchor")
    val note = SeamFinding(SeamRule.S1, Severity.INFO, "locator")
    val error = SeamFinding(SeamRule.S2, Severity.ERROR, "clock")

    assertThat(SeamLintReport(emptyList()).passed).isTrue()
    assertThat(SeamLintReport(listOf(warning, note)).passed).isTrue()
    assertThat(SeamLintReport(listOf(warning, error)).passed).isFalse()
    assertThat(SeamLintReport(listOf(warning, note, error)).count(Severity.WARN)).isEqualTo(1)
  }

  @Test
  fun combinedReportsKeepAllFindingsAndTheMetricsOfEither() {
    val metrics = SeamMetrics(10, mapOf("seed" to 2), factSites = 1, uiTraces = 3)
    val static = SeamLintReport(listOf(SeamFinding(SeamRule.S1, Severity.WARN, "a")), metrics)
    val runtime = SeamLintReport(listOf(SeamFinding(SeamRule.R1, Severity.ERROR, "b")))

    val combined = runtime + static

    assertThat(combined.findings.map { it.message }).containsExactly("b", "a").inOrder()
    assertThat(combined.metrics).isEqualTo(metrics)
  }

  @Test
  fun combinedReportsKeepTheCoverageOfEither() {
    val coverage = CoverageMetrics(3, 4, 1, 2, listOf(FileCoverage("A.kt", 3, 4, 1, 2, listOf(9))))
    val static = SeamLintReport(emptyList(), SeamMetrics(10, emptyMap(), 0, 0))
    val measured = SeamLintReport(emptyList(), coverage = coverage)

    assertThat((static + measured).coverage).isEqualTo(coverage)
    assertThat((measured + static).coverage).isEqualTo(coverage)
    assertThat((static + measured).metrics).isEqualTo(static.metrics)
  }

  @Test
  fun theCoverageFollowsTheMetrics() {
    val files =
      listOf(FileCoverage("A.kt", 30, 40, 7, 10), FileCoverage("B.kt", 12, 20, 1, 2, listOf(4)))
    val report =
      SeamLintReport(
        listOf(SeamFinding(SeamRule.R2, Severity.INFO, "covered")),
        SeamMetrics(40, mapOf("seed" to 3), factSites = 2, uiTraces = 1),
        CoverageMetrics(42, 60, 8, 12, files),
      )

    assertThat(report.text().lines())
      .containsExactly(
        "seam: 40 lines of code (seed 3); 2 Fact sites in stateProbe; 1 UiTraces",
        "coverage: 42/60 lines (70%), 8/12 branches (66%) across 2 files",
        "INFO R2 non-vacuous seed: covered",
        "seam lint: PASS (0 errors, 0 warnings, 1 notes)",
      )
      .inOrder()
  }

  @Test
  fun theReportListsTheMetricsAndTheFindingsByRuleWithTheirPlace() {
    val report =
      SeamLintReport(
        listOf(
          SeamFinding(SeamRule.S3, Severity.WARN, "anchor", line = 7),
          SeamFinding(SeamRule.S1, Severity.WARN, "unclassified", line = 9),
          SeamFinding(SeamRule.S1, Severity.ERROR, "reflection", line = 12),
          SeamFinding(SeamRule.S4, Severity.ERROR, "write", line = 3, file = "NotesActivity.kt"),
          SeamFinding(SeamRule.R2, Severity.ERROR, "vacuous", profile = "phone", details = "a\nb"),
        ),
        SeamMetrics(40, mapOf("seed" to 3, "awaitIdle" to 4), factSites = 2, uiTraces = 1),
      )

    assertThat(report.text().lines())
      .containsExactly(
        "seam: 40 lines of code (seed 3, awaitIdle 4); 2 Fact sites in stateProbe; 1 UiTraces",
        "ERROR S1 no UI reflection (line 12): reflection",
        "WARN S1 no UI reflection (line 9): unclassified",
        "WARN S3 neutral host anchors (line 7): anchor",
        "ERROR S4 persistence guard (NotesActivity.kt, line 3): write",
        "ERROR R2 non-vacuous seed (profile phone): vacuous",
        "    a",
        "    b",
        "seam lint: FAIL (3 errors, 2 warnings, 0 notes)",
      )
      .inOrder()
  }
}
