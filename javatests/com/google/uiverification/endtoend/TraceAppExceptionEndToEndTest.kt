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
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.BaseAdapter
import android.widget.GridView
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.Fact
import com.google.uiverification.aspect.SwipeDirection
import com.google.uiverification.aspect.TargetResolution
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.capture.AppExceptions
import com.google.uiverification.capture.TraceRunner
import com.google.uiverification.capture.TraceScenario
import com.google.uiverification.capture.view.ViewCaptureAdapter
import com.google.uiverification.capture.view.ViewNode
import com.google.uiverification.capture.view.material.MaterialAdapters
import com.google.uiverification.diff.ReportText
import com.google.uiverification.diff.TraceDiff
import com.google.uiverification.diff.TraceDiffReport
import com.google.uiverification.diff.Verdict
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/**
 * An exception that the app throws outside the code that runs a step (docs/capture_timing.md, "App
 * exceptions"; docs/diff.md, "Interaction traces").
 *
 * When a migrated tab grid keys its lazy items by an object that a `Bundle` cannot hold,
 * `SaveableStateHolder` throws `IllegalArgumentException` while the grid composes its items in
 * measure. A Compose test rule keeps such an exception until the end of the test, so the trace
 * showed only its symptoms (missing cards) and the capture test failed at teardown. The screens: a
 * View `GridView` of four tab cards against a Compose `LazyVerticalGrid` keyed by the tab's id (a
 * `Long`, which a `Bundle` holds) or by the tab object itself. A click on a card records it in the
 * state probe.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TraceAppExceptionEndToEndTest {

  // The replacement, which takes a `ComposeUiTestConfig`, is not in Compose 1.11 (Gradle build).
  @Suppress("DEPRECATION")
  @get:Rule
  val rule =
    createAndroidComposeRule<ComponentActivity>(effectContext = AppExceptions.coroutineHandler)

  private val harness = TraceHarness(rule)

  private val actions = listOf(UiAction.Click(UiTarget(text = "Moon")))

  @Before
  fun setUp() {
    harness.setUp()
  }

  @After
  fun tearDown() {
    harness.tearDown()
  }

  @Test
  fun gridKeyedBySaveableIds_matches() {
    val report = harness.runAndDiff("tabs", actions, ::viewGrid) { grid(it, Key.ID) }

    assertMatched(report)
    assertThat(report.steps.single().checks.single { it.dimension == CLICKED }.migrated)
      .isEqualTo("Moon")
  }

  @Test
  fun gridKeyedByObjects_isUnmatched_andTheReportNamesTheException() {
    val migrated = harness.run("tabs", actions) { grid(it, Key.OBJECT) }

    assertThat(migrated.openingException).startsWith("java.lang.IllegalArgumentException")
    assertThat(migrated.steps.single().resolution).isEqualTo(TargetResolution.NOT_RUN)
    val report = harness.runAndDiff("tabs", actions, ::viewGrid) { grid(it, Key.OBJECT) }
    assertOpeningUnmatched(report, "java.lang.IllegalArgumentException: Type of the key")
  }

  @Test
  fun exceptionWhileTheMigratedFactoryBuildsTheScreen_isUnmatched() {
    val report =
      harness.runAndDiff("tabs", actions, ::viewGrid) { throw IllegalStateException("no tabs") }

    assertOpeningUnmatched(report, "java.lang.IllegalStateException: no tabs")
  }

  @Test
  fun exceptionOfTheLegacyApp_isATraceError_notMatched() {
    val report =
      harness.runAndDiff("tabs", actions, { throw IllegalStateException("no tabs") }) {
        grid(it, Key.ID)
      }

    assertTraceError(report)
  }

  @Test
  fun exceptionOfBothApps_isATraceError() {
    val report =
      harness.runAndDiff("tabs", actions, { throw IllegalStateException("legacy") }) {
        grid(it, Key.OBJECT)
      }

    assertTraceError(report)
    val stop = checkNotNull(report.stop) { "Expected report to stop" }
    assertThat(stop.reason).contains("legacy")
  }

  @Test
  fun gridThatLosesItsSaveableKeysOnAClick_isUnmatchedAtTheStep() {
    val report = harness.runAndDiff("tabs", actions, ::viewGrid) { grid(it, Key.OBJECT_ON_CLICK) }

    assertStepUnmatched(report, "java.lang.IllegalArgumentException: Type of the key")
  }

  @Test
  fun effectThatThrowsAfterAClick_isUnmatchedAtTheStep() {
    val report = harness.runAndDiff("tabs", actions, ::viewGrid) { grid(it, Key.ID, Crash.EFFECT) }

    assertStepUnmatched(report, "java.lang.IllegalStateException: effect")
  }

  @Test
  fun dialogWhoseGridThrowsWhenItOpens_isUnmatchedAtTheStep() {
    val report = harness.runAndDiff("tabs", actions, ::viewGrid) { grid(it, Key.ID, Crash.DIALOG) }

    assertStepUnmatched(report, "java.lang.IllegalArgumentException: Type of the key")
  }

  @Test
  fun threadThatDiesOnAClick_isUnmatchedAtTheStep() {
    val report = harness.runAndDiff("tabs", actions, ::viewGrid) { grid(it, Key.ID, Crash.THREAD) }

    assertStepUnmatched(report, "java.lang.IllegalStateException: thread")
  }

  @Test
  fun theRuleStillSeesItsOwnRoots_andTheHandlersArePutBackAfterATrace() {
    val defaultBefore = Thread.getDefaultUncaughtExceptionHandler()
    val unused = harness.run("tabs", actions) { grid(it, Key.OBJECT) }

    assertThat(Thread.getDefaultUncaughtExceptionHandler()).isSameInstanceAs(defaultBefore)
    // The rule's registry is set up again: it finds the composables of its own activity (with the
    // harness's frames running again, as the rule's own idling needs them).
    harness.tearDown()
    rule.setContent { BasicText("Rule content") }
    assertThat(rule.onAllNodes(hasText("Rule content")).fetchSemanticsNodes()).hasSize(1)
  }

  // An exception of the verifier's own code is not the app's (AppExceptions): the run fails with it
  // instead of recording it as an exception of the app (an UNMATCHED migrated trace, or a trace
  // error of the legacy one). Injected through a capture adapter, the verifier's extension point
  // that every capture and target lookup calls.

  @Test
  fun verifierExceptionWhileTheScreenOpens_failsTheRun_andIsNotTheApps() {
    val e =
      assertThrows(IllegalStateException::class.java) {
        runWithFailingAdapter(listOf(UiAction.Click(UiTarget(text = HANDLE)))) {
          handleScreen(it, pressedFromTheStart = true)
        }
      }

    assertThat(e).hasMessageThat().isEqualTo(ADAPTER_FAILURE)
  }

  @Test
  fun verifierExceptionDuringAStep_failsTheRun_andIsNotTheApps() {
    // The held capture of a swipe (verifier code between the app's touch events) sees the press
    // indicator that the app shows while the finger is down.
    val swipe = listOf(UiAction.Swipe(UiTarget(text = HANDLE), SwipeDirection.UP))
    val e =
      assertThrows(IllegalStateException::class.java) {
        runWithFailingAdapter(swipe) { handleScreen(it, pressedFromTheStart = false) }
      }

    assertThat(e).hasMessageThat().isEqualTo(ADAPTER_FAILURE)
  }

  @Test
  fun theSameScreenWithoutTheVerifierException_runsTheSwipe() {
    val swipe = listOf(UiAction.Swipe(UiTarget(text = HANDLE), SwipeDirection.UP))
    val capture = harness.run("handle", swipe) { handleScreen(it, pressedFromTheStart = false) }

    assertThat(capture.openingException).isNull()
    assertThat(capture.steps.single().exception).isNull()
    assertThat(capture.steps.single().resolution).isEqualTo(TargetResolution.RESOLVED)
    assertThat(capture.steps.single().held).isNotNull()
  }

  private fun runWithFailingAdapter(
    actions: List<UiAction>,
    build: (ComponentActivity) -> TraceScenario,
  ) =
    TraceRunner.run(
      name = "handle",
      actions = actions,
      adapters = MaterialAdapters.ALL + FailsOnTheIndicator,
      clock = harness.clock,
      framePending = harness.framePending,
      scenarioFactory = { harness.scenario(build) },
    )

  /** A capture adapter with a bug: it throws when it captures the shown press indicator. */
  private object FailsOnTheIndicator : ViewCaptureAdapter {
    override fun capture(node: ViewNode): List<Aspect> {
      check(node.view.tag != INDICATOR || !node.view.isShown) { ADAPTER_FAILURE }
      return emptyList()
    }
  }

  /** A handle that shows a press indicator while a finger is down on it. */
  private fun handleScreen(
    activity: ComponentActivity,
    pressedFromTheStart: Boolean,
  ): TraceScenario {
    val indicator =
      harness.text(activity, "Pressed").apply {
        tag = INDICATOR
        visibility = if (pressedFromTheStart) View.VISIBLE else View.GONE
      }
    val handle =
      harness.text(activity, HANDLE).apply {
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, harness.px(activity, CARD_DP))
        setOnTouchListener { _, event ->
          val down =
            event.actionMasked == MotionEvent.ACTION_DOWN ||
              event.actionMasked == MotionEvent.ACTION_MOVE
          indicator.visibility = if (down) View.VISIBLE else View.GONE
          true
        }
      }
    val column =
      LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        addView(handle)
        addView(indicator)
      }
    return TraceScenario(root = harness.mountView(activity, column))
  }

  private fun assertMatched(report: TraceDiffReport) {
    val summary = ReportText.summary(report)
    assertWithMessage(summary).that(report.stop).isNull()
    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.MATCHED)
  }

  private fun assertOpeningUnmatched(report: TraceDiffReport, exception: String) {
    val summary = ReportText.summary(report)
    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.UNMATCHED)
    val check = report.traceChecks.single { it.dimension == TraceDiff.APP_EXCEPTION }
    assertWithMessage(summary).that(check.verdict).isEqualTo(Verdict.UNMATCHED)
    assertWithMessage(summary).that(check.migrated).startsWith(exception)
    val stop = checkNotNull(report.stop) { "Expected report to stop" }
    assertWithMessage(summary).that(stop.opening).isTrue()
    assertWithMessage(summary).that(stop.traceError).isFalse()
    assertWithMessage(summary).that(summary).contains("UNMATCHED while the screen opened")
    assertWithMessage(summary).that(summary).contains(exception)
    // The symptoms of the crash (the cards it did not show) are not reported.
    assertWithMessage(summary).that(report.initialReport.findings).isEmpty()
  }

  private fun assertTraceError(report: TraceDiffReport) {
    val summary = ReportText.summary(report)
    val stop = checkNotNull(report.stop) { "Expected report to stop" }
    assertWithMessage(summary).that(stop.traceError).isTrue()
    assertWithMessage(summary).that(stop.opening).isTrue()
    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.UNVERIFIED)
    assertWithMessage(summary).that(summary).contains("TRACE ERROR while the screen opened")
  }

  private fun assertStepUnmatched(report: TraceDiffReport, exception: String) {
    val summary = ReportText.summary(report)
    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.UNMATCHED)
    val check = report.steps.single().checks.single()
    assertWithMessage(summary).that(check.dimension).isEqualTo(TraceDiff.APP_EXCEPTION)
    assertWithMessage(summary).that(check.migrated).startsWith(exception)
    assertWithMessage(summary).that(summary).contains(exception)
  }

  /** How the migrated grid keys its items. */
  private enum class Key {
    /** By the tab's id, which a `Bundle` holds. */
    ID,
    /** By the tab object, which a `Bundle` cannot hold. */
    OBJECT,
    /** By the id until a card is clicked, then by the tab object. */
    OBJECT_ON_CLICK,
  }

  /** What else a click on a migrated card does. */
  private enum class Crash {
    NONE,
    /** Starts an effect that throws. */
    EFFECT,
    /** Opens a dialog with a grid keyed by the tab objects. */
    DIALOG,
    /** Starts a thread that throws, and waits for it. */
    THREAD,
  }

  private class Tab(val id: Long, val title: String)

  private fun viewGrid(activity: ComponentActivity): TraceScenario {
    var clicked = ""
    val grid =
      GridView(activity).apply {
        numColumns = 2
        adapter =
          object : BaseAdapter() {
            override fun getCount() = TABS.size

            override fun getItem(position: Int) = TABS[position]

            override fun getItemId(position: Int) = TABS[position].id

            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
              harness.text(parent.context, TABS[position].title).apply {
                layoutParams = ViewGroup.LayoutParams(MATCH_PARENT, harness.px(activity, CARD_DP))
                gravity = Gravity.CENTER_VERTICAL
                setOnClickListener { clicked = TABS[position].title }
              }
          }
      }
    return TraceScenario(
      root = harness.mountView(activity, grid),
      stateProbe = { listOf(Fact(CLICKED, clicked)) },
    )
  }

  private fun grid(
    activity: ComponentActivity,
    key: Key,
    crash: Crash = Crash.NONE,
  ): TraceScenario {
    var clicked = ""
    return TraceScenario(
      root =
        harness.mountCompose(activity) {
          var saveable by remember { mutableStateOf(key != Key.OBJECT) }
          var crashing by remember { mutableStateOf(false) }
          Cards(saveable) { tab ->
            clicked = tab.title
            if (key == Key.OBJECT_ON_CLICK) saveable = false
            if (crash == Crash.THREAD) {
              val thread = Thread { throw IllegalStateException("thread") }
              thread.start()
              thread.join()
            }
            crashing = true
          }
          if (crashing && crash == Crash.EFFECT) {
            LaunchedEffect(Unit) { throw IllegalStateException("effect") }
          }
          if (crashing && crash == Crash.DIALOG) {
            Dialog(onDismissRequest = {}) { Cards(saveable = false) {} }
          }
        },
      stateProbe = { listOf(Fact(CLICKED, clicked)) },
    )
  }

  @Composable
  private fun Cards(saveable: Boolean, onClick: (Tab) -> Unit) {
    LazyVerticalGrid(GridCells.Fixed(2), Modifier.fillMaxWidth()) {
      items(TABS, key = { if (saveable) it.id else it }) { tab ->
        Box(
          Modifier.height(CARD_DP.dp).clickable { onClick(tab) },
          contentAlignment = Alignment.CenterStart,
        ) {
          BasicText(tab.title, style = harness.redStyle)
        }
      }
    }
  }

  private companion object {
    const val CLICKED = "clicked"
    const val HANDLE = "Handle"
    const val INDICATOR = "press indicator"
    const val ADAPTER_FAILURE = "a bug of the verifier's capture adapter"
    const val CARD_DP = 90
    val TABS = listOf(Tab(1, "Earth"), Tab(2, "Moon"), Tab(3, "Mars"), Tab(4, "Venus"))
  }
}
