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
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class TextStyleRunTest {

  @Test
  fun adjacentSegmentsInOneStyle_areMerged() {
    val runs =
      TextStyleRun.normalize(
        "Hello World",
        listOf(
          TextStyleRun(0, 3, PLAIN),
          TextStyleRun(3, 6, PLAIN),
          TextStyleRun(6, 8, BOLD),
          TextStyleRun(8, 11, BOLD),
        ),
      )

    assertThat(runs).containsExactly(TextStyleRun(0, 6, PLAIN), TextStyleRun(6, 11, BOLD)).inOrder()
  }

  @Test
  fun aSpaceTakesTheStyleBeforeIt() {
    // A bold span that ends after the space and one that ends before it draw the same.
    val withSpace =
      TextStyleRun.normalize(
        "Hello World",
        listOf(TextStyleRun(0, 6, BOLD), TextStyleRun(6, 11, PLAIN)),
      )
    val withoutSpace =
      TextStyleRun.normalize(
        "Hello World",
        listOf(TextStyleRun(0, 5, BOLD), TextStyleRun(5, 11, PLAIN)),
      )

    assertThat(withSpace).isEqualTo(withoutSpace)
    assertThat(withSpace).containsExactly(TextStyleRun(0, 6, BOLD), TextStyleRun(6, 11, PLAIN))
  }

  @Test
  fun leadingAndTrailingWhitespace_isDropped() {
    val runs =
      TextStyleRun.normalize(
        "  Hi you ",
        listOf(TextStyleRun(0, 2, BOLD), TextStyleRun(2, 5, PLAIN), TextStyleRun(5, 9, BOLD)),
      )

    assertThat(runs).containsExactly(TextStyleRun(0, 3, PLAIN), TextStyleRun(3, 6, BOLD)).inOrder()
  }

  @Test
  fun oneStyle_givesOneRun_andWhitespaceNone() {
    assertThat(TextStyleRun.normalize("Hi", listOf(TextStyleRun(0, 2, BOLD))))
      .containsExactly(TextStyleRun(0, 2, BOLD))
    assertThat(TextStyleRun.normalize("  ", listOf(TextStyleRun(0, 2, BOLD)))).isEmpty()
  }

  private companion object {
    val PLAIN = TextStyle(color = Argb(0xFF000000.toInt()), 16f, 400, false)
    val BOLD = PLAIN.copy(fontWeight = 700)
  }
}
