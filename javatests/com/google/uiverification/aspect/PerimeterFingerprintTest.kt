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
class PerimeterFingerprintTest {

  @Test
  fun solidColorFillsAll24Cells() {
    val fp = PerimeterFingerprint.of(IntArray(12 * 12) { RED }, 12, 12, bandPx = 2)

    assertThat(fp.hex).hasLength(96)
    assertThat(fp.hex).isEqualTo("ff00".repeat(24))
    assertThat(fp.maxDifference(fp)).isEqualTo(0)
    assertThat(fp.totalDifference(fp)).isEqualTo(0)
  }

  @Test
  fun edgesAreOrderedTopBottomLeftRight() {
    // 12x12 image with 1px colored strips only on the interior of each edge (avoiding corners so
    // each edge is isolated to its middle 4 segments).
    val pixels = IntArray(12 * 12)
    for (x in 2 until 10) {
      pixels[0 * 12 + x] = RED // top edge
      pixels[11 * 12 + x] = GREEN // bottom edge
    }
    for (y in 2 until 10) {
      pixels[y * 12 + 0] = BLUE // left edge
      pixels[y * 12 + 11] = WHITE // right edge
    }

    val cells = PerimeterFingerprint.of(pixels, 12, 12, bandPx = 1).hex.chunked(4)

    assertThat(cells.subList(0, 6))
      .containsExactly("0000", "ff00", "ff00", "ff00", "ff00", "0000")
      .inOrder()
    assertThat(cells.subList(6, 12))
      .containsExactly("0000", "f0f0", "f0f0", "f0f0", "f0f0", "0000")
      .inOrder()
    assertThat(cells.subList(12, 18))
      .containsExactly("0000", "f00f", "f00f", "f00f", "f00f", "0000")
      .inOrder()
    assertThat(cells.subList(18, 24))
      .containsExactly("0000", "ffff", "ffff", "ffff", "ffff", "0000")
      .inOrder()
  }

  @Test
  fun transparentPixelsCountForNothingWhateverTheirColor() {
    val transparentRed = PerimeterFingerprint.of(IntArray(64) { 0x00FF0000 }, 8, 8, bandPx = 2)
    val transparentWhite = PerimeterFingerprint.of(IntArray(64) { 0x00FFFFFF }, 8, 8, bandPx = 2)

    assertThat(transparentRed.hex).isEqualTo("0000".repeat(24))
    assertThat(transparentWhite).isEqualTo(transparentRed)
  }

  @Test
  fun colorsAreAveragedPremultipliedByAlpha() {
    val halfTransparent = IntArray(144) { 0x80FFFFFF.toInt() }

    assertThat(PerimeterFingerprint.of(halfTransparent, 12, 12, bandPx = 2).hex)
      .isEqualTo("8888".repeat(24))
  }

  @Test
  fun bandLargerThanImageClampsCleanly() {
    val fp = PerimeterFingerprint.of(IntArray(4) { BLUE }, 2, 2, bandPx = 10)

    assertThat(fp.hex).isEqualTo("f00f".repeat(24))
  }

  @Test
  fun thinBorderOnLargeCardIsNotDiluted() {
    val width = 600
    val height = 400
    val fillOnly = IntArray(width * height) { WHITE }
    val withBorder = IntArray(width * height) { WHITE }
    for (x in 0 until width) {
      withBorder[0 * width + x] = RED
      withBorder[(height - 1) * width + x] = RED
    }
    for (y in 0 until height) {
      withBorder[y * width + 0] = RED
      withBorder[y * width + (width - 1)] = RED
    }

    val fpFill = PerimeterFingerprint.of(fillOnly, width, height, bandPx = 1)
    val fpBorder = PerimeterFingerprint.of(withBorder, width, height, bandPx = 1)

    assertThat(fpFill.maxDifference(fpBorder)).isEqualTo(15)
  }

  @Test
  fun differencesAreCountedInLevels() {
    val red = PerimeterFingerprint("ff00".repeat(24))
    val darkRed = PerimeterFingerprint("f800".repeat(24))

    assertThat(red.maxDifference(darkRed)).isEqualTo(7)
    assertThat(red.totalDifference(darkRed)).isEqualTo(7 * 24)
  }

  @Test
  fun rejectsBadInputs() {
    assertThrows(IllegalArgumentException::class.java) { PerimeterFingerprint("xyz") }
    assertThrows(IllegalArgumentException::class.java) { PerimeterFingerprint("f".repeat(95)) }
    assertThrows(IllegalArgumentException::class.java) { PerimeterFingerprint("f".repeat(144)) }
    assertThrows(IllegalArgumentException::class.java) { PerimeterFingerprint("F".repeat(96)) }
    assertThrows(IllegalArgumentException::class.java) {
      PerimeterFingerprint.of(IntArray(10), 4, 4, bandPx = 2)
    }
    assertThrows(IllegalArgumentException::class.java) {
      PerimeterFingerprint.of(IntArray(0), 0, 0, bandPx = 2)
    }
    assertThrows(IllegalArgumentException::class.java) {
      PerimeterFingerprint.of(IntArray(16), 4, 4, bandPx = 0)
    }
    assertThrows(IllegalArgumentException::class.java) {
      PerimeterFingerprint.of(IntArray(16), 4, 4, bandPx = -1)
    }
  }

  private companion object {
    const val RED = 0xFFFF0000.toInt()
    const val GREEN = 0xFF00FF00.toInt()
    const val BLUE = 0xFF0000FF.toInt()
    const val WHITE = 0xFFFFFFFF.toInt()
  }
}
