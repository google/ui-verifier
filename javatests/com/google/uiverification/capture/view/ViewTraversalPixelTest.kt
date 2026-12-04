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

import android.annotation.TargetApi
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Build
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Checks the framework drawing rules that [ViewTraversal] relies on against real pixels.
 *
 * Each test renders a small tree to a bitmap, then checks both what was drawn and what the
 * traversal reports. Sizes, and the reported bounds, are in pixels.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ViewTraversalPixelTest {

  private lateinit var activity: Activity

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(Activity::class.java).setup().get()
  }

  // Alpha.

  @Test
  fun opaqueChildOfOpaqueParentIsDrawn() {
    val scene = childInParent()

    assertThat(scene.pixel(25, 25)).isEqualTo(Color.RED)
    assertThat(scene.reportsChild()).isTrue()
  }

  @Test
  fun zeroAlphaParentHidesOpaqueChild() {
    val scene = childInParent { parent -> parent.alpha = 0f }

    assertThat(Color.alpha(scene.pixel(25, 25))).isEqualTo(0)
    assertThat(scene.reportsChild()).isFalse()
  }

  @Test
  fun alphaMultipliesDownTheTree() {
    val scene = childInParent { parent ->
      parent.alpha = 0.5f
      parent.getChildAt(0).alpha = 0.5f
    }

    // 0.5 * 0.5 = 0.25 of full opacity.
    assertThat(Color.alpha(scene.pixel(25, 25)).toDouble()).isWithin(2.0).of(255 * 0.25)
    assertThat(scene.reportsChild()).isTrue()
  }

  /**
   * A View stores an alpha above 1 (an overshooting animator) but draws it as 1, so the child is
   * reported fully opaque rather than with an opacity no aspect accepts.
   */
  @Test
  fun alphaAboveOneDrawsAsOpaque() {
    val scene = childInParent { parent -> parent.alpha = 2f }

    assertThat(scene.childNode().opacity).isEqualTo(1f)
  }

  @Test
  @TargetApi(Build.VERSION_CODES.Q)
  fun zeroTransitionAlphaParentHidesOpaqueChild() {
    val scene = childInParent { parent -> parent.transitionAlpha = 0f }

    assertThat(Color.alpha(scene.pixel(25, 25))).isEqualTo(0)
    assertThat(scene.reportsChild()).isFalse()
  }

  @Test
  fun transparentBackgroundDoesNotHideChildren() {
    val scene = childInParent { parent -> parent.setBackgroundColor(Color.TRANSPARENT) }

    assertThat(scene.pixel(25, 25)).isEqualTo(Color.RED)
    assertThat(scene.reportsChild()).isTrue()
  }

  // Clipping. The child is 50x50 and sits in a 100x100 parent at the root's origin.

  @Test
  fun clipToPaddingCutsChildDrawingInThePadding() {
    // The child is laid out at the padding edge (x = 20) and moved left into the padding.
    val scene = childInParent { parent ->
      parent.setPadding(20, 20, 20, 20)
      parent.getChildAt(0).translationX = -20f
    }

    assertThat(Color.alpha(scene.pixel(10, 30))).isEqualTo(0)
    assertThat(scene.pixel(30, 30)).isEqualTo(Color.RED)
    assertThat(scene.childNode().visibleBounds.width).isEqualTo(30f)
  }

  @Test
  fun withoutClipToPaddingChildDrawsInThePadding() {
    val scene = childInParent { parent ->
      parent.setPadding(20, 20, 20, 20)
      parent.clipToPadding = false
      parent.getChildAt(0).translationX = -20f
    }

    assertThat(scene.pixel(10, 30)).isEqualTo(Color.RED)
    assertThat(scene.childNode().visibleBounds.width).isEqualTo(50f)
  }

  @Test
  fun childIsCutAtItsParentsBounds() {
    // The child covers x = 80..130, past the parent's right edge at 100.
    val scene = childInParent { parent -> parent.getChildAt(0).translationX = 80f }

    assertThat(scene.pixel(90, 25)).isEqualTo(Color.RED)
    assertThat(Color.alpha(scene.pixel(110, 25))).isEqualTo(0)
    assertThat(scene.childNode().visibleBounds.width).isEqualTo(20f)
  }

  @Test
  fun parentsOwnClipChildrenDoesNotLetChildLeaveTheParent() {
    // `clipChildren` on the parent limits the child to the child's own bounds; it is the root's
    // `clipChildren` that keeps the parent, and so the child, inside the parent's bounds.
    val scene = childInParent { parent ->
      parent.clipChildren = false
      parent.getChildAt(0).translationX = 80f
    }

    assertThat(Color.alpha(scene.pixel(110, 25))).isEqualTo(0)
    assertThat(scene.childNode().visibleBounds.width).isEqualTo(20f)
  }

  @Test
  fun grandparentsClipChildrenLetsChildLeaveTheParent() {
    val scene =
      childInParent(rootClipsChildren = false) { parent -> parent.getChildAt(0).translationX = 80f }

    assertThat(scene.pixel(110, 25)).isEqualTo(Color.RED)
    assertThat(scene.childNode().visibleBounds.width).isEqualTo(50f)
  }

  @Test
  fun zeroSizeParentHidesChild() {
    val scene = childInParent(parentSizePx = 0)

    assertThat(Color.alpha(scene.pixel(25, 25))).isEqualTo(0)
    assertThat(scene.reportsChild()).isFalse()
  }

  @Test
  fun zeroSizeParentShowsChildWhenGrandparentDoesNotClip() {
    val scene = childInParent(parentSizePx = 0, rootClipsChildren = false)

    assertThat(scene.pixel(25, 25)).isEqualTo(Color.RED)
    assertThat(scene.reportsChild()).isTrue()
  }

  private inner class Scene(val root: FrameLayout, val child: View) {
    private val bitmap: Bitmap =
      Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888).also {
        root.draw(Canvas(it))
      }

    fun pixel(x: Int, y: Int): Int = bitmap.getPixel(x, y)

    fun reportsChild(): Boolean = ViewTraversal.visibleNodes(root).any { it.view === child }

    fun childNode(): ViewNode = ViewTraversal.visibleNodes(root).single { it.view === child }
  }

  /** A root holding a parent at its origin, which holds a 50x50 red child at its content origin. */
  private fun childInParent(
    parentSizePx: Int = 100,
    rootClipsChildren: Boolean = true,
    configure: (FrameLayout) -> Unit = {},
  ): Scene {
    val child = View(activity).apply { setBackgroundColor(Color.RED) }
    val parent = FrameLayout(activity)
    parent.addView(child, FrameLayout.LayoutParams(50, 50))
    configure(parent)
    val root = FrameLayout(activity).apply { clipChildren = rootClipsChildren }
    root.addView(parent, FrameLayout.LayoutParams(parentSizePx, parentSizePx))
    activity.setContentView(root, FrameLayout.LayoutParams(200, 200))
    shadowOf(Looper.getMainLooper()).idle()
    return Scene(root, child)
  }
}
