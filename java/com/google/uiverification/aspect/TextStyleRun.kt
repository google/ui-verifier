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
 * A run of characters of a [TextAspect] drawn in one [style], for a text whose spans draw parts of
 * it in another style (a bold word, a colored link).
 *
 * The runs are the effective style of each character, whatever spans give it: a View
 * `StyleSpan(BOLD)` and a `ForegroundColorSpan` over the same word, and a Compose
 * `SpanStyle(fontWeight, color)`, give one run. Both captures build them the same way
 * ([normalize]), so the diff compares what is drawn, not how the spans are written.
 *
 * @property start the offset of the first character of the run, counted from the first character of
 *   the text that is not whitespace (inclusive).
 * @property end the offset after the last character of the run (exclusive).
 * @property style the style the run's characters are drawn with, with the same rules for dropped
 *   properties as the style of a whole text.
 */
data class TextStyleRun(val start: Int, val end: Int, val style: TextStyle) {

  companion object {
    /**
     * Returns the runs of [source] given the style of each of its [segments], which must cover `[0,
     * source.length)` in order:
     * - Leading and trailing whitespace is dropped, as for the text of a [TextAspect], and offsets
     *   count from the first character that is not whitespace.
     * - A whitespace character draws no ink, so it takes the style of the character before it;
     *   where a span ends before or after a space does not matter.
     * - Adjacent runs in the same style are merged.
     *
     * The result has one run when the whole text is drawn in one style, and none when it is all
     * whitespace.
     */
    fun normalize(source: CharSequence, segments: List<TextStyleRun>): List<TextStyleRun> {
      var first = 0
      while (first < source.length && source[first].isWhitespace()) first++
      var last = source.length
      while (last > first && source[last - 1].isWhitespace()) last--
      if (first >= last) return emptyList()
      val styles = arrayOfNulls<TextStyle>(source.length)
      for (segment in segments) {
        for (i in maxOf(segment.start, 0) until minOf(segment.end, source.length)) {
          styles[i] = segment.style
        }
      }
      val runs = ArrayList<TextStyleRun>()
      var runStart = first
      var runStyle: TextStyle = requireNotNull(styles[first]) { "No segment covers $first" }
      for (i in first + 1 until last) {
        if (source[i].isWhitespace()) continue
        val style = requireNotNull(styles[i]) { "No segment covers $i" }
        if (style == runStyle) continue
        runs += TextStyleRun(runStart - first, i - first, runStyle)
        runStart = i
        runStyle = style
      }
      runs += TextStyleRun(runStart - first, last - first, runStyle)
      return runs
    }
  }
}
