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
import android.os.Build
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.PxRect
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Captured bounds are in window pixels, so they match the pixel sizes set below. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
class ViewTraversalTest {

  private lateinit var activity: Activity

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(Activity::class.java).setup().get()
  }

  @Test
  fun reportsVisibleViewsInPreorderWithPathIds() {
    val root = frame(frame(box(), sizePx = 100), box())

    val nodes = traverse(root)

    assertThat(nodes.map { it.id.value }).containsExactly("0", "0/0", "0/0/0", "0/1").inOrder()
    assertThat(nodes.map { it.parentId?.value }).containsExactly(null, "0", "0/0", "0").inOrder()
    assertThat(nodes[2].view).isSameInstanceAs((root.getChildAt(0) as FrameLayout).getChildAt(0))
  }

  @Test
  fun boundsAreInWindowPixels() {
    val child = box(widthPx = 100, heightPx = 60)
    val root = frame()
    root.addView(child, FrameLayout.LayoutParams(100, 60).apply { setMargins(20, 40, 0, 0) })

    val nodes = traverse(root)

    val origin = nodes[0].bounds
    assertThat(nodes[1].bounds)
      .isEqualTo(PxRect(origin.left + 20f, origin.top + 40f, origin.left + 120f, origin.top + 100f))
    assertThat(nodes[1].visibleBounds).isEqualTo(nodes[1].bounds)
  }

  /**
   * An expanded-folder indicator turned by 180 degrees around its center covers the same box as
   * unturned; its location in window is the image of its local origin, its far corner.
   */
  @Test
  fun boundsOfAViewTurnedBy180Degrees_areWhereItIsDrawn() {
    val turned = box(widthPx = 52, heightPx = 44).apply { rotation = 180f }
    val root = frame()
    root.addView(turned, FrameLayout.LayoutParams(52, 44).apply { setMargins(20, 40, 0, 0) })

    val nodes = traverse(root)

    val origin = nodes[0].bounds
    assertThat(nodes[1].bounds)
      .isEqualTo(PxRect(origin.left + 20f, origin.top + 40f, origin.left + 72f, origin.top + 84f))
  }

  @Test
  fun boundsOfAScaledView_areItsScaledBox() {
    val scaled = box(widthPx = 100, heightPx = 60).apply { scaleX = 0.5f }
    val root = frame()
    root.addView(scaled, FrameLayout.LayoutParams(100, 60).apply { setMargins(20, 40, 0, 0) })

    val nodes = traverse(root)

    // Scaled around its center: 50 px wide, 25 px in from each side.
    val origin = nodes[0].bounds
    assertThat(nodes[1].bounds)
      .isEqualTo(PxRect(origin.left + 45f, origin.top + 40f, origin.left + 95f, origin.top + 100f))
  }

  @Test
  fun boundsOfAChildOfATurnedParent_followTheParent() {
    val child = box(widthPx = 20, heightPx = 10)
    val parent = FrameLayout(activity).apply { rotation = 180f }
    parent.addView(child, FrameLayout.LayoutParams(20, 10))
    val root = frame()
    root.addView(parent, FrameLayout.LayoutParams(100, 50).apply { setMargins(20, 40, 0, 0) })

    val nodes = traverse(root)

    // The child at the parent's top left is drawn at its bottom right.
    val origin = nodes[0].bounds
    assertThat(nodes[2].bounds)
      .isEqualTo(PxRect(origin.left + 100f, origin.top + 80f, origin.left + 120f, origin.top + 90f))
  }

  @Test
  fun rootBoundsMatchItsLocationInWindow() {
    val root = frame(box())

    val nodes = traverse(root)

    val location = IntArray(2)
    root.getLocationInWindow(location)
    assertThat(nodes[0].bounds)
      .isEqualTo(
        PxRect(
          location[0].toFloat(),
          location[1].toFloat(),
          (location[0] + root.width).toFloat(),
          (location[1] + root.height).toFloat(),
        )
      )
    assertThat(nodes[0].visibleBounds).isEqualTo(nodes[0].bounds)
  }

  @Test
  fun goneAndInvisibleSubtreesAreSkipped() {
    val gone = frame(box()).apply { visibility = View.GONE }
    val invisible = frame(box()).apply { visibility = View.INVISIBLE }
    val root = frame(gone, invisible, box())

    val nodes = traverse(root)

    // Ids follow child indices, so the visible sibling keeps index 2.
    assertThat(nodes.map { it.id.value }).containsExactly("0", "0/2").inOrder()
  }

  @Test
  fun zeroAlphaSubtreeIsSkipped() {
    val transparent = frame(box()).apply { alpha = 0f }
    val root = frame(transparent, box())

    assertThat(traverse(root).map { it.id.value }).containsExactly("0", "0/1").inOrder()
  }

  @Test
  @TargetApi(Build.VERSION_CODES.Q)
  fun zeroTransitionAlphaSubtreeIsSkipped() {
    val transparent = frame(box()).apply { transitionAlpha = 0f }
    val root = frame(transparent, box())

    assertThat(traverse(root).map { it.id.value }).containsExactly("0", "0/1").inOrder()
  }

  @Test
  fun partialAlphaIsStillVisible() {
    val inner = box().apply { alpha = 0.5f }
    val outer = frame(inner, sizePx = 100).apply { alpha = 0.5f }
    val root = frame(outer)

    assertThat(traverse(root).map { it.id.value }).containsExactly("0", "0/0", "0/0/0").inOrder()
  }

  @Test
  fun zeroSizeParentIsSkippedButUnclippedChildIsReported() {
    // The root turns `clipChildren` off, so the parent's drawing is no longer limited to the
    // parent's 0x0 bounds. The parent keeps `clipChildren` on, which only limits the child to the
    // child's own bounds.
    val parent = FrameLayout(activity)
    parent.addView(box(), FrameLayout.LayoutParams(50, 50))
    val root = frame().apply { clipChildren = false }
    root.addView(parent, FrameLayout.LayoutParams(0, 0))

    val nodes = traverse(root)

    assertThat(nodes.map { it.id.value }).containsExactly("0", "0/0/0").inOrder()
    // The zero-size parent is not a node, so the child hangs off the nearest reported ancestor.
    assertThat(nodes[1].parentId).isEqualTo(NodeId("0"))
  }

  /**
   * A View that `descendInto` rejects is reported, but its children are not, whether or not the
   * View itself is visible.
   */
  @Test
  fun descendIntoPrunesTheChildrenOfVisibleAndHiddenViews() {
    val pruned = frame(box(), sizePx = 100)
    // A zero-size parent is not reported, but its unclipped child is (see above).
    val hidden = FrameLayout(activity)
    hidden.addView(box(), FrameLayout.LayoutParams(50, 50))
    val root = frame(pruned, box()).apply { clipChildren = false }
    root.addView(hidden, FrameLayout.LayoutParams(0, 0))
    show(root)

    val all = ViewTraversal.visibleNodes(root)
    val nodes = ViewTraversal.visibleNodes(root, descendInto = { it !== pruned && it !== hidden })

    assertThat(all.map { it.id.value })
      .containsExactly("0", "0/0", "0/0/0", "0/1", "0/2/0")
      .inOrder()
    assertThat(nodes.map { it.id.value }).containsExactly("0", "0/0", "0/1").inOrder()
  }

  @Test
  fun grandparentClipHidesChildOfZeroSizeParent() {
    // `clipChildren` on the root limits the parent, and everything the parent's descendants draw,
    // to the parent's 0x0 bounds. Turning it off on the parent itself does not help.
    val parent = FrameLayout(activity).apply { clipChildren = false }
    parent.addView(box(), FrameLayout.LayoutParams(50, 50))
    val root = frame()
    root.addView(parent, FrameLayout.LayoutParams(0, 0))

    assertThat(traverse(root).map { it.id.value }).containsExactly("0")
  }

  @Test
  fun scrollViewClipsChildrenToItsViewport() {
    val column = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    repeat(3) { column.addView(box(), LinearLayout.LayoutParams(200, 80)) }
    val scrollView = ScrollView(activity).apply { addView(column) }
    val root = frame()
    root.addView(scrollView, FrameLayout.LayoutParams(200, 100))

    val nodes = traverse(root).associateBy { it.id.value }

    // Rows span 0-80, 80-160 and 160-240 px; the viewport shows 0-100 px.
    assertThat(nodes.keys).containsExactly("0", "0/0", "0/0/0", "0/0/0/0", "0/0/0/1")
    val second = nodes.getValue("0/0/0/1")
    assertThat(second.bounds.height).isEqualTo(80f)
    assertThat(second.visibleBounds.height).isEqualTo(20f)
    assertThat(second.visibleBounds.top).isEqualTo(second.bounds.top)
  }

  @Test
  fun scrollingChangesWhichChildrenAreVisible() {
    val column = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    repeat(3) { column.addView(box(), LinearLayout.LayoutParams(200, 80)) }
    val scrollView = ScrollView(activity).apply { addView(column) }
    val root = frame()
    root.addView(scrollView, FrameLayout.LayoutParams(200, 100))
    show(root)

    scrollView.scrollTo(0, 140)
    val nodes = ViewTraversal.visibleNodes(root).associateBy { it.id.value }

    // The viewport now shows 140-240 px: the end of row 1 and all of row 2.
    assertThat(nodes.keys).containsExactly("0", "0/0", "0/0/0", "0/0/0/1", "0/0/0/2")
    val viewport = nodes.getValue("0/0").bounds
    val last = nodes.getValue("0/0/0/2")
    assertThat(last.bounds.top).isEqualTo(viewport.top + 20f)
    assertThat(last.visibleBounds).isEqualTo(last.bounds)
  }

  @Test
  fun translationMovesBounds() {
    val child = box().apply { translationX = 30f }
    val root = frame()
    root.addView(child, FrameLayout.LayoutParams(100, 100))

    val nodes = traverse(root)

    assertThat(nodes[1].bounds.left).isEqualTo(nodes[0].bounds.left + 30f)
    assertThat(nodes[1].visibleBounds).isEqualTo(nodes[1].bounds)
  }

  @Test
  fun detachedRootIsRejected() {
    assertThrows(IllegalStateException::class.java) { ViewTraversal.visibleNodes(frame(box())) }
  }

  private fun traverse(root: View): List<ViewNode> {
    show(root)
    return ViewTraversal.visibleNodes(root)
  }

  private fun show(root: View) {
    activity.setContentView(root)
    shadowOf(Looper.getMainLooper()).idle()
  }

  /** A plain View with a fixed pixel size. */
  private fun box(widthPx: Int = 50, heightPx: Int = 50): View =
    View(activity).apply { layoutParams = FrameLayout.LayoutParams(widthPx, heightPx) }

  /** A FrameLayout holding [children], sized [sizePx] square or matching its parent. */
  private fun frame(vararg children: View, sizePx: Int? = null): FrameLayout =
    FrameLayout(activity).apply {
      sizePx?.let { layoutParams = FrameLayout.LayoutParams(it, it) }
      for (child in children) addView(child)
    }
}
