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

package com.google.uiverification.testing

import android.os.Looper
import androidx.compose.ui.test.MainTestClock
import java.time.Duration
import org.robolectric.Shadows.shadowOf

/** The main looper of a Robolectric test. */
object TestMainLooper {
  /** Runs the tasks of the main looper that are due, as Robolectric tests do between steps. */
  fun idle() {
    shadowOf(Looper.getMainLooper()).idle()
  }

  /** Moves the main looper and [clock] forward by [ms] milliseconds without frame rounding. */
  fun advance(clock: MainTestClock, ms: Long) {
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    clock.advanceTimeBy(ms, ignoreFrameDuration = true)
  }

  /** Runs the tasks due now on the main looper and on [clock] without moving either clock. */
  fun idleAtCurrentTime(clock: MainTestClock) {
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ZERO)
    clock.advanceTimeBy(0, ignoreFrameDuration = true)
  }
}
