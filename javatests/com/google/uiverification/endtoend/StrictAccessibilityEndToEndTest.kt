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
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Button as ComposeButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.capture.CaptureExtras
import com.google.uiverification.diff.AccessibilityDiff
import com.google.uiverification.diff.Category
import com.google.uiverification.diff.Diff
import com.google.uiverification.diff.DiffConfig
import com.google.uiverification.diff.DiffReport
import com.google.uiverification.diff.Finding
import com.google.uiverification.diff.Verdict
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * End-to-end tests of strict accessibility mode (`DiffConfig(accessibility = Mode.STRICT)`,
 * `docs/accessibility.md` and `docs/diff.md`, "Accessibility"): equivalent View and Compose idioms
 * match on focus stops, roles, labels, and states, while mutants that drop labels, roles, or stops
 * are `UNMATCHED` and touch-target shrinkages stay report-only notes.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StrictAccessibilityEndToEndTest {

  private lateinit var activity: ComponentActivity
  private lateinit var e2e: EndToEnd
  private val strictConfig = DiffConfig(accessibility = DiffConfig.Mode.STRICT)

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    e2e = EndToEnd(activity, extras = CaptureExtras(accessibility = true))
  }

  @Test
  fun tilVsTextField() {
    val result =
      e2e.diff(
        legacy = { ctx ->
          val themed = ContextThemeWrapper(ctx, R.style.Theme_Material3_Light_NoActionBar)
          val til =
            TextInputLayout(themed).apply {
              layoutParams =
                FrameLayout.LayoutParams(e2e.px(280), FrameLayout.LayoutParams.WRAP_CONTENT)
              hint = "Username"
              isErrorEnabled = true
              errorIconDrawable = null
              error = "Invalid username"
            }
          val et =
            TextInputEditText(themed).apply {
              layoutParams =
                LinearLayout.LayoutParams(
                  LinearLayout.LayoutParams.MATCH_PARENT,
                  LinearLayout.LayoutParams.WRAP_CONTENT,
                )
            }
          til.addView(et)
          til
        },
        migrated = {
          TextField(
            state = rememberTextFieldState(),
            modifier = Modifier.size(280.dp, 80.dp),
            label = { Text("Username") },
            isError = true,
            supportingText = {
              Text(
                "Invalid username",
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
              )
            },
          )
        },
        config = strictConfig,
      )

    val findings = result.report.accessibility
    assertThat(findings).isNotEmpty()
    assertThat(findings.all { it.verdict == Verdict.MATCHED }).isTrue()
  }

  @Test
  fun bottomNavigationVsNavigationBar() {
    val result =
      e2e.diff(
        legacy = { ctx ->
          val themed = ContextThemeWrapper(ctx, R.style.Theme_Material3_Light_NoActionBar)
          BottomNavigationView(themed).apply {
            menu.add(0, 1, 0, "Home").setIcon(android.R.drawable.ic_menu_compass)
          }
        },
        migrated = {
          NavigationBar {
            NavigationBarItem(
              selected = true,
              onClick = {},
              icon = { Text("Icon") },
              label = { Text("Home") },
            )
          }
        },
        config = strictConfig,
      )

    assertThat(result.report.verdict(Category.ACCESSIBILITY)).isEqualTo(Verdict.MATCHED)
  }

  @Test
  fun imageButtonVsIconButton() {
    val result =
      e2e.diff(
        legacy = { ctx ->
          ImageButton(ctx).apply {
            contentDescription = "Back"
            isClickable = true
          }
        },
        migrated = {
          IconButton(onClick = {}, modifier = Modifier.semantics { contentDescription = "Back" }) {
            Box(Modifier.size(24.dp))
          }
        },
        config = strictConfig,
      )

    assertThat(result.report.verdict(Category.ACCESSIBILITY)).isEqualTo(Verdict.MATCHED)
  }

  @Test
  fun settingsRowVsRowToggleable() {
    val result =
      e2e.diff(
        legacy = { ctx ->
          LinearLayout(ctx).apply {
            isClickable = true
            addView(TextView(ctx).apply { text = "Notifications" })
            addView(
              CheckBox(ctx).apply {
                isClickable = false
                isFocusable = false
                isChecked = true
              }
            )
          }
        },
        migrated = {
          Row(Modifier.toggleable(value = true, role = Role.Checkbox, onValueChange = {})) {
            Text("Notifications")
          }
        },
        config = strictConfig,
      )

    assertThat(result.report.verdict(Category.ACCESSIBILITY)).isEqualTo(Verdict.MATCHED)
  }

  /**
   * A speaking Compose leaf that no Compose node merges is screen-reader focusable, so it is a stop
   * of its own even inside a clickable View, like a header `TextView` outside the clickable View.
   */
  @Test
  fun composeHeaderInsideClickableViewVsHeaderOutside() {
    val report =
      diffViews(
        legacy = { ctx -> searchContainer(ctx, headerInside = false, composeHeader = false) },
        migrated = { ctx -> searchContainer(ctx, headerInside = true, composeHeader = true) },
      )

    assertThat(report.verdict(Category.ACCESSIBILITY)).isEqualTo(Verdict.MATCHED)
    assertThat(report.accessibility).hasSize(2)
  }

  /** Mutant: the legacy header is a `TextView` inside the clickable View, spoken as part of it. */
  @Test
  fun mutantViewHeaderInsideClickableView() {
    val report =
      diffViews(
        legacy = { ctx -> searchContainer(ctx, headerInside = true, composeHeader = false) },
        migrated = { ctx -> searchContainer(ctx, headerInside = true, composeHeader = true) },
      )

    assertThat(report.verdict(Category.ACCESSIBILITY)).isEqualTo(Verdict.UNMATCHED)
  }

  /** A clickable row with a title of its own click, on both toolkits: two stops each. */
  @Test
  fun rowWithClickableTitle() {
    val result =
      e2e.diff(
        legacy = { ctx -> rowWithTitle(ctx) },
        migrated = {
          Row(Modifier.clickable {}) {
            Text("Camp spots", Modifier.semantics { onClick { true } })
            Text("3 notes")
          }
        },
        config = strictConfig,
      )

    assertThat(result.report.verdict(Category.ACCESSIBILITY)).isEqualTo(Verdict.MATCHED)
    assertThat(result.report.accessibility).hasSize(2)
  }

  /** Mutant: the migrated title has no click of its own, so it is spoken as part of the row. */
  @Test
  fun mutantTitleWithoutItsOwnClick() {
    val result =
      e2e.diff(
        legacy = { ctx -> rowWithTitle(ctx) },
        migrated = {
          Row(Modifier.clickable {}) {
            Text("Camp spots")
            Text("3 notes")
          }
        },
        config = strictConfig,
      )

    assertThat(result.report.verdict(Category.ACCESSIBILITY)).isEqualTo(Verdict.UNMATCHED)
  }

  /** The icon and the text of a Material 3 `Button` stay inside the button's one stop. */
  @Test
  fun buttonVsMaterialButtonWithIconAndText() {
    val result =
      e2e.diff(
        legacy = { ctx ->
          Button(ctx).apply {
            isAllCaps = false
            text = "Submit"
          }
        },
        migrated = {
          ComposeButton(onClick = {}) {
            Icon(ColorPainter(Color.Black), contentDescription = null, Modifier.size(18.dp))
            Text("Submit")
          }
        },
        config = strictConfig,
      )

    assertThat(result.report.verdict(Category.ACCESSIBILITY)).isEqualTo(Verdict.MATCHED)
    assertThat(result.report.accessibility).hasSize(1)
  }

  /**
   * Rows 48 dp tall take taps on 48 dp on both toolkits. Compose rows 24 dp tall stacked 0.5 dp
   * apart grow to 48 dp, but each takes taps only up to halfway to its neighbors, so the touch
   * target of a middle row shrinks to 24.5 dp: a report-only note.
   */
  @Test
  fun stackedRowsTouchTargets() {
    val rows = listOf("Cat", "Dog", "Other")
    val legacy = { ctx: Context ->
      LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        for (row in rows) {
          addView(
            TextView(ctx).apply {
              text = row
              minHeight = e2e.px(48)
              setOnClickListener {}
            },
            LinearLayout.LayoutParams(e2e.px(200), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
              bottomMargin = e2e.px(1) / 2
            },
          )
        }
      }
    }
    for (height in listOf(48, 24)) {
      val result =
        e2e.diff(
          legacy = legacy,
          migrated = {
            Column(verticalArrangement = Arrangement.spacedBy(0.5.dp)) {
              for (row in rows) {
                Text(row, Modifier.size(200.dp, height.dp).clickable {})
              }
            }
          },
          config = strictConfig,
        )

      val notes =
        result.report.accessibilityReportOnly.filter { finding ->
          finding.checks.any { it.dimension == AccessibilityDiff.TOUCH_TARGET }
        }
      // The first row is also cut by the top of the host, which Compose taps never cross.
      val migrated = notes.map { it.checks.single().migrated }
      if (height == 48) {
        assertThat(migrated).isEmpty()
      } else {
        assertThat(migrated).containsExactly("48.5px", "49.0px", "72.5px")
      }
    }
  }

  /**
   * A header button and the background of every swipeable row carry one description. A View list
   * swiped like `ItemTouchHelper` draws that background only while a row is swiped, so at rest the
   * button alone has it; a Compose `SwipeToDismissBox` composes the background of every row and
   * draws the clickable row over it, so its provider describes no background and TalkBack reads the
   * same stops on both screens: the button and the rows. (The tap target of the description stays
   * the button on both toolkits:
   * `TargetResolverTest.resolvesAmongCoveredMatches_theOneAFingerCanTouch_onBothToolkits`.)
   */
  @Test
  fun swipeBackgroundsCoveredByTheirRows_areNoStops() {
    val result =
      e2e.diff(
        legacy = { ctx -> historyList(ctx) },
        migrated = { HistoryList() },
        config = strictConfig,
      )

    assertThat(result.report.verdict(Category.ACCESSIBILITY)).isEqualTo(Verdict.MATCHED)
    assertThat(result.report.accessibility).hasSize(1 + HISTORY_ROWS.size)
  }

  /**
   * Mutant: the rows cover the left half of the backgrounds only, so the background icons at the
   * end show and are stops.
   */
  @Test
  fun mutantSwipeBackgroundsShowing() {
    val result =
      e2e.diff(
        legacy = { ctx -> historyList(ctx) },
        migrated = { HistoryList(rowWidthFraction = 0.5f) },
        config = strictConfig,
      )

    assertThat(result.report.verdict(Category.ACCESSIBILITY)).isEqualTo(Verdict.UNMATCHED)
    val unexpected =
      result.report.accessibility.filter { f ->
        f.checks.any { it.dimension == Finding.UNEXPECTED }
      }
    assertThat(unexpected).hasSize(HISTORY_ROWS.size)
  }

  /** Mutant: a visible extra button beside the header button is an extra stop. */
  @Test
  fun mutantExtraVisibleButton() {
    val result =
      e2e.diff(
        legacy = { ctx -> historyList(ctx) },
        migrated = { HistoryList(extraButton = true) },
        config = strictConfig,
      )

    assertThat(result.report.verdict(Category.ACCESSIBILITY)).isEqualTo(Verdict.UNMATCHED)
  }

  /**
   * A text that a later text covers inside a merging row is not among the row's children that the
   * provider describes, so TalkBack does not speak it in the row's sentence: the row speaks what a
   * View row with the front text alone speaks.
   */
  @Test
  fun coveredTextInsideAMergingRow_isNotSpoken() {
    val result =
      e2e.diff(
        legacy = { ctx -> clickableRow(ctx, "Front") },
        migrated = { RowWithCoveredText() },
        config = strictConfig,
      )

    assertThat(result.report.verdict(Category.ACCESSIBILITY)).isEqualTo(Verdict.MATCHED)
    assertThat(result.report.accessibility).hasSize(1)
  }

  /** Mutant: the legacy row also speaks the text that the migrated row covers. */
  @Test
  fun mutantCoveredTextSpokenOnLegacy() {
    val result =
      e2e.diff(
        legacy = { ctx -> clickableRow(ctx, "Behind", "Front") },
        migrated = { RowWithCoveredText() },
        config = strictConfig,
      )

    assertThat(result.report.verdict(Category.ACCESSIBILITY)).isEqualTo(Verdict.UNMATCHED)
    val finding =
      result.report.accessibility.find { f ->
        f.checks.any { it.dimension == AccessibilityDiff.LABEL }
      }
    assertThat(finding).isNotNull()
  }

  @Test
  fun mutantDroppedIconDescription() {
    val result =
      e2e.diff(
        legacy = { ctx ->
          ImageButton(ctx).apply {
            contentDescription = "Back"
            isClickable = true
            layoutParams = FrameLayout.LayoutParams(e2e.px(48), e2e.px(48))
          }
        },
        migrated = {
          IconButton(
            onClick = {},
            modifier = Modifier.size(48.dp).semantics { contentDescription = "" },
          ) {
            Box(Modifier.size(24.dp))
          }
        },
        config = strictConfig,
      )

    assertThat(result.report.verdict(Category.ACCESSIBILITY)).isEqualTo(Verdict.UNMATCHED)
    val finding =
      result.report.accessibility.find { f ->
        f.checks.any { it.dimension == AccessibilityDiff.LABEL }
      }
    assertThat(finding).isNotNull()
  }

  @Test
  fun mutantButtonToClickableBox() {
    val result =
      e2e.diff(
        legacy = { ctx ->
          ImageButton(ctx).apply {
            contentDescription = "Back"
            isClickable = true
          }
        },
        migrated = {
          Box(Modifier.size(48.dp).clickable {}.semantics { contentDescription = "Back" })
        },
        config = strictConfig,
      )

    assertThat(result.report.verdict).isEqualTo(Verdict.UNMATCHED)
    val check =
      result.report.accessibility.single().checks.find { it.dimension == AccessibilityDiff.ROLE }
    assertThat(check?.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(check?.legacy).isEqualTo("Button")
    assertThat(check?.migrated).isEqualTo("none")
  }

  @Test
  fun mutantClearAndSetSemanticsOnLink() {
    val result =
      e2e.diff(
        legacy = { ctx -> TextView(ctx).apply { text = "Notifications" } },
        migrated = { Box(Modifier.clearAndSetSemantics {}) { Text("Notifications") } },
        config = strictConfig,
      )

    assertThat(result.report.verdict).isEqualTo(Verdict.UNMATCHED)
    val missingCheck =
      result.report.accessibility.single().checks.find { it.dimension == Finding.MISSING }
    assertThat(missingCheck).isNotNull()
  }

  @Test
  fun mutantHeadingAdded() {
    val result =
      e2e.diff(
        legacy = { ctx -> TextView(ctx).apply { text = "Notifications" } },
        migrated = { Text("Notifications", Modifier.semantics { heading() }) },
        config = strictConfig,
      )

    assertThat(result.report.verdict).isEqualTo(Verdict.UNMATCHED)
    val check =
      result.report.accessibility.single().checks.find { it.dimension == AccessibilityDiff.HEADING }
    assertThat(check?.verdict).isEqualTo(Verdict.UNMATCHED)
  }

  private fun historyList(ctx: Context): View =
    LinearLayout(ctx).apply {
      orientation = LinearLayout.VERTICAL
      addView(
        ImageButton(ctx).apply {
          contentDescription = CLEAR_HISTORY
          setOnClickListener {}
        },
        LinearLayout.LayoutParams(e2e.px(48), e2e.px(48)),
      )
      for (row in HISTORY_ROWS) {
        addView(
          TextView(ctx).apply {
            text = row
            setBackgroundColor(AndroidColor.WHITE)
            setOnClickListener {}
          },
          LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, e2e.px(48)),
        )
      }
    }

  @Composable
  private fun HistoryList(rowWidthFraction: Float = 1f, extraButton: Boolean = false) {
    Column {
      Row {
        IconButton(onClick = {}) { Icon(ColorPainter(Color.Black), CLEAR_HISTORY) }
        if (extraButton) {
          IconButton(onClick = {}) { Icon(ColorPainter(Color.Black), "Share") }
        }
      }
      for (row in HISTORY_ROWS) {
        SwipeToDismissBox(
          state = rememberSwipeToDismissBoxState(),
          modifier = Modifier.fillMaxWidth(),
          backgroundContent = {
            Box(Modifier.fillMaxSize().background(Color.Red)) {
              Icon(
                ColorPainter(Color.White),
                CLEAR_HISTORY,
                Modifier.align(Alignment.CenterEnd).size(24.dp),
              )
            }
          },
        ) {
          Box(
            Modifier.fillMaxWidth(rowWidthFraction)
              .height(48.dp)
              .background(Color.White)
              .clickable {}
          ) {
            Text(row)
          }
        }
      }
    }
  }

  private fun clickableRow(ctx: Context, vararg texts: String): View =
    LinearLayout(ctx).apply {
      setOnClickListener {}
      for (t in texts) addView(TextView(ctx).apply { text = t })
    }

  @Composable
  private fun RowWithCoveredText() {
    Row(Modifier.clickable {}) {
      Box {
        Text("Behind", Modifier.size(80.dp, 24.dp))
        Text("Front", Modifier.size(80.dp, 24.dp).background(Color.White))
      }
    }
  }

  /** Diffs two View screens in strict accessibility mode. */
  private fun diffViews(legacy: (Context) -> View, migrated: (Context) -> View): DiffReport {
    val legacyScreen = e2e.showView(legacy)
    val migratedScreen = e2e.showView(migrated)
    return Diff.diff(legacyScreen.capture, migratedScreen.capture, config = strictConfig)
  }

  private fun searchContainer(ctx: Context, headerInside: Boolean, composeHeader: Boolean): View {
    val header =
      if (composeHeader) {
        ComposeView(ctx).apply { setContent { Text("Namespaces") } }
      } else {
        TextView(ctx).apply { text = "Namespaces" }
      }
    val container =
      LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setOnClickListener {}
        addView(TextView(ctx).apply { text = "Recent searches" })
        if (headerInside) addView(header)
      }
    return LinearLayout(ctx).apply {
      orientation = LinearLayout.VERTICAL
      addView(container)
      if (!headerInside) addView(header)
    }
  }

  private fun rowWithTitle(ctx: Context): View =
    LinearLayout(ctx).apply {
      setOnClickListener {}
      addView(
        TextView(ctx).apply {
          text = "Camp spots"
          setOnClickListener {}
        }
      )
      addView(TextView(ctx).apply { text = "3 notes" })
    }

  private companion object {
    const val CLEAR_HISTORY = "Clear reading history"
    val HISTORY_ROWS = listOf("Apple", "Banana", "Cherry")
  }
}
