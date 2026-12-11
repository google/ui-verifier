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

package com.google.uiverification.capture.view

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Outline
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.graphics.drawable.DrawableWrapper
import android.graphics.drawable.LayerDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.AbsSeekBar
import android.widget.CheckedTextView
import android.widget.CompoundButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.Switch
import android.widget.TextView
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.DrawableAspect
import com.google.uiverification.aspect.ImageAspect
import com.google.uiverification.aspect.UnverifiedAspect
import com.google.uiverification.capture.ClipMask
import com.google.uiverification.capture.ImageCandidates
import com.google.uiverification.capture.ImageInk
import com.google.uiverification.capture.PxAxisTransform
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Captures the images a View draws from drawables that its API names (overview.md, Images from
 * Observed Drawing).
 *
 * **Candidates.** A View's public API names the drawables it may draw: [ImageView.getDrawable], the
 * compound drawables of a [TextView] (which include a `MaterialButton` icon), and the drawables
 * that an adapter names for a library widget ([ViewCaptureAdapter.imageCandidates]). Selecting
 * `ImageView` and `TextView` is a contract, as for text: these are the classes that define the
 * getters. A candidate is only a reference; whether and where it is drawn is observed (P1).
 *
 * **Observation.** The View is drawn alone into a bitmap the size of the View, as it is, and then
 * three times for each candidate, with a `SRC_IN` color filter on the drawables that draw for it
 * (the current drawable of a container, the layers of a `LayerDrawable`, the drawable that a
 * wrapper wraps), which keeps their alpha:
 * - transparent, which leaves what is under the image (the hidden rendering);
 * - white, and black.
 *
 * A drawable drawn over pixels `B` with alpha `a` gives `a * white + (1 - a) * B` and `(1 - a) *
 * B`, so the two filtered renderings differ by `a` times white: their difference is the image's own
 * alpha in each pixel, and the rendering as it is minus the black one is the image's own color
 * premultiplied by that alpha. The image is thus separated from the View's background and from
 * anything else under it, as the Compose capture draws an image node alone. The View is drawn
 * without its own alpha and those of its ancestors, which the parent applies: that alpha is the
 * image's opacity ([ViewNode.opacity], [ImageAspect.opacity]), compared apart from the fingerprint.
 * Only the pixels that the hidden rendering changes are the image's: some drawables draw more under
 * a color filter (a `GradientDrawable` without a fill color fills its shape), and a pixel that
 * hiding the drawable leaves as it is shows nothing of it. The hidden rendering also checks the
 * model: there, the black rendering must be `(1 - a)` times it, in its alpha too, and the image's
 * own color must lie between 0 and `a`, within [MODEL_TOLERANCE] levels.
 *
 * **Restore.** Only the color filters of the drawables that draw are changed, and each is set back
 * to what its getter returned, after a copy of the drawable has shown that its getter returns what
 * its setter was given; a drawable that fails this check (for example one without a
 * [Drawable.ConstantState] to copy, such as a progress spinner) is never mutated. Instead, its own
 * offscreen drawing is inspected without calling any setter: if it draws non-transparent ink, its
 * aspect is reported as unverified and unobservable ([CANNOT_RECOLOR]), as when the model check
 * fails; otherwise it draws nothing. A container's own getter is not used: it does not report the
 * filter that it passed to its drawables. The View is drawn once more after all candidates are
 * restored, and must equal the first rendering pixel for pixel. Otherwise, or when the model check
 * fails, the image is reported as an [UnverifiedAspect] at the View's visible bounds rather than
 * guessed (R2).
 *
 * **Source.** The aspect's report-only source is what the first adapter that knows names
 * ([ViewCaptureAdapter.imageSource]), otherwise the resources among the caller's candidates that
 * draw the same at the drawable's intrinsic size ([ImageCandidates]), or `null`.
 *
 * **What is not an image.** A candidate that draws nothing is not reported, except the drawable of
 * an `ImageView`, which is reported as unverified: a View that exists to show an image and shows
 * nothing usually has an image that did not load. An `ImageView` without a drawable is not
 * reported.
 *
 * **Drawables.** The other drawables that the View's public API names are reported as
 * [DrawableAspect]s, which only pair images of the other screen (docs/image_capture.md, "Drawable
 * tier"). The background ([View.getBackground]) of every View is drawn alone, as a Compose node's
 * drawing is: on a transparent bitmap, with the bounds the View draws it with, so that nothing is
 * under it and nothing is changed ([drawAlone]). The others are observed by differential drawing
 * like images: [View.getForeground], [CompoundButton.getButtonDrawable], the check mark of a
 * [CheckedTextView], the compound drawables that show a checkable TextView's toggle state
 * ([choiceIndicators], which are not images), the thumb and track of a [Switch], the drawable a
 * [ProgressBar] shows, the thumb of an [AbsSeekBar], and those an adapter names
 * ([ViewCaptureAdapter.drawableCandidates]); but only for a View that is not a [ViewGroup], since
 * drawing a ViewGroup draws its children too, and a child that hosts Compose lays out its content
 * when drawn, which would change the screen during its capture. A drawable that is also an image
 * candidate is an image only. A drawable that draws nothing or cannot be observed is left out, not
 * reported as unverified, since a drawable never makes a finding; when the View does not draw as
 * before after the candidates are restored, its images are unverified. What a View draws in
 * `onDraw` without naming it through a getter has no candidate (docs/limitation.md, "Icons drawn
 * without a drawable").
 *
 * **Own clip.** A View that clips to its outline ([View.getClipToOutline]) is clipped by the
 * renderer, not by its own drawing, so the capture applies that clip itself to the own pixels of
 * its images and drawables, anti-aliased as the renderer does ([ClipMask]), when the outline is a
 * rectangle or a round rectangle ([android.graphics.Outline.getRect]); a path outline cannot be
 * read, and the images are unverified. A Material `ShapeableImageView` masks its drawable in
 * `onDraw`, which the software drawing sees, and needs nothing (docs/image_capture.md, "The image's
 * own clip"). Clips by ancestors are not part of the image.
 *
 * **Turns.** A View that is turned by a multiple of 90 degrees or mirrored (a negative scale), or
 * whose ancestor is, shows its images turned: the drawing in local pixels is turned and mirrored as
 * it is shown before the aspect is made ([ViewToWindow.axisTransform], [PxAxisTransform]), so its
 * box and fingerprint are those of the image on the screen. Images of a View that is turned by
 * another angle, skewed, or in perspective are reported as unverified, since the aspect describes
 * an axis-aligned box.
 */
object ViewImageCapture {

  /**
   * The largest difference, in 8-bit levels of a channel, between the black rendering and the
   * hidden rendering scaled by `1 - a`, that still fits the model: each rendering is rounded to
   * whole levels, and the colors come back from `Bitmap.getPixels` not premultiplied.
   */
  private const val MODEL_TOLERANCE = 2

  /**
   * Returns the images that the View of [node] draws, with the candidates of [adapters], and its
   * drawables ([DrawableAspect]s).
   */
  fun capture(
    node: ViewNode,
    adapters: List<ViewCaptureAdapter> = emptyList(),
    candidates: ImageCandidates? = null,
    composeToCompose: Boolean = false,
  ): List<Aspect> {
    val view = node.view
    if (view.width <= 0 || view.height <= 0) return emptyList()
    val images = imageCandidates(node, adapters)
    val drawables = drawableCandidates(node, adapters, images)
    val background = view.background?.takeIf { b -> images.none { it === b } }
    if (images.isEmpty() && drawables.isEmpty() && background == null) return emptyList()
    val provenance = ViewTextCapture.provenance(node)
    val toWindow = ViewToWindow.axisTransform(view)
    if (toWindow == null) {
      if (images.isEmpty()) return emptyList()
      return listOf(
        unverified(
          node,
          provenance,
          "image is rotated by an angle that is not a multiple of 90 degrees",
        )
      )
    }
    val clip =
      when (val outlineClip = outlineClip(view)) {
        OutlineClip.None -> null
        OutlineClip.Unreadable -> {
          if (images.isEmpty()) return emptyList()
          return listOf(
            unverified(node, provenance, "image is clipped by an outline that cannot be read")
          )
        }
        is OutlineClip.Mask -> outlineClip.coverage
      }
    val perimeterBandPx =
      if (composeToCompose) ceil(view.resources.displayMetrics.density).toInt().coerceAtLeast(1)
      else 0
    val aspects = ArrayList<Aspect>()
    if (images.isNotEmpty() || drawables.isNotEmpty()) {
      aspects +=
        observeAll(
          node,
          images,
          drawables,
          toWindow,
          provenance,
          clip,
          adapters,
          candidates,
          perimeterBandPx,
        )
    }
    if (background != null) {
      val pixels = drawAlone(view, background)
      if (pixels != null) {
        if (clip != null) ClipMask.apply(pixels, clip)
        val aspect =
          ImageInk.aspect(
            pixels,
            view.width,
            view.height,
            toWindow,
            node.visibleBounds,
            node.id,
            provenance,
            perimeterBandPx,
          ) { id, bounds, from, fingerprint, perimeter ->
            DrawableAspect(id, bounds, from, fingerprint, perimeterFingerprint = perimeter)
          }
        if (aspect != null) aspects += aspect
      }
    }
    return aspects
  }

  /**
   * Observes [images] and [drawables] by differential drawing, masked by [clip] if any, and returns
   * their aspects, or one unverified aspect if the View does not draw as before once they are
   * restored.
   */
  private fun observeAll(
    node: ViewNode,
    images: List<Drawable>,
    drawables: List<Drawable>,
    toWindow: PxAxisTransform,
    provenance: String,
    clip: IntArray?,
    adapters: List<ViewCaptureAdapter>,
    candidates: ImageCandidates?,
    perimeterBandPx: Int = 0,
  ): List<Aspect> {
    val view = node.view
    val before = render(view)
    val observations = ArrayList<Observation>()
    for (drawable in images) {
      observations += observe(view, drawable, before)
    }
    for (drawable in drawables) {
      observations += observe(view, drawable, before)
    }
    if (!render(view).contentEquals(before)) {
      if (images.isEmpty()) return emptyList()
      return listOf(unverified(node, provenance, "drawing the View without its image changed it"))
    }
    val aspects = ArrayList<Aspect>()
    for ((index, observation) in observations.withIndex()) {
      val isImage = index < images.size
      val reason = observation.unverified
      if (reason != null) {
        // The image draws, and its colors do not follow the model or cannot be separated by color
        // filters: its pixels are unobservable, and the diff still checks that the other screen
        // draws an image there. Any other reason leaves the image unverified.
        if (isImage) {
          aspects +=
            UnverifiedAspect(
              node.id,
              node.visibleBounds,
              provenance,
              reason,
              unobservable = reason == MODEL_FAILS || reason == CANNOT_RECOLOR,
            )
        }
        continue
      }
      if (clip != null) ClipMask.apply(observation.pixels, clip)
      val aspect =
        ImageInk.aspect(
          observation.pixels,
          view.width,
          view.height,
          toWindow,
          node.visibleBounds,
          node.id,
          provenance,
          if (isImage) 0 else perimeterBandPx,
          if (isImage) {
            { id, bounds, from, fingerprint, _ ->
              ImageAspect(id, bounds, from, fingerprint, opacity = node.opacity)
            }
          } else {
            { id, bounds, from, fingerprint, perimeter ->
              DrawableAspect(id, bounds, from, fingerprint, perimeterFingerprint = perimeter)
            }
          },
        )
      when {
        aspect is ImageAspect -> {
          aspects +=
            aspect.copy(source = source(node, observation.drawable, aspect, adapters, candidates))
        }
        aspect != null -> {
          aspects += aspect
        }
        observation.drawable === (view as? ImageView)?.drawable && !hasInk(observation.pixels) -> {
          // An image that draws only where ancestors clip the View (a row cut by the window's edge)
          // is not shown, which is not an image that did not load.
          aspects += unverified(node, provenance, NOTHING_DRAWN)
        }
      }
    }
    return aspects
  }

  /**
   * Where [drawable], drawn as [image], came from: as the first of [adapters] that knows names it,
   * otherwise as the [candidates] that draw the same at the drawable's intrinsic size, or `null`.
   */
  private fun source(
    node: ViewNode,
    drawable: Drawable,
    image: ImageAspect,
    adapters: List<ViewCaptureAdapter>,
    candidates: ImageCandidates?,
  ): String? {
    for (adapter in adapters) {
      val source = adapter.imageSource(node, drawable)
      if (source != null) return source
    }
    return candidates?.source(
      image.fingerprint,
      image.bounds.width.roundToInt(),
      image.bounds.height.roundToInt(),
      drawable.intrinsicWidth,
      drawable.intrinsicHeight,
    )
  }

  /** The clip that a View's outline applies to its own drawing. */
  private sealed class OutlineClip {
    /** No clip, or one that changes nothing. */
    object None : OutlineClip()

    /**
     * An outline that is not a rectangle or a round rectangle, which is all the public API
     * describes.
     */
    object Unreadable : OutlineClip()

    /** @property coverage the anti-aliased coverage of the outline in the View's local pixels. */
    class Mask(val coverage: IntArray) : OutlineClip()
  }

  /**
   * Returns the clip of the outline that [view] clips to. The renderer clips to the outline only
   * when [View.getClipToOutline] is set and the outline provider gives a non-empty outline.
   */
  private fun outlineClip(view: View): OutlineClip {
    if (!view.clipToOutline) return OutlineClip.None
    val provider = view.outlineProvider ?: return OutlineClip.None
    val outline = Outline()
    provider.getOutline(view, outline)
    if (outline.isEmpty) return OutlineClip.None
    val rect = Rect()
    if (!outline.getRect(rect)) return OutlineClip.Unreadable
    val radius = outline.radius
    if (
      radius <= 0f &&
        rect.left <= 0 &&
        rect.top <= 0 &&
        rect.right >= view.width &&
        rect.bottom >= view.height
    ) {
      return OutlineClip.None
    }
    val path =
      ClipMask.roundRect(
        rect.left.toFloat(),
        rect.top.toFloat(),
        rect.right.toFloat(),
        rect.bottom.toFloat(),
        radius,
      )
    return OutlineClip.Mask(ClipMask.coverage(path, view.width, view.height))
  }

  /** The image candidates of [node], each once. */
  private fun imageCandidates(node: ViewNode, adapters: List<ViewCaptureAdapter>): List<Drawable> {
    val view = node.view
    val candidates = ArrayList<Drawable>()
    if (view is ImageView) candidates.addCandidate(view.drawable)
    if (view is TextView) {
      val indicators = choiceIndicators(view)
      for (drawable in view.compoundDrawables + view.compoundDrawablesRelative) {
        if (indicators.none { it === drawable }) candidates.addCandidate(drawable)
      }
    }
    for (adapter in adapters) {
      for (drawable in adapter.imageCandidates(node)) {
        candidates.addCandidate(drawable)
      }
    }
    return candidates
  }

  /**
   * The compound drawables of [view] that show its toggle state: the View is checkable, as its
   * accessibility node says, and the drawable draws differently when checked ([drawsCheckedState]),
   * as `?android:attr/listChoiceIndicatorMultiple` set as `android:drawableRight` of a
   * `CheckedTextView` does. Such a drawable is the toggle's glyph, as a [CompoundButton]'s button
   * drawable is: a drawable, not an image, so that it pairs a Compose checkbox's drawing, while the
   * toggle state itself is compared from the accessibility node (docs/image_capture.md, "Choice
   * indicators").
   */
  private fun choiceIndicators(view: TextView): List<Drawable> {
    val info = view.createAccessibilityNodeInfo()
    if (!info.isCheckable) return emptyList()
    val compound = ArrayList<Drawable>()
    for (drawable in view.compoundDrawables + view.compoundDrawablesRelative) {
      compound.addCandidate(drawable)
    }
    if (compound.isEmpty()) return emptyList()
    val indicators = ArrayList<Drawable>()
    for (drawable in compound) {
      if (drawsCheckedState(view, drawable)) indicators += drawable
    }
    return indicators
  }

  /**
   * Whether a copy of [drawable] draws other pixels with `state_checked` than without it, the rest
   * of the View's drawable state kept. The drawable itself is never changed: the copy comes from
   * its constant state, and a drawable without one is not a choice indicator.
   */
  private fun drawsCheckedState(view: View, drawable: Drawable): Boolean {
    if (!drawable.isStateful) return false
    val bounds = drawable.bounds
    val width = bounds.width()
    val height = bounds.height()
    if (width <= 0 || height <= 0) return false
    // With the theme, so that colors given as theme attributes resolve as in the drawable itself,
    // and with its layout direction, which a mirrored drawable draws by.
    val copy =
      drawable.constantState?.newDrawable(view.resources, view.context.theme)?.mutate()
        ?: return false
    copy.layoutDirection = drawable.layoutDirection
    copy.setBounds(0, 0, width, height)
    val base = ArrayList<Int>()
    for (state in view.drawableState) {
      // A drawable state array may end in zeros, which end the state set for a drawable.
      if (state == 0) break
      if (abs(state) != android.R.attr.state_checked) {
        base += state
      }
    }
    copy.state = (base + android.R.attr.state_checked).toIntArray()
    copy.jumpToCurrentState()
    val checked = drawOnce(copy, width, height)
    copy.state = base.toIntArray()
    copy.jumpToCurrentState()
    val unchecked = drawOnce(copy, width, height)
    return !checked.contentEquals(unchecked)
  }

  /** The drawable candidates of [node] that are not among its [images], each once. */
  private fun drawableCandidates(
    node: ViewNode,
    adapters: List<ViewCaptureAdapter>,
    images: List<Drawable>,
  ): List<Drawable> {
    val view = node.view
    // Drawing a ViewGroup draws its children too, and a child may be a Compose host, which lays
    // out its content when drawn: drawing it would change the screen being captured. The
    // background is drawn alone instead (drawAlone).
    if (view is ViewGroup) return emptyList()
    val candidates = ArrayList<Drawable>(images)
    // The background is drawn alone (drawAlone), not by differential drawing.
    candidates.addCandidate(view.background)
    val first = candidates.size
    candidates.addCandidate(view.foreground)
    when (view) {
      is CompoundButton -> candidates.addCandidate(view.buttonDrawable)
      is CheckedTextView -> candidates.addCandidate(view.checkMarkDrawable)
    }
    if (view is TextView) {
      for (drawable in choiceIndicators(view)) {
        candidates.addCandidate(drawable)
      }
    }
    // A Switch is a CompoundButton and an AbsSeekBar is a ProgressBar.
    when (view) {
      is Switch -> {
        candidates.addCandidate(view.thumbDrawable)
        candidates.addCandidate(view.trackDrawable)
      }
      is ProgressBar -> {
        candidates.addCandidate(
          if (view.isIndeterminate) view.indeterminateDrawable else view.progressDrawable
        )
        if (view is AbsSeekBar) candidates.addCandidate(view.thumb)
      }
    }
    for (adapter in adapters) {
      for (drawable in adapter.drawableCandidates(node)) {
        candidates.addCandidate(drawable)
      }
    }
    return candidates.subList(first, candidates.size)
  }

  /**
   * Draws [background], the background of [view], alone on a transparent bitmap the size of the
   * View, and returns its colors, not premultiplied; or `null` if it cannot be drawn as the View
   * draws it.
   *
   * A View draws its background with the bounds `(0, 0, width, height)` at the View's top left
   * corner, whatever its scroll, and sets those bounds before drawing; bounds that differ mean the
   * View has not drawn it since it changed size, and it is left out. The drawable is drawn twice
   * and must give the same pixels both times, which leaves out a drawable that animates. Nothing is
   * changed: no View is drawn and no setter is called.
   */
  private fun drawAlone(view: View, background: Drawable): IntArray? {
    val width = view.width
    val height = view.height
    val bounds = background.bounds
    if (bounds.left != 0 || bounds.top != 0 || bounds.right != width || bounds.bottom != height) {
      return null
    }
    val first = drawOnce(background, width, height)
    val second = drawOnce(background, width, height)
    return if (first.contentEquals(second)) first else null
  }

  private fun drawOnce(drawable: Drawable, width: Int, height: Int): IntArray {
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    drawable.draw(Canvas(bitmap))
    val pixels = IntArray(width * height)
    bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
    bitmap.recycle()
    return pixels
  }

  /** Whether any of [pixels] is not fully transparent. */
  private fun hasInk(pixels: IntArray): Boolean {
    return pixels.any { alphaOf(it) != 0 }
  }

  /**
   * Adds [drawable] to these candidates unless it is already there. Drawables are compared by
   * identity, not with `equals`, which a `Drawable` subclass may override: each drawn drawable is
   * an image of its own, and the same drawable reached twice (a compound drawable is both absolute
   * and relative) is one.
   */
  private fun MutableList<Drawable>.addCandidate(drawable: Drawable?) {
    if (drawable != null && none { it === drawable }) this += drawable
  }

  /**
   * What drawing [drawable] differently showed: its own pixels in the View's local pixels, not
   * premultiplied, or why they could not be observed.
   */
  private class Observation(val drawable: Drawable, val pixels: IntArray, val unverified: String?)

  private fun observe(view: View, drawable: Drawable, before: IntArray): Observation {
    val drawn = ArrayList<Drawable>()
    addDrawn(drawn, drawable)
    for (part in drawn) {
      if (!restoresColorFilter(part)) return observeWithoutRecolor(view, drawable, drawn, before)
    }
    val filters = arrayOfNulls<ColorFilter>(drawn.size)
    for ((index, part) in drawn.withIndex()) filters[index] = part.colorFilter
    val (hidden, white, black) =
      try {
        Triple(
          renderFiltered(view, drawn, Color.TRANSPARENT),
          renderFiltered(view, drawn, Color.WHITE),
          renderFiltered(view, drawn, Color.BLACK),
        )
      } finally {
        for ((index, part) in drawn.withIndex()) part.colorFilter = filters[index]
      }
    val pixels = IntArray(before.size)
    val tolerance = MODEL_TOLERANCE * LEVELS
    for (i in pixels.indices) {
      // Where hiding the drawable changes nothing, it draws nothing that can be seen. Some
      // drawables draw more under a color filter (a GradientDrawable without a fill color fills
      // its shape with the filter's color), so the filtered renderings are not used there.
      if (before[i] == hidden[i]) continue
      val a = observedDrawableAlpha(white[i], black[i])
      if (a == 0) {
        // The white and black SRC_IN filters produced the same pixel (observed alpha 0), yet
        // hiding the drawable changed the pixel beyond rounding tolerance. This happens when the
        // drawable ignores or overrides the color filter set on it (for example, setting its own
        // paint color filter inside draw(), or a VectorDrawable reusing a cached bitmap rendered
        // for another size).
        if (!near(before[i], hidden[i], tolerance)) {
          return Observation(drawable, pixels, MODEL_FAILS)
        }
        continue
      }
      val expectedAlpha = a * LEVELS + alphaOf(hidden[i]) * (MAX_LEVEL - a)
      if (abs(expectedAlpha - alphaOf(black[i]) * LEVELS) > tolerance) {
        // Under SRC_OVER compositing, drawing an opaque black pixel with alpha `a` over
        // `hidden[i]` must produce composite alpha `a + alpha(hidden) * (1 - a)`. A mismatch
        // means the drawable does not composite with standard SRC_OVER blending (for example, it
        // uses a custom BlendMode/Xfermode such as CLEAR or ADD).
        return Observation(drawable, pixels, MODEL_FAILS)
      }
      var color = a shl ALPHA_SHIFT
      for (channel in CHANNELS) {
        val expectedBlack = premultiplied(hidden[i], channel) * (MAX_LEVEL - a) / MAX_LEVEL
        val own = premultiplied(before[i], channel) - premultiplied(black[i], channel)
        if (
          abs(expectedBlack - premultiplied(black[i], channel)) > tolerance ||
            own < -tolerance ||
            own > a * LEVELS + tolerance
        ) {
          // Either the black-filtered rendering did not scale the background channel by `(1 - a)`,
          // or subtracting that background from `before[i]` produced a premultiplied channel `own`
          // outside `[0, a * 255]` (for example, a drawable that ignores the SRC_IN filter on some
          // channels or alters pixels outside standard SRC_OVER blending).
          return Observation(drawable, pixels, MODEL_FAILS)
        }
        val level = ((own.coerceAtLeast(0) + a / 2) / a).coerceIn(0, MAX_LEVEL)
        color = color or (level shl channel)
      }
      pixels[i] = color
    }
    return Observation(drawable, pixels, null)
  }

  /**
   * Observes [drawable], whose color filters cannot be changed and restored on a cloned copy,
   * without mutating any live drawable and without reflection: renders each part of [drawn] onto an
   * offscreen bitmap at its current bounds. If none draws non-transparent ink (or [view] is an
   * [ImageView] with `imageAlpha == 0`), it draws nothing; otherwise it draws pixels that color
   * filters cannot isolate ([CANNOT_RECOLOR], unobservable).
   */
  private fun observeWithoutRecolor(
    view: View,
    drawable: Drawable,
    drawn: List<Drawable>,
    before: IntArray,
  ): Observation {
    if (view is ImageView && view.imageAlpha == 0) {
      return Observation(drawable, IntArray(before.size), null)
    }
    var anyInk = false
    for (part in drawn) {
      val bounds = part.bounds
      val width = bounds.width()
      val height = bounds.height()
      if (width <= 0 || height <= 0) continue
      val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
      val canvas = Canvas(bitmap)
      canvas.translate(-bounds.left.toFloat(), -bounds.top.toFloat())
      part.draw(canvas)
      val pixels = IntArray(width * height)
      bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
      bitmap.recycle()
      if (hasInk(pixels)) {
        anyInk = true
        break
      }
    }
    val reason = CANNOT_RECOLOR.takeIf { anyInk }
    return Observation(drawable, IntArray(before.size), reason)
  }

  /**
   * Recovers the drawable's own alpha in `0..255` at one pixel from the `SRC_IN` white and black
   * renderings.
   *
   * Under standard `SRC_OVER` compositing over a background pixel `B`, painting the drawable white
   * with alpha `a` yields `a * 255 + (1 - a) * B` and painting it black yields `(1 - a) * B`, so
   * `premultiplied(whitePixel) - premultiplied(blackPixel)` equals `a * 255` in each RGB channel.
   */
  private fun observedDrawableAlpha(whitePixel: Int, blackPixel: Int): Int {
    var maxChannelDiff = 0
    for (channel in CHANNELS) {
      maxChannelDiff =
        maxOf(
          maxChannelDiff,
          premultiplied(whitePixel, channel) - premultiplied(blackPixel, channel),
        )
    }
    return (maxChannelDiff + HALF_LEVEL) / LEVELS
  }

  /**
   * Draws [view] with every drawable of [drawn] painted [color] by a `SRC_IN` color filter, which
   * keeps each pixel's alpha; [Color.TRANSPARENT] hides them.
   */
  private fun renderFiltered(view: View, drawn: List<Drawable>, color: Int): IntArray {
    val filter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
    for (part in drawn) part.colorFilter = filter
    return render(view)
  }

  /**
   * Adds the drawables that draw for [drawable] to [drawn], each once: the drawable that a
   * container shows ([Drawable.getCurrent]), every layer of a [LayerDrawable], the drawable that a
   * [DrawableWrapper] wraps, or [drawable] itself. A container applies a color filter to the
   * drawables it holds and does not report it back ([Drawable.getColorFilter] of a
   * `StateListDrawable` is `null` while its current drawable has the filter), so the capture
   * changes and restores the filters of the drawables that draw.
   */
  private fun addDrawn(drawn: MutableList<Drawable>, drawable: Drawable) {
    val current = drawable.current
    when {
      current !== drawable -> addDrawn(drawn, current)
      drawable is LayerDrawable -> {
        for (i in 0 until drawable.numberOfLayers) {
          drawable.getDrawable(i)?.let { addDrawn(drawn, it) }
        }
      }
      drawable is DrawableWrapper -> {
        val wrapped = drawable.drawable ?: return
        addDrawn(drawn, wrapped)
      }
      else -> drawn.addCandidate(drawable)
    }
  }

  /**
   * Whether [drawable]'s getter returns the color filter that its setter was given, so that setting
   * back what the getter returned restores the drawable. This is checked on a new copy of it
   * ([Drawable.ConstantState.newDrawable] and [Drawable.mutate]), which shares nothing that the
   * check changes, so the drawable itself is never changed when it could not be restored.
   */
  private fun restoresColorFilter(drawable: Drawable): Boolean {
    val copy = drawable.constantState?.newDrawable()?.mutate() ?: return false
    val probe = PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN)
    copy.colorFilter = probe
    if (copy.colorFilter !== probe) return false
    copy.colorFilter = null
    return copy.colorFilter == null
  }

  private const val CANNOT_RECOLOR = "image draws but cannot be recolored through its public API"

  private fun alphaOf(color: Int): Int = color ushr ALPHA_SHIFT

  /** Whether [a] and [b], premultiplied, differ by at most [tolerance] in every channel. */
  private fun near(a: Int, b: Int, tolerance: Int): Boolean {
    if (abs(alphaOf(a) - alphaOf(b)) * LEVELS > tolerance) return false
    for (channel in CHANNELS) {
      if (abs(premultiplied(a, channel) - premultiplied(b, channel)) > tolerance) return false
    }
    return true
  }

  private const val MODEL_FAILS = "image does not draw as its color filters predict"

  private const val NOTHING_DRAWN = "image view draws nothing; its image may not load"

  /** Draws [view] alone, in its local pixels, and returns its colors, not premultiplied. */
  private fun render(view: View): IntArray {
    val width = view.width
    val height = view.height
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    // View.draw draws the content shifted by the View's own scroll, as its parent would.
    canvas.translate(-view.scrollX.toFloat(), -view.scrollY.toFloat())
    view.draw(canvas)
    val pixels = IntArray(width * height)
    bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
    bitmap.recycle()
    return pixels
  }

  /** The [channel] of [color] premultiplied by its alpha, in 0..255 * 255. */
  private fun premultiplied(color: Int, channel: Int): Int =
    ((color shr channel) and MAX_LEVEL) * (color ushr ALPHA_SHIFT)

  private fun unverified(node: ViewNode, provenance: String, reason: String) =
    UnverifiedAspect(node.id, node.visibleBounds, provenance, reason)

  private const val MAX_LEVEL = 255
  private const val LEVELS = 255
  private const val HALF_LEVEL = 127
  private const val ALPHA_SHIFT = 24

  /** The shifts of red, green, and blue in an ARGB color. */
  private val CHANNELS = intArrayOf(16, 8, 0)
}
