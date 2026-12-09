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
import com.google.uiverification.aspect.Argb
import com.google.uiverification.aspect.Comparison
import com.google.uiverification.aspect.ContentDescriptionAspect
import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.aspect.ImageAspect
import com.google.uiverification.aspect.ImageFingerprint
import com.google.uiverification.aspect.LiveRegion
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TextStyle
import com.google.uiverification.aspect.UnverifiedAspect
import com.google.uiverification.diff.Verdict.MATCHED
import com.google.uiverification.diff.Verdict.UNMATCHED
import com.google.uiverification.diff.Verdict.UNOBSERVABLE
import com.google.uiverification.diff.Verdict.UNVERIFIED
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class ReportTextTest {

  private val rect = PxRect(0f, 0f, 10f, 10f)
  private val legacy = UnverifiedAspect(NodeId("0/1"), rect, "view 0/1 @id/title", "r")
  private val migrated = UnverifiedAspect(NodeId("c/1"), rect, "compose c/1", "r")

  @Test
  fun matchedScreen_isOnlyCounted() {
    val report =
      DiffReport(listOf(Finding(legacy, migrated, listOf(Check("text", MATCHED, "a", "a")))))

    assertThat(ReportText.summary(report))
      .isEqualTo("MATCHED (MATCHED 1, UNMATCHED 0, UNVERIFIED 0; UNOBSERVABLE checks 0)")
  }

  @Test
  fun listsTheChecksThatAreNotMatched() {
    val report =
      DiffReport(
        listOf(
          Finding(
            legacy,
            migrated,
            listOf(
              Check("text", MATCHED, "Title", "Title"),
              Check("first baseline", UNMATCHED, "20.0", "22.0"),
              Check("font weight", UNVERIFIED, null, "400"),
            ),
          ),
          Finding.missing(legacy),
          Finding.unverified(null, migrated, "the legacy screen could not observe this area"),
        )
      )

    assertThat(ReportText.summary(report))
      .isEqualTo(
        "UNMATCHED legacy view 0/1 @id/title / migrated compose c/1: " +
          "first baseline 20.0 -> 22.0; font weight not reported -> 400 (UNVERIFIED)\n" +
          "UNMATCHED legacy view 0/1 @id/title: missing\n" +
          "UNVERIFIED migrated compose c/1: the legacy screen could not observe this area\n" +
          "UNMATCHED (MATCHED 0, UNMATCHED 2, UNVERIFIED 1; UNOBSERVABLE checks 0)"
      )
  }

  /** docs/diff.md, "Verdicts": unobservable checks are listed and counted, even when matched. */
  @Test
  fun listsUnobservableChecksOfAMatchedFinding() {
    val report =
      DiffReport(
        listOf(
          Finding(
            legacy,
            migrated,
            listOf(
              Check("text", MATCHED, "Email", "Email"),
              Check("right", UNOBSERVABLE, null, "60.0"),
              Check("italic", UNOBSERVABLE, null, "false"),
            ),
          )
        )
      )

    // A matched finding goes to the style details at the end.
    assertThat(ReportText.summary(report))
      .isEqualTo(
        "MATCHED (MATCHED 1, UNMATCHED 0, UNVERIFIED 0; UNOBSERVABLE checks 2)\n" +
          "style details (1 findings; they do not decide the verdict):\n" +
          "MATCHED legacy view 0/1 @id/title / migrated compose c/1: " +
          "right not observable -> 60.0 (UNOBSERVABLE); " +
          "italic not observable -> false (UNOBSERVABLE)"
      )
  }

  @Test
  fun namesAnImageByItsBoundsAndSource() {
    val star = ImageFingerprint("f000".repeat(18) + "0000".repeat(18))
    val heart = ImageFingerprint("0000".repeat(18) + "f000".repeat(18))
    val legacyImage =
      ImageAspect(
        NodeId("0/2"),
        PxRect(10f, 20f, 58f, 68f),
        "view 0/2 @id/avatar",
        star,
        "matches @drawable/ic_star",
      )
    val migratedImage = ImageAspect(NodeId("c/2"), PxRect(10f, 20f, 58f, 68f), "compose c/2", heart)
    val report =
      DiffReport(
        listOf(
          Finding(
            legacyImage,
            migratedImage,
            listOf(Check("fingerprint", UNMATCHED, star.hex, heart.hex)),
          ),
          Finding.unexpected(migratedImage.copy(source = "url:https://a/b.png")),
        )
      )

    assertThat(ReportText.summary(report))
      .isEqualTo(
        "UNMATCHED legacy view 0/2 @id/avatar " +
          "(image at [10.0, 20.0, 58.0, 68.0]; source matches @drawable/ic_star) / " +
          "migrated compose c/2 (image at [10.0, 20.0, 58.0, 68.0]): " +
          "fingerprint ${star.hex} -> ${heart.hex}\n" +
          "UNMATCHED migrated compose c/2 " +
          "(image at [10.0, 20.0, 58.0, 68.0]; source url:https://a/b.png): unexpected\n" +
          "UNMATCHED (MATCHED 0, UNMATCHED 2, UNVERIFIED 0; UNOBSERVABLE checks 0)"
      )
  }

  @Test
  fun namesAnImageByTheDescriptionOfItsNode() {
    val fingerprint = ImageFingerprint("f000".repeat(36))
    val bounds = PxRect(10f, 20f, 58f, 68f)
    val legacyImage = ImageAspect(NodeId("0/2"), bounds, "view 0/2 @id/like", fingerprint)
    val migratedImage = ImageAspect(NodeId("c/2"), bounds, "compose c/2", fingerprint)
    val otherNodeImage = ImageAspect(NodeId("c/3"), bounds, "compose c/3", fingerprint)
    val legacyDescription =
      ContentDescriptionAspect(NodeId("0/2"), bounds, "view 0/2 @id/like", "Like")
    val migratedDescription =
      ContentDescriptionAspect(NodeId("c/2"), bounds, "compose c/2", "Favorite")
    val otherNodeDescription =
      ContentDescriptionAspect(NodeId("c/9"), bounds, "compose c/9", "Button")
    val report =
      DiffReport(
        listOf(
          Finding(legacyImage, migratedImage, listOf(Check("left", UNMATCHED, "10.0", "12.0"))),
          Finding.unexpected(otherNodeImage),
        ),
        descriptions =
          listOf(
            Finding(
              legacyDescription,
              migratedDescription,
              listOf(Check("description", UNMATCHED, "Like", "Favorite")),
            ),
            Finding.unexpected(otherNodeDescription),
          ),
      )

    assertThat(ReportText.summary(report))
      .startsWith(
        "UNMATCHED legacy view 0/2 @id/like " +
          "(image at [10.0, 20.0, 58.0, 68.0]; description \"Like\") / " +
          "migrated compose c/2 (image at [10.0, 20.0, 58.0, 68.0]; description \"Favorite\"): " +
          "left 10.0 -> 12.0\n" +
          "UNMATCHED migrated compose c/3 (image at [10.0, 20.0, 58.0, 68.0]): unexpected\n"
      )
  }

  @Test
  fun listsStateBAndScreenChecks() {
    val report =
      DiffReport(
        findings = listOf(Finding(legacy, migrated, listOf(Check("text", MATCHED, "a", "a")))),
        probedFindings = listOf(Finding.unexpected(migrated)),
        screenChecks =
          listOf(
            Check(Diff.PROBED_FIELDS, MATCHED, "1", "1"),
            Check(Diff.PROBED_STATE, UNVERIFIED, "probed", "not probed"),
          ),
        reportOnlyChecks =
          listOf(Check(Diff.WINDOWS, UNMATCHED, "1 (type 1)", "2 (type 1; type 2, dim 0.6)")),
      )

    assertThat(ReportText.summary(report))
      .isEqualTo(
        "probed: UNMATCHED migrated compose c/1: unexpected\n" +
          "UNVERIFIED screen: probed state probed -> not probed\n" +
          "report-only: UNMATCHED screen: windows 1 (type 1) -> 2 (type 1; type 2, dim 0.6)\n" +
          "UNMATCHED (MATCHED 1, UNMATCHED 1, UNVERIFIED 0; UNOBSERVABLE checks 0)"
      )
  }

  @Test
  fun listsTheConfiguredValuesThatAreNotTheDefault() {
    val config =
      DiffConfig(
        positionTolerance = Tolerance(px = 3f),
        sources = mapOf("position_tolerance" to "property ui.verifier.position_tolerance"),
      )
    val report =
      DiffReport(
        listOf(Finding(legacy, migrated, listOf(Check("text", MATCHED, "a", "a")))),
        config = config,
      )

    assertThat(ReportText.summary(report))
      .isEqualTo(
        "config: position_tolerance 3px (not default: 2px or 1dp; " +
          "from property ui.verifier.position_tolerance)\n" +
          "MATCHED (MATCHED 1, UNMATCHED 0, UNVERIFIED 0; UNOBSERVABLE checks 0)"
      )
  }

  @Test
  fun config_listsEveryValue() {
    assertThat(ReportText.config(DiffConfig(fontSizeTolerance = Tolerance(px = 0.5f))))
      .isEqualTo(
        "config: position_tolerance 2px or 1dp\n" +
          "config: font_size_tolerance 0.5px (not default: 3px or 8%; from code)\n" +
          "config: accessibility off\n" +
          "config: test_selectors off\n" +
          "config: test_selectors_uiautomator false\n" +
          "config: test_selector_ids \n" +
          "config: held report\n" +
          "config: frames report"
      )
  }

  @Test
  fun strictA11yFindingLineNamesPropertyValuesAndPath() {
    val legacyNode =
      A11yNode(
        NodeId("0/1/0/2/1"),
        rect,
        "view 0/1/0/2/1 CheckableImageButton @id/text_input_end_icon",
        contentDescription = "Show password",
      )
    val migratedNode =
      A11yNode(
        NodeId("0/1/0/3/c2"),
        rect,
        "compose 0/1/0/3/c2",
        compose = true,
        contentDescription = "",
      )
    val stopL =
      FocusStop(
        root = legacyNode,
        members = listOf(legacyNode),
        fragments = listOf(SpeechFragment("Show password", legacyNode.nodeId, LiveRegion.NONE)),
        role = RoleToken.BUTTON,
        roleDescription = null,
        state = StateToken.FALSE,
        enabled = true,
        clickable = true,
        longClickable = false,
        clickLabel = null,
        longClickLabel = null,
        customActions = emptySet(),
        heading = false,
        liveRegion = LiveRegion.NONE,
        editable = false,
        password = false,
        fieldName = null,
        nameCandidates = emptySet(),
        value = null,
        contentInvalid = false,
        error = null,
        touchRegion = null,
      )
    val stopM =
      FocusStop(
        root = migratedNode,
        members = listOf(migratedNode),
        fragments = emptyList(),
        role = RoleToken.BUTTON,
        roleDescription = null,
        state = StateToken.NONE,
        enabled = true,
        clickable = true,
        longClickable = false,
        clickLabel = null,
        longClickLabel = null,
        customActions = emptySet(),
        heading = false,
        liveRegion = LiveRegion.NONE,
        editable = false,
        password = false,
        fieldName = null,
        nameCandidates = emptySet(),
        value = null,
        contentInvalid = false,
        error = null,
        touchRegion = null,
      )
    val finding =
      Finding(
        stopL,
        stopM,
        listOf(
          Check(
            AccessibilityDiff.LABEL,
            UNMATCHED,
            "\"Show password\"",
            "\"\"",
            Category.ACCESSIBILITY,
          ),
          Check(AccessibilityDiff.STATE, UNMATCHED, "false", "none", Category.ACCESSIBILITY),
        ),
      )
    val report =
      DiffReport(
        emptyList(),
        accessibility = listOf(finding),
        config = DiffConfig(accessibility = DiffConfig.Mode.STRICT),
      )
    val line = ReportText.summary(report).lines().first()
    assertThat(line)
      .isEqualTo(
        "UNMATCHED legacy a11y 0/1/0/2/1 \"Show password\"" +
          " [view 0/1/0/2/1 CheckableImageButton @id/text_input_end_icon]" +
          " / migrated a11y 0/1/0/3/c2 \"\" [compose 0/1/0/3/c2]:" +
          " a11y label \"Show password\" -> \"\"; a11y state false -> none"
      )
  }

  @Test
  fun touchTargetNotePrintedAsReportOnly() {
    val legacyNode = A11yNode(NodeId("0/1/0/9"), rect, "view 0/1/0/9", text = "Search")
    val migratedNode =
      A11yNode(NodeId("0/2/c4"), rect, "compose 0/2/c4", compose = true, text = "Search")
    val stopL =
      FocusStop(
        root = legacyNode,
        members = listOf(legacyNode),
        fragments = listOf(SpeechFragment("Search", legacyNode.nodeId, LiveRegion.NONE)),
        role = RoleToken.NONE,
        roleDescription = null,
        state = StateToken.NONE,
        enabled = true,
        clickable = true,
        longClickable = false,
        clickLabel = null,
        longClickLabel = null,
        customActions = emptySet(),
        heading = false,
        liveRegion = LiveRegion.NONE,
        editable = false,
        password = false,
        fieldName = null,
        nameCandidates = emptySet(),
        value = null,
        contentInvalid = false,
        error = null,
        touchRegion = null,
      )
    val stopM =
      FocusStop(
        root = migratedNode,
        members = listOf(migratedNode),
        fragments = listOf(SpeechFragment("Search", migratedNode.nodeId, LiveRegion.NONE)),
        role = RoleToken.NONE,
        roleDescription = null,
        state = StateToken.NONE,
        enabled = true,
        clickable = true,
        longClickable = false,
        clickLabel = null,
        longClickLabel = null,
        customActions = emptySet(),
        heading = false,
        liveRegion = LiveRegion.NONE,
        editable = false,
        password = false,
        fieldName = null,
        nameCandidates = emptySet(),
        value = null,
        contentInvalid = false,
        error = null,
        touchRegion = null,
      )
    val note =
      Finding(
        stopL,
        stopM,
        listOf(
          Check(
            AccessibilityDiff.TOUCH_TARGET,
            UNMATCHED,
            "144.0px",
            "96.0px",
            Category.ACCESSIBILITY,
          )
        ),
      )
    val report =
      DiffReport(
        emptyList(),
        accessibilityReportOnly = listOf(note),
        config = DiffConfig(accessibility = DiffConfig.Mode.STRICT),
      )
    val line = ReportText.summary(report).lines().first()
    assertThat(line)
      .isEqualTo(
        "report-only: UNMATCHED legacy a11y 0/1/0/9 \"Search\" [view 0/1/0/9]" +
          " / migrated a11y 0/2/c4 \"Search\" [compose 0/2/c4]:" +
          " a11y touch target 144.0px -> 96.0px"
      )
  }

  @Test
  fun traceLineShowsAccessibilityOnlyInStrict() {
    val reportStrict =
      TraceDiffReport(
        name = "login",
        initialReport = DiffReport(emptyList()),
        config = DiffConfig(accessibility = DiffConfig.Mode.STRICT),
      )
    val summaryStrict = ReportText.summary(reportStrict)
    assertThat(summaryStrict)
      .contains(
        "trace login: UNVERIFIED (behavior: UNVERIFIED; component: MATCHED;" +
          " accessibility: MATCHED); style: MATCHED"
      )

    val reportOff =
      TraceDiffReport(
        name = "login",
        initialReport = DiffReport(emptyList()),
        config = DiffConfig(accessibility = DiffConfig.Mode.OFF),
      )
    val summaryOff = ReportText.summary(reportOff)
    assertThat(summaryOff)
      .contains(
        "trace login: UNVERIFIED (behavior: UNVERIFIED; component: MATCHED); style: MATCHED"
      )
  }

  @Test
  fun defaultTraceSummaryUnchanged() {
    val report = TraceDiffReport(name = "login", initialReport = DiffReport(emptyList()))
    assertThat(ReportText.summary(report))
      .contains(
        "trace login: UNVERIFIED (behavior: UNVERIFIED; component: MATCHED); style: MATCHED"
      )
  }

  @Test
  fun composeToComposeReportUsesBaseAndFixedLabels() {
    val style =
      TextStyle(color = Argb(0xFF000000.toInt()), fontSize = 28f, fontWeight = 400, italic = false)
    val left =
      TextAspect(
        nodeId = NodeId("c/1"),
        bounds = PxRect(0f, 0f, 100f, 40f),
        provenance = "compose c/1",
        text = "Before",
        firstBaseline = 30f,
        lastBaseline = 30f,
        lineCount = 1,
        style = style,
      )
    val right =
      TextAspect(
        nodeId = NodeId("c/1"),
        bounds = PxRect(0f, 0f, 100f, 40f),
        provenance = "compose c/1",
        text = "After",
        firstBaseline = 30f,
        lastBaseline = 30f,
        lineCount = 1,
        style = style,
      )
    val finding = Finding(left, right, listOf(Check("text", Verdict.UNMATCHED, "Before", "After")))
    val c2cCheck =
      Check(
        Diff.COMPARISON,
        Verdict.MATCHED,
        Comparison.COMPOSE_TO_COMPOSE.jsonName,
        Comparison.COMPOSE_TO_COMPOSE.jsonName,
      )
    val c2cReport = DiffReport(listOf(finding), screenChecks = listOf(c2cCheck))
    val migrationReport = DiffReport(listOf(finding))

    assertThat(ReportText.summary(c2cReport)).contains("base ")
    assertThat(ReportText.summary(c2cReport)).contains(" / fixed ")
    assertThat(ReportText.summary(c2cReport)).doesNotContain("legacy ")
    assertThat(ReportText.summary(migrationReport)).contains("legacy ")
    assertThat(ReportText.summary(migrationReport)).contains(" / migrated ")
  }

  @Test
  fun compactSummaryNotesStrictChannelsThatComparedZeroItems() {
    val profile = DisplayProfile.PHONE_COMPACT
    val emptyScreen = DiffReport(emptyList())
    val report =
      EquivalenceReport(
        screens = ProfileReport(mapOf(profile to emptyScreen), emptyList()),
        gates = emptyMap(),
        traces = mapOf(profile to TraceSuiteReport(emptyList())),
        checks = emptyList(),
        config =
          DiffConfig(
            held = DiffConfig.Mode.STRICT,
            frames = DiffConfig.Mode.STRICT,
            accessibility = DiffConfig.Mode.STRICT,
            testSelectors = DiffConfig.Mode.STRICT,
          ),
      )

    val compact = ReportText.compact(report)
    assertThat(compact).contains("note: held (strict) compared 0 held screens")
    assertThat(compact).contains("note: frames (strict) compared 0 frames")
    assertThat(compact).contains("note: accessibility (strict) compared 0 stops")
    assertThat(compact).contains("note: test selectors (strict) compared 0 selectors")

    // When a strict channel already failed UNVERIFIED, do not emit a misleading vacuous note.
    val failedA11yScreen =
      DiffReport(
        emptyList(),
        screenChecks =
          listOf(
            Check(
              "accessibility",
              Verdict.UNVERIFIED,
              "captured",
              "not captured",
              Category.ACCESSIBILITY,
            )
          ),
      )
    val failedReport =
      EquivalenceReport(
        screens = ProfileReport(mapOf(profile to failedA11yScreen), emptyList()),
        gates = emptyMap(),
        traces = mapOf(profile to TraceSuiteReport(emptyList())),
        checks = emptyList(),
        config = DiffConfig(accessibility = DiffConfig.Mode.STRICT),
      )
    assertThat(ReportText.compact(failedReport)).doesNotContain("accessibility (strict) compared 0")

    // Report-only / off channels do not emit vacuous notes.
    val nonStrict =
      EquivalenceReport(
        screens = ProfileReport(mapOf(profile to emptyScreen), emptyList()),
        gates = emptyMap(),
        traces = mapOf(profile to TraceSuiteReport(emptyList())),
        checks = emptyList(),
        config = DiffConfig(),
      )
    assertThat(ReportText.compact(nonStrict)).doesNotContain("compared 0")
  }
}
