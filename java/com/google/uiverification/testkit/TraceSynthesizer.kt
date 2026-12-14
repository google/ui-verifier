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
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.diff.TraceCoverage
import com.google.uiverification.testkit.TraceExplorer.TERMINAL
import java.util.ArrayDeque
import java.util.Locale

/**
 * Result of trace synthesis, containing chained traces and individual tree traces.
 *
 * @property expected for each chained trace, by name, the outcome exploration recorded for each
 *   step (an abstract state hash, [TERMINAL], [TraceExplorer.UNPROBED], or `NOSETTLE`): the
 *   prediction that [AutoTraceValidation] checks on the legacy capture.
 */
data class SynthesizedTraceResult(
  val chained: List<UiTrace>,
  val tree: List<UiTrace>,
  val expected: Map<String, List<String>> = emptyMap(),
  val pathCoverage: PathCoverage? = null,
  val depthPlan: DepthPlan? = null,
)

/** What the synthesized traces cover (docs/trace_synthesis.md, "Coverage modes"). */
enum class SynthesisMode {
  /**
   * The depth coverage policy ([DepthCoverage], the default): every action prefix of at most 3
   * steps, at least half of those of 4 steps, then up to [SynthesisOptions.edgeTopUp] traces for
   * untaken state transitions, all within [SynthesisOptions.maxTraces] traces per profile (by
   * default [DepthCoverage.EDGE_TOP_UP] and [DepthCoverage.TRACE_CAP]).
   */
  DEPTH,

  /** Each required edge once: every novelty key, gesture, and terminal effect (no trace budget). */
  EDGES,

  /**
   * [EDGES], then every edge, round trips, actions of unprobed states, and gesture pairs, within a
   * trace budget ([SynthesisOptions.maxTraces]).
   */
  PATHS,
}

/**
 * The synthesis mode and trace budget of one capture.
 *
 * @property maxTraces the most auto traces [SynthesisMode.PATHS] synthesizes (the edge cover is
 *   always kept whole, even when it alone is larger); `null` is [DEFAULT_PATH_MAX_TRACES]. The edge
 *   cover of [SynthesisMode.EDGES] has no budget. In [SynthesisMode.DEPTH] it is the cap on all the
 *   traces of a profile; `null` is [DepthCoverage.TRACE_CAP].
 * @property reservedTraces the hand-written and input-case traces of the profile, which count
 *   toward the cap of [SynthesisMode.DEPTH].
 * @property edgeTopUp the most traces [SynthesisMode.DEPTH] adds for untaken state transitions once
 *   its coverage targets are met (0: none); `null` is [DepthCoverage.EDGE_TOP_UP].
 */
data class SynthesisOptions(
  val mode: SynthesisMode = SynthesisMode.DEPTH,
  val maxTraces: Int? = null,
  val reservedTraces: Int = 0,
  val edgeTopUp: Int? = null,
) {
  init {
    require(maxTraces == null || maxTraces > 0) { "maxTraces must be positive: $maxTraces" }
    require(reservedTraces >= 0) { "reservedTraces must not be negative: $reservedTraces" }
    require(edgeTopUp == null || edgeTopUp >= 0) { "edgeTopUp must not be negative: $edgeTopUp" }
  }

  /** The cap on all the traces of a profile in [SynthesisMode.DEPTH]. */
  fun depthTraceCap(): Int = maxTraces ?: DepthCoverage.TRACE_CAP

  /** The edge top-up of [SynthesisMode.DEPTH]. */
  fun depthEdgeTopUp(): Int = edgeTopUp ?: DepthCoverage.EDGE_TOP_UP

  /** The auto trace budget in effect. */
  fun effectiveMaxTraces(): Int =
    when (mode) {
      SynthesisMode.EDGES -> Int.MAX_VALUE
      SynthesisMode.PATHS -> maxTraces ?: DEFAULT_PATH_MAX_TRACES
      SynthesisMode.DEPTH -> maxOf(0, depthTraceCap() - reservedTraces)
    }

  companion object {
    const val DEFAULT_PATH_MAX_TRACES = 80

    /** System property that selects the mode: `depth`, `edges`, or `paths`. */
    const val MODE_PROPERTY = "ui_verification.synthesis"

    /** Environment variable that selects the mode when [MODE_PROPERTY] is not set. */
    const val MODE_ENV = "UI_VERIFICATION_SYNTHESIS"

    /** System property with the trace budget of [SynthesisMode.PATHS]. */
    const val MAX_TRACES_PROPERTY = "ui_verification.max_traces"

    /** Environment variable with the trace budget when [MAX_TRACES_PROPERTY] is not set. */
    const val MAX_TRACES_ENV = "UI_VERIFICATION_MAX_TRACES"

    /** System property with the edge top-up of [SynthesisMode.DEPTH]. */
    const val EDGE_TOP_UP_PROPERTY = "ui_verification.edge_top_up"

    /** Environment variable with the edge top-up when [EDGE_TOP_UP_PROPERTY] is not set. */
    const val EDGE_TOP_UP_ENV = "UI_VERIFICATION_EDGE_TOP_UP"

    /**
     * The options of [seam] ([VerifierSeam.traceSynthesis], [VerifierSeam.maxAutoTraces],
     * [VerifierSeam.edgeTopUpTraces]), each overridden by its system property, or else its
     * environment variable.
     */
    fun of(
      seam: VerifierSeam,
      property: (String) -> String? = System::getProperty,
      env: (String) -> String? = System::getenv,
    ): SynthesisOptions {
      val mode = (property(MODE_PROPERTY) ?: env(MODE_ENV))?.trim()?.takeIf { it.isNotEmpty() }
      val max =
        (property(MAX_TRACES_PROPERTY) ?: env(MAX_TRACES_ENV))?.trim()?.takeIf { it.isNotEmpty() }
      val topUp =
        (property(EDGE_TOP_UP_PROPERTY) ?: env(EDGE_TOP_UP_ENV))?.trim()?.takeIf { it.isNotEmpty() }
      return SynthesisOptions(
        mode =
          mode?.let {
            requireNotNull(
              SynthesisMode.entries.firstOrNull { m -> m.name.equals(it, ignoreCase = true) }
            ) {
              "Bad $MODE_PROPERTY '$it' (depth, edges, or paths)"
            }
          } ?: seam.traceSynthesis,
        maxTraces =
          max?.let { requireNotNull(it.toIntOrNull()) { "Bad $MAX_TRACES_PROPERTY '$it'" } }
            ?: seam.maxAutoTraces,
        edgeTopUp =
          topUp?.let { requireNotNull(it.toIntOrNull()) { "Bad $EDGE_TOP_UP_PROPERTY '$it'" } }
            ?: seam.edgeTopUpTraces,
      )
    }
  }
}

/**
 * The coverage of [SynthesisMode.PATHS]: each target as (covered, total) by the synthesized traces
 * (before the legacy replay check, which may drop a trace whose step does not resolve).
 *
 * @property uncovered every target no trace covers, for the coverage report.
 */
data class PathCoverage(
  val maxTraces: Int,
  val traces: Int,
  val edges: Covered,
  val roundTrips: Covered,
  val unprobed: Covered,
  val pairs: Covered,
  val uncovered: List<String>,
  /** The longest trace that synthesis chained, in steps. */
  val maxLen: Int = TraceSynthesizer.DEFAULT_MAX_LEN,
) {
  /** How many of [total] targets the traces cover; written `covered/total`. */
  data class Covered(val covered: Int, val total: Int) {
    override fun toString(): String = "$covered/$total"
  }

  /** Report lines for the capture's coverage report. */
  fun summaryLines(maxListed: Int = 20): List<String> {
    val out = mutableListOf<String>()
    out.add(
      "path coverage (synthesis mode paths, $traces of at most $maxTraces auto traces): " +
        "edges $edges, round trips $roundTrips, unprobed actions $unprobed, gesture pairs $pairs"
    )
    if (uncovered.isNotEmpty()) {
      if (traces >= maxTraces) {
        out.add(
          "the trace budget ran out with ${uncovered.size} targets uncovered; raise it with " +
            "-D${SynthesisOptions.MAX_TRACES_PROPERTY}=<n> (or VerifierSeam.maxAutoTraces)"
        )
      } else {
        out.add("${uncovered.size} targets are not reachable within $maxLen steps")
      }
      for (u in uncovered.take(maxListed)) out.add("  uncovered $u")
      if (uncovered.size > maxListed) {
        out.add("  ... ${uncovered.size - maxListed} more (exploration.json)")
      }
    }
    return out
  }
}

/**
 * Synthesizes a small set of interaction traces covering all required edges in an
 * [ExplorationResult]: every edge out of the opened screen; into expanded states, the shallowest
 * edge for each novelty key and for each gesture; the shallowest terminal edge per gesture and
 * effect; and the shallowest edge per gesture into a leaf state.
 *
 * Implements greedy chaining (not a minimum cover): each trace starts at the root state, repeatedly
 * finds the nearest state with an uncovered required edge using breadth-first search (preferring
 * uncovered edges on the way), takes that edge, and chains until a terminal edge or [maxLen] is
 * reached. Among the uncovered edges of a state, a self-loop is taken first, then an edge into an
 * expanded state, then into a leaf state, then a terminal edge, so that retry flows (edit, submit,
 * edit again) stay in one trace. A scroll that loops back to its state comes last and ends the
 * trace: it moves the content under the finger without changing the abstract state, so a step after
 * it acts on a screen exploration never probed (a target scrolled away, a row that is now another),
 * and a step that does not resolve there drops the whole trace with the edges it covers. Ties break
 * on edge order, so the result is deterministic.
 */
object TraceSynthesizer {

  const val DEFAULT_MAX_LEN = 10

  /**
   * The rank of a scroll that stays on its state: chained last, and the trace ends after it, since
   * the rows it scrolls into view are not part of the state.
   */
  private const val SCROLL_SELF_LOOP_RANK = 4

  /** The edit value tag of an action class, other than `empty` ([gestureKey]). */
  private val NON_EMPTY_EDIT_VALUE = Regex(""" set_text:(?!empty$)\S+$""")

  /** Whether [action] scrolls content: a swipe up or down of a scrollable container. */
  private fun isScroll(action: UiAction): Boolean =
    action is UiAction.Swipe &&
      (action.direction == SwipeDirection.UP || action.direction == SwipeDirection.DOWN)

  /** Action class with the row icon variant, target index, and edit value dropped (one gesture). */
  fun gestureKey(cls: String): String =
    TraceCoverage.gestureKey(cls).replace(NON_EMPTY_EDIT_VALUE, " set_text:valid")

  /**
   * The path targets of [SynthesisMode.PATHS], added to [chained] (indices into [all]; the edge
   * cover and every remaining edge are already in it) in this order until [limit] traces exist:
   *
   * 1. **Round trips**: for each edge `r` from a state `S` back to a shallower state `P` (an undo,
   *    a cancel, a back that closes what an action opened), and for each gesture that leads from
   *    `P` into `S`, that gesture immediately followed by `r`. The abstraction merges the states
   *    that different gestures reach (a row closed by its button and the same row swiped away look
   *    the same), so the edge cover takes `r` after one of those gestures only; a migrated screen
   *    that keeps state per gesture (the offset of a swipe, a dismissed flag of the item) restores
   *    something else after the others.
   * 2. **Unprobed actions**: each action a state offers that exploration did not probe (a state
   *    that novelty did not expand, or one at the depth limit), as the last step of a trace that
   *    walks there by the shortest path: the state-specific gaps of the coverage report.
   * 3. **Gesture pairs**: every other pair of a gesture into a state (one per source and gesture)
   *    and an edge out of it, chained from the opened screen.
   *
   * Pairs that a trace already takes are not repeated. Returns what is covered and what is not.
   */
  private fun pathCover(
    exploration: ExplorationResult,
    valid: List<ExploredEdge>,
    all: List<ExploredEdge>,
    maxLen: Int,
    limit: Int,
    chained: MutableList<List<Int>>,
  ): PathCoverage {
    val states = exploration.states
    fun depth(s: String) = states[s]?.depth ?: Int.MAX_VALUE
    // Key for an (into, out) edge pair: (source of the gesture, gesture, index of the out edge).
    fun key(into: Int, out: Int) = Triple(valid[into].src, gestureKey(valid[into].cls), out)
    val roundTrips = LinkedHashMap<Triple<String, String, Int>, Pair<Int, Int>>()
    val otherPairs = LinkedHashMap<Triple<String, String, Int>, Pair<Int, Int>>()
    val outOf = LinkedHashMap<String, MutableList<Int>>()
    val walk = LinkedHashMap<String, MutableList<Int>>()
    for ((i, e) in valid.withIndex()) {
      val srcEdges = outOf.getOrPut(e.src) { mutableListOf() }
      srcEdges.add(i)
      if (e.dst in states && !e.endsTrace) {
        val walkEdges = walk.getOrPut(e.src) { mutableListOf() }
        walkEdges.add(i)
      }
    }
    for ((i, into) in valid.withIndex()) {
      if (into.dst !in states || into.dst == into.src || into.endsTrace) continue
      for (o in outOf[into.dst].orEmpty()) {
        val out = valid[o]
        if (out.dst == out.src && isScroll(out.action)) continue
        val k = key(i, o)
        val target =
          if (out.dst in states && depth(out.dst) < depth(into.dst)) roundTrips else otherPairs
        if (k !in roundTrips && k !in otherPairs) target[k] = Pair(i, o)
      }
    }
    val unprobed = (valid.size until all.size).toList()

    fun takenPairs(): Set<Triple<String, String, Int>> {
      val out = LinkedHashSet<Triple<String, String, Int>>()
      for (t in chained) {
        for (k in 1 until t.size) {
          val a = t[k - 1]
          val b = t[k]
          if (a < valid.size && b < valid.size && valid[a].dst == valid[b].src) out.add(key(a, b))
        }
      }
      return out
    }

    // Shortest path (breadth first over non-terminal edges) from [from] to a state that [wanted]
    // accepts, leaving room for [room] more steps within maxLen after [used] steps.
    fun pathTo(
      from: String,
      used: Int,
      room: Int,
      wanted: (String) -> Boolean,
    ): Pair<List<Int>, String>? {
      val dq = ArrayDeque<Pair<String, List<Int>>>()
      dq.add(Pair(from, emptyList()))
      val seen = LinkedHashSet<String>()
      seen.add(from)
      while (dq.isNotEmpty()) {
        val (s, path) = dq.removeFirst()
        if (used + path.size + room > maxLen) continue
        if (wanted(s)) return Pair(path, s)
        for (i in walk[s].orEmpty()) {
          val d = valid[i].dst
          if (d in seen) continue
          seen.add(d)
          dq.add(Pair(d, path + listOf(i)))
        }
      }
      return null
    }

    fun chainPairs(target: LinkedHashMap<Triple<String, String, Int>, Pair<Int, Int>>) {
      target.keys.removeAll(takenPairs())
      while (target.isNotEmpty() && chained.size < limit) {
        var cur = exploration.rootHash
        val steps = mutableListOf<Int>()
        while (true) {
          val startsAt = { s: String -> target.values.firstOrNull { valid[it.first].src == s } }
          val (path, s) = pathTo(cur, steps.size, 2) { startsAt(it) != null } ?: break
          steps.addAll(path)
          val (into, out) = startsAt(s) ?: break
          steps.add(into)
          steps.add(out)
          target.remove(key(into, out))
          if (valid[out].dst !in states || valid[out].endsTrace) break
          cur = valid[out].dst
        }
        if (steps.isEmpty()) break
        chained.add(steps)
        target.keys.removeAll(takenPairs())
      }
    }

    chainPairs(LinkedHashMap(roundTrips))
    val takenUnprobed = LinkedHashSet<Int>()
    for (t in chained) {
      for (i in t) {
        if (i >= valid.size) takenUnprobed.add(i)
      }
    }
    for (u in unprobed) {
      if (chained.size >= limit) break
      if (u in takenUnprobed) continue
      val (path, _) = pathTo(exploration.rootHash, 0, 1) { it == all[u].src } ?: continue
      chained.add(path + listOf(u))
      takenUnprobed.add(u)
    }
    chainPairs(LinkedHashMap(otherPairs))

    val takenEdges = LinkedHashSet<Int>()
    for (t in chained) {
      takenEdges.addAll(t)
    }
    val taken = takenPairs()
    fun where(s: String) = states[s]?.description ?: s
    val uncovered = mutableListOf<String>()
    for (i in valid.indices) {
      if (i !in takenEdges) {
        uncovered.add("edge: ${valid[i].label} in state: ${where(valid[i].src)}")
      }
    }
    for ((k, p) in roundTrips) {
      if (k !in taken) {
        uncovered.add("round trip: ${valid[p.first].label} then ${valid[p.second].label}")
      }
    }
    for (u in unprobed) {
      if (u !in takenEdges) {
        uncovered.add("unprobed: ${all[u].label} in state: ${where(all[u].src)}")
      }
    }
    for ((k, p) in otherPairs) {
      if (k !in taken) {
        uncovered.add("pair: ${valid[p.first].label} then ${valid[p.second].label}")
      }
    }
    return PathCoverage(
      maxTraces = limit,
      traces = chained.size,
      edges = PathCoverage.Covered(valid.indices.count { it in takenEdges }, valid.size),
      roundTrips = PathCoverage.Covered(roundTrips.keys.count { it in taken }, roundTrips.size),
      unprobed = PathCoverage.Covered(unprobed.count { it in takenEdges }, unprobed.size),
      pairs = PathCoverage.Covered(otherPairs.keys.count { it in taken }, otherPairs.size),
      uncovered = uncovered,
      maxLen = maxLen,
    )
  }

  /**
   * Synthesizes interaction traces: in [SynthesisMode.DEPTH] those of the depth coverage policy
   * ([DepthCoverage.plan]) within the cap of [options]; otherwise covering all required edges in
   * [exploration] and, in [SynthesisMode.PATHS], the path targets of [pathCover] within the trace
   * budget of [options].
   *
   * @param exploration the transition graph from [TraceExplorer].
   * @param maxLen maximum number of steps chained into a single trace.
   * @param options the synthesis mode and trace budget; the default is the depth policy.
   */
  fun cover(
    exploration: ExplorationResult,
    maxLen: Int = DEFAULT_MAX_LEN,
    options: SynthesisOptions = SynthesisOptions(),
  ): SynthesizedTraceResult {
    val states = exploration.states
    val edges = exploration.edges
    val valid = edges.filter { it.dst in states || it.dst == TERMINAL || it.endsTrace }

    // Best terminal edge per (cls, terminalEffect), from shallowest state
    val bestTerminal = LinkedHashMap<Pair<String, String?>, Int>()
    for ((i, e) in valid.withIndex()) {
      if (e.dst == TERMINAL) {
        val key = Pair(e.cls, e.terminalEffect)
        val existingIdx = bestTerminal[key]
        val curDepth = states[e.src]?.depth ?: 0
        val existingDepth =
          if (existingIdx != null) states[valid[existingIdx].src]?.depth ?: 0 else Int.MAX_VALUE
        if (existingIdx == null || curDepth < existingDepth) {
          bestTerminal[key] = i
        }
      }
    }

    val expanded = states.filter { it.value.depth == 0 || it.value.novelKeys.isNotEmpty() }.keys
    val leafBest = LinkedHashMap<String, Int>()
    for ((i, e) in valid.withIndex()) {
      val srcDepth = states[e.src]?.depth ?: 0
      if (e.dst != TERMINAL && e.dst !in expanded && srcDepth > 0) {
        val key = gestureKey(e.cls)
        val existingIdx = leafBest[key]
        val existingDepth =
          if (existingIdx != null) states[valid[existingIdx].src]?.depth ?: 0 else Int.MAX_VALUE
        if (existingIdx == null || srcDepth < existingDepth) {
          leafBest[key] = i
        }
      }
    }

    // Into expanded states, each novelty key once and each gesture once: the shallowest edge into
    // an expanded state that has the key, and, for a gesture no required edge has yet, the
    // shallowest edge of the gesture that leads into an expanded state. Every edge into every
    // expanded state multiplied the traces of a form by
    // the ways of reaching its states (a 12-field form fixture: 732 edges, 180 traces).
    val novelBest = LinkedHashMap<String, Int>()
    val gestureBest = LinkedHashMap<String, Int>()
    fun keepShallowest(map: LinkedHashMap<String, Int>, key: String, i: Int) {
      val existing = map[key]
      val newDepth = states[valid[i].src]?.depth ?: 0
      val existingDepth = if (existing == null) null else states[valid[existing].src]?.depth ?: 0
      if (existingDepth == null || newDepth < existingDepth) map[key] = i
    }
    val required = LinkedHashSet<Int>()
    for ((i, e) in valid.withIndex()) {
      if (e.dst == TERMINAL) continue
      if (e.endsTrace) {
        required.add(i)
        continue
      }
      val srcDepth = states[e.src]?.depth ?: 0
      if (srcDepth == 0) {
        required.add(i)
        continue
      }
      if (e.dst !in expanded) continue
      for (k in states[e.dst]?.novelKeys.orEmpty()) keepShallowest(novelBest, k, i)
      keepShallowest(gestureBest, gestureKey(e.cls), i)
    }
    required.addAll(novelBest.values)
    val coveredGestures = LinkedHashSet<String>()
    for (i in required) coveredGestures.add(gestureKey(valid[i].cls))
    for ((g, i) in gestureBest) {
      if (g !in coveredGestures) required.add(i)
    }
    required.addAll(bestTerminal.values)
    required.addAll(leafBest.values)

    val outEdges = LinkedHashMap<String, MutableList<Int>>()
    for ((i, e) in valid.withIndex()) {
      val srcEdges = outEdges.getOrPut(e.src) { mutableListOf() }
      srcEdges.add(i)
    }

    val uncovered = LinkedHashSet<Int>()
    uncovered.addAll(required)

    fun nearest(cur: String, budget: Int): Pair<List<Int>, String>? {
      val dq = ArrayDeque<Pair<String, List<Int>>>()
      dq.add(Pair(cur, emptyList()))
      val seen = LinkedHashSet<String>()
      seen.add(cur)
      while (dq.isNotEmpty()) {
        val (s, path) = dq.removeFirst()
        if (path.size + 1 > budget) continue
        val outgoing = outEdges[s].orEmpty()
        var hasUncovered = false
        for (idx in outgoing) {
          if (idx in uncovered) {
            hasUncovered = true
            break
          }
        }
        if (hasUncovered) return Pair(path, s)

        val sortedOutgoing =
          outgoing.sortedWith(
            Comparator { a, b ->
              val aCovered = a !in uncovered
              val bCovered = b !in uncovered
              val covCmp = aCovered.compareTo(bCovered)
              if (covCmp != 0) covCmp else a.compareTo(b)
            }
          )
        for (i in sortedOutgoing) {
          val e = valid[i]
          if (e.dst == TERMINAL || e.endsTrace || e.dst in seen) continue
          seen.add(e.dst)
          dq.add(Pair(e.dst, path + listOf(i)))
        }
      }
      return null
    }

    val chainedTraces = mutableListOf<List<Int>>()
    // Chains traces over the edges in [uncovered] until none is reachable or [limit] traces exist.
    fun chainEdges(limit: Int) {
      while (uncovered.isNotEmpty() && chainedTraces.size < limit) {
        var cur = exploration.rootHash
        val steps = mutableListOf<Int>()
        while (true) {
          val r = nearest(cur, maxLen - steps.size) ?: break
          val (path, s) = r
          steps.addAll(path)
          for (i in path) uncovered.remove(i)

          val rank = { i: Int ->
            val e = valid[i]
            when {
              e.endsTrace || (e.dst == s && isScroll(e.action)) -> SCROLL_SELF_LOOP_RANK
              e.dst == s -> 0
              e.dst in expanded -> 1
              e.dst != TERMINAL -> 2
              else -> 3
            }
          }
          val cand =
            outEdges[s]
              .orEmpty()
              .filter { it in uncovered }
              .sortedWith(
                Comparator { a, b ->
                  val rankCmp = rank(a).compareTo(rank(b))
                  if (rankCmp != 0) rankCmp else a.compareTo(b)
                }
              )
          if (cand.isEmpty()) break
          val chosen = cand[0]
          steps.add(chosen)
          uncovered.remove(chosen)
          if (valid[chosen].dst == TERMINAL) break
          if (rank(chosen) == SCROLL_SELF_LOOP_RANK) break
          cur = valid[chosen].dst
        }
        if (steps.isEmpty()) break
        chainedTraces.add(steps)
      }
    }
    chainEdges(Int.MAX_VALUE)

    // Indices below valid.size are edges of the graph; the others are actions offered in states
    // that exploration never probed (ExplorationResult.unprobed), each the last step of its trace.
    val all = valid + exploration.unprobed
    var pathCoverage: PathCoverage? = null
    if (options.mode == SynthesisMode.PATHS) {
      val limit = options.effectiveMaxTraces()
      // Cover every edge of the graph first, then extend to edge pairs in pathCover.
      uncovered.clear()
      for (i in valid.indices) uncovered.add(i)
      for (t in chainedTraces) uncovered.removeAll(t.toSet())
      chainEdges(limit)
      pathCoverage = pathCover(exploration, valid, all, maxLen, limit, chainedTraces)
    }

    val namedChained = mutableListOf<UiTrace>()
    val expected = LinkedHashMap<String, List<String>>()
    var depthPlan: DepthPlan? = null
    if (options.mode == SynthesisMode.DEPTH) {
      val plan =
        DepthCoverage.plan(
          exploration,
          maxLen,
          options.reservedTraces,
          options.depthTraceCap(),
          edgeTopUp = options.depthEdgeTopUp(),
        )
      val steps = DepthCoverage.edgesOf(exploration)
      val names = mutableListOf<String>()
      for ((k, st) in plan.steps.withIndex()) {
        val name = "auto_" + String.format(Locale.ROOT, "%02d", k)
        names.add(name)
        namedChained.add(UiTrace(name, st.map { steps[it].action }))
        expected[name] = st.map { DepthCoverage.expectedOf(steps[it]) }
      }
      depthPlan = DepthCoverage.named(plan, exploration, names)
    } else {
      for ((k, st) in chainedTraces.withIndex()) {
        val actions = st.map { all[it].action }
        val name = "auto_" + String.format(Locale.ROOT, "%02d", k)
        namedChained.add(UiTrace(name, actions))
        expected[name] = st.map { all[it].dst }
      }
    }

    // Tree variant: root path + edge for each required edge, with prefixes pruned
    val treeCandidates = mutableListOf<List<UiAction>>()
    for (i in required) {
      val e = valid[i]
      val srcPath = states[e.src]?.path.orEmpty()
      treeCandidates.add(srcPath + listOf(e.action))
    }

    val treeKept = mutableListOf<List<UiAction>>()
    for ((i, t) in treeCandidates.withIndex()) {
      var isPrefix = false
      for ((j, o) in treeCandidates.withIndex()) {
        if (j != i && o.size > t.size && o.take(t.size) == t) {
          isPrefix = true
          break
        }
      }
      if (isPrefix || t in treeKept) continue
      treeKept.add(t)
    }

    val namedTree = mutableListOf<UiTrace>()
    for ((k, t) in treeKept.withIndex()) {
      val name = "tree_" + String.format(Locale.ROOT, "%03d", k)
      namedTree.add(UiTrace(name, t))
    }

    return SynthesizedTraceResult(
      chained = namedChained,
      tree = namedTree,
      expected = expected,
      pathCoverage = pathCoverage,
      depthPlan = depthPlan,
    )
  }
}
