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

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.Argb
import com.google.uiverification.aspect.CaptureConditions
import com.google.uiverification.aspect.CaptureFiles
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.aspect.GateFacts
import com.google.uiverification.aspect.GateRoot
import com.google.uiverification.aspect.GateView
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.NodeOrigin
import com.google.uiverification.aspect.ProbedState
import com.google.uiverification.aspect.ProfileCaptures
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.ReportOnly
import com.google.uiverification.aspect.ScreenState
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TextStyle
import com.google.uiverification.aspect.TraceCapture
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.util.Properties
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/**
 * Checks [EquivalenceMatcher] and [EquivalenceMatcherMain]: the screen diff, the trace diff, and the migration gate run
 * from capture files alone.
 */
@OptIn(ReportOnly::class)
@RunWith(JUnit4::class)
class FileDiffTest {

  @get:Rule val folder = TemporaryFolder()

  private val dir: File
    get() = folder.root

  @Test
  fun equivalentCapturesMatchAndPassTheGate() {
    val report = diff(side(), side(migrated = true))

    assertWithMessage(EquivalenceMatcher.summary(report)).that(report.overall).isEqualTo(Verdict.MATCHED)
    assertThat(report.traces.getValue(PROFILE).reports.single().name).isEqualTo("open")
    assertThat(EquivalenceMatcher.summary(report))
      .endsWith(
        "diff: MATCHED (behavior: MATCHED; component: MATCHED); style: MATCHED (does not decide)" +
          "; migration gate: PASS; overall: MATCHED"
      )
  }

  @Test
  fun aDifferenceInATraceIsCaught() {
    val report = diff(side(), side(migrated = true, traceText = "Other"))

    assertThat(report.screens.verdict).isEqualTo(Verdict.MATCHED)
    assertThat(report.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(report.overall).isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun aStyleDifferenceOnTheScreenIsReportedApart() {
    val report = diff(side(), side(migrated = true, screenColor = BLUE))

    assertThat(report.screens.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(report.styleVerdict).isEqualTo(Verdict.UNMATCHED)
    // Style does not decide the developer verdict.
    assertThat(report.verdict).isEqualTo(Verdict.MATCHED)
    assertThat(report.overall).isEqualTo(Verdict.MATCHED)
    assertThat(EquivalenceMatcher.summary(report)).contains("style: UNMATCHED (does not decide)")
  }

  @Test
  fun aComponentDifferenceInATraceIsCaught() {
    val report = diff(side(), side(migrated = true, traceText = "Other"))

    assertThat(report.verdict(Category.COMPONENT)).isEqualTo(Verdict.UNMATCHED)
    assertThat(report.overall).isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun anExplorationThatRanOutOfBudgetIsReportedFirstInTheCoverage() {
    val legacy = File(write("legacy", side()))
    val migrated = File(write("migrated", side(migrated = true)))
    File(File(legacy, PROFILE.name), EquivalenceMatcher.EXPLORATION_FILE)
      .writeText(
        """{"version":1,"budgetExhausted":"probe budget of 20 probes reached at level 2"}"""
      )

    val report = EquivalenceMatcher.match(legacy, migrated)

    val coverage = report.coverage.getValue(PROFILE)
    assertThat(coverage.notes.single()).contains("probe budget of 20 probes reached at level 2")
    assertThat(coverage.summary()).startsWith("INCOMPLETE: exploration stopped early")
    assertThat(coverage.toJson()).contains("probe budget of 20")
    // A complete exploration adds nothing.
    assertThat(EquivalenceMatcher.explorationNote(File(migrated, PROFILE.name))).isNull()
  }

  @Test
  fun hidingUngradedFindingsKeepsTheVerdictAndDropsStyle() {
    val legacy = File(write("legacy", side()))
    // A style difference on the screen and a component difference in the trace.
    val migrated =
      File(write("migrated", side(migrated = true, screenColor = BLUE, traceText = "Other")))

    val shown = EquivalenceMatcher.match(legacy, migrated, DiffConfig(hideUngraded = false))
    val hidden = EquivalenceMatcher.match(legacy, migrated, DiffConfig(hideUngraded = true))
    val shownText = EquivalenceMatcher.summary(shown)
    val hiddenText = EquivalenceMatcher.summary(hidden)

    assertThat(hidden.verdict).isEqualTo(shown.verdict)
    assertThat(hidden.overall).isEqualTo(shown.overall)
    assertThat(shownText).contains("style")
    assertThat(hiddenText).doesNotContain("style")
    assertThat(hiddenText).doesNotContain(ReportText.STYLE_DETAILS)
    // The component finding of the trace is still there.
    assertThat(hiddenText).contains("Other")
    assertThat(hiddenText.lines().last())
      .isEqualTo(
        "diff: UNMATCHED (behavior: MATCHED; component: UNMATCHED); migration gate: PASS;" +
          " overall: UNMATCHED"
      )
    // The command line flag, the system property, and the environment variable turn it on.
    assertThat(DiffConfig.hideUngradedByDefault(property = "true", env = null)).isTrue()
    assertThat(DiffConfig.hideUngradedByDefault(property = null, env = "1")).isTrue()
    assertThat(DiffConfig.hideUngradedByDefault(property = null, env = null)).isFalse()
    // An explicit false (from a configuration file or -D) wins over the environment variable.
    assertThat(DiffConfig.hideUngradedByDefault(property = "false", env = "1")).isFalse()
    val fromProperties = Properties()
    fromProperties.setProperty(DiffConfig.HIDE_UNGRADED_PROPERTY, "true")
    assertThat(DiffConfig.load(fromProperties).hideUngraded).isTrue()
    // The summaries read the setting from the report's configuration, without a wrapper.
    assertThat(ReportText.compact(hidden)).doesNotContain("style")
    val out = ByteArrayOutputStream()
    val exitCode =
      EquivalenceMatcherMain.run(
        arrayOf("--legacy", legacy.path, "--migrated", migrated.path, "--hide-ungraded"),
        PrintStream(out),
        PrintStream(ByteArrayOutputStream()),
      )
    assertThat(exitCode).isEqualTo(EquivalenceMatcherMain.EXIT_UNMATCHED)
    assertThat(out.toString()).doesNotContain("style")
  }

  @Test
  fun aViewUnderTheMigratedRootFailsTheGate() {
    val report = diff(side(), side(migrated = true, legacyView = true))

    assertThat(report.verdict).isEqualTo(Verdict.MATCHED)
    assertThat(report.gateVerdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(report.overall).isEqualTo(Verdict.UNMATCHED)
    assertThat(EquivalenceMatcher.summary(report)).contains("migration gate: FAIL")
  }

  @Test
  fun migratedCaptureWithoutGateFactsIsUnverified() {
    val report = diff(side(), side())

    assertThat(report.verdict).isEqualTo(Verdict.MATCHED)
    assertThat(report.gateVerdict).isEqualTo(Verdict.UNVERIFIED)
    assertThat(report.overall).isEqualTo(Verdict.UNVERIFIED)
  }

  @Test
  fun profileOnOneSideOnlyIsUnverified() {
    val tablet = PROFILE.copy(name = "tablet")
    val report = diff(side() + side(profile = tablet), side(migrated = true))

    assertThat(report.verdict).isEqualTo(Verdict.UNVERIFIED)
    assertThat(report.checks.single().dimension).isEqualTo("${EquivalenceMatcher.PROFILE_TRACES} tablet")
    assertThat(EquivalenceMatcher.summary(report)).contains("UNVERIFIED profile traces tablet")
  }

  @Test
  fun emptySideIsUnverified() {
    val report = diff(emptyMap(), side(migrated = true))

    assertThat(report.overall).isNotEqualTo(Verdict.MATCHED)
    assertThat(report.checks.map { it.dimension }).contains(EquivalenceMatcher.CAPTURES)
    assertThat(diff(side(), emptyMap()).gateVerdict).isEqualTo(Verdict.UNVERIFIED)
  }

  @Test
  fun strictDiffNeedsStrictCaptures() {
    val plain = EquivalenceMatcher.match(side(), side(migrated = true), strict = true)
    val strict =
      EquivalenceMatcher.match(side(strict = true), side(migrated = true, strict = true), strict = true)

    assertThat(plain.overall).isEqualTo(Verdict.UNVERIFIED)
    assertWithMessage(EquivalenceMatcher.summary(strict)).that(strict.overall).isEqualTo(Verdict.MATCHED)
  }

  @Test
  fun mainReadsTheFilesAndExitsWithTheVerdict() {
    val legacy = write("legacy", side())
    val matched = write("matched", side(migrated = true))
    val failed = write("failed", side(migrated = true, legacyView = true))
    val unverified = write("unverified", side())

    assertThat(run("--legacy", legacy, "--migrated", matched)).isEqualTo(EquivalenceMatcherMain.EXIT_MATCHED)
    assertThat(run("--legacy", legacy, "--migrated", failed)).isEqualTo(EquivalenceMatcherMain.EXIT_UNMATCHED)
    assertThat(run("--legacy", legacy, "--migrated", unverified))
      .isEqualTo(EquivalenceMatcherMain.EXIT_UNVERIFIED)
    assertThat(run("--legacy", legacy, "--migrated", matched, "--strict"))
      .isEqualTo(EquivalenceMatcherMain.EXIT_UNVERIFIED)
    assertThat(run("--legacy", legacy)).isEqualTo(EquivalenceMatcherMain.EXIT_USAGE)
    assertThat(run("--legacy", legacy, "--migrated", matched, "--fast"))
      .isEqualTo(EquivalenceMatcherMain.EXIT_USAGE)
    assertThat(run("--legacy", legacy, "--migrated", matched, "--accessibility", "bad"))
      .isEqualTo(EquivalenceMatcherMain.EXIT_USAGE)
    assertThat(run("--legacy", legacy, "--migrated", matched, "--accessibility", "strict"))
      .isEqualTo(EquivalenceMatcherMain.EXIT_UNVERIFIED)
    assertThat(run("--legacy", legacy, "--migrated", matched, "--accessibility", "report"))
      .isEqualTo(EquivalenceMatcherMain.EXIT_MATCHED)
    assertThat(run("--legacy", legacy, "--migrated", File(dir, "none").path))
      .isEqualTo(EquivalenceMatcherMain.EXIT_USAGE)
  }

  @Test
  fun mainPrintsTheReport() {
    val out = ByteArrayOutputStream()
    val code =
      EquivalenceMatcherMain.run(
        arrayOf("--legacy", write("l", side()), "--migrated", write("m", side(migrated = true))),
        PrintStream(out),
        PrintStream(ByteArrayOutputStream()),
      )

    assertThat(code).isEqualTo(EquivalenceMatcherMain.EXIT_MATCHED)
    assertThat(out.toString()).contains("== compact ==\nmigration gate: PASS")
    assertThat(out.toString()).contains("=== trace: open ===")
  }

  private fun diff(
    legacy: Map<DisplayProfile, ProfileCaptures>,
    migrated: Map<DisplayProfile, ProfileCaptures>,
  ): EquivalenceReport =
    EquivalenceMatcher.match(File(write("legacy", legacy)), File(write("migrated", migrated)))

  private var written = 0

  /** Writes [side] to a new directory named after [name], and returns its path. */
  private fun write(name: String, side: Map<DisplayProfile, ProfileCaptures>): String {
    val sideDir = File(dir, "${name}_${written++}")
    check(sideDir.mkdirs())
    for ((profile, captures) in side) CaptureFiles.write(sideDir, profile, captures)
    return sideDir.path
  }

  private fun run(vararg args: String): Int =
    EquivalenceMatcherMain.run(
      arrayOf(*args),
      PrintStream(ByteArrayOutputStream()),
      PrintStream(ByteArrayOutputStream()),
    )

  /**
   * One side: a screen with a text, and a trace `open` whose initial state shows [traceText]. A
   * migrated side records gate facts: a host under the root, and a View too with [legacyView].
   */
  private fun side(
    profile: DisplayProfile = PROFILE,
    migrated: Boolean = false,
    traceText: String = "Title",
    screenColor: Argb = RED,
    legacyView: Boolean = false,
    strict: Boolean = false,
  ): Map<DisplayProfile, ProfileCaptures> {
    val views =
      if (legacyView) {
        listOf(GateView(PxRect(0f, 0f, 10f, 10f), NodeOrigin.VIEW, true, false, null, null))
      } else {
        emptyList()
      }
    val gate =
      if (migrated) GateFacts(listOf(GateRoot(PxRect(0f, 0f, 720f, 1280f), null, 1, views)))
      else null
    val screen = capture("Title", screenColor, gate, strict)
    val trace = TraceCapture("open", capture(traceText, RED, gate, strict))
    return mapOf(profile to ProfileCaptures(screen, listOf(trace)))
  }

  private fun capture(text: String, color: Argb, gate: GateFacts?, strict: Boolean): CaptureResult {
    val aspect =
      TextAspect(
        NodeId("0/0"),
        PxRect(10f, 10f, 210f, 40f),
        "text 0/0",
        text = text,
        lineCount = 1,
        firstBaseline = 34f,
        lastBaseline = 34f,
        style = TextStyle(color = color, fontSize = 32f, fontWeight = 400, italic = false),
      )
    val state = ScreenState(listOf(aspect), gate = gate)
    val conditions =
      CaptureConditions(360, 640, 1f, CaptureConditions.LayoutDirection.LTR, false, strict = strict)
    return CaptureResult(2f, conditions, state, ProbedState(state, emptyList(), null, true))
  }

  private companion object {
    val PROFILE = DisplayProfile("compact", 360, 640, "xhdpi")
    val RED = Argb(0xFFFF0000.toInt())
    val BLUE = Argb(0xFF0000FF.toInt())
  }
}
