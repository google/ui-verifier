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

package com.google.uiverification.testkit

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.os.Looper
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.AffordanceAspect
import com.google.uiverification.aspect.AffordanceAspect.InputConstraint
import com.google.uiverification.aspect.CaptureFiles
import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.capture.ActionExecutor
import com.google.uiverification.capture.ScreenCapture
import com.google.uiverification.capture.ScreenSettle
import com.google.uiverification.diff.EditValueDictionary
import com.google.uiverification.diff.EquivalenceMatcher
import com.google.uiverification.diff.ReportText
import com.google.uiverification.diff.Verdict
import java.io.File
import kotlin.math.roundToInt
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

/**
 * End-to-end verification of InputType-aware automatic input synthesis (overview.md R1,
 * docs/edit_values.md):
 * 1. `ViewAffordanceCapture` maps public `TextView.inputType` / `AccessibilityNodeInfo.inputType`
 *    flags to [InputConstraint].
 * 2. Automatic exploration of a legacy `EditText(TYPE_CLASS_NUMBER | TYPE_NUMBER_FLAG_DECIMAL |
 *    TYPE_NUMBER_FLAG_SIGNED)` synthesizes and keeps pure-invalid constraint probes (`"abc"`)
 *    without manual `inputCases()` and without blowing up trace count.
 * 3. Unfiltered Compose fields are caught as `UNMATCHED` automatically; an idiomatic Compose
 *    reject-on-invalid numeric guard (`if (it.isEmpty() || it.toDoubleOrNull() != null) value =
 *    it`) passes as `MATCHED` (0% FA).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InputTypeSynthesisTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
  @get:Rule val folder = TemporaryFolder()

  @After
  fun clearProperties() {
    System.clearProperty(VerifierCapture.AUTOTRACES_PROPERTY)
    System.clearProperty(VerifierCapture.BASELINE_DIRECTORY_PROPERTY)
  }

  @Test
  fun viewAffordanceCapture_recordsInputConstraintFromPublicInputType() {
    val cases =
      listOf(
        InputType.TYPE_CLASS_TEXT to null,
        InputType.TYPE_CLASS_NUMBER to InputConstraint.NUMBER,
        (InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED) to
          InputConstraint.NUMBER_SIGNED,
        (InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL) to
          InputConstraint.NUMBER_DECIMAL,
        (InputType.TYPE_CLASS_NUMBER or
          InputType.TYPE_NUMBER_FLAG_DECIMAL or
          InputType.TYPE_NUMBER_FLAG_SIGNED) to InputConstraint.NUMBER_SIGNED_DECIMAL,
        (InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD) to null,
        InputType.TYPE_CLASS_PHONE to InputConstraint.PHONE,
      )
    for ((inputType, expected) in cases) {
      val controller = Robolectric.buildActivity(ComponentActivity::class.java)
      val activity = controller.setup().get()
      try {
        val field =
          EditText(activity).apply {
            hint = "Value"
            this.inputType = inputType
          }
        activity.setContentView(field)
        ScreenSettle.settle(
          activity.window.decorView,
          idle = { shadowOf(Looper.getMainLooper()).idle() },
        )
        val captured = ScreenCapture.capture(activity.window.decorView)
        val aff = captured.state.aspects.filterIsInstance<AffordanceAspect>().single()
        assertWithMessage("inputType=0x${inputType.toString(16)}")
          .that(aff.inputConstraint)
          .isEqualTo(expected)
      } finally {
        controller.pause().stop().destroy()
      }
    }
  }

  @Test
  fun signedDecimalEditText_catchesUnfilteredCompose_andMatchesIdiomaticRejectGuard() {
    val capture = VerifierCapture(rule)
    val profile = DisplayProfile.PHONE_COMPACT
    val legacyDir = File(folder.root, "legacy")

    // 1. Explore legacy EditText with autoTraces=true and NO manual inputCases() or editValues().
    System.setProperty(VerifierCapture.AUTOTRACES_PROPERTY, VerifierCapture.EXPLORE)
    capture.capture(NumericFieldSeam(NumericFieldFixtureActivity.LEGACY), legacyDir)

    val legacyTraces = checkNotNull(CaptureFiles.read(legacyDir)[profile]).traces
    // Budget check: constraint probes stay concise and do not explode trace count.
    assertThat(legacyTraces.size).isAtMost(10)

    val probedInputs = mutableListOf<String>()
    val legacySettledByInput = LinkedHashMap<String, List<String>>()
    for (trace in legacyTraces) {
      for (step in trace.steps) {
        val action = step.action
        if (action is UiAction.SetText) {
          probedInputs.add(action.text)
          val texts =
            step.settled?.state?.aspects?.filterIsInstance<TextAspect>()?.map { it.text }.orEmpty()
          legacySettledByInput[action.text] = texts
        }
      }
    }
    val expectedConstraints =
      EditValueDictionary.constraintValues(InputConstraint.NUMBER_SIGNED_DECIMAL)
    for (v in expectedConstraints) {
      assertWithMessage("synthesized traces should include constraint probe '$v'")
        .that(probedInputs)
        .contains(v)
    }
    // Verify DigitsKeyListener strips pure-invalid "abc" to "" (leaving no typed text).
    assertThat(legacySettledByInput["abc"]).doesNotContain("abc")
    assertThat(legacySettledByInput[EditValueDictionary.DIGITS])
      .contains(EditValueDictionary.DIGITS)

    // 2. Unfiltered Compose OutlinedTextField (KeyboardType.Decimal) -> UNMATCHED automatically.
    System.clearProperty(VerifierCapture.AUTOTRACES_PROPERTY)
    System.setProperty(VerifierCapture.BASELINE_DIRECTORY_PROPERTY, legacyDir.path)

    val unfilteredOutlinedDir = File(folder.root, "unfiltered_outlined")
    capture.capture(
      NumericFieldSeam(NumericFieldFixtureActivity.COMPOSE_OUTLINED_UNFILTERED),
      unfilteredOutlinedDir,
    )
    val unfilteredOutlinedReport = EquivalenceMatcher.match(legacyDir, unfilteredOutlinedDir)
    assertThat(unfilteredOutlinedReport.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(checkNotNull(unfilteredOutlinedReport.traces[profile]).verdict)
      .isEqualTo(Verdict.UNMATCHED)

    // 3. Unfiltered BasicTextField (matching legacy layout/style) -> UNMATCHED on traces.
    val unfilteredBasicDir = File(folder.root, "unfiltered_basic")
    capture.capture(
      NumericFieldSeam(NumericFieldFixtureActivity.COMPOSE_BASIC_UNFILTERED),
      unfilteredBasicDir,
    )
    val unfilteredBasicReport = EquivalenceMatcher.match(legacyDir, unfilteredBasicDir)
    assertThat(unfilteredBasicReport.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(checkNotNull(unfilteredBasicReport.traces[profile]).verdict)
      .isEqualTo(Verdict.UNMATCHED)

    // 4. Idiomatic Compose reject-on-invalid numeric guard (toDoubleOrNull(), NOT a custom
    //    char-stripper!) -> MATCHED (0% FA!).
    val idiomaticDir = File(folder.root, "idiomatic_reject_guard")
    capture.capture(
      NumericFieldSeam(NumericFieldFixtureActivity.COMPOSE_BASIC_IDIOMATIC_REJECT),
      idiomaticDir,
    )
    val idiomaticReport = EquivalenceMatcher.match(legacyDir, idiomaticDir)
    val screenSummary = ReportText.summary(checkNotNull(idiomaticReport.screens.reports[profile]))
    val idiomaticTraces = checkNotNull(idiomaticReport.traces[profile])
    val traceSummary =
      idiomaticTraces.reports.joinToString("\n") {
        "${it.name}: ${it.verdict}\n${ReportText.summary(it)}"
      }
    assertWithMessage("$screenSummary\n$traceSummary")
      .that(idiomaticReport.verdict)
      .isEqualTo(Verdict.MATCHED)
    assertWithMessage("$screenSummary\n$traceSummary")
      .that(idiomaticTraces.verdict)
      .isEqualTo(Verdict.MATCHED)
  }

  @Test
  fun actionExecutor_stripsAllPureInvalidConstraintProbesToEmpty_andPreservesNumberPasswordMasking() {
    val cases =
      listOf(
        Triple(InputType.TYPE_CLASS_NUMBER, "abc", ""),
        Triple(InputType.TYPE_CLASS_NUMBER, ".", ""),
        Triple(InputType.TYPE_CLASS_NUMBER, "-", ""),
        Triple(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED, "abc", ""),
        Triple(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED, ".", ""),
        Triple(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL, "abc", ""),
        Triple(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL, "-", ""),
        Triple(
          InputType.TYPE_CLASS_NUMBER or
            InputType.TYPE_NUMBER_FLAG_SIGNED or
            InputType.TYPE_NUMBER_FLAG_DECIMAL,
          "abc",
          "",
        ),
        Triple(InputType.TYPE_CLASS_PHONE, "xyz", ""),
      )
    val idle = { shadowOf(Looper.getMainLooper()).idle() }
    val clock = VerifierCapture(rule).clock
    for ((inputType, typed, expected) in cases) {
      val controller = Robolectric.buildActivity(ComponentActivity::class.java)
      val activity = controller.setup().get()
      try {
        val field =
          EditText(activity).apply {
            hint = "Value"
            this.inputType = inputType
          }
        activity.setContentView(field)
        ScreenSettle.settle(activity.window.decorView, idle = idle)
        ActionExecutor.execute(
          activity.window.decorView,
          UiAction.SetText(UiTarget(hint = "Value"), typed),
          clock = clock,
        )
        ScreenSettle.settle(activity.window.decorView, idle = idle)
        assertWithMessage("inputType=0x${inputType.toString(16)} typed='$typed'")
          .that(field.text.toString())
          .isEqualTo(expected)
      } finally {
        controller.pause().stop().destroy()
      }
    }

    // Numeric PIN password field stays on ACTION_SET_TEXT (no 1-char reveal span).
    val controller = Robolectric.buildActivity(ComponentActivity::class.java)
    val activity = controller.setup().get()
    try {
      val pin =
        EditText(activity).apply {
          hint = "PIN"
          inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
      activity.setContentView(pin)
      ScreenSettle.settle(activity.window.decorView, idle = idle)
      ActionExecutor.execute(
        activity.window.decorView,
        UiAction.SetText(UiTarget(hint = "PIN"), "9"),
        clock = clock,
      )
      ScreenSettle.settle(activity.window.decorView, idle = idle)
      val captured = ScreenCapture.capture(activity.window.decorView)
      val drawn = captured.state.aspects.filterIsInstance<TextAspect>().map { it.text }
      assertThat(drawn).contains("\u2022")
      assertThat(drawn).doesNotContain("9")
    } finally {
      controller.pause().stop().destroy()
    }
  }

  @Test
  fun constrainedFieldAtDepthGreaterThanZero_isSynthesizedInDepthAndEdgesModes() {
    val capture = VerifierCapture(rule)
    val seam = NumericFieldSeam(NumericFieldFixtureActivity.LEGACY_REVEALED_AT_DEPTH_1)
    val exploration = capture.explore(seam, maxDepth = 2)
    val expected = EditValueDictionary.constraintValues(InputConstraint.NUMBER_SIGNED_DECIMAL)

    for (mode in listOf(SynthesisMode.DEPTH, SynthesisMode.EDGES)) {
      val synthesized =
        TraceSynthesizer.cover(exploration, options = SynthesisOptions(mode = mode))
      val inputs = mutableListOf<String>()
      for (trace in synthesized.chained) {
        for (action in trace.actions) {
          if (action is UiAction.SetText) inputs.add(action.text)
        }
      }
      for (v in expected) {
        assertWithMessage("mode=$mode should include depth-1 constraint probe '$v'")
          .that(inputs)
          .contains(v)
      }
    }
  }

  @Test
  fun allFiveInputConstraints_idiomaticRejectMatches_andSpecificMutantsAreCaught() {
    val capture = VerifierCapture(rule)
    val profile = DisplayProfile.PHONE_COMPACT

    data class ConstraintCase(
      val name: String,
      val inputType: Int,
      val idiomaticVariant: String,
      val extraMutants: List<Pair<String, String>> = emptyList(),
    )

    val cases =
      listOf(
        ConstraintCase(
          name = "number",
          inputType = InputType.TYPE_CLASS_NUMBER,
          idiomaticVariant = NumericFieldFixtureActivity.COMPOSE_IDIOMATIC_NUMBER,
          extraMutants =
            listOf(
              "accepts_dot" to NumericFieldFixtureActivity.COMPOSE_MUTANT_ACCEPTS_DOT,
              "accepts_minus" to NumericFieldFixtureActivity.COMPOSE_MUTANT_ACCEPTS_MINUS,
            ),
        ),
        ConstraintCase(
          name = "number_signed",
          inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED,
          idiomaticVariant = NumericFieldFixtureActivity.COMPOSE_IDIOMATIC_NUMBER_SIGNED,
          extraMutants =
            listOf("accepts_dot" to NumericFieldFixtureActivity.COMPOSE_MUTANT_ACCEPTS_DOT),
        ),
        ConstraintCase(
          name = "number_decimal",
          inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL,
          idiomaticVariant = NumericFieldFixtureActivity.COMPOSE_IDIOMATIC_NUMBER_DECIMAL,
          extraMutants =
            listOf("accepts_minus" to NumericFieldFixtureActivity.COMPOSE_MUTANT_ACCEPTS_MINUS),
        ),
        ConstraintCase(
          name = "number_signed_decimal",
          inputType =
            InputType.TYPE_CLASS_NUMBER or
              InputType.TYPE_NUMBER_FLAG_SIGNED or
              InputType.TYPE_NUMBER_FLAG_DECIMAL,
          idiomaticVariant = NumericFieldFixtureActivity.COMPOSE_BASIC_IDIOMATIC_REJECT,
        ),
        ConstraintCase(
          name = "phone",
          inputType = InputType.TYPE_CLASS_PHONE,
          idiomaticVariant = NumericFieldFixtureActivity.COMPOSE_IDIOMATIC_PHONE,
        ),
      )

    for (c in cases) {
      val legacyDir = File(folder.root, "legacy_${c.name}")
      System.setProperty(VerifierCapture.AUTOTRACES_PROPERTY, VerifierCapture.EXPLORE)
      System.clearProperty(VerifierCapture.BASELINE_DIRECTORY_PROPERTY)
      capture.capture(NumericFieldSeam(NumericFieldFixtureActivity.LEGACY, c.inputType), legacyDir)

      System.clearProperty(VerifierCapture.AUTOTRACES_PROPERTY)
      System.setProperty(VerifierCapture.BASELINE_DIRECTORY_PROPERTY, legacyDir.path)

      // 1. Idiomatic Compose reject-on-invalid -> MATCHED (0% FA).
      val idiomaticDir = File(folder.root, "idiomatic_${c.name}")
      capture.capture(NumericFieldSeam(c.idiomaticVariant, c.inputType), idiomaticDir)
      val idiomaticReport = EquivalenceMatcher.match(legacyDir, idiomaticDir)
      val idiomaticTraces = checkNotNull(idiomaticReport.traces[profile])
      assertWithMessage(
          "case=${c.name} idiomatic reject must MATCH\n" +
            idiomaticTraces.reports.joinToString("\n") {
              "${it.name}: ${it.verdict}\n${ReportText.summary(it)}"
            }
        )
        .that(idiomaticReport.overall)
        .isEqualTo(Verdict.MATCHED)
      assertWithMessage("case=${c.name} idiomatic traces must MATCH")
        .that(idiomaticTraces.developerVerdict)
        .isEqualTo(Verdict.MATCHED)

      // 2. Unfiltered Compose -> UNMATCHED (mutant caught).
      val unfilteredDir = File(folder.root, "unfiltered_${c.name}")
      capture.capture(
        NumericFieldSeam(NumericFieldFixtureActivity.COMPOSE_BASIC_UNFILTERED, c.inputType),
        unfilteredDir,
      )
      val unfilteredReport = EquivalenceMatcher.match(legacyDir, unfilteredDir)
      assertWithMessage("case=${c.name} unfiltered mutant must be UNMATCHED")
        .that(unfilteredReport.overall)
        .isEqualTo(Verdict.UNMATCHED)

      // 3. Constraint-specific mutants (e.g. NUMBER accepting "." or "-", NUMBER_DECIMAL accepting
      //    "-") -> UNMATCHED.
      for ((mutantName, mutantVariant) in c.extraMutants) {
        val mutantDir = File(folder.root, "mutant_${c.name}_$mutantName")
        capture.capture(NumericFieldSeam(mutantVariant, c.inputType), mutantDir)
        val mutantReport = EquivalenceMatcher.match(legacyDir, mutantDir)
        assertWithMessage("case=${c.name} mutant=$mutantName must be UNMATCHED")
          .that(mutantReport.overall)
          .isEqualTo(Verdict.UNMATCHED)
      }
    }

    // Corner case: plain unconstrained EditText (TYPE_CLASS_TEXT) still uses EditValueDictionary
    // VALID ("Alice123") unaffected.
    val plainDir = File(folder.root, "legacy_plain_text")
    System.setProperty(VerifierCapture.AUTOTRACES_PROPERTY, VerifierCapture.EXPLORE)
    System.clearProperty(VerifierCapture.BASELINE_DIRECTORY_PROPERTY)
    capture.capture(
      NumericFieldSeam(NumericFieldFixtureActivity.LEGACY, InputType.TYPE_CLASS_TEXT),
      plainDir,
    )
    val plainTraces = checkNotNull(CaptureFiles.read(plainDir)[profile]).traces
    val plainInputs = mutableListOf<String>()
    for (trace in plainTraces) {
      for (step in trace.steps) {
        val action = step.action
        if (action is UiAction.SetText) plainInputs.add(action.text)
      }
    }
    assertThat(plainInputs).contains(EditValueDictionary.VALID)
  }

  private class NumericFieldSeam(
    private val variant: String,
    private val inputType: Int = DEFAULT_INPUT_TYPE,
  ) : VerifierSeam() {
    override val autoTraces = true

    override fun seed() {}

    override fun launchIntent(context: Context): Intent =
      Intent(context, NumericFieldFixtureActivity::class.java)
        .putExtra(NumericFieldFixtureActivity.VARIANT, variant)
        .putExtra(NumericFieldFixtureActivity.INPUT_TYPE, inputType)

    override fun migrationTargets(activity: Activity): List<View> =
      listOf(activity.findViewById(android.R.id.content))

    override fun profiles(): List<DisplayProfile> = listOf(DisplayProfile.PHONE_COMPACT)
  }

  private companion object {
    const val DEFAULT_INPUT_TYPE =
      InputType.TYPE_CLASS_NUMBER or
        InputType.TYPE_NUMBER_FLAG_DECIMAL or
        InputType.TYPE_NUMBER_FLAG_SIGNED
  }
}

/** Fixture activity with a signed-decimal numeric field in legacy View and Compose variants. */
class NumericFieldFixtureActivity : ComponentActivity() {

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val inputType =
      intent.getIntExtra(
        INPUT_TYPE,
        InputType.TYPE_CLASS_NUMBER or
          InputType.TYPE_NUMBER_FLAG_DECIMAL or
          InputType.TYPE_NUMBER_FLAG_SIGNED,
      )
    when (intent.getStringExtra(VARIANT)) {
      LEGACY -> buildLegacy(inputType)
      LEGACY_REVEALED_AT_DEPTH_1 -> buildLegacyRevealedAtDepth1()
      COMPOSE_OUTLINED_UNFILTERED -> buildComposeOutlinedUnfiltered()
      COMPOSE_BASIC_UNFILTERED -> buildComposeBasic { _, incoming -> incoming }
      COMPOSE_BASIC_IDIOMATIC_REJECT ->
        buildComposeBasic { current, incoming ->
          if (incoming.isEmpty() || incoming.toDoubleOrNull() != null) incoming else current
        }
      COMPOSE_IDIOMATIC_NUMBER ->
        buildComposeBasic { current, incoming ->
          if (incoming.isEmpty() || incoming.all(Char::isDigit)) incoming else current
        }
      COMPOSE_IDIOMATIC_NUMBER_SIGNED ->
        buildComposeBasic { current, incoming ->
          if (incoming.isEmpty() || incoming == "-" || incoming.toIntOrNull() != null) incoming
          else current
        }
      COMPOSE_IDIOMATIC_NUMBER_DECIMAL ->
        buildComposeBasic { current, incoming ->
          if (incoming.isEmpty() || (!incoming.startsWith('-') && incoming.toDoubleOrNull() != null))
            incoming
          else current
        }
      COMPOSE_IDIOMATIC_PHONE ->
        buildComposeBasic { current, incoming ->
          if (PHONE_REGEX.matches(incoming)) incoming else current
        }
      COMPOSE_MUTANT_ACCEPTS_DOT ->
        buildComposeBasic { current, incoming ->
          if (incoming.isEmpty() || incoming == "." || incoming.all(Char::isDigit)) incoming
          else current
        }
      COMPOSE_MUTANT_ACCEPTS_MINUS ->
        buildComposeBasic { current, incoming ->
          if (incoming.isEmpty() || incoming == "-" || incoming.toDoubleOrNull() != null) incoming
          else current
        }
      else -> error("Unknown variant: ${intent.getStringExtra(VARIANT)}")
    }
  }

  private fun buildLegacy(inputType: Int) {
    val density = resources.displayMetrics.density
    val padPx = (16 * density).roundToInt()
    val widthPx = (240 * density).roundToInt()
    val heightPx = (48 * density).roundToInt()
    val root =
      LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(padPx, padPx, padPx, padPx)
      }
    val editText =
      EditText(this).apply {
        hint = HINT
        this.inputType = inputType
        background = null
        setPadding(0, 0, 0, 0)
        includeFontPadding = false
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        setTextColor(AndroidColor.BLACK)
        setHintTextColor(AndroidColor.GRAY)
      }
    root.addView(editText, LinearLayout.LayoutParams(widthPx, heightPx))
    setContentView(root)
  }

  private fun buildLegacyRevealedAtDepth1() {
    val density = resources.displayMetrics.density
    val padPx = (16 * density).roundToInt()
    val widthPx = (240 * density).roundToInt()
    val heightPx = (48 * density).roundToInt()
    val root =
      LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(padPx, padPx, padPx, padPx)
      }
    val editText =
      EditText(this).apply {
        hint = HINT
        inputType =
          InputType.TYPE_CLASS_NUMBER or
            InputType.TYPE_NUMBER_FLAG_DECIMAL or
            InputType.TYPE_NUMBER_FLAG_SIGNED
        visibility = View.GONE
      }
    val reveal =
      Button(this).apply {
        text = "Show amount"
        setOnClickListener { editText.visibility = View.VISIBLE }
      }
    root.addView(reveal, LinearLayout.LayoutParams(widthPx, heightPx))
    root.addView(editText, LinearLayout.LayoutParams(widthPx, heightPx))
    setContentView(root)
  }

  private fun buildComposeOutlinedUnfiltered() {
    setContentView(
      ComposeView(this).apply {
        setContent {
          MaterialTheme {
            var value by remember { mutableStateOf("") }
            Column(Modifier.fillMaxSize().padding(16.dp)) {
              OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                placeholder = { Text(HINT) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
              )
            }
          }
        }
      }
    )
  }

  private fun buildComposeBasic(onChange: (current: String, incoming: String) -> String) {
    setContentView(
      ComposeView(this).apply {
        setContent {
          var value by remember { mutableStateOf("") }
          Column(Modifier.fillMaxSize().padding(16.dp)) {
            BasicTextField(
              value = value,
              onValueChange = { value = onChange(value, it) },
              modifier = Modifier.size(240.dp, 48.dp),
              textStyle = TextStyle(color = Color.Black, fontSize = 16.sp),
              cursorBrush = SolidColor(Color.Transparent),
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
              decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                  if (value.isEmpty()) {
                    BasicText(HINT, style = TextStyle(color = Color.Gray, fontSize = 16.sp))
                  }
                  inner()
                }
              },
            )
          }
        }
      }
    )
  }

  companion object {
    const val VARIANT = "variant"
    const val INPUT_TYPE = "input_type"
    const val LEGACY = "legacy"
    const val LEGACY_REVEALED_AT_DEPTH_1 = "legacy_revealed_at_depth_1"
    const val COMPOSE_OUTLINED_UNFILTERED = "compose_outlined_unfiltered"
    const val COMPOSE_BASIC_UNFILTERED = "compose_basic_unfiltered"
    const val COMPOSE_BASIC_IDIOMATIC_REJECT = "compose_basic_idiomatic_reject"
    const val COMPOSE_IDIOMATIC_NUMBER = "compose_idiomatic_number"
    const val COMPOSE_IDIOMATIC_NUMBER_SIGNED = "compose_idiomatic_number_signed"
    const val COMPOSE_IDIOMATIC_NUMBER_DECIMAL = "compose_idiomatic_number_decimal"
    const val COMPOSE_IDIOMATIC_PHONE = "compose_idiomatic_phone"
    const val COMPOSE_MUTANT_ACCEPTS_DOT = "compose_mutant_accepts_dot"
    const val COMPOSE_MUTANT_ACCEPTS_MINUS = "compose_mutant_accepts_minus"
    private val PHONE_REGEX = Regex("^[0-9+*#()\\- .,;/N]*$")
    private const val HINT = "Amount"
  }
}
