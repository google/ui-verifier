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

import com.google.uiverification.aspect.TraceCapture

/**
 * Checks the traces that a coverage exploration suggests ([SuggestedTraces]) against a replay of
 * them, and keeps of each trace only the steps that ran (docs/trace_coverage.md, "Checking the
 * suggested traces").
 *
 * A suggested trace chains edges of the exploration graph. Two screens that the abstract state
 * takes for one (several text fields that hold different values, a list after different deletions)
 * let the chain continue from an edge that was explored on the other screen, and the replay then
 * cannot find the step's target; a profile whose screen is taller scrolls further and leaves a
 * target off screen; a target may resolve and still not take the action (a text action on a field
 * that takes no text). Frozen into a seam, such a step is a step that grades nothing. Each
 * suggested trace is therefore replayed on every captured profile, and its first step that did not
 * run as planned there is found: whose target did not resolve to one element
 * (`TargetResolution.RESOLVED`), or whose action the executor could not perform
 * (`StepCapture.unverifiedReason`). A scroll that does not apply on a profile where its content
 * fits (`TargetResolution.NOT_APPLICABLE`) is not such a step: the trace goes on, and the diff
 * matches the step only with one that does not apply either.
 *
 * On the first profile, where the trace was planned, the trace is cut before that step ([cut]), and
 * a trace left without steps is dropped. On another profile, the trace keeps its steps and runs
 * only those before that step there ([limit], [UiTrace.stepsOn]): a swipe that scrolls further on a
 * taller profile does not take the later steps from the first profile. Every profile replays the
 * traces as the first profile kept them, so what one profile limits does not change what another
 * runs. Every cut and limit is recorded, for the coverage report and the file of suggestions.
 */
object SuggestedTraceCheck {

  /**
   * The suggested traces after one replay, and what was cut.
   *
   * @property kept the traces whose steps all ran, each cut before its first step that did not on
   *   the first profile ([cut]), or limited to the steps before it on another profile ([limit]).
   * @property cuts one line per cut, `<profile>/<trace> step <i> (<action>): <reason>; kept <n> of
   *   <m> steps` (or `dropped`) on the first profile, and `...; runs <n> of <m> steps on <profile>`
   *   on another.
   * @property droppedSteps the number of steps cut from the traces (first profile).
   * @property limitedSteps the number of steps that another profile does not run ([limit]).
   */
  data class Result(
    val kept: List<UiTrace>,
    val cuts: List<String>,
    val droppedSteps: Int,
    val limitedSteps: Int = 0,
  )

  /**
   * Truncates each of [traces] before its first step that did not run as planned in [replayed] on
   * the primary profile [profileName], dropping any trace left with 0 steps (unlike [limit], which
   * preserves all steps and only records a per-profile cap). A trace that the replay left out
   * because another trace starts with all its steps (a duplicate prefix, `TracePrefixCheck`) is
   * judged on that trace's steps.
   */
  fun cut(traces: List<UiTrace>, replayed: List<TraceCapture>, profileName: String): Result =
    check(traces, replayed, profileName, truncate = true)

  /**
   * Records a per-profile [UiTrace.stepsOn] cap for each of [traces] (already filtered by [cut] on
   * the primary profile) before its first step that did not run as planned in [replayed] on a
   * secondary profile [profileName]. Unlike [cut], the trace keeps all its steps (so other profiles
   * still run them), and [UiTrace.stepsOn]`[profileName]` records how many run on [profileName]
   * (`0`: none). A trace whose steps all ran there is returned as it is.
   */
  fun limit(traces: List<UiTrace>, replayed: List<TraceCapture>, profileName: String): Result =
    check(traces, replayed, profileName, truncate = false)

  private fun check(
    traces: List<UiTrace>,
    replayed: List<TraceCapture>,
    profileName: String,
    truncate: Boolean,
  ): Result {
    val runs = runs(traces, replayed)
    val kept = ArrayList<UiTrace>()
    val cuts = ArrayList<String>()
    var affected = 0
    for (trace in traces) {
      val run = runOf(trace, runs)
      val bad = if (run == null) null else firstBadStep(trace, run)
      if (bad == null) {
        // Not replayed at all, or every step ran as planned: keep as is.
        kept.add(trace)
        continue
      }
      val (index, reason) = bad
      affected += trace.actions.size - index
      if (truncate) {
        val outcome = if (index == 0) "dropped" else "kept $index of ${trace.actions.size} steps"
        cuts.add(
          "$profileName/${trace.name} step $index (${trace.actions[index]}): $reason; $outcome"
        )
        if (index > 0) kept.add(UiTrace(trace.name, trace.actions.subList(0, index)))
      } else {
        cuts.add(
          "$profileName/${trace.name} step $index (${trace.actions[index]}): $reason;" +
            " runs $index of ${trace.actions.size} steps on $profileName"
        )
        val stepsOn = LinkedHashMap(trace.stepsOn)
        stepsOn[profileName] = index
        kept.add(UiTrace(trace.name, trace.actions, stepsOn))
      }
    }
    return if (truncate) {
      Result(kept, cuts, droppedSteps = affected)
    } else {
      Result(kept, cuts, droppedSteps = 0, limitedSteps = affected)
    }
  }

  /** [traces] paired with their own replay in [replayed], in the order of [traces]. */
  private fun runs(
    traces: List<UiTrace>,
    replayed: List<TraceCapture>,
  ): List<Pair<UiTrace, TraceCapture>> {
    val byName = replayed.associateBy { it.name }
    return traces.mapNotNull { trace -> byName[trace.name]?.let { trace to it } }
  }

  /** The replay that ran [trace]'s steps: its own, or one of a trace that starts with them. */
  private fun runOf(trace: UiTrace, runs: List<Pair<UiTrace, TraceCapture>>): TraceCapture? {
    for ((other, capture) in runs) {
      if (other.name == trace.name) return capture
    }
    for ((other, capture) in runs) {
      if (
        other.actions.size >= trace.actions.size &&
          other.actions.subList(0, trace.actions.size) == trace.actions
      ) {
        return capture
      }
    }
    return null
  }

  /** The first of [trace]'s steps that did not run as planned in [run], and why, or `null`. */
  private fun firstBadStep(trace: UiTrace, run: TraceCapture): Pair<Int, String>? {
    run.openingException?.let {
      return 0 to "the legacy app threw $it while the screen opened"
    }
    for (index in trace.actions.indices) {
      val step = run.steps.getOrNull(index) ?: return index to "not run"
      // A scroll that does not apply here (its content fits) ran as written: it is kept.
      if (!step.ranAsWritten) return index to step.resolution.name
      val reason = step.unverifiedReason
      if (reason != null) return index to reason
      // Replayed, it would stop the trace with a legacy trace error.
      val thrown = step.exception
      if (thrown != null) return index to "the legacy app threw $thrown"
    }
    return null
  }
}
