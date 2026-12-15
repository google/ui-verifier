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
import android.content.res.Configuration
import android.graphics.Color as AndroidColor
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button as ComposeButton
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.CaptureFiles
import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.aspect.TraceShard
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.capture.CaptureExtras
import com.google.uiverification.diff.EquivalenceMatcher
import com.google.uiverification.diff.ProfileDiff
import com.google.uiverification.diff.Verdict
import java.io.File
import org.junit.Assert.assertThrows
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

  @Test
  fun twoTierProfiles_runTracesOnlyOnTier1_andCatchDarkRegressionOnTier2() {
    val legacyLaunches = LinkedHashMap<String, Int>()
    val legacySeam = counterSeam(useCompose = false, brokenDark = false, launches = legacyLaunches)
    val migratedOkSeam = counterSeam(useCompose = true, brokenDark = false)
    val migratedBrokenDarkSeam = counterSeam(useCompose = true, brokenDark = true)

    val capture = VerifierCapture(composeRule)
    val legacyDir = folder.newFolder("legacy")
    val migratedOkDir = folder.newFolder("migrated_ok")
    val migratedBrokenDarkDir = folder.newFolder("migrated_broken_dark")

    val legacyCaptures = capture.capture(legacySeam, legacyDir)
    val migratedOkCaptures = capture.capture(migratedOkSeam, migratedOkDir)
    val migratedBrokenDarkCaptures = capture.capture(migratedBrokenDarkSeam, migratedBrokenDarkDir)

    VerifierCapture.checkOpened(legacyCaptures)
    VerifierCapture.checkOpened(migratedOkCaptures)
    VerifierCapture.checkOpened(migratedBrokenDarkCaptures)

    // Each TraceRunner.run opens 2 scenarios (initial probe + run).
    // Tier 1 (phone_compact) runs initial screen + 1 multi-step trace = 4 launches.
    // Tier 2 (screenOnly = true) runs initial screen ONLY = 2 launches each, traces empty.
    assertThat(legacyCaptures.keys).containsExactlyElementsIn(DisplayProfile.TWO_TIER).inOrder()
    assertThat(legacyCaptures.getValue(DisplayProfile.PHONE_COMPACT).traces).hasSize(1)
    assertThat(legacyLaunches["phone_compact"]).isEqualTo(4)
    for (profile in DisplayProfile.TWO_TIER.drop(1)) {
      assertThat(legacyCaptures.getValue(profile).traces).isEmpty()
      assertThat(legacyLaunches[profile.name]).isEqualTo(2)
    }

    // Matching migration passes across all 5 profiles with no vacuous UNVERIFIED on Tier 2.
    val okReport = EquivalenceMatcher.match(legacyDir, migratedOkDir)
    assertThat(okReport.overall).isEqualTo(Verdict.MATCHED)
    assertThat(okReport.traces.keys).containsExactly(DisplayProfile.PHONE_COMPACT)
    assertThat(okReport.screens.reports.keys)
      .containsExactlyElementsIn(DisplayProfile.TWO_TIER)
      .inOrder()

    // Dark-theme-only regression is caught on Tier 2 phone_compact_dark while phone_compact
    // matches.
    val darkProfile = DisplayProfile.PHONE_COMPACT_DARK.copy(screenOnly = true)
    val brokenScreenDiff =
      ProfileDiff.diff(
        legacyCaptures.mapValues { it.value.screen },
        migratedBrokenDarkCaptures.mapValues { it.value.screen },
      )
    assertThat(brokenScreenDiff.reports.getValue(DisplayProfile.PHONE_COMPACT).developerVerdict)
      .isEqualTo(Verdict.MATCHED)
    assertThat(brokenScreenDiff.reports.getValue(darkProfile).developerVerdict)
      .isEqualTo(Verdict.UNMATCHED)

    val brokenReport = EquivalenceMatcher.match(legacyDir, migratedBrokenDarkDir)
    assertThat(brokenReport.overall).isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun checkSuggested_skipsScreenOnlyProfiles() {
    val visited = LinkedHashSet<String>()
    val seam =
      object : VerifierSeam() {
        override fun profiles(): List<DisplayProfile> = DisplayProfile.TWO_TIER

        override fun seed() {}

        override fun onProfileSetup(profile: DisplayProfile) {
          visited += profile.name
        }

        override fun launchIntent(context: Context): Intent =
          Intent(context, ComponentActivity::class.java)

        override fun onLaunched(activity: Activity) {
          activity.setContentView(
            Button(activity).apply {
              id = CONTAINER_ID
              text = "Increment"
              isAllCaps = false
            }
          )
        }

        override fun migrationTargets(activity: Activity): List<View?> =
          listOf(activity.findViewById(CONTAINER_ID))
      }

    val trace = UiTrace("tap_inc", listOf(UiAction.Click(UiTarget(text = "Increment"))))
    val result =
      VerifierCapture(composeRule)
        .checkSuggested(
          seam,
          listOf(trace),
          DisplayProfile.TWO_TIER,
          strict = false,
          CaptureExtras.NONE,
        )

    assertThat(result.kept.map { it.name }).containsExactly("tap_inc")
    assertThat(visited).containsExactly("phone_compact")
  }

  @Test
  fun checkOpened_failsWhenScreenOnlyProfileThrowsOnOpen() {
    val seam =
      object : VerifierSeam() {
        override fun profiles(): List<DisplayProfile> =
          listOf(DisplayProfile.PHONE_COMPACT_DARK.copy(screenOnly = true))

        override fun seed() {}

        override fun launchIntent(context: Context): Intent =
          Intent(context, ComponentActivity::class.java)

        override fun onLaunched(activity: Activity) {
          throw IllegalStateException("dark theme crash")
        }

        override fun migrationTargets(activity: Activity): List<View?> = emptyList()
      }

    val captures =
      VerifierCapture(composeRule).capture(seam, folder.newFolder("broken_screen_only"))

    val error = assertThrows(AssertionError::class.java) { VerifierCapture.checkOpened(captures) }
    assertThat(error.message).contains("phone_compact_dark (screen)")
    assertThat(error.message).contains("dark theme crash")
  }

  @Test
  fun shardedCapture_withTwoTierProfiles_writesUnshardedScreenOnlyAndMergesCleanly() {
    val seam = counterSeam(useCompose = false, brokenDark = false)
    val capture = VerifierCapture(composeRule)
    val shard0Dir = folder.newFolder("shard0")
    val shard1Dir = folder.newFolder("shard1")
    val mergedDir = folder.newFolder("merged")

    capture.capture(seam, shard0Dir, shard = TraceShard(0, 2))
    capture.capture(seam, shard1Dir, shard = TraceShard(1, 2))

    // Screen-only profiles write unsharded traces.json (not traces.shard_0_of_2.json), so even a
    // single shard directory (e.g. shard 0 in sharded explore mode) has complete screenOnly data.
    for (profile in DisplayProfile.TWO_TIER.drop(1)) {
      val profileDir = File(shard0Dir, profile.name)
      assertThat(File(profileDir, CaptureFiles.TRACES_FILE).isFile).isTrue()
      assertThat(File(profileDir, "traces.shard_0_of_2.json").exists()).isFalse()
    }

    CaptureFiles.merge(listOf(shard0Dir, shard1Dir), mergedDir)
    val merged = CaptureFiles.read(mergedDir)
    assertThat(merged.keys).containsExactlyElementsIn(DisplayProfile.TWO_TIER).inOrder()
    assertThat(merged.getValue(DisplayProfile.PHONE_COMPACT).traces).hasSize(1)
    for (profile in DisplayProfile.TWO_TIER.drop(1)) {
      assertThat(merged.getValue(profile).traces).isEmpty()
    }
  }

  @Test
  fun constrainedHeightHostProfile_screenOnly_catchesFillMaxSizeWhileFullScreenMatches() {
    val profiles = listOf(DisplayProfile.PHONE_COMPACT, ConstrainedHeightHost.PROFILE)

    fun wrapSeam(useCompose: Boolean, fillMaxSize: Boolean): VerifierSeam =
      object : VerifierSeam() {
        private var wrapMode = false

        override fun profiles(): List<DisplayProfile> = profiles

        override fun seed() {}

        override fun traces(): List<UiTrace> =
          listOf(UiTrace("tap_convert", listOf(UiAction.Click(UiTarget(text = "Convert")))))

        override fun onProfileSetup(profile: DisplayProfile) {
          wrapMode = profile.name == ConstrainedHeightHost.PROFILE.name
        }

        override fun launchIntent(context: Context): Intent =
          Intent(context, ComponentActivity::class.java)

        override fun onLaunched(activity: Activity) {
          val container =
            if (wrapMode) {
              ConstrainedHeightHost.install(
                activity,
                maxHeightDp = 400,
                backgroundColor = AndroidColor.LTGRAY,
                containerId = CONTAINER_ID,
              )
            } else {
              FrameLayout(activity).apply {
                id = CONTAINER_ID
                activity.setContentView(this)
              }
            }
          val density = activity.resources.displayMetrics.density
          if (useCompose) {
            container.addView(
              ComposeView(activity).apply {
                setContent {
                  val rootModifier =
                    if (fillMaxSize) Modifier.fillMaxSize() else Modifier.fillMaxWidth()
                  Box(rootModifier) {
                    Column(Modifier.fillMaxWidth()) {
                      Box(Modifier.fillMaxWidth().height(120.dp)) { Text("Distance") }
                      ComposeButton(onClick = {}) { Text("Convert") }
                    }
                  }
                }
              },
              FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
            )
          } else {
            val col =
              LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(
                  TextView(activity).apply {
                    text = "Distance"
                    layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, (120 * density).toInt())
                  }
                )
                addView(
                  Button(activity).apply {
                    text = "Convert"
                    isAllCaps = false
                  }
                )
              }
            container.addView(col, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
          }
        }

        override fun migrationTargets(activity: Activity): List<View?> =
          listOf(activity.findViewById(CONTAINER_ID))
      }

    val capture = VerifierCapture(composeRule)
    val legacyDir = folder.newFolder("wrap_legacy")
    val okDir = folder.newFolder("wrap_ok")
    val fillDir = folder.newFolder("wrap_fill")

    capture.capture(wrapSeam(useCompose = false, fillMaxSize = false), legacyDir)
    capture.capture(wrapSeam(useCompose = true, fillMaxSize = false), okDir)
    capture.capture(wrapSeam(useCompose = true, fillMaxSize = true), fillDir)

    val okReport = EquivalenceMatcher.match(legacyDir, okDir)
    assertWithMessage(EquivalenceMatcher.summary(okReport))
      .that(okReport.overall)
      .isEqualTo(Verdict.MATCHED)

    val fillReport = EquivalenceMatcher.match(legacyDir, fillDir)
    val fullScreenReport = fillReport.screens.reports.getValue(DisplayProfile.PHONE_COMPACT)
    val wrapReport = fillReport.screens.reports.getValue(ConstrainedHeightHost.PROFILE)
    assertThat(fullScreenReport.developerVerdict).isEqualTo(Verdict.MATCHED)
    assertThat(wrapReport.developerVerdict).isEqualTo(Verdict.MATCHED)
    assertThat(wrapReport.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(wrapReport.reportOnlyChecks.map { it.dimension })
      .contains(com.google.uiverification.diff.Diff.ROOT_HEIGHT)
    assertThat(fillReport.overall).isEqualTo(Verdict.MATCHED)
  }

  private fun counterSeam(
    useCompose: Boolean,
    brokenDark: Boolean,
    launches: MutableMap<String, Int>? = null,
  ): VerifierSeam =
    object : VerifierSeam() {
      override fun profiles(): List<DisplayProfile> = DisplayProfile.TWO_TIER

      override fun seed() {}

      override fun traces(): List<UiTrace> =
        listOf(
          UiTrace(
            "increment_twice",
            listOf(
              UiAction.Click(UiTarget(text = "Increment")),
              UiAction.Click(UiTarget(text = "Increment")),
            ),
          )
        )

      override fun onProfileSetup(profile: DisplayProfile) {
        if (launches != null) {
          launches[profile.name] = (launches[profile.name] ?: 0) + 1
        }
      }

      override fun launchIntent(context: Context): Intent =
        Intent(context, ComponentActivity::class.java)

      override fun onLaunched(activity: Activity) {
        val isNight =
          (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val themeLabel = if (isNight && !brokenDark) "Night" else "Day"
        val root = FrameLayout(activity).apply { id = CONTAINER_ID }
        if (useCompose) {
          val composeView =
            ComposeView(activity).apply {
              setContent {
                var count by remember { mutableIntStateOf(0) }
                Column {
                  Text("Mode: $themeLabel")
                  Text("Count: $count")
                  ComposeButton(onClick = { count++ }) { Text("Increment") }
                }
              }
            }
          root.addView(composeView, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        } else {
          var count = 0
          val modeView = TextView(activity).apply { text = "Mode: $themeLabel" }
          val countView = TextView(activity).apply { text = "Count: 0" }
          val button =
            Button(activity).apply {
              text = "Increment"
              isAllCaps = false
              setOnClickListener {
                count++
                countView.text = "Count: $count"
              }
            }
          val column =
            LinearLayout(activity).apply {
              orientation = LinearLayout.VERTICAL
              addView(modeView)
              addView(countView)
              addView(button)
            }
          root.addView(column, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        activity.setContentView(root)
      }

      override fun migrationTargets(activity: Activity): List<View?> =
        listOf(activity.findViewById(CONTAINER_ID))
    }

  private companion object {
    const val CONTAINER_ID = 0x7f0a1234
  }
}
