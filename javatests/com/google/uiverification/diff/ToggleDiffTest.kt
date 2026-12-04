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
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.DrawableAspect
import com.google.uiverification.aspect.ImageAspect
import com.google.uiverification.aspect.ImageFingerprint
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
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class ToggleDiffTest {

  @Test
  fun sameState_matches() {
    val finding = ToggleDiff.compare(toggle(true), toggle(true))

    assertThat(finding.verdict).isEqualTo(MATCHED)
    assertThat(finding.checks)
      .containsExactly(Check(ToggleDiff.TOGGLE_STATE, MATCHED, "true", "true"))
  }

  @Test
  fun otherState_isUnmatched() {
    val finding = ToggleDiff.compare(toggle(true), toggle(false))

    assertThat(finding.checks)
      .containsExactly(Check(ToggleDiff.TOGGLE_STATE, UNMATCHED, "true", "false"))
  }

  @Test
  fun indeterminateToggle_differsFromTrueAndFalse_andMatchesIndeterminate() {
    val ind = toggle(false).copy(indeterminate = true)

    assertThat(ToggleDiff.compare(ind, ind).verdict).isEqualTo(MATCHED)
    assertThat(ToggleDiff.compare(ind, toggle(false)).checks)
      .containsExactly(Check(ToggleDiff.TOGGLE_STATE, UNMATCHED, "indeterminate", "false"))
    assertThat(ToggleDiff.compare(toggle(true), ind).checks)
      .containsExactly(Check(ToggleDiff.TOGGLE_STATE, UNMATCHED, "true", "indeterminate"))
  }

  /**
   * Only the state is compared: the actions, the enabled state, and the region stay report-only.
   */
  @Test
  fun otherActionsEnabledStateAndRegion_doNotMatter() {
    val other =
      toggle(true, actions = emptySet(), enabled = false, bounds = PxRect(500f, 600f, 520f, 620f))

    assertThat(ToggleDiff.compare(toggle(true), other).verdict).isEqualTo(MATCHED)
  }

  @Test
  fun anAspectThatIsNotAToggle_isRejected() {
    assertThrows(IllegalStateException::class.java) {
      ToggleDiff.compare(toggle(true), toggle(null))
    }
  }

  @Test
  fun toggles_areTheAffordancesThatCanBeChecked() {
    val checkable = toggle(false)

    assertThat(ToggleDiff.toggles(listOf(toggle(null), checkable))).containsExactly(checkable)
  }

  /** docs/TODO.md: report-only values never reach a decision. */
  @Test
  fun togglesDifferingOnlyInProvenance_haveTheSameChecks() {
    val same = ToggleDiff.compare(toggle(true), toggle(true))
    val differing = ToggleDiff.compare(toggle(true), toggle(true).copy(provenance = "other"))

    assertThat(differing.checks).containsExactlyElementsIn(same.checks).inOrder()
  }

  // Through Diff.

  @Test
  fun diff_flippedState_isUnmatched() {
    val report = Diff.diff(capture(toggle(true)), capture(toggle(false)))

    assertThat(report.verdict).isEqualTo(UNMATCHED)
    assertThat(unmatched(report.findings)).containsExactly(listOf(ToggleDiff.TOGGLE_STATE))
    assertThat(report.count(UNMATCHED)).isEqualTo(1)
  }

  @Test
  fun diff_sameState_isOneMatchedFinding() {
    val report = Diff.diff(capture(toggle(true)), capture(toggle(true)))

    assertThat(report.verdict).isEqualTo(MATCHED)
    assertThat(report.findings.map { it.verdict }).containsExactly(MATCHED)
  }

  /**
   * A View settings row exposes a small checkable `CheckBox` and a Compose row is checkable as a
   * whole: the two are paired by their position, far as their edges are, and compared.
   */
  @Test
  fun diff_pairsTheOnlyCheckablesHoweverTheirRegionsDiffer() {
    val box = toggle(true, bounds = PxRect(656f, 24f, 720f, 88f))
    val row = toggle(false, bounds = PxRect(0f, 0f, 720f, 112f))

    val report = Diff.diff(capture(box), capture(row))

    assertThat(unmatched(report.findings)).containsExactly(listOf(ToggleDiff.TOGGLE_STATE))
  }

  /** A checkbox moved to the other side of its label is paired, since nothing else is checkable. */
  @Test
  fun diff_pairsACheckableThatMovedApart() {
    val atTheEnd = toggle(true, bounds = PxRect(656f, 24f, 720f, 88f))
    val atTheStart = toggle(false, bounds = PxRect(0f, 8f, 96f, 104f))

    val report = Diff.diff(capture(atTheEnd), capture(atTheStart))

    assertThat(unmatched(report.findings)).containsExactly(listOf(ToggleDiff.TOGGLE_STATE))
    assertThat(Diff.diff(capture(atTheEnd), capture(atTheStart.copy(checked = true))).verdict)
      .isEqualTo(MATCHED)
  }

  /**
   * Rows with mixed states, shifted by a third of a row, and only one row flipped on the migrated
   * screen: each row is paired with its own row, and only the flipped one differs.
   */
  @Test
  fun diff_pairsTheRowsOfAListWithTheirOwnRows() {
    val states = listOf(true, false, true, false)
    val flippedRow = 2
    val legacy = ArrayList<Aspect>()
    val migrated = ArrayList<Aspect>()
    for ((i, state) in states.withIndex()) {
      legacy += toggle(state, bounds = PxRect(0f, 96f * i, 400f, 96f * i + 96f), id = "l$i")
      val migratedState = if (i == flippedRow) !state else state
      migrated +=
        toggle(migratedState, bounds = PxRect(0f, 96f * i + 32f, 400f, 96f * i + 128f), id = "m$i")
    }

    val report =
      Diff.diff(
        CaptureResult(DENSITY, CONDITIONS, legacy),
        CaptureResult(DENSITY, CONDITIONS, migrated),
      )

    assertThat(report.findings.map { it.verdict })
      .containsExactly(MATCHED, MATCHED, UNMATCHED, MATCHED)
      .inOrder()
  }

  /**
   * A legacy checkable without a partner, and nothing drawn at its place: the toggle is missing.
   */
  @Test
  fun diff_unpairedLegacyCheckable_isMissing() {
    val report = Diff.diff(capture(toggle(true)), capture())

    assertThat(report.verdict).isEqualTo(UNMATCHED)
    assertThat(unmatched(report.findings)).containsExactly(listOf(Finding.MISSING))
  }

  /** A row that stays clickable but lost its checkbox: nothing is drawn where the toggle was. */
  @Test
  fun diff_unpairedLegacyCheckable_inAClickableRowWithoutInk_isMissing() {
    val background = DrawableAspect(NodeId("bg"), PxRect(0f, 0f, 800f, 1600f), "test", FINGERPRINT)

    val report = Diff.diff(capture(ROW, BOX), capture(ROW, background))

    assertThat(unmatched(report.findings)).containsExactly(listOf(Finding.MISSING))
    assertThat(report.verdict).isEqualTo(UNMATCHED)
  }

  /**
   * A `Row(clickable)` holding a `Checkbox(onCheckedChange = null)`: the row takes the click and
   * the checkbox draws its glyph where the legacy checkable is, but no node exposes a state. The
   * click only names the finding: the state a screen reader announced is gone, so it is unmatched;
   * the affordance findings stay report-only.
   */
  @Test
  fun diff_unpairedLegacyCheckable_drawnAndClickable_isUnmatchedStateNotExposed() {
    val report = Diff.diff(capture(ROW, BOX), capture(ROW, GLYPH))

    assertThat(report.verdict).isEqualTo(UNMATCHED)
    assertThat(report.findings.single().checks)
      .containsExactly(Check(ToggleDiff.STATE_NOT_EXPOSED, UNMATCHED, BOX.checked.toString(), null))
    assertThat(report.affordances.map { finding -> unmatched(finding) })
      .containsExactly(emptyList<String>(), listOf(Finding.MISSING))
    // An image softens as a drawable does; the image itself is then unexpected, as any image is.
    val image = ImageAspect(NodeId("i"), GLYPH.bounds, "test", FINGERPRINT)
    assertThat(Diff.diff(capture(ROW, BOX), capture(ROW, image)).findings.map { it.verdict })
      .containsExactly(UNMATCHED, UNMATCHED)
  }

  /** Ink or a click alone does not soften: the ink's center and the click must be at the toggle. */
  @Test
  fun diff_unpairedLegacyCheckable_inkOrClickAlone_isMissing() {
    val glyphApart = GLYPH.copy(bounds = PxRect(600f, 36f, 690f, 76f))
    val rowApart = ROW.copy(bounds = PxRect(0f, 112f, 720f, 224f))

    assertThat(Diff.diff(capture(ROW, BOX), capture(GLYPH)).verdict).isEqualTo(UNMATCHED)
    assertThat(Diff.diff(capture(ROW, BOX), capture(ROW)).verdict).isEqualTo(UNMATCHED)
    assertThat(Diff.diff(capture(ROW, BOX), capture(ROW, glyphApart)).verdict).isEqualTo(UNMATCHED)
    assertThat(Diff.diff(capture(ROW, BOX), capture(rowApart, GLYPH)).verdict).isEqualTo(UNMATCHED)
  }

  /**
   * As for a text or an image, an unobserved node of the other screen leaves the toggle unverified.
   */
  @Test
  fun diff_unpairedLegacyCheckable_overAnUnobservedNode_isUnverified() {
    val unobserved = UnverifiedAspect(NodeId("u"), BOX.bounds, "test", "text is not laid out")
    val unobservedApart =
      UnverifiedAspect(NodeId("u"), PxRect(0f, 200f, 100f, 300f), "test", "text is not laid out")

    val report = Diff.diff(capture(ROW, BOX), capture(ROW, unobserved))

    assertThat(report.verdict).isEqualTo(UNVERIFIED)
    assertThat(report.findings.map { it.verdict }).containsExactly(UNVERIFIED, UNVERIFIED)
    assertThat(report.findings.single { it.legacy === BOX }.checks.single().dimension)
      .isEqualTo("the migrated screen could not observe this area")
    assertThat(unmatched(Diff.diff(capture(ROW, BOX), capture(ROW, unobservedApart)).findings))
      .contains(listOf(Finding.MISSING))
  }

  /**
   * A migrated checkable without a partner makes no finding: a `toggleable` row holding a `Switch`
   * with its own callback is two checkables against the View's one.
   */
  @Test
  fun diff_unpairedMigratedCheckable_makesNoFinding() {
    val row = toggle(true, bounds = PxRect(0f, 0f, 400f, 96f))
    val thumb = toggle(true, bounds = PxRect(296f, 0f, 400f, 96f), id = "s")

    val report = Diff.diff(capture(row), capture(row, thumb))

    assertThat(report.verdict).isEqualTo(MATCHED)
    assertThat(report.findings.map { it.verdict }).containsExactly(MATCHED)
  }

  @Test
  fun diff_nothingCheckable_makesNoFinding() {
    val button = toggle(null)

    assertThat(Diff.diff(capture(button), capture(button)).findings).isEmpty()
  }

  /** A toggle whose state differs only once a field holds text is unmatched in state B. */
  @Test
  fun diff_comparesTheTogglesOfTheProbedState() {
    val legacy = probed(a = toggle(true), b = toggle(true))
    val migrated = probed(a = toggle(true), b = toggle(false))

    val report = Diff.diff(legacy, migrated)

    assertThat(report.findings.map { it.verdict }).containsExactly(MATCHED)
    assertThat(unmatched(report.probedFindings)).containsExactly(listOf(ToggleDiff.TOGGLE_STATE))
    assertThat(report.verdict).isEqualTo(UNMATCHED)
  }

  @Test
  fun report_namesTheToggleState() {
    val report = Diff.diff(capture(toggle(true)), capture(toggle(false)))

    assertThat(ReportText.summary(report))
      .isEqualTo(
        "UNMATCHED legacy test / migrated test: toggle state true -> false\n" +
          "UNMATCHED (MATCHED 1, UNMATCHED 1, UNVERIFIED 0; UNOBSERVABLE checks 0)"
      )
  }

  /** A screen of [aspects] without text fields, so that probing it changes nothing. */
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

  private fun unmatched(findings: List<Finding>) = findings.map { finding -> unmatched(finding) }

  private fun unmatched(finding: Finding) =
    finding.checks.filter { it.verdict == UNMATCHED }.map { it.dimension }

  private fun toggle(
    checked: Boolean?,
    actions: Set<AffordanceAspect.Action> = setOf(CLICK),
    enabled: Boolean = true,
    bounds: PxRect = PxRect(0f, 0f, 400f, 96f),
    id: String = "t",
  ) = AffordanceAspect(NodeId(id), bounds, "test", actions, enabled, checked)

  private companion object {
    const val DENSITY = 2f
    val FINGERPRINT = ImageFingerprint("ff00".repeat(36))

    /** A settings row that takes the click, and the small checkable `CheckBox` at its end. */
    val ROW =
      AffordanceAspect(NodeId("r"), PxRect(0f, 0f, 720f, 112f), "test", setOf(CLICK), true, null)
    val BOX =
      AffordanceAspect(NodeId("b"), PxRect(656f, 24f, 720f, 88f), "test", setOf(CLICK), true, true)

    /** The glyph a Compose checkbox draws at the `CheckBox`'s place. */
    val GLYPH = DrawableAspect(NodeId("g"), PxRect(676f, 36f, 716f, 76f), "test", FINGERPRINT)
  }
}
