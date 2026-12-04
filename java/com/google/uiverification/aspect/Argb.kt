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

package com.google.uiverification.aspect

import java.util.Locale

/**
 * A color: alpha, red, green, and blue, 8 bits each, packed into one [Int] in that order.
 *
 * This is how Android stores a color (`android.graphics.Color`, `TextView.getCurrentTextColor`, and
 * Compose `Color.toArgb` all use it), so a captured color is wrapped without conversion.
 *
 * It prints as `#AARRGGBB`, the notation of Android color resources: `#FFFF0000` is opaque red,
 * where the bare [Int] would print as `-65536`. Captures, findings, and test failures therefore
 * show colors that a reader can recognize.
 */
@JvmInline
value class Argb(val value: Int) {

  /** The 8-bit alpha channel (`0..255`). */
  val alpha: Int
    get() = value ushr 24

  /** The 8-bit red channel (`0..255`). */
  val red: Int
    get() = (value shr 16) and 0xFF

  /** The 8-bit green channel (`0..255`). */
  val green: Int
    get() = (value shr 8) and 0xFF

  /** The 8-bit blue channel (`0..255`). */
  val blue: Int
    get() = value and 0xFF

  /**
   * How much [red] exceeds both [green] and [blue]; positive for red ink, including anti-aliased
   * glyph edges over a light background.
   */
  val redLead: Int
    get() = red - maxOf(green, blue)

  /** How much [green] exceeds both [red] and [blue]. */
  val greenLead: Int
    get() = green - maxOf(red, blue)

  /** How much [blue] exceeds both [red] and [green]. */
  val blueLead: Int
    get() = blue - maxOf(red, green)

  /** Whether [redLead] is at least [minLead]: red ink over a neutral or light background. */
  fun isRed(minLead: Int = DEFAULT_INK_LEAD): Boolean = redLead >= minLead

  /** Whether [blueLead] is at least [minLead]: blue ink over a neutral or light background. */
  fun isBlue(minLead: Int = DEFAULT_INK_LEAD): Boolean = blueLead >= minLead

  override fun toString(): String = String.format(Locale.ROOT, "#%08X", value)

  companion object {
    /** Opaque black (`#FF000000`). */
    val BLACK = Argb(0xFF000000.toInt())

    /**
     * How much a channel must exceed both others for a pixel to count as ink of that channel by
     * default, including anti-aliased glyph edges over a light background.
     */
    const val DEFAULT_INK_LEAD = 60
  }
}
