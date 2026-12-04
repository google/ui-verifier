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
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.DrawableAspect
import com.google.uiverification.aspect.ImageAspect
import com.google.uiverification.aspect.ImageFingerprint
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.UnverifiedAspect
import com.google.uiverification.testing.TestMainLooper
import com.google.uiverification.testing.cellAlpha
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Checks that [ViewImageCapture] applies the clip of a View's outline to its own image
 * (docs/image_capture.md, "The image's own clip").
 *
 * The renderer clips a View with `clipToOutline` to its outline; the software drawing of the
 * capture does not, so the capture masks the image itself. Each case draws a red square in a View
 * that clips to a round rectangle, and compares the captured fingerprint with the fingerprint of
 * the same square masked by an anti-aliased `DST_OUT` drawing of the outline, which is how a
 * Material `ShapeableImageView` masks its drawable and what the renderer shows. Robolectric's
 * software rendering of the window does not apply `clipToOutline`, so the mask is the reference,
 * not a screenshot. Runs at mdpi, xhdpi, and xxhdpi.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
open class ViewImageClipTest {

  private lateinit var activity: Activity
  private var density = 1f

  @Before
  fun setUp() {
    val controller = Robolectric.buildActivity(Activity::class.java)
    controller.get().setTheme(android.R.style.Theme_Material_Light_NoActionBar)
    activity = controller.setup().get()
    density = activity.resources.displayMetrics.density
  }

  @Test
  fun roundRectOutline_masksTheImage() {
    val image = clipped(imageView(square(Color.RED, SIZE_DP)), radius = px(8f))

    val aspect = show(image).image()

    assertThat(aspect.bounds).isEqualTo(dp(10, 20, 10 + SIZE_DP, 20 + SIZE_DP))
    assertThat(aspect.fingerprint.maxDifference(maskedSquare(px(8f)))).isAtMost(1)
    assertThat(aspect.fingerprint.cellAlpha(0, 0)).isLessThan(OPAQUE_CELL_ALPHA)
    assertThat(aspect.fingerprint.cellAlpha(MIDDLE, MIDDLE)).isEqualTo(OPAQUE_CELL_ALPHA)
  }

  @Test
  fun circleOutline_masksTheImage() {
    val radius = px(SIZE_DP.toFloat()) / 2
    val image = clipped(imageView(square(Color.RED, SIZE_DP)), radius)

    val aspect = show(image).image()

    assertThat(aspect.bounds).isEqualTo(dp(10, 20, 10 + SIZE_DP, 20 + SIZE_DP))
    assertThat(aspect.fingerprint.maxDifference(maskedSquare(radius))).isAtMost(1)
    assertThat(aspect.fingerprint.cellAlpha(0, 0)).isLessThan(HALF_CELL_ALPHA)
    // The mask changes the picture by far more than the tolerance of the diff.
    assertThat(aspect.fingerprint.maxDifference(ImageFingerprint(SQUARE))).isAtLeast(5)
  }

  @Test
  fun outlineWithoutClipToOutline_doesNotMaskTheImage() {
    val image =
      clipped(imageView(square(Color.RED, SIZE_DP)), px(8f)).apply { clipToOutline = false }

    assertThat(show(image).image().fingerprint.hex).isEqualTo(SQUARE)
  }

  @Test
  fun rectangleOutlineOfTheWholeView_changesNothing() {
    val image = clipped(imageView(square(Color.RED, SIZE_DP)), radius = 0f)

    assertThat(show(image).image().fingerprint.hex).isEqualTo(SQUARE)
  }

  @Test
  fun emptyOutline_changesNothing() {
    val image =
      imageView(square(Color.RED, SIZE_DP)).apply {
        outlineProvider =
          object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {}
          }
        clipToOutline = true
      }

    assertThat(show(image).image().fingerprint.hex).isEqualTo(SQUARE)
  }

  @Test
  fun pathOutline_makesTheImageUnverified() {
    val image =
      imageView(square(Color.RED, SIZE_DP)).apply {
        outlineProvider =
          object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
              val path = Path()
              path.moveTo(0f, 0f)
              path.lineTo(view.width.toFloat(), 0f)
              path.lineTo(0f, view.height.toFloat())
              path.close()
              @Suppress("DEPRECATION") outline.setConvexPath(path)
            }
          }
        clipToOutline = true
      }

    val aspect = show(image).single()

    assertThat(aspect).isInstanceOf(UnverifiedAspect::class.java)
    assertThat((aspect as UnverifiedAspect).reason)
      .isEqualTo("image is clipped by an outline that cannot be read")
  }

  @Test
  fun backgroundOfAClippedView_isMaskedToo() {
    val view = clipped(View(activity).apply { background = square(Color.RED, SIZE_DP) }, px(8f))

    val drawable = show(view).single()

    assertThat(drawable).isInstanceOf(DrawableAspect::class.java)
    assertThat((drawable as DrawableAspect).fingerprint.maxDifference(maskedSquare(px(8f))))
      .isAtMost(1)
  }

  // Scenes.

  private fun imageView(drawable: Drawable): ImageView =
    ImageView(activity).apply {
      setImageDrawable(drawable)
      scaleType = ImageView.ScaleType.FIT_XY
    }

  /** [view] clipped to a round rectangle of [radius] px over its whole area. */
  private fun <T : View> clipped(view: T, radius: Float): T = view.apply {
    outlineProvider =
      object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
          outline.setRoundRect(0, 0, view.width, view.height, radius)
        }
      }
    clipToOutline = true
  }

  private fun square(color: Int, sizeDp: Int): Drawable =
    GradientDrawable().apply {
      setColor(color)
      setSize(px(sizeDp), px(sizeDp))
    }

  /**
   * The fingerprint of a red square of [SIZE_DP] masked by a round rectangle of [radius] px, drawn
   * as `ShapeableImageView` draws its mask: the inverse of the path with an anti-aliased `DST_OUT`
   * paint.
   */
  private fun maskedSquare(radius: Float): ImageFingerprint {
    val size = px(SIZE_DP)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    bitmap.eraseColor(Color.RED)
    val path = Path()
    path.addRoundRect(
      RectF(0f, 0f, size.toFloat(), size.toFloat()),
      radius,
      radius,
      Path.Direction.CW,
    )
    path.fillType = Path.FillType.INVERSE_WINDING
    val clear = Paint(Paint.ANTI_ALIAS_FLAG)
    clear.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
    Canvas(bitmap).drawPath(path, clear)
    val pixels = IntArray(size * size)
    bitmap.getPixels(pixels, 0, size, 0, 0, size, size)
    bitmap.recycle()
    return ImageFingerprint.of(pixels, size, size)
  }

  // Capture.

  /** Shows [view] at (10 dp, 20 dp) in a white window and returns its images and drawables. */
  private fun show(view: View): List<Aspect> {
    val root = FrameLayout(activity).apply { setBackgroundColor(Color.WHITE) }
    root.addView(
      view,
      FrameLayout.LayoutParams(px(SIZE_DP), px(SIZE_DP)).apply {
        leftMargin = px(10)
        topMargin = px(20)
      },
    )
    activity.setContentView(root)
    TestMainLooper.idle()
    // Robolectric does not draw; a capture runs on a screen that has been drawn (ScreenSettle),
    // which is when a View sets the bounds of its background.
    root.draw(Canvas(Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)))
    val node = ViewTraversal.visibleNodes(root).single { it.view === view }
    return ViewImageCapture.capture(node)
  }

  private fun List<Aspect>.image(): ImageAspect {
    val aspect = single()
    check(aspect is ImageAspect) { "Not an image: $aspect" }
    return aspect
  }

  private fun px(dp: Int): Int = (dp * density).toInt()

  private fun px(dp: Float): Float = dp * density

  /** A rectangle in dp from the top left of the window's content, in window pixels. */
  private fun dp(left: Int, top: Int, right: Int, bottom: Int): PxRect {
    val origin = IntArray(2)
    activity.findViewById<View>(android.R.id.content).getLocationInWindow(origin)
    return PxRect.of(
      origin[0] + px(left),
      origin[1] + px(top),
      origin[0] + px(right),
      origin[1] + px(bottom),
    )
  }

  private companion object {
    const val SIZE_DP = 40

    /** Maximum alpha level (0..15) of a 4-bit fingerprint cell when fully opaque. */
    const val OPAQUE_CELL_ALPHA = 15

    /** Half of the 16 alpha levels of a fingerprint cell, exceeded only when mostly covered. */
    const val HALF_CELL_ALPHA = 8

    /**
     * A row or column in the middle of the fingerprint's 6 x 6 grid, which has no single center
     * cell: cell (2, 2) is the top left of the four cells around the center.
     */
    const val MIDDLE = 2

    /** The fingerprint of an opaque red square. */
    val SQUARE = "ff00".repeat(36)
  }
}
