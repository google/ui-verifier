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
import com.google.uiverification.aspect.ExcludedRegionAspect
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.ScreenState
import com.google.uiverification.marker.Skip
import kotlin.math.abs

/**
 * The excluded regions of the two screens, paired: a region of one screen with the region of the
 * other that it overlaps most, or alone.
 *
 * @property legacy the legacy region, or `null` if only the migrated screen declares one here.
 * @property migrated the migrated region, or `null` if only the legacy screen declares one here.
 * @property skipped the categories both regions declare, which the diff leaves out in them;
 *   [Skip.NONE] when the exclusion is not honored: declared on one screen only, or with no category
 *   in common. Such a region is compared as usual, and the report lists it as a warning.
 * @property ignored whether the region was ignored in strict mode; it is then alone in its pair,
 *   with [Skip.NONE], and the report lists it as a violation.
 */
class ExclusionPair(
  val legacy: ExcludedRegionAspect?,
  val migrated: ExcludedRegionAspect?,
  val skipped: Skip,
  val ignored: Boolean = false,
) {
  init {
    require(legacy != null || migrated != null) { "A pair needs at least one region" }
    if (legacy == null || migrated == null) {
      require(skipped.isEmpty) { "A one-sided exclusion cannot skip categories" }
    }
  }

  /** Whether the exclusion is honored: both screens declare it and share a category. */
  val honored: Boolean
    get() = legacy != null && migrated != null && !skipped.isEmpty
}

/**
 * Applies the declared exclusions of two screens to their findings (docs/diff.md, "Declared
 * exclusions").
 *
 * **Pairing.** Each legacy [ExcludedRegionAspect] pairs with the migrated one whose bounds overlap
 * it most, by intersection over union, as images pair by position. A region is honored only when
 * paired, and then only for the categories both declare ([Skip.and]): a candidate cannot hide a
 * difference by adding a marker or an embedded View of a listed class on its screen alone.
 *
 * **Inside a region.** An aspect is inside a region when its node is the region's node or one of
 * its descendants (by `CaptureNode.parentId`). A finding is changed only when its aspects are
 * inside the two regions of one honored pair (or, for an aspect without a partner, inside the
 * region of its screen): its checks of the skipped categories are removed ([category]), and a
 * finding left without checks is removed. So, with [Skip.CONTENT], an aspect of the region left
 * without a partner is not missing or unexpected. Report-only findings (affordances, descriptions)
 * are left as they are.
 *
 * **Frame.** The rectangles of the two regions of a pair are compared as one finding of the two
 * region aspects ([frames]): each edge within the position tolerance for the legacy region's width
 * or height, as image edges are. It is removed like any other finding when the pair skips
 * [Skip.FRAME], which [Skip.ALL] includes; a pair that declares no [Skip.FRAME] is unmatched when
 * one region moved or was resized, even if everything inside is skipped.
 *
 * **Categories.** Every check dimension of a finding belongs to exactly one [Skip] category:
 *
 * | Dimension                                                                       | Category |
 * |---------------------------------------------------------------------------------|----------|
 * | `text`, `text not compared`                                                     | content  |
 * | `fingerprint` (images, drawables), [Diff.IMAGE_DRAWN]                           | content  |
 * | `toggle state`, [ToggleDiff.STATE_NOT_EXPOSED]                                  | content  |
 * | `missing`, `unexpected`, and the reason of an unverified finding                | content  |
 * | `line count`                                                                    | geometry |
 * | `left`, `right`, `top`, `bottom`, `line top`, `first baseline`, `last baseline` | geometry |
 * | `no horizontal position compared`, `no vertical position compared`              | geometry |
 * | `list`                                                                          | geometry |
 * | `color`, `font size`, `font weight`, `italic`, [TextDiff.STYLE_NOT_COMPARED]    | style    |
 * | `opacity`, the style runs ([TextDiff.STYLE_RUNS] and its `run ...` checks)      | style    |
 * | the reason of an unobservable style check (an unobservable image)               | style    |
 * | `region left`, `region top`, `region right`, `region bottom` ([FRAME_EDGES])    | frame    |
 */
internal object ExclusionDiff {

  /** The dimension of the deciding check emitted when an exclusion is not honored on both sides. */
  const val UNPAIRED_EXCLUSION = "unpaired exclusion"

  /** The dimensions of the frame finding of a pair: the edges of the two regions. */
  val FRAME_EDGES: List<String> =
    listOf("region left", "region top", "region right", "region bottom")

  /** The category of each named check dimension; any other is the reason of an unverified one. */
  private val CATEGORIES: Map<String, Skip> =
    mapOf(
      UNPAIRED_EXCLUSION to Skip.FRAME,
      "text" to Skip.CONTENT,
      "text not compared" to Skip.CONTENT,
      ImageDiff.FINGERPRINT to Skip.CONTENT,
      ImageDiff.PERIMETER_FINGERPRINT to Skip.CONTENT,
      Diff.IMAGE_DRAWN to Skip.CONTENT,
      ToggleDiff.TOGGLE_STATE to Skip.CONTENT,
      ToggleDiff.STATE_NOT_EXPOSED to Skip.CONTENT,
      Finding.MISSING to Skip.CONTENT,
      Finding.UNEXPECTED to Skip.CONTENT,
      "line count" to Skip.GEOMETRY,
      "left" to Skip.GEOMETRY,
      "right" to Skip.GEOMETRY,
      "top" to Skip.GEOMETRY,
      "bottom" to Skip.GEOMETRY,
      "line top" to Skip.GEOMETRY,
      "first baseline" to Skip.GEOMETRY,
      "last baseline" to Skip.GEOMETRY,
      "no horizontal position compared" to Skip.GEOMETRY,
      "no vertical position compared" to Skip.GEOMETRY,
      CollectionCheck.LIST to Skip.GEOMETRY,
      CollectionCheck.ORDER to Skip.GEOMETRY,
      "color" to Skip.STYLE,
      "font size" to Skip.STYLE,
      "font weight" to Skip.STYLE,
      "italic" to Skip.STYLE,
      "opacity" to Skip.STYLE,
      TextDiff.STYLE_NOT_COMPARED to Skip.STYLE,
      TextDiff.STYLE_RUNS to Skip.STYLE,
      TextDiff.RUN_COLOR to Skip.STYLE,
      TextDiff.RUN_FONT_SIZE to Skip.STYLE,
      TextDiff.RUN_FONT_WEIGHT to Skip.STYLE,
      TextDiff.RUN_ITALIC to Skip.STYLE,
      AffordanceDiff.ACTIONS to Skip.CONTENT,
      AffordanceDiff.ENABLED to Skip.CONTENT,
      AffordanceDiff.FOCUSED to Skip.CONTENT,
      AffordanceDiff.BOUNDS to Skip.GEOMETRY,
      ContentDescriptionDiff.DESCRIPTION to Skip.CONTENT,
      SemanticsDiff.ROLE to Skip.CONTENT,
      SemanticsDiff.STATE_DESCRIPTION to Skip.CONTENT,
      SemanticsDiff.PROGRESS to Skip.CONTENT,
      SemanticsDiff.ACTIONS to Skip.CONTENT,
      SemanticsDiff.CUSTOM_ACTIONS to Skip.CONTENT,
      SemanticsDiff.MERGES_DESCENDANTS to Skip.CONTENT,
      SemanticsDiff.SELECTED to Skip.CONTENT,
      SemanticsDiff.CLEARS_SEMANTICS to Skip.CONTENT,
      AccessibilityDiff.LABEL to Skip.CONTENT,
      AccessibilityDiff.ROLE to Skip.CONTENT,
      AccessibilityDiff.STATE to Skip.CONTENT,
      AccessibilityDiff.ENABLED to Skip.CONTENT,
      AccessibilityDiff.ACTIONS to Skip.CONTENT,
      AccessibilityDiff.CLICK_LABEL to Skip.CONTENT,
      AccessibilityDiff.LONG_CLICK_LABEL to Skip.CONTENT,
      AccessibilityDiff.CUSTOM_ACTIONS to Skip.CONTENT,
      AccessibilityDiff.HEADING to Skip.CONTENT,
      AccessibilityDiff.LIVE_REGION to Skip.CONTENT,
      AccessibilityDiff.EDITABLE to Skip.CONTENT,
      AccessibilityDiff.FIELD_NAME to Skip.CONTENT,
      AccessibilityDiff.FIELD_VALUE to Skip.CONTENT,
      AccessibilityDiff.PASSWORD to Skip.CONTENT,
      AccessibilityDiff.CONTENT_INVALID to Skip.CONTENT,
      AccessibilityDiff.ERROR to Skip.CONTENT,
      AccessibilityDiff.FOCUS_GROUPING to Skip.CONTENT,
      AccessibilityDiff.MERGED to Skip.CONTENT,
      AccessibilityDiff.VIRTUAL to Skip.CONTENT,
      AccessibilityDiff.TOUCH_TARGET to Skip.GEOMETRY,
      SelectorDiff.MISSING to Skip.CONTENT,
      SelectorDiff.AMBIGUOUS to Skip.CONTENT,
      SelectorDiff.MOVED to Skip.CONTENT,
      SelectorDiff.FOUND to Skip.CONTENT,
      Diff.ROOT_BACKGROUND to Skip.CONTENT,
      Diff.ROOT_SCROLL to Skip.CONTENT,
      FRAME_EDGES[0] to Skip.FRAME,
      FRAME_EDGES[1] to Skip.FRAME,
      FRAME_EDGES[2] to Skip.FRAME,
      FRAME_EDGES[3] to Skip.FRAME,
    )

  /**
   * Returns the category of [check]: from the table above, or, for a check that gives a reason and
   * has no values, [Skip.STYLE] when it is an unobservable style check and [Skip.CONTENT] when it
   * is the reason of an unverified finding.
   */
  fun category(check: Check): Skip {
    CATEGORIES[check.dimension]?.let {
      return it
    }
    val isReason = check.legacy == null && check.migrated == null
    return when {
      isReason && check.verdict == Verdict.UNVERIFIED -> Skip.CONTENT
      isReason && check.verdict == Verdict.UNOBSERVABLE && check.category == Category.STYLE ->
        Skip.STYLE
      else ->
        throw IllegalArgumentException("No exclusion category for the check '${check.dimension}'")
    }
  }

  /**
   * Pairs the excluded regions of [legacy] and [migrated]; in [strict] mode, puts each region alone
   * in an ignored pair.
   */
  fun pair(legacy: ScreenState, migrated: ScreenState, strict: Boolean): List<ExclusionPair> {
    val legacyRegions = legacy.aspectsOf<ExcludedRegionAspect>()
    if (strict) {
      val pairs = ArrayList<ExclusionPair>()
      for (region in legacyRegions) pairs += ExclusionPair(region, null, Skip.NONE, ignored = true)
      for (region in migrated.aspectsOf<ExcludedRegionAspect>()) {
        pairs += ExclusionPair(null, region, Skip.NONE, ignored = true)
      }
      return pairs
    }
    val remaining = ArrayList(migrated.aspectsOf<ExcludedRegionAspect>())
    val pairs = ArrayList<ExclusionPair>()
    for (region in legacyRegions) {
      var best: ExcludedRegionAspect? = null
      var bestOverlap = 0f
      for (candidate in remaining) {
        val overlap = AspectMatcher.iou(region.bounds, candidate.bounds)
        if (overlap > bestOverlap) {
          best = candidate
          bestOverlap = overlap
        }
      }
      if (best == null) {
        pairs += ExclusionPair(region, null, Skip.NONE)
      } else {
        remaining.remove(best)
        pairs += ExclusionPair(region, best, region.skip and best.skip)
      }
    }
    for (region in remaining) pairs += ExclusionPair(null, region, Skip.NONE)
    return pairs
  }

  /**
   * Returns one finding per pair of [pairs] with a region on both screens, which compares the edges
   * of the two regions within [tolerances] (see **Frame** above). [apply] removes it when the pair
   * skips [Skip.FRAME].
   */
  fun frames(pairs: List<ExclusionPair>, tolerances: Tolerances): List<Finding> {
    val findings = ArrayList<Finding>()
    for (pair in pairs) {
      val legacy = pair.legacy ?: continue
      val migrated = pair.migrated ?: continue
      val l = legacy.bounds
      val m = migrated.bounds
      val horizontal = tolerances.position(l.width)
      val vertical = tolerances.position(l.height)
      val checks =
        listOf(
          edge(FRAME_EDGES[0], l.left, m.left, horizontal),
          edge(FRAME_EDGES[1], l.top, m.top, vertical),
          edge(FRAME_EDGES[2], l.right, m.right, horizontal),
          edge(FRAME_EDGES[3], l.bottom, m.bottom, vertical),
        )
      findings += Finding(legacy, migrated, checks)
    }
    return findings
  }

  /**
   * Returns one deciding [Verdict.UNMATCHED] finding per non-ignored pair of [pairs] that is not
   * honored (declared on one screen only, or with no category in common). Both screens must declare
   * an exclusion symmetrically for it to pass.
   */
  fun unhonored(pairs: List<ExclusionPair>): List<Finding> {
    val findings = ArrayList<Finding>()
    for (pair in pairs) {
      if (pair.honored || pair.ignored) continue
      val legacyLabel = pair.legacy?.let { skipName(it.skip) } ?: "none"
      val migratedLabel = pair.migrated?.let { skipName(it.skip) } ?: "none"
      val check =
        Check(UNPAIRED_EXCLUSION, Verdict.UNMATCHED, legacyLabel, migratedLabel, Category.COMPONENT)
      findings += Finding(pair.legacy, pair.migrated, listOf(check))
    }
    return findings
  }

  private fun skipName(skip: Skip): String = if (skip == Skip.ALL) "ALL" else skip.toString()

  private fun edge(dimension: String, legacy: Float, migrated: Float, tolerance: Float) =
    Check(
      dimension,
      if (abs(legacy - migrated) <= tolerance) Verdict.MATCHED else Verdict.UNMATCHED,
      legacy.toString(),
      migrated.toString(),
    )

  /**
   * Returns [findings] with the checks of the categories that the honored [pairs] skip removed, and
   * the findings left without checks removed.
   */
  fun apply(
    legacy: ScreenState,
    migrated: ScreenState,
    pairs: List<ExclusionPair>,
    findings: List<Finding>,
  ): List<Finding> {
    val honored = pairs.filter { it.honored }
    if (honored.isEmpty()) return findings
    val legacyParents = parents(legacy)
    val migratedParents = parents(migrated)
    val result = ArrayList<Finding>()
    for (finding in findings) {
      var skipped = Skip.NONE
      for (pair in honored) {
        // An honored pair has both regions (ExclusionPair.honored).
        val legacyRegion = checkNotNull(pair.legacy) { "An honored region has a legacy side" }
        val migratedRegion = checkNotNull(pair.migrated) { "An honored region has a migrated side" }
        val l = finding.legacy
        val m = finding.migrated
        val inLegacy = l == null || inside(l, legacyRegion, legacyParents)
        val inMigrated = m == null || inside(m, migratedRegion, migratedParents)
        if (inLegacy && inMigrated) skipped = skipped or pair.skipped
      }
      if (skipped.isEmpty) {
        result += finding
        continue
      }
      val checks = finding.checks.filter { category(it) !in skipped }
      if (checks.isNotEmpty()) result += Finding(finding.legacy, finding.migrated, checks)
    }
    return result
  }

  private fun parents(state: ScreenState): Map<NodeId, NodeId?> {
    val parents = HashMap<NodeId, NodeId?>()
    for (node in state.nodes) parents[node.id] = node.parentId
    return parents
  }

  /** Whether the node of [aspect] is the node of [region] or one of its descendants. */
  private fun inside(
    aspect: Aspect,
    region: ExcludedRegionAspect,
    parents: Map<NodeId, NodeId?>,
  ): Boolean {
    var current: NodeId? = aspect.nodeId
    while (current != null) {
      if (current == region.nodeId) return true
      current = parents[current]
    }
    return false
  }
}
