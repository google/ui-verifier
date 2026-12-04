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

import android.view.View
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.PxRect

/**
 * One View that can draw on screen, as found by [ViewTraversal].
 *
 * @property id identifies the View within one traversal. It is the path of child indices from the
 *   root, for example `0/2/1`, so it only depends on the tree structure and not on what is visible.
 * @property parentId the id of the nearest ancestor that is also a [ViewNode], or, for the first
 *   visible nodes, the parent id given to [ViewTraversal.visibleNodes] (`null` by default).
 * @property view the View itself, so that later capture steps can read its contracts.
 * @property bounds the View's full layout rectangle in window pixels, ignoring clipping, as drawn:
 *   the box around it after the View's and its ancestors' transforms ([ViewToWindow.bounds]).
 * @property visibleBounds the part of [bounds] left after ancestor clipping, in window pixels.
 * @property opacity the opacity the View appears with: its own alpha times the alphas of its
 *   ancestors ([View.getAlpha] times [View.getTransitionAlpha] for each), above 0 and at most 1;
 *   for a View that Compose embeds, also times the opacity of the embedding Compose node, or `null`
 *   when that one is not known (`ComposeNode.opacity`).
 */
class ViewNode(
  val id: NodeId,
  val parentId: NodeId?,
  val view: View,
  val bounds: PxRect,
  val visibleBounds: PxRect,
  val opacity: Float? = 1f,
) {
  override fun toString(): String =
    "ViewNode(id=${id.value}, parentId=${parentId?.value}, bounds=$bounds, " +
      "visibleBounds=$visibleBounds, opacity=$opacity)"
}
