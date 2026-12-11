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

/**
 * Something a node draws alone that is neither a text nor an image, observed as an image is: for
 * example a View's background, foreground, or checkbox button drawable, or a Compose background,
 * `drawBehind`, or `Canvas`.
 *
 * Drawables are captured so that an image drawn one way on one screen and another way on the other
 * still pairs: an `ImageView` against a `Canvas` that draws the same icon, or a background icon
 * against `Modifier.paint`. A drawable never makes a finding of its own: one left without an image
 * to pair with is only listed for debugging (docs/diff.md, "Drawables"), since backgrounds and
 * toggle glyphs are out of scope (overview.md, Verification Scope).
 *
 * @property bounds the ink box of the drawable, as [ImageAspect.bounds] is of an image: the
 *   smallest rectangle, in screen pixels, that holds every pixel the drawable itself drew with an
 *   alpha above zero, after clipping. What other drawing puts under or over it is not part of it.
 */
data class DrawableAspect(
  override val nodeId: NodeId,
  override val bounds: PxRect,
  @ReportOnly override val provenance: String,
  override val fingerprint: ImageFingerprint,
  val opacity: Float? = null,
  val perimeterFingerprint: PerimeterFingerprint? = null,
) : InkAspect {
  override fun moved(dx: Float, dy: Float): DrawableAspect = copy(bounds = bounds.moved(dx, dy))
}

/**
 * An OR-alternative grouping of drawables drawn on the same coordinator (for example a node's
 * `Modifier.background` and `Modifier.border`), allowing a Compose-to-Compose diff to match either
 * the individual [DrawableAspect]s at [memberIndices] in [ScreenState.aspects] or their composited
 * [composite] drawable.
 *
 * @property memberIndices distinct indices into [ScreenState.aspects], each pointing to a
 *   [DrawableAspect]; must contain at least 2 indices.
 * @property composite the single [DrawableAspect] produced by compositing the member draw nodes
 *   together in paint order, with its own ink box, 6x6 fingerprint, and perimeter fingerprint.
 */
data class DrawableAlternative(val memberIndices: List<Int>, val composite: DrawableAspect) {
  init {
    require(memberIndices.size >= 2) {
      "DrawableAlternative requires at least 2 members, got ${memberIndices.size}"
    }
    val seen = HashSet<Int>(memberIndices.size)
    for (index in memberIndices) {
      require(index >= 0) { "DrawableAlternative member index must be non-negative: $index" }
      require(seen.add(index)) { "DrawableAlternative has duplicate member index: $index" }
    }
  }

  /** Returns this alternative with [composite] moved by [dx] and [dy] pixels. */
  fun moved(dx: Float, dy: Float): DrawableAlternative = copy(composite = composite.moved(dx, dy))
}
