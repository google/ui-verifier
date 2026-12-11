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

import android.graphics.BitmapFactory
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.CaptureFiles
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TraceShard
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.capture.CaptureExtras
import java.io.File
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/**
 * Checks [VerifierCapture]: each profile of the seam is captured, the screen as it opens and every
 * trace, and written to files that read back the same.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VerifierCaptureFilesTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
  @get:Rule val folder = TemporaryFolder()

  @Test
  fun everyProfileAndTraceIsCapturedAndWritten() {
    val seam = SampleSeam(SampleActivity.MIGRATED, listOf(COMPACT, DisplayProfile.TABLET))
    val dir = folder.newFolder("migrated")

    val captures = VerifierCapture(rule).capture(seam, dir)

    assertThat(CaptureFiles.read(dir)).isEqualTo(captures)
    assertThat(captures.keys).containsExactly(COMPACT, DisplayProfile.TABLET).inOrder()
    for ((profile, profileCaptures) in captures) {
      assertThat(profile.matches(profileCaptures.screen)).isTrue()
      assertThat(texts(profileCaptures.screen)).containsExactly("Show")
      assertThat(profileCaptures.screen.probed).isNotNull()
      // The gate walked the migrated root: one Compose host, nothing else.
      val gate = checkNotNull(profileCaptures.screen.state.gate) { "Screen state has no gate" }
      val root = gate.roots.single()
      assertThat(root.hosts).isEqualTo(1)
      assertThat(root.views).isEmpty()
      val trace = profileCaptures.traces.single()
      assertThat(trace.name).isEqualTo("show details")
      val settled = checkNotNull(trace.steps.single().settled) { "The step has no settled screen" }
      assertThat(texts(settled)).containsExactly("Show", "DETAILS")
    }
    // Per profile, two fresh screens for the screen capture and two for the trace: the probe, then
    // the steps.
    assertThat(seam.seeded).isEqualTo(2 * 4)
  }

  @Test
  fun checkOpenedFailsWhenEveryTraceThrewOnOpening() {
    val seam = SampleSeam(SampleActivity.MIGRATED, listOf(COMPACT))
    val captures = VerifierCapture(rule).capture(seam, folder.newFolder("ok"))
    VerifierCaptureTest.checkOpened(captures)

    val original = captures.getValue(COMPACT)
    val allFailed =
      mapOf(
        COMPACT to
          original.copy(
            traces =
              original.traces.map {
                it.copy(openingException = "java.lang.NoSuchFieldError: compose_view_context")
              }
          )
      )
    val error =
      assertThrows(AssertionError::class.java) { VerifierCaptureTest.checkOpened(allFailed) }
    assertThat(error.message).contains("all 1 trace(s) threw while opening")
    assertThat(error.message).contains("NoSuchFieldError")

    // Screen-only captures (no traces) and partial failures still pass.
    VerifierCaptureTest.checkOpened(mapOf(COMPACT to original.copy(traces = emptyList())))
    val partial =
      mapOf(
        COMPACT to
          original.copy(
            traces =
              listOf(
                original.traces.first(),
                original.traces.first().copy(name = "broken", openingException = "boom"),
              )
          )
      )
    VerifierCaptureTest.checkOpened(partial)

    // Failing all traces on one profile must still fail even when another profile succeeded.
    val secondProfile = DisplayProfile.PHONE_TALL
    val mixedProfiles =
      mapOf(
        COMPACT to original,
        secondProfile to
          original.copy(
            traces = original.traces.map { it.copy(openingException = "tablet-only crash") }
          ),
      )
    val mixedError =
      assertThrows(AssertionError::class.java) { VerifierCaptureTest.checkOpened(mixedProfiles) }
    assertThat(mixedError.message).contains(secondProfile.name)
    assertThat(mixedError.message).contains("tablet-only crash")

    // Screen-only captures (no traces) that threw while opening must also fail checkOpened.
    val brokenScreenOnly =
      mapOf(
        COMPACT to
          original.copy(
            traces = emptyList(),
            screenOpeningException = "java.lang.IllegalStateException: missing Hilt binding",
          )
      )
    val screenError =
      assertThrows(AssertionError::class.java) { VerifierCapture.checkOpened(brokenScreenOnly) }
    assertThat(screenError.message).contains("screen capture threw while opening")
    assertThat(screenError.message).contains("missing Hilt binding")
  }

  @Test
  fun defaultExtrasTreatsBlankComparisonPropertyAsUnset() {
    val previous = System.getProperty(VerifierCaptureTest.COMPARISON_PROPERTY)
    try {
      System.setProperty(VerifierCaptureTest.COMPARISON_PROPERTY, "   ")
      assertThat(VerifierCaptureTest.defaultExtras().comparison).isNull()
    } finally {
      if (previous == null) {
        System.clearProperty(VerifierCaptureTest.COMPARISON_PROPERTY)
      } else {
        System.setProperty(VerifierCaptureTest.COMPARISON_PROPERTY, previous)
      }
    }
  }

  @Test
  fun legacyScreenIsCapturedWithItsGateFacts() {
    val captures = VerifierCapture(rule).capture(SampleSeam(SampleActivity.LEGACY), folder.root)

    val screen = captures.getValue(COMPACT).screen
    assertThat(texts(screen)).containsExactly("Show")
    // The legacy layout is under the root: the facts say so, and only the diff of a migrated
    // capture reads them.
    val gate = checkNotNull(screen.state.gate) { "Screen state has no gate" }
    assertThat(gate.roots.single().views).isNotEmpty()
    assertThat(screen.conditions.strict).isFalse()
  }

  /**
   * A migration target that the seam does not find is recorded as a root without bounds, on the
   * opening screen and at every step, not dropped: dropping it let the gate judge the other root
   * alone and pass.
   */
  @Test
  fun missingMigrationTargetIsRecordedAsARootNotOnTheScreen() {
    val seam = SampleSeam(SampleActivity.MIGRATED, missingTarget = true)

    val captures = VerifierCapture(rule).capture(seam, folder.root)

    val profileCaptures = captures.getValue(COMPACT)
    val trace = profileCaptures.traces.single()
    val settled = checkNotNull(trace.steps.single().settled) { "The step has no settled screen" }
    for (capture in listOf(profileCaptures.screen, settled)) {
      val gate = checkNotNull(capture.state.gate) { "Screen state has no gate" }
      assertThat(gate.roots).hasSize(2)
      assertThat(gate.roots[0].bounds).isNotNull()
      assertThat(gate.roots[0].hosts).isEqualTo(1)
      assertThat(gate.roots[1].bounds).isNull()
      assertThat(gate.roots[1].hosts).isEqualTo(0)
    }
  }

  @Test
  fun strictCaptureIsMarkedStrict() {
    val captures =
      VerifierCapture(rule).capture(SampleSeam(SampleActivity.MIGRATED), folder.root, strict = true)

    val profile = captures.getValue(COMPACT)
    assertThat(profile.screen.conditions.strict).isTrue()
    val settled =
      checkNotNull(profile.traces.single().steps.single().settled) {
        "The step has no settled screen"
      }
    assertThat(settled.conditions.strict).isTrue()
  }

  @Test
  fun tracesWithTheSameNameAreRejected() {
    val seam =
      SampleSeam(
        SampleActivity.MIGRATED,
        traces = listOf(SampleSeam.SHOW_DETAILS, SampleSeam.SHOW_DETAILS),
      )

    assertThrows(IllegalArgumentException::class.java) {
      VerifierCapture(rule).capture(seam, folder.root)
    }
  }

  @Test
  fun screenshotsAreWrittenAndChangeNothingElse() {
    val seam = SampleSeam(SampleActivity.MIGRATED)
    val plainDir = folder.newFolder("plain")
    val shotDir = folder.newFolder("shots")

    val plain = VerifierCapture(rule).capture(seam, plainDir)
    val shots =
      VerifierCapture(rule).capture(seam, shotDir, extras = CaptureExtras(screenshots = true))

    val trace = shots.getValue(COMPACT).traces.single()
    // The space of the name gives `_`, with a hash of the name, so that "show_details" would get
    // another directory.
    val directory = "show_details_${"%08x".format("show details".hashCode())}"
    assertThat(trace.initialScreenshot).isEqualTo("screenshots/$directory/initial.png")
    assertThat(trace.steps.single().screenshot).isEqualTo("screenshots/$directory/0.png")
    val initialScreenshot =
      checkNotNull(trace.initialScreenshot) { "Trace has no initial screenshot" }
    val stepScreenshot =
      checkNotNull(trace.steps.single().screenshot) { "The step has no screenshot" }
    for (path in listOf(initialScreenshot, stepScreenshot)) {
      val file = File(File(shotDir, COMPACT.name), path)
      val image = BitmapFactory.decodeFile(file.path)
      assertThat(image).isNotNull()
      assertThat(image.width).isGreaterThan(0)
    }
    // The initial screen and the screen after "show details" differ.
    val profileDir = File(shotDir, COMPACT.name)
    val initialBytes = File(profileDir, initialScreenshot).readBytes()
    val stepBytes = File(profileDir, stepScreenshot).readBytes()
    assertThat(initialBytes.contentEquals(stepBytes)).isFalse()
    // Apart from the paths, the capture is the one taken without screenshots.
    val withoutPaths = shots.mapValues { (_, captures) ->
      captures.copy(
        traces =
          captures.traces.map { t ->
            t.copy(initialScreenshot = null, steps = t.steps.map { it.copy(screenshot = null) })
          }
      )
    }
    assertThat(withoutPaths).isEqualTo(plain)
    assertThat(File(File(plainDir, COMPACT.name), "screenshots").exists()).isFalse()
  }

  @Test
  fun graphicsOtherThanNativeAreRefused() {
    // The test itself runs with native graphics.
    assertThat(VerifierCapture.graphicsError()).isNull()

    val legacy = VerifierCapture.graphicsError(GraphicsMode.Mode.LEGACY, sdk = 34)
    assertThat(legacy).contains("@GraphicsMode(GraphicsMode.Mode.NATIVE)")
    assertThat(legacy).contains("-Drobolectric.graphicsMode=NATIVE")
    assertThat(VerifierCapture.graphicsError(null, sdk = 34)).isNotNull()
    assertThat(VerifierCapture.graphicsError(GraphicsMode.Mode.NATIVE, sdk = 25)).contains("API 26")
    assertThat(VerifierCapture.graphicsError(GraphicsMode.Mode.NATIVE, sdk = 26)).isNull()
  }

  @Test
  fun profileSubsetPropertyFiltersProfiles() {
    val seam =
      SampleSeam(
        SampleActivity.MIGRATED,
        listOf(COMPACT, DisplayProfile.PHONE_TALL, DisplayProfile.TABLET),
      )
    val dir = folder.newFolder("subset")
    val previous = System.getProperty(VerifierCaptureTest.PROFILES_PROPERTY)
    try {
      System.setProperty(VerifierCaptureTest.PROFILES_PROPERTY, "tablet")
      val captures = VerifierCapture(rule).capture(seam, dir)
      assertThat(captures.keys).containsExactly(DisplayProfile.TABLET)
      assertThat(CaptureFiles.read(dir).keys).containsExactly(DisplayProfile.TABLET)
    } finally {
      if (previous == null) {
        System.clearProperty(VerifierCaptureTest.PROFILES_PROPERTY)
      } else {
        System.setProperty(VerifierCaptureTest.PROFILES_PROPERTY, previous)
      }
    }
  }

  @Test
  fun profileSubsetPropertyRejectsUnknownProfile() {
    val seam = SampleSeam(SampleActivity.MIGRATED, listOf(COMPACT, DisplayProfile.TABLET))
    val previous = System.getProperty(VerifierCaptureTest.PROFILES_PROPERTY)
    try {
      System.setProperty(VerifierCaptureTest.PROFILES_PROPERTY, "unknown_profile")
      val e =
        assertThrows(IllegalArgumentException::class.java) {
          VerifierCapture(rule).capture(seam, folder.root)
        }
      assertThat(e).hasMessageThat().contains("unknown_profile")
      assertThat(e).hasMessageThat().contains("phone_compact")
    } finally {
      if (previous == null) {
        System.clearProperty(VerifierCaptureTest.PROFILES_PROPERTY)
      } else {
        System.setProperty(VerifierCaptureTest.PROFILES_PROPERTY, previous)
      }
    }
  }

  @Test
  fun defaultProfilesParsesCommaSeparatedAndTrims() {
    val available = listOf(COMPACT, DisplayProfile.PHONE_TALL, DisplayProfile.TABLET)
    val previous = System.getProperty(VerifierCaptureTest.PROFILES_PROPERTY)
    try {
      System.setProperty(VerifierCaptureTest.PROFILES_PROPERTY, " tablet , phone_compact ")
      val resolved = VerifierCaptureTest.defaultProfiles(available)
      assertThat(resolved).containsExactly(DisplayProfile.TABLET, COMPACT).inOrder()

      System.setProperty(VerifierCaptureTest.PROFILES_PROPERTY, "")
      assertThat(VerifierCaptureTest.defaultProfiles(available)).isEqualTo(available)

      System.clearProperty(VerifierCaptureTest.PROFILES_PROPERTY)
      assertThat(VerifierCaptureTest.defaultProfiles(available)).isEqualTo(available)
    } finally {
      if (previous == null) {
        System.clearProperty(VerifierCaptureTest.PROFILES_PROPERTY)
      } else {
        System.setProperty(VerifierCaptureTest.PROFILES_PROPERTY, previous)
      }
    }
  }

  @Test
  fun traceShardingSplitsTracesAndMergesCleanly() {
    val trace1 = UiTrace("trace_1", listOf(UiAction.Click(UiTarget(text = "Show"))))
    val trace2 = UiTrace("trace_2", listOf(UiAction.PressBack))
    val seam = SampleSeam(SampleActivity.MIGRATED, listOf(COMPACT), listOf(trace1, trace2))

    val serialDir = folder.newFolder("serial")
    val shardedDir = folder.newFolder("sharded")

    // 1. Serial run
    val serialCaptures = VerifierCapture(rule).capture(seam, serialDir)

    // 2. Sharded run
    val prevShard = System.getProperty(VerifierCaptureTest.SHARD_PROPERTY)
    try {
      System.setProperty(VerifierCaptureTest.SHARD_PROPERTY, "0/2")
      val shard0 = VerifierCapture(rule).capture(seam, shardedDir)
      assertThat(shard0.getValue(COMPACT).traces.map { it.name }).containsExactly("trace_1")

      System.setProperty(VerifierCaptureTest.SHARD_PROPERTY, "1/2")
      val shard1 = VerifierCapture(rule).capture(seam, shardedDir)
      assertThat(shard1.getValue(COMPACT).traces.map { it.name }).containsExactly("trace_2")
    } finally {
      if (prevShard == null) {
        System.clearProperty(VerifierCaptureTest.SHARD_PROPERTY)
      } else {
        System.setProperty(VerifierCaptureTest.SHARD_PROPERTY, prevShard)
      }
    }

    // Unmerged read resolves both shards
    val readUnmerged = CaptureFiles.read(shardedDir)
    assertThat(readUnmerged.getValue(COMPACT).traces.map { it.name })
      .containsExactly("trace_1", "trace_2")
      .inOrder()

    // mergeShards creates standard traces.json byte-identical to serial
    CaptureFiles.mergeShards(shardedDir)
    val readMerged = CaptureFiles.read(shardedDir)
    assertThat(readMerged.getValue(COMPACT).traces.map { it.name })
      .containsExactly("trace_1", "trace_2")
      .inOrder()

    val serialText = File(serialDir, "phone_compact/traces.json").readText()
    val mergedText = File(shardedDir, "phone_compact/traces.json").readText()
    assertThat(mergedText).isEqualTo(serialText)
  }

  @Test
  fun traceShardingRejectsInvalidShardSpec() {
    val seam = SampleSeam(SampleActivity.MIGRATED)
    val prevShard = System.getProperty(VerifierCaptureTest.SHARD_PROPERTY)
    try {
      System.setProperty(VerifierCaptureTest.SHARD_PROPERTY, "2/2")
      assertThrows(IllegalArgumentException::class.java) {
        VerifierCapture(rule).capture(seam, folder.root)
      }
      System.setProperty(VerifierCaptureTest.SHARD_PROPERTY, "-1/2")
      assertThrows(IllegalArgumentException::class.java) {
        VerifierCapture(rule).capture(seam, folder.root)
      }
      System.setProperty(VerifierCaptureTest.SHARD_PROPERTY, "invalid")
      assertThrows(IllegalArgumentException::class.java) {
        VerifierCapture(rule).capture(seam, folder.root)
      }
    } finally {
      if (prevShard == null) {
        System.clearProperty(VerifierCaptureTest.SHARD_PROPERTY)
      } else {
        System.setProperty(VerifierCaptureTest.SHARD_PROPERTY, prevShard)
      }
    }
  }

  @Test
  fun prefixPruningIsIdenticalAcrossShardCounts() {
    val clickShow = UiAction.Click(UiTarget(text = "Show"))
    val pressBack = UiAction.PressBack
    val tracePrefix = UiTrace("prefix", listOf(clickShow))
    val traceLonger = UiTrace("longer", listOf(clickShow, pressBack))
    val traceIndependent = UiTrace("independent", listOf(pressBack))

    val seam =
      SampleSeam(
        SampleActivity.MIGRATED,
        listOf(COMPACT),
        listOf(tracePrefix, traceLonger, traceIndependent),
      )
    val serialDir = folder.newFolder("prune_serial")
    val shardedDir = folder.newFolder("prune_sharded")

    val serial = VerifierCapture(rule).capture(seam, serialDir).getValue(COMPACT)
    assertThat(serial.pruned).containsExactly("prefix")
    assertThat(serial.traces.map { it.name }).containsExactly("longer", "independent").inOrder()

    val prevShard = System.getProperty(VerifierCaptureTest.SHARD_PROPERTY)
    try {
      for (i in 0 until 3) {
        System.setProperty(VerifierCaptureTest.SHARD_PROPERTY, "$i/3")
        VerifierCapture(rule).capture(seam, shardedDir)
      }
    } finally {
      if (prevShard == null) {
        System.clearProperty(VerifierCaptureTest.SHARD_PROPERTY)
      } else {
        System.setProperty(VerifierCaptureTest.SHARD_PROPERTY, prevShard)
      }
    }
    CaptureFiles.mergeShards(shardedDir)
    val merged = CaptureFiles.read(shardedDir).getValue(COMPACT)
    assertThat(merged.pruned).isEqualTo(serial.pruned)
    assertThat(merged.traces.map { it.name }).isEqualTo(serial.traces.map { it.name })
  }

  @Test
  fun defaultShardHonorsBazelEnvironment() {
    val statusFile = folder.newFile("shard_status")
    statusFile.delete()

    val env =
      mapOf(
        "TEST_SHARD_INDEX" to "1",
        "TEST_TOTAL_SHARDS" to "2",
        "TEST_SHARD_STATUS_FILE" to statusFile.path,
      )
    val shard = VerifierCaptureTest.defaultShard(property = null, env = env::get)
    assertThat(shard).isEqualTo(TraceShard(1, 2))
    assertThat(statusFile.exists()).isTrue()

    val singleEnv = mapOf("TEST_SHARD_INDEX" to "0", "TEST_TOTAL_SHARDS" to "1")
    assertThat(VerifierCaptureTest.defaultShard(property = null, env = singleEnv::get)).isNull()

    val override = VerifierCaptureTest.defaultShard(property = "0/4", env = env::get)
    assertThat(override).isEqualTo(TraceShard(0, 4))
  }

  /** Parallel capture shards come from explicit [VerifierCaptureTest.shardCount] overrides. */
  @Test
  fun parallelShardUsesDeclaredShardCountAndParallelForks() {
    val prevShard = System.getProperty(VerifierCaptureTest.SHARD_PROPERTY)
    val prevForks = System.getProperty(VerifierCaptureTest.PARALLEL_FORKS_PROPERTY)
    try {
      System.clearProperty(VerifierCaptureTest.SHARD_PROPERTY)
      System.setProperty(VerifierCaptureTest.PARALLEL_FORKS_PROPERTY, "4")
      assertThat(ShardedBase().shard()).isEqualTo(TraceShard(0, 3))
      assertThat(ShardedBase.Shard1().shard()).isEqualTo(TraceShard(1, 3))
      assertThat(ShardedBase.Shard2().shard()).isEqualTo(TraceShard(2, 3))

      System.setProperty(VerifierCaptureTest.PARALLEL_FORKS_PROPERTY, "2")
      assertThat(ShardedBase().shard()).isEqualTo(TraceShard(0, 2))
      assertThat(ShardedBase.Shard1().shard()).isEqualTo(TraceShard(1, 2))

      assertThat(UnshardedCaptureTest().shard()).isNull()
    } finally {
      if (prevShard == null) {
        System.clearProperty(VerifierCaptureTest.SHARD_PROPERTY)
      } else {
        System.setProperty(VerifierCaptureTest.SHARD_PROPERTY, prevShard)
      }
      if (prevForks == null) {
        System.clearProperty(VerifierCaptureTest.PARALLEL_FORKS_PROPERTY)
      } else {
        System.setProperty(VerifierCaptureTest.PARALLEL_FORKS_PROPERTY, prevForks)
      }
    }
  }

  /** A capture test declaring three explicit shards. */
  open class ShardedBase : VerifierCaptureTest() {
    override fun seam(): VerifierSeam = SampleSeam(SampleActivity.MIGRATED)

    override fun shardCount(): Int = 3

    class Shard1 : ShardedBase() {
      override fun shardIndex(): Int = 1
    }

    class Shard2 : ShardedBase() {
      override fun shardIndex(): Int = 2
    }
  }

  class UnshardedCaptureTest : VerifierCaptureTest() {
    override fun seam(): VerifierSeam = SampleSeam(SampleActivity.MIGRATED)
  }

  private fun texts(capture: CaptureResult): List<String> =
    capture.aspectsOf<TextAspect>().map { it.text }

  private companion object {
    val COMPACT = DisplayProfile.PHONE_COMPACT
  }
}
