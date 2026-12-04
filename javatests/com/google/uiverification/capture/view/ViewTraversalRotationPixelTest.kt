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
 * Records what [ViewTraversal] reports when a rotation makes the visible part of a View a shape
 * that is not an axis-aligned rectangle, compared with hardware pixels ([PixelCopy] of the window).
 *
 * [ViewTraversalPixelTest] covers clipping without rotation and [ViewTraversalLayerPixelTest]
 * covers offscreen layers. Sizes, and the reported bounds, are in pixels. See
 * `docs/visibility_capture.md`, "Experiment: rotation".
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ViewTraversalRotationPixelTest {

  private lateinit var activity: Activity

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(Activity::class.java).setup().get()
  }

  // Unless a test says otherwise, a 200x200 root holds a 100x100 parent at x, y = 50..150, and the
  // root clips the parent's drawing to the parent's bounds, after the parent's rotation.
  //
  // Measured values are in the comments. [View.getGlobalVisibleRect] intersects in each ancestor's
  // own coordinates, which is exact, and maps the result up as the bounding box of the rotated
  // rectangle. So the reported rectangle contains every drawn pixel and can also contain area
  // where nothing is drawn.

  @Test
  fun rotatedParentCutIsReportedAsItsBoundingBox() {
    // The parent is rotated by 45 degrees around its center. The child sits at x = 80..130 in the
    // parent, so the parent's rotated edge cuts it, and the drawn part is a rotated rectangle.
    // Drawn: box (122, 86)-(170, 135), 980 red pixels. Reported: (121, 85)-(171, 136), 2550 px.
    val scene = childInParent { parent, child ->
      parent.rotation = 45f
      child.translationX = 80f
    }

    val drawn = scene.redBoxPx()
    val reported = scene.reportedRectPx()
    assertThat(reported.contains(drawn)).isTrue()
    // The cut is exact in the parent's coordinates, so the box is tight around the drawn part...
    assertThat(reported.width() - drawn.width()).isAtMost(2)
    assertThat(reported.height() - drawn.height()).isAtMost(2)
    // ...but less than half of it is drawn.
    assertThat(scene.redPixelsIn(reported) * 2).isLessThan(reported.width() * reported.height())
  }

  @Test
  fun rotatedChildCutIsReportedLargerThanDrawn() {
    // The child at x = 80..130 in the parent is rotated by 45 degrees around its own center, and
    // the parent's unrotated right edge cuts it. The child's bounding box is cut instead of the
    // child, so the reported part reaches below the drawn part.
    // Drawn: box (120, 50)-(150, 105). Reported: (119, 50)-(150, 111).
    val scene = childInParent { _, child ->
      child.translationX = 80f
      child.rotation = 45f
    }

    val drawn = scene.redBoxPx()
    val reported = scene.reportedRectPx()
    assertThat(reported.contains(drawn)).isTrue()
    assertThat(reported.bottom - drawn.bottom).isAtLeast(5)
  }

  @Test
  fun nestedRotationsAccumulateTheExcess() {
    // The parent is rotated by 30 degrees, and the child at x = 80..130 in it is rotated by
    // another 30 degrees. Each level adds a bounding box.
    // Drawn: box (126, 77)-(168, 125), 906 red pixels. Reported: (112, 66)-(169, 134), 3876 px.
    val scene = childInParent { parent, child ->
      parent.rotation = 30f
      child.translationX = 80f
      child.rotation = 30f
    }

    val drawn = scene.redBoxPx()
    val reported = scene.reportedRectPx()
    assertThat(reported.contains(drawn)).isTrue()
    assertThat(drawn.left - reported.left).isAtLeast(10)
    assertThat(drawn.top - reported.top).isAtLeast(10)
  }

  // The two tests below record a wrong result that is not fixed yet: a View that draws nothing is
  // reported as visible. See docs/TODO.md, "Clip rotated elements with their drawn shape".

  @Test
  fun rotatedChildOutsideParentCornerIsReportedAlthoughNothingIsDrawn() {
    // A 40x40 child at x, y = -38..2 in the parent, rotated by 45 degrees: the drawn diamond stays
    // about 5 px away from the parent's top-left corner, but its bounding box reaches into the
    // parent. Reported: (50, 50)-(61, 61).
    val scene =
      childInParent(childSizePx = 40) { _, child ->
        child.translationX = -38f
        child.translationY = -38f
        child.rotation = 45f
      }

    assertThat(scene.redBoxPx().isEmpty).isTrue()
    assertThat(scene.reportedRectPx().isEmpty).isFalse()
  }

  @Test
  fun rotatedParentOutsideRootCornerIsReportedAlthoughNothingIsDrawn() {
    // A 100x100 parent filled by the child, at x, y = -92..8 in the root and rotated by 45 degrees:
    // the drawn diamond stays about 9 px away from the root's top-left corner, which the
    // activity's content view clips, but its bounding box reaches into the root.
    // Reported: (0, 0)-(29, 29).
    val scene =
      childInParent(childSizePx = 100) { parent, _ ->
        parent.translationX = -92f
        parent.translationY = -92f
        parent.rotation = 45f
      }

    assertThat(scene.redBoxPx().isEmpty).isTrue()
    assertThat(scene.reportedRectPx().isEmpty).isFalse()
  }

  private inner class Scene(val root: FrameLayout, val target: View) {
    private val hardware: Bitmap = hardwareScreenshot()
    private val rootLocation = IntArray(2).also { root.getLocationInWindow(it) }

    /** Whether the red child was drawn at ([x], [y]) of the root. */
    fun isRed(x: Int, y: Int): Boolean {
      val pixel = hardware.getPixel(rootLocation[0] + x, rootLocation[1] + y)
      return Color.alpha(pixel) > 0 && Color.red(pixel) - Color.green(pixel) > 64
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

    /** The number of red pixels inside [rect] of the root. */
    fun redPixelsIn(rect: Rect): Int {
      var count = 0
      for (y in maxOf(rect.top, 0) until minOf(rect.bottom, root.height)) {
        for (x in maxOf(rect.left, 0) until minOf(rect.right, root.width)) {
          if (isRed(x, y)) count++
        }
      }
      return count
    }

    /** The child's reported visible part, in pixels relative to the root. */
    fun reportedRectPx(): Rect {
      val bounds = ViewTraversal.visibleNodes(root).single { it.view === target }.visibleBounds
      return Rect(
        bounds.left.roundToInt() - rootLocation[0],
        bounds.top.roundToInt() - rootLocation[1],
        bounds.right.roundToInt() - rootLocation[0],
        bounds.bottom.roundToInt() - rootLocation[1],
      )
    }

    private fun hardwareScreenshot(): Bitmap {
      val decor = activity.window.decorView
      val bitmap = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
      var result = -1
      PixelCopy.request(activity.window, bitmap, { result = it }, Handler(Looper.getMainLooper()))
      shadowOf(Looper.getMainLooper()).idle()
      check(result == PixelCopy.SUCCESS) { "PixelCopy failed: $result" }
      return bitmap
    }
  }

  /** A 200x200 root > 100x100 parent at x, y = 50..150 > red child at the parent's origin. */
  private fun childInParent(childSizePx: Int = 50, configure: (FrameLayout, View) -> Unit): Scene {
    val root = FrameLayout(activity)
    val parent = FrameLayout(activity)
    val child = View(activity).apply { setBackgroundColor(Color.RED) }
    parent.addView(child, FrameLayout.LayoutParams(childSizePx, childSizePx))
    root.addView(parent, FrameLayout.LayoutParams(100, 100))
    parent.translationX = 50f
    parent.translationY = 50f
    configure(parent, child)
    activity.setContentView(root, FrameLayout.LayoutParams(200, 200))
    shadowOf(Looper.getMainLooper()).idle()
    return Scene(root, child)
  }
}
