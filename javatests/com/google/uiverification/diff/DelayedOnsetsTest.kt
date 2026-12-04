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
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.AffordanceAspect
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.CaptureConditions
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.ProbedState
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.ScreenState
import com.google.uiverification.aspect.StepCapture
import com.google.uiverification.aspect.SwipeDirection
import com.google.uiverification.aspect.TargetResolution
import com.google.uiverification.aspect.TouchDelivery
import com.google.uiverification.aspect.TraceCapture
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/**
 * Tests of the delayed onsets of the trace diff ([DelayedOnsets], `docs/diff.md`, "Delayed
 * onsets"): a field that one app focuses at once and the other after a short timer, as a share
 * dialog's comment field does. The opening screen shows the field focused on one side only; after a
 * click on [GO], away from the field, both show it focused.
 */
@RunWith(JUnit4::class)
class DelayedOnsetsTest {

  private val conditions =
    CaptureConditions(
      screenWidthDp = 400,
      screenHeightDp = 800,
      fontScale = 1f,
      layoutDirection = CaptureConditions.LayoutDirection.LTR,
      night = false,
    )

  private val go = UiAction.Click(UiTarget(text = GO))
  private val onGo = TouchDelivery(windowIndex = 0, inside = true, x = 150f, y = 250f)
  private val onField = TouchDelivery(windowIndex = 0, inside = true, x = 150f, y = 50f)

  /** The legacy app focuses the field at once. */
  private fun focusedAtOnce(): TraceCapture =
    trace(screen(field(true)), step(go, screen(field(true)), start = 0, settled = 200))

  /** The migrated app focuses it while step 0, which settles at [settled], runs. */
  private fun focusedLater(settled: Long = 300, focused: Boolean = true): TraceCapture =
    trace(screen(field(false)), step(go, screen(field(focused)), start = 0, settled = settled))

  @Test
  fun focusThatLandsWithinTheLimit_isAReportOnlyDelayedOnset() {
    val report = TraceDiff.diff(focusedAtOnce(), focusedLater())

    val summary = ReportText.summary(report)
    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.MATCHED)
    assertWithMessage(summary).that(report.initialReport.verdict).isEqualTo(Verdict.MATCHED)
    val onset =
      report.initialReportOnlyChecks.single { it.dimension == DelayedOnsets.DELAYED_ONSET }
    assertThat(onset.verdict).isEqualTo(Verdict.UNOBSERVABLE)
    assertThat(onset.legacy).isEqualTo("focused true at the opening screen and at step 0")
    assertThat(onset.migrated).contains("landed within 300 ms")
    // The field's enabled check stays, matched.
    val field = report.initialReport.states.single { it.legacy?.nodeId == NodeId("0/1") }
    assertThat(field.checks.map { it.dimension }).containsExactly(AffordanceDiff.ENABLED)
    assertThat(summary).contains("report-only: UNOBSERVABLE state: delayed onset")
  }

  @Test
  fun legacyThatFocusesLater_isADelayedOnsetToo() {
    val report = TraceDiff.diff(focusedLater(), focusedAtOnce())

    assertWithMessage(ReportText.summary(report)).that(report.verdict).isEqualTo(Verdict.MATCHED)
    val onset =
      report.initialReportOnlyChecks.single { it.dimension == DelayedOnsets.DELAYED_ONSET }
    assertThat(onset.legacy).contains("landed within 300 ms")
  }

  @Test
  fun fieldThatNeverTakesTheFocus_isUnmatched() {
    val report = TraceDiff.diff(focusedAtOnce(), focusedLater(focused = false))

    assertThat(report.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(report.initialReport.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(report.initialReportOnlyChecks).isEmpty()
  }

  @Test
  fun focusThatLandsAfterTheLimit_isUnmatched() {
    // The value is first seen at step 0, which settled 200 ms past the limit.
    val report =
      TraceDiff.diff(focusedAtOnce(), focusedLater(settled = DelayedOnsets.FLOW_LIMIT_MS + 200))

    assertThat(report.initialReport.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(report.verdict).isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun focusThatLandsAtTheLimit_isADelayedOnset() {
    val report =
      TraceDiff.diff(focusedAtOnce(), focusedLater(settled = DelayedOnsets.FLOW_LIMIT_MS))

    assertThat(report.verdict).isEqualTo(Verdict.MATCHED)
  }

  @Test
  fun stepThatTouchesTheField_leavesTheDifferenceDeciding() {
    val legacy = trace(screen(field(true)), step(go, screen(field(true)), 0, 200, onField))
    val migrated = trace(screen(field(false)), step(go, screen(field(true)), 0, 300, onField))

    assertThat(TraceDiff.diff(legacy, migrated).verdict).isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun textInputIntoTheField_leavesTheDifferenceDeciding() {
    val type = UiAction.SetText(UiTarget(hint = "Comment"), "Hi")
    val legacy = trace(screen(field(true)), step(type, screen(field(true)), 0, 200, null))
    val migrated = trace(screen(field(false)), step(type, screen(field(true)), 0, 300, null))

    assertThat(TraceDiff.diff(legacy, migrated).verdict).isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun swipe_leavesTheDifferenceDeciding() {
    val swipe = UiAction.Swipe(UiTarget(text = GO), SwipeDirection.START)
    val legacy = trace(screen(field(true)), step(swipe, screen(field(true)), 0, 200, null))
    val migrated = trace(screen(field(false)), step(swipe, screen(field(true)), 0, 300, null))

    assertThat(TraceDiff.diff(legacy, migrated).verdict).isEqualTo(Verdict.UNMATCHED)
  }

  /**
   * The legacy field is focused and the migrated one is not; a click on a second field moves the
   * legacy focus there, so after it neither first field is focused. The step changed the focus on
   * the side whose value it reached (the migrated side, unfocused, saw a field appear focused):
   * that is the step's doing, not a timer's.
   */
  @Test
  fun stepThatMovesTheFocusOnTheEarlySide_leavesTheDifferenceDeciding() {
    val second = UiAction.Click(UiTarget(hint = "Second"))
    val onSecond = TouchDelivery(windowIndex = 0, inside = true, x = 150f, y = 450f)
    val legacy =
      trace(
        screen(field(true), second(false)),
        step(second, screen(field(false), second(true)), 0, 200, onSecond),
      )
    val migrated =
      trace(
        screen(field(false), second(false)),
        step(second, screen(field(false), second(true)), 0, 300, onSecond),
      )

    assertThat(TraceDiff.diff(legacy, migrated).verdict).isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun withoutAClock_theDifferenceDecides() {
    val legacy = trace(screen(field(true)), step(go, screen(field(true)), 0, 200, clock = false))
    val migrated = trace(screen(field(false)), step(go, screen(field(true)), 0, 300, clock = false))

    assertThat(TraceDiff.diff(legacy, migrated).verdict).isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun nextStepNotRunAsOnADevice_leavesTheDifferenceDeciding() {
    val legacy = focusedAtOnce()
    val late = focusedLater()
    val migrated =
      late.copy(steps = listOf(late.steps[0].copy(unverifiedReason = "the window moved")))

    assertThat(TraceDiff.diff(legacy, migrated).initialReport.verdict).isEqualTo(Verdict.UNMATCHED)
  }

  /** A step's settled screen, then the next one: the clock runs from the first step's settle. */
  @Test
  fun stateOfAStep_isMeasuredFromItsSettle() {
    val legacy =
      trace(
        screen(field(false)),
        step(go, screen(field(true)), start = 0, settled = 500),
        step(go, screen(field(true)), start = 500, settled = 700),
      )
    val migrated =
      trace(
        screen(field(false)),
        step(go, screen(field(false)), start = 0, settled = 400),
        step(go, screen(field(true)), start = 400, settled = within),
      )

    val report = TraceDiff.diff(legacy, migrated)
    assertWithMessage(ReportText.summary(report)).that(report.verdict).isEqualTo(Verdict.MATCHED)
    val onset = report.steps[0].reportOnlyChecks.single()
    assertThat(onset.dimension).isEqualTo(DelayedOnsets.DELAYED_ONSET)
    assertThat(onset.migrated).contains("landed within ${within - 400} ms")

    val late =
      trace(
        screen(field(false)),
        step(go, screen(field(false)), start = 0, settled = 400),
        step(go, screen(field(true)), start = 400, settled = 1500),
      )
    assertThat(TraceDiff.diff(legacy, late).steps[0].verdict).isEqualTo(Verdict.UNMATCHED)
  }

  private val within = 1300L

  private fun step(
    action: UiAction,
    screen: CaptureResult,
    start: Long,
    settled: Long,
    delivery: TouchDelivery? = onGo,
    clock: Boolean = true,
  ): StepCapture =
    StepCapture(
      action = action,
      resolution = TargetResolution.RESOLVED,
      delivery = delivery,
      settled = screen,
      startMs = if (clock) start else null,
      settledMs = if (clock) settled else null,
    )

  private fun trace(initial: CaptureResult, vararg steps: StepCapture): TraceCapture =
    TraceCapture(name = "share", initial = initial, steps = steps.toList())

  /** A screen of [fields] and a clickable button below them (`0/9`, where [onGo] lands). */
  private fun screen(vararg fields: AffordanceAspect): CaptureResult {
    val aspects = ArrayList<Aspect>()
    for (field in fields) aspects += field
    aspects += affordance("0/9", PxRect(0f, 200f, 300f, 300f), setOf(AffordanceAspect.Action.CLICK))
    return CaptureResult(
      density = 2f,
      conditions = conditions,
      state = ScreenState(aspects),
      probed =
        ProbedState(
          state = ScreenState(emptyList()),
          fields = emptyList(),
          unverified = null,
          restored = true,
        ),
    )
  }

  private fun field(focused: Boolean): AffordanceAspect =
    affordance("0/1", PxRect(0f, 0f, 300f, 100f), EDITABLE, focused)

  private fun second(focused: Boolean): AffordanceAspect =
    affordance("0/2", PxRect(0f, 400f, 300f, 500f), EDITABLE, focused)

  private fun affordance(
    id: String,
    bounds: PxRect,
    actions: Set<AffordanceAspect.Action>,
    focused: Boolean = false,
  ): AffordanceAspect =
    AffordanceAspect(
      nodeId = NodeId(id),
      bounds = bounds,
      provenance = "view $id",
      actions = actions,
      enabled = true,
      checked = null,
      focused = focused,
    )

  private companion object {
    const val GO = "Go"
    val EDITABLE = setOf(AffordanceAspect.Action.CLICK, AffordanceAspect.Action.EDIT)
  }
}
