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

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.paint
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog as ComposeDialog
import androidx.compose.ui.window.DialogProperties
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.viewpager2.widget.ViewPager2
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.ScreenState
import com.google.uiverification.diff.CollectionCheck
import com.google.uiverification.diff.CollectionPairing
import com.google.uiverification.diff.Collections
import com.google.uiverification.diff.Finding
import com.google.uiverification.diff.TextDiff
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Runs lists through the whole oracle (see [EndToEnd]) to check the crossing check (docs/diff.md,
 * "Lists and their entries"): a `RecyclerView` against a `LazyColumn` is `MATCHED`, and so is a
 * screen where a list that holds the texts has no partner on the other side (a `RecyclerView`
 * against a `Column`, a nested carousel against a scrolling `Row`, two lists against one). A text
 * that one screen draws inside a paired list and the other outside it, at the same place, is
 * `UNMATCHED` on `list` only. A text moved to another row is reported only, on `list entry`
 * (`CollectionsTest`).
 *
 * Every text is drawn in red, so that the ink shows that the equivalent screens draw the same texts
 * and that a mutant moves no pixel.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
open class CollectionEndToEndTest {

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

  /** A list on one side only is not grouped, and checks nothing. */
  @Test
  fun recyclerView_matchesColumnWithoutTheContract() {
    e2e.assertMatched(legacy = { recycler(it, ROWS) }, migrated = { Column { Rows(ROWS) } })
  }

  /**
   * A carousel `RecyclerView` in the first row of a `RecyclerView` against the same cards in a
   * `Row` with `horizontalScroll`, which declares no collection: the carousel has no partner, so
   * the cards are not checked against the lists.
   */
  @Test
  fun nestedCarousel_matchesScrollingRowInLazyColumn() {
    e2e.assertMatched(
      legacy = { context -> nestedRecycler(context, carousel(context)) },
      migrated = {
        NestedLazyList {
          Row(
            Modifier.size(ROW_WIDTH_DP.dp, ROW_HEIGHT_DP.dp).horizontalScroll(rememberScrollState())
          ) {
            for (value in CARDS) Card(value)
          }
        }
      },
    )
  }

  /** The reverse: a `HorizontalScrollView` in a `RecyclerView` against a `LazyRow`. */
  @Test
  fun horizontalScrollViewInRecyclerView_matchesLazyRowInLazyColumn() {
    e2e.assertMatched(
      legacy = { context -> nestedRecycler(context, scrollingCards(context)) },
      migrated = {
        NestedLazyList {
          LazyRow(Modifier.size(ROW_WIDTH_DP.dp, ROW_HEIGHT_DP.dp)) {
            items(CARDS.size) { i -> Card(CARDS[i]) }
          }
        }
      },
    )
  }

  /**
   * Two lists against one list that shows the same rows, as a `NestedScrollView` of two
   * `RecyclerView`s migrated to one `LazyColumn`: the second list has no partner, so its rows are
   * not checked, and the rows of the first stay in the list paired with it.
   */
  @Test
  fun twoListsMergedIntoOne_matches() {
    e2e.assertMatched(
      legacy = { context ->
        LinearLayout(context).apply {
          orientation = LinearLayout.VERTICAL
          addView(recycler(context, ROWS.subList(0, 2)))
          addView(recycler(context, ROWS.subList(2, 3)))
        }
      },
      migrated = { LazyList(ROWS) },
    )
  }

  /**
   * A footer below the list against the last row of the list, at the same place. Every list is
   * paired, so the footer left the list's partner: a real difference, since the footer scrolls with
   * the rows on one side only, which a static capture does not show otherwise.
   */
  @Test
  fun footerMovedIntoTheList_isUnmatchedOnList() {
    e2e.assertUnmatched(
      legacy = { context ->
        LinearLayout(context).apply {
          orientation = LinearLayout.VERTICAL
          addView(recycler(context, ROWS))
          addView(row(context, FOOTER))
        }
      },
      migrated = { LazyList(ROWS + FOOTER) },
      dimensions = setOf(CollectionCheck.LIST),
      ink = EndToEnd.InkChange.Same,
      only = true,
    )
  }

  /**
   * A known false report (docs/limitation.md, "A sticky header outside its list is reported"): a
   * sticky header that a View library draws as an overlay above the `RecyclerView`, outside the
   * list, against a Compose `stickyHeader`, inside it. Both pin the header while the rows scroll,
   * but every list is paired and nothing in a static capture tells the overlay from a row's text
   * moved out of the list at the same place, so it is `UNMATCHED` on `list`.
   */
  @Test
  fun stickyHeaderOverlay_isUnmatchedOnList() {
    e2e.assertUnmatched(
      legacy = { context ->
        FrameLayout(context).apply {
          layoutParams =
            FrameLayout.LayoutParams(e2e.px(ROW_WIDTH_DP), e2e.px((ROWS.size + 1) * ROW_HEIGHT_DP))
          addView(
            recycler(context, ROWS, height = ROWS.size + 1).apply {
              setPadding(0, e2e.px(ROW_HEIGHT_DP), 0, 0)
              clipToPadding = false
            }
          )
          addView(row(context, HEADER))
        }
      },
      migrated = {
        LazyColumn(Modifier.size(ROW_WIDTH_DP.dp, ((ROWS.size + 1) * ROW_HEIGHT_DP).dp)) {
          stickyHeader { ComposeRow(HEADER) }
          items(ROWS.size) { i -> ComposeRow(ROWS[i]) }
        }
      },
      dimensions = setOf(CollectionCheck.LIST),
      ink = EndToEnd.InkChange.Same,
      only = true,
    )
  }

  /**
   * An image that a `LazyColumn` paints on its own node against an `ImageView` behind a
   * `RecyclerView`: the list node itself is not inside its list, so neither image is in a list.
   */
  @Test
  fun imageOnTheListNode_matchesImageBehindTheList() {
    e2e.assertMatched(
      legacy = { context ->
        FrameLayout(context).apply {
          // Unlike stickyHeaderOverlay and viewPager, there is no header row above ROWS.
          layoutParams =
            FrameLayout.LayoutParams(e2e.px(ROW_WIDTH_DP), e2e.px(ROWS.size * ROW_HEIGHT_DP))
          addView(
            ImageView(context).apply {
              setImageResource(R.drawable.ic_star)
              imageTintList = ColorStateList.valueOf(AndroidColor.BLUE)
            },
            FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT),
          )
          addView(recycler(context, ROWS))
        }
      },
      migrated = {
        LazyList(
          ROWS,
          Modifier.paint(
            painterResource(R.drawable.ic_star),
            contentScale = ContentScale.Fit,
            colorFilter = ColorFilter.tint(Color.Blue),
          ),
        )
      },
    )
  }

  @Test
  fun actionMovedOutOfTheList_isUnmatchedOnList() {
    e2e.assertUnmatched(
      legacy = { recycler(it, ROWS) },
      migrated = {
        Box {
          LazyList(listOf(ROWS[0], ROWS[1].substringBefore(SEPARATOR), ROWS[2]))
          // The label of the second row, laid out as in a row but outside the list.
          Box(Modifier.offset(y = ROW_HEIGHT_DP.dp)) { ComposeRow("$SEPARATOR$LABEL") }
        }
      },
      dimensions = setOf(CollectionCheck.LIST),
      ink = EndToEnd.InkChange.Same,
      only = true,
    )
  }

  /**
   * A `RecyclerView` in a dialog over the activity's `RecyclerView`, against a `LazyColumn` in a
   * Compose `Dialog` over the activity's `LazyColumn`: the lists pair by the rows they hold, the
   * dialog's with the dialog's and the activity's with the activity's.
   */
  @Test
  fun dialogListOverActivityList_pairsDialogWithDialog() {
    lateinit var dialog: Dialog
    e2e.assertMatched(
      legacy = { context ->
        dialog = showDialog(context, recycler(context, DIALOG_ROWS))
        recycler(context, ROWS)
      },
      migrated = {
        LazyList(ROWS)
        ComposeDialog(onDismissRequest = {}, properties = DIALOG_PROPERTIES) {
          Box(Modifier.background(Color.White)) { LazyList(DIALOG_ROWS) }
        }
      },
      dismissLegacy = { dialog.dismiss() },
      also = { result ->
        assertThat(listPairs(result)).containsExactly(ACTIVITY_TEXTS, DIALOG_TEXTS)
      },
    )
  }

  /**
   * The same dialog against a `LazyColumn` drawn inline over the activity's `LazyColumn`, in the
   * activity's window: the dialog's list pairs with the inline list.
   */
  @Test
  fun dialogListAgainstAnInlineList_pairsDialogWithInline() {
    lateinit var dialog: Dialog
    e2e.assertMatched(
      legacy = { context ->
        dialog = showDialog(context, recycler(context, DIALOG_ROWS))
        recycler(context, ROWS)
      },
      migrated = {
        Box {
          LazyList(ROWS)
          Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Box(Modifier.background(Color.White)) { LazyList(DIALOG_ROWS) }
          }
        }
      },
      dismissLegacy = { dialog.dismiss() },
      also = { result ->
        assertThat(listPairs(result)).containsExactly(ACTIVITY_TEXTS, DIALOG_TEXTS)
      },
    )
  }

  /**
   * A `ViewPager2` whose page holds a title and a `RecyclerView`, against a `HorizontalPager` whose
   * page holds the title and a `LazyColumn`: the page's lists pair by their rows.
   */
  @Test
  fun viewPager2WithRecyclerView_matchesHorizontalPagerWithLazyColumn() {
    e2e.assertMatched(
      legacy = { context -> viewPager(context) },
      migrated = {
        HorizontalPager(
          rememberPagerState { 2 },
          Modifier.size(ROW_WIDTH_DP.dp, ((ROWS.size + 1) * ROW_HEIGHT_DP).dp),
        ) { page ->
          Column {
            ComposeRow("$HEADER $page")
            LazyList(ROWS)
          }
        }
      },
      also = { result -> assertThat(listPairs(result)).contains(ACTIVITY_TEXTS) },
      // The inner `RecyclerView` of the `ViewPager2` scrolls as well, and the pager has no such
      // node; affordances are report-only.
      reportOnly = setOf(Finding.MISSING),
    )
  }

  /**
   * The lists of [result] paired by its paired texts and images, each pair named by the texts that
   * both lists hold, or as `<legacy id> -> <migrated id>` when they hold different texts.
   */
  private fun listPairs(result: EndToEnd.Result): List<String> {
    val legacy = result.legacy.capture.state
    val migrated = result.migrated.capture.state
    val lc = Collections.of(legacy)
    val mc = Collections.of(migrated)
    val names = ArrayList<String>()
    for ((l, m) in CollectionPairing.of(lc, mc, result.report).lists) {
      val lTexts = textsIn(legacy, lc, l)
      val mTexts = textsIn(migrated, mc, m)
      names += if (lTexts == mTexts) lTexts.joinToString(" ") else "${l.value} -> ${m.value}"
    }
    return names
  }

  /** The texts inside [list], sorted. */
  private fun textsIn(state: ScreenState, collections: Collections, list: NodeId): List<String> {
    val texts = sortedSetOf<String>()
    for (aspect in state.aspects) {
      if (list !in collections.listsOf(aspect)) continue
      TextDiff.content(aspect)?.let { texts += it }
    }
    return texts.toList()
  }

  // Scenes. A row is "title|label" or a title alone; titles are 200 dp wide, rows 56 dp tall.

  private fun text(context: Context, value: String): TextView =
    TextView(context).apply {
      text = value
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
      setTextColor(AndroidColor.RED)
      includeFontPadding = false
    }

  private fun row(context: Context, row: String): LinearLayout =
    LinearLayout(context).apply {
      orientation = LinearLayout.HORIZONTAL
      gravity = Gravity.CENTER_VERTICAL
      layoutParams = ViewGroup.LayoutParams(e2e.px(ROW_WIDTH_DP), e2e.px(ROW_HEIGHT_DP))
      addView(
        text(context, row.substringBefore(SEPARATOR)),
        LinearLayout.LayoutParams(e2e.px(TITLE_WIDTH_DP), WRAP_CONTENT),
      )
      if (SEPARATOR in row) addView(text(context, row.substringAfter(SEPARATOR)))
    }

  /** A vertical `RecyclerView` of [rows], [height] rows tall. */
  private fun recycler(
    context: Context,
    rows: List<String>,
    height: Int = rows.size,
  ): RecyclerView =
    recyclerOf(context, LinearLayoutManager.VERTICAL, height, rows.size) { c, i -> row(c, rows[i]) }

  /** A `RecyclerView` whose first row is [first], followed by [ROWS]. */
  private fun nestedRecycler(context: Context, first: View): RecyclerView =
    recyclerOf(context, LinearLayoutManager.VERTICAL, ROWS.size + 1, ROWS.size + 1) { c, i ->
      if (i == 0) first else row(c, ROWS[i - 1])
    }

  /** A horizontal `RecyclerView` of [CARDS], one row tall. */
  private fun carousel(context: Context): RecyclerView =
    recyclerOf(context, LinearLayoutManager.HORIZONTAL, 1, CARDS.size) { c, i -> card(c, CARDS[i]) }

  /** A `HorizontalScrollView` of [CARDS], one row tall. */
  private fun scrollingCards(context: Context): View =
    HorizontalScrollView(context).apply {
      layoutParams = ViewGroup.LayoutParams(e2e.px(ROW_WIDTH_DP), e2e.px(ROW_HEIGHT_DP))
      addView(
        LinearLayout(context).apply {
          orientation = LinearLayout.HORIZONTAL
          for (value in CARDS) addView(card(context, value))
        }
      )
    }

  private fun card(context: Context, value: String): TextView =
    text(context, value).apply {
      gravity = Gravity.CENTER_VERTICAL
      layoutParams = ViewGroup.LayoutParams(e2e.px(CARD_WIDTH_DP), e2e.px(ROW_HEIGHT_DP))
    }

  /**
   * A `RecyclerView` of [orientation], [ROW_WIDTH_DP] wide and [height] rows tall, whose [count]
   * items are made by [item]; each item view sets its own size.
   */
  private fun recyclerOf(
    context: Context,
    orientation: Int,
    height: Int,
    count: Int,
    item: (Context, Int) -> View,
  ): RecyclerView =
    RecyclerView(context).apply {
      layoutManager = LinearLayoutManager(context, orientation, false)
      layoutParams = FrameLayout.LayoutParams(e2e.px(ROW_WIDTH_DP), e2e.px(height * ROW_HEIGHT_DP))
      adapter =
        object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
          override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            object :
              RecyclerView.ViewHolder(
                FrameLayout(parent.context).apply {
                  layoutParams = RecyclerView.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
                }
              ) {}

          override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val frame = holder.itemView as FrameLayout
            frame.removeAllViews()
            frame.addView(item(frame.context, position))
          }

          override fun getItemCount() = count
        }
    }

  /**
   * Shows [content] on a white background in a dialog without a title, in a transparent window as
   * wide as the screen and as tall as its content, with [content] centered in it, as a Compose
   * `Dialog` without the platform default width does (`WindowEndToEndTest`). No dim, so that the
   * rows behind keep their red ink, as behind the Compose dialog.
   */
  private fun showDialog(context: Context, content: View): Dialog {
    val dialog = Dialog(context)
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
    dialog.window?.setBackgroundDrawable(ColorDrawable(AndroidColor.TRANSPARENT))
    content.setBackgroundColor(AndroidColor.WHITE)
    val frame = FrameLayout(context)
    val params =
      content.layoutParams as? FrameLayout.LayoutParams
        ?: FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
    params.gravity = Gravity.CENTER_HORIZONTAL
    frame.addView(content, params)
    dialog.setContentView(frame, ViewGroup.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    dialog.window?.setLayout(MATCH_PARENT, WRAP_CONTENT)
    dialog.window?.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
    dialog.show()
    return dialog
  }

  /** A `ViewPager2` of two pages, each a title over a `RecyclerView` of [ROWS]. */
  private fun viewPager(context: Context): ViewPager2 =
    ViewPager2(context).apply {
      layoutParams =
        FrameLayout.LayoutParams(e2e.px(ROW_WIDTH_DP), e2e.px((ROWS.size + 1) * ROW_HEIGHT_DP))
      adapter =
        object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
          override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            object :
              RecyclerView.ViewHolder(
                LinearLayout(parent.context).apply {
                  orientation = LinearLayout.VERTICAL
                  layoutParams = RecyclerView.LayoutParams(MATCH_PARENT, MATCH_PARENT)
                }
              ) {}

          override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val page = holder.itemView as LinearLayout
            page.removeAllViews()
            page.addView(row(page.context, "$HEADER $position"))
            page.addView(recycler(page.context, ROWS))
          }

          override fun getItemCount() = 2
        }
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
  private fun LazyList(rows: List<String>, modifier: Modifier = Modifier) {
    LazyColumn(Modifier.size(ROW_WIDTH_DP.dp, (rows.size * ROW_HEIGHT_DP).dp).then(modifier)) {
      items(rows.size) { i -> ComposeRow(rows[i]) }
    }
  }

  /** A `LazyColumn` whose first item is [first], followed by [ROWS]. */
  @Composable
  private fun NestedLazyList(first: @Composable () -> Unit) {
    LazyColumn(Modifier.size(ROW_WIDTH_DP.dp, ((ROWS.size + 1) * ROW_HEIGHT_DP).dp)) {
      item { first() }
      items(ROWS.size) { i -> ComposeRow(ROWS[i]) }
    }
  }

  @Composable
  private fun Card(value: String) {
    Box(
      Modifier.size(CARD_WIDTH_DP.dp, ROW_HEIGHT_DP.dp),
      contentAlignment = Alignment.CenterStart,
    ) {
      BasicText(value, style = STYLE)
    }
  }

  private companion object {
    const val SEPARATOR = "|"
    const val LABEL = "Delete"
    const val FOOTER = "Add a row"
    const val HEADER = "Fruits"
    const val ROW_WIDTH_DP = 300
    const val ROW_HEIGHT_DP = 56
    const val TITLE_WIDTH_DP = 200
    const val CARD_WIDTH_DP = 100
    val ROWS = listOf("Alpha|$LABEL", "Bravo|$LABEL", "Charlie|$LABEL")
    val CARDS = listOf("Rome", "Paris", "Oslo")
    val DIALOG_ROWS = listOf("Delta", "Echo")
    const val ACTIVITY_TEXTS = "Alpha Bravo Charlie Delete"
    const val DIALOG_TEXTS = "Delta Echo"
    val DIALOG_PROPERTIES = DialogProperties(usePlatformDefaultWidth = false)
    val STYLE = TextStyle(color = Color.Red, fontSize = 16.sp)
  }
}
