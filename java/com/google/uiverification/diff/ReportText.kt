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
import com.google.uiverification.aspect.Comparison
import com.google.uiverification.aspect.ContentDescriptionAspect
import com.google.uiverification.aspect.DrawableAspect
import com.google.uiverification.aspect.ExcludedRegionAspect
import com.google.uiverification.aspect.GateView
import com.google.uiverification.aspect.HintAspect
import com.google.uiverification.aspect.ImageAspect
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.NodeOrigin
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.ReportOnly
import com.google.uiverification.aspect.SemanticsAspect
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TextContentAspect
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UnverifiedAspect
import com.google.uiverification.marker.Skip

private const val INDENT_UNIT = "  "

/** Appends [text] indented by [level] two-space steps. */
internal fun StringBuilder.appendIndented(level: Int, text: String) {
  repeat(level) { append(INDENT_UNIT) }
  append(text)
}

/** Appends [line] indented by [level] two-space steps, followed by a newline. */
internal fun StringBuilder.appendIndentedLine(level: Int, line: String) {
  repeat(level) { append(INDENT_UNIT) }
  appendLine(line)
}

/**
 * Writes a [DiffReport] as text for people.
 *
 * This is the only file of the diff that may read report-only values such as `Aspect.provenance`:
 * it writes reports and decides nothing. `ReportOnlyAllowlistTest` keeps it that way.
 */
@OptIn(ReportOnly::class)
object ReportText {

  /**
   * The configuration of the reports being written when they leave out ungraded findings (
   * [DiffConfig.hideUngraded]), or `null` when they do not.
   */
  private val hiding = ThreadLocal<DiffConfig?>()

  /** Side labels for the report being written (`base`/`fixed` in compose-to-compose). */
  private val sideLabels = ThreadLocal<Pair<String, String>?>()

  internal fun <T> withSideLabels(composeToCompose: Boolean, write: () -> T): T {
    val was = sideLabels.get()
    if (was == null && composeToCompose) sideLabels.set(Pair("base", "fixed"))
    try {
      return write()
    } finally {
      sideLabels.set(was)
    }
  }

  private val leftLabel: String
    get() = sideLabels.get()?.first ?: "legacy"

  private val rightLabel: String
    get() = sideLabels.get()?.second ?: "migrated"

  internal fun isComposeToCompose(report: DiffReport): Boolean =
    report.screenChecks.any {
      it.dimension == Diff.COMPARISON &&
        it.verdict == Verdict.MATCHED &&
        it.legacy == Comparison.COMPOSE_TO_COMPOSE.jsonName
    }

  internal fun isComposeToCompose(report: TraceDiffReport): Boolean =
    isComposeToCompose(report.initialReport) ||
      report.steps.any { step -> step.settledReport?.let(::isComposeToCompose) == true }

  internal fun isComposeToCompose(report: EquivalenceReport): Boolean {
    for (screen in report.screens.reports.values) {
      if (isComposeToCompose(screen)) return true
    }
    for (suite in report.traces.values) {
      for (trace in suite.reports) {
        if (isComposeToCompose(trace)) return true
      }
    }
    return false
  }

  /**
   * Runs [write] with the ungraded findings left out of every report it writes when
   * [DiffConfig.hideUngraded] of [config] is set: every finding that does not decide the developer
   * verdict under [config] (style findings, and accessibility and test-selector findings unless
   * their mode is strict), every report-only finding and check, the style verdict, and the style
   * details. The developer verdict, every deciding finding, and the verdicts of the deciding
   * categories are written as without it.
   *
   * Callers outside the diff never need this: every public `summary` and [compact] reads
   * [DiffConfig.hideUngraded] from the report it writes. The state is a thread-local, and not a
   * parameter, because it must reach the many private writers that one summary nests (findings,
   * checks, verdict lines) and the summaries of the reports that a report holds (a gate report
   * inside an equivalence report has no configuration of its own); the outermost configuration that
   * hides wins, and the previous state is restored when [write] returns or throws.
   */
  internal fun <T> hidingUngraded(config: DiffConfig, write: () -> T): T {
    val was = hiding.get()
    if (was == null && config.hideUngraded) hiding.set(config)
    try {
      return write()
    } finally {
      hiding.set(was)
    }
  }

  private val hide: Boolean
    get() = hiding.get() != null

  /** Whether [category] decides the developer verdict of the reports being hidden. */
  private fun decides(category: Category): Boolean =
    when (category) {
      Category.BEHAVIOR,
      Category.COMPONENT -> true
      Category.ACCESSIBILITY -> hiding.get()?.accessibility == DiffConfig.Mode.STRICT
      Category.TEST_SELECTOR -> hiding.get()?.testSelectors == DiffConfig.Mode.STRICT
      else -> false
    }

  /**
   * Whether [finding] has no non-[Verdict.MATCHED] check in any category that [decides] the
   * developer verdict (for example a finding that differs in [Category.STYLE] only, which
   * [DiffConfig.hideUngraded] omits).
   */
  private fun ungraded(finding: Finding): Boolean =
    Category.entries.none { decides(it) && finding.verdict(it) != Verdict.MATCHED }

  /** Whether a [check] is about a category that does not decide the developer verdict. */
  private fun ungraded(check: Check): Boolean = !decides(check.category)

  /**
   * `; accessibility: <verdict>` and `; test selectors: <verdict>` for the categories that strict
   * mode makes deciding under [config], for a verdict line.
   */
  private fun strictSuffix(config: DiffConfig, verdictOf: (Category) -> Verdict): String =
    buildString {
      if (config.accessibility == DiffConfig.Mode.STRICT) {
        append("; accessibility: ${verdictOf(Category.ACCESSIBILITY)}")
      }
      if (config.testSelectors == DiffConfig.Mode.STRICT) {
        append("; test selectors: ${verdictOf(Category.TEST_SELECTOR)}")
      }
    }

  /** `; style: <verdict>` for a verdict line, or nothing when ungraded findings are hidden. */
  private fun styleSuffix(verdict: Verdict): String = if (hide) "" else "; style: $verdict"

  /**
   * Returns one line per finding that is not [Verdict.MATCHED] or has a [Verdict.UNOBSERVABLE]
   * check, first of the screens as captured and then, prefixed with `probed:`, of the screens with
   * their fields' emptiness flipped; then one line per screen check that is not matched, which for
   * a capture condition ([Diff.CONDITIONS]) says that nothing was compared; then one line per
   * configured value that is not the default ([config]); then the verdict of the screen, the number
   * of findings with each verdict, and the number of unobservable checks. A line names the aspects
   * by their provenance and lists the checks that are not matched. An image is also named by its
   * bounds, its source when capture knows it, and the content description of its node when one was
   * captured ([image]), since its fingerprint does not tell a person which image it is.
   *
   * The report-only affordance, content description, and list entry crossing findings that are not
   * matched come right after the findings, each line prefixed with `report-only:` (or `probed
   * report-only:`), and are not counted: they do not decide the verdict ([DiffReport.affordances],
   * [DiffReport.descriptions], [DiffReport.entryCrossings]). The report-only screen checks that are
   * not matched follow the screen checks, prefixed with `report-only screen:` (
   * [DiffReport.reportOnlyChecks]).
   *
   * The declared excluded regions come first ([DiffReport.exclusions]): one line per honored pair,
   * `excluded (<categories>): legacy <declared by> [bounds] / migrated <declared by> [bounds]`, and
   * one `warning:` line per region that is not honored; in strict mode, one `violation:` line per
   * region, which was ignored.
   */
  fun summary(report: DiffReport): String =
    withSideLabels(isComposeToCompose(report)) {
      hidingUngraded(report.config) { buildString { appendSummary(report) } }
    }

  private fun StringBuilder.appendSummary(report: DiffReport) {
    appendExclusions("", report.exclusions)
    appendExclusions("probed: ", report.probedExclusions)
    val descriptions = Descriptions(report.descriptions + report.findings)
    val probedDescriptions = Descriptions(report.probedDescriptions + report.probedFindings)
    val style = StringBuilder()
    for (finding in report.findings) appendFinding("", finding, descriptions, style)
    for (finding in report.probedFindings) {
      appendFinding("probed: ", finding, probedDescriptions, style)
    }
    for (finding in report.states) appendFinding("", finding, descriptions, style)
    for (finding in report.probedStates) {
      appendFinding("probed: ", finding, probedDescriptions, style)
    }
    for (finding in report.accessibility) appendFinding("", finding, descriptions, style)
    for (finding in report.probedAccessibility) {
      appendFinding("probed: ", finding, probedDescriptions, style)
    }
    for (finding in report.selectors) appendFinding("", finding, descriptions, style)
    if (!hide) appendReportOnlyFindings(report)
    for (check in report.screenChecks) {
      if (check.verdict == Verdict.MATCHED) continue
      val note = if (isCondition(check)) conditionNote(check) else ""
      appendLine("${check.verdict} screen: ${describe(check)}$note")
    }
    if (!hide) {
      for (check in report.reportOnlyChecks) {
        if (check.verdict == Verdict.MATCHED) continue
        appendLine("$REPORT_ONLY_PREFIX${check.verdict} screen: ${describe(check)}")
      }
    }
    for (entry in report.config.entries()) {
      if (!entry.isDefault) {
        appendLine(describe(entry))
      }
    }
    append(report.developerVerdict)
    if (hide) {
      // The counts of the findings that decide the developer verdict only.
      val graded =
        (report.findings +
            report.probedFindings +
            report.states +
            report.probedStates +
            report.accessibility +
            report.probedAccessibility +
            report.selectors)
          .filter { !ungraded(it) }
      fun count(verdict: Verdict): Int = graded.count { f ->
        Category.entries.any { decides(it) && f.verdict(it) == verdict }
      }
      append(" (${Verdict.UNMATCHED} ${count(Verdict.UNMATCHED)}, ")
      append("${Verdict.UNVERIFIED} ${count(Verdict.UNVERIFIED)})")
    } else {
      append(" (")
      append(
        Verdict.entries
          .filter { it != Verdict.UNOBSERVABLE }
          .joinToString(", ") { "$it ${report.count(it)}" }
      )
      append("; ${Verdict.UNOBSERVABLE} checks ${report.countChecks(Verdict.UNOBSERVABLE)})")
    }
    append(strictSuffix(report.config, report::verdict))
    val styleVerdict = report.verdict(Category.STYLE)
    if (styleVerdict != Verdict.MATCHED && !hide) append("; style: $styleVerdict")
    appendStyleDetails(style)
  }

  /** Appends the report-only findings of [report], which do not decide its verdict. */
  private fun StringBuilder.appendReportOnlyFindings(report: DiffReport) {
    for (finding in report.affordances) appendFinding(REPORT_ONLY_PREFIX, finding)
    for (finding in report.probedAffordances) appendFinding("probed $REPORT_ONLY_PREFIX", finding)
    for (finding in report.descriptions) appendFinding(REPORT_ONLY_PREFIX, finding)
    for (finding in report.probedDescriptions) appendFinding("probed $REPORT_ONLY_PREFIX", finding)
    for (finding in report.entryCrossings) appendFinding(REPORT_ONLY_PREFIX, finding)
    for (finding in report.probedEntryCrossings) appendFinding(
      "probed $REPORT_ONLY_PREFIX",
      finding,
    )
    for (finding in report.accessibilityReportOnly) appendFinding(REPORT_ONLY_PREFIX, finding)
    for (finding in report.probedAccessibilityReportOnly) {
      appendFinding("probed $REPORT_ONLY_PREFIX", finding)
    }
    for (finding in report.selectorsReportOnly) appendFinding(REPORT_ONLY_PREFIX, finding)
    for (finding in report.outOfScope) appendFinding(OUT_OF_SCOPE, finding)
    for (finding in report.probedOutOfScope) appendFinding("probed $OUT_OF_SCOPE", finding)
  }

  /**
   * Appends the style details that [style] collected, under a line that counts them, at the end of
   * a report: the findings whose behavior and component checks all matched, which do not decide the
   * verdict (docs/diff.md, "Result categories").
   */
  private fun StringBuilder.appendStyleDetails(style: StringBuilder) {
    if (style.isEmpty() || hide) return
    val count = style.count { it == '\n' }
    append("\n$STYLE_DETAILS ($count findings; they do not decide the verdict):\n")
    append(style.trimEnd('\n'))
  }

  /**
   * Returns the migration gate of one screen state, printed before its diff: a first line
   * `migration gate: PASS`, `FAIL`, or `UNVERIFIED` ([Verdict.MATCHED], [Verdict.UNMATCHED],
   * [Verdict.UNVERIFIED]); then, per migrated root, its id name and bounds with its verdict, each
   * check that did not pass, one line per View that is not Compose (`not compose:`, with a
   * `violation:` note for a declaration ignored in strict mode) and per View declared excluded
   * (`allowed:`), each with its origin, bounds, id name, and visibility, and what declared it; then
   * the same for state B, prefixed with `probed: `.
   */
  fun summary(report: GateReport): String = buildString { appendGate("", report) }

  /** Returns the migration gate of a migrated screen, then the diff of the two screens. */
  fun summary(gate: GateReport, diff: DiffReport): String = summary(gate) + summary(diff)

  private fun StringBuilder.appendGate(prefix: String, report: GateReport) {
    appendLine("${prefix}migration gate: ${gateVerdict(report.verdict)}")
    for (check in report.checks) {
      if (check.verdict == Verdict.MATCHED) continue
      appendLine("$prefix  ${gateVerdict(check.verdict)} ${gateCheck(check)}")
    }
    for (root in report.roots) appendRootGate(prefix, root, "root")
    val windowLabel = if (report.windowsGated) "gated" else "report-only"
    for (window in report.windows) {
      appendRootGate(prefix, window, "window ${window.root.window} ($windowLabel)")
    }
    val probed = report.probed
    if (probed != null) appendGate("${prefix}probed: ", probed)
  }

  private fun StringBuilder.appendRootGate(prefix: String, root: RootGate, label: String) {
    val boundsText = root.root.bounds?.let { " ${bounds(it)}" }.orEmpty()
    appendLine(
      "$prefix  $label ${root.root.idName ?: "(no id)"}$boundsText: ${gateVerdict(root.verdict)}"
    )
    for (check in root.checks) {
      if (check.verdict == Verdict.MATCHED) continue
      appendLine("$prefix    ${gateVerdict(check.verdict)} ${gateCheck(check)}")
    }
    for (view in root.violations) {
      val declaredSkip = view.declaredSkip
      val note =
        when {
          view.declaredBy == null -> ""
          root.strict && view.declaredBy == ExcludedRegionAspect.DeclaredBy.MARKER ->
            " (violation: marker ignored in strict mode)"
          root.strict && view.declaredBy == ExcludedRegionAspect.DeclaredBy.CLASS ->
            " (violation: class ${view.className} ignored in strict mode)"
          declaredSkip != null && declaredSkip != Skip.ALL ->
            " (violation: marker skips ${categories(declaredSkip)} only; gate requires ALL)"
          else -> " (violation: exclusion not honored on both screens)"
        }
      appendLine("$prefix    not compose: ${describe(view)}$note")
    }
    for (view in root.allowed) {
      val by =
        if (view.declaredBy == ExcludedRegionAspect.DeclaredBy.MARKER) "marker"
        else "class ${view.className}"
      appendLine("$prefix    allowed: ${describe(view)}, $by")
    }
  }

  private fun gateCheck(check: Check): String =
    if (check.migrated == null) check.dimension else "${check.dimension}: ${check.migrated}"

  private fun describe(view: GateView): String = buildString {
    append(if (view.origin == NodeOrigin.EMBEDDED_VIEW) "embedded View " else "View ")
    append(bounds(view.bounds))
    if (view.idName != null) append(" @id/${view.idName}")
    if (!view.visible) append(" (not visible)")
  }

  private fun bounds(b: PxRect): String = "[${b.left}, ${b.top}, ${b.right}, ${b.bottom}]"

  /** PASS, FAIL, or UNVERIFIED: the gate judges a rule, so it does not say matched. */
  internal fun gateVerdict(verdict: Verdict): String =
    when (verdict) {
      Verdict.MATCHED -> "PASS"
      Verdict.UNMATCHED -> "FAIL"
      else -> verdict.name
    }

  /**
   * Returns the report of each display profile compared, under a line `== <profile> ==`, as
   * [summary] writes it; then one line per profile that was not compared, which says why; then the
   * verdict over all profiles.
   */
  fun summary(report: ProfileReport): String =
    withSideLabels(report.reports.values.any(::isComposeToCompose)) {
      buildString {
        for ((profile, profileReport) in report.reports) {
          appendLine("== ${profile.name} ==")
          appendLine(summary(profileReport))
        }
        for (check in report.checks) {
          if (check.verdict == Verdict.MATCHED) continue
          appendLine(
            "${check.verdict} ${check.dimension}: ${check.legacy} -> ${check.migrated}" +
              NOT_COMPARED_PROFILE
          )
        }
        append("profiles: ${report.developerVerdict}")
        append(styleSuffix(report.verdict(Category.STYLE)))
      }
    }

  /**
   * Returns a human-readable summary of a [TraceDiffReport]. Why the comparison stopped (
   * [TraceDiffReport.stop]) comes first: a trace error, or an unverified step such as an unresolved
   * UI action, with the number of steps not compared. Then the warnings, the trace checks, and each
   * compared step. Deciding UI findings are deduplicated across the captures of the trace: a
   * difference present in an earlier capture is printed in full only once and summarized as `(+N
   * unchanged findings from earlier steps)` later. Held captures are printed with the prefix `held
   * (report-only): `, and the report-only checks that are not matched, such as the network
   * connections, with the prefix `report-only: `.
   */
  fun summary(report: TraceDiffReport): String =
    withSideLabels(isComposeToCompose(report.initialReport)) {
      hidingUngraded(report.config) { buildString { appendSummary(report) } }
    }

  private fun StringBuilder.appendSummary(report: TraceDiffReport) {
    appendLine("=== trace: ${report.name} ===")
    val stop = report.stop
    if (stop != null) {
      // The stop's step is the last step reported, except for a trace error and an opening stop,
      // whose step has no report (TraceStop.stepIndex).
      val stopStep = report.steps.lastOrNull()?.takeIf { it.index == stop.stepIndex }
      appendStop(stop, stopStep?.action, stopStep)
    }
    for (warning in report.warnings) appendLine("warning: $warning")
    for (check in report.traceChecks) {
      if (check.verdict == Verdict.MATCHED) continue
      appendLine("${check.verdict} trace: ${describe(check)}")
    }
    val seenFindings = HashSet<FindingSignature>()
    val style = StringBuilder()
    appendLine("-- initial --")
    report.initialGate?.let { append(summary(it)) }
    appendDeduplicatedDiffReport(report.initialReport, seenFindings, style)
    for (check in report.initialChecks) {
      if (check.verdict == Verdict.MATCHED) continue
      appendLine("${check.verdict} fact: ${describe(check)}")
    }
    for (check in report.initialReportOnlyChecks) {
      if (check.verdict == Verdict.MATCHED || hide) continue
      val what = if (check.dimension == DelayedOnsets.DELAYED_ONSET) " state: " else " fact: "
      appendLine("$REPORT_ONLY_PREFIX${check.verdict}$what${describe(check)}")
    }
    val initialStyle = styleSuffix(report.initialReport.verdict(Category.STYLE))
    appendLine("initial: ${report.initialReport.developerVerdict}$initialStyle")

    for (step in report.steps) {
      appendLine("-- step ${step.index}: ${step.action} --")
      // After a step that the migrated app did not run, the step's findings and its migration
      // gate are report-only.
      val after = step.afterUnrunStep
      val prefix = if (after == null) "" else afterUnrunPrefix(after)
      step.gate?.let { appendGate(prefix, it) }
      for (check in step.checks) {
        if (check.verdict == Verdict.MATCHED) continue
        appendLine("$prefix${check.verdict} step: ${describe(check)}")
      }
      for (check in step.reportOnlyChecks) {
        if (check.verdict == Verdict.MATCHED || hide) continue
        appendLine("$REPORT_ONLY_PREFIX${check.verdict} step: ${describe(check)}")
      }
      if (step.heldReport != null) {
        val heldPrefix = if (report.config.held == DiffConfig.Mode.STRICT) HELD_DECIDES else HELD
        appendDeduplicatedDiffReport(step.heldReport, seenFindings, style, prefix + heldPrefix)
      }
      if (step.settledReport != null) {
        appendDeduplicatedDiffReport(step.settledReport, seenFindings, style, prefix)
      }
      if (after == null) {
        appendLine(
          "step ${step.index}: ${step.developerVerdict}${styleSuffix(step.verdict(Category.STYLE))}"
        )
      } else {
        val compared = Verdict.developer(step::comparedVerdict)
        appendLine("step ${step.index}: report-only, after step $after${unrunSuffix()} ($compared)")
      }
    }
    append("trace ${report.name}: ${report.developerVerdict}")
    append(" (behavior: ${report.verdict(Category.BEHAVIOR)}")
    append("; component: ${report.verdict(Category.COMPONENT)}")
    append(strictSuffix(report.config, report::verdict))
    append(')')
    append(styleSuffix(report.verdict(Category.STYLE)))
    report.gateVerdict?.let { append("; migration gate: ${gateVerdict(it)}") }
    appendStyleDetails(style)
  }

  /**
   * Returns the summary of a suite: first one line per trace whose comparison stopped early and per
   * trace that ran on one side only, so that none is missed; then the pruned traces; then the
   * summary of each trace, and the verdict of the suite.
   */
  fun summary(report: TraceSuiteReport): String =
    withSideLabels(report.reports.any(::isComposeToCompose)) {
      buildString {
        for (trace in report.reports) {
          val stop = trace.stop ?: continue
          append("${trace.name}: ")
          val stopStep = trace.steps.lastOrNull()?.takeIf { it.index == stop.stepIndex }
          appendStop(stop, null, stopStep)
        }
        for (check in report.unpaired) {
          appendLine(
            "${check.verdict} ${TraceDiff.TRACE_PAIR}: " +
              "${check.legacy ?: "(none)"} -> ${check.migrated ?: "(none)"} " +
              "(the trace ran on one side only; it was not compared)"
          )
        }
        if (report.pruned.isNotEmpty()) {
          appendLine(
            "pruned (a prefix of another trace, not run): ${report.pruned.joinToString(", ")}"
          )
        }
        for (trace in report.reports) appendLine(summary(trace))
        append("traces: ${report.developerVerdict}")
        append(" (behavior: ${report.verdict(Category.BEHAVIOR)}")
        append("; component: ${report.verdict(Category.COMPONENT)}")
        report.reports.firstOrNull()?.let { append(strictSuffix(it.config, report::verdict)) }
        append(')')
        append(styleSuffix(report.verdict(Category.STYLE)))
      }
    }

  /** Appends one line per pair of [exclusions], each after [prefix]. */
  private fun StringBuilder.appendExclusions(prefix: String, exclusions: List<ExclusionPair>) {
    for (pair in exclusions) appendLine("$prefix${describe(pair)}")
  }

  private fun describe(pair: ExclusionPair): String {
    val l = pair.legacy
    val m = pair.migrated
    // An ignored region is alone in its pair (ExclusionPair.ignored).
    return when {
      l != null && m != null ->
        if (pair.honored) {
          "excluded (${categories(pair.skipped)}): " +
            "$leftLabel ${describe(l)} / $rightLabel ${describe(m)}"
        } else {
          "$NOT_HONORED (no category in common): " +
            "$leftLabel ${skipped(l)} / $rightLabel ${skipped(m)}"
        }
      l != null && pair.ignored -> "$IGNORED: $leftLabel ${skipped(l)}"
      l != null -> "$NOT_HONORED (declared on one screen only): $leftLabel ${skipped(l)}"
      m != null && pair.ignored -> "$IGNORED: $rightLabel ${skipped(m)}"
      m != null -> "$NOT_HONORED (declared on one screen only): $rightLabel ${skipped(m)}"
      else -> error("An exclusion pair has at least one region")
    }
  }

  private fun skipped(region: ExcludedRegionAspect): String =
    "${describe(region)}, skip ${categories(region.skip)}"

  private fun describe(region: ExcludedRegionAspect): String {
    val by =
      when (region.declaredBy) {
        ExcludedRegionAspect.DeclaredBy.CLASS -> "class ${region.className}"
        ExcludedRegionAspect.DeclaredBy.MARKER -> "marker"
      }
    val b = region.bounds
    return "$by [${b.left}, ${b.top}, ${b.right}, ${b.bottom}]"
  }

  private fun categories(skip: Skip): String = if (skip == Skip.ALL) "ALL" else skip.toString()

  private const val NOT_HONORED = "warning: exclusion not honored"

  private const val IGNORED = "violation: exclusion ignored in strict mode"

  /**
   * Appends why the comparison of a trace stopped; [step] is the report of the step where it
   * stopped, whose verdict is printed, such as [Verdict.UNMATCHED] for an exception of the migrated
   * app (report-only after a step that the migrated app did not run).
   */
  private fun StringBuilder.appendStop(stop: TraceStop, action: UiAction?, step: StepDiffReport?) {
    val after = step?.afterUnrunStep
    val verdict = if (step != null && after != null) step.comparedVerdict else step?.verdict
    if (after != null) append(afterUnrunPrefix(after))
    val count = stop.notComparedSteps
    val steps = if (count == 1) "the 1 step" else "the $count steps"
    val has = if (count == 1) "has" else "have"
    val was = if (count == 1) "was" else "were"
    val at =
      if (action == null) "at step ${stop.stepIndex}" else "at step ${stop.stepIndex} ($action)"
    // An opening stop: the app threw while the screen opened, and no step was compared
    // (TraceDiff.openingStop).
    when {
      stop.opening && stop.traceError ->
        appendLine("TRACE ERROR while the screen opened: ${stop.reason}; $steps $has no verdict")
      stop.opening ->
        appendLine(
          "${Verdict.UNMATCHED} while the screen opened: ${stop.reason}; $steps $was not compared"
        )
      stop.traceError ->
        appendLine(
          "TRACE ERROR at step ${stop.stepIndex}: ${stop.reason}; " +
            if (count == 0) {
              "this step has no verdict"
            } else {
              "this step and $steps after it have no verdict"
            }
        )
      count == 0 -> appendLine("${verdict ?: Verdict.UNVERIFIED} $at: ${stop.reason}")
      else ->
        appendLine(
          "${verdict ?: Verdict.UNVERIFIED} $at: ${stop.reason}; $steps after it $was not compared"
        )
    }
  }

  private fun StringBuilder.appendDeduplicatedDiffReport(
    report: DiffReport,
    seenFindings: MutableSet<FindingSignature>,
    style: StringBuilder,
    prefix: String = "",
  ) {
    // Each excluded region is listed once per trace, the first time a capture declares it.
    for (pair in report.exclusions) {
      val line = describe(pair)
      if (seenFindings.add(FindingSignature(EXCLUSION, line, null, emptyList()))) {
        appendLine("$prefix$line")
      }
    }
    var unchangedCount = 0
    for (finding in report.findings + report.states + report.accessibility + report.selectors) {
      if (!shouldPrintFinding(finding) || (hide && ungraded(finding))) continue
      val sig = findingSignature(prefix, finding)
      if (!seenFindings.add(sig)) {
        unchangedCount++
      } else {
        appendFinding(prefix, finding, Descriptions(report.descriptions), style)
      }
    }
    val probedPrefix = "${prefix}probed: "
    for (finding in report.probedFindings + report.probedStates + report.probedAccessibility) {
      if (!shouldPrintFinding(finding) || (hide && ungraded(finding))) continue
      val sig = findingSignature(probedPrefix, finding)
      if (!seenFindings.add(sig)) {
        unchangedCount++
      } else {
        appendFinding(probedPrefix, finding, Descriptions(report.probedDescriptions), style)
      }
    }
    if (!hide) {
      // Report-only findings are listed once per trace too: they decide nothing.
      val roPrefix = "$prefix$REPORT_ONLY_PREFIX"
      val roProbedPrefix = "${prefix}probed $REPORT_ONLY_PREFIX"
      val reportOnly =
        report.accessibilityReportOnly.map { roPrefix to it } +
          report.probedAccessibilityReportOnly.map { roProbedPrefix to it } +
          report.selectorsReportOnly.map { roPrefix to it }
      for ((roLinePrefix, finding) in reportOnly) {
        if (!shouldPrintFinding(finding)) continue
        if (seenFindings.add(findingSignature(roLinePrefix, finding))) {
          appendFinding(roLinePrefix, finding)
        }
      }
      // Unobserved nodes outside the migration are listed once per trace: they rarely change.
      val outPrefix = "$prefix$OUT_OF_SCOPE"
      for (finding in report.outOfScope + report.probedOutOfScope) {
        if (seenFindings.add(findingSignature(outPrefix, finding))) {
          appendFinding(outPrefix, finding)
        }
      }
    }
    if (unchangedCount > 0) {
      appendLine("(+$unchangedCount unchanged findings from earlier steps)")
    }
    for (check in report.screenChecks) {
      if (check.verdict == Verdict.MATCHED) continue
      val note = if (isCondition(check)) conditionNote(check) else ""
      appendLine("$prefix${check.verdict} screen: ${describe(check)}$note")
    }
    if (!hide) {
      for (check in report.reportOnlyChecks) {
        if (check.verdict == Verdict.MATCHED) continue
        appendLine("$prefix$REPORT_ONLY_PREFIX${check.verdict} screen: ${describe(check)}")
      }
    }
  }

  private fun shouldPrintFinding(finding: Finding): Boolean {
    val unobservable = finding.checks.any { it.verdict == Verdict.UNOBSERVABLE }
    return finding.verdict != Verdict.MATCHED || unobservable
  }

  private data class FindingSignature(
    val prefix: String,
    val legacySig: String?,
    val migratedSig: String?,
    val checks: List<Check>,
  )

  private fun findingSignature(prefix: String, finding: Finding): FindingSignature =
    FindingSignature(
      prefix = prefix,
      legacySig = finding.legacy?.let(::aspectSignature),
      migratedSig = finding.migrated?.let(::aspectSignature),
      checks = finding.checks,
    )

  private fun aspectSignature(aspect: Aspect): String =
    when (aspect) {
      is FocusStop -> "A11y(${aspect.label},${aspect.bounds})"
      is TextAspect -> "Text(${aspect.text},${aspect.bounds})"
      is HintAspect -> "Hint(${aspect.hint},${aspect.bounds})"
      is TextContentAspect -> "TextContent(${aspect.text},${aspect.bounds})"
      is ImageAspect -> "Image(${aspect.fingerprint.hex},${aspect.bounds})"
      is DrawableAspect ->
        "Drawable(${aspect.fingerprint.hex},${aspect.perimeterFingerprint?.hex},${aspect.bounds})"
      is AffordanceAspect ->
        "Affordance(${aspect.actions},${aspect.enabled},${aspect.checked},${aspect.bounds})"
      is ContentDescriptionAspect -> "Description(${aspect.description},${aspect.bounds})"
      is SemanticsAspect ->
        "Semantics(${aspect.role},${aspect.stateDescription},${aspect.progress}," +
          "${aspect.actions},${aspect.customActions},${aspect.mergesDescendants}," +
          "${aspect.selected},${aspect.isClearingSemantics},${aspect.bounds})"
      is UnverifiedAspect -> "Unverified(${aspect.reason},${aspect.bounds})"
      is ExcludedRegionAspect ->
        "Excluded(${aspect.declaredBy},${aspect.className},${aspect.skip},${aspect.bounds})"
      is SelectorDiff.SelectorAspect -> "Selector(${aspect.provenance},${aspect.bounds})"
      else -> "Aspect(${aspect.bounds})"
    }

  /** The key under which a trace remembers the excluded regions it listed. */
  private const val EXCLUSION = "exclusion"

  /** The prefix of the findings of held captures, which decide nothing. */
  const val HELD = "held (report-only): "
  private const val HELD_DECIDES = "held: "

  /** What a line about a profile that was not compared ends with. */
  private const val NOT_COMPARED_PROFILE =
    " (the profile was not captured on both screens on its display; it was not compared)"

  /** The prefix of a line about a finding that does not decide the verdict. */
  private const val REPORT_ONLY_PREFIX = "$REPORT_ONLY: "

  /** Why the findings of a step after a step that the right app did not run decide nothing. */
  private fun unrunSuffix(): String = ", which the $rightLabel app did not run"

  /** The prefix of each finding of a step after [step], which the migrated app did not run. */
  private fun afterUnrunPrefix(step: Int): String =
    "report-only (after step $step${unrunSuffix()}): "

  /**
   * The prefix of a finding that is unverified only, outside the migration on both screens (
   * [DiffReport.outOfScope]): report-only, like the others.
   */
  private const val OUT_OF_SCOPE = "report-only: outside the migration: "

  /** The heading of the style details at the end of a report ([appendStyleDetails]). */
  const val STYLE_DETAILS = "style details"

  /**
   * What a line about a capture condition ends with: the captures differ, or, for strict mode, the
   * diff needed strict captures.
   */
  private fun conditionNote(check: Check): String =
    when {
      check.dimension == Diff.STRICT_MODE && check.legacy == check.migrated -> NOT_STRICT
      check.dimension == Diff.COMPARISON -> NOT_SAME_COMPARISON
      else -> NOT_SAME_CONDITIONS
    }

  /** Whether [check] is one of the screen checks that compare nothing else when they differ. */
  private fun isCondition(check: Check): Boolean =
    check.dimension in Diff.CONDITIONS || check.dimension == Diff.COMPARISON

  /** What a line about captures that do not assert the same comparison ends with. */
  private const val NOT_SAME_COMPARISON =
    " (the captures do not assert the same comparison; nothing was compared)"

  /** What a line about a strict diff of captures not taken in strict mode ends with. */
  private const val NOT_STRICT =
    " (the diff runs in strict mode and needs captures taken in strict mode; nothing was compared)"

  /** What a line about a capture condition that differs ends with. */
  private const val NOT_SAME_CONDITIONS =
    " (the captures were not taken under the same conditions; nothing was compared)"

  /**
   * Returns one line per value of [config], each marked `(not default)` with its default and its
   * source when it is not the default, for example `config: position_tolerance 3px (not default:
   * 2px or 1dp; from file a.conf, line 2)`.
   */
  fun config(config: DiffConfig): String =
    config.entries().joinToString("\n", transform = ::describe)

  private fun describe(entry: DiffConfig.Entry): String =
    if (entry.isDefault) {
      "config: ${entry.key} ${entry.value}"
    } else {
      "config: ${entry.key} ${entry.value} (not default: ${entry.default}; from ${entry.source})"
    }

  /**
   * The content descriptions of the nodes of each screen, from the description findings of one
   * state, matched or not, so that an image can be named by the description of its node.
   */
  private class Descriptions(findings: List<Finding> = emptyList()) {
    val legacy = HashMap<NodeId, String>()
    val migrated = HashMap<NodeId, String>()

    init {
      for (finding in findings) {
        val l = finding.legacy
        val m = finding.migrated
        if (l is ContentDescriptionAspect) legacy[l.nodeId] = l.description
        if (m is ContentDescriptionAspect) migrated[m.nodeId] = m.description
      }
    }
  }

  /**
   * Appends [finding] after [prefix] when it is not matched or has an unobservable check. A finding
   * that differs in its style only (its behavior and component checks matched) goes to [style]
   * instead, with its style verdict, when [style] is given: reports list such findings at their end
   * ([appendStyleDetails]).
   */
  private fun StringBuilder.appendFinding(
    prefix: String,
    finding: Finding,
    descriptions: Descriptions = Descriptions(),
    style: StringBuilder? = null,
  ) {
    val allObservable = finding.checks.none { it.verdict == Verdict.UNOBSERVABLE }
    if (finding.verdict == Verdict.MATCHED && allObservable) return
    if (hide && ungraded(finding)) return
    if (style != null && finding.differsOnlyIn(Category.STYLE)) {
      style.appendFindingLine(prefix, finding, finding.verdict(Category.STYLE), descriptions)
      return
    }
    appendFindingLine(prefix, finding, finding.verdict, descriptions)
  }

  private fun StringBuilder.appendFindingLine(
    prefix: String,
    finding: Finding,
    verdict: Verdict,
    descriptions: Descriptions,
  ) {
    val checks =
      finding.checks
        .filter { it.verdict != Verdict.MATCHED }
        .joinToString("; ") { c ->
          describe(c) + if (c.verdict != verdict) " (${c.verdict})" else ""
        }
    appendLine("$prefix$verdict ${where(finding, descriptions)}: $checks")
  }

  private fun where(finding: Finding, descriptions: Descriptions = Descriptions()): String {
    val legacy = finding.legacy
    val migrated = finding.migrated
    return when {
      legacy != null && migrated != null ->
        "$leftLabel ${name(legacy, descriptions.legacy)} / " +
          "$rightLabel ${name(migrated, descriptions.migrated)}"
      legacy != null -> "$leftLabel ${name(legacy, descriptions.legacy)}"
      migrated != null -> "$rightLabel ${name(migrated, descriptions.migrated)}"
      else -> error("A Finding must name at least one aspect")
    }
  }

  /**
   * Names [aspect] by its provenance and, for an image, by what [image] adds, with the
   * [descriptions] of the nodes of its screen.
   */
  private fun name(aspect: Aspect, descriptions: Map<NodeId, String> = emptyMap()): String =
    when (aspect) {
      is FocusStop -> "${aspect.provenance} [${aspect.root.provenance}]"
      is ImageAspect -> "${aspect.provenance} (${image(aspect, descriptions[aspect.nodeId])})"
      is DrawableAspect -> "${aspect.provenance} (${drawable(aspect, descriptions[aspect.nodeId])})"
      is SemanticsAspect -> "${aspect.provenance} (${semantics(aspect)})"
      else -> aspect.provenance
    }

  private fun semantics(aspect: SemanticsAspect): String = buildString {
    append("semantics")
    if (aspect.role != null) append(" ${aspect.role}")
    if (aspect.stateDescription != null) append(" state=\"${aspect.stateDescription}\"")
    if (aspect.selected != null) append(" selected=${aspect.selected}")
    if (aspect.actions.isNotEmpty()) append(" ${aspect.actions}")
    if (aspect.customActions.isNotEmpty()) append(" custom=${aspect.customActions}")
    if (aspect.isClearingSemantics) append(" clears")
  }

  /**
   * Describes [drawable] so that a person can find it: its bounds and the content [description] of
   * its node if one was captured, as [image] does for an image.
   */
  private fun drawable(drawable: DrawableAspect, description: String?): String = buildString {
    val bounds = drawable.bounds
    append("drawable at [${bounds.left}, ${bounds.top}, ${bounds.right}, ${bounds.bottom}]")
    if (description != null) append("; description \"$description\"")
  }

  /**
   * Describes [image] so that a person can find it: its bounds (left, top, right, bottom), its
   * source when capture knows it, and the content [description] of its node if one was captured,
   * for example `image at [10.0, 20.0, 58.0, 68.0]; source matches @drawable/ic_star; description
   * "Favorite"`. The provenance next to it names the View id, if any.
   */
  private fun image(image: ImageAspect, description: String?): String = buildString {
    val bounds = image.bounds
    append("image at [${bounds.left}, ${bounds.top}, ${bounds.right}, ${bounds.bottom}]")
    if (image.source != null) append("; source ${image.source}")
    if (description != null) append("; description \"$description\"")
  }

  /**
   * Returns the compact summary of [report] that [EquivalenceMatcher.summary] prints before the
   * full report, for a reader whose view of the output is short, such as a coding agent whose tool
   * output is cut at a few thousand characters:
   * - a header line, then the developer verdict line `developer verdict: ...` with the behavior,
   *   component, migration gate, and overall verdicts (it does not start with `diff:`, so tools
   *   that read the last `diff:` line of the output still read the line at the end of the full
   *   report);
   * - the behavior findings, then the component findings (including strict-mode accessibility and
   *   test-selector checks), then the migration gate failures, each [Verdict.UNMATCHED] before
   *   [Verdict.UNVERIFIED], every distinct line once: a finding that repeats under several
   *   profiles, traces, and steps is one line, followed by the profiles and the places (screen,
   *   trace initial screen, trace step) where it occurs. A finding is described by its deciding
   *   non-style checks (behavior, component, and, in strict mode, accessibility and test
   *   selectors). Lines are added while they fit in [limit] characters; then one line counts the
   *   lines left out and names where to read them, [reportFile] or else the full report below;
   * - one line that counts the style findings (findings whose behavior and component checks all
   *   matched), which do not decide the verdict;
   * - an end line.
   *
   * Report-only findings and held captures, which decide nothing, are left out.
   */
  fun compact(
    report: EquivalenceReport,
    reportFile: String? = null,
    limit: Int = COMPACT_LIMIT,
  ): String =
    withSideLabels(isComposeToCompose(report)) {
      hidingUngraded(report.config) { compactText(report, reportFile, limit) }
    }

  private fun compactText(report: EquivalenceReport, reportFile: String?, limit: Int): String {
    val collector = CompactCollector()
    val profiles = LinkedHashSet<String>()
    for (profile in report.screens.reports.keys) profiles += profile.name
    for (profile in report.gates.keys) profiles += profile.name
    for (profile in report.traces.keys) profiles += profile.name
    for ((profile, screen) in report.screens.reports) {
      collector.diff(screen, profile.name, SCREEN_PLACE)
    }
    for ((profile, gate) in report.gates) collector.gate(gate, profile.name, SCREEN_PLACE)
    for ((profile, suite) in report.traces) collector.suite(suite, profile.name)
    for (check in report.screens.checks + report.checks) {
      if (check.verdict == Verdict.MATCHED) continue
      collector.add(check.category, check.verdict, describe(check), null, COMPARISON_PLACE)
    }
    return buildString {
      appendLine(COMPACT_HEADER)
      append("developer verdict: ${report.verdict}")
      append(" (behavior: ${report.verdict(Category.BEHAVIOR)}")
      append("; component: ${report.verdict(Category.COMPONENT)}")
      append(strictSuffix(report.config, report::verdict))
      append("; migration gate: ${gateVerdict(report.gateVerdict)}")
      appendLine("; overall: ${report.overall})")
      val groups = collector.sortedGroups()
      var used = 0
      var shown = 0
      var kind: CompactKind? = null
      for (group in groups) {
        val heading =
          if (group.kind != kind)
            "${group.kind.label} (${groups.count { it.kind == group.kind }}):\n"
          else ""
        val line = group.line(profiles)
        if (used + heading.length + line.length > limit) break
        append(heading)
        append(line)
        used += heading.length + line.length
        kind = group.kind
        shown++
      }
      if (groups.isEmpty()) appendLine("no behavior, component, or migration gate findings")
      if (shown < groups.size) {
        val where = reportFile ?: "the full report below"
        appendLine("(${groups.size - shown} more lines not shown; see $where)")
      }
      if (!hide) {
        val findings = plural(collector.styleLines.size, "distinct finding")
        val places = plural(collector.styleCount, "place")
        val lookNote =
          if (collector.styleLines.isNotEmpty()) {
            "; look at them once behavior and component are MATCHED"
          } else {
            ""
          }
        appendLine("style: ${report.styleVerdict} (does not decide): $findings in $places$lookNote")
      }
      for (note in vacuousStrictChannelNotes(report)) appendLine("note: $note")
      // Coverage decides nothing, but a partial exploration must not read as a full one.
      for ((profile, coverage) in report.coverage) {
        for (note in coverage.notes) appendLine("coverage note (${profile.name}): $note")
      }
      append(COMPACT_FOOTER)
    }
  }

  /**
   * Notes for strict channels that compared 0 items in [report] (for example `held=strict` when no
   * trace held a gesture), so a reviewer can tell a vacuous strict check from an exercised one.
   * Channels that already failed (for example `UNVERIFIED` because capture data was missing) are
   * not flagged as vacuous.
   */
  private fun vacuousStrictChannelNotes(report: EquivalenceReport): List<String> {
    val notes = ArrayList<String>()
    if (report.config.held == DiffConfig.Mode.STRICT) {
      var heldCount = 0
      var heldFailed = false
      for (suite in report.traces.values) {
        for (trace in suite.reports) {
          for (step in trace.steps) {
            if (step.heldReport != null) heldCount++
            if (
              step.checks.any {
                it.dimension == TraceDiff.HELD_SCREEN && it.verdict != Verdict.MATCHED
              }
            ) {
              heldFailed = true
            }
          }
        }
      }
      if (heldCount == 0 && !heldFailed) notes += "held (strict) compared 0 held screens"
    }
    if (report.config.frames == DiffConfig.Mode.STRICT) {
      var frameCount = 0
      for ((profile, steps) in report.motion) {
        val unrunAt =
          report.traces[profile]?.reports.orEmpty().associate { trace ->
            trace.name to trace.steps.firstNotNullOfOrNull { it.afterUnrunStep }
          }
        for (step in steps) {
          val unrun = unrunAt[step.trace]
          if (unrun != null && step.step >= unrun) continue
          frameCount += step.frames.size
        }
      }
      if (frameCount == 0) notes += "frames (strict) compared 0 frames"
    }
    if (report.config.accessibility == DiffConfig.Mode.STRICT) {
      var a11yCount = 0
      var a11yFailed = report.verdict(Category.ACCESSIBILITY) != Verdict.MATCHED
      for (screen in report.screens.reports.values) {
        a11yCount += screen.accessibility.size + screen.probedAccessibility.size
        if (
          screen.screenChecks.any {
            it.category == Category.ACCESSIBILITY && it.verdict != Verdict.MATCHED
          }
        ) {
          a11yFailed = true
        }
      }
      for (suite in report.traces.values) {
        for (trace in suite.reports) {
          a11yCount +=
            trace.initialReport.accessibility.size + trace.initialReport.probedAccessibility.size
          if (
            trace.initialReport.screenChecks.any {
              it.category == Category.ACCESSIBILITY && it.verdict != Verdict.MATCHED
            }
          ) {
            a11yFailed = true
          }
          for (step in trace.steps) {
            val h = step.heldReport
            if (h != null) {
              a11yCount += h.accessibility.size + h.probedAccessibility.size
              if (
                h.screenChecks.any {
                  it.category == Category.ACCESSIBILITY && it.verdict != Verdict.MATCHED
                }
              ) {
                a11yFailed = true
              }
            }
            val s = step.settledReport ?: continue
            a11yCount += s.accessibility.size + s.probedAccessibility.size
            if (
              s.screenChecks.any {
                it.category == Category.ACCESSIBILITY && it.verdict != Verdict.MATCHED
              }
            ) {
              a11yFailed = true
            }
          }
        }
      }
      if (a11yCount == 0 && !a11yFailed) notes += "accessibility (strict) compared 0 stops"
    }
    if (report.config.testSelectors == DiffConfig.Mode.STRICT) {
      var selectorCount = 0
      var selectorFailed = report.verdict(Category.TEST_SELECTOR) != Verdict.MATCHED
      for (screen in report.screens.reports.values) {
        selectorCount += screen.selectors.size
        if (
          screen.screenChecks.any {
            it.category == Category.TEST_SELECTOR && it.verdict != Verdict.MATCHED
          }
        ) {
          selectorFailed = true
        }
      }
      for (suite in report.traces.values) {
        for (trace in suite.reports) {
          selectorCount += trace.initialReport.selectors.size
          if (
            trace.initialReport.screenChecks.any {
              it.category == Category.TEST_SELECTOR && it.verdict != Verdict.MATCHED
            }
          ) {
            selectorFailed = true
          }
          for (step in trace.steps) {
            val h = step.heldReport
            if (h != null) {
              selectorCount += h.selectors.size
              if (
                h.screenChecks.any {
                  it.category == Category.TEST_SELECTOR && it.verdict != Verdict.MATCHED
                }
              ) {
                selectorFailed = true
              }
            }
            val s = step.settledReport ?: continue
            selectorCount += s.selectors.size
            if (
              s.screenChecks.any {
                it.category == Category.TEST_SELECTOR && it.verdict != Verdict.MATCHED
              }
            ) {
              selectorFailed = true
            }
          }
        }
      }
      if (selectorCount == 0 && !selectorFailed) {
        notes += "test selectors (strict) compared 0 selectors"
      }
    }
    return notes
  }

  /** The size that [compact] keeps its finding lines under, in characters. */
  const val COMPACT_LIMIT = 6000

  /** The first line of [compact]. */
  const val COMPACT_HEADER = "==== summary (read this first; the full report follows) ===="

  /** The last line of [compact]. */
  const val COMPACT_FOOTER = "==== end of summary ===="

  /** The longest line [compact] writes about one finding, in characters, before it cuts it. */
  private const val COMPACT_LINE_LIMIT = 600

  /** At most this many places are named on a line of [compact]; the rest are counted. */
  private const val COMPACT_PLACES = 3

  private const val SCREEN_PLACE = "screen"

  private const val COMPARISON_PLACE = "comparison"

  /** `<n> <word>`, with an `s` after [word] unless [n] is 1. */
  private fun plural(n: Int, word: String): String = if (n == 1) "1 $word" else "$n ${word}s"

  /** What a line of [compact] is about, in the order the summary lists them. */
  private enum class CompactKind(val label: String) {
    BEHAVIOR("behavior"),
    COMPONENT("component"),
    ACCESSIBILITY("accessibility"),
    TEST_SELECTOR("test selector"),
    GATE("migration gate"),
  }

  /** One distinct line of [compact], with the profiles and places where it occurs. */
  private class CompactGroup(
    val kind: CompactKind,
    val verdict: Verdict,
    val text: String,
    val order: Int,
  ) {
    val profiles = LinkedHashSet<String>()
    val places = LinkedHashSet<String>()

    fun line(allProfiles: Set<String>): String = buildString {
      val verdictLabel = if (kind == CompactKind.GATE) gateVerdict(verdict) else verdict.name
      append("- $verdictLabel $text")
      if (length > COMPACT_LINE_LIMIT) {
        // Never cut a surrogate pair in half.
        val cut =
          if (this[COMPACT_LINE_LIMIT - 1].isHighSurrogate()) COMPACT_LINE_LIMIT - 1
          else COMPACT_LINE_LIMIT
        setLength(cut)
        append("...")
      }
      if (profiles.isNotEmpty()) {
        val listed =
          if (allProfiles.size > 1 && profiles.containsAll(allProfiles)) "all profiles"
          else profiles.joinToString(", ")
        append(" [$listed]")
      }
      val extra = if (places.size > COMPACT_PLACES) ", +${places.size - COMPACT_PLACES}" else ""
      appendLine(" [${places.take(COMPACT_PLACES).joinToString(", ")}$extra]")
    }
  }

  /** Collects the distinct lines of [compact] from the parts of a [EquivalenceReport]. */
  private class CompactCollector {
    private val groups = LinkedHashMap<Triple<CompactKind, Verdict, String>, CompactGroup>()
    val styleLines = HashSet<String>()
    var styleCount = 0
      private set

    fun sortedGroups(): List<CompactGroup> =
      groups.values.sortedWith(
        compareBy<CompactGroup>(
          { it.kind.ordinal },
          { it.verdict != Verdict.UNMATCHED },
          { it.order },
        )
      )

    fun add(category: Category, verdict: Verdict, text: String, profile: String?, place: String) {
      // An unobservable check decides nothing (a screen left behind, legacy nondeterminism); the
      // full report lists it.
      if (verdict == Verdict.UNOBSERVABLE) return
      if (category == Category.STYLE) {
        styleLines += text
        styleCount++
        return
      }
      val kind =
        when (category) {
          Category.BEHAVIOR -> CompactKind.BEHAVIOR
          Category.ACCESSIBILITY -> CompactKind.ACCESSIBILITY
          Category.TEST_SELECTOR -> CompactKind.TEST_SELECTOR
          else -> CompactKind.COMPONENT
        }
      addGroup(kind, verdict, text, profile, place)
    }

    private fun addGroup(
      kind: CompactKind,
      verdict: Verdict,
      text: String,
      profile: String?,
      place: String,
    ) {
      val group =
        groups.getOrPut(Triple(kind, verdict, text)) {
          CompactGroup(kind, verdict, text, groups.size)
        }
      if (profile != null) group.profiles += profile
      group.places += place
    }

    /** The deciding findings and screen checks of one diff that are not matched. */
    fun diff(report: DiffReport, profile: String, place: String) {
      val descriptions = Descriptions(report.descriptions + report.findings)
      for (finding in report.findings + report.states + report.accessibility + report.selectors) {
        finding("", finding, descriptions, profile, place)
      }
      val probedDescriptions = Descriptions(report.probedDescriptions + report.probedFindings)
      for (finding in report.probedFindings + report.probedStates + report.probedAccessibility) {
        finding("probed: ", finding, probedDescriptions, profile, place)
      }
      for (check in report.screenChecks) {
        if (check.verdict == Verdict.MATCHED) continue
        add(check.category, check.verdict, "screen: ${describe(check)}", profile, place)
      }
    }

    private fun finding(
      prefix: String,
      finding: Finding,
      descriptions: Descriptions,
      profile: String,
      place: String,
    ) {
      if (finding.verdict == Verdict.MATCHED) return
      if (hide && ungraded(finding)) return
      if (finding.differsOnlyIn(Category.STYLE)) {
        val line = StringBuilder()
        line.appendFindingLine(prefix, finding, finding.verdict(Category.STYLE), descriptions)
        add(Category.STYLE, finding.verdict(Category.STYLE), line.toString(), profile, place)
        return
      }
      val verdict = Verdict.developer(finding::verdict)
      // A finding whose checks are all unobservable decides nothing; the full report lists it.
      if (verdict == Verdict.MATCHED) return
      val category =
        listOf(
            Category.BEHAVIOR,
            Category.COMPONENT,
            Category.ACCESSIBILITY,
            Category.TEST_SELECTOR,
          )
          .first { finding.verdict(it) != Verdict.MATCHED }
      val checks =
        finding.checks
          .filter {
            it.verdict != Verdict.MATCHED &&
              it.verdict != Verdict.UNOBSERVABLE &&
              it.category != Category.STYLE
          }
          .joinToString("; ") { c ->
            describe(c) + if (c.verdict != verdict) " (${c.verdict})" else ""
          }
      add(category, verdict, "$prefix${where(finding, descriptions)}: $checks", profile, place)
    }

    /**
     * The migration gate of one state, when it did not pass: one line with its checks that did not
     * pass and the Views that are not Compose, by id (bounds differ between profiles).
     */
    fun gate(report: GateReport, profile: String, place: String) {
      if (report.verdict == Verdict.MATCHED) return
      val checks = LinkedHashSet<String>()
      val ids = sortedSetOf<String>()
      var withoutId = false
      val pending = ArrayDeque<GateReport>()
      pending += report
      while (pending.isNotEmpty()) {
        val gate = pending.removeFirst()
        for (check in gate.checks) {
          if (check.verdict != Verdict.MATCHED) checks += gateCheck(check)
        }
        val roots = if (gate.windowsGated) gate.roots + gate.windows else gate.roots
        for (root in roots) {
          for (check in root.checks) {
            if (check.verdict != Verdict.MATCHED) checks += gateCheck(check)
          }
          for (view in root.violations) {
            val id = view.idName
            if (id == null) withoutId = true else ids += "@id/$id"
          }
        }
        gate.probed?.let { pending += it }
      }
      val text = buildString {
        append(checks.joinToString("; "))
        if (ids.isNotEmpty() || withoutId) {
          if (checks.isNotEmpty()) append("; ")
          append("not compose: ")
          append(ids.joinToString(", "))
          if (withoutId) {
            if (ids.isNotEmpty()) append(" and ")
            append("Views without id")
          }
        }
      }
      addGroup(CompactKind.GATE, report.verdict, text, profile, place)
    }

    /** The traces of one profile: why they stopped, their checks, states, and gates. */
    fun suite(report: TraceSuiteReport, profile: String) {
      for (check in report.unpaired) {
        val text =
          "${TraceDiff.TRACE_PAIR}: ${check.legacy ?: "(none)"} -> ${check.migrated ?: "(none)"}" +
            " (the trace ran on one side only; it was not compared)"
        add(check.category, check.verdict, text, profile, "traces")
      }
      for (trace in report.reports) {
        val stop = trace.stop
        if (stop != null) {
          val stopStep = trace.steps.lastOrNull()?.takeIf { it.index == stop.stepIndex }
          val text =
            when {
              stop.opening && stop.traceError ->
                "trace error while the screen opened: ${stop.reason}"
              stop.opening -> "stopped while the screen opened: ${stop.reason}"
              stop.traceError -> "trace error at step ${stop.stepIndex}: ${stop.reason}"
              else -> "stopped at step ${stop.stepIndex}: ${stop.reason}"
            }
          val verdict =
            if (stop.opening && !stop.traceError) Verdict.UNMATCHED
            else stopStep?.verdict?.takeIf { it != Verdict.MATCHED } ?: Verdict.UNVERIFIED
          add(Category.BEHAVIOR, verdict, text, profile, trace.name)
        }
        for (check in trace.traceChecks) {
          if (check.verdict == Verdict.MATCHED) continue
          add(check.category, check.verdict, "trace: ${describe(check)}", profile, trace.name)
        }
        val initial = "${trace.name} initial"
        trace.initialGate?.let { gate(it, profile, initial) }
        diff(trace.initialReport, profile, initial)
        for (check in trace.initialChecks) {
          if (check.verdict == Verdict.MATCHED) continue
          add(check.category, check.verdict, "fact: ${describe(check)}", profile, initial)
        }
        // After a step that the migrated app did not run, nothing of the step decides; one line
        // counts those steps, so that what they hide stays discoverable.
        val afterUnrun = trace.steps.filter { it.afterUnrunStep != null }
        val unrunAt = afterUnrun.firstOrNull()?.afterUnrunStep
        if (unrunAt != null) {
          val unmatched = afterUnrun.count {
            Verdict.developer(it::comparedVerdict) == Verdict.UNMATCHED
          }
          val text =
            "${plural(afterUnrun.size, "later step")} report-only after step $unrunAt${unrunSuffix()}, " +
              "$unmatched of them UNMATCHED"
          add(Category.BEHAVIOR, Verdict.UNVERIFIED, text, profile, trace.name)
        }
        for (step in trace.steps) {
          val place = "${trace.name} step ${step.index}"
          if (step.afterUnrunStep != null) continue
          for (check in step.checks) {
            if (check.verdict == Verdict.MATCHED) continue
            add(check.category, check.verdict, "step: ${describe(check)}", profile, place)
          }
          step.gate?.let { gate(it, profile, place) }
          step.settledReport?.let { diff(it, profile, place) }
        }
      }
    }
  }

  private fun describe(check: Check): String {
    if (check.legacy == null && check.migrated == null) return check.dimension
    val legacy =
      when {
        check.legacy != null -> check.legacy
        check.verdict == Verdict.UNOBSERVABLE -> "not observable"
        else -> "not reported"
      }
    val migrated =
      when {
        check.migrated != null -> check.migrated
        check.verdict == Verdict.UNOBSERVABLE -> "not observable"
        else -> "not reported"
      }
    return "${check.dimension} $legacy -> $migrated"
  }
}
