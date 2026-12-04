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
import android.content.res.ColorStateList
import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.Window
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog as ComposeDialog
import androidx.compose.ui.window.DialogProperties
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.diff.Check
import com.google.uiverification.diff.ProfileDiff
import com.google.uiverification.diff.ReportText
import com.google.uiverification.diff.Verdict
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

/**
 * Captures one screen, a text and an image behind a dialog with a title and a body, under each
 * standard display profile ([DisplayProfile.STANDARD]) on both sides, and compares the captures
 * profile by profile with [ProfileDiff] (docs/diff.md, "Display profiles").
 *
 * Each profile is set with `RuntimeEnvironment.setQualifiers` before a new activity is built, as a
 * project's capture test can do in a loop or in one test class per profile with `@Config(qualifiers
 * = DisplayProfile.PHONE_COMPACT_QUALIFIERS)`. The text and the image are at the bottom of the
 * screen, so that they move with the screen height of each profile.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProfileEndToEndTest {

  /** The captures of one side, by profile. */
  private class Captures(
    val captures: Map<DisplayProfile, CaptureResult>,
    val inks: Map<DisplayProfile, EndToEnd.Ink?>,
  )

  @Test
  fun everyProfile_matches_andIsComparedOnItsOwnDisplay() {
    val legacy = captureAll(migrated = false)
    val migrated = captureAll(migrated = true)

    val report = ProfileDiff.diff(legacy.captures, migrated.captures)

    val summary = ReportText.summary(report)
    for (profile in DisplayProfile.STANDARD) {
      assertWithMessage("$summary\n${profile.name}: the screens must draw the same ink")
        .that(migrated.inks.getValue(profile)?.isNear(legacy.inks.getValue(profile)))
        .isTrue()
      assertWithMessage(summary).that(profile.matches(legacy.captures.getValue(profile))).isTrue()
      assertWithMessage(summary)
        .that(report.reports.getValue(profile).verdict)
        .isEqualTo(Verdict.MATCHED)
      // Two windows: the activity and the dialog.
      assertWithMessage(summary).that(legacy.captures.getValue(profile).state.windows).hasSize(2)
    }
    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.MATCHED)
    assertThat(report.checks.map { it.verdict })
      .containsExactly(Verdict.MATCHED, Verdict.MATCHED, Verdict.MATCHED)
    // The text behind the dialog sits lower on the taller screen.
    val compactBehind = behindTop(legacy.captures.getValue(DisplayProfile.PHONE_COMPACT))
    val tallBehind = behindTop(legacy.captures.getValue(DisplayProfile.PHONE_TALL))
    assertThat(tallBehind - compactBehind).isEqualTo((960 - 640) * 2f)

    // A capture of another profile, labeled as the compact phone, is not compared.
    val mislabeled = migrated.captures.toMutableMap()
    mislabeled[DisplayProfile.PHONE_COMPACT] = migrated.captures.getValue(DisplayProfile.TABLET)
    val mislabeledReport = ProfileDiff.diff(legacy.captures, mislabeled)
    assertThat(mislabeledReport.verdict).isEqualTo(Verdict.UNVERIFIED)
    assertThat(mislabeledReport.reports.keys)
      .containsExactly(DisplayProfile.PHONE_TALL, DisplayProfile.TABLET)
    assertThat(mislabeledReport.checks.first())
      .isEqualTo(
        Check(
          "${ProfileDiff.PROFILE} phone_compact",
          Verdict.UNVERIFIED,
          "captured on w360dp-h640dp-xhdpi",
          "captured on w800dp-h1280dp at density 1.0, LTR, day, at font scale 1.0, " +
            "not on w360dp-h640dp-xhdpi",
        )
      )

    // A profile captured on the legacy side only is named, not left out.
    val missing = migrated.captures - DisplayProfile.TABLET
    val missingReport = ProfileDiff.diff(legacy.captures, missing)
    assertThat(missingReport.verdict).isEqualTo(Verdict.UNVERIFIED)
    assertThat(ReportText.summary(missingReport))
      .contains(
        "UNVERIFIED display profile tablet: captured on w800dp-h1280dp-mdpi -> not captured"
      )
  }

  /** A difference on one profile is unmatched on that profile only. */
  @Test
  fun differenceOnOneProfile_isUnmatchedThere() {
    val legacy = captureAll(migrated = false)
    val migrated = captureAll(migrated = true, tabletBody = "The item is gone now")

    val report = ProfileDiff.diff(legacy.captures, migrated.captures)

    assertThat(report.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(report.reports.getValue(DisplayProfile.PHONE_COMPACT).verdict)
      .isEqualTo(Verdict.MATCHED)
    assertThat(report.reports.getValue(DisplayProfile.PHONE_TALL).verdict)
      .isEqualTo(Verdict.MATCHED)
    assertThat(report.reports.getValue(DisplayProfile.TABLET).verdict).isEqualTo(Verdict.UNMATCHED)
  }

  private fun captureAll(migrated: Boolean, tabletBody: String = BODY): Captures {
    val captures = LinkedHashMap<DisplayProfile, CaptureResult>()
    val inks = LinkedHashMap<DisplayProfile, EndToEnd.Ink?>()
    for (profile in DisplayProfile.STANDARD) {
      RuntimeEnvironment.setQualifiers(profile.qualifiers)
      val controller = Robolectric.buildActivity(ComponentActivity::class.java)
      val activity = controller.setup().get()
      val e2e = EndToEnd(activity)
      val body = if (profile == DisplayProfile.TABLET) tabletBody else BODY
      val screen =
        if (migrated) {
          e2e.showCompose { ComposeScreen(body) }
        } else {
          lateinit var dialog: Dialog
          val shown = e2e.showView { context ->
            dialog = showDialog(context, dialogView(context, e2e))
            behind(context, e2e)
          }
          dialog.dismiss()
          shown
        }
      captures[profile] = screen.capture
      inks[profile] = screen.ink
      controller.pause().stop().destroy()
      // Runs what destroying the activity posts, such as disposing its compositions on Compose's
      // AndroidUiDispatcher.Main. That dispatcher is one per process and posts to the main looper
      // only while it has no message there yet; Robolectric drops the messages left in the looper
      // at the end of a test, so a dropped one would stop recomposition in every later test that
      // runs in the same JVM.
      shadowOf(Looper.getMainLooper()).idle()
    }
    return Captures(captures, inks)
  }

  private fun behindTop(capture: CaptureResult): Float =
    capture.aspectsOf<TextAspect>().single { it.text == BEHIND }.bounds.top

  // The View screen.

  private fun behind(context: Context, e2e: EndToEnd): View =
    LinearLayout(context).apply {
      orientation = LinearLayout.VERTICAL
      layoutParams =
        FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.START)
      setPadding(e2e.px(16), 0, 0, e2e.px(16))
      addView(
        ImageView(context).apply {
          setImageResource(R.drawable.ic_star)
          imageTintList = ColorStateList.valueOf(AndroidColor.BLUE)
        },
        LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT),
      )
      addView(red(context, BEHIND), LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
    }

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

  private fun dialogView(context: Context, e2e: EndToEnd): View =
    LinearLayout(context).apply {
      layoutParams = FrameLayout.LayoutParams(e2e.px(WIDTH_DP), WRAP_CONTENT)
      orientation = LinearLayout.VERTICAL
      setPadding(e2e.px(24), e2e.px(24), e2e.px(24), e2e.px(24))
      addView(red(context, TITLE, 20f))
      addView(red(context, BODY).apply { setPadding(0, e2e.px(16), 0, 0) })
    }

  private fun red(context: Context, text: String, sizeSp: Float = 16f): TextView =
    TextView(context).apply {
      this.text = text
      setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
      setTextColor(AndroidColor.RED)
      includeFontPadding = false
    }

  // The Compose screen.

  @Composable
  private fun ComposeScreen(body: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomStart) {
      Column(Modifier.padding(start = 16.dp, bottom = 16.dp)) {
        Image(painterResource(R.drawable.ic_star), null, colorFilter = ColorFilter.tint(Color.Blue))
        Red(BEHIND)
      }
    }
    ComposeDialog(onDismissRequest = {}, properties = PROPERTIES) {
      Column(Modifier.width(WIDTH_DP.dp).background(Color.White).padding(24.dp)) {
        Red(TITLE, fontSize = 20.sp)
        Red(body, Modifier.padding(top = 16.dp))
      }
    }
  }

  @Composable
  private fun Red(text: String, modifier: Modifier = Modifier, fontSize: TextUnit = 16.sp) =
    BasicText(text, modifier, style = TextStyle(color = Color.Red, fontSize = fontSize))

  private companion object {
    const val WIDTH_DP = 280
    const val BEHIND = "Items in the list"
    const val TITLE = "Remove item"
    const val BODY = "The item is removed now"

    /** The dialog is as wide as its content, like the View dialog. */
    val PROPERTIES = DialogProperties(usePlatformDefaultWidth = false)
  }
}
