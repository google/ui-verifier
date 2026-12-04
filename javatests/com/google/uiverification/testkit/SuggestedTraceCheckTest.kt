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

package com.google.uiverification.testkit

import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.CaptureConditions
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.StepCapture
import com.google.uiverification.aspect.SwipeDirection
import com.google.uiverification.aspect.TargetResolution
import com.google.uiverification.aspect.TraceCapture
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Unit tests for [SuggestedTraceCheck]: cutting and per-profile limiting of suggested traces. */
@RunWith(JUnit4::class)
class SuggestedTraceCheckTest {

  @Test
  fun traceWhoseStepsAllRan_isKept() {
    val trace = UiTrace("cov_00", listOf(click("A"), click("B")))

    val result = SuggestedTraceCheck.cut(listOf(trace), listOf(run(trace)), "phone_compact")

    assertThat(result.kept).containsExactly(trace)
    assertThat(result.cuts).isEmpty()
    assertThat(result.droppedSteps).isEqualTo(0)
  }

  /** The third step targets a tab that the first step deleted. */
  @Test
  fun traceIsCutBeforeItsFirstUnresolvedStep() {
    val trace = UiTrace("cov_04", listOf(click("A"), click("B"), click("Tab 1"), click("C")))
    val replay =
      run(trace, TargetResolution.RESOLVED, TargetResolution.RESOLVED, TargetResolution.UNRESOLVED)

    val result = SuggestedTraceCheck.cut(listOf(trace), listOf(replay), "phone_tall")

    assertThat(result.kept).containsExactly(UiTrace("cov_04", listOf(click("A"), click("B"))))
    assertThat(result.droppedSteps).isEqualTo(2)
    assertThat(result.cuts.single()).startsWith("phone_tall/cov_04 step 2 (")
    assertThat(result.cuts.single()).endsWith("UNRESOLVED; kept 2 of 4 steps")
  }

  @Test
  fun traceWhoseFirstStepIsAmbiguous_isDropped() {
    val trace = UiTrace("cov_01", listOf(click("Alice123")))

    val result =
      SuggestedTraceCheck.cut(listOf(trace), listOf(run(trace, TargetResolution.AMBIGUOUS)), "p")

    assertThat(result.kept).isEmpty()
    assertThat(result.cuts.single()).endsWith("AMBIGUOUS; dropped")
  }

  /** The target resolved, and the executor could not perform the action on it. */
  @Test
  fun stepThatWasNotPerformed_cutsTheTrace() {
    val trace =
      UiTrace("cov_11", listOf(UiAction.SetText(UiTarget(text = "Title"), ""), click("B")))
    val replay =
      TraceCapture(
        trace.name,
        INITIAL,
        steps =
          listOf(
            StepCapture(
              trace.actions[0],
              TargetResolution.RESOLVED,
              unverifiedReason = "the target is not an editable text field",
            )
          ),
      )

    val result = SuggestedTraceCheck.cut(listOf(trace), listOf(replay), "p")

    assertThat(result.kept).isEmpty()
    assertThat(result.cuts.single()).contains("the target is not an editable text field; dropped")
  }

  /** A step that threw an app exception, or a trace that failed on open, is cut like a bad step. */
  @Test
  fun stepThatThrewOrOpeningException_cutsTheTrace() {
    val trace = UiTrace("cov_12", listOf(click("A"), click("Boom"), click("C")))
    val crashedStep =
      TraceCapture(
        trace.name,
        INITIAL,
        steps =
          listOf(
            StepCapture(click("A"), TargetResolution.RESOLVED, settled = INITIAL),
            StepCapture(
              click("Boom"),
              TargetResolution.RESOLVED,
              exception = "java.lang.IllegalStateException: boom",
            ),
            StepCapture(click("C"), TargetResolution.NOT_RUN),
          ),
      )

    val cutStep = SuggestedTraceCheck.cut(listOf(trace), listOf(crashedStep), "p")

    assertThat(cutStep.kept).containsExactly(UiTrace("cov_12", listOf(click("A"))))
    assertThat(cutStep.droppedSteps).isEqualTo(2)
    assertThat(cutStep.cuts.single()).contains("IllegalStateException: boom; kept 1 of 3 steps")

    val crashedOpen =
      TraceCapture(
        trace.name,
        INITIAL,
        steps = trace.actions.map { StepCapture(it, TargetResolution.NOT_RUN) },
        openingException = "java.lang.RuntimeException: failed to launch",
      )
    val cutOpen = SuggestedTraceCheck.cut(listOf(trace), listOf(crashedOpen), "p")
    assertThat(cutOpen.kept).isEmpty()
    assertThat(cutOpen.droppedSteps).isEqualTo(3)
    assertThat(cutOpen.cuts.single()).contains("failed to launch while the screen opened; dropped")
  }

  /** A trace that the replay left out as a prefix of another is judged on the other's steps. */
  @Test
  fun prunedPrefix_isJudgedOnTheTraceThatContainsIt() {
    val long = UiTrace("cov_00", listOf(click("A"), click("B"), click("C")))
    val prefix = UiTrace("cov_01", listOf(click("A"), click("B")))
    val replay = run(long, TargetResolution.RESOLVED, TargetResolution.UNRESOLVED)

    val result = SuggestedTraceCheck.cut(listOf(long, prefix), listOf(replay), "p")

    assertThat(result.kept)
      .containsExactly(UiTrace("cov_00", listOf(click("A"))), UiTrace("cov_01", listOf(click("A"))))
      .inOrder()
  }

  /**
   * A scroll synthesized on `phone_compact` does not apply on `tablet`, where the content fits; the
   * trace is kept whole.
   */
  @Test
  fun scrollThatDoesNotApply_doesNotCutTheTrace() {
    val scroll = UiAction.Swipe(UiTarget(text = "Report", scrollable = true), SwipeDirection.UP)
    val trace = UiTrace("cov_20", listOf(scroll, click("Other")))
    val replay =
      TraceCapture(
        trace.name,
        INITIAL,
        steps =
          listOf(
            StepCapture(scroll, TargetResolution.NOT_APPLICABLE, settled = INITIAL),
            StepCapture(click("Other"), TargetResolution.RESOLVED, settled = INITIAL),
          ),
      )

    val result = SuggestedTraceCheck.cut(listOf(trace), listOf(replay), "tablet")

    assertThat(result.kept).containsExactly(trace)
    assertThat(result.cuts).isEmpty()
  }

  /**
   * On `phone_tall` a chain of scrolls planned on `phone_compact` overshoots, and the click after
   * it does not resolve. The trace keeps its steps and runs the first two on `phone_tall`.
   */
  @Test
  fun stepThatDoesNotRunOnAnotherProfile_limitsTheTraceThereOnly() {
    val scroll = UiAction.Swipe(UiTarget(scrollable = true), SwipeDirection.UP)
    val trace = UiTrace("cov_02", listOf(scroll, scroll, click("Row 12")))
    val other = UiTrace("cov_03", listOf(click("A")))
    val replay =
      run(trace, TargetResolution.RESOLVED, TargetResolution.RESOLVED, TargetResolution.UNRESOLVED)

    val result =
      SuggestedTraceCheck.limit(listOf(trace, other), listOf(replay, run(other)), "phone_tall")

    val limited = UiTrace("cov_02", trace.actions, mapOf("phone_tall" to 2))
    assertThat(result.kept).containsExactly(limited, other).inOrder()
    assertThat(result.droppedSteps).isEqualTo(0)
    assertThat(result.limitedSteps).isEqualTo(1)
    assertThat(result.cuts.single()).startsWith("phone_tall/cov_02 step 2 (")
    assertThat(result.cuts.single()).endsWith("UNRESOLVED; runs 2 of 3 steps on phone_tall")
    assertThat(limited.on("phone_compact")).isEqualTo(UiTrace("cov_02", trace.actions))
    assertThat(limited.on("phone_tall")).isEqualTo(UiTrace("cov_02", listOf(scroll, scroll)))
  }

  /** A trace whose first step does not run on another profile is left out there only. */
  @Test
  fun firstStepThatDoesNotRunOnAnotherProfile_leavesTheTraceOutThere() {
    val trace = UiTrace("cov_05", listOf(click("A"), click("B")), mapOf("phone_tall" to 1))

    val replay = run(trace, TargetResolution.UNRESOLVED)

    val result = SuggestedTraceCheck.limit(listOf(trace), listOf(replay), "tablet")

    val limited = result.kept.single()
    assertThat(limited.stepsOn).containsExactly("phone_tall", 1, "tablet", 0).inOrder()
    assertThat(limited.on("tablet")).isNull()
    assertThat(limited.on("phone_tall")).isEqualTo(UiTrace("cov_05", listOf(click("A"))))
    assertThat(result.cuts.single()).endsWith("UNRESOLVED; runs 0 of 2 steps on tablet")
  }

  @Test
  fun stepsOn_isWrittenOnlyWhenSet_andReadBack() {
    val plain = UiTrace("cov_00", listOf(click("A")))
    val limited = UiTrace("cov_01", listOf(click("A"), click("B")), mapOf("phone_tall" to 1))

    val json = AutoTracesJson.write(listOf(plain, limited))

    assertThat(AutoTracesJson.read(json).traces).containsExactly(plain, limited).inOrder()
    assertThat(json.split("stepsOn").size).isEqualTo(2)
    val kotlin = SuggestedTraces.kotlin(listOf(plain, limited), emptyMap(), emptyList())
    assertThat(kotlin).contains("      stepsOn = mapOf(\"phone_tall\" to 1),\n")
    assertThat(kotlin.split("stepsOn").size).isEqualTo(2)
  }

  @Test
  fun stepsOnBeyondTheTrace_isRejected() {
    assertThrows(IllegalArgumentException::class.java) {
      UiTrace("t", listOf(click("A")), mapOf("phone_tall" to 2))
    }
  }

  private fun click(text: String) = UiAction.Click(UiTarget(text = text))

  /** A replay of [trace] whose steps resolved as [resolutions], all resolved by default. */
  private fun run(trace: UiTrace, vararg resolutions: TargetResolution): TraceCapture {
    val steps = ArrayList<StepCapture>()
    val all =
      if (resolutions.isEmpty()) {
        List(trace.actions.size) { TargetResolution.RESOLVED }
      } else {
        resolutions.toList()
      }
    for ((index, resolution) in all.withIndex()) {
      steps.add(StepCapture(trace.actions[index], resolution))
      if (resolution != TargetResolution.RESOLVED) break
    }
    return TraceCapture(trace.name, INITIAL, steps = steps)
  }

  private companion object {
    val INITIAL =
      CaptureResult(
        1f,
        CaptureConditions(360, 640, 1f, CaptureConditions.LayoutDirection.LTR, night = false),
        emptyList(),
      )
  }
}
