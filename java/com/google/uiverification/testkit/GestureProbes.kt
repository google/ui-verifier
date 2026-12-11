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

import com.google.uiverification.aspect.Anchor
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.DragOrigin
import com.google.uiverification.aspect.TargetResolution
import com.google.uiverification.aspect.TraceCapture
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.diff.ScreenAnalysis

/**
 * Gesture probes (docs/trace_explorer.md, "Gesture probes"): what a target of the legacy traces
 * does when it gets another gesture than the one its trace sends.
 *
 * A trace step compares how both apps respond to its own gesture. A target can respond to other
 * gestures too, on one app only: a reorder handle that a row's click area covers in the migrated
 * app opens the row on a tap, where the legacy handle does nothing. Which handler took a touch is
 * not observable across toolkits, so a probe compares the observed effect of the input, including
 * "nothing happened", as any trace step does.
 *
 * For each step of a legacy trace whose prefix ran as written and whose target resolved, the probe
 * traces are the prefix and one gesture of the fixed set {tap, long press} that differs from the
 * step's own gesture, at the point where the step's gesture touches: the target's center, or for a
 * row drag from a point in the row ([DragOrigin.CONTAINER]) that point ([UiAction.Click.fx]).
 * Swipes and drags are never probes: they move content, and what they do depends on how far they
 * go. Fields (set text, IME action, a target named by a hint or as editable, or one that is a field
 * on the screen before its step) and scrolls are not probed: a long press on a field opens the
 * toolkit's own text toolbar, and the center of a scrolling container is not an element of its own.
 *
 * Each (target, point, gesture) is probed once, at its first step in suite order, and never when a
 * trace already sends that gesture to that target at that point.
 */
object GestureProbes {

  /** The name prefix of probe traces. */
  const val PREFIX = "probe_"

  /** The file of the probe traces of a profile, next to its captures (AutoTracesJson format). */
  const val FILE = "probes.json"

  /**
   * The file with the number of probe traces and steps of a profile and their wall time, next to
   * its captures, on both sides (not deterministic: it has a time).
   */
  const val SUMMARY_FILE = "probes.txt"

  /** Horizontal fraction for the center of a container row. */
  private const val CENTER_FRACTION = 0.5f

  /**
   * The probe traces of the legacy [traces], named `probe_NN` in suite order. A step contributes
   * only if every step before it ran as written (`StepCapture.ranAsWritten`) and its own target
   * resolved.
   */
  fun derive(traces: List<TraceCapture>): List<UiTrace> {
    // Gestures that a trace already sends to a target at a point are compared already.
    val seen = LinkedHashSet<UiAction>()
    for (trace in traces) {
      if (trace.openingException != null) continue
      for (step in trace.steps) {
        if (step.unverifiedReason != null || step.exception != null) break
        when {
          step.resolution == TargetResolution.RESOLVED ->
            seen.add(step.anchorFallback ?: step.action)
          !step.ranAsWritten -> break
        }
      }
    }
    val out = ArrayList<UiTrace>()
    for (trace in traces) {
      if (trace.openingException != null) continue
      val caseName = InputCase.caseNameFromTraceName(trace.name)
      val prefix = ArrayList<UiAction>()
      // The screen that the next step acts on (the last settled one).
      var screen = trace.initial
      for (step in trace.steps) {
        // A step that could not be verified on the legacy app, or that the legacy app threw in,
        // leaves the rest of its trace unreliable as a prefix and is no target of a probe.
        if (step.unverifiedReason != null || step.exception != null) break
        if (step.resolution != TargetResolution.RESOLVED) {
          if (!step.ranAsWritten) break
          prefix.add(step.action)
          step.settled?.let { screen = it }
          continue
        }
        // Where the gesture really touched: the anchor that the replay fell back to, if any.
        val touched = step.anchorFallback ?: step.action
        if (!namesField(screen, touched)) {
          for (probe in probesOf(touched)) {
            if (!seen.add(probe)) continue
            out.add(UiTrace(name(out.size), prefix + probe, inputCase = caseName))
          }
        }
        // The prefix replays the step as it is written; the trace runner falls back as it did.
        prefix.add(step.action)
        step.settled?.let { screen = it }
      }
    }
    return out
  }

  /**
   * Whether the target of [action] is a field on [screen], also when the trace names it by its
   * text: a long press on a field opens the toolkit's own text toolbar.
   */
  private fun namesField(screen: CaptureResult, action: UiAction): Boolean {
    val target = action.target ?: return false
    return ScreenAnalysis(screen).resolve(target)?.editable == true
  }

  /** The name of the probe trace at [index]. */
  fun name(index: Int): String = "$PREFIX${index.toString().padStart(2, '0')}"

  /**
   * The probe gestures of a step that sent [action]: tap and long press at the point where it
   * touches, without its own gesture; none for an action that is not probed.
   */
  fun probesOf(action: UiAction): List<UiAction> =
    when (action) {
      is UiAction.Click ->
        if (action.anchor != Anchor.CENTER || isField(action.target)) {
          emptyList()
        } else {
          listOf(UiAction.LongClick(action.target, action.fx))
        }
      is UiAction.LongClick ->
        if (isField(action.target)) {
          emptyList()
        } else {
          listOf(UiAction.Click(action.target, fx = action.fx))
        }
      is UiAction.Toggle ->
        if (isField(action.target)) {
          emptyList()
        } else {
          listOf(UiAction.LongClick(action.target))
        }
      is UiAction.Swipe ->
        // A swipe of a scrolling container is a scroll.
        if (action.target.scrollable == true || isField(action.target)) {
          emptyList()
        } else {
          listOf(UiAction.Click(action.target), UiAction.LongClick(action.target))
        }
      is UiAction.Drag -> {
        val drag = action.drag
        when {
          isField(action.target) -> emptyList()
          drag.origin == DragOrigin.CONTAINER -> {
            // Without fx, the center of the row; a hand-written drag from an edge of the row
            // (from START or END without fx) is not probed, as a drag from an edge of its target.
            val fx = drag.fx ?: if (drag.from == Anchor.CENTER) CENTER_FRACTION else null
            if (fx == null) {
              emptyList()
            } else {
              listOf(UiAction.Click(action.target, fx = fx), UiAction.LongClick(action.target, fx))
            }
          }
          drag.from == Anchor.CENTER ->
            listOf(UiAction.Click(action.target), UiAction.LongClick(action.target))
          // A drag from an edge of its target: a long press has no edge anchor.
          else -> emptyList()
        }
      }
      is UiAction.SetText,
      is UiAction.PerformImeAction,
      UiAction.PressBack,
      is UiAction.Interrupt -> emptyList()
    }

  /** Whether [target] names a field: by its role, or by a hint, which only fields show. */
  private fun isField(target: UiTarget): Boolean = target.editable == true || target.hint != null

  /**
   * The names of the probe traces of [probes] that test nothing on the legacy app, as the case
   * traces that do not resolve: a step before the probe did not run as written, the probe's target
   * did not resolve, or a step could not be verified ([captures] are the legacy captures of the
   * probes, by name).
   */
  fun untested(probes: List<UiTrace>, captures: List<TraceCapture>): Set<String> {
    val byName = LinkedHashMap<String, TraceCapture>()
    for (c in captures) byName[c.name] = c
    val out = LinkedHashSet<String>()
    for (probe in probes) {
      val capture = runOf(probe, probes, byName)
      if (capture == null || capture.openingException != null) {
        out.add(probe.name)
        continue
      }
      if (capture.steps.size < probe.actions.size) {
        out.add(probe.name)
        continue
      }
      for (i in probe.actions.indices) {
        val step = capture.steps[i]
        val last = i == probe.actions.size - 1
        val ran = if (last) step.targetResolved else step.ranAsWritten
        if (!ran || step.unverifiedReason != null || step.exception != null) {
          out.add(probe.name)
          break
        }
      }
    }
    return out
  }

  /**
   * The capture that executed [probe]'s steps: its own capture in [byName], or the capture of a
   * probe with the same [UiTrace.inputCase] whose actions start with [probe]'s (when prefix pruning
   * merged [probe] into the longer probe).
   */
  private fun runOf(
    probe: UiTrace,
    probes: List<UiTrace>,
    byName: Map<String, TraceCapture>,
  ): TraceCapture? {
    byName[probe.name]?.let {
      return it
    }
    val probeCase = probe.inputCase ?: InputCase.caseNameFromTraceName(probe.name)
    for (other in probes) {
      val capture = byName[other.name] ?: continue
      val otherCase = other.inputCase ?: InputCase.caseNameFromTraceName(other.name)
      if (
        otherCase == probeCase &&
          other.actions.size >= probe.actions.size &&
          other.actions.subList(0, probe.actions.size) == probe.actions
      ) {
        return capture
      }
    }
    return null
  }
}
