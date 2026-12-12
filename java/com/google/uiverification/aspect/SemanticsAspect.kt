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
 * The semantics that a Compose node sets on itself, which only a Compose-to-Compose comparison
 * compares (docs/diff.md, "Compose semantics").
 *
 * A View screen has no counterpart of most of these values, and two toolkits express the same
 * behavior with different ones, so a migration never captures them: the capture records this aspect
 * only when it asserts [Comparison.COMPOSE_TO_COMPOSE] ([CaptureResult.comparison]), and the diff
 * compares it only then. The values are those of the node's own semantics configuration, before
 * Compose merges it into an ancestor, read through public semantics keys.
 *
 * @property role the node's role (`SemanticsProperties.Role`), as Compose names it (`Button`,
 *   `Checkbox`), or `null`.
 * @property stateDescription the state a screen reader speaks
 *   (`SemanticsProperties.StateDescription`), or `null`.
 * @property progress the progress the node shows (`SemanticsProperties.ProgressBarRangeInfo`), or
 *   `null`.
 * @property actions the names of the semantics actions the node offers (`SemanticsActions`, such as
 *   `OnClick` or `SetProgress`), sorted, without its custom actions.
 * @property customActions the labels of its custom actions (`SemanticsActions.CustomActions`), in
 *   order.
 * @property mergesDescendants whether the node merges the semantics of its descendants into its own
 *   (`Modifier.semantics(mergeDescendants = true)`, which the clickable and toggleable modifiers
 *   set): a boundary of what a screen reader speaks as one element.
 * @property selected whether the node is selected (`SemanticsProperties.Selected`, set by
 *   `Modifier.selectable` on tabs, chips, and radio rows), or `null` when unset.
 * @property isClearingSemantics whether the node clears the semantics of its descendants
 *   (`Modifier.clearAndSetSemantics`).
 */
data class SemanticsAspect(
  override val nodeId: NodeId,
  override val bounds: PxRect,
  @ReportOnly override val provenance: String,
  val role: String? = null,
  val stateDescription: String? = null,
  val progress: ProgressRange? = null,
  val actions: List<String> = emptyList(),
  val customActions: List<String> = emptyList(),
  val mergesDescendants: Boolean = false,
  val selected: Boolean? = null,
  val isClearingSemantics: Boolean = false,
) : Aspect {
  override fun moved(dx: Float, dy: Float): SemanticsAspect = copy(bounds = bounds.moved(dx, dy))

  /**
   * A progress as `ProgressBarRangeInfo` reports it: [current] within [start] to [end], in [steps]
   * steps between them, 0 for a continuous range. An indeterminate progress is current 0 in the
   * range 0 to 0.
   */
  data class ProgressRange(val current: Float, val start: Float, val end: Float, val steps: Int)
}
