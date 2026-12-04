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
 * A run of text whose characters are known but whose geometry is only partly known.
 *
 * Some libraries draw text with code that exposes the text but not everything about how it is
 * drawn. For example, the floating label of a Material `TextInputLayout` takes its size, when it
 * sits above the field, from a text appearance that the library does not expose. Capture then
 * reports the text, the parts of the geometry it can compute from public values, and `null` for the
 * rest. The diff compares what is reported and does not compare a `null` value (overview.md R2:
 * drop a dimension rather than guess it).
 *
 * Use [TextAspect] instead whenever the full geometry is known.
 *
 * The capture of the collapsed `TextInputLayout` label is the only producer of this kind. It
 * computes every value from public values and declares its baseline and font size unobservable, so
 * it leaves both precision fields ([firstBaselinePrecisionPx], [fontSizePrecisionPx]) at 0. They
 * are for a capture that measures a value from the drawn pixels instead.
 *
 * - [bounds] is the area the text is drawn in, as far as it is known: horizontally the space the
 *   text is laid out in, vertically from [lineTop] down to [firstBaseline], or down to the bottom
 *   of the space the text is laid out in when [firstBaseline] is not known. Like
 *   [TextAspect.bounds], it is a box for pairing aspects by overlap.
 *
 * @property text the characters as displayed. Leading and trailing whitespace is removed because it
 *   draws no ink.
 * @property alignedEdge the x, in screen pixels, that the text is aligned to: its left end when
 *   [alignedRight] is false, its right end when it is true. `null` when the text is centered, since
 *   its ends then depend on its width.
 * @property alignedRight whether [alignedEdge] is the right end of the text.
 * @property lineTop the top of the first line, in screen pixels: the first baseline minus the
 *   font's ascent. Unlike the top of a `TextView` line, it includes no font padding or line
 *   spacing, so it only depends on where the glyphs are drawn and on the font.
 * @property firstBaseline the baseline of the first line, in screen pixels, or `null` when the text
 *   size is not known.
 * @property firstBaselinePrecisionPx how far [firstBaseline] may be from the drawn baseline, in
 *   screen pixels: 0 when capture computed it from public values, more when capture measured it
 *   from the drawn pixels. The diff accepts a difference in the first baseline of up to the
 *   position tolerance plus this precision and that of the other side.
 * @property fontSize the size of the font, in screen pixels like [TextStyle.fontSize], or `null`
 *   when it is not known.
 * @property fontSizePrecisionPx how far [fontSize] may be from the drawn size, in screen pixels: as
 *   for [firstBaselinePrecisionPx], the diff adds it to the font size tolerance.
 * @property unobservable the dimensions among [TextDimension.FIRST_BASELINE] and
 *   [TextDimension.FONT_SIZE] that capture does not observe for this text by design, for example
 *   the size of a label that no public value reveals and that capture does not measure. Each has no
 *   value. A `null` [firstBaseline] or [fontSize] that is not declared here is one that capture
 *   tried to observe and could not. The diff tells the two apart (docs/diff.md, "Verdicts"). The
 *   dimensions this kind does not have at all (line count, last baseline, style other than the font
 *   size, and the end the text is not aligned to) are not declared: the kind already lacks them.
 */
data class TextContentAspect(
  override val nodeId: NodeId,
  override val bounds: PxRect,
  @ReportOnly override val provenance: String,
  val text: String,
  val alignedEdge: Float?,
  val alignedRight: Boolean,
  val lineTop: Float,
  val firstBaseline: Float?,
  val firstBaselinePrecisionPx: Float = 0f,
  val fontSize: Float? = null,
  val fontSizePrecisionPx: Float = 0f,
  val unobservable: Set<TextDimension> = emptySet(),
) : Aspect {
  init {
    for (dimension in unobservable) {
      val value: Float? =
        when (dimension) {
          TextDimension.FIRST_BASELINE -> firstBaseline
          TextDimension.FONT_SIZE -> fontSize
          else -> throw IllegalArgumentException("$dimension cannot be declared unobservable here")
        }
      require(value == null) { "The unobservable $dimension has a value: $value" }
    }
  }

  override fun moved(dx: Float, dy: Float): TextContentAspect =
    copy(
      bounds = bounds.moved(dx, dy),
      alignedEdge = alignedEdge?.plus(dx),
      lineTop = lineTop + dy,
      firstBaseline = firstBaseline?.plus(dy),
    )
}
