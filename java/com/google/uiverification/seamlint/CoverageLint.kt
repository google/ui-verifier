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

import java.io.File
import java.io.StringReader
import java.util.TreeMap
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.parsers.ParserConfigurationException
import org.w3c.dom.Element
import org.w3c.dom.NodeList
import org.xml.sax.ErrorHandler
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.SAXParseException

/**
 * The coverage part of R2 (docs/seam_lint.md): how much of the reference screen's code ran while
 * the reference screen was captured, read from a coverage report of that run. A seed whose mock
 * data leaves most of the screen's code unexercised compares little of the screen, even when it
 * shows some content.
 *
 * It reads JaCoCo XML reports (the Gradle build) and LCOV files (`bazel coverage`, which writes
 * `coverage.dat`), tells them apart by their content, and merges the source files that several
 * reports list. Only the source files that match the screen sources count, or every source file of
 * the reports when no screen source is given.
 */
object CoverageLint {

  /** The line coverage, in percent, below which R2 warns. */
  const val DEFAULT_MIN_COVERAGE = 50

  /**
   * R2, coverage: measures the line and branch coverage of [screenSources] in [reports] and checks
   * the line coverage against [minCoverage] percent. A report that cannot be read throws an
   * [IllegalArgumentException].
   */
  fun checkReports(
    reports: List<File>,
    screenSources: List<String>,
    minCoverage: Int = DEFAULT_MIN_COVERAGE,
  ): SeamLintReport = check(read(reports), screenSources, minCoverage)

  /**
   * [checkReports] of source files already read: the report has the [CoverageMetrics] of the files
   * that match [screenSources] (all of [files] when [screenSources] is empty) and these findings:
   * * a warning when the matching files have no executable line;
   * * a warning when their line coverage is below [minCoverage] percent, naming the files with the
   *   lowest coverage and their uncovered lines, and a note otherwise;
   * * a note for each screen source that matches no file of the report.
   */
  fun check(
    files: List<FileCoverage>,
    screenSources: List<String>,
    minCoverage: Int = DEFAULT_MIN_COVERAGE,
  ): SeamLintReport {
    require(minCoverage in 0..100) { "The minimum coverage $minCoverage is not from 0 to 100" }
    val findings = ArrayList<SeamFinding>()
    val scoped =
      when {
        screenSources.isEmpty() -> files
        else -> {
          val matched = LinkedHashSet<FileCoverage>()
          for (source in screenSources) {
            val matches = matching(source, files)
            when {
              matches.isEmpty() ->
                findings += note("the screen source $source is not in the coverage report")
              matches.size > 1 ->
                findings +=
                  note(
                    "the screen source $source matches ${matches.size} files of the coverage " +
                      "report, which all count: ${matches.joinToString { it.path }}"
                  )
            }
            matched += matches
          }
          matched.sortedBy { it.path }
        }
      }
    val metrics =
      CoverageMetrics(
        coveredLines = scoped.sumOf { it.coveredLines },
        totalLines = scoped.sumOf { it.totalLines },
        coveredBranches = scoped.sumOf { it.coveredBranches },
        totalBranches = scoped.sumOf { it.totalBranches },
        files = scoped,
      )
    val scope = if (screenSources.isEmpty()) "the coverage report" else "the screen sources"
    when {
      metrics.totalLines == 0 -> {
        val message =
          when {
            screenSources.isEmpty() ->
              "the coverage report has no executable lines; check that the reference capture " +
                "ran with coverage"
            else ->
              "the coverage report has no executable lines of the screen sources; check that " +
                "the reference capture ran with coverage and that --screen-source names the " +
                "screen's files"
          }
        findings += SeamFinding(SeamRule.R2, Severity.WARN, message, details = reportedFiles(files))
      }
      metrics.coveredLines * 100L < minCoverage * metrics.totalLines.toLong() -> {
        findings +=
          SeamFinding(
            SeamRule.R2,
            Severity.WARN,
            "the reference capture ran ${metrics.summary()} of $scope, below the recommended " +
              "$minCoverage% of lines; enrich the mock data of seed() so that the screen runs " +
              "more of its code",
            details = lowestCovered(scoped),
          )
      }
      else -> {
        findings +=
          note(
            "the reference capture ran ${metrics.summary()} of $scope, at least the " +
              "recommended $minCoverage% of lines"
          )
      }
    }
    return SeamLintReport(findings, coverage = metrics)
  }

  /**
   * The source files of [reports], each a JaCoCo XML report or an LCOV file, merged by path: a line
   * or a branch counts as covered when any report covers it. A JaCoCo report gives only the counts
   * of missed and covered branches of a line, not which branches, so the branches of a line in two
   * JaCoCo reports merge as the larger covered count; reports of the two formats for one file are
   * not merged branch by branch.
   */
  fun read(reports: List<File>): List<FileCoverage> {
    val sources = TreeMap<String, SourceData>()
    for (report in reports) {
      require(report.isFile) { "No coverage report ${report.path}" }
      readInto(report.readText(), report.path, sources)
    }
    return sources.values.map { it.toFileCoverage() }
  }

  /** The source files of [text], a JaCoCo XML report or an LCOV file named [name] in errors. */
  fun parse(text: String, name: String = "the coverage report"): List<FileCoverage> {
    val sources = TreeMap<String, SourceData>()
    readInto(text, name, sources)
    return sources.values.map { it.toFileCoverage() }
  }

  private fun readInto(text: String, name: String, sources: MutableMap<String, SourceData>) {
    val content = text.removePrefix(BYTE_ORDER_MARK).trimStart()
    when {
      content.startsWith("<") -> readJacoco(content, name, sources)
      content.isEmpty() || content.lineSequence().any { isLcovLine(it.trim()) } ->
        readLcov(content, name, sources)
      else -> throw IllegalArgumentException("$name is neither a JaCoCo XML report nor LCOV")
    }
  }

  private fun isLcovLine(line: String): Boolean =
    line == END_OF_RECORD || line.startsWith("SF:") || line.startsWith("TN:")

  /**
   * Reads a JaCoCo XML report: the `<line>` elements of each `<sourcefile>` of each `<package>`, or
   * its `LINE` and `BRANCH` counters when it has no `<line>`. The DTD that JaCoCo names in its
   * `<!DOCTYPE>` is neither loaded nor validated against, and external entities are not resolved,
   * so reading needs no network and cannot read other files.
   */
  private fun readJacoco(text: String, name: String, sources: MutableMap<String, SourceData>) {
    val document =
      try {
        val builder = secureDocumentBuilderFactory().newDocumentBuilder()
        builder.setEntityResolver { _, _ -> InputSource(StringReader("")) }
        builder.setErrorHandler(FailOnError)
        builder.parse(InputSource(StringReader(text)))
      } catch (e: SAXException) {
        throw IllegalArgumentException("$name is not a readable JaCoCo XML report: ${e.message}", e)
      } catch (e: ParserConfigurationException) {
        throw IllegalArgumentException("$name cannot be parsed: ${e.message}", e)
      }
    val root = document.documentElement.tagName
    require(root == "report") { "$name is an XML file but not a JaCoCo report (root <$root>)" }
    for (pkg in elements(document.getElementsByTagName("package"))) {
      val packageName = pkg.getAttribute("name")
      for (sourceFile in children(pkg, "sourcefile")) {
        val fileName = sourceFile.getAttribute("name")
        val path = normalize(if (packageName.isEmpty()) fileName else "$packageName/$fileName")
        val source = sources.getOrPut(path) { SourceData(path) }
        val lines = children(sourceFile, "line")
        for (line in lines) {
          val number = count(line, "nr", name)
          val missedBranches = count(line, "mb", name)
          val coveredBranches = count(line, "cb", name)
          source.hitLine(number, count(line, "ci", name) > 0)
          for (branch in 0 until missedBranches + coveredBranches) {
            source.hitBranch(number, "$branch", branch < coveredBranches)
          }
        }
        if (lines.isEmpty()) {
          for (counter in children(sourceFile, "counter")) {
            val covered = count(counter, "covered", name)
            val counts = Counts(covered, covered + count(counter, "missed", name))
            when (counter.getAttribute("type")) {
              "LINE" -> source.lineSummary = counts.mergedWith(source.lineSummary)
              "BRANCH" -> source.branchSummary = counts.mergedWith(source.branchSummary)
            }
          }
        }
      }
    }
  }

  private fun secureDocumentBuilderFactory(): DocumentBuilderFactory =
    DocumentBuilderFactory.newDefaultInstance().apply {
      isValidating = false
      isNamespaceAware = false
      isXIncludeAware = false
      isExpandEntityReferences = false
      setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
      setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
      setFeature("http://xml.org/sax/features/external-general-entities", false)
      setFeature("http://xml.org/sax/features/external-parameter-entities", false)
      setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "")
      setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "")
    }

  /**
   * Reads an LCOV file: `SF:` starts the record of a source file, `DA:<line>,<hits>` counts a line,
   * `BRDA:<line>,<block>,<branch>,<taken>` a branch (`-` when its line never ran), and
   * `end_of_record` ends the record. `LF:` / `LH:` and `BRF:` / `BRH:` count the lines and branches
   * of a record without `DA:` or `BRDA:` lines.
   */
  private fun readLcov(text: String, name: String, sources: MutableMap<String, SourceData>) {
    var source: SourceData? = null
    var lineSummary = Counts.ZERO
    var branchSummary = Counts.ZERO
    for ((index, rawLine) in text.lines().withIndex()) {
      val line = rawLine.trim()
      val where = "$name line ${index + 1}"
      val key = line.substringBefore(':')
      val value = line.substringAfter(':', "")
      when {
        line == END_OF_RECORD -> {
          source?.let { summarize(it, lineSummary, branchSummary) }
          source = null
        }
        key == "SF" -> {
          source?.let { summarize(it, lineSummary, branchSummary) }
          val path = normalize(value)
          source = sources.getOrPut(path) { SourceData(path) }
          lineSummary = Counts.ZERO
          branchSummary = Counts.ZERO
        }
        else -> {
          val current = source
          when {
            current == null -> {}
            key == "DA" -> {
              val fields = value.split(',')
              val hits = number(fields.getOrNull(1), where)
              current.hitLine(int(fields[0], where), hits > 0)
            }
            key == "BRDA" -> {
              val fields = value.split(',')
              require(fields.size >= 4) { "$where is not BRDA:<line>,<block>,<branch>,<taken>" }
              val taken = fields[3] != "-" && number(fields[3], where) > 0
              current.hitBranch(int(fields[0], where), "${fields[1]},${fields[2]}", taken)
            }
            key == "LF" -> lineSummary = lineSummary.copy(total = int(value, where))
            key == "LH" -> lineSummary = lineSummary.copy(covered = int(value, where))
            key == "BRF" -> branchSummary = branchSummary.copy(total = int(value, where))
            key == "BRH" -> branchSummary = branchSummary.copy(covered = int(value, where))
          }
        }
      }
    }
    source?.let { summarize(it, lineSummary, branchSummary) }
  }

  private fun summarize(source: SourceData, lines: Counts, branches: Counts) {
    require(lines.covered <= lines.total) {
      "${source.path} has LH:${lines.covered} above LF:${lines.total}"
    }
    require(branches.covered <= branches.total) {
      "${source.path} has BRH:${branches.covered} above BRF:${branches.total}"
    }
    if (lines.total > 0) source.lineSummary = lines.mergedWith(source.lineSummary)
    if (branches.total > 0) source.branchSummary = branches.mergedWith(source.branchSummary)
  }

  /**
   * The files of [files] that [source] names: those whose paths share the most trailing path
   * segments with it, at least the file name. A screen source given by file name alone matches
   * every file of that name; a longer path picks the file of the same package or directory. Two
   * paths that both go on past their common trailing segments name different packages, so they do
   * not match (`com/foo/A.kt` is not `com/bar/A.kt`).
   */
  private fun matching(source: String, files: List<FileCoverage>): List<FileCoverage> {
    val wanted = segments(source)
    val scored =
      files.associateWith { file ->
        val path = segments(file.path)
        val common = commonSuffix(wanted, path)
        if (common == minOf(wanted.size, path.size)) common else 0
      }
    val best = scored.values.maxOrNull() ?: 0
    return if (best == 0) emptyList() else scored.filterValues { it == best }.keys.toList()
  }

  private fun commonSuffix(a: List<String>, b: List<String>): Int {
    var length = 0
    while (length < a.size && length < b.size && a[a.size - 1 - length] == b[b.size - 1 - length]) {
      length++
    }
    return length
  }

  private fun segments(path: String): List<String> =
    normalize(path).split('/').filter { it.isNotEmpty() && it != "." }

  private fun normalize(path: String): String = path.trim().replace('\\', '/').removePrefix("./")

  private fun note(message: String): SeamFinding = SeamFinding(SeamRule.R2, Severity.INFO, message)

  /** The files with the lowest line coverage first, with their uncovered lines. */
  private fun lowestCovered(files: List<FileCoverage>): String {
    val sorted =
      files
        .filter { it.totalLines > 0 }
        .sortedWith(compareBy({ it.coveredLines.toDouble() / it.totalLines }, { it.path }))
    val lines =
      sorted.take(MAX_LISTED_FILES).map { file ->
        val uncovered = lineRanges(file.uncoveredLines)
        when {
          uncovered.isEmpty() -> "${file.path}: ${file.summary()}"
          else -> "${file.path}: ${file.summary()}; uncovered lines $uncovered"
        }
      }
    val more = sorted.size - MAX_LISTED_FILES
    return (if (more > 0) lines + "... and $more more files" else lines).joinToString("\n")
  }

  /** The source files that [files] lists, for a report in which no screen source was found. */
  private fun reportedFiles(files: List<FileCoverage>): String {
    val listed = files.take(MAX_LISTED_FILES).joinToString { it.path }
    return when {
      files.isEmpty() -> "the coverage report lists no source files"
      files.size > MAX_LISTED_FILES -> "the coverage report lists ${files.size} files: $listed, ..."
      else -> "the coverage report lists ${files.size} files: $listed"
    }
  }

  /** [lines], sorted, as ranges (`12-18, 22`), the first [MAX_LISTED_RANGES] of them. */
  private fun lineRanges(lines: List<Int>): String {
    val ranges = ArrayList<IntRange>()
    for (line in lines.sorted()) {
      val last = ranges.lastOrNull()
      when {
        last != null && line == last.last + 1 -> ranges[ranges.size - 1] = last.first..line
        last != null && line == last.last -> {}
        else -> ranges += line..line
      }
    }
    val shown =
      ranges.take(MAX_LISTED_RANGES).joinToString { range ->
        if (range.first == range.last) "${range.first}" else "${range.first}-${range.last}"
      }
    return if (ranges.size > MAX_LISTED_RANGES) "$shown, ..." else shown
  }

  private fun elements(nodes: NodeList): List<Element> =
    (0 until nodes.length).map { nodes.item(it) }.filterIsInstance<Element>()

  private fun children(parent: Element, tag: String): List<Element> =
    elements(parent.childNodes).filter { it.tagName == tag }

  /** The non-negative integer attribute [attribute] of [element], 0 when it is missing. */
  private fun count(element: Element, attribute: String, name: String): Int {
    val value = element.getAttribute(attribute)
    if (value.isEmpty()) return 0
    return value.toIntOrNull()?.takeIf { it >= 0 }
      ?: throw IllegalArgumentException(
        "$name has <${element.tagName} $attribute=\"$value\">, not a count"
      )
  }

  /** [value] as a non-negative count that fits in an `Int`, or an error naming [where]. */
  private fun int(value: String?, where: String): Int {
    val n = number(value, where)
    require(n <= Int.MAX_VALUE) { "$where has '$value', larger than ${Int.MAX_VALUE}" }
    return n.toInt()
  }

  private fun number(value: String?, where: String): Long =
    value?.trim()?.toLongOrNull()?.takeIf { it >= 0 }
      ?: throw IllegalArgumentException("$where has '$value', not a count")

  /** Fails on every parse error, rather than printing it, and ignores warnings. */
  private object FailOnError : ErrorHandler {
    override fun warning(exception: SAXParseException) {}

    override fun error(exception: SAXParseException): Unit = throw exception

    override fun fatalError(exception: SAXParseException): Unit = throw exception
  }

  /** A count of covered items out of a total, such as the lines of a source file. */
  private data class Counts(val covered: Int, val total: Int) {
    /** The larger count of each, since two reports of one run list the same items. */
    fun mergedWith(other: Counts?): Counts =
      if (other == null) this else Counts(maxOf(covered, other.covered), maxOf(total, other.total))

    companion object {
      val ZERO = Counts(0, 0)
    }
  }

  /** What the reports read so far list of one source file. */
  private class SourceData(val path: String) {
    /** Whether each executable line ran, by line number. */
    val lines = TreeMap<Int, Boolean>()

    /** Whether each branch was taken, by line number and branch key. */
    val branches = TreeMap<Int, MutableMap<String, Boolean>>()

    /** The line counts of a report that has no per-line data for this file, or `null`. */
    var lineSummary: Counts? = null

    /** The branch counts of a report that has no per-branch data for this file, or `null`. */
    var branchSummary: Counts? = null

    fun hitLine(line: Int, covered: Boolean) {
      lines[line] = covered || lines[line] == true
    }

    fun hitBranch(line: Int, key: String, taken: Boolean) {
      val lineBranches = branches.getOrPut(line) { LinkedHashMap() }
      lineBranches[key] = taken || lineBranches[key] == true
    }

    fun toFileCoverage(): FileCoverage {
      val lineCounts =
        when {
          lines.isNotEmpty() -> Counts(lines.values.count { it }, lines.size)
          else -> lineSummary ?: Counts.ZERO
        }
      val allBranches = branches.values.flatMap { it.values }
      val branchCounts =
        when {
          allBranches.isNotEmpty() -> Counts(allBranches.count { it }, allBranches.size)
          else -> branchSummary ?: Counts.ZERO
        }
      return FileCoverage(
        path = path,
        coveredLines = lineCounts.covered,
        totalLines = lineCounts.total,
        coveredBranches = branchCounts.covered,
        totalBranches = branchCounts.total,
        uncoveredLines = lines.filterValues { !it }.keys.toList(),
      )
    }
  }

  private const val BYTE_ORDER_MARK = "\uFEFF"
  private const val END_OF_RECORD = "end_of_record"
  private const val MAX_LISTED_FILES = 10
  private const val MAX_LISTED_RANGES = 8
}
