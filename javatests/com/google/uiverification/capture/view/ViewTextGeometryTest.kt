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
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.TextAspect
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Captured text geometry is in window pixels, so it compares directly with the pixel sizes set
 * below. xhdpi gives a density of 2, so 20 sp is 40 px.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
class ViewTextGeometryTest {

  private lateinit var activity: Activity

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(Activity::class.java).setup().get()
  }

  @Test
  fun firstBaselineMatchesTextViewGetBaseline() {
    val view = textView("Hello")
    val aspect = capture(view, widthPx = 400, heightPx = 200)

    assertThat(aspect.firstBaseline).isEqualTo((windowTop(view) + view.baseline).toFloat())
    assertThat(aspect.lastBaseline).isEqualTo(aspect.firstBaseline)
    assertThat(aspect.lineCount).isEqualTo(1)
  }

  @Test
  fun leftAlignedTextStartsAtContentLeft() {
    val view = textView("Hello").apply { setPadding(24, 10, 0, 0) }
    val aspect = capture(view, widthPx = 400, heightPx = 200)

    assertThat(aspect.bounds.left).isEqualTo(windowLeft(view) + 24f)
  }

  @Test
  fun paddingMovesTextByThePadding() {
    val plain = capture(textView("Hello"), widthPx = 400, heightPx = 200)
    val padded = capture(textView("Hello").apply { setPadding(20, 30, 0, 0) }, 400, 200)

    assertThat(padded.bounds.left - plain.bounds.left).isEqualTo(20f)
    assertThat(padded.firstBaseline - plain.firstBaseline).isEqualTo(30f)
    assertThat(padded.bounds.width).isEqualTo(plain.bounds.width)
  }

  @Test
  fun compoundDrawableMovesTextRight() {
    val icon = ColorDrawable(Color.BLACK).apply { setBounds(0, 0, 48, 48) }
    val plain = capture(textView("Hello"), widthPx = 400, heightPx = 200)
    val withIcon =
      capture(
        textView("Hello").apply {
          setCompoundDrawables(icon, null, null, null)
          compoundDrawablePadding = 8
        },
        widthPx = 400,
        heightPx = 200,
      )

    assertThat(withIcon.bounds.left - plain.bounds.left).isEqualTo(56f)
  }

  @Test
  fun horizontallyCenteredText() {
    val view = textView("Hi").apply { gravity = Gravity.CENTER_HORIZONTAL }
    val aspect = capture(view, widthPx = 400, heightPx = 200)

    val viewCenter = windowLeft(view) + 200f
    assertThat((aspect.bounds.left + aspect.bounds.right) / 2f).isWithin(1f).of(viewCenter)
  }

  @Test
  fun endAlignedTextEndsAtContentRight() {
    val view =
      textView("Hi").apply {
        gravity = Gravity.END
        setPadding(0, 0, 20, 0)
      }
    val aspect = capture(view, widthPx = 400, heightPx = 200)

    assertThat(aspect.bounds.right).isWithin(1f).of(windowLeft(view) + 380f)
  }

  @Test
  fun verticalGravityMovesBaseline() {
    val top = capture(textView("Hi"), widthPx = 400, heightPx = 200)
    val centered = capture(textView("Hi").apply { gravity = Gravity.CENTER_VERTICAL }, 400, 200)

    assertThat(centered.firstBaseline).isGreaterThan(top.firstBaseline)
  }

  @Test
  fun multiLineBaselinesAreOneLineHeightApart() {
    val view = textView("one\ntwo\nthree")
    val aspect = capture(view, widthPx = 400, heightPx = 400)

    assertThat(aspect.lineCount).isEqualTo(3)
    assertThat(aspect.lastBaseline - aspect.firstBaseline).isWithin(1f).of(2f * view.lineHeight)
  }

  @Test
  fun lineSpacingExtraWidensBaselineGap() {
    val plain = capture(textView("one\ntwo"), widthPx = 400, heightPx = 400)
    val spaced =
      capture(textView("one\ntwo").apply { setLineSpacing(20f, 1f) }, widthPx = 400, heightPx = 400)

    val plainGap = plain.lastBaseline - plain.firstBaseline
    val spacedGap = spaced.lastBaseline - spaced.firstBaseline
    assertThat(spacedGap - plainGap).isWithin(0.01f).of(20f)
  }

  @Test
  fun includeFontPaddingDoesNotChangeLineGap() {
    val padded = capture(textView("one\ntwo"), widthPx = 400, heightPx = 400)
    val unpadded = capture(textView("one\ntwo").apply { includeFontPadding = false }, 400, 400)

    assertThat(unpadded.lastBaseline - unpadded.firstBaseline)
      .isWithin(0.01f)
      .of(padded.lastBaseline - padded.firstBaseline)
  }

  @Test
  fun emptyMiddleLineDoesNotAffectHorizontalExtent() {
    val view = textView("abc\n\nabc").apply { gravity = Gravity.CENTER_HORIZONTAL }
    val single = capture(textView("abc").apply { gravity = Gravity.CENTER_HORIZONTAL }, 400, 400)
    val aspect = capture(view, widthPx = 400, heightPx = 400)

    assertThat(aspect.bounds.left).isEqualTo(single.bounds.left)
    assertThat(aspect.bounds.right).isEqualTo(single.bounds.right)
  }

  @Test
  fun ellipsizedTextStaysWithinTheView() {
    val view =
      textView("This text is far too long to fit on one short line").apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
      }
    val aspect = capture(view, widthPx = 200, heightPx = 100)

    assertThat(aspect.lineCount).isEqualTo(1)
    assertThat(aspect.bounds.right).isAtMost(windowLeft(view) + 200f)
  }

  @Test
  fun boundsTopIsOneFontSizeAboveFirstBaseline() {
    val view = textView("Hello").apply { textSize = 20f }
    val aspect = capture(view, widthPx = 400, heightPx = 200)

    assertThat(aspect.bounds.top).isWithin(0.01f).of(aspect.firstBaseline - 40f)
    assertThat(aspect.bounds.bottom).isEqualTo(aspect.lastBaseline)
  }

  @Test
  fun zeroWidthTextDrawsNothing() {
    val view = textView("\u200B\u200B")
    val root = FrameLayout(activity)
    root.addView(view, FrameLayout.LayoutParams(400, 200))
    show(root)
    val node = ViewTraversal.visibleNodes(root).single { it.view === view }

    assertThat(ViewTextCapture.capture(node)).isNull()
  }

  @Test
  fun translationMovesText() {
    val plain = capture(textView("Hello"), widthPx = 400, heightPx = 200)
    val moved = capture(textView("Hello").apply { translationY = 40f }, 400, 200)

    assertThat(moved.firstBaseline - plain.firstBaseline).isEqualTo(40f)
  }

  private fun textView(text: String): TextView = TextView(activity).apply { this.text = text }

  private fun capture(view: TextView, widthPx: Int, heightPx: Int): TextAspect {
    val root = FrameLayout(activity)
    root.addView(view, FrameLayout.LayoutParams(widthPx, heightPx))
    show(root)
    val node = ViewTraversal.visibleNodes(root).single { it.view === view }
    return ViewTextCapture.capture(node) as TextAspect
  }

  private fun windowLeft(view: View): Int = IntArray(2).also { view.getLocationInWindow(it) }[0]

  private fun windowTop(view: View): Int = IntArray(2).also { view.getLocationInWindow(it) }[1]

  private fun show(root: View) {
    activity.setContentView(root)
    shadowOf(Looper.getMainLooper()).idle()
  }
}
