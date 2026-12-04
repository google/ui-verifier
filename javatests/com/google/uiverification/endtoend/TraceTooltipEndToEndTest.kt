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

import android.view.Gravity
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.Fact
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TraceCapture
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.capture.TraceScenario
import com.google.uiverification.diff.Finding
import com.google.uiverification.diff.ReportText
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
 * A long press on a control that shows a tooltip (docs/touch_dispatch.md, "Finger touches"): a View
 * with `View.setTooltipText` against a Material 3 `TooltipBox`. The `TooltipBox` answers a long
 * press of a touch or stylus pointer only, so the oracle must synthesize finger touches; with the
 * tool type unknown, Compose read the long press as `PointerType.Unknown`, showed no tooltip, and
 * clicked the control on release, while the View showed its tooltip. A migrated control without the
 * tooltip is caught.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TraceTooltipEndToEndTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

  private val harness = TraceHarness(rule)

  private val actions = listOf(UiAction.LongClick(UiTarget(text = LABEL)))

  @Before
  fun setUp() {
    harness.setUp()
  }

  @After
  fun tearDown() {
    harness.tearDown()
  }

  @Test
  fun tooltipBoxLongPress_showsTheTooltip_likeAViewTooltip() {
    val legacy = harness.run("tooltip", actions) { viewButton(it) }
    val migrated = harness.run("tooltip", actions) { composeButton(it, tooltip = true) }

    assertThat(settledTexts(legacy)).containsExactly(LABEL, TOOLTIP)
    assertThat(settledTexts(migrated)).containsExactly(LABEL, TOOLTIP)
    val report = TraceDiff.diff(legacy, migrated)
    val summary = ReportText.summary(report)
    assertWithMessage(summary).that(report.developerVerdict).isEqualTo(Verdict.MATCHED)
    val clicked = report.steps.single().checks.single { it.dimension == CLICKED }
    assertWithMessage(summary).that(clicked.migrated).isEqualTo("")
  }

  @Test
  fun mutantWithoutTheTooltip_isUnmatched() {
    val report =
      harness.runAndDiff("tooltip", actions, ::viewButton) { composeButton(it, tooltip = false) }

    val summary = ReportText.summary(report)
    assertWithMessage(summary).that(report.developerVerdict).isEqualTo(Verdict.UNMATCHED)
    // The long press clicks the control without a tooltip, and the tooltip is missing.
    val clicked = report.steps.single().checks.single { it.dimension == CLICKED }
    assertWithMessage(summary).that(clicked.verdict).isEqualTo(Verdict.UNMATCHED)
    assertWithMessage(summary)
      .that(TraceHarness.settledDimensions(report, Verdict.UNMATCHED))
      .contains(Finding.MISSING)
  }

  private fun settledTexts(trace: TraceCapture): List<String> {
    val texts = ArrayList<String>()
    val state = trace.steps.single().settled?.state ?: return texts
    for (aspect in state.aspects) {
      if (aspect is TextAspect) texts.add(aspect.text)
    }
    return texts
  }

  private fun viewButton(activity: ComponentActivity): TraceScenario {
    var clicked = ""
    val button =
      harness.text(activity, LABEL).apply {
        val pad = harness.px(activity, 12)
        setPadding(pad, pad, pad, pad)
        setOnClickListener { clicked = LABEL }
        tooltipText = TOOLTIP
        layoutParams =
          FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { gravity = Gravity.CENTER }
      }
    return TraceScenario(
      root = harness.mountView(activity, button),
      stateProbe = { listOf(Fact(CLICKED, clicked)) },
    )
  }

  @OptIn(ExperimentalMaterial3Api::class)
  private fun composeButton(activity: ComponentActivity, tooltip: Boolean): TraceScenario {
    var clicked = ""
    val root =
      harness.mountCompose(activity) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
          val button: @Composable () -> Unit = {
            BasicText(
              LABEL,
              Modifier.clickable { clicked = LABEL }.padding(12.dp),
              style = harness.redStyle,
            )
          }
          if (tooltip) {
            TooltipBox(
              positionProvider =
                TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
              tooltip = { PlainTooltip { Text(TOOLTIP) } },
              state = rememberTooltipState(),
            ) {
              button()
            }
          } else {
            button()
          }
        }
      }
    return TraceScenario(root = root, stateProbe = { listOf(Fact(CLICKED, clicked)) })
  }

  private companion object {
    const val LABEL = "Filter"
    const val TOOLTIP = "Filter by type"
    const val CLICKED = "clicked"
  }
}
