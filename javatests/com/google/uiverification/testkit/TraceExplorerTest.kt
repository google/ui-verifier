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

package com.google.uiverification.testkit

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.AffordanceAspect
import com.google.uiverification.aspect.CaptureConditions
import com.google.uiverification.aspect.CaptureNode
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.CaptureWindow
import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.aspect.HintAspect
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.ScreenState
import com.google.uiverification.diff.ActionKind
import com.google.uiverification.diff.ScreenAnalysis
import java.io.File
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/**
 * Tests [TraceExplorer] state discovery, IME action gating, and auto-trace explore/replay modes.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(AndroidJUnit4::class)
class TraceExplorerTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
  @get:Rule val folder = TemporaryFolder()

  private val capture = VerifierCapture(rule)

  @Test
  fun explorerDiscoversStatesAndNovelty() {
    val seam = SampleSeam(SampleActivity.LEGACY)
    val result = capture.explore(seam, maxDepth = 2)

    assertThat(result.states).isNotEmpty()
    assertThat(result.edges).isNotEmpty()

    // Root state exists
    val rootState = result.states[result.rootHash]
    assertThat(rootState).isNotNull()
    val checkedRootState = checkNotNull(rootState) { "Root state is missing" }
    assertThat(checkedRootState.depth).isEqualTo(0)

    // At least one edge leads to a new state showing DETAILS
    var foundDetails = false
    for (state in result.states.values) {
      if ("DETAILS" in state.description) {
        foundDetails = true
        break
      }
    }
    assertThat(foundDetails).isTrue()
  }

  @Test
  fun imeRestrictedToFocusedField() {
    val window = CaptureWindow(0, PxRect(0f, 0f, 400f, 800f), null, null)
    val rootId = NodeId("0")
    val focusedId = NodeId("0/1")
    val unfocusedId = NodeId("0/2")

    val nodes =
      listOf(
        CaptureNode(rootId, null, PxRect(0f, 0f, 400f, 800f)),
        CaptureNode(focusedId, rootId, PxRect(10f, 10f, 300f, 60f)),
        CaptureNode(unfocusedId, rootId, PxRect(10f, 80f, 300f, 130f)),
      )
    val aspects =
      listOf(
        HintAspect(focusedId, PxRect(10f, 10f, 300f, 60f), "p", "Focused", 1, 30f, 30f, null),
        AffordanceAspect(
          focusedId,
          PxRect(10f, 10f, 300f, 60f),
          "aff",
          setOf(AffordanceAspect.Action.CLICK, AffordanceAspect.Action.EDIT),
          enabled = true,
          checked = null,
          focused = true,
        ),
        HintAspect(
          unfocusedId,
          PxRect(10f, 80f, 300f, 130f),
          "p",
          "Unfocused",
          1,
          100f,
          100f,
          null,
        ),
        AffordanceAspect(
          unfocusedId,
          PxRect(10f, 80f, 300f, 130f),
          "aff",
          setOf(AffordanceAspect.Action.CLICK, AffordanceAspect.Action.EDIT),
          enabled = true,
          checked = null,
          focused = false,
        ),
      )

    val screen =
      CaptureResult(
        density = 1f,
        conditions = CaptureConditions(360, 640, 1f, CaptureConditions.LayoutDirection.LTR, false),
        state = ScreenState(aspects = aspects, nodes = nodes, windows = listOf(window)),
      )
    val analysis = ScreenAnalysis(screen)
    val offered = analysis.actions()

    // Focused field offers IME
    var focusedHasIme = false
    var unfocusedHasIme = false
    for (action in offered) {
      if (action.kind == ActionKind.IME) {
        if ("Focused" in action.label) focusedHasIme = true
        if ("Unfocused" in action.label) unfocusedHasIme = true
      }
    }
    assertThat(focusedHasIme).isTrue()
    assertThat(unfocusedHasIme).isFalse()
  }

  @Test
  fun autoTracesExploreModeWithNonEmptyMigrationTargets() {
    val seam =
      object : VerifierSeam() {
        override val autoTraces = true

        override fun seed() {}

        override fun launchIntent(context: Context) =
          Intent(context, SampleActivity::class.java)
            .putExtra(SampleActivity.VARIANT, SampleActivity.LEGACY)

        // Seams return migration roots in BOTH apps (e.g. android.R.id.content)
        override fun migrationTargets(activity: Activity): List<View> =
          listOf(activity.findViewById(android.R.id.content))

        override fun profiles() = listOf(DisplayProfile.PHONE_COMPACT)
      }

    System.setProperty(VerifierCapture.AUTOTRACES_PROPERTY, VerifierCapture.EXPLORE)
    try {
      val dir = folder.newFolder("auto_explore_test")
      val captures = capture.capture(seam, dir)

      val profileCaptures = captures.values.first()
      assertThat(profileCaptures.traces).isNotEmpty()
      for (trace in profileCaptures.traces) {
        assertThat(trace.name).startsWith(VerifierCapture.AUTO_TRACE_PREFIX)
      }

      val persisted =
        File(File(dir, DisplayProfile.PHONE_COMPACT.name), AutoTracesJson.AUTOTRACES_FILE)
      assertThat(persisted.isFile).isTrue()
    } finally {
      System.clearProperty(VerifierCapture.AUTOTRACES_PROPERTY)
    }
  }

  @Test
  fun autoTracesReplayModeWithoutBaselineFailsFast() {
    val seam =
      object : VerifierSeam() {
        override val autoTraces = true

        override fun seed() {}

        override fun launchIntent(context: Context) =
          Intent(context, SampleActivity::class.java)
            .putExtra(SampleActivity.VARIANT, SampleActivity.MIGRATED)

        override fun migrationTargets(activity: Activity) =
          listOf(activity.findViewById<View>(android.R.id.content))

        override fun profiles() = listOf(DisplayProfile.PHONE_COMPACT)
      }

    val dir = folder.newFolder("migrated_auto_test")
    val error = assertThrows(IllegalStateException::class.java) { capture.capture(seam, dir) }
    assertThat(error.message).contains("autoTraces requires baseline traces from a legacy capture")
  }
}
