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
import com.google.uiverification.aspect.Argb
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.CaptureConditions
import com.google.uiverification.aspect.CaptureNode
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.DrawableAspect
import com.google.uiverification.aspect.ImageFingerprint
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.ProbedState
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.ScreenState
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TextStyle
import com.google.uiverification.diff.Verdict.MATCHED
import com.google.uiverification.diff.Verdict.UNMATCHED
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class AnchorScopeTest {

  @Test
  fun rows_arePairedByTheirUniqueTitle() {
    val legacy = list("Alpha", "Bravo")
    val migrated = list("Bravo", "Alpha")

    val scope = AnchorScope.of(legacy, migrated)

    assertThat(scope.pairs)
      .containsExactly(NodeId("list/0"), NodeId("list/1"), NodeId("list/1"), NodeId("list/0"))
  }

  /**
   * Swapped rows: without scope, each "Delete" pairs with the label at its own place, which belongs
   * to the other row, and matches; with scope, it pairs with its own row's label, which moved.
   */
  @Test
  fun swappedRows_pairEachLabelWithItsOwnRow() {
    val legacy = list("Alpha", "Bravo")
    val migrated = list("Bravo", "Alpha")
    val l = texts(legacy)
    val m = texts(migrated)

    val unscoped = AspectMatcher.match(l, m) { it.text }
    val scoped = AspectMatcher.match(l, m, AnchorScope.of(legacy, migrated)) { it.text }

    assertThat(labelPairs(unscoped)).containsExactly("list/0" to "list/0", "list/1" to "list/1")
    assertThat(labelPairs(scoped)).containsExactly("list/0" to "list/1", "list/1" to "list/0")
  }

  @Test
  fun diff_reportsTheLabelsOfSwappedRowsWhereTheyMoved() {
    val report = Diff.diff(capture(list("Alpha", "Bravo")), capture(list("Bravo", "Alpha")))

    val unmatchedLabels =
      report.findings.filter { it.verdict == UNMATCHED && (it.legacy as TextAspect).text == LABEL }
    assertThat(unmatchedLabels).hasSize(2)
  }

  @Test
  fun sameList_matches() {
    val report = Diff.diff(capture(list("Alpha", "Bravo")), capture(list("Alpha", "Bravo")))

    assertThat(report.verdict).isEqualTo(MATCHED)
  }

  /** A layer over the whole list holds every title, so it would pair with every row: no scope. */
  @Test
  fun anchorThatSharesTitlesWithSeveralAnchors_isNotPaired() {
    val legacy =
      ScreenState(
        listOf(
          text("Alpha", "rows/0/title", 0),
          text("Bravo", "rows/1/title", 1),
          text(LABEL, "labels/0", 0),
          text(LABEL, "labels/1", 1),
        ),
        listOf(
          node("root", null),
          node("rows", "root"),
          node("rows/0", "rows"),
          node("rows/0/title", "rows/0"),
          node("rows/1", "rows"),
          node("rows/1/title", "rows/1"),
          node("labels", "root"),
          node("labels/0", "labels"),
          node("labels/1", "labels"),
        ),
      )

    assertThat(AnchorScope.of(legacy, list("Alpha", "Bravo")).pairs).isEmpty()
  }

  /** A background over the whole screen does not keep the rows below it from pairing. */
  @Test
  fun anchorOfABackground_doesNotHoldTheTitlesOfTheRows() {
    val withBackground = { state: ScreenState ->
      ScreenState(
        state.aspects + DrawableAspect(NodeId("list"), PxRect(0f, 0f, 600f, 224f), "test", WHITE),
        state.nodes,
      )
    }

    val scope =
      AnchorScope.of(withBackground(list("Alpha", "Bravo")), withBackground(list("Bravo", "Alpha")))

    assertThat(scope.pairs).hasSize(2)
  }

  @Test
  fun rowsWithoutUniqueText_areNotScoped() {
    assertThat(AnchorScope.of(list("Item", "Item"), list("Item", "Item")).pairs).isEmpty()
  }

  /** A list of rows `list/<i>`, each with a title and the label [LABEL], 112 px apart. */
  private fun list(vararg titles: String): ScreenState {
    val aspects = ArrayList<Aspect>()
    val nodes = arrayListOf(node("list", null))
    for ((i, title) in titles.withIndex()) {
      nodes += node("list/$i", "list")
      nodes += node("list/$i/title", "list/$i")
      nodes += node("list/$i/label", "list/$i")
      aspects += text(title, "list/$i/title", i)
      aspects += text(LABEL, "list/$i/label", i, left = 500f)
    }
    return ScreenState(aspects, nodes)
  }

  private fun texts(state: ScreenState): List<TextAspect> = state.aspectsOf<TextAspect>()

  private fun labelPairs(result: AspectMatcher.Result<TextAspect>): List<Pair<String, String>> {
    val pairs = ArrayList<Pair<String, String>>()
    for (match in result.matches) {
      if (match.legacy.text != LABEL) continue
      pairs += row(match.legacy) to row(match.migrated)
    }
    return pairs
  }

  private fun row(aspect: Aspect): String = aspect.nodeId.value.substringBeforeLast('/')

  private fun node(id: String, parent: String?) =
    CaptureNode(NodeId(id), parent?.let(::NodeId), PxRect(0f, 0f, 600f, 600f))

  private fun text(value: String, node: String, row: Int, left: Float = 0f): TextAspect {
    val top = row * 112f + 40f
    return TextAspect(
      NodeId(node),
      PxRect(left, top, left + 90f, top + 32f),
      "test",
      value,
      lineCount = 1,
      firstBaseline = top + 26f,
      lastBaseline = top + 26f,
      TextStyle(color = Argb(0xFF000000.toInt()), fontSize = 32f, fontWeight = 400, italic = false),
    )
  }

  private fun capture(state: ScreenState) =
    CaptureResult(
      2f,
      CaptureConditions(
        screenWidthDp = 400,
        screenHeightDp = 800,
        fontScale = 1f,
        layoutDirection = CaptureConditions.LayoutDirection.LTR,
        night = false,
      ),
      state,
      ProbedState(state, emptyList(), unverified = null, restored = true),
    )

  private companion object {
    const val LABEL = "Delete"
    val WHITE = ImageFingerprint("ffff".repeat(36))
  }
}
