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

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Checks [PxAxisTransform]: which affine maps are axis aligned, and how it reorders pixels. */
@RunWith(JUnit4::class)
class PxAxisTransformTest {

  /**
   * For each of the eight turns and mirrors, every local pixel is reordered to the pixel whose
   * window center is where the map puts the local pixel's center.
   */
  @Test
  fun orient_putsEveryPixelWhereTheMapShowsIt() {
    for (map in MAPS) {
      val (a, b, c, d) = map
      val transform = checkNotNull(PxAxisTransform.of(a, b, c, d, TX, TY, WIDTH, HEIGHT)) { "$map" }
      val oriented = transform.orient(PIXELS, WIDTH, HEIGHT)
      val orientedWidth = transform.orientedWidth(WIDTH, HEIGHT)
      val orientedHeight = transform.orientedHeight(WIDTH, HEIGHT)
      assertThat(orientedWidth * orientedHeight).isEqualTo(PIXELS.size)
      for (y in 0 until HEIGHT) {
        for (x in 0 until WIDTH) {
          val windowX = a * (x + 0.5f) + b * (y + 0.5f) + TX
          val windowY = c * (x + 0.5f) + d * (y + 0.5f) + TY
          val scaleTranslate = transform.scaleTranslate
          val u = ((windowX - scaleTranslate.translateX) / scaleTranslate.scaleX - 0.5f)
          val v = ((windowY - scaleTranslate.translateY) / scaleTranslate.scaleY - 0.5f)
          assertThat(u).isEqualTo(Math.round(u).toFloat())
          assertThat(v).isEqualTo(Math.round(v).toFloat())
          assertThat(oriented[Math.round(v) * orientedWidth + Math.round(u)])
            .isEqualTo(PIXELS[y * WIDTH + x])
        }
      }
    }
  }

  @Test
  fun scaleAndMove_keepTheOrientation() {
    val transform = checkNotNull(PxAxisTransform.of(2f, 0f, 0f, 3f, TX, TY, WIDTH, HEIGHT))

    assertThat(transform.keepsOrientation).isTrue()
    assertThat(transform.scaleTranslate).isEqualTo(PxScaleTranslate(2f, 3f, TX, TY))
    assertThat(transform.orient(PIXELS, WIDTH, HEIGHT)).isSameInstanceAs(PIXELS)
  }

  @Test
  fun otherAngles_skewsAndZeroScales_areNotAxisAligned() {
    val cos45 = 0.70710677f
    assertThat(PxAxisTransform.of(cos45, -cos45, cos45, cos45, TX, TY, WIDTH, HEIGHT)).isNull()
    assertThat(PxAxisTransform.of(1f, 0.5f, 0f, 1f, TX, TY, WIDTH, HEIGHT)).isNull()
    assertThat(PxAxisTransform.of(0f, 0f, 0f, 1f, TX, TY, WIDTH, HEIGHT)).isNull()
    assertThat(PxAxisTransform.of(0f, 1f, 0f, 0f, TX, TY, WIDTH, HEIGHT)).isNull()
  }

  private companion object {
    const val WIDTH = 3
    const val HEIGHT = 2
    const val TX = 10f
    const val TY = 20f

    /** Every pixel differs, so a pixel put in the wrong place is seen. */
    val PIXELS = IntArray(WIDTH * HEIGHT) { 0xFF000000.toInt() or it }

    /**
     * The scale and skew values `(scaleX, skewX, skewY, scaleY)` of the turns by 0, 90, 180, and
     * 270 degrees, each also mirrored, at a scale of 2.
     */
    val MAPS =
      listOf(
        listOf(2f, 0f, 0f, 2f),
        listOf(-2f, 0f, 0f, 2f),
        listOf(2f, 0f, 0f, -2f),
        listOf(-2f, 0f, 0f, -2f),
        listOf(0f, 2f, 2f, 0f),
        listOf(0f, -2f, 2f, 0f),
        listOf(0f, 2f, -2f, 0f),
        listOf(0f, -2f, -2f, 0f),
      )
  }
}
