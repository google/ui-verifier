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
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.View
import android.widget.FrameLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import kotlin.math.roundToInt
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Checks against real pixels when an offscreen layer cuts off descendants drawn outside a View, and
 * that [ViewTraversal] reports only the part that is left.
 *
 * Every scene has a root that does not clip its children, so without a layer a child placed outside
 * its parent is drawn. Pixels come from hardware rendering ([PixelCopy] of the window), which is
 * how devices draw; one test also records how software rendering differs. Sizes, and the reported
 * bounds, are in pixels. See `docs/visibility_capture.md`, "Experiment: offscreen layers".
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ViewTraversalLayerPixelTest {

  private lateinit var activity: Activity

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(Activity::class.java).setup().get()
  }

  // The child is 50x50 at x = 80..130 in a 100x100 parent, so x = 100..130 is outside the parent.

  @Test
  fun withoutLayerChildOutsideParentIsDrawn() {
    val scene = overflowingChild { _, _ -> }

    assertThat(scene.isRed(99, 25)).isTrue()
    assertThat(scene.isRed(100, 25)).isTrue()
    assertThat(scene.childVisibleWidthPx()).isEqualTo(50f)
  }

  @Test
  fun parentAlphaCutsChildAtParentEdge() {
    val scene = overflowingChild { parent, _ -> parent.alpha = 0.5f }

    assertThat(scene.isRed(99, 25)).isTrue()
    assertThat(scene.isRed(100, 25)).isFalse()
    assertThat(scene.childVisibleWidthPx()).isEqualTo(20f)
  }

  @Test
  fun parentTransitionAlphaCutsChildAtParentEdge() {
    val scene = overflowingChild { parent, _ -> parent.transitionAlpha = 0.5f }

    assertThat(scene.isRed(99, 25)).isTrue()
    assertThat(scene.isRed(100, 25)).isFalse()
    assertThat(scene.childVisibleWidthPx()).isEqualTo(20f)
  }

  @Test
  fun parentAlphaWithoutOverlappingRenderingDoesNotCutChild() {
    val scene = overflowingChild { parent, _ ->
      parent.alpha = 0.5f
      parent.forceHasOverlappingRendering(false)
    }

    assertThat(scene.isRed(115, 25)).isTrue()
    assertThat(scene.childVisibleWidthPx()).isEqualTo(50f)
  }

  @Test
  fun softwareRenderingCutsChildEvenWithoutOverlappingRendering() {
    // Records where software rendering differs from hardware rendering. The traversal follows
    // hardware rendering, so it still reports the whole child.
    val scene = overflowingChild { parent, _ ->
      parent.alpha = 0.5f
      parent.forceHasOverlappingRendering(false)
    }

    assertThat(scene.isRedInSoftware(99, 25)).isTrue()
    assertThat(scene.isRedInSoftware(100, 25)).isFalse()
    assertThat(scene.childVisibleWidthPx()).isEqualTo(50f)
  }

  @Test
  fun hardwareLayerTypeCutsChildAtFullAlpha() {
    val scene = overflowingChild { parent, _ ->
      parent.setLayerType(View.LAYER_TYPE_HARDWARE, null)
    }

    assertThat(scene.isRed(99, 25)).isTrue()
    assertThat(scene.isRed(100, 25)).isFalse()
    assertThat(scene.childVisibleWidthPx()).isEqualTo(20f)
  }

  @Test
  fun softwareLayerTypeCutsChildAtFullAlpha() {
    val scene = overflowingChild { parent, _ ->
      parent.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
    }

    assertThat(scene.isRed(99, 25)).isTrue()
    assertThat(scene.isRed(100, 25)).isFalse()
    assertThat(scene.childVisibleWidthPx()).isEqualTo(20f)
  }

  @Test
  fun childsOwnAlphaDoesNotCutTheChild() {
    // The child's own buffer is as large as the child, and the child draws only inside itself.
    val scene = overflowingChild { _, child -> child.alpha = 0.5f }

    assertThat(scene.isRed(115, 25)).isTrue()
    assertThat(scene.childVisibleWidthPx()).isEqualTo(50f)
  }

  @Test
  fun layerOnChildDoesNotCutTheChild() {
    val scene = overflowingChild { _, child -> child.setLayerType(View.LAYER_TYPE_HARDWARE, null) }

    assertThat(scene.isRed(115, 25)).isTrue()
    assertThat(scene.childVisibleWidthPx()).isEqualTo(50f)
  }

  @Test
  fun parentAlphaCutsGrandchild() {
    // root (no clip) > parent (alpha 0.5, no clip) > 50x50 middle > grandchild at x = 80..130.
    val root = frame().apply { clipChildren = false }
    val parent =
      frame().apply {
        clipChildren = false
        alpha = 0.5f
      }
    val middle = frame()
    val grandchild = red()
    middle.addView(grandchild, FrameLayout.LayoutParams(50, 50))
    grandchild.translationX = 80f
    parent.addView(middle, FrameLayout.LayoutParams(50, 50))
    root.addView(parent, FrameLayout.LayoutParams(100, 100))
    val scene = show(root, grandchild)

    assertThat(scene.isRed(99, 25)).isTrue()
    assertThat(scene.isRed(100, 25)).isFalse()
    assertThat(scene.childVisibleWidthPx()).isEqualTo(20f)
  }

  @Test
  fun ancestorLayerCutsAtTheAncestorsEdgeNotTheParents() {
    // root (no clip) > 200x200 ancestor (alpha 0.5, no clip) > 100x100 parent > child at 80..130.
    val root = frame().apply { clipChildren = false }
    val ancestor =
      frame().apply {
        clipChildren = false
        alpha = 0.5f
      }
    val parent = frame()
    val child = red()
    parent.addView(child, FrameLayout.LayoutParams(50, 50))
    child.translationX = 80f
    ancestor.addView(parent, FrameLayout.LayoutParams(100, 100))
    root.addView(ancestor, FrameLayout.LayoutParams(200, 200))
    val scene = show(root, child)

    assertThat(scene.isRed(115, 25)).isTrue()
    assertThat(scene.childVisibleWidthPx()).isEqualTo(50f)
  }

  @Test
  fun parentAlphaCutsChildOnTheLeftSide() {
    // The parent covers x = 100..200 and the child x = 70..120.
    val scene = overflowingChild { parent, child ->
      parent.alpha = 0.5f
      parent.translationX = 100f
      child.translationX = -30f
    }

    assertThat(scene.isRed(99, 25)).isFalse()
    assertThat(scene.isRed(100, 25)).isTrue()
    assertThat(scene.childVisibleWidthPx()).isEqualTo(20f)
  }

  @Test
  fun layerFollowsTheParentsScrollPosition() {
    // The child is at x = 120..170 in the parent's content; scrolling by 40 shows it at 80..130.
    val scene = overflowingChild { parent, child ->
      parent.alpha = 0.5f
      parent.scrollX = 40
      child.translationX = 120f
    }

    assertThat(scene.isRed(99, 25)).isTrue()
    assertThat(scene.isRed(100, 25)).isFalse()
    assertThat(scene.childVisibleWidthPx()).isEqualTo(20f)
  }

  // Transformed layers. The cut follows the View as drawn, after its scale and rotation.

  @Test
  fun scaledParentLayerCutsAtTheScaledEdge() {
    // Scaled by 0.5 from its left edge, the parent covers x = 0..50 and the child x = 40..65.
    val scene = overflowingChild { parent, _ ->
      parent.alpha = 0.5f
      parent.pivotX = 0f
      parent.pivotY = 0f
      parent.scaleX = 0.5f
    }

    assertThat(scene.isRed(49, 25)).isTrue()
    assertThat(scene.isRed(50, 25)).isFalse()
    assertThat(scene.childVisibleWidthPx()).isEqualTo(10f)
  }

  @Test
  fun rotatedParentLayerCutsAtTheRotatedEdge() {
    // Rotated by 90 degrees around its center, the parent still covers 0..100 x 0..100, and the
    // child moves to x = 50..100, y = 80..130.
    val scene = overflowingChild { parent, _ ->
      parent.alpha = 0.5f
      parent.rotation = 90f
    }

    assertThat(scene.isRed(75, 99)).isTrue()
    assertThat(scene.isRed(75, 100)).isFalse()
    assertThat(scene.childVisibleRectPx()).isEqualTo(Rect(50, 80, 100, 100))
  }

  @Test
  fun obliquelyRotatedParentLayerIsApproximatedByItsBoundingBox() {
    // At 45 degrees the cut is a rotated square; the traversal uses its bounding box, so it
    // reports everything that is drawn and some area that is not.
    val scene = overflowingChild { parent, _ ->
      parent.alpha = 0.5f
      parent.rotation = 45f
    }

    val drawn = scene.redBoxPx()
    val reported = scene.childVisibleRectPx()
    assertThat(reported.contains(drawn)).isTrue()
    assertThat(reported.bottom - drawn.bottom).isGreaterThan(10)
  }

  private inner class Scene(val root: FrameLayout, val target: View) {
    private val hardware: Bitmap = hardwareScreenshot()
    private val rootLocation = IntArray(2).also { root.getLocationInWindow(it) }

    /** Whether the red child was drawn at ([x], [y]) of the root, at any opacity. */
    fun isRed(x: Int, y: Int): Boolean =
      isRedPixel(hardware.getPixel(rootLocation[0] + x, rootLocation[1] + y))

    fun isRedInSoftware(x: Int, y: Int): Boolean {
      val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
      root.draw(Canvas(bitmap))
      return isRedPixel(bitmap.getPixel(x, y))
    }

    fun childVisibleWidthPx(): Float = childNode().visibleBounds.width

    /** The child's reported visible part, in pixels relative to the root. */
    fun childVisibleRectPx(): Rect {
      val bounds = childNode().visibleBounds
      return Rect(
        bounds.left.roundToInt() - rootLocation[0],
        bounds.top.roundToInt() - rootLocation[1],
        bounds.right.roundToInt() - rootLocation[0],
        bounds.bottom.roundToInt() - rootLocation[1],
      )
    }

    /** The bounding box of all red pixels in the root, right and bottom exclusive. */
    fun redBoxPx(): Rect {
      val box = Rect()
      for (y in 0 until root.height) {
        for (x in 0 until root.width) {
          if (isRed(x, y)) box.union(x, y, x + 1, y + 1)
        }
      }
      return box
    }

    private fun childNode(): ViewNode =
      ViewTraversal.visibleNodes(root).single { it.view === target }

    private fun hardwareScreenshot(): Bitmap {
      val decor = activity.window.decorView
      val bitmap = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
      PixelCopy.request(activity.window, bitmap, {}, Handler(Looper.getMainLooper()))
      shadowOf(Looper.getMainLooper()).idle()
      return bitmap
    }
  }

  /**
   * Red at any opacity, blended over any light background: red clearly above green. The window
   * background and an empty software bitmap both fail this.
   */
  private fun isRedPixel(pixel: Int): Boolean =
    Color.alpha(pixel) > 0 && Color.red(pixel) - Color.green(pixel) > 64

  private fun red() = View(activity).apply { setBackgroundColor(Color.RED) }

  private fun frame() = FrameLayout(activity)

  /** Root (no clip) > 100x100 parent > red 50x50 child moved to x = 80..130. */
  private fun overflowingChild(configure: (FrameLayout, View) -> Unit): Scene {
    val root = frame().apply { clipChildren = false }
    val parent = frame()
    val child = red()
    parent.addView(child, FrameLayout.LayoutParams(50, 50))
    child.translationX = 80f
    root.addView(parent, FrameLayout.LayoutParams(100, 100))
    configure(parent, child)
    return show(root, child)
  }

  private fun show(root: FrameLayout, target: View): Scene {
    activity.setContentView(root, FrameLayout.LayoutParams(200, 200))
    shadowOf(Looper.getMainLooper()).idle()
    return Scene(root, target)
  }
}
