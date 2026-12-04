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
import android.view.Gravity
import android.view.WindowManager
import com.google.uiverification.capture.view.ViewCapture

/**
 * Where a touch at a screen point goes, as the window manager decides it (docs/touch_dispatch.md,
 * "Decision").
 *
 * @property window the window that receives the touch.
 * @property inside whether the point is inside [window]; `false` when [window] is touch-modal and
 *   receives the touch as an outside touch.
 * @property watchers the windows above [window] that do not contain the point and watch outside
 *   touches (`FLAG_WATCH_OUTSIDE_TOUCH`); each gets one `ACTION_OUTSIDE` first.
 */
internal class TouchRoute(
  val window: ScreenWindow,
  val inside: Boolean,
  val watchers: List<ScreenWindow>,
)

/**
 * Routes a touch over the windows of a screen with one rule, from the top window down: a window
 * with `FLAG_NOT_TOUCHABLE` is skipped; the first window that contains the point gets the touch; a
 * touch-modal window (neither `FLAG_NOT_TOUCH_MODAL` nor `FLAG_NOT_FOCUSABLE`) that does not
 * contain the point gets it instead, at outside coordinates; a touchable window above the target
 * that does not contain the point and watches outside touches gets `ACTION_OUTSIDE`. No node inside
 * a window is looked at: what the touch does inside the window is decided by its Views and Compose
 * content.
 */
internal object TouchRouter {

  /** Returns where a touch at `(x, y)` in screen pixels goes, or `null` if no window takes it. */
  fun route(windows: List<ScreenWindow>, x: Float, y: Float): TouchRoute? {
    val watchers = ArrayList<ScreenWindow>()
    for (i in windows.size - 1 downTo 0) {
      val window = windows[i]
      val flags = window.params?.flags ?: 0
      if (flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE != 0) continue
      if (PxPoint(x, y) in window) return TouchRoute(window, inside = true, watchers)
      if (isTouchModal(flags)) return TouchRoute(window, inside = false, watchers)
      if (flags and WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH != 0) watchers.add(window)
    }
    return null
  }

  /**
   * Whether the route of a touch to a node of the window [targetIndex] is unknown
   * ([ActionExecutor.UNKNOWN_WINDOW_PLACEMENT]): without
   * `robolectric.windowManager.useRequestedSize`, Robolectric places a window at its `x` and `y`
   * and ignores its gravity, so a floating window above the target whose position comes from its
   * gravity is not where a device puts it, and the touch may hit it on a device and miss it here,
   * or the other way around (docs/touch_dispatch.md, "Window placement").
   */
  fun hasUnknownPlacement(windows: List<ScreenWindow>, targetIndex: Int): Boolean {
    if (ViewCapture.windowsAtRequestedSize()) return false
    for (window in windows) {
      if (window.index <= targetIndex) continue
      val flags = window.params?.flags ?: 0
      if (flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE != 0) continue
      if (!placedLikeADevice(window)) return true
    }
    return false
  }

  /**
   * Whether Robolectric's frame of [window] without `useRequestedSize` is the frame a device gives
   * it: on each axis the window fills the display, or its gravity puts it at the start, where its
   * `x` and `y` count from.
   */
  @SuppressLint("RtlHardcoded") // Gravity.getAbsoluteGravity resolves START/END into LEFT/RIGHT.
  private fun placedLikeADevice(window: ScreenWindow): Boolean {
    val params = window.params ?: return true
    val metrics = window.root.resources.displayMetrics
    val gravity = Gravity.getAbsoluteGravity(params.gravity, window.root.layoutDirection)
    val horizontal = gravity and Gravity.HORIZONTAL_GRAVITY_MASK
    val vertical = gravity and Gravity.VERTICAL_GRAVITY_MASK
    val fillsWidth = window.root.width >= metrics.widthPixels
    val fillsHeight = window.root.height >= metrics.heightPixels
    val startX = horizontal == Gravity.NO_GRAVITY || horizontal == Gravity.LEFT
    val startY = vertical == Gravity.NO_GRAVITY || vertical == Gravity.TOP
    return (fillsWidth || startX) && (fillsHeight || startY)
  }

  private fun isTouchModal(flags: Int): Boolean =
    flags and WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL == 0 &&
      flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE == 0

  private operator fun ScreenWindow.contains(point: PxPoint): Boolean =
    point.x >= offsetX &&
      point.x < offsetX + root.width &&
      point.y >= offsetY &&
      point.y < offsetY + root.height
}
