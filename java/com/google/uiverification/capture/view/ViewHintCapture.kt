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

import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.view.Gravity
import android.view.ViewGroup
import android.widget.TextView
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.HintAspect
import com.google.uiverification.aspect.UnverifiedAspect
import com.google.uiverification.capture.PxPoint

/**
 * Extracts the hint a [TextView] draws while its text is empty.
 *
 * [TextView.onDraw] draws its hint layout instead of its text layout when the hint is set and the
 * text is empty, with the same paint, in [TextView.getCurrentHintTextColor]. The hint is read from
 * [TextView.getHint]. A library that overrides `getHint()` to return a hint the field does not draw
 * (a Material `TextInputEditText` inside a `TextInputLayout` returns the layout's label) declares
 * it with [ViewCaptureAdapter.ownsHint], and [ViewCapture] does not call this capture.
 *
 * The hint layout is not public. The capture builds the same layout from public values (see
 * [hintLayout]) and places it where `onDraw` draws it (see [hintOrigin]); `ViewHintInkTest` checks
 * the result against the drawn pixels. Nothing is drawn and the TextView is not changed.
 */
object ViewHintCapture {

  /**
   * Returns the hint aspect of [node], an [UnverifiedAspect] if the hint cannot be observed, or
   * `null` if no hint is drawn.
   *
   * The aspect has three parts, each from its own function: the content ([drawnHint]), the geometry
   * ([geometry]), and the style ([style]).
   */
  fun capture(node: ViewNode): Aspect? {
    val textView = node.view as? TextView ?: return null
    val hint =
      when (val drawn = drawnHint(textView)) {
        DrawnHint.None -> return null
        DrawnHint.NotLaidOut -> return unverified(node, "hint is not laid out")
        is DrawnHint.Hint -> drawn
      }
    val lines =
      when (val geometry = geometry(node, textView, hint)) {
        Geometry.NoInk -> return null
        is Geometry.Unverified -> return unverified(node, geometry.reason)
        is Geometry.Lines -> geometry.lines
      }
    return HintAspect(
      node.id,
      lines.bounds,
      ViewTextCapture.provenance(node),
      hint.content,
      lines.lineCount,
      lines.firstBaseline,
      lines.lastBaseline,
      style(textView, hint, lines.fontSize),
    )
  }

  // Content.

  /** Whether and which hint a TextView draws; see [drawnHint]. */
  private sealed interface DrawnHint {
    /** No hint is drawn: there is none, it is blank, or the text is drawn instead. */
    data object None : DrawnHint

    /** The layouts are not rebuilt yet, so whether the next frame draws the hint is unknown. */
    data object NotLaidOut : DrawnHint

    /**
     * The hint is drawn.
     *
     * @property hint the hint as `getHint()` returns it, with its spans.
     * @property content [hint] as text, trimmed.
     * @property textLayout the TextView's layout of its empty text.
     */
    class Hint(val hint: CharSequence, val content: String, val textLayout: Layout) : DrawnHint
  }

  /**
   * Returns the hint [textView] draws: [TextView.getHint], when it is not blank and the text layout
   * is empty.
   *
   * As for the text (docs/text_capture.md D2), the TextView drops its layouts when its text changes
   * and rebuilds them in the next layout pass. Until then the screen still shows the previous
   * frame; if the new text is empty, whether the next frame draws the hint is not known yet.
   */
  private fun drawnHint(textView: TextView): DrawnHint {
    val hint = textView.hint ?: return DrawnHint.None
    val content = hint.toString().trim()
    if (content.isEmpty()) return DrawnHint.None
    val textLayout = textView.layout
    if (textLayout == null) {
      return if (textView.text.isNullOrEmpty()) DrawnHint.NotLaidOut else DrawnHint.None
    }
    if (textLayout.text.isNotEmpty()) return DrawnHint.None
    return DrawnHint.Hint(hint, content, textLayout)
  }

  // Geometry.

  /** Where a hint is drawn; see [geometry]. */
  private sealed interface Geometry {
    /** The hint is made only of zero-width characters and draws nothing. */
    data object NoInk : Geometry

    /** Where the hint is drawn cannot be computed, for [reason]. */
    class Unverified(val reason: String) : Geometry

    /** The hint's lines, placed in the window. */
    class Lines(val lines: ViewTextCapture.LineGeometry) : Geometry
  }

  /**
   * Places the lines of [hint] in the window: it builds the hint layout ([hintLayout]), puts its
   * origin where `onDraw` draws it ([hintOrigin]), and maps it to the window like text
   * ([ViewTextCapture.lineGeometry]).
   */
  private fun geometry(node: ViewNode, textView: TextView, hint: DrawnHint.Hint): Geometry {
    if (isLaidOutWithOpticalBounds(textView)) {
      return Geometry.Unverified("hint is in a layout with optical bounds")
    }
    val toWindow =
      ViewToWindow.transform(textView)
        ?: return Geometry.Unverified("hint is rotated, skewed, or mirrored")
    val hintLayout =
      hintLayout(textView, hint.hint, hint.textLayout)
        ?: return Geometry.Unverified("hint is not located before Android 10")
    val extent = ViewTextCapture.horizontalExtentPx(hintLayout) ?: return Geometry.NoInk
    return Geometry.Lines(
      ViewTextCapture.lineGeometry(
        hintLayout,
        hintOrigin(textView, hintLayout),
        extent,
        textView.textSize,
        toWindow,
      )
    )
  }

  /**
   * Builds the layout [TextView] draws [hint] with, or returns `null` before Android 10.
   *
   * `TextView.makeNewLayout` builds the hint layout with the same paint, width, alignment, text
   * direction, line spacing, font padding, line breaking, and maximum line count as the text
   * layout, and ellipsizes it only if the TextView ellipsizes and takes no key input. Every one of
   * these has a public getter. The width and the alignment are read from the text layout itself,
   * which is laid out at the same width, also when the TextView scrolls horizontally.
   */
  private fun hintLayout(textView: TextView, hint: CharSequence, textLayout: Layout): Layout? {
    // TextView.getTextDirectionHeuristic() is public from API 29.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
    val width = textLayout.width
    val maxLines = textView.maxLines
    val builder =
      StaticLayout.Builder.obtain(hint, 0, hint.length, textView.paint, width)
        .setAlignment(textLayout.alignment)
        .setTextDirection(textView.textDirectionHeuristic)
        .setLineSpacing(textView.lineSpacingExtra, textView.lineSpacingMultiplier)
        .setIncludePad(textView.includeFontPadding)
        .setUseLineSpacingFromFallbacks(textView.isFallbackLineSpacing)
        .setBreakStrategy(textView.breakStrategy)
        .setHyphenationFrequency(textView.hyphenationFrequency)
        .setJustificationMode(textView.justificationMode)
        // getMaxLines() is -1 unless the maximum height is a line count.
        .setMaxLines(if (maxLines < 0) Int.MAX_VALUE else maxLines)
    val ellipsize = textView.ellipsize
    if (ellipsize != null && textView.keyListener == null) {
      builder.setEllipsize(ellipsize).setEllipsizedWidth(width)
    }
    return builder.build()
  }

  /**
   * Returns where [TextView.onDraw] puts the origin of [hintLayout], in the TextView's local
   * pixels.
   *
   * `onDraw` translates the layout by the compound padding on the left, and on the top by the
   * extended padding plus the vertical gravity offset. The offset is computed for the hint layout:
   * when the hint is shorter than the box between the compound paddings, it is moved down by the
   * difference (bottom gravity) or by half of it, rounded down (center). The text of an empty
   * TextView is one line, so its extended padding is its compound padding.
   */
  private fun hintOrigin(textView: TextView, hintLayout: Layout): PxPoint {
    val box = textView.measuredHeight - textView.compoundPaddingTop - textView.compoundPaddingBottom
    val height = hintLayout.height
    val gravity = textView.gravity and Gravity.VERTICAL_GRAVITY_MASK
    val offset =
      when {
        gravity == Gravity.TOP || height >= box -> 0
        gravity == Gravity.BOTTOM -> box - height
        else -> (box - height) shr 1
      }
    return PxPoint(
      (textView.compoundPaddingLeft - textView.scrollX).toFloat(),
      (textView.extendedPaddingTop + offset - textView.scrollY).toFloat(),
    )
  }

  /**
   * Whether the parent lays [textView] out by its optical bounds, in which case the gravity offset
   * also subtracts the optical insets of the TextView's background. That case is not checked.
   */
  private fun isLaidOutWithOpticalBounds(textView: TextView): Boolean {
    val parent = textView.parent as? ViewGroup ?: return false
    return parent.layoutMode == ViewGroup.LAYOUT_MODE_OPTICAL_BOUNDS
  }

  // Style.

  /**
   * The style [hint] is drawn with: the TextView's paint in [TextView.getCurrentHintTextColor]
   * (`hint_drawsWhatTheSameTextDraws` checks this against the pixels), at [fontSize] as drawn.
   */
  private fun style(textView: TextView, hint: DrawnHint.Hint, fontSize: Float) =
    ViewTextStyleCapture.style(textView, hint.hint, textView.currentHintTextColor, fontSize)

  private fun unverified(node: ViewNode, reason: String) =
    UnverifiedAspect(node.id, node.visibleBounds, ViewTextCapture.provenance(node), reason)
}
