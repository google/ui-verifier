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

package com.google.uiverification.capture.compose

import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Color as AndroidColor
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button as AndroidButton
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.material.button.MaterialButton
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.capture.view.ViewCapture
import com.google.uiverification.capture.view.ViewTraversal
import com.google.uiverification.testing.TestMainLooper
import com.google.uiverification.testing.WindowPixels
import kotlin.math.abs
import kotlin.math.sign
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Checks that the View and the Compose text captures agree whenever the two screens draw the same
 * text, and differ by what the drawing differs by.
 *
 * Each case writes one screen twice, with Views and with Compose, renders both (`PixelCopy`), and
 * compares the red ink of the two renderings with the two captured [TextAspect]s: the differences
 * of the aspects' edges and baselines must equal the differences of the ink. Equivalent screens
 * therefore capture equal aspects, also when their nodes have different boxes (padding on the text
 * on one side, on the container on the other), and a screen that moves the text captures the move.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
open class ViewComposeTextEquivalenceTest {

  private lateinit var activity: ComponentActivity

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
  }

  /** Padding of the text itself on both sides. */
  @Test
  fun paddedText() =
    assertAgree(
      view = { context -> red(context).apply { setPadding(px(24), px(16), px(24), px(16)) } },
      compose = { Red(Modifier.padding(horizontal = 24.dp, vertical = 16.dp)) },
    )

  /** Padding of the container on both sides. */
  @Test
  fun paddedContainer() =
    assertAgree(
      view = { context ->
        FrameLayout(context).apply {
          setPadding(px(40), px(30), 0, 0)
          addView(red(context))
        }
      },
      compose = { Box(Modifier.padding(start = 40.dp, top = 30.dp)) { Red() } },
    )

  /**
   * The text looks the same, but its node's box does not: the View pads the text itself, the
   * Compose screen pads the container. The aspects follow the drawn lines, not the boxes.
   */
  @Test
  fun samePlaceDifferentBoxes() =
    assertAgree(
      view = { context -> red(context).apply { setPadding(px(40), px(30), px(40), px(30)) } },
      compose = { Box(Modifier.padding(start = 40.dp, top = 30.dp)) { Red() } },
    )

  @Test
  fun centeredInAFixedBox() =
    assertAgree(
      view = { context ->
        FrameLayout(context).apply {
          addView(
            red(context).apply { gravity = Gravity.CENTER },
            FrameLayout.LayoutParams(px(300), px(120)),
          )
        }
      },
      compose = {
        Box(Modifier.size(300.dp, 120.dp), contentAlignment = Alignment.Center) { Red() }
      },
    )

  @Test
  fun endAligned() =
    assertAgree(
      view = { context ->
        FrameLayout(context).apply {
          layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
          addView(
            red(context).apply { gravity = Gravity.END },
            FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
          )
        }
      },
      compose = { Red(Modifier.fillMaxWidth(), textAlign = TextAlign.End) },
    )

  @Test
  fun multiLine() =
    assertAgree(
      view = { context ->
        FrameLayout(context).apply {
          addView(red(context, LONG), FrameLayout.LayoutParams(px(200), WRAP_CONTENT))
        }
      },
      compose = { Red(Modifier.width(200.dp), text = LONG) },
    )

  /** A list row: start padding, a fixed height, and the text centered vertically by the row. */
  @Test
  fun rowCentersTheText() =
    assertAgree(
      view = { context ->
        LinearLayout(context).apply {
          layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, px(48))
          gravity = Gravity.CENTER_VERTICAL
          setPaddingRelative(px(16), 0, 0, 0)
          addView(red(context))
        }
      },
      compose = {
        Row(
          Modifier.fillMaxWidth().height(48.dp).padding(start = 16.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Red()
        }
      },
    )

  /**
   * The same row, centered by the text itself: the View's gravity centers the lines in its box, and
   * Compose's `wrapContentHeight` centers the text's node in the row.
   */
  @Test
  fun textCentersItself() =
    assertAgree(
      view = { context ->
        red(context).apply {
          layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, px(48))
          gravity = Gravity.CENTER_VERTICAL
          setPaddingRelative(px(16), 0, 0, 0)
        }
      },
      compose = {
        Red(
          Modifier.fillMaxWidth()
            .height(48.dp)
            .padding(start = 16.dp)
            .wrapContentHeight(Alignment.CenterVertically)
        )
      },
    )

  @Test
  fun bottomEnd() =
    assertAgree(
      view = { context ->
        red(context).apply {
          layoutParams = FrameLayout.LayoutParams(px(300), px(120))
          gravity = Gravity.BOTTOM or Gravity.END
        }
      },
      compose = { Red(Modifier.size(300.dp, 120.dp).wrapContentSize(Alignment.BottomEnd)) },
    )

  /** A translation of the View against an offset of the composable. */
  @Test
  fun translatedText() =
    assertAgree(
      view = { context ->
        red(context).apply {
          translationX = px(12).toFloat()
          translationY = px(8).toFloat()
        }
      },
      compose = { Red(Modifier.offset(12.dp, 8.dp)) },
    )

  /** Siblings before the text move it, in both directions. */
  @Test
  fun siblingsBeforeTheText() =
    assertAgree(
      view = { context ->
        LinearLayout(context).apply {
          orientation = LinearLayout.VERTICAL
          addView(View(context), LinearLayout.LayoutParams(px(10), px(20)))
          addView(
            LinearLayout(context).apply {
              addView(View(context), LinearLayout.LayoutParams(px(30), px(10)))
              addView(red(context))
            },
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT),
          )
        }
      },
      compose = {
        Column {
          Spacer(Modifier.size(10.dp, 20.dp))
          Row {
            Spacer(Modifier.size(30.dp, 10.dp))
            Red()
          }
        }
      },
    )

  /** Line height on several lines: the baselines are a line height apart on both sides. */
  @Test
  fun lineHeight() =
    assertAgree(
      view = { context ->
        red(context, LONG).apply {
          layoutParams = FrameLayout.LayoutParams(px(200), WRAP_CONTENT)
          lineHeight = px(32)
        }
      },
      compose = { Red(Modifier.width(200.dp), text = LONG, lineHeight = 32.sp) },
    )

  // Scripts and layout directions.

  /**
   * English in a right-to-left layout. A `TextView` aligns its start by the direction of its text,
   * so it draws English on the left; `BasicText` aligns by the layout direction and draws it on the
   * right. The captures follow the ink.
   */
  @Test
  fun englishInARightToLeftLayout_isAlignedDifferently() =
    assertAgree(
      view = { context ->
        enableRtl()
        red(context).apply {
          layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
          layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
      },
      compose = { Rtl { Red(Modifier.fillMaxWidth()) } },
      expectEqualInk = false,
    )

  /** The same, with the `TextView` aligned by its layout direction, as `BasicText` is. */
  @Test
  fun englishInARightToLeftLayout_alignedByTheLayoutDirection() =
    assertAgree(
      view = { context ->
        enableRtl()
        red(context).apply {
          layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
          layoutDirection = View.LAYOUT_DIRECTION_RTL
          textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        }
      },
      compose = { Rtl { Red(Modifier.fillMaxWidth()) } },
    )

  /**
   * Hebrew in a left-to-right layout: the `TextView` draws it on the right, `BasicText` on the
   * left.
   */
  @Test
  fun hebrewInALeftToRightLayout_isAlignedDifferently() =
    assertAgree(
      view = { context ->
        red(context, HEBREW).apply {
          layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        }
      },
      compose = { Red(Modifier.fillMaxWidth(), text = HEBREW) },
      expectEqualInk = false,
    )

  /** The same, with `BasicText` aligned by the direction of its text, as the `TextView` is. */
  @Test
  fun hebrewInALeftToRightLayout_alignedByTheTextDirection() =
    assertAgree(
      view = { context ->
        red(context, HEBREW).apply {
          layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        }
      },
      compose = {
        Red(Modifier.fillMaxWidth(), text = HEBREW, textDirection = TextDirection.Content)
      },
    )

  /** Arabic in a right-to-left layout: both draw it on the right. */
  @Test
  fun arabicInARightToLeftLayout() =
    assertAgree(
      view = { context ->
        enableRtl()
        red(context, ARABIC).apply {
          layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
          layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
      },
      compose = { Rtl { Red(Modifier.fillMaxWidth(), text = ARABIC) } },
    )

  /** Arabic in a left-to-right layout, with `BasicText` aligned by the direction of its text. */
  @Test
  fun arabicInALeftToRightLayout_alignedByTheTextDirection() =
    assertAgree(
      view = { context ->
        red(context, ARABIC).apply {
          layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        }
      },
      compose = {
        Red(Modifier.fillMaxWidth(), text = ARABIC, textDirection = TextDirection.Content)
      },
    )

  /** Korean wrapped in a narrow width. */
  @Test
  fun koreanWrapped() =
    assertAgree(
      view = { context ->
        red(context, KOREAN).apply {
          layoutParams = FrameLayout.LayoutParams(px(120), WRAP_CONTENT)
        }
      },
      compose = { Red(Modifier.width(120.dp), text = KOREAN) },
    )

  /** One line, ellipsized at the end. */
  @Test
  fun ellipsized() =
    assertAgree(
      view = { context ->
        red(context, LONG).apply {
          layoutParams = FrameLayout.LayoutParams(px(120), WRAP_CONTENT)
          maxLines = 1
          ellipsize = TextUtils.TruncateAt.END
        }
      },
      compose = {
        Red(Modifier.width(120.dp), text = LONG, maxLines = 1, overflow = TextOverflow.Ellipsis)
      },
    )

  /** Two lines of a longer text, without an ellipsis. */
  @Test
  fun maxLines() =
    assertAgree(
      view = { context ->
        red(context, LONG).apply {
          layoutParams = FrameLayout.LayoutParams(px(100), WRAP_CONTENT)
          maxLines = 2
        }
      },
      compose = { Red(Modifier.width(100.dp), text = LONG, maxLines = 2) },
    )

  /** A screen that moves the text by 8 dp: both captures move by what the ink moves. */
  @Test
  fun movedText() =
    assertAgree(
      view = { context -> red(context).apply { setPadding(px(24), px(16), 0, 0) } },
      compose = { Red(Modifier.padding(start = 32.dp, top = 24.dp)) },
      expectEqualInk = false,
    )

  /**
   * Font padding: a `TextView` includes it by default and Compose does not, so the View draws its
   * glyphs lower. The baselines follow the glyphs.
   */
  @Test
  fun fontPaddingMovesTheGlyphs() =
    assertAgree(
      view = { context -> red(context).apply { includeFontPadding = true } },
      compose = { Red() },
      expectEqualInk = false,
    )

  /**
   * Font padding on both sides: the deprecated Compose option draws the glyphs where a View does.
   */
  @Test
  fun fontPaddingOnBothSides() =
    assertAgree(
      view = { context -> red(context).apply { includeFontPadding = true } },
      compose = {
        @Suppress("DEPRECATION")
        Red(extra = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = true)))
      },
    )

  /** Font padding on the Compose side only: the Compose glyphs are drawn lower. */
  @Test
  fun composeFontPaddingMovesTheGlyphs() =
    assertAgree(
      view = { context -> red(context) },
      compose = {
        @Suppress("DEPRECATION")
        Red(extra = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = true)))
      },
      expectEqualInk = false,
    )

  // Buttons. A Material 3 `MaterialButton` and the Material 3 composable of the same kind draw
  // their label with the same typography (14 sp, medium, 0.1 sp letter spacing) at the same left
  // edge. By default the View draws it lower (1 dp at xhdpi): the `MaterialButton` keeps the font
  // padding of a `TextView` and centers the padded line, which is taller at its top, while the
  // composable centers a 20 sp line without font padding. How far lower depends on how the
  // centered lines round to pixels: at mdpi the outlined and filled labels land on the same pixels,
  // so those cases do not expect a difference of ink (`expectEqualInk = null`); the captures follow
  // the ink at every density. Without font padding, the two draw the same ink.

  @Test
  fun textButton_isDrawnLower() =
    assertAgree(
      view = { context -> materialButton(context, R.attr.borderlessButtonStyle) },
      compose = { TextButton(onClick = {}) { Text(BUTTON, color = Color.Red) } },
      expectEqualInk = false,
    )

  @Test
  fun textButton_withoutFontPadding_isCenteredInAWiderMinimumWidth() =
    assertAgree(
      view = { context ->
        materialButton(context, R.attr.borderlessButtonStyle).apply { includeFontPadding = false }
      },
      compose = { TextButton(onClick = {}) { Text(BUTTON, color = Color.Red) } },
      expectEqualInk = false,
    )

  /**
   * A short label is centered in the minimum width of the button, which is wider for the View than
   * for the composable. Without that minimum width and font padding, the two draw the same ink.
   */
  @Test
  fun textButton_withoutFontPaddingAndMinimumWidth() =
    assertAgree(
      view = { context ->
        materialButton(context, R.attr.borderlessButtonStyle).apply {
          includeFontPadding = false
          minWidth = 0
          minimumWidth = 0
        }
      },
      compose = { TextButton(onClick = {}) { Text(BUTTON, color = Color.Red) } },
    )

  @Test
  fun outlinedButton_isDrawnLower() =
    assertAgree(
      view = { context -> materialButton(context, R.attr.materialButtonOutlinedStyle) },
      compose = { OutlinedButton(onClick = {}) { Text(BUTTON, color = Color.Red) } },
      expectEqualInk = null,
    )

  @Test
  fun outlinedButton_withoutFontPadding() =
    assertAgree(
      view = { context ->
        materialButton(context, R.attr.materialButtonOutlinedStyle).apply {
          includeFontPadding = false
        }
      },
      compose = { OutlinedButton(onClick = {}) { Text(BUTTON, color = Color.Red) } },
    )

  @Test
  fun filledButton_isDrawnLower() =
    assertAgree(
      view = { context -> materialButton(context, R.attr.materialButtonStyle) },
      compose = { Button(onClick = {}) { Text(BUTTON, color = Color.Red) } },
      expectEqualInk = null,
    )

  @Test
  fun filledButton_withoutFontPadding() =
    assertAgree(
      view = { context ->
        materialButton(context, R.attr.materialButtonStyle).apply { includeFontPadding = false }
      },
      compose = { Button(onClick = {}) { Text(BUTTON, color = Color.Red) } },
    )

  /**
   * A button with an icon before its label: the View's icon at the text start against an `Image`
   * and a `Spacer` in the composable's row. Only the label is compared.
   */
  @Test
  fun buttonWithIcon() =
    assertAgree(
      view = { context ->
        materialButton(context, R.attr.materialButtonStyle, text = "Add Item").apply {
          layoutParams = FrameLayout.LayoutParams(px(180), px(48))
          includeFontPadding = false
          icon = ColorDrawable(AndroidColor.WHITE)
          iconSize = px(20)
          iconPadding = px(8)
          iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
        }
      },
      compose = {
        Button(onClick = {}, Modifier.size(180.dp, 48.dp)) {
          Image(ColorPainter(Color.White), contentDescription = null, Modifier.size(20.dp))
          Spacer(Modifier.width(8.dp))
          Text("Add Item", color = Color.Red)
        }
      },
    )

  // Mutants of the text button: the composable changes one property of its label.

  @Test
  fun textButton_largerFont_isAMutant() =
    assertMutant(
      view = { context -> materialButton(context, R.attr.borderlessButtonStyle) },
      compose = { TextButton(onClick = {}) { Text(BUTTON, color = Color.Red, fontSize = 18.sp) } },
      changes = setOf(Change.FONT_SIZE),
    )

  @Test
  fun textButton_normalWeight_isAMutant() =
    assertMutant(
      view = { context -> materialButton(context, R.attr.borderlessButtonStyle) },
      compose = {
        TextButton(onClick = {}) { Text(BUTTON, color = Color.Red, fontWeight = FontWeight.Normal) }
      },
      changes = setOf(Change.FONT_WEIGHT),
    )

  @Test
  fun textButton_otherText_isAMutant() =
    assertMutant(
      view = { context -> materialButton(context, R.attr.borderlessButtonStyle) },
      compose = { TextButton(onClick = {}) { Text("Click Here Now", color = Color.Red) } },
      changes = setOf(Change.TEXT),
    )

  /** The View draws its label in capitals, the composable as written. */
  @Test
  fun textButton_allCaps_isAMutant() =
    assertMutant(
      view = { context ->
        materialButton(context, R.attr.borderlessButtonStyle).apply { isAllCaps = true }
      },
      compose = { TextButton(onClick = {}) { Text(BUTTON, color = Color.Red) } },
      changes = setOf(Change.TEXT),
    )

  /**
   * The same, with the composable's label written in capitals. Both center a label whose width is
   * not a whole number of pixels, and round it differently: at xxhdpi the View draws it 2 px to the
   * right, and both captures move with the ink. The inks are equal at mdpi and xhdpi.
   */
  @Test
  fun textButton_allCaps_matchesCapitals() =
    assertAgree(
      view = { context ->
        materialButton(context, R.attr.borderlessButtonStyle).apply {
          isAllCaps = true
          includeFontPadding = false
        }
      },
      compose = { TextButton(onClick = {}) { Text(BUTTON.uppercase(), color = Color.Red) } },
      expectEqualInk = null,
    )

  // Color mutants of plain text: the glyphs are the same, only their color differs. Every pixel
  // that is not white is ink, so that the inks of the two colors are compared.

  /** Blue instead of red. */
  @Test
  fun otherColor_isAMutant() =
    assertMutant(
      view = { context -> red(context, "Status Alert") },
      compose = { Red(text = "Status Alert", extra = TextStyle(color = Color.Blue)) },
      changes = setOf(Change.COLOR),
      expectEqualInk = true,
      ink = InkColor.ANY,
    )

  /** Half-transparent red instead of red. */
  @Test
  fun translucentColor_isAMutant() =
    assertMutant(
      view = { context -> red(context, "Header Text") },
      compose = {
        Red(text = "Header Text", extra = TextStyle(color = Color.Red.copy(alpha = 0.5f)))
      },
      changes = setOf(Change.COLOR),
      expectEqualInk = true,
      ink = InkColor.ANY,
    )

  // A framework `Button` asks for the medium weight of the default family, in capitals by default.
  // Without its background, minimum size, and font padding, it draws its label where a `BasicText`
  // does.

  @Test
  fun buttonWeight_matchesFontWeightMedium() =
    assertAgree(
      view = { context -> bareButton(context) },
      compose = { Red(text = BUTTON, extra = BUTTON_STYLE) },
    )

  @Test
  fun buttonWeight_normalWeight_isAMutant() =
    assertMutant(
      view = { context -> bareButton(context) },
      compose = { Red(text = BUTTON, extra = TextStyle(fontSize = 14.sp)) },
      changes = setOf(Change.FONT_WEIGHT),
    )

  @Test
  fun buttonAllCaps_mixedCase_isAMutant() =
    assertMutant(
      view = { context -> bareButton(context).apply { isAllCaps = true } },
      compose = { Red(text = BUTTON, extra = BUTTON_STYLE) },
      changes = setOf(Change.TEXT),
    )

  /**
   * A chip label: medium weight and letter spacing on the View, written out on the composable. The
   * letter spacing is not part of the style, but it widens the line, and the edges follow the ink.
   */
  @Test
  fun chipLabel_mediumWeightAndLetterSpacing() =
    assertAgree(
      view = { context -> chipLabel(context) },
      compose = {
        Red(
          text = CHIP,
          extra =
            TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.0125.em),
        )
      },
    )

  /** The same chip label, migrated as plain text: the weight and the letter spacing are lost. */
  @Test
  fun chipLabel_plainText_isAMutant() =
    assertMutant(
      view = { context -> chipLabel(context) },
      compose = { Red(text = CHIP, extra = TextStyle(fontSize = 14.sp)) },
      changes = setOf(Change.FONT_WEIGHT),
    )

  // Mutants of plain text.

  /** The View wraps the text in a narrow width, the composable is not constrained. */
  @Test
  fun unconstrainedWidth_isAMutant() =
    assertMutant(
      view = { context ->
        red(context, LONG).apply { layoutParams = FrameLayout.LayoutParams(px(120), WRAP_CONTENT) }
      },
      compose = { Red(text = LONG) },
      changes = setOf(Change.LINE_COUNT),
    )

  /** An explicit line height on two lines moves the second line; no captured property changes. */
  @Test
  fun lineHeightOnTwoLines_movesTheSecondLine() =
    assertAgree(
      view = { context -> red(context, TWO_LINES) },
      compose = { Red(text = TWO_LINES, lineHeight = 32.sp) },
      expectEqualInk = false,
    )

  /**
   * A line spacing multiplier multiplies the font's line height, not its size: 1.2 times the line
   * height of 14 sp text is about 19.7 sp, so a 16.8 sp line height draws the lines closer.
   */
  @Test
  fun lineSpacingMultiplier_isNotALineHeightOfTheFontSize() =
    assertAgree(
      view = { context ->
        red(context, THREE_LINES).apply {
          setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
          setLineSpacing(0f, 1.2f)
        }
      },
      compose = {
        Red(text = THREE_LINES, lineHeight = 16.8.sp, extra = TextStyle(fontSize = 14.sp))
      },
      expectEqualInk = false,
    )

  // A single line in a tall line height, placed by `LineHeightStyle` in Compose and by gravity in a
  // View of the same height.

  /** A section header: the line is centered in 48 dp. */
  @Test
  fun lineHeightCenter_matchesGravityCenter() =
    assertAgree(
      view = { context ->
        FrameLayout(context).apply {
          layoutParams = FrameLayout.LayoutParams(px(300), px(56))
          setPadding(px(16), px(8), px(16), 0)
          addView(
            red(context, DATE).apply {
              setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
              gravity = Gravity.CENTER_VERTICAL
            },
            FrameLayout.LayoutParams(WRAP_CONTENT, px(48)),
          )
        }
      },
      compose = {
        Box(Modifier.size(300.dp, 56.dp).padding(start = 16.dp, top = 8.dp, end = 16.dp)) {
          Red(
            Modifier.fillMaxHeight(),
            text = DATE,
            lineHeight = 48.sp,
            extra = tallLine(LineHeightStyle.Alignment.Center),
          )
        }
      },
    )

  @Test
  fun lineHeightTop_matchesGravityTop() =
    assertAgree(
      view = { context -> tallLineView(context, Gravity.TOP) },
      compose = { TallLine(LineHeightStyle.Alignment.Top) },
    )

  @Test
  fun lineHeightBottom_matchesGravityBottom() =
    assertAgree(
      view = { context -> tallLineView(context, Gravity.BOTTOM) },
      compose = { TallLine(LineHeightStyle.Alignment.Bottom) },
    )

  /** The View sets the same line height and centers the line by gravity. */
  @Test
  fun lineHeightCenter_matchesLineHeightAndGravityCenter() =
    assertAgree(
      view = { context ->
        tallLineView(context, Gravity.CENTER_VERTICAL).apply { lineHeight = px(48) }
      },
      compose = { TallLine(LineHeightStyle.Alignment.Center) },
    )

  /**
   * A drawable at the start of the `TextView` against an `Image` and a `Spacer` before the text in
   * a row. Only the text is compared.
   */
  @Test
  fun compoundDrawable_matchesImageInARow() =
    assertAgree(
      view = { context ->
        red(context, "Info Notice").apply {
          layoutParams = FrameLayout.LayoutParams(px(200), px(48))
          setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
          gravity = Gravity.CENTER_VERTICAL
          val drawable = ColorDrawable(AndroidColor.BLUE).apply { setBounds(0, 0, px(24), px(24)) }
          setCompoundDrawablesRelative(drawable, null, null, null)
          compoundDrawablePadding = px(8)
        }
      },
      compose = {
        Row(Modifier.size(200.dp, 48.dp), verticalAlignment = Alignment.CenterVertically) {
          Image(ColorPainter(Color.Blue), contentDescription = null, Modifier.size(24.dp))
          Spacer(Modifier.width(8.dp))
          Red(text = "Info Notice", extra = TextStyle(fontSize = 14.sp))
        }
      },
    )

  // Harness.

  /** One screen, captured and rendered. */
  private class Screen(val aspect: TextAspect, val ink: Ink)

  /** Which pixels of a rendering are the text's ink. */
  private enum class InkColor {
    /** Red pixels, so that backgrounds, borders, and icons of other colors are not ink. */
    RED,
    /** Every pixel that is not white, for scenes that draw nothing but the text on white. */
    ANY,
  }

  /** A captured property that a mutant changes. */
  private enum class Change {
    TEXT,
    LINE_COUNT,
    COLOR,
    FONT_SIZE,
    FONT_WEIGHT,
  }

  /**
   * The box of the ink, in window pixels, and the bottom of the first band of rows with ink, which
   * is the first line's ink.
   */
  private data class Ink(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val firstLineBottom: Float,
  ) {
    fun isNear(other: Ink): Boolean {
      val pairs =
        listOf(
          left to other.left,
          top to other.top,
          right to other.right,
          bottom to other.bottom,
          firstLineBottom to other.firstLineBottom,
        )
      return pairs.all { (a, b) -> abs(a - b) <= TOLERANCE_PX }
    }
  }

  /**
   * Shows [view] and then [compose], and checks that the differences between the two captured
   * aspects equal the differences between the two inks. If [expectEqualInk] is `true`, the inks
   * must match, so that the case really is one screen written twice; if `false`, the inks must
   * differ; if `null`, whether they match depends on the density, and only the captures are checked
   * against the inks.
   */
  private fun assertAgree(
    view: (Context) -> View,
    compose: @Composable () -> Unit,
    expectEqualInk: Boolean? = true,
    ink: InkColor = InkColor.RED,
  ) = assertMutant(view, compose, changes = emptySet(), expectEqualInk, ink)

  /**
   * Shows [view] and then [compose], a mutant that changes the captured properties in [changes],
   * and checks that the two captured aspects differ in exactly those properties. Their edges and
   * baselines must still differ by what the inks differ by. If [expectEqualInk] is false, the inks
   * must differ, so that the mutant really changes the drawing; a mutant that only recolors the
   * glyphs draws the same ink.
   *
   * The right edge of the ink is the right edge of the line minus the side bearing of the glyph
   * that ends the widest line, at the size it is drawn. When the text changes, the line breaks
   * change, or the font size changes, that side bearing differs, by more pixels the denser the
   * screen (for example 1.7 px at xxhdpi when a narrow width breaks "Hello World Hello World Hello"
   * after "World" instead of "Hello"). The right edges must then move the way the ink moves, by
   * more than the tolerance. The texts of such mutants keep the glyphs that reach highest and
   * lowest, so that the bottom of the ink still tracks the baselines.
   */
  private fun assertMutant(
    view: (Context) -> View,
    compose: @Composable () -> Unit,
    changes: Set<Change>,
    expectEqualInk: Boolean? = false,
    ink: InkColor = InkColor.RED,
  ) {
    val v = showView(view, ink)
    val c = showCompose(compose, ink)
    val message = "view=${v.aspect}\nviewInk=${v.ink}\ncompose=${c.aspect}\ncomposeInk=${c.ink}"
    if (expectEqualInk != null) {
      assertWithMessage("$message\nwhether the two screens draw the same ink")
        .that(c.ink.isNear(v.ink))
        .isEqualTo(expectEqualInk)
    }
    assertChange(message, "text", Change.TEXT in changes, v.aspect.text, c.aspect.text)
    assertChange(
      message,
      "line count",
      Change.LINE_COUNT in changes,
      v.aspect.lineCount,
      c.aspect.lineCount,
    )
    val viewStyle = checkNotNull(v.aspect.style) { message }
    val composeStyle = checkNotNull(c.aspect.style) { message }
    assertChange(message, "color", Change.COLOR in changes, viewStyle.color, composeStyle.color)
    assertChange(
      message,
      "font size",
      Change.FONT_SIZE in changes,
      viewStyle.fontSize,
      composeStyle.fontSize,
    )
    assertChange(
      message,
      "font weight",
      Change.FONT_WEIGHT in changes,
      viewStyle.fontWeight,
      composeStyle.fontWeight,
    )
    assertChange(message, "italic", changed = false, viewStyle.italic, composeStyle.italic)
    assertDelta(message, "left", v.aspect.bounds.left, c.aspect.bounds.left, v.ink.left, c.ink.left)
    if (changes.any { it in RIGHT_BEARING_CHANGES }) {
      val inkMove = c.ink.right - v.ink.right
      assertWithMessage("$message\nright: the ink must move")
        .that(abs(inkMove))
        .isGreaterThan(TOLERANCE_PX)
      assertWithMessage("$message\nright: the edge must move the way the ink moves")
        .that(sign(c.aspect.bounds.right - v.aspect.bounds.right))
        .isEqualTo(sign(inkMove))
    } else {
      assertDelta(
        message,
        "right",
        v.aspect.bounds.right,
        c.aspect.bounds.right,
        v.ink.right,
        c.ink.right,
      )
    }
    assertDelta(
      message,
      "last baseline",
      v.aspect.lastBaseline,
      c.aspect.lastBaseline,
      v.ink.bottom,
      c.ink.bottom,
    )
    assertDelta(
      message,
      "first baseline",
      v.aspect.firstBaseline,
      c.aspect.firstBaseline,
      v.ink.firstLineBottom,
      c.ink.firstLineBottom,
    )
  }

  /** The property [what] of the two aspects must differ if [changed], and be equal otherwise. */
  private fun <T> assertChange(
    message: String,
    what: String,
    changed: Boolean,
    viewValue: T,
    composeValue: T,
  ) {
    val subject = assertWithMessage("$message\n$what").that(composeValue)
    if (changed) subject.isNotEqualTo(viewValue) else subject.isEqualTo(viewValue)
  }

  /** The aspects of the two screens must differ by what their inks differ by. */
  private fun assertDelta(
    message: String,
    what: String,
    viewValue: Float,
    composeValue: Float,
    viewInk: Float,
    composeInk: Float,
  ) {
    assertWithMessage("$message\n$what")
      .that(composeValue - viewValue)
      .isWithin(TOLERANCE_PX)
      .of(composeInk - viewInk)
  }

  private fun showView(content: (Context) -> View, ink: InkColor): Screen {
    val root = FrameLayout(activity).apply { setBackgroundColor(AndroidColor.WHITE) }
    val view = content(activity)
    root.addView(view, view.layoutParams ?: FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
    activity.setContentView(root)
    TestMainLooper.idle()
    val aspects = ViewCapture.capture(root).aspects
    val aspect = checkNotNull(aspects.filterIsInstance<TextAspect>().singleOrNull()) { "$aspects" }
    return Screen(aspect, ink(ink))
  }

  private fun showCompose(content: @Composable () -> Unit, ink: InkColor): Screen {
    val composeView =
      ComposeView(activity).apply {
        setContent { Box(Modifier.fillMaxSize().background(Color.White)) { content() } }
      }
    activity.setContentView(composeView)
    TestMainLooper.idle()
    val host =
      ViewTraversal.visibleNodes(activity.window.decorView).single {
        LayoutNodeBridge.root(it.view) != null
      }
    val aspect =
      ComposeTraversal.visibleNodes(host)
        .mapNotNull { ComposeTextCapture.capture(it) }
        .filterIsInstance<TextAspect>()
        .single()
    return Screen(aspect, ink(ink))
  }

  /** The box of the ink of a hardware rendering of the window, in window pixels. */
  private fun ink(color: InkColor): Ink {
    val window = activity.window
    val bitmap = WindowPixels.of(window, window.decorView)
    var left = Int.MAX_VALUE
    var top = Int.MAX_VALUE
    var right = Int.MIN_VALUE
    var bottom = Int.MIN_VALUE
    var inFirstLine = false
    var firstLineBottom: Int? = null
    for (y in 0 until bitmap.height) {
      var rowHasInk = false
      for (x in 0 until bitmap.width) {
        if (!isInk(bitmap.getPixel(x, y), color)) continue
        rowHasInk = true
        left = minOf(left, x)
        top = minOf(top, y)
        right = maxOf(right, x + 1)
        bottom = maxOf(bottom, y + 1)
      }
      // The first line ends at the first row without ink after a row with ink.
      if (rowHasInk && firstLineBottom == null) inFirstLine = true
      if (!rowHasInk && inFirstLine) {
        inFirstLine = false
        firstLineBottom = y
      }
    }
    check(left <= right) { "no ink drawn" }
    return Ink(
      left.toFloat(),
      top.toFloat(),
      right.toFloat(),
      bottom.toFloat(),
      (firstLineBottom ?: bottom).toFloat(),
    )
  }

  private fun isInk(pixel: Int, color: InkColor): Boolean {
    val r = AndroidColor.red(pixel)
    val g = AndroidColor.green(pixel)
    val b = AndroidColor.blue(pixel)
    return when (color) {
      InkColor.RED -> r - maxOf(g, b) >= RED_THRESHOLD
      InkColor.ANY -> minOf(r, g, b) < 255
    }
  }

  /** A red `TextView` without font padding, which Compose text does not have by default. */
  private fun red(context: Context, text: String = SHORT): TextView =
    TextView(context).apply {
      this.text = text
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
      setTextColor(AndroidColor.RED)
      includeFontPadding = false
    }

  /**
   * A Material 3 `MaterialButton` of the style that the theme attribute [styleAttr] names, with a
   * red label.
   */
  private fun materialButton(context: Context, styleAttr: Int, text: String = BUTTON) =
    MaterialButton(
        ContextThemeWrapper(context, R.style.Theme_Material3_Light_NoActionBar),
        null,
        styleAttr,
      )
      .apply {
        this.text = text
        setTextColor(AndroidColor.RED)
      }

  /**
   * A framework `Button` with a red label in mixed case, without the background, the minimum size,
   * and the font padding that place its label differently from a `BasicText`.
   */
  private fun bareButton(context: Context): AndroidButton =
    AndroidButton(context).apply {
      text = BUTTON
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
      setTextColor(AndroidColor.RED)
      isAllCaps = false
      includeFontPadding = false
      background = null
      stateListAnimator = null
      minWidth = 0
      minimumWidth = 0
      minHeight = 0
      minimumHeight = 0
      setPadding(0, 0, 0, 0)
    }

  /** The label of a Material chip: medium weight and letter spacing, as its style sets them. */
  private fun chipLabel(context: Context): TextView =
    red(context, CHIP).apply {
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
      typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
      letterSpacing = 0.0125f
    }

  /** A `TextView` of 14 sp text, 200 dp wide and 48 dp high, placed by [gravity]. */
  private fun tallLineView(context: Context, gravity: Int): TextView =
    red(context, TALL).apply {
      layoutParams = FrameLayout.LayoutParams(px(200), px(48))
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
      this.gravity = gravity
    }

  /** 14 sp text in one 48 sp line, placed in the line by [alignment], in a 200 x 48 dp box. */
  @Composable
  private fun TallLine(alignment: LineHeightStyle.Alignment) =
    Box(Modifier.size(200.dp, 48.dp)) {
      Red(text = TALL, lineHeight = 48.sp, extra = tallLine(alignment))
    }

  /** 14 sp text placed in its line by [alignment], without trimming the line. */
  private fun tallLine(alignment: LineHeightStyle.Alignment) =
    TextStyle(
      fontSize = 14.sp,
      lineHeightStyle = LineHeightStyle(alignment, LineHeightStyle.Trim.None),
    )

  /** Red `BasicText` of 16 sp, with the style changed by [extra]. */
  @Composable
  private fun Red(
    modifier: Modifier = Modifier,
    text: String = SHORT,
    textAlign: TextAlign = TextAlign.Start,
    lineHeight: TextUnit = TextUnit.Unspecified,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    textDirection: TextDirection = TextDirection.Unspecified,
    extra: TextStyle = TextStyle.Default,
  ) =
    BasicText(
      text,
      modifier,
      style =
        TextStyle(
            color = Color.Red,
            fontSize = 16.sp,
            textAlign = textAlign,
            lineHeight = lineHeight,
            textDirection = textDirection,
          )
          .merge(extra),
      overflow = overflow,
      maxLines = maxLines,
    )

  @Composable
  private fun Rtl(content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl, content = content)

  /** Views ignore a right-to-left layout direction unless the app declares RTL support. */
  private fun enableRtl() {
    activity.applicationInfo.flags =
      activity.applicationInfo.flags or ApplicationInfo.FLAG_SUPPORTS_RTL
  }

  private fun px(dp: Int): Int = (dp * activity.resources.displayMetrics.density).toInt()

  private companion object {
    /** Text without descenders, so that the bottom of the ink is the last baseline. */
    const val SHORT = "Hello World"
    const val LONG = "Hello World Hello World Hello"
    const val TWO_LINES = "First Line\nSecond Line"
    const val THREE_LINES = "First Line of Text\nSecond Line of Text\nThird Line of Text"
    const val BUTTON = "Click Me"
    const val TALL = "Aligned Text"
    const val DATE = "Nov 14, 2023"
    const val CHIP = "Android Topic"
    const val HEBREW = "\u05e9\u05dc\u05d5\u05dd \u05e2\u05d5\u05dc\u05dd"
    const val ARABIC = "\u0645\u0631\u062d\u0628\u0627 \u0628\u0643\u0645"
    const val KOREAN = "\uc548\ub155\ud558\uc138\uc694 \ubc18\uac11\uc2b5\ub2c8\ub2e4 \uc548\ub155"
    /** The typography of a framework `Button`'s label. */
    val BUTTON_STYLE = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium)
    /**
     * How closely the captured difference follows the ink difference: one pixel. This checks the
     * capture, so it is separate from, and stricter than, `DiffConfig.positionTolerance`.
     */
    const val TOLERANCE_PX = 1f
    const val RED_THRESHOLD = 60

    /** The changes that change the side bearing at the right end of the widest line. */
    val RIGHT_BEARING_CHANGES = setOf(Change.TEXT, Change.LINE_COUNT, Change.FONT_SIZE)
  }
}
