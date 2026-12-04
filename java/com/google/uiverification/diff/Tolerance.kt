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

package com.google.uiverification.diff

import com.google.uiverification.aspect.PxRect
import kotlin.math.abs

/**
 * A tolerance of the diff: the largest difference that counts as the same, as the largest of up to
 * three terms, each of which may be zero (docs/config.md):
 * - [px], an absolute number of pixels;
 * - [dp], a number of density-independent pixels, which is [dp] times the density of the captures
 *   in pixels;
 * - [percent], a share of the size of the legacy element along the compared axis (its width for a
 *   horizontal position, its height for a vertical one, the font size for a font size).
 *
 * Written as the terms joined by `or`, for example `2px or 1dp` or `3px or 8%` ([parse],
 * [toString]). A tolerance never switches a check off: every term is finite and not negative.
 */
data class Tolerance(val px: Float = 0f, val dp: Float = 0f, val percent: Float = 0f) {

  init {
    for ((term, value) in listOf("px" to px, "dp" to dp, "%" to percent)) {
      require(value.isFinite() && value >= 0f) {
        "A tolerance term must be a finite number, at least 0, but $term is $value"
      }
    }
  }

  /**
   * The tolerance in pixels for captures at [density] (pixels per dp) and a legacy element of
   * [sizePx] along the compared axis.
   */
  fun at(density: Float, sizePx: Float): Float =
    maxOf(px, dp * density, sizePx.coerceAtLeast(0f) * percent / 100f)

  override fun toString(): String {
    val terms = ArrayList<String>()
    if (px > 0f) terms += "${number(px)}px"
    if (dp > 0f) terms += "${number(dp)}dp"
    if (percent > 0f) terms += "${number(percent)}%"
    return if (terms.isEmpty()) "0px" else terms.joinToString(" or ")
  }

  private fun number(value: Float): String =
    if (value == value.toInt().toFloat()) value.toInt().toString() else value.toString()

  companion object {
    private val TERM = Regex("""^(\d+(?:\.\d+)?)\s*(px|dp|%)?$""")

    /**
     * Parses [text]: terms separated by `or`, each a number followed by `px`, `dp`, or `%`; a
     * number alone is in pixels. Each unit may be given once.
     *
     * @throws IllegalArgumentException if [text] is not of that form.
     */
    fun parse(text: String): Tolerance {
      val terms = text.split(Regex("""\s+or\s+"""))
      var px: Float? = null
      var dp: Float? = null
      var percent: Float? = null
      for (term in terms) {
        val match =
          TERM.matchEntire(term.trim())
            ?: throw IllegalArgumentException(
              "Expected a tolerance such as '2px or 1dp' or '3px or 8%', but found '$text'"
            )
        val value = match.groupValues[1].toFloat()
        val unit = match.groupValues[2].ifEmpty { "px" }
        val previous =
          when (unit) {
            "px" -> px
            "dp" -> dp
            else -> percent
          }
        require(previous == null) { "The unit '$unit' is given twice in '$text'" }
        when (unit) {
          "px" -> px = value
          "dp" -> dp = value
          else -> percent = value
        }
      }
      return Tolerance(px ?: 0f, dp ?: 0f, percent ?: 0f)
    }
  }
}

/**
 * The tolerances of a [DiffConfig] resolved for captures at one [density], in pixels per dp. The
 * diff compares only captures taken at the same density, so one resolution serves both screens.
 */
class Tolerances(val config: DiffConfig, val density: Float) {

  init {
    require(density.isFinite() && density > 0f) { "The density must be positive, but is $density" }
  }

  /** The position tolerance for a legacy element of [sizePx] along the compared axis. */
  fun position(sizePx: Float): Float = config.positionTolerance.at(density, sizePx)

  /** The font size tolerance for a legacy font size of [sizePx]. */
  fun fontSize(sizePx: Float): Float = config.fontSizeTolerance.at(density, sizePx)

  /**
   * Whether [a] and [b] are at the same place: each edge of [b] is within the position tolerance of
   * the same edge of [a], measured along [a]'s width or height.
   */
  fun samePlace(a: PxRect, b: PxRect): Boolean {
    val dx = position(a.width)
    val dy = position(a.height)
    return abs(a.left - b.left) <= dx &&
      abs(a.right - b.right) <= dx &&
      abs(a.top - b.top) <= dy &&
      abs(a.bottom - b.bottom) <= dy
  }
}
