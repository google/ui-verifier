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
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.OvalShape
import android.text.SpannableString
import android.text.Spanned
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button as AndroidButton
import android.widget.CheckBox
import android.widget.CheckedTextView
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.appcompat.widget.Toolbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.ClickableText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.RadioButton as ComposeRadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch as ComposeSwitch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.chip.Chip
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.switchmaterial.SwitchMaterial
import com.google.android.material.tabs.TabLayout
import com.google.uiverification.aspect.AffordanceAspect
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.InkAspect
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.diff.AffordanceDiff
import com.google.uiverification.diff.AspectMatcher
import java.io.File
import kotlin.math.sqrt
import org.junit.AfterClass
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Experiment, not a regression test: runs pairs of a View screen and the Compose screen a developer
 * would migrate it to through the whole oracle ([EndToEnd]), takes the checkable affordances of
 * both sides, pairs them with several strategies, and compares the toggle state of each pair. It
 * asserts nothing; it records, per strategy, the equivalent pairs that would get a false toggle
 * state report and the mutants that would be missed.
 *
 * Each line starts with `TGX|` so that it can be found in the test log.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalMaterial3Api::class)
open class ToggleStateExperimentTest {

  private lateinit var activity: ComponentActivity
  private lateinit var e2e: EndToEnd

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    e2e = EndToEnd(activity)
  }

  /** What the rule for an unpaired checkable should say about a scene. */
  enum class Unpaired {
    /** No checkable may be left unpaired with a finding: an `UNMATCHED` is a false report. */
    NONE,
    /** An unpaired legacy checkable is expected and must be `UNVERIFIED`. */
    UNVERIFIED,
    /** An unpaired legacy checkable is expected and must be `UNMATCHED`. */
    UNMATCHED,
    /** Only recorded. */
    OBSERVE,
  }

  /** What the toggle state check should say about a scene. */
  enum class Expect {
    /** Equivalent screens: any unmatched toggle state is a false report. */
    EQUIVALENT,
    /** A mutant of the toggle state: no unmatched toggle state is a missed mutant. */
    MUTANT,
    /** Only recorded. */
    OBSERVE,
  }

  // Toggle idioms.

  @Test
  fun toggleRows() {
    for (checked in listOf(false, true)) {
      run(
        "T1 CheckBox($checked) vs Row(toggleable) + Checkbox(null)",
        Expect.EQUIVALENT,
        { toggle(CheckBox(it), checked) },
      ) {
        CheckboxRow(checked)
      }
      run(
        "T2 Switch($checked) vs Row(toggleable Switch) + Switch(null)",
        Expect.EQUIVALENT,
        { toggle(Switch(it), checked) },
      ) {
        SwitchRow(checked)
      }
      run(
        "T3 RadioButton($checked) vs Row(selectable)",
        Expect.EQUIVALENT,
        { toggle(RadioButton(it), checked) },
      ) {
        RadioRow(checked)
      }
    }
    run(
      "T5 MaterialSwitch(true) vs SwitchRow(true)",
      Expect.EQUIVALENT,
      { toggle(MaterialSwitch(themed(it)), true) },
    ) {
      SwitchRow(true)
    }
    run(
      "T6 MaterialCheckBox(true) vs CheckboxRow(true)",
      Expect.EQUIVALENT,
      { toggle(MaterialCheckBox(themed(it)), true) },
    ) {
      CheckboxRow(true)
    }
    run(
      "T7 SwitchMaterial(true) vs SwitchRow(true)",
      Expect.EQUIVALENT,
      { toggle(SwitchMaterial(themed(it)), true) },
    ) {
      SwitchRow(true)
    }
    run(
      "T30 CheckedTextView(true) vs Row(toggleable) + Text",
      Expect.OBSERVE,
      { context ->
        CheckedTextView(context).apply {
          text = LABEL
          checkMarkDrawable = icon(context)
          isChecked = true
          layoutParams = FrameLayout.LayoutParams(e2e.px(ROW_WIDTH_DP), e2e.px(ROW_HEIGHT_DP))
        }
      },
    ) {
      ToggleRow(Modifier.toggleable(true, role = Role.Checkbox) {}) { RedLabel() }
    }
  }

  @Test
  fun settingsRows() {
    run(
      "T8 settings row: View row listener + clickable CheckBox(true) vs Row(toggleable) + " +
        "Checkbox(null)",
      Expect.EQUIVALENT,
      { context -> settingsRow(context, CheckBox(context).apply { isChecked = true }) },
    ) {
      SettingsRow(true)
    }
    run(
      "T9 settings row: View row listener + CheckBox(true) clickable=false vs Row(toggleable) + " +
        "Checkbox(null)",
      Expect.EQUIVALENT,
      { context ->
        settingsRow(
          context,
          CheckBox(context).apply {
            isChecked = true
            isClickable = false
            isFocusable = false
          },
        )
      },
    ) {
      SettingsRow(true)
    }
    run(
      "T10 settings row other way: View plain row + CheckBox(true) with its own listener vs " +
        "Row(toggleable) + Checkbox(null)",
      Expect.EQUIVALENT,
      { context ->
        plainRow(context).apply {
          addView(redText(context, LABEL), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
          addView(
            CheckBox(context).apply {
              isChecked = true
              setOnCheckedChangeListener { _, _ -> }
            }
          )
        }
      },
    ) {
      SettingsRow(true)
    }
    run(
      "T11 settings row: View row listener + CheckBox(true) vs Row(clickable) + " +
        "Checkbox(onCheckedChange) at the end",
      Expect.EQUIVALENT,
      { context -> settingsRow(context, CheckBox(context).apply { isChecked = true }) },
    ) {
      ComposeRow(Modifier.clickable {}) {
        RedLabel(Modifier.weight(1f))
        Checkbox(true, onCheckedChange = {})
      }
    }
    run(
      "T24 switch row: View row listener + Switch(true) clickable=false vs Row(toggleable " +
        "Switch) + Switch(null)",
      Expect.EQUIVALENT,
      { context ->
        settingsRow(
          context,
          Switch(context).apply {
            isChecked = true
            isClickable = false
            isFocusable = false
          },
        )
      },
    ) {
      ComposeRow(Modifier.toggleable(true, role = Role.Switch) {}) {
        RedLabel(Modifier.weight(1f))
        ComposeSwitch(true, null)
      }
    }
    run(
      "T29 nested: View row listener + clickable CheckBox(true) vs Row(toggleable) + " +
        "Checkbox(onCheckedChange)",
      Expect.EQUIVALENT,
      { context -> settingsRow(context, CheckBox(context).apply { isChecked = true }) },
    ) {
      ComposeRow(Modifier.toggleable(true, role = Role.Checkbox) {}) {
        RedLabel(Modifier.weight(1f))
        Checkbox(true, onCheckedChange = {})
      }
    }
    run(
      "T19 gap: View CheckBox(true) with its own listener vs Row(clickable) + Checkbox(null)",
      Expect.OBSERVE,
      { context ->
        plainRow(context).apply {
          addView(redText(context, LABEL), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
          addView(
            CheckBox(context).apply {
              isChecked = true
              setOnCheckedChangeListener { _, _ -> }
            }
          )
        }
      },
      unpaired = Unpaired.UNVERIFIED,
    ) {
      ComposeRow(Modifier.clickable {}) {
        RedLabel(Modifier.weight(1f))
        Checkbox(true, null)
      }
    }
    run(
      "T23 moved: View row + CheckBox(true, own listener) at the end vs " +
        "Checkbox(onCheckedChange) at the start + Text",
      Expect.EQUIVALENT,
      { context ->
        plainRow(context).apply {
          addView(redText(context, LABEL), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
          addView(
            CheckBox(context).apply {
              isChecked = true
              setOnCheckedChangeListener { _, _ -> }
            }
          )
        }
      },
    ) {
      ComposeRow(Modifier) {
        Checkbox(true, onCheckedChange = {})
        RedLabel()
      }
    }
  }

  @Test
  fun chipsAndIconToggles() {
    for (checked in listOf(false, true)) {
      run(
        "T13 Chip checkable($checked) vs FilterChip(selected = $checked)",
        Expect.EQUIVALENT,
        { context ->
          Chip(themed(context)).apply {
            text = LABEL
            isCheckable = true
            isChecked = checked
            setTextColor(AndroidColor.RED)
          }
        },
      ) {
        MaterialTheme { FilterChip(selected = checked, onClick = {}, label = { RedLabel() }) }
      }
    }
    run(
      "T12 CheckBox custom button drawable (true) vs IconToggleButton(true)",
      Expect.EQUIVALENT,
      { context ->
        CheckBox(context).apply {
          setButtonDrawable(R.drawable.ic_star)
          isChecked = true
          layoutParams = FrameLayout.LayoutParams(e2e.px(48), e2e.px(48))
        }
      },
    ) {
      IconToggleButton(checked = true, onCheckedChange = {}) {
        Icon(painterResource(R.drawable.ic_star), null)
      }
    }
  }

  @Test
  fun lists() {
    val states = listOf(true, false, true, false, false)
    run(
      "T15 LinearLayout of 5 CheckBox rows vs Column of toggleable rows",
      Expect.EQUIVALENT,
      { checkBoxList(it, states) },
    ) {
      Column { for (checked in states) CheckboxRow(checked) }
    }
    run(
      "T16 RecyclerView of 5 CheckBox rows vs LazyColumn of toggleable rows",
      Expect.EQUIVALENT,
      { recyclerOfToggles(it, states) },
    ) {
      LazyColumn(Modifier.size(ROW_WIDTH_DP.dp, (5 * ROW_HEIGHT_DP).dp)) {
        items(states.size) { i -> CheckboxRow(states[i]) }
      }
    }
    run(
      "T17a list shifted by 16 dp (a third of a row): Column below a spacer",
      Expect.EQUIVALENT,
      { checkBoxList(it, states) },
    ) {
      Column {
        Spacer(Modifier.height(16.dp))
        for (checked in states) CheckboxRow(checked)
      }
    }
    run(
      "T17b list shifted by one row (48 dp): Column below a spacer",
      Expect.OBSERVE,
      { checkBoxList(it, states) },
    ) {
      Column {
        Spacer(Modifier.height(ROW_HEIGHT_DP.dp))
        for (checked in states) CheckboxRow(checked)
      }
    }
    run(
      "T15s settings list: 5 View rows (listener + CheckBox at the end) vs toggleable rows",
      Expect.EQUIVALENT,
      { context ->
        LinearLayout(context).apply {
          orientation = LinearLayout.VERTICAL
          for (checked in states) {
            addView(settingsRow(context, CheckBox(context).apply { isChecked = checked }))
          }
        }
      },
    ) {
      Column { for (checked in states) SettingsRow(checked) }
    }
    run(
      "T15t settings list shifted by 16 dp",
      Expect.EQUIVALENT,
      { context ->
        LinearLayout(context).apply {
          orientation = LinearLayout.VERTICAL
          for (checked in states) {
            addView(settingsRow(context, CheckBox(context).apply { isChecked = checked }))
          }
        }
      },
    ) {
      Column {
        Spacer(Modifier.height(16.dp))
        for (checked in states) SettingsRow(checked)
      }
    }
    run(
      "T18 RadioGroup of 3, second selected vs Column of selectable rows",
      Expect.EQUIVALENT,
      { radioGroup(it, selected = 1) },
    ) {
      Column { for (i in 0 until 3) RadioRow(i == 1) }
    }
  }

  @Test
  fun disabledAndScrolled() {
    run(
      "T20a CheckBox(true) inside a disabled LinearLayout vs toggleable row enabled",
      Expect.EQUIVALENT,
      { context ->
        LinearLayout(context).apply {
          isEnabled = false
          addView(toggle(CheckBox(context), true))
        }
      },
    ) {
      CheckboxRow(true)
    }
    run(
      "T20b CheckBox(true) inside a disabled LinearLayout vs toggleable row disabled",
      Expect.EQUIVALENT,
      { context ->
        LinearLayout(context).apply {
          isEnabled = false
          addView(toggle(CheckBox(context), true))
        }
      },
    ) {
      CheckboxRow(true, enabled = false)
    }
    run(
      "T20c disabled CheckBox(true) vs toggleable row disabled",
      Expect.EQUIVALENT,
      { context -> toggle(CheckBox(context), true).apply { isEnabled = false } },
    ) {
      CheckboxRow(true, enabled = false)
    }
    run(
      "T21 ScrollView 72 dp: second of two CheckBox rows half visible vs Column(verticalScroll)",
      Expect.EQUIVALENT,
      { context ->
        ScrollView(context).apply {
          layoutParams = FrameLayout.LayoutParams(e2e.px(ROW_WIDTH_DP), e2e.px(72))
          addView(checkBoxList(context, listOf(true, false)))
        }
      },
    ) {
      Column(Modifier.size(ROW_WIDTH_DP.dp, 72.dp).verticalScroll(rememberScrollState())) {
        CheckboxRow(true)
        CheckboxRow(false)
      }
    }
    run(
      "T22 ScrollView 48 dp: second CheckBox row scrolled out vs Column(verticalScroll)",
      Expect.OBSERVE,
      { context ->
        ScrollView(context).apply {
          layoutParams = FrameLayout.LayoutParams(e2e.px(ROW_WIDTH_DP), e2e.px(ROW_HEIGHT_DP))
          addView(checkBoxList(context, listOf(true, false)))
        }
      },
    ) {
      Column(
        Modifier.size(ROW_WIDTH_DP.dp, ROW_HEIGHT_DP.dp).verticalScroll(rememberScrollState())
      ) {
        CheckboxRow(true)
        CheckboxRow(false)
      }
    }
  }

  @Test
  fun probedState() {
    run(
      "T25 EditText + CheckBox(true) vs TextField + toggleable row (state B is compared)",
      Expect.EQUIVALENT,
      { context ->
        LinearLayout(context).apply {
          orientation = LinearLayout.VERTICAL
          addView(
            EditText(context).apply {
              setText("abc")
              layoutParams = LinearLayout.LayoutParams(e2e.px(300), WRAP_CONTENT)
            }
          )
          addView(toggle(CheckBox(context), true))
        }
      },
    ) {
      Column {
        @Suppress("DEPRECATION") // The value overload, as apps still write it.
        TextField(value = "abc", onValueChange = {}, modifier = Modifier.size(300.dp, 56.dp))
        CheckboxRow(true)
      }
    }
    run(
      "M13 EditText + CheckBox(true) vs TextField + toggleable row (false)",
      Expect.MUTANT,
      { context ->
        LinearLayout(context).apply {
          orientation = LinearLayout.VERTICAL
          addView(
            EditText(context).apply {
              setText("abc")
              layoutParams = LinearLayout.LayoutParams(e2e.px(300), WRAP_CONTENT)
            }
          )
          addView(toggle(CheckBox(context), true))
        }
      },
    ) {
      Column {
        @Suppress("DEPRECATION") // The value overload, as apps still write it.
        TextField(value = "abc", onValueChange = {}, modifier = Modifier.size(300.dp, 56.dp))
        CheckboxRow(false)
      }
    }
  }

  // Unpaired checkables.

  @Test
  fun unpairedCheckables() {
    val states = listOf(true, false, true)
    run(
      "U1a ScrollView 48 dp with 10 CheckBox rows vs LazyColumn (one row visible)",
      Expect.EQUIVALENT,
      { context ->
        ScrollView(context).apply {
          layoutParams = FrameLayout.LayoutParams(e2e.px(ROW_WIDTH_DP), e2e.px(ROW_HEIGHT_DP))
          addView(checkBoxList(context, List(10) { it % 2 == 0 }))
        }
      },
    ) {
      LazyColumn(Modifier.size(ROW_WIDTH_DP.dp, ROW_HEIGHT_DP.dp)) {
        items(10) { i -> CheckboxRow(i % 2 == 0) }
      }
    }
    run(
      "U1b ScrollView 120 dp with 10 CheckBox rows vs LazyColumn (two and a half rows visible)",
      Expect.EQUIVALENT,
      { context ->
        ScrollView(context).apply {
          layoutParams = FrameLayout.LayoutParams(e2e.px(ROW_WIDTH_DP), e2e.px(120))
          addView(checkBoxList(context, List(10) { it % 2 == 0 }))
        }
      },
    ) {
      LazyColumn(Modifier.size(ROW_WIDTH_DP.dp, 120.dp)) {
        items(10) { i -> CheckboxRow(i % 2 == 0) }
      }
    }
    run(
      "U2 toggle row removed entirely: 3 CheckBox rows vs 2 toggleable rows",
      Expect.OBSERVE,
      { checkBoxList(it, states) },
      unpaired = Unpaired.UNMATCHED,
    ) {
      Column {
        CheckboxRow(true)
        CheckboxRow(false)
      }
    }
    run(
      "U3 (T19) View CheckBox(true) with its own listener vs Row(clickable) + Checkbox(null)",
      Expect.OBSERVE,
      { context ->
        plainRow(context).apply {
          addView(redText(context, LABEL), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
          addView(
            CheckBox(context).apply {
              isChecked = true
              setOnCheckedChangeListener { _, _ -> }
            }
          )
        }
      },
      unpaired = Unpaired.UNVERIFIED,
    ) {
      ComposeRow(Modifier.clickable {}) {
        RedLabel(Modifier.weight(1f))
        Checkbox(true, null)
      }
    }
    run(
      "U3b settings row: View row listener + CheckBox vs Row(clickable) + Checkbox(null)",
      Expect.OBSERVE,
      { context -> settingsRow(context, CheckBox(context).apply { isChecked = true }) },
      unpaired = Unpaired.UNVERIFIED,
    ) {
      ComposeRow(Modifier.clickable {}) {
        RedLabel(Modifier.weight(1f))
        Checkbox(true, null)
      }
    }
    run(
      "U4 checkable replaced by plain text at the same place: " +
        "settings row vs Row(clickable) + Text",
      Expect.OBSERVE,
      { context -> settingsRow(context, CheckBox(context).apply { isChecked = true }) },
      unpaired = Unpaired.UNMATCHED,
    ) {
      ComposeRow(Modifier.clickable {}) {
        RedLabel(Modifier.weight(1f))
        Text("On")
      }
    }
    run(
      "U4b checkbox removed, row still clickable: settings row vs Row(clickable) + label only",
      Expect.OBSERVE,
      { context -> settingsRow(context, CheckBox(context).apply { isChecked = true }) },
      unpaired = Unpaired.UNMATCHED,
    ) {
      ComposeRow(Modifier.clickable {}) { RedLabel(Modifier.weight(1f)) }
    }
    run(
      "U5a settings list: row 2's toggle removed (row 2 clickable, label only)",
      Expect.OBSERVE,
      { context ->
        LinearLayout(context).apply {
          orientation = LinearLayout.VERTICAL
          for (checked in states) {
            addView(settingsRow(context, CheckBox(context).apply { isChecked = checked }))
          }
        }
      },
      unpaired = Unpaired.UNMATCHED,
    ) {
      Column {
        SettingsRow(true)
        ComposeRow(Modifier.clickable {}) { RedLabel(Modifier.weight(1f)) }
        SettingsRow(true)
      }
    }
    run(
      "U5b settings list: row 2 hides its state (Row(clickable) + Checkbox(null))",
      Expect.OBSERVE,
      { context ->
        LinearLayout(context).apply {
          orientation = LinearLayout.VERTICAL
          for (checked in states) {
            addView(settingsRow(context, CheckBox(context).apply { isChecked = checked }))
          }
        }
      },
      unpaired = Unpaired.UNVERIFIED,
    ) {
      Column {
        SettingsRow(true)
        ComposeRow(Modifier.clickable {}) {
          RedLabel(Modifier.weight(1f))
          Checkbox(false, null)
        }
        SettingsRow(true)
      }
    }
    run(
      "U5c toggle list: row 2 removed from the middle (3 rows vs 2 rows)",
      Expect.OBSERVE,
      { checkBoxList(it, states) },
      unpaired = Unpaired.UNMATCHED,
    ) {
      Column {
        CheckboxRow(true)
        CheckboxRow(true)
      }
    }
    // Symmetric cases: an unpaired migrated checkable.
    run(
      "U6 legacy custom View drawing a check in a clickable row vs " +
        "Row(toggleable) + Checkbox(null)",
      Expect.OBSERVE,
      { context ->
        settingsRow(
          context,
          DrawnCheck(context).apply {
            layoutParams = LinearLayout.LayoutParams(e2e.px(48), e2e.px(48))
          },
        )
      },
      unpaired = Unpaired.OBSERVE,
    ) {
      SettingsRow(true)
    }
    run(
      "U7 (T29) nested: View row listener + clickable CheckBox vs " +
        "Row(toggleable) + Checkbox(onCheckedChange)",
      Expect.EQUIVALENT,
      { context -> settingsRow(context, CheckBox(context).apply { isChecked = true }) },
      unpaired = Unpaired.NONE,
    ) {
      ComposeRow(Modifier.toggleable(true, role = Role.Checkbox) {}) {
        RedLabel(Modifier.weight(1f))
        Checkbox(true, onCheckedChange = {})
      }
    }
    run(
      "U8 View Switch row vs Row(toggleable Switch) + Switch(onCheckedChange) (two checkables)",
      Expect.EQUIVALENT,
      { toggle(Switch(it), true) },
      unpaired = Unpaired.NONE,
    ) {
      ToggleRow(Modifier.toggleable(true, role = Role.Switch) {}) {
        RedLabel(Modifier.weight(1f))
        ComposeSwitch(true, onCheckedChange = {})
      }
    }
    run(
      "U9 View plain row + TextView 'On' vs Row(toggleable) + Checkbox(null) (toggle added)",
      Expect.OBSERVE,
      { context ->
        plainRow(context).apply {
          setOnClickListener {}
          addView(redText(context, LABEL), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
          addView(TextView(context).apply { text = "On" })
        }
      },
      unpaired = Unpaired.OBSERVE,
    ) {
      SettingsRow(true)
    }
  }

  // Mutants.

  @Test
  fun mutants() {
    run("M1 CheckBox(true) vs CheckboxRow(false)", Expect.MUTANT, { toggle(CheckBox(it), true) }) {
      CheckboxRow(false)
    }
    run("M2 Switch(true) vs SwitchRow(false)", Expect.MUTANT, { toggle(Switch(it), true) }) {
      SwitchRow(false)
    }
    run(
      "M12 RadioButton(true) vs RadioRow(false)",
      Expect.MUTANT,
      { toggle(RadioButton(it), true) },
    ) {
      RadioRow(false)
    }
    run(
      "M3 settings row: View row listener + CheckBox(true) vs SettingsRow(false)",
      Expect.MUTANT,
      { context -> settingsRow(context, CheckBox(context).apply { isChecked = true }) },
    ) {
      SettingsRow(false)
    }
    val states = listOf(true, false, true, false, false)
    val oneFlipped = listOf(true, false, false, false, false)
    val allFlipped = states.map { !it }
    run("M4 list: one row flipped (row 2)", Expect.MUTANT, { checkBoxList(it, states) }) {
      Column { for (checked in oneFlipped) CheckboxRow(checked) }
    }
    run("M5 list: all rows flipped", Expect.MUTANT, { checkBoxList(it, states) }) {
      Column { for (checked in allFlipped) CheckboxRow(checked) }
    }
    run(
      "M6 RecyclerView vs LazyColumn: one row flipped",
      Expect.MUTANT,
      { recyclerOfToggles(it, states) },
    ) {
      LazyColumn(Modifier.size(ROW_WIDTH_DP.dp, (5 * ROW_HEIGHT_DP).dp)) {
        items(states.size) { i -> CheckboxRow(oneFlipped[i]) }
      }
    }
    run(
      "M4s settings list: one row flipped (row 2)",
      Expect.MUTANT,
      { context ->
        LinearLayout(context).apply {
          orientation = LinearLayout.VERTICAL
          for (checked in states) {
            addView(settingsRow(context, CheckBox(context).apply { isChecked = checked }))
          }
        }
      },
    ) {
      Column { for (checked in oneFlipped) SettingsRow(checked) }
    }
    run(
      "M7 RadioGroup second selected vs third selected",
      Expect.MUTANT,
      { radioGroup(it, selected = 1) },
    ) {
      Column { for (i in 0 until 3) RadioRow(i == 2) }
    }
    run(
      "M8 moved and flipped: View CheckBox(true) at the end vs Checkbox(false) at the start",
      Expect.MUTANT,
      { context ->
        plainRow(context).apply {
          addView(redText(context, LABEL), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
          addView(
            CheckBox(context).apply {
              isChecked = true
              setOnCheckedChangeListener { _, _ -> }
            }
          )
        }
      },
    ) {
      ComposeRow(Modifier) {
        Checkbox(false, onCheckedChange = {})
        RedLabel()
      }
    }
    run(
      "M9 Chip checked vs FilterChip(selected = false)",
      Expect.MUTANT,
      { context ->
        Chip(themed(context)).apply {
          text = LABEL
          isCheckable = true
          isChecked = true
          setTextColor(AndroidColor.RED)
        }
      },
    ) {
      MaterialTheme { FilterChip(selected = false, onClick = {}, label = { RedLabel() }) }
    }
    run(
      "M10 CheckBox custom button (true) vs IconToggleButton(false)",
      Expect.MUTANT,
      { context ->
        CheckBox(context).apply {
          setButtonDrawable(R.drawable.ic_star)
          isChecked = true
          layoutParams = FrameLayout.LayoutParams(e2e.px(48), e2e.px(48))
        }
      },
    ) {
      IconToggleButton(checked = false, onCheckedChange = {}) {
        Icon(painterResource(R.drawable.ic_star), null)
      }
    }
    run(
      "M11 ScrollView 72 dp: the visible row flipped",
      Expect.MUTANT,
      { context ->
        ScrollView(context).apply {
          layoutParams = FrameLayout.LayoutParams(e2e.px(ROW_WIDTH_DP), e2e.px(72))
          addView(checkBoxList(context, listOf(true, false)))
        }
      },
    ) {
      Column(Modifier.size(ROW_WIDTH_DP.dp, 72.dp).verticalScroll(rememberScrollState())) {
        CheckboxRow(false)
        CheckboxRow(false)
      }
    }
    run(
      "S1 CheckBox(true) replaced by SwitchRow(true)",
      Expect.OBSERVE,
      { toggle(CheckBox(it), true) },
    ) {
      SwitchRow(true)
    }
    run(
      "S2 CheckBox(true) replaced by SwitchRow(false)",
      Expect.MUTANT,
      { toggle(CheckBox(it), true) },
    ) {
      SwitchRow(false)
    }
  }

  // The 32 equivalent pairs of the affordance count experiment (no toggles in most of them).

  @Test
  fun earlierScrim() {
    val legacy = { context: Context -> scrimView(context) }
    run(
      "1a scrim View clickable=true vs pointerInput detectTapGestures",
      Expect.EQUIVALENT,
      legacy,
    ) {
      ScrimBox(Modifier.pointerInput(Unit) { detectTapGestures {} })
    }
    run(
      "1c scrim View clickable=true vs clickable(indication = null) {}",
      Expect.EQUIVALENT,
      legacy,
    ) {
      ScrimBox(
        Modifier.clickable(interactionSource = remember { MutableInteractionSource() }, null) {}
      )
    }
    run("1d scrim View clickable=true vs nothing", Expect.EQUIVALENT, legacy) { ScrimBox(Modifier) }
    val card = { context: Context ->
      FrameLayout(context).apply {
        setBackgroundColor(AndroidColor.LTGRAY)
        isClickable = true
        addView(redText(context, "Card"))
        layoutParams = FrameLayout.LayoutParams(e2e.px(300), e2e.px(200))
      }
    }
    run("1e card View clickable=true vs M3 Card (no onClick)", Expect.EQUIVALENT, card) {
      Card(Modifier.size(300.dp, 200.dp)) { RedText("Card") }
    }
    run("1f card View clickable=true vs M3 Surface (no onClick)", Expect.EQUIVALENT, card) {
      Surface(Modifier.size(300.dp, 200.dp), color = Color.LightGray) { RedText("Card") }
    }
    run("1g card View clickable=true vs Box(background)", Expect.EQUIVALENT, card) {
      Box(Modifier.size(300.dp, 200.dp).background(Color.LightGray)) { RedText("Card") }
    }
  }

  @Test
  fun earlierRows() {
    run(
      "2a row View focusable+clickable+listener vs Row(clickable)",
      Expect.EQUIVALENT,
      { context ->
        row(context).apply {
          isFocusable = true
          setOnClickListener {}
          addView(redText(context, "Title"))
          addView(redText(context, "Subtitle"))
        }
      },
    ) {
      ComposeRow(Modifier.clickable {}) {
        RedText("Title")
        RedText("Subtitle")
      }
    }
    run(
      "2b nested View row listener + MaterialButton listener vs Row(clickable) + M3 Button",
      Expect.EQUIVALENT,
      { context ->
        row(context).apply {
          setOnClickListener {}
          addView(redText(context, "Title"))
          addView(button(context, "Action").apply { setOnClickListener {} })
        }
      },
    ) {
      ComposeRow(Modifier.clickable {}) {
        RedText("Title")
        Button(onClick = {}) { Text("Action") }
      }
    }
    run(
      "2c root View clickable=true (no listener) holding a Button vs Column holding a Button",
      Expect.EQUIVALENT,
      { context ->
        LinearLayout(context).apply {
          orientation = LinearLayout.VERTICAL
          isClickable = true
          setBackgroundColor(AndroidColor.WHITE)
          layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)
          addView(button(context, "OK").apply { setOnClickListener {} })
        }
      },
    ) {
      Column(Modifier.fillMaxSize().background(Color.White)) { Button(onClick = {}) { Text("OK") } }
    }
    run(
      "2d settings row View listener + clickable CheckBox(false) vs " +
        "Row(toggleable) + Checkbox(null)",
      Expect.EQUIVALENT,
      { context -> settingsRow(context, CheckBox(context)) },
    ) {
      SettingsRow(false)
    }
    run(
      "2e settings row View listener + CheckBox(false) clickable=false vs Row(toggleable) + " +
        "Checkbox(null)",
      Expect.EQUIVALENT,
      { context ->
        settingsRow(
          context,
          CheckBox(context).apply {
            isClickable = false
            isFocusable = false
          },
        )
      },
    ) {
      SettingsRow(false)
    }
    run(
      "2f row View click+long-click listeners vs Row(combinedClickable)",
      Expect.EQUIVALENT,
      { context ->
        row(context).apply {
          setOnClickListener {}
          setOnLongClickListener { true }
          addView(redText(context, "Title"))
        }
      },
    ) {
      ComposeRow(Modifier.combinedClickable(onLongClick = {}) {}) { RedText("Title") }
    }
    run(
      "3a MaterialButton without listener vs M3 Button(onClick = {})",
      Expect.EQUIVALENT,
      { button(it, "OK") },
    ) {
      Button(onClick = {}) { Text("OK") }
    }
    run(
      "3b platform Button without listener vs M3 Button(onClick = {})",
      Expect.EQUIVALENT,
      { context -> AndroidButton(context).apply { text = "OK" } },
    ) {
      Button(onClick = {}) { Text("OK") }
    }
  }

  @Test
  fun earlierTextsAndFields() {
    val link = { context: Context ->
      redText(context, "").apply {
        val spannable = SpannableString(LINK_TEXT)
        val start = LINK_TEXT.indexOf("terms")
        spannable.setSpan(
          object : ClickableSpan() {
            override fun onClick(widget: View) {}
          },
          start,
          start + "terms".length,
          Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
        )
        text = spannable
        movementMethod = LinkMovementMethod.getInstance()
      }
    }
    run(
      "4a TextView ClickableSpan + LinkMovementMethod vs Text with LinkAnnotation",
      Expect.EQUIVALENT,
      link,
    ) {
      Text(
        buildAnnotatedString {
          append("Read the ")
          withLink(LinkAnnotation.Clickable("terms") {}) { append("terms") }
          append(" of service")
        },
        color = Color.Red,
      )
    }
    run(
      "4b TextView ClickableSpan + LinkMovementMethod vs ClickableText",
      Expect.EQUIVALENT,
      link,
    ) {
      @Suppress("DEPRECATION") ClickableText(AnnotatedString(LINK_TEXT), onClick = {})
    }
    val field = { context: Context ->
      EditText(context).apply {
        setText("abc")
        layoutParams = FrameLayout.LayoutParams(e2e.px(300), WRAP_CONTENT)
      }
    }
    run("5a EditText vs BasicTextField", Expect.EQUIVALENT, field) {
      @Suppress("DEPRECATION")
      BasicTextField(value = "abc", onValueChange = {}, modifier = Modifier.size(300.dp, 48.dp))
    }
    run("5b EditText vs M3 TextField", Expect.EQUIVALENT, field) {
      @Suppress("DEPRECATION") // The value overload, as apps still write it.
      TextField(value = "abc", onValueChange = {}, modifier = Modifier.size(300.dp, 56.dp))
    }
    run(
      "9a TextView textIsSelectable vs SelectionContainer { Text }",
      Expect.EQUIVALENT,
      { context -> redText(context, "Selectable").apply { setTextIsSelectable(true) } },
    ) {
      SelectionContainer { RedText("Selectable") }
    }
    run(
      "9b TextView textIsSelectable vs plain Text",
      Expect.EQUIVALENT,
      { context -> redText(context, "Selectable").apply { setTextIsSelectable(true) } },
    ) {
      RedText("Selectable")
    }
  }

  @Test
  fun earlierScrollContainers() {
    for (count in listOf(3, 40)) {
      run(
        "6a ScrollView with $count rows vs Column(verticalScroll)",
        Expect.EQUIVALENT,
        { context ->
          ScrollView(context).apply {
            layoutParams = FrameLayout.LayoutParams(e2e.px(300), e2e.px(400))
            val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            for (i in 0 until count) column.addView(redText(context, "Row $i"))
            addView(column)
          }
        },
      ) {
        Column(Modifier.size(300.dp, 400.dp).verticalScroll(rememberScrollState())) {
          for (i in 0 until count) RedText("Row $i")
        }
      }
      run(
        "6b RecyclerView with $count clickable rows vs LazyColumn of clickable rows",
        Expect.EQUIVALENT,
        { context -> recycler(context, count) },
      ) {
        LazyColumn(Modifier.size(300.dp, 400.dp)) {
          items(count) { i ->
            Box(Modifier.fillMaxWidth().height(48.dp).clickable {}) { RedText("Row $i") }
          }
        }
      }
    }
  }

  @Test
  fun earlierIconsBarsAndTabs() {
    run(
      "7a ImageButton with listener vs IconButton",
      Expect.EQUIVALENT,
      { context ->
        ImageButton(context).apply {
          setImageDrawable(icon(context))
          setOnClickListener {}
          layoutParams = FrameLayout.LayoutParams(e2e.px(48), e2e.px(48))
        }
      },
    ) {
      IconButton(onClick = {}) { Icon(Icons.Filled.Close, contentDescription = "Close") }
    }
    run(
      "7b ImageView 24dp with listener vs Icon(Modifier.clickable)",
      Expect.EQUIVALENT,
      { context ->
        ImageView(context).apply {
          setImageDrawable(icon(context))
          contentDescription = "Close"
          setOnClickListener {}
          layoutParams = FrameLayout.LayoutParams(e2e.px(24), e2e.px(24))
        }
      },
    ) {
      Icon(Icons.Filled.Close, contentDescription = "Close", Modifier.clickable {})
    }
    run(
      "7c ImageButton without listener (decorative) vs Icon",
      Expect.EQUIVALENT,
      { context ->
        ImageButton(context).apply {
          setImageDrawable(icon(context))
          layoutParams = FrameLayout.LayoutParams(e2e.px(48), e2e.px(48))
        }
      },
    ) {
      Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
        Icon(Icons.Filled.Close, contentDescription = null)
      }
    }
    run(
      "7d disabled MaterialButton vs Button(enabled = false)",
      Expect.EQUIVALENT,
      { context -> button(context, "OK").apply { isEnabled = false } },
    ) {
      Button(onClick = {}, enabled = false) { Text("OK") }
    }
    val topAppBar: @Composable () -> Unit = {
      TopAppBar(
        title = { Text("Title") },
        navigationIcon = { IconButton(onClick = {}) { Icon(Icons.Filled.Menu, "Menu") } },
      )
    }
    run(
      "8a androidx Toolbar navigationIcon vs TopAppBar navigationIcon IconButton",
      Expect.EQUIVALENT,
      { context ->
        Toolbar(themed(context)).apply {
          title = "Title"
          navigationIcon = icon(context)
          navigationContentDescription = "Menu"
          setNavigationOnClickListener {}
          layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        }
      },
      migrated = topAppBar,
    )
    run(
      "8b MaterialToolbar navigationIcon vs TopAppBar navigationIcon IconButton",
      Expect.EQUIVALENT,
      { context ->
        MaterialToolbar(themed(context)).apply {
          title = "Title"
          navigationIcon = icon(context)
          navigationContentDescription = "Menu"
          setNavigationOnClickListener {}
          layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        }
      },
      migrated = topAppBar,
    )
    run(
      "8c BottomNavigationView (3 items) vs NavigationBar",
      Expect.EQUIVALENT,
      { context ->
        BottomNavigationView(themed(context)).apply {
          for (i in 0 until 3) menu.add(0, i + 1, i, "Item $i").setIcon(icon(context))
          layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        }
      },
    ) {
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
    run(
      "8d TabLayout (3 tabs) vs TabRow",
      Expect.EQUIVALENT,
      { context ->
        TabLayout(themed(context)).apply {
          for (i in 0 until 3) addTab(newTab().setText("Tab $i"))
          layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        }
      },
    ) {
      @Suppress("DEPRECATION")
      TabRow(selectedTabIndex = 0) {
        for (i in 0 until 3) Tab(selected = i == 0, onClick = {}, text = { Text("Tab $i") })
      }
    }
  }

  // Strategies.

  private class Strategy(
    val name: String,
    val pair: (List<AffordanceAspect>, List<AffordanceAspect>) -> List<Pair<Int, Int>>,
  )

  private class Evaluation(
    val pairs: List<Pair<Int, Int>>,
    val stateDiff: Int,
    val enabledDiff: Int,
  )

  private fun evaluate(
    strategy: Strategy,
    legacy: List<AffordanceAspect>,
    migrated: List<AffordanceAspect>,
  ): Evaluation {
    val pairs = strategy.pair(legacy, migrated)
    var stateDiff = 0
    var enabledDiff = 0
    for ((i, j) in pairs) {
      if (legacy[i].checked != migrated[j].checked) stateDiff++
      if (legacy[i].enabled != migrated[j].enabled) enabledDiff++
    }
    return Evaluation(pairs, stateDiff, enabledDiff)
  }

  private fun run(
    name: String,
    expect: Expect,
    legacy: (Context) -> View,
    unpaired: Unpaired = Unpaired.NONE,
    migrated: @Composable () -> Unit,
  ) {
    val result = e2e.diff(legacy, migrated)
    val lines = StringBuilder()
    lines.append("TGX|=== ").append(name).append(" [").append(expect).append(", unpaired ")
    lines.append(unpaired).append("] ").append(density).append('\n')
    lines.append("TGX|  screen=").append(result.report.verdict).append('\n')
    evaluateState(
      "A",
      name,
      expect,
      unpaired,
      result.legacy.capture.aspects,
      result.migrated.capture.aspects,
      lines,
    )
    val l = result.legacy.capture.probed
    val m = result.migrated.capture.probed
    if (l != null && m != null && (l.fields.isNotEmpty() || m.fields.isNotEmpty())) {
      evaluateState("B", name, expect, unpaired, l.state.aspects, m.state.aspects, lines)
    }
    print(lines)
    output.append(lines)
  }

  // The rule for an unpaired checkable.

  /**
   * How "something is drawn there" is decided for an unpaired checkable and an ink of the other
   * side.
   */
  private enum class InkRule(val holds: (PxRect, PxRect) -> Boolean) {
    ANY({ checkable, ink -> checkable overlaps ink }),
    CENTER({ checkable, ink -> ink.center in checkable }),
    CONTAINED({ checkable, ink -> ink in checkable }),
  }

  /** How "a clickable affordance overlaps" is decided. */
  private enum class ClickRule(val holds: (PxRect, PxRect) -> Boolean) {
    ANY({ checkable, click -> checkable overlaps click }),
    CENTER({ checkable, click -> checkable.center in click }),
  }

  /**
   * Evaluates the rule for the checkables of [side] left unpaired by P2 against the aspects of the
   * other side: UNVERIFIED when something is drawn there and a clickable affordance overlaps,
   * otherwise UNMATCHED; under every ink and click rule.
   */
  private fun evaluateUnpaired(
    side: String,
    name: String,
    state: String,
    expect: Unpaired,
    unpaired: List<AffordanceAspect>,
    other: List<Aspect>,
    lines: StringBuilder,
  ) {
    if (unpaired.isEmpty()) {
      if (side == "legacy" && (expect == Unpaired.UNVERIFIED || expect == Unpaired.UNMATCHED)) {
        lines.append("TGX|    unpaired legacy: none -> MISSED\n")
        problems += "$density unpaired MISSED (none unpaired): $name (state $state)"
      }
      return
    }
    val inks = other.filterIsInstance<InkAspect>()
    val clicks =
      other.filterIsInstance<AffordanceAspect>().filter {
        AffordanceAspect.Action.CLICK in it.actions
      }
    for (aspect in unpaired) {
      lines
        .append("TGX|    unpaired ")
        .append(side)
        .append(' ')
        .append(describe(aspect))
        .append('\n')
      for (ink in inks) {
        if (aspect.bounds overlaps ink.bounds) {
          val b = ink.bounds
          lines.append("TGX|      ink ").append(ink.javaClass.simpleName).append(" [")
          lines.append("${b.left}, ${b.top}, ${b.right}, ${b.bottom}] node=${ink.nodeId.value}\n")
        }
      }
      for (click in clicks) {
        if (aspect.bounds overlaps click.bounds) {
          lines.append("TGX|      click ").append(describe(click)).append('\n')
        }
      }
      for (inkRule in InkRule.entries) {
        for (clickRule in ClickRule.entries) {
          val drawn = inks.any { inkRule.holds(aspect.bounds, it.bounds) }
          val clickable = clicks.any { clickRule.holds(aspect.bounds, it.bounds) }
          val verdict = if (drawn && clickable) "UNVERIFIED" else "UNMATCHED"
          val outcome =
            when {
              expect == Unpaired.OBSERVE -> "observed"
              side == "migrated" && expect != Unpaired.NONE -> "observed"
              expect == Unpaired.NONE && verdict == "UNMATCHED" -> "FALSE-UNMATCHED"
              expect == Unpaired.NONE -> "FALSE-UNVERIFIED"
              expect == Unpaired.UNVERIFIED && verdict == "UNMATCHED" -> "FALSE-UNMATCHED"
              expect == Unpaired.UNMATCHED && verdict == "UNVERIFIED" -> "SOFTENED"
              else -> "ok"
            }
          lines.append("TGX|      ink=").append(inkRule).append(" click=").append(clickRule)
          lines.append(": drawn=").append(drawn).append(" clickable=").append(clickable)
          lines.append(" -> ").append(verdict).append(' ').append(outcome).append('\n')
          if (outcome.startsWith("FALSE") || outcome == "SOFTENED") {
            problems +=
              "$density unpaired $side ink=$inkRule click=$clickRule $outcome: $name (state $state)"
          }
        }
      }
    }
  }

  private fun evaluateState(
    state: String,
    name: String,
    expect: Expect,
    unpairedExpect: Unpaired,
    legacyAspects: List<Aspect>,
    migratedAspects: List<Aspect>,
    lines: StringBuilder,
  ) {
    val legacy = checkables(legacyAspects)
    val migrated = checkables(migratedAspects)
    val p2 = matcher(legacy, migrated) { "checkable" }
    val unpairedLegacy = legacy.filterIndexed { i, _ -> p2.none { it.first == i } }
    val unpairedMigrated = migrated.filterIndexed { j, _ -> p2.none { it.second == j } }
    evaluateUnpaired("legacy", name, state, unpairedExpect, unpairedLegacy, migratedAspects, lines)
    evaluateUnpaired(
      "migrated",
      name,
      state,
      unpairedExpect,
      unpairedMigrated,
      legacyAspects,
      lines,
    )
    lines.append("TGX|  state ").append(state).append(": legacy checkables ")
    lines.append(legacy.size).append(", migrated checkables ").append(migrated.size).append('\n')
    for ((i, aspect) in legacy.withIndex()) {
      lines.append("TGX|    L").append(i).append(' ').append(describe(aspect)).append('\n')
    }
    for ((j, aspect) in migrated.withIndex()) {
      lines.append("TGX|    M").append(j).append(' ').append(describe(aspect)).append('\n')
    }
    for (strategy in STRATEGIES) {
      val evaluation = evaluate(strategy, legacy, migrated)
      val outcome =
        when {
          expect == Expect.EQUIVALENT && evaluation.stateDiff > 0 -> "FALSE"
          expect == Expect.MUTANT && evaluation.stateDiff == 0 -> "MISSED"
          expect == Expect.OBSERVE -> "observed"
          else -> "ok"
        }
      val enabledOutcome =
        when {
          expect == Expect.EQUIVALENT && evaluation.enabledDiff > 0 -> " ENABLED-FALSE"
          else -> ""
        }
      lines.append("TGX|    ").append(strategy.name).append(": pairs=")
      lines.append(evaluation.pairs.map { "L${it.first}-M${it.second}" })
      lines.append(" unpairedL=").append(legacy.size - evaluation.pairs.size)
      lines.append(" unpairedM=").append(migrated.size - evaluation.pairs.size)
      lines.append(" stateDiff=").append(evaluation.stateDiff)
      lines.append(" enabledDiff=").append(evaluation.enabledDiff)
      lines.append(" -> ").append(outcome).append(enabledOutcome).append('\n')
      if (outcome == "FALSE" || outcome == "MISSED" || enabledOutcome.isNotEmpty()) {
        problems += "$density ${strategy.name} $outcome$enabledOutcome: $name (state $state)"
      }
    }
  }

  private fun checkables(aspects: List<Aspect>): List<AffordanceAspect> {
    val result = ArrayList<AffordanceAspect>()
    for (aspect in aspects) {
      if (aspect is AffordanceAspect && aspect.checked != null) result += aspect
    }
    return result
  }

  private fun describe(aspect: AffordanceAspect): String {
    val b = aspect.bounds
    return "checked=${aspect.checked} enabled=${aspect.enabled} " +
      "${AffordanceDiff.describe(aspect.actions)} " +
      "bounds=[${b.left}, ${b.top}, ${b.right}, ${b.bottom}] node=${aspect.nodeId.value}"
  }

  private val density: String
    get() = activity.resources.displayMetrics.densityDpi.toString() + "dpi"

  // Helpers.

  private fun themed(context: Context): Context =
    ContextThemeWrapper(context, R.style.Theme_Material3_Light_NoActionBar)

  /** A red 16 sp label without font padding, a black glyph, 200 dp x 48 dp. */
  private fun toggle(button: CompoundButton, checked: Boolean): CompoundButton = button.apply {
    text = LABEL
    isChecked = checked
    setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
    setTextColor(AndroidColor.RED)
    includeFontPadding = false
    buttonTintList = ColorStateList.valueOf(AndroidColor.BLACK)
    layoutParams = FrameLayout.LayoutParams(e2e.px(ROW_WIDTH_DP), e2e.px(ROW_HEIGHT_DP))
  }

  private fun checkBoxList(context: Context, states: List<Boolean>): LinearLayout =
    LinearLayout(context).apply {
      orientation = LinearLayout.VERTICAL
      for (checked in states) addView(toggle(CheckBox(context), checked))
    }

  private fun radioGroup(context: Context, selected: Int): RadioGroup =
    RadioGroup(context).apply {
      orientation = LinearLayout.VERTICAL
      for (i in 0 until 3) {
        val button = toggle(RadioButton(context), checked = false)
        button.id = View.generateViewId()
        addView(button)
        if (i == selected) check(button.id)
      }
    }

  /** A 360 dp x 56 dp row with a click listener, a red label, and [control] at its end. */
  private fun settingsRow(context: Context, control: View): LinearLayout =
    plainRow(context).apply {
      setOnClickListener {}
      addView(redText(context, LABEL), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
      addView(control)
    }

  private fun plainRow(context: Context): LinearLayout =
    LinearLayout(context).apply {
      orientation = LinearLayout.HORIZONTAL
      gravity = Gravity.CENTER_VERTICAL
      layoutParams = FrameLayout.LayoutParams(e2e.px(360), e2e.px(56))
    }

  private fun row(context: Context): LinearLayout = plainRow(context).apply { isClickable = true }

  @Composable
  private fun SettingsRow(checked: Boolean) {
    ComposeRow(Modifier.toggleable(checked, role = Role.Checkbox) {}) {
      RedLabel(Modifier.weight(1f))
      Checkbox(checked, null)
    }
  }

  @Composable
  private fun ComposeRow(modifier: Modifier, content: @Composable RowScope.() -> Unit) {
    MaterialTheme {
      Row(
        Modifier.size(360.dp, 56.dp).then(modifier),
        horizontalArrangement = Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically,
        content = content,
      )
    }
  }

  @Composable
  private fun CheckboxRow(checked: Boolean, enabled: Boolean = true) {
    ToggleRow(Modifier.toggleable(checked, enabled, Role.Checkbox) {}) {
      Checkbox(checked, null, enabled = enabled)
      RedLabel(Modifier.padding(start = 8.dp))
    }
  }

  @Composable
  private fun RadioRow(selected: Boolean) {
    ToggleRow(Modifier.selectable(selected, role = Role.RadioButton) {}) {
      ComposeRadioButton(selected, null)
      RedLabel(Modifier.padding(start = 8.dp))
    }
  }

  @Composable
  private fun SwitchRow(checked: Boolean) {
    ToggleRow(Modifier.toggleable(checked, role = Role.Switch) {}) {
      RedLabel(Modifier.weight(1f))
      ComposeSwitch(checked, null)
    }
  }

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

  @Composable
  private fun RedLabel(modifier: Modifier = Modifier) {
    BasicText(LABEL, modifier, style = RED)
  }

  private fun scrimView(context: Context): View =
    FrameLayout(context).apply {
      setBackgroundColor(0x80000000.toInt())
      isClickable = true
      layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)
      addView(
        redText(context, "Dialog"),
        FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER),
      )
    }

  @Composable
  private fun ScrimBox(modifier: Modifier) {
    Box(
      Modifier.fillMaxSize().background(Color(0x80000000)).then(modifier),
      contentAlignment = Alignment.Center,
    ) {
      RedText("Dialog")
    }
  }

  private fun button(context: Context, label: String): MaterialButton =
    MaterialButton(themed(context)).apply {
      text = label
      layoutParams = ViewGroup.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
    }

  private fun redText(context: Context, value: String): TextView =
    TextView(context).apply {
      text = value
      setTextColor(AndroidColor.RED)
    }

  @Composable
  private fun RedText(value: String) {
    MaterialTheme { Text(value, color = Color.Red, modifier = Modifier.padding(0.dp)) }
  }

  private fun icon(context: Context): ShapeDrawable =
    ShapeDrawable(OvalShape()).apply {
      val size = (24 * context.resources.displayMetrics.density).toInt()
      intrinsicWidth = size
      intrinsicHeight = size
      paint.color = AndroidColor.BLACK
    }

  private fun recycler(context: Context, count: Int): RecyclerView =
    RecyclerView(context).apply {
      layoutManager = LinearLayoutManager(context)
      layoutParams = FrameLayout.LayoutParams(e2e.px(300), e2e.px(400))
      adapter =
        object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
          override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            object :
              RecyclerView.ViewHolder(
                redText(parent.context, "").apply {
                  layoutParams = RecyclerView.LayoutParams(MATCH_PARENT, e2e.px(48))
                  setOnClickListener {}
                }
              ) {}

          override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            (holder.itemView as TextView).text = "Row $position"
          }

          override fun getItemCount() = count
        }
    }

  private fun recyclerOfToggles(context: Context, states: List<Boolean>): RecyclerView =
    RecyclerView(context).apply {
      layoutManager = LinearLayoutManager(context)
      layoutParams =
        FrameLayout.LayoutParams(e2e.px(ROW_WIDTH_DP), e2e.px(ROW_HEIGHT_DP * states.size))
      adapter =
        object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
          override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            object :
              RecyclerView.ViewHolder(
                toggle(CheckBox(parent.context), false).apply {
                  layoutParams =
                    RecyclerView.LayoutParams(e2e.px(ROW_WIDTH_DP), e2e.px(ROW_HEIGHT_DP))
                }
              ) {}

          override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            (holder.itemView as CheckBox).isChecked = states[position]
          }

          override fun getItemCount() = states.size
        }
    }

  /**
   * A View that draws a black square, as a custom check glyph, and is neither checkable nor
   * clickable.
   */
  private class DrawnCheck(context: Context) : View(context) {
    private val paint = Paint().apply { color = AndroidColor.BLACK }

    override fun onDraw(canvas: Canvas) {
      val inset = width / 4f
      canvas.drawRect(inset, inset, width - inset, height - inset, paint)
    }
  }

  companion object {
    private const val LABEL = "Wi-Fi"
    private const val LINK_TEXT = "Read the terms of service"
    private const val ROW_WIDTH_DP = 200
    private const val ROW_HEIGHT_DP = 48
    private val RED = TextStyle(color = Color.Red, fontSize = 16.sp)
    private val output = StringBuilder()
    private val problems = ArrayList<String>()

    private val STRATEGIES =
      listOf(
        Strategy("P1-any-overlap") { l, m -> pairByOverlap(l, m, 0f) },
        Strategy("P1-iou-0.5") { l, m -> pairByOverlap(l, m, AspectMatcher.MIN_IOU) },
        Strategy("P2-checkable") { l, m -> matcher(l, m) { "checkable" } },
        Strategy("P2-checkable+actions") { l, m -> matcher(l, m) { AffordanceDiff.content(it) } },
        Strategy("P2-checkable+enabled") { l, m -> matcher(l, m) { it.enabled } },
      )

    private fun matcher(
      legacy: List<AffordanceAspect>,
      migrated: List<AffordanceAspect>,
      content: (AffordanceAspect) -> Any,
    ): List<Pair<Int, Int>> {
      val result = AspectMatcher.match(legacy, migrated, content)
      val pairs = ArrayList<Pair<Int, Int>>()
      for (match in result.matches) {
        pairs += Pair(indexOf(legacy, match.legacy), indexOf(migrated, match.migrated))
      }
      return pairs
    }

    private fun indexOf(aspects: List<AffordanceAspect>, aspect: AffordanceAspect): Int {
      for ((i, candidate) in aspects.withIndex()) if (candidate === aspect) return i
      return -1
    }

    /** Pairs overlapping checkables, larger overlap first, then nearer centers. */
    private fun pairByOverlap(
      legacy: List<AffordanceAspect>,
      migrated: List<AffordanceAspect>,
      minIou: Float,
    ): List<Pair<Int, Int>> {
      class Candidate(val i: Int, val j: Int, val iou: Float, val distance: Float)
      val candidates = ArrayList<Candidate>()
      for (i in legacy.indices) {
        for (j in migrated.indices) {
          val iou = iou(legacy[i].bounds, migrated[j].bounds)
          if (iou <= 0f || iou < minIou) continue
          candidates += Candidate(i, j, iou, centerDistance(legacy[i].bounds, migrated[j].bounds))
        }
      }
      candidates.sortWith(compareBy({ -it.iou }, { it.distance }, { it.i }, { it.j }))
      val legacyPaired = BooleanArray(legacy.size)
      val migratedPaired = BooleanArray(migrated.size)
      val pairs = ArrayList<Pair<Int, Int>>()
      for (c in candidates) {
        if (legacyPaired[c.i] || migratedPaired[c.j]) continue
        legacyPaired[c.i] = true
        migratedPaired[c.j] = true
        pairs += Pair(c.i, c.j)
      }
      pairs.sortBy { it.first }
      return pairs
    }

    private fun iou(a: PxRect, b: PxRect): Float {
      val w = minOf(a.right, b.right) - maxOf(a.left, b.left)
      val h = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
      if (w <= 0f || h <= 0f) return 0f
      val shared = w * h
      return shared / (a.width * a.height + b.width * b.height - shared)
    }

    private fun centerDistance(a: PxRect, b: PxRect): Float {
      val dx = (a.left + a.right - b.left - b.right) / 2f
      val dy = (a.top + a.bottom - b.top - b.bottom) / 2f
      return sqrt(dx * dx + dy * dy)
    }

    @JvmStatic
    @AfterClass
    fun writeOutput() {
      val summary = StringBuilder()
      summary.append("TGX|=== SUMMARY: problems ").append(problems.size).append('\n')
      for (problem in problems) summary.append("TGX|  ").append(problem).append('\n')
      print(summary)
      output.append(summary)
      val dir = System.getenv("TEST_UNDECLARED_OUTPUTS_DIR") ?: return
      File(dir, "toggle_experiment.txt").writeText(output.toString())
    }
  }
}
