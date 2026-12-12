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

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.Slider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.Comparison
import com.google.uiverification.aspect.SemanticsAspect
import com.google.uiverification.capture.CaptureExtras
import com.google.uiverification.capture.ScreenCapture
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Checks [ComposeSemanticsCapture]: the Compose semantics of a node are captured from its own
 * semantics, and only when the capture asserts a Compose-to-Compose comparison.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComposeSemanticsCaptureTest {

  private lateinit var activity: ComponentActivity

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
  }

  @Test
  fun aSliderHasItsProgressAndActions() {
    show { Slider(value = 0.4f, onValueChange = {}, modifier = Modifier.width(300.dp)) }

    val slider = semantics(capture(compareComposeToCompose = true)).single { it.progress != null }

    assertThat(slider.progress).isEqualTo(SemanticsAspect.ProgressRange(0.4f, 0f, 1f, 0))
    assertThat(slider.actions).contains("SetProgress")
  }

  @Test
  fun aNodeHasItsRoleStateDescriptionCustomActionsAndMergeBoundary() {
    show {
      Column {
        BasicText(
          "Wi-Fi",
          Modifier.size(100.dp, 48.dp)
            .clickable {}
            .semantics {
              role = Role.Switch
              stateDescription = "On"
              customActions = listOf(CustomAccessibilityAction("Forget") { true })
            },
        )
      }
    }

    val node = semantics(capture(compareComposeToCompose = true)).single { it.role != null }

    assertThat(node.role).isEqualTo(Role.Switch.toString())
    assertThat(node.stateDescription).isEqualTo("On")
    assertThat(node.customActions).containsExactly("Forget")
    assertThat(node.actions).contains("OnClick")
    assertThat(node.mergesDescendants).isTrue()
  }

  @Test
  fun selectableAndClearAndSetSemanticsAreCaptured() {
    show {
      Column {
        Box(Modifier.size(100.dp, 48.dp).selectable(selected = true, onClick = {}))
        Box(Modifier.size(100.dp, 48.dp).selectable(selected = false, onClick = {}))
        Box(Modifier.size(100.dp, 48.dp).clearAndSetSemantics {})
      }
    }

    val all = semantics(capture(compareComposeToCompose = true))

    assertThat(all.mapNotNull { it.selected }).containsExactly(true, false).inOrder()
    val clearing = all.single { it.isClearingSemantics }
    assertThat(clearing.role).isNull()
    assertThat(clearing.actions).isEmpty()
  }

  /** A migration never captures Compose semantics: the View screen has no counterpart. */
  @Test
  fun aCaptureWithoutAComparisonHasNoComposeSemantics() {
    show { Slider(value = 0.4f, onValueChange = {}, modifier = Modifier.width(300.dp)) }

    assertThat(semantics(capture(compareComposeToCompose = false))).isEmpty()
  }

  private fun show(content: @Composable () -> Unit) {
    activity.setContentView(ComposeView(activity).apply { setContent(content) })
    shadowOf(Looper.getMainLooper()).idle()
  }

  private fun capture(compareComposeToCompose: Boolean): CaptureResult =
    ScreenCapture.capture(
      activity.window.decorView,
      extras =
        CaptureExtras(
          comparison = if (compareComposeToCompose) Comparison.COMPOSE_TO_COMPOSE else null
        ),
    )

  private fun semantics(result: CaptureResult): List<SemanticsAspect> =
    result.state.aspectsOf<SemanticsAspect>()
}
