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

import android.graphics.Typeface
import android.os.Build
import android.text.Spanned
import android.text.TextPaint
import android.text.style.CharacterStyle
import android.widget.TextView
import com.google.uiverification.aspect.Argb
import com.google.uiverification.aspect.TextStyle
import com.google.uiverification.aspect.TextStyleRun

/**
 * Reads the style a [TextView] draws its text or its hint with.
 *
 * [TextView.onDraw] draws its layout with [TextView.getPaint], after setting the paint's color to
 * [TextView.getCurrentTextColor], or to [TextView.getCurrentHintTextColor] when it draws its hint.
 * The style is therefore read from the paint and that color, and each property is dropped (`null`)
 * when something else changes how the glyphs are drawn. docs/text_capture.md, "Text style", gives
 * the reasons, and `ViewTextStyleTest` and `ViewHintCaptureTest` check each rule against the pixels
 * drawn.
 */
internal object ViewTextStyleCapture {

  /**
   * Returns the style [textView] draws [text] with, in [color] and at [fontSize] window pixels, or
   * `null` if spans draw parts of the text in a different style.
   */
  fun style(textView: TextView, text: CharSequence, color: Int, fontSize: Float): TextStyle? {
    if (hasCharacterStyleSpans(text)) return null
    val paint = textView.paint
    val varied = hasFontVariations(paint)
    return TextStyle(
      color = color(paint, color),
      fontSize = fontSize,
      fontWeight = if (varied) null else fontWeight(paint),
      italic = if (varied) null else italic(paint),
    )
  }

  /** The style of a text: one [style] for all of it, or [runs] of at least two styles. */
  class StyleAndRuns(val style: TextStyle?, val runs: List<TextStyleRun>)

  /**
   * Returns the style [textView] draws [text] with, in [color] and at [fontSize] window pixels, as
   * [style] does, and for a text whose spans draw parts of it in different styles, the style of
   * each run instead ([TextStyleRun.normalize]).
   *
   * The style of a run is read as [TextView.onDraw] draws it: from a copy of the paint in [color],
   * after every span that covers the run has updated it ([CharacterStyle.updateDrawState]), in the
   * order the text gives the spans. Every span that changes how glyphs are drawn does so there,
   * whatever its class: color, absolute and relative size, style, typeface, text appearance, and
   * links. Each property is then read, or dropped, by the same rules as the style of a whole text.
   * Spans that draw all the text in one style give that style and no runs.
   */
  fun styleAndRuns(
    textView: TextView,
    text: CharSequence,
    color: Int,
    fontSize: Float,
  ): StyleAndRuns {
    val base = style(textView, text, color, fontSize)
    if (base != null || text !is Spanned) return StyleAndRuns(base, emptyList())
    val spans = text.getSpans(0, text.length, CharacterStyle::class.java)
    val boundaries = sortedSetOf(0, text.length)
    for (span in spans) {
      boundaries += text.getSpanStart(span).coerceIn(0, text.length)
      boundaries += text.getSpanEnd(span).coerceIn(0, text.length)
    }
    // The paint's size scaled as the text is drawn in the window.
    val scale = if (textView.textSize > 0f) fontSize / textView.textSize else 1f
    val segments = ArrayList<TextStyleRun>()
    var start = -1
    for (end in boundaries) {
      if (start >= 0 && end > start) {
        // TextPaint.set also copies the link color that links draw with.
        val paint = TextPaint()
        paint.set(textView.paint)
        paint.color = color
        for (span in spans) {
          if (text.getSpanStart(span) <= start && text.getSpanEnd(span) >= end) {
            span.updateDrawState(paint)
          }
        }
        segments += TextStyleRun(start, end, paintStyle(paint, paint.textSize * scale))
      }
      start = end
    }
    val runs = TextStyleRun.normalize(text, segments)
    return if (runs.size == 1) StyleAndRuns(runs.single().style, emptyList())
    else StyleAndRuns(null, runs)
  }

  /** The style [paint] draws with, in its own color, at [fontSize] window pixels. */
  private fun paintStyle(paint: TextPaint, fontSize: Float): TextStyle {
    val varied = hasFontVariations(paint)
    return TextStyle(
      color = color(paint, paint.color),
      fontSize = fontSize,
      fontWeight = if (varied) null else fontWeight(paint),
      italic = if (varied) null else italic(paint),
    )
  }

  /**
   * Whether a span changes how part of [text] is drawn. Every span that changes the paint extends
   * [CharacterStyle]: color, size, typeface, style, underline, and links.
   */
  private fun hasCharacterStyleSpans(text: CharSequence): Boolean =
    text is Spanned && text.getSpans(0, text.length, CharacterStyle::class.java).isNotEmpty()

  /**
   * [color], unless the paint draws something other than that color: a shader (for example a
   * gradient), a color filter, or a transfer mode that blends the glyphs with what is below them.
   */
  private fun color(paint: TextPaint, color: Int): Argb? {
    if (paint.shader != null || paint.colorFilter != null || paint.xfermode != null) return null
    return Argb(color)
  }

  /**
   * The typeface's weight, or at least [BOLD_WEIGHT] when the paint emboldens the glyphs itself
   * ([TextPaint.isFakeBoldText]).
   *
   * It is dropped below API 28, which has no [Typeface.getWeight]: only [Typeface.isBold] is known
   * there, and a typeface that is not bold can be of any weight below bold, for example
   * `sans-serif-medium`.
   *
   * Spans such as Markdown headings and strong emphasis (e.g. Markwon's `HeadingSpan` and
   * `StrongEmphasisSpan`) and Android's bold fallback for typefaces without a bold face request
   * bold via `paint.isFakeBoldText = true` while leaving the typeface weight at 400. Compose has no
   * fake-bold flag and expresses bold via `FontWeight.Bold` (700), so reporting at least
   * [BOLD_WEIGHT] lets equivalent View and Compose text match and catches regressions where bold is
   * dropped.
   */
  private fun fontWeight(paint: TextPaint): Int? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
    val weight = typeface(paint).weight
    return if (paint.isFakeBoldText) maxOf(weight, BOLD_WEIGHT) else weight
  }

  /**
   * Whether the typeface is italic. It is dropped when the paint slants the glyphs itself
   * ([TextPaint.getTextSkewX]), because the slant is synthetic rather than a typeface property.
   */
  private fun italic(paint: TextPaint): Boolean? {
    if (paint.textSkewX != 0f) return null
    return typeface(paint).isItalic
  }

  /**
   * Whether the paint sets font variation axes (API 26 and later), which can change the weight and
   * the slant of a variable font independently of the typeface.
   */
  private fun hasFontVariations(paint: TextPaint): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !paint.fontVariationSettings.isNullOrBlank()

  /** A paint without a typeface draws with the default one. */
  private fun typeface(paint: TextPaint): Typeface = paint.typeface ?: Typeface.DEFAULT

  private const val BOLD_WEIGHT = 700
}
