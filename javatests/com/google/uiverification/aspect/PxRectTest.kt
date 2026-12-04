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
class PxRectTest {

  @Test
  fun widthAndHeight() {
    val rect = PxRect(left = 10f, top = 20f, right = 110f, bottom = 70f)

    assertThat(rect.width).isEqualTo(100f)
    assertThat(rect.height).isEqualTo(50f)
  }

  @Test
  fun emptyRectIsAllowed() {
    val rect = PxRect(left = 5f, top = 5f, right = 5f, bottom = 5f)

    assertThat(rect.width).isEqualTo(0f)
    assertThat(rect.height).isEqualTo(0f)
  }

  @Test
  fun valueEquality() {
    assertThat(PxRect(1f, 2f, 3f, 4f)).isEqualTo(PxRect(1f, 2f, 3f, 4f))
    assertThat(PxRect(1f, 2f, 3f, 4f)).isNotEqualTo(PxRect(1f, 2f, 3f, 5f))
  }

  @Test
  fun containsInclusive_countsTheRightAndBottomEdges() {
    val rect = PxRect(left = 0f, top = 0f, right = 100f, bottom = 50f)

    assertThat(PxPoint(100f, 50f) in rect).isFalse()
    assertThat(rect.containsInclusive(PxPoint(100f, 50f))).isTrue()
    assertThat(rect.containsInclusive(PxPoint(0f, 0f))).isTrue()
    assertThat(rect.containsInclusive(PxPoint(100.5f, 25f))).isFalse()
    assertThat(PxRect(5f, 5f, 5f, 10f).containsInclusive(PxPoint(5f, 7f))).isTrue()
  }

  @Test
  fun overlapArea_isTheSharedAreaOrZero() {
    val rect = PxRect(left = 0f, top = 0f, right = 100f, bottom = 50f)

    assertThat(rect.overlapArea(PxRect(50f, 25f, 150f, 75f))).isEqualTo(1250f)
    assertThat(rect.overlapArea(PxRect(100f, 0f, 150f, 50f))).isEqualTo(0f)
  }

  @Test
  fun of_integerEdgesAreKeptAsPixels() {
    val rect = PxRect.of(left = 30, top = 60, right = 330, bottom = 210)

    assertThat(rect).isEqualTo(PxRect(left = 30f, top = 60f, right = 330f, bottom = 210f))
  }

  @Test
  fun times_scalesEveryEdge() {
    val rect = PxRect(left = 10f, top = 20f, right = 110f, bottom = 70f)

    assertThat(rect * 1.5f).isEqualTo(PxRect(left = 15f, top = 30f, right = 165f, bottom = 105f))
  }

  @Test
  fun times_rejectsANegativeScale() {
    assertThrows(IllegalArgumentException::class.java) { PxRect(0f, 0f, 10f, 10f) * -1f }
    // An empty rectangle is not inverted by a negative scale, so the factor itself is checked.
    assertThrows(IllegalArgumentException::class.java) { PxRect(5f, 5f, 5f, 5f) * -1f }
  }

  @Test
  fun rejectsInvertedRect() {
    assertThrows(IllegalArgumentException::class.java) { PxRect(10f, 0f, 5f, 10f) }
    assertThrows(IllegalArgumentException::class.java) { PxRect(0f, 10f, 10f, 5f) }
  }

  @Test
  fun centerPointContainsAndOverlaps() {
    val rect = PxRect(left = 10f, top = 20f, right = 110f, bottom = 70f)

    assertThat(rect.center).isEqualTo(PxPoint(60f, 45f))
    assertThat(PxPoint(10f, 20f) in rect).isTrue()
    assertThat(PxPoint(60f, 45f) in rect).isTrue()
    assertThat(PxPoint(110f, 45f) in rect).isFalse()
    assertThat(PxPoint(60f, 70f) in rect).isFalse()
    assertThat(PxPoint(5f, 5f) in PxRect(5f, 5f, 5f, 5f)).isFalse()

    assertThat(PxRect(20f, 30f, 80f, 60f) in rect).isTrue()
    assertThat(rect in rect).isTrue()
    assertThat(PxRect(0f, 20f, 110f, 70f) in rect).isFalse()

    assertThat(rect overlaps PxRect(50f, 50f, 150f, 100f)).isTrue()
    assertThat(rect overlaps PxRect(110f, 20f, 150f, 70f)).isFalse()
    assertThat(rect overlaps PxRect(10f, 70f, 110f, 90f)).isFalse()
  }

  @Test
  fun rejectsNonFiniteEdges() {
    assertThrows(IllegalArgumentException::class.java) { PxRect(Float.NaN, 0f, 10f, 10f) }
    assertThrows(IllegalArgumentException::class.java) {
      PxRect(0f, 0f, Float.POSITIVE_INFINITY, 10f)
    }
    assertThrows(IllegalArgumentException::class.java) { PxPoint(Float.NaN, 0f) }
  }
}
