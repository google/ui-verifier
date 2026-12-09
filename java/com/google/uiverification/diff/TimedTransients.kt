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
import com.google.uiverification.aspect.ContentDescriptionAspect
import com.google.uiverification.aspect.DrawableAspect
import com.google.uiverification.aspect.ImageAspect
import com.google.uiverification.aspect.PxPoint
import com.google.uiverification.aspect.SemanticsAspect
import com.google.uiverification.aspect.StepCapture
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TraceCapture
import com.google.uiverification.aspect.UiAction
import java.util.IdentityHashMap

/**
 * Timed transients: an element that both apps showed and that one app's timer removed earlier than
 * the other's because the two toolkits settle in different virtual time (docs/diff.md, "Timed
 * transients").
 *
 * The trace runner settles every step by running the app's frames and timers in virtual time, and
 * the toolkits take different times for the same step: a View long press with a ripple and a bottom
 * sheet animation takes longer than its Compose counterpart. An element that the app removes after
 * a delay, such as a snackbar that times out, then outlives a later step on the faster side only. A
 * user does not act when a screen settles, so which later step still shows the element depends on
 * the user's pace, not on the app; a difference there is not held against the migration.
 *
 * A finding at step `s` that only says an element is missing or unexpected is moved out of the
 * screen findings into a report-only [TIMED_TRANSIENT] check of the step, when all of these hold
 * (side X shows the element at `s`, side Y does not):
 * 1. both sides showed it: the screen diff of an earlier step `p` paired it (a finding with both
 *    aspects whose X aspect is the element), and on each side it is shown, with the same content
 *    and place, in every settled screen from its first step on that side (`aX`, `aY`; never the
 *    screen the trace opened on) until it goes;
 * 2. side Y lost it on its own: it is gone from Y from step `d` (`p < d <= s`) on, and no step of Y
 *    after `aY` up to `d` touched it (a touch delivered inside it, a swipe or drag whose target
 *    names its text) or pressed back;
 * 3. the app's state did not change when Y lost it: the state probes of Y after step `d` are those
 *    after step `d - 1`, and X's after step `d` are Y's, so the step that removed it on Y deleted
 *    or changed nothing the seam probes (a removal that a deletion caused is not a timer's);
 * 4. one lifetime explains both: Y's element lived less than `U = settledMs_Y(d) - startMs_Y(aY)`,
 *    X's element is at least `A = settledMs_X(s) - settledMs_X(aX)` old at `s`, and `A < U`;
 * 5. nothing else changed: in each step from `d` to `s`, every other difference in the screen,
 *    probed-screen, and state findings (style included: [DiffReport.findings],
 *    [DiffReport.probedFindings], [DiffReport.states], [DiffReport.probedStates]) was already a
 *    difference in the step before, and the step's own checks match. An action that removes an
 *    element on one side only (an app bar that expands and drops its menu icons) also moves or
 *    changes other elements there; a timer does not.
 *
 * Steps whose clock was not recorded ([StepCapture.startMs]), whose clock does not move forward, or
 * that a gesture fallback replaced ([StepCapture.anchorFallback], which replays the trace on a
 * fresh launch) are never relaxed. A migration that keeps the element longer than the legacy app
 * could have (`A >= U`), that never shows it, or that shows other content, is still reported.
 */
internal object TimedTransients {

  /** The dimension of the report-only check of a relaxed finding. */
  const val TIMED_TRANSIENT = "timed transient"

  /**
   * Returns [steps] with the findings of their settled screens that are timed transients of
   * [legacy] and [migrated] moved into report-only [TIMED_TRANSIENT] checks.
   */
  fun relax(
    legacy: TraceCapture,
    migrated: TraceCapture,
    steps: List<StepDiffReport>,
    config: DiffConfig,
  ): List<StepDiffReport> {
    val byIndex = HashMap<Int, StepDiffReport>(steps.size)
    for (step in steps) {
      require(byIndex.put(step.index, step) == null) { "Duplicate step index: ${step.index}" }
    }
    val context = Context(legacy, migrated, byIndex, config)
    // Pass 1: the findings that rules 1-4 allow, by step, with the step that lost the element.
    val candidates = HashMap<Int, IdentityHashMap<Finding, Candidate>>()
    for (step in steps) {
      val settled = step.settledReport ?: continue
      val found = IdentityHashMap<Finding, Candidate>()
      // A finding of state A is followed through the state A captures and screen diffs, one of
      // state B (the fields' emptiness flipped) through the state B ones.
      for (f in settled.findings) {
        timedTransient(f, step.index, context, probed = false)?.let { found[f] = it }
      }
      for (f in settled.probedFindings) {
        timedTransient(f, step.index, context, probed = true)?.let { found[f] = it }
      }
      if (found.isNotEmpty()) candidates[step.index] = found
    }
    // Pass 2 (rule 5): nothing else changed in the steps from the loss to s.
    val out = ArrayList<StepDiffReport>(steps.size)
    for (step in steps) {
      val settled = step.settledReport
      val found = candidates[step.index]
      if (settled == null || found == null) {
        out.add(step)
        continue
      }
      val relaxedChecks = ArrayList<Check>()
      val kept = { list: List<Finding> ->
        val k = ArrayList<Finding>(list.size)
        for (f in list) {
          val c = found[f]
          if (c != null && nothingElseChanged(c.lostAt, step.index, byIndex, candidates)) {
            relaxedChecks.add(c.check)
          } else {
            k.add(f)
          }
        }
        k
      }
      val findings = kept(settled.findings)
      val probed = kept(settled.probedFindings)
      if (relaxedChecks.isEmpty()) {
        out.add(step)
        continue
      }
      out.add(
        StepDiffReport(
          step.index,
          step.action,
          step.checks,
          step.heldReport,
          settled.withFindings(findings, probed),
          step.gate,
          step.reportOnlyChecks + relaxedChecks,
        )
      )
    }
    return out
  }

  private class Context(
    val legacy: TraceCapture,
    val migrated: TraceCapture,
    val reports: Map<Int, StepDiffReport>,
    val config: DiffConfig,
  )

  /** A finding that rules 1-4 allow: its report-only check, and the step [lostAt] that lost it. */
  private class Candidate(val check: Check, val lostAt: Int)

  /**
   * Rule 5: in every step from [from] to [to], the step's own checks all match, and every finding
   * of its settled screens that is not itself a candidate was already a finding of the step before
   * (the same checks on the same elements): the action that removed the element on one side changed
   * nothing else that the other side did not change. An element that an action removed (an app bar
   * that expands and drops its menu icons) comes with other differences in that step, such as moved
   * elements; a timer's removal does not.
   */
  private fun nothingElseChanged(
    from: Int,
    to: Int,
    reports: Map<Int, StepDiffReport>,
    candidates: Map<Int, IdentityHashMap<Finding, Candidate>>,
  ): Boolean {
    for (t in from..to) {
      val step = reports[t] ?: return false
      for (c in step.checks) {
        if (c.verdict != Verdict.MATCHED && c.verdict != Verdict.UNOBSERVABLE) return false
      }
      val settled = step.settledReport ?: return false
      val before = reports[t - 1]?.settledReport ?: return false
      val earlier = differing(before).mapTo(HashSet()) { key(it) }
      val own = candidates[t]
      for (f in differing(settled)) {
        if (own != null && f in own) continue
        if (key(f) !in earlier) return false
      }
      // A screen check (windows, capture conditions) that the step made differ changed it too.
      fun screenKeys(report: DiffReport): Set<String> =
        report.screenChecks
          .filter { it.verdict != Verdict.MATCHED && it.verdict != Verdict.UNOBSERVABLE }
          .mapTo(HashSet()) { "${it.dimension}|${it.verdict}|${it.legacy}|${it.migrated}" }
      if (!screenKeys(before).containsAll(screenKeys(settled))) return false
    }
    return true
  }

  /**
   * The findings of [report] that are not all matched: of the screen and the probed screen, the
   * states, accessibility, test selectors, affordances, and content descriptions, so that any other
   * difference that the step made is seen.
   */
  private fun differing(report: DiffReport): List<Finding> {
    val all =
      report.findings +
        report.probedFindings +
        report.states +
        report.probedStates +
        report.accessibility +
        report.probedAccessibility +
        report.selectors +
        report.affordances +
        report.probedAffordances +
        report.descriptions +
        report.probedDescriptions
    return all.filter { f ->
      f.checks.any { it.verdict != Verdict.MATCHED && it.verdict != Verdict.UNOBSERVABLE }
    }
  }

  /** A finding's identity across steps: its checks, and the content and place of its aspects. */
  private fun key(f: Finding): String = buildString {
    for (c in f.checks) {
      append("${c.dimension}|${c.verdict}|${c.legacy}|${c.migrated};")
    }
    append(" L=${f.legacy?.let(::aspectKey)}")
    append(" M=${f.migrated?.let(::aspectKey)}")
  }

  private fun aspectKey(a: Aspect): String {
    val content =
      when (a) {
        is TextAspect -> "text:${a.text}"
        is ImageAspect -> "image:${a.fingerprint}"
        else -> MigrationScope.aspectKind(a)
      }
    val b = a.bounds
    return "$content@${b.left},${b.top},${b.right},${b.bottom}"
  }

  /**
   * The [Candidate] of [finding] at step [s] under rules 1-4, or `null` when it is not one. A
   * [probed] finding is of state B ([DiffReport.probedFindings]): it is followed through the state
   * B captures ([CaptureResult.probed]) and screen diffs, as one of state A is through state A.
   */
  private fun timedTransient(
    finding: Finding,
    s: Int,
    context: Context,
    probed: Boolean,
  ): Candidate? {
    if (s < 0 || s >= context.migrated.steps.size || s >= context.legacy.steps.size) return null
    if (finding.checks.size != 1) return null
    val only = finding.checks[0]
    if (only.verdict != Verdict.UNMATCHED) return null
    val onMigrated =
      only.dimension == Finding.UNEXPECTED && finding.legacy == null && finding.migrated != null
    val onLegacy =
      only.dimension == Finding.MISSING && finding.migrated == null && finding.legacy != null
    if (!onMigrated && !onLegacy) return null
    val element = (if (onMigrated) finding.migrated else finding.legacy) ?: return null
    if (
      element !is TextAspect &&
        element !is ImageAspect &&
        element !is DrawableAspect &&
        element !is AffordanceAspect &&
        element !is ContentDescriptionAspect &&
        element !is SemanticsAspect
    ) {
      return null
    }
    val x = if (onMigrated) context.migrated else context.legacy
    val y = if (onMigrated) context.legacy else context.migrated
    val tolerances = context.config.at(x.initial.density)

    // 1. The run of X screens that show the element and ends at s; never the opening screen.
    var aX = s
    while (aX - 1 >= 0 && find(x.steps[aX - 1].settled, element, tolerances, probed) != null) aX--
    if (aX == s) return null
    if (aX == 0 && find(x.initial, element, tolerances, probed) != null) return null
    // The earliest step of that run whose screen diff paired the element with a Y aspect.
    var paired: Aspect? = null
    var p = aX
    while (p < s && paired == null) {
      val report = context.reports[p]?.settledReport
      paired = pairedCounterpart(report, element, onMigrated, tolerances, probed)
      if (paired == null) p++
    }
    val yElement = paired ?: return null
    if (find(y.steps[p].settled, yElement, tolerances, probed) == null) return null
    var aY = p
    while (aY - 1 >= 0 && find(y.steps[aY - 1].settled, yElement, tolerances, probed) != null) aY--
    if (aY == 0 && find(y.initial, yElement, tolerances, probed) != null) return null

    // 2. Y lost it at d and stays without it up to s, and nothing on Y touched it.
    var d = p + 1
    while (d <= s && find(y.steps[d].settled, yElement, tolerances, probed) != null) d++
    if (d > s) return null
    for (t in d..s) {
      if (y.steps[t].settled == null) return null
      if (find(y.steps[t].settled, yElement, tolerances, probed) != null) return null
    }
    for (t in aY + 1..d) {
      val shown = find(y.steps[t - 1].settled, yElement, tolerances, probed) ?: yElement
      if (touches(y.steps[t], shown)) return null
    }

    // 3. The app's state did not change in the step that removed it on Y (d >= 1: d starts
    // after the step p that paired the element).
    if (y.steps[d].stateProbes != y.steps[d - 1].stateProbes) return null
    if (x.steps[d].stateProbes != y.steps[d].stateProbes) return null

    // 4. One lifetime explains both sides.
    if (!clockUsable(x.steps, minOf(aX, aY), s) || !clockUsable(y.steps, minOf(aX, aY), s)) {
      return null
    }
    val upper = y.steps[d].checkedSettledMs() - y.steps[aY].checkedStartMs()
    val age = x.steps[s].checkedSettledMs() - x.steps[aX].checkedSettledMs()
    if (age >= upper) return null

    val what = describe(element)
    val yText = "$what shown at steps $aY-${d - 1}, gone at step $d: it lived less than $upper ms"
    val xText = "$what shown since step $aX, still at step $s: $age ms since step $aX settled"
    val check =
      Check(
        TIMED_TRANSIENT,
        Verdict.UNOBSERVABLE,
        if (onMigrated) yText else xText,
        if (onMigrated) xText else yText,
        Category.COMPONENT,
      )
    return Candidate(check, lostAt = d)
  }

  /**
   * The aspect of the other side that the screen diff [report] paired with [element] (an aspect of
   * the migrated side when [elementOnMigrated], else of the legacy side), or `null`: among the
   * findings of state B when [probed], else of state A.
   */
  private fun pairedCounterpart(
    report: DiffReport?,
    element: Aspect,
    elementOnMigrated: Boolean,
    tolerances: Tolerances,
    probed: Boolean,
  ): Aspect? {
    if (report == null) return null
    val findings = if (probed) report.probedFindings else report.findings
    for (finding in findings) {
      val legacy = finding.legacy ?: continue
      val migrated = finding.migrated ?: continue
      val mine = if (elementOnMigrated) migrated else legacy
      val other = if (elementOnMigrated) legacy else migrated
      if (sameElement(mine, element, tolerances)) return other
    }
    return null
  }

  /**
   * The aspect of [capture] that is the same element as [element], or `null`: of its state B when
   * [probed], else of its state A. A capture without a state B is searched in state A, which state
   * B only differs from in the emptiness of its fields, so that a missing state B never reads as a
   * screen without the element.
   */
  private fun find(
    capture: CaptureResult?,
    element: Aspect,
    tolerances: Tolerances,
    probed: Boolean,
  ): Aspect? {
    if (capture == null) return null
    val state = (if (probed) capture.probed?.state else null) ?: capture.state
    for (aspect in state.aspects) {
      if (sameElement(aspect, element, tolerances)) return aspect
    }
    return null
  }

  /**
   * Whether [a] and [b], two aspects of the same app, are the same element: the same kind and
   * content (the text, or the image fingerprint) in the same place within the position tolerance.
   */
  private fun sameElement(a: Aspect, b: Aspect, tolerances: Tolerances): Boolean {
    val sameContent =
      when {
        a is TextAspect && b is TextAspect -> a.text == b.text
        a is ImageAspect && b is ImageAspect -> a.fingerprint == b.fingerprint
        a is DrawableAspect && b is DrawableAspect -> a.fingerprint == b.fingerprint
        a is AffordanceAspect && b is AffordanceAspect -> a.actions == b.actions
        a is ContentDescriptionAspect && b is ContentDescriptionAspect ->
          a.description == b.description
        a is SemanticsAspect && b is SemanticsAspect ->
          SemanticsDiff.content(a) == SemanticsDiff.content(b)
        else -> false
      }
    return sameContent && tolerances.samePlace(a.bounds, b.bounds)
  }

  /** Whether [step] may have acted on [shown]: a back press, a touch inside it, a gesture on it. */
  private fun touches(step: StepCapture, shown: Aspect): Boolean {
    val action = step.action
    if (action is UiAction.PressBack) return true
    val delivery = step.delivery
    if (delivery != null) {
      // A touch that a touch-modal window received as an outside touch is the touch that
      // dismisses a popup, a dropdown, or a dialog that cancels on outside touches.
      if (!delivery.inside) return true
      if (shown.bounds.containsInclusive(PxPoint(delivery.x, delivery.y))) return true
    }
    val target =
      when (action) {
        is UiAction.Swipe -> action.target
        is UiAction.Drag -> action.target
        else -> null
      }
    if (target != null && shown is TextAspect) {
      if (target.text == shown.text || target.contentDescription == shown.text) return true
    }
    return false
  }

  /** The start time of a step whose clock [clockUsable] checked. */
  private fun StepCapture.checkedStartMs(): Long =
    checkNotNull(startMs) { "A step of a usable clock has a start time" }

  /** The settled time of a step whose clock [clockUsable] checked. */
  private fun StepCapture.checkedSettledMs(): Long =
    checkNotNull(settledMs) { "A step of a usable clock has a settled time" }

  /**
   * Whether the steps [from]..[to] of one side have a clock, were not replaced by a gesture
   * fallback, and their clock moves forward.
   */
  private fun clockUsable(steps: List<StepCapture>, from: Int, to: Int): Boolean {
    if (from > to || from < 0 || to >= steps.size) return false
    var last = Long.MIN_VALUE
    for (i in from..to) {
      val step = steps[i]
      if (step.anchorFallback != null) return false
      val start = step.startMs ?: return false
      val settled = step.settledMs ?: return false
      if (start < last || settled < start) return false
      last = settled
    }
    return true
  }

  private fun describe(aspect: Aspect): String =
    when (aspect) {
      is TextAspect -> "text \"${aspect.text}\""
      is ContentDescriptionAspect -> "description \"${aspect.description}\""
      else ->
        "${MigrationScope.aspectKind(aspect).lowercase()} at [${aspect.bounds.left}, " +
          "${aspect.bounds.top}, ${aspect.bounds.right}, ${aspect.bounds.bottom}]"
    }

  private fun DiffReport.withFindings(findings: List<Finding>, probed: List<Finding>) =
    DiffReport(
      findings = findings,
      probedFindings = probed,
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
