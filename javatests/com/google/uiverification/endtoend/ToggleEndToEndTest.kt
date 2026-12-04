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
import android.content.res.ColorStateList
import android.graphics.Color as AndroidColor
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.CheckBox
import android.widget.CompoundButton
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.AffordanceAspect
import com.google.uiverification.diff.Finding
import com.google.uiverification.diff.ToggleDiff
import com.google.uiverification.diff.Verdict
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Runs toggles with a label through the whole oracle (see [EndToEnd]).
 *
 * The legacy screen is a platform `CheckBox`, `RadioButton`, or `Switch` with a text, 200 dp x 48
 * dp. The migrated screen is the usual Compose counterpart: a row of that size that is `toggleable`
 * or `selectable` with the toggle's role, holding a Material 3 toggle without a callback and a
 * text. Both draw the same red label, and the toggle is one affordance on the whole row, with its
 * state. What the toggle glyph looks like is out of scope (overview.md, Verification Scope): the
 * glyphs are black or Material colors, never red, so the ink check covers the label only.
 *
 * The affordance-only mutants change the affordance (its state, whether it is enabled, whether the
 * row can be toggled, or where the click is), which is not drawn in red: each checks that its red
 * ink stays the same ([EndToEnd.InkChange.Same]), so that the label does not differ; a removed row
 * also removes its label's ink ([EndToEnd.InkChange.Shorter]). The toggle state decides the verdict
 * (docs/diff.md, "Toggle state"): a flipped state, and a radio selection moved to another row, make
 * the screen `UNMATCHED` on `toggle state`. The other affordance findings are report-only
 * (docs/limitation.md, "Affordances do not decide the verdict"), so the other mutants are still
 * matched, and the test checks that the report-only finding shows the difference. A legacy toggle
 * the migrated screen does not expose is missing, or unverified where the migrated screen draws and
 * takes a click at its place.
 *
 * A selected radio button is the one difference between equivalent screens: Compose does not report
 * a click on it, and the View does, so the report-only affordances are unmatched on their actions.
 * A row that is `toggleable` with the radio button role reports the click, and matches.
 *
 * A row whose radio button alone is clickable also matches the `RadioButton`, which is clickable on
 * its whole row: the diff checks only that the two regions overlap. A settings row whose View
 * `CheckBox` is the checkable and whose Compose row is checkable as a whole pairs the two by their
 * position, so that a flipped state is found there too.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
open class ToggleEndToEndTest {

  private lateinit var activity: ComponentActivity
  private lateinit var e2e: EndToEnd

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    e2e = EndToEnd(activity)
  }

  @Test
  fun checkBox_matchesInBothStates() {
    for (checked in listOf(false, true)) {
      e2e.assertMatched(
        legacy = { context -> toggle(CheckBox(context), checked) },
        migrated = { CheckboxRow(checked) },
        also = { result -> assertChecked(result, checked) },
      )
    }
  }

  @Test
  fun switch_matchesInBothStates() {
    for (checked in listOf(false, true)) {
      e2e.assertMatched(
        legacy = { context -> toggle(Switch(context), checked) },
        migrated = { SwitchRow(checked) },
        also = { result -> assertChecked(result, checked) },
      )
    }
  }

  @Test
  fun radioButton_matchesWhenNotSelected() {
    e2e.assertMatched(
      legacy = { context -> toggle(RadioButton(context), checked = false) },
      migrated = { RadioRow(selected = false) },
      also = { result -> assertChecked(result, false) },
    )
  }

  /**
   * A `selectable` row reports no click once it is selected, while a checked `RadioButton` still
   * reports one: the accessibility contracts differ, and so do the report-only affordances.
   */
  @Test
  fun selectedRadioButton_isReportedOnTheActions() {
    e2e.assertAffordanceUnmatched(
      legacy = { context -> toggle(RadioButton(context), checked = true) },
      migrated = { RadioRow(selected = true) },
      dimensions = setOf("actions"),
      ink = EndToEnd.InkChange.Same,
    )
  }

  @Test
  fun selectedRadioButton_matchesAToggleableRow() {
    e2e.assertMatched(
      legacy = { context -> toggle(RadioButton(context), checked = true) },
      migrated = {
        ToggleRow(Modifier.toggleable(true, role = Role.RadioButton) {}) { RadioAndLabel(true) }
      },
      also = { result -> assertChecked(result, true) },
    )
  }

  /**
   * A `RadioButton` takes clicks on its whole row, while a Compose row whose radio button alone has
   * a callback takes them on the radio button only. The regions differ but overlap, so the
   * affordances match: the diff checks only the overlap (docs/diff.md, "Affordances").
   */
  @Test
  fun radioButtonClickableOnlyOnItself_matchesARowClickableOnTheWholeRow() {
    e2e.assertMatched(
      legacy = { context -> toggle(RadioButton(context), checked = false) },
      migrated = { ToggleRow(Modifier) { ClickableRadioAndLabel() } },
      also = { result ->
        assertChecked(result, false)
        val bounds = affordances(result).map { it.bounds }
        assertWithMessage(result.summary).that(bounds[1]).isNotEqualTo(bounds[0])
      },
    )
  }

  @Test
  fun disabledCheckBox_matches() {
    e2e.assertMatched(
      legacy = { context -> toggle(CheckBox(context), checked = true).apply { isEnabled = false } },
      migrated = { CheckboxRow(checked = true, enabled = false) },
      also = { result ->
        val captured = affordances(result)
        assertWithMessage(result.summary).that(captured).hasSize(2)
        for (affordance in captured) {
          assertWithMessage(result.summary).that(affordance.enabled).isFalse()
        }
      },
    )
  }

  /**
   * A View settings row with a click listener and a child `CheckBox` exposes the small `CheckBox`
   * as its checkable, and the Compose row is checkable as a whole: the toggle states are paired by
   * position and compared. The report-only affordances differ as docs/limitation.md says: the rows
   * are paired by their click, and the `CheckBox` is missing.
   */
  @Test
  fun settingsRow_matchesInBothStates() {
    for (checked in listOf(false, true)) {
      e2e.assertMatched(
        legacy = { context -> settingsRow(context, checked) },
        migrated = { SettingsRow(checked) },
        reportOnly = setOf("missing"),
        also = { result ->
          val states = affordances(result).map { it.checked }
          assertWithMessage(result.summary).that(states).containsExactly(null, checked, checked)
        },
      )
    }
  }

  /**
   * The selected row reports no click in Compose (see
   * [selectedRadioButton_isReportedOnTheActions]).
   */
  @Test
  fun radioGroup_matches() {
    e2e.assertMatched(
      legacy = { context -> radioGroup(context, selected = 1) },
      migrated = { Column { for (i in 0 until 3) RadioRow(selected = i == 1) } },
      reportOnly = setOf("actions"),
      also = { result ->
        val values = affordances(result).map { it.checked }
        assertWithMessage(result.summary)
          .that(values)
          .containsExactly(false, true, false, false, true, false)
          .inOrder()
      },
    )
  }

  /**
   * A transparent clickable overlay above a toggle (a scrim, a dismiss layer) makes Compose's
   * accessibility provider leave the toggle out, while a View under an overlay keeps its info. The
   * capture reads the covered node from its semantics, so the toggle is paired and compared as on
   * the View screen (docs/affordance_capture.md, "Limits").
   */
  @Test
  fun checkBoxUnderAClickableOverlay_matches() {
    for (checked in listOf(false, true)) {
      val result =
        e2e.diff(
          legacy = { context -> toggle(CheckBox(context), checked) },
          migrated = { UnderClickableOverlay { CheckboxRow(checked) } },
        )
      assertWithMessage("${result.summary}\nthe screens must draw the same ink")
        .that(result.migrated.ink?.isNear(result.legacy.ink))
        .isTrue()
      assertWithMessage(result.summary).that(result.report.verdict).isEqualTo(Verdict.MATCHED)
      val toggles = result.report.findings.filter { it.legacy is AffordanceAspect }
      assertWithMessage(result.summary).that(toggles).hasSize(1)
      assertWithMessage(result.summary)
        .that(toggles.single().checks.single().dimension)
        .isEqualTo(ToggleDiff.TOGGLE_STATE)
      assertWithMessage(result.summary)
        .that(toggles.single().migrated?.let { (it as AffordanceAspect).checked })
        .isEqualTo(checked)
    }
  }

  // Mutants.

  @Test
  fun flippedState_isUnmatchedOnTheToggleState() {
    e2e.assertUnmatched(
      legacy = { context -> toggle(CheckBox(context), checked = true) },
      migrated = { CheckboxRow(checked = false) },
      dimensions = setOf(ToggleDiff.TOGGLE_STATE),
      ink = EndToEnd.InkChange.Same,
      only = true,
    )
  }

  @Test
  fun flippedStateUnderAClickableOverlay_isUnmatchedOnTheToggleState() {
    e2e.assertUnmatched(
      legacy = { context -> toggle(CheckBox(context), checked = true) },
      migrated = { UnderClickableOverlay { CheckboxRow(checked = false) } },
      dimensions = setOf(ToggleDiff.TOGGLE_STATE),
      ink = EndToEnd.InkChange.Same,
      only = true,
    )
  }

  @Test
  fun flippedStateOfASettingsRow_isUnmatchedOnTheToggleState() {
    e2e.assertUnmatched(
      legacy = { context -> settingsRow(context, checked = true) },
      migrated = { SettingsRow(checked = false) },
      dimensions = setOf(ToggleDiff.TOGGLE_STATE),
      ink = EndToEnd.InkChange.Same,
      only = true,
    )
  }

  /**
   * The selection moved from the second row (index 1) to the third, last row (index 2): two rows
   * differ in their state.
   */
  @Test
  fun movedRadioSelection_isUnmatchedOnTheToggleState() {
    val legacySelected = 1
    val migratedSelected = 2
    e2e.assertUnmatched(
      legacy = { context -> radioGroup(context, selected = legacySelected) },
      migrated = {
        Column {
          for (i in 0 until 3) {
            RadioRow(selected = i == migratedSelected)
          }
        }
      },
      dimensions = setOf(ToggleDiff.TOGGLE_STATE),
      ink = EndToEnd.InkChange.Same,
      only = true,
      also = { result ->
        val verdicts = result.report.findings.filter { it.legacy is AffordanceAspect }
        assertWithMessage(result.summary)
          .that(verdicts.map { it.verdict })
          .containsExactly(Verdict.MATCHED, Verdict.UNMATCHED, Verdict.UNMATCHED)
          .inOrder()
      },
    )
  }

  @Test
  fun disabledRow_isUnmatchedOnTheEnabledState() {
    e2e.assertUnmatched(
      legacy = { context -> toggle(CheckBox(context), checked = true) },
      migrated = { CheckboxRow(checked = true, enabled = false) },
      dimensions = setOf("enabled"),
      ink = EndToEnd.InkChange.Same,
      only = true,
    )
  }

  /**
   * Without `toggleable`, no node of the row reports an action or a state (a checkbox without a
   * callback does not): the legacy toggle is missing, and nothing takes a click at its place that
   * could hide its state (docs/diff.md, "Toggle state").
   */
  @Test
  fun rowThatCannotBeToggled_isUnmatchedAsMissing() {
    e2e.assertUnmatched(
      legacy = { context -> toggle(CheckBox(context), checked = true) },
      migrated = { ToggleRow(Modifier) { CheckboxAndLabel(true) } },
      dimensions = setOf(Finding.MISSING),
      ink = EndToEnd.InkChange.Same,
      only = true,
    )
  }

  /**
   * A `Row(clickable)` holding a `Checkbox(onCheckedChange = null)` draws the glyph and takes the
   * click where the legacy `CheckBox` is, but exposes no state: the toggle is unmatched as a state
   * not exposed, not as missing. The report-only affordances list the `CheckBox` as missing. The
   * fix is `Modifier.toggleable` on the row.
   */
  @Test
  fun rowThatHidesItsState_isUnmatched() {
    val result =
      e2e.diff(
        legacy = { context -> settingsRow(context, checked = true) },
        migrated = {
          ToggleRow(Modifier.clickable {}) {
            BasicText(LABEL, Modifier.weight(1f), style = RED)
            Checkbox(true, null)
          }
        },
      )
    e2e.assertInk(result.summary, EndToEnd.InkChange.Same, result.legacy.ink, result.migrated.ink)
    assertWithMessage(result.summary).that(result.report.verdict).isEqualTo(Verdict.UNMATCHED)
    assertWithMessage(result.summary)
      .that(result.dimensions(Verdict.UNMATCHED))
      .containsExactly(ToggleDiff.STATE_NOT_EXPOSED)
    assertWithMessage(result.summary)
      .that(result.affordanceDimensions(Verdict.UNMATCHED))
      .containsExactly(Finding.MISSING)
  }

  /** A toggle row removed from a list of three: the third legacy toggle is missing. */
  @Test
  fun removedToggleRow_isUnmatchedAsMissing() {
    e2e.assertUnmatched(
      legacy = { context ->
        LinearLayout(context).apply {
          orientation = LinearLayout.VERTICAL
          for (checked in listOf(true, false, true)) addView(toggle(CheckBox(context), checked))
        }
      },
      migrated = {
        Column {
          CheckboxRow(true)
          CheckboxRow(false)
        }
      },
      dimensions = setOf(Finding.MISSING),
      ink = EndToEnd.InkChange.Shorter,
      only = true,
      also = { result ->
        val toggles = result.report.findings.filter { it.legacy is AffordanceAspect }
        assertWithMessage(result.summary)
          .that(toggles.map { it.verdict })
          .containsExactly(Verdict.MATCHED, Verdict.MATCHED, Verdict.UNMATCHED)
          .inOrder()
      },
    )
  }

  /**
   * Toggles below the fold are not captured on either side: a `ScrollView` lays out all ten rows
   * and a `LazyColumn` composes only the visible ones, and both captures skip what the viewport
   * cuts (docs/visibility_capture.md). With 120 dp of viewport, two rows and the top of a third are
   * visible, so three checkables are compared, and the seven below make no finding.
   */
  @Test
  fun togglesBelowTheFold_areNotCaptured() {
    for ((heightDp, visible) in listOf(ROW_HEIGHT_DP to 1, 120 to 3)) {
      e2e.assertMatched(
        legacy = { context ->
          ScrollView(context).apply {
            layoutParams = FrameLayout.LayoutParams(e2e.px(ROW_WIDTH_DP), e2e.px(heightDp))
            addView(
              LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                for (i in 0 until 10) addView(toggle(CheckBox(context), checked = i % 2 == 0))
              }
            )
          }
        },
        migrated = {
          LazyColumn(Modifier.size(ROW_WIDTH_DP.dp, heightDp.dp)) {
            items(10) { i -> CheckboxRow(checked = i % 2 == 0) }
          }
        },
        also = { result ->
          val legacy = result.legacy.capture.aspects.filterIsInstance<AffordanceAspect>()
          val migrated = result.migrated.capture.aspects.filterIsInstance<AffordanceAspect>()
          assertWithMessage(result.summary)
            .that(legacy.count { it.checked != null })
            .isEqualTo(visible)
          assertWithMessage(result.summary)
            .that(migrated.count { it.checked != null })
            .isEqualTo(visible)
          val toggles = result.report.findings.filter { it.legacy is AffordanceAspect }
          assertWithMessage(result.summary).that(toggles).hasSize(visible)
        },
      )
    }
  }

  /**
   * The click is on a radio button below the row, apart from the legacy row: the action is on
   * another element, so the report-only affordances are unmatched on their bounds. Nothing about it
   * is drawn in red, so the red ink stays the same, as for the other affordance mutants.
   */
  @Test
  fun clickApartFromTheRow_isReportedOnTheBounds() {
    e2e.assertAffordanceUnmatched(
      legacy = { context -> toggle(RadioButton(context), checked = false) },
      migrated = {
        Column {
          ToggleRow(Modifier) { RadioAndLabel(false) }
          RadioButton(false, onClick = {}, Modifier.padding(top = ROW_HEIGHT_DP.dp))
        }
      },
      dimensions = setOf("bounds"),
      ink = EndToEnd.InkChange.Same,
    )
  }

  private fun assertChecked(result: EndToEnd.Result, checked: Boolean) {
    val values = affordances(result).map { it.checked }
    assertWithMessage(result.summary).that(values).containsExactly(checked, checked)
  }

  private fun affordances(result: EndToEnd.Result): List<AffordanceAspect> =
    result.legacy.capture.aspects.filterIsInstance<AffordanceAspect>() +
      result.migrated.capture.aspects.filterIsInstance<AffordanceAspect>()

  /** A red 16 sp label without font padding, a black glyph, 200 dp x 48 dp. */
  private fun toggle(button: CompoundButton, checked: Boolean): View = button.apply {
    text = LABEL
    isChecked = checked
    setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
    setTextColor(AndroidColor.RED)
    includeFontPadding = false
    buttonTintList = ColorStateList.valueOf(AndroidColor.BLACK)
    layoutParams = FrameLayout.LayoutParams(e2e.px(ROW_WIDTH_DP), e2e.px(ROW_HEIGHT_DP))
  }

  /**
   * A row of the toggle's size with a click listener, a red label, and a `CheckBox` at its end that
   * takes no clicks of its own: the usual settings row. The `CheckBox` is the row's only checkable.
   */
  private fun settingsRow(context: Context, checked: Boolean): View =
    LinearLayout(context).apply {
      orientation = LinearLayout.HORIZONTAL
      gravity = Gravity.CENTER_VERTICAL
      setOnClickListener {}
      layoutParams = FrameLayout.LayoutParams(e2e.px(ROW_WIDTH_DP), e2e.px(ROW_HEIGHT_DP))
      addView(
        TextView(context).apply {
          text = LABEL
          setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
          setTextColor(AndroidColor.RED)
          includeFontPadding = false
        },
        LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
      )
      addView(
        CheckBox(context).apply {
          isChecked = checked
          isClickable = false
          isFocusable = false
          buttonTintList = ColorStateList.valueOf(AndroidColor.BLACK)
        }
      )
    }

  /** Three radio buttons, 200 dp x 48 dp each, the [selected]-th checked. */
  private fun radioGroup(context: Context, selected: Int): View =
    RadioGroup(context).apply {
      orientation = LinearLayout.VERTICAL
      for (i in 0 until 3) {
        val button = toggle(RadioButton(context), checked = false)
        button.id = View.generateViewId()
        addView(button)
        if (i == selected) check(button.id)
      }
    }

  /** The Compose settings row: `toggleable` as a whole, with a checkbox without a callback. */
  @Composable
  private fun SettingsRow(checked: Boolean) {
    ToggleRow(Modifier.toggleable(checked, role = Role.Checkbox) {}) {
      BasicText(LABEL, Modifier.weight(1f), style = RED)
      Checkbox(checked, null)
    }
  }

  @Composable
  private fun CheckboxRow(checked: Boolean, enabled: Boolean = true) {
    ToggleRow(Modifier.toggleable(checked, enabled, Role.Checkbox) {}) {
      CheckboxAndLabel(checked, enabled)
    }
  }

  @Composable
  private fun RadioRow(selected: Boolean) {
    ToggleRow(Modifier.selectable(selected, role = Role.RadioButton) {}) { RadioAndLabel(selected) }
  }

  @Composable
  private fun SwitchRow(checked: Boolean) {
    ToggleRow(Modifier.toggleable(checked, role = Role.Switch) {}) {
      BasicText(LABEL, Modifier.weight(1f), style = RED)
      Switch(checked, null)
    }
  }

  @Composable
  private fun RowScope.CheckboxAndLabel(checked: Boolean, enabled: Boolean = true) {
    Checkbox(checked, null, enabled = enabled)
    Label()
  }

  @Composable
  private fun RowScope.RadioAndLabel(selected: Boolean) {
    RadioButton(selected, null)
    Label()
  }

  /**
   * A radio button with a callback, the only clickable node of the row, and the label. The radio
   * button takes the 24 dp that it takes without a callback, so that the label is where the
   * platform draws it, and its 48 dp touch target extends beyond them.
   */
  @Composable
  private fun RowScope.ClickableRadioAndLabel() {
    Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
      RadioButton(false, onClick = {})
    }
    Label()
  }

  /** The label after a glyph, where the platform toggles draw it. */
  @Composable
  private fun Label() {
    BasicText(LABEL, Modifier.padding(start = 8.dp), style = RED)
  }

  /** [content] with a transparent clickable box over it, of its size. */
  @Composable
  private fun UnderClickableOverlay(content: @Composable () -> Unit) {
    Box {
      content()
      Box(Modifier.matchParentSize().clickable {})
    }
  }

  /** A row of the legacy toggle's size, with its content centered vertically. */
  @Composable
  private fun ToggleRow(modifier: Modifier, content: @Composable RowScope.() -> Unit) {
    MaterialTheme {
      Row(
        Modifier.size(ROW_WIDTH_DP.dp, ROW_HEIGHT_DP.dp).then(modifier),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
      )
    }
  }

  private companion object {
    const val LABEL = "Wi-Fi"
    const val ROW_WIDTH_DP = 200
    const val ROW_HEIGHT_DP = 48
    val RED = TextStyle(color = Color.Red, fontSize = 16.sp)
  }
}
