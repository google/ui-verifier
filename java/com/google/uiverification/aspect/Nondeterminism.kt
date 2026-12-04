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

package com.google.uiverification.aspect

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * A fact of the legacy capture whose value differed between two replays of the same trace on the
 * legacy app (docs/trace_explorer.md, "Baseline"): a database id, a random token, a time.
 *
 * @property trace the trace name.
 * @property step the step index, or [INITIAL] for the facts of the screen as the trace opened it.
 * @property probe whether the fact is a state probe ([TraceCapture.initialStateProbes],
 *   [StepCapture.stateProbes]) rather than a side effect.
 * @property kind the fact's kind.
 * @property index the position of the fact among the facts of its kind in that step.
 * @property template the fact's value as tokens ([FactTemplate.tokens]) with `null` where the two
 *   replays differed, or `null` when they differed in more than tokens (one replay had no such
 *   fact, or the values have different token structures): then the whole value varies.
 * @property bothPresent whether both replays had the fact, with values that differ. Its value may
 *   vary, but its presence does not: the trace diff does not mask a migration that does not emit it
 *   at all. `false` when only one replay had it, so that its presence varies too.
 */
data class VaryingFact(
  val trace: String,
  val step: Int,
  val probe: Boolean,
  val kind: String,
  val index: Int,
  val template: List<String?>?,
  val bothPresent: Boolean,
) {
  companion object {
    /** Step index recorded for facts observed on the initial screen before any step runs. */
    const val INITIAL = -1
  }
}

/**
 * A step whose settled screen differed between two replays of the same trace on the legacy app.
 *
 * @property findings how many findings of the screen diff of the two replays were not matched.
 */
data class VaryingScreen(val trace: String, val step: Int, val findings: Int)

/**
 * What differed between two replays of the same traces on the legacy app: the legacy nondeterminism
 * that no migration can reproduce, written next to the legacy captures (`nondeterminism.json`) and
 * applied by the trace diff.
 */
data class LegacyNondeterminism(
  val facts: List<VaryingFact> = emptyList(),
  val screens: List<VaryingScreen> = emptyList(),
) {
  /** Whether neither facts nor settled screens differed between the two replays. */
  fun isEmpty(): Boolean = facts.isEmpty() && screens.isEmpty()

  /** The varying facts of [trace], by (step, probe, kind, index). */
  fun factsOf(trace: String): Map<FactKey, VaryingFact> {
    val out = LinkedHashMap<FactKey, VaryingFact>()
    for (f in facts) {
      if (f.trace == trace) out[FactKey(f.step, f.probe, f.kind, f.index)] = f
    }
    return out
  }

  /** The varying screens of [trace]. */
  fun screensOf(trace: String): List<VaryingScreen> = screens.filter { it.trace == trace }

  /** The key of a fact in a trace. */
  data class FactKey(val step: Int, val probe: Boolean, val kind: String, val index: Int)

  companion object {
    /** File name under a profile capture directory where nondeterminism records are stored. */
    const val FILE = "nondeterminism.json"

    /** Schema version written to and required by [FILE]. */
    const val FORMAT_VERSION = 1

    /** Serializes [n] as JSON text in the [FILE] schema. */
    fun write(n: LegacyNondeterminism): String {
      val o = buildJsonObject {
        put("version", FORMAT_VERSION)
        put(
          "facts",
          buildJsonArray {
            for (f in n.facts) {
              add(
                buildJsonObject {
                  put("trace", f.trace)
                  put("step", f.step)
                  put("probe", f.probe)
                  put("kind", f.kind)
                  put("index", f.index)
                  put("bothPresent", f.bothPresent)
                  val t = f.template
                  if (t == null) {
                    put("template", JsonNull)
                  } else {
                    put(
                      "template",
                      JsonArray(t.map { if (it == null) JsonNull else JsonPrimitive(it) }),
                    )
                  }
                }
              )
            }
          },
        )
        put(
          "screens",
          buildJsonArray {
            for (s in n.screens) {
              add(
                buildJsonObject {
                  put("trace", s.trace)
                  put("step", s.step)
                  put("findings", s.findings)
                }
              )
            }
          },
        )
      }
      return o.toString()
    }

    /** Reads a [LegacyNondeterminism] written by [write]. */
    fun read(json: String): LegacyNondeterminism {
      val o = Json.parseToJsonElement(json).jsonObject
      val version = o["version"]?.jsonPrimitive?.int
      require(version == FORMAT_VERSION) { "Unsupported nondeterminism file version $version" }
      val facts = ArrayList<VaryingFact>()
      for (e in o["facts"]?.jsonArray.orEmpty()) {
        val f = e.jsonObject
        val t = f["template"]
        val template =
          if (t == null || t is JsonNull) null
          else t.jsonArray.map { if (it is JsonNull) null else it.jsonPrimitive.content }
        facts.add(
          VaryingFact(
            trace = f.str("trace"),
            step = f.getValue("step").jsonPrimitive.int,
            probe = f.getValue("probe").jsonPrimitive.booleanOrNull ?: false,
            kind = f.str("kind"),
            index = f.getValue("index").jsonPrimitive.int,
            template = template,
            // A file written before the key: a fact with a template was in both replays; for one
            // without, assume it was too, so that a migration that drops it is never masked.
            bothPresent = f["bothPresent"]?.jsonPrimitive?.booleanOrNull ?: true,
          )
        )
      }
      val screens = ArrayList<VaryingScreen>()
      for (e in o["screens"]?.jsonArray.orEmpty()) {
        val s = e.jsonObject
        screens.add(
          VaryingScreen(
            s.str("trace"),
            s.getValue("step").jsonPrimitive.int,
            s.getValue("findings").jsonPrimitive.int,
          )
        )
      }
      return LegacyNondeterminism(facts, screens)
    }

    private fun JsonObject.str(key: String): String =
      requireNotNull(this[key]?.jsonPrimitive?.contentOrNull) { "Missing $key" }
  }
}

/**
 * Token templates of fact values: a value is split into maximal runs of letters, digits, and `_`,
 * and single other characters, so that an id inside an intent's extras is one token.
 */
object FactTemplate {
  private val TOKEN = Regex("""[\p{L}\p{N}_]+|[^\p{L}\p{N}_]""")

  /** Splits [value] into alternating identifier runs and single delimiter characters. */
  fun tokens(value: String): List<String> = TOKEN.findAll(value).map { it.value }.toList()

  /**
   * The template of two values of one fact in two legacy replays: their tokens with `null` where
   * they differ, or `null` when the token structures differ (other token counts).
   */
  fun of(a: String, b: String): List<String?>? {
    val ta = tokens(a)
    val tb = tokens(b)
    if (ta.size != tb.size) return null
    val out = ArrayList<String?>(ta.size)
    for (i in ta.indices) out.add(if (ta[i] == tb[i]) ta[i] else null)
    return out
  }

  /** Whether [value] has [template]'s tokens wherever the template does not vary. */
  fun matches(template: List<String?>, value: String): Boolean {
    val t = tokens(value)
    if (t.size != template.size) return false
    for (i in t.indices) {
      val want = template[i] ?: continue
      if (t[i] != want) return false
    }
    return true
  }

  /** [template] as text, with `<varies>` for the tokens that vary. */
  fun describe(template: List<String?>): String = template.joinToString("") { it ?: "<varies>" }
}
