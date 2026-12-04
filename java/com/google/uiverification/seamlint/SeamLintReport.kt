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

/**
 * A rule of [SeamLint] (docs/seam_lint.md): five static rules over the source of a `VerifierSeam`,
 * and two runtime rules over the captures of the reference screen.
 *
 * @property title the rule's short name, for reports.
 */
enum class SeamRule(val title: String) {
  /** The seam source parses; a syntax error may hide code from the other static rules. */
  S0("parses"),

  /** No reflection into UI code, and no View reads in `stateProbe()` or `awaitIdle()`. */
  S1("no UI reflection"),

  /** No clock advance in `awaitIdle()`. */
  S2("symmetric idling"),

  /** `migrationTargets()` anchors on a host that the migration keeps. */
  S3("neutral host anchors"),

  /** `stateProbe()` emits facts when the screen or the seed touches persistent storage. */
  S4("persistence guard"),

  /** Two back-to-back captures of the reference screen match, and its traces ran cleanly. */
  R1("Ref == Ref"),

  /**
   * The reference screen shows seeded content inside the migrated roots, and, with a coverage
   * report of the reference capture, runs enough of its code.
   */
  R2("non-vacuous seed"),
}

/** How much a [SeamFinding] matters. */
enum class Severity {
  /** The seam or the reference captures cannot be trusted; [SeamLintReport.passed] is `false`. */
  ERROR,

  /** Likely a problem; a reviewer should look. */
  WARN,

  /** Worth knowing; nothing to fix. */
  INFO,
}

/**
 * One finding of [SeamLint].
 *
 * @property line the 1-based line in the seam source, or `null` for a finding about the whole seam
 *   or about captures.
 * @property file the source that [line] is in when it is not the seam (a screen source of S4), or
 *   `null`.
 * @property profile the display profile of a runtime finding, or `null`.
 * @property details further lines for the report, such as the compact diff of R1, or `null`.
 */
data class SeamFinding(
  val rule: SeamRule,
  val severity: Severity,
  val message: String,
  val line: Int? = null,
  val file: String? = null,
  val profile: String? = null,
  val details: String? = null,
)

/**
 * What a task tells about its screen that the seam source cannot: the persistent storage the screen
 * uses and which part of it the migration replaces.
 *
 * @property dataStorage the kinds of persistent storage the screen writes (`shared_preferences`,
 *   `room`, ...), as the task declares them; any kind requires `stateProbe()` facts (S4).
 * @property entireMigration whether the migration replaces the whole screen, so that every app
 *   container may disappear (S1, S3).
 * @property viewsToMigrate the resource entry names of the Views the migration replaces (S1).
 */
data class SeamTask(
  val dataStorage: List<String> = emptyList(),
  val entireMigration: Boolean = false,
  val viewsToMigrate: List<String> = emptyList(),
)

/**
 * The size of a seam, for reports and for comparing seams across tasks.
 *
 * @property totalLines the lines of the seam source that hold code (neither blank nor comments).
 * @property hookLines the lines of code of each hook the seam declares, by hook name (its own
 *   declarations only, not the helpers it calls).
 * @property factSites the `Fact(...)` calls that `stateProbe()` makes, directly or through helpers
 *   of the seam source.
 * @property uiTraces the `UiTrace(...)` calls of the seam source.
 */
data class SeamMetrics(
  val totalLines: Int,
  val hookLines: Map<String, Int>,
  val factSites: Int,
  val uiTraces: Int,
)

/**
 * How much of one source file ran, read from a coverage report ([CoverageLint]).
 *
 * @property path the path of the file in the report: the package directory and file name of a
 *   JaCoCo report, the `SF:` path of an LCOV file.
 * @property coveredLines the executable lines that ran at least partly.
 * @property totalLines the executable lines.
 * @property coveredBranches the branches that were taken.
 * @property totalBranches the branches.
 * @property uncoveredLines the executable lines that did not run, in order; empty when the report
 *   gives only counts for the file.
 */
data class FileCoverage(
  val path: String,
  val coveredLines: Int,
  val totalLines: Int,
  val coveredBranches: Int,
  val totalBranches: Int,
  val uncoveredLines: List<Int> = emptyList(),
) {
  /** The counts as text: `10/40 lines (25%), 1/8 branches (12%)`. */
  fun summary(): String {
    val lines = ratio(coveredLines, totalLines, "lines")
    return "$lines, ${ratio(coveredBranches, totalBranches, "branches")}"
  }
}

/**
 * How much of the reference screen's code ran while it was captured, summed over the source files
 * that [CoverageLint] measured (R2).
 *
 * @property files the measured source files, by path.
 */
data class CoverageMetrics(
  val coveredLines: Int,
  val totalLines: Int,
  val coveredBranches: Int,
  val totalBranches: Int,
  val files: List<FileCoverage>,
) {
  /**
   * The counts as text: `42/60 lines (70%), 8/12 branches (66%) across 2 files`. Percentages are
   * rounded down, so a percentage below a whole threshold is shown below it.
   */
  fun summary(): String {
    val across = if (files.size == 1) "1 file" else "${files.size} files"
    return "${ratio(coveredLines, totalLines, "lines")}, " +
      "${ratio(coveredBranches, totalBranches, "branches")} across $across"
  }
}

/** `covered/total unit (percent%)`, without the percentage when [total] is 0. */
private fun ratio(covered: Int, total: Int, unit: String): String =
  when (total) {
    0 -> "$covered/$total $unit"
    else -> "$covered/$total $unit (${covered * 100L / total}%)"
  }

/**
 * Everything [SeamLint] found.
 *
 * @property metrics the size of the seam, or `null` when only captures were checked.
 * @property coverage the code coverage of the reference screen, or `null` when no coverage report
 *   was read.
 */
data class SeamLintReport(
  val findings: List<SeamFinding>,
  val metrics: SeamMetrics? = null,
  val coverage: CoverageMetrics? = null,
) {

  /** The findings of [severity]. */
  fun count(severity: Severity): Int = findings.count { it.severity == severity }

  /** Whether no finding is an [Severity.ERROR]. */
  val passed: Boolean
    get() = findings.none { it.severity == Severity.ERROR }

  /**
   * Returns this report combined with [other]'s findings, keeping the metrics and the coverage of
   * either.
   */
  operator fun plus(other: SeamLintReport): SeamLintReport =
    SeamLintReport(findings + other.findings, metrics ?: other.metrics, coverage ?: other.coverage)

  /**
   * The report as text: the metrics, the coverage, one line per finding in rule order (errors first
   * within a rule), and a last line `seam lint: PASS` or `seam lint: FAIL` with the counts.
   */
  fun text(): String = buildString {
    metrics?.let { appendLine(metricsLine(it)) }
    coverage?.let { appendLine("coverage: ${it.summary()}") }
    val sorted = findings.sortedWith(compareBy({ it.rule }, { it.severity }, { it.line ?: 0 }))
    for (finding in sorted) {
      val place =
        listOfNotNull(
            finding.file,
            finding.line?.let { "line $it" },
            finding.profile?.let { "profile $it" },
          )
          .joinToString(", ")
      val where = if (place.isEmpty()) "" else " ($place)"
      appendLine(
        "${finding.severity} ${finding.rule} ${finding.rule.title}$where: ${finding.message}"
      )
      finding.details?.let { details ->
        for (line in details.trimEnd().lines()) appendLine("    $line")
      }
    }
    val verdict = if (passed) "PASS" else "FAIL"
    append(
      "seam lint: $verdict (${count(Severity.ERROR)} errors, ${count(Severity.WARN)} warnings, " +
        "${count(Severity.INFO)} notes)"
    )
  }

  private fun metricsLine(metrics: SeamMetrics): String {
    val hooks = metrics.hookLines.entries.joinToString(", ") { "${it.key} ${it.value}" }
    val perHook = if (hooks.isEmpty()) "" else " ($hooks)"
    return "seam: ${metrics.totalLines} lines of code$perHook; ${metrics.factSites} Fact sites " +
      "in stateProbe; ${metrics.uiTraces} UiTraces"
  }
}
