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
import com.google.uiverification.aspect.AffordanceAspect
import com.google.uiverification.aspect.AffordanceAspect.Action.CLICK
import com.google.uiverification.aspect.AffordanceAspect.Action.EDIT
import com.google.uiverification.aspect.AffordanceAspect.Action.LONG_CLICK
import com.google.uiverification.aspect.AffordanceAspect.Action.SCROLL
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.ProbedField
import com.google.uiverification.aspect.ProbedState
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.ScreenState
import com.google.uiverification.aspect.UnverifiedAspect
import com.google.uiverification.diff.Verdict.MATCHED
import com.google.uiverification.diff.Verdict.UNMATCHED
import com.google.uiverification.diff.Verdict.UNVERIFIED
import com.google.uiverification.testing.TestCaptureConditions.CONDITIONS
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class AffordanceDiffTest {

  @Test
  fun identicalAffordances_matchOnEveryDimension() {
    val finding = AffordanceDiff.compare(button(), button())

    assertThat(finding.verdict).isEqualTo(MATCHED)
    assertThat(finding.checks.map { it.dimension })
      .containsExactly("actions", "enabled", "bounds")
      .inOrder()
  }

  /** For example a radio button's circle against its whole row: the regions overlap. */
  @Test
  fun overlappingRegionsWithOtherEdges_match() {
    val circle = button(bounds = PxRect(14f, 30f, 38f, 54f))

    val finding = AffordanceDiff.compare(button(), circle)

    assertThat(finding.verdict).isEqualTo(MATCHED)
    assertThat(finding.checks.single { it.dimension == "bounds" })
      .isEqualTo(Check("bounds", MATCHED, "[10.0, 20.0, 110.0, 68.0]", "[14.0, 30.0, 38.0, 54.0]"))
  }

  @Test
  fun disjointRegions_areUnmatched() {
    val elsewhere = button(bounds = PxRect(120f, 20f, 220f, 68f))

    assertThat(unmatched(AffordanceDiff.compare(button(), elsewhere))).containsExactly("bounds")
  }

  @Test
  fun regionsThatOnlyTouch_areUnmatched() {
    val beside = button(bounds = PxRect(110f, 20f, 210f, 68f))
    val below = button(bounds = PxRect(10f, 68f, 110f, 116f))

    assertThat(unmatched(AffordanceDiff.compare(button(), beside))).containsExactly("bounds")
    assertThat(unmatched(AffordanceDiff.compare(button(), below))).containsExactly("bounds")
  }

  @Test
  fun eachDifference_isReported() {
    val migrated =
      button(
        actions = setOf(LONG_CLICK, CLICK),
        enabled = false,
        checked = true,
        bounds = PxRect(10f, 100f, 110f, 148f),
      )

    val finding = AffordanceDiff.compare(button(), migrated)

    assertThat(finding.checks.filter { it.verdict == UNMATCHED })
      .containsExactly(
        Check("actions", UNMATCHED, "[CLICK]", "[CLICK, LONG_CLICK]"),
        Check("enabled", UNMATCHED, "true", "false"),
        Check("bounds", UNMATCHED, "[10.0, 20.0, 110.0, 68.0]", "[10.0, 100.0, 110.0, 148.0]"),
      )
  }

  /** The toggle state is `ToggleDiff`'s, which decides; the report-only finding leaves it out. */
  @Test
  fun toggleState_isNotCompared() {
    val finding = AffordanceDiff.compare(button(checked = false), button(checked = true))

    assertThat(finding.verdict).isEqualTo(MATCHED)
  }

  @Test
  fun diff_pairsAffordancesByActionsAndReportsMissingOnes() {
    val legacy = capture(button(), button(bounds = PxRect(10f, 100f, 110f, 148f)))
    val migrated = capture(button(checked = false))

    val report = Diff.diff(legacy, migrated)

    assertThat(report.affordances.map { finding -> unmatched(finding) })
      .containsExactly(emptyList<String>(), listOf(Finding.MISSING))
    assertThat(report.findings).isEmpty()
    assertThat(report.verdict).isEqualTo(MATCHED)
  }

  /** Affordance findings are report-only: listed with their prefix, never counted. */
  @Test
  fun diff_affordanceDifferences_doNotDecideTheVerdict() {
    val report = Diff.diff(capture(button()), capture(button(actions = setOf(CLICK, LONG_CLICK))))

    assertThat(report.verdict).isEqualTo(MATCHED)
    assertThat(report.count(UNMATCHED)).isEqualTo(0)
    assertThat(ReportText.summary(report))
      .startsWith("report-only: UNMATCHED legacy test / migrated test: actions [CLICK] -> ")
  }

  /**
   * The enabled state decides, as a component check (docs/diff.md, "Enabled and focused state").
   */
  @Test
  fun diff_enabledDifference_isUnmatched() {
    val report = Diff.diff(capture(button()), capture(button(enabled = false)))

    assertThat(report.verdict).isEqualTo(UNMATCHED)
    assertThat(report.verdict(Category.COMPONENT)).isEqualTo(UNMATCHED)
    assertThat(report.states.map { unmatched(it) }).containsExactly(listOf(AffordanceDiff.ENABLED))
  }

  /** A field that has the input focus on one screen only is unmatched. */
  @Test
  fun diff_focusDifference_isUnmatched() {
    val field = button(actions = setOf(CLICK, EDIT))

    val report = Diff.diff(capture(field), capture(field.copy(focused = true)))

    assertThat(report.verdict).isEqualTo(UNMATCHED)
    assertThat(report.states.map { unmatched(it) }).containsExactly(listOf(AffordanceDiff.FOCUSED))
    assertThat(ReportText.summary(report)).contains("focused false -> true")
  }

  /**
   * The states of elements that only scroll, or can be checked without taking a click, are not
   * compared; nor are those of two elements whose regions do not overlap.
   */
  @Test
  fun diff_statesOfNonControlsAndOfFarElements_areNotCompared() {
    val scroller = button(actions = setOf(SCROLL))
    val checkable = button(actions = emptySet(), checked = true)
    val far = button(enabled = false, bounds = PxRect(10f, 400f, 110f, 448f))

    assertThat(Diff.diff(capture(scroller), capture(scroller.copy(enabled = false))).states)
      .isEmpty()
    assertThat(Diff.diff(capture(checkable), capture(checkable.copy(enabled = false))).states)
      .isEmpty()
    assertThat(Diff.diff(capture(button()), capture(far)).states).isEmpty()
  }

  @Test
  fun diff_pairsEqualActionsWhereverTheyAre() {
    val far = button(bounds = PxRect(10f, 400f, 110f, 448f))

    val report = Diff.diff(capture(button()), capture(far))

    assertThat(report.affordances.map { finding -> unmatched(finding) })
      .containsExactly(listOf("bounds"))
    assertThat(report.verdict).isEqualTo(MATCHED)
  }

  @Test
  fun diff_pairsOtherActionsAtTheSamePlace() {
    val report = Diff.diff(capture(button()), capture(button(actions = setOf(SCROLL))))

    assertThat(report.affordances.map { finding -> unmatched(finding) })
      .containsExactly(listOf("actions"))
    assertThat(report.verdict).isEqualTo(MATCHED)
  }

  @Test
  fun unobservedText_doesNotMakeAnAffordanceUnverified() {
    val field = button(actions = setOf(CLICK, EDIT))
    val unobserved = UnverifiedAspect(NodeId("u"), field.bounds, "test", "text is not laid out")

    val report = Diff.diff(capture(field), capture(unobserved))

    assertThat(report.affordances.map { finding -> unmatched(finding) })
      .containsExactly(listOf(Finding.MISSING))
    assertThat(report.findings.map { finding -> finding.verdict }).containsExactly(UNVERIFIED)
    assertThat(report.verdict).isEqualTo(UNVERIFIED)
  }

  /** docs/diff.md, "Report-only values": report-only values never reach a decision. */
  @Test
  fun affordancesDifferingOnlyInProvenance_haveTheSameChecks() {
    val same = AffordanceDiff.compare(button(), button())
    val differing = AffordanceDiff.compare(button(), button().copy(provenance = "other"))

    assertThat(differing.checks).containsExactlyElementsIn(same.checks).inOrder()
  }

  /** A field that stops being editable once it holds text is reported in state B only. */
  @Test
  fun diff_comparesAffordancesInTheProbedState() {
    val field = button(actions = setOf(CLICK, EDIT))
    val legacy = probed(a = field, b = field)
    val migrated = probed(a = field, b = button())

    val report = Diff.diff(legacy, migrated)

    assertThat(report.affordances.map { finding -> unmatched(finding) })
      .containsExactly(emptyList<String>())
    assertThat(report.probedAffordances.map { finding -> unmatched(finding) })
      .containsExactly(listOf("actions"))
    assertThat(report.verdict).isEqualTo(MATCHED)
  }

  /** A screen of [aspects] with no probed field: state B is state A. */
  private fun capture(vararg aspects: Aspect) =
    CaptureResult(
      DENSITY,
      CONDITIONS,
      ScreenState(aspects.toList()),
      probed = ProbedState(ScreenState(aspects.toList()), emptyList(), null, restored = true),
    )

  /** A screen with one probed field, holding [a] in state A and [b] in state B. */
  private fun probed(a: Aspect, b: Aspect) =
    CaptureResult(
      DENSITY,
      CONDITIONS,
      ScreenState(listOf(a)),
      probed =
        ProbedState(
          ScreenState(listOf(b)),
          listOf(ProbedField(a.nodeId, "1", accepted = true)),
          null,
          restored = true,
        ),
    )

  private fun unmatched(finding: Finding) =
    finding.checks.filter { it.verdict == UNMATCHED }.map { it.dimension }

  private fun button(
    actions: Set<AffordanceAspect.Action> = setOf(CLICK),
    enabled: Boolean = true,
    checked: Boolean? = null,
    bounds: PxRect = PxRect(10f, 20f, 110f, 68f),
  ) = AffordanceAspect(NodeId("b"), bounds, "test", actions, enabled, checked)

  private companion object {
    const val DENSITY = 2f
  }
}
