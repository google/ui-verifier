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

import android.app.Dialog
import android.content.Context
import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.Window
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog as ComposeDialog
import androidx.compose.ui.window.DialogProperties
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.diff.Diff
import com.google.uiverification.diff.Finding
import com.google.uiverification.diff.Verdict
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Runs screens made of more than one window through the whole oracle (see [EndToEnd]): a View
 * dialog against a Compose `Dialog`, a Material `BottomSheetDialog` against a Material 3
 * `ModalBottomSheet`, and a text field inside a dialog. Each is a window of its own on both sides,
 * so the texts of the dialog pair across windows by their characters and screen position
 * (docs/diff.md, "Windows"), and the number of windows is a report-only check that never decides.
 *
 * The content of the activity behind a dialog is captured and compared like the dialog's
 * (overview.md, "Other rules": each content itself is compared, not the composited screen), so a
 * dialog migrated without the screen behind it reports that screen as missing. Both dialogs are
 * given the same white content without window insets, so that the same texts are at the same screen
 * positions: Robolectric places both windows the same way.
 *
 * A Compose `Popup` and `DropdownMenu` need a `ComposeTestRule`; see `PopupEndToEndTest`.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
open class WindowEndToEndTest {

  private lateinit var activity: ComponentActivity
  private lateinit var e2e: EndToEnd

  @Before
  fun setUp() {
    val controller = Robolectric.buildActivity(ComponentActivity::class.java)
    // A Material theme, which a BottomSheetDialog needs.
    controller.get().setTheme(R.style.Theme_Material3_Light_NoActionBar)
    activity = controller.setup().get()
    e2e = EndToEnd(activity)
  }

  // Dialogs.

  @Test
  fun dialog_matchesAcrossWindows() {
    lateinit var dialog: Dialog
    e2e.assertMatched(
      legacy = { context ->
        dialog = showDialog(context, dialogView(context))
        empty(context)
      },
      migrated = { AlertDialogScreen() },
      dismissLegacy = { dialog.dismiss() },
      also = { result -> assertTwoWindows(result) },
    )
  }

  @Test
  fun dialogButtonWithOtherText_isUnmatchedOnTheText() {
    lateinit var dialog: Dialog
    e2e.assertUnmatched(
      legacy = { context ->
        dialog = showDialog(context, dialogView(context))
        empty(context)
      },
      migrated = { AlertDialogScreen(confirm = "DELETE NOW") },
      dimensions = setOf("text"),
      ink = EndToEnd.InkChange.OtherGlyphs(sameBox = false),
      dismissLegacy = { dialog.dismiss() },
    )
  }

  @Test
  fun missingDialog_isUnmatchedAsMissing() {
    lateinit var dialog: Dialog
    e2e.assertUnmatched(
      legacy = { context ->
        dialog = showDialog(context, dialogView(context))
        empty(context)
      },
      migrated = {},
      dimensions = setOf(Finding.MISSING),
      ink = EndToEnd.InkChange.Gone,
      only = true,
      dismissLegacy = { dialog.dismiss() },
      also = { result ->
        assertThat(result.report.findings.map { it.verdict }).doesNotContain(Verdict.MATCHED)
        assertThat(result.legacy.capture.state.windows).hasSize(2)
        assertThat(result.migrated.capture.state.windows).hasSize(1)
        assertThat(windowsCheck(result).verdict).isEqualTo(Verdict.UNMATCHED)
      },
    )
  }

  /** The activity behind the dialog is compared as it is, dim or not. */
  @Test
  fun contentBehindADialog_isComparedAsItIs() {
    lateinit var dialog: Dialog
    e2e.assertMatched(
      legacy = { context ->
        dialog = showDialog(context, dialogView(context))
        behind(context)
      },
      migrated = {
        Behind()
        AlertDialogScreen()
      },
      dismissLegacy = { dialog.dismiss() },
      also = { result ->
        for (screen in listOf(result.legacy, result.migrated)) {
          assertWithMessage(result.summary).that(screen.capture.state.windows).hasSize(2)
          val behind = screen.capture.aspectsOf<TextAspect>().single { it.text == BEHIND }
          assertWithMessage(result.summary).that(behind.nodeId.value).startsWith("0/")
        }
        assertWithMessage(result.summary).that(result.report.count(Verdict.MATCHED)).isEqualTo(5)
      },
    )
  }

  /** A dialog migrated as a screen of its own, without the content behind it: that is missing. */
  @Test
  fun dialogWithoutTheContentBehind_isUnmatchedAsMissing() {
    lateinit var dialog: Dialog
    e2e.assertUnmatched(
      legacy = { context ->
        dialog = showDialog(context, dialogView(context))
        behind(context)
      },
      migrated = { AlertDialogScreen() },
      dimensions = setOf(Finding.MISSING),
      ink = EndToEnd.InkChange.Shorter,
      only = true,
      dismissLegacy = { dialog.dismiss() },
    )
  }

  /** The field inside the dialog is probed: its hint is gone in state B on both sides. */
  @Test
  fun fieldInsideADialog_isProbedInBothStates() {
    lateinit var dialog: Dialog
    e2e.assertMatched(
      legacy = { context ->
        dialog = showDialog(context, hintField(context))
        empty(context)
      },
      migrated = {
        ComposeDialog(onDismissRequest = {}, properties = PROPERTIES) { Placeholder() }
      },
      dismissLegacy = { dialog.dismiss() },
      also = { result ->
        assertTwoWindows(result)
        for (screen in listOf(result.legacy, result.migrated)) {
          val probed = checkNotNull(screen.capture.probed) { "Screen capture has no probed screen" }
          assertThat(probed.fields).hasSize(1)
          assertThat(probed.fields.single().nodeId.value).startsWith("w1/")
          assertThat(probed.state.aspectsOf<TextAspect>().map { it.text }).containsExactly("1")
          assertWithMessage(result.summary).that(screen.probedInk).isNotNull()
        }
        val migratedProbedInk =
          checkNotNull(result.migrated.probedInk) { "Migrated screen has no probed ink" }
        assertThat(migratedProbedInk.isNear(result.legacy.probedInk)).isTrue()
      },
    )
  }

  // Bottom sheets.

  @Test
  fun bottomSheetDialog_matchesModalBottomSheet() {
    lateinit var dialog: BottomSheetDialog
    e2e.assertMatched(
      legacy = { context ->
        dialog = showBottomSheet(context)
        empty(context)
      },
      migrated = { Sheet() },
      dismissLegacy = { dialog.dismiss() },
      also = { result -> assertTwoWindows(result) },
    )
  }

  @Test
  fun bottomSheetWithOtherText_isUnmatchedOnTheText() {
    lateinit var dialog: BottomSheetDialog
    e2e.assertUnmatched(
      legacy = { context ->
        dialog = showBottomSheet(context)
        empty(context)
      },
      migrated = { Sheet(body = "The item is deleted now") },
      dimensions = setOf("text"),
      ink = EndToEnd.InkChange.OtherGlyphs(sameBox = false),
      dismissLegacy = { dialog.dismiss() },
    )
  }

  // Checks.

  /** Both screens have two windows, so the report-only window check is matched. */
  private fun assertTwoWindows(result: EndToEnd.Result) {
    assertWithMessage(result.summary).that(result.legacy.capture.state.windows).hasSize(2)
    assertWithMessage(result.summary).that(result.migrated.capture.state.windows).hasSize(2)
    assertWithMessage(result.summary).that(windowsCheck(result).verdict).isEqualTo(Verdict.MATCHED)
    // Every text is in the dialog's window.
    for (screen in listOf(result.legacy, result.migrated)) {
      for (text in screen.capture.aspectsOf<TextAspect>()) {
        assertWithMessage(result.summary).that(text.nodeId.value).startsWith("w1/")
      }
    }
  }

  private fun windowsCheck(result: EndToEnd.Result) =
    result.report.reportOnlyChecks.single { it.dimension == Diff.WINDOWS }

  // Screens.

  /** The empty activity content behind a dialog. */
  private fun empty(context: Context): View = View(context)

  /** A text at the bottom of the activity, below where the dialog's content is. */
  private fun behind(context: Context): View =
    FrameLayout(context).apply {
      layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)
      addView(
        red(context, BEHIND),
        FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
          gravity = Gravity.BOTTOM or Gravity.START
          setMargins(e2e.px(16), 0, 0, e2e.px(16))
        },
      )
    }

  @Composable
  private fun Behind() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomStart) {
      Red(BEHIND, modifier = Modifier.padding(start = 16.dp, bottom = 16.dp))
    }
  }

  /**
   * Shows [content] in a dialog without a title, in a window as wide as the screen and as tall as
   * its content, with [content] centered in it: what a Compose `Dialog` without the platform
   * default width does. The white window background has no insets, so that the content is placed
   * like the Compose dialog's.
   */
  private fun showDialog(context: Context, content: View): Dialog {
    val dialog = Dialog(context)
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
    val window = checkNotNull(dialog.window) { "Dialog has no window" }
    window.setBackgroundDrawable(ColorDrawable(AndroidColor.WHITE))
    val frame = FrameLayout(context)
    val params =
      content.layoutParams as? FrameLayout.LayoutParams
        ?: FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
    params.gravity = Gravity.CENTER_HORIZONTAL
    frame.addView(content, params)
    dialog.setContentView(frame, ViewGroup.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    window.setLayout(MATCH_PARENT, WRAP_CONTENT)
    dialog.show()
    return dialog
  }

  /** A title, a body, and two buttons, as an alert dialog shows them. */
  private fun dialogView(context: Context): View =
    LinearLayout(context).apply {
      layoutParams = FrameLayout.LayoutParams(e2e.px(WIDTH_DP), WRAP_CONTENT)
      orientation = LinearLayout.VERTICAL
      setPadding(e2e.px(24), e2e.px(24), e2e.px(24), e2e.px(24))
      addView(red(context, TITLE, 20f))
      addView(red(context, BODY).apply { setPadding(0, e2e.px(16), 0, 0) })
      addView(
        LinearLayout(context).apply {
          orientation = LinearLayout.HORIZONTAL
          gravity = Gravity.END
          addView(
            red(context, CANCEL, 14f).apply { setPadding(e2e.px(8), e2e.px(16), e2e.px(8), 0) }
          )
          addView(red(context, CONFIRM, 14f).apply { setPadding(e2e.px(8), e2e.px(16), 0, 0) })
        },
        LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
      )
    }

  @Composable
  private fun AlertDialogScreen(confirm: String = CONFIRM) {
    ComposeDialog(onDismissRequest = {}, properties = PROPERTIES) {
      Column(Modifier.width(WIDTH_DP.dp).background(Color.White).padding(24.dp)) {
        Red(TITLE, fontSize = 20.sp)
        Red(BODY, modifier = Modifier.padding(top = 16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
          Red(CANCEL, Modifier.padding(start = 8.dp, top = 16.dp, end = 8.dp), 14.sp)
          Red(confirm, Modifier.padding(start = 8.dp, top = 16.dp), 14.sp)
        }
      }
    }
  }

  /** Shows a sheet with a title and a body, expanded, without a drag handle or a shape. */
  private fun showBottomSheet(context: Context): BottomSheetDialog {
    val dialog = BottomSheetDialog(context)
    dialog.setContentView(
      LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(AndroidColor.WHITE)
        setPadding(e2e.px(16), e2e.px(16), e2e.px(16), e2e.px(16))
        addView(red(context, TITLE, 20f))
        addView(red(context, BODY).apply { setPadding(0, e2e.px(8), 0, 0) })
      }
    )
    dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
    dialog.behavior.skipCollapsed = true
    dialog.show()
    return dialog
  }

  // Material3 1.4.0, the minimum of the Gradle build, has no rememberBottomSheetState, which
  // replaces rememberModalBottomSheetState in 1.6.0. The default state cannot be used instead: from
  // 1.6.0 on, it stops half-way up even for a sheet shorter than half the screen.
  @Suppress("DEPRECATION")
  @OptIn(ExperimentalMaterial3Api::class)
  @Composable
  private fun Sheet(body: String = BODY) {
    ModalBottomSheet(
      onDismissRequest = {},
      sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
      shape = RectangleShape,
      containerColor = Color.White,
      dragHandle = null,
    ) {
      Column(Modifier.fillMaxWidth().padding(16.dp)) {
        Red(TITLE, fontSize = 20.sp)
        Red(body, modifier = Modifier.padding(top = 8.dp))
      }
    }
  }

  private fun hintField(context: Context): View =
    EditText(context).apply {
      layoutParams = FrameLayout.LayoutParams(e2e.px(FIELD_WIDTH_DP), e2e.px(FIELD_HEIGHT_DP))
      gravity = Gravity.TOP or Gravity.START
      background = null
      setPadding(e2e.px(16), e2e.px(12), e2e.px(16), e2e.px(12))
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
      setTextColor(AndroidColor.RED)
      setHintTextColor(AndroidColor.RED)
      hint = PLACEHOLDER
      includeFontPadding = false
      isCursorVisible = false
    }

  /** The counterpart of [hintField]: a field of the same size that draws a placeholder. */
  @Composable
  private fun Placeholder() {
    val state = remember { TextFieldState("") }
    BasicTextField(
      state,
      Modifier.background(Color.White).size(FIELD_WIDTH_DP.dp, FIELD_HEIGHT_DP.dp),
      textStyle = RED,
      cursorBrush = SolidColor(Color.Transparent),
      decorator =
        TextFieldDecorator { inner ->
          Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            if (state.text.isEmpty()) BasicText(PLACEHOLDER, style = RED)
            inner()
          }
        },
    )
  }

  private fun red(context: Context, text: String, sizeSp: Float = 16f): TextView =
    TextView(context).apply {
      this.text = text
      setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
      setTextColor(AndroidColor.RED)
      includeFontPadding = false
    }

  @Composable
  private fun Red(text: String, modifier: Modifier = Modifier, fontSize: TextUnit = 16.sp) =
    BasicText(text, modifier, style = TextStyle(color = Color.Red, fontSize = fontSize))

  private companion object {
    const val WIDTH_DP = 280
    const val FIELD_WIDTH_DP = 200
    const val FIELD_HEIGHT_DP = 48
    const val BEHIND = "Items in the list"
    const val TITLE = "Remove item"
    const val BODY = "The item is removed now"
    const val CANCEL = "CANCEL"
    const val CONFIRM = "REMOVE NOW"
    const val PLACEHOLDER = "Search here"
    val RED = TextStyle(color = Color.Red, fontSize = 16.sp)

    /** The dialog is as wide as its content, like the View dialog. */
    val PROPERTIES = DialogProperties(usePlatformDefaultWidth = false)
  }
}
