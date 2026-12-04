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
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.aspect.SwipeDirection
import com.google.uiverification.aspect.TargetResolution
import com.google.uiverification.aspect.TraceCapture
import com.google.uiverification.aspect.TraceJson
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.capture.TraceScenario
import com.google.uiverification.diff.Category
import com.google.uiverification.diff.ReportText
import com.google.uiverification.diff.TraceDiff
import com.google.uiverification.diff.TraceDiffReport
import com.google.uiverification.diff.Verdict
import kotlin.math.abs
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * How far one held swipe up scrolls a View `ScrollView` whose rows take the click against a Compose
 * `Column` with `verticalScroll` and clickable rows (docs/touch_dispatch.md, "Gesture shape").
 *
 * A row takes `ACTION_DOWN`, so the `ScrollView` starts its drag in `onInterceptTouchEvent`, which
 * drops the whole move that crossed the touch slop; Compose loses exactly the slop. A finger that
 * jumps a long way in its first frame scrolls the `ScrollView` less, and an equivalent screen shows
 * another row at its edge. The hypotheses checked: after the swipe the two scroll offsets differ by
 * at most 1 px on `phone_compact` and `phone_tall`, and the settled screens match, style included
 * (before the move past the slop: 43 px and an unexpected row at the bottom on `phone_compact`, 80
 * px and every row's position on `phone_tall`). Mutant: a migrated list that scrolls half as far.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TraceScrollDistanceEndToEndTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

  private val harness = TraceHarness(rule)

  private val actions =
    listOf(UiAction.Swipe(UiTarget(text = TITLE, scrollable = true), SwipeDirection.UP))

  /** The scroll offset of the last screen built, read after the trace. */
  private var scrolled: () -> Int = { -1 }

  @Before
  fun setUp() {
    harness.setUp()
  }

  @After
  fun tearDown() {
    harness.tearDown()
  }

  @Test
  @Config(qualifiers = DisplayProfile.PHONE_COMPACT_QUALIFIERS)
  fun phoneCompact_clickableRows_scrollAsFar_andMatch() {
    assertScrollsAsFarAndMatches()
  }

  @Test
  @Config(qualifiers = DisplayProfile.PHONE_TALL_QUALIFIERS)
  fun phoneTall_clickableRows_scrollAsFar_andMatch() {
    assertScrollsAsFarAndMatches()
  }

  @Test
  @Config(qualifiers = DisplayProfile.PHONE_COMPACT_QUALIFIERS)
  fun phoneCompact_migratedScrollsHalfAsFar_isUnmatched() {
    assertHalfScrollIsUnmatched()
  }

  @Test
  @Config(qualifiers = DisplayProfile.PHONE_TALL_QUALIFIERS)
  fun phoneTall_migratedScrollsHalfAsFar_isUnmatched() {
    assertHalfScrollIsUnmatched()
  }

  private fun assertScrollsAsFarAndMatches() {
    val legacy = harness.run("scroll", actions) { scrollView(it) }
    val legacyScroll = scrolled()
    val migrated = harness.run("scroll", actions) { scrollColumn(it) }
    val migratedScroll = scrolled()

    assertThat(legacy.steps[0].resolution).isEqualTo(TargetResolution.RESOLVED)
    assertThat(migrated.steps[0].resolution).isEqualTo(TargetResolution.RESOLVED)
    val offsets = "legacy $legacyScroll px, migrated $migratedScroll px"
    val report = diff(legacy, migrated)
    val summary = "$offsets\n${ReportText.summary(report)}"
    assertWithMessage(summary).that(report.stop).isNull()
    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.MATCHED)
    // The rows sit where they sit on the other side, within the position tolerance.
    assertWithMessage(summary).that(report.verdict(Category.STYLE)).isEqualTo(Verdict.MATCHED)
    assertWithMessage(offsets).that(legacyScroll).isGreaterThan(0)
    assertWithMessage(offsets).that(abs(legacyScroll - migratedScroll)).isAtMost(1)
  }

  private fun assertHalfScrollIsUnmatched() {
    val report =
      harness.runAndDiff(
        "scroll",
        actions,
        legacy = { scrollView(it) },
        migrated = { scrollColumn(it, consumesHalf = true) },
      )
    val summary = ReportText.summary(report)
    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.UNMATCHED)
  }

  private fun diff(legacy: TraceCapture, migrated: TraceCapture): TraceDiffReport {
    val legacyRead = TraceJson.read(TraceJson.write(legacy))
    val migratedRead = TraceJson.read(TraceJson.write(migrated))
    assertThat(legacyRead).isEqualTo(legacy)
    assertThat(migratedRead).isEqualTo(migrated)
    return TraceDiff.diff(legacyRead, migratedRead)
  }

  // A title and thirty rows of 56 dp that take the click.

  private fun scrollView(activity: ComponentActivity): TraceScenario {
    val column = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    column.addView(row(activity, TITLE, clickable = false))
    for (name in ROWS) column.addView(row(activity, name, clickable = true))
    val scroll = ScrollView(activity).apply { addView(column, MATCH_PARENT, WRAP_CONTENT) }
    scrolled = { scroll.scrollY }
    return TraceScenario(root = harness.mountView(activity, scroll))
  }

  private fun row(activity: ComponentActivity, name: String, clickable: Boolean): TextView =
    harness.text(activity, name).apply {
      layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, harness.px(activity, ROW_DP))
      setPadding(harness.px(activity, 16), 0, 0, 0)
      if (clickable) setOnClickListener {}
    }

  private fun scrollColumn(
    activity: ComponentActivity,
    consumesHalf: Boolean = false,
  ): TraceScenario {
    val state = ScrollState(0)
    scrolled = { state.value }
    // The mutant's parent takes half of each scroll before the list sees it.
    val half =
      object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
          Offset(0f, available.y / 2f)
      }
    val root =
      harness.mountCompose(activity) {
        val parent = if (consumesHalf) Modifier.nestedScroll(half) else Modifier
        Column(Modifier.fillMaxSize().then(parent).verticalScroll(state)) {
          BasicText(
            TITLE,
            Modifier.fillMaxWidth().height(ROW_DP.dp).padding(start = 16.dp),
            style = harness.redStyle,
          )
          for (name in ROWS) {
            BasicText(
              name,
              Modifier.fillMaxWidth().height(ROW_DP.dp).clickable {}.padding(start = 16.dp),
              style = harness.redStyle,
            )
          }
        }
      }
    return TraceScenario(root = root)
  }

  private companion object {
    const val TITLE = "Recent messages"
    const val ROW_DP = 56
    val ROWS = (1..30).map { "Message $it" }
  }
}
