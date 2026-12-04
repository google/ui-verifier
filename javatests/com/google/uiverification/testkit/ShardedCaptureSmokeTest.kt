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

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.CaptureFiles
import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import java.io.File
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/**
 * Checks that [VerifierCaptureTest] runs natively under Bazel sharding when `shard_count` is set on
 * the test target, and simulates two shards in unsharded runs.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShardedCaptureSmokeTest : VerifierCaptureTest() {
  @get:Rule val folder = TemporaryFolder()

  override fun outputDirectory(): File = folder.root

  override fun seam(): VerifierSeam =
    SampleSeam(
      variant = SampleActivity.MIGRATED,
      profiles = listOf(DisplayProfile.PHONE_COMPACT),
      traces =
        listOf(
          UiTrace("trace_1", listOf(UiAction.Click(UiTarget(text = "Show")))),
          UiTrace("trace_2", listOf(UiAction.PressBack)),
        ),
    )

  @After
  fun checkCapturedTraces() {
    val activeShard = shard()
    // One shard's directory holds its own part only, so it is read as a part.
    val captured =
      CaptureFiles.read(outputDirectory(), allShards = false).getValue(DisplayProfile.PHONE_COMPACT)
    val names = captured.traces.map { it.name }
    if (activeShard != null) {
      assertThat(names).containsExactly("trace_${activeShard.index + 1}")
    } else {
      assertThat(names).containsExactly("trace_1", "trace_2").inOrder()
    }
  }

  // Under Bazel default round-robin sharding, each shard must match at least one test method.
  @Test
  fun captureShard() {
    if (defaultShard() != null) {
      capture()
      return
    }
    val prevShard = System.getProperty(SHARD_PROPERTY)
    try {
      for (index in 0 until 2) {
        System.setProperty(SHARD_PROPERTY, "$index/2")
        capture()
        val shardTraces =
          CaptureFiles.read(outputDirectory(), allShards = false)
            .getValue(DisplayProfile.PHONE_COMPACT)
            .traces
        assertThat(shardTraces).hasSize(index + 1)
      }
    } finally {
      if (prevShard == null) {
        System.clearProperty(SHARD_PROPERTY)
      } else {
        System.setProperty(SHARD_PROPERTY, prevShard)
      }
    }
    CaptureFiles.mergeShards(outputDirectory())
  }
}
