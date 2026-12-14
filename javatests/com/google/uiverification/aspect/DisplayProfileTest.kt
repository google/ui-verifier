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

package com.google.uiverification.aspect

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class DisplayProfileTest {

  @Test
  fun standardProfiles_haveTheirQualifiers() {
    assertThat(DisplayProfile.PHONE_COMPACT.qualifiers)
      .isEqualTo(DisplayProfile.PHONE_COMPACT_QUALIFIERS)
    assertThat(DisplayProfile.PHONE_COMPACT_DARK.qualifiers)
      .isEqualTo(DisplayProfile.PHONE_COMPACT_DARK_QUALIFIERS)
    assertThat(DisplayProfile.PHONE_TALL.qualifiers).isEqualTo(DisplayProfile.PHONE_TALL_QUALIFIERS)
    assertThat(DisplayProfile.TABLET.qualifiers).isEqualTo(DisplayProfile.TABLET_QUALIFIERS)
    assertThat(DisplayProfile.STANDARD.map { it.name })
      .containsExactly("phone_compact", "phone_tall", "tablet")
      .inOrder()
    assertThat(DisplayProfile.STANDARD.map { it.screenOnly })
      .containsExactly(false, false, false)
      .inOrder()
    assertThat(DisplayProfile.STANDARD_WITH_DARK.map { it.name })
      .containsExactly("phone_compact", "phone_compact_dark", "phone_tall", "tablet")
      .inOrder()
    assertThat(DisplayProfile.STANDARD_WITH_DARK.map { it.screenOnly })
      .containsExactly(false, false, false, false)
      .inOrder()
    assertThat(DisplayProfile.TWO_TIER.map { it.name })
      .containsExactly(
        "phone_compact",
        "phone_compact_dark",
        "phone_large_font",
        "phone_tall",
        "tablet",
      )
      .inOrder()
    assertThat(DisplayProfile.TWO_TIER.map { it.screenOnly })
      .containsExactly(false, true, true, true, true)
      .inOrder()
  }

  @Test
  fun phoneLargeFont_matchesDoubleFontScaleOnly() {
    val large = DisplayProfile.PHONE_LARGE_FONT

    assertThat(large.screenOnly).isFalse()
    assertThat(large.fontScale).isEqualTo(2.0f)
    assertThat(large.density).isEqualTo(2f)
    assertThat(large.matches(capture(2f, 360, 640, fontScale = 2.0f))).isTrue()
    assertThat(large.matches(capture(2f, 360, 640, fontScale = 1.0f))).isFalse()
  }

  @Test
  fun screenOnly_doesNotAffectMatches() {
    val darkScreenOnly = DisplayProfile.PHONE_COMPACT_DARK.copy(screenOnly = true)

    assertThat(darkScreenOnly.screenOnly).isTrue()
    assertThat(darkScreenOnly.matches(capture(2f, 360, 640, night = true))).isTrue()
    assertThat(darkScreenOnly.matches(capture(2f, 360, 640, night = false))).isFalse()
  }

  @Test
  fun phoneCompactDark_matchesNightCapturesOnly() {
    val dark = DisplayProfile.PHONE_COMPACT_DARK

    assertThat(dark.night).isTrue()
    assertThat(dark.matches(capture(2f, 360, 640, night = false))).isFalse()
    assertThat(dark.matches(capture(2f, 360, 640, night = true))).isTrue()
  }

  @Test
  fun density_followsTheQualifier() {
    assertThat(DisplayProfile.PHONE_COMPACT.density).isEqualTo(2f)
    assertThat(DisplayProfile.TABLET.density).isEqualTo(1f)
    assertThat(DisplayProfile("p", 411, 891, "xxhdpi").density).isEqualTo(3f)
  }

  @Test
  fun matches_aCaptureOnItsDisplayOnly() {
    val profile = DisplayProfile.PHONE_COMPACT

    assertThat(profile.matches(capture(2f, 360, 640))).isTrue()
    assertThat(profile.matches(capture(3f, 360, 640))).isFalse()
    assertThat(profile.matches(capture(2f, 411, 640))).isFalse()
    assertThat(profile.matches(capture(2f, 360, 960))).isFalse()
  }

  /**
   * The standard profiles name the default settings: a capture under other settings is not on them.
   */
  @Test
  fun matches_aCaptureUnderTheSettingsOfTheProfileOnly() {
    val profile = DisplayProfile.PHONE_COMPACT

    assertThat(profile.matches(capture(2f, 360, 640, fontScale = 1.3f))).isFalse()
    assertThat(profile.matches(capture(2f, 360, 640, rtl = true))).isFalse()
    assertThat(profile.matches(capture(2f, 360, 640, night = true))).isFalse()
  }

  /** A profile that names other settings is passed only by captures under them. */
  @Test
  fun matches_aCaptureUnderTheSettingsAProfileNames() {
    val large = DisplayProfile("large_font", 360, 640, "xhdpi", fontScale = 1.3f)
    val rtl =
      DisplayProfile(
        "rtl_night",
        360,
        640,
        "xhdpi",
        layoutDirection = CaptureConditions.LayoutDirection.RTL,
        night = true,
      )

    assertThat(large.matches(capture(2f, 360, 640))).isFalse()
    assertThat(large.matches(capture(2f, 360, 640, fontScale = 1.3f))).isTrue()
    assertThat(large.qualifiers).isEqualTo("w360dp-h640dp-xhdpi")
    assertThat(large.description).isEqualTo("w360dp-h640dp-xhdpi at font scale 1.3")
    assertThat(rtl.matches(capture(2f, 360, 640, rtl = true))).isFalse()
    assertThat(rtl.matches(capture(2f, 360, 640, rtl = true, night = true))).isTrue()
    assertThat(rtl.qualifiers).isEqualTo("ldrtl-w360dp-h640dp-night-xhdpi")
  }

  @Test
  fun describe_namesDayAndNight() {
    assertThat(DisplayProfile.describe(capture(2f, 360, 640)))
      .isEqualTo("w360dp-h640dp at density 2.0, LTR, day, at font scale 1.0")
    assertThat(DisplayProfile.describe(capture(2f, 360, 640, rtl = true, night = true)))
      .isEqualTo("w360dp-h640dp at density 2.0, RTL, night, at font scale 1.0")
  }

  @Test
  fun invalidProfiles_areRejected() {
    assertThrows(IllegalArgumentException::class.java) {
      DisplayProfile("Phone", 360, 640, "xhdpi")
    }
    assertThrows(IllegalArgumentException::class.java) { DisplayProfile("p", 0, 640, "xhdpi") }
    assertThrows(IllegalArgumentException::class.java) { DisplayProfile("p", 360, 640, "ldpi") }
    assertThrows(IllegalArgumentException::class.java) {
      DisplayProfile("p", 360, 640, "xhdpi", fontScale = 0f)
    }
    assertThrows(IllegalArgumentException::class.java) {
      DisplayProfile("p", 360, 640, "xhdpi", screenOnly = true, popupTracesOnly = true)
    }
  }

  private fun capture(
    density: Float,
    widthDp: Int,
    heightDp: Int,
    fontScale: Float = 1f,
    rtl: Boolean = false,
    night: Boolean = false,
  ) =
    CaptureResult(
      density,
      CaptureConditions(
        screenWidthDp = widthDp,
        screenHeightDp = heightDp,
        fontScale = fontScale,
        layoutDirection =
          if (rtl) CaptureConditions.LayoutDirection.RTL else CaptureConditions.LayoutDirection.LTR,
        night = night,
      ),
      emptyList(),
    )
}
