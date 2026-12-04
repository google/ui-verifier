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

import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.StepCapture
import com.google.uiverification.aspect.TargetResolution
import com.google.uiverification.aspect.TraceCapture
import com.google.uiverification.diff.ScreenAnalysis
import com.google.uiverification.testkit.TraceExplorer.TERMINAL

/**
 * The replay check of one synthesized trace on the legacy capture that follows exploration.
 *
 * @property unresolvedStep the first step whose target did not resolve, or null.
 * @property mismatchedSteps the steps that reached another abstract state than exploration
 *   predicted ([SynthesizedTraceResult.expected]).
 */
data class TraceValidation(
  val name: String,
  val unresolvedStep: Int?,
  val mismatchedSteps: List<Int>,
) {
  /** Whether the trace is kept: every step resolved on the legacy app. */
  val kept: Boolean
    get() = unresolvedStep == null
}

/**
 * Checks synthesized traces against the legacy capture that runs them right after exploration:
 * every step must resolve, and should reach the abstract state exploration predicted.
 *
 * A trace with an unresolved step tests nothing it was built for, so it is dropped from
 * `autotraces.json` and from the capture. A trace that resolves but reaches another state than
 * predicted is kept and reported: it still records the legacy behavior, and the difference comes
 * from the abstraction merging states that behave differently along another path (or from an app
 * that is not deterministic, which a second legacy capture shows).
 */
object AutoTraceValidation {

  /**
   * The outcome of a step as exploration records it: a state hash, or why there is none. [opened]
   * is the screen as it opened, for [TraceExplorer.leftMigrationTargets].
   */
  fun outcome(
    step: StepCapture,
    editTags: Map<String, String>,
    opened: CaptureResult? = null,
  ): String {
    if (step.resolution != TargetResolution.RESOLVED) return "UNRESOLVED:${step.resolution}"
    if (TraceExplorer.isTerminal(step.sideEffects) != null) return TERMINAL
    val settled = step.settled ?: return "NOSETTLE"
    if (opened != null && TraceExplorer.leftMigrationTargets(opened, settled)) return TERMINAL
    return ScreenAnalysis(settled, editTags).abstractState().hash
  }

  /**
   * Validates each capture of [captures] that [expected] predicts; traces without a prediction are
   * skipped.
   */
  fun check(
    captures: List<TraceCapture>,
    expected: Map<String, List<String>>,
    editTags: Map<String, String>,
  ): List<TraceValidation> {
    val out = mutableListOf<TraceValidation>()
    for (t in captures) {
      val exp = expected[t.name] ?: continue
      var unresolved: Int? = null
      val mismatched = mutableListOf<Int>()
      for ((i, want) in exp.withIndex()) {
        val step = t.steps.getOrNull(i)
        // A scroll that does not apply on this profile (its content fits) ran as written; it
        // reaches another state than predicted, which is a mismatch, not an unresolved step.
        if (step == null || !step.ranAsWritten) {
          unresolved = i
          break
        }
        // An action exploration never probed has no prediction.
        if (want != TraceExplorer.UNPROBED && outcome(step, editTags, t.initial) != want) {
          mismatched.add(i)
        }
      }
      out.add(TraceValidation(t.name, unresolved, mismatched))
    }
    return out
  }
}
