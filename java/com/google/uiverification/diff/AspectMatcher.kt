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
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.ScreenState
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlin.math.sqrt

/**
 * Pairs the aspects of a legacy capture with the aspects of a migrated capture.
 *
 * The caller passes the aspects that may be paired with each other and a function that returns what
 * each aspect shows, its content: for example the characters of every aspect that shows text,
 * whatever its kind, or the actions that an element offers. The matcher only compares contents with
 * `equals` ([match]), or with a predicate the caller passes for contents that are the same within a
 * tolerance, such as image fingerprints ([matchSimilar]), and has no rule of its own for any kind
 * of content. Nothing about the toolkit, widget, class, or kind that produced an aspect is used
 * (overview.md R4, P4): aspects are paired by what they show and where.
 *
 * Content is not an identifier: one screen can show the same content many times, such as the same
 * "Delete" label on every row of a list. Positions decide which of those aspects pair.
 *
 * Pairing runs in two rounds:
 * 1. **Equal content.** Aspects with equal content are paired however far apart they are, even when
 *    their bounds do not overlap, so that content that moved is reported as one pair whose position
 *    differs, not as a missing and an unexpected aspect. When the content occurs more than once,
 *    the pairing chosen is the one with the smallest total distance between the centers of their
 *    bounds, and among such pairings the one that keeps capture order best (see [match]). A
 *    smallest total distance keeps repeated content apart: when the migrated rows of a list are all
 *    moved by the same offset, pairing each row with itself is never farther in total than any
 *    other pairing (triangle inequality), however large the offset. When the offset is exactly a
 *    multiple of the rows' spacing, both pairings are as far, and capture order picks each row's
 *    own. When one side shows the content fewer times, the aspects left over go to round 2.
 * 2. **Overlap.** The aspects left over are paired when the intersection over union of their bounds
 *    is at least [MIN_IOU] although their contents differ, so that changed content at the same
 *    place is reported as one difference instead of a missing and an unexpected aspect. Such a pair
 *    always differs in its content, so this round changes how a difference is reported, never
 *    whether it is.
 *
 * Texts take two more steps, with the same property ([match] with a whole content and a
 * [Neighborhood]): between the rounds, the texts left over pair by their whole text, before an
 * ellipsis cut it; and round 2 also follows a legacy text moved by the median shift of the texts
 * already paired in its nearest container.
 *
 * What is left is unmatched: missing from the migrated screen, or unexpected on it.
 *
 * Aspects are tracked by their index in the input lists, never by `equals`, which includes
 * report-only values.
 *
 * Repeated content can be scoped by the rows it belongs to: given an [AnchorScope], round 1 first
 * pairs equal (or similar) aspects whose anchors are paired, for example the "Delete" label of the
 * row titled "Alpha" with the label of the row titled "Alpha" on the other screen, wherever that
 * row moved, and then the rest as above (docs/diff.md, "Repeated content").
 */
object AspectMatcher {

  /**
   * The least intersection over union (shared area over the area the two cover together) for round
   * 2 to pair aspects whose contents differ. At 0.5 the shared area is at least half of the area
   * the two cover together, so each aspect covers most of the other.
   */
  const val MIN_IOU = 0.5f

  /**
   * The step that center distances are rounded to before they are added up in round 1, in pixels.
   * It is far below the position precision of any aspect, and it makes equal distances compare
   * equal, so that capture order breaks the tie and not the rounding of floating point sums.
   */
  const val DISTANCE_STEP_PX = 0.001f

  /** A legacy aspect and the migrated aspect it is paired with. */
  class Match<out T : Aspect>(
    val legacy: T,
    val migrated: T,
    val legacyIndex: Int = -1,
    val migratedIndex: Int = -1,
  )

  /**
   * @property matches the pairs, round 1 first; each round in order of the legacy aspects.
   * @property unmatchedLegacy the legacy aspects without a pair, in input order.
   * @property unmatchedMigrated the migrated aspects without a pair, in input order.
   */
  class Result<out T : Aspect>(
    val matches: List<Match<T>>,
    val unmatchedLegacy: List<T>,
    val unmatchedMigrated: List<T>,
  )

  /**
   * Pairs [legacy] with [migrated], both in capture order: the order in which the capture visits
   * the nodes of the tree (pre-order), not an order by position. Siblings come in the order the
   * screen declares them, so the rows of a list usually come in the same order on both sides.
   *
   * @param content what an aspect shows; round 1 pairs only aspects with equal contents.
   */
  fun <T : Aspect> match(legacy: List<T>, migrated: List<T>, content: (T) -> Any): Result<T> =
    match(legacy, migrated, AnchorScope.NONE, content)

  /**
   * Pairs [legacy] with [migrated] as [match] does, except that round 1 pairs the aspects of each
   * pair of anchors of [scope] with each other first ([AnchorScope]).
   */
  fun <T : Aspect> match(
    legacy: List<T>,
    migrated: List<T>,
    scope: AnchorScope,
    content: (T) -> Any,
  ): Result<T> = match(legacy, migrated, scope, content, { null }, Neighborhood.NONE)

  /**
   * Pairs [legacy] with [migrated] as [match] does, with two more steps:
   * - **Whole content.** Between rounds 1 and 2, the aspects left over are paired when their
   *   [whole] contents are equal and not `null`, as round 1 pairs equal contents. The whole content
   *   of a text is the text before an ellipsis cut it, so a text that one screen ellipsizes and the
   *   other wraps or cuts elsewhere is one pair whose characters differ.
   * - **Moved with its neighbors.** Round 2 also takes the overlap of a legacy aspect moved by the
   *   offset of its neighbors ([Neighborhood]): the median shift of the aspects paired so far
   *   inside the nearest legacy node, the aspect's own or an ancestor, that holds any. A text that
   *   changed and moved with the rest of its card is then one pair whose characters differ.
   *
   * Like round 2, both steps pair only aspects whose contents differ, so they change how a
   * difference is reported, never whether it is.
   */
  fun <T : Aspect> match(
    legacy: List<T>,
    migrated: List<T>,
    scope: AnchorScope,
    content: (T) -> Any,
    whole: (T) -> Any?,
    neighborhood: Neighborhood,
  ): Result<T> {
    val pairing = Pairing(legacy.size, migrated.size)
    pairEqualContent(legacy, migrated, content, scope, pairing)
    pairWholeContent(legacy, migrated, whole, scope, pairing)
    val matches = ArrayList<Match<T>>()
    for ((i, j) in pairing.migratedIndexOf.withIndex()) {
      if (j >= 0) matches += Match(legacy[i], migrated[j], i, j)
    }
    matches += pairOverlapping(legacy, migrated, pairing, neighborhood)
    return Result(
      matches,
      legacy.filterIndexed { i, _ -> !pairing.isLegacyPaired(i) },
      migrated.filterIndexed { j, _ -> !pairing.isMigratedPaired(j) },
    )
  }

  /**
   * The parent chain of the legacy nodes, for round 2 of [match] to follow an aspect that moved
   * with its neighbors. The neighbors of a legacy aspect are the aspects paired before round 2
   * inside its nearest node, itself or an ancestor, that holds any paired aspect: the nearest
   * container whose content the matcher already followed. Their offset is the median, on each axis,
   * of the shift from each legacy center to its partner's, so one neighbor that moved alone does
   * not decide it.
   */
  class Neighborhood(private val parents: Map<NodeId, NodeId?>) {

    /** The node [id] and its ancestors, nearest first. */
    internal fun chain(id: NodeId): List<NodeId> {
      val seen = LinkedHashSet<NodeId>()
      var current: NodeId? = id
      while (current != null && seen.add(current)) {
        current = parents[current]
      }
      return seen.toList()
    }

    companion object {
      /** No tree: round 2 takes the overlap of the aspects where they are. */
      val NONE = Neighborhood(emptyMap())

      /** The parent chain of the nodes of a legacy state. */
      fun of(legacy: ScreenState): Neighborhood =
        Neighborhood(legacy.nodes.associate { it.id to it.parentId })
    }
  }

  /**
   * Pairs [legacy] with [migrated] as [match] does, for aspects whose contents are compared within
   * a tolerance rather than for equality, such as image fingerprints. Round 1 pairs aspects for
   * which [similar] holds: it makes as many such pairs as it can, and among those pairings it takes
   * the one with the smallest total distance between the centers, capture order breaking ties.
   * Round 2 is the same as in [match]. As in [match], the aspects of paired anchors of [scope] are
   * paired with each other first.
   *
   * [similar] need not be transitive: two aspects may each be similar to a third and not to each
   * other, which is why the contents are not grouped as in [match].
   */
  fun <T : Aspect> matchSimilar(
    legacy: List<T>,
    migrated: List<T>,
    similar: (T, T) -> Boolean,
  ): Result<T> = matchSimilar(legacy, migrated, AnchorScope.NONE, similar)

  /**
   * Pairs [legacy] with [migrated] as [matchSimilar] does, scoped by the anchors of [scope]. When
   * [overlapFallback] is `false`, only Round 1 (similar content) runs and Round 2 overlap pairing
   * is skipped.
   */
  fun <T : Aspect> matchSimilar(
    legacy: List<T>,
    migrated: List<T>,
    scope: AnchorScope,
    similar: (T, T) -> Boolean,
    overlapFallback: Boolean = true,
  ): Result<T> {
    val pairing = Pairing(legacy.size, migrated.size)
    for ((legacyIndices, migratedIndices) in scoped(legacy, migrated, scope)) {
      pairSimilar(legacy, legacyIndices, migrated, migratedIndices, similar, pairing)
    }
    pairSimilar(
      legacy,
      unpairedLegacy(legacy.indices.toList(), pairing),
      migrated,
      unpairedMigrated(migrated.indices.toList(), pairing),
      similar,
      pairing,
    )
    val matches = ArrayList<Match<T>>()
    for ((i, j) in pairing.migratedIndexOf.withIndex()) {
      if (j >= 0) matches += Match(legacy[i], migrated[j], i, j)
    }
    if (overlapFallback) {
      matches += pairOverlapping(legacy, migrated, pairing)
    }
    return Result(
      matches,
      legacy.filterIndexed { i, _ -> !pairing.isLegacyPaired(i) },
      migrated.filterIndexed { j, _ -> !pairing.isMigratedPaired(j) },
    )
  }

  /**
   * Round 1 of [matchSimilar]. A pair that is not similar costs more than all similar pairs
   * together, so the assignment first makes as many similar pairs as it can; the pairs it had to
   * make between aspects that are not similar are dropped.
   */
  private fun <T : Aspect> pairSimilar(
    legacy: List<T>,
    legacyIndices: List<Int>,
    migrated: List<T>,
    migratedIndices: List<Int>,
    similar: (T, T) -> Boolean,
    pairing: Pairing,
  ) {
    val allowed =
      Array(legacyIndices.size) { r ->
        BooleanArray(migratedIndices.size) { c ->
          similar(legacy[legacyIndices[r]], migrated[migratedIndices[c]])
        }
      }
    var sumRowMax = 0L
    for (r in legacyIndices.indices) {
      var rowMax = 0L
      for (c in migratedIndices.indices) {
        if (allowed[r][c]) {
          rowMax =
            maxOf(rowMax, cost(legacy[legacyIndices[r]], migrated[migratedIndices[c]], r, c).first)
        }
      }
      sumRowMax =
        if (Long.MAX_VALUE / 4 - sumRowMax > rowMax) sumRowMax + rowMax else Long.MAX_VALUE / 4
    }
    val notSimilar = sumRowMax + 1L
    val assignment =
      assign(legacyIndices.size, migratedIndices.size) { r, c ->
        if (allowed[r][c]) cost(legacy[legacyIndices[r]], migrated[migratedIndices[c]], r, c)
        else Pair(notSimilar, 0L)
      }
    for ((r, c) in assignment.withIndex()) {
      if (c >= 0 && allowed[r][c]) pairing.pair(legacyIndices[r], migratedIndices[c])
    }
  }

  /**
   * For each pair of anchors of [scope], the indices in [legacy] and [migrated] of the aspects
   * belonging to those anchors, when both sides have at least one.
   */
  private fun <T : Aspect> scoped(
    legacy: List<T>,
    migrated: List<T>,
    scope: AnchorScope,
  ): List<Pair<List<Int>, List<Int>>> =
    scoped(legacy, legacy.indices.toList(), migrated, migrated.indices.toList(), scope)

  /**
   * Same as the three-argument [scoped], restricted to the subset of indices [legacyIndices]
   * (within [legacy]) and [migratedIndices] (within [migrated]), such as the subset of aspects that
   * share one content key in [pairEqualContent].
   */
  private fun <T : Aspect> scoped(
    legacy: List<T>,
    legacyIndices: List<Int>,
    migrated: List<T>,
    migratedIndices: List<Int>,
    scope: AnchorScope,
  ): List<Pair<List<Int>, List<Int>>> {
    require(legacyIndices.all { it in legacy.indices }) {
      "legacyIndices out of range for legacy size ${legacy.size}: $legacyIndices"
    }
    require(migratedIndices.all { it in migrated.indices }) {
      "migratedIndices out of range for migrated size ${migrated.size}: $migratedIndices"
    }
    val groups = ArrayList<Pair<List<Int>, List<Int>>>()
    for ((legacyAnchor, migratedAnchor) in scope.pairs) {
      val l = legacyIndices.filter { scope.legacyAnchor(legacy[it]) == legacyAnchor }
      val m = migratedIndices.filter { scope.migratedAnchor(migrated[it]) == migratedAnchor }
      if (l.isNotEmpty() && m.isNotEmpty()) groups += Pair(l, m)
    }
    return groups
  }

  private fun unpairedLegacy(indices: List<Int>, pairing: Pairing): List<Int> = indices.filter {
    !pairing.isLegacyPaired(it)
  }

  private fun unpairedMigrated(indices: List<Int>, pairing: Pairing): List<Int> = indices.filter {
    !pairing.isMigratedPaired(it)
  }

  /**
   * Which legacy aspect is paired with which migrated aspect, by their indices in the input lists.
   */
  private class Pairing(legacyCount: Int, migratedCount: Int) {
    /** For each legacy index, the migrated index it is paired with, or -1. */
    val migratedIndexOf = IntArray(legacyCount) { -1 }
    private val migratedPaired = BooleanArray(migratedCount)

    fun isLegacyPaired(legacyIndex: Int): Boolean = migratedIndexOf[legacyIndex] >= 0

    fun isMigratedPaired(migratedIndex: Int): Boolean = migratedPaired[migratedIndex]

    fun pair(legacyIndex: Int, migratedIndex: Int) {
      migratedIndexOf[legacyIndex] = migratedIndex
      migratedPaired[migratedIndex] = true
    }
  }

  /** Round 1: pairs aspects with equal contents, in [pairing]. */
  private fun <T : Aspect> pairEqualContent(
    legacy: List<T>,
    migrated: List<T>,
    content: (T) -> Any,
    scope: AnchorScope,
    pairing: Pairing,
  ) {
    val migratedIndicesByContent = indicesByContent(migrated, content)
    for ((shown, legacyIndices) in indicesByContent(legacy, content)) {
      val migratedIndices = migratedIndicesByContent[shown] ?: continue
      for ((l, m) in scoped(legacy, legacyIndices, migrated, migratedIndices, scope)) {
        pairByLeastTotalDistance(legacy, l, migrated, m, pairing)
      }
      pairByLeastTotalDistance(
        legacy,
        unpairedLegacy(legacyIndices, pairing),
        migrated,
        unpairedMigrated(migratedIndices, pairing),
        pairing,
      )
    }
  }

  /** Returns the indices of [aspects] grouped by their content, each group in input order. */
  private fun <T : Aspect> indicesByContent(
    aspects: List<T>,
    content: (T) -> Any,
  ): Map<Any, List<Int>> {
    val indices = LinkedHashMap<Any, MutableList<Int>>()
    for ((i, aspect) in aspects.withIndex()) {
      val group = indices.getOrPut(content(aspect)) { ArrayList() }
      group.add(i)
    }
    return indices
  }

  /**
   * The whole-content step of [match]: pairs the aspects left over by round 1 whose [whole]
   * contents are equal and not `null`, as round 1 pairs equal contents.
   */
  private fun <T : Aspect> pairWholeContent(
    legacy: List<T>,
    migrated: List<T>,
    whole: (T) -> Any?,
    scope: AnchorScope,
    pairing: Pairing,
  ) {
    val legacyByWhole =
      wholeIndices(legacy, unpairedLegacy(legacy.indices.toList(), pairing), whole)
    val migratedByWhole =
      wholeIndices(migrated, unpairedMigrated(migrated.indices.toList(), pairing), whole)
    for ((shown, legacyIndices) in legacyByWhole) {
      val migratedIndices = migratedByWhole[shown] ?: continue
      for ((l, m) in scoped(legacy, legacyIndices, migrated, migratedIndices, scope)) {
        pairByLeastTotalDistance(legacy, l, migrated, m, pairing)
      }
      pairByLeastTotalDistance(
        legacy,
        unpairedLegacy(legacyIndices, pairing),
        migrated,
        unpairedMigrated(migratedIndices, pairing),
        pairing,
      )
    }
  }

  /** The [indices] of [aspects] whose [whole] content is not `null`, grouped by it. */
  private fun <T : Aspect> wholeIndices(
    aspects: List<T>,
    indices: List<Int>,
    whole: (T) -> Any?,
  ): Map<Any, List<Int>> {
    val grouped = LinkedHashMap<Any, MutableList<Int>>()
    for (i in indices) {
      val key = whole(aspects[i]) ?: continue
      val group = grouped.getOrPut(key) { ArrayList() }
      group.add(i)
    }
    return grouped
  }

  /**
   * Pairs the legacy aspects at [legacyIndices] with the migrated aspects at [migratedIndices], all
   * with one content, so that min(sizes) pairs are made with the smallest total center distance,
   * capture order breaking ties (see [cost]).
   */
  private fun <T : Aspect> pairByLeastTotalDistance(
    legacy: List<T>,
    legacyIndices: List<Int>,
    migrated: List<T>,
    migratedIndices: List<Int>,
    pairing: Pairing,
  ) {
    val assignment =
      assign(legacyIndices.size, migratedIndices.size) { legacyRank, migratedRank ->
        cost(
          legacy[legacyIndices[legacyRank]],
          migrated[migratedIndices[migratedRank]],
          legacyRank,
          migratedRank,
        )
      }
    for ((legacyRank, migratedRank) in assignment.withIndex()) {
      if (migratedRank < 0) continue
      pairing.pair(legacyIndices[legacyRank], migratedIndices[migratedRank])
    }
  }

  /**
   * Round 2: pairs the aspects left over whose bounds overlap by at least [MIN_IOU], larger overlap
   * first. With a [neighborhood], a legacy aspect's overlap is also taken moved by the offset of
   * its neighbors ([Neighborhood]), and the larger of the two counts. Returns the pairs in order of
   * the legacy aspects.
   */
  private fun <T : Aspect> pairOverlapping(
    legacy: List<T>,
    migrated: List<T>,
    pairing: Pairing,
    neighborhood: Neighborhood = Neighborhood.NONE,
  ): List<Match<T>> {
    val offsets = neighborOffsets(legacy, migrated, pairing, neighborhood)
    val candidates = ArrayList<Candidate>()
    for (i in legacy.indices) {
      if (pairing.isLegacyPaired(i)) continue
      val offset = offsets[i]
      val moved = offset?.let { legacy[i].bounds.moved(it.dx, it.dy) }
      for (j in migrated.indices) {
        if (pairing.isMigratedPaired(j)) continue
        val m = migrated[j].bounds
        val inPlace = iou(legacy[i].bounds, m)
        val shifted = if (moved != null) iou(moved, m) else 0f
        // The distance that breaks ties is measured from the bounds that gave the overlap.
        val from = if (moved != null && shifted > inPlace) moved else legacy[i].bounds
        val overlap = maxOf(inPlace, shifted)
        if (overlap < MIN_IOU) continue
        candidates += Candidate(i, j, overlap, centerDistance(from, m))
      }
    }
    candidates.sort()
    val overlapping = ArrayList<Candidate>()
    for (c in candidates) {
      if (pairing.isLegacyPaired(c.legacyIndex) || pairing.isMigratedPaired(c.migratedIndex)) {
        continue
      }
      pairing.pair(c.legacyIndex, c.migratedIndex)
      overlapping += c
    }
    overlapping.sortBy { it.legacyIndex }
    return overlapping.map {
      Match(legacy[it.legacyIndex], migrated[it.migratedIndex], it.legacyIndex, it.migratedIndex)
    }
  }

  /** How far a migrated aspect's center is from its legacy aspect's, in pixels. */
  private data class Shift(val dx: Float, val dy: Float)

  /**
   * For each unpaired legacy aspect, the offset `(dx, dy)` of its neighbors in [neighborhood]
   * ([Neighborhood]), or `null` when it has none or the offset is zero.
   */
  private fun <T : Aspect> neighborOffsets(
    legacy: List<T>,
    migrated: List<T>,
    pairing: Pairing,
    neighborhood: Neighborhood,
  ): Array<Shift?> {
    val offsets = arrayOfNulls<Shift>(legacy.size)
    if (neighborhood === Neighborhood.NONE) return offsets
    // The shifts of the pairs made so far, by every node that holds their legacy aspect.
    val shiftsByNode = HashMap<NodeId, MutableList<Shift>>()
    for ((i, j) in pairing.migratedIndexOf.withIndex()) {
      if (j < 0) continue
      val l = legacy[i].bounds
      val m = migrated[j].bounds
      val shift =
        Shift(
          (m.left + m.right - l.left - l.right) / 2f,
          (m.top + m.bottom - l.top - l.bottom) / 2f,
        )
      for (node in neighborhood.chain(legacy[i].nodeId)) {
        val shifts = shiftsByNode.getOrPut(node) { ArrayList() }
        shifts.add(shift)
      }
    }
    for (i in legacy.indices) {
      if (pairing.isLegacyPaired(i)) continue
      for (node in neighborhood.chain(legacy[i].nodeId)) {
        val shifts = shiftsByNode[node] ?: continue
        val dx = median(shifts.map { it.dx })
        val dy = median(shifts.map { it.dy })
        if (dx != 0f || dy != 0f) offsets[i] = Shift(dx, dy)
        break
      }
    }
    return offsets
  }

  /** The median of [values]: the middle value, or the mean of the two middle values. */
  private fun median(values: List<Float>): Float {
    val sorted = values.sorted()
    val middle = sorted.size / 2
    return if (sorted.size % 2 == 1) sorted[middle] else (sorted[middle - 1] + sorted[middle]) / 2f
  }

  /**
   * The cost of pairing the [legacyRank]-th legacy aspect of one content with its [migratedRank]-th
   * migrated aspect, ranks counted in capture order: the rounded center distance first, then how
   * far apart the two ranks are. The ranks only decide among pairings whose total distances are
   * equal after rounding, where distance cannot choose; they then pair the k-th occurrence on one
   * side with the k-th on the other.
   */
  private fun cost(
    legacy: Aspect,
    migrated: Aspect,
    legacyRank: Int,
    migratedRank: Int,
  ): Pair<Long, Long> =
    Pair(
      (centerDistance(legacy.bounds, migrated.bounds) / DISTANCE_STEP_PX).roundToLong(),
      abs(legacyRank - migratedRank).toLong(),
    )

  /**
   * Returns, for each of [rows] rows, the column it is assigned to, or -1, such that min([rows],
   * [columns]) pairs are made and the sum of [cost] is smallest, comparing costs by their first
   * component and then by their second (the Hungarian algorithm, O(rows² × columns)).
   */
  internal fun assign(rows: Int, columns: Int, cost: (Int, Int) -> Pair<Long, Long>): IntArray {
    if (rows > columns) {
      val transposed = assign(columns, rows) { c, r -> cost(r, c) }
      val result = IntArray(rows) { -1 }
      for ((c, r) in transposed.withIndex()) if (r >= 0) result[r] = c
      return result
    }
    // Lexicographic 2-tier potentials (u1, u2) and (v1, v2) avoid multiplying first * scale, so
    // large distances or large item counts never overflow 64-bit integers.
    val first = Array(rows) { LongArray(columns) }
    val second = Array(rows) { LongArray(columns) }
    for (r in 0 until rows) {
      for (c in 0 until columns) {
        val (f, s) = cost(r, c)
        first[r][c] = f
        second[r][c] = s
      }
    }
    val u1 = LongArray(rows + 1)
    val u2 = LongArray(rows + 1)
    val v1 = LongArray(columns + 1)
    val v2 = LongArray(columns + 1)
    val rowOf = IntArray(columns + 1)
    val way = IntArray(columns + 1)
    for (r in 1..rows) {
      rowOf[0] = r
      var c0 = 0
      val minTo1 = LongArray(columns + 1) { Long.MAX_VALUE }
      val minTo2 = LongArray(columns + 1) { Long.MAX_VALUE }
      val used = BooleanArray(columns + 1)
      do {
        used[c0] = true
        val r0 = rowOf[c0]
        var delta1 = Long.MAX_VALUE
        var delta2 = Long.MAX_VALUE
        var c1 = 0
        for (c in 1..columns) {
          if (used[c]) continue
          val red1 = first[r0 - 1][c - 1] - u1[r0] - v1[c]
          val red2 = second[r0 - 1][c - 1] - u2[r0] - v2[c]
          if (red1 < minTo1[c] || (red1 == minTo1[c] && red2 < minTo2[c])) {
            minTo1[c] = red1
            minTo2[c] = red2
            way[c] = c0
          }
          if (minTo1[c] < delta1 || (minTo1[c] == delta1 && minTo2[c] < delta2)) {
            delta1 = minTo1[c]
            delta2 = minTo2[c]
            c1 = c
          }
        }
        for (c in 0..columns) {
          if (used[c]) {
            u1[rowOf[c]] += delta1
            u2[rowOf[c]] += delta2
            v1[c] -= delta1
            v2[c] -= delta2
          } else {
            minTo1[c] -= delta1
            minTo2[c] -= delta2
          }
        }
        c0 = c1
      } while (rowOf[c0] != 0)
      do {
        val c1 = way[c0]
        rowOf[c0] = rowOf[c1]
        c0 = c1
      } while (c0 != 0)
    }
    val result = IntArray(rows) { -1 }
    for (c in 1..columns) if (rowOf[c] != 0) result[rowOf[c] - 1] = c - 1
    return result
  }

  /** A possible round 2 pair; larger overlap first, then nearer centers, then input order. */
  private class Candidate(
    val legacyIndex: Int,
    val migratedIndex: Int,
    val overlap: Float,
    val distance: Float,
  ) : Comparable<Candidate> {
    override fun compareTo(other: Candidate): Int =
      compareValuesBy(
        this,
        other,
        { -it.overlap },
        { it.distance },
        { it.legacyIndex },
        { it.migratedIndex },
      )
  }

  /** The shared area of [a] and [b] over the area they cover together, from 0 to 1. */
  internal fun iou(a: PxRect, b: PxRect): Float {
    val w = minOf(a.right, b.right) - maxOf(a.left, b.left)
    val h = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
    if (w <= 0f || h <= 0f) return 0f
    val shared = w * h
    return shared / (a.width * a.height + b.width * b.height - shared)
  }

  /** The distance between the centers of [a] and [b], in pixels. */
  internal fun centerDistance(a: PxRect, b: PxRect): Float {
    val dx = (a.left + a.right - b.left - b.right) / 2f
    val dy = (a.top + a.bottom - b.top - b.bottom) / 2f
    return sqrt(dx * dx + dy * dy)
  }
}
