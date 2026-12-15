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

import com.google.uiverification.aspect.AffordanceAspect
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.Fact
import com.google.uiverification.aspect.StepCapture
import com.google.uiverification.aspect.TargetResolution
import com.google.uiverification.aspect.TraceCapture
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.capture.TraceRunner
import com.google.uiverification.diff.AbstractState
import com.google.uiverification.diff.ActionKind
import com.google.uiverification.diff.EditValueDictionary
import com.google.uiverification.diff.OfferedAction
import com.google.uiverification.diff.ScreenAnalysis

/** One explored edge in the screen transition graph. */
data class ExploredEdge(
  val src: String,
  val dst: String,
  val cls: String,
  val label: String,
  val action: UiAction,
  val level: Int,
  val terminalEffect: String? = null,
  val exception: String? = null,
  val sideEffects: List<String> = emptyList(),
  val endsTrace: Boolean = false,
)

/** One abstract state discovered and recorded during exploration. */
data class ExploredState(
  val hash: String,
  val path: List<UiAction>,
  val depth: Int,
  val state: AbstractState,
  val description: String,
  val novelKeys: List<String> = emptyList(),
)

/**
 * A probe whose path from the opened screen did not reach the state it was planned from: the app or
 * the abstraction is not deterministic along that path. The probe's edge is not recorded.
 */
data class ReplayMismatch(val probe: String, val expected: String, val got: String)

/**
 * What exploration decided about one edit value of one field in one state (docs/edit_values.md).
 *
 * @property kept whether the value's edge is part of the graph.
 * @property reason why: its response is new, it differs after a commit action, or it repeats the
 *   response of an earlier value.
 */
data class EditDecision(
  val state: String,
  val field: String,
  val value: String,
  val kept: Boolean,
  val reason: String,
)

/** Result of exploring a screen with [TraceExplorer]. */
data class ExplorationResult(
  val rootHash: String,
  val states: Map<String, ExploredState>,
  val edges: List<ExploredEdge>,
  val exploreDurationMs: Long,
  val editTags: Map<String, String> = emptyMap(),
  val replayMismatches: List<ReplayMismatch> = emptyList(),
  val editDecisions: List<EditDecision> = emptyList(),
  val dragDecisions: List<DragDecision> = emptyList(),
  val budgetExhausted: String? = null,
  val unprobed: List<ExploredEdge> = emptyList(),
)

/**
 * The global budget of one exploration ([TraceExplorer.exploreWith]). When a budget runs out,
 * exploration stops, keeps every state and edge found so far, and says so
 * ([ExplorationResult.budgetExhausted]): the traces are synthesized from what exists, so a large
 * screen gives a partial result instead of none.
 *
 * @property maxProbes at most this many probes run (each a fresh launch of the screen), the
 *   deferred checks of edit values included. It is checked before each batch, so the result stays
 *   deterministic.
 * @property maxMillis at most this much wall time is spent; checked between batches of
 *   [TraceExplorer.PROBE_BATCH] probes. Only a safety net: a run that hits it depends on the speed
 *   of the machine, which the report states.
 */
data class ExplorationBudget(
  val maxProbes: Int = DEFAULT_MAX_PROBES,
  val maxMillis: Long = DEFAULT_MAX_MILLIS,
) {
  init {
    require(maxProbes > 0 && maxMillis > 0) { "Budgets must be positive: $this" }
  }

  companion object {
    const val DEFAULT_MAX_PROBES = 1500
    const val DEFAULT_MAX_MILLIS = 20 * 60 * 1000L

    /** The system property that overrides [maxProbes]. */
    const val MAX_PROBES_PROPERTY = "ui_verification.explore_max_probes"

    /** The system property that overrides [maxMillis], in seconds. */
    const val MAX_SECONDS_PROPERTY = "ui_verification.explore_max_seconds"

    /** The defaults, or the values of [MAX_PROBES_PROPERTY] and [MAX_SECONDS_PROPERTY]. */
    fun fromSystemProperties(get: (String) -> String? = System::getProperty): ExplorationBudget {
      val probes = get(MAX_PROBES_PROPERTY)?.trim()?.takeIf { it.isNotEmpty() }
      val seconds = get(MAX_SECONDS_PROPERTY)?.trim()?.takeIf { it.isNotEmpty() }
      return ExplorationBudget(
        maxProbes =
          probes?.let { requireNotNull(it.toIntOrNull()) { "Bad $MAX_PROBES_PROPERTY '$it'" } }
            ?: DEFAULT_MAX_PROBES,
        maxMillis =
          seconds?.let {
            val seconds =
              requireNotNull(it.toLongOrNull()) { "Invalid $MAX_SECONDS_PROPERTY '$it'" }
            require(seconds in 0..Long.MAX_VALUE / 1000L) {
              "Invalid $MAX_SECONDS_PROPERTY '$it': out of range"
            }
            seconds * 1000L
          } ?: DEFAULT_MAX_MILLIS,
      )
    }
  }
}

/**
 * What exploration decided about one drag probe of a list row (docs/trace_explorer.md, "Action
 * model"): kept if the app reordered the rows (the same rows in another order) or had a side
 * effect.
 */
data class DragDecision(val state: String, val cls: String, val label: String, val kept: Boolean)

/**
 * Explores interaction states of an app screen using BFS up to [DEFAULT_MAX_DEPTH] levels by
 * default ([explore]'s `maxDepth`) with novelty pruning.
 *
 * Probes the legacy screen through [TraceRunner], discovering abstract states and edges. Targets
 * are expressed through semantic identity (visible text, hint, content description, image
 * fingerprint, role flags, and link text), never positions or class names.
 *
 * **Determinism.** Probes run in a fixed order (states in discovery order, actions in reading
 * order), every collection is insertion ordered, hashed texts have their digits masked, and every
 * probe checks that its path reached the state it was planned from ([ReplayMismatch]); the same
 * deterministic legacy app gives the same result byte for byte.
 *
 * **Drag.** A list row with a sibling of its group below it gets drag probes from up to
 * [ScreenAnalysis.MAX_DRAG_ANCHORS] candidate leaf-region anchors, down by
 * [ScreenAnalysis.DRAG_ROWS] rows ([ScreenAnalysis.dragAnchors]); a probe is kept only if the same
 * rows show in another order, or a side effect happens ([DragDecision]).
 *
 * **Scope.** By default ([VerifierSeam.explorationScope]) exploration offers only actions on nodes
 * inside the seam's migration targets, or in windows above the main one (dialogs, menus, popups),
 * plus back ([ScreenAnalysis.inScope]). An action that starts an intent, finishes the activity, or
 * removes the migration targets from the screen ([leftMigrationTargets]) is a terminal edge:
 * exploration does not follow it.
 *
 * **Edit values** (docs/edit_values.md). Each editable field gets the [EditValueDictionary] values
 * and the seam's [VerifierSeam.editValues] in the first state (in exploration order) where it
 * appears, the seam's values again in every later state, and [EditValueDictionary.EMPTY] and
 * [EditValueDictionary.VALID] everywhere. A value is kept iff the app's observable response is new
 * among the values of that field in that state ([responseOf]). A value whose immediate response
 * repeats an earlier one gets a deferred check: with the other empty fields of the window filled
 * with [EditValueDictionary.VALID], the value and the earlier one are each followed by every commit
 * action ([commitActions]); if any commit gives another response, the value is kept, gets its own
 * fill token ([ScreenAnalysis.editTags]), and the state where the field holds it after the fills is
 * expanded. Otherwise it is dropped. Every decision is recorded ([EditDecision]).
 */
object TraceExplorer {

  /** Default maximum BFS exploration depth from the opening screen. */
  const val DEFAULT_MAX_DEPTH = 4

  /** Default maximum actions offered per structural list-row group in one state. */
  const val DEFAULT_REPS_PER_GROUP = 1

  /** At most this many commit actions follow a value in the deferred check of edit values. */
  const val DEFAULT_MAX_COMMIT_ACTIONS = 8

  /** Probes run in batches of this many, so that the time budget is checked between them. */
  const val PROBE_BATCH = 16

  /**
   * The terminal effect description if any side effect in [sideEffects] leaves the screen, or
   * `null`.
   */
  fun isTerminal(sideEffects: List<Fact>): String? {
    for (e in sideEffects) {
      if (e.kind == "intent" || e.kind == "activity.finished") {
        return "${e.kind} ${e.value.take(70)}"
      }
    }
    return null
  }

  /** The terminal effect of an action after which the seam's migration targets are gone. */
  const val LEFT_MIGRATION_TARGETS = "left the migration targets"

  /** The destination of an edge that leaves the screen ([isTerminal], [leftMigrationTargets]). */
  const val TERMINAL = "TERMINAL"

  /** The destination of an action that a state offers but exploration never probed. */
  const val UNPROBED = "UNPROBED"

  /** The longest exception message that an explored edge keeps. */
  private const val MAX_EXCEPTION_CHARS = 120

  /** [exception] cut to [MAX_EXCEPTION_CHARS], as an explored edge keeps it. */
  private fun edgeException(exception: String?): String? = exception?.take(MAX_EXCEPTION_CHARS)

  /**
   * Whether [settled] no longer shows the seam's migration targets
   * ([VerifierSeam.migrationTargets]) that [opened] showed: the action left the part of the screen
   * under test (another tab or fragment replaced it), so exploration treats it like leaving the
   * activity. Without migration targets on the opened screen nothing is out of scope.
   */
  fun leftMigrationTargets(opened: CaptureResult, settled: CaptureResult): Boolean {
    val shown = opened.state.gate?.roots.orEmpty().any { it.bounds != null }
    return shown && settled.state.gate?.roots.orEmpty().none { it.bounds != null }
  }

  /**
   * The observable response of a step after [typed] was entered, for comparing edit values: the
   * target resolution, or [ScreenAnalysis.responseKey] of the settled screen, plus the side effects
   * (connections excluded), with [typed] and digits masked.
   */
  fun responseOf(step: StepCapture?, typed: List<String>): String {
    if (step == null) return "NO_STEP"
    if (step.resolution != TargetResolution.RESOLVED) return "UNRESOLVED:${step.resolution}"
    val effects = mutableListOf<String>()
    for (e in step.sideEffects) {
      if (e.kind == Fact.CONNECTION) continue
      effects.add("${e.kind} ${ScreenAnalysis.maskTyped(e.value, typed)}")
    }
    val settled = step.settled ?: return "NOSETTLE|" + effects.joinToString(";")
    return ScreenAnalysis(settled).responseKey(typed) + "|" + effects.joinToString(";")
  }

  /**
   * Groups the edit values of one field in one state by response, in [values] order: returns, for
   * each value, the earlier value whose response it repeats, or null when its response is new.
   */
  fun groupByResponse(values: List<String>, responses: List<String>): List<String?> {
    require(values.size == responses.size)
    val first = LinkedHashMap<String, String>()
    val out = mutableListOf<String?>()
    for ((i, v) in values.withIndex()) {
      val rep = first[responses[i]]
      if (rep == null) {
        first[responses[i]] = v
        out.add(null)
      } else {
        out.add(rep)
      }
    }
    return out
  }

  /**
   * The commit actions of [screen] for the deferred check of edit values: clicks and toggles
   * outside list rows, and the IME action of the focused field, in reading order, at most [max].
   */
  fun commitActions(
    screen: ScreenAnalysis,
    max: Int = DEFAULT_MAX_COMMIT_ACTIONS,
  ): List<OfferedAction> {
    val out = mutableListOf<OfferedAction>()
    for (a in screen.actions()) {
      if (out.size >= max) break
      if (a.cls.startsWith("row")) continue
      if (a.kind == ActionKind.CLICK || a.kind == ActionKind.TOGGLE || a.kind == ActionKind.IME) {
        out.add(a)
      }
    }
    return out
  }

  /**
   * The edits that fill the other empty editable fields of the top window of [screen] (outside list
   * rows) with their value in [validValues] (the seam's first input case) or else
   * [EditValueDictionary.VALID], before a value of the field [field] is checked: one invalid input
   * at a time, the rest of the form valid.
   */
  fun fillOthers(
    screen: ScreenAnalysis,
    field: String,
    validValues: List<Pair<UiTarget, String>> = emptyList(),
  ): List<UiAction> {
    val out = mutableListOf<UiAction>()
    val top = screen.topWindow()
    for (n in screen.order) {
      if (!n.editable || n.windowIndex != top || screen.inItem(n) != null || screen.occluded(n)) {
        continue
      }
      if (!screen.inScope(n)) continue
      if (screen.genericFillState(n) != "empty") continue
      if (screen.fieldKey(n) == field) continue
      val t = screen.nameFor(n, ActionKind.SET_TEXT_VALID) ?: continue
      var value =
        if (n.aff?.inputConstraint != null) EditValueDictionary.DIGITS
        else EditValueDictionary.VALID
      for ((target, v) in validValues) {
        if (screen.resolve(target)?.id == n.id) {
          value = v
          break
        }
      }
      out.add(UiAction.SetText(t, EditValueDictionary.forField(value, n.aff?.password == true)))
    }
    return out
  }

  private class Probe(
    val name: String,
    val src: String,
    val cls: String,
    val label: String,
    val actions: List<UiAction>,
    val field: String? = null,
    val value: String? = null,
    val kind: ActionKind? = null,
  ) {
    /** The [field] of an edit probe, which has a field and a value. */
    val editField: String
      get() = checkNotNull(this.field) { "Probe $name is not an edit probe" }

    /** The [value] of an edit probe, which has a field and a value. */
    val editValue: String
      get() = checkNotNull(value) { "Probe $name is not an edit probe" }
  }

  /**
   * The capture of a probe of [size] actions: its own, or that of a longer probe it prefixes (the
   * suite runs a prefix or a duplicate once). [trace] is null when no capture holds it.
   */
  private class ProbeView(val trace: TraceCapture?, val size: Int) {
    fun step(i: Int): StepCapture? = trace?.steps?.getOrNull(i)

    val last: StepCapture?
      get() = step(size - 1)

    val prev: StepCapture?
      get() = if (size >= 2) step(size - 2) else null
  }

  /**
   * An edit probe whose immediate response repeats that of [rep], to check again after each of
   * [commits] (labels; [commitClasses] their action classes); [base] is the number of actions
   * before the edit.
   */
  private class Pending(
    val probe: Probe,
    val rep: Probe,
    val base: Int,
    val commits: List<String>,
    val commitClasses: List<String>,
  )

  /** Explores [seam] up to [maxDepth] levels of interaction. */
  fun explore(
    seam: VerifierSeam,
    capture: VerifierCapture,
    strict: Boolean = false,
    maxDepth: Int = DEFAULT_MAX_DEPTH,
    repsPerGroup: Int = DEFAULT_REPS_PER_GROUP,
    maxCommitActions: Int = DEFAULT_MAX_COMMIT_ACTIONS,
    budget: ExplorationBudget = ExplorationBudget.fromSystemProperties(),
  ): ExplorationResult {
    val t0 = monotonicMillis()
    val factory = { capture.scenario(seam) }
    val initialScreen =
      TraceRunner.run(
          "lvl0",
          emptyList(),
          seam.adapters(),
          capture.clock,
          framePending = capture::framePending,
          excluded = seam.excludedClasses(),
          strict = strict,
          imageCandidates = seam.imageCandidates(),
          awaitIdle = seam::awaitIdle,
          scenarioFactory = factory,
        )
        .initial
    val result =
      exploreWith(
        initialScreen,
        (seam.editValues() + caseValuesOf(seam)).distinct(),
        maxDepth,
        repsPerGroup,
        maxCommitActions,
        scopeToMigrationTargets = seam.explorationScope == ExplorationScope.MIGRATION_TARGETS,
        budget = budget,
        validValues = validValuesOf(seam),
      ) { probes ->
        TraceRunner.runSuite(
            probes,
            seam.adapters(),
            capture.clock,
            framePending = capture::framePending,
            excluded = seam.excludedClasses(),
            strict = strict,
            awaitIdle = seam::awaitIdle,
            scenarioFactory = factory,
          )
          .traces
      }
    return result.copy(exploreDurationMs = monotonicMillis() - t0)
  }

  /**
   * The exploration loop of [explore], from the screen [initialScreen] as it opens, running probe
   * suites with [runSuite] (named action lists in, the captures out; a probe that is the prefix or
   * duplicate of another may have no capture of its own).
   */
  fun exploreWith(
    initialScreen: CaptureResult,
    seamEditValues: List<String>,
    maxDepth: Int = DEFAULT_MAX_DEPTH,
    repsPerGroup: Int = DEFAULT_REPS_PER_GROUP,
    maxCommitActions: Int = DEFAULT_MAX_COMMIT_ACTIONS,
    scopeToMigrationTargets: Boolean = true,
    budget: ExplorationBudget = ExplorationBudget(),
    now: () -> Long = ::monotonicMillis,
    validValues: List<Pair<UiTarget, String>> = emptyList(),
    runSuite: (List<Pair<String, List<UiAction>>>) -> List<TraceCapture>,
  ): ExplorationResult {
    val started = now()
    var probesRun = 0
    var exhausted: String? = null
    val editTags = LinkedHashMap<String, String>()
    val analyze = { c: CaptureResult ->
      ScreenAnalysis(c, LinkedHashMap(editTags), scopeToMigrationTargets = scopeToMigrationTargets)
    }

    val rootAnalysis = analyze(initialScreen)
    var rootState = rootAnalysis.abstractState()
    var rh = rootState.hash
    val states = LinkedHashMap<String, ExploredState>()
    val screens = LinkedHashMap<String, ScreenAnalysis>()
    val edges = mutableListOf<ExploredEdge>()
    val edgeKeys = LinkedHashSet<Triple<String, String, String>>()
    val mismatches = mutableListOf<ReplayMismatch>()
    val decisions = mutableListOf<EditDecision>()
    val dragDecisions = mutableListOf<DragDecision>()

    states[rh] = ExploredState(rh, emptyList(), 0, rootState, "initial")
    screens[rh] = rootAnalysis

    var frontier = listOf(rh)
    val probedStates = LinkedHashSet<String>()
    // The probe actions that the budget left unrun in a state whose probes it cut off partway: only
    // these, not the actions that novelty never offered, are still unprobed there.
    val cutOff = LinkedHashMap<String, LinkedHashSet<UiAction>>()
    val seenClasses = LinkedHashSet<String>()
    seenClasses.addAll(rootAnalysis.noveltyKeys(repsPerGroup))
    val dictionaryValues = (EditValueDictionary.DEFAULT_VALUES + seamEditValues).distinct()
    val laterValues = (ScreenAnalysis.DEFAULT_EDIT_VALUES + seamEditValues).distinct()
    val dictionaryFields = LinkedHashSet<String>()
    // The state where each field got the dictionary: its first state in exploration order.
    val firstState = LinkedHashMap<String, String>()
    // InputType-derived constraint probe values added for each constrained field in its first
    // state; kept as leaf edges even when the legacy field filters them to the same abstract fill
    // state, so missing Compose character filtering is caught automatically.
    val fieldConstraints = LinkedHashMap<String, Set<String>>()

    /**
     * The response of [step] after [typed] was entered into [field], without what the typing
     * changes by itself ([ScreenAnalysis.responseKeyBeyondField]), plus the side effects.
     */
    fun responseBeyondField(step: StepCapture?, typed: String, field: String): String {
      if (step == null) return "NO_STEP"
      if (step.resolution != TargetResolution.RESOLVED) return "UNRESOLVED:${step.resolution}"
      val effects = mutableListOf<String>()
      for (e in step.sideEffects) {
        if (e.kind == Fact.CONNECTION) continue
        effects.add("${e.kind} ${ScreenAnalysis.maskTyped(e.value, listOf(typed))}")
      }
      val settled = step.settled ?: return "NOSETTLE|" + effects.joinToString(";")
      return analyze(settled).responseKeyBeyondField(listOf(typed), field) +
        "|" +
        effects.joinToString(";")
    }

    class RecordedEdge(
      val edge: ExploredEdge,
      val settled: CaptureResult?,
      val path: List<UiAction>,
    )
    val recordedEdges = ArrayList<RecordedEdge>()

    fun addEdge(
      e: ExploredEdge,
      settled: CaptureResult? = null,
      path: List<UiAction> = emptyList(),
    ) {
      if (edgeKeys.add(Triple(e.src, e.cls, e.dst))) {
        edges.add(e)
        // Only screens with editable fields can change hash when editTags grows; dropping settled
        // on non-editable edges prevents retaining hundreds of full CaptureResults during BFS.
        val rekeyable = settled?.takeIf { cap ->
          cap.state.aspects.any {
            it is AffordanceAspect && AffordanceAspect.Action.EDIT in it.actions
          }
        }
        recordedEdges.add(RecordedEdge(e, rekeyable, if (rekeyable != null) path else emptyList()))
      }
    }

    /** Adds the state [sc] reached by [path]; returns its hash when it is to be expanded. */
    fun addState(sc: ScreenAnalysis, path: List<UiAction>, forced: List<String>): String? {
      val st = sc.abstractState()
      if (st.hash in states) return null
      val classes = sc.noveltyKeys(repsPerGroup)
      val novel = (classes - seenClasses).toList()
      seenClasses.addAll(classes)
      val keys = if (forced.isNotEmpty()) forced + novel else novel
      states[st.hash] =
        ExploredState(st.hash, path, path.size, st, sc.describe(rootState), keys.take(8))
      screens[st.hash] = sc
      return if (keys.isNotEmpty()) st.hash else null
    }

    /**
     * Re-analyzes every discovered state and settled edge target under the current [editTags]
     * snapshot and updates stored hashes across [states], [screens], [edges], [decisions],
     * [dragDecisions], [mismatches], [firstState], [probedStates], [cutOff], and [newFrontier].
     */
    fun rekeyStates(newFrontier: MutableList<String>): Map<String, String> {
      val reanalyzed = LinkedHashMap<String, Pair<ScreenAnalysis, AbstractState>>()
      val remap = LinkedHashMap<String, String>()
      var anyChanged = false
      for (oldHash in states.keys) {
        val newSc = analyze(screens.getValue(oldHash).capture)
        val newSt = newSc.abstractState()
        reanalyzed[oldHash] = Pair(newSc, newSt)
        remap[oldHash] = newSt.hash
        if (newSt.hash != oldHash) anyChanged = true
      }
      if (!anyChanged) {
        for ((hash, pair) in reanalyzed) screens[hash] = pair.first
        return remap
      }
      rootState = reanalyzed.getValue(rh).second
      rh = rootState.hash

      val updatedStates = LinkedHashMap<String, ExploredState>()
      val updatedScreens = LinkedHashMap<String, ScreenAnalysis>()
      for ((oldHash, oldSt) in states) {
        val (newSc, newSt) = reanalyzed.getValue(oldHash)
        val newHash = newSt.hash
        seenClasses.addAll(newSc.noveltyKeys(repsPerGroup))
        val existing = updatedStates[newHash]
        when {
          existing == null -> {
            val desc = if (oldSt.depth == 0) "initial" else newSc.describe(rootState)
            updatedStates[newHash] = oldSt.copy(hash = newHash, state = newSt, description = desc)
            updatedScreens[newHash] = newSc
          }
          oldSt.novelKeys.isNotEmpty() -> {
            val mergedKeys = (existing.novelKeys + oldSt.novelKeys).distinct().take(8)
            updatedStates[newHash] = existing.copy(novelKeys = mergedKeys)
          }
        }
      }
      states.clear()
      states.putAll(updatedStates)
      screens.clear()
      screens.putAll(updatedScreens)

      val oldRecorded = ArrayList(recordedEdges)
      edges.clear()
      edgeKeys.clear()
      recordedEdges.clear()
      for (rec in oldRecorded) {
        val e = rec.edge
        val newSrc = remap[e.src] ?: e.src
        val newDst =
          if (rec.settled != null) {
            val dstSc = analyze(rec.settled)
            val dh = dstSc.abstractState().hash
            if (!e.endsTrace) {
              addState(dstSc, rec.path, emptyList())?.let { newFrontier.add(it) }
            }
            dh
          } else {
            remap[e.dst] ?: e.dst
          }
        addEdge(e.copy(src = newSrc, dst = newDst), rec.settled, rec.path)
      }

      val updatedDecisions = LinkedHashMap<Triple<String, String, String>, EditDecision>()
      for (d in decisions) {
        val mapped = d.copy(state = remap[d.state] ?: d.state)
        val key = Triple(mapped.state, mapped.field, mapped.value)
        val prev = updatedDecisions[key]
        if (prev == null || (!prev.kept && mapped.kept)) updatedDecisions[key] = mapped
      }
      decisions.clear()
      decisions.addAll(updatedDecisions.values)

      val updatedDrag = LinkedHashMap<Pair<String, String>, DragDecision>()
      for (d in dragDecisions) {
        val mapped = d.copy(state = remap[d.state] ?: d.state)
        val key = Pair(mapped.state, mapped.cls)
        val prev = updatedDrag[key]
        if (prev == null || (!prev.kept && mapped.kept)) updatedDrag[key] = mapped
      }
      dragDecisions.clear()
      dragDecisions.addAll(updatedDrag.values)

      val updatedMismatches = ArrayList<ReplayMismatch>(mismatches.size)
      for (m in mismatches) {
        val newExpected = remap[m.expected] ?: m.expected
        val newGot = remap[m.got] ?: m.got
        if (newExpected != newGot) {
          updatedMismatches.add(m.copy(expected = newExpected, got = newGot))
        }
      }
      mismatches.clear()
      mismatches.addAll(updatedMismatches)

      for (entry in firstState.entries) {
        remap[entry.value]?.let { entry.setValue(it) }
      }

      val mappedProbed = LinkedHashSet<String>()
      for (h in probedStates) mappedProbed.add(remap[h] ?: h)
      probedStates.clear()
      probedStates.addAll(mappedProbed)

      val mappedCutOff = LinkedHashMap<String, LinkedHashSet<UiAction>>()
      for ((h, left) in cutOff) {
        val mapped = remap[h] ?: h
        if (mapped in probedStates) continue
        val actions = mappedCutOff.getOrPut(mapped) { LinkedHashSet() }
        actions.addAll(left)
      }
      cutOff.clear()
      cutOff.putAll(mappedCutOff)

      val mappedFrontier =
        newFrontier.map { remap[it] ?: it }.filter { it !in probedStates }.distinct()
      newFrontier.clear()
      newFrontier.addAll(mappedFrontier)
      return remap
    }

    /**
     * Runs [probes] in batches within the budget. Returns the probes that ran; when the budget ran
     * out, [exhausted] says which and where, and the probes after it did not run.
     */
    fun runWithinBudget(
      probes: List<Pair<String, List<UiAction>>>,
      level: Int,
    ): Pair<List<Pair<String, List<UiAction>>>, List<TraceCapture>> {
      val ran = mutableListOf<Pair<String, List<UiAction>>>()
      val traces = mutableListOf<TraceCapture>()
      var i = 0
      while (i < probes.size && exhausted == null) {
        if (probesRun >= budget.maxProbes) {
          exhausted = "probe budget of ${budget.maxProbes} probes reached at level $level"
          break
        }
        if (now() - started >= budget.maxMillis) {
          exhausted = "time budget of ${budget.maxMillis / 1000} s reached at level $level"
          break
        }
        val n = minOf(PROBE_BATCH, probes.size - i, budget.maxProbes - probesRun)
        val batch = probes.subList(i, i + n)
        traces.addAll(runSuite(batch))
        ran.addAll(batch)
        probesRun += n
        i += n
      }
      return Pair(ran, traces)
    }

    fun run(all: List<Pair<String, List<UiAction>>>, level: Int): Map<String, ProbeView> {
      val (probes, traces) = runWithinBudget(all, level)
      val byName = traces.associateBy { it.name }
      val out = LinkedHashMap<String, ProbeView>()
      for ((name, actions) in probes) {
        var t = byName[name]
        if (t == null) {
          for (o in traces) {
            if (o.steps.size < actions.size) continue
            var prefix = true
            for ((i, a) in actions.withIndex()) {
              if (o.steps[i].action != a) {
                prefix = false
                break
              }
            }
            if (prefix) {
              t = o
              break
            }
          }
        }
        out[name] = ProbeView(t, actions.size)
      }
      return out
    }

    /** Records the edge of probe [p]; returns the reached state when it is new and expanded. */
    fun record(p: Probe, view: ProbeView, level: Int, endsTrace: Boolean = false): String? {
      val lastAction = p.actions.last()
      if (view.trace == null) {
        addEdge(ExploredEdge(p.src, "PRUNED", p.cls, p.label, lastAction, level))
        return null
      }
      val last = view.last
      if (last == null || last.resolution != TargetResolution.RESOLVED) {
        val resStr = last?.resolution?.name ?: "NO_STEPS"
        addEdge(ExploredEdge(p.src, "UNRESOLVED:$resStr", p.cls, p.label, lastAction, level))
        return null
      }
      val term =
        isTerminal(last.sideEffects)
          ?: last.settled?.let {
            if (leftMigrationTargets(initialScreen, it)) LEFT_MIGRATION_TARGETS else null
          }
      val effects =
        last.sideEffects
          .filter { it.kind != Fact.CONNECTION }
          .map { "${it.kind} ${it.value.take(60)}" }
      if (term != null) {
        addEdge(
          ExploredEdge(
            src = p.src,
            dst = TERMINAL,
            cls = p.cls,
            label = p.label,
            action = lastAction,
            level = level,
            terminalEffect = term,
            exception = edgeException(last.exception),
            sideEffects = effects,
          )
        )
        return null
      }
      val settled = last.settled
      if (settled == null) {
        addEdge(
          ExploredEdge(
            src = p.src,
            dst = "NOSETTLE",
            cls = p.cls,
            label = p.label,
            action = lastAction,
            level = level,
            exception = edgeException(last.exception),
          )
        )
        return null
      }
      val sc = analyze(settled)
      val dh = sc.abstractState().hash
      addEdge(
        ExploredEdge(
          src = p.src,
          dst = dh,
          cls = p.cls,
          label = p.label,
          action = lastAction,
          level = level,
          exception = edgeException(last.exception),
          sideEffects = effects,
          endsTrace = endsTrace,
        ),
        settled = settled,
        path = p.actions,
      )
      return if (endsTrace) null else addState(sc, p.actions, emptyList())
    }

    for (level in 1..maxDepth) {
      val probes = mutableListOf<Probe>()
      for (sh in frontier) {
        val sc = screens[sh] ?: continue
        val currentPath = states[sh]?.path.orEmpty()
        val valuesFor = { field: String ->
          val constraint = sc.inputConstraintOf(field)
          if (dictionaryFields.add(field)) {
            firstState[field] = sh
            if (constraint != null) {
              // Pure-invalid constraint probes are only sent when the field is empty: on a
              // non-empty field, View editableText.replace() clears existing text to "" whereas
              // idiomatic Compose reject-on-invalid guards preserve the previous non-empty value.
              val constraintVals =
                if (sc.isFieldEmpty(field)) EditValueDictionary.constraintValues(constraint)
                else emptyList()
              if (constraintVals.isNotEmpty()) {
                fieldConstraints[field] = constraintVals.toSet()
              }
              (listOf(EditValueDictionary.EMPTY, EditValueDictionary.DIGITS) +
                  constraintVals +
                  seamEditValues)
                .distinct()
            } else {
              dictionaryValues
            }
          } else if (constraint != null) {
            (listOf(EditValueDictionary.EMPTY, EditValueDictionary.DIGITS) + seamEditValues)
              .distinct()
          } else {
            laterValues
          }
        }
        for (offered in sc.actions(repsPerGroup, valuesFor)) {
          probes.add(
            Probe(
              "L${level}_${probes.size}",
              sh,
              offered.cls,
              offered.label,
              currentPath + listOf(offered.action),
              offered.field,
              offered.value,
              offered.kind,
            )
          )
        }
      }
      if (probes.isEmpty() || exhausted != null) break
      val views = run(probes.map { it.name to it.actions }, level)
      for (sh in frontier) {
        var ran = 0
        var unran = 0
        for (p in probes) {
          if (p.src != sh) continue
          if (p.name in views) ran++ else unran++
        }
        when {
          ran > 0 && unran == 0 -> probedStates.add(sh)
          ran > 0 -> {
            val left = cutOff.getOrPut(sh) { LinkedHashSet() }
            for (p in probes) {
              if (p.src == sh && p.name !in views) left.add(p.actions.last())
            }
          }
        }
      }

      val newFrontier = mutableListOf<String>()
      val editGroups = LinkedHashMap<Pair<String, String>, MutableList<Probe>>()
      for (p in probes) {
        // A probe that the budget did not run has no edge.
        val view = views[p.name] ?: continue
        // The replay check: the path of the probe must reach the state it was planned from.
        val prevSettled = view.prev?.settled
        if (prevSettled != null) {
          val got = analyze(prevSettled).abstractState().hash
          if (got != p.src) {
            mismatches.add(ReplayMismatch(p.name, p.src, got))
            continue
          }
        }
        if (p.field != null && p.value != null) {
          val editGroup = editGroups.getOrPut(Pair(p.src, p.field)) { mutableListOf() }
          editGroup.add(p)
          continue
        }
        if (p.kind == ActionKind.DRAG) {
          // A drag probe is kept only if the app reorders: the same rows in another order (a
          // scroll, which a press-and-move on a list that cannot be reordered gives, shows other
          // rows), or a side effect.
          val last = view.last
          val before = prevSettled?.let { analyze(it) } ?: screens.getValue(p.src)
          var responded = false
          if (last != null && last.resolution == TargetResolution.RESOLVED) {
            for (e in last.sideEffects) {
              if (e.kind != Fact.CONNECTION) responded = true
            }
            val settled = last.settled
            if (settled != null) {
              val was = before.rowContents()
              val now = analyze(settled).rowContents()
              if (ScreenAnalysis.reordered(was, now)) responded = true
            }
          }
          dragDecisions.add(DragDecision(p.src, p.cls, p.label, responded))
          if (!responded) continue
        }
        record(p, view, level)?.let { newFrontier.add(it) }
      }

      // Edit values: keep one value per response; check repeated responses after commit actions.
      val pending = mutableListOf<Pending>()
      val deferred = LinkedHashMap<String, List<UiAction>>()
      for ((key, group) in editGroups) {
        val (src, field) = key
        if (firstState[field] != src) {
          // A later state: the dictionary was decided where the field first appeared, with the
          // rest of the form valid. Here a value is kept only if the app answers it beyond the
          // field's own text (an error, a control enabled, a side effect); typing that only fills
          // or clears the field is not a new behavior, and keeping it multiplied the states of a
          // form by the fill states of its fields.
          val srcScreen = screens.getValue(src)
          val seen = LinkedHashMap<String, String>()
          for (p in group) {
            val v = p.editValue
            val view = views.getValue(p.name)
            val response = responseBeyondField(view.last, v, field)
            if (response == srcScreen.responseKeyBeyondField(listOf(v), field) + "|") {
              decisions.add(
                EditDecision(src, field, v, kept = false, reason = "changes only its own field")
              )
              continue
            }
            val rep = seen[response]
            if (rep != null) {
              decisions.add(
                EditDecision(src, field, v, kept = false, reason = "same response as ${quote(rep)}")
              )
              continue
            }
            seen[response] = v
            decisions.add(
              EditDecision(src, field, v, kept = true, reason = "new response beyond its own field")
            )
            record(p, view, level)?.let { newFrontier.add(it) }
          }
          continue
        }
        val values = group.map { it.editValue }
        val responses = group.map { responseOf(views.getValue(it.name).last, listOf(it.editValue)) }
        val reps = groupByResponse(values, responses)
        val srcScreen = screens.getValue(src)
        val fills = fillOthers(srcScreen, field, validValues)
        val base = states.getValue(src).path + fills
        val constraintVals = fieldConstraints[field].orEmpty()
        for ((i, p) in group.withIndex()) {
          val repValue = reps[i]
          if (repValue == null) {
            decisions.add(
              EditDecision(src, field, p.editValue, kept = true, reason = "new response")
            )
            record(p, views.getValue(p.name), level)?.let { newFrontier.add(it) }
            continue
          }
          if (p.editValue in constraintVals) {
            decisions.add(
              EditDecision(src, field, p.editValue, kept = true, reason = "input constraint probe")
            )
            record(p, views.getValue(p.name), level, endsTrace = true)
            continue
          }
          val rep = group[values.indexOf(repValue)]
          val repSettled = views.getValue(rep.name).last?.settled
          val commits =
            if (repSettled == null) emptyList()
            else commitActions(analyze(repSettled), maxCommitActions)
          if (commits.isEmpty()) {
            decisions.add(
              EditDecision(
                src,
                field,
                p.editValue,
                kept = false,
                reason = "same response as ${quote(repValue)}",
              )
            )
            continue
          }
          for ((j, c) in commits.withIndex()) {
            for (x in listOf(rep, p)) {
              val name = "D${level}_${x.name}_$j"
              deferred[name] = base + listOf(x.actions.last(), c.action)
            }
          }
          pending.add(Pending(p, rep, base.size, commits.map { it.label }, commits.map { it.cls }))
        }
      }
      if (deferred.isEmpty()) {
        frontier = newFrontier
        continue
      }
      val dviews = run(deferred.entries.map { it.key to it.value }, level)
      val distinguished = ArrayList<Pair<Pending, Int>>()
      var tagsAdded = false
      for (pd in pending) {
        val p = pd.probe
        val v = p.editValue
        val r = pd.rep.editValue
        var distinguishing = -1
        var unchecked = false
        for (j in pd.commits.indices) {
          val repView = dviews["D${level}_${pd.rep.name}_$j"]
          val view = dviews["D${level}_${p.name}_$j"]
          if (repView == null || view == null) {
            // The budget ran out before this commit was checked.
            unchecked = true
            break
          }
          // The fills are masked too: their value may be the representative's.
          val repMasks = listOf(r, EditValueDictionary.VALID) + validValues.map { it.second }
          val masks = listOf(v, EditValueDictionary.VALID) + validValues.map { it.second }
          val repKey = responseOf(repView.prev, repMasks) + ">" + responseOf(repView.last, repMasks)
          val key = responseOf(view.prev, masks) + ">" + responseOf(view.last, masks)
          if (repKey != key) {
            distinguishing = j
            break
          }
        }
        if (distinguishing < 0) {
          val reason =
            if (unchecked) {
              "not checked: $exhausted"
            } else {
              "same response as ${quote(r)}, also after ${pd.commits.size} commit actions"
            }
          decisions.add(EditDecision(p.src, p.editField, v, kept = false, reason = reason))
          continue
        }
        val commit = pd.commits[distinguishing]
        decisions.add(
          EditDecision(p.src, p.editField, v, kept = true, reason = "differs after $commit")
        )
        val tagKey = ScreenAnalysis.editTagKey(p.editField, v)
        val tagVal = ScreenAnalysis.editValueTag(v)
        if (editTags.put(tagKey, tagVal) != tagVal) tagsAdded = true
        distinguished.add(Pair(pd, distinguishing))
      }
      val remap = if (tagsAdded) rekeyStates(newFrontier) else emptyMap()
      for ((pd, distinguishing) in distinguished) {
        val p = pd.probe
        val commit = pd.commits[distinguishing]
        val baseSrc = remap[p.src] ?: p.src
        // The edges where the difference was observed, for the value and for the representative
        // (the other outcome of the same decision, e.g. the login a valid value gives where the
        // value gives an error): the fills, the value, and the commit action whose response
        // differs. The states after the value and after the commit are expanded: the second is
        // the app's response.
        for (x in listOf(p, pd.rep)) {
          val xv = x.editValue
          val name = "D${level}_${x.name}_$distinguishing"
          val view = dviews.getValue(name)
          val actions = deferred.getValue(name)
          val pathLen = p.actions.size - 1
          var src = baseSrc
          for (k in pathLen..pd.base + 1) {
            val step = view.step(k) ?: break
            if (step.resolution != TargetResolution.RESOLVED || step.action != actions[k]) break
            val term =
              isTerminal(step.sideEffects)
                ?: step.settled?.let {
                  if (leftMigrationTargets(initialScreen, it)) LEFT_MIGRATION_TARGETS else null
                }
            val settled = step.settled
            val isValue = k == pd.base
            val isCommit = k == pd.base + 1
            val cls =
              when {
                isValue -> x.cls
                isCommit -> pd.commitClasses[distinguishing]
                else -> screens[src]?.classifyStep(actions[k]) ?: fillClass(actions[k])
              }
            val label =
              when {
                isValue -> x.label
                isCommit -> commit
                else -> "set_text:valid (fill)"
              }
            if (term != null || settled == null) {
              val dst = if (term != null) TERMINAL else "NOSETTLE"
              addEdge(ExploredEdge(src, dst, cls, label, actions[k], level, terminalEffect = term))
              break
            }
            val sc = analyze(settled)
            val dh = sc.abstractState().hash
            val stepPath = actions.subList(0, k + 1)
            addEdge(
              ExploredEdge(src, dh, cls, label, actions[k], level),
              settled = settled,
              path = stepPath,
            )
            val forced =
              when {
                isValue -> listOf("edit value ${quote(xv)} differs after $commit")
                isCommit -> listOf("response to edit value ${quote(xv)} after $commit")
                else -> emptyList()
              }
            addState(sc, stepPath, forced)?.let { newFrontier.add(it) }
            src = dh
          }
        }
      }
      frontier = newFrontier
    }

    // What the states that no probe started from offer (not expanded by novelty, past the depth
    // limit, or cut by the budget), and, of a state whose probes the budget cut off partway, the
    // probe actions it left unrun: the path coverage mode ends traces with these actions. Edits
    // and drags are probes with a decision of their own, so they are left out.
    val unprobed = mutableListOf<ExploredEdge>()
    for ((h, st) in states) {
      if (h in probedStates) continue
      val sc = screens[h] ?: continue
      val left = cutOff[h]
      for (o in sc.actions(repsPerGroup) { emptyList() }) {
        if (o.kind.isSetText || o.kind == ActionKind.DRAG) continue
        if (left != null && o.action !in left) continue
        unprobed.add(ExploredEdge(h, UNPROBED, o.cls, o.label, o.action, st.depth + 1))
      }
    }

    return ExplorationResult(
      rootHash = rh,
      states = states,
      edges = edges,
      exploreDurationMs = 0,
      editTags = editTags,
      replayMismatches = mismatches,
      editDecisions = decisions,
      dragDecisions = dragDecisions,
      budgetExhausted = exhausted,
      unprobed = unprobed,
    )
  }

  /** The values of the seam's first input case: the valid values of the fields it names. */
  fun validValuesOf(seam: VerifierSeam): List<Pair<UiTarget, String>> {
    val first = InputCase.byName(seam.inputCases()).values.firstOrNull() ?: return emptyList()
    return first.values.toList()
  }

  /** Every value of the seam's input cases, tried as edit values like the seam's own. */
  fun caseValuesOf(seam: VerifierSeam): List<String> =
    InputCase.byName(seam.inputCases()).values.flatMap { it.values.values }

  private fun quote(v: String): String = ScreenAnalysis.jsonEscape(v.take(24))

  private fun fillClass(action: UiAction): String {
    val t = ScreenAnalysis.targetOf(action) ?: return "fill"
    return "${ScreenAnalysis.targetJson(t)} set_text:valid"
  }
}

/** Milliseconds of a monotonic clock, for budgets and durations (never the wall clock). */
internal fun monotonicMillis(): Long = System.nanoTime() / 1_000_000L
