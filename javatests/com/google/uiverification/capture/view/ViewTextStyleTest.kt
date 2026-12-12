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

package com.google.uiverification.capture.view

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Looper
import android.text.SpannableString
import android.text.Spanned
import android.text.TextPaint
import android.text.style.ForegroundColorSpan
import android.text.style.MetricAffectingSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.Argb
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TextStyle
import com.google.uiverification.aspect.TextStyleRun
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Checks the captured text style against the pixels the text is drawn with.
 *
 * Each property is checked in two ways. Where the property can be read off the pixels (the color,
 * the size of the glyphs), the captured value is compared with them. Where it cannot (a weight or a
 * slant is not a number in the pixels), texts that report the same value must draw the same pixels,
 * and texts that report different values must draw different pixels. A property the capture drops
 * is `null`.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ViewTextStyleTest {

  private lateinit var activity: Activity
  private lateinit var scene: FrameLayout

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(Activity::class.java).setup().get()
  }

  // Color.

  @Test
  fun color_isTheColorOfTheInk() {
    val text = largeText().apply { setTextColor(BLUE) }
    show(text)

    assertThat(style(text).color).isEqualTo(Argb(BLUE))
    assertThat(dominantInk(text)).isEqualTo(Argb(BLUE))
  }

  @Test
  fun colorStateList_isTheColorOfTheCurrentState() {
    val colors =
      ColorStateList(
        arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
        intArrayOf(GREEN, BLUE),
      )
    val text =
      largeText().apply {
        setTextColor(colors)
        isEnabled = false
      }
    show(text)

    assertThat(style(text).color).isEqualTo(Argb(GREEN))
    assertThat(dominantInk(text)).isEqualTo(Argb(GREEN))
  }

  @Test
  fun translucentColor_keepsItsAlpha() {
    val translucentBlue = Color.argb(0x80, 0x00, 0x00, 0xFF)
    val text = largeText().apply { setTextColor(translucentBlue) }
    show(text)

    assertThat(style(text).color).isEqualTo(Argb(translucentBlue))
    // Half of the white background shows through.
    assertThat(dominantInk(text)).isEqualTo(Argb(Color.rgb(0x7F, 0x7F, 0xFF)))
  }

  @Test
  fun ancestorAlpha_isNotPartOfTheColor() {
    val text = largeText().apply { setTextColor(BLUE) }
    val parent = FrameLayout(activity).apply { alpha = 0.5f }
    parent.addView(text, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
    show(parent)

    assertThat(style(text).color).isEqualTo(Argb(BLUE))
  }

  @Test
  fun shader_dropsTheColor() {
    val text = largeText()
    text.paint.shader = LinearGradient(0f, 0f, 100f, 0f, Color.RED, BLUE, Shader.TileMode.CLAMP)
    show(text)

    assertThat(style(text).color).isNull()
  }

  @Test
  fun colorFilter_dropsTheColor() {
    val text = largeText().apply { setTextColor(BLUE) }
    text.paint.colorFilter = PorterDuffColorFilter(GREEN, PorterDuff.Mode.SRC_IN)
    show(text)

    assertThat(style(text).color).isNull()
    // The ink is not the text color, which is why the color is dropped.
    assertThat(dominantInk(text)).isNotEqualTo(Argb(BLUE))
  }

  // Font size.

  @Test
  fun fontSize_isTheSizeOfTheInk() {
    // 16 sp at density 2 and font scale 1.
    assertFontSizeMatchesInk(textWithSize(16f), expectedPx = 32f)
  }

  @Test
  fun fontSize_includesFontScale() {
    RuntimeEnvironment.setFontScale(1.5f)
    activity = Robolectric.buildActivity(Activity::class.java).setup().get()

    // From API 34, large font scales are applied non-linearly, so 20 sp at 1.5x is not 60 px.
    val metrics = activity.resources.displayMetrics
    val expectedPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 20f, metrics)
    assertFontSizeMatchesInk(textWithSize(20f), expectedPx = expectedPx)
  }

  @Test
  fun fontSize_includesTheScaleOfTheText() {
    val text =
      textWithSize(10f).apply {
        scaleX = 2f
        scaleY = 2f
      }

    // 10 sp at density 2, scaled by 2.
    assertFontSizeMatchesInk(text, expectedPx = 40f)
  }

  @Test
  fun fontSize_includesTheScaleOfAnAncestor() {
    val text = textWithSize(8f)
    val parent =
      FrameLayout(activity).apply {
        scaleX = 2.5f
        scaleY = 2.5f
        addView(text, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
      }

    // 8 sp at density 2, scaled by 2.5.
    assertFontSizeMatchesInk(text, expectedPx = 40f, root = parent)
  }

  // Weight.

  @Test
  fun fontWeight_isNormalByDefault() {
    val text = largeText()
    show(text)

    assertThat(style(text).fontWeight).isEqualTo(400)
  }

  @Test
  fun fontWeight_boldStyleAndWeight700DrawTheSameGlyphs() {
    val boldStyle = largeText().apply { setTypeface(null, Typeface.BOLD) }
    val weight700 = largeText().apply { typeface = Typeface.create(Typeface.DEFAULT, 700, false) }
    val normal = largeText()

    assertThat(styleShown(boldStyle).fontWeight).isEqualTo(700)
    assertThat(styleShown(weight700).fontWeight).isEqualTo(700)
    assertThat(pixels(boldStyle)).isEqualTo(pixels(weight700))
    assertThat(pixels(boldStyle)).isNotEqualTo(pixels(normal))
  }

  @Test
  fun fontWeight_isTheRequestedWeight() {
    val weight500 = largeText().apply { typeface = Typeface.create(Typeface.DEFAULT, 500, false) }
    val normal = largeText()

    assertThat(styleShown(weight500).fontWeight).isEqualTo(500)
    assertThat(pixels(weight500)).isNotEqualTo(pixels(normal))
  }

  /**
   * Records a known limitation: the default family has no font of weight 450, so a request for 450
   * draws the 400 font, but the capture reports the requested 450. Two texts that draw the same
   * pixels can therefore report different weights. docs/text_capture.md, "Font weight", explains
   * why the requested weight is captured anyway.
   */
  @Test
  fun fontWeight_withoutAFontOfThatWeight_drawsTheNearestFont() {
    val weight450 = largeText().apply { typeface = Typeface.create(Typeface.DEFAULT, 450, false) }
    val normal = largeText()

    assertThat(styleShown(weight450).fontWeight).isEqualTo(450)
    assertThat(pixels(weight450)).isEqualTo(pixels(normal))
  }

  @Test
  fun boldStyle_asksForWeight700() {
    for (family in listOf(Typeface.DEFAULT, Typeface.SERIF, Typeface.MONOSPACE)) {
      val text = largeText().apply { setTypeface(family, Typeface.BOLD) }

      assertWithMessage("$family").that(styleShown(text).fontWeight).isEqualTo(700)
      assertWithMessage("$family").that(text.paint.isFakeBoldText).isFalse()
    }
  }

  @Test
  fun fakeBold_reportsAtLeastBoldWeight() {
    val fakeBold = largeText().apply { paint.isFakeBoldText = true }
    val normal = largeText()
    val extraBoldFakeBold =
      largeText().apply {
        typeface = Typeface.create(Typeface.DEFAULT, 800, false)
        paint.isFakeBoldText = true
      }

    assertThat(styleShown(fakeBold).fontWeight).isEqualTo(700)
    assertThat(styleShown(extraBoldFakeBold).fontWeight).isEqualTo(800)
    assertThat(pixels(fakeBold)).isNotEqualTo(pixels(normal))
  }

  // Italic.

  @Test
  fun italic_isFalseByDefault() {
    val text = largeText()
    show(text)

    assertThat(style(text).italic).isFalse()
  }

  @Test
  fun italic_italicStyleAndItalicTypefaceDrawTheSameGlyphs() {
    val italicStyle = largeText().apply { setTypeface(null, Typeface.ITALIC) }
    val italicTypeface =
      largeText().apply { typeface = Typeface.create(Typeface.DEFAULT, 400, true) }
    val upright = largeText()

    assertThat(styleShown(italicStyle).italic).isTrue()
    assertThat(styleShown(italicTypeface).italic).isTrue()
    assertThat(pixels(italicStyle)).isEqualTo(pixels(italicTypeface))
    assertThat(pixels(italicStyle)).isNotEqualTo(pixels(upright))
  }

  @Test
  fun textSkew_dropsItalic() {
    val text = largeText().apply { paint.textSkewX = -0.25f }

    assertThat(styleShown(text).italic).isNull()
  }

  // Spans.

  @Test
  fun plainText_hasAStyle() {
    val text = largeText()
    show(text)

    assertThat(aspect(text).style).isNotNull()
  }

  @Test
  fun editText_hasAStyle() {
    val text = EditText(activity).apply { setText("typed") }
    show(text)

    assertThat(aspect(text).style).isNotNull()
  }

  /** A color span over one word gives two style runs that differ in their color only. */
  @Test
  fun colorSpan_givesStyleRuns() {
    val runs = spannedRuns(ForegroundColorSpan(Color.RED))

    assertThat(runs.map { it.start to it.end }).containsExactly(0 to 4, 4 to 8).inOrder()
    assertThat(runs[0].style.color).isEqualTo(Argb(Color.RED))
    assertThat(runs[1].style.copy(color = runs[0].style.color)).isEqualTo(runs[0].style)
  }

  /** A bold span over one word gives two style runs that differ in their weight only. */
  @Test
  fun boldSpan_givesStyleRuns() {
    val runs = spannedRuns(StyleSpan(Typeface.BOLD))

    assertThat(runs.map { it.style.fontWeight }).containsExactly(700, 400).inOrder()
  }

  /**
   * A span that requests bold via `paint.isFakeBoldText = true` (as Markwon's `HeadingSpan` and
   * `StrongEmphasisSpan` do) reports weight 700 instead of dropping the weight to `null`.
   */
  @Test
  fun fakeBoldSpan_givesBoldRunWeight() {
    val span =
      object : MetricAffectingSpan() {
        override fun updateDrawState(tp: TextPaint) {
          tp.isFakeBoldText = true
        }

        override fun updateMeasureState(tp: TextPaint) {
          tp.isFakeBoldText = true
        }
      }

    val runs = spannedRuns(span)

    assertThat(runs.map { it.style.fontWeight }).containsExactly(700, 400).inOrder()
  }

  /** An underline is not part of the style: the text keeps one style and has no runs. */
  @Test
  fun underlineSpan_keepsTheStyle() {
    val text = spannedText(UnderlineSpan())

    val aspect = aspect(text)
    val style = checkNotNull(aspect.style) { "Text aspect has no style" }
    assertThat(style.fontWeight).isEqualTo(400)
    assertThat(aspect.styleRuns).isEmpty()
  }

  private fun spannedRuns(span: Any): List<TextStyleRun> {
    val aspect = aspect(spannedText(span))
    assertThat(aspect.style).isNull()
    return aspect.styleRuns
  }

  /** "one word" with [span] over "one". */
  private fun spannedText(span: Any): TextView {
    val content =
      SpannableString("one word").apply { setSpan(span, 0, 3, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
    val text = largeText().apply { text = content }
    show(text)
    return text
  }

  /**
   * Checks that [text] reports [expectedPx] and that its ink is as tall as the ink of an unscaled
   * TextView whose font size is the reported size; a size 1 dp (2 px) larger draws taller ink.
   */
  private fun assertFontSizeMatchesInk(text: TextView, expectedPx: Float, root: View = text) {
    text.text = "H"
    show(root, leftPx = 200, topPx = 200)
    val reported = style(text).fontSize
    val inkHeight = inkHeightPx()

    val same = textWithSizePx(reported).apply { this.text = "H" }
    show(same, leftPx = 200, topPx = 200)
    val sameHeight = inkHeightPx()
    val density = activity.resources.displayMetrics.density
    val larger = textWithSizePx(reported + density).apply { this.text = "H" }
    show(larger, leftPx = 200, topPx = 200)
    val largerHeight = inkHeightPx()

    val message = "reported=$reported ink=$inkHeight same=$sameHeight larger=$largerHeight"
    assertWithMessage(message).that(reported).isWithin(0.01f).of(expectedPx)
    assertWithMessage(message).that(inkHeight.toFloat()).isWithin(1f).of(sameHeight.toFloat())
    assertWithMessage(message).that(largerHeight).isGreaterThan(sameHeight)
  }

  private fun largeText(): TextView = textWithSize(40f).apply { text = "Hamburgefonstiv" }

  private fun textWithSize(sp: Float): TextView =
    TextView(activity).apply {
      text = "Hello"
      setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
      setTextColor(Color.BLACK)
    }

  private fun textWithSizePx(px: Float): TextView =
    TextView(activity).apply {
      setTextSize(TypedValue.COMPLEX_UNIT_PX, px)
      setTextColor(Color.BLACK)
    }

  private fun aspect(view: TextView): TextAspect {
    val node = ViewTraversal.visibleNodes(view.rootView).single { it.view === view }
    return ViewTextCapture.capture(node) as TextAspect
  }

  private fun style(view: TextView): TextStyle = checkNotNull(aspect(view).style)

  private fun styleShown(view: TextView): TextStyle {
    show(view)
    return style(view)
  }

  /** The pixels of the scene with [view] alone on white. */
  private fun pixels(view: TextView): List<Int> {
    show(view)
    return scenePixels().toList()
  }

  /** The most frequent color [view] draws other than the white background: the glyphs' cores. */
  private fun dominantInk(view: TextView): Argb {
    val counts = LinkedHashMap<Int, Int>()
    for (pixel in pixels(view)) {
      if (pixel == Color.WHITE) continue
      counts[pixel] = (counts[pixel] ?: 0) + 1
    }
    val dominant = checkNotNull(counts.maxByOrNull { it.value }) { "No non-white ink pixels found" }
    return Argb(dominant.key)
  }

  /** The height of the rows of the scene that hold ink of black text. */
  private fun inkHeightPx(): Int {
    val pixels = scenePixels()
    val width = scene.width
    var top = Int.MAX_VALUE
    var bottom = Int.MIN_VALUE
    for (y in 0 until scene.height) {
      for (x in 0 until width) {
        if (Color.red(pixels[y * width + x]) >= INK_THRESHOLD) continue
        top = minOf(top, y)
        bottom = maxOf(bottom, y + 1)
        break
      }
    }
    check(top < bottom) { "no ink drawn" }
    return bottom - top
  }

  /**
   * Draws the scene. The scene's root draws [view] with its transformation and is drawn without
   * one, so the bitmap holds everything the scene draws and nothing of the window around it.
   */
  private fun scenePixels(): IntArray {
    val bitmap = Bitmap.createBitmap(scene.width, scene.height, Bitmap.Config.ARGB_8888)
    scene.draw(Canvas(bitmap))
    val pixels = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    return pixels
  }

  /**
   * Shows [view] alone on a white scene, at a margin of [leftPx] and [topPx] so that a scale around
   * its center is not cut off.
   */
  private fun show(view: View, leftPx: Int = 0, topPx: Int = 0) {
    (view.parent as? ViewGroup)?.removeView(view)
    scene =
      FrameLayout(activity).apply {
        setBackgroundColor(Color.WHITE)
        addView(
          view,
          FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            leftMargin = leftPx
            topMargin = topPx
          },
        )
      }
    activity.setContentView(scene)
    shadowOf(Looper.getMainLooper()).idle()
  }

  private companion object {
    val BLUE = Color.rgb(0x1E, 0x88, 0xE5)
    val GREEN = Color.rgb(0x2E, 0x7D, 0x32)

    /** A pixel whose red channel is below this is ink of black text on white. */
    const val INK_THRESHOLD = 192
  }
}
