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

import com.google.uiverification.aspect.TraceJson
import com.google.uiverification.aspect.UiAction
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Persisted autotrace bundle containing the initial state hash and synthesized traces. */
data class PersistedAutoTraces(
  val version: Int = AutoTracesJson.FORMAT_VERSION,
  val rootHash: String,
  val traces: List<UiTrace>,
)

/**
 * Reads and writes synthesized interaction traces as JSON for deterministic persistence and replay.
 */
object AutoTracesJson {

  const val FORMAT_VERSION = 1
  const val AUTOTRACES_FILE = "autotraces.json"
  const val AUTOTRACES_TREE_FILE = "autotraces_tree.json"
  const val EXPLORATION_FILE = "exploration.json"

  /**
   * The traces as JSON with the root hash of the screen they were explored on. An empty [rootHash]
   * turns the stale check of [read] off.
   */
  fun write(traces: List<UiTrace>, rootHash: String = ""): String {
    val obj = buildJsonObject {
      put("version", FORMAT_VERSION)
      put("rootHash", rootHash)
      put(
        "traces",
        buildJsonArray {
          for (trace in traces) {
            val traceObj = buildJsonObject {
              put("name", trace.name)
              put(
                "actions",
                buildJsonArray {
                  for (act in trace.actions) {
                    add(TraceJson.actionToJson(act))
                  }
                },
              )
              // Only when set: files without it read as before (UiTrace.stepsOn).
              if (trace.stepsOn.isNotEmpty()) {
                put(
                  "stepsOn",
                  buildJsonObject { for ((profile, steps) in trace.stepsOn) put(profile, steps) },
                )
              }
              if (trace.inputCase != null) {
                put("inputCase", trace.inputCase)
              }
            }
            add(traceObj)
          }
        },
      )
    }
    val format = Json {
      prettyPrint = true
      prettyPrintIndent = " "
    }
    return format.encodeToString(JsonObject.serializer(), obj)
  }

  fun read(json: String, expectedRootHash: String? = null): PersistedAutoTraces {
    val obj = Json.parseToJsonElement(json).jsonObject
    val version = obj["version"]?.jsonPrimitive?.int
    check(version == FORMAT_VERSION) {
      "Unsupported autotraces format version $version (expected $FORMAT_VERSION); re-explore the" +
        " baseline screen"
    }
    val rootHash = obj["rootHash"]?.jsonPrimitive?.content.orEmpty()
    if (expectedRootHash != null && rootHash.isNotEmpty() && rootHash != expectedRootHash) {
      error(
        "Stale autotraces: initial screen hash changed from '$rootHash' to '$expectedRootHash'. " +
          "Re-explore the baseline screen."
      )
    }
    val tracesArray = obj["traces"]?.jsonArray.orEmpty()
    val traces = mutableListOf<UiTrace>()
    for (elem in tracesArray) {
      val traceObj = elem.jsonObject
      val name = traceObj["name"]?.jsonPrimitive?.content ?: error("Missing trace name")
      val actions = mutableListOf<UiAction>()
      for (actElem in traceObj["actions"]?.jsonArray.orEmpty()) {
        actions.add(TraceJson.actionFromJson(actElem.jsonObject))
      }
      val stepsOn = LinkedHashMap<String, Int>()
      for ((profile, steps) in traceObj["stepsOn"]?.jsonObject.orEmpty()) {
        stepsOn[profile] = steps.jsonPrimitive.int
      }
      val inputCase =
        traceObj["inputCase"]?.jsonPrimitive?.content ?: InputCase.caseNameFromTraceName(name)
      traces.add(UiTrace(name, actions, stepsOn, inputCase))
    }
    return PersistedAutoTraces(version = FORMAT_VERSION, rootHash = rootHash, traces = traces)
  }

  /**
   * The exploration report, `exploration.json` next to `autotraces.json`: the states and edges of
   * [exploration], every edit-value decision, the replay mismatches of probes, and the replay check
   * of the synthesized traces on the legacy capture ([validations]). It holds no timings, so two
   * explorations of the same app give the same bytes.
   */
  fun writeExploration(
    exploration: ExplorationResult,
    synthesized: SynthesizedTraceResult,
    validations: List<TraceValidation>,
  ): String {
    val obj = buildJsonObject {
      put("version", FORMAT_VERSION)
      put("rootHash", exploration.rootHash)
      put(
        "budget",
        buildJsonObject {
          put("maxDepth", TraceExplorer.DEFAULT_MAX_DEPTH)
          put("maxCommitActions", TraceExplorer.DEFAULT_MAX_COMMIT_ACTIONS)
          put("maxTraceLength", TraceSynthesizer.DEFAULT_MAX_LEN)
        },
      )
      // Only when a budget ran out: then the result depends on the budget (ExplorationBudget).
      exploration.budgetExhausted?.let { put("budgetExhausted", it) }
      // Only in the depth coverage mode (SynthesisMode.DEPTH): what the traces are planned to
      // exercise, before the replay check (coverage.json has what they exercised).
      synthesized.depthPlan?.let { dp ->
        put(
          "depthPlan",
          buildJsonObject {
            put("traceCap", dp.traceCap)
            put("reservedTraces", dp.reservedTraces)
            put("autoBudget", dp.autoBudget)
            put("traces", dp.steps.size)
            put("edgeTraces", dp.edgeTraceIndices.size)
            put("d3Pairs", dp.d3.size)
            put("d3Planned", dp.plannedD3)
            put("d4Pairs", dp.d4.size)
            put("d4Planned", dp.plannedD4)
            put("excluded", dp.excluded.size)
          },
        )
      }
      // Only in the path coverage mode (SynthesisMode.PATHS).
      synthesized.pathCoverage?.let { pc ->
        fun pair(p: PathCoverage.Covered) = buildJsonArray {
          add(JsonPrimitive(p.covered))
          add(JsonPrimitive(p.total))
        }
        put(
          "pathCoverage",
          buildJsonObject {
            put("maxTraces", pc.maxTraces)
            put("traces", pc.traces)
            put("edges", pair(pc.edges))
            put("roundTrips", pair(pc.roundTrips))
            put("unprobed", pair(pc.unprobed))
            put("pairs", pair(pc.pairs))
            put("uncovered", buildJsonArray { for (u in pc.uncovered) add(JsonPrimitive(u)) })
          },
        )
      }
      put(
        "dragDecisions",
        buildJsonArray {
          for (d in exploration.dragDecisions) {
            add(
              buildJsonObject {
                put("state", d.state)
                put("label", d.label)
                put("cls", d.cls)
                put("kept", d.kept)
              }
            )
          }
        },
      )
      put(
        "states",
        buildJsonArray {
          for (s in exploration.states.values) {
            add(
              buildJsonObject {
                put("hash", s.hash)
                put("depth", s.depth)
                put("description", s.description)
                put("expanded", s.depth == 0 || s.novelKeys.isNotEmpty())
                put("novel", buildJsonArray { for (k in s.novelKeys) add(JsonPrimitive(k)) })
              }
            )
          }
        },
      )
      put(
        "edges",
        buildJsonArray {
          for (e in exploration.edges) {
            add(
              buildJsonObject {
                put("src", e.src)
                put("dst", e.dst)
                put("label", e.label)
                put("cls", e.cls)
                put("level", e.level)
                e.terminalEffect?.let { put("terminal", it) }
              }
            )
          }
        },
      )
      put(
        "editDecisions",
        buildJsonArray {
          for (d in exploration.editDecisions) {
            add(
              buildJsonObject {
                put("state", d.state)
                put("field", d.field)
                put("value", d.value)
                put("kept", d.kept)
                put("reason", d.reason)
              }
            )
          }
        },
      )
      put(
        "replayMismatches",
        buildJsonArray {
          for (m in exploration.replayMismatches) {
            add(
              buildJsonObject {
                put("probe", m.probe)
                put("expected", m.expected)
                put("got", m.got)
              }
            )
          }
        },
      )
      put(
        "traceValidation",
        buildJsonArray {
          for (v in validations) {
            add(
              buildJsonObject {
                put("name", v.name)
                put("kept", v.kept)
                v.unresolvedStep?.let { put("unresolvedStep", it) }
                put(
                  "mismatchedSteps",
                  buildJsonArray { for (i in v.mismatchedSteps) add(JsonPrimitive(i)) },
                )
              }
            )
          }
        },
      )
      put("chainedTraces", synthesized.chained.size)
      put("treeTraces", synthesized.tree.size)
    }
    val format = Json {
      prettyPrint = true
      prettyPrintIndent = " "
    }
    return format.encodeToString(JsonObject.serializer(), obj)
  }
}
