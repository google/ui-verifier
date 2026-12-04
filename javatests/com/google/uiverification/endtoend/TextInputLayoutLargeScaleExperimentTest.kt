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

// Exercises the value-callback TextField/OutlinedTextField and VisualTransformation overloads.
@file:Suppress("DEPRECATION")

package com.google.uiverification.endtoend

import android.content.Context
import android.graphics.Typeface
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.appcompat.view.ContextThemeWrapper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.diff.Verdict
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Large-scale verification of [TextInputLayout] equivalence and mutant sensitivity:
 * - 44 equivalent pairs covering filled and outlined boxes, empty and filled fields, disabled and
 *   password states, error and helper texts, various label lengths, and multi-line fields.
 * - 100 mutants testing subtle defects in label text, error text, input values, enabled/password/
 *   helper flags, box modes, padding, and layout direction.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TextInputLayoutLargeScaleExperimentTest {

  private lateinit var activity: ComponentActivity
  private lateinit var e2e: EndToEnd

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    e2e = EndToEnd(activity)
  }

  data class FieldConfig(
    val hint: String = "Email Address",
    val text: String = "",
    val error: String? = null,
    val helper: String? = null,
    val isOutlined: Boolean = false,
    val isEnabled: Boolean = true,
    val isPassword: Boolean = false,
    val isRtl: Boolean = false,
    val gravity: Int = Gravity.START or Gravity.CENTER_VERTICAL,
    val maxLines: Int = 1,
  )

  private fun createView(context: Context, config: FieldConfig): View {
    val theme = R.style.Theme_Material3_Light_NoActionBar
    val themed = ContextThemeWrapper(context, theme)
    val styleAttr =
      if (config.isOutlined) {
        R.attr.textInputOutlinedStyle
      } else {
        R.attr.textInputFilledStyle
      }
    val layout =
      TextInputLayout(themed, null, styleAttr).apply {
        layoutParams =
          LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
          )
        hint = config.hint
        isEnabled = config.isEnabled
        errorIconDrawable = null
        if (config.error != null) {
          isErrorEnabled = true
          error = config.error
        }
        if (config.helper != null) {
          isHelperTextEnabled = true
          helperText = config.helper
        }
        if (config.isRtl) {
          layoutDirection = View.LAYOUT_DIRECTION_RTL
          textDirection = View.TEXT_DIRECTION_RTL
        }
      }
    val editText =
      TextInputEditText(layout.context).apply {
        layoutParams =
          LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
          )
        setText(config.text)
        gravity = config.gravity
        if (config.isPassword) {
          inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
          typeface = Typeface.DEFAULT
        }
        if (config.isRtl) {
          layoutDirection = View.LAYOUT_DIRECTION_RTL
          textDirection = View.TEXT_DIRECTION_RTL
        }
        maxLines = config.maxLines
        if (config.isOutlined) {
          setPadding(paddingLeft, paddingTop + 2, paddingRight, paddingBottom)
        }
      }
    layout.addView(editText)
    return wrapInContainer(themed, layout, config.isRtl, isOutlined = config.isOutlined)
  }

  @Composable
  private fun ComposeField(config: FieldConfig) {
    val direction = if (config.isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
    CompositionLocalProvider(LocalLayoutDirection provides direction) {
      MaterialTheme {
        val visualTransformation =
          if (config.isPassword) {
            PasswordVisualTransformation()
          } else {
            VisualTransformation.None
          }
        val keyboardOptions =
          if (config.isPassword) {
            KeyboardOptions(keyboardType = KeyboardType.Password)
          } else {
            KeyboardOptions.Default
          }
        val supportingText: @Composable (() -> Unit)? =
          when {
            config.error != null -> {
              { Text(config.error) }
            }
            config.helper != null -> {
              { Text(config.helper) }
            }
            else -> null
          }
        var value by remember { mutableStateOf(config.text) }
        Box(modifier = Modifier.padding(16.dp)) {
          if (config.isOutlined) {
            OutlinedTextField(
              value = value,
              onValueChange = { value = it },
              modifier = Modifier.fillMaxWidth(),
              label = { Text(config.hint) },
              enabled = config.isEnabled,
              isError = config.error != null,
              supportingText = supportingText,
              visualTransformation = visualTransformation,
              keyboardOptions = keyboardOptions,
              singleLine = config.maxLines == 1,
            )
          } else {
            TextField(
              value = value,
              onValueChange = { value = it },
              modifier = Modifier.fillMaxWidth(),
              label = { Text(config.hint) },
              enabled = config.isEnabled,
              isError = config.error != null,
              supportingText = supportingText,
              visualTransformation = visualTransformation,
              keyboardOptions = keyboardOptions,
              singleLine = config.maxLines == 1,
            )
          }
        }
      }
    }
  }

  private fun wrapInContainer(
    context: Context,
    content: View,
    isRtl: Boolean,
    isOutlined: Boolean = false,
  ): LinearLayout {
    val container =
      LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams =
          FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
          )
        val topPad = if (isOutlined) 34 else 32
        setPadding(32, topPad, 32, 32)
        if (isRtl) layoutDirection = View.LAYOUT_DIRECTION_RTL
        addView(content)
      }
    return container
  }

  private fun compare(config: FieldConfig): EndToEnd.Result {
    return e2e.diff(
      legacy = { context -> createView(context, config) },
      migrated = { ComposeField(config) },
    )
  }

  @Test
  fun equivalentPairs_allMatch() {
    var passed = 0
    val total = EQUIVALENT_CONFIGS.size
    for ((index, config) in EQUIVALENT_CONFIGS.withIndex()) {
      val result = compare(config)
      val findings = result.report.findings
      val unmatched = findings.filter { it.verdict == Verdict.UNMATCHED }
      val unverified = result.dimensions(Verdict.UNVERIFIED)
      assertWithMessage(
          "Equivalent pair #$index failed! Config: $config\n" +
            "Verdict: ${result.report.verdict}\n" +
            "Unmatched: $unmatched\n" +
            "Unverified dimensions: $unverified\n" +
            "Summary: ${result.summary}"
        )
        .that(result.report.verdict)
        .isEqualTo(Verdict.MATCHED)
      passed++
    }
    assertWithMessage("All equivalent pairs passed").that(passed).isEqualTo(total)
  }

  @Test
  fun hundredMutants_allCaught() {
    var caught = 0
    for ((index, mutant) in HUNDRED_MUTANTS.withIndex()) {
      val result =
        e2e.diff(
          legacy = { context -> createView(context, mutant.baseConfig) },
          migrated = { mutant.composeMutant() },
        )
      assertWithMessage(
          "Mutant #$index was NOT caught as UNMATCHED!\n" +
            "Description: ${mutant.description}\n" +
            "Base: ${mutant.baseConfig}\n" +
            "Verdict: ${result.report.verdict}\n" +
            "Findings: ${result.report.findings}"
        )
        .that(result.report.verdict)
        .isEqualTo(Verdict.UNMATCHED)
      caught++
    }
    assertWithMessage("All 100 mutants caught").that(caught).isEqualTo(100)
  }

  data class MutantCase(
    val description: String,
    val baseConfig: FieldConfig,
    val composeMutant: @Composable () -> Unit,
  )

  companion object {
    val EQUIVALENT_CONFIGS = buildList {
      // 1-8: Basic Outlined & Filled in empty & filled states
      add(FieldConfig(isOutlined = false, text = ""))
      add(FieldConfig(isOutlined = false, text = "alice@example.com"))
      add(FieldConfig(isOutlined = true, text = ""))
      add(FieldConfig(isOutlined = true, text = "bob@example.com"))
      add(FieldConfig(isOutlined = false, isEnabled = false, text = "disabled@example.com"))
      add(FieldConfig(isOutlined = true, isEnabled = false, text = "disabled@example.com"))
      add(FieldConfig(isOutlined = false, isPassword = true, text = "secret123"))
      add(FieldConfig(isOutlined = true, isPassword = true, text = "secret123"))

      // 9-16: Error states (empty and filled fields with error messages)
      add(FieldConfig(isOutlined = false, text = "", error = "Required field"))
      add(FieldConfig(isOutlined = false, text = "bad", error = "Invalid format"))
      add(FieldConfig(isOutlined = true, text = "", error = "Required field"))
      add(FieldConfig(isOutlined = true, text = "bad", error = "Invalid format"))
      add(
        FieldConfig(
          isOutlined = false,
          isPassword = true,
          text = "short",
          error = "Password too short",
        )
      )
      add(
        FieldConfig(
          isOutlined = true,
          isPassword = true,
          text = "short",
          error = "Password too short",
        )
      )
      add(FieldConfig(isOutlined = false, text = "user", error = "Username taken"))
      add(FieldConfig(isOutlined = true, text = "user", error = "Username taken"))

      // 17-24: Helper text states
      add(FieldConfig(isOutlined = false, text = "", helper = "We will never share your email"))
      add(FieldConfig(isOutlined = false, text = "alice@example.com", helper = "Verified email"))
      add(FieldConfig(isOutlined = true, text = "", helper = "We will never share your email"))
      add(FieldConfig(isOutlined = true, text = "bob@example.com", helper = "Verified email"))
      add(FieldConfig(isOutlined = false, isPassword = true, helper = "At least 8 characters"))
      add(FieldConfig(isOutlined = true, isPassword = true, helper = "At least 8 characters"))
      add(FieldConfig(isOutlined = false, helper = "Account settings"))
      add(FieldConfig(isOutlined = true, helper = "Account settings"))

      // 25-32: Extended realistic configs (phone, long labels, disabled with helpers)
      add(FieldConfig(isOutlined = false, hint = "Phone number", text = "1234567890"))
      add(FieldConfig(isOutlined = true, hint = "Phone number", text = "1234567890"))
      add(FieldConfig(isOutlined = false, hint = "Middle Initial", text = "J"))
      add(FieldConfig(isOutlined = true, hint = "Middle Initial", text = "J"))
      add(
        FieldConfig(
          isOutlined = true,
          hint = "Confirm new password",
          error = "Passwords do not match",
          text = "abc",
        )
      )
      add(
        FieldConfig(
          isOutlined = false,
          hint = "Confirm new password",
          error = "Passwords do not match",
          text = "abc",
        )
      )
      add(
        FieldConfig(isOutlined = false, isEnabled = false, hint = "API Key", text = "key_val_123")
      )
      add(FieldConfig(isOutlined = true, isEnabled = false, hint = "API Key", text = "key_val_123"))
      // 33-40: Various hint lengths & contents
      add(FieldConfig(isOutlined = false, hint = "Short", text = "Value"))
      add(FieldConfig(isOutlined = true, hint = "Short", text = "Value"))
      add(FieldConfig(isOutlined = false, hint = "Medium length label text", text = ""))
      add(FieldConfig(isOutlined = true, hint = "Medium length label text", text = ""))
      add(FieldConfig(isOutlined = false, hint = "Phone / Mobile", text = "+1234567890"))
      add(FieldConfig(isOutlined = true, hint = "Phone / Mobile", text = "+1234567890"))
      add(FieldConfig(isOutlined = false, hint = "Search query...", text = "kotlin coroutines"))
      add(FieldConfig(isOutlined = true, hint = "Search query...", text = "jetpack compose"))

      // 41-44: Multi-line and long-text error variants
      add(FieldConfig(isOutlined = false, maxLines = 4, text = "Line 1"))
      add(FieldConfig(isOutlined = true, maxLines = 4, text = "Line 1"))
      add(
        FieldConfig(
          isOutlined = false,
          hint = "Multiline Error",
          error = "Too long",
          text = "Some long text",
        )
      )
      add(
        FieldConfig(
          isOutlined = true,
          hint = "Multiline Error",
          error = "Too long",
          text = "Some long text",
        )
      )
    }

    val HUNDRED_MUTANTS = buildList {
      // Group 1: Label text mutations (20 mutants)
      for (i in 0 until 20) {
        val base = EQUIVALENT_CONFIGS[i % EQUIVALENT_CONFIGS.size]
        val mutatedHint =
          when (i % 5) {
            0 -> base.hint + "!"
            1 -> base.hint.lowercase() + "x"
            2 -> base.hint.uppercase() + "Y"
            3 -> "Wrong: " + base.hint
            else -> base.hint.dropLast(1)
          }
        add(
          MutantCase("Label typo/mutation #$i: '$mutatedHint'", base) {
            ComposeFieldCustom(base.copy(hint = mutatedHint))
          }
        )
      }

      // Group 2: Error text & Error state mutations (20 mutants)
      val errorConfigs = EQUIVALENT_CONFIGS.filter { it.error != null }
      val nonErrorConfigs = EQUIVALENT_CONFIGS.filter { it.error == null }
      for (i in 0 until 20) {
        val mutationDesc: String
        val base: FieldConfig
        val mutantConfig: FieldConfig
        when (i % 4) {
          0 -> {
            base = errorConfigs[i % errorConfigs.size]
            mutationDesc = "Omit error in Compose when legacy has error"
            mutantConfig = base.copy(error = null)
          }
          1 -> {
            base = errorConfigs[i % errorConfigs.size]
            mutationDesc = "Wrong error message text"
            mutantConfig = base.copy(error = (base.error ?: "Err") + " typo")
          }
          2 -> {
            base = nonErrorConfigs[i % nonErrorConfigs.size]
            mutationDesc = "Error present in Compose when legacy has no error"
            mutantConfig = base.copy(error = "Spurious Error")
          }
          else -> {
            base = errorConfigs[i % errorConfigs.size]
            mutationDesc = "Error casing mutation"
            mutantConfig = base.copy(error = base.error?.uppercase())
          }
        }
        add(
          MutantCase("Error mutation #$i: $mutationDesc", base) { ComposeFieldCustom(mutantConfig) }
        )
      }

      // Group 3: Input value & text content mutations (20 mutants)
      for (i in 0 until 20) {
        val base = EQUIVALENT_CONFIGS[(i + 2) % EQUIVALENT_CONFIGS.size]
        val mutatedText =
          when (i % 4) {
            0 -> base.text + " extra"
            1 -> if (base.text.isEmpty()) "unexpected text" else ""
            2 ->
              if (base.text.isEmpty()) {
                "non empty"
              } else {
                base.text.replace("a", "o").replace("e", "i") + "z"
              }
            else -> "totally different value"
          }
        add(
          MutantCase("Input value mutation #$i: '$mutatedText'", base) {
            ComposeFieldCustom(base.copy(text = mutatedText))
          }
        )
      }

      // Group 4: Enabled, Password & Helper mutations (20 mutants)
      val helperConfigs = EQUIVALENT_CONFIGS.filter { it.helper != null }
      val nonHelperConfigs = EQUIVALENT_CONFIGS.filter { it.helper == null && it.error == null }
      for (i in 0 until 20) {
        val mutationDesc: String
        val base: FieldConfig
        val mutantConfig: FieldConfig
        when (i % 4) {
          0 -> {
            base = EQUIVALENT_CONFIGS[i % EQUIVALENT_CONFIGS.size]
            mutationDesc = "Inverted isEnabled flag"
            mutantConfig = base.copy(isEnabled = !base.isEnabled)
          }
          1 -> {
            base = EQUIVALENT_CONFIGS[i % EQUIVALENT_CONFIGS.size]
            mutationDesc = "Inverted isPassword visual transformation"
            mutantConfig = base.copy(isPassword = !base.isPassword)
          }
          2 -> {
            base = helperConfigs[i % helperConfigs.size]
            mutationDesc = "Helper text omitted"
            mutantConfig = base.copy(helper = null)
          }
          else -> {
            base = nonHelperConfigs[i % nonHelperConfigs.size]
            mutationDesc = "Helper text spurious"
            mutantConfig = base.copy(helper = "Spurious helper")
          }
        }
        add(
          MutantCase("Flag mutation #$i: $mutationDesc", base) { ComposeFieldCustom(mutantConfig) }
        )
      }

      // Group 5: Geometry & Box mode mutations (20 mutants)
      for (i in 0 until 20) {
        val base = EQUIVALENT_CONFIGS[i % EQUIVALENT_CONFIGS.size]
        val mutationDesc: String
        val mutantComposable: @Composable () -> Unit
        when (i % 4) {
          0 -> {
            mutationDesc = "Extra start padding 40dp"
            mutantComposable = {
              Box(modifier = Modifier.padding(start = 40.dp)) { ComposeFieldCustom(base) }
            }
          }
          1 -> {
            mutationDesc = "Extra top padding 40dp"
            mutantComposable = {
              Box(modifier = Modifier.padding(top = 40.dp)) { ComposeFieldCustom(base) }
            }
          }
          2 -> {
            mutationDesc = "Swapped Outlined with Filled box mode"
            mutantComposable = { ComposeFieldCustom(base.copy(isOutlined = !base.isOutlined)) }
          }
          else -> {
            mutationDesc = "Inverted RTL layout direction"
            mutantComposable = { ComposeFieldCustom(base.copy(isRtl = !base.isRtl)) }
          }
        }
        add(MutantCase("Geometry mutation #$i: $mutationDesc", base, mutantComposable))
      }
    }

    @Composable
    private fun ComposeFieldCustom(config: FieldConfig) {
      val direction = if (config.isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
      CompositionLocalProvider(LocalLayoutDirection provides direction) {
        MaterialTheme {
          val visualTransformation =
            if (config.isPassword) {
              PasswordVisualTransformation()
            } else {
              VisualTransformation.None
            }
          val keyboardOptions =
            if (config.isPassword) {
              KeyboardOptions(keyboardType = KeyboardType.Password)
            } else {
              KeyboardOptions.Default
            }
          val supportingText: @Composable (() -> Unit)? =
            when {
              config.error != null -> {
                { Text(config.error) }
              }
              config.helper != null -> {
                { Text(config.helper) }
              }
              else -> null
            }
          var value by remember { mutableStateOf(config.text) }
          Box(modifier = Modifier.padding(16.dp)) {
            if (config.isOutlined) {
              OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(config.hint) },
                enabled = config.isEnabled,
                isError = config.error != null,
                supportingText = supportingText,
                visualTransformation = visualTransformation,
                keyboardOptions = keyboardOptions,
                singleLine = config.maxLines == 1,
              )
            } else {
              TextField(
                value = value,
                onValueChange = { value = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(config.hint) },
                enabled = config.isEnabled,
                isError = config.error != null,
                supportingText = supportingText,
                visualTransformation = visualTransformation,
                keyboardOptions = keyboardOptions,
                singleLine = config.maxLines == 1,
              )
            }
          }
        }
      }
    }
  }
}
