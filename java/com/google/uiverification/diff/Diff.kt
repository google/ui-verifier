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
import com.google.uiverification.aspect.CaptureNode
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.CaptureWindow
import com.google.uiverification.aspect.Comparison
import com.google.uiverification.aspect.ContentDescriptionAspect
import com.google.uiverification.aspect.DrawableAlternative
import com.google.uiverification.aspect.DrawableAspect
import com.google.uiverification.aspect.ExcludedRegionAspect
import com.google.uiverification.aspect.ImageAspect
import com.google.uiverification.aspect.InkAspect
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.NodeOrigin
import com.google.uiverification.aspect.ProbedState
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.ScreenState
import com.google.uiverification.aspect.SemanticsAspect
import com.google.uiverification.aspect.UnverifiedAspect
import java.util.Collections
import java.util.IdentityHashMap

/**
 * Compares the capture of a legacy screen with the capture of its migrated version.
 *
 * Aspects that show text, of any kind, are paired by [AspectMatcher] on their characters and
 * compared by [TextDiff]. Texts and images that repeat are paired within the rows they belong to
 * first ([AnchorScope], docs/diff.md, "Repeated content"), and a paired text or image that one
 * screen draws in a list and the other outside that list's partner is [Verdict.UNMATCHED] on
 * `list`, when every list that holds either has a partner, lists being paired by the texts and
 * images paired before ([CollectionPairing]); one that crosses a list entry is reported only, on
 * `list entry` ([DiffReport.entryCrossings], [CollectionCheck], docs/diff.md, "Lists and their
 * entries"). Two uniquely paired texts of two entries of a list, on either screen, that the screens
 * draw in the opposite order are [Verdict.UNMATCHED] on `list order` ([CollectionCheck.order],
 * docs/diff.md, "The order of list entries"). An aspect left unpaired is missing (legacy only) or
 * unexpected (migrated only), both [Verdict.UNMATCHED]. [ImageAspect]s are paired by fingerprint
 * and position ([AspectMatcher.matchSimilar]) and compared by [ImageDiff], by the same rules. An
 * image left unpaired is then paired with a [DrawableAspect] of the other screen, since a screen
 * may draw an image as something else, such as a background; a drawable makes no finding of its
 * own, and one left over is only listed ([DiffReport.unpairedDrawables], docs/diff.md,
 * "Drawables").
 *
 * [AffordanceAspect]s are paired on their actions and compared by [AffordanceDiff], by the same
 * rules, but their findings are report-only ([DiffReport.affordances]): they never decide the
 * verdict, because equivalent View and Compose screens report different affordances for the same
 * behavior (docs/limitation.md, "Affordances do not decide the verdict"). One affordance check
 * decides: the affordances that can be checked are paired again by their position alone and their
 * toggle states compared by [ToggleDiff], as findings of the screen; a legacy checkable left
 * without a partner is missing, or unverified where the migrated screen draws and takes a click
 * (docs/diff.md, "Toggle state").
 *
 * [ContentDescriptionAspect]s are paired by their characters and then by the overlap of their
 * nodes, never with drawn text, and compared by [ContentDescriptionDiff]. Their findings are
 * report-only ([DiffReport.descriptions]), as affordances are: the wording of a description is free
 * per implementation, and a description dropped on one screen would pass anyway (docs/diff.md,
 * "Content descriptions").
 *
 * **Compose-to-Compose comparisons.** When both captures assert [Comparison.COMPOSE_TO_COMPOSE] (
 * [CaptureResult.comparison], checked as the screen check [COMPARISON]), the affordance, content
 * description, and drawable findings decide instead, as findings of the screen: the same components
 * are on both sides, so they cannot differ for the reasons above (docs/diff.md, "Compose-to-Compose
 * comparisons"). On hybrid View + Compose screens, those Compose-to-Compose deciding rules are
 * scoped to non-View aspects ([NodeOrigin.COMPOSE] or unrecorded origin): aspects originating from
 * View nodes ([NodeOrigin.VIEW], [NodeOrigin.EMBEDDED_VIEW], [NodeOrigin.HOST]) keep migration
 * report-only rules for affordances, descriptions, and drawables, while core aspects (text, images,
 * toggles, enabled/focused states) still decide on both toolkits. The captures then also hold the
 * Compose semantics of their nodes ([SemanticsAspect]), which [SemanticsDiff] compares, and which
 * decide too.
 *
 * **Accessibility.** Focus stops built from accessibility snapshots are compared by
 * [AccessibilityDiff], when enabled ([DiffConfig.accessibility]). In strict mode they decide the
 * developer verdict ([Category.ACCESSIBILITY]); in report mode they are report-only.
 *
 * **Test selectors.** Test selectors are compared by [SelectorDiff], when enabled (
 * [DiffConfig.testSelectors]). In strict mode they decide the developer verdict (
 * [Category.TEST_SELECTOR]); in report mode they are report-only.
 *
 * An [UnverifiedAspect] marks a node that capture could not observe. It is reported as
 * [Verdict.UNVERIFIED], and so is every text or image of the other screen left unpaired whose
 * bounds overlap it: that node may be its counterpart (docs/diff.md, "Unobserved nodes"). An
 * [UnverifiedAspect.unobservable] one, an image whose pixels capture could not separate, is paired
 * instead with the image of the other screen that overlaps it most, or else with the drawable that
 * overlaps it most among those drawn by a node with no other node over the image (not a window's
 * root or a background behind other content): the finding checks that an image is drawn there (
 * [IMAGE_DRAWN]) and lists the pixels as [Verdict.UNOBSERVABLE]; without such a pair it is missing
 * or unexpected. Affordances come from the accessibility node, which is observed whatever happens
 * to the text, so an unobserved text does not make them unverified.
 *
 * A capture with an aspect kind that the diff cannot compare is rejected rather than ignored, since
 * ignoring it would report the screens as matched without checking it (overview.md P5).
 *
 * **Capture conditions.** Positions and font sizes are in pixels, which are comparable only between
 * captures taken at the same display density, and the same code draws another screen under another
 * screen size, font scale, layout direction, or night mode, and places a dialog elsewhere when
 * windows are not placed as on a device. The conditions are compared first, as the screen checks
 * [CONDITIONS] ([DENSITY] and the others). When any differs, nothing else is compared: the
 * differing checks are [Verdict.UNVERIFIED], the others matched, and the report has no findings, so
 * the screens can neither match nor differ (overview.md R2): the captures were not taken under the
 * same conditions, which is an error of the harness, not a verdict about the migration. Pairing
 * aspects, finding the aspects next to an unobserved node, and every position check all read
 * pixels, and converting them to dp would round them differently on each side; the screens must be
 * captured again under the same conditions (docs/diff.md, "Capture conditions").
 *
 * **Probed state.** Each capture should hold the screen with the emptiness of its text fields
 * flipped ([CaptureResult.probed], state B), because one state cannot show that a hint or a
 * placeholder disappears when its field gets text. State A is compared with state A, and state B
 * with state B, by the same rules (except that [SelectorDiff] and the report-only [WINDOWS] check
 * run on state A only); the screens are never touched. State B is compared only when it can be
 * trusted, and otherwise reported as one [Verdict.UNVERIFIED] screen check, so the screens cannot
 * match (docs/diff.md, "Probed state"):
 * - A capture without a probed state may have fields whose behavior was not observed.
 * - A probed state with [ProbedState.unverified] set did not settle or had a field reject its
 *   probe.
 *
 * The numbers of probed fields are compared as a screen check: a field that one screen probes and
 * the other does not is a field the user can type into on one screen only, and is
 * [Verdict.UNMATCHED]. When neither screen has a field, the probe changes nothing, and state B is
 * not compared again. Whether each screen was set back to state A after its probe is a third screen
 * check ([PROBE_RESTORED]), [Verdict.UNVERIFIED] when either was not.
 *
 * **Windows.** A capture holds every window of its screen in screen pixels, and the aspects of the
 * two screens are compared as the union of their windows: nothing pairs by window, since the same
 * content is a window on one toolkit and inline on the other (docs/diff.md, "Windows"). The numbers
 * of windows, with their types and dim amounts, are compared as the report-only check [WINDOWS] (
 * [DiffReport.reportOnlyChecks]), which never decides.
 *
 * **Declared exclusions.** The [ExcludedRegionAspect]s of the two screens are paired by overlap,
 * and a pair leaves out of the findings inside it the checks of the categories both regions skip (
 * [ExclusionDiff]); a region without a partner is not honored and is compared as usual. The
 * rectangles of two paired regions are compared too, unless both skip `Skip.FRAME`. Every region is
 * listed ([DiffReport.exclusions]) and none decides by itself (docs/diff.md, "Declared
 * exclusions"). In strict mode ([diff], [STRICT_MODE]) no region is honored: each is listed as
 * ignored (docs/diff.md, "Strict mode").
 *
 * **Configuration.** Tolerances come from the [DiffConfig] passed to [diff], by default the
 * measured defaults, resolved once for the captures' density ([DiffConfig.at]), and the report
 * records the configuration ([DiffReport.config], docs/config.md).
 */
object Diff {

  /** The screen check of whether state B could be compared. */
  const val PROBED_STATE = "probed state"

  /** The screen check of the number of probed text fields. */
  const val PROBED_FIELDS = "probed fields"

  /**
   * The screen check of whether each screen was set back to state A after its probe. It is
   * [Verdict.UNVERIFIED] when either was not: that screen was left changed, and whatever is done
   * with it next, such as an interaction trace, starts from a state nobody captured.
   */
  const val PROBE_RESTORED = "probe restored"

  /**
   * The check of a finding that pairs an image whose pixels are unobservable (
   * [UnverifiedAspect.unobservable]) with an image or drawable of the other screen: an image is
   * drawn there on both screens.
   */
  const val IMAGE_DRAWN = "image drawn"

  /** The screen check of whether both screens were captured at the same display density. */
  const val DENSITY = "display density"

  /** The screen check of the screen width, in dp. */
  const val SCREEN_WIDTH = "screen width"

  /** The screen check of the screen height, in dp. */
  const val SCREEN_HEIGHT = "screen height"

  /** The screen check of the font scale. */
  const val FONT_SCALE = "font scale"

  /** The screen check of the layout direction. */
  const val LAYOUT_DIRECTION = "layout direction"

  /** The screen check of night mode. */
  const val NIGHT_MODE = "night mode"

  /** The screen check of whether windows were placed as on a device. */
  const val WINDOW_PLACEMENT = "window placement"

  /**
   * The screen check of strict mode: both captures were taken in strict mode or neither was, and
   * both were when the diff runs in strict mode.
   */
  const val STRICT_MODE = "strict mode"

  /** The screen check of the time zone ([CaptureConditions.timeZone]). */
  const val TIME_ZONE = "time zone"

  /** The screen check of the locales ([CaptureConditions.locales]). */
  const val LOCALES = "locales"

  /**
   * The screen check of what the captures assert about their comparison ([CaptureResult.comparison]
   * ), present only when either asserts one, after [CONDITIONS]: both must assert the same, or it
   * is [Verdict.UNVERIFIED] and nothing is compared, as for a condition (docs/diff.md,
   * "Compose-to-Compose comparisons").
   */
  const val COMPARISON = "comparison"

  /**
   * The screen checks of the conditions both captures must share for anything to be compared, in
   * report order. A report with one of them [Verdict.UNVERIFIED] has no findings.
   */
  val CONDITIONS: List<String> =
    listOf(
      DENSITY,
      SCREEN_WIDTH,
      SCREEN_HEIGHT,
      FONT_SCALE,
      LAYOUT_DIRECTION,
      NIGHT_MODE,
      WINDOW_PLACEMENT,
      STRICT_MODE,
      TIME_ZONE,
      LOCALES,
    )

  /** The report-only check of the number of windows of each screen. */
  const val WINDOWS = "windows"

  /**
   * The report-only check of an opaque background painted over a migrated root whose legacy root
   * was transparent (had no opaque fill covering it). Emitted in [DiffReport.reportOnlyChecks] so
   * idiomatic Compose `Scaffold`/`Surface(fillMaxSize)` migrations do not cause false alarms
   * (overview.md R5).
   */
  const val ROOT_BACKGROUND = "root background"

  /**
   * The report-only check of a migrated root whose measured height diverges significantly from its
   * legacy counterpart (for example `Modifier.fillMaxSize()` expanding to fill a
   * `MeasureSpec.AT_MOST` host instead of wrapping content). Emitted in
   * [DiffReport.reportOnlyChecks] so normal `wrap_content` vs `ComposeView` `MATCH_PARENT` screens
   * do not cause false alarms.
   */
  const val ROOT_HEIGHT = "root height"

  /**
   * The report-only check of a non-editable scrollable affordance introduced under a migrated root
   * whose legacy counterpart had no scrollable affordance (for example `Modifier.verticalScroll` or
   * `LazyColumn`). Emitted in [DiffReport.reportOnlyChecks] (consistent with
   * `docs/limitation.md#affordances-do-not-decide-the-verdict`).
   */
  const val ROOT_SCROLL = "root scroll"

  /**
   * Compares [legacy] with [migrated].
   *
   * @param strict ignore every declared exclusion (strict mode, for automated grading where markers
   *   must not count): no region is honored or has its frame compared, each is listed as ignored,
   *   and both captures must have been taken in strict mode, or [STRICT_MODE] is
   *   [Verdict.UNVERIFIED] and nothing is compared. Two strict captures are compared in strict mode
   *   whatever this says.
   * @param migrationLeft the screens show no migrated root, although the trace they belong to
   *   opened on screens that did (a step that navigated away): nothing on them belongs to the
   *   migration, and unverified findings are report-only ([MigrationScope]).
   */
  fun diff(
    legacy: CaptureResult,
    migrated: CaptureResult,
    config: DiffConfig = DiffConfig(),
    strict: Boolean = false,
    migrationLeft: Boolean = false,
  ): DiffReport {
    val screenChecks = ArrayList(compareConditions(legacy, migrated, strict))
    if (screenChecks.any { it.verdict != Verdict.MATCHED }) {
      return DiffReport(emptyList(), emptyList(), screenChecks, config = config)
    }
    val ignore = legacy.conditions.strict
    val tolerances = config.at(legacy.density)
    val drawables = ArrayList<DrawableAspect>()
    val entryCrossings = ArrayList<Finding>()
    val outOfScope = ArrayList<Finding>()
    val reportOnlyChecks =
      mutableListOf(compareWindows(legacy.state.windows, migrated.state.windows))
    if (!migrationLeft) {
      reportOnlyChecks += compareRootHeights(legacy.state, migrated.state, legacy.density)
    }
    val exclusions = ExclusionDiff.pair(legacy.state, migrated.state, ignore)
    // The screen check of the comparison has matched, so both captures assert the same.
    val composeToCompose = legacy.comparison == Comparison.COMPOSE_TO_COMPOSE
    val semantics = compareSemantics(legacy.state, migrated.state, exclusions, composeToCompose)
    val findings =
      compare(
        legacy.state,
        migrated.state,
        tolerances,
        drawables,
        entryCrossings,
        exclusions,
        outOfScope,
        migrationLeft,
        composeToCompose,
        reportOnlyChecks,
      ) + semantics.deciding
    val affordances = semantics.affordances
    val states = compareStates(legacy.state, migrated.state, exclusions)
    val descriptions = semantics.descriptions

    val accessibility: List<Finding>
    val accessibilityReportOnly: List<Finding>
    // The test selector diff also reads the stops that the accessibility diff pairs by name, so
    // the stops are compared when either check is on.
    val a11y =
      if (
        config.accessibility != DiffConfig.Mode.OFF || config.testSelectors != DiffConfig.Mode.OFF
      ) {
        AccessibilityDiff.compare(
          legacy.state,
          migrated.state,
          legacy.conditions.locales,
          migrated.conditions.locales,
          legacy.density,
        )
      } else {
        null
      }
    val a11yPairs = a11y?.pairs.orEmpty()
    if (a11y != null && config.accessibility != DiffConfig.Mode.OFF) {
      val r = a11y
      val f = ExclusionDiff.apply(legacy.state, migrated.state, exclusions, r.findings)
      val n = ExclusionDiff.apply(legacy.state, migrated.state, exclusions, r.notes)
      if (config.accessibility == DiffConfig.Mode.STRICT) {
        accessibility = f
        accessibilityReportOnly = n
        screenChecks += r.screenChecks
      } else {
        accessibility = emptyList()
        accessibilityReportOnly = f + n
        reportOnlyChecks += r.screenChecks
      }
    } else {
      accessibility = emptyList()
      accessibilityReportOnly = emptyList()
    }

    val selectors: List<Finding>
    val selectorsReportOnly: List<Finding>
    if (config.testSelectors != DiffConfig.Mode.OFF) {
      val selResult = SelectorDiff.compare(legacy.state, migrated.state, config, a11yPairs)
      val selFindings =
        ExclusionDiff.apply(legacy.state, migrated.state, exclusions, selResult.findings)
      if (config.testSelectors == DiffConfig.Mode.STRICT) {
        selectors = selFindings
        selectorsReportOnly = emptyList()
        screenChecks += selResult.screenChecks
      } else {
        selectors = emptyList()
        selectorsReportOnly = selFindings
        reportOnlyChecks += selResult.screenChecks
      }
    } else {
      selectors = emptyList()
      selectorsReportOnly = emptyList()
    }

    val l = legacy.probed
    val m = migrated.probed
    if (l == null || m == null || l.unverified != null || m.unverified != null) {
      screenChecks += Check(PROBED_STATE, Verdict.UNVERIFIED, describe(l), describe(m))
      if (l != null && m != null) screenChecks += restored(l, m)
      return DiffReport(
        findings,
        emptyList(),
        screenChecks,
        affordances = affordances,
        config = config,
        unpairedDrawables = drawables,
        reportOnlyChecks = reportOnlyChecks,
        descriptions = descriptions,
        entryCrossings = entryCrossings,
        states = states,
        exclusions = exclusions,
        accessibility = accessibility,
        accessibilityReportOnly = accessibilityReportOnly,
        selectors = selectors,
        selectorsReportOnly = selectorsReportOnly,
        outOfScope = outOfScope,
      )
    }
    val sameFields = l.fields.size == m.fields.size
    screenChecks +=
      Check(
        PROBED_FIELDS,
        if (sameFields) Verdict.MATCHED else Verdict.UNMATCHED,
        l.fields.size.toString(),
        m.fields.size.toString(),
      )
    screenChecks += restored(l, m)
    val probedDrawables = ArrayList<DrawableAspect>()
    val probedEntryCrossings = ArrayList<Finding>()
    val probedOutOfScope = ArrayList<Finding>()
    // State B has findings only when either screen has a field to probe.
    val hasProbed = l.fields.isNotEmpty() || m.fields.isNotEmpty()
    val probedExclusions =
      if (hasProbed) ExclusionDiff.pair(l.state, m.state, ignore) else emptyList()
    val probedSemantics =
      if (hasProbed) {
        compareSemantics(l.state, m.state, probedExclusions, composeToCompose)
      } else {
        null
      }
    val probed =
      if (probedSemantics != null) {
        compare(
          l.state,
          m.state,
          tolerances,
          probedDrawables,
          probedEntryCrossings,
          probedExclusions,
          probedOutOfScope,
          migrationLeft,
          composeToCompose,
        ) + probedSemantics.deciding
      } else {
        emptyList()
      }
    val probedDescriptions = probedSemantics?.descriptions.orEmpty()
    val probedAffordances = probedSemantics?.affordances.orEmpty()
    val probedStates =
      if (hasProbed) {
        compareStates(l.state, m.state, probedExclusions)
      } else {
        emptyList()
      }
    val probedAccessibility: List<Finding>
    val probedAccessibilityReportOnly: List<Finding>
    if (config.accessibility != DiffConfig.Mode.OFF && hasProbed) {
      val rB =
        AccessibilityDiff.compare(
          l.state,
          m.state,
          legacy.conditions.locales,
          migrated.conditions.locales,
          legacy.density,
        )
      val fB = ExclusionDiff.apply(l.state, m.state, probedExclusions, rB.findings)
      val nB = ExclusionDiff.apply(l.state, m.state, probedExclusions, rB.notes)
      if (config.accessibility == DiffConfig.Mode.STRICT) {
        probedAccessibility = fB
        probedAccessibilityReportOnly = nB
        screenChecks += rB.screenChecks
      } else {
        probedAccessibility = emptyList()
        probedAccessibilityReportOnly = fB + nB
        reportOnlyChecks += rB.screenChecks
      }
    } else {
      probedAccessibility = emptyList()
      probedAccessibilityReportOnly = emptyList()
    }
    return DiffReport(
      findings,
      probed,
      screenChecks,
      affordances,
      probedAffordances,
      config,
      drawables,
      probedDrawables,
      reportOnlyChecks,
      descriptions,
      probedDescriptions,
      entryCrossings,
      probedEntryCrossings,
      exclusions,
      probedExclusions,
      states,
      probedStates,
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

  /**
   * Compares the conditions of the two captures, one check per condition ([CONDITIONS], with
   * [COMPARISON] only when either capture asserts one); with [strict], [STRICT_MODE] also needs
   * both captures strict.
   */
  private fun compareConditions(
    legacy: CaptureResult,
    migrated: CaptureResult,
    strict: Boolean,
  ): List<Check> {
    val l = legacy.conditions
    val m = migrated.conditions
    val values =
      listOf(
        Triple(DENSITY, legacy.density, migrated.density),
        Triple(SCREEN_WIDTH, l.screenWidthDp, m.screenWidthDp),
        Triple(SCREEN_HEIGHT, l.screenHeightDp, m.screenHeightDp),
        Triple(FONT_SCALE, l.fontScale, m.fontScale),
        Triple(LAYOUT_DIRECTION, l.layoutDirection, m.layoutDirection),
        Triple(NIGHT_MODE, l.night, m.night),
        Triple(WINDOW_PLACEMENT, l.windowsAtRequestedSize, m.windowsAtRequestedSize),
        Triple(STRICT_MODE, l.strict, m.strict),
        Triple(TIME_ZONE, l.timeZone, m.timeZone),
        Triple(LOCALES, l.locales, m.locales),
      )
    val checks = ArrayList<Check>()
    for ((dimension, legacyValue, migratedValue) in values) {
      val required = dimension != STRICT_MODE || !strict || l.strict
      val same = legacyValue == migratedValue
      val verdict = if (same && required) Verdict.MATCHED else Verdict.UNVERIFIED
      checks.add(Check(dimension, verdict, legacyValue.toString(), migratedValue.toString()))
    }
    if (legacy.comparison != null || migrated.comparison != null) {
      val same = legacy.comparison == migrated.comparison
      checks.add(
        Check(
          COMPARISON,
          if (same) Verdict.MATCHED else Verdict.UNVERIFIED,
          describe(legacy.comparison),
          describe(migrated.comparison),
        )
      )
    }
    return checks
  }

  private fun describe(comparison: Comparison?): String = comparison?.jsonName ?: "not asserted"

  /**
   * Compares the number of windows of the two screens, for the report only: a screen whose dialog
   * is drawn inline has one window fewer than one whose dialog is a window, and both can be right.
   * The values list each window's type and dim amount, so that a reader sees what differed.
   */
  private fun compareWindows(legacy: List<CaptureWindow>, migrated: List<CaptureWindow>): Check =
    Check(
      WINDOWS,
      if (legacy.size == migrated.size) Verdict.MATCHED else Verdict.UNMATCHED,
      describe(legacy),
      describe(migrated),
    )

  private fun describe(windows: List<CaptureWindow>): String {
    val parts = ArrayList<String>()
    for (window in windows) {
      val type = window.type?.let { "type $it" } ?: "no type"
      parts.add(if (window.dimBehind == null) type else "$type, dim ${window.dimBehind}")
    }
    return "${windows.size} (${parts.joinToString("; ")})"
  }

  /** The [PROBE_RESTORED] check: matched only when both screens were set back to state A. */
  private fun restored(legacy: ProbedState, migrated: ProbedState): Check =
    Check(
      PROBE_RESTORED,
      if (legacy.restored && migrated.restored) Verdict.MATCHED else Verdict.UNVERIFIED,
      describeRestored(legacy),
      describeRestored(migrated),
    )

  private fun describeRestored(probed: ProbedState): String =
    if (probed.restored) {
      "restored"
    } else {
      val detail = probed.restoreFailureReason ?: "the screen was left changed after the probe"
      "not restored: $detail"
    }

  private fun describe(probed: ProbedState?): String =
    when {
      probed == null -> "not probed"
      probed.unverified != null -> "unverified: ${probed.unverified}"
      else -> "probed"
    }

  /**
   * Compares the aspects of one state of the two screens that decide the verdict, adds the
   * drawables left without an image to pair with to [unpairedDrawables], and adds a report-only
   * finding for each pair that crosses a list entry to [entryCrossings] ([CollectionCheck]), and
   * leaves out what the honored [exclusions] skip ([ExclusionDiff.apply]), and moves the findings
   * that are unverified only outside the migration to [outOfScope] ([MigrationScope]).
   */
  private fun compare(
    legacyState: ScreenState,
    migratedState: ScreenState,
    tolerances: Tolerances,
    unpairedDrawables: MutableList<DrawableAspect>,
    entryCrossings: MutableList<Finding>,
    exclusions: List<ExclusionPair>,
    outOfScope: MutableList<Finding>,
    migrationLeft: Boolean = false,
    composeToCompose: Boolean = false,
    reportOnlyChecks: MutableList<Check>? = null,
  ): List<Finding> {
    val legacy = legacyState.aspects
    val migrated = migratedState.aspects
    val scope = AnchorScope.of(legacyState, migratedState)
    val (legacyUnobservable, legacyUnverified) =
      legacy.filterIsInstance<UnverifiedAspect>().partition { it.unobservable }
    val (migratedUnobservable, migratedUnverified) =
      migrated.filterIsInstance<UnverifiedAspect>().partition { it.unobservable }
    val findings = ArrayList<Finding>()
    findings +=
      compareTexts(
        legacy,
        migrated,
        legacyUnverified,
        migratedUnverified,
        tolerances,
        scope,
        AspectMatcher.Neighborhood.of(legacyState),
      )
    findings +=
      compareImages(
        legacyState,
        migratedState,
        legacyUnverified,
        migratedUnverified,
        legacyUnobservable,
        migratedUnobservable,
        tolerances,
        unpairedDrawables,
        scope,
        composeToCompose,
        if (migrationLeft) null else reportOnlyChecks,
      )
    // Lists are paired by the texts and images paired above, which never depend on lists.
    val contentPairs = ArrayList<Pair<Aspect, Aspect>>()
    val pairFindings = ArrayList<Int>()
    for ((i, finding) in findings.withIndex()) {
      val l = finding.legacy ?: continue
      val m = finding.migrated ?: continue
      contentPairs += l to m
      pairFindings += i
    }
    val crossing = CollectionCheck.of(legacyState, migratedState, contentPairs)
    // The order of list entries decides (docs/diff.md, "The order of list entries").
    val orderChecks = crossing.order(contentPairs, legacy, migrated)
    for ((pair, i) in pairFindings.withIndex()) {
      val finding = findings[i]
      val l = finding.legacy ?: continue
      val m = finding.migrated ?: continue
      val checks = crossing.checks(l, m)
      val decidingChecks =
        if (checks.any { it.dimension == CollectionCheck.ENTRY }) {
          // Report-only: structural entries can split one entry into several (docs/diff.md).
          entryCrossings += Finding(l, m, checks)
          emptyList()
        } else {
          checks
        }
      val orderCheck = orderChecks[pair]
      val extraChecks = if (orderCheck != null) decidingChecks + orderCheck else decidingChecks
      if (extraChecks.isNotEmpty()) {
        findings[i] = Finding(l, m, finding.checks + extraChecks)
      }
    }
    for (aspect in legacyUnverified) findings += Finding.unverified(aspect, null, aspect.reason)
    for (aspect in migratedUnverified) findings += Finding.unverified(null, aspect, aspect.reason)
    findings += compareToggles(legacy, migrated, migratedUnverified)
    if (!composeToCompose && !migrationLeft && reportOnlyChecks != null) {
      compareRootScrollability(legacyState, migratedState, reportOnlyChecks)
    }
    findings += ExclusionDiff.frames(exclusions, tolerances)
    val kept = ExclusionDiff.apply(legacyState, migratedState, exclusions, findings)
    val unhonored = ExclusionDiff.unhonored(exclusions)
    return MigrationScope.split(
      legacyState,
      migratedState,
      kept + unhonored,
      outOfScope,
      migrationLeft,
    )
  }

  /**
   * Pairs the affordances that can be checked by their position ([ToggleDiff.CONTENT]) and compares
   * their toggle states ([ToggleDiff]). A legacy toggle left without a partner is unverified where
   * it overlaps a node the migrated screen could not observe, as a text or an image is, or where
   * the migrated screen draws and takes a click ([ToggleDiff.unpaired]), and otherwise missing; a
   * migrated one makes no finding, and the report-only affordance findings list it (docs/diff.md,
   * "Toggle state").
   */
  private fun compareToggles(
    legacy: List<Aspect>,
    migrated: List<Aspect>,
    migratedUnverified: List<UnverifiedAspect>,
  ): List<Finding> {
    val toggles =
      AspectMatcher.match(ToggleDiff.toggles(legacy), ToggleDiff.toggles(migrated)) {
        ToggleDiff.CONTENT
      }
    val findings = ArrayList<Finding>()
    for (match in toggles.matches) {
      findings += ToggleDiff.compare(match.legacy, match.migrated)
    }
    for (toggle in toggles.unmatchedLegacy) {
      findings +=
        if (overlapsAny(toggle.bounds, migratedUnverified)) {
          Finding.unverified(toggle, null, "the migrated screen could not observe this area")
        } else {
          ToggleDiff.unpaired(toggle, migrated)
        }
    }
    return findings
  }

  /**
   * Pairs the actionable affordances and compares the enabled and focused states of each pair whose
   * regions overlap ([AffordanceDiff.compareState]); an element without a partner makes no finding
   * (docs/diff.md, "Enabled and focused state"). The elements that take text are paired with each
   * other first, then the rest by their position alone ([AffordanceDiff.STATE_CONTENT]): a Compose
   * field often sits in a clickable wrapper with the same center, and the focus of a legacy field
   * is the focus of the migrated field, not of its wrapper ([AffordanceDiff.pairActionable]).
   */
  private fun compareStates(
    legacy: ScreenState,
    migrated: ScreenState,
    exclusions: List<ExclusionPair>,
  ): List<Finding> {
    val pairs =
      AffordanceDiff.pairActionable(
        AffordanceDiff.actionable(legacy.aspects),
        AffordanceDiff.actionable(migrated.aspects),
      )
    val findings = ArrayList<Finding>()
    for (match in pairs) {
      AffordanceDiff.compareState(match.legacy, match.migrated)?.let { findings += it }
    }
    return ExclusionDiff.apply(legacy, migrated, exclusions, findings)
  }

  /**
   * Pairs and compares the aspects that show text ([TextDiff]). Texts left over by equal characters
   * pair by their whole text ([TextDiff.wholeContent]: a text one screen ellipsizes and the other
   * does not), and then by overlap, also after following the shift of the texts already paired in
   * their container ([AspectMatcher.Neighborhood]). A text left without a partner is unverified
   * where it overlaps a node that the other screen could not observe.
   */
  private fun compareTexts(
    legacy: List<Aspect>,
    migrated: List<Aspect>,
    legacyUnverified: List<UnverifiedAspect>,
    migratedUnverified: List<UnverifiedAspect>,
    tolerances: Tolerances,
    scope: AnchorScope,
    neighborhood: AspectMatcher.Neighborhood,
  ): List<Finding> {
    val findings = ArrayList<Finding>()
    val texts =
      AspectMatcher.match(
        texts(legacy),
        texts(migrated),
        scope,
        content = { checkNotNull(TextDiff.content(it)) { "$it shows no text" } },
        whole = TextDiff::wholeContent,
        neighborhood = neighborhood,
      )
    for (match in texts.matches) {
      findings += TextDiff.compare(match.legacy, match.migrated, tolerances)
    }
    unpaired(texts, legacyUnverified, migratedUnverified, findings)
    return findings
  }

  /**
   * Pairs and compares the images ([ImageDiff]), in four steps:
   * 1. images with images ([AspectMatcher.matchSimilar]);
   * 2. the images left over with the drawables of the other screen, first those that [ImageDiff]
   *    matches in every dimension and then those that overlap, so that an image drawn as a
   *    background or a `Canvas` on the other screen is compared rather than missing;
   * 3. an image whose pixels are unobservable ([UnverifiedAspect.unobservable]) is paired first
   *    with the unobservable image of the other screen that overlaps it most (the same image, whose
   *    pixels neither capture could separate: [pairUnobservableImages]), and else with the image
   *    left over, or else the drawable drawn by a node with no other node over the image, of the
   *    other screen that overlaps it most ([pairUnobservable]);
   * 4. an image still unpaired is unverified where it overlaps a node that the other screen could
   *    not observe, as a text is, and otherwise missing or unexpected.
   *
   * The drawables still unpaired make no finding and are added to [unpairedDrawables] unless
   * [composeToCompose] is `true`, in which case they are paired and compared too.
   */
  private fun compareImages(
    legacyState: ScreenState,
    migratedState: ScreenState,
    legacyUnverified: List<UnverifiedAspect>,
    migratedUnverified: List<UnverifiedAspect>,
    legacyUnobservable: List<UnverifiedAspect>,
    migratedUnobservable: List<UnverifiedAspect>,
    tolerances: Tolerances,
    unpairedDrawables: MutableList<DrawableAspect>,
    scope: AnchorScope,
    composeToCompose: Boolean = false,
    reportOnlyChecks: MutableList<Check>? = null,
  ): List<Finding> {
    val legacy = legacyState.aspects
    val migrated = migratedState.aspects
    val findings = ArrayList<Finding>()
    val images =
      AspectMatcher.matchSimilar(
        legacy.filterIsInstance<ImageAspect>(),
        migrated.filterIsInstance<ImageAspect>(),
        scope,
        ImageDiff::similar,
      )
    for (match in images.matches) {
      findings += ImageDiff.compare(match.legacy, match.migrated, tolerances)
    }
    val legacyToDrawables =
      pairWithDrawables(
        images.unmatchedLegacy,
        migrated.filterIsInstance<DrawableAspect>(),
        tolerances,
        findings,
      )
    val drawablesToMigrated =
      pairWithDrawables(
        legacy.filterIsInstance<DrawableAspect>(),
        images.unmatchedMigrated,
        tolerances,
        findings,
      )
    val legacyLeft = ArrayList(legacyToDrawables.unmatchedLegacy)
    val migratedLeft = ArrayList(drawablesToMigrated.unmatchedMigrated)
    val migratedDrawablesLeft = ArrayList(legacyToDrawables.unmatchedMigrated)
    val legacyDrawablesLeft = ArrayList(drawablesToMigrated.unmatchedLegacy)
    val legacyUnobservableLeft = ArrayList(legacyUnobservable)
    val migratedUnobservableLeft = ArrayList(migratedUnobservable)
    pairUnobservableImages(legacyUnobservableLeft, migratedUnobservableLeft, findings)
    pairUnobservable(
      legacyUnobservableLeft,
      migratedLeft,
      migratedDrawablesLeft,
      migratedState.nodes,
      legacySide = true,
      findings,
    )
    pairUnobservable(
      migratedUnobservableLeft,
      legacyLeft,
      legacyDrawablesLeft,
      legacyState.nodes,
      legacySide = false,
      findings,
    )
    unpaired(
      AspectMatcher.Result(emptyList(), legacyLeft, migratedLeft),
      legacyUnverified,
      migratedUnverified,
      findings,
    )
    val legacyDrawables = legacyDrawablesLeft.filterIsInstance<DrawableAspect>()
    val migratedDrawables = migratedDrawablesLeft.filterIsInstance<DrawableAspect>()
    if (composeToCompose) {
      val legacyOrigins = originsByNodeId(legacyState)
      val migratedOrigins = originsByNodeId(migratedState)
      val legacyEmbeddedHosts = embeddedViewHostIds(legacyState)
      val migratedEmbeddedHosts = embeddedViewHostIds(migratedState)
      val legacyComposeDrawables = ArrayList<DrawableAspect>()
      for (drawable in legacyDrawables) {
        if (
          isViewOrigin(drawable.nodeId, legacyOrigins) || drawable.nodeId in legacyEmbeddedHosts
        ) {
          unpairedDrawables += drawable
        } else {
          legacyComposeDrawables += drawable
        }
      }
      val migratedComposeDrawables = ArrayList<DrawableAspect>()
      for (drawable in migratedDrawables) {
        if (
          isViewOrigin(drawable.nodeId, migratedOrigins) || drawable.nodeId in migratedEmbeddedHosts
        ) {
          unpairedDrawables += drawable
        } else {
          migratedComposeDrawables += drawable
        }
      }
      compareComposeDrawables(
        legacyState,
        migratedState,
        legacyComposeDrawables,
        migratedComposeDrawables,
        legacyUnverified,
        migratedUnverified,
        tolerances,
        scope,
        findings,
      )
    } else {
      if (reportOnlyChecks != null) {
        compareRootBackgrounds(
          legacyState,
          migratedState,
          legacy.filterIsInstance<DrawableAspect>(),
          migrated.filterIsInstance<DrawableAspect>(),
          migratedDrawables,
          reportOnlyChecks,
        )
      }
      unpairedDrawables += legacyDrawables
      unpairedDrawables += migratedDrawables
    }
    return findings
  }

  private class RootBackgroundTarget(
    val migratedRootId: NodeId,
    val migratedBounds: PxRect,
    val legacyRootId: NodeId?,
    val legacyBounds: PxRect,
    val excludeContainer: Boolean,
  )

  /**
   * Compares the measured heights of paired [GateRoot]s when both captures record gate facts.
   *
   * Under a `MeasureSpec.AT_MOST` / `WRAP_CONTENT` host (such as a `BottomSheetDialogFragment` or
   * `ConstrainedHeightHost`), `Modifier.fillMaxSize()` expands the migrated root to the full height
   * cap while the legacy layout wraps its natural height. Normal View-vs-Compose text and padding
   * differences are absorbed by [ROOT_HEIGHT_MIN_DELTA_DP] and [ROOT_HEIGHT_RELATIVE_TOLERANCE].
   */
  private fun compareRootHeights(
    legacyState: ScreenState,
    migratedState: ScreenState,
    density: Float,
  ): List<Check> {
    if (density <= 0f) return emptyList()
    val legacyRoots = legacyState.gate?.roots ?: return emptyList()
    val migratedRoots = migratedState.gate?.roots ?: return emptyList()
    val checks = ArrayList<Check>()
    val count = minOf(legacyRoots.size, migratedRoots.size)
    for (i in 0 until count) {
      val lBounds = legacyRoots[i].bounds ?: continue
      val mBounds = migratedRoots[i].bounds ?: continue
      if (area(lBounds) <= 0f || area(mBounds) <= 0f) continue
      val lHeightDp = lBounds.height / density
      val mHeightDp = mBounds.height / density
      val deltaDp = kotlin.math.abs(mHeightDp - lHeightDp)
      val toleranceDp = maxOf(ROOT_HEIGHT_MIN_DELTA_DP, ROOT_HEIGHT_RELATIVE_TOLERANCE * lHeightDp)
      if (deltaDp > toleranceDp) {
        checks +=
          Check(
            ROOT_HEIGHT,
            Verdict.UNMATCHED,
            "${kotlin.math.round(lHeightDp).toInt()}dp",
            "${kotlin.math.round(mHeightDp).toInt()}dp",
            Category.COMPONENT,
          )
      }
    }
    return checks
  }

  /**
   * Detects when a legacy root subtree has no non-editable scrollable affordance, while its
   * migrated counterpart introduces one (for example `Modifier.verticalScroll(...)` added under an
   * `AT_MOST` host when the legacy layout had no `ScrollView`).
   *
   * Editable controls (`Action.EDIT`) are excluded because single-line or multi-line text fields
   * may report `Action.SCROLL` for internal text panning independently of container scrolling.
   */
  private fun compareRootScrollability(
    legacyState: ScreenState,
    migratedState: ScreenState,
    reportOnlyChecks: MutableList<Check>,
  ) {
    val migratedScrollables = nonEditableScrollables(migratedState.aspects)
    if (migratedScrollables.isEmpty()) return
    val legacyScrollables = nonEditableScrollables(legacyState.aspects)
    val targets = rootTargets(legacyState, migratedState)
    if (targets.isEmpty()) return
    val legacyChildren = childrenByParent(legacyState.nodes)
    val migratedChildren = childrenByParent(migratedState.nodes)
    val reported = Collections.newSetFromMap(IdentityHashMap<AffordanceAspect, Boolean>())
    for (target in targets) {
      val legacyHasScroll =
        if (target.legacyRootId != null) {
          val legacySubtree = subtreeIds(target.legacyRootId, legacyChildren, includeRoot = true)
          legacyScrollables.any { it.nodeId in legacySubtree }
        } else {
          legacyScrollables.any { it.bounds.overlapArea(target.legacyBounds) > 0f }
        }
      if (legacyHasScroll) continue
      val migratedSubtree = subtreeIds(target.migratedRootId, migratedChildren, includeRoot = true)
      for (scrollable in migratedScrollables) {
        if (scrollable in reported) continue
        if (scrollable.nodeId in migratedSubtree) {
          reported += scrollable
          reportOnlyChecks +=
            Check(
              ROOT_SCROLL,
              Verdict.UNMATCHED,
              "not scrollable",
              "scrollable",
              Category.COMPONENT,
            )
          break
        }
      }
    }
  }

  private fun nonEditableScrollables(aspects: List<Aspect>): List<AffordanceAspect> {
    val result = ArrayList<AffordanceAspect>()
    for (aspect in aspects) {
      if (
        aspect is AffordanceAspect &&
          AffordanceAspect.Action.SCROLL in aspect.actions &&
          AffordanceAspect.Action.EDIT !in aspect.actions
      ) {
        result += aspect
      }
    }
    return result
  }

  private fun rootTargets(
    legacyState: ScreenState,
    migratedState: ScreenState,
  ): List<RootBackgroundTarget> {
    val legacyGate = legacyState.gate
    val migratedGate = migratedState.gate
    val targets = ArrayList<RootBackgroundTarget>()
    if (migratedGate != null) {
      for ((i, mRoot) in migratedGate.roots.withIndex()) {
        val mId = mRoot.nodeId ?: continue
        val mBounds = mRoot.bounds ?: continue
        if (area(mBounds) <= 0f) continue
        val lRoot = legacyGate?.roots?.getOrNull(i)
        val lBounds = lRoot?.bounds ?: mBounds
        if (area(lBounds) <= 0f) continue
        targets +=
          RootBackgroundTarget(mId, mBounds, lRoot?.nodeId, lBounds, excludeContainer = true)
      }
    } else if (legacyGate == null) {
      val lRoot = legacyState.nodes.firstOrNull { it.parentId == null }
      val mRoot = migratedState.nodes.firstOrNull { it.parentId == null }
      if (lRoot != null && mRoot != null && area(lRoot.bounds) > 0f && area(mRoot.bounds) > 0f) {
        targets +=
          RootBackgroundTarget(
            mRoot.id,
            mRoot.bounds,
            lRoot.id,
            lRoot.bounds,
            excludeContainer = false,
          )
      }
    }
    return targets
  }

  /**
   * Detects when a legacy root has no opaque background covering it, while the migrated root paints
   * an opaque fill (such as `Surface(color = ...)` or `Modifier.background(...)`) covering the root
   * bounds. Such an opaque fill overrides host window or container backgrounds (for example a
   * `BottomSheetDialogFragment` surface or a custom black theme).
   *
   * Uses `GateFacts.roots` when the migrated capture provides them (checking strict descendants of
   * each host container so the host container's own opaque background, such as
   * `design_bottom_sheet` or `ConstrainedHeightHost`, does not mask an opaque fill added inside it;
   * also supporting asymmetric captures where only the migrated side has gate facts or where a
   * legacy baseline predates `GateRoot.nodeId`), and otherwise falls back to the primary capture
   * root node. Secondary windows (`GateFacts.windows`, such as tooltips and popups) are excluded
   * because View framework popups (e.g. `TooltipPopup`) use inset/translucent window frames whereas
   * Compose popups (e.g. Material 3 `PlainTooltip`) wrap tightly around an opaque `Surface`.
   * Returns the migrated drawables reported as findings.
   */
  private fun compareRootBackgrounds(
    legacyState: ScreenState,
    migratedState: ScreenState,
    allLegacyDrawables: List<DrawableAspect>,
    allMigratedDrawables: List<DrawableAspect>,
    unpairedMigratedDrawables: List<DrawableAspect>,
    reportOnlyChecks: MutableList<Check>,
  ) {
    val reported = Collections.newSetFromMap(IdentityHashMap<DrawableAspect, Boolean>())
    if (unpairedMigratedDrawables.isEmpty()) return
    val targets = rootTargets(legacyState, migratedState)
    if (targets.isEmpty()) return
    val legacyChildren = childrenByParent(legacyState.nodes)
    val migratedChildren = childrenByParent(migratedState.nodes)
    val legacyNodeById = HashMap<NodeId, CaptureNode>()
    for (node in legacyState.nodes) legacyNodeById[node.id] = node
    val migratedNodeById = HashMap<NodeId, CaptureNode>()
    for (node in migratedState.nodes) migratedNodeById[node.id] = node
    for (target in targets) {
      val includeRoot = !target.excludeContainer
      val legacyHasOpaque =
        if (target.legacyRootId != null) {
          val legacySubtree = subtreeIds(target.legacyRootId, legacyChildren, includeRoot)
          var opaqueInSubtree = false
          for (drawable in allLegacyDrawables) {
            if (
              drawable.nodeId in legacySubtree && isOpaqueRootFill(drawable, target.legacyBounds)
            ) {
              opaqueInSubtree = true
              break
            }
          }
          if (opaqueInSubtree) {
            true
          } else if (target.excludeContainer) {
            // If the legacy root View itself was opaque (e.g. migrationTargets pointed to the
            // Fragment's root View rather than a shared host container) and the migrated root View
            // (ComposeView) is not opaque on itself, the legacy root was opaque.
            val legacyContainerOpaque =
              hasOpaqueOnNode(allLegacyDrawables, target.legacyRootId, target.legacyBounds)
            val migratedContainerOpaque =
              hasOpaqueOnNode(allMigratedDrawables, target.migratedRootId, target.migratedBounds)
            legacyContainerOpaque && !migratedContainerOpaque
          } else {
            false
          }
        } else {
          // Asymmetric capture (legacy.gate == null) or pre-nodeId legacy baseline: match against
          // legacy drawables while excluding top-level window roots (e.g. DecorView) and strictly
          // larger ancestor containers when the migrated root is nested inside a window.
          val migratedIsNested = migratedNodeById[target.migratedRootId]?.parentId != null
          hasOpaqueLegacyFallback(
            allLegacyDrawables,
            legacyNodeById,
            target.legacyBounds,
            excludeWindowRootsAndLargerContainers = migratedIsNested,
          )
        }
      if (legacyHasOpaque) continue
      val migratedSubtree = subtreeIds(target.migratedRootId, migratedChildren, includeRoot)
      for (drawable in unpairedMigratedDrawables) {
        if (drawable in reported) continue
        if (
          drawable.nodeId in migratedSubtree && isOpaqueRootFill(drawable, target.migratedBounds)
        ) {
          reported += drawable
          reportOnlyChecks +=
            Check(
              ROOT_BACKGROUND,
              Verdict.UNMATCHED,
              "transparent",
              "opaque",
              Category.COMPONENT,
            )
          break
        }
      }
    }
  }

  private fun hasOpaqueOnNode(
    drawables: List<DrawableAspect>,
    nodeId: NodeId,
    bounds: PxRect,
  ): Boolean {
    for (drawable in drawables) {
      if (drawable.nodeId == nodeId && isOpaqueRootFill(drawable, bounds)) return true
    }
    return false
  }

  private fun hasOpaqueLegacyFallback(
    allLegacyDrawables: List<DrawableAspect>,
    legacyNodeById: Map<NodeId, CaptureNode>,
    targetBounds: PxRect,
    excludeWindowRootsAndLargerContainers: Boolean,
  ): Boolean {
    val targetArea = area(targetBounds)
    for (drawable in allLegacyDrawables) {
      if (!isOpaqueRootFill(drawable, targetBounds)) continue
      if (excludeWindowRootsAndLargerContainers) {
        val node = legacyNodeById[drawable.nodeId]
        if (node != null) {
          if (node.parentId == null) continue
          val nodeArea = area(node.bounds)
          if (
            nodeArea > targetArea &&
              node.bounds.overlapArea(targetBounds) / targetArea >= ROOT_BACKGROUND_COVERAGE
          ) {
            continue
          }
        }
      }
      return true
    }
    return false
  }

  private fun childrenByParent(nodes: List<CaptureNode>): Map<NodeId, List<NodeId>> {
    val map = HashMap<NodeId, MutableList<NodeId>>()
    for (node in nodes) {
      val parent = node.parentId ?: continue
      map.getOrPut(parent) { ArrayList() }.add(node.id)
    }
    return map
  }

  private fun subtreeIds(
    root: NodeId,
    children: Map<NodeId, List<NodeId>>,
    includeRoot: Boolean = true,
  ): Set<NodeId> {
    val ids = HashSet<NodeId>()
    val stack = ArrayDeque<NodeId>()
    if (includeRoot) {
      stack.addLast(root)
    } else {
      val rootChildren = children[root]
      if (rootChildren != null) {
        for (child in rootChildren) stack.addLast(child)
      }
    }
    while (stack.isNotEmpty()) {
      val id = stack.removeLast()
      if (!ids.add(id)) continue
      val childIds = children[id] ?: continue
      for (child in childIds) stack.addLast(child)
    }
    return ids
  }

  private fun isOpaqueRootFill(drawable: DrawableAspect, rootBounds: PxRect): Boolean {
    val rootArea = area(rootBounds)
    if (rootArea <= 0f) return false
    val opacity = drawable.opacity ?: 1f
    if (opacity < OPAQUE_OPACITY_THRESHOLD) return false
    if (!drawable.fingerprint.isOpaqueInterior()) return false
    return drawable.bounds.overlapArea(rootBounds) / rootArea >= ROOT_BACKGROUND_COVERAGE
  }

  /**
   * Pairs and compares Compose-to-Compose drawables in 4 steps so OR-alternative groups
   * ([ScreenState.drawableAlternatives]) resolve before Round 2 overlap fallback:
   * 1. Round 1 (similar 1:1, no overlap fallback) on individual drawables.
   * 2. OR-alternative resolution (legacy N-vs-1, then migrated 1-vs-N) using each eligible
   *    alternative's composited drawable when all of its [DrawableAlternative.memberIndices] remain
   *    unpaired after Step 1.
   * 3. Round 2 (overlap fallback) on any remaining individual drawables.
   * 4. Unpaired reporting for still-unmatched drawables.
   */
  private fun compareComposeDrawables(
    legacyState: ScreenState,
    migratedState: ScreenState,
    legacyDrawables: List<DrawableAspect>,
    migratedDrawables: List<DrawableAspect>,
    legacyUnverified: List<UnverifiedAspect>,
    migratedUnverified: List<UnverifiedAspect>,
    tolerances: Tolerances,
    scope: AnchorScope,
    findings: MutableList<Finding>,
  ) {
    val legacyAspectIndices = aspectIndicesOf(legacyState.aspects, legacyDrawables)
    val migratedAspectIndices = aspectIndicesOf(migratedState.aspects, migratedDrawables)
    val legacyPosByAspectIndex = HashMap<Int, Int>(legacyAspectIndices.size)
    for (pos in legacyAspectIndices.indices) {
      legacyPosByAspectIndex[legacyAspectIndices[pos]] = pos
    }
    val migratedPosByAspectIndex = HashMap<Int, Int>(migratedAspectIndices.size)
    for (pos in migratedAspectIndices.indices) {
      migratedPosByAspectIndex[migratedAspectIndices[pos]] = pos
    }
    val legacyConsumed = BooleanArray(legacyDrawables.size)
    val migratedConsumed = BooleanArray(migratedDrawables.size)

    // Step 1: Round 1 (similar 1:1, no overlap fallback).
    val round1 =
      AspectMatcher.matchSimilar(
        legacyDrawables,
        migratedDrawables,
        scope,
        ImageDiff::similar,
        overlapFallback = false,
      )
    for (match in round1.matches) {
      findings +=
        ImageDiff.compare(
          match.legacy,
          match.migrated,
          tolerances,
          edgeCategory = Category.COMPONENT,
        )
      legacyConsumed[match.legacyIndex] = true
      migratedConsumed[match.migratedIndex] = true
    }

    // Step 2a: Legacy OR-alternatives (N-vs-1) against remaining unmatched migrated drawables.
    val eligibleLegacyAlts =
      eligibleAlternatives(legacyState.drawableAlternatives, legacyPosByAspectIndex, legacyConsumed)
    if (eligibleLegacyAlts.isNotEmpty()) {
      val remMigratedPos = ArrayList<Int>()
      val remMigrated = ArrayList<DrawableAspect>()
      for (pos in migratedDrawables.indices) {
        if (!migratedConsumed[pos]) {
          remMigratedPos += pos
          remMigrated += migratedDrawables[pos]
        }
      }
      if (remMigrated.isNotEmpty()) {
        val composites = ArrayList<DrawableAspect>(eligibleLegacyAlts.size)
        for (alt in eligibleLegacyAlts) composites += alt.composite
        val altMatches =
          AspectMatcher.matchSimilar(
            composites,
            remMigrated,
            scope,
            ImageDiff::similar,
            overlapFallback = false,
          )
        for (match in altMatches.matches) {
          val alt = eligibleLegacyAlts[match.legacyIndex]
          val mPos = remMigratedPos[match.migratedIndex]
          findings +=
            ImageDiff.compare(
              match.legacy,
              match.migrated,
              tolerances,
              edgeCategory = Category.COMPONENT,
            )
          for (memberIdx in alt.memberIndices) {
            legacyConsumed[legacyPosByAspectIndex[memberIdx]!!] = true
          }
          migratedConsumed[mPos] = true
        }
      }
    }

    // Step 2b: Migrated OR-alternatives (1-vs-N) against remaining unmatched legacy drawables.
    val eligibleMigratedAlts =
      eligibleAlternatives(
        migratedState.drawableAlternatives,
        migratedPosByAspectIndex,
        migratedConsumed,
      )
    if (eligibleMigratedAlts.isNotEmpty()) {
      val remLegacyPos = ArrayList<Int>()
      val remLegacy = ArrayList<DrawableAspect>()
      for (pos in legacyDrawables.indices) {
        if (!legacyConsumed[pos]) {
          remLegacyPos += pos
          remLegacy += legacyDrawables[pos]
        }
      }
      if (remLegacy.isNotEmpty()) {
        val composites = ArrayList<DrawableAspect>(eligibleMigratedAlts.size)
        for (alt in eligibleMigratedAlts) composites += alt.composite
        val altMatches =
          AspectMatcher.matchSimilar(
            remLegacy,
            composites,
            scope,
            ImageDiff::similar,
            overlapFallback = false,
          )
        for (match in altMatches.matches) {
          val lPos = remLegacyPos[match.legacyIndex]
          val alt = eligibleMigratedAlts[match.migratedIndex]
          findings +=
            ImageDiff.compare(
              match.legacy,
              match.migrated,
              tolerances,
              edgeCategory = Category.COMPONENT,
            )
          legacyConsumed[lPos] = true
          for (memberIdx in alt.memberIndices) {
            migratedConsumed[migratedPosByAspectIndex[memberIdx]!!] = true
          }
        }
      }
    }

    // Step 3: Round 2 overlap fallback on remaining individual drawables.
    val remLegacy = ArrayList<DrawableAspect>()
    for (pos in legacyDrawables.indices) {
      if (!legacyConsumed[pos]) remLegacy += legacyDrawables[pos]
    }
    val remMigrated = ArrayList<DrawableAspect>()
    for (pos in migratedDrawables.indices) {
      if (!migratedConsumed[pos]) remMigrated += migratedDrawables[pos]
    }
    val round2 =
      AspectMatcher.matchSimilar(
        remLegacy,
        remMigrated,
        scope,
        similar = { _, _ -> false },
        overlapFallback = true,
      )
    for (match in round2.matches) {
      findings +=
        ImageDiff.compare(
          match.legacy,
          match.migrated,
          tolerances,
          edgeCategory = Category.COMPONENT,
        )
    }

    // Step 4: Unpaired drawables.
    unpaired(round2, legacyUnverified, migratedUnverified, findings)
  }

  /**
   * Maps each drawable in [remaining] (an in-order subsequence of [allAspects]) to its exact index
   * in [allAspects] by reference, preserving distinct indices even for duplicate equal drawables.
   */
  private fun aspectIndicesOf(allAspects: List<Aspect>, remaining: List<DrawableAspect>): IntArray {
    val indices = IntArray(remaining.size)
    var searchFrom = 0
    for (k in remaining.indices) {
      val target = remaining[k]
      var found = -1
      for (i in searchFrom until allAspects.size) {
        if (allAspects[i] === target) {
          found = i
          searchFrom = i + 1
          break
        }
      }
      check(found >= 0) { "Remaining drawable not found in ScreenState.aspects" }
      indices[k] = found
    }
    return indices
  }

  /**
   * Returns the alternatives whose every member index is present in [posByAspectIndex] and still
   * unconsumed in [consumed].
   */
  private fun eligibleAlternatives(
    alternatives: List<DrawableAlternative>,
    posByAspectIndex: Map<Int, Int>,
    consumed: BooleanArray,
  ): List<DrawableAlternative> {
    if (alternatives.isEmpty()) return emptyList()
    val eligible = ArrayList<DrawableAlternative>()
    for (alt in alternatives) {
      var allAvailable = true
      for (memberIdx in alt.memberIndices) {
        val pos = posByAspectIndex[memberIdx]
        if (pos == null || consumed[pos]) {
          allAvailable = false
          break
        }
      }
      if (allAvailable) eligible += alt
    }
    return eligible
  }

  /**
   * Step 3 of [compareImages]: pairs each of [unobservable], images of one screen ([legacySide]
   * tells which) whose pixels are unknown, with the one of [images] of the other screen that
   * overlaps it most, removing it from [images], or else with the one of [drawables] that overlaps
   * it most among those that can stand in for an image there ([standsInForImage], with [nodes], the
   * nodes of the other screen), removing it from [drawables]. A pair checks that an image is drawn
   * there ([IMAGE_DRAWN], component) and lists the pixels as [Verdict.UNOBSERVABLE] (style); an
   * image without a partner is missing or unexpected.
   */
  private fun pairUnobservable(
    unobservable: List<UnverifiedAspect>,
    images: MutableList<InkAspect>,
    drawables: MutableList<InkAspect>,
    nodes: List<CaptureNode>,
    legacySide: Boolean,
    findings: MutableList<Finding>,
  ) {
    val children = HashMap<NodeId, MutableList<CaptureNode>>()
    for (node in nodes) {
      val parent = node.parentId ?: continue
      val list = children.getOrPut(parent) { ArrayList() }
      list.add(node)
    }
    class PairCandidate(
      val aspect: UnverifiedAspect,
      val partner: InkAspect,
      val share: Float,
      val shared: Float,
    )
    fun bestPairs(
      candidates: List<InkAspect>,
      filter: (UnverifiedAspect, InkAspect) -> Boolean,
    ): List<PairCandidate> {
      val out = ArrayList<PairCandidate>()
      for (aspect in unobservable) {
        for (candidate in candidates) {
          if (!filter(aspect, candidate)) continue
          val smaller = minOf(area(aspect.bounds), area(candidate.bounds))
          if (smaller <= 0f) continue
          val shared = aspect.bounds.overlapArea(candidate.bounds)
          val share = shared / smaller
          if (share >= UNOBSERVABLE_PAIR_OVERLAP) {
            out += PairCandidate(aspect, candidate, share, shared)
          }
        }
      }
      return out.sortedWith(
        compareByDescending<PairCandidate> { it.share }.thenByDescending { it.shared }
      )
    }
    val pairedAspects = Collections.newSetFromMap(IdentityHashMap<UnverifiedAspect, Boolean>())
    val pairedPartners = Collections.newSetFromMap(IdentityHashMap<InkAspect, Boolean>())
    val matchedPartner = IdentityHashMap<UnverifiedAspect, InkAspect>()
    for (c in bestPairs(images) { _, _ -> true }) {
      if (c.aspect in pairedAspects || c.partner in pairedPartners) continue
      pairedAspects += c.aspect
      pairedPartners += c.partner
      matchedPartner[c.aspect] = c.partner
      images.remove(c.partner)
    }
    for (c in
      bestPairs(drawables) { aspect, d ->
        aspect !in pairedAspects && standsInForImage(d, aspect.bounds, children, nodes)
      }) {
      if (c.aspect in pairedAspects || c.partner in pairedPartners) continue
      pairedAspects += c.aspect
      pairedPartners += c.partner
      matchedPartner[c.aspect] = c.partner
      drawables.remove(c.partner)
    }
    for (aspect in unobservable) {
      val partner = matchedPartner[aspect]
      if (partner == null) {
        findings += if (legacySide) Finding.missing(aspect) else Finding.unexpected(aspect)
        continue
      }
      val checks =
        listOf(
          Check(IMAGE_DRAWN, Verdict.MATCHED, null, null),
          Check(aspect.reason, Verdict.UNOBSERVABLE, null, null, Category.STYLE),
        )
      findings +=
        if (legacySide) Finding(aspect, partner, checks) else Finding(partner, aspect, checks)
    }
  }

  /**
   * Whether [drawable] can stand in for an image within [bounds] whose pixels are unobservable: no
   * node drawn over it there, neither a node below the node that draws it ([children]) nor a node
   * drawn after it ([nodes] are in drawing order), overlaps [bounds]. A drawable that only shows
   * behind other content there, such as the background of a window's root or of a container, or a
   * full-screen background layer that later siblings cover, is not an image drawn there; the
   * drawable of a leaf with nothing over it, such as a `Canvas`, is.
   */
  private fun standsInForImage(
    drawable: InkAspect,
    bounds: PxRect,
    children: Map<NodeId, List<CaptureNode>>,
    nodes: List<CaptureNode>,
  ): Boolean {
    val stack = ArrayDeque<NodeId>()
    stack.addLast(drawable.nodeId)
    val below = HashSet<NodeId>()
    while (stack.isNotEmpty()) {
      val childNodes = children[stack.removeLast()] ?: continue
      for (child in childNodes) {
        if (child.bounds.overlapArea(bounds) > 0f) return false
        below += child.id
        stack.addLast(child.id)
      }
    }
    val ancestors = HashSet<NodeId>()
    val parentOf = nodes.associate { it.id to it.parentId }
    var up = parentOf[drawable.nodeId]
    while (up != null && ancestors.add(up)) {
      up = parentOf[up]
    }
    val index = nodes.indexOfFirst { it.id == drawable.nodeId }
    if (index < 0) return true
    for (later in nodes.subList(index + 1, nodes.size)) {
      if (later.id in below || later.id in ancestors) continue
      if (later.bounds.overlapArea(bounds) > 0f) return false
    }
    return true
  }

  /**
   * Step 3 of [compareImages], before [pairUnobservable]: pairs images of [legacy] whose pixels are
   * unobservable with images of [migrated], unobservable too, at the same place, and removes both
   * from their lists. Two images are at the same place when they share at least
   * [UNOBSERVABLE_PAIR_OVERLAP] of the smaller one's area; pairs are taken best overlap first over
   * all images, so a large image cannot take a small one's partner. Neither pixel set can be
   * compared, but an image is drawn there on both screens ([IMAGE_DRAWN]). Without this step each
   * would pair with whatever else overlaps it on the other screen, such as the drawable of the
   * window's root, a node of another kind whose place in the tree (its lists) differs.
   */
  private fun pairUnobservableImages(
    legacy: MutableList<UnverifiedAspect>,
    migrated: MutableList<UnverifiedAspect>,
    findings: MutableList<Finding>,
  ) {
    class Candidate(val legacy: UnverifiedAspect, val migrated: UnverifiedAspect, val share: Float)
    val candidates = ArrayList<Candidate>()
    for (l in legacy) {
      for (m in migrated) {
        val smaller = minOf(area(l.bounds), area(m.bounds))
        if (smaller <= 0f) continue
        val share = l.bounds.overlapArea(m.bounds) / smaller
        if (share >= UNOBSERVABLE_PAIR_OVERLAP) candidates += Candidate(l, m, share)
      }
    }
    val pairedLegacy = Collections.newSetFromMap(IdentityHashMap<UnverifiedAspect, Boolean>())
    val pairedMigrated = Collections.newSetFromMap(IdentityHashMap<UnverifiedAspect, Boolean>())
    for (c in candidates.sortedByDescending { it.share }) {
      if (c.legacy in pairedLegacy || c.migrated in pairedMigrated) continue
      pairedLegacy += c.legacy
      pairedMigrated += c.migrated
      val reasons = setOf(c.legacy.reason, c.migrated.reason)
      findings +=
        Finding(
          c.legacy,
          c.migrated,
          listOf(Check(IMAGE_DRAWN, Verdict.MATCHED, null, null)) +
            reasons.map { Check(it, Verdict.UNOBSERVABLE, null, null, Category.STYLE) },
        )
    }
    legacy.removeAll(pairedLegacy)
    migrated.removeAll(pairedMigrated)
  }

  /**
   * The share of the smaller image's area that two unobservable images must have in common to be
   * the same image ([pairUnobservableImages]).
   */
  private const val UNOBSERVABLE_PAIR_OVERLAP = 0.5f

  /** Minimum node opacity for a drawable to count as an opaque root background fill. */
  private const val OPAQUE_OPACITY_THRESHOLD = 0.95f

  /** Minimum fraction of root area a drawable must cover to count as a root background fill. */
  private const val ROOT_BACKGROUND_COVERAGE = 0.95f

  /** Minimum root height difference in dp before [ROOT_HEIGHT] flags a divergence. */
  private const val ROOT_HEIGHT_MIN_DELTA_DP = 48f

  /** Relative root height tolerance as a fraction of the legacy root height. */
  private const val ROOT_HEIGHT_RELATIVE_TOLERANCE = 0.20f

  private fun area(bounds: PxRect): Float = bounds.width * bounds.height

  /**
   * Step 2 of [compareImages]: pairs [legacy] with [migrated], images on one side and drawables on
   * the other, adds a finding for each pair, and returns the pairing.
   */
  private fun pairWithDrawables(
    legacy: List<InkAspect>,
    migrated: List<InkAspect>,
    tolerances: Tolerances,
    findings: MutableList<Finding>,
  ): AspectMatcher.Result<InkAspect> {
    val result =
      AspectMatcher.matchSimilar(legacy, migrated) { l, m ->
        ImageDiff.compare(l, m, tolerances).verdict == Verdict.MATCHED
      }
    for (match in result.matches) {
      findings += ImageDiff.compare(match.legacy, match.migrated, tolerances)
    }
    return result
  }

  /**
   * The findings of the affordances, the content descriptions, and the Compose semantics of one
   * state: [deciding] when both captures assert a Compose-to-Compose comparison, and [affordances]
   * and [descriptions], which are report-only, otherwise.
   */
  private class SemanticsFindings(
    val deciding: List<Finding>,
    val affordances: List<Finding>,
    val descriptions: List<Finding>,
  )

  /**
   * Compares the affordances and the content descriptions of one state. They are report-only
   * because equivalent View and Compose screens report different affordances and word their
   * descriptions freely (docs/limitation.md, "Affordances do not decide the verdict" and "Content
   * descriptions do not decide the verdict"). When both captures assert a Compose-to-Compose
   * comparison ([composeToCompose]), the same components are on both sides, so those differences
   * cannot occur and the findings decide, with the declared exclusions honored as for any finding
   * that decides (docs/diff.md, "Compose-to-Compose comparisons"). Only then do the captures have
   * Compose semantics ([SemanticsAspect]), which are compared too ([SemanticsDiff]); a capture that
   * has them otherwise is rejected rather than compared as a migration.
   */
  private fun compareSemantics(
    legacy: ScreenState,
    migrated: ScreenState,
    exclusions: List<ExclusionPair>,
    composeToCompose: Boolean,
  ): SemanticsFindings {
    val scope = AnchorScope.of(legacy, migrated)
    val legacySemantics = legacy.aspectsOf<SemanticsAspect>()
    val migratedSemantics = migrated.aspectsOf<SemanticsAspect>()
    if (!composeToCompose) {
      require(legacySemantics.isEmpty() && migratedSemantics.isEmpty()) {
        "Compose semantics are compared only when both captures assert " +
          Comparison.COMPOSE_TO_COMPOSE.jsonName
      }
      val affordances =
        compareAffordances(
          legacy.aspectsOf<AffordanceAspect>(),
          migrated.aspectsOf<AffordanceAspect>(),
          scope,
        )
      val descriptions =
        compareDescriptions(
          legacy.aspectsOf<ContentDescriptionAspect>(),
          migrated.aspectsOf<ContentDescriptionAspect>(),
          scope,
        )
      return SemanticsFindings(emptyList(), affordances, descriptions)
    }

    val legacyOrigins = originsByNodeId(legacy)
    val migratedOrigins = originsByNodeId(migrated)

    val legacyComposeAffordances = ArrayList<AffordanceAspect>()
    val legacyViewAffordances = ArrayList<AffordanceAspect>()
    for (aspect in legacy.aspectsOf<AffordanceAspect>()) {
      if (isViewOrigin(aspect.nodeId, legacyOrigins)) {
        legacyViewAffordances += aspect
      } else {
        legacyComposeAffordances += aspect
      }
    }
    val migratedComposeAffordances = ArrayList<AffordanceAspect>()
    val migratedViewAffordances = ArrayList<AffordanceAspect>()
    for (aspect in migrated.aspectsOf<AffordanceAspect>()) {
      if (isViewOrigin(aspect.nodeId, migratedOrigins)) {
        migratedViewAffordances += aspect
      } else {
        migratedComposeAffordances += aspect
      }
    }

    val legacyComposeDescriptions = ArrayList<ContentDescriptionAspect>()
    val legacyViewDescriptions = ArrayList<ContentDescriptionAspect>()
    for (aspect in legacy.aspectsOf<ContentDescriptionAspect>()) {
      if (isViewOrigin(aspect.nodeId, legacyOrigins)) {
        legacyViewDescriptions += aspect
      } else {
        legacyComposeDescriptions += aspect
      }
    }
    val migratedComposeDescriptions = ArrayList<ContentDescriptionAspect>()
    val migratedViewDescriptions = ArrayList<ContentDescriptionAspect>()
    for (aspect in migrated.aspectsOf<ContentDescriptionAspect>()) {
      if (isViewOrigin(aspect.nodeId, migratedOrigins)) {
        migratedViewDescriptions += aspect
      } else {
        migratedComposeDescriptions += aspect
      }
    }

    val composeAffordances =
      compareAffordances(legacyComposeAffordances, migratedComposeAffordances, scope)
    val viewAffordances = compareAffordances(legacyViewAffordances, migratedViewAffordances, scope)
    val composeDescriptions =
      compareDescriptions(legacyComposeDescriptions, migratedComposeDescriptions, scope)
    val viewDescriptions =
      compareDescriptions(legacyViewDescriptions, migratedViewDescriptions, scope)

    val legacyUnverified = legacy.aspectsOf<UnverifiedAspect>().filter { !it.unobservable }
    val migratedUnverified = migrated.aspectsOf<UnverifiedAspect>().filter { !it.unobservable }
    val semantics =
      compareComposeSemantics(
        legacy,
        migrated,
        legacySemantics,
        migratedSemantics,
        scope,
        legacyUnverified,
        migratedUnverified,
      )
    val deciding =
      ExclusionDiff.apply(
        legacy,
        migrated,
        exclusions,
        composeAffordances + composeDescriptions + semantics,
      )
    return SemanticsFindings(deciding, viewAffordances, viewDescriptions)
  }

  /** Maps each captured node id to its [NodeOrigin], or `null` when none was recorded. */
  private fun originsByNodeId(state: ScreenState): Map<NodeId, NodeOrigin?> {
    if (state.nodes.isEmpty()) return emptyMap()
    val origins = HashMap<NodeId, NodeOrigin?>(state.nodes.size)
    for (node in state.nodes) {
      origins[node.id] = node.origin
    }
    return origins
  }

  /**
   * Whether [nodeId] is known to originate from a View node ([NodeOrigin.VIEW],
   * [NodeOrigin.EMBEDDED_VIEW], or [NodeOrigin.HOST]) rather than a Compose layout node. Synthetic
   * states without node origins (`null`) return `false` so unit tests without [ScreenState.nodes]
   * keep Compose-to-Compose deciding behavior.
   */
  private fun isViewOrigin(nodeId: NodeId, origins: Map<NodeId, NodeOrigin?>): Boolean {
    val origin = origins[nodeId] ?: return false
    return origin != NodeOrigin.COMPOSE
  }

  /**
   * Returns the [NodeId]s that directly host an embedded View (`AndroidView` interop `LayoutNode`s,
   * identified structurally as the [CaptureNode.parentId] of any [NodeOrigin.EMBEDDED_VIEW] node).
   * Their Compose `drawBehind` modifier paints the embedded View itself, so their [DrawableAspect]s
   * stay report-only in Compose-to-Compose rather than failing on embedded View chrome.
   */
  private fun embeddedViewHostIds(state: ScreenState): Set<NodeId> {
    if (state.nodes.isEmpty()) return emptySet()
    val hosts = HashSet<NodeId>()
    for (node in state.nodes) {
      if (node.origin == NodeOrigin.EMBEDDED_VIEW) {
        node.parentId?.let { hosts += it }
      }
    }
    return hosts
  }

  /**
   * Pairs and compares the Compose semantics of one state ([SemanticsDiff]) in 4 steps so unmerged
   * semantics split across an extracted child composable under a merging parent (`mergesDescendants
   * == true`) pair cleanly with the unsplit aspect on the other side:
   * 1. Exact 1:1 matches (`overlapFallback = false`), consuming identical individual aspects.
   * 2. Symmetric merged-subtree pairing (legacy N-vs-1, then migrated 1-vs-N) for remaining
   *    unpaired aspects under a merging root whose merged properties match an overlapping unpaired
   *    aspect on the other side.
   * 3. Regular pairing (`role + actions`, then overlap fallback) on still-unmatched aspects.
   * 4. Unpaired reporting (unverified over unobserved areas, otherwise missing or unexpected).
   */
  private fun compareComposeSemantics(
    legacyState: ScreenState,
    migratedState: ScreenState,
    legacy: List<SemanticsAspect>,
    migrated: List<SemanticsAspect>,
    scope: AnchorScope,
    legacyUnverified: List<UnverifiedAspect>,
    migratedUnverified: List<UnverifiedAspect>,
  ): List<Finding> {
    if (legacy.isEmpty() && migrated.isEmpty()) return emptyList()
    val findings = ArrayList<Finding>()
    val legacyConsumed = BooleanArray(legacy.size)
    val migratedConsumed = BooleanArray(migrated.size)

    // Step 1: Exact 1:1 matches (no overlap fallback).
    val exact =
      AspectMatcher.matchSimilar(
        legacy,
        migrated,
        scope,
        similar = { l, m -> SemanticsDiff.compare(l, m).verdict == Verdict.MATCHED },
        overlapFallback = false,
      )
    for (match in exact.matches) {
      findings += SemanticsDiff.compare(match.legacy, match.migrated)
      legacyConsumed[match.legacyIndex] = true
      migratedConsumed[match.migratedIndex] = true
    }

    // Step 2a: Legacy merged-subtree groups (N-vs-1) against remaining unmatched migrated aspects.
    pairMergedSemanticsGroups(
      groupState = legacyState,
      allGroupAspects = legacy,
      groupConsumed = legacyConsumed,
      singleAspects = migrated,
      singleConsumed = migratedConsumed,
      scope = scope,
      groupIsLegacy = true,
      findings = findings,
    )

    // Step 2b: Migrated merged-subtree groups (1-vs-N) against remaining unmatched legacy aspects.
    pairMergedSemanticsGroups(
      groupState = migratedState,
      allGroupAspects = migrated,
      groupConsumed = migratedConsumed,
      singleAspects = legacy,
      singleConsumed = legacyConsumed,
      scope = scope,
      groupIsLegacy = false,
      findings = findings,
    )

    // Step 3: Regular pairing (role + actions, then overlap fallback) on remaining aspects.
    val remLegacy = ArrayList<SemanticsAspect>()
    for (i in legacy.indices) {
      if (!legacyConsumed[i]) remLegacy += legacy[i]
    }
    val remMigrated = ArrayList<SemanticsAspect>()
    for (j in migrated.indices) {
      if (!migratedConsumed[j]) remMigrated += migrated[j]
    }
    val remaining = AspectMatcher.match(remLegacy, remMigrated, scope, SemanticsDiff::content)
    for (match in remaining.matches) {
      findings += SemanticsDiff.compare(match.legacy, match.migrated)
    }

    // Step 4: Unpaired reporting.
    unpaired(remaining, legacyUnverified, migratedUnverified, findings)
    return findings
  }

  private class MergedSemanticsGroup(val memberIndices: List<Int>, val merged: SemanticsAspect)

  private fun pairMergedSemanticsGroups(
    groupState: ScreenState,
    allGroupAspects: List<SemanticsAspect>,
    groupConsumed: BooleanArray,
    singleAspects: List<SemanticsAspect>,
    singleConsumed: BooleanArray,
    scope: AnchorScope,
    groupIsLegacy: Boolean,
    findings: MutableList<Finding>,
  ) {
    val groups = buildMergedSemanticsGroups(groupState, allGroupAspects, groupConsumed)
    if (groups.isEmpty()) return
    val remSinglePos = ArrayList<Int>()
    val remSingles = ArrayList<SemanticsAspect>()
    for (pos in singleAspects.indices) {
      if (!singleConsumed[pos]) {
        remSinglePos += pos
        remSingles += singleAspects[pos]
      }
    }
    if (remSingles.isEmpty()) return
    val mergedAspects = ArrayList<SemanticsAspect>(groups.size)
    for (group in groups) mergedAspects += group.merged
    val matches =
      if (groupIsLegacy) {
        AspectMatcher.matchSimilar(
          mergedAspects,
          remSingles,
          scope,
          similar = ::mergedSemanticsMatches,
          overlapFallback = false,
        )
      } else {
        AspectMatcher.matchSimilar(
          remSingles,
          mergedAspects,
          scope,
          similar = ::mergedSemanticsMatches,
          overlapFallback = false,
        )
      }
    for (match in matches.matches) {
      val group = groups[if (groupIsLegacy) match.legacyIndex else match.migratedIndex]
      val singlePos = remSinglePos[if (groupIsLegacy) match.migratedIndex else match.legacyIndex]
      findings += SemanticsDiff.compare(match.legacy, match.migrated)
      for (memberIdx in group.memberIndices) {
        groupConsumed[memberIdx] = true
      }
      singleConsumed[singlePos] = true
    }
  }

  private fun mergedSemanticsMatches(legacy: SemanticsAspect, migrated: SemanticsAspect): Boolean =
    (legacy.bounds overlaps migrated.bounds) &&
      SemanticsDiff.compare(legacy, migrated).verdict == Verdict.MATCHED

  /**
   * Builds merging groups among unconsumed [aspects] using [state]'s node parent chain: each
   * unconsumed merging root (`mergesDescendants == true`, `isClearingSemantics == false`) is
   * grouped with all unconsumed non-merging, non-clearing descendant aspects whose path to that
   * root does not cross another merging or clearing boundary.
   */
  private fun buildMergedSemanticsGroups(
    state: ScreenState,
    aspects: List<SemanticsAspect>,
    consumed: BooleanArray,
  ): List<MergedSemanticsGroup> {
    if (state.nodes.isEmpty() || aspects.size < 2) return emptyList()
    val boundaryNodes = HashSet<NodeId>()
    val unconsumedRootByNodeId = HashMap<NodeId, Int>()
    for (i in aspects.indices) {
      val aspect = aspects[i]
      if (aspect.mergesDescendants || aspect.isClearingSemantics) {
        boundaryNodes += aspect.nodeId
        if (!consumed[i] && aspect.mergesDescendants && !aspect.isClearingSemantics) {
          if (aspect.nodeId !in unconsumedRootByNodeId) {
            unconsumedRootByNodeId[aspect.nodeId] = i
          }
        }
      }
    }
    if (unconsumedRootByNodeId.isEmpty()) return emptyList()
    val parentOf = HashMap<NodeId, NodeId?>(state.nodes.size)
    for (node in state.nodes) {
      parentOf[node.id] = node.parentId
    }
    val descendantsByRoot = LinkedHashMap<Int, MutableList<Int>>()
    for (i in aspects.indices) {
      if (consumed[i]) continue
      val aspect = aspects[i]
      if (aspect.mergesDescendants || aspect.isClearingSemantics) continue
      val visited = HashSet<NodeId>()
      visited += aspect.nodeId
      var cursor = parentOf[aspect.nodeId]
      while (cursor != null && visited.add(cursor)) {
        if (cursor in boundaryNodes) {
          val rootIndex = unconsumedRootByNodeId[cursor]
          if (rootIndex != null) {
            val list = descendantsByRoot.getOrPut(rootIndex) { ArrayList() }
            list.add(i)
          }
          break
        }
        cursor = parentOf[cursor]
      }
    }
    if (descendantsByRoot.isEmpty()) return emptyList()
    val groups = ArrayList<MergedSemanticsGroup>(descendantsByRoot.size)
    for ((rootIndex, descendantIndices) in descendantsByRoot) {
      val root = aspects[rootIndex]
      val descendants = ArrayList<SemanticsAspect>(descendantIndices.size)
      val members = ArrayList<Int>(descendantIndices.size + 1)
      members += rootIndex
      for (idx in descendantIndices) {
        descendants += aspects[idx]
        members += idx
      }
      groups += MergedSemanticsGroup(members, SemanticsDiff.merge(root, descendants))
    }
    return groups
  }

  /**
   * Pairs and compares the affordances of one state ([AffordanceDiff]), for the report only unless
   * the comparison is Compose-to-Compose ([compareSemantics]); the toggle states are compared apart
   * by [compareToggles]. An unobserved node does not make an affordance unverified: the affordance
   * comes from the accessibility node, which is observed regardless.
   */
  private fun compareAffordances(
    legacy: List<AffordanceAspect>,
    migrated: List<AffordanceAspect>,
    scope: AnchorScope,
  ): List<Finding> {
    val findings = ArrayList<Finding>()
    val affordances = AspectMatcher.match(legacy, migrated, scope, AffordanceDiff::content)
    for (match in affordances.matches) {
      findings += AffordanceDiff.compare(match.legacy, match.migrated)
    }
    unpaired(affordances, emptyList(), emptyList(), findings)
    return findings
  }

  /**
   * Pairs and compares the content descriptions of one state ([ContentDescriptionDiff]), for the
   * report only unless the comparison is Compose-to-Compose ([compareSemantics]), as affordances
   * are: descriptions are paired by their characters, then by the overlap of their nodes' bounds
   * ([ContentDescriptionDiff.pair]), and never with drawn text; a description left without a
   * partner is missing or unexpected (docs/diff.md, "Content descriptions"). An unobserved node
   * does not make a description unverified: the description comes from the accessibility node,
   * which is observed regardless.
   */
  private fun compareDescriptions(
    legacy: List<ContentDescriptionAspect>,
    migrated: List<ContentDescriptionAspect>,
    scope: AnchorScope,
  ): List<Finding> {
    val result = ContentDescriptionDiff.pair(legacy, migrated, scope)
    val findings = ArrayList<Finding>()
    for (match in result.matches) {
      findings += ContentDescriptionDiff.compare(match.legacy, match.migrated)
    }
    unpaired(result, emptyList(), emptyList(), findings)
    return findings
  }

  /**
   * Returns the [aspects] that show text, and rejects aspects the diff cannot compare: every kind
   * that is not text must be one that another step of the diff compares.
   */
  private fun texts(aspects: List<Aspect>): List<Aspect> {
    val texts = ArrayList<Aspect>()
    for (aspect in aspects) {
      when {
        TextDiff.content(aspect) != null -> texts += aspect
        aspect is UnverifiedAspect ||
          aspect is ExcludedRegionAspect ||
          aspect is AffordanceAspect ||
          aspect is InkAspect ||
          aspect is ContentDescriptionAspect ||
          aspect is SemanticsAspect -> {}
        else -> throw IllegalArgumentException("No diff for the aspect of node ${aspect.nodeId}")
      }
    }
    return texts
  }

  /** Adds a finding for every aspect of [result] left without a partner. */
  private fun unpaired(
    result: AspectMatcher.Result<*>,
    legacyUnverified: List<UnverifiedAspect>,
    migratedUnverified: List<UnverifiedAspect>,
    findings: MutableList<Finding>,
  ) {
    for (aspect in result.unmatchedLegacy) {
      findings +=
        if (overlapsAny(aspect.bounds, migratedUnverified)) {
          Finding.unverified(aspect, null, "the migrated screen could not observe this area")
        } else {
          Finding.missing(aspect)
        }
    }
    for (aspect in result.unmatchedMigrated) {
      findings +=
        if (overlapsAny(aspect.bounds, legacyUnverified)) {
          Finding.unverified(null, aspect, "the legacy screen could not observe this area")
        } else {
          Finding.unexpected(aspect)
        }
    }
  }

  /** Whether [bounds] share an area larger than zero with the bounds of any of [unverified]. */
  private fun overlapsAny(bounds: PxRect, unverified: List<UnverifiedAspect>): Boolean =
    unverified.any {
      bounds overlaps it.bounds
    }
}
