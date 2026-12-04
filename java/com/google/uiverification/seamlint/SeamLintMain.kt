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

import com.google.uiverification.diff.CliPaths
import com.google.uiverification.diff.DiffConfig
import java.io.File
import java.io.IOException
import java.io.PrintStream
import java.io.UncheckedIOException
import kotlin.system.exitProcess
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Runs SeamLint from a command line (docs/seam_lint.md):
 * ```
 * seam_lint [--seam <file>] [--screen-source <file>]... [--data-storage <kinds>]
 *           [--entire-migration] [--views-to-migrate <ids>]
 *           [--reference <dir> [--reference-again <dir>]] [--profiles <names>] [--strict]
 *           [--accessibility <mode>] [--test-selectors <mode>] [--coverage <file>]...
 *           [--min-coverage <percent>] [--json <file>]
 * ```
 *
 * `--seam` runs the static rules S0 to S4 ([SeamLint]) on a `VerifierSeam` source, with the task's
 * declarations: the storage kinds and the resource entry names, comma separated. `--reference` runs
 * R2 and the trace health of R1 ([ReferenceLint]) on a capture directory of the reference screen,
 * and `--reference-again`, a second capture taken right after the first, runs the `Ref == Ref` diff
 * of R1 under the diff flags `--strict`, `--accessibility`, and `--test-selectors`, which need it.
 * `--coverage`, a JaCoCo XML report or an LCOV file of the reference capture, measures the code
 * coverage of the screen sources and checks it against `--min-coverage` ([CoverageLint], R2). It
 * prints the report ([SeamLintReport.text]), writes it as JSON to the file of `--json` when given,
 * and exits with [EXIT_PASS] when no finding is an error, [EXIT_FAIL] when one is, and [EXIT_USAGE]
 * when the arguments or the files are wrong. Relative paths name files of the directory `bazel run`
 * was called from ([CliPaths.resolve]).
 */
object SeamLintMain {

  const val EXIT_PASS = 0
  const val EXIT_FAIL = 1
  const val EXIT_USAGE = 64

  const val USAGE =
    "usage: seam_lint [--seam <file>] [--screen-source <file>]... [--data-storage <kinds>]" +
      " [--entire-migration] [--views-to-migrate <ids>]" +
      " [--reference <dir> [--reference-again <dir>]] [--profiles <names>] [--strict]" +
      " [--accessibility <mode>] [--test-selectors <mode>] [--coverage <file>]..." +
      " [--min-coverage <percent>] [--json <file>]"

  @JvmStatic
  fun main(args: Array<String>) {
    exitProcess(run(args, System.out, System.err))
  }

  /**
   * Runs with [args], writes the report to [out] and errors to [err], and returns the exit code.
   */
  fun run(args: Array<String>, out: PrintStream, err: PrintStream): Int {
    var seam: String? = null
    val screenSources = ArrayList<String>()
    var task = SeamTask()
    var reference: String? = null
    var referenceAgain: String? = null
    var profiles = emptyList<String>()
    var strict = false
    var accessibility: String? = null
    var testSelectors: String? = null
    val coverage = ArrayList<String>()
    var minCoverage: Int? = null
    var json: String? = null
    var index = 0
    while (index < args.size) {
      when (val arg = args[index]) {
        "--seam" ->
          seam = CliPaths.resolve(args.getOrNull(++index) ?: return usage(err, "no seam file"))
        "--screen-source" ->
          screenSources +=
            CliPaths.resolve(args.getOrNull(++index) ?: return usage(err, "no screen source"))
        "--data-storage" -> {
          val kinds = args.getOrNull(++index) ?: return usage(err, "no storage kinds")
          task = task.copy(dataStorage = list(kinds))
        }
        "--entire-migration" -> task = task.copy(entireMigration = true)
        "--views-to-migrate" -> {
          val ids = args.getOrNull(++index) ?: return usage(err, "no resource entry names")
          task = task.copy(viewsToMigrate = list(ids))
        }
        "--reference" -> {
          val dir = args.getOrNull(++index) ?: return usage(err, "no reference directory")
          reference = CliPaths.resolve(dir)
        }
        "--reference-again" -> {
          val dir = args.getOrNull(++index) ?: return usage(err, "no second reference directory")
          referenceAgain = CliPaths.resolve(dir)
        }
        "--profiles" ->
          profiles = list(args.getOrNull(++index) ?: return usage(err, "no profile names"))
        "--strict" -> strict = true
        "--accessibility" ->
          accessibility = args.getOrNull(++index) ?: return usage(err, "no accessibility mode")
        "--test-selectors" ->
          testSelectors = args.getOrNull(++index) ?: return usage(err, "no test selector mode")
        "--coverage" ->
          coverage +=
            CliPaths.resolve(args.getOrNull(++index) ?: return usage(err, "no coverage report"))
        "--min-coverage" -> {
          val percent = args.getOrNull(++index) ?: return usage(err, "no minimum coverage")
          minCoverage =
            percent.toIntOrNull()?.takeIf { it in 0..100 }
              ?: return usage(err, "--min-coverage '$percent' is not an integer from 0 to 100")
        }
        "--json" ->
          json = CliPaths.resolve(args.getOrNull(++index) ?: return usage(err, "no json file"))
        else -> return usage(err, "unknown argument '$arg'")
      }
      index++
    }
    if (seam == null && reference == null && coverage.isEmpty()) {
      return usage(err, "neither a seam, a reference, nor a coverage report")
    }
    if (referenceAgain != null && reference == null) {
      return usage(err, "--reference-again needs --reference")
    }
    if (minCoverage != null && coverage.isEmpty()) {
      return usage(err, "--min-coverage needs --coverage")
    }
    // The diff flags configure the Ref == Ref diff of R1 only.
    if (referenceAgain == null && (strict || accessibility != null || testSelectors != null)) {
      return usage(err, "--strict, --accessibility, and --test-selectors need --reference-again")
    }
    val accessibilityMode = accessibility?.let { value ->
      mode(value) ?: return usage(err, "unknown accessibility mode '$value'")
    }
    val testSelectorMode = testSelectors?.let { value ->
      mode(value) ?: return usage(err, "unknown test selector mode '$value'")
    }
    val report =
      try {
        var findings = SeamLintReport(emptyList())
        if (seam != null) {
          findings += SeamLint.check(readFile(seam), task, sourcesByName(screenSources))
        }
        if (reference != null) {
          findings += SeamLintReport(ReferenceLint.seededSurface(File(reference), profiles))
          findings += SeamLintReport(ReferenceLint.captureHealth(File(reference)))
        }
        if (reference != null && referenceAgain != null) {
          var config = DiffConfig.load(System.getProperties())
          if (accessibilityMode != null) config = config.copy(accessibility = accessibilityMode)
          if (testSelectorMode != null) config = config.copy(testSelectors = testSelectorMode)
          val selfDiff =
            ReferenceLint.selfDiff(File(reference), File(referenceAgain), config, strict)
          findings += SeamLintReport(selfDiff)
        }
        if (coverage.isNotEmpty()) {
          val min = minCoverage ?: CoverageLint.DEFAULT_MIN_COVERAGE
          findings += CoverageLint.checkReports(coverage.map { File(it) }, screenSources, min)
        }
        findings
      } catch (e: IllegalArgumentException) {
        err.println("seam_lint: ${e.message}")
        return EXIT_USAGE
      } catch (e: IllegalStateException) {
        // A file that is there but cannot be used, such as a capture whose shards do not merge.
        err.println("seam_lint: ${e.message}")
        return EXIT_USAGE
      } catch (e: IOException) {
        err.println("seam_lint: ${e.message}")
        return EXIT_USAGE
      } catch (e: UncheckedIOException) {
        err.println("seam_lint: ${e.message}")
        return EXIT_USAGE
      }
    out.println(report.text())
    if (json != null) {
      try {
        val file = File(json)
        file.absoluteFile.parentFile?.mkdirs()
        file.writeText(toJson(report).toString() + "\n")
      } catch (e: IOException) {
        err.println("seam_lint: cannot write $json: ${e.message}")
        return EXIT_USAGE
      }
    }
    return if (report.passed) EXIT_PASS else EXIT_FAIL
  }

  /** The diff mode named [value] (`off`, `report`, `strict`), or `null`. */
  private fun mode(value: String): DiffConfig.Mode? =
    DiffConfig.Mode.entries.firstOrNull { it.configValue == value }

  /**
   * The texts of [paths], each named by its file name, or by its path as given when another of
   * [paths] has the same file name, so that no source is dropped.
   */
  internal fun sourcesByName(paths: List<String>): Map<String, String> {
    val names = paths.groupingBy { File(it).name }.eachCount()
    val sources = LinkedHashMap<String, String>()
    for (path in paths) {
      val name = File(path).name
      sources[if (names.getValue(name) > 1) path else name] = readFile(path)
    }
    return sources
  }

  /**
   * [report] as a JSON object: `passed`, `metrics` (when the seam was checked), `coverage` (when a
   * coverage report was read), `findings`.
   */
  fun toJson(report: SeamLintReport): JsonObject = buildJsonObject {
    put("passed", report.passed)
    report.metrics?.let { metrics ->
      put(
        "metrics",
        buildJsonObject {
          put("totalLines", metrics.totalLines)
          put(
            "hookLines",
            buildJsonObject { for ((hook, lines) in metrics.hookLines) put(hook, lines) },
          )
          put("factSites", metrics.factSites)
          put("uiTraces", metrics.uiTraces)
        },
      )
    }
    report.coverage?.let { coverage ->
      put(
        "coverage",
        buildJsonObject {
          put("coveredLines", coverage.coveredLines)
          put("totalLines", coverage.totalLines)
          put("coveredBranches", coverage.coveredBranches)
          put("totalBranches", coverage.totalBranches)
          put("files", JsonArray(coverage.files.map { fileJson(it) }))
        },
      )
    }
    val findings =
      report.findings.map { finding ->
        buildJsonObject {
          put("rule", finding.rule.name)
          put("severity", finding.severity.name)
          put("message", finding.message)
          finding.line?.let { put("line", it) }
          finding.file?.let { put("file", it) }
          finding.profile?.let { put("profile", it) }
          finding.details?.let { put("details", it) }
        }
      }
    put("findings", JsonArray(findings))
  }

  private fun fileJson(file: FileCoverage): JsonObject = buildJsonObject {
    put("path", file.path)
    put("coveredLines", file.coveredLines)
    put("totalLines", file.totalLines)
    put("coveredBranches", file.coveredBranches)
    put("totalBranches", file.totalBranches)
    put(
      "uncoveredLines",
      JsonArray(file.uncoveredLines.take(MAX_JSON_UNCOVERED_LINES).map { JsonPrimitive(it) }),
    )
  }

  /** The uncovered lines of a file that the JSON report lists, the first ones. */
  private const val MAX_JSON_UNCOVERED_LINES = 20

  private fun readFile(path: String): String {
    val file = File(path)
    require(file.isFile) { "No file $path" }
    return file.readText()
  }

  private fun list(values: String): List<String> =
    values.split(',').map { it.trim() }.filter { it.isNotEmpty() }

  private fun usage(err: PrintStream, problem: String): Int {
    err.println("seam_lint: $problem")
    err.println(USAGE)
    return EXIT_USAGE
  }
}
