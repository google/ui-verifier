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
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/**
 * Checks [EquivalenceMatcher] and [EquivalenceMatcherMain], including `--reference` / `--candidate`
 * flags and `--legacy` / `--migrated` alias flags.
 */
@OptIn(ReportOnly::class)
@RunWith(JUnit4::class)
class EquivalenceMatcherTest {

  @get:Rule val folder = TemporaryFolder()

  private val dir: File
    get() = folder.root

  @Test
  fun equivalentCapturesMatch() {
    val reference = File(write("reference", side()))
    val candidate = File(write("candidate", side(migrated = true)))

    val report: EquivalenceReport = EquivalenceMatcher.match(reference, candidate)

    assertWithMessage(EquivalenceMatcher.summary(report))
      .that(report.overall)
      .isEqualTo(Verdict.MATCHED)
  }

  @Test
  fun mainAcceptsReferenceAndCandidateFlags() {
    val reference = write("reference", side())
    val matched = write("matched", side(migrated = true))
    val unmatched = write("unmatched", side(migrated = true, traceText = "Changed"))
    val out = ByteArrayOutputStream()
    val err = ByteArrayOutputStream()

    val matchCode =
      EquivalenceMatcherMain.run(
        arrayOf("--reference", reference, "--candidate", matched),
        PrintStream(out),
        PrintStream(err),
      )
    val unmatchCode =
      EquivalenceMatcherMain.run(
        arrayOf("--reference", reference, "--candidate", unmatched),
        PrintStream(ByteArrayOutputStream()),
        PrintStream(ByteArrayOutputStream()),
      )

    assertThat(matchCode).isEqualTo(EquivalenceMatcherMain.EXIT_MATCHED)
    assertThat(unmatchCode).isEqualTo(EquivalenceMatcherMain.EXIT_UNMATCHED)
    assertThat(out.toString()).contains("migration gate: PASS")
    assertThat(err.toString()).isEmpty()
  }

  /**
   * A candidate that keeps a legacy View under its migrated root fails the gate (EXIT_UNMATCHED), a
   * profile captured on one side only is UNVERIFIED (EXIT_UNVERIFIED), and both entry points and
   * mixed flags agree.
   */
  @Test
  fun mainExitsByTheGateAndByProfilesCapturedOnOneSide() {
    val reference = write("reference", side())
    val legacyView = write("legacy_view", side(migrated = true, legacyView = true))
    val otherProfile = DisplayProfile("tablet", 800, 1280, "xhdpi")
    val oneSided = write("one_sided", side(migrated = true) + side(otherProfile, migrated = true))
    fun exit(vararg args: String): Int =
      EquivalenceMatcherMain.run(
        arrayOf(*args),
        PrintStream(ByteArrayOutputStream()),
        PrintStream(ByteArrayOutputStream()),
      )

    assertThat(exit("--reference", reference, "--candidate", legacyView))
      .isEqualTo(EquivalenceMatcherMain.EXIT_UNMATCHED)
    assertThat(exit("--legacy", reference, "--migrated", legacyView))
      .isEqualTo(EquivalenceMatcherMain.EXIT_UNMATCHED)
    assertThat(exit("--reference", reference, "--candidate", oneSided))
      .isEqualTo(EquivalenceMatcherMain.EXIT_UNVERIFIED)
    // Mixed flags name the same two directories.
    assertThat(exit("--reference", reference, "--migrated", legacyView))
      .isEqualTo(EquivalenceMatcherMain.EXIT_UNMATCHED)
  }

  @Test
  fun mainRemainsCompatibleWithLegacyAndMigratedFlags() {
    val legacy = write("legacy", side())
    val migrated = write("migrated", side(migrated = true))
    val err = ByteArrayOutputStream()

    val okCode =
      EquivalenceMatcherMain.run(
        arrayOf("--legacy", legacy, "--migrated", migrated),
        PrintStream(ByteArrayOutputStream()),
        PrintStream(ByteArrayOutputStream()),
      )
    val badCode =
      EquivalenceMatcherMain.run(
        arrayOf("--reference", legacy),
        PrintStream(ByteArrayOutputStream()),
        PrintStream(err),
      )

    assertThat(okCode).isEqualTo(EquivalenceMatcherMain.EXIT_MATCHED)
    assertThat(badCode).isEqualTo(EquivalenceMatcherMain.EXIT_USAGE)
    assertThat(err.toString()).contains("equivalence_matcher: both directories are needed")
  }

  @Test
  fun mainRejectsAModeFlagWithoutAValue() {
    val legacy = write("legacy", side())
    val migrated = write("migrated", side(migrated = true))
    for (flag in listOf("--accessibility", "--test-selectors")) {
      val err = ByteArrayOutputStream()
      val code =
        EquivalenceMatcherMain.run(
          arrayOf("--reference", legacy, "--candidate", migrated, flag),
          PrintStream(ByteArrayOutputStream()),
          PrintStream(err),
        )
      assertThat(code).isEqualTo(EquivalenceMatcherMain.EXIT_USAGE)
      assertThat(err.toString()).contains("mode")
    }
  }

  /**
   * A file that cannot be read or written exits with EXIT_USAGE, never EXIT_UNMATCHED: an output
   * path that is a directory, and a malformed capture file.
   */
  @Test
  fun mainExitsWithUsageOnAFileError() {
    val reference = write("reference", side())
    val candidate = write("candidate", side(migrated = true))
    val corrupt = write("corrupt", side(migrated = true))
    File(corrupt, "${PROFILE.name}/${CaptureFiles.SCREEN_FILE}").writeText("{ not json")
    val directory = File(dir, "a_directory").apply { check(mkdirs()) }.path
    fun exit(vararg args: String): Pair<Int, String> {
      val err = ByteArrayOutputStream()
      val code =
        EquivalenceMatcherMain.run(
          arrayOf("--reference", reference, *args),
          PrintStream(ByteArrayOutputStream()),
          PrintStream(err),
        )
      return Pair(code, err.toString())
    }

    for (flag in listOf("--html", "--report-file", "--coverage-json")) {
      val (code, err) = exit("--candidate", candidate, flag, directory)
      assertWithMessage(flag).that(code).isEqualTo(EquivalenceMatcherMain.EXIT_USAGE)
      assertWithMessage(flag).that(err).startsWith("equivalence_matcher: ")
    }
    val (code, err) = exit("--candidate", corrupt)
    assertThat(code).isEqualTo(EquivalenceMatcherMain.EXIT_USAGE)
    assertThat(err).startsWith("equivalence_matcher: ")
  }

  @Test
  fun mixedScreenOnly_legacyWithTracesVsMigratedScreenOnly_flagsMissingTraces() {
    val dark = DisplayProfile.PHONE_COMPACT_DARK
    val darkScreenOnly = dark.copy(screenOnly = true)
    val legacyScreen = capture("Title", gate = null, night = true)
    val migratedGate =
      GateFacts(listOf(GateRoot(PxRect(0f, 0f, 720f, 1280f), null, 1, emptyList())))
    val migratedScreen = capture("Title", gate = migratedGate, night = true)
    val legacy =
      mapOf(dark to ProfileCaptures(legacyScreen, listOf(TraceCapture("open", legacyScreen))))
    val migrated = mapOf(darkScreenOnly to ProfileCaptures(migratedScreen, emptyList()))

    val report = EquivalenceMatcher.match(legacy, migrated)

    assertThat(report.screens.verdict).isEqualTo(Verdict.MATCHED)
    assertThat(report.traces).containsKey(dark)
    assertThat(report.traces.getValue(dark).unpaired).hasSize(1)
    assertThat(report.overall).isEqualTo(Verdict.UNVERIFIED)
  }

  @Test
  fun mixedScreenOnly_bothEmptyTraces_matchesWithoutCrashing() {
    val dark = DisplayProfile.PHONE_COMPACT_DARK
    val darkScreenOnly = dark.copy(screenOnly = true)
    val legacyScreen = capture("Title", gate = null, night = true)
    val migratedGate =
      GateFacts(listOf(GateRoot(PxRect(0f, 0f, 720f, 1280f), null, 1, emptyList())))
    val migratedScreen = capture("Title", gate = migratedGate, night = true)
    val legacy = mapOf(dark to ProfileCaptures(legacyScreen, emptyList()))
    val migrated = mapOf(darkScreenOnly to ProfileCaptures(migratedScreen, emptyList()))

    val report = EquivalenceMatcher.match(legacy, migrated)

    assertThat(report.screens.verdict).isEqualTo(Verdict.MATCHED)
    assertThat(report.traces).isEmpty()
    assertThat(report.overall).isEqualTo(Verdict.MATCHED)
  }

  private var written = 0

  private fun write(name: String, side: Map<DisplayProfile, ProfileCaptures>): String {
    val sideDir = File(dir, "${name}_${written++}")
    check(sideDir.mkdirs())
    for ((profile, captures) in side) {
      CaptureFiles.write(sideDir, profile, captures)
    }
    return sideDir.path
  }

  private fun side(
    profile: DisplayProfile = PROFILE,
    migrated: Boolean = false,
    traceText: String = "Title",
    legacyView: Boolean = false,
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
    val screen = capture("Title", gate)
    val trace = TraceCapture("open", capture(traceText, gate))
    return mapOf(profile to ProfileCaptures(screen, listOf(trace)))
  }

  private fun capture(text: String, gate: GateFacts?, night: Boolean = false): CaptureResult {
    val aspect =
      TextAspect(
        NodeId("0/0"),
        PxRect(10f, 10f, 210f, 40f),
        "text 0/0",
        text = text,
        lineCount = 1,
        firstBaseline = 34f,
        lastBaseline = 34f,
        style = TextStyle(color = RED, fontSize = 32f, fontWeight = 400, italic = false),
      )
    val state = ScreenState(listOf(aspect), gate = gate)
    val conditions =
      CaptureConditions(360, 640, 1f, CaptureConditions.LayoutDirection.LTR, night, strict = false)
    return CaptureResult(2f, conditions, state, ProbedState(state, emptyList(), null, true))
  }

  private companion object {
    val PROFILE = DisplayProfile("compact", 360, 640, "xhdpi")
    val RED = Argb(0xFFFF0000.toInt())
  }
}
