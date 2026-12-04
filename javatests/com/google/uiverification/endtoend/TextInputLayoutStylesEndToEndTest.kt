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

// The test compares Views against both Compose Material libraries, M2 and Material 3:
// UsingMaterialAndMaterial3Libraries silences AndroidX Compose lint, and Material2Import silences
// Google's internal M2-to-GM3 import check.
@file:Suppress("UsingMaterialAndMaterial3Libraries", "Material2Import")

package com.google.uiverification.endtoend

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color as AndroidColor
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.LocalTextStyle as M2LocalTextStyle
import androidx.compose.material.MaterialTheme as M2MaterialTheme
import androidx.compose.material.OutlinedTextField as M2OutlinedTextField
import androidx.compose.material.Text as M2Text
import androidx.compose.material.TextField as M2TextField
import androidx.compose.material.TextFieldDefaults as M2TextFieldDefaults
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TextFieldLabelScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TextContentAspect
import com.google.uiverification.aspect.TextDimension
import com.google.uiverification.diff.Check
import com.google.uiverification.diff.Diff
import com.google.uiverification.diff.Finding
import com.google.uiverification.diff.Verdict
import kotlin.math.abs
import kotlin.math.roundToInt
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Runs `TextInputLayout` styles other than the Material 3 default boxes against the Compose field a
 * developer would write for each, through the whole oracle (see [EndToEnd]), without moving either
 * screen:
 * - [Style.M2_FILLED], [Style.M2_OUTLINED]: the Material Components (M2) theme's filled and
 *   outlined layouts against the Compose Material (M2) `TextField` and `OutlinedTextField`.
 * - [Style.M3_FILLED_DENSE], [Style.M3_OUTLINED_DENSE]: the Material 3 dense layouts against a
 *   `BasicTextField` decorated by `TextFieldDefaults.decorator` or
 *   `OutlinedTextFieldDefaults.decorator` with a dense content padding (see [DenseField]).
 *
 * A layout without a box (`BOX_BACKGROUND_NONE`) has no idiomatic Compose counterpart: it draws its
 * collapsed label above the field, outside any container, and no Compose Material field does that
 * while it also expands the label into the empty field. It is not run here
 * (docs/material_capture.md, "Other TextInputLayout styles").
 *
 * Each scene is an empty field (state A: expanded label; state B, the probe: collapsed label above
 * the probe text) or a field with text (the reverse). The label is red, so each state's red ink is
 * the label's ink. Every scene checks, in both states, the label's ink offset (migrated minus
 * legacy, in pixels), that the captured baseline offset follows it within one pixel where the
 * label's capture gives a baseline (not for a collapsed label, whose baseline is declared
 * unobservable), and the unmatched dimensions of the label and of the field's text; nothing is
 * unverified. The field's text is checked against its ink in scenes that draw it in red and the
 * label in blue.
 *
 * The labels are matched where the two widgets draw them within the position tolerance. Where they
 * do not, the difference is in the ink, so these are expected differences of the toolkits, which a
 * user sees, and the scenes record them:
 * - Outlined (M2, M3 dense): the layout draws its expanded label 3 dp higher than Compose (6 px
 *   captured and 7 px of ink at xhdpi; at mdpi 2.5 px captured and 2 px of ink, since the layout
 *   draws the label at a half pixel and the glyphs fall on whole pixels), and its text 2 dp higher.
 *   The default Material 3 outlined pair does the same (`TextFieldEndToEndTest` moves its View
 *   screen into place).
 * - M2 filled: the layout draws its text 1.5 dp lower (3 px at xhdpi; 2 px at mdpi).
 * - M3 filled dense: the layout centers its expanded label on the field, which the dense style
 *   makes 2 dp shorter, so the label moves 1 dp up; Compose places the expanded label of a
 *   multi-line field from the top padding, so it does not move, and the two are 2 dp apart (4 px at
 *   xhdpi, 1 px at mdpi).
 *
 * A mutant per style draws the label 6 dp lower. The collapsed label's baseline is declared
 * unobservable, so the mutant is caught on the expanded label (of state A for M2 filled, of the
 * probed state otherwise).
 *
 * The tuned tests show how to write the Compose side so that it matches each style, with public
 * APIs only and without moving the View screen: a content padding through the decoration box, and
 * an offset of the expanded label alone (`TextFieldLabelScope.labelMinimizedProgress` in Material
 * 3; the field's emptiness and focus in M2). Each is matched in both states at both densities, with
 * every label and text ink offset within 2 px. See [TunedM2Field] and [TunedDenseField] for each
 * value and its source.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
open class TextInputLayoutStylesEndToEndTest {

  private lateinit var activity: ComponentActivity
  private lateinit var e2e: EndToEnd

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    e2e = EndToEnd(activity)
  }

  // M2 filled: the labels are matched; the text is 1.5 dp lower in the layout.

  @Test
  fun m2Filled_emptyField() {
    assertScene(
      Style.M2_FILLED,
      input = "",
      inA = State(labelInkDy = byDensity(xhdpi = 3, mdpi = 0)),
      inB =
        State(
          labelInkDy = byDensity(xhdpi = -2, mdpi = -1),
          textUnmatched = byDensity(xhdpi = BASELINES, mdpi = NONE),
        ),
    )
  }

  @Test
  fun m2Filled_fieldWithText() {
    assertScene(
      Style.M2_FILLED,
      input = INPUT,
      inA =
        State(
          labelInkDy = byDensity(xhdpi = -2, mdpi = -1),
          textUnmatched = byDensity(xhdpi = BASELINES, mdpi = NONE),
        ),
      inB = State(labelInkDy = byDensity(xhdpi = 3, mdpi = 0)),
    )
  }

  /** The layout draws its text 3 px lower at xhdpi (more than the tolerance), 2 px at mdpi. */
  @Test
  fun m2Filled_text_isLowerInTheLayout() {
    assertText(
      Style.M2_FILLED,
      inkDy = byDensity(xhdpi = -3, mdpi = -2),
      unmatched = byDensity(xhdpi = BASELINES, mdpi = NONE),
    )
  }

  /** The collapsed M2 label is placed by its baseline, which an offset does not move. */
  @Test
  fun m2Filled_expandedLabel6DpLower_isUnmatchedOnItsBaselines() {
    assertMutant(Style.M2_FILLED, input = "", unmatched = BASELINES)
  }

  // M2 outlined: the collapsed labels are matched; the expanded label and the text are higher in
  // the layout.

  @Test
  fun m2Outlined_emptyField() {
    assertScene(
      Style.M2_OUTLINED,
      input = "",
      inA = State(labelInkDy = byDensity(xhdpi = 7, mdpi = 2), labelUnmatched = BASELINES),
      inB =
        State(
          labelInkDy = byDensity(xhdpi = 2, mdpi = 1),
          textUnmatched = byDensity(xhdpi = BASELINES, mdpi = NONE),
        ),
    )
  }

  @Test
  fun m2Outlined_fieldWithText() {
    assertScene(
      Style.M2_OUTLINED,
      input = INPUT,
      inA =
        State(
          labelInkDy = byDensity(xhdpi = 2, mdpi = 1),
          textUnmatched = byDensity(xhdpi = BASELINES, mdpi = NONE),
        ),
      inB = State(labelInkDy = byDensity(xhdpi = 7, mdpi = 2), labelUnmatched = BASELINES),
    )
  }

  @Test
  fun m2Outlined_text_isHigherInTheLayout() {
    assertText(
      Style.M2_OUTLINED,
      inkDy = byDensity(xhdpi = 4, mdpi = 2),
      unmatched = byDensity(xhdpi = BASELINES, mdpi = NONE),
    )
  }

  @Test
  fun m2Outlined_collapsedLabel6DpLower_isCaughtOnlyOnTheExpandedLabel() {
    assertMutant(Style.M2_OUTLINED, input = INPUT, unmatched = NONE)
  }

  // M3 filled dense: the collapsed labels and the text are matched; the expanded label is 2 dp
  // higher in the layout.

  @Test
  fun m3FilledDense_emptyField() {
    assertScene(
      Style.M3_FILLED_DENSE,
      input = "",
      inA =
        State(
          labelInkDy = byDensity(xhdpi = 4, mdpi = 1),
          labelUnmatched = byDensity(xhdpi = BASELINES, mdpi = NONE),
        ),
      inB = State(labelInkDy = byDensity(xhdpi = -2, mdpi = -1)),
    )
  }

  @Test
  fun m3FilledDense_fieldWithText() {
    assertScene(
      Style.M3_FILLED_DENSE,
      input = INPUT,
      inA = State(labelInkDy = byDensity(xhdpi = -2, mdpi = -1)),
      inB =
        State(
          labelInkDy = byDensity(xhdpi = 4, mdpi = 1),
          labelUnmatched = byDensity(xhdpi = BASELINES, mdpi = NONE),
        ),
    )
  }

  @Test
  fun m3FilledDense_text_isMatched() {
    assertText(Style.M3_FILLED_DENSE, inkDy = byDensity(xhdpi = 1, mdpi = 0), unmatched = NONE)
  }

  /**
   * The baseline of the collapsed label of the filled box is declared unobservable, so the label 6
   * dp lower is not reported in state A (docs/material_capture.md, "Collapsed label in the filled
   * box"); the expanded label of the probed state is still unmatched.
   */
  @Test
  fun m3FilledDense_collapsedLabel6DpLower_isCaughtOnlyOnTheExpandedLabel() {
    assertMutant(Style.M3_FILLED_DENSE, input = INPUT, unmatched = NONE)
  }

  // M3 outlined dense: as M2 outlined.

  @Test
  fun m3OutlinedDense_emptyField() {
    assertScene(
      Style.M3_OUTLINED_DENSE,
      input = "",
      inA = State(labelInkDy = byDensity(xhdpi = 7, mdpi = 2), labelUnmatched = BASELINES),
      inB =
        State(
          labelInkDy = byDensity(xhdpi = 2, mdpi = 1),
          textUnmatched = byDensity(xhdpi = BASELINES, mdpi = NONE),
        ),
    )
  }

  @Test
  fun m3OutlinedDense_fieldWithText() {
    assertScene(
      Style.M3_OUTLINED_DENSE,
      input = INPUT,
      inA =
        State(
          labelInkDy = byDensity(xhdpi = 2, mdpi = 1),
          textUnmatched = byDensity(xhdpi = BASELINES, mdpi = NONE),
        ),
      inB = State(labelInkDy = byDensity(xhdpi = 7, mdpi = 2), labelUnmatched = BASELINES),
    )
  }

  @Test
  fun m3OutlinedDense_text_isHigherInTheLayout() {
    assertText(
      Style.M3_OUTLINED_DENSE,
      inkDy = byDensity(xhdpi = 4, mdpi = 2),
      unmatched = byDensity(xhdpi = BASELINES, mdpi = NONE),
    )
  }

  @Test
  fun m3OutlinedDense_collapsedLabel6DpLower_isCaughtOnlyOnTheExpandedLabel() {
    assertMutant(Style.M3_OUTLINED_DENSE, input = INPUT, unmatched = NONE)
  }

  // Tuned Compose fields ([TunedM2Field], [TunedDenseField]): matched in both states at both
  // densities, with every ink offset within the position tolerance.

  @Test
  fun m2FilledTuned_emptyField_isMatched() {
    assertScene(
      Style.M2_FILLED,
      input = "",
      inA = State(labelInkDy = byDensity(xhdpi = 1, mdpi = -1)),
      inB = State(labelInkDy = byDensity(xhdpi = 0, mdpi = 0)),
      tuned = true,
    )
  }

  @Test
  fun m2FilledTuned_fieldWithText_isMatched() {
    assertScene(
      Style.M2_FILLED,
      input = INPUT,
      inA = State(labelInkDy = byDensity(xhdpi = 0, mdpi = 0)),
      inB = State(labelInkDy = byDensity(xhdpi = 1, mdpi = -1)),
      tuned = true,
    )
  }

  @Test
  fun m2FilledTuned_text_isMatched() {
    assertText(
      Style.M2_FILLED,
      inkDy = byDensity(xhdpi = -1, mdpi = -1),
      unmatched = NONE,
      tuned = true,
    )
  }

  @Test
  fun m2OutlinedTuned_emptyField_isMatched() {
    assertScene(
      Style.M2_OUTLINED,
      input = "",
      inA = State(labelInkDy = byDensity(xhdpi = 1, mdpi = -1)),
      inB = State(labelInkDy = byDensity(xhdpi = 2, mdpi = 1)),
      tuned = true,
    )
  }

  @Test
  fun m2OutlinedTuned_fieldWithText_isMatched() {
    assertScene(
      Style.M2_OUTLINED,
      input = INPUT,
      inA = State(labelInkDy = byDensity(xhdpi = 2, mdpi = 1)),
      inB = State(labelInkDy = byDensity(xhdpi = 1, mdpi = -1)),
      tuned = true,
    )
  }

  @Test
  fun m2OutlinedTuned_text_isMatched() {
    assertText(
      Style.M2_OUTLINED,
      inkDy = byDensity(xhdpi = 0, mdpi = 0),
      unmatched = NONE,
      tuned = true,
    )
  }

  @Test
  fun m3FilledDenseTuned_emptyField_isMatched() {
    assertScene(
      Style.M3_FILLED_DENSE,
      input = "",
      inA = State(labelInkDy = byDensity(xhdpi = 0, mdpi = -1)),
      inB = State(labelInkDy = byDensity(xhdpi = -2, mdpi = -1)),
      tuned = true,
    )
  }

  @Test
  fun m3FilledDenseTuned_fieldWithText_isMatched() {
    assertScene(
      Style.M3_FILLED_DENSE,
      input = INPUT,
      inA = State(labelInkDy = byDensity(xhdpi = -2, mdpi = -1)),
      inB = State(labelInkDy = byDensity(xhdpi = 0, mdpi = -1)),
      tuned = true,
    )
  }

  @Test
  fun m3FilledDenseTuned_text_isMatched() {
    assertText(
      Style.M3_FILLED_DENSE,
      inkDy = byDensity(xhdpi = 1, mdpi = 0),
      unmatched = NONE,
      tuned = true,
    )
  }

  @Test
  fun m3OutlinedDenseTuned_emptyField_isMatched() {
    assertScene(
      Style.M3_OUTLINED_DENSE,
      input = "",
      inA = State(labelInkDy = byDensity(xhdpi = 1, mdpi = -1)),
      inB = State(labelInkDy = byDensity(xhdpi = 2, mdpi = 1)),
      tuned = true,
    )
  }

  @Test
  fun m3OutlinedDenseTuned_fieldWithText_isMatched() {
    assertScene(
      Style.M3_OUTLINED_DENSE,
      input = INPUT,
      inA = State(labelInkDy = byDensity(xhdpi = 2, mdpi = 1)),
      inB = State(labelInkDy = byDensity(xhdpi = 1, mdpi = -1)),
      tuned = true,
    )
  }

  @Test
  fun m3OutlinedDenseTuned_text_isMatched() {
    assertText(
      Style.M3_OUTLINED_DENSE,
      inkDy = byDensity(xhdpi = 0, mdpi = 0),
      unmatched = NONE,
      tuned = true,
    )
  }

  // Harness.

  /** A `TextInputLayout` style and its Compose counterpart. */
  enum class Style {
    M2_FILLED,
    M2_OUTLINED,
    M3_FILLED_DENSE,
    M3_OUTLINED_DENSE,
  }

  /**
   * One scene: [style] holding [input]. The label is red, unless [textRed], which draws the field's
   * text in red and the label in blue. [labelOffsetDp] moves the Compose label down (a mutant).
   * [tuned] replaces the Compose field by the one tuned to the layout ([TunedM2Field],
   * [TunedDenseField]).
   */
  private data class Scene(
    val style: Style,
    val input: String,
    val textRed: Boolean = false,
    val labelOffsetDp: Int = 0,
    val tuned: Boolean = false,
  )

  /**
   * What one state of a scene shows.
   *
   * @property labelInkDy the bottom of the migrated label's ink minus the legacy one's, in pixels.
   * @property labelUnmatched the unmatched dimensions of the label's finding; the others are
   *   matched or unobservable.
   * @property textUnmatched the unmatched dimensions of the field's text, if the state has text.
   */
  private data class State(
    val labelInkDy: Int,
    val labelUnmatched: Set<String> = NONE,
    val textUnmatched: Set<String> = NONE,
  )

  private fun <T> byDensity(xhdpi: T, mdpi: T): T =
    when (activity.resources.displayMetrics.density) {
      2f -> xhdpi
      1f -> mdpi
      else -> throw AssertionError("no measured values at this density")
    }

  /**
   * Diffs the scene of [style] holding [input] and checks each state against [inA] and [inB]: the
   * label's ink offset, that the captured baseline offset follows it within one pixel, the
   * unmatched dimensions of the label and of the text, and that nothing else is unmatched or
   * unverified.
   */
  private fun assertScene(
    style: Style,
    input: String,
    inA: State,
    inB: State,
    tuned: Boolean = false,
  ) {
    val scene = Scene(style, input, tuned = tuned)
    val result = diff(scene)
    val summary = result.summary
    val density = activity.resources.displayMetrics.density.toString()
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
    // The field is an affordance in both states, report-only, and its regions overlap.
    assertWithMessage(summary)
      .that((result.report.affordances + result.report.probedAffordances).map { it.verdict })
      .containsExactly(Verdict.MATCHED, Verdict.MATCHED)
    assertWithMessage(summary).that(result.dimensions(Verdict.UNVERIFIED)).isEmpty()
    assertState("A: $summary", result.report.findings, result.legacy.ink, result.migrated.ink, inA)
    assertState(
      "B: $summary",
      result.report.probedFindings,
      result.legacy.probedInk,
      result.migrated.probedInk,
      inB,
    )
    val differs =
      inA.labelUnmatched.isNotEmpty() ||
        inA.textUnmatched.isNotEmpty() ||
        inB.labelUnmatched.isNotEmpty() ||
        inB.textUnmatched.isNotEmpty()
    assertWithMessage(summary)
      .that(result.report.verdict)
      .isEqualTo(if (differs) Verdict.UNMATCHED else Verdict.MATCHED)
  }

  private fun assertState(
    summary: String,
    findings: List<Finding>,
    legacyInk: EndToEnd.Ink?,
    migratedInk: EndToEnd.Ink?,
    expected: State,
  ) {
    val label = findings.single(::isLabel)
    assertWithMessage(summary)
      .that(unmatched(label))
      .containsExactlyElementsIn(expected.labelUnmatched)
    val texts = findings.filter { !isLabel(it) }
    assertWithMessage(summary).that(texts.size).isAtMost(1)
    for (text in texts) {
      assertWithMessage(summary)
        .that(unmatched(text))
        .containsExactlyElementsIn(expected.textUnmatched)
    }
    if (expected.textUnmatched.isNotEmpty()) assertWithMessage(summary).that(texts).isNotEmpty()
    assertFollowsInk(summary, label, legacyInk, migratedInk, expected.labelInkDy)
  }

  /**
   * Checks that the red ink of the migrated screen is [inkDy] pixels below the legacy one, and that
   * the captured baselines of [finding] differ by the same within one pixel (the drawn texts have
   * no descenders, so the bottom of the ink is the baseline).
   */
  private fun assertFollowsInk(
    summary: String,
    finding: Finding,
    legacyInk: EndToEnd.Ink?,
    migratedInk: EndToEnd.Ink?,
    inkDy: Int,
  ) {
    assertWithMessage("$summary\nlegacy screen must draw red ink").that(legacyInk).isNotNull()
    assertWithMessage("$summary\nmigrated screen must draw red ink").that(migratedInk).isNotNull()
    val nonNullLegacyInk = checkNotNull(legacyInk) { "Legacy screen drew no red ink" }
    val nonNullMigratedInk = checkNotNull(migratedInk) { "Migrated screen drew no red ink" }
    val drawn = nonNullMigratedInk.bottom - nonNullLegacyInk.bottom
    assertWithMessage("$summary\nink offset").that(drawn).isEqualTo(inkDy.toFloat())
    // A collapsed label has no baseline (it is declared unobservable).
    val legacyBaseline = baseline(finding.legacy) ?: return
    val migratedBaseline =
      checkNotNull(baseline(finding.migrated)) { "Migrated finding has no baseline" }
    val captured = migratedBaseline - legacyBaseline
    assertWithMessage("$summary\ncaptured offset $captured, ink offset $drawn")
      .that(abs(captured - drawn))
      .isAtMost(1f)
  }

  /**
   * Draws the field's text of [style] in red with the label in blue, and checks the text's finding
   * in state A: its [unmatched] dimensions and its ink offset [inkDy], which its captured baseline
   * offset follows within one pixel.
   */
  private fun assertText(style: Style, inkDy: Int, unmatched: Set<String>, tuned: Boolean = false) {
    val result = diff(Scene(style, INPUT, textRed = true, tuned = tuned))
    val text = result.report.findings.single { !isLabel(it) }
    assertWithMessage(result.summary).that(unmatched(text)).containsExactlyElementsIn(unmatched)
    assertFollowsInk(result.summary, text, result.legacy.ink, result.migrated.ink, inkDy)
  }

  /**
   * Diffs the scene of [style] holding [input] against its Compose screen with the label 6 dp
   * lower, checks that the mutant's red ink is the unmutated Compose ink moved down by 6 dp, and
   * that the label is unmatched in state A on exactly [unmatched].
   */
  private fun assertMutant(style: Style, input: String, unmatched: Set<String>) {
    val mutant = Scene(style, input, labelOffsetDp = 6)
    val result = diff(mutant)
    val base = e2e.showCompose { Field(Scene(style, input)) }.ink
    e2e.assertInk(
      result.summary,
      EndToEnd.InkChange.Moved(dx = 0, dy = e2e.px(6)),
      base = base,
      changed = result.migrated.ink,
    )
    assertWithMessage(result.summary).that(result.report.verdict).isEqualTo(Verdict.UNMATCHED)
    val label = result.report.findings.single(::isLabel)
    assertWithMessage(result.summary).that(unmatched(label)).containsExactlyElementsIn(unmatched)
  }

  private fun diff(scene: Scene): EndToEnd.Result =
    e2e.diff(legacy = { context -> layout(context, scene) }, migrated = { Field(scene) })

  private fun isLabel(finding: Finding): Boolean =
    finding.checks.any { it.dimension == "text" && it.legacy == LABEL }

  private fun unmatched(finding: Finding): List<String> =
    finding.checks.filter { it.verdict == Verdict.UNMATCHED }.map { it.dimension }

  /**
   * The first baseline of [aspect], or `null` for a label whose baseline is declared unobservable.
   */
  private fun baseline(aspect: Aspect?): Float? =
    when (aspect) {
      is TextAspect -> aspect.firstBaseline
      is TextContentAspect ->
        aspect.firstBaseline
          ?: if (TextDimension.FIRST_BASELINE in aspect.unobservable) null
          else throw AssertionError("no baseline: $aspect")
      else -> throw AssertionError("not a text: $aspect")
    }

  /** The `TextInputLayout` of [scene], with its style from the theme, as inflation gives it. */
  private fun layout(context: Context, scene: Scene): View {
    val theme =
      when (scene.style) {
        Style.M2_FILLED,
        Style.M2_OUTLINED -> R.style.Theme_MaterialComponents_Light_NoActionBar
        Style.M3_FILLED_DENSE,
        Style.M3_OUTLINED_DENSE -> R.style.Theme_Material3_Light_NoActionBar
      }
    // The Material Components theme maps these to Widget.MaterialComponents.TextInputLayout.
    // FilledBox and .OutlinedBox, the Material 3 theme to Widget.Material3.TextInputLayout.
    // FilledBox.Dense and .OutlinedBox.Dense.
    val styleAttr =
      when (scene.style) {
        Style.M2_FILLED -> R.attr.textInputFilledStyle
        Style.M2_OUTLINED -> R.attr.textInputOutlinedStyle
        Style.M3_FILLED_DENSE -> R.attr.textInputFilledDenseStyle
        Style.M3_OUTLINED_DENSE -> R.attr.textInputOutlinedDenseStyle
      }
    val layout = TextInputLayout(ContextThemeWrapper(context, theme), null, styleAttr)
    val field = TextInputEditText(layout.context)
    field.setText(scene.input)
    if (scene.textRed) field.setTextColor(AndroidColor.RED)
    val labelColor =
      ColorStateList.valueOf(if (scene.textRed) AndroidColor.BLUE else AndroidColor.RED)
    layout.hint = LABEL
    layout.defaultHintTextColor = labelColor
    layout.hintTextColor = labelColor
    layout.addView(field, LinearLayout.LayoutParams(MATCH, WRAP))
    return FrameLayout(context).apply {
      addView(layout, FrameLayout.LayoutParams(MATCH, WRAP))
      layoutParams = FrameLayout.LayoutParams(MATCH, WRAP)
    }
  }

  /** The Compose counterpart of [layout] for [scene]. */
  @Composable
  private fun Field(scene: Scene) {
    val state = remember { TextFieldState(scene.input) }
    val labelColor = if (scene.textRed) Color.Blue else Color.Red
    if (scene.tuned) {
      when (scene.style) {
        Style.M2_FILLED,
        Style.M2_OUTLINED ->
          M2MaterialTheme {
            val style = M2LocalTextStyle.current
            TunedM2Field(
              state,
              outlined = scene.style == Style.M2_OUTLINED,
              textStyle = if (scene.textRed) style.copy(color = Color.Red) else style,
              labelColor = labelColor,
            )
          }
        Style.M3_FILLED_DENSE,
        Style.M3_OUTLINED_DENSE ->
          MaterialTheme {
            val style = LocalTextStyle.current
            TunedDenseField(
              scene.input,
              outlined = scene.style == Style.M3_OUTLINED_DENSE,
              textStyle = if (scene.textRed) style.copy(color = Color.Red) else style,
              labelColor = labelColor,
            )
          }
      }
      return
    }
    val labelModifier = Modifier.offset(y = scene.labelOffsetDp.dp)
    when (scene.style) {
      Style.M2_FILLED,
      Style.M2_OUTLINED ->
        M2MaterialTheme {
          val label: @Composable () -> Unit = { M2Text(LABEL, labelModifier, color = labelColor) }
          val style = M2LocalTextStyle.current
          val textStyle = if (scene.textRed) style.copy(color = Color.Red) else style
          if (scene.style == Style.M2_FILLED) {
            M2TextField(state, Modifier.fillMaxWidth(), textStyle = textStyle, label = label)
          } else {
            M2OutlinedTextField(
              state,
              Modifier.fillMaxWidth(),
              textStyle = textStyle,
              label = label,
            )
          }
        }
      Style.M3_FILLED_DENSE,
      Style.M3_OUTLINED_DENSE ->
        MaterialTheme {
          val style = LocalTextStyle.current
          DenseField(
            state,
            outlined = scene.style == Style.M3_OUTLINED_DENSE,
            textStyle = if (scene.textRed) style.copy(color = Color.Red) else style,
            label = { Text(LABEL, labelModifier, color = labelColor) },
          )
        }
    }
  }

  /**
   * A dense Material 3 field, built as `TextField` and `OutlinedTextField` build theirs (a
   * `BasicTextField` with the text color of the theme and a field decorator), with the padding of
   * the dense `TextInputLayout` styles (`Widget.Material3.TextInputLayout.FilledBox.Dense` and
   * `Widget.Material3.TextInputLayout.OutlinedBox.Dense` in Material Components 1.13.0). Those
   * styles differ from the default ones only in the field's vertical `android:paddingTop` and
   * `android:paddingBottom` in their `materialThemeOverlay`: filled 24 dp and 8 dp instead of 24 dp
   * and 10 dp (a 54 dp dense layout height), outlined 13 dp and 13 dp instead of 17 dp and 17 dp.
   * The same changes are applied to the Compose default paddings: filled `contentPaddingWithLabel`
   * 8 dp top and bottom, so 6 dp at the bottom (a 54 dp field, as the layout's); outlined content
   * padding 16 dp on every side (`OutlinedTextFieldDefaults.contentPaddingWithoutLabel`, written
   * out since Material3 1.4 calls it `contentPadding`), so 12 dp. Nothing else is changed, except
   * what `OutlinedTextField` adds itself: a top padding of half the collapsed label's line height,
   * so that the label above the outline is not cut off.
   */
  @Composable
  private fun DenseField(
    state: TextFieldState,
    outlined: Boolean,
    textStyle: TextStyle,
    label: @Composable TextFieldLabelScope.() -> Unit,
  ) {
    val interactions = remember { MutableInteractionSource() }
    val colors = MaterialTheme.colorScheme
    val labelHalfHeight =
      with(LocalDensity.current) { (MaterialTheme.typography.bodySmall.lineHeight / 2).toDp() }
    val decorator =
      if (outlined) {
        OutlinedTextFieldDefaults.decorator(
          state,
          enabled = true,
          lineLimits = TextFieldLineLimits.Default,
          outputTransformation = null,
          interactionSource = interactions,
          label = label,
          contentPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 12.dp),
        )
      } else {
        TextFieldDefaults.decorator(
          state,
          enabled = true,
          lineLimits = TextFieldLineLimits.Default,
          outputTransformation = null,
          interactionSource = interactions,
          label = label,
          contentPadding = TextFieldDefaults.contentPaddingWithLabel(bottom = 6.dp),
        )
      }
    BasicTextField(
      state,
      if (outlined) Modifier.fillMaxWidth().padding(top = labelHalfHeight)
      else Modifier.fillMaxWidth(),
      textStyle =
        textStyle.merge(TextStyle(color = textStyle.color.takeOrElse { colors.onSurface })),
      interactionSource = interactions,
      cursorBrush = SolidColor(colors.primary),
      decorator = decorator,
    )
  }

  /**
   * An M2 field tuned to the Material Components layout, built as M2 `TextField` and
   * `OutlinedTextField` build theirs (a `BasicTextField` with the theme's text color and cursor, an
   * M2 decoration box, the filled field's indicator line, the outlined field's top padding for its
   * label, and the minimum size). Only two values differ from the defaults:
   * - The content padding's top. Filled: 21 dp instead of `FirstBaselineOffset` 20 dp. It is the
   *   collapsed label's baseline, and the input text follows it 2 dp lower; the layout measures its
   *   collapsed label's baseline at 20.9 dp (41.8 px at xhdpi, 20.9 px at mdpi), and draws its text
   *   1.5 dp lower than the default M2 field. Outlined: 14 dp instead of 16 dp. It places both the
   *   input text and the expanded label; the layout draws its text 2 dp higher (4 px at xhdpi).
   * - The expanded label 1 dp higher, as the layout draws it (1.5 dp above the default M2 label in
   *   the filled box, 1 dp above its own text in the outlined box). M2 gives the label no expansion
   *   progress, so the label reads the field's state: expanded while the field is empty and has no
   *   focus, as the decoration box decides.
   *
   * M2 deprecated its decoration boxes with `VisualTransformation`, but they are the only M2 API
   * that sets the content padding.
   */
  @Suppress("DEPRECATION")
  @Composable
  private fun TunedM2Field(
    state: TextFieldState,
    outlined: Boolean,
    textStyle: TextStyle,
    labelColor: Color,
  ) {
    val interactions = remember { MutableInteractionSource() }
    val focused by interactions.collectIsFocusedAsState()
    val expanded = state.text.isEmpty() && !focused
    val label: @Composable () -> Unit = {
      M2Text(LABEL, Modifier.offset(y = if (expanded) (-1).dp else 0.dp), color = labelColor)
    }
    val colors =
      if (outlined) M2TextFieldDefaults.outlinedTextFieldColors()
      else M2TextFieldDefaults.textFieldColors()
    val textColor = textStyle.color.takeOrElse { colors.textColor(true).value }
    val box =
      if (outlined) {
        Modifier.padding(top = with(LocalDensity.current) { M2_OUTLINED_LABEL_TOP.toDp() })
      } else {
        with(M2TextFieldDefaults) { Modifier.indicatorLine(true, false, interactions, colors) }
      }
    BasicTextField(
      state,
      Modifier.fillMaxWidth()
        .then(box)
        .defaultMinSize(M2TextFieldDefaults.MinWidth, M2TextFieldDefaults.MinHeight),
      textStyle = textStyle.merge(TextStyle(color = textColor)),
      interactionSource = interactions,
      cursorBrush = SolidColor(colors.cursorColor(false).value),
      decorator = { inner ->
        val value = state.text.toString()
        if (outlined) {
          M2TextFieldDefaults.OutlinedTextFieldDecorationBox(
            value = value,
            innerTextField = inner,
            enabled = true,
            singleLine = false,
            visualTransformation = VisualTransformation.None,
            interactionSource = interactions,
            label = label,
            colors = colors,
            contentPadding = M2TextFieldDefaults.outlinedTextFieldPadding(top = 14.dp),
          )
        } else {
          M2TextFieldDefaults.TextFieldDecorationBox(
            value = value,
            innerTextField = inner,
            enabled = true,
            singleLine = false,
            visualTransformation = VisualTransformation.None,
            interactionSource = interactions,
            label = label,
            colors = colors,
            contentPadding = M2TextFieldDefaults.textFieldWithLabelPadding(top = 21.dp),
          )
        }
      },
    )
  }

  /**
   * [DenseField] tuned to the dense layout. It uses the `TextFieldState` decorators, whose label
   * scope gives the label's expansion progress (`TextFieldLabelScope.labelMinimizedProgress`, 0
   * expanded and 1 minimized), so that the label moves only while expanded, and smoothly. Only
   * these values differ from [DenseField]:
   * - Filled: the expanded label 2 dp higher. The layout centers its expanded label on its field
   *   and draws it 2 dp above the Compose label (4 px at xhdpi), which places it from the top
   *   padding.
   * - Outlined: the content padding's top 10 dp instead of 12 dp, which moves the input text and
   *   the expanded label; the layout draws its text 2 dp higher (4 px at xhdpi). And the expanded
   *   label 1 dp higher still, as the layout draws it 1 dp above its text.
   */
  @Composable
  private fun TunedDenseField(
    input: String,
    outlined: Boolean,
    textStyle: TextStyle,
    labelColor: Color,
  ) {
    val state = remember { TextFieldState(input) }
    val interactions = remember { MutableInteractionSource() }
    val colors = MaterialTheme.colorScheme
    val labelHalfHeight =
      with(LocalDensity.current) { (MaterialTheme.typography.bodySmall.lineHeight / 2).toDp() }
    val raise = if (outlined) 1.dp else 2.dp
    val label: @Composable TextFieldLabelScope.() -> Unit = {
      Text(
        LABEL,
        Modifier.offset {
          IntOffset(0, -(raise.toPx() * (1f - labelMinimizedProgress)).roundToInt())
        },
        color = labelColor,
      )
    }
    val decorator =
      if (outlined) {
        OutlinedTextFieldDefaults.decorator(
          state,
          enabled = true,
          lineLimits = TextFieldLineLimits.Default,
          outputTransformation = null,
          interactionSource = interactions,
          label = label,
          contentPadding = PaddingValues(start = 16.dp, top = 10.dp, end = 16.dp, bottom = 12.dp),
        )
      } else {
        TextFieldDefaults.decorator(
          state,
          enabled = true,
          lineLimits = TextFieldLineLimits.Default,
          outputTransformation = null,
          interactionSource = interactions,
          label = label,
          contentPadding = TextFieldDefaults.contentPaddingWithLabel(bottom = 6.dp),
        )
      }
    BasicTextField(
      state,
      if (outlined) Modifier.fillMaxWidth().padding(top = labelHalfHeight)
      else Modifier.fillMaxWidth(),
      textStyle =
        textStyle.merge(TextStyle(color = textStyle.color.takeOrElse { colors.onSurface })),
      interactionSource = interactions,
      cursorBrush = SolidColor(colors.primary),
      decorator = decorator,
    )
  }

  private companion object {
    const val LABEL = "Email"
    const val INPUT = "me"

    /**
     * The top padding that M2 `OutlinedTextField` adds above its outline for the collapsed label
     * (`OutlinedTextFieldTopPadding`, internal in M2's OutlinedTextField.kt).
     */
    val M2_OUTLINED_LABEL_TOP = 8.sp
    const val FIRST_BASELINE = "first baseline"
    val BASELINES = setOf(FIRST_BASELINE, "last baseline")
    val NONE = emptySet<String>()
    const val MATCH = FrameLayout.LayoutParams.MATCH_PARENT
    const val WRAP = FrameLayout.LayoutParams.WRAP_CONTENT
  }
}
