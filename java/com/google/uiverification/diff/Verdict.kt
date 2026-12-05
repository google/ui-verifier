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

import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.DrawableAspect

/** The outcome of comparing one dimension, one aspect, or one screen (overview.md P5). */
enum class Verdict {
  /** Both screens show it the same way, within the declared precision. */
  MATCHED,

  /** The screens show it differently, or only one screen shows it. */
  UNMATCHED,

  /**
   * At least one screen did not observe it, so the oracle cannot say whether it matches. It is
   * never reported as [MATCHED]: the oracle does not match what it did not check.
   */
  UNVERIFIED,

  /**
   * A dimension that the legacy aspect does not have by the design of its kind, such as the line
   * count of a label whose capture only knows where the label starts, or the style of a text that
   * mixes styles on either side (docs/diff.md, "Verdicts" and "Text with spans"). There is nothing
   * to compare, so the dimension is not compared; unlike [UNVERIFIED], it does not keep a finding
   * from matching, and reports always list it. Only checks have this verdict, never a finding or a
   * screen.
   */
  UNOBSERVABLE;

  companion object {
    /**
     * Combines several verdicts into one: [UNMATCHED] if any is, otherwise [UNVERIFIED] if any is,
     * otherwise [MATCHED]. [UNOBSERVABLE] verdicts are left out, except that verdicts that are all
     * [UNOBSERVABLE] give [UNVERIFIED], since nothing was compared. No verdicts give [MATCHED].
     */
    fun combine(verdicts: Iterable<Verdict>): Verdict {
      var result = MATCHED
      var compared = false
      var unobservable = false
      for (verdict in verdicts) {
        when (verdict) {
          UNMATCHED -> return UNMATCHED
          UNVERIFIED -> result = UNVERIFIED
          UNOBSERVABLE -> unobservable = true
          MATCHED -> {}
        }
        if (verdict != UNOBSERVABLE) compared = true
      }
      return if (unobservable && !compared) UNVERIFIED else result
    }

    /**
     * Combines the verdicts of the checks of one [Category]: as [combine], except that verdicts
     * that are all [UNOBSERVABLE], or no verdicts, give [MATCHED]. A category with nothing to
     * compare, such as the style of a finding whose capture declares every style dimension, has no
     * difference to report; the other categories decide whether anything was compared.
     */
    fun combineCategory(verdicts: Iterable<Verdict>): Verdict {
      var compared = false
      for (verdict in verdicts) {
        if (verdict != UNOBSERVABLE) compared = true
      }
      return if (compared) combine(verdicts) else MATCHED
    }

    /**
     * The verdict for the developer: [BEHAVIOR][Category.BEHAVIOR] and
     * [COMPONENT][Category.COMPONENT], plus [ACCESSIBILITY][Category.ACCESSIBILITY] and
     * [TEST_SELECTOR][Category.TEST_SELECTOR] (whose checks exist only in strict mode), from
     * [verdictOf]; style does not decide it (docs/diff.md, "Result categories").
     */
    fun developer(verdictOf: (Category) -> Verdict): Verdict =
      combine(
        listOf(
          verdictOf(Category.BEHAVIOR),
          verdictOf(Category.COMPONENT),
          verdictOf(Category.ACCESSIBILITY),
          verdictOf(Category.TEST_SELECTOR),
        )
      )
  }
}

/**
 * What a check is about, so that a report separates the differences a user meets from style
 * (docs/diff.md, "Result categories"). The category follows from the producer of the check and the
 * kind of aspect or fact it compares, never from a class name.
 */
enum class Category {
  /**
   * What the app does: the side effects and state probes of a trace, whether a step's target
   * resolved and the step ran, exceptions, and the alignment of traces and steps.
   */
  BEHAVIOR,

  /**
   * What the screen offers: whether an element is there (missing, unexpected), what a text says, an
   * image's identity, the toggle state, and checks about the screen as a whole, such as the probe
   * and the capture conditions.
   */
  COMPONENT,

  /**
   * How an element looks: positions, baselines, sizes, the line count, colors, font size, weight
   * and slant, and the style runs of text. Reported apart; it does not decide the developer
   * verdict.
   */
  STYLE,

  /**
   * Accessibility semantics and focus stops (docs/accessibility.md). Checks exist only in strict
   * mode, where they decide; report mode is report-only.
   */
  ACCESSIBILITY,

  /**
   * Test-selector parity (docs/accessibility.md). Checks exist only in strict mode, where they
   * decide; report mode is report-only.
   */
  TEST_SELECTOR,
}

/**
 * The comparison of one dimension of a finding, such as the first baseline of a text.
 *
 * @property dimension what was compared, for example `"first baseline"`, or why there is nothing to
 *   compare (see [Finding]).
 * @property legacy the value on the legacy screen, as text for reports, or `null` if the legacy
 *   screen does not report it.
 * @property migrated the value on the migrated screen, or `null` if it does not report it.
 * @property category what the check is about; [Category.COMPONENT] unless its producer says
 *   otherwise.
 */
data class Check(
  val dimension: String,
  val verdict: Verdict,
  val legacy: String?,
  val migrated: String?,
  val category: Category = Category.COMPONENT,
)

/**
 * One finding of a diff: a legacy aspect paired with a migrated one, or an aspect found on only one
 * screen, with the checks that decide its verdict.
 *
 * The verdict is the combination of the checks' verdicts ([Verdict.combine]), so a finding is
 * [Verdict.MATCHED] only if every dimension was compared and matched, or is [Verdict.UNOBSERVABLE].
 * Whoever builds a finding decides which dimensions must be compared for it to match; `TextDiff`,
 * for example, adds an [Verdict.UNVERIFIED] check when no vertical position was compared.
 *
 * This is not a data class on purpose: the generated `equals` would compare the aspects with their
 * generated `equals`, which includes [Aspect.provenance], a value no decision may depend on.
 *
 * @property legacy the aspect on the legacy screen, or `null` if the finding is about a migrated
 *   aspect alone.
 * @property migrated the aspect on the migrated screen, or `null` if the finding is about a legacy
 *   aspect alone.
 * @property checks the compared dimensions, never empty.
 */
class Finding(val legacy: Aspect?, val migrated: Aspect?, val checks: List<Check>) {
  init {
    require(legacy != null || migrated != null) { "A finding needs at least one aspect" }
    require(checks.isNotEmpty()) { "A finding needs at least one check" }
  }

  val verdict: Verdict = Verdict.combine(checks.map { it.verdict })

  /** The verdict of the checks of [category] ([Verdict.combineCategory]). */
  fun verdict(category: Category): Verdict =
    Verdict.combineCategory(checks.filter { it.category == category }.map { it.verdict })

  /** Whether the checks of [category] are the only ones that are not [Verdict.MATCHED]. */
  fun differsOnlyIn(category: Category): Boolean {
    for (other in Category.entries) {
      if (other != category && verdict(other) != Verdict.MATCHED) return false
    }
    return true
  }

  override fun toString(): String =
    "Finding($verdict, legacy=${legacy?.nodeId?.value}, migrated=${migrated?.nodeId?.value}, " +
      "$checks)"

  companion object {
    /** The dimension of a legacy aspect that has no counterpart on the migrated screen. */
    const val MISSING = "missing"

    /** The dimension of a migrated aspect that has no counterpart on the legacy screen. */
    const val UNEXPECTED = "unexpected"

    /** The legacy aspect has no counterpart on the migrated screen. */
    fun missing(legacy: Aspect) =
      Finding(legacy, null, listOf(Check(MISSING, Verdict.UNMATCHED, null, null)))

    /** The migrated aspect has no counterpart on the legacy screen. */
    fun unexpected(migrated: Aspect) =
      Finding(null, migrated, listOf(Check(UNEXPECTED, Verdict.UNMATCHED, null, null)))

    /**
     * An aspect that cannot be decided, for example because the other screen could not observe the
     * area it is in.
     *
     * @param reason why, for example `"the migrated screen could not observe this area"`.
     */
    fun unverified(legacy: Aspect?, migrated: Aspect?, reason: String) =
      Finding(legacy, migrated, listOf(Check(reason, Verdict.UNVERIFIED, null, null)))
  }
}

/** The tag of the values of a [DiffReport] that do not decide its verdict, in its texts. */
internal const val REPORT_ONLY = "report-only"

/**
 * The result of comparing a legacy capture with a migrated capture.
 *
 * @property findings one finding per aspect or pair of aspects of the screens as captured (state
 *   A), in the order the diff produced them.
 * @property probedFindings the same for the screens with the emptiness of their text fields flipped
 *   (state B, see `ProbedState`).
 * @property screenChecks checks about the screens as a whole rather than about an aspect, such as
 *   whether state B could be compared.
 * @property affordances the findings of the affordances of the screens as captured. They are
 *   report-only: neither [verdict] nor [count] reads them, because equivalent screens report
 *   different affordances (docs/limitation.md, "Affordances do not decide the verdict"). The toggle
 *   state of the elements that can be checked is compared apart, as findings (`ToggleDiff`). Empty
 *   when both captures assert a Compose-to-Compose comparison: the affordance findings are then in
 *   [findings], where they decide (docs/diff.md, "Compose-to-Compose comparisons").
 * @property probedAffordances the same for state B.
 * @property reportOnlyChecks checks about the screens as a whole that do not decide: neither
 *   [verdict] nor [count] reads them. The `windows` check compares how many windows each screen is
 *   made of; equivalent screens can differ there (docs/diff.md, "Windows").
 * @property config the tolerances the diff used, so that a reader can see every value that is not
 *   the default and where it came from ([DiffConfig.entries]).
 * @property unpairedDrawables the drawables of either screen as captured that no image of the other
 *   screen was paired with, for debugging only: a drawable makes no finding, and neither [verdict]
 *   nor [count] reads them (docs/diff.md, "Drawables").
 * @property probedUnpairedDrawables the same for state B.
 * @property descriptions the findings of the content descriptions of the screens as captured,
 *   paired or not. They are report-only: neither [verdict] nor [count] reads them, because the
 *   wording of a description is free per implementation and a dropped description would pass anyway
 *   (docs/diff.md, "Content descriptions"). Empty when both captures assert a Compose-to-Compose
 *   comparison, as [affordances] is.
 * @property probedDescriptions the same for state B.
 * @property entryCrossings the pairs of the screens as captured that one screen draws in a list
 *   entry and the other in another entry of the paired list, each a finding with an
 *   [Verdict.UNMATCHED] check `list entry`. They are report-only: neither [verdict] nor [count]
 *   reads them, because the entries of a list without declared items are its child nodes, which can
 *   split one entry into several (docs/diff.md, "Lists and their entries").
 * @property probedEntryCrossings the same for state B.
 * @property exclusions the declared excluded regions of the screens as captured, paired
 *   ([ExclusionPair]): those honored, whose skipped checks were left out of [findings], and those
 *   not honored, which the report lists as warnings. They decide nothing (docs/diff.md, "Declared
 *   exclusions").
 * @property probedExclusions the same for state B.
 * @property states the enabled and focused states of the actionable affordances of the screens as
 *   captured, paired by position (`AffordanceDiff.compareState`). Unlike [affordances], they decide
 *   [verdict] and are counted (docs/diff.md, "Enabled and focused state").
 * @property probedStates the same for state B.
 * @property accessibility the accessibility findings of state A when [DiffConfig.accessibility] is
 *   [DiffConfig.Mode.STRICT], where they decide [verdict] and are counted; empty otherwise.
 * @property probedAccessibility the same for state B.
 * @property accessibilityReportOnly the report-only accessibility findings of state A (all findings
 *   and touch-target notes in [DiffConfig.Mode.REPORT], and touch-target notes in
 *   [DiffConfig.Mode.STRICT]); neither [verdict] nor [count] reads them.
 * @property probedAccessibilityReportOnly the same for state B.
 * @property selectors the test-selector findings of state A when [DiffConfig.testSelectors] is
 *   [DiffConfig.Mode.STRICT], where they decide [verdict] and are counted; empty otherwise.
 * @property selectorsReportOnly the report-only test-selector findings of state A in
 *   [DiffConfig.Mode.REPORT]; neither [verdict] nor [count] reads them.
 * @property outOfScope the findings of the screens as captured that are unverified only and lie
 *   outside the migration's regions on both screens ([MigrationScope]). They are report-only:
 *   neither [verdict] nor [count] reads them, because the migration does not own what capture could
 *   not observe there (docs/diff.md, "Unobserved nodes outside the migration").
 * @property probedOutOfScope the same for state B.
 */
class DiffReport(
  val findings: List<Finding>,
  val probedFindings: List<Finding> = emptyList(),
  val screenChecks: List<Check> = emptyList(),
  val affordances: List<Finding> = emptyList(),
  val probedAffordances: List<Finding> = emptyList(),
  val config: DiffConfig = DiffConfig(),
  val unpairedDrawables: List<DrawableAspect> = emptyList(),
  val probedUnpairedDrawables: List<DrawableAspect> = emptyList(),
  val reportOnlyChecks: List<Check> = emptyList(),
  val descriptions: List<Finding> = emptyList(),
  val probedDescriptions: List<Finding> = emptyList(),
  val entryCrossings: List<Finding> = emptyList(),
  val probedEntryCrossings: List<Finding> = emptyList(),
  val exclusions: List<ExclusionPair> = emptyList(),
  val probedExclusions: List<ExclusionPair> = emptyList(),
  val states: List<Finding> = emptyList(),
  val probedStates: List<Finding> = emptyList(),
  val accessibility: List<Finding> = emptyList(),
  val probedAccessibility: List<Finding> = emptyList(),
  val accessibilityReportOnly: List<Finding> = emptyList(),
  val probedAccessibilityReportOnly: List<Finding> = emptyList(),
  val selectors: List<Finding> = emptyList(),
  val selectorsReportOnly: List<Finding> = emptyList(),
  val outOfScope: List<Finding> = emptyList(),
  val probedOutOfScope: List<Finding> = emptyList(),
) {

  /**
   * The verdict of the whole screen: [Verdict.UNMATCHED] if any deciding finding or screen check
   * ([findings], [probedFindings], [states], [probedStates], [accessibility],
   * [probedAccessibility], [selectors], and [screenChecks]) is, otherwise [Verdict.UNVERIFIED] if
   * any is. An unverified finding does not make the screens differ, but it does keep them from
   * matching. The report-only lists ([affordances], [probedAffordances], [unpairedDrawables],
   * [probedUnpairedDrawables], [reportOnlyChecks], [descriptions], [probedDescriptions],
   * [entryCrossings], [probedEntryCrossings], [exclusions], [probedExclusions],
   * [accessibilityReportOnly], [probedAccessibilityReportOnly], [selectorsReportOnly],
   * [outOfScope], and [probedOutOfScope]) are not part of it.
   */
  val verdict: Verdict =
    Verdict.combine(
      findings.map { it.verdict } +
        probedFindings.map { it.verdict } +
        states.map { it.verdict } +
        probedStates.map { it.verdict } +
        accessibility.map { it.verdict } +
        probedAccessibility.map { it.verdict } +
        selectors.map { it.verdict } +
        screenChecks.map { it.verdict }
    )

  /** The verdict of the checks of [category], over the same findings and checks as [verdict]. */
  fun verdict(category: Category): Verdict =
    Verdict.combineCategory(
      findings.map { it.verdict(category) } +
        probedFindings.map { it.verdict(category) } +
        states.map { it.verdict(category) } +
        probedStates.map { it.verdict(category) } +
        accessibility.map { it.verdict(category) } +
        probedAccessibility.map { it.verdict(category) } +
        selectors.map { it.verdict(category) } +
        screenChecks.filter { it.category == category }.map { it.verdict }
    )

  /**
   * The verdict for the developer: behavior and component, plus (in strict mode) accessibility and
   * test selectors, without style ([Verdict.developer]).
   */
  val developerVerdict: Verdict
    get() = Verdict.developer(::verdict)

  /**
   * Returns the number of findings, in both states, with [verdict]; affordances are not counted.
   */
  fun count(verdict: Verdict): Int =
    findings.count { it.verdict == verdict } +
      probedFindings.count { it.verdict == verdict } +
      states.count { it.verdict == verdict } +
      probedStates.count { it.verdict == verdict } +
      accessibility.count { it.verdict == verdict } +
      probedAccessibility.count { it.verdict == verdict } +
      selectors.count { it.verdict == verdict }

  /**
   * Returns the number of checks of findings, in both states, and of the screen, with [verdict].
   * Reports use it for [Verdict.UNOBSERVABLE], the verdict no finding has.
   */
  fun countChecks(verdict: Verdict): Int {
    var count = screenChecks.count { it.verdict == verdict }
    for (finding in
      findings +
        probedFindings +
        states +
        probedStates +
        accessibility +
        probedAccessibility +
        selectors) {
      count += finding.checks.count { it.verdict == verdict }
    }
    return count
  }

  override fun toString(): String {
    val sb =
      StringBuilder(
        "DiffReport($verdict, $findings, probed=$probedFindings, screen=$screenChecks, " +
          "$REPORT_ONLY affordances=$affordances, probed=$probedAffordances, " +
          "$REPORT_ONLY screen=$reportOnlyChecks, $REPORT_ONLY descriptions=$descriptions, " +
          "probed=$probedDescriptions, $REPORT_ONLY entry crossings=$entryCrossings, " +
          "probed=$probedEntryCrossings, "
      )
    if (accessibility.isNotEmpty()) {
      sb.append("accessibility=$accessibility, ")
    }
    if (probedAccessibility.isNotEmpty()) {
      sb.append("probed accessibility=$probedAccessibility, ")
    }
    if (accessibilityReportOnly.isNotEmpty()) {
      sb.append("$REPORT_ONLY accessibility=$accessibilityReportOnly, ")
    }
    if (probedAccessibilityReportOnly.isNotEmpty()) {
      sb.append("probed $REPORT_ONLY accessibility=$probedAccessibilityReportOnly, ")
    }
    if (selectors.isNotEmpty()) {
      sb.append("selectors=$selectors, ")
    }
    if (selectorsReportOnly.isNotEmpty()) {
      sb.append("$REPORT_ONLY selectors=$selectorsReportOnly, ")
    }
    if (outOfScope.isNotEmpty()) {
      sb.append("$REPORT_ONLY out of scope=$outOfScope, ")
    }
    if (probedOutOfScope.isNotEmpty()) {
      sb.append("probed out of scope=$probedOutOfScope, ")
    }
    sb.append("$config)")
    return sb.toString()
  }
}
