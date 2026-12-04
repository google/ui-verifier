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

package com.google.uiverification.marker

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.ComposeView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.capture.compose.LayoutNodeBridge
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf

/** Checks the marker artifact: the [Skip] categories and where each marker stores them. */
@RunWith(AndroidJUnit4::class)
class VerifierSkipTest {

  @Test
  fun categoriesCombineAndIntersect() {
    val geometryAndContent = Skip.GEOMETRY or Skip.CONTENT

    assertThat(Skip.STYLE in geometryAndContent).isFalse()
    assertThat(Skip.CONTENT in geometryAndContent).isTrue()
    assertThat(Skip.ALL).isEqualTo(Skip.STYLE or Skip.GEOMETRY or Skip.CONTENT or Skip.FRAME)
    assertThat(Skip.FRAME in (Skip.STYLE or Skip.GEOMETRY or Skip.CONTENT)).isFalse()
    assertThat(geometryAndContent and (Skip.STYLE or Skip.CONTENT)).isEqualTo(Skip.CONTENT)
    assertThat((Skip.STYLE and Skip.GEOMETRY).isEmpty).isTrue()
    assertThat(geometryAndContent.toString()).isEqualTo("GEOMETRY|CONTENT")
    assertThat(Skip.NONE.toString()).isEqualTo("NONE")
    assertThat(Skip.fromBits(5)).isEqualTo(Skip.STYLE or Skip.CONTENT)
    assertThat(Skip.fromBits(8)).isEqualTo(Skip.FRAME)
    assertThat((Skip.GEOMETRY or Skip.FRAME).toString()).isEqualTo("GEOMETRY|FRAME")
    assertThrows(IllegalArgumentException::class.java) { Skip.fromBits(16) }
  }

  @Test
  fun viewMarkerIsKeptPerView() {
    val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    val marked = TextView(activity)
    val unmarked = TextView(activity)

    marked.verifierSkip(Skip.STYLE)

    assertThat(VerifierSkip.of(marked)).isEqualTo(Skip.STYLE)
    assertThat(VerifierSkip.of(unmarked)).isNull()
    unmarked.verifierSkip()
    assertThat(VerifierSkip.of(unmarked)).isEqualTo(Skip.ALL)
    assertThrows(IllegalArgumentException::class.java) { marked.verifierSkip(Skip.NONE) }
  }

  @Test
  fun composeMarkerIsASemanticsPropertyOfItsNode() {
    val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    val view =
      ComposeView(activity).apply {
        setContent {
          Box(Modifier.verifierSkip(Skip.GEOMETRY)) { BasicText("MARKED") }
          BasicText("PLAIN")
        }
      }
    activity.setContentView(view)
    shadowOf(Looper.getMainLooper()).idle()

    val found = ArrayList<Skip>()
    val stack = ArrayList<LayoutInfo>()
    stack += checkNotNull(LayoutNodeBridge.root(host(view)))
    while (stack.isNotEmpty()) {
      val node = stack.removeAt(stack.size - 1)
      LayoutNodeBridge.semanticsConfiguration(node)?.let { config ->
        VerifierSkip.of(config)?.let { found += it }
      }
      stack += LayoutNodeBridge.children(node)
    }

    assertThat(found).containsExactly(Skip.GEOMETRY)
  }

  private fun host(view: View): View = (view as ViewGroup).getChildAt(0)
}
