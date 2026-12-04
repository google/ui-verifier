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

import android.content.Context
import android.graphics.Color as AndroidColor
import android.util.TypedValue
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.AffordanceAspect
import com.google.uiverification.aspect.Fact
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.capture.TraceScenario
import com.google.uiverification.diff.AffordanceDiff
import com.google.uiverification.diff.Check
import com.google.uiverification.diff.Finding
import com.google.uiverification.diff.ReportText
import com.google.uiverification.diff.TraceDiffReport
import com.google.uiverification.diff.Verdict
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A field that one app focuses at once and the other after a short timer (docs/diff.md, "Delayed
 * onsets"). The legacy screen focuses its `EditText` in a `post`; the migrated one focuses its
 * `BasicTextField` in `LaunchedEffect { delay(100) }`. The settle of the opening screen does not
 * wait for the timer, so the opening screens differ in the focus; the focus lands while the next
 * step, a click on [GO] away from the field, settles.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TraceDelayedOnsetEndToEndTest {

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

  private val actions =
    listOf(UiAction.Click(UiTarget(text = GO)), UiAction.Click(UiTarget(text = GO)))

  /** Focus by `post` against focus after a 100 ms delay: matched, with a report-only note. */
  @Test
  fun focusAfterAShortDelay_isMatched_withADelayedOnsetNote() {
    val report = harness.runAndDiff("share", actions, ::legacy) { composeScreen(it, 100) }

    val summary = ReportText.summary(report)
    assertWithMessage(summary).that(report.stop).isNull()
    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.MATCHED)
    val onset = report.initialReportOnlyChecks.single { it.dimension == DELAYED_ONSET }
    assertWithMessage(summary).that(onset.verdict).isEqualTo(Verdict.UNOBSERVABLE)
    assertWithMessage(summary).that(onset.legacy).startsWith("focused true")
    assertWithMessage(summary).that(onset.migrated).startsWith("focused false")
    assertWithMessage(summary).that(summary).contains(DELAYED_ONSET)
    for (step in report.steps) {
      val settledReport = checkNotNull(step.settledReport) { "Step has no settled report" }
      val focus =
        checkNotNull(fieldFocus(settledReport.states)) { "Settled report has no field focus" }
      assertWithMessage(summary).that(focus.verdict).isEqualTo(Verdict.MATCHED)
      assertWithMessage(summary).that(focus.migrated).isEqualTo("true")
    }
  }

  /** A migrated field that never takes the focus is unmatched on the opening screen. */
  @Test
  fun fieldThatNeverTakesTheFocus_isUnmatched() {
    val report = harness.runAndDiff("share", actions, ::legacy) { composeScreen(it, null) }

    val summary = ReportText.summary(report)
    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.UNMATCHED)
    assertWithMessage(summary).that(report.initialReport.verdict).isEqualTo(Verdict.UNMATCHED)
    assertWithMessage(summary).that(onsets(report)).isEmpty()
  }

  /**
   * A migrated field that takes the focus 1500 ms after the opening screen, longer than the 1 s
   * limit. The click on [GO] starts a 2 s animation on the migrated screen, so the focus lands
   * while step 0 settles and both screens show it focused after it: the difference of the opening
   * screen is reported because it lasted too long, not because the focus never came.
   */
  @Test
  fun focusAfterTheLimit_isUnmatched() {
    val report =
      harness.runAndDiff("share", actions, ::legacy) {
        composeScreen(it, 1500, animateOnGoMs = 2000)
      }

    val summary = ReportText.summary(report)
    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.UNMATCHED)
    assertWithMessage(summary).that(report.initialReport.verdict).isEqualTo(Verdict.UNMATCHED)
    val opening =
      checkNotNull(fieldFocus(report.initialReport.states)) { "Initial report has no field focus" }
    assertWithMessage(summary).that(opening.verdict).isEqualTo(Verdict.UNMATCHED)
    val settledReport =
      checkNotNull(report.steps[0].settledReport) { "Step 0 has no settled report" }
    val afterStep =
      checkNotNull(fieldFocus(settledReport.states)) { "Step 0 settled report has no field focus" }
    assertWithMessage(summary).that(afterStep.verdict).isEqualTo(Verdict.MATCHED)
    assertWithMessage(summary).that(afterStep.migrated).isEqualTo("true")
    assertWithMessage(summary).that(onsets(report)).isEmpty()
  }

  /** The legacy screen: a field focused in a `post`, and [GO], which counts its clicks. */
  private fun legacy(activity: ComponentActivity): TraceScenario {
    var clicks = 0
    val column =
      LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        addView(field(activity).apply { post { requestFocus() } })
        addView(
          harness.text(activity, GO).apply {
            setPadding(0, harness.px(activity, 24), 0, 0)
            setOnClickListener { clicks++ }
          }
        )
      }
    return TraceScenario(
      root = harness.mountView(activity, column),
      stateProbe = { listOf(Fact("clicks", clicks.toString())) },
    )
  }

  /**
   * The migrated screen: a field that takes the focus after [focusAfterMs] (never if `null`), and
   * [GO], which counts its clicks and, if [animateOnGoMs] is set, runs an animation of that length
   * whose value nothing reads.
   */
  private fun composeScreen(
    activity: ComponentActivity,
    focusAfterMs: Long?,
    animateOnGoMs: Int? = null,
  ): TraceScenario {
    var clicks = 0
    val root =
      harness.mountCompose(activity) {
        val state = rememberTextFieldState()
        val focusRequester = remember { FocusRequester() }
        val scope = rememberCoroutineScope()
        val progress = remember { Animatable(0f) }
        Column {
          BasicTextField(
            state,
            Modifier.size(FIELD_WIDTH_DP.dp, FIELD_HEIGHT_DP.dp).focusRequester(focusRequester),
            textStyle = RED,
            cursorBrush = NO_CURSOR,
            decorator =
              TextFieldDecorator { inner ->
                Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                  if (state.text.isEmpty()) BasicText(HINT, style = RED)
                  inner()
                }
              },
          )
          BasicText(
            GO,
            Modifier.clickable {
                clicks++
                if (animateOnGoMs != null) {
                  scope.launch {
                    progress.snapTo(0f)
                    progress.animateTo(1f, tween(animateOnGoMs))
                  }
                }
              }
              .padding(top = 24.dp),
            style = harness.redStyle,
          )
        }
        if (focusAfterMs != null) {
          LaunchedEffect(Unit) {
            delay(focusAfterMs)
            focusRequester.requestFocus()
          }
        }
      }
    return TraceScenario(root = root, stateProbe = { listOf(Fact("clicks", clicks.toString())) })
  }

  /** An `EditText` of the size of the migrated field, hinted [HINT], without a cursor. */
  private fun field(context: Context): EditText =
    EditText(context).apply {
      layoutParams =
        LinearLayout.LayoutParams(
          harness.px(context, FIELD_WIDTH_DP),
          harness.px(context, FIELD_HEIGHT_DP),
        )
      gravity = Gravity.TOP or Gravity.START
      background = null
      val px = { dp: Int -> harness.px(context, dp) }
      setPadding(px(16), px(12), px(16), px(12))
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
      setTextColor(AndroidColor.RED)
      setHintTextColor(AndroidColor.RED)
      includeFontPadding = false
      isCursorVisible = false
      hint = HINT
    }

  /** The focus check of the field (the element that takes text) among [states], or `null`. */
  private fun fieldFocus(states: List<Finding>): Check? {
    for (finding in states) {
      val migrated = finding.migrated as? AffordanceAspect ?: continue
      if (AffordanceAspect.Action.EDIT !in migrated.actions) continue
      return finding.checks.firstOrNull { it.dimension == AffordanceDiff.FOCUSED }
    }
    return null
  }

  private fun onsets(report: TraceDiffReport) =
    report.initialReportOnlyChecks.filter { it.dimension == DELAYED_ONSET } +
      report.steps.flatMap { step ->
        step.reportOnlyChecks.filter { it.dimension == DELAYED_ONSET }
      }

  private companion object {
    const val GO = "Go"

    /**
     * The dimension of a delayed onset check (`DelayedOnsets.DELAYED_ONSET`, internal to the diff).
     */
    const val DELAYED_ONSET = "delayed onset"
    const val HINT = "Add a comment"
    const val FIELD_WIDTH_DP = 200
    const val FIELD_HEIGHT_DP = 48
    val RED = TextStyle(color = Color.Red, fontSize = 16.sp)
    val NO_CURSOR = SolidColor(Color.Transparent)
  }
}
