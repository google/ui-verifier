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

package com.google.uiverification.capture.view

import android.graphics.Rect
import android.os.Build
import android.view.View
import android.view.ViewGroup
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.PxRect

/**
 * Finds the Views in an attached View tree that can draw on screen.
 *
 * Only framework contracts are used. "Descendants" below means a View's children, their children,
 * and so on.
 *
 * **Visibility.** A View whose visibility is not [View.VISIBLE] draws nothing, and neither do its
 * descendants.
 *
 * **Alpha.** [View.getAlpha] is not a color. It is the opacity of everything the View draws: its
 * own content and all of its descendants. When the framework draws a child, it multiplies the alpha
 * passed down from the parent (`View.draw(Canvas, ViewGroup, long)`); with hardware rendering, the
 * parent's alpha is set on the parent's render node, which contains the children's display lists.
 * The opacity a descendant actually appears with is therefore its own alpha times the alphas of all
 * its ancestors, so a descendant is never more opaque than any ancestor; the traversal reports it
 * as [ViewNode.opacity]. When that product is zero, the View and all its descendants draw nothing,
 * and the traversal skips the whole subtree. [View.getTransitionAlpha], which fade transitions
 * animate, is multiplied the same way.
 *
 * This is different from a transparent background. `background = Color.TRANSPARENT` only makes the
 * View's own background invisible; its children still draw normally, and the traversal still
 * reports them.
 *
 * **Clipping.** A View can be visible and opaque and still not appear on screen, because an
 * ancestor cuts off what it draws. For example, a row scrolled out of a `ScrollView`, or a child
 * placed outside its parent's bounds. The rules are:
 * - `clipChildren` (on by default) on a ViewGroup limits each of its children to drawing inside
 *   that child's own bounds. A View's drawing includes its descendants, so in effect nothing a View
 *   or its descendants draw can extend beyond the View's bounds, unless the View's parent turns
 *   `clipChildren` off.
 * - `clipToPadding` (on by default) on a ViewGroup clips its children to its bounds minus its
 *   padding.
 * - A ViewGroup's scroll offset moves its children relative to these clips; this is how a
 *   `ScrollView` hides the rows outside its viewport.
 *
 * Instead of reimplementing these rules, the traversal calls [View.getGlobalVisibleRect]. It walks
 * up the ancestors, applies their scroll offsets and clips, and returns the part of the View that
 * is left, in window coordinates, or `false` if nothing is left. A View with nothing left is not
 * reported; otherwise the part that is left becomes [ViewNode.visibleBounds]. The descendants of an
 * unreported View are still visited, because they can still be visible: for example, the children
 * of a zero-size container whose parent turns `clipChildren` off. [View.getGlobalVisibleRect]
 * decides for each of them separately.
 *
 * **Rotation.** [View.getGlobalVisibleRect] clips exactly in each ancestor's own coordinates, but
 * moves the result up to the next ancestor as the bounding box of the rotated rectangle. When a
 * View or an ancestor is rotated by an angle that is not a multiple of 90 degrees, the reported
 * part therefore contains every drawn pixel and can also contain area where nothing is drawn. A
 * View whose drawn shape is entirely cut off can still be reported, because its bounding box
 * reaches into the clip. `ViewTraversalRotationPixelTest` measures this; fixing it is a TODO in
 * `docs/TODO.md`.
 *
 * **Offscreen layers.** Some Views are drawn first into an offscreen buffer as large as the View,
 * and then blended onto the screen. Whatever their descendants draw outside the View does not fit
 * in the buffer and is cut off, even when no ancestor clips, and [View.getGlobalVisibleRect] does
 * not know about it. With hardware rendering, which devices use, a View is drawn this way when its
 * layer type is not [View.LAYER_TYPE_NONE], or when its own alpha times its transition alpha is
 * below 1 and [View.getHasOverlappingRendering] is true (the View may draw overlapping content, so
 * alpha cannot be applied to each drawing command separately; see [drawsThroughLayer]). The
 * traversal therefore also clips the descendants of such a View to the View's own visible
 * rectangle, which includes its scale and rotation. A rotated View is approximated by its bounding
 * box, so the traversal can report a little more than is drawn, never less. Software rendering
 * (`View.draw(Canvas)`) differs in one case: it uses the buffer even when
 * [View.getHasOverlappingRendering] is false. The traversal follows hardware rendering.
 * `ViewTraversalLayerPixelTest` checks these rules, and `docs/visibility_capture.md` records the
 * experiment.
 *
 * **Why clipped Views are not reported.** The oracle compares what the user can see, not the View
 * tree, and what exists outside the visible area depends on the implementation. For example,
 * replacing a `ScrollView` of 100 rows with a `LazyColumn` is a correct migration. The `ScrollView`
 * lays out all 100 rows, but the `LazyColumn` has nodes only for the rows in or near its viewport,
 * say 12. If clipped Views were reported, the View capture would have 100 rows and the Compose
 * capture 12, and the diff would report the other 88 rows as unmatched, although the user sees the
 * same screen. Rows outside the viewport are compared instead when an interaction trace scrolls
 * them into view. Reporting only the visible part also keeps a difference the user does see: a View
 * child that extends beyond its parent is cut off by default, while a Compose child is not. A View
 * covered by another View drawn on top of it is still reported. See `docs/visibility_capture.md`.
 *
 * The traversal does not look at what kind of View it visits.
 */
object ViewTraversal {

  /**
   * Returns the visible Views under [root], including [root] itself, in pre-order.
   *
   * The optional parameters let a caller continue a traversal that another toolkit started, for
   * example inside a View that Compose embeds (`AndroidView`), where Compose, not the View tree,
   * clips and places the View.
   *
   * @param rootPath the id of [root]; the ids of its descendants extend it.
   * @param parentId the parent id of the first visible nodes.
   * @param clip a rectangle in window pixels that cuts off everything under [root], in addition to
   *   the View clips, or `null` for none.
   * @param descendInto whether to visit the children of a View, visible or not; a View whose
   *   children another toolkit places, such as a Compose host, can be left for that toolkit.
   * @param parentOpacity the opacity that everything under [root] is drawn with, from outside the
   *   View tree (the Compose node that embeds it), or `null` if it is not known; the
   *   [ViewNode.opacity] of every node is then `null` too.
   * @throws IllegalStateException if [root] is not attached to a window.
   */
  fun visibleNodes(
    root: View,
    rootPath: String = ROOT_PATH,
    parentId: NodeId? = null,
    clip: Rect? = null,
    descendInto: (View) -> Boolean = { true },
    parentOpacity: Float? = 1f,
  ): List<ViewNode> {
    check(root.isAttachedToWindow) { "The root View must be attached to a window." }
    val nodes = mutableListOf<ViewNode>()
    visit(
      root,
      rootPath,
      parentId,
      parentAlpha = parentOpacity ?: 1f,
      opacityKnown = parentOpacity != null,
      layerClip = clip,
      descendInto,
      nodes,
    )
    return nodes
  }

  /**
   * @param layerClip the intersection of the visible rectangles, in window pixels, of the ancestors
   *   drawn through an offscreen layer and of the caller's clip, or `null` if there are none.
   */
  private fun visit(
    view: View,
    path: String,
    parentId: NodeId?,
    parentAlpha: Float,
    opacityKnown: Boolean,
    layerClip: Rect?,
    descendInto: (View) -> Boolean,
    out: MutableList<ViewNode>,
  ) {
    if (view.visibility != View.VISIBLE) return
    // A View stores the alpha it is given (2f from an overshooting animator, or NaN), and its
    // RenderNode draws it clamped to [0, 1]; NaN draws nothing.
    val rawAlpha = view.alpha * transitionAlpha(view)
    val ownAlpha = if (rawAlpha.isNaN()) 0f else rawAlpha.coerceIn(0f, 1f)
    val alpha = parentAlpha * ownAlpha
    if (alpha <= 0f) return

    val id = NodeId(path)
    val visibleRect = Rect()
    var isVisible = view.getGlobalVisibleRect(visibleRect)
    if (isVisible && layerClip != null) {
      // Rect.intersect updates visibleRect in place to the intersection when there is one, and
      // leaves it unchanged (returning false) when there is none.
      isVisible = visibleRect.intersect(layerClip)
    }
    val emittedId =
      if (isVisible) {
        out.add(
          ViewNode(
            id = id,
            parentId = parentId,
            view = view,
            bounds = windowRectPx(view).toPxRect(),
            // visibleRect already includes layerClip: the intersect call above updated it.
            visibleBounds = visibleRect.toPxRect(),
            opacity = if (opacityKnown) alpha else null,
          )
        )
        id
      } else {
        parentId
      }

    if (view is ViewGroup && descendInto(view)) {
      // A layer is as large as the View as drawn on screen, so its cut is the View's own visible
      // rectangle: getGlobalVisibleRect applies the View's scale and rotation (as a bounding box)
      // and the clips above it, and visibleRect already includes the outer layers.
      val childLayerClip =
        when {
          !drawsThroughLayer(view, ownAlpha) -> layerClip
          isVisible -> Rect(visibleRect)
          else -> Rect()
        }
      for (index in 0 until view.childCount) {
        val child = view.getChildAt(index)
        visit(
          child,
          "$path/$index",
          emittedId,
          alpha,
          opacityKnown,
          childLayerClip,
          descendInto,
          out,
        )
      }
    }
  }

  /**
   * Whether hardware rendering draws [view] into an offscreen buffer as large as the View, which
   * cuts off whatever its descendants draw outside it. See "Offscreen layers" above.
   *
   * [View.getHasOverlappingRendering] is a hint a View gives about its own drawing. Applying an
   * alpha to each drawing command separately is wrong when the commands overlap: for a button with
   * a gray background and black text at alpha 0.5, the background would show through the text and
   * the overlap would come out darker. So by default (`true`) the framework draws the whole View
   * opaque into a buffer and blends the buffer once. A View whose drawing never overlaps, such as a
   * single image with no background, can return `false` (or be forced with
   * [View.forceHasOverlappingRendering]) to skip the buffer, since the result is the same.
   */
  private fun drawsThroughLayer(view: View, ownAlpha: Float): Boolean =
    view.layerType != View.LAYER_TYPE_NONE || (ownAlpha < 1f && view.hasOverlappingRendering)

  /**
   * The View's bounds in window pixels, with its and its ancestors' transforms ([ViewToWindow]).
   */
  private fun windowRectPx(view: View): Rect = ViewToWindow.bounds(view)

  /**
   * Converts a [Rect] to a [PxRect]. Lives here rather than in [PxRect] because the aspect package
   * is pure Kotlin with no Android dependency.
   */
  private fun Rect.toPxRect(): PxRect = PxRect.of(left, top, right, bottom)

  /** [View.getTransitionAlpha] is public from API 29; earlier levels are treated as opaque. */
  private fun transitionAlpha(view: View): Float =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) view.transitionAlpha else 1f

  private const val ROOT_PATH = "0"
}
