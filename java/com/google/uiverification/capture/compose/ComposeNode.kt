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

import androidx.compose.ui.layout.LayoutInfo
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.PxRect

/**
 * One Compose layout node that can draw on screen, as found by [ComposeTraversal].
 *
 * @property id identifies the node within one capture. It is the id of the hosting View followed by
 *   `c` and the path of child indices from the Compose root, for example `0/1/c/2/0`.
 * @property parentId the id of the nearest ancestor that is also a [ComposeNode], or the id of the
 *   hosting View for the first visible nodes.
 * @property layoutInfo the node itself, so that later capture steps can read its contracts.
 * @property bounds the node's content area in window pixels, ignoring clipping: the area inside all
 *   of its modifiers (such as padding and offset), where its content and children are drawn.
 * @property visibleBounds the part of [bounds] left after clipping, in window pixels. A node with
 *   nothing left is not reported, so neither [visibleBounds] nor [bounds] is ever empty.
 * @property visibilityUnverified why [visibleBounds] is not certain, or `null` if it is. When an
 *   ancestor's graphics layer may or may not cut off the node, [visibleBounds] is the larger, uncut
 *   part, and aspects of the node are reported as unverified.
 * @property opacity the opacity the node's content appears with: the opacity of the hosting View
 *   (`ViewNode.opacity`) times the alphas of the graphics layers of the node and of its ancestors,
 *   or `null` if the alpha of one of them cannot be read ([LayoutNodeBridge.layerAlpha]).
 * @property layerRecomputed whether [visibleBounds] depends on a layer whose offscreen buffer was
 *   decided by running its block again, as only a Compose-to-Compose comparison does
 *   ([LayoutNodeBridge.layerClips]).
 */
class ComposeNode(
  val id: NodeId,
  val parentId: NodeId,
  val layoutInfo: LayoutInfo,
  val bounds: PxRect,
  val visibleBounds: PxRect,
  val visibilityUnverified: String? = null,
  val opacity: Float? = 1f,
  val layerRecomputed: Boolean = false,
) {
  // Not a data class: layoutInfo is the live, mutable Compose node, so value equality, hashing,
  // and copy() would not describe a snapshot. toString leaves it out for the same reason.
  override fun toString(): String =
    "ComposeNode(id=${id.value}, parentId=${parentId.value}, bounds=$bounds, " +
      "visibleBounds=$visibleBounds, visibilityUnverified=$visibilityUnverified, opacity=$opacity, " +
      "layerRecomputed=$layerRecomputed)"
}
