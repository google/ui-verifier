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

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.aspect.Fact
import com.google.uiverification.aspect.TraceCapture
import java.io.File
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/**
 * Checks the scenario clock with View animations run in the draw
 * ([VerifierCapture.REAL_VIEW_ANIMATIONS_PROPERTY]), where the buttons that the traces click draw
 * their ripples. Robolectric moves the clock back to its start for each test but keeps the
 * animation clock's last reading, so without `VerifierCapture.rebaseAnimationClock` a ripple of the
 * second test of this class starts at the first test's end time, and the frames at a launch move
 * the clock by an hour (a scenario "ran longer than the period"). Either test may run second.
 * Skipped on a Robolectric that does not run Android's own draw (before 4.17).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ClockAlignmentRealViewAnimationsCaptureTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
  @get:Rule val folder = TemporaryFolder()

  @Before
  fun setUp() {
    System.setProperty(VerifierCapture.REAL_VIEW_ANIMATIONS_PROPERTY, "true")
  }

  @After
  fun tearDown() {
    System.clearProperty(VerifierCapture.REAL_VIEW_ANIMATIONS_PROPERTY)
  }

  @Test
  fun everyScenarioStartsAtAMultipleOfThePeriod() {
    val traces = traces(VerifierCapture(rule), folder.newFolder())

    assertThat(traces.map { it.name }).containsExactly("animate", "wait").inOrder()
    for (trace in traces) {
      val sinceStart = settledAt(trace.initialStateProbes) % VerifierCapture.SCENARIO_PERIOD_MS
      assertWithMessage(trace.name).that(sinceStart).isLessThan(1_000L)
    }
  }

  @Test
  fun aCaptureStartedLaterStartsItsScenariosAtTheSameTimes() {
    val first = traces(VerifierCapture(rule), folder.newFolder())
    val later = VerifierCapture(rule)
    later.clock.advance(12_345)
    val second = traces(later, folder.newFolder())

    for ((index, trace) in first.withIndex()) {
      val period = VerifierCapture.SCENARIO_PERIOD_MS
      val sinceStart = settledAt(trace.initialStateProbes) % period
      val laterSinceStart = settledAt(second[index].initialStateProbes) % period
      assertWithMessage(trace.name).that(laterSinceStart).isEqualTo(sinceStart)
    }
  }

  /**
   * The traces of [ClockSeam] (with a clock probe) captured by [capture] into [dir]; skips the test
   * where Robolectric does not run Android's own draw, which the capture reports.
   */
  private fun traces(capture: VerifierCapture, dir: File): List<TraceCapture> {
    val result = runCatching { capture.capture(ClockSeam(probesClock = true), dir) }
    val failure = result.exceptionOrNull()
    val cannotDraw =
      failure is IllegalStateException && failure.message.orEmpty().contains("Robolectric 4.17")
    assumeTrue("Robolectric does not run Android's own draw (needs 4.17)", !cannotDraw)
    return result.getOrThrow().getValue(DisplayProfile.PHONE_COMPACT).traces
  }

  private fun settledAt(probes: List<Fact>): Long =
    probes.single { it.kind == "uptime" }.value.toLong()
}
