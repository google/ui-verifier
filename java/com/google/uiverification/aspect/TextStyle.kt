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
 * How a run of text is drawn.
 *
 * A property is `null` when the capture cannot observe it reliably. The diff then does not compare
 * it, instead of comparing a guess (overview.md R2). docs/text_capture.md, "Text style", lists when
 * each property is dropped.
 *
 * @property color the color the glyphs are drawn with, including its alpha. It does not include the
 *   alpha of the node or of its ancestors, which fades everything they draw and is not a property
 *   of the text.
 * @property fontSize the size of the font as drawn, in screen pixels: after font scaling and after
 *   any scale of the node or its ancestors. It is the em height, the height the font is designed
 *   in. It is the text size both toolkits give the paint that draws the glyphs (`Paint.textSize`),
 *   so equivalent View and Compose text compares equal in pixels, without a conversion that could
 *   round differently; like positions, it is comparable between captures at the same density.
 * @property fontWeight the weight the text asks the font system for, from 1 to 1000: 400 is normal
 *   and 700 is bold. When the font family has no font of that weight, the font system draws the
 *   nearest one, emboldened if needed, the same way for Views and Compose.
 * @property italic whether the text asks the font system for italic glyphs. As for [fontWeight],
 *   the font system slants upright glyphs when the family has no italic font.
 */
data class TextStyle(
  val color: Argb?,
  val fontSize: Float,
  val fontWeight: Int?,
  val italic: Boolean?,
)
