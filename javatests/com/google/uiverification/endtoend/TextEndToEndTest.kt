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
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.diff.TextDiff
import com.google.uiverification.diff.Verdict
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Runs text screens through the whole oracle, from capture to verdict (see [EndToEnd]).
 *
 * Each equivalent case is a scene of `ViewComposeTextEquivalenceTest`, written once with Views and
 * once with Compose: both screens must draw the same red ink, and the diff must report them as
 * matched. Each mutant changes one property of the Compose screen, and the diff must report it as
 * unmatched on the dimension that the property belongs to.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
open class TextEndToEndTest {

  private lateinit var activity: ComponentActivity
  private lateinit var e2e: EndToEnd

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    e2e = EndToEnd(activity)
  }

  // Equivalent screens.

  @Test
  fun paddedText() {
    e2e.assertMatched(legacy = ::paddedView, migrated = { PaddedText() })
  }

  /** The padding is the text's own on the View side and the container's on the Compose side. */
  @Test
  fun samePlaceDifferentBoxes() {
    e2e.assertMatched(
      legacy = { context ->
        red(context).apply { setPadding(e2e.px(40), e2e.px(30), e2e.px(40), e2e.px(30)) }
      },
      migrated = { Box(Modifier.padding(start = 40.dp, top = 30.dp)) { Red() } },
    )
  }

  @Test
  fun centeredInAFixedBox() {
    e2e.assertMatched(
      legacy = { context ->
        FrameLayout(context).apply {
          addView(
            red(context).apply { gravity = Gravity.CENTER },
            FrameLayout.LayoutParams(e2e.px(300), e2e.px(120)),
          )
        }
      },
      migrated = {
        Box(Modifier.size(300.dp, 120.dp), contentAlignment = Alignment.Center) { Red() }
      },
    )
  }

  @Test
  fun multiLine() {
    e2e.assertMatched(
      legacy = { context ->
        red(context, LONG).apply {
          layoutParams =
            FrameLayout.LayoutParams(e2e.px(200), FrameLayout.LayoutParams.WRAP_CONTENT)
        }
      },
      migrated = { Red(Modifier.width(200.dp), text = LONG) },
    )
  }

  @Test
  fun ellipsized() {
    e2e.assertMatched(
      legacy = { context ->
        red(context, LONG).apply {
          layoutParams =
            FrameLayout.LayoutParams(e2e.px(120), FrameLayout.LayoutParams.WRAP_CONTENT)
          maxLines = 1
          ellipsize = TextUtils.TruncateAt.END
        }
      },
      migrated = {
        Red(Modifier.width(120.dp), text = LONG, maxLines = 1, overflow = TextOverflow.Ellipsis)
      },
    )
  }

  /** A title above a body: every aspect pairs with its own counterpart. */
  @Test
  fun titleAndBody() {
    e2e.assertMatched(legacy = ::titleAndBodyView, migrated = { TitleAndBody() }) { result ->
      assertWithMessage(result.summary).that(result.report.findings).hasSize(2)
    }
  }

  /**
   * A span that draws one word in the text's own red leaves the whole text in one style, so its
   * style is compared as the style of a plain text (docs/diff.md, "Text with spans"), against the
   * same span and against the plain text of the other side.
   */
  @Test
  fun spannedTextInOneStyle_matchesOnItsStyle() {
    e2e.assertMatched(legacy = ::spannedView, migrated = { SpannedText() }, also = ::assertStyled)
    e2e.assertMatched(legacy = ::spannedView, migrated = { Red() }, also = ::assertStyled)
    e2e.assertMatched(legacy = ::red, migrated = { SpannedText() }, also = ::assertStyled)
  }

  private fun assertStyled(result: EndToEnd.Result) {
    assertWithMessage(result.summary)
      .that(result.dimensions(Verdict.MATCHED))
      .containsAtLeast("color", "font size", "font weight", "italic")
    assertWithMessage(result.summary)
      .that(result.dimensions(Verdict.UNOBSERVABLE))
      .doesNotContain(TextDiff.STYLE_NOT_COMPARED)
  }

  @Test
  fun spannedTextWithOtherCharacters_isUnmatchedOnTheText() {
    e2e.assertUnmatched(
      legacy = ::spannedView,
      migrated = { SpannedText(text = "Hello Wordl") },
      dimensions = setOf("text"),
      ink = EndToEnd.InkChange.OtherGlyphs(sameBox = true),
      only = true,
    )
  }

  // Mutants: each must be unmatched on the dimension it changes.

  @Test
  fun changedText_isUnmatchedOnTheText() {
    e2e.assertUnmatched(
      legacy = ::paddedView,
      migrated = { PaddedText(text = "Hello Wordl") },
      dimensions = setOf("text"),
      ink = EndToEnd.InkChange.OtherGlyphs(sameBox = true),
    )
  }

  /** Another red draws the same ink; only the color tells them apart. */
  @Test
  fun changedColor_isUnmatchedOnlyOnTheColor() {
    e2e.assertUnmatched(
      legacy = ::paddedView,
      migrated = { PaddedText(color = Color(EndToEnd.OTHER_RED)) },
      dimensions = setOf("color"),
      ink = EndToEnd.InkChange.Recolored(EndToEnd.OTHER_RED),
      only = true,
    )
  }

  /** 4 sp larger, so that the baseline moves by more than the position tolerance even at mdpi. */
  @Test
  fun changedSize_isUnmatchedOnTheFontSize() {
    e2e.assertUnmatched(
      legacy = ::paddedView,
      migrated = { PaddedText(fontSize = 20.sp) },
      dimensions = setOf("font size", "right", "first baseline"),
      ink = EndToEnd.InkChange.Larger,
    )
  }

  @Test
  fun changedWeight_isUnmatchedOnTheFontWeight() {
    e2e.assertUnmatched(
      legacy = ::paddedView,
      migrated = { PaddedText(fontWeight = FontWeight.Bold) },
      dimensions = setOf("font weight"),
      ink = EndToEnd.InkChange.Heavier,
    )
  }

  /** A shift of 3 dp is at least 3 px, more than the position tolerance at every density. */
  @Test
  fun shiftedBy3Dp_isUnmatchedOnTheEdges() {
    e2e.assertUnmatched(
      legacy = ::paddedView,
      migrated = { PaddedText(start = 27.dp) },
      dimensions = setOf("left", "right"),
      ink = EndToEnd.InkChange.Moved(dx = e2e.px(3), dy = 0),
      only = true,
    )
  }

  @Test
  fun shiftedDownBy3Dp_isUnmatchedOnTheBaselines() {
    e2e.assertUnmatched(
      legacy = ::paddedView,
      migrated = { PaddedText(top = 19.dp) },
      dimensions = setOf("first baseline", "last baseline"),
      ink = EndToEnd.InkChange.Moved(dx = 0, dy = e2e.px(3)),
      only = true,
    )
  }

  /** Window positions are absolute, so the body moves up as well when the title is missing. */
  @Test
  fun missingText_isUnmatchedAsMissing() {
    e2e.assertUnmatched(
      legacy = ::titleAndBodyView,
      migrated = { TitleAndBody(title = null) },
      dimensions = setOf("missing"),
      ink = EndToEnd.InkChange.Shorter,
    )
  }

  @Test
  fun extraText_isUnmatchedAsUnexpected() {
    e2e.assertUnmatched(
      legacy = ::titleAndBodyView,
      migrated = { TitleAndBody(extra = "Footer") },
      dimensions = setOf("unexpected"),
      ink = EndToEnd.InkChange.Added,
      only = true,
    )
  }

  // Texts that moved with their card (docs/diff.md, "Pairing").

  /**
   * A card whose content moved up by [CARD_SHIFT_DP], more than half a line, with the same button
   * text: every text pairs with its own by its characters, and only the vertical positions differ.
   */
  @Test
  fun movedCard_pairsEveryTextWithItsOwn() {
    val result =
      e2e.diff(
        legacy = { context -> cardView(context, BUTTON_CAPS) },
        migrated = { Card(BUTTON_CAPS, top = CARD_TOP_DP.dp - CARD_SHIFT_DP.dp) },
      )
    assertWithMessage(result.summary).that(result.report.findings).hasSize(3)
    val unmatched = result.dimensions(Verdict.UNMATCHED)
    assertWithMessage(result.summary)
      .that(unmatched)
      .containsNoneOf("text", "missing", "unexpected")
    assertWithMessage(result.summary).that(unmatched).contains("first baseline")
  }

  /**
   * The same moved card with the button text in other capitals: the button text pairs with its
   * counterpart once moved by the shift of its neighbors (the title and body of its card), so it is
   * one text change rather than a missing and an unexpected text. Case is never folded: the
   * characters differ.
   */
  @Test
  fun movedCardWithAChangedButtonText_isOneTextChange() {
    val result =
      e2e.diff(
        legacy = { context -> cardView(context, BUTTON_CAPS) },
        migrated = { Card(BUTTON_CASED, top = CARD_TOP_DP.dp - CARD_SHIFT_DP.dp) },
      )
    assertWithMessage(result.summary).that(result.report.verdict).isEqualTo(Verdict.UNMATCHED)
    val unmatched = result.dimensions(Verdict.UNMATCHED)
    assertWithMessage(result.summary).that(unmatched).contains("text")
    assertWithMessage(result.summary).that(unmatched).containsNoneOf("missing", "unexpected")
    val button = result.report.findings.single { (it.legacy as? TextAspect)?.text == BUTTON_CAPS }
    assertWithMessage(result.summary)
      .that((button.migrated as? TextAspect)?.text)
      .isEqualTo(BUTTON_CASED)
  }

  /**
   * Mutant: the changed button text moved alone, above the title, while its neighbors moved down.
   * Following their shift does not bring it onto its counterpart, so it stays missing and
   * unexpected.
   */
  @Test
  fun changedButtonTextThatMovedAlone_isMissingAndUnexpected() {
    val result =
      e2e.diff(
        legacy = { context -> cardView(context, BUTTON_CAPS) },
        migrated = { Card(BUTTON_CASED, buttonFirst = true) },
      )
    assertWithMessage(result.summary).that(result.report.verdict).isEqualTo(Verdict.UNMATCHED)
    assertWithMessage(result.summary)
      .that(result.dimensions(Verdict.UNMATCHED))
      .containsAtLeast("missing", "unexpected")
  }

  // Screens.

  private fun paddedView(context: Context): View =
    red(context).apply { setPadding(e2e.px(24), e2e.px(16), e2e.px(24), e2e.px(16)) }

  @Composable
  private fun PaddedText(
    text: String = SHORT,
    color: Color = Color.Red,
    fontSize: TextUnit = 16.sp,
    fontWeight: FontWeight? = null,
    start: Dp = 24.dp,
    top: Dp = 16.dp,
  ) =
    BasicText(
      text,
      Modifier.padding(start = start, top = top, end = 24.dp, bottom = 16.dp),
      style = TextStyle(color = color, fontSize = fontSize, fontWeight = fontWeight),
    )

  private fun titleAndBodyView(context: Context): View =
    LinearLayout(context).apply {
      orientation = LinearLayout.VERTICAL
      addView(
        red(context, TITLE).apply {
          setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
          setTypeface(typeface, Typeface.BOLD)
        }
      )
      addView(red(context, BODY))
    }

  @Composable
  private fun TitleAndBody(title: String? = TITLE, extra: String? = null) = Column {
    if (title != null) {
      BasicText(
        title,
        style = TextStyle(color = Color.Red, fontSize = 20.sp, fontWeight = FontWeight.Bold),
      )
    }
    Red(text = BODY)
    if (extra != null) Red(text = extra)
  }

  /** [titleAndBodyView] padded by [top] dp at the top, with a [button] text below the body. */
  private fun cardView(context: Context, button: String, top: Int = CARD_TOP_DP): View =
    (titleAndBodyView(context) as LinearLayout).apply {
      setPadding(0, e2e.px(top), 0, 0)
      addView(red(context, button))
    }

  /**
   * [TitleAndBody] padded by [top] at the top, with a [button] text below the body, or above the
   * title if [buttonFirst].
   */
  @Composable
  private fun Card(button: String, top: Dp = CARD_TOP_DP.dp, buttonFirst: Boolean = false) =
    Column(Modifier.padding(top = top)) {
      if (buttonFirst) Red(text = button)
      TitleAndBody()
      if (!buttonFirst) Red(text = button)
    }

  /** [red], with its first word drawn by a span in the same red. */
  private fun spannedView(context: Context): TextView =
    red(context).apply {
      text =
        SpannableString(SHORT).apply {
          setSpan(ForegroundColorSpan(AndroidColor.RED), 0, 5, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

  /** [Red], with its first word drawn by a span in the same red. */
  @Composable
  private fun SpannedText(text: String = SHORT) =
    BasicText(
      buildAnnotatedString {
        withStyle(SpanStyle(color = Color.Red)) { append(text.substring(0, 5)) }
        append(text.substring(5))
      },
      style = TextStyle(color = Color.Red, fontSize = 16.sp),
    )

  /** A red `TextView` of 16 sp without font padding, which Compose text does not have. */
  private fun red(context: Context, text: String = SHORT): TextView =
    TextView(context).apply {
      this.text = text
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
      setTextColor(AndroidColor.RED)
      includeFontPadding = false
    }

  @Composable
  private fun Red(
    modifier: Modifier = Modifier,
    text: String = SHORT,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
  ) =
    BasicText(
      text,
      modifier,
      style = TextStyle(color = Color.Red, fontSize = 16.sp),
      overflow = overflow,
      maxLines = maxLines,
    )

  private companion object {
    /** Text without descenders, so that the bottom of the ink is the last baseline. */
    const val SHORT = "Hello World"
    const val LONG = "Hello World Hello World Hello"
    const val TITLE = "Settings"
    const val BODY = "Welcome"
    const val BUTTON_CAPS = "I AM NOT SURE"
    const val BUTTON_CASED = "I am not sure"
    const val CARD_TOP_DP = 32

    /** How far a card moves: more than half the 19 dp line of a 16 sp text. */
    const val CARD_SHIFT_DP = 11
  }
}
