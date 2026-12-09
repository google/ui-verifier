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
) : InkAspect {
  override fun moved(dx: Float, dy: Float): DrawableAspect = copy(bounds = bounds.moved(dx, dy))
}
