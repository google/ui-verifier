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

import android.view.accessibility.AccessibilityNodeInfo
import com.google.uiverification.aspect.ContentDescriptionAspect
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.PxRect

/**
 * Captures the content description of a View, as a [ContentDescriptionAspect].
 *
 * The description is the one the View gives to accessibility services, in its
 * [AccessibilityNodeInfo] (`getContentDescription`), so a widget that sets its description itself,
 * such as the navigation button of a `Toolbar`, is read as a screen reader reads it. A View that is
 * not important for accessibility (`View.isImportantForAccessibility`, which also covers an
 * ancestor that hides its descendants) or not visible to the user is left out: a screen reader does
 * not reach it. The region is the View's visible part.
 *
 * The state description (`getStateDescription`) is not captured: the toggle state is compared from
 * `isChecked` instead (docs/diff.md, "Toggle state"), and no experiment has compared the state
 * descriptions of the two toolkits.
 */
object ViewContentDescriptionCapture {

  /** Returns the content description of the View of [node], read from its [info]. */
  fun capture(node: ViewNode, info: AccessibilityNodeInfo): ContentDescriptionAspect? {
    if (!node.view.isImportantForAccessibility || !info.isVisibleToUser) return null
    val provenance = ViewTextCapture.provenance(node)
    return aspect(info.contentDescription, node.id, node.visibleBounds, provenance)
  }

  /**
   * Returns the aspect of [description], or `null` when the description is `null`, empty, or blank,
   * which a screen reader does not speak either.
   */
  fun aspect(
    description: CharSequence?,
    nodeId: NodeId,
    bounds: PxRect,
    provenance: String,
  ): ContentDescriptionAspect? {
    if (description.isNullOrBlank()) return null
    return ContentDescriptionAspect(nodeId, bounds, provenance, description.toString())
  }
}
