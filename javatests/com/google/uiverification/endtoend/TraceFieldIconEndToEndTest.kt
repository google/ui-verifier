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

// Exercises the value-callback TextField and PasswordVisualTransformation overloads.
@file:Suppress("DEPRECATION")

package com.google.uiverification.endtoend

import android.content.res.ColorStateList
import android.graphics.Color as AndroidColor
import android.graphics.Typeface
import android.text.InputType
import android.text.method.PasswordTransformationMethod
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.Fact
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.capture.TraceScenario
import com.google.uiverification.diff.ReportText
import com.google.uiverification.diff.Verdict
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A tap on the password toggle of a field: a `TextInputLayout` whose end icon toggles the password
 * against a Material 3 `TextField` whose trailing icon is an `IconToggleButton`. The View toggle is
 * a sibling of the field, the Compose toggle a layout descendant of it; the target names the
 * toggle's content description, and both touches land on the toggle, which shows the password. A
 * Compose toggle that does nothing is a mutant.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TraceFieldIconEndToEndTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

  private val harness = TraceHarness(rule)

  @Before
  fun setUp() {
    harness.setUp()
  }

  @After
  fun tearDown() {
    harness.tearDown()
  }

  @Test
  fun passwordToggleInsideAField_showsThePasswordOnBoth_andMutantIsCaught() {
    val actions = listOf(UiAction.Toggle(UiTarget(contentDescription = SHOW_PASSWORD)))

    val report = harness.runAndDiff("toggle", actions, { viewField(it) }, { composeField(it) })
    val mutant =
      harness.runAndDiff(
        "toggle",
        actions,
        { viewField(it) },
        { composeField(it, toggles = false) },
      )

    val summary = ReportText.summary(report)
    assertWithMessage(summary).that(report.stop).isNull()
    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.MATCHED)
    val visible = report.steps.single().checks.single { it.dimension == PASSWORD_VISIBLE }
    assertWithMessage(summary).that(visible.legacy).isEqualTo("true")
    val mutantSummary = ReportText.summary(mutant)
    assertWithMessage(mutantSummary).that(mutant.verdict).isEqualTo(Verdict.UNMATCHED)
    val mutantVisible = mutant.steps.single().checks.single { it.dimension == PASSWORD_VISIBLE }
    assertWithMessage(mutantSummary).that(mutantVisible.verdict).isEqualTo(Verdict.UNMATCHED)
  }

  /** An empty filled `TextInputLayout` with a password toggle in black. */
  private fun viewField(activity: ComponentActivity): TraceScenario {
    val layout = TextInputLayout(activity, null, R.attr.textInputFilledStyle)
    val field =
      TextInputEditText(layout.context).apply {
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        // A password input type sets a monospace typeface, whose wider dots the Compose field
        // does not draw; this app keeps the default typeface, as the Compose field does.
        typeface = Typeface.DEFAULT
      }
    layout.hint = LABEL
    layout.addView(field)
    layout.endIconMode = TextInputLayout.END_ICON_PASSWORD_TOGGLE
    layout.setEndIconDrawable(R.drawable.ic_star)
    layout.setEndIconTintList(ColorStateList.valueOf(AndroidColor.BLACK))
    layout.endIconContentDescription = SHOW_PASSWORD
    layout.layoutParams =
      FrameLayout.LayoutParams(harness.px(activity, FIELD_WIDTH_DP), WRAP_CONTENT)
    val root = FrameLayout(activity).apply { addView(layout) }
    return TraceScenario(
      root = harness.mountView(activity, root),
      stateProbe = {
        val visible = field.transformationMethod !is PasswordTransformationMethod
        listOf(Fact(PASSWORD_VISIBLE, visible.toString()))
      },
    )
  }

  /**
   * An empty Material 3 `TextField` whose trailing `IconToggleButton` in black shows the password.
   */
  private fun composeField(activity: ComponentActivity, toggles: Boolean = true): TraceScenario {
    var visible = false
    val root =
      harness.mountCompose(activity) {
        var password by remember { mutableStateOf("") }
        var shown by remember { mutableStateOf(false) }
        TextField(
          value = password,
          onValueChange = { password = it },
          modifier = Modifier.width(FIELD_WIDTH_DP.dp),
          label = { Text(LABEL) },
          singleLine = true,
          visualTransformation =
            if (shown) VisualTransformation.None else PasswordVisualTransformation(),
          trailingIcon = {
            IconToggleButton(
              checked = shown,
              onCheckedChange = {
                if (toggles) {
                  shown = it
                  visible = it
                }
              },
            ) {
              Icon(
                painterResource(R.drawable.ic_star),
                contentDescription = SHOW_PASSWORD,
                tint = Color.Black,
              )
            }
          },
        )
      }
    return TraceScenario(
      root = root,
      stateProbe = { listOf(Fact(PASSWORD_VISIBLE, visible.toString())) },
    )
  }

  private companion object {
    const val LABEL = "Password"
    const val SHOW_PASSWORD = "Show password"
    const val PASSWORD_VISIBLE = "password_visible"
    const val FIELD_WIDTH_DP = 300
  }
}
