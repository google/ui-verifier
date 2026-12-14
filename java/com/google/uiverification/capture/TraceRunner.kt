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

import android.content.res.Resources
import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.snapshots.Snapshot
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.Fact
import com.google.uiverification.aspect.FrameCapture
import com.google.uiverification.aspect.ProbedState
import com.google.uiverification.aspect.StepCapture
import com.google.uiverification.aspect.TargetResolution
import com.google.uiverification.aspect.TraceCapture
import com.google.uiverification.aspect.TracePrefixCheck
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.capture.view.ViewCapture
import com.google.uiverification.capture.view.ViewCaptureAdapter
import com.google.uiverification.capture.view.material.MaterialAdapters

/**
 * A fresh screen instance and its observation hooks, built by the factory of [TraceRunner.run].
 *
 * @property root the root [View] of the screen (for example `activity.window.decorView`).
 * @property sideEffectSource supplies OS boundary observations (`Intent`s, activity finish/result,
 *   toasts, clipboard) for each step.
 * @property stateProbe returns app-state facts ([Fact]) from the app's view model, repository, or
 *   preferences after each step.
 * @property close cleanup invoked when the runner is done with the screen.
 * @property migratedRoots the Views the migration replaced the content of, looked up before every
 *   capture, for the migration gate ([ScreenCapture.capture]); empty for a legacy screen. A `null`
 *   root, a target that was not found, is recorded as not on the screen. The initial states and
 *   every settled step are gated; held captures are not, since a held screen is a moment in a
 *   gesture.
 */
class TraceScenario(
  val root: View,
  val sideEffectSource: SideEffectSource = object : SideEffectSource {},
  val stateProbe: () -> List<Fact> = { emptyList() },
  val close: () -> Unit = {},
  val migratedRoots: () -> List<View?> = { emptyList() },
)

/**
 * The traces of a suite that [TraceRunner.runSuite] ran, and the names of those it left out.
 *
 * @property traces the capture of each trace that ran, in suite order.
 * @property pruned the names of the traces left out because their actions are a prefix of another
 *   trace of the suite ([TracePrefixCheck.pruneDuplicatePrefixes]).
 */
class TraceSuiteRun(val traces: List<TraceCapture>, val pruned: List<String>)

/**
 * Another anchor for a gesture that got no response: the identity of a gesture's target (a list
 * row, named by its text) and the anchor (where the finger goes in it) are apart, and a migrated
 * item may have its handle elsewhere. [TraceRunner.run] asks it after each step.
 */
interface GestureFallback {
  /** Whether the app responded to [action], run on the screen [before], with [step]. */
  fun responded(action: UiAction, before: CaptureResult, step: StepCapture): Boolean

  /** The same gesture from the other anchors of its item on [before], or none. */
  fun alternatives(action: UiAction, before: CaptureResult): List<UiAction>
}

/**
 * Runs interaction traces ([UiAction] sequences) on live screens and records a [TraceCapture] for
 * each.
 *
 * **Initial state.** [TextProbe] flips the emptiness of every text field, which runs the app's
 * field listeners. It therefore runs on a screen of its own: the runner builds one with the
 * factory, captures it with [TextProbe.capture] as [TraceCapture.initial], and closes it. The steps
 * run on a second, fresh screen from the same factory, whose initial side effects and state-probe
 * facts are recorded before step 0. The factory must build the same screen each time.
 *
 * **Steps.** For each [UiAction]: [ActionExecutor.execute] resolves the target and runs the action
 * (real touches, docs/touch_dispatch.md), then the screen is settled with a bounded idle, captured
 * ([StepCapture.settled], state A only, so that no probe input reaches the app's listeners), and
 * its side effects and state-probe facts are recorded.
 *
 * **Clock and settling.** Every step moves the clock only through [TraceClock]: gestures and holds
 * through `advance`, and settling through [ScreenSettle.settleBounded] with frames of [FRAME_MS]. A
 * frame is pending when the caller's `framePending` says so (the `Choreographer` under Robolectric)
 * or when a running Compose [Recomposer] has pending work, which includes animations waiting for a
 * frame. An endless animation therefore leaves the screen unsettled after a bounded number of
 * frames and the step is unverified ([STEP_DID_NOT_SETTLE]); the run never hangs. Each settle (of
 * the initial screen, of each probe state, and after each step) calls the caller's `awaitIdle`
 * before every idle of the looper, which waits for work the app runs off the main thread: a pass of
 * the settle idles twice, so work that a task of the first idle starts off the main thread is
 * awaited before the second, and its result changes the screen within the pass. `awaitIdle` also
 * runs before each frame while a finger is held down, since the app's work goes on during a long
 * press or a gesture ([ActionExecutor.execute]). Every advance and idle of a settle and of a step
 * also moves the window focus with [WindowFocus], so a window that appears or goes away takes or
 * gives back the focus as on a device.
 *
 * **Screenshots.** With a [ScreenshotSink], the runner takes a screenshot ([Screenshots.render]) of
 * the screen on which the steps run once it settled, before step 0, and of every step right after
 * its settled capture, and records the path the sink returns ([TraceCapture.initialScreenshot],
 * [StepCapture.screenshot]). A screen that did not settle gets none. The screenshot of a step that
 * the gesture fallback replaced is the one of the replacement.
 *
 * **Frames.** With [CaptureExtras.frames], each step whose screen moves after its action records
 * frames ([StepCapture.frames], docs/regression_motion.md): right after the action is dispatched,
 * the runner moves the clock frame by frame as the settle does, drawing the windows that ask for a
 * draw, and captures the screen (and its screenshot, with a sink) at the first frame at or after
 * each [FrameSampling.intervalMs], until nothing is pending or [FrameSampling.max] frames are
 * taken; then the step settles as usual. A step that leaves nothing pending right after its action
 * records no frame, and the frames at the end that already show the settled screen are dropped (
 * [movingPart]): only the motion is kept. The screen on which the steps run is sampled the same way
 * from its launch until it first settles ([TraceCapture.initialFrames]): an entry transition. The
 * steps that the gesture fallback replays or replaces record no frames while they settle (a
 * replacing swipe or drag still records the frames of its gesture). With
 * [FrameSampling.infiniteAnimations] and [TraceClock.runInfiniteAnimations], infinite Compose
 * animations run from the launch of that screen and from each step's action until the screen
 * settles, and the settle stops them (as a Compose test rule does), so that it ends: the frames
 * show such an animation up to [FrameSampling.max], and the settled screen shows it where it
 * stopped.
 *
 * **Gesture frames.** With [CaptureExtras.frames], a swipe or drag also records frames while the
 * finger moves ([StepCapture.gestureFrames]): after each moving `ACTION_MOVE`, at each interval of
 * the clock since `ACTION_DOWN`, the screen is laid out without moving the clock (as for the held
 * capture) and captured.
 *
 * **When a step stops the trace.** The rest of the trace is not run after a step during which the
 * app threw ([StepCapture.exception]): an app that crashed takes no more input on a device. The
 * remaining steps are recorded as [TargetResolution.NOT_RUN]. A step whose target is not resolved,
 * or that was not run as on a device ([StepCapture.unverifiedReason]), does not stop the trace: the
 * later steps run and are compared (`TraceDiff`), and the step itself is unverified. A scroll that
 * does not apply to the screen ([TargetResolution.NOT_APPLICABLE]: its content is shown and does
 * not scroll) sends nothing; the screen as it is becomes its settled screen, and the trace goes on.
 *
 * **App exceptions.** While a trace runs, [AppExceptions] records the exceptions that the app hands
 * to an uncaught exception handler instead of throwing them to the runner: those of the measure,
 * layout, or draw of a Compose root, of a coroutine of a composition (with the rule's effect
 * context), and of other threads. Each belongs to the step that ran when it was recorded, as one
 * that the step threw ([StepCapture.exception]). One thrown or recorded before step 0, while a
 * screen was built by the factory, probed by [TextProbe], or first settled, is the trace's
 * [TraceCapture.openingException]: no step runs (each is [TargetResolution.NOT_RUN]), and the
 * initial capture is the probe screen as it could be captured, or empty. An exception while a
 * screen closes (its activity's pause, stop, or saved state) still fails the run, as before. Only
 * an exception of a call that hands control to the app ([AppExceptions.app]: input dispatch, the
 * clock, settling and drawing, the factory, the text probe's text changes) is the app's; an
 * exception of the verifier's own code (resolving a target, building a gesture, capturing a screen)
 * is never recorded as the app's and fails the run.
 */
object TraceRunner {

  /** The clock step of one frame while settling, in milliseconds. */
  const val FRAME_MS = 16L

  /**
   * The passes of one settle; each runs at most two idles of [ScreenSettle.MAX_IDLE_FRAMES] frames,
   * so a step settles within 600 frames (9.6 s of the clock) or is unverified.
   */
  const val SETTLE_PASSES = 5

  /**
   * Note recorded as [StepCapture.heldNote] when [ScreenSettle.settleHeld] does not converge during
   * a swipe or drag. The held screen is then not captured; held screens are report-only, so the
   * step is decided by its settled screen and facts as usual, and the note is report-only too.
   */
  const val HELD_DID_NOT_SETTLE = "the screen did not settle during the held gesture"

  /**
   * Reason recorded when the screen does not settle after the action, for example on an endless
   * animation.
   */
  const val STEP_DID_NOT_SETTLE = "the screen did not settle after the action"

  /**
   * Runs one named trace: probes the initial screen on one screen from [scenarioFactory] and runs
   * [actions] on another.
   *
   * @param clock the clock that touches, gestures, and settling move; see [TraceClock].
   * @param framePending whether a frame of a View is requested and has not run, for example
   *   `ShadowChoreographer.getNextVsyncTimeNanos() > 0` with a paused `ShadowChoreographer` under
   *   Robolectric (see [ScreenSettle.settleBounded]); Compose frames are detected by the runner.
   * @param settleHeld settles the screen while a pointer is held down, without moving the clock.
   * @param excluded the View classes not to verify in every capture of the trace, as in
   *   [ScreenCapture.capture]: by default [Exclusions.DEFAULT_CLASSES] (`WebView`, Play services
   *   `MapView`, `SurfaceView`, `TextureView`, CameraX `PreviewView`, Play services `AdView` and
   *   `BaseAdView`, and their subclasses), which draw nothing the capture can read. A listed View
   *   is recorded as an excluded region, honored by the diff only where both screens declare one,
   *   and always listed in the report. Pass the same list for both screens; see [Exclusions].
   * @param strict ignore every declared exclusion in every capture of the trace, as in
   *   [ScreenCapture.capture].
   * @param imageCandidates the drawables that images are named after in the initial capture, as in
   *   [ScreenCapture.capture]; for reports only.
   * @param awaitIdle runs before every idle of the looper while the screen settles, and before each
   *   frame while a finger is held down (a long click's hold, a swipe or drag; see
   *   [ActionExecutor.execute]): waits until the app's background work is done, for example its
   *   executors drained, so that its results reach the main thread. It must not move the clock.
   * @param screenshots where the screenshots of the trace go, or `null` to take none.
   */
  fun run(
    name: String,
    actions: List<UiAction>,
    adapters: List<ViewCaptureAdapter> = MaterialAdapters.ALL,
    clock: TraceClock,
    framePending: () -> Boolean,
    settleHeld: (View) -> Boolean = { ScreenSettle.settleHeld(it, clock.idleAtCurrentTime) },
    excluded: List<ExcludedClass> = Exclusions.DEFAULT_CLASSES,
    strict: Boolean = false,
    extras: CaptureExtras = CaptureExtras.NONE,
    imageCandidates: List<Int> = emptyList(),
    awaitIdle: () -> Unit = {},
    gestureFallback: GestureFallback? = null,
    screenshots: ScreenshotSink? = null,
    scenarioFactory: () -> TraceScenario,
  ): TraceCapture {
    val exceptions = AppExceptions.open()
    try {
      // The calls that hand control to the app (AppExceptions): the clock, the wait for its
      // background work, the held settle, and the factory.
      val appClock = appClock(clock)
      try {
        return runInScope(
          name,
          actions,
          adapters,
          appClock,
          framePending,
          { root -> AppExceptions.app { settleHeld(root) } },
          excluded,
          strict,
          extras,
          imageCandidates,
          { AppExceptions.app(awaitIdle) },
          gestureFallback,
          screenshots,
          { AppExceptions.app(scenarioFactory) },
          exceptions,
        )
      } finally {
        clock.lastTouchEndMs = appClock.lastTouchEndMs
      }
    } catch (e: AppExceptions.AppException) {
      // An exception of the app where the runner does not record one (a screen of the gesture
      // fallback): it fails the run as the app threw it.
      throw e.thrown
    } finally {
      exceptions.close()
    }
  }

  /**
   * [clock] with its advance, idle, and window focus delivery run in [AppExceptions.app]: each runs
   * the app's tasks, frames, and focus listeners.
   */
  private fun appClock(clock: TraceClock): TraceClock {
    val deliver = clock.deliverWindowFocus
    return TraceClock(
        advance = { ms -> AppExceptions.app { clock.advance(ms) } },
        idleAtCurrentTime = { AppExceptions.app(clock.idleAtCurrentTime) },
        drivesComposeTimers = clock.drivesComposeTimers,
        deliverWindowFocus =
          if (deliver == null) null
          else { window, focused -> AppExceptions.app { deliver(window, focused) } },
        runInfiniteAnimations = clock.runInfiniteAnimations,
      )
      .also { it.lastTouchEndMs = clock.lastTouchEndMs }
  }

  private class ProbeResult(val initial: CaptureResult?, val openingFailure: Throwable?)

  private class ActiveTraceState(
    var scenario: TraceScenario,
    var root: View,
    var traceStartMs: Long,
  )

  private fun probeOpeningScreen(
    adapters: List<ViewCaptureAdapter>,
    excluded: List<ExcludedClass>,
    strict: Boolean,
    extras: CaptureExtras,
    imageCandidates: List<Int>,
    settle: (View) -> Boolean,
    scenarioFactory: () -> TraceScenario,
    exceptions: AppExceptions.Scope,
  ): ProbeResult {
    // An exception of the app while a screen is built, probed, or first settles is the trace's
    // opening exception, and no step runs. Only an exception of a call that hands control to the
    // app (AppExceptions.AppException) is the app's; any other one fails the run.
    var opening: Throwable? = null
    var probed: CaptureResult? = null
    val probeScenario =
      try {
        scenarioFactory()
      } catch (e: AppExceptions.AppException) {
        opening = e.thrown
        null
      }
    if (probeScenario != null) {
      try {
        probed =
          try {
            TextProbe.capture(
              probeScenario.root,
              adapters,
              imageCandidates,
              excluded = excluded,
              migratedRoots = probeScenario.migratedRoots,
              strict = strict,
              extras = extras,
            ) {
              settle(probeScenario.root)
            }
          } catch (e: AppExceptions.AppException) {
            opening = e.thrown
            null
          }
        if (probed == null) probed = screenAsItIs(probeScenario, adapters, excluded, strict, extras)
        // Always drained, so that nothing recorded here is thrown later as the verifier's.
        opening = withRecorded(opening, exceptions)
      } finally {
        probeScenario.close()
      }
      // An exception while a screen closes fails the capture, as it did before the runner
      // recorded the app's exceptions.
      exceptions.throwRecorded()
    }
    return ProbeResult(probed, opening)
  }

  private fun runInScope(
    name: String,
    actions: List<UiAction>,
    adapters: List<ViewCaptureAdapter>,
    clock: TraceClock,
    framePending: () -> Boolean,
    settleHeld: (View) -> Boolean,
    excluded: List<ExcludedClass>,
    strict: Boolean,
    extras: CaptureExtras,
    imageCandidates: List<Int>,
    awaitIdle: () -> Unit,
    gestureFallback: GestureFallback?,
    screenshots: ScreenshotSink?,
    scenarioFactory: () -> TraceScenario,
    exceptions: AppExceptions.Scope,
  ): TraceCapture {
    // When motion frame sampling opts into infinite Compose animations or a fixed settle duration
    // is requested, control `runInfiniteAnimations` symmetrically before opening and settling so
    // caller clock state (`mainClock.autoAdvance`) never skews `before` vs `after`.
    val runInfinite =
      if (extras.frames?.infiniteAnimations == true || extras.settleDurationMs != null) {
        clock.runInfiniteAnimations
      } else null
    val setInfiniteAnimationsRunning: (Boolean) -> Unit = { running ->
      runInfinite?.invoke(running)
    }
    val settle = { root: View ->
      val focusedClock = WindowFocus.following(clock, root)
      val fixedDuration = extras.settleDurationMs
      if (fixedDuration != null) {
        setInfiniteAnimationsRunning(true)
        AppExceptions.app {
          ScreenSettle.settleForDuration(
            root = root,
            idleAtCurrentTime = {
              awaitIdle()
              focusedClock.idleAtCurrentTime()
            },
            advanceFrame = { focusedClock.advance(FRAME_MS) },
            durationMs = fixedDuration,
          )
        }
      } else {
        setInfiniteAnimationsRunning(false)
        AppExceptions.app { settleBounded(root, focusedClock, framePending, awaitIdle) }
      }
    }
    setInfiniteAnimationsRunning(extras.settleDurationMs != null)
    val probedOpening =
      probeOpeningScreen(
        adapters,
        excluded,
        strict,
        extras,
        imageCandidates,
        settle,
        scenarioFactory,
        exceptions,
      )
    if (probedOpening.openingFailure != null) {
      return notOpened(name, actions, probedOpening.initial, probedOpening.openingFailure)
    }
    val initial =
      checkNotNull(probedOpening.initial) { "The opening screen of trace $name was not captured" }

    setInfiniteAnimationsRunning(true)
    val firstScenario =
      try {
        scenarioFactory()
      } catch (e: AppExceptions.AppException) {
        setInfiniteAnimationsRunning(false)
        return notOpened(name, actions, initial, e.thrown)
      }
    val state = ActiveTraceState(firstScenario, firstScenario.root, 0L)
    var failure: Throwable? = null
    try {
      val sampling = extras.frames
      fun frameCapture(step: Int?): ((Int, View) -> Pair<CaptureResult, String?>)? =
        if (sampling == null) null
        else
          { frame: Int, at: View ->
            val capture =
              captureStateA(at, adapters, excluded, state.scenario.migratedRoots(), strict, extras)
            val path =
              if (screenshots == null) null
              else
                shoot(at)?.let { image ->
                  try {
                    screenshots.write(name, step, Screenshots.settleFrame(frame), image)
                  } finally {
                    image.recycle()
                  }
                }
            Pair(capture, path)
          }
      // The frames of step [step] (null: the opening screen), with their screenshots under [name].
      fun sampler(step: Int?): ((View) -> List<FrameCapture>)? {
        val capture = frameCapture(step) ?: return null
        val s = sampling ?: return null
        return { r: View ->
          // With the window focus followed, as the settle and the action have it, so that a
          // window that opens or closes gets its focus change while its frames are sampled.
          sampleFrames(r, s, WindowFocus.following(clock, r), framePending, awaitIdle, capture)
        }
      }
      var initialFrames: List<FrameCapture> = emptyList()
      var initialSideEffects: List<Fact> = emptyList()
      var initialStateProbes: List<Fact> = emptyList()
      var initialShot: Bitmap? = null
      val firstInterrupt = actions.firstOrNull() as? UiAction.Interrupt
      val openingThrew =
        try {
          val openingFrames: List<FrameCapture>
          val initialSettled: Boolean
          if (firstInterrupt != null) {
            val (sampled, converged) =
              advanceForInterrupt(
                state.root,
                firstInterrupt.afterMs,
                sampling,
                WindowFocus.following(clock, state.root),
                awaitIdle,
                settleHeld,
                frameCapture(null),
              )
            openingFrames = sampled
            initialSettled = converged
            initialFrames = openingFrames
          } else {
            openingFrames = sampler(null)?.invoke(state.root).orEmpty()
            initialSettled = settle(state.root)
            initialFrames =
              if (initialSettled && openingFrames.isNotEmpty()) {
                movingPart(
                  openingFrames,
                  captureStateA(
                    state.root,
                    adapters,
                    excluded,
                    state.scenario.migratedRoots(),
                    strict,
                    extras,
                  ),
                )
              } else openingFrames
          }
          discard(screenshots, openingFrames.drop(initialFrames.size))
          state.traceStartMs = SystemClock.uptimeMillis()
          clock.lastTouchEndMs = state.traceStartMs - ViewConfiguration.getDoubleTapTimeout()
          initialSideEffects = SideEffectCollector.collect(state.scenario.sideEffectSource)
          initialStateProbes = state.scenario.stateProbe()
          initialShot = if (screenshots != null && initialSettled) shoot(state.root) else null
          null
        } catch (e: AppExceptions.AppException) {
          e.thrown
        }
      val openingFailed = withRecorded(openingThrew, exceptions)
      if (openingFailed != null) {
        initialShot?.recycle()
        return notOpened(name, actions, initial, openingFailed)
      }
      val initialScreenshot = initialShot?.let {
        write(checkNotNull(screenshots) { "A screenshot without a sink" }, name, null, it)
      }
      val stepPeriodMs = sampling?.effectiveStepPeriodMs(extras.comparison) ?: 0L
      val steps = ArrayList<StepCapture>(actions.size)
      var stopped = false
      for ((index, action) in actions.withIndex()) {
        if (stopped) {
          steps.add(StepCapture(action = action, resolution = TargetResolution.NOT_RUN))
          continue
        }
        if (index > 0 && stepPeriodMs > 0L && action !is UiAction.Interrupt) {
          val alignError =
            try {
              alignStepStart(
                state.traceStartMs,
                stepPeriodMs,
                clock,
                state.root,
                settleHeld,
                pauseInfiniteAnimations = extras.settleDurationMs == null,
              ) {
                setInfiniteAnimationsRunning(it)
              }
              null
            } catch (e: AppExceptions.AppException) {
              e.thrown
            }
          if (alignError != null) {
            steps.add(
              StepCapture(
                action = action,
                resolution = TargetResolution.NOT_RUN,
                exception = AppExceptions.describe(alignError),
              )
            )
            stopped = true
            continue
          }
        }
        val nextInterrupt = actions.getOrNull(index + 1) as? UiAction.Interrupt
        val first =
          runStep(
            state.root,
            action,
            adapters,
            clock,
            settleHeld,
            settle,
            state.scenario,
            excluded,
            strict,
            extras,
            state.traceStartMs,
            shoot = screenshots != null,
            sample = sampler(index),
            beforeAction = { setInfiniteAnimationsRunning(true) },
            awaitIdle = awaitIdle,
            exceptions = exceptions,
            interruptAfterMs = nextInterrupt?.afterMs,
            sampling = sampling,
            captureFrame = frameCapture(index),
          )
        val before = if (index == 0) initial else steps[index - 1].settled
        val hasInterruptInPrefix =
          actions.subList(0, minOf(index + 2, actions.size)).any { it is UiAction.Interrupt }
        val ran =
          if (hasInterruptInPrefix) {
            first
          } else {
            tryGestureFallback(
              first,
              index,
              action,
              actions,
              steps,
              before,
              state,
              adapters,
              clock,
              settleHeld,
              settle,
              setInfiniteAnimationsRunning,
              excluded,
              strict,
              extras,
              gestureFallback,
              screenshots,
              awaitIdle,
              scenarioFactory,
              exceptions,
            )
          }
        val step = recordStepScreenshots(ran, name, index, screenshots)
        steps.add(step)
        stopped = step.exception != null
      }
      return TraceCapture(
        name = name,
        initial = initial,
        initialSideEffects = initialSideEffects,
        initialStateProbes = initialStateProbes,
        steps = steps,
        initialScreenshot = initialScreenshot,
        initialFrames = initialFrames,
      )
    } catch (e: Throwable) {
      failure = e
      throw e
    } finally {
      state.scenario.close()
      setInfiniteAnimationsRunning(false)
      // An exception recorded while the screen closed fails the run, unless one is already on its
      // way out, which it would hide: it is then added to that one.
      val recorded = exceptions.take()
      val inFlight = failure
      if (recorded != null) {
        if (inFlight == null) throw recorded
        if (recorded !== inFlight) inFlight.addSuppressed(recorded)
      }
    }
  }

  private fun tryGestureFallback(
    first: StepRun,
    index: Int,
    action: UiAction,
    actions: List<UiAction>,
    steps: List<StepCapture>,
    before: CaptureResult?,
    state: ActiveTraceState,
    adapters: List<ViewCaptureAdapter>,
    clock: TraceClock,
    settleHeld: (View) -> Boolean,
    settle: (View) -> Boolean,
    setInfiniteAnimationsRunning: (Boolean) -> Unit,
    excluded: List<ExcludedClass>,
    strict: Boolean,
    extras: CaptureExtras,
    fallback: GestureFallback?,
    screenshots: ScreenshotSink?,
    awaitIdle: () -> Unit,
    scenarioFactory: () -> TraceScenario,
    exceptions: AppExceptions.Scope,
  ): StepRun {
    if (
      fallback == null ||
        before == null ||
        first.step.exception != null ||
        !first.step.targetResolved ||
        fallback.responded(action, before, first.step)
    ) {
      return first
    }
    val loopStartMs = SystemClock.uptimeMillis()
    val lastTouchBefore = clock.lastTouchEndMs
    var retryStartMs = state.traceStartMs
    val run = { sc: TraceScenario, a: UiAction, shootIt: Boolean ->
      runStep(
        sc.root,
        a,
        adapters,
        clock,
        settleHeld,
        settle,
        sc,
        excluded,
        strict,
        extras,
        retryStartMs,
        shootIt,
        awaitIdle = awaitIdle,
        exceptions = exceptions,
      )
    }
    for (alternative in fallback.alternatives(action, before).take(MAX_FALLBACKS)) {
      val retry = scenarioFactory()
      var adopted = false
      try {
        var replayed = settle(retry.root)
        retryStartMs = SystemClock.uptimeMillis()
        clock.lastTouchEndMs = retryStartMs - ViewConfiguration.getDoubleTapTimeout()
        for (k in 0 until index) {
          val stepPeriodMs = extras.frames?.effectiveStepPeriodMs(extras.comparison) ?: 0L
          if (k > 0 && stepPeriodMs > 0L) {
            alignStepStart(
              retryStartMs,
              stepPeriodMs,
              clock,
              retry.root,
              settleHeld,
              pauseInfiniteAnimations = extras.settleDurationMs == null,
            ) {
              setInfiniteAnimationsRunning(it)
            }
          }
          val replay = steps[k].anchorFallback ?: actions[k]
          val prefix = run(retry, replay, false).also { it.recycle() }.step
          if (prefix.exception != null || !prefix.ranAsWritten) replayed = false
        }
        val unusedPrefixEffects = SideEffectCollector.collect(retry.sideEffectSource)
        val stepPeriodMs = extras.frames?.effectiveStepPeriodMs(extras.comparison) ?: 0L
        if (index > 0 && stepPeriodMs > 0L && action !is UiAction.Interrupt) {
          alignStepStart(
            retryStartMs,
            stepPeriodMs,
            clock,
            retry.root,
            settleHeld,
            pauseInfiniteAnimations = extras.settleDurationMs == null,
          ) {
            setInfiniteAnimationsRunning(it)
          }
        }
        val triedRun = if (replayed) run(retry, alternative, screenshots != null) else null
        val tried = triedRun?.step
        if (
          tried != null && tried.exception == null && fallback.responded(alternative, before, tried)
        ) {
          adopted = true
          state.scenario.close()
          state.scenario = retry
          state.root = retry.root
          exceptions.throwRecorded()
          state.traceStartMs = retryStartMs
          discard(screenshots, first.step.frames + first.dropped)
          first.recycle()
          val adoptedRun = checkNotNull(triedRun) { "An adopted retry has a run" }
          return StepRun(
            tried.copy(action = action, anchorFallback = alternative),
            adoptedRun.shot,
            adoptedRun.gestureShots,
            adoptedRun.dropped,
          )
        }
        triedRun?.recycle()
      } finally {
        if (!adopted) retry.close()
      }
      exceptions.throwRecorded()
    }
    state.traceStartMs += SystemClock.uptimeMillis() - loopStartMs
    clock.lastTouchEndMs = lastTouchBefore
    return first
  }

  private fun recordStepScreenshots(
    ran: StepRun,
    name: String,
    index: Int,
    screenshots: ScreenshotSink?,
  ): StepCapture {
    discard(screenshots, ran.dropped)
    var step = ran.step
    val taken = ran.shot
    if (screenshots != null && taken != null) {
      step = step.copy(screenshot = write(screenshots, name, index, taken))
    }
    if (screenshots != null && ran.gestureShots.isNotEmpty()) {
      val named = ArrayList<FrameCapture>(step.gestureFrames.size)
      for ((k, frame) in step.gestureFrames.withIndex()) {
        val image = ran.gestureShots.getOrNull(k)
        if (image == null) {
          named.add(frame)
          continue
        }
        val path =
          try {
            screenshots.write(name, index, Screenshots.gestureFrame(k), image)
          } finally {
            image.recycle()
          }
        named.add(frame.copy(screenshot = path))
      }
      step = step.copy(gestureFrames = named)
    } else {
      for (image in ran.gestureShots) image?.recycle()
    }
    return step
  }

  /**
   * Milliseconds to advance from [elapsedMs] (since trace start) to reach the next strict multiple
   * of [periodMs] (always in `1..periodMs`). Advancing uniformly at every multiple prevents a step
   * that took 0 ms (landing on `k * periodMs`) from splitting from one that took 16 ms (landing on
   * `(k + 1) * periodMs`).
   */
  internal fun stepAlignmentGap(elapsedMs: Long, periodMs: Long): Long {
    require(periodMs > 0L) { "periodMs must be positive: $periodMs" }
    val elapsed = elapsedMs.coerceAtLeast(0L)
    return periodMs - (elapsed % periodMs)
  }

  /**
   * Advances [clock] to the next multiple of [periodMs] after [traceStartMs] so that each step
   * starts at the same virtual time on both sides even when an earlier step settled sooner.
   */
  private fun alignStepStart(
    traceStartMs: Long,
    periodMs: Long,
    clock: TraceClock,
    root: View,
    settleHeld: (View) -> Boolean,
    pauseInfiniteAnimations: Boolean,
    setInfiniteAnimationsRunning: (Boolean) -> Unit,
  ) {
    val gap = stepAlignmentGap(SystemClock.uptimeMillis() - traceStartMs, periodMs)
    if (gap > 0L) {
      if (pauseInfiniteAnimations) setInfiniteAnimationsRunning(false)
      val focusedClock = WindowFocus.following(clock, root)
      AppExceptions.app { focusedClock.advance(gap) }
      settleHeld(root)
    }
  }

  /**
   * The capture of a trace whose screen did not open: the app threw [e] while a screen was built,
   * probed, or first settled. Every step is [TargetResolution.NOT_RUN]: an app that crashed takes
   * no more input. [initial] is what could be captured of the screen, or an empty capture.
   */
  private fun notOpened(
    name: String,
    actions: List<UiAction>,
    initial: CaptureResult?,
    e: Throwable,
  ): TraceCapture =
    TraceCapture(
      name = name,
      initial = initial ?: emptyCapture(),
      steps = actions.map { StepCapture(action = it, resolution = TargetResolution.NOT_RUN) },
      openingException = AppExceptions.describe(e),
    )

  /**
   * The screen of [scenario] as it is, captured without settling it, after the app threw while it
   * opened; `null` when it cannot be captured either.
   */
  private fun screenAsItIs(
    scenario: TraceScenario,
    adapters: List<ViewCaptureAdapter>,
    excluded: List<ExcludedClass>,
    strict: Boolean,
    extras: CaptureExtras,
  ): CaptureResult? =
    try {
      captureStateA(scenario.root, adapters, excluded, scenario.migratedRoots(), strict, extras)
    } catch (e: Exception) {
      null
    }

  /**
   * [thrown], or else what [exceptions] recorded meanwhile; the scope is drained either way, and a
   * recorded exception besides [thrown] is added to it as suppressed.
   */
  private fun withRecorded(thrown: Throwable?, exceptions: AppExceptions.Scope): Throwable? {
    val recorded = exceptions.take() ?: return thrown
    if (thrown == null) return recorded
    if (recorded !== thrown) thrown.addSuppressed(recorded)
    return thrown
  }

  /** A capture with no content, of the conditions of the system resources. */
  private fun emptyCapture(): CaptureResult {
    val resources = Resources.getSystem()
    return CaptureResult(
      density = resources.displayMetrics.density,
      conditions = ViewCapture.conditions(resources.configuration),
      aspects = emptyList(),
    )
  }

  /**
   * At most this many other anchors are tried when a gesture gets no response ([GestureFallback]).
   */
  const val MAX_FALLBACKS = 4

  /**
   * Runs each trace of [traces] with [run], except those whose actions are a prefix of another
   * trace ([TracePrefixCheck.pruneDuplicatePrefixes]), which are listed in [TraceSuiteRun.pruned].
   *
   * @param excluded as in [run]: by default [Exclusions.DEFAULT_CLASSES].
   * @param strict as in [run].
   * @param awaitIdle as in [run].
   * @param screenshots as in [run].
   */
  fun runSuite(
    traces: List<Pair<String, List<UiAction>>>,
    adapters: List<ViewCaptureAdapter> = MaterialAdapters.ALL,
    clock: TraceClock,
    framePending: () -> Boolean,
    settleHeld: (View) -> Boolean = { ScreenSettle.settleHeld(it, clock.idleAtCurrentTime) },
    excluded: List<ExcludedClass> = Exclusions.DEFAULT_CLASSES,
    strict: Boolean = false,
    extras: CaptureExtras = CaptureExtras.NONE,
    awaitIdle: () -> Unit = {},
    screenshots: ScreenshotSink? = null,
    scenarioFactory: () -> TraceScenario,
  ): TraceSuiteRun {
    val keptActions = TracePrefixCheck.pruneDuplicatePrefixes(traces.map { it.second })
    val kept = HashSet<Int>()
    for (actions in keptActions) {
      for ((index, trace) in traces.withIndex()) {
        if (index !in kept && trace.second == actions) {
          kept.add(index)
          break
        }
      }
    }
    val captures = ArrayList<TraceCapture>(kept.size)
    val pruned = ArrayList<String>()
    for ((index, trace) in traces.withIndex()) {
      if (index !in kept) {
        pruned.add(trace.first)
        continue
      }
      captures.add(
        run(
          trace.first,
          trace.second,
          adapters,
          clock,
          framePending,
          settleHeld,
          excluded,
          strict,
          extras = extras,
          awaitIdle = awaitIdle,
          screenshots = screenshots,
          scenarioFactory = scenarioFactory,
        )
      )
    }
    return TraceSuiteRun(captures, pruned)
  }

  private fun runStep(
    root: View,
    action: UiAction,
    adapters: List<ViewCaptureAdapter>,
    clock: TraceClock,
    settleHeld: (View) -> Boolean,
    settle: (View) -> Boolean,
    scenario: TraceScenario,
    excluded: List<ExcludedClass>,
    strict: Boolean,
    extras: CaptureExtras = CaptureExtras.NONE,
    traceStartMs: Long = 0L,
    shoot: Boolean = false,
    sample: ((View) -> List<FrameCapture>)? = null,
    beforeAction: () -> Unit = {},
    awaitIdle: () -> Unit = {},
    exceptions: AppExceptions.Scope,
    interruptAfterMs: Long? = null,
    sampling: FrameSampling? = null,
    captureFrame: ((Int, View) -> Pair<CaptureResult, String?>)? = null,
  ): StepRun {
    var result: ActionExecutionResult? = null
    var settled = false
    var exception: String? = null
    val startMs = SystemClock.uptimeMillis() - traceStartMs
    var settledMs: Long? = null
    var frames: List<FrameCapture> = emptyList()
    try {
      beforeAction()
      // The gesture frames are drawn only when this run keeps screenshots (not for a replayed
      // prefix of the gesture fallback).
      val stepExtras = if (extras.screenshots == shoot) extras else extras.copy(screenshots = shoot)
      result =
        ActionExecutor.execute(
          root,
          action,
          clock,
          adapters,
          settleHeld,
          excluded,
          strict,
          stepExtras,
          awaitIdle,
        )
      if (interruptAfterMs != null) {
        if (result.targetResolved || result.resolution == TargetResolution.NOT_APPLICABLE) {
          val (sampled, converged) =
            advanceForInterrupt(
              root,
              interruptAfterMs,
              sampling,
              WindowFocus.following(clock, root),
              awaitIdle,
              settleHeld,
              captureFrame,
            )
          frames = sampled
          settled = converged
        }
      } else {
        if (result.targetResolved && sample != null) frames = sample(root)
        // A step that does not apply sent nothing; the screen as it is is its settled screen.
        if (result.targetResolved || result.resolution == TargetResolution.NOT_APPLICABLE) {
          settled = settle(root)
        }
      }
      settledMs = SystemClock.uptimeMillis() - traceStartMs
    } catch (e: AppExceptions.AppException) {
      // An exception of the app during the touch, a posted task, or a recomposition. Any other
      // exception is the verifier's own (resolving the target, building the gesture, capturing a
      // held screen) and fails the run (AppExceptions).
      exception = AppExceptions.describe(e.thrown)
    }
    // One that a Compose root, a coroutine, or another thread handed to its handler meanwhile;
    // drained even when the step threw, so that it is not thrown later as the verifier's.
    val recorded = exceptions.take()
    if (exception == null) exception = recorded?.let(AppExceptions::describe)
    val sideEffects = SideEffectCollector.collect(scenario.sideEffectSource)
    val stateProbes = scenario.stateProbe()
    val ran =
      result != null &&
        (result.targetResolved || result.resolution == TargetResolution.NOT_APPLICABLE)
    val notRun = { thrown: String? ->
      StepRun(
        StepCapture(
          action = action,
          resolution = result?.resolution ?: TargetResolution.RESOLVED,
          delivery = result?.delivery,
          linkIsLink = result?.linkIsLink,
          exception = thrown,
          sideEffects = sideEffects,
          stateProbes = stateProbes,
          startMs = startMs,
        )
      )
    }
    if (result == null || !ran || exception != null) {
      for (frame in result?.gestureFrames.orEmpty()) frame.image?.recycle()
      return notRun(exception)
    }
    val unverifiedReason =
      when {
        result.unverifiedReason != null -> result.unverifiedReason
        !settled -> STEP_DID_NOT_SETTLE
        else -> null
      }
    val settledCapture =
      if (settled) captureStateA(root, adapters, excluded, scenario.migratedRoots(), strict, extras)
      else null
    // After the settled capture of the same moment, with nothing run in between (Screenshots).
    val shot = if (shoot && settledCapture != null) shoot(root) else null
    // The settled capture and the screenshot draw the screen, which may run the app's code too.
    val late = exceptions.take()
    if (late != null) {
      shot?.recycle()
      for (frame in result.gestureFrames) frame.image?.recycle()
      return notRun(AppExceptions.describe(late))
    }
    val moving =
      when {
        settledCapture == null -> frames
        interruptAfterMs != null ->
          if (frames.any { it.capture.state != settledCapture.state }) frames else emptyList()
        else -> movingPart(frames, settledCapture)
      }
    val effectiveAction = if (action is UiAction.Interrupt) action.action else action
    val observeIme = extras.imeVisibility ?: (Build.FINGERPRINT != "robolectric")
    val imeVisible =
      if (
        observeIme &&
          settled &&
          result.targetResolved &&
          result.targetEditable &&
          (effectiveAction is UiAction.Click || effectiveAction is UiAction.SetText)
      ) {
        readImeVisible(root)
      } else {
        null
      }
    val step =
      StepCapture(
        action = action,
        resolution = result.resolution,
        delivery = result.delivery,
        linkIsLink = result.linkIsLink,
        held = result.held,
        heldNote = if (result.holdSettled) null else HELD_DID_NOT_SETTLE,
        settled = settledCapture,
        sideEffects = sideEffects,
        stateProbes = stateProbes,
        unverifiedReason = unverifiedReason,
        startMs = startMs,
        settledMs = if (settled) settledMs else null,
        frames = moving,
        gestureFrames = result.gestureFrames.map { FrameCapture(it.offsetMs, it.capture) },
        imeVisible = imeVisible,
      )
    return StepRun(step, shot, result.gestureFrames.map { it.image }, frames.drop(moving.size))
  }

  /**
   * [frames] without the frames at the end that already show the [settled] screen: the screen had
   * stopped moving, and only something that draws nothing new kept a frame pending (the ripple of a
   * click, the blink of a text cursor). Such frames depend on when the step started relative to
   * those timers, not on the motion, so they are not kept. A step whose frames all show the settled
   * screen moved nothing and keeps none, and neither does one left with a single frame: its screen
   * changed at once, with no motion between two frames.
   */
  private fun movingPart(frames: List<FrameCapture>, settled: CaptureResult): List<FrameCapture> {
    var end = frames.size
    while (end > 0 && frames[end - 1].capture.state == settled.state) end--
    if (end < 2) return emptyList()
    return if (end == frames.size) frames else frames.subList(0, end).toList()
  }

  /**
   * A step as [runStep] ran it, its screenshot when one was asked for and taken, and the
   * screenshots of its gesture frames, in order.
   */
  private class StepRun(
    val step: StepCapture,
    val shot: Bitmap? = null,
    val gestureShots: List<Bitmap?> = emptyList(),
    /** The sampled frames that the step does not keep, whose screenshots were already written. */
    val dropped: List<FrameCapture> = emptyList(),
  ) {
    fun recycle() {
      shot?.recycle()
      for (image in gestureShots) image?.recycle()
    }
  }

  /**
   * Asks [sink] to remove the screenshots of [frames], which a capture does not keep: a frame that
   * no trace file names would be a stray file of the capture directory.
   */
  private fun discard(sink: ScreenshotSink?, frames: List<FrameCapture>) {
    if (sink == null) return
    for (frame in frames) frame.screenshot?.let(sink::discard)
  }

  /** The screenshot of the settled screen of [root], or `null` when it has no window to draw. */
  private fun shoot(root: View): Bitmap? = Screenshots.render(root)

  /** Hands [image] to [sink], recycles it, and returns the path the sink gave. */
  private fun write(sink: ScreenshotSink, trace: String, step: Int?, image: Bitmap): String =
    try {
      sink.write(trace, step, null, image)
    } finally {
      image.recycle()
    }

  /**
   * Advances [clock] for exactly [afterMs] milliseconds in frame steps (clamping the final step so
   * the clock lands on `start + afterMs` without overshooting), optionally sampling frames at
   * [sampling]'s interval along the way, then flushes layout and drawing at the resulting timestamp
   * without moving the clock further ([settleHeld]).
   */
  private fun advanceForInterrupt(
    root: View,
    afterMs: Long,
    sampling: FrameSampling?,
    clock: TraceClock,
    awaitIdle: () -> Unit,
    settleHeld: (View) -> Boolean,
    capture: ((Int, View) -> Pair<CaptureResult, String?>)?,
  ): Pair<List<FrameCapture>, Boolean> {
    val frames = ArrayList<FrameCapture>()
    val idle = {
      awaitIdle()
      clock.idleAtCurrentTime()
    }
    val start = SystemClock.uptimeMillis()
    Snapshot.sendApplyNotifications()
    idle()
    var next = 0L
    var steps = 0
    val maxSteps = (afterMs / FRAME_MS).toInt() + 4
    while (steps <= maxSteps) {
      val elapsed = SystemClock.uptimeMillis() - start
      if (
        sampling != null &&
          capture != null &&
          elapsed >= next &&
          root.isAttachedToWindow &&
          frames.size < sampling.max
      ) {
        ScreenSettle.drawDirtyWindows(root)
        idle()
        val (screen, path) = capture(frames.size, root)
        frames.add(FrameCapture(elapsed, screen, path))
        next += sampling.intervalMs
        while (next <= elapsed) next += sampling.intervalMs
      }
      val remaining = afterMs - (SystemClock.uptimeMillis() - start)
      if (remaining <= 0L) break
      clock.advance(minOf(FRAME_MS, remaining))
      ScreenSettle.drawDirtyWindows(root)
      Snapshot.sendApplyNotifications()
      idle()
      steps++
    }
    val converged = settleHeld(root)
    return Pair(frames, converged)
  }

  /**
   * Samples the frames of the screen of [root] right after an action ([CaptureExtras.frames]):
   * moves the clock by [FRAME_MS] at a time, drawing the windows that ask for a draw and idling
   * (with [awaitIdle]) after each frame, and asks [capture] for frame `k` at the first frame at or
   * after `k` times [FrameSampling.intervalMs], until the screen has nothing pending (no frame
   * requested, no composition with work pending, no window asking for a layout or a draw) or
   * [FrameSampling.max] frames are taken. Returns no frame when nothing is pending right after the
   * action. A frame is taken only once the root is attached to its window, which a screen that has
   * just launched is not until its first traversal. [capture] gets the frame's index and the root,
   * and returns its capture and screenshot path.
   */
  private fun sampleFrames(
    root: View,
    sampling: FrameSampling,
    clock: TraceClock,
    framePending: () -> Boolean,
    awaitIdle: () -> Unit,
    capture: (Int, View) -> Pair<CaptureResult, String?>,
  ): List<FrameCapture> {
    val frames = ArrayList<FrameCapture>()
    val idle = {
      awaitIdle()
      clock.idleAtCurrentTime()
    }
    val pending = { framePending() || composeWorkPending() || !ScreenSettle.quiet(root) }
    val start = SystemClock.uptimeMillis()
    idle()
    if (!pending()) return frames
    var next = 0L
    // Bounded like a settle: an endless animation stops at the cap, a stuck clock at this bound.
    var steps = 0
    val maxSteps = (sampling.intervalMs * sampling.max) / FRAME_MS + sampling.max + 1
    while (frames.size < sampling.max && steps <= maxSteps) {
      val elapsed = SystemClock.uptimeMillis() - start
      // A screen that has just launched is not attached to its window until its first traversal.
      if (elapsed >= next && root.isAttachedToWindow) {
        // What a device draws in this frame: Compose lays out some changes only when drawn.
        ScreenSettle.drawDirtyWindows(root)
        idle()
        val (screen, path) = capture(frames.size, root)
        frames.add(FrameCapture(elapsed, screen, path))
        // On the interval's grid; a root that attached late skips the instants it missed instead
        // of catching up with a frame every FRAME_MS.
        next += sampling.intervalMs
        while (next <= elapsed) next += sampling.intervalMs
        if (!pending()) break
      }
      clock.advance(FRAME_MS)
      ScreenSettle.drawDirtyWindows(root)
      idle()
      steps++
    }
    return frames
  }

  /**
   * Settles [root] with [ScreenSettle.settleBounded] in at most [SETTLE_PASSES] passes, until a
   * pass ends with clean windows and no frame requested, or with a screen that no longer changes
   * while frames are still requested ([ScreenSettle.STABLE_FRAMES]): the ripple of a menu item in a
   * popup that closed before a frame drew it asks for frames for about 7 seconds under Robolectric
   * and draws nothing, and running it to its end would let app timers fire inside the settling.
   */
  private fun settleBounded(
    root: View,
    clock: TraceClock,
    framePending: () -> Boolean,
    awaitIdle: () -> Unit,
  ): Boolean =
    ScreenSettle.settleBounded(
      root = root,
      idleAtCurrentTime = {
        awaitIdle()
        clock.idleAtCurrentTime()
      },
      advanceFrame = { clock.advance(FRAME_MS) },
      framePending = { framePending() || composeWorkPending() },
      maxPasses = SETTLE_PASSES,
    )

  /**
   * Whether a running Compose [Recomposer] has pending work: an invalidated composition, or an
   * animation or effect waiting for a frame (`Recomposer.hasPendingWork`, public API).
   */
  private fun composeWorkPending(): Boolean {
    for (info in Recomposer.runningRecomposers.value) {
      if (info.hasPendingWork) return true
    }
    return false
  }

  /**
   * Whether the soft keyboard (`WindowInsets.Type.ime()`) is visible on the focused window of
   * [root] (falling back to [root] itself) on API 30+, or `null` below API 30 or when no
   * `rootWindowInsets` is attached.
   */
  private fun readImeVisible(root: View): Boolean? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
    val windows = ScreenWindows.of(root)
    val focusedRoot = WindowFocus.topFocusable(windows)?.root
    val insets =
      if (focusedRoot != null && focusedRoot !== root.rootView) {
        focusedRoot.rootWindowInsets ?: root.rootWindowInsets
      } else {
        root.rootWindowInsets ?: focusedRoot?.rootWindowInsets
      } ?: return null
    return insets.isVisible(WindowInsets.Type.ime())
  }

  private fun captureStateA(
    root: View,
    adapters: List<ViewCaptureAdapter>,
    excluded: List<ExcludedClass>,
    migratedRoots: List<View?>,
    strict: Boolean,
    extras: CaptureExtras = CaptureExtras.NONE,
  ): CaptureResult {
    val raw =
      ScreenCapture.capture(root, adapters, emptyList(), excluded, migratedRoots, strict, extras)
    return raw.copy(
      probed =
        ProbedState(state = raw.state, fields = emptyList(), unverified = null, restored = true)
    )
  }
}
