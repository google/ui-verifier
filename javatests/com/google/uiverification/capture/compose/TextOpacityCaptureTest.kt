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
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.PixelCopy
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TextDimension
import com.google.uiverification.capture.view.ViewCapture
import com.google.uiverification.capture.view.ViewTraversal
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Checks [TextAspect.opacity] on both toolkits: the product of the alphas of the node and of its
 * ancestors, unobservable on the Compose side when the alpha of a layer cannot be read, and equal
 * for a View and a Compose text that are drawn equally faded.
 *
 * The alpha of a layer configured by a block or placed by a parent can be read on Compose 1.13 and
 * later only ([LayoutNodeBridge.readsEveryLayerAlpha]); the tests of such layers check what the
 * Compose version they are compiled against gives.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TextOpacityCaptureTest {

  private lateinit var activity: ComponentActivity

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
  }

  @Test
  fun aViewTextHasTheProductOfTheAlphasOfItsAncestors() {
    val text = showView { inner ->
      FrameLayout(activity).apply {
        alpha = 0.5f
        addView(inner.apply { alpha = 0.8f })
      }
    }

    assertThat(text.opacity).isWithin(EPSILON).of(0.4f)
    assertThat(text.unobservable).doesNotContain(TextDimension.OPACITY)
  }

  @Test
  fun aViewTextFadedByATransitionHasThatOpacity() {
    val text = showView { inner -> inner.apply { transitionAlpha = 0.25f } }

    assertThat(text.opacity).isWithin(EPSILON).of(0.25f)
  }

  @Test
  fun aComposeTextHasTheProductOfTheAlphaModifiersAroundIt() {
    val text = showCompose { Box(Modifier.alpha(0.5f)) { Black(Modifier.alpha(0.8f)) } }

    assertThat(text.opacity).isWithin(EPSILON).of(0.4f)
    assertThat(text.unobservable).doesNotContain(TextDimension.OPACITY)
  }

  @Test
  fun aComposeTextIncludesTheAlphaOfItsHostView() {
    val text = showCompose(hostAlpha = 0.5f) { Black() }

    assertThat(text.opacity).isWithin(EPSILON).of(0.5f)
  }

  @Test
  fun aComposeTextWithoutLayersIsOpaque() {
    val text = showCompose { Black() }

    assertThat(text.opacity).isEqualTo(1f)
  }

  @Test
  fun aLayerConfiguredByABlockHasItsAlphaFromCompose113() {
    val text = showCompose { Box(Modifier.graphicsLayer { alpha = 0.5f }) { Black() } }

    assertOpacityFromCompose113(text, 0.5f)
  }

  /**
   * A lazy list places each item with a layer, whose alpha can be read on Compose 1.13 and later
   * only, so before, the texts of its items have no opacity (docs/text_capture.md, "Opacity").
   */
  @Test
  fun aLazyListItemHasItsOpacityFromCompose113() {
    val text = showCompose { LazyColumn { item { Black() } } }

    assertOpacityFromCompose113(text, 1f)
  }

  /** The common performance change of `Modifier.alpha(a)`, inside a lazy list item. */
  @Test
  fun aBlockLayerInALazyListItemHasItsAlphaFromCompose113() {
    val text = showCompose {
      LazyColumn { item { Black(Modifier.graphicsLayer { alpha = 0.5f }) } }
    }

    assertOpacityFromCompose113(text, 0.5f)
  }

  @Test
  fun aLayerThatAParentPlacesWithHasItsAlphaFromCompose113() {
    val text = showCompose {
      Layout(content = { Black() }) { measurables, constraints ->
        val placeable = measurables.single().measure(constraints)
        layout(placeable.width, placeable.height) {
          placeable.placeWithLayer(0, 0) { alpha = 0.5f }
        }
      }
    }

    assertOpacityFromCompose113(text, 0.5f)
  }

  /**
   * `Modifier.graphicsLayer { alpha = a }` draws the text as faded as `Modifier.alpha(a)` does, and
   * on Compose 1.13 and later the capture gives both the same opacity.
   */
  @Test
  fun aBlockLayerDrawsAsFadedAsTheAlphaModifier() {
    val modifier = showCompose { Black(Modifier.alpha(0.5f)) }
    val modifierDarkest = darkestGray()
    val block = showCompose { Black(Modifier.graphicsLayer { alpha = 0.5f }) }
    val blockDarkest = darkestGray()

    assertThat(blockDarkest).isEqualTo(modifierDarkest)
    assertOpacityFromCompose113(block, checkNotNull(modifier.opacity))
  }

  /**
   * The same opacity, given by a View's alpha or by `Modifier.alpha`, draws black text over white
   * equally faded: the darkest pixel of the glyphs is the same gray on both screens, and not black.
   */
  @Test
  fun equalOpacitiesDrawEqualPixels() {
    val view = showView { inner -> inner.apply { alpha = 0.5f } }
    val viewDarkest = darkestGray()
    val compose = showCompose { Black(Modifier.alpha(0.5f)) }
    val composeDarkest = darkestGray()

    assertThat(view.opacity).isEqualTo(compose.opacity)
    // Black at half opacity over white is gray 127 or 128 where a glyph covers a whole pixel.
    assertThat(viewDarkest).isIn(120..135)
    assertThat(composeDarkest).isIn(120..135)
  }

  /**
   * Checks that [text] has [opacity] on Compose 1.13 and later, and an unobservable opacity before.
   */
  private fun assertOpacityFromCompose113(text: TextAspect, opacity: Float) {
    if (LayoutNodeBridge.readsEveryLayerAlpha) {
      assertThat(text.opacity).isWithin(EPSILON).of(opacity)
      assertThat(text.unobservable).doesNotContain(TextDimension.OPACITY)
    } else {
      assertThat(text.opacity).isNull()
      assertThat(text.unobservable).contains(TextDimension.OPACITY)
    }
  }

  private fun showView(wrap: (TextView) -> View): TextAspect {
    val text =
      TextView(activity).apply {
        this.text = TEXT
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 32f)
        setTextColor(AndroidColor.BLACK)
      }
    val root = FrameLayout(activity).apply { setBackgroundColor(AndroidColor.WHITE) }
    root.addView(wrap(text))
    activity.setContentView(root)
    idle()
    return ViewCapture.capture(root).aspects.filterIsInstance<TextAspect>().single()
  }

  private fun showCompose(hostAlpha: Float = 1f, content: @Composable () -> Unit): TextAspect {
    val composeView =
      ComposeView(activity).apply {
        alpha = hostAlpha
        setContent { Box(Modifier.fillMaxSize().background(Color.White)) { content() } }
      }
    activity.setContentView(composeView)
    idle()
    val host =
      ViewTraversal.visibleNodes(activity.window.decorView).single {
        LayoutNodeBridge.root(it.view) != null
      }
    return ComposeTraversal.visibleNodes(host)
      .mapNotNull { ComposeTextCapture.capture(it) }
      .filterIsInstance<TextAspect>()
      .single()
  }

  @Composable
  private fun Black(modifier: Modifier = Modifier) {
    Text(TEXT, modifier, color = Color.Black, fontSize = 32.sp)
  }

  /** The smallest of the red, green, and blue values over a hardware rendering of the window. */
  private fun darkestGray(): Int {
    val window = activity.window
    val decor = window.decorView
    val bitmap = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
    var copyResult = -1
    PixelCopy.request(window, bitmap, { copyResult = it }, Handler(Looper.getMainLooper()))
    idle()
    check(copyResult == PixelCopy.SUCCESS) { "PixelCopy failed: $copyResult" }
    var darkest = 255
    for (y in 0 until bitmap.height) {
      for (x in 0 until bitmap.width) {
        val pixel = bitmap.getPixel(x, y)
        darkest =
          minOf(
            darkest,
            AndroidColor.red(pixel),
            AndroidColor.green(pixel),
            AndroidColor.blue(pixel),
          )
      }
    }
    return darkest
  }

  @Test
  fun twoLayersOnOneNodeClampEachLayerBeforeMultiplying() {
    val text = showCompose { Black(Modifier.graphicsLayer(alpha = 2f).graphicsLayer(alpha = 0.5f)) }

    // Compose clamps each layer to [0, 1] before compositing: clamp(2f) * clamp(0.5f) = 0.5f.
    assertThat(text.opacity).isWithin(EPSILON).of(0.5f)
    assertThat(darkestGray()).isIn(120..136)
  }

  @Test
  fun twoNegativeLayersOnOneNodeStayTransparent() {
    activity.setContentView(
      ComposeView(activity).apply {
        setContent {
          Box(Modifier.fillMaxSize().background(Color.White)) {
            Black(Modifier.graphicsLayer(alpha = -0.5f).graphicsLayer(alpha = -0.5f))
          }
        }
      }
    )
    idle()
    val host =
      ViewTraversal.visibleNodes(activity.window.decorView).single {
        LayoutNodeBridge.root(it.view) != null
      }
    val texts =
      ComposeTraversal.visibleNodes(host)
        .mapNotNull { ComposeTextCapture.capture(it) }
        .filterIsInstance<TextAspect>()
    assertThat(texts).isEmpty()
  }

  @Test
  fun nestedBlockLayersMultiplyTheirAlphasFromCompose113() {
    val text = showCompose {
      Box(Modifier.graphicsLayer { alpha = 0.5f }) {
        Black(Modifier.graphicsLayer { alpha = 0.5f })
      }
    }

    assertOpacityFromCompose113(text, 0.25f)
    // 0.25 black on white is channel ~191.
    assertThat(darkestGray()).isIn(184..198)
  }

  private fun idle() = shadowOf(Looper.getMainLooper()).idle()

  private companion object {
    const val TEXT = "Hello World"
    const val EPSILON = 1e-4f
  }
}
