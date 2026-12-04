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

package com.google.uiverification.endtoend

import android.content.Context
import android.graphics.Color as AndroidColor
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.diff.Category
import com.google.uiverification.diff.CollectionCheck
import com.google.uiverification.diff.Finding
import com.google.uiverification.diff.Verdict
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Runs lists through the whole oracle (see [EndToEnd]) to check the order check (docs/diff.md, "The
 * order of list entries"): two texts of different entries of a list that the two screens draw in
 * the opposite order are `UNMATCHED` on `list order`, a component check.
 *
 * Equivalent pairs stay `MATCHED`: a `RecyclerView` against a `LazyColumn` and against a plain
 * `Column` without the collection contract, grids that reflow with the screen width, a header that
 * a `stickyHeader` pins, reverse layouts, lists scrolled part of a row, and a horizontal list. A
 * grid with another number of columns, and a sticky header overlaid outside its list, differ on
 * other dimensions, but not on `list order`. Mutants that change the sort (swapped, reversed rows;
 * swapped cells of a grid row or column; swapped cards) are `UNMATCHED` on `list order`; a removed
 * row stays `missing` only.
 *
 * Every text is drawn in red, so that the ink shows that the equivalent screens draw the same
 * texts.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ListOrderEndToEndTest {

  private lateinit var activity: ComponentActivity
  private lateinit var e2e: EndToEnd

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    e2e = EndToEnd(activity)
  }

  @Test
  fun recyclerView_matchesLazyColumn() {
    e2e.assertMatched(legacy = { recycler(it, ROWS) }, migrated = { LazyList(ROWS) })
  }

  /** The migrated rows are laid out in a plain `Column` without the collection contract. */
  @Test
  fun recyclerView_matchesColumnWithoutTheContract() {
    e2e.assertMatched(legacy = { recycler(it, ROWS) }, migrated = { Column { Rows(ROWS) } })
  }

  /**
   * A dropped sort order: the rows are the same, in another order, and the migrated `Column`
   * declares no list. The order is the legacy list's.
   */
  @Test
  fun swappedRowsInAColumn_areUnmatchedOnListOrder() {
    e2e.assertUnmatched(
      legacy = { recycler(it, ROWS) },
      migrated = { Column { Rows(listOf(ROWS[1], ROWS[0]) + ROWS.drop(2)) } },
      dimensions = setOf(CollectionCheck.ORDER),
      ink = EndToEnd.InkChange.OtherGlyphs(sameBox = false),
      also = { result -> assertThat(orderTexts(result)).containsExactly("Alpha", "Bravo") },
    )
  }

  /** The reverse: a `LinearLayout` of rows, which declares no list, against a `LazyColumn`. */
  @Test
  fun reversedRowsInALazyColumn_areUnmatchedOnListOrder() {
    e2e.assertUnmatched(
      legacy = { context -> rows(context, ROWS) },
      migrated = { LazyList(ROWS.reversed()) },
      dimensions = setOf(CollectionCheck.ORDER),
      ink = EndToEnd.InkChange.OtherGlyphs(sameBox = false),
      also = { result ->
        // Every row, the middle one too, is above or below each other row in reverse.
        assertThat(orderTexts(result)).containsExactly("Alpha", "Bravo", "Charlie", "Delta", "Echo")
      },
    )
  }

  /** A row missing on one side is `missing`, not an order: the other rows keep their order. */
  @Test
  fun removedRow_isMissingOnly() {
    e2e.assertUnmatched(
      legacy = { recycler(it, ROWS) },
      migrated = { LazyList(ROWS.filterIndexed { i, _ -> i != 1 }) },
      dimensions = setOf(Finding.MISSING),
      ink = EndToEnd.InkChange.Shorter,
      also = { result -> assertNoOrder(result) },
    )
  }

  /** A grid whose number of columns follows the screen width, on both sides (4 columns here). */
  @Test
  fun reflowingGrid_matchesAdaptiveLazyVerticalGrid() {
    e2e.assertMatched(legacy = { grid(it, CELLS) }, migrated = { AdaptiveGrid(CELLS) })
  }

  /** The same grid on a wider screen, where both sides lay out 6 columns. */
  @Test
  @Config(qualifiers = "w600dp-h800dp-xhdpi")
  fun reflowingGrid_matchesAdaptiveLazyVerticalGrid_onAWiderScreen() {
    e2e.assertMatched(legacy = { grid(it, CELLS) }, migrated = { AdaptiveGrid(CELLS) })
  }

  /**
   * A grid of 4 columns against one of 3: every cell after the third moves to another row and
   * column, so the positions differ (style), but the reading order is the same, so no `list order`.
   */
  @Test
  fun gridWithAnotherColumnCount_hasNoListOrder() {
    val result =
      e2e.diff(legacy = { grid(it, CELLS) }, migrated = { FixedGrid(CELLS, columns = 3) })
    assertWithMessage(result.summary)
      .that(result.report.verdict(Category.COMPONENT))
      .isEqualTo(Verdict.MATCHED)
    assertNoOrder(result)
  }

  @Test
  fun swappedCellsOfAGridRow_areUnmatchedOnListOrder() {
    e2e.assertUnmatched(
      legacy = { grid(it, CELLS) },
      migrated = { AdaptiveGrid(swap(CELLS, 0, 1)) },
      dimensions = setOf(CollectionCheck.ORDER),
      ink = EndToEnd.InkChange.OtherGlyphs(sameBox = true),
      also = { result -> assertThat(orderTexts(result)).containsExactly("A1", "A2") },
    )
  }

  @Test
  fun swappedCellsOfAGridColumn_areUnmatchedOnListOrder() {
    e2e.assertUnmatched(
      legacy = { grid(it, CELLS) },
      migrated = { AdaptiveGrid(swap(CELLS, 0, 4)) },
      dimensions = setOf(CollectionCheck.ORDER),
      ink = EndToEnd.InkChange.OtherGlyphs(sameBox = true),
      also = { result -> assertThat(orderTexts(result)).containsExactly("A1", "B1") },
    )
  }

  /** A header as the first row of a `RecyclerView` against a `stickyHeader`, not yet pinned. */
  @Test
  fun headerRow_matchesStickyHeader() {
    e2e.assertMatched(
      legacy = { recycler(it, listOf(HEADER) + ROWS) },
      migrated = {
        LazyColumn(Modifier.size(ROW_WIDTH_DP.dp, ((ROWS.size + 1) * ROW_HEIGHT_DP).dp)) {
          stickyHeader { ComposeRow(HEADER) }
          items(ROWS.size) { i -> ComposeRow(ROWS[i]) }
        }
      },
    )
  }

  /**
   * A pinned header, the list scrolled by half a row under it: a header overlaid above a scrolled
   * `RecyclerView` against a `stickyHeader`. The overlay is outside the list, which is the known
   * `list` report (docs/limitation.md, "A sticky header outside its list is reported"), but the
   * header stays above every row on both sides: no `list order`.
   */
  @Test
  fun pinnedStickyHeader_hasNoListOrder() {
    val result =
      e2e.diff(
        legacy = { context ->
          FrameLayout(context).apply {
            layoutParams =
              FrameLayout.LayoutParams(e2e.px(ROW_WIDTH_DP), e2e.px(ROWS.size * ROW_HEIGHT_DP))
            addView(
              recycler(context, ROWS, height = ROWS.size).apply {
                setPadding(0, e2e.px(ROW_HEIGHT_DP), 0, 0)
                clipToPadding = false
                (layoutManager as LinearLayoutManager).scrollToPositionWithOffset(
                  0,
                  e2e.px(ROW_HEIGHT_DP / 2),
                )
              }
            )
            addView(row(context, HEADER))
          }
        },
        migrated = {
          LazyColumn(
            Modifier.size(ROW_WIDTH_DP.dp, (ROWS.size * ROW_HEIGHT_DP).dp),
            state = rememberLazyListState(0, e2e.px(ROW_HEIGHT_DP / 2)),
          ) {
            stickyHeader { ComposeRow(HEADER) }
            items(ROWS.size) { i -> ComposeRow(ROWS[i]) }
          }
        },
      )
    assertNoOrder(result)
  }

  @Test
  fun reverseLayout_matchesReverseLazyColumn() {
    e2e.assertMatched(
      legacy = { recycler(it, ROWS, reverse = true) },
      migrated = { LazyList(ROWS, reverse = true) },
    )
  }

  /** A reverse layout of the rows against the rows reversed: the same order on screen. */
  @Test
  fun reverseLayout_matchesReversedRows() {
    e2e.assertMatched(
      legacy = { recycler(it, ROWS, reverse = true) },
      migrated = { LazyList(ROWS.reversed()) },
    )
  }

  /** A reverse layout against the rows in their order: the order on screen is reversed. */
  @Test
  fun reverseLayoutAgainstRowsInOrder_isUnmatchedOnListOrder() {
    e2e.assertUnmatched(
      legacy = { recycler(it, ROWS, reverse = true) },
      migrated = { LazyList(ROWS) },
      dimensions = setOf(CollectionCheck.ORDER),
      ink = EndToEnd.InkChange.OtherGlyphs(sameBox = false),
    )
  }

  /** Lists scrolled by one and a half rows, shorter than their rows. */
  @Test
  fun partlyScrolledList_matches() {
    e2e.assertMatched(
      legacy = { recycler(it, MANY_ROWS, height = 3, scrolledHalfRows = 3) },
      migrated = { LazyList(MANY_ROWS, height = 3, scrolledHalfRows = 3) },
    )
  }

  /** The same lists, the migrated one scrolled half a row further: positions only, no order. */
  @Test
  fun listsScrolledApart_haveNoListOrder() {
    val result =
      e2e.diff(
        legacy = { recycler(it, MANY_ROWS, height = 3, scrolledHalfRows = 3) },
        migrated = { LazyList(MANY_ROWS, height = 3, scrolledHalfRows = 4) },
      )
    assertNoOrder(result)
  }

  @Test
  fun partlyScrolledListWithSwappedRows_isUnmatchedOnListOrder() {
    e2e.assertUnmatched(
      legacy = { recycler(it, MANY_ROWS, height = 3, scrolledHalfRows = 3) },
      migrated = { LazyList(swap(MANY_ROWS, 2, 3), height = 3, scrolledHalfRows = 3) },
      dimensions = setOf(CollectionCheck.ORDER),
      ink = EndToEnd.InkChange.OtherGlyphs(sameBox = false),
      also = { result -> assertThat(orderTexts(result)).containsExactly("Charlie", "Delta") },
    )
  }

  @Test
  fun horizontalRecyclerView_matchesLazyRow() {
    e2e.assertMatched(legacy = { carousel(it, CARDS) }, migrated = { LazyCards(CARDS) })
  }

  @Test
  fun swappedCards_areUnmatchedOnListOrder() {
    e2e.assertUnmatched(
      legacy = { carousel(it, CARDS) },
      migrated = { LazyCards(swap(CARDS, 0, 1)) },
      dimensions = setOf(CollectionCheck.ORDER),
      ink = EndToEnd.InkChange.OtherGlyphs(sameBox = false),
      also = { result -> assertThat(orderTexts(result)).containsExactly("Rome", "Paris") },
    )
  }

  /** The texts of the findings with a `list order` check, in both states. */
  private fun orderTexts(result: EndToEnd.Result): Set<String> {
    val texts = LinkedHashSet<String>()
    for (finding in result.report.findings + result.report.probedFindings) {
      if (finding.checks.none { it.dimension == CollectionCheck.ORDER }) continue
      val aspect = finding.legacy as? TextAspect ?: continue
      texts += aspect.text
    }
    return texts
  }

  private fun assertNoOrder(result: EndToEnd.Result) {
    assertWithMessage(result.summary)
      .that(result.dimensions(Verdict.UNMATCHED))
      .doesNotContain(CollectionCheck.ORDER)
  }

  private fun text(context: Context, value: String): TextView =
    TextView(context).apply {
      text = value
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
      setTextColor(AndroidColor.RED)
      includeFontPadding = false
    }

  /** A row: its title, and the label after [SEPARATOR], which every row repeats. */
  private fun row(context: Context, row: String): LinearLayout =
    LinearLayout(context).apply {
      orientation = LinearLayout.HORIZONTAL
      gravity = Gravity.CENTER_VERTICAL
      layoutParams = ViewGroup.LayoutParams(e2e.px(ROW_WIDTH_DP), e2e.px(ROW_HEIGHT_DP))
      addView(
        text(context, row.substringBefore(SEPARATOR)),
        LinearLayout.LayoutParams(e2e.px(TITLE_WIDTH_DP), ViewGroup.LayoutParams.WRAP_CONTENT),
      )
      if (SEPARATOR in row) addView(text(context, row.substringAfter(SEPARATOR)))
    }

  /** A vertical `LinearLayout` of [rows], which declares no list. */
  private fun rows(context: Context, rows: List<String>): LinearLayout =
    LinearLayout(context).apply {
      orientation = LinearLayout.VERTICAL
      for (value in rows) addView(row(context, value))
    }

  /**
   * A vertical `RecyclerView` of [rows], [height] rows tall, laid out from the bottom if [reverse],
   * and scrolled by [scrolledHalfRows] half rows.
   */
  private fun recycler(
    context: Context,
    rows: List<String>,
    height: Int = rows.size,
    reverse: Boolean = false,
    scrolledHalfRows: Int = 0,
  ): RecyclerView =
    RecyclerView(context).apply {
      val manager = LinearLayoutManager(context, LinearLayoutManager.VERTICAL, reverse)
      val half = e2e.px(ROW_HEIGHT_DP / 2)
      if (scrolledHalfRows > 0) {
        manager.scrollToPositionWithOffset(scrolledHalfRows / 2, -(scrolledHalfRows % 2) * half)
      }
      layoutManager = manager
      layoutParams = FrameLayout.LayoutParams(e2e.px(ROW_WIDTH_DP), e2e.px(height * ROW_HEIGHT_DP))
      adapter = adapter(rows.size) { c, i -> row(c, rows[i]) }
    }

  /** A horizontal `RecyclerView` of [cards], one row tall. */
  private fun carousel(context: Context, cards: List<String>): RecyclerView =
    RecyclerView(context).apply {
      layoutManager = LinearLayoutManager(context, LinearLayoutManager.HORIZONTAL, false)
      layoutParams = FrameLayout.LayoutParams(e2e.px(ROW_WIDTH_DP), e2e.px(ROW_HEIGHT_DP))
      adapter =
        adapter(cards.size, width = ViewGroup.LayoutParams.WRAP_CONTENT) { c, i ->
          card(c, cards[i])
        }
    }

  private fun card(context: Context, value: String): TextView =
    text(context, value).apply {
      gravity = Gravity.CENTER_VERTICAL
      layoutParams = ViewGroup.LayoutParams(e2e.px(CARD_WIDTH_DP), e2e.px(ROW_HEIGHT_DP))
    }

  /**
   * A grid `RecyclerView` as wide as the screen, with as many columns of at least [CELL_DP] as fit,
   * as an app computes its span count from the screen width.
   */
  private fun grid(context: Context, cells: List<String>): RecyclerView =
    RecyclerView(context).apply {
      val columns = context.resources.configuration.screenWidthDp / CELL_DP
      layoutManager = GridLayoutManager(context, columns)
      layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, e2e.px(GRID_ROWS * ROW_HEIGHT_DP))
      adapter =
        adapter(cells.size) { c, i ->
          text(c, cells[i]).apply {
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = ViewGroup.LayoutParams(MATCH_PARENT, e2e.px(ROW_HEIGHT_DP))
          }
        }
    }

  /** An adapter of [count] items, each [item] in a holder [width] wide. */
  private fun adapter(count: Int, width: Int = MATCH_PARENT, item: (Context, Int) -> View) =
    object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
      override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        object :
          RecyclerView.ViewHolder(
            FrameLayout(parent.context).apply {
              layoutParams = RecyclerView.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
          ) {}

      override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val frame = holder.itemView as FrameLayout
        frame.removeAllViews()
        frame.addView(item(frame.context, position))
      }

      override fun getItemCount() = count
    }

  @Composable
  private fun ComposeRow(row: String) {
    Row(
      Modifier.size(ROW_WIDTH_DP.dp, ROW_HEIGHT_DP.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      BasicText(row.substringBefore(SEPARATOR), Modifier.width(TITLE_WIDTH_DP.dp), style = STYLE)
      if (SEPARATOR in row) BasicText(row.substringAfter(SEPARATOR), style = STYLE)
    }
  }

  @Composable
  private fun Rows(rows: List<String>) {
    for (row in rows) ComposeRow(row)
  }

  @Composable
  private fun LazyList(
    rows: List<String>,
    height: Int = rows.size,
    reverse: Boolean = false,
    scrolledHalfRows: Int = 0,
  ) {
    val half = e2e.px(ROW_HEIGHT_DP / 2)
    LazyColumn(
      Modifier.size(ROW_WIDTH_DP.dp, (height * ROW_HEIGHT_DP).dp),
      state = rememberLazyListState(scrolledHalfRows / 2, (scrolledHalfRows % 2) * half),
      reverseLayout = reverse,
    ) {
      items(rows.size) { i -> ComposeRow(rows[i]) }
    }
  }

  @Composable
  private fun LazyCards(cards: List<String>) {
    LazyRow(Modifier.size(ROW_WIDTH_DP.dp, ROW_HEIGHT_DP.dp)) {
      items(cards.size) { i ->
        Box(
          Modifier.size(CARD_WIDTH_DP.dp, ROW_HEIGHT_DP.dp),
          contentAlignment = Alignment.CenterStart,
        ) {
          BasicText(cards[i], style = STYLE)
        }
      }
    }
  }

  @Composable
  private fun AdaptiveGrid(cells: List<String>) {
    Grid(cells, GridCells.Adaptive(CELL_DP.dp))
  }

  @Composable
  private fun FixedGrid(cells: List<String>, columns: Int) {
    Grid(cells, GridCells.Fixed(columns))
  }

  @Composable
  private fun Grid(cells: List<String>, columns: GridCells) {
    LazyVerticalGrid(columns, Modifier.fillMaxWidth().height((GRID_ROWS * ROW_HEIGHT_DP).dp)) {
      items(cells.size) { i ->
        Box(
          Modifier.fillMaxWidth().height(ROW_HEIGHT_DP.dp),
          contentAlignment = Alignment.CenterStart,
        ) {
          BasicText(cells[i], style = STYLE)
        }
      }
    }
  }

  private companion object {
    const val SEPARATOR = "|"
    const val LABEL = "Delete"
    const val HEADER = "Fruits"
    const val ROW_WIDTH_DP = 300
    const val ROW_HEIGHT_DP = 56
    const val TITLE_WIDTH_DP = 200
    const val CARD_WIDTH_DP = 100
    const val CELL_DP = 100
    const val GRID_ROWS = 3
    val ROWS =
      listOf("Alpha|$LABEL", "Bravo|$LABEL", "Charlie|$LABEL", "Delta|$LABEL", "Echo|$LABEL")
    val MANY_ROWS =
      listOf("Alpha", "Bravo", "Charlie", "Delta", "Echo", "Foxtrot", "Golf", "Hotel").map {
        "$it|$LABEL"
      }
    val CELLS = listOf("A1", "A2", "A3", "A4", "B1", "B2", "B3", "B4")
    val CARDS = listOf("Rome", "Paris", "Oslo")
    val STYLE = TextStyle(color = Color.Red, fontSize = 16.sp)

    fun <T> swap(list: List<T>, i: Int, j: Int): List<T> {
      val result = list.toMutableList()
      result[i] = list[j]
      result[j] = list[i]
      return result
    }
  }
}
