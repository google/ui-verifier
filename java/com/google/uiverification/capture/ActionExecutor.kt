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

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.os.Bundle
import android.os.SystemClock
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.EditText
import android.widget.TextView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import com.google.uiverification.aspect.Anchor
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.ProbedState
import com.google.uiverification.aspect.PxPoint
import com.google.uiverification.aspect.TargetResolution
import com.google.uiverification.aspect.TouchDelivery
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.takenAction
import com.google.uiverification.capture.compose.LayoutNodeBridge
import com.google.uiverification.capture.view.ViewAffordanceCapture
import com.google.uiverification.capture.view.ViewCaptureAdapter
import com.google.uiverification.capture.view.material.MaterialAdapters

/**
 * The clock that the steps of a trace move.
 *
 * Compose gesture timers (the long-press and double-tap waits of `combinedClickable` and
 * `detectTapGestures`) run in the coroutine scope of the composition. Outside a Compose test rule
 * that scope has no virtual time, so the waits run on the wall clock, and advancing Robolectric's
 * clock never fires them. Under `createAndroidComposeRule` the composition runs on the rule's
 * `mainClock`, and [advance] must move both clocks (docs/touch_dispatch.md, "Compose gesture
 * timers"):
 * ```
 * TraceClock(
 *   advance = { ms ->
 *     shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
 *     rule.mainClock.advanceTimeBy(ms, ignoreFrameDuration = true)
 *   },
 *   idleAtCurrentTime = {
 *     shadowOf(Looper.getMainLooper()).idleFor(Duration.ZERO)
 *     rule.mainClock.advanceTimeBy(0, ignoreFrameDuration = true)
 *   },
 *   drivesComposeTimers = true,
 * )
 * ```
 *
 * `advanceTimeBy(0)` moves no time but runs the coroutines of the composition that are already due
 * (`runCurrent` of the rule's scheduler), such as the pointer input handler that an event resumed;
 * idling the looper does not run them.
 *
 * The executor moves the clocks only through these functions and never calls the rule's
 * `waitForIdle` itself, so `mainClock` moves only as [advance] and [idleAtCurrentTime] move it; the
 * functions must not wait for idle either. The caller settles the screen after a step, for example
 * with `rule::waitForIdle` (`ActionExecutorTest`).
 *
 * @property advance advances the clock by the given number of milliseconds and runs what becomes
 *   due: the frames between the events of a gesture, and the hold of a long click.
 * @property idleAtCurrentTime runs the tasks already due, without advancing the clock.
 * @property drivesComposeTimers whether [advance] also moves the clock of Compose gesture timers.
 *   When it does not, every touch step on a screen with Compose content is unverified, since its
 *   outcome may depend on such a timer (a long press, or a tap that waits for a double tap), and
 *   which ones do cannot be told through public API. Whoever builds the clock declares it, since
 *   the executor cannot measure it: the timers run on the dispatcher of the composition, which no
 *   public API exposes. The test kit builds the clock of a capture itself
 *   (`VerifierCapture.clock`).
 * @property deliverWindowFocus delivers a change of the window focus to the window of the given
 *   root View, as the window manager does, through the window's `ViewRootImpl`; the change may run
 *   at the next [idleAtCurrentTime]. `null` where the window manager moves the focus itself, as on
 *   a device. Robolectric gives the focus to an activity's window when the activity starts and
 *   never moves it, so a dialog or a popup never takes it; there the steps move it
 *   (docs/touch_dispatch.md, "Window focus") with `{ root, hasFocus ->
 *   Shadow.extract<ShadowViewRootImpl>(root.parent).callWindowFocusChanged(hasFocus) }`.
 * @property runInfiniteAnimations lets infinite Compose animations run (`true`) or stops them
 *   (`false`), or `null` where they cannot be let run. A Compose test rule cancels an infinite
 *   animation (`rememberInfiniteTransition`, `withInfiniteAnimationFrameNanos`) at its next frame
 *   while its `mainClock.autoAdvance` is on, and lets it run while it is off; the runner moves the
 *   clock itself and never calls the rule's `waitForIdle`, so turning it off changes nothing else:
 *   `{ run -> rule.mainClock.autoAdvance = !run }`. With frame sampling, the runner lets them run
 *   from the screen's launch and from each step's action until the screen settles
 *   (docs/regression_motion.md, "Infinite animations").
 */
class TraceClock(
  val advance: (Long) -> Unit,
  val idleAtCurrentTime: () -> Unit,
  val drivesComposeTimers: Boolean,
  val deliverWindowFocus: ((View, Boolean) -> Unit)?,
  val runInfiniteAnimations: ((Boolean) -> Unit)? = null,
) {
  /**
   * `SystemClock.uptimeMillis()` when the last touch step that [ActionExecutor.execute] ran on this
   * clock ended, or `null` before the first: the next touch step starts at least the double-tap
   * timeout after it.
   */
  var lastTouchEndMs: Long? = null
}

/**
 * The outcome of executing a single [UiAction] via [ActionExecutor.execute].
 *
 * @property resolution whether the action's target was found on the screen
 *   ([TargetResolution.RESOLVED] for actions without a target, such as [UiAction.PressBack]). A
 *   target with a `UiTarget.link` whose characters are not drawn inside the target is unresolved. A
 *   scroll whose content is shown but does not scroll is [TargetResolution.NOT_APPLICABLE]. Nothing
 *   is executed unless it is resolved.
 * @property delivery where the touch of a [UiAction.Click], [UiAction.LongClick], or
 *   [UiAction.Toggle] went, or `null` for other actions and when nothing was touched.
 * @property unverifiedReason why the step's outcome may differ from a device's, or `null`.
 * @property linkIsLink for a target with a `UiTarget.link`, whether its characters are a link (a
 *   `ClickableSpan` or a `LinkAnnotation` covers them); `null` for other targets. A trace whose
 *   legacy link is not a link is wrong.
 * @property held the screen captured while the pointer was held down at the end of a
 *   [UiAction.Swipe] or [UiAction.Drag] before `ACTION_UP`, or `null` if the action does not
 *   capture a held state or [holdSettled] is `false`.
 * @property holdSettled whether [ScreenSettle.settleHeld] converged before `ACTION_UP` on a swipe
 *   or drag (`true` for non-gesture actions).
 * @property gestureFrames frames sampled while the pointer moved during a swipe or drag, or empty
 *   when gesture frames were not sampled.
 * @property targetEditable whether the resolved target of the executed action is an editable text
 *   field.
 */
data class ActionExecutionResult(
  val resolution: TargetResolution,
  val delivery: TouchDelivery? = null,
  val unverifiedReason: String? = null,
  val linkIsLink: Boolean? = null,
  val held: CaptureResult? = null,
  val holdSettled: Boolean = true,
  val gestureFrames: List<GestureFrame> = emptyList(),
  val targetEditable: Boolean = false,
) {
  /** Whether [resolution] is [TargetResolution.RESOLVED]. */
  val targetResolved: Boolean
    get() = resolution == TargetResolution.RESOLVED
}

/**
 * One frame of a swipe or drag while the finger moved ([CaptureExtras.frames]): the clock since
 * `ACTION_DOWN`, the screen, and its screenshot when one was asked for (the caller stores and
 * recycles it).
 */
class GestureFrame(val offsetMs: Long, val capture: CaptureResult, val image: Bitmap? = null)

/**
 * Executes a toolkit-independent [UiAction] on a settled screen of Views, Compose, or both.
 *
 * [UiAction.Click], [UiAction.LongClick], [UiAction.Toggle], [UiAction.Swipe], and [UiAction.Drag]
 * are real touches (docs/touch_dispatch.md): `MotionEvent`s at a point of the resolved target, sent
 * to the window that [TouchRouter] picks as the window manager would. No click handler, semantics
 * action, or span is called, and no other node is looked for: what the touch does is decided by the
 * app and its toolkit. [UiAction.SetText] and [UiAction.PerformImeAction] act on the resolved field
 * as an input method does, and [UiAction.PressBack] sends a back key to the focused window.
 */
object ActionExecutor {

  /** The reason recorded on a touch step when the clock does not drive Compose gesture timers. */
  const val COMPOSE_TIMERS_ON_WALL_CLOCK = "Compose gesture timers run on the wall clock"

  /**
   * The reason recorded on a touch whose route depends on a floating window of unknown position
   * (see [TouchRouter.hasUnknownPlacement]).
   */
  const val UNKNOWN_WINDOW_PLACEMENT =
    "a floating window above the target has no known device position " +
      "(set robolectric.windowManager.useRequestedSize=true)"

  /** The reason recorded when no window takes the touch at the target's point. */
  const val NO_WINDOW_AT_POINT = "no window takes a touch at the target's point"

  /** The reason recorded when the target of a text action is not an editable field. */
  const val NOT_A_FIELD = "the target is not an editable text field"

  /** The reason recorded when a text action's field is behind the window with the input focus. */
  const val FIELD_BEHIND_FOCUSED_WINDOW = "the field is behind a window that has the input focus"

  /** The reason recorded when a text action's field is in a window that cannot take the focus. */
  const val FIELD_WINDOW_NOT_FOCUSABLE = "the field is in a window that cannot take the input focus"

  /**
   * Resolves and executes [action] on the screen of [root].
   *
   * @param clock the clock that touches and gestures move; see [TraceClock].
   * @param adapters library adapters used during target lookup and any held-screen capture, as in
   *   [ScreenCapture.capture].
   * @param settleHeld settles layout and draws the screen while a pointer is held down before
   *   `ACTION_UP` without advancing the clock.
   * @param excluded the View classes not to verify in the target lookup and the held capture, as in
   *   [ScreenCapture.capture]: by default [Exclusions.DEFAULT_CLASSES] (`WebView`, `MapView`,
   *   `SurfaceView`, `TextureView`, `PreviewView`, `AdView`, `BaseAdView`, and their subclasses);
   *   pass the list given to every other capture of both screens.
   * @param strict ignore every declared exclusion in the target lookup and the held capture, as in
   *   [ScreenCapture.capture].
   * @param extras optional capture channels (such as accessibility, test selectors, or sampled
   *   frames) recorded during held-screen capture and gesture frame sampling.
   * @param awaitIdle the seam's wait for the app's work off the main thread (`TraceRunner.run`),
   *   run before each frame of the clock while a finger is down: a long click's hold and the frames
   *   of a swipe or drag. On a device that work goes on while the finger is held, so a long press
   *   whose popup waits for a background load (a database query) shows the popup, which takes the
   *   window focus, before the finger lifts. Like every frame of the hold, it runs a bounded number
   *   of times. It must not move a clock.
   */
  fun execute(
    root: View,
    action: UiAction,
    clock: TraceClock,
    adapters: List<ViewCaptureAdapter> = MaterialAdapters.ALL,
    settleHeld: (View) -> Boolean = { ScreenSettle.settleHeld(it, clock.idleAtCurrentTime) },
    excluded: List<ExcludedClass> = Exclusions.DEFAULT_CLASSES,
    strict: Boolean = false,
    extras: CaptureExtras = CaptureExtras.NONE,
    awaitIdle: () -> Unit = {},
  ): ActionExecutionResult {
    clock.deliverWindowFocus?.let { WindowFocus.sync(root, it, clock.idleAtCurrentTime) }
    val followed = WindowFocus.following(clock, root)
    // The clock of the frames while a finger is down: the app's background work goes on.
    val heldFrame = { ms: Long ->
      awaitIdle()
      followed.advance(ms)
    }
    val isInterrupt = action is UiAction.Interrupt
    val effective = if (action is UiAction.Interrupt) action.action else action
    if (!isInterrupt && isTouch(effective)) {
      val wait = touchWait(clock.lastTouchEndMs, SystemClock.uptimeMillis())
      if (wait > 0) followed.advance(wait)
    }
    // Every action but PressBack has a target.
    val target = effective.target ?: return executePressBack(root, followed.idleAtCurrentTime)
    // A click or a long click names, among several matches a finger can touch, the one that takes
    // it (TargetResolver.resolve): the same rule on both screens and in the explorer.
    val takes = effective.takenAction()
    val lookup = TargetResolver.resolve(root, target, adapters, excluded, strict, takes)
    val resolved =
      lookup.target
        ?: return ActionExecutionResult(
          if (notApplicable(root, effective, lookup, adapters, excluded, strict)) {
            TargetResolution.NOT_APPLICABLE
          } else {
            lookup.resolution
          }
        )
    return when (effective) {
      is UiAction.SetText ->
        executeOnField(root, resolved, followed) { node, idle ->
          setText(node, effective.text, idle)
          null
        }
      is UiAction.PerformImeAction ->
        executeOnField(root, resolved, followed) { node, idle ->
          performImeAction(node, idle) { tapField(root, resolved, followed) }
        }
      is UiAction.Swipe,
      is UiAction.Drag ->
        executeGesture(
          root,
          effective,
          resolved,
          adapters,
          followed,
          heldFrame,
          settleHeld,
          excluded,
          strict,
          extras,
        )
      else -> executeTouch(root, effective, resolved, followed, heldFrame)
    }.also { if (isTouch(effective)) clock.lastTouchEndMs = SystemClock.uptimeMillis() }
  }

  /**
   * Whether [action], whose target [lookup] did not find, does not apply to the screen of [root]
   * ([TargetResolution.NOT_APPLICABLE]): a [UiAction.Swipe] whose target asks for a scrollable
   * element (`UiTarget.scrollable` `true`), where the same target without that filter matches an
   * element. A scrollable target matches an element that holds the target's text or description
   * among its descendants, so the content is shown and nothing that holds it scrolls: it fits, as
   * the same screen does on a taller display profile. A content that is not shown at all (scrolled
   * away, or gone) leaves the step unresolved.
   *
   * A target with no other selector (`UiTarget.selectsBesidesScrollable` `false`, the explorer's
   * nameless scroll) stands for the content of the whole screen, or of the container that its
   * `UiTarget.within` resolves to: without `scrollable` it names that content, which is shown, so a
   * screen on which nothing scrolls does not apply (an unresolved `within` leaves it unresolved).
   */
  private fun notApplicable(
    root: View,
    action: UiAction,
    lookup: TargetLookup,
    adapters: List<ViewCaptureAdapter>,
    excluded: List<ExcludedClass>,
    strict: Boolean,
  ): Boolean {
    if (action !is UiAction.Swipe || action.target.scrollable != true) return false
    if (lookup.resolution != TargetResolution.UNRESOLVED) return false
    val target = action.target
    val shown =
      if (target.selectsBesidesScrollable) target.copy(scrollable = null)
      else target.within ?: return true
    return TargetResolver.resolve(root, shown, adapters, excluded, strict).resolution !=
      TargetResolution.UNRESOLVED
  }

  /**
   * How long a touch step waits before its touch, at [now], when the last touch step ended at
   * [lastTouchEnd]: what remains of the double-tap timeout since then. A step that comes after a
   * settle at least as long waits nothing, so the clock moves no more than the steps need. The
   * trace runner sets the last touch at the start of each trace, so its first touch step waits
   * nothing; a clock without a last touch (outside a trace run) waits the whole timeout, as does
   * one after a clock that went back (another test).
   */
  internal fun touchWait(lastTouchEnd: Long?, now: Long): Long {
    val timeout = ViewConfiguration.getDoubleTapTimeout().toLong()
    if (lastTouchEnd == null || now < lastTouchEnd) return timeout
    return (timeout - (now - lastTouchEnd)).coerceAtLeast(0)
  }

  /**
   * Whether [action] is a touch gesture of its own (`Click`, `LongClick`, `Toggle`, `Swipe`,
   * `Drag`). [execute] first moves the clock by what remains of
   * `ViewConfiguration.getDoubleTapTimeout()` since the last touch step ended ([touchWait]), so
   * that each touch step starts after the double-tap window of the touch before it, as two separate
   * gestures of a user do (docs/touch_dispatch.md, "Separate gestures"). The settle after a step
   * may move the clock by only a few frames, and both toolkits read two touches within that window
   * as a double tap: a Compose text field, for example, takes a second tap within
   * `viewConfiguration.doubleTapTimeoutMillis` as a double tap and shows its text toolbar.
   */
  private fun isTouch(action: UiAction): Boolean =
    when (action) {
      is UiAction.Click,
      is UiAction.LongClick,
      is UiAction.Toggle,
      is UiAction.Swipe,
      is UiAction.Drag -> true
      is UiAction.SetText,
      is UiAction.PerformImeAction,
      is UiAction.PressBack -> false
      is UiAction.Interrupt -> isTouch(action.action)
    }

  /**
   * A [UiAction.Click], [UiAction.LongClick], or [UiAction.Toggle]: one touch at one point. A long
   * click holds the finger down with [heldFrame] moving the clock.
   */
  private fun executeTouch(
    root: View,
    action: UiAction,
    resolved: ResolvedTarget,
    clock: TraceClock,
    heldFrame: (Long) -> Unit,
  ): ActionExecutionResult {
    val link = if (resolved.link != null) LinkPoints.of(resolved) else null
    if (resolved.link != null && link == null) {
      return ActionExecutionResult(TargetResolution.UNRESOLVED)
    }
    val fx =
      when (action) {
        is UiAction.Click -> action.fx
        is UiAction.LongClick -> action.fx
        else -> null
      }
    val (x, y) =
      when {
        link != null -> PxPoint(link.x, link.y)
        // A point in the target's list row, where a drag from the same anchor starts.
        fx != null ->
          TouchSimulator.containerPoint(resolved.bounds, resolved.itemBounds, Anchor.CENTER, fx)
        action is UiAction.Click -> resolved.point(action.anchor)
        else -> resolved.point()
      }
    val windows = ScreenWindows.of(root)
    val unverifiedReasons = unverifiedTouchReasons(root, windows, resolved, clock)
    val route =
      TouchRouter.route(windows, x, y)
        ?: return ActionExecutionResult(
          TargetResolution.RESOLVED,
          unverifiedReason = join(unverifiedReasons + NO_WINDOW_AT_POINT),
          linkIsLink = link?.isLink,
        )
    sendOutside(route, x, y)
    val window = route.window
    val windowX = x - window.offsetX
    val windowY = y - window.offsetY
    if (action is UiAction.LongClick) {
      TouchSimulator.hold(window.root, windowX, windowY, heldFrame)
    } else {
      TouchSimulator.tap(window.root, windowX, windowY)
    }
    clock.idleAtCurrentTime()
    return ActionExecutionResult(
      TargetResolution.RESOLVED,
      delivery = TouchDelivery(window.index, route.inside, x, y),
      unverifiedReason = join(unverifiedReasons),
      linkIsLink = link?.isLink,
      targetEditable = resolved.isEditable,
    )
  }

  /**
   * A [UiAction.Swipe] or [UiAction.Drag], routed by its start point, with [heldFrame] moving the
   * clock while the finger is down.
   */
  private fun executeGesture(
    root: View,
    action: UiAction,
    resolved: ResolvedTarget,
    adapters: List<ViewCaptureAdapter>,
    clock: TraceClock,
    heldFrame: (Long) -> Unit,
    settleHeld: (View) -> Boolean,
    excluded: List<ExcludedClass>,
    strict: Boolean,
    extras: CaptureExtras = CaptureExtras.NONE,
  ): ActionExecutionResult {
    val gesture =
      when (action) {
        is UiAction.Swipe -> TouchSimulator.swipe(resolved, action.direction, action.origin)
        is UiAction.Drag -> TouchSimulator.drag(resolved, action.drag)
        else -> null
      } ?: return ActionExecutionResult(TargetResolution.RESOLVED)
    val windows = ScreenWindows.of(root)
    val unverifiedReasons = unverifiedTouchReasons(root, windows, resolved, clock)
    val route =
      TouchRouter.route(windows, gesture.startX, gesture.startY)
        ?: return ActionExecutionResult(
          TargetResolution.RESOLVED,
          unverifiedReason = join(unverifiedReasons + NO_WINDOW_AT_POINT),
        )
    sendOutside(route, gesture.startX, gesture.startY)
    val window = route.window
    var held: CaptureResult? = null
    var holdSettled = true
    val sampling = extras.frames
    val frames = ArrayList<GestureFrame>()
    var next = 0L
    try {
      TouchSimulator.performGesture(
        window.root,
        gesture.startX - window.offsetX,
        gesture.startY - window.offsetY,
        gesture.endX - window.offsetX,
        gesture.endY - window.offsetY,
        heldFrame,
        if (action is UiAction.Swipe) TouchSimulator.releaseOf(action.direction)
        else TouchSimulator.GestureRelease.HELD,
        onCaptureHeld = {
          holdSettled = settleHeld(root)
          if (holdSettled) held = captureHeld(root, adapters, excluded, strict, extras)
        },
        onMove = { downTime ->
          // The finger is down: lay the screen out without moving the clock, as for the held
          // capture, and capture it at each interval of the clock since ACTION_DOWN.
          val elapsed = SystemClock.uptimeMillis() - downTime
          if (sampling != null && frames.size < sampling.max && elapsed >= next) {
            if (settleHeld(root)) {
              val capture = captureHeld(root, adapters, excluded, strict, extras)
              val image = if (extras.screenshots) Screenshots.render(root) else null
              frames.add(GestureFrame(elapsed, capture, image))
            }
            next += sampling.intervalMs
          }
        },
      )
      clock.idleAtCurrentTime()
    } catch (e: Throwable) {
      // The step ends without a result that would hand the frames' bitmaps on.
      for (frame in frames) frame.image?.recycle()
      throw e
    }
    return ActionExecutionResult(
      TargetResolution.RESOLVED,
      unverifiedReason = join(unverifiedReasons),
      held = held,
      holdSettled = holdSettled,
      gestureFrames = frames,
    )
  }

  /**
   * The reasons that make a touch to [resolved] unverified, since it may not do what it does on a
   * device: a floating window above it with no known device position, or Compose content on the
   * screen without a clock that drives Compose gesture timers. "Compose content" is any visible
   * Compose node of the screen's capture traversal: the hosts that [LayoutNodeBridge.root] finds,
   * never a class name.
   */
  private fun unverifiedTouchReasons(
    root: View,
    windows: List<ScreenWindow>,
    resolved: ResolvedTarget,
    clock: TraceClock,
  ): List<String> {
    val reasons = ArrayList<String>()
    if (TouchRouter.hasUnknownPlacement(windows, resolved.windowIndex)) {
      reasons.add(UNKNOWN_WINDOW_PLACEMENT)
    }
    if (!clock.drivesComposeTimers && hasComposeContent(root)) {
      reasons.add(COMPOSE_TIMERS_ON_WALL_CLOCK)
    }
    return reasons
  }

  private fun hasComposeContent(root: View): Boolean {
    // visitScreen takes a non-inline visitor, which cannot return from here.
    var found = false
    ScreenCapture.visitScreen(root) { node ->
      if (node is ScreenCapture.Node.OfCompose) found = true
    }
    return found
  }

  private fun sendOutside(route: TouchRoute, x: Float, y: Float) {
    for (watcher in route.watchers) {
      TouchSimulator.sendOutside(watcher.root, x - watcher.offsetX, y - watcher.offsetY)
    }
  }

  private fun join(reasons: List<String>): String? =
    if (reasons.isEmpty()) null else reasons.joinToString("; ")

  private fun captureHeld(
    root: View,
    adapters: List<ViewCaptureAdapter>,
    excluded: List<ExcludedClass>,
    strict: Boolean,
    extras: CaptureExtras = CaptureExtras.NONE,
  ): CaptureResult {
    val raw =
      ScreenCapture.capture(root, adapters, excluded = excluded, strict = strict, extras = extras)
    return raw.copy(
      probed =
        ProbedState(state = raw.state, fields = emptyList(), unverified = null, restored = true)
    )
  }

  /**
   * Runs [act] on the resolved field when it is an editable field and its window is the one with
   * the input focus, the top window that can take it ([WindowFocus.topFocusable]): an input method
   * types only into that window. Otherwise nothing is done and the reason is recorded: a focusable
   * window above the field's, or a field's window that cannot take the focus (`FLAG_NOT_FOCUSABLE`,
   * such as a `PopupWindow` that is not focusable), also when no window can. [act] returns why the
   * step may differ from a device's, or `null`.
   */
  private fun executeOnField(
    root: View,
    resolved: ResolvedTarget,
    clock: TraceClock,
    act: (ScreenCapture.Node, () -> Unit) -> String?,
  ): ActionExecutionResult {
    val isField =
      when (val node = resolved.node) {
        is ScreenCapture.Node.OfView -> TextProbe.isViewField(node.viewNode.view)
        is ScreenCapture.Node.OfCompose -> TextProbe.isComposeField(node.composeNode)
      }
    if (!isField) {
      return ActionExecutionResult(TargetResolution.RESOLVED, unverifiedReason = NOT_A_FIELD)
    }
    val focused = WindowFocus.topFocusable(ScreenWindows.of(root))
    val notFocused =
      when {
        focused == null || focused.index < resolved.windowIndex -> FIELD_WINDOW_NOT_FOCUSABLE
        focused.index > resolved.windowIndex -> FIELD_BEHIND_FOCUSED_WINDOW
        else -> null
      }
    if (notFocused != null) {
      return ActionExecutionResult(TargetResolution.RESOLVED, unverifiedReason = notFocused)
    }
    val unverifiedReason = act(resolved.node, clock.idleAtCurrentTime)
    clock.idleAtCurrentTime()
    return ActionExecutionResult(
      TargetResolution.RESOLVED,
      unverifiedReason = unverifiedReason,
      targetEditable = true,
    )
  }

  /**
   * Taps the center of [resolved] as [executeTouch] does, and returns the unverified reason of the
   * tap: why it may differ from a device's, or `null`.
   */
  private fun tapField(root: View, resolved: ResolvedTarget, clock: TraceClock): String? {
    val (x, y) = resolved.point()
    val windows = ScreenWindows.of(root)
    val unverifiedReasons = unverifiedTouchReasons(root, windows, resolved, clock)
    val route =
      TouchRouter.route(windows, x, y) ?: return join(unverifiedReasons + NO_WINDOW_AT_POINT)
    sendOutside(route, x, y)
    TouchSimulator.tap(route.window.root, x - route.window.offsetX, y - route.window.offsetY)
    clock.idleAtCurrentTime()
    return join(unverifiedReasons)
  }

  /**
   * Focuses the field and replaces its text, as an input method commits a new text. The focus and
   * the text change run the app's listeners, so they run in [AppExceptions.app].
   */
  private fun setText(node: ScreenCapture.Node, text: String, idle: () -> Unit) {
    when (node) {
      is ScreenCapture.Node.OfView -> {
        val field = node.viewNode.view
        if (!field.isEnabled) return
        val constrainedField =
          (field as? TextView)?.takeIf {
            ViewAffordanceCapture.inputConstraint(it.inputType) != null
          }
        val args =
          Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
          }
        AppExceptions.runApp {
          field.requestFocus()
          if (constrainedField != null) {
            // Read editableText AFTER requestFocus() in case an OnFocusChangeListener replaces the
            // buffer via setText(). Replacing the live Editable runs KeyListener filters (such as
            // DigitsKeyListener / DialerKeyListener) as an IME commit does, unlike ACTION_SET_TEXT.
            val editable = constrainedField.editableText
            if (editable != null) {
              editable.replace(0, editable.length, text)
              if (constrainedField is EditText) {
                constrainedField.setSelection(constrainedField.text?.length ?: 0)
              }
              return@runApp
            }
          }
          val handled =
            field.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
          if (!handled && field is TextView) {
            field.text = text
            if (field is EditText) field.setSelection(field.text?.length ?: 0)
          }
        }
      }
      is ScreenCapture.Node.OfCompose -> {
        val layoutInfo = node.composeNode.layoutInfo
        val config = LayoutNodeBridge.semanticsConfiguration(layoutInfo) ?: return
        if (SemanticsProperties.Disabled in config) return
        val requestFocus = config.getOrNull(SemanticsActions.RequestFocus)?.action
        if (requestFocus != null) {
          AppExceptions.runApp { requestFocus.invoke() }
        }
        idle()
        val active = LayoutNodeBridge.semanticsConfiguration(layoutInfo) ?: config
        val setText = active.getOrNull(SemanticsActions.SetText)?.action
        if (setText != null) {
          AppExceptions.runApp { setText.invoke(AnnotatedString(text)) }
        }
      }
    }
  }

  /**
   * Focuses the field and sends what an input method sends for its action key: the action of the
   * `EditorInfo` that the focused View fills in `onCreateInputConnection` (the field itself, or the
   * Compose host of a Compose field), through the input connection's `performEditorAction`. A View
   * field with no explicit action gets `IME_ACTION_NEXT` when a field follows it and
   * `IME_ACTION_DONE` otherwise, as on a device. A field whose action key is an Enter key
   * ([entersNewLine]), such as a multi-line field, gets a new line instead, committed through the
   * same connection (`commitText("\n", 1)`), as an input method inserts one.
   *
   * An input method can send the action only while it is connected to the field. A field that was
   * focused without showing the keyboard, such as a Compose field with `showKeyboardOnFocus =
   * false`, gives no input connection; on a device the user then taps the field, which connects the
   * keyboard on both toolkits. So when the focused field gives no connection, the field is tapped
   * with a real touch ([tap]) and asked again. A field that still gives no connection gets no
   * action, as no input method could send one; the step is not unverified, so the screens and side
   * effects that follow are compared as usual (a legacy field that takes the action against a
   * migrated one that cannot is a difference). [tap] taps the field and returns the unverified
   * reason of that tap: why it may differ from a device's, or `null`. Returns the unverified reason
   * of the step: that of the tap, or `null` when the field was not tapped.
   */
  private fun performImeAction(
    node: ScreenCapture.Node,
    idle: () -> Unit,
    tap: () -> String?,
  ): String? {
    val editorView =
      when (node) {
        is ScreenCapture.Node.OfView -> {
          val field = node.viewNode.view
          if (!field.isEnabled) return null
          AppExceptions.runApp { field.requestFocus() }
          field
        }
        is ScreenCapture.Node.OfCompose -> {
          val config =
            LayoutNodeBridge.semanticsConfiguration(node.composeNode.layoutInfo) ?: return null
          if (SemanticsProperties.Disabled in config) return null
          val requestFocus = config.getOrNull(SemanticsActions.RequestFocus)?.action
          if (requestFocus != null) {
            AppExceptions.runApp { requestFocus.invoke() }
          }
          node.host.view
        }
      }
    idle()
    // The input connection and what goes through it are the app's code (AppExceptions).
    var info = EditorInfo()
    var connection = AppExceptions.app { editorView.onCreateInputConnection(info) }
    var unverifiedReason: String? = null
    if (connection == null) {
      unverifiedReason = tap()
      idle()
      val retried = EditorInfo()
      info = retried
      connection = AppExceptions.app { editorView.onCreateInputConnection(retried) }
    }
    if (connection == null) return unverifiedReason
    val connected: InputConnection = connection
    if (entersNewLine(info)) {
      AppExceptions.runApp { connected.commitText("\n", 1) }
    } else {
      val action = info.imeOptions and EditorInfo.IME_MASK_ACTION
      AppExceptions.runApp { connected.performEditorAction(action) }
    }
    return unverifiedReason
  }

  /**
   * Whether the action key of the field described by [info] is an Enter key that inserts a new line
   * rather than an action, as an input method decides from the public `EditorInfo`: the field asks
   * for no action key (`IME_FLAG_NO_ENTER_ACTION`, which a multi-line `TextView` always sets, and a
   * multi-line Compose field with `ImeAction.Default`), or it is a multi-line text field whose
   * action is `IME_ACTION_NONE` or `IME_ACTION_UNSPECIFIED`.
   */
  internal fun entersNewLine(info: EditorInfo): Boolean {
    if (info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) return true
    val text = info.inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT
    val multiLine = text && info.inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0
    val action = info.imeOptions and EditorInfo.IME_MASK_ACTION
    return multiLine &&
      (action == EditorInfo.IME_ACTION_NONE || action == EditorInfo.IME_ACTION_UNSPECIFIED)
  }

  private fun executePressBack(root: View, idleAtCurrentTime: () -> Unit): ActionExecutionResult {
    val windows = ScreenWindows.of(root)
    val topRoot =
      WindowFocus.topFocusable(windows)?.root ?: windows.lastOrNull()?.root ?: root.rootView
    val now = SystemClock.uptimeMillis()
    val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, 0)
    val up = KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK, 0)
    // The window's key handlers and the activity's back handling are the app's code
    // (AppExceptions).
    val handledDown = AppExceptions.app { topRoot.dispatchKeyEvent(down) }
    val handledUp = AppExceptions.app { topRoot.dispatchKeyEvent(up) }
    idleAtCurrentTime()
    if (!handledDown && !handledUp) {
      val activity = findActivity(topRoot.context) ?: findActivity(root.context)
      if (activity != null) {
        AppExceptions.app { @Suppress("DEPRECATION") activity.onBackPressed() }
        idleAtCurrentTime()
      }
    }
    return ActionExecutionResult(TargetResolution.RESOLVED)
  }

  private fun findActivity(context: Context?): Activity? {
    var cur = context
    while (cur is ContextWrapper) {
      if (cur is Activity) return cur
      cur = cur.baseContext
    }
    return null
  }
}
