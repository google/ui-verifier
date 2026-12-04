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
import android.os.Build
import android.os.IBinder
import android.view.View
import android.view.WindowManager
import android.view.inspector.WindowInspector
import com.google.uiverification.aspect.CaptureWindow
import com.google.uiverification.aspect.PxRect

/**
 * One window of the screen: its root View and where the window is on the screen.
 *
 * @property root the window's root View, for example the `DecorView` of an activity or a dialog, or
 *   the `PopupDecorView` of a popup.
 * @property index the position of the window in z-order, 0 for the lowest window.
 * @property offsetX the x of the window's origin in screen pixels: what to add to a window pixel
 *   position to get its screen pixel position.
 * @property offsetY the same for y.
 * @property params the window's layout parameters, or `null` when its root View carries none.
 */
internal class ScreenWindow(
  val root: View,
  val index: Int,
  val offsetX: Int,
  val offsetY: Int,
  val params: WindowManager.LayoutParams?,
) {
  /** The window as a capture reports it. */
  fun toCaptureWindow(): CaptureWindow {
    val dims = params != null && params.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND != 0
    return CaptureWindow(
      index,
      PxRect.of(offsetX, offsetY, offsetX + root.width, offsetY + root.height),
      params?.type,
      if (dims) params.dimAmount else null,
    )
  }
}

/**
 * Finds the windows of the screen that a View is on.
 *
 * A screen is more than one window as soon as a dialog, a bottom sheet dialog, a popup menu, a
 * dropdown, or a Compose `Dialog`, `Popup`, `DropdownMenu`, or windowed `ModalBottomSheet` is
 * shown: each is a window of its own with its own root View, placed by the window manager. A
 * capture of the activity's window alone would miss what the user is looking at.
 *
 * **Enumeration.** From API 29, [WindowInspector.getGlobalWindowViews] lists the root View of every
 * window the process has added through its `WindowManager`, in the order they were added. It is a
 * public API; the framework's `WindowManagerGlobal` behind it is not. Under Robolectric, a window
 * is added to the same registry by the real `WindowManagerImpl`, so the list holds the activity
 * window, dialogs, and popups of a test (`ScreenWindowsTest`). Below API 29, only the window of the
 * given View is known.
 *
 * **Which windows belong to the screen.** The list is process-wide, and under Robolectric the
 * window of an activity that a test left behind stays attached and visible. The screen of a View is
 * its own window and every window that belongs to the same activity: a window's
 * [WindowManager.LayoutParams.token] is the activity's token for a dialog shown from the activity
 * (the window manager of an activity gives it to every window added without a token), and the
 * window token of the window it is attached to for a popup (`PopupWindow`, a menu, a dropdown, a
 * Compose `Popup`). So a window belongs when its token is the given View's window token, the token
 * of its window parameters, or the window token of a window already found to belong, in list order,
 * since a popup is added after the window it is attached to. A window that is not attached, not
 * visible, or has no size is left out.
 *
 * **Order.** The list is in the order the windows were added, and the window manager stacks windows
 * of the same kind in that order, so for the windows an app shows one after the other (an activity,
 * then a dialog over it, then a dropdown over that) it is the z-order, lowest first. Not modeled:
 * the window manager raises a sub-window (a popup, type in `FIRST_SUB_WINDOW` to `LAST_SUB_WINDOW`)
 * right above the window it is attached to, so a dialog shown while a popup of the activity is open
 * is above the popup, and the list has them the other way around.
 *
 * **Position.** The screen position of a window is the difference between its root View's
 * [View.getLocationOnScreen] and [View.getLocationInWindow], both public. On a device it is the
 * frame the window manager gave the window. Under Robolectric, the window frame is the window's
 * requested `x` and `y` (a popup is where it asked to be, `(50, 300)` in `ScreenWindowsTest`), and
 * gravity is not applied: a dialog that asks to be centered is at `(0, 0)`, with its wrap-content
 * size. Both toolkits' dialogs get the same treatment, but a capture taken so does not place a
 * dialog where a device would. With the system property
 * `robolectric.windowManager.useRequestedSize=true`, Robolectric gives a window its measured size
 * and applies its gravity, as a device does; the capture conditions record which placement a
 * capture had, and touches need it (docs/touch_dispatch.md, "Window placement").
 *
 * **Parameters.** A root View added through a `WindowManager` carries its
 * [WindowManager.LayoutParams] as its layout parameters, which give the window's type and whether
 * it dims what is behind it. They are recorded for reports ([CaptureWindow]), and their flags route
 * touches ([TouchRouter]); the capture decides nothing from them.
 *
 * **What is not a window of the screen.** A `Toast` and the soft keyboard are windows of other
 * processes on a device; under Robolectric a toast is not a View. Windows of another activity of
 * the process are not part of the screen (docs/limitation.md, "Windows").
 *
 * **The framework's text toolbar.** [of] lists it, since it takes touches as any window does, but
 * [isFrameworkTextToolbar] tells it apart so that a capture can leave it out ([ScreenCapture]).
 */
internal object ScreenWindows {

  /**
   * The tag that the framework sets on the content container of its floating text toolbar
   * (`FloatingToolbar.FLOATING_TOOLBAR_TAG`, hidden), so that tests can find the toolbar.
   */
  private const val FLOATING_TOOLBAR_TAG = "floating_toolbar"

  /**
   * Whether [window] is the framework's floating text toolbar (Cut, Copy, Paste, Select all,
   * Autofill...): the popup of a floating `ActionMode`, which an `EditText` opens on a long press
   * or on a tap on its insertion handle, and which Compose's platform `TextToolbar` opens when a
   * focused text field is tapped or its text is selected.
   *
   * It is the framework's UI, not the app's: each toolkit decides on its own when the platform
   * toolbar shows (a tap on a focused legacy `EditText` only moves the cursor; the same tap on a
   * focused Compose text field shows the toolbar), and what it holds depends on the clipboard and
   * the autofill service of the device. A window is the toolbar when it is a sub-window (a type
   * from [WindowManager.LayoutParams.FIRST_SUB_WINDOW] to
   * [WindowManager.LayoutParams.LAST_SUB_WINDOW]; the framework gives it
   * `TYPE_APPLICATION_ABOVE_SUB_PANEL`, which is hidden) and its content holds the framework's
   * toolbar container, the View tagged [FLOATING_TOOLBAR_TAG]. An app popup has no View with that
   * tag. A Compose text context menu drawn as a Compose `Popup` (the new context menu of Compose
   * Foundation) is not the framework toolbar and is not matched.
   */
  fun isFrameworkTextToolbar(window: ScreenWindow): Boolean {
    val type = window.params?.type ?: return false
    if (type < WindowManager.LayoutParams.FIRST_SUB_WINDOW) return false
    if (type > WindowManager.LayoutParams.LAST_SUB_WINDOW) return false
    return window.root.findViewWithTag<View>(FLOATING_TOOLBAR_TAG) != null
  }

  /** Returns the windows of the screen that [view] is on, in z-order, lowest first. */
  fun of(view: View): List<ScreenWindow> {
    val own = view.rootView
    val tokens = HashSet<IBinder>()
    own.windowToken?.let(tokens::add)
    (own.layoutParams as? WindowManager.LayoutParams)?.token?.let(tokens::add)
    val roots = ArrayList<View>()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      for (root in WindowInspector.getGlobalWindowViews()) {
        if (root === own) {
          roots.add(root)
          continue
        }
        val token = (root.layoutParams as? WindowManager.LayoutParams)?.token ?: continue
        if (token !in tokens || !isShown(root)) continue
        roots.add(root)
        root.windowToken?.let(tokens::add)
      }
    }
    if (own !in roots) roots.add(0, own)
    val windows = ArrayList<ScreenWindow>()
    for ((index, root) in roots.withIndex()) {
      val onScreen = IntArray(2)
      val inWindow = IntArray(2)
      root.getLocationOnScreen(onScreen)
      root.getLocationInWindow(inWindow)
      windows.add(
        ScreenWindow(
          root,
          index,
          onScreen[0] - inWindow[0],
          onScreen[1] - inWindow[1],
          root.layoutParams as? WindowManager.LayoutParams,
        )
      )
    }
    return windows
  }

  @SuppressLint("UseKtx") // Avoids a core-ktx dependency: compiled into the app under test.
  private fun isShown(root: View): Boolean =
    root.isAttachedToWindow && root.visibility == View.VISIBLE && root.width > 0 && root.height > 0
}
