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
import android.text.InputType
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.appcompat.widget.Toolbar
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.chip.Chip
import com.google.android.material.floatingactionbutton.FloatingActionButton as MaterialFab
import com.google.android.material.tabs.TabLayout
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.ContentDescriptionAspect
import com.google.uiverification.diff.AspectMatcher
import com.google.uiverification.diff.ContentDescriptionDiff
import com.google.uiverification.diff.DiffReport
import com.google.uiverification.diff.TextDiff
import com.google.uiverification.diff.Verdict
import java.io.File
import org.junit.AfterClass
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Experiment, not a regression test: runs pairs of a View screen and the Compose screen a developer
 * would migrate it to through the whole oracle ([EndToEnd]), takes the content descriptions of both
 * captures, pairs them as the diff does (by their characters, then by overlap), and records for
 * each pair whether the descriptions would be reported: a paired description that differs, or a
 * description on one screen only. Equivalent pairs must report nothing; mutants of a description
 * must report something. The output was the data for whether content descriptions decide the
 * verdict; they are report-only (docs/diff.md, "Content descriptions"). Tagged manual; run it with
 * `bazel test` and read the `CDX|` lines or `content_description_experiment.txt` in the undeclared
 * outputs.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalMaterial3Api::class)
open class ContentDescriptionExperimentTest {

  private lateinit var activity: ComponentActivity
  private lateinit var e2e: EndToEnd

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    e2e = EndToEnd(activity)
  }

  /** What the content description check should say about a scene. */
  enum class Expect {
    /** Equivalent screens: any reported description is a false report. */
    EQUIVALENT,
    /** A mutant of a description: nothing reported is a missed mutant. */
    MUTANT,
  }

  @Test
  fun images() {
    run("C1 ImageView(cd) vs Image(cd)", Expect.EQUIVALENT, { imageView(it, STAR) }) {
      Image(painterResource(R.drawable.ic_star), STAR, Modifier.size(24.dp))
    }
    run("C2 ImageView(cd) vs Icon(cd)", Expect.EQUIVALENT, { imageView(it, STAR) }) {
      Icon(painterResource(R.drawable.ic_star), STAR, Modifier.size(24.dp))
    }
    run(
      "C3 decorative: ImageView(no cd, importantForAccessibility=no) vs Icon(null)",
      Expect.EQUIVALENT,
      {
        imageView(it, null).apply {
          importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
      },
    ) {
      Icon(painterResource(R.drawable.ic_star), null, Modifier.size(24.dp))
    }
    run(
      "C4 decorative: ImageView(no cd) vs Image(null)",
      Expect.EQUIVALENT,
      { imageView(it, null) },
    ) {
      Image(painterResource(R.drawable.ic_star), null, Modifier.size(24.dp))
    }
    run(
      "C5 decorative: ImageView(cd, importantForAccessibility=no) vs Icon(null)",
      Expect.EQUIVALENT,
      {
        imageView(it, STAR).apply {
          importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
      },
    ) {
      Icon(painterResource(R.drawable.ic_star), null, Modifier.size(24.dp))
    }
    run(
      "C6 ImageView(cd) vs Image(null) + Modifier.semantics { contentDescription }",
      Expect.EQUIVALENT,
      { imageView(it, STAR) },
    ) {
      Image(
        painterResource(R.drawable.ic_star),
        null,
        Modifier.size(24.dp).semantics { contentDescription = STAR },
      )
    }
    run(
      "C7 decorative: ImageView(no cd) vs Icon(cd) under clearAndSetSemantics",
      Expect.EQUIVALENT,
      { imageView(it, null) },
    ) {
      Box(Modifier.clearAndSetSemantics {}) {
        Icon(painterResource(R.drawable.ic_star), STAR, Modifier.size(24.dp))
      }
    }
  }

  @Test
  fun buttons() {
    run(
      "C8 ImageButton(cd) vs IconButton { Icon(cd) }",
      Expect.EQUIVALENT,
      { imageButton(it, STAR) },
    ) {
      IconButton(onClick = {}) { Icon(painterResource(R.drawable.ic_star), STAR) }
    }
    run(
      "C9 ImageButton(cd) vs IconButton(Modifier.semantics { cd }) { Icon(null) }",
      Expect.EQUIVALENT,
      { imageButton(it, STAR) },
    ) {
      IconButton(onClick = {}, Modifier.semantics { contentDescription = STAR }) {
        Icon(painterResource(R.drawable.ic_star), null)
      }
    }
    run(
      "C10 FloatingActionButton(cd) vs FloatingActionButton { Icon(cd) }",
      Expect.EQUIVALENT,
      { context ->
        MaterialFab(themed(context)).apply {
          setImageResource(R.drawable.ic_star)
          contentDescription = "Add"
          layoutParams = FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
        }
      },
    ) {
      MaterialTheme { FloatingActionButton(onClick = {}) { Icon(Icons.Filled.Add, "Add") } }
    }
    run(
      "C11 MaterialButton-like row: Button with icon (no cd) + text" +
        " vs Row(clickable) Icon(null) + Text",
      Expect.EQUIVALENT,
      { context -> labeledRow(context, null, clickable = true) },
    ) {
      LabeledRow(null, Modifier.clickable {})
    }
  }

  @Test
  fun mergedRows() {
    run(
      "C12 focusable row: ImageView(cd) + TextView vs Row(clickable) Icon(cd) + Text",
      Expect.EQUIVALENT,
      { context -> labeledRow(context, STAR, clickable = true) },
    ) {
      LabeledRow(STAR, Modifier.clickable {})
    }
    run(
      "C13 row with its own cd: LinearLayout(cd) vs Row(semantics(mergeDescendants) { cd })",
      Expect.EQUIVALENT,
      { context ->
        labeledRow(context, null, clickable = false).apply {
          isFocusable = true
          contentDescription = ROW_DESCRIPTION
        }
      },
    ) {
      LabeledRow(
        null,
        Modifier.semantics(mergeDescendants = true) { contentDescription = ROW_DESCRIPTION },
      )
    }
    run(
      "C14 clickable row with its own cd: LinearLayout(cd, clickable)" +
        " vs Row(clickable, semantics { cd })",
      Expect.EQUIVALENT,
      { context ->
        labeledRow(context, null, clickable = true).apply { contentDescription = ROW_DESCRIPTION }
      },
    ) {
      LabeledRow(null, Modifier.clickable {}.semantics { contentDescription = ROW_DESCRIPTION })
    }
    run(
      "C15 CheckBox(text) vs Row(toggleable) Checkbox(null) + Text",
      Expect.EQUIVALENT,
      { context ->
        CheckBox(context).apply {
          text = LABEL
          isChecked = true
          layoutParams = FrameLayout.LayoutParams(e2e.px(200), e2e.px(48))
        }
      },
    ) {
      Row(
        Modifier.size(200.dp, 48.dp).toggleable(true, role = Role.Checkbox) {},
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Checkbox(true, null)
        Text(LABEL)
      }
    }
  }

  @Test
  fun texts() {
    run(
      "C16 TextView(text = cd) vs Text",
      Expect.EQUIVALENT,
      { context ->
        TextView(context).apply {
          text = LABEL
          contentDescription = LABEL
        }
      },
    ) {
      Text(LABEL)
    }
    run(
      "C17 TextView(text, cd other) vs Text + semantics { cd }",
      Expect.EQUIVALENT,
      { context ->
        TextView(context).apply {
          text = "3 m"
          contentDescription = "3 minutes"
        }
      },
    ) {
      Text("3 m", Modifier.semantics { contentDescription = "3 minutes" })
    }
  }

  @Test
  fun barsAndMaterial() {
    run(
      "C18 Toolbar nav icon with cd vs TopAppBar IconButton { Icon(cd) }",
      Expect.EQUIVALENT,
      { context ->
        Toolbar(themed(context)).apply {
          title = "Title"
          setNavigationIcon(R.drawable.ic_star)
          navigationContentDescription = NAVIGATE_UP
          setNavigationOnClickListener {}
          layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        }
      },
    ) {
      TopBar(NAVIGATE_UP)
    }
    run(
      "C19 MaterialToolbar nav icon without cd vs TopAppBar IconButton { Icon(null) }",
      Expect.EQUIVALENT,
      { context ->
        MaterialToolbar(themed(context)).apply {
          title = "Title"
          setNavigationIcon(R.drawable.ic_star)
          setNavigationOnClickListener {}
          layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        }
      },
    ) {
      TopBar(null)
    }
    run(
      "C20 MaterialToolbar with overflow menu" +
        " vs TopAppBar actions IconButton { Icon(More options) }",
      Expect.EQUIVALENT,
      { context ->
        MaterialToolbar(themed(context)).apply {
          title = "Title"
          menu.add("Settings")
          layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        }
      },
    ) {
      MaterialTheme {
        TopAppBar(
          title = { Text("Title") },
          actions = { IconButton(onClick = {}) { Icon(Icons.Filled.MoreVert, "More options") } },
        )
      }
    }
    run(
      "C21 BottomNavigationView (3 items) vs NavigationBar",
      Expect.EQUIVALENT,
      { context ->
        BottomNavigationView(themed(context)).apply {
          for (i in 0 until 3) menu.add(0, i + 1, i, "Item $i").setIcon(R.drawable.ic_star)
          layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        }
      },
    ) {
      MaterialTheme {
        NavigationBar {
          for (i in 0 until 3) {
            NavigationBarItem(
              selected = i == 0,
              onClick = {},
              icon = { Icon(Icons.Filled.Home, contentDescription = null) },
              label = { Text("Item $i") },
            )
          }
        }
      }
    }
    run(
      "C22 TabLayout (3 tabs) vs TabRow",
      Expect.EQUIVALENT,
      { context ->
        TabLayout(themed(context)).apply {
          for (i in 0 until 3) addTab(newTab().setText("Tab $i"))
          layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        }
      },
    ) {
      MaterialTheme {
        @Suppress("DEPRECATION")
        TabRow(selectedTabIndex = 0) {
          for (i in 0 until 3) Tab(selected = i == 0, onClick = {}, text = { Text("Tab $i") })
        }
      }
    }
    run(
      "C23 TextInputLayout password toggle vs TextField trailingIcon IconButton { Icon(cd) }",
      Expect.EQUIVALENT,
      { context ->
        TextInputLayout(themed(context)).apply {
          endIconMode = TextInputLayout.END_ICON_PASSWORD_TOGGLE
          addView(
            TextInputEditText(themed(context)).apply {
              inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
          )
          layoutParams = FrameLayout.LayoutParams(e2e.px(300), WRAP_CONTENT)
        }
      },
    ) {
      MaterialTheme {
        @Suppress("DEPRECATION")
        TextField(
          value = "",
          onValueChange = {},
          visualTransformation = PasswordVisualTransformation(),
          trailingIcon = { IconButton(onClick = {}) { Icon(Icons.Filled.Close, "Show password") } },
          modifier = Modifier.width(300.dp),
        )
      }
    }
    run(
      "C24 Chip with close icon vs InputChip trailingIcon Icon(cd)",
      Expect.EQUIVALENT,
      { context ->
        Chip(themed(context)).apply {
          text = LABEL
          isCloseIconVisible = true
          layoutParams = FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
        }
      },
    ) {
      MaterialTheme {
        InputChip(
          selected = false,
          onClick = {},
          label = { Text(LABEL) },
          trailingIcon = { Icon(Icons.Filled.Close, "Remove $LABEL") },
        )
      }
    }
  }

  @Test
  fun lists() {
    run(
      "C25 RecyclerView rows with ImageButton(Delete) vs LazyColumn rows IconButton(Delete)",
      Expect.EQUIVALENT,
      { context -> recyclerOfRows(context, ROWS) },
    ) {
      LazyColumn(Modifier.size(300.dp, (ROWS.size * 56).dp)) {
        items(ROWS.size) { i -> DeleteRow(ROWS[i], DELETE) }
      }
    }
    run(
      "C26 LinearLayout rows vs Column rows, shifted by 16 dp",
      Expect.EQUIVALENT,
      { context -> rows(context, ROWS, DELETE).apply { setPadding(0, e2e.px(16), 0, 0) } },
    ) {
      Column(Modifier.padding(top = 16.dp)) { for (title in ROWS) DeleteRow(title, DELETE) }
    }
  }

  @Test
  fun mutants() {
    run("M1 ImageView(Star) vs Image(Favorite)", Expect.MUTANT, { imageView(it, STAR) }) {
      Image(painterResource(R.drawable.ic_star), "Favorite", Modifier.size(24.dp))
    }
    run("M2 ImageView(Star) vs Image(null)", Expect.MUTANT, { imageView(it, STAR) }) {
      Image(painterResource(R.drawable.ic_star), null, Modifier.size(24.dp))
    }
    run("M3 ImageView(no cd) vs Image(Star)", Expect.MUTANT, { imageView(it, null) }) {
      Image(painterResource(R.drawable.ic_star), STAR, Modifier.size(24.dp))
    }
    run(
      "M4 ImageButton(Star) vs IconButton { Icon(Favorite) }",
      Expect.MUTANT,
      { imageButton(it, STAR) },
    ) {
      IconButton(onClick = {}) { Icon(painterResource(R.drawable.ic_star), "Favorite") }
    }
    run(
      "M5 ImageButton(Star) vs IconButton { Icon(null) }",
      Expect.MUTANT,
      { imageButton(it, STAR) },
    ) {
      IconButton(onClick = {}) { Icon(painterResource(R.drawable.ic_star), null) }
    }
    run(
      "M6 row cd changed",
      Expect.MUTANT,
      { context ->
        labeledRow(context, null, clickable = true).apply { contentDescription = ROW_DESCRIPTION }
      },
    ) {
      LabeledRow(null, Modifier.clickable {}.semantics { contentDescription = "Other row" })
    }
    run(
      "M7 list: one row's Delete changed to Remove",
      Expect.MUTANT,
      { context -> rows(context, ROWS, DELETE) },
    ) {
      Column {
        for ((i, title) in ROWS.withIndex()) DeleteRow(title, if (i == 1) "Remove" else DELETE)
      }
    }
    run(
      "M8 list: one row's Delete dropped",
      Expect.MUTANT,
      { context -> rows(context, ROWS, DELETE) },
    ) {
      Column { for ((i, title) in ROWS.withIndex()) DeleteRow(title, if (i == 1) null else DELETE) }
    }
    run(
      "M9 Toolbar nav cd Navigate up vs TopAppBar Icon(Back)",
      Expect.MUTANT,
      { context ->
        Toolbar(themed(context)).apply {
          title = "Title"
          setNavigationIcon(R.drawable.ic_star)
          navigationContentDescription = NAVIGATE_UP
          setNavigationOnClickListener {}
          layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        }
      },
    ) {
      TopBar("Back")
    }
  }

  @Test
  fun moreScenes() {
    run(
      "C27 clickable FrameLayout card with ImageView(cd) vs Box(clickable) Image(cd)",
      Expect.EQUIVALENT,
      { context ->
        FrameLayout(context).apply {
          setOnClickListener {}
          addView(imageView(context, STAR))
          layoutParams = FrameLayout.LayoutParams(e2e.px(100), e2e.px(100))
        }
      },
    ) {
      Box(Modifier.size(100.dp).clickable {}) {
        Image(painterResource(R.drawable.ic_star), STAR, Modifier.size(24.dp))
      }
    }
    run(
      "C28 TextView(cd = text) inside a focusable row vs Row(merge) Text",
      Expect.EQUIVALENT,
      { context ->
        LinearLayout(context).apply {
          isFocusable = true
          addView(
            TextView(context).apply {
              text = LABEL
              contentDescription = LABEL
            }
          )
          layoutParams = FrameLayout.LayoutParams(e2e.px(300), e2e.px(56))
        }
      },
    ) {
      Row(Modifier.size(300.dp, 56.dp).semantics(mergeDescendants = true) {}) { Text(LABEL) }
    }
    run(
      "C29 BottomNavigationView item with its own cd vs NavigationBarItem Icon(cd)",
      Expect.EQUIVALENT,
      { context ->
        BottomNavigationView(themed(context)).apply {
          for (i in 0 until 3) {
            menu.add(0, i + 1, i, "Item $i").setIcon(R.drawable.ic_star).contentDescription =
              "Open item $i"
          }
          layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        }
      },
    ) {
      MaterialTheme {
        NavigationBar {
          for (i in 0 until 3) {
            NavigationBarItem(
              selected = i == 0,
              onClick = {},
              icon = { Icon(Icons.Filled.Home, contentDescription = null) },
              label = { Text("Item $i") },
              modifier = Modifier.semantics { contentDescription = "Open item $i" },
            )
          }
        }
      }
    }
    run(
      "C30 row whose cd joins its texts vs Row(merge) of the texts",
      Expect.EQUIVALENT,
      { context ->
        LinearLayout(context).apply {
          isFocusable = true
          contentDescription = ROW_DESCRIPTION
          addView(TextView(context).apply { text = LABEL })
          addView(TextView(context).apply { text = "connected" })
          layoutParams = FrameLayout.LayoutParams(e2e.px(300), e2e.px(56))
        }
      },
    ) {
      Row(Modifier.size(300.dp, 56.dp).semantics(mergeDescendants = true) {}) {
        Text(LABEL)
        Text("connected")
      }
    }
    run(
      "M10 TextView(text 3 m, cd 3 minutes) vs Text(3 m)",
      Expect.MUTANT,
      { context ->
        TextView(context).apply {
          text = "3 m"
          contentDescription = "3 minutes"
        }
      },
    ) {
      Text("3 m")
    }
    run(
      "M11 BottomNavigationView item with its own cd vs NavigationBar without",
      Expect.MUTANT,
      { context ->
        BottomNavigationView(themed(context)).apply {
          for (i in 0 until 3) {
            menu.add(0, i + 1, i, "Item $i").setIcon(R.drawable.ic_star).contentDescription =
              "Open item $i"
          }
          layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        }
      },
    ) {
      MaterialTheme {
        NavigationBar {
          for (i in 0 until 3) {
            NavigationBarItem(
              selected = i == 0,
              onClick = {},
              icon = { Icon(Icons.Filled.Home, contentDescription = null) },
              label = { Text("Item $i") },
            )
          }
        }
      }
    }
    run(
      "M12 TextView(Wi-Fi) vs Text(Wi-Fi) with cd Wireless",
      Expect.MUTANT,
      { context -> TextView(context).apply { text = LABEL } },
    ) {
      Text(LABEL, Modifier.semantics { contentDescription = "Wireless" })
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
    lines.append("CDX|=== ").append(name).append(" [").append(expect).append("] ")
    lines.append(density).append('\n')
    lines.append("CDX|  screen=").append(result.report.verdict).append('\n')
    val legacyAspects = result.legacy.capture.aspects
    val migratedAspects = result.migrated.capture.aspects
    val l = descriptions(legacyAspects)
    val m = descriptions(migratedAspects)
    for ((i, aspect) in l.withIndex()) {
      lines.appendLine("CDX|    L$i ${describe(aspect)}")
    }
    for ((j, aspect) in m.withIndex()) {
      lines.appendLine("CDX|    M$j ${describe(aspect)}")
    }
    evaluate("S1-all", name, expect, l, m, lines)
    evaluate(
      "S2-no-own-text",
      name,
      expect,
      withoutOwnText(l, legacyAspects),
      withoutOwnText(m, migratedAspects),
      lines,
    )
    evaluateDiff(name, expect, result.report, lines)
    print(lines)
    output.append(lines)
  }

  /**
   * Pairs [l] with [m] as the diff does and records whether anything would be reported: a paired
   * description that differs, or a description on one screen only.
   */
  private fun evaluate(
    strategy: String,
    name: String,
    expect: Expect,
    l: List<ContentDescriptionAspect>,
    m: List<ContentDescriptionAspect>,
    lines: StringBuilder,
  ) {
    val pairing = AspectMatcher.match(l, m, ContentDescriptionDiff::content)
    var differing = 0
    for (match in pairing.matches) {
      if (match.legacy.description != match.migrated.description) differing++
    }
    val missing = pairing.unmatchedLegacy.size
    val unexpected = pairing.unmatchedMigrated.size
    val outcome =
      when {
        expect == Expect.EQUIVALENT && (differing > 0 || missing > 0 || unexpected > 0) -> "FALSE"
        expect == Expect.MUTANT && differing == 0 && missing == 0 && unexpected == 0 -> "MISSED"
        else -> "ok"
      }
    lines.append("CDX|  ").append(strategy).append(": pairs=").append(pairing.matches.size)
    lines.append(" differing=").append(differing).append(" missing=").append(missing)
    lines.append(" unexpected=").append(unexpected).append(" -> ").append(outcome).append('\n')
    if (outcome != "ok") {
      problems +=
        "$density $strategy $outcome: $name (differing $differing, missing $missing, " +
          "unexpected $unexpected)"
    }
  }

  /**
   * Records, from the diff's own report-only description findings, what a rule in which paired
   * descriptions decide would say (S3): a paired description that differs would be unmatched, and a
   * description without a partner only reported. Also checks that no description finding reaches
   * the findings that decide the verdict.
   */
  private fun evaluateDiff(name: String, expect: Expect, report: DiffReport, lines: StringBuilder) {
    var paired = 0
    var unpaired = 0
    for (finding in report.descriptions + report.probedDescriptions) {
      for (check in finding.checks) {
        if (check.verdict != Verdict.UNMATCHED) continue
        if (check.dimension == ContentDescriptionDiff.DESCRIPTION) paired++ else unpaired++
      }
    }
    var deciding = 0
    for (finding in report.findings + report.probedFindings) {
      if (
        finding.legacy is ContentDescriptionAspect || finding.migrated is ContentDescriptionAspect
      ) {
        deciding++
      }
    }
    val outcome =
      when {
        deciding > 0 -> "DECIDES"
        expect == Expect.EQUIVALENT && paired > 0 -> "FALSE"
        expect == Expect.EQUIVALENT && unpaired > 0 -> "ok (unpaired $unpaired)"
        expect == Expect.MUTANT && paired == 0 && unpaired > 0 -> "UNPAIRED-ONLY"
        expect == Expect.MUTANT && paired == 0 -> "MISSED"
        else -> "ok"
      }
    lines.append("CDX|  S3-paired: differing=").append(paired).append(" unpaired=").append(unpaired)
    lines.append(" -> ").append(outcome).append('\n')
    if (
      outcome == "DECIDES" ||
        outcome == "FALSE" ||
        outcome == "MISSED" ||
        outcome == "UNPAIRED-ONLY"
    ) {
      problems += "$density S3-paired $outcome: $name (differing $paired, unpaired $unpaired)"
    }
  }

  /**
   * Returns [descriptions] without those equal to the characters of a text that the same screen
   * draws where the description's node is: a screen reader speaks that text anyway.
   */
  private fun withoutOwnText(
    descriptions: List<ContentDescriptionAspect>,
    aspects: List<Aspect>,
  ): List<ContentDescriptionAspect> {
    val result = ArrayList<ContentDescriptionAspect>()
    for (description in descriptions) {
      var own = false
      for (aspect in aspects) {
        if (TextDiff.content(aspect) != description.description) continue
        if (aspect.bounds overlaps description.bounds) {
          own = true
          break
        }
      }
      if (!own) result += description
    }
    return result
  }

  private fun descriptions(aspects: List<Aspect>): List<ContentDescriptionAspect> =
    aspects.filterIsInstance<ContentDescriptionAspect>()

  private fun describe(aspect: ContentDescriptionAspect): String {
    val b = aspect.bounds
    return "\"${aspect.description}\" node=${aspect.nodeId.value} " +
      "[${b.left}, ${b.top}, ${b.right}, ${b.bottom}]"
  }

  private val density: String
    get() = "density=${activity.resources.displayMetrics.density}"

  // Scenes.

  private fun themed(context: Context): Context =
    ContextThemeWrapper(context, R.style.Theme_Material3_Light_NoActionBar)

  private fun imageView(context: Context, description: String?): ImageView =
    ImageView(context).apply {
      setImageResource(R.drawable.ic_star)
      contentDescription = description
      layoutParams = FrameLayout.LayoutParams(e2e.px(24), e2e.px(24))
    }

  private fun imageButton(context: Context, description: String?): ImageButton =
    ImageButton(context).apply {
      setImageResource(R.drawable.ic_star)
      contentDescription = description
      setOnClickListener {}
      layoutParams = FrameLayout.LayoutParams(e2e.px(48), e2e.px(48))
    }

  /** A 300 x 56 dp row: an optional 24 dp icon with [description], then a label. */
  private fun labeledRow(context: Context, description: String?, clickable: Boolean): LinearLayout =
    LinearLayout(context).apply {
      orientation = LinearLayout.HORIZONTAL
      gravity = Gravity.CENTER_VERTICAL
      if (clickable) setOnClickListener {}
      addView(imageView(context, description), LinearLayout.LayoutParams(e2e.px(24), e2e.px(24)))
      addView(TextView(context).apply { text = LABEL })
      layoutParams = FrameLayout.LayoutParams(e2e.px(300), e2e.px(56))
    }

  @Composable
  private fun LabeledRow(description: String?, modifier: Modifier) {
    Row(modifier.size(300.dp, 56.dp), verticalAlignment = Alignment.CenterVertically) {
      Icon(painterResource(R.drawable.ic_star), description, Modifier.size(24.dp))
      Text(LABEL)
    }
  }

  @Composable
  private fun TopBar(navigation: String?) {
    MaterialTheme {
      TopAppBar(
        title = { Text("Title") },
        navigationIcon = {
          IconButton(onClick = {}) { Icon(painterResource(R.drawable.ic_star), navigation) }
        },
      )
    }
  }

  private fun deleteRow(context: Context, title: String, delete: String?): LinearLayout =
    LinearLayout(context).apply {
      orientation = LinearLayout.HORIZONTAL
      gravity = Gravity.CENTER_VERTICAL
      addView(
        TextView(context).apply { text = title },
        LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
      )
      addView(imageButton(context, delete), LinearLayout.LayoutParams(e2e.px(48), e2e.px(48)))
    }

  private fun rows(context: Context, titles: List<String>, delete: String?): LinearLayout =
    LinearLayout(context).apply {
      orientation = LinearLayout.VERTICAL
      for (title in titles) {
        addView(
          deleteRow(context, title, delete),
          LinearLayout.LayoutParams(e2e.px(300), e2e.px(56)),
        )
      }
      layoutParams = FrameLayout.LayoutParams(e2e.px(300), WRAP_CONTENT)
    }

  @Composable
  private fun DeleteRow(title: String, delete: String?) {
    Row(Modifier.size(300.dp, 56.dp), verticalAlignment = Alignment.CenterVertically) {
      Text(title, Modifier.weight(1f))
      IconButton(onClick = {}) { Icon(painterResource(R.drawable.ic_star), delete) }
    }
  }

  private fun recyclerOfRows(context: Context, titles: List<String>): RecyclerView =
    RecyclerView(context).apply {
      layoutManager = LinearLayoutManager(context)
      layoutParams = FrameLayout.LayoutParams(e2e.px(300), e2e.px(titles.size * 56))
      adapter =
        object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
          override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            object :
              RecyclerView.ViewHolder(
                deleteRow(parent.context, "", DELETE).apply {
                  layoutParams = RecyclerView.LayoutParams(MATCH_PARENT, e2e.px(56))
                }
              ) {}

          override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            ((holder.itemView as ViewGroup).getChildAt(0) as TextView).text = titles[position]
          }

          override fun getItemCount() = titles.size
        }
    }

  companion object {
    private const val STAR = "Star"
    private const val LABEL = "Wi-Fi"
    private const val DELETE = "Delete"
    private const val NAVIGATE_UP = "Navigate up"
    private const val ROW_DESCRIPTION = "Wi-Fi, connected"
    private val ROWS = listOf("Alpha", "Bravo", "Charlie")
    private val output = StringBuilder()
    private val problems = ArrayList<String>()

    @JvmStatic
    @AfterClass
    fun writeOutput() {
      val summary = StringBuilder()
      summary.append("CDX|=== SUMMARY: problems ").append(problems.size).append('\n')
      for (problem in problems) summary.append("CDX|  ").append(problem).append('\n')
      print(summary)
      output.append(summary)
      val dir = System.getenv("TEST_UNDECLARED_OUTPUTS_DIR") ?: return
      File(dir, "content_description_experiment.txt").writeText(output.toString())
    }
  }
}
