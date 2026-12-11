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

import com.google.uiverification.aspect.ImageAspect
import com.google.uiverification.aspect.ImageFingerprint
import com.google.uiverification.aspect.InkAspect
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.PerimeterFingerprint
import com.google.uiverification.aspect.PxRect
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Turns the pixels of one image, drawn alone in a node's local pixels, into an [ImageAspect], or of
 * one other drawing into a `DrawableAspect`.
 *
 * Both image captures draw an image without what is under it, the View capture by drawing its View
 * with the image's colors changed, the Compose capture by running the image node's own drawing, and
 * pass the result here, so that both sides make the aspect the same way (overview.md P3). The ink
 * is every pixel with an alpha above zero; the aspect's bounds are the box of the ink that is
 * visible, mapped to the window, and its fingerprint is computed from the pixels in that box.
 */
object ImageInk {

  /**
   * Returns the aspect of [pixels] made by [make], by default an image, or `null` if no visible
   * pixel has ink.
   *
   * @param pixels `width * height` ARGB colors that are not premultiplied, row by row; pixel `(x,
   *   y)` covers the node's local pixels from `(x, y)` to `(x + 1, y + 1)`.
   * @param toWindow maps the node's local pixels to window pixels.
   * @param visible the visible part of the node in window pixels; ink outside it is not part of the
   *   image. A pixel that is only partly visible counts.
   */
  fun aspect(
    pixels: IntArray,
    width: Int,
    height: Int,
    toWindow: PxScaleTranslate,
    visible: PxRect,
    nodeId: NodeId,
    provenance: String,
    make: (NodeId, PxRect, String, ImageFingerprint) -> InkAspect = ::ImageAspect,
  ): InkAspect? =
    aspect(pixels, width, height, toWindow, visible, nodeId, provenance, perimeterBandPx = 0) {
      id,
      bounds,
      from,
      fingerprint,
      _ ->
      make(id, bounds, from, fingerprint)
    }

  /**
   * Like [aspect], and also computes a [PerimeterFingerprint] of the cropped ink box when
   * [perimeterBandPx] is positive (used for Compose-to-Compose drawable comparisons).
   */
  fun aspect(
    pixels: IntArray,
    width: Int,
    height: Int,
    toWindow: PxScaleTranslate,
    visible: PxRect,
    nodeId: NodeId,
    provenance: String,
    perimeterBandPx: Int,
    make: (NodeId, PxRect, String, ImageFingerprint, PerimeterFingerprint?) -> InkAspect,
  ): InkAspect? {
    require(pixels.size == width * height) {
      "Expected ${width}x$height pixels, got ${pixels.size}"
    }
    val clipLeft = maxOf(0, floor((visible.left - toWindow.translateX) / toWindow.scaleX).toInt())
    val clipTop = maxOf(0, floor((visible.top - toWindow.translateY) / toWindow.scaleY).toInt())
    val clipRight =
      minOf(width, ceil((visible.right - toWindow.translateX) / toWindow.scaleX).toInt())
    val clipBottom =
      minOf(height, ceil((visible.bottom - toWindow.translateY) / toWindow.scaleY).toInt())
    var left = Int.MAX_VALUE
    var top = Int.MAX_VALUE
    var right = Int.MIN_VALUE
    var bottom = Int.MIN_VALUE
    for (y in clipTop until clipBottom) {
      for (x in clipLeft until clipRight) {
        if (pixels[y * width + x] ushr 24 == 0) continue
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
    val bounds =
      PxRect(
        maxOf(toWindow.mapX(left.toFloat()), visible.left),
        maxOf(toWindow.mapY(top.toFloat()), visible.top),
        minOf(toWindow.mapX(right.toFloat()), visible.right),
        minOf(toWindow.mapY(bottom.toFloat()), visible.bottom),
      )
    val perimeter =
      if (perimeterBandPx > 0) PerimeterFingerprint.of(ink, inkWidth, inkHeight, perimeterBandPx)
      else null
    return make(
      nodeId,
      bounds,
      provenance,
      ImageFingerprint.of(ink, inkWidth, inkHeight),
      perimeter,
    )
  }

  /**
   * Returns the aspect of [pixels], drawn in the node's local pixels, as [toWindow] shows them:
   * turned and mirrored first ([PxAxisTransform.orient]), so that both the box and the fingerprint
   * are those of the image on the screen, and an image turned by 90 degrees matches the same image
   * drawn turned on the other screen, not the image drawn upright.
   */
  fun aspect(
    pixels: IntArray,
    width: Int,
    height: Int,
    toWindow: PxAxisTransform,
    visible: PxRect,
    nodeId: NodeId,
    provenance: String,
    make: (NodeId, PxRect, String, ImageFingerprint) -> InkAspect = ::ImageAspect,
  ): InkAspect? =
    aspect(pixels, width, height, toWindow, visible, nodeId, provenance, perimeterBandPx = 0) {
      id,
      bounds,
      from,
      fingerprint,
      _ ->
      make(id, bounds, from, fingerprint)
    }

  /**
   * Like [aspect] with [PxAxisTransform], and also computes a [PerimeterFingerprint] of the
   * oriented ink box when [perimeterBandPx] is positive.
   */
  fun aspect(
    pixels: IntArray,
    width: Int,
    height: Int,
    toWindow: PxAxisTransform,
    visible: PxRect,
    nodeId: NodeId,
    provenance: String,
    perimeterBandPx: Int,
    make: (NodeId, PxRect, String, ImageFingerprint, PerimeterFingerprint?) -> InkAspect,
  ): InkAspect? =
    aspect(
      toWindow.orient(pixels, width, height),
      toWindow.orientedWidth(width, height),
      toWindow.orientedHeight(width, height),
      toWindow.scaleTranslate,
      visible,
      nodeId,
      provenance,
      perimeterBandPx,
      make,
    )
}
