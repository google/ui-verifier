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

package com.google.uiverification.seamlint

import com.google.uiverification.aspect.CaptureFiles
import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.aspect.ImageAspect
import com.google.uiverification.aspect.ProfileCaptures
import com.google.uiverification.aspect.TargetResolution
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.diff.Category
import com.google.uiverification.diff.DiffConfig
import com.google.uiverification.diff.EquivalenceMatcher
import com.google.uiverification.diff.EquivalenceReport
import com.google.uiverification.diff.ReportText
import com.google.uiverification.diff.Verdict
import java.io.File
import java.util.Locale

/**
 * The runtime rules of SeamLint (R1 and R2, docs/seam_lint.md) over the capture files of the
 * reference screen `L`: the legacy View screen of a migration, or the base Compose screen of a
 * regression check. Both read the captures with [CaptureFiles] and verify them with
 * [EquivalenceMatcher], as the oracle itself does.
 */
object ReferenceLint {

  /**
   * Texts that an app shows instead of its content when loading failed. A reference screen that
   * shows only such texts in its migrated roots was not seeded.
   */
  val ERROR_TEXTS: List<Regex> =
    listOf(
        "an error occurred",
        "something went wrong",
        "unexpected response code.*",
        "unable to load.*",
        "failed to load.*",
        "no internet connection",
        "no connection",
        "error",
      )
      .map { Regex("""$it[.!]?""", RegexOption.IGNORE_CASE) }

  /**
   * R1, `Ref == Ref`: compares two back-to-back captures of the reference screen, [first] and
   * [second], with [EquivalenceMatcher]. Any verdict but [Verdict.MATCHED] of a category that
   * decides (with [config]) is an error: the screen, the seed, or the idling is not deterministic,
   * so a diff against a candidate would report the difference too. A style difference is a warning,
   * since style does not decide. The migration gate is not read: the reference screen need not be
   * Compose.
   */
  fun selfDiff(
    first: File,
    second: File,
    config: DiffConfig = DiffConfig(),
    strict: Boolean = false,
  ): List<SeamFinding> {
    val report =
      try {
        EquivalenceMatcher.match(first, second, config, strict)
      } catch (e: IllegalArgumentException) {
        return listOf(unreadable(SeamRule.R1, e))
      }
    val findings = ArrayList<SeamFinding>()
    val deciding = DECIDING.filter { category -> decides(category, config) }
    val differing = deciding.filter { report.verdict(it) != Verdict.MATCHED }
    if (differing.isNotEmpty()) {
      findings +=
        SeamFinding(
          SeamRule.R1,
          Severity.ERROR,
          "two captures of the reference screen differ: " +
            differing.joinToString("; ") {
              "${it.name.lowercase(Locale.ROOT)} ${report.verdict(it)}"
            },
          details = compactFindings(report),
        )
    }
    if (report.styleVerdict != Verdict.MATCHED) {
      findings +=
        SeamFinding(
          SeamRule.R1,
          Severity.WARN,
          "two captures of the reference screen differ in style (${report.styleVerdict}); " +
            "style does not decide, but its findings will be noise",
        )
    }
    return findings
  }

  /**
   * R1, trace health: the probe and the traces of the reference captures under [reference]. An
   * exception that a trace or a step threw is an error, since the candidate would be compared with
   * a broken run; a step whose target did not resolve, or resolved more than once, and an
   * unverified probe or step are warnings.
   */
  fun captureHealth(reference: File): List<SeamFinding> =
    read(reference, SeamRule.R1) { captureHealth(it) }

  /** [captureHealth] of captures already read. */
  fun captureHealth(reference: Map<DisplayProfile, ProfileCaptures>): List<SeamFinding> {
    val findings = ArrayList<SeamFinding>()
    for ((profile, captures) in reference) {
      val name = profile.name
      captures.screen.probed?.unverified?.let { why ->
        findings +=
          SeamFinding(SeamRule.R1, Severity.WARN, "the probe is unverified: $why", profile = name)
      }
      for (trace in captures.traces) {
        trace.initial.probed?.unverified?.let { why ->
          findings +=
            SeamFinding(
              SeamRule.R1,
              Severity.WARN,
              "the probe of trace `${trace.name}` as it opens is unverified: $why",
              profile = name,
            )
        }
        trace.openingException?.let { exception ->
          findings +=
            SeamFinding(
              SeamRule.R1,
              Severity.ERROR,
              "trace `${trace.name}` threw while opening the screen: ${firstLine(exception)}",
              profile = name,
            )
        }
        for ((index, step) in trace.steps.withIndex()) {
          val stepName = "trace `${trace.name}` step $index"
          step.exception?.let { exception ->
            findings +=
              SeamFinding(
                SeamRule.R1,
                Severity.ERROR,
                "$stepName threw: ${firstLine(exception)}",
                profile = name,
              )
          }
          if (step.resolution in UNRESOLVED) {
            findings +=
              SeamFinding(
                SeamRule.R1,
                Severity.WARN,
                "$stepName has an ${step.resolution} target, so the step did not run",
                profile = name,
              )
          }
          step.unverifiedReason?.let { why ->
            findings +=
              SeamFinding(
                SeamRule.R1,
                Severity.WARN,
                "$stepName is unverified: $why",
                profile = name,
              )
          }
          // A link whose characters are not a link on the reference screen makes the trace wrong
          // (the diff stops it with a trace error).
          if (step.linkIsLink == false) {
            findings +=
              SeamFinding(
                SeamRule.R1,
                Severity.ERROR,
                "$stepName taps a link whose characters are not a link on the reference screen",
                profile = name,
              )
          }
          step.settled?.probed?.unverified?.let { why ->
            findings +=
              SeamFinding(
                SeamRule.R1,
                Severity.WARN,
                "the probe after $stepName is unverified: $why",
                profile = name,
              )
          }
        }
      }
    }
    return findings
  }

  /**
   * R2, non-vacuous seed: the screen as it opens under each profile of [reference] must show at
   * least one text or image that overlaps a migrated root, and not only texts of [errorTexts]. A
   * profile of [profiles] that was not captured is an error too.
   */
  fun seededSurface(
    reference: File,
    profiles: List<String> = emptyList(),
    errorTexts: List<Regex> = ERROR_TEXTS,
  ): List<SeamFinding> = read(reference, SeamRule.R2) { seededSurface(it, profiles, errorTexts) }

  /** [seededSurface] of captures already read. */
  fun seededSurface(
    reference: Map<DisplayProfile, ProfileCaptures>,
    profiles: List<String> = emptyList(),
    errorTexts: List<Regex> = ERROR_TEXTS,
  ): List<SeamFinding> {
    val findings = ArrayList<SeamFinding>()
    val captured = reference.keys.map { it.name }.toSet()
    for (missing in profiles.filter { it !in captured }) {
      findings +=
        SeamFinding(SeamRule.R2, Severity.ERROR, "the profile was not captured", profile = missing)
    }
    for ((profile, captures) in reference) {
      val state = captures.screen.state
      val gate = state.gate
      val roots = gate?.roots.orEmpty().mapNotNull { it.bounds }
      if (gate != null && roots.isEmpty()) {
        // migrationTargets() was asked and named nothing on the screen: no surface is seeded.
        findings +=
          SeamFinding(
            SeamRule.R2,
            Severity.ERROR,
            "migrationTargets() names no View that is on the reference screen",
            profile = profile.name,
          )
        continue
      }
      if (roots.isEmpty()) {
        findings +=
          SeamFinding(
            SeamRule.R2,
            Severity.INFO,
            "no migrated root was recorded; the whole screen counts",
            profile = profile.name,
          )
      }
      val inRoots =
        state.aspects.filter { aspect ->
          roots.isEmpty() || roots.any { it overlaps aspect.bounds }
        }
      val texts =
        inRoots.filterIsInstance<TextAspect>().map { it.text.trim() }.filter { it.isNotEmpty() }
      val images = inRoots.filterIsInstance<ImageAspect>()
      when {
        texts.isEmpty() && images.isEmpty() -> {
          findings +=
            SeamFinding(
              SeamRule.R2,
              Severity.ERROR,
              "the screen shows no text or image inside the migrated roots; seed() renders " +
                "nothing to compare",
              profile = profile.name,
            )
        }
        texts.isNotEmpty() && texts.all { text -> errorTexts.any { it.matches(text) } } -> {
          findings +=
            SeamFinding(
              SeamRule.R2,
              Severity.ERROR,
              "the migrated roots show only error texts (${texts.joinToString { "\"$it\"" }}); " +
                "seed() did not load the screen's content",
              profile = profile.name,
            )
        }
      }
    }
    return findings
  }

  private fun decides(category: Category, config: DiffConfig): Boolean =
    when (category) {
      Category.ACCESSIBILITY -> config.accessibility == DiffConfig.Mode.STRICT
      Category.TEST_SELECTOR -> config.testSelectors == DiffConfig.Mode.STRICT
      else -> true
    }

  /**
   * The finding lines of the compact summary of [report], without its header, verdict line, and
   * footer, and without its migration gate lines: a reference screen of Views fails the gate on
   * every step, and R1 does not judge the gate.
   */
  private fun compactFindings(report: EquivalenceReport): String {
    val lines = ReportText.compact(report).lines().drop(2)
    val kept = ArrayList<String>()
    var inGate = false
    for (line in lines) {
      if (line.isBlank() || line == ReportText.COMPACT_FOOTER) continue
      if (!line.startsWith("- ")) inGate = line.startsWith("migration gate (")
      if (!inGate) kept.add(line)
    }
    return kept.joinToString("\n")
  }

  private fun read(
    reference: File,
    rule: SeamRule,
    check: (Map<DisplayProfile, ProfileCaptures>) -> List<SeamFinding>,
  ): List<SeamFinding> {
    val captures =
      try {
        CaptureFiles.read(reference)
      } catch (e: IllegalArgumentException) {
        return listOf(unreadable(rule, e))
      }
    // With no profile, every check would pass without looking at anything.
    if (captures.isEmpty()) {
      return listOf(
        SeamFinding(rule, Severity.ERROR, "the reference directory has no captured profile")
      )
    }
    return check(captures)
  }

  private fun unreadable(rule: SeamRule, e: IllegalArgumentException): SeamFinding =
    SeamFinding(rule, Severity.ERROR, "the reference captures cannot be read: ${e.message}")

  private fun firstLine(text: String): String {
    val line = text.lineSequence().first().trim()
    return if (line.length <= MESSAGE_LENGTH) {
      line
    } else {
      line.take(MESSAGE_LENGTH - ELLIPSIS.length) + ELLIPSIS
    }
  }

  private const val MESSAGE_LENGTH = 160
  private const val ELLIPSIS = "..."

  private val DECIDING =
    listOf(Category.BEHAVIOR, Category.COMPONENT, Category.ACCESSIBILITY, Category.TEST_SELECTOR)

  private val UNRESOLVED = setOf(TargetResolution.UNRESOLVED, TargetResolution.AMBIGUOUS)
}
