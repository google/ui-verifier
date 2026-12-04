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

import android.content.Context
import android.graphics.Color as AndroidColor
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.PopupWindow
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.diff.Diff
import com.google.uiverification.diff.Finding
import com.google.uiverification.diff.Verdict
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Runs popups through the whole oracle (see [EndToEnd]): a View `PopupWindow` against a Compose
 * `Popup` at the same place, and a View `PopupMenu` against a Material 3 `DropdownMenu`. Each is a
 * window of its own, placed by the window manager at the position it asks for, so the texts of the
 * popup pair across windows by their characters and screen position (docs/diff.md, "Windows").
 *
 * A Compose `Popup` watches its anchor on every frame with an animation that never ends, which
 * Robolectric's looper idle never returns from, so these tests run under a `ComposeTestRule` and
 * settle with its `waitForIdle` (docs/capture_timing.md).
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
open class PopupEndToEndTest {

  @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

  private lateinit var activity: ComponentActivity
  private lateinit var e2e: EndToEnd

  @Before
  fun setUp() {
    activity = composeRule.activity
    e2e = EndToEnd(activity, composeRule::waitForIdle)
  }

  @Test
  fun popupWindow_matchesPopupAtTheSamePlace() {
    lateinit var popup: PopupWindow
    e2e.assertMatched(
      legacy = { context ->
        val anchor = View(context)
        popup = showPopup(context, anchor, popupView(context))
        anchor
      },
      migrated = { PopupScreen() },
      dismissLegacy = { popup.dismiss() },
      also = { result -> assertPopupWindow(result) },
    )
  }

  @Test
  fun popupWithOtherText_isUnmatchedOnTheText() {
    lateinit var popup: PopupWindow
    e2e.assertUnmatched(
      legacy = { context ->
        val anchor = View(context)
        popup = showPopup(context, anchor, popupView(context))
        anchor
      },
      migrated = { PopupScreen(second = "Rename") },
      dimensions = setOf("text"),
      ink = EndToEnd.InkChange.OtherGlyphs(sameBox = false),
      dismissLegacy = { popup.dismiss() },
    )
  }

  @Test
  fun missingPopup_isUnmatchedAsMissing() {
    lateinit var popup: PopupWindow
    e2e.assertUnmatched(
      legacy = { context ->
        val anchor = View(context)
        popup = showPopup(context, anchor, popupView(context))
        anchor
      },
      migrated = {},
      dimensions = setOf(Finding.MISSING),
      ink = EndToEnd.InkChange.Gone,
      only = true,
      dismissLegacy = { popup.dismiss() },
    )
  }

  /**
   * A framework `PopupMenu` and a Material 3 `DropdownMenu` draw their items with their own
   * paddings, sizes, and colors, so they are not equivalent; the items still pair by their text
   * across the two windows, so none is missing or unexpected.
   */
  @Test
  fun popupMenuItems_pairWithDropdownMenuItems() {
    lateinit var menu: PopupMenu
    val result =
      e2e.diff(
        legacy = { context ->
          val anchor = View(context)
          menu = PopupMenu(context, anchor)
          for (item in ITEMS) menu.menu.add(item)
          menu.show()
          anchor
        },
        migrated = {
          DropdownMenu(expanded = true, onDismissRequest = {}) {
            for (item in ITEMS) DropdownMenuItem(text = { Text(item) }, onClick = {})
          }
        },
        dismissLegacy = { menu.dismiss() },
      )

    for (screen in listOf(result.legacy, result.migrated)) {
      assertWithMessage(result.summary).that(screen.capture.state.windows).hasSize(2)
      assertWithMessage(result.summary)
        .that(screen.capture.aspectsOf<TextAspect>().map { it.text })
        .containsExactlyElementsIn(ITEMS)
        .inOrder()
    }
    val unpaired = result.dimensions(Verdict.UNMATCHED)
    assertWithMessage(result.summary)
      .that(unpaired)
      .containsNoneOf(Finding.MISSING, Finding.UNEXPECTED)
    assertWithMessage(result.summary)
      .that(result.report.reportOnlyChecks.single { it.dimension == Diff.WINDOWS }.verdict)
      .isEqualTo(Verdict.MATCHED)
  }

  private fun assertPopupWindow(result: EndToEnd.Result) {
    for (screen in listOf(result.legacy, result.migrated)) {
      val windows = screen.capture.state.windows
      assertWithMessage(result.summary).that(windows).hasSize(2)
      assertWithMessage(result.summary)
        .that(windows[1].bounds.left)
        .isEqualTo(e2e.px(X_DP).toFloat())
      assertWithMessage(result.summary)
        .that(windows[1].bounds.top)
        .isEqualTo(e2e.px(Y_DP).toFloat())
      for (text in screen.capture.aspectsOf<TextAspect>()) {
        assertWithMessage(result.summary).that(text.nodeId.value).startsWith("w1/")
        assertWithMessage(result.summary).that(text.bounds.left).isAtLeast(windows[1].bounds.left)
      }
    }
  }

  // Screens.

  /** Shows [content] at ([X_DP], [Y_DP]) from the top left of the screen. */
  private fun showPopup(context: Context, anchor: View, content: View): PopupWindow {
    val popup = PopupWindow(content, e2e.px(WIDTH_DP), e2e.px(HEIGHT_DP))
    // The anchor only names the window; the position is absolute.
    anchor.post {
      popup.showAtLocation(anchor, Gravity.TOP or Gravity.START, e2e.px(X_DP), e2e.px(Y_DP))
    }
    return popup
  }

  private fun popupView(context: Context): View =
    LinearLayout(context).apply {
      orientation = LinearLayout.VERTICAL
      setBackgroundColor(AndroidColor.WHITE)
      setPadding(e2e.px(12), e2e.px(8), e2e.px(12), e2e.px(8))
      addView(red(context, FIRST))
      addView(red(context, SECOND).apply { setPadding(0, e2e.px(8), 0, 0) })
    }

  @Composable
  private fun PopupScreen(second: String = SECOND) {
    Popup(offset = IntOffset(e2e.px(X_DP), e2e.px(Y_DP))) {
      Column(Modifier.background(Color.White).padding(horizontal = 12.dp, vertical = 8.dp)) {
        Red(FIRST)
        Red(second, Modifier.padding(top = 8.dp))
      }
    }
  }

  private fun red(context: Context, text: String): TextView =
    TextView(context).apply {
      this.text = text
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
      setTextColor(AndroidColor.RED)
      includeFontPadding = false
    }

  @Composable
  private fun Red(text: String, modifier: Modifier = Modifier) =
    BasicText(text, modifier, style = TextStyle(color = Color.Red, fontSize = 16.sp))

  private companion object {
    const val X_DP = 40
    const val Y_DP = 120
    const val WIDTH_DP = 160
    const val HEIGHT_DP = 80
    const val FIRST = "Copy link"
    const val SECOND = "Remove"
    val ITEMS = listOf("Copy link", "Share link", "Remove")
  }
}
