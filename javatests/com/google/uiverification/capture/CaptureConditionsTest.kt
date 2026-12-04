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

import android.graphics.Color
import android.os.LocaleList
import android.util.TypedValue
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.CaptureConditions
import com.google.uiverification.aspect.CaptureJson
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.capture.view.ViewCapture
import com.google.uiverification.diff.Check
import com.google.uiverification.diff.Diff
import com.google.uiverification.diff.ReportText
import com.google.uiverification.diff.Verdict
import com.google.uiverification.testing.TestCaptureConditions.CONDITIONS
import com.google.uiverification.testing.TestMainLooper
import java.util.Locale
import java.util.TimeZone
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Checks that a capture records the conditions it was taken under ([CaptureConditions]), that they
 * survive the JSON dump, and that the diff compares nothing between two captures of the same scene
 * taken under different conditions: the report names the condition and says nothing was compared.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CaptureConditionsTest {

  private lateinit var activity: ComponentActivity
  private val defaultZone = TimeZone.getDefault()
  private val defaultLocale = Locale.getDefault()

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
  }

  @After
  fun restoreDefaults() {
    TimeZone.setDefault(defaultZone)
    Locale.setDefault(defaultLocale)
  }

  @Test
  fun conditionsAreReadFromTheConfiguration() {
    val capture = captureScene()

    assertThat(capture.density).isEqualTo(2f)
    assertThat(capture.conditions)
      .isEqualTo(CONDITIONS.copy(timeZone = capture.conditions.timeZone, locales = "en-US"))
    // ICU's zone is added when it is not the default zone, which this test does not set.
    assertThat(capture.conditions.timeZone).startsWith(TimeZone.getDefault().id)
    assertThat(CaptureJson.read(CaptureJson.write(capture)).conditions)
      .isEqualTo(capture.conditions)
  }

  @Test
  fun sameConditions_areComparedAsUsual() {
    val first = captureScene()
    activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    val second = captureScene()

    val report = Diff.diff(first, second)

    assertWithMessage(ReportText.summary(report)).that(report.verdict).isEqualTo(Verdict.MATCHED)
    assertThat(report.findings).isNotEmpty()
  }

  @Test
  fun differentFontScale_comparesNothing() {
    val first = captureScene()

    RuntimeEnvironment.setFontScale(1.3f)
    val second = captureSceneInANewActivity()

    assertThat(second.conditions.fontScale).isEqualTo(1.3f)
    assertNothingCompared(first, second, Check(Diff.FONT_SCALE, Verdict.UNVERIFIED, "1.0", "1.3"))
  }

  @Test
  fun differentLayoutDirection_comparesNothing() {
    val first = captureScene()

    RuntimeEnvironment.setQualifiers("+ldrtl")
    val second = captureSceneInANewActivity()

    assertThat(second.conditions.layoutDirection).isEqualTo(CaptureConditions.LayoutDirection.RTL)
    assertNothingCompared(
      first,
      second,
      Check(Diff.LAYOUT_DIRECTION, Verdict.UNVERIFIED, "LTR", "RTL"),
    )
  }

  @Test
  fun differentNightMode_comparesNothing() {
    val first = captureScene()

    RuntimeEnvironment.setQualifiers("+night")
    val second = captureSceneInANewActivity()

    assertThat(second.conditions.night).isTrue()
    assertNothingCompared(
      first,
      second,
      Check(Diff.NIGHT_MODE, Verdict.UNVERIFIED, "false", "true"),
    )
  }

  @Test
  fun differentScreenWidth_comparesNothing() {
    val first = captureScene()

    RuntimeEnvironment.setQualifiers("w411dp-h800dp-xhdpi")
    val second = captureSceneInANewActivity()

    assertThat(second.conditions.screenWidthDp).isEqualTo(411)
    assertNothingCompared(first, second, Check(Diff.SCREEN_WIDTH, Verdict.UNVERIFIED, "400", "411"))
  }

  @Test
  fun differentTimeZone_comparesNothing() {
    TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    val first = captureScene()

    TimeZone.setDefault(TimeZone.getTimeZone("Asia/Seoul"))
    val second = captureSceneInANewActivity()

    assertThat(first.conditions.timeZone).startsWith("UTC")
    assertThat(second.conditions.timeZone).startsWith("Asia/Seoul")
    assertNothingCompared(
      first,
      second,
      Check(
        Diff.TIME_ZONE,
        Verdict.UNVERIFIED,
        first.conditions.timeZone,
        second.conditions.timeZone,
      ),
    )
  }

  @Test
  fun differentLocale_comparesNothing() {
    val first = captureScene()

    RuntimeEnvironment.setQualifiers("+b+de+DE")
    // Some Robolectric versions set the default locale from the qualifiers, others do not.
    LocaleList.setDefault(LocaleList(Locale.GERMANY))
    val second = captureSceneInANewActivity()

    assertThat(second.conditions.locales).isEqualTo("de-DE")
    assertNothingCompared(first, second, Check(Diff.LOCALES, Verdict.UNVERIFIED, "en-US", "de-DE"))
  }

  @Test
  fun defaultLocaleOtherThanTheConfiguration_isRecorded() {
    Locale.setDefault(Locale.JAPAN)

    assertThat(captureScene().conditions.locales).isEqualTo("en-US, default ja-JP")
  }

  @Test
  fun differentWindowPlacement_comparesNothing() {
    val property = ViewCapture.REQUESTED_WINDOW_SIZE_PROPERTY
    val previous = System.getProperty(property)
    System.clearProperty(property)
    try {
      val first = captureScene()
      System.setProperty(property, "true")
      val second = captureSceneInANewActivity()

      assertThat(first.conditions.windowsAtRequestedSize).isFalse()
      assertThat(second.conditions.windowsAtRequestedSize).isTrue()
      assertNothingCompared(
        first,
        second,
        Check(Diff.WINDOW_PLACEMENT, Verdict.UNVERIFIED, "false", "true"),
      )
    } finally {
      if (previous == null) System.clearProperty(property)
      else System.setProperty(property, previous)
    }
  }

  /**
   * The diff of [first] and [second] has [check] among its screen checks, no other unverified
   * condition, and no findings, and its summary says that nothing was compared.
   */
  private fun assertNothingCompared(first: CaptureResult, second: CaptureResult, check: Check) {
    val report = Diff.diff(first, second)
    val summary = ReportText.summary(report)

    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.UNVERIFIED)
    assertWithMessage(summary).that(report.findings).isEmpty()
    assertWithMessage(summary).that(report.probedFindings).isEmpty()
    assertWithMessage(summary).that(report.screenChecks).contains(check)
    assertWithMessage(summary)
      .that(report.screenChecks.filter { it.verdict != Verdict.MATCHED })
      .containsExactly(check)
    assertWithMessage(summary)
      .that(summary)
      .contains(
        "UNVERIFIED screen: ${check.dimension} ${check.legacy} -> ${check.migrated} " +
          "(the captures were not taken under the same conditions; nothing was compared)"
      )
  }

  private fun captureSceneInANewActivity(): CaptureResult {
    activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    return captureScene()
  }

  /** Shows one text and captures it, probed, so that the diff can match the two screens. */
  private fun captureScene(): CaptureResult {
    val root = FrameLayout(activity).apply { setBackgroundColor(Color.WHITE) }
    root.addView(
      TextView(activity).apply {
        text = "Settings"
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        setTextColor(Color.RED)
      }
    )
    activity.setContentView(root)
    return TextProbe.capture(root) { ScreenSettle.settle(root, TestMainLooper::idle) }
  }
}
