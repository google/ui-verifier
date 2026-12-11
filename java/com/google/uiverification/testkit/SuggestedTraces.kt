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

package com.google.uiverification.testkit

import com.google.uiverification.aspect.Anchor
import com.google.uiverification.aspect.DragOrigin
import com.google.uiverification.aspect.DragSpec
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import java.util.Locale

/**
 * Writes traces as Kotlin source that a seam's `traces()` can hold verbatim
 * ([VerifierCapture.COVERAGE_EXPLORE_PROPERTY]): the traces the depth coverage policy still needs,
 * frozen into a seam whose traces are all hand-written.
 */
object SuggestedTraces {
  const val FILE = "suggested_traces.kt"

  /** The prefix of the suggested traces of the depth targets (depth<=3, depth<=4). */
  const val DEPTH_PREFIX = "cov_"

  /** The prefix of the suggested traces of the edge top-up. */
  const val EDGE_PREFIX = "cov_edge_"

  /** Kotlin string literal of [s]. */
  fun literal(s: String): String {
    val b = StringBuilder("\"")
    for (c in s) {
      when (c) {
        '\\' -> b.append("\\\\")
        '"' -> b.append("\\\"")
        '$' -> b.append("\\$")
        '\n' -> b.append("\\n")
        '\r' -> b.append("\\r")
        '\t' -> b.append("\\t")
        else ->
          if (c.code < 0x20) b.append("\\u").append("%04x".format(Locale.ROOT, c.code))
          else b.append(c)
      }
    }
    return b.append('"').toString()
  }

  private fun float(f: Float): String = "${f}f"

  /** Kotlin expression of [t]. */
  fun target(t: UiTarget): String {
    val args = mutableListOf<String>()
    t.text?.let { args.add("text = ${literal(it)}") }
    t.contentDescription?.let { args.add("contentDescription = ${literal(it)}") }
    t.hint?.let { args.add("hint = ${literal(it)}") }
    t.imageFingerprint?.let { args.add("imageFingerprint = ImageFingerprint(${literal(it.hex)})") }
    t.hasImage?.let { args.add("hasImage = $it") }
    t.checkable?.let { args.add("checkable = $it") }
    t.editable?.let { args.add("editable = $it") }
    t.scrollable?.let { args.add("scrollable = $it") }
    t.index?.let { args.add("index = $it") }
    t.within?.let { args.add("within = ${target(it)}") }
    t.link?.let { args.add("link = ${literal(it)}") }
    return "UiTarget(${args.joinToString(", ")})"
  }

  /** Kotlin expression of [a]. */
  fun action(a: UiAction): String =
    when (a) {
      is UiAction.Click -> {
        val args = mutableListOf(target(a.target))
        if (a.anchor != Anchor.CENTER) args.add("Anchor.${a.anchor.name}")
        a.fx?.let { args.add("fx = ${float(it)}") }
        "UiAction.Click(${args.joinToString(", ")})"
      }
      is UiAction.LongClick -> {
        val fx = a.fx
        if (fx == null) "UiAction.LongClick(${target(a.target)})"
        else "UiAction.LongClick(${target(a.target)}, fx = ${float(fx)})"
      }
      is UiAction.Toggle -> "UiAction.Toggle(${target(a.target)})"
      is UiAction.SetText -> "UiAction.SetText(${target(a.target)}, ${literal(a.text)})"
      is UiAction.PerformImeAction -> "UiAction.PerformImeAction(${target(a.target)})"
      is UiAction.Swipe -> {
        val origin = if (a.origin == DragOrigin.TARGET) "" else ", DragOrigin.${a.origin.name}"
        "UiAction.Swipe(${target(a.target)}, SwipeDirection.${a.direction.name}$origin)"
      }
      is UiAction.Drag -> "UiAction.Drag(${target(a.target)}, ${drag(a.drag)})"
      UiAction.PressBack -> "UiAction.PressBack"
      is UiAction.Interrupt -> "UiAction.Interrupt(${a.afterMs}L, ${action(a.action)})"
    }

  private fun drag(d: DragSpec): String {
    val args = mutableListOf<String>()
    if (d.dxDp != 0f) args.add("dxDp = ${float(d.dxDp)}")
    if (d.dyDp != 0f) args.add("dyDp = ${float(d.dyDp)}")
    if (d.from != Anchor.CENTER) args.add("from = Anchor.${d.from.name}")
    if (d.origin != DragOrigin.TARGET) args.add("origin = DragOrigin.${d.origin.name}")
    d.fx?.let { args.add("fx = ${float(it)}") }
    d.dyRows?.let { args.add("dyRows = ${float(it)}") }
    return "DragSpec(${args.joinToString(", ")})"
  }

  /**
   * The names of [count] new traces with [prefix], numbered after the highest number that
   * [existing] already uses with it (so that a seam that holds earlier suggestions gets new names).
   */
  fun names(
    prefix: String,
    count: Int,
    existing: Collection<String>,
    exclude: String? = null,
  ): List<String> {
    var next = 0
    for (n in existing) {
      if (!n.startsWith(prefix)) continue
      if (exclude != null && n.startsWith(exclude)) continue
      val k = n.removePrefix(prefix).toIntOrNull() ?: continue
      if (k + 1 > next) next = k + 1
    }
    return List(count) { prefix + String.format(Locale.ROOT, "%02d", next + it) }
  }

  /**
   * The Kotlin source of [traces], one `UiTrace` per element of a list, with [comments] per trace
   * name (what it covers) and a header with [summary] lines. A trace limited on some profiles has
   * its `stepsOn` ([UiTrace.stepsOn]), in the order of the profiles.
   */
  /** [text] on one line, so that a line break in an app text cannot end the comment. */
  private fun commentText(text: String): String = text.replace(LINE_BREAK, " ")

  private val LINE_BREAK = Regex("[\\r\\n\\u2028\\u2029]+")

  fun kotlin(traces: List<UiTrace>, comments: Map<String, String>, summary: List<String>): String =
    buildString {
      append(
        "// Suggested traces of the depth coverage policy (docs/trace_synthesis.md, " +
          "\"Depth coverage\n"
      )
      append(
        "// policy\"), from the exploration of the legacy app. Paste the elements into the seam's\n"
      )
      append(
        "// traces() unchanged (names included), then capture again: the coverage report counts\n"
      )
      append("// each step by the abstract state it acts on and its action class.\n")
      for (line in summary) appendLine("// ${commentText(line)}")
      append("//\n")
      append(
        "// Imports: com.google.uiverification.aspect.{Anchor, DragOrigin, DragSpec, " +
          "ImageFingerprint,\n"
      )
      append(
        "// SwipeDirection, UiAction, UiTarget} and com.google.uiverification.testkit.UiTrace.\n"
      )
      append("val SUGGESTED_TRACES: List<UiTrace> =\n")
      append("  listOf(\n")
      for (t in traces) {
        comments[t.name]?.let { appendLine("    // ${commentText(it)}") }
        append("    UiTrace(\n")
        append("      ").append(literal(t.name)).append(",\n")
        append("      listOf(\n")
        for (a in t.actions) append("        ").append(action(a)).append(",\n")
        append("      ),\n")
        if (t.stepsOn.isNotEmpty()) {
          // The steps that run on the profiles where the later ones do not (UiTrace.stepsOn).
          val entries = t.stepsOn.entries.joinToString(", ") { "${literal(it.key)} to ${it.value}" }
          appendLine("      stepsOn = mapOf($entries),")
        }
        append("    ),\n")
      }
      append("  )\n")
    }
}
