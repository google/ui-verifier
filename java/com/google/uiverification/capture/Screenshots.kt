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
import android.graphics.Color
import android.view.View
import android.view.WindowManager
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Where the screenshots of a trace go ([TraceRunner.run], implemented with PNG files by
 * `VerifierCapture` in the test kit).
 *
 * The runner hands over each screenshot as soon as it is taken, so that a suite never holds more
 * than one screen of pixels; the sink stores it (for example as a PNG next to the captures) and
 * returns the relative path string that the trace records (`TraceCapture.initialScreenshot`,
 * `StepCapture.screenshot`).
 */
fun interface ScreenshotSink {
  /**
   * Stores [image], the screen of trace [trace] after its step [step] settled (its initial screen
   * when [step] is `null`), or one of its frames when [frame] names it (`f03`: the fourth frame
   * while the step settled; `g01`: the second frame while its gesture was held down). The caller
   * recycles [image] afterwards.
   *
   * @return the stored screenshot's path relative to the profile's capture directory (using `/`
   *   separators, as recorded in `traces.json` and passed back to [discard] if the frame is later
   *   dropped).
   */
  fun write(trace: String, step: Int?, frame: String?, image: Bitmap): String

  /**
   * Removes the screenshot at [path] (a relative path returned by [write]) when the capture does
   * not keep it, such as a sampled frame dropped after settling. By default nothing is removed.
   */
  fun discard(path: String) {}
}

/**
 * Screenshots of a settled screen, for visual inspection and side-by-side HTML reports
 * (docs/screenshots.md).
 *
 * **When.** Only after [ScreenSettle] returned `true`, and after the state capture of the same
 * moment: the settle has drawn every window until nothing asks for a layout or a draw, so the draw
 * of the screenshot finds nothing pending and changes nothing. A screenshot taken before settling
 * would start, with its own draw, the animations that Compose starts while it measures
 * (`animateContentSize`, `animateItem`), and show their first frame: the screen before the action
 * (docs/capture_timing.md, "Why settle draws"). A step that did not settle gets no screenshot.
 *
 * **What.** Every window of the screen ([ScreenWindows]), lowest first, each drawn by its root View
 * into one bitmap of the display's size at the window's screen position, so a dialog, a bottom
 * sheet, or a popup is on the screenshot where the capture placed it. Before a window that dims
 * what is behind it ([WindowManager.LayoutParams.FLAG_DIM_BEHIND]), the screen drawn so far is
 * darkened by its `dimAmount`, as the window manager does. The framework's text toolbar is drawn
 * too: the screenshot shows what the user sees, while the state capture leaves the toolbar out.
 *
 * **How.** The windows are drawn in software with Robolectric's native graphics, which the capture
 * requires anyway. Not drawn: what only the RenderThread draws on a device (elevation shadows, the
 * hardware ripple), the status and navigation bars, and the soft keyboard.
 *
 * Screenshots never decide anything: the diff reads none of them (overview.md, "Verification
 * Scope"), so pixels that differ between toolkits or library versions cannot make a check flaky.
 */
object Screenshots {

  /**
   * Draws the windows of the screen of [root] into a new bitmap of the display's size, or of the
   * windows' extent when that is larger, or returns `null` when no window has a size.
   */
  @SuppressLint("UseKtx") // Avoids core-ktx: this code is compiled into each evaluated app.
  fun render(root: View): Bitmap? {
    val windows = ScreenWindows.of(root)
    val metrics = root.resources.displayMetrics
    var width = metrics.widthPixels
    var height = metrics.heightPixels
    var drawable = false
    for (window in windows) {
      if (window.root.width <= 0 || window.root.height <= 0) continue
      drawable = true
      width = max(width, window.offsetX + window.root.width)
      height = max(height, window.offsetY + window.root.height)
    }
    if (!drawable || width <= 0 || height <= 0) return null
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    // What a device shows where no window draws.
    canvas.drawColor(Color.BLACK)
    try {
      for (window in windows) {
        val top = window.root
        if (top.width <= 0 || top.height <= 0) continue
        val params = window.params
        if (params != null && params.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND != 0) {
          val alpha = (params.dimAmount.coerceIn(0f, 1f) * 255f).roundToInt()
          canvas.drawColor(Color.argb(alpha, 0, 0, 0))
        }
        val save = canvas.save()
        canvas.translate(window.offsetX.toFloat(), window.offsetY.toFloat())
        // The draw runs the app's code (AppExceptions).
        AppExceptions.app { top.draw(canvas) }
        canvas.restoreToCount(save)
      }
    } catch (e: Throwable) {
      // A draw that throws would otherwise leave the pixels of the bitmap allocated.
      bitmap.recycle()
      throw e
    }
    return bitmap
  }

  /**
   * A file name for [trace] in a path: its ASCII letters, digits, `.`, `-`, and `_`, every other
   * character replaced by `_`; `_` alone for an empty or dot-only name, which names no directory.
   */
  fun fileName(trace: String): String {
    val safe = buildString {
      for (c in trace) {
        val kept = (c.isLetterOrDigit() && c.code < 128) || c == '.' || c == '-' || c == '_'
        append(if (kept) c else '_')
      }
    }
    return if (safe.isEmpty() || safe.all { it == '.' }) "_" else safe
  }

  /** The directory of the screenshots under a profile's capture directory. */
  const val DIRECTORY = "screenshots"

  /** The file name, without extension, of a trace's initial screenshot. */
  const val INITIAL = "initial"

  /** The name of frame [index] while a step settles: `f00`, `f01`... */
  fun settleFrame(index: Int): String = "f" + index.toString().padStart(2, '0')

  /** The name of frame [index] while a step's gesture is down: `g00`, `g01`... */
  fun gestureFrame(index: Int): String = "g" + index.toString().padStart(2, '0')
}
