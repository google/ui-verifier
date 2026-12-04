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

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF

/**
 * The clip that a node applies to its own image, as an anti-aliased mask (docs/image_capture.md,
 * "The image's own clip").
 *
 * A Material `ShapeableImageView` masks its drawable in `onDraw` with an anti-aliased path, which
 * the software drawing of the View capture sees; a plain `ImageView` with `clipToOutline` and a
 * Compose `Image` with `Modifier.clip` are clipped by the renderer, which the capture of their own
 * pixels does not see. Both captures therefore apply that clip themselves, the same way on both
 * sides: the alpha of each own pixel is multiplied by the coverage of the clip's path in that
 * pixel, anti-aliased, as the renderers do for a round-rect outline.
 */
object ClipMask {

  /**
   * Returns the coverage, 0 to 255 per pixel row by row, of [path] over a `width` x `height` area
   * of local pixels, anti-aliased.
   */
  fun coverage(path: Path, width: Int, height: Int): IntArray {
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.color = Color.WHITE
    Canvas(bitmap).drawPath(path, paint)
    val pixels = IntArray(width * height)
    bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
    bitmap.recycle()
    for (i in pixels.indices) {
      pixels[i] = pixels[i] ushr ALPHA_SHIFT
    }
    return pixels
  }

  /**
   * Multiplies the alpha of each of [pixels] (ARGB colors that are not premultiplied) by the
   * matching [coverage] over 255, rounded to the nearest level. The color channels are kept: the
   * fingerprint weighs them by the alpha.
   */
  fun apply(pixels: IntArray, coverage: IntArray) {
    require(pixels.size == coverage.size) { "Expected ${coverage.size} pixels, got ${pixels.size}" }
    for (i in pixels.indices) {
      val c = coverage[i]
      if (c == MAX_LEVEL) continue
      val color = pixels[i]
      val alpha = (color ushr ALPHA_SHIFT) * c
      pixels[i] = (((alpha + HALF_LEVEL) / MAX_LEVEL) shl ALPHA_SHIFT) or (color and RGB_MASK)
    }
  }

  /** The path of a rectangle with corners of [radius], in local pixels. */
  fun roundRect(left: Float, top: Float, right: Float, bottom: Float, radius: Float): Path =
    Path().apply {
      addRoundRect(RectF(left, top, right, bottom), radius, radius, Path.Direction.CW)
    }

  private const val ALPHA_SHIFT = 24
  private const val MAX_LEVEL = 255
  private const val HALF_LEVEL = 127
  private const val RGB_MASK = 0x00FFFFFF
}
