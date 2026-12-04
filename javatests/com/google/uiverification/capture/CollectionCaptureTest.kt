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

package com.google.uiverification.capture

import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.CaptureResult
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Checks the collection flags that [ScreenCapture] reads from the accessibility node infos
 * (`CaptureNode.collection`, `CaptureNode.collectionItem`): a `RadioGroup` and a Compose
 * `selectableGroup` describe themselves and their buttons; a `LazyColumn` describes itself, and its
 * items do not while no accessibility service runs; a `LinearLayout` and a `Column` describe
 * nothing.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
class CollectionCaptureTest {

  private lateinit var activity: ComponentActivity

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
  }

  @Test
  fun radioGroup_isACollectionOfItems() {
    val ids = List(3) { View.generateViewId() }
    val capture = viewScreen {
      RadioGroup(activity).apply {
        for ((i, buttonId) in ids.withIndex()) {
          addView(
            RadioButton(activity).apply {
              text = "Option $i"
              id = buttonId
            }
          )
        }
        check(ids[0])
      }
    }

    assertThat(capture.nodes.count { it.collection }).isEqualTo(1)
    assertThat(capture.nodes.count { it.collectionItem }).isEqualTo(3)
  }

  @Test
  fun linearLayout_isNoCollection() {
    val capture = viewScreen {
      LinearLayout(activity).apply {
        for (i in 0 until 3) addView(TextView(activity).apply { text = "Row $i" })
      }
    }

    assertThat(capture.nodes.none { it.collection || it.collectionItem }).isTrue()
  }

  @Test
  fun selectableGroup_isACollectionOfItems() {
    val capture = composeScreen {
      Column(Modifier.selectableGroup()) {
        for (i in 0 until 3) {
          Row(Modifier.selectable(i == 0, onClick = {})) { BasicText("Option $i") }
        }
      }
    }

    assertThat(capture.nodes.count { it.collection }).isEqualTo(1)
    assertThat(capture.nodes.count { it.collectionItem }).isEqualTo(3)
  }

  @Test
  fun lazyColumn_isACollection_whoseItemsAreItsChildren() {
    val capture = composeScreen {
      LazyColumn(Modifier.size(200.dp)) { items(3) { BasicText("Row $it") } }
    }

    val list = capture.nodes.single { it.collection }
    assertThat(capture.nodes.none { it.collectionItem }).isTrue()
    assertThat(capture.nodes.count { it.parentId == list.id }).isEqualTo(3)
  }

  /**
   * A sibling with semantics drawn above, such as a transparent clickable overlay, makes Compose's
   * accessibility provider leave out the nodes it covers. The capture reads their collection flags
   * from their semantics, so a covered group still forms a collection of items.
   */
  @Test
  fun coveredSelectableGroup_isStillACollectionOfItems() {
    val capture = composeScreen {
      Column(Modifier.selectableGroup()) {
        for (i in 0 until 3) {
          Row(Modifier.selectable(i == 0, onClick = {})) { BasicText("Option $i") }
        }
      }
      Box(Modifier.matchParentSize().clickable {})
    }

    assertThat(capture.nodes.count { it.collection }).isEqualTo(1)
    assertThat(capture.nodes.count { it.collectionItem }).isEqualTo(3)
  }

  @Test
  fun coveredLazyColumn_isStillACollection() {
    val capture = composeScreen {
      LazyColumn(Modifier.size(200.dp)) { items(3) { BasicText("Row $it") } }
      Box(Modifier.matchParentSize().clickable {})
    }

    val list = capture.nodes.single { it.collection }
    assertThat(capture.nodes.count { it.parentId == list.id }).isEqualTo(3)
  }

  @Test
  fun column_isNoCollection() {
    val capture = composeScreen { Column { for (i in 0 until 3) BasicText("Row $i") } }

    assertThat(capture.nodes.none { it.collection || it.collectionItem }).isTrue()
  }

  private fun viewScreen(content: () -> View): CaptureResult {
    val root = FrameLayout(activity)
    root.addView(content())
    activity.setContentView(root)
    return capture(root)
  }

  private fun composeScreen(content: @Composable BoxScope.() -> Unit): CaptureResult {
    val root = ComposeView(activity).apply { setContent { Box { content() } } }
    activity.setContentView(root)
    return capture(root)
  }

  private fun capture(root: View): CaptureResult {
    check(ScreenSettle.settle(root, idle = { shadowOf(Looper.getMainLooper()).idle() }))
    return ScreenCapture.capture(root)
  }
}
