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
import com.google.uiverification.aspect.ScreenState

/**
 * Scopes repeated content, such as the same "Delete" label on every row of a list, by the row it
 * belongs to, found from the node tree and the texts alone (docs/diff.md, "Repeated content").
 *
 * - A text is **unique** on a screen when no other text of that screen shows the same characters.
 * - The **anchor** of an aspect is its nearest node, itself or an ancestor in the capture's parent
 *   chain, whose subtree holds a unique text. For example, in a list row with a unique title and a
 *   "Delete" label, the label's anchor is the row node.
 * - A unique text **belongs** to its nearest anchor. A legacy anchor and a migrated anchor are
 *   **paired** when a unique text belongs to both, and neither shares a unique text with another
 *   anchor of the other screen. An anchor that would pair with several, such as a layer over a
 *   whole list against the rows of the other screen, is not paired, and its aspects are paired as
 *   without scope.
 *
 * [AspectMatcher] pairs aspects of paired anchors with each other first, and the rest as before. No
 * collection API, class name, or position decides an anchor: only the parent chain and which texts
 * are unique.
 */
class AnchorScope
private constructor(
  private val legacyAnchors: Map<NodeId, NodeId>,
  private val migratedAnchors: Map<NodeId, NodeId>,
  /** The paired anchors, legacy to migrated. */
  val pairs: Map<NodeId, NodeId>,
) {

  /** The anchor of a legacy aspect, or `null` if it has none. */
  fun legacyAnchor(aspect: Aspect): NodeId? = legacyAnchors[aspect.nodeId]

  /** The anchor of a migrated aspect, or `null` if it has none. */
  fun migratedAnchor(aspect: Aspect): NodeId? = migratedAnchors[aspect.nodeId]

  companion object {
    /** An empty scope, which pairs nothing. */
    val NONE = AnchorScope(emptyMap(), emptyMap(), emptyMap())

    /**
     * A scope of given groups: [legacyGroups] and [migratedGroups] map the node of an aspect to its
     * group, and [pairs] pairs legacy groups with migrated ones.
     */
    fun ofGroups(
      legacyGroups: Map<NodeId, NodeId>,
      migratedGroups: Map<NodeId, NodeId>,
      pairs: Map<NodeId, NodeId>,
    ): AnchorScope = AnchorScope(legacyGroups, migratedGroups, pairs)

    /** Finds the anchors of two states of the same kind and pairs them. */
    fun of(legacy: ScreenState, migrated: ScreenState): AnchorScope {
      val legacyUnique = uniqueTexts(legacy)
      val migratedUnique = uniqueTexts(migrated)
      val legacyAnchors = anchors(legacy, legacyUnique)
      val migratedAnchors = anchors(migrated, migratedUnique)
      val legacyKeys = keys(legacy, legacyUnique, legacyAnchors.values.toSet())
      val migratedKeys = keys(migrated, migratedUnique, migratedAnchors.values.toSet())
      val partners = LinkedHashMap<NodeId, MutableSet<NodeId>>()
      val partnersBack = HashMap<NodeId, MutableSet<NodeId>>()
      for ((legacyAnchor, legacyTexts) in legacyKeys) {
        for ((migratedAnchor, migratedTexts) in migratedKeys) {
          if (legacyTexts.none { it in migratedTexts }) continue
          val migratedPartners = partners.getOrPut(legacyAnchor) { LinkedHashSet() }
          migratedPartners.add(migratedAnchor)
          val legacyPartners = partnersBack.getOrPut(migratedAnchor) { HashSet() }
          legacyPartners.add(legacyAnchor)
        }
      }
      val pairs = LinkedHashMap<NodeId, NodeId>()
      for ((legacyAnchor, migratedSet) in partners) {
        val migratedAnchor = migratedSet.singleOrNull() ?: continue
        if (partnersBack[migratedAnchor]?.size == 1) pairs[legacyAnchor] = migratedAnchor
      }
      return AnchorScope(legacyAnchors, migratedAnchors, pairs)
    }

    /** The nodes of the texts of [state] whose characters no other text of [state] shows. */
    private fun uniqueTexts(state: ScreenState): Map<NodeId, String> {
      val counts = HashMap<String, Int>()
      for (aspect in state.aspects) {
        val content = TextDiff.content(aspect) ?: continue
        counts[content] = (counts[content] ?: 0) + 1
      }
      val unique = LinkedHashMap<NodeId, String>()
      for (aspect in state.aspects) {
        val content = TextDiff.content(aspect) ?: continue
        if (counts[content] == 1) unique[aspect.nodeId] = content
      }
      return unique
    }

    /** The anchor of the node of every aspect of [state] that has one. */
    private fun anchors(state: ScreenState, unique: Map<NodeId, String>): Map<NodeId, NodeId> {
      val parents = state.parentIds()
      val holdsUnique = HashSet<NodeId>()
      for (node in unique.keys) {
        var id: NodeId? = node
        while (id != null && holdsUnique.add(id)) {
          id = parents[id]
        }
      }
      val anchors = HashMap<NodeId, NodeId>()
      for (aspect in state.aspects) {
        var id: NodeId? = aspect.nodeId
        while (id != null && id !in holdsUnique) {
          id = parents[id]
        }
        // The node of a unique text is not an anchor: the row around it is, for the other aspects
        // of the row, and the text itself needs no scope.
        if (id != null && id !in unique) anchors[aspect.nodeId] = id
      }
      return anchors
    }

    /**
     * The unique texts of each of [anchors] that no anchor below it holds: each unique text counts
     * for its nearest anchor only, so that a node over a whole screen, which is the anchor of a
     * background, does not hold the titles of the rows below it.
     */
    private fun keys(
      state: ScreenState,
      unique: Map<NodeId, String>,
      anchors: Set<NodeId>,
    ): Map<NodeId, Set<String>> {
      val parents = state.parentIds()
      val keys = LinkedHashMap<NodeId, MutableSet<String>>()
      for ((node, text) in unique) {
        var id: NodeId? = node
        while (id != null && id !in anchors) {
          id = parents[id]
        }
        if (id != null) {
          val texts = keys.getOrPut(id) { HashSet() }
          texts.add(text)
        }
      }
      return keys
    }
  }
}
