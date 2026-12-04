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
import com.google.uiverification.aspect.Argb
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.CaptureConditions
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.ContentDescriptionAspect
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.ProbedField
import com.google.uiverification.aspect.ProbedState
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.ScreenState
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TextStyle
import com.google.uiverification.diff.Verdict.MATCHED
import com.google.uiverification.diff.Verdict.UNMATCHED
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class ContentDescriptionDiffTest {

  @Test
  fun sameDescription_matches() {
    val finding = ContentDescriptionDiff.compare(description("Back"), description("Back"))

    assertThat(finding.verdict).isEqualTo(MATCHED)
    assertThat(finding.checks)
      .containsExactly(Check(ContentDescriptionDiff.DESCRIPTION, MATCHED, "Back", "Back"))
  }

  @Test
  fun otherDescription_isUnmatched_exactly() {
    val finding = ContentDescriptionDiff.compare(description("Back"), description("back "))

    assertThat(finding.checks)
      .containsExactly(Check(ContentDescriptionDiff.DESCRIPTION, UNMATCHED, "Back", "back "))
  }

  @Test
  fun region_isNotCompared() {
    val moved = description("Back", PxRect(80f, 0f, 176f, 96f))

    assertThat(ContentDescriptionDiff.compare(description("Back"), moved).verdict)
      .isEqualTo(MATCHED)
  }

  @Test
  fun blankDescription_isRejected() {
    assertThrows(IllegalArgumentException::class.java) { description(" ") }
  }

  @Test
  fun equalDescriptions_pairByPosition() {
    val report =
      Diff.diff(
        capture(description("Delete", row(0)), description("Delete", row(1))),
        capture(description("Delete", row(1)), description("Delete", row(0))),
      )

    assertThat(report.verdict).isEqualTo(MATCHED)
    assertThat(report.descriptions.map { it.verdict }).containsExactly(MATCHED, MATCHED)
    assertThat(report.descriptions.map { it.legacy?.bounds to it.migrated?.bounds })
      .containsExactly(row(0) to row(0), row(1) to row(1))
  }

  /**
   * A 48 dp button against the 24 dp icon of an `IconButton` overlaps too little for the matcher's
   * second round; the third round pairs them, so that a changed description is one finding.
   */
  @Test
  fun changedDescriptionOnANodeOfAnotherSize_isOneUnmatchedFinding() {
    val report =
      Diff.diff(
        capture(description("Star", PxRect(0f, 0f, 96f, 96f))),
        capture(description("Favorite", PxRect(24f, 24f, 72f, 72f))),
      )

    assertThat(report.descriptions.single().checks)
      .containsExactly(Check(ContentDescriptionDiff.DESCRIPTION, UNMATCHED, "Star", "Favorite"))
  }

  @Test
  fun changedDescriptionInAList_isPairedWithItsOwnRow() {
    val report =
      Diff.diff(
        capture(
          description("Delete", row(0)),
          description("Delete", row(1)),
          description("Delete", row(2)),
        ),
        capture(
          description("Delete", row(0)),
          description("Remove", row(1)),
          description("Delete", row(2)),
        ),
      )

    val unmatched = report.descriptions.filter { it.verdict == UNMATCHED }
    val finding = unmatched.single()
    val legacy = checkNotNull(finding.legacy) { "Unmatched finding has no legacy description" }
    val migrated =
      checkNotNull(finding.migrated) { "Unmatched finding has no migrated description" }
    assertThat(legacy.bounds).isEqualTo(row(1))
    assertThat(migrated.bounds).isEqualTo(row(1))
  }

  /**
   * Every description finding is report-only, paired or not: the wording is free per implementation
   * ("Navigate up" against "Back"), and a dropped description passes anyway.
   */
  @Test
  fun descriptionFindings_areReportOnly() {
    val report =
      Diff.diff(
        capture(description("Navigate up", row(0)), description("Wi-Fi", row(1))),
        capture(description("Back", row(0)), description("Remove Wi-Fi", row(3))),
      )

    assertThat(report.verdict).isEqualTo(MATCHED)
    assertThat(report.findings).isEmpty()
    assertThat(report.descriptions.map { it.checks.single().dimension })
      .containsExactly(ContentDescriptionDiff.DESCRIPTION, Finding.MISSING, Finding.UNEXPECTED)
      .inOrder()
    assertThat(ReportText.summary(report))
      .isEqualTo(
        "report-only: UNMATCHED legacy test / migrated test: content description Navigate up -> " +
          "Back\n" +
          "report-only: UNMATCHED legacy test: missing\n" +
          "report-only: UNMATCHED migrated test: unexpected\n" +
          "MATCHED (MATCHED 0, UNMATCHED 0, UNVERIFIED 0; UNOBSERVABLE checks 0)"
      )
  }

  /** A description is not drawn, so it is never paired with a drawn text of the same characters. */
  @Test
  fun descriptionAndText_areNotPaired() {
    val report = Diff.diff(capture(description("Back", row(0))), capture(text("Back", row(0))))

    assertThat(report.findings.single().checks.single().dimension).isEqualTo(Finding.UNEXPECTED)
    assertThat(report.findings.single().migrated).isInstanceOf(TextAspect::class.java)
    assertThat(report.descriptions.single().checks.single().dimension).isEqualTo(Finding.MISSING)
  }

  @Test
  fun descriptionsInStateB_areComparedForTheReport() {
    val legacy = capture(description("Clear", row(0)), probed = description("Clear", row(0)))
    val migrated = capture(description("Clear", row(0)), probed = description("Erase", row(0)))

    val report = Diff.diff(legacy, migrated)

    assertThat(report.descriptions.single().verdict).isEqualTo(MATCHED)
    assertThat(report.probedDescriptions.single().verdict).isEqualTo(UNMATCHED)
    assertThat(report.verdict).isEqualTo(MATCHED)
  }

  /** A capture with a probed state of one field, so that state B is compared. */
  private fun capture(vararg aspects: Aspect, probed: Aspect? = null): CaptureResult =
    CaptureResult(
      DENSITY,
      CONDITIONS,
      ScreenState(aspects.toList()),
      ProbedState(
        ScreenState(listOfNotNull(probed)),
        listOf(ProbedField(NodeId("field"), "1", accepted = true)),
        unverified = null,
        restored = true,
      ),
    )

  /**
   * The 48 x 48 dp icon region at the right end of row [index] of a list, rows 56 dp apart, at
   * density 2.
   */
  private fun row(index: Int) = PxRect(504f, index * 112f, 600f, index * 112f + 96f)

  private fun description(value: String, bounds: PxRect = PxRect(0f, 0f, 96f, 96f)) =
    ContentDescriptionAspect(NodeId("$value@${bounds.top}"), bounds, "test", value)

  private fun text(value: String, bounds: PxRect) =
    TextAspect(
      NodeId("text@${bounds.top}"),
      bounds,
      "test",
      value,
      lineCount = 1,
      firstBaseline = bounds.bottom,
      lastBaseline = bounds.bottom,
      TextStyle(color = Argb(0xFF000000.toInt()), fontSize = 14f, fontWeight = 400, italic = false),
    )

  private companion object {
    const val DENSITY = 2f
    val CONDITIONS =
      CaptureConditions(
        screenWidthDp = 400,
        screenHeightDp = 800,
        fontScale = 1f,
        layoutDirection = CaptureConditions.LayoutDirection.LTR,
        night = false,
      )
  }
}
