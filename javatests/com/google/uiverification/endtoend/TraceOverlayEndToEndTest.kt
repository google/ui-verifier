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

import android.app.AlertDialog
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.PopupMenu
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog as M3AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.Fact
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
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
 * Interaction traces on idiomatic View and Compose overlays, with real touches: a platform
 * `AlertDialog` against a Material 3 `AlertDialog` (cancelable by a touch outside or not, and its
 * button), a `BottomSheetDialog` against a `ModalBottomSheet`, and a `PopupMenu` against a
 * `DropdownMenu`. A touch behind an overlay is a `Click` on a target behind it
 * (docs/touch_dispatch.md).
 *
 * Each pair is idiomatic, not tuned to match: the overlays differ in size, padding, and text style,
 * so their settled screens have style findings. An equivalent pair is one whose facts all match and
 * whose settled screens have the same content (no missing or unexpected element); a mutant changes
 * one behavior, and a fact must catch it.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TraceOverlayEndToEndTest {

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

  // AlertDialog.

  @Test
  fun alertDialog_okButton_matchesM3AlertDialog_andMutantIsCaught() {
    val actions = listOf(OPEN_DIALOG, UiAction.Click(UiTarget(text = "OK")))

    val report =
      harness.runAndDiff("ok", actions, { viewDialog(it, outside = true) }, { m3Dialog(it, true) })
    val mutant =
      harness.runAndDiff(
        "ok",
        actions,
        { viewDialog(it, outside = true) },
        { m3Dialog(it, outside = true, okDeletes = false) },
      )

    assertEquivalent(report, steps = 2)
    assertCaught(mutant, "deleted")
  }

  @Test
  fun alertDialog_touchOutside_cancelableOutside_matchesAndMutantIsCaught() {
    val actions = listOf(OPEN_DIALOG, INCREMENT)

    val report =
      harness.runAndDiff("out", actions, { viewDialog(it, outside = true) }, { m3Dialog(it, true) })
    val mutant =
      harness.runAndDiff(
        "out",
        actions,
        { viewDialog(it, outside = true) },
        { m3Dialog(it, false) },
      )

    assertEquivalent(report, steps = 2)
    assertFact(report, 1, "dialog_shown", "false")
    assertFact(report, 1, "count", "0")
    assertCaught(mutant, "dialog_shown")
  }

  @Test
  fun alertDialog_touchOutside_notCancelableOutside_matchesAndMutantIsCaught() {
    val actions = listOf(OPEN_DIALOG, INCREMENT)

    val report =
      harness.runAndDiff(
        "in",
        actions,
        { viewDialog(it, outside = false) },
        { m3Dialog(it, false) },
      )
    val mutant =
      harness.runAndDiff("in", actions, { viewDialog(it, outside = false) }, { m3Dialog(it, true) })

    assertEquivalent(report, steps = 2)
    assertFact(report, 1, "dialog_shown", "true")
    assertFact(report, 1, "count", "0")
    assertCaught(mutant, "dialog_shown")
  }

  // Bottom sheet.

  @Test
  fun bottomSheet_itemAndTouchOutside_matchModalBottomSheet_andMutantsAreCaught() {
    val pick = listOf(OPEN_SHEET, UiAction.Click(UiTarget(text = "Copy link")))
    val outside = listOf(OPEN_SHEET, INCREMENT)

    val pickReport = harness.runAndDiff("pick", pick, { viewSheet(it) }, { m3Sheet(it) })
    val outsideReport = harness.runAndDiff("outside", outside, { viewSheet(it) }, { m3Sheet(it) })
    val pickMutant =
      harness.runAndDiff("pick", pick, { viewSheet(it) }, { m3Sheet(it, itemCloses = false) })
    val outsideMutant =
      harness.runAndDiff("outside", outside, { viewSheet(it) }, { m3Sheet(it, hides = false) })

    assertEquivalent(pickReport, steps = 2)
    assertFact(pickReport, 1, "copied", "true")
    assertEquivalent(outsideReport, steps = 2)
    assertFact(outsideReport, 1, "sheet_shown", "false")
    assertFact(outsideReport, 1, "count", "0")
    assertCaught(pickMutant, "sheet_shown")
    assertCaught(outsideMutant, "sheet_shown")
  }

  // Menu.

  @Test
  fun popupMenu_itemAndTouchBehind_matchDropdownMenu_andMutantIsCaught() {
    val pick = listOf(OPEN_MENU, UiAction.Click(UiTarget(text = "Remove")))
    val behind = listOf(OPEN_MENU, INCREMENT)

    val pickReport = harness.runAndDiff("pick", pick, { viewMenu(it) }, { m3Menu(it) })
    val behindReport = harness.runAndDiff("behind", behind, { viewMenu(it) }, { m3Menu(it) })
    val mutant = harness.runAndDiff("pick", pick, { viewMenu(it) }, { m3Menu(it, removes = false) })

    assertEquivalent(pickReport, steps = 2)
    assertFact(pickReport, 1, "removed", "true")
    assertEquivalent(behindReport, steps = 2)
    assertFact(behindReport, 1, "menu_shown", "false")
    assertCaught(mutant, "removed")
  }

  // Assertions.

  /** Every fact matches, nothing stopped, and the settled screens have the same content. */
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

  /** The mutant is unmatched on the fact [kind] of its last step. */
  private fun assertCaught(report: TraceDiffReport, kind: String) {
    val summary = ReportText.summary(report)
    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.UNMATCHED)
    val check = report.steps.last().checks.single { it.dimension == kind }
    assertWithMessage(summary).that(check.verdict).isEqualTo(Verdict.UNMATCHED)
  }

  // Screens: a counter behind the overlay, and a button that opens it.

  /** A View screen: "Increment" and its count, then [opener], which runs [open] on click. */
  private fun viewBase(
    activity: ComponentActivity,
    opener: String,
    open: (View) -> Unit,
  ): Pair<LinearLayout, () -> Int> {
    var count = 0
    val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    root.addView(
      harness.text(activity, "Increment").apply {
        layoutParams =
          LinearLayout.LayoutParams(harness.px(activity, 200), harness.px(activity, 48))
        gravity = Gravity.CENTER_VERTICAL
        setOnClickListener { count++ }
      }
    )
    root.addView(
      harness.text(activity, opener).apply {
        layoutParams =
          LinearLayout.LayoutParams(harness.px(activity, 200), harness.px(activity, 48))
        gravity = Gravity.CENTER_VERTICAL
        setOnClickListener { open(it) }
      }
    )
    return Pair(root, { count })
  }

  @Composable
  private fun ComposeBase(opener: String, onIncrement: () -> Unit, onOpen: () -> Unit) {
    Column {
      Box(
        Modifier.size(200.dp, 48.dp).clickable(onClick = onIncrement),
        contentAlignment = Alignment.CenterStart,
      ) {
        Text("Increment", style = harness.redStyle)
      }
      Box(
        Modifier.size(200.dp, 48.dp).clickable(onClick = onOpen),
        contentAlignment = Alignment.CenterStart,
      ) {
        Text(opener, style = harness.redStyle)
      }
    }
  }

  private fun viewDialog(activity: ComponentActivity, outside: Boolean): TraceScenario {
    var deleted = false
    var dialog: AlertDialog? = null
    val (root, count) =
      viewBase(activity, "Delete draft") {
        dialog =
          AlertDialog.Builder(activity)
            .setMessage("Discard this draft?")
            .setPositiveButton("OK") { _, _ -> deleted = true }
            .create()
            .apply {
              setCanceledOnTouchOutside(outside)
              harness.track(this)
              show()
            }
      }
    return TraceScenario(
      root = harness.mountView(activity, root),
      sideEffectSource = harness.sideEffects(activity),
      stateProbe = {
        listOf(
          Fact("deleted", deleted.toString()),
          Fact("dialog_shown", (dialog?.isShowing == true).toString()),
          Fact("count", count().toString()),
        )
      },
    )
  }

  private fun m3Dialog(
    activity: ComponentActivity,
    outside: Boolean,
    okDeletes: Boolean = true,
  ): TraceScenario {
    var deleted = false
    var shown = false
    var count = 0
    val root =
      harness.mountCompose(activity) {
        var show by remember { mutableStateOf(false) }
        ComposeBase("Delete draft", onIncrement = { count++ }) {
          show = true
          shown = true
        }
        if (show) {
          M3AlertDialog(
            onDismissRequest = {
              show = false
              shown = false
            },
            confirmButton = {
              TextButton(
                onClick = {
                  if (okDeletes) deleted = true
                  show = false
                  shown = false
                }
              ) {
                Text("OK")
              }
            },
            text = { Text("Discard this draft?") },
            properties = DialogProperties(dismissOnClickOutside = outside),
          )
        }
      }
    return TraceScenario(
      root = root,
      sideEffectSource = harness.sideEffects(activity),
      stateProbe = {
        listOf(
          Fact("deleted", deleted.toString()),
          Fact("dialog_shown", shown.toString()),
          Fact("count", count.toString()),
        )
      },
    )
  }

  private fun viewSheet(activity: ComponentActivity): TraceScenario {
    var copied = false
    var sheet: BottomSheetDialog? = null
    val (root, count) =
      viewBase(activity, "Share") {
        val dialog = BottomSheetDialog(activity)
        val content = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        content.addView(
          harness.text(activity, "Copy link").apply {
            layoutParams =
              LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                harness.px(activity, 56),
              )
            gravity = Gravity.CENTER_VERTICAL
            setPadding(harness.px(activity, 16), 0, 0, 0)
            setOnClickListener {
              copied = true
              dialog.dismiss()
            }
          }
        )
        dialog.setContentView(content)
        harness.track(dialog)
        dialog.show()
        sheet = dialog
      }
    return TraceScenario(
      root = harness.mountView(activity, root),
      sideEffectSource = harness.sideEffects(activity),
      stateProbe = {
        listOf(
          Fact("copied", copied.toString()),
          Fact("sheet_shown", (sheet?.isShowing == true).toString()),
          Fact("count", count().toString()),
        )
      },
    )
  }

  @OptIn(ExperimentalMaterial3Api::class)
  private fun m3Sheet(
    activity: ComponentActivity,
    itemCloses: Boolean = true,
    hides: Boolean = true,
  ): TraceScenario {
    var copied = false
    var shown = false
    var count = 0
    val root =
      harness.mountCompose(activity) {
        var show by remember { mutableStateOf(false) }
        ComposeBase("Share", onIncrement = { count++ }) {
          show = true
          shown = true
        }
        if (show) {
          // Its replacement, rememberBottomSheetState, is not in Material3 1.4.0, which the Gradle
          // build compiles the tests against (docs/gradle.md).
          @Suppress("DEPRECATION")
          val state =
            rememberModalBottomSheetState(confirmValueChange = { hides || it != SheetValue.Hidden })
          ModalBottomSheet(
            onDismissRequest = {
              show = false
              shown = false
            },
            sheetState = state,
          ) {
            Box(
              Modifier.fillMaxWidth()
                .height(56.dp)
                .clickable {
                  copied = true
                  if (itemCloses) {
                    show = false
                    shown = false
                  }
                }
                .padding(start = 16.dp),
              contentAlignment = Alignment.CenterStart,
            ) {
              Text("Copy link", style = harness.redStyle)
            }
          }
        }
      }
    return TraceScenario(
      root = root,
      sideEffectSource = harness.sideEffects(activity),
      stateProbe = {
        listOf(
          Fact("copied", copied.toString()),
          Fact("sheet_shown", shown.toString()),
          Fact("count", count.toString()),
        )
      },
    )
  }

  private fun viewMenu(activity: ComponentActivity): TraceScenario {
    var removed = false
    var shown = false
    val (root, count) =
      viewBase(activity, "More") { anchor ->
        val menu = PopupMenu(activity, anchor)
        menu.menu.add("Remove")
        menu.setOnMenuItemClickListener {
          removed = true
          true
        }
        menu.setOnDismissListener { shown = false }
        menu.show()
        shown = true
      }
    return TraceScenario(
      root = harness.mountView(activity, root),
      sideEffectSource = harness.sideEffects(activity),
      stateProbe = {
        listOf(
          Fact("removed", removed.toString()),
          Fact("menu_shown", shown.toString()),
          Fact("count", count().toString()),
        )
      },
    )
  }

  private fun m3Menu(activity: ComponentActivity, removes: Boolean = true): TraceScenario {
    var removed = false
    var shown = false
    var count = 0
    val root =
      harness.mountCompose(activity) {
        var expanded by remember { mutableStateOf(false) }
        Column {
          Box(
            Modifier.size(200.dp, 48.dp).clickable { count++ },
            contentAlignment = Alignment.CenterStart,
          ) {
            Text("Increment", style = harness.redStyle)
          }
          Box {
            Box(
              Modifier.size(200.dp, 48.dp).clickable {
                expanded = true
                shown = true
              },
              contentAlignment = Alignment.CenterStart,
            ) {
              Text("More", style = harness.redStyle)
            }
            DropdownMenu(
              expanded = expanded,
              onDismissRequest = {
                expanded = false
                shown = false
              },
            ) {
              DropdownMenuItem(
                text = { Text("Remove") },
                onClick = {
                  if (removes) removed = true
                  expanded = false
                  shown = false
                },
              )
            }
          }
        }
      }
    return TraceScenario(
      root = root,
      sideEffectSource = harness.sideEffects(activity),
      stateProbe = {
        listOf(
          Fact("removed", removed.toString()),
          Fact("menu_shown", shown.toString()),
          Fact("count", count.toString()),
        )
      },
    )
  }

  private companion object {
    val INCREMENT = UiAction.Click(UiTarget(text = "Increment"))
    val OPEN_DIALOG = UiAction.Click(UiTarget(text = "Delete draft"))
    val OPEN_SHEET = UiAction.Click(UiTarget(text = "Share"))
    val OPEN_MENU = UiAction.Click(UiTarget(text = "More"))
  }
}
