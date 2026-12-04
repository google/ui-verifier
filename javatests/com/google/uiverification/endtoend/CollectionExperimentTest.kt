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
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.Window
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.RadioButton as ComposeRadio
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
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
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.tabs.TabLayout
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.ImageAspect
import com.google.uiverification.aspect.ScreenState
import com.google.uiverification.diff.AnchorScope
import com.google.uiverification.diff.AspectMatcher
import com.google.uiverification.diff.Check
import com.google.uiverification.diff.CollectionCheck
import com.google.uiverification.diff.CollectionPairing
import com.google.uiverification.diff.Collections
import com.google.uiverification.diff.Finding
import com.google.uiverification.diff.TextDiff
import com.google.uiverification.diff.Verdict
import java.io.File
import kotlin.math.abs
import org.junit.AfterClass
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Experiment, not a regression test: equivalent and mutated View and Compose screens with lists,
 * grids, tab rows, navigation bars, and radio groups, run through the whole oracle ([EndToEnd]).
 * For each, it records the lists and entries that each side exposes through the accessibility
 * collection contract ([Collections]) and judges the crossing check by the diff's own findings: the
 * `list` checks of [DiffReport.findings], which decide, and the report-only `list entry` crossings
 * ([DiffReport.entryCrossings]), in both states. It also lists the dimensions that are unmatched
 * for other reasons, since a scene that does not draw the same pixels says nothing about equivalent
 * screens.
 *
 * Equivalent screens must give no crossing finding; mutants should. As a pairing aid, it also
 * counts mis-pairs of the label "Delete" (a pair whose two rows, the title nearest on its line,
 * differ) under three rules: R0, today's matcher without groups; P, the texts and images inside
 * entries paired by [CollectionPairing] paired first; A, the anchors of the diff. Tagged manual;
 * read the `CLX|` lines or `collection_experiment.txt` in the undeclared outputs.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
open class CollectionExperimentTest {

  private lateinit var activity: ComponentActivity
  private lateinit var e2e: EndToEnd

  @Before
  fun setUp() {
    val controller = Robolectric.buildActivity(ComponentActivity::class.java)
    controller.get().setTheme(R.style.Theme_Material3_Light_NoActionBar)
    activity = controller.setup().get()
    e2e = EndToEnd(activity)
  }

  enum class Expect {
    EQUIVALENT,
    MUTANT,
  }

  /** One row: a title, or none for a thumbnail, and the label. */
  class RowSpec(val title: String?, val label: String? = LABEL, val subtitle: String? = null)

  @Test
  fun lists() {
    run("Q1 RecyclerView vs LazyColumn", Expect.EQUIVALENT, { recycler(it, rows()) }) {
      LazyList(rows())
    }
    run("Q2 ListView vs LazyColumn", Expect.EQUIVALENT, { listView(it, rows()) }) {
      LazyList(rows())
    }
    run("Q3 GridView vs LazyVerticalGrid", Expect.EQUIVALENT, { grid(it) }) { LazyGrid() }
    val thumbnails = listOf(RowSpec(null), RowSpec(null), RowSpec(null))
    run(
      "Q7 RecyclerView vs LazyColumn, rows of a thumbnail and Delete",
      Expect.EQUIVALENT,
      { recycler(it, thumbnails) },
    ) {
      LazyList(thumbnails)
    }
    val withHeader = listOf(RowSpec("Fruits", label = null)) + rows()
    run(
      "Q10 RecyclerView with a header item vs LazyColumn with an item header",
      Expect.EQUIVALENT,
      { recycler(it, withHeader) },
    ) {
      LazyList(withHeader)
    }
    run("Q8 nested carousel", Expect.EQUIVALENT, { nestedRecycler(it, ::carousel) }) {
      NestedLazy { CarouselLazyRow() }
    }
    run(
      "Q11 carousel RecyclerView in a RecyclerView vs Row(horizontalScroll) in a LazyColumn",
      Expect.EQUIVALENT,
      { nestedRecycler(it, ::carousel) },
    ) {
      NestedLazy {
        Row(
          Modifier.fillMaxWidth().height(ROW_HEIGHT_DP.dp).horizontalScroll(rememberScrollState())
        ) {
          for (i in 0 until 3) Card(i)
        }
      }
    }
    run(
      "Q12 HorizontalScrollView in a RecyclerView vs LazyRow in a LazyColumn",
      Expect.EQUIVALENT,
      { nestedRecycler(it, ::scrollingCards) },
    ) {
      NestedLazy { CarouselLazyRow() }
    }
    run(
      "Q13 two RecyclerViews in a ScrollView vs one LazyColumn",
      Expect.EQUIVALENT,
      { context ->
        ScrollView(context).apply {
          addView(
            LinearLayout(context).apply {
              orientation = LinearLayout.VERTICAL
              addView(recycler(context, rows().subList(0, 2)))
              addView(recycler(context, listOf(RowSpec("Delta"), RowSpec("Echo"))))
            }
          )
        }
      },
    ) {
      LazyList(rows().subList(0, 2) + listOf(RowSpec("Delta"), RowSpec("Echo")))
    }
    run(
      "Q14 ImageView behind a RecyclerView vs an image painted on the LazyColumn",
      Expect.EQUIVALENT,
      { context ->
        FrameLayout(context).apply {
          layoutParams =
            ViewGroup.LayoutParams(e2e.px(ROW_WIDTH_DP), e2e.px(rows().size * ROW_HEIGHT_DP))
          addView(
            ImageView(context).apply {
              setImageResource(R.drawable.ic_star)
              imageTintList = ColorStateList.valueOf(AndroidColor.BLUE)
            },
            FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT),
          )
          addView(recycler(context, rows()))
        }
      },
    ) {
      LazyList(
        rows(),
        Modifier.paint(
          painterResource(R.drawable.ic_star),
          contentScale = ContentScale.Fit,
          colorFilter = ColorFilter.tint(Color.Blue),
        ),
      )
    }
    // A known false report (docs/limitation.md): equivalent, and UNMATCHED on `list`.
    val header = RowSpec("Fruits", label = null)
    run(
      "K1 sticky header overlaid above a RecyclerView vs LazyColumn stickyHeader",
      Expect.EQUIVALENT,
      { context ->
        FrameLayout(context).apply {
          addView(
            recycler(context, rows()).apply {
              layoutParams =
                ViewGroup.LayoutParams(
                  e2e.px(ROW_WIDTH_DP),
                  e2e.px((rows().size + 1) * ROW_HEIGHT_DP),
                )
              setPadding(0, e2e.px(ROW_HEIGHT_DP), 0, 0)
              clipToPadding = false
            }
          )
          addView(rowView(context, header))
        }
      },
    ) {
      LazyColumn(Modifier.size(ROW_WIDTH_DP.dp, ((rows().size + 1) * ROW_HEIGHT_DP).dp)) {
        stickyHeader { ComposeRow(header) }
        items(rows().size) { i -> ComposeRow(rows()[i]) }
      }
    }
  }

  @Test
  fun barsAndGroups() {
    run("Q4 TabLayout vs TabRow", Expect.EQUIVALENT, { tabs(it, 3) }) { Tabs() }
    run("Q5 BottomNavigationView vs NavigationBar", Expect.EQUIVALENT, { bottomNav(it, 3) }) {
      NavBar(3)
    }
    run("Q6 RadioGroup vs Column(selectableGroup)", Expect.EQUIVALENT, { radios(it) }) { Radios() }
  }

  @Test
  fun dialog() {
    var shown: Dialog? = null
    run(
      "Q9 RecyclerView in a dialog vs LazyColumn in a Dialog",
      Expect.EQUIVALENT,
      { context ->
        shown = showDialog(context, recycler(context, rows()))
        View(context)
      },
      dismissLegacy = { shown?.dismiss() },
    ) {
      ComposeDialog(
        onDismissRequest = {},
        properties = DialogProperties(usePlatformDefaultWidth = false),
      ) {
        Box(Modifier.background(Color.White)) { LazyList(rows()) }
      }
    }
  }

  /**
   * Lists in two windows: a dialog's list over the activity's list on both sides, and against a
   * list drawn inline over the activity's list.
   */
  @Test
  fun dialogOverList() {
    var shown: Dialog? = null
    run(
      "Q15 dialog RecyclerView over a RecyclerView vs Dialog LazyColumn over a LazyColumn",
      Expect.EQUIVALENT,
      { context ->
        shown = showDialog(context, recycler(context, dialogRows()))
        recycler(context, rows())
      },
      dismissLegacy = { shown?.dismiss() },
    ) {
      LazyList(rows())
      ComposeDialog(
        onDismissRequest = {},
        properties = DialogProperties(usePlatformDefaultWidth = false),
      ) {
        Box(Modifier.background(Color.White)) { LazyList(dialogRows()) }
      }
    }
    run(
      "Q16 dialog RecyclerView over a RecyclerView vs inline LazyColumn over a LazyColumn",
      Expect.EQUIVALENT,
      { context ->
        shown = showDialog(context, recycler(context, dialogRows()))
        recycler(context, rows())
      },
      dismissLegacy = { shown?.dismiss() },
    ) {
      Box {
        LazyList(rows())
        Box(Modifier.background(Color.White)) { LazyList(dialogRows()) }
      }
    }
    run(
      "X7 a row's text of the dialog's list moved out of that list, same place",
      Expect.MUTANT,
      { context ->
        shown = showDialog(context, recycler(context, dialogRows()))
        recycler(context, rows())
      },
      dismissLegacy = { shown?.dismiss() },
    ) {
      LazyList(rows())
      ComposeDialog(
        onDismissRequest = {},
        properties = DialogProperties(usePlatformDefaultWidth = false),
      ) {
        Box(Modifier.background(Color.White)) {
          LazyList(listOf(dialogRows()[0], RowSpec(dialogRows()[1].title, label = null)))
          BasicText(
            LABEL,
            Modifier.offset(x = TITLE_WIDTH_DP.dp, y = (ROW_HEIGHT_DP + 18).dp),
            style = STYLE,
          )
        }
      }
    }
  }

  /**
   * A `ViewPager2` whose page holds a `RecyclerView` vs a `HorizontalPager` with a `LazyColumn`.
   */
  @Test
  fun pager() {
    run(
      "Q17 ViewPager2 with a RecyclerView page vs HorizontalPager with a LazyColumn page",
      Expect.EQUIVALENT,
      { context -> viewPager(context) },
    ) {
      HorizontalPager(
        rememberPagerState { 2 },
        Modifier.size(ROW_WIDTH_DP.dp, ((rows().size + 1) * ROW_HEIGHT_DP).dp),
      ) { page ->
        Column {
          ComposeRow(RowSpec("Page $page", label = null))
          LazyList(rows())
        }
      }
    }
  }

  @Test
  fun gaps() {
    run("G1 LinearLayout rows vs Column", Expect.EQUIVALENT, { linear(it, rows()) }) {
      ColumnList(rows())
    }
    run(
      "G2 ScrollView vs Column(verticalScroll)",
      Expect.EQUIVALENT,
      { context -> ScrollView(context).apply { addView(linear(context, rows())) } },
    ) {
      Column(Modifier.verticalScroll(rememberScrollState())) { ColumnList(rows()) }
    }
    run("G3 RecyclerView vs Column", Expect.EQUIVALENT, { recycler(it, rows()) }) {
      ColumnList(rows())
    }
    run("G4 LinearLayout rows vs LazyColumn", Expect.EQUIVALENT, { linear(it, rows()) }) {
      LazyList(rows())
    }
  }

  @Test
  fun mutants() {
    run(
      "X1 a subtitle moved from row A to row B",
      Expect.MUTANT,
      {
        recycler(
          it,
          listOf(RowSpec("Alpha", subtitle = "New"), RowSpec("Bravo"), RowSpec("Charlie")),
        )
      },
    ) {
      LazyList(listOf(RowSpec("Alpha"), RowSpec("Bravo", subtitle = "New"), RowSpec("Charlie")))
    }
    run(
      "X2 a footer below the list moved into the list, same place",
      Expect.MUTANT,
      { context ->
        LinearLayout(context).apply {
          orientation = LinearLayout.VERTICAL
          addView(recycler(context, rows()))
          addView(rowView(context, RowSpec("Add", label = null)))
        }
      },
    ) {
      LazyList(rows() + RowSpec("Add", label = null))
    }
    run(
      "X3 the action of row B moved out of the list, same place",
      Expect.MUTANT,
      { recycler(it, rows()) },
    ) {
      Box {
        LazyList(rows().mapIndexed { i, r -> if (i == 1) RowSpec(r.title, label = null) else r })
        BasicText(
          LABEL,
          Modifier.offset(x = TITLE_WIDTH_DP.dp, y = (ROW_HEIGHT_DP + 18).dp),
          style = STYLE,
        )
      }
    }
    run("X4 rows A and B swapped", Expect.MUTANT, { recycler(it, rows()) }) {
      LazyList(listOf(rows()[1], rows()[0], rows()[2]))
    }
    run(
      "X5 a tab moved out of the navigation bar, same place",
      Expect.MUTANT,
      { bottomNav(it, 3) },
    ) {
      Box {
        NavBar(2, width = 2 * 400 / 3)
        Box(Modifier.offset(x = (2 * 400 / 3).dp).width((400 / 3).dp)) { NavItemAlone(2) }
      }
    }
    run(
      "X6 a card moved out of the carousel into its row, same place",
      Expect.MUTANT,
      { nestedRecycler(it, ::carousel) },
    ) {
      NestedLazy {
        Box(Modifier.fillMaxWidth().height(ROW_HEIGHT_DP.dp)) {
          LazyRow(Modifier.width(200.dp).height(ROW_HEIGHT_DP.dp)) { items(2) { i -> Card(i) } }
          Box(Modifier.offset(x = 200.dp)) { Card(2) }
        }
      }
    }
  }

  // Evaluation.

  private fun run(
    name: String,
    expect: Expect,
    legacy: (Context) -> View,
    dismissLegacy: () -> Unit = {},
    migrated: @Composable () -> Unit,
  ) {
    val result = e2e.diff(legacy, migrated, dismissLegacy)
    val lines = StringBuilder()
    val density = activity.resources.displayMetrics.density
    lines.append("CLX|=== ").append(name).append(" [").append(expect).append("] density=")
    lines.append(density).append('\n')
    val report = result.report
    // The diff's own crossing findings: `list` decides, `list entry` is report-only.
    val listChecks = ArrayList<String>()
    for (finding in report.findings + report.probedFindings) {
      for (check in finding.checks) {
        if (check.dimension == CollectionCheck.LIST && check.verdict == Verdict.UNMATCHED) {
          listChecks += describe(finding, check)
        }
      }
    }
    val entryChecks = ArrayList<String>()
    for (finding in report.entryCrossings + report.probedEntryCrossings) {
      for (check in finding.checks) entryChecks += describe(finding, check)
    }
    val other = result.dimensions(Verdict.UNMATCHED) - CollectionCheck.LIST
    lines.append("CLX|  screen=").append(report.verdict)
    lines.append(" list=").append(listChecks.size)
    lines.append(" listEntry=").append(entryChecks.size)
    lines.append(" otherUnmatched=").append(other).append('\n')
    for (c in listChecks + entryChecks) lines.append("CLX|    ").append(c).append('\n')
    val lState = result.legacy.capture.state
    val mState = result.migrated.capture.state
    val lc = Collections.of(lState)
    val mc = Collections.of(mState)
    lines.append("CLX|  legacy groups: ").append(describe(lc)).append('\n')
    lines.append("CLX|  migrated groups: ").append(describe(mc)).append('\n')
    val contentPairs = ArrayList<Pair<Aspect, Aspect>>()
    for (finding in report.findings) {
      val l = finding.legacy ?: continue
      val m = finding.migrated ?: continue
      contentPairs += l to m
    }
    val pairing = CollectionPairing.of(lc, mc, contentPairs)
    lines.append("CLX|  paired lists=").append(pairing.lists.size)
    lines.append(" entries=").append(pairing.entries.size).append('\n')
    val l = drawn(lState)
    val m = drawn(mState)
    val r0 = indexPairs(AspectMatcher.match(l, m, ::content), l, m)
    val scope = AnchorScope.ofGroups(lc.entryOfNode, mc.entryOfNode, pairing.entries)
    val p = indexPairs(AspectMatcher.match(l, m, scope, ::content), l, m)
    val anchors =
      indexPairs(AspectMatcher.match(l, m, AnchorScope.of(lState, mState), ::content), l, m)
    for ((rule, pairs) in listOf("R0" to r0, "P" to p, "A" to anchors)) {
      lines.append("CLX|  ").append(rule).append(": misPairs=").append(misPairs(pairs, l, m))
      lines.append(" unpaired=").append(l.size + m.size - 2 * pairs.size).append('\n')
    }
    val outcome =
      when {
        expect == Expect.EQUIVALENT && listChecks.isNotEmpty() -> "FALSE list"
        expect == Expect.EQUIVALENT && entryChecks.isNotEmpty() -> "FALSE list entry (report-only)"
        expect == Expect.MUTANT && listChecks.isEmpty() && entryChecks.isEmpty() -> "MISSED"
        else -> "ok"
      }
    lines.append("CLX|  -> ").append(outcome).append('\n')
    if (outcome != "ok") problems += "$density $outcome: $name"
    if (misPairs(p, l, m) > 0) problems += "$density P MISPAIRED: $name"
    print(lines)
    output.append(lines)
  }

  private fun describe(finding: Finding, check: Check): String {
    val aspect = finding.legacy ?: finding.migrated
    val what = aspect?.let { TextDiff.content(it) ?: "image" } ?: "?"
    return "${what.take(12)}: ${check.dimension} ${check.legacy} -> ${check.migrated}"
  }

  private fun describe(c: Collections): String {
    val parts = ArrayList<String>()
    for (list in c.lists) {
      val entries = c.entries[list.id].orEmpty()
      val items = entries.count { it.collectionItem }
      parts += "list ${list.id.value} (${entries.size} entries, $items as items)"
    }
    return if (parts.isEmpty()) "none" else parts.joinToString("; ")
  }

  private fun drawn(state: ScreenState): List<Aspect> {
    val result = ArrayList<Aspect>()
    for (aspect in state.aspects) {
      if (TextDiff.content(aspect) != null || aspect is ImageAspect) result += aspect
    }
    return result
  }

  private fun content(aspect: Aspect): Any =
    TextDiff.content(aspect) ?: (aspect as ImageAspect).fingerprint.hex

  private fun indexPairs(
    result: AspectMatcher.Result<Aspect>,
    l: List<Aspect>,
    m: List<Aspect>,
  ): List<Pair<Int, Int>> {
    val pairs = ArrayList<Pair<Int, Int>>()
    for (match in result.matches) {
      pairs +=
        Pair(l.indexOfFirst { it === match.legacy }, m.indexOfFirst { it === match.migrated })
    }
    return pairs
  }

  /** Pairs of the label whose rows, the title nearest on each label's line, differ. */
  private fun misPairs(pairs: List<Pair<Int, Int>>, l: List<Aspect>, m: List<Aspect>): Int {
    var count = 0
    for ((i, j) in pairs) {
      if (TextDiff.content(l[i]) != LABEL) continue
      val a = rowTitle(l[i], l)
      val b = rowTitle(m[j], m)
      if (a != null && b != null && a != b) count++
    }
    return count
  }

  private fun rowTitle(aspect: Aspect, all: List<Aspect>): String? {
    var best: String? = null
    var bestDistance = ROW_HEIGHT_DP * 0.4f * activity.resources.displayMetrics.density
    for (other in all) {
      val text = TextDiff.content(other) ?: continue
      if (text == LABEL) continue
      val d = abs(centerY(other) - centerY(aspect))
      if (d < bestDistance) {
        bestDistance = d
        best = text
      }
    }
    return best
  }

  private fun centerY(a: Aspect): Float = (a.bounds.top + a.bounds.bottom) / 2f

  // Scenes: View.

  private fun rows(): List<RowSpec> = listOf(RowSpec("Alpha"), RowSpec("Bravo"), RowSpec("Charlie"))

  private fun dialogRows(): List<RowSpec> = listOf(RowSpec("Delta"), RowSpec("Echo"))

  /** A `ViewPager2` of two pages, each a title over a `RecyclerView` of [rows]. */
  private fun viewPager(context: Context): ViewPager2 =
    ViewPager2(context).apply {
      layoutParams =
        ViewGroup.LayoutParams(e2e.px(ROW_WIDTH_DP), e2e.px((rows().size + 1) * ROW_HEIGHT_DP))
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
            page.addView(rowView(page.context, RowSpec("Page $position", label = null)))
            page.addView(recycler(page.context, rows()))
          }

          override fun getItemCount() = 2
        }
    }

  private fun themed(context: Context): Context =
    ContextThemeWrapper(context, R.style.Theme_Material3_Light_NoActionBar)

  private fun text(context: Context, value: String): TextView =
    TextView(context).apply {
      text = value
      textSize = 16f
      setTextColor(AndroidColor.BLACK)
      includeFontPadding = false
    }

  private fun rowView(context: Context, row: RowSpec): LinearLayout =
    LinearLayout(context).apply {
      orientation = LinearLayout.HORIZONTAL
      gravity = Gravity.CENTER_VERTICAL
      layoutParams = ViewGroup.LayoutParams(e2e.px(ROW_WIDTH_DP), e2e.px(ROW_HEIGHT_DP))
      if (row.title != null) {
        val titles =
          LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(text(context, row.title))
            if (row.subtitle != null) addView(text(context, row.subtitle))
          }
        addView(titles, LinearLayout.LayoutParams(e2e.px(TITLE_WIDTH_DP), WRAP_CONTENT))
      } else {
        addView(
          ImageView(context).apply {
            setImageResource(R.drawable.ic_star)
            imageTintList = ColorStateList.valueOf(AndroidColor.BLUE)
          },
          LinearLayout.LayoutParams(e2e.px(TITLE_WIDTH_DP), e2e.px(24)).apply {
            gravity = Gravity.CENTER_VERTICAL
          },
        )
      }
      if (row.label != null) addView(text(context, row.label))
    }

  private fun linear(context: Context, rows: List<RowSpec>): LinearLayout =
    LinearLayout(context).apply {
      orientation = LinearLayout.VERTICAL
      for (row in rows) addView(rowView(context, row))
    }

  private fun recycler(context: Context, rows: List<RowSpec>): RecyclerView =
    RecyclerView(context).apply {
      layoutManager = LinearLayoutManager(context)
      layoutParams = ViewGroup.LayoutParams(e2e.px(ROW_WIDTH_DP), e2e.px(rows.size * ROW_HEIGHT_DP))
      adapter =
        object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
          override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            object :
              RecyclerView.ViewHolder(
                FrameLayout(parent.context).apply {
                  layoutParams = RecyclerView.LayoutParams(MATCH_PARENT, e2e.px(ROW_HEIGHT_DP))
                }
              ) {}

          override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val frame = holder.itemView as FrameLayout
            frame.removeAllViews()
            frame.addView(rowView(frame.context, rows[position]))
          }

          override fun getItemCount() = rows.size
        }
    }

  private fun listView(context: Context, rows: List<RowSpec>): ListView =
    ListView(context).apply {
      divider = null
      layoutParams = ViewGroup.LayoutParams(e2e.px(ROW_WIDTH_DP), e2e.px(rows.size * ROW_HEIGHT_DP))
      adapter =
        object : BaseAdapter() {
          override fun getCount() = rows.size

          override fun getItem(position: Int) = rows[position]

          override fun getItemId(position: Int) = position.toLong()

          override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
            rowView(parent.context, rows[position]).apply {
              layoutParams = ViewGroup.LayoutParams(e2e.px(ROW_WIDTH_DP), e2e.px(ROW_HEIGHT_DP))
            }
        }
    }

  private fun grid(context: Context): GridView =
    GridView(context).apply {
      numColumns = 2
      layoutParams = ViewGroup.LayoutParams(e2e.px(ROW_WIDTH_DP), e2e.px(2 * ROW_HEIGHT_DP))
      adapter =
        object : BaseAdapter() {
          override fun getCount() = 4

          override fun getItem(position: Int) = position

          override fun getItemId(position: Int) = position.toLong()

          override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
            text(parent.context, "Cell $position").apply {
              layoutParams = ViewGroup.LayoutParams(MATCH_PARENT, e2e.px(ROW_HEIGHT_DP))
              gravity = Gravity.CENTER_VERTICAL
            }
        }
    }

  /** A `RecyclerView` whose first row is made by [first], followed by two rows. */
  private fun nestedRecycler(context: Context, first: (Context) -> View): RecyclerView =
    RecyclerView(context).apply {
      layoutManager = LinearLayoutManager(context)
      layoutParams = ViewGroup.LayoutParams(e2e.px(ROW_WIDTH_DP), e2e.px(3 * ROW_HEIGHT_DP))
      adapter =
        object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
          override fun getItemViewType(position: Int) = if (position == 0) 1 else 0

          override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            object :
              RecyclerView.ViewHolder(
                if (viewType == 1) {
                  first(parent.context)
                } else {
                  FrameLayout(parent.context).apply {
                    layoutParams = RecyclerView.LayoutParams(MATCH_PARENT, e2e.px(ROW_HEIGHT_DP))
                  }
                }
              ) {}

          override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            if (position == 0) return
            val frame = holder.itemView as FrameLayout
            frame.removeAllViews()
            frame.addView(rowView(frame.context, rows()[position - 1]))
          }

          override fun getItemCount() = 3
        }
    }

  private fun carousel(context: Context): RecyclerView =
    RecyclerView(context).apply {
      layoutManager = LinearLayoutManager(context, LinearLayoutManager.HORIZONTAL, false)
      layoutParams = RecyclerView.LayoutParams(MATCH_PARENT, e2e.px(ROW_HEIGHT_DP))
      adapter =
        object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
          override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            object :
              RecyclerView.ViewHolder(
                text(parent.context, "").apply {
                  layoutParams = RecyclerView.LayoutParams(e2e.px(100), e2e.px(ROW_HEIGHT_DP))
                  gravity = Gravity.CENTER_VERTICAL
                }
              ) {}

          override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            (holder.itemView as TextView).text = "Card $position"
          }

          override fun getItemCount() = 3
        }
    }

  private fun scrollingCards(context: Context): View =
    HorizontalScrollView(context).apply {
      layoutParams = RecyclerView.LayoutParams(MATCH_PARENT, e2e.px(ROW_HEIGHT_DP))
      addView(
        LinearLayout(context).apply {
          orientation = LinearLayout.HORIZONTAL
          for (i in 0 until 3) {
            addView(
              text(context, "Card $i").apply {
                layoutParams = ViewGroup.LayoutParams(e2e.px(100), e2e.px(ROW_HEIGHT_DP))
                gravity = Gravity.CENTER_VERTICAL
              }
            )
          }
        }
      )
    }

  private fun tabs(context: Context, count: Int): TabLayout =
    TabLayout(themed(context)).apply {
      for (i in 0 until count) addTab(newTab().setText("Tab $i"))
      layoutParams = ViewGroup.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
    }

  private fun bottomNav(context: Context, count: Int): BottomNavigationView =
    BottomNavigationView(themed(context)).apply {
      for (i in 0 until count) menu.add(0, i + 1, i, "Item $i").setIcon(R.drawable.ic_star)
      layoutParams = ViewGroup.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
    }

  private fun radios(context: Context): RadioGroup =
    RadioGroup(context).apply {
      for (i in 0 until 3) {
        addView(
          RadioButton(context).apply {
            text = "Option $i"
            id = 100 + i
          }
        )
      }
      check(100)
    }

  private fun showDialog(context: Context, content: View): Dialog {
    val dialog = Dialog(context)
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
    val window = checkNotNull(dialog.window) { "Dialog has no window" }
    window.setBackgroundDrawable(ColorDrawable(AndroidColor.WHITE))
    dialog.setContentView(content)
    window.setLayout(WRAP_CONTENT, WRAP_CONTENT)
    dialog.show()
    return dialog
  }

  // Scenes: Compose.

  @Composable
  private fun ComposeRow(row: RowSpec) {
    Row(
      Modifier.size(ROW_WIDTH_DP.dp, ROW_HEIGHT_DP.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      if (row.title != null) {
        Column(Modifier.width(TITLE_WIDTH_DP.dp)) {
          BasicText(row.title, style = STYLE)
          if (row.subtitle != null) BasicText(row.subtitle, style = STYLE)
        }
      } else {
        Box(Modifier.width(TITLE_WIDTH_DP.dp)) {
          Image(
            painterResource(R.drawable.ic_star),
            null,
            Modifier.size(24.dp),
            colorFilter = ColorFilter.tint(Color.Blue),
          )
        }
      }
      if (row.label != null) BasicText(row.label, style = STYLE)
    }
  }

  @Composable
  private fun ColumnList(rows: List<RowSpec>) {
    Column { for (row in rows) ComposeRow(row) }
  }

  @Composable
  private fun LazyList(rows: List<RowSpec>, modifier: Modifier = Modifier) {
    LazyColumn(Modifier.size(ROW_WIDTH_DP.dp, (rows.size * ROW_HEIGHT_DP).dp).then(modifier)) {
      items(rows.size) { i -> ComposeRow(rows[i]) }
    }
  }

  @Composable
  private fun LazyGrid() {
    LazyVerticalGrid(GridCells.Fixed(2), Modifier.size(ROW_WIDTH_DP.dp, (2 * ROW_HEIGHT_DP).dp)) {
      items(4) { i ->
        Box(Modifier.height(ROW_HEIGHT_DP.dp), contentAlignment = Alignment.CenterStart) {
          BasicText("Cell $i", style = STYLE)
        }
      }
    }
  }

  /** A `LazyColumn` whose first item is [first], followed by two rows. */
  @Composable
  private fun NestedLazy(first: @Composable () -> Unit) {
    LazyColumn(Modifier.size(ROW_WIDTH_DP.dp, (3 * ROW_HEIGHT_DP).dp)) {
      item { first() }
      items(2) { i -> ComposeRow(rows()[i]) }
    }
  }

  @Composable
  private fun CarouselLazyRow() {
    LazyRow(Modifier.fillMaxWidth().height(ROW_HEIGHT_DP.dp)) { items(3) { i -> Card(i) } }
  }

  @Composable
  private fun Card(i: Int) {
    Box(Modifier.size(100.dp, ROW_HEIGHT_DP.dp), contentAlignment = Alignment.CenterStart) {
      BasicText("Card $i", style = STYLE)
    }
  }

  @Composable
  private fun Tabs() {
    MaterialTheme {
      @Suppress("DEPRECATION")
      TabRow(selectedTabIndex = 0) {
        for (i in 0 until 3) Tab(selected = i == 0, onClick = {}, text = { Text("Tab $i") })
      }
    }
  }

  @Composable
  private fun NavBar(count: Int, width: Int = 400) {
    MaterialTheme {
      NavigationBar(Modifier.width(width.dp)) {
        for (i in 0 until count) {
          NavigationBarItem(
            selected = i == 0,
            onClick = {},
            icon = { Icon(painterResource(R.drawable.ic_star), null) },
            label = { Text("Item $i") },
          )
        }
      }
    }
  }

  @Composable
  private fun NavItemAlone(i: Int) {
    MaterialTheme {
      Column(Modifier.padding(top = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(painterResource(R.drawable.ic_star), null)
        Text("Item $i")
      }
    }
  }

  @Composable
  private fun Radios() {
    Column(Modifier.selectableGroup()) {
      for (i in 0 until 3) {
        Row(
          Modifier.selectable(i == 0, onClick = {}),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          ComposeRadio(i == 0, null)
          Text("Option $i")
        }
      }
    }
  }

  companion object {
    private const val LABEL = "Delete"
    private const val ROW_WIDTH_DP = 300
    private const val ROW_HEIGHT_DP = 56
    private const val TITLE_WIDTH_DP = 200
    private val STYLE = TextStyle(color = Color.Black, fontSize = 16.sp)
    private val output = StringBuilder()
    private val problems = ArrayList<String>()

    @JvmStatic
    @AfterClass
    fun writeOutput() {
      val summary = StringBuilder()
      summary.append("CLX|=== SUMMARY: problems ").append(problems.size).append('\n')
      for (problem in problems) summary.append("CLX|  ").append(problem).append('\n')
      print(summary)
      output.append(summary)
      val dir = System.getenv("TEST_UNDECLARED_OUTPUTS_DIR") ?: return
      File(dir, "collection_experiment.txt").writeText(output.toString())
    }
  }
}
