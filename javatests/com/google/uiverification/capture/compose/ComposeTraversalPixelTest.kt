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

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.capture.view.ViewTraversal
import com.google.uiverification.testing.WindowPixels
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Checks the Compose drawing rules that [ComposeTraversal] relies on against real pixels.
 *
 * Each scene draws one red square of 20 x 20 dp (40 x 40 px) at (100, 100) px inside a large root,
 * then checks both whether red was drawn there and whether the traversal reports the square.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComposeTraversalPixelTest {

  @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

  @Test
  fun plainSquareIsDrawnAndReported() {
    val scene = render { Square() }

    assertThat(scene.pixelAtSquare()).isEqualTo(AndroidColor.RED)
    assertThat(scene.reportsSquare).isTrue()
  }

  @Test
  fun zeroAlphaParentHidesTheSquare() {
    val scene = render { Box(Modifier.fillMaxSize().alpha(0f)) { Square() } }

    assertThat(scene.pixelAtSquare()).isEqualTo(scene.background)
    assertThat(scene.reportsSquare).isFalse()
  }

  @Test
  fun zeroAlphaAfterPaddingHidesTheSquare() {
    val scene = render {
      Box(Modifier.fillMaxSize().padding(1.dp).alpha(0f)) { Square(offset = 49) }
    }

    assertThat(scene.pixelAtSquare()).isEqualTo(scene.background)
    assertThat(scene.reportsSquare).isFalse()
  }

  @Test
  fun halfAlphaParentDrawsTheSquareHalfOpaque() {
    val scene = render { Box(Modifier.fillMaxSize().alpha(0.5f)) { Square() } }

    // Half of the red square's green channel (0) plus half of the background's.
    val expectedGreen = AndroidColor.green(scene.background) * 0.5
    assertThat(AndroidColor.green(scene.pixelAtSquare()).toDouble()).isWithin(2.0).of(expectedGreen)
    assertThat(scene.reportsSquare).isTrue()
  }

  @Test
  fun halfAlphaLayerCutsOffTheSquareOutsideItsNode() {
    val scene = render { SmallParent(Modifier.alpha(0.5f)) { Square() } }

    assertThat(scene.pixelAtSquare()).isEqualTo(scene.background)
    assertThat(scene.reportsSquare).isFalse()
  }

  @Test
  fun unplacedSquareIsNotDrawn() {
    val scene = render {
      Layout(content = { Square() }) { measurables, constraints ->
        val unused = measurables.single().measure(constraints)
        layout(constraints.maxWidth, constraints.maxHeight) {}
      }
    }

    assertThat(scene.pixelAtSquare()).isEqualTo(scene.background)
    assertThat(scene.reportsSquare).isFalse()
  }

  @Test
  fun squareOutsideItsParentIsDrawnWithoutClipping() {
    val scene = render { SmallParent(Modifier) { Square() } }

    assertThat(scene.pixelAtSquare()).isEqualTo(AndroidColor.RED)
    assertThat(scene.reportsSquare).isTrue()
  }

  @Test
  fun clipToBoundsHidesTheSquareOutsideItsParent() {
    val scene = render { SmallParent(Modifier.clipToBounds()) { Square() } }

    assertThat(scene.pixelAtSquare()).isEqualTo(scene.background)
    assertThat(scene.reportsSquare).isFalse()
  }

  /**
   * A red square at ([offset], [offset]) dp from its parent; the scenes keep parents at the origin.
   */
  @Composable
  private fun Square(offset: Int = 50) {
    Box(Modifier.offset(offset.dp, offset.dp).size(20.dp).background(Color.Red))
  }

  /**
   * A 10 x 10 dp parent that lets its content keep its own size and places it at its top left, so
   * the content extends beyond the parent. [modifier] is applied to the parent's 10 x 10 dp bounds.
   */
  @Composable
  private fun SmallParent(modifier: Modifier, content: @Composable () -> Unit) {
    Box(Modifier.size(10.dp).then(modifier).wrapContentSize(Alignment.TopStart, unbounded = true)) {
      content()
    }
  }

  private fun render(content: @Composable () -> Unit): Scene {
    composeRule.setContent { Box(Modifier.fillMaxSize()) { content() } }
    val host =
      ViewTraversal.visibleNodes(composeRule.activity.window.decorView).single {
        LayoutNodeBridge.root(it.view) != null
      }
    val bitmap = hostPixels(host.view)
    val reported =
      ComposeTraversal.visibleNodes(host).any {
        LayoutNodeBridge.children(it.layoutInfo).isEmpty() &&
          it.layoutInfo.width == 40 &&
          it.layoutInfo.height == 40
      }
    return Scene(bitmap, reported)
  }

  /** Returns what the window shows in [host]'s area once the screen is idle ([WindowPixels]). */
  private fun hostPixels(host: View): Bitmap {
    composeRule.waitForIdle()
    return WindowPixels.of(composeRule.activity.window, host)
  }

  /**
   * The captured image includes the window background, so "not drawn" means the pixel shows the
   * background, which is read from a corner that no scene draws on.
   */
  private class Scene(val bitmap: Bitmap, val reportsSquare: Boolean) {
    val background: Int = bitmap.getPixel(bitmap.width - 1, bitmap.height - 1)

    /** The pixel at the center of where the square is placed. */
    fun pixelAtSquare(): Int = bitmap.getPixel(120, 120)
  }
}
