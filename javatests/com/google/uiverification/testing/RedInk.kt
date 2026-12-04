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

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.Window
import com.google.uiverification.aspect.ImageFingerprint
import com.google.uiverification.aspect.PxRect

/**
 * Finds the red ink of a window, for Robolectric tests that draw red images or text on a screen
 * with nothing else that red, so that the red pixels are their ink.
 */
object RedInk {
  /** How much redder than green and blue a pixel must be to count as red ink. */
  const val MIN_REDNESS = 128

  /** The box of the red pixels of a hardware rendering of the window of [activity], in pixels. */
  fun box(activity: Activity): PxRect = box(activity.window)

  /**
   * The box of the pixels of a hardware rendering of [window] that are at least [minRedness] redder
   * than green and blue, in the window's own pixels.
   */
  fun box(window: Window, minRedness: Int = MIN_REDNESS): PxRect {
    val bitmap = render(window)
    val (left, top, right, bottom) =
      inkBox(bitmap) { Color.red(it) - maxOf(Color.green(it), Color.blue(it)) >= minRedness }
    bitmap.recycle()
    check(left < right && top < bottom) { "No matching ink drawn in the window" }
    return PxRect.of(left, top, right, bottom)
  }

  /**
   * The fingerprint of the red ink of a hardware rendering of the window of [activity] on a white
   * background, read back as the image's own pixels: in the box of the pixels that are not white,
   * each pixel is red with the alpha that the white under it lost (255 minus its green).
   */
  fun fingerprintOnWhite(activity: Activity): ImageFingerprint {
    val bitmap = render(activity.window)
    val (left, top, right, bottom) = inkBox(bitmap) { Color.green(it) != MAX_CHANNEL }
    if (left >= right || top >= bottom) {
      bitmap.recycle()
      error("No matching ink drawn in the window")
    }
    val width = right - left
    val height = bottom - top
    val pixels = IntArray(width * height)
    for (y in 0 until height) {
      for (x in 0 until width) {
        val alpha = MAX_CHANNEL - Color.green(bitmap.getPixel(left + x, top + y))
        pixels[y * width + x] = Color.argb(alpha, MAX_CHANNEL, 0, 0)
      }
    }
    bitmap.recycle()
    return ImageFingerprint.of(pixels, width, height)
  }

  /** A hardware rendering of [window], at the size of its root View. */
  private fun render(window: Window): Bitmap {
    val decor = window.decorView
    val bitmap = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
    var result = -1
    PixelCopy.request(window, bitmap, { result = it }, Handler(Looper.getMainLooper()))
    TestMainLooper.idle()
    if (result != PixelCopy.SUCCESS) {
      bitmap.recycle()
      error("PixelCopy failed: $result")
    }
    return bitmap
  }

  /**
   * The box, as left, top, right, bottom, of the pixels of [bitmap] that [isInk] accepts; left is
   * greater than right when there are none.
   */
  private fun inkBox(bitmap: Bitmap, isInk: (Int) -> Boolean): IntArray {
    var left = Int.MAX_VALUE
    var top = Int.MAX_VALUE
    var right = Int.MIN_VALUE
    var bottom = Int.MIN_VALUE
    for (y in 0 until bitmap.height) {
      for (x in 0 until bitmap.width) {
        if (!isInk(bitmap.getPixel(x, y))) continue
        left = minOf(left, x)
        top = minOf(top, y)
        right = maxOf(right, x + 1)
        bottom = maxOf(bottom, y + 1)
      }
    }
    return intArrayOf(left, top, right, bottom)
  }

  private const val MAX_CHANNEL = 255
}
