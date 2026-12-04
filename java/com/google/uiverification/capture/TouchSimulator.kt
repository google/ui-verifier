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

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.google.uiverification.aspect.Anchor
import com.google.uiverification.aspect.DragOrigin
import com.google.uiverification.aspect.DragSpec
import com.google.uiverification.aspect.PxPoint
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.SwipeDirection
import kotlin.math.hypot
import kotlin.math.sign

/**
 * Synthesizes touch sequences on a window root [View]: a tap (`ACTION_DOWN`, `ACTION_UP`), a hold
 * past the long-press timeout, and gestures (`ACTION_DOWN`, an `ACTION_MOVE` just past the touch
 * slop, interpolated `ACTION_MOVE` steps, stationary hold frames, `ACTION_UP`). The events go
 * through the window's normal dispatch, so touch listeners, gesture detectors, link movement
 * methods, and Compose pointer input all see them as on a device; nothing else is called.
 *
 * **Finger touches.** Every event is one finger on the touch screen ([fingerEvent]:
 * `TOOL_TYPE_FINGER`, `SOURCE_TOUCHSCREEN`), so that both toolkits take it as a touch: Compose
 * reads the tool type as `PointerType.Touch` (a Material 3 `TooltipBox` long press and the minimum
 * touch target answer touch only), and a View marks the finger as down only for a touch screen
 * source (docs/touch_dispatch.md, "Finger touches").
 *
 * **Start past the touch slop.** A finger starts at rest, so the first move that a toolkit sees
 * past its touch slop lands just past it. One frame after `ACTION_DOWN`, [performGesture] moves the
 * finger along the gesture by `ViewConfiguration.getScaledTouchSlop() + 1` px, the smallest whole
 * move past the slop, which both toolkits read (Compose's `ViewConfiguration.touchSlop` is
 * `android.view.ViewConfiguration.getScaledTouchSlop()`). The interpolation then goes on unchanged
 * from its first point past that move. Without it the finger jumped a whole step (75 px on
 * `phone_compact`) in its first frame, and a View container whose child takes `ACTION_DOWN`
 * (`ScrollView`, `RecyclerView`, `NestedScrollView`) starts its drag in `onInterceptTouchEvent`,
 * dropping that whole move, while Compose and a container that takes `ACTION_DOWN` itself drop only
 * the slop: the View list scrolled 43 to 80 px less (docs/touch_dispatch.md, "Gesture shape"). A
 * gesture no longer than the slop has no such move.
 *
 * **Hold-before-release protocol.** For [swipe] and [drag], after the move past the slop and
 * [SWIPE_STEPS] interpolated move events to the end point, [performGesture] emits [HOLD_FRAMES]
 * stationary `ACTION_MOVE` events at the end point before invoking `onCaptureHeld` and finally
 * dispatching `ACTION_UP`. Holding for `HOLD_FRAMES * FRAME_DURATION_MS = 224 ms`:
 * 1. Decays pointer velocity in both Android `VelocityTracker` (100 to 200 ms horizon) and Compose
 *    `VelocityTracker` (100 ms horizon) to `0 px/s`, preventing residual fling momentum upon
 *    release.
 * 2. Dispatches `1 + 1 + 12 + 14 = 28 >= 20` events per swipe, overwriting all 20 ring-buffer slots
 *    of Robolectric's `ShadowVelocityTracker` (`Movement.clear()` bug). A short drag whose move
 *    past the slop passed several interpolated points sends fewer, but its hold alone is longer
 *    than the 200 ms that the shadow reads back, so it reads `0 px/s` too.
 * 3. Allows mid-gesture visual states (e.g. swipe-to-reveal action backgrounds, drag handles, or
 *    unsettled swipe offsets) to be captured while the pointer is still held down.
 *
 * The whole gesture holds the finger down for at most `(1 + SWIPE_STEPS + HOLD_FRAMES) *
 * FRAME_DURATION_MS = 432 ms`, less than the long-press timeout (500 ms), so a drag never
 * long-presses what it starts on, on either toolkit, without cancelling anything.
 *
 * **Fling release for row swipes.** A swipe to the start or end ([GestureRelease.FLING]) is how a
 * user dismisses or reveals a row: a flick, released while the finger still moves. After the move
 * past the slop it moves in the [FLING_STEPS] frames of its interpolation at a constant speed
 * (without the points that the move past the slop passed) and releases at the last of them, with no
 * hold, so both toolkits see the same release velocity (the distance over `FLING_STEPS *
 * FRAME_DURATION_MS`): the velocity trackers read the last 100 ms, all at that speed. It is above
 * the escape velocity of `ItemTouchHelper` and the velocity threshold of Compose's anchored
 * dragging. Whether a slow drag that stops is far enough to dismiss depends on a framework-internal
 * distance (half the RecyclerView's width for `ItemTouchHelper`, a fixed distance for Compose) that
 * no user sees and the verifier treats as unobservable; a fling dismisses on both. A row swipe
 * sweeps at least half the window, so the move past the slop passes at most one point of the
 * interpolation (`1 + 1 + FLING_STEPS - 1 = 21` events or more): the events overwrite the velocity
 * tracker's ring buffer, as the hold does. A fling has no held capture. Swipes up and down
 * (scrolls) and drags keep the hold, so they end where the finger stops.
 */
object TouchSimulator {

  /** Number of interpolated `ACTION_MOVE` steps from start to end of a swipe or drag. */
  const val SWIPE_STEPS: Int = 12

  /** Frame interval in milliseconds between consecutive touch samples (`~60fps`). */
  const val FRAME_DURATION_MS: Long = 16L

  /**
   * Number of stationary `ACTION_MOVE` frames held at the end position before `onCaptureHeld` and
   * `ACTION_UP`.
   */
  const val HOLD_FRAMES: Int = 14

  /**
   * Number of interpolated `ACTION_MOVE` frames of a [GestureRelease.FLING] gesture, at a constant
   * speed: with the move past the slop at most `(1 + FLING_STEPS) * FRAME_DURATION_MS = 336 ms`,
   * less than the long-press timeout.
   */
  const val FLING_STEPS: Int = 20

  /** How a gesture lets go: after holding still ([HELD]) or while still moving ([FLING]). */
  enum class GestureRelease {
    HELD,
    FLING,
  }

  /** How [direction] is released: a row swipe (start or end) flings; a scroll is held. */
  fun releaseOf(direction: SwipeDirection): GestureRelease =
    when (direction) {
      SwipeDirection.START,
      SwipeDirection.END -> GestureRelease.FLING
      SwipeDirection.UP,
      SwipeDirection.DOWN -> GestureRelease.HELD
    }

  /** Minimum gesture distance in pixels required for [swipe] to dispatch a touch sequence. */
  const val MIN_SWIPE_PIXELS: Float = 8f

  /** A gesture from `(startX, startY)` to `(endX, endY)` in screen pixels. */
  class Gesture(val startX: Float, val startY: Float, val endX: Float, val endY: Float)

  /** Dispatches an immediate `ACTION_DOWN` + `ACTION_UP` tap at `(windowX, windowY)`. */
  fun tap(windowRoot: View, windowX: Float, windowY: Float) {
    val now = SystemClock.uptimeMillis()
    dispatch(windowRoot, now, now, MotionEvent.ACTION_DOWN, windowX, windowY)
    dispatch(windowRoot, now, now, MotionEvent.ACTION_UP, windowX, windowY)
  }

  /**
   * How long a held finger stays down after the long-press timeout, in milliseconds. A user lifts
   * the finger once the long press has shown its result, not at the timeout: a window that the long
   * press opens is drawn in the next frame, and only then takes the window focus from the window
   * under the finger (docs/touch_dispatch.md, "Window focus").
   */
  const val RELEASE_AFTER_LONG_PRESS_MS: Long = 240L

  /**
   * Long-presses `(windowX, windowY)`: dispatches `ACTION_DOWN`, advances the clock in
   * [FRAME_DURATION_MS] steps past `ViewConfiguration.getLongPressTimeout()` plus one frame and
   * [RELEASE_AFTER_LONG_PRESS_MS], and dispatches `ACTION_UP` at the same point.
   *
   * Holding the finger still past the timeout is what makes it a long press: the View's long-press
   * check and Compose's `detectTapGestures(onLongPress)` fire while the finger is down, when the
   * timeout runs out, not on `ACTION_UP`. The `ACTION_UP` then lifts the finger as a user does
   * after a long press: when the element handled the long press, neither toolkit clicks on it, and
   * an element without a long-press handler gets a click, as on a device.
   */
  fun hold(windowRoot: View, windowX: Float, windowY: Float, advanceFrame: (Long) -> Unit) {
    val downTime = SystemClock.uptimeMillis()
    dispatch(windowRoot, downTime, downTime, MotionEvent.ACTION_DOWN, windowX, windowY)
    val until =
      ViewConfiguration.getLongPressTimeout().toLong() +
        FRAME_DURATION_MS +
        RELEASE_AFTER_LONG_PRESS_MS
    var elapsed = 0L
    while (elapsed <= until) {
      advanceFrame(FRAME_DURATION_MS)
      elapsed += FRAME_DURATION_MS
    }
    val upTime = SystemClock.uptimeMillis()
    dispatch(windowRoot, downTime, upTime, MotionEvent.ACTION_UP, windowX, windowY)
  }

  /** Dispatches one `ACTION_OUTSIDE` at `(windowX, windowY)`, as the window manager does. */
  fun sendOutside(windowRoot: View, windowX: Float, windowY: Float) {
    val now = SystemClock.uptimeMillis()
    dispatch(windowRoot, now, now, MotionEvent.ACTION_OUTSIDE, windowX, windowY)
  }

  /**
   * Returns a directional swipe starting inside [resolved]'s bounds, in screen pixels, or `null`
   * when it would move less than [MIN_SWIPE_PIXELS] ([swipeGesture], in the window of [resolved]).
   * A swipe up or down sweeps across [ResolvedTarget.containerBounds], the scrolling container. A
   * swipe to the start or end acts on the list item that holds the target
   * ([ResolvedTarget.itemBounds]: a row, or a card of a grid, whose container is the whole grid),
   * so it starts inside that item and never on its neighbor.
   */
  fun swipe(
    resolved: ResolvedTarget,
    direction: SwipeDirection,
    origin: DragOrigin = DragOrigin.TARGET,
  ): Gesture? =
    swipeGesture(
      resolved.bounds,
      when (direction) {
        SwipeDirection.START,
        SwipeDirection.END -> resolved.itemBounds
        SwipeDirection.UP,
        SwipeDirection.DOWN -> resolved.containerBounds
      },
      windowBounds(resolved),
      resolved.windowRoot.layoutDirection == View.LAYOUT_DIRECTION_RTL,
      direction,
      origin,
    )

  /** The bounds of the window of [resolved] in screen pixels: its root at its screen offset. */
  fun windowBounds(resolved: ResolvedTarget): PxRect {
    val left = resolved.windowOffsetX.toFloat()
    val top = resolved.windowOffsetY.toFloat()
    return PxRect(left, top, left + resolved.windowRoot.width, top + resolved.windowRoot.height)
  }

  /**
   * A directional swipe in screen pixels, or `null` when it would move less than
   * [MIN_SWIPE_PIXELS]: it starts inside [item] (with [DragOrigin.CONTAINER], at the same place of
   * [container] without being moved into [item]) and sweeps across [container] by at least 70% of
   * the container and half of [window] along the direction, and ends inside [window]
   * ([clampToWindow]): a finger stops at the edge of the screen, and an end point past it is a
   * gesture no user can make (a View click survives it, a Compose click is cancelled when the
   * pointer leaves its bounds).
   *
   * When the window edge cuts the sweep short (a narrow target near the edge of a wide row, as on a
   * tablet), the start moves back inside [container] by what was cut, as far as the container and
   * the window allow: a user who wants to swipe a row away puts the finger where the row can still
   * travel its full distance, and a shorter sweep can stay under a swipe threshold that is a
   * fraction of the row's width.
   */
  fun swipeGesture(
    item: PxRect,
    container: PxRect,
    window: PxRect,
    isRtl: Boolean,
    direction: SwipeDirection,
    origin: DragOrigin = DragOrigin.TARGET,
  ): Gesture? {
    // The start is a point of the container; with the target as origin it is moved into the
    // target's bounds.
    val clampInto = { value: Float, min: Float, max: Float ->
      if (origin == DragOrigin.CONTAINER) value else clampInto(value, min, max)
    }
    val startX: Float
    val startY: Float
    val endX: Float
    val endY: Float

    when (direction) {
      SwipeDirection.START,
      SwipeDirection.END -> {
        val movesLeft =
          (direction == SwipeDirection.START && !isRtl) ||
            (direction == SwipeDirection.END && isRtl)
        startY = (item.top + item.bottom) / 2f
        endY = startY
        val minSpanX = maxOf(container.width * 0.70f, window.width * 0.50f)
        if (movesLeft) {
          startX = clampInto(container.left + container.width * 0.85f, item.left, item.right)
          endX = minOf(container.left + container.width * 0.15f, startX - minSpanX)
        } else {
          startX = clampInto(container.left + container.width * 0.15f, item.left, item.right)
          endX = maxOf(container.left + container.width * 0.85f, startX + minSpanX)
        }
      }
      SwipeDirection.UP -> {
        val minSpanY = maxOf(container.height * 0.70f, window.height * 0.50f)
        startX = (item.left + item.right) / 2f
        endX = startX
        startY = clampInto(container.top + container.height * 0.85f, item.top, item.bottom)
        endY = minOf(container.top + container.height * 0.15f, startY - minSpanY)
      }
      SwipeDirection.DOWN -> {
        val minSpanY = maxOf(container.height * 0.70f, window.height * 0.50f)
        startX = (item.left + item.right) / 2f
        endX = startX
        startY = clampInto(container.top + container.height * 0.15f, item.top, item.bottom)
        endY = maxOf(container.top + container.height * 0.85f, startY + minSpanY)
      }
    }

    return clampToWindow(
      keepSpanInWindow(Gesture(startX, startY, endX, endY), container, window),
      window,
    )
  }

  /**
   * [gesture] with its start moved against the direction of travel by the part of its sweep that
   * lies past the edge of [window], within [container] and [window] ([WINDOW_EDGE_INSET_PX] inside
   * both). Only the axis of travel moves; a gesture that ends inside the window is unchanged.
   */
  internal fun keepSpanInWindow(gesture: Gesture, container: PxRect, window: PxRect): Gesture {
    val startX =
      shiftedStart(
        gesture.startX,
        gesture.endX,
        maxOf(container.left, window.left),
        minOf(container.right, window.right),
        window.left,
        window.right,
      )
    val startY =
      shiftedStart(
        gesture.startY,
        gesture.endY,
        maxOf(container.top, window.top),
        minOf(container.bottom, window.bottom),
        window.top,
        window.bottom,
      )
    return Gesture(startX, startY, gesture.endX, gesture.endY)
  }

  /**
   * The start coordinate of a sweep from [start] to [end] on one axis, moved away from [end] by the
   * distance [end] lies outside `[windowMin, windowMax]` (less its inset), but not past `[boundMin,
   * boundMax]` (less its inset) and never moved toward [end].
   */
  private fun shiftedStart(
    start: Float,
    end: Float,
    boundMin: Float,
    boundMax: Float,
    windowMin: Float,
    windowMax: Float,
  ): Float {
    val inset = WINDOW_EDGE_INSET_PX
    if (end < windowMin + inset) {
      val cut = windowMin + inset - end
      val limit = boundMax - inset
      return if (limit > start) minOf(start + cut, limit) else start
    }
    if (end > windowMax - inset) {
      val cut = end - (windowMax - inset)
      val limit = boundMin + inset
      return if (limit < start) maxOf(start - cut, limit) else start
    }
    return start
  }

  /**
   * [gesture] with its end point moved inside [window], [WINDOW_EDGE_INSET_PX] from its edges, or
   * `null` when what is left moves less than [MIN_SWIPE_PIXELS]. The start point is a point of the
   * target, inside the window already.
   */
  fun clampToWindow(gesture: Gesture, window: PxRect): Gesture? {
    val endX = clampInto(gesture.endX, window.left, window.right, WINDOW_EDGE_INSET_PX)
    val endY = clampInto(gesture.endY, window.top, window.bottom, WINDOW_EDGE_INSET_PX)
    if (hypot(endX - gesture.startX, endY - gesture.startY) < MIN_SWIPE_PIXELS) return null
    return Gesture(gesture.startX, gesture.startY, endX, endY)
  }

  /** How far inside the window's edges a gesture's end point stays, in pixels. */
  const val WINDOW_EDGE_INSET_PX: Float = 1f

  /**
   * Returns a drag starting at [DragSpec.from] of [resolved] and moving by `(dxDp, dyDp)` in
   * density-independent pixels (or by [DragSpec.dyRows] heights of the target's list item, past the
   * touch slop), in screen pixels, its end point clamped into the window however short that leaves
   * it: a finger stops at the edge of the screen, and an end point past it is a gesture no user can
   * make. With [DragOrigin.CONTAINER] the anchor is taken in [ResolvedTarget.itemBounds]
   * ([containerPoint]), mirrored in a right-to-left layout.
   */
  fun drag(resolved: ResolvedTarget, drag: DragSpec): Gesture {
    val density = resolved.windowRoot.resources.displayMetrics.density
    val start =
      when (drag.origin) {
        DragOrigin.TARGET -> resolved.point(drag.from)
        DragOrigin.CONTAINER -> {
          val isRtl = resolved.windowRoot.layoutDirection == View.LAYOUT_DIRECTION_RTL
          containerPoint(resolved.bounds, resolved.itemBounds, drag.from, drag.fx, isRtl)
        }
      }
    // A move by rows is the move the app sees: toolkits start a drag only after the touch slop
    // (ViewConfiguration, the same for both), so the finger moves that much more.
    val slop = ViewConfiguration.get(resolved.windowRoot.context).scaledTouchSlop.toFloat()
    val dy =
      drag.dyRows?.let { rows -> rows * resolved.itemBounds.height + rows.sign * slop }
        ?: (drag.dyDp * density)
    val gesture = Gesture(start.x, start.y, start.x + drag.dxDp * density, start.y + dy)
    // A finger stops at the edge of the screen, also when what is left inside it is short.
    val window = windowBounds(resolved)
    return Gesture(
      gesture.startX,
      gesture.startY,
      clampInto(gesture.endX, window.left, window.right, WINDOW_EDGE_INSET_PX),
      clampInto(gesture.endY, window.top, window.bottom, WINDOW_EDGE_INSET_PX),
    )
  }

  /**
   * The start point of a [DragOrigin.CONTAINER] drag, in screen pixels: at the vertical center of
   * the target's [item] bounds (the row it names), and horizontally at the fraction [fx] of
   * [container]'s width from its left edge, or without [fx] at [anchor] in [container] as
   * [ResolvedTarget.point] places it in a target: [Anchor.START] and [Anchor.END] are the leading
   * and trailing edges, which [isRtl] (a right-to-left layout) puts on the right and the left.
   */
  fun containerPoint(
    item: PxRect,
    container: PxRect,
    anchor: Anchor,
    fx: Float?,
    isRtl: Boolean = false,
  ): PxPoint {
    val y = (item.top + item.bottom) / 2f
    val leading = ResolvedTarget.ANCHOR_INSET_FRACTION
    val trailing = 1f - ResolvedTarget.ANCHOR_INSET_FRACTION
    val f =
      fx
        ?: when (anchor) {
          Anchor.CENTER -> 0.5f
          Anchor.START -> if (isRtl) trailing else leading
          Anchor.END -> if (isRtl) leading else trailing
        }
    return PxPoint(container.left + container.width * f, y)
  }

  /**
   * Dispatches a complete touch gesture on [windowRoot] from `(startX, startY)` to `(endX, endY)`
   * in window coordinates. Held ([GestureRelease.HELD]), it holds for [HOLD_FRAMES] frames before
   * calling [onCaptureHeld] and releasing with `ACTION_UP`; flung ([GestureRelease.FLING]), it
   * releases at its last move, and [onCaptureHeld] is not called. The first move, one frame after
   * `ACTION_DOWN`, goes `ViewConfiguration.getScaledTouchSlop() + 1` px along the gesture, and the
   * interpolation goes on from its first point past it ("Start past the touch slop" above).
   * [onMove] runs after each moving `ACTION_MOVE` (not the held ones), with the gesture's down
   * time.
   */
  fun performGesture(
    windowRoot: View,
    startX: Float,
    startY: Float,
    endX: Float,
    endY: Float,
    advanceFrame: (Long) -> Unit,
    release: GestureRelease = GestureRelease.HELD,
    onMove: (downTime: Long) -> Unit = {},
    onCaptureHeld: () -> Unit = {},
  ) {
    val downTime = SystemClock.uptimeMillis()
    dispatch(windowRoot, downTime, downTime, MotionEvent.ACTION_DOWN, startX, startY)

    val distance = hypot(endX - startX, endY - startY)
    val pastSlop = ViewConfiguration.get(windowRoot.context).scaledTouchSlop + 1f
    // The finger starts at rest: its first move lands just past the touch slop (docs/
    // touch_dispatch.md, "Gesture shape"). A gesture no longer than that has no such move.
    val slopMove = distance > pastSlop
    if (slopMove) {
      advanceFrame(FRAME_DURATION_MS)
      val eventTime = SystemClock.uptimeMillis()
      // Along the unit vector, so that an axis-aligned move is exactly `pastSlop` long: a View
      // compares whole pixels (`(int) ev.getY()`).
      val cx = startX + (endX - startX) / distance * pastSlop
      val cy = startY + (endY - startY) / distance * pastSlop
      dispatch(windowRoot, downTime, eventTime, MotionEvent.ACTION_MOVE, cx, cy)
      onMove(downTime)
    }

    val steps = if (release == GestureRelease.FLING) FLING_STEPS else SWIPE_STEPS
    for (step in 1..steps) {
      val fraction = step.toFloat() / steps
      // A point of the interpolation that the move past the slop already reached would hold the
      // finger or move it back.
      if (slopMove && distance * fraction <= pastSlop) continue
      advanceFrame(FRAME_DURATION_MS)
      val cx = startX + (endX - startX) * fraction
      val cy = startY + (endY - startY) * fraction
      val eventTime = SystemClock.uptimeMillis()
      dispatch(windowRoot, downTime, eventTime, MotionEvent.ACTION_MOVE, cx, cy)
      onMove(downTime)
    }

    if (release == GestureRelease.FLING) {
      val upTime = SystemClock.uptimeMillis()
      dispatch(windowRoot, downTime, upTime, MotionEvent.ACTION_UP, endX, endY)
      advanceFrame(FRAME_DURATION_MS)
      return
    }

    for (hold in 0 until HOLD_FRAMES) {
      advanceFrame(FRAME_DURATION_MS)
      val eventTime = SystemClock.uptimeMillis()
      dispatch(windowRoot, downTime, eventTime, MotionEvent.ACTION_MOVE, endX, endY)
    }

    onCaptureHeld()

    val upTime = SystemClock.uptimeMillis()
    dispatch(windowRoot, downTime, upTime, MotionEvent.ACTION_UP, endX, endY)
    advanceFrame(FRAME_DURATION_MS)
  }

  private fun clampInto(value: Float, min: Float, max: Float, inset: Float = 1f): Float =
    if (max - min <= 2f * inset) (min + max) / 2f else value.coerceIn(min + inset, max - inset)

  /**
   * A `MotionEvent` of one finger on the touch screen, as a device sends it: pointer 0 with tool
   * type `TOOL_TYPE_FINGER`, source `SOURCE_TOUCHSCREEN`. The short `MotionEvent.obtain(downTime,
   * eventTime, action, x, y, metaState)` leaves the tool type `TOOL_TYPE_UNKNOWN`, which Compose
   * reads as `PointerType.Unknown`: what answers touch only then ignores it (the long press of a
   * Material 3 `TooltipBox`, the minimum touch target that Compose adds around a small clickable).
   * Pressure and size are `1`, as the short `obtain` sets them.
   */
  private fun fingerEvent(
    downTime: Long,
    eventTime: Long,
    action: Int,
    x: Float,
    y: Float,
  ): MotionEvent {
    val properties =
      MotionEvent.PointerProperties().apply {
        id = 0
        toolType = MotionEvent.TOOL_TYPE_FINGER
      }
    val coords =
      MotionEvent.PointerCoords().apply {
        this.x = x
        this.y = y
        pressure = 1f
        size = 1f
      }
    return MotionEvent.obtain(
      downTime,
      eventTime,
      action,
      /* pointerCount= */ 1,
      arrayOf(properties),
      arrayOf(coords),
      /* metaState= */ 0,
      /* buttonState= */ 0,
      /* xPrecision= */ 1f,
      /* yPrecision= */ 1f,
      /* deviceId= */ 0,
      /* edgeFlags= */ 0,
      InputDevice.SOURCE_TOUCHSCREEN,
      /* flags= */ 0,
    )
  }

  private fun dispatch(
    windowRoot: View,
    downTime: Long,
    eventTime: Long,
    action: Int,
    x: Float,
    y: Float,
  ) {
    val event = fingerEvent(downTime, eventTime, action, x, y)
    // When the app's touch handling throws, the exception goes on to the caller, and the event
    // still goes back to the pool.
    try {
      // The window's touch handlers are the app's code (AppExceptions).
      val unused = AppExceptions.app { windowRoot.dispatchTouchEvent(event) }
    } finally {
      event.recycle()
    }
  }
}
