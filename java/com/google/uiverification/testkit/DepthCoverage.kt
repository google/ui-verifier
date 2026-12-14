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

import com.google.uiverification.aspect.SwipeDirection
import com.google.uiverification.aspect.TargetResolution
import com.google.uiverification.aspect.TraceCapture
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.diff.DepthBucket
import com.google.uiverification.diff.DepthPair
import com.google.uiverification.diff.DepthPolicyReport
import com.google.uiverification.diff.ExcludedPair
import com.google.uiverification.diff.ScreenAnalysis
import java.util.ArrayDeque
import kotlin.math.ceil

/**
 * What hand-written traces exercise of an exploration graph ([DepthCoverage.scoreHand]).
 *
 * @property pairs the (state, action) pairs exercised, by state hash and action class.
 * @property transitions the state transitions taken (`src -> dst`, two states of the graph).
 * @property terminals the terminal edges taken, by state hash and action class.
 * @property notes the steps that could not be scored, and why.
 * @property steps for each trace by name, what each step scored: its pair (or terminal edge) and
 *   transition, for [DepthCoverage.scoreLike].
 */
data class HandScore(
  val pairs: Set<Pair<String, String>>,
  val transitions: Set<Pair<String, String>>,
  val terminals: Set<Pair<String, String>>,
  val notes: List<String>,
  val steps: Map<String, List<ScoredStep>> = emptyMap(),
)

/** What one step of a hand-written trace scored ([HandScore.steps]); all null when nothing. */
data class ScoredStep(
  val pair: Pair<String, String>? = null,
  val terminal: Pair<String, String>? = null,
  val transition: Pair<String, String>? = null,
)

/**
 * The traces of [SynthesisMode.DEPTH] and what they are planned to exercise.
 *
 * @property reservedTraces the hand-written and input-case traces of the profile, which count
 *   toward [traceCap].
 * @property steps for each trace, the indices of its steps into [DepthCoverage.edgesOf].
 * @property edgeTraceIndices the indices into [steps] of the traces added for state transitions
 *   (the top-up); [edgeTraces] are their names.
 * @property tracePairs for each trace by name, the pair each step exercises, for [evaluate].
 */
data class DepthPlan(
  val traceCap: Int,
  val reservedTraces: Int,
  val autoBudget: Int,
  val d3: List<DepthPair>,
  val d4: List<DepthPair>,
  val excluded: List<ExcludedPair>,
  val steps: List<List<Int>>,
  val edgeTraceIndices: Set<Int> = emptySet(),
  val tracePairs: Map<String, List<DepthPair?>> = emptyMap(),
  val edgeTraces: Set<String> = emptySet(),
  val plannedD3: Int = 0,
  val plannedD4: Int = 0,
) {
  /**
   * The policy report of one profile from its captured [traces] and their replay check
   * ([validations], from [AutoTraceValidation.check] against the exploration's predictions): step
   * `i` of an auto trace exercises its planned pair when the step resolved and every earlier step
   * reached the predicted state, so that the step acted on the planned state. Hand-written traces
   * are not counted (their states are not checked against the exploration graph). [tracesTotal] is
   * every trace of the profile.
   */
  fun evaluate(
    traces: List<TraceCapture>,
    validations: List<TraceValidation>,
    tracesTotal: Int,
  ): DepthPolicyReport {
    val byName = validations.associateBy { it.name }
    val exercised = LinkedHashSet<DepthPair>()
    var edgeAdded = 0
    for (t in traces) {
      val planned = tracePairs[t.name] ?: continue
      val v = byName[t.name] ?: continue
      if (t.name in edgeTraces) edgeAdded++
      val firstMismatch = v.mismatchedSteps.minOrNull() ?: Int.MAX_VALUE
      val resolvedUpTo = minOf(v.unresolvedStep ?: Int.MAX_VALUE, t.steps.size)
      for ((i, p) in planned.withIndex()) {
        if (i >= resolvedUpTo || i > firstMismatch) break
        if (p != null) exercised.add(p)
      }
    }
    val d3Bucket = bucket(DepthCoverage.D3_DEPTH_LIMIT, d3, exercised)
    val d4Bucket = bucket(DepthCoverage.D4_DEPTH_LIMIT, d4, exercised)
    val notes = mutableListOf<String>()
    if (reservedTraces >= traceCap) {
      notes.add(
        "the $reservedTraces hand-written and input-case traces leave no room for auto traces" +
          " under the cap"
      )
    }
    when {
      plannedD3 < d3.size -> {
        notes.add(
          "the $autoBudget auto traces within the cap of $traceCap reach only $plannedD3 of the" +
            " ${d3.size} depth<=3 pairs: flag the screen for review, or raise the cap with" +
            " -D${SynthesisOptions.MAX_TRACES_PROPERTY}=<n> (or VerifierSeam.maxAutoTraces)"
        )
      }
      d3Bucket.exercised < d3.size -> {
        notes.add(
          "${d3.size - d3Bucket.exercised} depth<=3 pairs were planned but not exercised: a step" +
            " did not resolve or reached another state than exploration predicted" +
            " (exploration.json, validations)"
        )
      }
    }
    val d4Need = DepthCoverage.d4Required(d4.size)
    when {
      plannedD4 < d4Need -> {
        notes.add(
          "the $autoBudget auto traces within the cap of $traceCap reach only $plannedD4 of the" +
            " ${d4.size} depth<=4 pairs (need $d4Need): flag the screen for review, or raise the" +
            " cap with -D${SynthesisOptions.MAX_TRACES_PROPERTY}=<n> (or" +
            " VerifierSeam.maxAutoTraces)"
        )
      }
      !d4Bucket.satisfied -> {
        notes.add(
          "only ${d4Bucket.exercised} of ${d4.size} depth<=4 pairs were exercised (need $d4Need):" +
            " a step did not resolve or reached another state than exploration predicted" +
            " (exploration.json, validations)"
        )
      }
    }
    return DepthPolicyReport(
      d3 = d3Bucket,
      d4 = d4Bucket,
      edgeTracesAdded = edgeAdded,
      tracesTotal = tracesTotal,
      traceCap = traceCap,
      autoTraceBudget = autoBudget,
      notes = notes,
    )
  }

  /** The bucket of the pairs at states of depth `0..<[depthLimit]` given the [exercised] ones. */
  fun bucket(depthLimit: Int, pairs: List<DepthPair>, exercised: Set<DepthPair>): DepthBucket {
    val missing = pairs.filter { it !in exercised }
    return DepthBucket(
      maxStateDepth = depthLimit - 1,
      discovered = pairs.size,
      exercised = pairs.size - missing.size,
      required =
        if (depthLimit <= DepthCoverage.D3_DEPTH_LIMIT) 1.0 else DepthCoverage.D4_MIN_FRACTION,
      excluded = excluded.filter { it.pair.depth < depthLimit },
      missing = missing,
    )
  }

  /**
   * The policy report of a profile whose traces are all hand-written
   * ([VerifierCapture.COVERAGE_EXPLORE_PROPERTY]): [score] is what they exercise, [handTraces]
   * their names; this plan holds the traces still needed ([suggestedFile]). [cappedBeforeCut] is
   * whether the pre-check plan already fell short of [d3] under [traceCap]; [cappedD4BeforeCut] is
   * the counterpart for [d4].
   */
  fun evaluateHand(
    score: HandScore,
    handTraces: List<String>,
    suggestedFile: String?,
    cappedBeforeCut: Boolean = plannedD3 < d3.size,
    cappedD4BeforeCut: Boolean = plannedD4 < DepthCoverage.d4Required(d4.size),
  ): DepthPolicyReport {
    val exercised = LinkedHashSet<DepthPair>()
    for (p in d4) {
      if (Pair(p.state, p.cls) in score.pairs) {
        exercised.add(p)
      }
    }
    val d3Bucket = bucket(DepthCoverage.D3_DEPTH_LIMIT, d3, exercised)
    val d4Bucket = bucket(DepthCoverage.D4_DEPTH_LIMIT, d4, exercised)
    val notes = mutableListOf<String>()
    if (steps.isNotEmpty() && suggestedFile != null) {
      notes.add(
        "${steps.size} suggested traces (${edgeTraceIndices.size} for state transitions) in" +
          " $suggestedFile: paste them into the seam's traces() unchanged"
      )
    }
    when {
      plannedD3 < d3.size && cappedBeforeCut -> {
        notes.add(
          "even with the suggested traces only $plannedD3 of the ${d3.size} depth<=3 pairs fit" +
            " within $traceCap traces (${handTraces.size} hand-written): flag the screen for" +
            " review, or raise the cap with -D${SynthesisOptions.MAX_TRACES_PROPERTY}=<n> (or" +
            " VerifierSeam.maxAutoTraces)"
        )
      }
      plannedD3 < d3.size -> {
        notes.add(
          "after the replay check, the suggested traces reach only $plannedD3 of the" +
            " ${d3.size} depth<=3 pairs (${d3.size - plannedD3} lost to cut steps)"
        )
      }
    }
    val d4Need = DepthCoverage.d4Required(d4.size)
    when {
      plannedD4 < d4Need && cappedD4BeforeCut -> {
        notes.add(
          "even with the suggested traces only $plannedD4 of the ${d4.size} depth<=4 pairs (need" +
            " $d4Need) fit within $traceCap traces (${handTraces.size} hand-written): flag the" +
            " screen for review, or raise the cap with" +
            " -D${SynthesisOptions.MAX_TRACES_PROPERTY}=<n> (or VerifierSeam.maxAutoTraces)"
        )
      }
      plannedD4 < d4Need -> {
        notes.add(
          "after the replay check, the suggested traces reach only $plannedD4 of the" +
            " ${d4.size} depth<=4 pairs (need $d4Need; ${d4Need - plannedD4} short due to cut steps)"
        )
      }
    }
    for (n in score.notes.take(MAX_NOTES)) notes.add(n)
    if (score.notes.size > MAX_NOTES) {
      notes.add("... ${score.notes.size - MAX_NOTES} more unscored steps")
    }
    var edgeTraces = 0
    for (n in handTraces) if (n.startsWith(SuggestedTraces.EDGE_PREFIX)) edgeTraces++
    return DepthPolicyReport(
      d3 = d3Bucket,
      d4 = d4Bucket,
      edgeTracesAdded = edgeTraces,
      tracesTotal = handTraces.size,
      traceCap = traceCap,
      autoTraceBudget = autoBudget,
      notes = notes,
      suggestedTraces = steps.size,
      suggestedEdgeTraces = edgeTraceIndices.size,
      suggestedFile = suggestedFile,
    )
  }

  private companion object {
    const val MAX_NOTES = 10
  }
}

/**
 * The depth coverage policy of auto trace synthesis ([SynthesisMode.DEPTH],
 * docs/trace_synthesis.md, "Depth coverage policy"):
 *
 * 1. The depth of an abstract state is the fewest actions that reach it from the opened screen
 *    (depth 0) in the exploration graph. A pair is (abstract state, action offered there): every
 *    probed edge and every action of a state exploration did not probe.
 * 2. **depth<=3**: every pair at a state of depth 0..2 (every action prefix of at most 3 steps) is
 *    exercised.
 * 3. **depth<=4**: at least half of the pairs at states of depth 0..3 are exercised.
 * 4. Only when both hold and the cap leaves room, up to [EDGE_TOP_UP] more traces (configurable:
 *    [VerifierSeam.edgeTopUpTraces], `-Dui_verification.edge_top_up`) take state transitions (`src
 *    -> dst`, two different states) that no trace takes yet.
 * 5. A profile runs at most [TRACE_CAP] traces in all (configurable: [VerifierSeam.maxAutoTraces],
 *    `-Dui_verification.max_traces`): the hand-written and input-case traces count, so the auto
 *    traces get what is left.
 *
 * A pair whose action cannot be executed (its target did not resolve during exploration) or ends
 * the screen (a terminal edge: it leaves the app or the migrated part) is left out of the
 * denominators and listed with the reason. Nothing else is left out. A trace that ends where a
 * terminal edge is offered and not yet taken takes it as its last step, at no trace cost, so that
 * the effects of leaving the screen (an intent, a result) are still compared.
 *
 * Traces are built greedily, deterministically (ties on edge order): each starts at the opened
 * screen, walks (by the fewest steps, preferring untaken target edges) to the nearest state with a
 * target not yet exercised, takes it, and chains on until no target is reachable within the trace
 * length. Within a state a self-loop goes first; a step whose result exploration did not record (an
 * unprobed action, a probe that did not settle) and a scroll that loops back end the trace.
 */
object DepthCoverage {
  /** The default cap on all the traces of a profile ([SynthesisOptions.maxTraces]). */
  const val TRACE_CAP = 80

  /** The default edge top-up ([SynthesisOptions.edgeTopUp]). */
  const val EDGE_TOP_UP = 20

  /** Exclusive state-depth limit for the `depth<=3` full-coverage bucket (states `0..<3`). */
  const val D3_DEPTH_LIMIT = 3

  /** Exclusive state-depth limit for the `depth<=4` half-coverage bucket (states `0..<4`). */
  const val D4_DEPTH_LIMIT = 4

  /** Minimum fraction of pairs required in the `depth<=4` bucket. */
  const val D4_MIN_FRACTION = 0.5

  private const val FRACTION_EPSILON = 1e-9

  /** Minimum number of `depth<=4` pairs required out of [total] to satisfy [D4_MIN_FRACTION]. */
  internal fun d4Required(total: Int): Int = ceil(D4_MIN_FRACTION * total - FRACTION_EPSILON).toInt()
  private const val TERMINAL = TraceExplorer.TERMINAL
  private const val UNRESOLVED_PREFIX = "UNRESOLVED:"

  /** The steps a depth plan indexes: the edges of the graph, then the unprobed actions. */
  fun edgesOf(exploration: ExplorationResult): List<ExploredEdge> =
    exploration.edges + exploration.unprobed

  /** The fewest steps from the opened screen to each state over the edges between states. */
  fun stateDepths(exploration: ExplorationResult): Map<String, Int> {
    val out = LinkedHashMap<String, MutableList<String>>()
    for (e in exploration.edges) {
      if (e.src in exploration.states && e.dst in exploration.states && !e.endsTrace) {
        val list = out.getOrPut(e.src) { mutableListOf() }
        list.add(e.dst)
      }
    }
    val depth = LinkedHashMap<String, Int>()
    if (exploration.rootHash !in exploration.states) return depth
    depth[exploration.rootHash] = 0
    val dq = ArrayDeque<String>()
    dq.add(exploration.rootHash)
    while (dq.isNotEmpty()) {
      val s = dq.removeFirst()
      val d = depth[s] ?: continue
      for (n in out[s].orEmpty()) {
        if (n in depth) continue
        depth[n] = d + 1
        dq.add(n)
      }
    }
    return depth
  }

  /** Why the edge cannot count in a denominator, or null. */
  private fun exclusion(e: ExploredEdge): String? =
    when {
      e.dst == TERMINAL -> "terminal: ${e.terminalEffect ?: "leaves the screen"}"
      e.dst.startsWith(UNRESOLVED_PREFIX) -> {
        val reason = e.dst.removePrefix(UNRESOLVED_PREFIX)
        "not actionable: the target did not resolve during exploration ($reason)"
      }
      else -> null
    }

  private fun isScroll(action: UiAction): Boolean =
    action is UiAction.Swipe &&
      (action.direction == SwipeDirection.UP || action.direction == SwipeDirection.DOWN)

  /**
   * The depth plan of [exploration]: auto traces within `cap - reservedTraces`, each at most
   * [maxLen] steps, with at most [edgeTopUp] traces of the edge top-up. What [already] exercised
   * (the hand-written traces of a coverage exploration) is not planned again, and [edgeTracesSoFar]
   * edge traces of the top-up already exist.
   */
  fun plan(
    exploration: ExplorationResult,
    maxLen: Int = TraceSynthesizer.DEFAULT_MAX_LEN,
    reservedTraces: Int = 0,
    cap: Int = TRACE_CAP,
    already: HandScore? = null,
    edgeTracesSoFar: Int = 0,
    edgeTopUp: Int = EDGE_TOP_UP,
  ): DepthPlan {
    require(cap > 0 && edgeTopUp >= 0) { "Bad cap $cap or edge top-up $edgeTopUp" }
    val traceCap = cap
    val budget = maxOf(0, traceCap - reservedTraces)
    val states = exploration.states
    val all = edgesOf(exploration)
    val depth = stateDepths(exploration)

    // Pairs at states of depth <= 3: one per (state, action class), executable if any of its edges
    // is (several edges share a pair: the fill steps of an edit probe, a probe repeated).
    val pairOf = MutableList<DepthPair?>(all.size) { null }
    val pairs = LinkedHashMap<Pair<String, String>, DepthPair>()
    val executable = LinkedHashSet<DepthPair>()
    val firstReason = LinkedHashMap<DepthPair, String>()
    for ((i, e) in all.withIndex()) {
      val d = depth[e.src] ?: continue
      if (d >= D4_DEPTH_LIMIT) continue
      val p =
        pairs.getOrPut(Pair(e.src, e.cls)) {
          DepthPair(
            state = e.src,
            cls = e.cls,
            label = e.label,
            stateDescription = states[e.src]?.description ?: e.src,
            depth = d,
          )
        }
      val why = exclusion(e)
      when {
        why == null -> {
          pairOf[i] = p
          executable.add(p)
        }
        p !in firstReason -> firstReason[p] = why
      }
    }
    val excluded = mutableListOf<ExcludedPair>()
    for (p in pairs.values) {
      if (p !in executable) excluded.add(ExcludedPair(p, firstReason.getValue(p)))
    }
    val d3 = executable.filter { it.depth < D3_DEPTH_LIMIT }
    val d4 = executable.toList()

    val outEdges = LinkedHashMap<String, MutableList<Int>>()
    for ((i, e) in all.withIndex()) {
      val list = outEdges.getOrPut(e.src) { mutableListOf() }
      list.add(i)
    }
    fun walks(i: Int) = all[i].dst in states && !all[i].endsTrace
    fun isScrollLoop(i: Int) = all[i].dst == all[i].src && isScroll(all[i].action)

    val takenPairs = LinkedHashSet<DepthPair>()
    val takenTransitions = LinkedHashSet<Pair<String, String>>()
    val takenTerminals = LinkedHashSet<Pair<String, String>>()
    val plannedSteps = mutableListOf<List<Int>>()
    val edgeTraceIndices = LinkedHashSet<Int>()
    if (already != null) {
      takenPairs.addAll(executable.filter { Pair(it.state, it.cls) in already.pairs })
      takenTransitions.addAll(already.transitions)
      takenTerminals.addAll(already.terminals)
    }

    fun take(i: Int) {
      pairOf[i]?.let { takenPairs.add(it) }
      val e = all[i]
      if (e.dst in states && e.dst != e.src) takenTransitions.add(Pair(e.src, e.dst))
      if (e.dst == TERMINAL) takenTerminals.add(Pair(e.src, e.cls))
    }

    // Nearest state from [cur] (fewest walking steps) with a target edge, within [room] steps
    // including the target. Untaken targets are walked through first, then edge order.
    fun nearest(cur: String, room: Int, isTarget: (Int) -> Boolean): Pair<List<Int>, String>? {
      val dq = ArrayDeque<Pair<String, List<Int>>>()
      dq.add(Pair(cur, emptyList()))
      val seen = LinkedHashSet<String>()
      seen.add(cur)
      while (dq.isNotEmpty()) {
        val (s, path) = dq.removeFirst()
        if (path.size + 1 > room) continue
        val outgoing = outEdges[s].orEmpty()
        var has = false
        for (i in outgoing) {
          if (isTarget(i)) {
            has = true
            break
          }
        }
        if (has) return Pair(path, s)
        val sorted =
          outgoing.sortedWith(
            Comparator { a, b ->
              val c = isTarget(b).compareTo(isTarget(a))
              if (c != 0) c else a.compareTo(b)
            }
          )
        for (i in sorted) {
          if (!walks(i) || all[i].dst in seen) continue
          seen.add(all[i].dst)
          dq.add(Pair(all[i].dst, path + listOf(i)))
        }
      }
      return null
    }

    // Chains one trace over [isTarget]; returns false when no target is reachable.
    fun chainOne(isTarget: (Int) -> Boolean): Boolean {
      var cur = exploration.rootHash
      val steps = mutableListOf<Int>()
      var open = true
      while (true) {
        val (path, s) = nearest(cur, maxLen - steps.size, isTarget) ?: break
        for (i in path) {
          steps.add(i)
          take(i)
        }
        // Lower rank is preferred: keep chaining in the same state (0) or another walked state (1)
        // before ending on a non-walking action (2) or a boundary scroll loop (3).
        val rank = { i: Int ->
          when {
            isScrollLoop(i) -> 3
            walks(i) && all[i].dst == s -> 0
            walks(i) -> 1
            else -> 2
          }
        }
        val cand =
          outEdges[s]
            .orEmpty()
            .filter { isTarget(it) }
            .sortedWith(
              Comparator { a, b ->
                val c = rank(a).compareTo(rank(b))
                if (c != 0) c else a.compareTo(b)
              }
            )
        if (cand.isEmpty()) break
        val chosen = cand[0]
        steps.add(chosen)
        take(chosen)
        cur = all[chosen].dst
        if (rank(chosen) >= 2) {
          open = false
          break
        }
      }
      if (steps.isEmpty()) return false
      // A terminal edge offered where the trace ends, not yet taken: one more step, no more traces.
      if (open && steps.size < maxLen && cur in states) {
        for (i in outEdges[cur].orEmpty()) {
          val e = all[i]
          if (e.dst == TERMINAL && Pair(e.src, e.cls) !in takenTerminals) {
            steps.add(i)
            take(i)
            break
          }
        }
      }
      plannedSteps.add(steps)
      return true
    }

    // 1. depth<=3: every pair at states of depth 0..2.
    val d3Set = d3.toSet()
    while (plannedSteps.size < budget) {
      if (!chainOne { i -> pairOf[i]?.let { it in d3Set && it !in takenPairs } == true }) break
    }
    val d3Done = d3.all { it in takenPairs }
    // 2. depth<=4: pairs at states of depth 3 until half of depth 0..3 is exercised.
    val d4Need = d4Required(d4.size)
    fun d4Taken() = d4.count { it in takenPairs }
    if (d3Done) {
      while (plannedSteps.size < budget && d4Taken() < d4Need) {
        if (
          !chainOne { i ->
            pairOf[i]?.let { it.depth == D4_DEPTH_LIMIT - 1 && it !in takenPairs } == true
          }
        ) {
          break
        }
      }
    }
    // 3. State transitions no trace takes, only once both targets are met.
    if (d3Done && d4Taken() >= d4Need) {
      var added = 0
      while (added + edgeTracesSoFar < edgeTopUp && plannedSteps.size < budget) {
        val ok = chainOne { i ->
          val e = all[i]
          e.dst in states && e.dst != e.src && Pair(e.src, e.dst) !in takenTransitions
        }
        if (!ok) break
        edgeTraceIndices.add(plannedSteps.size - 1)
        added++
      }
    }

    return DepthPlan(
      traceCap = traceCap,
      reservedTraces = reservedTraces,
      autoBudget = budget,
      d3 = d3,
      d4 = d4,
      excluded = excluded,
      steps = plannedSteps,
      edgeTraceIndices = edgeTraceIndices,
      plannedD3 = d3.count { it in takenPairs },
      plannedD4 = d4Taken(),
    )
  }

  /** [plan] with its traces named [names] (one per trace, in order). */
  fun named(plan: DepthPlan, exploration: ExplorationResult, names: List<String>): DepthPlan {
    val all = edgesOf(exploration)
    val byKey = plan.d4.associateBy { Pair(it.state, it.cls) }
    val tracePairs = LinkedHashMap<String, List<DepthPair?>>()
    val edgeTraces = LinkedHashSet<String>()
    for ((k, st) in plan.steps.withIndex()) {
      val stepPairs = mutableListOf<DepthPair?>()
      for (i in st) {
        val e = all[i]
        stepPairs.add(if (exclusion(e) == null) byKey[Pair(e.src, e.cls)] else null)
      }
      tracePairs[names[k]] = stepPairs
      if (k in plan.edgeTraceIndices) edgeTraces.add(names[k])
    }
    return plan.copy(tracePairs = tracePairs, edgeTraces = edgeTraces)
  }

  /**
   * Returns [plan] trimmed after [SuggestedTraceCheck] kept the first `keptLengths[k]` steps of
   * each planned trace `k` (`0` when trace `k` was dropped), recomputing [DepthPlan.steps],
   * [DepthPlan.edgeTraceIndices], [DepthPlan.plannedD3], and [DepthPlan.plannedD4] over [already]
   * and the kept steps.
   */
  fun trimPlan(
    plan: DepthPlan,
    exploration: ExplorationResult,
    already: HandScore? = null,
    keptLengths: List<Int>,
  ): DepthPlan {
    require(keptLengths.size == plan.steps.size) {
      "Expected ${plan.steps.size} trace lengths, got ${keptLengths.size}"
    }
    val all = edgesOf(exploration)
    val byKey = plan.d4.associateBy { Pair(it.state, it.cls) }
    val takenPairs = LinkedHashSet<DepthPair>()
    if (already != null) {
      for (p in plan.d4) {
        if (Pair(p.state, p.cls) in already.pairs) takenPairs.add(p)
      }
    }
    val trimmedSteps = ArrayList<List<Int>>()
    val trimmedEdgeIndices = LinkedHashSet<Int>()
    for ((k, st) in plan.steps.withIndex()) {
      val len = keptLengths[k]
      if (len <= 0) continue
      val prefix = st.take(len)
      if (k in plan.edgeTraceIndices) trimmedEdgeIndices.add(trimmedSteps.size)
      trimmedSteps.add(prefix)
      for (edgeIdx in prefix) {
        val e = all[edgeIdx]
        if (exclusion(e) == null) {
          byKey[Pair(e.src, e.cls)]?.let { takenPairs.add(it) }
        }
      }
    }
    return plan.copy(
      steps = trimmedSteps,
      edgeTraceIndices = trimmedEdgeIndices,
      plannedD3 = plan.d3.count { it in takenPairs },
      plannedD4 = plan.d4.count { it in takenPairs },
    )
  }

  /**
   * What [traces] (hand-written: any actions, any names) exercise of [exploration]: each step is
   * scored by the abstract state it acts on, as observed (the hash of the screen before the step,
   * with the exploration's edit tags), and by its action: the edge of that state with the same
   * action, or else with the same action class ([ScreenAnalysis.classifyStep]). A step on a state
   * that exploration did not find, or with an action that the state does not offer in the graph,
   * scores nothing and is noted (an abstraction mismatch, or a path beyond the explored depth); the
   * following steps are still scored by their own states.
   */
  fun scoreHand(exploration: ExplorationResult, traces: List<TraceCapture>): HandScore {
    val states = exploration.states
    val outEdges = LinkedHashMap<String, MutableList<ExploredEdge>>()
    for (e in edgesOf(exploration)) {
      val list = outEdges.getOrPut(e.src) { mutableListOf() }
      list.add(e)
    }
    val pairs = LinkedHashSet<Pair<String, String>>()
    val transitions = LinkedHashSet<Pair<String, String>>()
    val terminals = LinkedHashSet<Pair<String, String>>()
    val notes = mutableListOf<String>()
    val scored = LinkedHashMap<String, List<ScoredStep>>()
    for (t in traces) {
      val tSteps = mutableListOf<ScoredStep>()
      scored[t.name] = tSteps
      var screen = t.initial
      var analysis = ScreenAnalysis(screen, exploration.editTags)
      var cur = analysis.abstractState().hash
      for ((i, step) in t.steps.withIndex()) {
        if (step.resolution != TargetResolution.RESOLVED) {
          notes.add("${t.name} step $i: target ${step.resolution}, not scored")
          break
        }
        val outcome = AutoTraceValidation.outcome(step, exploration.editTags, t.initial)
        var stepPair: Pair<String, String>? = null
        var stepTerminal: Pair<String, String>? = null
        var stepTransition: Pair<String, String>? = null
        if (cur !in states) {
          notes.add(
            "${t.name} step $i: acts on a state exploration did not find (abstraction mismatch" +
              " or beyond the explored depth)"
          )
        } else {
          val out = outEdges[cur].orEmpty()
          var match = out.filter { it.action == step.action }
          if (match.isEmpty()) {
            val cls = analysis.classifyStep(step.action)
            match = out.filter { it.cls == cls }
          }
          if (match.isEmpty()) {
            notes.add(
              "${t.name} step $i: ${step.action} is not an action exploration found in state" +
                " ${states[cur]?.description ?: cur}"
            )
          } else {
            val e = match.firstOrNull { it.dst == outcome } ?: match.first()
            if (e.dst == TERMINAL) {
              stepTerminal = Pair(e.src, e.cls)
            } else {
              stepPair = Pair(e.src, e.cls)
            }
            if (outcome in states && outcome != cur) stepTransition = Pair(cur, outcome)
          }
        }
        stepPair?.let { pairs.add(it) }
        stepTerminal?.let { terminals.add(it) }
        stepTransition?.let { transitions.add(it) }
        tSteps.add(ScoredStep(stepPair, stepTerminal, stepTransition))
        val settled = step.settled
        if (outcome == TERMINAL || settled == null) break
        screen = settled
        analysis = ScreenAnalysis(screen, exploration.editTags)
        cur = analysis.abstractState().hash
      }
    }
    return HandScore(pairs, transitions, terminals, notes, scored)
  }

  /**
   * The score of [traces], the same hand-written traces replayed under another profile, by
   * correspondence with [explored], their score under the explored profile: step `i` of a trace
   * scores what it scored there when steps `0..i` resolved here too, or did not apply here (a
   * scroll whose content fits on this profile, [TargetResolution.NOT_APPLICABLE], which is noted).
   * The abstract states of another layout differ (a tablet shows more rows), so they are not
   * compared; what the profile must show is that the same interactions run on it.
   */
  fun scoreLike(explored: HandScore, traces: List<TraceCapture>, profileName: String): HandScore {
    val pairs = LinkedHashSet<Pair<String, String>>()
    val transitions = LinkedHashSet<Pair<String, String>>()
    val terminals = LinkedHashSet<Pair<String, String>>()
    val notes = mutableListOf<String>()
    val scored = LinkedHashMap<String, List<ScoredStep>>()
    for (t in traces) {
      val there = explored.steps[t.name] ?: continue
      val here = mutableListOf<ScoredStep>()
      scored[t.name] = here
      for ((i, s) in there.withIndex()) {
        val step = t.steps.getOrNull(i)
        if (step == null || !step.ranAsWritten) {
          notes.add(
            "${t.name} step $i: ${step?.resolution ?: "not run"} under $profileName, scored on" +
              " the explored profile"
          )
          break
        }
        if (step.resolution == TargetResolution.NOT_APPLICABLE) {
          notes.add(
            "${t.name} step $i: not applicable under $profileName (its content does not scroll)"
          )
        }
        s.pair?.let { pairs.add(it) }
        s.terminal?.let { terminals.add(it) }
        s.transition?.let { transitions.add(it) }
        here.add(s)
      }
    }
    return HandScore(pairs, transitions, terminals, notes, scored)
  }

  /**
   * The prediction of a step for [AutoTraceValidation]: none when exploration recorded no state.
   */
  fun expectedOf(e: ExploredEdge): String = if (e.dst == "PRUNED") TraceExplorer.UNPROBED else e.dst
}
