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

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class ImageFingerprintTest {

  @Test
  fun solidColorFillsEveryCell() {
    assertThat(fingerprint(IntArray(36) { RED }, 6, 6).hex).isEqualTo("ff00".repeat(36))
  }

  @Test
  fun identicalImagesHaveTheSameFingerprint() {
    val first = fingerprint(render(24, BLACK, ::plus), 24, 24)
    val second = fingerprint(render(24, BLACK, ::plus), 24, 24)

    assertThat(first).isEqualTo(second)
    assertThat(first.maxDifference(second)).isEqualTo(0)
    assertThat(first.totalDifference(second)).isEqualTo(0)
  }

  @Test
  fun transparentPixelsCountForNothingWhateverTheirColor() {
    val transparentRed = fingerprint(IntArray(64) { 0x00FF0000 }, 8, 8)
    val transparentWhite = fingerprint(IntArray(64) { 0x00FFFFFF }, 8, 8)

    assertThat(transparentRed.hex).isEqualTo("0000".repeat(36))
    assertThat(transparentWhite).isEqualTo(transparentRed)
  }

  @Test
  fun colorsAreAveragedPremultipliedByAlpha() {
    // Half the pixels opaque white, half transparent: alpha and each color average to 127.5, which
    // is level 7.
    val halfCovered = IntArray(144) { if (it % 2 == 0) WHITE else 0 }
    // Every pixel half transparent white: alpha and each premultiplied color are 128, level 8.
    val halfTransparent = IntArray(144) { 0x80FFFFFF.toInt() }

    assertThat(fingerprint(halfCovered, 12, 12).hex).isEqualTo("7777".repeat(36))
    assertThat(fingerprint(halfTransparent, 12, 12).hex).isEqualTo("8888".repeat(36))
  }

  @Test
  fun cellsAreInRowsFromTheTopLeft() {
    val hex = fingerprint(leftHalf(12, BLACK), 12, 12).hex

    assertThat(hex.chunked(4).take(6))
      .containsExactly("f000", "f000", "f000", "0000", "0000", "0000")
      .inOrder()
  }

  @Test
  fun sameShapeAtSizesThatAreMultiplesOfTheGridHasTheSameFingerprint() {
    assertThat(fingerprint(leftHalf(24, BLACK), 24, 24))
      .isEqualTo(fingerprint(leftHalf(48, BLACK), 48, 48))
  }

  @Test
  fun pixelCutByCellEdgesCountsInEachCellByItsArea() {
    // Five pixels across six cells: the middle pixel covers 3/5 of cell 2 and 3/5 of cell 3
    // (cells are 5/6 pixel wide), so both cells average 255 * 3/5 = 153, level 9.
    val row = intArrayOf(0, 0, BLACK, 0, 0)

    assertThat(fingerprint(row, 5, 1).hex.chunked(4).take(6))
      .containsExactly("0000", "0000", "9000", "9000", "0000", "0000")
      .inOrder()
  }

  @Test
  fun lastRowsAndColumnsOfA32PixelImageCount() {
    // Cells of a whole 32 / 6 = 5 pixels would never read the last 2 pixels of each row and
    // column. Here the last cell column and row cover pixels 26 2/3 to 32, of which the last 2
    // pixels are 3/8: 255 * 3/8 = 95.6, level 5.
    val rightColumns = IntArray(32 * 32) { if (it % 32 >= 30) BLACK else 0 }
    val bottomRows = IntArray(32 * 32) { if (it / 32 >= 30) BLACK else 0 }

    assertThat(fingerprint(rightColumns, 32, 32).hex.chunked(4).take(6))
      .containsExactly("0000", "0000", "0000", "0000", "0000", "5000")
      .inOrder()
    assertThat(fingerprint(bottomRows, 32, 32).hex.chunked(4).takeLast(6))
      .containsExactly("5000", "5000", "5000", "5000", "5000", "5000")
  }

  @Test
  fun imageSmallerThanTheGridIsSpreadOverAllCells() {
    assertThat(fingerprint(intArrayOf(RED, RED, RED, RED), 2, 2).hex).isEqualTo("ff00".repeat(36))
  }

  @Test
  fun sameIconMovedOnTheScreenHasTheSameFingerprintInItsInkBox() {
    val atOrigin = inkFingerprint(render(32, BLACK, ::plus, offsetX = 0f), 32)
    val moved = inkFingerprint(render(32, BLACK, ::plus, offsetX = 3f), 32)

    assertThat(moved).isEqualTo(atOrigin)
  }

  @Test
  fun iconMovedByOnePixelInAFixedFrameDiffers() {
    // The fingerprint describes the pixels it is given. A capture that passed a fixed frame instead
    // of the ink box would see a 1 px move of a 24 px icon as a different image.
    val atOrigin = fingerprint(render(24, BLACK, ::plus, offsetX = 0f), 24, 24)
    val moved = fingerprint(render(24, BLACK, ::plus, offsetX = 1f), 24, 24)

    assertThat(atOrigin.maxDifference(moved)).isEqualTo(4)
  }

  @Test
  fun halfPixelShiftOfTheSameIconChangesItsInkBoxFingerprintSlightly() {
    // Drawn half a pixel to the right, the icon's vertical edges become half covered pixels, as
    // when the two toolkits place an icon on different subpixels.
    val atOrigin = inkFingerprint(render(32, BLACK, ::plus, offsetX = 0f), 32)
    val shifted = inkFingerprint(render(32, BLACK, ::plus, offsetX = 0.5f), 32)

    assertThat(atOrigin.maxDifference(shifted)).isEqualTo(1)
    assertThat(atOrigin.totalDifference(shifted)).isEqualTo(4)
  }

  @Test
  fun tintChangeDiffers() {
    // The primary colors of the Material 2 and Material 3 baseline themes. Green differs by 80 in
    // 255, but no cell is fully covered by the plus, and premultiplied colors scale with coverage,
    // so the largest difference is 3 levels instead of 5.
    val material2 = fingerprint(render(24, 0xFF6200EE.toInt(), ::plus), 24, 24)
    val material3 = fingerprint(render(24, 0xFF6750A4.toInt(), ::plus), 24, 24)

    assertThat(material2.maxDifference(material3)).isEqualTo(3)
    assertThat(material2.totalDifference(material3)).isEqualTo(56)
  }

  @Test
  fun tintChangeBelowOneLevelIsNotSeen() {
    val red = fingerprint(IntArray(36) { RED }, 6, 6)
    val almostRed = fingerprint(IntArray(36) { 0xFFF00000.toInt() }, 6, 6)

    assertThat(red).isEqualTo(almostRed)
  }

  @Test
  fun differentIconDiffers() {
    val plus = fingerprint(render(24, BLACK, ::plus), 24, 24)
    val ring = fingerprint(render(24, BLACK, ::ring), 24, 24)

    assertThat(plus.maxDifference(ring)).isEqualTo(11)
    assertThat(plus.totalDifference(ring)).isEqualTo(124)
  }

  @Test
  fun sameIconAt24And20PixelsHasTheSameFingerprint() {
    // Size is not part of the fingerprint: a capture compares it from the image bounds.
    val large = fingerprint(render(24, BLACK, ::plus), 24, 24)
    val small = fingerprint(render(20, BLACK, ::plus), 20, 20)

    assertThat(small).isEqualTo(large)
  }

  @Test
  fun halfTransparentIconDiffers() {
    val opaque = fingerprint(render(24, BLACK, ::plus), 24, 24)
    val halfTransparent = fingerprint(render(24, 0x80000000.toInt(), ::plus), 24, 24)

    assertThat(opaque.maxDifference(halfTransparent)).isEqualTo(6)
  }

  @Test
  fun differencesAreCountedInLevels() {
    val red = fingerprint(IntArray(36) { RED }, 6, 6)
    val darkRed = fingerprint(IntArray(36) { 0xFF800000.toInt() }, 6, 6)

    assertThat(red.maxDifference(darkRed)).isEqualTo(15 - 8)
    assertThat(red.totalDifference(darkRed)).isEqualTo((15 - 8) * 36)
  }

  @Test
  fun wrongPixelCountIsRejected() {
    assertThrows(IllegalArgumentException::class.java) { fingerprint(IntArray(10), 4, 4) }
  }

  @Test
  fun emptyImageIsRejected() {
    assertThrows(IllegalArgumentException::class.java) { fingerprint(IntArray(0), 0, 0) }
  }

  @Test
  fun malformedHexIsRejected() {
    assertThrows(IllegalArgumentException::class.java) { ImageFingerprint("xyz") }
    assertThrows(IllegalArgumentException::class.java) { ImageFingerprint("F".repeat(144)) }
  }

  private fun fingerprint(pixels: IntArray, width: Int, height: Int): ImageFingerprint =
    ImageFingerprint.of(pixels, width, height)

  /** The fingerprint of the bounding box of the pixels of a [side] x [side] image that have ink. */
  private fun inkFingerprint(pixels: IntArray, side: Int): ImageFingerprint {
    var left = side
    var top = side
    var right = 0
    var bottom = 0
    for (y in 0 until side) {
      for (x in 0 until side) {
        if (pixels[y * side + x] ushr 24 != 0) {
          left = minOf(left, x)
          top = minOf(top, y)
          right = maxOf(right, x + 1)
          bottom = maxOf(bottom, y + 1)
        }
      }
    }
    val width = right - left
    val height = bottom - top
    val crop = IntArray(width * height) { pixels[(top + it / width) * side + left + it % width] }
    return fingerprint(crop, width, height)
  }

  /** A [side] x [side] image whose left half is [color]. */
  private fun leftHalf(side: Int, color: Int): IntArray =
    IntArray(side * side) { if (it % side < side / 2) color else 0 }

  /**
   * Renders [shape] in [color] into a [side] x [side] image, with [SAMPLES] x [SAMPLES] samples per
   * pixel for anti-aliasing, as an image would be read with `Bitmap.getPixels`: the alpha of
   * [color] scaled by coverage, the color channels unchanged.
   *
   * @param shape whether a point, in pixels from the top left of a 20 x 20 design scaled to [side],
   *   is inside the shape.
   * @param offsetX how far to the right, in pixels, the shape is drawn.
   */
  private fun render(
    side: Int,
    color: Int,
    shape: (Float, Float) -> Boolean,
    offsetX: Float = 0f,
  ): IntArray {
    val scale = DESIGN_SIDE / side.toFloat()
    val pixels = IntArray(side * side)
    for (y in 0 until side) {
      for (x in 0 until side) {
        var covered = 0
        for (sy in 0 until SAMPLES) {
          for (sx in 0 until SAMPLES) {
            val px = x + (sx + 0.5f) / SAMPLES - offsetX
            val py = y + (sy + 0.5f) / SAMPLES
            if (shape(px * scale, py * scale)) covered++
          }
        }
        val alpha = ((color ushr 24) * covered + SAMPLES * SAMPLES / 2) / (SAMPLES * SAMPLES)
        pixels[y * side + x] = (alpha shl 24) or (color and 0xFFFFFF)
      }
    }
    return pixels
  }

  private companion object {
    const val RED = 0xFFFF0000.toInt()
    const val BLACK = 0xFF000000.toInt()
    const val WHITE = 0xFFFFFFFF.toInt()
    const val SAMPLES = 16
    const val DESIGN_SIDE = 20f
  }
}

/** A plus sign: two bars 3 units thick, from 3 to 17, in a 20 x 20 design. */
private fun plus(x: Float, y: Float): Boolean =
  (x in 3f..17f && y in 8.5f..11.5f) || (y in 3f..17f && x in 8.5f..11.5f)

/** A ring: radius 4 to 7 around the center of a 20 x 20 design. */
private fun ring(x: Float, y: Float): Boolean {
  val squared = (x - 10f) * (x - 10f) + (y - 10f) * (y - 10f)
  return squared in 16f..49f
}
