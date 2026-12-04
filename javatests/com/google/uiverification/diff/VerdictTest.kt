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

package com.google.uiverification.diff

import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.UnverifiedAspect
import com.google.uiverification.diff.Verdict.MATCHED
import com.google.uiverification.diff.Verdict.UNMATCHED
import com.google.uiverification.diff.Verdict.UNOBSERVABLE
import com.google.uiverification.diff.Verdict.UNVERIFIED
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class VerdictTest {

  private val legacy = UnverifiedAspect(NodeId("0/1"), PxRect(0f, 0f, 10f, 10f), "view", "r")
  private val migrated = legacy.copy(nodeId = NodeId("c/1"), provenance = "compose")

  @Test
  fun combine_unmatchedWinsThenUnverified() {
    assertThat(Verdict.combine(listOf(MATCHED, UNVERIFIED, UNMATCHED))).isEqualTo(UNMATCHED)
    assertThat(Verdict.combine(listOf(UNMATCHED, UNVERIFIED))).isEqualTo(UNMATCHED)
    assertThat(Verdict.combine(listOf(MATCHED, UNVERIFIED))).isEqualTo(UNVERIFIED)
    assertThat(Verdict.combine(listOf(MATCHED, MATCHED))).isEqualTo(MATCHED)
    assertThat(Verdict.combine(emptyList())).isEqualTo(MATCHED)
  }

  @Test
  fun combine_leavesUnobservableOut() {
    assertThat(Verdict.combine(listOf(MATCHED, UNOBSERVABLE))).isEqualTo(MATCHED)
    assertThat(Verdict.combine(listOf(UNOBSERVABLE, UNVERIFIED))).isEqualTo(UNVERIFIED)
    assertThat(Verdict.combine(listOf(UNOBSERVABLE, UNMATCHED))).isEqualTo(UNMATCHED)
    // Nothing was compared.
    assertThat(Verdict.combine(listOf(UNOBSERVABLE, UNOBSERVABLE))).isEqualTo(UNVERIFIED)
  }

  @Test
  fun finding_isMatchedOnlyIfEveryCheckIs() {
    val edge = Check("left", MATCHED, "1.0", "1.0")
    val baseline = Check("first baseline", UNVERIFIED, null, "20.0")

    assertThat(Finding(legacy, migrated, listOf(edge)).verdict).isEqualTo(MATCHED)
    assertThat(Finding(legacy, migrated, listOf(edge, baseline)).verdict).isEqualTo(UNVERIFIED)
  }

  @Test
  fun finding_needsAnAspectAndACheck() {
    assertThrows(IllegalArgumentException::class.java) {
      Finding(null, null, listOf(Check("x", UNMATCHED, null, null)))
    }
    assertThrows(IllegalArgumentException::class.java) { Finding(legacy, migrated, emptyList()) }
  }

  @Test
  fun missingAndUnexpected_areUnmatched() {
    val missing = Finding.missing(legacy)
    val unexpected = Finding.unexpected(migrated)

    assertThat(missing.verdict).isEqualTo(UNMATCHED)
    assertThat(missing.migrated).isNull()
    assertThat(missing.checks.single().dimension).isEqualTo(Finding.MISSING)
    assertThat(unexpected.verdict).isEqualTo(UNMATCHED)
    assertThat(unexpected.legacy).isNull()
    assertThat(unexpected.checks.single().dimension).isEqualTo(Finding.UNEXPECTED)
  }

  @Test
  fun report_unverifiedKeepsTheScreenFromMatchingButDoesNotUnmatchIt() {
    val matched = Finding(legacy, migrated, listOf(Check("text", MATCHED, "a", "a")))
    val unverified = Finding.unverified(legacy, null, "not observed")

    assertThat(DiffReport(listOf(matched)).verdict).isEqualTo(MATCHED)
    assertThat(DiffReport(listOf(matched, unverified)).verdict).isEqualTo(UNVERIFIED)
    assertThat(DiffReport(listOf(matched, unverified, Finding.missing(legacy))).verdict)
      .isEqualTo(UNMATCHED)
  }

  @Test
  fun report_countsFindingsByVerdict() {
    val report =
      DiffReport(
        listOf(
          Finding(legacy, migrated, listOf(Check("text", MATCHED, "a", "a"))),
          Finding.missing(legacy),
          Finding.unexpected(migrated),
          Finding.unverified(null, migrated, "not observed"),
        )
      )

    assertThat(report.count(MATCHED)).isEqualTo(1)
    assertThat(report.count(UNMATCHED)).isEqualTo(2)
    assertThat(report.count(UNVERIFIED)).isEqualTo(1)
  }

  @Test
  fun report_countsChecksByVerdict() {
    val checks =
      listOf(Check("text", MATCHED, "a", "a"), Check("italic", UNOBSERVABLE, null, "false"))
    val report =
      DiffReport(
        listOf(Finding(legacy, migrated, checks)),
        probedFindings = listOf(Finding(legacy, migrated, checks)),
        screenChecks = listOf(Check(Diff.DENSITY, MATCHED, "2.0", "2.0")),
      )

    assertThat(report.count(MATCHED)).isEqualTo(2)
    assertThat(report.countChecks(UNOBSERVABLE)).isEqualTo(2)
    assertThat(report.countChecks(MATCHED)).isEqualTo(3)
  }

  @Test
  fun developerCombinesAccessibilityAndTestSelector() {
    val verdicts =
      mapOf(
        Category.BEHAVIOR to MATCHED,
        Category.COMPONENT to MATCHED,
        Category.STYLE to UNMATCHED,
        Category.ACCESSIBILITY to UNMATCHED,
        Category.TEST_SELECTOR to MATCHED,
      )
    assertThat(Verdict.developer { verdicts[it] ?: MATCHED }).isEqualTo(UNMATCHED)

    val allMatched =
      mapOf(
        Category.BEHAVIOR to MATCHED,
        Category.COMPONENT to MATCHED,
        Category.STYLE to UNMATCHED,
        Category.ACCESSIBILITY to MATCHED,
        Category.TEST_SELECTOR to MATCHED,
      )
    assertThat(Verdict.developer { allMatched[it] ?: MATCHED }).isEqualTo(MATCHED)
  }

  @Test
  fun reportOnlyAccessibilityDoesNotDecide() {
    val matched = Finding(legacy, migrated, listOf(Check("text", MATCHED, "a", "a")))
    val a11yReportOnly =
      listOf(
        Finding(
          legacy,
          migrated,
          listOf(Check("a11y label", UNMATCHED, "x", "y", Category.ACCESSIBILITY)),
        )
      )
    val report = DiffReport(listOf(matched), accessibilityReportOnly = a11yReportOnly)
    assertThat(report.verdict).isEqualTo(MATCHED)
    assertThat(report.count(UNMATCHED)).isEqualTo(0)
  }
}
