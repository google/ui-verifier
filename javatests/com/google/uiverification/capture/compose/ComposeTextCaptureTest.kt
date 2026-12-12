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

import android.graphics.Color as AndroidColor
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle as ComposeTextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.Argb
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.ReportOnly
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.UnverifiedAspect
import com.google.uiverification.capture.view.ViewNode
import com.google.uiverification.capture.view.ViewTraversal
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
class ComposeTextCaptureTest {

  @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

  // Content.

  @OptIn(ReportOnly::class)
  @Test
  fun textIsTheDisplayedString() {
    composeRule.setContent { Text("Hello") }

    val aspect = singleText()
    assertThat(aspect.text).isEqualTo("Hello")
    assertThat(aspect.lineCount).isEqualTo(1)
    assertThat(aspect.provenance).startsWith("compose ")
  }

  @Test
  fun surroundingWhitespaceIsRemoved() {
    composeRule.setContent { Text("  Hello \n") }

    assertThat(singleText().text).isEqualTo("Hello")
  }

  @Test
  fun blankTextHasNoAspect() {
    composeRule.setContent { Text("   ") }

    assertThat(aspects()).isEmpty()
  }

  @Test
  fun nodesWithoutTextHaveNoAspect() {
    composeRule.setContent { Column { Box(Modifier.padding(4.dp)) } }

    assertThat(aspects()).isEmpty()
  }

  @Test
  fun semanticsTextWithoutALayoutIsUnverified() {
    composeRule.setContent {
      Box(Modifier.size(10.dp).semantics { text = AnnotatedString("label") })
    }

    val aspect = aspects().single()
    assertThat(aspect).isInstanceOf(UnverifiedAspect::class.java)
    assertThat((aspect as UnverifiedAspect).reason).isEqualTo(ComposeTextCapture.NO_LAYOUT_RESULT)
  }

  @Suppress("DEPRECATION")
  @Test
  fun legacyTextFieldTextIsCaptured() {
    composeRule.setContent { BasicTextField(value = "typed", onValueChange = {}) }

    assertThat(singleText().text).isEqualTo("typed")
  }

  @Test
  fun textFieldTextIsCaptured() {
    composeRule.setContent { BasicTextField(state = rememberTextFieldState("typed")) }

    assertThat(singleText().text).isEqualTo("typed")
  }

  @Test
  fun emptyTextFieldHasNoAspect() {
    composeRule.setContent { BasicTextField(state = rememberTextFieldState("")) }

    assertThat(aspects()).isEmpty()
  }

  // Geometry.

  @Test
  fun multipleLinesAreCountedAndLocatedByBaselines() {
    composeRule.setContent { Text("first\nsecond", fontSize = 20.sp) }

    val aspect = singleText()
    assertThat(aspect.lineCount).isEqualTo(2)
    // Positions are in pixels: 20 sp is 40 px at density 2 and font scale 1.
    assertThat(aspect.lastBaseline).isGreaterThan(aspect.firstBaseline + 38f)
    assertThat(aspect.bounds.bottom).isEqualTo(aspect.lastBaseline)
    assertThat(aspect.bounds.top).isEqualTo(aspect.firstBaseline - 40f)
  }

  @Test
  fun linesAreOffsetByTheNodesOwnPadding() {
    composeRule.setContent {
      Column {
        Text("Hello", fontSize = 20.sp)
        Text("Hello", Modifier.padding(start = 10.dp, top = 30.dp), fontSize = 20.sp)
      }
    }

    val (plain, padded) = aspects().map { it as TextAspect }
    val (plainNode, paddedNode) = textNodes()
    val host = hostNode().bounds
    // A node's bounds are its content area, inside the padding of 10 and 30 dp (20 and 60 px).
    assertThat(paddedNode.bounds.left).isEqualTo(host.left + 20f)
    assertThat(paddedNode.bounds.top).isEqualTo(plainNode.bounds.bottom + 60f)
    // The lines sit at the same place relative to the content area.
    assertThat(padded.bounds.left - paddedNode.bounds.left)
      .isWithin(0.01f)
      .of(plain.bounds.left - plainNode.bounds.left)
    assertThat(padded.firstBaseline - paddedNode.bounds.top)
      .isWithin(0.01f)
      .of(plain.firstBaseline - plainNode.bounds.top)
    assertThat(padded.bounds.width).isWithin(0.01f).of(plain.bounds.width)
  }

  @Test
  fun centeredLineStartsInsideItsBox() {
    composeRule.setContent {
      Text("Hi", Modifier.width(200.dp), fontSize = 20.sp, textAlign = TextAlign.Center)
    }

    val aspect = singleText()
    val host = hostNode().bounds
    assertThat(aspect.bounds.width).isLessThan(200f)
    // Centered: equal space on both sides within the 200 dp (400 px) box, within one pixel.
    assertThat(aspect.bounds.left - host.left)
      .isWithin(1f)
      .of(host.left + 400f - aspect.bounds.right)
  }

  // Style.

  @Test
  fun zeroWidthTextDrawsNothing() {
    composeRule.setContent { Text("\u200B\u200B", Modifier.width(100.dp)) }

    assertThat(aspects()).isEmpty()
  }

  @Test
  fun scaledTextIsUnverified() {
    composeRule.setContent { Text("Hello", Modifier.graphicsLayer(scaleX = 1.5f)) }

    assertThat(aspects().single()).isInstanceOf(UnverifiedAspect::class.java)
  }

  @Test
  fun uniformlyScaledTextReportsScaledGeometryAndFontSize() {
    composeRule.setContent {
      Column {
        Text("Hello", fontSize = 20.sp)
        Box(Modifier.scale(0.5f)) { Text("Hello", fontSize = 20.sp) }
      }
    }

    val (plain, scaled) = aspects().map { it as TextAspect }
    assertThat(scaled.text).isEqualTo("Hello")
    assertThat(scaled.style!!.fontSize).isWithin(0.01f).of(plain.style!!.fontSize * 0.5f)
    assertThat(scaled.bounds.width).isWithin(0.1f).of(plain.bounds.width * 0.5f)
    assertThat(scaled.bounds.height).isWithin(0.1f).of(plain.bounds.height * 0.5f)
  }

  @Test
  fun rotatedTextIsUnverified() {
    composeRule.setContent { Text("Hello", Modifier.rotate(10f)) }

    assertThat(aspects().single()).isInstanceOf(UnverifiedAspect::class.java)
  }

  @Test
  fun textInAScaledComposeViewIsUnverified() {
    composeRule.setContent { Text("Hello") }
    val unused = composeRule.runOnUiThread {
      val content = composeRule.activity.findViewById<ViewGroup>(android.R.id.content)
      content.scaleX = 0.5f
    }
    composeRule.waitForIdle()

    assertThat(aspects().single()).isInstanceOf(UnverifiedAspect::class.java)
  }

  @Test
  fun translatedTextIsLocated() {
    var offset by mutableFloatStateOf(0f)
    composeRule.setContent {
      // The box keeps the moved text inside the composition, which would otherwise clip it.
      Box(Modifier.size(200.dp)) { Text("Hello", Modifier.graphicsLayer { translationY = offset }) }
    }
    val plain = singleText().firstBaseline
    offset = 40f
    composeRule.waitForIdle()

    // The translation is in pixels, as the capture is.
    assertThat(singleText().firstBaseline - plain).isEqualTo(40f)
  }

  @Test
  fun styleIsTheResolvedDrawingStyle() {
    composeRule.setContent {
      Text(
        "Hello",
        color = Color.Red,
        fontSize = 20.sp,
        fontWeight = FontWeight.Bold,
        fontStyle = FontStyle.Italic,
      )
    }

    val style = checkNotNull(singleText().style) { "Text aspect has no style" }
    assertThat(style.color).isEqualTo(Argb(AndroidColor.RED))
    // 20 sp at density 2 and font scale 1.
    assertThat(style.fontSize).isEqualTo(40f)
    assertThat(style.fontWeight).isEqualTo(700)
    assertThat(style.italic).isTrue()
  }

  @Test
  fun defaultStyleIsNormalBlack() {
    composeRule.setContent { BasicText("Hello") }

    val style = checkNotNull(singleText().style) { "Text aspect has no style" }
    assertThat(style.color).isEqualTo(Argb(AndroidColor.BLACK))
    // The default 14 sp at density 2 and font scale 1.
    assertThat(style.fontSize).isEqualTo(28f)
    assertThat(style.fontWeight).isEqualTo(400)
    assertThat(style.italic).isFalse()
  }

  @Test
  fun colorPassedAsAProducerIsReported() {
    composeRule.setContent { BasicText("Hello", color = { Color.Blue }) }

    val style = checkNotNull(singleText().style) { "Text aspect has no style" }
    assertThat(style.color).isEqualTo(Argb(AndroidColor.BLUE))
  }

  @Test
  fun spanStylesMakeTheTextNonUniform() {
    composeRule.setContent {
      Text(
        buildAnnotatedString {
          append("plain ")
          withStyle(SpanStyle(color = Color.Red)) { append("red") }
        }
      )
    }

    assertThat(singleText().style).isNull()
  }

  /** A brush replaces the color, as a shader does on the View side: the color alone is dropped. */
  @Test
  fun brushDropsTheColorAndKeepsTheRestOfTheStyle() {
    composeRule.setContent {
      Text(
        "Hello",
        style =
          ComposeTextStyle(
            brush = Brush.horizontalGradient(listOf(Color.Red, Color.Blue)),
            fontSize = 20.sp,
          ),
      )
    }

    val style = checkNotNull(singleText().style)
    assertThat(style.color).isNull()
    assertThat(style.fontSize).isWithin(0.01f).of(40f)
  }

  /**
   * The check that the text measured again reproduces the reported layout fails on any change of
   * the lines: where they break, and where they are placed.
   */
  @Test
  fun sameLinesTellsLayoutsApart() {
    val layouts = arrayOfNulls<TextLayoutResult>(4)
    val text = "Hello world, again and again"
    composeRule.setContent {
      Column {
        BasicText(text, Modifier.width(300.dp), onTextLayout = { layouts[0] = it })
        BasicText(text, Modifier.width(300.dp), onTextLayout = { layouts[1] = it })
        BasicText(text, Modifier.width(100.dp), onTextLayout = { layouts[2] = it })
        BasicText(
          text,
          Modifier.width(300.dp),
          style = ComposeTextStyle(textAlign = TextAlign.End),
          onTextLayout = { layouts[3] = it },
        )
      }
    }
    composeRule.waitForIdle()
    val (same, again, narrower, endAligned) = layouts.map { checkNotNull(it) }

    assertThat(ComposeTextCapture.sameLines(same, again)).isTrue()
    assertThat(ComposeTextCapture.sameLines(same, narrower)).isFalse()
    assertThat(ComposeTextCapture.sameLines(same, endAligned)).isFalse()
  }

  private fun hostNode(): ViewNode =
    ViewTraversal.visibleNodes(composeRule.activity.window.decorView).single {
      LayoutNodeBridge.root(it.view) != null
    }

  private fun textNodes(): List<ComposeNode> =
    ComposeTraversal.visibleNodes(hostNode()).filter { ComposeTextCapture.capture(it) != null }

  private fun aspects(): List<Aspect> =
    ComposeTraversal.visibleNodes(hostNode()).mapNotNull { ComposeTextCapture.capture(it) }

  private fun singleText(): TextAspect = aspects().single() as TextAspect
}
