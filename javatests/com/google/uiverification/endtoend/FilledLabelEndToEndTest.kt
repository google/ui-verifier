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
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TextContentAspect
import com.google.uiverification.diff.Finding
import com.google.uiverification.diff.Verdict
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Runs a default filled `TextInputLayout` with text against a default Material 3 `TextField`
 * through the whole oracle, and checks the collapsed label (see [EndToEnd]).
 *
 * The capture declares the filled-box label's baseline and font size unobservable, since no public
 * value gives them (docs/material_capture.md, "Collapsed label in the filled box"), so the label is
 * compared on its text and its aligned edge, and its missing vertical position is unobservable
 * (docs/diff.md, "Verdicts"). The label is matched, with or without an error shown, and a label
 * with other text is unmatched. A label drawn larger or lower inside the box is a style detail that
 * is not reported. Nothing moves the View screen into place, so only the label's finding is
 * checked.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
open class FilledLabelEndToEndTest {

  private lateinit var activity: ComponentActivity
  private lateinit var e2e: EndToEnd

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    e2e = EndToEnd(activity)
  }

  @Test
  fun defaultWidgets_labelMatchesOnItsTextAndEdge() {
    val result = e2e.diff(legacy = ::filledLayout, migrated = { MaterialField() })
    val label = labelFinding(result)
    val summary = result.summary
    assertWithMessage(summary).that(label.verdict).isEqualTo(Verdict.MATCHED)
    // What the label's capture does not have by design is listed, in the finding and the report.
    assertWithMessage(summary)
      .that(label.checks.filter { it.verdict == Verdict.UNOBSERVABLE }.map { it.dimension })
      .containsExactly(
        "line count",
        "right",
        "first baseline",
        "last baseline",
        "color",
        "font size",
        "font weight",
        "italic",
        "no vertical position compared",
      )
    assertWithMessage(summary).that(summary).contains("right not observable -> ")
    for (dimension in listOf("text", "left")) {
      assertWithMessage("$summary\n$dimension")
        .that(label.checks.single { it.dimension == dimension }.verdict)
        .isEqualTo(Verdict.MATCHED)
    }
    assertWithMessage(summary)
      .that(
        label.checks.filter { it.verdict == Verdict.UNMATCHED || it.verdict == Verdict.UNVERIFIED }
      )
      .isEmpty()
  }

  /**
   * A label five times larger or 6 dp lower inside the filled box is a style detail that the
   * label's capture does not observe (docs/material_capture.md, "Collapsed label in the filled
   * box"): its text and edge still match.
   */
  @Test
  fun labelLargerOrLower_isNotReportedOnTheLabel() {
    for (migrated in
      listOf<@Composable () -> Unit>(
        { MaterialField(sizeFactor = 5f) },
        { MaterialField(offsetDp = 6) },
      )) {
      val result = e2e.diff(legacy = ::filledLayout, migrated = migrated)
      assertWithMessage(result.summary)
        .that(labelFinding(result).verdict)
        .isEqualTo(Verdict.MATCHED)
    }
  }

  /** With an error shown, the label is compared on its text and edge as without one. */
  @Test
  fun labelWithAnError_isMatchedOnItsTextAndEdge() {
    val result =
      e2e.diff(
        legacy = { context -> filledLayout(context).also { layoutOf(it).error = "Wrong" } },
        migrated = { MaterialField() },
      )
    val label = labelFinding(result)
    assertWithMessage(result.summary).that(label.verdict).isEqualTo(Verdict.MATCHED)
    assertWithMessage(result.summary)
      .that(label.checks.filter { it.verdict == Verdict.UNOBSERVABLE }.map { it.dimension })
      .containsAtLeast("first baseline", "font size", "no vertical position compared")
  }

  @Test
  fun labelWithOtherText_isUnmatched() {
    val result = e2e.diff(legacy = ::filledLayout, migrated = { MaterialField(text = "Phone") })
    assertInk(result, EndToEnd.InkChange.OtherGlyphs(sameBox = false))
    val label = labelFinding(result)
    assertWithMessage(result.summary).that(label.verdict).isEqualTo(Verdict.UNMATCHED)
    assertWithMessage(result.summary).that(unmatched(label)).containsAnyOf("text", "missing")
  }

  /**
   * With empty fields the labels are expanded. The `TextInputLayout` capture reports the expanded
   * label's font size and color, and declares its weight and slant, which no public value gives
   * (docs/material_capture.md, "Style of the expanded label"). The declared dimensions are listed
   * as unobservable and do not keep the label from being matched.
   */
  @Test
  fun emptyFields_expandedLabelMatchesOnItsSizeAndColor() {
    val result =
      e2e.diff(
        legacy = { context -> filledLayout(context, input = "") },
        migrated = { MaterialField(input = "") },
      )
    val label = expandedLabelFinding(result)
    val summary = result.summary
    assertWithMessage(summary).that(label.verdict).isEqualTo(Verdict.MATCHED)
    assertWithMessage(summary)
      .that(label.checks.filter { it.verdict == Verdict.MATCHED }.map { it.dimension })
      .containsExactly(
        "text",
        "line count",
        "left",
        "right",
        "first baseline",
        "last baseline",
        "color",
        "font size",
        "opacity",
      )
    assertWithMessage(summary)
      .that(label.checks.filter { it.verdict == Verdict.UNOBSERVABLE }.map { it.dimension })
      .containsExactly("font weight", "italic")
    assertWithMessage(summary)
      .that(label.checks.filter { it.verdict == Verdict.UNVERIFIED })
      .isEmpty()
  }

  @Test
  fun emptyFields_expandedLabelLarger_isUnmatchedOnTheSize() {
    val result =
      e2e.diff(
        legacy = { context -> filledLayout(context, input = "") },
        migrated = { MaterialField(input = "", sizeFactor = 1.5f) },
      )
    assertInk(result, EndToEnd.InkChange.Larger, input = "")
    val label = expandedLabelFinding(result)
    assertWithMessage(result.summary).that(label.verdict).isEqualTo(Verdict.UNMATCHED)
    assertWithMessage(result.summary).that(unmatched(label)).contains("font size")
  }

  @Test
  fun emptyFields_expandedLabelInAnotherColor_isUnmatchedOnTheColor() {
    val result =
      e2e.diff(
        legacy = { context -> filledLayout(context, input = "") },
        migrated = { MaterialField(input = "", color = Color(EndToEnd.OTHER_RED)) },
      )
    assertInk(result, EndToEnd.InkChange.Recolored(EndToEnd.OTHER_RED), input = "")
    val label = expandedLabelFinding(result)
    assertWithMessage(result.summary).that(label.verdict).isEqualTo(Verdict.UNMATCHED)
    assertWithMessage(result.summary).that(unmatched(label)).containsExactly("color")
  }

  /** The finding of the legacy expanded label in state A. */
  private fun expandedLabelFinding(result: EndToEnd.Result): Finding =
    result.report.findings.single { it.legacy is TextAspect }

  /**
   * Checks that the mutant draws its red ink as [change] says, compared with the unmutated Material
   * 3 field holding [input]. The default widgets do not draw their labels at the same place, so the
   * legacy ink is not the base.
   */
  private fun assertInk(
    result: EndToEnd.Result,
    change: EndToEnd.InkChange,
    input: String = INPUT,
  ) {
    val base = e2e.showCompose { MaterialField(input = input) }.ink
    e2e.assertInk(result.summary, change, base = base, changed = result.migrated.ink)
  }

  /** The finding of the legacy collapsed label in state A. */
  private fun labelFinding(result: EndToEnd.Result): Finding =
    result.report.findings.single { it.legacy is TextContentAspect }

  private fun unmatched(finding: Finding): List<String> =
    finding.checks.filter { it.verdict == Verdict.UNMATCHED }.map { it.dimension }

  private fun layoutOf(frame: View): TextInputLayout =
    (frame as FrameLayout).getChildAt(0) as TextInputLayout

  /** A filled `TextInputLayout` with its Material 3 style, holding [input], with a red label. */
  private fun filledLayout(context: Context, input: String = INPUT): View {
    val themed = ContextThemeWrapper(context, R.style.Theme_Material3_Light_NoActionBar)
    val layout = TextInputLayout(themed, null, R.attr.textInputFilledStyle)
    val field = TextInputEditText(layout.context)
    field.setText(input)
    layout.hint = LABEL
    layout.defaultHintTextColor = ColorStateList.valueOf(AndroidColor.RED)
    layout.hintTextColor = ColorStateList.valueOf(AndroidColor.RED)
    layout.addView(field, LinearLayout.LayoutParams(MATCH, WRAP))
    return FrameLayout(context).apply {
      addView(layout, FrameLayout.LayoutParams(MATCH, WRAP))
      layoutParams = FrameLayout.LayoutParams(MATCH, WRAP)
    }
  }

  /** A default Material 3 `TextField` holding [input], with a red label, possibly mutated. */
  @Composable
  private fun MaterialField(
    text: String = LABEL,
    sizeFactor: Float = 1f,
    offsetDp: Int = 0,
    input: String = INPUT,
    color: Color = Color.Red,
  ) {
    val state = rememberTextFieldState(input)
    MaterialTheme {
      TextField(
        state,
        Modifier.fillMaxWidth(),
        label = {
          val style = LocalTextStyle.current
          Text(
            text,
            Modifier.offset(y = offsetDp.dp),
            color = color,
            style = style.copy(fontSize = style.fontSize * sizeFactor),
          )
        },
      )
    }
  }

  private companion object {
    const val LABEL = "Email"
    const val INPUT = "me"
    const val MATCH = FrameLayout.LayoutParams.MATCH_PARENT
    const val WRAP = FrameLayout.LayoutParams.WRAP_CONTENT
  }
}
