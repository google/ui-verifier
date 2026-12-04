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

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Looper
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageButton
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.imageview.ShapeableImageView
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.shape.RelativeCornerSize
import com.google.android.material.shape.ShapeAppearanceModel
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.DrawableAspect
import com.google.uiverification.aspect.ImageAspect
import com.google.uiverification.aspect.ImageFingerprint
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.UnverifiedAspect
import com.google.uiverification.capture.view.ViewCaptureAdapter
import com.google.uiverification.capture.view.ViewImageCapture
import com.google.uiverification.capture.view.ViewTraversal
import com.google.uiverification.testing.RedInk
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Checks the images of Material widgets that [ViewImageCapture] observes: the `MaterialButton`
 * icon, which is a compound drawable, and the `Chip` icons that [ChipIcons] names.
 *
 * Icons are red squares on the Material 3 widgets, whose backgrounds and texts are not red, so the
 * red pixels of a hardware rendering are the icon's ink. Density is 2 (xhdpi).
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MaterialImageCaptureTest {

  private lateinit var activity: Activity

  @Before
  fun setUp() {
    val controller = Robolectric.buildActivity(Activity::class.java)
    controller.get().setTheme(R.style.Theme_Material3_Light_NoActionBar)
    activity = controller.setup().get()
  }

  @Test
  fun materialButtonIcon_isAnImageWithoutTheButtonBehindIt() {
    val button =
      MaterialButton(activity).apply {
        text = "Star"
        icon = square(Color.WHITE, 18)
        iconTint = ColorStateList.valueOf(Color.RED)
      }

    val image = images(button, emptyList()).single() as ImageAspect

    assertThat(image.bounds).isEqualTo(redInk())
    assertThat(image.bounds.width).isEqualTo(px(18).toFloat())
    assertThat(image.fingerprint.hex).isEqualTo("ff00".repeat(36))
  }

  @Test
  fun chipIcon_isFoundThroughTheAdapter() {
    val chip =
      Chip(activity).apply {
        text = "Assist"
        chipIcon = square(Color.RED, 18)
      }

    val image = images(chip).single() as ImageAspect

    assertThat(image.bounds).isEqualTo(redInk())
    assertThat(image.fingerprint.hex).isEqualTo("ff00".repeat(36))
    assertThat(images(chip, emptyList())).isEmpty()
  }

  @Test
  fun hiddenChipIcon_isNotAnImage() {
    val chip =
      Chip(activity).apply {
        text = "Assist"
        chipIcon = square(Color.RED, 18)
        isChipIconVisible = false
      }

    assertThat(images(chip)).isEmpty()
  }

  @Test
  fun checkedIcon_isAnImageOnlyWhileTheChipIsChecked() {
    for (checked in UNCHECKED_AND_CHECKED) {
      val chip =
        Chip(activity, null, R.attr.chipStyle).apply {
          text = "Filter"
          isCheckable = true
          checkedIcon = square(Color.RED, 18)
          isCheckedIconVisible = true
          isChecked = checked
        }

      val images = images(chip)

      if (checked) {
        assertThat((images.single() as ImageAspect).bounds).isEqualTo(redInk())
      } else {
        assertThat(images).isEmpty()
      }
    }
  }

  @Test
  fun closeIcon_isAnImageAfterTheText() {
    val chip =
      Chip(activity).apply {
        text = "Input"
        chipIcon = square(Color.BLUE, 18)
        closeIcon = square(Color.WHITE, 18)
        // The Material 3 close icon is tinted; the tint is part of the image.
        closeIconTint = ColorStateList.valueOf(Color.RED)
        isCloseIconVisible = true
      }

    val images = images(chip).map { it as ImageAspect }

    assertThat(images.map { it.fingerprint.hex })
      .containsExactly("f00f".repeat(36), "ff00".repeat(36))
    val close = images.single { it.fingerprint.hex == "ff00".repeat(36) }
    assertThat(close.bounds).isEqualTo(redInk())
    assertThat(close.bounds.left).isGreaterThan(images.single { it !== close }.bounds.right)
  }

  /**
   * A vector icon that shows a rendering made for another size has unobservable pixels
   * (docs/image_capture.md, "When an image is unverified"): the diff checks only that an image is
   * drawn there.
   *
   * Drawn first at 24 dp by an `ImageButton`, the star resource's rendering is then reused when the
   * chip draws its own star at 18 dp: the chip shows that rendering resampled, with soft edges, and
   * the renderings under the capture's color filters do not match it pixel for pixel. No other test
   * of this class draws the star, so the `ImageButton` draws it first.
   */
  @Test
  fun vectorIconShowingTheRenderingOfAnotherSize_hasUnobservablePixels() {
    val other = ImageButton(activity).apply { setImageResource(R.drawable.ic_star) }
    check(images(other, emptyList()).single() is ImageAspect)
    val chip = filterChip { setCheckedIconResource(R.drawable.ic_star) }

    val aspect = images(chip).single() as UnverifiedAspect

    assertThat(aspect.reason).isEqualTo("image does not draw as its color filters predict")
    assertThat(aspect.unobservable).isTrue()
  }

  private fun filterChip(setup: Chip.() -> Unit): Chip =
    Chip(activity, null, R.attr.chipStyle).apply {
      text = "Filter"
      isCheckable = true
      isCheckedIconVisible = true
      setup()
      isChecked = true
    }

  @Test
  fun materialSwitchThumbIcon_isADrawableFoundThroughTheAdapter() {
    val switch =
      MaterialSwitch(activity).apply {
        thumbIconDrawable = square(Color.WHITE, 16)
        // The switch tints its thumb icon; the tint is part of the drawable.
        thumbIconTintList = ColorStateList.valueOf(Color.RED)
        isChecked = true
      }

    val all = capture(switch, MaterialAdapters.ALL)
    val red =
      all.filterIsInstance<DrawableAspect>().filter { it.fingerprint.hex == "ff00".repeat(36) }
    check(red.size == 1) { "$all" }

    assertThat(red.single().bounds).isEqualTo(redInk())
    assertThat(images(switch)).isEmpty()
  }

  /**
   * A `ShapeableImageView` masks its drawable in `onDraw` with an anti-aliased path, which the
   * software drawing of the capture sees, so the capture applies no clip of its own
   * (docs/image_capture.md, "The image's own clip"): the image is the masked drawable.
   */
  @Test
  fun shapeableImageView_imageIsTheDrawableMaskedByItsShape() {
    val image =
      ShapeableImageView(activity).apply {
        shapeAppearanceModel =
          ShapeAppearanceModel.builder().setAllCornerSizes(RelativeCornerSize(0.5f)).build()
        setImageDrawable(square(Color.RED, 40))
        layoutParams = FrameLayout.LayoutParams(px(40), px(40))
      }

    val aspect = images(image, emptyList()).single() as ImageAspect

    assertThat(aspect.bounds).isEqualTo(redInk())
    assertThat(aspect.fingerprint.maxDifference(maskedSquare(px(40), px(40) / 2f))).isAtMost(1)
    assertThat(aspect.fingerprint.hex[0]).isLessThan('8')
  }

  /**
   * The fingerprint of a red square of [size] px masked by a round rectangle of [radius] px drawn
   * as `ShapeableImageView` draws its mask: the inverse of the path with an anti-aliased `DST_OUT`
   * paint.
   */
  private fun maskedSquare(size: Int, radius: Float): ImageFingerprint {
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

  private fun square(color: Int, sizeDp: Int): Drawable =
    GradientDrawable().apply {
      setColor(color)
      setSize(px(sizeDp), px(sizeDp))
    }

  private fun px(dp: Int) = dp * 2

  /**
   * Shows [view] at (10 dp, 20 dp) in a white window and returns the images of every View, and what
   * is unverified, without the drawables.
   */
  private fun images(
    view: View,
    adapters: List<ViewCaptureAdapter> = MaterialAdapters.ALL,
  ): List<Aspect> = capture(view, adapters).filter { it !is DrawableAspect }

  /** Shows [view] as [images] does and returns every aspect of every View. */
  private fun capture(view: View, adapters: List<ViewCaptureAdapter>): List<Aspect> {
    (view.parent as? FrameLayout)?.removeView(view)
    val root = FrameLayout(activity).apply { setBackgroundColor(Color.WHITE) }
    root.addView(
      view,
      FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
        leftMargin = px(10)
        topMargin = px(20)
      },
    )
    activity.setContentView(root)
    shadowOf(Looper.getMainLooper()).idle()
    val aspects = ArrayList<Aspect>()
    for (node in ViewTraversal.visibleNodes(root)) {
      aspects += ViewImageCapture.capture(node, adapters)
    }
    return aspects
  }

  /** The box of the red pixels of a hardware rendering of the window, in window pixels. */
  private fun redInk(): PxRect = RedInk.box(activity)

  private companion object {
    /** The unchecked state, then the checked state. */
    val UNCHECKED_AND_CHECKED = listOf(false, true)
  }
}
