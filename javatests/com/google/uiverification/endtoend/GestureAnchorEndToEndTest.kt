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

package com.google.uiverification.endtoend

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.DragOrigin
import com.google.uiverification.aspect.DragSpec
import com.google.uiverification.aspect.Fact
import com.google.uiverification.aspect.StepCapture
import com.google.uiverification.aspect.TraceCapture
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.capture.GestureFallback
import com.google.uiverification.capture.TraceScenario
import com.google.uiverification.diff.ScreenAnalysis
import com.google.uiverification.diff.TraceDiff
import com.google.uiverification.diff.Verdict
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The anchor of a row drag (where the finger goes in the row) apart from its identity (the row): a
 * migrated row whose reorder handle moved is still reordered from another anchor of the row, and
 * the change is report-only; a row that no anchor reorders still differs.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GestureAnchorEndToEndTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

  private val harness = TraceHarness(rule)

  /** The fallback of the captures: a row drag without response is tried from the row's anchors. */
  private val fallback =
    object : GestureFallback {
      override fun responded(action: UiAction, before: CaptureResult, step: StepCapture): Boolean {
        val settled = step.settled ?: return true
        return action !is UiAction.Drag ||
          ScreenAnalysis.reordered(
            ScreenAnalysis(before).rowContents(),
            ScreenAnalysis(settled).rowContents(),
          )
      }

      override fun alternatives(action: UiAction, before: CaptureResult): List<UiAction> =
        if (action !is UiAction.Drag) {
          emptyList()
        } else {
          ScreenAnalysis(before).otherDragAnchors(action)
        }
    }

  @Before
  fun setUp() {
    harness.setUp()
  }

  @After
  fun tearDown() {
    harness.tearDown()
  }

  /** Where the reorder handle of a row is. */
  private enum class Handle {
    END,
    START,
    NONE,
  }

  @Test
  fun aHandleThatMovedIsFoundFromAnotherAnchorAndAnInertOneStillDiffers() {
    // The legacy handle's place: 28 dp from the end of a 400 dp row.
    // By rows of the item, as exploration records it, whatever the row's height in pixels.
    val spec = DragSpec(origin = DragOrigin.CONTAINER, fx = 0.93f, dyRows = 1.25f)
    val drag = UiAction.Drag(UiTarget(text = "1"), spec)
    val run = { handle: Handle ->
      harness.run("drag", listOf(drag), gestureFallback = fallback) { list(it, handle) }
    }

    val legacy = run(Handle.END)
    val moved = run(Handle.START)
    val inert = run(Handle.NONE)

    assertThat(legacy.steps.single().anchorFallback).isNull()
    assertThat(probe(legacy)).isEqualTo("Deutsch,English,Français")
    // The moved handle is found at another anchor of the same row.
    val found = moved.steps.single().anchorFallback as UiAction.Drag
    assertThat(probe(moved)).isEqualTo("Deutsch,English,Français")
    assertThat(moved.steps.single().action).isEqualTo(drag)
    val movedReport = TraceDiff.diff(legacy, moved)
    assertThat(movedReport.developerVerdict).isEqualTo(Verdict.MATCHED)
    val anchor =
      movedReport.steps.single().reportOnlyChecks.single {
        it.dimension == TraceDiff.GESTURE_ANCHOR
      }
    assertThat(anchor.legacy).isEqualTo(drag.toString())
    assertThat(anchor.migrated).isEqualTo(found.toString())
    // No anchor of the inert row reorders: the step stays as it ran, and the diff fails.
    assertThat(inert.steps.single().anchorFallback).isNull()
    assertThat(probe(inert)).isEqualTo("English,Deutsch,Français")
    assertThat(TraceDiff.diff(legacy, inert).developerVerdict).isEqualTo(Verdict.UNMATCHED)
  }

  private fun probe(trace: TraceCapture): String =
    trace.steps.single().stateProbes.single { it.kind == "order" }.value

  private fun list(activity: ComponentActivity, handle: Handle): TraceScenario {
    val items = mutableStateListOf("English", "Deutsch", "Français")
    val root = harness.mountCompose(activity) { Rows(items, handle) }
    return TraceScenario(
      root = root,
      sideEffectSource = harness.sideEffects(activity),
      stateProbe = { listOf(Fact("order", items.joinToString(","))) },
    )
  }

  @Composable
  private fun Rows(langs: SnapshotStateList<String>, handle: Handle) {
    val rowPx = with(LocalDensity.current) { ROW_DP.dp.toPx() }
    LazyColumn(Modifier.fillMaxWidth()) {
      items(langs.size) { index ->
        Row(Modifier.fillMaxWidth().height(ROW_DP.dp).background(Color.White)) {
          if (handle == Handle.START) HandleBox(langs, index, rowPx)
          BasicText("${index + 1}", Modifier.width(48.dp), style = STYLE)
          BasicText(langs[index], Modifier.weight(1f), style = STYLE)
          if (handle == Handle.END) HandleBox(langs, index, rowPx)
          if (handle == Handle.NONE) {
            Box(Modifier.width(56.dp).fillMaxHeight().background(Color.Blue))
          }
        }
      }
    }
  }

  /**
   * A reorder handle: dragged down by 1.2 rows as detectDragGestures reports it (after the touch
   * slop), it moves its row down by one.
   */
  @Composable
  private fun HandleBox(items: SnapshotStateList<String>, index: Int, rowPx: Float) {
    Box(
      Modifier.width(56.dp).fillMaxHeight().background(Color.Blue).pointerInput(index) {
        var dy = 0f
        detectDragGestures(onDragStart = { dy = 0f }) { change, amount ->
          change.consume()
          dy += amount.y
          if (dy >= rowPx * 1.2f && index + 1 < items.size) {
            items.add(index + 1, items.removeAt(index))
            dy = -10_000f
          }
        }
      }
    )
  }

  private companion object {
    const val ROW_DP = 60f
    val STYLE = TextStyle(color = Color.Red, fontSize = 16.sp)
  }
}
