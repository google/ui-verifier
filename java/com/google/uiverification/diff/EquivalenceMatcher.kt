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
import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.aspect.ProfileCaptures
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Matches the capture files ([CaptureFiles]) of a reference app (the legacy app of a migration, or
 * the base of a regression check) with those of a candidate app, without either app: the aspects of
 * each screen are paired many to many and compared ([ProfileDiff]), so are the traces ([TraceDiff]
 * ), and the migration gate is checked ([MigrationGate]; docs/diff.md, "Comparing capture files").
 * It is a matching, not a diff of two files: elements are paired by what they show, wherever each
 * toolkit puts them. [EquivalenceMatcherMain] runs it from a command line.
 */
object EquivalenceMatcher {

  /** The dimension of the check of a profile whose traces ran on one side only. */
  const val PROFILE_TRACES = "profile traces"

  /** The dimension of the check that each side has captures at all. */
  const val CAPTURES = "captures"

  /** The dimension of the check of a step whose motion changed ([DiffConfig.frames] strict). */
  const val MOTION = "motion"

  /**
   * The file of an exploration of the reference app, next to its captures (written by the test
   * kit).
   */
  const val EXPLORATION_FILE = "exploration.json"

  /**
   * Reads the captures under [referenceDir] and [candidateDir], pairs their aspects, and verifies
   * equivalence across all captured profiles and traces.
   *
   * @param strict ignore every declared exclusion (strict mode, for automated grading where markers
   *   must not count), in the checks and in the gate; the captures must have been taken in strict
   *   mode too, or nothing is compared ([Diff.diff]).
   * @param gateWindows whether the other windows of each candidate state decide the gate (
   *   [MigrationGate.check]).
   */
  fun match(
    referenceDir: File,
    candidateDir: File,
    config: DiffConfig = DiffConfig(),
    strict: Boolean = false,
    gateWindows: Boolean = false,
  ): EquivalenceReport {
    val reference = CaptureFiles.read(referenceDir)
    val notes = LinkedHashMap<DisplayProfile, List<String>>()
    for (profile in reference.keys) {
      explorationNote(File(referenceDir, profile.name))?.let { notes[profile] = listOf(it) }
    }
    return match(reference, CaptureFiles.read(candidateDir), config, strict, gateWindows, notes)
  }

  /**
   * Why the exploration of the reference captures in [profileDir] stopped early (its
   * `budgetExhausted`), or `null` when it did not or there was none.
   */
  fun explorationNote(profileDir: File): String? {
    val file = File(profileDir, EXPLORATION_FILE)
    if (!file.isFile) return null
    return try {
      val o = Json.parseToJsonElement(file.readText()).jsonObject
      val why = o["budgetExhausted"]?.jsonPrimitive?.contentOrNull ?: return null
      "exploration stopped early ($why): the auto traces cover only what was explored"
    } catch (e: RuntimeException) {
      // A file that exists but cannot be read (truncated, malformed) says nothing about whether the
      // exploration was complete: it must not read as a complete one.
      val note =
        "exploration may be incomplete: ${file.path} cannot be read (${e.message}); the auto" +
          " traces may cover only part of the screen"
      System.err.println("warning: $note")
      note
    }
  }

  /**
   * Pairs and verifies [reference] against [candidate], profile by profile; see the other [match].
   */
  fun match(
    reference: Map<DisplayProfile, ProfileCaptures>,
    candidate: Map<DisplayProfile, ProfileCaptures>,
    config: DiffConfig = DiffConfig(),
    strict: Boolean = false,
    gateWindows: Boolean = false,
    coverageNotes: Map<DisplayProfile, List<String>> = emptyMap(),
  ): EquivalenceReport {
    val referenceScreens = reference.mapValues { it.value.screen }
    val screens =
      ProfileDiff.diff(referenceScreens, candidate.mapValues { it.value.screen }, config, strict)
    val refByKey = LinkedHashMap<DisplayProfile, Pair<DisplayProfile, ProfileCaptures>>()
    val canonicalByKey = LinkedHashMap<DisplayProfile, DisplayProfile>()
    for ((profile, captures) in reference) {
      val key = profile.displayKey()
      refByKey[key] = Pair(profile, captures)
      canonicalByKey[key] = profile
    }
    val candByKey = LinkedHashMap<DisplayProfile, Pair<DisplayProfile, ProfileCaptures>>()
    for ((profile, captures) in candidate) {
      val key = profile.displayKey()
      candByKey[key] = Pair(profile, captures)
      val existing = canonicalByKey[key]
      if (existing == null) {
        canonicalByKey[key] = profile
      } else if (existing.screenOnly != profile.screenOnly) {
        canonicalByKey[key] = key
      }
    }
    val notesByKey = LinkedHashMap<DisplayProfile, List<String>>()
    for ((profile, list) in coverageNotes) {
      notesByKey[profile.displayKey()] = list
    }
    val gates = LinkedHashMap<DisplayProfile, GateReport>()
    for ((key, candEntry) in candByKey) {
      val profile = canonicalByKey.getValue(key)
      val captures = candEntry.second
      val screenReport = screens.reports[profile]
      gates[profile] =
        MigrationGate.check(
          captures.screen,
          gateWindows,
          strict,
          exclusions = screenReport?.exclusions,
          probedExclusions = screenReport?.probedExclusions,
        )
    }
    val traces = LinkedHashMap<DisplayProfile, TraceSuiteReport>()
    val checks = ArrayList<Check>()
    if (reference.isEmpty() || candidate.isEmpty()) {
      checks +=
        Check(
          CAPTURES,
          Verdict.UNVERIFIED,
          "${reference.size} profiles",
          "${candidate.size} profiles",
        )
    }
    for ((key, refEntry) in refByKey) {
      val profile = canonicalByKey.getValue(key)
      val refProfile = refEntry.first
      val l = refEntry.second
      val candEntry = candByKey[key]
      if (candEntry == null) {
        if (!refProfile.screenOnly) {
          checks +=
            Check(
              "$PROFILE_TRACES ${profile.name}",
              Verdict.UNVERIFIED,
              "captured",
              null,
              Category.BEHAVIOR,
            )
        }
        continue
      }
      val candProfile = candEntry.first
      val m = candEntry.second
      if (
        (refProfile.screenOnly || candProfile.screenOnly) &&
          l.traces.isEmpty() &&
          m.traces.isEmpty()
      ) {
        continue
      }
      traces[profile] =
        TraceDiff.diff(
          l.traces,
          m.traces,
          config,
          l.pruned,
          gateWindows,
          strict,
          nondeterminism = l.nondeterminism,
        )
    }
    for ((key, candEntry) in candByKey) {
      if (key !in refByKey && !candEntry.first.screenOnly) {
        checks +=
          Check(
            "$PROFILE_TRACES ${candEntry.first.name}",
            Verdict.UNVERIFIED,
            null,
            "captured",
            Category.BEHAVIOR,
          )
      }
    }
    // The coverage report never decides and never fails the verdict: a profile whose analysis fails
    // has no report.
    val coverage = LinkedHashMap<DisplayProfile, TraceCoverageReport>()
    for ((key, refEntry) in refByKey) {
      val profile = canonicalByKey.getValue(key)
      val refProfile = refEntry.first
      val l = refEntry.second
      val candProfile = candByKey[key]?.first
      if ((refProfile.screenOnly || candProfile?.screenOnly == true) && l.traces.isEmpty()) {
        continue
      }
      try {
        coverage[profile] =
          TraceCoverage.analyze(l, profileName = profile.name, notes = notesByKey[key].orEmpty())
      } catch (e: Exception) {
        System.err.println("trace coverage of ${profile.name} unavailable: $e")
      }
    }
    val motion =
      if (config.frames == DiffConfig.Mode.OFF) emptyMap()
      else FrameDiff.diff(reference, candidate, config)
    if (config.frames == DiffConfig.Mode.STRICT) {
      for ((profile, steps) in motion) {
        // From the step that the migrated app did not run on, the steps decide nothing.
        val unrunAt =
          traces[profile]?.reports.orEmpty().associate { trace ->
            trace.name to trace.steps.firstNotNullOfOrNull { it.afterUnrunStep }
          }
        for (step in steps) {
          val first = step.firstDifference ?: continue
          val unrun = unrunAt[step.trace]
          if (unrun != null && step.step >= unrun) continue
          val l = step.frames.count { it.legacy != null }
          val m = step.frames.count { it.migrated != null }
          // A frame on one side only, or an UNMATCHED frame diff, is a changed motion; frames that
          // differ only in what could not be verified keep the step UNVERIFIED.
          val verdict = Verdict.combine(step.frames.map { it.report?.verdict ?: Verdict.UNMATCHED })
          val detail = FrameDiff.differences(first).take(2).joinToString("; ")
          val detailSuffix = if (detail.isEmpty()) "" else " ($detail)"
          checks +=
            Check(
              "$MOTION ${profile.name} ${step.trace} ${step.name}",
              verdict,
              "$l frames",
              "$m frames, first difference at +${first.offsetMs} ms$detailSuffix",
              Category.COMPONENT,
            )
        }
      }
    }
    return EquivalenceReport(screens, gates, traces, checks, config, coverage, motion)
  }

  /**
   * Returns [report] as text: the compact summary ([ReportText.compact]), whose finding lines fit
   * in one short read and name [reportFile] (where the caller writes this text) for the rest, then
   * the full report ([details]). The last line is the verdict line of [details].
   */
  fun summary(report: EquivalenceReport, reportFile: String? = null): String =
    ReportText.hidingUngraded(report.config) {
      ReportText.compact(report, reportFile) + "\n\n" + details(report)
    }

  /**
   * Returns the full report: per profile, the gate and the diff of the screen as it opens (
   * [ReportText.summary]), then its trace suite, then the trace coverage report, then the profiles
   * not compared, then the verdicts.
   */
  fun details(report: EquivalenceReport): String =
    ReportText.withSideLabels(ReportText.isComposeToCompose(report)) {
      ReportText.hidingUngraded(report.config) { detailsText(report) }
    }

  private fun detailsText(report: EquivalenceReport): String = buildString {
    val hide = report.config.hideUngraded
    val profiles = LinkedHashSet<DisplayProfile>()
    profiles += report.screens.reports.keys
    profiles += report.gates.keys
    for (profile in profiles) {
      appendLine("== ${profile.name} ==")
      report.gates[profile]?.let { append(ReportText.summary(it)) }
      report.screens.reports[profile]?.let { appendLine(ReportText.summary(it)) }
      report.traces[profile]?.let { appendLine(ReportText.summary(it)) }
      report.coverage[profile]?.let { appendLine(it.summary()) }
    }
    for (check in report.screens.checks + report.checks) {
      if (check.verdict == Verdict.MATCHED) continue
      val legacy = check.legacy ?: NOT_CAPTURED
      val migrated = check.migrated ?: NOT_CAPTURED
      appendLine("${check.verdict} ${check.dimension}: $legacy -> $migrated")
    }
    append("diff: ${report.verdict}")
    append(" (behavior: ${report.verdict(Category.BEHAVIOR)}")
    append("; component: ${report.verdict(Category.COMPONENT)}")
    // Strict accessibility and test selectors decide the verdict, so they are printed even when
    // ungraded findings are hidden.
    if (report.config.accessibility == DiffConfig.Mode.STRICT) {
      append("; accessibility: ${report.verdict(Category.ACCESSIBILITY)}")
    }
    if (report.config.testSelectors == DiffConfig.Mode.STRICT) {
      append("; test selectors: ${report.verdict(Category.TEST_SELECTOR)}")
    }
    append(')')
    if (!hide) append("; style: ${report.styleVerdict} (does not decide)")
    append("; migration gate: ${ReportText.gateVerdict(report.gateVerdict)}")
    append("; overall: ${report.overall}")
  }

  /** What a profile check prints for a side whose capture is missing. */
  private const val NOT_CAPTURED = "not captured"
}
