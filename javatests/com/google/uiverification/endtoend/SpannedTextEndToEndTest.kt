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
import android.graphics.Color as AndroidColor
import android.graphics.Typeface
import android.text.Html
import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.text.style.MetricAffectingSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.diff.Diff
import com.google.uiverification.diff.TextDiff
import com.google.uiverification.diff.Verdict
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Text whose spans draw parts of it in other styles, through the whole oracle (docs/diff.md, "Text
 * with spans"). Both captures read the effective style of each run of characters, whatever spans
 * give it, so equivalent texts written with different spans are matched on their style runs, and a
 * run that lost or changed its style is unmatched:
 * - `Html.fromHtml` bold against a Compose bold span; a View `StyleSpan` and `ForegroundColorSpan`
 *   over one word against one Compose `SpanStyle` with both; size spans in px and in em; italic.
 * - Mutants: the bold dropped, the bold over another range, another color, another size, and italic
 *   dropped.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SpannedTextEndToEndTest {

  private lateinit var activity: ComponentActivity
  private lateinit var e2e: EndToEnd

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    e2e = EndToEnd(activity)
  }

  @Test
  fun htmlBold_againstABoldSpanStyle_isMatchedOnItsRuns() {
    val result =
      e2e.diff(
        legacy = { context ->
          view(context, Html.fromHtml("Hello <b>World</b>", Html.FROM_HTML_MODE_LEGACY))
        },
        migrated = { Compose(boldWorld()) },
      )
    assertRunsMatched(result)
    val text = result.legacy.capture.aspects.filterIsInstance<TextAspect>().single()
    assertWithMessage(result.summary).that(text.styleRuns).hasSize(2)
  }

  @Test
  fun boldAndColorSpansOverOneWord_againstOneSpanStyle_isMatched() {
    val result =
      e2e.diff(
        legacy = { context ->
          view(context, spanned(StyleSpan(Typeface.BOLD), ForegroundColorSpan(AndroidColor.BLUE)))
        },
        migrated = {
          Compose(styledWorld(SpanStyle(color = Color.Blue, fontWeight = FontWeight.Bold)))
        },
      )
    assertRunsMatched(result)
  }

  @Test
  fun sizeSpans_againstSpanStylesWithAFontSize_areMatched() {
    // 24 px at xhdpi is 12 sp; 1.5 times 16 sp is 24 sp.
    val absolute =
      e2e.diff(
        legacy = { context -> view(context, spanned(AbsoluteSizeSpan(24))) },
        migrated = { Compose(styledWorld(SpanStyle(fontSize = 12.sp))) },
      )
    assertRunsMatched(absolute)
    val relative =
      e2e.diff(
        legacy = { context -> view(context, spanned(RelativeSizeSpan(1.5f))) },
        migrated = { Compose(styledWorld(SpanStyle(fontSize = 1.5.em))) },
      )
    assertRunsMatched(relative)
  }

  @Test
  fun italicSpan_againstAnItalicSpanStyle_isMatched() {
    val result =
      e2e.diff(
        legacy = { context -> view(context, spanned(StyleSpan(Typeface.ITALIC))) },
        migrated = { Compose(styledWorld(SpanStyle(fontStyle = FontStyle.Italic))) },
      )
    assertRunsMatched(result)
  }

  @Test
  fun boldDropped_isUnmatchedOnTheRuns() {
    val result =
      e2e.diff(
        legacy = { context -> view(context, spanned(StyleSpan(Typeface.BOLD))) },
        migrated = { Compose(AnnotatedString(TEXT)) },
      )
    assertUnmatchedOn(result, TextDiff.STYLE_RUNS)
  }

  @Test
  fun boldOverAnotherWord_isUnmatchedOnTheRunWeight() {
    val result =
      e2e.diff(
        legacy = { context -> view(context, spanned(StyleSpan(Typeface.BOLD))) },
        migrated = {
          Compose(
            buildAnnotatedString {
              withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("Hello") }
              append(" World")
            }
          )
        },
      )
    assertUnmatchedOn(result, TextDiff.RUN_FONT_WEIGHT)
  }

  @Test
  fun otherColor_isUnmatchedOnTheRunColor() {
    val result =
      e2e.diff(
        legacy = { context -> view(context, spanned(ForegroundColorSpan(AndroidColor.BLUE))) },
        migrated = { Compose(styledWorld(SpanStyle(color = Color.Green))) },
      )
    assertUnmatchedOn(result, TextDiff.RUN_COLOR)
  }

  @Test
  fun otherSize_isUnmatchedOnTheRunFontSize() {
    val result =
      e2e.diff(
        legacy = { context -> view(context, spanned(RelativeSizeSpan(1.5f))) },
        migrated = { Compose(styledWorld(SpanStyle(fontSize = 2.em))) },
      )
    assertUnmatchedOn(result, TextDiff.RUN_FONT_SIZE)
  }

  @Test
  fun italicDropped_isUnmatchedOnTheRunItalic() {
    val result =
      e2e.diff(
        legacy = { context -> view(context, spanned(StyleSpan(Typeface.BOLD_ITALIC))) },
        migrated = { Compose(styledWorld(SpanStyle(fontWeight = FontWeight.Bold))) },
      )
    assertUnmatchedOn(result, TextDiff.RUN_ITALIC)
  }

  /**
   * Reproduces Markwon's `HeadingSpan` (which sets `paint.isFakeBoldText = true` and scales
   * `paint.textSize` by a multiplier, as seen in `AlertDialog`'s `@id/message`):
   * - identical spanned View on both sides matches (no `UNVERIFIED` on `run font weight`),
   * - equivalent Compose `SpanStyle(fontWeight = FontWeight.Bold, fontSize = 1.17.em)` matches,
   * - dropping bold on the migrated side is `UNMATCHED` on `run font weight`.
   */
  @Test
  fun fakeBoldHeadingSpan_matchesEquivalentAndCatchesDroppedBold() {
    val headingSpan = {
      object : MetricAffectingSpan() {
        override fun updateDrawState(tp: TextPaint) {
          tp.isFakeBoldText = true
          tp.textSize *= 1.17f
        }

        override fun updateMeasureState(tp: TextPaint) {
          tp.isFakeBoldText = true
          tp.textSize *= 1.17f
        }
      }
    }
    val headingText = {
      SpannableStringBuilder("Body\n\nHeading\n\nMore").apply {
        setSpan(headingSpan(), 6, 13, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
      }
    }
    val composeHeading = { bold: Boolean ->
      buildAnnotatedString {
        append("Body\n\n")
        withStyle(
          SpanStyle(
            fontSize = 1.17.em,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
          )
        ) { append("Heading") }
        append("\n\nMore")
      }
    }

    val sameViewLegacy = e2e.showView { context -> view(context, headingText()) }
    val sameViewMigrated = e2e.showView { context -> view(context, headingText()) }
    val sameViewReport = Diff.diff(sameViewLegacy.capture, sameViewMigrated.capture)
    val sameViewFinding =
      sameViewReport.findings.single { f ->
        f.checks.any { it.dimension == "text" && it.legacy == "Body\n\nHeading\n\nMore" }
      }
    assertWithMessage("$sameViewReport").that(sameViewFinding.verdict).isEqualTo(Verdict.MATCHED)
    assertWithMessage("$sameViewReport")
      .that(sameViewFinding.checks.single { it.dimension == TextDiff.RUN_FONT_WEIGHT }.verdict)
      .isEqualTo(Verdict.MATCHED)

    val toCompose =
      e2e.diff(
        legacy = { context -> view(context, headingText()) },
        migrated = { Compose(composeHeading(true)) },
      )
    val toComposeFinding =
      toCompose.report.findings.single { f ->
        f.checks.any { it.dimension == "text" && it.legacy == "Body\n\nHeading\n\nMore" }
      }
    assertWithMessage(toCompose.summary)
      .that(toComposeFinding.checks.single { it.dimension == TextDiff.RUN_FONT_WEIGHT }.verdict)
      .isEqualTo(Verdict.MATCHED)

    val droppedBold =
      e2e.diff(
        legacy = { context -> view(context, headingText()) },
        migrated = { Compose(composeHeading(false)) },
      )
    val droppedBoldFinding =
      droppedBold.report.findings.single { f ->
        f.checks.any { it.dimension == "text" && it.legacy == "Body\n\nHeading\n\nMore" }
      }
    assertWithMessage(droppedBold.summary)
      .that(droppedBoldFinding.checks.single { it.dimension == TextDiff.RUN_FONT_WEIGHT }.verdict)
      .isEqualTo(Verdict.UNMATCHED)
  }

  private fun assertRunsMatched(result: EndToEnd.Result) {
    val finding = textFinding(result)
    assertWithMessage(result.summary).that(finding.verdict).isEqualTo(Verdict.MATCHED)
    for (dimension in
      listOf(
        TextDiff.STYLE_RUNS,
        TextDiff.RUN_COLOR,
        TextDiff.RUN_FONT_SIZE,
        TextDiff.RUN_FONT_WEIGHT,
        TextDiff.RUN_ITALIC,
      )) {
      assertWithMessage("${result.summary}\n$dimension")
        .that(finding.checks.single { it.dimension == dimension }.verdict)
        .isEqualTo(Verdict.MATCHED)
    }
  }

  private fun assertUnmatchedOn(result: EndToEnd.Result, dimension: String) {
    val finding = textFinding(result)
    assertWithMessage(result.summary).that(finding.verdict).isEqualTo(Verdict.UNMATCHED)
    assertWithMessage(result.summary)
      .that(finding.checks.filter { it.verdict == Verdict.UNMATCHED }.map { it.dimension })
      .contains(dimension)
  }

  private fun textFinding(result: EndToEnd.Result) =
    result.report.findings.single { finding ->
      finding.checks.any { it.dimension == "text" && it.legacy == TEXT }
    }

  /** [TEXT] with [spans] over "World". */
  private fun spanned(vararg spans: Any): CharSequence =
    SpannableString(TEXT).apply {
      for (span in spans) setSpan(span, 6, 11, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

  private fun boldWorld(): AnnotatedString = styledWorld(SpanStyle(fontWeight = FontWeight.Bold))

  /** [TEXT] with [style] over "World". */
  private fun styledWorld(style: SpanStyle): AnnotatedString = buildAnnotatedString {
    append("Hello ")
    withStyle(style) { append("World") }
  }

  /** A red `TextView` of 16 sp without font padding showing [text]. */
  private fun view(context: Context, text: CharSequence): TextView =
    TextView(context).apply {
      this.text = text
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
      setTextColor(AndroidColor.RED)
      includeFontPadding = false
    }

  @Composable
  private fun Compose(text: AnnotatedString) =
    BasicText(text, style = TextStyle(color = Color.Red, fontSize = 16.sp))

  private companion object {
    const val TEXT = "Hello World"
  }
}
