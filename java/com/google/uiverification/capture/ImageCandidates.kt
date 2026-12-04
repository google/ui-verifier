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

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import com.google.uiverification.aspect.ImageFingerprint
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Names an image by the resources, among those that the caller lists, that draw the same
 * fingerprint: the `matches <names>` form of `ImageAspect.source`, for reports only.
 *
 * Nothing names the resource an image was loaded from: an `ImageView` keeps the id of
 * `setImageResource` private, and `painterResource` keeps no id. So the caller lists candidate
 * resource ids (`ScreenCapture.capture(imageCandidates = ...)`), and an image is matched against
 * their drawings. The app's resources are never enumerated. A name says what the image looks like,
 * not what it was loaded from: an icon drawn from code that looks like a listed resource is named
 * after it.
 *
 * **Drawing a candidate.** Each candidate is loaded once with [theme] and mutated before it is
 * drawn, so that drawing it at another size never changes the state that the app's own drawables
 * share with it. It is drawn at its intrinsic size to find its ink box. For an image whose ink box
 * is `width` x `height` px, a candidate whose ink box has the same aspect ratio (within 15% and a
 * pixel) is drawn again so that its ink is `width` px wide, and the fingerprint of its ink is
 * compared; a candidate without an intrinsic size is drawn at `width` x `height`. Renderings are
 * kept per size.
 *
 * **Policy** (docs/image_capture.md, "Candidate resources"), measured on 289 resources:
 * 1. Only candidates whose intrinsic size is the image's drawable's or painter's (within a pixel)
 *    are compared, when that size is known, so that a 48 dp copy of a 24 dp icon is not a match.
 * 2. A candidate matches when no channel of any cell differs by more than [THRESHOLD_LEVELS].
 * 3. If none does, and the image has a shape (some cell is not opaque) and is a single color, as a
 *    tinted icon is, a candidate matches when no cell's alpha differs by more than
 *    [THRESHOLD_LEVELS]; the source then ends with [TINTED].
 *
 * Several matches are listed by distance and then by name, joined by `|`, at most [MAX_NAMES] and
 * then `|…+N`.
 */
class ImageCandidates(
  private val resources: Resources,
  private val theme: Resources.Theme?,
  private val ids: List<Int>,
) {

  private class Candidate(
    val name: String,
    val drawable: Drawable,
    val intrinsicWidth: Int,
    val intrinsicHeight: Int,
    val inkWidth: Int,
    val inkHeight: Int,
  )

  private val candidates: List<Candidate> by lazy(LazyThreadSafetyMode.NONE) { load() }

  /**
   * The fingerprint of each candidate's ink at each requested ink size, `null` if none. `getOrPut`
   * renders a `null` again when asked again; that almost always returns before drawing.
   */
  private val rendered = HashMap<String, ImageFingerprint?>()

  /**
   * Returns `matches <names>` for an image with [fingerprint] whose ink box is [width] x [height]
   * px, drawn from a drawable or painter of [intrinsicWidth] x [intrinsicHeight] px (0 or less when
   * unknown), or `null` if no candidate matches.
   */
  fun source(
    fingerprint: ImageFingerprint,
    width: Int,
    height: Int,
    intrinsicWidth: Int,
    intrinsicHeight: Int,
  ): String? {
    if (ids.isEmpty() || width <= 0 || height <= 0) return null
    val all = ArrayList<Pair<Int, String>>()
    val alpha = ArrayList<Pair<Int, String>>()
    for ((index, candidate) in candidates.withIndex()) {
      if (intrinsicWidth > 0 && intrinsicHeight > 0) {
        if (abs(candidate.intrinsicWidth - intrinsicWidth) > 1) continue
        if (abs(candidate.intrinsicHeight - intrinsicHeight) > 1) continue
      }
      val key = "$index:${width}x$height"
      val reference = rendered.getOrPut(key) { render(candidate, width, height) } ?: continue
      val allDistance = reference.maxDifference(fingerprint)
      if (allDistance <= THRESHOLD_LEVELS) all += Pair(allDistance, candidate.name)
      val alphaDistance = alphaDistance(reference, fingerprint)
      if (alphaDistance <= THRESHOLD_LEVELS) alpha += Pair(alphaDistance, candidate.name)
    }
    if (all.isNotEmpty()) return listOf(MATCHES, names(all)).joinToString(separator = " ")
    if (alpha.isNotEmpty() && hasShape(fingerprint) && isOneColor(fingerprint)) {
      return listOf(MATCHES, names(alpha), TINTED).joinToString(separator = " ")
    }
    return null
  }

  private fun load(): List<Candidate> {
    val result = ArrayList<Candidate>()
    for (id in ids) {
      val name =
        try {
          "@${resources.getResourceTypeName(id)}/${resources.getResourceEntryName(id)}"
        } catch (e: Resources.NotFoundException) {
          continue
        }
      val drawable =
        try {
          resources.getDrawable(id, theme).mutate()
        } catch (e: RuntimeException) {
          // A resource that is not a drawable, or one that needs what the theme lacks.
          continue
        }
      val width = drawable.intrinsicWidth
      val height = drawable.intrinsicHeight
      val ink = if (width > 0 && height > 0) ink(drawable, width, height) else null
      result += Candidate(name, drawable, width, height, ink?.width ?: 0, ink?.height ?: 0)
    }
    return result
  }

  /** The fingerprint of [candidate]'s ink drawn so that it is [width] x [height] px, or `null`. */
  private fun render(candidate: Candidate, width: Int, height: Int): ImageFingerprint? {
    val ink =
      if (candidate.intrinsicWidth <= 0 || candidate.intrinsicHeight <= 0) {
        ink(candidate.drawable, width, height)
      } else {
        if (candidate.inkWidth == 0 || candidate.inkHeight == 0) return null
        val ratio = candidate.inkWidth.toFloat() / candidate.inkHeight
        val imageRatio = width.toFloat() / height
        if (abs(ratio - imageRatio) > RATIO_TOLERANCE * imageRatio + 1f / height) return null
        val scale = width.toFloat() / candidate.inkWidth
        ink(
          candidate.drawable,
          (candidate.intrinsicWidth * scale).roundToInt(),
          (candidate.intrinsicHeight * scale).roundToInt(),
        )
      }
    return ink?.let { ImageFingerprint.of(it.pixels, it.width, it.height) }
  }

  private class Ink(val pixels: IntArray, val width: Int, val height: Int)

  /** Draws [drawable] at [width] x [height] px and returns the pixels of its ink box, if any. */
  private fun ink(drawable: Drawable, width: Int, height: Int): Ink? {
    if (width <= 0 || height <= 0 || width > MAX_SIZE || height > MAX_SIZE) return null
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val pixels = IntArray(width * height)
    try {
      drawable.setBounds(0, 0, width, height)
      drawable.draw(Canvas(bitmap))
      bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
    } finally {
      bitmap.recycle()
    }
    var left = width
    var top = height
    var right = 0
    var bottom = 0
    for (y in 0 until height) {
      for (x in 0 until width) {
        if (pixels[y * width + x] ushr ALPHA_SHIFT == 0) continue
        left = minOf(left, x)
        top = minOf(top, y)
        right = maxOf(right, x + 1)
        bottom = maxOf(bottom, y + 1)
      }
    }
    if (left >= right || top >= bottom) return null
    val inkWidth = right - left
    val inkHeight = bottom - top
    val ink = IntArray(inkWidth * inkHeight)
    for (y in 0 until inkHeight) {
      System.arraycopy(pixels, (top + y) * width + left, ink, y * inkWidth, inkWidth)
    }
    return Ink(ink, inkWidth, inkHeight)
  }

  companion object {
    /**
     * The largest difference, in levels of the fingerprint, between a candidate's drawing and the
     * image that still names the candidate. Measured: a curved icon's drawing differed by 3 alpha
     * levels in one edge cell from its rendering on screen, on both toolkits, and the nearest
     * different icon by at least 7.
     */
    const val THRESHOLD_LEVELS = 3

    /** The most names a source lists; more are counted as `|…+N`. */
    const val MAX_NAMES = 4

    /** What a source that names candidates starts with. */
    const val MATCHES = "matches"

    /** What a source that matched only the shape of a single-color image ends with. */
    const val TINTED = "(tinted)"

    private const val RATIO_TOLERANCE = 0.15f
    private const val MAX_SIZE = 2048
    private const val ALPHA_SHIFT = 24

    /** The most that a channel divided by the alpha may vary over a single-color image. */
    private const val ONE_COLOR_RANGE = 0.25f

    /** The alpha level from which a cell's color counts for [isOneColor]. */
    private const val COLORED_ALPHA = 8

    private const val HEX_DIGITS = "0123456789abcdef"

    /**
     * The hex digits of one cell of a fingerprint: alpha, red, green, and blue, in that order
     * ([ImageFingerprint]). Stepping by it from 0 visits the alpha digit of every cell.
     */
    private const val DIGITS_PER_CELL = 4

    /**
     * Joins the names of [matches], each a distance and a name, nearest first and then by name,
     * each once, at most [MAX_NAMES] and then `|…+N`.
     */
    fun names(matches: List<Pair<Int, String>>): String {
      val sorted = matches.sortedWith(compareBy({ it.first }, { it.second }))
      val names = LinkedHashSet<String>()
      for (match in sorted) names += match.second
      val shown = names.take(MAX_NAMES).joinToString("|")
      return if (names.size > MAX_NAMES) "$shown|…+${names.size - MAX_NAMES}" else shown
    }

    /** The largest difference, in levels, between the alphas of the same cell of [a] and [b]. */
    private fun alphaDistance(a: ImageFingerprint, b: ImageFingerprint): Int {
      var max = 0
      for (i in 0 until a.hex.length step DIGITS_PER_CELL) {
        max = maxOf(max, abs(level(a, i) - level(b, i)))
      }
      return max
    }

    /** Whether some cell of [fingerprint] is not opaque: the image has a shape. */
    private fun hasShape(fingerprint: ImageFingerprint): Boolean {
      for (i in 0 until fingerprint.hex.length step DIGITS_PER_CELL) {
        if (level(fingerprint, i) < HEX_DIGITS.length - 1) return true
      }
      return false
    }

    /**
     * Whether every cell of [fingerprint] with enough alpha has the same color, each channel
     * divided by the alpha varying by at most [ONE_COLOR_RANGE], as a tinted icon has.
     */
    private fun isOneColor(fingerprint: ImageFingerprint): Boolean {
      // The red, green, and blue digits follow the alpha digit of each cell.
      for (channel in 1..3) {
        var min = Float.MAX_VALUE
        var max = -Float.MAX_VALUE
        for (i in 0 until fingerprint.hex.length step DIGITS_PER_CELL) {
          val alpha = level(fingerprint, i)
          if (alpha < COLORED_ALPHA) continue
          val color = level(fingerprint, i + channel).toFloat() / alpha
          min = minOf(min, color)
          max = maxOf(max, color)
        }
        if (max - min > ONE_COLOR_RANGE) return false
      }
      return true
    }

    private fun level(fingerprint: ImageFingerprint, index: Int): Int =
      HEX_DIGITS.indexOf(fingerprint.hex[index])
  }
}
