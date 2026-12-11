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
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.View.MeasureSpec
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.CaptureJson
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.capture.ScreenSettle
import com.google.uiverification.capture.TextProbe
import com.google.uiverification.capture.view.material.MaterialAdapters
import com.google.uiverification.diff.Category
import com.google.uiverification.diff.Diff
import com.google.uiverification.diff.ReportText
import com.google.uiverification.diff.Verdict
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Real-rendering Robolectric end-to-end tests (overview.md R1) covering:
 * 1. Opaque root background added over a transparent legacy root (with `migratedRoots` inside an
 *    opaque host window `DecorView`, and standalone without `migratedRoots`).
 * 2. Dark mode verification via [DisplayProfile.PHONE_COMPACT_DARK].
 * 3. Constrained-height (`AT_MOST` / `WRAP_CONTENT`) host catching `Modifier.fillMaxSize()`
 *    expansion vs legacy `WRAP_CONTENT`.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = DisplayProfile.PHONE_COMPACT_QUALIFIERS)
class RootBackgroundAndHostEndToEndTest {

  @Test
  fun transparentLegacyRoot_vsTransparentComposeRoot_isMatched() {
    val legacy = captureInHost(opaqueLegacyRoot = false)
    val migrated = captureComposeInHost { Column(Modifier.fillMaxWidth()) { Label("Convert") } }

    val report = Diff.diff(legacy, migrated)

    assertWithMessage(ReportText.summary(report)).that(report.verdict).isEqualTo(Verdict.MATCHED)
    assertWithMessage(ReportText.summary(report))
      .that(report.developerVerdict)
      .isEqualTo(Verdict.MATCHED)
  }

  @Test
  fun opaqueLegacyRoot_vsOpaqueComposeSurface_isMatched() {
    val legacy = captureInHost(opaqueLegacyRoot = true)
    val migrated = captureComposeInHost {
      Surface(Modifier.fillMaxSize(), color = Color(0xFF1C110C)) {
        Column(Modifier.fillMaxWidth()) { Label("Convert") }
      }
    }

    val report = Diff.diff(legacy, migrated)

    assertWithMessage(ReportText.summary(report)).that(report.verdict).isEqualTo(Verdict.MATCHED)
    assertWithMessage(ReportText.summary(report))
      .that(report.developerVerdict)
      .isEqualTo(Verdict.MATCHED)
  }

  @Test
  fun mutant_transparentLegacyRoot_vsOpaqueComposeSurface_isUnmatchedOnRootBackground() {
    val legacy = captureInHost(opaqueLegacyRoot = false)
    val migrated = captureComposeInHost {
      Surface(Modifier.fillMaxSize(), color = Color(0xFF1C110C)) {
        Column(Modifier.fillMaxWidth()) { Label("Convert") }
      }
    }

    val report = Diff.diff(legacy, migrated)
    val summary = ReportText.summary(report)

    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.UNMATCHED)
    assertWithMessage(summary).that(report.developerVerdict).isEqualTo(Verdict.UNMATCHED)
    assertWithMessage(summary).that(report.verdict(Category.COMPONENT)).isEqualTo(Verdict.UNMATCHED)
    val rootCheck =
      report.findings.flatMap { it.checks }.firstOrNull { it.dimension == Diff.ROOT_BACKGROUND }
    assertWithMessage(summary).that(rootCheck).isNotNull()
    assertThat(rootCheck?.legacy).isEqualTo("transparent")
    assertThat(rootCheck?.migrated).isEqualTo("opaque")
  }

  @Test
  fun mutant_transparentLegacyRoot_vsOpaqueComposeBackground_withoutGate_isUnmatched() {
    val controller = Robolectric.buildActivity(ComponentActivity::class.java)
    val activity = controller.setup().get()
    try {
      val legacyRoot = FrameLayout(activity)
      legacyRoot.addView(
        labelView(activity, "Convert"),
        FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT),
      )
      activity.setContentView(legacyRoot)
      val legacy = captureScreen(legacyRoot, migratedRoots = emptyList())

      val composeRoot =
        ComposeView(activity).apply {
          setContent { Box(Modifier.fillMaxSize().background(Color.White)) { Label("Convert") } }
        }
      activity.setContentView(composeRoot)
      val migrated = captureScreen(composeRoot, migratedRoots = emptyList())

      val report = Diff.diff(legacy, migrated)
      val summary = ReportText.summary(report)
      assertWithMessage(summary).that(report.developerVerdict).isEqualTo(Verdict.UNMATCHED)
      assertWithMessage(summary)
        .that(report.findings.flatMap { it.checks }.map { it.dimension })
        .contains(Diff.ROOT_BACKGROUND)
    } finally {
      controller.pause().stop().destroy()
      shadowOf(Looper.getMainLooper()).idle()
    }
  }

  @Test
  fun phoneCompactDark_capturesNightMode_andCatchesOpaqueSurfaceOverBlackWindow() {
    RuntimeEnvironment.setQualifiers(DisplayProfile.PHONE_COMPACT_DARK.qualifiers)
    val legacy = captureInHost(opaqueLegacyRoot = false, windowBackground = AndroidColor.BLACK)
    val migratedTransparent =
      captureComposeInHost(windowBackground = AndroidColor.BLACK) {
        Column(Modifier.fillMaxWidth()) { Label("Convert") }
      }
    val migratedOpaque =
      captureComposeInHost(windowBackground = AndroidColor.BLACK) {
        Surface(Modifier.fillMaxSize(), color = Color(0xFF1C110C)) {
          Column(Modifier.fillMaxWidth()) { Label("Convert") }
        }
      }

    assertThat(DisplayProfile.PHONE_COMPACT_DARK.matches(legacy)).isTrue()
    assertThat(legacy.conditions.night).isTrue()
    assertThat(Diff.diff(legacy, migratedTransparent).developerVerdict).isEqualTo(Verdict.MATCHED)
    assertThat(Diff.diff(legacy, migratedOpaque).developerVerdict).isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun constrainedHeightHost_fillMaxSizeMutant_divergesFromWrapContentLegacy() {
    val legacy =
      captureInConstrainedHeightHost(maxHeightDp = 400) { context ->
        LinearLayout(context).apply {
          orientation = LinearLayout.VERTICAL
          layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
          addView(labelView(context, "Distance"))
        }
      }
    val migratedWrap =
      captureComposeInConstrainedHeightHost(maxHeightDp = 400) {
        Column(Modifier.fillMaxWidth()) { Label("Distance") }
      }
    val migratedFillMaxSize =
      captureComposeInConstrainedHeightHost(maxHeightDp = 400) {
        Column(Modifier.fillMaxSize()) { Label("Distance") }
      }

    val matchedReport = Diff.diff(legacy, migratedWrap)
    assertWithMessage(ReportText.summary(matchedReport))
      .that(matchedReport.verdict)
      .isEqualTo(Verdict.MATCHED)

    val mutantReport = Diff.diff(legacy, migratedFillMaxSize)
    assertWithMessage(ReportText.summary(mutantReport))
      .that(mutantReport.verdict)
      .isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun constrainedHeightHostWithOpaqueBackground_catchesOpaqueComposeSurfaceInsideIt() {
    val legacy =
      captureInConstrainedHeightHost(maxHeightDp = 400) { context ->
        LinearLayout(context).apply {
          orientation = LinearLayout.VERTICAL
          layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
          addView(labelView(context, "Distance"))
        }
      }
    val migratedOpaqueSurface =
      captureComposeInConstrainedHeightHost(maxHeightDp = 400) {
        Surface(Modifier.fillMaxWidth(), color = Color(0xFF1C110C)) {
          Column(Modifier.fillMaxWidth()) { Label("Distance") }
        }
      }

    val report = Diff.diff(legacy, migratedOpaqueSurface)
    val summary = ReportText.summary(report)

    assertWithMessage(summary).that(report.developerVerdict).isEqualTo(Verdict.UNMATCHED)
    assertWithMessage(summary).that(report.verdict(Category.COMPONENT)).isEqualTo(Verdict.UNMATCHED)
    val rootCheck =
      report.findings.flatMap { it.checks }.firstOrNull { it.dimension == Diff.ROOT_BACKGROUND }
    assertWithMessage(summary).that(rootCheck).isNotNull()
    assertThat(rootCheck?.legacy).isEqualTo("transparent")
    assertThat(rootCheck?.migrated).isEqualTo("opaque")
  }

  private fun captureInHost(
    opaqueLegacyRoot: Boolean,
    windowBackground: Int = AndroidColor.WHITE,
  ): CaptureResult {
    val controller = Robolectric.buildActivity(ComponentActivity::class.java)
    val activity = controller.setup().get()
    try {
      val host = FrameLayout(activity).apply { setBackgroundColor(windowBackground) }
      val container = FrameLayout(activity)
      val content =
        LinearLayout(activity).apply {
          orientation = LinearLayout.VERTICAL
          if (opaqueLegacyRoot) setBackgroundColor(0xFF1C110C.toInt())
          addView(labelView(activity, "Convert"))
        }
      container.addView(content, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
      host.addView(container, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
      activity.setContentView(host)
      return captureScreen(host, migratedRoots = listOf(container))
    } finally {
      controller.pause().stop().destroy()
      shadowOf(Looper.getMainLooper()).idle()
    }
  }

  private fun captureComposeInHost(
    windowBackground: Int = AndroidColor.WHITE,
    content: @Composable () -> Unit,
  ): CaptureResult {
    val controller = Robolectric.buildActivity(ComponentActivity::class.java)
    val activity = controller.setup().get()
    try {
      val host = FrameLayout(activity).apply { setBackgroundColor(windowBackground) }
      val container = FrameLayout(activity)
      val composeView = ComposeView(activity).apply { setContent(content) }
      container.addView(composeView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
      host.addView(container, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
      activity.setContentView(host)
      return captureScreen(host, migratedRoots = listOf(container))
    } finally {
      controller.pause().stop().destroy()
      shadowOf(Looper.getMainLooper()).idle()
    }
  }

  private fun captureInConstrainedHeightHost(
    maxHeightDp: Int,
    content: (Context) -> View,
  ): CaptureResult {
    val controller = Robolectric.buildActivity(ComponentActivity::class.java)
    val activity = controller.setup().get()
    try {
      val outer = FrameLayout(activity).apply { setBackgroundColor(AndroidColor.WHITE) }
      val maxHeightPx = (maxHeightDp * activity.resources.displayMetrics.density).toInt()
      val sheet =
        AtMostFrameLayout(activity, maxHeightPx).apply {
          setBackgroundColor(0xFFF0F0F0.toInt())
          addView(content(activity))
        }
      outer.addView(sheet, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
      activity.setContentView(outer)
      return captureScreen(outer, migratedRoots = listOf(sheet))
    } finally {
      controller.pause().stop().destroy()
      shadowOf(Looper.getMainLooper()).idle()
    }
  }

  private fun captureComposeInConstrainedHeightHost(
    maxHeightDp: Int,
    content: @Composable () -> Unit,
  ): CaptureResult {
    val controller = Robolectric.buildActivity(ComponentActivity::class.java)
    val activity = controller.setup().get()
    try {
      val outer = FrameLayout(activity).apply { setBackgroundColor(AndroidColor.WHITE) }
      val maxHeightPx = (maxHeightDp * activity.resources.displayMetrics.density).toInt()
      val sheet =
        AtMostFrameLayout(activity, maxHeightPx).apply {
          setBackgroundColor(0xFFF0F0F0.toInt())
          addView(
            ComposeView(activity).apply { setContent(content) },
            FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
          )
        }
      outer.addView(sheet, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
      activity.setContentView(outer)
      return captureScreen(outer, migratedRoots = listOf(sheet))
    } finally {
      controller.pause().stop().destroy()
      shadowOf(Looper.getMainLooper()).idle()
    }
  }

  private fun captureScreen(root: View, migratedRoots: List<View?>): CaptureResult {
    val capture =
      TextProbe.capture(root, MaterialAdapters.ALL, migratedRoots = { migratedRoots }) {
        ScreenSettle.settle(root, { shadowOf(Looper.getMainLooper()).idle() })
      }
    return CaptureJson.read(CaptureJson.write(capture))
  }

  private fun labelView(context: Context, text: String): TextView =
    TextView(context).apply {
      this.text = text
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
      setTextColor(AndroidColor.RED)
      includeFontPadding = false
    }

  @Composable
  private fun Label(text: String) {
    BasicText(text, style = TextStyle(color = Color.Red, fontSize = 16.sp))
  }

  private class AtMostFrameLayout(context: Context, private val maxHeightPx: Int) :
    FrameLayout(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
      val capped = minOf(MeasureSpec.getSize(heightMeasureSpec), maxHeightPx)
      super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(capped, MeasureSpec.AT_MOST))
    }
  }
}
