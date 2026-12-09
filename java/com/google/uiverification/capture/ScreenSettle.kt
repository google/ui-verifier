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

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.compositionContext

/**
 * Brings a screen to the state it shows after its latest change, so that it can be captured.
 *
 * Waiting until the main looper is idle runs recomposition and animations, but not always layout:
 * Compose lays out a change that does not resize its host (a new text in a fixed-size field, a
 * label that moves) inside `dispatchDraw` of the host, and only calls `invalidate()` to ask for it.
 * Robolectric never runs a draw traversal, so the change is never laid out and a capture shows the
 * old text or an old position. Drawing the window in software runs that draw, and the layout in it.
 * A first draw can schedule more work (for example a value-based text field that updates its state
 * from the new layout), so the screen is drawn until no View asks for a layout or a draw any more.
 *
 * Every View that changes calls `invalidate()` or `requestLayout()`, and both mark the ancestors up
 * to the window's root View ([View.isDirty], [View.isLayoutRequested]), so the root's flags tell
 * whether anything is pending. A Compose state change marks no View until it is recomposed, so the
 * recomposers of the windows are also asked whether they have work pending (
 * [Recomposer.hasPendingWork]), after the state changes made outside a composition (by a text probe
 * or a click handler) are sent to them ([Snapshot.sendApplyNotifications]) rather than left for
 * Compose to send later. A recomposition that never runs, for example because Compose's main thread
 * dispatcher is stuck after an earlier Robolectric test in the same JVM, then makes the screen not
 * settled instead of captured stale. A screen is every window of the activity ([ScreenWindows]): a
 * dialog or a popup has a root View of its own, which is drawn and checked like the activity's, and
 * the windows are listed again on each pass, since a draw can show a new one. `ScreenSettleTest`
 * checks this against the drawn pixels.
 */
object ScreenSettle {

  /**
   * Draws every window of the screen of [root] until all are settled, and returns whether they are.
   *
   * Each pass runs [idle], draws the root View of each window into a bitmap of its full size, runs
   * [idle] again, and checks the flags of every root. The bitmap must be full size: a smaller
   * canvas skips the Views outside it, which then stay stale. The drawing is a software rendering
   * and changes nothing but what is pending.
   *
   * @param idle waits until the main looper is idle, for example
   * `shadowOf(Looper.getMainLooper()).idle()` under Robolectric. It must also run the clock that
   * drives the screen's animations: under a `ComposeTestRule`, Compose animations run on the rule's
   * clock, so pass the rule's `waitForIdle` (see docs/capture_timing.md). A Compose `Popup` needs
   * the rule's clock too: it watches its anchor on every frame with an animation that never ends,
   * which Robolectric's unbounded `idle()` never returns from. Without a rule, use [settleBounded],
   * which cannot hang on an endless animation.
   * @return `false` if the screen still had pending work after [maxPasses] passes, for example a
   * View that asks for a draw whenever it is drawn; a capture of it is not reliable.
   */
  fun settle(root: View, idle: () -> Unit, maxPasses: Int = MAX_PASSES): Boolean =
    settlePasses(root, idle, maxPasses, stillPending = { false })

  /**
   * Settles like [settle], with an idle that runs at most [maxFrames] frames each time it is
   * called, so that a screen with an endless animation gives `false` in bounded time instead of an
   * idle that never returns.
   *
   * Each idle runs [idleAtCurrentTime], then, while [framePending] says that a frame is requested,
   * [advanceFrame], a draw of every window that asks for one, and [idleAtCurrentTime] again, at
   * most [maxFrames] times. The draw is the one a device makes in each frame: an animation that a
   * View runs in its own draw (the fade of scroll bars, which asks for a draw each time it is drawn
   * until its time is up) moves one frame per draw, and would otherwise move one frame per pass and
   * not end within the passes. A pass is the one of [settle], and it ends the settling only when
   * every window is settled and no frame is requested after its last idle: an animation that still
   * asks for frames has not ended, also when its frames change nothing that marks a View, such as
   * the frame loop with which a Compose `Popup` watches its anchor. So a finite animation goes on
   * across the idles and passes until it ends, even when the windows are clean while it runs.
   *
   * The settling runs at most [maxPasses] passes of two idles each, so it runs at most two times
   * [maxPasses] times [maxFrames] frames: 600 frames with the defaults, 10 seconds at 60 frames a
   * second. An animation that is longer, or endless, gives `false` after them.
   *
   * **A screen that no longer changes.** Frames that are still requested do not always change the
   * screen: under Robolectric the ripple of a menu item in a popup that closed before a frame drew
   * it asks for frames for about 7 seconds and draws nothing. Running such frames moves the clock,
   * and an app timer then fires inside the settling (a snackbar that times out after 5 seconds
   * disappears before the capture), on both screens. So once an idle has ended with a frame still
   * requested, the later idles also watch the screen: the same windows, at the same places and
   * sizes, none asking for a layout, no composition with work pending, and every window that asks
   * for a draw drawing the same pixels as before (a window that does not ask draws what it drew). A
   * composition with work pending (a Compose animation, or a frame loop such as the one with which
   * a Compose `Popup` watches its anchor) is never taken as unchanged: a Compose host does not mark
   * its window when its content draws differently, so its pixels would not show the change. When
   * that holds for [STABLE_FRAMES] consecutive frames, the screen no longer changes, and the idle
   * ends as if no frame were requested; the step is settled, also when a View still marks itself
   * dirty in each draw, as long as what it draws does not change. The first idle never watches, so
   * a screen that stops asking for frames within it costs no capture, and an idle that runs no
   * frame is unchanged: tasks that the app delays without asking for a frame (a debounce) are still
   * not waited for.
   *
   * Under Robolectric (`LooperMode.PAUSED`) without a `ComposeTestRule`, pause
   * `ShadowChoreographer` around the call, so that a frame request does not move the clock by
   * itself, and pass `shadowOf(Looper.getMainLooper()).idleFor(Duration.ZERO)`,
   * `idleFor(ShadowChoreographer.getFrameDelay())`, and
   * `ShadowChoreographer.getNextVsyncTimeNanos() > 0` (see docs/capture_timing.md).
   *
   * @param idleAtCurrentTime runs the tasks already due, without advancing the clock.
   * @param advanceFrame advances the clock by one frame and runs what becomes due.
   * @param framePending whether a frame is requested and has not run yet.
   * @return `true` if, after a pass, every window is settled and no frame is requested; `false` if
   * that is not so after [maxPasses] passes.
   */
  fun settleBounded(
    root: View,
    idleAtCurrentTime: () -> Unit,
    advanceFrame: () -> Unit,
    framePending: () -> Boolean,
    maxFrames: Int = MAX_IDLE_FRAMES,
    maxPasses: Int = MAX_PASSES,
  ): Boolean {
    var pending = false
    // Whether an idle has ended with a frame still requested: from then on, idles watch the screen.
    var watch = false
    // Whether the last idle ended on a screen that no longer changes.
    var lastStable = false
    val idle = {
      idleAtCurrentTime()
      var frames = 0
      var previous: List<WindowPicture>? = null
      var unchanged = 0
      var stable = false
      // The pixels each window drew in its last draw of this idle, while watching.
      val drawn = HashMap<View, IntArrayKey>()
      while (frames < maxFrames && framePending()) {
        advanceFrame()
        // A device draws the windows that asked for a draw in each frame; Robolectric's frame
        // only lays them out. An animation that a View runs in its own draw, such as the fade of
        // its scroll bars, asks for the next frame each time it is drawn, so it runs only if
        // every frame draws. While watching, the same draw also gives the window's pixels; a
        // window that does not ask for a draw draws what it drew last, so no draw is added.
        for (window in ScreenWindows.of(root)) {
          if (!window.root.isDirty) continue
          if (watch) drawn[window.root] = IntArrayKey(drawPixels(window.root))
          else draw(window.root)
        }
        idleAtCurrentTime()
        frames++
        if (watch) {
          val current = picture(root, drawn)
          unchanged = if (current != null && current == previous) unchanged + 1 else 0
          previous = current
          if (unchanged >= STABLE_FRAMES) {
            stable = true
            break
          }
        }
      }
      // An idle that runs no frame leaves a screen that no longer changed as it was.
      lastStable = stable || (frames == 0 && lastStable)
      pending = !stable && framePending()
      if (pending) watch = true
    }
    return settlePasses(
      root,
      idle,
      maxPasses,
      stillPending = { pending },
      unchanged = { lastStable },
    )
  }

  /**
   * Advances the virtual clock by [durationMs] milliseconds in frame steps, drawing dirty windows
   * and idling after each frame, then flushes layout and drawing at the resulting timestamp without
   * moving the clock further ([settleHeld]).
   *
   * Used in Compose-to-Compose regression captures for screens with an app-driven infinite loop
   * (for example `LaunchedEffect { while (true) { animatable.animateTo(...) } }`) that never stops
   * requesting frames under [settleBounded]: both sides run on the same virtual clock, so advancing
   * by an equal duration captures both screens at the same animation instant.
   *
   * @return `true` if layout converged at the target timestamp without the clock moving during the
   * final flush.
   */
  fun settleForDuration(
    root: View,
    idleAtCurrentTime: () -> Unit,
    advanceFrame: () -> Unit,
    durationMs: Long,
  ): Boolean {
    require(durationMs in 0L..MAX_SETTLE_DURATION_MS) {
      "durationMs must be in 0..$MAX_SETTLE_DURATION_MS: $durationMs"
    }
    val startMs = SystemClock.uptimeMillis()
    Snapshot.sendApplyNotifications()
    idleAtCurrentTime()
    drawDirtyWindows(root)
    var steps = 0
    val maxSteps = (durationMs / 10L).toInt() + 4
    while (SystemClock.uptimeMillis() - startMs < durationMs && steps < maxSteps) {
      advanceFrame()
      drawDirtyWindows(root)
      Snapshot.sendApplyNotifications()
      idleAtCurrentTime()
      steps++
    }
    return settleHeld(root, idleAtCurrentTime)
  }

  private const val MAX_SETTLE_DURATION_MS = 600_000L

  /**
   * Runs passes of [settle] until every window of the screen of [root] is settled and
   * [stillPending] is `false` after a pass, or [unchanged] says that the pass's last idle ended on
   * a screen that no longer changes, at most [maxPasses] of them, and returns whether that
   * happened.
   */
  private fun settlePasses(
    root: View,
    idle: () -> Unit,
    maxPasses: Int,
    stillPending: () -> Boolean,
    unchanged: () -> Boolean = { false },
  ): Boolean {
    for (pass in 0 until maxPasses) {
      Snapshot.sendApplyNotifications()
      idle()
      for (window in ScreenWindows.of(root)) draw(window.root)
      // A draw can change state too, such as a value-based text field updating its state from the
      // new layout.
      Snapshot.sendApplyNotifications()
      idle()
      // A screen that no longer changes is settled, though a View still marks itself dirty in each
      // draw or a composition still waits for frames (see settleBounded).
      if (unchanged()) return true
      var settled = true
      for (window in ScreenWindows.of(root)) {
        if (window.root.isLayoutRequested ||
            window.root.isDirty ||
            recompositionPending(window.root)
        ) {
          settled = false
          break
        }
      }
      if (settled && !stillPending()) return true
    }
    return false
  }

  /**
   * Returns whether a recomposer that drives a composition in the View tree of [view] has work
   * pending: a recomposition, or a frame that an animation waits for. A window recomposer is the
   * [compositionContext] of the View that Compose installed it on.
   *
   * The walk needs no lock: it runs on the main thread, and so do the recomposers of the windows
   * (Compose's main thread dispatcher) and every change to the View tree, so none of them runs
   * while the walk reads. The only change that can come from another thread is a snapshot write; it
   * reaches a recomposer only through [Snapshot.sendApplyNotifications], which each pass calls
   * before its idle, or through a main thread task, which runs in the next idle. A write that lands
   * after the walk is therefore seen by the next pass, or, after the last pass, by the next settle.
   */
  private fun recompositionPending(view: View): Boolean {
    val recomposer = view.compositionContext as? Recomposer
    if (recomposer != null && recomposer.hasPendingWork) return true
    if (view is ViewGroup) {
      for (index in 0 until view.childCount) {
        if (recompositionPending(view.getChildAt(index))) return true
      }
    }
    return false
  }

  /**
   * Settles the layout and drawing of every window of the screen of [root] while a pointer is held
   * down, without advancing [SystemClock.uptimeMillis].
   *
   * During a held gesture (a mid-swipe or mid-drag capture), advancing the virtual clock would
   * misfire long-press timers (`ViewConfiguration.getLongPressTimeout`) or decay gesture velocity.
   * Each pass runs [idleAtCurrentTime], lays out each window whose root has a View layout pending (
   * [layOutWindow]), draws the root View of each window in software (which runs Compose
   * `dispatchDraw` and `measureAndLayout` synchronously at the current timestamp), and runs
   * [idleAtCurrentTime] again. It stops early as soon as no window requests a layout or a draw, or
   * after [MAX_PASSES] passes if no window has [View.isLayoutRequested] (since a pressed drawable
   * may stay dirty while its animation clock is paused). If [SystemClock.uptimeMillis] changes at
   * any point, `settleHeld` returns `false`.
   *
   * A View layout requested by the last `ACTION_MOVE` runs on a device in the next frame, while the
   * finger is still down; Robolectric runs it only in a frame, which needs the clock to move. A
   * `SwipeRefreshLayout` that pulls its spinner on its own touch events (not through nested
   * scrolling, as it does over a Compose list) requests one on every move, held ones included
   * (`View.bringToFront`), so without that layout the held screen never settled.
   *
   * Under Robolectric (`LooperMode.PAUSED`),
   * `shadowOf(Looper.getMainLooper()).idleFor(Duration.ZERO)` alone is not enough when a pressed
   * `RippleDrawable` or Compose `RippleHostView` is drawn: when `ShadowChoreographer.isPaused()` is
   * `false` (the default), every `scheduleVsync()` call in `ShadowDisplayEventReceiver`
   * synchronously advances `ShadowSystemClock` by 15 ms and posts `MSG_DO_FRAME` with zero delay,
   * which `idleFor(Duration.ZERO)` drains across all 469 ripple frames (7,035 ms). Callers under
   * Robolectric must therefore hold `ShadowChoreographer.setPaused(true)` around `settleHeld` and
   * pass `shadowOf(Looper.getMainLooper()).idleFor(Duration.ZERO)` as [idleAtCurrentTime].
   *
   * @param idleAtCurrentTime drains tasks already due at the current [SystemClock.uptimeMillis]
   * without advancing the clock.
   * @return `true` if no window has [View.isLayoutRequested] after settling and
   * [SystemClock.uptimeMillis] did not change; `false` otherwise.
   */
  fun settleHeld(root: View, idleAtCurrentTime: () -> Unit): Boolean {
    val startTime = SystemClock.uptimeMillis()
    for (pass in 0 until MAX_PASSES) {
      Snapshot.sendApplyNotifications()
      idleAtCurrentTime()
      if (SystemClock.uptimeMillis() != startTime) return false
      for (window in ScreenWindows.of(root)) {
        if (window.root.isLayoutRequested) layOutWindow(window.root)
      }
      for (window in ScreenWindows.of(root)) draw(window.root)
      Snapshot.sendApplyNotifications()
      idleAtCurrentTime()
      if (SystemClock.uptimeMillis() != startTime) return false
      var clean = true
      for (window in ScreenWindows.of(root)) {
        if (window.root.isLayoutRequested ||
            window.root.isDirty ||
            recompositionPending(window.root)
        ) {
          clean = false
          break
        }
      }
      if (clean) return true
    }
    for (window in ScreenWindows.of(root)) {
      if (window.root.isLayoutRequested) return false
    }
    return SystemClock.uptimeMillis() == startTime
  }

  /**
   * Measures and lays out the root View [top] of a window in its current window size, as the
   * traversal of a frame does: the root is measured with the spec that `ViewRootImpl` gives for its
   * layout parameters (`MATCH_PARENT`: exactly the window's size; `WRAP_CONTENT`: at most the
   * window's size; a fixed size: exactly that size) and laid out at its place. The window itself is
   * not resized, which a device may do after the frame for a `WRAP_CONTENT` window whose content
   * grew.
   */
  private fun layOutWindow(top: View) {
    if (top.width <= 0 || top.height <= 0) return
    val params = top.layoutParams
    top.measure(
      rootMeasureSpec(top.width, params?.width ?: ViewGroup.LayoutParams.MATCH_PARENT),
      rootMeasureSpec(top.height, params?.height ?: ViewGroup.LayoutParams.MATCH_PARENT),
    )
    top.layout(top.left, top.top, top.left + top.measuredWidth, top.top + top.measuredHeight)
  }

  /** The measure spec of a window's root along one axis, as `ViewRootImpl.getRootMeasureSpec`. */
  private fun rootMeasureSpec(windowSize: Int, dimension: Int): Int =
    when (dimension) {
      ViewGroup.LayoutParams.MATCH_PARENT ->
        View.MeasureSpec.makeMeasureSpec(windowSize, View.MeasureSpec.EXACTLY)
      ViewGroup.LayoutParams.WRAP_CONTENT ->
        View.MeasureSpec.makeMeasureSpec(windowSize, View.MeasureSpec.AT_MOST)
      else -> View.MeasureSpec.makeMeasureSpec(dimension, View.MeasureSpec.EXACTLY)
    }

  /**
   * Draws every window of the screen of [root] that asks for a draw, as a device does in each frame
   * and as [settleBounded] does between its frames.
   */
  internal fun drawDirtyWindows(root: View) {
    for (window in ScreenWindows.of(root)) {
      if (window.root.isDirty) draw(window.root)
    }
  }

  /**
   * Whether the screen of [root] has nothing pending: no window asks for a layout or a draw, and no
   * composition of its windows has work pending.
   */
  internal fun quiet(root: View): Boolean {
    for (window in ScreenWindows.of(root)) {
      if (window.root.isLayoutRequested || window.root.isDirty) return false
      if (recompositionPending(window.root)) return false
    }
    return true
  }

  private fun draw(top: View) {
    if (top.width <= 0 || top.height <= 0) return
    @SuppressLint("UseKtx") // Avoids a core-ktx dependency: compiled into the app under test.
    val bitmap = Bitmap.createBitmap(top.width, top.height, Bitmap.Config.ARGB_8888)
    top.draw(Canvas(bitmap))
    bitmap.recycle()
  }

  private const val MAX_PASSES = 5

  /**
   * Consecutive frames in which the screen must stay the same, while frames are still requested, to
   * count as no longer changing ([settleBounded]): 32 frames of 16 ms, 512 ms. That is longer than
   * `config_longAnimTime` (500 ms), the longest of the platform's standard animation durations, so
   * a still phase inside or before a standard animation (a start delay, a pause between two
   * animations of a sequence) is shorter, and the screen is not taken as settled in it.
   */
  const val STABLE_FRAMES = 32

  /**
   * One window as [settleBounded] watches it: its place, size, and the pixels of its last draw
   * while watching (`null` until it draws).
   */
  private data class WindowPicture(
    val root: View,
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val pixels: IntArrayKey?,
  )

  /** An [IntArray] compared by its contents. */
  private class IntArrayKey(val values: IntArray) {
    override fun equals(other: Any?): Boolean =
      other is IntArrayKey && values.contentEquals(other.values)

    override fun hashCode(): Int = values.contentHashCode()
  }

  /**
   * The windows of the screen of [root], each with its place, size, and the pixels of its last draw
   * in [drawn], or `null` when a window asks for a layout, which a frame has still to run.
   */
  private fun picture(root: View, drawn: Map<View, IntArrayKey>): List<WindowPicture>? {
    val pictures = ArrayList<WindowPicture>()
    for (window in ScreenWindows.of(root)) {
      val top = window.root
      // A Compose host does not mark its window dirty when its content changes, and its
      // animations run on the composition's clock: while a composition has work pending, the
      // pixels of the window's last draw do not tell whether it changed.
      if (top.isLayoutRequested || recompositionPending(top)) return null
      val location = IntArray(2)
      top.getLocationOnScreen(location)
      pictures.add(WindowPicture(top, location[0], location[1], top.width, top.height, drawn[top]))
    }
    return pictures
  }

  /** Draws [top] as [draw] does and returns its pixels. */
  private fun drawPixels(top: View): IntArray {
    if (top.width <= 0 || top.height <= 0) return IntArray(0)
    @SuppressLint("UseKtx") // Avoids a core-ktx dependency: compiled into the app under test.
    val bitmap = Bitmap.createBitmap(top.width, top.height, Bitmap.Config.ARGB_8888)
    top.draw(Canvas(bitmap))
    val pixels = IntArray(top.width * top.height)
    bitmap.getPixels(pixels, 0, top.width, 0, 0, top.width, top.height)
    bitmap.recycle()
    return pixels
  }

  /** Frames that one idle of [settleBounded] runs at most: about a second at 60 frames a second. */
  const val MAX_IDLE_FRAMES = 60
}
