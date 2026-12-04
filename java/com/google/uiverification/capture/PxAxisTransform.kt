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

import kotlin.math.abs

/**
 * Maps a node's local pixels to window pixels with a transform that keeps the pixel grid on a grid:
 * a turn by a multiple of 90 degrees, a mirror, or both, then a positive scale and a move.
 *
 * The turn and the mirror only reorder the pixels: [orient] turns a drawing made in local pixels
 * into the drawing as it is shown, a grid of [orientedWidth] by [orientedHeight] pixels, and
 * [scaleTranslate] then maps that grid to the window. An image turned by 90 degrees is thus
 * described as a box and a fingerprint of its turned pixels, as the screen shows it.
 *
 * @property swapsAxes whether a local row is shown as a column: a turn by 90 or 270 degrees,
 *   possibly mirrored. The reordered pixel at `(x, y)` is then the local pixel at `(y, x)`, before
 *   the mirrors.
 * @property mirrorsX whether the window `x` decreases as the reordered `x` increases.
 * @property mirrorsY whether the window `y` decreases as the reordered `y` increases.
 * @property scaleTranslate maps the reordered pixels to window pixels.
 */
data class PxAxisTransform(
  val swapsAxes: Boolean,
  val mirrorsX: Boolean,
  val mirrorsY: Boolean,
  val scaleTranslate: PxScaleTranslate,
) {

  /** Whether the transform only scales and moves, so that [orient] changes nothing. */
  val keepsOrientation: Boolean
    get() = !swapsAxes && !mirrorsX && !mirrorsY

  fun orientedWidth(width: Int, height: Int): Int = if (swapsAxes) height else width

  fun orientedHeight(width: Int, height: Int): Int = if (swapsAxes) width else height

  /**
   * Returns [pixels], `width * height` colors row by row in local pixels, reordered as they are
   * shown: [orientedWidth] by [orientedHeight] colors row by row, which [scaleTranslate] maps to
   * the window.
   */
  fun orient(pixels: IntArray, width: Int, height: Int): IntArray {
    require(pixels.size == width * height) {
      "Expected ${width}x$height pixels, got ${pixels.size}"
    }
    if (keepsOrientation) return pixels
    val outWidth = orientedWidth(width, height)
    val outHeight = orientedHeight(width, height)
    val out = IntArray(pixels.size)
    for (y in 0 until height) {
      for (x in 0 until width) {
        var u = if (swapsAxes) y else x
        var v = if (swapsAxes) x else y
        if (mirrorsX) u = outWidth - 1 - u
        if (mirrorsY) v = outHeight - 1 - v
        out[v * outWidth + u] = pixels[y * width + x]
      }
    }
    return out
  }

  companion object {
    /**
     * Returns the transform that maps a local point `(x, y)` of a node of [width] by [height]
     * pixels to `(scaleX * x + skewX * y + translateX, skewY * x + scaleY * y + translateY)`, or
     * `null` if that map does not keep the pixel grid on a grid: a turn by an angle that is not a
     * multiple of 90 degrees, a skew, or a zero scale.
     *
     * The values are compared exactly, as the platform computes them: `Matrix.setRotate`, which
     * `View.getMatrix` and a graphics layer use, gives exact zeros for multiples of 90 degrees.
     */
    fun of(
      scaleX: Float,
      skewX: Float,
      skewY: Float,
      scaleY: Float,
      translateX: Float,
      translateY: Float,
      width: Int,
      height: Int,
    ): PxAxisTransform? {
      if (skewX == 0f && skewY == 0f && scaleX != 0f && scaleY != 0f) {
        // The local x is shown along the window x, mirrored if its scale is negative: a mirrored
        // pixel u is the local pixel width - 1 - u, so the origin moves to the local right edge.
        return PxAxisTransform(
          swapsAxes = false,
          mirrorsX = scaleX < 0f,
          mirrorsY = scaleY < 0f,
          scaleTranslate =
            PxScaleTranslate(
              abs(scaleX),
              abs(scaleY),
              if (scaleX < 0f) translateX + scaleX * width else translateX,
              if (scaleY < 0f) translateY + scaleY * height else translateY,
            ),
        )
      }
      if (scaleX == 0f && scaleY == 0f && skewX != 0f && skewY != 0f) {
        // The local y is shown along the window x, and the local x along the window y.
        return PxAxisTransform(
          swapsAxes = true,
          mirrorsX = skewX < 0f,
          mirrorsY = skewY < 0f,
          scaleTranslate =
            PxScaleTranslate(
              abs(skewX),
              abs(skewY),
              if (skewX < 0f) translateX + skewX * height else translateX,
              if (skewY < 0f) translateY + skewY * width else translateY,
            ),
        )
      }
      return null
    }
  }
}
