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
 * The description of an element that a screen reader speaks instead of, or besides, what the
 * element draws: a View's `contentDescription`, or the `contentDescription` of a composable or of
 * its semantics.
 *
 * It is an accessibility aspect only. It is not drawn, so it is never paired with a drawn text, and
 * it never decides what kind of element a node is (overview.md R4, P2). Its findings are
 * report-only (docs/diff.md, "Content descriptions"); UI action traces are to find targets by it.
 *
 * @property bounds the node that holds the description, in screen pixels, after clipping. It only
 *   pairs the description with its counterpart and is not compared.
 * @property description the description as the toolkit reports it, never blank.
 */
data class ContentDescriptionAspect(
  override val nodeId: NodeId,
  override val bounds: PxRect,
  @ReportOnly override val provenance: String,
  val description: String,
) : Aspect {
  init {
    require(description.isNotBlank()) { "A content description must not be blank" }
  }

  override fun moved(dx: Float, dy: Float): ContentDescriptionAspect =
    copy(bounds = bounds.moved(dx, dy))
}
