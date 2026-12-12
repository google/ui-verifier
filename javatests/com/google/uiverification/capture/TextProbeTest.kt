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

package com.google.uiverification.capture

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color as AndroidColor
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.text.method.DigitsKeyListener
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.CaptureJson
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.HintAspect
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TextContentAspect
import com.google.uiverification.capture.view.material.MaterialAdapters
import com.google.uiverification.testing.TestMainLooper
import kotlin.math.abs
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Checks that [TextProbe] flips the emptiness of the same fields on equivalent View and Compose
 * screens, that both react the same way, and that a Compose screen whose fields draw differently
 * than the View screen's is told apart in state B. Text is red, so its ink can be measured.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TextProbeTest {

  private lateinit var activity: ComponentActivity

  @Before
  fun setUp() {
    val controller = Robolectric.buildActivity(ComponentActivity::class.java)
    controller.get().setTheme(R.style.Theme_Material3_Light_NoActionBar)
    activity = controller.setup().get()
  }

  @Test
  fun hintAndStateBasedPlaceholderAgreeInBothStates() {
    val view = probeView { field(it).apply { hint = PLACEHOLDER } }
    val compose = probeCompose { StateField() }

    assertThat(view.texts()).containsExactly(PLACEHOLDER)
    assertSameTexts(view, compose)
    assertThat(view.probedTexts()).containsExactly("1")
    assertSameProbedTexts(view, compose)
    for (result in listOf(view, compose)) {
      assertProbedCleanly(result, "1")
    }
  }

  /** The value-based field updates its state from the first layout, so it needs a second draw. */
  @Test
  fun hintAndValueBasedPlaceholderAgreeInBothStates() {
    val view = probeView { field(it).apply { hint = PLACEHOLDER } }
    val compose = probeCompose { ValueField() }

    assertSameTexts(view, compose)
    assertThat(compose.probedTexts()).containsExactly("1")
    assertSameProbedTexts(view, compose)
    assertProbedCleanly(compose, "1")
  }

  /** A mutant that draws its placeholder whatever the field holds: only state B shows it. */
  @Test
  fun placeholderDrawnAlwaysDiffersOnlyInStateB() {
    var viewInkB = 0
    var composeInkB = 0
    val view = probeView({ viewInkB = redInkWidth() }) { field(it).apply { hint = PLACEHOLDER } }
    val compose =
      probeCompose({ composeInkB = redInkWidth() }) {
        val state = remember { TextFieldState("") }
        BasicTextField(
          state,
          textStyle = RED,
          cursorBrush = NO_CURSOR,
          decorator =
            TextFieldDecorator { inner ->
              Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                BasicText(PLACEHOLDER, style = RED)
                inner()
              }
            },
        )
      }

    assertSameTexts(view, compose)
    assertThat(compose.probedTexts()).containsExactly(PLACEHOLDER, "1")
    assertThat(compose.probedTexts()).isNotEqualTo(view.probedTexts())
    assertProbedCleanly(compose, "1")
    // The pixels confirm it: the mutant draws the placeholder over the probe text, so its state B
    // ink is much wider than the single-character probe's.
    assertThat(composeInkB).isGreaterThan(viewInkB * MUTANT_INK_RATIO)
  }

  /**
   * Each side's label moves up when its field gets text; the geometry of the two labels differs.
   */
  @Test
  fun textInputLayoutAndMaterial3LabelsMoveUp() {
    val view = probeView { til(it) }
    val compose = probeCompose {
      val state = remember { TextFieldState("") }
      MaterialTheme { TextField(state, label = { Text(LABEL) }, colors = m3Colors()) }
    }

    for (result in listOf(view, compose)) {
      assertThat(result.texts()).containsExactly(LABEL)
      assertThat(result.probedTexts()).containsExactly(LABEL, "1")
      assertThat(top(probed(result).state.aspects, LABEL)).isLessThan(top(result.aspects, LABEL))
      assertProbedCleanly(result, "1")
    }
  }

  @Test
  fun disabledAndReadOnlyFieldsAreNotProbed() {
    val view = probeView { context ->
      LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(field(context).apply { hint = "enabled" })
        addView(
          field(context).apply {
            hint = "disabled"
            isEnabled = false
          }
        )
        addView(
          field(context).apply {
            hint = "not focusable"
            isFocusable = false
          }
        )
        addView(
          field(context).apply {
            hint = "no key listener"
            keyListener = null
          }
        )
        addView(
          field(context).apply {
            hint = "null type"
            inputType = InputType.TYPE_NULL
          }
        )
      }
    }
    val compose = probeCompose {
      Column {
        StateField(placeholder = "enabled")
        StateField(placeholder = "disabled", enabled = false)
        StateField(placeholder = "read only", readOnly = true)
        ValueField(placeholder = "value disabled", enabled = false)
        ValueField(placeholder = "value read only", readOnly = true)
      }
    }

    for (result in listOf(view, compose)) {
      val probed = probed(result)
      assertThat(probed.fields.map { it.probe }).containsExactly("1")
      assertThat(result.probedTexts()).contains("1")
      assertThat(result.probedTexts()).doesNotContain("enabled")
      assertThat(result.probedTexts().size).isEqualTo(result.texts().size)
      assertProbedCleanly(result, "1")
    }
  }

  @Test
  fun passwordFieldsGetTwoCharacters() {
    val view = probeView {
      field(it).apply {
        hint = PLACEHOLDER
        inputType = PASSWORD
      }
    }
    val stateBased = probeCompose {
      val state = remember { TextFieldState("") }
      BasicSecureTextField(
        state,
        textStyle = RED,
        cursorBrush = NO_CURSOR,
        decorator = decorator(PLACEHOLDER) { state.text.isEmpty() },
      )
    }
    val valueBased = probeCompose { ValueField(password = true) }

    for (compose in listOf(stateBased, valueBased)) {
      assertSameProbedTexts(view, compose)
      assertProbedCleanly(compose, "11")
    }
    assertProbedCleanly(view, "11")
    assertThat(view.probedTexts().single()).doesNotContain("1")
  }

  @Test
  fun digitsAndLengthFiltersAcceptTheProbe() {
    val digitsView = probeView {
      field(it).apply {
        hint = PLACEHOLDER
        keyListener = DigitsKeyListener.getInstance("0123456789")
      }
    }
    val digitsCompose = probeCompose { StateField(inputTransformation = DIGITS_ONLY) }
    val lengthView = probeView {
      field(it).apply {
        hint = PLACEHOLDER
        filters = arrayOf(InputFilter.LengthFilter(1))
      }
    }
    val lengthCompose = probeCompose { StateField(inputTransformation = AT_MOST_ONE_CHARACTER) }

    for (result in listOf(digitsView, digitsCompose, lengthView, lengthCompose)) {
      assertProbedCleanly(result, "1")
    }
    assertSameProbedTexts(digitsView, digitsCompose)
    assertSameProbedTexts(lengthView, lengthCompose)
  }

  /** A password field limited to one character cannot take `11` on either side. */
  @Test
  fun rejectedProbeMakesStateBUnverified() {
    val view = probeView {
      field(it).apply {
        hint = PLACEHOLDER
        inputType = PASSWORD
        filters = arrayOf(InputFilter.LengthFilter(1))
      }
    }
    val compose = probeCompose {
      val state = remember { TextFieldState("") }
      BasicSecureTextField(
        state,
        inputTransformation = AT_MOST_ONE_CHARACTER,
        textStyle = RED,
        cursorBrush = NO_CURSOR,
        decorator = decorator(PLACEHOLDER) { state.text.isEmpty() },
      )
    }

    for (result in listOf(view, compose)) {
      val probed = probed(result)
      assertThat(probed.fields.single().accepted).isFalse()
      assertThat(probed.unverified).isNotNull()
    }
  }

  @Test
  fun nonEmptyFieldsAreClearedAndRestored() {
    val view = probeView {
      field(it).apply {
        hint = PLACEHOLDER
        setText(QUERY)
      }
    }
    val compose = probeCompose { StateField(initial = QUERY) }

    assertThat(view.texts()).containsExactly(QUERY)
    assertSameTexts(view, compose)
    assertThat(view.probedTexts()).containsExactly(PLACEHOLDER)
    assertSameProbedTexts(view, compose)
    for (result in listOf(view, compose)) {
      assertProbedCleanly(result, "")
    }
  }

  /** A field inside a dialog is a field of the screen: it is probed, and its hint goes away. */
  @Test
  fun fieldInsideADialogIsProbed() {
    showView { TextView(it).apply { text = "BEHIND" } }
    val dialog = Dialog(activity)
    dialog.setContentView(field(activity).apply { hint = PLACEHOLDER })
    dialog.show()

    val result = probe()

    assertThat(result.texts()).containsExactly("BEHIND", PLACEHOLDER).inOrder()
    assertThat(result.probedTexts()).containsExactly("BEHIND", "1").inOrder()
    assertThat(probed(result).fields.single().nodeId.value).startsWith("w1/")
    assertProbedCleanly(result, "1")
    dialog.dismiss()
  }

  @Test
  fun screenThatDoesNotSettleMakesStateBUnverified() {
    showView { field(it).apply { hint = PLACEHOLDER } }

    val result = TextProbe.capture(activity.window.decorView, MaterialAdapters.ALL) { false }

    assertThat(probed(result).unverified).isNotNull()
    assertThat(probed(result).restored).isFalse()
    assertThat(probed(result).restoreFailureReason)
      .isEqualTo("the screen did not settle after restoring")
  }

  @Test
  fun probedCaptureRoundTripsThroughJson() {
    val result = probeCompose {
      Column {
        StateField()
        StateField(placeholder = "other", initial = QUERY)
      }
    }

    val json = CaptureJson.write(result)

    assertThat(probed(result).fields).hasSize(2)
    assertThat(CaptureJson.read(json)).isEqualTo(result)
  }

  /**
   * When probing the first field hides the section holding a second field, the second field leaves
   * the screen in state B, its probe is still accepted, and restoring brings both fields back to
   * state A, including when the Compose field's state is hoisted above the `if` branch.
   */
  @Test
  fun probingOneFieldThatHidesAnother_isAcceptedAndRestored() {
    val view = probeView { context ->
      LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val search = field(context).apply { hint = PLACEHOLDER }
        val filter = field(context).apply { hint = "Filter" }
        search.addTextChangedListener(
          object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

            override fun afterTextChanged(s: Editable?) {
              // s is the search field's text: empty in state A (filter visible), "1" during the
              // probe (filter hidden).
              filter.visibility = if (s.isNullOrEmpty()) View.VISIBLE else View.GONE
            }
          }
        )
        addView(search)
        addView(filter)
      }
    }
    val composeState = probeCompose {
      val query = remember { TextFieldState("") }
      val filter = remember { TextFieldState("") }
      Column {
        BasicTextField(
          query,
          textStyle = RED,
          cursorBrush = NO_CURSOR,
          decorator = decorator(PLACEHOLDER) { query.text.isEmpty() },
        )
        if (query.text.isEmpty()) {
          BasicTextField(
            filter,
            textStyle = RED,
            cursorBrush = NO_CURSOR,
            decorator = decorator("Filter") { filter.text.isEmpty() },
          )
        }
      }
    }
    val composeValue = probeCompose {
      var query by remember { mutableStateOf("") }
      var filter by remember { mutableStateOf("") }
      Column {
        @Suppress("DEPRECATION")
        BasicTextField(
          query,
          { query = it },
          textStyle = RED,
          cursorBrush = NO_CURSOR,
          decorationBox = { inner ->
            Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
              if (query.isEmpty()) BasicText(PLACEHOLDER, style = RED)
              inner()
            }
          },
        )
        if (query.isEmpty()) {
          @Suppress("DEPRECATION")
          BasicTextField(
            filter,
            { filter = it },
            textStyle = RED,
            cursorBrush = NO_CURSOR,
            decorationBox = { inner ->
              Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                if (filter.isEmpty()) BasicText("Filter", style = RED)
                inner()
              }
            },
          )
        }
      }
    }

    assertThat(view.texts()).containsExactly(PLACEHOLDER, "Filter").inOrder()
    assertThat(view.probedTexts()).containsExactly("1")
    for (compose in listOf(composeState, composeValue)) {
      assertSameTexts(view, compose)
      assertSameProbedTexts(view, compose)
      assertThat(compose.probed?.fields).hasSize(2)
      assertProbedCleanly(compose, "1")
    }
    assertThat(view.probed?.fields).hasSize(2)
    assertProbedCleanly(view, "1")
  }

  /**
   * When probing one field hides two non-empty Compose fields whose states are hoisted above the
   * `if` branch, both hidden fields lose their text to `""` during the probe and re-attach holding
   * `""` after the first restore settle; the second restore pass must visit every field rather than
   * stopping after the first so that both fields regain their original text.
   */
  @Test
  fun probingOneFieldThatHidesTwoNonEmptyFields_restoresAllFields() {
    val compose = probeCompose {
      val query = remember { TextFieldState("") }
      val firstFilter = remember { TextFieldState("alpha") }
      val secondFilter = remember { TextFieldState("beta") }
      Column {
        BasicTextField(
          query,
          textStyle = RED,
          cursorBrush = NO_CURSOR,
          decorator = decorator(PLACEHOLDER) { query.text.isEmpty() },
        )
        if (query.text.isEmpty()) {
          BasicTextField(firstFilter, textStyle = RED, cursorBrush = NO_CURSOR)
          BasicTextField(secondFilter, textStyle = RED, cursorBrush = NO_CURSOR)
        }
      }
    }

    assertThat(compose.texts()).containsExactly(PLACEHOLDER, "alpha", "beta").inOrder()
    assertThat(compose.probedTexts()).containsExactly("1")
    assertThat(compose.probed?.fields).hasSize(3)
    assertProbedCleanly(compose, "1")
  }

  /**
   * A field that rejects its probe and is drawn again by another call site (an error branch) has a
   * new node at the same position in state B. It is still on the screen without its probe, so it is
   * not accepted, as the View field that rejects the probe in place.
   */
  @Test
  fun fieldRecreatedAfterRejectingItsProbe_isNotAccepted() {
    val view = probeView {
      field(it).apply {
        hint = PLACEHOLDER
        filters =
          arrayOf(
            InputFilter { source, _, _, _, _, _ -> if (source.any(Char::isDigit)) "" else null }
          )
      }
    }
    val compose = probeCompose {
      var value by remember { mutableStateOf("") }
      var error by remember { mutableStateOf(false) }
      val onValueChange: (String) -> Unit = {
        if (it.any(Char::isDigit)) error = true else value = it
      }
      if (error) ValueField(value, onValueChange) else ValueField(value, onValueChange)
    }

    for ((name, result) in listOf("view" to view, "compose" to compose)) {
      val probed = checkNotNull(result.probed) { name }
      assertWithMessage(name).that(probed.fields.single().accepted).isFalse()
      assertWithMessage(name).that(probed.unverified).isNotNull()
    }
  }

  /**
   * Reproduces a text field whose listener opens an extra window when the text changes: even after
   * restoring the text to `""`, the extra window stays open. The probe must report `restored =
   * false` with an actionable reason naming the extra window and its text.
   */
  @Test
  fun textChangeOpeningExtraWindow_reportsWindowCountInRestoreFailureReason() {
    var popup: Dialog? = null
    try {
      val view = probeView { context ->
        field(context).apply {
          hint = PLACEHOLDER
          addTextChangedListener(
            object : TextWatcher {
              override fun beforeTextChanged(
                s: CharSequence?,
                start: Int,
                count: Int,
                after: Int,
              ) {}

              override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

              override fun afterTextChanged(s: Editable?) {
                if (popup == null) {
                  popup =
                    Dialog(activity).apply {
                      setContentView(TextView(activity).apply { text = "light.turn_on" })
                      show()
                    }
                }
              }
            }
          )
        }
      }

      val probed = probed(view)
      assertThat(probed.restored).isFalse()
      assertThat(probed.restoreFailureReason).contains("window count changed (1 -> 2)")
      assertThat(probed.restoreFailureReason).contains("+\"light.turn_on\"")
    } finally {
      popup?.dismiss()
    }
  }

  /**
   * Reproduces an app-side bug where editing one text field permanently mutates another displayed
   * state (e.g., resetting a color selection from "White" to "Black"): restoring the text field
   * leaves the screen changed, and `restoreFailureReason` names the removed and added text.
   */
  @Test
  fun irreversibleOnValueChangeMutatingScreenText_reportsTextChangeInRestoreFailureReason() {
    val compose = probeCompose {
      var label by remember { mutableStateOf("Living Room") }
      var textColorLabel by remember { mutableStateOf("White") }
      Column {
        ValueField(
          value = label,
          onValueChange = { next ->
            label = next
            textColorLabel = "Black"
          },
        )
        BasicText(textColorLabel, style = RED)
      }
    }

    val probed = probed(compose)
    assertThat(probed.restored).isFalse()
    assertThat(probed.restoreFailureReason).isEqualTo("text changed (-\"White\", +\"Black\")")
  }

  // Assertions.

  /** Every field took its probe, the screen settled, and it was set back to state A. */
  private fun assertProbedCleanly(result: CaptureResult, probe: String) {
    val probed = checkNotNull(result.probed)
    assertWithMessage("$probed").that(probed.fields.map { it.probe }).contains(probe)
    assertWithMessage("$probed").that(probed.fields.all { it.accepted }).isTrue()
    assertWithMessage("$probed").that(probed.unverified).isNull()
    assertWithMessage("$probed").that(probed.restored).isTrue()
  }

  private fun assertSameTexts(view: CaptureResult, compose: CaptureResult) =
    assertSameDrawing(view.aspects, compose.aspects)

  private fun assertSameProbedTexts(view: CaptureResult, compose: CaptureResult) =
    assertSameDrawing(
      checkNotNull(view.probed).state.aspects,
      checkNotNull(compose.probed).state.aspects,
    )

  /** The same texts at the same baselines and left edges, within a pixel. */
  private fun assertSameDrawing(view: List<Aspect>, compose: List<Aspect>) {
    val v = drawn(view)
    val c = drawn(compose)
    assertWithMessage("view $view\ncompose $compose")
      .that(c.map { it.text })
      .isEqualTo(v.map { it.text })
    for ((index, text) in v.withIndex()) {
      assertWithMessage("${text.text}: view $view\ncompose $compose")
        .that(abs(c[index].baseline - text.baseline))
        .isAtMost(TOLERANCE_PX)
      assertWithMessage("${text.text}: view $view\ncompose $compose")
        .that(abs(c[index].left - text.left))
        .isAtMost(TOLERANCE_PX)
    }
  }

  private class Drawn(val text: String, val baseline: Float, val left: Float)

  private fun drawn(aspects: List<Aspect>): List<Drawn> = aspects.mapNotNull {
    when (it) {
      is TextAspect -> Drawn(it.text, it.firstBaseline, it.bounds.left)
      is HintAspect -> Drawn(it.hint, it.firstBaseline, it.bounds.left)
      else -> null
    }
  }

  private fun CaptureResult.texts(): List<String> = texts(aspects)

  private fun CaptureResult.probedTexts(): List<String> = texts(probed(this).state.aspects)

  private fun probed(result: CaptureResult) =
    checkNotNull(result.probed) { "Capture has no probed state" }

  private fun texts(aspects: List<Aspect>): List<String> = aspects.mapNotNull {
    when (it) {
      is TextAspect -> it.text
      is HintAspect -> it.hint
      is TextContentAspect -> it.text
      else -> null
    }
  }

  /** The top of [text] among [aspects], in window pixels. */
  private fun top(aspects: List<Aspect>, text: String): Float = aspects.firstNotNullOf {
    when {
      it is TextAspect && it.text == text -> it.bounds.top
      it is HintAspect && it.hint == text -> it.bounds.top
      it is TextContentAspect && it.text == text -> it.lineTop
      else -> null
    }
  }

  // Screens.

  private fun probeView(inStateB: () -> Unit = {}, content: (Context) -> View): CaptureResult {
    showView(content)
    return probe(inStateB)
  }

  private fun probeCompose(
    inStateB: () -> Unit = {},
    content: @Composable () -> Unit,
  ): CaptureResult {
    val composeView =
      ComposeView(activity).apply {
        setContent { Box(Modifier.fillMaxSize().background(Color.White)) { content() } }
      }
    activity.setContentView(composeView)
    return probe(inStateB)
  }

  private fun showView(content: (Context) -> View) {
    val root = FrameLayout(activity).apply { setBackgroundColor(AndroidColor.WHITE) }
    val view = content(activity)
    root.addView(view, view.layoutParams ?: FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    activity.setContentView(root)
  }

  /**
   * Probes the screen. [inStateB] runs right after the screen settled in state B, before the probe
   * restores state A, so that the ink of state B can be measured.
   */
  private fun probe(inStateB: () -> Unit = {}): CaptureResult {
    val decor = activity.window.decorView
    var settles = 0
    return TextProbe.capture(decor, MaterialAdapters.ALL) {
      val settled = ScreenSettle.settle(decor, TestMainLooper::idle)
      settles++
      // TextProbe.capture calls settle() first before state A and second after setting the probes,
      // then once or twice to restore state A. Only the second call matters here: running
      // inStateB() on it observes the rendered state B before restoration.
      if (settles == 2) inStateB()
      settled
    }
  }

  @Composable
  private fun StateField(
    placeholder: String = PLACEHOLDER,
    initial: String = "",
    enabled: Boolean = true,
    readOnly: Boolean = false,
    inputTransformation: InputTransformation? = null,
  ) {
    val state = remember { TextFieldState(initial) }
    BasicTextField(
      state,
      enabled = enabled,
      readOnly = readOnly,
      inputTransformation = inputTransformation,
      textStyle = RED,
      cursorBrush = NO_CURSOR,
      decorator = decorator(placeholder) { state.text.isEmpty() },
    )
  }

  @Suppress("DEPRECATION")
  @Composable
  private fun ValueField(
    placeholder: String = PLACEHOLDER,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    password: Boolean = false,
  ) {
    var value by remember { mutableStateOf("") }
    BasicTextField(
      value,
      { value = it },
      enabled = enabled,
      readOnly = readOnly,
      visualTransformation =
        if (password) PasswordVisualTransformation() else VisualTransformation.None,
      textStyle = RED,
      cursorBrush = NO_CURSOR,
      decorationBox = { inner ->
        Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
          if (value.isEmpty()) BasicText(placeholder, style = RED)
          inner()
        }
      },
    )
  }

  /** A value-based field showing [value], with [onValueChange] deciding what it takes. */
  @Suppress("DEPRECATION")
  @Composable
  private fun ValueField(value: String, onValueChange: (String) -> Unit) {
    BasicTextField(
      value,
      onValueChange,
      textStyle = RED,
      cursorBrush = NO_CURSOR,
      decorationBox = { inner ->
        Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
          if (value.isEmpty()) BasicText(PLACEHOLDER, style = RED)
          inner()
        }
      },
    )
  }

  /**
   * A decorator that pads the text field by 16 dp and 12 dp and draws [placeholder] while
   * [isEmpty].
   */
  private fun decorator(placeholder: String, isEmpty: () -> Boolean) = TextFieldDecorator { inner ->
    Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
      if (isEmpty()) BasicText(placeholder, style = RED)
      inner()
    }
  }

  @Composable
  private fun m3Colors() =
    TextFieldDefaults.colors(
      focusedTextColor = Color.Red,
      unfocusedTextColor = Color.Red,
      focusedLabelColor = Color.Red,
      unfocusedLabelColor = Color.Red,
    )

  /** A red `EditText` without background, font padding, or cursor, padded by 16 dp and 12 dp. */
  private fun field(context: Context): EditText =
    EditText(context).apply {
      background = null
      setPadding(px(16), px(12), px(16), px(12))
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
      setTextColor(AndroidColor.RED)
      setHintTextColor(AndroidColor.RED)
      includeFontPadding = false
      isCursorVisible = false
    }

  private fun til(context: Context): TextInputLayout {
    val layout = TextInputLayout(context)
    layout.boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_FILLED
    val edit = TextInputEditText(layout.context)
    edit.setTextColor(AndroidColor.RED)
    layout.addView(edit, MATCH_PARENT, WRAP_CONTENT)
    layout.hint = LABEL
    layout.defaultHintTextColor = ColorStateList.valueOf(AndroidColor.RED)
    layout.hintTextColor = ColorStateList.valueOf(AndroidColor.RED)
    layout.layoutParams = FrameLayout.LayoutParams(px(280), WRAP_CONTENT)
    return layout
  }

  /** The width, in pixels, of the red ink in a hardware rendering of the window. */
  private fun redInkWidth(): Int = activity.window.redInkWidth()

  private fun px(dp: Int): Int = activity.dpToPx(dp)

  private companion object {
    const val PLACEHOLDER = "Search"
    const val QUERY = "Hello"
    const val LABEL = "Email"
    const val PASSWORD = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD

    /** Minimum width ratio by which `"Search"` drawn over `"1"` exceeds `"1"` alone. */
    const val MUTANT_INK_RATIO = 3

    /** One pixel; captured positions are in pixels. */
    const val TOLERANCE_PX = 1f

    val RED = TextStyle(color = Color.Red, fontSize = 16.sp)
    val NO_CURSOR = SolidColor(Color.Transparent)

    val DIGITS_ONLY =
      object : InputTransformation {
        override fun TextFieldBuffer.transformInput() {
          if (!asCharSequence().all { it.isDigit() }) revertAllChanges()
        }
      }

    /**
     * Rejects input longer than one character. Compose 1.13 deprecates `maxLength` for
     * `maxLengthReject`, which does the same, but the tests also build against Compose 1.11, which
     * has only `maxLength`.
     */
    @Suppress("DEPRECATION") val AT_MOST_ONE_CHARACTER = InputTransformation.maxLength(1)
  }
}
