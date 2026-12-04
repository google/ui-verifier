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
import com.google.uiverification.aspect.DrawableAspect
import com.google.uiverification.aspect.ImageAspect
import com.google.uiverification.aspect.ImageFingerprint
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.diff.Verdict.MATCHED
import com.google.uiverification.diff.Verdict.UNMATCHED
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class ImageDiffTest {

  @Test
  fun sameImage_matchesOnEveryDimension() {
    val finding = ImageDiff.compare(image(), image(), TOLERANCES)

    assertThat(finding.verdict).isEqualTo(MATCHED)
    assertThat(finding.checks.map { it.dimension })
      .containsExactly("fingerprint", "left", "top", "right", "bottom", "opacity")
      .inOrder()
  }

  @Test
  fun fingerprintsOneLevelApart_match() {
    // One cell's red channel one level lower: an average on a level boundary.
    val rounded = image(fingerprint = "fe00" + "ff00".repeat(35))

    assertThat(ImageDiff.compare(image(), rounded, TOLERANCES).verdict).isEqualTo(MATCHED)
    assertThat(ImageDiff.similar(image(), rounded)).isTrue()
  }

  @Test
  fun everyCellOneLevelApart_stillMatches() {
    // The largest difference decides, not the total: equivalent images differed by a total of 20.
    val rounded = image(fingerprint = "ee00".repeat(36))

    assertThat(ImageDiff.compare(image(), rounded, TOLERANCES).verdict).isEqualTo(MATCHED)
  }

  @Test
  fun fingerprintsTwoLevelsApartInOneCell_differ() {
    val other = image(fingerprint = "fd00" + "ff00".repeat(35))

    val finding = ImageDiff.compare(image(), other, TOLERANCES)

    assertThat(unmatched(finding)).containsExactly("fingerprint")
    assertThat(ImageDiff.similar(image(), other)).isFalse()
  }

  @Test
  fun fingerprintCheck_showsBothFingerprints() {
    val other = image(fingerprint = "0f00".repeat(36))

    val check = ImageDiff.compare(image(), other, TOLERANCES).checks.first()

    assertThat(check.legacy).isEqualTo("ff00".repeat(36))
    assertThat(check.migrated).isEqualTo("0f00".repeat(36))
  }

  @Test
  fun edgesWithinThePositionTolerance_match() {
    val moved = image(bounds = PxRect(12f, 18f, 60f, 66f))

    assertThat(ImageDiff.compare(image(), moved, TOLERANCES).verdict).isEqualTo(MATCHED)
  }

  @Test
  fun edgesBeyondThePositionTolerance_differ() {
    val moved = image(bounds = PxRect(13f, 20f, 61f, 68f))

    assertThat(unmatched(ImageDiff.compare(image(), moved, TOLERANCES)))
      .containsExactly("left", "right")
  }

  /** A 24 dp icon drawn at 20 dp, at xhdpi: the fingerprint is the same, the edges are not. */
  @Test
  fun smallerImage_differsOnItsEdges() {
    val smaller = image(bounds = PxRect(14f, 24f, 54f, 64f))

    assertThat(unmatched(ImageDiff.compare(image(), smaller, TOLERANCES)))
      .containsExactly("left", "top", "right", "bottom")
  }

  @Test
  fun positionToleranceComesFromTheConfig() {
    val moved = image(bounds = PxRect(13f, 20f, 61f, 68f))

    val finding =
      ImageDiff.compare(image(), moved, DiffConfig(positionTolerance = Tolerance(px = 3f)).at(1f))

    assertThat(finding.verdict).isEqualTo(MATCHED)
  }

  /** docs/diff.md, "Report-only values": report-only values never reach a decision. */
  @Test
  fun provenance_doesNotChangeTheChecks() {
    val other = image(fingerprint = "0f00".repeat(36), bounds = PxRect(20f, 20f, 68f, 68f))

    val plain = ImageDiff.compare(image(), other, TOLERANCES)
    val renamed =
      ImageDiff.compare(image().copy(provenance = "a"), other.copy(provenance = "b"), TOLERANCES)

    assertThat(renamed.checks).containsExactlyElementsIn(plain.checks).inOrder()
  }

  /** docs/diff.md, "Images": the source is for the report only. */
  @Test
  fun source_doesNotChangeTheChecks() {
    val other = image(fingerprint = "0f00".repeat(36), bounds = PxRect(20f, 20f, 68f, 68f))

    val plain = ImageDiff.compare(image(), other, TOLERANCES)
    val named =
      ImageDiff.compare(
        image().copy(source = "matches @drawable/ic_star"),
        other.copy(source = "url:https://a/b.png"),
        TOLERANCES,
      )

    assertThat(named.checks).containsExactlyElementsIn(plain.checks).inOrder()
    assertThat(ImageDiff.similar(image().copy(source = "a"), image().copy(source = "b"))).isTrue()
  }

  /**
   * `ic_menu_vertical_24` (three dots, 6 x 34 px at xhdpi) in an `ImageView` and in a Compose
   * `Icon(painterResource(...))`. Compose covers the dots' edges a little less; the cells are 1 px
   * wide, so the alpha of a cell moves by up to two levels.
   */
  @Test
  fun smallVectorDrawnByTheOtherToolkit_matches() {
    val bounds = PxRect(673f, 704f, 679f, 738f)
    val legacy = image(fingerprint = MENU_VERTICAL_VIEW, bounds = bounds)
    val migrated = image(fingerprint = MENU_VERTICAL_COMPOSE, bounds = bounds)

    assertThat(ImageDiff.similar(legacy, migrated)).isTrue()
    assertThat(ImageDiff.compare(legacy, migrated, TOLERANCES).verdict).isEqualTo(MATCHED)
  }

  /** Two clip-path vector icons of a 40 px row, one ink box a pixel wider in Compose. */
  @Test
  fun clipPathVectorsDrawnByTheOtherToolkit_match() {
    assertThat(
        ImageDiff.similar(
          image(SPEECH_BUBBLES_VIEW, PxRect(36f, 1198f, 76f, 1237f)),
          image(SPEECH_BUBBLES_COMPOSE, PxRect(36f, 1198f, 76f, 1238f)),
        )
      )
      .isTrue()
    assertThat(
        ImageDiff.similar(
          image(REVISION_HISTORY_VIEW, PxRect(37f, 1302f, 74f, 1338f)),
          image(REVISION_HISTORY_COMPOSE, PxRect(36f, 1302f, 74f, 1338f)),
        )
      )
      .isTrue()
  }

  /** The same change of coverage on a large image is a change of shape, not anti-aliasing. */
  @Test
  fun coverageDifferenceOnALargeImage_differs() {
    val bounds = PxRect(0f, 0f, 120f, 120f)

    assertThat(
        ImageDiff.similar(image(MENU_VERTICAL_VIEW, bounds), image(MENU_VERTICAL_COMPOSE, bounds))
      )
      .isFalse()
  }

  /** Another tint keeps the alpha: on a small image too, two levels of red are a finding. */
  @Test
  fun otherTintOnASmallImage_differs() {
    val bounds = PxRect(0f, 0f, 24f, 24f)
    val red = image("ff00".repeat(36), bounds)
    val darker = image("fd00".repeat(36), bounds)

    assertThat(ImageDiff.similar(red, darker)).isFalse()
    assertThat(unmatched(ImageDiff.compare(red, darker, TOLERANCES))).containsExactly("fingerprint")
  }

  /**
   * A folder indicator of 22 x 13 px turned by 180 degrees against itself unturned: one toolkit,
   * two states that the user tells apart.
   */
  @Test
  fun turnedSmallIcon_differs() {
    val bounds = PxRect(0f, 0f, 22f, 13f)

    assertThat(ImageDiff.similar(image(INDICATOR_A, bounds), image(INDICATOR_B, bounds))).isFalse()
  }

  /** Four levels of alpha in one cell are more than anti-aliasing, however small the image. */
  @Test
  fun fourLevelsOfAlphaOnATinyImage_differ() {
    val bounds = PxRect(0f, 0f, 6f, 6f)
    val solid = image("f000".repeat(36), bounds)
    val dent = image("b000" + "f000".repeat(35), bounds)

    assertThat(ImageDiff.similar(solid, dent)).isFalse()
  }

  /** The opacity of the node that draws an image is style, compared as a text's. */
  @Test
  fun sameOpacity_matchesOnStyle() {
    val finding =
      ImageDiff.compare(image().copy(opacity = 0.38f), image().copy(opacity = 0.38f), TOLERANCES)

    assertThat(finding.verdict).isEqualTo(MATCHED)
    val check = finding.checks.single { it.dimension == ImageDiff.OPACITY }
    assertThat(check.category).isEqualTo(Category.STYLE)
  }

  @Test
  fun otherOpacity_differsOnlyOnOpacity() {
    val finding = ImageDiff.compare(image().copy(opacity = 0.38f), image(), TOLERANCES)

    assertThat(unmatched(finding)).containsExactly(ImageDiff.OPACITY)
    val check = finding.checks.single { it.dimension == ImageDiff.OPACITY }
    assertThat(check.legacy).isEqualTo("0.38")
    assertThat(check.migrated).isEqualTo("1.0")
  }

  /** Opacities that round to the same of the 256 levels of alpha draw the same pixels. */
  @Test
  fun opacitiesOfTheSameAlphaLevel_match() {
    // 0.38 * 255 = 96.9 and 0.3815 * 255 = 97.3: both level 97. 0.3825 * 255 = 97.5: level 98.
    val legacy = image().copy(opacity = 0.38f)

    assertThat(ImageDiff.compare(legacy, image().copy(opacity = 0.3815f), TOLERANCES).verdict)
      .isEqualTo(MATCHED)
    assertThat(unmatched(ImageDiff.compare(legacy, image().copy(opacity = 0.3825f), TOLERANCES)))
      .containsExactly(ImageDiff.OPACITY)
  }

  /** An opacity that capture cannot read is left out on either side, not unverified. */
  @Test
  fun unreadableOpacity_isNotCompared() {
    val unknown = image().copy(opacity = null)

    for ((legacy, migrated) in
      listOf(unknown to image(), image().copy(opacity = 0.5f) to unknown)) {
      val finding = ImageDiff.compare(legacy, migrated, TOLERANCES)

      assertThat(finding.verdict).isEqualTo(MATCHED)
      assertThat(finding.checks.map { it.dimension }).doesNotContain(ImageDiff.OPACITY)
    }
  }

  /** A drawable has no opacity, so an image paired with a drawable has no opacity check. */
  @Test
  fun imagePairedWithADrawable_hasNoOpacityCheck() {
    val faded = image().copy(opacity = 0.5f)
    val drawable = DrawableAspect(faded.nodeId, faded.bounds, "test", faded.fingerprint)

    val finding = ImageDiff.compare(faded, drawable, TOLERANCES)

    assertThat(finding.verdict).isEqualTo(MATCHED)
    assertThat(finding.checks.map { it.dimension }).doesNotContain(ImageDiff.OPACITY)
  }

  @Test
  fun coverageLevels_shrinkWithTheSizeOfTheImage() {
    fun levels(side: Float) =
      ImageDiff.coverageLevels(PxRect(0f, 0f, side, side), PxRect(0f, 0f, side, side))

    assertThat(levels(6f)).isEqualTo(3)
    assertThat(levels(40f)).isEqualTo(3)
    assertThat(levels(48f)).isEqualTo(3)
    assertThat(levels(64f)).isEqualTo(2)
    assertThat(levels(95f)).isEqualTo(2)
    assertThat(levels(96f)).isEqualTo(2)
    assertThat(levels(97f)).isEqualTo(1)
    assertThat(levels(400f)).isEqualTo(1)
    // The smaller side of the smaller box decides.
    assertThat(ImageDiff.coverageLevels(PxRect(0f, 0f, 400f, 6f), PxRect(0f, 0f, 400f, 400f)))
      .isEqualTo(3)
  }

  private fun unmatched(finding: Finding): List<String> =
    finding.checks.filter { it.verdict == UNMATCHED }.map { it.dimension }

  private fun image(
    fingerprint: String = "ff00".repeat(36),
    bounds: PxRect = PxRect(10f, 20f, 58f, 68f),
  ) = ImageAspect(NodeId("i"), bounds, "test", ImageFingerprint(fingerprint))

  private companion object {
    /** The default tolerances at a density of 1, where 1 dp is 1 px. */
    val TOLERANCES = DiffConfig().at(1f)

    // Fingerprints captured from real View and Compose vector drawables.
    const val MENU_VERTICAL_VIEW =
      "8000b111d111d111b1117000000000000000000000000000400060006000700060003000" +
        "4000600060007000600030000000000000000000000000008000c111d111d111b1117000"
    const val MENU_VERTICAL_COMPOSE =
      "6000b111d111d111b1116000000000000000000000000000300050006000600050003000" +
        "3000500060006000500030000000000000000000000000006000b111c111c111b1116000"
    const val SPEECH_BUBBLES_VIEW =
      "e111f222f222f222b1110000f222f222f222f222c1119111f222f222f222f222c111e111" +
        "f222b111b111b1118111e1117001a111e111e111e111f222000000000000000000008111"
    const val SPEECH_BUBBLES_COMPOSE =
      "e111f222f222f222b1110000f222f222f222f222c111a111f222f222f222f222c111e111" +
        "f122b111b111b1118111f11250008111c111c111d111f122000000000000000000007001"
    const val REVISION_HISTORY_VIEW =
      "00007001a111a1115000c1116000600000003000e1115000a11100003000e1115000a111" +
        "a1116000600050000000a111b111c1110000000040008111000000003000a11191110000"
    const val REVISION_HISTORY_COMPOSE =
      "00006000b111a1115000b1114000811100003000e1116000911100002000e11150009111" +
        "91116000500060000000a1118111e1110000000030008111000000001000a11191110000"
    const val INDICATOR_A =
      "00000000322232220000000000000000c776c77700000000000074439555a66574430000" +
        "1111c77710002111d7771111955563330000000074449555b6760000000000000000c776"
    const val INDICATOR_B =
      "00000000744463330000000000001000d777e888000000000000855553339555744400002" +
        "111c77600001000e8881000a66542220000000074449555b6660000000000000000e888"
  }
}
