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
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.UnverifiedAspect
import com.google.uiverification.capture.view.ViewNode
import com.google.uiverification.capture.view.ViewTraversal
import com.google.uiverification.testing.WindowPixels
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Checks Compose text geometry against the pixels the text is drawn with.
 *
 * Each case draws red text, renders the composition, and compares the captured geometry with the
 * box of red pixels (the ink), as `ViewTextInkTest` does for Views.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComposeTextInkTest {

  @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

  @Test
  fun nestedPadding() = assertMatchesInk {
    Box(Modifier.padding(start = 13.dp, top = 9.dp)) {
      Column(Modifier.padding(start = 7.dp, top = 5.dp)) { Red("Hello", Modifier.padding(4.dp)) }
    }
  }

  @Test
  fun scrolled() {
    val state = ScrollState(0)
    composeRule.setContent {
      Box(Modifier.fillMaxSize()) {
        Column(Modifier.verticalScroll(state)) {
          Spacer(Modifier.height(500.dp))
          Red("Hello")
          Spacer(Modifier.height(1500.dp))
        }
      }
    }
    val unused = composeRule.runOnUiThread { state.dispatchRawDelta(700f) }
    composeRule.waitForIdle()

    assertThat(state.value).isEqualTo(700)
    check(baselineOnInk = true, horizontalSlack = SIDE_BEARING_PX)
  }

  @Test fun hebrewString() = assertScript { Red("שלום עולם", Modifier.width(300.dp)) }

  @Test
  fun hebrewAnnotatedString() = assertScript {
    BasicText(
      AnnotatedString("שלום עולם"),
      Modifier.width(300.dp),
      style = TextStyle(color = Color.Red, fontSize = 16.sp),
    )
  }

  @Test fun arabicString() = assertScript { Red("مرحبا بالعالم", Modifier.width(300.dp)) }

  @Test fun chinese() = assertScript { Red("你好世界") }

  @Test fun thai() = assertScript { Red("สวัสดีครับ") }

  @Test fun devanagari() = assertScript { Red("नमस्ते दुनिया") }

  // Alignment. Each case compares an aligned line with the same line aligned to the start: the
  // glyphs and their side bearings are the same, so the captured extent must move exactly as the
  // ink moves, within half a pixel.

  @Test
  fun alignedLinesMoveAsTheirInkMoves() {
    var scene by mutableStateOf(Aligned(ALIGNMENT_TEXTS.first(), 600, TextAlign.Start, rtl = false))
    composeRule.setContent {
      val direction = if (scene.rtl) LayoutDirection.Rtl else LayoutDirection.Ltr
      CompositionLocalProvider(LocalLayoutDirection provides direction) {
        Box(Modifier.fillMaxSize()) {
          BasicText(
            scene.text,
            Modifier.width(with(LocalDensity.current) { scene.widthPx.toDp() }),
            style = TextStyle(color = Color.Red, fontSize = 16.sp, textAlign = scene.align),
          )
        }
      }
    }
    for (text in ALIGNMENT_TEXTS) {
      for (widthPx in listOf(600, 601)) {
        scene = Aligned(text, widthPx, TextAlign.Start, rtl = false)
        val start = aspectAndInk()
        val others =
          listOf(
            Aligned(text, widthPx, TextAlign.End, rtl = false),
            Aligned(text, widthPx, TextAlign.Center, rtl = false),
            Aligned(text, widthPx, TextAlign.Start, rtl = true),
          )
        for (other in others) {
          scene = other
          val moved = aspectAndInk()
          val message = "$other\nstart=$start\nmoved=$moved"
          assertWithMessage(message)
            .that(moved.aspect.bounds.left - start.aspect.bounds.left)
            .isWithin(HALF_PX)
            .of(moved.ink.left - start.ink.left)
          assertWithMessage(message)
            .that(moved.aspect.bounds.right - start.aspect.bounds.right)
            .isWithin(HALF_PX)
            .of(moved.ink.right - start.ink.right)
        }
      }
    }
  }

  // Lines that are drawn.

  @Test
  fun maxLinesWithoutEllipsisReportsTheLinesDrawn() {
    composeRule.setContent {
      Box(Modifier.fillMaxSize()) { Red(LONG, Modifier.width(100.dp), maxLines = 2) }
    }
    check(baselineOnInk = true, horizontalSlack = SIDE_BEARING_PX)
    val aspect = capture<TextAspect>(hostNode())
    assertThat(aspect.text).isEqualTo("Hello World Hello World")
    assertThat(aspect.lineCount).isEqualTo(2)
  }

  @Test
  fun ellipsizedLineEndsWithTheEllipsis() {
    composeRule.setContent {
      Box(Modifier.fillMaxSize()) {
        Red(LONG, Modifier.width(120.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
      }
    }
    check(baselineOnInk = true, horizontalSlack = SIDE_BEARING_PX)
    val aspect = capture<TextAspect>(hostNode())
    assertThat(aspect.text).isEqualTo("Hello World He…")
    assertThat(aspect.lineCount).isEqualTo(1)
    assertThat(aspect.fullText).isEqualTo(LONG)
  }

  @Test
  fun ellipsizedLastOfTwoLines() {
    composeRule.setContent {
      Box(Modifier.fillMaxSize()) {
        Red("$LONG $LONG", Modifier.width(100.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
      }
    }
    check(baselineOnInk = true, horizontalSlack = SIDE_BEARING_PX)
    val aspect = capture<TextAspect>(hostNode())
    assertThat(aspect.text).startsWith("Hello World Hello")
    assertThat(aspect.text).endsWith("…")
    assertThat(aspect.lineCount).isEqualTo(2)
  }

  @Test
  fun lineCutByTheHeight_isClipped() {
    composeRule.setContent {
      Box(Modifier.fillMaxSize()) { Red(LONG, Modifier.width(100.dp).height(30.dp)) }
    }
    val aspect = assertClipped()
    assertThat(aspect.text).startsWith("Hello World")
  }

  @Test
  fun visibleOverflowDrawsEveryLine() {
    composeRule.setContent {
      Box(Modifier.fillMaxSize()) {
        Red(LONG, Modifier.width(100.dp).height(30.dp), overflow = TextOverflow.Visible)
      }
    }
    check(baselineOnInk = true, horizontalSlack = SIDE_BEARING_PX)
    val aspect = capture<TextAspect>(hostNode())
    assertThat(aspect.lineCount).isEqualTo(3)
  }

  @Test
  fun unwrappedLineCutAtTheSide_isClippedWithAllItsCharacters() {
    composeRule.setContent {
      Box(Modifier.fillMaxSize()) { Red(LONG, Modifier.width(100.dp), softWrap = false) }
    }
    assertThat(assertClipped().text).isEqualTo(LONG)
  }

  @Test
  fun startEllipsisIsUnverified() {
    composeRule.setContent {
      Box(Modifier.fillMaxSize()) {
        Red(LONG, Modifier.width(120.dp), maxLines = 1, overflow = TextOverflow.StartEllipsis)
      }
    }
    assertUnverified(ComposeTextCapture.ELLIPSIZED_AT_START_OR_MIDDLE)
  }

  // The width the drawn paragraph is laid out at. `BasicText` lays out its text at the width it
  // measures, which can be narrower or wider than the width it is offered, and places aligned
  // lines within that width.

  @Test fun wrappedContentInARightToLeftLayout() = assertMatchesInk { Rtl { Red("Hello") } }

  @Test
  fun wrappedContentCentered() = assertMatchesInk { Red("Hello", textAlign = TextAlign.Center) }

  @Test
  fun wrappedContentEndAlignedWithinAMaximumWidth() = assertMatchesInk {
    Red("Hello", Modifier.widthIn(max = 300.dp), textAlign = TextAlign.End)
  }

  @Test
  fun wrappedContentInARightToLeftLayoutWithinAMaximumWidth() = assertMatchesInk {
    Rtl { Red("Hello", Modifier.widthIn(max = 300.dp)) }
  }

  @Test
  fun unwrappedShortTextEndAligned() = assertMatchesInk {
    Red("Hello", Modifier.width(300.dp), softWrap = false, textAlign = TextAlign.End)
  }

  @Test
  fun unwrappedEllipsizedTextShowsOneLine() {
    composeRule.setContent {
      Box(Modifier.fillMaxSize()) {
        Red(
          "Hello World\nHello World",
          Modifier.width(60.dp),
          softWrap = false,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
    check(baselineOnInk = true, horizontalSlack = SIDE_BEARING_PX)
    val aspect = capture<TextAspect>(hostNode())
    assertThat(aspect.lineCount).isEqualTo(1)
    assertThat(aspect.text).endsWith("…")
  }

  // Harness.

  @Composable
  private fun Red(
    text: String,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    textAlign: TextAlign = TextAlign.Unspecified,
  ) =
    BasicText(
      text,
      modifier,
      style = TextStyle(color = Color.Red, fontSize = 16.sp, textAlign = textAlign),
      overflow = overflow,
      softWrap = softWrap,
      maxLines = maxLines,
    )

  @Composable
  private fun Rtl(content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl, content = content)

  private data class Aligned(
    val text: String,
    val widthPx: Int,
    val align: TextAlign,
    val rtl: Boolean,
  )

  private data class AspectAndInk(val aspect: TextAspect, val ink: InkBox)

  private fun aspectAndInk(): AspectAndInk {
    composeRule.waitForIdle()
    val host = hostNode()
    return AspectAndInk(capture<TextAspect>(host), redInk(host))
  }

  /** Returns the first text aspect captured under [host], which must be a [T]. */
  private inline fun <reified T : Aspect> capture(host: ViewNode): T {
    val aspect =
      ComposeTraversal.visibleNodes(host).firstNotNullOf { ComposeTextCapture.capture(it) }
    assertThat(aspect).isInstanceOf(T::class.java)
    return aspect as T
  }

  /** Asserts that the host's text is cut by its clip, and returns it. */
  private fun assertClipped(): TextAspect {
    val aspect = capture<TextAspect>(hostNode())
    assertThat(aspect.clipped).isTrue()
    assertThat(aspect.unobservable).containsAtLeastElementsIn(TextAspect.CLIPPED_GEOMETRY)
    return aspect
  }

  private fun assertUnverified(reason: String) {
    assertThat(capture<UnverifiedAspect>(hostNode()).reason).isEqualTo(reason)
  }

  private fun assertMatchesInk(content: @Composable () -> Unit) {
    composeRule.setContent { Box(Modifier.fillMaxSize()) { content() } }
    check(baselineOnInk = true, horizontalSlack = SIDE_BEARING_PX)
  }

  /**
   * Glyphs of some scripts have wide side bearings; the ink only has to fill most of the extent.
   */
  private fun assertScript(content: @Composable () -> Unit) {
    composeRule.setContent { Box(Modifier.fillMaxSize()) { content() } }
    check(baselineOnInk = false, horizontalSlack = SCRIPT_SLACK_PX)
  }

  private fun check(baselineOnInk: Boolean, horizontalSlack: Float) {
    val host = hostNode()
    val aspect = capture<TextAspect>(host)
    val ink = redInk(host)
    val message = "aspect=$aspect\nink=$ink"
    assertWithMessage(message).that(ink.left).isAtLeast(aspect.bounds.left - SIDE_BEARING_PX)
    assertWithMessage(message).that(ink.left).isAtMost(aspect.bounds.left + horizontalSlack)
    assertWithMessage(message).that(ink.right).isAtMost(aspect.bounds.right + SIDE_BEARING_PX)
    assertWithMessage(message).that(ink.right).isAtLeast(aspect.bounds.right - horizontalSlack)
    val style = checkNotNull(aspect.style) { "Text aspect has no style" }
    val em = style.fontSize
    assertWithMessage(message).that(ink.top).isAtLeast(aspect.firstBaseline - 2 * em)
    assertWithMessage(message).that(ink.bottom).isAtMost(aspect.lastBaseline + em)
    if (baselineOnInk) {
      assertWithMessage(message).that(ink.bottom).isWithin(BASELINE_PX).of(aspect.lastBaseline)
    }
  }

  private data class InkBox(val left: Float, val top: Float, val right: Float, val bottom: Float)

  /** Returns what the window shows in [host]'s area once the screen is idle ([WindowPixels]). */
  private fun hostPixels(host: View): Bitmap {
    composeRule.waitForIdle()
    return WindowPixels.of(composeRule.activity.window, host)
  }

  private fun redInk(host: ViewNode): InkBox {
    val bitmap = hostPixels(host.view)
    val origin = IntArray(2).also { host.view.getLocationInWindow(it) }
    var left = Int.MAX_VALUE
    var top = Int.MAX_VALUE
    var right = Int.MIN_VALUE
    var bottom = Int.MIN_VALUE
    for (y in 0 until bitmap.height) {
      for (x in 0 until bitmap.width) {
        val p = bitmap.getPixel(x, y)
        val red = AndroidColor.red(p) - maxOf(AndroidColor.green(p), AndroidColor.blue(p))
        if (red < RED_THRESHOLD) continue
        left = minOf(left, x)
        top = minOf(top, y)
        right = maxOf(right, x + 1)
        bottom = maxOf(bottom, y + 1)
      }
    }
    check(left <= right) { "no red ink drawn" }
    return InkBox(
      (origin[0] + left).toFloat(),
      (origin[1] + top).toFloat(),
      (origin[0] + right).toFloat(),
      (origin[1] + bottom).toFloat(),
    )
  }

  private fun hostNode(): ViewNode =
    ViewTraversal.visibleNodes(composeRule.activity.window.decorView).single {
      LayoutNodeBridge.root(it.view) != null
    }

  private companion object {
    /** 1.5 dp at the test density (xhdpi, 2 pixels per dp). */
    const val SIDE_BEARING_PX = 3f

    /** 1 dp at the test density. */
    const val BASELINE_PX = 2f

    /** 4 dp at the test density: glyphs of some scripts have wide side bearings. */
    const val SCRIPT_SLACK_PX = 8f

    const val RED_THRESHOLD = 60

    /** Half a pixel. */
    const val HALF_PX = 0.5f

    /** Wraps at 100 dp into "Hello World", "Hello World", and "Hello". */
    const val LONG = "Hello World Hello World Hello"

    /** Texts whose widths have different fractions, so aligned lines start at different phases. */
    val ALIGNMENT_TEXTS = listOf("Hello World", "Hi", "W", "l1l", "Typography")
  }
}
