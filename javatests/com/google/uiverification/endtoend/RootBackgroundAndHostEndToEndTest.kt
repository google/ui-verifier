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
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
  fun transparentLegacyRoot_vsOpaqueComposeSurface_isMatchedWithReportOnlyRootBackground() {
    val legacy = captureInHost(opaqueLegacyRoot = false)
    val migrated = captureComposeInHost {
      Surface(Modifier.fillMaxSize(), color = Color(0xFF1C110C)) {
        Column(Modifier.fillMaxWidth()) { Label("Convert") }
      }
    }

    val report = Diff.diff(legacy, migrated)
    val summary = ReportText.summary(report)

    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.MATCHED)
    assertWithMessage(summary).that(report.developerVerdict).isEqualTo(Verdict.MATCHED)
    assertWithMessage(summary).that(report.verdict(Category.COMPONENT)).isEqualTo(Verdict.MATCHED)
    val rootCheck = report.reportOnlyChecks.firstOrNull { it.dimension == Diff.ROOT_BACKGROUND }
    assertWithMessage(summary).that(rootCheck).isNotNull()
    assertThat(rootCheck?.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(rootCheck?.legacy).isEqualTo("transparent")
    assertThat(rootCheck?.migrated).isEqualTo("opaque")
  }

  @Test
  fun transparentLegacyRoot_vsOpaqueComposeBackground_withoutGate_isMatchedWithReportOnlyCheck() {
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
      assertWithMessage(summary).that(report.developerVerdict).isEqualTo(Verdict.MATCHED)
      assertWithMessage(summary)
        .that(report.reportOnlyChecks.map { it.dimension })
        .contains(Diff.ROOT_BACKGROUND)
    } finally {
      controller.pause().stop().destroy()
      shadowOf(Looper.getMainLooper()).idle()
    }
  }

  @Test
  fun phoneCompactDark_capturesNightMode_andReportsOpaqueSurfaceOverBlackWindow() {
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
    val opaqueReport = Diff.diff(legacy, migratedOpaque)
    assertThat(opaqueReport.developerVerdict).isEqualTo(Verdict.MATCHED)
    assertThat(opaqueReport.reportOnlyChecks.map { it.dimension }).contains(Diff.ROOT_BACKGROUND)
  }

  @Test
  fun phoneLargeFont_matchesSmallAndLargeSpText_andCatchesLargeFontOnlyMutants() {
    fun buildLegacy(context: Context): View {
      val widthPx = (180 * context.resources.displayMetrics.density).toInt()
      return LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(
          TextView(context).apply {
            text = "Body 14sp"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(AndroidColor.BLACK)
            includeFontPadding = false
          },
          LinearLayout.LayoutParams(widthPx, WRAP_CONTENT),
        )
        addView(
          TextView(context).apply {
            text = "Convert Units"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
            setTextColor(AndroidColor.BLACK)
            includeFontPadding = false
          },
          LinearLayout.LayoutParams(widthPx, WRAP_CONTENT),
        )
      }
    }

    fun captureView(): CaptureResult {
      val controller = Robolectric.buildActivity(ComponentActivity::class.java)
      val activity = controller.setup().get()
      try {
        val root = FrameLayout(activity)
        root.addView(buildLegacy(activity), FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        activity.setContentView(root)
        return captureScreen(root, migratedRoots = emptyList())
      } finally {
        controller.pause().stop().destroy()
        shadowOf(Looper.getMainLooper()).idle()
      }
    }

    fun captureCompose(content: @Composable () -> Unit): CaptureResult {
      val controller = Robolectric.buildActivity(ComponentActivity::class.java)
      val activity = controller.setup().get()
      try {
        val compose = ComposeView(activity).apply { setContent(content) }
        activity.setContentView(compose)
        return captureScreen(compose, migratedRoots = emptyList())
      } finally {
        controller.pause().stop().destroy()
        shadowOf(Looper.getMainLooper()).idle()
      }
    }

    val equivalentCompose: @Composable () -> Unit = {
      Column(Modifier.fillMaxWidth()) {
        BasicText(
          "Body 14sp",
          Modifier.fillMaxWidth(0.5f),
          style = TextStyle(color = Color.Black, fontSize = 14.sp),
        )
        BasicText(
          "Convert Units",
          Modifier.fillMaxWidth(0.5f),
          style = TextStyle(color = Color.Black, fontSize = 28.sp),
        )
      }
    }

    // Mutant 1: non-scaling dp-sized text (matches at 1.0f, diverges on fontSize at 2.0f).
    val nonScalingDpMutant: @Composable () -> Unit = {
      val bodyDpAsSp = with(LocalDensity.current) { 14.dp.toSp() }
      Column(Modifier.fillMaxWidth()) {
        BasicText(
          "Body 14sp",
          Modifier.fillMaxWidth(0.5f),
          style = TextStyle(color = Color.Black, fontSize = bodyDpAsSp),
        )
        BasicText(
          "Convert Units",
          Modifier.fillMaxWidth(0.5f),
          style = TextStyle(color = Color.Black, fontSize = 28.sp),
        )
      }
    }

    // Mutant 2: maxLines = 1 + Ellipsis on 28sp heading (fits at 1.0f, ellipsizes at 2.0f).
    val ellipsizedMutant: @Composable () -> Unit = {
      Column(Modifier.fillMaxWidth()) {
        BasicText(
          "Body 14sp",
          Modifier.fillMaxWidth(0.5f),
          style = TextStyle(color = Color.Black, fontSize = 14.sp),
        )
        BasicText(
          "Convert Units",
          Modifier.fillMaxWidth(0.5f),
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          style = TextStyle(color = Color.Black, fontSize = 28.sp),
        )
      }
    }

    try {
      // At fontScale = 1.0f, both mutants pass (hiding the large-font regressions).
      RuntimeEnvironment.setFontScale(1.0f)
      val legacy1x = captureView()
      assertWithMessage("1.0x equivalent")
        .that(Diff.diff(legacy1x, captureCompose(equivalentCompose)).verdict)
        .isEqualTo(Verdict.MATCHED)
      assertWithMessage("1.0x hides non-scaling dp mutant")
        .that(Diff.diff(legacy1x, captureCompose(nonScalingDpMutant)).verdict)
        .isEqualTo(Verdict.MATCHED)
      assertWithMessage("1.0x hides single-line ellipsis mutant")
        .that(Diff.diff(legacy1x, captureCompose(ellipsizedMutant)).developerVerdict)
        .isEqualTo(Verdict.MATCHED)

      // At DisplayProfile.PHONE_LARGE_FONT (fontScale = 2.0f), equivalent View/Compose matches
      // across both 14sp and 28sp (non-linear FontScaleConverter), while both mutants are caught.
      RuntimeEnvironment.setFontScale(DisplayProfile.PHONE_LARGE_FONT.fontScale)
      val legacy2x = captureView()
      assertThat(DisplayProfile.PHONE_LARGE_FONT.matches(legacy2x)).isTrue()
      assertThat(legacy2x.conditions.fontScale).isEqualTo(2.0f)

      val matched2x = Diff.diff(legacy2x, captureCompose(equivalentCompose))
      assertWithMessage("2.0x equivalent\n${ReportText.summary(matched2x)}")
        .that(matched2x.verdict)
        .isEqualTo(Verdict.MATCHED)

      val dpMutant2x = Diff.diff(legacy2x, captureCompose(nonScalingDpMutant))
      assertWithMessage("2.0x must catch non-scaling dp mutant\n${ReportText.summary(dpMutant2x)}")
        .that(dpMutant2x.verdict)
        .isEqualTo(Verdict.UNMATCHED)

      val ellipsisMutant2x = Diff.diff(legacy2x, captureCompose(ellipsizedMutant))
      assertWithMessage("2.0x must catch ellipsis mutant\n${ReportText.summary(ellipsisMutant2x)}")
        .that(ellipsisMutant2x.developerVerdict)
        .isEqualTo(Verdict.UNMATCHED)
    } finally {
      RuntimeEnvironment.setFontScale(1.0f)
    }
  }

  @Test
  fun constrainedHeightHost_fillMaxSizeMutant_divergesFromWrapContentLegacy() {
    for (gravity in listOf(Gravity.BOTTOM, Gravity.TOP)) {
      val legacy =
        captureInConstrainedHeightHost(maxHeightDp = 400, gravity = gravity) { context ->
          rowsView(context, itemCount = 6, withScroll = false)
        }
      val migratedWrap =
        captureComposeInConstrainedHeightHost(maxHeightDp = 400, gravity = gravity) {
          Rows(itemCount = 6, Modifier.fillMaxWidth())
        }
      val migratedFillMaxSize =
        captureComposeInConstrainedHeightHost(maxHeightDp = 400, gravity = gravity) {
          Box(Modifier.fillMaxSize()) { Rows(itemCount = 6, Modifier.fillMaxWidth()) }
        }

      val matchedReport = Diff.diff(legacy, migratedWrap)
      assertWithMessage("gravity=$gravity\n${ReportText.summary(matchedReport)}")
        .that(matchedReport.verdict)
        .isEqualTo(Verdict.MATCHED)
      assertWithMessage("gravity=$gravity\n${ReportText.summary(matchedReport)}")
        .that(matchedReport.developerVerdict)
        .isEqualTo(Verdict.MATCHED)

      val mutantReport = Diff.diff(legacy, migratedFillMaxSize)
      val summary = ReportText.summary(mutantReport)
      assertWithMessage("gravity=$gravity\n$summary")
        .that(mutantReport.developerVerdict)
        .isEqualTo(Verdict.MATCHED)
      val heightCheck =
        mutantReport.reportOnlyChecks.firstOrNull { it.dimension == Diff.ROOT_HEIGHT }
      assertWithMessage("gravity=$gravity\n$summary").that(heightCheck).isNotNull()
      assertThat(heightCheck?.verdict).isEqualTo(Verdict.UNMATCHED)
      assertThat(heightCheck?.legacy).isEqualTo("240dp")
      assertThat(heightCheck?.migrated).isEqualTo("400dp")
    }
  }

  @Test
  fun constrainedHeightHost_equivalentScrollViewVsVerticalScroll_isMatched() {
    for (itemCount in listOf(6, 12)) {
      val legacy =
        captureInConstrainedHeightHost(maxHeightDp = 300) { context ->
          rowsView(context, itemCount = itemCount, withScroll = true)
        }
      val migrated =
        captureComposeInConstrainedHeightHost(maxHeightDp = 300) {
          Rows(itemCount = itemCount, Modifier.fillMaxWidth().verticalScroll(rememberScrollState()))
        }

      val report = Diff.diff(legacy, migrated)
      val summary = ReportText.summary(report)
      assertWithMessage("itemCount=$itemCount\n$summary")
        .that(report.developerVerdict)
        .isEqualTo(Verdict.MATCHED)
      assertWithMessage("itemCount=$itemCount\n$summary")
        .that(report.verdict)
        .isEqualTo(Verdict.MATCHED)
    }
  }

  @Test
  fun constrainedHeightHost_unexpectedVerticalScroll_isReportOnlyOnRootScroll() {
    // Natural height 480dp > maxHeightDp 300dp: legacy has no ScrollView, while Compose introduces
    // internal scrolling via Modifier.verticalScroll(...). Reported in reportOnlyChecks without
    // failing developerVerdict (consistent with docs/limitation.md).
    val legacy =
      captureInConstrainedHeightHost(maxHeightDp = 300) { context ->
        rowsView(context, itemCount = 12, withScroll = false)
      }
    val migratedScroll =
      captureComposeInConstrainedHeightHost(maxHeightDp = 300) {
        Rows(itemCount = 12, Modifier.fillMaxWidth().verticalScroll(rememberScrollState()))
      }

    val report = Diff.diff(legacy, migratedScroll)
    val summary = ReportText.summary(report)

    assertWithMessage(summary).that(report.developerVerdict).isEqualTo(Verdict.MATCHED)
    assertWithMessage(summary).that(report.verdict(Category.COMPONENT)).isEqualTo(Verdict.MATCHED)
    val scrollCheck = report.reportOnlyChecks.firstOrNull { it.dimension == Diff.ROOT_SCROLL }
    assertWithMessage(summary).that(scrollCheck).isNotNull()
    assertThat(scrollCheck?.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(scrollCheck?.legacy).isEqualTo("not scrollable")
    assertThat(scrollCheck?.migrated).isEqualTo("scrollable")
  }

  @Test
  fun constrainedHeightHostWithOpaqueBackground_reportsOpaqueComposeSurfaceInsideIt() {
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

    assertWithMessage(summary).that(report.developerVerdict).isEqualTo(Verdict.MATCHED)
    assertWithMessage(summary).that(report.verdict(Category.COMPONENT)).isEqualTo(Verdict.MATCHED)
    val rootCheck = report.reportOnlyChecks.firstOrNull { it.dimension == Diff.ROOT_BACKGROUND }
    assertWithMessage(summary).that(rootCheck).isNotNull()
    assertThat(rootCheck?.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(rootCheck?.legacy).isEqualTo("transparent")
    assertThat(rootCheck?.migrated).isEqualTo("opaque")
  }

  @Test
  fun fullScreenProfile_wrapContentLegacy120dpVsMatchParentCompose640dp_isMatched() {
    val controllerLegacy = Robolectric.buildActivity(ComponentActivity::class.java)
    val legacyActivity = controllerLegacy.setup().get()
    val legacy =
      try {
        val density = legacyActivity.resources.displayMetrics.density
        val host = FrameLayout(legacyActivity)
        val container =
          LinearLayout(legacyActivity).apply {
            orientation = LinearLayout.VERTICAL
            addView(
              labelView(legacyActivity, "Header"),
              LinearLayout.LayoutParams(MATCH_PARENT, (120 * density).toInt()),
            )
          }
        host.addView(container, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        legacyActivity.setContentView(host)
        captureScreen(host, migratedRoots = listOf(container))
      } finally {
        controllerLegacy.pause().stop().destroy()
        shadowOf(Looper.getMainLooper()).idle()
      }

    val controllerMigrated = Robolectric.buildActivity(ComponentActivity::class.java)
    val migratedActivity = controllerMigrated.setup().get()
    val migrated =
      try {
        val host = FrameLayout(migratedActivity)
        val composeView =
          ComposeView(migratedActivity).apply {
            setContent {
              Box(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxWidth().height(120.dp)) { Label("Header") }
              }
            }
          }
        host.addView(composeView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        migratedActivity.setContentView(host)
        captureScreen(host, migratedRoots = listOf(composeView))
      } finally {
        controllerMigrated.pause().stop().destroy()
        shadowOf(Looper.getMainLooper()).idle()
      }

    val report = Diff.diff(legacy, migrated)
    val summary = ReportText.summary(report)
    assertWithMessage(summary).that(report.developerVerdict).isEqualTo(Verdict.MATCHED)
    assertWithMessage(summary).that(report.verdict(Category.COMPONENT)).isEqualTo(Verdict.MATCHED)
    val heightCheck = report.reportOnlyChecks.firstOrNull { it.dimension == Diff.ROOT_HEIGHT }
    assertWithMessage(summary).that(heightCheck).isNotNull()
    assertThat(heightCheck?.verdict).isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun lazyColumnVsNonScrollableLegacyView_isMatchedWithReportOnlyRootScroll() {
    val legacy =
      captureInConstrainedHeightHost(maxHeightDp = 300) { context ->
        rowsView(context, itemCount = 12, withScroll = false)
      }
    val migratedLazy =
      captureComposeInConstrainedHeightHost(maxHeightDp = 300) {
        LazyColumn(Modifier.fillMaxWidth()) {
          items(12) { i -> Box(Modifier.fillMaxWidth().height(40.dp)) { Label("Row ${i + 1}") } }
        }
      }

    val report = Diff.diff(legacy, migratedLazy)
    val summary = ReportText.summary(report)
    assertWithMessage(summary).that(report.developerVerdict).isEqualTo(Verdict.MATCHED)
    assertWithMessage(summary).that(report.verdict(Category.COMPONENT)).isEqualTo(Verdict.MATCHED)
    assertWithMessage(summary)
      .that(report.reportOnlyChecks.map { it.dimension })
      .contains(Diff.ROOT_SCROLL)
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
    gravity: Int = Gravity.BOTTOM,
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
      outer.addView(sheet, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, gravity))
      activity.setContentView(outer)
      return captureScreen(outer, migratedRoots = listOf(sheet))
    } finally {
      controller.pause().stop().destroy()
      shadowOf(Looper.getMainLooper()).idle()
    }
  }

  private fun captureComposeInConstrainedHeightHost(
    maxHeightDp: Int,
    gravity: Int = Gravity.BOTTOM,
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
      outer.addView(sheet, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, gravity))
      activity.setContentView(outer)
      return captureScreen(outer, migratedRoots = listOf(sheet))
    } finally {
      controller.pause().stop().destroy()
      shadowOf(Looper.getMainLooper()).idle()
    }
  }

  private fun rowsView(context: Context, itemCount: Int, withScroll: Boolean): View {
    val density = context.resources.displayMetrics.density
    val column =
      LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        for (i in 1..itemCount) {
          addView(
            labelView(context, "Row $i").apply {
              layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, (40 * density).toInt())
            }
          )
        }
      }
    if (!withScroll) return column
    return ScrollView(context).apply {
      layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
      addView(column, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }
  }

  @Composable
  private fun Rows(itemCount: Int, modifier: Modifier) {
    Column(modifier) {
      for (i in 1..itemCount) {
        Box(Modifier.fillMaxWidth().height(40.dp)) { Label("Row $i") }
      }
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
