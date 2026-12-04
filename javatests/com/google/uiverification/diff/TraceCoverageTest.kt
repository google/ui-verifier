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
import com.google.uiverification.aspect.CaptureConditions
import com.google.uiverification.aspect.CaptureNode
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.CaptureWindow
import com.google.uiverification.aspect.HintAspect
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.ProfileCaptures
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.ScreenState
import com.google.uiverification.aspect.StepCapture
import com.google.uiverification.aspect.TargetResolution
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TraceCapture
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.testing.RepoFiles
import java.io.File
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class TraceCoverageTest {

  @Test
  fun coverageDiscoversAndExercisesAffordances() {
    val screen = sampleScreen()
    val trace =
      TraceCapture(
        name = "submit_trace",
        initial = screen,
        steps =
          listOf(
            StepCapture(
              action = UiAction.Click(UiTarget(text = "Submit")),
              resolution = TargetResolution.RESOLVED,
              settled = screen,
            ),
            StepCapture(
              action = UiAction.PressBack,
              resolution = TargetResolution.RESOLVED,
              settled = screen,
            ),
          ),
      )

    val captures = ProfileCaptures(screen = screen, traces = listOf(trace))
    val report = TraceCoverage.analyze(captures, capdir = "test", profileName = "phone_compact")

    assertThat(report.tracesCount).isEqualTo(1)
    assertThat(report.statesCount).isEqualTo(1)
    assertThat(report.pairsDiscovered).isGreaterThan(report.pairsExercised)
    assertThat(report.pairsExercised).isEqualTo(2) // click Submit and back
    assertThat(report.pairCoveragePercent).isGreaterThan(0)
    assertThat(report.pairCoveragePercent).isLessThan(100)

    val summary = report.summary()
    assertThat(summary)
      .contains("capture: test (phone_compact), 1 traces, 1 abstract states visited")
    assertThat(summary).contains("Headline gaps")
    assertThat(summary).contains("Never exercised in any visited state:")

    val json = report.toJson()
    assertThat(json).contains("\"traces\": 1")
    assertThat(json).contains("\"pairs_exercised\": 2")
  }

  /** Without traces the opened screen still offers its affordances, all of them gaps. */
  @Test
  fun withoutTracesTheOpenedScreenIsStillAnalyzed() {
    val captures = ProfileCaptures(screen = sampleScreen(), traces = emptyList())

    val report = TraceCoverage.analyze(captures, capdir = "test", profileName = "phone_compact")

    assertThat(report.tracesCount).isEqualTo(0)
    assertThat(report.pairsDiscovered).isGreaterThan(0)
    assertThat(report.pairsExercised).isEqualTo(0)
    assertThat(report.pairCoveragePercent).isEqualTo(0)
  }

  @Test
  fun coverageReportIsStable() {
    val screen = sampleScreen()
    val trace =
      TraceCapture(
        name = "submit_trace",
        initial = screen,
        steps =
          listOf(
            StepCapture(
              action = UiAction.Click(UiTarget(text = "Submit")),
              resolution = TargetResolution.RESOLVED,
              settled = screen,
            )
          ),
      )

    val captures = ProfileCaptures(screen = screen, traces = listOf(trace))
    val report1 = TraceCoverage.analyze(captures, capdir = "test", profileName = "phone_compact")
    val report2 = TraceCoverage.analyze(captures, capdir = "test", profileName = "phone_compact")

    assertThat(report1.summary()).isEqualTo(report2.summary())
    assertThat(report1.toJson()).isEqualTo(report2.toJson())
  }

  @Test
  fun loginFixtureFlagsImeOnEmptyFieldsAsStateSpecificGap() {
    val report = TraceCoverage.analyze(fixture("login"), "phone_compact")

    assertThat(counts(report)).isEqualTo(LOGIN_COUNTS)
    assertThat(report.unmappedSteps).isEmpty()
    // The traces press the IME key only after typing or focusing; in the opened screen it is never
    // pressed on the focused empty field.
    assertThat(report.stateSpecificGaps.joinToString("\n")).contains("in state: opened screen")
    assertThat(report.summary()).contains("capture: login (phone_compact), 3 traces")
  }

  @Test
  fun readingListFixtureFlagsRightSwipeAndRowDrag() {
    val report = TraceCoverage.analyze(fixture("reading_list"), "phone_compact")

    assertThat(counts(report)).isEqualTo(RL_COUNTS)
    // The traces swipe a row to the start only: the swipe to the end is a gap on the list rows.
    val headline = report.headlineGaps.joinToString("\n")
    assertThat(report.headlineGaps).contains("swipe:END 'Page 1' (list row)")
    assertThat(headline).doesNotContain("swipe:START 'Page 1'")
    // Rows that could be reordered: a drag from a candidate anchor of the row that the traces never
    // used is a gap; the trace's drag is mapped as a drag on the row, not as a click.
    assertThat(headline).containsMatch("drag .*row 'Page 1'.* \\(list row\\)")
    assertThat(report.unmappedSteps).isEmpty()
    val json = report.toJson()
    assertThat(json).contains("\"profile\": \"phone_compact\"")
    assertThat(json).contains("\"headline_gaps\"")
  }

  @Test
  fun gestureMergeIgnoresIndexWhereverItStands() {
    val first = listOf("{\"index\": 1, \"text\": \"More options\"} click")
    val middle =
      listOf("{\"contentDescription\": \"More options\", \"index\": 1, \"text\": \"x\"} click")
    assertThat(TraceCoverage.gestureKey(first[0])).isEqualTo("{\"text\": \"More options\"} click")
    assertThat(TraceCoverage.gestureKey(middle[0]))
      .isEqualTo("{\"contentDescription\": \"More options\", \"text\": \"x\"} click")
    assertThat(TraceCoverage.gestureKey("{\"index\": 2} click")).isEqualTo("{} click")
  }

  @Test
  fun percentRoundsToNearest() {
    val report =
      TraceCoverage.analyze(
        ProfileCaptures(screen = sampleScreen(), traces = emptyList()),
        capdir = "x",
      )
    assertThat(report.copy(pairsDiscovered = 16, pairsExercised = 14).pairCoveragePercent)
      .isEqualTo(88)
  }

  /** Traces, states, (state, action) pairs, classes, and gestures: discovered and exercised. */
  private fun counts(r: TraceCoverageReport): List<Int> =
    listOf(
      r.tracesCount,
      r.statesCount,
      r.pairsDiscovered,
      r.pairsExercised,
      r.classesCount,
      r.classesExercised,
      r.gesturesCount,
      r.gesturesExercised,
    )

  private fun fixture(name: String): File =
    RepoFiles.file("javatests/com/google/uiverification/diff/testdata/coverage/$name")

  private fun sampleScreen(): CaptureResult {
    val window = CaptureWindow(0, PxRect(0f, 0f, 400f, 800f), null, null)
    val rootId = NodeId("0")
    val btnSubmitId = NodeId("0/1")
    val btnCancelId = NodeId("0/2")
    val chkId = NodeId("0/3")
    val fieldId = NodeId("0/4")

    val nodes =
      listOf(
        CaptureNode(rootId, null, PxRect(0f, 0f, 400f, 800f)),
        CaptureNode(btnSubmitId, rootId, PxRect(10f, 10f, 100f, 50f)),
        CaptureNode(btnCancelId, rootId, PxRect(110f, 10f, 200f, 50f)),
        CaptureNode(chkId, rootId, PxRect(10f, 60f, 200f, 100f)),
        CaptureNode(fieldId, rootId, PxRect(10f, 110f, 300f, 160f)),
      )

    val aspects =
      listOf(
        TextAspect(btnSubmitId, PxRect(10f, 10f, 100f, 50f), "btn", "Submit", 1, 30f, 30f, null),
        AffordanceAspect(
          btnSubmitId,
          PxRect(10f, 10f, 100f, 50f),
          "aff",
          setOf(AffordanceAspect.Action.CLICK, AffordanceAspect.Action.LONG_CLICK),
          enabled = true,
          checked = null,
        ),
        TextAspect(btnCancelId, PxRect(110f, 10f, 200f, 50f), "btn", "Cancel", 1, 30f, 30f, null),
        AffordanceAspect(
          btnCancelId,
          PxRect(110f, 10f, 200f, 50f),
          "aff",
          setOf(AffordanceAspect.Action.CLICK),
          enabled = false,
          checked = null,
        ),
        TextAspect(chkId, PxRect(10f, 60f, 200f, 100f), "chk", "Remember me", 1, 80f, 80f, null),
        AffordanceAspect(
          chkId,
          PxRect(10f, 60f, 200f, 100f),
          "aff",
          setOf(AffordanceAspect.Action.CLICK),
          enabled = true,
          checked = false,
        ),
        HintAspect(fieldId, PxRect(10f, 110f, 300f, 160f), "field", "Email", 1, 140f, 140f, null),
        AffordanceAspect(
          fieldId,
          PxRect(10f, 110f, 300f, 160f),
          "aff",
          setOf(
            AffordanceAspect.Action.CLICK,
            AffordanceAspect.Action.EDIT,
            AffordanceAspect.Action.LONG_CLICK,
          ),
          enabled = true,
          checked = null,
          focused = false,
        ),
      )

    return CaptureResult(
      density = 1f,
      conditions = CaptureConditions(360, 640, 1f, CaptureConditions.LayoutDirection.LTR, false),
      state = ScreenState(aspects = aspects, nodes = nodes, windows = listOf(window)),
    )
  }

  private companion object {
    // Values the Kotlin analysis computes on the checked-in fixtures (testdata/coverage).
    val LOGIN_COUNTS = listOf(3, 5, 58, 5, 16, 5, 16, 5)
    // The drag classes are one per candidate anchor of a row (its regions), not one per edge.
    val RL_COUNTS = listOf(4, 3, 45, 6, 25, 5, 25, 5)
  }
}
