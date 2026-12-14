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

import com.google.uiverification.aspect.LegacyNondeterminism
import com.google.uiverification.aspect.TraceCapture
import com.google.uiverification.aspect.TraceJson
import com.google.uiverification.aspect.TraceShard
import com.google.uiverification.aspect.VaryingFact
import com.google.uiverification.aspect.VaryingScreen
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * The files through which the shards of one explore capture share their work (docs/test_kit.md,
 * "Parallel capture"): shard 0 explores and writes the plan (the synthesized traces with their
 * expected outcomes); every shard replays its part of the traces twice (the baseline and the
 * nondeterminism replay) and writes a part; shard 0 waits for every part and writes the profile's
 * files as a serial capture does. Other profiles replay the explored traces the same way.
 *
 * Every file carries the run token ([VerifierCapture.PARALLEL_RUN_PROPERTY]), which is the same in
 * every shard of one capture and new for every capture, so that a file left by an earlier capture
 * is never read. The files live in `<profile>/.parallel/`. Shard 0 removes the plan and the parts
 * when it has merged them ([removeParts]); the small files that mark a phase as done stay for the
 * other shards to read, and a later capture ignores them. A shard that fails writes a failure file
 * ([writeFailed]), and every shard waiting for a file of the same run fails at once with its
 * message instead of waiting for the timeout.
 */
internal class ParallelExplore(
  private val profileDir: File,
  private val shard: TraceShard,
  private val token: String,
) {

  private val dir = File(profileDir, DIR)

  /** The traces that shard 0 explored and synthesized, for every shard to replay its part of. */
  class Plan(
    val generated: List<UiTrace>,
    val expected: Map<String, List<String>>,
    val editTags: Map<String, String>,
  )

  /** What one shard replayed: its baseline traces, their validations, and their nondeterminism. */
  data class Part(
    val traces: List<TraceCapture>,
    val validations: List<TraceValidation>,
    val nondeterminism: LegacyNondeterminism,
  )

  fun writePlan(plan: Plan) {
    val o = buildJsonObject {
      put("token", token)
      put("generated", Json.parseToJsonElement(AutoTracesJson.write(plan.generated)))
      put(
        "expected",
        JsonObject(plan.expected.mapValues { (_, v) -> JsonArray(v.map(::JsonPrimitive)) }),
      )
      put("editTags", JsonObject(plan.editTags.mapValues { (_, v) -> JsonPrimitive(v) }))
    }
    writeAtomic(File(dir, PLAN_FILE), o.toString())
  }

  fun awaitPlan(): Plan {
    val o = await(File(dir, PLAN_FILE))
    val generated = AutoTracesJson.read(o.getValue("generated").toString()).traces
    val expected = LinkedHashMap<String, List<String>>()
    for ((k, v) in o.getValue("expected").jsonObject) {
      expected[k] = v.jsonArray.map { it.jsonPrimitive.content }
    }
    val editTags = LinkedHashMap<String, String>()
    for ((k, v) in o.getValue("editTags").jsonObject) {
      editTags[k] = v.jsonPrimitive.content
    }
    return Plan(generated, expected, editTags)
  }

  /** Writes this shard's [part] of the replay named [phase] (one name per replayed profile). */
  fun writePart(phase: String, part: Part) {
    val o = buildJsonObject {
      put("token", token)
      put("traces", JsonArray(part.traces.map { Json.parseToJsonElement(TraceJson.write(it)) }))
      put(
        "validations",
        JsonArray(
          part.validations.map { v ->
            buildJsonObject {
              put("name", v.name)
              put("unresolved", v.unresolvedStep?.let(::JsonPrimitive) ?: JsonNull)
              put("mismatched", JsonArray(v.mismatchedSteps.map(::JsonPrimitive)))
            }
          }
        ),
      )
      put(
        "nondeterminism",
        Json.parseToJsonElement(LegacyNondeterminism.write(part.nondeterminism)),
      )
    }
    writeAtomic(File(dir, "${phase}_part_${shard.index}_of_${shard.total}.json"), o.toString())
  }

  /** Waits for the parts of every shard of [phase] and returns them by shard index. */
  fun awaitParts(phase: String): List<Part> {
    val parts = ArrayList<Part>(shard.total)
    for (i in 0 until shard.total) {
      val o = await(File(dir, "${phase}_part_${i}_of_${shard.total}.json"))
      val traces = o.getValue("traces").jsonArray.map { TraceJson.read(it.toString()) }
      val validations =
        o.getValue("validations").jsonArray.map { e ->
          val v = e.jsonObject
          val unresolved = v["unresolved"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.int
          TraceValidation(
            v.getValue("name").jsonPrimitive.content,
            unresolved,
            v.getValue("mismatched").jsonArray.map { it.jsonPrimitive.int },
          )
        }
      val nondeterminism = LegacyNondeterminism.read(o.getValue("nondeterminism").toString())
      parts.add(Part(traces, validations, nondeterminism))
    }
    return parts
  }

  /**
   * Removes the plan and the parts of [phase], once shard 0 has merged them: every shard has read
   * the plan before it wrote its part, and no shard reads a part but shard 0.
   */
  fun removeParts(phase: String) {
    File(dir, PLAN_FILE).delete()
    for (i in 0 until shard.total) File(dir, "${phase}_part_${i}_of_${shard.total}.json").delete()
  }

  /** Marks that shard 0 has written the profile's files, for the other shards to read them. */
  fun writeDone(phase: String, popupTraceNames: Set<String> = emptySet()) {
    val payload = buildJsonObject {
      put("token", token)
      if (popupTraceNames.isNotEmpty()) {
        put("popupTraceNames", JsonArray(popupTraceNames.map(::JsonPrimitive)))
      }
    }
    writeAtomic(File(dir, "${phase}_done.json"), payload.toString())
  }

  /**
   * Waits for shard 0 to mark [phase] done and returns any `popupTraceNames` recorded by shard 0.
   */
  fun awaitDone(phase: String): Set<String> {
    val o = await(File(dir, "${phase}_done.json"))
    val out = LinkedHashSet<String>()
    val arr = o["popupTraceNames"]?.jsonArray ?: return out
    for (el in arr) out.add(el.jsonPrimitive.content)
    return out
  }

  /** Marks that this shard failed with [e], so that the others stop waiting for it. */
  fun writeFailed(e: Throwable) {
    val o = buildJsonObject {
      put("token", token)
      put("shard", shard.index)
      put("message", "${e.javaClass.name}: ${e.message}")
    }
    writeAtomic(File(dir, "${FAILED_PREFIX}${shard.index}.json"), o.toString())
  }

  /** Fails if a shard of this run wrote a failure file ([writeFailed]). */
  private fun checkNoShardFailed() {
    val failures = dir.listFiles { _, name -> name.startsWith(FAILED_PREFIX) }.orEmpty()
    for (file in failures.sortedBy { it.name }) {
      val o = runCatching { Json.parseToJsonElement(file.readText()).jsonObject }.getOrNull()
      if (o == null || o["token"]?.jsonPrimitive?.content != token) continue
      error(
        "Shard ${o["shard"]?.jsonPrimitive?.content} of run $token failed, so shard" +
          " ${shard.index}/${shard.total} stops waiting: ${o["message"]?.jsonPrimitive?.content}"
      )
    }
  }

  /** Waits until [file] exists with this run's token and returns its content. */
  private fun await(file: File): JsonObject {
    val deadline = System.currentTimeMillis() + TIMEOUT_MS
    while (true) {
      if (file.isFile) {
        val o = runCatching { Json.parseToJsonElement(file.readText()).jsonObject }.getOrNull()
        if (o != null && o["token"]?.jsonPrimitive?.content == token) return o
      }
      checkNoShardFailed()
      check(System.currentTimeMillis() < deadline) {
        "Shard ${shard.index}/${shard.total} waited ${TIMEOUT_MS / 60_000} min for $file of run" +
          " $token. Did every shard class run? A test filter that selects the capture test" +
          " without its nested shard classes (--tests '<test class>' instead of" +
          " '<test class>*') runs some shards only; run them all, or capture with" +
          " -Dui_verification.parallel_forks=1"
      }
      Thread.sleep(POLL_MS)
    }
  }

  private fun writeAtomic(file: File, text: String) {
    check(dir.isDirectory || dir.mkdirs()) { "Cannot create $dir" }
    val tmp = File(dir, "${file.name}.tmp${shard.index}")
    tmp.writeText(text)
    // Replaces an earlier file of the name, which File.renameTo does not do on every platform.
    try {
      Files.move(
        tmp.toPath(),
        file.toPath(),
        StandardCopyOption.REPLACE_EXISTING,
        StandardCopyOption.ATOMIC_MOVE,
      )
    } catch (e: AtomicMoveNotSupportedException) {
      Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }
  }

  companion object {
    const val DIR = ".parallel"
    const val PLAN_FILE = "plan.json"
    const val POLL_MS = 500L
    const val TIMEOUT_MS = 4 * 60 * 60 * 1000L

    /** The start of the name of the file a failed shard writes ([writeFailed]). */
    const val FAILED_PREFIX = "failed_"

    /**
     * The traces of [parts] in the order of [names], with their validations and their
     * nondeterminism in the same order, as one part: what one replay of all of them gives
     * (LegacyReplays compares trace by trace, in order).
     */
    fun merge(parts: List<Part>, names: List<String>): Part {
      val traces = HashMap<String, TraceCapture>()
      val validations = HashMap<String, TraceValidation>()
      val facts = HashMap<String, MutableList<VaryingFact>>()
      val screens = HashMap<String, MutableList<VaryingScreen>>()
      for (p in parts) {
        for (t in p.traces) traces[t.name] = t
        for (v in p.validations) validations[v.name] = v
        for (f in p.nondeterminism.facts) {
          val list = facts.getOrPut(f.trace) { ArrayList() }
          list.add(f)
        }
        for (s in p.nondeterminism.screens) {
          val list = screens.getOrPut(s.trace) { ArrayList() }
          list.add(s)
        }
      }
      val orderedTraces = ArrayList<TraceCapture>()
      val orderedValidations = ArrayList<TraceValidation>()
      val orderedFacts = ArrayList<VaryingFact>()
      val orderedScreens = ArrayList<VaryingScreen>()
      for (n in names) {
        traces[n]?.let { orderedTraces.add(it) }
        validations[n]?.let { orderedValidations.add(it) }
        facts[n]?.let { orderedFacts.addAll(it) }
        screens[n]?.let { orderedScreens.addAll(it) }
      }
      return Part(
        orderedTraces,
        orderedValidations,
        LegacyNondeterminism(orderedFacts, orderedScreens),
      )
    }
  }
}
