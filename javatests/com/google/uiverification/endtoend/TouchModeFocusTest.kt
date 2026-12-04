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

package com.google.uiverification.endtoend

import android.view.ContextThemeWrapper
import android.widget.Button
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button as ComposeButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.AffordanceAspect
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.capture.TraceScenario
import com.google.uiverification.diff.AffordanceDiff
import com.google.uiverification.diff.Check
import com.google.uiverification.diff.Finding
import com.google.uiverification.diff.ReportText
import com.google.uiverification.diff.Verdict
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Screens open in touch mode, as on a device that the user touches (`VerifierCapture` and
 * [TraceHarness] set it): no View takes the focus at launch unless the app requests it.
 * - Clicks and text input still reach their Views and callbacks in touch mode.
 * - A migrated screen that focuses its field at launch (`LaunchedEffect { requestFocus() }`)
 *   against a legacy screen that does not is UNMATCHED on the initial screen.
 *
 * [TraceHarness] mounts the screens after the activity's first traversal, so these tests do not
 * check what a window focuses by itself at launch; `testkit/TouchModeCaptureTest` checks that,
 * through the capture's own launch (docs/test_kit.md, "Touch mode").
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TouchModeFocusTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
  private val harness = TraceHarness(rule)

  @Before
  fun setUp() {
    harness.setUp()
  }

  @After
  fun tearDown() {
    harness.tearDown()
  }

  @Test
  fun allUiInteractions_andCallbacks_workOneHundredPercent() {
    var viewButtonClicked = false
    var viewSubmittedText = ""

    val actions =
      listOf(
        UiAction.Click(UiTarget(hint = "Username")),
        UiAction.SetText(UiTarget(hint = "Username"), "testuser"),
        UiAction.Click(UiTarget(text = "Submit")),
      )

    fun buildView(activity: ComponentActivity): TraceScenario {
      val themed = ContextThemeWrapper(activity, R.style.Theme_Material3_Light_NoActionBar)
      val layout =
        LinearLayout(themed).apply {
          orientation = LinearLayout.VERTICAL
          setPadding(32, 32, 32, 32)
          val til = TextInputLayout(context).apply { hint = "Username" }
          val et = TextInputEditText(til.context)
          til.addView(et)
          addView(til)

          val btn =
            Button(context).apply {
              text = "Submit"
              isAllCaps = false
              setOnClickListener {
                viewButtonClicked = true
                viewSubmittedText = et.text?.toString().orEmpty()
              }
            }
          addView(btn)
        }
      val root = harness.mountView(activity, layout)
      return TraceScenario(root = root, sideEffectSource = harness.sideEffects(activity))
    }

    val capture = harness.run("touch_action_interaction_test", actions, build = ::buildView)
    for (step in capture.steps) {
      assertThat(step.targetResolved).isTrue()
      assertThat(step.exception).isNull()
      assertThat(step.unverifiedReason).isNull()
    }
    assertThat(viewButtonClicked).isTrue()
    assertThat(viewSubmittedText).isEqualTo("testuser")
  }

  @Test
  fun autofocusAtLaunch_caughtAsUnmatched_atStep0() {
    var viewSubmitted = ""
    var composeSubmitted = ""

    val actions =
      listOf(
        UiAction.Click(UiTarget(hint = "Username")),
        UiAction.SetText(UiTarget(hint = "Username"), "admin"),
        UiAction.Click(UiTarget(text = "Submit")),
      )

    fun buildLegacy(activity: ComponentActivity): TraceScenario {
      val themed = ContextThemeWrapper(activity, R.style.Theme_Material3_Light_NoActionBar)
      val layout =
        LinearLayout(themed).apply {
          orientation = LinearLayout.VERTICAL
          setPadding(32, 32, 32, 32)
          val til =
            TextInputLayout(context, null, R.attr.textInputFilledStyle).apply { hint = "Username" }
          val et = TextInputEditText(til.context)
          til.addView(et)
          addView(til)

          val btn =
            Button(context).apply {
              text = "Submit"
              isAllCaps = false
              setOnClickListener { viewSubmitted = et.text?.toString().orEmpty() }
            }
          addView(btn)
        }
      val root = harness.mountView(activity, layout)
      return TraceScenario(root = root, sideEffectSource = harness.sideEffects(activity))
    }

    @Suppress("DEPRECATION")
    fun buildComposeGolden(activity: ComponentActivity): TraceScenario {
      val root =
        harness.mountCompose(activity) {
          var text by remember { mutableStateOf("") }
          Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            TextField(
              value = text,
              onValueChange = { text = it },
              label = { Text("Username") },
              modifier = Modifier.fillMaxWidth(),
            )
            ComposeButton(onClick = { composeSubmitted = text }) { Text("Submit") }
          }
        }
      return TraceScenario(root = root, sideEffectSource = harness.sideEffects(activity))
    }

    @Suppress("DEPRECATION")
    fun buildComposeAutofocusMutant(activity: ComponentActivity): TraceScenario {
      val root =
        harness.mountCompose(activity) {
          var text by remember { mutableStateOf("") }
          val focusRequester = remember { FocusRequester() }
          Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            TextField(
              value = text,
              onValueChange = { text = it },
              label = { Text("Username") },
              modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
            )
            ComposeButton(onClick = { composeSubmitted = text }) { Text("Submit") }
          }
          LaunchedEffect(Unit) { focusRequester.requestFocus() }
        }
      return TraceScenario(root = root, sideEffectSource = harness.sideEffects(activity))
    }

    // Golden check: neither field is focused at launch, interactions succeed, and behavior matches.
    val goldenReport =
      harness.runAndDiff("golden", actions, legacy = ::buildLegacy, migrated = ::buildComposeGolden)
    val goldenSummary = ReportText.summary(goldenReport)
    assertWithMessage(goldenSummary).that(goldenReport.developerVerdict).isEqualTo(Verdict.MATCHED)
    val goldenFocus =
      checkNotNull(fieldFocus(goldenReport.initialReport.states)) {
        "Golden initial report has no field focus"
      }
    assertWithMessage(goldenSummary).that(goldenFocus.verdict).isEqualTo(Verdict.MATCHED)
    assertWithMessage(goldenSummary).that(goldenFocus.migrated).isEqualTo("false")
    assertThat(viewSubmitted).isEqualTo("admin")
    assertThat(composeSubmitted).isEqualTo("admin")

    // Autofocus mutant check: requesting focus at launch diverges initial state (step 0).
    val mutantReport =
      harness.runAndDiff(
        "autofocus_mutant",
        actions,
        legacy = ::buildLegacy,
        migrated = ::buildComposeAutofocusMutant,
      )
    val mutantSummary = ReportText.summary(mutantReport)
    assertWithMessage(mutantSummary).that(mutantReport.verdict).isEqualTo(Verdict.UNMATCHED)
    assertWithMessage(mutantSummary)
      .that(mutantReport.developerVerdict)
      .isEqualTo(Verdict.UNMATCHED)
    assertWithMessage(mutantSummary)
      .that(mutantReport.initialReport.verdict)
      .isEqualTo(Verdict.UNMATCHED)

    // Initial screen state findings must report the unwanted autofocus on the text field.
    val mutantFocus =
      checkNotNull(fieldFocus(mutantReport.initialReport.states)) {
        "Mutant initial report has no field focus"
      }
    assertWithMessage(mutantSummary).that(mutantFocus.verdict).isEqualTo(Verdict.UNMATCHED)
    assertWithMessage(mutantSummary).that(mutantFocus.legacy).isEqualTo("false")
    assertWithMessage(mutantSummary).that(mutantFocus.migrated).isEqualTo("true")
  }

  private fun fieldFocus(states: List<Finding>): Check? {
    for (finding in states) {
      val migrated = finding.migrated as? AffordanceAspect ?: continue
      if (AffordanceAspect.Action.EDIT !in migrated.actions) continue
      return finding.checks.firstOrNull { it.dimension == AffordanceDiff.FOCUSED }
    }
    return null
  }
}
