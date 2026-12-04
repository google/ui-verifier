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

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.View
import android.view.Window

/** Reads what a window shows, for Robolectric tests that check drawn pixels. */
object WindowPixels {
  /**
   * Returns what [window] shows in [view]'s area, read with `PixelCopy`: what `captureToImage` of a
   * Compose root returns. Before Compose 1.12, `captureToImage` first waits for a frame commit that
   * Robolectric never signals, and times out. The caller lets the screen settle first, for example
   * with `ComposeTestRule.waitForIdle`.
   */
  fun of(window: Window, view: View): Bitmap {
    val origin = IntArray(2).also { view.getLocationInWindow(it) }
    val area = Rect(origin[0], origin[1], origin[0] + view.width, origin[1] + view.height)
    val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
    var result = -1
    PixelCopy.request(window, area, bitmap, { result = it }, Handler(Looper.getMainLooper()))
    TestMainLooper.idle()
    check(result == PixelCopy.SUCCESS) { "PixelCopy failed: $result" }
    return bitmap
  }
}
