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

import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.Comparison

/**
 * Optional data a capture records besides the aspects; nothing by default (byte-identical
 * captures).
 *
 * @property screenshots whether each trace records a screenshot of its initial screen and of every
 *   settled step ([Screenshots], docs/screenshots.md). Screenshots are for people: the diff never
 *   reads them.
 * @property frames whether, and how, each step records frames of its screen while it moves, or
 *   `null` for none ([FrameSampling]).
 * @property comparison what every capture asserts about the screen it is compared with (
 *   [CaptureResult.comparison]), or `null` for no assertion. A capture records
 *   [Comparison.COMPOSE_TO_COMPOSE] only when its screen has a Compose node, so that a screen with
 *   no Compose content never claims to be compared as one.
 * @property settleDurationMs when set, captures each screen after advancing the virtual clock by
 *   this many milliseconds instead of waiting for every animation to finish (
 *   [ScreenSettle.settleForDuration], docs/regression_motion.md, "Continuous animations"). Valid
 *   only when [comparison] is [Comparison.COMPOSE_TO_COMPOSE], where both sides run on the same
 *   virtual clock: screens with an app-driven infinite loop (such as `LaunchedEffect { while (true)
 *   { animatable.animateTo(...) } }`) otherwise never settle and make every step `UNVERIFIED`.
 * @property imeVisibility whether each resolved `Click` or `SetText` step on an editable field
 *   records [com.google.uiverification.aspect.StepCapture.imeVisible] from
 *   `WindowInsets.Type.ime()` (API 30+). `null` (default) records automatically on real devices and
 *   emulators (`Build.FINGERPRINT != "robolectric"`) while omitting it under Robolectric, where no
 *   real IME service runs and `rootWindowInsets` always reports `false`. Set to `true` in
 *   Robolectric tests that attach simulated `WindowInsets`.
 */
data class CaptureExtras(
  val accessibility: Boolean = false,
  val testSelectors: Boolean = false,
  val screenshots: Boolean = false,
  val frames: FrameSampling? = null,
  val comparison: Comparison? = null,
  val settleDurationMs: Long? = null,
  val imeVisibility: Boolean? = null,
) {
  init {
    if (settleDurationMs != null) {
      require(settleDurationMs >= 0L) {
        "The settle duration must not be negative: $settleDurationMs"
      }
      require(comparison == Comparison.COMPOSE_TO_COMPOSE) {
        "settleDurationMs requires comparison=${Comparison.COMPOSE_TO_COMPOSE.jsonName}"
      }
    }
  }

  companion object {
    val NONE = CaptureExtras()
  }
}

/**
 * Frames sampled while a step's screen moves (docs/regression_motion.md, "Frames while a step
 * settles"): after the action is dispatched, the screen is captured every [intervalMs] of the
 * clock, at most [max] times, until it stops changing. Meant for regression checks of one toolkit
 * against itself; the frames never decide a verdict.
 *
 * @property intervalMs the clock between two frames. The clock moves by frames of 16 ms, so a frame
 *   is taken at the first frame at or after each multiple of it (48 ms: every third frame).
 * @property max the most frames of one step.
 * @property infiniteAnimations whether infinite Compose animations run while frames are sampled,
 *   from a step's action (or the screen's launch) until the step settles, where a Compose test rule
 *   would stop them (docs/regression_motion.md, "Infinite animations"). Needs a clock that can let
 *   them run ([TraceClock.runInfiniteAnimations]). The settle stops them, so the settled screen
 *   shows them where they were then; one that stopped stays there until it is composed again.
 * @property stepPeriodMs aligns each step after step 0 to the next multiple of this many
 *   milliseconds from the trace's start, so that a fix that settles an earlier step faster does not
 *   shift the virtual-clock phase of later steps (docs/regression_motion.md, "Step start
 *   alignment"). `null` or `0` disables alignment (opt-in, because `ComposeTestRule`'s
 *   `MainTestClock` shares a single `TestCoroutineScheduler` between animation frames and `delay()`
 *   timers, so advancing the clock between steps expires transient timers such as Material 3
 *   `Snackbar`s, tooltips, and `DelayedOnsets`; standard Compose animations such as
 *   `rememberInfiniteTransition`, `CircularProgressIndicator`, and `LaunchedEffect` loops under
 *   `settleDurationMs` do not drift when disabled). [DEFAULT_STEP_PERIOD_MS] is the recommended
 *   opt-in value for screens whose animations read absolute virtual clock time.
 */
data class FrameSampling(
  val intervalMs: Long = DEFAULT_INTERVAL_MS,
  val max: Int = DEFAULT_MAX,
  val infiniteAnimations: Boolean = true,
  val stepPeriodMs: Long? = null,
) {
  init {
    require(intervalMs > 0) { "The frame interval must be positive: $intervalMs" }
    require(max > 0) { "The most frames must be positive: $max" }
    if (stepPeriodMs != null) {
      require(stepPeriodMs >= 0L) { "The step period must not be negative: $stepPeriodMs" }
    }
  }

  /** The effective step alignment period for [comparison], in milliseconds (`0` when disabled). */
  fun effectiveStepPeriodMs(@Suppress("UNUSED_PARAMETER") comparison: Comparison?): Long =
    stepPeriodMs ?: 0L

  companion object {
    const val DEFAULT_INTERVAL_MS = 48L
    const val DEFAULT_MAX = 20

    /**
     * Recommended opt-in step alignment period in Compose-to-Compose frame captures: 15 seconds,
     * comfortably above the maximum duration of a settling step (touch/gesture + default frame
     * sampling + 9.6 s bounded settle ≈ 11.5 s), so any step that settles lands in the same slot on
     * both sides without splitting across a boundary.
     */
    const val DEFAULT_STEP_PERIOD_MS = 15_000L
  }
}
