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
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Looper
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.CheckBox
import android.widget.CheckedTextView
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.DrawableAspect
import com.google.uiverification.aspect.ImageAspect
import com.google.uiverification.aspect.ImageFingerprint
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.ReportOnly
import com.google.uiverification.aspect.UnverifiedAspect
import com.google.uiverification.testing.RedInk
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Checks [ViewImageCapture] against the drawn pixels.
 *
 * Each scene is a View at (10 dp, 20 dp) in a white window. Images are red squares or a red ring,
 * so that the red pixels of a hardware rendering of the window are the image's ink: the captured
 * box must be that ink's box, within the one pixel that the edge pixels' faint red leaves out.
 * Density is 2 (xhdpi).
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ViewImageCaptureTest {

  private lateinit var activity: Activity

  @Before
  fun setUp() {
    val controller = Robolectric.buildActivity(Activity::class.java)
    controller.get().setTheme(android.R.style.Theme_Material_Light_NoActionBar)
    activity = controller.setup().get()
  }

  @Test
  fun imageView_imageIsWhereItsInkIs() {
    val image = imageView(square(Color.RED, 24)).apply { scaleType = ImageView.ScaleType.CENTER }

    val aspect = show(image, sizeDp = 48).image()

    // The 48 dp View is at (10 dp, 20 dp); a centered 24 dp square starts 12 dp inside it.
    assertThat(aspect.bounds).isEqualTo(dp(22, 32, 46, 56))
    assertThat(aspect.bounds).isEqualTo(redInk())
    assertThat(aspect.fingerprint.hex).isEqualTo("ff00".repeat(36))
  }

  @Test
  fun imageView_scaleTypeIsApplied() {
    val image =
      imageView(square(Color.RED, 24)).apply { scaleType = ImageView.ScaleType.FIT_CENTER }

    assertThat(show(image, sizeDp = 48).single().bounds).isEqualTo(dp(10, 20, 58, 68))
  }

  @Test
  fun imageView_curvedImageIsWhereItsInkIs() {
    val aspect = show(imageView(ring(Color.RED))).image()

    assertNear(aspect.bounds, redInk())
  }

  @Test
  fun transparentMarginsInsideTheDrawable_areNotInk() {
    val padded = InsetDrawable(square(Color.RED, 16), px(4))
    val image = imageView(padded).apply { scaleType = ImageView.ScaleType.CENTER }

    // The 24 dp drawable has a 16 dp square in its middle, centered in the 48 dp View.
    assertThat(show(image, sizeDp = 48).single().bounds).isEqualTo(dp(26, 36, 42, 52))
  }

  @Test
  fun backgroundUnderTheImage_isNotPartOfIt() {
    val plain = show(imageView(ring(Color.RED))).image()
    val overBlue = show(imageView(ring(Color.RED)).apply { setBackgroundColor(Color.BLUE) }).image()

    // The edge pixels' own colors are recovered from 8-bit renderings, within one level.
    assertThat(overBlue.fingerprint.maxDifference(plain.fingerprint)).isAtMost(1)
    assertThat(overBlue.bounds).isEqualTo(plain.bounds)
  }

  @Test
  fun tint_isPartOfTheImage() {
    val image =
      imageView(square(Color.WHITE, 24)).apply {
        imageTintList = ColorStateList.valueOf(Color.BLUE)
      }

    assertThat((show(image).image()).fingerprint.hex).isEqualTo("f00f".repeat(36))
  }

  @Test
  fun imageView_withABackgroundOnly_hasNoImage() {
    assertThat(show(ImageView(activity).apply { setBackgroundColor(Color.BLUE) }, 48)).isEmpty()
  }

  @Test
  fun imageView_whoseDrawableDrawsNothing_isUnverified() {
    val aspects = show(imageView(ColorDrawable(Color.TRANSPARENT)), sizeDp = 48)

    assertThat((aspects.single() as UnverifiedAspect).reason)
      .isEqualTo("image view draws nothing; its image may not load")
  }

  @OptIn(ReportOnly::class)
  @Test
  fun source_isWhatTheFirstAdapterThatKnowsNames() {
    val drawable = square(Color.RED, 24)
    val image = imageView(drawable)
    val root = place(image, sizeDp = 48)
    val unknown = ViewCaptureAdapter { emptyList() }
    val named =
      object : ViewCaptureAdapter {
        override fun capture(node: ViewNode) = emptyList<Aspect>()

        override fun imageSource(node: ViewNode, drawable: Drawable): String? =
          if (drawable === image.drawable) "url:https://example.com/a.png" else null
      }
    val second =
      object : ViewCaptureAdapter {
        override fun capture(node: ViewNode) = emptyList<Aspect>()

        override fun imageSource(node: ViewNode, drawable: Drawable) = "url:second"
      }

    val plain = ViewImageCapture.capture(node(root, image)).image()
    val sourced =
      ViewImageCapture.capture(node(root, image), listOf(unknown, named, second)).image()

    assertThat(plain.source).isNull()
    assertThat(sourced.source).isEqualTo("url:https://example.com/a.png")
    assertThat(sourced.copy(source = null)).isEqualTo(plain)
  }

  @Test
  fun compoundDrawable_isAnImageApartFromTheText() {
    val label =
      TextView(activity).apply {
        text = "Label"
        setTextColor(Color.BLACK)
        setCompoundDrawablesRelativeWithIntrinsicBounds(square(Color.RED, 24), null, null, null)
      }

    val aspect = show(label).image()

    assertThat(aspect.bounds).isEqualTo(redInk())
    assertThat(aspect.bounds.width).isEqualTo(px(24).toFloat())
    assertThat(aspect.fingerprint.hex).isEqualTo("ff00".repeat(36))
  }

  @Test
  fun compoundDrawables_onSeveralSides_areSeparateImages() {
    val label =
      TextView(activity).apply {
        text = "Label"
        setCompoundDrawablesRelativeWithIntrinsicBounds(
          square(Color.RED, 24),
          null,
          square(Color.BLUE, 16),
          null,
        )
      }

    val images = show(label).map { it as ImageAspect }

    assertThat(images.map { it.fingerprint.hex })
      .containsExactly("ff00".repeat(36), "f00f".repeat(36))
    assertThat(images[0].bounds.right).isLessThan(images[1].bounds.left)
  }

  @Test
  fun inkCutByAnAncestor_isCut() {
    val image = imageView(square(Color.RED, 48))
    val clip = FrameLayout(activity)
    clip.addView(image, FrameLayout.LayoutParams(px(48), px(48)).apply { topMargin = px(-24) })

    val aspect = show(clip, sizeDp = 48).image()

    assertThat(aspect.bounds).isEqualTo(dp(10, 20, 58, 44))
    assertThat(aspect.bounds).isEqualTo(redInk())
    assertThat(aspect.fingerprint.hex).isEqualTo("ff00".repeat(36))
  }

  @Test
  fun scaledAncestor_scalesTheBox() {
    val image = imageView(square(Color.RED, 24))
    val parent =
      FrameLayout(activity).apply {
        addView(image, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        pivotX = 0f
        pivotY = 0f
        scaleX = 2f
        scaleY = 2f
      }

    val aspect = show(parent, sizeDp = 48).single()

    assertThat(aspect.bounds).isEqualTo(dp(10, 20, 58, 68))
    assertThat(aspect.bounds).isEqualTo(redInk())
  }

  /**
   * A View turned by a multiple of 90 degrees, or mirrored, shows its image turned: the aspect is
   * the box of the turned ink, and its fingerprint is that of the turned pixels, the same as an
   * upright View that draws them, and not the same as the image drawn upright. A 24 x 8 dp image
   * whose left half is red, turned clockwise by 90 degrees around its center, is an 8 x 24 dp image
   * whose top half is red.
   */
  @Test
  fun turnedOrMirroredImage_isTheImageAsShown() {
    val upright = show(imageView(halves(24, 8, Color.RED, Color.BLUE, leftAndRight = true))).image()
    val cases =
      listOf(
        Turn(90f, 1f, 1f, halves(8, 24, Color.RED, Color.BLUE, leftAndRight = false)),
        Turn(180f, 1f, 1f, halves(24, 8, Color.BLUE, Color.RED, leftAndRight = true)),
        Turn(270f, 1f, 1f, halves(8, 24, Color.BLUE, Color.RED, leftAndRight = false)),
        Turn(0f, -1f, 1f, halves(24, 8, Color.BLUE, Color.RED, leftAndRight = true)),
        Turn(90f, -1f, 1f, halves(8, 24, Color.BLUE, Color.RED, leftAndRight = false)),
      )
    for (case in cases) {
      val shown = show(imageView(case.shown)).image()
      val turned =
        show(
            imageView(halves(24, 8, Color.RED, Color.BLUE, leftAndRight = true)).apply {
              rotation = case.degrees
              scaleX = case.scaleX
              scaleY = case.scaleY
            }
          )
          .image()
      val box =
        if (shown.bounds.width < upright.bounds.width) dp(18, 12, 26, 36) else upright.bounds

      assertThat(turned.bounds).isEqualTo(box)
      assertThat(turned.fingerprint).isEqualTo(shown.fingerprint)
      assertThat(turned.fingerprint).isNotEqualTo(upright.fingerprint)
    }
  }

  @Test
  fun quarterTurnedImage_coversItsTurnedInk() {
    val image =
      imageView(halves(24, 8, Color.RED, Color.WHITE, leftAndRight = true)).apply { rotation = 90f }

    val aspect = show(image).image()

    assertThat(aspect.bounds).isEqualTo(dp(18, 12, 26, 36))
    assertThat(redInk()).isEqualTo(dp(18, 12, 26, 24))
  }

  @Test
  fun rotatedImage_isUnverified() {
    val image = imageView(square(Color.RED, 24)).apply { rotation = 45f }

    assertThat((show(image).single() as UnverifiedAspect).reason)
      .isEqualTo("image is rotated by an angle that is not a multiple of 90 degrees")
  }

  /** A View turned by [degrees] clockwise and scaled, which shows [shown] upright. */
  private class Turn(val degrees: Float, val scaleX: Float, val scaleY: Float, val shown: Drawable)

  @Test
  fun drawableThatIgnoresColorFilters_isUnobservable_andItsFilterNotChanged() {
    val drawable = IgnoresColorFilter()
    val aspects = show(imageView(drawable))

    // Its getter does not return the filter that its setter was given, so the capture does not
    // recolor it. Hiding it by its alpha shows that it draws: only its pixels are unknown.
    val aspect = aspects.single() as UnverifiedAspect
    assertThat(aspect.reason)
      .isEqualTo("image draws but cannot be recolored through its public API")
    assertThat(aspect.unobservable).isTrue()
    assertThat(drawable.filterCalls).isEqualTo(0)
    assertThat(drawable.alpha).isEqualTo(255)
  }

  @Test
  fun drawableWithoutConstantStateOrAlphaGetter_isUnobservable_andNotChanged() {
    val drawable = NoStateNoAlphaGetter()
    val aspects = show(imageView(drawable))

    // Without mutating alpha or colorFilter, offscreen rendering observes that it draws ink while
    // keeping its pixels unobservable.
    val aspect = aspects.single() as UnverifiedAspect
    assertThat(aspect.reason)
      .isEqualTo("image draws but cannot be recolored through its public API")
    assertThat(aspect.unobservable).isTrue()
    assertThat(drawable.alphaCalls).isEqualTo(0)
  }

  @Test
  fun drawableWithoutConstantStateThatDrawsNothing_isAnImageViewThatDrawsNothing() {
    val drawable = IgnoresColorFilter().apply { alpha = 0 }
    val aspects = show(imageView(drawable))

    assertThat((aspects.single() as UnverifiedAspect).reason)
      .isEqualTo("image view draws nothing; its image may not load")
    assertThat(drawable.alpha).isEqualTo(0)
  }

  @Test
  fun drawableWithoutConstantState_keepsItsAlphaAndTheScreen() {
    val drawable = IgnoresColorFilter().apply { alpha = 128 }
    val image = imageView(drawable)
    val aspects = show(image)

    assertThat((aspects.single() as UnverifiedAspect).unobservable).isTrue()
    assertThat(drawable.alpha).isEqualTo(128)
  }

  @Test
  fun drawableThatChangesWhenDrawn_isUnverified() {
    val aspects = show(imageView(ChangesWhenDrawn()))

    assertThat((aspects.single() as UnverifiedAspect).reason)
      .isEqualTo("drawing the View without its image changed it")
  }

  @Test
  fun capture_restoresTheDrawableAndTheScreen() {
    val drawable = square(Color.RED, 24)
    val filter = PorterDuffColorFilter(Color.GREEN, PorterDuff.Mode.SRC_IN)
    drawable.alpha = 200
    drawable.colorFilter = filter
    val image = imageView(drawable)
    val root = place(image, sizeDp = null)
    val before = render(root)

    val aspect = ViewImageCapture.capture(node(root, image)).image()

    assertThat(drawable.alpha).isEqualTo(200)
    assertThat(drawable.colorFilter).isSameInstanceAs(filter)
    assertThat(render(root).sameAs(before)).isTrue()
    // Green at alpha 200: the filter and the alpha are part of the image.
    assertThat(aspect.fingerprint)
      .isEqualTo(ImageFingerprint.of(IntArray(4) { 0xC800FF00.toInt() }, 2, 2))
  }

  // Drawables.

  @Test
  fun background_isADrawableWhereItsInkIs() {
    val icon = View(activity).apply { background = square(Color.RED, 24) }

    val aspect = showAll(icon, sizeDp = 24).single() as DrawableAspect

    assertThat(aspect.bounds).isEqualTo(dp(10, 20, 34, 44))
    assertThat(aspect.bounds).isEqualTo(redInk())
    assertThat(aspect.fingerprint.hex).isEqualTo("ff00".repeat(36))
  }

  @Test
  fun imageAndBackground_areAnImageAndADrawable() {
    val image =
      imageView(square(Color.RED, 24)).apply {
        scaleType = ImageView.ScaleType.CENTER
        setBackgroundColor(Color.BLUE)
      }

    val aspects = showAll(image, sizeDp = 48)

    assertThat(aspects).hasSize(2)
    assertThat((aspects[0] as ImageAspect).bounds).isEqualTo(dp(22, 32, 46, 56))
    val background = aspects[1] as DrawableAspect
    assertThat(background.bounds).isEqualTo(dp(10, 20, 58, 68))
    // The background is drawn alone, so it is blue under the image too.
    assertThat(background.fingerprint.hex).isEqualTo("f00f".repeat(36))
  }

  @Test
  fun checkBoxButton_isADrawable() {
    val box =
      CheckBox(activity).apply {
        buttonDrawable = square(Color.RED, 24)
        buttonTintList = null
        background = null
      }

    val aspect = showAll(box).single() as DrawableAspect

    assertThat(aspect.bounds).isEqualTo(redInk())
    assertThat(aspect.fingerprint.hex).isEqualTo("ff00".repeat(36))
  }

  /** A `CheckedTextView` whose choice indicator is its `android:drawableRight`. */
  @Test
  fun choiceIndicatorOfACheckedTextView_isADrawable() {
    val row =
      CheckedTextView(activity).apply {
        text = "Folder"
        checkMarkDrawable = null
        background = null
        setCompoundDrawablesWithIntrinsicBounds(null, null, checkedRedOtherwiseBlue(), null)
        isChecked = true
      }

    val aspects = showAll(row)

    assertThat(aspects.filterIsInstance<ImageAspect>()).isEmpty()
    val glyph = aspects.filterIsInstance<DrawableAspect>().single()
    assertThat(glyph.fingerprint.hex).isEqualTo("ff00".repeat(36))
  }

  /**
   * A choose-folders row as a real app builds it: a `CheckBox` with `android:button="@null"` and
   * the theme's choice indicator as its `android:drawableRight`.
   */
  @Test
  fun choiceIndicatorOfACheckBoxWithoutButton_isADrawable() {
    val value = TypedValue()
    activity.theme.resolveAttribute(android.R.attr.listChoiceIndicatorMultiple, value, true)
    val row =
      CheckBox(activity).apply {
        text = "Tech News"
        buttonDrawable = null
        background = null
        setCompoundDrawablesWithIntrinsicBounds(
          null,
          null,
          activity.getDrawable(value.resourceId),
          null,
        )
      }

    val aspects = showAll(row)

    assertThat(aspects.filterIsInstance<ImageAspect>()).isEmpty()
    assertThat(aspects.filterIsInstance<DrawableAspect>()).hasSize(1)
  }

  /** The platform's own indicator, as `?android:attr/listChoiceIndicatorMultiple` resolves it. */
  @Test
  fun themeChoiceIndicatorOfACheckedTextView_isADrawable() {
    val value = TypedValue()
    activity.theme.resolveAttribute(android.R.attr.listChoiceIndicatorMultiple, value, true)
    val indicator = activity.getDrawable(value.resourceId)
    val row =
      CheckedTextView(activity).apply {
        text = "Folder"
        checkMarkDrawable = null
        background = null
        setCompoundDrawablesWithIntrinsicBounds(null, null, indicator, null)
      }

    val aspects = showAll(row)

    assertThat(aspects.filterIsInstance<ImageAspect>()).isEmpty()
    assertThat(aspects.filterIsInstance<UnverifiedAspect>()).isEmpty()
    assertThat(aspects.filterIsInstance<DrawableAspect>()).hasSize(1)
  }

  /** A TextView that cannot be checked shows an image, whatever its drawable does when checked. */
  @Test
  fun stateDrawableOfATextViewThatCannotBeChecked_isAnImage() {
    val label =
      TextView(activity).apply {
        text = "Folder"
        setCompoundDrawablesWithIntrinsicBounds(null, null, checkedRedOtherwiseBlue(), null)
      }

    assertThat(show(label).image().fingerprint.hex).isEqualTo("f00f".repeat(36))
  }

  /** An icon of a checkable row that looks the same checked or not is an image. */
  @Test
  fun iconOfACheckedTextView_isAnImage() {
    val row =
      CheckedTextView(activity).apply {
        text = "Folder"
        checkMarkDrawable = null
        background = null
        setCompoundDrawablesWithIntrinsicBounds(square(Color.RED, 24), null, null, null)
        isChecked = true
      }

    assertThat(show(row).image().fingerprint.hex).isEqualTo("ff00".repeat(36))
  }

  /** The check mark of a CheckedTextView is a drawable, like a CheckBox's button. */
  @Test
  fun checkMarkOfACheckedTextView_isADrawable() {
    val row =
      CheckedTextView(activity).apply {
        text = "Folder"
        checkMarkDrawable = square(Color.RED, 24)
        checkMarkTintList = null
        background = null
      }

    val aspects = showAll(row)

    assertThat(aspects.filterIsInstance<ImageAspect>()).isEmpty()
    assertThat(aspects.filterIsInstance<DrawableAspect>().single().fingerprint.hex)
      .isEqualTo("ff00".repeat(36))
  }

  /**
   * The last row of a list cut by the window's edge to a sliver. Its centered icon draws only below
   * the sliver: nothing of it is shown, which is not an image that did not load.
   */
  @Test
  fun imageDrawnOnlyWhereAncestorsClipIt_isNotReported() {
    val sliver = FrameLayout(activity)
    val image = imageView(square(Color.RED, 24)).apply { scaleType = ImageView.ScaleType.CENTER }
    sliver.addView(image, FrameLayout.LayoutParams(px(48), px(48)))
    val outer = FrameLayout(activity)
    outer.addView(sliver, FrameLayout.LayoutParams(px(48), px(5)))

    assertThat(show(outer)).isEmpty()
  }

  /** The same sliver over the icon's top shows part of it: an image, clipped to what is shown. */
  @Test
  fun imagePartlyShownByAncestors_isTheShownPart() {
    val sliver = FrameLayout(activity)
    val image = imageView(square(Color.RED, 24)).apply { scaleType = ImageView.ScaleType.CENTER }
    sliver.addView(image, FrameLayout.LayoutParams(px(48), px(48)))
    val outer = FrameLayout(activity)
    outer.addView(sliver, FrameLayout.LayoutParams(px(48), px(20)))

    assertThat(show(outer).image().bounds).isEqualTo(dp(22, 32, 46, 40))
  }

  /** Red when checked, blue otherwise, 24 dp square. */
  private fun checkedRedOtherwiseBlue(): Drawable =
    StateListDrawable().apply {
      addState(intArrayOf(android.R.attr.state_checked), square(Color.RED, 24))
      addState(intArrayOf(), square(Color.BLUE, 24))
    }

  @Test
  fun viewGroupBackground_isDrawnAloneWithoutItsChildren() {
    val group =
      FrameLayout(activity).apply {
        background = square(Color.RED, 24)
        addView(View(activity), FrameLayout.LayoutParams(px(8), px(8)))
      }

    val aspect = showAll(group, sizeDp = 24).single() as DrawableAspect

    assertThat(aspect.bounds).isEqualTo(dp(10, 20, 34, 44))
    assertThat(aspect.bounds).isEqualTo(redInk())
    assertThat(aspect.fingerprint.hex).isEqualTo("ff00".repeat(36))
  }

  @Test
  fun drawablesThatCannotBeObserved_areLeftOut() {
    assertThat(showAll(View(activity).apply { foreground = IgnoresColorFilter() }, 40)).isEmpty()
    assertThat(showAll(View(activity).apply { background = ChangesWhenDrawn() })).isEmpty()
    assertThat(showAll(View(activity).apply { background = ColorDrawable(Color.TRANSPARENT) }, 48))
      .isEmpty()
  }

  @Test
  fun drawableThatChangesWhenDrawn_makesTheImageUnverified() {
    // The background shows through the ring's hole.
    val image = imageView(ring(Color.RED)).apply { background = ChangesWhenDrawn() }

    assertThat((showAll(image).single() as UnverifiedAspect).reason)
      .isEqualTo("drawing the View without its image changed it")
  }

  // Harness.

  /** A drawable that draws red whatever color filter it is given. */
  private class IgnoresColorFilter : Drawable() {
    private val paint = Paint().apply { color = Color.RED }

    override fun draw(canvas: Canvas) {
      paint.alpha = alphaValue
      canvas.drawRect(bounds, paint)
    }

    private var alphaValue = 255

    override fun setAlpha(alpha: Int) {
      alphaValue = alpha
    }

    override fun getAlpha(): Int = alphaValue

    var filterCalls = 0

    override fun setColorFilter(colorFilter: ColorFilter?) {
      filterCalls++
    }

    override fun getIntrinsicWidth(): Int = 40

    override fun getIntrinsicHeight(): Int = 40

    @Deprecated("Deprecated in Java") override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
  }

  /**
   * A drawable without a constant state whose alpha getter is the default one, which returns 255
   * whatever the setter was given.
   */
  private class NoStateNoAlphaGetter : Drawable() {
    private val paint = Paint().apply { color = Color.RED }
    var alphaCalls = 0

    override fun draw(canvas: Canvas) {
      canvas.drawRect(bounds, paint)
    }

    override fun setAlpha(alpha: Int) {
      alphaCalls++
      paint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {}

    override fun getIntrinsicWidth(): Int = 40

    override fun getIntrinsicHeight(): Int = 40

    @Deprecated("Deprecated in Java") override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
  }

  /** A drawable that draws a lighter red each time it is drawn, as an animation would. */
  private class ChangesWhenDrawn : Drawable() {
    private val paint = Paint()
    private var red = 255
    private var colorFilter: ColorFilter? = null

    override fun draw(canvas: Canvas) {
      red -= 10
      paint.color = Color.rgb(red, 0, 0)
      paint.colorFilter = colorFilter
      canvas.drawRect(bounds, paint)
    }

    override fun setAlpha(alpha: Int) {
      paint.alpha = alpha
    }

    override fun getAlpha(): Int = paint.alpha

    override fun setColorFilter(colorFilter: ColorFilter?) {
      this.colorFilter = colorFilter
    }

    override fun getColorFilter(): ColorFilter? = colorFilter

    override fun getIntrinsicWidth(): Int = 40

    override fun getIntrinsicHeight(): Int = 40

    @Deprecated("Deprecated in Java") override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
  }

  private fun square(color: Int, sizeDp: Int): Drawable =
    GradientDrawable().apply {
      setColor(color)
      setSize(px(sizeDp), px(sizeDp))
    }

  /**
   * A [widthDp] x [heightDp] image whose first half is [first] and second half [second]: left and
   * right if [leftAndRight], otherwise top and bottom. It is drawn at its own pixels.
   */
  private fun halves(
    widthDp: Int,
    heightDp: Int,
    first: Int,
    second: Int,
    leftAndRight: Boolean,
  ): Drawable {
    val width = px(widthDp)
    val height = px(heightDp)
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    for (y in 0 until height) {
      for (x in 0 until width) {
        val isFirst = if (leftAndRight) x < width / 2 else y < height / 2
        bitmap.setPixel(x, y, if (isFirst) first else second)
      }
    }
    bitmap.density = activity.resources.displayMetrics.densityDpi
    return BitmapDrawable(activity.resources, bitmap)
  }

  private fun ring(color: Int): Drawable =
    GradientDrawable().apply {
      shape = GradientDrawable.OVAL
      setStroke(px(3), color)
      setSize(px(20), px(20))
    }

  private fun imageView(drawable: Drawable) =
    ImageView(activity).apply { setImageDrawable(drawable) }

  private fun px(dp: Int) = dp * 2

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

  /** The single aspect of this list, which must be an image. */
  private fun List<Aspect>.image(): ImageAspect {
    val aspect = single()
    check(aspect is ImageAspect) { "Not an image: $aspect" }
    return aspect
  }

  /**
   * Places [view] at (10 dp, 20 dp), [sizeDp] square or wrapping its content, in a white window.
   */
  private fun place(view: View, sizeDp: Int?): FrameLayout {
    val root = FrameLayout(activity).apply { setBackgroundColor(Color.WHITE) }
    val size = if (sizeDp == null) WRAP_CONTENT else px(sizeDp)
    root.addView(
      view,
      FrameLayout.LayoutParams(size, size).apply {
        leftMargin = px(10)
        topMargin = px(20)
      },
    )
    activity.setContentView(root)
    shadowOf(Looper.getMainLooper()).idle()
    // Robolectric does not draw; a capture runs on a screen that has been drawn (ScreenSettle),
    // which is when a View sets the bounds of its background.
    render(root).recycle()
    return root
  }

  /**
   * Shows [view] as [place] does and returns the images of every View of the screen, and what is
   * unverified, without the drawables.
   */
  private fun show(view: View, sizeDp: Int? = null): List<Aspect> {
    val root = place(view, sizeDp)
    val aspects = ArrayList<Aspect>()
    for (node in ViewTraversal.visibleNodes(root)) {
      for (aspect in ViewImageCapture.capture(node)) {
        if (aspect !is DrawableAspect) aspects += aspect
      }
    }
    return aspects
  }

  /**
   * Shows [view] as [place] does and returns every aspect of the Views of the screen other than the
   * white root, drawables included.
   */
  private fun showAll(view: View, sizeDp: Int? = null): List<Aspect> {
    val root = place(view, sizeDp)
    val aspects = ArrayList<Aspect>()
    for (node in ViewTraversal.visibleNodes(root)) {
      if (node.view !== root) aspects += ViewImageCapture.capture(node)
    }
    return aspects
  }

  private fun node(root: View, view: View): ViewNode =
    ViewTraversal.visibleNodes(root).single { it.view === view }

  private fun render(view: View): Bitmap {
    val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
    view.draw(Canvas(bitmap))
    return bitmap
  }

  /** The box of the red pixels of a hardware rendering of the window, in window pixels. */
  private fun redInk(): PxRect = RedInk.box(activity)

  private fun assertNear(actual: PxRect, expected: PxRect) {
    assertThat(actual.left).isWithin(1f).of(expected.left)
    assertThat(actual.top).isWithin(1f).of(expected.top)
    assertThat(actual.right).isWithin(1f).of(expected.right)
    assertThat(actual.bottom).isWithin(1f).of(expected.bottom)
  }
}
