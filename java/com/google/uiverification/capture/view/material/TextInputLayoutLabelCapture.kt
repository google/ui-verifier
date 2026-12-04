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

package com.google.uiverification.capture.view.material

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.EditText
import com.google.android.material.textfield.TextInputLayout
import com.google.uiverification.aspect.Argb
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.TextContentAspect
import com.google.uiverification.aspect.TextDimension
import com.google.uiverification.aspect.TextStyle
import com.google.uiverification.aspect.UnverifiedAspect
import com.google.uiverification.capture.PxPoint
import com.google.uiverification.capture.PxRange
import com.google.uiverification.capture.PxScaleTranslate
import com.google.uiverification.capture.view.ViewCaptureAdapter
import com.google.uiverification.capture.view.ViewNode
import com.google.uiverification.capture.view.ViewTextCapture
import com.google.uiverification.capture.view.ViewToWindow
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Captures the floating label (the hint) that a Material [TextInputLayout] draws on the canvas.
 *
 * The layout draws the label itself with an internal helper and clears the field's own hint, so the
 * general text capture does not see it. This adapter reads the label from [TextInputLayout.getHint]
 * and computes where it is drawn from public values, with the formulas that
 * `TextInputLayoutLabelExperimentTest` checks against the drawn pixels in every case listed in
 * `docs/material_capture.md`. All positions below are in the layout's own pixels, as the layout
 * computes them (see [boxInLayout]); they are mapped to the window, scale included, only when the
 * aspect is built.
 *
 * **Expanded or collapsed.** The label sits inside the field (expanded) when the field is empty,
 * unfocused, and expanding is enabled; otherwise it sits above the field (collapsed): when the
 * field has text, when [TextInputLayout.isExpandedHintEnabled] is false, or when the layout is
 * enabled and the field has focus. While the label moves between the two, it is somewhere in
 * between; the capture assumes that animations have finished.
 *
 * **Expanded label: full geometry.** It is drawn with the field's text size, typeface, and letter
 * spacing, so it is reported as a `TextAspect` with every dimension. One exception: the layout
 * copies the typeface and the letter spacing when the field is added and does not follow later
 * changes, which no public value reveals, so after such a change the reported width is off (by
 * about 20 percent for a change from the default typeface to serif); its position and baseline stay
 * right. [TextInputLayout.getTypeface], when set, replaces the field's typeface. Its style is
 * reported with its font size and, when public values give it, its color; its weight and slant are
 * declared unobservable for the same reason ([expandedStyle]).
 *
 * **Collapsed label: partial geometry.** Its size comes from the layout's hint text appearance,
 * which has no public getter, so it is reported as a [TextContentAspect]. Its aligned edge and the
 * top of its line are computed. Its baseline and size are declared unobservable in every mode
 * ([COLLAPSED_UNOBSERVABLE]): no public value gives the size, nor the baseline in the filled mode,
 * and the label's exact vertical position and size are style details that the oracle does not check
 * in any mode (docs/material_capture.md, D3). The label is compared on its text and its aligned
 * edge.
 */
object TextInputLayoutLabelCapture : ViewCaptureAdapter {

  override fun capture(node: ViewNode): List<Aspect> {
    val layout = node.view as? TextInputLayout ?: return emptyList()
    val field = layout.editText ?: return emptyList()
    // getHint() is null when the hint is disabled.
    val drawn = layout.hint?.toString() ?: return emptyList()
    val text = drawn.trim()
    if (text.isEmpty()) return emptyList()
    val toWindow =
      ViewToWindow.transform(layout)
        ?: return listOf(unverified(node, "label is rotated, skewed, or mirrored"))
    val fieldBox =
      boxInLayout(field, layout)
        ?: return listOf(unverified(node, "field is scaled or rotated inside the layout"))
    val aspect =
      if (isCollapsed(layout, field)) {
        collapsedLabel(node, layout, field, fieldBox, toWindow, drawn, text)
      } else {
        expandedLabel(node, layout, field, fieldBox, toWindow, drawn, text)
      }
    return if (overlaps(aspect.bounds, node.visibleBounds)) listOf(aspect) else emptyList()
  }

  /**
   * Whether [node] is the field of a [TextInputLayout] whose label is enabled and whose `getHint()`
   * is the label.
   *
   * With the label enabled, the layout moves the field's hint into the label and clears the field's
   * own hint, and a `TextInputEditText` returns the label from `getHint()`; the field draws no
   * hint. A plain `EditText` reports its own hint, so a hint set on it after it was added differs
   * from the label and is drawn and captured as the field's. `TextInputLayoutHintTest` checks these
   * cases against the drawn pixels.
   */
  override fun ownsHint(node: ViewNode): Boolean {
    val field = node.view as? EditText ?: return false
    val layout = textInputLayoutOf(field) ?: return false
    return layout.isHintEnabled && TextUtils.equals(field.hint, layout.hint)
  }

  /** The [TextInputLayout] whose field is [field], or `null`. */
  private fun textInputLayoutOf(field: EditText): TextInputLayout? {
    var parent = field.parent
    while (parent != null) {
      if (parent is TextInputLayout) return if (parent.editText === field) parent else null
      parent = parent.parent
    }
    return null
  }

  /** Whether the label sits above the field rather than inside it; see the class comment. */
  private fun isCollapsed(layout: TextInputLayout, field: EditText): Boolean =
    !TextUtils.isEmpty(field.text) ||
      !layout.isExpandedHintEnabled ||
      (layout.isEnabled && field.hasFocus())

  /**
   * The label inside the field.
   *
   * It is laid out across the field's content width, between the compound paddings, like the
   * field's own text: up to [TextInputLayout.getHintMaxLines] lines, ellipsized at the end, and
   * aligned to the side that the field's horizontal gravity names for the label's own direction.
   * Vertically it follows the field's vertical gravity inside a band ([expandedBand],
   * [drawTopInBand]). The lines are then reported as the general text capture reports a
   * `TextView`'s lines ([ViewTextCapture.layoutAspect]).
   */
  private fun expandedLabel(
    node: ViewNode,
    layout: TextInputLayout,
    field: EditText,
    box: PxBox,
    toWindow: PxScaleTranslate,
    drawn: String,
    text: String,
  ): Aspect {
    val paint = labelPaint(field.textSize, layout.typeface ?: field.typeface, field.letterSpacing)
    val isRtl = isRtl(drawn, layout)
    val left = box.left + field.compoundPaddingLeft
    val right = box.right - field.compoundPaddingRight
    val lines = labelLayout(drawn, paint, right - left, layout.hintMaxLines, field.gravity, isRtl)
    val band = expandedBand(layout, field, box, paint, lines.lineCount)
    val drawTop = drawTopInBand(band, field.gravity, lines, paint.descent())
    val side = horizontalSide(field.gravity, isRtl)
    val extent = expandedExtent(lines, drawn, paint, side) ?: PxRange(0f, 0f)
    val color = expandedColor(layout, field)
    return ViewTextCapture.layoutAspect(
        node,
        provenance(node),
        text,
        lines,
        PxPoint(left.toFloat(), drawTop),
        extent,
        field.textSize,
        toWindow,
        style = expandedStyle(color, field.textSize * toWindow.scaleY),
      )
      .let { it.copy(unobservable = it.unobservable + expandedUnobservable(color)) }
  }

  /**
   * The style of the expanded label: its font size, which is the field's text size as drawn, and
   * its [color] when [expandedColor] gives it. Its weight and slant are not reported (see
   * [expandedUnobservable]). `TextInputLayoutExpandedLabelStyleTest` checks the size and the color
   * against the drawn pixels.
   */
  private fun expandedStyle(color: Int?, fontSize: Float): TextStyle =
    TextStyle(color = color?.let(::Argb), fontSize = fontSize, fontWeight = null, italic = null)

  /**
   * What the expanded label's capture does not observe by design:
   * - Its weight and slant. The layout copies the field's typeface when the field is added and does
   *   not follow a later change of the field's typeface; no public value gives the copy, so the
   *   field's current typeface can have another weight or slant than the drawn one.
   * - Its color, when [expandedColor] does not give it ([color] is `null`).
   */
  private fun expandedUnobservable(color: Int?): Set<TextDimension> {
    val dimensions = linkedSetOf(TextDimension.FONT_WEIGHT, TextDimension.ITALIC)
    if (color == null) dimensions += TextDimension.COLOR
    return dimensions
  }

  /**
   * Returns the color the layout draws the expanded label in, or `null` if no public value gives
   * it. The layout picks the label's color from its state, in this order:
   * - Disabled: the color of [TextInputLayout.getDefaultHintTextColor] for a disabled state. When
   *   that list has no color for it, the layout uses a disabled color of its own that has no public
   *   getter, and the color is not reported.
   * - An error shown: [TextInputLayout.getErrorCurrentTextColors]. The layout reads the error
   *   colors for its own state, and this getter for the error text's state; the two agree while the
   *   label is expanded and the layout is enabled, since the field then has no focus.
   * - The counter over its maximum: the counter's colors, which have no public getter; the color is
   *   not reported.
   * - Otherwise: the color of [TextInputLayout.getDefaultHintTextColor] for the layout's state.
   *   Focus changes only the collapsed label's color.
   *
   * Without default hint colors, the layout keeps colors that no public value gives.
   */
  private fun expandedColor(layout: TextInputLayout, field: EditText): Int? {
    val hintColors = layout.defaultHintTextColor ?: return null
    if (!layout.isEnabled) {
      val disabled = intArrayOf(-android.R.attr.state_enabled)
      // A list without a color for the state returns the given default, whichever it is.
      val color = hintColors.getColorForState(disabled, Color.BLACK)
      return if (color == hintColors.getColorForState(disabled, Color.WHITE)) color else null
    }
    if (!layout.error.isNullOrEmpty()) return layout.errorCurrentTextColors
    if (counterOverflows(layout, field)) return null
    return hintColors.getColorForState(layout.drawableState, 0)
  }

  /**
   * Whether the layout counts the field's text as longer than the counter's maximum. The layout
   * counts again when the text changes, so a length counter set after the last change is not
   * followed until the next one.
   */
  private fun counterOverflows(layout: TextInputLayout, field: EditText): Boolean =
    layout.isCounterEnabled &&
      layout.counterMaxLength > 0 &&
      layout.lengthCounter.countLength(field.text) > layout.counterMaxLength

  /** A vertical band in the layout's own pixels, from [top] to [bottom]. */
  private data class Band(val top: Int, val bottom: Int)

  /**
   * The band inside which the expanded label follows the field's vertical gravity:
   * - Filled box with a single-line field: a band as tall as the label (its ascent for a
   *   single-line hint, its full line height times the line count otherwise), centered on the whole
   *   field.
   * - Otherwise: the field's content area between the compound paddings (raised by half an ascent
   *   in the no-box mode with a multi-line hint).
   */
  private fun expandedBand(
    layout: TextInputLayout,
    field: EditText,
    box: PxBox,
    paint: TextPaint,
    lineCount: Int,
  ): Band {
    val ascent = paint.ascent()
    val descent = paint.descent()
    val singleLineHint = layout.hintMaxLines == 1
    if (layout.boxBackgroundMode == TextInputLayout.BOX_BACKGROUND_FILLED && field.minLines <= 1) {
      val bandHeight = if (singleLineHint) -ascent else (descent - ascent) * lineCount
      val top = (centerY(box.top, box.bottom) - bandHeight / 2).toInt()
      return Band(top, (top + bandHeight).toInt())
    }
    // In TextInputLayout.setExpandedBounds, getLabelTop() adjusts only the top of expandedBounds
    // (subtracting boxCollapsedPaddingTopPx when the box is BOX_BACKGROUND_FILLED without a cutout,
    // or half the collapsed text height (-ascent / 2) in BOX_BACKGROUND_NONE with a multi-line
    // hint) to shift the top upward below the collapsed label area. The bottom of expandedBounds is
    // always editText.getBottom() - editText.getCompoundPaddingBottom(), with no subtraction.
    val raise =
      if (layout.boxBackgroundMode == TextInputLayout.BOX_BACKGROUND_NONE && !singleLineHint) {
        (-ascent / 2).toInt()
      } else {
        0
      }
    return Band(
      box.top + field.compoundPaddingTop - raise,
      box.bottom - field.compoundPaddingBottom,
    )
  }

  /**
   * Returns the top of the expanded label's first line inside [band], matching
   * `CollapsingTextHelper.calculateBaseOffsets`:
   * - `Gravity.TOP`: places the layout top at `band.top`.
   * - `Gravity.BOTTOM`: sets `expandedDrawY = expandedBounds.bottom - textLayout.getHeight() +
   *   textPaint.descent()`, shifting the layout down by [descent] from `band.bottom - lines.height`
   *   so the last line's baseline sits at the bottom of the band.
   * - `else` (`Gravity.CENTER_VERTICAL` and any vertical gravity other than `TOP` or `BOTTOM`):
   *   places the layout top at `expandedBounds.centerY() - textLayout.getHeight() / 2f`, centering
   *   the full multi-line layout height (`lines.height`) around `centerY`.
   */
  private fun drawTopInBand(band: Band, gravity: Int, lines: StaticLayout, descent: Float): Float =
    when (gravity and Gravity.VERTICAL_GRAVITY_MASK) {
      Gravity.TOP -> band.top.toFloat()
      Gravity.BOTTOM -> band.bottom - lines.height + descent
      else -> centerY(band.top, band.bottom) - lines.height / 2f
    }

  /**
   * Returns the range from the leftmost line start to the rightmost line end of the expanded label,
   * relative to the layout's left, or `null` if no line draws anything.
   */
  private fun expandedExtent(
    lines: StaticLayout,
    text: String,
    paint: TextPaint,
    side: Int,
  ): PxRange? {
    var left = Float.POSITIVE_INFINITY
    var right = Float.NEGATIVE_INFINITY
    for (line in 0 until lines.lineCount) {
      val range = lineRange(lines, line, text, paint, side) ?: continue
      left = minOf(left, range.left)
      right = maxOf(right, range.right)
    }
    return if (left > right) null else PxRange(left, right)
  }

  /**
   * The label above the field.
   *
   * Horizontally it is aligned, like the expanded label, to the side that the field's horizontal
   * gravity names for the label's own direction, within the edges of [collapsedEdges]. Vertically,
   * [collapsedLineTop] gives the top of its line; its baseline and size are declared
   * ([COLLAPSED_UNOBSERVABLE]).
   */
  @SuppressLint("RtlHardcoded") // The side is absolute; see horizontalSide.
  private fun collapsedLabel(
    node: ViewNode,
    layout: TextInputLayout,
    field: EditText,
    box: PxBox,
    toWindow: PxScaleTranslate,
    drawn: String,
    text: String,
  ): Aspect {
    val edges =
      collapsedEdges(layout, field, box)
        ?: return unverified(node, "prefix or suffix is scaled or rotated inside the layout")
    val side = horizontalSide(field.gravity, isRtl(drawn, layout))
    // CollapsingTextHelper.calculateBaseOffsets switches on absoluteGravity &
    // HORIZONTAL_GRAVITY_MASK with `case Gravity.LEFT: default: collapsedDrawX =
    // collapsedBounds.left;`, so all values other than RIGHT and CENTER_HORIZONTAL (including
    // LEFT, NO_GRAVITY when only a vertical gravity is set, and FILL_HORIZONTAL) align to
    // edges.left; see horizontalSide.
    val alignedEdgePx: Int? =
      when (side) {
        Gravity.RIGHT -> edges.right
        Gravity.CENTER_HORIZONTAL -> null
        else -> edges.left
      }
    val lineTop = collapsedLineTop(layout, field, box)

    fun xPx(px: Int): Float = toWindow.mapX(px.toFloat())
    fun yPx(px: Int): Float = toWindow.mapY(px.toFloat())
    val bounds =
      PxRect(
        left = xPx(edges.left),
        top = yPx(lineTop),
        right = xPx(max(edges.left, edges.right)),
        bottom = max(yPx(lineTop), yPx(box.bottom)),
      )
    return TextContentAspect(
      node.id,
      bounds,
      provenance(node),
      text,
      alignedEdge = alignedEdgePx?.let { xPx(it) },
      alignedRight = side == Gravity.RIGHT,
      lineTop = yPx(lineTop),
      firstBaseline = null,
      unobservable = COLLAPSED_UNOBSERVABLE,
    )
  }

  /**
   * What the collapsed label does not have by design, in every box mode: its size, which no public
   * value reveals, and its baseline, which no public value reveals in the filled box and which
   * depends on that size elsewhere (docs/material_capture.md, D3). Both are style details; the diff
   * compares the label on its text and its aligned edge (docs/diff.md, "A text needs its
   * position").
   */
  private val COLLAPSED_UNOBSERVABLE = setOf(TextDimension.FIRST_BASELINE, TextDimension.FONT_SIZE)

  /** Horizontal edges in the layout's own pixels. */
  private data class Edges(val left: Int, val right: Int)

  /**
   * Returns the edges within which the collapsed label is aligned, or `null` if the prefix or the
   * suffix it depends on is scaled or rotated inside the layout:
   * - Outlined box: the field's edges inside its padding (not its compound padding), so the label
   *   starts over the box outline even when there is a start icon.
   * - Filled box and no box: the field's edges inside its compound padding, except that the edge on
   *   the layout's start side is where the prefix text starts when there is a prefix, and the edge
   *   on the layout's end side (in a right-to-left layout, its left) is where the suffix text ends
   *   when there is a suffix.
   */
  private fun collapsedEdges(layout: TextInputLayout, field: EditText, box: PxBox): Edges? {
    if (layout.boxBackgroundMode == TextInputLayout.BOX_BACKGROUND_OUTLINE) {
      return Edges(box.left + field.paddingLeft, box.right - field.paddingRight)
    }
    val fieldEdges =
      Edges(box.left + field.compoundPaddingLeft, box.right - field.compoundPaddingRight)
    val prefix = if (layout.prefixText != null) layout.prefixTextView else null
    val suffix = if (layout.suffixText != null) layout.suffixTextView else null
    // The prefix is on the layout's start side and the suffix on its end side.
    val isLayoutRtl = layout.layoutDirection == View.LAYOUT_DIRECTION_RTL
    val leftAffix = if (isLayoutRtl) suffix else prefix
    val rightAffix = if (isLayoutRtl) prefix else suffix
    var left = fieldEdges.left
    var right = fieldEdges.right
    if (leftAffix != null) {
      val affixBox = boxInLayout(leftAffix, layout) ?: return null
      left = affixBox.left + leftAffix.paddingLeft
    }
    if (rightAffix != null) {
      val affixBox = boxInLayout(rightAffix, layout) ?: return null
      right = affixBox.right - rightAffix.paddingRight
    }
    return Edges(left, right)
  }

  /**
   * Returns the top of the collapsed label's line in the layout's own pixels: the top of the field
   * plus [TextInputLayout.getBoxCollapsedPaddingTop] in the filled box, and the top of the layout
   * inside its padding otherwise. The filled and outlined boxes place it from the field's top, so
   * it follows a translation of the field; the no box mode places it from the layout's padding, so
   * it does not.
   */
  private fun collapsedLineTop(layout: TextInputLayout, field: EditText, box: PxBox): Int {
    val mode = layout.boxBackgroundMode
    if (mode == TextInputLayout.BOX_BACKGROUND_FILLED) {
      return box.top + layout.boxCollapsedPaddingTop
    }
    // The layout's own top is 0 in its own pixels.
    val contentTop = layout.paddingTop
    if (mode != TextInputLayout.BOX_BACKGROUND_OUTLINE) return contentTop
    // Placed from the field's top, so it follows a translation of the field, measured from the
    // field's position without translations.
    val untranslatedTop = boxInLayout(field, layout, withTranslation = false)?.top ?: box.top
    return contentTop + (box.top - untranslatedTop)
  }

  /** The paint the expanded label is drawn with, which takes these values from the field. */
  private fun labelPaint(textSize: Float, typeface: Typeface?, letterSpacing: Float): TextPaint =
    TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
      this.textSize = textSize
      this.typeface = typeface
      this.letterSpacing = letterSpacing
    }

  /**
   * Returns the masked horizontal gravity (`Gravity.getAbsoluteGravity(gravity,
   * layoutDirection(isRtl)) and Gravity.HORIZONTAL_GRAVITY_MASK`) for a label read in the direction
   * [isRtl].
   *
   * When [gravity] specifies only a vertical gravity (such as `Gravity.TOP` or `Gravity.BOTTOM`,
   * leaving the horizontal bits as `Gravity.NO_GRAVITY = 0`) or `Gravity.FILL_HORIZONTAL`, the
   * masked value is neither `Gravity.RIGHT`, `Gravity.CENTER_HORIZONTAL`, nor `Gravity.LEFT`.
   * Material's `CollapsingTextHelper.calculateBaseOffsets` switches on this masked value with `case
   * Gravity.LEFT: default:`, aligning `LEFT`, `NO_GRAVITY`, and `FILL_HORIZONTAL` to the left edge,
   * so callers (`collapsedLabel`, [labelLayout], and [lineRange]) handle all non-`RIGHT`,
   * non-`CENTER_HORIZONTAL` values in their `else` branch.
   *
   * Callers compare the result with `Gravity.RIGHT`, which lint flags (`RtlHardcoded`) because
   * `Gravity.END` usually adapts to right-to-left locales. Here the side is already resolved for
   * the label's own direction, so `END` would be wrong, and those callers suppress the check.
   */
  private fun horizontalSide(gravity: Int, isRtl: Boolean): Int =
    Gravity.getAbsoluteGravity(gravity, layoutDirection(isRtl)) and Gravity.HORIZONTAL_GRAVITY_MASK

  /**
   * Lays out the label as the layout does: no font padding, up to [maxLines] lines ellipsized at
   * the end, normal hyphenation, and aligned to the side that [gravity] names for the label's
   * direction.
   */
  @SuppressLint("RtlHardcoded") // The side is absolute; see horizontalSide.
  private fun labelLayout(
    text: String,
    paint: TextPaint,
    width: Int,
    maxLines: Int,
    gravity: Int,
    isRtl: Boolean,
  ): StaticLayout {
    val alignment =
      when (horizontalSide(gravity, isRtl)) {
        Gravity.CENTER_HORIZONTAL -> Layout.Alignment.ALIGN_CENTER
        Gravity.RIGHT ->
          if (isRtl) Layout.Alignment.ALIGN_NORMAL else Layout.Alignment.ALIGN_OPPOSITE
        else -> if (isRtl) Layout.Alignment.ALIGN_OPPOSITE else Layout.Alignment.ALIGN_NORMAL
      }
    return StaticLayout.Builder.obtain(text, 0, text.length, paint, max(0, width))
      .setAlignment(alignment)
      .setTextDirection(if (isRtl) TextDirectionHeuristics.RTL else TextDirectionHeuristics.LTR)
      .setIncludePad(false)
      .setMaxLines(maxLines)
      .setEllipsize(TextUtils.TruncateAt.END)
      .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NORMAL)
      .build()
  }

  /**
   * Returns the horizontal range that [line] of [lines] draws, relative to the layout's left, or
   * `null` if it draws nothing.
   *
   * `Layout.getLineLeft` and `getLineRight` measure an ellipsized line as if it were not cut, so an
   * ellipsized line is measured from the characters it keeps plus the ellipsis, and placed on the
   * side the label is aligned to.
   */
  @SuppressLint("RtlHardcoded") // The side is absolute; see horizontalSide.
  private fun lineRange(
    lines: StaticLayout,
    line: Int,
    text: String,
    paint: TextPaint,
    side: Int,
  ): PxRange? {
    if (lines.getEllipsisCount(line) == 0) {
      if (lines.getLineMax(line) <= 0f) return null
      return PxRange(lines.getLineLeft(line), lines.getLineRight(line))
    }
    val start = lines.getLineStart(line)
    val kept = text.substring(start, start + lines.getEllipsisStart(line)) + ELLIPSIS
    val width = paint.measureText(kept)
    val layoutWidth = lines.width.toFloat()
    return when (side) {
      Gravity.RIGHT -> PxRange(layoutWidth - width, layoutWidth)
      Gravity.CENTER_HORIZONTAL -> PxRange((layoutWidth - width) / 2f, (layoutWidth + width) / 2f)
      else -> PxRange(0f, width)
    }
  }

  private const val ELLIPSIS = "\u2026"

  /**
   * Whether the label reads right to left. The layout decides this from the label's first strong
   * character, not from the layout direction: a Latin label in a right-to-left layout starts on the
   * left. The layout direction only decides text without strong characters.
   */
  private fun isRtl(text: String, layout: TextInputLayout): Boolean {
    val heuristic =
      if (layout.layoutDirection == View.LAYOUT_DIRECTION_RTL) {
        TextDirectionHeuristics.FIRSTSTRONG_RTL
      } else {
        TextDirectionHeuristics.FIRSTSTRONG_LTR
      }
    return heuristic.isRtl(text, 0, text.length)
  }

  private fun layoutDirection(isRtl: Boolean): Int =
    if (isRtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR

  /** A View's rectangle in the layout's own pixels; see [boxInLayout]. */
  private data class PxBox(val left: Int, val top: Int, val right: Int, val bottom: Int)

  /**
   * Returns [view]'s rectangle in [layout]'s own pixels, before the layout and its ancestors
   * transform them, or `null` if [view] is not a descendant of [layout] or if [view] or a View
   * between it and [layout] is scaled or rotated. With [withTranslation] false, the translations of
   * [view] and the Views between are left out, which gives where the layout positioned it.
   *
   * The layout computes where the label goes in these pixels, from the rectangles of the field and
   * of the prefix and suffix, which include the positions, translations, and scroll offsets between
   * those Views and the layout. It draws the label on its own canvas, so the label then goes to the
   * window through the layout's transformation ([ViewToWindow]), scale included.
   * `TextInputLayoutLabelExperimentTest` checks this with a scaled ancestor, a scaled layout, and a
   * translated field. A scaled or rotated field is not checked and is reported as unverified.
   */
  private fun boxInLayout(
    view: View,
    layout: TextInputLayout,
    withTranslation: Boolean = true,
  ): PxBox? {
    var x = 0f
    var y = 0f
    var current = view
    while (current !== layout) {
      // View.rotation is 2D rotation in the screen plane (around the Z axis), whereas rotationX
      // and rotationY are 3D camera tilts around the X and Y axes.
      val transformed =
        current.scaleX != 1f ||
          current.scaleY != 1f ||
          current.rotation != 0f ||
          current.rotationX != 0f ||
          current.rotationY != 0f
      if (transformed) return null
      x += current.left
      y += current.top
      if (withTranslation) {
        x += current.translationX
        y += current.translationY
      }
      val parent = current.parent as? View ?: return null
      x -= parent.scrollX
      y -= parent.scrollY
      current = parent
    }
    val left = x.roundToInt()
    val top = y.roundToInt()
    return PxBox(left, top, left + view.width, top + view.height)
  }

  private fun unverified(node: ViewNode, reason: String): UnverifiedAspect =
    UnverifiedAspect(node.id, node.visibleBounds, provenance(node), reason)

  /** The vertical center as `Rect.centerY` computes it, in whole pixels. */
  private fun centerY(top: Int, bottom: Int): Int = top + ((bottom - top) shr 1)

  private fun overlaps(a: PxRect, b: PxRect): Boolean =
    a.left <= b.right && b.left <= a.right && a.top <= b.bottom && b.top <= a.bottom

  private fun provenance(node: ViewNode): String =
    "${ViewTextCapture.provenance(node)} TextInputLayout label"
}
