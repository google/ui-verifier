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

package com.google.uiverification.diff

import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.aspect.DragSpec
import com.google.uiverification.aspect.ProfileCaptures
import com.google.uiverification.aspect.StepCapture
import com.google.uiverification.aspect.TraceCapture
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The screenshots of two captures side by side, as an HTML page for developers
 * (docs/screenshots.md).
 *
 * **Tree.** The traces of a profile share their first steps: `swipe item1, long click item2` and
 * `swipe item1, click item2` both start with `swipe item1`. The page shows each distinct prefix of
 * actions once, as a tree: the root is the screen before any action, each node is the screen after
 * one more action, and an arrow leads from a node to each action that follows it in some trace.
 * Every node shows the legacy screenshot on the left and the migrated one on the right, the
 * verdicts of its step (behavior, component, style), the checks that did not match, and the full
 * diff of its settled screens on demand. A node is the step of the first trace (in suite order)
 * that reaches it; the other traces that pass through it ran the same actions on the same screen.
 *
 * **What decides.** Nothing on the page: the verdicts are those of the diff ([EquivalenceReport]),
 * which reads no screenshot. A node without a screenshot on one side says why: screenshots were not
 * taken, or the step did not settle or did not run. A profile without traces shows the screen as it
 * opens (`screen.json`), which has no screenshot, with the verdicts and the diff of that screen.
 *
 * The images are linked by their path relative to the page ([src]), so the page and the two capture
 * directories can be moved together.
 */
object ScreenshotReport {

  /** How [html] displays the capture directory paths in the page header. */
  enum class PathDisplay(val cliName: String) {
    /** Shows the full paths of both capture directories as passed in. */
    ABSOLUTE("absolute"),
    /** Shows both capture directories relative to the HTML page's parent directory. */
    RELATIVE("relative"),
    /** Omits capture directory paths from the HTML header (useful for external sharing). */
    HIDE("hide");

    companion object {
      fun parse(value: String): PathDisplay? {
        val normalized = value.trim().lowercase()
        for (mode in entries) {
          if (mode.cliName == normalized) return mode
        }
        return null
      }
    }
  }

  /**
   * Returns the page for [report], the diff of [legacy] (read from [legacyDir]) and [migrated]
   * (read from [migratedDir]), to be written to [page]. [labels] name the two sides on the page:
   * `legacy` and `migrated` for a migration, for example `before` and `after` for a regression.
   * [pathDisplay] controls whether the capture directory paths appear as relative paths (default),
   * full paths, or are hidden in the page header.
   */
  fun html(
    report: EquivalenceReport,
    legacy: Map<DisplayProfile, ProfileCaptures>,
    migrated: Map<DisplayProfile, ProfileCaptures>,
    legacyDir: File,
    migratedDir: File,
    page: File,
    labels: Pair<String, String> = Pair("legacy", "migrated"),
    pathDisplay: PathDisplay = PathDisplay.RELATIVE,
  ): String = buildString {
    val (left, right) = Pair(escape(labels.first), escape(labels.second))
    val base = page.absoluteFile.parentFile ?: File(".").absoluteFile
    append(HEAD.replace(TITLE, "UI verification: $left vs $right"))
    append("<header><h1>UI verification: $left vs $right")
    append("</h1>\n")
    append("<div class=\"meta\">")
    verdictBadge("developer verdict", report.verdict)
    verdictBadge("behavior", report.verdict(Category.BEHAVIOR))
    verdictBadge("component", report.verdict(Category.COMPONENT))
    verdictBadge("style (does not decide)", report.styleVerdict)
    append("<span class=\"badge ${report.gateVerdict.name}\">migration gate: ")
    append("${escape(ReportText.gateVerdict(report.gateVerdict))}</span>")
    append("</div>\n")
    when (pathDisplay) {
      PathDisplay.ABSOLUTE -> {
        append("<div class=\"meta muted\">$left: ${escape(legacyDir.path)}")
        append(" &nbsp; $right: ${escape(migratedDir.path)}")
        append("</div>\n")
      }
      PathDisplay.RELATIVE -> {
        append("<div class=\"meta muted\">$left: ${escape(relative(base, legacyDir))}")
        append(" &nbsp; $right: ${escape(relative(base, migratedDir))}")
        append("</div>\n")
      }
      PathDisplay.HIDE -> Unit
    }
    append("<nav>")
    for (profile in legacy.keys) {
      append("<a href=\"#${anchor(profile.name)}\">${escape(profile.name)}")
      append("</a>")
    }
    append("</nav></header>\n")
    val migratedByKey = LinkedHashMap<DisplayProfile, ProfileCaptures>()
    for ((profile, captures) in migrated) {
      migratedByKey[profile.displayKey()] = captures
    }
    val screenReportsByKey = LinkedHashMap<DisplayProfile, DiffReport>()
    for ((profile, screenReport) in report.screens.reports) {
      screenReportsByKey[profile.displayKey()] = screenReport
    }
    val traceReportsByKey = LinkedHashMap<DisplayProfile, TraceSuiteReport>()
    for ((profile, traceReport) in report.traces) {
      traceReportsByKey[profile.displayKey()] = traceReport
    }
    for ((profile, l) in legacy) {
      val key = profile.displayKey()
      val m = migratedByKey[key]
      appendLine("<section id=\"${anchor(profile.name)}\">")
      appendLine("<h2>${escape(profile.name)}</h2>")
      if (m == null) {
        append("<p class=\"muted\">Not captured on the migrated side; nothing compared.</p>\n")
        append("</section>\n")
        continue
      }
      if (l.traces.isEmpty()) {
        append("<p class=\"muted\">No traces.</p>\n<ul class=\"tree\">\n")
        screenNode(screenReportsByKey[key], Pair(left, right))
        append("</ul>\n</section>\n")
        continue
      }
      val suite = traceReportsByKey[key]
      val tree = tree(l.traces)
      val motion =
        if (report.config.frames == DiffConfig.Mode.OFF) emptyList()
        else FrameDiff.diff(l.traces, m.traces, report.config)
      val sides =
        Sides(
          legacyTraces = l.traces.associateBy { it.name },
          migratedTraces = m.traces.associateBy { it.name },
          reports = suite?.reports.orEmpty().associateBy { it.name },
          legacyProfileDir = File(legacyDir, profile.name),
          migratedProfileDir = File(migratedDir, profile.name),
          base = base,
          motion = motion.groupBy { Pair(it.trace, it.step) },
          labels = Pair(left, right),
          framesDecide = report.config.frames == DiffConfig.Mode.STRICT,
        )
      if (l.pruned.isNotEmpty()) {
        append("<p class=\"muted\">Not run (a prefix of another trace): ")
        appendLine("${escape(l.pruned.joinToString(", "))}</p>")
      }
      append("<ul class=\"tree\">\n")
      node(tree, sides)
      append("</ul>\n</section>\n")
    }
    append("</body></html>\n")
  }

  /**
   * One distinct prefix of actions: the screen after [action] (the screen before any action for the
   * root, whose [action] is `null`), first reached by step [step] of trace [trace].
   *
   * @property ends the traces whose last step is this node.
   */
  internal class Node(val action: UiAction?, val trace: String?, val step: Int?) {
    val children = LinkedHashMap<UiAction, Node>()
    val ends = ArrayList<String>()
  }

  /** The prefix tree of [traces], in suite order. */
  internal fun tree(traces: List<TraceCapture>): Node {
    val root = Node(null, traces.firstOrNull()?.name, null)
    for (trace in traces) {
      var node = root
      for ((index, step) in trace.steps.withIndex()) {
        node = node.children.getOrPut(step.action) { Node(step.action, trace.name, index) }
      }
      node.ends.add(trace.name)
    }
    return root
  }

  private class Sides(
    val legacyTraces: Map<String, TraceCapture>,
    val migratedTraces: Map<String, TraceCapture>,
    val reports: Map<String, TraceDiffReport>,
    val legacyProfileDir: File,
    val migratedProfileDir: File,
    val base: File,
    val motion: Map<Pair<String, Int>, List<StepFrames>> = emptyMap(),
    val labels: Pair<String, String> = Pair("legacy", "migrated"),
    val framesDecide: Boolean = false,
  )

  private fun StringBuilder.node(node: Node, sides: Sides) {
    val trace = node.trace
    val legacyTrace = trace?.let { sides.legacyTraces[it] }
    val migratedTrace = trace?.let { sides.migratedTraces[it] }
    val report = trace?.let { sides.reports[it] }
    val index = node.step
    val legacyStep = index?.let { legacyTrace?.steps?.getOrNull(it) }
    val migratedStep = index?.let { migratedTrace?.steps?.getOrNull(it) }
    val stepReport = index?.let { i -> report?.steps?.firstOrNull { it.index == i } }

    append("<li><div class=\"node\">\n<div class=\"node-head\">")
    append("<span class=\"action\">")
    append("${escape(node.action?.let(::label) ?: "Initial screen")}</span>")
    when {
      index == null -> {
        val initial = report?.initialReport
        if (initial != null) {
          verdictBadge("behavior", initial.verdict(Category.BEHAVIOR))
          verdictBadge("component", initial.verdict(Category.COMPONENT))
          verdictBadge("style", initial.verdict(Category.STYLE))
        }
      }
      stepReport != null -> {
        verdictBadge("behavior", stepReport.verdict(Category.BEHAVIOR))
        verdictBadge("component", stepReport.verdict(Category.COMPONENT))
        verdictBadge("style", stepReport.verdict(Category.STYLE))
      }
      else -> {
        append("<span class=\"badge UNVERIFIED\">not compared</span>")
      }
    }
    if (node.ends.isNotEmpty()) {
      append("<span class=\"ends\">end of ${escape(node.ends.joinToString(", "))}")
      append("</span>")
    }
    append("</div>\n<div class=\"shots\">")
    shot(
      sides.labels.first,
      if (index == null) legacyTrace?.initialScreenshot else legacyStep?.screenshot,
      sides.legacyProfileDir,
      sides.base,
      missing(legacyTrace, legacyStep, index),
    )
    shot(
      sides.labels.second,
      if (index == null) migratedTrace?.initialScreenshot else migratedStep?.screenshot,
      sides.migratedProfileDir,
      sides.base,
      missing(migratedTrace, migratedStep, index),
    )
    append("</div>\n")
    val phases = if (trace != null) sides.motion[Pair(trace, index ?: FrameDiff.OPENING)] else null
    for (frames in phases.orEmpty()) filmstrip(frames, sides)
    // What else the step did, besides the screen: intents, navigation, app state. Both sides'
    // facts are compared by the diff; the legacy ones are listed here.
    val effects =
      if (index == null) legacyTrace?.initialSideEffects.orEmpty()
      else legacyStep?.sideEffects.orEmpty()
    val probes =
      if (index == null) legacyTrace?.initialStateProbes.orEmpty()
      else legacyStep?.stateProbes.orEmpty()
    if (effects.isNotEmpty() || probes.isNotEmpty()) {
      append("<ul class=\"facts\">")
      for (fact in effects) {
        append("<li><span class=\"kind\">${escape(fact.kind)}</span> ")
        append("${escape(fact.value)}</li>")
      }
      for (fact in probes) {
        append("<li><span class=\"kind\">state: ${escape(fact.kind)}</span> ")
        append("${escape(fact.value)}</li>")
      }
      append("</ul>\n")
    }
    val checks =
      if (index == null) report?.initialChecks.orEmpty() else stepReport?.checks.orEmpty()
    val unmatched = checks.filter { it.verdict != Verdict.MATCHED }
    if (unmatched.isNotEmpty()) {
      append("<ul class=\"checks\">")
      for (check in unmatched) {
        append("<li><span class=\"badge ${check.verdict.name}\">")
        append("${check.verdict.name}</span> ${escape(describe(check))}")
        append("</li>")
      }
      append("</ul>\n")
    }
    val diff = if (index == null) report?.initialReport else stepReport?.settledReport
    if (diff != null) {
      append("<details><summary>diff of the settled screens</summary><pre>")
      appendLine("${escape(ReportText.summary(diff))}</pre></details>")
    }
    if (trace != null && index != null) {
      append("<div class=\"muted small\">trace ${escape(trace)}, step ")
      appendLine("$index</div>")
    }
    append("</div>\n")
    if (node.children.isNotEmpty()) {
      append("<ul class=\"children\">\n")
      for (child in node.children.values) node(child, sides)
      append("</ul>\n")
    }
    append("</li>\n")
  }

  /**
   * The node of a profile without traces: the screen as it opens on both sides, with the verdicts
   * and the diff of [diff], the comparison of that screen (or `not compared` without one). Only the
   * screens of traces have screenshots, so neither side shows one. [labels] name the two sides.
   */
  private fun StringBuilder.screenNode(diff: DiffReport?, labels: Pair<String, String>) {
    append("<li><div class=\"node\">\n<div class=\"node-head\">")
    append("<span class=\"action\">Screen as it opens</span>")
    if (diff == null) {
      append("<span class=\"badge UNVERIFIED\">not compared</span>")
    } else {
      verdictBadge("behavior", diff.verdict(Category.BEHAVIOR))
      verdictBadge("component", diff.verdict(Category.COMPONENT))
      verdictBadge("style", diff.verdict(Category.STYLE))
    }
    append("</div>\n<div class=\"shots\">")
    for (side in listOf(labels.first, labels.second)) {
      append("<figure><figcaption>$side</figcaption>")
      append("<div class=\"noshot\">no screenshot (none is taken of the screen as it opens)")
      append("</div></figure>")
    }
    append("</div>\n")
    if (diff != null) {
      append("<details open><summary>diff of the screens as they open</summary><pre>")
      appendLine("${escape(ReportText.summary(diff))}</pre></details>")
    }
    append("</div>\n</li>\n")
  }

  /**
   * The frames that both sides sampled while the step moved, one column per frame by its clock
   * offset, legacy above migrated; a frame that differs is outlined, and the differences of the
   * first one are listed (docs/regression_motion.md).
   */
  private fun StringBuilder.filmstrip(step: StepFrames, sides: Sides) {
    val first = step.firstDifference
    val l = step.frames.count { it.legacy != null }
    val m = step.frames.count { it.migrated != null }
    val phase =
      when (step.phase) {
        FramePhase.OPENING -> "while the screen opened"
        FramePhase.GESTURE -> "while the finger moved"
        FramePhase.SETTLE -> "while the step moved"
      }
    append("<details class=\"motion\" open><summary>motion: $l -> $m")
    append(" frames $phase, ")
    if (first == null) {
      append("<span class=\"badge MATCHED\">same motion</span>")
    } else {
      append("<span class=\"badge UNMATCHED\">motion changed at +${first.offsetMs}")
      append(" ms</span>")
    }
    val decides = if (sides.framesDecide) "decides (frames = strict)" else REPORT_ONLY
    append(" <span class=\"muted\">($decides)</span></summary>\n<div class=\"strip\">")
    for (frame in step.frames) {
      append("<div class=\"frame${if (frame.differs) " differs" else ""}\">")
      append("<div class=\"offset\">+${frame.offsetMs} ms</div>")
      frameShot(frame.legacy?.screenshot, sides.legacyProfileDir, sides.base, frame.legacy != null)
      frameShot(
        frame.migrated?.screenshot,
        sides.migratedProfileDir,
        sides.base,
        frame.migrated != null,
      )
      append("</div>")
    }
    append("</div>\n")
    trajectoryTable(step, sides)
    val faults = FrameDiff.invariantFaults(step)
    if (faults.isNotEmpty()) {
      append("<ul class=\"checks\">")
      for (fault in faults) {
        append("<li><span class=\"badge UNVERIFIED\">fault</span> ${escape(fault)}")
        append("</li>")
      }
      append("</ul>\n")
    }
    if (first != null) {
      append("<ul class=\"checks\">")
      for (line in FrameDiff.differences(first).take(MAX_MOTION_LINES)) {
        append("<li>+${first.offsetMs} ms: ${escape(line)}</li>")
      }
      append("</ul>\n")
    }
    append("</details>\n")
  }

  /**
   * The elements that move in the frames of [step], one row pair each (left side above right side),
   * one column per frame: the element's x and y, and its opacity when read; a cell that differs
   * between the sides is marked.
   */
  private fun StringBuilder.trajectoryTable(step: StepFrames, sides: Sides) {
    val trajectories = FrameDiff.trajectories(step)
    if (trajectories.isEmpty()) return
    append("<table class=\"trajectories\"><tr><th>element</th><th></th>")
    for (frame in step.frames) append("<th>+${frame.offsetMs}</th>")
    append("</tr>")
    for (t in trajectories) {
      val rows = listOf(sides.labels.first to t.legacy, sides.labels.second to t.migrated)
      for ((rowIndex, rowAndSamples) in rows.withIndex()) {
        val (row, samples) = rowAndSamples
        append("<tr${if (t.changed) " class=\"changed\"" else ""}>")
        if (rowIndex == 0) {
          append("<td rowspan=\"2\">${escape(t.element)}</td>")
        }
        append("<td class=\"side\">$row</td>")
        for ((i, sample) in samples.withIndex()) {
          val differs = t.legacy.getOrNull(i) != t.migrated.getOrNull(i)
          append("<td${if (differs) " class=\"differs\"" else ""}>")
          append("${escape(cell(sample))}</td>")
        }
        append("</tr>")
      }
    }
    append("</table>\n")
  }

  private fun cell(sample: FrameSample?): String {
    if (sample == null) return "-"
    val opacity = sample.opacity?.let { " a" + (it * 100).roundToInt() / 100.0 }.orEmpty()
    return "${sample.left},${sample.top}$opacity"
  }

  private fun StringBuilder.frameShot(path: String?, profileDir: File, base: File, taken: Boolean) {
    if (path == null) {
      append("<div class=\"noframe\">${if (taken) "no screenshot" else "no frame"}")
      append("</div>")
      return
    }
    val src = src(base, File(profileDir, path))
    append("<a href=\"${escape(src)}\" target=\"_blank\">")
    append("<img loading=\"lazy\" src=\"${escape(src)}\"></a>")
  }

  private const val MAX_MOTION_LINES = 8

  /** Why a side has no screenshot for the node of step [index] ([step] of [trace]). */
  private fun missing(trace: TraceCapture?, step: StepCapture?, index: Int?): String =
    when {
      trace == null -> "the trace did not run on this side"
      index == null -> "no screenshot (not taken, or the screen did not settle)"
      step == null -> "the step did not run on this side"
      step.exception != null -> "the app threw: ${step.exception}"
      !step.ranAsWritten -> "the target was not found (${step.resolution})"
      step.settled == null -> step.unverifiedReason ?: "the screen did not settle"
      else -> "no screenshot (not taken)"
    }

  private fun StringBuilder.shot(
    side: String,
    path: String?,
    profileDir: File,
    base: File,
    why: String,
  ) {
    append("<figure><figcaption>$side</figcaption>")
    if (path == null) {
      append("<div class=\"noshot\">${escape(why)}</div>")
    } else {
      val src = src(base, File(profileDir, path))
      append("<a href=\"${escape(src)}\" target=\"_blank\">")
      append("<img loading=\"lazy\" src=\"${escape(src)}\" alt=\"$side")
      append("\"></a>")
    }
    append("</figure>")
  }

  private fun StringBuilder.verdictBadge(name: String, verdict: Verdict) {
    append("<span class=\"badge ${verdict.name}\">${escape(name)}")
    append(": ${verdict.name}</span>")
  }

  /** A short label for [action], for the node that it leads to. */
  internal fun label(action: UiAction): String =
    when (action) {
      is UiAction.Click -> "click ${target(action.target)}${rowPoint(action.fx)}"
      is UiAction.LongClick -> "long click ${target(action.target)}${rowPoint(action.fx)}"
      is UiAction.Toggle -> "toggle ${target(action.target)}"
      is UiAction.SetText -> "type \"${action.text}\" into ${target(action.target)}"
      is UiAction.PerformImeAction -> "IME action on ${target(action.target)}"
      is UiAction.Swipe ->
        "swipe ${action.direction.name.lowercase(Locale.ROOT)} ${target(action.target)}"
      is UiAction.Drag -> "drag ${target(action.target)} by ${offset(action.drag)}"
      is UiAction.PressBack -> "press Back"
      is UiAction.Interrupt -> "after ${action.afterMs} ms, ${label(action.action)}"
    }

  /** How far [drag] moves: by rows of the list ([DragSpec.dyRows]) or by dp. */
  private fun offset(drag: DragSpec): String {
    val rows = drag.dyRows ?: return "(${drag.dxDp}, ${drag.dyDp}) dp"
    return if (drag.dxDp == 0f) "$rows rows" else "${drag.dxDp} dp across and $rows rows"
  }

  /** Where in its row a touch at the fraction [fx] of the row's width goes, or nothing. */
  private fun rowPoint(fx: Float?): String = if (fx == null) "" else " in its row at x=$fx"

  private fun target(target: UiTarget): String {
    val parts = ArrayList<String>()
    target.text?.let { parts.add("'$it'") }
    target.contentDescription?.let { parts.add("description '$it'") }
    target.hint?.let { parts.add("hint '$it'") }
    target.link?.let { parts.add("link '$it'") }
    if (target.editable == true) parts.add("editable")
    if (target.checkable == true) parts.add("checkable")
    if (target.scrollable == true) parts.add("scrollable")
    if (target.hasImage == true || target.imageFingerprint != null) parts.add("image")
    target.index?.let { parts.add("#$it") }
    var text = if (parts.isEmpty()) "target" else parts.joinToString(" ")
    target.within?.let { text += " in ${target(it)}" }
    return text
  }

  private fun describe(check: Check): String {
    if (check.legacy == null && check.migrated == null) return check.dimension
    val legacy = check.legacy ?: "not reported"
    val migrated = check.migrated ?: "not reported"
    return "${check.dimension}: $legacy -> $migrated"
  }

  /** The path of [file] relative to the directory [base], with `/` separators. */
  internal fun relative(base: File, file: File): String {
    val from = base.absoluteFile.toPath().normalize()
    val to = file.absoluteFile.toPath().normalize()
    return from.relativize(to).toString().replace(File.separatorChar, '/')
  }

  /**
   * The URL of [file] for a page in the directory [base]: its [relative] path with every segment
   * percent-encoded and `./` before it unless it starts with `..`, so that no name reads as a URL
   * scheme, query, or fragment; or the absolute `file:` URI of [file] when it has no path relative
   * to [base] (another root or drive).
   */
  internal fun src(base: File, file: File): String {
    val path =
      try {
        relative(base, file)
      } catch (e: IllegalArgumentException) {
        return file.absoluteFile.toURI().toString()
      }
    val encoded = path.split('/').joinToString("/") { encodeSegment(it) }
    return if (encoded == ".." || encoded.startsWith("../")) encoded else "./$encoded"
  }

  /** [segment] with every byte of its UTF-8 form other than `A-Z a-z 0-9 - . _ ~` as `%XX`. */
  private fun encodeSegment(segment: String): String = buildString {
    for (byte in segment.toByteArray(StandardCharsets.UTF_8)) {
      val c = byte.toInt().toChar()
      val unreserved = c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c in "-._~"
      if (unreserved) {
        append(c)
      } else {
        append(String.format(Locale.ROOT, "%%%02X", byte.toInt() and 0xFF))
      }
    }
  }

  private fun anchor(name: String): String = "profile-" + name.replace(Regex("[^A-Za-z0-9_-]"), "_")

  internal fun escape(text: String): String = buildString {
    for (c in text) {
      when (c) {
        '&' -> append("&amp;")
        '<' -> append("&lt;")
        '>' -> append("&gt;")
        '"' -> append("&quot;")
        '\'' -> append("&#39;")
        else -> append(c)
      }
    }
  }

  private const val TITLE = "@TITLE@"

  private val HEAD =
    """
    |<!DOCTYPE html>
    |<html lang="en"><head><meta charset="UTF-8">
    |<meta name="viewport" content="width=device-width, initial-scale=1.0">
    |<title>$TITLE</title>
    |<style>
    |:root { --bg:#0b101b; --surface:#151d2f; --card:#1c263d; --border:#2c3a59; --text:#f8fafc;
    |  --muted:#94a3b8; --line:#64748b; --primary:#38bdf8; }
    |* { box-sizing:border-box; }
    |body { margin:0; padding:24px; background:var(--bg); color:var(--text);
    |  font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,Helvetica,Arial,sans-serif;
    |  line-height:1.45; }
    |header { background:var(--surface); border:1px solid var(--border); border-radius:12px;
    |  padding:20px 24px; margin-bottom:24px; }
    |h1 { font-size:1.5rem; margin:0 0 10px 0; }
    |h2 { font-size:1.2rem; margin:28px 0 12px 0; }
    |.meta { display:flex; flex-wrap:wrap; gap:8px; margin:6px 0; }
    |.muted { color:var(--muted); } .small { font-size:0.78rem; margin-top:6px; }
    |nav { margin-top:12px; display:flex; gap:8px; flex-wrap:wrap; }
    |nav a { color:var(--primary); text-decoration:none; background:var(--card);
    |  border:1px solid var(--border); padding:3px 10px; border-radius:6px; font-size:0.85rem; }
    |.badge { display:inline-block; padding:2px 9px; border-radius:9999px; font-size:0.75rem;
    |  font-weight:600; border:1px solid; }
    |.MATCHED { color:#34d399; border-color:#10b981; background:rgba(16,185,129,0.12); }
    |.UNMATCHED { color:#fda4af; border-color:#f43f5e; background:rgba(244,63,94,0.12); }
    |.UNVERIFIED { color:#fcd34d; border-color:#f59e0b; background:rgba(245,158,11,0.12); }
    |.UNOBSERVABLE { color:#cbd5e1; border-color:#64748b; background:rgba(100,116,139,0.12); }
    |.PASS { color:#34d399; border-color:#10b981; } .FAIL { color:#fda4af; border-color:#f43f5e; }
    |ul.tree, ul.tree ul.children { list-style:none; margin:0; padding:0; }
    |ul.tree ul.children { margin-left:36px; }
    |ul.tree ul.children > li { position:relative; padding-left:40px; }
    |ul.tree ul.children > li::before { content:""; position:absolute; left:0; top:-12px;
    |  bottom:0; border-left:2px solid var(--line); }
    |ul.tree ul.children > li:last-child::before { bottom:auto; height:46px; }
    |ul.tree ul.children > li::after { content:""; position:absolute; left:0; top:33px;
    |  width:30px; border-top:2px solid var(--line); }
    |ul.tree ul.children > li > .node::before { content:""; position:absolute; left:-10px;
    |  top:28px; border-left:10px solid var(--line); border-top:6px solid transparent;
    |  border-bottom:6px solid transparent; }
    |.node { position:relative; display:inline-block; background:var(--card);
    |  border:1px solid var(--border); border-radius:10px; padding:12px 14px; margin:12px 0; }
    |.node-head { display:flex; flex-wrap:wrap; align-items:center; gap:8px; margin-bottom:10px; }
    |.action { font-family:ui-monospace,SFMono-Regular,Menlo,Consolas,monospace;
    |  color:var(--primary); font-size:0.9rem; background:var(--bg);
    |  border:1px solid var(--border); padding:2px 8px;
    |  border-radius:6px; }
    |.ends { font-size:0.78rem; color:var(--muted); }
    |.shots { display:flex; gap:14px; }
    |figure { margin:0; text-align:center; }
    |figcaption { font-size:0.78rem; color:var(--muted); margin-bottom:4px; }
    |img { width:240px; border:1px solid var(--border); border-radius:6px; background:#000; }
    |.noshot { width:240px; height:120px; display:flex; align-items:center; justify-content:center;
    |  border:1px dashed var(--border); border-radius:6px; color:var(--muted); font-size:0.78rem;
    |  padding:8px; }
    |ul.facts { margin:10px 0 0 0; padding-left:18px; font-size:0.8rem; max-width:520px;
    |  color:#c4b5fd; word-break:break-word; }
    |.kind { font-weight:600; color:#a78bfa; }
    |ul.checks { margin:10px 0 0 0; padding-left:18px; font-size:0.82rem; max-width:520px; }
    |.motion { max-width:none; }
    |.strip { display:flex; gap:6px; overflow-x:auto; padding:6px 0; max-width:1100px; }
    |.frame { flex:0 0 auto; text-align:center; border:2px solid transparent; border-radius:6px;
    |  padding:3px; }
    |.frame.differs { border-color:#f43f5e; }
    |.frame img { width:96px; display:block; margin-bottom:3px; }
    |.offset { font-size:0.7rem; color:var(--muted); }
    |.noframe { width:96px; height:60px; border:1px dashed var(--border); border-radius:4px;
    |  color:var(--muted); font-size:0.7rem; display:flex; align-items:center;
    |  justify-content:center; margin-bottom:3px; }
    |table.trajectories { border-collapse:collapse; font-size:0.72rem; margin:8px 0;
    |  font-family:ui-monospace,SFMono-Regular,Menlo,Consolas,monospace; }
    |table.trajectories th, table.trajectories td { border:1px solid var(--border);
    |  padding:2px 5px; text-align:right; white-space:nowrap; }
    |table.trajectories td.side { color:var(--muted); text-align:left; }
    |table.trajectories td.differs { background:rgba(244,63,94,0.25); }
    |details { margin-top:8px; font-size:0.8rem; max-width:520px; }
    |summary { cursor:pointer; color:var(--muted); }
    |pre { white-space:pre-wrap; word-break:break-word; background:var(--bg); padding:8px;
    |  border-radius:6px; max-height:320px; overflow:auto; }
    |</style></head><body>
    |"""
      .trimMargin()
}
