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

package com.google.uiverification.capture

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.DrawableWrapper
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.LevelListDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.ImageAspect
import com.google.uiverification.aspect.UnverifiedAspect
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Checks that capturing the images of a screen leaves the app's Views and drawables as they were:
 * the screen draws the same pixels after the capture, every drawable that draws keeps its color
 * filter and alpha, and the image is captured, not unverified. The scenes are the image idioms of
 * an `ImageView` with a color filter or a tint list, over drawables that hold other drawables
 * (`StateListDrawable`, `LevelListDrawable`, `LayerDrawable`) and over drawables that draw
 * themselves (`VectorDrawable`, `BitmapDrawable`).
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ViewImageRestoreTest {

  private lateinit var activity: Activity

  @Before
  fun setUp() {
    val controller = Robolectric.buildActivity(Activity::class.java)
    controller.get().setTheme(android.R.style.Theme_Material_Light_NoActionBar)
    activity = controller.setup().get()
  }

  /**
   * A star `ImageView` whose source is a selector of two images, tinted with
   * `ImageView.setColorFilter`: the selector does not report the filter that it passed to its
   * current image, so restoring the selector's own filter would clear the image's.
   */
  @Test
  fun selectorWithAColorFilter_keepsItsFilter_andItsImageIsCaptured() {
    val selector =
      StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_selected), square(Color.RED))
        addState(intArrayOf(), vector())
      }
    val image =
      ImageView(activity).apply {
        setImageDrawable(selector)
        isSelected = false
        setColorFilter(PURPLE)
      }

    assertCaptureLeavesItAsItWas("selector with a color filter", image)
  }

  @Test
  fun imageIdioms_keepTheirPixelsAndState_andTheirImagesAreCaptured() {
    val drawables =
      listOf<Pair<String, () -> Drawable>>(
        "StateListDrawable" to
          {
            StateListDrawable().apply {
              addState(intArrayOf(android.R.attr.state_selected), square(Color.RED))
              addState(intArrayOf(), vector())
            }
          },
        "LevelListDrawable" to
          {
            LevelListDrawable().apply {
              addLevel(0, 0, vector())
              addLevel(1, 1, square(Color.RED))
            }
          },
        "LayerDrawable" to { LayerDrawable(arrayOf(square(Color.RED), vector())) },
        "VectorDrawable" to { vector() },
        "BitmapDrawable" to { bitmap() },
      )
    val styles =
      listOf<Pair<String, (ImageView) -> Unit>>(
        "color filter" to { it.setColorFilter(PURPLE) },
        "tint list" to { it.imageTintList = ColorStateList.valueOf(PURPLE) },
        "color filter and tint list" to
          {
            it.imageTintList = ColorStateList.valueOf(Color.BLUE)
            it.setColorFilter(PURPLE)
          },
      )
    val failures = ArrayList<String>()
    for ((drawableName, drawable) in drawables) {
      for ((styleName, style) in styles) {
        val image = ImageView(activity).apply { setImageDrawable(drawable()) }
        style(image)
        for (change in captureChanges(image)) failures += "$drawableName with $styleName: $change"
      }
    }
    assertThat(failures).isEmpty()
  }

  private fun assertCaptureLeavesItAsItWas(scene: String, image: ImageView) {
    assertWithMessage(scene).that(captureChanges(image)).isEmpty()
  }

  /** What capturing a screen with [image] changed, or why its image was not captured. */
  private fun captureChanges(image: ImageView): List<String> {
    val root = FrameLayout(activity).apply { setBackgroundColor(Color.WHITE) }
    root.addView(image, FrameLayout.LayoutParams(px(48), px(48)))
    activity.setContentView(root)
    shadowOf(Looper.getMainLooper()).idle()
    val decor = activity.window.decorView
    val before = render(decor)
    val stateBefore = drawnState(image.drawable)

    val aspects = ScreenCapture.capture(decor).state.aspects

    val after = render(decor)
    val stateAfter = drawnState(image.drawable)
    val changes = ArrayList<String>()
    if (!after.sameAs(before)) changes += "pixels changed"
    if (stateAfter != stateBefore) changes += "drawables changed: $stateBefore -> $stateAfter"
    for (aspect in aspects) {
      if (aspect is UnverifiedAspect) changes += "unverified: ${aspect.reason}"
    }
    if (aspects.filterIsInstance<ImageAspect>().size != 1) changes += "not one image"
    before.recycle()
    after.recycle()
    return changes
  }

  /** The color filter and alpha of a drawable that draws. */
  private class DrawnState(val drawable: Drawable, val filter: Any?, val alpha: Int) {
    override fun equals(other: Any?): Boolean =
      other is DrawnState &&
        other.drawable === drawable &&
        other.filter === filter &&
        other.alpha == alpha

    override fun hashCode(): Int = System.identityHashCode(drawable)

    override fun toString(): String =
      "${drawable.javaClass.simpleName}(filter=$filter, alpha=$alpha)"
  }

  /** The drawables that draw for [drawable], through the drawables that hold others. */
  private fun drawnState(drawable: Drawable): List<DrawnState> {
    val current = drawable.current
    val wrapped = (drawable as? DrawableWrapper)?.drawable
    return when {
      current !== drawable -> drawnState(current)
      drawable is LayerDrawable -> {
        (0 until drawable.numberOfLayers).flatMap { drawnState(drawable.getDrawable(it)) }
      }
      wrapped != null -> drawnState(wrapped)
      else -> listOf(DrawnState(drawable, drawable.colorFilter, drawable.alpha))
    }
  }

  private fun vector(): Drawable =
    checkNotNull(activity.getDrawable(R.drawable.ic_star)) { "No star drawable" }.mutate()

  private fun square(color: Int): Drawable =
    GradientDrawable().apply {
      setColor(color)
      setSize(px(24), px(24))
    }

  private fun bitmap(): Drawable {
    val size = px(24)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    for (y in 0 until size) {
      for (x in 0 until size) bitmap.setPixel(x, y, if (x < y) Color.RED else Color.TRANSPARENT)
    }
    bitmap.density = activity.resources.displayMetrics.densityDpi
    return BitmapDrawable(activity.resources, bitmap)
  }

  private fun render(view: View): Bitmap {
    val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
    view.draw(Canvas(bitmap))
    return bitmap
  }

  private fun px(dp: Int) = dp * 2

  private companion object {
    const val PURPLE = 0xFF6750A4.toInt()
  }
}
