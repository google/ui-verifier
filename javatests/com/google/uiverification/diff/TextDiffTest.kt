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
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.HintAspect
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TextContentAspect
import com.google.uiverification.aspect.TextDimension
import com.google.uiverification.aspect.TextStyle
import com.google.uiverification.aspect.TextStyleRun
import com.google.uiverification.diff.Verdict.MATCHED
import com.google.uiverification.diff.Verdict.UNMATCHED
import com.google.uiverification.diff.Verdict.UNOBSERVABLE
import com.google.uiverification.diff.Verdict.UNVERIFIED
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class TextDiffTest {

  @Test
  fun identicalText_matchesOnEveryDimension() {
    val finding = TextDiff.compare(text(), text(), TOLERANCES)

    assertThat(finding.verdict).isEqualTo(MATCHED)
    assertThat(finding.checks.map { it.dimension })
      .containsExactly(
        "text",
        "line count",
        "left",
        "right",
        "first baseline",
        "last baseline",
        "color",
        "font size",
        "font weight",
        "italic",
        "opacity",
      )
      .inOrder()
  }

  @Test
  fun anotherOpacity_isAStyleDifference() {
    val finding = TextDiff.compare(text(opacity = 0.5f), text(), TOLERANCES)

    assertThat(finding.checks.filter { it.verdict != MATCHED })
      .containsExactly(Check("opacity", UNMATCHED, "0.5", "1.0", Category.STYLE))
  }

  /** Opacities that round to the same of the 256 alpha levels draw the same pixels. */
  @Test
  fun opacitiesOfOneAlphaLevel_match() {
    val finding = TextDiff.compare(text(opacity = 0.5f), text(opacity = 0.501f), TOLERANCES)
    val nextLevel = TextDiff.compare(text(opacity = 0.5f), text(opacity = 0.505f), TOLERANCES)

    assertThat(finding.verdict).isEqualTo(MATCHED)
    assertThat(unmatched(nextLevel)).containsExactly("opacity")
  }

  /** An opacity that capture cannot read is not compared, on either side. */
  @Test
  fun anUnobservableOpacity_isNotCompared() {
    val unknown = text(opacity = null)

    for (finding in
      listOf(
        TextDiff.compare(text(opacity = 0.5f), unknown, TOLERANCES),
        TextDiff.compare(unknown, text(opacity = 0.5f), TOLERANCES),
      )) {
      assertThat(finding.verdict).isEqualTo(MATCHED)
      assertThat(finding.checks.map { it.dimension }).doesNotContain("opacity")
    }
  }

  /** A hint has no opacity, so a text paired with a hint is not compared on it. */
  @Test
  fun aTextAgainstAHint_isNotComparedOnOpacity() {
    val finding = TextDiff.compare(text(content = "Search", opacity = 0.5f), hint(), TOLERANCES)

    assertThat(finding.checks.map { it.dimension }).doesNotContain("opacity")
  }

  @Test
  fun shiftByTheTolerance_matches() {
    val finding = TextDiff.compare(text(), text(dx = 2f, dy = -2f), TOLERANCES)

    assertThat(finding.verdict).isEqualTo(MATCHED)
  }

  @Test
  fun verticalShift_isUnmatchedOnTheBaselines() {
    val finding = TextDiff.compare(text(), text(dy = 2.25f), TOLERANCES)

    assertThat(unmatched(finding)).containsExactly("first baseline", "last baseline")
  }

  @Test
  fun horizontalShift_isUnmatchedOnTheEnds() {
    val finding = TextDiff.compare(text(), text(dx = 3f), TOLERANCES)

    assertThat(unmatched(finding)).containsExactly("left", "right")
  }

  @Test
  fun changedTextAndLineCount_areUnmatched() {
    assertThat(unmatched(TextDiff.compare(text(), text(content = "Bye"), TOLERANCES)))
      .containsExactly("text")
    assertThat(unmatched(TextDiff.compare(text(), text(lineCount = 2), TOLERANCES)))
      .containsExactly("line count")
  }

  @Test
  fun eachStyleDifference_isUnmatched() {
    val other = TextStyle(color = RED, fontSize = 18f, fontWeight = 700, italic = true)

    val finding = TextDiff.compare(text(), text(style = other), TOLERANCES)

    assertThat(finding.checks.filter { it.verdict == UNMATCHED })
      .containsExactly(
        Check("color", UNMATCHED, "#FF000000", "#FFFF0000", Category.STYLE),
        Check("font size", UNMATCHED, "14.0", "18.0", Category.STYLE),
        Check("font weight", UNMATCHED, "400", "700", Category.STYLE),
        Check("italic", UNMATCHED, "false", "true", Category.STYLE),
      )
  }

  @Test
  fun fontSize_differingInItsLastBits_matches() {
    val finding = TextDiff.compare(text(), text(style = STYLE.copy(fontSize = 14.005f)), TOLERANCES)

    assertThat(finding.verdict).isEqualTo(MATCHED)
  }

  /** 3 px, or 8% of the size: 14 px against 17 px is matched, and against 17.1 px it is not. */
  @Test
  fun fontSize_isComparedWithinThreePixelsOrEightPercent() {
    assertThat(
        TextDiff.compare(text(), text(style = STYLE.copy(fontSize = 17f)), TOLERANCES).verdict
      )
      .isEqualTo(MATCHED)
    assertThat(
        unmatched(TextDiff.compare(text(), text(style = STYLE.copy(fontSize = 17.1f)), TOLERANCES))
      )
      .containsExactly("font size")
    val large = STYLE.copy(fontSize = 50f)
    val larger = text(style = STYLE.copy(fontSize = 53.9f))
    assertThat(TextDiff.compare(text(style = large), larger, TOLERANCES).verdict).isEqualTo(MATCHED)
    assertThat(
        unmatched(
          TextDiff.compare(
            text(style = large),
            text(style = large.copy(fontSize = 54.1f)),
            TOLERANCES,
          )
        )
      )
      .containsExactly("font size")
  }

  @Test
  fun tolerances_comeFromTheConfig() {
    val config =
      DiffConfig(positionTolerance = Tolerance(px = 3f), fontSizeTolerance = Tolerance(px = 5f))
    val migrated = text(dx = 3f, dy = -3f, style = STYLE.copy(fontSize = 18f))

    assertThat(TextDiff.compare(text(), migrated, config.at(1f)).verdict).isEqualTo(MATCHED)
    assertThat(unmatched(TextDiff.compare(text(), migrated, TOLERANCES)))
      .containsExactly("left", "right", "first baseline", "last baseline", "font size")
  }

  /**
   * The position tolerance is 2 px or 1 dp: at xxhdpi (3 px per dp) a 3 px shift is matched, and at
   * xhdpi it is not. With a share of the size, a wide text may shift by that share.
   */
  @Test
  fun positionTolerance_scalesWithTheDensityAndTheSize() {
    val shifted = text(dx = 3f)

    assertThat(TextDiff.compare(text(), shifted, DiffConfig().at(3f)).verdict).isEqualTo(MATCHED)
    assertThat(unmatched(TextDiff.compare(text(), shifted, DiffConfig().at(2f))))
      .containsExactly("left", "right")
    // The text is 50 px wide and 14 px high: 10% is 5 px horizontally and 2 px vertically.
    val percent = DiffConfig(positionTolerance = Tolerance(px = 2f, percent = 10f)).at(1f)
    assertThat(TextDiff.compare(text(), text(dx = 5f), percent).verdict).isEqualTo(MATCHED)
    assertThat(unmatched(TextDiff.compare(text(), text(dx = 5f, dy = 3f), percent)))
      .containsExactly("first baseline", "last baseline")
  }

  /**
   * A text whose style capture declares unobservable, such as an expanded `TextInputLayout` label,
   * is matched on everything else, with its style listed as unobservable.
   */
  @Test
  fun declaredUnobservableStyle_isListedAndDoesNotKeepTheTextFromMatching() {
    val label = text(style = null).copy(unobservable = TextDimension.STYLE)

    val finding = TextDiff.compare(label, text(), TOLERANCES)

    assertThat(finding.verdict).isEqualTo(MATCHED)
    assertThat(unobservable(finding)).containsExactly("color", "font size", "font weight", "italic")
    assertThat(finding.checks.single { it.dimension == "font size" })
      .isEqualTo(Check("font size", UNOBSERVABLE, null, "14.0", Category.STYLE))
  }

  /** A declared style hides no difference of position or characters. */
  @Test
  fun declaredUnobservableStyle_mutantsAreUnmatched() {
    val label = text(style = null).copy(unobservable = TextDimension.STYLE)

    assertThat(unmatched(TextDiff.compare(label, text(dy = 3f), TOLERANCES)))
      .containsExactly("first baseline", "last baseline")
    assertThat(unmatched(TextDiff.compare(label, text(content = "Bye"), TOLERANCES)))
      .containsExactly("text")
    assertThat(unmatched(TextDiff.compare(label, text(lineCount = 2), TOLERANCES)))
      .containsExactly("line count")
  }

  /** Only the legacy side's declaration counts: a migrated declaration stays unverified. */
  @Test
  fun declaredUnobservableStyleOnTheMigratedSide_isUnverified() {
    val label = text(style = null).copy(unobservable = TextDimension.STYLE)

    val finding = TextDiff.compare(text(), label, TOLERANCES)

    assertThat(finding.verdict).isEqualTo(UNVERIFIED)
    assertThat(unverified(finding)).containsExactly("color", "font size", "font weight", "italic")
  }

  /** A skipped measurement of a filled label (not declared) stays unverified. */
  @Test
  fun undeclaredMissingBaseline_isUnverified_declaredOne_isUnobservable() {
    val skipped = label(firstBaseline = null)
    val multiLine =
      label(
        firstBaseline = null,
        unobservable = setOf(TextDimension.FIRST_BASELINE, TextDimension.FONT_SIZE),
      )

    assertThat(unverified(TextDiff.compare(skipped, text(content = "Email"), TOLERANCES)))
      .contains("first baseline")
    val finding = TextDiff.compare(multiLine, text(content = "Email"), TOLERANCES)
    assertThat(unobservable(finding))
      .containsAtLeast("first baseline", "font size", "no vertical position compared")
    assertThat(finding.verdict).isEqualTo(MATCHED)
  }

  /**
   * A text that mixes styles has no style to compare on either toolkit: the style is not compared,
   * listed as one unobservable check, and the text matches on its characters and positions.
   */
  @Test
  fun mixedStyleOnEitherSide_isNotComparedAndCanMatch() {
    for (finding in
      listOf(
        TextDiff.compare(text(), text(style = null), TOLERANCES),
        TextDiff.compare(text(style = null), text(), TOLERANCES),
        TextDiff.compare(text(style = null), text(style = null), TOLERANCES),
        TextDiff.compare(hint(style = null), hint(), TOLERANCES),
      )) {
      assertThat(finding.verdict).isEqualTo(MATCHED)
      // The opacity is the node's, not the text's style: two texts compare it whatever their runs.
      assertThat(finding.checks.map { it.dimension }.filter { it != "opacity" })
        .containsExactly(
          "text",
          "line count",
          "left",
          "right",
          "first baseline",
          "last baseline",
          TextDiff.STYLE_NOT_COMPARED,
        )
        .inOrder()
      assertThat(unobservable(finding)).containsExactly(TextDiff.STYLE_NOT_COMPARED)
    }
  }

  @Test
  fun mixedStyle_stillReportsOtherDifferences() {
    assertThat(unmatched(TextDiff.compare(text(), text(content = "Bye", style = null), TOLERANCES)))
      .containsExactly("text")
    assertThat(unmatched(TextDiff.compare(text(style = null), text(dy = 3f), TOLERANCES)))
      .containsExactly("first baseline", "last baseline")
    assertThat(unmatched(TextDiff.compare(text(style = null), text(dx = 3f), TOLERANCES)))
      .containsExactly("left", "right")
  }

  /** The style of a label is also not compared against a text that mixes styles. */
  @Test
  fun mixedStyle_againstALabel_dropsTheLabelsFontSize() {
    val finding = TextDiff.compare(label(), text(style = null), TOLERANCES)

    assertThat(finding.checks.map { it.dimension }).doesNotContain("font size")
    assertThat(unobservable(finding)).contains(TextDiff.STYLE_NOT_COMPARED)
  }

  @Test
  fun styleValuesNotObservedOnEitherSide_areUnverified() {
    val partial = STYLE.copy(color = null, fontWeight = null, italic = null)

    val finding = TextDiff.compare(text(style = partial), text(style = partial), TOLERANCES)

    assertThat(finding.verdict).isEqualTo(UNVERIFIED)
    assertThat(unverified(finding)).containsExactly("color", "font weight", "italic")
  }

  /** docs/TODO.md: an EditText hint and an equivalent placeholder, which is a text in Compose. */
  @Test
  fun hintAndPlaceholderText_matchWhateverTheirKinds() {
    val legacy = hint()

    assertThat(TextDiff.compare(legacy, text(content = "Search"), TOLERANCES).verdict)
      .isEqualTo(MATCHED)
    assertThat(TextDiff.compare(text(content = "Search"), legacy, TOLERANCES).verdict)
      .isEqualTo(MATCHED)
  }

  @Test
  fun placeholderThreePixelsLower_isUnmatchedOnTheBaselines() {
    val finding = TextDiff.compare(hint(), text(content = "Search", dy = 3f), TOLERANCES)

    assertThat(unmatched(finding)).containsExactly("first baseline", "last baseline")
  }

  /**
   * docs/diff.md, "Verdicts": a collapsed label in the filled box whose measurement was skipped (no
   * baseline, no size) against a migrated text five times larger matches on its edge only. What its
   * kind does not have is unobservable; the baseline and size it failed to measure are unverified,
   * and so is the finding, since no vertical position was compared.
   */
  @Test
  fun labelNotMeasured_isUnverifiedForWantOfAVerticalPosition() {
    val label = label(firstBaseline = null)
    val large = text(content = "Email", style = STYLE.copy(fontSize = 70f), dy = 60f)

    val finding = TextDiff.compare(label, large, TOLERANCES)

    assertThat(finding.verdict).isEqualTo(UNVERIFIED)
    assertThat(matched(finding)).containsExactly("text", "left")
    assertThat(unobservable(finding))
      .containsExactly("line count", "right", "last baseline", "color", "font weight", "italic")
    assertThat(unverified(finding))
      .containsExactly("first baseline", "font size", "no vertical position compared")
  }

  /**
   * A collapsed label in the filled box with a measured baseline and size, against the same text,
   * is matched; what its kind does not have is listed as unobservable, with the migrated value.
   */
  @Test
  fun measuredLabel_againstTheSameText_isMatched() {
    val label =
      label(
        firstBaseline = 30.5f,
        firstBaselinePrecisionPx = 1f,
        fontSize = 14.3f,
        fontSizePrecisionPx = 1.2f,
      )

    val finding = TextDiff.compare(label, text(content = "Email"), TOLERANCES)

    assertThat(finding.verdict).isEqualTo(MATCHED)
    assertThat(matched(finding)).containsExactly("text", "left", "first baseline", "font size")
    assertThat(finding.checks.filter { it.verdict == UNOBSERVABLE })
      .containsExactly(
        Check("line count", UNOBSERVABLE, null, "1", Category.STYLE),
        Check("right", UNOBSERVABLE, null, "60.0", Category.STYLE),
        Check("last baseline", UNOBSERVABLE, null, "30.0", Category.STYLE),
        Check("color", UNOBSERVABLE, null, "#FF000000", Category.STYLE),
        Check("font weight", UNOBSERVABLE, null, "400", Category.STYLE),
        Check("italic", UNOBSERVABLE, null, "false", Category.STYLE),
      )
      .inOrder()
  }

  /** Mutants of a matched label stay unmatched; unobservable dimensions hide none of them. */
  @Test
  fun measuredLabel_againstMutants_isUnmatched() {
    val label = label(firstBaseline = 30f, fontSize = 14f)

    assertThat(unmatched(TextDiff.compare(label, text(content = "Email", dy = 3f), TOLERANCES)))
      .containsExactly("first baseline")
    assertThat(unmatched(TextDiff.compare(label, text(content = "Email", dx = 3f), TOLERANCES)))
      .containsExactly("left")
    assertThat(unmatched(TextDiff.compare(label, text(content = "Phone"), TOLERANCES)))
      .containsExactly("text")
    val large = text(content = "Email", style = STYLE.copy(fontSize = 70f))
    assertThat(TextDiff.compare(label, large, TOLERANCES).verdict).isEqualTo(UNMATCHED)
  }

  /**
   * A collapsed label outside the filled box, whose size capture does not observe by design, with
   * its computed baseline: matched, with the font size unobservable.
   */
  @Test
  fun labelWithAnUnobservableSize_isMatchedOnItsBaseline() {
    val label = label(firstBaseline = 30f, unobservable = setOf(TextDimension.FONT_SIZE))

    val finding = TextDiff.compare(label, text(content = "Email"), TOLERANCES)

    assertThat(finding.verdict).isEqualTo(MATCHED)
    assertThat(matched(finding)).containsExactly("text", "left", "first baseline")
    assertThat(unobservable(finding)).contains("font size")
  }

  /**
   * Only the legacy side decides what is unobservable: a migrated label lacks what a legacy text
   * has, which stays unverified. The line top is not listed, since only one side has it.
   */
  @Test
  fun migratedLabel_isUnverifiedOnWhatItLacks() {
    val finding = TextDiff.compare(text(content = "Email"), label(firstBaseline = 30f), TOLERANCES)

    assertThat(finding.verdict).isEqualTo(UNVERIFIED)
    assertThat(unobservable(finding)).isEmpty()
    assertThat(unverified(finding))
      .containsExactly(
        "line count",
        "right",
        "last baseline",
        "color",
        "font size",
        "font weight",
        "italic",
      )
    assertThat(finding.checks.map { it.dimension }).doesNotContain("line top")
  }

  @Test
  fun outlinedBoxLabel_againstLargerText_isUnmatchedOnTheBaseline() {
    val label = label(firstBaseline = 16f)
    val large = text(content = "Email", style = STYLE.copy(fontSize = 70f), dy = 60f)

    assertThat(unmatched(TextDiff.compare(label, large, TOLERANCES)))
      .containsExactly("first baseline")
  }

  @Test
  fun rightAlignedLabel_isComparedOnTheRightEnd() {
    val label = label(alignedEdge = 60f, alignedRight = true, firstBaseline = 30f)

    val finding = TextDiff.compare(label, text(content = "Email"), TOLERANCES)

    assertThat(matched(finding)).containsExactly("text", "right", "first baseline")
    assertThat(unobservable(finding)).contains("left")
  }

  /** A centered label has no edge by design, so no horizontal position is compared. */
  @Test
  fun centeredLabel_hasNoEdgeToCompare() {
    val label = label(alignedEdge = null, firstBaseline = 30f, fontSize = 14f)

    val finding = TextDiff.compare(label, text(content = "Email"), TOLERANCES)

    assertThat(finding.verdict).isEqualTo(UNVERIFIED)
    assertThat(unobservable(finding)).containsAtLeast("left", "right")
    assertThat(unverified(finding)).containsExactly("no horizontal position compared")
  }

  @Test
  fun twoLabels_compareTheLineTopAndNothingElse() {
    val finding =
      TextDiff.compare(
        label(firstBaseline = 16f, fontSize = 12f),
        label(firstBaseline = 16f, fontSize = 12f),
        TOLERANCES,
      )

    assertThat(finding.verdict).isEqualTo(MATCHED)
    assertThat(finding.checks.map { it.dimension })
      .containsExactly("text", "left", "line top", "first baseline", "font size")
      .inOrder()
    assertThat(unmatched(TextDiff.compare(label(), label(lineTop = 7f), TOLERANCES)))
      .containsExactly("line top")
  }

  /**
   * docs/diff.md, "Measured values": a measured baseline 2.3 px from the other side's is matched
   * within the 2 px tolerance plus its declared precision of 1 px, and unmatched without the
   * precision or 3.5 px away.
   */
  @Test
  fun measuredBaseline_isComparedWithinTheToleranceWidenedByItsPrecision() {
    val text = text(content = "Email")
    val measured = label(firstBaseline = 32.3f, firstBaselinePrecisionPx = 1f)
    val farther = label(firstBaseline = 33.5f, firstBaselinePrecisionPx = 1f)
    val computed = label(firstBaseline = 32.3f)

    assertThat(matched(TextDiff.compare(measured, text, TOLERANCES))).contains("first baseline")
    assertThat(unmatched(TextDiff.compare(farther, text, TOLERANCES)))
      .containsExactly("first baseline")
    assertThat(unmatched(TextDiff.compare(computed, text, TOLERANCES)))
      .containsExactly("first baseline")
  }

  /** The configured position tolerance and the precision add up. */
  @Test
  fun measuredBaseline_addsItsPrecisionToTheConfiguredTolerance() {
    val measured = label(firstBaseline = 33.5f, firstBaselinePrecisionPx = 1f)
    val config = DiffConfig(positionTolerance = Tolerance(px = 2.5f))

    assertThat(matched(TextDiff.compare(measured, text(content = "Email"), config.at(1f))))
      .contains("first baseline")
  }

  /**
   * A measured font size is compared within its declared precision: 14.3 px +- 1.2 px against 14 px
   * is matched, and against a text five times larger, unmatched. The report shows the precision.
   */
  @Test
  fun measuredFontSize_isComparedWithinItsPrecision() {
    val measured = label(fontSize = 14.3f, fontSizePrecisionPx = 1.2f)
    val large = text(content = "Email", style = STYLE.copy(fontSize = 70f))

    val same = TextDiff.compare(measured, text(content = "Email"), TOLERANCES)
    val check = same.checks.single { it.dimension == "font size" }

    assertThat(check.verdict).isEqualTo(MATCHED)
    assertThat(check.legacy).isEqualTo("14.3 (measured, precision 1.2 px)")
    assertThat(check.migrated).isEqualTo("14.0")
    assertThat(unmatched(TextDiff.compare(measured, large, TOLERANCES)))
      .containsExactly("font size")
  }

  /** A label whose size is not known is unverified on the font size. */
  @Test
  fun labelWithoutFontSize_isUnverifiedOnTheFontSize() {
    assertThat(unverified(TextDiff.compare(label(), text(content = "Email"), TOLERANCES)))
      .contains("font size")
  }

  /** docs/TODO.md: report-only values never reach a decision. */
  @Test
  fun aspectsDifferingOnlyInProvenance_haveTheSameChecks() {
    val aspects: List<Pair<Aspect, Aspect>> =
      listOf(
        text() to text().copy(provenance = "other"),
        hint() to hint().copy(provenance = "other"),
        label(firstBaseline = 16f, fontSize = 12f) to
          label(firstBaseline = 16f, fontSize = 12f).copy(provenance = "other"),
      )
    for ((aspect, other) in aspects) {
      val same = TextDiff.compare(aspect, aspect, TOLERANCES)
      val differing = TextDiff.compare(aspect, other, TOLERANCES)

      assertThat(differing.verdict).isEqualTo(MATCHED)
      assertThat(differing.checks).containsExactlyElementsIn(same.checks).inOrder()
    }
  }

  /**
   * The end of an ellipsized line differs by a subpixel between the toolkits; capture declares it,
   * and the text, which holds the ellipsis, decides where the text is cut.
   */
  @Test
  fun ellipsizedText_endIsUnobservable_andTheOtherEdgeAndTextAreCompared() {
    val legacy = ellipsized(text(content = "Subject line$ELLIPSIS"), TextDimension.RIGHT)
    val migrated =
      ellipsized(
        text(content = "Subject line$ELLIPSIS").let {
          it.copy(bounds = it.bounds.copy(right = 75f))
        },
        TextDimension.RIGHT,
      )

    val finding = TextDiff.compare(legacy, migrated, TOLERANCES)

    assertThat(finding.verdict).isEqualTo(MATCHED)
    assertThat(unobservable(finding)).contains("right")
    assertThat(matched(finding)).containsAtLeast("text", "left", "first baseline")
    // Cut at another point: the characters differ.
    val otherCut = ellipsized(text(content = "Subject li$ELLIPSIS"), TextDimension.RIGHT)
    assertThat(unmatched(TextDiff.compare(legacy, otherCut, TOLERANCES))).contains("text")
    // The other edge is still compared.
    val shifted = ellipsized(text(content = "Subject line$ELLIPSIS", dx = 10f), TextDimension.RIGHT)
    assertThat(unmatched(TextDiff.compare(legacy, shifted, TOLERANCES))).contains("left")
  }

  /**
   * A text cut by its clip is compared on its characters and style: its positions and line count
   * are unobservable, on either side, and nothing is unverified.
   */
  @Test
  fun clippedText_isComparedOnItsCharactersAndStyle() {
    val legacy = clipped(text(content = "Hello World Hello"))
    val migrated = clipped(text(content = "Hello World Hello", dx = 7f, dy = -9f, lineCount = 2))

    val finding = TextDiff.compare(legacy, migrated, TOLERANCES)
    val migratedOnly = TextDiff.compare(text(content = "Hello World Hello"), migrated, TOLERANCES)

    for (each in listOf(finding, migratedOnly)) {
      assertThat(each.verdict).isEqualTo(MATCHED)
      assertThat(unverified(each)).isEmpty()
      assertThat(unobservable(each))
        .containsAtLeast("line count", "left", "right", "first baseline", "last baseline")
      assertThat(matched(each)).containsAtLeast("text", "color", "font size")
    }
    // Other characters, or another style, still differ.
    val other = clipped(text(content = "Hello World"))
    assertThat(unmatched(TextDiff.compare(legacy, other, TOLERANCES))).containsExactly("text")
    val red = clipped(text(content = "Hello World Hello", style = STYLE.copy(color = RED)))
    assertThat(unmatched(TextDiff.compare(legacy, red, TOLERANCES))).containsExactly("color")
  }

  /** Right-to-left text ends on the left, which capture declares instead. */
  @Test
  fun ellipsizedRightToLeftText_leftIsUnobservable() {
    val legacy = ellipsized(text(content = "\u05e9\u05dc\u05d5\u05dd$ELLIPSIS"), TextDimension.LEFT)
    val migrated =
      ellipsized(text(content = "\u05e9\u05dc\u05d5\u05dd$ELLIPSIS", dx = 5f), TextDimension.LEFT)
        .let { it.copy(bounds = it.bounds.copy(right = legacy.bounds.right)) }

    val finding = TextDiff.compare(legacy, migrated, TOLERANCES)

    assertThat(finding.verdict).isEqualTo(MATCHED)
    assertThat(unobservable(finding)).contains("left")
    assertThat(matched(finding)).contains("right")
  }

  /**
   * Whether a toolkit keeps the space before the ellipsis where it cuts a line after that space is
   * a detail of the cut: an ellipsized text is compared without whitespace directly before an
   * ellipsis, on either side, and the report shows the characters as captured.
   */
  @Test
  fun ellipsizedText_spaceBeforeTheEllipsis_isNotCompared() {
    val view =
      ellipsized(text(content = "some contributions you have$ELLIPSIS"), TextDimension.RIGHT)
    val compose =
      ellipsized(text(content = "some contributions you have $ELLIPSIS"), TextDimension.RIGHT)

    for ((legacy, migrated) in listOf(view to compose, compose to view)) {
      val finding = TextDiff.compare(legacy, migrated, TOLERANCES)

      assertThat(finding.verdict).isEqualTo(MATCHED)
      val check = finding.checks.single { it.dimension == "text" }
      assertThat(check.verdict).isEqualTo(MATCHED)
      assertThat(check.legacy).isEqualTo(legacy.text)
      assertThat(check.migrated).isEqualTo(migrated.text)
    }
    assertThat(TextDiff.content(compose)).isEqualTo(TextDiff.content(view))
    // One space or tab, before every ellipsis: a line cut in its middle, then at its end.
    val middle =
      ellipsized(text(content = "Hello${ELLIPSIS}world, again$ELLIPSIS"), TextDimension.RIGHT)
    val spaced =
      ellipsized(text(content = "Hello ${ELLIPSIS}world, again\t$ELLIPSIS"), TextDimension.RIGHT)
    assertThat(TextDiff.compare(middle, spaced, TOLERANCES).verdict).isEqualTo(MATCHED)
    assertThat(TextDiff.compare(spaced, middle, TOLERANCES).verdict).isEqualTo(MATCHED)
  }

  /** Only the one space or tab directly before the ellipsis of an ellipsized text is left out. */
  @Test
  fun ellipsizedText_otherCharactersAreStillCompared() {
    val legacy = ellipsized(text(content = "you have$ELLIPSIS"), TextDimension.RIGHT)
    val cases =
      listOf(
        // Cut at another point.
        "you hav $ELLIPSIS",
        "you have a$ELLIPSIS",
        // A space elsewhere, or after the ellipsis.
        "youhave$ELLIPSIS",
        "you  have$ELLIPSIS",
        "you have$ELLIPSIS ",
        // More than one space, or a line break, before the ellipsis.
        "you have  $ELLIPSIS",
        "you have\n$ELLIPSIS",
        "you have \n$ELLIPSIS",
        // No ellipsis.
        "you have ",
      )
    for (content in cases) {
      val migrated = ellipsized(text(content = content), TextDimension.RIGHT)
      assertThat(unmatched(TextDiff.compare(legacy, migrated, TOLERANCES))).contains("text")
      assertThat(unmatched(TextDiff.compare(migrated, legacy, TOLERANCES))).contains("text")
    }
    val middle = ellipsized(text(content = "Hello${ELLIPSIS}world"), TextDimension.RIGHT)
    val spaceAfter = ellipsized(text(content = "Hello$ELLIPSIS world"), TextDimension.RIGHT)
    assertThat(unmatched(TextDiff.compare(middle, spaceAfter, TOLERANCES))).contains("text")
  }

  /**
   * A text that is not ellipsized is compared strictly, also when it shows an ellipsis character of
   * its own after a space, and also against an ellipsized text.
   */
  @Test
  fun notEllipsizedText_spaceBeforeAnEllipsisCharacter_isCompared() {
    val plain = text(content = "Loading $ELLIPSIS")
    val tight = text(content = "Loading$ELLIPSIS")
    val cut = ellipsized(text(content = "Loading$ELLIPSIS"), TextDimension.RIGHT)

    assertThat(unmatched(TextDiff.compare(plain, tight, TOLERANCES))).containsExactly("text")
    assertThat(unmatched(TextDiff.compare(tight, plain, TOLERANCES))).containsExactly("text")
    assertThat(unmatched(TextDiff.compare(plain, cut, TOLERANCES))).contains("text")
    assertThat(unmatched(TextDiff.compare(cut, plain, TOLERANCES))).contains("text")
    assertThat(TextDiff.content(plain)).isEqualTo("Loading $ELLIPSIS")
    // Trailing whitespace of a text that is not ellipsized is compared as well.
    assertThat(unmatched(TextDiff.compare(text(content = "Hello "), text(), TOLERANCES)))
      .containsExactly("text")
  }

  /** The style runs of an ellipsized text count the characters without the removed whitespace. */
  @Test
  fun ellipsizedText_styleRunsAreComparedWithoutTheSpaceBeforeTheEllipsis() {
    val view =
      ellipsized(text(content = "Hello Wor$ELLIPSIS", style = null), TextDimension.RIGHT)
        .copy(styleRuns = listOf(TextStyleRun(0, 6, STYLE), TextStyleRun(6, 10, BOLD)))
    val compose =
      ellipsized(text(content = "Hello Wor $ELLIPSIS", style = null), TextDimension.RIGHT)
        .copy(styleRuns = listOf(TextStyleRun(0, 6, STYLE), TextStyleRun(6, 11, BOLD)))

    for ((legacy, migrated) in listOf(view to compose, compose to view)) {
      val finding = TextDiff.compare(legacy, migrated, TOLERANCES)
      assertThat(finding.verdict).isEqualTo(MATCHED)
      assertThat(matched(finding)).contains(TextDiff.STYLE_RUNS)
    }
    // Another style over the kept characters still differs.
    val otherRuns =
      compose.copy(styleRuns = listOf(TextStyleRun(0, 3, STYLE), TextStyleRun(3, 11, BOLD)))
    assertThat(unmatched(TextDiff.compare(view, otherRuns, TOLERANCES)))
      .containsExactly(TextDiff.STYLE_RUNS)
  }

  @Test
  fun onlyAnEllipsizedTextDeclaresAnEdge() {
    assertThrows(IllegalArgumentException::class.java) {
      text().copy(unobservable = setOf(TextDimension.RIGHT))
    }
  }

  /** Two texts with the same style runs are matched on each run's style. */
  @Test
  fun styleRuns_sameRuns_areMatched() {
    val finding = TextDiff.compare(spanned(), spanned(), TOLERANCES)

    assertThat(finding.verdict).isEqualTo(MATCHED)
    assertThat(matched(finding))
      .containsAtLeast(
        TextDiff.STYLE_RUNS,
        TextDiff.RUN_COLOR,
        TextDiff.RUN_FONT_SIZE,
        TextDiff.RUN_FONT_WEIGHT,
        TextDiff.RUN_ITALIC,
      )
    // The style runs replace the style checks.
    assertThat(finding.checks.map { it.dimension })
      .containsNoneOf("color", "font size", "font weight", "italic", TextDiff.STYLE_NOT_COMPARED)
  }

  @Test
  fun styleRuns_eachPropertyIsComparedPerRun() {
    val legacy = spanned()
    val cases =
      mapOf(
        TextDiff.RUN_COLOR to spanned(bold = BOLD.copy(color = BLUE)),
        TextDiff.RUN_FONT_SIZE to spanned(bold = BOLD.copy(fontSize = 28f)),
        TextDiff.RUN_FONT_WEIGHT to spanned(bold = BOLD.copy(fontWeight = 500)),
        TextDiff.RUN_ITALIC to spanned(bold = BOLD.copy(italic = true)),
      )
    for ((dimension, migrated) in cases) {
      val finding = TextDiff.compare(legacy, migrated, TOLERANCES)
      assertThat(unmatched(finding)).containsExactly(dimension)
    }
    // A size within the tolerance matches.
    val close = spanned(bold = BOLD.copy(fontSize = BOLD.fontSize + 0.1f))
    assertThat(TextDiff.compare(legacy, close, TOLERANCES).verdict).isEqualTo(MATCHED)
  }

  @Test
  fun styleRuns_otherRanges_areUnmatched() {
    val finding = TextDiff.compare(spanned(), spanned(boldStart = 3), TOLERANCES)

    assertThat(unmatched(finding)).containsExactly(TextDiff.STYLE_RUNS)
  }

  /** A text that lost its bold word is in one style: one run against two. */
  @Test
  fun styleRuns_againstATextInOneStyle_areUnmatched() {
    val plain = text(content = "Hello World")

    assertThat(unmatched(TextDiff.compare(spanned(), plain, TOLERANCES)))
      .containsExactly(TextDiff.STYLE_RUNS)
    assertThat(unmatched(TextDiff.compare(plain, spanned(), TOLERANCES)))
      .containsExactly(TextDiff.STYLE_RUNS)
  }

  @Test
  fun styleRuns_aDroppedPropertyIsUnverified() {
    val finding = TextDiff.compare(spanned(), spanned(bold = BOLD.copy(color = null)), TOLERANCES)

    assertThat(unverified(finding)).containsExactly(TextDiff.RUN_COLOR)
    assertThat(unmatched(finding)).isEmpty()
  }

  /** "Hello " in [STYLE] and "World" (from [boldStart]) in [bold]. */
  private fun spanned(bold: TextStyle = BOLD, boldStart: Int = 6) =
    text(content = "Hello World", style = null)
      .copy(
        styleRuns = listOf(TextStyleRun(0, boldStart, STYLE), TextStyleRun(boldStart, 11, bold))
      )

  private fun clipped(aspect: TextAspect) =
    aspect.copy(clipped = true, unobservable = TextAspect.CLIPPED_GEOMETRY)

  private fun ellipsized(aspect: TextAspect, end: TextDimension) =
    aspect.copy(ellipsized = true, unobservable = setOf(end))

  private fun text(
    content: String = "Hello",
    dx: Float = 0f,
    dy: Float = 0f,
    lineCount: Int = 1,
    style: TextStyle? = STYLE,
    opacity: Float? = 1f,
  ) =
    TextAspect(
      NodeId("t"),
      PxRect(10f + dx, 16f + dy, 60f + dx, 30f + dy),
      "test",
      content,
      lineCount,
      firstBaseline = 30f + dy,
      lastBaseline = 30f + dy,
      style,
      unobservable = if (opacity == null) setOf(TextDimension.OPACITY) else emptySet(),
      opacity = opacity,
    )

  private fun hint(style: TextStyle? = STYLE) =
    HintAspect(
      NodeId("h"),
      PxRect(10f, 16f, 60f, 30f),
      "test",
      "Search",
      lineCount = 1,
      firstBaseline = 30f,
      lastBaseline = 30f,
      style,
    )

  private fun label(
    alignedEdge: Float? = 10f,
    alignedRight: Boolean = false,
    lineTop: Float = 4f,
    firstBaseline: Float? = null,
    firstBaselinePrecisionPx: Float = 0f,
    fontSize: Float? = null,
    fontSizePrecisionPx: Float = 0f,
    unobservable: Set<TextDimension> = emptySet(),
  ) =
    TextContentAspect(
      NodeId("l"),
      PxRect(10f, lineTop, 290f, firstBaseline ?: 56f),
      "test",
      "Email",
      alignedEdge,
      alignedRight,
      lineTop,
      firstBaseline,
      firstBaselinePrecisionPx,
      fontSize,
      fontSizePrecisionPx,
      unobservable,
    )

  private fun dimensions(finding: Finding, verdict: Verdict) =
    finding.checks.filter { it.verdict == verdict }.map { it.dimension }

  private fun matched(finding: Finding) = dimensions(finding, MATCHED)

  private fun unmatched(finding: Finding) = dimensions(finding, UNMATCHED)

  private fun unverified(finding: Finding) = dimensions(finding, UNVERIFIED)

  private fun unobservable(finding: Finding) = dimensions(finding, UNOBSERVABLE)

  private companion object {
    /** The ellipsis that the toolkits draw where they cut a line. */
    const val ELLIPSIS = "\u2026"

    /** The default tolerances at a density of 1, where 1 dp is 1 px. */
    val TOLERANCES = DiffConfig().at(1f)

    val BLACK = Argb(0xFF000000.toInt())
    val RED = Argb(0xFFFF0000.toInt())
    val BLUE = Argb(0xFF0000FF.toInt())
    val STYLE = TextStyle(color = BLACK, fontSize = 14f, fontWeight = 400, italic = false)
    val BOLD = STYLE.copy(fontWeight = 700)
  }
}
