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
import android.view.View
import android.view.ViewGroup
import android.widget.Button as AndroidButton
import android.widget.CheckBox as AndroidCheckBox
import android.widget.ImageButton as AndroidImageButton
import android.widget.RadioButton as AndroidRadioButton
import android.widget.Switch as AndroidSwitch
import android.widget.TextView as AndroidTextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button as ComposeButton
import androidx.compose.material3.Checkbox as ComposeCheckbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.RadioButton as ComposeRadioButton
import androidx.compose.material3.Switch as ComposeSwitch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.capture.CaptureExtras
import com.google.uiverification.diff.Category
import com.google.uiverification.diff.DiffConfig
import com.google.uiverification.diff.Verdict
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Experiment: runs scenes of ContentDescriptionExperimentTest, ToggleStateExperimentTest, and
 * affordance pairs in strict accessibility mode.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
open class StrictAccessibilityExperimentTest {

  private lateinit var activity: ComponentActivity
  private lateinit var e2e: EndToEnd
  private val strictConfig = DiffConfig(accessibility = DiffConfig.Mode.STRICT)

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    e2e = EndToEnd(activity, extras = CaptureExtras(accessibility = true))
  }

  enum class Expect {
    EQUIVALENT,
    MUTANT,
  }

  fun runScene(
    name: String,
    expect: Expect,
    legacy: (Context) -> View,
    migrated: @Composable () -> Unit,
  ) {
    val result = e2e.diff(legacy, migrated, config = strictConfig)
    val a11yVerdict = result.report.verdict(Category.ACCESSIBILITY)
    val nonMatched =
      result.report.accessibility
        .flatMap { it.checks }
        .filter { it.verdict != Verdict.MATCHED }
        .map { "${it.dimension}: ${it.verdict}" }
    println("STRICT_A11Y_SCENE | $name | $a11yVerdict | $nonMatched")
    if (expect == Expect.MUTANT) {
      assertThat(a11yVerdict).isEqualTo(Verdict.UNMATCHED)
    } else {
      assertThat(a11yVerdict).isEqualTo(Verdict.MATCHED)
    }
  }

  @Test
  fun experimentRun() {
    println("\n=== STRICT ACCESSIBILITY EXPERIMENT TABLE ===")
    println("| Scene Name | Expected | Strict Verdict | Non-Matched Checks |")
    println("| :--------- | :------- | :------------- | :----------------- |")

    // 1. ContentDescription: ImageButton vs IconButton
    runScene(
      name = "cd_image_button_vs_icon_button",
      expect = Expect.EQUIVALENT,
      legacy = { ctx ->
        AndroidImageButton(ctx).apply {
          contentDescription = "Close"
          layoutParams = ViewGroup.LayoutParams(e2e.px(48), e2e.px(48))
        }
      },
      migrated = {
        IconButton(onClick = {}, modifier = Modifier.size(48.dp)) {
          Icon(Icons.Default.Close, contentDescription = "Close")
        }
      },
    )

    // 2. Mutant: Dropped content description
    runScene(
      name = "cd_mutant_dropped_description",
      expect = Expect.MUTANT,
      legacy = { ctx ->
        AndroidImageButton(ctx).apply {
          contentDescription = "Close"
          layoutParams = ViewGroup.LayoutParams(e2e.px(48), e2e.px(48))
        }
      },
      migrated = {
        IconButton(onClick = {}, modifier = Modifier.size(48.dp)) {
          Icon(Icons.Default.Close, contentDescription = null)
        }
      },
    )

    // 3. Toggle: Checkbox checked
    runScene(
      name = "toggle_checkbox_checked",
      expect = Expect.EQUIVALENT,
      legacy = { ctx ->
        AndroidCheckBox(ctx).apply {
          isChecked = true
          text = "Enable"
        }
      },
      migrated = {
        Row(Modifier.toggleable(value = true, role = Role.Checkbox, onValueChange = {})) {
          ComposeCheckbox(checked = true, onCheckedChange = null)
          Text("Enable")
        }
      },
    )

    // 4. Toggle: Checkbox unchecked
    runScene(
      name = "toggle_checkbox_unchecked",
      expect = Expect.EQUIVALENT,
      legacy = { ctx ->
        AndroidCheckBox(ctx).apply {
          isChecked = false
          text = "Enable"
        }
      },
      migrated = {
        Row(Modifier.toggleable(value = false, role = Role.Checkbox, onValueChange = {})) {
          ComposeCheckbox(checked = false, onCheckedChange = null)
          Text("Enable")
        }
      },
    )

    // 5. Toggle: Switch checked
    runScene(
      name = "toggle_switch_checked",
      expect = Expect.EQUIVALENT,
      legacy = { ctx ->
        AndroidSwitch(ctx).apply {
          isChecked = true
          text = "Wi-Fi"
        }
      },
      migrated = {
        Row(Modifier.toggleable(value = true, role = Role.Switch, onValueChange = {})) {
          Text("Wi-Fi")
          ComposeSwitch(checked = true, onCheckedChange = null)
        }
      },
    )

    // 6. Toggle: RadioButton checked
    runScene(
      name = "toggle_radio_checked",
      expect = Expect.EQUIVALENT,
      legacy = { ctx ->
        AndroidRadioButton(ctx).apply {
          isChecked = true
          text = "Option"
        }
      },
      migrated = {
        Row(Modifier.selectable(selected = true, role = Role.RadioButton, onClick = {})) {
          ComposeRadioButton(selected = true, onClick = null)
          Text("Option")
        }
      },
    )

    // 7. Mutant: RadioButton checked vs unchecked
    runScene(
      name = "toggle_mutant_radio_state_diverged",
      expect = Expect.MUTANT,
      legacy = { ctx ->
        AndroidRadioButton(ctx).apply {
          isChecked = true
          text = "Option"
        }
      },
      migrated = {
        Row(Modifier.selectable(selected = false, role = Role.RadioButton, onClick = {})) {
          ComposeRadioButton(selected = false, onClick = null)
          Text("Option")
        }
      },
    )

    // 8. Affordance: Button vs Button
    runScene(
      name = "affordance_button_vs_button",
      expect = Expect.EQUIVALENT,
      legacy = { ctx ->
        AndroidButton(ctx).apply {
          text = "Submit"
          isAllCaps = false
        }
      },
      migrated = { ComposeButton(onClick = {}) { Text("Submit") } },
    )

    // 9. Mutant: Button vs Box without role
    runScene(
      name = "affordance_mutant_button_role_dropped",
      expect = Expect.MUTANT,
      legacy = { ctx ->
        AndroidButton(ctx).apply {
          text = "Submit"
          isAllCaps = false
        }
      },
      migrated = { Box(Modifier.clickable(onClick = {})) { Text("Submit") } },
    )

    // 10. Mutant: Heading added
    runScene(
      name = "heading_mutant_added",
      expect = Expect.MUTANT,
      legacy = { ctx -> AndroidTextView(ctx).apply { text = "Section Title" } },
      migrated = { Text("Section Title", modifier = Modifier.semantics { heading() }) },
    )
  }
}
