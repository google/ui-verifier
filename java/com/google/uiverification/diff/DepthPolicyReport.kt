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

import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * One (abstract state, action) pair of the depth coverage policy (docs/trace_synthesis.md, "Depth
 * coverage policy").
 *
 * @property state the hash of the abstract state that offers the action.
 * @property cls the action class.
 * @property label human-readable label of the action in reports.
 * @property stateDescription human-readable summary of [state] relative to the opening screen.
 * @property depth the fewest actions from the opened screen to [state] in the exploration graph.
 */
data class DepthPair(
  val state: String,
  val cls: String,
  val label: String,
  val stateDescription: String,
  val depth: Int,
) {
  /** One line for the reports. */
  fun describe(): String = "$label in state: $stateDescription (depth $depth)"
}

/**
 * A pair left out of the denominator, and why: the action cannot be executed, or it is terminal.
 */
data class ExcludedPair(val pair: DepthPair, val reason: String)

/**
 * The coverage of the pairs offered at the states of depth 0 to [maxStateDepth]: every action
 * prefix of at most `maxStateDepth + 1` steps.
 *
 * @property maxStateDepth the deepest state depth included in this bucket (0-indexed from opening).
 * @property discovered the pairs of the denominator ([excluded] left out).
 * @property exercised the pairs of [discovered] that a captured trace executed as planned.
 * @property required the fraction of [discovered] that must be exercised.
 * @property excluded pairs offered at states up to [maxStateDepth] left out of the denominator.
 * @property missing pairs of [discovered] that were not exercised.
 */
data class DepthBucket(
  val maxStateDepth: Int,
  val discovered: Int,
  val exercised: Int,
  val required: Double,
  val excluded: List<ExcludedPair>,
  val missing: List<DepthPair>,
) {
  /** Whether [exercised] reaches [required] of [discovered]; an empty denominator is satisfied. */
  val satisfied: Boolean
    get() = discovered == 0 || exercised >= ceil(required * discovered - FRACTION_EPSILON).toInt()

  /** Percentage of [discovered] pairs exercised (rounded, or `100` when [discovered] is `0`). */
  val percent: Int
    get() = if (discovered > 0) (exercised * 100.0 / discovered).roundToInt() else 100

  private companion object {
    /** Tolerance avoiding upward rounding when `required * discovered` is an exact integer. */
    const val FRACTION_EPSILON = 1e-9
  }
}

/**
 * The depth coverage policy of one profile: [d3] (pairs at states of depth 0..2) must be fully
 * exercised, [d4] (depth 0..3) at least half, and the profile runs at most [traceCap] traces.
 *
 * @property d3 coverage bucket for states of depth 0..2 (prefixes of at most 3 steps).
 * @property d4 coverage bucket for states of depth 0..3 (prefixes of at most 4 steps).
 * @property edgeTracesAdded the auto traces added, after both coverage targets were met, to take
 *   state transitions no other trace takes.
 * @property tracesTotal every trace of the profile: hand-written, input cases, and auto traces.
 * @property traceCap maximum total traces allowed for the profile under the policy.
 * @property autoTraceBudget maximum auto traces available after subtracting reserved traces.
 * @property notes why the policy is not satisfied, or what limits it.
 * @property suggestedTraces in a coverage exploration (all traces hand-written), the traces the
 *   policy still needs, written as seam Kotlin to [suggestedFile]; `null` otherwise.
 * @property suggestedEdgeTraces how many of [suggestedTraces] are edge-transition top-up traces.
 * @property suggestedFile relative path to the generated suggested-traces Kotlin file, if written.
 */
data class DepthPolicyReport(
  val d3: DepthBucket,
  val d4: DepthBucket,
  val edgeTracesAdded: Int,
  val tracesTotal: Int,
  val traceCap: Int,
  val autoTraceBudget: Int,
  val notes: List<String> = emptyList(),
  val suggestedTraces: Int? = null,
  val suggestedEdgeTraces: Int = 0,
  val suggestedFile: String? = null,
) {
  /** Whether [d3] and [d4] meet their targets within [traceCap] total traces. */
  val policySatisfied: Boolean
    get() = d3.satisfied && d4.satisfied && tracesTotal <= traceCap

  /** Report lines for `coverage.txt`. */
  fun summaryLines(maxListed: Int = 20): List<String> {
    val out = mutableListOf<String>()
    val status = if (policySatisfied) "SATISFIED" else "NOT SATISFIED"
    out.add(
      "depth policy: $status ($tracesTotal traces, cap $traceCap; $edgeTracesAdded edge traces" +
        " added)"
    )
    for ((name, b) in listOf("depth<=3" to d3, "depth<=4" to d4)) {
      out.add(
        "  $name (pairs at states of depth 0..${b.maxStateDepth}): ${b.exercised}/${b.discovered}" +
          " = ${b.percent}% (need ${(b.required * 100).roundToInt()}%), ${b.excluded.size} excluded"
      )
    }
    for (n in notes) out.add("  $n")
    if (d3.missing.isNotEmpty()) {
      out.add("  depth<=3 pairs not exercised:")
      for (p in d3.missing.take(maxListed)) out.add("    - ${p.describe()}")
      if (d3.missing.size > maxListed) {
        out.add("    ... ${d3.missing.size - maxListed} more (coverage.json)")
      }
    }
    return out
  }

  /** The `depth_policy` object of `coverage.json`. */
  fun toJson(): JsonObject = buildJsonObject {
    put("d3", bucketJson(d3))
    put("d4", bucketJson(d4))
    put("edge_traces_added", edgeTracesAdded)
    put("traces_total", tracesTotal)
    put("trace_cap", traceCap)
    put("auto_trace_budget", autoTraceBudget)
    put("policy_satisfied", policySatisfied)
    put("notes", buildJsonArray { for (n in notes) add(JsonPrimitive(n)) })
    if (suggestedTraces != null) {
      put(
        "suggested_traces",
        buildJsonObject {
          put("count", suggestedTraces)
          put("edge_traces", suggestedEdgeTraces)
          suggestedFile?.let { put("file", it) }
        },
      )
    }
  }

  private fun pairJson(p: DepthPair) = buildJsonObject {
    put("pair", p.describe())
    put("state", p.state)
    put("cls", p.cls)
    put("depth", p.depth)
  }

  private fun bucketJson(b: DepthBucket) = buildJsonObject {
    put("max_state_depth", b.maxStateDepth)
    put("discovered", b.discovered)
    put("exercised", b.exercised)
    put("required_fraction", b.required)
    put("satisfied", b.satisfied)
    put(
      "excluded",
      buildJsonArray {
        for (e in b.excluded) {
          add(
            buildJsonObject {
              put("pair", e.pair.describe())
              put("state", e.pair.state)
              put("cls", e.pair.cls)
              put("depth", e.pair.depth)
              put("reason", e.reason)
            }
          )
        }
      },
    )
    put("missing", buildJsonArray { for (p in b.missing) add(pairJson(p)) })
  }
}
