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

import com.google.uiverification.aspect.DrawableAspect
import com.google.uiverification.aspect.ImageAspect
import com.google.uiverification.aspect.ImageFingerprint
import com.google.uiverification.aspect.InkAspect
import com.google.uiverification.aspect.PxRect
import kotlin.math.abs
import kotlin.math.floor

/**
 * Compares paired images: what they look like and where their ink is (docs/diff.md, "Images").
 *
 * An image has five dimensions, all observed on both sides, so none is ever unverified, and a sixth
 * that is left out when it cannot be read:
 * - **fingerprint**: matched when no channel of any cell differs by more than
 *   [FINGERPRINT_TOLERANCE_LEVELS] level ([ImageFingerprint]), or when the two differ only as the
 *   anti-aliasing of edges can for an image of that size ([coverageLevels]);
 * - **left**, **top**, **right**, **bottom**: the edges of the ink box, each matched within the
 *   position tolerance ([Tolerances.position]) for the legacy box's width or height, as text edges
 *   are. Size is decided by the edges;
 * - **opacity**: the opacity of the node that draws each image ([ImageAspect.opacity]), a style
 *   check compared as a text's, only between two images whose opacities capture read.
 *
 * Images are paired by [similar] fingerprints and then by overlap ([AspectMatcher.matchSimilar]),
 * so a different image at the same place is one finding unmatched on its fingerprint.
 */
object ImageDiff {

  /**
   * The largest difference, in levels of the fingerprint, between the same channel of the same cell
   * that counts as the same image.
   *
   * A cell average that lies near a level boundary falls on either side of it when the two toolkits
   * place an edge differently by a fraction of a pixel, so equivalent images can differ by one
   * level. An experiment with equivalent View and Compose images measured at most one level in
   * every pair, and at least three for a different icon, a tint of `#CC0000` against red, or half
   * the alpha (docs/diff.md, "Images"). A change of a color channel by less than about 16 in 255
   * stays within one level and is not reported: it is below what the fingerprint resolves. It is
   * not configurable, like the exact comparison of a text color: it follows from the fingerprint's
   * levels, not from a precision of the capture.
   */
  const val FINGERPRINT_TOLERANCE_LEVELS = 1

  /**
   * The most levels of alpha by which a cell of two images that differ only in the anti-aliasing of
   * their edges may differ, however small the image ([coverageLevels]).
   *
   * Below about 48 px a cell is narrower than 8 px and the bound from geometry exceeds what two
   * toolkits' anti-aliasing was measured to produce: Compose's `VectorPainter` against
   * `VectorDrawable` differed by at most 3 levels in 4 of 4 small icons that differed at all
   * (docs/diff.md, "Images"), while the same drawable turned by 180 degrees differs by 4.
   */
  const val COVERAGE_LEVELS_MAX = 3

  /** The dimension of the fingerprint check; its values are the two fingerprints in hex. */
  const val FINGERPRINT = "fingerprint"

  /**
   * The dimension of the 4-edge perimeter-band fingerprint check for Compose-to-Compose drawables;
   * its values are the two perimeter fingerprints in hex.
   */
  const val PERIMETER_FINGERPRINT = "perimeter fingerprint"

  /**
   * The largest difference, in 4-bit levels, between the same channel of the same perimeter cell
   * that counts as the same drawable border/outline (verified empirically on Compose-to-Compose
   * rendering).
   */
  const val PERIMETER_MAX_DIFFERENCE = 1

  /** The dimension of the opacity check, the same as a text's (docs/diff.md, "Opacity"). */
  const val OPACITY = "opacity"

  /**
   * Whether [a] and [b] look the same, which is what pairing them first requires: their 6x6
   * fingerprints are within [FINGERPRINT_TOLERANCE_LEVELS] (or differ only in coverage by at most
   * [coverageLevels] of alpha), and when both are [DrawableAspect]s with a
   * [DrawableAspect.perimeterFingerprint], their perimeter fingerprints are within
   * [PERIMETER_MAX_DIFFERENCE].
   */
  fun similar(a: InkAspect, b: InkAspect): Boolean {
    if (!bodySimilar(a, b)) return false
    if (a is DrawableAspect && b is DrawableAspect) {
      val lp = a.perimeterFingerprint
      val mp = b.perimeterFingerprint
      if (lp != null && mp != null && lp.maxDifference(mp) > PERIMETER_MAX_DIFFERENCE) {
        return false
      }
    }
    return true
  }

  private fun bodySimilar(a: InkAspect, b: InkAspect): Boolean =
    a.fingerprint.maxDifference(b.fingerprint) <= FINGERPRINT_TOLERANCE_LEVELS ||
      a.fingerprint.differsOnlyInCoverage(b.fingerprint, coverageLevels(a.bounds, b.bounds))

  /**
   * The levels of alpha by which a cell of two images of ink boxes [a] and [b] can differ when the
   * two toolkits anti-alias the same edges differently.
   *
   * Anti-aliasing changes the coverage of each pixel along an edge by less than the whole pixel. An
   * edge across a cell of `s` px therefore changes the cell's alpha by less than `s` of its `s * s`
   * px, `1 / s` of full alpha, which is `16 / s` levels; and a cell is the image's side divided by
   * [ImageFingerprint.GRID]. One level more covers the rounding of each level down, and
   * [COVERAGE_LEVELS_MAX] caps the bound for small images. The smaller side of the smaller box is
   * used, so the bound is symmetric. An image of more than 96 px gets no more than
   * [FINGERPRINT_TOLERANCE_LEVELS]: there, only a real change of shape moves a cell's alpha by two
   * levels.
   */
  fun coverageLevels(a: PxRect, b: PxRect): Int {
    val side = minOf(minOf(a.width, a.height), minOf(b.width, b.height))
    if (side <= 0f) return FINGERPRINT_TOLERANCE_LEVELS
    val geometric =
      floor(16f * ImageFingerprint.GRID / side).toInt().coerceAtMost(COVERAGE_LEVELS_MAX)
    return minOf(FINGERPRINT_TOLERANCE_LEVELS + geometric, COVERAGE_LEVELS_MAX)
  }

  /**
   * Compares two paired images within [tolerances]; one of them may be a drawable that the other
   * screen draws the image as (docs/diff.md, "Drawables").
   *
   * @param edgeCategory the [Category] of the `left`, `top`, `right`, and `bottom` checks:
   *   [Category.STYLE] for images (default), or [Category.COMPONENT] for drawables compared in a
   *   Compose-to-Compose comparison so that an inset or shifted background decides the verdict.
   */
  fun compare(
    legacy: InkAspect,
    migrated: InkAspect,
    tolerances: Tolerances,
    edgeCategory: Category = Category.STYLE,
  ): Finding {
    val checks = ArrayList<Check>()
    checks +=
      Check(
        FINGERPRINT,
        if (bodySimilar(legacy, migrated)) Verdict.MATCHED else Verdict.UNMATCHED,
        legacy.fingerprint.hex,
        migrated.fingerprint.hex,
      )
    if (legacy is DrawableAspect && migrated is DrawableAspect) {
      val lp = legacy.perimeterFingerprint
      val mp = migrated.perimeterFingerprint
      if (lp != null && mp != null) {
        checks +=
          Check(
            PERIMETER_FINGERPRINT,
            if (lp.maxDifference(mp) <= PERIMETER_MAX_DIFFERENCE) Verdict.MATCHED
            else Verdict.UNMATCHED,
            lp.hex,
            mp.hex,
          )
      }
    }
    val l = legacy.bounds
    val m = migrated.bounds
    val horizontal = tolerances.position(l.width)
    val vertical = tolerances.position(l.height)
    checks += edge("left", l.left, m.left, horizontal, edgeCategory)
    checks += edge("top", l.top, m.top, vertical, edgeCategory)
    checks += edge("right", l.right, m.right, horizontal, edgeCategory)
    checks += edge("bottom", l.bottom, m.bottom, vertical, edgeCategory)
    val opacity = opacity(legacy, migrated)
    if (opacity != null) checks += opacity
    return Finding(legacy, migrated, checks)
  }

  /**
   * The opacity check of two images ([ImageAspect.opacity]), a style check as for texts
   * (docs/diff.md, "Opacity"), or `null` when it is left out: when either is a drawable, which has
   * no opacity, or when either opacity cannot be read. Two opacities match when they round to the
   * same of the 256 levels of a pixel's alpha, since they then draw the same pixels.
   */
  private fun opacity(legacy: InkAspect, migrated: InkAspect): Check? {
    val l: Float
    val m: Float
    when {
      legacy is ImageAspect && migrated is ImageAspect -> {
        l = legacy.opacity ?: return null
        m = migrated.opacity ?: return null
      }
      legacy is DrawableAspect && migrated is DrawableAspect -> {
        l = legacy.opacity ?: return null
        m = migrated.opacity ?: return null
      }
      else -> return null
    }
    return Check(
      OPACITY,
      if (TextDiff.sameAlphaLevel(l, m)) Verdict.MATCHED else Verdict.UNMATCHED,
      l.toString(),
      m.toString(),
      Category.STYLE,
    )
  }

  /** An edge of the image's bounds: where it is drawn is style; the fingerprint is its identity. */
  private fun edge(
    dimension: String,
    legacy: Float,
    migrated: Float,
    tolerance: Float,
    category: Category = Category.STYLE,
  ) =
    Check(
      dimension,
      if (abs(legacy - migrated) <= tolerance) Verdict.MATCHED else Verdict.UNMATCHED,
      legacy.toString(),
      migrated.toString(),
      category,
    )
}
