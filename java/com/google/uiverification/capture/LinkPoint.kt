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

package com.google.uiverification.capture

import android.graphics.Path
import android.graphics.RectF
import android.text.Spanned
import android.text.style.ClickableSpan
import android.widget.TextView
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import com.google.uiverification.capture.compose.ComposeTextCapture
import com.google.uiverification.capture.compose.LayoutNodeBridge

/**
 * Where the characters of a [LinkRange] are drawn, and whether they are a link.
 *
 * @property x the touch point in screen pixels: the middle of the link's characters on their first
 *   line.
 * @property y the touch point in screen pixels: the middle of that line.
 * @property isLink whether one `ClickableSpan` (View) or `LinkAnnotation` (Compose) covers all the
 *   link's characters.
 */
internal class LinkPoint(val x: Float, val y: Float, val isLink: Boolean)

/**
 * Finds the touch point of the link of a resolved target (docs/touch_dispatch.md, "Links inside a
 * text"). The link's offsets are in the trimmed drawn text ([LinkRange.text]); they are mapped to
 * the drawn layout by finding that text in it.
 * - **View**: the `TextView`'s `Layout`: the selection path of the link's characters on its first
 *   line, plus the total padding and minus the scroll, as `LinkMovementMethod` hit-tests a touch.
 * - **Compose**: the drawn `TextLayoutResult` of the node (as [ComposeTextCapture] captures it):
 *   `getPathForRange` of the characters on their first line, at the node's position in the window.
 */
internal object LinkPoints {

  /**
   * Returns the link point of [resolved], or `null` when it has no link, the characters are not in
   * the drawn text, or their point is not inside the target's visible bounds.
   */
  fun of(resolved: ResolvedTarget): LinkPoint? {
    val range = resolved.link ?: return null
    val inWindow =
      when (val node = resolved.node) {
        is ScreenCapture.Node.OfView ->
          ofView(node.viewNode.view as? TextView ?: return null, range)
        is ScreenCapture.Node.OfCompose -> ofCompose(node.composeNode.layoutInfo, range)
      } ?: return null
    val x = inWindow.x + resolved.windowOffsetX
    val y = inWindow.y + resolved.windowOffsetY
    val bounds = resolved.bounds
    if (x < bounds.left || x >= bounds.right || y < bounds.top || y >= bounds.bottom) return null
    return LinkPoint(x, y, inWindow.isLink)
  }

  private fun ofView(view: TextView, range: LinkRange): LinkPoint? {
    val layout = view.layout ?: return null
    val drawn = layout.text
    val base = drawn.toString().indexOf(range.text)
    if (base < 0) return null
    val start = base + range.start
    val end = base + range.end
    val line = layout.getLineForOffset(start)
    val path = Path()
    layout.getSelectionPath(start, minOf(end, layout.getLineEnd(line)), path)
    val rect = RectF()
    path.computeBounds(rect, true)
    if (rect.width() <= 0f) return null
    val location = IntArray(2)
    view.getLocationInWindow(location)
    val lineMiddle = (layout.getLineTop(line) + layout.getLineBottom(line)) / 2f
    val x = location[0] + view.totalPaddingLeft - view.scrollX + rect.centerX()
    val y = location[1] + view.totalPaddingTop - view.scrollY + lineMiddle
    val sameText = view.text.toString() == drawn.toString()
    val isLink =
      coveredBySpan(drawn, start, end) || (sameText && coveredBySpan(view.text, start, end))
    return LinkPoint(x, y, isLink)
  }

  private fun ofCompose(node: LayoutInfo, range: LinkRange): LinkPoint? {
    val layout = ComposeTextCapture.drawnTextLayout(node) ?: return null
    val text = layout.layoutInput.text
    val base = text.text.indexOf(range.text)
    if (base < 0) return null
    val start = base + range.start
    val end = base + range.end
    val line = layout.getLineForOffset(start)
    val rect = layout.getPathForRange(start, minOf(end, layout.getLineEnd(line))).getBounds()
    if (rect.width <= 0f) return null
    val position = node.coordinates.positionInWindow()
    val lineMiddle = (layout.getLineTop(line) + layout.getLineBottom(line)) / 2f
    var isLink = coveredByLink(text, start, end)
    if (!isLink) {
      val config = LayoutNodeBridge.semanticsConfiguration(node)
      for (semanticsText in config?.getOrNull(SemanticsProperties.Text).orEmpty()) {
        if (semanticsText.text == text.text && coveredByLink(semanticsText, start, end)) {
          isLink = true
          break
        }
      }
    }
    return LinkPoint(position.x + rect.center.x, position.y + lineMiddle, isLink)
  }

  private fun coveredBySpan(text: CharSequence?, start: Int, end: Int): Boolean {
    val spanned = text as? Spanned ?: return false
    if (end > spanned.length) return false
    for (span in spanned.getSpans(start, end, ClickableSpan::class.java)) {
      if (spanned.getSpanStart(span) <= start && spanned.getSpanEnd(span) >= end) return true
    }
    return false
  }

  private fun coveredByLink(text: AnnotatedString, start: Int, end: Int): Boolean {
    if (end > text.length) return false
    for (link in text.getLinkAnnotations(start, end)) {
      if (link.start <= start && link.end >= end) return true
    }
    return false
  }
}
