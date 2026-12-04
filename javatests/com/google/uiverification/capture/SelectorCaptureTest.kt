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

import android.content.res.Resources
import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.SelectorEntry
import com.google.uiverification.aspect.SelectorSnapshot
import com.google.uiverification.capture.view.ViewNode
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
class SelectorCaptureTest {

  private lateinit var activity: ComponentActivity

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
  }

  @Test
  fun viewIdEntryName() {
    @Suppress("DEPRECATION")
    val mockResources =
      object :
        Resources(
          activity.assets,
          activity.resources.displayMetrics,
          activity.resources.configuration,
        ) {
        override fun getResourceEntryName(resid: Int): String = "login_button"

        override fun getResourcePackageName(resid: Int): String = "com.example.app"
      }
    val view =
      object : View(activity) {
        override fun getResources(): Resources = mockResources
      }
    view.id = 12345
    val node =
      ViewNode(NodeId("0/1"), null, view, PxRect(0f, 0f, 100f, 50f), PxRect(0f, 0f, 100f, 50f))

    val entry = SelectorCapture.ofView(node)
    assertThat(entry)
      .isEqualTo(
        SelectorEntry(
          NodeId("0/1"),
          "login_button",
          SelectorEntry.Kind.VIEW_ID,
          asResourceId = true,
        )
      )
  }

  @Test
  fun viewWithoutIdOrGeneratedIdHasNoSelector() {
    val viewNoId = View(activity).apply { id = View.NO_ID }
    val nodeNoId =
      ViewNode(NodeId("0/1"), null, viewNoId, PxRect(0f, 0f, 10f, 10f), PxRect(0f, 0f, 10f, 10f))
    assertThat(SelectorCapture.ofView(nodeNoId)).isNull()

    val viewGenId = View(activity).apply { id = View.generateViewId() }
    val nodeGenId =
      ViewNode(NodeId("0/2"), null, viewGenId, PxRect(0f, 0f, 10f, 10f), PxRect(0f, 0f, 10f, 10f))
    assertThat(SelectorCapture.ofView(nodeGenId)).isNull()
  }

  @Test
  fun frameworkIdIsSkipped() {
    val view = View(activity).apply { id = android.R.id.text1 }
    val node =
      ViewNode(NodeId("0/1"), null, view, PxRect(0f, 0f, 10f, 10f), PxRect(0f, 0f, 10f, 10f))
    assertThat(SelectorCapture.ofView(node)).isNull()
  }

  @Test
  fun composeTestTagWithoutResourceIdFlag() {
    val selectors = composeScreen { Box(Modifier.size(50.dp).testTag("submit_btn")) }
    val entry = selectors.entries.find { it.name == "submit_btn" }
    assertThat(entry).isNotNull()
    assertThat(entry?.kind).isEqualTo(SelectorEntry.Kind.TEST_TAG)
    assertThat(entry?.asResourceId).isFalse()
  }

  @Test
  fun composeTestTagUnderTestTagsAsResourceId() {
    val selectors = composeScreen {
      Box(Modifier.size(100.dp).semantics { testTagsAsResourceId = true }) {
        Box(Modifier.size(50.dp).testTag("submit_btn"))
      }
    }
    val entry = selectors.entries.find { it.name == "submit_btn" }
    assertThat(entry).isNotNull()
    assertThat(entry?.kind).isEqualTo(SelectorEntry.Kind.TEST_TAG)
    assertThat(entry?.asResourceId).isTrue()
  }

  @Test
  fun innerFalseOverridesOuterTrue() {
    val selectors = composeScreen {
      Box(Modifier.size(100.dp).semantics { testTagsAsResourceId = true }) {
        Box(Modifier.size(80.dp).semantics { testTagsAsResourceId = false }) {
          Box(Modifier.size(50.dp).testTag("submit_btn"))
        }
      }
    }
    val entry = selectors.entries.find { it.name == "submit_btn" }
    assertThat(entry).isNotNull()
    assertThat(entry?.kind).isEqualTo(SelectorEntry.Kind.TEST_TAG)
    assertThat(entry?.asResourceId).isFalse()
  }

  private fun composeScreen(content: @Composable () -> Unit): SelectorSnapshot {
    val root = ComposeView(activity).apply { setContent { Box { content() } } }
    activity.setContentView(root)
    check(ScreenSettle.settle(root, idle = { shadowOf(Looper.getMainLooper()).idle() }))
    val result = ScreenCapture.capture(root, extras = CaptureExtras(testSelectors = true))
    return checkNotNull(result.state.selectors)
  }
}
