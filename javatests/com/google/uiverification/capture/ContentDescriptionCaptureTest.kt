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

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.AffordanceAspect
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.ContentDescriptionAspect
import com.google.uiverification.aspect.PxRect
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Checks the content descriptions that [ScreenCapture] reads: from the accessibility node info of a
 * View, and from that of a Compose node except for a node that merges its descendants, whose
 * description Compose moves into an extra node of its own (docs/diff.md, "Content descriptions").
 * Nodes that a screen reader does not reach get no content description.
 *
 * Density is 2, so 1 dp is 2 px; captured bounds are in window pixels.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
class ContentDescriptionCaptureTest {

  private lateinit var activity: ComponentActivity

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
  }

  @Test
  fun view_descriptionIsRead_withTheViewsVisibleBounds() {
    val descriptions = viewScreen { context ->
      LinearLayout(context).apply {
        addView(image(context, "Star"), LinearLayout.LayoutParams(px(24), px(24)))
        addView(
          ImageButton(context).apply { contentDescription = "Delete" },
          LinearLayout.LayoutParams(px(48), px(48)),
        )
      }
    }

    assertThat(descriptions.map { it.description }).containsExactly("Star", "Delete").inOrder()
    assertThat(descriptions[0].bounds).isEqualTo(PxRect(0f, 0f, 48f, 48f))
    assertThat(descriptions[1].bounds).isEqualTo(PxRect(48f, 0f, 144f, 96f))
  }

  @Test
  fun view_notReachedByAScreenReader_hasNoDescription() {
    val descriptions = viewScreen { context ->
      LinearLayout(context).apply {
        addView(
          image(context, "Hidden").apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
          }
        )
        addView(
          FrameLayout(context).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            addView(image(context, "Hidden child"))
          }
        )
        addView(image(context, " "))
        addView(image(context, null))
      }
    }

    assertThat(descriptions).isEmpty()
  }

  /** A View that repeats its text as its description is captured as it is; the diff decides. */
  @Test
  fun view_descriptionOfATextView_isCaptured() {
    val descriptions = viewScreen { context ->
      TextView(context).apply {
        text = "3 m"
        contentDescription = "3 minutes"
      }
    }

    assertThat(descriptions.map { it.description }).containsExactly("3 minutes")
  }

  @Test
  fun compose_descriptionIsRead_fromTheNodeThatSetsIt() {
    val descriptions = composeScreen {
      Row {
        Image(ColorPainter(ComposeColor.Red), "Star", Modifier.size(24.dp))
        BasicText("3 m", Modifier.semantics { contentDescription = "3 minutes" })
      }
    }

    assertThat(descriptions.map { it.description }).containsExactly("Star", "3 minutes").inOrder()
    assertThat(descriptions[0].bounds).isEqualTo(PxRect(0f, 0f, 48f, 48f))
  }

  /**
   * A node that merges its descendants, such as a clickable row, gives no description in its info:
   * Compose moves it into an extra node for screen readers. The capture reads it from the node's
   * own semantics, not merged with the descendants, which keep their own.
   */
  @Test
  fun compose_mergingNode_descriptionIsItsOwn() {
    val descriptions = composeScreen {
      Box(Modifier.size(100.dp).clickable {}.semantics { contentDescription = "Row" }) {
        Image(ColorPainter(ComposeColor.Red), "Star", Modifier.size(24.dp))
      }
    }

    assertThat(descriptions.map { it.description }).containsExactly("Row", "Star").inOrder()
    assertThat(descriptions[0].bounds).isEqualTo(PxRect(0f, 0f, 200f, 200f))
    // The merged image has an info of its own, which gave its description, but without the row's
    // click: only the row has an affordance (docs/affordance_capture.md).
    assertThat(lastCapture.aspectsOf<AffordanceAspect>().map { it.nodeId })
      .containsExactly(descriptions[0].nodeId)
  }

  /**
   * A sibling with semantics drawn above, such as a transparent clickable overlay, makes Compose's
   * accessibility provider leave out the node it covers. The capture reads that node's description
   * from its semantics, as a View under an overlay keeps its own.
   */
  @Test
  fun compose_coveredNode_keepsItsDescription() {
    val uncovered = composeScreen {
      Image(ColorPainter(ComposeColor.Red), "Star", Modifier.size(24.dp))
    }
    val covered = composeScreen {
      Image(ColorPainter(ComposeColor.Red), "Star", Modifier.size(24.dp))
      Box(Modifier.size(100.dp).clickable {})
    }

    assertThat(uncovered.map { it.description }).containsExactly("Star")
    assertThat(covered).containsExactly(uncovered.single())
  }

  @Test
  fun compose_notReachedByAScreenReader_hasNoDescription() {
    val descriptions = composeScreen {
      Column {
        Box(Modifier.clearAndSetSemantics {}) {
          Image(ColorPainter(ComposeColor.Red), "Cleared", Modifier.size(24.dp))
        }
        Image(ColorPainter(ComposeColor.Red), null, Modifier.size(24.dp))
        Image(ColorPainter(ComposeColor.Red), " ", Modifier.size(24.dp))
      }
    }

    assertThat(descriptions).isEmpty()
  }

  private fun viewScreen(content: (Context) -> View): List<ContentDescriptionAspect> {
    val root = FrameLayout(activity)
    root.addView(content(activity))
    activity.setContentView(root)
    return capture(root)
  }

  private fun composeScreen(content: @Composable () -> Unit): List<ContentDescriptionAspect> {
    // An outer box, so that the content keeps its own size rather than the window's.
    val root = ComposeView(activity).apply { setContent { Box { content() } } }
    activity.setContentView(root)
    return capture(root)
  }

  private lateinit var lastCapture: CaptureResult

  private fun capture(root: View): List<ContentDescriptionAspect> {
    check(ScreenSettle.settle(root, idle = { shadowOf(Looper.getMainLooper()).idle() }))
    lastCapture = ScreenCapture.capture(root)
    return lastCapture.aspectsOf<ContentDescriptionAspect>()
  }

  private fun image(context: Context, description: String?): ImageView =
    ImageView(context).apply {
      setImageDrawable(ColorDrawable(Color.RED))
      contentDescription = description
      layoutParams = LinearLayout.LayoutParams(px(24), px(24))
    }

  private fun px(dp: Int): Int = (dp * activity.resources.displayMetrics.density).toInt()
}
