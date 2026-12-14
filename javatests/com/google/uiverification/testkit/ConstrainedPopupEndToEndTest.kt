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

package com.google.uiverification.testkit

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.CaptureConditions
import com.google.uiverification.aspect.CaptureFiles
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.aspect.ProfileCaptures
import com.google.uiverification.aspect.TraceShard
import com.google.uiverification.diff.EquivalenceMatcher
import com.google.uiverification.diff.ReportText
import com.google.uiverification.diff.Verdict
import java.io.File
import kotlin.math.roundToInt
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/**
 * End-to-end verification of popup / dropdown collapse under [ConstrainedHeightHost]
 * (`Gravity.BOTTOM`, `y > 0` in window coordinates) using [ConstrainedHeightHost.POPUP_PROFILE]
 * (overview.md R1).
 *
 * Reproduces the real-world migration bug where a Compose dropdown computes `maxPopupHeight =
 * composeView.height - anchorTopInWindowPx` (mixing local host height with window coordinates):
 * 1. Under full-screen [DisplayProfile.PHONE_COMPACT] (`y = 0`), the bug is hidden (`MATCHED`).
 * 2. Under [ConstrainedHeightHost.POPUP_PROFILE] (`Gravity.BOTTOM`, `y > 0`), only popup-opening
 *    traces are selectively replayed, catching the collapsed `0.dp` popup as `UNMATCHED`.
 * 3. Fixing the height calculation to use `getWindowVisibleDisplayFrame` passes (`MATCHED`) on
 *    every profile.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ConstrainedPopupEndToEndTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
  @get:Rule val folder = TemporaryFolder()

  @After
  fun clearProperties() {
    System.clearProperty(VerifierCapture.AUTOTRACES_PROPERTY)
    System.clearProperty(VerifierCapture.BASELINE_DIRECTORY_PROPERTY)
  }

  @Test
  fun constrainedPopupProfile_catchesRootHeightCoordinateMixup_andMatchesVisibleDisplayFrameFix() {
    val capture = VerifierCapture(rule)
    val fullProfile = DisplayProfile.PHONE_COMPACT
    val popupProfile = ConstrainedHeightHost.POPUP_PROFILE
    val legacyDir = File(folder.root, "legacy")

    // 1. Explore legacy on PHONE_COMPACT and selectively replay popup traces on POPUP_PROFILE.
    System.setProperty(VerifierCapture.AUTOTRACES_PROPERTY, VerifierCapture.EXPLORE)
    capture.capture(ConstrainedPopupSeam(ConstrainedPopupFixtureActivity.LEGACY), legacyDir)

    val legacyCaps = CaptureFiles.read(legacyDir)
    val fullTraces = checkNotNull(legacyCaps[fullProfile]).traces
    val popupTraces = checkNotNull(legacyCaps[popupProfile]).traces
    // Selective popup replay: strictly fewer traces than full profile, and only traces that
    // opened a secondary window are replayed.
    assertThat(popupTraces).isNotEmpty()
    assertThat(popupTraces.size).isLessThan(fullTraces.size)
    val popupCoverage = File(File(legacyDir, popupProfile.name), "coverage.txt").readText()
    assertThat(popupCoverage).contains("popup-only replay of")
    for (trace in popupTraces) {
      var openedPopup = false
      for (step in trace.steps) {
        if ((step.settled?.state?.windows?.size ?: 0) > 1) {
          openedPopup = true
          break
        }
      }
      assertWithMessage("POPUP_PROFILE should replay only popup-opening traces: ${trace.name}")
        .that(openedPopup)
        .isTrue()
    }

    // 2. Buggy Compose Popup: mixes composeView.height with anchorTopInWindowPx.
    //    Full-screen PHONE_COMPACT hides the bug, while ConstrainedHeightHost.POPUP_PROFILE catches
    //    it decisively as UNMATCHED!
    System.clearProperty(VerifierCapture.AUTOTRACES_PROPERTY)
    System.setProperty(VerifierCapture.BASELINE_DIRECTORY_PROPERTY, legacyDir.path)

    val buggyDir = File(folder.root, "compose_buggy")
    capture.capture(ConstrainedPopupSeam(ConstrainedPopupFixtureActivity.COMPOSE_BUGGY), buggyDir)
    val buggyReport = EquivalenceMatcher.match(legacyDir, buggyDir)

    assertWithMessage("Full-screen y=0 host hides the coordinate-mixup bug")
      .that(checkNotNull(buggyReport.traces[fullProfile]).verdict)
      .isEqualTo(Verdict.MATCHED)
    assertWithMessage("ConstrainedHeightHost (Gravity.BOTTOM, y > 0) must catch collapsed popup")
      .that(checkNotNull(buggyReport.traces[popupProfile]).verdict)
      .isEqualTo(Verdict.UNMATCHED)
    assertThat(buggyReport.verdict).isEqualTo(Verdict.UNMATCHED)

    // 3. Fixed Compose Popup: computes available height from getWindowVisibleDisplayFrame ->
    //    MATCHED on both PHONE_COMPACT and ConstrainedHeightHost.POPUP_PROFILE!
    val fixedDir = File(folder.root, "compose_fixed")
    capture.capture(ConstrainedPopupSeam(ConstrainedPopupFixtureActivity.COMPOSE_FIXED), fixedDir)
    val fixedReport = EquivalenceMatcher.match(legacyDir, fixedDir)

    val fullSummary = ReportText.summary(checkNotNull(fixedReport.screens.reports[fullProfile]))
    val popupSummary = ReportText.summary(checkNotNull(fixedReport.screens.reports[popupProfile]))
    assertWithMessage("full:\n$fullSummary\npopup:\n$popupSummary")
      .that(fixedReport.verdict)
      .isEqualTo(Verdict.MATCHED)
    assertWithMessage("popup traces should match once getWindowVisibleDisplayFrame is used")
      .that(checkNotNull(fixedReport.traces[popupProfile]).verdict)
      .isEqualTo(Verdict.MATCHED)
  }

  @Test
  fun constrainedProfiles_captureFilesRoundTripMerge_andEquivalenceMatcherMixedFlags() {
    assertThat(ConstrainedHeightHost.isConstrainedProfile(ConstrainedHeightHost.PROFILE)).isTrue()
    assertThat(ConstrainedHeightHost.isConstrainedProfile(ConstrainedHeightHost.POPUP_PROFILE))
      .isTrue()
    assertThat(
        ConstrainedHeightHost.isConstrainedProfile(ConstrainedHeightHost.INTERACTIVE_PROFILE)
      )
      .isTrue()
    assertThat(ConstrainedHeightHost.isConstrainedProfile(DisplayProfile.PHONE_COMPACT)).isFalse()
    assertThat(ConstrainedHeightHost.INTERACTIVE_PROFILE.screenOnly).isFalse()
    assertThat(ConstrainedHeightHost.INTERACTIVE_PROFILE.popupTracesOnly).isFalse()

    // CaptureFiles round-trip and shard merge preserve popupTracesOnly when shards agree and drop
    // execution-tier flags when shards disagree.
    val popupProfile = ConstrainedHeightHost.POPUP_PROFILE
    val plainSameName = popupProfile.copy(popupTracesOnly = false)
    val screen =
      CaptureResult(
        density = 2f,
        conditions = CaptureConditions(360, 640, 1f, CaptureConditions.LayoutDirection.LTR, false),
        aspects = emptyList(),
      )
    val cap = ProfileCaptures(screen, emptyList())
    val dirA = File(folder.root, "popup_roundtrip")
    CaptureFiles.write(dirA, popupProfile, cap)
    val readA = CaptureFiles.read(dirA)
    assertThat(readA.keys.single()).isEqualTo(popupProfile)
    assertThat(readA.keys.single().popupTracesOnly).isTrue()

    val shard0 = File(folder.root, "shard0")
    val shard1 = File(folder.root, "shard1")
    CaptureFiles.write(shard0, popupProfile, cap, shard = TraceShard(0, 2))
    CaptureFiles.write(shard1, popupProfile, cap, shard = TraceShard(1, 2))
    val mergedDir = File(folder.root, "merged_same")
    CaptureFiles.merge(listOf(shard0, shard1), mergedDir)
    val mergedSame = CaptureFiles.read(mergedDir)
    assertThat(mergedSame.keys.single().popupTracesOnly).isTrue()

    // EquivalenceMatcher pairs popupTracesOnly=true and popupTracesOnly=false of the same display
    // under the canonical key (both flags false).
    val dirB = File(folder.root, "plain_same_name")
    CaptureFiles.write(dirB, plainSameName, cap)
    val mixedReport = EquivalenceMatcher.match(dirA, dirB)
    assertThat(mixedReport.screens.reports.keys.single()).isEqualTo(plainSameName)
  }

  private class ConstrainedPopupSeam(private val variant: String) : VerifierSeam() {
    override val autoTraces = true

    private var constrained = false

    override fun seed() {}

    override fun onProfileSetup(profile: DisplayProfile) {
      constrained = ConstrainedHeightHost.isConstrainedProfile(profile)
    }

    override fun launchIntent(context: Context): Intent =
      Intent(context, ConstrainedPopupFixtureActivity::class.java)
        .putExtra(ConstrainedPopupFixtureActivity.VARIANT, variant)
        .putExtra(ConstrainedPopupFixtureActivity.CONSTRAINED, constrained)

    override fun migrationTargets(activity: Activity): List<View> =
      listOf(activity.findViewById(ConstrainedPopupFixtureActivity.CONTAINER_ID))

    override fun profiles(): List<DisplayProfile> =
      listOf(DisplayProfile.PHONE_COMPACT, ConstrainedHeightHost.POPUP_PROFILE)
  }
}

/**
 * Fixture activity with a non-popup counter button and a unit dropdown trigger that opens a popup
 * window, hosted either full-screen or inside [ConstrainedHeightHost] (`Gravity.BOTTOM`, `y > 0`).
 */
class ConstrainedPopupFixtureActivity : ComponentActivity() {

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val constrained = intent.getBooleanExtra(CONSTRAINED, false)
    val host: ViewGroup =
      if (constrained) {
        ConstrainedHeightHost.install(
          this,
          maxHeightDp = 240,
          gravity = Gravity.BOTTOM,
          containerId = CONTAINER_ID,
        )
      } else {
        LinearLayout(this).apply {
          id = CONTAINER_ID
          orientation = LinearLayout.VERTICAL
          setContentView(this)
        }
      }

    when (intent.getStringExtra(VARIANT)) {
      LEGACY -> buildLegacy(host)
      COMPOSE_BUGGY -> buildCompose(host, useWindowVisibleFrame = false)
      COMPOSE_FIXED -> buildCompose(host, useWindowVisibleFrame = true)
      else -> error("Unknown variant: ${intent.getStringExtra(VARIANT)}")
    }
  }

  private fun buildLegacy(host: ViewGroup) {
    val density = resources.displayMetrics.density
    fun dp(v: Int): Int = (v * density).roundToInt()

    var count = 0
    val content =
      LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(16))
      }
    val counter =
      labelView("Count: 0").apply {
        setOnClickListener {
          count++
          text = "Count: $count"
        }
      }
    val close = labelView("Close").apply { setOnClickListener { finish() } }
    val trigger = labelView("Unit: Meters")
    lateinit var details: TextView
    details =
      labelView("Details").apply {
        setOnClickListener {
          content.removeAllViews()
          content.addView(labelView("Detail View"), LinearLayout.LayoutParams(MATCH_PARENT, dp(48)))
          val done = labelView("Done").apply { setOnClickListener { finish() } }
          content.addView(done, LinearLayout.LayoutParams(MATCH_PARENT, dp(48)))
        }
      }
    trigger.setOnClickListener { anchor ->
      val popupContent =
        LinearLayout(this).apply {
          orientation = LinearLayout.VERTICAL
          setBackgroundColor(AndroidColor.WHITE)
        }
      val popup =
        PopupWindow(popupContent, dp(160), dp(96), true).apply {
          setBackgroundDrawable(ColorDrawable(AndroidColor.WHITE))
        }
      for (option in listOf("Feet", "Miles")) {
        val item =
          labelView(option).apply {
            setOnClickListener {
              trigger.text = "Unit: $option"
              popup.dismiss()
            }
          }
        popupContent.addView(item, LinearLayout.LayoutParams(dp(160), dp(48)))
      }
      popup.showAsDropDown(anchor)
    }
    content.addView(trigger, LinearLayout.LayoutParams(MATCH_PARENT, dp(48)))
    content.addView(counter, LinearLayout.LayoutParams(MATCH_PARENT, dp(48)))
    content.addView(details, LinearLayout.LayoutParams(MATCH_PARENT, dp(48)))
    content.addView(close, LinearLayout.LayoutParams(MATCH_PARENT, dp(48)))
    host.addView(content, ViewGroup.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
  }

  private fun labelView(text: String): TextView =
    TextView(this).apply {
      this.text = text
      gravity = Gravity.CENTER_VERTICAL or Gravity.START
      includeFontPadding = false
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
      setTextColor(AndroidColor.BLACK)
    }

  private fun buildCompose(host: ViewGroup, useWindowVisibleFrame: Boolean) {
    val composeView =
      ComposeView(this).apply {
        setContent {
          val view = LocalView.current
          val density = LocalDensity.current
          var count by remember { mutableIntStateOf(0) }
          var showDetails by remember { mutableStateOf(false) }
          var selected by remember { mutableStateOf("Meters") }
          var expanded by remember { mutableStateOf(false) }
          var anchorTopInWindowPx by remember { mutableIntStateOf(0) }
          var anchorHeightPx by remember { mutableIntStateOf(0) }

          Column(Modifier.fillMaxWidth().padding(16.dp)) {
            if (showDetails) {
              Box(Modifier.fillMaxWidth().height(48.dp), contentAlignment = Alignment.CenterStart) {
                BasicText("Detail View", style = TextStyle(color = Color.Black, fontSize = 16.sp))
              }
              Box(
                Modifier.fillMaxWidth().height(48.dp).clickable { finish() },
                contentAlignment = Alignment.CenterStart,
              ) {
                BasicText("Done", style = TextStyle(color = Color.Black, fontSize = 16.sp))
              }
            } else {
              Box(
                Modifier.fillMaxWidth()
                  .height(48.dp)
                  .onGloballyPositioned { coords ->
                    anchorTopInWindowPx = coords.positionInWindow().y.roundToInt()
                    anchorHeightPx = coords.size.height
                  }
                  .clickable { expanded = true },
                contentAlignment = Alignment.CenterStart,
              ) {
                BasicText(
                  "Unit: $selected",
                  style = TextStyle(color = Color.Black, fontSize = 16.sp),
                )
                if (expanded) {
                  val maxPopupHeightPx =
                    if (useWindowVisibleFrame) {
                      val frame = Rect()
                      view.getWindowVisibleDisplayFrame(frame)
                      (frame.bottom - (anchorTopInWindowPx + anchorHeightPx)).coerceAtLeast(0)
                    } else {
                      // Bug: mixes local ComposeView height with window-relative anchorTopPx!
                      (view.height - anchorTopInWindowPx).coerceAtLeast(0)
                    }
                  val maxPopupHeightDp = with(density) { maxPopupHeightPx.toDp() }
                  Popup(
                    alignment = Alignment.TopStart,
                    offset = IntOffset(0, anchorHeightPx),
                    onDismissRequest = { expanded = false },
                    properties = PopupProperties(focusable = true),
                  ) {
                    Column(
                      Modifier.width(160.dp)
                        .heightIn(max = maxPopupHeightDp)
                        .background(Color.White)
                    ) {
                      for (option in listOf("Feet", "Miles")) {
                        Box(
                          Modifier.width(160.dp).height(48.dp).clickable {
                            selected = option
                            expanded = false
                          },
                          contentAlignment = Alignment.CenterStart,
                        ) {
                          BasicText(
                            option,
                            style = TextStyle(color = Color.Black, fontSize = 16.sp),
                          )
                        }
                      }
                    }
                  }
                }
              }
              Box(
                Modifier.fillMaxWidth().height(48.dp).clickable { count++ },
                contentAlignment = Alignment.CenterStart,
              ) {
                BasicText("Count: $count", style = TextStyle(color = Color.Black, fontSize = 16.sp))
              }
              Box(
                Modifier.fillMaxWidth().height(48.dp).clickable { showDetails = true },
                contentAlignment = Alignment.CenterStart,
              ) {
                BasicText("Details", style = TextStyle(color = Color.Black, fontSize = 16.sp))
              }
              Box(
                Modifier.fillMaxWidth().height(48.dp).clickable { finish() },
                contentAlignment = Alignment.CenterStart,
              ) {
                BasicText("Close", style = TextStyle(color = Color.Black, fontSize = 16.sp))
              }
            }
          }
        }
      }
    host.addView(composeView, ViewGroup.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
  }

  companion object {
    const val VARIANT = "variant"
    const val CONSTRAINED = "constrained"
    const val LEGACY = "legacy"
    const val COMPOSE_BUGGY = "compose_buggy"
    const val COMPOSE_FIXED = "compose_fixed"
    val CONTAINER_ID: Int = View.generateViewId()
  }
}
