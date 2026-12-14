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
 *    TYPE_NUMBER_FLAG_SIGNED)` synthesizes and keeps invalid/boundary inputs (`a1,5..2`, `1-5`,
 *    `--5`) without manual `inputCases()` and without blowing up trace count.
 * 3. Unfiltered and naively filtered Compose fields are caught as `UNMATCHED` automatically; a
 *    properly filtered signed-decimal Compose field is `MATCHED`.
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
  fun signedDecimalEditText_catchesUnfilteredAndNaivelyFilteredCompose_andMatchesProperFilter() {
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
    // Verify DigitsKeyListener's real Robolectric filtering on each constraint probe (R1).
    assertThat(legacySettledByInput["a1,5..2"]).contains("15.2")
    assertThat(legacySettledByInput["1-5"]).contains("15")
    assertThat(legacySettledByInput["--5"]).contains("-5")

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

    // 4. Naively filtered Compose field (allows any digit/dot/minus, so "Alice123" matches "123",
    //    but "a1,5..2" -> "15..2", "1-5" -> "1-5", "--5" -> "--5") -> UNMATCHED automatically!
    val naiveDir = File(folder.root, "naive_filtered")
    capture.capture(NumericFieldSeam(NumericFieldFixtureActivity.COMPOSE_BASIC_NAIVE), naiveDir)
    val naiveReport = EquivalenceMatcher.match(legacyDir, naiveDir)
    assertThat(naiveReport.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(checkNotNull(naiveReport.traces[profile]).verdict).isEqualTo(Verdict.UNMATCHED)

    // 5. Properly filtered Compose field (signed decimal matching DigitsKeyListener) -> MATCHED!
    val filteredDir = File(folder.root, "properly_filtered")
    capture.capture(
      NumericFieldSeam(NumericFieldFixtureActivity.COMPOSE_BASIC_FILTERED),
      filteredDir,
    )
    val filteredReport = EquivalenceMatcher.match(legacyDir, filteredDir)
    val screenSummary = ReportText.summary(checkNotNull(filteredReport.screens.reports[profile]))
    val filteredTraces = checkNotNull(filteredReport.traces[profile])
    val traceSummary =
      filteredTraces.reports.joinToString("\n") { "${it.name}: ${it.verdict}" }
    assertWithMessage("$screenSummary\n$traceSummary")
      .that(filteredReport.verdict)
      .isEqualTo(Verdict.MATCHED)
    assertWithMessage("$screenSummary\n$traceSummary")
      .that(filteredTraces.verdict)
      .isEqualTo(Verdict.MATCHED)
  }

  @Test
  fun actionExecutor_filtersNumberSignedDecimalAndPhone_andPreservesNumberPasswordMasking() {
    val cases =
      listOf(
        Triple(InputType.TYPE_CLASS_NUMBER, "-1.5a", "15"),
        Triple(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED, "--5", "-5"),
        Triple(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED, "1-5.a", "15"),
        Triple(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL, "1..5", "1.5"),
        Triple(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL, "-1,5a", "15"),
        Triple(InputType.TYPE_CLASS_PHONE, "z15", "15"),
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

  private class NumericFieldSeam(private val variant: String) : VerifierSeam() {
    override val autoTraces = true

    override fun seed() {}

    override fun launchIntent(context: Context): Intent =
      Intent(context, NumericFieldFixtureActivity::class.java)
        .putExtra(NumericFieldFixtureActivity.VARIANT, variant)

    override fun migrationTargets(activity: Activity): List<View> =
      listOf(activity.findViewById(android.R.id.content))

    override fun profiles(): List<DisplayProfile> = listOf(DisplayProfile.PHONE_COMPACT)
  }
}

/** Fixture activity with a signed-decimal numeric field in legacy View and Compose variants. */
class NumericFieldFixtureActivity : ComponentActivity() {

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    when (intent.getStringExtra(VARIANT)) {
      LEGACY -> buildLegacy()
      LEGACY_REVEALED_AT_DEPTH_1 -> buildLegacyRevealedAtDepth1()
      COMPOSE_OUTLINED_UNFILTERED -> buildComposeOutlinedUnfiltered()
      COMPOSE_BASIC_UNFILTERED -> buildComposeBasic { it }
      COMPOSE_BASIC_NAIVE -> buildComposeBasic { raw -> filterNaive(raw) }
      COMPOSE_BASIC_FILTERED -> buildComposeBasic { raw -> filterSignedDecimal(raw) }
      else -> error("Unknown variant: ${intent.getStringExtra(VARIANT)}")
    }
  }

  private fun buildLegacy() {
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

  private fun buildComposeBasic(filter: (String) -> String) {
    setContentView(
      ComposeView(this).apply {
        setContent {
          var value by remember { mutableStateOf("") }
          Column(Modifier.fillMaxSize().padding(16.dp)) {
            BasicTextField(
              value = value,
              onValueChange = { value = filter(it) },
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
    const val LEGACY = "legacy"
    const val LEGACY_REVEALED_AT_DEPTH_1 = "legacy_revealed_at_depth_1"
    const val COMPOSE_OUTLINED_UNFILTERED = "compose_outlined_unfiltered"
    const val COMPOSE_BASIC_UNFILTERED = "compose_basic_unfiltered"
    const val COMPOSE_BASIC_NAIVE = "compose_basic_naive"
    const val COMPOSE_BASIC_FILTERED = "compose_basic_filtered"
    private const val HINT = "Amount"

    private fun filterNaive(raw: String): String {
      val out = StringBuilder()
      for (c in raw) {
        if (c.isDigit() || c == '.' || c == '-') out.append(c)
      }
      return out.toString()
    }

    private fun filterSignedDecimal(raw: String): String {
      val out = StringBuilder()
      var hasDot = false
      for ((i, c) in raw.withIndex()) {
        when {
          c in '0'..'9' -> out.append(c)
          c == '-' && i == 0 && out.isEmpty() -> out.append(c)
          c == '.' && !hasDot -> {
            hasDot = true
            out.append(c)
          }
        }
      }
      return out.toString()
    }
  }
}
