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
import com.google.uiverification.aspect.CaptureConditions
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.ExcludedRegionAspect
import com.google.uiverification.aspect.ExcludedRegionAspect.DeclaredBy
import com.google.uiverification.aspect.GateFacts
import com.google.uiverification.aspect.GateRoot
import com.google.uiverification.aspect.GateView
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.NodeOrigin
import com.google.uiverification.aspect.ProbedState
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.ScreenState
import com.google.uiverification.marker.Skip
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Checks how [MigrationGate] judges the gate facts of a capture, and how reports print it. */
@RunWith(JUnit4::class)
class MigrationGateTest {

  @Test
  fun onlyComposeUnderTheRootPasses() {
    val report = MigrationGate.check(state(root(hosts = 1)))

    assertThat(report.verdict).isEqualTo(Verdict.MATCHED)
    assertThat(ReportText.summary(report)).startsWith("migration gate: PASS\n  root content")
  }

  @Test
  fun viewThatIsNotComposeFails() {
    val report = MigrationGate.check(state(root(hosts = 1, views = listOf(EMBEDDED_TEXT))))

    assertThat(report.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(report.roots.single().violations).containsExactly(EMBEDDED_TEXT)
    assertThat(ReportText.summary(report))
      .isEqualTo(
        "migration gate: FAIL\n" +
          "  root content [0.0, 0.0, 800.0, 1600.0]: FAIL\n" +
          "    FAIL only compose: 1 other Views\n" +
          "    not compose: embedded View [0.0, 100.0, 200.0, 140.0] @id/body\n"
      )
  }

  @Test
  fun hiddenViewFailsToo() {
    val report = MigrationGate.check(state(root(hosts = 1, views = listOf(GONE_TEXT))))

    assertThat(report.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(ReportText.summary(report))
      .contains("not compose: View [0.0, 0.0, 0.0, 0.0] (not visible)")
  }

  @Test
  fun viewOfAListedClassIsAllowedAndListed() {
    val report = MigrationGate.check(state(root(hosts = 1, views = listOf(SURFACE))))

    assertThat(report.verdict).isEqualTo(Verdict.MATCHED)
    assertThat(report.roots.single().allowed).containsExactly(SURFACE)
    assertThat(ReportText.summary(report))
      .contains("allowed: embedded View [0.0, 200.0, 160.0, 360.0], class android.view.SurfaceView")
  }

  @Test
  fun viewDeclaredByAMarkerIsAllowedAndListed() {
    val report = MigrationGate.check(state(root(hosts = 1, views = listOf(MARKED, EMBEDDED_TEXT))))

    assertThat(report.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(report.roots.single().allowed).containsExactly(MARKED)
    assertThat(report.roots.single().violations).containsExactly(EMBEDDED_TEXT)
    assertThat(ReportText.summary(report))
      .contains("allowed: embedded View [0.0, 400.0, 160.0, 460.0] @id/chart, marker")
  }

  @Test
  fun strictModeAllowsNoViewAndNamesTheIgnoredDeclarations() {
    val state = state(root(hosts = 1, views = listOf(SURFACE, MARKED)))

    val report = MigrationGate.check(state, strict = true)

    assertThat(report.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(report.roots.single().allowed).isEmpty()
    assertThat(report.roots.single().violations).containsExactly(SURFACE, MARKED).inOrder()
    val summary = ReportText.summary(report)
    assertThat(summary)
      .contains(
        "not compose: embedded View [0.0, 200.0, 160.0, 360.0] (violation: class " +
          "android.view.SurfaceView ignored in strict mode)"
      )
    assertThat(summary).contains("@id/chart (violation: marker ignored in strict mode)")
    // Without strict mode the same facts pass.
    assertThat(MigrationGate.check(state).verdict).isEqualTo(Verdict.MATCHED)
  }

  @Test
  fun rootWithoutAHostFails() {
    val report = MigrationGate.check(state(root(hosts = 0)))

    assertThat(report.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(report.roots.single().checks.map { it.dimension to it.verdict })
      .contains(MigrationGate.COMPOSE_HOST to Verdict.UNMATCHED)
  }

  @Test
  fun rootNotOnTheScreenIsUnverified() {
    val report = MigrationGate.check(state(GateRoot(null, "content", 0, emptyList())))

    assertThat(report.verdict).isEqualTo(Verdict.UNVERIFIED)
    assertThat(report.roots.single().checks.single().dimension)
      .isEqualTo(MigrationGate.ROOT_ON_SCREEN)
  }

  /**
   * A seam declares two targets and the migrated app has only one of them (a wrong id, or the
   * container was removed instead of hosting Compose): the missing one is a root without bounds, so
   * the gate is not PASS on the strength of the other root alone.
   */
  @Test
  fun missingTargetNextToAPassingRootIsUnverified() {
    val missing = GateRoot(null, null, 0, emptyList())
    val report =
      MigrationGate.check(ScreenState(emptyList(), gate = GateFacts(listOf(root(1), missing))))

    assertThat(report.roots.map { it.verdict })
      .containsExactly(Verdict.MATCHED, Verdict.UNVERIFIED)
      .inOrder()
    assertThat(report.verdict).isEqualTo(Verdict.UNVERIFIED)
    assertThat(ReportText.summary(report)).contains("(no id)")
  }

  @Test
  fun captureWithoutFactsIsUnverified() {
    val report = MigrationGate.check(ScreenState(emptyList()))

    assertThat(report.verdict).isEqualTo(Verdict.UNVERIFIED)
    assertThat(report.checks.single().dimension).isEqualTo(MigrationGate.FACTS)
  }

  @Test
  fun gateFactsWithoutARootAreUnverified() {
    val report = MigrationGate.check(ScreenState(emptyList(), gate = GateFacts(emptyList())))

    assertThat(report.verdict).isEqualTo(Verdict.UNVERIFIED)
    assertThat(report.checks.single().dimension).isEqualTo(MigrationGate.FACTS)
  }

  @Test
  fun stateBIsJudgedToo() {
    val stateA = state(root(hosts = 1))
    val stateB = state(root(hosts = 1, views = listOf(EMBEDDED_TEXT)))
    val capture =
      CaptureResult(2f, CONDITIONS, stateA, ProbedState(stateB, emptyList(), null, true))

    val report = MigrationGate.check(capture)

    assertThat(report.roots.single().verdict).isEqualTo(Verdict.MATCHED)
    assertThat(report.probed?.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(report.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(ReportText.summary(report)).contains("probed: migration gate: FAIL")
  }

  @Test
  fun partialMarkerOnViewFailsGateAndNamesSkippedCategories() {
    val styleMarked =
      GateView(
        PxRect(0f, 400f, 160f, 460f),
        NodeOrigin.EMBEDDED_VIEW,
        visible = true,
        allowed = false,
        idName = "chart",
        className = null,
        declaredBy = DeclaredBy.MARKER,
        declaredSkip = Skip.STYLE,
      )

    val report = MigrationGate.check(state(root(hosts = 1, views = listOf(styleMarked))))

    assertThat(report.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(ReportText.summary(report))
      .contains("@id/chart (violation: marker skips STYLE only; gate requires ALL)")
  }

  @Test
  fun oneSidedExclusionFailsGateWhileSymmetricAllExclusionPasses() {
    val migratedRegion =
      ExcludedRegionAspect(
        NodeId("m"),
        MARKED.bounds,
        "migrated",
        DeclaredBy.MARKER,
        null,
        Skip.ALL,
      )
    val legacyRegion =
      ExcludedRegionAspect(NodeId("l"), MARKED.bounds, "legacy", DeclaredBy.MARKER, null, Skip.ALL)
    val screen = state(root(hosts = 1, views = listOf(MARKED)))

    val oneSided =
      MigrationGate.check(
        screen,
        exclusions = listOf(ExclusionPair(null, migratedRegion, Skip.NONE)),
      )
    val honored =
      MigrationGate.check(
        screen,
        exclusions = listOf(ExclusionPair(legacyRegion, migratedRegion, Skip.ALL)),
      )

    assertThat(oneSided.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(ReportText.summary(oneSided))
      .contains("@id/chart (violation: exclusion not honored on both screens)")
    assertThat(honored.verdict).isEqualTo(Verdict.MATCHED)
    assertThat(honored.roots.single().allowed).containsExactly(MARKED)
  }

  private fun state(root: GateRoot) = ScreenState(emptyList(), gate = GateFacts(listOf(root)))

  private fun root(hosts: Int, views: List<GateView> = emptyList()) =
    GateRoot(PxRect(0f, 0f, 800f, 1600f), "content", hosts, views)

  private companion object {
    val EMBEDDED_TEXT =
      GateView(PxRect(0f, 100f, 200f, 140f), NodeOrigin.EMBEDDED_VIEW, true, false, "body", null)
    val GONE_TEXT = GateView(PxRect(0f, 0f, 0f, 0f), NodeOrigin.VIEW, false, false, null, null)
    val SURFACE =
      GateView(
        PxRect(0f, 200f, 160f, 360f),
        NodeOrigin.EMBEDDED_VIEW,
        true,
        true,
        null,
        "android.view.SurfaceView",
        DeclaredBy.CLASS,
      )
    val MARKED =
      GateView(
        PxRect(0f, 400f, 160f, 460f),
        NodeOrigin.EMBEDDED_VIEW,
        true,
        true,
        "chart",
        null,
        DeclaredBy.MARKER,
      )
    val CONDITIONS =
      CaptureConditions(400, 800, 1f, CaptureConditions.LayoutDirection.LTR, night = false)
  }
}
