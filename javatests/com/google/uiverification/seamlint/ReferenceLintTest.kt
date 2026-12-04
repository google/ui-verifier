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

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.Argb
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.CaptureConditions
import com.google.uiverification.aspect.CaptureFiles
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.aspect.GateFacts
import com.google.uiverification.aspect.GateRoot
import com.google.uiverification.aspect.ImageAspect
import com.google.uiverification.aspect.ImageFingerprint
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
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Checks the runtime rules R1 and R2 of SeamLint ([ReferenceLint]) over capture files. */
@RunWith(JUnit4::class)
class ReferenceLintTest {

  @get:Rule val folder = TemporaryFolder()

  private val dir: File
    get() = folder.root

  // R1: Ref == Ref.

  @Test
  fun twoEqualCapturesOfTheReferenceMatch() {
    val findings = ReferenceLint.selfDiff(write(side()), write(side()))

    assertThat(findings).isEmpty()
  }

  @Test
  fun aTextThatChangesBetweenCapturesIsAnError() {
    val findings =
      ReferenceLint.selfDiff(write(side(text = "3 min ago")), write(side(text = "4 min ago")))

    val finding = findings.single()
    assertThat(finding.rule).isEqualTo(SeamRule.R1)
    assertThat(finding.severity).isEqualTo(Severity.ERROR)
    assertThat(finding.message)
      .isEqualTo("two captures of the reference screen differ: component UNMATCHED")
    assertThat(finding.details).contains("3 min ago")
  }

  @Test
  fun aStyleChangeBetweenCapturesIsAWarning() {
    val findings = ReferenceLint.selfDiff(write(side()), write(side(color = BLUE)))

    val finding = findings.single()
    assertThat(finding.severity).isEqualTo(Severity.WARN)
    assertThat(finding.message).contains("differ in style (UNMATCHED)")
  }

  @Test
  fun aProfileCapturedOnceIsAnError() {
    val tablet = DisplayProfile("tablet", 800, 1280, "xhdpi")
    val findings = ReferenceLint.selfDiff(write(side() + side(profile = tablet)), write(side()))

    assertThat(findings.single().severity).isEqualTo(Severity.ERROR)
  }

  @Test
  fun unreadableCapturesAreAnError() {
    val findings = ReferenceLint.selfDiff(File(dir, "missing"), write(side()))

    assertThat(findings.single().message).startsWith("the reference captures cannot be read")
  }

  @Test
  fun aReferenceWithNoProfileIsAnErrorOfR1AndR2() {
    val empty = File(dir, "empty").apply { mkdirs() }

    for (finding in ReferenceLint.captureHealth(empty) + ReferenceLint.seededSurface(empty)) {
      assertThat(finding.severity).isEqualTo(Severity.ERROR)
      assertThat(finding.message).isEqualTo("the reference directory has no captured profile")
    }
    assertThat(ReferenceLint.captureHealth(empty).single().rule).isEqualTo(SeamRule.R1)
    assertThat(ReferenceLint.seededSurface(empty).single().rule).isEqualTo(SeamRule.R2)
  }

  @Test
  fun exceptionsOfTracesAndStepsAreErrorsAndUnresolvedTargetsWarnings() {
    val click = UiAction.Click(UiTarget(text = "Save"))
    val trace =
      TraceCapture(
        "save",
        capture(listOf(text("Notes"))),
        steps =
          listOf(
            StepCapture(
              click,
              TargetResolution.RESOLVED,
              exception = "java.lang.NullPointerException\n\tat Foo",
            ),
            StepCapture(click, TargetResolution.AMBIGUOUS),
            StepCapture(click, TargetResolution.NOT_RUN, unverifiedReason = "a step threw"),
          ),
      )
    val opening = TraceCapture("open", capture(listOf(text("Notes"))), openingException = "boom")
    val probe =
      ProbedState(ScreenState(listOf(text("Notes"))), emptyList(), "did not settle", false)
    val screen = capture(listOf(text("Notes"))).copy(probed = probe)

    val findings =
      ReferenceLint.captureHealth(
        write(mapOf(PROFILE to ProfileCaptures(screen, listOf(trace, opening))))
      )

    assertThat(findings.map { "${it.severity} ${it.message}" })
      .containsExactly(
        "WARN the probe is unverified: did not settle",
        "ERROR trace `save` step 0 threw: java.lang.NullPointerException",
        "WARN trace `save` step 1 has an AMBIGUOUS target, so the step did not run",
        "WARN trace `save` step 2 is unverified: a step threw",
        "ERROR trace `open` threw while opening the screen: boom",
      )
      .inOrder()
    assertThat(findings.map { it.profile }.toSet()).containsExactly(PROFILE.name)
  }

  @Test
  fun aHealthyReferenceHasNoHealthFindings() {
    assertThat(ReferenceLint.captureHealth(write(side()))).isEmpty()
  }

  // R2: non-vacuous seed.

  @Test
  fun aTextInsideTheMigratedRootPasses() {
    val findings = ReferenceLint.seededSurface(write(side()), profiles = listOf(PROFILE.name))

    assertWithMessage(findings.toString()).that(findings).isEmpty()
  }

  @Test
  fun anEmptyRootIsAnError() {
    val findings = ReferenceLint.seededSurface(write(side(aspects = emptyList())))

    val finding = findings.single()
    assertThat(finding.rule).isEqualTo(SeamRule.R2)
    assertThat(finding.severity).isEqualTo(Severity.ERROR)
    assertThat(finding.message).contains("no text or image inside the migrated roots")
    assertThat(finding.profile).isEqualTo(PROFILE.name)
  }

  @Test
  fun contentOutsideTheMigratedRootOrOnlyTouchingItDoesNotCount() {
    // The root spans y 100 to 1280; the toolbar title ends at its top edge.
    val toolbar = text("Notes", PxRect(10f, 40f, 210f, 100f))

    val findings = ReferenceLint.seededSurface(write(side(aspects = listOf(toolbar))))

    assertThat(findings.single().severity).isEqualTo(Severity.ERROR)
  }

  @Test
  fun anImageAloneIsSeededContent() {
    val image = ImageAspect(NodeId("0/1"), PxRect(10f, 200f, 110f, 300f), "image", WHITE)

    assertThat(ReferenceLint.seededSurface(write(side(aspects = listOf(image))))).isEmpty()
  }

  @Test
  fun onlyErrorTextsAreAnErrorEvenNextToAnIcon() {
    val icon = ImageAspect(NodeId("0/1"), PxRect(10f, 200f, 110f, 300f), "image", WHITE)
    val aspects = listOf(icon, text("Something went wrong."), text("  "))

    val findings = ReferenceLint.seededSurface(write(side(aspects = aspects)))

    assertThat(findings.single().message)
      .isEqualTo(
        "the migrated roots show only error texts (\"Something went wrong.\"); seed() did not " +
          "load the screen's content"
      )
  }

  @Test
  fun anErrorTextNextToContentPasses() {
    val aspects = listOf(text("Something went wrong"), text("Groceries"))

    assertThat(ReferenceLint.seededSurface(write(side(aspects = aspects)))).isEmpty()
  }

  @Test
  fun withoutMigratedRootsTheWholeScreenCountsWithANote() {
    val findings = ReferenceLint.seededSurface(write(side(gate = null)))

    assertThat(findings.single().severity).isEqualTo(Severity.INFO)
  }

  @Test
  fun aProfileNotCapturedIsAnError() {
    val findings =
      ReferenceLint.seededSurface(write(side()), profiles = listOf("compact", "tablet"))

    assertThat(findings.single().profile).isEqualTo("tablet")
    assertThat(findings.single().message).isEqualTo("the profile was not captured")
  }

  private var written = 0

  /** Writes [side] to a new directory and returns it. */
  private fun write(side: Map<DisplayProfile, ProfileCaptures>): File {
    val sideDir = File(dir, "side_${written++}")
    check(sideDir.mkdirs())
    for ((profile, captures) in side) CaptureFiles.write(sideDir, profile, captures)
    return sideDir
  }

  /** One profile whose screen shows [aspects] (by default a text) under the root of [gate]. */
  private fun side(
    profile: DisplayProfile = PROFILE,
    text: String = "Groceries",
    color: Argb = RED,
    aspects: List<Aspect> = listOf(text(text, color = color)),
    gate: GateFacts? = GATE,
  ): Map<DisplayProfile, ProfileCaptures> {
    val screen = capture(aspects, gate)
    return mapOf(profile to ProfileCaptures(screen, listOf(TraceCapture("open", screen))))
  }

  private fun capture(aspects: List<Aspect>, gate: GateFacts? = GATE): CaptureResult {
    val state = ScreenState(aspects, gate = gate)
    val conditions = CaptureConditions(360, 640, 1f, CaptureConditions.LayoutDirection.LTR, false)
    return CaptureResult(2f, conditions, state, ProbedState(state, emptyList(), null, true))
  }

  /** A text at [bounds]; its node id follows from its content, the same in every capture. */
  private fun text(
    text: String,
    bounds: PxRect = PxRect(10f, 200f, 210f, 230f),
    color: Argb = RED,
  ): TextAspect =
    TextAspect(
      NodeId("0/${text.hashCode().toUInt()}"),
      bounds,
      "text",
      text = text,
      lineCount = 1,
      firstBaseline = bounds.bottom - 6f,
      lastBaseline = bounds.bottom - 6f,
      style = TextStyle(color = color, fontSize = 32f, fontWeight = 400, italic = false),
    )

  private companion object {
    val PROFILE = DisplayProfile("compact", 360, 640, "xhdpi")
    val GATE = GateFacts(listOf(GateRoot(PxRect(0f, 100f, 720f, 1280f), "content", 0, emptyList())))
    val RED = Argb(0xFFFF0000.toInt())
    val BLUE = Argb(0xFF0000FF.toInt())
    val WHITE = ImageFingerprint("ffff".repeat(36))
  }
}
