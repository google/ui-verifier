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
import android.graphics.Color
import android.os.Bundle
import android.os.LocaleList
import android.text.format.DateUtils
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import java.util.Locale
import java.util.TimeZone
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/**
 * Checks that the capture sets the time zone and the locale of the seam before every scenario,
 * whatever the host's are and whatever an earlier scenario changed, and records them.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TimeZoneAndLocaleCaptureTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
  @get:Rule val folder = TemporaryFolder()

  private val hostZone = TimeZone.getDefault()
  private val hostLocale = Locale.getDefault()
  private val hostLocaleList = LocaleList.getDefault()

  @After
  fun restoreZoneAndLocale() {
    TimeZone.setDefault(hostZone)
    LocaleList.setDefault(hostLocaleList)
    Locale.setDefault(hostLocale)
  }

  @Test
  fun byDefaultTheDateIsShownInUtcAndInEnglish() {
    TimeZone.setDefault(TimeZone.getTimeZone("Asia/Seoul"))

    val screen = capture(DateSeam()).screen

    assertThat(texts(screen)).contains("January 1, 1970 at 12:00 AM")
    assertThat(screen.conditions.timeZone).startsWith("UTC")
    assertThat(screen.conditions.locales).isEqualTo("en-US")
  }

  @Test
  fun theSeamChoosesTheTimeZoneAndTheLocale() {
    val seam = DateSeam(zone = TimeZone.getTimeZone("Asia/Seoul"), locale = Locale.GERMANY)

    val screen = capture(seam).screen

    assertThat(texts(screen)).contains("1. Januar 1970 um 09:00")
    assertThat(screen.conditions.timeZone).startsWith("Asia/Seoul")
    assertThat(screen.conditions.locales).isEqualTo("de-DE")
  }

  @Test
  fun aZoneAndLocaleThatAScenarioChangedAreSetAgainForTheNext() {
    val profile = capture(DateSeam())

    val traces = profile.traces
    assertThat(traces.map { it.name }).containsExactly("travel", "look").inOrder()
    val settled =
      checkNotNull(traces[0].steps.single().settled) { "The step has no settled screen" }
    assertThat(texts(settled)).contains("1 janvier 1970 à 9:00 AM")
    assertThat(texts(traces[1].initial)).contains("January 1, 1970 at 12:00 AM")
    assertThat(texts(profile.screen)).contains("January 1, 1970 at 12:00 AM")
  }

  @Test
  fun theHostZoneIsRestoredAfterTheCapture() {
    TimeZone.setDefault(TimeZone.getTimeZone("Asia/Seoul"))

    val unused = capture(DateSeam())

    assertThat(TimeZone.getDefault().id).isEqualTo("Asia/Seoul")
  }

  private fun capture(seam: DateSeam) =
    VerifierCapture(rule).capture(seam, folder.newFolder()).getValue(DisplayProfile.PHONE_COMPACT)

  /** The texts of [capture], with the no-break spaces that ICU puts in dates as plain spaces. */
  private fun texts(capture: CaptureResult): List<String> =
    capture.aspectsOf<TextAspect>().map { it.text.replace('\u202F', ' ').replace('\u00A0', ' ') }
}

/**
 * A screen that shows the start of 1970 as the framework formats it in the default time zone and
 * locale; `Travel` moves the app to Tokyo's zone and to French as the default locale (the resources
 * stay English), and shows the date again.
 */
class DateActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val date = TextView(this).apply { text = formatEpoch() }
    val travel =
      Button(this).apply {
        text = "Travel"
        isAllCaps = false
        setOnClickListener {
          TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"))
          Locale.setDefault(Locale.FRANCE)
          date.text = formatEpoch()
        }
      }
    val look =
      Button(this).apply {
        text = "Look"
        isAllCaps = false
      }
    setContentView(
      LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(Color.WHITE)
        addView(date)
        addView(travel)
        addView(look)
      }
    )
  }

  private fun formatEpoch(): String =
    DateUtils.formatDateTime(
      this,
      0L,
      DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_YEAR,
    )
}

/** Opens [DateActivity] under [zone] and [locale]. */
class DateSeam(
  private val zone: TimeZone = TimeZone.getTimeZone("UTC"),
  private val locale: Locale = Locale.US,
) : VerifierSeam() {
  override fun seed() {}

  override fun launchIntent(context: Context): Intent = Intent(context, DateActivity::class.java)

  override fun migrationTargets(activity: Activity): List<View> =
    listOf(activity.findViewById(android.R.id.content))

  override fun timeZone(): TimeZone = zone

  override fun locale(): Locale = locale

  override fun profiles(): List<DisplayProfile> = listOf(DisplayProfile.PHONE_COMPACT)

  override fun traces(): List<UiTrace> =
    listOf(
      UiTrace("travel", listOf(UiAction.Click(UiTarget(text = "Travel")))),
      UiTrace("look", listOf(UiAction.Click(UiTarget(text = "Look")))),
    )
}
