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

import kotlin.math.abs

/**
 * A 4-edge perimeter-band fingerprint of a drawable's ink box, complementing the 6x6
 * [ImageFingerprint] so thin borders and corner radii on large cards are not diluted by the
 * interior area.
 *
 * Computed by [of] from the ink box pixels and a band thickness `bandPx`:
 * 1. Four strips of thickness `minOf(bandPx, side)` are taken along the top, bottom, left, and
 *    right edges of the ink box.
 * 2. Each strip is divided along its length into [EDGE_SEGMENTS] equal-area segments using the same
 *    exact integer area-weighted premultiplied ARGB averaging and 4-bit quantization (`value / 16`)
 *    as [ImageFingerprint.of].
 *
 * The result is `4 * EDGE_SEGMENTS * 4 = 96` lowercase hex digits: top (left to right), bottom
 * (left to right), left (top to bottom), right (top to bottom), 4 hex digits per cell (alpha, red,
 * green, blue).
 *
 * @property hex the 96 lowercase hex digits.
 */
@JvmInline
value class PerimeterFingerprint(val hex: String) {

  init {
    require(hex.length == LENGTH && hex.all { it in HEX_DIGITS }) {
      "Bad perimeter fingerprint '$hex'"
    }
  }

  /**
   * Returns the largest difference, in 4-bit levels, between the same channel of the same perimeter
   * cell in this fingerprint and [other]. 0 means identical.
   */
  fun maxDifference(other: PerimeterFingerprint): Int {
    var max = 0
    for (i in 0 until LENGTH) {
      max = maxOf(max, abs(level(i) - other.level(i)))
    }
    return max
  }

  /**
   * Returns the sum, over every channel of every perimeter cell, of the difference in levels to
   * [other]. At most `96 * 15 = 1440`.
   */
  fun totalDifference(other: PerimeterFingerprint): Int {
    var sum = 0
    for (i in 0 until LENGTH) {
      sum += abs(level(i) - other.level(i))
    }
    return sum
  }

  private fun level(index: Int): Int = HEX_DIGITS.indexOf(hex[index])

  companion object {
    /** The number of segments along each of the 4 edges. */
    const val EDGE_SEGMENTS = 6

    /** The total number of perimeter cells (4 edges x [EDGE_SEGMENTS]). */
    const val CELLS = 4 * EDGE_SEGMENTS

    private const val LENGTH = CELLS * 4
    private const val HEX_DIGITS = "0123456789abcdef"
    private const val LEVEL_WIDTH = 16
    private const val MAX_LEVEL = LEVEL_WIDTH - 1

    /**
     * Computes the perimeter fingerprint of an ink box given as ARGB pixels, row by row.
     *
     * @param pixels `width * height` non-premultiplied ARGB colors, as returned by
     *   `Bitmap.getPixels`.
     * @param bandPx thickness in pixels of each edge strip (clamped to `height` for top/bottom and
     *   `width` for left/right). Must be positive.
     */
    fun of(pixels: IntArray, width: Int, height: Int, bandPx: Int): PerimeterFingerprint {
      require(width > 0 && height > 0 && pixels.size.toLong() == width.toLong() * height) {
        "Expected ${width}x$height pixels, got ${pixels.size}"
      }
      require(bandPx > 0) { "bandPx must be positive: $bandPx" }
      val bandY = minOf(bandPx, height)
      val bandX = minOf(bandPx, width)
      val out = StringBuilder(LENGTH)
      appendHorizontalStrip(pixels, width, 0, bandY, out)
      appendHorizontalStrip(pixels, width, height - bandY, height, out)
      appendVerticalStrip(pixels, width, height, 0, bandX, out)
      appendVerticalStrip(pixels, width, height, width - bandX, width, out)
      return PerimeterFingerprint(out.toString())
    }

    private fun appendHorizontalStrip(
      pixels: IntArray,
      width: Int,
      yStart: Int,
      yEnd: Int,
      out: StringBuilder,
    ) {
      val cellArea = width.toLong() * (yEnd - yStart)
      for (seg in 0 until EDGE_SEGMENTS) {
        var alpha = 0L
        var red = 0L
        var green = 0L
        var blue = 0L
        val xFirst = seg * width / EDGE_SEGMENTS
        val xEnd = ((seg + 1) * width + EDGE_SEGMENTS - 1) / EDGE_SEGMENTS
        for (y in yStart until yEnd) {
          val row = y * width
          for (x in xFirst until xEnd) {
            val weight =
              maxOf(
                  0,
                  minOf((x + 1) * EDGE_SEGMENTS, (seg + 1) * width) -
                    maxOf(x * EDGE_SEGMENTS, seg * width),
                )
                .toLong()
            val color = pixels[row + x]
            val a = (color ushr 24) and 0xFF
            alpha += weight * a
            red += weight * a * ((color shr 16) and 0xFF)
            green += weight * a * ((color shr 8) and 0xFF)
            blue += weight * a * (color and 0xFF)
          }
        }
        out.append(digit(alpha, cellArea))
        out.append(digit(red, cellArea * 255))
        out.append(digit(green, cellArea * 255))
        out.append(digit(blue, cellArea * 255))
      }
    }

    private fun appendVerticalStrip(
      pixels: IntArray,
      width: Int,
      height: Int,
      xStart: Int,
      xEnd: Int,
      out: StringBuilder,
    ) {
      val cellArea = height.toLong() * (xEnd - xStart)
      for (seg in 0 until EDGE_SEGMENTS) {
        var alpha = 0L
        var red = 0L
        var green = 0L
        var blue = 0L
        val yFirst = seg * height / EDGE_SEGMENTS
        val yEnd = ((seg + 1) * height + EDGE_SEGMENTS - 1) / EDGE_SEGMENTS
        for (y in yFirst until yEnd) {
          val weight =
            maxOf(
                0,
                minOf((y + 1) * EDGE_SEGMENTS, (seg + 1) * height) -
                  maxOf(y * EDGE_SEGMENTS, seg * height),
              )
              .toLong()
          val row = y * width
          for (x in xStart until xEnd) {
            val color = pixels[row + x]
            val a = (color ushr 24) and 0xFF
            alpha += weight * a
            red += weight * a * ((color shr 16) and 0xFF)
            green += weight * a * ((color shr 8) and 0xFF)
            blue += weight * a * (color and 0xFF)
          }
        }
        out.append(digit(alpha, cellArea))
        out.append(digit(red, cellArea * 255))
        out.append(digit(green, cellArea * 255))
        out.append(digit(blue, cellArea * 255))
      }
    }

    private fun digit(sum: Long, divisor: Long): Char =
      HEX_DIGITS[(sum / (divisor * LEVEL_WIDTH)).toInt().coerceAtMost(MAX_LEVEL)]
  }
}
