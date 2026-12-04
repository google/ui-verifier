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
import com.google.uiverification.aspect.A11yAction
import com.google.uiverification.aspect.A11yNode
import com.google.uiverification.aspect.AccessibilitySnapshot
import com.google.uiverification.aspect.AffordanceAspect
import com.google.uiverification.aspect.CaptureNode
import com.google.uiverification.aspect.ComposeRole
import com.google.uiverification.aspect.LiveRegion
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.ScreenState
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/**
 * Checks [AccessibilityDiff] against the rules (`r1`..`r15`) in `docs/accessibility.md`, "Rules",
 * plus pairing, focus grouping, and touch-target notes.
 */
@RunWith(JUnit4::class)
class AccessibilityDiffTest {

  private val bounds = PxRect(0f, 0f, 100f, 50f)
  private val density = 2f

  @Test
  fun r1BlankAndWhitespace() {
    val legacy = screen(a11yNode("0/1", contentDescription = " Search\n"))
    val migrated = screen(a11yNode("c/1", compose = true, contentDescription = "Search"))
    val matched = AccessibilityDiff.compare(legacy, migrated, "en-US", "en-US", density)
    assertThat(matched.findings.single().verdict).isEqualTo(Verdict.MATCHED)

    val legacyNull =
      screen(a11yNode("0/1", contentDescription = null, text = null, clickable = true))
    val migratedEmpty =
      screen(a11yNode("c/1", compose = true, contentDescription = "", clickable = true))
    val matchedNull =
      AccessibilityDiff.compare(legacyNull, migratedEmpty, "en-US", "en-US", density)
    assertThat(matchedNull.findings.single().verdict).isEqualTo(Verdict.MATCHED)

    val mutant = screen(a11yNode("c/1", compose = true, contentDescription = "Seek"))
    val res = AccessibilityDiff.compare(legacy, mutant, "en-US", "en-US", density)
    val check = res.findings.single().checks.find { it.dimension == AccessibilityDiff.LABEL }
    assertThat(check?.verdict).isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun r2BottomNavLabelAsDescription() {
    val legacy =
      ScreenState(
        aspects = emptyList(),
        nodes =
          listOf(
            CaptureNode(NodeId("0/1"), null, bounds),
            CaptureNode(NodeId("0/1/0"), NodeId("0/1"), bounds),
          ),
        accessibility =
          AccessibilitySnapshot(
            listOf(
              a11yNode("0/1", clickable = true),
              a11yNode("0/1/0", contentDescription = "Home", text = "Home"),
            )
          ),
      )
    val migrated =
      screen(
        a11yNode("c/1", compose = true, mergesDescendants = true, text = "Home", clickable = true)
      )
    val matched = AccessibilityDiff.compare(legacy, migrated, "en-US", "en-US", density)
    assertThat(matched.findings.single().verdict).isEqualTo(Verdict.MATCHED)

    val mutant =
      screen(
        a11yNode("c/1", compose = true, mergesDescendants = true, text = "House", clickable = true)
      )
    val res = AccessibilityDiff.compare(legacy, mutant, "en-US", "en-US", density)
    val check = res.findings.single().checks.find { it.dimension == AccessibilityDiff.LABEL }
    assertThat(check?.verdict).isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun r3JoinedTexts() {
    val legacy = screen(a11yNode("0/1", contentDescription = "Wi-Fi, connected"))
    val migrated =
      ScreenState(
        aspects = emptyList(),
        nodes =
          listOf(
            CaptureNode(NodeId("c/1"), null, bounds),
            CaptureNode(NodeId("c/1/0"), NodeId("c/1"), bounds),
            CaptureNode(NodeId("c/1/1"), NodeId("c/1"), bounds),
          ),
        accessibility =
          AccessibilitySnapshot(
            listOf(
              a11yNode("c/1", compose = true, mergesDescendants = true),
              a11yNode("c/1/0", compose = true, text = "Wi-Fi"),
              a11yNode("c/1/1", compose = true, text = "connected"),
            )
          ),
      )
    val matched = AccessibilityDiff.compare(legacy, migrated, "en-US", "en-US", density)
    assertThat(matched.findings.single().verdict).isEqualTo(Verdict.MATCHED)

    val reversed =
      ScreenState(
        aspects = emptyList(),
        nodes =
          listOf(
            CaptureNode(NodeId("c/1"), null, bounds),
            CaptureNode(NodeId("c/1/0"), NodeId("c/1"), bounds),
            CaptureNode(NodeId("c/1/1"), NodeId("c/1"), bounds),
          ),
        accessibility =
          AccessibilitySnapshot(
            listOf(
              a11yNode("c/1", compose = true, mergesDescendants = true),
              a11yNode("c/1/0", compose = true, text = "connected"),
              a11yNode("c/1/1", compose = true, text = "Wi-Fi"),
            )
          ),
      )
    val res = AccessibilityDiff.compare(legacy, reversed, "en-US", "en-US", density)
    val check = res.findings.single().checks.find { it.dimension == AccessibilityDiff.LABEL }
    assertThat(check?.verdict).isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun r4DescriptionReplacesText() {
    val legacy = screen(a11yNode("0/1", text = "Save", contentDescription = "Save"))
    val migrated = screen(a11yNode("c/1", compose = true, text = "Save"))
    val matched = AccessibilityDiff.compare(legacy, migrated, "en-US", "en-US", density)
    assertThat(matched.findings.single().verdict).isEqualTo(Verdict.MATCHED)

    val mutant = screen(a11yNode("0/1", text = "Save", contentDescription = "Delete"))
    val res = AccessibilityDiff.compare(mutant, migrated, "en-US", "en-US", density)
    val check = res.findings.single().checks.find { it.dimension == AccessibilityDiff.LABEL }
    assertThat(check?.verdict).isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun r5ImageButtonVsIconButton() {
    val legacy =
      screen(
        a11yNode(
          "0/1",
          className = "android.widget.ImageButton",
          clickable = true,
          contentDescription = "Back",
        )
      )
    val migrated =
      screen(
        a11yNode(
          "c/1",
          compose = true,
          composeRole = ComposeRole.BUTTON,
          clickable = true,
          contentDescription = "Back",
        )
      )
    val matched = AccessibilityDiff.compare(legacy, migrated, "en-US", "en-US", density)
    assertThat(matched.findings.single().verdict).isEqualTo(Verdict.MATCHED)

    val clickableBox =
      screen(
        a11yNode(
          "c/1",
          compose = true,
          composeRole = null,
          clickable = true,
          contentDescription = "Back",
        )
      )
    val res = AccessibilityDiff.compare(legacy, clickableBox, "en-US", "en-US", density)
    val check = res.findings.single().checks.find { it.dimension == AccessibilityDiff.ROLE }
    assertThat(check?.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(check?.legacy).isEqualTo("Button")
    assertThat(check?.migrated).isEqualTo("none")
  }

  @Test
  fun r6RoleDescriptionTabEnOnly() {
    val legacy = screen(a11yNode("0/1", roleDescription = "Tab", text = "Overview"))
    val migrated =
      screen(a11yNode("c/1", compose = true, composeRole = ComposeRole.TAB, text = "Overview"))
    val matched = AccessibilityDiff.compare(legacy, migrated, "en-US", "en-US", density)
    assertThat(matched.findings.single().verdict).isEqualTo(Verdict.MATCHED)

    val mutant =
      screen(a11yNode("c/1", compose = true, composeRole = ComposeRole.BUTTON, text = "Overview"))
    val res = AccessibilityDiff.compare(legacy, mutant, "en-US", "en-US", density)
    val check = res.findings.single().checks.find { it.dimension == AccessibilityDiff.ROLE }
    assertThat(check?.verdict).isEqualTo(Verdict.UNMATCHED)

    val nonEn = AccessibilityDiff.compare(legacy, migrated, "ko-KR", "ko-KR", density)
    val uoCheck = nonEn.findings.single().checks.find { it.dimension == AccessibilityDiff.ROLE }
    assertThat(uoCheck?.verdict).isEqualTo(Verdict.UNOBSERVABLE)
  }

  @Test
  fun r7RadioSelectedAndNotSelected() {
    val legacyChecked =
      screen(
        a11yNode(
          "0/1",
          className = "android.widget.RadioButton",
          checkable = true,
          checked = true,
          text = "Opt",
        )
      )
    val migratedSelected =
      screen(
        a11yNode(
          "c/1",
          compose = true,
          composeRole = ComposeRole.RADIO_BUTTON,
          checkable = true,
          checked = true,
          text = "Opt",
        )
      )
    val matched =
      AccessibilityDiff.compare(legacyChecked, migratedSelected, "en-US", "en-US", density)
    assertThat(matched.findings.single().verdict).isEqualTo(Verdict.MATCHED)

    val legacyPlain = screen(a11yNode("0/1", text = "Row"))
    val migratedUnselected =
      screen(
        a11yNode(
          "c/1",
          compose = true,
          checkable = true,
          checked = false,
          checkedFromSelected = true,
          text = "Row",
        )
      )
    val matchedUnselected =
      AccessibilityDiff.compare(legacyPlain, migratedUnselected, "en-US", "en-US", density)
    val checkUnselected =
      matchedUnselected.findings.single().checks.find { it.dimension == AccessibilityDiff.STATE }
    assertThat(checkUnselected?.verdict).isEqualTo(Verdict.MATCHED)

    val mutant =
      screen(
        a11yNode(
          "c/1",
          compose = true,
          composeRole = ComposeRole.RADIO_BUTTON,
          checkable = true,
          checked = false,
          text = "Opt",
        )
      )
    val res = AccessibilityDiff.compare(legacyChecked, mutant, "en-US", "en-US", density)
    val check = res.findings.single().checks.find { it.dimension == AccessibilityDiff.STATE }
    assertThat(check?.verdict).isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun r8DisabledAndSelectedRadioClick() {
    val legacyDisabled =
      screen(
        a11yNode(
          "0/1",
          enabled = false,
          clickable = true,
          text = "Submit",
          className = "android.widget.Button",
          actions = listOf(A11yAction(A11yAction.Kind.CLICK, "Click me")),
        )
      )
    val migratedDisabled =
      screen(
        a11yNode(
          "c/1",
          compose = true,
          enabled = false,
          clickable = true,
          text = "Submit",
          composeRole = ComposeRole.BUTTON,
          actions = listOf(A11yAction(A11yAction.Kind.CLICK, "Different click label")),
        )
      )
    val matched =
      AccessibilityDiff.compare(legacyDisabled, migratedDisabled, "en-US", "en-US", density)
    val actionCheck =
      matched.findings.single().checks.find { it.dimension == AccessibilityDiff.ACTIONS }
    assertThat(actionCheck?.verdict).isEqualTo(Verdict.MATCHED)
    val labelCheck =
      matched.findings.single().checks.find { it.dimension == AccessibilityDiff.CLICK_LABEL }
    assertThat(labelCheck).isNull()
    // Disabled on both sides is no exception: a disabled button keeps its click on both toolkits,
    // so one that is not clickable at all differs.
    val legacyNotClickable =
      screen(a11yNode("0/1", enabled = false, text = "Submit", className = "android.widget.Button"))
    val notClickable =
      AccessibilityDiff.compare(legacyNotClickable, migratedDisabled, "en-US", "en-US", density)
    assertThat(
        notClickable.findings
          .single()
          .checks
          .single { it.dimension == AccessibilityDiff.ACTIONS }
          .verdict
      )
      .isEqualTo(Verdict.UNMATCHED)

    val legacyRadio =
      screen(
        a11yNode(
          "0/1",
          className = "android.widget.RadioButton",
          checkable = true,
          checked = true,
          clickable = true,
          text = "R",
        )
      )
    val migratedRadio =
      screen(
        a11yNode(
          "c/1",
          compose = true,
          composeRole = ComposeRole.RADIO_BUTTON,
          checkable = true,
          checked = true,
          clickable = false,
          text = "R",
        )
      )
    val matchedRadio =
      AccessibilityDiff.compare(legacyRadio, migratedRadio, "en-US", "en-US", density)
    val radioActionCheck =
      matchedRadio.findings.single().checks.find { it.dimension == AccessibilityDiff.ACTIONS }
    assertThat(radioActionCheck?.verdict).isEqualTo(Verdict.MATCHED)

    val mutant =
      screen(
        a11yNode(
          "c/1",
          compose = true,
          enabled = true,
          clickable = false,
          text = "Submit",
          composeRole = ComposeRole.BUTTON,
        )
      )
    val res =
      AccessibilityDiff.compare(
        screen(
          a11yNode(
            "0/1",
            enabled = true,
            clickable = true,
            text = "Submit",
            className = "android.widget.Button",
          )
        ),
        mutant,
        "en-US",
        "en-US",
        density,
      )
    val check = res.findings.single().checks.find { it.dimension == AccessibilityDiff.ACTIONS }
    assertThat(check?.verdict).isEqualTo(Verdict.UNMATCHED)

    val actionLegacy =
      screen(
        a11yNode(
          "0/1",
          text = "Btn",
          className = "android.widget.Button",
          clickable = true,
          actions = listOf(A11yAction(A11yAction.Kind.CLICK, "Open")),
        )
      )
    val actionMigrated =
      screen(
        a11yNode(
          "c/1",
          compose = true,
          composeRole = ComposeRole.BUTTON,
          clickable = true,
          text = "Btn",
          actions = listOf(A11yAction(A11yAction.Kind.CLICK, null)),
        )
      )
    val clickRes =
      AccessibilityDiff.compare(actionLegacy, actionMigrated, "en-US", "en-US", density)
    val clickCheck =
      clickRes.findings.single().checks.find { it.dimension == AccessibilityDiff.CLICK_LABEL }
    assertThat(clickCheck?.verdict).isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun r9FieldName() {
    val legacy =
      screen(
        a11yNode(
          "0/1",
          editable = true,
          className = "android.widget.EditText",
          hintText = "Username",
        )
      )
    val migrated =
      ScreenState(
        aspects = emptyList(),
        nodes =
          listOf(
            CaptureNode(NodeId("c/1"), null, bounds),
            CaptureNode(NodeId("c/1/0"), NodeId("c/1"), bounds),
          ),
        accessibility =
          AccessibilitySnapshot(
            listOf(
              a11yNode("c/1", compose = true, editable = true),
              a11yNode("c/1/0", compose = true, text = "Username"),
            )
          ),
      )
    val matched = AccessibilityDiff.compare(legacy, migrated, "en-US", "en-US", density)
    val nameCheck =
      matched.findings.single().checks.find { it.dimension == AccessibilityDiff.FIELD_NAME }
    assertThat(nameCheck?.verdict).isEqualTo(Verdict.MATCHED)

    val mutant =
      screen(a11yNode("c/1", compose = true, editable = true, contentDescription = "Field"))
    val res = AccessibilityDiff.compare(legacy, mutant, "en-US", "en-US", density)
    val check = res.findings.single().checks.find { it.dimension == AccessibilityDiff.FIELD_NAME }
    assertThat(check?.verdict).isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun r10FieldValue() {
    val legacy =
      screen(
        a11yNode(
          "0/1",
          editable = true,
          className = "android.widget.EditText",
          text = "Username",
          hintText = "Username",
          showingHintText = true,
        )
      )
    val migrated = screen(a11yNode("c/1", compose = true, editable = true, text = ""))
    val matched = AccessibilityDiff.compare(legacy, migrated, "en-US", "en-US", density)
    val valCheck =
      matched.findings.single().checks.find { it.dimension == AccessibilityDiff.FIELD_VALUE }
    assertThat(valCheck?.verdict).isEqualTo(Verdict.MATCHED)

    val mutant = screen(a11yNode("c/1", compose = true, editable = true, text = "abd"))
    val legacyAbc =
      screen(a11yNode("0/1", editable = true, className = "android.widget.EditText", text = "abc"))
    val res = AccessibilityDiff.compare(legacyAbc, mutant, "en-US", "en-US", density)
    val check = res.findings.single().checks.find { it.dimension == AccessibilityDiff.FIELD_VALUE }
    assertThat(check?.verdict).isEqualTo(Verdict.UNMATCHED)

    val pwLegacy =
      screen(
        a11yNode(
          "0/1",
          editable = true,
          password = true,
          className = "android.widget.EditText",
          text = "••••",
        )
      )
    val pwMigrated =
      screen(a11yNode("c/1", compose = true, editable = true, password = true, text = "****"))
    val pwMatched = AccessibilityDiff.compare(pwLegacy, pwMigrated, "en-US", "en-US", density)
    assertThat(
        pwMatched.findings
          .single()
          .checks
          .find { it.dimension == AccessibilityDiff.FIELD_VALUE }
          ?.verdict
      )
      .isEqualTo(Verdict.MATCHED)

    val pwEmpty =
      screen(a11yNode("c/1", compose = true, editable = true, password = true, text = ""))
    val pwRes = AccessibilityDiff.compare(pwLegacy, pwEmpty, "en-US", "en-US", density)
    assertThat(
        pwRes.findings
          .single()
          .checks
          .find { it.dimension == AccessibilityDiff.FIELD_VALUE }
          ?.verdict
      )
      .isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun r11ErrorSpokenAsSupportingText() {
    val legacy =
      screen(
        a11yNode(
          "0/1",
          editable = true,
          className = "android.widget.EditText",
          contentInvalid = true,
          error = "Bad",
        )
      )
    val migrated =
      ScreenState(
        aspects = emptyList(),
        nodes =
          listOf(
            CaptureNode(NodeId("c/1"), null, bounds),
            CaptureNode(NodeId("c/1/0"), NodeId("c/1"), bounds),
          ),
        accessibility =
          AccessibilitySnapshot(
            listOf(
              a11yNode(
                "c/1",
                compose = true,
                editable = true,
                contentInvalid = true,
                error = "Invalid input",
              ),
              a11yNode("c/1/0", compose = true, text = "Bad"),
            )
          ),
      )
    val matched = AccessibilityDiff.compare(legacy, migrated, "en-US", "en-US", density)
    val errCheck = matched.findings.single().checks.find { it.dimension == AccessibilityDiff.ERROR }
    assertThat(errCheck?.verdict).isEqualTo(Verdict.MATCHED)

    val mutantMissing =
      screen(
        a11yNode(
          "c/1",
          compose = true,
          editable = true,
          contentInvalid = true,
          error = "Invalid input",
        )
      )
    val res1 = AccessibilityDiff.compare(legacy, mutantMissing, "en-US", "en-US", density)
    assertThat(
        res1.findings.single().checks.find { it.dimension == AccessibilityDiff.ERROR }?.verdict
      )
      .isEqualTo(Verdict.UNMATCHED)

    val mutantFlagLost =
      screen(a11yNode("c/1", compose = true, editable = true, contentInvalid = false, error = null))
    val res2 = AccessibilityDiff.compare(legacy, mutantFlagLost, "en-US", "en-US", density)
    assertThat(
        res2.findings
          .single()
          .checks
          .find { it.dimension == AccessibilityDiff.CONTENT_INVALID }
          ?.verdict
      )
      .isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun r12ErrorTextAbsorbed() {
    val legacy =
      ScreenState(
        aspects = emptyList(),
        nodes =
          listOf(
            CaptureNode(NodeId("0/1"), null, bounds),
            CaptureNode(NodeId("0/2"), null, bounds),
          ),
        accessibility =
          AccessibilitySnapshot(
            listOf(
              a11yNode("0/1", editable = true, className = "android.widget.EditText"),
              a11yNode("0/2", text = "Error msg", liveRegion = LiveRegion.NONE),
            )
          ),
      )
    val migrated =
      ScreenState(
        aspects = emptyList(),
        nodes =
          listOf(
            CaptureNode(NodeId("c/1"), null, bounds),
            CaptureNode(NodeId("c/1/0"), NodeId("c/1"), bounds),
          ),
        accessibility =
          AccessibilitySnapshot(
            listOf(
              a11yNode("c/1", compose = true, editable = true),
              a11yNode("c/1/0", compose = true, text = "Error msg", liveRegion = LiveRegion.NONE),
            )
          ),
      )
    val matched = AccessibilityDiff.compare(legacy, migrated, "en-US", "en-US", density)
    val absorbed =
      matched.findings.find { f -> f.checks.any { it.dimension == AccessibilityDiff.MERGED } }
    assertThat(absorbed).isNotNull()
    assertThat(absorbed?.verdict).isEqualTo(Verdict.MATCHED)

    val legacyLivePolite =
      ScreenState(
        aspects = emptyList(),
        nodes =
          listOf(
            CaptureNode(NodeId("0/1"), null, bounds),
            CaptureNode(NodeId("0/2"), null, bounds),
          ),
        accessibility =
          AccessibilitySnapshot(
            listOf(
              a11yNode("0/1", editable = true, className = "android.widget.EditText"),
              a11yNode("0/2", text = "Error msg", liveRegion = LiveRegion.POLITE),
            )
          ),
      )
    val res = AccessibilityDiff.compare(legacyLivePolite, migrated, "en-US", "en-US", density)
    val live =
      res.findings
        .flatMap { it.checks }
        .filter { it.dimension == AccessibilityDiff.LIVE_REGION && it.verdict == Verdict.UNMATCHED }
    assertThat(live).hasSize(1)
    val check = live.single()
    assertThat(check.legacy).isEqualTo("polite")
    assertThat(check.migrated).isEqualTo("none")
    assertThat(res.findings.flatMap { it.checks }.map { it.dimension })
      .doesNotContain(AccessibilityDiff.MERGED)
  }

  /**
   * A text-only stop absorbed into a stop that speaks its text twice keeps its live region if one
   * of the two fragments has it.
   */
  @Test
  fun r12AbsorbedTextSpokenTwiceKeepsItsLiveRegionIfOneFragmentHasIt() {
    val legacy =
      ScreenState(
        aspects = emptyList(),
        nodes =
          listOf(
            CaptureNode(NodeId("0/1"), null, bounds),
            CaptureNode(NodeId("0/2"), null, bounds),
          ),
        accessibility =
          AccessibilitySnapshot(
            listOf(
              a11yNode("0/1", editable = true, className = "android.widget.EditText"),
              a11yNode("0/2", text = "Invalid", liveRegion = LiveRegion.POLITE),
            )
          ),
      )
    val migrated =
      ScreenState(
        aspects = emptyList(),
        nodes =
          listOf(
            CaptureNode(NodeId("c/1"), null, bounds),
            CaptureNode(NodeId("c/1/0"), NodeId("c/1"), bounds),
            CaptureNode(NodeId("c/1/1"), NodeId("c/1"), bounds),
            CaptureNode(NodeId("c/1/2"), NodeId("c/1"), bounds),
          ),
        accessibility =
          AccessibilitySnapshot(
            listOf(
              a11yNode("c/1", compose = true, editable = true),
              a11yNode("c/1/0", compose = true, text = "Invalid"),
              a11yNode("c/1/1", compose = true, text = "Hint"),
              a11yNode("c/1/2", compose = true, text = "Invalid", liveRegion = LiveRegion.POLITE),
            )
          ),
      )
    val res = AccessibilityDiff.compare(legacy, migrated, "en-US", "en-US", density)
    val absorbed =
      res.findings.find { f -> f.checks.any { it.dimension == AccessibilityDiff.MERGED } }
    assertThat(absorbed).isNotNull()
    assertThat(absorbed?.verdict).isEqualTo(Verdict.MATCHED)
  }

  @Test
  fun r13VirtualHostUnverified() {
    val legacy =
      screen(a11yNode("0/1", virtualChildren = true, bounds = PxRect(0f, 0f, 200f, 200f)))
    val inside =
      screen(
        a11yNode("c/1", compose = true, text = "Remove", bounds = PxRect(50f, 50f, 100f, 100f))
      )
    val res1 = AccessibilityDiff.compare(legacy, inside, "en-US", "en-US", density)
    val virtFinding =
      res1.findings.find { f -> f.checks.any { it.dimension == AccessibilityDiff.VIRTUAL } }
    assertThat(virtFinding).isNotNull()
    assertThat(virtFinding?.verdict).isEqualTo(Verdict.UNVERIFIED)

    val outside =
      screen(
        a11yNode("c/1", compose = true, text = "Remove", bounds = PxRect(300f, 300f, 400f, 400f))
      )
    val res2 = AccessibilityDiff.compare(legacy, outside, "en-US", "en-US", density)
    val unexpFinding =
      res2.findings.find { f -> f.checks.any { it.dimension == Finding.UNEXPECTED } }
    assertThat(unexpFinding).isNotNull()
  }

  @Test
  fun r15StopComparesRootLiveRegionOnly() {
    val state =
      ScreenState(
        aspects = emptyList(),
        nodes =
          listOf(
            CaptureNode(NodeId("0/1"), null, bounds),
            CaptureNode(NodeId("0/1/0"), NodeId("0/1"), bounds),
          ),
        accessibility =
          AccessibilitySnapshot(
            listOf(
              a11yNode("0/1", clickable = true, liveRegion = LiveRegion.NONE),
              a11yNode("0/1/0", text = "Child with polite", liveRegion = LiveRegion.POLITE),
            )
          ),
      )
    val stops = AccessibilityStops.build(state)
    assertThat(stops).hasSize(1)
    val stop = stops.single()
    assertThat(stop.liveRegion).isEqualTo(LiveRegion.NONE)
    assertThat(stop.fragments.single().liveRegion).isEqualTo(LiveRegion.POLITE)
  }

  @Test
  fun focusGroupingOneFinding() {
    val legacy = screen(a11yNode("0/1", text = "A, B, C", bounds = PxRect(0f, 0f, 100f, 100f)))
    val migrated =
      ScreenState(
        aspects = emptyList(),
        nodes =
          listOf(
            CaptureNode(NodeId("c/1"), null, PxRect(0f, 0f, 30f, 20f)),
            CaptureNode(NodeId("c/2"), null, PxRect(35f, 0f, 65f, 20f)),
            CaptureNode(NodeId("c/3"), null, PxRect(70f, 0f, 100f, 20f)),
          ),
        accessibility =
          AccessibilitySnapshot(
            listOf(
              a11yNode("c/1", compose = true, text = "A", bounds = PxRect(0f, 0f, 30f, 20f)),
              a11yNode("c/2", compose = true, text = "B", bounds = PxRect(35f, 0f, 65f, 20f)),
              a11yNode("c/3", compose = true, text = "C", bounds = PxRect(70f, 0f, 100f, 20f)),
            )
          ),
      )
    val res = AccessibilityDiff.compare(legacy, migrated, "en-US", "en-US", density)
    val fgFindings =
      res.findings.filter { f -> f.checks.any { it.dimension == AccessibilityDiff.FOCUS_GROUPING } }
    assertThat(fgFindings).hasSize(1)
    assertThat(fgFindings.single().verdict).isEqualTo(Verdict.UNMATCHED)
  }

  /**
   * An empty `EditText` speaks no words and keeps its hint as its name; an empty Compose field that
   * a clickable box wraps speaks its placeholder, a `Text` inside it. The fields pair by their
   * names, not the `EditText` with the box, which has its bounds and overlaps it more than the
   * field does.
   */
  @Test
  fun emptyFieldPairsWithTheFieldNamedAlike_notWithAWrapperAtItsPlace() {
    val legacy =
      screen(
        a11yNode(
          "0/1",
          editable = true,
          clickable = true,
          className = "android.widget.EditText",
          hintText = "Search tags",
          showingHintText = true,
          bounds = PxRect(0f, 0f, 400f, 96f),
        )
      )
    val wrapper =
      a11yNode("c/1", compose = true, clickable = true, bounds = PxRect(0f, 0f, 400f, 96f))
    val field =
      a11yNode(
        "c/1/0",
        compose = true,
        editable = true,
        clickable = true,
        bounds = PxRect(0f, 0f, 336f, 96f),
      )
    val placeholder =
      a11yNode(
        "c/1/0/0",
        compose = true,
        text = "Search tags",
        bounds = PxRect(16f, 24f, 200f, 72f),
      )
    val nodes =
      listOf(
        CaptureNode(wrapper.nodeId, null, wrapper.bounds),
        CaptureNode(field.nodeId, wrapper.nodeId, field.bounds),
        CaptureNode(placeholder.nodeId, field.nodeId, placeholder.bounds),
      )
    val migrated =
      ScreenState(
        aspects = emptyList(),
        nodes = nodes,
        accessibility = AccessibilitySnapshot(listOf(wrapper, field, placeholder)),
      )
    assertThat(AccessibilityStops.build(legacy).single().words).isEmpty()
    assertThat(AccessibilityStops.build(migrated).single { it.editable }.label)
      .isEqualTo("Search tags")
    val res = AccessibilityDiff.compare(legacy, migrated, "en-US", "en-US", density)
    val paired = res.findings.single { it.legacy != null && it.migrated != null }
    assertThat(paired.migrated?.nodeId).isEqualTo(NodeId("c/1/0"))
    assertThat(paired.checks.single { it.dimension == AccessibilityDiff.EDITABLE }.verdict)
      .isEqualTo(Verdict.MATCHED)

    // A field named otherwise at the same place is still the field, and its name differs.
    val renamed =
      ScreenState(
        aspects = emptyList(),
        nodes = migrated.nodes,
        accessibility =
          AccessibilitySnapshot(
            listOf(
              wrapper,
              field,
              a11yNode("c/1/0/0", compose = true, text = "Find", bounds = placeholder.bounds),
            )
          ),
      )
    val other = AccessibilityDiff.compare(legacy, renamed, "en-US", "en-US", density)
    val renamedPair = other.findings.single { it.legacy != null && it.migrated != null }
    assertThat(renamedPair.migrated?.nodeId).isEqualTo(NodeId("c/1/0"))
    assertThat(renamedPair.checks.single { it.dimension == AccessibilityDiff.FIELD_NAME }.verdict)
      .isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun samePlacePairing() {
    val legacy =
      screen(
        a11yNode(
          "0/1",
          className = "android.widget.ImageButton",
          bounds = PxRect(0f, 0f, 96f, 96f),
          contentDescription = "Icon",
        )
      )
    val migrated =
      screen(
        a11yNode(
          "c/1",
          compose = true,
          bounds = PxRect(24f, 24f, 72f, 72f),
          contentDescription = "Different",
        )
      )
    val res = AccessibilityDiff.compare(legacy, migrated, "en-US", "en-US", density)
    assertThat(res.findings).hasSize(1)
    assertThat(res.findings.single().legacy?.nodeId).isEqualTo(NodeId("0/1"))
    assertThat(res.findings.single().migrated?.nodeId).isEqualTo(NodeId("c/1"))

    val screenStop =
      screen(a11yNode("0/1", bounds = PxRect(0f, 0f, 800f, 1600f), text = "Background"))
    val smallStop =
      screen(a11yNode("c/1", compose = true, bounds = PxRect(50f, 50f, 100f, 100f), text = "Small"))
    val notPaired = AccessibilityDiff.compare(screenStop, smallStop, "en-US", "en-US", density)
    assertThat(notPaired.findings).hasSize(2)
  }

  @Test
  fun contentPairingIgnoresPosition() {
    val legacy =
      screen(
        a11yNode(
          "0/1",
          className = "android.widget.Button",
          text = "Log in",
          bounds = PxRect(0f, 0f, 100f, 50f),
        )
      )
    val moved =
      screen(
        a11yNode(
          "c/1",
          compose = true,
          composeRole = ComposeRole.BUTTON,
          text = "Log in",
          bounds = PxRect(0f, 200f, 100f, 250f),
        )
      )
    val res = AccessibilityDiff.compare(legacy, moved, "en-US", "en-US", density)
    assertThat(res.findings).hasSize(1)
    assertThat(res.findings.single().verdict).isEqualTo(Verdict.MATCHED)
  }

  @Test
  fun headingLiveRegionCustomActions() {
    val headingLegacy = screen(a11yNode("0/1", heading = true, text = "H"))
    val headingMigrated = screen(a11yNode("c/1", compose = true, heading = false, text = "H"))
    val resH = AccessibilityDiff.compare(headingLegacy, headingMigrated, "en-US", "en-US", density)
    assertThat(
        resH.findings.single().checks.find { it.dimension == AccessibilityDiff.HEADING }?.verdict
      )
      .isEqualTo(Verdict.UNMATCHED)

    val liveAssertive = screen(a11yNode("0/1", liveRegion = LiveRegion.ASSERTIVE, text = "Alert"))
    val livePolite =
      screen(a11yNode("c/1", compose = true, liveRegion = LiveRegion.POLITE, text = "Alert"))
    val resL = AccessibilityDiff.compare(liveAssertive, livePolite, "en-US", "en-US", density)
    assertThat(
        resL.findings
          .single()
          .checks
          .find { it.dimension == AccessibilityDiff.LIVE_REGION }
          ?.verdict
      )
      .isEqualTo(Verdict.UNMATCHED)

    val customLegacy =
      screen(
        a11yNode(
          "0/1",
          text = "Item",
          actions = listOf(A11yAction(A11yAction.Kind.CUSTOM, "Archive")),
        )
      )
    val customMigrated =
      screen(a11yNode("c/1", compose = true, text = "Item", actions = emptyList()))
    val resC = AccessibilityDiff.compare(customLegacy, customMigrated, "en-US", "en-US", density)
    assertThat(
        resC.findings
          .single()
          .checks
          .find { it.dimension == AccessibilityDiff.CUSTOM_ACTIONS }
          ?.verdict
      )
      .isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun touchTargetIsReportOnlyNote() {
    val touch48 = PxRect(0f, 0f, 96f, 96f) // 48 dp at density 2
    val touch32 = PxRect(0f, 0f, 64f, 64f) // 32 dp at density 2
    val aspect48 =
      AffordanceAspect(
        NodeId("0/1"),
        touch48,
        "view 0/1",
        emptySet(),
        enabled = true,
        checked = null,
      )
    val aspect32 =
      AffordanceAspect(
        NodeId("c/1"),
        touch32,
        "compose c/1",
        emptySet(),
        enabled = true,
        checked = null,
      )

    val legacy48 =
      ScreenState(
        aspects = listOf(aspect48),
        nodes = listOf(CaptureNode(NodeId("0/1"), null, bounds)),
        accessibility =
          AccessibilitySnapshot(listOf(a11yNode("0/1", clickable = true, text = "Btn"))),
      )
    val migrated48 =
      ScreenState(
        aspects =
          listOf(
            AffordanceAspect(
              NodeId("c/1"),
              touch48,
              "compose c/1",
              emptySet(),
              enabled = true,
              checked = null,
            )
          ),
        nodes = listOf(CaptureNode(NodeId("c/1"), null, bounds)),
        accessibility =
          AccessibilitySnapshot(
            listOf(a11yNode("c/1", compose = true, clickable = true, text = "Btn"))
          ),
      )
    val matched = AccessibilityDiff.compare(legacy48, migrated48, "en-US", "en-US", density)
    assertThat(matched.notes).isEmpty()

    val migrated32 =
      ScreenState(
        aspects = listOf(aspect32),
        nodes = listOf(CaptureNode(NodeId("c/1"), null, bounds)),
        accessibility =
          AccessibilitySnapshot(
            listOf(a11yNode("c/1", compose = true, clickable = true, text = "Btn"))
          ),
      )
    val withNote = AccessibilityDiff.compare(legacy48, migrated32, "en-US", "en-US", density)
    assertThat(withNote.notes).hasSize(1)
    val noteCheck = withNote.notes.single().checks.single()
    assertThat(noteCheck.dimension).isEqualTo(AccessibilityDiff.TOUCH_TARGET)
    assertThat(noteCheck.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(withNote.findings.single().verdict).isEqualTo(Verdict.MATCHED)
  }

  @Test
  fun missingSnapshotIsUnverified() {
    val noA11y =
      ScreenState(aspects = emptyList(), nodes = listOf(CaptureNode(NodeId("0/1"), null, bounds)))
    val withA11y = screen(a11yNode("c/1", compose = true, text = "A"))
    val res = AccessibilityDiff.compare(noA11y, withA11y, "en-US", "en-US", density)
    assertThat(res.findings).isEmpty()
    val check = res.screenChecks.single()
    assertThat(check.dimension).isEqualTo(AccessibilityDiff.CAPTURE)
    assertThat(check.verdict).isEqualTo(Verdict.UNVERIFIED)
  }

  @Test
  fun teammatePasswordToggle() {
    val legacy =
      screen(
        a11yNode(
          "0/1",
          className = "android.widget.ImageButton",
          contentDescription = "Show password",
          checkable = true,
          checked = false,
          clickable = true,
          bounds = PxRect(100f, 0f, 150f, 50f),
        )
      )
    val migrated =
      screen(
        a11yNode(
          "c/1",
          compose = true,
          composeRole = ComposeRole.BUTTON,
          contentDescription = null,
          text = null,
          checkable = false,
          checked = false,
          clickable = true,
          bounds = PxRect(100f, 0f, 150f, 50f),
        )
      )
    val res = AccessibilityDiff.compare(legacy, migrated, "en-US", "en-US", density)
    val finding = res.findings.single()
    val labelCheck = finding.checks.find { it.dimension == AccessibilityDiff.LABEL }
    val stateCheck = finding.checks.find { it.dimension == AccessibilityDiff.STATE }
    assertThat(labelCheck?.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(labelCheck?.legacy).isEqualTo("\"Show password\"")
    assertThat(labelCheck?.migrated).isEqualTo("\"\"")
    assertThat(stateCheck?.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(stateCheck?.legacy).isEqualTo("false")
    assertThat(stateCheck?.migrated).isEqualTo("none")
  }

  /** A merging stop that speaks nothing is not text-only, so R12 cannot absorb it vacuously. */
  @Test
  fun r12EmptyStopIsNotAbsorbed() {
    val legacy =
      screen(a11yNode("0/1", text = "Save", clickable = true, className = "android.widget.Button"))
    val migrated =
      tree(
        a11yNode(
          "c/1",
          compose = true,
          text = "Save",
          clickable = true,
          composeRole = ComposeRole.BUTTON,
        ) to null,
        a11yNode("c/2", compose = true, mergesDescendants = true) to null,
      )
    val res = AccessibilityDiff.compare(legacy, migrated, "en-US", "en-US", density)
    val unexpected = res.findings.single { it.migrated?.nodeId == NodeId("c/2") }
    assertThat(unexpected.checks.single().dimension).isEqualTo(Finding.UNEXPECTED)
    assertThat(unexpected.verdict).isEqualTo(Verdict.UNMATCHED)
  }

  /**
   * A text that the migrated side speaks twice (inside its button and as a stop of its own) is not
   * absorbed into the legacy button that speaks it once.
   */
  @Test
  fun r12TextSpokenTwiceOnOneSide_isNotAbsorbed() {
    val legacy =
      screen(
        a11yNode("0/1", text = "Delete item", clickable = true, className = "android.widget.Button")
      )
    val migrated =
      tree(
        a11yNode(
          "c/1",
          compose = true,
          text = "Delete item",
          clickable = true,
          mergesDescendants = true,
          composeRole = ComposeRole.BUTTON,
        ) to null,
        a11yNode("c/2", compose = true, text = "Delete item") to null,
      )
    val res = AccessibilityDiff.compare(legacy, migrated, "en-US", "en-US", density)
    val extra = res.findings.single { it.migrated?.nodeId == NodeId("c/2") }
    assertThat(extra.checks.single().dimension).isEqualTo(Finding.UNEXPECTED)
    assertThat(res.findings.none { f -> f.checks.any { it.dimension == AccessibilityDiff.MERGED } })
      .isTrue()
  }

  /** A center exactly on the bottom edge of the absorbing stop is inside it. */
  @Test
  fun centerOnTheBottomEdge_isAbsorbed() {
    val legacy =
      tree(
        a11yNode("0/1", editable = true, className = "android.widget.EditText") to null,
        a11yNode("0/2", text = "Error msg", bounds = PxRect(0f, 40f, 100f, 60f)) to null,
      )
    val migrated =
      tree(
        a11yNode("c/1", compose = true, editable = true) to null,
        a11yNode(
          "c/1/0",
          compose = true,
          text = "Error msg",
          bounds = PxRect(0f, 30f, 100f, 50f),
        ) to "c/1",
      )
    val res = AccessibilityDiff.compare(legacy, migrated, "en-US", "en-US", density)
    val absorbed =
      res.findings.single { f -> f.checks.any { it.dimension == AccessibilityDiff.MERGED } }
    assertThat(absorbed.verdict).isEqualTo(Verdict.MATCHED)
  }

  /** Paired stops compare the live regions of the fragments both speak, not only of the roots. */
  @Test
  fun r15LiveRegionOnAMergedChild_isComparedForPairedStops() {
    fun row(prefix: String, compose: Boolean, childRegion: LiveRegion) =
      tree(
        a11yNode(prefix, compose = compose, clickable = true, mergesDescendants = compose) to null,
        a11yNode("$prefix/0", compose = compose, text = "Uploading", liveRegion = childRegion) to
          prefix,
      )
    val legacy = row("0/1", compose = false, LiveRegion.POLITE)

    val equivalent = row("c/1", compose = true, LiveRegion.POLITE)
    val matched = AccessibilityDiff.compare(legacy, equivalent, "en-US", "en-US", density)
    assertThat(matched.findings.single().verdict).isEqualTo(Verdict.MATCHED)

    val mutant = row("c/1", compose = true, LiveRegion.NONE)
    val res = AccessibilityDiff.compare(legacy, mutant, "en-US", "en-US", density)
    val check =
      res.findings.single().checks.single { it.dimension == AccessibilityDiff.LIVE_REGION }
    assertThat(check.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(check.legacy).isEqualTo("polite")
    assertThat(check.migrated).isEqualTo("none")
  }

  /** A screen of [nodes], each with the id of its parent (or `null`), in capture order. */
  private fun tree(vararg nodes: Pair<A11yNode, String?>) =
    ScreenState(
      aspects = emptyList(),
      nodes =
        nodes.map { (node, parent) ->
          CaptureNode(node.nodeId, parent?.let(::NodeId), node.bounds)
        },
      accessibility = AccessibilitySnapshot(nodes.map { it.first }),
    )

  private fun a11yNode(
    id: String,
    compose: Boolean = false,
    text: String? = null,
    contentDescription: String? = null,
    className: String? = null,
    composeRole: ComposeRole? = null,
    roleDescription: String? = null,
    checkable: Boolean = false,
    checked: Boolean = false,
    checkedFromSelected: Boolean = false,
    enabled: Boolean = true,
    clickable: Boolean = false,
    editable: Boolean = false,
    password: Boolean = false,
    contentInvalid: Boolean = false,
    error: String? = null,
    hintText: String? = null,
    showingHintText: Boolean = false,
    heading: Boolean = false,
    liveRegion: LiveRegion = LiveRegion.NONE,
    virtualChildren: Boolean = false,
    mergesDescendants: Boolean = false,
    bounds: PxRect = this.bounds,
    actions: List<A11yAction> = emptyList(),
  ) =
    A11yNode(
      nodeId = NodeId(id),
      bounds = bounds,
      provenance = "node $id",
      compose = compose,
      text = text,
      contentDescription = contentDescription,
      className = className,
      composeRole = composeRole,
      roleDescription = roleDescription,
      checkable = checkable,
      checked = checked,
      checkedFromSelected = checkedFromSelected,
      enabled = enabled,
      clickable = clickable,
      editable = editable,
      password = password,
      contentInvalid = contentInvalid,
      error = error,
      hintText = hintText,
      showingHintText = showingHintText,
      heading = heading,
      liveRegion = liveRegion,
      virtualChildren = virtualChildren,
      mergesDescendants = mergesDescendants,
      actions = actions,
    )

  private fun screen(node: A11yNode) =
    ScreenState(
      aspects = emptyList(),
      nodes = listOf(CaptureNode(node.nodeId, null, node.bounds)),
      accessibility = AccessibilitySnapshot(listOf(node)),
    )
}
