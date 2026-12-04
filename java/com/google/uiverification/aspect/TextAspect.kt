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
 * A run of text drawn on screen.
 *
 * Geometry is defined by the drawn lines, not by the node that holds them, so that the same text
 * laid out by different containers compares equal:
 * - Horizontally, [bounds] spans from the leftmost line start to the rightmost line end.
 * - Vertically, the text is located by its baselines. A baseline is the line the glyphs of a text
 *   line sit on: letters such as "x" end on it and descenders such as the tail of "g" go below it.
 *   It is where the glyphs are drawn, so two screens with the same baselines draw their text at the
 *   same height. The top of a line is not: it also includes font padding (`includeFontPadding`) and
 *   the part of the line height placed above the glyphs, and Android Views (`TextView`) and Jetpack
 *   Compose (`Text`) place these differently for glyphs drawn at the same height. When the glyphs
 *   themselves are drawn at a different height, for example because of font padding, the baselines
 *   differ too, as they should.
 * - [bounds] spans from one font size above [firstBaseline] down to [lastBaseline]. It is a box for
 *   pairing aspects by overlap. It is not the box the glyphs' ink covers, and the diff does not
 *   compare its top; it compares the baselines.
 *
 * @property text the characters as displayed, after any transformation the toolkit applies before
 *   drawing (for example all-caps or password masking). Leading and trailing whitespace is removed
 *   because it draws no ink.
 * @property lineCount the number of drawn lines.
 * @property firstBaseline the baseline of the first line, in screen pixels.
 * @property lastBaseline the baseline of the last line, in screen pixels.
 * @property style how the text is drawn, or `null` only if parts of the text are drawn in a
 *   different style (for example one colored or bold word); [styleRuns] then gives the style of
 *   each part (docs/diff.md, "Text with spans").
 * @property styleRuns for a text whose spans draw parts of it in different styles, the style of
 *   each run of characters, in order, at least two ([TextStyleRun.normalize]); empty otherwise,
 *   also for a text whose spans draw it all in one style, which [style] then gives.
 * @property ellipsized whether a drawn line is cut and ends with an ellipsis. [text] then holds the
 *   ellipsis, so a text cut at another point differs in its characters.
 * @property unobservable the style dimensions ([TextDimension.STYLE]) that capture does not observe
 *   for this text by design, for example the style of a label drawn with a paint that no public
 *   value reveals. Each has no value. A property of [style] that is `null` without being declared
 *   here, such as the color of a text drawn with a shader, is one that capture could not observe
 *   for this text. The diff tells the two apart (docs/diff.md, "Verdicts"). An [ellipsized] text
 *   also declares the end of its lines ([TextDimension.RIGHT] for left-to-right text,
 *   [TextDimension.LEFT] for right-to-left text): where the ellipsis ends depends on how each
 *   toolkit measures the kept characters and the ellipsis, which is a subpixel style detail. That
 *   end stays in [bounds], for pairing, but the diff does not compare it (docs/diff.md, "Ellipsized
 *   text"). A [clipped] text declares [CLIPPED_GEOMETRY].
 * @property clipped whether a drawn line is cut by the clip of the text, above, below, or at a
 *   side, so that only part of its glyphs show. Which glyphs show is not observed: [text] holds
 *   every character of the lines drawn whole or in part, and the text declares its positions and
 *   line count unobservable ([CLIPPED_GEOMETRY]), so that the diff compares it on its characters
 *   and style (docs/diff.md, "Cut text").
 * @property fullText for an [ellipsized] text, its whole text as the toolkit shows it before the
 *   ellipsis hides part of it (transformed as [text] is, for example all-caps), or `null` when the
 *   text is not ellipsized. Where an ellipsis cuts depends on the width of the screen, so a target
 *   names a text by it (TargetResolver, ScreenAnalysis): the same on every display profile and both
 *   toolkits. The diff does not compare it; it compares [text].
 * @property opacity the opacity the node that draws the text appears with: the product of its own
 *   alpha and the alphas of its ancestors, from 0 (exclusive; a node drawn with zero opacity is not
 *   captured) to 1. It is the opacity of everything the node draws, its background included, so it
 *   is reported apart from the text color ([TextStyle.color]), which does not include it
 *   (docs/text_capture.md, "Opacity"). `null` when capture cannot read one of those alphas, which
 *   the text then declares ([TextDimension.OPACITY]).
 */
data class TextAspect(
  override val nodeId: NodeId,
  override val bounds: PxRect,
  @ReportOnly override val provenance: String,
  val text: String,
  val lineCount: Int,
  val firstBaseline: Float,
  val lastBaseline: Float,
  val style: TextStyle?,
  val styleRuns: List<TextStyleRun> = emptyList(),
  val ellipsized: Boolean = false,
  val clipped: Boolean = false,
  val unobservable: Set<TextDimension> = emptySet(),
  val fullText: String? = null,
  val opacity: Float? = 1f,
) : Aspect {
  init {
    if (styleRuns.isNotEmpty()) {
      require(style == null) {
        "A text with style runs must have a null style: its runs give the style of each part"
      }
      require(styleRuns.size >= 2) {
        "A text with style runs must have at least two: a text drawn in one style has the style " +
          "and no style runs"
      }
    }
    require(opacity != null || TextDimension.OPACITY in unobservable) {
      "A text without an opacity declares it unobservable"
    }
    require(opacity == null || (opacity > 0f && opacity <= 1f)) { "Bad opacity $opacity" }
    for (dimension in unobservable) {
      val value: Any? =
        when (dimension) {
          TextDimension.COLOR -> style?.color
          TextDimension.FONT_SIZE -> style?.fontSize
          TextDimension.FONT_WEIGHT -> style?.fontWeight
          TextDimension.ITALIC -> style?.italic
          TextDimension.OPACITY -> opacity
          TextDimension.LEFT,
          TextDimension.RIGHT -> {
            require(ellipsized || clipped) {
              "Only an ellipsized or clipped text declares its $dimension"
            }
            null
          }
          TextDimension.FIRST_BASELINE,
          TextDimension.LAST_BASELINE,
          TextDimension.LINE_COUNT -> {
            require(clipped) { "Only a clipped text declares its $dimension" }
            null
          }
          else -> throw IllegalArgumentException("A text always reports its $dimension")
        }
      require(value == null) { "The unobservable $dimension has a value: $value" }
    }
  }

  companion object {
    /** The dimensions that a [clipped] text declares unobservable: its positions and line count. */
    val CLIPPED_GEOMETRY: Set<TextDimension> =
      setOf(
        TextDimension.LEFT,
        TextDimension.RIGHT,
        TextDimension.FIRST_BASELINE,
        TextDimension.LAST_BASELINE,
        TextDimension.LINE_COUNT,
      )
  }

  override fun moved(dx: Float, dy: Float): TextAspect =
    copy(
      bounds = bounds.moved(dx, dy),
      firstBaseline = firstBaseline + dy,
      lastBaseline = lastBaseline + dy,
    )
}
