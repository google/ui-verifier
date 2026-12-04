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

import com.google.uiverification.aspect.A11yAction
import com.google.uiverification.aspect.A11yNode
import com.google.uiverification.aspect.AffordanceAspect
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.CaptureNode
import com.google.uiverification.aspect.LiveRegion
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.NodeOrigin
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.ReportOnly
import com.google.uiverification.aspect.ScreenState

/** One stretch of speech of a stop, from one node. */
data class SpeechFragment(val text: String, val nodeId: NodeId, val liveRegion: LiveRegion)

/** The state a screen reader announces (R7). */
enum class StateToken {
  NONE,
  TRUE,
  FALSE,
  FALSE_FROM_SELECTED,
  PARTIAL,
}

/** One focus stop of a screen reader, built by the diff from the records of a [ScreenState]. */
class FocusStop(
  val root: A11yNode,
  val members: List<A11yNode>,
  val fragments: List<SpeechFragment>, // after R1 and R2
  val role: RoleToken,
  val roleDescription: String?, // root's, R1-normalized (View only)
  val state: StateToken,
  val enabled: Boolean,
  val clickable: Boolean,
  val longClickable: Boolean,
  val clickLabel: String?,
  val longClickLabel: String?,
  val customActions: Set<String>, // CUSTOM labels of all members, R1, sorted
  val heading: Boolean,
  val liveRegion: LiveRegion, // the root's (R15); fragments keep their own
  val editable: Boolean,
  val password: Boolean,
  val fieldName: String?,
  val nameCandidates: Set<String>,
  val value: String?,
  val contentInvalid: Boolean,
  val error: String?,
  val touchRegion: PxRect?,
) : Aspect {
  override val nodeId: NodeId
    get() = root.nodeId

  override val bounds: PxRect
    get() = root.bounds

  val label: String
    get() = fragments.joinToString(", ") { it.text }

  val words: List<String>
    get() = AccessibilityStops.words(label)

  @ReportOnly
  override val provenance: String
    get() = "a11y ${root.nodeId.value} \"$label\""

  override fun moved(dx: Float, dy: Float): FocusStop =
    FocusStop(
      root = root.moved(dx, dy),
      members = members.map { it.moved(dx, dy) },
      fragments = fragments,
      role = role,
      roleDescription = roleDescription,
      state = state,
      enabled = enabled,
      clickable = clickable,
      longClickable = longClickable,
      clickLabel = clickLabel,
      longClickLabel = longClickLabel,
      customActions = customActions,
      heading = heading,
      liveRegion = liveRegion,
      editable = editable,
      password = password,
      fieldName = fieldName,
      nameCandidates = nameCandidates,
      value = value,
      contentInvalid = contentInvalid,
      error = error,
      touchRegion = touchRegion?.moved(dx, dy),
    )
}

object AccessibilityStops {
  private val WHITESPACE_RUN = Regex("\\s+")
  private val WORD_SEPARATORS = Regex("[\\s,;:.]+")

  /** R1: null/empty/blank → null; else trimmed, whitespace runs (incl. U+00A0) → one space. */
  fun normalize(s: String?): String? {
    if (s == null) return null
    val trimmed = s.replace('\u00A0', ' ').trim()
    if (trimmed.isEmpty()) return null
    return trimmed.replace(WHITESPACE_RUN, " ")
  }

  /**
   * R3: split on Regex("[\\s,;:.]+"), drop empty strings. (Applied to labels, never class names.)
   */
  fun words(s: String): List<String> {
    if (s.isEmpty()) return emptyList()
    val parts = s.split(WORD_SEPARATORS)
    val result = ArrayList<String>()
    for (part in parts) {
      if (part.isNotEmpty()) result.add(part)
    }
    return result
  }

  /** The focus stops of [state] in capture order of their roots; empty without a snapshot. */
  fun build(state: ScreenState): List<FocusStop> {
    val snapshot = state.accessibility ?: return emptyList()
    val records = LinkedHashMap<NodeId, A11yNode>()
    for (node in snapshot.nodes) {
      records[node.nodeId] = node
    }
    val parent = HashMap<NodeId, NodeId?>()
    for (node in state.nodes) {
      parent[node.id] = node.parentId
    }

    fun recordParent(id: NodeId): NodeId? {
      var p = parent[id]
      while (p != null && p !in records) {
        p = parent[p]
      }
      return p
    }

    val hasRecordChild = HashSet<NodeId>()
    for (r in records.values) {
      val rp = recordParent(r.nodeId)
      if (rp != null) hasRecordChild.add(rp)
    }

    val affordances = HashMap<NodeId, AffordanceAspect>()
    for (aspect in state.aspects) {
      if (aspect is AffordanceAspect) {
        affordances.putIfAbsent(aspect.nodeId, aspect)
      }
    }

    // View: clickable, long-clickable, screen-reader focusable, or editable, unless a scroll
    // container with recorded descendants; focusable alone does not group (R14). Compose: what the
    // provider makes screen-reader focusable (a merging node, or a speaking leaf that no ancestor
    // merges), an editable node, and a node with its own click or long click. Such a Compose node
    // starts a stop even inside a grouping View or a grouping Compose node.
    fun groups(r: A11yNode): Boolean {
      if (r.hidden) return false
      return if (r.compose) {
        r.mergesDescendants ||
          r.editable ||
          r.screenReaderFocusable ||
          r.clickable ||
          r.longClickable
      } else {
        !(r.scrollable && r.nodeId in hasRecordChild) &&
          (r.clickable || r.longClickable || r.screenReaderFocusable || r.editable)
      }
    }

    fun ownFragment(r: A11yNode): String? = normalize(r.contentDescription) ?: normalize(r.text)

    val groupRoot = HashMap<NodeId, NodeId?>()
    val owner = HashMap<NodeId, NodeId>()
    val roots = ArrayList<A11yNode>()

    val orderedRecords = ArrayList<A11yNode>()
    val seenRecordIds = HashSet<NodeId>()
    for (node in state.nodes) {
      val r = records[node.id]
      if (r != null && seenRecordIds.add(r.nodeId)) {
        orderedRecords.add(r)
      }
    }
    for (r in snapshot.nodes) {
      if (seenRecordIds.add(r.nodeId)) {
        orderedRecords.add(r)
      }
    }

    for (r in orderedRecords) {
      val p = recordParent(r.nodeId)
      val inherited = if (p == null) null else groupRoot[p]
      if (r.hidden) {
        groupRoot[r.nodeId] = inherited
        continue
      }
      val isRoot =
        groups(r) ||
          (inherited == null &&
            (ownFragment(r) != null || r.checkable || r.clickable || r.longClickable))
      groupRoot[r.nodeId] = if (isRoot && groups(r)) r.nodeId else inherited
      val o = if (isRoot) r.nodeId else inherited
      if (isRoot) roots.add(r)
      if (o != null) owner[r.nodeId] = o
    }

    val membersByRoot = HashMap<NodeId, MutableList<A11yNode>>()
    for (r in orderedRecords) {
      if (r.hidden) continue
      val rootId = owner[r.nodeId] ?: continue
      val list = membersByRoot.getOrPut(rootId) { ArrayList() }
      list.add(r)
    }

    fun members(rootId: NodeId): List<A11yNode> = membersByRoot[rootId].orEmpty()

    val nodesById = state.nodes.associateBy { it.id }

    val stops = ArrayList<FocusStop>()
    for (rootNode in roots) {
      val memberNodes = members(rootNode.nodeId)

      val fragments = ArrayList<SpeechFragment>()
      for (m in memberNodes) {
        if (m === rootNode && rootNode.editable) continue
        val t = ownFragment(m) ?: continue
        if (fragments.isEmpty() || fragments.last().text != t) {
          fragments.add(SpeechFragment(t, m.nodeId, m.liveRegion))
        }
      }

      val checkables = memberNodes.filter { it.checkable }
      val s =
        if (rootNode.checkable || rootNode.selected) rootNode
        else (checkables.singleOrNull() ?: rootNode)

      var role = AccessibilityRoles.tokenOf(rootNode)
      if (role == RoleToken.NONE && checkables.size == 1) {
        role = AccessibilityRoles.tokenOf(checkables[0])
      }

      val roleDescription = if (!rootNode.compose) normalize(rootNode.roleDescription) else null

      val stateToken =
        when {
          s.partial -> StateToken.PARTIAL
          s.checkable && s.checked -> StateToken.TRUE
          s.checkable && s.checkedFromSelected -> StateToken.FALSE_FROM_SELECTED
          s.checkable -> StateToken.FALSE
          s.selected -> StateToken.TRUE
          else -> StateToken.NONE
        }

      val enabled = rootNode.enabled
      val clickable = rootNode.clickable
      val longClickable = rootNode.longClickable

      val clickLabel =
        rootNode.actions
          .firstOrNull { it.kind == A11yAction.Kind.CLICK }
          ?.label
          ?.let { normalize(it) }
      val longClickLabel =
        rootNode.actions
          .firstOrNull { it.kind == A11yAction.Kind.LONG_CLICK }
          ?.label
          ?.let { normalize(it) }

      val customActions =
        memberNodes
          .flatMap { it.actions }
          .filter { it.kind == A11yAction.Kind.CUSTOM }
          .mapNotNull { normalize(it.label) }
          .toSortedSet()

      var heading = false
      for (m in memberNodes) {
        if (m.heading) {
          heading = true
          break
        }
      }

      val liveRegion = rootNode.liveRegion

      val editable = rootNode.editable
      val password: Boolean
      val value: String?
      val fieldName: String?
      val nameCandidates: Set<String>

      if (editable) {
        var v = if (rootNode.showingHintText) "" else (rootNode.text ?: "")
        if (rootNode.password) {
          v = if (v.isEmpty()) "" else A11yNode.MASKED_PASSWORD_TEXT
        }
        value = v
        password = rootNode.password
        val hintNorm = normalize(rootNode.hintText)
        val labelByNorm = normalize(rootNode.labeledByText)
        val cdNorm = normalize(rootNode.contentDescription)
        val firstFrag = fragments.firstOrNull()?.text
        fieldName = hintNorm ?: labelByNorm ?: cdNorm ?: firstFrag
        val candidates = LinkedHashSet<String>()
        if (hintNorm != null) candidates.add(hintNorm)
        if (labelByNorm != null) candidates.add(labelByNorm)
        if (cdNorm != null) candidates.add(cdNorm)
        for (f in fragments) candidates.add(f.text)
        nameCandidates = candidates
      } else {
        value = null
        fieldName = null
        nameCandidates = emptySet()
        password = false
      }

      val contentInvalid = rootNode.contentInvalid
      val error = normalize(rootNode.error)
      val touchRegion = affordances[rootNode.nodeId]?.let { touchRegion(state, it, nodesById) }

      stops.add(
        FocusStop(
          root = rootNode,
          members = memberNodes,
          fragments = fragments,
          role = role,
          roleDescription = roleDescription,
          state = stateToken,
          enabled = enabled,
          clickable = clickable,
          longClickable = longClickable,
          clickLabel = clickLabel,
          longClickLabel = longClickLabel,
          customActions = customActions,
          heading = heading,
          liveRegion = liveRegion,
          editable = editable,
          password = password,
          fieldName = fieldName,
          nameCandidates = nameCandidates,
          value = value,
          contentInvalid = contentInvalid,
          error = error,
          touchRegion = touchRegion,
        )
      )
    }

    return stops
  }

  /**
   * The part of the region of [affordance] where taps reach its node. Compose grows the region of a
   * clickable node smaller than the minimum touch target, and where the grown regions of two
   * clickable nodes of one host overlap, a tap goes to the node whose bounds are nearer
   * (`AffordanceCaptureTest.stackedSmallRows_splitTheirTouchTargetsHalfway`). So on each side where
   * the node's bounds face the bounds of another clickable node of the same host, neither its
   * ancestor nor its descendant, whose region overlaps, the region is cut halfway between the two
   * bounds, or at the other region's edge if that is farther. A node diagonal to it, facing no
   * side, cuts nothing: the boundary there is not a straight line. A region that does not grow
   * beyond its node's bounds (every View region) is returned as it is.
   */
  internal fun touchRegion(
    state: ScreenState,
    affordance: AffordanceAspect,
    nodes: Map<NodeId, CaptureNode> = state.nodes.associateBy { it.id },
  ): PxRect {
    val region = affordance.bounds
    val self = nodes[affordance.nodeId] ?: return region
    val b = self.bounds
    if (self.origin != NodeOrigin.COMPOSE) return region
    val grown =
      region.left < b.left ||
        region.top < b.top ||
        region.right > b.right ||
        region.bottom > b.bottom
    if (!grown) return region

    fun ancestors(id: NodeId): List<NodeId> {
      val list = ArrayList<NodeId>()
      var p = nodes[id]?.parentId
      while (p != null) {
        list.add(p)
        p = nodes[p]?.parentId
      }
      return list
    }

    fun host(chain: List<NodeId>): NodeId? {
      for (id in chain) {
        if (nodes[id]?.origin == NodeOrigin.HOST) return id
      }
      return null
    }

    val selfAncestors = ancestors(self.id)
    val selfHost = host(selfAncestors)
    var left = region.left
    var top = region.top
    var right = region.right
    var bottom = region.bottom
    for (aspect in state.aspects) {
      if (aspect !is AffordanceAspect || aspect.nodeId == self.id) continue
      if (
        AffordanceAspect.Action.CLICK !in aspect.actions &&
          AffordanceAspect.Action.LONG_CLICK !in aspect.actions
      ) {
        continue
      }
      val other = nodes[aspect.nodeId] ?: continue
      if (other.origin != NodeOrigin.COMPOSE || other.id in selfAncestors) continue
      val otherAncestors = ancestors(other.id)
      if (self.id in otherAncestors || host(otherAncestors) != selfHost) continue
      val t = aspect.bounds
      if (
        t.left >= region.right ||
          region.left >= t.right ||
          t.top >= region.bottom ||
          region.top >= t.bottom
      ) {
        continue
      }
      val o = other.bounds
      val facesVertically = b.left < o.right && o.left < b.right
      val facesHorizontally = b.top < o.bottom && o.top < b.bottom
      if (facesVertically && o.top >= b.bottom) {
        bottom = minOf(bottom, maxOf((b.bottom + o.top) / 2, t.top))
      }
      if (facesVertically && o.bottom <= b.top) {
        top = maxOf(top, minOf((o.bottom + b.top) / 2, t.bottom))
      }
      if (facesHorizontally && o.left >= b.right) {
        right = minOf(right, maxOf((b.right + o.left) / 2, t.left))
      }
      if (facesHorizontally && o.right <= b.left) {
        left = maxOf(left, minOf((o.right + b.left) / 2, t.right))
      }
    }
    return PxRect(left, top, right, bottom)
  }
}
