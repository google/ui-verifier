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

package com.google.uiverification.diff

import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.A11yNode
import com.google.uiverification.aspect.AccessibilitySnapshot
import com.google.uiverification.aspect.AffordanceAspect
import com.google.uiverification.aspect.CaptureNode
import com.google.uiverification.aspect.ComposeRole
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.NodeOrigin
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.ScreenState
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Checks [AccessibilityStops] focus-stop grouping, spoken labels, and touch regions. */
@RunWith(JUnit4::class)
class AccessibilityStopsTest {

  private val bounds = PxRect(0f, 0f, 100f, 50f)

  @Test
  fun normalizeCollapsesWhitespaceAndNbsp() {
    assertThat(AccessibilityStops.normalize("  Hello\u00A0 world\n\t")).isEqualTo("Hello world")
    assertThat(AccessibilityStops.normalize("   ")).isNull()
    assertThat(AccessibilityStops.normalize("")).isNull()
    assertThat(AccessibilityStops.normalize(null)).isNull()
  }

  @Test
  fun wordsSplitOnPunctuation() {
    assertThat(AccessibilityStops.words("Wi-Fi, connected; 100%."))
      .containsExactly("Wi-Fi", "connected", "100%")
      .inOrder()
    assertThat(AccessibilityStops.words("")).isEmpty()
  }

  @Test
  fun clickableViewGroupMergesTextChildren() {
    val state =
      screenState(
        nodes =
          listOf(
            captureNode("0/1", null),
            captureNode("0/1/0", "0/1"),
            captureNode("0/1/1", "0/1"),
          ),
        a11y =
          listOf(
            a11yNode("0/1", clickable = true),
            a11yNode("0/1/0", text = "Item 1"),
            a11yNode("0/1/1", text = "Detail"),
          ),
      )

    val stops = AccessibilityStops.build(state)
    assertThat(stops).hasSize(1)
    val stop = stops.single()
    assertThat(stop.root.nodeId).isEqualTo(NodeId("0/1"))
    assertThat(stop.label).isEqualTo("Item 1, Detail")
    assertThat(stop.words).containsExactly("Item", "1", "Detail").inOrder()
  }

  @Test
  fun scrollContainerDoesNotGroup() {
    val state =
      screenState(
        nodes = listOf(captureNode("0/1", null), captureNode("0/1/0", "0/1")),
        a11y =
          listOf(
            a11yNode("0/1", scrollable = true, focusable = true),
            a11yNode("0/1/0", text = "Inside scroll"),
          ),
      )

    val stops = AccessibilityStops.build(state)
    assertThat(stops).hasSize(1)
    assertThat(stops.single().root.nodeId).isEqualTo(NodeId("0/1/0"))
    assertThat(stops.single().label).isEqualTo("Inside scroll")
  }

  @Test
  fun focusableViewGroupNoLongerGroups() {
    val state =
      screenState(
        nodes = listOf(captureNode("0/1", null), captureNode("0/1/0", "0/1")),
        a11y =
          listOf(
            a11yNode("0/1", focusable = true),
            a11yNode("0/1/0", text = "Focusable group child"),
          ),
      )

    val stops = AccessibilityStops.build(state)
    assertThat(stops).hasSize(1)
    assertThat(stops.single().root.nodeId).isEqualTo(NodeId("0/1/0"))
    assertThat(stops.single().label).isEqualTo("Focusable group child")
  }

  @Test
  fun screenReaderFocusableGroups() {
    val state =
      screenState(
        nodes = listOf(captureNode("0/1", null), captureNode("0/1/0", "0/1")),
        a11y =
          listOf(
            a11yNode("0/1", screenReaderFocusable = true),
            a11yNode("0/1/0", text = "Screen reader focusable child"),
          ),
      )

    val stops = AccessibilityStops.build(state)
    assertThat(stops).hasSize(1)
    assertThat(stops.single().root.nodeId).isEqualTo(NodeId("0/1"))
    assertThat(stops.single().label).isEqualTo("Screen reader focusable child")
  }

  @Test
  fun scrollViewWithFittingContentGivesOneStopPerText() {
    val state =
      screenState(
        nodes =
          listOf(
            captureNode("0/1", null),
            captureNode("0/1/0", "0/1"),
            captureNode("0/1/1", "0/1"),
          ),
        a11y =
          listOf(
            // Under Robolectric, when content fits, scrollable is false, but focusable is true.
            a11yNode("0/1", focusable = true, scrollable = false),
            a11yNode("0/1/0", text = "Text 1"),
            a11yNode("0/1/1", text = "Text 2"),
          ),
      )

    val stops = AccessibilityStops.build(state)
    assertThat(stops).hasSize(2)
    assertThat(stops[0].root.nodeId).isEqualTo(NodeId("0/1/0"))
    assertThat(stops[0].label).isEqualTo("Text 1")
    assertThat(stops[1].root.nodeId).isEqualTo(NodeId("0/1/1"))
    assertThat(stops[1].label).isEqualTo("Text 2")
  }

  @Test
  fun composeViewHostDoesNotSwallowComposeTexts() {
    val state =
      screenState(
        nodes =
          listOf(
            captureNode("0/host", null),
            captureNode("c/1", "0/host"),
            captureNode("c/2", "0/host"),
          ),
        a11y =
          listOf(
            a11yNode("0/host", compose = false, focusable = true),
            a11yNode("c/1", compose = true, text = "Compose 1"),
            a11yNode("c/2", compose = true, text = "Compose 2"),
          ),
      )

    val stops = AccessibilityStops.build(state)
    assertThat(stops).hasSize(2)
    assertThat(stops[0].root.nodeId).isEqualTo(NodeId("c/1"))
    assertThat(stops[0].label).isEqualTo("Compose 1")
    assertThat(stops[1].root.nodeId).isEqualTo(NodeId("c/2"))
    assertThat(stops[1].label).isEqualTo("Compose 2")
  }

  @Test
  fun composeMergingNodeGroupsNonMergingChildren() {
    val state =
      screenState(
        nodes =
          listOf(
            captureNode("c/1", null),
            captureNode("c/1/0", "c/1"),
            captureNode("c/1/1", "c/1"),
          ),
        a11y =
          listOf(
            a11yNode("c/1", compose = true, mergesDescendants = true),
            a11yNode("c/1/0", compose = true, text = "Hello"),
            a11yNode("c/1/1", compose = true, text = "World"),
          ),
      )

    val stops = AccessibilityStops.build(state)
    assertThat(stops).hasSize(1)
    assertThat(stops.single().root.nodeId).isEqualTo(NodeId("c/1"))
    assertThat(stops.single().label).isEqualTo("Hello, World")
  }

  @Test
  fun nestedMergingNodeIsOwnStop() {
    val state =
      screenState(
        nodes =
          listOf(
            captureNode("c/1", null),
            captureNode("c/1/0", "c/1"),
            captureNode("c/1/1", "c/1"),
          ),
        a11y =
          listOf(
            a11yNode("c/1", compose = true, mergesDescendants = true),
            a11yNode("c/1/0", compose = true, text = "Row text"),
            a11yNode(
              "c/1/1",
              compose = true,
              mergesDescendants = true,
              composeRole = ComposeRole.BUTTON,
              text = "Click",
              clickable = true,
            ),
          ),
      )

    val stops = AccessibilityStops.build(state)
    assertThat(stops).hasSize(2)
    assertThat(stops[0].root.nodeId).isEqualTo(NodeId("c/1"))
    assertThat(stops[0].label).isEqualTo("Row text")
    assertThat(stops[1].root.nodeId).isEqualTo(NodeId("c/1/1"))
    assertThat(stops[1].label).isEqualTo("Click")
    assertThat(stops[1].role).isEqualTo(RoleToken.BUTTON)
  }

  @Test
  fun composeFocusableWithoutMergeDoesNotGroup() {
    val state =
      screenState(
        nodes =
          listOf(
            captureNode("c/1", null),
            captureNode("c/1/0", "c/1"),
            captureNode("c/1/1", "c/1"),
          ),
        a11y =
          listOf(
            a11yNode("c/1", compose = true, focusable = true, mergesDescendants = false),
            a11yNode("c/1/0", compose = true, text = "A"),
            a11yNode("c/1/1", compose = true, text = "B"),
          ),
      )

    val stops = AccessibilityStops.build(state)
    assertThat(stops).hasSize(2)
    assertThat(stops[0].label).isEqualTo("A")
    assertThat(stops[1].label).isEqualTo("B")
  }

  @Test
  fun descriptionReplacesTextPerNode() {
    val state =
      screenState(
        nodes = listOf(captureNode("0/1", null)),
        a11y = listOf(a11yNode("0/1", text = "Save text", contentDescription = "Save description")),
      )

    val stops = AccessibilityStops.build(state)
    assertThat(stops.single().label).isEqualTo("Save description")
  }

  @Test
  fun consecutiveDuplicateFragmentsCollapse() {
    val state =
      screenState(
        nodes =
          listOf(
            captureNode("0/1", null),
            captureNode("0/1/0", "0/1"),
            captureNode("0/1/1", "0/1"),
          ),
        a11y =
          listOf(
            a11yNode("0/1", clickable = true),
            a11yNode("0/1/0", contentDescription = "Home"),
            a11yNode("0/1/1", text = "Home"),
          ),
      )

    val stops = AccessibilityStops.build(state)
    assertThat(stops.single().label).isEqualTo("Home")
  }

  @Test
  fun nonConsecutiveDuplicatesKept() {
    val state =
      screenState(
        nodes =
          listOf(
            captureNode("0/1", null),
            captureNode("0/1/0", "0/1"),
            captureNode("0/1/1", "0/1"),
            captureNode("0/1/2", "0/1"),
          ),
        a11y =
          listOf(
            a11yNode("0/1", clickable = true),
            a11yNode("0/1/0", text = "Home"),
            a11yNode("0/1/1", text = "Other"),
            a11yNode("0/1/2", text = "Home"),
          ),
      )

    val stops = AccessibilityStops.build(state)
    assertThat(stops.single().label).isEqualTo("Home, Other, Home")
  }

  @Test
  fun hiddenNodesContributeNothingButChildrenAreVisited() {
    val state =
      screenState(
        nodes = listOf(captureNode("0/1", null), captureNode("0/1/0", "0/1")),
        a11y =
          listOf(
            a11yNode("0/1", hidden = true, text = "Hidden parent"),
            a11yNode("0/1/0", hidden = false, text = "Visible child"),
          ),
      )

    val stops = AccessibilityStops.build(state)
    assertThat(stops).hasSize(1)
    assertThat(stops.single().root.nodeId).isEqualTo(NodeId("0/1/0"))
    assertThat(stops.single().label).isEqualTo("Visible child")
  }

  @Test
  fun checkableChildStateAndRoleHoistToRow() {
    val state =
      screenState(
        nodes = listOf(captureNode("0/1", null), captureNode("0/1/0", "0/1")),
        a11y =
          listOf(
            a11yNode("0/1", clickable = true),
            a11yNode(
              "0/1/0",
              className = "android.widget.CheckBox",
              checkable = true,
              checked = true,
              text = "Option",
            ),
          ),
      )

    val stops = AccessibilityStops.build(state)
    assertThat(stops).hasSize(1)
    val stop = stops.single()
    assertThat(stop.role).isEqualTo(RoleToken.CHECKBOX)
    assertThat(stop.state).isEqualTo(StateToken.TRUE)
    assertThat(stop.label).isEqualTo("Option")
  }

  @Test
  fun clickableCheckBoxInRowIsOwnStop() {
    val state =
      screenState(
        nodes = listOf(captureNode("0/1", null), captureNode("0/1/0", "0/1")),
        a11y =
          listOf(
            a11yNode("0/1", clickable = true, text = "Row label"),
            a11yNode(
              "0/1/0",
              clickable = true,
              className = "android.widget.CheckBox",
              checkable = true,
              checked = false,
              text = "Check",
            ),
          ),
      )

    val stops = AccessibilityStops.build(state)
    assertThat(stops).hasSize(2)
    assertThat(stops[0].root.nodeId).isEqualTo(NodeId("0/1"))
    assertThat(stops[1].root.nodeId).isEqualTo(NodeId("0/1/0"))
  }

  @Test
  fun editableStopValueNameAndCandidates() {
    val state =
      screenState(
        nodes = listOf(captureNode("0/1", null)),
        a11y =
          listOf(
            a11yNode(
              "0/1",
              editable = true,
              className = "android.widget.EditText",
              text = "my_user",
              hintText = "Username",
              contentInvalid = true,
              error = "Bad username",
            )
          ),
      )

    val stops = AccessibilityStops.build(state)
    val stop = stops.single()
    assertThat(stop.editable).isTrue()
    assertThat(stop.value).isEqualTo("my_user")
    assertThat(stop.fieldName).isEqualTo("Username")
    assertThat(stop.nameCandidates).contains("Username")
    assertThat(stop.contentInvalid).isTrue()
    assertThat(stop.error).isEqualTo("Bad username")

    // Password masking
    val pwState =
      screenState(
        nodes = listOf(captureNode("0/2", null)),
        a11y =
          listOf(
            a11yNode(
              "0/2",
              editable = true,
              password = true,
              text = "secret",
              hintText = "Password",
            )
          ),
      )
    assertThat(AccessibilityStops.build(pwState).single().value).isEqualTo("<non-empty>")

    val emptyPwState =
      screenState(
        nodes = listOf(captureNode("0/3", null)),
        a11y =
          listOf(
            a11yNode("0/3", editable = true, password = true, text = "", hintText = "Password")
          ),
      )
    assertThat(AccessibilityStops.build(emptyPwState).single().value).isEqualTo("")
  }

  @Test
  fun composeScreenReaderFocusableLeafStartsStopInsideClickableView() {
    val state =
      screenState(
        nodes =
          listOf(
            captureNode("0/1", null),
            captureNode("0/1/0", "0/1"),
            captureNode("0/1/1", "0/1"),
            captureNode("0/1/1/c/0", "0/1/1"),
            captureNode("0/1/1/c/1", "0/1/1"),
          ),
        a11y =
          listOf(
            a11yNode("0/1", clickable = true),
            a11yNode("0/1/0", text = "Recent searches"),
            a11yNode("0/1/1"),
            a11yNode(
              "0/1/1/c/0",
              compose = true,
              text = "Namespaces",
              screenReaderFocusable = true,
            ),
            // Silent, or not focusable by the provider: stays in the View's stop.
            a11yNode("0/1/1/c/1", compose = true, text = "Folded"),
          ),
      )

    val stops = AccessibilityStops.build(state)
    assertThat(stops.map { it.label })
      .containsExactly("Recent searches, Folded", "Namespaces")
      .inOrder()
  }

  @Test
  fun composeOwnClickStartsStopInsideMergingRow() {
    val state =
      screenState(
        nodes =
          listOf(
            captureNode("c/1", null),
            captureNode("c/1/0", "c/1"),
            captureNode("c/1/1", "c/1"),
          ),
        a11y =
          listOf(
            a11yNode("c/1", compose = true, mergesDescendants = true, clickable = true),
            a11yNode("c/1/0", compose = true, text = "Title", clickable = true),
            a11yNode("c/1/1", compose = true, text = "Detail"),
          ),
      )

    val stops = AccessibilityStops.build(state)
    assertThat(stops.map { it.label }).containsExactly("Detail", "Title").inOrder()
    assertThat(stops[1].clickable).isTrue()
  }

  @Test
  fun touchRegionIsCutHalfwayToAClickableNeighbor() {
    // Two 24 dp Compose rows 1 px apart at density 2, each grown to 96 px.
    val nodes =
      listOf(
        CaptureNode(NodeId("0/h"), null, PxRect(0f, 0f, 400f, 400f), origin = NodeOrigin.HOST),
        composeNode("0/h/c/0", "0/h", PxRect(0f, 100f, 200f, 148f)),
        composeNode("0/h/c/1", "0/h", PxRect(0f, 149f, 200f, 197f)),
        // An 8 dp node diagonal to both rows: its grown region overlaps theirs, but it faces no
        // side of them.
        composeNode("0/h/c/2", "0/h", PxRect(210f, 200f, 226f, 216f)),
      )
    val row0 = clickAffordance("0/h/c/0", PxRect(0f, 76f, 200f, 172f))
    val row1 = clickAffordance("0/h/c/1", PxRect(0f, 125f, 200f, 221f))
    val diagonal = clickAffordance("0/h/c/2", PxRect(178f, 160f, 258f, 256f))
    val state = ScreenState(aspects = listOf(row0, row1, diagonal), nodes = nodes)

    assertThat(AccessibilityStops.touchRegion(state, row0)).isEqualTo(PxRect(0f, 76f, 200f, 148.5f))
    assertThat(AccessibilityStops.touchRegion(state, row1))
      .isEqualTo(PxRect(0f, 148.5f, 200f, 221f))
    assertThat(AccessibilityStops.touchRegion(state, diagonal)).isEqualTo(diagonal.bounds)
  }

  @Test
  fun touchRegionIsNotCutByAnAncestorOrAViewOrANodeOfAnotherHost() {
    val nodes =
      listOf(
        CaptureNode(NodeId("0/h"), null, PxRect(0f, 0f, 400f, 400f), origin = NodeOrigin.HOST),
        composeNode("0/h/c/0", "0/h", PxRect(0f, 100f, 200f, 300f)),
        composeNode("0/h/c/0/0", "0/h/c/0", PxRect(0f, 100f, 200f, 148f)),
        CaptureNode(NodeId("0/v"), null, PxRect(0f, 149f, 200f, 197f), origin = NodeOrigin.VIEW),
        CaptureNode(NodeId("0/g"), null, PxRect(0f, 0f, 400f, 400f), origin = NodeOrigin.HOST),
        composeNode("0/g/c/0", "0/g", PxRect(0f, 30f, 200f, 78f)),
      )
    val row = clickAffordance("0/h/c/0/0", PxRect(0f, 76f, 200f, 172f))
    val state =
      ScreenState(
        aspects =
          listOf(
            clickAffordance("0/h/c/0", PxRect(0f, 100f, 200f, 300f)),
            row,
            clickAffordance("0/v", PxRect(0f, 149f, 200f, 197f)),
            clickAffordance("0/g/c/0", PxRect(0f, 30f, 200f, 78f)),
          ),
        nodes = nodes,
      )

    assertThat(AccessibilityStops.touchRegion(state, row)).isEqualTo(row.bounds)
  }

  private fun composeNode(id: String, parentId: String, bounds: PxRect) =
    CaptureNode(NodeId(id), NodeId(parentId), bounds, origin = NodeOrigin.COMPOSE)

  private fun clickAffordance(id: String, region: PxRect) =
    AffordanceAspect(
      NodeId(id),
      region,
      "node $id",
      setOf(AffordanceAspect.Action.CLICK),
      enabled = true,
      checked = null,
    )

  private fun captureNode(id: String, parentId: String?) =
    CaptureNode(NodeId(id), parentId?.let(::NodeId), bounds)

  private fun a11yNode(
    id: String,
    compose: Boolean = false,
    hidden: Boolean = false,
    mergesDescendants: Boolean = false,
    clickable: Boolean = false,
    focusable: Boolean = false,
    screenReaderFocusable: Boolean = false,
    scrollable: Boolean = false,
    editable: Boolean = false,
    password: Boolean = false,
    checkable: Boolean = false,
    checked: Boolean = false,
    className: String? = null,
    composeRole: ComposeRole? = null,
    text: String? = null,
    contentDescription: String? = null,
    hintText: String? = null,
    contentInvalid: Boolean = false,
    error: String? = null,
  ) =
    A11yNode(
      nodeId = NodeId(id),
      bounds = bounds,
      provenance = "node $id",
      compose = compose,
      hidden = hidden,
      mergesDescendants = mergesDescendants,
      clickable = clickable,
      focusable = focusable,
      screenReaderFocusable = screenReaderFocusable,
      scrollable = scrollable,
      editable = editable,
      password = password,
      checkable = checkable,
      checked = checked,
      className = className,
      composeRole = composeRole,
      text = text,
      contentDescription = contentDescription,
      hintText = hintText,
      contentInvalid = contentInvalid,
      error = error,
    )

  private fun screenState(nodes: List<CaptureNode>, a11y: List<A11yNode>) =
    ScreenState(aspects = emptyList(), nodes = nodes, accessibility = AccessibilitySnapshot(a11y))
}
