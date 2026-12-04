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

package com.google.uiverification.marker

/**
 * What the UI Verification Oracle skips in a declared exclusion: a set of categories, each covering
 * some dimensions of the comparison. Combine them with [or]: `Skip.GEOMETRY or Skip.CONTENT` still
 * compares the style and the region's own rectangle ([FRAME]).
 *
 * An exclusion is honored only where both screens declare one and their regions overlap, and then
 * only for the categories both declare (see the oracle's docs/diff.md, "Declared exclusions").
 *
 * @property bits the categories as bits: [STYLE] 1, [GEOMETRY] 2, [CONTENT] 4, [FRAME] 8.
 */
@JvmInline
value class Skip private constructor(val bits: Int) {

  /** The categories of this or of [other]. */
  infix fun or(other: Skip): Skip = Skip(bits or other.bits)

  /** The categories of both this and [other]; [NONE] when they share none. */
  infix fun and(other: Skip): Skip = Skip(bits and other.bits)

  /** Whether this has every category of [other]. */
  operator fun contains(other: Skip): Boolean = bits and other.bits == other.bits

  /** Whether this has no category. */
  val isEmpty: Boolean
    get() = bits == 0

  /** The names of the categories, for example `STYLE|CONTENT`, or `NONE`. */
  override fun toString(): String {
    if (bits == 0) return "NONE"
    val names = ArrayList<String>()
    for ((name, category) in NAMED) {
      if (bits and category.bits != 0) names += name
    }
    return names.joinToString("|")
  }

  companion object {
    /** No category: nothing is skipped. Only an intersection gives it. */
    val NONE = Skip(0)

    /** The text style (font size, weight, italic), the text color, and text or image opacity. */
    val STYLE = Skip(1)

    /**
     * Positions, sizes, and layout grouping: bounds, edges, baselines, line top, the line count,
     * list membership and list order, and accessibility touch-target size.
     */
    val GEOMETRY = Skip(2)

    /**
     * What is shown and offered: the characters, the image fingerprint, the toggle, enabled, and
     * focused states, accessibility semantics, test selectors, and whether an element of the region
     * is missing, unexpected, or unverified.
     */
    val CONTENT = Skip(4)

    /**
     * The region's own rectangle: whether the two paired regions are at the same position with the
     * same size. Without it, a region moved or resized on the migrated screen is unmatched, even
     * when everything inside it is skipped.
     */
    val FRAME = Skip(8)

    /** Every category; the region's subtree is also left out of the capture. */
    val ALL = Skip(15)

    /** The single categories, by name. */
    val NAMED: List<Pair<String, Skip>> =
      listOf("STYLE" to STYLE, "GEOMETRY" to GEOMETRY, "CONTENT" to CONTENT, "FRAME" to FRAME)

    /** Returns the [Skip] with [bits]. */
    fun fromBits(bits: Int): Skip {
      require(bits in 0..ALL.bits) { "Unknown skip bits: $bits" }
      return Skip(bits)
    }
  }
}
