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
 * Marks a node whose aspect could not be observed, instead of guessing it.
 *
 * It is not tied to one aspect kind: any capture emits it when the toolkit does not expose what was
 * drawn. The diff reports such nodes as UNVERIFIED rather than MATCHED or UNMATCHED.
 *
 * @property reason a human-readable explanation, for reports only.
 * @property unobservable whether only the pixels of an image the node draws are unknown, not that
 *   it draws one: the capture saw the image draw and could not separate its colors from what is
 *   under it. The diff then checks that the other screen draws an image there and does not compare
 *   the pixels ([reason] as an unobservable check), instead of reporting the node as unverified.
 */
data class UnverifiedAspect(
  override val nodeId: NodeId,
  override val bounds: PxRect,
  @ReportOnly override val provenance: String,
  val reason: String,
  val unobservable: Boolean = false,
) : Aspect {
  override fun moved(dx: Float, dy: Float): UnverifiedAspect = copy(bounds = bounds.moved(dx, dy))
}
