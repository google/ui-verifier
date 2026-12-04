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

import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.google.uiverification.aspect.ContentDescriptionAspect
import com.google.uiverification.capture.view.ViewContentDescriptionCapture

/**
 * Captures the content description of a Compose node, as a [ContentDescriptionAspect].
 *
 * The description is the one the node gives to accessibility services, read from the same
 * [AccessibilityNodeInfo] as its affordance ([ComposeAffordanceCapture.info]): a node without an
 * info, or one not visible to the user, is left out, and so is a node whose description an
 * ancestor's `clearAndSetSemantics` removed, whose info has none.
 *
 * One case is read from the node's own semantics instead: a node that merges its descendants (a
 * clickable row, an `IconButton`). When it has descendants, Compose moves its description out of
 * its info into an extra child node that it adds for screen readers, and that no layout node holds;
 * without descendants, the info holds the same value. The description is then the node's own
 * `contentDescription` (the first, as Compose takes it), not merged with its descendants. A node
 * that the provider leaves out because siblings drawn above cover it has no info; its description
 * is read from its semantics by the provider's rules ([ComposeSemantics.description]).
 * `ContentDescriptionCaptureTest` checks this behavior, which Compose does not document.
 */
object ComposeContentDescriptionCapture {

  /**
   * Returns the content description of [node], read from its [info], or `null` if it has none.
   *
   * @param semantics the semantics nodes of the host, which describe a node without an info that
   *   siblings drawn above cover ([ComposeSemantics.description]), or `null`.
   */
  fun capture(
    node: ComposeNode,
    info: AccessibilityNodeInfo?,
    semantics: ComposeSemantics? = null,
  ): ContentDescriptionAspect? {
    val description =
      if (info == null) {
        if (semantics == null || node.layoutInfo.parentInfo == null) return null
        val entry = semantics[node.layoutInfo] ?: return null
        semantics.description(entry)
      } else {
        if (!info.isVisibleToUser) return null
        val config = LayoutNodeBridge.semanticsConfiguration(node.layoutInfo)
        if (config != null && config.isMergingSemanticsOfDescendants) {
          config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()
        } else {
          info.contentDescription
        }
      }
    return ViewContentDescriptionCapture.aspect(
      description,
      node.id,
      node.visibleBounds,
      ComposeTextCapture.provenance(node),
    )
  }
}
