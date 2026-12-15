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
import com.google.uiverification.aspect.AffordanceAspect
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.CaptureConditions
import com.google.uiverification.aspect.CaptureJson
import com.google.uiverification.aspect.CaptureNode
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.Comparison
import com.google.uiverification.aspect.DrawableAspect
import com.google.uiverification.aspect.ExcludedRegionAspect
import com.google.uiverification.aspect.GateFacts
import com.google.uiverification.aspect.GateRoot
import com.google.uiverification.aspect.ImageFingerprint
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.NodeOrigin
import com.google.uiverification.aspect.ProbedState
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.ScreenState
import com.google.uiverification.marker.Skip
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class RootBackgroundDiffTest {

  @Test
  fun isOpaqueInterior_distinguishesOpaqueFillFromTranslucentAndHollowBorder() {
    val solidOpaque = ImageFingerprint("ffff".repeat(36))
    val translucent = ImageFingerprint("7fff".repeat(36))
    // Hollow border: outer ring opaque, 4x4 interior transparent.
    val borderHex = StringBuilder(144)
    for (y in 0 until 6) {
      for (x in 0 until 6) {
        val isBorder = x == 0 || x == 5 || y == 0 || y == 5
        borderHex.append(if (isBorder) "ffff" else "0000")
      }
    }
    val hollowBorder = ImageFingerprint(borderHex.toString())
    // Rounded corners: 4 corners partially transparent, 4x4 interior opaque.
    val roundedHex = StringBuilder(144)
    for (y in 0 until 6) {
      for (x in 0 until 6) {
        val isCorner = (x == 0 || x == 5) && (y == 0 || y == 5)
        roundedHex.append(if (isCorner) "cfff" else "ffff")
      }
    }
    val roundedFill = ImageFingerprint(roundedHex.toString())

    assertThat(solidOpaque.isOpaqueInterior()).isTrue()
    assertThat(roundedFill.isOpaqueInterior()).isTrue()
    assertThat(translucent.isOpaqueInterior()).isFalse()
    assertThat(hollowBorder.isOpaqueInterior()).isFalse()
  }

  @Test
  fun transparentLegacyMigratedRoot_vsOpaqueMigratedRoot_isMatchedWithReportOnlyDiagnostic() {
    val decorBounds = PxRect(0f, 0f, 720f, 1280f)
    val rootBounds = PxRect(0f, 0f, 720f, 1280f)
    // Both sides have an opaque DecorView ancestor (windowBackground), outside migratedRoot.
    // Idiomatic Compose Scaffold/Surface(fillMaxSize) paints an opaque background over a legacy
    // XML root that omitted android:background: must be MATCHED on developerVerdict (0% FA) while
    // emitting ROOT_BACKGROUND in reportOnlyChecks.
    val decorDrawable = DrawableAspect(NodeId("0"), decorBounds, "decor", OPAQUE_WHITE)
    val surfaceDrawable = DrawableAspect(NodeId("0/0/c/0"), rootBounds, "surface", OPAQUE_DARK)

    val legacy =
      capture(
        aspects = listOf(decorDrawable),
        nodes =
          listOf(
            CaptureNode(NodeId("0"), null, decorBounds, origin = NodeOrigin.VIEW),
            CaptureNode(NodeId("0/0"), NodeId("0"), rootBounds, origin = NodeOrigin.VIEW),
          ),
        gate =
          GateFacts(listOf(GateRoot(rootBounds, "content", 0, emptyList(), nodeId = NodeId("0/0")))),
      )
    val migrated =
      capture(
        aspects = listOf(decorDrawable, surfaceDrawable),
        nodes =
          listOf(
            CaptureNode(NodeId("0"), null, decorBounds, origin = NodeOrigin.VIEW),
            CaptureNode(NodeId("0/0"), NodeId("0"), rootBounds, origin = NodeOrigin.HOST),
            CaptureNode(NodeId("0/0/c/0"), NodeId("0/0"), rootBounds, origin = NodeOrigin.COMPOSE),
          ),
        gate =
          GateFacts(listOf(GateRoot(rootBounds, "content", 1, emptyList(), nodeId = NodeId("0/0")))),
      )

    val report = Diff.diff(legacy, migrated)

    assertThat(report.verdict).isEqualTo(Verdict.MATCHED)
    assertThat(report.developerVerdict).isEqualTo(Verdict.MATCHED)
    assertThat(report.verdict(Category.COMPONENT)).isEqualTo(Verdict.MATCHED)
    assertThat(report.findings).isEmpty()
    assertThat(report.reportOnlyChecks)
      .contains(
        Check(Diff.ROOT_BACKGROUND, Verdict.UNMATCHED, "transparent", "opaque", Category.COMPONENT)
      )
  }

  @Test
  fun opaqueLegacyMigratedRoot_vsOpaqueMigratedRoot_isMatched() {
    val bounds = PxRect(0f, 0f, 720f, 1280f)
    val legacyBg = DrawableAspect(NodeId("0/0/0"), bounds, "legacy_root", OPAQUE_WHITE)
    val surfaceBg = DrawableAspect(NodeId("0/0/c/0"), bounds, "surface", OPAQUE_DARK)

    val legacy =
      capture(
        aspects = listOf(legacyBg),
        nodes =
          listOf(
            CaptureNode(NodeId("0"), null, bounds, origin = NodeOrigin.VIEW),
            CaptureNode(NodeId("0/0"), NodeId("0"), bounds, origin = NodeOrigin.VIEW),
            CaptureNode(NodeId("0/0/0"), NodeId("0/0"), bounds, origin = NodeOrigin.VIEW),
          ),
        gate =
          GateFacts(listOf(GateRoot(bounds, "content", 0, emptyList(), nodeId = NodeId("0/0")))),
      )
    val migrated =
      capture(
        aspects = listOf(surfaceBg),
        nodes =
          listOf(
            CaptureNode(NodeId("0"), null, bounds, origin = NodeOrigin.VIEW),
            CaptureNode(NodeId("0/0"), NodeId("0"), bounds, origin = NodeOrigin.HOST),
            CaptureNode(NodeId("0/0/c/0"), NodeId("0/0"), bounds, origin = NodeOrigin.COMPOSE),
          ),
        gate =
          GateFacts(listOf(GateRoot(bounds, "content", 1, emptyList(), nodeId = NodeId("0/0")))),
      )

    val report = Diff.diff(legacy, migrated)

    assertThat(report.verdict).isEqualTo(Verdict.MATCHED)
    assertThat(report.developerVerdict).isEqualTo(Verdict.MATCHED)
  }

  @Test
  fun translucentOrPartialMigratedDrawable_overTransparentLegacyRoot_isMatched() {
    val bounds = PxRect(0f, 0f, 720f, 1280f)
    val scrim =
      DrawableAspect(NodeId("0/0/c/0"), bounds, "scrim", ImageFingerprint("5000".repeat(36)))
    val zeroAlphaSurface =
      DrawableAspect(NodeId("0/0/c/1"), bounds, "faded", OPAQUE_DARK, opacity = 0f)
    val smallCard =
      DrawableAspect(NodeId("0/0/c/2"), PxRect(32f, 32f, 688f, 300f), "card", OPAQUE_WHITE)

    val legacy =
      capture(
        aspects = emptyList(),
        nodes =
          listOf(
            CaptureNode(NodeId("0"), null, bounds, origin = NodeOrigin.VIEW),
            CaptureNode(NodeId("0/0"), NodeId("0"), bounds, origin = NodeOrigin.VIEW),
          ),
        gate =
          GateFacts(listOf(GateRoot(bounds, "content", 0, emptyList(), nodeId = NodeId("0/0")))),
      )
    val migrated =
      capture(
        aspects = listOf(scrim, zeroAlphaSurface, smallCard),
        nodes =
          listOf(
            CaptureNode(NodeId("0"), null, bounds, origin = NodeOrigin.VIEW),
            CaptureNode(NodeId("0/0"), NodeId("0"), bounds, origin = NodeOrigin.HOST),
            CaptureNode(NodeId("0/0/c/0"), NodeId("0/0"), bounds, origin = NodeOrigin.COMPOSE),
            CaptureNode(NodeId("0/0/c/1"), NodeId("0/0"), bounds, origin = NodeOrigin.COMPOSE),
            CaptureNode(
              NodeId("0/0/c/2"),
              NodeId("0/0"),
              PxRect(32f, 32f, 688f, 300f),
              origin = NodeOrigin.COMPOSE,
            ),
          ),
        gate =
          GateFacts(listOf(GateRoot(bounds, "content", 1, emptyList(), nodeId = NodeId("0/0")))),
      )

    val report = Diff.diff(legacy, migrated)

    assertThat(report.verdict).isEqualTo(Verdict.MATCHED)
  }

  @Test
  fun opaqueHostContainer_doesNotMaskOpaqueMigratedSurfaceInsideIt() {
    val bounds = PxRect(0f, 640f, 720f, 1280f)
    // Host container (e.g. design_bottom_sheet / ConstrainedHeightHost) has its own opaque bg on
    // both sides; legacy child is transparent, migrated Compose child adds an opaque Surface.
    val hostDrawable = DrawableAspect(NodeId("0/0"), bounds, "host_sheet", OPAQUE_WHITE)
    val surfaceDrawable = DrawableAspect(NodeId("0/0/c/0"), bounds, "surface", OPAQUE_DARK)

    val legacy =
      capture(
        aspects = listOf(hostDrawable),
        nodes =
          listOf(
            CaptureNode(NodeId("0"), null, PxRect(0f, 0f, 720f, 1280f), origin = NodeOrigin.VIEW),
            CaptureNode(NodeId("0/0"), NodeId("0"), bounds, origin = NodeOrigin.VIEW),
            CaptureNode(NodeId("0/0/0"), NodeId("0/0"), bounds, origin = NodeOrigin.VIEW),
          ),
        gate = GateFacts(listOf(GateRoot(bounds, "sheet", 0, emptyList(), nodeId = NodeId("0/0")))),
      )
    val migrated =
      capture(
        aspects = listOf(hostDrawable, surfaceDrawable),
        nodes =
          listOf(
            CaptureNode(NodeId("0"), null, PxRect(0f, 0f, 720f, 1280f), origin = NodeOrigin.VIEW),
            CaptureNode(NodeId("0/0"), NodeId("0"), bounds, origin = NodeOrigin.VIEW),
            CaptureNode(NodeId("0/0/c/0"), NodeId("0/0"), bounds, origin = NodeOrigin.COMPOSE),
          ),
        gate = GateFacts(listOf(GateRoot(bounds, "sheet", 1, emptyList(), nodeId = NodeId("0/0")))),
      )

    val report = Diff.diff(legacy, migrated)

    assertThat(report.developerVerdict).isEqualTo(Verdict.MATCHED)
    assertThat(report.findings).isEmpty()
    assertThat(report.reportOnlyChecks)
      .contains(
        Check(Diff.ROOT_BACKGROUND, Verdict.UNMATCHED, "transparent", "opaque", Category.COMPONENT)
      )
  }

  @Test
  fun asymmetricGate_legacyNullGate_transparentFragmentUnderOpaqueDecorView_reportsRootBackground() {
    val bounds = PxRect(0f, 0f, 720f, 1280f)
    val decorDrawable = DrawableAspect(NodeId("0"), bounds, "decor", OPAQUE_WHITE)
    val surfaceDrawable = DrawableAspect(NodeId("0/0/c/0"), bounds, "surface", OPAQUE_DARK)

    val legacy =
      capture(
        aspects = listOf(decorDrawable),
        nodes =
          listOf(
            CaptureNode(NodeId("0"), null, bounds, origin = NodeOrigin.VIEW),
            CaptureNode(NodeId("0/0"), NodeId("0"), bounds, origin = NodeOrigin.VIEW),
          ),
        gate = null,
      )
    val migrated =
      capture(
        aspects = listOf(decorDrawable, surfaceDrawable),
        nodes =
          listOf(
            CaptureNode(NodeId("0"), null, bounds, origin = NodeOrigin.VIEW),
            CaptureNode(NodeId("0/0"), NodeId("0"), bounds, origin = NodeOrigin.HOST),
            CaptureNode(NodeId("0/0/c/0"), NodeId("0/0"), bounds, origin = NodeOrigin.COMPOSE),
          ),
        gate =
          GateFacts(listOf(GateRoot(bounds, "content", 1, emptyList(), nodeId = NodeId("0/0")))),
      )

    val report = Diff.diff(legacy, migrated)

    assertThat(report.developerVerdict).isEqualTo(Verdict.MATCHED)
    assertThat(report.reportOnlyChecks)
      .contains(
        Check(Diff.ROOT_BACKGROUND, Verdict.UNMATCHED, "transparent", "opaque", Category.COMPONENT)
      )
  }

  @Test
  fun asymmetricGate_legacyNullGate_opaqueLegacyChildInsideDecorView_isMatched() {
    val bounds = PxRect(0f, 0f, 720f, 1280f)
    val decorDrawable = DrawableAspect(NodeId("0"), bounds, "decor", OPAQUE_WHITE)
    val childDrawable = DrawableAspect(NodeId("0/0/0"), bounds, "constraint_layout", OPAQUE_WHITE)
    val surfaceDrawable = DrawableAspect(NodeId("0/0/c/0"), bounds, "surface", OPAQUE_DARK)

    val legacy =
      capture(
        aspects = listOf(decorDrawable, childDrawable),
        nodes =
          listOf(
            CaptureNode(NodeId("0"), null, bounds, origin = NodeOrigin.VIEW),
            CaptureNode(NodeId("0/0"), NodeId("0"), bounds, origin = NodeOrigin.VIEW),
            CaptureNode(NodeId("0/0/0"), NodeId("0/0"), bounds, origin = NodeOrigin.VIEW),
          ),
        gate = null,
      )
    val migrated =
      capture(
        aspects = listOf(decorDrawable, surfaceDrawable),
        nodes =
          listOf(
            CaptureNode(NodeId("0"), null, bounds, origin = NodeOrigin.VIEW),
            CaptureNode(NodeId("0/0"), NodeId("0"), bounds, origin = NodeOrigin.HOST),
            CaptureNode(NodeId("0/0/c/0"), NodeId("0/0"), bounds, origin = NodeOrigin.COMPOSE),
          ),
        gate =
          GateFacts(listOf(GateRoot(bounds, "content", 1, emptyList(), nodeId = NodeId("0/0")))),
      )

    val report = Diff.diff(legacy, migrated)

    assertThat(report.developerVerdict).isEqualTo(Verdict.MATCHED)
  }

  @Test
  fun gateWindows_secondaryPopupWindowIsNotFlaggedAsRootBackground() {
    val activityBounds = PxRect(0f, 0f, 720f, 1280f)
    val tooltipBounds = PxRect(0f, 104f, 107f, 152f)
    val surfaceDrawable = DrawableAspect(NodeId("w1/0/c/0"), tooltipBounds, "tooltip", OPAQUE_DARK)

    val legacy =
      capture(
        aspects = emptyList(),
        nodes =
          listOf(
            CaptureNode(NodeId("0"), null, activityBounds, origin = NodeOrigin.VIEW),
            CaptureNode(NodeId("w1"), null, tooltipBounds, origin = NodeOrigin.VIEW),
            CaptureNode(NodeId("w1/0"), NodeId("w1"), tooltipBounds, origin = NodeOrigin.VIEW),
          ),
        gate =
          GateFacts(
            roots =
              listOf(GateRoot(activityBounds, "content", 0, emptyList(), nodeId = NodeId("0"))),
            windows =
              listOf(
                GateRoot(
                  tooltipBounds,
                  "content",
                  0,
                  emptyList(),
                  window = 1,
                  nodeId = NodeId("w1/0"),
                )
              ),
          ),
      )
    val migrated =
      capture(
        aspects = listOf(surfaceDrawable),
        nodes =
          listOf(
            CaptureNode(NodeId("0"), null, activityBounds, origin = NodeOrigin.VIEW),
            CaptureNode(NodeId("w1"), null, tooltipBounds, origin = NodeOrigin.VIEW),
            CaptureNode(NodeId("w1/0"), NodeId("w1"), tooltipBounds, origin = NodeOrigin.HOST),
            CaptureNode(
              NodeId("w1/0/c/0"),
              NodeId("w1/0"),
              tooltipBounds,
              origin = NodeOrigin.COMPOSE,
            ),
          ),
        gate =
          GateFacts(
            roots =
              listOf(GateRoot(activityBounds, "content", 1, emptyList(), nodeId = NodeId("0"))),
            windows =
              listOf(
                GateRoot(
                  tooltipBounds,
                  "content",
                  1,
                  emptyList(),
                  window = 1,
                  nodeId = NodeId("w1/0"),
                )
              ),
          ),
      )

    val report = Diff.diff(legacy, migrated)

    assertThat(report.developerVerdict).isEqualTo(Verdict.MATCHED)
  }

  @Test
  fun gateRootNodeId_roundTripsThroughCaptureJson() {
    val bounds = PxRect(0f, 0f, 720f, 1280f)
    val original =
      capture(
        aspects = emptyList(),
        nodes = listOf(CaptureNode(NodeId("0/1"), null, bounds, origin = NodeOrigin.HOST)),
        gate =
          GateFacts(listOf(GateRoot(bounds, "content", 1, emptyList(), nodeId = NodeId("0/1")))),
      )

    val roundTripped = CaptureJson.read(CaptureJson.write(original))

    assertThat(roundTripped.state.gate?.roots?.single()?.nodeId).isEqualTo(NodeId("0/1"))
  }

  @Test
  fun rootHeight_withinTolerance_isMatched() {
    // 240dp vs 270dp at density 2f: 30dp delta <= max(48dp, 20% * 240dp = 48dp).
    val legacyBounds = PxRect(0f, 0f, 720f, 480f)
    val migratedBounds = PxRect(0f, 0f, 720f, 540f)
    val legacy =
      capture(
        aspects = emptyList(),
        nodes = listOf(CaptureNode(NodeId("0/0"), null, legacyBounds, origin = NodeOrigin.VIEW)),
        gate =
          GateFacts(listOf(GateRoot(legacyBounds, "sheet", 0, emptyList(), nodeId = NodeId("0/0")))),
      )
    val migrated =
      capture(
        aspects = emptyList(),
        nodes = listOf(CaptureNode(NodeId("0/0"), null, migratedBounds, origin = NodeOrigin.HOST)),
        gate =
          GateFacts(
            listOf(GateRoot(migratedBounds, "sheet", 1, emptyList(), nodeId = NodeId("0/0")))
          ),
      )

    val report = Diff.diff(legacy, migrated)

    assertThat(report.developerVerdict).isEqualTo(Verdict.MATCHED)
    assertThat(report.reportOnlyChecks.map { it.dimension }).doesNotContain(Diff.ROOT_HEIGHT)
    assertThat(report.screenChecks.map { it.dimension }).doesNotContain(Diff.ROOT_HEIGHT)
  }

  @Test
  fun rootHeight_beyondTolerance_isMatchedWithReportOnlyDiagnostic() {
    // 120dp wrap_content legacy root vs 640dp ComposeView MATCH_PARENT (and 240dp vs 400dp):
    // must NOT fail developerVerdict (0% FA) while emitting ROOT_HEIGHT in reportOnlyChecks.
    val legacyBounds = PxRect(0f, 800f, 720f, 1280f)
    val migratedBounds = PxRect(0f, 480f, 720f, 1280f)
    val legacy =
      capture(
        aspects = emptyList(),
        nodes = listOf(CaptureNode(NodeId("0/0"), null, legacyBounds, origin = NodeOrigin.VIEW)),
        gate =
          GateFacts(listOf(GateRoot(legacyBounds, "sheet", 0, emptyList(), nodeId = NodeId("0/0")))),
      )
    val migrated =
      capture(
        aspects = emptyList(),
        nodes = listOf(CaptureNode(NodeId("0/0"), null, migratedBounds, origin = NodeOrigin.HOST)),
        gate =
          GateFacts(
            listOf(GateRoot(migratedBounds, "sheet", 1, emptyList(), nodeId = NodeId("0/0")))
          ),
      )

    val report = Diff.diff(legacy, migrated)

    assertThat(report.verdict).isEqualTo(Verdict.MATCHED)
    assertThat(report.developerVerdict).isEqualTo(Verdict.MATCHED)
    assertThat(report.verdict(Category.COMPONENT)).isEqualTo(Verdict.MATCHED)
    assertThat(report.screenChecks.map { it.dimension }).doesNotContain(Diff.ROOT_HEIGHT)
    assertThat(report.reportOnlyChecks)
      .contains(Check(Diff.ROOT_HEIGHT, Verdict.UNMATCHED, "240dp", "400dp", Category.COMPONENT))
  }

  @Test
  fun rootHeight_wrapContent120dpVsMatchParent640dp_doesNotFailDeveloperVerdict() {
    val legacyBounds = PxRect(0f, 0f, 720f, 240f) // 120dp at density 2f
    val migratedBounds = PxRect(0f, 0f, 720f, 1280f) // 640dp at density 2f
    val legacy =
      capture(
        aspects = emptyList(),
        nodes = listOf(CaptureNode(NodeId("0/0"), null, legacyBounds, origin = NodeOrigin.VIEW)),
        gate =
          GateFacts(
            listOf(GateRoot(legacyBounds, "content", 0, emptyList(), nodeId = NodeId("0/0")))
          ),
      )
    val migrated =
      capture(
        aspects = emptyList(),
        nodes = listOf(CaptureNode(NodeId("0/0"), null, migratedBounds, origin = NodeOrigin.HOST)),
        gate =
          GateFacts(
            listOf(GateRoot(migratedBounds, "content", 1, emptyList(), nodeId = NodeId("0/0")))
          ),
      )

    val report = Diff.diff(legacy, migrated)

    assertThat(report.developerVerdict).isEqualTo(Verdict.MATCHED)
    assertThat(report.reportOnlyChecks)
      .contains(Check(Diff.ROOT_HEIGHT, Verdict.UNMATCHED, "120dp", "640dp", Category.COMPONENT))
  }

  @Test
  fun rootHeight_skippedWhenMigrationLeft() {
    val legacyBounds = PxRect(0f, 0f, 720f, 480f)
    val migratedBounds = PxRect(0f, 0f, 720f, 800f)
    val legacy =
      capture(
        aspects = emptyList(),
        nodes = listOf(CaptureNode(NodeId("0/0"), null, legacyBounds, origin = NodeOrigin.VIEW)),
        gate =
          GateFacts(listOf(GateRoot(legacyBounds, "sheet", 0, emptyList(), nodeId = NodeId("0/0")))),
      )
    val migrated =
      capture(
        aspects = emptyList(),
        nodes = listOf(CaptureNode(NodeId("0/0"), null, migratedBounds, origin = NodeOrigin.HOST)),
        gate =
          GateFacts(
            listOf(GateRoot(migratedBounds, "sheet", 1, emptyList(), nodeId = NodeId("0/0")))
          ),
      )

    val report = Diff.diff(legacy, migrated, migrationLeft = true)

    assertThat(report.screenChecks.map { it.dimension }).doesNotContain(Diff.ROOT_HEIGHT)
    assertThat(report.reportOnlyChecks.map { it.dimension }).doesNotContain(Diff.ROOT_HEIGHT)
  }

  @Test
  fun rootScroll_introducedOverNonScrollableLegacyRoot_isMatchedWithReportOnlyDiagnostic() {
    val rootBounds = PxRect(0f, 680f, 720f, 1280f)
    val scrollAffordance =
      AffordanceAspect(
        nodeId = NodeId("0/0/c/0"),
        bounds = rootBounds,
        provenance = "verticalScroll",
        actions = setOf(AffordanceAspect.Action.SCROLL),
        enabled = true,
        checked = null,
      )
    val legacy =
      capture(
        aspects = emptyList(),
        nodes = listOf(CaptureNode(NodeId("0/0"), null, rootBounds, origin = NodeOrigin.VIEW)),
        gate =
          GateFacts(listOf(GateRoot(rootBounds, "sheet", 0, emptyList(), nodeId = NodeId("0/0")))),
      )
    val migrated =
      capture(
        aspects = listOf(scrollAffordance),
        nodes =
          listOf(
            CaptureNode(NodeId("0/0"), null, rootBounds, origin = NodeOrigin.HOST),
            CaptureNode(NodeId("0/0/c/0"), NodeId("0/0"), rootBounds, origin = NodeOrigin.COMPOSE),
          ),
        gate =
          GateFacts(listOf(GateRoot(rootBounds, "sheet", 1, emptyList(), nodeId = NodeId("0/0")))),
      )

    val report = Diff.diff(legacy, migrated)

    assertThat(report.verdict).isEqualTo(Verdict.MATCHED)
    assertThat(report.developerVerdict).isEqualTo(Verdict.MATCHED)
    assertThat(report.verdict(Category.COMPONENT)).isEqualTo(Verdict.MATCHED)
    assertThat(report.findings).isEmpty()
    assertThat(report.reportOnlyChecks)
      .contains(
        Check(
          Diff.ROOT_SCROLL,
          Verdict.UNMATCHED,
          "not scrollable",
          "scrollable",
          Category.COMPONENT,
        )
      )
  }

  @Test
  fun rootScroll_matchingScrollOnBothSides_isMatched() {
    val rootBounds = PxRect(0f, 680f, 720f, 1280f)
    val legacyScroll =
      AffordanceAspect(
        nodeId = NodeId("0/0/0"),
        bounds = rootBounds,
        provenance = "ScrollView",
        actions = setOf(AffordanceAspect.Action.SCROLL),
        enabled = true,
        checked = null,
      )
    val migratedScroll =
      AffordanceAspect(
        nodeId = NodeId("0/0/c/0"),
        bounds = rootBounds,
        provenance = "verticalScroll",
        actions = setOf(AffordanceAspect.Action.SCROLL),
        enabled = true,
        checked = null,
      )
    val legacy =
      capture(
        aspects = listOf(legacyScroll),
        nodes =
          listOf(
            CaptureNode(NodeId("0/0"), null, rootBounds, origin = NodeOrigin.VIEW),
            CaptureNode(NodeId("0/0/0"), NodeId("0/0"), rootBounds, origin = NodeOrigin.VIEW),
          ),
        gate =
          GateFacts(listOf(GateRoot(rootBounds, "sheet", 0, emptyList(), nodeId = NodeId("0/0")))),
      )
    val migrated =
      capture(
        aspects = listOf(migratedScroll),
        nodes =
          listOf(
            CaptureNode(NodeId("0/0"), null, rootBounds, origin = NodeOrigin.HOST),
            CaptureNode(NodeId("0/0/c/0"), NodeId("0/0"), rootBounds, origin = NodeOrigin.COMPOSE),
          ),
        gate =
          GateFacts(listOf(GateRoot(rootBounds, "sheet", 1, emptyList(), nodeId = NodeId("0/0")))),
      )

    val report = Diff.diff(legacy, migrated)

    assertThat(report.developerVerdict).isEqualTo(Verdict.MATCHED)
    assertThat(report.findings).isEmpty()
  }

  @Test
  fun rootScroll_editableFieldWithScrollAction_isNotFlagged() {
    val rootBounds = PxRect(0f, 0f, 720f, 600f)
    val fieldBounds = PxRect(16f, 16f, 704f, 120f)
    val editableScroll =
      AffordanceAspect(
        nodeId = NodeId("0/0/c/0"),
        bounds = fieldBounds,
        provenance = "OutlinedTextField",
        actions = setOf(AffordanceAspect.Action.EDIT, AffordanceAspect.Action.SCROLL),
        enabled = true,
        checked = null,
      )
    val legacy =
      capture(
        aspects = emptyList(),
        nodes = listOf(CaptureNode(NodeId("0/0"), null, rootBounds, origin = NodeOrigin.VIEW)),
        gate =
          GateFacts(listOf(GateRoot(rootBounds, "sheet", 0, emptyList(), nodeId = NodeId("0/0")))),
      )
    val migrated =
      capture(
        aspects = listOf(editableScroll),
        nodes =
          listOf(
            CaptureNode(NodeId("0/0"), null, rootBounds, origin = NodeOrigin.HOST),
            CaptureNode(NodeId("0/0/c/0"), NodeId("0/0"), fieldBounds, origin = NodeOrigin.COMPOSE),
          ),
        gate =
          GateFacts(listOf(GateRoot(rootBounds, "sheet", 1, emptyList(), nodeId = NodeId("0/0")))),
      )

    val report = Diff.diff(legacy, migrated)

    assertThat(report.developerVerdict).isEqualTo(Verdict.MATCHED)
    assertThat(report.findings).isEmpty()
  }

  @Test
  fun rootScroll_composeToCompose_doesNotDuplicateAffordanceDiff() {
    val rootBounds = PxRect(0f, 680f, 720f, 1280f)
    val migratedScroll =
      AffordanceAspect(
        nodeId = NodeId("0/0/c/0"),
        bounds = rootBounds,
        provenance = "verticalScroll",
        actions = setOf(AffordanceAspect.Action.SCROLL),
        enabled = true,
        checked = null,
      )
    val legacy =
      capture(
          aspects = emptyList(),
          nodes = listOf(CaptureNode(NodeId("0/0"), null, rootBounds, origin = NodeOrigin.HOST)),
          gate =
            GateFacts(listOf(GateRoot(rootBounds, "sheet", 1, emptyList(), nodeId = NodeId("0/0")))),
        )
        .copy(comparison = Comparison.COMPOSE_TO_COMPOSE)
    val migrated =
      capture(
          aspects = listOf(migratedScroll),
          nodes =
            listOf(
              CaptureNode(NodeId("0/0"), null, rootBounds, origin = NodeOrigin.HOST),
              CaptureNode(NodeId("0/0/c/0"), NodeId("0/0"), rootBounds, origin = NodeOrigin.COMPOSE),
            ),
          gate =
            GateFacts(listOf(GateRoot(rootBounds, "sheet", 1, emptyList(), nodeId = NodeId("0/0")))),
        )
        .copy(comparison = Comparison.COMPOSE_TO_COMPOSE)

    val report = Diff.diff(legacy, migrated)

    assertThat(report.developerVerdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(report.findings.flatMap { it.checks }.map { it.dimension })
      .doesNotContain(Diff.ROOT_SCROLL)
  }

  @Test
  fun rootBackgroundAndRootScroll_insideHonoredExclusion_areSkippedWithoutCrashing() {
    val rootBounds = PxRect(0f, 0f, 720f, 600f)
    val exclusion =
      ExcludedRegionAspect(
        nodeId = NodeId("0/0"),
        bounds = rootBounds,
        provenance = "sheet",
        className = "FrameLayout",
        declaredBy = ExcludedRegionAspect.DeclaredBy.MARKER,
        skip = Skip.CONTENT,
      )
    val opaqueFill =
      DrawableAspect(
        nodeId = NodeId("0/0/c/0"),
        bounds = rootBounds,
        provenance = "Surface",
        fingerprint = OPAQUE_WHITE,
        opacity = 1f,
      )
    val migratedScroll =
      AffordanceAspect(
        nodeId = NodeId("0/0/c/0"),
        bounds = rootBounds,
        provenance = "Column",
        actions = setOf(AffordanceAspect.Action.SCROLL),
        enabled = true,
        checked = null,
      )
    val legacy =
      capture(
        aspects = listOf(exclusion),
        nodes = listOf(CaptureNode(NodeId("0/0"), null, rootBounds, origin = NodeOrigin.VIEW)),
        gate =
          GateFacts(listOf(GateRoot(rootBounds, "sheet", 0, emptyList(), nodeId = NodeId("0/0")))),
      )
    val migrated =
      capture(
        aspects = listOf(exclusion, opaqueFill, migratedScroll),
        nodes =
          listOf(
            CaptureNode(NodeId("0/0"), null, rootBounds, origin = NodeOrigin.HOST),
            CaptureNode(NodeId("0/0/c/0"), NodeId("0/0"), rootBounds, origin = NodeOrigin.COMPOSE),
          ),
        gate =
          GateFacts(listOf(GateRoot(rootBounds, "sheet", 1, emptyList(), nodeId = NodeId("0/0")))),
      )

    val report = Diff.diff(legacy, migrated)

    assertThat(report.developerVerdict).isEqualTo(Verdict.MATCHED)
  }

  private fun capture(
    aspects: List<Aspect>,
    nodes: List<CaptureNode>,
    gate: GateFacts?,
  ): CaptureResult {
    val state = ScreenState(aspects, nodes, gate = gate)
    return CaptureResult(
      density = 2f,
      conditions =
        CaptureConditions(
          screenWidthDp = 360,
          screenHeightDp = 640,
          fontScale = 1f,
          layoutDirection = CaptureConditions.LayoutDirection.LTR,
          night = false,
        ),
      state = state,
      probed = ProbedState(state, emptyList(), unverified = null, restored = true),
    )
  }

  private companion object {
    val OPAQUE_WHITE = ImageFingerprint("ffff".repeat(36))
    val OPAQUE_DARK = ImageFingerprint("f110".repeat(36))
  }
}
