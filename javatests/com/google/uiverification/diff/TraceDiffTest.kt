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
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.CaptureConditions
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.Fact
import com.google.uiverification.aspect.GateFacts
import com.google.uiverification.aspect.GateRoot
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.ProbedState
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.ScreenState
import com.google.uiverification.aspect.StepCapture
import com.google.uiverification.aspect.SwipeDirection
import com.google.uiverification.aspect.TargetResolution
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TextStyle
import com.google.uiverification.aspect.TraceCapture
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.aspect.UnverifiedAspect
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class TraceDiffTest {

  private val conditions =
    CaptureConditions(
      screenWidthDp = 400,
      screenHeightDp = 800,
      fontScale = 1f,
      layoutDirection = CaptureConditions.LayoutDirection.LTR,
      night = false,
    )
  private val blackStyle =
    TextStyle(color = Argb.BLACK, fontSize = 28f, fontWeight = 400, italic = false)

  private val initial = screen(textAspect("0/1", "Counter: 0"))
  private val afterOne = screen(textAspect("0/1", "Counter: 1"))
  private val afterTwo = screen(textAspect("0/1", "Counter: 2"))
  private val click = UiAction.Click(UiTarget(text = "Increment"))
  private val scroll =
    UiAction.Swipe(UiTarget(text = "Counter: 0", scrollable = true), SwipeDirection.UP)

  @Test
  fun equivalentMultiStepTrace_isMatched() {
    val steps =
      listOf(
        step(settled = afterOne, probes = listOf(Fact("count", "1"))),
        step(settled = afterTwo, probes = listOf(Fact("count", "2"))),
      )

    val report = TraceDiff.diff(trace(steps), trace(steps))

    assertThat(report.verdict).isEqualTo(Verdict.MATCHED)
    assertThat(report.stop).isNull()
    assertThat(report.steps).hasSize(2)
    for (step in report.steps) assertThat(step.verdict).isEqualTo(Verdict.MATCHED)
  }

  /**
   * A style difference (a text 6 px lower after the step) is reported in the style verdict and does
   * not decide the developer verdict; a state-probe difference is behavior, and a changed text is a
   * component difference (docs/diff.md, "Result categories").
   */
  @Test
  fun verdictsAreSplitByCategory() {
    val lower = screen(textAspect("0/1", "Counter: 1", top = 6f))
    val legacy = trace(listOf(step(settled = afterOne, probes = listOf(Fact("count", "1")))))
    val styleOnly = trace(listOf(step(settled = lower, probes = listOf(Fact("count", "1")))))
    val behavior = trace(listOf(step(settled = afterOne, probes = listOf(Fact("count", "2")))))
    val component = trace(listOf(step(settled = afterTwo, probes = listOf(Fact("count", "1")))))

    val style = TraceDiff.diff(legacy, styleOnly)
    assertThat(style.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(style.verdict(Category.STYLE)).isEqualTo(Verdict.UNMATCHED)
    assertThat(style.verdict(Category.BEHAVIOR)).isEqualTo(Verdict.MATCHED)
    assertThat(style.verdict(Category.COMPONENT)).isEqualTo(Verdict.MATCHED)
    assertThat(style.developerVerdict).isEqualTo(Verdict.MATCHED)
    val summary = ReportText.summary(style)
    assertThat(summary)
      .contains(
        "trace increment: MATCHED (behavior: MATCHED; component: MATCHED); style: UNMATCHED"
      )
    assertThat(summary).contains("style details (1 findings; they do not decide the verdict):")

    val probe = TraceDiff.diff(legacy, behavior)
    assertThat(probe.verdict(Category.BEHAVIOR)).isEqualTo(Verdict.UNMATCHED)
    assertThat(probe.developerVerdict).isEqualTo(Verdict.UNMATCHED)

    val text = TraceDiff.diff(legacy, component)
    assertThat(text.verdict(Category.COMPONENT)).isEqualTo(Verdict.UNMATCHED)
    assertThat(text.verdict(Category.BEHAVIOR)).isEqualTo(Verdict.MATCHED)
    assertThat(text.developerVerdict).isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun sideEffectOrStateProbeMismatch_isUnmatchedNamingFactKind() {
    val legacy =
      trace(
        listOf(
          step(
            settled = afterOne,
            sideEffects = listOf(Fact("toast", "Shared Rome")),
            probes = listOf(Fact("shareCount", "1")),
          )
        )
      )
    val migrated =
      trace(
        listOf(
          step(
            settled = afterOne,
            sideEffects = listOf(Fact("toast", "Shared Milan")),
            probes = listOf(Fact("shareCount", "0")),
          )
        )
      )

    val report = TraceDiff.diff(legacy, migrated)

    assertThat(report.verdict).isEqualTo(Verdict.UNMATCHED)
    val checks = report.steps.single().checks
    val toast = checks.single { it.dimension == "toast" }
    assertThat(toast.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(toast.legacy).isEqualTo("Shared Rome")
    assertThat(toast.migrated).isEqualTo("Shared Milan")
    assertThat(checks.single { it.dimension == "shareCount" }.verdict).isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun connections_areComparedAsASetAndReportedWithoutDeciding() {
    fun connections(vararg destinations: String) = destinations.map { Fact(Fact.CONNECTION, it) }
    val legacy =
      TraceCapture(
        name = "sync",
        initial = initial,
        initialSideEffects = connections("config.example.invalid:443"),
        steps =
          listOf(
            step(
              settled = afterOne,
              sideEffects = connections("a.example.invalid:443", "b.example.invalid:443"),
            )
          ),
      )
    val reordered =
      legacy.copy(
        steps =
          listOf(
            step(
              settled = afterOne,
              sideEffects = connections("b.example.invalid:443", "a.example.invalid:443"),
            )
          )
      )
    val otherSteps =
      listOf(step(settled = afterOne, sideEffects = connections("c.example.invalid:443")))
    val other = legacy.copy(initialSideEffects = emptyList(), steps = otherSteps)

    val same = TraceDiff.diff(legacy, reordered)
    val report = TraceDiff.diff(legacy, other)

    assertThat(same.steps.single().reportOnlyChecks)
      .containsExactly(
        Check(
          TraceDiff.CONNECTIONS,
          Verdict.MATCHED,
          "a.example.invalid:443, b.example.invalid:443",
          "a.example.invalid:443, b.example.invalid:443",
          Category.BEHAVIOR,
        )
      )
    assertThat(report.verdict).isEqualTo(Verdict.MATCHED)
    assertThat(report.steps.single().checks.map { it.dimension }).doesNotContain(Fact.CONNECTION)
    assertThat(report.steps.single().reportOnlyChecks)
      .containsExactly(
        Check(
          TraceDiff.CONNECTIONS,
          Verdict.UNMATCHED,
          "a.example.invalid:443, b.example.invalid:443",
          "c.example.invalid:443",
          Category.BEHAVIOR,
        )
      )
    assertThat(report.initialReportOnlyChecks)
      .containsExactly(
        Check(
          TraceDiff.CONNECTIONS,
          Verdict.UNMATCHED,
          "config.example.invalid:443",
          "none",
          Category.BEHAVIOR,
        )
      )
    val summary = ReportText.summary(report)
    assertThat(summary)
      .contains("report-only: UNMATCHED fact: connections config.example.invalid:443 -> none")
    assertThat(summary)
      .contains(
        "report-only: UNMATCHED step: connections a.example.invalid:443, " +
          "b.example.invalid:443 -> c.example.invalid:443"
      )
  }

  @Test
  fun noConnections_giveNoCheck() {
    val report =
      TraceDiff.diff(
        trace(listOf(step(settled = afterOne))),
        trace(listOf(step(settled = afterOne))),
      )

    assertThat(report.initialReportOnlyChecks).isEmpty()
    assertThat(report.steps.single().reportOnlyChecks).isEmpty()
  }

  @Test
  fun migratedUnresolvedTarget_isUnmatchedAndStopsTheComparison() {
    // The migrated side lost the element of step 1: that alone fails the trace, and the steps
    // after it are not compared.
    val legacy =
      trace(
        listOf(
          step(settled = afterOne, probes = listOf(Fact("count", "1"))),
          step(settled = afterTwo, probes = listOf(Fact("count", "2"))),
          step(settled = afterTwo, probes = listOf(Fact("count", "2"))),
        )
      )
    val migrated =
      trace(
        listOf(
          step(settled = afterOne, probes = listOf(Fact("count", "1"))),
          step(resolution = TargetResolution.UNRESOLVED, probes = listOf(Fact("count", "1"))),
          step(settled = afterOne, probes = listOf(Fact("count", "1"))),
        )
      )

    val report = TraceDiff.diff(legacy, migrated)
    val summary = ReportText.summary(report)

    // The lost target stops the comparison: the later step would start from a state the legacy
    // trace never reached and repeat the loss.
    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.UNMATCHED)
    val stop = checkNotNull(report.stop) { "Expected report to stop" }
    assertThat(stop.stepIndex).isEqualTo(1)
    assertThat(stop.notComparedSteps).isEqualTo(1)
    assertThat(report.steps).hasSize(2)
    assertThat(report.steps[0].verdict).isEqualTo(Verdict.MATCHED)
    val target = report.steps[1].checks.single()
    assertThat(target.dimension).isEqualTo(TraceDiff.ACTION_TARGET)
    assertThat(target.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(target.category).isEqualTo(Category.BEHAVIOR)
    assertThat(target.migrated).isEqualTo("unresolved")
    assertThat(report.steps[1].settledReport).isNull()
    assertThat(summary).contains("action target resolved -> unresolved")
  }

  @Test
  fun migratedAmbiguousTarget_isUnverified() {
    val legacy = trace(listOf(step(settled = afterOne), step(settled = afterOne)))
    val migrated =
      trace(listOf(step(settled = afterOne), step(resolution = TargetResolution.AMBIGUOUS)))

    val report = TraceDiff.diff(legacy, migrated)

    // Several matches may be a selector that is too broad for the migrated tree, not a lost
    // element.
    assertThat(report.verdict).isEqualTo(Verdict.UNVERIFIED)
    assertThat(report.stop).isNull()
    val target = report.steps[1].checks.single()
    assertThat(target.verdict).isEqualTo(Verdict.UNVERIFIED)
    assertThat(target.migrated).isEqualTo("ambiguous")
  }

  @Test
  fun stepsThatTheRunnerDidNotRun_areCountedAsNotCompared() {
    val notRun = step(resolution = TargetResolution.NOT_RUN)
    val legacy = trace(listOf(step(settled = afterOne), step(settled = afterTwo), step()))
    val migrated =
      trace(
        listOf(step(settled = afterOne), step(resolution = TargetResolution.UNRESOLVED), notRun)
      )
    // A side whose runner stopped earlier than the other's: the step is not compared.
    val shorter = trace(listOf(step(settled = afterOne), notRun, notRun))

    val report = TraceDiff.diff(legacy, migrated)
    val shorterReport = TraceDiff.diff(shorter, legacy)

    // The unresolved step stops the comparison before the step not run.
    val stop = checkNotNull(report.stop) { "Expected report to stop" }
    assertThat(stop.stepIndex).isEqualTo(1)
    assertThat(stop.notComparedSteps).isEqualTo(1)
    assertThat(ReportText.summary(report)).contains("the 1 step after it was not compared")
    assertThat(shorterReport.verdict).isEqualTo(Verdict.UNVERIFIED)
    assertThat(shorterReport.steps[1].checks.single().dimension).isEqualTo(TraceDiff.STEP_EXECUTION)
    assertThat(shorterReport.steps[1].checks.single().legacy).isEqualTo("NOT_RUN")
  }

  /**
   * The migrated target of an overflow click matches two images, so the migrated app does not run
   * the click and opens no menu; Back then finishes its activity, while the legacy Back closes the
   * menu. That difference follows from the step that did not run: it is reported, report-only, and
   * the step that did not run stays the one unverified check.
   */
  @Test
  fun stepsAfterAMigratedStepThatDidNotRun_areReportOnly() {
    val legacy =
      trace(listOf(step(settled = afterOne), step(action = UiAction.PressBack, settled = initial)))
    val migrated =
      trace(
        listOf(
          step(resolution = TargetResolution.AMBIGUOUS),
          step(
            action = UiAction.PressBack,
            settled = initial,
            sideEffects = listOf(Fact(TraceDiff.FINISHED_KIND, "resultCode=0")),
          ),
        )
      )

    val report = TraceDiff.diff(legacy, migrated)
    val summary = ReportText.summary(report)

    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.UNVERIFIED)
    assertWithMessage(summary).that(report.verdict(Category.BEHAVIOR)).isEqualTo(Verdict.UNVERIFIED)
    assertThat(report.stop).isNull()
    assertThat(report.steps[0].afterUnrunStep).isNull()
    assertThat(report.steps[0].checks.single().migrated).isEqualTo("ambiguous")
    val back = report.steps[1]
    assertThat(back.afterUnrunStep).isEqualTo(0)
    assertThat(back.verdict).isEqualTo(Verdict.UNOBSERVABLE)
    assertThat(back.comparedVerdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(back.checks.single { it.dimension == TraceDiff.FINISHED_KIND }.verdict)
      .isEqualTo(Verdict.UNMATCHED)
    assertThat(summary)
      .contains(
        "report-only (after step 0, which the migrated app did not run): UNMATCHED step: " +
          "activity.finished not reported -> resultCode=0"
      )
    assertThat(summary)
      .contains("step 1: report-only, after step 0, which the migrated app did not run (UNMATCHED)")
  }

  /**
   * A mutant whose first step differs for real, then has a migrated step that did not run, and then
   * differs again only as a consequence: the first difference is the one deciding finding, and the
   * trace stays `UNMATCHED`. The same for a migrated target that is not found: one deciding
   * finding, and the later steps are not compared.
   */
  @Test
  fun consequencesOfAStepThatDidNotRun_leaveTheFirstDivergenceAsTheOneDecidingFinding() {
    val legacy =
      trace(
        listOf(
          step(settled = afterOne, probes = listOf(Fact("count", "1"))),
          step(settled = afterTwo, probes = listOf(Fact("count", "2"))),
          step(settled = afterTwo, probes = listOf(Fact("count", "2"))),
        )
      )
    val ambiguous =
      trace(
        listOf(
          step(settled = afterOne, probes = listOf(Fact("count", "0"))),
          step(resolution = TargetResolution.AMBIGUOUS, probes = listOf(Fact("count", "0"))),
          step(
            settled = initial,
            probes = listOf(Fact("count", "0")),
            sideEffects = listOf(Fact(TraceDiff.FINISHED_KIND, "resultCode=0")),
          ),
        )
      )
    val lost =
      trace(
        listOf(
          step(settled = afterOne, probes = listOf(Fact("count", "1"))),
          step(resolution = TargetResolution.UNRESOLVED, probes = listOf(Fact("count", "1"))),
          step(settled = afterOne, probes = listOf(Fact("count", "1"))),
        )
      )

    for ((mutant, deciding) in listOf(ambiguous to "count", lost to TraceDiff.ACTION_TARGET)) {
      val report = TraceDiff.diff(legacy, mutant)
      val summary = ReportText.summary(report)

      assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.UNMATCHED)
      val decidingUnmatched = ArrayList<String>()
      for (step in report.steps) {
        if (step.afterUnrunStep != null) continue
        for (check in step.checks) {
          if (check.verdict == Verdict.UNMATCHED) decidingUnmatched.add(check.dimension)
        }
        val settled = step.settledReport ?: continue
        for (finding in settled.findings) {
          if (finding.verdict == Verdict.UNMATCHED) decidingUnmatched.add(finding.toString())
        }
      }
      assertWithMessage(summary).that(decidingUnmatched).containsExactly(deciding)
    }
  }

  /**
   * A scroll that applies on neither side ([TargetResolution.NOT_APPLICABLE], its content fits) is
   * compared as a step that ran, also when a side did not run it as on a device: it is not a step
   * that the migrated app did not run, so a later difference still decides.
   */
  @Test
  fun scrollThatAppliesOnNeitherSide_isComparedAsAStepThatRan_andTheLaterStepsDecide() {
    val na = TargetResolution.NOT_APPLICABLE
    val reason = "the screen did not settle"
    val legacy =
      trace(
        listOf(
          step(action = scroll, resolution = na, settled = initial),
          step(settled = afterOne, probes = listOf(Fact("count", "1"))),
        )
      )
    val equivalent =
      trace(
        listOf(
          step(action = scroll, resolution = na, settled = initial, unverifiedReason = reason),
          step(settled = afterOne, probes = listOf(Fact("count", "1"))),
        )
      )
    val mutant =
      trace(
        listOf(
          step(action = scroll, resolution = na, settled = initial, unverifiedReason = reason),
          step(settled = afterOne, probes = listOf(Fact("count", "0"))),
        )
      )

    val report = TraceDiff.diff(legacy, equivalent)
    val mutantReport = TraceDiff.diff(legacy, mutant)

    val summary = ReportText.summary(report)
    assertWithMessage(summary).that(report.stop).isNull()
    val target = report.steps[0].checks.single { it.dimension == TraceDiff.ACTION_TARGET }
    assertThat(target.verdict).isEqualTo(Verdict.MATCHED)
    assertThat(target.legacy).isEqualTo("not applicable")
    assertThat(target.migrated).isEqualTo("not applicable")
    assertThat(report.steps[0].settledReport).isNotNull()
    assertThat(report.steps[1].afterUnrunStep).isNull()
    assertWithMessage(summary).that(report.steps[1].verdict).isEqualTo(Verdict.MATCHED)
    val mutantSummary = ReportText.summary(mutantReport)
    assertWithMessage(mutantSummary).that(mutantReport.steps[1].afterUnrunStep).isNull()
    assertWithMessage(mutantSummary).that(mutantReport.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(mutantReport.steps[1].checks.single { it.dimension == "count" }.verdict)
      .isEqualTo(Verdict.UNMATCHED)
  }

  /**
   * A scroll that applies on one side only is [Verdict.UNMATCHED] and stops the trace; against a
   * migrated target that is not found or ambiguous, the migrated target decides as usual.
   */
  @Test
  fun scrollThatAppliesOnOneSideOnly_isUnmatchedAndStops() {
    val na = TargetResolution.NOT_APPLICABLE
    val resolved = TargetResolution.RESOLVED
    val cases =
      listOf(
        Triple(na, resolved, "resolved"),
        Triple(resolved, na, "not applicable"),
        Triple(na, TargetResolution.UNRESOLVED, "unresolved"),
      )
    for ((l, m, migratedLabel) in cases) {
      val legacy = trace(listOf(step(action = scroll, resolution = l), step(settled = afterOne)))
      val migrated = trace(listOf(step(action = scroll, resolution = m), step(settled = afterOne)))

      val report = TraceDiff.diff(legacy, migrated)
      val summary = ReportText.summary(report)

      assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.UNMATCHED)
      assertWithMessage(summary).that(report.stop).isNotNull()
      val stop = checkNotNull(report.stop) { "Expected report to stop" }
      assertWithMessage(summary).that(stop.traceError).isFalse()
      assertWithMessage(summary).that(report.steps).hasSize(1)
      val check = report.steps.single().checks.single()
      assertThat(check.dimension).isEqualTo(TraceDiff.ACTION_TARGET)
      assertThat(check.verdict).isEqualTo(Verdict.UNMATCHED)
      assertThat(check.legacy).isEqualTo(if (l == na) "not applicable" else "resolved")
      assertThat(check.migrated).isEqualTo(migratedLabel)
    }
    // Neither app scrolled, and the migrated selector is too broad: the migrated app did not run
    // the step, so the later steps are report-only.
    val legacy = trace(listOf(step(action = scroll, resolution = na), step(settled = afterOne)))
    val ambiguous =
      trace(
        listOf(
          step(action = scroll, resolution = TargetResolution.AMBIGUOUS),
          step(settled = afterTwo),
        )
      )
    val report = TraceDiff.diff(legacy, ambiguous)
    val summary = ReportText.summary(report)
    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.UNVERIFIED)
    assertThat(report.steps[0].checks.single().verdict).isEqualTo(Verdict.UNVERIFIED)
    assertThat(report.steps[1].afterUnrunStep).isEqualTo(0)
  }

  @Test
  fun unmatchedStepBeforeAStop_stillDecides() {
    val legacy = trace(listOf(step(probes = listOf(Fact("count", "1"))), step(settled = afterOne)))
    val migrated =
      trace(
        listOf(
          step(probes = listOf(Fact("count", "0"))),
          step(resolution = TargetResolution.AMBIGUOUS),
        )
      )

    val report = TraceDiff.diff(legacy, migrated)

    assertThat(report.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(report.steps[1].checks.single().migrated).isEqualTo("ambiguous")
  }

  @Test
  fun legacyUnresolvedOrAmbiguousTarget_isATraceErrorWithoutVerdict() {
    for (resolution in listOf(TargetResolution.UNRESOLVED, TargetResolution.AMBIGUOUS)) {
      val legacy = trace(listOf(step(settled = afterOne), step(resolution = resolution), step()))
      // The migrated side differs on the step after the error; it must not be compared.
      val migrated =
        trace(
          listOf(
            step(settled = afterOne),
            step(settled = afterTwo, probes = listOf(Fact("count", "5"))),
            step(probes = listOf(Fact("count", "6"))),
          )
        )

      val report = TraceDiff.diff(legacy, migrated)
      val summary = ReportText.summary(report)

      assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.UNVERIFIED)
      assertWithMessage(summary)
        .that(report.verdict(Category.BEHAVIOR))
        .isEqualTo(Verdict.UNVERIFIED)
      assertWithMessage(summary).that(report.steps).hasSize(1)
      val stop = checkNotNull(report.stop) { "Expected report to stop" }
      assertThat(stop.traceError).isTrue()
      assertThat(stop.stepIndex).isEqualTo(1)
      assertThat(stop.notComparedSteps).isEqualTo(1)
      assertThat(report.warnings.single()).startsWith("step 1: the legacy target")
      assertThat(summary.lines()[1]).startsWith("TRACE ERROR at step 1: the legacy target")
    }
  }

  @Test
  fun legacyLinkThatIsNotALink_isATraceError_migratedOneIsCompared() {
    val linkClick = UiAction.Click(UiTarget(text = "Read the terms", link = "terms"))
    val notLink = step(action = linkClick, settled = initial, linkIsLink = false)
    val link = step(action = linkClick, settled = initial, linkIsLink = true)

    val legacyError = TraceDiff.diff(trace(listOf(notLink)), trace(listOf(link)))
    val migratedNotLink = TraceDiff.diff(trace(listOf(link)), trace(listOf(notLink)))

    val stop = checkNotNull(legacyError.stop) { "Expected legacyError to stop" }
    assertThat(stop.traceError).isTrue()
    assertThat(stop.reason).isEqualTo("the legacy link characters are not a link")
    assertThat(legacyError.steps).isEmpty()
    assertThat(legacyError.verdict).isEqualTo(Verdict.UNVERIFIED)
    assertThat(migratedNotLink.stop).isNull()
    assertThat(migratedNotLink.verdict).isEqualTo(Verdict.MATCHED)
  }

  @Test
  fun legacyException_isATraceError_migratedOnlyException_isUnmatched() {
    val thrown = step(settled = afterOne, exception = "java.lang.IllegalStateException: boom")
    val fine = step(settled = afterOne)

    val legacyThrew = TraceDiff.diff(trace(listOf(thrown)), trace(listOf(fine)))
    val migratedThrew = TraceDiff.diff(trace(listOf(fine)), trace(listOf(thrown)))

    val legacyStop = checkNotNull(legacyThrew.stop) { "Expected legacyThrew to stop" }
    assertThat(legacyStop.traceError).isTrue()
    assertThat(legacyThrew.verdict).isEqualTo(Verdict.UNVERIFIED)
    assertThat(legacyThrew.warnings.single()).contains("IllegalStateException: boom")
    assertThat(migratedThrew.verdict).isEqualTo(Verdict.UNMATCHED)
    val migratedStop = checkNotNull(migratedThrew.stop) { "Expected migratedThrew to stop" }
    assertThat(migratedStop.traceError).isFalse()
    val check = migratedThrew.steps.single().checks.single()
    assertThat(check.dimension).isEqualTo(TraceDiff.APP_EXCEPTION)
    assertThat(check.migrated).isEqualTo("java.lang.IllegalStateException: boom")
    assertThat(ReportText.summary(migratedThrew).lines()[1])
      .startsWith("UNMATCHED at step 0 ($click): only the migrated app threw")
  }

  @Test
  fun exceptionWhileTheScreenOpened_followsTheRuleOfAStepException() {
    val notRun = step(resolution = TargetResolution.NOT_RUN)
    val fine = step(settled = afterOne)
    // What a crashed screen shows differs from the legacy one; it is not compared.
    val crashed =
      trace(listOf(notRun), initialScreen = afterTwo)
        .copy(openingException = "java.lang.IllegalArgumentException: key")
    val legacyCrashed = crashed.copy(openingException = "java.lang.IllegalStateException: legacy")

    val migratedThrew = TraceDiff.diff(trace(listOf(fine)), crashed)
    val legacyThrew = TraceDiff.diff(legacyCrashed, trace(listOf(fine)))
    val bothThrew = TraceDiff.diff(legacyCrashed, crashed)

    assertThat(migratedThrew.verdict).isEqualTo(Verdict.UNMATCHED)
    val check = migratedThrew.traceChecks.single()
    assertThat(check.dimension).isEqualTo(TraceDiff.APP_EXCEPTION)
    assertThat(check.migrated).isEqualTo("java.lang.IllegalArgumentException: key")
    assertThat(migratedThrew.stop)
      .isEqualTo(
        TraceStop(
          0,
          traceError = false,
          "only the migrated app threw java.lang.IllegalArgumentException: key",
          1,
          opening = true,
        )
      )
    assertThat(migratedThrew.initialReport.findings).isEmpty()
    assertThat(migratedThrew.steps).isEmpty()
    assertThat(ReportText.summary(migratedThrew).lines()[1])
      .startsWith("UNMATCHED while the screen opened: only the migrated app threw")
    for (report in listOf(legacyThrew, bothThrew)) {
      assertThat(report.verdict).isEqualTo(Verdict.UNVERIFIED)
      val stop = checkNotNull(report.stop) { "Expected report to stop" }
      assertThat(stop.traceError).isTrue()
      assertThat(stop.opening).isTrue()
      assertThat(report.warnings.single()).contains("IllegalStateException: legacy")
      assertThat(report.traceChecks).isEmpty()
      assertThat(ReportText.summary(report).lines()[1])
        .startsWith("TRACE ERROR while the screen opened: the legacy app threw")
    }
  }

  @Test
  fun stepNotExecutedFaithfully_isUnverifiedAndTheTraceIsStillCompared() {
    // A step not run as on a device: its outcome may depend on a Compose gesture timer that ran on
    // the wall clock. Its settled screen, facts, and the next step differ, and none of it decides.
    val swipe = UiAction.Swipe(UiTarget(text = "Item"), SwipeDirection.START)
    val legacy =
      trace(
        listOf(
          step(
            action = swipe,
            settled = afterTwo,
            probes = listOf(Fact("count", "2")),
            unverifiedReason = "Compose gesture timers run on the wall clock",
          ),
          step(settled = afterTwo, probes = listOf(Fact("count", "3"))),
        )
      )
    val migrated =
      trace(
        listOf(
          step(action = swipe, settled = afterOne, probes = listOf(Fact("count", "1"))),
          step(settled = afterOne, probes = listOf(Fact("count", "2"))),
        )
      )

    val report = TraceDiff.diff(legacy, migrated)

    // The step is unverified, and its facts and screens and the later step are still compared.
    assertThat(report.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(report.stop).isNull()
    assertThat(report.steps).hasSize(2)
    val step = report.steps[0]
    val execution = step.checks.first()
    assertThat(execution.dimension).isEqualTo(TraceDiff.STEP_EXECUTION)
    assertThat(execution.verdict).isEqualTo(Verdict.UNVERIFIED)
    assertThat(execution.legacy).isEqualTo("Compose gesture timers run on the wall clock")
    assertThat(step.checks.single { it.dimension == "count" }.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(step.settledReport).isNotNull()
    // The step after it ran as usual: compared, with no execution check of its own.
    val next = report.steps[1]
    assertThat(next.checks.map { it.dimension }).doesNotContain(TraceDiff.STEP_EXECUTION)
    assertThat(next.checks.single { it.dimension == "count" }.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(next.settledReport).isNotNull()
  }

  @Test
  fun heldCaptures_areReportOnly_settledCapturesDecide() {
    val swipe = UiAction.Swipe(UiTarget(text = "Item"), SwipeDirection.START)
    val legacyHeld = screen(textAspect("0/1", "Dragging 50px"))
    val migratedHeld = screen(textAspect("0/1", "Dragging 0px"))
    val legacy = trace(listOf(step(action = swipe, held = legacyHeld, settled = afterOne)))
    val migrated = trace(listOf(step(action = swipe, held = migratedHeld, settled = afterOne)))
    val mutant = trace(listOf(step(action = swipe, held = legacyHeld, settled = afterTwo)))

    val report = TraceDiff.diff(legacy, migrated)
    val mutantReport = TraceDiff.diff(legacy, mutant)

    val heldReport = checkNotNull(report.steps.single().heldReport) { "Step has no held report" }
    assertThat(heldReport.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(report.verdict).isEqualTo(Verdict.MATCHED)
    assertThat(ReportText.summary(report)).contains(ReportText.HELD)
    val mutantHeldReport =
      checkNotNull(mutantReport.steps.single().heldReport) { "Mutant step has no held report" }
    assertThat(mutantHeldReport.verdict).isEqualTo(Verdict.MATCHED)
    assertThat(mutantReport.verdict).isEqualTo(Verdict.UNMATCHED)
  }

  /**
   * A held screen that a side could not capture, because it did not settle while the finger was
   * held, is reported but decides nothing, like any held screen: the step is not unverified, and
   * the settled screen after the release decides it.
   */
  @Test
  fun heldScreenThatDidNotSettle_isReportOnly_andTheSettledScreenDecides() {
    val swipe = UiAction.Swipe(UiTarget(text = "Item"), SwipeDirection.DOWN)
    val held = screen(textAspect("0/1", "Pulling"))
    val note = "the screen did not settle during the held gesture"
    val legacy = trace(listOf(step(action = swipe, held = held, settled = afterOne)))
    val migrated = trace(listOf(step(action = swipe, heldNote = note, settled = afterOne)))
    val mutant = trace(listOf(step(action = swipe, heldNote = note, settled = afterTwo)))

    val report = TraceDiff.diff(legacy, migrated)
    val mutantReport = TraceDiff.diff(legacy, mutant)

    val step = report.steps.single()
    assertThat(report.verdict).isEqualTo(Verdict.MATCHED)
    assertThat(step.checks.map { it.dimension }).doesNotContain(TraceDiff.STEP_EXECUTION)
    val heldCheck = step.reportOnlyChecks.single { it.dimension == TraceDiff.HELD_SCREEN }
    assertThat(heldCheck.verdict).isEqualTo(Verdict.UNVERIFIED)
    assertThat(heldCheck.legacy).isEqualTo("captured")
    assertThat(heldCheck.migrated).isEqualTo(note)
    assertThat(ReportText.summary(report)).contains("report-only: UNVERIFIED step: held screen")
    assertThat(mutantReport.verdict).isEqualTo(Verdict.UNMATCHED)
    val mutantSettledReport =
      checkNotNull(mutantReport.steps.single().settledReport) {
        "Mutant step has no settled report"
      }
    assertThat(mutantSettledReport.verdict).isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun differentActionsOrStepCounts_areUnverified() {
    val other = UiAction.Click(UiTarget(text = "Decrement"))
    val actions =
      TraceDiff.diff(trace(listOf(step(), step())), trace(listOf(step(action = other), step())))
    val counts = TraceDiff.diff(trace(listOf(step(), step())), trace(listOf(step())))

    assertThat(actions.verdict).isEqualTo(Verdict.UNVERIFIED)
    assertThat(actions.steps.single().checks.single().dimension).isEqualTo(TraceDiff.STEP_ACTION)
    val stop = checkNotNull(actions.stop) { "Expected actions diff to stop" }
    assertThat(stop.notComparedSteps).isEqualTo(1)
    assertThat(counts.verdict).isEqualTo(Verdict.UNVERIFIED)
    assertThat(counts.traceChecks.single().dimension).isEqualTo(TraceDiff.STEP_COUNT)
  }

  @Test
  fun legacyTargetWithIndex_givesAWarningThatDecidesNothing() {
    val indexed =
      UiAction.Click(UiTarget(text = "Delete", within = UiTarget(text = "Row", index = 2)))
    val steps = listOf(step(action = indexed, settled = afterOne))

    val report = TraceDiff.diff(trace(steps), trace(steps))

    assertThat(report.verdict).isEqualTo(Verdict.MATCHED)
    assertThat(report.warnings.single()).startsWith("step 0: the legacy target uses index 2")
    assertThat(ReportText.summary(report)).contains("warning: step 0: the legacy target uses")
  }

  @Test
  fun suite_pairsTracesByName_reportsUnpairedAndPrunedTraces() {
    val a = trace(listOf(step(settled = afterOne)), name = "a")
    val b = trace(listOf(step(settled = afterOne)), name = "b")
    val bMutant = trace(listOf(step(settled = afterTwo)), name = "b")
    val onlyLegacy = trace(listOf(step()), name = "only_legacy")
    val onlyMigrated = trace(listOf(step()), name = "only_migrated")

    val suite =
      TraceDiff.diff(
        legacy = listOf(a, b, onlyLegacy),
        migrated = listOf(onlyMigrated, b, a),
        pruned = listOf("a_prefix"),
      )
    val mutantSuite = TraceDiff.diff(listOf(a, b), listOf(a, bMutant))
    val summary = ReportText.summary(suite)

    assertThat(suite.reports.map { it.name }).containsExactly("a", "b").inOrder()
    assertThat(suite.reports.map { it.verdict }).containsExactly(Verdict.MATCHED, Verdict.MATCHED)
    assertThat(suite.unpaired.map { Pair(it.legacy, it.migrated) })
      .containsExactly(Pair("only_legacy", null), Pair(null, "only_migrated"))
    assertThat(suite.verdict).isEqualTo(Verdict.UNVERIFIED)
    assertThat(summary).contains("UNVERIFIED trace pair: only_legacy -> (none)")
    assertThat(summary).contains("pruned (a prefix of another trace, not run): a_prefix")
    assertThat(summary)
      .endsWith("traces: UNVERIFIED (behavior: UNVERIFIED; component: MATCHED); style: MATCHED")
    assertThat(mutantSuite.verdict).isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun reportTextDeduplicatesStaticFindingsAcrossStepsAndPrintsNewFindingsInFull() {
    // A static header difference ("Header Legacy" vs "Header Migrated") persists across initial,
    // step 0, and step 1. Step 1 also introduces a new difference ("Result A" vs "Result B").
    val legacyInitial =
      screen(textAspect("0/1", "Header Legacy", top = 0f), textAspect("0/2", "Body", top = 50f))
    val migratedInitial =
      screen(textAspect("0/1", "Header Migrated", top = 0f), textAspect("0/2", "Body", top = 50f))
    val legacyStep1 =
      screen(textAspect("0/1", "Header Legacy", top = 0f), textAspect("0/2", "Result A", top = 50f))
    val migratedStep1 =
      screen(
        textAspect("0/1", "Header Migrated", top = 0f),
        textAspect("0/2", "Result B", top = 50f),
      )
    val legacyTrace =
      trace(
        listOf(step(settled = legacyInitial), step(settled = legacyStep1)),
        initialScreen = legacyInitial,
      )
    val migratedTrace =
      trace(
        listOf(step(settled = migratedInitial), step(settled = migratedStep1)),
        initialScreen = migratedInitial,
      )

    val summary = ReportText.summary(TraceDiff.diff(legacyTrace, migratedTrace))

    // "Header Legacy -> Header Migrated" finding is printed in full once (in initial), not 3 times.
    val header = "legacy view 0/1 / migrated view 0/1: text Header Legacy -> Header Migrated"
    assertThat(occurrences(header, summary)).isEqualTo(1)
    assertThat(summary).contains("(+1 unchanged findings from earlier steps)")
    // The new finding in step 1 ("Result A -> Result B") is printed in full under step 1.
    assertThat(summary).contains("legacy view 0/2 / migrated view 0/2: text Result A -> Result B")
  }

  @Test
  fun aScreenLeftByTheSameIntentOnBothSidesIsNotCompared() {
    val intent = Fact("intent", "Intent(component=app/.SearchActivity)")
    // A shared-element exit transition hid a card on the legacy screen behind the new activity.
    val legacy = trace(listOf(step(settled = afterOne, sideEffects = listOf(intent))))
    val migrated = trace(listOf(step(settled = afterTwo, sideEffects = listOf(intent))))

    val report = TraceDiff.diff(legacy, migrated)

    assertThat(report.developerVerdict).isEqualTo(Verdict.MATCHED)
    val step = report.steps.single()
    assertThat(step.settledReport).isNull()
    assertThat(step.checks.map { it.dimension to it.verdict })
      .contains(TraceDiff.SETTLED_BEHIND to Verdict.UNOBSERVABLE)
  }

  @Test
  fun aScreenIsComparedWhenTheIntentsDifferOrOnlyOneSideLeft() {
    val search = Fact("intent", "Intent(component=app/.SearchActivity)")
    val other = Fact("intent", "Intent(component=app/.OtherActivity)")
    val legacy = trace(listOf(step(settled = afterOne, sideEffects = listOf(search))))

    val differs =
      TraceDiff.diff(legacy, trace(listOf(step(settled = afterTwo, sideEffects = listOf(other)))))
    val stayed = TraceDiff.diff(legacy, trace(listOf(step(settled = afterTwo))))

    assertThat(differs.steps.single().settledReport).isNotNull()
    assertThat(differs.developerVerdict).isEqualTo(Verdict.UNMATCHED)
    val stayedSettled =
      checkNotNull(stayed.steps.single().settledReport) { "Step has no settled report" }
    assertThat(stayedSettled.developerVerdict).isEqualTo(Verdict.UNMATCHED)
  }

  /**
   * After navigation: a step opens another screen of the activity where no migrated root is left,
   * and a toolbar icon that capture cannot observe is unverified on both sides. Nothing there is
   * the migration's, so it does not decide.
   */
  @Test
  fun unverifiedOnAScreenThatLeftTheMigration_isReportOnly() {
    val roots =
      GateFacts(listOf(GateRoot(PxRect(0f, 100f, 400f, 800f), "settings_list", 0, emptyList())))
    val opened = withState(ScreenState(listOf(textAspect("0/1", "General")), gate = roots))
    val icon = UnverifiedAspect(NodeId("0/0"), PxRect(0f, 0f, 50f, 50f), "view 0/0", "image")
    val away = withState(ScreenState(listOf(icon, textAspect("0/2", "Export"))))
    val steps = listOf(step(settled = away))

    val report =
      TraceDiff.diff(trace(steps, initialScreen = opened), trace(steps, initialScreen = opened))

    val settled = checkNotNull(report.steps.single().settledReport) { "Step has no settled report" }
    assertThat(settled.outOfScope).hasSize(2)
    assertThat(settled.developerVerdict).isEqualTo(Verdict.MATCHED)
    // A trace that never showed migrated roots says nothing about where the migration is.
    val unscoped = TraceDiff.diff(trace(steps), trace(steps))
    val unscopedSettled =
      checkNotNull(unscoped.steps.single().settledReport) { "Unscoped step has no settled report" }
    assertThat(unscopedSettled.developerVerdict).isEqualTo(Verdict.UNVERIFIED)
  }

  @Test
  fun imeVisible_isReportOnlyWhenObserved_andOmittedWhenNull() {
    val tapField = UiAction.Click(UiTarget(editable = true))
    val open = trace(listOf(step(action = tapField, settled = afterOne, imeVisible = true)))
    val closed = trace(listOf(step(action = tapField, settled = afterOne, imeVisible = false)))
    val unobserved = trace(listOf(step(action = tapField, settled = afterOne, imeVisible = null)))

    val matched = TraceDiff.diff(open, open)
    assertThat(matched.verdict).isEqualTo(Verdict.MATCHED)
    assertThat(matched.steps.single().checks.map { it.dimension })
      .doesNotContain(TraceDiff.IME_VISIBLE)
    val matchedIme =
      matched.steps.single().reportOnlyChecks.single { it.dimension == TraceDiff.IME_VISIBLE }
    assertThat(matchedIme.verdict).isEqualTo(Verdict.MATCHED)
    assertThat(matchedIme.category).isEqualTo(Category.BEHAVIOR)
    assertThat(matchedIme.legacy).isEqualTo("true")
    assertThat(matchedIme.migrated).isEqualTo("true")

    val dismissed = TraceDiff.diff(open, closed)
    assertThat(dismissed.verdict).isEqualTo(Verdict.MATCHED)
    assertThat(dismissed.verdict(Category.BEHAVIOR)).isEqualTo(Verdict.MATCHED)
    assertThat(dismissed.developerVerdict).isEqualTo(Verdict.MATCHED)
    assertThat(dismissed.steps.single().checks.map { it.dimension })
      .doesNotContain(TraceDiff.IME_VISIBLE)
    val dismissedIme =
      dismissed.steps.single().reportOnlyChecks.single { it.dimension == TraceDiff.IME_VISIBLE }
    assertThat(dismissedIme.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(dismissedIme.category).isEqualTo(Category.BEHAVIOR)
    assertThat(dismissedIme.legacy).isEqualTo("true")
    assertThat(dismissedIme.migrated).isEqualTo("false")

    val none = TraceDiff.diff(unobserved, unobserved)
    assertThat(none.verdict).isEqualTo(Verdict.MATCHED)
    assertThat(none.steps.single().checks.map { it.dimension })
      .doesNotContain(TraceDiff.IME_VISIBLE)
    assertThat(none.steps.single().reportOnlyChecks.map { it.dimension })
      .doesNotContain(TraceDiff.IME_VISIBLE)
  }

  private fun withState(state: ScreenState): CaptureResult =
    CaptureResult(
      density = 2f,
      conditions = conditions,
      state = state,
      probed = ProbedState(state, emptyList(), null, restored = true),
    )

  private fun step(
    action: UiAction = click,
    resolution: TargetResolution = TargetResolution.RESOLVED,
    held: CaptureResult? = null,
    heldNote: String? = null,
    settled: CaptureResult? = initial,
    sideEffects: List<Fact> = emptyList(),
    probes: List<Fact> = emptyList(),
    linkIsLink: Boolean? = null,
    exception: String? = null,
    unverifiedReason: String? = null,
    imeVisible: Boolean? = null,
  ): StepCapture =
    StepCapture(
      action = action,
      resolution = resolution,
      linkIsLink = linkIsLink,
      exception = exception,
      held = held,
      heldNote = heldNote,
      settled =
        if (
          resolution == TargetResolution.RESOLVED || resolution == TargetResolution.NOT_APPLICABLE
        ) {
          settled
        } else {
          null
        },
      sideEffects = sideEffects,
      stateProbes = probes,
      unverifiedReason = unverifiedReason,
      imeVisible = imeVisible,
    )

  private fun trace(
    steps: List<StepCapture>,
    name: String = "increment",
    initialScreen: CaptureResult = initial,
  ): TraceCapture = TraceCapture(name = name, initial = initialScreen, steps = steps)

  private fun screen(vararg aspects: Aspect): CaptureResult =
    CaptureResult(
      density = 2f,
      conditions = conditions,
      state = ScreenState(aspects.toList()),
      probed =
        ProbedState(
          state = ScreenState(emptyList()),
          fields = emptyList(),
          unverified = null,
          restored = true,
        ),
    )

  /** How many times [part] appears in [text]. */
  private fun occurrences(part: String, text: String): Int = text.split(part).size - 1

  private fun textAspect(id: String, text: String, top: Float = 0f): TextAspect =
    TextAspect(
      nodeId = NodeId(id),
      bounds = PxRect(0f, top, 100f, top + 30f),
      provenance = "view $id",
      text = text,
      lineCount = 1,
      firstBaseline = top + 24f,
      lastBaseline = top + 24f,
      style = blackStyle,
    )
}
