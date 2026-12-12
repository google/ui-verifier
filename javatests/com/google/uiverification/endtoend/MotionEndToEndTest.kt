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

package com.google.uiverification.endtoend

import android.animation.ValueAnimator
import android.graphics.Color as AndroidColor
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.Comparison
import com.google.uiverification.aspect.DragSpec
import com.google.uiverification.aspect.FrameCapture
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TraceCapture
import com.google.uiverification.aspect.TraceJson
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.capture.CaptureExtras
import com.google.uiverification.capture.FrameSampling
import com.google.uiverification.capture.TraceRunner
import com.google.uiverification.capture.TraceScenario
import com.google.uiverification.capture.compose.LayoutNodeBridge
import com.google.uiverification.diff.Diff
import com.google.uiverification.diff.FrameDiff
import com.google.uiverification.diff.ReportText
import com.google.uiverification.diff.TraceDiff
import com.google.uiverification.diff.Verdict
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Frames sampled while a step moves (docs/regression_motion.md): a Compose panel that slides and
 * fades in, a panel that slides in as the screen opens, a View that a `ValueAnimator` moves, a step
 * that moves nothing, an endless View animation, and infinite Compose animations, which run while
 * frames are sampled and stop when the screen settles. Checks that frames follow the motion on the
 * virtual clock, that a rerun samples the same frames, and that a change of the motion alone is
 * found in the frames while the settled screens match.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MotionEndToEndTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

  private val harness = TraceHarness(rule)

  @Before
  fun setUp() {
    harness.setUp()
  }

  @After
  fun tearDown() {
    harness.tearDown()
  }

  @Test
  fun composeSlideIsSampledEvery48MsUntilItEnds() {
    val step = capture { slidingPanel(it, fraction = SLIDE_FRACTION) }.steps.single()

    val frames = step.frames
    assertThat(frames.size).isAtLeast(4)
    assertThat(frames.size).isLessThan(FrameSampling.DEFAULT_MAX)
    assertThat(frames.first().offsetMs).isEqualTo(0L)
    for ((index, frame) in frames.withIndex()) {
      assertThat(frame.offsetMs).isAtLeast(index * FrameSampling.DEFAULT_INTERVAL_MS)
    }
    // The panel comes in from the right and stops where the settled screen has it.
    val lefts = frames.mapNotNull { panelLeft(it) }
    assertThat(lefts.size).isAtLeast(3)
    for (i in 1 until lefts.size) assertThat(lefts[i]).isAtMost(lefts[i - 1])
    assertThat(lefts.first()).isGreaterThan(lefts.last())
    val settled = checkNotNull(step.settled) { "The step has no settled screen" }
    val panelLeft =
      checkNotNull(textLeft(settled.state.aspects, PANEL)) { "Settled screen has no PANEL text" }
    assertThat(lefts.last()).isAtLeast(panelLeft)
    // The last frame kept still moves: the frames that show the settled screen are dropped.
    assertThat(frames.last().capture.state).isNotEqualTo(settled.state)
  }

  /**
   * A fade alone, through the block-form layer of `AnimatedVisibility`, is seen in the opacity of
   * the faded text on Compose 1.13 and later; before, the text has no opacity in any frame
   * (docs/limitation.md, "Fades through a graphics layer").
   */
  @Test
  fun composeFadeIsSeenInTheOpacityFromCompose113() {
    val step = capture { fadingPanel(it) }.steps.single()

    val opacities = step.frames.mapNotNull { panelOpacity(it) }
    if (LayoutNodeBridge.readsEveryLayerAlpha) {
      assertThat(opacities.size).isAtLeast(3)
      for (i in 1 until opacities.size) assertThat(opacities[i]).isAtLeast(opacities[i - 1])
      assertThat(opacities.first()).isLessThan(opacities.last())
    } else {
      assertThat(opacities).isEmpty()
    }
  }

  @Test
  fun rerunSamplesTheSameFrames() {
    val first = capture { slidingPanel(it, fraction = SLIDE_FRACTION) }
    val second = capture { slidingPanel(it, fraction = SLIDE_FRACTION) }

    assertThat(TraceJson.read(TraceJson.write(first))).isEqualTo(first)
    val motion = FrameDiff.diff(listOf(first), listOf(second))
    assertThat(motion.single().firstDifference).isNull()
  }

  @Test
  fun changedMotionIsFoundInTheFramesWhileTheSettledScreensMatch() {
    val before = capture { slidingPanel(it, fraction = SLIDE_FRACTION) }
    val after = capture { slidingPanel(it, fraction = 0.25f) }

    val beforeSettled =
      checkNotNull(before.steps.single().settled) { "Before step has no settled screen" }
    val afterSettled =
      checkNotNull(after.steps.single().settled) { "After step has no settled screen" }
    val settled = Diff.diff(beforeSettled, afterSettled)
    assertThat(settled.verdict).isEqualTo(Verdict.MATCHED)
    val first =
      checkNotNull(FrameDiff.diff(listOf(before), listOf(after)).single().firstDifference) {
        "Expected a frame difference"
      }
    assertThat(first.offsetMs).isAtMost(FrameSampling.DEFAULT_INTERVAL_MS)
    assertThat(FrameDiff.differences(first).joinToString()).contains("'PANEL'")
  }

  @Test
  fun openingAnimationIsSampledBeforeTheScreenFirstSettles() {
    val trace = capture { enteringPanel(it) }

    val lefts = trace.initialFrames.mapNotNull { textLeft(it, "ENTERING") }
    assertThat(lefts.size).isAtLeast(3)
    for (i in 1 until lefts.size) assertThat(lefts[i]).isAtMost(lefts[i - 1])
    assertThat(TraceJson.read(TraceJson.write(trace)).initialFrames).isEqualTo(trace.initialFrames)
    val opening = FrameDiff.diff(listOf(trace), listOf(trace)).first()
    assertThat(opening.step).isEqualTo(FrameDiff.OPENING)
    assertThat(opening.name).isEqualTo("opening")
    assertThat(opening.firstDifference).isNull()
  }

  @Test
  fun dragIsSampledWhileTheFingerMoves() {
    val drag = UiAction.Drag(UiTarget(text = "BOX"), DragSpec(dxDp = 120f))
    val trace =
      harness.run("drag", listOf(drag), extras = CaptureExtras(frames = FrameSampling())) {
        draggableBox(it)
      }

    val step = trace.steps.single()
    val lefts = step.gestureFrames.mapNotNull { textLeft(it, "BOX") }
    // Moves every 16 ms: a frame at the first move (16 ms) and then every 48 ms after
    // ACTION_DOWN (48, 96, 144, ... ms), up to the frame limit.
    assertThat(lefts.size).isAtLeast(3)
    for (i in 1 until lefts.size) assertThat(lefts[i]).isAtLeast(lefts[i - 1])
    assertThat(lefts.last()).isGreaterThan(lefts.first())
    assertThat(TraceJson.read(TraceJson.write(trace))).isEqualTo(trace)
    val phases = FrameDiff.diff(listOf(trace), listOf(trace)).map { it.name }
    assertThat(phases).contains("step 0 gesture")
  }

  @Test
  fun viewValueAnimatorIsSampled() {
    val step = capture { animatedView(it) }.steps.single()

    val lefts = step.frames.mapNotNull { frame -> textLeft(frame, MOVING) }
    assertThat(lefts.size).isAtLeast(3)
    assertThat(lefts.last()).isGreaterThan(lefts.first())
  }

  @Test
  fun stepThatMovesNothingRecordsNoFrame() {
    val step = capture { staticScreen(it) }.steps.single()

    assertThat(step.settled).isNotNull()
    assertThat(step.frames).isEmpty()
  }

  /**
   * A step whose screen changes at once, with no motion between two frames, keeps no frame: the one
   * frame before the change is followed only by frames of the settled screen.
   */
  @Test
  fun stepThatChangesAtOnceRecordsNoFrame() {
    val step = capture { instantScreen(it) }.steps.single()

    val settled = checkNotNull(step.settled) { "The step has no settled screen" }
    assertThat(textLeft(settled.state.aspects, SHOWN)).isNotNull()
    assertThat(step.frames).isEmpty()
  }

  @Test
  fun endlessAnimationStopsAtTheCap() {
    val sampling = FrameSampling(intervalMs = 48, max = 5)
    val trace =
      harness.run("endless", listOf(SHOW), extras = CaptureExtras(frames = sampling)) {
        endless(it)
      }

    // The sampling stops at the cap; the settle after it is bounded as before.
    assertThat(trace.steps.single().frames).hasSize(5)
  }

  /**
   * An app-driven `LaunchedEffect { while (true) { animatable.animateTo(...) } }` loop is not
   * cancelled by `InfiniteAnimationPolicy`, so bounded settling leaves every step `UNVERIFIED`.
   * With `settleDurationMs` in a Compose-to-Compose comparison, both sides advance by the same
   * virtual duration: an equivalent `background` vs `drawBehind` pair matches, while a frozen
   * animation mutant is `UNMATCHED`.
   */
  @Test
  fun continuousAnimatableLoop_capturesAtEqualVirtualTimeInComposeToCompose() {
    assertThrows(IllegalArgumentException::class.java) { CaptureExtras(settleDurationMs = 160L) }

    val unsettled =
      harness.run(
        "loop",
        listOf(SHOW),
        extras = CaptureExtras(comparison = Comparison.COMPOSE_TO_COMPOSE),
      ) {
        continuousAnimatableLoop(it, useDrawBehind = false, frozen = false)
      }
    assertThat(unsettled.steps.single().unverifiedReason).isEqualTo(TraceRunner.STEP_DID_NOT_SETTLE)

    val fixedClock =
      CaptureExtras(comparison = Comparison.COMPOSE_TO_COMPOSE, settleDurationMs = 160L)
    val base =
      harness.run("loop", listOf(SHOW), extras = fixedClock) {
        continuousAnimatableLoop(it, useDrawBehind = false, frozen = false)
      }
    val equivalent =
      harness.run("loop", listOf(SHOW), extras = fixedClock) {
        continuousAnimatableLoop(it, useDrawBehind = true, frozen = false)
      }
    val mutant =
      harness.run("loop", listOf(SHOW), extras = fixedClock) {
        continuousAnimatableLoop(it, useDrawBehind = true, frozen = true)
      }

    assertThat(base.steps.single().settled).isNotNull()
    assertThat(base.steps.single().unverifiedReason).isNull()
    val matched = TraceDiff.diff(base, equivalent)
    assertWithMessage(ReportText.summary(matched))
      .that(matched.developerVerdict)
      .isEqualTo(Verdict.MATCHED)
    assertWithMessage(ReportText.summary(matched)).that(matched.verdict).isEqualTo(Verdict.MATCHED)

    val diff = TraceDiff.diff(base, mutant)
    assertWithMessage(ReportText.summary(diff))
      .that(diff.developerVerdict)
      .isEqualTo(Verdict.UNMATCHED)
  }

  /**
   * When an earlier step settles sooner after a fix, step-start alignment in Compose-to-Compose
   * keeps the next step starting at the exact same virtual time so its motion is not shifted.
   */
  @Test
  fun fasterSettlingEarlierStep_doesNotShiftLaterStepMotionWhenAligned() {
    val actions = listOf(UiAction.Click(UiTarget(text = "Step 1")), SHOW)
    val unaligned =
      CaptureExtras(
        comparison = Comparison.COMPOSE_TO_COMPOSE,
        frames = FrameSampling(stepPeriodMs = 0L),
      )
    val baseUnaligned = harness.run("two", actions, extras = unaligned) { twoStepMotion(it, 320) }
    val fastUnaligned = harness.run("two", actions, extras = unaligned) { twoStepMotion(it, 160) }
    assertThat(baseUnaligned.steps[1].startMs).isNotEqualTo(fastUnaligned.steps[1].startMs)

    val aligned =
      CaptureExtras(
        comparison = Comparison.COMPOSE_TO_COMPOSE,
        frames = FrameSampling(stepPeriodMs = FrameSampling.DEFAULT_STEP_PERIOD_MS),
      )
    val baseAligned = harness.run("two", actions, extras = aligned) { twoStepMotion(it, 320) }
    val fastAligned = harness.run("two", actions, extras = aligned) { twoStepMotion(it, 160) }
    assertThat(baseAligned.steps[1].startMs).isEqualTo(fastAligned.steps[1].startMs)
    val step1Motion =
      FrameDiff.diff(listOf(baseAligned), listOf(fastAligned)).single { it.step == 1 }
    assertThat(step1Motion.firstDifference).isNull()
  }

  @Test
  fun infiniteComposeAnimationRunsWhileFramesAreSampledAndStopsToSettle() {
    val sampling = FrameSampling(intervalMs = 48, max = 14)
    val trace =
      harness.run("pulse", listOf(SHOW), extras = CaptureExtras(frames = sampling)) {
        pulsing(it, startShown = false)
      }

    val step = trace.steps.single()
    // The settle stops the animation, so the step settles and is verified.
    assertThat(step.settled).isNotNull()
    assertThat(step.unverifiedReason).isNull()
    // It runs until the cap: 0 -> 100 px and back every 2 x 300 ms, so the frames go right, then
    // back left. The first frame is taken before "PULSE" is composed.
    assertThat(step.frames).hasSize(14)
    val lefts = step.frames.mapNotNull { textLeft(it, "PULSE") }
    assertThat(lefts.size).isAtLeast(12)
    val far = lefts.indexOf(lefts.max())
    assertThat(far).isGreaterThan(0)
    assertThat(far).isLessThan(lefts.size - 1)
    for (i in 1..far) assertThat(lefts[i]).isAtLeast(lefts[i - 1])
    for (i in far + 1 until lefts.size) assertThat(lefts[i]).isAtMost(lefts[i - 1])
  }

  @Test
  fun infiniteComposeAnimationGivesTheSameFramesOnARerun() {
    val sampling = FrameSampling(intervalMs = 48, max = 8)
    val run = {
      harness.run("pulse", listOf(SHOW), extras = CaptureExtras(frames = sampling)) {
        pulsing(it, startShown = true)
      }
    }
    val first = run()
    val second = run()

    // On the opening screen too, from its launch. The settle of the opening stops it, and it
    // stays where it stopped: "Show" composes nothing new, so the step has no motion.
    assertThat(first.initialFrames).hasSize(8)
    assertThat(first.steps.single().frames).isEmpty()
    for (motion in FrameDiff.diff(listOf(first), listOf(second))) {
      assertThat(motion.firstDifference).isNull()
    }
    val firstSettled =
      checkNotNull(first.steps.single().settled) { "First step has no settled screen" }
    val secondSettled =
      checkNotNull(second.steps.single().settled) { "Second step has no settled screen" }
    val settled = Diff.diff(firstSettled, secondSettled)
    assertThat(settled.verdict).isEqualTo(Verdict.MATCHED)
  }

  @Test
  fun infiniteComposeAnimationStaysStoppedWhenTurnedOff() {
    val sampling = FrameSampling(intervalMs = 48, max = 8, infiniteAnimations = false)
    val trace =
      harness.run("pulse", listOf(SHOW), extras = CaptureExtras(frames = sampling)) {
        pulsing(it, startShown = false)
      }

    // The test rule stops it before its first frame: "PULSE" appears at once and does not move.
    val step = trace.steps.single()
    assertThat(step.settled).isNotNull()
    assertThat(step.frames).isEmpty()
  }

  @Test
  fun snackbarSurvivesBetweenStepsWithDefaultFrameSampling() {
    val actions = listOf(SHOW, UiAction.Click(UiTarget(text = "Undo")))
    val extras = CaptureExtras(comparison = Comparison.COMPOSE_TO_COMPOSE, frames = FrameSampling())
    val base = harness.run("snack", actions, extras = extras) { snackbarScreen(it) }
    val fixed = harness.run("snack", actions, extras = extras) { snackbarScreen(it) }

    assertThat(base.steps[1].resolution)
      .isEqualTo(com.google.uiverification.aspect.TargetResolution.RESOLVED)
    assertThat(fixed.steps[1].resolution)
      .isEqualTo(com.google.uiverification.aspect.TargetResolution.RESOLVED)
    val report = TraceDiff.diff(base, fixed)
    assertThat(report.developerVerdict).isEqualTo(Verdict.MATCHED)
  }

  @Test
  fun snackbarWithInfiniteAnimation_matchesWhenStep0SettlesFasterAndCatchesMutants() {
    val actions = listOf(SHOW, UiAction.Click(UiTarget(text = "Undo")))
    val extras = CaptureExtras(comparison = Comparison.COMPOSE_TO_COMPOSE, frames = FrameSampling())

    // R1 Experiment 1 (Matched pair): Step 0 opens a 4 s Material 3 Snackbar with "Undo" while a
    // rememberInfiniteTransition runs and a finite slide settles after the 960 ms frame-sampling
    // window on base (1500 ms) vs before it on fixed (160 ms), so Step 1 genuinely starts later on
    // base while still under the 4 s Snackbar timeout. Step 1 clicks "Undo" -> "Undo" must stay
    // visible and clickable (MATCHED), and the infinite animation ("PULSE") must have zero drift.
    val base =
      harness.run("snackInf", actions, extras = extras) {
        snackbarWithInfiniteAnimation(it, slideMs = 1500)
      }
    val fast =
      harness.run("snackInf", actions, extras = extras) {
        snackbarWithInfiniteAnimation(it, slideMs = 160)
      }
    assertThat(base.steps[1].resolution)
      .isEqualTo(com.google.uiverification.aspect.TargetResolution.RESOLVED)
    assertThat(fast.steps[1].resolution)
      .isEqualTo(com.google.uiverification.aspect.TargetResolution.RESOLVED)
    assertThat(base.steps[1].startMs).isGreaterThan(fast.steps[1].startMs)
    val matched = TraceDiff.diff(base, fast)
    assertWithMessage(ReportText.summary(matched))
      .that(matched.developerVerdict)
      .isEqualTo(Verdict.MATCHED)
    val step0Frames = FrameDiff.diff(listOf(base), listOf(fast)).single { it.step == 0 }
    val pulseTrajectory = FrameDiff.trajectories(step0Frames).single { it.element == "'PULSE'" }
    assertThat(pulseTrajectory.changed).isFalse()

    // R1 Experiment 2a (Mutant dropping "Undo"): UNMATCHED and Step 1 is UNRESOLVED.
    val noUndo =
      harness.run("snackInf", actions, extras = extras) {
        snackbarWithInfiniteAnimation(it, slideMs = 1500, withUndo = false)
      }
    assertThat(noUndo.steps[1].resolution)
      .isEqualTo(com.google.uiverification.aspect.TargetResolution.UNRESOLVED)
    assertThat(TraceDiff.diff(base, noUndo).developerVerdict).isEqualTo(Verdict.UNMATCHED)

    // R1 Experiment 2b (Mutant changing infinite animation period): FrameDiff catches 'PULSE'
    // drift.
    val slowerPulse =
      harness.run("snackInf", actions, extras = extras) {
        snackbarWithInfiniteAnimation(it, slideMs = 1500, pulseDurationMs = DURATION_MS * 2)
      }
    val mutantStep0 = FrameDiff.diff(listOf(base), listOf(slowerPulse)).single { it.step == 0 }
    val mutantPulse = FrameDiff.trajectories(mutantStep0).single { it.element == "'PULSE'" }
    assertThat(mutantPulse.changed).isTrue()
  }

  @Test
  fun snackbarWithCircularProgressIndicator_andContinuousLoop_survivesFasterStep0() {
    val actions = listOf(SHOW, UiAction.Click(UiTarget(text = "Undo")))
    val defaultExtras =
      CaptureExtras(comparison = Comparison.COMPOSE_TO_COMPOSE, frames = FrameSampling())

    // CircularProgressIndicator (uses rememberInfiniteTransition internally) + 4 s Snackbar.
    val cpiBase =
      harness.run("snackCpi", actions, extras = defaultExtras) {
        snackbarWithSpinner(it, slideMs = 1500)
      }
    val cpiFast =
      harness.run("snackCpi", actions, extras = defaultExtras) {
        snackbarWithSpinner(it, slideMs = 160)
      }
    assertThat(cpiBase.steps[1].resolution)
      .isEqualTo(com.google.uiverification.aspect.TargetResolution.RESOLVED)
    assertThat(cpiFast.steps[1].resolution)
      .isEqualTo(com.google.uiverification.aspect.TargetResolution.RESOLVED)
    assertThat(cpiBase.steps[1].startMs).isGreaterThan(cpiFast.steps[1].startMs)
    assertThat(TraceDiff.diff(cpiBase, cpiFast).developerVerdict).isEqualTo(Verdict.MATCHED)

    // Continuous LaunchedEffect loop under settleDurationMs + 4 s Snackbar.
    val loopExtras =
      CaptureExtras(
        comparison = Comparison.COMPOSE_TO_COMPOSE,
        frames = FrameSampling(),
        settleDurationMs = 400L,
      )
    val loopBase =
      harness.run("snackLoop", actions, extras = loopExtras) {
        snackbarWithContinuousLoop(it, slideMs = 320)
      }
    val loopFast =
      harness.run("snackLoop", actions, extras = loopExtras) {
        snackbarWithContinuousLoop(it, slideMs = 160)
      }
    assertThat(loopBase.steps[1].resolution)
      .isEqualTo(com.google.uiverification.aspect.TargetResolution.RESOLVED)
    assertThat(loopFast.steps[1].resolution)
      .isEqualTo(com.google.uiverification.aspect.TargetResolution.RESOLVED)
    assertThat(loopBase.steps[1].startMs).isEqualTo(loopFast.steps[1].startMs)
    assertThat(TraceDiff.diff(loopBase, loopFast).developerVerdict).isEqualTo(Verdict.MATCHED)
  }

  @Test
  fun settleDurationMsWithStepPeriodMs_keepsInfiniteAnimationAliveAcrossSteps() {
    val actions = listOf(SHOW, SHOW)
    val extras =
      CaptureExtras(
        comparison = Comparison.COMPOSE_TO_COMPOSE,
        frames = FrameSampling(intervalMs = 48, max = 8, stepPeriodMs = 2_000L),
        settleDurationMs = 160L,
      )
    val trace = harness.run("alive", actions, extras = extras) { pulsing(it, startShown = true) }

    assertThat(trace.steps[0].unverifiedReason).isNull()
    assertThat(trace.steps[1].unverifiedReason).isNull()
    assertThat(trace.steps[1].startMs).isEqualTo(2_000L)
    val step1Lefts = trace.steps[1].frames.mapNotNull { textLeft(it, "PULSE") }
    assertThat(step1Lefts.distinct().size).isGreaterThan(1)
  }

  @Test
  fun stepAlignmentGap_advancesUniformlyAndCoversFullSettleBound() {
    val period = FrameSampling.DEFAULT_STEP_PERIOD_MS
    // Uniform progression across every slot boundary (no 0 ms vs 16 ms split on steps k >= 1).
    assertThat(TraceRunner.stepAlignmentGap(0L, period)).isEqualTo(period)
    assertThat(TraceRunner.stepAlignmentGap(16L, period)).isEqualTo(period - 16L)
    assertThat(TraceRunner.stepAlignmentGap(period, period)).isEqualTo(period)
    assertThat(TraceRunner.stepAlignmentGap(period + 16L, period)).isEqualTo(period - 16L)
    // Steps settling at 9.9 s vs 10.1 s (near the 9.6 s settle bound + sampling + touch) land in
    // the same DEFAULT_STEP_PERIOD_MS slot instead of splitting across a 10 s boundary.
    val slot9900 = 9_900L + TraceRunner.stepAlignmentGap(9_900L, period)
    val slot10100 = 10_100L + TraceRunner.stepAlignmentGap(10_100L, period)
    assertThat(slot9900).isEqualTo(period)
    assertThat(slot10100).isEqualTo(period)
    assertThrows(IllegalArgumentException::class.java) { TraceRunner.stepAlignmentGap(0L, 0L) }
    assertThrows(IllegalArgumentException::class.java) { TraceRunner.stepAlignmentGap(0L, -100L) }
  }

  private fun snackbarWithInfiniteAnimation(
    activity: ComponentActivity,
    slideMs: Int,
    pulseDurationMs: Int = DURATION_MS,
    withUndo: Boolean = true,
  ): TraceScenario =
    TraceScenario(
      harness.mountCompose(activity) {
        val snackbarHostState = remember { SnackbarHostState() }
        val scope = rememberCoroutineScope()
        var shown by remember { mutableStateOf(false) }
        var undone by remember { mutableStateOf(false) }
        Column {
          Text(
            SHOW_TEXT,
            Modifier.clickable {
              shown = true
              scope.launch {
                val result =
                  snackbarHostState.showSnackbar(
                    message = "Deleted",
                    actionLabel = if (withUndo) "Undo" else null,
                    duration = SnackbarDuration.Short,
                  )
                if (result == androidx.compose.material3.SnackbarResult.ActionPerformed) {
                  undone = true
                }
              }
            },
          )
          AnimatedVisibility(
            visible = shown,
            enter =
              slideInHorizontally(tween(slideMs, easing = LinearEasing)) {
                (it * SLIDE_FRACTION).roundToInt()
              },
          ) {
            Text("SLIDER")
          }
          if (shown) {
            val transition = rememberInfiniteTransition(label = "pulse")
            val x by
              transition.animateFloat(
                initialValue = 0f,
                targetValue = 100f,
                animationSpec =
                  infiniteRepeatable(
                    tween(pulseDurationMs, easing = LinearEasing),
                    RepeatMode.Reverse,
                  ),
                label = "x",
              )
            Text("PULSE", Modifier.offset { IntOffset(x.roundToInt(), 0) })
          }
          if (undone) Text("Restored")
          SnackbarHost(hostState = snackbarHostState)
        }
      }
    )

  private fun snackbarWithSpinner(activity: ComponentActivity, slideMs: Int): TraceScenario =
    TraceScenario(
      harness.mountCompose(activity) {
        val snackbarHostState = remember { SnackbarHostState() }
        val scope = rememberCoroutineScope()
        var shown by remember { mutableStateOf(false) }
        var undone by remember { mutableStateOf(false) }
        Column {
          Text(
            SHOW_TEXT,
            Modifier.clickable {
              shown = true
              scope.launch {
                val result =
                  snackbarHostState.showSnackbar(
                    message = "Deleted",
                    actionLabel = "Undo",
                    duration = SnackbarDuration.Short,
                  )
                if (result == androidx.compose.material3.SnackbarResult.ActionPerformed) {
                  undone = true
                }
              }
            },
          )
          AnimatedVisibility(
            visible = shown,
            enter =
              slideInHorizontally(tween(slideMs, easing = LinearEasing)) {
                (it * SLIDE_FRACTION).roundToInt()
              },
          ) {
            Text("SLIDER")
          }
          if (shown) CircularProgressIndicator()
          if (undone) Text("Restored")
          SnackbarHost(hostState = snackbarHostState)
        }
      }
    )

  private fun snackbarWithContinuousLoop(activity: ComponentActivity, slideMs: Int): TraceScenario =
    TraceScenario(
      harness.mountCompose(activity) {
        val snackbarHostState = remember { SnackbarHostState() }
        val scope = rememberCoroutineScope()
        val offset = remember { Animatable(0f) }
        var shown by remember { mutableStateOf(false) }
        var undone by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
          while (true) {
            offset.animateTo(100f, tween(320, easing = LinearEasing))
            offset.animateTo(0f, tween(320, easing = LinearEasing))
          }
        }
        Column {
          Text(
            SHOW_TEXT,
            Modifier.clickable {
              shown = true
              scope.launch {
                val result =
                  snackbarHostState.showSnackbar(
                    message = "Deleted",
                    actionLabel = "Undo",
                    duration = SnackbarDuration.Short,
                  )
                if (result == androidx.compose.material3.SnackbarResult.ActionPerformed) {
                  undone = true
                }
              }
            },
          )
          AnimatedVisibility(
            visible = shown,
            enter =
              slideInHorizontally(tween(slideMs, easing = LinearEasing)) {
                (it * SLIDE_FRACTION).roundToInt()
              },
          ) {
            Text("SLIDER")
          }
          Text("LOOP", Modifier.offset { IntOffset(offset.value.roundToInt(), 0) })
          if (undone) Text("Restored")
          SnackbarHost(hostState = snackbarHostState)
        }
      }
    )

  @Test
  fun settleDurationMs_handlesLayoutMutatingLoopAndTextField() {
    val extras = CaptureExtras(comparison = Comparison.COMPOSE_TO_COMPOSE, settleDurationMs = 160L)
    val base =
      harness.run("field", listOf(SHOW), extras = extras) { continuousLayoutLoopWithField(it) }
    val fixed =
      harness.run("field", listOf(SHOW), extras = extras) { continuousLayoutLoopWithField(it) }

    assertThat(base.initial.probed?.restored).isTrue()
    assertThat(fixed.initial.probed?.restored).isTrue()
    assertThat(TraceDiff.diff(base, fixed).developerVerdict).isEqualTo(Verdict.MATCHED)
  }

  @Test
  fun settleDurationMs_handlesCircularProgressIndicator() {
    val extras = CaptureExtras(comparison = Comparison.COMPOSE_TO_COMPOSE, settleDurationMs = 160L)
    val base =
      harness.run("spinner", listOf(SHOW), extras = extras) {
        TraceScenario(
          harness.mountCompose(it) {
            Column {
              Text(SHOW_TEXT, Modifier.clickable {})
              CircularProgressIndicator()
            }
          }
        )
      }
    val fixed =
      harness.run("spinner", listOf(SHOW), extras = extras) {
        TraceScenario(
          harness.mountCompose(it) {
            Column {
              Text(SHOW_TEXT, Modifier.clickable {})
              CircularProgressIndicator()
            }
          }
        )
      }

    assertThat(TraceDiff.diff(base, fixed).developerVerdict).isEqualTo(Verdict.MATCHED)
  }

  private fun snackbarScreen(activity: ComponentActivity): TraceScenario =
    TraceScenario(
      harness.mountCompose(activity) {
        val snackbarHostState = remember { SnackbarHostState() }
        val scope = rememberCoroutineScope()
        var undone by remember { mutableStateOf(false) }
        Column {
          Text(
            SHOW_TEXT,
            Modifier.clickable {
              scope.launch {
                val result =
                  snackbarHostState.showSnackbar(
                    message = "Deleted",
                    actionLabel = "Undo",
                    duration = SnackbarDuration.Short,
                  )
                if (result == androidx.compose.material3.SnackbarResult.ActionPerformed) {
                  undone = true
                }
              }
            },
          )
          if (undone) Text("Restored")
          SnackbarHost(hostState = snackbarHostState)
        }
      }
    )

  private fun continuousLayoutLoopWithField(activity: ComponentActivity): TraceScenario =
    TraceScenario(
      harness.mountCompose(activity) {
        val offset = remember { Animatable(0f) }
        var value by remember { mutableStateOf("hello") }
        var clicks by remember { mutableIntStateOf(0) }
        LaunchedEffect(Unit) {
          while (true) {
            offset.animateTo(40f, tween(320, easing = LinearEasing))
            offset.animateTo(0f, tween(320, easing = LinearEasing))
          }
        }
        Column {
          Text(SHOW_TEXT, Modifier.clickable { clicks++ })
          Text("Clicks: $clicks")
          BasicTextField(value = value, onValueChange = { value = it })
          Text("MOVER", Modifier.offset { IntOffset(offset.value.roundToInt(), 0) })
        }
      }
    )

  private fun capture(build: (ComponentActivity) -> TraceScenario): TraceCapture =
    harness.run("show", listOf(SHOW), extras = CaptureExtras(frames = FrameSampling())) {
      build(it)
    }

  private fun panelLeft(frame: FrameCapture): Int? = textLeft(frame.capture.state.aspects, PANEL)

  private fun textLeft(frame: FrameCapture, text: String): Int? =
    textLeft(frame.capture.state.aspects, text)

  private fun textLeft(aspects: List<Aspect>, text: String): Int? =
    aspects
      .filterIsInstance<TextAspect>()
      .firstOrNull { it.text == text }
      ?.bounds
      ?.left
      ?.roundToInt()

  /** "Show" slides "PANEL" in from [fraction] of its width, fading it in, over 300 ms. */
  private fun slidingPanel(activity: ComponentActivity, fraction: Float): TraceScenario =
    TraceScenario(
      harness.mountCompose(activity) {
        var shown by remember { mutableStateOf(false) }
        Column {
          Text(SHOW_TEXT, Modifier.clickable { shown = true })
          AnimatedVisibility(
            visible = shown,
            enter =
              slideInHorizontally(tween(DURATION_MS, easing = LinearEasing)) { width ->
                (width * fraction).roundToInt()
              } + fadeIn(tween(DURATION_MS, easing = LinearEasing)),
          ) {
            Text(PANEL)
          }
        }
      }
    )

  private fun panelOpacity(frame: FrameCapture): Float? =
    frame.capture.state.aspects
      .filterIsInstance<TextAspect>()
      .firstOrNull { it.text == PANEL }
      ?.opacity

  /** "Show" fades "PANEL" in over 300 ms, without moving it. */
  private fun fadingPanel(activity: ComponentActivity): TraceScenario =
    TraceScenario(
      harness.mountCompose(activity) {
        var shown by remember { mutableStateOf(false) }
        Column {
          Text(SHOW_TEXT, Modifier.clickable { shown = true })
          AnimatedVisibility(
            visible = shown,
            enter = fadeIn(tween(DURATION_MS, easing = LinearEasing)),
          ) {
            Text(PANEL)
          }
        }
      }
    )

  /** "ENTERING" slides in from the right as the screen opens, over 300 ms; "Show" does nothing. */
  private fun enteringPanel(activity: ComponentActivity): TraceScenario =
    TraceScenario(
      harness.mountCompose(activity) {
        val state = remember { MutableTransitionState(false).apply { targetState = true } }
        Column {
          Text(SHOW_TEXT, Modifier.clickable {})
          AnimatedVisibility(
            visibleState = state,
            enter = slideInHorizontally(tween(DURATION_MS, easing = LinearEasing)) { it },
          ) {
            Text("ENTERING")
          }
        }
      }
    )

  /** "BOX" follows a horizontal drag. */
  private fun draggableBox(activity: ComponentActivity): TraceScenario =
    TraceScenario(
      harness.mountCompose(activity) {
        var x by remember { mutableStateOf(0f) }
        Text(
          "BOX",
          Modifier.offset { IntOffset(x.roundToInt(), 0) }
            .draggable(rememberDraggableState { x += it }, Orientation.Horizontal),
        )
      }
    )

  /** "Show" moves "MOVING" 100 px right with a `ValueAnimator` over 300 ms. */
  private fun animatedView(activity: ComponentActivity): TraceScenario {
    val moving = TextView(activity).apply { text = MOVING }
    val show =
      TextView(activity).apply {
        text = SHOW_TEXT
        setOnClickListener {
          ValueAnimator.ofFloat(0f, 100f).apply {
            duration = DURATION_MS.toLong()
            addUpdateListener { moving.translationX = it.animatedValue as Float }
            start()
          }
        }
      }
    val column =
      LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(AndroidColor.WHITE)
        addView(show, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        addView(moving, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
      }
    val frame = FrameLayout(activity)
    frame.addView(column, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP))
    return TraceScenario(harness.mountView(activity, frame))
  }

  /** "Show" shows a text at once, with no animation. */
  private fun instantScreen(activity: ComponentActivity): TraceScenario =
    TraceScenario(
      harness.mountCompose(activity) {
        var shown by remember { mutableStateOf(false) }
        Column {
          Text(SHOW_TEXT, Modifier.clickable { shown = true })
          if (shown) Text(SHOWN)
        }
      }
    )

  /** "Show" changes nothing on the screen. */
  private fun staticScreen(activity: ComponentActivity): TraceScenario =
    TraceScenario(harness.mountCompose(activity) { Text(SHOW_TEXT, Modifier.clickable {}) })

  /**
   * "PULSE" moves 100 px right and back with an infinite Compose transition, 300 ms each way. It is
   * on the screen from the launch with [startShown]; else "Show" shows it.
   */
  private fun pulsing(activity: ComponentActivity, startShown: Boolean): TraceScenario =
    TraceScenario(
      harness.mountCompose(activity) {
        var shown by remember { mutableStateOf(startShown) }
        Column {
          Text(SHOW_TEXT, Modifier.clickable { shown = true })
          if (shown) {
            val transition = rememberInfiniteTransition(label = "pulse")
            val x by
              transition.animateFloat(
                initialValue = 0f,
                targetValue = 100f,
                animationSpec =
                  infiniteRepeatable(tween(DURATION_MS, easing = LinearEasing), RepeatMode.Reverse),
                label = "x",
              )
            Text("PULSE", Modifier.offset { IntOffset(x.roundToInt(), 0) })
          }
        }
      }
    )

  /**
   * Step 1 triggers a finite slide of [step1DurationMs], and "Show" reveals an infinite pulsing
   * text whose motion depends on the virtual clock.
   */
  private fun twoStepMotion(activity: ComponentActivity, step1DurationMs: Int): TraceScenario =
    TraceScenario(
      harness.mountCompose(activity) {
        var step1 by remember { mutableStateOf(false) }
        var step2 by remember { mutableStateOf(false) }
        Column {
          Text("Step 1", Modifier.clickable { step1 = true })
          AnimatedVisibility(
            visible = step1,
            enter =
              slideInHorizontally(tween(step1DurationMs, easing = LinearEasing)) {
                (it * SLIDE_FRACTION).roundToInt()
              },
          ) {
            Text("FIRST")
          }
          Text(SHOW_TEXT, Modifier.clickable { step2 = true })
          if (step2) {
            val transition = rememberInfiniteTransition(label = "pulse")
            val x by
              transition.animateFloat(
                initialValue = 0f,
                targetValue = 100f,
                animationSpec =
                  infiniteRepeatable(tween(DURATION_MS, easing = LinearEasing), RepeatMode.Reverse),
                label = "x",
              )
            Text("PULSE", Modifier.offset { IntOffset(x.roundToInt(), 0) })
          }
        }
      }
    )

  /**
   * An app-driven `LaunchedEffect { while (true) { animateTo(...) } }` loop that changes a box's
   * color continuously, plus a clickable counter so a trace step exercises interaction too.
   */
  private fun continuousAnimatableLoop(
    activity: ComponentActivity,
    useDrawBehind: Boolean,
    frozen: Boolean,
  ): TraceScenario =
    TraceScenario(
      harness.mountCompose(activity) {
        val progress = remember { Animatable(0f) }
        var clicks by remember { mutableIntStateOf(0) }
        LaunchedEffect(Unit) {
          while (true) {
            progress.animateTo(1f, tween(320, easing = LinearEasing))
            progress.animateTo(0f, tween(320, easing = LinearEasing))
          }
        }
        val colorFor: () -> Color = {
          val t = if (frozen) 0f else progress.value
          lerp(Color(0xFF1E88E5), Color(0xFFE53935), t)
        }
        Column {
          Text(SHOW_TEXT, Modifier.clickable { clicks++ })
          Text("Clicks: $clicks")
          val boxModifier =
            if (useDrawBehind) {
              Modifier.size(80.dp).drawBehind { drawRect(colorFor()) }
            } else {
              Modifier.size(80.dp).background(colorFor())
            }
          Box(boxModifier)
        }
      }
    )

  /** "Show" starts a View animation that never ends: "SPINNER" moves back and forth. */
  private fun endless(activity: ComponentActivity): TraceScenario {
    var animator: ValueAnimator? = null
    val spinner = TextView(activity).apply { text = "SPINNER" }
    val show =
      TextView(activity).apply {
        text = SHOW_TEXT
        setOnClickListener {
          animator?.cancel()
          animator =
            ValueAnimator.ofFloat(0f, 100f).apply {
              duration = DURATION_MS.toLong()
              repeatCount = ValueAnimator.INFINITE
              repeatMode = ValueAnimator.REVERSE
              addUpdateListener { spinner.translationX = it.animatedValue as Float }
              start()
            }
        }
      }
    val column =
      LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(AndroidColor.WHITE)
        addView(show, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        addView(spinner, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
      }
    return TraceScenario(harness.mountView(activity, column), close = { animator?.cancel() })
  }

  private companion object {
    const val DURATION_MS = 300
    /** The text of the control that starts the motion of each screen. */
    const val SHOW_TEXT = "Show"
    /** The text that slides in, and the one that a View animator moves. */
    const val PANEL = "PANEL"
    const val MOVING = "MOVING"
    /** The text that "Show" shows at once. */
    const val SHOWN = "SHOWN"
    /** How far out of place the panel starts, as a fraction of its width. */
    const val SLIDE_FRACTION = 0.75f
    val SHOW = UiAction.Click(UiTarget(text = SHOW_TEXT))
  }
}
