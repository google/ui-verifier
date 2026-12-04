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
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.TextAspect
import kotlin.math.abs
import kotlin.random.Random
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class AspectMatcherTest {

  @Test
  fun equalContent_isPairedWhereverItIs() {
    val result = match(listOf(text("Search", 0f)), listOf(text("Search", 300f)))

    assertThat(pairs(result)).containsExactly("Search@0 Search@300")
    assertThat(result.unmatchedLegacy).isEmpty()
    assertThat(result.unmatchedMigrated).isEmpty()
  }

  /** Nearest-first pairing would pair the second legacy row with the first migrated row. */
  @Test
  fun repeatedContent_movedByMoreThanHalfARow_isPairedRowByRow() {
    val legacy = listOf(text("Delete", 0f), text("Delete", 48f), text("Delete", 96f))
    val migrated = listOf(text("Delete", 30f), text("Delete", 78f), text("Delete", 126f))

    assertThat(pairs(match(legacy, migrated)))
      .containsExactly("Delete@0 Delete@30", "Delete@48 Delete@78", "Delete@96 Delete@126")
  }

  /** Moved by exactly one row, both pairings are as far in total; capture order decides. */
  @Test
  fun repeatedContent_movedByExactlyOneRow_keepsCaptureOrder() {
    val legacy = listOf(text("Delete", 0f), text("Delete", 48f), text("Delete", 96f))
    val migrated = listOf(text("Delete", 48f), text("Delete", 96f), text("Delete", 144f))

    assertThat(pairs(match(legacy, migrated)))
      .containsExactly("Delete@0 Delete@48", "Delete@48 Delete@96", "Delete@96 Delete@144")
  }

  @Test
  fun repeatedContent_inAnotherCaptureOrder_isPairedByPosition() {
    val legacy = listOf(text("OK", 0f), text("OK", 100f))
    val migrated = listOf(text("OK", 101f), text("OK", 1f))

    assertThat(pairs(match(legacy, migrated))).containsExactly("OK@0 OK@1", "OK@100 OK@101")
  }

  @Test
  fun repeatedContent_withFewerMigratedAspects_pairsTheNearest() {
    val legacy = listOf(text("Delete", 0f), text("Delete", 48f), text("Delete", 96f))
    val migrated = listOf(text("Delete", 50f))

    val result = match(legacy, migrated)

    assertThat(pairs(result)).containsExactly("Delete@48 Delete@50")
    assertThat(result.unmatchedLegacy.map(::label)).containsExactly("Delete@0", "Delete@96")
  }

  @Test
  fun changedContent_atTheSamePlace_isPaired() {
    val result = match(listOf(text("Search", 0f)), listOf(text("Find", 2f)))

    assertThat(pairs(result)).containsExactly("Search@0 Find@2")
  }

  @Test
  fun changedContent_elsewhere_isUnmatched() {
    val result = match(listOf(text("Search", 0f)), listOf(text("Find", 300f)))

    assertThat(result.matches).isEmpty()
    assertThat(result.unmatchedLegacy.map(::label)).containsExactly("Search@0")
    assertThat(result.unmatchedMigrated.map(::label)).containsExactly("Find@300")
  }

  @Test
  fun equalContent_winsOverOverlap() {
    // The migrated "Search" is drawn where the legacy "Find" was.
    val legacy = listOf(text("Find", 0f), text("Search", 300f))
    val migrated = listOf(text("Search", 0f))

    val result = match(legacy, migrated)

    assertThat(pairs(result)).containsExactly("Search@300 Search@0")
    assertThat(result.unmatchedLegacy.map(::label)).containsExactly("Find@0")
  }

  /** Aspects are tracked by position, so equal aspects are still paired one to one. */
  @Test
  fun equalAspects_arePairedOneToOne() {
    val same = text("Same", 0f)

    val result = match(listOf(same, same), listOf(same))

    assertThat(result.matches).hasSize(1)
    assertThat(result.unmatchedLegacy).hasSize(1)
    assertThat(result.unmatchedMigrated).isEmpty()
  }

  @Test
  fun assign_findsTheCheapestPairing() {
    val random = Random(7)
    for (trial in 0 until 300) {
      val rows = random.nextInt(0, 6)
      val columns = random.nextInt(0, 6)
      val first = Array(rows) { LongArray(columns) { random.nextLong(0, 4) } }
      val second = Array(rows) { LongArray(columns) { random.nextLong(0, 3) } }

      val assignment =
        AspectMatcher.assign(rows, columns) { r, c -> Pair(first[r][c], second[r][c]) }

      val message = "trial $trial: ${first.map { it.toList() }} ${second.map { it.toList() }}"
      assertWithMessage(message).that(assignment.count { it >= 0 }).isEqualTo(minOf(rows, columns))
      assertWithMessage(message)
        .that(assignment.filter { it >= 0 }.toSet())
        .hasSize(minOf(rows, columns))
      assertWithMessage(message)
        .that(total(assignment, first, second))
        .isEqualTo(cheapest(rows, columns, first, second))
    }
  }

  @Test
  fun iou_isSharedAreaOverCoveredArea() {
    val square = PxRect(0f, 0f, 10f, 10f)

    assertThat(AspectMatcher.iou(square, square)).isEqualTo(1f)
    // Shared 5 x 10 = 50; covered 100 + 100 - 50 = 150.
    assertThat(AspectMatcher.iou(square, PxRect(5f, 0f, 15f, 10f))).isWithin(1e-6f).of(1f / 3)
    assertThat(AspectMatcher.iou(square, PxRect(10f, 0f, 20f, 10f))).isEqualTo(0f)
    assertThat(AspectMatcher.iou(PxRect(5f, 5f, 5f, 5f), PxRect(5f, 5f, 5f, 5f))).isEqualTo(0f)
  }

  @Test
  fun centerDistance_isEuclidean() {
    assertThat(AspectMatcher.centerDistance(PxRect(0f, 0f, 2f, 2f), PxRect(3f, 4f, 5f, 6f)))
      .isEqualTo(5f)
  }

  // matchSimilar: contents that are the same within a tolerance. Here a content is a number, and
  // two numbers are similar when they differ by at most 1, which is not transitive.

  @Test
  fun similarContent_isPairedWhereverItIs() {
    val result = matchSimilar(listOf(text("5", 0f)), listOf(text("6", 300f)))

    assertThat(pairs(result)).containsExactly("5@0 6@300")
  }

  /** Nearest-first pairing would pair 2@0 with 1@0 and leave 0@100 and 3@100 apart. */
  @Test
  fun similarContent_makesAsManyPairsAsItCan() {
    val legacy = listOf(text("2", 0f), text("0", 100f))
    val migrated = listOf(text("1", 0f), text("3", 100f))

    val result = matchSimilar(legacy, migrated)

    assertThat(pairs(result)).containsExactly("2@0 3@100", "0@100 1@0")
    assertThat(result.unmatchedLegacy).isEmpty()
    assertThat(result.unmatchedMigrated).isEmpty()
  }

  @Test
  fun similarContent_repeated_isPairedByLeastTotalDistance() {
    val legacy = listOf(text("4", 0f), text("4", 48f), text("4", 96f))
    val migrated = listOf(text("5", 30f), text("4", 78f), text("3", 126f))

    assertThat(pairs(matchSimilar(legacy, migrated)))
      .containsExactly("4@0 5@30", "4@48 4@78", "4@96 3@126")
  }

  @Test
  fun contentThatIsNotSimilar_atTheSamePlace_isPairedByOverlap() {
    val result = matchSimilar(listOf(text("1", 0f)), listOf(text("9", 2f)))

    assertThat(pairs(result)).containsExactly("1@0 9@2")
  }

  @Test
  fun contentThatIsNotSimilar_elsewhere_isUnmatched() {
    val result = matchSimilar(listOf(text("1", 0f)), listOf(text("9", 300f)))

    assertThat(result.matches).isEmpty()
    assertThat(result.unmatchedLegacy.map(::label)).containsExactly("1@0")
    assertThat(result.unmatchedMigrated.map(::label)).containsExactly("9@300")
  }

  @Test
  fun similarContent_winsOverOverlap() {
    val legacy = listOf(text("1", 0f))
    val migrated = listOf(text("9", 0f), text("2", 300f))

    val result = matchSimilar(legacy, migrated)

    assertThat(pairs(result)).containsExactly("1@0 2@300")
    assertThat(result.unmatchedMigrated.map(::label)).containsExactly("9@0")
  }

  @Test
  fun similarContent_withNothingOnOneSide_isUnmatched() {
    val result = matchSimilar(listOf(text("1", 0f)), emptyList())

    assertThat(result.matches).isEmpty()
    assertThat(result.unmatchedLegacy.map(::label)).containsExactly("1@0")
  }

  private fun text(content: String, top: Float) =
    TextAspect(
      NodeId("$content@${top.toInt()}"),
      PxRect(0f, top, 100f, top + 20f),
      "test",
      content,
      lineCount = 1,
      firstBaseline = top + 20f,
      lastBaseline = top + 20f,
      style = null,
    )

  private fun match(legacy: List<TextAspect>, migrated: List<TextAspect>) =
    AspectMatcher.match(legacy, migrated) { it.text }

  private fun matchSimilar(legacy: List<TextAspect>, migrated: List<TextAspect>) =
    AspectMatcher.matchSimilar(legacy, migrated) { a, b ->
      abs(a.text.toInt() - b.text.toInt()) <= 1
    }

  private fun label(aspect: TextAspect) = aspect.nodeId.value

  private fun pairs(result: AspectMatcher.Result<TextAspect>) =
    result.matches.map { "${label(it.legacy)} ${label(it.migrated)}" }

  private fun total(
    assignment: IntArray,
    first: Array<LongArray>,
    second: Array<LongArray>,
  ): Pair<Long, Long> {
    var f = 0L
    var s = 0L
    for ((r, c) in assignment.withIndex()) {
      if (c < 0) continue
      f += first[r][c]
      s += second[r][c]
    }
    return Pair(f, s)
  }

  /** The smallest total cost of a pairing of min(rows, columns) pairs, by brute force. */
  private fun cheapest(
    rows: Int,
    columns: Int,
    first: Array<LongArray>,
    second: Array<LongArray>,
  ): Pair<Long, Long> {
    var best: Pair<Long, Long>? = null
    val assignment = IntArray(rows) { -1 }
    val used = BooleanArray(columns)
    fun search(r: Int, pairsLeft: Int) {
      if (r == rows) {
        if (pairsLeft > 0) return
        val cost = total(assignment, first, second)
        val current = best
        if (current == null || compareValuesBy(cost, current, { it.first }, { it.second }) < 0) {
          best = cost
        }
        return
      }
      if (rows - r > pairsLeft) {
        assignment[r] = -1
        search(r + 1, pairsLeft)
      }
      if (pairsLeft == 0) return
      for (c in 0 until columns) {
        if (used[c]) continue
        used[c] = true
        assignment[r] = c
        search(r + 1, pairsLeft - 1)
        assignment[r] = -1
        used[c] = false
      }
    }
    search(0, minOf(rows, columns))
    return checkNotNull(best)
  }
}
