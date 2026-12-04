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
import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.aspect.GateRoot
import com.google.uiverification.aspect.GateView
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.NodeOrigin
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.ReportOnly
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.aspect.UnverifiedAspect
import com.google.uiverification.diff.Verdict.MATCHED
import com.google.uiverification.diff.Verdict.UNMATCHED
import com.google.uiverification.diff.Verdict.UNVERIFIED
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Checks the compact summary at the top of the report ([ReportText.compact]). */
@RunWith(JUnit4::class)
@OptIn(ReportOnly::class)
class CompactSummaryTest {

  private val phone = DisplayProfile.PHONE_COMPACT
  private val tall = DisplayProfile.PHONE_TALL
  private val rect = PxRect(0f, 0f, 10f, 10f)

  private fun legacy(id: String) =
    UnverifiedAspect(NodeId("0/$id"), rect, "view 0/$id @id/$id", "r")

  private fun migrated(id: String) = UnverifiedAspect(NodeId("c/$id"), rect, "compose c/$id", "r")

  /** A finding whose text differs: a component difference. */
  private fun wrongText(id: String) =
    Finding(legacy(id), migrated(id), listOf(Check("text", UNMATCHED, "Log in", "Login")))

  /** A finding that differs in its position only: style. */
  private fun moved(id: String) =
    Finding(
      legacy(id),
      migrated(id),
      listOf(
        Check("text", MATCHED, "a", "a"),
        Check("first baseline", UNMATCHED, "20.0", "22.0", Category.STYLE),
      ),
    )

  private val click = UiAction.Click(UiTarget(text = "Log in"))

  private fun trace(
    name: String,
    initial: DiffReport,
    stepChecks: List<Check> = emptyList(),
    gate: GateReport? = null,
  ) =
    TraceDiffReport(
      name,
      initial,
      steps = listOf(StepDiffReport(0, click, stepChecks, settledReport = DiffReport(emptyList()))),
      initialGate = gate,
    )

  private fun report(
    screens: Map<DisplayProfile, DiffReport>,
    traces: Map<DisplayProfile, List<TraceDiffReport>> = emptyMap(),
    gates: Map<DisplayProfile, GateReport> = screens.mapValues { GateReport(emptyList()) },
  ) =
    EquivalenceReport(
      ProfileReport(
        screens,
        screens.keys.map { Check("display profile ${it.name}", MATCHED, "", "") },
      ),
      gates,
      traces.mapValues { TraceSuiteReport(it.value) },
      emptyList(),
    )

  private fun lines(text: String): List<String> = text.lines()

  @Test
  fun aFindingRepeatedAcrossProfilesAndTraces_isOneLineWithItsProfilesAndPlaces() {
    val screen = DiffReport(listOf(wrongText("title")))
    val report =
      report(
        mapOf(phone to screen, tall to screen),
        mapOf(phone to listOf(trace("open", screen)), tall to listOf(trace("open", screen))),
      )

    val compact = ReportText.compact(report)

    assertThat(lines(compact).filter { it.startsWith("- ") })
      .containsExactly(
        "- UNMATCHED legacy view 0/title @id/title / migrated compose c/title:" +
          " text Log in -> Login [all profiles] [screen, open initial]"
      )
    assertThat(compact).contains("component (1):")
  }

  @Test
  fun behaviorComesFirst_andStyleIsOnlyCounted() {
    val screen = DiffReport(listOf(wrongText("title"), moved("a"), moved("b")))
    val probe = Check("state probe signed_in", UNMATCHED, "false", "true", Category.BEHAVIOR)
    val report =
      report(
        mapOf(phone to screen),
        mapOf(phone to listOf(trace("sign_in", screen, stepChecks = listOf(probe)))),
      )

    val compact = ReportText.compact(report)

    val findings = lines(compact).filter { it.startsWith("- ") || it.endsWith("):") }
    assertThat(findings)
      .containsExactly(
        "behavior (1):",
        "- UNMATCHED step: state probe signed_in false -> true [phone_compact] [sign_in step 0]",
        "component (1):",
        "- UNMATCHED legacy view 0/title @id/title / migrated compose c/title:" +
          " text Log in -> Login [phone_compact] [screen, sign_in initial]",
      )
      .inOrder()
    assertThat(compact)
      .contains(
        "style: UNMATCHED (does not decide): 2 distinct findings in 4 places; look at them once" +
          " behavior and component are MATCHED"
      )
    assertThat(compact).doesNotContain("first baseline")
  }

  @Test
  fun unmatchedLinesComeBeforeUnverifiedLines() {
    val screen =
      DiffReport(
        listOf(
          Finding.unverified(legacy("x"), null, "the migrated screen could not observe this area"),
          Finding.missing(legacy("y")),
        )
      )

    val compact = ReportText.compact(report(mapOf(phone to screen)))

    assertThat(lines(compact).filter { it.startsWith("- ") })
      .containsExactly(
        "- UNMATCHED legacy view 0/y @id/y: missing [phone_compact] [screen]",
        "- UNVERIFIED legacy view 0/x @id/x: the migrated screen could not observe this area" +
          " [phone_compact] [screen]",
      )
      .inOrder()
  }

  @Test
  fun linesBeyondTheLimit_areCountedAndPointToTheReportFile() {
    val screen = DiffReport((1..200).map { wrongText("t$it") })
    val report = report(mapOf(phone to screen))

    val compact = ReportText.compact(report, reportFile = "/tmp/diff_report.txt")

    val shown = lines(compact).count { it.startsWith("- ") }
    assertThat(shown).isLessThan(200)
    assertThat(compact).contains("(${200 - shown} more lines not shown; see /tmp/diff_report.txt)")
    assertThat(compact.length).isLessThan(ReportText.COMPACT_LIMIT + 1000)
    assertThat(lines(compact).last()).isEqualTo(ReportText.COMPACT_FOOTER)
  }

  @Test
  fun aFailingGate_isOneLineNamingTheViewsByIdAcrossProfiles() {
    fun view(id: String?, left: Float) =
      GateView(PxRect(left, 0f, left + 10f, 10f), NodeOrigin.VIEW, true, false, id, "a.B")
    fun gate(left: Float): GateReport {
      val views = listOf(view("login_button", left), view(null, left), view("footer", left))
      val root =
        RootGate(
          GateRoot(rect, "content", 1, views),
          listOf(Check(MigrationGate.ONLY_COMPOSE, UNMATCHED, null, "3 Views")),
          views,
          emptyList(),
        )
      return GateReport(listOf(root))
    }
    val screen = DiffReport(emptyList())
    // The Views are at other bounds on each profile.
    val report =
      report(
        mapOf(phone to screen, tall to screen),
        gates = mapOf(phone to gate(0f), tall to gate(5f)),
      )

    val compact = ReportText.compact(report)

    assertThat(lines(compact).filter { it.startsWith("- ") })
      .containsExactly(
        "- FAIL only compose: 3 Views; not compose: @id/footer, @id/login_button" +
          " and Views without id [all profiles] [screen]"
      )
    assertThat(compact).contains("migration gate: FAIL; overall: UNMATCHED)")
  }

  @Test
  fun aStoppedTrace_isABehaviorLine() {
    val stopped =
      TraceDiffReport(
        "open",
        DiffReport(emptyList()),
        steps =
          listOf(
            StepDiffReport(0, click, listOf(Check("action target", UNVERIFIED, "resolved", null)))
          ),
        stop = TraceStop(0, traceError = false, "the migrated target did not resolve", 2),
      )
    val report = report(mapOf(phone to DiffReport(emptyList())), mapOf(phone to listOf(stopped)))

    val compact = ReportText.compact(report)

    assertThat(lines(compact).filter { it.startsWith("- ") })
      .containsAtLeast(
        "- UNVERIFIED stopped at step 0: the migrated target did not resolve" +
          " [phone_compact] [open]",
        "- UNVERIFIED step: action target resolved -> not reported [phone_compact] [open step 0]",
      )
  }

  @Test
  fun aMatchedReport_saysSoInAFewLines() {
    val screen = DiffReport(listOf(moved("a")))
    val compact = ReportText.compact(report(mapOf(phone to screen)))

    assertThat(lines(compact))
      .containsExactly(
        ReportText.COMPACT_HEADER,
        "developer verdict: MATCHED (behavior: MATCHED; component: MATCHED; migration gate: PASS;" +
          " overall: MATCHED)",
        "no behavior, component, or migration gate findings",
        "style: UNMATCHED (does not decide): 1 distinct finding in 1 place; look at them once" +
          " behavior and component are MATCHED",
        ReportText.COMPACT_FOOTER,
      )
      .inOrder()
  }

  /**
   * A harness that grades the report reads the last line that matches its verdict pattern: only the
   * last line of the report matches it, and the compact summary adds none.
   */
  @Test
  fun onlyTheLastLineOfTheReport_isTheVerdictLine() {
    val screen = DiffReport(listOf(wrongText("title"), moved("a")))
    val report = report(mapOf(phone to screen), mapOf(phone to listOf(trace("open", screen))))

    val text = EquivalenceMatcher.summary(report)

    val verdictLine =
      Regex(
        """^[ \t]*diff: (\w+)(?: \(behavior: (\w+); component: (\w+)\))?""" +
          """(?:; style: (\w+)[^;\n]*)?; migration gate: (\w+); overall: (\w+)\s*$""",
        RegexOption.MULTILINE,
      )
    val matches = verdictLine.findAll(text).toList()
    assertThat(matches).hasSize(1)
    assertThat(matches.single().value.trim()).isEqualTo(text.lines().last())
    assertThat(text).startsWith(ReportText.COMPACT_HEADER)
    assertThat(text).endsWith(EquivalenceMatcher.details(report))
  }
}
