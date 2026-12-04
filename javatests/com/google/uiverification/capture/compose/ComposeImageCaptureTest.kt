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
import android.graphics.drawable.BitmapDrawable
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.ImageLoader
import coil3.asImage
import coil3.compose.AsyncImage
import coil3.test.FakeImageLoaderEngine
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.DrawableAspect
import com.google.uiverification.aspect.ImageAspect
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.ReportOnly
import com.google.uiverification.aspect.UnverifiedAspect
import com.google.uiverification.capture.ScreenCapture
import com.google.uiverification.capture.ScreenSettle
import com.google.uiverification.capture.view.ViewCaptureAdapter
import com.google.uiverification.capture.view.ViewNode
import com.google.uiverification.testing.RedInk
import com.google.uiverification.testing.TestMainLooper
import kotlinx.coroutines.Dispatchers
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Checks [ComposeImageCapture] against the drawn pixels.
 *
 * Each scene is shown on a white window and captured with `ScreenCapture`. Images are red, so that
 * the red pixels of a hardware rendering of the window are the image's ink: a square's captured box
 * must be exactly that ink's box. Density is 2 (xhdpi), so 1 dp is 2 px.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComposeImageCaptureTest {

  private lateinit var activity: ComponentActivity

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
  }

  @Test
  fun image_isWhereItsInkIs() {
    val image =
      images {
          Image(
            Square(Color.Red, 24),
            null,
            Modifier.padding(start = 10.dp, top = 20.dp).size(48.dp),
            contentScale = ContentScale.None,
          )
        }
        .image()

    // The painter is centered: 12 dp inside the 48 dp node at (10 dp, 20 dp).
    assertThat(image.bounds).isEqualTo(dp(22, 32, 46, 56))
    assertThat(image.bounds).isEqualTo(redInk())
    assertThat(image.fingerprint.hex).isEqualTo("ff00".repeat(36))
  }

  @Test
  fun contentScale_isApplied() {
    val image =
      images {
          Image(
            Square(Color.Red, 24),
            null,
            Modifier.padding(start = 10.dp, top = 20.dp).size(48.dp),
            contentScale = ContentScale.Fit,
          )
        }
        .image()

    assertThat(image.bounds).isEqualTo(dp(10, 20, 58, 68))
    assertThat(image.bounds).isEqualTo(redInk())
  }

  @Test
  fun iconTint_isPartOfTheImage() {
    val image = images { Icon(Square(Color.White, 24), null, tint = Color.Blue) }.image()

    assertThat(image.fingerprint.hex).isEqualTo("f00f".repeat(36))
  }

  @Test
  fun backgroundOfAnEarlierModifier_isNotPartOfTheImage() {
    val plain = images { Image(Square(Color.Red, 24), null, Modifier.padding(8.dp)) }.image()
    val overBlue =
      images { Image(Square(Color.Red, 24), null, Modifier.background(Color.Blue).padding(8.dp)) }
        .image()

    assertThat(overBlue.fingerprint).isEqualTo(plain.fingerprint)
    assertThat(overBlue.bounds).isEqualTo(plain.bounds)
  }

  @Test
  fun backgroundsCanvasAndText_areNotImages() {
    val aspects = images {
      Column {
        Box(Modifier.size(24.dp).background(Color.Red))
        Canvas(Modifier.size(24.dp)) { drawRect(Color.Red) }
        BasicText("Text")
      }
    }

    assertThat(aspects).isEmpty()
  }

  @Test
  fun material3Toggles_drawNoImage() {
    val aspects = images {
      MaterialTheme {
        Column {
          Checkbox(checked = true, onCheckedChange = null)
          RadioButton(selected = true, onClick = null)
          Switch(checked = true, onCheckedChange = null)
        }
      }
    }

    assertThat(aspects).isEmpty()
  }

  /**
   * A `TextFieldState` field paints its text with a node that draws and measures, below the node
   * that holds its semantics; it is text, not an image, whether the field is empty or not. The
   * deprecated value-based `BasicTextField` is still used by apps and must draw no image too.
   */
  @Suppress("DEPRECATION")
  @Test
  fun textFields_drawNoImage() {
    val aspects = images {
      Column {
        BasicTextField(rememberTextFieldState("Typed"))
        BasicTextField(rememberTextFieldState(""))
        BasicTextField("Value", onValueChange = {})
        BasicTextField("", onValueChange = {})
      }
    }

    assertThat(aspects).isEmpty()
  }

  @Test
  fun imageThatDrawsNothing_isUnverified() {
    val aspect = images { Image(ColorPainter(Color.Transparent), null, Modifier.size(24.dp)) }

    assertThat((aspect.single() as UnverifiedAspect).reason)
      .isEqualTo("image node draws nothing; its image may not load")
  }

  @Test
  fun inkCutByAClippingAncestor_isCut() {
    val image =
      images {
          Box(Modifier.padding(start = 10.dp, top = 20.dp).size(48.dp, 24.dp).clipToBounds()) {
            // 48 dp tall in a 24 dp box: centered, it overflows by 12 dp above and below.
            Image(Square(Color.Red, 48), null, Modifier.requiredSize(48.dp))
          }
        }
        .image()

    assertThat(image.bounds).isEqualTo(dp(10, 20, 58, 44))
    assertThat(image.bounds).isEqualTo(redInk())
    assertThat(image.fingerprint.hex).isEqualTo("ff00".repeat(36))
  }

  @Test
  fun movedImage_isWhereItIsPlaced() {
    val image =
      images { Image(Square(Color.Red, 24), null, Modifier.offset(x = 7.dp, y = 3.dp)) }.image()

    assertThat(image.bounds).isEqualTo(dp(7, 3, 31, 27))
    assertThat(image.bounds).isEqualTo(redInk())
  }

  /**
   * A node turned by a multiple of 90 degrees, or mirrored, by a graphics layer shows its image
   * turned: the aspect is the box of the turned ink, and its fingerprint is that of the turned
   * pixels, the same as an upright node that draws them, and not the same as the image drawn
   * upright, as for a View (`ViewImageCaptureTest`).
   */
  @Test
  fun turnedOrMirroredImage_isTheImageAsShown() {
    val place = Modifier.padding(start = 10.dp, top = 20.dp)
    val upright =
      images { Image(Halves(24, 8, Color.Red, Color.Blue, leftAndRight = true), null, place) }
        .image()
    val cases =
      listOf(
        Modifier.rotate(90f) to Halves(8, 24, Color.Red, Color.Blue, leftAndRight = false),
        Modifier.rotate(180f) to Halves(24, 8, Color.Blue, Color.Red, leftAndRight = true),
        Modifier.graphicsLayer(rotationZ = 270f) to
          Halves(8, 24, Color.Blue, Color.Red, leftAndRight = false),
        Modifier.scale(-1f, 1f) to Halves(24, 8, Color.Blue, Color.Red, leftAndRight = true),
      )
    for ((turn, shownPainter) in cases) {
      val shown = images { Image(shownPainter, null, place) }.image()
      val turned =
        images {
            Image(Halves(24, 8, Color.Red, Color.Blue, leftAndRight = true), null, place.then(turn))
          }
          .image()
      val box =
        if (shown.bounds.width < upright.bounds.width) dp(18, 12, 26, 36) else upright.bounds

      assertThat(turned.bounds).isEqualTo(box)
      assertThat(turned.fingerprint).isEqualTo(shown.fingerprint)
      assertThat(turned.fingerprint).isNotEqualTo(upright.fingerprint)
    }
  }

  /**
   * Compose computes a layer's turn with `sin` and `cos` in floats: turned by 90 degrees at the
   * window's origin, the node's top left corner is 1e-6 pixels below the top, which is rounding,
   * not a turn.
   */
  @Test
  fun imageTurnedAtTheOrigin_isTheImageAsShown() {
    val shown =
      images { Image(Halves(24, 24, Color.Red, Color.Blue, leftAndRight = false), null) }.image()

    val turned =
      images {
          Image(
            Halves(24, 24, Color.Red, Color.Blue, leftAndRight = true),
            null,
            Modifier.rotate(90f),
          )
        }
        .image()

    assertThat(turned.fingerprint).isEqualTo(shown.fingerprint)
    assertThat(turned.bounds.left).isWithin(ROUNDING_PX).of(0f)
    assertThat(turned.bounds.top).isWithin(ROUNDING_PX).of(0f)
    assertThat(turned.bounds.right).isWithin(ROUNDING_PX).of(48f)
    assertThat(turned.bounds.bottom).isWithin(ROUNDING_PX).of(48f)
  }

  @Test
  fun quarterTurnedImage_coversItsTurnedInk() {
    val aspect =
      images {
          Image(
            Halves(24, 8, Color.Red, Color.White, leftAndRight = true),
            null,
            Modifier.padding(start = 10.dp, top = 20.dp).rotate(90f),
          )
        }
        .image()

    assertThat(aspect.bounds).isEqualTo(dp(18, 12, 26, 36))
    assertThat(redInk()).isEqualTo(dp(18, 12, 26, 24))
  }

  @Test
  fun rotatedImage_isUnverified() {
    val aspect = images { Image(Square(Color.Red, 24), null, Modifier.rotate(45f)) }

    assertThat((aspect.single() as UnverifiedAspect).reason)
      .isEqualTo("image is rotated by an angle that is not a multiple of 90 degrees")
  }

  // Drawables.

  @Test
  fun backgroundAndCanvas_areDrawablesWhereTheirInkIs() {
    val drawables = drawables {
      Box(Modifier.padding(start = 10.dp, top = 20.dp)) {
        Box(Modifier.size(24.dp).background(Color.Red))
        Canvas(Modifier.offset(x = 50.dp).size(24.dp)) { drawRect(Color.Blue) }
      }
    }

    assertThat(drawables).hasSize(2)
    assertThat(drawables[0].bounds).isEqualTo(dp(10, 20, 34, 44))
    assertThat(drawables[0].fingerprint.hex).isEqualTo("ff00".repeat(36))
    assertThat(drawables[1].bounds).isEqualTo(dp(60, 20, 84, 44))
    assertThat(drawables[1].fingerprint.hex).isEqualTo("f00f".repeat(36))
  }

  @Test
  fun imageNode_isNotADrawable() {
    val drawables = drawables { Image(Square(Color.Red, 24), null) }

    assertThat(drawables).isEmpty()
  }

  @Test
  fun drawableThatDrawsNothing_isLeftOut() {
    val drawables = drawables { Canvas(Modifier.size(24.dp)) {} }

    assertThat(drawables).isEmpty()
  }

  // Coil.

  @OptIn(ReportOnly::class)
  @Test
  fun source_isWhatTheFirstAdapterThatKnowsNamesFromTheElementValues() {
    val square = Square(Color.Red, 24)
    val seen = ArrayList<Any?>()
    val named = SourceAdapter { values ->
      seen.addAll(values)
      if (square in values) "url:https://example.com/a.png" else null
    }
    val unknown = SourceAdapter { null }

    val plain = images { Image(square, null) }.image()
    val sourced =
      images(listOf(unknown, named, SourceAdapter { "url:second" })) { Image(square, null) }

    assertThat(plain.source).isNull()
    assertThat(sourced.image().source).isEqualTo("url:https://example.com/a.png")
    assertThat(sourced.image().copy(source = null)).isEqualTo(plain)
    assertThat(seen).contains(square)
  }

  @OptIn(ReportOnly::class)
  @Test
  fun source_adapterAlsoGetsTheSemanticsValuesOfTheImageNodeOnly() {
    val square = Square(Color.Red, 24)
    val seen = ArrayList<Any?>()
    val adapter =
      object : ViewCaptureAdapter, ComposeCaptureAdapter {
        override fun capture(node: ViewNode): List<Aspect> = emptyList()

        override fun imageSource(values: List<Any?>): String? = null

        override fun imageSource(values: List<Any?>, semanticsValues: List<Any?>): String? {
          seen.addAll(semanticsValues)
          return if (listOf("star") in semanticsValues) "@drawable/star" else null
        }
      }

    val image =
      images(listOf(adapter)) {
        Box(Modifier.semantics { contentDescription = "parent" }) { Image(square, "star") }
      }

    assertThat(image.image().source).isEqualTo("@drawable/star")
    assertThat(seen).doesNotContain(listOf("parent"))
  }

  /** A View adapter that captures nothing and names Compose image sources with [source]. */
  private class SourceAdapter(private val source: (List<Any?>) -> String?) :
    ViewCaptureAdapter, ComposeCaptureAdapter {
    override fun capture(node: ViewNode): List<Aspect> = emptyList()

    override fun imageSource(values: List<Any?>): String? = source(values)
  }

  @Test
  fun asyncImage_loadedByAnImageLoader_isTheSameImageAsTheBitmap() {
    val bitmap = redSquare(48)
    val engine =
      FakeImageLoaderEngine.Builder()
        .default(BitmapDrawable(activity.resources, bitmap).asImage())
        .build()
    val loader =
      ImageLoader.Builder(activity)
        .components { add(engine) }
        .coroutineContext(Dispatchers.Unconfined)
        .build()

    val loaded =
      images { AsyncImage("https://example.com/a.png", null, loader, Modifier.size(24.dp)) }.image()
    val direct = images { Image(BitmapPainter(bitmap.asImageBitmap()), null) }.image()

    assertThat(loaded.bounds).isEqualTo(direct.bounds)
    assertThat(loaded.fingerprint).isEqualTo(direct.fingerprint)
  }

  @Test
  fun asyncImage_thatDoesNotLoad_isUnverified() {
    val loader = ImageLoader.Builder(activity).coroutineContext(Dispatchers.Unconfined).build()

    val aspect = images {
      AsyncImage("https://example.com/a.png", null, loader, Modifier.size(24.dp))
    }

    assertThat((aspect.single() as UnverifiedAspect).reason)
      .isEqualTo("image node draws nothing; its image may not load")
  }

  @Test
  fun asyncImage_errorImage_isCapturedAsDrawn() {
    val loader = ImageLoader.Builder(activity).coroutineContext(Dispatchers.Unconfined).build()

    val image =
      images {
          AsyncImage(
            "https://example.com/a.png",
            null,
            loader,
            Modifier.size(24.dp),
            error = Square(Color.Red, 24),
          )
        }
        .image()

    assertThat(image.bounds).isEqualTo(redInk())
    assertThat(image.fingerprint.hex).isEqualTo("ff00".repeat(36))
  }

  // Harness.

  /**
   * A painter that fills a square of [sizeDp] with [color], with an intrinsic size like an icon.
   */
  private class Square(private val color: Color, private val sizeDp: Int) : Painter() {
    override val intrinsicSize: Size
      get() = Size(sizeDp * 2f, sizeDp * 2f)

    override fun DrawScope.onDraw() {
      drawRect(color)
    }
  }

  /**
   * A painter of [widthDp] x [heightDp] whose first half is [first] and second half [second]: left
   * and right if [leftAndRight], otherwise top and bottom.
   */
  private class Halves(
    private val widthDp: Int,
    private val heightDp: Int,
    private val first: Color,
    private val second: Color,
    private val leftAndRight: Boolean,
  ) : Painter() {
    override val intrinsicSize: Size
      get() = Size(widthDp * 2f, heightDp * 2f)

    override fun DrawScope.onDraw() {
      if (leftAndRight) {
        drawRect(first, size = Size(size.width / 2, size.height))
        drawRect(second, Offset(size.width / 2, 0f), Size(size.width / 2, size.height))
      } else {
        drawRect(first, size = Size(size.width, size.height / 2))
        drawRect(second, Offset(0f, size.height / 2), Size(size.width, size.height / 2))
      }
    }
  }

  private fun redSquare(sizePx: Int): Bitmap =
    Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888).apply {
      eraseColor(AndroidColor.RED)
    }

  private fun dp(left: Int, top: Int, right: Int, bottom: Int) =
    PxRect.of(left * 2, top * 2, right * 2, bottom * 2)

  /**
   * Shows [content] at the top left of a white window and returns the images and unverified nodes.
   */
  private fun images(
    adapters: List<ViewCaptureAdapter> = emptyList(),
    content: @Composable () -> Unit,
  ): List<Aspect> {
    val root =
      ComposeView(activity).apply {
        setContent { Box(Modifier.fillMaxSize().background(Color.White)) { content() } }
      }
    activity.setContentView(root)
    check(ScreenSettle.settle(root, TestMainLooper::idle))
    val aspects = ScreenCapture.capture(root, adapters).aspects
    return aspects.filter { it is ImageAspect || it is UnverifiedAspect }
  }

  /**
   * Shows [content] as [images] does and returns the drawables, without the white background of the
   * window's root.
   */
  private fun drawables(content: @Composable () -> Unit): List<DrawableAspect> {
    val root =
      ComposeView(activity).apply {
        setContent { Box(Modifier.fillMaxSize().background(Color.White)) { content() } }
      }
    activity.setContentView(root)
    check(ScreenSettle.settle(root, TestMainLooper::idle))
    val drawables = ScreenCapture.capture(root).aspects.filterIsInstance<DrawableAspect>()
    check(drawables[0].fingerprint.hex == "ffff".repeat(36)) { "Not the root: ${drawables[0]}" }
    return drawables.drop(1)
  }

  /** The single aspect of this list, which must be an image. */
  private fun List<Aspect>.image(): ImageAspect {
    val aspect = single()
    check(aspect is ImageAspect) { "Not an image: $aspect" }
    return aspect
  }

  /** The box of the red pixels of a hardware rendering of the window, in window pixels. */
  private fun redInk(): PxRect = RedInk.box(activity)

  @Test
  fun customImageElement_isCapturedWithCandidatesWithoutInspectingProperties() {
    val root =
      ComposeView(activity).apply {
        setContent {
          Box(Modifier.fillMaxSize().background(Color.White)) {
            Box(Modifier.then(CustomRedImageElement))
          }
        }
      }
    activity.setContentView(root)
    check(ScreenSettle.settle(root, TestMainLooper::idle))

    val image =
      ScreenCapture.capture(root, imageCandidates = listOf(android.R.drawable.star_on))
        .aspects
        .filterIsInstance<ImageAspect>()
        .single()

    assertThat(image.fingerprint.hex).isEqualTo("ff00".repeat(36))
  }

  private object CustomRedImageElement : ModifierNodeElement<CustomRedImageNode>() {
    override fun create(): CustomRedImageNode = CustomRedImageNode()

    override fun update(node: CustomRedImageNode) {}

    override fun InspectorInfo.inspectableProperties() {
      throw AssertionError("Custom ModifierNodeElement must not be reflectively inspected")
    }

    override fun hashCode(): Int = 1

    override fun equals(other: Any?): Boolean = other === this
  }

  private class CustomRedImageNode : Modifier.Node(), LayoutModifierNode, DrawModifierNode {
    override fun MeasureScope.measure(
      measurable: Measurable,
      constraints: Constraints,
    ): MeasureResult {
      val placeable = measurable.measure(Constraints.fixed(48, 48))
      return layout(48, 48) { placeable.place(0, 0) }
    }

    override fun ContentDrawScope.draw() {
      drawRect(Color.Red)
    }
  }

  private companion object {
    /** Far above the float rounding of a turned layer (1e-6 pixels), far below a pixel. */
    const val ROUNDING_PX = 1e-3f
  }
}
