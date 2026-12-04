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
import android.text.TextUtils
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.diff.Verdict
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Ellipsized text: a single-line View `TextView` with `ellipsize = END` against a Compose `Text`
 * with `TextOverflow.Ellipsis`. Where the ellipsis ends differs by a subpixel between the two
 * toolkits, so both captures declare the end of an ellipsized line unobservable
 * (`TextAspect.ellipsized`, docs/diff.md, "Ellipsized text"); the captured text holds the ellipsis,
 * so the cut point is still compared.
 * - Equivalent texts are matched, with the right end unobservable and the left end matched.
 * - A text that differs before the ellipsis, a text without the ellipsis, a corrupted character, a
 *   bold text, and a text that wraps onto more lines are unmatched.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EllipsisTextEndToEndTest {

  private lateinit var activity: ComponentActivity
  private lateinit var e2e: EndToEnd

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    e2e = EndToEnd(activity)
  }

  data class TextConfig(
    val text: String,
    val widthDp: Int = 200,
    val fontSizeSp: Float = 14f,
    val isBold: Boolean = false,
    val maxLines: Int = 1,
  )

  private val goldenConfigs =
    listOf(
      TextConfig("Quarterly Roadmap Review and Engineering Planning Q3/Q4 Update", widthDp = 200),
      TextConfig(
        "Dr. Alexander Montgomery-Smith, PhD in Computer Science and Systems",
        widthDp = 180,
      ),
      TextConfig(
        "Your account security settings have been updated from a new device in California",
        widthDp = 220,
      ),
      TextConfig(
        "Encyclopedia: Selected anniversaries for October 16 with historical overview",
        widthDp = 190,
      ),
      TextConfig(
        "MailClient: Re: [Bug 1882041] StaticLayout ellipsis subpixel measurement difference",
        widthDp = 210,
      ),
    )

  private fun createLegacyView(context: Context, config: TextConfig): View {
    val density = context.resources.displayMetrics.density
    val widthPx = (config.widthDp * density).toInt()

    val container =
      FrameLayout(context).apply {
        layoutParams = ViewGroup.LayoutParams(widthPx, ViewGroup.LayoutParams.WRAP_CONTENT)
        setBackgroundColor(AndroidColor.WHITE)
      }

    val textView =
      TextView(context).apply {
        layoutParams = FrameLayout.LayoutParams(widthPx, ViewGroup.LayoutParams.WRAP_CONTENT)
        text = config.text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, config.fontSizeSp)
        setTextColor(AndroidColor.BLACK)
        maxLines = config.maxLines
        ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false
        if (config.isBold) {
          typeface = Typeface.DEFAULT_BOLD
        }
      }
    container.addView(textView)
    return container
  }

  @Composable
  private fun ComposeGolden(config: TextConfig) {
    Box(modifier = Modifier.width(config.widthDp.dp).background(Color.White)) {
      Text(
        text = config.text,
        fontSize = config.fontSizeSp.sp,
        color = Color.Black,
        fontWeight = if (config.isBold) FontWeight.Bold else FontWeight.Normal,
        fontFamily = FontFamily.Default,
        maxLines = config.maxLines,
        overflow = TextOverflow.Ellipsis,
        softWrap = false,
      )
    }
  }

  @Test
  fun goldenCases_evaluateToMatched_withRightEdgeUnobservable() {
    var testedCount = 0
    for (config in goldenConfigs) {
      val result =
        e2e.diff(
          legacy = { context -> createLegacyView(context, config) },
          migrated = { ComposeGolden(config) },
        )

      assertWithMessage("Golden case failed for text: ${config.text}")
        .that(result.report.verdict)
        .isEqualTo(Verdict.MATCHED)

      // Right edge is treated as unobservable due to BoringLayout/StaticLayout subpixel variation.
      val unobservableDimensions = result.dimensions(Verdict.UNOBSERVABLE)
      assertWithMessage("Right edge must be unobservable for ellipsized text: ${config.text}")
        .that(unobservableDimensions)
        .contains("right")

      // Crucial semantic dimensions must remain strictly matched.
      val matchedDimensions = result.dimensions(Verdict.MATCHED)
      assertWithMessage("Text content must match for: ${config.text}")
        .that(matchedDimensions)
        .contains("text")
      assertWithMessage("Line count must match for: ${config.text}")
        .that(matchedDimensions)
        .contains("line count")
      assertWithMessage("Left edge must match for: ${config.text}")
        .that(matchedDimensions)
        .contains("left")

      testedCount++
    }
    assertThat(testedCount).isEqualTo(goldenConfigs.size)
  }

  @Test
  fun mutantA_differentTextBeforeEllipsis_failsUnmatched() {
    var caughtCount = 0
    for ((index, base) in goldenConfigs.withIndex()) {
      val mutantText = "Different Subject Line #$index: Unrelated topic that also truncates"
      val result =
        e2e.diff(
          legacy = { context -> createLegacyView(context, base) },
          migrated = {
            Box(modifier = Modifier.width(base.widthDp.dp).background(Color.White)) {
              Text(
                text = mutantText,
                fontSize = base.fontSizeSp.sp,
                color = Color.Black,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                softWrap = false,
              )
            }
          },
        )

      assertWithMessage("Mutant A (different text) must fail for case #$index")
        .that(result.report.verdict)
        .isEqualTo(Verdict.UNMATCHED)

      val unmatchedDimensions = result.dimensions(Verdict.UNMATCHED)
      assertWithMessage("Mutant A must be unmatched on text for case #$index")
        .that(unmatchedDimensions)
        .contains("text")

      caughtCount++
    }
    assertThat(caughtCount).isEqualTo(goldenConfigs.size)
  }

  @Test
  fun mutantB_missingEllipsis_failsUnmatched() {
    var caughtCount = 0
    for ((index, base) in goldenConfigs.withIndex()) {
      // Mutant B1: Truncated without ellipsis character (displays text without the required '…')
      val legacyResult = e2e.showView { context -> createLegacyView(context, base) }
      val legacyText = legacyResult.capture.aspects.filterIsInstance<TextAspect>().single().text
      val missingEllipsisText = legacyText.removeSuffix("\u2026")

      val result =
        e2e.diff(
          legacy = { context -> createLegacyView(context, base) },
          migrated = {
            Box(modifier = Modifier.width(base.widthDp.dp).background(Color.White)) {
              Text(
                text = missingEllipsisText,
                fontSize = base.fontSizeSp.sp,
                color = Color.Black,
                maxLines = 1,
                softWrap = false,
              )
            }
          },
        )

      assertWithMessage("Mutant B (missing ellipsis) must fail for case #$index")
        .that(result.report.verdict)
        .isEqualTo(Verdict.UNMATCHED)

      val unmatchedDimensions = result.dimensions(Verdict.UNMATCHED)
      assertWithMessage("Mutant B must be unmatched on text for case #$index")
        .that(unmatchedDimensions)
        .contains("text")

      caughtCount++
    }
    assertThat(caughtCount).isEqualTo(goldenConfigs.size)
  }

  @Test
  fun mutantC_truncatedTextWithCorruptedCharacters_failsUnmatched() {
    var caughtCount = 0
    for ((index, base) in goldenConfigs.withIndex()) {
      // Mutant C: Text has slight character corruption in the prefix
      val corruptedText = "X" + base.text.substring(1)
      val result =
        e2e.diff(
          legacy = { context -> createLegacyView(context, base) },
          migrated = {
            Box(modifier = Modifier.width(base.widthDp.dp).background(Color.White)) {
              Text(
                text = corruptedText,
                fontSize = base.fontSizeSp.sp,
                color = Color.Black,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                softWrap = false,
              )
            }
          },
        )

      assertWithMessage("Mutant C (corrupted char) must fail for case #$index")
        .that(result.report.verdict)
        .isEqualTo(Verdict.UNMATCHED)

      val unmatchedDimensions = result.dimensions(Verdict.UNMATCHED)
      assertWithMessage("Mutant C must be unmatched on text for case #$index")
        .that(unmatchedDimensions)
        .contains("text")

      caughtCount++
    }
    assertThat(caughtCount).isEqualTo(goldenConfigs.size)
  }

  @Test
  fun mutantD_wrongStyleOnEllipsizedText_failsUnmatched() {
    var caughtCount = 0
    for ((index, base) in goldenConfigs.withIndex()) {
      // Legacy is normal font weight; Mutant D applies Bold font weight
      val result =
        e2e.diff(
          legacy = { context -> createLegacyView(context, base.copy(isBold = false)) },
          migrated = {
            Box(modifier = Modifier.width(base.widthDp.dp).background(Color.White)) {
              Text(
                text = base.text,
                fontSize = base.fontSizeSp.sp,
                color = Color.Black,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                softWrap = false,
              )
            }
          },
        )

      assertWithMessage("Mutant D (wrong style) must fail for case #$index")
        .that(result.report.verdict)
        .isEqualTo(Verdict.UNMATCHED)

      val unmatchedDimensions = result.dimensions(Verdict.UNMATCHED)
      assertWithMessage("Mutant D must be unmatched on font weight for case #$index")
        .that(unmatchedDimensions)
        .contains("font weight")

      caughtCount++
    }
    assertThat(caughtCount).isEqualTo(goldenConfigs.size)
  }

  @Test
  fun mutantE_lineCountDivergence_failsUnmatched() {
    var caughtCount = 0
    for ((index, base) in goldenConfigs.withIndex()) {
      // The legacy text keeps one line; the mutant wraps onto more lines.
      val e2eResult =
        e2e.diff(
          legacy = { context -> createLegacyView(context, base.copy(maxLines = 1)) },
          migrated = {
            Box(modifier = Modifier.width(base.widthDp.dp).background(Color.White)) {
              Text(
                text = base.text,
                fontSize = base.fontSizeSp.sp,
                color = Color.Black,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                softWrap = true,
              )
            }
          },
        )
      assertWithMessage("e2e.diff must fail for line count divergence in case #$index")
        .that(e2eResult.report.verdict)
        .isEqualTo(Verdict.UNMATCHED)

      caughtCount++
    }
    assertThat(caughtCount).isEqualTo(goldenConfigs.size)
  }

  /**
   * A single-line marquee `TextView` that is not scrolling cuts its line with a two-dot ellipsis
   * (U+2025, as `TruncateAt.END_SMALL`), as a `PopupMenu` item does; the Compose text wraps the
   * whole title onto two lines. Both have the same whole text, so the diff pairs them by it
   * (`TextDiff.wholeContent`): one finding, unmatched on the characters and the line count, and no
   * missing or unexpected text.
   */
  @Test
  fun ellipsizedAgainstWrapped_isOneTextChange_onItsCharactersAndLineCount() {
    val title = "Move from Saved to another reading list"
    val result =
      e2e.diff(
        legacy = { context ->
          // As a layout declares it: the constructor reads `ellipsize`, and on a device without
          // fading marquees it shows the two-dot ellipsis while the marquee does not scroll.
          // `setEllipsize` alone does not set that mode. `buildAttributeSet` and `singleLine` are
          // deprecated, but they declare the attributes as such a layout does.
          @Suppress("DEPRECATION")
          val attributes =
            Robolectric.buildAttributeSet()
              .addAttribute(android.R.attr.singleLine, "true")
              .addAttribute(android.R.attr.ellipsize, "marquee")
              .build()
          TextView(context, attributes).apply {
            layoutParams =
              FrameLayout.LayoutParams(e2e.px(200), ViewGroup.LayoutParams.WRAP_CONTENT)
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTextColor(AndroidColor.BLACK)
            includeFontPadding = false
          }
        },
        migrated = {
          Box(modifier = Modifier.width(200.dp).background(Color.White)) {
            Text(text = title, fontSize = 16.sp, color = Color.Black)
          }
        },
      )

    val legacyText = result.legacy.capture.aspects.filterIsInstance<TextAspect>().single()
    assertWithMessage(result.summary).that(legacyText.ellipsized).isTrue()
    assertWithMessage(result.summary).that(legacyText.text).endsWith("\u2025")
    assertWithMessage(result.summary).that(legacyText.fullText).isEqualTo(title)
    assertWithMessage(result.summary).that(result.report.verdict).isEqualTo(Verdict.UNMATCHED)
    val unmatched = result.dimensions(Verdict.UNMATCHED)
    assertWithMessage(result.summary).that(unmatched).containsAtLeast("text", "line count")
    assertWithMessage(result.summary).that(unmatched).containsNoneOf("missing", "unexpected")
  }
}
