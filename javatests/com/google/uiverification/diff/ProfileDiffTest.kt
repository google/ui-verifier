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

package com.google.uiverification.diff

import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.Argb
import com.google.uiverification.aspect.CaptureConditions
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.ProbedState
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.ScreenState
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TextStyle
import com.google.uiverification.diff.Verdict.MATCHED
import com.google.uiverification.diff.Verdict.UNMATCHED
import com.google.uiverification.diff.Verdict.UNVERIFIED
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class ProfileDiffTest {

  private val compact = DisplayProfile.PHONE_COMPACT
  private val tall = DisplayProfile.PHONE_TALL
  private val tablet = DisplayProfile.TABLET

  @Test
  fun sameScreensOnEveryProfile_match() {
    val legacy = everyProfile("Title")
    val migrated = everyProfile("Title")

    val report = ProfileDiff.diff(legacy, migrated)

    assertThat(report.verdict).isEqualTo(MATCHED)
    assertThat(report.reports.keys).containsExactly(compact, tall, tablet).inOrder()
    assertThat(report.checks.map { it.verdict }).containsExactly(MATCHED, MATCHED, MATCHED)
  }

  @Test
  fun differenceOnOneProfile_isUnmatched_onThatProfileOnly() {
    val migrated = everyProfile("Title").toMutableMap()
    migrated[tablet] = capture(tablet, "Other")

    val report = ProfileDiff.diff(everyProfile("Title"), migrated)

    assertThat(report.verdict).isEqualTo(UNMATCHED)
    assertThat(report.reports.getValue(compact).verdict).isEqualTo(MATCHED)
    assertThat(report.reports.getValue(tablet).verdict).isEqualTo(UNMATCHED)
  }

  @Test
  fun profileOnOneScreenOnly_isUnverified_andNamed() {
    val migrated = everyProfile("Title") - tall

    val report = ProfileDiff.diff(everyProfile("Title"), migrated)

    assertThat(report.verdict).isEqualTo(UNVERIFIED)
    assertThat(report.reports.keys).containsExactly(compact, tablet)
    assertThat(report.checks)
      .contains(
        Check(
          "${ProfileDiff.PROFILE} phone_tall",
          UNVERIFIED,
          "captured on ${tall.qualifiers}",
          "not captured",
        )
      )
    assertThat(ReportText.summary(report))
      .contains(
        "UNVERIFIED display profile phone_tall: captured on w360dp-h960dp-xhdpi -> not captured " +
          "(the profile was not captured on both screens on its display; it was not compared)"
      )
  }

  /** A capture labeled with one profile but taken on another display is not compared. */
  @Test
  fun captureOnAnotherDisplay_isUnverified_andNotCompared() {
    val migrated = everyProfile("Title").toMutableMap()
    migrated[tablet] = capture(compact, "Title")

    val report = ProfileDiff.diff(everyProfile("Title"), migrated)

    assertThat(report.verdict).isEqualTo(UNVERIFIED)
    assertThat(report.reports.keys).containsExactly(compact, tall)
    assertThat(report.checks.last())
      .isEqualTo(
        Check(
          "${ProfileDiff.PROFILE} tablet",
          UNVERIFIED,
          "captured on w800dp-h1280dp-mdpi",
          "captured on w360dp-h640dp at density 2.0, LTR, day, at font scale 1.0, " +
            "not on w800dp-h1280dp-mdpi",
        )
      )
  }

  /** Captures at another font scale on both sides are not on the profile, which names 1. */
  @Test
  fun capturesUnderOtherSettingsThanTheProfile_areNotCompared() {
    val large = mapOf(compact to capture(compact, "A", fontScale = 1.3f))

    val report = ProfileDiff.diff(large, large)

    assertThat(report.verdict).isEqualTo(UNVERIFIED)
    assertThat(report.reports).isEmpty()
    assertThat(report.checks.single().legacy)
      .isEqualTo(
        "captured on w360dp-h640dp at density 2.0, LTR, day, at font scale 1.3, " +
          "not on w360dp-h640dp-xhdpi"
      )
  }

  @Test
  fun noProfile_isUnverified() {
    assertThat(ProfileDiff.diff(emptyMap(), emptyMap()).verdict).isEqualTo(UNVERIFIED)
  }

  @Test
  fun twoProfilesWithOneName_areRejected() {
    val other = DisplayProfile("phone_compact", 411, 891, "xxhdpi")

    assertThrows(IllegalArgumentException::class.java) {
      ProfileDiff.diff(mapOf(compact to capture(compact, "A")), mapOf(other to capture(other, "A")))
    }
  }

  private fun everyProfile(text: String): Map<DisplayProfile, CaptureResult> {
    val result = LinkedHashMap<DisplayProfile, CaptureResult>()
    for (profile in DisplayProfile.STANDARD) result[profile] = capture(profile, text)
    return result
  }

  /** A capture on [profile]'s display of one text, with a probed state without fields. */
  private fun capture(profile: DisplayProfile, text: String, fontScale: Float = 1f): CaptureResult {
    val d = profile.density
    val aspect =
      TextAspect(
        NodeId("0/0"),
        PxRect(0f, 0f, 100f * d, 20f * d),
        "test",
        text,
        lineCount = 1,
        firstBaseline = 16f * d,
        lastBaseline = 16f * d,
        TextStyle(
          color = Argb(0xFF000000.toInt()),
          fontSize = 14f * d,
          fontWeight = 400,
          italic = false,
        ),
      )
    return CaptureResult(
      d,
      CaptureConditions(
        screenWidthDp = profile.screenWidthDp,
        screenHeightDp = profile.screenHeightDp,
        fontScale = fontScale,
        layoutDirection = CaptureConditions.LayoutDirection.LTR,
        night = false,
      ),
      ScreenState(listOf(aspect)),
      ProbedState(ScreenState(listOf(aspect)), emptyList(), unverified = null, restored = true),
    )
  }
}
