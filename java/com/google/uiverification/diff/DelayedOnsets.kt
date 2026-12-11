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

import com.google.uiverification.aspect.AffordanceAspect
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.PxPoint
import com.google.uiverification.aspect.StepCapture
import com.google.uiverification.aspect.TraceCapture
import com.google.uiverification.aspect.UiAction

/**
 * Delayed onsets: an enabled or focused state that one app sets a short time after the other, so
 * that one captured state shows it on one side only and the next shows it on both (docs/diff.md,
 * "Delayed onsets").
 *
 * The trace runner settles a screen by running its frames and recompositions; it does not wait for
 * an app timer that requests no frame. A state that an app applies after a short delay (a migrated
 * field that takes the focus after `LaunchedEffect { delay(100) }` where the legacy one does in a
 * `post`) is therefore captured before it lands, and lands while the next step settles. A user does
 * not see a difference that lasts less than the response-time limit for an uninterrupted flow of
 * thought, 1 s (Card, Robertson & Mackinlay, "The Information Visualizer, an Information
 * Workspace", CHI 1991; Nielsen, "Usability Engineering", 1993, ch. 5.5): [FLOW_LIMIT_MS].
 *
 * A check of a state finding ([DiffReport.states]: [AffordanceDiff.ENABLED] or
 * [AffordanceDiff.FOCUSED]) at state `s` (the opening screen, or the settled screen of a step) that
 * does not match is moved out of the finding into a report-only [DELAYED_ONSET] check of `s` when
 * all of these hold (the early side E shows value `v` at `s`, the late side L does not):
 * 1. the next state `s + 1` is the settled screen of the next step, compared on both sides, which
 *    both apps ran as on a device ([StepCapture.unverifiedReason]) and not through a gesture
 *    fallback ([StepCapture.anchorFallback]);
 * 2. at `s + 1` the state finding of the same two elements (the same actions, in the same place on
 *    each side) has the same check matched with value `v`: L reached E's value, and E kept it;
 * 3. the step to `s + 1` did not touch the element on either side: no back press, swipe, or drag,
 *    no text input or IME action when the element takes text, and a touch whose recorded point is
 *    outside the element's bounds at `s` and at `s + 1`;
 * 4. the step changed no value of that state on the early side: every element of E's screen at `s`
 *    that is still there at `s + 1` has the same value, and for the focus no element that appeared
 *    takes it. A step that acts on the state shows it on the side that was not waiting for a timer;
 * 5. the value landed within [FLOW_LIMIT_MS] of `s` on L's clock. The moment it landed is not
 *    captured; it is at most the clock of `s + 1`, `settledMs_L(s + 1) - settledMs_L(s)` (the
 *    opening screen is at 0, [StepCapture.startMs]), and this upper bound must be within the limit.
 *    A value that landed in time but whose next step settled later is still reported.
 *
 * The same check, with the same values, of the same two elements on the probed screens of `s`
 * ([DiffReport.probedStates], that screen with the emptiness of its fields flipped, taken right
 * after it) moves with it, and the report-only check says so.
 *
 * Steps whose clock was not recorded, or does not move forward, are never relaxed. A migration that
 * never sets the state, sets another value, or sets it later than the limit is still reported.
 */
internal object DelayedOnsets {

  /** The dimension of the report-only check of a relaxed state difference. */
  const val DELAYED_ONSET = "delayed onset"

  /**
   * The response-time limit for an uninterrupted flow of thought, in milliseconds (Card, Robertson
   * & Mackinlay 1991; Nielsen 1993): a state that lands within it after another app's is not a
   * difference a user sees.
   */
  const val FLOW_LIMIT_MS = 1000L

  /** The index of the opening screen among the states of a trace. */
  private const val OPENING = -1

  /** The trace's reports with the delayed onsets moved into report-only checks. */
  class Relaxed(
    val initialReport: DiffReport,
    val initialReportOnlyChecks: List<Check>,
    val steps: List<StepDiffReport>,
  )

  /**
   * Returns [initialReport], [initialReportOnlyChecks], and [steps] with the state checks that are
   * delayed onsets of [legacy] and [migrated] moved into report-only [DELAYED_ONSET] checks.
   */
  fun relax(
    legacy: TraceCapture,
    migrated: TraceCapture,
    initialReport: DiffReport,
    initialReportOnlyChecks: List<Check>,
    steps: List<StepDiffReport>,
    config: DiffConfig,
  ): Relaxed {
    val byIndex = HashMap<Int, StepDiffReport>(steps.size)
    for (step in steps) {
      require(byIndex.put(step.index, step) == null) { "Duplicate step index: ${step.index}" }
    }
    val context = Context(legacy, migrated, byIndex, config)
    val (initial, initialChecks) = relaxState(OPENING, initialReport, context)
    val out = ArrayList<StepDiffReport>(steps.size)
    for (step in steps) {
      val settled = step.settledReport
      if (settled == null) {
        out.add(step)
        continue
      }
      val (report, checks) = relaxState(step.index, settled, context)
      if (checks.isEmpty()) {
        out.add(step)
        continue
      }
      out.add(
        StepDiffReport(
          step.index,
          step.action,
          step.checks,
          step.heldReport,
          report,
          step.gate,
          step.reportOnlyChecks + checks,
          step.afterUnrunStep,
        )
      )
    }
    return Relaxed(initial, initialReportOnlyChecks + initialChecks, out)
  }

  private class Context(
    val legacy: TraceCapture,
    val migrated: TraceCapture,
    val reports: Map<Int, StepDiffReport>,
    val config: DiffConfig,
  )

  /**
   * [report] of state [s] without its delayed onsets, and their report-only checks. A check of the
   * probed screens ([DiffReport.probedStates], the same moment with the emptiness of the fields
   * flipped) is moved too when it is the same check, with the same values, of the same two elements
   * as a delayed onset of the screens as captured.
   */
  private fun relaxState(
    s: Int,
    report: DiffReport,
    context: Context,
  ): Pair<DiffReport, List<Check>> {
    val relaxed = ArrayList<Check>()
    // The relaxed checks of the screens as captured, with their finding, for the probed screens.
    val moved = ArrayList<Pair<Finding, Check>>()
    val alsoProbed = HashSet<Int>()
    val states = ArrayList<Finding>(report.states.size)
    for (finding in report.states) {
      val kept = ArrayList<Check>(finding.checks.size)
      for (check in finding.checks) {
        val onset = delayedOnset(finding, check, s, context)
        if (onset == null) {
          kept.add(check)
        } else {
          relaxed.add(onset)
          moved.add(Pair(finding, check))
        }
      }
      keep(finding, kept, states)
    }
    if (moved.isEmpty()) return Pair(report, emptyList())
    val legacyTolerances =
      context.config.at(
        checkNotNull(capture(context.legacy, s)) { "No legacy screen at step $s" }.density
      )
    val migratedTolerances =
      context.config.at(
        checkNotNull(capture(context.migrated, s)) { "No migrated screen at step $s" }.density
      )
    val probed = ArrayList<Finding>(report.probedStates.size)
    for (finding in report.probedStates) {
      val kept = ArrayList<Check>(finding.checks.size)
      for (check in finding.checks) {
        var same = -1
        if (check.verdict == Verdict.UNMATCHED) {
          for ((index, pair) in moved.withIndex()) {
            val (relaxedFinding, relaxedCheck) = pair
            val sameCheck =
              relaxedCheck.dimension == check.dimension &&
                relaxedCheck.legacy == check.legacy &&
                relaxedCheck.migrated == check.migrated
            if (
              sameCheck &&
                sameElement(finding.legacy, relaxedFinding.legacy, legacyTolerances) &&
                sameElement(finding.migrated, relaxedFinding.migrated, migratedTolerances)
            ) {
              same = index
              break
            }
          }
        }
        if (same >= 0) alsoProbed.add(same) else kept.add(check)
      }
      keep(finding, kept, probed)
    }
    val checks = ArrayList<Check>(relaxed.size)
    for ((index, check) in relaxed.withIndex()) {
      val entry =
        if (index !in alsoProbed) {
          check
        } else {
          Check(
            check.dimension,
            check.verdict,
            check.legacy + ALSO_PROBED,
            check.migrated + ALSO_PROBED,
            check.category,
          )
        }
      checks.add(entry)
    }
    return Pair(report.withStates(states, probed), checks)
  }

  /** The note of a delayed onset that the probed screens showed too. */
  private const val ALSO_PROBED = "; also on the probed screens"

  /** Adds [finding] with only its [kept] checks to [out], unless none is left. */
  private fun keep(finding: Finding, kept: List<Check>, out: MutableList<Finding>) {
    when {
      kept.size == finding.checks.size -> out.add(finding)
      kept.isNotEmpty() -> out.add(Finding(finding.legacy, finding.migrated, kept))
    }
  }

  private fun sameElement(a: Aspect?, b: Aspect?, tolerances: Tolerances): Boolean =
    a is AffordanceAspect && b is AffordanceAspect && sameElement(a, b, tolerances)

  /** The report-only check of [check] of [finding] at state [s], or `null` when it decides. */
  private fun delayedOnset(finding: Finding, check: Check, s: Int, context: Context): Check? {
    if (check.verdict != Verdict.UNMATCHED) return null
    val dimension = check.dimension
    if (dimension != AffordanceDiff.FOCUSED) return null
    val legacyAspect = finding.legacy as? AffordanceAspect ?: return null
    val migratedAspect = finding.migrated as? AffordanceAspect ?: return null

    // 1. The next state: the settled screens of the next step, run as on a device on both sides.
    val next = s + 1
    val nextReport = context.reports[next]?.settledReport ?: return null
    if (next >= context.legacy.steps.size || next >= context.migrated.steps.size) return null
    val legacyStep = context.legacy.steps[next]
    val migratedStep = context.migrated.steps[next]
    for (step in listOf(legacyStep, migratedStep)) {
      if (step.settled == null || step.unverifiedReason != null || step.anchorFallback != null) {
        return null
      }
    }
    val legacyAt = capture(context.legacy, s) ?: return null
    val migratedAt = capture(context.migrated, s) ?: return null
    val legacyNext = checkNotNull(legacyStep.settled) { "The legacy step did not settle" }
    val migratedNext = checkNotNull(migratedStep.settled) { "The migrated step did not settle" }
    val legacyTolerances = context.config.at(legacyAt.density)
    val migratedTolerances = context.config.at(migratedAt.density)

    // 2. The same two elements at s + 1, with the check matched on one side's value at s.
    var after: Check? = null
    for (candidate in nextReport.states) {
      val l = candidate.legacy as? AffordanceAspect ?: continue
      val m = candidate.migrated as? AffordanceAspect ?: continue
      if (!sameElement(l, legacyAspect, legacyTolerances)) continue
      if (!sameElement(m, migratedAspect, migratedTolerances)) continue
      after = candidate.checks.firstOrNull { it.dimension == dimension }
      break
    }
    if (after == null || after.verdict != Verdict.MATCHED) return null
    val value = after.legacy
    val migratedLate =
      when (value) {
        check.legacy -> true
        check.migrated -> false
        else -> return null
      }

    // 3. The step did not touch the element on either side.
    if (touches(legacyStep, legacyAspect, legacyNext, legacyTolerances)) return null
    if (touches(migratedStep, migratedAspect, migratedNext, migratedTolerances)) return null

    // 4. The step changed no value of the state on the early side.
    val earlyAt = if (migratedLate) legacyAt else migratedAt
    val earlyNext = if (migratedLate) legacyNext else migratedNext
    val earlyTolerances = if (migratedLate) legacyTolerances else migratedTolerances
    if (!unchanged(earlyAt, earlyNext, dimension, earlyTolerances)) return null

    // 5. The value landed within the flow limit on the late side's clock.
    val late = if (migratedLate) context.migrated else context.legacy
    val from = if (s == OPENING) 0L else late.steps[s].settledMs ?: return null
    val lateStep = late.steps[next]
    val start = lateStep.startMs ?: return null
    val to = lateStep.settledMs ?: return null
    if (start < from || to < start) return null
    val within = to - from
    if (within > FLOW_LIMIT_MS) return null

    val at = if (s == OPENING) "the opening screen" else "step $s"
    val lateValue = if (migratedLate) check.migrated else check.legacy
    val lateText =
      "$dimension $lateValue at $at, $value at step $next: landed within $within ms " +
        "(limit $FLOW_LIMIT_MS ms)"
    val earlyText = "$dimension $value at $at and at step $next"
    return Check(
      DELAYED_ONSET,
      Verdict.UNOBSERVABLE,
      if (migratedLate) earlyText else lateText,
      if (migratedLate) lateText else earlyText,
      Category.COMPONENT,
    )
  }

  /** The capture of state [s] of [trace]: the opening screen, or the settled screen of step [s]. */
  private fun capture(trace: TraceCapture, s: Int): CaptureResult? =
    if (s == OPENING) trace.initial else trace.steps.getOrNull(s)?.settled

  /**
   * Whether [step] may have acted on [element], shown at the state before and as [next] after: a
   * back press, a swipe or a drag, text input or an IME action when [element] takes text, or a
   * touch without a recorded point or with one inside [element] before or after.
   */
  private fun touches(
    step: StepCapture,
    element: AffordanceAspect,
    next: CaptureResult,
    tolerances: Tolerances,
  ): Boolean {
    val action = if (step.action is UiAction.Interrupt) step.action.action else step.action
    when (action) {
      is UiAction.Interrupt -> return true
      is UiAction.PressBack,
      is UiAction.Swipe,
      is UiAction.Drag -> return true
      is UiAction.SetText,
      is UiAction.PerformImeAction -> return AffordanceAspect.Action.EDIT in element.actions
      is UiAction.Click,
      is UiAction.LongClick,
      is UiAction.Toggle -> {
        val delivery = step.delivery ?: return true
        val after = find(next, element, tolerances)
        val point = PxPoint(delivery.x, delivery.y)
        return listOfNotNull(element.bounds, after?.bounds).any { it.containsInclusive(point) }
      }
    }
  }

  /**
   * Whether every actionable element of [before] that is still in [after] has the same value of
   * [dimension] there, and, for the focus, no element that appeared in [after] has it.
   */
  private fun unchanged(
    before: CaptureResult,
    after: CaptureResult,
    dimension: String,
    tolerances: Tolerances,
  ): Boolean {
    val was = AffordanceDiff.actionable(before.state.aspects)
    val now = AffordanceDiff.actionable(after.state.aspects)
    for (element in was) {
      val later = now.firstOrNull { sameElement(it, element, tolerances) } ?: continue
      if (value(later, dimension) != value(element, dimension)) return false
    }
    if (dimension == AffordanceDiff.FOCUSED) {
      for (element in now) {
        if (!element.focused) continue
        if (was.none { sameElement(it, element, tolerances) }) return false
      }
    }
    return true
  }

  private fun value(aspect: AffordanceAspect, dimension: String): Boolean =
    if (dimension == AffordanceDiff.FOCUSED) aspect.focused else aspect.enabled

  /** The actionable element of [capture] that is [element], or `null`. */
  private fun find(
    capture: CaptureResult,
    element: AffordanceAspect,
    tolerances: Tolerances,
  ): AffordanceAspect? =
    AffordanceDiff.actionable(capture.state.aspects).firstOrNull {
      sameElement(it, element, tolerances)
    }

  /**
   * Whether [a] and [b], two affordances of the same app, are the same element: the same actions in
   * the same place within the position tolerance, whatever their states.
   */
  private fun sameElement(
    a: AffordanceAspect,
    b: AffordanceAspect,
    tolerances: Tolerances,
  ): Boolean = a.actions == b.actions && tolerances.samePlace(a.bounds, b.bounds)

  private fun DiffReport.withStates(states: List<Finding>, probedStates: List<Finding>) =
    DiffReport(
      findings = findings,
      probedFindings = probedFindings,
      screenChecks = screenChecks,
      affordances = affordances,
      probedAffordances = probedAffordances,
      config = config,
      unpairedDrawables = unpairedDrawables,
      probedUnpairedDrawables = probedUnpairedDrawables,
      reportOnlyChecks = reportOnlyChecks,
      descriptions = descriptions,
      probedDescriptions = probedDescriptions,
      entryCrossings = entryCrossings,
      probedEntryCrossings = probedEntryCrossings,
      exclusions = exclusions,
      probedExclusions = probedExclusions,
      states = states,
      probedStates = probedStates,
      accessibility = accessibility,
      probedAccessibility = probedAccessibility,
      accessibilityReportOnly = accessibilityReportOnly,
      probedAccessibilityReportOnly = probedAccessibilityReportOnly,
      selectors = selectors,
      selectorsReportOnly = selectorsReportOnly,
      outOfScope = outOfScope,
      probedOutOfScope = probedOutOfScope,
    )
}
