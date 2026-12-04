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

package com.google.uiverification.capture.compose

import android.view.View
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.capture.view.ViewNode
import com.google.uiverification.capture.view.ViewTraversal
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Checks which Compose nodes [ComposeTraversal] reports and where. Bounds are in window pixels, and
 * density is 2, so sizes in px are 2x dp.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
class ComposeTraversalTest {

  @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

  // Tree shape.

  @Test
  fun idsArePathsBelowTheHostAndParentsAreNearestReportedAncestors() {
    composeRule.setContent { Column { Text("a") } }

    val host = host()
    val nodes = ComposeTraversal.visibleNodes(host)

    assertThat(nodes.first().id.value).isEqualTo("${host.id.value}/c")
    assertThat(nodes.first().parentId).isEqualTo(host.id)
    val ids = nodes.map { it.id }.toSet()
    for (node in nodes.drop(1)) {
      assertThat(ids).contains(node.parentId)
      assertThat(node.id.value).startsWith("${node.parentId.value}/")
    }
  }

  @Test
  fun nonComposeViewHasNoNodes() {
    composeRule.setContent { Text("a") }

    val plain = View(composeRule.activity)
    val node = ViewNode(host().id, null, plain, host().bounds, host().visibleBounds)

    assertThat(ComposeTraversal.visibleNodes(node)).isEmpty()
  }

  // Bounds.

  @Test
  fun boundsAreInWindowPixels() {
    composeRule.setContent {
      Box(Modifier.fillMaxSize()) { Box(Modifier.offset(10.dp, 20.dp).size(30.dp, 40.dp)) }
    }

    val host = host()
    val box = ComposeTraversal.visibleNodes(host).single { isLeaf(it) && it.layoutInfo.width == 60 }

    val left = host.bounds.left + 20
    val top = host.bounds.top + 40
    assertThat(box.bounds).isEqualTo(PxRect(left, top, left + 60, top + 80))
    assertThat(box.visibleBounds).isEqualTo(box.bounds)
  }

  @Test
  fun boundsAreTheContentAreaInsideTheNodesModifiers() {
    composeRule.setContent {
      Box(Modifier.fillMaxSize()) {
        Box(Modifier.offset(10.dp, 20.dp).padding(5.dp).size(30.dp, 40.dp))
      }
    }

    val host = host()
    val box = ComposeTraversal.visibleNodes(host).single { isLeaf(it) && it.layoutInfo.width == 80 }

    val left = host.bounds.left + 20 + 10
    val top = host.bounds.top + 40 + 10
    assertThat(box.bounds).isEqualTo(PxRect(left, top, left + 60, top + 80))
  }

  @Test
  fun boundsMatchTheViewToolkitForAHostInsideViews() {
    lateinit var composeView: ComposeView
    composeRule.runOnUiThread {
      val activity = composeRule.activity
      composeView =
        ComposeView(activity).apply {
          setContent {
            Box(Modifier.fillMaxSize()) { Box(Modifier.offset(5.dp, 7.dp).size(10.dp)) }
          }
        }
      val frame = FrameLayout(activity).apply { setPadding(30, 50, 0, 0) }
      frame.addView(composeView)
      activity.setContentView(frame)
    }
    composeRule.waitForIdle()

    val host = hostIn(composeView)
    val box = ComposeTraversal.visibleNodes(host).single { isLeaf(it) && it.layoutInfo.width == 20 }

    // The host starts after the padding of 30 x 50 px; the box after the offset of 5 x 7 dp,
    // which is 10 x 14 px.
    assertThat(host.bounds.left).isEqualTo(30f)
    assertThat(host.bounds.top).isEqualTo(50f)
    assertThat(box.bounds.left).isEqualTo(host.bounds.left + 10)
    assertThat(box.bounds.top).isEqualTo(host.bounds.top + 14)
  }

  // Placement.

  @Test
  fun unplacedChildIsSkippedWithItsDescendants() {
    composeRule.setContent {
      Layout(
        content = {
          Text("placed")
          Box { Text("unplaced") }
        }
      ) { measurables, constraints ->
        val placeables = measurables.map { it.measure(constraints) }
        layout(200, 200) { placeables[0].place(0, 0) }
      }
    }

    assertThat(texts(ComposeTraversal.visibleNodes(host()))).containsExactly("placed")
  }

  @Test
  fun lazyListReportsOnlyItemsInItsViewport() {
    composeRule.setContent {
      LazyColumn(Modifier.height(100.dp)) {
        items(50) { index -> Text("item $index", Modifier.height(30.dp)) }
      }
    }

    val nodes = ComposeTraversal.visibleNodes(host())

    // Items start at 0, 30, 60, and 90 dp (0, 60, 120, and 180 px); the last one is cut off at
    // 100 dp (200 px).
    assertThat(texts(nodes)).containsExactly("item 0", "item 1", "item 2", "item 3").inOrder()
    val last = nodes.single { text(it) == "item 3" }
    assertThat(last.bounds.height).isEqualTo(60f)
    assertThat(last.visibleBounds.height).isEqualTo(20f)
  }

  // Alpha.

  @Test
  fun zeroAlphaHidesTheNodeAndItsDescendants() {
    composeRule.setContent {
      Column {
        Box(Modifier.alpha(0f)) { Text("hidden") }
        Text("shown")
      }
    }

    assertThat(texts(ComposeTraversal.visibleNodes(host()))).containsExactly("shown")
  }

  @Test
  fun zeroAlphaAfterOtherModifiersStillHides() {
    composeRule.setContent {
      Column {
        Box(Modifier.padding(4.dp).alpha(0f)) { Text("hidden") }
        Text("shown")
      }
    }

    assertThat(texts(ComposeTraversal.visibleNodes(host()))).containsExactly("shown")
  }

  @Test
  fun partialAlphaKeepsTheNode() {
    composeRule.setContent { Box(Modifier.alpha(0.5f)) { Box(Modifier.alpha(0.5f)) { Text("a") } } }

    assertThat(texts(ComposeTraversal.visibleNodes(host()))).containsExactly("a")
  }

  @Test
  fun transparentBackgroundDoesNotHideChildren() {
    composeRule.setContent { Box(Modifier.background(Color.Transparent)) { Text("a") } }

    assertThat(texts(ComposeTraversal.visibleNodes(host()))).containsExactly("a")
  }

  // Clipping.

  @Test
  fun childOutsideItsParentIsReportedWithoutClipping() {
    composeRule.setContent {
      Box(Modifier.fillMaxSize()) {
        Box(Modifier.size(50.dp)) { Text("outside", Modifier.offset(100.dp, 0.dp)) }
      }
    }

    assertThat(texts(ComposeTraversal.visibleNodes(host()))).containsExactly("outside")
  }

  @Test
  fun contentOutsideTheHostViewIsClipped() {
    // `setContent` sizes the host View to wrap its content, here 50 x 50 dp. The text placed
    // beyond that is outside the host, and the View toolkit clips the host to its bounds.
    composeRule.setContent {
      Box(Modifier.size(50.dp)) { Text("outside", Modifier.offset(100.dp, 0.dp)) }
    }

    assertThat(texts(ComposeTraversal.visibleNodes(host()))).isEmpty()
  }

  @Test
  fun clipToBoundsHidesAChildOutsideItsParent() {
    composeRule.setContent {
      Box(Modifier.fillMaxSize()) {
        Box(Modifier.size(50.dp).clipToBounds()) { Text("outside", Modifier.offset(100.dp, 0.dp)) }
      }
    }

    assertThat(texts(ComposeTraversal.visibleNodes(host()))).isEmpty()
  }

  @Test
  fun childrenOfAZeroSizeNodeAreStillVisited() {
    composeRule.setContent {
      Box(Modifier.fillMaxSize()) {
        Layout(content = { Text("overflow") }) { measurables, _ ->
          val placeable = measurables.single().measure(Constraints())
          layout(0, 0) { placeable.place(0, 0) }
        }
      }
    }

    val nodes = ComposeTraversal.visibleNodes(host())

    assertThat(texts(nodes)).containsExactly("overflow")
    assertThat(nodes.none { it.layoutInfo.width == 0 && it.layoutInfo.height == 0 }).isTrue()
  }

  @Test
  fun clippingByViewAncestorsApplies() {
    lateinit var composeView: ComposeView
    composeRule.runOnUiThread {
      val activity = composeRule.activity
      composeView =
        ComposeView(activity).apply {
          setContent {
            Column {
              Text("inside", Modifier.height(20.dp))
              Text("outside", Modifier.offset(0.dp, 100.dp))
            }
          }
        }
      // The frame is 100 x 100 px (50 x 50 dp); the Compose host inside it is larger, but the
      // content frame clips the frame, and with it the host, to 50 x 50 dp.
      val frame = FrameLayout(activity)
      frame.addView(composeView, FrameLayout.LayoutParams(400, 400))
      val content = FrameLayout(activity)
      content.addView(frame, FrameLayout.LayoutParams(100, 100))
      activity.setContentView(content)
    }
    composeRule.waitForIdle()

    val host = hostIn(composeView)
    val nodes = ComposeTraversal.visibleNodes(host)

    assertThat(texts(nodes)).containsExactly("inside")
    for (node in nodes) {
      assertThat(node.visibleBounds.right).isAtMost(host.visibleBounds.right)
      assertThat(node.visibleBounds.bottom).isAtMost(host.visibleBounds.bottom)
    }
  }

  /** Returns the visible View that hosts the Compose tree set by `composeRule.setContent`. */
  private fun host(): ViewNode = hostIn(composeRule.activity.window.decorView)

  /**
   * Returns the visible View under [view] that hosts a Compose tree. A `ComposeView` is not the
   * host itself; it creates the host as its child.
   */
  private fun hostIn(view: View): ViewNode =
    ViewTraversal.visibleNodes(view.rootView).single {
      LayoutNodeBridge.root(it.view) != null && isSameOrDescendant(it.view, view)
    }

  private fun isSameOrDescendant(candidate: View, ancestor: View): Boolean {
    var current: View? = candidate
    while (current != null) {
      if (current === ancestor) return true
      current = current.parent as? View
    }
    return false
  }

  private fun isLeaf(node: ComposeNode) = LayoutNodeBridge.children(node.layoutInfo).isEmpty()

  private fun text(node: ComposeNode): String? =
    LayoutNodeBridge.semanticsConfiguration(node.layoutInfo)
      ?.getOrNull(SemanticsProperties.Text)
      ?.joinToString { it.text }

  private fun texts(nodes: List<ComposeNode>): List<String> = nodes.mapNotNull { text(it) }
}
