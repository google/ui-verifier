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

package com.google.uiverification.diff

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class ToleranceTest {

  @Test
  fun at_isTheLargestTerm() {
    val tolerance = Tolerance(px = 2f, dp = 1f, percent = 10f)

    assertThat(tolerance.at(density = 1f, sizePx = 10f)).isEqualTo(2f)
    assertThat(tolerance.at(density = 3f, sizePx = 10f)).isEqualTo(3f)
    assertThat(tolerance.at(density = 3f, sizePx = 50f)).isEqualTo(5f)
    assertThat(Tolerance().at(density = 3f, sizePx = 50f)).isEqualTo(0f)
  }

  /** The default position tolerance per density: 2 px up to xhdpi, then 1 dp. */
  @Test
  fun defaultPositionTolerance_perDensity() {
    val tolerance = DiffConfig.DEFAULT_POSITION_TOLERANCE
    val perDensity = listOf(1f, 1.5f, 2f, 3f, 4f).map { tolerance.at(it, 100f) }

    assertThat(perDensity).containsExactly(2f, 2f, 2f, 3f, 4f).inOrder()
  }

  /** The default font size tolerance: 3 px up to 37.5 px, then 8% of the legacy size. */
  @Test
  fun defaultFontSizeTolerance_perSize() {
    val tolerance = DiffConfig.DEFAULT_FONT_SIZE_TOLERANCE

    assertThat(tolerance.at(1f, 16f)).isEqualTo(3f)
    assertThat(tolerance.at(2f, 32f)).isEqualTo(3f)
    assertThat(tolerance.at(3f, 48f)).isWithin(0.001f).of(3.84f)
  }

  @Test
  fun parse_readsTermsInAnyOrderAndANumberAsPixels() {
    assertThat(Tolerance.parse("2px or 1dp")).isEqualTo(Tolerance(px = 2f, dp = 1f))
    assertThat(Tolerance.parse("1dp or 2")).isEqualTo(Tolerance(px = 2f, dp = 1f))
    assertThat(Tolerance.parse(" 8% or 3.5 px ")).isEqualTo(Tolerance(px = 3.5f, percent = 8f))
    assertThat(Tolerance.parse("0")).isEqualTo(Tolerance())
  }

  @Test
  fun parse_rejectsOtherForms() {
    for (text in listOf("", "two", "2em", "-1", "2px 1dp", "2px or", "2px or 3px", "NaN")) {
      assertThrows(IllegalArgumentException::class.java) { Tolerance.parse(text) }
    }
  }

  @Test
  fun toString_writesTheTermsAsParsed() {
    assertThat(Tolerance(px = 2f, dp = 1f).toString()).isEqualTo("2px or 1dp")
    assertThat(Tolerance(px = 3.5f, percent = 8f).toString()).isEqualTo("3.5px or 8%")
    assertThat(Tolerance().toString()).isEqualTo("0px")
    assertThat(Tolerance.parse(Tolerance(px = 2f, dp = 1f, percent = 0.5f).toString()))
      .isEqualTo(Tolerance(px = 2f, dp = 1f, percent = 0.5f))
  }

  @Test
  fun tolerances_rejectANonPositiveDensity() {
    assertThrows(IllegalArgumentException::class.java) { DiffConfig().at(0f) }
  }
}
