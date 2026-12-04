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

import androidx.activity.ComponentActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.DrawableAspect
import com.google.uiverification.aspect.ImageAspect
import com.google.uiverification.aspect.ImageFingerprint
import com.google.uiverification.aspect.InkAspect
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.UnverifiedAspect
import com.google.uiverification.capture.ScreenCapture
import com.google.uiverification.capture.ScreenSettle
import com.google.uiverification.testing.RedInk
import com.google.uiverification.testing.TestMainLooper
import com.google.uiverification.testing.cellAlpha
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Checks that [ComposeImageCapture] applies the clip of an image node's own modifiers to its own
 * drawing (docs/image_capture.md, "The image's own clip").
 *
 * Each case draws a red `Image` clipped by `Modifier.clip`, and compares the captured fingerprint
 * with the fingerprint of the red ink of a rendering of the window, read back as the image's own
 * pixels (red over white: the alpha is what the white lost). Robolectric clips the rendering with
 * an aliased path where a device anti-aliases it, so the two agree within one level, as equivalent
 * View and Compose images do (docs/diff.md, "Images"). Runs at mdpi, xhdpi, and xxhdpi.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
open class ComposeImageClipTest {

  private lateinit var activity: ComponentActivity
  private var density = 1f

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    density = activity.resources.displayMetrics.density
  }

  @Test
  fun imageClippedToACircle_isMaskedByItsClip() {
    val aspect = capture { RedImage(Modifier.size(SIZE_DP.dp).clip(CircleShape)) }.image()

    assertThat(aspect.bounds).isEqualTo(dp(10, 20, 10 + SIZE_DP, 20 + SIZE_DP))
    assertThat(aspect.fingerprint.maxDifference(RedInk.fingerprintOnWhite(activity))).isAtMost(1)
    assertThat(aspect.fingerprint.cellAlpha(0, 0)).isLessThan(8)
    assertThat(aspect.fingerprint.cellAlpha(MIDDLE, MIDDLE)).isEqualTo(15)
    // The clip changes the picture by far more than the tolerance of the diff.
    assertThat(aspect.fingerprint.maxDifference(ImageFingerprint(SQUARE))).isAtLeast(5)
  }

  @Test
  fun imageClippedToARoundRect_isMaskedByItsClip() {
    val aspect =
      capture { RedImage(Modifier.size(SIZE_DP.dp).clip(RoundedCornerShape(8.dp))) }.image()

    assertThat(aspect.bounds).isEqualTo(dp(10, 20, 10 + SIZE_DP, 20 + SIZE_DP))
    assertThat(aspect.fingerprint.maxDifference(RedInk.fingerprintOnWhite(activity))).isAtMost(1)
    assertThat(aspect.fingerprint.cellAlpha(0, 0)).isLessThan(15)
    assertThat(aspect.fingerprint.cellAlpha(MIDDLE, MIDDLE)).isEqualTo(15)
  }

  @Test
  fun clipLargerThanTheImage_isPlacedWhereItLies() {
    // A 48 dp disc around a 40 dp square: the square's corners lie outside the disc.
    val aspect =
      capture { RedImage(Modifier.size((SIZE_DP + 8).dp).clip(CircleShape).padding(4.dp)) }.image()

    assertThat(aspect.bounds).isEqualTo(dp(14, 24, 14 + SIZE_DP, 24 + SIZE_DP))
    assertThat(aspect.fingerprint.maxDifference(RedInk.fingerprintOnWhite(activity))).isAtMost(1)
    assertThat(aspect.fingerprint.cellAlpha(0, 0)).isLessThan(15)
    assertThat(aspect.fingerprint.cellAlpha(MIDDLE, MIDDLE)).isEqualTo(15)
  }

  @Test
  fun rectangleClip_changesNothing() {
    val aspect = capture { RedImage(Modifier.size(SIZE_DP.dp).clip(RectangleShape)) }.image()

    assertThat(aspect.fingerprint.hex).isEqualTo(SQUARE)
  }

  /** A clip on an ancestor is not the image's own clip (docs/limitation.md). */
  @Test
  fun clipOnAParent_isNotPartOfTheImage() {
    val aspect =
      capture { Box(Modifier.clip(CircleShape)) { RedImage(Modifier.size(SIZE_DP.dp)) } }.image()

    assertThat(aspect.fingerprint.hex).isEqualTo(SQUARE)
  }

  /** The block form of `graphicsLayer` is not read (docs/limitation.md). */
  @Test
  fun clipSetByAGraphicsLayerBlock_isNotRead() {
    val aspect =
      capture {
          RedImage(
            Modifier.size(SIZE_DP.dp).graphicsLayer {
              clip = true
              shape = CircleShape
            }
          )
        }
        .image()

    assertThat(aspect.fingerprint.hex).isEqualTo(SQUARE)
  }

  @Test
  fun clipScaledRelativeToTheImage_isUnverified() {
    val aspect =
      capture { RedImage(Modifier.size(SIZE_DP.dp).clip(CircleShape).scale(0.5f)) }
        .single { it !is DrawableAspect }

    assertThat(aspect).isInstanceOf(UnverifiedAspect::class.java)
    assertThat((aspect as UnverifiedAspect).reason).isEqualTo("image clip is rotated or scaled")
  }

  @Test
  fun clippedImageAtFractionalPixelOffset_isMaskedNotUnverified() {
    val aspect =
      capture {
          Box(Modifier.padding(start = (1f / 3f).dp, top = (2f / 3f).dp)) {
            RedImage(Modifier.size(SIZE_DP.dp).clip(CircleShape))
          }
        }
        .image()

    assertThat(aspect.fingerprint.cellAlpha(0, 0)).isLessThan(8)
    assertThat(aspect.fingerprint.cellAlpha(MIDDLE, MIDDLE)).isEqualTo(15)
  }

  @Test
  fun backgroundInsideTheClip_isMaskedToo() {
    val drawable =
      capture { Box(Modifier.size(SIZE_DP.dp).clip(CircleShape).background(Color.Red)) }
        .filterIsInstance<DrawableAspect>()
        .single { it.fingerprint.hex != WHITE }

    assertThat(drawable.fingerprint.maxDifference(RedInk.fingerprintOnWhite(activity))).isAtMost(1)
    assertThat(drawable.fingerprint.cellAlpha(0, 0)).isLessThan(8)
  }

  @Composable
  private fun RedImage(modifier: Modifier) {
    Image(ColorPainter(Color.Red), null, modifier)
  }

  /** Shows [content] at (10 dp, 20 dp) in a white window and returns the images and drawables. */
  private fun capture(content: @Composable () -> Unit): List<Aspect> {
    val root =
      ComposeView(activity).apply {
        setContent {
          Box(Modifier.fillMaxSize().background(Color.White)) {
            Box(Modifier.padding(start = 10.dp, top = 20.dp)) { content() }
          }
        }
      }
    activity.setContentView(root)
    check(ScreenSettle.settle(root, TestMainLooper::idle))
    val aspects = ArrayList<Aspect>()
    for (aspect in ScreenCapture.capture(root).aspects) {
      if (aspect is InkAspect || aspect is UnverifiedAspect) aspects += aspect
    }
    return aspects
  }

  private fun List<Aspect>.image(): ImageAspect {
    val images = filter { it !is DrawableAspect }
    val aspect = images.single()
    check(aspect is ImageAspect) { "Not an image: $aspect" }
    return aspect
  }

  private fun dp(left: Int, top: Int, right: Int, bottom: Int) =
    PxRect.of(px(left), px(top), px(right), px(bottom))

  private fun px(dp: Int): Int = (dp * density).toInt()

  private companion object {
    const val SIZE_DP = 40

    /**
     * A row or column in the middle of the fingerprint's 6 x 6 grid, which has no single center
     * cell: cell (2, 2) is the top left of the four cells around the center.
     */
    const val MIDDLE = 2

    /** The fingerprint of an opaque red square. */
    val SQUARE = "ff00".repeat(36)

    /** The fingerprint of the window's white background. */
    val WHITE = "ffff".repeat(36)
  }
}
