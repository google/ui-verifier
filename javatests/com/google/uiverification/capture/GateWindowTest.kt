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

package com.google.uiverification.capture

import android.app.AlertDialog
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.window.Dialog
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.CaptureJson
import com.google.uiverification.diff.MigrationGate
import com.google.uiverification.diff.ReportText
import com.google.uiverification.diff.Verdict
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Checks the windows that code opens over a migrated screen: the gate lists each, judged from its
 * content, without deciding by default, and decides on them when the caller declares them gated.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GateWindowTest {

  private lateinit var activity: ComponentActivity

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
  }

  @Test
  fun viewDialogIsListedAndDecidesOnlyWhenGated() {
    show(compose { BasicText("BODY") })
    AlertDialog.Builder(activity).setMessage("LEGACY").show()
    settle()
    val capture = capture()

    val listed = MigrationGate.check(capture)
    val gated = MigrationGate.check(capture, gateWindows = true)

    assertThat(listed.verdict).isEqualTo(Verdict.MATCHED)
    assertThat(listed.windows.single().verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(ReportText.summary(listed)).contains("window 1 (report-only) content")
    assertThat(gated.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(ReportText.summary(gated)).contains("window 1 (gated) content")
    assertThat(CaptureJson.read(CaptureJson.write(capture))).isEqualTo(capture)
  }

  @Test
  fun composeDialogPassesEvenWhenGated() {
    show(
      compose {
        BasicText("BODY")
        Dialog(onDismissRequest = {}) { Box(Modifier.background(Color.White)) { BasicText("IN") } }
      }
    )
    val capture = capture()

    val gated = MigrationGate.check(capture, gateWindows = true)

    assertThat(gated.windows.single().verdict).isEqualTo(Verdict.MATCHED)
    assertThat(gated.verdict).isEqualTo(Verdict.MATCHED)
  }

  private fun capture() =
    ScreenCapture.capture(activity.window.decorView, migratedRoots = listOf(content()))

  private fun content(): View = activity.findViewById(android.R.id.content)

  private fun show(view: View) {
    activity.setContentView(view)
    settle()
  }

  private fun settle() {
    assertThat(ScreenSettle.settle(activity.window.decorView, ::idle)).isTrue()
  }

  private fun compose(content: @Composable () -> Unit): ComposeView =
    ComposeView(activity).apply {
      layoutParams = ViewGroup.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
      setContent(content)
    }

  private fun idle() = shadowOf(Looper.getMainLooper()).idle()
}
