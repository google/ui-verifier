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

package com.google.uiverification.capture.view.material

import android.annotation.SuppressLint
import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.text.TextPaint
import android.util.TypedValue
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.Argb
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TextDimension
import com.google.uiverification.capture.view.ViewCapture
import com.google.uiverification.testing.TestMainLooper
import kotlin.math.abs
import kotlin.math.roundToInt
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Checks the style that [TextInputLayoutLabelCapture] reports for the expanded label against the
 * drawn pixels (docs/material_capture.md, "Style of the expanded label").
 *
 * Each scene is drawn twice: with the label, and with a label of one space, which has the same
 * metrics and draws nothing. The pixels that differ are the label's ink.
 * - Color: the label's most covered pixel must be the reported color composited over the pixel
 *   below it.
 * - Font size: the label's ink mask must be closer to the label drawn in the field's typeface at
 *   the reported size than at one pixel smaller or larger (the number of pixels in one mask and not
 *   the other).
 *
 * The weight and the slant are declared unobservable in every scene; the last test shows the case
 * that no public value reveals.
 */
@SuppressLint("NewApi") // Robolectric runs this at API 34; Typeface.getWeight needs API 28.
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TextInputLayoutExpandedLabelStyleTest {

  private lateinit var activity: Activity

  @Before
  fun setUp() {
    val controller = Robolectric.buildActivity(Activity::class.java)
    controller.get().setTheme(R.style.Theme_Material3_Light_NoActionBar)
    activity = controller.setup().get()
  }

  @Test fun filledBox() = assertStyle(Scene(FILLED), RED)

  @Test fun outlinedBox() = assertStyle(Scene(OUTLINED), RED)

  @Test
  fun noBox() = assertStyle(Scene(boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_NONE), RED)

  /** The theme's hint color, Material 3 on-surface-variant. */
  @Test fun themeHintColor() = assertStyle(Scene(FILLED, red = false), THEME_HINT)

  /**
   * The hint text appearance sizes only the collapsed label; the expanded one keeps the field's.
   */
  @Test
  fun hintTextAppearance_doesNotSizeTheExpandedLabel() =
    assertStyle(
      Scene(FILLED) { layout, _ ->
        layout.setHintTextAppearance(R.style.TextAppearance_Material3_HeadlineSmall)
      },
      RED,
    )

  @Test
  fun hintColorsWithStates() =
    assertStyle(
      Scene(FILLED, red = false) { layout, _ -> layout.defaultHintTextColor = STATES },
      BLUE,
    )

  @Test
  fun translucentHintColor() =
    assertStyle(
      Scene(OUTLINED, red = false) { layout, _ ->
        layout.defaultHintTextColor = ColorStateList.valueOf(HALF_RED)
      },
      HALF_RED,
    )

  @Test
  fun fieldTextSize() =
    assertStyle(
      Scene(FILLED, beforeAdding = { it.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f) }),
      RED,
      fontSize = 48f,
    )

  /** The layout follows the field's text size when it lays out again. */
  @Test
  fun fieldTextSizeChangedAfterAdding() =
    assertStyle(
      Scene(FILLED) { _, field -> field.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f) },
      RED,
      fontSize = 48f,
    )

  @Test
  fun fieldSerifBoldItalic() =
    assertStyle(
      Scene(
        OUTLINED,
        beforeAdding = { it.typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD_ITALIC) },
      ),
      RED,
    )

  @Test
  fun layoutTypeface() =
    assertStyle(Scene(FILLED) { layout, _ -> layout.typeface = Typeface.SERIF }, RED)

  @Test fun disabled() = assertStyle(Scene(FILLED) { layout, _ -> disable(layout) }, RED)

  /** The theme's hint colors have a disabled color, with alpha. */
  @Test
  fun disabled_themeHintColor() =
    assertStyle(Scene(FILLED, red = false) { layout, _ -> disable(layout) }, THEME_DISABLED)

  @Test
  fun disabled_hintColorsWithStates() =
    assertStyle(
      Scene(OUTLINED, red = false) { layout, _ ->
        layout.defaultHintTextColor = STATES
        disable(layout)
      },
      GREEN,
    )

  /** A disabled field keeps its focus, which does not change the expanded label's color. */
  @Test
  fun disabled_focused() =
    assertStyle(
      Scene(FILLED, red = false) { layout, field ->
        field.requestFocus()
        disable(layout)
      },
      THEME_DISABLED,
    )

  /** The layout's own disabled color has no public getter, so the color is declared. */
  @Test
  fun disabled_hintColorsWithoutADisabledColor_colorIsUnobservable() =
    assertStyle(
      Scene(OUTLINED, red = false) { layout, _ ->
        layout.defaultHintTextColor =
          ColorStateList(arrayOf(intArrayOf(android.R.attr.state_enabled)), intArrayOf(Color.BLUE))
        disable(layout)
      },
      color = null,
    )

  /** The theme's error color. */
  @Test
  fun errorShown() = assertStyle(Scene(FILLED) { layout, _ -> layout.error = "Wrong" }, THEME_ERROR)

  @Test
  fun errorShown_errorColor() =
    assertStyle(
      Scene(OUTLINED) { layout, _ ->
        layout.setErrorTextColor(ColorStateList.valueOf(Color.MAGENTA))
        layout.error = "Wrong"
      },
      Color.MAGENTA,
    )

  /**
   * A counter over its maximum colors the label with the counter's colors, which have no public
   * getter, so the color is declared. An empty field goes over the maximum only with a length
   * counter that counts more than its characters.
   */
  @Test
  fun counterOverItsMaximum_colorIsUnobservable() {
    val label =
      draw(
        Scene(FILLED) { layout, _ ->
          layout.lengthCounter = TextInputLayout.LengthCounter { 10 }
          layout.isCounterEnabled = true
          layout.counterMaxLength = 5
        }
      )
    assertDrawnStyle(label, color = null)
    assertWithMessage("drawn in the counter's color, not the hint's")
      .that(label.drawn)
      .isNotEqualTo(RED)
  }

  /** A scaled ancestor scales the font size as drawn. */
  @Test
  fun scaledAncestor_scalesTheFontSize() {
    val layout = show(Scene(FILLED), LABEL, ancestorScale = 1.5f).layout
    val aspect = labelAspect(layout)
    assertWithMessage("font size").that(aspect.style?.fontSize).isEqualTo(48f)
  }

  /**
   * The known gap (docs/material_capture.md, "Style of the expanded label"): the layout copies the
   * field's typeface when the field is added, so a typeface set afterwards is not drawn, while the
   * field reports it. The weight is therefore declared, never taken from the field.
   */
  @Test
  fun fieldTypefaceChangedAfterAdding_isNotDrawn_weightIsUnobservable() {
    val scene = Scene(FILLED) { _, field -> field.typeface = Typeface.DEFAULT_BOLD }
    val label = draw(scene)
    assertDrawnStyle(label, RED, checkShape = false)
    assertWithMessage("the field reports bold").that(label.field.typeface.weight).isEqualTo(700)
    val regular = label.mask xor reference(32f, Typeface.DEFAULT, label.field.letterSpacing)
    val bold = label.mask xor reference(32f, Typeface.DEFAULT_BOLD, label.field.letterSpacing)
    assertWithMessage("the label is drawn regular: regular $regular, bold $bold")
      .that(regular)
      .isLessThan(bold)
  }

  /**
   * A scene: a `TextInputLayout` in [style] (or, without one, in [boxBackgroundMode]) with a field,
   * its label in [RED] unless [red] is false, [beforeAdding] run on the field before it is added
   * and [setup] once the layout is shown.
   */
  private class Scene(
    val style: Int = 0,
    val boxBackgroundMode: Int = TextInputLayout.BOX_BACKGROUND_NONE,
    val red: Boolean = true,
    val beforeAdding: (EditText) -> Unit = {},
    val setup: (TextInputLayout, EditText) -> Unit = { _, _ -> },
  )

  /** The drawn label: its ink [mask], its most covered pixel [drawn], and the pixel [below] it. */
  private class DrawnLabel(
    val layout: TextInputLayout,
    val field: EditText,
    val aspect: TextAspect,
    val mask: Mask,
    val drawn: Int,
    val below: Int,
  )

  private class Shown(val bitmap: Bitmap, val layout: TextInputLayout, val field: EditText)

  /** Pixels on in a box of [width] by [height]. */
  private class Mask(val width: Int, val height: Int, val on: BooleanArray)

  /**
   * Checks that the capture reports [fontSize] and [color] (`null`: declared unobservable) for the
   * expanded label of [scene], and that the drawn pixels have them.
   */
  private fun assertStyle(scene: Scene, color: Int?, fontSize: Float = 32f) =
    assertDrawnStyle(draw(scene), color, fontSize)

  /** As [assertStyle] for a drawn [label], checking its size against the ink if [checkShape]. */
  private fun assertDrawnStyle(
    label: DrawnLabel,
    color: Int?,
    fontSize: Float = 32f,
    checkShape: Boolean = true,
  ) {
    val style = label.aspect.style
    val unobservable = label.aspect.unobservable
    assertWithMessage("style").that(style).isNotNull()
    assertWithMessage("font size").that(style?.fontSize).isEqualTo(fontSize)
    assertWithMessage("font size").that(style?.fontSize).isEqualTo(label.field.textSize)
    assertWithMessage("weight").that(style?.fontWeight).isNull()
    assertWithMessage("italic").that(style?.italic).isNull()
    if (color == null) {
      assertWithMessage("color").that(style?.color).isNull()
      assertWithMessage("unobservable")
        .that(unobservable)
        .containsExactly(TextDimension.COLOR, TextDimension.FONT_WEIGHT, TextDimension.ITALIC)
    } else {
      assertWithMessage("color").that(style?.color).isEqualTo(Argb(color))
      assertWithMessage("unobservable")
        .that(unobservable)
        .containsExactly(TextDimension.FONT_WEIGHT, TextDimension.ITALIC)
      val expected = over(color, label.below)
      val message =
        "drawn ${label.drawn.toHex()}, expected ${expected.toHex()} " +
          "(${color.toHex()} over ${label.below.toHex()})"
      // Compositing a translucent color rounds each channel, by up to one step.
      val allowed = if (Color.alpha(color) == 255) 0 else 1
      assertWithMessage(message).that(channelDiff(expected, label.drawn)).isAtMost(allowed)
    }
    if (checkShape) assertSize(label, fontSize)
  }

  /** Checks that the label's ink is closer to [fontSize] than to one pixel less or more. */
  private fun assertSize(label: DrawnLabel, fontSize: Float) {
    // The scenes set the field's typeface before it is added, so the layout draws it.
    val drawnTypeface = label.layout.typeface ?: label.field.typeface ?: Typeface.DEFAULT
    val spacing = label.field.letterSpacing
    val at = label.mask xor reference(fontSize, drawnTypeface, spacing)
    val smaller = label.mask xor reference(fontSize - 1f, drawnTypeface, spacing)
    val larger = label.mask xor reference(fontSize + 1f, drawnTypeface, spacing)
    val message = "pixels off at the size $at, 1 px smaller $smaller, 1 px larger $larger"
    assertWithMessage(message).that(at).isLessThan(smaller)
    assertWithMessage(message).that(at).isLessThan(larger)
  }

  private fun draw(scene: Scene): DrawnLabel {
    val withLabel = show(scene, LABEL)
    val aspect = labelAspect(withLabel.layout)
    val without = show(scene, " ").bitmap
    val bitmap = withLabel.bitmap
    var maxDiff = 0
    var maxX = 0
    var maxY = 0
    for (y in 0 until bitmap.height) {
      for (x in 0 until bitmap.width) {
        val d = channelDiff(bitmap.getPixel(x, y), without.getPixel(x, y))
        if (d > maxDiff) {
          maxDiff = d
          maxX = x
          maxY = y
        }
      }
    }
    assertWithMessage("label ink").that(maxDiff).isGreaterThan(0)
    return DrawnLabel(
      withLabel.layout,
      withLabel.field,
      aspect,
      mask(bitmap, without, maxDiff),
      bitmap.getPixel(maxX, maxY),
      without.getPixel(maxX, maxY),
    )
  }

  private fun labelAspect(layout: TextInputLayout): TextAspect =
    ViewCapture.capture(layout, MaterialAdapters.ALL)
      .aspects
      .filterIsInstance<TextAspect>()
      .single { it.text == LABEL }

  /** Shows [scene] with [hint] as the label and draws it on white. */
  private fun show(scene: Scene, hint: String, ancestorScale: Float = 1f): Shown {
    val layout =
      if (scene.style != 0) {
        TextInputLayout(activity, null, scene.style)
      } else {
        TextInputLayout(activity).apply { boxBackgroundMode = scene.boxBackgroundMode }
      }
    val field = TextInputEditText(layout.context)
    field.setTextColor(Color.BLACK)
    scene.beforeAdding(field)
    layout.hint = hint
    if (scene.red) {
      layout.defaultHintTextColor = ColorStateList.valueOf(RED)
      layout.hintTextColor = ColorStateList.valueOf(RED)
    }
    layout.addView(field, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    val scaled =
      FrameLayout(activity).apply {
        // Scaled from the top left, so that the label stays in the window.
        pivotX = 0f
        pivotY = 0f
        scaleX = ancestorScale
        scaleY = ancestorScale
        addView(layout, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
      }
    val host =
      FrameLayout(activity).apply {
        setBackgroundColor(Color.WHITE)
        setPadding(PADDING, PADDING, PADDING, PADDING)
        addView(scaled, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
      }
    activity.setContentView(host)
    TestMainLooper.idle()
    scene.setup(layout, field)
    TestMainLooper.idle()
    host.requestLayout()
    TestMainLooper.idle()
    val bitmap = Bitmap.createBitmap(host.width, host.height, Bitmap.Config.ARGB_8888)
    host.draw(Canvas(bitmap))
    return Shown(bitmap, layout, field)
  }

  private fun disable(layout: TextInputLayout) {
    layout.isEnabled = false
    layout.editText?.isEnabled = false
  }

  /** The pixels of [a] that differ from [b] by at least half of [maxDiff], in their box. */
  private fun mask(a: Bitmap, b: Bitmap, maxDiff: Int): Mask {
    var left = Int.MAX_VALUE
    var top = Int.MAX_VALUE
    var right = Int.MIN_VALUE
    var bottom = Int.MIN_VALUE
    for (y in 0 until a.height) {
      for (x in 0 until a.width) {
        if (channelDiff(a.getPixel(x, y), b.getPixel(x, y)) * 2 < maxDiff) continue
        left = minOf(left, x)
        top = minOf(top, y)
        right = maxOf(right, x + 1)
        bottom = maxOf(bottom, y + 1)
      }
    }
    val width = right - left
    val on = BooleanArray(width * (bottom - top))
    for (y in top until bottom) {
      for (x in left until right) {
        on[(y - top) * width + (x - left)] =
          channelDiff(a.getPixel(x, y), b.getPixel(x, y)) * 2 >= maxDiff
      }
    }
    return Mask(width, bottom - top, on)
  }

  /** The ink mask of [LABEL] drawn in black on white at [size] in [typeface]. */
  private fun reference(size: Float, typeface: Typeface, letterSpacing: Float): Mask {
    val paint =
      TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
        textSize = size
        this.typeface = typeface
        this.letterSpacing = letterSpacing
        color = Color.BLACK
      }
    val width = (paint.measureText(LABEL) + size * 2).roundToInt()
    val height = (size * 3).roundToInt()
    val white = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    white.eraseColor(Color.WHITE)
    val drawn = white.copy(Bitmap.Config.ARGB_8888, true)
    Canvas(drawn).drawText(LABEL, size, size * 2, paint)
    var maxDiff = 0
    for (y in 0 until height) {
      for (x in 0 until width) {
        maxDiff = maxOf(maxDiff, channelDiff(drawn.getPixel(x, y), Color.WHITE))
      }
    }
    return mask(drawn, white, maxDiff)
  }

  /** The pixels on in one mask and not in the other, with the masks aligned at the top left. */
  private infix fun Mask.xor(other: Mask): Int {
    var count = 0
    for (y in 0 until maxOf(height, other.height)) {
      for (x in 0 until maxOf(width, other.width)) {
        val inThis = x < width && y < height && on[y * width + x]
        val inOther = x < other.width && y < other.height && other.on[y * other.width + x]
        if (inThis != inOther) count++
      }
    }
    return count
  }

  private fun channelDiff(a: Int, b: Int): Int =
    maxOf(
      abs(Color.red(a) - Color.red(b)),
      abs(Color.green(a) - Color.green(b)),
      abs(Color.blue(a) - Color.blue(b)),
    )

  /** [color] composited over the opaque [below]. */
  private fun over(color: Int, below: Int): Int {
    val alpha = Color.alpha(color) / 255f
    fun channel(c: Int, b: Int) = (c * alpha + b * (1 - alpha)).roundToInt()
    return Color.rgb(
      channel(Color.red(color), Color.red(below)),
      channel(Color.green(color), Color.green(below)),
      channel(Color.blue(color), Color.blue(below)),
    )
  }

  private fun Int.toHex() = String.format("#%08X", this)

  private companion object {
    const val LABEL = "Email"
    const val PADDING = 40
    val FILLED = R.attr.textInputFilledStyle
    val OUTLINED = R.attr.textInputOutlinedStyle
    const val RED = Color.RED
    const val GREEN = Color.GREEN
    const val BLUE = Color.BLUE
    const val HALF_RED = 0x80FF0000.toInt()
    /** Material 3 on-surface-variant, the light theme's hint color. */
    const val THEME_HINT = 0xFF49454F.toInt()
    /** Material 3 on-surface at 38 percent, the light theme's disabled hint color. */
    const val THEME_DISABLED = 0x611D1B20
    /** Material 3 error, the light theme's error color. */
    const val THEME_ERROR = 0xFFB3261E.toInt()
    val STATES =
      ColorStateList(
        arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
        intArrayOf(GREEN, BLUE),
      )
  }
}
