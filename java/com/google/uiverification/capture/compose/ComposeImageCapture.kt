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

package com.google.uiverification.capture.compose

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Matrix as AndroidMatrix
import android.graphics.Paint as AndroidPaint
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.toSize
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.DrawableAlternative
import com.google.uiverification.aspect.DrawableAspect
import com.google.uiverification.aspect.ImageAspect
import com.google.uiverification.aspect.ImageFingerprint
import com.google.uiverification.aspect.InkAspect
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.PerimeterFingerprint
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.UnverifiedAspect
import com.google.uiverification.capture.ClipMask
import com.google.uiverification.capture.ImageCandidates
import com.google.uiverification.capture.ImageInk
import com.google.uiverification.capture.PxAxisTransform
import com.google.uiverification.capture.PxScaleTranslate
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Captures the images a Compose node draws (overview.md, Images from Observed Drawing).
 *
 * **What an image node is.** A modifier node that both draws and decides the size of its content
 * ([LayoutNodeBridge.DrawNode.measures]): the counterpart of a View drawable with an intrinsic
 * size. `Image`, `Icon`, `Modifier.paint`, and Coil's `AsyncImage` draw with such a node;
 * backgrounds, borders, `drawBehind`, and `Canvas` only draw. Text nodes also draw and measure;
 * they are left out through the text semantics that every text composable sets (a text layout
 * result, or editable text), and so is the node that paints a text field's text below the field's
 * semantics node. No class name, role, or test tag is read (overview.md R4, P2).
 *
 * **Own drawing.** The node's public `DrawModifierNode.draw` runs on a bitmap the size of the area
 * it draws in, with a draw scope whose `drawContent()` draws nothing, so the image is drawn without
 * the backgrounds of earlier modifiers and without the children, as the View capture separates a
 * drawable from what is under it. Content scale, alignment, tint, and alpha are the node's own,
 * since the node's own code draws them. The alpha of the graphics layers of the node and its
 * ancestors is not drawn: it is the image's opacity ([ComposeNode.opacity], [ImageAspect.opacity]),
 * compared apart from the fingerprint.
 *
 * **Own clip.** The drawing is then masked by the clips that the node's own modifiers set outside
 * the draw node (`Modifier.clip`, [LayoutNodeBridge.ownClips]), anti-aliased as the renderer clips
 * the node's layer ([ClipMask]): `Image(Modifier.clip(CircleShape))` is a disc, as a Material
 * `ShapeableImageView` masks its drawable in `onDraw` (docs/image_capture.md, "The image's own
 * clip"). A clip set by an ancestor is not part of the image, as for a View; the node's visible
 * part cuts the ink box. [ImageInk] then makes the aspect, cut to the node's visible part.
 *
 * **Source.** The aspect's report-only source is what the first adapter that knows names from the
 * inspectable values of the modifier element that created the node and the values of the node's own
 * semantics properties ([ComposeCaptureAdapter.imageSource]), otherwise the resources among the
 * caller's candidates that draw the same at the intrinsic size of the element's `Painter`
 * ([ImageCandidates]), or `null`. `painterResource` keeps no resource id, so without an adapter the
 * source is unknown.
 *
 * **Turns.** A node that a graphics layer (`Modifier.rotate`, `graphicsLayer`) or a View around the
 * composition turns by a multiple of 90 degrees or mirrors shows its image turned: the own drawing
 * is turned and mirrored as it is shown before the aspect is made ([PxAxisTransform]), as the View
 * capture does, so that equal turns on both screens match and a turned image does not match an
 * upright one.
 *
 * **Unverified.** A node whose visibility is uncertain ([ComposeNode.visibilityUnverified]), a node
 * that is turned by an angle that is not a multiple of 90 degrees or skewed, a node whose drawing
 * fails outside the real draw pass, and an image node that draws nothing (usually an image that did
 * not load, such as an `AsyncImage` under Robolectric without an image loader that can load it) are
 * reported as [UnverifiedAspect]s.
 *
 * **Drawables.** Every other draw node, such as a background, a border, `drawBehind`, or `Canvas`,
 * is drawn alone the same way and reported as a [DrawableAspect], text nodes included, so that it
 * can pair an image of the View screen drawn as something else (docs/image_capture.md, "Drawable
 * tier"). A drawable that draws nothing or cannot be observed is left out, not reported as
 * unverified: a drawable never makes a finding. The node that paints a text field's text is left
 * out entirely.
 *
 * Not part of the image: a clip set by an ancestor, and what the node draws outside the area it
 * draws in.
 */
object ComposeImageCapture {

  /**
   * The aspects and same-coordinator OR-alternative drawable groups captured from one Compose node.
   *
   * [drawableAlternatives] reference indices into [aspects] (0-based within this node's aspects).
   */
  class NodeCapture(
    val aspects: List<Aspect>,
    val drawableAlternatives: List<DrawableAlternative> = emptyList(),
  )

  /**
   * Returns the images of [node], one aspect per image node, each with the source that the first of
   * [adapters] that knows names, and its drawables, one [DrawableAspect] per other draw node that
   * draws something.
   */
  fun capture(
    node: ComposeNode,
    adapters: List<ComposeCaptureAdapter> = emptyList(),
    candidates: ImageCandidates? = null,
    recomputeLayerBlocks: Boolean = false,
    reportDrawableUnverified: Boolean = false,
  ): List<Aspect> =
    captureWithAlternatives(
        node,
        adapters,
        candidates,
        recomputeLayerBlocks = recomputeLayerBlocks,
        reportDrawableUnverified = reportDrawableUnverified,
        composeToCompose = false,
      )
      .aspects

  /**
   * Like [capture], and when [composeToCompose] is `true`, computes a density-invariant
   * `ceil(1.dp)` [PerimeterFingerprint] on every [DrawableAspect] and builds same-coordinator
   * composited [DrawableAlternative]s for runs of >= 2 overlapping non-measuring draw nodes.
   */
  @OptIn(ComposeInternalsWorkaround::class) // drawNodes; checked by ComposeImageCaptureTest.
  fun captureWithAlternatives(
    node: ComposeNode,
    adapters: List<ComposeCaptureAdapter> = emptyList(),
    candidates: ImageCandidates? = null,
    recomputeLayerBlocks: Boolean = false,
    reportDrawableUnverified: Boolean = false,
    composeToCompose: Boolean = false,
  ): NodeCapture {
    if (paintsTextFieldText(node)) return NodeCapture(emptyList())
    val hasText = hasText(node)
    val perimeterBandPx =
      if (composeToCompose) ceil(node.layoutInfo.density.density).toInt().coerceAtLeast(1) else 0
    val aspects = ArrayList<Aspect>()
    val alternatives = ArrayList<DrawableAlternative>()
    var openCoords: LayoutCoordinates? = null
    val openEntries = ArrayList<DrawableEntry>()
    var openHasUnverified = false

    fun flushRun() {
      if (composeToCompose && !openHasUnverified && openEntries.size >= 2) {
        compositeAlternative(node, openEntries, recomputeLayerBlocks, perimeterBandPx)?.let {
          alternatives += it
        }
      }
      openCoords = null
      openEntries.clear()
      openHasUnverified = false
    }

    for (drawNode in LayoutNodeBridge.drawNodes(node.layoutInfo)) {
      if (!drawNode.measures) {
        if (openCoords !== drawNode.coordinates) {
          flushRun()
          openCoords = drawNode.coordinates
        }
        val aspect =
          drawable(node, drawNode, recomputeLayerBlocks, reportDrawableUnverified, perimeterBandPx)
        when (aspect) {
          is DrawableAspect -> {
            val index = aspects.size
            aspects += aspect
            openEntries += DrawableEntry(index, drawNode, aspect)
          }
          is UnverifiedAspect -> {
            aspects += aspect
            openHasUnverified = true
          }
          null -> {}
          else -> aspects += aspect
        }
      } else {
        flushRun()
        val aspect =
          if (!hasText) image(node, drawNode, recomputeLayerBlocks, composeToCompose) else null
        when {
          aspect is ImageAspect && (adapters.isNotEmpty() || candidates != null) ->
            aspects += aspect.copy(source = source(node, drawNode, aspect, adapters, candidates))
          aspect != null -> aspects += aspect
        }
      }
    }
    flushRun()
    return NodeCapture(aspects, alternatives)
  }

  private class DrawableEntry(
    val aspectIndex: Int,
    val drawNode: LayoutNodeBridge.DrawNode,
    val aspect: DrawableAspect,
  )

  private fun compositeAlternative(
    node: ComposeNode,
    entries: List<DrawableEntry>,
    recomputeLayerBlocks: Boolean,
    perimeterBandPx: Int,
  ): DrawableAlternative? {
    var unionLeft = Float.POSITIVE_INFINITY
    var unionTop = Float.POSITIVE_INFINITY
    var unionRight = Float.NEGATIVE_INFINITY
    var unionBottom = Float.NEGATIVE_INFINITY
    for (entry in entries) {
      val b = entry.aspect.bounds
      unionLeft = minOf(unionLeft, b.left)
      unionTop = minOf(unionTop, b.top)
      unionRight = maxOf(unionRight, b.right)
      unionBottom = maxOf(unionBottom, b.bottom)
    }
    val unionBounds = PxRect(unionLeft, unionTop, unionRight, unionBottom)
    for (entry in entries) {
      if (iou(entry.aspect.bounds, unionBounds) < COMPOSITE_MIN_IOU) return null
    }
    val first = entries[0].drawNode
    val coordinates = first.coordinates
    val width = coordinates.size.width
    val height = coordinates.size.height
    if (width <= 0 || height <= 0) return null
    val toWindow = toWindow(coordinates) ?: return null
    val drawNodes = ArrayList<LayoutNodeBridge.DrawNode>(entries.size)
    val memberIndices = ArrayList<Int>(entries.size)
    for (entry in entries) {
      drawNodes += entry.drawNode
      memberIndices += entry.aspectIndex
    }
    val pixels =
      try {
        drawChained(node, drawNodes, width, height)
      } catch (e: RuntimeException) {
        return null
      }
    if (!clip(node, first, pixels, recomputeLayerBlocks)) return null
    val provenance = ComposeTextCapture.provenance(node)
    val make =
      {
        id: NodeId,
        bounds: PxRect,
        from: String,
        fingerprint: ImageFingerprint,
        perimeter: PerimeterFingerprint? ->
        DrawableAspect(id, bounds, from, fingerprint, opacity = node.opacity, perimeter)
      }
    val composite =
      ImageInk.aspect(
        pixels,
        width,
        height,
        toWindow,
        node.visibleBounds,
        node.id,
        provenance,
        perimeterBandPx,
        make,
      ) as? DrawableAspect ?: return null
    return DrawableAlternative(memberIndices, composite)
  }

  private fun iou(a: PxRect, b: PxRect): Float {
    val ixLeft = maxOf(a.left, b.left)
    val ixTop = maxOf(a.top, b.top)
    val ixRight = minOf(a.right, b.right)
    val ixBottom = minOf(a.bottom, b.bottom)
    val ixArea = maxOf(0f, ixRight - ixLeft) * maxOf(0f, ixBottom - ixTop)
    val unionArea = a.width * a.height + b.width * b.height - ixArea
    return if (unionArea <= 0f) 0f else ixArea / unionArea
  }

  /**
   * Where [image], drawn by [drawNode], came from: as the first of [adapters] that knows names it
   * from the inspectable values of the modifier element that created the node ([elementValues]) and
   * the node's semantics values ([semanticsValues]), otherwise as the [candidates] that draw the
   * same at the intrinsic size of the element's `Painter`, or `null`.
   *
   * The adapters are asked in the order the caller lists them. Each adapter names only the elements
   * of its own image library (Coil's `AsyncImage` request, for example), so the order matters only
   * if two adapters claim the same element, which the adapters shipped with the oracle do not.
   */
  @OptIn(ComposeInternalsWorkaround::class)
  private fun source(
    node: ComposeNode,
    drawNode: LayoutNodeBridge.DrawNode,
    image: ImageAspect,
    adapters: List<ComposeCaptureAdapter>,
    candidates: ImageCandidates?,
  ): String? {
    if (adapters.isNotEmpty()) {
      val values =
        if (adapters.any { it.readsModifierValues() }) {
          LayoutNodeBridge.modifierValues(node.layoutInfo, drawNode.coordinates)
        } else {
          emptyList()
        }
      val semanticsValues = semanticsValues(node)
      if (values.isNotEmpty() || semanticsValues.isNotEmpty()) {
        for (adapter in adapters) {
          val source = adapter.imageSource(values, semanticsValues)
          if (source != null) return source
        }
      }
    }
    if (candidates == null) return null
    var intrinsicWidth = 0
    var intrinsicHeight = 0
    val painter = LayoutNodeBridge.painter(node.layoutInfo, drawNode.coordinates)
    if (painter != null) {
      val size = painter.intrinsicSize
      if (size.isSpecified && size.width.isFinite() && size.height.isFinite()) {
        intrinsicWidth = size.width.roundToInt()
        intrinsicHeight = size.height.roundToInt()
      }
    }
    return candidates.source(
      image.fingerprint,
      image.bounds.width.roundToInt(),
      image.bounds.height.roundToInt(),
      intrinsicWidth,
      intrinsicHeight,
    )
  }

  /** The values of the semantics properties set on [node] itself, not merged with its children. */
  private fun semanticsValues(node: ComposeNode): List<Any?> {
    val config = LayoutNodeBridge.semanticsConfiguration(node.layoutInfo) ?: return emptyList()
    return config.map { it.value }
  }

  /**
   * Whether [node] paints the text of a text field around it. A text field paints its text with a
   * node below the one that holds its editable text semantics, which has no text semantics of its
   * own ([ComposeTextCapture.textFieldPainter]); the text capture captures that text.
   */
  private fun paintsTextFieldText(node: ComposeNode): Boolean {
    var ancestor = node.layoutInfo.parentInfo
    while (ancestor != null) {
      if (ComposeTextCapture.textFieldPainter(ancestor) === node.layoutInfo) return true
      ancestor = ancestor.parentInfo
    }
    return false
  }

  private fun hasText(node: ComposeNode): Boolean {
    val config = LayoutNodeBridge.semanticsConfiguration(node.layoutInfo) ?: return false
    return config.getOrNull(SemanticsActions.GetTextLayoutResult) != null ||
      SemanticsProperties.EditableText in config
  }

  private fun image(
    node: ComposeNode,
    drawNode: LayoutNodeBridge.DrawNode,
    recomputeLayerBlocks: Boolean,
    composeToCompose: Boolean,
  ): Aspect? {
    val provenance = ComposeTextCapture.provenance(node)
    val coordinates = drawNode.coordinates
    val width = coordinates.size.width
    val height = coordinates.size.height
    if (width <= 0 || height <= 0) return null
    node.visibilityUnverified?.let {
      return unverified(node, provenance, it)
    }
    val toWindow = toWindow(coordinates)
    if (toWindow == null && !composeToCompose) return unverified(node, provenance, ROTATED)
    val pixels =
      try {
        draw(node, drawNode, width, height)
      } catch (e: RuntimeException) {
        return unverified(node, provenance, "image cannot be drawn alone: $e")
      }
    if (!clip(node, drawNode, pixels, recomputeLayerBlocks)) {
      return unverified(node, provenance, "image clip is rotated or scaled")
    }
    val make = { id: NodeId, bounds: PxRect, from: String, fingerprint: ImageFingerprint ->
      ImageAspect(id, bounds, from, fingerprint, opacity = node.opacity)
    }
    val aspect =
      if (toWindow != null) {
        ImageInk.aspect(
          pixels,
          width,
          height,
          toWindow,
          node.visibleBounds,
          node.id,
          provenance,
          make,
        )
      } else {
        transformedAspect(
          pixels,
          width,
          height,
          coordinates,
          node.visibleBounds,
          node.id,
          provenance,
          perimeterBandPx = 0,
          unverifiedReason = ROTATED,
        ) { id, bounds, from, fingerprint, _ ->
          make(id, bounds, from, fingerprint)
        }
      }
    return aspect
      ?: unverified(node, provenance, "image node draws nothing; its image may not load")
  }

  /**
   * Returns the drawable of a draw node that does not measure, or `null` when it draws nothing.
   * When [reportUnverified] is `true` (Compose-to-Compose comparisons where drawables decide),
   * rotated drawables are rasterized through their 2D window affine transform so smooth rotation
   * animations are verified instead of reporting false `UNVERIFIED`, and truly unobservable
   * drawables (e.g. throwing draw lambdas, 3D perspective, or degenerate transforms) are reported
   * as [UnverifiedAspect]s instead of being silently dropped.
   */
  private fun drawable(
    node: ComposeNode,
    drawNode: LayoutNodeBridge.DrawNode,
    recomputeLayerBlocks: Boolean,
    reportUnverified: Boolean,
    perimeterBandPx: Int = 0,
  ): Aspect? {
    val coordinates = drawNode.coordinates
    val width = coordinates.size.width
    val height = coordinates.size.height
    if (width <= 0 || height <= 0) return null
    val provenance = ComposeTextCapture.provenance(node)
    if (node.visibilityUnverified != null) {
      return if (reportUnverified) unverified(node, provenance, node.visibilityUnverified) else null
    }
    val toWindow = toWindow(coordinates)
    if (toWindow == null && !reportUnverified) return null
    val pixels =
      try {
        draw(node, drawNode, width, height)
      } catch (e: RuntimeException) {
        return if (reportUnverified) {
          unverified(node, provenance, "drawable cannot be drawn alone: $e")
        } else {
          null
        }
      }
    if (!clip(node, drawNode, pixels, recomputeLayerBlocks)) {
      return if (reportUnverified) {
        unverified(node, provenance, "drawable clip is rotated or scaled")
      } else {
        null
      }
    }
    val make =
      {
        id: NodeId,
        bounds: PxRect,
        from: String,
        fingerprint: ImageFingerprint,
        perimeter: PerimeterFingerprint? ->
        DrawableAspect(id, bounds, from, fingerprint, opacity = node.opacity, perimeter)
      }
    if (toWindow != null) {
      return ImageInk.aspect(
        pixels,
        width,
        height,
        toWindow,
        node.visibleBounds,
        node.id,
        provenance,
        perimeterBandPx,
        make,
      )
    }
    return transformedAspect(
      pixels,
      width,
      height,
      coordinates,
      node.visibleBounds,
      node.id,
      provenance,
      perimeterBandPx,
      unverifiedReason = "drawable is rotated or skewed",
      make = make,
    )
  }

  /**
   * Renders [pixels] (drawn in [coordinates]' local `width x height` space) into its window-space
   * axis-aligned bounding box through the 2D affine map of [coordinates], then builds the aspect
   * via [ImageInk.aspect]. Returns an [UnverifiedAspect] when the transform is non-affine (e.g. 3D
   * perspective), degenerate, non-finite, or exceeds [MAX_TRANSFORMED_DIM].
   */
  @SuppressLint("UseKtx") // Avoids core-ktx: this code is compiled into each evaluated app.
  private fun transformedAspect(
    pixels: IntArray,
    width: Int,
    height: Int,
    coordinates: LayoutCoordinates,
    visibleBounds: PxRect,
    nodeId: NodeId,
    provenance: String,
    perimeterBandPx: Int,
    unverifiedReason: String,
    make: (NodeId, PxRect, String, ImageFingerprint, PerimeterFingerprint?) -> InkAspect,
  ): Aspect? {
    val w = width.toFloat()
    val h = height.toFloat()
    val c0 = coordinates.localToWindow(Offset.Zero)
    val c1 = coordinates.localToWindow(Offset(w, 0f))
    val c2 = coordinates.localToWindow(Offset(0f, h))
    val c3 = coordinates.localToWindow(Offset(w, h))
    if (
      !c0.x.isFinite() ||
        !c0.y.isFinite() ||
        !c1.x.isFinite() ||
        !c1.y.isFinite() ||
        !c2.x.isFinite() ||
        !c2.y.isFinite() ||
        !c3.x.isFinite() ||
        !c3.y.isFinite()
    ) {
      return UnverifiedAspect(nodeId, visibleBounds, provenance, unverifiedReason)
    }
    // Reject non-affine (3D perspective) transforms where the 4th corner diverges from the
    // parallelogram spanned by c0, c1, c2.
    val expectedC3X = c1.x + c2.x - c0.x
    val expectedC3Y = c1.y + c2.y - c0.y
    if (
      abs(c3.x - expectedC3X) > AFFINE_TOLERANCE_PX || abs(c3.y - expectedC3Y) > AFFINE_TOLERANCE_PX
    ) {
      return UnverifiedAspect(nodeId, visibleBounds, provenance, unverifiedReason)
    }
    val a = (c1.x - c0.x) / w
    val b = (c2.x - c0.x) / h
    val c = (c1.y - c0.y) / w
    val d = (c2.y - c0.y) / h
    val det = a * d - b * c
    if (abs(det) < MIN_AFFINE_DET) {
      return UnverifiedAspect(nodeId, visibleBounds, provenance, unverifiedReason)
    }
    val minX = floor(minOf(c0.x, c1.x, c2.x, c3.x)).toInt()
    val minY = floor(minOf(c0.y, c1.y, c2.y, c3.y)).toInt()
    val maxX = ceil(maxOf(c0.x, c1.x, c2.x, c3.x)).toInt()
    val maxY = ceil(maxOf(c0.y, c1.y, c2.y, c3.y)).toInt()
    val outW = maxX - minX
    val outH = maxY - minY
    if (outW <= 0 || outH <= 0) return null
    if (outW > MAX_TRANSFORMED_DIM || outH > MAX_TRANSFORMED_DIM) {
      return UnverifiedAspect(nodeId, visibleBounds, provenance, unverifiedReason)
    }
    val matrix = AndroidMatrix()
    val mapped =
      matrix.setPolyToPoly(
        floatArrayOf(0f, 0f, w, 0f, 0f, h),
        0,
        floatArrayOf(c0.x - minX, c0.y - minY, c1.x - minX, c1.y - minY, c2.x - minX, c2.y - minY),
        0,
        3,
      )
    if (!mapped) return UnverifiedAspect(nodeId, visibleBounds, provenance, unverifiedReason)
    val srcBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    var dstBitmap: Bitmap? = null
    val dstPixels =
      try {
        val dst = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        dstBitmap = dst
        srcBitmap.setPixels(pixels, 0, width, 0, 0, width, height)
        val canvas = AndroidCanvas(dst)
        val paint = AndroidPaint(AndroidPaint.FILTER_BITMAP_FLAG or AndroidPaint.ANTI_ALIAS_FLAG)
        canvas.drawBitmap(srcBitmap, matrix, paint)
        IntArray(outW * outH).also { dst.getPixels(it, 0, outW, 0, 0, outW, outH) }
      } finally {
        srcBitmap.recycle()
        dstBitmap?.recycle()
      }
    return ImageInk.aspect(
      dstPixels,
      outW,
      outH,
      PxScaleTranslate(1f, 1f, minX.toFloat(), minY.toFloat()),
      visibleBounds,
      nodeId,
      provenance,
      perimeterBandPx,
      make,
    )
  }

  /**
   * Composites [drawNodes] onto one bitmap by chaining [ContentDrawScope.drawContent] in modifier
   * chain order, reproducing Compose's exact paint z-order (e.g. `BorderModifierNode` drawing after
   * `drawContent()` on top of an inner `BackgroundNode` in Material 3 `OutlinedCard`).
   */
  @SuppressLint("UseKtx") // Avoids core-ktx: this code is compiled into each evaluated app.
  private fun drawChained(
    node: ComposeNode,
    drawNodes: List<LayoutNodeBridge.DrawNode>,
    width: Int,
    height: Int,
  ): IntArray {
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    try {
      val layout = node.layoutInfo
      CanvasDrawScope().draw(
        layout.density,
        layout.layoutDirection,
        Canvas(AndroidCanvas(bitmap)),
        drawNodes[0].coordinates.size.toSize(),
      ) {
        ChainedDrawingScope(this, drawNodes, index = 0).drawContent()
      }
      val pixels = IntArray(width * height)
      bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
      return pixels
    } finally {
      bitmap.recycle()
    }
  }

  /** Runs the node's own drawing on a bitmap and returns its colors, not premultiplied. */
  @SuppressLint("UseKtx") // Avoids core-ktx: this code is compiled into each evaluated app.
  private fun draw(
    node: ComposeNode,
    drawNode: LayoutNodeBridge.DrawNode,
    width: Int,
    height: Int,
  ): IntArray {
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    try {
      val layout = node.layoutInfo
      CanvasDrawScope().draw(
        layout.density,
        layout.layoutDirection,
        Canvas(AndroidCanvas(bitmap)),
        drawNode.coordinates.size.toSize(),
      ) {
        val scope = OwnDrawingScope(this)
        with(drawNode.node) { scope.draw() }
      }
      val pixels = IntArray(width * height)
      bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
      return pixels
    } finally {
      bitmap.recycle()
    }
  }

  /**
   * Masks [pixels], the own drawing of [drawNode], with the clips of the node's own modifiers
   * outside it ([LayoutNodeBridge.ownClips]), as the renderer clips the node's layer: each clip's
   * outline, built for the clip's own size, is placed where the clip lies relative to the draw node
   * and applied as an anti-aliased mask ([ClipMask]). A clip that covers the whole drawing changes
   * nothing. Returns `false` if a clip cannot be placed because it is rotated or scaled relative to
   * the draw node, which the mask cannot describe.
   */
  @OptIn(ComposeInternalsWorkaround::class) // ownClips; checked by ComposeImageClipTest.
  private fun clip(
    node: ComposeNode,
    drawNode: LayoutNodeBridge.DrawNode,
    pixels: IntArray,
    recomputeLayerBlocks: Boolean,
  ): Boolean {
    val coordinates = drawNode.coordinates
    val width = coordinates.size.width
    val height = coordinates.size.height
    val layout = node.layoutInfo
    for (clip in LayoutNodeBridge.ownClips(layout, drawNode, recomputeLayerBlocks)) {
      val clipSize = clip.coordinates.size
      val origin = coordinates.localPositionOf(clip.coordinates, Offset.Zero)
      val right =
        coordinates.localPositionOf(clip.coordinates, Offset(clipSize.width.toFloat(), 0f))
      val bottom =
        coordinates.localPositionOf(clip.coordinates, Offset(0f, clipSize.height.toFloat()))
      if (
        abs(right.y - origin.y) > CLIP_ROUNDING_PX ||
          abs(bottom.x - origin.x) > CLIP_ROUNDING_PX ||
          abs((right.x - origin.x) - clipSize.width.toFloat()) > CLIP_ROUNDING_PX ||
          abs((bottom.y - origin.y) - clipSize.height.toFloat()) > CLIP_ROUNDING_PX
      ) {
        return false
      }
      val outline =
        clip.shape.createOutline(clipSize.toSize(), layout.layoutDirection, layout.density)
      if (outline is Outline.Rectangle) {
        val r = outline.rect
        if (
          origin.x + r.left <= 0f &&
            origin.y + r.top <= 0f &&
            origin.x + r.right >= width &&
            origin.y + r.bottom >= height
        ) {
          continue
        }
      }
      val path = Path().apply { addOutline(outline) }.asAndroidPath()
      path.offset(origin.x, origin.y)
      ClipMask.apply(pixels, ClipMask.coverage(path, width, height))
    }
    return true
  }

  /** A draw scope in which the content after the node, its children included, draws nothing. */
  private class OwnDrawingScope(scope: DrawScope) : ContentDrawScope, DrawScope by scope {
    override fun drawContent() {}
  }

  /**
   * A draw scope whose [drawContent] runs the next draw node in a same-coordinator group, stopping
   * after the last node in the group so children and inner coordinators are not drawn.
   */
  private class ChainedDrawingScope(
    private val scope: DrawScope,
    private val drawNodes: List<LayoutNodeBridge.DrawNode>,
    private val index: Int,
  ) : ContentDrawScope, DrawScope by scope {
    override fun drawContent() {
      if (index >= drawNodes.size) return
      val next = ChainedDrawingScope(scope, drawNodes, index + 1)
      with(drawNodes[index].node) { next.draw() }
    }
  }

  /**
   * Returns how [coordinates] map to the window, turns by multiples of 90 degrees and mirrors
   * included ([PxAxisTransform]), or `null` if they are turned by another angle or skewed, which
   * the axis-aligned aspect cannot describe. The map is read from where the origin and the ends of
   * the two edges from it are shown.
   *
   * Compose computes the matrix of a graphics layer with `sin` and `cos` in floats, which are not
   * exact at multiples of 90 degrees: `cos` of 90 degrees is -4.4e-8, so a 48-pixel edge turned by
   * 90 degrees leans by 2e-6 pixels, and `Icon(Modifier.rotate(90f))` was unverified for it. A
   * component of the map smaller than [FLOAT_NOISE] times the largest one is that rounding, and is
   * read as zero: it moves no pixel by more than [FLOAT_NOISE] times the size of the node, and the
   * smallest turn it hides is 0.0006 degrees.
   */
  private fun toWindow(coordinates: LayoutCoordinates): PxAxisTransform? {
    val width = coordinates.size.width
    val height = coordinates.size.height
    val origin = coordinates.localToWindow(Offset.Zero)
    val right = coordinates.localToWindow(Offset(width.toFloat(), 0f))
    val bottom = coordinates.localToWindow(Offset(0f, height.toFloat()))
    val scaleX = (right.x - origin.x) / width
    val skewX = (bottom.x - origin.x) / height
    val skewY = (right.y - origin.y) / width
    val scaleY = (bottom.y - origin.y) / height
    val noise = FLOAT_NOISE * maxOf(abs(scaleX), abs(skewX), abs(skewY), abs(scaleY))
    return PxAxisTransform.of(
      scaleX = if (abs(scaleX) <= noise) 0f else scaleX,
      skewX = if (abs(skewX) <= noise) 0f else skewX,
      skewY = if (abs(skewY) <= noise) 0f else skewY,
      scaleY = if (abs(scaleY) <= noise) 0f else scaleY,
      translateX = origin.x,
      translateY = origin.y,
      width = width,
      height = height,
    )
  }

  /**
   * The relative size below which a component of a node's map to the window is the rounding of
   * floats ([toWindow]): 200 times the 4.4e-8 of `cos` at 90 degrees.
   */
  private const val FLOAT_NOISE = 1e-5f

  /**
   * Tolerance in pixels when comparing a clip coordinator's mapped edges against its integer size
   * ([clip]), absorbing IEEE-754 float cancellation at fractional coordinates while still rejecting
   * scaled or rotated clips.
   */
  private const val CLIP_ROUNDING_PX = 1e-3f

  /**
   * Minimum ink-box IoU against the run's union box for a same-coordinator draw-node run to form a
   * composited [DrawableAlternative] (keeps small localized decorations such as corner badges
   * separate from full-card backgrounds).
   */
  private const val COMPOSITE_MIN_IOU = 0.80f
  private const val AFFINE_TOLERANCE_PX = 1f
  private const val MIN_AFFINE_DET = 1e-4f
  private const val MAX_TRANSFORMED_DIM = 4096

  /** Why an image that is turned by an angle that is not a multiple of 90 degrees is unverified. */
  internal const val ROTATED = "image is rotated by an angle that is not a multiple of 90 degrees"

  private fun unverified(node: ComposeNode, provenance: String, reason: String) =
    UnverifiedAspect(node.id, node.visibleBounds, provenance, reason)
}
