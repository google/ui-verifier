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
import android.graphics.Color as AndroidColor
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.DrawableAspect
import com.google.uiverification.aspect.HintAspect
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TextStyle as AspectTextStyle
import com.google.uiverification.capture.view.ViewCapture
import com.google.uiverification.capture.view.ViewTraversal
import com.google.uiverification.testing.TestMainLooper
import com.google.uiverification.testing.WindowPixels
import kotlin.math.abs
import kotlin.math.roundToInt
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Checks that the View and the Compose captures of text fields agree whenever the two screens draw
 * the same text, and differ by what the drawing differs by.
 *
 * As in `ViewComposeTextEquivalenceTest`, each case writes one screen twice, with an `EditText` and
 * with a Compose text field, renders both (`PixelCopy`), and compares the red ink of the two
 * renderings with the two captured aspects: the differences of the aspects' edges and baselines
 * must equal the differences of the ink. An `EditText` hint is captured as a `HintAspect` and a
 * Compose placeholder as a `TextAspect` (Compose has no public marker for a placeholder); their
 * text, style, and geometry are compared the same way.
 *
 * The value-based overloads of `BasicTextField`, `TextField`, and `OutlinedTextField` (a `String`
 * and an `onValueChange`) are deprecated in favor of `TextFieldState`. Apps still draw their fields
 * with them, so the cases cover both kinds, and each value-based call suppresses its own
 * deprecation.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
open class ViewComposeTextFieldEquivalenceTest {

  private lateinit var activity: ComponentActivity

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
  }

  /** The same padding around the text on both sides, without font padding. */
  @Test
  fun editTextAndStateBasedBasicTextField() =
    assertAgree(
      view = { context -> field(context).apply { setText(SHORT) } },
      compose = {
        BasicTextField(
          TextFieldState(SHORT),
          Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
          textStyle = RED,
          cursorBrush = NO_CURSOR,
        )
      },
    )

  @Test
  fun editTextAndValueBasedBasicTextField() =
    assertAgree(
      view = { context -> field(context).apply { setText(SHORT) } },
      compose = {
        @Suppress("DEPRECATION")
        BasicTextField(
          SHORT,
          {},
          Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
          textStyle = RED,
          cursorBrush = NO_CURSOR,
        )
      },
    )

  /** The padding is the field's own on the View side and the decoration's on the Compose side. */
  @Test
  fun editTextPaddingAndDecoratorPadding() =
    assertAgree(
      view = { context -> field(context).apply { setText(SHORT) } },
      compose = {
        BasicTextField(
          TextFieldState(SHORT),
          textStyle = RED,
          cursorBrush = NO_CURSOR,
          decorator =
            TextFieldDecorator { inner ->
              Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) { inner() }
            },
        )
      },
    )

  @Test
  fun multiLine() =
    assertAgree(
      view = { context ->
        field(context).apply {
          setText(LONG)
          layoutParams = FrameLayout.LayoutParams(px(100 + 32), WRAP_CONTENT)
        }
      },
      compose = {
        BasicTextField(
          TextFieldState(LONG),
          Modifier.padding(horizontal = 16.dp, vertical = 12.dp).width(100.dp),
          textStyle = RED,
          cursorBrush = NO_CURSOR,
        )
      },
    )

  /**
   * An `EditText` with its default style (background padding, text size, and font padding) and a
   * `BasicTextField` given the same padding and text size. The `EditText` includes font padding,
   * which Compose text does not, so it draws its glyphs lower; the captures follow the glyphs.
   */
  @Test
  fun defaultEditTextAndBasicTextField() {
    val probe = EditText(activity)
    val start = probe.paddingLeft / density()
    val top = probe.paddingTop / density()
    val fontSize = probe.textSize / (density() * activity.resources.configuration.fontScale)
    assertAgree(
      view = { context ->
        EditText(context).apply {
          setText(QUERY)
          setTextColor(AndroidColor.RED)
          isCursorVisible = false
        }
      },
      compose = {
        BasicTextField(
          TextFieldState(QUERY),
          Modifier.padding(start = start.dp, top = top.dp),
          textStyle = TextStyle(color = Color.Red, fontSize = fontSize.sp),
          cursorBrush = NO_CURSOR,
        )
      },
      expectEqualInk = false,
    )
  }

  /** A field that shows another value: the texts differ, and the edges differ by the ink. */
  @Test
  fun divergingValue() =
    assertAgree(
      view = { context -> field(context).apply { setText(QUERY) } },
      compose = {
        BasicTextField(
          TextFieldState("Short query"),
          Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
          textStyle = RED,
          cursorBrush = NO_CURSOR,
        )
      },
      expectEqualInk = false,
      expectSameText = false,
    )

  /** The Material 3 filled text field places its text 16 dp from the start, centered in 56 dp. */
  @Test
  fun editTextAndMaterialTextField() =
    assertAgree(
      view = { context ->
        field(context).apply {
          setText(SHORT)
          setPadding(px(16), m3TextTopPx(), px(16), 0)
        }
      },
      compose = { MaterialTheme { @Suppress("DEPRECATION") TextField(SHORT, {}, textStyle = RED) } },
    )

  @Test
  fun editTextAndOutlinedTextField() =
    assertAgree(
      view = { context ->
        field(context).apply {
          setText(SHORT)
          setPadding(px(16), m3TextTopPx(), px(16), 0)
        }
      },
      compose = {
        MaterialTheme { @Suppress("DEPRECATION") OutlinedTextField(SHORT, {}, textStyle = RED) }
      },
    )

  /** An `EditText` hint and a placeholder drawn by the decoration of an empty field. */
  @Test
  fun hintAndPlaceholder() {
    val state = TextFieldState("")
    assertAgree(
      view = { context -> field(context).apply { hint = PLACEHOLDER } },
      compose = {
        BasicTextField(
          state,
          textStyle = RED,
          cursorBrush = NO_CURSOR,
          decorator =
            TextFieldDecorator { inner ->
              Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                if (state.text.isEmpty()) BasicText(PLACEHOLDER, style = RED)
                inner()
              }
            },
        )
      },
    )
  }

  /**
   * An `EditText` hint and the placeholder of a Material 3 text field, with the placeholder's
   * letter spacing and line height reset to the `EditText`'s.
   */
  @Test
  fun hintAndMaterialPlaceholder() =
    assertAgree(
      view = { context ->
        field(context).apply {
          hint = PLACEHOLDER
          setPadding(px(16), m3TextTopPx(), px(16), 0)
        }
      },
      compose = {
        MaterialTheme {
          @Suppress("DEPRECATION")
          TextField(
            "",
            {},
            placeholder = {
              Text(PLACEHOLDER, style = RED.copy(letterSpacing = 0.sp, lineHeight = 19.sp))
            },
          )
        }
      },
    )

  // Harness.

  /** What both sides capture of a text or a hint. */
  private data class Captured(
    val text: String,
    val lineCount: Int,
    val style: AspectTextStyle?,
    val bounds: PxRect,
    val firstBaseline: Float,
    val lastBaseline: Float,
  )

  /** One screen, captured and rendered. */
  private class Screen(val aspect: Captured, val ink: Ink)

  /**
   * The box of the red pixels, in window pixels, and the bottom of the first band of rows with red
   * pixels, which is the first line's ink.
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
   * differ. If [expectSameText], the captured texts must be equal, and otherwise different.
   */
  private fun assertAgree(
    view: (Context) -> View,
    compose: @Composable () -> Unit,
    expectEqualInk: Boolean = true,
    expectSameText: Boolean = true,
  ) {
    val v = showView(view)
    val c = showCompose(compose)
    val message = "view=${v.aspect}\nviewInk=${v.ink}\ncompose=${c.aspect}\ncomposeInk=${c.ink}"
    assertWithMessage("$message\nwhether the two screens draw the same ink")
      .that(c.ink.isNear(v.ink))
      .isEqualTo(expectEqualInk)
    assertWithMessage("$message\nwhether the texts are equal")
      .that(c.aspect.text == v.aspect.text)
      .isEqualTo(expectSameText)
    assertWithMessage(message).that(c.aspect.lineCount).isEqualTo(v.aspect.lineCount)
    assertWithMessage(message).that(c.aspect.style).isEqualTo(v.aspect.style)
    assertDelta(message, "left", v.aspect.bounds.left, c.aspect.bounds.left, v.ink.left, c.ink.left)
    assertDelta(
      message,
      "right",
      v.aspect.bounds.right,
      c.aspect.bounds.right,
      v.ink.right,
      c.ink.right,
    )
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

  private fun showView(content: (Context) -> View): Screen {
    val root = FrameLayout(activity).apply { setBackgroundColor(AndroidColor.WHITE) }
    val view = content(activity)
    root.addView(view, view.layoutParams ?: FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
    activity.setContentView(root)
    TestMainLooper.idle()
    return Screen(single(ViewCapture.capture(root).aspects), redInk())
  }

  private fun showCompose(content: @Composable () -> Unit): Screen {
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
    val aspects = ComposeTraversal.visibleNodes(host).mapNotNull { ComposeTextCapture.capture(it) }
    return Screen(single(aspects), redInk())
  }

  /**
   * The single text or hint among [aspects]; nothing else may be captured but drawables, such as a
   * field's underline, which only pair images.
   */
  private fun single(aspects: List<Aspect>): Captured {
    val aspect =
      checkNotNull(aspects.filter { it !is DrawableAspect }.singleOrNull()) { "$aspects" }
    return when (aspect) {
      is TextAspect ->
        Captured(
          aspect.text,
          aspect.lineCount,
          aspect.style,
          aspect.bounds,
          aspect.firstBaseline,
          aspect.lastBaseline,
        )
      is HintAspect ->
        Captured(
          aspect.hint,
          aspect.lineCount,
          aspect.style,
          aspect.bounds,
          aspect.firstBaseline,
          aspect.lastBaseline,
        )
      else -> error("not a text or a hint: $aspect")
    }
  }

  /** The box of the red pixels of a hardware rendering of the window, in window pixels. */
  private fun redInk(): Ink {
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
        val p = bitmap.getPixel(x, y)
        if (
          AndroidColor.red(p) - maxOf(AndroidColor.green(p), AndroidColor.blue(p)) < RED_THRESHOLD
        ) {
          continue
        }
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
    check(left <= right) { "no red ink drawn" }
    return Ink(
      left.toFloat(),
      top.toFloat(),
      right.toFloat(),
      bottom.toFloat(),
      (firstLineBottom ?: bottom).toFloat(),
    )
  }

  /**
   * A red `EditText` without background, font padding, or cursor, padded by 16 dp horizontally and
   * 12 dp vertically, the counterpart of a `BasicTextField` with that padding.
   */
  private fun field(context: Context): EditText =
    EditText(context).apply {
      background = null
      setPadding(px(16), px(12), px(16), px(12))
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
      setTextColor(AndroidColor.RED)
      setHintTextColor(AndroidColor.RED)
      includeFontPadding = false
      isCursorVisible = false
    }

  private fun density(): Float = activity.resources.displayMetrics.density

  private fun px(dp: Int): Int = (dp * density()).toInt()

  /**
   * The top of the text in a Material 3 filled or outlined text field without a label, in pixels:
   * the 19 dp line centered in the 24 dp text box 16 dp below the top. Compose rounds the centering
   * offset to whole pixels, half up (37 px at xhdpi, 19 px at mdpi, 56 px at xxhdpi).
   */
  private fun m3TextTopPx(): Int = px(16) + ((px(24) - px(19)) / 2f).roundToInt()

  private companion object {
    /** Text without descenders, so that the bottom of the ink is the last baseline. */
    const val SHORT = "Hello World"
    const val LONG = "Hello World Hello World Hello"
    const val QUERY = "Search query"
    const val PLACEHOLDER = "Search catalog"

    val RED = TextStyle(color = Color.Red, fontSize = 16.sp)
    val NO_CURSOR = SolidColor(Color.Transparent)

    /**
     * How closely the captured difference follows the ink difference: one pixel. This checks the
     * capture, so it is separate from, and stricter than, `DiffConfig.positionTolerance`.
     */
    const val TOLERANCE_PX = 1f
    const val RED_THRESHOLD = 60
  }
}
