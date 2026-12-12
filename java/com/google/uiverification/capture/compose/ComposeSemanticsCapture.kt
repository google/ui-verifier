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

import androidx.compose.ui.semantics.AccessibilityAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.google.uiverification.aspect.SemanticsAspect

/**
 * Captures the semantics that a Compose node sets on itself, as a [SemanticsAspect], for a
 * Compose-to-Compose comparison only (docs/diff.md, "Compose semantics").
 *
 * The values come from the node's own semantics configuration, before Compose merges it into an
 * ancestor ([LayoutNodeBridge.semanticsConfiguration]), through public semantics keys: the role,
 * the state description, the progress range, the custom actions, the merge boundary, and every
 * other action, recognized by its value being an [AccessibilityAction] and named by its key, so
 * that no list of actions has to follow Compose. The text, the content description, the toggle
 * state, and the enabled state are captured by the other aspects already.
 */
object ComposeSemanticsCapture {

  /**
   * Returns the semantics of [node], or `null` if it sets none of the values captured here, or if
   * it is hidden from accessibility (for example inside `clearAndSetSemantics` or
   * `hideFromAccessibility`).
   */
  fun capture(
    node: ComposeNode,
    entry: ComposeSemantics.Entry? = null,
    hasHostSemantics: Boolean = false,
  ): SemanticsAspect? {
    if (hasHostSemantics) {
      if (entry == null || entry.inHiddenMergingSubtree) return null
      if (entry.node.config.contains(SemanticsProperties.HideFromAccessibility)) return null
    }
    val config =
      entry?.node?.config ?: LayoutNodeBridge.semanticsConfiguration(node.layoutInfo) ?: return null
    val actions = ArrayList<String>()
    for ((key, value) in config) {
      if (value is AccessibilityAction<*> && key.name !in FRAMEWORK_TEXT_ACTIONS) {
        actions += key.name
      }
    }
    actions.sort()
    val range =
      config.getOrNull(SemanticsProperties.ProgressBarRangeInfo)?.takeIf {
        it.current.isFinite() && it.range.start.isFinite() && it.range.endInclusive.isFinite()
      }
    val aspect =
      SemanticsAspect(
        node.id,
        node.visibleBounds,
        ComposeTextCapture.provenance(node),
        role = config.getOrNull(SemanticsProperties.Role)?.toString(),
        stateDescription = config.getOrNull(SemanticsProperties.StateDescription),
        progress =
          range?.let {
            SemanticsAspect.ProgressRange(
              it.current,
              it.range.start,
              it.range.endInclusive,
              it.steps,
            )
          },
        actions = actions,
        customActions = config.getOrNull(SemanticsActions.CustomActions).orEmpty().map { it.label },
        mergesDescendants = config.isMergingSemanticsOfDescendants,
        selected = config.getOrNull(SemanticsProperties.Selected),
        isClearingSemantics = config.isClearingSemantics,
      )
    val empty =
      aspect.role == null &&
        aspect.stateDescription == null &&
        aspect.progress == null &&
        aspect.actions.isEmpty() &&
        aspect.customActions.isEmpty() &&
        !aspect.mergesDescendants &&
        aspect.selected == null &&
        !aspect.isClearingSemantics
    return if (empty) null else aspect
  }

  /**
   * Framework-internal actions that Compose attaches automatically to every `Text` node (for layout
   * queries and Android translation substitution), not developer-declared semantic actions.
   */
  private val FRAMEWORK_TEXT_ACTIONS =
    setOf(
      SemanticsActions.GetTextLayoutResult.name,
      SemanticsActions.SetTextSubstitution.name,
      SemanticsActions.ShowTextSubstitution.name,
      SemanticsActions.ClearTextSubstitution.name,
    )
}
