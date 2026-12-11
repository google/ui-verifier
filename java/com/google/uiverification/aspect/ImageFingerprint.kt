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
 * A coarse, toolkit-neutral description of what an image looks like.
 *
 * The same icon drawn by a View and by Compose rarely matches pixel for pixel: anti-aliasing and
 * subpixel placement differ between the two graphics pipelines. The fingerprint keeps the coarse
 * picture and drops that noise. It is computed by [of] from the image's pixels:
 * 1. The image is divided into a [GRID] x [GRID] grid of cells of equal area, whatever its size in
 *    pixels. Cell edges do not have to fall on pixel edges: a pixel cut by a cell edge counts in
 *    each cell in proportion to the part of it that lies there. All arithmetic is exact integer
 *    arithmetic, so the result does not depend on a scaling filter, on the platform, or on the API
 *    level. An image of 32 x 32 pixels gets cells of 5 1/3 pixels; an image of 24 x 24 pixels gets
 *    cells of exactly 4.
 * 2. Each cell is averaged with premultiplied colors: a pixel's color counts in proportion to its
 *    alpha, so a transparent pixel contributes nothing whatever its color, and a half covered edge
 *    pixel contributes half of its color.
 * 3. Each average channel (alpha, and red, green, and blue premultiplied by alpha) is reduced from
 *    256 to 16 levels (`value / 16`, rounded down) and written as one hex digit.
 *
 * The result is [GRID] x [GRID] x 4 = 144 lowercase hex digits, 4 per cell (alpha, red, green,
 * blue), cells in rows from the top left.
 *
 * Because cells divide the image, not the screen, the fingerprint does not depend on the image's
 * size or position: a capture must report those separately and pass only the pixels of the image's
 * own ink box. A difference smaller than one level in a cell is not seen, for example a color that
 * changes one channel by less than 16 in 255.
 *
 * @property hex the 144 hex digits.
 */
@JvmInline
value class ImageFingerprint(val hex: String) {

  init {
    require(hex.length == LENGTH && hex.all { it in HEX_DIGITS }) { "Bad fingerprint '$hex'" }
  }

  /**
   * Returns the largest difference, in levels, between the same channel of the same cell in this
   * fingerprint and [other]. 0 means identical. An average that falls just below a level boundary
   * on one side and just above it on the other differs by 1, however small the difference in
   * pixels.
   */
  fun maxDifference(other: ImageFingerprint): Int {
    var max = 0
    for (i in 0 until LENGTH) {
      max = maxOf(max, abs(level(i) - other.level(i)))
    }
    return max
  }

  /**
   * Returns the sum, over every channel of every cell, of the difference in levels to [other]. It
   * is at most 144 x 15 = 2160, whatever the size of the images, so it cannot overflow.
   */
  fun totalDifference(other: ImageFingerprint): Int {
    var sum = 0
    for (i in 0 until LENGTH) {
      sum += abs(level(i) - other.level(i))
    }
    return sum
  }

  /**
   * Whether [other] differs from this fingerprint only as far as a change in coverage explains: in
   * every cell, alpha differs by at most [alphaLevels], and each color channel by at most the
   * cell's alpha difference plus one level.
   *
   * Color channels are premultiplied by alpha, so a cell that an edge covers a little more or less
   * changes its color channels by at most as many levels as its alpha, plus one for the rounding of
   * each level down. Another tint or color keeps the alpha and changes the color channels, so it
   * never passes beyond the one level that [maxDifference] already allows; a different shape
   * changes alpha by more than an anti-aliased edge can.
   */
  fun differsOnlyInCoverage(other: ImageFingerprint, alphaLevels: Int): Boolean {
    for (cell in 0 until GRID * GRID) {
      val i = cell * 4
      val alpha = abs(level(i) - other.level(i))
      if (alpha > alphaLevels) return false
      for (channel in 1..3) {
        if (abs(level(i + channel) - other.level(i + channel)) > alpha + 1) return false
      }
    }
    return true
  }

  /**
   * Whether the interior of the image (all cells strictly inside the outer 1-cell border of the
   * [GRID] x [GRID] grid) is opaque: every interior cell has alpha at [MAX_LEVEL] (`0xf`, i.e.
   * average alpha at least 240/255). Distinguishes a solid or rounded-corner opaque fill from a
   * translucent scrim or a hollow border.
   */
  fun isOpaqueInterior(): Boolean {
    for (cellY in 1 until GRID - 1) {
      for (cellX in 1 until GRID - 1) {
        val cell = cellY * GRID + cellX
        if (level(cell * 4) < MAX_LEVEL) return false
      }
    }
    return true
  }

  private fun level(index: Int): Int = HEX_DIGITS.indexOf(hex[index])

  companion object {
    /** The number of cells along each side of the grid. */
    const val GRID = 6

    private const val LENGTH = GRID * GRID * 4
    private const val HEX_DIGITS = "0123456789abcdef"
    private const val LEVEL_WIDTH = 16
    private const val MAX_LEVEL = LEVEL_WIDTH - 1

    /**
     * Computes the fingerprint of an image given as ARGB pixels, row by row.
     *
     * @param pixels `width * height` colors that are not premultiplied, as returned by
     *   `Bitmap.getPixels`.
     */
    fun of(pixels: IntArray, width: Int, height: Int): ImageFingerprint {
      require(width > 0 && height > 0 && pixels.size.toLong() == width.toLong() * height) {
        "Expected ${width}x$height pixels, got ${pixels.size}"
      }
      // The average of a channel over a cell is the sum, over the pixels that overlap the cell, of
      // the pixel's value times the area of the pixel inside the cell, divided by the cell's area.
      // A pixel wholly inside the cell therefore counts with weight 1 / (pixels per cell), and a
      // pixel cut by a cell edge with the part of that weight that lies in the cell.
      //
      // Cell edges usually fall inside pixels (6 cells over 32 pixels are 5 1/3 pixels wide), so
      // lengths are measured in units of 1/GRID pixel to keep all of this in integers: pixel x
      // spans [x * GRID, (x + 1) * GRID) and cell c spans [c * size, (c + 1) * size) along an axis
      // of size pixels. In these units a pixel has an area of GRID * GRID, a cell an area of
      // width * height ([cellArea]), and `weight` below is the area of the pixel that lies inside
      // the cell. For a 32 x 32 image, a pixel wholly inside a cell has weight 36 of a cell area
      // of 1024, that is, 1 / (5 1/3 * 5 1/3) as above; the pixel at x = 5 lies in units 30..36
      // and cell 0 ends at 32, so only 2 of its 6 units, a third of the pixel, count in cell 0.
      val cellArea = width.toLong() * height
      val out = StringBuilder(LENGTH)
      for (cellY in 0 until GRID) {
        for (cellX in 0 until GRID) {
          var alpha = 0L
          var red = 0L
          var green = 0L
          var blue = 0L
          for (y in firstPixel(cellY, height) until endPixel(cellY, height)) {
            val weightY = overlap(y, cellY, height)
            for (x in firstPixel(cellX, width) until endPixel(cellX, width)) {
              val weight = weightY.toLong() * overlap(x, cellX, width)
              val color = pixels[y * width + x]
              val a = (color ushr 24) and 0xFF
              // Color channels are summed as color * alpha and divided by 255 once per cell, so
              // that no pixel is rounded on its own.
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
      return ImageFingerprint(out.toString())
    }

    /** The first pixel, along an axis of [size] pixels, that overlaps [cell]. */
    private fun firstPixel(cell: Int, size: Int): Int = cell * size / GRID

    /** One past the last pixel, along an axis of [size] pixels, that overlaps [cell]. */
    private fun endPixel(cell: Int, size: Int): Int = ((cell + 1) * size + GRID - 1) / GRID

    /**
     * The length, in 1/GRID pixel, of the part of [pixel] that lies inside [cell] along one axis of
     * [size] pixels, or 0 if they do not meet. The pixel spans `pixel * GRID` to `(pixel + 1) *
     * GRID` and the cell spans `cell * size` to `(cell + 1) * size`; the result is the length of
     * the intersection of the two spans, GRID for a pixel wholly inside the cell.
     */
    private fun overlap(pixel: Int, cell: Int, size: Int): Int =
      maxOf(0, minOf((pixel + 1) * GRID, (cell + 1) * size) - maxOf(pixel * GRID, cell * size))

    /**
     * The hex digit of the level of a channel whose average over a cell is `sum / divisor`, a value
     * in 0..255. The level is that average divided by 16, rounded down. It is computed as `sum /
     * (divisor * 16)`, so that the average is never rounded on its own.
     *
     * For alpha, `sum` is the weighted sum of the alphas and `divisor` the cell's area. For a color
     * channel, `sum` is the weighted sum of alpha times the channel (the premultiplied channel,
     * times 255) and `divisor` is the cell's area times 255. The average is at most 255, so the
     * level is at most 15; the bound only guards the arithmetic.
     */
    private fun digit(sum: Long, divisor: Long): Char =
      HEX_DIGITS[(sum / (divisor * LEVEL_WIDTH)).toInt().coerceAtMost(MAX_LEVEL)]
  }
}
