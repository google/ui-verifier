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
import com.google.uiverification.testing.RepoFiles
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Checks the files of the captures of one side ([CaptureFiles]). */
@OptIn(ReportOnly::class)
@RunWith(JUnit4::class)
class CaptureFilesTest {

  @get:Rule val folder = TemporaryFolder()

  private val dir: File
    get() = folder.root

  @Test
  fun capturesRoundTripProfileByProfile() {
    val tall = PROFILE.copy(name = "tall", screenHeightDp = 960, night = true, fontScale = 1.3f)
    val compact = ProfileCaptures(screen(), listOf(trace("open")), pruned = listOf("prefix"))
    val other = ProfileCaptures(screen())

    CaptureFiles.write(dir, PROFILE, compact)
    CaptureFiles.write(dir, tall, other)
    val read = CaptureFiles.read(dir)

    assertThat(read.keys).containsExactly(PROFILE, tall).inOrder()
    assertThat(read.getValue(PROFILE)).isEqualTo(compact)
    assertThat(read.getValue(tall)).isEqualTo(other)
    assertThat(File(dir, "compact/screen.json").isFile).isTrue()
    assertThat(File(dir, "compact/profile.json").readText()).doesNotContain("screenOnly")
  }

  @Test
  fun screenOnlyProfileRoundTrips() {
    val darkScreenOnly = DisplayProfile.PHONE_COMPACT_DARK.copy(screenOnly = true)
    val captured = ProfileCaptures(screen())

    CaptureFiles.write(dir, darkScreenOnly, captured)
    val read = CaptureFiles.read(dir)

    assertThat(read.keys).containsExactly(darkScreenOnly)
    assertThat(read.keys.single().screenOnly).isTrue()
    assertThat(File(dir, "phone_compact_dark/profile.json").readText())
      .contains("\"screenOnly\":true")
  }

  @Test
  fun tracesFileIsTheTextOfTheWholeJsonObject() {
    // A checked-in capture of a real screen, and traces with text that JSON must escape.
    val fixture = RepoFiles.file("javatests/com/google/uiverification/diff/testdata/coverage/login")
    val real = CaptureFiles.read(fixture).values.single().traces
    val escaped =
      listOf(trace("quote \" backslash \\ newline \n tab \t"), trace("\u00e9\u4e2d\ud83d\ude00"))
    for (traces in listOf(real, escaped, emptyList())) {
      val header = buildJsonObject {
        put("version", 1)
        put("shard", "0/2")
        put("pruned", JsonArray(listOf(JsonPrimitive("a"), JsonPrimitive("b"))))
      }
      val whole = buildJsonObject {
        for ((key, value) in header) put(key, value)
        put("traces", JsonArray(traces.map { Json.parseToJsonElement(TraceJson.write(it)) }))
      }
      val file = File(dir, "traces.json")

      CaptureFiles.writeTraces(file, header, traces)

      assertThat(file.readText()).isEqualTo(whole.toString())
    }
    assertThat(real).isNotEmpty()
  }

  @Test
  fun writingAgainReplacesTheProfile() {
    CaptureFiles.write(dir, PROFILE, ProfileCaptures(screen(), listOf(trace("a"))))
    CaptureFiles.write(dir, PROFILE, ProfileCaptures(screen(), listOf(trace("b"))))

    assertThat(CaptureFiles.read(dir).getValue(PROFILE).traces.map { it.name }).containsExactly("b")
  }

  @Test
  fun shardsRoundTripAndMerge() {
    val shardDir = File(dir, "sharded")
    val traceA = trace("trace_a")
    val traceB = trace("trace_b")
    val traceExtra = trace("trace_extra")
    val suite = listOf("trace_a", "trace_b")
    val shard0 = ProfileCaptures(screen(), listOf(traceB, traceExtra), pruned = listOf("pruned_x"))
    val shard1 = ProfileCaptures(screen(), listOf(traceA), pruned = listOf("pruned_x"))

    CaptureFiles.write(shardDir, PROFILE, shard0, shard = TraceShard(0, 2), suiteTraceNames = suite)
    CaptureFiles.write(shardDir, PROFILE, shard1, shard = TraceShard(1, 2), suiteTraceNames = suite)

    // Unmerged read resolves shard files transparently in suite order, followed by unnamed traces
    val readUnmerged = CaptureFiles.read(shardDir).getValue(PROFILE)
    assertThat(readUnmerged.traces.map { it.name })
      .containsExactly("trace_a", "trace_b", "trace_extra")
      .inOrder()
    assertThat(readUnmerged.pruned).containsExactly("pruned_x")

    // mergeShards materializes traces.json and cleans up shard files
    CaptureFiles.mergeShards(shardDir)
    assertThat(File(shardDir, "compact/traces.json").isFile).isTrue()
    assertThat(File(shardDir, "compact/traces.shard_0_of_2.json").exists()).isFalse()

    val readMerged = CaptureFiles.read(shardDir).getValue(PROFILE)
    assertThat(readMerged.traces.map { it.name })
      .containsExactly("trace_a", "trace_b", "trace_extra")
      .inOrder()
    assertThat(readMerged.pruned).containsExactly("pruned_x")
  }

  @Test
  fun mergeMultipleDirectories() {
    val dir0 = File(dir, "dir0")
    val dir1 = File(dir, "dir1")
    val merged = File(dir, "merged")
    val traceA = trace("trace_a")
    val traceB = trace("trace_b")
    val traceExtra = trace("trace_extra")
    val suite = listOf("trace_a", "trace_b")

    CaptureFiles.write(
      dir0,
      PROFILE,
      ProfileCaptures(screen(), listOf(traceB, traceExtra), pruned = listOf("p")),
      shard = TraceShard(0, 2),
      suiteTraceNames = suite,
    )
    CaptureFiles.write(
      dir1,
      PROFILE,
      ProfileCaptures(screen(), listOf(traceA), pruned = listOf("p")),
      shard = TraceShard(1, 2),
      suiteTraceNames = suite,
    )

    CaptureFiles.merge(listOf(dir0, dir1), merged)
    val read = CaptureFiles.read(merged).getValue(PROFILE)
    assertThat(read.traces.map { it.name })
      .containsExactly("trace_a", "trace_b", "trace_extra")
      .inOrder()
    assertThat(read.pruned).containsExactly("p")
  }

  @Test
  fun traceShardParseValidatesInputs() {
    assertThat(TraceShard.parse("0/4")).isEqualTo(TraceShard(0, 4))
    assertThat(TraceShard.parse(" 3 / 4 ")).isEqualTo(TraceShard(3, 4))

    assertThrows(IllegalArgumentException::class.java) { TraceShard.parse("4/4") }
    assertThrows(IllegalArgumentException::class.java) { TraceShard.parse("-1/4") }
    assertThrows(IllegalArgumentException::class.java) { TraceShard.parse("0/0") }
    assertThrows(IllegalArgumentException::class.java) { TraceShard.parse("invalid") }
  }

  @Test
  fun shardsSortNumericallyWithTwelveShards() {
    val shardDir = File(dir, "twelve_shards")
    val traces = (0 until 12).map { trace("trace_$it") }
    for (i in listOf(11, 10, 2, 1, 0, 9, 8, 7, 6, 5, 4, 3)) {
      CaptureFiles.write(
        shardDir,
        PROFILE,
        ProfileCaptures(screen(), listOf(traces[i])),
        shard = TraceShard(i, 12),
      )
    }
    val read = CaptureFiles.read(shardDir).getValue(PROFILE)
    val expectedNames = (0 until 12).map { "trace_$it" }
    assertThat(read.traces.map { it.name }).containsExactlyElementsIn(expectedNames).inOrder()
  }

  /**
   * The shard files of an earlier capture with another number of shards, or of any sharded capture
   * before an unsharded one, are deleted, so that a stale trace cannot be merged with fresh ones.
   */
  @Test
  fun staleShardFilesAreDeleted() {
    val side = File(dir, "stale")
    val stale = ProfileCaptures(screen(), listOf(trace("old")))
    CaptureFiles.write(side, PROFILE, stale, shard = TraceShard(0, 3))
    CaptureFiles.write(side, PROFILE, stale, shard = TraceShard(2, 3))

    CaptureFiles.write(
      side,
      PROFILE,
      ProfileCaptures(screen(), listOf(trace("new"))),
      TraceShard(0, 2),
    )
    CaptureFiles.write(side, PROFILE, ProfileCaptures(screen(), emptyList()), TraceShard(1, 2))

    assertThat(File(side, "compact/traces.shard_0_of_3.json").exists()).isFalse()
    assertThat(File(side, "compact/traces.shard_2_of_3.json").exists()).isFalse()
    assertThat(CaptureFiles.read(side).getValue(PROFILE).traces.map { it.name })
      .containsExactly("new")

    CaptureFiles.write(side, PROFILE, ProfileCaptures(screen(), listOf(trace("serial"))))

    assertThat(File(side, "compact/traces.shard_0_of_2.json").exists()).isFalse()
    assertThat(CaptureFiles.read(side).getValue(PROFILE).traces.map { it.name })
      .containsExactly("serial")
  }

  /**
   * Shards are merged only when every shard of the capture wrote its file: a shard that did not run
   * would otherwise leave its traces out of the merged captures without a word.
   */
  @Test
  fun aMissingShardFailsTheReadAndTheMerges() {
    val side = File(dir, "incomplete")
    for (index in listOf(0, 2)) {
      CaptureFiles.write(
        side,
        PROFILE,
        ProfileCaptures(screen(), listOf(trace("trace_$index"))),
        TraceShard(index, 4),
      )
    }

    val read = assertThrows(IllegalArgumentException::class.java) { CaptureFiles.read(side) }
    assertThat(read).hasMessageThat().contains("Missing shards 1, 3 of 4")
    assertThat(read).hasMessageThat().contains("-Dui_verification.parallel_forks=1")
    val inPlace =
      assertThrows(IllegalArgumentException::class.java) { CaptureFiles.mergeShards(side) }
    assertThat(inPlace).hasMessageThat().contains("Missing shards 1, 3 of 4")
    // Nothing was merged: the shard files stay for a rerun of the missing shards.
    assertThat(File(side, "compact/traces.json").exists()).isFalse()
    assertThat(File(side, "compact/traces.shard_0_of_4.json").isFile).isTrue()

    // Over several directories, the shards of all of them together must be every shard.
    val other = File(dir, "other")
    CaptureFiles.write(
      other,
      PROFILE,
      ProfileCaptures(screen(), listOf(trace("trace_1"))),
      TraceShard(1, 4),
    )
    val merged = File(dir, "merged_incomplete")
    val acrossDirs =
      assertThrows(IllegalArgumentException::class.java) {
        CaptureFiles.merge(listOf(side, other), merged)
      }
    assertThat(acrossDirs).hasMessageThat().contains("Missing shard 3 of 4")
    CaptureFiles.write(
      other,
      PROFILE,
      ProfileCaptures(screen(), listOf(trace("trace_3"))),
      TraceShard(3, 4),
    )
    CaptureFiles.merge(listOf(side, other), merged)
    assertThat(CaptureFiles.read(merged).getValue(PROFILE).traces.map { it.name })
      .containsExactly("trace_0", "trace_1", "trace_2", "trace_3")
  }

  /**
   * The shard files of one capture share its run token: a shard file of an earlier capture with the
   * same number of shards, left by a shard that did not run this time, fails the read instead of
   * being merged with the fresh ones.
   */
  @Test
  fun shardFilesOfAnotherRunFailTheRead() {
    val side = File(dir, "runs")
    for (index in 0 until 3) {
      val traces = listOf(trace("old_$index"))
      CaptureFiles.write(
        side,
        PROFILE,
        ProfileCaptures(screen(), traces),
        TraceShard(index, 3),
        runToken = "1",
      )
    }
    for (index in 0 until 2) {
      val traces = listOf(trace("new_$index"))
      CaptureFiles.write(
        side,
        PROFILE,
        ProfileCaptures(screen(), traces),
        TraceShard(index, 3),
        runToken = "2",
      )
    }

    val read = assertThrows(IllegalArgumentException::class.java) { CaptureFiles.read(side) }
    assertThat(read).hasMessageThat().contains("different capture runs")
    assertThat(read).hasMessageThat().contains("run 1: traces.shard_2_of_3.json")
    assertThrows(IllegalArgumentException::class.java) { CaptureFiles.mergeShards(side) }

    CaptureFiles.write(
      side,
      PROFILE,
      ProfileCaptures(screen(), listOf(trace("new_2"))),
      TraceShard(2, 3),
      runToken = "2",
    )
    assertThat(CaptureFiles.read(side).getValue(PROFILE).traces.map { it.name })
      .containsExactly("new_0", "new_1", "new_2")
  }

  /**
   * A merge keeps the screenshots of every directory and the gesture probes of the one with them.
   */
  @Test
  fun mergeCopiesScreenshotsAndProbes() {
    val dir0 = File(dir, "shots0")
    val dir1 = File(dir, "shots1")
    val merged = File(dir, "shots_merged")
    for ((index, side) in listOf(dir0, dir1).withIndex()) {
      CaptureFiles.write(
        side,
        PROFILE,
        ProfileCaptures(screen(), listOf(trace("trace_$index"))),
        TraceShard(index, 2),
      )
      val shots = File(side, "compact/screenshots")
      File(shots, "trace_$index").mkdirs()
      File(shots, "trace_$index/step_0.png").writeText("shot $index")
      File(shots, "initial.png").writeText("initial $index")
    }
    File(dir1, "compact/probes.json").writeText("[]")

    CaptureFiles.merge(listOf(dir0, dir1), merged)

    val shots = File(merged, "compact/screenshots")
    assertThat(File(shots, "trace_0/step_0.png").readText()).isEqualTo("shot 0")
    assertThat(File(shots, "trace_1/step_0.png").readText()).isEqualTo("shot 1")
    // The first directory's file of a path is kept.
    assertThat(File(shots, "initial.png").readText()).isEqualTo("initial 0")
    assertThat(File(merged, "compact/probes.json").readText()).isEqualTo("[]")
  }

  @Test
  fun mainMergesShardsInPlace() {
    val shardDir = File(dir, "cli_sharded")
    val traceA = trace("trace_a")
    val suite = listOf("trace_a")
    CaptureFiles.write(
      shardDir,
      PROFILE,
      ProfileCaptures(screen(), listOf(traceA)),
      shard = TraceShard(0, 1),
      suiteTraceNames = suite,
    )
    CaptureFiles.main(arrayOf(shardDir.path))
    assertThat(File(shardDir, "compact/traces.json").isFile).isTrue()
  }

  @Test
  fun missingOrBrokenFilesAreRejected() {
    assertThrows(IllegalArgumentException::class.java) { CaptureFiles.read(File(dir, "none")) }
    val broken =
      listOf<(File) -> Unit>(
        { File(it, CaptureFiles.SCREEN_FILE).delete() },
        { File(it, CaptureFiles.TRACES_FILE).delete() },
        { File(it, CaptureFiles.PROFILE_FILE).writeText("[]") },
        { File(it, CaptureFiles.PROFILE_FILE).writeText("{\"name\":\"compact\"}") },
        { File(it, CaptureFiles.TRACES_FILE).writeText("{\"version\":2}") },
        { File(it, CaptureFiles.SCREEN_FILE).writeText("{") },
        { it.renameTo(File(it.parentFile, "renamed")) },
      )
    for ((index, breakIt) in broken.withIndex()) {
      val side = File(dir, "side$index")
      CaptureFiles.write(side, PROFILE, ProfileCaptures(screen(), listOf(trace("open"))))
      breakIt(File(side, PROFILE.name))

      assertThrows("case $index", IllegalArgumentException::class.java) { CaptureFiles.read(side) }
    }
  }

  private fun screen(): CaptureResult =
    CaptureResult(
      2f,
      CaptureConditions(360, 640, 1f, CaptureConditions.LayoutDirection.LTR, night = false),
      listOf(
        HintAspect(
          NodeId("0/1"),
          PxRect(0f, 0f, 100f, 40f),
          "view 0/1",
          "Search",
          1,
          25f,
          25f,
          null,
        )
      ),
    )

  private fun trace(name: String) =
    TraceCapture(
      name = name,
      initial = screen(),
      steps =
        listOf(StepCapture(UiAction.Click(UiTarget(text = "Search")), TargetResolution.RESOLVED)),
    )

  private companion object {
    val PROFILE = DisplayProfile("compact", 360, 640, "xhdpi")
  }
}
