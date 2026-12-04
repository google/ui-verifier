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

import android.graphics.Canvas
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.Fact
import com.google.uiverification.aspect.SwipeDirection
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.capture.TraceRunner
import com.google.uiverification.capture.TraceScenario
import com.google.uiverification.diff.Finding
import com.google.uiverification.diff.ReportText
import com.google.uiverification.diff.TraceDiff
import com.google.uiverification.diff.TraceDiffReport
import com.google.uiverification.diff.Verdict
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A pull to refresh on a list: a `SwipeRefreshLayout` around a `RecyclerView`, against the same
 * `SwipeRefreshLayout` around a Compose `LazyColumn` that takes part in nested scrolling
 * (`rememberNestedScrollInteropConnection`), as partial migrations that keep an outer
 * `SwipeRefreshLayout` do. Both show the refresh spinner after the pull; a migrated list whose pull
 * does not refresh (the layout disabled) shows none, and is caught on the screen after the release.
 *
 * Over the Compose list the layout pulls its spinner on its own touch events, and requests a View
 * layout on every move, the held ones included; the held screen settles only because
 * `ScreenSettle.settleHeld` lays the windows out. Held screens are report-only: one that does not
 * settle is dropped with a note, and the step is decided by the screen after the release.
 *
 * The layout calls its `OnRefreshListener` from its spinner's `View.onAnimationEnd`, which
 * Robolectric's default View animations never call, so by default what a refresh loads is not
 * compared, only the spinner. With View animations run in the View's draw, as a device does
 * (`TraceHarness.runViewAnimationsInDraw`, and `-Dui_verification.real_view_animations=true` in a
 * capture), a refresh is compared by the rows it loads, against a Compose `PullToRefreshBox`.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TracePullToRefreshEndToEndTest {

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
  fun pull_viewAndComposeList_match_heldScreensSettle_andMutantIsCaught() {
    val actions = listOf(PULL)
    val legacy = harness.run("pull", actions) { viewList(it) }
    val migrated = harness.run("pull", actions) { composeList(it) }
    val mutant = harness.run("pull", actions) { composeList(it, enabled = false) }

    for (capture in listOf(legacy, migrated)) {
      val step = capture.steps.single()
      assertWithMessage(step.toString()).that(step.heldNote).isNull()
      assertWithMessage(step.toString()).that(step.held).isNotNull()
      assertWithMessage(step.toString()).that(step.stateProbes).contains(REFRESHING)
    }
    assertMatched(TraceDiff.diff(legacy, migrated))
    assertCaught(TraceDiff.diff(legacy, mutant))
  }

  /**
   * With View animations run in the draw, the layout's `OnRefreshListener` runs after the pull and
   * loads a new row, as a Compose `PullToRefreshBox`'s `onRefresh` does: they match. A migrated
   * refresh that loads nothing is caught by the missing row. Skipped on a Robolectric that does not
   * run Android's own draw (before 4.17).
   */
  @Test
  fun pull_inDraw_refreshLoadsRows_matchesPullToRefreshBox_andEmptyRefreshIsCaught() {
    harness.runViewAnimationsInDraw()
    val actions = listOf(PULL)
    var realDraws = 0
    val legacy =
      harness.run("pull", actions) { activity ->
        val scenario = loadingViewList(activity)
        scenario.root.viewTreeObserver.addOnDrawListener { realDraws++ }
        scenario
      }
    assumeTrue("Robolectric does not run Android's own draw (needs 4.17)", realDraws > 0)
    val migrated = harness.run("pull", actions) { loadingComposeList(it, loads = true) }
    val mutant = harness.run("pull", actions) { loadingComposeList(it, loads = false) }

    for (capture in listOf(legacy, migrated)) {
      val step = capture.steps.single()
      assertWithMessage(step.toString()).that(step.stateProbes).contains(REFRESHED)
    }
    assertWithMessage(mutant.steps.single().toString())
      .that(mutant.steps.single().stateProbes)
      .doesNotContain(REFRESHED)
    assertMatched(TraceDiff.diff(legacy, migrated))
    val report = TraceDiff.diff(legacy, mutant)
    val summary = ReportText.summary(report)
    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.UNMATCHED)
    // The new row is missing from the migrated screen, apart from the test's own state probe.
    val missing =
      checkNotNull(report.steps[0].settledReport).findings.filter { finding ->
        finding.checks.any { it.dimension == Finding.MISSING && it.verdict == Verdict.UNMATCHED }
      }
    assertWithMessage(summary).that(missing).hasSize(1)
  }

  /**
   * A held screen that never settles (a View that asks for a layout in every draw) is not captured:
   * the step records a report-only note and is not unverified, and the screen after the release
   * decides it, so the mutant is still caught.
   */
  @Test
  fun heldScreenThatNeverSettles_isDroppedWithANote_andTheSettledScreenDecides() {
    val actions = listOf(PULL)
    val legacy = harness.run("pull", actions) { viewList(it) }
    val migrated = harness.run("pull", actions) { composeList(it, restless = true) }
    val mutant = harness.run("pull", actions) { composeList(it, enabled = false, restless = true) }

    val step = migrated.steps.single()
    assertWithMessage(step.toString()).that(step.held).isNull()
    assertWithMessage(step.toString())
      .that(step.heldNote)
      .isEqualTo(TraceRunner.HELD_DID_NOT_SETTLE)
    assertWithMessage(step.toString()).that(step.unverifiedReason).isNull()
    val report = TraceDiff.diff(legacy, migrated)
    assertMatched(report)
    val held =
      report.steps.single().reportOnlyChecks.single { it.dimension == TraceDiff.HELD_SCREEN }
    assertWithMessage(ReportText.summary(report)).that(held.verdict).isEqualTo(Verdict.UNVERIFIED)
    assertCaught(TraceDiff.diff(legacy, mutant))
  }

  /** Nothing stopped and every deciding check matches. */
  private fun assertMatched(report: TraceDiffReport) {
    val summary = ReportText.summary(report)
    assertWithMessage(summary).that(report.stop).isNull()
    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.MATCHED)
  }

  /** The mutant's pull refreshes nothing: its settled screen lacks the spinner. */
  private fun assertCaught(report: TraceDiffReport) {
    val summary = ReportText.summary(report)
    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.UNMATCHED)
    val settled = report.steps[0].settledReport
    assertWithMessage(summary).that(settled?.verdict).isEqualTo(Verdict.UNMATCHED)
  }

  // Screens: rows "Item i" in a SwipeRefreshLayout that stays refreshing once pulled.

  private fun viewList(activity: ComponentActivity): TraceScenario {
    val list =
      RecyclerView(activity).apply {
        layoutManager = LinearLayoutManager(activity)
        adapter =
          object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun onCreateViewHolder(
              parent: ViewGroup,
              viewType: Int,
            ): RecyclerView.ViewHolder {
              val row =
                harness.text(activity, "").apply {
                  layoutParams = RecyclerView.LayoutParams(MATCH_PARENT, harness.px(activity, 56))
                  gravity = Gravity.CENTER_VERTICAL
                }
              return object : RecyclerView.ViewHolder(row) {}
            }

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
              (holder.itemView as TextView).text = ITEMS[position]
            }

            override fun getItemCount() = ITEMS.size
          }
      }
    return refreshLayout(activity, list, enabled = true, restless = false)
  }

  /**
   * The same `SwipeRefreshLayout` around a `ComposeView` with a `LazyColumn` that takes part in
   * nested scrolling. With [enabled] `false` the pull refreshes nothing (the mutant); with
   * [restless], a View that draws nothing asks for a layout in every draw, so that no held screen
   * settles.
   */
  private fun composeList(
    activity: ComponentActivity,
    enabled: Boolean = true,
    restless: Boolean = false,
  ): TraceScenario {
    val content =
      ComposeView(activity).apply {
        setContent {
          MaterialTheme {
            LazyColumn(
              Modifier.fillMaxSize()
                .background(Color.White)
                .nestedScroll(rememberNestedScrollInteropConnection())
            ) {
              items(ITEMS) { row ->
                Box(
                  Modifier.fillMaxWidth().height(56.dp),
                  contentAlignment = Alignment.CenterStart,
                ) {
                  BasicText(row, style = harness.redStyle)
                }
              }
            }
          }
        }
      }
    return refreshLayout(activity, content, enabled, restless)
  }

  private fun refreshLayout(
    activity: ComponentActivity,
    list: View,
    enabled: Boolean,
    restless: Boolean,
  ): TraceScenario {
    val refresh = SwipeRefreshLayout(activity)
    refresh.isEnabled = enabled
    refresh.addView(list, ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    val root =
      FrameLayout(activity).apply {
        addView(refresh, ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        if (restless) addView(RestlessView(activity), ViewGroup.LayoutParams(1, 1))
      }
    return TraceScenario(
      root = harness.mountView(activity, root),
      sideEffectSource = harness.sideEffects(activity),
      stateProbe = { listOf(Fact("refreshing", refresh.isRefreshing.toString())) },
    )
  }

  /**
   * Rows [ITEMS] in a `SwipeRefreshLayout` around a `ScrollView` whose `OnRefreshListener` adds the
   * row [NEW_ITEM] on top and stops refreshing.
   */
  private fun loadingViewList(activity: ComponentActivity): TraceScenario {
    val column = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    fun row(text: String): TextView =
      harness.text(activity, text).apply {
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, harness.px(activity, 56))
        gravity = Gravity.CENTER_VERTICAL
      }
    for (item in ITEMS) column.addView(row(item))
    val list = ScrollView(activity).apply { addView(column) }
    var refreshed = false
    val refresh = SwipeRefreshLayout(activity)
    refresh.addView(list, ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    refresh.setOnRefreshListener {
      column.addView(row(NEW_ITEM), 0)
      refreshed = true
      refresh.isRefreshing = false
    }
    return TraceScenario(
      root = harness.mountView(activity, refresh),
      sideEffectSource = harness.sideEffects(activity),
      stateProbe = { listOf(Fact("refreshed", refreshed.toString())) },
    )
  }

  /**
   * The same rows in a Compose `PullToRefreshBox` whose `onRefresh` adds [NEW_ITEM] on top if
   * [loads] (the mutant loads nothing), and stops refreshing.
   */
  @OptIn(ExperimentalMaterial3Api::class)
  private fun loadingComposeList(activity: ComponentActivity, loads: Boolean): TraceScenario {
    var refreshed = false
    val content =
      ComposeView(activity).apply {
        setContent {
          MaterialTheme {
            var rows by remember { mutableStateOf(ITEMS) }
            PullToRefreshBox(
              isRefreshing = false,
              onRefresh = {
                if (loads) {
                  rows = listOf(NEW_ITEM) + ITEMS
                  refreshed = true
                }
              },
              modifier = Modifier.fillMaxSize(),
            ) {
              LazyColumn(Modifier.fillMaxSize().background(Color.White)) {
                items(rows) { row ->
                  Box(
                    Modifier.fillMaxWidth().height(56.dp),
                    contentAlignment = Alignment.CenterStart,
                  ) {
                    BasicText(row, style = harness.redStyle)
                  }
                }
              }
            }
          }
        }
      }
    return TraceScenario(
      root = harness.mountView(activity, content),
      sideEffectSource = harness.sideEffects(activity),
      stateProbe = { listOf(Fact("refreshed", refreshed.toString())) },
    )
  }

  /** A View that draws nothing and asks for a layout in every draw. */
  private class RestlessView(activity: ComponentActivity) : View(activity) {
    override fun onDraw(canvas: Canvas) {
      super.onDraw(canvas)
      requestLayout()
    }
  }

  private companion object {
    val ITEMS = (0 until 6).map { "Item $it" }
    val PULL = UiAction.Swipe(UiTarget(text = "Item 1"), SwipeDirection.DOWN)
    val REFRESHING = Fact("refreshing", "true")
    val REFRESHED = Fact("refreshed", "true")
    const val NEW_ITEM = "New item"
  }
}
