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
import com.google.uiverification.aspect.CaptureNode
import com.google.uiverification.aspect.ImageAspect
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.ReportOnly
import com.google.uiverification.aspect.ScreenState
import kotlin.math.hypot

/**
 * The lists of one screen state and their entries, from the accessibility collection contract alone
 * (docs/diff.md, "Lists and their entries").
 *
 * - A **list** is a node that describes itself as a collection ([CaptureNode.collection]): a
 *   `RecyclerView`, `ListView`, `GridView`, `TabLayout`, the menu of a `BottomNavigationView`, a
 *   `RadioGroup`; a `LazyColumn`, `LazyRow`, `LazyVerticalGrid`, and a `selectableGroup` such as a
 *   `TabRow` or a `NavigationBar`. No class name is read: the node says so in its node info.
 * - An **entry** of a list is a node that describes itself as a collection item
 *   ([CaptureNode.collectionItem]) whose nearest list is that list. A list none of whose nodes do
 *   (the items of a `RecyclerView` or a `LazyColumn` describe themselves only while an
 *   accessibility service runs) has its child nodes as its entries.
 * - A node is **inside** a list when the list is above it in the node tree. The list node itself is
 *   not inside it: a background drawn by a `LazyColumn` is not content of its rows. A node is
 *   inside an entry when it is the entry or below it.
 */
class Collections
private constructor(
  /** The lists, in capture order. */
  val lists: List<CaptureNode>,
  /** The entries of each list, in capture order. */
  val entries: Map<NodeId, List<CaptureNode>>,
  private val parents: Map<NodeId, NodeId?>,
  private val listIds: Set<NodeId>,
  /** The list of each entry. */
  private val listOfEntry: Map<NodeId, NodeId>,
) {

  /** The lists that hold the node of [aspect], the nearest first; empty if it is in none. */
  fun listsOf(aspect: Aspect): List<NodeId> = listsAbove(aspect.nodeId)

  /** The entry of [list] that holds the node of [aspect], or `null`. */
  fun entryOf(aspect: Aspect, list: NodeId): NodeId? = entryIn(aspect.nodeId, list)

  /** The entry of its nearest list that holds each node, for the nodes in a list and an entry. */
  val entryOfNode: Map<NodeId, NodeId> by lazy {
    val result = HashMap<NodeId, NodeId>()
    for (id in parents.keys) {
      val list = listsAbove(id).firstOrNull() ?: continue
      val entry = entryIn(id, list) ?: continue
      result[id] = entry
    }
    result
  }

  private fun listsAbove(id: NodeId): List<NodeId> {
    val result = ArrayList<NodeId>()
    var parent = parents[id]
    while (parent != null) {
      if (parent in listIds) result += parent
      parent = parents[parent]
    }
    return result
  }

  private fun entryIn(id: NodeId, list: NodeId): NodeId? {
    var node: NodeId? = id
    while (node != null && node != list) {
      if (listOfEntry[node] == list) return node
      node = parents[node]
    }
    return null
  }

  companion object {
    /** Builds the [Collections] of [state] from its collection and collection-item nodes. */
    fun of(state: ScreenState): Collections {
      val parents = state.parentIds()
      val lists = state.nodes.filter { it.collection }
      val listIds = lists.map { it.id }.toSet()
      // The nearest list strictly above each node.
      fun listAbove(id: NodeId): NodeId? {
        var parent = parents[id]
        while (parent != null && parent !in listIds) {
          parent = parents[parent]
        }
        return parent
      }
      val items = HashMap<NodeId, MutableList<CaptureNode>>()
      for (node in state.nodes) {
        if (!node.collectionItem) continue
        val list = listAbove(node.id) ?: continue
        val listItems = items.getOrPut(list) { ArrayList() }
        listItems.add(node)
      }
      val entries = LinkedHashMap<NodeId, List<CaptureNode>>()
      for (list in lists) {
        entries[list.id] = items[list.id] ?: state.nodes.filter { it.parentId == list.id }
      }
      val listOfEntry = HashMap<NodeId, NodeId>()
      for ((list, listEntries) in entries) {
        for (entry in listEntries) {
          listOfEntry[entry.id] = list
        }
      }
      return Collections(lists, entries, parents, listIds, listOfEntry)
    }
  }
}

/**
 * Pairs the lists of two screens by the content they hold, and the entries of paired lists by their
 * position (docs/diff.md, "Lists and their entries").
 *
 * **Lists.** A legacy list and a migrated list share a content pair when the legacy aspect of the
 * pair is inside the legacy list and the migrated aspect inside the migrated list. Only pairs of
 * texts, and of images with images, count: a drawable is paired with an image by overlap, which is
 * position again. The candidate pairs of lists are taken best first, each list paired at most once:
 * 1. the most shared content pairs;
 * 2. then the fewest content pairs that only one of the two lists holds, so that of nested lists
 *    that hold the same pairs, the one that holds nothing else wins (the list of a pager's page
 *    rather than the pager);
 * 3. then the nearest centers, then capture order.
 *
 * A list whose best free candidates are equal on 1 and 2 but share other content pairs with it (one
 * list that holds the rows of two) is ambiguous and stays unpaired; so does a list that shares no
 * content pair with any list. Position alone never pairs lists: the lists of different windows
 * overlap (a dialog's list over the activity's), while content pairs across windows because
 * positions are screen pixels (docs/diff.md, "Windows").
 *
 * **Entries.** The entries of paired lists are paired by position: the smallest total distance
 * between the centers of their bounds, capture order breaking ties ([AspectMatcher]), only between
 * entries whose bounds share an area. Entries are slots of one list, laid out in one window, so
 * their position says which row is which; pairing them by content would follow a text into the row
 * it moved to, which is what the entry check exists to catch.
 *
 * @property lists each paired legacy list ID mapped to its migrated list ID.
 * @property entries each paired legacy entry ID mapped to its migrated entry ID.
 */
class CollectionPairing
private constructor(val lists: Map<NodeId, NodeId>, val entries: Map<NodeId, NodeId>) {
  companion object {
    /**
     * Pairs the lists of [legacy] and [migrated] by [contentPairs], the paired aspects of the two
     * screens (legacy first), and the entries of paired lists by position.
     */
    fun of(
      legacy: Collections,
      migrated: Collections,
      contentPairs: List<Pair<Aspect, Aspect>>,
    ): CollectionPairing {
      val lists = pairLists(legacy, migrated, contentPairs)
      val entries = LinkedHashMap<NodeId, NodeId>()
      for ((l, m) in lists) {
        entries.putAll(pair(legacy.entries[l].orEmpty(), migrated.entries[m].orEmpty()))
      }
      return CollectionPairing(lists, entries)
    }

    /**
     * Pairs the lists of [legacy] and [migrated] by the paired aspects in [report]'s findings, and
     * the entries of paired lists by position.
     */
    fun of(legacy: Collections, migrated: Collections, report: DiffReport): CollectionPairing {
      val contentPairs = ArrayList<Pair<Aspect, Aspect>>()
      for (finding in report.findings) {
        val l = finding.legacy ?: continue
        val m = finding.migrated ?: continue
        contentPairs += l to m
      }
      return of(legacy, migrated, contentPairs)
    }

    /**
     * Pairs the lists of [legacy] and [migrated] by the paired aspects in [report]'s findings, and
     * the entries of paired lists by position.
     */
    fun of(legacy: ScreenState, migrated: ScreenState, report: DiffReport): CollectionPairing =
      of(Collections.of(legacy), Collections.of(migrated), report)

    /** A legacy and a migrated list, and the indices of the content pairs they share. */
    private class Candidate(
      val legacy: CaptureNode,
      val migrated: CaptureNode,
      val legacyOrder: Int,
      val migratedOrder: Int,
    ) {
      val shared = HashSet<Int>()
      var unshared = 0
      var distance = 0f
    }

    private fun pairLists(
      legacy: Collections,
      migrated: Collections,
      contentPairs: List<Pair<Aspect, Aspect>>,
    ): Map<NodeId, NodeId> {
      val legacyLists = HashMap<NodeId, Int>()
      for ((i, list) in legacy.lists.withIndex()) {
        legacyLists[list.id] = i
      }
      val migratedLists = HashMap<NodeId, Int>()
      for ((i, list) in migrated.lists.withIndex()) {
        migratedLists[list.id] = i
      }
      val legacyHeld = HashMap<NodeId, Int>()
      val migratedHeld = HashMap<NodeId, Int>()
      val candidates = LinkedHashMap<Pair<NodeId, NodeId>, Candidate>()
      for ((index, pair) in contentPairs.withIndex()) {
        val (l, m) = pair
        if (!countsForLists(l, m)) continue
        val listsL = legacy.listsOf(l)
        val listsM = migrated.listsOf(m)
        for (list in listsL) {
          legacyHeld[list] = (legacyHeld[list] ?: 0) + 1
        }
        for (list in listsM) {
          migratedHeld[list] = (migratedHeld[list] ?: 0) + 1
        }
        for (a in listsL) {
          for (b in listsM) {
            val candidate =
              candidates.getOrPut(a to b) {
                val i = legacyLists.getValue(a)
                val j = migratedLists.getValue(b)
                Candidate(legacy.lists[i], migrated.lists[j], i, j)
              }
            candidate.shared += index
          }
        }
      }
      for (candidate in candidates.values) {
        val held =
          legacyHeld.getValue(candidate.legacy.id) + migratedHeld.getValue(candidate.migrated.id)
        candidate.unshared = held - 2 * candidate.shared.size
        val legacyCenter = candidate.legacy.bounds.center
        val migratedCenter = candidate.migrated.bounds.center
        candidate.distance =
          hypot(legacyCenter.x - migratedCenter.x, legacyCenter.y - migratedCenter.y)
      }
      val ordered =
        candidates.values.sortedWith(
          compareByDescending<Candidate> { it.shared.size }
            .thenBy { it.unshared }
            .thenBy { it.distance }
            .thenBy { it.legacyOrder }
            .thenBy { it.migratedOrder }
        )
      // Lists paired or found ambiguous, on each side.
      val legacyDone = HashSet<NodeId>()
      val migratedDone = HashSet<NodeId>()
      val pairs = LinkedHashMap<NodeId, NodeId>()
      for (candidate in ordered) {
        val l = candidate.legacy.id
        val m = candidate.migrated.id
        if (l in legacyDone || m in migratedDone) continue
        var legacyAmbiguous = false
        var migratedAmbiguous = false
        for (other in ordered) {
          if (other === candidate || !sameRank(other, candidate)) continue
          if (other.shared == candidate.shared) continue
          if (other.legacy.id == l && other.migrated.id !in migratedDone) legacyAmbiguous = true
          if (other.migrated.id == m && other.legacy.id !in legacyDone) migratedAmbiguous = true
        }
        if (legacyAmbiguous) legacyDone += l
        if (migratedAmbiguous) migratedDone += m
        if (legacyAmbiguous || migratedAmbiguous) continue
        pairs[l] = m
        legacyDone += l
        migratedDone += m
      }
      return pairs
    }

    /** Whether the pair of [l] and [m] says which lists hold the same content. */
    private fun countsForLists(l: Aspect, m: Aspect): Boolean =
      (TextDiff.content(l) != null && TextDiff.content(m) != null) ||
        (l is ImageAspect && m is ImageAspect)

    private fun sameRank(a: Candidate, b: Candidate): Boolean =
      a.shared.size == b.shared.size && a.unshared == b.unshared

    private fun pair(legacy: List<CaptureNode>, migrated: List<CaptureNode>): Map<NodeId, NodeId> {
      val result =
        AspectMatcher.matchSimilar(legacy.map(::NodeBox), migrated.map(::NodeBox)) { l, m ->
          l.bounds overlaps m.bounds
        }
      val pairs = LinkedHashMap<NodeId, NodeId>()
      for (match in result.matches) {
        if (match.legacy.bounds overlaps match.migrated.bounds) {
          pairs[match.legacy.nodeId] = match.migrated.nodeId
        }
      }
      return pairs
    }
  }

  /** A node seen as an aspect, so that [AspectMatcher] can pair nodes by position. */
  private class NodeBox(node: CaptureNode) : Aspect {
    override val nodeId: NodeId = node.id
    override val bounds: PxRect = node.bounds
    @ReportOnly override val provenance: String = "node ${node.id.value}"

    override fun moved(dx: Float, dy: Float): Aspect = this
  }
}

/**
 * The crossing check: a paired text or image must stay in its lists, and in its list entries, on
 * the other screen (docs/diff.md, "Lists and their entries"). Lists are paired by the paired texts
 * and images they hold, and entries by position ([CollectionPairing]).
 *
 * For a legacy aspect and the migrated aspect paired with it:
 * - **Unknown.** If a list that holds either aspect has no partner on the other screen, the pair
 *   gets no check: a screen that builds a list without the collection contract (a `LinearLayout` of
 *   rows, a `Column`, a `Row` with `horizontalScroll`) is not grouped, so whether the other aspect
 *   is in the same group is unknown, and equivalent screens must not differ for it.
 * - **List.** Otherwise, for every pair of paired lists, the legacy aspect is inside the legacy
 *   list if and only if the migrated aspect is inside the migrated list, or the pair gets an
 *   [Verdict.UNMATCHED] check [LIST]: for example a button that one screen draws inside a list and
 *   the other outside it, at the same place.
 * - **Entry.** If the lists agree, then in each paired list that holds the two aspects, the same
 *   holds for the entries of that list, or the pair gets an unmatched check [ENTRY]: for example a
 *   text moved from one row to another. An entry without a partner leaves that list's entries
 *   unchecked. The diff reports this check only: the entries of a list without declared items are
 *   its child nodes, and a lazy item that emits two root nodes, or a header, splits one entry into
 *   several.
 * - **Order.** Apart from these, two uniquely paired texts that one screen draws in two entries of
 *   one of its lists must keep their order on screen ([order], [ORDER]).
 */
class CollectionCheck
private constructor(
  private val legacy: Collections,
  private val migrated: Collections,
  private val pairing: CollectionPairing,
) {
  private val listsBack = HashMap<NodeId, NodeId>()
  private val entriesBack = HashMap<NodeId, NodeId>()

  init {
    for ((l, m) in pairing.lists) {
      listsBack[m] = l
    }
    for ((l, m) in pairing.entries) {
      entriesBack[m] = l
    }
  }

  /** The unmatched checks of the pair of [l] and [m], none when they cross no group. */
  fun checks(l: Aspect, m: Aspect): List<Check> {
    val listsL = legacy.listsOf(l)
    val listsM = migrated.listsOf(m)
    val partnersOfL = HashSet<NodeId>()
    for (list in listsL) {
      partnersOfL += pairing.lists[list] ?: return emptyList()
    }
    for (list in listsM) {
      if (list !in listsBack) return emptyList()
    }
    if (partnersOfL != listsM.toSet()) {
      return listOf(Check(LIST, Verdict.UNMATCHED, describe(listsL), describe(listsM)))
    }
    for (list in listsL) {
      val entryL = legacy.entryOf(l, list)
      val entryM = migrated.entryOf(m, pairing.lists.getValue(list))
      if (entryL != null && entryL !in pairing.entries) continue
      if (entryM != null && entryM !in entriesBack) continue
      if (entryL?.let { pairing.entries[it] } != entryM) {
        return listOf(Check(ENTRY, Verdict.UNMATCHED, describe(entryL), describe(entryM)))
      }
    }
    return emptyList()
  }

  /**
   * The order check (docs/diff.md, "The order of list entries"): the [ORDER] check of each content
   * pair, by its index in [contentPairs], whose text the two screens draw in the opposite order to
   * the text of another entry of a list.
   *
   * Only texts that show the same characters on both screens, and that no other text of either
   * screen shows ([legacyAspects], [migratedAspects]), take part: their pairing does not depend on
   * position. Two such pairs are compared when one screen draws their texts in two different
   * entries of one list, a list of either screen: the order is that list's, and the other screen
   * may build it without the collection contract (a `RecyclerView` against a `Column`), since the
   * check reads only where the paired texts are, not which list holds them. Lists need no partner.
   *
   * Along each axis, two texts are in order when one ends where the other starts or before, and
   * they share an extent on the other axis (the same column for the vertical axis, the same row for
   * the horizontal one). A pair is inverted when it is in order on that axis on both screens, the
   * opposite way. Texts that overlap on the axis, or share no column (row) on either screen, are
   * not compared: a grid with another number of columns keeps its reading order but moves cells
   * between rows and columns, which is no inversion.
   */
  fun order(
    contentPairs: List<Pair<Aspect, Aspect>>,
    legacyAspects: List<Aspect>,
    migratedAspects: List<Aspect>,
  ): Map<Int, Check> {
    val legacyCounts = contentCounts(legacyAspects)
    val migratedCounts = contentCounts(migratedAspects)
    // The indices of the content pairs of unique texts with the same characters, and their text.
    val texts = LinkedHashMap<Int, String>()
    for ((index, pair) in contentPairs.withIndex()) {
      val content = TextDiff.content(pair.first) ?: continue
      if (TextDiff.content(pair.second) != content) continue
      if (legacyCounts[content] != 1 || migratedCounts[content] != 1) continue
      if (!drawn(pair.first.bounds) || !drawn(pair.second.bounds)) continue
      texts[index] = content
    }
    if (texts.size < 2) return emptyMap()
    // The pairs of texts that one screen draws in two entries of one of its lists.
    val compared = LinkedHashSet<Pair<Int, Int>>()
    compared += acrossEntries(texts.keys, legacy) { contentPairs[it].first }
    compared += acrossEntries(texts.keys, migrated) { contentPairs[it].second }
    val result = LinkedHashMap<Int, Check>()
    for ((i, j) in compared) {
      val (li, mi) = contentPairs[i]
      val (lj, mj) = contentPairs[j]
      val inversion = inversion(li.bounds, lj.bounds, mi.bounds, mj.bounds) ?: continue
      val (legacyWord, migratedWord) = inversion
      if (i !in result) {
        result[i] =
          Check(
            ORDER,
            Verdict.UNMATCHED,
            "$legacyWord \"${texts[j]}\"",
            "$migratedWord \"${texts[j]}\"",
          )
      }
      if (j !in result) {
        result[j] =
          Check(
            ORDER,
            Verdict.UNMATCHED,
            "${opposite(legacyWord)} \"${texts[i]}\"",
            "${opposite(migratedWord)} \"${texts[i]}\"",
          )
      }
    }
    return result
  }

  /**
   * The pairs (smaller index first) of [indices] whose aspects ([aspectOf]) [collections] draws in
   * two different entries of one list.
   */
  private fun acrossEntries(
    indices: Collection<Int>,
    collections: Collections,
    aspectOf: (Int) -> Aspect,
  ): Set<Pair<Int, Int>> {
    // For each list, the indices of each of its entries.
    val byList = LinkedHashMap<NodeId, LinkedHashMap<NodeId, MutableList<Int>>>()
    for (index in indices) {
      val aspect = aspectOf(index)
      for (list in collections.listsOf(aspect)) {
        val entry = collections.entryOf(aspect, list) ?: continue
        val entries = byList.getOrPut(list) { LinkedHashMap() }
        val group = entries.getOrPut(entry) { ArrayList() }
        group += index
      }
    }
    val result = LinkedHashSet<Pair<Int, Int>>()
    for (entries in byList.values) {
      val groups = entries.values.toList()
      for ((g, group) in groups.withIndex()) {
        for (other in groups.subList(g + 1, groups.size)) {
          for (a in group) {
            for (b in other) result += if (a < b) a to b else b to a
          }
        }
      }
    }
    return result
  }

  private fun contentCounts(aspects: List<Aspect>): Map<String, Int> {
    val counts = HashMap<String, Int>()
    for (aspect in aspects) {
      val content = TextDiff.content(aspect) ?: continue
      counts[content] = (counts[content] ?: 0) + 1
    }
    return counts
  }

  private fun drawn(bounds: PxRect): Boolean = bounds.width > 0f && bounds.height > 0f

  /**
   * How [li] stands to [lj] on the legacy screen and [mi] to [mj] on the migrated screen, as words
   * (`"above"`, `"below"`, `"left of"`, `"right of"`), if the two screens draw them in order on one
   * axis, the opposite way; `null` otherwise.
   */
  private fun inversion(li: PxRect, lj: PxRect, mi: PxRect, mj: PxRect): Pair<String, String>? {
    if (sharesX(li, lj) && sharesX(mi, mj)) {
      if (li.bottom <= lj.top && mj.bottom <= mi.top) return ABOVE to BELOW
      if (lj.bottom <= li.top && mi.bottom <= mj.top) return BELOW to ABOVE
    }
    if (sharesY(li, lj) && sharesY(mi, mj)) {
      if (li.right <= lj.left && mj.right <= mi.left) return LEFT_OF to RIGHT_OF
      if (lj.right <= li.left && mi.right <= mj.left) return RIGHT_OF to LEFT_OF
    }
    return null
  }

  private fun sharesX(a: PxRect, b: PxRect): Boolean =
    minOf(a.right, b.right) > maxOf(a.left, b.left)

  private fun sharesY(a: PxRect, b: PxRect): Boolean =
    minOf(a.bottom, b.bottom) > maxOf(a.top, b.top)

  private fun opposite(word: String): String =
    when (word) {
      ABOVE -> BELOW
      BELOW -> ABOVE
      LEFT_OF -> RIGHT_OF
      RIGHT_OF -> LEFT_OF
      else -> word
    }

  private fun describe(node: NodeId?): String = node?.let { "node ${it.value}" } ?: "none"

  private fun describe(lists: List<NodeId>): String =
    if (lists.isEmpty()) "none" else lists.joinToString(" in ") { "node ${it.value}" }

  companion object {
    /** The dimension of a pair that one screen draws inside a paired list and the other outside. */
    const val LIST = "list"

    /** The dimension of a pair that the two screens draw in entries that are not paired. */
    const val ENTRY = "list entry"

    /**
     * The dimension of a pair whose text the two screens draw in the opposite order to the text of
     * another entry of a list ([order]).
     */
    const val ORDER = "list order"

    private const val ABOVE = "above"
    private const val BELOW = "below"
    private const val LEFT_OF = "left of"
    private const val RIGHT_OF = "right of"

    /**
     * The check of [legacy] against [migrated], whose lists are paired by [contentPairs], the
     * paired aspects of the two states ([CollectionPairing]).
     */
    fun of(
      legacy: ScreenState,
      migrated: ScreenState,
      contentPairs: List<Pair<Aspect, Aspect>>,
    ): CollectionCheck {
      val l = Collections.of(legacy)
      val m = Collections.of(migrated)
      return CollectionCheck(l, m, CollectionPairing.of(l, m, contentPairs))
    }
  }
}
