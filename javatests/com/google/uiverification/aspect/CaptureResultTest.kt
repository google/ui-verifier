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

package com.google.uiverification.aspect

import com.google.common.truth.Truth.assertThat
import com.google.uiverification.testing.TestCaptureConditions.CONDITIONS
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class CaptureResultTest {

  // Test-only aspect kinds, so that these tests do not depend on the fields of the real kinds.
  private data class FakeTextAspect(
    override val nodeId: NodeId,
    override val bounds: PxRect,
    @ReportOnly override val provenance: String,
    val text: String,
  ) : Aspect {
    override fun moved(dx: Float, dy: Float) = copy(bounds = bounds.moved(dx, dy))
  }

  private data class FakeImageAspect(
    override val nodeId: NodeId,
    override val bounds: PxRect,
    @ReportOnly override val provenance: String,
  ) : Aspect {
    override fun moved(dx: Float, dy: Float) = copy(bounds = bounds.moved(dx, dy))
  }

  private val bounds = PxRect(0f, 0f, 10f, 10f)

  @Test
  fun nodeIdEquality() {
    assertThat(NodeId("a")).isEqualTo(NodeId("a"))
    assertThat(NodeId("a")).isNotEqualTo(NodeId("b"))
  }

  @Test
  fun aspectsOf_filtersByKindAndKeepsCaptureOrder() {
    val first = FakeTextAspect(NodeId("1"), bounds, "first", text = "Hello")
    val image = FakeImageAspect(NodeId("2"), bounds, "image")
    val second = FakeTextAspect(NodeId("3"), bounds, "second", text = "World")
    val result = CaptureResult(DENSITY, CONDITIONS, listOf(first, image, second))

    assertThat(result.aspectsOf<FakeTextAspect>()).containsExactly(first, second).inOrder()
    assertThat(result.aspectsOf<FakeImageAspect>()).containsExactly(image)
  }

  @Test
  fun aspectsOf_emptyWhenKindIsAbsent() {
    val result =
      CaptureResult(DENSITY, CONDITIONS, listOf(FakeImageAspect(NodeId("1"), bounds, "image")))

    assertThat(result.aspectsOf<FakeTextAspect>()).isEmpty()
  }

  @Test
  fun aspectsMayShareNodeId() {
    val node = NodeId("button")
    val text = FakeTextAspect(node, bounds, "label", text = "OK")
    val image = FakeImageAspect(node, bounds, "icon")
    val result = CaptureResult(DENSITY, CONDITIONS, listOf(text, image))

    assertThat(result.aspects.map { it.nodeId }.distinct()).containsExactly(node)
  }

  @Test
  fun parentIds_mapsEachNodeToItsParentId() {
    val root = CaptureNode(NodeId("root"), parentId = null, bounds = bounds)
    val child = CaptureNode(NodeId("root/0"), parentId = NodeId("root"), bounds = bounds)
    val state = ScreenState(emptyList(), listOf(root, child))

    assertThat(state.parentIds())
      .containsExactly(NodeId("root"), null, NodeId("root/0"), NodeId("root"))
  }

  @Test
  fun captureResultValueEquality() {
    val aspect = FakeTextAspect(NodeId("1"), bounds, "p", text = "Hi")

    assertThat(CaptureResult(DENSITY, CONDITIONS, listOf(aspect)))
      .isEqualTo(CaptureResult(DENSITY, CONDITIONS, listOf(aspect.copy())))
    assertThat(CaptureResult(DENSITY, CONDITIONS, listOf(aspect)))
      .isNotEqualTo(CaptureResult(DENSITY, CONDITIONS, listOf(aspect.copy(text = "Bye"))))
    assertThat(CaptureResult(DENSITY, CONDITIONS, listOf(aspect)))
      .isNotEqualTo(CaptureResult(1f, CONDITIONS, listOf(aspect)))
  }

  @Test
  fun densityMustBePositive() {
    for (density in listOf(0f, -1f, Float.NaN, Float.POSITIVE_INFINITY)) {
      assertThrows(IllegalArgumentException::class.java) {
        CaptureResult(density, CONDITIONS, emptyList())
      }
    }
  }

  @Test
  fun argbChannelsAndInkLead() {
    val color = Argb(0x80CC3010.toInt())
    assertThat(color.alpha).isEqualTo(0x80)
    assertThat(color.red).isEqualTo(0xCC)
    assertThat(color.green).isEqualTo(0x30)
    assertThat(color.blue).isEqualTo(0x10)
    assertThat(color.redLead).isEqualTo(0xCC - 0x30)
    assertThat(color.greenLead).isEqualTo(0x30 - 0xCC)
    assertThat(color.blueLead).isEqualTo(0x10 - 0xCC)

    val green = Argb(0xFF10A020.toInt())
    assertThat(green.greenLead).isEqualTo(0xA0 - 0x20)

    val blue = Argb(0xFF1020B0.toInt())
    assertThat(blue.blueLead).isEqualTo(0xB0 - 0x20)
  }

  private companion object {
    const val DENSITY = 2f
  }
}
