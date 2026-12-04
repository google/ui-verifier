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
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.Fact
import com.google.uiverification.aspect.FactTemplate
import com.google.uiverification.aspect.LegacyNondeterminism
import com.google.uiverification.aspect.TraceCapture
import com.google.uiverification.aspect.VaryingFact
import com.google.uiverification.aspect.VaryingScreen
import java.io.File

/**
 * Compares two replays of the same traces on the legacy app and lists what differed: the legacy
 * nondeterminism ([LegacyNondeterminism]) that the trace diff must not hold against a migration.
 *
 * Facts (side effects and state probes, network connections excluded) are compared by kind and
 * position as [TraceDiff] compares them; settled screens with [Diff.diff], and a screen whose
 * developer verdict is not [Verdict.MATCHED] is listed with its count of unmatched findings. Steps
 * are compared while both replays ran the same action.
 */
object LegacyReplays {

  /**
   * `legacy_replays <replay dir 1> <replay dir 2> <baseline dir>`: compares two replays of the
   * legacy app captured apart (two processes, in parallel) and writes the result to each profile of
   * the baseline directory ([LegacyNondeterminism.FILE]), as an explore capture does in one JVM.
   */
  @JvmStatic
  fun main(args: Array<String>) {
    require(args.size == 3) { "Usage: legacy_replays <replay dir 1> <replay dir 2> <baseline dir>" }
    val first = CaptureFiles.read(File(CliPaths.resolve(args[0])))
    val second = CaptureFiles.read(File(CliPaths.resolve(args[1])))
    val baseline = File(CliPaths.resolve(args[2]))
    // A profile of one replay only, or not in the baseline, would leave an older file in place.
    require(first.keys == second.keys) {
      "The replays hold different profiles: ${first.keys.map { it.name }} and" +
        " ${second.keys.map { it.name }}"
    }
    val config = DiffConfig.load(System.getProperties())
    for ((profile, a) in first) {
      val b = second.getValue(profile)
      val dir = File(baseline, profile.name)
      require(dir.isDirectory) {
        "The baseline $baseline has no capture of profile ${profile.name}"
      }
      // The mask applies to the baseline's traces by name and step: replays of other traces, or of
      // the same names with other actions, would mask facts that no replay compared.
      val baselineTraces = CaptureFiles.read(baseline).getValue(profile).traces
      requireSameTraces("replay 1", a.traces, "replay 2", b.traces, profile.name)
      requireSameTraces("replay 1", a.traces, "the baseline", baselineTraces, profile.name)
      val n = compare(a.traces, b.traces, config)
      File(dir, LegacyNondeterminism.FILE).writeText(LegacyNondeterminism.write(n))
      println("${profile.name}: ${n.facts.size} varying facts, ${n.screens.size} varying screens")
      for (line in warnings(n)) System.err.println("${profile.name}: $line")
    }
  }

  /**
   * Requires that [a] and [b], two captures of the same traces named [aName] and [bName], hold the
   * same trace names with the same actions, in any order.
   */
  private fun requireSameTraces(
    aName: String,
    a: List<TraceCapture>,
    bName: String,
    b: List<TraceCapture>,
    profile: String,
  ) {
    val actionsA = a.associate { trace -> trace.name to trace.steps.map { it.action } }
    val actionsB = b.associate { trace -> trace.name to trace.steps.map { it.action } }
    require(actionsA.keys == actionsB.keys) {
      "$aName and $bName of profile $profile hold different traces: " +
        "${actionsA.keys - actionsB.keys} only in $aName, ${actionsB.keys - actionsA.keys} only" +
        " in $bName"
    }
    val differing = actionsA.keys.filter { actionsA[it] != actionsB[it] }
    require(differing.isEmpty()) {
      "$aName and $bName of profile $profile run other actions in traces $differing"
    }
  }

  /**
   * One warning line for each fact of [n] that differed between the two legacy replays, side
   * effects (an `Intent`, a toast, a result) first: a legacy app should do the same thing twice
   * when its fixtures, clock, and random sources are fixed. A value that varied is masked in the
   * trace diff, so a capture prints these lines, and writes them to `coverage.txt`, for the
   * developer to see the fixture or the source of randomness that is not fixed instead of a mask.
   */
  fun warnings(n: LegacyNondeterminism): List<String> {
    val out = ArrayList<String>()
    for (f in n.facts.sortedBy { it.probe }) {
      val what = if (f.probe) "state probe" else "side effect"
      val at = if (f.step == VaryingFact.INITIAL) "the initial screen" else "step ${f.step}"
      val template = f.template
      val how =
        when {
          !f.bothPresent -> "only one replay had it"
          template == null -> "the whole value differed"
          else -> "its value differed in ${template.count { it == null }} tokens"
        }
      out +=
        "WARNING: legacy $what ${f.kind}[${f.index}] of trace \"${f.trace}\" at $at" +
          " varied between two legacy replays ($how); check the seam's fixtures, clock, and" +
          " random sources"
    }
    return out
  }

  fun compare(
    first: List<TraceCapture>,
    second: List<TraceCapture>,
    config: DiffConfig = DiffConfig(),
  ): LegacyNondeterminism {
    val facts = ArrayList<VaryingFact>()
    val screens = ArrayList<VaryingScreen>()
    val byName = LinkedHashMap<String, TraceCapture>()
    for (t in second) byName[t.name] = t
    for (a in first) {
      val b = byName[a.name] ?: continue
      val initial = VaryingFact.INITIAL
      facts.addAll(varying(a.name, initial, false, a.initialSideEffects, b.initialSideEffects))
      facts.addAll(varying(a.name, initial, true, a.initialStateProbes, b.initialStateProbes))
      screen(a.name, initial, a.initial, b.initial, config)?.let { screens.add(it) }
      val steps = minOf(a.steps.size, b.steps.size)
      for (i in 0 until steps) {
        val sa = a.steps[i]
        val sb = b.steps[i]
        if (sa.action != sb.action) break
        facts.addAll(varying(a.name, i, false, sa.sideEffects, sb.sideEffects))
        facts.addAll(varying(a.name, i, true, sa.stateProbes, sb.stateProbes))
        val la = sa.settled
        val lb = sb.settled
        if (la != null && lb != null) screen(a.name, i, la, lb, config)?.let { screens.add(it) }
      }
    }
    return LegacyNondeterminism(facts, screens)
  }

  private fun varying(
    trace: String,
    step: Int,
    probe: Boolean,
    a: List<Fact>,
    b: List<Fact>,
  ): List<VaryingFact> {
    val kinds = LinkedHashSet<String>()
    for (f in a) kinds.add(f.kind)
    for (f in b) kinds.add(f.kind)
    kinds.remove(Fact.CONNECTION)
    val out = ArrayList<VaryingFact>()
    for (kind in kinds) {
      val va = a.filter { it.kind == kind }.map { it.value }
      val vb = b.filter { it.kind == kind }.map { it.value }
      for (i in 0 until maxOf(va.size, vb.size)) {
        val x = va.getOrNull(i)
        val y = vb.getOrNull(i)
        if (x == y) continue
        val bothPresent = x != null && y != null
        val template = if (bothPresent) FactTemplate.of(x, y) else null
        out.add(VaryingFact(trace, step, probe, kind, i, template, bothPresent))
      }
    }
    return out
  }

  private fun screen(
    trace: String,
    step: Int,
    a: CaptureResult,
    b: CaptureResult,
    config: DiffConfig,
  ): VaryingScreen? {
    if (a == b) return null
    val report = Diff.diff(a, b, config)
    if (report.developerVerdict == Verdict.MATCHED) return null
    return VaryingScreen(trace, step, report.count(Verdict.UNMATCHED))
  }
}
