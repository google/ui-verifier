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

import android.os.Build
import android.view.View
import android.view.WindowManager
import android.view.inspector.WindowInspector

/**
 * Moves the window focus as the window manager does (docs/touch_dispatch.md, "Window focus").
 *
 * The top window of the screen that can take focus, one without `FLAG_NOT_FOCUSABLE` in its
 * [WindowManager.LayoutParams], has the window focus, and no other window has it. When a dialog, a
 * bottom sheet, or a focusable popup appears, the window below it loses the focus: a View there
 * gets `onWindowFocusChanged(false)`, which ends a press in progress, so the release of a held
 * finger clicks nothing. When the window goes away, the window below gets the focus back. Touches
 * are not moved: a pointer stays with the window that got its `ACTION_DOWN`.
 *
 * Whether a window has the focus is read from [View.hasWindowFocus] of its root, which is the state
 * that the window's `ViewRootImpl` keeps, so a window that already has the state it should have
 * gets nothing, whoever gave it. A change is delivered with [TraceClock.deliverWindowFocus]: in
 * that order, the loss to every window that has the focus and should not, then the gain to the top
 * focusable window, and the delivery runs at the current time.
 */
internal object WindowFocus {

  /**
   * Returns a clock that moves the window focus on the screen of [root] after each advance and idle
   * of [clock], or [clock] itself when it delivers no focus changes. The returned clock delivers
   * none itself, so wrapping it again changes nothing.
   */
  fun following(clock: TraceClock, root: View): TraceClock {
    val deliver = clock.deliverWindowFocus ?: return clock
    val idle = clock.idleAtCurrentTime
    return TraceClock(
      advance = { ms ->
        clock.advance(ms)
        sync(root, deliver, idle)
      },
      idleAtCurrentTime = {
        idle()
        sync(root, deliver, idle)
      },
      drivesComposeTimers = clock.drivesComposeTimers,
      deliverWindowFocus = null,
    )
  }

  /**
   * Gives the window focus to the top focusable window of the screen of [root] and takes it from
   * every other window, with [deliver]; runs [idle] when anything was delivered.
   */
  fun sync(root: View, deliver: (View, Boolean) -> Unit, idle: () -> Unit) {
    val focused = topFocusable(ScreenWindows.of(root))?.root
    var changed = false
    for (window in allWindowRoots(root)) {
      if (window !== focused && window.hasWindowFocus()) {
        deliver(window, false)
        changed = true
      }
    }
    if (focused != null && !focused.hasWindowFocus()) {
      deliver(focused, true)
      changed = true
    }
    if (changed) idle()
  }

  /** The top window that can take the focus (not `FLAG_NOT_FOCUSABLE`), or `null`. */
  fun topFocusable(windows: List<ScreenWindow>): ScreenWindow? {
    for (i in windows.size - 1 downTo 0) {
      val flags = windows[i].params?.flags ?: 0
      if (flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE == 0) return windows[i]
    }
    return null
  }

  /**
   * The root of every attached window of the process, including those that are hidden or belong to
   * another screen, since a device gives the focus to one window only.
   */
  private fun allWindowRoots(root: View): List<View> {
    val roots = ArrayList<View>()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      for (window in WindowInspector.getGlobalWindowViews()) {
        if (window.isAttachedToWindow) roots.add(window)
      }
    }
    if (root.rootView !in roots) roots.add(root.rootView)
    return roots
  }
}
