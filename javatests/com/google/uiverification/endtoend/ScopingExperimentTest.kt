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
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.ScreenState
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.diff.AnchorScope
import com.google.uiverification.diff.AspectMatcher
import com.google.uiverification.diff.DiffConfig
import com.google.uiverification.diff.TextDiff
import com.google.uiverification.diff.Tolerances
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
 * Experiment, not a regression test: lists whose rows each show a unique title and the same label
 * ("Delete"), on a View screen and a Compose screen, run through the whole oracle ([EndToEnd]). The
 * texts of both captures are paired by two rules, and each pair of labels is checked against the
 * row it belongs to:
 * - R0, without anchors: equal texts with the smallest total center distance ([AspectMatcher]).
 * - R1, scoped by anchors ([AnchorScope], the diff's rule): an aspect's anchor is its nearest node
 *   (by the capture's parent chain) whose subtree holds a text unique on its screen. Anchors of the
 *   two screens are paired when they hold the same unique text, one to one; aspects of paired
 *   anchors are paired with each other first, by R0, and everything left by R0.
 *
 * Equivalent screens must give no unmatched text; in mutants, a label paired with the label of
 * another row is a mis-pair (docs/diff.md, "Repeated content"). Tagged manual; read the `SCX|`
 * lines or `scoping_experiment.txt` in the undeclared outputs.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
open class ScopingExperimentTest {

  private lateinit var activity: ComponentActivity
  private lateinit var e2e: EndToEnd

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    e2e = EndToEnd(activity)
  }

  enum class Expect {
    EQUIVALENT,
    MUTANT,
  }

  /** One row as a scene declares it: its title, whether it has the label, and offsets. */
  class RowSpec(
    val title: String,
    val label: String? = LABEL,
    val labelOffsetDp: Int = 0,
    val extraHeightPx: Int = 0,
  )

  @Test
  fun equivalent() {
    run("E1 LinearLayout vs Column", Expect.EQUIVALENT, { linear(it, rows()) }) {
      ColumnList(rows())
    }
    run("E2 RecyclerView vs LazyColumn", Expect.EQUIVALENT, { recycler(it, rows()) }) {
      LazyList(rows())
    }
    run("E3 RecyclerView vs Column", Expect.EQUIVALENT, { recycler(it, rows()) }) {
      ColumnList(rows())
    }
    run(
      "E4 shifted by 16 dp",
      Expect.EQUIVALENT,
      { linear(it, rows()).apply { setPadding(0, e2e.px(16), 0, 0) } },
    ) {
      ColumnList(rows(), topDp = 16)
    }
    val uneven = listOf(1, -1, 1, -1)
    run("E5 row heights 1 px apart, alternating", Expect.EQUIVALENT, { linear(it, rows()) }) {
      ColumnList(rows().mapIndexed { i, r -> RowSpec(r.title, extraHeightPx = uneven[i]) })
    }
    run(
      "E6 label in a nested container on one side",
      Expect.EQUIVALENT,
      { linear(it, rows(), nestLabel = true) },
    ) {
      ColumnList(rows())
    }
    run("E7 six rows, two screens of the same list", Expect.EQUIVALENT, { linear(it, rows(6)) }) {
      LazyList(rows(6))
    }
  }

  @Test
  fun otherStructures() {
    run(
      "E8 labels in one overlay over the list on the View side",
      Expect.EQUIVALENT,
      { context -> overlay(context, rows()) },
    ) {
      ColumnList(rows())
    }
    val same = listOf(RowSpec("Item"), RowSpec("Item"), RowSpec("Item"))
    run("E9 rows with the same title", Expect.EQUIVALENT, { linear(it, same) }) { ColumnList(same) }
    run(
      "M9 rows with the same title, the label of row 1 missing",
      Expect.MUTANT,
      { linear(it, same) },
    ) {
      ColumnList(listOf(RowSpec("Item"), RowSpec("Item", label = null), RowSpec("Item")))
    }
  }

  @Test
  fun mutants() {
    run("M1 rows 0 and 1 swapped", Expect.MUTANT, { linear(it, rows()) }) {
      ColumnList(swap(rows(), 0, 1))
    }
    run("M2 row 1 removed", Expect.MUTANT, { linear(it, rows()) }) {
      ColumnList(rows().filterIndexed { i, _ -> i != 1 })
    }
    run("M3 a row inserted after row 0", Expect.MUTANT, { linear(it, rows()) }) {
      val r = rows().toMutableList()
      r.add(1, RowSpec("Echo"))
      ColumnList(r)
    }
    run("M4 the label of row 1 missing", Expect.MUTANT, { linear(it, rows()) }) {
      ColumnList(rows().mapIndexed { i, r -> if (i == 1) RowSpec(r.title, label = null) else r })
    }
    run("M5 the label of row 1 moved 40 dp left", Expect.MUTANT, { linear(it, rows()) }) {
      ColumnList(
        rows().mapIndexed { i, r -> if (i == 1) RowSpec(r.title, labelOffsetDp = -40) else r }
      )
    }
    run("M6 rows reversed", Expect.MUTANT, { linear(it, rows()) }) { ColumnList(rows().reversed()) }
    run(
      "M7 rows 0 and 1 swapped, the label of row 0 missing",
      Expect.MUTANT,
      { linear(it, rows()) },
    ) {
      val r = swap(rows(), 0, 1).toMutableList()
      r[1] = RowSpec(r[1].title, label = null)
      ColumnList(r)
    }
    run("M8 RecyclerView vs LazyColumn, row 2 removed", Expect.MUTANT, { recycler(it, rows()) }) {
      LazyList(rows().filterIndexed { i, _ -> i != 2 })
    }
  }

  // Evaluation.

  private fun run(
    name: String,
    expect: Expect,
    legacy: (Context) -> View,
    migrated: @Composable () -> Unit,
  ) {
    val result = e2e.diff(legacy, migrated)
    val lines = StringBuilder()
    lines.append("SCX|=== ").append(name).append(" [").append(expect).append("] ")
    lines.append("density=").append(activity.resources.displayMetrics.density).append('\n')
    lines.append("SCX|  screen=").append(result.report.verdict).append('\n')
    if (expect == Expect.EQUIVALENT && result.report.verdict != Verdict.MATCHED) {
      problems += "${activity.resources.displayMetrics.density} diff FALSE: $name"
    }
    val l = texts(result.legacy.capture.aspects)
    val m = texts(result.migrated.capture.aspects)
    val lRows = rowsOf(l)
    val mRows = rowsOf(m)
    val tolerances = Tolerances(DiffConfig(), activity.resources.displayMetrics.density)
    for ((rule, pairs) in
      listOf(
        "R0-matcher" to matcherPairs(l, m),
        "R1-anchors" to
          anchorPairs(l, m, result.legacy.capture.state, result.migrated.capture.state),
      )) {
      var misPairs = 0
      var unmatched = 0
      val described = ArrayList<String>()
      for ((i, j) in pairs) {
        val finding = TextDiff.compare(l[i], m[j], tolerances)
        if (finding.verdict == Verdict.UNMATCHED) unmatched++
        if (l[i].text != LABEL) continue
        val same = lRows[i] == mRows[j]
        if (!same) misPairs++
        described +=
          "${lRows[i]}->${mRows[j]}${if (finding.verdict == Verdict.UNMATCHED) "*" else ""}"
      }
      val unpaired = l.size + m.size - 2 * pairs.size
      val outcome =
        when {
          expect == Expect.EQUIVALENT && (unmatched > 0 || unpaired > 0) -> "FALSE"
          misPairs > 0 -> "MISPAIRED"
          else -> "ok"
        }
      lines.append("SCX|  ").append(rule).append(": labels=").append(described)
      lines.append(" misPairs=").append(misPairs).append(" unmatched=").append(unmatched)
      lines.append(" unpaired=").append(unpaired).append(" -> ").append(outcome).append('\n')
      if (outcome != "ok")
        problems += "${activity.resources.displayMetrics.density} $rule $outcome: $name"
    }
    print(lines)
    output.append(lines)
  }

  private fun texts(aspects: List<Aspect>): List<TextAspect> {
    val result = ArrayList<TextAspect>()
    for (aspect in aspects) if (aspect is TextAspect) result += aspect
    return result
  }

  /**
   * The row of each text, the ground truth of the scenes: the title (a text that is not the label)
   * whose vertical center is nearest to the text's. Every scene places a row's label on its title's
   * line, whatever its node tree.
   */
  private fun rowsOf(texts: List<TextAspect>): List<String> {
    val result = ArrayList<String>()
    for (text in texts) {
      var best = text.text
      var bestDistance = Float.MAX_VALUE
      for (title in texts) {
        if (title.text == LABEL) continue
        val d = abs(centerY(title) - centerY(text))
        if (d < bestDistance) {
          bestDistance = d
          best = title.text
        }
      }
      result += best
    }
    return result
  }

  private fun centerY(text: TextAspect): Float = (text.bounds.top + text.bounds.bottom) / 2f

  private fun matcherPairs(l: List<TextAspect>, m: List<TextAspect>): List<Pair<Int, Int>> {
    val result = AspectMatcher.match(l, m) { it.text }
    return indexPairs(result, l, m)
  }

  /** R1: the diff's own scoped matcher ([AnchorScope]). */
  private fun anchorPairs(
    l: List<TextAspect>,
    m: List<TextAspect>,
    legacy: ScreenState,
    migrated: ScreenState,
  ): List<Pair<Int, Int>> {
    val result = AspectMatcher.match(l, m, AnchorScope.of(legacy, migrated)) { it.text }
    return indexPairs(result, l, m)
  }

  private fun <T : Aspect> indexPairs(
    result: AspectMatcher.Result<T>,
    l: List<T>,
    m: List<T>,
  ): List<Pair<Int, Int>> {
    val pairs = ArrayList<Pair<Int, Int>>()
    for (match in result.matches) {
      pairs +=
        Pair(l.indexOfFirst { it === match.legacy }, m.indexOfFirst { it === match.migrated })
    }
    return pairs
  }

  // Scenes.

  private fun rows(count: Int = 4): List<RowSpec> {
    val result = ArrayList<RowSpec>()
    for (i in 0 until count) result += RowSpec(TITLES[i])
    return result
  }

  private fun swap(rows: List<RowSpec>, a: Int, b: Int): List<RowSpec> {
    val result = rows.toMutableList()
    val t = result[a]
    result[a] = result[b]
    result[b] = t
    return result
  }

  private fun linear(
    context: Context,
    rows: List<RowSpec>,
    nestLabel: Boolean = false,
  ): LinearLayout =
    LinearLayout(context).apply {
      orientation = LinearLayout.VERTICAL
      for (row in rows) addView(viewRow(context, row, nestLabel))
      layoutParams = FrameLayout.LayoutParams(e2e.px(ROW_WIDTH_DP), WRAP_CONTENT)
    }

  /**
   * The rows without labels, and the labels in a second layer over the list at the same places: the
   * label's nearest ancestor with a unique text is then the root, which holds every title.
   */
  private fun overlay(context: Context, rows: List<RowSpec>): FrameLayout =
    FrameLayout(context).apply {
      layoutParams = FrameLayout.LayoutParams(e2e.px(ROW_WIDTH_DP), WRAP_CONTENT)
      addView(linear(context, rows.map { RowSpec(it.title, label = null) }))
      val labels =
        LinearLayout(context).apply {
          orientation = LinearLayout.VERTICAL
          for (row in rows) {
            addView(
              FrameLayout(context).apply {
                addView(
                  text(context, row.label ?: ""),
                  FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER_VERTICAL),
                )
              },
              LinearLayout.LayoutParams(MATCH_PARENT, e2e.px(ROW_HEIGHT_DP)).apply {
                leftMargin = e2e.px(TITLE_WIDTH_DP)
              },
            )
          }
        }
      addView(labels, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

  private fun viewRow(context: Context, row: RowSpec, nestLabel: Boolean = false): LinearLayout =
    LinearLayout(context).apply {
      orientation = LinearLayout.HORIZONTAL
      gravity = Gravity.CENTER_VERTICAL
      layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, e2e.px(ROW_HEIGHT_DP))
      addView(
        text(context, row.title),
        LinearLayout.LayoutParams(e2e.px(TITLE_WIDTH_DP), WRAP_CONTENT),
      )
      val label = row.label ?: return@apply
      if (nestLabel) {
        addView(FrameLayout(context).apply { addView(text(context, label)) })
      } else {
        addView(text(context, label))
      }
    }

  private fun recycler(context: Context, rows: List<RowSpec>): RecyclerView =
    RecyclerView(context).apply {
      layoutManager = LinearLayoutManager(context)
      layoutParams =
        FrameLayout.LayoutParams(e2e.px(ROW_WIDTH_DP), e2e.px(rows.size * ROW_HEIGHT_DP))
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
            frame.addView(viewRow(frame.context, rows[position]))
          }

          override fun getItemCount() = rows.size
        }
    }

  private fun text(context: Context, value: String): TextView =
    TextView(context).apply {
      text = value
      textSize = 16f
      setTextColor(AndroidColor.BLACK)
      includeFontPadding = false
    }

  @Composable
  private fun ColumnList(rows: List<RowSpec>, topDp: Int = 0) {
    Column(Modifier.padding(top = topDp.dp).width(ROW_WIDTH_DP.dp)) {
      for (row in rows) ComposeRow(row)
    }
  }

  @Composable
  private fun LazyList(rows: List<RowSpec>) {
    LazyColumn(Modifier.size(ROW_WIDTH_DP.dp, (rows.size * ROW_HEIGHT_DP).dp)) {
      items(rows.size) { i -> ComposeRow(rows[i]) }
    }
  }

  @Composable
  private fun ComposeRow(row: RowSpec) {
    val extra = with(LocalDensity.current) { row.extraHeightPx.toDp() }
    Row(Modifier.height(ROW_HEIGHT_DP.dp + extra), verticalAlignment = Alignment.CenterVertically) {
      BasicText(row.title, Modifier.width(TITLE_WIDTH_DP.dp), style = STYLE)
      if (row.label != null) {
        BasicText(row.label, Modifier.offset(x = row.labelOffsetDp.dp), style = STYLE)
      }
    }
  }

  companion object {
    private const val LABEL = "Delete"
    private const val ROW_WIDTH_DP = 300
    private const val ROW_HEIGHT_DP = 56
    private const val TITLE_WIDTH_DP = 200
    private val TITLES = listOf("Alpha", "Bravo", "Charlie", "Delta", "Echo", "Foxtrot")
    private val STYLE = TextStyle(color = Color.Black, fontSize = 16.sp)
    private val output = StringBuilder()
    private val problems = ArrayList<String>()

    @JvmStatic
    @AfterClass
    fun writeOutput() {
      val summary = StringBuilder()
      summary.append("SCX|=== SUMMARY: problems ").append(problems.size).append('\n')
      for (problem in problems) summary.append("SCX|  ").append(problem).append('\n')
      print(summary)
      output.append(summary)
      val dir = System.getenv("TEST_UNDECLARED_OUTPUTS_DIR") ?: return
      File(dir, "scoping_experiment.txt").writeText(output.toString())
    }
  }
}
