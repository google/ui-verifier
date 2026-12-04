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
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.CaptureFiles
import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.aspect.Fact
import com.google.uiverification.aspect.SwipeDirection
import com.google.uiverification.aspect.TargetResolution
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.capture.CaptureExtras
import com.google.uiverification.diff.Category
import com.google.uiverification.diff.EquivalenceReport
import com.google.uiverification.diff.EquivalenceMatcher
import com.google.uiverification.diff.TraceDiff
import com.google.uiverification.diff.Verdict
import java.io.File
import kotlin.math.roundToInt
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/**
 * Checks a suggested trace whose chain of scrolls, planned on `phone_compact`, overshoots on
 * `phone_tall` (docs/trace_coverage.md, "Checking the suggested traces"). The screen is a title and
 * thirty rows of 90 dp; the trace swipes the list up twice (by the title, then by `Row 8`, which
 * both profiles show after the first swipe) and clicks `Row 12`, which is on the screen after two
 * swipes on `phone_compact` and above it on `phone_tall`, where a swipe moves the content by a
 * share of a taller viewport. The replay check keeps the whole trace on `phone_compact` and limits
 * it to the two swipes on `phone_tall`; the legacy and the migrated captures run the same steps on
 * each profile, and a migration that lost the scroll is still `UNMATCHED` on `phone_compact`.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SuggestedScrollChainCaptureTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
  @get:Rule val folder = TemporaryFolder()

  // As the explorer names a scroll: by a text that the scrolling container shows at that step.
  private val chain =
    UiTrace(
      "cov_00",
      listOf(
        UiAction.Swipe(UiTarget(text = TITLE, scrollable = true), SwipeDirection.UP),
        UiAction.Swipe(UiTarget(text = "Row 8", scrollable = true), SwipeDirection.UP),
        UiAction.Click(UiTarget(text = TARGET)),
      ),
    )

  @Test
  fun aScrollChainThatOvershootsOnTheTallerProfile_isLimitedThereOnly() {
    val check =
      VerifierCapture(rule)
        .checkSuggested(
          ChainSeam(ScrollChainActivity.LEGACY, listOf(chain)),
          listOf(chain),
          PROFILES,
          strict = false,
          extras = CaptureExtras.NONE,
        )

    val suggested = check.kept.single()
    // The first profile, where the trace was planned, keeps all its steps.
    assertWithMessage(check.cuts.toString()).that(suggested.actions).isEqualTo(chain.actions)
    assertThat(suggested.stepsOn).containsExactly(TALL, 2)
    assertThat(check.droppedSteps).isEqualTo(0)
    assertThat(check.cuts.single())
      .isEqualTo(
        "$TALL/cov_00 step 2 (${chain.actions[2]}): UNRESOLVED; runs 2 of 3 steps on $TALL"
      )

    // The suggestion, frozen into the seam of both apps.
    val legacy = capture(ScrollChainActivity.LEGACY, suggested)
    val migrated = capture(ScrollChainActivity.MIGRATED, suggested)
    val lostScroll = capture(ScrollChainActivity.MUTANT, suggested)

    val captures = CaptureFiles.read(legacy)
    val compact = captures.getValue(DisplayProfile.PHONE_COMPACT).traces.single()
    assertThat(compact.steps.map { it.resolution })
      .containsExactly(
        TargetResolution.RESOLVED,
        TargetResolution.RESOLVED,
        TargetResolution.RESOLVED,
      )
    assertThat(compact.steps.last().stateProbes).containsExactly(Fact(CLICKED, TARGET))
    val tall = captures.getValue(DisplayProfile.PHONE_TALL).traces.single()
    assertThat(tall.steps.map { it.resolution })
      .containsExactly(TargetResolution.RESOLVED, TargetResolution.RESOLVED)

    // A ScrollView with clickable rows and a verticalScroll Column scroll one pixel apart under the
    // same swipe (docs/touch_dispatch.md, "Gesture shape"), so the screens match, rows at the edge
    // included.
    val equivalent = diff(legacy, migrated)
    assertWithMessage(EquivalenceMatcher.summary(equivalent))
      .that(equivalent.verdict)
      .isEqualTo(Verdict.MATCHED)
    for (profile in PROFILES) {
      val steps = equivalent.traces.getValue(profile).reports.single().steps.size
      assertThat(steps).isEqualTo(if (profile == DisplayProfile.PHONE_TALL) 2 else 3)
    }

    val lost = diff(legacy, lostScroll)
    val summary = EquivalenceMatcher.summary(lost)
    assertWithMessage(summary).that(lost.verdict(Category.BEHAVIOR)).isEqualTo(Verdict.UNMATCHED)
    val report = lost.traces.getValue(DisplayProfile.PHONE_COMPACT).reports.single()
    val target = report.steps[0].checks.firstOrNull { it.dimension == TraceDiff.ACTION_TARGET }
    assertWithMessage(summary).that(target).isNotNull()
    val checkedTarget = checkNotNull(target) { "Action target check is missing" }
    assertWithMessage(summary).that(checkedTarget.verdict).isEqualTo(Verdict.UNMATCHED)
    assertWithMessage(summary).that(checkedTarget.migrated).isEqualTo("not applicable")
  }

  private var captured = 0

  private fun capture(variant: String, trace: UiTrace): File {
    val dir = folder.newFolder("capture_${captured++}")
    val unused =
      VerifierCapture(rule).capture(ChainSeam(variant, listOf(trace)), dir, profiles = PROFILES)
    return dir
  }

  private fun diff(legacy: File, migrated: File): EquivalenceReport =
    object : VerifierDiffTest() {
        override fun legacyDirectory(): File = legacy

        override fun migratedDirectory(): File = migrated
      }
      .compare()

  private companion object {
    val PROFILES = listOf(DisplayProfile.PHONE_COMPACT, DisplayProfile.PHONE_TALL)
    val TALL = DisplayProfile.PHONE_TALL.name
    const val TARGET = "Row 12"
    const val TITLE = ScrollChainActivity.TITLE
    const val CLICKED = "clicked"
  }

  /** [ScrollChainActivity] with [variant] and [traces]; the state probe is the clicked row. */
  private class ChainSeam(private val variant: String, private val traces: List<UiTrace>) :
    VerifierSeam() {
    override fun seed() {
      ScrollChainActivity.clicked = ""
    }

    override fun launchIntent(context: Context): Intent =
      Intent(context, ScrollChainActivity::class.java)
        .putExtra(ScrollChainActivity.VARIANT, variant)

    override fun migrationTargets(activity: Activity): List<View> =
      listOf(activity.findViewById(android.R.id.content))

    override fun traces(): List<UiTrace> = traces

    override fun profiles(): List<DisplayProfile> = PROFILES

    override fun stateProbe(): List<Fact> = listOf(Fact(CLICKED, ScrollChainActivity.clicked))
  }
}

/**
 * The screen of [SuggestedScrollChainCaptureTest]: a title and thirty clickable rows of 90 dp in a
 * View `ScrollView` ([LEGACY]), a Compose `Column` with `verticalScroll` ([MIGRATED]), or the same
 * `Column` without the scroll ([MUTANT]). [clicked] is the last row clicked.
 */
class ScrollChainActivity : ComponentActivity() {

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val variant = checkNotNull(intent.getStringExtra(VARIANT))
    if (variant == LEGACY) {
      setContentView(legacy())
      return
    }
    setContentView(
      ComposeView(this).apply {
        setContent {
          val scroll =
            if (variant == MIGRATED) Modifier.verticalScroll(rememberScrollState()) else Modifier
          Column(Modifier.fillMaxSize().background(Color.White).then(scroll)) {
            for (name in listOf(TITLE) + ROWS) {
              val click = if (name == TITLE) Modifier else Modifier.clickable { clicked = name }
              BasicText(
                name,
                Modifier.fillMaxWidth().height(ROW_DP.dp).then(click).padding(start = 16.dp),
                style = TextStyle(color = Color.Black, fontSize = 16.sp),
              )
            }
          }
        }
      }
    )
  }

  private fun legacy(): View {
    val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    for (name in listOf(TITLE) + ROWS) {
      val row = TextView(this)
      row.text = name
      row.setTextColor(AndroidColor.BLACK)
      row.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
      row.includeFontPadding = false
      row.setPadding(px(16), 0, 0, 0)
      if (name != TITLE) row.setOnClickListener { clicked = name }
      column.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, px(ROW_DP)))
    }
    return ScrollView(this).apply {
      setBackgroundColor(AndroidColor.WHITE)
      addView(column, MATCH_PARENT, WRAP_CONTENT)
    }
  }

  private fun px(dp: Int): Int = (dp * resources.displayMetrics.density).roundToInt()

  companion object {
    /** The intent extra that picks the app. */
    const val VARIANT = "variant"

    const val LEGACY = "legacy"

    /** The equivalent migration: a `Column` with `verticalScroll`. */
    const val MIGRATED = "migrated"

    /** A migration that lost the scroll. */
    const val MUTANT = "mutant"

    const val TITLE = "Rows"
    const val ROW_DP = 90
    val ROWS = (1..30).map { "Row $it" }

    @JvmStatic var clicked = ""
  }
}
