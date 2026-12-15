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

import android.graphics.Color as AndroidColor
import android.os.Build
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.Fact
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.capture.CaptureExtras
import com.google.uiverification.capture.TraceScenario
import com.google.uiverification.diff.AffordanceDiff
import com.google.uiverification.diff.Category
import com.google.uiverification.diff.ReportText
import com.google.uiverification.diff.TraceDiff
import com.google.uiverification.diff.TraceDiffReport
import com.google.uiverification.diff.Verdict
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The IME action of a field that was focused at launch without showing the keyboard: a View
 * `EditText` with `actionNext` that the activity focuses, against a Compose field with
 * `ImeAction.Next` and `showKeyboardOnFocus = false` that a `FocusRequester` focuses. The Compose
 * field gives no input connection until it is tapped, as on a device, where the user taps the field
 * to bring up the keyboard before pressing its action key; the step taps it and then sends the
 * action, and both move the focus to the next field. A Compose field whose Next action does nothing
 * is a mutant.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TraceImeEndToEndTest {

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
  fun nextOnAFieldFocusedWithoutKeyboard_movesTheFocusOnBoth_andMutantIsCaught() {
    val actions =
      listOf(
        UiAction.SetText(UiTarget(hint = FIRST), "Alice"),
        UiAction.PerformImeAction(UiTarget(text = "Alice")),
      )

    val report = harness.runAndDiff("next", actions, { viewFields(it) }, { composeFields(it) })
    val mutant =
      harness.runAndDiff(
        "next",
        actions,
        { viewFields(it) },
        { composeFields(it, movesFocus = false) },
      )

    val summary = ReportText.summary(report)
    assertWithMessage(summary).that(report.stop).isNull()
    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.MATCHED)
    val focused = report.steps.last().checks.single { it.dimension == "focused" }
    assertWithMessage(summary).that(focused.legacy).isEqualTo(LAST)
    val mutantSummary = ReportText.summary(mutant)
    assertWithMessage(mutantSummary).that(mutant.verdict).isEqualTo(Verdict.UNMATCHED)
    val mutantFocused = mutant.steps.last().checks.single { it.dimension == "focused" }
    assertWithMessage(mutantSummary).that(mutantFocused.verdict).isEqualTo(Verdict.UNMATCHED)
  }

  /**
   * A field that never gives an input connection, not even after the tap, gets no action, and the
   * step is not unverified: the screens and states that follow are compared as usual.
   */
  @Test
  fun fieldWithoutAnInputConnection_getsNoAction_andTheStepCounts() {
    val actions = listOf(UiAction.PerformImeAction(UiTarget(hint = FIRST)))

    val capture = harness.run("none", actions) { viewFields(it, connects = false) }

    assertWithMessage(capture.steps.toString())
      .that(capture.steps.single().unverifiedReason)
      .isNull()
    assertWithMessage(capture.steps.toString())
      .that(capture.steps.single().stateProbes)
      .containsExactly(Fact("focused", FIRST))
  }

  /**
   * A legacy field that takes the IME action against a migrated field that never gives an input
   * connection is a difference: the legacy focus moves to the next field and the migrated one does
   * not.
   */
  @Test
  fun legacyConnects_migratedNever_isUnmatched() {
    val actions = listOf(UiAction.PerformImeAction(UiTarget(hint = FIRST)))

    val report =
      harness.runAndDiff("none", actions, { viewFields(it) }, { viewFields(it, connects = false) })

    val summary = ReportText.summary(report)
    assertWithMessage(summary).that(report.stop).isNull()
    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.UNMATCHED)
    val focused = report.steps.last().checks.single { it.dimension == "focused" }
    assertWithMessage(summary).that(focused.legacy).isEqualTo(LAST)
    assertWithMessage(summary).that(focused.migrated).isEqualTo(FIRST)
    assertWithMessage(summary).that(focused.verdict).isEqualTo(Verdict.UNMATCHED)
  }

  /** Fields that give no input connection on both sides get no action on both, which matches. */
  @Test
  fun neitherConnects_isMatched() {
    val actions = listOf(UiAction.PerformImeAction(UiTarget(hint = FIRST)))

    val report =
      harness.runAndDiff(
        "none",
        actions,
        { viewFields(it, connects = false) },
        { viewFields(it, connects = false) },
      )

    val summary = ReportText.summary(report)
    assertWithMessage(summary).that(report.stop).isNull()
    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.MATCHED)
  }

  /**
   * The action key of a multi-line field is an Enter key, and an input method inserts a new line
   * there instead of an action: a multi-line `EditText` (which sets `IME_FLAG_NO_ENTER_ACTION`) and
   * a multi-line `BasicTextField` both get the new line. A single-line search field and a
   * `BasicTextField` with `ImeAction.Search` both perform the search and get no new line. A
   * migrated field that swaps the two is caught, both ways.
   */
  @Test
  fun enterOnAMultiLineField_insertsANewLine_searchPerformsTheAction_andASwapIsCaught() {
    val actions =
      listOf(
        UiAction.SetText(UiTarget(hint = NOTE), "Hello"),
        UiAction.PerformImeAction(UiTarget(text = "Hello")),
      )

    val note =
      harness.runAndDiff(
        "note",
        actions,
        { viewNote(it, multiLine = true) },
        { composeNote(it, multiLine = true) },
      )
    val search =
      harness.runAndDiff(
        "search",
        actions,
        { viewNote(it, multiLine = false) },
        { composeNote(it, multiLine = false) },
      )
    val searchForNote =
      harness.runAndDiff(
        "note",
        actions,
        { viewNote(it, multiLine = true) },
        { composeNote(it, multiLine = false) },
      )
    val noteForSearch =
      harness.runAndDiff(
        "search",
        actions,
        { viewNote(it, multiLine = false) },
        { composeNote(it, multiLine = true) },
      )

    assertMatchedNote(note, text = "Hello\\n", searches = "0")
    assertMatchedNote(search, text = "Hello", searches = "1")
    assertCaughtNote(searchForNote)
    assertCaughtNote(noteForSearch)
  }

  /**
   * Clicking an editable field observes `WindowInsets.Type.ime()` visibility after settling on API
   * 30+: when both legacy `EditText` and migrated `OutlinedTextField` keep the IME open,
   * [TraceDiff.IME_VISIBLE] is `MATCHED` in `reportOnlyChecks`; when the migrated screen dismisses
   * the IME, it is reported as `UNMATCHED` in `reportOnlyChecks` without failing
   * `developerVerdict`.
   */
  @Test
  fun clickOnEditableField_recordsImeVisibility_asReportOnlyCheck() {
    val actions = listOf(UiAction.Click(UiTarget(editable = true)))

    val imeExtras = CaptureExtras(imeVisibility = true)
    val matched =
      harness.runAndDiff(
        "ime_open",
        actions,
        imeExtras,
        { viewWithImeInsets(it, imeVisible = true) },
        { composeOutlinedWithImeInsets(it, imeVisible = true) },
      )
    val dismissed =
      harness.runAndDiff(
        "ime_dismissed",
        actions,
        imeExtras,
        { viewWithImeInsets(it, imeVisible = true) },
        { composeOutlinedWithImeInsets(it, imeVisible = false) },
      )

    val matchedSummary = ReportText.summary(matched)
    assertWithMessage(matchedSummary).that(matched.stop).isNull()
    assertWithMessage(matchedSummary)
      .that(matched.verdict(Category.BEHAVIOR))
      .isEqualTo(Verdict.MATCHED)
    val matchedIme =
      matched.steps.single().reportOnlyChecks.single { it.dimension == TraceDiff.IME_VISIBLE }
    assertWithMessage(matchedSummary).that(matchedIme.verdict).isEqualTo(Verdict.MATCHED)
    assertWithMessage(matchedSummary).that(matchedIme.legacy).isEqualTo("true")
    assertWithMessage(matchedSummary).that(matchedIme.migrated).isEqualTo("true")

    val dismissedSummary = ReportText.summary(dismissed)
    assertWithMessage(dismissedSummary).that(dismissed.stop).isNull()
    assertWithMessage(dismissedSummary)
      .that(dismissed.verdict(Category.BEHAVIOR))
      .isEqualTo(Verdict.MATCHED)
    assertWithMessage(dismissedSummary)
      .that(dismissed.developerVerdict)
      .isEqualTo(Verdict.MATCHED)
    assertWithMessage(dismissedSummary)
      .that(dismissed.steps.single().checks.none { it.dimension == TraceDiff.IME_VISIBLE })
      .isTrue()
    val dismissedIme =
      dismissed.steps.single().reportOnlyChecks.single { it.dimension == TraceDiff.IME_VISIBLE }
    assertWithMessage(dismissedSummary).that(dismissedIme.verdict).isEqualTo(Verdict.UNMATCHED)
    assertWithMessage(dismissedSummary).that(dismissedIme.category).isEqualTo(Category.BEHAVIOR)
    assertWithMessage(dismissedSummary).that(dismissedIme.legacy).isEqualTo("true")
    assertWithMessage(dismissedSummary).that(dismissedIme.migrated).isEqualTo("false")
  }

  /**
   * Clicking an editable field retains focus on both legacy `EditText` and migrated
   * `OutlinedTextField`; when a migrated `OutlinedTextField` immediately loses focus after click
   * (for example `focusManager.clearFocus()` during a host relayout cycle),
   * [AffordanceDiff.FOCUSED] flags `UNMATCHED` (`true -> false`).
   */
  @Test
  fun clickOnEditableField_postClickFocusLossMutant_isCaughtByFocusedCheck() {
    val actions = listOf(UiAction.Click(UiTarget(editable = true)))

    val matched =
      harness.runAndDiff(
        "focus_retained",
        actions,
        { viewWithImeInsets(it, imeVisible = null) },
        { composeOutlinedWithImeInsets(it, imeVisible = null, clearFocusOnFocus = false) },
      )
    val lostFocus =
      harness.runAndDiff(
        "focus_lost",
        actions,
        { viewWithImeInsets(it, imeVisible = null) },
        { composeOutlinedWithImeInsets(it, imeVisible = null, clearFocusOnFocus = true) },
      )

    val matchedSummary = ReportText.summary(matched)
    assertWithMessage(matchedSummary).that(matched.stop).isNull()
    // Under default Robolectric runs without CaptureExtras(imeVisibility = true), imeVisible is
    // omitted so Robolectric's synthetic false insets do not emit misleading MATCHED checks.
    assertWithMessage(matchedSummary)
      .that(matched.steps.single().checks.none { it.dimension == TraceDiff.IME_VISIBLE })
      .isTrue()
    assertWithMessage(matchedSummary)
      .that(matched.steps.single().reportOnlyChecks.none { it.dimension == TraceDiff.IME_VISIBLE })
      .isTrue()
    val matchedSettled = checkNotNull(matched.steps.single().settledReport)
    val matchedFocused =
      matchedSettled.states.flatMap { it.checks }.filter { it.dimension == AffordanceDiff.FOCUSED }
    assertWithMessage(matchedSummary).that(matchedFocused).isNotEmpty()
    for (check in matchedFocused) {
      assertWithMessage(matchedSummary).that(check.verdict).isEqualTo(Verdict.MATCHED)
    }

    val lostSummary = ReportText.summary(lostFocus)
    assertWithMessage(lostSummary).that(lostFocus.stop).isNull()
    assertWithMessage(lostSummary).that(lostFocus.developerVerdict).isEqualTo(Verdict.UNMATCHED)
    val lostSettled = checkNotNull(lostFocus.steps.single().settledReport)
    val lostFocused =
      lostSettled.states
        .flatMap { it.checks }
        .single { it.dimension == AffordanceDiff.FOCUSED && it.verdict == Verdict.UNMATCHED }
    assertWithMessage(lostSummary).that(lostFocused.legacy).isEqualTo("true")
    assertWithMessage(lostSummary).that(lostFocused.migrated).isEqualTo("false")
  }

  private fun viewWithImeInsets(activity: ComponentActivity, imeVisible: Boolean?): TraceScenario {
    val edit = field(activity, NOTE)
    val container =
      ImeInsetsFrameLayout(activity, imeVisible).apply {
        setBackgroundColor(AndroidColor.WHITE)
        addView(edit)
      }
    harness.mountView(activity, container)
    return TraceScenario(root = if (imeVisible != null) container else activity.window.decorView)
  }

  private fun composeOutlinedWithImeInsets(
    activity: ComponentActivity,
    imeVisible: Boolean?,
    clearFocusOnFocus: Boolean = false,
  ): TraceScenario {
    val decor =
      harness.mountCompose(activity) {
        var value by remember { mutableStateOf("") }
        val focusManager = LocalFocusManager.current
        OutlinedTextField(
          value = value,
          onValueChange = { value = it },
          placeholder = { Text(NOTE) },
          singleLine = true,
          modifier =
            Modifier.size(FIELD_WIDTH_DP.dp, 56.dp).onFocusChanged { state ->
              if (clearFocusOnFocus && state.isFocused) {
                focusManager.clearFocus()
              }
            },
        )
      }
    if (imeVisible == null) return TraceScenario(root = decor)
    val content = decor.findViewById<FrameLayout>(android.R.id.content)
    val composeChild = content.getChildAt(0)
    content.removeView(composeChild)
    val wrapper = ImeInsetsFrameLayout(activity, imeVisible).apply { addView(composeChild) }
    content.addView(wrapper)
    return TraceScenario(root = wrapper)
  }

  /**
   * A container that exposes a synthetic `WindowInsets` with `WindowInsets.Type.ime()` set to
   * [imeVisible] from [getRootWindowInsets] when non-null, simulating device IME insets under
   * Robolectric.
   */
  private class ImeInsetsFrameLayout(
    activity: ComponentActivity,
    private val imeVisible: Boolean?,
  ) : FrameLayout(activity) {
    override fun getRootWindowInsets(): WindowInsets? {
      if (imeVisible == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
        return super.getRootWindowInsets()
      }
      return WindowInsets.Builder().setVisible(WindowInsets.Type.ime(), imeVisible).build()
    }
  }

  private fun assertMatchedNote(report: TraceDiffReport, text: String, searches: String) {
    val summary = ReportText.summary(report)
    assertWithMessage(summary).that(report.stop).isNull()
    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.MATCHED)
    val checks = report.steps.last().checks
    assertWithMessage(summary).that(checks.single { it.dimension == "text" }.legacy).isEqualTo(text)
    assertWithMessage(summary)
      .that(checks.single { it.dimension == "searches" }.legacy)
      .isEqualTo(searches)
  }

  /** The new line and the search count differ after the action key. */
  private fun assertCaughtNote(report: TraceDiffReport) {
    val summary = ReportText.summary(report)
    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.UNMATCHED)
    val checks = report.steps.last().checks
    for (kind in listOf("text", "searches")) {
      assertWithMessage(summary)
        .that(checks.single { it.dimension == kind }.verdict)
        .isEqualTo(Verdict.UNMATCHED)
    }
  }

  /** The probe of a note field: its text, with a new line written `\n`, and the searches. */
  private fun noteFacts(text: String, searches: Int): List<Fact> =
    listOf(Fact("text", text.replace("\n", "\\n")), Fact("searches", searches.toString()))

  /** A multi-line `EditText`, or with [multiLine] `false` a single-line one with `actionSearch`. */
  private fun viewNote(activity: ComponentActivity, multiLine: Boolean): TraceScenario {
    var searches = 0
    val note =
      field(activity, NOTE).apply {
        if (multiLine) {
          setSingleLine(false)
          inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        } else {
          imeOptions = EditorInfo.IME_ACTION_SEARCH
        }
        setOnEditorActionListener { _, actionId, _ ->
          if (actionId == EditorInfo.IME_ACTION_SEARCH) searches++
          actionId == EditorInfo.IME_ACTION_SEARCH
        }
      }
    val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    root.addView(note)
    return TraceScenario(
      root = harness.mountView(activity, root),
      stateProbe = { noteFacts(note.text.toString(), searches) },
    )
  }

  /**
   * A multi-line `BasicTextField` with the default IME action, or with [multiLine] `false` a
   * single-line one with `ImeAction.Search`.
   */
  @Suppress("DEPRECATION") // The value and onValueChange `BasicTextField`, as apps write it.
  private fun composeNote(activity: ComponentActivity, multiLine: Boolean): TraceScenario {
    var searches = 0
    var text = ""
    val root =
      harness.mountCompose(activity) {
        var value by remember { mutableStateOf("") }
        text = value
        BasicTextField(
          value = value,
          onValueChange = { value = it },
          modifier = Modifier.size(FIELD_WIDTH_DP.dp, FIELD_HEIGHT_DP.dp),
          textStyle = harness.redStyle,
          singleLine = !multiLine,
          cursorBrush = SolidColor(Color.Transparent),
          keyboardOptions =
            if (multiLine) KeyboardOptions.Default
            else KeyboardOptions(imeAction = ImeAction.Search),
          keyboardActions = KeyboardActions(onSearch = { searches++ }),
          decorationBox = { inner ->
            Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
              if (value.isEmpty()) BasicText(NOTE, style = harness.redStyle)
              inner()
            }
          },
        )
      }
    return TraceScenario(root = root, stateProbe = { noteFacts(text, searches) })
  }

  private fun viewFields(activity: ComponentActivity, connects: Boolean = true): TraceScenario {
    val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    val first = field(activity, FIRST, connects).apply { imeOptions = EditorInfo.IME_ACTION_NEXT }
    val last = field(activity, LAST).apply { imeOptions = EditorInfo.IME_ACTION_DONE }
    root.addView(first)
    root.addView(last)
    val decor = harness.mountView(activity, root)
    first.requestFocus()
    return TraceScenario(
      root = decor,
      stateProbe = {
        val focused =
          when {
            first.isFocused -> FIRST
            last.isFocused -> LAST
            else -> ""
          }
        listOf(Fact("focused", focused))
      },
    )
  }

  private fun composeFields(
    activity: ComponentActivity,
    movesFocus: Boolean = true,
  ): TraceScenario {
    var focused = ""
    val root =
      harness.mountCompose(activity) {
        val requester = remember { FocusRequester() }
        Column {
          ComposeField(
            FIRST,
            ImeAction.Next,
            Modifier.focusRequester(requester),
            if (movesFocus) KeyboardActions.Default else KeyboardActions(onNext = {}),
          ) {
            if (it) focused = FIRST
          }
          ComposeField(LAST, ImeAction.Done, Modifier, KeyboardActions.Default) {
            if (it) focused = LAST
          }
        }
        LaunchedEffect(Unit) { requester.requestFocus() }
      }
    return TraceScenario(root = root, stateProbe = { listOf(Fact("focused", focused)) })
  }

  @Suppress("DEPRECATION")
  @Composable
  private fun ComposeField(
    hint: String,
    action: ImeAction,
    modifier: Modifier,
    actions: KeyboardActions,
    onFocus: (Boolean) -> Unit,
  ) {
    var value by remember { mutableStateOf("") }
    BasicTextField(
      value = value,
      onValueChange = { value = it },
      modifier =
        modifier.size(FIELD_WIDTH_DP.dp, FIELD_HEIGHT_DP.dp).onFocusChanged {
          onFocus(it.isFocused)
        },
      textStyle = harness.redStyle,
      singleLine = true,
      cursorBrush = SolidColor(Color.Transparent),
      keyboardOptions = KeyboardOptions(imeAction = action, showKeyboardOnFocus = false),
      keyboardActions = actions,
      decorationBox = { inner ->
        Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
          if (value.isEmpty()) BasicText(hint, style = harness.redStyle)
          inner()
        }
      },
    )
  }

  /** A field that gives no input connection unless [connects]. */
  private class Field(activity: ComponentActivity, private val connects: Boolean) :
    EditText(activity) {
    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? =
      if (connects) super.onCreateInputConnection(outAttrs) else null
  }

  private fun field(activity: ComponentActivity, hint: String, connects: Boolean = true): EditText =
    Field(activity, connects).apply {
      layoutParams =
        LinearLayout.LayoutParams(
          harness.px(activity, FIELD_WIDTH_DP),
          harness.px(activity, FIELD_HEIGHT_DP),
        )
      gravity = Gravity.TOP or Gravity.START
      background = null
      setPadding(
        harness.px(activity, 16),
        harness.px(activity, 12),
        harness.px(activity, 16),
        harness.px(activity, 12),
      )
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
      setTextColor(AndroidColor.RED)
      setHintTextColor(AndroidColor.RED)
      this.hint = hint
      includeFontPadding = false
      isCursorVisible = false
      setSingleLine(true)
    }

  private companion object {
    const val FIRST = "First name"
    const val LAST = "Last name"
    const val NOTE = "Note"
    const val FIELD_WIDTH_DP = 200
    const val FIELD_HEIGHT_DP = 48
  }
}
