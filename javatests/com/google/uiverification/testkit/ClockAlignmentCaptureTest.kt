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

package com.google.uiverification.testkit

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextClock
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.aspect.Fact
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.diff.EquivalenceMatcher
import com.google.uiverification.diff.Verdict
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/**
 * Checks that every scenario starts at the same time of the virtual clock, also when the earlier
 * scenarios ran for different times: a clock that the framework shows matches between two apps
 * whose first trace ran for different times.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ClockAlignmentCaptureTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
  @get:Rule val folder = TemporaryFolder()

  @Test
  fun everyScenarioStartsAtAMultipleOfThePeriod() {
    val captures = VerifierCapture(rule).capture(ClockSeam(probesClock = true), folder.root)

    val traces = captures.getValue(DisplayProfile.PHONE_COMPACT).traces
    assertThat(traces.map { it.name }).containsExactly("animate", "wait").inOrder()
    for (trace in traces) {
      // The probe reads the clock once the screen has settled, a few frames after the start.
      val sinceStart = settledAt(trace.initialStateProbes) % VerifierCapture.SCENARIO_PERIOD_MS
      assertWithMessage(trace.name).that(sinceStart).isLessThan(1_000L)
    }
  }

  @Test
  fun aCaptureStartedLaterStartsItsScenariosAtTheSameTimes() {
    val first = VerifierCapture(rule).capture(ClockSeam(probesClock = true), folder.newFolder())
    val capture = VerifierCapture(rule)
    capture.clock.advance(12_345)
    val second = capture.capture(ClockSeam(probesClock = true), folder.newFolder())

    val firstTraces = first.getValue(DisplayProfile.PHONE_COMPACT).traces
    val secondTraces = second.getValue(DisplayProfile.PHONE_COMPACT).traces
    for ((index, trace) in firstTraces.withIndex()) {
      val period = VerifierCapture.SCENARIO_PERIOD_MS
      val sinceStart = settledAt(trace.initialStateProbes) % period
      val laterSinceStart = settledAt(secondTraces[index].initialStateProbes) % period
      assertWithMessage(trace.name).that(laterSinceStart).isEqualTo(sinceStart)
    }
  }

  @Test
  fun aClockShownByTheFrameworkMatchesAfterAnEarlierScenarioRanLonger() {
    val legacy = folder.newFolder("legacy")
    val migrated = folder.newFolder("migrated")
    // The legacy app animates in the first trace, twice; the migrated app does not. The minutes
    // and seconds that the TextClock shows at the start of the second trace are the same only if
    // that trace starts at the same time of the hour in both captures.
    val unusedLegacy = VerifierCapture(rule).capture(ClockSeam(animates = true), legacy)
    val unusedMigrated = VerifierCapture(rule).capture(ClockSeam(animates = false), migrated)

    val report =
      object : VerifierDiffTest() {
          override fun legacyDirectory(): File = legacy

          override fun migratedDirectory(): File = migrated
        }
        .compare()

    val summary = EquivalenceMatcher.summary(report)
    val traces = report.traces.values.single().reports
    assertWithMessage(summary).that(report.screens.verdict).isEqualTo(Verdict.MATCHED)
    assertWithMessage(summary)
      .that(traces.single { it.name == "wait" }.verdict)
      .isEqualTo(Verdict.MATCHED)
    // Within a scenario the clocks are not aligned: after the two animations, the legacy app is
    // more than a second later than the migrated app, and shows a later time (docs/test_kit.md,
    // "Clocks"). After one animation, whether it shows another second depends on where in the
    // second the trace started.
    val animate = traces.single { it.name == "animate" }
    assertWithMessage(summary).that(animate.initialReport.verdict).isEqualTo(Verdict.MATCHED)
    assertWithMessage(summary).that(animate.steps.last().verdict).isEqualTo(Verdict.UNMATCHED)
  }

  private fun settledAt(probes: List<Fact>): Long =
    probes.single { it.kind == "uptime" }.value.toLong()
}

/**
 * A screen with a `TextClock` that shows the minutes and seconds of the virtual clock, and two
 * buttons: `Animate` runs a 2 s animation with [ANIMATES] set and nothing otherwise, and `Wait`
 * does nothing.
 */
class ClockActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val animates = intent.getBooleanExtra(ANIMATES, false)
    val clock =
      TextClock(this).apply {
        format12Hour = "mm:ss"
        format24Hour = "mm:ss"
      }
    val animate =
      Button(this).apply {
        text = "Animate"
        isAllCaps = false
        setOnClickListener {
          if (animates) ValueAnimator.ofFloat(0f, 1f).setDuration(2_000).start()
        }
      }
    val wait =
      Button(this).apply {
        text = "Wait"
        isAllCaps = false
      }
    setContentView(
      LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(Color.WHITE)
        addView(clock)
        addView(animate)
        addView(wait)
      }
    )
  }

  companion object {
    const val ANIMATES = "animates"
  }
}

/**
 * Opens [ClockActivity]; with [probesClock], the state probe reads the clock (`uptime`) when the
 * screen has settled.
 */
class ClockSeam(private val animates: Boolean = false, private val probesClock: Boolean = false) :
  VerifierSeam() {
  override fun seed() {}

  override fun launchIntent(context: Context): Intent =
    Intent(context, ClockActivity::class.java).putExtra(ClockActivity.ANIMATES, animates)

  override fun migrationTargets(activity: Activity): List<View> =
    listOf(activity.findViewById(android.R.id.content))

  override fun stateProbe(): List<Fact> =
    if (probesClock) listOf(Fact("uptime", SystemClock.uptimeMillis().toString())) else emptyList()

  override fun profiles(): List<DisplayProfile> = listOf(DisplayProfile.PHONE_COMPACT)

  override fun traces(): List<UiTrace> =
    listOf(
      UiTrace(
        "animate",
        listOf(
          UiAction.Click(UiTarget(text = "Animate")),
          UiAction.Click(UiTarget(text = "Animate")),
        ),
      ),
      UiTrace("wait", listOf(UiAction.Click(UiTarget(text = "Wait")))),
    )
}
