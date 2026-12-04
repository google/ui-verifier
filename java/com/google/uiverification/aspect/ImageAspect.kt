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
 * An image drawn on screen, such as an icon or a photo, as observed in the pixels it drew.
 *
 * Capture observes the image's own pixels, without what is drawn under it (overview.md, Images from
 * Observed Drawing), so the same icon on two different backgrounds is the same image. Nothing that
 * the diff reads says which widget or composable drew it, or which resource it came from: only the
 * report-only [provenance] and [source] do, for a person reading the report.
 *
 * @property bounds the ink box of the image: the smallest rectangle, in screen pixels, that holds
 *   every pixel the image drew with an alpha above zero, after clipping. Transparent margins inside
 *   the image, such as the padding built into a 24 dp icon, are not part of it.
 * @property fingerprint what the pixels inside [bounds] look like.
 * @property source where the image came from, for a person reading the report, or `null` when
 *   capture cannot tell (docs/diff.md, "Images"). It is report-only: the diff never reads it, so
 *   the verdict is the same with or without it. Its forms:
 *     - `url:<url>`, `uri:<uri>`, `file:<path>`, or `@<type>/<name>` (for example
 *       `@drawable/ic_star`): what an image library was asked to load, named by a library adapter;
 *     - `matches <names>`: the resources among those the caller listed whose drawing has the same
 *       fingerprint, for example `matches @drawable/ic_star` or `matches @drawable/a|@drawable/b`
 *       when several do, ending with `(tinted)` when only the shape matches. It says what the image
 *       looks like, not what it was loaded from.
 *
 * @property opacity the opacity the node that draws the image appears with: the product of its own
 *   alpha and the alphas of its ancestors, from 0 (exclusive; a node drawn with zero opacity is not
 *   captured) to 1, as for a text ([TextAspect.opacity]). The image is drawn alone without it, so
 *   [fingerprint] does not include it; an alpha that the image itself draws with, such as a tint's
 *   alpha, is in the fingerprint and not here (docs/image_capture.md, "Opacity"). `null` when
 *   capture cannot read one of those alphas: the opacity is then unobservable and not compared
 *   (docs/diff.md, "Opacity").
 */
data class ImageAspect(
  override val nodeId: NodeId,
  override val bounds: PxRect,
  @ReportOnly override val provenance: String,
  override val fingerprint: ImageFingerprint,
  @ReportOnly val source: String? = null,
  val opacity: Float? = 1f,
) : InkAspect {
  init {
    require(opacity == null || (opacity > 0f && opacity <= 1f)) { "Bad opacity $opacity" }
  }

  override fun moved(dx: Float, dy: Float): ImageAspect = copy(bounds = bounds.moved(dx, dy))
}
