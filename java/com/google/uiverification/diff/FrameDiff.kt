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

import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.Comparison
import com.google.uiverification.aspect.ContentDescriptionAspect
import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.aspect.DrawableAspect
import com.google.uiverification.aspect.FrameCapture
import com.google.uiverification.aspect.ImageAspect
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.ProfileCaptures
import com.google.uiverification.aspect.SemanticsAspect
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TraceCapture
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Frame `index` of a step on both sides, and their screen diff.
 *
 * @property report the diff of the two frames, or `null` when the frame is on one side only: one
 *   side's screen stopped moving earlier, so its animation got shorter or longer.
 */
class FrameComparison(
  val index: Int,
  val legacy: FrameCapture?,
  val migrated: FrameCapture?,
  val report: DiffReport?,
) {
  /** Whether the two frames differ in anything the diff checks, style included. */
  val differs: Boolean
    get() = report == null || report.verdict != Verdict.MATCHED

  /** The clock offset of the frame, from whichever side has it. */
  val offsetMs: Long
    get() = legacy?.offsetMs ?: migrated?.offsetMs ?: 0L
}

/** When frames were sampled. */
enum class FramePhase {
  /** The trace's screen from its launch until it first settled. */
  OPENING,

  /** A swipe or drag while the finger moved. */
  GESTURE,

  /** A step's screen after its action, until it settled. */
  SETTLE,
}

/**
 * The frames of step [step] of trace [trace] in [phase], compared frame by frame; [step] is
 * [FrameDiff.OPENING] for the frames of the trace's screen before it first settled.
 */
class StepFrames(
  val trace: String,
  val step: Int,
  val frames: List<FrameComparison>,
  val phase: FramePhase = if (step == FrameDiff.OPENING) FramePhase.OPENING else FramePhase.SETTLE,
) {
  /** The step as reports name it: `step <n>`, `step <n> gesture`, or `opening`. */
  val name: String
    get() =
      when (phase) {
        FramePhase.OPENING -> "opening"
        FramePhase.GESTURE -> "step $step gesture"
        FramePhase.SETTLE -> "step $step"
      }

  /** The first frame that differs, or `null` when the motion of the step is the same. */
  val firstDifference: FrameComparison?
    get() = frames.firstOrNull { it.differs }
}

/**
 * Where an element is in one frame: its bounds in screen pixels, rounded to whole pixels, its
 * opacity when the capture reads it (texts and images), and its semantics progress value when
 * present (`SemanticsAspect.progress`).
 */
data class FrameSample(
  val left: Int,
  val top: Int,
  val width: Int,
  val height: Int,
  val opacity: Float? = null,
  val progress: Float? = null,
)

/**
 * How one element moved over the frames of a step on each side: its sample in each frame, `null` in
 * a frame where it is not on the screen (or the side has no such frame).
 *
 * @property element the element, as reports name it ('text' for a text).
 */
class Trajectory(
  val element: String,
  val offsets: List<Long>,
  val legacy: List<FrameSample?>,
  val migrated: List<FrameSample?>,
) {
  /** Whether the element moved differently on the two sides. */
  val changed: Boolean
    get() = legacy != migrated

  private fun hundredths(value: Float): String = ((value * 100).roundToInt() / 100.0).toString()

  /** One side's motion in words: each dimension that changed, first to last, and its frames. */
  fun describe(samples: List<FrameSample?>): String {
    val present = samples.filterNotNull()
    if (present.isEmpty()) return "not shown"
    val first = present.first()
    val last = present.last()
    val parts = ArrayList<String>()
    if (first.left != last.left) parts.add("x ${first.left}->${last.left}")
    if (first.top != last.top) parts.add("y ${first.top}->${last.top}")
    if (first.width != last.width) parts.add("width ${first.width}->${last.width}")
    if (first.height != last.height) parts.add("height ${first.height}->${last.height}")
    val o1 = first.opacity
    val o2 = last.opacity
    if (o1 != null && o2 != null && o1 != o2) {
      parts.add("opacity ${hundredths(o1)}->${hundredths(o2)}")
    }
    val p1 = first.progress
    val p2 = last.progress
    if (p1 != null && p2 != null && p1 != p2) {
      parts.add("progress ${hundredths(p1)}->${hundredths(p2)}")
    }
    if (parts.isEmpty() && present.distinct().size > 1) {
      // It moved and came back: name the range of each dimension that changed on the way.
      fun range(name: String, values: List<Int>) {
        if (values.distinct().size > 1) parts.add("$name ${values.min()}..${values.max()}")
      }
      range("x", present.map { it.left })
      range("y", present.map { it.top })
      range("width", present.map { it.width })
      range("height", present.map { it.height })
      val opacities = present.mapNotNull { it.opacity }.distinct()
      if (opacities.size > 1) {
        parts.add("opacity ${hundredths(opacities.min())}..${hundredths(opacities.max())}")
      }
      val progresses = present.mapNotNull { it.progress }.distinct()
      if (progresses.size > 1) {
        parts.add("progress ${hundredths(progresses.min())}..${hundredths(progresses.max())}")
      }
      parts.add("back where it started")
    }
    if (parts.isEmpty()) parts.add("still at x ${first.left}, y ${first.top}")
    val shown = samples.indexOfFirst { it != null }
    val until = samples.indexOfLast { it != null }
    return parts.joinToString(", ") + " over frames $shown..$until"
  }
}

/**
 * Compares the frames that two captures of the same screen sampled while their steps moved
 * (docs/regression_motion.md, "Frames while a step settles").
 *
 * Frame `i` of a step is compared with frame `i` of the same step of the trace of the same name on
 * the other side, with the diff of settled screens ([Diff.diff]): bounds, text, images, visibility,
 * and style. Both sides run on the same virtual clock, so in a regression check (one toolkit
 * against itself) the frames of an unchanged screen are the same, and a difference is a change of
 * its motion. A frame on one side only means that one side stopped moving earlier.
 *
 * The comparison is reported apart unless [DiffConfig.frames] is [DiffConfig.Mode.STRICT], where
 * [EquivalenceMatcher] turns a step with a [StepFrames.firstDifference] into an [Verdict.UNMATCHED]
 * [Category.COMPONENT] check; its findings include style. Between a View screen and its Compose
 * migration, frames differ even when both are correct (docs/regression_motion.md, "Why the
 * migration check does not decide on these").
 */
object FrameDiff {

  /** The steps of [legacy] and [migrated] with frames on either side, profile by profile. */
  fun diff(
    legacy: Map<DisplayProfile, ProfileCaptures>,
    migrated: Map<DisplayProfile, ProfileCaptures>,
    config: DiffConfig = DiffConfig(),
  ): Map<DisplayProfile, List<StepFrames>> {
    val migratedByKey = LinkedHashMap<DisplayProfile, Pair<DisplayProfile, ProfileCaptures>>()
    for ((profile, captures) in migrated) {
      migratedByKey[profile.displayKey()] = Pair(profile, captures)
    }
    val result = LinkedHashMap<DisplayProfile, List<StepFrames>>()
    for ((profile, l) in legacy) {
      val key = profile.displayKey()
      val (migratedProfile, m) = migratedByKey[key] ?: continue
      val canonical = if (profile.screenOnly == migratedProfile.screenOnly) profile else key
      val steps = diff(l.traces, m.traces, config)
      if (steps.isNotEmpty()) result[canonical] = steps
    }
    return result
  }

  /** The steps of the traces of [legacy] and [migrated], paired by name, with frames on a side. */
  fun diff(
    legacy: List<TraceCapture>,
    migrated: List<TraceCapture>,
    config: DiffConfig = DiffConfig(),
  ): List<StepFrames> {
    val byName = migrated.associateBy { it.name }
    val result = ArrayList<StepFrames>()
    for (l in legacy) {
      val m = byName[l.name] ?: continue
      if (l.initialFrames.isNotEmpty() || m.initialFrames.isNotEmpty()) {
        result.add(StepFrames(l.name, OPENING, compare(l.initialFrames, m.initialFrames, config)))
      }
      for ((index, step) in l.steps.withIndex()) {
        val other = m.steps.getOrNull(index) ?: continue
        if (other.action != step.action) break
        if (step.gestureFrames.isNotEmpty() || other.gestureFrames.isNotEmpty()) {
          val frames = compare(step.gestureFrames, other.gestureFrames, config)
          result.add(StepFrames(l.name, index, frames, FramePhase.GESTURE))
        }
        if (step.frames.isEmpty() && other.frames.isEmpty()) continue
        result.add(StepFrames(l.name, index, compare(step.frames, other.frames, config)))
      }
    }
    return result
  }

  /** The step index of the frames of a trace's screen before it first settled. */
  const val OPENING = -1

  private fun compare(
    legacy: List<FrameCapture>,
    migrated: List<FrameCapture>,
    config: DiffConfig,
  ): List<FrameComparison> {
    val frames = ArrayList<FrameComparison>()
    for (i in 0 until maxOf(legacy.size, migrated.size)) {
      val a = legacy.getOrNull(i)
      val b = migrated.getOrNull(i)
      val report = if (a != null && b != null) Diff.diff(a.capture, b.capture, config) else null
      frames.add(FrameComparison(i, a, b, report))
    }
    return frames
  }

  /**
   * The text report: one line per profile and step with frames, and for a step whose motion
   * changed, its first differing frame by its clock offset and up to [limit] of its differences.
   * The heading says whether the motion decides, by [mode] ([DiffConfig.frames]).
   */
  fun summary(
    results: Map<DisplayProfile, List<StepFrames>>,
    limit: Int = 3,
    mode: DiffConfig.Mode = DiffConfig.Mode.REPORT,
  ): String = buildString {
    val decides =
      if (mode == DiffConfig.Mode.STRICT) "strict: a changed step decides the component verdict"
      else REPORT_ONLY
    appendLine("motion ($decides; frames compared one by one):")
    if (results.isEmpty()) {
      appendIndentedLine(1, "no frames sampled")
      return@buildString
    }
    for ((profile, steps) in results) {
      for (step in steps) {
        val l = step.frames.count { it.legacy != null }
        val m = step.frames.count { it.migrated != null }
        appendIndented(1, "${profile.name} ${step.trace} ${step.name}: $l -> $m frames, ")
        val first = step.firstDifference
        if (first == null) {
          appendLine("same motion")
          continue
        }
        val differing = step.frames.count { it.differs }
        appendLine("MOTION CHANGED in $differing frames, first at +${first.offsetMs} ms")
        for (fault in invariantFaults(step)) appendIndentedLine(2, "fault: $fault")
        val changed = trajectories(step).filter { it.changed }
        for (t in changed.take(limit)) {
          appendIndentedLine(
            2,
            "${t.element}: ${t.describe(t.legacy)}; now ${t.describe(t.migrated)}",
          )
        }
        val firstDiffs = differences(first).take(limit)
        if (changed.isEmpty()) {
          for (line in firstDiffs) appendIndentedLine(2, line)
        } else {
          for (line in firstDiffs) appendIndentedLine(2, "at +${first.offsetMs} ms: $line")
        }
      }
    }
  }

  /**
   * The elements that move in the frames of [step] on either side, with their samples, those that
   * moved differently first, at most [limit] of them.
   *
   * Within each side, unique texts are tracked across frames by their text (so a list reorder stays
   * one trajectory), while repeated texts and all non-text aspects are tracked by their stable
   * `(aspectKind, nodeId, occurrenceOnNode)` identity so removing a sibling or changing a node's
   * `contentDescription` mid-animation never teleports or splits a trajectory. Across sides, tracks
   * are paired first by identical tracking key and then by `(aspectKind, displayLabel)` for
   * remaining unpaired tracks (supporting migrations and Compose refactors that wrap a node in an
   * extra container).
   */
  fun trajectories(step: StepFrames, limit: Int = 8): List<Trajectory> {
    val repeatedTexts = findRepeatedTexts(step)
    val leftTracks = collectSideTracks(step.frames, isLegacy = true, repeatedTexts = repeatedTexts)
    val rightTracks =
      collectSideTracks(step.frames, isLegacy = false, repeatedTexts = repeatedTexts)
    val pairs = pairSideTracks(leftTracks, rightTracks)
    val offsets = step.frames.map { it.offsetMs }
    val emptySamples = List<FrameSample?>(step.frames.size) { null }
    val usedLabels = HashMap<String, Int>()
    val result = ArrayList<Trajectory>()
    for ((left, right) in pairs) {
      val baseLabel = left?.baseLabel ?: right!!.baseLabel
      val count = (usedLabels[baseLabel] ?: 0) + 1
      usedLabels[baseLabel] = count
      val element = if (count == 1) baseLabel else "$baseLabel #$count"
      val l = left?.samples ?: emptySamples
      val m = right?.samples ?: emptySamples
      val moves = l.filterNotNull().distinct().size > 1 || m.filterNotNull().distinct().size > 1
      if (!moves && l == m) continue
      result.add(Trajectory(element, offsets, l, m))
    }
    return result.sortedByDescending { it.changed }.take(limit)
  }

  private sealed interface TrackKey {
    data class UniqueText(val text: String) : TrackKey

    data class ByNode(val kind: String, val nodeId: NodeId, val occurrence: Int) : TrackKey
  }

  private class SideTrack(
    val key: TrackKey,
    val kind: String,
    val baseLabel: String,
    val samples: ArrayList<FrameSample?>,
  )

  private fun findRepeatedTexts(step: StepFrames): Set<String> {
    val repeated = HashSet<String>()
    fun scan(frame: FrameCapture?) {
      if (frame == null) return
      val seen = HashSet<String>()
      for (aspect in frame.capture.state.aspects) {
        if (aspect is TextAspect && !seen.add(aspect.text)) {
          repeated.add(aspect.text)
        }
      }
    }
    for (frame in step.frames) {
      scan(frame.legacy)
      scan(frame.migrated)
    }
    return repeated
  }

  private fun collectSideTracks(
    frames: List<FrameComparison>,
    isLegacy: Boolean,
    repeatedTexts: Set<String>,
  ): List<SideTrack> {
    val tracksByKey = LinkedHashMap<TrackKey, SideTrack>()
    val frameCount = frames.size
    for ((frameIndex, comparison) in frames.withIndex()) {
      val frame = if (isLegacy) comparison.legacy else comparison.migrated
      if (frame == null) continue
      val aspects = frame.capture.state.aspects
      val descriptions = descriptionsOf(aspects)
      val seenOnNode = HashMap<Pair<String, NodeId>, Int>()
      for (aspect in aspects) {
        val kind = MigrationScope.aspectKind(aspect)
        val nodeKey = Pair(kind, aspect.nodeId)
        val occurrence = (seenOnNode[nodeKey] ?: 0) + 1
        seenOnNode[nodeKey] = occurrence
        val key =
          if (aspect is TextAspect && aspect.text !in repeatedTexts) {
            TrackKey.UniqueText(aspect.text)
          } else {
            TrackKey.ByNode(kind, aspect.nodeId, occurrence)
          }
        var track = tracksByKey[key]
        if (track == null) {
          val samples = ArrayList<FrameSample?>(frameCount)
          for (i in 0 until frameCount) samples.add(null)
          track = SideTrack(key, kind, label(aspect, descriptions), samples)
          tracksByKey[key] = track
        }
        if (track.samples[frameIndex] == null) {
          track.samples[frameIndex] = toFrameSample(aspect)
        }
      }
    }
    return ArrayList(tracksByKey.values)
  }

  private fun pairSideTracks(
    leftTracks: List<SideTrack>,
    rightTracks: List<SideTrack>,
  ): List<Pair<SideTrack?, SideTrack?>> {
    val rightByKey = HashMap<TrackKey, Int>(rightTracks.size)
    for ((index, track) in rightTracks.withIndex()) {
      rightByKey[track.key] = index
    }
    val matchedRight = BooleanArray(rightTracks.size)
    val leftPartner = IntArray(leftTracks.size) { -1 }

    // Pass 1: exact TrackKey match (same unique text or same (kind, nodeId, occurrence)).
    for ((leftIndex, left) in leftTracks.withIndex()) {
      val rightIndex = rightByKey[left.key]
      if (rightIndex != null && !matchedRight[rightIndex]) {
        leftPartner[leftIndex] = rightIndex
        matchedRight[rightIndex] = true
      }
    }

    // Pass 2: fallback pairing by (kind, baseLabel) for unpaired tracks (e.g. migrations or
    // refactors that wrap a node in an extra container, changing its NodeId).
    val unpairedRightByLabel = HashMap<Pair<String, String>, ArrayDeque<Int>>()
    for ((rightIndex, right) in rightTracks.withIndex()) {
      if (matchedRight[rightIndex]) continue
      val labelKey = Pair(right.kind, right.baseLabel)
      unpairedRightByLabel.getOrPut(labelKey) { ArrayDeque() }.addLast(rightIndex)
    }
    for ((leftIndex, left) in leftTracks.withIndex()) {
      if (leftPartner[leftIndex] >= 0) continue
      val queue = unpairedRightByLabel[Pair(left.kind, left.baseLabel)] ?: continue
      if (queue.isNotEmpty()) {
        val rightIndex = queue.removeFirst()
        leftPartner[leftIndex] = rightIndex
        matchedRight[rightIndex] = true
      }
    }

    val pairs = ArrayList<Pair<SideTrack?, SideTrack?>>(leftTracks.size + rightTracks.size)
    for ((leftIndex, left) in leftTracks.withIndex()) {
      val rightIndex = leftPartner[leftIndex]
      pairs.add(Pair(left, if (rightIndex >= 0) rightTracks[rightIndex] else null))
    }
    for ((rightIndex, right) in rightTracks.withIndex()) {
      if (!matchedRight[rightIndex]) {
        pairs.add(Pair(null, right))
      }
    }
    return pairs
  }

  private fun toFrameSample(aspect: Aspect): FrameSample {
    val b = aspect.bounds
    val opacity =
      when (aspect) {
        is TextAspect -> aspect.opacity
        is ImageAspect -> aspect.opacity
        is DrawableAspect -> aspect.opacity
        else -> null
      }
    val progress = (aspect as? SemanticsAspect)?.progress?.current
    return FrameSample(
      b.left.roundToInt(),
      b.top.roundToInt(),
      (b.right - b.left).roundToInt(),
      (b.bottom - b.top).roundToInt(),
      opacity,
      progress,
    )
  }

  /**
   * Motion faults that one side has and the other does not, in [step]: an element that moves back
   * against its direction along x or y (a jump: down, then back up), or that leaves the screen and
   * comes back (a flicker), by more than [slackPx]. They hold for any correct implementation, so
   * unlike frame by frame comparison they apply between two toolkits too
   * (docs/regression_motion.md, "Diff"). A spring that overshoots its end also reverses; such
   * motion is reported only when the other side does not do it too. Report-only.
   */
  fun invariantFaults(step: StepFrames, slackPx: Int = defaultSlackPx(step)): List<String> {
    val faults = ArrayList<String>()
    for (t in trajectories(step, limit = Int.MAX_VALUE)) {
      val (lx, ly) = reversals(t.legacy, slackPx)
      val (mx, my) = reversals(t.migrated, slackPx)
      fault(faults, t.element, "moves back and forth along x", lx, mx)
      fault(faults, t.element, "moves back and forth along y", ly, my)
      val lp = reversesFloat(t.legacy.mapNotNull { it?.progress })
      val mp = reversesFloat(t.migrated.mapNotNull { it?.progress })
      fault(faults, t.element, "progress reverses direction", lp, mp)
      val (lf, mf) = Pair(flickers(t.legacy), flickers(t.migrated))
      fault(faults, t.element, "disappears and comes back", lf, mf)
    }
    return faults
  }

  /**
   * Default pixel reversal slack for [invariantFaults]: `0` in a Compose-to-Compose comparison
   * (same toolkit, deterministic rendering, so even a 1 px backward jump is flagged) and `1`
   * otherwise (migrations where two toolkits' pixel rounding can differ by 1 px).
   */
  private fun defaultSlackPx(step: StepFrames): Int {
    for (frame in step.frames) {
      val l = frame.legacy?.capture?.comparison
      val m = frame.migrated?.capture?.comparison
      if (l != null || m != null) {
        val bothCompose =
          (l == null || l == Comparison.COMPOSE_TO_COMPOSE) &&
            (m == null || m == Comparison.COMPOSE_TO_COMPOSE)
        return if (bothCompose) 0 else 1
      }
    }
    return 1
  }

  private fun reversesFloat(values: List<Float>): Boolean {
    var direction = 0
    var anchor = values.firstOrNull() ?: return false
    for (value in values.drop(1)) {
      val delta = value - anchor
      if (direction != 0 && delta * direction > 0f) {
        anchor = value
        continue
      }
      if (abs(delta) > PROGRESS_EPSILON) {
        val d = if (delta > 0f) 1 else -1
        if (direction != 0 && d != direction) return true
        direction = d
        anchor = value
      }
    }
    return false
  }

  private const val PROGRESS_EPSILON = 1e-4f

  private fun fault(
    faults: MutableList<String>,
    element: String,
    what: String,
    l: Boolean,
    m: Boolean,
  ) {
    if (m && !l) faults.add("$element $what on the right side only")
    if (l && !m) faults.add("$element $what on the left side only")
  }

  /** Whether [samples] reverse direction along x, and along y, by more than [slackPx]. */
  private fun reversals(samples: List<FrameSample?>, slackPx: Int): Pair<Boolean, Boolean> {
    val present = samples.filterNotNull()
    val x = reverses(present.map { it.left }, slackPx)
    val y = reverses(present.map { it.top }, slackPx)
    return Pair(x, y)
  }

  private fun reverses(values: List<Int>, slackPx: Int): Boolean {
    var direction = 0
    var anchor = values.firstOrNull() ?: return false
    for (value in values.drop(1)) {
      val delta = value - anchor
      if (direction != 0 && delta * direction > 0) {
        // Further the same way, by any amount: a reversal is measured from the furthest point.
        anchor = value
        continue
      }
      if (abs(delta) > slackPx) {
        val d = if (delta > 0) 1 else -1
        if (direction != 0 && d != direction) return true
        direction = d
        anchor = value
      }
    }
    return false
  }

  /** Whether an element shown in some frame is missing in a later one and shown again after it. */
  private fun flickers(samples: List<FrameSample?>): Boolean {
    var seenPresent = false
    var seenGap = false
    for (sample in samples) {
      if (sample != null) {
        if (seenGap) return true
        seenPresent = true
      } else if (seenPresent) {
        seenGap = true
      }
    }
    return false
  }

  /** The differences of [frame], one line each, for human-readable reports. */
  fun differences(frame: FrameComparison): List<String> {
    val report =
      frame.report
        ?: return listOf(
          if (frame.legacy == null) "frame only after the change: the screen moves longer"
          else "frame only before the change: the screen stops moving earlier"
        )
    val legacyDescriptions = descriptionsOf(frame.legacy?.capture?.state?.aspects.orEmpty())
    val migratedDescriptions = descriptionsOf(frame.migrated?.capture?.state?.aspects.orEmpty())
    val lines = ArrayList<String>()
    for (finding in report.findings + report.states + report.accessibility + report.selectors) {
      for (check in finding.checks) {
        if (check.verdict == Verdict.MATCHED || check.verdict == Verdict.UNOBSERVABLE) continue
        val who =
          if (finding.legacy != null) label(finding.legacy, legacyDescriptions)
          else label(finding.migrated, migratedDescriptions)
        val before = check.legacy ?: "absent"
        val after = check.migrated ?: "absent"
        val delta = numericDelta(check.legacy, check.migrated)
        val deltaText = if (delta != null) " ($delta)" else ""
        lines.add("$who ${check.dimension}: $before -> $after$deltaText")
      }
    }
    for (check in report.screenChecks) {
      if (check.verdict != Verdict.MATCHED) {
        lines.add("${check.dimension}: ${check.legacy} -> ${check.migrated}")
      }
    }
    return lines
  }

  private fun descriptionsOf(aspects: List<Aspect>): Map<NodeId, String> {
    val map = HashMap<NodeId, String>()
    for (aspect in aspects) {
      if (aspect is ContentDescriptionAspect && aspect.nodeId !in map) {
        map[aspect.nodeId] = aspect.description
      }
    }
    return map
  }

  private fun numericDelta(before: String?, after: String?): String? {
    val a = before?.toFloatOrNull() ?: return null
    val b = after?.toFloatOrNull() ?: return null
    val d = b - a
    if (!d.isFinite() || d == 0f || abs(d) >= 1e7f) return null
    val sign = if (d > 0f) "+" else ""
    val formatted =
      if (d == d.toInt().toFloat()) d.toInt().toString()
      else ((d * 100f).roundToInt() / 100.0).toString()
    return "$sign$formatted"
  }

  private fun label(aspect: Aspect?, descriptions: Map<NodeId, String> = emptyMap()): String =
    when (aspect) {
      null -> "?"
      is TextAspect -> "'${aspect.text}'"
      is ContentDescriptionAspect -> "description '${aspect.description}'"
      else -> {
        val kind = MigrationScope.aspectKind(aspect).lowercase(Locale.ROOT)
        val desc = descriptions[aspect.nodeId]
        if (desc != null) "$kind '$desc'" else "$kind ${aspect.nodeId.value}"
      }
    }
}
