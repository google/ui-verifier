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

import android.content.Context
import android.view.Window
import com.google.uiverification.aspect.Argb
import com.google.uiverification.testing.WindowPixels

/** Converts [dp] to pixels using this context's display density. */
internal fun Context.dpToPx(dp: Int): Int = (dp * resources.displayMetrics.density).toInt()

/**
 * The horizontal span, in pixels, of the red ink in a hardware rendering of this [Window]. A pixel
 * counts as red ink when `isRed` (`ArgbInk.kt`) holds for it.
 */
internal fun Window.redInkWidth(): Int {
  val bitmap = WindowPixels.of(this, decorView)
  var left = Int.MAX_VALUE
  var right = Int.MIN_VALUE
  for (y in 0 until bitmap.height) {
    for (x in 0 until bitmap.width) {
      if (Argb(bitmap.getPixel(x, y)).isRed()) {
        left = minOf(left, x)
        right = maxOf(right, x + 1)
      }
    }
  }
  check(left < right) { "no red ink drawn" }
  return right - left
}
