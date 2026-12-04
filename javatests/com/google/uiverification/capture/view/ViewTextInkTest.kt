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
import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.SystemClock
import android.text.TextUtils
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.material.button.MaterialButton
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.chip.Chip
import com.google.android.material.switchmaterial.SwitchMaterial
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.UnverifiedAspect
import com.google.uiverification.testing.TestMainLooper
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Checks text geometry against the pixels the text is drawn with.
 *
 * Each case draws red text on a screen with no other red, renders the window, and compares the
 * captured geometry with the box of red pixels (the ink). The ink is an observation independent of
 * how the capture computes positions, so these cases test the capture rather than restate it.
 *
 * A glyph's ink is a little narrower than its advance (side bearings), so horizontal extents are
 * compared within [SIDE_BEARING_PX]. For text without descenders, the ink ends on the baseline.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ViewTextInkTest {

  private lateinit var activity: Activity
  private lateinit var material: Context

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    material = ContextThemeWrapper(activity, R.style.Theme_MaterialComponents_Light)
  }

  // Containers.

  @Test
  fun nestedContainersWithPaddingAndMargins() {
    val text = redText(activity, "Hello").apply { setPadding(14, 22, 6, 0) }
    val inner =
      LinearLayout(activity).apply {
        setPadding(30, 18, 0, 0)
        addView(text, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = 9 })
      }
    val outer =
      FrameLayout(activity).apply {
        setPadding(11, 7, 0, 0)
        addView(
          inner,
          FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = 5 },
        )
      }
    show(outer)

    assertMatchesInk(outer, text, baselineOnInk = true)
  }

  @Test
  fun textInScrolledAncestor() {
    val text = redText(activity, "Hello")
    val scroll = scrollViewWithTextAt(text, offsetPx = 900)
    val root = FrameLayout(activity).apply { addView(scroll) }
    show(root)
    scroll.scrollTo(0, 700)
    TestMainLooper.idle()

    assertMatchesInk(root, text, baselineOnInk = true)
  }

  @Test
  fun textDuringDragScroll() {
    val text = redText(activity, "Hello")
    val scroll = scrollViewWithTextAt(text, offsetPx = 900)
    val root = FrameLayout(activity).apply { addView(scroll) }
    show(root)

    // A drag that has moved but not lifted: the screen is captured mid-gesture.
    val start = SystemClock.uptimeMillis()
    scroll.dispatchTouchEvent(motion(start, MotionEvent.ACTION_DOWN, 1200f))
    scroll.dispatchTouchEvent(motion(start + 16, MotionEvent.ACTION_MOVE, 1100f))
    scroll.dispatchTouchEvent(motion(start + 32, MotionEvent.ACTION_MOVE, 700f))
    TestMainLooper.idle()

    assertThat(scroll.scrollY).isGreaterThan(0)
    assertMatchesInk(root, text, baselineOnInk = true)
  }

  // Scales. A scale is applied around the View's pivot, its center by default. The text is placed
  // with margins rather than the parent's padding: a parent clips its children to its padding, so
  // scaled text reaching into the padding would be cut off.

  @Test
  fun scaledText() {
    val text =
      redText(activity, "Hello").apply {
        scaleX = 1.5f
        scaleY = 1.5f
      }
    val root = FrameLayout(activity).apply { addView(text, wrapAt(80, 80)) }
    show(root)

    assertMatchesInk(root, text, baselineOnInk = true, scale = 1.5f)
  }

  @Test
  fun scaledAncestor() {
    val text = redText(activity, "Hello")
    val parent =
      FrameLayout(activity).apply {
        setPadding(40, 30, 0, 0)
        addView(text, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        scaleX = 0.5f
        scaleY = 0.5f
      }
    val root = FrameLayout(activity).apply { addView(parent, FrameLayout.LayoutParams(600, 400)) }
    show(root)

    assertMatchesInk(root, text, baselineOnInk = true, scale = 0.5f)
  }

  @Test
  fun nonUniformScaleAroundAPivot() {
    val text =
      redText(activity, "Hello").apply {
        pivotX = 10f
        pivotY = 0f
        scaleX = 2f
        scaleY = 0.75f
      }
    val root = FrameLayout(activity).apply { addView(text, wrapAt(30, 50)) }
    show(root)

    assertMatchesInk(root, text, baselineOnInk = true, scale = 2f)
  }

  @Test
  fun nestedScalesAndTranslation() {
    val text =
      redText(activity, "Hello").apply {
        scaleX = 1.5f
        scaleY = 1.5f
        translationX = 25f
        translationY = 15f
      }
    val parent =
      FrameLayout(activity).apply {
        setPadding(20, 20, 0, 0)
        addView(text, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        scaleX = 0.8f
        scaleY = 0.8f
      }
    val root = FrameLayout(activity).apply { addView(parent, FrameLayout.LayoutParams(600, 400)) }
    show(root)

    assertMatchesInk(root, text, baselineOnInk = true, scale = 1.2f)
  }

  @Test
  fun scaledMultiLineText() {
    val text =
      redText(activity, "Hello\nWorld wide").apply {
        scaleX = 1.3f
        scaleY = 1.3f
      }
    val root = FrameLayout(activity).apply { addView(text, wrapAt(80, 80)) }
    show(root)

    assertMatchesInk(root, text, baselineOnInk = true, scale = 1.3f)
    assertThat(textAspect(text).lineCount).isEqualTo(2)
  }

  @Test
  fun textInScaledAndScrolledAncestor() {
    val text = redText(activity, "Hello")
    val scroll =
      scrollViewWithTextAt(text, offsetPx = 900).apply {
        pivotX = 0f
        pivotY = 0f
        scaleX = 1.25f
        scaleY = 1.25f
      }
    val root = FrameLayout(activity).apply { addView(scroll) }
    show(root)
    scroll.scrollTo(0, 700)
    TestMainLooper.idle()

    assertMatchesInk(root, text, baselineOnInk = true, scale = 1.25f)
  }

  @Test
  fun rotatedTextIsUnverified() {
    val text = redText(activity, "Hello").apply { rotation = 10f }
    show(FrameLayout(activity).apply { addView(text) })

    assertThat(capture(text)).isInstanceOf(UnverifiedAspect::class.java)
  }

  @Test
  fun textRotatedByHalfATurnIsUnverified() {
    // A rotation by 180 degrees has no skew; it shows in the matrix as negative scales.
    val text = redText(activity, "Hello").apply { rotation = 180f }
    show(FrameLayout(activity).apply { addView(text) })

    assertThat(capture(text)).isInstanceOf(UnverifiedAspect::class.java)
  }

  @Test
  fun mirroredAncestorIsUnverified() {
    val text = redText(activity, "Hello")
    val parent =
      FrameLayout(activity).apply {
        addView(text)
        scaleX = -1f
      }
    show(FrameLayout(activity).apply { addView(parent, FrameLayout.LayoutParams(400, 200)) })

    assertThat(capture(text)).isInstanceOf(UnverifiedAspect::class.java)
  }

  // Scripts and directions. The default fonts may lack some scripts; whatever glyphs are drawn,
  // the captured extent must be where they are drawn.

  @Test fun hebrewStartsOnTheRight() = assertScript("שלום עולם", startsOnTheRight = true)

  @Test fun arabicStartsOnTheRight() = assertScript("مرحبا بالعالم", startsOnTheRight = true)

  @Test fun chinese() = assertScript("你好世界")

  @Test fun japanese() = assertScript("こんにちは")

  @Test fun korean() = assertScript("안녕하세요")

  @Test fun thai() = assertScript("สวัสดีครับ")

  @Test fun devanagari() = assertScript("नमस्ते दुनिया")

  @Test
  fun rightToLeftLayoutStartsOnTheRight() {
    // Views resolve right-to-left layout only in apps that declare RTL support.
    activity.applicationInfo.flags =
      activity.applicationInfo.flags or ApplicationInfo.FLAG_SUPPORTS_RTL
    // A TextView aligns START to the direction of its text, which is left-to-right for "Hello";
    // VIEW_START aligns to the layout direction instead.
    val text =
      redText(activity, "Hello").apply {
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        textAlignment = View.TEXT_ALIGNMENT_VIEW_START
      }
    val root =
      FrameLayout(activity).apply { addView(text, FrameLayout.LayoutParams(600, WRAP_CONTENT)) }
    show(root)

    assertMatchesInk(root, text, baselineOnInk = true)
    assertThat(textAspect(text).bounds.right).isWithin(SIDE_BEARING_PX).of(600f)
  }

  // Alignment. Each case compares an aligned line with the same line aligned to the start: the
  // glyphs and their side bearings are the same, so the captured extent must move exactly as the
  // ink moves, within half a pixel. Absolute comparisons with the ink need a side-bearing
  // tolerance, which would hide an error of a pixel.

  @Test
  fun alignedLinesMoveAsTheirInkMoves() {
    activity.applicationInfo.flags =
      activity.applicationInfo.flags or ApplicationInfo.FLAG_SUPPORTS_RTL
    for (content in ALIGNMENT_TEXTS) {
      // Box widths of both parities, so that each text is centered in both an even and an odd
      // number of free pixels; halving an odd number must be rounded the way the drawing does.
      for (widthPx in listOf(600, 601)) {
        val start = alignedAspectAndInk(content, widthPx, "start") { gravity = Gravity.START }
        val others =
          mapOf<String, TextView.() -> Unit>(
            "end" to { gravity = Gravity.END },
            "center" to { gravity = Gravity.CENTER_HORIZONTAL },
            "right-to-left view start" to
              {
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
              },
          )
        for ((name, setup) in others) {
          val moved = alignedAspectAndInk(content, widthPx, name, setup)
          val message = "$content at $widthPx px, $name\nstart=$start\nmoved=$moved"
          assertWithMessage(message)
            .that(moved.aspect.bounds.left - start.aspect.bounds.left)
            .isWithin(HALF_PX)
            .of(moved.ink.left - start.ink.left)
          assertWithMessage(message)
            .that(moved.aspect.bounds.right - start.aspect.bounds.right)
            .isWithin(HALF_PX)
            .of(moved.ink.right - start.ink.right)
        }
      }
    }
  }

  // Lines that are drawn. A TextView draws only the lines inside its clip.

  @Test
  fun maxLinesWithoutEllipsisReportsTheLinesDrawn() {
    val text = redText(activity, LONG).apply { maxLines = 2 }
    val root =
      FrameLayout(activity).apply { addView(text, FrameLayout.LayoutParams(200, WRAP_CONTENT)) }
    show(root)

    assertMatchesInk(root, text, baselineOnInk = true)
    val aspect = textAspect(text)
    assertThat(aspect.text).isEqualTo("Hello World Hello World")
    assertThat(aspect.lineCount).isEqualTo(2)
  }

  @Test
  fun hiddenLongLineDoesNotWidenTheText() {
    val text = redText(activity, "Hi\nHi\nHello World").apply { maxLines = 2 }
    val root =
      FrameLayout(activity).apply { addView(text, FrameLayout.LayoutParams(600, WRAP_CONTENT)) }
    show(root)

    assertMatchesInk(root, text, baselineOnInk = true)
    assertThat(textAspect(text).text).isEqualTo("Hi\nHi")
  }

  @Test
  fun ellipsizedLineEndsWithTheEllipsis() {
    val text =
      redText(activity, LONG).apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
      }
    val root =
      FrameLayout(activity).apply { addView(text, FrameLayout.LayoutParams(240, WRAP_CONTENT)) }
    show(root)

    assertMatchesInk(root, text, baselineOnInk = true)
    assertThat(textAspect(text).text).isEqualTo("Hello World He…")
  }

  @Test
  fun ellipsizedLastOfTwoLines() {
    val text =
      redText(activity, "$LONG $LONG").apply {
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
      }
    val root =
      FrameLayout(activity).apply { addView(text, FrameLayout.LayoutParams(200, WRAP_CONTENT)) }
    show(root)

    assertMatchesInk(root, text, baselineOnInk = true)
    val aspect = textAspect(text)
    assertThat(aspect.text).startsWith("Hello World Hello")
    assertThat(aspect.text).endsWith("…")
    assertThat(aspect.text).doesNotContain("\uFEFF")
    assertThat(aspect.lineCount).isEqualTo(2)
  }

  @Test
  fun lineCutByTheHeight_isClipped() {
    val text = redText(activity, LONG)
    val root = FrameLayout(activity).apply { addView(text, FrameLayout.LayoutParams(200, 60)) }
    show(root)

    val aspect = capture(text) as TextAspect
    assertThat(aspect.clipped).isTrue()
    assertThat(aspect.unobservable).containsAtLeastElementsIn(TextAspect.CLIPPED_GEOMETRY)
    assertThat(aspect.text).startsWith("Hello World")
  }

  @Test
  fun linesBelowTheHeightAreNotDrawn() {
    val text = redText(activity, LONG)
    val root =
      FrameLayout(activity).apply { addView(text, FrameLayout.LayoutParams(200, WRAP_CONTENT)) }
    show(root)
    // Exactly as tall as the first two lines: the third is entirely below the clip.
    text.layoutParams = FrameLayout.LayoutParams(200, text.layout.getLineTop(2))
    TestMainLooper.idle()

    assertMatchesInk(root, text, baselineOnInk = true)
    val aspect = textAspect(text)
    assertThat(aspect.text).isEqualTo("Hello World Hello World")
    assertThat(aspect.lineCount).isEqualTo(2)
  }

  @Test
  fun verticallyScrolledTextReportsTheLinesInView() {
    val text = redText(activity, LONG)
    val root =
      FrameLayout(activity).apply { addView(text, FrameLayout.LayoutParams(200, WRAP_CONTENT)) }
    show(root)
    val lineTop = text.layout.getLineTop(1)
    text.layoutParams = FrameLayout.LayoutParams(200, text.layout.getLineTop(3) - lineTop)
    TestMainLooper.idle()
    text.scrollTo(0, lineTop)
    TestMainLooper.idle()

    assertMatchesInk(root, text, baselineOnInk = true)
    val aspect = textAspect(text)
    assertThat(aspect.text).isEqualTo("Hello World Hello")
    assertThat(aspect.lineCount).isEqualTo(2)
  }

  @Test
  fun singleLineCutAtTheSide_isClippedWithAllItsCharacters() {
    val text = redText(activity, LONG).apply { isSingleLine = true }
    val root =
      FrameLayout(activity).apply { addView(text, FrameLayout.LayoutParams(200, WRAP_CONTENT)) }
    show(root)

    val aspect = capture(text) as TextAspect
    assertThat(aspect.clipped).isTrue()
    assertThat(aspect.unobservable).containsAtLeastElementsIn(TextAspect.CLIPPED_GEOMETRY)
    assertThat(aspect.text).isEqualTo(LONG)
  }

  // Widgets that draw something next to their text.

  @Test fun checkBox() = assertWidget(CheckBox(activity).apply { text = "Allow" })

  @Test fun radioButton() = assertWidget(RadioButton(activity).apply { text = "Allow" })

  @Test
  fun frameworkSwitch() =
    assertWidget(
      Switch(activity).apply { text = "Allow" },
      FrameLayout.LayoutParams(600, WRAP_CONTENT),
    )

  @Test fun materialCheckBox() = assertWidget(MaterialCheckBox(material).apply { text = "Allow" })

  @Test
  fun switchMaterial() =
    assertWidget(
      SwitchMaterial(material).apply { text = "Allow" },
      FrameLayout.LayoutParams(600, WRAP_CONTENT),
    )

  @Test
  fun materialButtonWithIcon() =
    assertWidget(
      MaterialButton(material).apply {
        text = "Allow"
        isAllCaps = false
        icon = ColorDrawable(Color.BLACK)
        iconSize = 36
        setBackgroundColor(Color.WHITE)
      },
      FrameLayout.LayoutParams(600, WRAP_CONTENT),
    )

  @Test
  fun chip() =
    assertWidget(
      Chip(material).apply {
        text = "Allow"
        chipIcon = ColorDrawable(Color.BLACK)
        isChipIconVisible = true
      }
    )

  @Test
  fun centeredTextInMatchParentButton() =
    assertWidget(
      MaterialButton(material).apply {
        text = "Allow"
        isAllCaps = false
        setBackgroundColor(Color.WHITE)
      },
      FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
    )

  // Harness.

  private lateinit var scriptText: TextView

  /**
   * Checks text in another script. Glyphs of some scripts (for example CJK) sit inside their
   * advance with wide side bearings, so the ink only has to lie within the captured extent and fill
   * most of it. The text is aligned to its start, so the extent must start at the left edge of the
   * 300 dp box, or at its right edge if the text [startsOnTheRight].
   */
  private fun assertScript(content: String, startsOnTheRight: Boolean = false) {
    scriptText = redText(activity, content).apply { gravity = Gravity.START }
    val root =
      FrameLayout(activity).apply {
        addView(scriptText, FrameLayout.LayoutParams(600, WRAP_CONTENT))
      }
    show(root)
    val aspect = scriptAspect()
    val ink = redInk(root)
    val message = "aspect=$aspect\nink=$ink"
    val em = fontSizePx(scriptText)
    assertWithMessage(message).that(ink.left).isAtLeast(aspect.bounds.left - SIDE_BEARING_PX)
    assertWithMessage(message).that(ink.left).isAtMost(aspect.bounds.left + em / 4)
    assertWithMessage(message).that(ink.right).isAtMost(aspect.bounds.right + SIDE_BEARING_PX)
    assertWithMessage(message).that(ink.right).isAtLeast(aspect.bounds.right - em / 4)
    assertWithMessage(message).that(ink.top).isAtLeast(aspect.firstBaseline - 2 * em)
    assertWithMessage(message).that(ink.bottom).isAtMost(aspect.lastBaseline + em)
    if (startsOnTheRight) {
      assertWithMessage(message).that(aspect.bounds.right).isWithin(SIDE_BEARING_PX).of(600f)
    } else {
      assertWithMessage(message).that(aspect.bounds.left).isWithin(SIDE_BEARING_PX).of(0f)
    }
  }

  private fun scriptAspect(): TextAspect = textAspect(scriptText)

  private data class AspectAndInk(val aspect: TextAspect, val ink: InkBox)

  /** Shows [content] in a TextView [widthPx] wide, set up by [setup], and captures it. */
  private fun alignedAspectAndInk(
    content: String,
    widthPx: Int,
    name: String,
    setup: TextView.() -> Unit,
  ): AspectAndInk {
    val text = redText(activity, content).apply(setup)
    val root =
      FrameLayout(activity).apply { addView(text, FrameLayout.LayoutParams(widthPx, WRAP_CONTENT)) }
    show(root)
    val aspect = capture(text)
    assertWithMessage("$content, $name: $aspect").that(aspect).isInstanceOf(TextAspect::class.java)
    return AspectAndInk(aspect as TextAspect, redInk(root))
  }

  private fun assertWidget(view: TextView, params: FrameLayout.LayoutParams? = null) {
    view.setTextColor(Color.RED)
    val root =
      FrameLayout(activity).apply {
        setPadding(20, 20, 0, 0)
        if (params == null) addView(view) else addView(view, params)
      }
    show(root)
    assertMatchesInk(root, view, baselineOnInk = true)
  }

  /**
   * Checks [text]'s aspect against the red ink. [scale] is the largest scale the text is drawn
   * with; side bearings and anti-aliased edges grow with it, so the tolerances do too.
   */
  private fun assertMatchesInk(
    root: View,
    text: TextView,
    baselineOnInk: Boolean,
    scale: Float = 1f,
  ) {
    val aspect = capture(text)
    assertThat(aspect).isInstanceOf(TextAspect::class.java)
    aspect as TextAspect
    val ink = redInk(root)
    val message = "aspect=$aspect\nink=$ink"
    val tolerance = maxOf(scale, 1f)
    assertWithMessage(message)
      .that(aspect.bounds.left)
      .isWithin(SIDE_BEARING_PX * tolerance)
      .of(ink.left)
    assertWithMessage(message)
      .that(aspect.bounds.right)
      .isWithin(SIDE_BEARING_PX * tolerance)
      .of(ink.right)
    // Ink never extends far above the first baseline's line or below the last baseline's line.
    val em = fontSizePx(text) * tolerance
    assertWithMessage(message).that(ink.top).isAtLeast(aspect.firstBaseline - 2 * em)
    assertWithMessage(message).that(ink.bottom).isAtMost(aspect.lastBaseline + em)
    if (baselineOnInk) {
      assertWithMessage(message)
        .that(ink.bottom)
        .isWithin(BASELINE_PX * tolerance)
        .of(aspect.lastBaseline)
    }
  }

  private fun fontSizePx(view: TextView): Float = view.textSize

  private data class InkBox(val left: Float, val top: Float, val right: Float, val bottom: Float)

  /**
   * The box of red pixels in the window, in window pixels.
   *
   * The whole window is drawn, from its root, so that a transformation of [root] itself (which its
   * parent applies) is drawn too. The window root is at the window's origin.
   */
  private fun redInk(root: View): InkBox {
    val window = root.rootView
    val bitmap = Bitmap.createBitmap(window.width, window.height, Bitmap.Config.ARGB_8888)
    window.draw(Canvas(bitmap))
    val (originX, originY) = IntArray(2).also { window.getLocationInWindow(it) }
    val pixels = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    var left = Int.MAX_VALUE
    var top = Int.MAX_VALUE
    var right = Int.MIN_VALUE
    var bottom = Int.MIN_VALUE
    for (y in 0 until bitmap.height) {
      for (x in 0 until bitmap.width) {
        val p = pixels[y * bitmap.width + x]
        // Red ink, including anti-aliased edges over a light background.
        if (Color.red(p) - maxOf(Color.green(p), Color.blue(p)) < RED_THRESHOLD) continue
        left = minOf(left, x)
        top = minOf(top, y)
        right = maxOf(right, x + 1)
        bottom = maxOf(bottom, y + 1)
      }
    }
    check(left <= right) { "no red ink drawn" }
    return InkBox(
      (originX + left).toFloat(),
      (originY + top).toFloat(),
      (originX + right).toFloat(),
      (originY + bottom).toFloat(),
    )
  }

  private fun capture(view: TextView): Aspect? {
    val node = ViewTraversal.visibleNodes(view.rootView).single { it.view === view }
    return ViewTextCapture.capture(node)
  }

  /**
   * Captures [view], which must give a [TextAspect]; a failure shows the aspect it gave instead.
   */
  private fun textAspect(view: TextView): TextAspect {
    val aspect = capture(view)
    assertWithMessage("$aspect").that(aspect).isInstanceOf(TextAspect::class.java)
    return aspect as TextAspect
  }

  private fun redText(context: Context, content: String): TextView =
    TextView(context).apply {
      text = content
      textSize = 16f
      setTextColor(Color.RED)
    }

  private fun wrapAt(leftPx: Int, topPx: Int): FrameLayout.LayoutParams =
    FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
      leftMargin = leftPx
      topMargin = topPx
    }

  private fun scrollViewWithTextAt(text: TextView, offsetPx: Int): ScrollView {
    val column =
      LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        addView(View(activity), LinearLayout.LayoutParams(MATCH_PARENT, offsetPx))
        addView(text)
        addView(View(activity), LinearLayout.LayoutParams(MATCH_PARENT, 3000))
      }
    return ScrollView(activity).apply { addView(column) }
  }

  private fun motion(time: Long, action: Int, y: Float): MotionEvent =
    MotionEvent.obtain(time, time, action, 300f, y, 0)

  private fun show(root: View) {
    root.setBackgroundColor(Color.WHITE)
    activity.setContentView(root)
    TestMainLooper.idle()
  }

  private companion object {
    const val SIDE_BEARING_PX = 3f
    const val BASELINE_PX = 2f
    const val RED_THRESHOLD = 60

    /** Half a pixel. */
    const val HALF_PX = 0.5f

    /** Wraps at 200 px (100 dp) into "Hello World", "Hello World", and "Hello". */
    const val LONG = "Hello World Hello World Hello"

    /** Texts whose widths have different fractions, so aligned lines start at different phases. */
    val ALIGNMENT_TEXTS = listOf("Hello World", "Hi", "W", "l1l", "Typography")
  }
}
