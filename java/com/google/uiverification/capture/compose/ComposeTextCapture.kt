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

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsConfiguration
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.MultiParagraph
import androidx.compose.ui.text.MultiParagraphIntrinsics
import androidx.compose.ui.text.TextLayoutInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle as ComposeTextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.resolveDefaults
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import com.google.uiverification.aspect.Argb
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TextDimension
import com.google.uiverification.aspect.TextStyle
import com.google.uiverification.aspect.TextStyleRun
import com.google.uiverification.aspect.TextUnverifiedReason
import com.google.uiverification.aspect.UnverifiedAspect
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Extracts the text a Compose node draws, from the layout the node drew it with.
 *
 * Every text composable built on `BasicText` (including Material `Text`) exposes the
 * [TextLayoutResult] it draws through the [SemanticsActions.GetTextLayoutResult] action in the
 * node's own semantics. The result holds the laid-out lines and the input they were laid out from:
 * the displayed string and the resolved style. Nothing is read from the composable's parameters.
 *
 * Text fields (nodes whose semantics hold [SemanticsProperties.EditableText]) expose the same
 * action, but they draw their text in a descendant of the node that holds the semantics, inside the
 * field's decoration and scrolled by the field. That descendant is located by
 * [textFieldDrawingNode], and the lines are placed and clipped there (see [textFieldAspect]).
 */
object ComposeTextCapture {

  /** Returns the text aspect of [node], or `null` if the node draws no text. */
  fun capture(node: ComposeNode): Aspect? {
    val config = LayoutNodeBridge.semanticsConfiguration(node.layoutInfo) ?: return null
    val getLayout = config.getOrNull(SemanticsActions.GetTextLayoutResult)
    if (getLayout == null) {
      // Text semantics without a layout result are an accessibility label, for example set with
      // `Modifier.semantics { text = ... }`; whether and how they are drawn is unknown.
      if (semanticsText(config).isNullOrBlank()) return null
      // A label around the text a text field draws repeats that text, which is captured from the
      // field (see [wrapsTextFieldText]).
      if (wrapsTextFieldText(node.layoutInfo)) return null
      return unverified(node, NO_LAYOUT_RESULT)
    }
    val results = mutableListOf<TextLayoutResult>()
    val reported = if (getLayout.action?.invoke(results) == true) results.firstOrNull() else null
    if (SemanticsProperties.EditableText in config) return textFieldAspect(node, config, reported)
    val layout = reported?.let(::drawnLayout)
    if (layout == null) {
      if (semanticsText(config).isNullOrBlank()) return null
      if (reported != null) return unverified(node, LAYOUT_NOT_REPRODUCED)
      return unverified(node, TextUnverifiedReason.NOT_LAID_OUT)
    }
    if (layout.layoutInput.text.text.isBlank()) return null
    node.visibilityUnverified?.let {
      return unverified(node, it)
    }
    val clip =
      if (!layout.hasVisualOverflow || layout.layoutInput.overflow == TextOverflow.Visible) null
      else Rect(0f, 0f, layout.size.width.toFloat(), layout.size.height.toFloat())
    return textAspect(node, layout, node.layoutInfo.coordinates, clip)
  }

  /**
   * Returns the layout of the text that [node] draws, as [capture] places it at the origin of
   * `node.coordinates`, or `null` if the node draws no laid-out text or is a text field (which
   * draws in a descendant).
   */
  fun drawnTextLayout(node: LayoutInfo): TextLayoutResult? {
    val config = LayoutNodeBridge.semanticsConfiguration(node) ?: return null
    if (SemanticsProperties.EditableText in config) return null
    val getLayout = config.getOrNull(SemanticsActions.GetTextLayoutResult) ?: return null
    val results = mutableListOf<TextLayoutResult>()
    val reported = if (getLayout.action?.invoke(results) == true) results.firstOrNull() else null
    return reported?.let(::drawnLayout)
  }

  /**
   * Returns the aspect of the text that the text field [node] draws.
   *
   * The field reports the [TextLayoutResult] it paints: unlike `BasicText` with a `String`, it
   * keeps one layout and both draws and reports it, so the layout is used as it is. Its text is the
   * displayed text, after the field's output transformation, visual transformation, or password
   * mask. The text is drawn in the node found by [textFieldDrawingNode], at that node's origin, and
   * clipped by the field (see [textFieldClip]). An empty field draws no text, and its placeholder
   * or label, if any, is an ordinary text node of its own.
   */
  private fun textFieldAspect(
    node: ComposeNode,
    config: SemanticsConfiguration,
    layout: TextLayoutResult?,
  ): Aspect? {
    if (layout == null) {
      if (config.getOrNull(SemanticsProperties.EditableText)?.text.isNullOrBlank()) return null
      return unverified(node, TextUnverifiedReason.NOT_LAID_OUT)
    }
    if (layout.layoutInput.text.text.isBlank()) return null
    node.visibilityUnverified?.let {
      return unverified(node, it)
    }
    val drawing =
      textFieldDrawingNode(node.layoutInfo, layout) ?: return unverified(node, NO_DRAWING_NODE)
    val parent = drawing.parentInfo ?: return unverified(node, NO_DRAWING_NODE)
    // The text is painted by the drawing node's parent; a zero alpha around it hides the text.
    if (LayoutNodeBridge.isTransparent(parent)) return null
    val coordinates = drawing.coordinates
    return textAspect(node, layout, coordinates, textFieldClip(node.layoutInfo, coordinates))
  }

  /**
   * Returns the node that paints the text of the text field [field] (the parent of the node found
   * by [textFieldDrawingNode]), or `null` if [field] is not a text field or that node is not found.
   * The painting node both draws and measures, like an image node, so the image capture leaves it
   * out with this.
   */
  internal fun textFieldPainter(field: LayoutInfo): LayoutInfo? {
    val config = LayoutNodeBridge.semanticsConfiguration(field) ?: return null
    if (SemanticsProperties.EditableText !in config) return null
    val getLayout = config.getOrNull(SemanticsActions.GetTextLayoutResult) ?: return null
    val results = mutableListOf<TextLayoutResult>()
    if (getLayout.action?.invoke(results) != true) return null
    val layout = results.firstOrNull() ?: return null
    return textFieldDrawingNode(field, layout)?.parentInfo
  }

  /**
   * Returns the node at whose origin the text field [field] draws [layout], or `null` if it is not
   * exactly one node.
   *
   * No public contract names that node, so it is identified by what a text field does with its
   * layout. Both text field implementations (`TextFieldState` and value based) measure an innermost
   * node to exactly the layout's size and place it at the origin of the scrolled frame in which its
   * parent paints the layout; the parent also publishes the layout's first baseline, rounded to a
   * pixel, as its [FirstBaseline] alignment line. A candidate is therefore a descendant of [field]
   * that:
   * - is placed, and has no placed children (it draws nothing of its own);
   * - is not inside another text node, such as the field's label, placeholder, prefix, or suffix (a
   *   node with its own [SemanticsActions.GetTextLayoutResult] and its subtree are skipped);
   * - has exactly the layout's size;
   * - has a parent whose [FirstBaseline] lies where the layout's first baseline lies when the
   *   layout is placed at the candidate. The parent is used because the `TextFieldState` field
   *   publishes the line from the candidate's own modifier, which the candidate's inner coordinates
   *   do not see.
   *
   * The size alone could match a leaf of a custom decoration; the baseline ties the candidate to a
   * parent that lays out this text. If no node or more than one node qualifies, the caller reports
   * the text as unverified rather than guessing.
   */
  private fun textFieldDrawingNode(field: LayoutInfo, layout: TextLayoutResult): LayoutInfo? {
    val candidates = mutableListOf<LayoutInfo>()
    for (child in LayoutNodeBridge.children(field)) {
      collectTextFieldDrawingNodes(child, layout, candidates)
    }
    return candidates.singleOrNull()
  }

  private fun collectTextFieldDrawingNodes(
    node: LayoutInfo,
    layout: TextLayoutResult,
    out: MutableList<LayoutInfo>,
  ) {
    if (!node.isAttachedAndPlaced) return
    val config = LayoutNodeBridge.semanticsConfiguration(node)
    if (config != null && SemanticsActions.GetTextLayoutResult in config) return
    var hasPlacedChild = false
    for (child in LayoutNodeBridge.children(node)) {
      if (!child.isAttachedAndPlaced) continue
      hasPlacedChild = true
      collectTextFieldDrawingNodes(child, layout, out)
    }
    if (
      !hasPlacedChild && node.coordinates.size == layout.size && publishesBaseline(node, layout)
    ) {
      out.add(node)
    }
  }

  /** Whether this node is in the layout tree and placed, so that it can draw. */
  private val LayoutInfo.isAttachedAndPlaced: Boolean
    get() = isAttached && isPlaced

  /**
   * Whether the parent of [candidate] publishes the first baseline of [layout] placed at
   * [candidate]'s origin.
   */
  private fun publishesBaseline(candidate: LayoutInfo, layout: TextLayoutResult): Boolean {
    val parent = candidate.parentInfo ?: return false
    val baseline = parent.coordinates[FirstBaseline]
    if (baseline == AlignmentLine.Unspecified) return false
    val offset = parent.coordinates.localPositionOf(candidate.coordinates, Offset.Zero)
    return (offset.y + layout.firstBaseline).roundToInt() == baseline
  }

  /**
   * Returns the clip that the text field [field] applies to its text, in the coordinates of the
   * node the text is drawn at ([drawing]).
   *
   * A text field clips its text to its text area, which is how a long single line or a tall text
   * scrolls inside it. The clip is the part of [drawing] that every clip between it and the field
   * leaves visible; clips outside the field, such as a scrolling list around it, are handled by the
   * traversal, as for any text. The field's layout never reports a visual overflow, so the clip
   * cannot be read from the layout.
   */
  private fun textFieldClip(field: LayoutInfo, drawing: LayoutCoordinates): Rect {
    val visible = field.coordinates.localBoundingBoxOf(drawing, clipBounds = true)
    val origin = field.coordinates.localPositionOf(drawing, Offset.Zero)
    return visible.translate(-origin.x, -origin.y)
  }

  /**
   * Whether [node], which has text semantics but no layout, wraps the text that a text field around
   * it draws.
   *
   * Material 3 text fields with a prefix or a suffix put the field's displayed text on the node
   * that wraps the field's drawing node, so that accessibility reads the prefix, the text, and the
   * suffix in order. That node draws nothing itself: the text is drawn and captured by the field.
   * The rule is structural: [node] is skipped only when the drawing node of its nearest enclosing
   * text field (see [textFieldDrawingNode]) is [node] or one of its descendants. Any other text
   * semantics without a layout, inside a field or not, stay unverified.
   */
  private fun wrapsTextFieldText(node: LayoutInfo): Boolean {
    var ancestor = node.parentInfo
    while (ancestor != null) {
      val config = LayoutNodeBridge.semanticsConfiguration(ancestor)
      if (config != null && SemanticsProperties.EditableText in config) {
        val getLayout = config.getOrNull(SemanticsActions.GetTextLayoutResult) ?: return false
        val results = mutableListOf<TextLayoutResult>()
        if (getLayout.action?.invoke(results) != true) return false
        val layout = results.firstOrNull() ?: return false
        val drawing = textFieldDrawingNode(ancestor, layout) ?: return false
        var current: LayoutInfo? = drawing
        while (current != null && current != ancestor) {
          if (current == node) return true
          current = current.parentInfo
        }
        return false
      }
      ancestor = ancestor.parentInfo
    }
    return false
  }

  /**
   * Places the drawn lines of the layout in window coordinates.
   *
   * The text is drawn at the origin of [coordinates]: for `BasicText`, the node's content area,
   * inside the node's own modifiers such as padding, which is [LayoutInfo.coordinates]; for a text
   * field, its drawing node. Its window position includes the offsets of all enclosing layouts,
   * scrolling, and translations. [clip] is the clip of the text in the same coordinates, or `null`
   * if nothing clips it (see [drawnLines]). Uniformly scaled text scales its geometry and font size
   * with the screen transform (matching [ViewTextCapture]); text that is non-uniformly scaled,
   * mirrored, rotated, skewed, or perspective-transformed is reported as unverified.
   */
  private fun textAspect(
    node: ComposeNode,
    layout: TextLayoutResult,
    coordinates: LayoutCoordinates,
    clip: Rect?,
  ): Aspect? {
    val scale = uniformScale(coordinates) ?: return unverified(node, SCALED_OR_ROTATED)
    val origin = coordinates.positionInWindow()

    val drawn = drawnLines(layout, clip)
    val lines =
      when (drawn) {
        is DrawnLines.None -> return null
        is DrawnLines.Lines -> drawn.lines
        is DrawnLines.Cut -> drawn.lines
      }
    val clipped = drawn is DrawnLines.Cut
    val text =
      displayedText(layout, lines) ?: return unverified(node, ELLIPSIZED_AT_START_OR_MIDDLE)
    if (text.isEmpty()) return null
    // Text made only of zero-width characters draws nothing.
    val extent = horizontalExtent(layout, lines) ?: return null

    val style = style(layout, scale) ?: return unverified(node, FONT_SIZE_NOT_IN_SP)
    val firstBaseline = origin.y + layout.getLineBaseline(lines.first) * scale
    val lastBaseline = origin.y + layout.getLineBaseline(lines.last) * scale
    val bounds =
      PxRect(
        left = origin.x + extent.left * scale,
        top = firstBaseline - style.fontSize,
        right = origin.x + extent.right * scale,
        bottom = lastBaseline,
      )
    val styles = styleAndRuns(layout, style, scale)
    // The end of an ellipsized line is a subpixel detail of each toolkit (TextAspect.unobservable).
    val ends = HashSet<TextDimension>()
    var ellipsized = false
    for (line in lines) {
      if (!layout.isLineEllipsized(line)) continue
      ellipsized = true
      val rtl = layout.getParagraphDirection(layout.getLineStart(line)) == ResolvedTextDirection.Rtl
      ends += if (rtl) TextDimension.LEFT else TextDimension.RIGHT
    }
    // A cut text is compared on its characters (TextAspect.clipped).
    if (clipped) ends += TextAspect.CLIPPED_GEOMETRY
    // An opacity that cannot be read is not reported (TextAspect.opacity).
    if (node.opacity == null) ends += TextDimension.OPACITY
    return TextAspect(
      node.id,
      bounds,
      provenance(node),
      text,
      lines.count(),
      firstBaseline,
      lastBaseline,
      style = styles.style,
      styleRuns = styles.runs,
      ellipsized = ellipsized,
      clipped = clipped,
      unobservable = ends,
      fullText = if (ellipsized) fullText(layout, text) else null,
      opacity = node.opacity,
    )
  }

  /**
   * The whole text that [layout] lays out, before an ellipsis hides part of it (for a field, after
   * its visual or output transformation), or `null` when it is [drawn] itself.
   */
  private fun fullText(layout: TextLayoutResult, drawn: String): String? {
    val whole = layout.layoutInput.text.text.trim()
    return if (whole.isEmpty() || whole == drawn) null else whole
  }

  /** Which lines of a layout are drawn; see [drawnLines]. */
  private sealed interface DrawnLines {
    /** No line is drawn: the clip is empty or every line is outside it. */
    data object None : DrawnLines

    /** These lines are drawn whole, and no other line is drawn. */
    data class Lines(val lines: IntRange) : DrawnLines

    /**
     * A line is drawn in part, for [reason]; [lines] are the lines drawn whole or in part, whose
     * characters the text shows.
     */
    data class Cut(val reason: String, val lines: IntRange) : DrawnLines
  }

  /**
   * Returns the lines of [layout] that are drawn inside [clip], a rectangle relative to the
   * layout's origin, or every line if [clip] is `null`.
   *
   * The layout holds only the lines within its maximum line count. `BasicText` clips its text to
   * the layout's size when the text overflows that size and its overflow is not
   * [TextOverflow.Visible]; a text field clips its text to its text area, which is how the text
   * scrolls (see [textFieldClip]). A line outside the clip is not drawn, and a line partly outside
   * it is cut. Horizontally, a drawn line must lie inside the clip; it may end up to one pixel past
   * it, because the line's start is truncated to a whole pixel (see [horizontalExtent]). Text cut
   * in either direction gives the lines drawn whole or in part ([DrawnLines.Cut]): which glyphs of
   * a cut line are visible is not observed, so the text is reported with every character of those
   * lines and its geometry declared unobservable ([TextAspect.clipped]).
   */
  private fun drawnLines(layout: TextLayoutResult, clip: Rect?): DrawnLines {
    val all = 0 until layout.lineCount
    if (clip == null) return DrawnLines.Lines(all)
    if (clip.isEmpty) return DrawnLines.None
    var first = -1
    var last = -1
    var cut = false
    for (line in all) {
      val top = layout.getLineTop(line)
      val bottom = layout.getLineBottom(line)
      if (bottom <= clip.top || top >= clip.bottom) continue
      if (top < clip.top || bottom > clip.bottom) cut = true
      if (first < 0) first = line
      last = line
    }
    if (first < 0) return DrawnLines.None
    val lines = first..last
    if (cut) return DrawnLines.Cut(TextUnverifiedReason.CUT_BY_CLIP, lines)
    val extent = horizontalExtent(layout, lines) ?: return DrawnLines.Lines(lines)
    if (
      extent.left < clip.left - ALIGNMENT_ROUNDING_PX ||
        extent.right > clip.right + ALIGNMENT_ROUNDING_PX
    ) {
      return DrawnLines.Cut(TextUnverifiedReason.CUT_AT_SIDE_OF_CLIP, lines)
    }
    return DrawnLines.Lines(lines)
  }

  /** The most that the start of an aligned line moves when it is truncated to a pixel. */
  private const val ALIGNMENT_ROUNDING_PX = 1f

  /**
   * Returns the characters that [lines] of [layout] display, without leading and trailing
   * whitespace, or `null` if they cannot be known.
   *
   * A line ellipsized at its end shows its characters up to the ellipsis, then the ellipsis, as
   * `TextView` does. A line ellipsized at its start or in its middle hides characters that the
   * layout result does not identify, so its text is not known.
   */
  private fun displayedText(layout: TextLayoutResult, lines: IntRange): String? {
    val text = layout.layoutInput.text.text
    val displayed = StringBuilder()
    for (line in lines) {
      val start = layout.getLineStart(line)
      if (!layout.isLineEllipsized(line)) {
        displayed.append(text, start, layout.getLineEnd(line))
        continue
      }
      if (layout.layoutInput.overflow != TextOverflow.Ellipsis) return null
      // The visible end of a line ellipsized at its end is where the ellipsis starts.
      displayed.append(text, start, layout.getLineEnd(line, visibleEnd = true)).append(ELLIPSIS)
    }
    return displayed.toString().trim()
  }

  private const val ELLIPSIS = "\u2026"

  /** A horizontal range in pixels relative to the layout's origin. */
  private class Extent(val left: Float, val right: Float)

  /**
   * Returns the range from the leftmost line start to the rightmost line end of [lines] of [layout]
   * as they are drawn, or `null` if no line has any width.
   *
   * The paragraph is drawn by `android.text.Layout`, which starts a line that is not aligned to its
   * paragraph's start at its aligned edge minus the line's width truncated to whole pixels, while
   * [TextLayoutResult.getLineLeft] and [TextLayoutResult.getLineRight] place the line by its exact
   * width. The two differ by up to a pixel. The path of a line's characters is computed by the same
   * code that draws the line, so its horizontal bounds are where the line is drawn. The range of a
   * line ellipsized at its end runs to the end of the text, so that the path includes the ellipsis,
   * which the layout draws in place of the hidden characters.
   */
  private fun horizontalExtent(layout: TextLayoutResult, lines: IntRange): Extent? {
    var left = Float.POSITIVE_INFINITY
    var right = Float.NEGATIVE_INFINITY
    for (line in lines) {
      val start = layout.getLineStart(line)
      // An ellipsized line runs to its last character, so that its path includes the ellipsis.
      val end = layout.getLineEnd(line, visibleEnd = !layout.isLineEllipsized(line))
      // Empty lines draw nothing and would pull the extent toward their alignment point.
      if (end <= start) continue
      val bounds = layout.getPathForRange(start, end).getBounds()
      if (bounds.width <= 0f) continue
      left = minOf(left, bounds.left)
      right = maxOf(right, bounds.right)
    }
    if (left > right) return null
    return Extent(left, right)
  }

  /**
   * Reads the style the text is drawn with, or returns `null` if the font size cannot be converted.
   *
   * The layout input's style already includes the theme's text style and the color passed to the
   * composable. What is still unspecified is drawn with the text defaults, which [resolveDefaults]
   * fills in (for example 14 sp and normal weight). When no color is set, `BasicText` draws in
   * black. A brush (for example a gradient) replaces the color; the color is then dropped, as the
   * View capture drops it for a shader, so that it is unverified and the rest of the style is
   * compared.
   *
   * The font size is converted to pixels with the layout's own density, which applies the user's
   * font scale the same way the text was laid out, including nonlinear scaling of large fonts.
   */
  private fun style(layout: TextLayoutResult, scale: Float = 1f): TextStyle? {
    val input = layout.layoutInput
    val style = resolveDefaults(input.style, input.layoutDirection)
    val fontSize = style.fontSize
    if (!fontSize.isSp) return null
    return textStyle(style, with(input.density) { fontSize.toPx() } * scale)
  }

  /** The style [style] draws with, at [fontSizePx]; see [style]. */
  private fun textStyle(style: ComposeTextStyle, fontSizePx: Float): TextStyle {
    val color =
      when {
        style.brush != null -> null
        style.color.isSpecified -> Argb(style.color.toArgb())
        else -> Argb(Color.Black.toArgb())
      }
    val italic =
      style.fontStyle == FontStyle.Italic || (style.textGeometricTransform?.skewX ?: 0f) != 0f
    return TextStyle(
      color = color,
      fontSize = fontSizePx,
      fontWeight = (style.fontWeight ?: FontWeight.Normal).weight,
      italic = italic,
    )
  }

  /** The style of a text: one [style] for all of it, or [runs] of at least two styles. */
  private class StyleAndRuns(val style: TextStyle?, val runs: List<TextStyleRun>)

  /**
   * Returns [base], the style of the text of [layout] ([style]), or, when its span styles draw
   * parts of it in different styles, the style of each run instead ([TextStyleRun.normalize]).
   *
   * The style of a run is the text's style with every span style that covers the run merged into
   * it, in the order the text gives them, as the paragraph applies them. A font size in `em` is
   * relative to the text's own size. Span styles that draw all the text in one style give that
   * style and no runs.
   */
  private fun styleAndRuns(
    layout: TextLayoutResult,
    base: TextStyle,
    scale: Float = 1f,
  ): StyleAndRuns {
    val input = layout.layoutInput
    val spanStyles = input.text.spanStyles
    if (spanStyles.isEmpty()) return StyleAndRuns(base, emptyList())
    val text = input.text.text
    val resolved = resolveDefaults(input.style, input.layoutDirection)
    val boundaries = sortedSetOf(0, text.length)
    for (range in spanStyles) {
      boundaries += range.start.coerceIn(0, text.length)
      boundaries += range.end.coerceIn(0, text.length)
    }
    val segments = ArrayList<TextStyleRun>()
    var start = -1
    for (end in boundaries) {
      if (start >= 0 && end > start) {
        var merged = resolved
        for (range in spanStyles) {
          if (range.start <= start && range.end >= end) merged = merged.merge(range.item)
        }
        val fontSize = merged.fontSize
        val fontSizePx =
          when {
            fontSize.isSp -> with(input.density) { fontSize.toPx() } * scale
            fontSize.isEm -> base.fontSize * fontSize.value
            else -> base.fontSize
          }
        segments += TextStyleRun(start, end, textStyle(merged, fontSizePx))
      }
      start = end
    }
    val runs = TextStyleRun.normalize(text, segments)
    return if (runs.size == 1) StyleAndRuns(runs.single().style, emptyList())
    else StyleAndRuns(null, runs)
  }

  private fun semanticsText(config: SemanticsConfiguration): String? =
    config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }

  /**
   * Returns the layout of [reported]'s input as the node draws it, or `null` if it cannot be
   * reproduced.
   *
   * `BasicText` with a plain `String` reports to semantics a second layout of its input, which
   * differs from the paragraph it draws in three ways:
   * - **Direction.** The drawn paragraph is laid out with its style's defaults resolved for the
   *   layout direction ([resolveDefaults]); an unspecified text direction becomes the layout
   *   direction. The reported layout leaves the style unresolved, and there an unspecified
   *   direction is taken from the text's first strong character. Hebrew drawn from the left in a
   *   left-to-right layout is reported as starting on the right.
   * - **Width.** The drawn paragraph is laid out at the width the text measures: the text's own
   *   width within the offered range, or exactly the offered width when it is fixed. Without soft
   *   wrapping or an ellipsis, a text wider than the offered width keeps its own width and is
   *   clipped. The reported layout is laid out at the largest offered width, so an aligned line
   *   that is not at the left is reported where it would be in that width, for example on the right
   *   of the screen for short text in a right-to-left layout.
   * - **Line limit.** Without soft wrapping, an ellipsis limits the drawn paragraph to one line.
   *
   * The text is therefore broken into lines again the way the drawn paragraph is: the width follows
   * from the node's size (`ParagraphLayoutCache` gives the node the drawn width, limited to the
   * offered range) and from the text's own width. The lines are broken from the paragraph
   * measurements that Compose made for the reported layout ([drawnIntrinsics]), so that every
   * setting Compose measured the text with is kept as it is, whatever the Compose version.
   * `BasicText` with an `AnnotatedString` reports the layout it draws, which was laid out the same
   * way, so breaking it again changes nothing. `ComposeTextInkTest` checks each difference against
   * the ink.
   */
  private fun drawnLayout(reported: TextLayoutResult): TextLayoutResult? {
    val input = reported.layoutInput
    val intrinsics = drawnIntrinsics(reported) ?: return null
    val isEllipsis =
      input.overflow == TextOverflow.Ellipsis ||
        input.overflow == TextOverflow.StartEllipsis ||
        input.overflow == TextOverflow.MiddleEllipsis
    val width =
      if (input.softWrap || isEllipsis) reported.size.width
      else maxOf(reported.size.width, ceil(intrinsics.maxIntrinsicWidth).toInt())
    val maxLines = if (!input.softWrap && isEllipsis) 1 else input.maxLines
    val paragraph =
      MultiParagraph(
        intrinsics,
        Constraints(maxWidth = width, maxHeight = input.constraints.maxHeight),
        maxLines,
        input.overflow,
      )
    // The input is kept as reported; the capture reads only its text, style, overflow, density,
    // and layout direction from it, which the drawn paragraph shares.
    return TextLayoutResult(input, paragraph, reported.size)
  }

  /**
   * Returns the paragraph measurements of the text that [reported] lays out, with its direction as
   * the node draws it, or `null` if they cannot be reproduced.
   *
   * The measurements of the reported layout ([MultiParagraph.intrinsics]) are used whenever the
   * drawn direction would not change them: when the style's text direction is set, or when the
   * paragraph direction that the reported layout took from the text is, on every line, the layout
   * direction that the drawn paragraph is given. A paragraph's direction is all that the text
   * direction decides, so the lines are then the same.
   *
   * Otherwise, the text is measured again by the public [TextMeasurer], which takes no setting that
   * only some Compose versions have, and which resolves an unspecified text direction to the layout
   * direction as the drawn paragraph does. Its measurements are trusted only if the measurer
   * reproduces the reported layout: measured with the direction taken from the text (with either
   * default for a paragraph without a strongly directional character) and broken into lines as the
   * reported layout was, they must give the reported lines exactly ([sameLines]). A setting that
   * the measurer does not see, such as a default locale list that the app provides to its
   * composition, makes them differ.
   */
  private fun drawnIntrinsics(reported: TextLayoutResult): MultiParagraphIntrinsics? {
    val input = reported.layoutInput
    if (input.style.textDirection != TextDirection.Unspecified) {
      return reported.multiParagraph.intrinsics
    }
    val drawnDirection = input.layoutDirection.toResolvedTextDirection()
    var sameDirection = true
    for (line in 0 until reported.lineCount) {
      if (reported.getParagraphDirection(reported.getLineStart(line)) != drawnDirection) {
        sameDirection = false
        break
      }
    }
    if (sameDirection) return reported.multiParagraph.intrinsics
    @Suppress("DEPRECATION") // Compose 1.13 adds an overload with a default locale list.
    val measurer =
      TextMeasurer(input.fontFamilyResolver, input.density, input.layoutDirection, cacheSize = 0)
    // The reported layout takes the direction of a paragraph without a strongly directional
    // character from its locale, which the measurer cannot be given; either default may match.
    var reproduced = false
    for (fromText in listOf(TextDirection.ContentOrLtr, TextDirection.ContentOrRtl)) {
      val intrinsics = measure(measurer, input, input.style.copy(textDirection = fromText))
      // The measurer places the lines in a width of its own; the reported layout is in the
      // largest offered width.
      val paragraph = MultiParagraph(intrinsics, input.constraints, input.maxLines, input.overflow)
      if (sameLines(TextLayoutResult(input, paragraph, reported.size), reported)) {
        reproduced = true
        break
      }
    }
    if (!reproduced) return null
    return measure(measurer, input, input.style)
  }

  /**
   * The direction of a paragraph laid out in [this] direction, which is how a paragraph of
   * unspecified text direction is drawn.
   */
  private fun LayoutDirection.toResolvedTextDirection(): ResolvedTextDirection =
    when (this) {
      LayoutDirection.Ltr -> ResolvedTextDirection.Ltr
      LayoutDirection.Rtl -> ResolvedTextDirection.Rtl
    }

  /** Returns the measurements of [input]'s text in [style] by [measurer]. */
  private fun measure(
    measurer: TextMeasurer,
    input: TextLayoutInput,
    style: ComposeTextStyle,
  ): MultiParagraphIntrinsics =
    measurer
      .measure(
        text = input.text,
        style = style,
        overflow = input.overflow,
        softWrap = input.softWrap,
        maxLines = input.maxLines,
        placeholders = input.placeholders,
        constraints = input.constraints,
      )
      .multiParagraph
      .intrinsics

  /**
   * Whether [a] and [b] break their text into the same lines, at the same positions: the same
   * characters on each line, the same ellipsis, and the same line bounds and baseline.
   */
  internal fun sameLines(a: TextLayoutResult, b: TextLayoutResult): Boolean {
    if (a.layoutInput.text != b.layoutInput.text || a.lineCount != b.lineCount) return false
    for (line in 0 until a.lineCount) {
      if (
        a.getLineStart(line) != b.getLineStart(line) ||
          a.getLineEnd(line) != b.getLineEnd(line) ||
          a.isLineEllipsized(line) != b.isLineEllipsized(line) ||
          a.getLineLeft(line) != b.getLineLeft(line) ||
          a.getLineRight(line) != b.getLineRight(line) ||
          a.getLineTop(line) != b.getLineTop(line) ||
          a.getLineBottom(line) != b.getLineBottom(line) ||
          a.getLineBaseline(line) != b.getLineBaseline(line)
      ) {
        return false
      }
    }
    return true
  }

  /**
   * Returns the uniform positive screen scale of [coordinates] (1.0 when unscaled), or `null` if
   * [coordinates] are non-uniformly scaled, mirrored, rotated, or skewed relative to the screen.
   * The screen transform includes graphics layers and the transforms of the Views around the
   * composition.
   */
  private fun uniformScale(coordinates: LayoutCoordinates): Float? {
    val matrix = Matrix()
    coordinates.transformToScreen(matrix)
    val origin = matrix.map(Offset.Zero)
    val x = matrix.map(Offset(UNIT, 0f)) - origin
    val y = matrix.map(Offset(0f, UNIT)) - origin
    val xy = matrix.map(Offset(UNIT, UNIT))
    val scaleX = x.x / UNIT
    val scaleY = y.y / UNIT
    val skewY = x.y / UNIT
    val skewX = y.x / UNIT
    if (
      !scaleX.isFinite() ||
        !scaleY.isFinite() ||
        !skewX.isFinite() ||
        !skewY.isFinite() ||
        !xy.x.isFinite() ||
        !xy.y.isFinite() ||
        scaleX <= 0f ||
        scaleY <= 0f
    ) {
      return null
    }
    val noise = SCALE_NOISE * maxOf(scaleX, scaleY)
    if (abs(skewX) > noise || abs(skewY) > noise) return null
    if (abs(scaleX - scaleY) > noise) return null
    val expectedX = origin.x + x.x + y.x
    val expectedY = origin.y + x.y + y.y
    val cornerTol = noise * UNIT
    if (abs(xy.x - expectedX) > cornerTol || abs(xy.y - expectedY) > cornerTol) return null
    val avg = (scaleX + scaleY) * 0.5f
    return if (abs(avg - 1f) <= SCALE_NOISE) 1f else avg
  }

  private const val UNIT = 100f
  private const val SCALE_NOISE = 1e-4f

  // Reasons for an unverified text that only the Compose capture reports; the reasons that the View
  // capture reports too are in [TextUnverifiedReason].
  internal const val NO_LAYOUT_RESULT = "text has no layout result"
  internal const val NO_DRAWING_NODE = "text field drawing node not found"
  internal const val SCALED_OR_ROTATED = "text is scaled or rotated"
  internal const val ELLIPSIZED_AT_START_OR_MIDDLE =
    "text is ellipsized at its start or in its middle"
  internal const val FONT_SIZE_NOT_IN_SP = "font size is not in sp"
  internal const val LAYOUT_NOT_REPRODUCED = "drawn text layout cannot be reproduced"

  private fun unverified(node: ComposeNode, reason: String) =
    UnverifiedAspect(node.id, node.visibleBounds, provenance(node), reason)

  internal fun provenance(node: ComposeNode): String = "compose ${node.id.value}"
}
