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
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldLabelScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.AffordanceAspect
import com.google.uiverification.capture.CaptureExtras
import com.google.uiverification.diff.AccessibilityDiff
import com.google.uiverification.diff.AffordanceDiff
import com.google.uiverification.diff.Check
import com.google.uiverification.diff.Diff
import com.google.uiverification.diff.DiffConfig
import com.google.uiverification.diff.Finding
import com.google.uiverification.diff.Verdict
import kotlin.math.roundToInt
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Runs text field screens through the whole oracle, from capture to verdict (see [EndToEnd]).
 *
 * Hints, placeholders, and labels are different aspect kinds on the two toolkits (docs/diff.md,
 * "Text of any kind"); the diff pairs them by their characters:
 * - An `EditText` hint and a Compose placeholder (scenes of `ViewComposeTextFieldEquivalenceTest`)
 *   are matched.
 * - A collapsed `TextInputLayout` label and a Material 3 label are matched. The dimensions that the
 *   collapsed label's capture does not have by design (docs/material_capture.md, D2, D3) are
 *   unobservable and listed (docs/diff.md, "Verdicts"): the line count, right end, last baseline,
 *   and style; in the filled box also the first baseline, so its vertical position is unobservable
 *   and it is matched on its text and edge.
 * - An expanded `TextInputLayout` label and a Material 3 label are matched, font size and color
 *   included. Its capture declares its weight and slant, which no public value gives
 *   (docs/material_capture.md, "Style of the expanded label"), so they are unobservable and listed;
 *   every other dimension is matched.
 *
 * The default `TextInputLayout` and the default Material 3 fields do not draw their labels and
 * texts at the same place (the captures follow the ink: for example, the outlined expanded label of
 * the `TextInputLayout` is drawn 3 dp higher), so the label scenes move the View screen into place
 * with public values: a padding around the layout, the field's top padding, and
 * `setBoxCollapsedPaddingTop`. Each scene checks that the labels then draw the same red ink.
 *
 * Every screen is compared twice: as shown (state A) and with its fields probed (state B,
 * docs/diff.md, "Probed state"), which clears a field that has text. The filled box can be moved
 * into place in both states. The outlined box cannot: the expanded `TextInputLayout` label is drawn
 * 1 dp above where its field draws text while Material 3 draws it there, and no public value
 * separates the two, so that scene expects the 1 dp difference in state B.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
open class TextFieldEndToEndTest {

  private lateinit var activity: ComponentActivity
  private lateinit var e2e: EndToEnd

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    e2e = EndToEnd(activity)
  }

  // Hints and placeholders.

  @Test
  fun fieldText() {
    e2e.assertMatched(
      legacy = { context -> field(context).apply { setText(SHORT) } },
      migrated = { Placeholder(text = "", initial = SHORT) },
    )
  }

  @Test
  fun hintAndPlaceholder() {
    e2e.assertMatched(legacy = ::hintView, migrated = { Placeholder() })
  }

  // A field in a clickable wrapper (docs/diff.md, "Enabled and focused state").

  /**
   * An `EditText` with room for an icon at its end against a `BasicTextField` that a clickable
   * `Box` wraps and focuses on a click, as screens do so that the whole box takes the tap, with the
   * room at the end of the box. The box, not the field, has the `EditText`'s center. Empty and
   * filled, focused and not, the screens match and the focus is compared between the two fields.
   * The accessibility snapshot pairs the empty `EditText`, which speaks no words and keeps its hint
   * as its name, with the field that speaks its placeholder, not with the box at its place.
   */
  @Test
  fun fieldInAClickableWrapper_isComparedWithTheField() {
    val e2e = EndToEnd(activity, extras = CaptureExtras(accessibility = true))
    for (filled in listOf(false, true)) {
      for (focused in listOf(false, true)) {
        val result =
          e2e.diff(
            legacy = { context -> wrappedLegacyField(context, filled, focused) },
            migrated = { WrappedField(filled, focused) },
            config = DiffConfig(accessibility = DiffConfig.Mode.REPORT),
          )
        val summary = "filled=$filled focused=$focused\n${result.summary}"
        assertWithMessage(summary).that(result.report.verdict).isEqualTo(Verdict.MATCHED)
        val fieldStates = fieldStates(result.report.states)
        assertWithMessage(summary).that(fieldStates).hasSize(1)
        val focus = fieldStates.single().checks.single { it.dimension == AffordanceDiff.FOCUSED }
        assertWithMessage(summary).that(focus.legacy).isEqualTo("$focused")
        assertWithMessage(summary).that(focus.verdict).isEqualTo(Verdict.MATCHED)
        val editable = ArrayList<Check>()
        for (finding in result.report.accessibilityReportOnly) {
          for (check in finding.checks) {
            if (check.dimension == AccessibilityDiff.EDITABLE) editable += check
          }
        }
        assertWithMessage(summary).that(editable).isNotEmpty()
        for (check in editable) {
          assertWithMessage(summary).that(check.verdict).isEqualTo(Verdict.MATCHED)
        }
      }
    }
  }

  /** The same wrapped field when it does not take the focus: unmatched on the field's focus. */
  @Test
  fun wrappedFieldThatDoesNotTakeTheFocus_isUnmatchedOnTheField() {
    val result =
      e2e.diff(
        legacy = { context -> wrappedLegacyField(context, filled = false, focused = true) },
        migrated = { WrappedField(filled = false, focused = false) },
      )
    assertWithMessage(result.summary).that(result.report.verdict).isEqualTo(Verdict.UNMATCHED)
    val focus =
      fieldStates(result.report.states).single().checks.single {
        it.dimension == AffordanceDiff.FOCUSED
      }
    assertWithMessage(result.summary).that(focus.verdict).isEqualTo(Verdict.UNMATCHED)
  }

  /**
   * When typing into a search bar hides a second field below it, both screens probe two fields,
   * show only the search bar in state B, restore both fields to state A, and match.
   */
  @Test
  fun searchFieldHidingSecondField_isMatchedAndRestored() {
    e2e.assertMatched(
      legacy = { context ->
        LinearLayout(context).apply {
          orientation = LinearLayout.VERTICAL
          val search = field(context).apply { hint = PLACEHOLDER }
          val filter = field(context).apply { hint = LABEL }
          search.addTextChangedListener(
            object : TextWatcher {
              override fun beforeTextChanged(
                s: CharSequence?,
                start: Int,
                count: Int,
                after: Int,
              ) {}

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
      },
      migrated = {
        val query = rememberTextFieldState("")
        val filter = rememberTextFieldState("")
        Column {
          BasicTextField(
            query,
            Modifier.size(FIELD_WIDTH_DP.dp, FIELD_HEIGHT_DP.dp),
            textStyle = RED,
            cursorBrush = NO_CURSOR,
            decorator =
              TextFieldDecorator { inner ->
                Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                  if (query.text.isEmpty()) BasicText(PLACEHOLDER, style = RED)
                  inner()
                }
              },
          )
          if (query.text.isEmpty()) {
            BasicTextField(
              filter,
              Modifier.size(FIELD_WIDTH_DP.dp, FIELD_HEIGHT_DP.dp),
              textStyle = RED,
              cursorBrush = NO_CURSOR,
              decorator =
                TextFieldDecorator { inner ->
                  Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    if (filter.text.isEmpty()) BasicText(LABEL, style = RED)
                    inner()
                  }
                },
            )
          }
        }
      },
    )
  }

  @Test
  fun hintAndMaterialPlaceholder() {
    e2e.assertMatched(
      legacy = { context ->
        field(context).apply {
          hint = PLACEHOLDER
          setPadding(e2e.px(16), m3TextTopPx(), e2e.px(16), 0)
          // The default size of a Material 3 text field.
          layoutParams = FrameLayout.LayoutParams(e2e.px(280), e2e.px(56))
        }
      },
      migrated = {
        MaterialTheme {
          TextField(
            rememberTextFieldState(""),
            textStyle = RED,
            placeholder = {
              Text(PLACEHOLDER, style = RED.copy(letterSpacing = 0.sp, lineHeight = 19.sp))
            },
          )
        }
      },
    )
  }

  @Test
  fun placeholderInAnotherColor_isUnmatchedOnTheColor() {
    e2e.assertUnmatched(
      legacy = ::hintView,
      migrated = { Placeholder(style = RED.copy(color = Color(EndToEnd.OTHER_RED))) },
      dimensions = setOf("color"),
      ink = EndToEnd.InkChange.Recolored(EndToEnd.OTHER_RED),
      only = true,
    )
  }

  @Test
  fun placeholderWithOtherText_isUnmatchedOnTheText() {
    e2e.assertUnmatched(
      legacy = ::hintView,
      migrated = { Placeholder(text = "Search catalag") },
      dimensions = setOf("text"),
      ink = EndToEnd.InkChange.OtherGlyphs(sameBox = true),
    )
  }

  /**
   * A placeholder drawn whatever the field holds looks like the hint while the field is empty
   * (state A), and is unexpected once the field has text (state B). The text is matched in both
   * states, and so is the field's report-only affordance. The ink shows it: the same in state A,
   * and the placeholder added to the probe text in state B.
   */
  @Test
  fun placeholderDrawnAlways_isUnmatchedOnlyInStateB() {
    e2e.assertUnmatched(
      legacy = ::hintView,
      migrated = { Placeholder(drawnAlways = true) },
      dimensions = setOf("unexpected"),
      ink = EndToEnd.InkChange.Same,
    ) { result ->
      e2e.assertInk(
        result.summary,
        EndToEnd.InkChange.Added,
        base = result.legacy.probedInk,
        changed = result.migrated.probedInk,
      )
      assertWithMessage(result.summary)
        .that(result.report.findings.map { it.verdict })
        .containsExactly(Verdict.MATCHED)
      assertWithMessage(result.summary)
        .that(result.report.probedFindings.map { it.verdict })
        .containsExactly(Verdict.MATCHED, Verdict.UNMATCHED)
      assertWithMessage(result.summary)
        .that((result.report.affordances + result.report.probedAffordances).map { it.verdict })
        .containsExactly(Verdict.MATCHED, Verdict.MATCHED)
    }
  }

  // Labels. The scenes move the View screen into place by pixel values measured at xhdpi, so they
  // run at xhdpi only (`TextFieldEndToEndMdpiTest` and `TextFieldEndToEndXxhdpiTest` skip them).

  /** State A: the label inside the empty field. State B: the label above the probe text. */
  @Test
  fun filledLabel_emptyField() {
    assertLabel(FILLED, inA = EXPANDED, inB = COLLAPSED)
  }

  /** State A: the label above the text. State B: the label inside the cleared field. */
  @Test
  fun filledLabel_fieldWithText() {
    assertLabel(FILLED.copy(text = INPUT), inA = COLLAPSED, inB = EXPANDED)
  }

  /**
   * The outlined `TextInputLayout` draws its expanded label 1 dp above where its field draws text,
   * and `OutlinedTextField` draws it exactly there; no public value of the layout moves one without
   * the other. With the collapsed label and the text in place (state A), the expanded label of the
   * cleared field (state B) is therefore 1 dp off, 2 px at xhdpi (baselines 81 px and 83 px). This
   * is within the position tolerance, so the diff does not report it.
   */
  @Test
  fun outlinedLabel_fieldWithText_expandedLabelOneDpHigher_isWithinTheTolerance() {
    assertLabel(OUTLINED, inA = COLLAPSED, inB = EXPANDED)
  }

  /**
   * The same collapsed label 2 dp lower: its baseline is declared unobservable, so the label
   * matches on its text and edge (docs/material_capture.md, D3). The legacy screen is the mutant
   * here: its ink is the migrated ink 4 px lower.
   */
  @Test
  fun outlinedLabelCollapsedLower_isNotReportedOnTheLabel() {
    assumeXhdpi()
    val lower = OUTLINED.copy(shiftPx = OUTLINED.shiftPx + 4, fieldTopPx = OUTLINED.fieldTopPx - 4)
    val result =
      e2e.diff(legacy = { context -> til(context, lower) }, migrated = { MaterialLabel(OUTLINED) })
    e2e.assertInk(
      result.summary,
      EndToEnd.InkChange.Moved(dx = 0, dy = 4),
      base = result.migrated.ink,
      changed = result.legacy.ink,
    )
    val label =
      result.report.findings.single { finding ->
        finding.checks.any { it.dimension == "text" && it.legacy == LABEL }
      }
    assertWithMessage(result.summary).that(label.verdict).isEqualTo(Verdict.MATCHED)
  }

  /** Without a label, Material 3 also centers the probe text of state B, which moves it. */
  @Test
  fun missingLabel_isUnmatchedAsMissing() {
    assumeXhdpi()
    e2e.assertUnmatched(
      legacy = { context -> til(context, FILLED) },
      migrated = { MaterialLabel(FILLED, labelText = null) },
      dimensions = setOf("missing"),
      ink = EndToEnd.InkChange.Gone,
    )
  }

  // Harness.

  /**
   * A `TextInputLayout` scene and its Material 3 counterpart. The pixel values move the View
   * screen's label and text to where Material 3 draws them.
   *
   * @property text the field's text in state A; a non-empty text collapses the label on both sides.
   * @property shiftPx the padding above the `TextInputLayout`.
   * @property fieldTopPx added to the field's top padding.
   * @property fieldBottomPx added to the field's bottom padding.
   * @property collapsedTopPx added to the layout's `boxCollapsedPaddingTop`.
   */
  private data class Label(
    val outlined: Boolean,
    val text: String,
    val shiftPx: Int,
    val fieldTopPx: Int,
    val fieldBottomPx: Int,
    val collapsedTopPx: Int,
  )

  /**
   * What the label's finding in one state should be.
   *
   * @property verdict the verdict of the finding.
   * @property matched the dimensions that are matched.
   * @property unobservable the dimensions that the legacy label does not have by design.
   * @property unmatched the dimensions that are unmatched; every check is in one of [matched],
   *   [unobservable], or [unmatched].
   */
  private data class LabelFinding(
    val verdict: Verdict,
    val matched: Set<String>,
    val unobservable: Set<String> = emptySet(),
    val unmatched: Set<String> = emptySet(),
  )

  /**
   * Checks that [label] draws the same red label on both sides in state A, and that in each state
   * every finding but the label's is matched and the label's finding is as expected.
   */
  private fun assertLabel(label: Label, inA: LabelFinding, inB: LabelFinding) {
    assumeXhdpi()
    val result =
      e2e.diff(legacy = { context -> til(context, label) }, migrated = { MaterialLabel(label) })
    val summary = result.summary
    val density = activity.resources.displayMetrics.density.toString()
    assertWithMessage("$summary\nthe labels must draw the same ink")
      .that(result.migrated.ink?.isNear(result.legacy.ink))
      .isTrue()
    assertWithMessage(summary)
      .that(result.report.screenChecks.filter { it.dimension !in Diff.CONDITIONS })
      .containsExactly(
        Check(Diff.PROBED_FIELDS, Verdict.MATCHED, "1", "1"),
        Check(Diff.PROBE_RESTORED, Verdict.MATCHED, "restored", "restored"),
      )
    assertWithMessage(summary)
      .that(result.report.screenChecks)
      .contains(Check(Diff.DENSITY, Verdict.MATCHED, density, density))
    assertWithMessage(summary)
      .that(result.report.screenChecks.map { it.verdict })
      .doesNotContain(Verdict.UNVERIFIED)
    // The field is an affordance in both states, report-only, and matched.
    assertWithMessage(summary)
      .that((result.report.affordances + result.report.probedAffordances).map { it.verdict })
      .containsExactly(Verdict.MATCHED, Verdict.MATCHED)
    assertLabelState("A: $summary", result.report.findings, inA)
    assertLabelState("B: $summary", result.report.probedFindings, inB)
    assertWithMessage(summary)
      .that(result.report.verdict)
      .isEqualTo(Verdict.combine(listOf(inA.verdict, inB.verdict)))
  }

  private fun assertLabelState(summary: String, findings: List<Finding>, expected: LabelFinding) {
    val label = findings.single { finding ->
      finding.checks.any { it.dimension == "text" && it.legacy == LABEL }
    }
    for (finding in findings) {
      if (finding !== label) {
        assertWithMessage(summary).that(finding.verdict).isEqualTo(Verdict.MATCHED)
      }
    }
    assertWithMessage(summary).that(label.verdict).isEqualTo(expected.verdict)
    assertWithMessage(summary)
      .that(label.checks.filter { it.verdict == Verdict.MATCHED }.map { it.dimension })
      .containsExactlyElementsIn(expected.matched)
    assertWithMessage(summary)
      .that(label.checks.filter { it.verdict == Verdict.UNOBSERVABLE }.map { it.dimension })
      .containsExactlyElementsIn(expected.unobservable)
    assertWithMessage(summary)
      .that(label.checks.filter { it.verdict == Verdict.UNMATCHED }.map { it.dimension })
      .containsExactlyElementsIn(expected.unmatched)
    assertWithMessage(summary)
      .that(label.checks.filter { it.verdict == Verdict.UNVERIFIED })
      .isEmpty()
  }

  /** The `TextInputLayout` of [label] in its Material 3 outlined or filled style. */
  private fun til(context: Context, label: Label): View {
    val themed = ContextThemeWrapper(context, R.style.Theme_Material3_Light_NoActionBar)
    val style = if (label.outlined) R.attr.textInputOutlinedStyle else R.attr.textInputFilledStyle
    val layout = TextInputLayout(themed, null, style)
    val field = TextInputEditText(layout.context)
    field.setText(label.text)
    layout.hint = LABEL
    layout.defaultHintTextColor = ColorStateList.valueOf(AndroidColor.RED)
    layout.hintTextColor = ColorStateList.valueOf(AndroidColor.RED)
    layout.addView(field, LinearLayout.LayoutParams(MATCH, WRAP))
    field.setPadding(
      field.paddingLeft,
      field.paddingTop + label.fieldTopPx,
      field.paddingRight,
      field.paddingBottom + label.fieldBottomPx,
    )
    layout.boxCollapsedPaddingTop = layout.boxCollapsedPaddingTop + label.collapsedTopPx
    return FrameLayout(context).apply {
      setPadding(0, label.shiftPx, 0, 0)
      addView(layout, FrameLayout.LayoutParams(MATCH, WRAP))
      layoutParams = FrameLayout.LayoutParams(MATCH, WRAP)
    }
  }

  @Composable
  private fun MaterialLabel(label: Label, labelText: String? = LABEL) {
    val state = rememberTextFieldState(label.text)
    MaterialTheme {
      val content: (@Composable TextFieldLabelScope.() -> Unit)? =
        if (labelText == null) null
        else {
          { Text(labelText, color = Color.Red) }
        }
      if (label.outlined) {
        OutlinedTextField(state, Modifier.fillMaxWidth(), label = content)
      } else {
        TextField(state, Modifier.fillMaxWidth(), label = content)
      }
    }
  }

  private fun hintView(context: Context): View = field(context).apply { hint = PLACEHOLDER }

  /**
   * A [field] hinted [WRAPPED_HINT] with [WRAPPER_ROOM_DP] of room at its end, holding [SHORT] if
   * [filled], that takes the focus when shown if [focused].
   */
  private fun wrappedLegacyField(context: Context, filled: Boolean, focused: Boolean): View =
    field(context).apply {
      hint = WRAPPED_HINT
      setPadding(e2e.px(16), e2e.px(12), e2e.px(16 + WRAPPER_ROOM_DP), e2e.px(12))
      if (filled) setText(SHORT)
      if (focused) post { requestFocus() }
    }

  /**
   * The counterpart of [wrappedLegacyField]: a clickable `Box` of the size of [field] that focuses
   * a `BasicTextField` [WRAPPER_ROOM_DP] narrower than itself, padded as [Placeholder] is.
   */
  @Composable
  private fun WrappedField(filled: Boolean, focused: Boolean) {
    val state = remember { TextFieldState(if (filled) SHORT else "") }
    val focusRequester = remember { FocusRequester() }
    Box(
      Modifier.size(FIELD_WIDTH_DP.dp, FIELD_HEIGHT_DP.dp).clickable {
        focusRequester.requestFocus()
      }
    ) {
      BasicTextField(
        state,
        Modifier.size((FIELD_WIDTH_DP - WRAPPER_ROOM_DP).dp, FIELD_HEIGHT_DP.dp)
          .focusRequester(focusRequester),
        textStyle = RED,
        cursorBrush = NO_CURSOR,
        decorator =
          TextFieldDecorator { inner ->
            Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
              if (state.text.isEmpty()) BasicText(WRAPPED_HINT, style = RED)
              inner()
            }
          },
      )
    }
    if (focused) LaunchedEffect(Unit) { focusRequester.requestFocus() }
  }

  /** The findings of [states] whose migrated element takes text. */
  private fun fieldStates(states: List<Finding>): List<Finding> = states.filter {
    val migrated = it.migrated
    migrated is AffordanceAspect && AffordanceAspect.Action.EDIT in migrated.actions
  }

  /**
   * A `BasicTextField` of the size of [field], holding [initial], that draws [text] in [style] as
   * its placeholder while it is empty, or always if [drawnAlways].
   */
  @Composable
  private fun Placeholder(
    text: String = PLACEHOLDER,
    style: TextStyle = RED,
    drawnAlways: Boolean = false,
    initial: String = "",
  ) = MaterialTheme {
    val state = rememberTextFieldState(initial)
    BasicTextField(
      state,
      Modifier.size(FIELD_WIDTH_DP.dp, FIELD_HEIGHT_DP.dp),
      textStyle = RED,
      cursorBrush = NO_CURSOR,
      decorator =
        TextFieldDecorator { inner ->
          Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            if (drawnAlways || state.text.isEmpty()) BasicText(text, style = style)
            inner()
          }
        },
    )
  }

  /**
   * A red `EditText` without background, font padding, or cursor, padded by 16 dp horizontally and
   * 12 dp vertically, the counterpart of a `BasicTextField` with that padding. Both have the same
   * fixed size, so that they take taps on the same region (an `EditText` that wraps its text
   * changes size when the probe changes the text), and draw the text at the top.
   */
  private fun field(context: Context): EditText =
    EditText(context).apply {
      layoutParams = FrameLayout.LayoutParams(e2e.px(FIELD_WIDTH_DP), e2e.px(FIELD_HEIGHT_DP))
      gravity = Gravity.TOP or Gravity.START
      background = null
      setPadding(e2e.px(16), e2e.px(12), e2e.px(16), e2e.px(12))
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
      setTextColor(AndroidColor.RED)
      setHintTextColor(AndroidColor.RED)
      includeFontPadding = false
      isCursorVisible = false
    }

  /**
   * Skips a label scene at other densities. Its pixel adjustments are measured at xhdpi and do not
   * put the View screen in place at other densities.
   */
  private fun assumeXhdpi() = assumeTrue(activity.resources.displayMetrics.density == 2f)

  /**
   * The top of the text in a Material 3 filled or outlined text field without a label, in pixels:
   * the 19 dp line centered in the 24 dp text box (`MinTextLineHeight` in Material 3's internal
   * `TextFieldImpl.kt`) 16 dp below the top (`TextFieldPadding`, also internal). Compose rounds the
   * centering offset to whole pixels, half up (37 px at xhdpi, 19 px at mdpi, 56 px at xxhdpi).
   */
  private fun m3TextTopPx(): Int = e2e.px(16) + ((e2e.px(24) - e2e.px(19)) / 2f).roundToInt()

  private companion object {
    val FILLED =
      Label(
        outlined = false,
        text = "",
        shiftPx = 2,
        fieldTopPx = 0,
        fieldBottomPx = 0,
        collapsedTopPx = -4,
      )
    val OUTLINED =
      Label(
        outlined = true,
        text = INPUT,
        shiftPx = 2,
        fieldTopPx = 2,
        fieldBottomPx = 0,
        collapsedTopPx = 0,
      )

    /** An expanded label: matched, with the weight and slant its capture declares unobservable. */
    val EXPANDED =
      LabelFinding(
        Verdict.MATCHED,
        matched =
          setOf(
            "text",
            "line count",
            "left",
            "right",
            "first baseline",
            "last baseline",
            "color",
            "font size",
            "opacity",
          ),
        unobservable = setOf("font weight", "italic"),
      )

    /**
     * A collapsed label in either box (docs/material_capture.md, D2, D3): matched on its text and
     * edge, and unobservable on what its capture does not have, its baseline and size included, so
     * on its vertical position too.
     */
    val COLLAPSED =
      LabelFinding(
        Verdict.MATCHED,
        matched = setOf("text", "left"),
        unobservable =
          setOf(
            "line count",
            "right",
            "first baseline",
            "last baseline",
            "color",
            "font size",
            "font weight",
            "italic",
            "no vertical position compared",
          ),
      )

    /** Text without descenders, so that the bottom of the ink is the last baseline. */
    const val SHORT = "Hello World"
    const val PLACEHOLDER = "Search catalog"
    const val WRAPPED_HINT = "Search tags"
    /** The room at the end of a wrapped field, for an icon. */
    const val WRAPPER_ROOM_DP = 32
    const val LABEL = "Email"
    const val INPUT = "me"
    const val FIELD_WIDTH_DP = 200
    const val FIELD_HEIGHT_DP = 48
    const val MATCH = FrameLayout.LayoutParams.MATCH_PARENT
    const val WRAP = FrameLayout.LayoutParams.WRAP_CONTENT

    val RED = TextStyle(color = Color.Red, fontSize = 16.sp)
    val NO_CURSOR = SolidColor(Color.Transparent)
  }
}
