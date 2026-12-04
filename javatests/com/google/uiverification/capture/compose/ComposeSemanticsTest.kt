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
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CollectionInfo
import androidx.compose.ui.semantics.CollectionItemInfo
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.collectionInfo
import androidx.compose.ui.semantics.collectionItemInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.capture.view.ViewNode
import com.google.uiverification.capture.view.ViewTraversal
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Checks that [ComposeSemantics] describes a node as the host's accessibility provider does: for
 * every visible node of screens that no sibling covers, the affordance and the content description
 * built from the node's semantics equal those read from the provider's info, with the provider's
 * own bounds. The screens hold every kind of node the capture reads: toggles of each state, a
 * selected and an unselected radio button and tab, rows that merge a checkbox, an icon, and a text,
 * disabled, long-clickable, and scrollable nodes, a text field, an icon button, and descriptions
 * hidden from accessibility, cleared by an ancestor, or under a merging node.
 *
 * The nodes are 24 dp apart, more than any touch target extends beyond its node, so that none
 * reaches another: the provider cuts the bounds of a node whose touch target a later sibling
 * covers, which the capture does not
 * (`AffordanceCaptureTest.partlyCoveredNode_keepsItsWholeRegion`).
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@OptIn(ExperimentalFoundationApi::class)
class ComposeSemanticsTest {

  @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

  @Test
  fun toggles_matchTheProvider() {
    composeRule.setContent {
      Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        Checkbox(true, onCheckedChange = {})
        Checkbox(false, onCheckedChange = {})
        TriStateCheckbox(ToggleableState.Indeterminate, onClick = {})
        Checkbox(true, onCheckedChange = {}, enabled = false)
        Switch(true, onCheckedChange = {})
        RadioButton(true, onClick = {})
        RadioButton(false, onClick = {})
        Row(Modifier.toggleable(true, role = Role.Checkbox) {}) {
          Checkbox(true, onCheckedChange = null)
          BasicText("Wi-Fi")
        }
        Row(Modifier.selectable(true, role = Role.Tab) {}) { BasicText("Tab on") }
        Row(Modifier.selectable(false, role = Role.Tab) {}) { BasicText("Tab off") }
        Row(Modifier.selectable(true) {}) { BasicText("Selected") }
      }
    }

    // Every node but the selected tab, which reports neither a click nor a state.
    assertThat(assertMatchesTheProvider(expectedAffordances = 10)).isEmpty()
  }

  @Test
  fun actions_matchTheProvider() {
    composeRule.setContent {
      Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        Row(Modifier.clickable {}) {
          Image(ColorPainter(Color.Red), "Star", Modifier.size(24.dp))
          BasicText("Starred")
        }
        Box(Modifier.size(100.dp, 48.dp).clickable(enabled = false) {})
        Box(Modifier.size(100.dp, 48.dp).combinedClickable(onLongClick = {}, onClick = {}))
        Column(Modifier.size(100.dp, 48.dp).verticalScroll(rememberScrollState())) {
          Spacer(Modifier.height(1000.dp))
        }
        Row(Modifier.size(100.dp, 48.dp).horizontalScroll(rememberScrollState())) {
          Spacer(Modifier.width(10.dp))
        }
        BasicTextField(rememberTextFieldState("text"), Modifier.size(100.dp, 48.dp))
        IconButton(onClick = {}) { Icon(ColorPainter(Color.Black), "Menu") }
      }
    }

    assertThat(assertMatchesTheProvider(expectedAffordances = 6))
      .containsExactly("Star", "Menu")
      .inOrder()
  }

  @Test
  fun descriptions_matchTheProvider() {
    composeRule.setContent {
      Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        Image(ColorPainter(Color.Red), "Star", Modifier.size(24.dp))
        BasicText("3 m", Modifier.semantics { contentDescription = "3 minutes" })
        Box(
          Modifier.size(24.dp).semantics {
            contentDescription = "Hidden"
            hideFromAccessibility()
          }
        )
        Box(Modifier.clearAndSetSemantics { contentDescription = "Outer" }) {
          Image(ColorPainter(Color.Red), "Cleared", Modifier.size(24.dp))
        }
        Box(Modifier.size(48.dp).clickable {}.semantics { contentDescription = "Row" }) {
          Image(ColorPainter(Color.Red), "Inner", Modifier.size(24.dp))
        }
        Box(Modifier.size(48.dp).semantics(mergeDescendants = true) { hideFromAccessibility() }) {
          Image(ColorPainter(Color.Red), "Inside hidden", Modifier.size(24.dp))
        }
      }
    }

    val described = assertMatchesTheProvider(expectedAffordances = 1)
    // The provider of Compose 1.13 hides the nodes inside a merging node hidden from accessibility;
    // the providers of Compose 1.11 and 1.12 describe them. Each description is compared with the
    // provider's above, so either way the semantics follow the provider in use.
    val insideHidden = if ("Inside hidden" in described) listOf("Inside hidden") else listOf()
    assertThat(described)
      .containsExactlyElementsIn(
        listOf("Star", "3 minutes", "Outer", "Row", "Inner") + insideHidden
      )
  }

  @Test
  fun collections_matchTheProvider() {
    composeRule.setContent {
      Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        LazyColumn(Modifier.size(200.dp, 96.dp)) { items(3) { BasicText("Row $it") } }
        Column(Modifier.selectableGroup()) {
          for (i in 0 until 3) {
            Row(Modifier.selectable(i == 0, onClick = {})) { BasicText("Option $i") }
          }
        }
        Row(Modifier.selectableGroup()) {
          for (i in 0 until 2) {
            Box(Modifier.selectable(i == 1, role = Role.Tab, onClick = {})) { BasicText("Tab $i") }
          }
        }
        Column(Modifier.selectableGroup()) { BasicText("No selectable child") }
        Column(Modifier.semantics { collectionInfo = CollectionInfo(2, 1) }) {
          for (i in 0 until 2) {
            BasicText(
              "Item $i",
              Modifier.semantics { collectionItemInfo = CollectionItemInfo(i, 1, 0, 1) },
            )
          }
        }
      }
    }
    composeRule.waitForIdle()
    val host = host()
    val semantics = checkNotNull(ComposeSemantics.of(host.view))
    var collections = 0
    var items = 0
    for (node in ComposeTraversal.visibleNodes(host)) {
      val info = ComposeAffordanceCapture.info(node, host) ?: continue
      val entry = checkNotNull(semantics[node.layoutInfo]) { "${node.id} has an info" }
      assertWithMessage("${node.id}: collection")
        .that(semantics.isCollection(entry))
        .isEqualTo(info.collectionInfo != null)
      assertWithMessage("${node.id}: collection item")
        .that(semantics.isCollectionItem(entry))
        .isEqualTo(info.collectionItemInfo != null)
      if (info.collectionInfo != null) collections++
      if (info.collectionItemInfo != null) items++
    }
    // The lazy list, the two selectable groups, and the described column; the three options, the
    // two tabs, and the two described items.
    assertThat(collections).isEqualTo(4)
    assertThat(items).isEqualTo(7)
  }

  /**
   * The provider marks as screen-reader focusable a node that merges its descendants, and a leaf
   * that no ancestor merges and that speaks: a text, a description, a state, or a progress. A text
   * inside a clickable row or a button, a container that does not merge, and a silent leaf are not.
   */
  @Test
  fun screenReaderFocusable_matchesTheProvider() {
    composeRule.setContent {
      Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        BasicText("Header")
        Image(ColorPainter(Color.Red), "Star", Modifier.size(24.dp))
        Box(Modifier.size(24.dp).semantics { contentDescription = "" })
        Box(Modifier.size(24.dp).testTag("Silent"))
        Box(Modifier.size(24.dp).semantics { stateDescription = "Busy" })
        Box(
          Modifier.size(24.dp).semantics {
            progressBarRangeInfo = ProgressBarRangeInfo(0.5f, 0f..1f)
          }
        )
        Box(Modifier.size(24.dp).semantics { selected = true })
        Box(
          Modifier.size(24.dp).semantics {
            selected = true
            role = Role.Tab
          }
        )
        Row(Modifier.clickable {}) {
          BasicText("In row")
          BasicText("Own click", Modifier.semantics { onClick { true } })
        }
        Column(Modifier.semantics { contentDescription = "Container" }) {
          BasicText("Child 1")
          BasicText("Child 2")
        }
        Box(
          Modifier.size(24.dp).semantics {
            contentDescription = "Hidden"
            hideFromAccessibility()
          }
        )
        BasicTextField(rememberTextFieldState(""), Modifier.size(100.dp, 48.dp))
        IconButton(onClick = {}) { Icon(ColorPainter(Color.Black), "Menu") }
        Button(onClick = {}) { Text("Submit") }
      }
    }
    composeRule.waitForIdle()
    val host = host()
    val semantics = checkNotNull(ComposeSemantics.of(host.view))
    val focusable = ArrayList<String>()
    var compared = 0
    for (node in ComposeTraversal.visibleNodes(host)) {
      val info = ComposeAffordanceCapture.info(node, host) ?: continue
      val entry = checkNotNull(semantics[node.layoutInfo]) { "${node.id} has an info" }
      assertWithMessage("${node.id} ${info.text}: screen-reader focusable")
        .that(semantics.isScreenReaderFocusable(entry))
        .isEqualTo(info.isScreenReaderFocusable)
      compared++
      if (info.isScreenReaderFocusable) {
        val spoken = info.contentDescription ?: info.text ?: info.stateDescription ?: ""
        focusable += "${info.className}:$spoken"
      }
    }
    assertThat(compared).isGreaterThan(20)
    // The header, the star, the empty description, the state, the progress, the selected box, the
    // clickable row, the two children of the container, the text field, the icon button, and the
    // button.
    assertWithMessage("$focusable").that(focusable).hasSize(12)
  }

  /**
   * The provider describes no node whose touch bounds later siblings that are important for
   * accessibility cover entirely, nor the descendants of such a node: the background of a
   * `SwipeToDismissBox` behind its clickable row, an icon under a clickable overlay, and a text
   * under a later text inside a merging row. A merging row lists only its described children, and
   * its own info holds no text of theirs, so TalkBack, which builds the row's sentence from those
   * children, does not speak the covered text. A node covered in part is described. A node under a
   * cover that is not important for accessibility (a background, a test tag) is described.
   */
  @Test
  fun coveredNodes_areNotDescribed() {
    composeRule.setContent {
      Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        SwipeToDismissBox(
          state = rememberSwipeToDismissBoxState(),
          backgroundContent = { Icon(ColorPainter(Color.Black), "Delete") },
        ) {
          Row(Modifier.fillMaxWidth().height(48.dp).background(Color.White).clickable {}) {
            BasicText("Swipe row")
          }
        }
        Box(Modifier.size(100.dp, 48.dp)) {
          Image(ColorPainter(Color.Red), "Under overlay", Modifier.size(24.dp))
          Box(Modifier.matchParentSize().clickable {})
        }
        Box(Modifier.size(100.dp, 48.dp)) {
          Image(ColorPainter(Color.Red), "Partly covered", Modifier.size(48.dp))
          Box(Modifier.size(24.dp, 48.dp).clickable {})
        }
        Box(Modifier.size(100.dp, 48.dp)) {
          Image(ColorPainter(Color.Red), "Under background", Modifier.size(24.dp))
          Box(Modifier.matchParentSize().background(Color.White))
        }
        Box(Modifier.size(100.dp, 48.dp)) {
          Image(ColorPainter(Color.Red), "Under tag", Modifier.size(24.dp))
          Box(Modifier.matchParentSize().testTag("Tag"))
        }
        Row(Modifier.clickable {}.testTag("Merging row")) {
          Box {
            BasicText("Behind", Modifier.size(80.dp, 24.dp))
            BasicText("Front", Modifier.size(80.dp, 24.dp).background(Color.White))
          }
        }
      }
    }
    composeRule.waitForIdle()
    val host = host()
    val semantics = checkNotNull(ComposeSemantics.of(host.view))
    val described = HashMap<String, Boolean>()
    var mergingRowChildren = -1
    for (node in ComposeTraversal.visibleNodes(host)) {
      val entry = semantics[node.layoutInfo] ?: continue
      val config = entry.node.config
      val label =
        config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()
          ?: config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text
          ?: config.getOrNull(SemanticsProperties.TestTag)
          ?: continue
      val info = ComposeAffordanceCapture.info(node, host)
      described[label] = info != null
      if (label == "Merging row" && info != null) {
        assertWithMessage("merging row text").that(info.text).isNull()
        assertWithMessage("merging row description").that(info.contentDescription).isNull()
        mergingRowChildren = info.childCount
      }
    }
    assertThat(described)
      .containsExactly(
        "Delete",
        false,
        "Swipe row",
        true,
        "Under overlay",
        false,
        "Partly covered",
        true,
        "Under background",
        true,
        "Under tag",
        true,
        "Tag",
        true,
        "Merging row",
        true,
        "Behind",
        false,
        "Front",
        true,
      )
    assertWithMessage("children of the merging row").that(mergingRowChildren).isEqualTo(1)
  }

  /**
   * Compares, for every visible node, what the capture reads from the provider's info with what it
   * builds from the semantics alone, and the provider's bounds with the region built from the
   * semantics. Returns the descriptions found.
   */
  private fun assertMatchesTheProvider(expectedAffordances: Int): List<String> {
    composeRule.waitForIdle()
    val host = host()
    val semantics = checkNotNull(ComposeSemantics.of(host.view))
    var affordances = 0
    val descriptions = ArrayList<String>()
    for (node in ComposeTraversal.visibleNodes(host)) {
      val info = ComposeAffordanceCapture.info(node, host)
      val fromProvider = ComposeAffordanceCapture.capture(node, host, info)
      val fromInfoWithRegion = ComposeAffordanceCapture.capture(node, host, info, semantics)
      val fromSemantics = ComposeAffordanceCapture.capture(node, host, null, semantics)
      assertWithMessage("${node.id}: provider $fromProvider, semantics $fromSemantics")
        .that(fromSemantics)
        .isEqualTo(fromProvider)
      assertWithMessage("${node.id}: region").that(fromInfoWithRegion).isEqualTo(fromProvider)
      if (fromProvider != null) affordances++

      val description = ComposeContentDescriptionCapture.capture(node, info)
      val descriptionFromSemantics = ComposeContentDescriptionCapture.capture(node, null, semantics)
      assertWithMessage("${node.id}: description")
        .that(descriptionFromSemantics)
        .isEqualTo(description)
      description?.let { descriptions += it.description }
    }
    assertThat(affordances).isEqualTo(expectedAffordances)
    return descriptions
  }

  private fun host(): ViewNode =
    ViewTraversal.visibleNodes(composeRule.activity.window.decorView).single {
      LayoutNodeBridge.root(it.view) != null
    }
}
