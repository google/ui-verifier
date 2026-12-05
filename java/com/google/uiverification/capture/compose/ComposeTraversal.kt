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

package com.google.uiverification.capture.compose

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.positionInWindow
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.capture.view.ViewNode

/**
 * Finds the Compose layout nodes hosted by a View that can draw on screen.
 *
 * The hosting View is found first by `ViewTraversal`, which already applies the View rules
 * (visibility, alpha, and clipping by the View ancestors). This traversal continues inside the
 * Compose tree with the Compose rules, which are the counterparts of the View rules:
 *
 * **Placement.** A parent decides which of its children to place. A child that is not placed (for
 * example an item a lazy list composed ahead of scrolling) is not drawn, and neither are its
 * descendants. Compose has no visibility flag; leaving a child unplaced is how a layout hides it.
 *
 * **Alpha.** As with Views, a graphics layer's `alpha` (for example `Modifier.alpha`) is the
 * opacity of everything drawn inside it, including the children, so the opacity a node appears with
 * is the product of the layers around it. When any of them is zero, the node draws nothing, and the
 * traversal skips it and its descendants ([LayoutNodeBridge.isTransparent]). Otherwise the product,
 * times the opacity of the hosting View, is the node's [ComposeNode.opacity], when the alpha of
 * every layer can be read ([LayoutNodeBridge.layerAlpha]). A transparent background color is not
 * alpha: children of a node with `Modifier.background(Color.Transparent)` draw normally.
 *
 * A layer with an alpha between 0 and 1, or with `CompositingStrategy.Offscreen`, is drawn through
 * an offscreen buffer the size of its node, so children placed outside that node are cut off, as if
 * clipped. The traversal accounts for this by clipping descendants to the intersection of ancestor
 * offscreen layers ([LayoutNodeBridge.layerClips]). Whether a layer is offscreen is known only for
 * layers set by `Modifier.graphicsLayer` and the modifiers built on it. For other layers, such as
 * those a parent layout places its children with, a descendant whose visible part depends on that
 * layer is reported uncut and marked [ComposeNode.visibilityUnverified]. With
 * `recomputeLayerBlocks`, for a Compose-to-Compose comparison, a layer configured by the block form
 * `Modifier.graphicsLayer { ... }` is decided by running its block again, and a descendant whose
 * visible part depends on such a layer is marked [ComposeNode.layerRecomputed].
 *
 * **Clipping.** Compose does not clip children to their parent by default. A node clips its
 * children only when asked to, for example with `Modifier.clipToBounds` or by a scrolling container
 * such as a lazy list, which clips to its viewport. [boundsInWindow] applies every clip between the
 * node and the Compose root, and the Compose root's own bounds. The traversal then intersects the
 * result with the hosting View's visible part, which accounts for clipping by the View ancestors
 * (for example a `ScrollView` around the Compose host). A node with nothing left is not reported,
 * but its descendants are still visited, because they can draw outside it.
 *
 * **Bounds.** A node's modifiers wrap its content one inside another: `Modifier.padding` shrinks
 * the area inside it, and `Modifier.offset` moves it. The traversal uses the innermost area,
 * [LayoutInfo.coordinates], for both bounds and visibility, because that is where the node's
 * content and its children are drawn. Unlike a View's bounds, it excludes the node's own padding.
 * Something a modifier draws outside that area, such as a background behind padding, does not make
 * the node visible.
 *
 * **Rotation.** When a node or an ancestor is rotated by an angle that is not a multiple of 90
 * degrees, [boundsInWindow] returns the axis-aligned bounding box of the rotated rectangle, exactly
 * as `View.getGlobalVisibleRect` does on the View side. The reported part therefore contains every
 * drawn pixel and can also contain area where nothing is drawn. Layer clipping intersects these
 * axis-aligned bounding boxes. Computing exact convex polygon clipping under rotation is left as a
 * TODO in `docs/TODO.md`.
 *
 * **Scale and transforms.** Modifiers that scale or translate content (such as
 * `Modifier.graphicsLayer` or `Modifier.scale`) affect coordinate mapping. [boundsInWindow]
 * evaluates the composed transform matrix, so [ComposeNode.visibleBounds] and offscreen layer clips
 * automatically reflect scaling and translation. [ComposeNode.bounds] reports the unclipped layout
 * area placed at the node's window position, matching View's layout bounds.
 *
 * The traversal does not look at what kind of composable it visits.
 */
object ComposeTraversal {

  /**
   * Returns the visible nodes of the Compose tree hosted by [host], in pre-order, or an empty list
   * if [host] does not host Compose.
   *
   * @param descendInto whether to visit the children of a node, visible or not; a node whose
   *   subtree is declared not to be captured is left out with its descendants.
   * @param recomputeLayerBlocks whether to decide the layers of the block form
   *   `Modifier.graphicsLayer { ... }` by running their block again
   *   ([LayoutNodeBridge.layerClips]); for a Compose-to-Compose comparison only.
   */
  fun visibleNodes(
    host: ViewNode,
    descendInto: (LayoutInfo) -> Boolean = { true },
    recomputeLayerBlocks: Boolean = false,
  ): List<ComposeNode> {
    val root = LayoutNodeBridge.root(host.view) ?: return emptyList()
    val nodes = mutableListOf<ComposeNode>()
    visit(
      root,
      "${host.id.value}/$COMPOSE_ROOT_PATH",
      host.id,
      host,
      Clips(layer = null, read = null, unknown = null),
      parentOpacity = host.opacity,
      descendInto,
      recomputeLayerBlocks,
      nodes,
    )
    return nodes
  }

  /**
   * The clips of the offscreen layers around a node.
   *
   * @property layer the intersection of every layer found to draw offscreen, read or recomputed.
   * @property read the same without the layers decided by running their block again.
   * @property unknown the intersection of the layers whose offscreen buffer is unknown.
   */
  private class Clips(val layer: PxRect?, val read: PxRect?, val unknown: PxRect?)

  // Layer clips and alphas are read by a workaround; see LayoutNodeBridge.layerClips.
  @OptIn(ComposeInternalsWorkaround::class)
  private fun visit(
    node: LayoutInfo,
    path: String,
    parentId: NodeId,
    host: ViewNode,
    clips: Clips,
    parentOpacity: Float?,
    descendInto: (LayoutInfo) -> Boolean,
    recomputeLayerBlocks: Boolean,
    out: MutableList<ComposeNode>,
  ) {
    if (!node.isAttached || !node.isPlaced) return
    if (LayoutNodeBridge.isTransparent(node)) return
    // The layers of the node draw its content and its children (see "Alpha" above).
    // A layer keeps the alpha it is given (above 1, or NaN) and draws it clamped to [0, 1].
    val opacity =
      LayoutNodeBridge.layerAlpha(node)?.let { alpha ->
        parentOpacity?.times(if (alpha.isNaN()) 0f else alpha.coerceIn(0f, 1f))
      }
    // Layers too faint to draw anything (or whose product underflows) draw nothing either.
    if (opacity != null && opacity <= 0f) return

    val id = NodeId(path)
    val visible = visibleBounds(node, host.visibleBounds, clips.layer)
    val unverified =
      if (visible != null && clips.unknown != null) {
        val cut = visibleBounds(node, host.visibleBounds, clipTo(clips.layer, clips.unknown))
        if (cut != visible) UNKNOWN_LAYER else null
      } else {
        null
      }
    // Whether a layer decided by running its block again cut the node.
    val recomputed =
      visible != null &&
        clips.layer != clips.read &&
        visibleBounds(node, host.visibleBounds, clips.read) != visible
    val emittedId =
      if (visible != null) {
        out.add(
          ComposeNode(
            id,
            parentId,
            node,
            windowBounds(node),
            visible,
            unverified,
            opacity,
            recomputed,
          )
        )
        id
      } else {
        parentId
      }

    if (!descendInto(node)) return
    val layers = LayoutNodeBridge.layerClips(node, recomputeLayerBlocks)
    val childClips =
      Clips(
        layer = clipTo(clipTo(clips.layer, layers?.offscreen), layers?.recomputed),
        read = clipTo(clips.read, layers?.offscreen),
        unknown = clipTo(clips.unknown, layers?.unknown),
      )

    for ((index, child) in LayoutNodeBridge.children(node).withIndex()) {
      visit(
        child,
        "$path/$index",
        emittedId,
        host,
        childClips,
        opacity,
        descendInto,
        recomputeLayerBlocks,
        out,
      )
    }
  }

  /**
   * Intersects two optional clips, where `null` means no clip.
   *
   * Returns `null` only when both are `null`. Two clips that do not overlap give [EMPTY_CLIP]
   * rather than `null`, because `null` would mean that nothing is cut off; [EMPTY_CLIP] cuts off
   * everything.
   */
  internal fun clipTo(a: PxRect?, b: PxRect?): PxRect? {
    if (a == null) return b
    if (b == null) return a
    return intersect(a, b) ?: EMPTY_CLIP
  }

  private fun windowBounds(node: LayoutInfo): PxRect {
    val coordinates = node.coordinates
    val position = coordinates.positionInWindow()
    return PxRect(
      position.x,
      position.y,
      position.x + coordinates.size.width,
      position.y + coordinates.size.height,
    )
  }

  /** Returns the visible part of [node] in window pixels, or `null` if nothing is left. */
  private fun visibleBounds(node: LayoutInfo, hostVisible: PxRect, layerClip: PxRect?): PxRect? {
    val px: Rect = node.coordinates.boundsInWindow()
    val own = PxRect(px.left, px.top, px.right, px.bottom)
    val inHost = intersect(own, hostVisible) ?: return null
    return if (layerClip == null) inHost else intersect(inHost, layerClip)
  }

  /**
   * Intersects two axis-aligned rectangles, or returns `null` if they do not overlap.
   *
   * As with `ViewTraversal`, rotations other than multiples of 90 degrees are approximated by their
   * axis-aligned bounding boxes (via [boundsInWindow]), so their intersection is computed as
   * axis-aligned rectangles. See `docs/visibility_capture.md` and `docs/TODO.md`.
   */
  private fun intersect(a: PxRect, b: PxRect): PxRect? {
    val left = maxOf(a.left, b.left)
    val top = maxOf(a.top, b.top)
    val right = minOf(a.right, b.right)
    val bottom = minOf(a.bottom, b.bottom)
    return if (left < right && top < bottom) PxRect(left, top, right, bottom) else null
  }

  private val EMPTY_CLIP = PxRect(0f, 0f, 0f, 0f)
  private const val COMPOSE_ROOT_PATH = "c"
  internal const val UNKNOWN_LAYER =
    "visibility depends on a graphics layer whose offscreen buffer is unknown"
}
