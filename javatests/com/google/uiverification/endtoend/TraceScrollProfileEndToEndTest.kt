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

import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.aspect.Fact
import com.google.uiverification.aspect.SwipeDirection
import com.google.uiverification.aspect.TargetResolution
import com.google.uiverification.aspect.TraceCapture
import com.google.uiverification.aspect.TraceJson
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.capture.TraceScenario
import com.google.uiverification.diff.ReportText
import com.google.uiverification.diff.TraceDiff
import com.google.uiverification.diff.TraceDiffReport
import com.google.uiverification.diff.Verdict
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A scroll step on a screen that scrolls on one display profile and fits on another
 * ([TargetResolution.NOT_APPLICABLE], docs/diff.md "Interaction traces").
 *
 * The screen is a title and ten rows of 90 dp, 990 dp in all: a View `ScrollView` against a Compose
 * `Column` with `verticalScroll`. It scrolls on `phone_compact` (640 dp high) and fits on `tablet`
 * (1280 dp high). The trace scrolls the content by the title and clicks the last row, as the
 * explorer synthesizes it on the first profile. The hypotheses checked: on the tablet neither
 * toolkit reports the container as scrollable (`AccessibilityNodeInfo.isScrollable` of a
 * `ScrollView` whose child fits, a Compose scroll axis range of maximum 0), so the step does not
 * apply on both and the trace goes on; on the phone both scroll. Mutants: a migrated screen that
 * lost its scroll on the phone, and one that scrolls on the tablet where the legacy screen fits.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TraceScrollProfileEndToEndTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

  private val harness = TraceHarness(rule)

  private val actions =
    listOf(
      UiAction.Swipe(UiTarget(text = TITLE, scrollable = true), SwipeDirection.UP),
      UiAction.Click(UiTarget(text = LAST_ROW)),
    )

  @Before
  fun setUp() {
    harness.setUp()
  }

  @After
  fun tearDown() {
    harness.tearDown()
  }

  @Test
  @Config(qualifiers = DisplayProfile.TABLET_QUALIFIERS)
  fun tablet_contentFits_scrollDoesNotApplyOnBoth_andTheTraceGoesOn() {
    val legacy = harness.run("scroll", actions) { scrollView(it) }
    val migrated = harness.run("scroll", actions) { scrollColumn(it) }

    assertThat(legacy.steps).hasSize(2)
    assertThat(migrated.steps).hasSize(2)
    assertThat(legacy.steps[0].resolution).isEqualTo(TargetResolution.NOT_APPLICABLE)
    assertThat(migrated.steps[0].resolution).isEqualTo(TargetResolution.NOT_APPLICABLE)
    // The screen as it is is the step's settled screen.
    assertThat(legacy.steps[0].settled).isNotNull()
    assertThat(legacy.steps[1].resolution).isEqualTo(TargetResolution.RESOLVED)
    val report = diff(legacy, migrated)
    assertMatched(report)
    assertThat(report.steps).hasSize(2)
    assertThat(report.steps[0].checks.single { it.dimension == TraceDiff.ACTION_TARGET }.legacy)
      .isEqualTo("not applicable")
    assertThat(report.steps[1].checks.single { it.dimension == CLICKED }.legacy).isEqualTo(LAST_ROW)
  }

  @Test
  @Config(qualifiers = DisplayProfile.TABLET_QUALIFIERS)
  fun tablet_migratedScrollsWhereLegacyFits_isUnmatched() {
    val legacy = harness.run("scroll", actions) { scrollView(it) }
    val migrated = harness.run("scroll", actions) { scrollColumn(it, extraBottomDp = 600) }

    assertThat(migrated.steps[0].resolution).isEqualTo(TargetResolution.RESOLVED)
    val report = diff(legacy, migrated)
    assertCaughtTarget(report, "not applicable", "resolved")
  }

  @Test
  @Config(qualifiers = DisplayProfile.PHONE_COMPACT_QUALIFIERS)
  fun phone_contentScrolls_bothScroll_andMatch() {
    val legacy = harness.run("scroll", actions) { scrollView(it) }
    val migrated = harness.run("scroll", actions) { scrollColumn(it) }

    assertThat(legacy.steps).hasSize(2)
    assertThat(migrated.steps).hasSize(2)
    assertThat(legacy.steps[0].resolution).isEqualTo(TargetResolution.RESOLVED)
    assertThat(migrated.steps[0].resolution).isEqualTo(TargetResolution.RESOLVED)
    val report = diff(legacy, migrated)
    assertMatched(report)
    assertThat(report.steps).hasSize(2)
    assertThat(report.steps[1].checks.single { it.dimension == CLICKED }.legacy).isEqualTo(LAST_ROW)
  }

  @Test
  @Config(qualifiers = DisplayProfile.PHONE_COMPACT_QUALIFIERS)
  fun phone_migrationLostTheScroll_isUnmatched() {
    val legacy = harness.run("scroll", actions) { scrollView(it) }
    val migrated = harness.run("scroll", actions) { scrollColumn(it, scrolls = false) }

    assertThat(migrated.steps[0].resolution).isEqualTo(TargetResolution.NOT_APPLICABLE)
    val report = diff(legacy, migrated)
    assertCaughtTarget(report, "resolved", "not applicable")
  }

  // The explorer's nameless scroll, UiTarget(scrollable = true), on a screen with nothing named to
  // scroll by: without `scrollable` it names the whole screen, which is shown, so a screen on which
  // nothing scrolls does not apply.

  private val namelessActions =
    listOf(
      UiAction.Swipe(UiTarget(scrollable = true), SwipeDirection.UP),
      UiAction.Click(UiTarget(text = LAST_ROW)),
    )

  @Test
  @Config(qualifiers = DisplayProfile.TABLET_QUALIFIERS)
  fun tablet_namelessScroll_contentFits_doesNotApplyOnBoth_andMatches() {
    val legacy = harness.run("nameless", namelessActions) { scrollView(it) }
    val migrated = harness.run("nameless", namelessActions) { scrollColumn(it) }

    assertThat(legacy.steps).hasSize(2)
    assertThat(migrated.steps).hasSize(2)
    assertThat(legacy.steps[0].exception).isNull()
    assertThat(migrated.steps[0].exception).isNull()
    assertThat(legacy.steps[0].resolution).isEqualTo(TargetResolution.NOT_APPLICABLE)
    assertThat(migrated.steps[0].resolution).isEqualTo(TargetResolution.NOT_APPLICABLE)
    val report = diff(legacy, migrated)
    assertMatched(report)
    assertThat(report.steps).hasSize(2)
    val check = report.steps[0].checks.single { it.dimension == TraceDiff.ACTION_TARGET }
    assertThat(check.legacy).isEqualTo("not applicable")
    assertThat(report.steps[1].checks.single { it.dimension == CLICKED }.legacy).isEqualTo(LAST_ROW)
  }

  @Test
  @Config(qualifiers = DisplayProfile.TABLET_QUALIFIERS)
  fun tablet_namelessScroll_migrationScrollsWhereLegacyFits_isUnmatched() {
    val legacy = harness.run("nameless", namelessActions) { scrollView(it) }
    val migrated =
      harness.run("nameless", namelessActions) { scrollColumn(it, extraBottomDp = 600) }

    assertThat(legacy.steps[0].exception).isNull()
    assertThat(legacy.steps[0].resolution).isEqualTo(TargetResolution.NOT_APPLICABLE)
    assertThat(migrated.steps[0].resolution).isEqualTo(TargetResolution.RESOLVED)
    val report = diff(legacy, migrated)
    assertCaughtTarget(report, "not applicable", "resolved")
  }

  private fun diff(legacy: TraceCapture, migrated: TraceCapture): TraceDiffReport {
    val legacyRead = TraceJson.read(TraceJson.write(legacy))
    val migratedRead = TraceJson.read(TraceJson.write(migrated))
    assertThat(legacyRead).isEqualTo(legacy)
    assertThat(migratedRead).isEqualTo(migrated)
    return TraceDiff.diff(legacyRead, migratedRead)
  }

  private fun assertMatched(report: TraceDiffReport) {
    val summary = ReportText.summary(report)
    assertWithMessage(summary).that(report.stop).isNull()
    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.MATCHED)
  }

  private fun assertCaughtTarget(report: TraceDiffReport, legacy: String, migrated: String) {
    val summary = ReportText.summary(report)
    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.UNMATCHED)
    assertWithMessage(summary).that(report.steps).hasSize(1)
    val check = report.steps[0].checks.single { it.dimension == TraceDiff.ACTION_TARGET }
    assertWithMessage(summary).that(check.verdict).isEqualTo(Verdict.UNMATCHED)
    assertWithMessage(summary).that(check.legacy).isEqualTo(legacy)
    assertWithMessage(summary).that(check.migrated).isEqualTo(migrated)
    assertWithMessage(summary).that(report.stop).isNotNull()
  }

  // A title and ten rows of 90 dp; a click on a row records it.

  private fun scrollView(activity: ComponentActivity): TraceScenario {
    var clicked = ""
    val column = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    column.addView(row(activity, TITLE, clickable = false) {})
    for (name in ROWS) {
      column.addView(row(activity, name, clickable = true) { clicked = name })
    }
    val scroll = ScrollView(activity).apply { addView(column, MATCH_PARENT, WRAP_CONTENT) }
    return TraceScenario(
      root = harness.mountView(activity, scroll),
      stateProbe = { listOf(Fact(CLICKED, clicked)) },
    )
  }

  private fun row(
    activity: ComponentActivity,
    name: String,
    clickable: Boolean,
    onClick: () -> Unit,
  ): TextView =
    harness.text(activity, name).apply {
      layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, harness.px(activity, ROW_DP))
      setPadding(harness.px(activity, 16), 0, 0, 0)
      if (clickable) setOnClickListener { onClick() }
    }

  private fun scrollColumn(
    activity: ComponentActivity,
    scrolls: Boolean = true,
    extraBottomDp: Int = 0,
  ): TraceScenario {
    var clicked = ""
    val root =
      harness.mountCompose(activity) {
        val scroll = if (scrolls) Modifier.verticalScroll(rememberScrollState()) else Modifier
        Column(Modifier.fillMaxSize().then(scroll)) {
          BasicText(
            TITLE,
            Modifier.fillMaxWidth().height(ROW_DP.dp).padding(start = 16.dp),
            style = harness.redStyle,
          )
          for (name in ROWS) {
            BasicText(
              name,
              Modifier.fillMaxWidth()
                .height(ROW_DP.dp)
                .clickable { clicked = name }
                .padding(start = 16.dp),
              style = harness.redStyle,
            )
          }
          if (extraBottomDp > 0) Spacer(Modifier.height(extraBottomDp.dp))
        }
      }
    return TraceScenario(root = root, stateProbe = { listOf(Fact(CLICKED, clicked)) })
  }

  private companion object {
    const val TITLE = "What would you like to report?"
    const val CLICKED = "clicked"
    const val ROW_DP = 90
    val ROWS = (1..10).map { "Row $it" }
    val LAST_ROW = ROWS.last()
  }
}
