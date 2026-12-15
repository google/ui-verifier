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

import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.Fact
import com.google.uiverification.aspect.FactTemplate
import com.google.uiverification.aspect.LegacyNondeterminism
import com.google.uiverification.aspect.StepCapture
import com.google.uiverification.aspect.TargetResolution
import com.google.uiverification.aspect.TraceCapture
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.aspect.VaryingFact
import java.util.Locale

/**
 * The result of comparing one step that ran on both screens.
 *
 * @property index the 0-based index of the step in the trace.
 * @property action the action that was run in this step.
 * @property checks deciding checks for this step: target resolution ([TraceDiff.ACTION_TARGET]),
 *   the execution of the step ([TraceDiff.STEP_EXECUTION], [TraceDiff.APP_EXCEPTION]), OS boundary
 *   side effects, and state-probe facts.
 * @property heldReport the UI diff of the screens captured while the finger was held down before
 *   release, or `null`. It is report-only: it never decides [verdict].
 * @property settledReport the UI diff of the screens captured after the step settled, or `null`
 *   when the step was not compared or did not produce a settled capture on both sides.
 * @property gate the migration gate of the migrated screen after the step settled, or `null` when
 *   its capture has no gate facts. It is apart from [verdict], as for a single screen. Held
 *   captures are not gated: a held screen is a moment in a gesture, report-only for the diff too.
 * @property reportOnlyChecks checks that never decide [verdict]: the network connections of the
 *   step ([TraceDiff.CONNECTIONS]), the anchors of a gesture fallback ([TraceDiff.GESTURE_ANCHOR]),
 *   a held screen that a side did not capture ([TraceDiff.HELD_SCREEN]), an element that one side's
 *   timer removed earlier ([TimedTransients.TIMED_TRANSIENT]), and a state that one side set
 *   shortly after the other ([DelayedOnsets.DELAYED_ONSET]).
 * @property afterUnrunStep the earlier step of the trace that the migrated app did not run while
 *   the legacy app ran it (its migrated target matched several elements), or `null`. This step then
 *   starts from a state that the legacy trace may never have reached, and what it finds is a
 *   consequence of that first divergence: its [checks] and [settledReport] are report-only.
 *   [verdict] is then [Verdict.UNOBSERVABLE], which decides nothing, and [comparedVerdict] says
 *   what they found.
 */
class StepDiffReport(
  val index: Int,
  val action: UiAction,
  val checks: List<Check>,
  val heldReport: DiffReport? = null,
  val settledReport: DiffReport? = null,
  val gate: GateReport? = null,
  val reportOnlyChecks: List<Check> = emptyList(),
  val afterUnrunStep: Int? = null,
) {
  /** What the step's [checks] and [settledReport] found, whether they decide or not. */
  val comparedVerdict: Verdict =
    if (checks.isEmpty() && settledReport == null) {
      Verdict.UNVERIFIED
    } else {
      Verdict.combine(checks.map { it.verdict } + listOfNotNull(settledReport?.verdict))
    }

  /** The step's verdict: [comparedVerdict], or [Verdict.UNOBSERVABLE] after [afterUnrunStep]. */
  val verdict: Verdict = if (afterUnrunStep != null) Verdict.UNOBSERVABLE else comparedVerdict

  /**
   * The verdict of the checks of [category]: the step's own checks and its [settledReport]. A step
   * with neither is [Verdict.UNVERIFIED] in [Category.BEHAVIOR]. After [afterUnrunStep] it is
   * [Verdict.UNOBSERVABLE].
   */
  fun verdict(category: Category): Verdict =
    if (afterUnrunStep != null) Verdict.UNOBSERVABLE else comparedVerdict(category)

  /** What the checks of [category] found, whether they decide or not ([comparedVerdict]). */
  fun comparedVerdict(category: Category): Verdict {
    if (checks.isEmpty() && settledReport == null) {
      return if (category == Category.BEHAVIOR) Verdict.UNVERIFIED else Verdict.MATCHED
    }
    return Verdict.combineCategory(
      checks.filter { it.category == category }.map { it.verdict } +
        listOfNotNull(settledReport?.verdict(category))
    )
  }

  /**
   * The verdict for the developer: behavior and component, plus (in strict mode) accessibility and
   * test selectors, without style ([Verdict.developer]).
   */
  val developerVerdict: Verdict
    get() = Verdict.developer(::verdict)

  /** This report, report-only after [step], which the migrated app did not run. */
  fun after(step: Int): StepDiffReport =
    StepDiffReport(
      index,
      action,
      checks,
      heldReport,
      settledReport,
      gate,
      reportOnlyChecks,
      afterUnrunStep = step,
    )

  override fun toString(): String =
    "StepDiffReport(step=$index, action=$action, verdict=$verdict, checks=$checks, " +
      "held=${heldReport?.verdict}, settled=${settledReport?.verdict}, " +
      "afterUnrunStep=$afterUnrunStep)"
}

/**
 * Why the comparison of a trace stopped at one step, so that no later step is compared.
 *
 * The steps after the stop are not in [TraceDiffReport.steps], and the report keeps neither trace,
 * so [notComparedSteps] is what tells how much of the trace went unchecked: a report that stopped
 * at step 1 of a 2-step trace and one that stopped at step 1 of a 40-step trace differ only there.
 *
 * @property stepIndex the step at which the comparison stopped. The last entry of
 *   [TraceDiffReport.steps] is that step when the stop is not a [traceError]; the step of a trace
 *   error is not there, and a stop at [opening] has no step there.
 * @property traceError whether the trace itself is wrong: the legacy step could not be run as
 *   written (its target is unresolved or ambiguous, its link characters are not a link, or the
 *   legacy app threw). Such a step and the rest of the trace get no verdict. Otherwise the step is
 *   in [TraceDiffReport.steps] with its verdict ([Verdict.UNVERIFIED] or [Verdict.UNMATCHED]).
 * @property reason why the comparison stopped at this step, as one sentence for the report text
 *   ([ReportText]): the trace error ("the legacy link characters are not a link"), the actions that
 *   differ, the migrated target that is lost, or the exception that only the migrated app threw.
 * @property notComparedSteps the number of steps after [stepIndex] that were not compared, counted
 *   on the longer of the two traces.
 * @property opening whether the comparison stopped before step 0, because an app threw while the
 *   screen opened (`TraceCapture.openingException`): [stepIndex] is then 0 and [notComparedSteps]
 *   counts every step, none of which was compared, and the initial screens are not compared either.
 */
data class TraceStop(
  val stepIndex: Int,
  val traceError: Boolean,
  val reason: String,
  val notComparedSteps: Int,
  val opening: Boolean = false,
)

/**
 * The result of comparing a legacy [TraceCapture] with a migrated [TraceCapture].
 *
 * @property name the trace name.
 * @property initialReport the UI diff of the initial screen before any action is run.
 * @property initialChecks deciding checks for initial OS boundary side effects and state probes.
 * @property steps the report of each step compared, in order, up to and including the step of a
 *   non-trace-error [stop].
 * @property traceChecks trace-level alignment checks (trace name and step count).
 * @property stop why the comparison stopped before the end of the trace, or `null`.
 * @property warnings what the author of the trace should fix; they decide nothing.
 * @property config the [DiffConfig] used for all screen diffs in the trace.
 * @property initialGate the migration gate of the initial migrated screen (states A and B), or
 *   `null` when its capture has no gate facts.
 * @property initialReportOnlyChecks checks of the initial screen that never decide [verdict]: the
 *   network connections made while it opened ([TraceDiff.CONNECTIONS]), and a state that one side
 *   set shortly after the other ([DelayedOnsets.DELAYED_ONSET]).
 */
class TraceDiffReport(
  val name: String,
  val initialReport: DiffReport,
  val initialChecks: List<Check> = emptyList(),
  val steps: List<StepDiffReport> = emptyList(),
  val traceChecks: List<Check> = emptyList(),
  val stop: TraceStop? = null,
  val warnings: List<String> = emptyList(),
  val config: DiffConfig = DiffConfig(),
  val initialGate: GateReport? = null,
  val initialReportOnlyChecks: List<Check> = emptyList(),
) {
  val verdict: Verdict = computeVerdict()

  /**
   * The migration gate over every gated state of the trace, the initial one and each settled step,
   * or `null` when none was gated. It is apart from [verdict]: the harness combines the two. The
   * gate of a step after a step that the migrated app did not run is report-only, like the rest of
   * that step ([StepDiffReport.afterUnrunStep]): the screen it gates may not be the migrated one.
   */
  val gateVerdict: Verdict? =
    (listOfNotNull(initialGate) + steps.filter { it.afterUnrunStep == null }.mapNotNull { it.gate })
      .let { gates -> if (gates.isEmpty()) null else Verdict.combine(gates.map { it.verdict }) }

  /**
   * The verdict of the checks of [category], over the same parts as [verdict]. A trace with nothing
   * compared is [Verdict.UNVERIFIED] in [Category.BEHAVIOR].
   */
  fun verdict(category: Category): Verdict {
    val verdicts = ArrayList<Verdict>()
    if (hasInitialChecks()) verdicts.add(initialReport.verdict(category))
    for (check in initialChecks + traceChecks) {
      if (check.category == category) verdicts.add(check.verdict)
    }
    for (step in steps) verdicts.add(step.verdict(category))
    if (stop?.traceError == true && category == Category.BEHAVIOR) {
      verdicts.add(Verdict.UNVERIFIED)
    }
    val nothingCompared =
      !hasInitialChecks() &&
        initialChecks.isEmpty() &&
        steps.isEmpty() &&
        traceChecks.isEmpty() &&
        stop?.traceError != true
    if (nothingCompared) {
      return if (category == Category.BEHAVIOR) Verdict.UNVERIFIED else Verdict.MATCHED
    }
    return Verdict.combineCategory(verdicts)
  }

  /**
   * The verdict for the developer: behavior and component, plus (in strict mode) accessibility and
   * test selectors, without style ([Verdict.developer]).
   */
  val developerVerdict: Verdict
    get() = Verdict.developer(::verdict)

  private fun hasInitialChecks(): Boolean =
    initialReport.findings.isNotEmpty() ||
      initialReport.probedFindings.isNotEmpty() ||
      initialReport.states.isNotEmpty() ||
      initialReport.probedStates.isNotEmpty() ||
      initialReport.accessibility.isNotEmpty() ||
      initialReport.probedAccessibility.isNotEmpty() ||
      initialReport.selectors.isNotEmpty() ||
      initialReport.screenChecks.isNotEmpty()

  private fun computeVerdict(): Verdict {
    val allVerdicts = ArrayList<Verdict>()
    if (hasInitialChecks()) {
      allVerdicts.add(initialReport.verdict)
    }
    for (check in initialChecks) allVerdicts.add(check.verdict)
    for (step in steps) allVerdicts.add(step.verdict)
    for (check in traceChecks) allVerdicts.add(check.verdict)
    if (stop?.traceError == true) allVerdicts.add(Verdict.UNVERIFIED)
    return if (allVerdicts.isEmpty()) Verdict.UNVERIFIED else Verdict.combine(allVerdicts)
  }

  override fun toString(): String =
    "TraceDiffReport(name=$name, verdict=$verdict, initial=${initialReport.verdict}, " +
      "initialChecks=$initialChecks, steps=$steps, traceChecks=$traceChecks, stop=$stop, " +
      "warnings=$warnings)"
}

/**
 * The result of comparing the traces of a suite.
 *
 * @property reports the report of each pair of traces with the same name.
 * @property unpaired one [Verdict.UNVERIFIED] [TraceDiff.TRACE_PAIR] check per trace that ran on
 *   one side only.
 * @property pruned the names of the traces that were not run because they are a prefix of another
 *   trace of the suite (`TracePrefixCheck`).
 */
class TraceSuiteReport(
  val reports: List<TraceDiffReport>,
  val unpaired: List<Check> = emptyList(),
  val pruned: List<String> = emptyList(),
) {
  val verdict: Verdict =
    if (reports.isEmpty() && unpaired.isEmpty()) {
      Verdict.UNVERIFIED
    } else {
      Verdict.combine(reports.map { it.verdict } + unpaired.map { it.verdict })
    }

  /** The verdict of the checks of [category], over the same parts as [verdict]. */
  fun verdict(category: Category): Verdict {
    if (reports.isEmpty() && unpaired.isEmpty()) {
      return if (category == Category.BEHAVIOR) Verdict.UNVERIFIED else Verdict.MATCHED
    }
    return Verdict.combineCategory(
      reports.map { it.verdict(category) } +
        unpaired.filter { it.category == category }.map { it.verdict }
    )
  }

  /**
   * The verdict for the developer: behavior and component, plus (in strict mode) accessibility and
   * test selectors, without style ([Verdict.developer]).
   */
  val developerVerdict: Verdict
    get() = Verdict.developer(::verdict)
}

/**
 * Compares a legacy [TraceCapture] with a migrated [TraceCapture] step by step.
 *
 * A trace whose screen did not open on a side (`TraceCapture.openingException`: the app threw while
 * a screen was built, probed, or first settled) is not compared at all ([TraceStop.opening]), as
 * for a step's exception: an exception of the legacy app (alone or with one of the migrated app) is
 * a trace error, with a warning and no verdict; one of the migrated app only is an [APP_EXCEPTION]
 * trace check, [Verdict.UNMATCHED].
 *
 * The steps are walked in order. Some steps stop the comparison ([TraceStop]), and later steps are
 * not compared:
 * 1. **Different actions** ([STEP_ACTION]): the step is [Verdict.UNVERIFIED].
 * 2. **Trace error**: the legacy target is unresolved or ambiguous, the legacy link characters are
 *    not a link ([StepCapture.linkIsLink]), or the legacy app threw ([StepCapture.exception]). The
 *    trace is wrong: the step and the rest get no verdict, and the report carries a warning.
 * 3. **Migrated-only exception** ([APP_EXCEPTION]): the step is [Verdict.UNMATCHED], the migrated
 *    app crashed where the legacy app did not; an app that threw takes no more input.
 * 4. **A step not run on a side** ([TargetResolution.NOT_RUN], after an exception there): the step
 *    is [Verdict.UNVERIFIED].
 * 5. **Lost migrated target** ([ACTION_TARGET]): the legacy target resolved and the migrated one is
 *    not found (the migration lost the element or what names it). The step has only that check,
 *    [Verdict.UNMATCHED]; the later steps would start from a state the legacy trace never reached
 *    and repeat the one loss, so they are not compared.
 * 6. **A scroll that applies on one side only** ([ACTION_TARGET]): a side's step is
 *    [TargetResolution.NOT_APPLICABLE] (its content is shown and does not scroll) and the other
 *    side's resolved. The step has only that check, [Verdict.UNMATCHED]: one screen scrolls where
 *    the other does not, and the later steps start from different positions.
 *
 * A scroll that applies on neither side (both [TargetResolution.NOT_APPLICABLE], as on a display
 * profile where the content fits) is compared as a step that ran: its [ACTION_TARGET] check matches
 * (`not applicable`), and its facts and settled screens are compared.
 *
 * Other such steps keep their check and do not stop the comparison:
 * - **Ambiguous migrated target** ([ACTION_TARGET]): the legacy target resolved and the migrated
 *   one matches several elements. The step has only that check, [Verdict.UNVERIFIED]. The migrated
 *   app did not run the step, so every later step starts from a state that the legacy trace may
 *   never have reached: the later steps are compared but report-only
 *   ([StepDiffReport.afterUnrunStep]). The first divergence decides; what follows from it is
 *   reported without deciding, also when it hides a later true divergence (the trace is then
 *   [Verdict.UNVERIFIED], never [Verdict.MATCHED]).
 * - **Not executed faithfully** ([STEP_EXECUTION]): a side set [StepCapture.unverifiedReason], such
 *   as Compose gesture timers on the wall clock, a window of unknown position, a field behind a
 *   focused window, or a screen that did not settle. The step's facts and screens are compared as
 *   for any step, next to that check. Both apps ran it, so the later steps are compared and decide;
 *   a difference after it may follow from it, and the unverified check says where the trace stopped
 *   being faithful.
 *
 * A step that ran on both sides compares its side-effect and state-probe facts by kind
 * ([Verdict.MATCHED] when equal, else [Verdict.UNMATCHED]) and its settled captures with
 * [Diff.diff]. The destinations of its network connections ([Fact.CONNECTION]) are compared as a
 * set, report-only ([CONNECTIONS]): an app connects from its own threads, which may connect after
 * the step was recorded. The held captures are diffed too, but report-only: a held screen is a
 * moment in a gesture, and equivalent idioms (`ItemTouchHelper` and `SwipeToDismissBox`) differ
 * there while their outcome matches. A held screen that a side could not capture, because it did
 * not settle while the finger was held ([StepCapture.heldNote]), is reported the same way
 * ([HELD_SCREEN], report-only) and does not make the step unverified. Screen diffs are memoized by
 * capture pair across a trace or a suite.
 *
 * Two differences that the toolkits' timing explains are moved into report-only checks: an element
 * that both apps showed and one app's timer removed earlier ([TimedTransients]), and an enabled or
 * focused state that one app set within the 1 s flow limit after the other ([DelayedOnsets]).
 *
 * A legacy target that uses [UiTarget.index] gives a warning: an index depends on the order of
 * elements, which a migration may change for equal content.
 */
object TraceDiff {

  /** Step check for whether the action's target was resolved on both screens. */
  const val ACTION_TARGET = "action target"

  /** Step check for a step that a side did not execute as on a device. */
  const val STEP_EXECUTION = "step execution"

  /** Step check for an exception that only the migrated app threw. */
  const val APP_EXCEPTION = "app exception"

  /**
   * Report-only step check for whether the soft keyboard (`WindowInsets.Type.ime()`) remained
   * visible after an action on an editable field settled. Reported in
   * [StepDiffReport.reportOnlyChecks] so cross-process IME animation timing or View/Compose
   * `SetText` focus asymmetry never causes flaky false alarms.
   */
  const val IME_VISIBLE = "ime visible"

  /**
   * The checks with which held screens decide ([DiffConfig.held] strict): a held screen on one side
   * only is unverified; otherwise each of behavior and component whose held findings do not match.
   */
  private fun heldChecks(
    legacy: CaptureResult?,
    migrated: CaptureResult?,
    report: DiffReport?,
  ): List<Check> {
    if (legacy == null && migrated == null) return emptyList()
    if (report == null) {
      val l = if (legacy != null) "held" else "not held"
      val m = if (migrated != null) "held" else "not held"
      return listOf(Check(HELD_SCREEN, Verdict.UNVERIFIED, l, m, Category.BEHAVIOR))
    }
    val checks = ArrayList<Check>()
    val categories =
      listOf(Category.BEHAVIOR, Category.COMPONENT, Category.ACCESSIBILITY, Category.TEST_SELECTOR)
    val findings =
      report.findings +
        report.probedFindings +
        report.states +
        report.probedStates +
        report.accessibility +
        report.probedAccessibility +
        report.selectors
    for (category in categories) {
      val verdict = report.verdict(category)
      if (verdict == Verdict.MATCHED) continue
      val count =
        findings.count { it.verdict(category) == verdict } +
          report.screenChecks.count { it.category == category && it.verdict == verdict }
      val what = if (verdict == Verdict.UNMATCHED) "differ" else "are unverified"
      checks.add(Check(HELD_SCREEN, verdict, "held screen", "$count findings $what", category))
    }
    return checks
  }

  /** Step check for a settled capture that only one side produced. */
  const val STEP_SETTLED = "step settled"

  /**
   * Step check of the screens captured while a gesture was held, under [DiffConfig.held]
   * [DiffConfig.Mode.STRICT]: one per category (behavior, component) whose held findings do not
   * match, and an unverified one when only one side held the gesture.
   */
  const val HELD_SCREEN = "held screen"

  /** Trace check for whether the legacy and migrated traces have the same name. */
  const val TRACE_NAME = "trace name"

  /** Trace check for whether the legacy and migrated traces have the same number of steps. */
  const val STEP_COUNT = "step count"

  /** Step check when the legacy and migrated steps do not run the same action. */
  const val STEP_ACTION = "step action"

  /** Suite check for a trace that ran on one side only. */
  const val TRACE_PAIR = "trace pair"

  /** The reason of a step whose target resolved on the legacy screen only. */
  const val UNRESOLVED_UI_ACTION = "unresolved UI action"

  /**
   * Report-only check of the destinations of the network connections of a step or of the initial
   * screen, as a sorted list.
   */
  const val CONNECTIONS = "connections"

  /**
   * The suffix of the [Verdict.UNOBSERVABLE] check of a fact whose value differed between two
   * replays of the trace on the legacy app ([LegacyNondeterminism]).
   */
  const val LEGACY_NONDETERMINISTIC = "(differs between legacy replays)"

  /**
   * The [Verdict.UNOBSERVABLE] step check of a settled screen that is not compared because both
   * apps left it: they started the same activity or finished.
   */
  const val SETTLED_BEHIND = "settled screen"

  /**
   * Report-only step check of the anchors of a gesture when a side ran it from another anchor of
   * its item than written (the trace runner's gesture fallback).
   */
  const val GESTURE_ANCHOR = "gesture anchor"

  /** The fact kind of a started activity (the capture's `SideEffectCollector.INTENT`). */
  const val INTENT_KIND = "intent"

  /**
   * The fact kind of a finished activity (the capture's `SideEffectCollector.ACTIVITY_FINISHED`).
   */
  const val FINISHED_KIND = "activity.finished"

  /**
   * Compares [legacy] and [migrated] with [config], and judges the migration gate of every migrated
   * state that has gate facts ([MigrationGate.check], with [gateWindows]); [strict] is passed to
   * every screen diff ([Diff.diff]) and gate.
   */
  fun diff(
    legacy: TraceCapture,
    migrated: TraceCapture,
    config: DiffConfig = DiffConfig(),
    gateWindows: Boolean = false,
    strict: Boolean = false,
  ): TraceDiffReport =
    diffWithMemo(legacy, migrated, config, HashMap(), Options(gateWindows, strict))

  /**
   * Compares the traces of a suite, pairing them by name, and sharing screen-diff memoization
   * across all traces. A trace without a partner is reported as [Verdict.UNVERIFIED]; [pruned]
   * lists the traces that were not run.
   */
  fun diff(
    legacy: List<TraceCapture>,
    migrated: List<TraceCapture>,
    config: DiffConfig = DiffConfig(),
    pruned: List<String> = emptyList(),
    gateWindows: Boolean = false,
    strict: Boolean = false,
    nondeterminism: LegacyNondeterminism? = null,
  ): TraceSuiteReport {
    val options = Options(gateWindows, strict, nondeterminism)
    val memo = HashMap<Pair<CaptureResult, CaptureResult>, DiffReport>()
    val reports = ArrayList<TraceDiffReport>()
    val unpaired = ArrayList<Check>()
    val remaining = ArrayList(migrated)
    for (trace in legacy) {
      val index = remaining.indexOfFirst { it.name == trace.name }
      if (index < 0) {
        unpaired.add(Check(TRACE_PAIR, Verdict.UNVERIFIED, trace.name, null, Category.BEHAVIOR))
        continue
      }
      reports.add(diffWithMemo(trace, remaining.removeAt(index), config, memo, options))
    }
    for (trace in remaining) unpaired.add(
      Check(TRACE_PAIR, Verdict.UNVERIFIED, null, trace.name, Category.BEHAVIOR)
    )
    return TraceSuiteReport(reports, unpaired, pruned)
  }

  private fun diffWithMemo(
    legacy: TraceCapture,
    migrated: TraceCapture,
    config: DiffConfig,
    memo: MutableMap<Pair<CaptureResult, CaptureResult>, DiffReport>,
    options: Options,
  ): TraceDiffReport {
    val traceChecks = ArrayList<Check>()
    if (legacy.name != migrated.name) {
      traceChecks.add(
        Check(TRACE_NAME, Verdict.UNVERIFIED, legacy.name, migrated.name, Category.BEHAVIOR)
      )
    }
    val warnings = ArrayList<String>()
    for ((index, step) in legacy.steps.withIndex()) {
      val target = step.action.target ?: continue
      val usedIndex = indexOf(target) ?: continue
      warnings.add(
        "step $index: the legacy target uses index $usedIndex; name it by a selector that " +
          "matches one element (TargetResolver.proposeTargets)"
      )
    }

    val opened = openingStop(legacy, migrated, traceChecks, warnings, config)
    if (opened != null) return opened

    val varying = options.nondeterminism?.factsOf(legacy.name).orEmpty()
    // Whether both apps opened the trace on a screen that shows migrated roots: a later screen that
    // shows none has left the migration ([Diff.diff] migrationLeft).
    val openedOnRoots = hasRoots(legacy.initial) && hasRoots(migrated.initial)
    for (screen in options.nondeterminism?.screensOf(legacy.name).orEmpty()) {
      val where =
        if (screen.step == VaryingFact.INITIAL) "the initial screen" else "step ${screen.step}"
      warnings.add(
        "$where: the legacy screen differs between two legacy replays (${screen.findings}" +
          " unmatched findings); a difference there may be legacy nondeterminism"
      )
    }
    val initialReport = memoizedDiff(legacy.initial, migrated.initial, config, memo, options)
    val initialChecks = ArrayList<Check>()
    initialChecks.addAll(
      compareFacts(
        legacy.initialSideEffects,
        migrated.initialSideEffects,
        varying,
        VaryingFact.INITIAL,
        probe = false,
      )
    )
    initialChecks.addAll(
      compareFacts(
        legacy.initialStateProbes,
        migrated.initialStateProbes,
        varying,
        VaryingFact.INITIAL,
        probe = true,
      )
    )

    val stepReports = ArrayList<StepDiffReport>()
    val stepCount = minOf(legacy.steps.size, migrated.steps.size)
    val longest = maxOf(legacy.steps.size, migrated.steps.size)
    var stop: TraceStop? = null
    // The first step that the migrated app did not run while the legacy app did.
    var unrunAt: Int? = null
    for (index in 0 until stepCount) {
      val lStep = legacy.steps[index]
      val mStep = migrated.steps[index]
      val notCompared = longest - index - 1
      if (lStep.action != mStep.action) {
        val check =
          Check(
            STEP_ACTION,
            Verdict.UNVERIFIED,
            lStep.action.toString(),
            mStep.action.toString(),
            Category.BEHAVIOR,
          )
        stepReports.add(StepDiffReport(index, lStep.action, listOf(check)))
        stop = TraceStop(index, false, "the steps run different actions", notCompared)
        break
      }
      val traceError = traceError(lStep)
      if (traceError != null) {
        warnings.add("step $index: $traceError")
        stop = TraceStop(index, true, traceError, notCompared)
        break
      }
      val unverified = unverifiedCheck(mStep, lStep)
      if (unverified != null && unverified.stops) {
        stepReports.add(StepDiffReport(index, lStep.action, listOf(unverified.check)))
        val why = checkNotNull(unverified.reason) { "A check that stops the comparison says why" }
        stop = TraceStop(index, false, why, notCompared)
        break
      }
      if (unverified != null && !mStep.ranAsWritten) {
        // The migrated side did not run this step; the later steps are compared, report-only. A
        // scroll that applies on neither side ran as written and is compared as a step that ran.
        stepReports.add(StepDiffReport(index, lStep.action, listOf(unverified.check)))
        if (unrunAt == null) unrunAt = index
        continue
      }
      val executed =
        compareExecutedStep(
          index,
          lStep,
          mStep,
          config,
          memo,
          options,
          varying,
          openedOnRoots,
          isLastStep = index == stepCount - 1,
        )
      // A step not run as on a device is unverified, and what it did is still compared.
      val step =
        if (unverified == null) executed
        else
          StepDiffReport(
            executed.index,
            executed.action,
            listOf(unverified.check) + executed.checks,
            executed.heldReport,
            executed.settledReport,
            reportOnlyChecks = executed.reportOnlyChecks,
          )
      val gate = mStep.settled?.let { gate(it, options, step.settledReport) }
      stepReports.add(
        StepDiffReport(
          step.index,
          step.action,
          step.checks,
          step.heldReport,
          step.settledReport,
          gate,
          step.reportOnlyChecks,
        )
      )
    }
    if (stop == null && legacy.steps.size != migrated.steps.size) {
      traceChecks.add(
        Check(
          STEP_COUNT,
          Verdict.UNVERIFIED,
          legacy.steps.size.toString(),
          migrated.steps.size.toString(),
          category = Category.BEHAVIOR,
        )
      )
    }

    val relaxed =
      DelayedOnsets.relax(
        legacy,
        migrated,
        initialReport,
        listOfNotNull(compareConnections(legacy.initialSideEffects, migrated.initialSideEffects)),
        TimedTransients.relax(legacy, migrated, stepReports, config),
        config,
      )
    return TraceDiffReport(
      name = legacy.name,
      initialReport = relaxed.initialReport,
      initialChecks = initialChecks,
      steps = afterUnrun(relaxed.steps, unrunAt),
      traceChecks = traceChecks,
      stop = stop,
      warnings = warnings,
      config = config,
      initialGate = gate(migrated.initial, options, relaxed.initialReport),
      initialReportOnlyChecks = relaxed.initialReportOnlyChecks,
    )
  }

  /**
   * The report of a trace whose screen did not open on a side, or `null` when it opened on both.
   * The legacy exception is checked first, as for a step's exception: an exception of the legacy
   * app is a trace error (a warning and no verdict), also when the migrated app threw too; one of
   * the migrated app only is an [APP_EXCEPTION] check, [Verdict.UNMATCHED]. Neither the initial
   * screens nor any step are compared.
   */
  private fun openingStop(
    legacy: TraceCapture,
    migrated: TraceCapture,
    traceChecks: MutableList<Check>,
    warnings: MutableList<String>,
    config: DiffConfig,
  ): TraceDiffReport? {
    val lThrew = legacy.openingException
    val mThrew = migrated.openingException
    if (lThrew == null && mThrew == null) return null
    val steps = maxOf(legacy.steps.size, migrated.steps.size)
    val stop =
      if (lThrew != null) {
        val reason = "the legacy app threw $lThrew"
        warnings.add("opening: $reason while the screen opened")
        TraceStop(0, traceError = true, reason, steps, opening = true)
      } else {
        traceChecks.add(Check(APP_EXCEPTION, Verdict.UNMATCHED, null, mThrew, Category.BEHAVIOR))
        val reason = "only the migrated app threw $mThrew"
        TraceStop(0, traceError = false, reason, steps, opening = true)
      }
    return TraceDiffReport(
      name = legacy.name,
      initialReport = DiffReport(emptyList(), config = config),
      steps = emptyList(),
      traceChecks = traceChecks,
      stop = stop,
      warnings = warnings,
      config = config,
    )
  }

  /**
   * [steps], with each step after [unrunAt] (a step the migrated app did not run) report-only,
   * except when the migrated app threw an [APP_EXCEPTION] (an unhandled crash always decides).
   */
  private fun afterUnrun(steps: List<StepDiffReport>, unrunAt: Int?): List<StepDiffReport> {
    if (unrunAt == null) return steps
    val out = ArrayList<StepDiffReport>(steps.size)
    for (step in steps) {
      val crashed =
        step.checks.any { it.dimension == APP_EXCEPTION && it.verdict == Verdict.UNMATCHED }
      out.add(if (step.index > unrunAt && !crashed) step.after(unrunAt) else step)
    }
    return out
  }

  /** The migration gate of [capture], or `null` when it has no gate facts. */
  private fun gate(
    capture: CaptureResult,
    options: Options,
    diffReport: DiffReport? = null,
  ): GateReport? =
    if (capture.state.gate == null) {
      null
    } else {
      MigrationGate.check(
        capture,
        options.gateWindows,
        options.strict,
        exclusions = diffReport?.exclusions,
        probedExclusions = diffReport?.probedExclusions,
      )
    }

  /**
   * The options of one call, passed to every screen diff and gate, and the legacy nondeterminism
   * that the fact checks of every trace apply.
   */
  private class Options(
    val gateWindows: Boolean,
    val strict: Boolean,
    val nondeterminism: LegacyNondeterminism? = null,
  )

  /** Why the legacy step shows that the trace is wrong, or `null`. */
  private fun traceError(step: StepCapture): String? =
    when {
      step.resolution == TargetResolution.UNRESOLVED -> "the legacy target was not found"
      step.resolution == TargetResolution.AMBIGUOUS ->
        "the legacy target matches several elements; set index or a more specific selector"
      step.linkIsLink == false -> "the legacy link characters are not a link"
      step.exception != null -> "the legacy app threw ${step.exception}"
      else -> null
    }

  /**
   * The check of a step that the migrated side could not run or that a side did not run as on a
   * device, with why, and whether it [stops] the comparison of the trace. The check is
   * [Verdict.UNMATCHED] when the migrated side failed (an unresolved target, an exception) and
   * [Verdict.UNVERIFIED] otherwise.
   */
  private class Unverified(val check: Check, val reason: String?, val stops: Boolean)

  /**
   * Returns the [Unverified] check of [mStep] and [lStep], or `null`. The legacy step is known to
   * be resolved, not applicable, or not run. A step not run on a side ([TargetResolution.NOT_RUN],
   * after an exception there) and an exception of the migrated app stop the comparison: the app
   * takes no more input; so does a migrated target that is not found, whose later steps would only
   * repeat the loss. A migrated target that matches several elements, and a step not run as on a
   * device, do not: the later steps are compared (report-only after a migrated target that matches
   * several elements, [StepDiffReport.afterUnrunStep]). A migrated exception and a migrated target
   * that is not found ([TargetResolution.UNRESOLVED]) are [Verdict.UNMATCHED]: the legacy app ran
   * the step, the migrated app crashed or lost the element. A migrated target that matches several
   * elements ([TargetResolution.AMBIGUOUS]) stays [Verdict.UNVERIFIED]. A step that does not apply
   * ([TargetResolution.NOT_APPLICABLE]) on one side and is resolved on the other is
   * [Verdict.UNMATCHED] and stops the comparison; one that does not apply on both sides is compared
   * as a step that ran.
   */
  private fun unverifiedCheck(mStep: StepCapture, lStep: StepCapture): Unverified? {
    if (
      lStep.resolution == TargetResolution.NOT_RUN || mStep.resolution == TargetResolution.NOT_RUN
    ) {
      val check =
        Check(
          STEP_EXECUTION,
          Verdict.UNVERIFIED,
          lStep.resolution.name,
          mStep.resolution.name,
          Category.BEHAVIOR,
        )
      return Unverified(check, "the step was not run on both sides", stops = true)
    }
    // An exception of the migrated app decides first, whatever happened to its target: the app
    // crashed (docs/diff.md, "Interaction traces"), and the trace runner stopped it there.
    if (mStep.exception != null) {
      val check = Check(APP_EXCEPTION, Verdict.UNMATCHED, null, mStep.exception, Category.BEHAVIOR)
      return Unverified(check, "only the migrated app threw ${mStep.exception}", stops = true)
    }
    val lApplies = lStep.resolution != TargetResolution.NOT_APPLICABLE
    val mApplies = mStep.resolution != TargetResolution.NOT_APPLICABLE
    if (
      lApplies != mApplies &&
        mStep.resolution != TargetResolution.UNRESOLVED &&
        mStep.resolution != TargetResolution.AMBIGUOUS
    ) {
      // The step scrolls on one side and does not apply on the other: one screen scrolls where the
      // other shows the same content without scrolling.
      val check =
        Check(ACTION_TARGET, Verdict.UNMATCHED, label(lStep), label(mStep), Category.BEHAVIOR)
      return Unverified(
        check,
        "the step applies on one side only: legacy ${label(lStep)}, migrated ${label(mStep)}",
        stops = true,
      )
    }
    if (mStep.resolution != TargetResolution.RESOLVED && mApplies) {
      val migrated = label(mStep)
      // A missing target is a lost element or a lost selector; several matches may be a selector
      // that the migration made too broad while the element is there.
      val verdict =
        if (mStep.resolution == TargetResolution.UNRESOLVED) Verdict.UNMATCHED
        else Verdict.UNVERIFIED
      val check = Check(ACTION_TARGET, verdict, label(lStep), migrated, Category.BEHAVIOR)
      // A lost target stops the comparison: every later step starts from a state the legacy
      // trace never reached, and comparing them reports the one loss again at every step.
      return Unverified(
        check,
        "$UNRESOLVED_UI_ACTION: the migrated target is $migrated",
        stops = mStep.resolution == TargetResolution.UNRESOLVED,
      )
    }
    val lReason = lStep.unverifiedReason
    val mReason = mStep.unverifiedReason
    if (lReason != null || mReason != null) {
      // The check carries both reasons; the comparison goes on, so there is no stop to explain.
      val check = Check(STEP_EXECUTION, Verdict.UNVERIFIED, lReason, mReason, Category.BEHAVIOR)
      return Unverified(check, reason = null, stops = false)
    }
    return null
  }

  /**
   * How a step's target is named in a check: `resolved`, `unresolved`, `ambiguous`, or `not
   * applicable` ([TargetResolution.NOT_APPLICABLE]).
   */
  private fun label(step: StepCapture): String =
    step.resolution.name.lowercase(Locale.ROOT).replace('_', ' ')

  private fun compareExecutedStep(
    index: Int,
    legacyStep: StepCapture,
    migratedStep: StepCapture,
    config: DiffConfig,
    memo: MutableMap<Pair<CaptureResult, CaptureResult>, DiffReport>,
    options: Options,
    varying: Map<LegacyNondeterminism.FactKey, VaryingFact>,
    openedOnRoots: Boolean = false,
    isLastStep: Boolean = true,
  ): StepDiffReport {
    val checks = ArrayList<Check>()
    checks.add(
      Check(
        ACTION_TARGET,
        Verdict.MATCHED,
        label(legacyStep),
        label(migratedStep),
        Category.BEHAVIOR,
      )
    )
    val effectChecks =
      compareFacts(legacyStep.sideEffects, migratedStep.sideEffects, varying, index, probe = false)
    checks.addAll(effectChecks)
    checks.addAll(
      compareFacts(legacyStep.stateProbes, migratedStep.stateProbes, varying, index, probe = true)
    )

    val lHeld = legacyStep.held
    val mHeld = migratedStep.held
    val heldReport =
      if (lHeld != null && mHeld != null) {
        memoizedDiff(lHeld, mHeld, config, memo, options, openedOnRoots)
      } else null
    val heldNotes = compareHeldNotes(legacyStep, migratedStep)
    val strictHeld = config.held == DiffConfig.Mode.STRICT
    if (strictHeld) {
      // Under strict, a held screen that did not settle on a side leaves the step unverified, also
      // when neither side captured one; its notes say why, in place of the held/not held check.
      if (heldNotes != null) checks.add(heldNotes)
      else checks.addAll(heldChecks(lHeld, mHeld, heldReport))
    }
    val reportOnlyHeldNotes = if (strictHeld) null else heldNotes

    val lSettled = legacyStep.settled
    val mSettled = migratedStep.settled
    // Only side effects on the final step say that an app permanently left the screen; a mid-trace
    // intent (or a for-result intent that returns to the screen) continues on this screen.
    val left = if (isLastStep) leftTheScreen(effectChecks) else null
    if (left != null && lSettled != null && mSettled != null) {
      // Both apps started the same activity or finished: what stays behind is covered by the next
      // screen, which no user sees settle (and a shared-element exit transition never completes
      // under Robolectric). The facts decided the step.
      checks.add(
        Check(
          SETTLED_BEHIND,
          Verdict.UNOBSERVABLE,
          "covered after $left",
          "covered after $left",
          Category.COMPONENT,
        )
      )
      return StepDiffReport(
        index,
        legacyStep.action,
        checks,
        heldReport,
        settledReport = null,
        reportOnlyChecks =
          listOfNotNull(
            compareConnections(legacyStep.sideEffects, migratedStep.sideEffects),
            compareAnchors(legacyStep, migratedStep),
            compareImeVisible(legacyStep, migratedStep),
            reportOnlyHeldNotes,
          ),
      )
    }
    val settledReport =
      if (lSettled != null && mSettled != null)
        memoizedDiff(lSettled, mSettled, config, memo, options, openedOnRoots)
      else null
    if ((lSettled != null) != (mSettled != null)) {
      checks.add(
        Check(
          STEP_SETTLED,
          Verdict.UNVERIFIED,
          if (lSettled != null) "captured" else "not captured",
          if (mSettled != null) "captured" else "not captured",
          category = Category.BEHAVIOR,
        )
      )
    }
    return StepDiffReport(
      index,
      legacyStep.action,
      checks,
      heldReport,
      settledReport,
      reportOnlyChecks =
        listOfNotNull(
          compareConnections(legacyStep.sideEffects, migratedStep.sideEffects),
          compareAnchors(legacyStep, migratedStep),
          compareImeVisible(legacyStep, migratedStep),
          reportOnlyHeldNotes,
        ),
    )
  }

  private const val FOR_RESULT_SUFFIX = " for result"

  /**
   * The kinds of the facts after which the screen is left ([INTENT_KIND] when not started for a
   * result, [FINISHED_KIND]) that both sides of a step have and that matched, or `null` when there
   * are none or one of them did not match.
   */
  private fun leftTheScreen(checks: List<Check>): String? {
    val kinds = LinkedHashSet<String>()
    for (c in checks) {
      val kind = c.dimension.substringBefore('[').substringBefore(' ')
      if (kind != INTENT_KIND && kind != FINISHED_KIND) continue
      if (c.verdict != Verdict.MATCHED && c.verdict != Verdict.UNOBSERVABLE) return null
      val legacyVal = c.legacy ?: return null
      val migratedVal = c.migrated ?: return null
      if (
        kind == INTENT_KIND &&
          (legacyVal.endsWith(FOR_RESULT_SUFFIX) || migratedVal.endsWith(FOR_RESULT_SUFFIX))
      ) {
        continue
      }
      // A value that the legacy replays did not agree on is unobservable as a whole: it says
      // nothing about where the migrated app went, so only a matched check (a templated match
      // included) counts.
      if (c.verdict == Verdict.MATCHED) kinds.add(kind)
    }
    return if (kinds.isEmpty()) null else kinds.joinToString(" and ")
  }

  /**
   * Compares [StepCapture.imeVisible] as a report-only check when both sides observed it:
   * [Verdict.MATCHED] when equal, and [Verdict.UNMATCHED] in [Category.BEHAVIOR] when they differ
   * (for example legacy kept the soft keyboard open while migrated dismissed it). Returns `null`
   * when either side did not observe IME visibility.
   */
  private fun compareImeVisible(legacy: StepCapture, migrated: StepCapture): Check? {
    val l = legacy.imeVisible ?: return null
    val m = migrated.imeVisible ?: return null
    val verdict = if (l == m) Verdict.MATCHED else Verdict.UNMATCHED
    return Check(IME_VISIBLE, verdict, l.toString(), m.toString(), Category.BEHAVIOR)
  }

  /**
   * The report-only [GESTURE_ANCHOR] check of a step that a side ran from another anchor of the
   * gesture's item than written ([StepCapture.anchorFallback]), naming both anchors, or `null`.
   * Where the finger had to go is layout; what the gesture did is compared as for any step.
   */
  private fun compareAnchors(legacy: StepCapture, migrated: StepCapture): Check? {
    if (legacy.anchorFallback == null && migrated.anchorFallback == null) return null
    val l = (legacy.anchorFallback ?: legacy.action).toString()
    val m = (migrated.anchorFallback ?: migrated.action).toString()
    val verdict = if (l == m) Verdict.MATCHED else Verdict.UNMATCHED
    return Check(GESTURE_ANCHOR, verdict, l, m, Category.STYLE)
  }

  /**
   * The report-only [HELD_SCREEN] check of a step whose held screen a side did not capture
   * ([StepCapture.heldNote]), with each side's note (`captured` or `not captured` for a side that
   * has none), or `null`. Held screens are report-only by default, so a held screen that did not
   * settle decides nothing; the settled screen after the release decides the step. Under
   * [DiffConfig.held] strict, the step takes this check as a step check instead.
   */
  private fun compareHeldNotes(legacy: StepCapture, migrated: StepCapture): Check? {
    if (legacy.heldNote == null && migrated.heldNote == null) return null
    return Check(
      HELD_SCREEN,
      Verdict.UNVERIFIED,
      legacy.heldNote ?: heldState(legacy),
      migrated.heldNote ?: heldState(migrated),
      Category.BEHAVIOR,
    )
  }

  /** Whether [step] captured its held screen, for a side without a [StepCapture.heldNote]. */
  private fun heldState(step: StepCapture): String =
    if (step.held != null) "captured" else "not captured"

  /** The [UiTarget.index] of [target] or of a [UiTarget.within] it nests, or `null`. */
  private fun indexOf(target: UiTarget): Int? {
    var current: UiTarget? = target
    while (current != null) {
      if (current.index != null) return current.index
      current = current.within
    }
    return null
  }

  /**
   * The checks of the facts of one step (or of the initial screen, [VaryingFact.INITIAL]) by kind.
   * A fact whose value differed between two legacy replays ([varying]) is compared on the tokens
   * that did not differ ([FactTemplate]): equal there, it is [Verdict.MATCHED] with the varying
   * tokens shown as `<varies>`, next to an [Verdict.UNOBSERVABLE] check with both values; a fact
   * that varied as a whole is [Verdict.UNOBSERVABLE]. No migration can reproduce a value that the
   * legacy app does not reproduce itself. A fact that both replays had ([VaryingFact.bothPresent])
   * must still be there: a migrated step without it is [Verdict.UNMATCHED].
   */
  private fun compareFacts(
    legacy: List<Fact>,
    migrated: List<Fact>,
    varying: Map<LegacyNondeterminism.FactKey, VaryingFact> = emptyMap(),
    step: Int = VaryingFact.INITIAL,
    probe: Boolean = false,
  ): List<Check> {
    val kinds = LinkedHashSet<String>()
    for (fact in legacy) kinds.add(fact.kind)
    for (fact in migrated) kinds.add(fact.kind)
    kinds.remove(Fact.CONNECTION)

    val checks = ArrayList<Check>()
    for (kind in kinds) {
      val lValues = legacy.filter { it.kind == kind }.map { it.value }
      val mValues = migrated.filter { it.kind == kind }.map { it.value }
      val maxCount = maxOf(lValues.size, mValues.size)
      for (i in 0 until maxCount) {
        val lVal = lValues.getOrNull(i)
        val mVal = mValues.getOrNull(i)
        val dimension = if (maxCount == 1) kind else "$kind[$i]"
        val verdict = if (lVal != null && lVal == mVal) Verdict.MATCHED else Verdict.UNMATCHED
        val vary = varying[LegacyNondeterminism.FactKey(step, probe, kind, i)]
        if (verdict == Verdict.MATCHED || vary == null) {
          checks.add(Check(dimension, verdict, lVal, mVal, Category.BEHAVIOR))
          continue
        }
        val template = vary.template
        val unobservable =
          Check(
            "$dimension $LEGACY_NONDETERMINISTIC",
            Verdict.UNOBSERVABLE,
            lVal,
            mVal,
            Category.BEHAVIOR,
          )
        when {
          // Both legacy replays emitted the fact, only with values of other structures: what it
          // holds varies, but that it is emitted does not, so a migration that drops it (an
          // `Intent` it never starts) is not masked.
          template == null && vary.bothPresent && lVal != null && mVal == null -> {
            checks.add(Check(dimension, Verdict.UNMATCHED, lVal, null, Category.BEHAVIOR))
          }
          template == null -> {
            checks.add(unobservable)
          }
          lVal != null &&
            mVal != null &&
            FactTemplate.matches(template, lVal) &&
            FactTemplate.matches(template, mVal) -> {
            val shown = FactTemplate.describe(template)
            checks.add(Check(dimension, Verdict.MATCHED, shown, shown, Category.BEHAVIOR))
            checks.add(unobservable)
          }
          else -> {
            checks.add(Check(dimension, Verdict.UNMATCHED, lVal, mVal, Category.BEHAVIOR))
          }
        }
      }
    }
    return checks
  }

  /**
   * The [CONNECTIONS] check of the [Fact.CONNECTION] facts of the two sides, compared as sets, or
   * `null` when neither side connected.
   */
  private fun compareConnections(legacy: List<Fact>, migrated: List<Fact>): Check? {
    val l = connections(legacy)
    val m = connections(migrated)
    if (l.isEmpty() && m.isEmpty()) return null
    val verdict = if (l == m) Verdict.MATCHED else Verdict.UNMATCHED
    return Check(CONNECTIONS, verdict, describe(l), describe(m), Category.BEHAVIOR)
  }

  private fun connections(facts: List<Fact>): Set<String> {
    val set = sortedSetOf<String>()
    for (fact in facts) {
      if (fact.kind == Fact.CONNECTION) set.add(fact.value)
    }
    return set
  }

  private fun describe(destinations: Set<String>): String =
    if (destinations.isEmpty()) "none" else destinations.joinToString(", ")

  private fun memoizedDiff(
    legacy: CaptureResult,
    migrated: CaptureResult,
    config: DiffConfig,
    memo: MutableMap<Pair<CaptureResult, CaptureResult>, DiffReport>,
    options: Options,
    openedOnRoots: Boolean = false,
  ): DiffReport {
    // A screen has left the migration when it shows no migrated root on screen: no gate facts, or
    // only roots without bounds (detached or gone), as [MigrationScope] reads them.
    val left = openedOnRoots && !hasRoots(legacy) && !hasRoots(migrated)
    if (left) {
      // Not memoized: the same pair of screens opened another trace with no migrated root.
      return Diff.diff(legacy, migrated, config, options.strict, migrationLeft = true)
    }
    val key = Pair(legacy, migrated)
    memo[key]?.let {
      return it
    }
    val report = Diff.diff(legacy, migrated, config, options.strict)
    memo[key] = report
    return report
  }

  /** Whether [capture] shows at least one migrated root on screen. */
  private fun hasRoots(capture: CaptureResult): Boolean {
    val gate = capture.state.gate ?: return false
    return gate.roots.any { it.bounds != null }
  }
}
