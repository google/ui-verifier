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
import android.widget.TextView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.paint
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.view
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
class LayoutNodeBridgeTest {

  @get:Rule val composeRule = createComposeRule()

  @Test
  fun rootOfComposeHostIsTheTopNode() {
    composeRule.setContent { Text("Hello") }

    val root =
      checkNotNull(LayoutNodeBridge.root(hostView())) { "Host view has no root LayoutInfo" }

    assertThat(root.parentInfo).isNull()
    assertThat(root.isAttached).isTrue()
  }

  @Test
  fun plainViewIsNotAComposeHost() {
    composeRule.setContent { Text("Hello") }

    assertThat(LayoutNodeBridge.root(View(hostView().context))).isNull()
  }

  @Test
  fun childrenAreInPlacementOrder() {
    composeRule.setContent {
      Column {
        Box(Modifier.size(10.dp))
        Box(Modifier.size(20.dp))
        Box(Modifier.size(30.dp))
      }
    }

    val column =
      descendants(root()).single { node ->
        LayoutNodeBridge.children(node)
          .map { it.width }
          .let { it.size == 3 && it.distinct().size == 3 }
      }
    assertThat(LayoutNodeBridge.children(column).map { it.width })
      .containsExactly(20, 40, 60)
      .inOrder()
  }

  @Test
  fun childrenPointBackToTheirParent() {
    composeRule.setContent {
      Column {
        Text("a")
        Text("b")
      }
    }

    for (node in descendants(root())) {
      for (child in LayoutNodeBridge.children(node)) {
        assertThat(child.parentInfo).isSameInstanceAs(node)
      }
    }
  }

  @Test
  fun semanticsConfigurationHoldsTheNodesOwnProperties() {
    composeRule.setContent { Column { Text("Hello") } }

    val texts =
      descendants(root()).mapNotNull { node ->
        LayoutNodeBridge.semanticsConfiguration(node)
          ?.getOrNull(SemanticsProperties.Text)
          ?.joinToString { it.text }
      }
    assertThat(texts).containsExactly("Hello")
  }

  @Test
  fun nodeWithoutSemanticsHasNoConfiguration() {
    composeRule.setContent { Box(Modifier.size(10.dp)) }

    val box =
      descendants(root()).single { it.width == 20 && LayoutNodeBridge.children(it).isEmpty() }
    assertThat(LayoutNodeBridge.semanticsConfiguration(box)).isNull()
  }

  @Test
  fun interopViewIsTheEmbeddedView() {
    lateinit var embedded: TextView
    composeRule.setContent {
      Column {
        Text("compose")
        AndroidView(factory = { context -> TextView(context).also { embedded = it } })
      }
    }

    val interop = descendants(root()).mapNotNull { LayoutNodeBridge.interopView(it) }
    assertThat(interop).containsExactly(embedded)
  }

  @OptIn(ComposeInternalsWorkaround::class)
  @Test
  fun rootChildLayerIsKnownNotOffscreen() {
    composeRule.setContent { Box(Modifier.size(20.dp)) }

    val topChild = LayoutNodeBridge.children(root()).single()
    assertThat(LayoutNodeBridge.layerAlpha(topChild)).isEqualTo(1f)
    assertThat(LayoutNodeBridge.layerClips(topChild)).isNull()
  }

  @OptIn(ComposeInternalsWorkaround::class)
  @Test
  fun painterReadsBuiltInPaintElementAndSkipsCustomElementWithoutInspectingProperties() {
    val redPainter = ColorPainter(Color.Red)
    composeRule.setContent {
      Column {
        Box(Modifier.size(20.dp).paint(redPainter))
        Box(Modifier.then(ExplodingInspectorElement))
      }
    }

    val painted =
      descendants(root()).mapNotNull { node ->
        val drawNode = LayoutNodeBridge.drawNodes(node).singleOrNull() ?: return@mapNotNull null
        LayoutNodeBridge.painter(node, drawNode.coordinates)
      }
    assertThat(painted).containsExactly(redPainter)
  }

  @Test
  fun composeBridgeLinkageExceptionRetainsCauseAndMessage() {
    val error = NoSuchMethodError("LayoutNode.getChildren\$ui_release")
    val wrapped = ComposeBridgeLinkageException(error)

    assertThat(wrapped).hasCauseThat().isSameInstanceAs(error)
    assertThat(wrapped).hasMessageThat().contains("LayoutNode.getChildren")
  }

  private fun hostView(): View =
    checkNotNull(composeRule.onRoot().fetchSemanticsNode().layoutInfo.view) {
      "Root LayoutInfo has no host view"
    }

  private fun root(): LayoutInfo =
    checkNotNull(LayoutNodeBridge.root(hostView())) { "Host view has no root LayoutInfo" }

  private fun descendants(node: LayoutInfo): List<LayoutInfo> =
    listOf(node) + LayoutNodeBridge.children(node).flatMap { descendants(it) }

  private object ExplodingInspectorElement : ModifierNodeElement<ExplodingInspectorNode>() {
    override fun create(): ExplodingInspectorNode = ExplodingInspectorNode()

    override fun update(node: ExplodingInspectorNode) {}

    override fun InspectorInfo.inspectableProperties() {
      throw AssertionError("Custom ModifierNodeElement must not be inspected")
    }

    override fun hashCode(): Int = 1

    override fun equals(other: Any?): Boolean = other === this
  }

  private class ExplodingInspectorNode : Modifier.Node(), LayoutModifierNode, DrawModifierNode {
    override fun MeasureScope.measure(
      measurable: Measurable,
      constraints: Constraints,
    ): MeasureResult {
      val placeable = measurable.measure(Constraints.fixed(20, 20))
      return layout(20, 20) { placeable.place(0, 0) }
    }

    override fun ContentDrawScope.draw() {
      drawRect(Color.Blue)
    }
  }
}
