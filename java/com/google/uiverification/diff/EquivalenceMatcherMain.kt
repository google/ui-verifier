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
import java.io.File
import java.io.IOException
import java.io.PrintStream
import java.io.UncheckedIOException
import kotlin.system.exitProcess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject

/**
 * Runs [EquivalenceMatcher] from a command line, without running either app:
 * ```
 * equivalence_matcher --reference <dir> --candidate <dir> [--strict] [--gate-windows]
 *     [--accessibility <mode>] [--test-selectors <mode>] [--report-file <file>]
 *     [--coverage-json <file>] [--hide-ungraded] [--html <file>]
 *     [--held <mode>] [--frames <mode>] [--html-labels <left>,<right>]
 *     [--html-paths <absolute|relative|hide>]
 * ```
 *
 * `--legacy <dir>` and `--migrated <dir>` are also accepted as aliases for `--reference <dir>` and
 * `--candidate <dir>`.
 *
 * The tolerances come from the system properties of [DiffConfig.load] (with `--accessibility`,
 * `--test-selectors`, `--held`, `--frames`, and `--hide-ungraded` overriding them). It prints the
 * report ([EquivalenceMatcher.summary]: the compact summary, then the full report) and writes that
 * summary to `--report-file` when given (which the compact summary names for the lines it leaves
 * out), followed on standard output by [FrameDiff.summary] whenever motion frames were compared. It
 * exits with [EXIT_MATCHED] when the captures matched and the gate passed, [EXIT_UNMATCHED] when
 * either differs or fails, [EXIT_UNVERIFIED] when neither does but something could not be verified,
 * and [EXIT_USAGE] when the arguments or the files are wrong: a capture or configuration file that
 * is missing, unreadable, or malformed, or an output file (`--report-file`, `--html`,
 * `--coverage-json`) that cannot be written. A file error never exits with [EXIT_UNMATCHED].
 */
object EquivalenceMatcherMain {

  /** Exit code when all captures matched and the migration gate passed. */
  const val EXIT_MATCHED = 0

  /** Exit code when a capture comparison is unmatched or the migration gate failed. */
  const val EXIT_UNMATCHED = 1

  /** Exit code when nothing failed, but at least one check or gate is unverified. */
  const val EXIT_UNVERIFIED = 2

  /** Exit code when command-line arguments, input files, or output files are invalid. */
  const val EXIT_USAGE = 64

  /** Command-line synopsis printed on invalid arguments. */
  const val USAGE =
    "usage: equivalence_matcher --reference <dir> --candidate <dir> [--strict] [--gate-windows]" +
      " [--accessibility <mode>] [--test-selectors <mode>]" +
      " [--report-file <file>] [--coverage-json <file>] [--hide-ungraded] [--html <file>]" +
      " [--held <mode>] [--frames <mode>]" +
      " [--html-labels <left>,<right>] [--html-paths <absolute|relative|hide>]"

  /** Command-line entry point that exits the process with [run]'s exit code. */
  @JvmStatic
  fun main(args: Array<String>) {
    exitProcess(run(args, System.out, System.err))
  }

  /**
   * Runs with [args], writes the report to [out] and errors to [err], and returns the exit code.
   */
  fun run(args: Array<String>, out: PrintStream, err: PrintStream): Int =
    runWithName("equivalence_matcher", USAGE, args, out, err)

  internal fun runWithName(
    programName: String,
    usageLine: String,
    args: Array<String>,
    out: PrintStream,
    err: PrintStream,
  ): Int {
    var reference: String? = null
    var candidate: String? = null
    var usedReferenceFlags = false
    var strict = false
    var gateWindows = false
    var accessibilityArg: String? = null
    var testSelectorsArg: String? = null
    var reportFile: String? = null
    var coverageJson: String? = null
    var hideUngraded = false
    var heldArg: String? = null
    var framesArg: String? = null
    var html: String? = null
    var explicitHtmlLabels: Pair<String, String>? = null
    var htmlPaths: ScreenshotReport.PathDisplay = ScreenshotReport.PathDisplay.RELATIVE
    var index = 0
    while (index < args.size) {
      when (args[index]) {
        "--reference" -> {
          reference =
            args.getOrNull(++index)
              ?: return usage(err, programName, usageLine, "no reference directory")
          usedReferenceFlags = true
        }
        "--candidate" -> {
          candidate =
            args.getOrNull(++index)
              ?: return usage(err, programName, usageLine, "no candidate directory")
          usedReferenceFlags = true
        }
        "--legacy" ->
          reference =
            args.getOrNull(++index)
              ?: return usage(err, programName, usageLine, "no legacy directory")
        "--migrated" ->
          candidate =
            args.getOrNull(++index)
              ?: return usage(err, programName, usageLine, "no migrated directory")
        "--strict" -> strict = true
        "--gate-windows" -> gateWindows = true
        "--accessibility" ->
          accessibilityArg =
            args.getOrNull(++index)
              ?: return usage(err, programName, usageLine, "no accessibility mode")
        "--test-selectors" ->
          testSelectorsArg =
            args.getOrNull(++index)
              ?: return usage(err, programName, usageLine, "no test selectors mode")
        "--report-file" ->
          reportFile =
            args.getOrNull(++index) ?: return usage(err, programName, usageLine, "no report file")
        "--coverage-json" ->
          coverageJson =
            args.getOrNull(++index) ?: return usage(err, programName, usageLine, "no coverage file")
        "--hide-ungraded" -> hideUngraded = true
        "--held" ->
          heldArg =
            args.getOrNull(++index) ?: return usage(err, programName, usageLine, "no held mode")
        "--frames" ->
          framesArg =
            args.getOrNull(++index) ?: return usage(err, programName, usageLine, "no frames mode")
        "--html" ->
          html =
            args.getOrNull(++index) ?: return usage(err, programName, usageLine, "no html file")
        "--html-labels" -> {
          val parts = args.getOrNull(++index)?.split(',')
          if (parts == null || parts.size != 2) {
            return usage(err, programName, usageLine, "--html-labels needs <left>,<right>")
          }
          explicitHtmlLabels = Pair(parts[0], parts[1])
        }
        "--html-paths" -> {
          val raw =
            args.getOrNull(++index)
              ?: return usage(
                err,
                programName,
                usageLine,
                "--html-paths needs absolute, relative, or hide",
              )
          htmlPaths =
            ScreenshotReport.PathDisplay.parse(raw)
              ?: return usage(
                err,
                programName,
                usageLine,
                "--html-paths must be absolute, relative, or hide: '$raw'",
              )
        }
        else -> return usage(err, programName, usageLine, "unknown argument '${args[index]}'")
      }
      index++
    }
    // The run options of a configuration file (ui.verifier.config) fill in what the arguments
    // leave out (docs/config.md, "Run options").
    try {
      VerifierConfigFile.install()
    } catch (e: Exception) {
      return fileError(err, programName, e)
    }
    reference = reference ?: runOption(VerifierConfigFile.RunKey.LEGACY_DIR)
    candidate = candidate ?: runOption(VerifierConfigFile.RunKey.MIGRATED_DIR)
    reportFile = reportFile ?: runOption(VerifierConfigFile.RunKey.REPORT_FILE)
    html = html ?: runOption(VerifierConfigFile.RunKey.HTML_FILE)
    strict = strict || runOption(VerifierConfigFile.RunKey.STRICT) == "true"
    if (reference == null || candidate == null) {
      return usage(err, programName, usageLine, "both directories are needed")
    }
    // Under `bazel run`, relative paths name files of the caller's directory.
    reference = CliPaths.resolve(reference)
    candidate = CliPaths.resolve(candidate)
    reportFile = reportFile?.let(CliPaths::resolve)
    coverageJson = coverageJson?.let(CliPaths::resolve)
    html = html?.let(CliPaths::resolve)
    val htmlLabels =
      explicitHtmlLabels ?: if (usedReferenceFlags) Pair("reference", "candidate") else null
    val report =
      try {
        var config = DiffConfig.load(System.getProperties())
        val overrides = LinkedHashMap<String, DiffConfig.Value>()
        if (accessibilityArg != null) {
          overrides["accessibility"] =
            DiffConfig.Value(accessibilityArg, "argument --accessibility")
        }
        if (testSelectorsArg != null) {
          overrides["test_selectors"] =
            DiffConfig.Value(testSelectorsArg, "argument --test-selectors")
        }
        if (heldArg != null) overrides["held"] = DiffConfig.Value(heldArg, "argument --held")
        if (framesArg != null) {
          overrides["frames"] = DiffConfig.Value(framesArg, "argument --frames")
        }
        if (overrides.isNotEmpty()) {
          config = config.withValues(overrides)
        }
        if (hideUngraded) config = config.copy(hideUngraded = true)
        EquivalenceMatcher.match(File(reference), File(candidate), config, strict, gateWindows)
      } catch (e: Exception) {
        return fileError(err, programName, e)
      }
    try {
      writeOutputs(
        report,
        reference,
        candidate,
        reportFile,
        html,
        htmlLabels,
        htmlPaths,
        coverageJson,
        out,
      )
    } catch (e: Exception) {
      return fileError(err, programName, e)
    }
    return when (report.overall) {
      Verdict.MATCHED -> EXIT_MATCHED
      Verdict.UNMATCHED -> EXIT_UNMATCHED
      else -> EXIT_UNVERIFIED
    }
  }

  /**
   * Prints [report] to [out] and writes it to [reportFile], the screenshot page to [html] (reading
   * the captures of [reference] and [candidate] again for their screenshot paths), and the coverage
   * to [coverageJson], for those that are set.
   */
  private fun writeOutputs(
    report: EquivalenceReport,
    reference: String,
    candidate: String,
    reportFile: String?,
    html: String?,
    htmlLabels: Pair<String, String>?,
    htmlPaths: ScreenshotReport.PathDisplay,
    coverageJson: String?,
    out: PrintStream,
  ) {
    val text = EquivalenceMatcher.summary(report, reportFile)
    val motion =
      if (report.motion.isEmpty()) null
      else FrameDiff.summary(report.motion, mode = report.config.frames)
    if (reportFile != null) {
      val file = File(reportFile)
      file.absoluteFile.parentFile?.mkdirs()
      file.writeText(if (motion == null) text + "\n" else "$text\n\n$motion")
    }
    out.println(text)
    if (motion != null) out.println("\n" + motion)
    if (html != null) {
      val referenceCaptures = CaptureFiles.read(File(reference))
      val candidateCaptures = CaptureFiles.read(File(candidate))
      val resolvedLabels =
        htmlLabels
          ?: if (ReportText.isComposeToCompose(report)) Pair("base", "fixed")
          else Pair("legacy", "migrated")
      val page = File(html)
      page.absoluteFile.parentFile?.mkdirs()
      page.writeText(
        ScreenshotReport.html(
          report,
          referenceCaptures,
          candidateCaptures,
          File(reference),
          File(candidate),
          page,
          resolvedLabels,
          htmlPaths,
        )
      )
    }
    if (coverageJson != null) {
      // One object per profile, keyed by profile name, whatever the number of profiles.
      val map = buildJsonObject {
        for ((p, cov) in report.coverage) {
          put(p.name, Json.parseToJsonElement(cov.toJson()))
        }
      }
      val format = Json {
        prettyPrint = true
        prettyPrintIndent = " "
      }
      val jsonContent = format.encodeToString(JsonObject.serializer(), map)
      val file = File(coverageJson)
      file.absoluteFile.parentFile?.mkdirs()
      file.writeText(jsonContent)
    }
  }

  /**
   * Prints why reading or writing a file failed ([e]: a missing, unreadable, or malformed input
   * file, or an output file that cannot be written) and returns [EXIT_USAGE]; rethrows any other
   * exception.
   */
  private fun fileError(err: PrintStream, programName: String, e: Exception): Int {
    val fileError =
      e is IllegalArgumentException ||
        e is IllegalStateException ||
        e is IOException ||
        e is UncheckedIOException
    if (!fileError) throw e
    err.println("$programName: ${e.message ?: e}")
    return EXIT_USAGE
  }

  /** The value of the run option [key] (set by `-D` or a configuration file), or `null`. */
  private fun runOption(key: VerifierConfigFile.RunKey): String? =
    System.getProperty(key.property)?.takeIf { it.isNotEmpty() }

  private fun usage(
    err: PrintStream,
    programName: String,
    usageLine: String,
    problem: String,
  ): Int {
    err.println("$programName: $problem")
    err.println(usageLine)
    return EXIT_USAGE
  }
}
