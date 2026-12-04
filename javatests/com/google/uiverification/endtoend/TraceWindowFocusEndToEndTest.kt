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

import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.PopupMenu
import androidx.activity.ComponentActivity
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.Fact
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.capture.SideEffectCollector
import com.google.uiverification.capture.TraceScenario
import com.google.uiverification.diff.ReportText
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
 * A long press on a list row that opens a bottom sheet or a popup menu, against Compose: the View
 * row has a click listener that opens the page and a long-click listener that opens the overlay and
 * returns `false`. On a device the overlay takes the window focus while the finger is down, the row
 * gives up its press, and the release opens nothing (docs/touch_dispatch.md, "Window focus"). The
 * idiomatic Compose row, a `combinedClickable`, never clicks after a long press. Both open the
 * overlay and no page, so the pair is equivalent; a Compose row that also opens the page on a long
 * press is a mutant.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TraceWindowFocusEndToEndTest {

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
  fun longPressThatOpensABottomSheet_opensNoPage_likeCompose_andMutantIsCaught() {
    val actions = listOf(HOLD_PAGE_2, UiAction.Click(UiTarget(text = "Remove from list")))

    val report =
      harness.runAndDiff(
        "sheet",
        actions,
        { viewRows(it, sheet = true) },
        { composeRows(it, sheet = true) },
      )
    val mutant =
      harness.runAndDiff(
        "sheet",
        actions,
        { viewRows(it, sheet = true) },
        { composeRows(it, sheet = true, longPressOpens = true) },
      )

    assertEquivalent(report, steps = 2)
    assertFact(report, 0, "overlay_shown", "true")
    assertFact(report, 1, "removed", "Page 2")
    assertCaught(mutant)
  }

  @Test
  fun longPressThatOpensAPopupMenu_opensNoPage_likeCompose_andMutantIsCaught() {
    val actions = listOf(HOLD_PAGE_2, UiAction.Click(UiTarget(text = "Remove from list")))

    val report =
      harness.runAndDiff(
        "menu",
        actions,
        { viewRows(it, sheet = false) },
        { composeRows(it, sheet = false) },
      )
    val mutant =
      harness.runAndDiff(
        "menu",
        actions,
        { viewRows(it, sheet = false) },
        { composeRows(it, sheet = false, longPressOpens = true) },
      )

    assertEquivalent(report, steps = 2)
    assertFact(report, 0, "overlay_shown", "true")
    assertFact(report, 1, "removed", "Page 2")
    assertCaught(mutant)
  }

  /**
   * A popup menu that waits for a load off the main thread (a Room query) before it shows: on a
   * device the load ends while the finger is still down, the menu takes the window focus, and the
   * release opens nothing. The runner runs the seam's `awaitIdle` in every frame of the hold, so
   * the menu shows before `ACTION_UP` here too, and the View row matches the Compose row; a Compose
   * row that also opens the page is caught.
   */
  @Test
  fun longPressThatOpensAPopupMenuAfterABackgroundLoad_opensNoPage_andMutantIsCaught() {
    val actions = listOf(HOLD_PAGE_2, UiAction.Click(UiTarget(text = "Remove from list")))
    val work = BackgroundWork()
    harness.awaitIdle = work::awaitIdle

    val report =
      harness.runAndDiff(
        "loaded menu",
        actions,
        { viewRows(it, sheet = false, work = work) },
        { composeRows(it, sheet = false, work = work) },
      )
    val mutant =
      harness.runAndDiff(
        "loaded menu",
        actions,
        { viewRows(it, sheet = false, work = work) },
        { composeRows(it, sheet = false, longPressOpens = true, work = work) },
      )

    assertEquivalent(report, steps = 2)
    assertFact(report, 0, "overlay_shown", "true")
    assertFact(report, 1, "removed", "Page 2")
    assertCaught(mutant)
  }

  /** Every check matches, nothing stopped, and the settled screens have the same content. */
  private fun assertEquivalent(report: TraceDiffReport, steps: Int) {
    val summary = ReportText.summary(report)
    assertWithMessage(summary).that(report.stop).isNull()
    assertWithMessage(summary).that(report.steps).hasSize(steps)
    for (step in report.steps) {
      for (check in step.checks) {
        assertWithMessage("$summary\n$check").that(check.verdict).isEqualTo(Verdict.MATCHED)
      }
    }
    assertWithMessage(summary)
      .that(TraceHarness.settledDimensions(report, Verdict.UNMATCHED))
      .containsNoneIn(TraceHarness.PRESENCE)
  }

  private fun assertFact(report: TraceDiffReport, step: Int, kind: String, value: String) {
    val check = report.steps[step].checks.single { it.dimension == kind }
    assertWithMessage(ReportText.summary(report)).that(check.legacy).isEqualTo(value)
  }

  /** The mutant opens a page on the long press: an unmatched intent at step 0. */
  private fun assertCaught(report: TraceDiffReport) {
    val summary = ReportText.summary(report)
    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.UNMATCHED)
    val intents = report.steps[0].checks.filter { it.dimension == SideEffectCollector.INTENT }
    assertWithMessage(summary).that(intents.map { it.verdict }).contains(Verdict.UNMATCHED)
  }

  // Screens: two rows that open a page on click and an overlay on a long press.

  private fun pageIntent(page: String): Intent =
    Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com/pages/${page.replace(' ', '_')}"))

  /**
   * View rows, each with a click listener that opens its page and a long-click listener that opens
   * a `BottomSheetDialog` ([sheet]) or a `PopupMenu` with "Remove from list" and returns `false`.
   */
  private fun viewRows(
    activity: ComponentActivity,
    sheet: Boolean,
    work: BackgroundWork? = null,
  ): TraceScenario {
    var removed = "none"
    var isShown = { false }
    val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    for (page in PAGES) {
      root.addView(
        harness.text(activity, page).apply {
          layoutParams =
            LinearLayout.LayoutParams(
              LinearLayout.LayoutParams.MATCH_PARENT,
              harness.px(activity, 56),
            )
          gravity = Gravity.CENTER_VERTICAL
          setOnClickListener { activity.startActivity(pageIntent(page)) }
          setOnLongClickListener { anchor ->
            when {
              work != null -> {
                // The menu waits for a load off the main thread, as an app's long-press menu that
                // waits for a database query.
                work.load {
                  var menuShown = true
                  val menu = PopupMenu(activity, anchor)
                  menu.menu.add("Remove from list")
                  menu.setOnMenuItemClickListener {
                    removed = page
                    true
                  }
                  menu.setOnDismissListener { menuShown = false }
                  menu.show()
                  isShown = { menuShown }
                }
              }
              sheet -> {
                val dialog = BottomSheetDialog(activity)
                dialog.setContentView(
                  harness.text(activity, "Remove from list").apply {
                    layoutParams =
                      LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        harness.px(activity, 56),
                      )
                    gravity = Gravity.CENTER_VERTICAL
                    setOnClickListener {
                      removed = page
                      dialog.dismiss()
                    }
                  }
                )
                harness.track(dialog)
                dialog.show()
                isShown = { dialog.isShowing }
              }
              else -> {
                var menuShown = true
                val menu = PopupMenu(activity, anchor)
                menu.menu.add("Remove from list")
                menu.setOnMenuItemClickListener {
                  removed = page
                  true
                }
                menu.setOnDismissListener { menuShown = false }
                menu.show()
                isShown = { menuShown }
              }
            }
            false
          }
        }
      )
    }
    return TraceScenario(
      root = harness.mountView(activity, root),
      sideEffectSource = harness.sideEffects(activity),
      stateProbe = {
        val overlayShown = isShown().toString()
        listOf(Fact("removed", removed), Fact("overlay_shown", overlayShown))
      },
    )
  }

  /**
   * Compose rows with `combinedClickable`: a click opens the page, a long press opens a
   * `ModalBottomSheet` ([sheet]) or a `DropdownMenu`; with [longPressOpens], the long press also
   * opens the page (the mutant).
   */
  @OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
  private fun composeRows(
    activity: ComponentActivity,
    sheet: Boolean,
    longPressOpens: Boolean = false,
    work: BackgroundWork? = null,
  ): TraceScenario {
    var removed = "none"
    var shown = false
    val root =
      harness.mountCompose(activity) {
        var open by remember { mutableStateOf<String?>(null) }
        val close = {
          open = null
          shown = false
        }
        Column {
          for (page in PAGES) {
            Box {
              Box(
                Modifier.fillMaxWidth().height(56.dp).combinedClickable(
                  onLongClick = {
                    val show = {
                      open = page
                      shown = true
                    }
                    if (work != null) work.load(show) else show()
                    if (longPressOpens) activity.startActivity(pageIntent(page))
                  }
                ) {
                  activity.startActivity(pageIntent(page))
                },
                contentAlignment = Alignment.CenterStart,
              ) {
                Text(page, style = harness.redStyle)
              }
              if (!sheet) {
                DropdownMenu(expanded = open == page, onDismissRequest = close) {
                  DropdownMenuItem(
                    text = { Text("Remove from list") },
                    onClick = {
                      removed = page
                      close()
                    },
                  )
                }
              }
            }
          }
        }
        val page = open
        if (sheet && page != null) {
          // Expanded, as the BottomSheetDialog of the View rows: from Material3 1.6 on, a sheet
          // shorter than half the screen first stops half shown (PartiallyExpanded), and
          // rememberModalBottomSheetState(skipPartiallyExpanded) is deprecated in Material3 1.6.
          @Suppress("DEPRECATION")
          val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
          ModalBottomSheet(onDismissRequest = close, sheetState = sheetState) {
            Box(
              Modifier.fillMaxWidth()
                .height(56.dp)
                .clickable {
                  removed = page
                  close()
                }
                .padding(start = 16.dp),
              contentAlignment = Alignment.CenterStart,
            ) {
              Text("Remove from list", style = harness.redStyle)
            }
          }
        }
      }
    return TraceScenario(
      root = root,
      sideEffectSource = harness.sideEffects(activity),
      stateProbe = { listOf(Fact("removed", removed), Fact("overlay_shown", shown.toString())) },
    )
  }

  /**
   * Work that the app runs off the main thread, such as a Room query on its executor: done only
   * when the seam waits for it ([awaitIdle]), which then posts each result to the main thread.
   */
  private class BackgroundWork {
    private val queued = ArrayList<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())

    /** Starts a load whose result runs [onLoaded] on the main thread. */
    fun load(onLoaded: () -> Unit) {
      queued.add { main.post(onLoaded) }
    }

    /** Finishes every started load; does not move a clock. */
    fun awaitIdle() {
      while (queued.isNotEmpty()) queued.removeAt(0).invoke()
    }
  }

  private companion object {
    val PAGES = listOf("Page 1", "Page 2")
    val HOLD_PAGE_2 = UiAction.LongClick(UiTarget(text = "Page 2"))
  }
}
