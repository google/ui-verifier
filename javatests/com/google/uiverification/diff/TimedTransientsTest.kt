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
import com.google.uiverification.aspect.Fact
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.ProbedField
import com.google.uiverification.aspect.ProbedState
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.ScreenState
import com.google.uiverification.aspect.StepCapture
import com.google.uiverification.aspect.SwipeDirection
import com.google.uiverification.aspect.TargetResolution
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TextStyle
import com.google.uiverification.aspect.TouchDelivery
import com.google.uiverification.aspect.TraceCapture
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/**
 * Tests of the timed transients of the trace diff ([TimedTransients]): a snackbar that both apps
 * show after step 0 and that the slower (legacy) side's timer removes by step 1.
 */
@RunWith(JUnit4::class)
class TimedTransientsTest {

  private val conditions =
    CaptureConditions(
      screenWidthDp = 400,
      screenHeightDp = 800,
      fontScale = 1f,
      layoutDirection = CaptureConditions.LayoutDirection.LTR,
      night = false,
    )
  private val style =
    TextStyle(color = Argb.BLACK, fontSize = 28f, fontWeight = 400, italic = false)

  private val title = text("0/1", "My List", top = 0f)
  private val snackbar = text("0/9", "Saved for offline.", top = 1500f)
  private val plain = screen(title)
  private val withSnackbar = screen(title, snackbar)

  private val save = UiAction.Click(UiTarget(text = "Save"))
  private val other = UiAction.Click(UiTarget(text = "Other"))

  /** Legacy: step 0 takes 1700 ms, step 1 600 ms; the snackbar is gone after step 1. */
  private fun legacy(
    step1: CaptureResult = plain,
    step1Delivery: TouchDelivery? = outside,
    step1Probes: List<Fact> = emptyList(),
    clock: Boolean = true,
    step1Action: UiAction = other,
  ) =
    trace(
      step(save, withSnackbar, start = 1000, settled = 2700, clock = clock, delivery = outside),
      step(
        step1Action,
        step1,
        start = 2700,
        settled = 3300,
        clock = clock,
        delivery = step1Delivery,
        probes = step1Probes,
      ),
    )

  /** Migrated: step 0 takes 900 ms, step 1 600 ms (or [step1Ms]); it still shows the snackbar. */
  private fun migrated(
    step0: CaptureResult = withSnackbar,
    step1: CaptureResult = withSnackbar,
    step1Ms: Long = 600,
    clock: Boolean = true,
    step1Action: UiAction = other,
  ) =
    trace(
      step(save, step0, start = 1000, settled = 1900, clock = clock, delivery = outside),
      step(
        step1Action,
        step1,
        start = 1900,
        settled = 1900 + step1Ms,
        clock = clock,
        delivery = outside,
      ),
    )

  @Test
  fun snackbarThatOutlivesTheSlowerSideIsATimedTransient() {
    val report = TraceDiff.diff(legacy(), migrated())

    assertThat(report.developerVerdict).isEqualTo(Verdict.MATCHED)
    val step1 = report.steps[1]
    val settledReport = checkNotNull(step1.settledReport) { "Step 1 has no settled report" }
    assertThat(settledReport.developerVerdict).isEqualTo(Verdict.MATCHED)
    val relaxed = step1.reportOnlyChecks.filter { it.dimension == TimedTransients.TIMED_TRANSIENT }
    assertThat(relaxed).hasSize(1)
    assertThat(relaxed.single().verdict).isEqualTo(Verdict.UNOBSERVABLE)
    // Lived less than 3300 - 1000 ms on legacy; 600 ms old on migrated.
    assertThat(relaxed.single().legacy).contains("less than 2300 ms")
    assertThat(relaxed.single().migrated).contains("600 ms")
    assertThat(ReportText.summary(report)).contains(TimedTransients.TIMED_TRANSIENT)
  }

  @Test
  fun theOtherDirectionIsATimedTransientToo() {
    // The migrated side is the slower one and lost it; legacy keeps it.
    val report = TraceDiff.diff(migrated(), legacy())

    assertThat(report.developerVerdict).isEqualTo(Verdict.MATCHED)
    assertThat(report.steps[1].reportOnlyChecks.map { it.dimension })
      .contains(TimedTransients.TIMED_TRANSIENT)
  }

  @Test
  fun withoutAClockTheDifferenceDecides() {
    val report = TraceDiff.diff(legacy(clock = false), migrated(clock = false))

    assertThat(report.developerVerdict).isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun aSnackbarThatTheLosingSideTouchedDecides() {
    val onSnackbar = TouchDelivery(windowIndex = 0, inside = true, x = 50f, y = 1510f)
    val report = TraceDiff.diff(legacy(step1Delivery = onSnackbar), migrated())

    assertThat(report.developerVerdict).isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun aSwipeOnTheSnackbarDecides() {
    val swipe = UiAction.Swipe(UiTarget(text = "Saved for offline."), SwipeDirection.END)
    val report =
      TraceDiff.diff(
        legacy(step1Action = swipe, step1Delivery = null),
        migrated(step1Action = swipe),
      )

    assertThat(report.developerVerdict).isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun aBackPressDecides() {
    val report =
      TraceDiff.diff(
        legacy(step1Action = UiAction.PressBack, step1Delivery = null),
        migrated(step1Action = UiAction.PressBack),
      )

    assertThat(report.developerVerdict).isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun keepingItLongerThanTheLegacyLifetimeDecides() {
    // 3000 ms after step 0 settled is more than the 2300 ms the legacy snackbar can have lived.
    val report = TraceDiff.diff(legacy(), migrated(step1Ms = 3000))

    assertThat(report.developerVerdict).isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun anElementTheOtherSideNeverShowedDecides() {
    val report = TraceDiff.diff(legacy(), migrated(step0 = plain))

    assertThat(report.developerVerdict).isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun aRemovalThatChangedTheAppStateDecides() {
    // The legacy step that removed it also deleted something the seam probes: not a timer.
    val report = TraceDiff.diff(legacy(step1Probes = listOf(Fact("rows", "0"))), migrated())

    assertThat(report.developerVerdict).isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun anElementOfTheOpeningScreenDecides() {
    val l = legacy().let { TraceCapture(it.name, withSnackbar, steps = it.steps) }
    val m = migrated().let { TraceCapture(it.name, withSnackbar, steps = it.steps) }

    val report = TraceDiff.diff(l, m)

    assertThat(report.developerVerdict).isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun aRemovalThatCameWithOtherChangesDecides() {
    // The legacy step that removed the element also moved the title (an app bar that expands and
    // drops its menu icons): an action's doing, not a timer's.
    val moved = screen(text("0/1", "My List", top = 400f))
    val report = TraceDiff.diff(legacy(step1 = moved), migrated())

    assertThat(report.developerVerdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(report.steps[1].reportOnlyChecks.map { it.dimension })
      .doesNotContain(TimedTransients.TIMED_TRANSIENT)
  }

  @Test
  fun aDifferenceThatWasThereBeforeDoesNotBlockIt() {
    // The title is 8 px off on the migrated side in every step (a layout offset of the migration):
    // not a change of the step that lost the snackbar.
    val offTitle = text("0/1", "My List", top = 8f)
    val m =
      trace(
        step(save, screen(offTitle, snackbar), 1000, 1900, clock = true, delivery = outside),
        step(other, screen(offTitle, snackbar), 1900, 2500, clock = true, delivery = outside),
      )
    val report = TraceDiff.diff(legacy(), m)

    assertThat(report.steps[1].reportOnlyChecks.map { it.dimension })
      .contains(TimedTransients.TIMED_TRANSIENT)
    assertThat(report.developerVerdict).isEqualTo(Verdict.MATCHED)
  }

  /**
   * State B (the fields' emptiness flipped) lays the snackbar out 100 px lower than state A. Its
   * state B finding is followed through the state B captures and screen diffs, so it is a timed
   * transient as the state A finding is. Searched in state A, where the snackbar is elsewhere, it
   * was not, and the trace was UNMATCHED.
   */
  @Test
  fun aStateBFindingIsFollowedThroughStateB() {
    val snackbarB = text("0/9", "Saved for offline.", top = 1600f)
    val shown = screen(title, snackbar, probed = listOf(title, snackbarB))
    val gone = screen(title, probed = listOf(title))
    val l =
      trace(
        step(save, shown, start = 1000, settled = 2700, clock = true, delivery = outside),
        step(other, gone, start = 2700, settled = 3300, clock = true, delivery = outside),
      )
    val m =
      trace(
        step(save, shown, start = 1000, settled = 1900, clock = true, delivery = outside),
        step(other, shown, start = 1900, settled = 2500, clock = true, delivery = outside),
      )

    val report = TraceDiff.diff(l, m)

    assertThat(report.developerVerdict).isEqualTo(Verdict.MATCHED)
    val settledReport =
      checkNotNull(report.steps[1].settledReport) { "Step 1 has no settled report" }
    assertThat(settledReport.developerVerdict).isEqualTo(Verdict.MATCHED)
    assertThat(
        report.steps[1].reportOnlyChecks.filter { it.dimension == TimedTransients.TIMED_TRANSIENT }
      )
      .hasSize(2)
  }

  @Test
  fun otherContentDecides() {
    val changed = screen(title, text("0/9", "Removed from offline.", top = 1500f))
    val report = TraceDiff.diff(legacy(), migrated(step1 = changed))

    assertThat(report.developerVerdict).isEqualTo(Verdict.UNMATCHED)
  }

  private val outside = TouchDelivery(windowIndex = 0, inside = true, x = 50f, y = 400f)

  private fun step(
    action: UiAction,
    screen: CaptureResult,
    start: Long,
    settled: Long,
    clock: Boolean,
    delivery: TouchDelivery?,
    probes: List<Fact> = emptyList(),
  ): StepCapture =
    StepCapture(
      action = action,
      resolution = TargetResolution.RESOLVED,
      delivery = delivery,
      settled = screen,
      stateProbes = probes,
      startMs = if (clock) start else null,
      settledMs = if (clock) settled else null,
    )

  private fun trace(vararg steps: StepCapture): TraceCapture =
    TraceCapture(name = "offline", initial = plain, steps = steps.toList())

  /** A screen of [aspects] whose state B shows [probed]. */
  private fun screen(vararg aspects: Aspect, probed: List<Aspect> = emptyList()): CaptureResult =
    CaptureResult(
      density = 2f,
      conditions = conditions,
      state = ScreenState(aspects.toList()),
      probed =
        ProbedState(
          state = ScreenState(probed),
          // A screen with a state B has a field whose emptiness the probe flipped.
          fields =
            if (probed.isEmpty()) emptyList()
            else listOf(ProbedField(NodeId("0/5"), "1", accepted = true)),
          unverified = null,
          restored = true,
        ),
    )

  private fun text(id: String, text: String, top: Float): TextAspect =
    TextAspect(
      nodeId = NodeId(id),
      bounds = PxRect(0f, top, 300f, top + 30f),
      provenance = "view $id",
      text = text,
      lineCount = 1,
      firstBaseline = top + 24f,
      lastBaseline = top + 24f,
      style = style,
    )
}
