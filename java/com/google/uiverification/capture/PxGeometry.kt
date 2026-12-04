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

package com.google.uiverification.capture

// Pixel geometry shared by the View and Compose captures.
//
// Both toolkits lay out in pixels, and capture computes positions in pixels, in local coordinates
// until it maps them to the window when it builds an aspect (see `PxRect`).

/** A point in pixels. */
typealias PxPoint = com.google.uiverification.aspect.PxPoint

/** A horizontal range in pixels, from [left] to [right]. */
data class PxRange(val left: Float, val right: Float)

/**
 * A transformation that scales by positive factors and then translates:
 *
 *     x' = scaleX * x + translateX        y' = scaleY * y + translateY
 *
 * This is what a node's local pixels go through on their way to the window when no ancestor
 * rotates, skews, or mirrors them. It keeps axis-aligned rectangles axis-aligned and keeps left
 * edges on the left, so the edges of a mapped rectangle are the mapped edges.
 */
data class PxScaleTranslate(
  val scaleX: Float,
  val scaleY: Float,
  val translateX: Float,
  val translateY: Float,
) {
  init {
    require(scaleX > 0f && scaleY > 0f) { "scales must be positive: $this" }
  }

  fun mapX(x: Float): Float = scaleX * x + translateX

  fun mapY(y: Float): Float = scaleY * y + translateY

  fun map(point: PxPoint): PxPoint = PxPoint(mapX(point.x), mapY(point.y))
}
