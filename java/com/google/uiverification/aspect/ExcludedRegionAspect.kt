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

import com.google.uiverification.marker.Skip

/**
 * A region of the screen that the project declared not to verify, or to verify only in part: the
 * node [nodeId] and everything under it (docs/diff.md, "Declared exclusions").
 *
 * The capture records one for each node whose class, or one of its superclasses, the test lists
 * ([DeclaredBy.CLASS]), and for each node marked with `verifierSkip` ([DeclaredBy.MARKER]). With
 * [Skip.ALL] nothing under the node is captured, and the node itself has no other aspect; otherwise
 * everything is captured as usual and the diff leaves out the skipped dimensions.
 *
 * @property bounds the node's full bounds in screen pixels.
 * @property declaredBy what declared the region.
 * @property className the listed class name the node matched, for [DeclaredBy.CLASS], or `null`;
 *   for reports only, never for a decision.
 * @property skip the categories of the comparison skipped in the region, never [Skip.NONE].
 */
data class ExcludedRegionAspect(
  override val nodeId: NodeId,
  override val bounds: PxRect,
  @ReportOnly override val provenance: String,
  val declaredBy: DeclaredBy,
  @ReportOnly val className: String?,
  val skip: Skip,
) : Aspect {
  init {
    require(!skip.isEmpty) { "An excluded region must skip at least one category" }
  }

  override fun moved(dx: Float, dy: Float): ExcludedRegionAspect =
    copy(bounds = bounds.moved(dx, dy))

  /** What declared an excluded region. */
  enum class DeclaredBy {
    /** The class list of the test, which the harness owns in an evaluation. */
    CLASS,

    /** A `verifierSkip` marker in the app's code, which a candidate can write. */
    MARKER,
  }
}
