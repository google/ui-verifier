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
import com.google.uiverification.aspect.Argb
import com.google.uiverification.aspect.CaptureConditions
import com.google.uiverification.aspect.CaptureFiles
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.aspect.Fact
import com.google.uiverification.aspect.FactTemplate
import com.google.uiverification.aspect.LegacyNondeterminism
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.ProbedState
import com.google.uiverification.aspect.ProfileCaptures
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.ScreenState
import com.google.uiverification.aspect.StepCapture
import com.google.uiverification.aspect.TargetResolution
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TextStyle
import com.google.uiverification.aspect.TraceCapture
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.aspect.VaryingFact
import com.google.uiverification.aspect.VaryingScreen
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/**
 * The legacy baseline is a replay, run twice: what differs between the two replays is legacy
 * nondeterminism, which the trace diff does not hold against the migrated app.
 */
@RunWith(JUnit4::class)
class LegacyNondeterminismTest {

  @get:Rule val folder = TemporaryFolder()

  private val style =
    TextStyle(color = Argb.BLACK, fontSize = 28f, fontWeight = 400, italic = false)
  private val screen = screen("Saved")
  private val click = UiAction.Click(UiTarget(text = "Saved"))

  private fun intent(id: Int, title: String = "Saved") =
    Fact(
      "intent",
      "Intent(component=com.example.reader/.ReadingListActivity, extras={readingListId=long:$id," +
        " readingListTitle=string:$title})",
    )

  @Test
  fun templatesKeepTheTokensThatAgreeAndVaryTheOthers() {
    val a = intent(117).value
    val b = intent(125).value

    val template = checkNotNull(FactTemplate.of(a, b)) { "Expected a FactTemplate for $a and $b" }

    assertThat(FactTemplate.describe(template)).contains("readingListId=long:<varies>,")
    assertThat(FactTemplate.matches(template, intent(21).value)).isTrue()
    assertThat(FactTemplate.matches(template, intent(21, "Other").value)).isFalse()
    // Other token structures do not give a template: the whole value varies.
    assertThat(FactTemplate.of("id=1", "id=1-2")).isNull()
  }

  @Test
  fun compareListsTheFactsAndScreensThatDifferBetweenTwoReplays() {
    val first = listOf(trace(intent(117)), trace(intent(5), name = "same"))
    val second = listOf(trace(intent(125)), trace(intent(5), name = "same"))

    val n = LegacyReplays.compare(first, second)

    assertThat(n.facts).hasSize(1)
    val f = n.facts[0]
    assertThat(f.trace).isEqualTo("open")
    assertThat(f.step).isEqualTo(0)
    assertThat(f.probe).isFalse()
    assertThat(f.kind).isEqualTo("intent")
    assertThat(n.screens).isEmpty()
    // A screen that shows a random value differs between the replays.
    val shown =
      LegacyReplays.compare(
        listOf(trace(settled = screen("a1"))),
        listOf(trace(settled = screen("b2"))),
      )
    assertThat(shown.screens.map { it.step }).containsExactly(0)
  }

  @Test
  fun aDatabaseIdThatDiffersBetweenLegacyReplaysIsNotHeldAgainstTheMigratedApp() {
    val n = LegacyReplays.compare(listOf(trace(intent(117))), listOf(trace(intent(125))))
    val legacy = listOf(trace(intent(117)))

    // A fresh replay of the migrated app numbers its rows from another start: same list.
    val matched = TraceDiff.diff(legacy, listOf(trace(intent(21))), nondeterminism = n)
    // The migrated app opens another list: the title differs, which the legacy app reproduces.
    val wrong = TraceDiff.diff(legacy, listOf(trace(intent(21, "Other"))), nondeterminism = n)
    // Without the replay comparison, the id decides.
    val unmasked = TraceDiff.diff(legacy, listOf(trace(intent(21))))

    assertThat(matched.developerVerdict).isEqualTo(Verdict.MATCHED)
    val checks = matched.reports[0].steps[0].checks
    assertThat(checks.map { it.verdict }).contains(Verdict.UNOBSERVABLE)
    assertThat(checks.first { it.dimension == "intent" }.legacy).contains("<varies>")
    assertThat(wrong.developerVerdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(unmasked.developerVerdict).isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun aFactThatOnlyOneLegacyReplayHadIsUnobservable() {
    val n = LegacyReplays.compare(listOf(trace(intent(1))), listOf(trace()))
    assertThat(n.facts.single().template).isNull()
    assertThat(n.facts.single().bothPresent).isFalse()

    val report = TraceDiff.diff(listOf(trace(intent(1))), listOf(trace()), nondeterminism = n)

    assertThat(report.reports[0].steps[0].checks.map { it.verdict })
      .containsExactly(Verdict.MATCHED, Verdict.UNOBSERVABLE)
    assertThat(report.developerVerdict).isEqualTo(Verdict.MATCHED)
  }

  /**
   * Both legacy replays started the activity, with values whose token structures differ (a signed
   * and an unsigned number), so no template masks part of it: the value is unobservable as a whole,
   * but the side effect is not optional. Mutant: a migration that never starts the activity is
   * UNMATCHED, not UNOBSERVABLE, and the step does not count as having left the screen.
   */
  @Test
  fun aFactThatBothLegacyReplaysHadMustStillBeEmitted() {
    val first = Fact("intent", "Intent(extras={offset=int:42})")
    val second = Fact("intent", "Intent(extras={offset=int:-42})")
    val n = LegacyReplays.compare(listOf(trace(first)), listOf(trace(second)))
    val varying = n.facts.single()
    assertThat(varying.template).isNull()
    assertThat(varying.bothPresent).isTrue()
    val legacy = listOf(trace(first))

    val emitted =
      TraceDiff.diff(legacy, listOf(trace(Fact("intent", "Intent(x)"))), nondeterminism = n)
    val dropped = TraceDiff.diff(legacy, listOf(trace()), nondeterminism = n)

    assertThat(emitted.developerVerdict).isEqualTo(Verdict.MATCHED)
    assertThat(emitted.reports[0].steps[0].checks.map { it.verdict }).contains(Verdict.UNOBSERVABLE)
    assertThat(dropped.developerVerdict).isEqualTo(Verdict.UNMATCHED)
    val check = dropped.reports[0].steps[0].checks.single { it.dimension == "intent" }
    assertThat(check.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(check.migrated).isNull()
    assertThat(dropped.reports[0].steps[0].checks.map { it.dimension })
      .doesNotContain(TraceDiff.SETTLED_BEHIND)
  }

  /**
   * A file written before [VaryingFact.bothPresent] reads every fact as present in both replays.
   */
  @Test
  fun aFileWithoutBothPresentNeverMasksADroppedFact() {
    val old =
      """{"version": 1, "facts": [{"trace": "t", "step": 0, "probe": false, "kind": "intent",""" +
        """ "index": 0, "template": null}], "screens": []}"""

    assertThat(LegacyNondeterminism.read(old).facts.single().bothPresent).isTrue()
  }

  /**
   * Every fact that differed between the legacy replays gives a warning, side effects first, which
   * a capture prints and writes to `coverage.txt`: a fixture or random source that is not fixed is
   * then seen instead of only masked.
   */
  @Test
  fun factsThatDifferBetweenLegacyReplaysAreWarnedAbout() {
    val n =
      LegacyNondeterminism(
        listOf(
          VaryingFact("t", VaryingFact.INITIAL, true, "rows", 0, null, bothPresent = false),
          VaryingFact("t", 2, false, "intent", 1, listOf("id", "=", null), bothPresent = true),
        )
      )

    val warnings = LegacyReplays.warnings(n)

    assertThat(warnings).hasSize(2)
    assertThat(warnings[0])
      .startsWith("WARNING: legacy side effect intent[1] of trace \"t\" at step 2 varied")
    assertThat(warnings[0]).contains("differed in 1 tokens")
    assertThat(warnings[1])
      .startsWith("WARNING: legacy state probe rows[0] of trace \"t\" at the initial screen")
    assertThat(warnings[1]).contains("only one replay had it")
    assertThat(LegacyReplays.warnings(LegacyNondeterminism())).isEmpty()
  }

  @Test
  fun aScreenThatDiffersBetweenLegacyReplaysIsAWarningAndDecidesNothing() {
    val legacy = listOf(trace(settled = screen("a1")))
    val n = LegacyReplays.compare(legacy, listOf(trace(settled = screen("b2"))))

    val report = TraceDiff.diff(legacy, listOf(trace(settled = screen("c3"))), nondeterminism = n)

    assertThat(report.reports[0].warnings.joinToString())
      .contains("differs between two legacy replays")
    assertThat(report.developerVerdict).isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun theFileIsWrittenAndReadWithTheLegacyCaptures() {
    val n =
      LegacyNondeterminism(
        facts =
          listOf(
            VaryingFact("t", VaryingFact.INITIAL, true, "rows", 0, null, bothPresent = false),
            VaryingFact("t", 1, false, "intent", 0, null, bothPresent = true),
            VaryingFact("t", 2, false, "intent", 1, listOf("id", "=", null), bothPresent = true),
          ),
        screens = listOf(VaryingScreen("t", 3, 4)),
      )
    assertThat(LegacyNondeterminism.read(LegacyNondeterminism.write(n))).isEqualTo(n)

    val dir = folder.newFolder("nondeterminism")
    val profile = DisplayProfile.PHONE_COMPACT
    CaptureFiles.write(dir, profile, ProfileCaptures(screen, listOf(trace()), nondeterminism = n))
    assertThat(CaptureFiles.read(dir).getValue(profile).nondeterminism).isEqualTo(n)
    // A later capture without it (a replay into the same directory) keeps the file.
    CaptureFiles.write(dir, profile, ProfileCaptures(screen, listOf(trace())))
    assertThat(CaptureFiles.read(dir).getValue(profile).nondeterminism).isEqualTo(n)
  }

  @Test
  fun twoReplaysCapturedApartGiveTheSameFileThroughTheCommandLine() {
    val root = folder.newFolder("replays")
    val profile = DisplayProfile.PHONE_COMPACT
    val one = File(root, "one")
    val two = File(root, "two")
    val baseline = File(root, "baseline")
    CaptureFiles.write(one, profile, ProfileCaptures(screen, listOf(trace(intent(117)))))
    CaptureFiles.write(two, profile, ProfileCaptures(screen, listOf(trace(intent(125)))))
    CaptureFiles.write(baseline, profile, ProfileCaptures(screen, listOf(trace(intent(117)))))

    val err = ByteArrayOutputStream()
    val systemErr = System.err
    System.setErr(PrintStream(err, true))
    try {
      LegacyReplays.main(arrayOf(one.path, two.path, baseline.path))
    } finally {
      System.setErr(systemErr)
    }

    val n = CaptureFiles.read(baseline).getValue(profile).nondeterminism
    val expected = LegacyReplays.compare(listOf(trace(intent(117))), listOf(trace(intent(125))))
    assertThat(n).isEqualTo(expected)
    assertThat(err.toString()).contains("WARNING: legacy side effect intent[0] of trace \"open\"")
  }

  /**
   * The command line fails instead of writing a mask that no replay compared: a trace that one
   * replay or the baseline does not hold, or holds with other actions.
   */
  @Test
  fun replaysOfOtherTracesThanTheBaselineFailTheCommandLine() {
    val root = folder.newFolder("mismatch")
    val profile = DisplayProfile.PHONE_COMPACT
    val one = File(root, "one")
    val two = File(root, "two")
    val baseline = File(root, "baseline")
    val other = File(root, "other")
    CaptureFiles.write(one, profile, ProfileCaptures(screen, listOf(trace(intent(117)))))
    CaptureFiles.write(two, profile, ProfileCaptures(screen, listOf(trace(intent(125)))))
    CaptureFiles.write(baseline, profile, ProfileCaptures(screen, listOf(trace(name = "else"))))
    val open = trace(intent(1))
    val backInstead =
      open.copy(steps = listOf(open.steps.single().copy(action = UiAction.PressBack)))
    CaptureFiles.write(other, profile, ProfileCaptures(screen, listOf(backInstead)))

    val baselineError =
      assertThrows(IllegalArgumentException::class.java) {
        LegacyReplays.main(arrayOf(one.path, two.path, baseline.path))
      }
    val actionsError =
      assertThrows(IllegalArgumentException::class.java) {
        LegacyReplays.main(arrayOf(one.path, other.path, one.path))
      }

    assertThat(baselineError).hasMessageThat().contains("hold different traces")
    assertThat(actionsError).hasMessageThat().contains("run other actions in traces [open]")
  }

  @Test
  fun theCompactSummaryLeavesOutChecksThatDecideNothing() {
    val profile = DisplayProfile.PHONE_COMPACT
    val n = LegacyReplays.compare(listOf(trace(intent(117))), listOf(trace(intent(125))))
    val legacy =
      mapOf(profile to ProfileCaptures(screen, listOf(trace(intent(117))), nondeterminism = n))
    val migrated = mapOf(profile to ProfileCaptures(screen, listOf(trace(intent(21)))))

    val report = EquivalenceMatcher.match(legacy, migrated)

    assertThat(report.traces.getValue(profile).developerVerdict).isEqualTo(Verdict.MATCHED)
    // The full report lists the unobservable checks; the summary has no line for them.
    assertThat(EquivalenceMatcher.details(report)).contains("UNOBSERVABLE")
    assertThat(ReportText.compact(report)).doesNotContain("UNOBSERVABLE")
  }

  private fun trace(
    vararg effects: Fact,
    name: String = "open",
    settled: CaptureResult = screen,
  ): TraceCapture =
    TraceCapture(
      name = name,
      initial = screen,
      steps =
        listOf(
          StepCapture(
            action = click,
            resolution = TargetResolution.RESOLVED,
            settled = settled,
            sideEffects = effects.toList(),
          )
        ),
    )

  private fun screen(text: String): CaptureResult =
    CaptureResult(
      density = 2f,
      conditions = CaptureConditions(400, 800, 1f, CaptureConditions.LayoutDirection.LTR, false),
      state =
        ScreenState(
          listOf(
            TextAspect(
              nodeId = NodeId("0/1"),
              bounds = PxRect(0f, 0f, 100f, 30f),
              provenance = "view 0/1",
              text = text,
              lineCount = 1,
              firstBaseline = 24f,
              lastBaseline = 24f,
              style = style,
            )
          )
        ),
      probed =
        ProbedState(
          state = ScreenState(emptyList()),
          fields = emptyList(),
          unverified = null,
          restored = true,
        ),
    )
}
