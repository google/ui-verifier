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

import androidx.activity.ComponentActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.Crossfade
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateBounds
import androidx.compose.animation.animateColor
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.repeatable
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.Comparison
import com.google.uiverification.aspect.FrameCapture
import com.google.uiverification.aspect.SwipeDirection
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TraceCapture
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.aspect.UnverifiedAspect
import com.google.uiverification.capture.CaptureExtras
import com.google.uiverification.capture.FrameSampling
import com.google.uiverification.capture.TraceScenario
import com.google.uiverification.diff.FrameDiff
import com.google.uiverification.diff.StepFrames
import com.google.uiverification.diff.TraceDiff
import com.google.uiverification.diff.Verdict
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * R1 empirical corner-case experiment matrix for Compose-to-Compose animation verification
 * (docs/regression_motion.md, docs/TODO.md).
 *
 * Measures how the current capture and [FrameDiff] pipeline behaves on real Compose animations:
 * 1. Under-damped `spring` overshoot vs critically damped `spring`
 * 2. Core Compose animation families (`AnimatedContent`, `animateContentSize`, `updateTransition`
 *    with `animateDp` + `animateColor`, `LazyColumn` + `animateItem`, `repeatable`, `snap`,
 *    `HorizontalPager`, `graphicsLayer` scale, `graphicsLayer` rotationZ)
 * 3. Repeated & dynamic element identity in `FrameDiff.samples()`
 * 4. Mixed finite + continuous animations on one screen (`CircularProgressIndicator` and
 *    `LaunchedEffect` `Animatable` loops with `settleDurationMs`)
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AnimationCornerCaseExperimentTest {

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

  // ---------------------------------------------------------------------------
  // 1. Under-damped spring bounce vs critically damped spring
  // ---------------------------------------------------------------------------

  @Test
  fun exp1_underDampedSpringBounce_matchedAndMutant() {
    val lowBouncy1 = capture { springBox(it, Spring.DampingRatioLowBouncy) }
    val lowBouncy2 = capture { springBox(it, Spring.DampingRatioLowBouncy) }
    val noBouncy = capture { springBox(it, Spring.DampingRatioNoBouncy) }

    val matchedStep = FrameDiff.diff(listOf(lowBouncy1), listOf(lowBouncy2)).single()
    val matchedFaults = FrameDiff.invariantFaults(matchedStep)
    println(
      "[EXP1-SPRING] matched: frames=${matchedStep.frames.size}, " +
        "firstDiff=${matchedStep.firstDifference?.offsetMs}, faults=$matchedFaults"
    )
    assertThat(matchedStep.frames.size).isAtLeast(3)
    assertThat(matchedStep.firstDifference).isNull()
    assertThat(matchedFaults).isEmpty()

    val mutantStep = FrameDiff.diff(listOf(noBouncy), listOf(lowBouncy1)).single()
    val mutantFaults = FrameDiff.invariantFaults(mutantStep)
    println(
      "[EXP1-SPRING] mutant (NoBouncy vs LowBouncy): frames=${mutantStep.frames.size}, " +
        "firstDiff=${mutantStep.firstDifference?.offsetMs}, faults=$mutantFaults"
    )
    assertThat(mutantStep.firstDifference).isNotNull()
    assertThat(mutantFaults).isNotEmpty()
  }

  // ---------------------------------------------------------------------------
  // 2a. AnimatedContent (slideInVertically + SizeTransform)
  // ---------------------------------------------------------------------------

  @Test
  fun exp2a_animatedContent_matchedAndMutant() {
    val base1 = capture { animatedContentScreen(it, durationMs = 300) }
    val base2 = capture { animatedContentScreen(it, durationMs = 300) }
    val mutant = capture { animatedContentScreen(it, durationMs = 150) }

    val matched = FrameDiff.diff(listOf(base1), listOf(base2)).single()
    val diff = FrameDiff.diff(listOf(base1), listOf(mutant)).single()
    logComparison("EXP2A-ANIMATED_CONTENT", matched, diff)

    assertThat(matched.frames.size).isAtLeast(3)
    assertThat(matched.firstDifference).isNull()
    assertThat(diff.firstDifference).isNotNull()
  }

  // ---------------------------------------------------------------------------
  // 2b. Modifier.animateContentSize()
  // ---------------------------------------------------------------------------

  @Test
  fun exp2b_animateContentSize_matchedAndMutant() {
    val base1 = capture { animateContentSizeScreen(it, durationMs = 300) }
    val base2 = capture { animateContentSizeScreen(it, durationMs = 300) }
    val mutant = capture { animateContentSizeScreen(it, durationMs = 150) }

    val matched = FrameDiff.diff(listOf(base1), listOf(base2)).single()
    val diff = FrameDiff.diff(listOf(base1), listOf(mutant)).single()
    logComparison("EXP2B-ANIMATE_CONTENT_SIZE", matched, diff)

    assertThat(matched.frames.size).isAtLeast(3)
    assertThat(matched.firstDifference).isNull()
    assertThat(diff.firstDifference).isNotNull()
  }

  // ---------------------------------------------------------------------------
  // 2c. updateTransition: animateDp + animateColor (size + background color)
  // ---------------------------------------------------------------------------

  @Test
  fun exp2c_updateTransitionDpAndColor_matchedAndMutants() {
    val base1 = capture { updateTransitionScreen(it, durationMs = 300, targetColor = Color.Red) }
    val base2 = capture { updateTransitionScreen(it, durationMs = 300, targetColor = Color.Red) }
    val durationMutant = capture {
      updateTransitionScreen(it, durationMs = 150, targetColor = Color.Red)
    }
    val colorMutant = capture {
      updateTransitionScreen(it, durationMs = 300, targetColor = Color.Green)
    }

    val matched = FrameDiff.diff(listOf(base1), listOf(base2)).single()
    val diffDuration = FrameDiff.diff(listOf(base1), listOf(durationMutant)).single()
    val diffColor = FrameDiff.diff(listOf(base1), listOf(colorMutant)).single()
    logComparison("EXP2C-UPDATE_TRANSITION-DURATION", matched, diffDuration)
    logComparison("EXP2C-UPDATE_TRANSITION-COLOR", matched, diffColor)

    assertThat(matched.frames.size).isAtLeast(3)
    assertThat(matched.firstDifference).isNull()
    assertThat(diffDuration.firstDifference).isNotNull()
    assertThat(diffColor.firstDifference).isNotNull()
  }

  // ---------------------------------------------------------------------------
  // 2d. LazyColumn + Modifier.animateItem()
  // ---------------------------------------------------------------------------

  @Test
  fun exp2d_lazyColumnAnimateItem_matchedAndMutant() {
    val base1 = capture { lazyColumnAnimateItemScreen(it, useAnimateItem = true) }
    val base2 = capture { lazyColumnAnimateItemScreen(it, useAnimateItem = true) }
    val mutant = capture { lazyColumnAnimateItemScreen(it, useAnimateItem = false) }

    val matchedSteps = FrameDiff.diff(listOf(base1), listOf(base2))
    val diffSteps = FrameDiff.diff(listOf(base1), listOf(mutant))
    println(
      "[EXP2D-LAZY_ANIMATE_ITEM] base1Frames=${base1.steps.single().frames.size}, " +
        "mutantFrames=${mutant.steps.single().frames.size}, " +
        "matchedSteps=${matchedSteps.size}, diffSteps=${diffSteps.size}"
    )
    if (matchedSteps.isNotEmpty() && diffSteps.isNotEmpty()) {
      logComparison("EXP2D-LAZY_ANIMATE_ITEM", matchedSteps.single(), diffSteps.single())
    }
    assertThat(matchedSteps).isNotEmpty()
    assertThat(matchedSteps.single().firstDifference).isNull()
    assertThat(diffSteps).isNotEmpty()
    assertThat(diffSteps.single().firstDifference).isNotNull()
  }

  // ---------------------------------------------------------------------------
  // 2e. repeatable(iterations = 2, animation = tween(160), RepeatMode.Reverse)
  // ---------------------------------------------------------------------------

  @Test
  fun exp2e_repeatableFinite_matchedAndMutant() {
    val base1 = capture { repeatableScreen(it, iterations = 2) }
    val base2 = capture { repeatableScreen(it, iterations = 2) }
    val mutant = capture { repeatableScreen(it, iterations = 3) }

    assertThat(base1.steps.single().settled).isNotNull()
    assertThat(base1.steps.single().unverifiedReason).isNull()
    assertThat(mutant.steps.single().settled).isNotNull()

    val matched = FrameDiff.diff(listOf(base1), listOf(base2)).single()
    val diff = FrameDiff.diff(listOf(base1), listOf(mutant)).single()
    val matchedFaults = FrameDiff.invariantFaults(matched)
    val diffFaults = FrameDiff.invariantFaults(diff)
    logComparison("EXP2E-REPEATABLE", matched, diff)
    println("[EXP2E-REPEATABLE] matchedFaults=$matchedFaults, diffFaults=$diffFaults")

    assertThat(matched.frames.size).isAtLeast(3)
    assertThat(matched.firstDifference).isNull()
    assertThat(matchedFaults).isEmpty()
    assertThat(diff.firstDifference).isNotNull()
  }

  // ---------------------------------------------------------------------------
  // 2f. snap(delayMillis = 150) vs snap(delayMillis = 50)
  // ---------------------------------------------------------------------------

  @Test
  fun exp2f_snapDelayedJump_matchedAndMutant() {
    val base1 = capture { snapScreen(it, delayMillis = 150) }
    val base2 = capture { snapScreen(it, delayMillis = 150) }
    val mutant = capture { snapScreen(it, delayMillis = 50) }

    val baseLefts = base1.steps.single().frames.map { "${it.offsetMs}ms:${textLeft(it, "SNAP")}" }
    val mutantLefts =
      mutant.steps.single().frames.map { "${it.offsetMs}ms:${textLeft(it, "SNAP")}" }
    println("[EXP2F-SNAP] base1=$baseLefts")
    println("[EXP2F-SNAP] mutant=$mutantLefts")

    val matched = FrameDiff.diff(listOf(base1), listOf(base2)).single()
    val diff = FrameDiff.diff(listOf(base1), listOf(mutant)).single()
    logComparison("EXP2F-SNAP", matched, diff)

    assertThat(matched.firstDifference).isNull()
    assertThat(diff.firstDifference).isNotNull()
  }

  // ---------------------------------------------------------------------------
  // 2g. HorizontalPager (swipe gesture + fling settle)
  // ---------------------------------------------------------------------------

  @Test
  fun exp2g_horizontalPagerSwipeAndFling_matchedAndMutant() {
    val swipe = UiAction.Swipe(UiTarget(text = "Page 0"), SwipeDirection.START)
    val base1 = capture(listOf(swipe)) { horizontalPagerScreen(it, snapDurationMs = 300) }
    val base2 = capture(listOf(swipe)) { horizontalPagerScreen(it, snapDurationMs = 300) }
    val mutant = capture(listOf(swipe)) { horizontalPagerScreen(it, snapDurationMs = 100) }

    val matchedSteps = FrameDiff.diff(listOf(base1), listOf(base2))
    val diffSteps = FrameDiff.diff(listOf(base1), listOf(mutant))
    println(
      "[EXP2G-PAGER] base1 gestureFrames=${base1.steps.single().gestureFrames.size}, " +
        "settleFrames=${base1.steps.single().frames.size}, " +
        "mutant settleFrames=${mutant.steps.single().frames.size}"
    )
    for (s in matchedSteps) {
      println(
        "[EXP2G-PAGER] matched ${s.name}: frames=${s.frames.size}, " +
          "firstDiff=${s.firstDifference?.offsetMs}"
      )
      assertThat(s.firstDifference).isNull()
    }
    var sawMutantDiff = false
    for (s in diffSteps) {
      println(
        "[EXP2G-PAGER] mutant ${s.name}: frames=${s.frames.size}, " +
          "firstDiff=${s.firstDifference?.offsetMs}, " +
          "diffs=${s.firstDifference?.let { FrameDiff.differences(it).take(3) }}"
      )
      if (s.firstDifference != null) sawMutantDiff = true
    }
    assertThat(matchedSteps).isNotEmpty()
    assertThat(sawMutantDiff).isTrue()
  }

  // ---------------------------------------------------------------------------
  // 2h. Modifier.graphicsLayer { scaleX = s; scaleY = s }
  // ---------------------------------------------------------------------------

  @Test
  fun exp2h_graphicsLayerScale_boxOnlyAndWithText() {
    // 1) Pure Box (DrawableAspect only, no Text inside): scaleX/scaleY works cleanly!
    val boxBase1 = capture { scaleBoxScreen(it, targetScale = 1.5f, includeText = false) }
    val boxBase2 = capture { scaleBoxScreen(it, targetScale = 1.5f, includeText = false) }
    val boxMutant = capture { scaleBoxScreen(it, targetScale = 1.2f, includeText = false) }

    val boxMatched = FrameDiff.diff(listOf(boxBase1), listOf(boxBase2)).single()
    val boxDiff = FrameDiff.diff(listOf(boxBase1), listOf(boxMutant)).single()
    logComparison("EXP2H-SCALE-BOX_ONLY", boxMatched, boxDiff)

    assertThat(boxMatched.frames.size).isAtLeast(3)
    assertThat(boxMatched.firstDifference).isNull()
    assertThat(boxDiff.firstDifference).isNotNull()

    // 2) Box with Text inside uniformly scaled graphicsLayer: ComposeTextCapture scales bounds,
    // baselines, and fontSize by the uniform scale, so matched pairs match and scale mutants fail!
    val textBase1 = capture { scaleBoxScreen(it, targetScale = 1.5f, includeText = true) }
    val textBase2 = capture { scaleBoxScreen(it, targetScale = 1.5f, includeText = true) }
    val textMutant = capture { scaleBoxScreen(it, targetScale = 1.2f, includeText = true) }
    val textMatched = FrameDiff.diff(listOf(textBase1), listOf(textBase2)).single()
    val textDiff = FrameDiff.diff(listOf(textBase1), listOf(textMutant)).single()
    logComparison("EXP2H-SCALE-WITH_TEXT", textMatched, textDiff)
    assertThat(textMatched.frames.size).isAtLeast(3)
    assertThat(textMatched.firstDifference).isNull()
    assertThat(textDiff.firstDifference).isNotNull()
    assertThat(textDiff.firstDifference?.report?.verdict).isEqualTo(Verdict.UNMATCHED)
  }

  // ---------------------------------------------------------------------------
  // 2i. Modifier.graphicsLayer { rotationZ = angle } (0f -> 90f)
  // ---------------------------------------------------------------------------

  @Test
  fun exp2i_graphicsLayerRotationZ_measureIntermediateFrames() {
    val base1 = capture { rotationBoxScreen(it, targetAngle = 90f, durationMs = 300) }
    val base2 = capture { rotationBoxScreen(it, targetAngle = 90f, durationMs = 300) }
    val mutant = capture { rotationBoxScreen(it, targetAngle = 90f, durationMs = 150) }

    val step1 = base1.steps.single()
    println("[EXP2I-ROTATIONZ] base1 settled=${step1.settled != null}, frames=${step1.frames.size}")
    for ((idx, frame) in step1.frames.withIndex()) {
      val unverified = frame.capture.state.aspects.filterIsInstance<UnverifiedAspect>()
      println(
        "[EXP2I-ROTATIONZ] frame[$idx] +${frame.offsetMs}ms: " +
          "aspects=${frame.capture.state.aspects.size}, " +
          "unverified=${unverified.map { it.reason }}"
      )
    }
    val matched = FrameDiff.diff(listOf(base1), listOf(base2)).single()
    val diff = FrameDiff.diff(listOf(base1), listOf(mutant)).single()
    val verdicts = matched.frames.map { it.report?.verdict }
    println(
      "[EXP2I-ROTATIONZ] matched verdicts=$verdicts, " +
        "firstDiff=${matched.firstDifference?.offsetMs}"
    )
    println(
      "[EXP2I-ROTATIONZ] mutant firstDiff=${diff.firstDifference?.offsetMs} " +
        "(verdict=${diff.firstDifference?.report?.verdict}), " +
        "diffs=${diff.firstDifference?.let { FrameDiff.differences(it).take(3) }}"
    )

    // With 2D affine rasterization in Compose-to-Compose, intermediate rotated frames are fully
    // observed: identical rotation matches across every frame, while a duration mutant is
    // UNMATCHED.
    assertThat(step1.frames.size).isAtLeast(3)
    assertThat(verdicts.all { it == Verdict.MATCHED }).isTrue()
    assertThat(matched.firstDifference).isNull()
    assertThat(diff.firstDifference).isNotNull()
    assertThat(diff.firstDifference?.report?.verdict).isEqualTo(Verdict.UNMATCHED)
  }

  // ---------------------------------------------------------------------------
  // 3a. Repeated elements in FrameDiff.samples(): removing icon #1 mid-animation
  // ---------------------------------------------------------------------------

  @Test
  fun exp3a_repeatedDeleteIcons_icon1RemovedMidAnimation() {
    val withRemoval = capture { repeatedDeleteIconsScreen(it, removeFirstMidway = true) }
    val withoutRemoval = capture { repeatedDeleteIconsScreen(it, removeFirstMidway = false) }

    val step = FrameDiff.diff(listOf(withoutRemoval), listOf(withRemoval)).single()
    val trajectories = FrameDiff.trajectories(step, limit = Int.MAX_VALUE)
    val faults = FrameDiff.invariantFaults(step)
    println("[EXP3A-REPEATED_ICONS] frames=${step.frames.size}")
    for (t in trajectories) {
      if (t.element.contains("Delete")) {
        println(
          "[EXP3A-REPEATED_ICONS] trajectory ${t.element}: " +
            "left=${t.describe(t.legacy)} | right=${t.describe(t.migrated)}"
        )
        println(
          "[EXP3A-REPEATED_ICONS]   right y=${t.migrated.map { it?.top }}, " +
            "left y=${t.legacy.map { it?.top }}"
        )
      }
    }
    println("[EXP3A-REPEATED_ICONS] invariantFaults=$faults")

    // Removing icon #1 mid-animation must NOT teleport icon #2 onto icon #1's trajectory or emit
    // any false reversal fault: icon #2 stays on "image 'Delete' #2" and moves smoothly up.
    val secondIcon = trajectories.single { it.element == "image 'Delete' #2" }
    val rightYs = secondIcon.migrated.mapNotNull { it?.top }
    assertThat(rightYs.size).isAtLeast(5)
    for (i in 1 until rightYs.size) assertThat(rightYs[i]).isAtMost(rightYs[i - 1])
    assertThat(faults).isEmpty()
  }

  // ---------------------------------------------------------------------------
  // 3b. Dynamic contentDescription changing mid-animation
  // ---------------------------------------------------------------------------

  @Test
  fun exp3b_dynamicContentDescription_trajectoryKeySplit() {
    val base1 = capture { dynamicContentDescriptionScreen(it, durationMs = 300, reverse = false) }
    val base2 = capture { dynamicContentDescriptionScreen(it, durationMs = 300, reverse = false) }
    val mutant = capture { dynamicContentDescriptionScreen(it, durationMs = 150, reverse = false) }
    val reversingMutant = capture {
      dynamicContentDescriptionScreen(it, durationMs = 300, reverse = true)
    }

    val matchedStep = FrameDiff.diff(listOf(base1), listOf(base2)).single()
    val matchedTrajectories = FrameDiff.trajectories(matchedStep, limit = Int.MAX_VALUE)
    val matchedProgressKeys =
      matchedTrajectories.map { it.element }.filter { it.contains("Progress ") }
    println(
      "[EXP3B-DYNAMIC_DESC] matched: frames=${matchedStep.frames.size}, " +
        "firstDiff=${matchedStep.firstDifference?.offsetMs}, " +
        "progressKeysCount=${matchedProgressKeys.size}, keys=$matchedProgressKeys"
    )

    val mutantStep = FrameDiff.diff(listOf(base1), listOf(mutant)).single()
    val mutantTrajectories = FrameDiff.trajectories(mutantStep, limit = Int.MAX_VALUE)
    val mutantProgressKeys =
      mutantTrajectories.map { it.element }.filter { it.contains("Progress ") }
    println(
      "[EXP3B-DYNAMIC_DESC] mutant: frames=${mutantStep.frames.size}, " +
        "firstDiff=${mutantStep.firstDifference?.offsetMs}, " +
        "progressKeysCount=${mutantProgressKeys.size}, keys=$mutantProgressKeys"
    )

    val reversingStep = FrameDiff.diff(listOf(base1), listOf(reversingMutant)).single()
    val reversingFaults = FrameDiff.invariantFaults(reversingStep)
    println("[EXP3B-DYNAMIC_DESC] reversingFaults=$reversingFaults")

    assertThat(matchedStep.frames.size).isAtLeast(3)
    assertThat(matchedStep.firstDifference).isNull()
    // Stable NodeId tracking keeps the moving node as ONE continuous trajectory per aspect kind
    // (drawable + description) across all frames on both matched and mutant comparisons.
    assertThat(matchedProgressKeys).hasSize(2)
    assertThat(mutantProgressKeys).hasSize(2)
    // Because it stays one continuous trajectory, a reversal mutant on the node is caught!
    assertThat(reversingFaults).isNotEmpty()
  }

  // ---------------------------------------------------------------------------
  // 4a. Mixed finite AnimatedVisibility (300ms) + indeterminate CircularProgressIndicator
  // ---------------------------------------------------------------------------

  @Test
  fun exp4a_mixedFiniteSlideAndCircularProgressIndicator() {
    val base1 = capture { mixedSlideAndSpinnerScreen(it, slideFraction = 0.75f) }
    val base2 = capture { mixedSlideAndSpinnerScreen(it, slideFraction = 0.75f) }
    val mutant = capture { mixedSlideAndSpinnerScreen(it, slideFraction = 0.25f) }

    val step1 = base1.steps.single()
    val lefts = step1.frames.mapNotNull { textLeft(it, PANEL) }
    println(
      "[EXP4A-MIXED_SPINNER] initialFrames=${base1.initialFrames.size}, " +
        "settled=${step1.settled != null}, unverifiedReason=${step1.unverifiedReason}, " +
        "step0Frames=${step1.frames.size}, panelLefts=$lefts"
    )
    val matchedAll = FrameDiff.diff(listOf(base1), listOf(base2))
    val diffAll = FrameDiff.diff(listOf(base1), listOf(mutant))
    val matchedStep0 = matchedAll.single { it.step == 0 }
    val diffStep0 = diffAll.single { it.step == 0 }
    logComparison("EXP4A-MIXED_SPINNER-STEP0", matchedStep0, diffStep0)
    for (s in matchedAll) {
      println(
        "[EXP4A-MIXED_SPINNER] matched phase=${s.name}: frames=${s.frames.size}, " +
          "firstDiff=${s.firstDifference?.offsetMs}"
      )
      assertThat(s.firstDifference).isNull()
    }

    assertThat(step1.settled).isNotNull()
    assertThat(step1.unverifiedReason).isNull()
    assertThat(lefts.size).isAtLeast(3)
    assertThat(lefts.first()).isGreaterThan(lefts.last())
    assertThat(diffStep0.firstDifference).isNotNull()
  }

  // ---------------------------------------------------------------------------
  // 4b. Mixed finite AnimatedVisibility (300ms) + continuous LaunchedEffect loop
  // ---------------------------------------------------------------------------

  @Test
  fun exp4b_mixedFiniteSlideAndContinuousLoop_settleDuration160vs400() {
    // 1) Without FrameSampling (pure settleDurationMs): 160ms freezes the 300ms slide mid-flight,
    // while 400ms lets the 300ms slide finish!
    val noFrames160 =
      CaptureExtras(comparison = Comparison.COMPOSE_TO_COMPOSE, settleDurationMs = 160L)
    val noFrames400 =
      CaptureExtras(comparison = Comparison.COMPOSE_TO_COMPOSE, settleDurationMs = 400L)
    val traceNoFrames160 =
      harness.run("mixedNoFrames160", listOf(SHOW), extras = noFrames160) {
        mixedSlideAndContinuousLoopScreen(it)
      }
    val traceNoFrames400 =
      harness.run("mixedNoFrames400", listOf(SHOW), extras = noFrames400) {
        mixedSlideAndContinuousLoopScreen(it)
      }

    // 2) With FrameSampling() + settleDurationMs: FrameSampling advances 20 * 48 = 960ms first,
    // so even settleDurationMs = 160L arrives at settled AFTER the 300ms slide has already
    // finished.
    val withFrames160 =
      CaptureExtras(
        comparison = Comparison.COMPOSE_TO_COMPOSE,
        frames = FrameSampling(),
        settleDurationMs = 160L,
      )
    val traceWithFrames160 =
      harness.run("mixedWithFrames160", listOf(SHOW), extras = withFrames160) {
        mixedSlideAndContinuousLoopScreen(it)
      }

    val referenceNoLoop = capture { slideOnlyScreen(it) }

    val leftNoFrames160 =
      textLeft(checkNotNull(traceNoFrames160.steps.single().settled).state.aspects, PANEL)
    val leftNoFrames400 =
      textLeft(checkNotNull(traceNoFrames400.steps.single().settled).state.aspects, PANEL)
    val leftWithFrames160 =
      textLeft(checkNotNull(traceWithFrames160.steps.single().settled).state.aspects, PANEL)
    val leftRef =
      textLeft(checkNotNull(referenceNoLoop.steps.single().settled).state.aspects, PANEL)
    println(
      "[EXP4B-MIXED_LOOP] settled PANEL left: " +
        "noFrames(160ms)=$leftNoFrames160, noFrames(400ms)=$leftNoFrames400, " +
        "withFrames(160ms)=$leftWithFrames160 (frames=${traceWithFrames160.steps.single().frames.size}), " +
        "refNoLoop=$leftRef"
    )

    assertThat(leftNoFrames160).isNotNull()
    assertThat(leftNoFrames400).isNotNull()
    assertThat(leftWithFrames160).isNotNull()
    assertThat(leftRef).isNotNull()
    assertThat(leftNoFrames160!!).isGreaterThan(leftRef!!)
    assertThat(leftNoFrames400).isEqualTo(leftRef)
    assertThat(leftWithFrames160).isEqualTo(leftRef)
  }

  // ---------------------------------------------------------------------------
  // 5a. Mid-flight interruption and retargeting (step 0 interrupted at +120 ms)
  // ---------------------------------------------------------------------------

  @Test
  fun exp5a_midFlightInterruptionAndRetargeting_matchedAndMutants() {
    val toggle = UiAction.Click(UiTarget(text = "Toggle"))
    val actions = listOf(toggle, UiAction.Interrupt(120L, toggle))

    val base1 =
      capture(actions) {
        interruptibleSlideScreen(it, forwardMs = 400, reverseMs = 400, snapReverse = false)
      }
    val base2 =
      capture(actions) {
        interruptibleSlideScreen(it, forwardMs = 400, reverseMs = 400, snapReverse = false)
      }
    val fasterReverseMutant =
      capture(actions) {
        interruptibleSlideScreen(it, forwardMs = 400, reverseMs = 160, snapReverse = false)
      }
    val snapReverseMutant =
      capture(actions) {
        interruptibleSlideScreen(it, forwardMs = 400, reverseMs = 400, snapReverse = true)
      }

    // Step 0 captured strictly mid-flight at +120 ms (between 0 px start and 320 px full target).
    val step0Left = textLeft(checkNotNull(base1.steps[0].settled).state.aspects, PANEL)
    val step1Left = textLeft(checkNotNull(base1.steps[1].settled).state.aspects, PANEL)
    println(
      "[EXP5A-INTERRUPT] step0Left=$step0Left (frames=${base1.steps[0].frames.size}), " +
        "step1Left=$step1Left (frames=${base1.steps[1].frames.size})"
    )
    assertThat(step0Left).isNotNull()
    assertThat(step0Left!!).isGreaterThan(0)
    assertThat(step0Left).isLessThan(320)
    assertThat(step1Left).isEqualTo(0)

    // Matched pair: TraceDiff MATCHED and FrameDiff has zero differences across both steps.
    assertThat(TraceDiff.diff(base1, base2).developerVerdict).isEqualTo(Verdict.MATCHED)
    val matchedFrames = FrameDiff.diff(listOf(base1), listOf(base2))
    assertThat(matchedFrames.map { it.step }).containsExactly(0, 1).inOrder()
    for (s in matchedFrames) {
      assertThat(s.firstDifference).isNull()
    }

    // Mutant A (different retarget duration): step 0 matches, step 1 caught!
    val diffDuration = FrameDiff.diff(listOf(base1), listOf(fasterReverseMutant))
    val durStep0 = diffDuration.single { it.step == 0 }
    val durStep1 = diffDuration.single { it.step == 1 }
    println(
      "[EXP5A-INTERRUPT] mutantDuration: step0Diff=${durStep0.firstDifference?.offsetMs}, " +
        "step1Diff=${durStep1.firstDifference?.offsetMs}"
    )
    assertThat(durStep0.firstDifference).isNull()
    assertThat(durStep1.firstDifference).isNotNull()

    // Mutant B (snap/jump back instead of smooth retarget): step 0 matches, step 1 caught!
    val diffSnap = FrameDiff.diff(listOf(base1), listOf(snapReverseMutant))
    val snapStep0 = diffSnap.single { it.step == 0 }
    val snapStep1 = diffSnap.single { it.step == 1 }
    println(
      "[EXP5A-INTERRUPT] mutantSnap: step0Diff=${snapStep0.firstDifference?.offsetMs}, " +
        "step1Diff=${snapStep1.firstDifference?.offsetMs}"
    )
    assertThat(snapStep0.firstDifference).isNull()
    assertThat(snapStep1.firstDifference).isNotNull()
  }

  // ---------------------------------------------------------------------------
  // 5b. Mid-flight interruption of opening/entry animation (step 0 = Interrupt)
  // ---------------------------------------------------------------------------

  @Test
  fun exp5b_midFlightInterruptionOfEntryAnimation() {
    val actions = listOf(UiAction.Interrupt(96L, UiAction.Click(UiTarget(text = "Cancel"))))
    val base1 = capture(actions) { interruptibleEntryScreen(it, exitDurationMs = 300) }
    val base2 = capture(actions) { interruptibleEntryScreen(it, exitDurationMs = 300) }
    val mutant = capture(actions) { interruptibleEntryScreen(it, exitDurationMs = 100) }

    println(
      "[EXP5B-ENTRY_INTERRUPT] initialFrames=${base1.initialFrames.map { it.offsetMs }}, " +
        "step0Frames=${base1.steps.single().frames.map { it.offsetMs }}"
    )
    assertThat(base1.initialFrames).isNotEmpty()
    for (frame in base1.initialFrames) {
      assertThat(frame.offsetMs).isAtMost(96L)
    }
    assertThat(TraceDiff.diff(base1, base2).developerVerdict).isEqualTo(Verdict.MATCHED)
    val matchedFrames = FrameDiff.diff(listOf(base1), listOf(base2))
    assertThat(matchedFrames.map { it.step }).containsExactly(FrameDiff.OPENING, 0).inOrder()
    for (s in matchedFrames) {
      assertThat(s.firstDifference).isNull()
    }
    val diffMutant = FrameDiff.diff(listOf(base1), listOf(mutant))
    assertThat(diffMutant.single { it.step == FrameDiff.OPENING }.firstDifference).isNull()
    assertThat(diffMutant.single { it.step == 0 }.firstDifference).isNotNull()
  }

  // ---------------------------------------------------------------------------
  // 6a. Crossfade (matched pair + duration mutant)
  // ---------------------------------------------------------------------------

  @Test
  fun exp6a_crossfade_matchedAndMutant() {
    val base1 = capture { crossfadeScreen(it, durationMs = 300) }
    val base2 = capture { crossfadeScreen(it, durationMs = 300) }
    val mutant = capture { crossfadeScreen(it, durationMs = 100) }

    val matched = FrameDiff.diff(listOf(base1), listOf(base2)).single()
    val diff = FrameDiff.diff(listOf(base1), listOf(mutant)).single()
    logComparison("EXP6A-CROSSFADE", matched, diff)

    assertThat(matched.frames.size).isAtLeast(3)
    assertThat(matched.firstDifference).isNull()
    assertThat(diff.firstDifference).isNotNull()
  }

  // ---------------------------------------------------------------------------
  // 6b. SeekableTransitionState (seekTo + animateTo)
  // ---------------------------------------------------------------------------

  @Test
  fun exp6b_seekableTransitionState_matchedAndMutant() {
    val base1 = capture { seekableTransitionScreen(it, initialFraction = 0.25f, durationMs = 300) }
    val base2 = capture { seekableTransitionScreen(it, initialFraction = 0.25f, durationMs = 300) }
    val mutant = capture { seekableTransitionScreen(it, initialFraction = 0.70f, durationMs = 300) }

    val matched = FrameDiff.diff(listOf(base1), listOf(base2)).single()
    val diff = FrameDiff.diff(listOf(base1), listOf(mutant)).single()
    logComparison("EXP6B-SEEKABLE", matched, diff)

    assertThat(matched.frames.size).isAtLeast(3)
    assertThat(matched.firstDifference).isNull()
    assertThat(diff.firstDifference).isNotNull()
  }

  // ---------------------------------------------------------------------------
  // 6c. Canvas draw-phase animation (drawArc progress sweep)
  // ---------------------------------------------------------------------------

  @Test
  fun exp6c_canvasDrawArcAnimation_matchedAndMutant() {
    val base1 = capture { canvasArcScreen(it, durationMs = 300, targetSweep = 300f) }
    val base2 = capture { canvasArcScreen(it, durationMs = 300, targetSweep = 300f) }
    val mutant = capture { canvasArcScreen(it, durationMs = 120, targetSweep = 300f) }

    val matched = FrameDiff.diff(listOf(base1), listOf(base2)).single()
    val diff = FrameDiff.diff(listOf(base1), listOf(mutant)).single()
    logComparison("EXP6C-CANVAS_ARC", matched, diff)

    assertThat(matched.frames.size).isAtLeast(3)
    assertThat(matched.firstDifference).isNull()
    assertThat(diff.firstDifference).isNotNull()
  }

  // ---------------------------------------------------------------------------
  // 6d. LookaheadScope + Modifier.animateBounds
  // ---------------------------------------------------------------------------

  @Test
  fun exp6d_lookaheadScopeAnimateBounds_empiricalImageClassificationFinding() {
    val base1 = capture { lookaheadBoundsScreen(it, durationMs = 300) }
    val base2 = capture { lookaheadBoundsScreen(it, durationMs = 300) }

    val matched = FrameDiff.diff(listOf(base1), listOf(base2)).single()
    val unverifiedReasons =
      base1.steps
        .single()
        .frames
        .first()
        .capture
        .state
        .aspects
        .filterIsInstance<UnverifiedAspect>()
        .map { it.reason }
    println(
      "[EXP6D-LOOKAHEAD] frames=${matched.frames.size}, " +
        "firstDiff=${matched.firstDifference?.offsetMs}, unverified=$unverifiedReasons"
    )
    // Empirical R1 finding (tracked in docs/issues.md): Modifier.animateBounds implements both
    // LayoutModifierNode and DrawModifierNode without drawing its own pixels, so
    // ComposeImageCapture classifies it as an empty image node and emits UnverifiedAspect.
    assertThat(matched.frames.size).isAtLeast(3)
    assertThat(unverifiedReasons).contains("image node draws nothing; its image may not load")
  }

  // ---------------------------------------------------------------------------
  // 6e. Material 3 SwipeToDismissBox (matched pair + mutant)
  // ---------------------------------------------------------------------------

  @Test
  fun exp6e_swipeToDismissBox_matchedAndMutant() {
    val swipe = UiAction.Swipe(UiTarget(text = "SWIPE_ITEM"), SwipeDirection.START)
    val base1 = capture(listOf(swipe)) { swipeToDismissScreen(it, bgColor = Color.Red) }
    val base2 = capture(listOf(swipe)) { swipeToDismissScreen(it, bgColor = Color.Red) }
    val mutant = capture(listOf(swipe)) { swipeToDismissScreen(it, bgColor = Color.Green) }

    val matchedSteps = FrameDiff.diff(listOf(base1), listOf(base2))
    val diffSteps = FrameDiff.diff(listOf(base1), listOf(mutant))
    assertThat(matchedSteps).isNotEmpty()
    for (s in matchedSteps) {
      println(
        "[EXP6E-SWIPE_DISMISS] matched ${s.name}: frames=${s.frames.size}, diff=${s.firstDifference?.offsetMs}"
      )
      assertThat(s.firstDifference).isNull()
    }
    var caught = false
    for (s in diffSteps) {
      println(
        "[EXP6E-SWIPE_DISMISS] mutant ${s.name}: frames=${s.frames.size}, diff=${s.firstDifference?.offsetMs}"
      )
      if (s.firstDifference != null) caught = true
    }
    assertThat(caught).isTrue()
  }

  // ---------------------------------------------------------------------------
  // 6f. 3D perspective rotationX transform (verifies non-uniform text is UNVERIFIED)
  // ---------------------------------------------------------------------------

  @Test
  fun exp6f_3dPerspectiveRotationX_reportsUnverifiedForNonUniformText() {
    val trace = capture { perspectiveFlipScreen(it) }
    val settled = checkNotNull(trace.steps.single().settled)
    val unverifiedReasons =
      settled.state.aspects.filterIsInstance<UnverifiedAspect>().map { it.reason }
    println("[EXP6F-3D_FLIP] settled unverified=$unverifiedReasons")
    assertThat(unverifiedReasons).contains("text is scaled or rotated")
  }

  // ---------------------------------------------------------------------------
  // Helpers & Test Screens
  // ---------------------------------------------------------------------------

  private fun capture(
    actions: List<UiAction> = listOf(SHOW),
    build: (ComponentActivity) -> TraceScenario,
  ): TraceCapture =
    harness.run(
      "exp",
      actions,
      extras = CaptureExtras(comparison = Comparison.COMPOSE_TO_COMPOSE, frames = FrameSampling()),
    ) {
      build(it)
    }

  private fun logComparison(tag: String, matched: StepFrames, mutant: StepFrames) {
    val first = mutant.firstDifference
    println(
      "[$tag] matched: frames=${matched.frames.size}, firstDiff=${matched.firstDifference?.offsetMs} | " +
        "mutant: frames=${mutant.frames.size}, firstDiff=${first?.offsetMs}, " +
        "diffs=${first?.let { FrameDiff.differences(it).take(3) }}"
    )
  }

  private fun textLeft(frame: FrameCapture, text: String): Int? =
    textLeft(frame.capture.state.aspects, text)

  private fun textLeft(aspects: List<Aspect>, text: String): Int? =
    aspects
      .filterIsInstance<TextAspect>()
      .firstOrNull { it.text == text }
      ?.bounds
      ?.left
      ?.roundToInt()

  private fun springBox(activity: ComponentActivity, dampingRatio: Float): TraceScenario =
    TraceScenario(
      harness.mountCompose(activity) {
        var moved by remember { mutableStateOf(false) }
        val offsetX by
          animateDpAsState(
            targetValue = if (moved) 120.dp else 0.dp,
            animationSpec =
              spring(dampingRatio = dampingRatio, stiffness = Spring.StiffnessMediumLow),
            label = "springX",
          )
        Column {
          Text(SHOW_TEXT, Modifier.clickable { moved = true })
          Text("SPRING", Modifier.offset(x = offsetX))
        }
      }
    )

  private fun animatedContentScreen(activity: ComponentActivity, durationMs: Int): TraceScenario =
    TraceScenario(
      harness.mountCompose(activity) {
        var expanded by remember { mutableStateOf(false) }
        Column {
          Text(SHOW_TEXT, Modifier.clickable { expanded = true })
          AnimatedContent(
            targetState = expanded,
            transitionSpec = {
              (slideInVertically(tween(durationMs, easing = LinearEasing)) { it } togetherWith
                  slideOutVertically(tween(durationMs, easing = LinearEasing)) { -it })
                .using(SizeTransform(clip = false))
            },
            label = "content",
          ) { isExpanded ->
            if (isExpanded) {
              Box(Modifier.size(160.dp, 120.dp).background(Color(0xFFBBDEFB))) { Text("DETAIL") }
            } else {
              Box(Modifier.size(100.dp, 40.dp).background(Color(0xFFE0E0E0))) { Text("SUMMARY") }
            }
          }
          Text("FOOTER")
        }
      }
    )

  private fun animateContentSizeScreen(
    activity: ComponentActivity,
    durationMs: Int,
  ): TraceScenario =
    TraceScenario(
      harness.mountCompose(activity) {
        var expanded by remember { mutableStateOf(false) }
        Column {
          Text(SHOW_TEXT, Modifier.clickable { expanded = true })
          Box(
            Modifier.width(140.dp)
              .background(Color(0xFFCFD8DC))
              .animateContentSize(tween(durationMs, easing = LinearEasing))
          ) {
            Box(Modifier.height(if (expanded) 160.dp else 60.dp)) { Text("CARD") }
          }
          Text("BELOW")
        }
      }
    )

  private fun updateTransitionScreen(
    activity: ComponentActivity,
    durationMs: Int,
    targetColor: Color,
  ): TraceScenario =
    TraceScenario(
      harness.mountCompose(activity) {
        var active by remember { mutableStateOf(false) }
        val transition = updateTransition(targetState = active, label = "card")
        val size by
          transition.animateDp(
            transitionSpec = { tween(durationMs, easing = LinearEasing) },
            label = "size",
          ) { isActive ->
            if (isActive) 140.dp else 60.dp
          }
        val color by
          transition.animateColor(
            transitionSpec = { tween(durationMs, easing = LinearEasing) },
            label = "color",
          ) { isActive ->
            if (isActive) targetColor else Color.Blue
          }
        Column {
          Text(SHOW_TEXT, Modifier.clickable { active = true })
          Box(Modifier.size(size).background(color))
          Text("AFTER")
        }
      }
    )

  private fun lazyColumnAnimateItemScreen(
    activity: ComponentActivity,
    useAnimateItem: Boolean,
  ): TraceScenario =
    TraceScenario(
      harness.mountCompose(activity) {
        var reordered by remember { mutableStateOf(false) }
        val itemsList =
          if (reordered) listOf("Gamma", "Alpha", "Beta") else listOf("Alpha", "Beta", "Gamma")
        Column {
          Text(SHOW_TEXT, Modifier.clickable { reordered = true })
          LazyColumn(Modifier.fillMaxWidth().height(240.dp)) {
            items(itemsList, key = { it }) { item ->
              val mod =
                if (useAnimateItem) {
                  Modifier.fillMaxWidth()
                    .height(48.dp)
                    .animateItem(placementSpec = tween(300, easing = LinearEasing))
                } else {
                  Modifier.fillMaxWidth().height(48.dp)
                }
              Box(mod) { Text(item) }
            }
          }
        }
      }
    )

  private fun repeatableScreen(activity: ComponentActivity, iterations: Int): TraceScenario =
    TraceScenario(
      harness.mountCompose(activity) {
        var started by remember { mutableStateOf(false) }
        val offsetX by
          animateDpAsState(
            targetValue = if (started) 100.dp else 0.dp,
            animationSpec =
              repeatable(
                iterations = iterations,
                animation = tween(160, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
              ),
            label = "repeatX",
          )
        Column {
          Text(SHOW_TEXT, Modifier.clickable { started = true })
          Text("REPEAT", Modifier.offset(x = offsetX))
        }
      }
    )

  private fun snapScreen(activity: ComponentActivity, delayMillis: Int): TraceScenario =
    TraceScenario(
      harness.mountCompose(activity) {
        var jumped by remember { mutableStateOf(false) }
        val offsetX by
          animateDpAsState(
            targetValue = if (jumped) 100.dp else 0.dp,
            animationSpec = snap(delayMillis = delayMillis),
            label = "snapX",
          )
        Column {
          Text(SHOW_TEXT, Modifier.clickable { jumped = true })
          Text("SNAP", Modifier.offset(x = offsetX))
        }
      }
    )

  private fun horizontalPagerScreen(
    activity: ComponentActivity,
    snapDurationMs: Int,
  ): TraceScenario =
    TraceScenario(
      harness.mountCompose(activity) {
        val pagerState = rememberPagerState(pageCount = { 3 })
        val flingBehavior =
          PagerDefaults.flingBehavior(
            state = pagerState,
            snapAnimationSpec = tween(snapDurationMs, easing = LinearEasing),
          )
        HorizontalPager(
          state = pagerState,
          flingBehavior = flingBehavior,
          modifier = Modifier.fillMaxWidth().height(200.dp),
        ) { page ->
          Box(Modifier.fillMaxSize().background(Color(0xFFEEEEEE))) { Text("Page $page") }
        }
      }
    )

  private fun scaleBoxScreen(
    activity: ComponentActivity,
    targetScale: Float,
    includeText: Boolean,
  ): TraceScenario =
    TraceScenario(
      harness.mountCompose(activity) {
        var zoomed by remember { mutableStateOf(false) }
        val scale by
          animateFloatAsState(
            targetValue = if (zoomed) targetScale else 1f,
            animationSpec = tween(300, easing = LinearEasing),
            label = "scale",
          )
        Column {
          Text(SHOW_TEXT, Modifier.clickable { zoomed = true })
          Box(
            Modifier.size(80.dp)
              .graphicsLayer {
                scaleX = scale
                scaleY = scale
              }
              .background(Color.Blue)
          ) {
            if (includeText) Text("ZOOM")
          }
        }
      }
    )

  private fun rotationBoxScreen(
    activity: ComponentActivity,
    targetAngle: Float,
    durationMs: Int,
  ): TraceScenario =
    TraceScenario(
      harness.mountCompose(activity) {
        var rotated by remember { mutableStateOf(false) }
        val angle by
          animateFloatAsState(
            targetValue = if (rotated) targetAngle else 0f,
            animationSpec = tween(durationMs, easing = LinearEasing),
            label = "rotZ",
          )
        Column {
          Text(SHOW_TEXT, Modifier.clickable { rotated = true })
          Box(Modifier.size(80.dp).graphicsLayer { rotationZ = angle }.background(Color.Blue))
        }
      }
    )

  private fun repeatedDeleteIconsScreen(
    activity: ComponentActivity,
    removeFirstMidway: Boolean,
  ): TraceScenario =
    TraceScenario(
      harness.mountCompose(activity) {
        var triggered by remember { mutableStateOf(false) }
        val slideY by
          animateDpAsState(
            targetValue = if (triggered) (-30).dp else 0.dp,
            animationSpec = tween(300, easing = LinearEasing),
            label = "slideY",
          )
        Column {
          Text(SHOW_TEXT, Modifier.clickable { triggered = true })
          Box(Modifier.height(60.dp)) {
            FadingDeleteIcon(visible = !(removeFirstMidway && triggered))
          }
          Box(Modifier.height(60.dp)) {
            Icon(
              imageVector = Icons.Default.Delete,
              contentDescription = "Delete",
              modifier = Modifier.offset(y = slideY).size(32.dp),
            )
          }
        }
      }
    )

  @Composable
  private fun FadingDeleteIcon(visible: Boolean) {
    AnimatedVisibility(visible = visible, exit = fadeOut(tween(100, easing = LinearEasing))) {
      Icon(
        imageVector = Icons.Default.Delete,
        contentDescription = "Delete",
        modifier = Modifier.size(32.dp),
      )
    }
  }

  private fun dynamicContentDescriptionScreen(
    activity: ComponentActivity,
    durationMs: Int,
    reverse: Boolean,
  ): TraceScenario =
    TraceScenario(
      harness.mountCompose(activity) {
        var started by remember { mutableStateOf(false) }
        val progress by
          animateFloatAsState(
            targetValue = if (started) 1f else 0f,
            animationSpec = tween(durationMs, easing = LinearEasing),
            label = "progress",
          )
        val pct = (progress * 100f).roundToInt()
        val xPx =
          if (reverse && progress in 0.4f..0.7f) {
            ((1f - progress) * 120f).roundToInt()
          } else {
            (progress * 120f).roundToInt()
          }
        Column {
          Text(SHOW_TEXT, Modifier.clickable { started = true })
          Box(
            Modifier.offset { IntOffset(xPx, 0) }
              .size(48.dp)
              .background(Color(0xFF4CAF50))
              .semantics { contentDescription = "Progress $pct%" }
          )
        }
      }
    )

  private fun mixedSlideAndSpinnerScreen(
    activity: ComponentActivity,
    slideFraction: Float,
  ): TraceScenario =
    TraceScenario(
      harness.mountCompose(activity) {
        var shown by remember { mutableStateOf(false) }
        Column {
          Text(SHOW_TEXT, Modifier.clickable { shown = true })
          CircularProgressIndicator()
          AnimatedVisibility(
            visible = shown,
            enter =
              slideInHorizontally(tween(300, easing = LinearEasing)) { width ->
                (width * slideFraction).roundToInt()
              },
          ) {
            Text(PANEL)
          }
        }
      }
    )

  private fun mixedSlideAndContinuousLoopScreen(activity: ComponentActivity): TraceScenario =
    TraceScenario(
      harness.mountCompose(activity) {
        var shown by remember { mutableStateOf(false) }
        val pulse = remember { Animatable(0f) }
        LaunchedEffect(Unit) {
          while (true) {
            pulse.animateTo(1f, tween(320, easing = LinearEasing))
            pulse.animateTo(0f, tween(320, easing = LinearEasing))
          }
        }
        Column {
          Text(SHOW_TEXT, Modifier.clickable { shown = true })
          Box(
            Modifier.offset { IntOffset((pulse.value * 40f).roundToInt(), 0) }
              .size(24.dp)
              .background(Color.Cyan)
          )
          AnimatedVisibility(
            visible = shown,
            enter =
              slideInHorizontally(tween(300, easing = LinearEasing)) { width ->
                (width * 0.75f).roundToInt()
              },
          ) {
            Text(PANEL)
          }
        }
      }
    )

  private fun slideOnlyScreen(activity: ComponentActivity): TraceScenario =
    TraceScenario(
      harness.mountCompose(activity) {
        var shown by remember { mutableStateOf(false) }
        Column {
          Text(SHOW_TEXT, Modifier.clickable { shown = true })
          Box(Modifier.size(24.dp).background(Color.Cyan))
          AnimatedVisibility(
            visible = shown,
            enter =
              slideInHorizontally(tween(300, easing = LinearEasing)) { width ->
                (width * 0.75f).roundToInt()
              },
          ) {
            Text(PANEL)
          }
        }
      }
    )

  private fun interruptibleSlideScreen(
    activity: ComponentActivity,
    forwardMs: Int,
    reverseMs: Int,
    snapReverse: Boolean,
  ): TraceScenario =
    TraceScenario(
      harness.mountCompose(activity) {
        var expanded by remember { mutableStateOf(false) }
        val spec =
          if (expanded) {
            tween<Dp>(forwardMs, easing = LinearEasing)
          } else if (snapReverse) {
            snap()
          } else {
            tween<Dp>(reverseMs, easing = LinearEasing)
          }
        val offsetX by
          animateDpAsState(
            targetValue = if (expanded) 160.dp else 0.dp,
            animationSpec = spec,
            label = "retargetX",
          )
        Column {
          Text("Toggle", Modifier.clickable { expanded = !expanded })
          Text(PANEL, Modifier.offset(x = offsetX))
        }
      }
    )

  private fun interruptibleEntryScreen(
    activity: ComponentActivity,
    exitDurationMs: Int,
  ): TraceScenario =
    TraceScenario(
      harness.mountCompose(activity) {
        var entered by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { entered = true }
        val offsetX by
          animateDpAsState(
            targetValue = if (entered) 0.dp else 160.dp,
            animationSpec = tween(if (entered) 400 else exitDurationMs, easing = LinearEasing),
            label = "entryX",
          )
        Column {
          Text("Cancel", Modifier.clickable { entered = false })
          Text(PANEL, Modifier.offset(x = offsetX))
        }
      }
    )

  private fun crossfadeScreen(activity: ComponentActivity, durationMs: Int): TraceScenario =
    TraceScenario(
      harness.mountCompose(activity) {
        var second by remember { mutableStateOf(false) }
        Column {
          Text(SHOW_TEXT, Modifier.clickable { second = true })
          Crossfade(
            targetState = second,
            animationSpec = tween(durationMs, easing = LinearEasing),
            label = "crossfade",
          ) { isSecond ->
            if (isSecond) {
              Box(Modifier.size(120.dp).background(Color(0xFF4CAF50))) { Text("SECOND") }
            } else {
              Box(Modifier.size(120.dp).background(Color(0xFF2196F3))) { Text("FIRST") }
            }
          }
        }
      }
    )

  private fun seekableTransitionScreen(
    activity: ComponentActivity,
    initialFraction: Float,
    durationMs: Int,
  ): TraceScenario =
    TraceScenario(
      harness.mountCompose(activity) {
        val state = remember { SeekableTransitionState(false) }
        val scope = rememberCoroutineScope()
        val transition = rememberTransition(state, label = "seekable")
        val offsetX by
          transition.animateDp(
            transitionSpec = { tween(durationMs, easing = LinearEasing) },
            label = "seekX",
          ) { active ->
            if (active) 140.dp else 0.dp
          }
        Column {
          Text(
            SHOW_TEXT,
            Modifier.clickable {
              scope.launch {
                state.seekTo(initialFraction, targetState = true)
                state.animateTo(targetState = true)
              }
            },
          )
          Text("SEEK", Modifier.offset(x = offsetX))
        }
      }
    )

  private fun canvasArcScreen(
    activity: ComponentActivity,
    durationMs: Int,
    targetSweep: Float,
  ): TraceScenario =
    TraceScenario(
      harness.mountCompose(activity) {
        var active by remember { mutableStateOf(false) }
        val sweep by
          animateFloatAsState(
            targetValue = if (active) targetSweep else 45f,
            animationSpec = tween(durationMs, easing = LinearEasing),
            label = "arc",
          )
        Column {
          Text(SHOW_TEXT, Modifier.clickable { active = true })
          Canvas(Modifier.size(100.dp)) {
            drawArc(
              color = Color(0xFF1E88E5),
              startAngle = -90f,
              sweepAngle = sweep,
              useCenter = false,
              style = Stroke(width = 12.dp.toPx()),
            )
          }
        }
      }
    )

  private fun lookaheadBoundsScreen(activity: ComponentActivity, durationMs: Int): TraceScenario =
    TraceScenario(
      harness.mountCompose(activity) {
        var expanded by remember { mutableStateOf(false) }
        Column {
          Text(SHOW_TEXT, Modifier.clickable { expanded = true })
          LookaheadScope {
            val transform = BoundsTransform { _, _ -> tween(durationMs, easing = LinearEasing) }
            Box(
              Modifier.animateBounds(lookaheadScope = this, boundsTransform = transform)
                .size(if (expanded) 160.dp else 60.dp)
                .background(Color(0xFF9C27B0))
            ) {
              Text("MORPH")
            }
          }
        }
      }
    )

  private fun swipeToDismissScreen(activity: ComponentActivity, bgColor: Color): TraceScenario =
    TraceScenario(
      harness.mountCompose(activity) {
        val state = rememberSwipeToDismissBoxState()
        SwipeToDismissBox(
          state = state,
          backgroundContent = {
            Box(Modifier.fillMaxSize().background(bgColor)) { Text("DISMISS_BG") }
          },
          modifier = Modifier.fillMaxWidth().height(64.dp),
        ) {
          Box(Modifier.fillMaxSize().background(Color.White)) { Text("SWIPE_ITEM") }
        }
      }
    )

  private fun perspectiveFlipScreen(activity: ComponentActivity): TraceScenario =
    TraceScenario(
      harness.mountCompose(activity) {
        var flipped by remember { mutableStateOf(false) }
        Column {
          Text(SHOW_TEXT, Modifier.clickable { flipped = true })
          Box(
            Modifier.size(80.dp)
              .graphicsLayer {
                rotationX = if (flipped) 45f else 0f
                cameraDistance = 4f * density
              }
              .background(Color.Blue)
          ) {
            Text("FLIP")
          }
        }
      }
    )

  private companion object {
    const val SHOW_TEXT = "Show"
    const val PANEL = "PANEL"
    val SHOW = UiAction.Click(UiTarget(text = SHOW_TEXT))
  }
}
