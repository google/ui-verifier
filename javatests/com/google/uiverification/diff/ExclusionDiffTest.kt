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
import com.google.uiverification.aspect.AffordanceAspect
import com.google.uiverification.aspect.Argb
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.CaptureConditions
import com.google.uiverification.aspect.CaptureNode
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.ExcludedRegionAspect
import com.google.uiverification.aspect.ExcludedRegionAspect.DeclaredBy
import com.google.uiverification.aspect.ImageAspect
import com.google.uiverification.aspect.ImageFingerprint
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.ProbedField
import com.google.uiverification.aspect.ProbedState
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.ScreenState
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TextStyle
import com.google.uiverification.marker.Skip
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/**
 * Checks how the diff applies declared exclusions: pairing by overlap, the intersection of the
 * categories, the category of each check, and the one-sided declarations it does not honor.
 *
 * Each screen has a region node `r` with a text `in` under it and a text `out` outside it.
 */
@RunWith(JUnit4::class)
class ExclusionDiffTest {

  @Test
  fun styleSkippedIgnoresAColorInsideAndCatchesTextAndOutside() {
    val legacy = screen(Skip.STYLE)
    val colorInside = screen(Skip.STYLE, inColor = BLUE)
    val textInside = screen(Skip.STYLE, inText = "OTHER")
    val colorOutside = screen(Skip.STYLE, outColor = BLUE)

    assertThat(Diff.diff(legacy, colorInside).verdict).isEqualTo(Verdict.MATCHED)
    // The two texts pair by position, and their characters differ.
    assertThat(dimensions(Diff.diff(legacy, textInside))).containsExactly("text")
    assertThat(dimensions(Diff.diff(legacy, colorOutside))).containsExactly("color")
  }

  @Test
  fun geometrySkippedIgnoresAMoveInsideAndCatchesStyle() {
    val legacy = screen(Skip.GEOMETRY)
    val movedInside = screen(Skip.GEOMETRY, inShift = 40f)
    val colorInside = screen(Skip.GEOMETRY, inColor = BLUE)
    val movedOutside = screen(Skip.GEOMETRY, outShift = 40f)

    assertThat(Diff.diff(legacy, movedInside).verdict).isEqualTo(Verdict.MATCHED)
    assertThat(dimensions(Diff.diff(legacy, colorInside))).containsExactly("color")
    assertThat(dimensions(Diff.diff(legacy, movedOutside))).contains("first baseline")
  }

  @Test
  fun contentSkippedIgnoresMissingAndUnexpectedInsideAndCatchesStyle() {
    val legacy = screen(Skip.CONTENT)
    val textInside = screen(Skip.CONTENT, inText = "OTHER")
    val goneInside = screen(Skip.CONTENT, inText = null)
    val colorInside = screen(Skip.CONTENT, inColor = BLUE)
    val textOutside = screen(Skip.CONTENT, outText = "OTHER")

    assertThat(Diff.diff(legacy, textInside).verdict).isEqualTo(Verdict.MATCHED)
    assertThat(Diff.diff(legacy, goneInside).verdict).isEqualTo(Verdict.MATCHED)
    assertThat(dimensions(Diff.diff(legacy, colorInside))).containsExactly("color")
    assertThat(dimensions(Diff.diff(legacy, textOutside))).containsExactly("text")
  }

  @Test
  fun onlyTheCategoriesBothScreensDeclareAreSkipped() {
    val legacy = screen(Skip.STYLE or Skip.GEOMETRY)
    val migrated = screen(Skip.STYLE or Skip.CONTENT, inColor = BLUE, inShift = 40f)

    val report = Diff.diff(legacy, migrated)

    assertThat(report.exclusions.single().skipped).isEqualTo(Skip.STYLE)
    assertThat(dimensions(report)).contains("first baseline")
    assertThat(dimensions(report)).doesNotContain("color")
  }

  @Test
  fun regionDeclaredOnOneScreenIsNotHonored() {
    val legacy = screen(null)
    val migrated = screen(Skip.ALL, inColor = BLUE)

    val report = Diff.diff(legacy, migrated)

    assertThat(dimensions(report)).containsExactly("color", ExclusionDiff.UNPAIRED_EXCLUSION)
    val pair = report.exclusions.single()
    assertThat(pair.legacy).isNull()
    assertThat(pair.honored).isFalse()
    // Even when the content inside matches, a candidate-only skip is UNMATCHED.
    val identicalInside = Diff.diff(legacy, screen(Skip.STYLE))
    assertThat(identicalInside.developerVerdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(dimensions(identicalInside)).containsExactly(ExclusionDiff.UNPAIRED_EXCLUSION)
  }

  @Test
  fun regionDeclaredOnLegacyScreenOnlyIsNotHonored() {
    val legacy = screen(Skip.ALL)
    val migrated = screen(null, inColor = BLUE)

    val report = Diff.diff(legacy, migrated)

    assertThat(dimensions(report)).containsExactly("color", ExclusionDiff.UNPAIRED_EXCLUSION)
    val pair = report.exclusions.single()
    assertThat(pair.migrated).isNull()
    assertThat(pair.skipped).isEqualTo(Skip.NONE)
    assertThat(pair.honored).isFalse()
    assertThat(ReportText.summary(report).lines()[0])
      .isEqualTo(
        "warning: exclusion not honored (declared on one screen only): " +
          "legacy marker [0.0, 100.0, 400.0, 200.0], skip ALL"
      )
    // Symmetric: a baseline-only skip with identical content is UNMATCHED as well.
    val identicalInside = Diff.diff(screen(Skip.STYLE), screen(null))
    assertThat(identicalInside.developerVerdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(dimensions(identicalInside)).containsExactly(ExclusionDiff.UNPAIRED_EXCLUSION)
  }

  @Test
  fun regionsWithDisjointCategoriesAreNotHonored() {
    val legacy = screen(Skip.STYLE)
    val migrated = screen(Skip.CONTENT, inColor = BLUE)

    val report = Diff.diff(legacy, migrated)

    assertThat(dimensions(report)).containsExactly("color", ExclusionDiff.UNPAIRED_EXCLUSION)
    val pair = report.exclusions.single()
    assertThat(pair.skipped).isEqualTo(Skip.NONE)
    assertThat(pair.honored).isFalse()
    assertThat(ReportText.summary(report).lines()[0])
      .isEqualTo(
        "warning: exclusion not honored (no category in common): " +
          "legacy marker [0.0, 100.0, 400.0, 200.0], skip STYLE / " +
          "migrated marker [0.0, 100.0, 400.0, 200.0], skip CONTENT"
      )
  }

  @Test
  fun oneSidedPairCannotSkipCategories() {
    val region =
      ExcludedRegionAspect(
        REGION,
        PxRect(0f, 100f, 400f, 200f),
        "region",
        DeclaredBy.MARKER,
        null,
        Skip.STYLE,
      )

    assertThat(runCatching { ExclusionPair(region, null, Skip.STYLE) }.isFailure).isTrue()
    assertThat(runCatching { ExclusionPair(null, region, Skip.STYLE) }.isFailure).isTrue()
  }

  @Test
  fun regionsThatDoNotOverlapDoNotPair() {
    val legacy = screen(Skip.STYLE)
    val migrated = screen(Skip.STYLE, regionShift = 1000f, inColor = BLUE)

    val report = Diff.diff(legacy, migrated)

    assertThat(report.exclusions).hasSize(2)
    assertThat(report.exclusions.none { it.honored }).isTrue()
    assertThat(dimensions(report)).contains("color")
  }

  @Test
  fun allSkippedOnBothScreensMatchesWithNothingCapturedInside() {
    val legacy = screen(Skip.ALL, inText = null)
    val migrated = screen(Skip.ALL, inText = null, regionShift = 8f)

    val report = Diff.diff(legacy, migrated)

    assertThat(report.verdict).isEqualTo(Verdict.MATCHED)
    assertThat(report.exclusions.single().skipped).isEqualTo(Skip.ALL)
  }

  /** A candidate cannot hide content with a marker: the legacy content becomes missing. */
  @Test
  fun allSkippedOnTheMigratedScreenOnlyLeavesTheLegacyContentMissing() {
    val legacy = screen(null)
    val migrated = screen(Skip.ALL, inText = null)

    val report = Diff.diff(legacy, migrated)

    assertThat(report.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(dimensions(report))
      .containsExactly(Finding.MISSING, ExclusionDiff.UNPAIRED_EXCLUSION)
  }

  @Test
  fun imageAndToggleChecksHaveCategories() {
    val image = ImageFingerprint("f".repeat(144))
    val other = ImageFingerprint("0".repeat(144))
    val legacy = screen(Skip.CONTENT, extraInside = listOf(imageAt(image), toggle(true)))
    val migrated = screen(Skip.CONTENT, extraInside = listOf(imageAt(other), toggle(false)))

    assertThat(Diff.diff(legacy, migrated).verdict).isEqualTo(Verdict.MATCHED)
    val unskipped =
      Diff.diff(
        screen(null, extraInside = listOf(imageAt(image), toggle(true))),
        screen(null, extraInside = listOf(imageAt(other), toggle(false))),
      )
    assertThat(dimensions(unskipped))
      .containsAtLeast(ImageDiff.FINGERPRINT, ToggleDiff.TOGGLE_STATE)
  }

  @Test
  fun everyCheckOfTheDiffHasExactlyOneCategory() {
    val checks =
      listOf(
        Check("text", Verdict.MATCHED, "a", "a"),
        Check("line count", Verdict.MATCHED, "1", "1"),
        Check("left", Verdict.MATCHED, "0", "0"),
        Check("right", Verdict.MATCHED, "0", "0"),
        Check("line top", Verdict.MATCHED, "0", "0"),
        Check("first baseline", Verdict.MATCHED, "0", "0"),
        Check("last baseline", Verdict.MATCHED, "0", "0"),
        Check("top", Verdict.MATCHED, "0", "0"),
        Check("bottom", Verdict.MATCHED, "0", "0"),
        Check("color", Verdict.MATCHED, "0", "0"),
        Check("font size", Verdict.MATCHED, "0", "0"),
        Check("font weight", Verdict.MATCHED, "0", "0"),
        Check("italic", Verdict.MATCHED, "0", "0"),
        Check(TextDiff.STYLE_NOT_COMPARED, Verdict.UNOBSERVABLE, null, null),
        Check("text not compared", Verdict.UNVERIFIED, null, null),
        Check("no horizontal position compared", Verdict.UNVERIFIED, null, null),
        Check("no vertical position compared", Verdict.UNVERIFIED, null, null),
        Check(ImageDiff.FINGERPRINT, Verdict.MATCHED, "0", "0"),
        Check(ToggleDiff.TOGGLE_STATE, Verdict.MATCHED, "true", "true"),
        Check(CollectionCheck.LIST, Verdict.UNMATCHED, "a", "b"),
        Check(Finding.MISSING, Verdict.UNMATCHED, null, null),
        Check(Finding.UNEXPECTED, Verdict.UNMATCHED, null, null),
        Check("the migrated screen could not observe this area", Verdict.UNVERIFIED, null, null),
      )
    for (check in checks) {
      val category = ExclusionDiff.category(check)
      assertWithMessage(check.dimension)
        .that(category in listOf(Skip.STYLE, Skip.GEOMETRY, Skip.CONTENT))
        .isTrue()
    }
    for (edge in ExclusionDiff.FRAME_EDGES) {
      assertThat(ExclusionDiff.category(Check(edge, Verdict.MATCHED, "1.0", "1.0")))
        .isEqualTo(Skip.FRAME)
    }
    // The checks of mixed-style texts, unexposed toggles and unobservable images.
    val categories =
      mapOf(
        Check(TextDiff.STYLE_RUNS, Verdict.UNMATCHED, "0-1", "0-2", Category.STYLE) to Skip.STYLE,
        Check(TextDiff.RUN_COLOR, Verdict.MATCHED, "0", "0", Category.STYLE) to Skip.STYLE,
        Check(TextDiff.RUN_FONT_SIZE, Verdict.MATCHED, "0", "0", Category.STYLE) to Skip.STYLE,
        Check(TextDiff.RUN_FONT_WEIGHT, Verdict.MATCHED, "0", "0", Category.STYLE) to Skip.STYLE,
        Check(TextDiff.RUN_ITALIC, Verdict.MATCHED, "0", "0", Category.STYLE) to Skip.STYLE,
        Check(ToggleDiff.STATE_NOT_EXPOSED, Verdict.UNMATCHED, "true", null) to Skip.CONTENT,
        Check(Diff.IMAGE_DRAWN, Verdict.MATCHED, null, null) to Skip.CONTENT,
        Check("not drawn by pixels", Verdict.UNOBSERVABLE, null, null, Category.STYLE) to Skip.STYLE,
      )
    for ((check, category) in categories) {
      assertWithMessage(check.dimension).that(ExclusionDiff.category(check)).isEqualTo(category)
    }
    // A named check with values that the table does not know is a programming error.
    assertThat(
        runCatching { ExclusionDiff.category(Check("shade", Verdict.MATCHED, "a", "b")) }.isFailure
      )
      .isTrue()
  }

  @Test
  fun frameNotSkippedCatchesAMovedOrResizedRegion() {
    val legacy = screen(Skip.STYLE)
    val moved = Diff.diff(legacy, screen(Skip.STYLE, regionShift = 8f))
    val resized = Diff.diff(legacy, screen(Skip.STYLE, regionRight = 360f))
    val within = Diff.diff(legacy, screen(Skip.STYLE, regionShift = 1f))

    assertThat(dimensions(moved)).containsExactly("region top", "region bottom")
    assertThat(dimensions(resized)).containsExactly("region right")
    assertThat(within.verdict).isEqualTo(Verdict.MATCHED)
    // The frame is one finding of the two regions.
    val frame = moved.findings.single { it.verdict == Verdict.UNMATCHED }
    assertThat(frame.legacy).isInstanceOf(ExcludedRegionAspect::class.java)
    assertThat(frame.migrated).isInstanceOf(ExcludedRegionAspect::class.java)
  }

  @Test
  fun geometrySkippedStillComparesTheFrame() {
    val report = Diff.diff(screen(Skip.GEOMETRY), screen(Skip.GEOMETRY, regionShift = 8f))

    assertThat(dimensions(report)).containsExactly("region top", "region bottom")
  }

  @Test
  fun frameSkippedOnBothScreensIgnoresAMovedRegion() {
    val skip = Skip.STYLE or Skip.FRAME
    val report = Diff.diff(screen(skip), screen(skip, regionShift = 8f, regionRight = 360f))

    assertThat(report.verdict).isEqualTo(Verdict.MATCHED)
    assertThat(report.exclusions.single().skipped).isEqualTo(skip)
  }

  @Test
  fun frameSkippedOnOneScreenOnlyIsCompared() {
    val report = Diff.diff(screen(Skip.STYLE or Skip.FRAME), screen(Skip.STYLE, regionShift = 8f))

    assertThat(report.exclusions.single().skipped).isEqualTo(Skip.STYLE)
    assertThat(dimensions(report)).containsExactly("region top", "region bottom")
  }

  @Test
  fun strictCapturesIgnoreEveryRegionAndListEachAsAViolation() {
    val legacy = strict(screen(Skip.STYLE))
    val migrated = strict(screen(Skip.STYLE, inColor = BLUE, regionShift = 8f))

    val report = Diff.diff(legacy, migrated)

    // The color inside is caught, and the moved region makes no frame finding.
    assertThat(dimensions(report)).containsExactly("color")
    assertThat(report.exclusions.map { it.ignored }).containsExactly(true, true)
    assertThat(report.exclusions.none { it.honored }).isTrue()
    val lines = ReportText.summary(report).lines()
    assertThat(lines[0])
      .isEqualTo(
        "violation: exclusion ignored in strict mode: legacy marker [0.0, 100.0, 400.0, 200.0], " +
          "skip STYLE"
      )
    assertThat(lines[1]).startsWith("violation: exclusion ignored in strict mode: migrated marker")
  }

  @Test
  fun strictCapturesMatchWhenTheContentMatches() {
    val report = Diff.diff(strict(screen(Skip.ALL)), strict(screen(Skip.ALL)), strict = true)

    assertThat(report.verdict).isEqualTo(Verdict.MATCHED)
    assertThat(report.exclusions.map { it.ignored }).containsExactly(true, true)
  }

  @Test
  fun strictDiffNeedsStrictCaptures() {
    for ((legacy, migrated) in
      listOf(
        screen(Skip.STYLE) to screen(Skip.STYLE),
        strict(screen(Skip.STYLE)) to screen(Skip.STYLE),
      )) {
      val report = Diff.diff(legacy, migrated, strict = true)

      assertThat(report.verdict).isEqualTo(Verdict.UNVERIFIED)
      assertThat(report.findings).isEmpty()
      assertThat(report.exclusions).isEmpty()
      assertThat(report.screenChecks.single { it.verdict != Verdict.MATCHED }.dimension)
        .isEqualTo(Diff.STRICT_MODE)
    }
    assertThat(ReportText.summary(Diff.diff(screen(null), screen(null), strict = true)))
      .contains(
        "UNVERIFIED screen: strict mode false -> false (the diff runs in strict mode and needs " +
          "captures taken in strict mode; nothing was compared)"
      )
  }

  @Test
  fun probedStateHasItsOwnExclusions() {
    val legacy = withProbe(screen(Skip.STYLE))
    val migrated = withProbe(screen(Skip.STYLE, inColor = BLUE))

    val report = Diff.diff(legacy, migrated)

    assertThat(report.verdict).isEqualTo(Verdict.MATCHED)
    assertThat(report.probedExclusions.single().honored).isTrue()
  }

  @Test
  fun reportListsEveryRegionAboveTheFindings() {
    val report = Diff.diff(screen(Skip.STYLE), screen(Skip.STYLE, outColor = BLUE))

    val lines = ReportText.summary(report).lines()

    assertThat(lines[0])
      .isEqualTo(
        "excluded (STYLE): legacy marker [0.0, 100.0, 400.0, 200.0] / " +
          "migrated marker [0.0, 100.0, 400.0, 200.0]"
      )
    // The color difference is style: the verdict line follows, and the finding is at the end.
    assertThat(lines[1]).startsWith("MATCHED")
    assertThat(lines[1]).endsWith("style: UNMATCHED")
    assertThat(lines[2]).startsWith("style details (1 findings")
    assertThat(lines[3]).startsWith("UNMATCHED")
    val oneSided = ReportText.summary(Diff.diff(screen(null), screen(Skip.ALL)))
    assertThat(oneSided.lines()[0])
      .isEqualTo(
        "warning: exclusion not honored (declared on one screen only): " +
          "migrated marker [0.0, 100.0, 400.0, 200.0], skip ALL"
      )
  }

  private fun dimensions(report: DiffReport): List<String> {
    val dimensions = ArrayList<String>()
    for (finding in report.findings) {
      for (check in finding.checks) {
        if (check.verdict != Verdict.MATCHED) dimensions += check.dimension
      }
    }
    return dimensions
  }

  private fun strict(result: CaptureResult): CaptureResult =
    result.copy(conditions = result.conditions.copy(strict = true))

  private fun withProbe(result: CaptureResult): CaptureResult =
    result.copy(
      probed = ProbedState(result.state, listOf(ProbedField(NodeId("f"), "1", true)), null, true)
    )

  /**
   * A screen with a region node `r` at (0, 100)-(400, 200) declaring [skip] (none when `null`), a
   * text `in` under it, and a text `out` above it.
   */
  private fun screen(
    skip: Skip?,
    inText: String? = "INSIDE",
    inColor: Argb = RED,
    inShift: Float = 0f,
    outText: String = "OUTSIDE",
    outColor: Argb = RED,
    outShift: Float = 0f,
    regionShift: Float = 0f,
    regionRight: Float = 400f,
    extraInside: List<Aspect> = emptyList(),
  ): CaptureResult {
    val regionBounds = PxRect(0f, 100f + regionShift, regionRight, 200f + regionShift)
    val nodes =
      listOf(
        CaptureNode(ROOT, null, PxRect(0f, 0f, 400f, 800f)),
        CaptureNode(OUT, ROOT, PxRect(0f, 0f, 400f, 50f)),
        CaptureNode(REGION, ROOT, regionBounds),
        CaptureNode(IN, REGION, regionBounds),
      )
    val aspects = ArrayList<Aspect>()
    aspects += text(OUT, outText, 10f + outShift, outColor)
    if (inText != null) aspects += text(IN, inText, 120f + inShift, inColor)
    aspects += extraInside
    if (skip != null) {
      aspects += ExcludedRegionAspect(REGION, regionBounds, "region", DeclaredBy.MARKER, null, skip)
    }
    val state = ScreenState(aspects, nodes)
    // A probe without fields, so that state B is compared and the screens can match.
    return CaptureResult(2f, CONDITIONS, state, ProbedState(state, emptyList(), null, true))
  }

  private fun text(node: NodeId, text: String, top: Float, color: Argb) =
    TextAspect(
      node,
      PxRect(10f, top, 210f, top + 30f),
      "text ${node.value}",
      text = text,
      lineCount = 1,
      firstBaseline = top + 24f,
      lastBaseline = top + 24f,
      style = TextStyle(color = color, fontSize = 32f, fontWeight = 400, italic = false),
    )

  private fun imageAt(fingerprint: ImageFingerprint) =
    ImageAspect(IN, PxRect(300f, 120f, 348f, 168f), "image", fingerprint)

  private fun toggle(checked: Boolean) =
    AffordanceAspect(
      IN,
      PxRect(350f, 120f, 398f, 168f),
      "toggle",
      setOf(AffordanceAspect.Action.CLICK),
      enabled = true,
      checked = checked,
    )

  private companion object {
    val ROOT = NodeId("0")
    val OUT = NodeId("0/0")
    val REGION = NodeId("0/1")
    val IN = NodeId("0/1/0")
    val RED = Argb(0xFFFF0000.toInt())
    val BLUE = Argb(0xFF0000FF.toInt())
    val CONDITIONS =
      CaptureConditions(400, 800, 1f, CaptureConditions.LayoutDirection.LTR, night = false)
  }
}
