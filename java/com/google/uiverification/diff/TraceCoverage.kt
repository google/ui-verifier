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

import com.google.uiverification.aspect.CaptureFiles
import com.google.uiverification.aspect.ProfileCaptures
import com.google.uiverification.aspect.StepCapture
import com.google.uiverification.aspect.TargetResolution
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import java.io.File
import kotlin.math.roundToInt
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** At most this many unmapped steps are listed in [TraceCoverageReport.summary]. */
private const val MAX_UNMAPPED_STEPS_SHOWN = 10

/** At most this many characters of the joined labels of a headline gap are kept. */
private const val MAX_GAP_LABEL_CHARS = 110

/** At most this many missed states are listed per action class among the state-specific gaps. */
private const val MAX_MISSED_STATES_SHOWN = 4

/**
 * Report of trace coverage for a captured screen and interaction trace suite.
 *
 * Compares the `(abstract state, action class)` pairs offered on visited screens against those
 * exercised by trace steps mapped to the screen before each step.
 *
 * @property capdir name of the capture directory analyzed.
 * @property profileName name of the display profile analyzed.
 * @property tracesCount total interaction traces analyzed in the profile.
 * @property statesCount distinct abstract screen states visited across all traces.
 * @property pairsDiscovered total `(abstract state, action class)` pairs offered on visited states.
 * @property pairsExercised how many of [pairsDiscovered] were executed by a resolved trace step.
 * @property classesCount distinct action classes offered across all visited states.
 * @property classesExercised how many of [classesCount] were executed in at least one state.
 * @property gesturesCount distinct gestures offered after merging row variants and target indices.
 * @property gesturesExercised how many of [gesturesCount] were executed in at least one state.
 * @property headlineGaps gestures never exercised in any visited state.
 * @property neverExercised action classes never exercised in any visited state.
 * @property stateSpecificGaps action classes exercised in some states but missed in other states.
 * @property unmappedSteps resolved trace steps whose targets mapped to no actionable affordance.
 * @property notes warnings explaining incomplete exploration or replay caveats.
 * @property notOffered actionable controls without any text, hint, or content description selector.
 * @property inputCases input-case commit combinations exercised (`auto_case_*` traces).
 * @property depthPolicy depth-coverage policy summary when explored in `SynthesisMode.DEPTH`.
 */
data class TraceCoverageReport(
  val capdir: String,
  val profileName: String,
  val tracesCount: Int,
  val statesCount: Int,
  val pairsDiscovered: Int,
  val pairsExercised: Int,
  val classesCount: Int,
  val classesExercised: Int,
  val gesturesCount: Int,
  val gesturesExercised: Int,
  val headlineGaps: List<String>,
  val neverExercised: List<String>,
  val stateSpecificGaps: List<String>,
  val unmappedSteps: List<String> = emptyList(),
  val notes: List<String> = emptyList(),
  val notOffered: List<String> = emptyList(),
  val inputCases: List<String> = emptyList(),
  val depthPolicy: DepthPolicyReport? = null,
) {
  /** Percentage of [pairsDiscovered] exercised (`100` when none were discovered). */
  val pairCoveragePercent: Int
    get() = percent(pairsExercised, pairsDiscovered)

  /** Percentage of [classesCount] exercised (`100` when none were discovered). */
  val classCoveragePercent: Int
    get() = percent(classesExercised, classesCount)

  /** Percentage of [gesturesCount] exercised (`100` when none were discovered). */
  val gestureCoveragePercent: Int
    get() = percent(gesturesExercised, gesturesCount)

  private fun percent(part: Int, whole: Int): Int =
    if (whole > 0) (part * 100.0 / whole).roundToInt() else 100

  /** Human-readable text summary of the coverage report. */
  fun summary(): String = buildString {
    for (note in notes) appendLine("INCOMPLETE: $note")
    appendLine(
      "capture: $capdir ($profileName), $tracesCount traces, $statesCount abstract states visited"
    )
    depthPolicy?.let { for (line in it.summaryLines()) appendLine(line) }
    appendLine("(state, action) coverage: $pairsExercised/$pairsDiscovered = $pairCoveragePercent%")
    appendLine(
      "action-class coverage (any state): $classesExercised/$classesCount = $classCoveragePercent%"
    )
    appendLine(
      "gesture coverage (row groups merged, any state): " +
        "$gesturesExercised/$gesturesCount = $gestureCoveragePercent%"
    )

    appendLine()
    appendLine("Headline gaps (gesture never exercised on any row of a list / any control):")
    for (gap in headlineGaps) {
      appendLine("  - $gap")
    }

    appendLine()
    appendLine("Never exercised in any visited state:")
    for (gap in neverExercised) {
      appendLine("  - $gap")
    }

    appendLine()
    appendLine("Exercised somewhere, but not in these visited states (state-specific gaps):")
    for (gap in stateSpecificGaps) {
      appendLine("  - $gap")
    }

    if (inputCases.isNotEmpty()) {
      appendLine()
      appendLine("Input cases (case x commit, declared by the seam):")
      for (item in inputCases) {
        appendLine("  - $item")
      }
    }

    if (notOffered.isNotEmpty()) {
      appendLine()
      appendLine("Never offered (no text, description, or hint names the control; not explored):")
      for (item in notOffered) {
        appendLine("  - $item")
      }
    }

    if (unmappedSteps.isNotEmpty()) {
      appendLine()
      appendLine("Steps not mapped to an affordance (target resolves to nothing actionable):")
      for (step in unmappedSteps.take(MAX_UNMAPPED_STEPS_SHOWN)) {
        appendLine("  - $step")
      }
    }
  }

  /** Serializes the report to JSON. */
  fun toJson(): String {
    val o = buildJsonObject {
      put("capdir", capdir)
      put("profile", profileName)
      put("traces", tracesCount)
      put("states", statesCount)
      put("pairs_discovered", pairsDiscovered)
      put("pairs_exercised", pairsExercised)
      put("classes", classesCount)
      put("classes_exercised", classesExercised)
      put("gestures", gesturesCount)
      put("gestures_exercised", gesturesExercised)
      put(
        "never",
        buildJsonArray {
          for (item in neverExercised) {
            val labelOnly = item.substringBefore("   [offered in")
            add(JsonPrimitive(labelOnly))
          }
        },
      )
      put("headline_gaps", buildJsonArray { for (g in headlineGaps) add(JsonPrimitive(g)) })
      put(
        "state_specific_gaps",
        buildJsonArray { for (g in stateSpecificGaps) add(JsonPrimitive(g)) },
      )
      put("unmapped_steps", buildJsonArray { for (u in unmappedSteps) add(JsonPrimitive(u)) })
      put("notes", buildJsonArray { for (n in notes) add(JsonPrimitive(n)) })
      put("not_offered", buildJsonArray { for (n in notOffered) add(JsonPrimitive(n)) })
      put("input_cases", buildJsonArray { for (n in inputCases) add(JsonPrimitive(n)) })
      // Only in captures that explored with the depth coverage policy (SynthesisMode.DEPTH).
      depthPolicy?.let { put("depth_policy", it.toJson()) }
    }
    val format = Json {
      prettyPrint = true
      prettyPrintIndent = " "
    }
    return format.encodeToString(JsonObject.serializer(), o)
  }
}

/** Analyzes UI interaction trace captures for affordance and state coverage. */
object TraceCoverage {

  /** File name of the serialized JSON coverage report written in a profile directory. */
  const val COVERAGE_JSON_FILE = "coverage.json"

  /** File name of the human-readable text coverage report written in a profile directory. */
  const val COVERAGE_TEXT_FILE = "coverage.txt"

  /** The prefix of the names of the traces of input cases (the test kit's `auto_case_`). */
  const val CASE_TRACE_PREFIX = "auto_case_"

  /** The `index` key of a target in an action class, wherever it stands among the keys. */
  private val INDEX_KEY = Regex(""""index": \d+, |, "index": \d+|"index": \d+""")

  /** The signature of a list row in an action class, with its image variant. */
  private val ROW_WITH_IMAGE_VARIANT = Regex("""^row([0-9a-f]{6})(i[0-9a-f]{4})?""")

  /** An action class [cls] that a screen of the abstract state with the hash [state] offers. */
  private data class StateAction(val state: String, val cls: String)

  /**
   * The gesture of the action class [cls]: the class without the image variant of a list row and
   * without the `index` of the target, so that the rows of a list and the indexed copies of a
   * control count once.
   */
  fun gestureKey(cls: String): String {
    val rowCleaned =
      if (cls.startsWith("row")) {
        cls.replaceFirst(ROW_WITH_IMAGE_VARIANT, "row$1")
      } else {
        cls
      }
    return rowCleaned.replace(INDEX_KEY, "")
  }

  /** Analyzes coverage from captured directory [sideDir] and profile [profileName]. */
  fun analyze(sideDir: File, profileName: String = "phone_compact"): TraceCoverageReport {
    val capturesMap = CaptureFiles.read(sideDir)
    val profile =
      capturesMap.keys.firstOrNull { it.name == profileName }
        ?: throw IllegalArgumentException("No profile named $profileName in $sideDir")
    val captures = capturesMap.getValue(profile)
    return analyze(captures, sideDir.name, profileName)
  }

  /**
   * Analyzes coverage from [captures]. [notes] say why the traces may cover less than the screen
   * offers (an exploration that ran out of budget); the report puts them first.
   */
  fun analyze(
    captures: ProfileCaptures,
    capdir: String = "",
    profileName: String = "phone_compact",
    notes: List<String> = emptyList(),
  ): TraceCoverageReport {
    // The label of every (abstract state, action class) pair that a visited screen offers or that
    // a trace step exercised.
    val discovered = LinkedHashMap<StateAction, String>()
    // The pairs that a trace step exercised, keyed by the abstract state of the screen before it.
    val exercised = LinkedHashSet<StateAction>()
    val stateDesc = LinkedHashMap<String, String>()
    var baseState: AbstractState? = null
    val unmapped = mutableListOf<String>()
    val notOffered = LinkedHashSet<String>()
    var tracesCount = 0

    val cases = mutableListOf<String>()
    for (trace in captures.traces) {
      if (trace.name.startsWith(CASE_TRACE_PREFIX)) {
        val last = trace.steps.lastOrNull()?.action
        val case = trace.name.removePrefix(CASE_TRACE_PREFIX).substringBeforeLast('_')
        val commit =
          when {
            last == null || last is UiAction.SetText -> "nothing"
            else -> {
              val target = ScreenAnalysis.targetOf(last)
              if (target == null) {
                "back"
              } else {
                ScreenAnalysis.formatLabel(ScreenAnalysis.normKind(last), target)
              }
            }
          }
        cases.add("$case: $commit")
      }
    }
    for (trace in captures.traces) {
      tracesCount++
      var currentAnalysis = ScreenAnalysis(trace.initial)
      var currentState = currentAnalysis.abstractState()
      var stateHash = currentState.hash
      if (baseState == null) {
        baseState = currentState
      }
      for (step in listOf<StepCapture?>(null) + trace.steps) {
        if (step != null) {
          val act = step.action
          if (step.resolution == TargetResolution.RESOLVED) {
            val cls = currentAnalysis.classifyStep(act)
            if (cls == null) {
              unmapped.add("${trace.name}: $act")
            } else {
              val pair = StateAction(stateHash, cls)
              exercised.add(pair)
              if (pair !in discovered) {
                val actionTarget = ScreenAnalysis.targetOf(act)
                val kind = ScreenAnalysis.normKind(act)
                val label = ScreenAnalysis.formatLabel(kind, actionTarget ?: UiTarget())
                discovered[pair] = "$label (not offered by the explorer)"
              }
            }
          }
          val settled = step.settled ?: break
          currentAnalysis = ScreenAnalysis(settled)
          currentState = currentAnalysis.abstractState()
          stateHash = currentState.hash
        }
        if (stateHash !in stateDesc) {
          stateDesc[stateHash] = currentAnalysis.describe(baseState)
        }
        for (offered in currentAnalysis.actions()) {
          val pair = StateAction(stateHash, offered.cls)
          if (pair !in discovered) {
            discovered[pair] = offered.label
          }
        }
        notOffered.addAll(currentAnalysis.unnamedAffordances())
      }
    }
    if (captures.traces.isEmpty()) {
      // Without traces the opened screen still offers what it offers: every pair is a gap, and an
      // unnamed control is one that no trace could name.
      val analysis = ScreenAnalysis(captures.screen)
      val state = analysis.abstractState()
      baseState = state
      stateDesc.putIfAbsent(state.hash, analysis.describe(state))
      for (offered in analysis.actions()) {
        discovered.putIfAbsent(StateAction(state.hash, offered.cls), offered.label)
      }
      notOffered.addAll(analysis.unnamedAffordances())
    }

    val discoveredCount = discovered.size
    var exercisedCount = 0
    for (key in discovered.keys) {
      if (key in exercised) exercisedCount++
    }

    class ClsInfo(
      val label: String,
      val states: MutableSet<String> = LinkedHashSet(),
      val exStates: MutableSet<String> = LinkedHashSet(),
    )

    val byCls = LinkedHashMap<String, ClsInfo>()
    for ((pair, label) in discovered) {
      val info = byCls.getOrPut(pair.cls) { ClsInfo(label) }
      info.states.add(pair.state)
      if (pair in exercised) {
        info.exStates.add(pair.state)
      }
    }

    var clsExCount = 0
    for (info in byCls.values) {
      if (info.exStates.isNotEmpty()) clsExCount++
    }

    class GestInfo(
      val labels: MutableSet<String> = LinkedHashSet(),
      var exercised: Boolean = false,
      val isRow: Boolean,
    )

    val gestures = LinkedHashMap<String, GestInfo>()
    for ((cls, classInfo) in byCls) {
      val gesture = gestureKey(cls)
      val gestureInfo = gestures.getOrPut(gesture) { GestInfo(isRow = cls.startsWith("row")) }
      val cleanLabel = classInfo.label.replace(Regex(""" #\d+$"""), "")
      gestureInfo.labels.add(cleanLabel)
      gestureInfo.exercised = gestureInfo.exercised || classInfo.exStates.isNotEmpty()
    }

    var gexCount = 0
    for (gestureInfo in gestures.values) {
      if (gestureInfo.exercised) gexCount++
    }

    val headlineGaps = mutableListOf<String>()
    val gestList = gestures.entries.toList()
    val sortedGest =
      gestList.sortedWith(
        Comparator { a, b ->
          val rowCmp = (!a.value.isRow).compareTo(!b.value.isRow)
          if (rowCmp != 0) {
            rowCmp
          } else {
            val aFirst = a.value.labels.sorted().firstOrNull().orEmpty()
            val bFirst = b.value.labels.sorted().firstOrNull().orEmpty()
            aFirst.compareTo(bFirst)
          }
        }
      )
    for (entry in sortedGest) {
      if (!entry.value.exercised) {
        val what = if (entry.value.isRow) " (list row)" else ""
        val joined = entry.value.labels.sorted().joinToString(" / ").take(MAX_GAP_LABEL_CHARS)
        headlineGaps.add("$joined$what")
      }
    }

    val neverExercised = mutableListOf<String>()
    val byClsEntries = byCls.entries.toList().sortedBy { it.value.label }
    for (entry in byClsEntries) {
      if (entry.value.exStates.isEmpty()) {
        val where = entry.value.states.mapNotNull { stateDesc[it] }.sorted()
        val example = if (where.isNotEmpty()) where[0] else "unknown"
        neverExercised.add(
          "${entry.value.label}   [offered in ${entry.value.states.size} state(s), e.g. $example]"
        )
      }
    }

    val stateSpecificGaps = mutableListOf<String>()
    for (entry in byClsEntries) {
      val classInfo = entry.value
      if (classInfo.exStates.isEmpty()) continue
      val miss = (classInfo.states - classInfo.exStates).sortedBy { stateDesc[it].orEmpty() }
      for (stateHash in miss.take(MAX_MISSED_STATES_SHOWN)) {
        stateSpecificGaps.add("${classInfo.label}  in state: ${stateDesc[stateHash]}")
      }
      if (miss.size > MAX_MISSED_STATES_SHOWN) {
        stateSpecificGaps.add("    ... and ${miss.size - MAX_MISSED_STATES_SHOWN} more states")
      }
    }

    return TraceCoverageReport(
      capdir = capdir,
      profileName = profileName,
      tracesCount = tracesCount,
      statesCount = stateDesc.size,
      pairsDiscovered = discoveredCount,
      pairsExercised = exercisedCount,
      classesCount = byCls.size,
      classesExercised = clsExCount,
      gesturesCount = gestures.size,
      gesturesExercised = gexCount,
      headlineGaps = headlineGaps,
      neverExercised = neverExercised,
      stateSpecificGaps = stateSpecificGaps,
      unmappedSteps = unmapped,
      notes = notes,
      notOffered = notOffered.toList(),
      inputCases = cases,
    )
  }
}
