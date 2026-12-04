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

package com.google.uiverification.aspect

/**
 * Finds which nodes on a captured screen are covered by another node drawn later in the same
 * [CaptureWindow], from the capture alone.
 *
 * A target node is covered at a point `(x, y)` when a covering node drawn after the target node in
 * the same window, that is neither an ancestor of the target node nor inside the target node's
 * subtree, draws a background ([DrawableAspect]), contains `(x, y)`, and has an area at least as
 * large as the target node's area. Each window's nodes are listed in drawing order (parents before
 * children, siblings in the order they draw), so "drawn after" means "listed after". A finger at
 * `(x, y)` reaches the covering node first, and a sighted user sees the covering node instead.
 *
 * Covered content is still captured and compared like visible content (overview.md, "Compare each
 * content itself, not the composited screen"). This rule only decides what a user can reach: the
 * explorer offers no action on a covered node (`ScreenAnalysis.occluded`), and a target that names
 * several nodes is resolved to the one node that is not covered, if there is exactly one
 * (`TargetResolver`, docs/diff.md, "Interaction traces").
 *
 * @param nodes the nodes of the screen in capture order ([ScreenState.nodes]).
 * @param aspects the aspects of the screen: the nodes with a [DrawableAspect] draw a background.
 */
class CoveredNodes(nodes: List<CaptureNode>, aspects: List<Aspect>) {

  private val order: List<CaptureNode> = nodes
  private val position = HashMap<NodeId, Int>()
  private val parent = HashMap<NodeId, NodeId?>()
  private val children = HashMap<NodeId, MutableList<NodeId>>()
  private val backgrounds = HashSet<NodeId>()

  init {
    for ((index, node) in nodes.withIndex()) {
      position[node.id] = index
      parent[node.id] = node.parentId
      val parentId = node.parentId
      if (parentId != null) {
        val siblings = children.getOrPut(parentId) { ArrayList() }
        siblings.add(node.id)
      }
    }
    for (aspect in aspects) {
      if (aspect is DrawableAspect) backgrounds.add(aspect.nodeId)
    }
  }

  /**
   * Whether the node [id], whose area is [area] square pixels, is covered at the point ([x], [y])
   * in screen pixels: see [CoveredNodes]. A node that the capture does not list is not covered.
   */
  fun covered(id: NodeId, x: Float, y: Float, area: Float): Boolean {
    val start = position[id] ?: return false
    val window = windowOf(id)
    val ancestors = HashSet<NodeId>()
    var current: NodeId? = id
    while (current != null && ancestors.add(current)) {
      current = parent[current]
    }
    val inside = subtree(id)
    for (index in start + 1 until order.size) {
      val other = order[index]
      if (other.id !in backgrounds || other.id in inside || other.id in ancestors) continue
      if (windowOf(other.id) != window) continue
      val b = other.bounds
      if (b.containsInclusive(PxPoint(x, y)) && b.width * b.height >= area) return true
    }
    return false
  }

  private fun subtree(id: NodeId): Set<NodeId> {
    val result = HashSet<NodeId>()
    val stack = ArrayDeque<NodeId>()
    stack.addLast(id)
    while (stack.isNotEmpty()) {
      val current = stack.removeLast()
      if (!result.add(current)) continue
      val next = children[current] ?: continue
      stack.addAll(next)
    }
    return result
  }

  companion object {
    /**
     * The z-order index of the window of the node [id] (its id starts with `w<index>/`), else 0.
     */
    fun windowOf(id: NodeId): Int {
      val first = id.value.substringBefore('/')
      return if (first.startsWith('w')) first.substring(1).toIntOrNull() ?: 0 else 0
    }
  }
}
