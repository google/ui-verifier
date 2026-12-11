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
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.DisplayProfile
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProfileSetupAndHostTest {

  @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()
  @get:Rule val folder = TemporaryFolder()

  @Test
  fun onProfileSetup_runsAfterSeedAndBeforeLaunchIntent_forEachProfile() {
    val events = ArrayList<String>()
    val blackProfile = DisplayProfile("phone_compact_black", 360, 640, "xhdpi", night = true)
    val profiles =
      listOf(DisplayProfile.PHONE_COMPACT, DisplayProfile.PHONE_COMPACT_DARK, blackProfile)

    val seam =
      object : VerifierSeam() {
        override fun profiles(): List<DisplayProfile> = profiles

        override fun seed() {
          events += "seed"
        }

        override fun onProfileSetup(profile: DisplayProfile) {
          events += "setup:${profile.name}"
        }

        override fun launchIntent(context: Context): Intent {
          events += "launch"
          return Intent(context, ComponentActivity::class.java)
        }

        override fun onLaunched(activity: Activity) {
          val container =
            ConstrainedHeightHost.install(
              activity,
              maxHeightDp = 320,
              backgroundColor = AndroidColor.DKGRAY,
              containerId = CONTAINER_ID,
            )
          container.addView(
            TextView(activity).apply { text = "Sheet content" },
            FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
          )
        }

        override fun migrationTargets(activity: Activity): List<View?> =
          listOf(activity.findViewById(CONTAINER_ID))
      }

    val captures = VerifierCapture(composeRule).capture(seam, folder.newFolder())

    assertThat(captures.keys).containsExactlyElementsIn(profiles).inOrder()
    assertThat(captures.getValue(DisplayProfile.PHONE_COMPACT).screen.conditions.night).isFalse()
    assertThat(captures.getValue(DisplayProfile.PHONE_COMPACT_DARK).screen.conditions.night)
      .isTrue()
    assertThat(captures.getValue(blackProfile).screen.conditions.night).isTrue()
    // Every launch under each profile runs seed -> onProfileSetup(profile) -> launchIntent.
    assertThat(events.size % 3).isEqualTo(0)
    val seenProfiles = LinkedHashSet<String>()
    for (i in events.indices step 3) {
      assertThat(events[i]).isEqualTo("seed")
      assertThat(events[i + 1]).startsWith("setup:")
      assertThat(events[i + 2]).isEqualTo("launch")
      seenProfiles += events[i + 1].removePrefix("setup:")
    }
    assertThat(seenProfiles)
      .containsExactly("phone_compact", "phone_compact_dark", "phone_compact_black")
      .inOrder()

    // ConstrainedHeightHost wraps the short TextView rather than filling the full 640dp screen.
    val rootBounds =
      checkNotNull(
        captures.getValue(DisplayProfile.PHONE_COMPACT).screen.state.gate?.roots?.single()?.bounds
      )
    assertThat(rootBounds.height).isLessThan(320f * 2f)
    assertThat(rootBounds.bottom).isEqualTo(640f * 2f)
  }

  private companion object {
    const val CONTAINER_ID = 0x7f0a1234
  }
}
