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

import android.content.res.Resources
import android.graphics.Path
import android.graphics.RectF
import android.text.Layout
import android.view.View
import android.widget.TextView
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TextDimension
import com.google.uiverification.aspect.TextStyle
import com.google.uiverification.aspect.TextStyleRun
import com.google.uiverification.aspect.TextUnverifiedReason
import com.google.uiverification.aspect.UnverifiedAspect
import com.google.uiverification.capture.PxPoint
import com.google.uiverification.capture.PxRange
import com.google.uiverification.capture.PxScaleTranslate

/**
 * Extracts text aspects from Views.
 *
 * Only [TextView] defines [TextView.getLayout], the framework object that holds the text actually
 * drawn, so selecting `TextView` here selects a contract rather than guessing what the View is. The
 * text is read from the layout, not from [TextView.getText], so transformations such as all-caps
 * and password masking are reflected as displayed.
 *
 * **What this covers.** Every View that draws text through a [TextView] is captured, whatever its
 * class or library:
 * - Widgets that extend `TextView`: the framework's `Button`, `EditText`, `CheckBox`,
 *   `RadioButton`, `Switch` (its label), and `CheckedTextView`; their AppCompat versions; and
 *   Material widgets such as `MaterialButton`, `ExtendedFloatingActionButton`, `Chip`,
 *   `MaterialTextView`, `MaterialCheckBox`, `MaterialRadioButton`, and `SwitchMaterial`.
 * - Composite widgets that show their text in a child `TextView`, which the traversal visits like
 *   any other View: for example a `Toolbar` title, `TabLayout` tabs, and `BottomNavigationView`
 *   labels.
 * - Custom Views, as long as they extend `TextView` or show their text in a child `TextView`.
 *
 * `ViewTextCoverageTest` checks the widgets named above.
 *
 * **What this does not cover.** Text that a View draws itself on the `Canvas` (`Canvas.drawText`,
 * or a `Layout` drawn in `onDraw`) is not captured, because no framework API exposes it. This
 * includes custom Views that draw text in `onDraw`, and some Material widgets that draw text with
 * an internal helper rather than a `TextView`: the floating label of `TextInputLayout`, the title
 * of `CollapsingToolbarLayout`, badge numbers (`BadgeDrawable`), and `Slider` value labels. Text
 * inside images and `WebView` content is not captured either. When the legacy screen draws such
 * text and the migrated screen draws the same text with a Compose `Text`, the diff sees text only
 * on the migrated side. Library adapters (see [ViewCaptureAdapter]) capture such text for the entry
 * points they support, for example the `TextInputLayout` label.
 */
object ViewTextCapture {

  /** Returns the text aspect of [node], an [UnverifiedAspect], or `null` if it draws no text. */
  fun capture(node: ViewNode): Aspect? {
    val textView = node.view as? TextView ?: return null
    val layout = textView.layout
    if (layout == null) {
      // The layout is dropped when the text changes and is rebuilt in the next layout pass (see
      // `textNotYetLaidOutIsUnverified`). Until then the drawn text cannot be observed: the screen
      // still shows the previous layout, and getText() is the new text before any transformation.
      // getText() is therefore not reported; it only tells whether there is any text that the next
      // layout would draw. If there is none, nothing is reported, as for any empty TextView.
      if (textView.text.isNullOrBlank()) return null
      return UnverifiedAspect(
        node.id,
        node.visibleBounds,
        provenance(node),
        reason = TextUnverifiedReason.NOT_LAID_OUT,
      )
    }
    if (displayedText(layout, 0 until layout.lineCount).isEmpty()) return null
    return textViewAspect(node, textView, layout)
  }

  /**
   * Returns the characters that [lines] of [layout] display, without leading and trailing
   * whitespace.
   *
   * The layout's text is the text as displayed: transformed (all-caps, password masking) and, when
   * the `TextView` ellipsizes, with the ellipsis in place of the characters it hides. The ellipsis
   * keeps the text's length by filling the hidden characters with U+FEFF (zero width no-break
   * space), which draws nothing and is removed here.
   */
  internal fun displayedText(layout: Layout, lines: IntRange): String {
    if (lines.isEmpty()) return ""
    val start = layout.getLineStart(lines.first)
    val end = layout.getLineEnd(lines.last)
    return layout.text.subSequence(start, end).toString().replace(ELLIPSIS_FILLER, "").trim()
  }

  private const val ELLIPSIS_FILLER = "\uFEFF"

  /**
   * Places the layout's lines in window coordinates.
   *
   * [TextView.onDraw] draws its layout translated by [TextView.getTotalPaddingLeft] and
   * [TextView.getTotalPaddingTop] and scrolled by the TextView's own scroll offset. The total
   * padding includes everything a widget draws beside its text: padding, compound drawables (for
   * example a `MaterialButton` or `Chip` icon), the button of a `CheckBox` or `RadioButton`, the
   * track of a `Switch`, and the offset of vertical gravity. [ViewToWindow] maps these local pixels
   * to the window: the positions, margins, and paddings of all ancestors, their scroll offsets
   * (also in the middle of a drag), translations, and scales, of the TextView and of any ancestor,
   * around their pivots. Horizontal alignment, including right-to-left text that starts on the
   * right, is in the layout's line positions. `ViewTextInkTest` checks all of these against the
   * pixels drawn.
   *
   * Scaled text is drawn with every length scaled: the line ends and baselines are mapped through
   * the scale, and the font size used for the top of [TextAspect.bounds] is scaled vertically.
   *
   * TODO: Text that is rotated, skewed, or mirrored (a negative scale), by the TextView or by an
   *   ancestor, is reported as unverified, because its lines are no longer horizontal and an
   *   axis-aligned [TextAspect] cannot describe them. Support it when an evaluation task needs it.
   * TODO: The stretch overscroll of Android 12 and later is a rendering effect that no position
   *   reflects; text stretched at the end of a scrolled list is reported where it is without the
   *   stretch. Robolectric does not draw the effect, so this is not checked yet.
   *
   * Vertically, the text is located by its baselines; see [TextAspect] for why.
   */
  private fun textViewAspect(node: ViewNode, textView: TextView, layout: Layout): Aspect? {
    val toWindow =
      ViewToWindow.transform(textView)
        ?: return unverified(node, "text is rotated, skewed, or mirrored")
    // Where onDraw puts the layout's origin, in the TextView's local pixels.
    val origin =
      PxPoint(
        (textView.totalPaddingLeft - textView.scrollX).toFloat(),
        (textView.totalPaddingTop - textView.scrollY).toFloat(),
      )
    val drawn = drawnLines(layout, origin, textClip(textView))
    val lines =
      when (drawn) {
        is DrawnLines.Lines -> drawn.lines
        is DrawnLines.Cut -> drawn.lines
      }
    val text = displayedText(layout, lines)
    // Text made only of zero-width characters draws nothing.
    if (text.isEmpty()) return null
    val extent = horizontalExtentPx(layout, lines) ?: return null
    val fontSize = textView.textSize * toWindow.scaleY
    val style =
      ViewTextStyleCapture.styleAndRuns(textView, layout.text, textView.currentTextColor, fontSize)
    return layoutAspect(
      node,
      provenance(node),
      text,
      layout,
      origin,
      extent,
      textView.textSize,
      toWindow,
      style.style,
      lines,
      style.runs,
      clipped = drawn is DrawnLines.Cut,
      fullText = shownText(textView),
    )
  }

  /**
   * The whole text that [textView] shows, before an ellipsis hides part of it: its text through its
   * transformation method (all-caps, password masking), as its layout holds it before ellipsizing.
   */
  private fun shownText(textView: TextView): String {
    val text = textView.text ?: return ""
    val shown = textView.transformationMethod?.getTransformation(text, textView) ?: text
    return shown.toString().trim()
  }

  /**
   * The rectangle [TextView.onDraw] clips its text to, in the TextView's local pixels.
   *
   * `onDraw` clips to the area inside the compound paddings, widened by the text shadow. At the top
   * it clips to the extended padding only while the text is scrolled, and at the bottom only while
   * it is not scrolled to its end. The extended paddings include the space that a maximum line
   * count leaves below the last line it shows, so the lines past that count are clipped away.
   * `onDraw` computes the rectangle in scrolled coordinates; here the scroll offset is removed.
   */
  internal fun textClip(textView: TextView): PxBox {
    val layoutHeight = textView.layout?.height ?: 0
    val contentHeight =
      textView.height - textView.compoundPaddingTop - textView.compoundPaddingBottom
    val maxScrollY = layoutHeight - contentHeight
    val scrollY = textView.scrollY
    var left = textView.compoundPaddingLeft.toFloat()
    var top = if (scrollY == 0) 0f else textView.extendedPaddingTop.toFloat()
    var right = (textView.width - textView.compoundPaddingRight).toFloat()
    var bottom =
      textView.height.toFloat() -
        if (scrollY == maxScrollY) 0f else textView.extendedPaddingBottom.toFloat()
    val radius = textView.shadowRadius
    if (radius != 0f) {
      left += minOf(0f, textView.shadowDx - radius)
      right += maxOf(0f, textView.shadowDx + radius)
      top += minOf(0f, textView.shadowDy - radius)
      bottom += maxOf(0f, textView.shadowDy + radius)
    }
    return PxBox(left, top, right, bottom)
  }

  /** A rectangle in a View's local pixels. */
  internal class PxBox(val left: Float, val top: Float, val right: Float, val bottom: Float)

  /** Which lines of a layout are drawn inside a clip; see [drawnLines]. */
  internal sealed interface DrawnLines {
    /** These lines are drawn whole, and no other line is drawn. */
    class Lines(val lines: IntRange) : DrawnLines

    /**
     * A line is drawn in part, for [reason]; [lines] are the lines drawn whole or in part, whose
     * characters the text shows.
     */
    class Cut(val reason: String, val lines: IntRange) : DrawnLines
  }

  /**
   * Returns the lines of [layout] that are drawn inside [clip] when its origin is at [origin], all
   * in the same local pixels.
   *
   * A line is drawn whole if the paint's integer ascent and descent around its baseline are inside
   * the clip vertically, and not drawn at all if they are outside. A line between the two is cut
   * through its glyphs. Horizontally, a drawn line must lie inside the clip; it may end up to one
   * pixel past it, because `Layout` truncates the start of an aligned line to a whole pixel and the
   * line then ends at a fraction past its aligned edge (see [horizontalExtentPx]). Text cut in
   * either direction gives the lines drawn whole or in part ([DrawnLines.Cut]): which glyphs of a
   * cut line are visible is not observed, so the text is reported with every character of those
   * lines and its geometry declared unobservable ([TextAspect.clipped]).
   */
  internal fun drawnLines(layout: Layout, origin: PxPoint, clip: PxBox): DrawnLines {
    // The layout's own line ascent and descent include line spacing and font padding. Without
    // them, a line spans the paint's integer ascent and descent, as the layout rounds them.
    val font = layout.paint.fontMetricsInt
    var first = -1
    var last = -1
    var cut = false
    for (line in 0 until layout.lineCount) {
      val baseline = origin.y + layout.getLineBaseline(line)
      val top = baseline + font.ascent
      val bottom = baseline + font.descent
      if (bottom <= clip.top || top >= clip.bottom) continue
      if (top < clip.top || bottom > clip.bottom) cut = true
      if (first < 0) first = line
      last = line
    }
    if (first < 0) return DrawnLines.Lines(IntRange.EMPTY)
    val lines = first..last
    if (cut) return DrawnLines.Cut(TextUnverifiedReason.CUT_BY_CLIP, lines)
    val extent = horizontalExtentPx(layout, lines) ?: return DrawnLines.Lines(lines)
    if (
      origin.x + extent.left < clip.left - ALIGNMENT_ROUNDING_PX ||
        origin.x + extent.right > clip.right + ALIGNMENT_ROUNDING_PX
    ) {
      return DrawnLines.Cut(TextUnverifiedReason.CUT_AT_SIDE_OF_CLIP, lines)
    }
    return DrawnLines.Lines(lines)
  }

  /** The most that the start of an aligned line moves when `Layout` truncates it to a pixel. */
  private const val ALIGNMENT_ROUNDING_PX = 1f

  private fun unverified(node: ViewNode, reason: String) =
    UnverifiedAspect(node.id, node.visibleBounds, provenance(node), reason)

  /**
   * Builds the [TextAspect] of the lines of [layout], drawn with the layout's origin at [origin].
   *
   * Library adapters use it for text that a widget lays out and draws itself, so that such text is
   * reported exactly as text drawn by a [TextView] is.
   *
   * @param origin where the layout's origin is drawn, in the local pixels of the View that draws
   *   it.
   * @param extent the horizontal range that the lines draw, relative to the layout's origin.
   * @param textSizePx the text size in the same local pixels, for the top of [TextAspect.bounds].
   * @param toWindow maps those local pixels to window pixels (see [ViewToWindow]).
   * @param style the style the lines are drawn with (see [ViewTextStyleCapture]).
   * @param drawnLines the lines that are drawn, all of them unless the View clips some away.
   * @param styleRuns the style of each run when spans draw the text in several styles (see
   *   [ViewTextStyleCapture.styleAndRuns]); [style] is then `null`.
   * @param fullText the whole text before an ellipsis hides part of it, kept as
   *   [TextAspect.fullText] when a drawn line is ellipsized and it differs from [text].
   */
  fun layoutAspect(
    node: ViewNode,
    provenance: String,
    text: String,
    layout: Layout,
    origin: PxPoint,
    extent: PxRange,
    textSizePx: Float,
    toWindow: PxScaleTranslate,
    style: TextStyle?,
    drawnLines: IntRange = 0 until layout.lineCount,
    styleRuns: List<TextStyleRun> = emptyList(),
    clipped: Boolean = false,
    fullText: String? = null,
  ): TextAspect {
    val lines = lineGeometry(layout, origin, extent, textSizePx, toWindow, drawnLines)
    // The end of an ellipsized line is a subpixel detail of each toolkit (TextAspect.unobservable).
    val ends = HashSet<TextDimension>()
    var ellipsized = false
    for (line in drawnLines) {
      if (layout.getEllipsisCount(line) == 0) continue
      ellipsized = true
      val rtl = layout.getParagraphDirection(line) == Layout.DIR_RIGHT_TO_LEFT
      ends += if (rtl) TextDimension.LEFT else TextDimension.RIGHT
    }
    // A cut text is compared on its characters (TextAspect.clipped).
    if (clipped) ends += TextAspect.CLIPPED_GEOMETRY
    // Only a View that Compose embeds under a layer of unknown alpha has no opacity.
    if (node.opacity == null) ends += TextDimension.OPACITY
    return TextAspect(
      node.id,
      lines.bounds,
      provenance,
      text,
      lines.lineCount,
      lines.firstBaseline,
      lines.lastBaseline,
      style,
      styleRuns,
      ellipsized = ellipsized,
      clipped = clipped,
      unobservable = ends,
      fullText = if (ellipsized && fullText != null && fullText != text) fullText else null,
      opacity = node.opacity,
    )
  }

  /**
   * Where the lines of a layout are drawn, in window pixels, as [TextAspect] defines them.
   *
   * @property fontSize the text size as drawn, scaled vertically like the lines.
   */
  internal class LineGeometry(
    val bounds: PxRect,
    val lineCount: Int,
    val firstBaseline: Float,
    val lastBaseline: Float,
    val fontSize: Float,
  )

  /** Places the lines of [layout] in the window; the parameters are those of [layoutAspect]. */
  internal fun lineGeometry(
    layout: Layout,
    origin: PxPoint,
    extent: PxRange,
    textSizePx: Float,
    toWindow: PxScaleTranslate,
    drawnLines: IntRange = 0 until layout.lineCount,
  ): LineGeometry {
    val lineCount = drawnLines.count()
    val firstBaseline = toWindow.mapY(origin.y + layout.getLineBaseline(drawnLines.first))
    val lastBaseline = toWindow.mapY(origin.y + layout.getLineBaseline(drawnLines.last))
    val fontSize = textSizePx * toWindow.scaleY
    val bounds =
      PxRect(
        left = toWindow.mapX(origin.x + extent.left),
        top = firstBaseline - fontSize,
        right = toWindow.mapX(origin.x + extent.right),
        bottom = lastBaseline,
      )
    return LineGeometry(bounds, lineCount, firstBaseline, lastBaseline, fontSize)
  }

  /**
   * Returns the range from the leftmost line start to the rightmost line end of [lines] of [layout]
   * as they are drawn, in pixels relative to the layout's origin, or `null` if no line has any
   * width.
   *
   * `Layout.draw` starts a line that is not aligned to its paragraph's start at its aligned edge
   * minus the line's width truncated to whole pixels (for centered lines, half of that, rounded
   * down), and `Layout.getLineLeft` and `getLineRight` do not: they place the line by its exact
   * width, or for a `BoringLayout` by its width rounded up. The two differ by up to a pixel. The
   * selection path of a line's characters is computed by the same code that draws the line, so its
   * horizontal bounds are where the line is drawn, for every alignment and direction, including
   * lines that mix directions.
   */
  internal fun horizontalExtentPx(
    layout: Layout,
    lines: IntRange = 0 until layout.lineCount,
  ): PxRange? {
    var left = Float.POSITIVE_INFINITY
    var right = Float.NEGATIVE_INFINITY
    val path = Path()
    val bounds = RectF()
    for (line in lines) {
      val start = layout.getLineStart(line)
      val end = layout.getLineVisibleEnd(line)
      // Empty lines draw nothing and would pull the extent toward their alignment point.
      if (end <= start) continue
      layout.getSelectionPath(start, end, path)
      path.computeBounds(bounds, /* exact= */ true)
      if (bounds.width() <= 0f) continue
      left = minOf(left, bounds.left)
      right = maxOf(right, bounds.right)
    }
    if (left > right) return null
    return PxRange(left, right)
  }

  /**
   * Describes [node] for reports: its path and, if it has one, its resource id. Library adapters
   * (see [ViewCaptureAdapter]) use it too, so that all aspects of a View name it the same way.
   */
  fun provenance(node: ViewNode): String {
    val name = resourceName(node.view)
    return if (name == null) "view ${node.id.value}" else "view ${node.id.value} @id/$name"
  }

  private fun resourceName(view: View): String? {
    if (view.id == View.NO_ID) return null
    return try {
      view.resources.getResourceEntryName(view.id)
    } catch (e: Resources.NotFoundException) {
      null
    }
  }
}
