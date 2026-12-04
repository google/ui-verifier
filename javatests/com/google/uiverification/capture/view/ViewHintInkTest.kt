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
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.HintAspect
import com.google.uiverification.aspect.UnverifiedAspect
import com.google.uiverification.testing.TestMainLooper
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Experiment: does the hint layout that [ViewHintCapture] rebuilds from public values place the
 * hint where the TextView draws it?
 *
 * Each case draws a red hint on a screen with no other red, renders the window, and compares the
 * captured hint with the red pixels (the ink): the horizontal extent with the box of the ink, and
 * each baseline with the bottom of a band of ink rows. The hints have no descenders, so the ink of
 * each line ends on its baseline, and the lines are far enough apart that each line's ink is one
 * band. The cases go from common fields to corner cases of the layout parameters the capture copies
 * (see docs/text_capture.md, "Hints").
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ViewHintInkTest {

  private lateinit var activity: Activity

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(Activity::class.java).setup().get()
  }

  // Common fields.

  @Test fun editText() = assertHint(field(EditText(activity)), wrapAt(30, 40))

  @Test fun plainTextView() = assertHint(field(TextView(activity)), wrapAt(30, 40))

  @Test
  fun editTextWithPadding() =
    assertHint(field(EditText(activity)).apply { setPadding(24, 18, 40, 30) }, wrapAt(10, 10))

  @Test
  fun matchParentEditText() =
    assertHint(field(EditText(activity)), FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

  @Test
  fun hintWiderThanTheEmptyText_setsTheWidth() =
    assertHint(field(TextView(activity), "Hello World Hello"), wrapAt(0, 0))

  // Gravity and alignment.

  @Test
  fun centeredInATallField() =
    assertHint(
      field(EditText(activity)).apply { gravity = Gravity.CENTER },
      FrameLayout.LayoutParams(MATCH_PARENT, 300),
    )

  @Test
  fun bottomEndInATallField() =
    assertHint(
      field(EditText(activity)).apply { gravity = Gravity.BOTTOM or Gravity.END },
      FrameLayout.LayoutParams(MATCH_PARENT, 300),
    )

  @Test
  fun centerVerticalOnly() =
    assertHint(
      field(TextView(activity)).apply { gravity = Gravity.CENTER_VERTICAL },
      FrameLayout.LayoutParams(600, 301),
    )

  @Test
  fun textAlignmentCenter() =
    assertHint(
      field(EditText(activity)).apply { textAlignment = View.TEXT_ALIGNMENT_CENTER },
      FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
    )

  // Several lines.

  @Test
  fun multiLineTextView() =
    assertHint(field(TextView(activity), LONG), FrameLayout.LayoutParams(300, WRAP_CONTENT), 3)

  @Test
  fun multiLineEditText() =
    assertHint(field(EditText(activity), LONG), FrameLayout.LayoutParams(300, WRAP_CONTENT), 3)

  @Test
  fun multiLineWithLineSpacing() =
    assertHint(
      field(EditText(activity), LONG).apply { setLineSpacing(12f, 1.4f) },
      FrameLayout.LayoutParams(300, WRAP_CONTENT),
      expectedLines = 3,
    )

  @Test
  fun multiLineCenteredInATallField() =
    assertHint(
      field(EditText(activity), LONG).apply { gravity = Gravity.CENTER },
      FrameLayout.LayoutParams(300, 500),
      expectedLines = 3,
    )

  @Test
  fun multiLineBottomInATallField() =
    assertHint(
      field(TextView(activity), LONG).apply { gravity = Gravity.BOTTOM },
      FrameLayout.LayoutParams(300, 500),
      expectedLines = 3,
    )

  @Test
  fun wrappedTextView() =
    assertHint(field(TextView(activity), WRAPPING), wide(), expectedLines = null)

  @Test
  fun wrappedEditText() =
    assertHint(field(EditText(activity), WRAPPING), wide(), expectedLines = null)

  /**
   * The TextView passes its maximum line count to the hint layout, but a layout that does not
   * ellipsize keeps all its lines, and the TextView grows to show them.
   */
  @Test
  fun maxLinesWithoutEllipsizing_keepEveryHintLine() =
    assertHint(
      field(TextView(activity), LONG).apply { maxLines = 2 },
      FrameLayout.LayoutParams(300, WRAP_CONTENT),
      expectedLines = 3,
    )

  @Test
  fun maxLinesOfAnEditText_keepEveryHintLine() =
    assertHint(
      field(EditText(activity), LONG).apply { maxLines = 2 },
      FrameLayout.LayoutParams(300, WRAP_CONTENT),
      expectedLines = 3,
    )

  @Test
  fun ellipsizedMultiLineTextView() =
    assertHint(
      field(TextView(activity), WRAPPING).apply {
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
      },
      FrameLayout.LayoutParams(300, WRAP_CONTENT),
      expectedLines = 2,
    )

  @Test
  fun ellipsizedTextView() =
    assertHint(
      field(TextView(activity), WRAPPING).apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
      },
      FrameLayout.LayoutParams(300, WRAP_CONTENT),
      expectedLines = 1,
    )

  // Single-line fields, which scroll horizontally: their layouts are much wider than the field.

  @Test
  fun singleLineEditText() =
    assertHint(
      field(EditText(activity)).apply { setSingleLine() },
      FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
    )

  @Test
  fun singleLineEditTextCentered() =
    assertHint(
      field(EditText(activity)).apply {
        setSingleLine()
        gravity = Gravity.CENTER
      },
      FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
    )

  @Test
  fun singleLineEditTextAtTheEnd() =
    assertHint(
      field(EditText(activity)).apply {
        setSingleLine()
        gravity = Gravity.END
      },
      FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
    )

  // Compound drawables and font metrics.

  @Test
  fun compoundDrawables() =
    assertHint(
      field(EditText(activity)).apply {
        setCompoundDrawables(square(40), square(24), square(32), square(16))
        compoundDrawablePadding = 12
      },
      wrapAt(20, 20),
    )

  @Test
  fun withoutFontPadding() =
    assertHint(field(TextView(activity), LONG).apply { includeFontPadding = false }, wide(), 3)

  /** Glyphs are stretched horizontally, side bearings included, so that tolerance grows too. */
  @Test
  fun textScale() {
    val view = field(EditText(activity)).apply { textScaleX = 1.3f }
    val root = FrameLayout(activity).apply { addView(view, wrapAt(20, 20)) }
    show(root)
    assertMatchesInk(root, view, expectedLines = 1, baselineOnInk = true, scale = 1.3f)
  }

  /**
   * Letter spacing adds space on both sides of every glyph, so the line's advance, which
   * `TextAspect` reports for text too, is wider than its ink by half the spacing on each side.
   */
  @Test
  fun letterSpacing() {
    val view = field(EditText(activity)).apply { letterSpacing = 0.2f }
    val root = FrameLayout(activity).apply { addView(view, wrapAt(20, 20)) }
    show(root)
    val hint = capture(view)
    val ink = redInk(root)
    val halfSpacing = 0.2f * view.textSize / 2
    val message = "hint=$hint\nink=$ink"
    assertWithMessage(message)
      .that(hint.bounds.left)
      .isWithin(SIDE_BEARING_PX)
      .of(ink.left - halfSpacing)
    assertWithMessage(message)
      .that(hint.bounds.right)
      .isWithin(SIDE_BEARING_PX)
      .of(ink.right + halfSpacing)
    assertWithMessage(message).that(hint.lastBaseline).isWithin(BASELINE_PX).of(ink.bottom)
  }

  // Directions.

  @Test
  fun hebrewHintStartsOnTheRight() {
    val view = field(EditText(activity), "שלום")
    assertHint(view, FrameLayout.LayoutParams(600, WRAP_CONTENT), baselineOnInk = false)
    assertThat(capture(view).bounds.right)
      .isWithin(SIDE_BEARING_PX)
      .of(600f - view.totalPaddingRight)
  }

  @Test
  fun rightToLeftLayout() {
    activity.applicationInfo.flags =
      activity.applicationInfo.flags or ApplicationInfo.FLAG_SUPPORTS_RTL
    val view =
      field(EditText(activity)).apply {
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        textAlignment = View.TEXT_ALIGNMENT_VIEW_START
      }
    assertHint(view, FrameLayout.LayoutParams(600, WRAP_CONTENT))
    assertThat(capture(view).bounds.right)
      .isWithin(SIDE_BEARING_PX)
      .of(600f - view.totalPaddingRight)
  }

  // Transformations of ancestors.

  @Test
  fun scaledAncestor() {
    val view = field(EditText(activity))
    val parent =
      FrameLayout(activity).apply {
        setPadding(40, 30, 0, 0)
        addView(view, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        pivotX = 0f
        pivotY = 0f
        scaleX = 1.5f
        scaleY = 1.5f
      }
    val root = FrameLayout(activity).apply { addView(parent, FrameLayout.LayoutParams(600, 400)) }
    show(root)
    assertMatchesInk(root, view, expectedLines = 1, baselineOnInk = true, scale = 1.5f)
  }

  @Test
  fun scrolledAncestor() {
    val view = field(EditText(activity))
    val column =
      LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        addView(View(activity), LinearLayout.LayoutParams(MATCH_PARENT, 900))
        addView(view)
        addView(View(activity), LinearLayout.LayoutParams(MATCH_PARENT, 3000))
      }
    val scroll = ScrollView(activity).apply { addView(column) }
    val root = FrameLayout(activity).apply { addView(scroll) }
    show(root)
    scroll.scrollTo(0, 700)
    TestMainLooper.idle()
    assertMatchesInk(root, view, expectedLines = 1, baselineOnInk = true)
  }

  @Test
  fun rotatedFieldIsUnverified() {
    val view = field(EditText(activity)).apply { rotation = 30f }
    show(FrameLayout(activity).apply { addView(view) })

    val aspect = ViewHintCapture.capture(node(view))
    assertThat(aspect).isInstanceOf(UnverifiedAspect::class.java)
    assertThat((aspect as UnverifiedAspect).reason)
      .isEqualTo("hint is rotated, skewed, or mirrored")
  }

  private fun assertHint(
    view: TextView,
    params: FrameLayout.LayoutParams,
    expectedLines: Int? = 1,
    baselineOnInk: Boolean = true,
  ) {
    val root = FrameLayout(activity).apply { addView(view, params) }
    show(root)
    assertMatchesInk(root, view, expectedLines, baselineOnInk)
  }

  /**
   * Checks [view]'s hint against the red ink. [scale] is the largest scale the hint is drawn with;
   * side bearings and anti-aliased edges grow with it, so the tolerances do too.
   */
  private fun assertMatchesInk(
    root: View,
    view: TextView,
    expectedLines: Int?,
    baselineOnInk: Boolean,
    scale: Float = 1f,
  ) {
    val hint = capture(view)
    val ink = redInk(root)
    val message = "hint=$hint\nink=$ink"
    val tolerance = maxOf(scale, 1f)
    if (expectedLines != null) {
      assertWithMessage(message).that(hint.lineCount).isEqualTo(expectedLines)
    }
    assertWithMessage(message)
      .that(hint.bounds.left)
      .isWithin(SIDE_BEARING_PX * tolerance)
      .of(ink.left)
    assertWithMessage(message)
      .that(hint.bounds.right)
      .isWithin(SIDE_BEARING_PX * tolerance)
      .of(ink.right)
    if (baselineOnInk) {
      assertWithMessage(message).that(ink.bands).hasSize(hint.lineCount)
      assertWithMessage(message)
        .that(hint.firstBaseline)
        .isWithin(BASELINE_PX * tolerance)
        .of(ink.bands.first())
      assertWithMessage(message)
        .that(hint.lastBaseline)
        .isWithin(BASELINE_PX * tolerance)
        .of(ink.bands.last())
    } else {
      val em = view.textSize * tolerance
      assertWithMessage(message).that(ink.top).isAtLeast(hint.firstBaseline - 2 * em)
      assertWithMessage(message).that(ink.bottom).isAtMost(hint.lastBaseline + em)
    }
  }

  /**
   * The red ink in the window, in window pixels: its box, and the bottom of each band of rows that
   * hold red pixels, from top to bottom.
   */
  private class Ink(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val bands: List<Float>,
  ) {
    override fun toString() =
      "Ink(left=$left, top=$top, right=$right, bottom=$bottom, bands=$bands)"
  }

  private fun redInk(root: View): Ink {
    val window = root.rootView
    val bitmap = Bitmap.createBitmap(window.width, window.height, Bitmap.Config.ARGB_8888)
    window.draw(Canvas(bitmap))
    val origin = IntArray(2).also { window.getLocationInWindow(it) }
    val pixels = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    var left = Int.MAX_VALUE
    var top = Int.MAX_VALUE
    var right = Int.MIN_VALUE
    var bottom = Int.MIN_VALUE
    val bands = mutableListOf<Float>()
    var inBand = false
    for (y in 0 until bitmap.height) {
      var rowHasInk = false
      for (x in 0 until bitmap.width) {
        val p = pixels[y * bitmap.width + x]
        // Red ink, including anti-aliased edges over a light background.
        if (Color.red(p) - maxOf(Color.green(p), Color.blue(p)) < RED_THRESHOLD) continue
        rowHasInk = true
        left = minOf(left, x)
        top = minOf(top, y)
        right = maxOf(right, x + 1)
        bottom = maxOf(bottom, y + 1)
      }
      if (inBand && !rowHasInk) bands.add((origin[1] + y).toFloat())
      inBand = rowHasInk
    }
    if (inBand) bands.add((origin[1] + bitmap.height).toFloat())
    check(left <= right) { "no red ink drawn" }
    return Ink(
      (origin[0] + left).toFloat(),
      (origin[1] + top).toFloat(),
      (origin[0] + right).toFloat(),
      (origin[1] + bottom).toFloat(),
      bands,
    )
  }

  private fun capture(view: TextView): HintAspect {
    val aspect = ViewHintCapture.capture(node(view))
    assertWithMessage("$aspect").that(aspect).isInstanceOf(HintAspect::class.java)
    return aspect as HintAspect
  }

  private fun node(view: View): ViewNode =
    ViewTraversal.visibleNodes(view.rootView).single { it.view === view }

  private fun <T : TextView> field(view: T, hint: String = SHORT): T = view.apply {
    this.hint = hint
    textSize = 16f
    setHintTextColor(Color.RED)
  }

  private fun square(sizePx: Int) =
    ColorDrawable(Color.LTGRAY).apply { setBounds(0, 0, sizePx, sizePx) }

  private fun wrapAt(leftPx: Int, topPx: Int): FrameLayout.LayoutParams =
    FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
      leftMargin = leftPx
      topMargin = topPx
    }

  private fun wide() = FrameLayout.LayoutParams(300, WRAP_CONTENT)

  private fun show(root: View) {
    root.setBackgroundColor(Color.WHITE)
    activity.setContentView(root)
    TestMainLooper.idle()
  }

  private companion object {
    /** A hint without descenders, so that its ink ends on its baseline. */
    const val SHORT = "Hello World"
    /** Three lines. */
    const val LONG = "Hello World\nHello World\nHello"
    /** One paragraph that wraps at a width of 300 px. */
    const val WRAPPING = "Hello World Hello World Hello World Hello"
    const val SIDE_BEARING_PX = 3f
    const val BASELINE_PX = 2f
    const val RED_THRESHOLD = 60
  }
}
