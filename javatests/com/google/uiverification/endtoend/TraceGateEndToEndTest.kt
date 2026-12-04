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
import android.view.View
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.capture.TraceScenario
import com.google.uiverification.diff.ReportText
import com.google.uiverification.diff.Verdict
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The migration gate in an interaction trace: every captured state of the migrated screen is gated,
 * so a View that only a click brings under the migrated root fails at that step.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TraceGateEndToEndTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

  private val harness = TraceHarness(rule)

  @Before
  fun setUp() {
    harness.setUp()
  }

  @After
  fun tearDown() {
    harness.tearDown()
  }

  @Test
  fun composeDetailsPassAtEveryState() {
    val report = harness.runAndDiff("details", SHOW, ::legacy) { compose(it, embedded = false) }

    val summary = ReportText.summary(report)
    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.MATCHED)
    assertWithMessage(summary).that(report.initialGate?.verdict).isEqualTo(Verdict.MATCHED)
    assertWithMessage(summary).that(report.steps.single().gate?.verdict).isEqualTo(Verdict.MATCHED)
    assertThat(report.gateVerdict).isEqualTo(Verdict.MATCHED)
  }

  @Test
  fun androidViewAddedByAClickFailsAtThatStep() {
    val report = harness.runAndDiff("details", SHOW, ::legacy) { compose(it, embedded = true) }

    val summary = ReportText.summary(report)
    assertWithMessage(summary).that(report.initialGate?.verdict).isEqualTo(Verdict.MATCHED)
    assertWithMessage(summary)
      .that(report.steps.single().gate?.verdict)
      .isEqualTo(Verdict.UNMATCHED)
    assertThat(report.gateVerdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(summary).contains("not compose: embedded View [")
    assertThat(summary).contains("; migration gate: FAIL")
  }

  private fun legacy(activity: ComponentActivity): TraceScenario {
    val column = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    val show =
      harness.text(activity, "Show").apply {
        layoutParams =
          LinearLayout.LayoutParams(harness.px(activity, 120), harness.px(activity, 48))
        gravity = Gravity.CENTER_VERTICAL
        setOnClickListener { column.addView(harness.text(activity, "DETAILS")) }
      }
    column.addView(show)
    return TraceScenario(root = harness.mountView(activity, column))
  }

  private fun compose(activity: ComponentActivity, embedded: Boolean): TraceScenario {
    val root =
      harness.mountCompose(activity) {
        var shown by remember { mutableStateOf(false) }
        Column {
          Box(
            Modifier.size(120.dp, 48.dp).clickable { shown = true },
            contentAlignment = Alignment.CenterStart,
          ) {
            BasicText("Show", style = harness.redStyle)
          }
          if (shown && embedded) AndroidView({ harness.text(it, "DETAILS") })
          if (shown && !embedded) BasicText("DETAILS", style = harness.redStyle)
        }
      }
    return TraceScenario(
      root = root,
      migratedRoots = { listOf(activity.findViewById<View>(android.R.id.content)) },
    )
  }

  private companion object {
    val SHOW = listOf(UiAction.Click(UiTarget(text = "Show")))
  }
}
