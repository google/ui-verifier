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

/** A point measured in pixels, in the same coordinates as [PxRect]. */
data class PxPoint(val x: Float, val y: Float) {
  init {
    require(x.isFinite() && y.isFinite()) { "PxPoint coordinates must be finite: $this" }
  }
}

/**
 * An axis-aligned rectangle measured in pixels. In a capture, it is in screen coordinates: the
 * capture of one window produces window coordinates, and `ScreenCapture` moves them by the window's
 * position on the screen, so that the aspects of a dialog and of the activity behind it share one
 * coordinate system.
 *
 * **Why pixels.** A pixel (px) is one physical dot on the screen. Apps write sizes in dp
 * (density-independent pixels, `px = dp * density`), but both toolkits lay out and draw in pixels,
 * and the ink that the oracle checks against (overview.md R1) is made of pixels. Capture keeps the
 * positions the toolkits report, without converting them, so that a tolerance in pixels means the
 * same amount of ink on every screen: a tolerance in dp would be a different number of pixels at
 * each density.
 *
 * Positions of two captures are therefore comparable only when both were taken with the same
 * display density; [CaptureResult.density] records it, and the diff checks it (docs/diff.md,
 * "Capture conditions").
 */
data class PxRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
  init {
    require(left.isFinite() && top.isFinite() && right.isFinite() && bottom.isFinite()) {
      "PxRect edges must be finite: $this"
    }
    require(right >= left && bottom >= top) { "PxRect must not be inverted: $this" }
  }

  val width: Float
    get() = right - left

  val height: Float
    get() = bottom - top

  /** The center point of this rectangle. */
  val center: PxPoint
    get() = PxPoint((left + right) / 2f, (top + bottom) / 2f)

  /** Whether [point] lies in `[left, right) x [top, bottom)`. */
  operator fun contains(point: PxPoint): Boolean =
    point.x >= left && point.x < right && point.y >= top && point.y < bottom

  /**
   * Whether [point] lies in the closed rectangle `[left, right] x [top, bottom]`: unlike
   * [contains], a point on the right or bottom edge counts too, so a center that pixel-aligned
   * bounds put exactly on an edge of its container is inside it, and a rectangle of zero width or
   * height still holds the points on it.
   */
  fun containsInclusive(point: PxPoint): Boolean =
    point.x >= left && point.x <= right && point.y >= top && point.y <= bottom

  /** Whether [inner] lies within this rectangle's edges. */
  operator fun contains(inner: PxRect): Boolean =
    inner.left >= left && inner.top >= top && inner.right <= right && inner.bottom <= bottom

  /**
   * Whether this rectangle and [other] share an area larger than zero; rectangles that only touch
   * do not.
   */
  infix fun overlaps(other: PxRect): Boolean =
    minOf(right, other.right) > maxOf(left, other.left) &&
      minOf(bottom, other.bottom) > maxOf(top, other.top)

  /** The area this rectangle and [other] share, or 0 if they do not [overlap][overlaps]. */
  fun overlapArea(other: PxRect): Float {
    val w = minOf(right, other.right) - maxOf(left, other.left)
    val h = minOf(bottom, other.bottom) - maxOf(top, other.top)
    return if (w > 0f && h > 0f) w * h else 0f
  }

  /**
   * The rectangle this rectangle and [other] share, or `null` if they do not [overlap][overlaps].
   */
  fun intersect(other: PxRect): PxRect? {
    val interLeft = maxOf(left, other.left)
    val interTop = maxOf(top, other.top)
    val interRight = minOf(right, other.right)
    val interBottom = minOf(bottom, other.bottom)
    return if (interRight > interLeft && interBottom > interTop) {
      PxRect(interLeft, interTop, interRight, interBottom)
    } else {
      null
    }
  }

  /** Returns this rectangle moved by [dx] and [dy]. */
  fun moved(dx: Float, dy: Float): PxRect = PxRect(left + dx, top + dy, right + dx, bottom + dy)

  /**
   * Returns this rectangle with every edge multiplied by [scale], which must not be negative: the
   * same rectangle at [scale] times the density, measured from the same origin.
   */
  operator fun times(scale: Float): PxRect {
    require(scale >= 0f) { "A rectangle cannot be scaled by a negative factor: $scale" }
    return PxRect(left * scale, top * scale, right * scale, bottom * scale)
  }

  companion object {
    /**
     * Makes a rectangle from integer pixel edges, as reported by the View toolkit (for example by
     * `android.graphics.Rect`). This file has no Android dependency, so callers pass the edges.
     */
    fun of(left: Int, top: Int, right: Int, bottom: Int): PxRect =
      PxRect(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())
  }
}
