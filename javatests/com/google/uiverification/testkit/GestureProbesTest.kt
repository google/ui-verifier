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
import com.google.uiverification.aspect.AffordanceAspect
import com.google.uiverification.aspect.Anchor
import com.google.uiverification.aspect.CaptureConditions
import com.google.uiverification.aspect.CaptureNode
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.CaptureWindow
import com.google.uiverification.aspect.DragOrigin
import com.google.uiverification.aspect.DragSpec
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.ScreenState
import com.google.uiverification.aspect.StepCapture
import com.google.uiverification.aspect.SwipeDirection
import com.google.uiverification.aspect.TargetResolution
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TraceCapture
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Unit tests for [GestureProbes]: probe derivation, anchor fallback handling, and filtering. */
@RunWith(JUnit4::class)
class GestureProbesTest {

  @Test
  fun eachStepGetsTheGesturesOfTheSetThatItDoesNotSend() {
    val a = UiTarget(text = "A")
    val b = UiTarget(text = "B")
    val c = UiTarget(text = "C", checkable = true)
    val trace = run("t", UiAction.Click(a), UiAction.LongClick(b), UiAction.Toggle(c))
    val probe2 = listOf(UiAction.Click(a), UiAction.LongClick(b), UiAction.LongClick(c))

    assertThat(GestureProbes.derive(listOf(trace)))
      .containsExactly(
        UiTrace("probe_00", listOf(UiAction.LongClick(a))),
        UiTrace("probe_01", listOf(UiAction.Click(a), UiAction.Click(b))),
        UiTrace("probe_02", probe2),
      )
      .inOrder()
  }

  /** A row dragged from a point in the row is probed at that point, not at its text. */
  @Test
  fun aRowDragIsProbedWhereItsFingerGoes() {
    val row = UiTarget(text = "Alpha")
    val drag =
      UiAction.Drag(row, DragSpec(origin = DragOrigin.CONTAINER, fx = 0.9f, dyRows = 1.25f))
    val own = UiAction.Drag(UiTarget(contentDescription = "Handle"), DragSpec(dyDp = 60f))

    assertThat(GestureProbes.derive(listOf(run("t", drag), run("u", own))))
      .containsExactly(
        UiTrace("probe_00", listOf(UiAction.Click(row, fx = 0.9f))),
        UiTrace("probe_01", listOf(UiAction.LongClick(row, 0.9f))),
        UiTrace("probe_02", listOf(UiAction.Click(own.target))),
        UiTrace("probe_03", listOf(UiAction.LongClick(own.target))),
      )
      .inOrder()
  }

  /** The anchor that the replay fell back to is where the gesture touched. */
  @Test
  fun aDragThatFellBackIsProbedAtTheAnchorThatResponded() {
    val row = UiTarget(text = "Alpha")
    val written =
      UiAction.Drag(row, DragSpec(origin = DragOrigin.CONTAINER, fx = 0.1f, dyRows = 1f))
    val fallback =
      UiAction.Drag(row, DragSpec(origin = DragOrigin.CONTAINER, fx = 0.9f, dyRows = 1f))
    val trace =
      TraceCapture(
        "t",
        INITIAL,
        steps =
          listOf(
            StepCapture(written, TargetResolution.RESOLVED, anchorFallback = fallback),
            StepCapture(UiAction.Click(UiTarget(text = "Done")), TargetResolution.RESOLVED),
          ),
      )

    val probes = GestureProbes.derive(listOf(trace))

    assertThat(probes.take(2))
      .containsExactly(
        UiTrace("probe_00", listOf(UiAction.Click(row, fx = 0.9f))),
        UiTrace("probe_01", listOf(UiAction.LongClick(row, 0.9f))),
      )
      .inOrder()
    // Later probes replay the step as written; the trace runner falls back again.
    assertThat(probes[2].actions.first()).isEqualTo(written)
  }

  @Test
  fun aGestureIsProbedOncePerTargetAndNeverWhenATraceSendsIt() {
    val a = UiTarget(text = "A")
    val b = UiTarget(text = "B")
    val traces =
      listOf(
        run("t", UiAction.Click(a), UiAction.Click(b)),
        run("u", UiAction.Click(b)),
        run("v", UiAction.PressBack, UiAction.LongClick(a)),
      )

    assertThat(GestureProbes.derive(traces))
      .containsExactly(UiTrace("probe_00", listOf(UiAction.Click(a), UiAction.LongClick(b))))
  }

  @Test
  fun fieldsScrollsEdgesAndBackAreNotProbed() {
    val traces =
      listOf(
        run(
          "t",
          UiAction.SetText(UiTarget(hint = "Name"), "x"),
          UiAction.PerformImeAction(UiTarget(hint = "Name")),
          UiAction.Click(UiTarget(hint = "Name")),
          UiAction.Click(UiTarget(text = "Field", editable = true)),
          UiAction.Swipe(UiTarget(text = "List", scrollable = true), SwipeDirection.UP),
          UiAction.Click(UiTarget(text = "Edge"), Anchor.END),
          UiAction.Drag(UiTarget(text = "Edge"), DragSpec(dxDp = 50f, from = Anchor.START)),
          UiAction.PressBack,
        )
      )

    assertThat(GestureProbes.derive(traces)).isEmpty()
  }

  @Test
  fun aRowSwipeIsProbedAtItsTarget() {
    val row = UiTarget(text = "Row")
    val swipe = UiAction.Swipe(row, SwipeDirection.START, DragOrigin.CONTAINER)

    assertThat(GestureProbes.derive(listOf(run("t", swipe))).map { it.actions.single() })
      .containsExactly(UiAction.Click(row), UiAction.LongClick(row))
      .inOrder()
  }

  /** Probes stop at a step that did not run as written; a step that does not apply goes on. */
  @Test
  fun aPrefixMustHaveRunAsWritten() {
    val scroll = UiAction.Swipe(UiTarget(text = "List", scrollable = true), SwipeDirection.UP)
    val a = UiAction.Click(UiTarget(text = "A"))
    val gone = UiAction.Click(UiTarget(text = "Gone"))
    val b = UiAction.Click(UiTarget(text = "B"))
    val trace =
      TraceCapture(
        "t",
        INITIAL,
        steps =
          listOf(
            StepCapture(scroll, TargetResolution.NOT_APPLICABLE, settled = INITIAL),
            StepCapture(a, TargetResolution.RESOLVED),
            StepCapture(gone, TargetResolution.UNRESOLVED),
            StepCapture(b, TargetResolution.NOT_RUN),
          ),
      )
    val unverified =
      TraceCapture(
        "u",
        INITIAL,
        steps =
          listOf(StepCapture(b, TargetResolution.RESOLVED, unverifiedReason = "did not settle")),
      )

    assertThat(GestureProbes.derive(listOf(trace, unverified)))
      .containsExactly(UiTrace("probe_00", listOf(scroll, UiAction.LongClick(a.target))))
  }

  @Test
  fun probesThatTestNothingOnTheLegacyAppAreDropped() {
    val a = UiAction.Click(UiTarget(text = "A"))
    val probes =
      listOf(
        UiTrace("probe_00", listOf(UiAction.LongClick(a.target))),
        UiTrace("probe_01", listOf(a, UiAction.LongClick(UiTarget(text = "B")))),
        UiTrace("probe_02", listOf(UiAction.LongClick(UiTarget(text = "C")))),
        UiTrace("probe_03", listOf(UiAction.LongClick(UiTarget(text = "D")))),
      )
    val captures =
      listOf(
        // Kept although nothing happened.
        run("probe_00", UiAction.LongClick(a.target)),
        TraceCapture(
          "probe_01",
          INITIAL,
          steps =
            listOf(
              StepCapture(a, TargetResolution.UNRESOLVED),
              StepCapture(probes[1].actions[1], TargetResolution.NOT_RUN),
            ),
        ),
        TraceCapture(
          "probe_02",
          INITIAL,
          steps = listOf(StepCapture(probes[2].actions[0], TargetResolution.AMBIGUOUS)),
        ),
      )

    assertThat(GestureProbes.untested(probes, captures))
      .containsExactly("probe_01", "probe_02", "probe_03")
  }

  /** A field that a trace names by the text typed into it is a field all the same. */
  @Test
  fun aFieldNamedByItsTextIsNotProbed() {
    val field = NodeId("0/0")
    val fb = PxRect(10f, 10f, 390f, 60f)
    val button = NodeId("0/1")
    val bb = PxRect(10f, 70f, 390f, 120f)
    val screen =
      CaptureResult(
        density = 1f,
        conditions = CaptureConditions(360, 640, 1f, CaptureConditions.LayoutDirection.LTR, false),
        state =
          ScreenState(
            aspects =
              listOf(
                TextAspect(field, fb, "p", "alice", 1, 40f, 40f, null),
                AffordanceAspect(
                  field,
                  fb,
                  "p",
                  setOf(AffordanceAspect.Action.CLICK, AffordanceAspect.Action.EDIT),
                  enabled = true,
                  checked = null,
                ),
                TextAspect(button, bb, "p", "Log in", 1, 100f, 100f, null),
                AffordanceAspect(button, bb, "p", setOf(AffordanceAspect.Action.CLICK), true, null),
              ),
            nodes =
              listOf(
                CaptureNode(NodeId("0"), null, PxRect(0f, 0f, 400f, 800f)),
                CaptureNode(field, NodeId("0"), fb),
                CaptureNode(button, NodeId("0"), bb),
              ),
            windows = listOf(CaptureWindow(0, PxRect(0f, 0f, 400f, 800f), null, null)),
          ),
      )
    val typed = UiAction.Click(UiTarget(text = "alice"))
    val logIn = UiAction.Click(UiTarget(text = "Log in"))
    val trace =
      TraceCapture(
        "t",
        screen,
        steps =
          listOf(
            StepCapture(typed, TargetResolution.RESOLVED, settled = screen),
            StepCapture(logIn, TargetResolution.RESOLVED, settled = screen),
          ),
      )

    assertThat(GestureProbes.derive(listOf(trace)))
      .containsExactly(UiTrace("probe_00", listOf(typed, UiAction.LongClick(logIn.target))))
  }

  /**
   * Steps that crashed or traces that failed on open yield no probes, do not suppress later traces
   * from probing the same target, and count as untested when a probe itself throws.
   */
  @Test
  fun crashingStepsAndOpeningExceptionsYieldNoProbesAndAreUntested() {
    val a = UiAction.Click(UiTarget(text = "A"))
    val b = UiAction.Click(UiTarget(text = "B"))
    val failedOpen =
      TraceCapture(
        "t0",
        INITIAL,
        steps = listOf(StepCapture(a, TargetResolution.RESOLVED)),
        openingException = "java.lang.RuntimeException: crashed on open",
      )
    val threwAtFirst =
      TraceCapture(
        "t1",
        INITIAL,
        steps =
          listOf(
            StepCapture(
              a,
              TargetResolution.RESOLVED,
              exception = "java.lang.RuntimeException: boom",
            ),
            StepCapture(b, TargetResolution.RESOLVED),
          ),
      )
    val healthy = run("t2", UiAction.LongClick(a.target))

    // Neither failedOpen nor threwAtFirst marks Click(a) as already exercised, so healthy still
    // gets its tap probe on A.
    val derived = GestureProbes.derive(listOf(failedOpen, threwAtFirst, healthy))
    assertThat(derived).containsExactly(UiTrace("probe_00", listOf(a)))

    val probeCaptureWithException =
      TraceCapture(
        "probe_00",
        INITIAL,
        steps =
          listOf(
            StepCapture(a, TargetResolution.RESOLVED, exception = "java.lang.IllegalStateException")
          ),
      )
    assertThat(GestureProbes.untested(derived, listOf(probeCaptureWithException)))
      .containsExactly("probe_00")
  }

  /**
   * Probes derived from `auto_case_<name>_<k>` traces preserve `<name>` in [UiTrace.inputCase],
   * survive `probes.json` round-trips, and match prefixes only within the same input case.
   */
  @Test
  fun probesFromInputCaseTracesPreserveCaseNameAndPrefixScope() {
    val fill = UiAction.SetText(UiTarget(hint = "Username"), "alice")
    val submit = UiAction.Click(UiTarget(text = "Log in"))
    val extra = UiAction.Click(UiTarget(text = "Details"))
    val caseATrace = run("auto_case_registered_0", fill, submit)
    val caseBTrace = run("auto_case_locked_0", fill, submit, extra)

    val derived = GestureProbes.derive(listOf(caseATrace, caseBTrace))

    assertThat(derived)
      .containsExactly(
        UiTrace(
          "probe_00",
          listOf(fill, UiAction.LongClick(submit.target)),
          inputCase = "registered",
        ),
        UiTrace(
          "probe_01",
          listOf(fill, submit, UiAction.LongClick(extra.target)),
          inputCase = "locked",
        ),
      )
      .inOrder()

    val roundTripped = AutoTracesJson.read(AutoTracesJson.write(derived)).traces
    assertThat(roundTripped).isEqualTo(derived)

    // A shorter probe under "registered" is not covered by a longer capture under "locked".
    val prefixA = UiTrace("probe_10", listOf(fill), inputCase = "registered")
    val longerB = UiTrace("probe_11", listOf(fill, submit), inputCase = "locked")
    val longerBCapture = run("probe_11", fill, submit)
    assertThat(GestureProbes.untested(listOf(prefixA, longerB), listOf(longerBCapture)))
      .containsExactly("probe_10")
  }

  /** A legacy capture of [actions], every step resolved. */
  private fun run(name: String, vararg actions: UiAction): TraceCapture =
    TraceCapture(name, INITIAL, steps = actions.map { StepCapture(it, TargetResolution.RESOLVED) })

  private companion object {
    val INITIAL =
      CaptureResult(
        1f,
        CaptureConditions(360, 640, 1f, CaptureConditions.LayoutDirection.LTR, night = false),
        emptyList(),
      )
  }
}
