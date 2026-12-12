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
import com.google.uiverification.aspect.A11yNode
import com.google.uiverification.aspect.AccessibilitySnapshot
import com.google.uiverification.aspect.AffordanceAspect
import com.google.uiverification.aspect.Argb
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.CaptureConditions
import com.google.uiverification.aspect.CaptureNode
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.CaptureWindow
import com.google.uiverification.aspect.Comparison
import com.google.uiverification.aspect.ContentDescriptionAspect
import com.google.uiverification.aspect.DrawableAlternative
import com.google.uiverification.aspect.DrawableAspect
import com.google.uiverification.aspect.ExcludedRegionAspect
import com.google.uiverification.aspect.GateFacts
import com.google.uiverification.aspect.GateRoot
import com.google.uiverification.aspect.HintAspect
import com.google.uiverification.aspect.ImageAspect
import com.google.uiverification.aspect.ImageFingerprint
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.NodeOrigin
import com.google.uiverification.aspect.PerimeterFingerprint
import com.google.uiverification.aspect.ProbedField
import com.google.uiverification.aspect.ProbedState
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.ReportOnly
import com.google.uiverification.aspect.ScreenState
import com.google.uiverification.aspect.SemanticsAspect
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TextDimension
import com.google.uiverification.aspect.TextStyle
import com.google.uiverification.aspect.UnverifiedAspect
import com.google.uiverification.diff.Verdict.MATCHED
import com.google.uiverification.diff.Verdict.UNMATCHED
import com.google.uiverification.diff.Verdict.UNVERIFIED
import com.google.uiverification.marker.Skip
import com.google.uiverification.testing.TestCaptureConditions
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class DiffTest {

  @Test
  fun equalCaptures_match() {
    val screen = capture(text("Title", 0f), text("Body", 40f), hint("Search", 80f))

    val report = Diff.diff(screen, screen)

    assertThat(report.verdict).isEqualTo(MATCHED)
    assertThat(report.count(MATCHED)).isEqualTo(3)
  }

  @Test
  fun emptyCaptures_match() {
    assertThat(Diff.diff(capture(), capture()).verdict).isEqualTo(MATCHED)
  }

  @Test
  fun changedTextAtTheSamePlace_isOneDifference() {
    val report = Diff.diff(capture(text("Title", 0f)), capture(text("Tile", 0f)))

    assertThat(summary(report)).containsExactly("UNMATCHED text")
  }

  @Test
  fun movedText_isPairedAndUnmatchedOnItsPosition() {
    val report = Diff.diff(capture(text("Title", 0f)), capture(text("Title", 3f)))

    assertThat(summary(report)).containsExactly("UNMATCHED first baseline, last baseline")
  }

  @Test
  fun missingAndUnexpectedText_areUnmatched() {
    val report =
      Diff.diff(
        capture(text("Title", 0f), text("Gone", 100f)),
        capture(text("Title", 0f), text("New", 300f)),
      )

    assertThat(report.verdict).isEqualTo(UNMATCHED)
    assertThat(summary(report))
      .containsExactly("MATCHED ", "UNMATCHED missing", "UNMATCHED unexpected")
      .inOrder()
  }

  /**
   * Ellipsized texts that differ only in a space before the ellipsis pair by their characters
   * however far apart they are (rows scrolled by different amounts), in both directions; a text
   * that is not ellipsized keeps that space.
   */
  @Test
  fun ellipsizedTextsDifferingInASpaceBeforeTheEllipsis_arePaired() {
    val view = ellipsized(text("you have$ELLIPSIS", 0f))
    val compose = ellipsized(text("you have $ELLIPSIS", 100f))

    for ((legacy, migrated) in listOf(view to compose, compose to view)) {
      val report = Diff.diff(capture(legacy), capture(migrated))
      assertThat(summary(report)).containsExactly("UNMATCHED first baseline, last baseline")
    }
    val report =
      Diff.diff(capture(text("you have$ELLIPSIS", 0f)), capture(text("you have $ELLIPSIS", 100f)))
    assertThat(summary(report)).containsExactly("UNMATCHED missing", "UNMATCHED unexpected")
  }

  @Test
  fun hintAndText_arePairedInBothDirections() {
    assertThat(Diff.diff(capture(hint("Search", 0f)), capture(text("Search", 0f))).verdict)
      .isEqualTo(MATCHED)
    assertThat(Diff.diff(capture(text("Search", 0f)), capture(hint("Search", 0f))).verdict)
      .isEqualTo(MATCHED)
  }

  @Test
  fun hintAndTextWithDifferentContentElsewhere_areNotPaired() {
    val report = Diff.diff(capture(hint("Search", 0f)), capture(text("Find", 200f)))

    assertThat(summary(report)).containsExactly("UNMATCHED missing", "UNMATCHED unexpected")
  }

  @Test
  fun unobservedNode_makesTheOverlappingAspectOfTheOtherScreenUnverified() {
    val report =
      Diff.diff(capture(text("Title", 0f)), capture(unverified("text is not laid out", 0f)))

    assertThat(report.verdict).isEqualTo(UNVERIFIED)
    assertThat(summary(report))
      .containsExactly(
        "UNVERIFIED the migrated screen could not observe this area",
        "UNVERIFIED text is not laid out",
      )
      .inOrder()
  }

  @Test
  fun unobservedLegacyNode_makesAnUnexpectedMigratedAspectUnverified() {
    val report = Diff.diff(capture(unverified("not observed", 0f)), capture(text("Title", 0f)))

    assertThat(report.verdict).isEqualTo(UNVERIFIED)
    assertThat(report.count(UNVERIFIED)).isEqualTo(2)
  }

  @Test
  fun unobservedNodeElsewhere_doesNotHideAMissingAspect() {
    val report =
      Diff.diff(capture(text("Title", 0f)), capture(unverified("text is not laid out", 200f)))

    assertThat(report.verdict).isEqualTo(UNMATCHED)
    assertThat(summary(report))
      .containsExactly("UNMATCHED missing", "UNVERIFIED text is not laid out")
  }

  // Images.

  @Test
  fun sameImages_match() {
    val screen = capture(image(STAR, 0f), image(HEART, 100f), text("Title", 200f))

    val report = Diff.diff(screen, screen)

    assertThat(report.verdict).isEqualTo(MATCHED)
    assertThat(report.count(MATCHED)).isEqualTo(3)
  }

  @Test
  fun missingAndUnexpectedImages_areUnmatched() {
    val report = Diff.diff(capture(image(STAR, 0f)), capture(image(HEART, 200f)))

    assertThat(report.verdict).isEqualTo(UNMATCHED)
    assertThat(summary(report)).containsExactly("UNMATCHED missing", "UNMATCHED unexpected")
  }

  @Test
  fun otherImageAtTheSamePlace_isOneDifferenceOnTheFingerprint() {
    val report = Diff.diff(capture(image(STAR, 0f)), capture(image(HEART, 0f)))

    assertThat(summary(report)).containsExactly("UNMATCHED fingerprint")
  }

  @Test
  fun movedImage_isPairedByItsFingerprintAndDiffersOnItsEdges() {
    val report = Diff.diff(capture(image(STAR, 0f)), capture(image(STAR, 300f)))

    assertThat(summary(report)).containsExactly("UNMATCHED top, bottom")
  }

  @Test
  fun imagesAndTexts_areNotPairedWithEachOther() {
    val report = Diff.diff(capture(text("Title", 0f)), capture(image(STAR, 0f)))

    assertThat(summary(report)).containsExactly("UNMATCHED missing", "UNMATCHED unexpected")
  }

  @Test
  fun unobservedNode_makesAnOverlappingImageOfTheOtherScreenUnverified() {
    val legacy = Diff.diff(capture(image(STAR, 0f)), capture(unverified("not drawn", 0f)))
    val migrated = Diff.diff(capture(unverified("not drawn", 0f)), capture(image(STAR, 0f)))

    assertThat(summary(legacy))
      .containsExactly(
        "UNVERIFIED the migrated screen could not observe this area",
        "UNVERIFIED not drawn",
      )
    assertThat(summary(migrated))
      .containsExactly(
        "UNVERIFIED not drawn",
        "UNVERIFIED the legacy screen could not observe this area",
      )
  }

  /**
   * An image whose pixels the capture could not separate (a vector drawable resampled at mdpi): an
   * image drawn there on the other screen matches it, with the pixels listed as unobservable, and
   * nothing is unverified.
   */
  @Test
  fun imageWithUnobservablePixels_pairsWithTheImageOrDrawableThere() {
    val pixels =
      unverified("pixels", 0f).copy(bounds = PxRect(0f, 0f, 48f, 48f), unobservable = true)

    val withImage = Diff.diff(capture(pixels), capture(image(STAR, 0f)))
    val withDrawable = Diff.diff(capture(image(STAR, 0f)), capture(pixels))
    val drawnByDrawable = Diff.diff(capture(pixels), capture(drawable(STAR, 0f)))

    for (report in listOf(withImage, withDrawable, drawnByDrawable)) {
      assertThat(report.verdict).isEqualTo(MATCHED)
      val finding = report.findings.single()
      assertThat(finding.checks)
        .containsExactly(
          Check(Diff.IMAGE_DRAWN, MATCHED, null, null),
          Check("pixels", Verdict.UNOBSERVABLE, null, null, Category.STYLE),
        )
    }
    assertThat(withImage.findings.single().migrated).isEqualTo(image(STAR, 0f))
  }

  /**
   * An image whose pixels are unobservable does not pair with an unrelated image that merely grazes
   * its edge (sharing less than half of the smaller rectangle's area).
   */
  @Test
  fun imageWithUnobservablePixels_doesNotPairWithGrazingImage() {
    val pixels =
      unverified("pixels", 0f).copy(bounds = PxRect(0f, 0f, 48f, 48f), unobservable = true)
    val grazing = image(STAR, 40f)

    val report = Diff.diff(capture(pixels), capture(grazing))

    assertThat(summary(report)).containsExactly("UNMATCHED missing", "UNMATCHED unexpected")
  }

  /**
   * The same image unobservable on both screens (a legacy capture and its replay) pairs with
   * itself, not with a drawable that covers it on the other screen, such as the root's background.
   */
  @Test
  fun imagesWithUnobservablePixelsOnBothScreens_pairWithEachOther() {
    val pixels = unverified("pixels", 0f).copy(unobservable = true)
    val background =
      DrawableAspect(NodeId("root"), PxRect(0f, 0f, 400f, 800f), "test", ImageFingerprint(STAR))

    val report = Diff.diff(capture(background, pixels), capture(background, pixels))

    assertThat(report.verdict).isEqualTo(MATCHED)
    val finding = report.findings.single { it.legacy == pixels }
    assertThat(finding.migrated).isEqualTo(pixels)
    assertThat(finding.checks)
      .containsExactly(
        Check(Diff.IMAGE_DRAWN, MATCHED, null, null),
        Check("pixels", Verdict.UNOBSERVABLE, null, null, Category.STYLE),
      )
  }

  /**
   * A drawable stands in for an unobservable image only when no other node of its node's subtree is
   * over the image: a window root's background behind other content is not an image drawn there,
   * while a background of a leaf is.
   */
  @Test
  fun imageWithUnobservablePixels_doesNotPairWithABackgroundBehindOtherContent() {
    val pixels = unverified("pixels", 0f).copy(unobservable = true)
    val rootBounds = PxRect(0f, 0f, 400f, 800f)
    val background = DrawableAspect(NodeId("root"), rootBounds, "test", ImageFingerprint(STAR))
    val title = text("Title", 0f)
    val nodes =
      listOf(
        CaptureNode(NodeId("root"), null, rootBounds),
        CaptureNode(title.nodeId, NodeId("root"), title.bounds),
      )
    val leafNodes = listOf(CaptureNode(NodeId("root"), null, rootBounds))

    val behindContent =
      Diff.diff(
        capture(pixels, title),
        CaptureResult(DENSITY, CONDITIONS, ScreenState(listOf(background, title), nodes)),
      )
    val leaf =
      Diff.diff(
        capture(pixels),
        CaptureResult(DENSITY, CONDITIONS, ScreenState(listOf(background), leafNodes)),
      )

    assertThat(behindContent.findings.single { it.legacy == pixels }.migrated).isNull()
    assertThat(behindContent.verdict).isEqualTo(Verdict.UNMATCHED)
    val paired = leaf.findings.single { it.legacy == pixels }
    assertThat(paired.migrated).isEqualTo(background)
    assertThat(paired.checks).contains(Check(Diff.IMAGE_DRAWN, MATCHED, null, null))
  }

  /** Without an image drawn there, the image whose pixels are unobservable is missing. */
  @Test
  fun imageWithUnobservablePixels_isMissingOrUnexpectedAlone() {
    val pixels = unverified("pixels", 0f).copy(unobservable = true)

    val missing = Diff.diff(capture(pixels), capture(image(STAR, 200f)))
    val unexpected = Diff.diff(capture(text("Title", 200f)), capture(text("Title", 200f), pixels))

    assertThat(summary(missing)).containsExactly("UNMATCHED missing", "UNMATCHED unexpected")
    assertThat(summary(unexpected)).containsExactly("MATCHED ", "UNMATCHED unexpected")
  }

  @Test
  fun unobservedNodeElsewhere_doesNotHideAMissingImage() {
    val report = Diff.diff(capture(image(STAR, 0f)), capture(unverified("not drawn", 200f)))

    assertThat(summary(report)).containsExactly("UNMATCHED missing", "UNVERIFIED not drawn")
  }

  /** docs/diff.md, "Images": the source is report-only and never changes the verdict. */
  @Test
  fun imageSources_doNotChangeTheReport() {
    val legacy = capture(image(STAR, 0f), image(HEART, 100f))
    val migrated = capture(image(STAR, 300f), image(STAR, 100f))
    val legacyNamed =
      capture(
        image(STAR, 0f).copy(source = "matches @drawable/star"),
        image(HEART, 100f).copy(source = "matches @drawable/heart"),
      )
    val migratedNamed =
      capture(
        image(STAR, 300f).copy(source = "url:https://a/star.png"),
        image(STAR, 100f).copy(source = "matches @drawable/heart"),
      )

    val plain = Diff.diff(legacy, migrated)
    val named = Diff.diff(legacyNamed, migratedNamed)

    assertThat(named.verdict).isEqualTo(plain.verdict)
    assertThat(summary(named)).containsExactlyElementsIn(summary(plain)).inOrder()
    assertThat(named.findings.map { it.checks })
      .containsExactlyElementsIn(plain.findings.map { it.checks })
      .inOrder()
  }

  @Test
  fun imagesInStateB_areCompared() {
    val legacy = probed(listOf(image(STAR, 0f)), listOf(image(STAR, 0f)))
    val migrated = probed(listOf(image(STAR, 0f)), listOf(image(HEART, 0f)))

    val report = Diff.diff(legacy, migrated)

    assertThat(summary(report.probedFindings)).containsExactly("UNMATCHED fingerprint")
  }

  // Drawables.

  @Test
  fun imageDrawnAsADrawableOnTheOtherScreen_matches() {
    val legacy = Diff.diff(capture(image(STAR, 0f)), capture(drawable(STAR, 0f)))
    val migrated = Diff.diff(capture(drawable(STAR, 0f)), capture(image(STAR, 0f)))

    assertThat(legacy.verdict).isEqualTo(MATCHED)
    assertThat(legacy.count(MATCHED)).isEqualTo(1)
    assertThat(legacy.unpairedDrawables).isEmpty()
    assertThat(migrated.verdict).isEqualTo(MATCHED)
    assertThat(migrated.count(MATCHED)).isEqualTo(1)
  }

  @Test
  fun imagesArePairedWithImagesBeforeDrawables() {
    val report = Diff.diff(capture(image(STAR, 0f)), capture(drawable(STAR, 0f), image(STAR, 2f)))

    assertThat(report.verdict).isEqualTo(MATCHED)
    assertThat(report.findings.single().migrated).isEqualTo(image(STAR, 2f))
    assertThat(report.unpairedDrawables).containsExactly(drawable(STAR, 0f))
  }

  @Test
  fun overlappingDrawableThatDiffers_isComparedWithTheImage() {
    val report = Diff.diff(capture(image(STAR, 0f)), capture(drawable(HEART, 10f)))

    assertThat(summary(report)).containsExactly("UNMATCHED fingerprint, top, bottom")
    assertThat(report.unpairedDrawables).isEmpty()
  }

  @Test
  fun drawableElsewhereThatLooksTheSame_doesNotHideAMissingImage() {
    val report = Diff.diff(capture(image(STAR, 0f)), capture(drawable(STAR, 300f)))

    assertThat(summary(report)).containsExactly("UNMATCHED missing")
    assertThat(report.unpairedDrawables).containsExactly(drawable(STAR, 300f))
  }

  @Test
  fun drawablesWithoutAnImage_makeNoFinding() {
    val report =
      Diff.diff(capture(drawable(STAR, 0f), text("Title", 200f)), capture(text("Title", 200f)))

    assertThat(report.verdict).isEqualTo(MATCHED)
    assertThat(report.findings).hasSize(1)
    assertThat(report.unpairedDrawables).containsExactly(drawable(STAR, 0f))
  }

  @Test
  fun drawablesInStateB_areListedSeparately() {
    val legacy = probed(listOf(drawable(STAR, 0f)), listOf(drawable(HEART, 0f)))
    val migrated = probed(emptyList(), emptyList())

    val report = Diff.diff(legacy, migrated)

    assertThat(report.verdict).isEqualTo(MATCHED)
    assertThat(report.unpairedDrawables).containsExactly(drawable(STAR, 0f))
    assertThat(report.probedUnpairedDrawables).containsExactly(drawable(HEART, 0f))
  }

  @Test
  fun aspectKindWithoutADiff_isRejected() {
    val unknown =
      object : Aspect {
        override val nodeId = NodeId("x")
        override val bounds = PxRect(0f, 0f, 1f, 1f)
        @ReportOnly override val provenance = "p"

        override fun moved(dx: Float, dy: Float) = this
      }

    assertThrows(IllegalArgumentException::class.java) { Diff.diff(capture(unknown), capture()) }
  }

  // The probed state (state B).

  @Test
  fun captureWithoutAProbedState_isUnverified() {
    val screen = capture(text("Title", 0f))

    val report = Diff.diff(screen, CaptureResult(DENSITY, CONDITIONS, screen.aspects))

    assertThat(report.verdict).isEqualTo(UNVERIFIED)
    assertThat(summary(report)).containsExactly("MATCHED ")
    assertThat(report.screenChecks)
      .containsExactlyElementsIn(
        CONDITIONS_MATCHED + Check(Diff.PROBED_STATE, UNVERIFIED, "probed", "not probed")
      )
  }

  @Test
  fun unverifiedProbedState_isUnverifiedEvenIfStateBLooksTheSame() {
    val field = listOf(hint("Search", 0f))
    val rejected = probed(field, listOf(text("1", 0f)), unverified = "a field rejected its probe")

    val report = Diff.diff(probed(field, listOf(text("1", 0f))), rejected)

    assertThat(report.verdict).isEqualTo(UNVERIFIED)
    assertThat(report.probedFindings).isEmpty()
    assertThat(report.screenChecks)
      .containsExactlyElementsIn(
        CONDITIONS_MATCHED +
          Check(Diff.PROBED_STATE, UNVERIFIED, "probed", "unverified: a field rejected its probe") +
          Check(Diff.PROBE_RESTORED, MATCHED, "restored", "restored")
      )
  }

  @Test
  fun equalProbedStates_match() {
    val screen = probed(listOf(hint("Search", 0f)), listOf(text("1", 0f)))

    val report = Diff.diff(screen, screen)

    assertThat(report.verdict).isEqualTo(MATCHED)
    assertThat(summary(report.probedFindings)).containsExactly("MATCHED ")
    assertThat(report.screenChecks)
      .contains(Check(Diff.PROBE_RESTORED, MATCHED, "restored", "restored"))
  }

  /** A screen left changed after its probe is reported, whichever side it is. */
  @Test
  fun screenNotRestoredAfterTheProbe_isUnverified() {
    val screen = probed(listOf(hint("Search", 0f)), listOf(text("1", 0f)))
    val notRestored = probed(listOf(hint("Search", 0f)), listOf(text("1", 0f)), restored = false)
    val reason = "not restored: the screen was left changed after the probe"

    val report = Diff.diff(screen, notRestored)

    assertThat(report.verdict).isEqualTo(UNVERIFIED)
    assertThat(summary(report.probedFindings)).containsExactly("MATCHED ")
    assertThat(report.screenChecks)
      .contains(Check(Diff.PROBE_RESTORED, UNVERIFIED, "restored", reason))
    assertThat(Diff.diff(notRestored, screen).screenChecks)
      .contains(Check(Diff.PROBE_RESTORED, UNVERIFIED, reason, "restored"))
    assertThat(ReportText.summary(report))
      .contains("UNVERIFIED screen: probe restored restored -> $reason")
  }

  /** When a capture records why restoring failed, the diff includes that specific detail. */
  @Test
  fun screenNotRestoredWithSpecificReason_surfacesRestoreFailureReason() {
    val screen = probed(listOf(hint("Search", 0f)), listOf(text("1", 0f)))
    val detail = "window count changed (1 -> 2); text changed (+\"light.turn_on\")"
    val notRestored =
      CaptureResult(
        DENSITY,
        CONDITIONS,
        ScreenState(listOf(hint("Search", 0f))),
        ProbedState(
          ScreenState(listOf(text("1", 0f))),
          listOf(ProbedField(NodeId("0"), "1", accepted = true)),
          unverified = null,
          restored = false,
          restoreFailureReason = detail,
        ),
      )

    val report = Diff.diff(screen, notRestored)

    assertThat(report.verdict).isEqualTo(UNVERIFIED)
    assertThat(report.screenChecks)
      .contains(Check(Diff.PROBE_RESTORED, UNVERIFIED, "restored", "not restored: $detail"))
    assertThat(ReportText.summary(report))
      .contains("UNVERIFIED screen: probe restored restored -> not restored: $detail")
  }

  /** The restore is reported even when state B is unverified, which ends the comparison early. */
  @Test
  fun screenNotRestored_isReportedWithAnUnverifiedProbedState() {
    val field = listOf(hint("Search", 0f))
    val rejected =
      probed(
        field,
        listOf(text("1", 0f)),
        unverified = "a field rejected its probe",
        restored = false,
      )

    val report = Diff.diff(probed(field, listOf(text("1", 0f))), rejected)

    assertThat(report.screenChecks.map { it.dimension })
      .containsAtLeast(Diff.PROBED_STATE, Diff.PROBE_RESTORED)
    assertThat(report.screenChecks.map { it.dimension }).doesNotContain(Diff.PROBED_FIELDS)
  }

  /** A hint against a placeholder that is drawn whatever the field holds. */
  @Test
  fun placeholderDrawnAlways_isUnmatchedOnlyInStateB() {
    val legacy = probed(listOf(hint("Search", 0f)), listOf(text("1", 0f)))
    val migrated = probed(listOf(text("Search", 0f)), listOf(text("Search", 0f), text("1", 0f)))

    val report = Diff.diff(legacy, migrated)

    assertThat(report.verdict).isEqualTo(UNMATCHED)
    assertThat(summary(report)).containsExactly("MATCHED ")
    assertThat(summary(report.probedFindings)).containsExactly("MATCHED ", "UNMATCHED unexpected")
  }

  /** A field the user can type into on one screen only. */
  @Test
  fun differentNumbersOfProbedFields_areUnmatched() {
    val legacy = probed(listOf(hint("Search", 0f)), listOf(text("1", 0f)))
    val migrated = probed(listOf(hint("Search", 0f)), listOf(text("1", 0f)), fields = 0)

    val report = Diff.diff(legacy, migrated)

    assertThat(report.verdict).isEqualTo(UNMATCHED)
    assertThat(report.screenChecks)
      .containsExactlyElementsIn(
        CONDITIONS_MATCHED +
          Check(Diff.PROBED_FIELDS, UNMATCHED, "1", "0") +
          Check(Diff.PROBE_RESTORED, MATCHED, "restored", "restored")
      )
  }

  @Test
  fun screensWithoutFields_doNotCompareStateBAgain() {
    val report = Diff.diff(capture(text("Title", 0f)), capture(text("Title", 0f)))

    assertThat(report.probedFindings).isEmpty()
    assertThat(report.screenChecks)
      .containsExactlyElementsIn(
        CONDITIONS_MATCHED +
          Check(Diff.PROBED_FIELDS, MATCHED, "0", "0") +
          Check(Diff.PROBE_RESTORED, MATCHED, "restored", "restored")
      )
  }

  // The display density.

  /**
   * Pixel positions taken at different densities are not comparable, so nothing is compared: not
   * the positions, which differ although the screens may be the same, and not the rest either.
   */
  @Test
  fun differentDensities_compareNothingAndAreUnverified() {
    val atXhdpi = capture(text("Title", 0f), hint("Search", 80f))
    val atMdpi = capture(text("Title", 0f) * 0.5f, hint("Search", 80f) * 0.5f)
    val differentText = capture(text("Other", 0f) * 0.5f, hint("Search", 80f) * 0.5f)

    for (migrated in listOf(atXhdpi, atMdpi, differentText)) {
      val report = Diff.diff(atXhdpi, migrated.copy(density = 1f))

      assertThat(report.verdict).isEqualTo(UNVERIFIED)
      assertThat(report.findings).isEmpty()
      assertThat(report.probedFindings).isEmpty()
      assertThat(report.screenChecks).contains(Check(Diff.DENSITY, UNVERIFIED, "2.0", "1.0"))
      assertThat(report.screenChecks).hasSize(Diff.CONDITIONS.size)
    }
  }

  @Test
  fun sameDensity_isAMatchedScreenCheck() {
    val screen = capture(text("Title", 0f))

    for (density in listOf(1f, 1.5f, 3f)) {
      val report = Diff.diff(screen.copy(density = density), screen.copy(density = density))

      assertThat(report.verdict).isEqualTo(MATCHED)
      assertThat(report.screenChecks)
        .contains(Check(Diff.DENSITY, MATCHED, density.toString(), density.toString()))
    }
  }

  /**
   * Any other capture condition that differs compares nothing either: the captures were not taken
   * under the same conditions, which the report says, and the screens can neither match nor differ.
   */
  @Test
  fun differentConditions_compareNothingAndAreUnverified() {
    val screen = capture(text("Title", 0f), hint("Search", 80f))
    val differentText = capture(text("Other", 0f), hint("Search", 80f))
    val changes =
      listOf(
        Triple(Diff.SCREEN_WIDTH, CONDITIONS.copy(screenWidthDp = 411), "400" to "411"),
        Triple(Diff.SCREEN_HEIGHT, CONDITIONS.copy(screenHeightDp = 731), "800" to "731"),
        Triple(Diff.FONT_SCALE, CONDITIONS.copy(fontScale = 1.3f), "1.0" to "1.3"),
        Triple(
          Diff.LAYOUT_DIRECTION,
          CONDITIONS.copy(layoutDirection = CaptureConditions.LayoutDirection.RTL),
          "LTR" to "RTL",
        ),
        Triple(Diff.NIGHT_MODE, CONDITIONS.copy(night = true), "false" to "true"),
        Triple(
          Diff.WINDOW_PLACEMENT,
          CONDITIONS.copy(windowsAtRequestedSize = true),
          "false" to "true",
        ),
        Triple(Diff.STRICT_MODE, CONDITIONS.copy(strict = true), "false" to "true"),
        Triple(Diff.TIME_ZONE, CONDITIONS.copy(timeZone = "Asia/Seoul"), "UTC" to "Asia/Seoul"),
        Triple(Diff.LOCALES, CONDITIONS.copy(locales = "ko-KR"), "en-US" to "ko-KR"),
        Triple(Diff.TIME_ZONE, CONDITIONS.copy(timeZone = null), "UTC" to "null"),
      )

    for ((dimension, conditions, values) in changes) {
      for (migrated in listOf(screen, differentText)) {
        val report = Diff.diff(screen, migrated.copy(conditions = conditions))

        assertThat(report.verdict).isEqualTo(UNVERIFIED)
        assertThat(report.findings).isEmpty()
        assertThat(report.probedFindings).isEmpty()
        assertThat(report.affordances).isEmpty()
        assertThat(report.screenChecks)
          .contains(Check(dimension, UNVERIFIED, values.first, values.second))
        assertThat(report.screenChecks.count { it.verdict == UNVERIFIED }).isEqualTo(1)
        assertThat(report.screenChecks.map { it.dimension })
          .containsExactlyElementsIn(Diff.CONDITIONS)
          .inOrder()
        assertThat(ReportText.summary(report))
          .contains(
            "UNVERIFIED screen: $dimension ${values.first} -> ${values.second} " +
              "(the captures were not taken under the same conditions; nothing was compared)"
          )
      }
    }
  }

  /** The same conditions are matched screen checks, and the screens are compared as usual. */
  @Test
  fun sameConditions_areMatchedScreenChecks() {
    val screen = capture(text("Title", 0f))
    val conditions =
      CONDITIONS.copy(
        screenWidthDp = 411,
        fontScale = 1.3f,
        layoutDirection = CaptureConditions.LayoutDirection.RTL,
        night = true,
        windowsAtRequestedSize = true,
        strict = true,
        timeZone = "Asia/Seoul",
        locales = "ko-KR",
      )

    val report =
      Diff.diff(screen.copy(conditions = conditions), screen.copy(conditions = conditions))

    assertThat(report.verdict).isEqualTo(MATCHED)
    assertThat(report.findings).isNotEmpty()
    assertThat(report.screenChecks.filter { it.dimension in Diff.CONDITIONS })
      .containsExactly(
        Check(Diff.DENSITY, MATCHED, "2.0", "2.0"),
        Check(Diff.SCREEN_WIDTH, MATCHED, "411", "411"),
        Check(Diff.SCREEN_HEIGHT, MATCHED, "800", "800"),
        Check(Diff.FONT_SCALE, MATCHED, "1.3", "1.3"),
        Check(Diff.LAYOUT_DIRECTION, MATCHED, "RTL", "RTL"),
        Check(Diff.NIGHT_MODE, MATCHED, "true", "true"),
        Check(Diff.WINDOW_PLACEMENT, MATCHED, "true", "true"),
        Check(Diff.STRICT_MODE, MATCHED, "true", "true"),
        Check(Diff.TIME_ZONE, MATCHED, "Asia/Seoul", "Asia/Seoul"),
        Check(Diff.LOCALES, MATCHED, "ko-KR", "ko-KR"),
      )
      .inOrder()
  }

  // Compose-to-Compose comparisons.

  /**
   * A comparison that both captures assert is a matched screen check, one that only one asserts
   * compares nothing, as a condition that differs does, and none adds no check.
   */
  @Test
  fun comparison_isAScreenCheckOnlyWhenAsserted() {
    val screen = capture(text("Title", 0f))
    val asserted = screen.copy(comparison = Comparison.COMPOSE_TO_COMPOSE)
    val name = Comparison.COMPOSE_TO_COMPOSE.jsonName

    val both = Diff.diff(asserted, asserted)
    assertThat(both.verdict).isEqualTo(MATCHED)
    assertThat(both.findings).isNotEmpty()
    assertThat(both.screenChecks).contains(Check(Diff.COMPARISON, MATCHED, name, name))

    for ((legacy, migrated) in listOf(asserted to screen, screen to asserted)) {
      val one = Diff.diff(legacy, migrated)
      val values = listOf(legacy, migrated).map { it.comparison?.jsonName ?: "not asserted" }
      assertThat(one.verdict).isEqualTo(UNVERIFIED)
      assertThat(one.findings).isEmpty()
      assertThat(one.screenChecks)
        .contains(Check(Diff.COMPARISON, UNVERIFIED, values[0], values[1]))
      assertThat(ReportText.summary(one))
        .contains(
          "UNVERIFIED screen: ${Diff.COMPARISON} ${values[0]} -> ${values[1]} " +
            "(the captures do not assert the same comparison; nothing was compared)"
        )
    }

    val none = Diff.diff(screen, screen)
    assertThat(none.screenChecks.map { it.dimension }).doesNotContain(Diff.COMPARISON)
  }

  /**
   * An affordance whose actions changed, and a content description whose words changed, are
   * report-only in a migration and decide when both captures assert a Compose-to-Compose
   * comparison, as findings of the screen.
   */
  @Test
  fun composeToCompose_affordancesAndDescriptionsDecide() {
    val region = PxRect(0f, 40f, 96f, 136f)
    val click = setOf(AffordanceAspect.Action.CLICK)
    val longClick = setOf(AffordanceAspect.Action.CLICK, AffordanceAspect.Action.LONG_CLICK)
    fun screen(actions: Set<AffordanceAspect.Action>, description: String) =
      capture(
        text("Title", 0f),
        AffordanceAspect(NodeId("c/1"), region, "test", actions, enabled = true, checked = null),
        ContentDescriptionAspect(NodeId("c/1"), region, "test", description),
      )
    val before = screen(click, "Play")
    val after = screen(longClick, "Pause")

    val migration = Diff.diff(before, after)
    assertThat(migration.verdict).isEqualTo(MATCHED)
    assertThat(summary(migration.affordances)).containsExactly("UNMATCHED actions")
    assertThat(summary(migration.descriptions))
      .containsExactly("UNMATCHED ${ContentDescriptionDiff.DESCRIPTION}")

    val asserted = Comparison.COMPOSE_TO_COMPOSE
    val regression =
      Diff.diff(before.copy(comparison = asserted), after.copy(comparison = asserted))
    assertThat(regression.verdict).isEqualTo(UNMATCHED)
    assertThat(regression.developerVerdict).isEqualTo(UNMATCHED)
    assertThat(regression.affordances).isEmpty()
    assertThat(regression.descriptions).isEmpty()
    assertThat(summary(regression.findings.filter { it.verdict != MATCHED }))
      .containsExactly("UNMATCHED actions", "UNMATCHED ${ContentDescriptionDiff.DESCRIPTION}")

    val same = Diff.diff(before.copy(comparison = asserted), before.copy(comparison = asserted))
    assertThat(same.verdict).isEqualTo(MATCHED)
    assertThat(same.findings.map { it.legacy }.filterIsInstance<AffordanceAspect>()).hasSize(1)
  }

  /** A description dropped in a Compose-to-Compose comparison is missing, and decides. */
  @Test
  fun composeToCompose_aDroppedDescriptionIsMissing() {
    val region = PxRect(0f, 40f, 96f, 136f)
    val asserted = Comparison.COMPOSE_TO_COMPOSE
    val before =
      capture(text("Title", 0f), ContentDescriptionAspect(NodeId("c/1"), region, "test", "Play"))
        .copy(comparison = asserted)
    val after = capture(text("Title", 0f)).copy(comparison = asserted)

    val report = Diff.diff(before, after)

    assertThat(report.verdict).isEqualTo(UNMATCHED)
    assertThat(summary(report.findings.filter { it.verdict != MATCHED }))
      .containsExactly("UNMATCHED ${Finding.MISSING}")
  }

  /**
   * In a Compose-to-Compose comparison the Compose semantics decide: a slider whose progress
   * changed and a node that lost a custom action are UNMATCHED, and equal ones match.
   */
  @Test
  fun composeToCompose_composeSemanticsDecide() {
    val region = PxRect(0f, 40f, 400f, 88f)
    val asserted = Comparison.COMPOSE_TO_COMPOSE
    fun screen(current: Float, customActions: List<String>) =
      capture(
          text("Volume", 0f),
          SemanticsAspect(
            NodeId("c/1"),
            region,
            "test",
            progress = SemanticsAspect.ProgressRange(current, 0f, 1f, steps = 0),
            actions = listOf("SetProgress"),
            customActions = customActions,
          ),
        )
        .copy(comparison = asserted)
    val before = screen(0.4f, listOf("Reset"))

    assertThat(Diff.diff(before, before).verdict).isEqualTo(MATCHED)
    val moved = Diff.diff(before, screen(0.6f, listOf("Reset")))
    assertThat(moved.verdict).isEqualTo(UNMATCHED)
    assertThat(summary(moved.findings.filter { it.verdict != MATCHED }))
      .containsExactly("UNMATCHED ${SemanticsDiff.PROGRESS}")
    val dropped = Diff.diff(before, screen(0.4f, emptyList()))
    assertThat(summary(dropped.findings.filter { it.verdict != MATCHED }))
      .containsExactly("UNMATCHED ${SemanticsDiff.CUSTOM_ACTIONS}")
  }

  @Test
  fun composeToCompose_selectedAndClearingSemanticsDecide() {
    val region = PxRect(0f, 40f, 200f, 88f)
    val asserted = Comparison.COMPOSE_TO_COMPOSE
    fun screen(selected: Boolean?, clearing: Boolean = false) =
      capture(
          text("Tab", 0f),
          SemanticsAspect(
            NodeId("c/1"),
            region,
            "test",
            role = "Tab",
            actions = listOf("OnClick"),
            mergesDescendants = true,
            selected = selected,
            isClearingSemantics = clearing,
          ),
        )
        .copy(comparison = asserted)

    assertThat(Diff.diff(screen(true), screen(true)).verdict).isEqualTo(MATCHED)

    val flipped = Diff.diff(screen(true), screen(false))
    assertThat(flipped.developerVerdict).isEqualTo(UNMATCHED)
    assertThat(summary(flipped.findings.filter { it.verdict != MATCHED }))
      .containsExactly("UNMATCHED ${SemanticsDiff.SELECTED}")

    val droppedSelected = Diff.diff(screen(true), screen(null))
    assertThat(droppedSelected.developerVerdict).isEqualTo(UNMATCHED)
    assertThat(summary(droppedSelected.findings.filter { it.verdict != MATCHED }))
      .containsExactly("UNMATCHED ${SemanticsDiff.SELECTED}")

    val clearingChanged = Diff.diff(screen(true, clearing = false), screen(true, clearing = true))
    assertThat(clearingChanged.developerVerdict).isEqualTo(UNMATCHED)
    assertThat(summary(clearingChanged.findings.filter { it.verdict != MATCHED }))
      .containsExactly("UNMATCHED ${SemanticsDiff.CLEARS_SEMANTICS}")
  }

  @Test
  fun composeToCompose_mergedSubtreeSemanticsPairing_matchesSplitAndGuardsBoundaries() {
    val asserted = Comparison.COMPOSE_TO_COMPOSE
    val parentBounds = PxRect(0f, 40f, 200f, 96f)
    val childBounds = PxRect(16f, 48f, 184f, 88f)
    val rootId = NodeId("c/root")
    val parentId = NodeId("c/parent")
    val wrapperId = NodeId("c/wrapper")
    val childId = NodeId("c/child")
    val splitNodes =
      listOf(
        CaptureNode(rootId, null, PxRect(0f, 0f, 400f, 800f), origin = NodeOrigin.COMPOSE),
        CaptureNode(parentId, rootId, parentBounds, origin = NodeOrigin.COMPOSE),
        CaptureNode(wrapperId, parentId, childBounds, origin = NodeOrigin.COMPOSE),
        CaptureNode(childId, wrapperId, childBounds, origin = NodeOrigin.COMPOSE),
      )
    val singleNodes =
      listOf(
        CaptureNode(rootId, null, PxRect(0f, 0f, 400f, 800f), origin = NodeOrigin.COMPOSE),
        CaptureNode(parentId, rootId, parentBounds, origin = NodeOrigin.COMPOSE),
      )

    val consolidated =
      captureWithState(
          ScreenState(
            listOf(
              text("Wi-Fi", 48f),
              SemanticsAspect(
                parentId,
                parentBounds,
                "compose parent",
                role = "Switch",
                stateDescription = "On",
                actions = listOf("OnClick"),
                customActions = listOf("Forget"),
                mergesDescendants = true,
                selected = true,
              ),
            ),
            singleNodes,
          )
        )
        .copy(comparison = asserted)

    fun splitScreen(
      parentMerges: Boolean = true,
      childState: String? = "On",
      childRole: String? = "Switch",
      childSelected: Boolean? = true,
      childCustomActions: List<String> = listOf("Forget"),
      childClears: Boolean = false,
      childMerges: Boolean = false,
    ) =
      captureWithState(
          ScreenState(
            listOf(
              text("Wi-Fi", 48f),
              SemanticsAspect(
                parentId,
                parentBounds,
                "compose parent",
                actions = listOf("OnClick"),
                mergesDescendants = parentMerges,
              ),
              SemanticsAspect(
                childId,
                childBounds,
                "compose child",
                role = childRole,
                stateDescription = childState,
                customActions = childCustomActions,
                mergesDescendants = childMerges,
                selected = childSelected,
                isClearingSemantics = childClears,
              ),
            ),
            splitNodes,
          )
        )
        .copy(comparison = asserted)

    // 1-vs-2 (consolidated legacy vs split migrated) -> MATCHED.
    val oneToTwo = Diff.diff(consolidated, splitScreen())
    assertThat(oneToTwo.developerVerdict).isEqualTo(MATCHED)

    // 2-vs-1 (split legacy vs consolidated migrated) -> MATCHED.
    val twoToOne = Diff.diff(splitScreen(), consolidated)
    assertThat(twoToOne.developerVerdict).isEqualTo(MATCHED)

    // Non-merging parent split -> UNMATCHED (changes TalkBack focus stops).
    assertThat(Diff.diff(consolidated, splitScreen(parentMerges = false)).developerVerdict)
      .isEqualTo(UNMATCHED)

    // Clearing child -> UNMATCHED (clearAndSetSemantics is not merged into parent).
    assertThat(Diff.diff(consolidated, splitScreen(childClears = true)).developerVerdict)
      .isEqualTo(UNMATCHED)

    // Nested merging child -> UNMATCHED (Compose does not merge across merging descendants).
    assertThat(Diff.diff(consolidated, splitScreen(childMerges = true)).developerVerdict)
      .isEqualTo(UNMATCHED)

    // Mutants dropping individual properties -> UNMATCHED.
    assertThat(Diff.diff(consolidated, splitScreen(childState = null)).developerVerdict)
      .isEqualTo(UNMATCHED)
    assertThat(Diff.diff(consolidated, splitScreen(childSelected = null)).developerVerdict)
      .isEqualTo(UNMATCHED)
    assertThat(
        Diff.diff(consolidated, splitScreen(childCustomActions = emptyList())).developerVerdict
      )
      .isEqualTo(UNMATCHED)
    assertThat(Diff.diff(consolidated, splitScreen(childRole = null)).developerVerdict)
      .isEqualTo(UNMATCHED)
  }

  /**
   * In a Compose-to-Compose comparison drawables decide: an equal background matches, a different
   * fingerprint, an inset/shifted box, or a dropped drawable makes the developer verdict UNMATCHED,
   * while a migration still leaves drawables report-only in [DiffReport.unpairedDrawables].
   */
  @Test
  fun composeToCompose_drawablesDecide() {
    val asserted = Comparison.COMPOSE_TO_COMPOSE
    val box = PxRect(0f, 40f, 160f, 200f)
    val inset = PxRect(8f, 48f, 152f, 192f)
    val base =
      capture(text("Title", 0f), DrawableAspect(NodeId("c/1"), box, "test", ImageFingerprint(STAR)))
    val wrongColor =
      capture(
        text("Title", 0f),
        DrawableAspect(NodeId("c/1"), box, "test", ImageFingerprint(HEART)),
      )
    val insetBox =
      capture(
        text("Title", 0f),
        DrawableAspect(NodeId("c/1"), inset, "test", ImageFingerprint(STAR)),
      )
    val missingBg = capture(text("Title", 0f))

    // Migration mode: drawables do not decide.
    for (other in listOf(wrongColor, insetBox, missingBg)) {
      val migration = Diff.diff(base, other)
      assertThat(migration.verdict).isEqualTo(MATCHED)
      assertThat(migration.unpairedDrawables).isNotEmpty()
    }

    // Compose-to-Compose: matching pair is MATCHED with no unpaired drawables.
    val baseC2c = base.copy(comparison = asserted)
    val matched = Diff.diff(baseC2c, baseC2c)
    assertThat(matched.verdict).isEqualTo(MATCHED)
    assertThat(matched.developerVerdict).isEqualTo(MATCHED)
    assertThat(matched.unpairedDrawables).isEmpty()
    assertThat(matched.findings.map { it.legacy }.filterIsInstance<DrawableAspect>()).hasSize(1)

    // Wrong color/shape -> fingerprint UNMATCHED.
    val fingerprintDiff = Diff.diff(baseC2c, wrongColor.copy(comparison = asserted))
    assertThat(fingerprintDiff.developerVerdict).isEqualTo(UNMATCHED)
    assertThat(fingerprintDiff.unpairedDrawables).isEmpty()
    assertThat(summary(fingerprintDiff.findings.filter { it.verdict != MATCHED }))
      .containsExactly("UNMATCHED ${ImageDiff.FINGERPRINT}")

    // Inset/shifted bounds -> edge checks decide (Category.COMPONENT).
    val insetDiff = Diff.diff(baseC2c, insetBox.copy(comparison = asserted))
    assertThat(insetDiff.developerVerdict).isEqualTo(UNMATCHED)
    assertThat(summary(insetDiff.findings.filter { it.verdict != MATCHED }))
      .containsExactly("UNMATCHED left, top, right, bottom")

    // Dropped drawable -> missing UNMATCHED.
    val droppedDiff = Diff.diff(baseC2c, missingBg.copy(comparison = asserted))
    assertThat(droppedDiff.developerVerdict).isEqualTo(UNMATCHED)
    assertThat(summary(droppedDiff.findings.filter { it.verdict != MATCHED }))
      .containsExactly("UNMATCHED ${Finding.MISSING}")
  }

  /** Compose semantics in a capture that asserts no comparison are rejected, never ignored. */
  @Test
  fun composeSemantics_withoutAComparison_areRejected() {
    val semantics =
      SemanticsAspect(NodeId("c/1"), PxRect(0f, 0f, 10f, 10f), "test", role = "Button")
    val screen = capture(text("Title", 0f), semantics)

    assertThrows(IllegalArgumentException::class.java) { Diff.diff(screen, screen) }
  }

  // Windows.

  /**
   * The same text in a dialog window on one side and inline on the other pairs by its characters
   * and position: the window count is reported, never decided.
   */
  @Test
  fun differentWindowCounts_matchAndAreReportedOnly() {
    val aspects = listOf(text("Title", 0f), hint("Search", 80f))
    val oneWindow =
      capture(*aspects.toTypedArray()).let {
        it.copy(state = it.state.copy(windows = listOf(window(0, type = 1))))
      }
    val twoWindows =
      capture(*aspects.toTypedArray()).let {
        it.copy(
          state =
            it.state.copy(
              windows = listOf(window(0, type = 1), window(1, type = 2, dimBehind = 0.6f))
            )
        )
      }

    val report = Diff.diff(oneWindow, twoWindows)

    assertThat(report.verdict).isEqualTo(MATCHED)
    assertThat(report.count(UNMATCHED)).isEqualTo(0)
    assertThat(report.screenChecks.map { it.dimension }).doesNotContain(Diff.WINDOWS)
    assertThat(report.reportOnlyChecks)
      .containsExactly(Check(Diff.WINDOWS, UNMATCHED, "1 (type 1)", "2 (type 1; type 2, dim 0.6)"))
    assertThat(Diff.diff(twoWindows, twoWindows).reportOnlyChecks)
      .containsExactly(
        Check(Diff.WINDOWS, MATCHED, "2 (type 1; type 2, dim 0.6)", "2 (type 1; type 2, dim 0.6)")
      )
  }

  @Test
  fun windowsWithoutParameters_areDescribed() {
    val screen = capture(text("Title", 0f))
    val noType = screen.copy(state = screen.state.copy(windows = listOf(window(0, type = null))))

    assertThat(Diff.diff(noType, screen).reportOnlyChecks)
      .containsExactly(Check(Diff.WINDOWS, UNMATCHED, "1 (no type)", "0 ()"))
  }

  /**
   * The position tolerance is 2 px or 1 dp, resolved for the captures' density: 2 px up to xhdpi
   * and 3 px at xxhdpi. Positions themselves are never converted with the density.
   */
  @Test
  fun positionTolerance_isTwoPixelsOrOneDp() {
    for ((density, tolerance) in listOf(1f to 2f, 2f to 2f, 3f to 3f)) {
      val legacy = capture(text("Title", 10f)).copy(density = density)
      val within = capture(text("Title", 10f + tolerance)).copy(density = density)
      val beyond = capture(text("Title", 10.01f + tolerance)).copy(density = density)

      assertThat(Diff.diff(legacy, within).verdict).isEqualTo(MATCHED)
      assertThat(summary(Diff.diff(legacy, beyond)))
        .containsExactly("UNMATCHED first baseline, last baseline")
    }
  }

  /** The diff uses the tolerance it is given, and the report records it. */
  @Test
  fun positionTolerance_comesFromTheConfig() {
    val legacy = capture(text("Title", 10f))
    val shifted = capture(text("Title", 13f))
    val config = DiffConfig(positionTolerance = Tolerance(px = 3f))

    val report = Diff.diff(legacy, shifted, config)

    assertThat(report.verdict).isEqualTo(MATCHED)
    assertThat(report.config).isEqualTo(config)
    assertThat(summary(Diff.diff(legacy, shifted)))
      .containsExactly("UNMATCHED first baseline, last baseline")
    assertThat(Diff.diff(legacy, shifted).config).isEqualTo(DiffConfig())
  }

  @Test
  fun differentDensities_stillRecordTheConfig() {
    val config = DiffConfig(positionTolerance = Tolerance(px = 3f))

    val report = Diff.diff(capture().copy(density = 1f), capture(), config)

    assertThat(report.config).isEqualTo(config)
  }

  /** docs/diff.md, "Report-only values": report-only values never reach a decision. */
  @Test
  fun capturesDifferingOnlyInProvenance_giveTheSameReport() {
    val legacy =
      listOf(text("Title", 0f), hint("Search", 40f), text("Gone", 100f), unverified("r", 200f))
    val migrated =
      listOf(
        text("Title", 0f).copy(provenance = "other"),
        hint("Search", 40f).copy(provenance = "other"),
        unverified("r", 200f).copy(provenance = "other"),
      )

    val same =
      Diff.diff(
        CaptureResult(DENSITY, CONDITIONS, legacy),
        CaptureResult(DENSITY, CONDITIONS, legacy.take(2) + legacy[3]),
      )
    val differing =
      Diff.diff(
        CaptureResult(DENSITY, CONDITIONS, legacy),
        CaptureResult(DENSITY, CONDITIONS, migrated),
      )

    assertThat(summary(differing)).containsExactlyElementsIn(summary(same)).inOrder()
  }

  private fun window(index: Int, type: Int?, dimBehind: Float? = null) =
    CaptureWindow(index, PxRect(0f, 0f, 400f, 800f), type, dimBehind)

  /** A toolbar icon that capture cannot observe, above the migrated list on both screens. */
  @Test
  fun unverifiedOutsideTheMigratedRoots_isReportOnly() {
    val toolbarIcon = unverified("image cannot be changed and restored", 0f)
    val legacy = scoped(toolbarIcon, text("Row", 200f))
    val migrated = scoped(toolbarIcon, text("Row", 200f))

    val report = Diff.diff(legacy, migrated)

    assertThat(report.findings.map { it.verdict }).containsExactly(MATCHED)
    assertThat(report.outOfScope).hasSize(2)
    assertThat(report.verdict).isEqualTo(MATCHED)
    assertThat(ReportText.summary(report))
      .contains("report-only: outside the migration: UNVERIFIED legacy test")
  }

  /**
   * A toolbar icon that capture cannot observe on the legacy screen and that the migration dropped
   * is unverified on one screen only: it still decides, since the other screen has nothing there.
   */
  @Test
  fun unverifiedOutsideTheMigratedRootsOnOneScreenOnly_stillDecides() {
    val toolbarIcon = unverified("image cannot be changed and restored", 0f)

    val dropped = Diff.diff(scoped(toolbarIcon, text("Row", 200f)), scoped(text("Row", 200f)))
    val added = Diff.diff(scoped(text("Row", 200f)), scoped(toolbarIcon, text("Row", 200f)))

    for (report in listOf(dropped, added)) {
      assertThat(report.outOfScope).isEmpty()
      assertThat(report.verdict).isNotEqualTo(MATCHED)
    }
  }

  @Test
  fun unverifiedInsideTheMigratedRoots_stillDecides() {
    val icon = unverified("image cannot be changed and restored", 200f)

    val report = Diff.diff(scoped(icon), scoped(icon))

    assertThat(report.outOfScope).isEmpty()
    assertThat(report.verdict).isEqualTo(Verdict.UNVERIFIED)
  }

  /** An unverified node that a dialog window of the screen covers may belong to the migration. */
  @Test
  fun unverifiedUnderAnotherWindow_stillDecides() {
    val icon = unverified("image cannot be changed and restored", 0f)
    val dialog = GateRoot(PxRect(0f, 0f, 400f, 300f), null, 0, emptyList(), window = 1)

    val report =
      Diff.diff(scoped(icon, windows = listOf(dialog)), scoped(icon, windows = listOf(dialog)))

    assertThat(report.outOfScope).isEmpty()
    assertThat(report.verdict).isEqualTo(Verdict.UNVERIFIED)
  }

  /** A migration that changes what lies outside it is still wrong there. */
  @Test
  fun unmatchedOutsideTheMigratedRoots_stillDecides() {
    val report = Diff.diff(scoped(text("Settings", 0f)), scoped(text("Preferences", 0f)))

    assertThat(report.outOfScope).isEmpty()
    assertThat(report.verdict).isEqualTo(UNMATCHED)
  }

  /** Without migrated roots nothing says where the migration is: every finding decides. */
  @Test
  fun unverifiedWithoutMigratedRoots_stillDecides() {
    val icon = unverified("image cannot be changed and restored", 0f)

    val report = Diff.diff(capture(icon), capture(icon))

    assertThat(report.outOfScope).isEmpty()
    assertThat(report.verdict).isEqualTo(Verdict.UNVERIFIED)
  }

  /** A capture whose migrated root is the list at y 100..800, below a toolbar at 0..20. */
  private fun scoped(vararg aspects: Aspect, windows: List<GateRoot> = emptyList()) =
    captureWithState(
      ScreenState(
        aspects.toList(),
        gate =
          GateFacts(listOf(GateRoot(PxRect(0f, 100f, 400f, 800f), "list", 0, emptyList())), windows),
      )
    )

  /** A capture of a screen without text fields, probed: state B is state A. */
  private fun capture(vararg aspects: Aspect): CaptureResult {
    val state = ScreenState(aspects.toList())
    return CaptureResult(
      DENSITY,
      CONDITIONS,
      state,
      probed = ProbedState(state, emptyList(), null, restored = true),
    )
  }

  /** A capture of a screen with [fields] probed fields, in state A [a] and state B [b]. */
  private fun probed(
    a: List<Aspect>,
    b: List<Aspect>,
    fields: Int = 1,
    unverified: String? = null,
    restored: Boolean = true,
  ): CaptureResult {
    val probedFields = (0 until fields).map { ProbedField(NodeId("field$it"), "1", true) }
    return CaptureResult(
      DENSITY,
      CONDITIONS,
      ScreenState(a),
      probed = ProbedState(ScreenState(b), probedFields, unverified, restored),
    )
  }

  /** Each finding of state A as its verdict and the dimensions of its checks that decide it. */
  private fun summary(report: DiffReport) = summary(report.findings)

  private fun summary(findings: List<Finding>) = findings.map { finding ->
    val deciding = finding.checks.filter { it.verdict == finding.verdict && it.verdict != MATCHED }
    "${finding.verdict} ${deciding.joinToString(", ") { it.dimension }}"
  }

  /** A text at [top]. */
  private fun text(content: String, top: Float) =
    TextAspect(
      NodeId("$content@$top"),
      PxRect(0f, top, 100f, top + 14f),
      "test",
      content,
      lineCount = 1,
      firstBaseline = top + 14f,
      lastBaseline = top + 14f,
      STYLE,
    )

  /** This text with every position and size multiplied by [scale], as a different density does. */
  private operator fun TextAspect.times(scale: Float) =
    copy(
      bounds = bounds * scale,
      firstBaseline = firstBaseline * scale,
      lastBaseline = lastBaseline * scale,
      style = style?.let { it.copy(fontSize = it.fontSize * scale) },
    )

  /** [aspect] with an ellipsized line, whose right end capture declares. */
  private fun ellipsized(aspect: TextAspect) =
    aspect.copy(ellipsized = true, unobservable = setOf(TextDimension.RIGHT))

  private fun hint(content: String, top: Float) =
    HintAspect(
      NodeId("$content@$top"),
      PxRect(0f, top, 100f, top + 14f),
      "test",
      content,
      lineCount = 1,
      firstBaseline = top + 14f,
      lastBaseline = top + 14f,
      STYLE,
    )

  /** This hint with every position and size multiplied by [scale], as a different density does. */
  private operator fun HintAspect.times(scale: Float) =
    copy(
      bounds = bounds * scale,
      firstBaseline = firstBaseline * scale,
      lastBaseline = lastBaseline * scale,
      style = style?.let { it.copy(fontSize = it.fontSize * scale) },
    )

  /** A 48 x 48 px image at [top]. */
  private fun image(fingerprint: String, top: Float) =
    ImageAspect(
      NodeId("image@$top"),
      PxRect(0f, top, 48f, top + 48f),
      "test",
      ImageFingerprint(fingerprint),
    )

  /** A 48 x 48 px drawable at [top]. */
  private fun drawable(fingerprint: String, top: Float) =
    DrawableAspect(
      NodeId("drawable@$top"),
      PxRect(0f, top, 48f, top + 48f),
      "test",
      ImageFingerprint(fingerprint),
    )

  private fun unverified(reason: String, top: Float) =
    UnverifiedAspect(NodeId(reason), PxRect(0f, top, 100f, top + 20f), "test", reason)

  private fun a11yNode(
    id: String,
    compose: Boolean = false,
    text: String? = null,
    clickable: Boolean = false,
  ) =
    A11yNode(
      nodeId = NodeId(id),
      bounds = PxRect(0f, 0f, 10f, 10f),
      provenance = "node $id",
      compose = compose,
      text = text,
      clickable = clickable,
    )

  private fun captureWithState(state: ScreenState): CaptureResult =
    CaptureResult(
      DENSITY,
      CONDITIONS,
      state,
      probed = ProbedState(state, emptyList(), null, restored = true),
    )

  @Test
  fun offModeIgnoresSnapshot() {
    val a11yL =
      AccessibilitySnapshot(
        listOf(
          A11yNode(NodeId("0/1"), PxRect(0f, 0f, 10f, 10f), "view", text = "Save", clickable = true)
        )
      )
    val a11yM =
      AccessibilitySnapshot(
        listOf(
          A11yNode(
            NodeId("c/1"),
            PxRect(0f, 0f, 10f, 10f),
            "compose",
            compose = true,
            text = "Seek",
            clickable = true,
          )
        )
      )
    val leg = captureWithState(ScreenState(listOf(text("Title", 0f)), accessibility = a11yL))
    val mig = captureWithState(ScreenState(listOf(text("Title", 0f)), accessibility = a11yM))

    val legNoA11y = captureWithState(ScreenState(listOf(text("Title", 0f))))
    val migNoA11y = captureWithState(ScreenState(listOf(text("Title", 0f))))

    val report = Diff.diff(leg, mig)
    val reportNoA11y = Diff.diff(legNoA11y, migNoA11y)

    assertThat(report.verdict).isEqualTo(MATCHED)
    assertThat(report.accessibility).isEmpty()
    assertThat(report.selectors).isEmpty()
    assertThat(ReportText.summary(report)).isEqualTo(ReportText.summary(reportNoA11y))
  }

  @Test
  fun reportModeDoesNotDecide() {
    val a11yL =
      AccessibilitySnapshot(
        listOf(
          A11yNode(NodeId("0/1"), PxRect(0f, 0f, 10f, 10f), "view", text = "Save", clickable = true)
        )
      )
    val a11yM =
      AccessibilitySnapshot(
        listOf(
          A11yNode(
            NodeId("c/1"),
            PxRect(0f, 0f, 10f, 10f),
            "compose",
            compose = true,
            text = "Seek",
            clickable = true,
          )
        )
      )
    val leg = captureWithState(ScreenState(listOf(text("Title", 0f)), accessibility = a11yL))
    val mig = captureWithState(ScreenState(listOf(text("Title", 0f)), accessibility = a11yM))

    val config = DiffConfig(accessibility = DiffConfig.Mode.REPORT)
    val report = Diff.diff(leg, mig, config = config)
    assertThat(report.verdict).isEqualTo(MATCHED)
    assertThat(report.accessibility).isEmpty()
    assertThat(report.accessibilityReportOnly).isNotEmpty()
  }

  @Test
  fun strictModeDecides() {
    val a11yL =
      AccessibilitySnapshot(
        listOf(
          A11yNode(NodeId("0/1"), PxRect(0f, 0f, 10f, 10f), "view", text = "Save", clickable = true)
        )
      )
    val a11yM =
      AccessibilitySnapshot(
        listOf(
          A11yNode(
            NodeId("c/1"),
            PxRect(0f, 0f, 10f, 10f),
            "compose",
            compose = true,
            text = "Seek",
            clickable = true,
          )
        )
      )
    val leg = captureWithState(ScreenState(listOf(text("Title", 0f)), accessibility = a11yL))
    val mig = captureWithState(ScreenState(listOf(text("Title", 0f)), accessibility = a11yM))

    val config = DiffConfig(accessibility = DiffConfig.Mode.STRICT)
    val report = Diff.diff(leg, mig, config = config)
    assertThat(report.verdict).isEqualTo(UNMATCHED)
    assertThat(report.verdict(Category.COMPONENT)).isEqualTo(MATCHED)
    assertThat(report.verdict(Category.ACCESSIBILITY)).isEqualTo(UNMATCHED)
    assertThat(report.accessibility).isNotEmpty()
  }

  @Test
  fun strictTouchTargetNeverDecides() {
    // Touch regions (left, top, right, bottom in px) at DENSITY 2: 48 dp and 32 dp squares.
    val touch48 = PxRect(0f, 0f, 96f, 96f)
    val touch32 = PxRect(0f, 0f, 64f, 64f)
    val node48 = a11yNode("0/1", clickable = true, text = "Btn")
    val node32 = a11yNode("c/1", compose = true, clickable = true, text = "Btn")
    val leg =
      captureWithState(
        ScreenState(
          listOf(
            AffordanceAspect(
              NodeId("0/1"),
              touch48,
              "view",
              emptySet(),
              enabled = true,
              checked = null,
            )
          ),
          listOf(CaptureNode(NodeId("0/1"), null, touch48)),
          accessibility = AccessibilitySnapshot(listOf(node48)),
        )
      )
    val mig =
      captureWithState(
        ScreenState(
          listOf(
            AffordanceAspect(
              NodeId("c/1"),
              touch32,
              "compose",
              emptySet(),
              enabled = true,
              checked = null,
            )
          ),
          listOf(CaptureNode(NodeId("c/1"), null, touch32)),
          accessibility = AccessibilitySnapshot(listOf(node32)),
        )
      )

    val config = DiffConfig(accessibility = DiffConfig.Mode.STRICT)
    val report = Diff.diff(leg, mig, config = config)
    assertThat(report.verdict).isEqualTo(MATCHED)
    assertThat(report.accessibility).hasSize(1)
    assertThat(report.accessibility.single().verdict).isEqualTo(MATCHED)
    assertThat(report.accessibilityReportOnly).hasSize(1)
    assertThat(report.accessibilityReportOnly.single().checks.single().dimension)
      .isEqualTo(AccessibilityDiff.TOUCH_TARGET)
  }

  @Test
  fun strictProbedStateCompared() {
    val a11yL =
      AccessibilitySnapshot(
        listOf(
          A11yNode(NodeId("0/1"), PxRect(0f, 0f, 10f, 10f), "view", text = "Save", clickable = true)
        )
      )
    val a11yM =
      AccessibilitySnapshot(
        listOf(
          A11yNode(
            NodeId("c/1"),
            PxRect(0f, 0f, 10f, 10f),
            "compose",
            compose = true,
            text = "Seek",
            clickable = true,
          )
        )
      )
    val legState = ScreenState(listOf(text("Title", 0f)))
    val legProbed = ScreenState(listOf(text("Title", 0f)), accessibility = a11yL)
    val migState = ScreenState(listOf(text("Title", 0f)))
    val migProbed = ScreenState(listOf(text("Title", 0f)), accessibility = a11yM)
    val fields = listOf(ProbedField(NodeId("0/1"), "probe", true))

    val leg =
      CaptureResult(
        DENSITY,
        CONDITIONS,
        legState,
        probed = ProbedState(legProbed, fields, null, true),
      )
    val mig =
      CaptureResult(
        DENSITY,
        CONDITIONS,
        migState,
        probed = ProbedState(migProbed, fields, null, true),
      )

    val config = DiffConfig(accessibility = DiffConfig.Mode.STRICT)
    val report = Diff.diff(leg, mig, config = config)
    assertThat(report.verdict).isEqualTo(UNMATCHED)
    assertThat(report.probedAccessibility).isNotEmpty()
  }

  @Test
  fun exclusionSkipsAccessibilityInHonoredRegion() {
    val a11yL =
      AccessibilitySnapshot(
        listOf(
          A11yNode(NodeId("0/1"), PxRect(0f, 0f, 10f, 10f), "view", text = "Save", clickable = true)
        )
      )
    val a11yM =
      AccessibilitySnapshot(
        listOf(
          A11yNode(
            NodeId("c/1"),
            PxRect(0f, 0f, 10f, 10f),
            "compose",
            compose = true,
            text = "Seek",
            clickable = true,
          )
        )
      )
    val exclL =
      ExcludedRegionAspect(
        NodeId("0/1"),
        PxRect(0f, 0f, 20f, 20f),
        "excl",
        ExcludedRegionAspect.DeclaredBy.CLASS,
        "com.example.Widget",
        Skip.ALL,
      )
    val exclM =
      ExcludedRegionAspect(
        NodeId("c/1"),
        PxRect(0f, 0f, 20f, 20f),
        "excl",
        ExcludedRegionAspect.DeclaredBy.CLASS,
        "com.example.Widget",
        Skip.ALL,
      )

    val leg =
      captureWithState(
        ScreenState(
          listOf(text("Title", 0f), exclL),
          listOf(CaptureNode(NodeId("0/1"), null, PxRect(0f, 0f, 10f, 10f))),
          accessibility = a11yL,
        )
      )
    val mig =
      captureWithState(
        ScreenState(
          listOf(text("Title", 0f), exclM),
          listOf(CaptureNode(NodeId("c/1"), null, PxRect(0f, 0f, 10f, 10f))),
          accessibility = a11yM,
        )
      )

    val config = DiffConfig(accessibility = DiffConfig.Mode.STRICT)
    val report = Diff.diff(leg, mig, config = config)
    assertThat(report.verdict).isEqualTo(MATCHED)
  }

  @Test
  fun strictWithoutSnapshotIsUnverified() {
    val leg = captureWithState(ScreenState(listOf(text("Title", 0f))))
    val mig = captureWithState(ScreenState(listOf(text("Title", 0f))))

    val config = DiffConfig(accessibility = DiffConfig.Mode.STRICT)
    val report = Diff.diff(leg, mig, config = config)
    assertThat(report.verdict).isEqualTo(UNVERIFIED)
    assertThat(
        report.screenChecks.any {
          it.dimension == AccessibilityDiff.CAPTURE && it.verdict == UNVERIFIED
        }
      )
      .isTrue()
  }

  @Test
  fun composeToComposeDrawableAlternative_twoVsOneConsolidationMatches() {
    val bounds = PxRect(0f, 0f, 600f, 400f)
    val bg = drawable("c/1", bounds, BLUE_BODY, BLUE_PERIM)
    val border = drawable("c/1", bounds, RED_BORDER_BODY, RED_PERIM)
    val composite = drawable("c/1", bounds, BLUE_BODY, RED_PERIM)
    val unified = drawable("c/1", bounds, BLUE_BODY, RED_PERIM)

    val leg =
      composeCapture(
        ScreenState(
          aspects = listOf(bg, border),
          drawableAlternatives = listOf(DrawableAlternative(listOf(0, 1), composite)),
        )
      )
    val mig = composeCapture(ScreenState(aspects = listOf(unified)))

    val report = Diff.diff(leg, mig)
    assertThat(report.verdict).isEqualTo(MATCHED)
    assertThat(report.findings).hasSize(1)
  }

  @Test
  fun composeToComposeDrawableAlternative_oneVsTwoSplitMatches() {
    val bounds = PxRect(0f, 0f, 600f, 400f)
    val unified = drawable("c/1", bounds, BLUE_BODY, RED_PERIM)
    val bg = drawable("c/1", bounds, BLUE_BODY, BLUE_PERIM)
    val border = drawable("c/1", bounds, RED_BORDER_BODY, RED_PERIM)
    val composite = drawable("c/1", bounds, BLUE_BODY, RED_PERIM)

    val leg = composeCapture(ScreenState(aspects = listOf(unified)))
    val mig =
      composeCapture(
        ScreenState(
          aspects = listOf(bg, border),
          drawableAlternatives = listOf(DrawableAlternative(listOf(0, 1), composite)),
        )
      )

    val report = Diff.diff(leg, mig)
    assertThat(report.verdict).isEqualTo(MATCHED)
    assertThat(report.findings).hasSize(1)
  }

  @Test
  fun composeToComposeDrawableAlternative_twoVsTwoUnchangedStaysOneToOneMatched() {
    val bounds = PxRect(0f, 0f, 600f, 400f)
    val legBg = drawable("c/1", bounds, BLUE_BODY, BLUE_PERIM)
    val legBorder = drawable("c/1", bounds, RED_BORDER_BODY, RED_PERIM)
    val legComposite = drawable("c/1", bounds, BLUE_BODY, RED_PERIM)
    val migBg = drawable("c/1", bounds, BLUE_BODY, BLUE_PERIM)
    val migBorder = drawable("c/1", bounds, RED_BORDER_BODY, RED_PERIM)
    val migComposite = drawable("c/1", bounds, BLUE_BODY, RED_PERIM)

    val leg =
      composeCapture(
        ScreenState(
          aspects = listOf(legBg, legBorder),
          drawableAlternatives = listOf(DrawableAlternative(listOf(0, 1), legComposite)),
        )
      )
    val mig =
      composeCapture(
        ScreenState(
          aspects = listOf(migBg, migBorder),
          drawableAlternatives = listOf(DrawableAlternative(listOf(0, 1), migComposite)),
        )
      )

    val report = Diff.diff(leg, mig)
    assertThat(report.verdict).isEqualTo(MATCHED)
    assertThat(report.findings).hasSize(2)
  }

  @Test
  fun composeToComposeDrawableAlternative_borderDeletedMutantIsUnmatchedMissing() {
    val bounds = PxRect(0f, 0f, 600f, 400f)
    val bg = drawable("c/1", bounds, BLUE_BODY, BLUE_PERIM)
    val border = drawable("c/1", bounds, RED_BORDER_BODY, RED_PERIM)
    val composite = drawable("c/1", bounds, BLUE_BODY, RED_PERIM)
    val bgOnly = drawable("c/1", bounds, BLUE_BODY, BLUE_PERIM)

    val leg =
      composeCapture(
        ScreenState(
          aspects = listOf(bg, border),
          drawableAlternatives = listOf(DrawableAlternative(listOf(0, 1), composite)),
        )
      )
    val mig = composeCapture(ScreenState(aspects = listOf(bgOnly)))

    val report = Diff.diff(leg, mig)
    assertThat(report.verdict).isEqualTo(UNMATCHED)
    assertThat(
        report.findings.any { f ->
          f.checks.any { it.dimension == Finding.MISSING && it.verdict == UNMATCHED }
        }
      )
      .isTrue()
  }

  @Test
  fun composeToComposeDrawable_perimeterOnlyMutantOnOneVsOneIsUnmatched() {
    val bounds = PxRect(0f, 0f, 600f, 400f)
    val withRedBorder = drawable("c/1", bounds, BLUE_BODY, RED_PERIM)
    val withGreenBorder = drawable("c/1", bounds, BLUE_BODY, GREEN_PERIM)

    val leg = composeCapture(ScreenState(aspects = listOf(withRedBorder)))
    val mig = composeCapture(ScreenState(aspects = listOf(withGreenBorder)))

    val report = Diff.diff(leg, mig)
    assertThat(report.verdict).isEqualTo(UNMATCHED)
    val finding = report.findings.single()
    assertThat(finding.checks.single { it.dimension == ImageDiff.FINGERPRINT }.verdict)
      .isEqualTo(MATCHED)
    assertThat(finding.checks.single { it.dimension == ImageDiff.PERIMETER_FINGERPRINT }.verdict)
      .isEqualTo(UNMATCHED)
  }

  @Test
  fun composeToComposeDrawableAlternative_wrongColorAndShiftedBoundsMutantsAreUnmatched() {
    val bounds = PxRect(0f, 0f, 600f, 400f)
    val bg = drawable("c/1", bounds, BLUE_BODY, BLUE_PERIM)
    val border = drawable("c/1", bounds, RED_BORDER_BODY, RED_PERIM)
    val composite = drawable("c/1", bounds, BLUE_BODY, RED_PERIM)
    val leg =
      composeCapture(
        ScreenState(
          aspects = listOf(bg, border),
          drawableAlternatives = listOf(DrawableAlternative(listOf(0, 1), composite)),
        )
      )

    // Wrong border color in single unified drawable.
    val wrongColor =
      composeCapture(ScreenState(aspects = listOf(drawable("c/1", bounds, BLUE_BODY, GREEN_PERIM))))
    assertThat(Diff.diff(leg, wrongColor).verdict).isEqualTo(UNMATCHED)

    // Shifted bounds in single unified drawable.
    val shiftedBounds = PxRect(100f, 0f, 700f, 400f)
    val shifted =
      composeCapture(
        ScreenState(aspects = listOf(drawable("c/1", shiftedBounds, BLUE_BODY, RED_PERIM)))
      )
    val shiftedReport = Diff.diff(leg, shifted)
    assertThat(shiftedReport.verdict).isEqualTo(UNMATCHED)
    assertThat(
        shiftedReport.findings.single().checks.any {
          it.dimension == "left" && it.verdict == UNMATCHED
        }
      )
      .isTrue()
  }

  @Test
  fun composeToComposeDrawable_honoredExclusionWithPerimeterFingerprintDoesNotCrash() {
    val bounds = PxRect(0f, 0f, 600f, 400f)
    val excl =
      ExcludedRegionAspect(
        NodeId("c/1"),
        bounds,
        "excluded",
        ExcludedRegionAspect.DeclaredBy.MARKER,
        null,
        Skip.CONTENT,
      )
    val node = CaptureNode(NodeId("c/1"), null, bounds)
    val leg =
      composeCapture(
        ScreenState(
          aspects = listOf(excl, drawable("c/1", bounds, BLUE_BODY, RED_PERIM)),
          nodes = listOf(node),
        )
      )
    val mig =
      composeCapture(
        ScreenState(
          aspects = listOf(excl, drawable("c/1", bounds, BLUE_BODY, GREEN_PERIM)),
          nodes = listOf(node),
        )
      )

    val report = Diff.diff(leg, mig)
    assertThat(report.verdict).isEqualTo(MATCHED)
  }

  @Test
  fun composeToComposeDrawableAlternative_duplicateIdenticalDrawablesTrackByIndex() {
    // Two identical cards on legacy (indices 0,1 and 2,3); migrated consolidates card 2 into a
    // single unified drawable while leaving card 1 split. Even with identical values/references,
    // index-based tracking matches card 1 1:1 and card 2 via OR-alternative.
    val bounds = PxRect(0f, 0f, 600f, 400f)
    val bg = drawable("c/1", bounds, BLUE_BODY, BLUE_PERIM)
    val border = drawable("c/1", bounds, RED_BORDER_BODY, RED_PERIM)
    val composite = drawable("c/1", bounds, BLUE_BODY, RED_PERIM)
    val unified = drawable("c/1", bounds, BLUE_BODY, RED_PERIM)

    val leg =
      composeCapture(
        ScreenState(
          aspects = listOf(bg, border, bg, border),
          drawableAlternatives =
            listOf(
              DrawableAlternative(listOf(0, 1), composite),
              DrawableAlternative(listOf(2, 3), composite),
            ),
        )
      )
    val mig =
      composeCapture(
        ScreenState(
          aspects = listOf(bg, border, unified),
          drawableAlternatives = listOf(DrawableAlternative(listOf(0, 1), composite)),
        )
      )

    val report = Diff.diff(leg, mig)
    assertThat(report.verdict).isEqualTo(MATCHED)
    assertThat(report.findings).hasSize(3)
  }

  @Test
  fun composeToCompose_hybridViewOriginChangesStayReportOnlyWhileComposeOriginDecides() {
    val viewBox = PxRect(0f, 0f, 200f, 60f)
    val embeddedBox = PxRect(0f, 70f, 200f, 130f)
    val hostBox = PxRect(0f, 140f, 200f, 300f)
    val composeBox = PxRect(0f, 150f, 200f, 210f)
    val click = setOf(AffordanceAspect.Action.CLICK)
    val longClick = setOf(AffordanceAspect.Action.CLICK, AffordanceAspect.Action.LONG_CLICK)
    val nodes =
      listOf(
        CaptureNode(NodeId("v/1"), null, viewBox, origin = NodeOrigin.VIEW),
        CaptureNode(NodeId("v/host"), null, hostBox, origin = NodeOrigin.HOST),
        CaptureNode(NodeId("c/1"), NodeId("v/host"), composeBox, origin = NodeOrigin.COMPOSE),
        CaptureNode(NodeId("c/2"), NodeId("v/host"), embeddedBox, origin = NodeOrigin.COMPOSE),
        CaptureNode(NodeId("c/2/e"), NodeId("c/2"), embeddedBox, origin = NodeOrigin.EMBEDDED_VIEW),
      )

    fun state(
      viewBg: String = STAR,
      viewActions: Set<AffordanceAspect.Action> = click,
      viewDesc: String = "View label",
      viewText: String = "View title",
      embeddedBg: String = STAR,
      embeddedDesc: String = "Embedded label",
      embeddedImage: String = STAR,
      hostBg: String = STAR,
      composeBg: String = BLUE_BODY,
      composeActions: Set<AffordanceAspect.Action> = click,
      composeDesc: String = "Compose label",
    ): CaptureResult =
      composeCapture(
        ScreenState(
          aspects =
            listOf(
              text(viewText, 0f).copy(nodeId = NodeId("v/1")),
              DrawableAspect(NodeId("v/1"), viewBox, "view", ImageFingerprint(viewBg)),
              AffordanceAspect(NodeId("v/1"), viewBox, "view", viewActions, true, null),
              ContentDescriptionAspect(NodeId("v/1"), viewBox, "view", viewDesc),
              ImageAspect(
                NodeId("c/2/e"),
                embeddedBox,
                "embedded",
                ImageFingerprint(embeddedImage),
              ),
              DrawableAspect(
                NodeId("c/2/e"),
                embeddedBox,
                "embedded",
                ImageFingerprint(embeddedBg),
              ),
              ContentDescriptionAspect(NodeId("c/2/e"), embeddedBox, "embedded", embeddedDesc),
              DrawableAspect(NodeId("v/host"), hostBox, "host", ImageFingerprint(hostBg)),
              drawable("c/1", composeBox, composeBg, RED_PERIM),
              AffordanceAspect(NodeId("c/1"), composeBox, "compose", composeActions, true, null),
              ContentDescriptionAspect(NodeId("c/1"), composeBox, "compose", composeDesc),
            ),
          nodes = nodes,
        )
      )

    val base = state()

    // Changing View, embedded View, and Host drawables, affordances, and descriptions stays
    // report-only (MATCHED developerVerdict).
    val viewOnlyChanges =
      Diff.diff(
        base,
        state(
          viewBg = HEART,
          viewActions = longClick,
          viewDesc = "Changed View label",
          embeddedBg = HEART,
          embeddedDesc = "Changed embedded label",
          hostBg = HEART,
        ),
      )
    assertThat(viewOnlyChanges.developerVerdict).isEqualTo(MATCHED)
    assertThat(viewOnlyChanges.verdict).isEqualTo(MATCHED)
    assertThat(viewOnlyChanges.unpairedDrawables).hasSize(6)
    assertThat(summary(viewOnlyChanges.affordances)).containsExactly("UNMATCHED actions")
    assertThat(summary(viewOnlyChanges.descriptions))
      .containsExactly(
        "UNMATCHED ${ContentDescriptionDiff.DESCRIPTION}",
        "UNMATCHED ${ContentDescriptionDiff.DESCRIPTION}",
      )

    // Core View aspects (text and image) still decide!
    val viewTextChanged = Diff.diff(base, state(viewText = "Broken View title"))
    assertThat(viewTextChanged.developerVerdict).isEqualTo(UNMATCHED)
    val embeddedImageChanged = Diff.diff(base, state(embeddedImage = HEART))
    assertThat(embeddedImageChanged.developerVerdict).isEqualTo(UNMATCHED)

    // Compose-origin drawable, affordance, and description changes still decide!
    assertThat(Diff.diff(base, state(composeBg = HEART)).developerVerdict).isEqualTo(UNMATCHED)
    assertThat(Diff.diff(base, state(composeActions = longClick)).developerVerdict)
      .isEqualTo(UNMATCHED)
    assertThat(Diff.diff(base, state(composeDesc = "Changed Compose")).developerVerdict)
      .isEqualTo(UNMATCHED)
  }

  @Test
  fun composeToCompose_hybridDrawableAlternativeIndicesSurvivePrecedingViewDrawables() {
    val decorBounds = PxRect(0f, 0f, 800f, 1600f)
    val embeddedBounds = PxRect(0f, 420f, 400f, 520f)
    val cardBounds = PxRect(0f, 0f, 600f, 400f)
    val nodes =
      listOf(
        CaptureNode(NodeId("0"), null, decorBounds, origin = NodeOrigin.VIEW),
        CaptureNode(NodeId("c/1"), NodeId("0"), cardBounds, origin = NodeOrigin.COMPOSE),
        CaptureNode(NodeId("c/2"), NodeId("0"), embeddedBounds, origin = NodeOrigin.COMPOSE),
        CaptureNode(
          NodeId("c/2/e"),
          NodeId("c/2"),
          embeddedBounds,
          origin = NodeOrigin.EMBEDDED_VIEW,
        ),
      )
    val decorBgLegacy = DrawableAspect(NodeId("0"), decorBounds, "view 0", ImageFingerprint(STAR))
    val decorBgMigrated =
      DrawableAspect(NodeId("0"), decorBounds, "view 0", ImageFingerprint(HEART))
    val embeddedBg =
      DrawableAspect(NodeId("c/2/e"), embeddedBounds, "embedded", ImageFingerprint(STAR))
    val interopHostDraw =
      DrawableAspect(NodeId("c/2"), embeddedBounds, "compose c/2", ImageFingerprint(STAR))
    val bg = drawable("c/1", cardBounds, BLUE_BODY, BLUE_PERIM)
    val border = drawable("c/1", cardBounds, RED_BORDER_BODY, RED_PERIM)
    val composite = drawable("c/1", cardBounds, BLUE_BODY, RED_PERIM)
    val unified = drawable("c/1", cardBounds, BLUE_BODY, RED_PERIM)

    // Indices 0..2 are View / AndroidView-host drawables; Compose OR-alternative members are at
    // indices 3, 4.
    val leg =
      composeCapture(
        ScreenState(
          aspects = listOf(decorBgLegacy, embeddedBg, interopHostDraw, bg, border),
          nodes = nodes,
          drawableAlternatives = listOf(DrawableAlternative(listOf(3, 4), composite)),
        )
      )
    val mig = composeCapture(ScreenState(aspects = listOf(decorBgMigrated, unified), nodes = nodes))

    val matched = Diff.diff(leg, mig)
    assertThat(matched.developerVerdict).isEqualTo(MATCHED)
    assertThat(matched.verdict).isEqualTo(MATCHED)
    assertThat(matched.findings).hasSize(1)
    assertThat(matched.unpairedDrawables).hasSize(4)

    // Mutant dropping the Compose border still fails even with preceding View drawables.
    val droppedBorder =
      composeCapture(
        ScreenState(
          aspects = listOf(decorBgMigrated, drawable("c/1", cardBounds, BLUE_BODY, BLUE_PERIM)),
          nodes = nodes,
        )
      )
    assertThat(Diff.diff(leg, droppedBorder).developerVerdict).isEqualTo(UNMATCHED)
  }

  @Test
  fun composeToCompose_mergedSemanticsConcatenatesCustomActions() {
    val box = PxRect(0f, 0f, 300f, 80f)
    val unsplit =
      composeCapture(
        ScreenState(
          aspects =
            listOf(
              SemanticsAspect(
                NodeId("c/1"),
                box,
                "row",
                actions = listOf("OnClick"),
                customActions = listOf("Move up", "Move down"),
                mergesDescendants = true,
              )
            ),
          nodes = listOf(CaptureNode(NodeId("c/1"), null, box, origin = NodeOrigin.COMPOSE)),
        )
      )
    val validSplit =
      composeCapture(
        ScreenState(
          aspects =
            listOf(
              SemanticsAspect(
                NodeId("c/1"),
                box,
                "row",
                actions = listOf("OnClick"),
                customActions = listOf("Move up"),
                mergesDescendants = true,
              ),
              SemanticsAspect(
                NodeId("c/2"),
                box,
                "child",
                customActions = listOf("Move down"),
                mergesDescendants = false,
              ),
            ),
          nodes =
            listOf(
              CaptureNode(NodeId("c/1"), null, box, origin = NodeOrigin.COMPOSE),
              CaptureNode(NodeId("c/2"), NodeId("c/1"), box, origin = NodeOrigin.COMPOSE),
            ),
        )
      )
    val extraChildActionMutant =
      composeCapture(
        ScreenState(
          aspects =
            listOf(
              SemanticsAspect(
                NodeId("c/1"),
                box,
                "row",
                actions = listOf("OnClick"),
                customActions = listOf("Move up"),
                mergesDescendants = true,
              ),
              SemanticsAspect(
                NodeId("c/2"),
                box,
                "child",
                customActions = listOf("Move down", "Delete"),
                mergesDescendants = false,
              ),
            ),
          nodes =
            listOf(
              CaptureNode(NodeId("c/1"), null, box, origin = NodeOrigin.COMPOSE),
              CaptureNode(NodeId("c/2"), NodeId("c/1"), box, origin = NodeOrigin.COMPOSE),
            ),
        )
      )

    assertThat(Diff.diff(unsplit, validSplit).developerVerdict).isEqualTo(MATCHED)
    assertThat(Diff.diff(validSplit, unsplit).developerVerdict).isEqualTo(MATCHED)
    assertThat(Diff.diff(unsplit, extraChildActionMutant).developerVerdict).isEqualTo(UNMATCHED)
  }

  private fun drawable(
    nodeId: String,
    bounds: PxRect,
    bodyHex: String,
    perimeterHex: String,
  ): DrawableAspect =
    DrawableAspect(
      NodeId(nodeId),
      bounds,
      "compose $nodeId",
      ImageFingerprint(bodyHex),
      opacity = 1f,
      perimeterFingerprint = PerimeterFingerprint(perimeterHex),
    )

  private fun composeCapture(state: ScreenState): CaptureResult =
    captureWithState(state).copy(comparison = Comparison.COMPOSE_TO_COMPOSE)

  private companion object {
    /** The ellipsis that the toolkits draw where they cut a line. */
    const val ELLIPSIS = "\u2026"

    const val DENSITY = 2f
    val CONDITIONS = TestCaptureConditions.CONDITIONS.copy(timeZone = "UTC", locales = "en-US")
    val STAR = "f000".repeat(18) + "0000".repeat(18)
    val HEART = "0000".repeat(18) + "f000".repeat(18)
    val BLUE_BODY = "f00f".repeat(36)
    val RED_BORDER_BODY = "ff00".repeat(6) + "0000".repeat(24) + "ff00".repeat(6)
    val BLUE_PERIM = "f00f".repeat(24)
    val RED_PERIM = "ff00".repeat(24)
    val GREEN_PERIM = "f0f0".repeat(24)
    val CONDITIONS_MATCHED =
      listOf(
        Check(Diff.DENSITY, MATCHED, "2.0", "2.0"),
        Check(Diff.SCREEN_WIDTH, MATCHED, "400", "400"),
        Check(Diff.SCREEN_HEIGHT, MATCHED, "800", "800"),
        Check(Diff.FONT_SCALE, MATCHED, "1.0", "1.0"),
        Check(Diff.LAYOUT_DIRECTION, MATCHED, "LTR", "LTR"),
        Check(Diff.NIGHT_MODE, MATCHED, "false", "false"),
        Check(Diff.WINDOW_PLACEMENT, MATCHED, "false", "false"),
        Check(Diff.STRICT_MODE, MATCHED, "false", "false"),
        Check(Diff.TIME_ZONE, MATCHED, "UTC", "UTC"),
        Check(Diff.LOCALES, MATCHED, "en-US", "en-US"),
      )
    val STYLE =
      TextStyle(color = Argb(0xFF000000.toInt()), fontSize = 14f, fontWeight = 400, italic = false)
  }
}
