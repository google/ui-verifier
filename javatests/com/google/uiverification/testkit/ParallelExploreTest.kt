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

import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.LegacyNondeterminism
import com.google.uiverification.aspect.TraceShard
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.aspect.VaryingFact
import com.google.uiverification.aspect.VaryingScreen
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Tests of the files that the shards of a parallel explore capture share ([ParallelExplore]). */
@RunWith(JUnit4::class)
class ParallelExploreTest {

  @get:Rule val folder = TemporaryFolder()

  private val dir: File
    get() = folder.root

  @Test
  fun planAndPartsRoundTripAndMergeInSuiteOrder() {
    val shard0 = ParallelExplore(dir, TraceShard(0, 2), "run-1")
    val shard1 = ParallelExplore(dir, TraceShard(1, 2), "run-1")
    val plan =
      ParallelExplore.Plan(
        listOf(UiTrace("auto_00", listOf(UiAction.Click(UiTarget(text = "Save"))))),
        mapOf("auto_00" to listOf("x")),
        mapOf("Alice" to "valid"),
      )
    shard0.writePlan(plan)
    val read = shard1.awaitPlan()
    assertThat(read.generated).isEqualTo(plan.generated)
    assertThat(read.expected).isEqualTo(plan.expected)
    assertThat(read.editTags).isEqualTo(plan.editTags)

    // Shard 1 replayed b, shard 0 replayed a and c: merged in the suite's order a, b, c.
    shard1.writePart(
      "explore",
      ParallelExplore.Part(
        emptyList(),
        listOf(TraceValidation("b", null, listOf(1))),
        LegacyNondeterminism(
          listOf(VaryingFact("b", 0, false, "intent", 0, null, bothPresent = false)),
          emptyList(),
        ),
      ),
    )
    shard0.writePart(
      "explore",
      ParallelExplore.Part(
        emptyList(),
        listOf(TraceValidation("c", 2, emptyList()), TraceValidation("a", null, emptyList())),
        LegacyNondeterminism(
          listOf(VaryingFact("c", 1, true, "rows", 0, listOf("x", null), bothPresent = true)),
          listOf(VaryingScreen("a", -1, 3)),
        ),
      ),
    )
    val (traces, validations, nondeterminism) =
      ParallelExplore.merge(shard0.awaitParts("explore"), listOf("a", "b", "c"))

    assertThat(traces).isEmpty()
    assertThat(validations.map { it.name }).containsExactly("a", "b", "c").inOrder()
    assertThat(validations[1].mismatchedSteps).containsExactly(1)
    assertThat(validations[2].unresolvedStep).isEqualTo(2)
    assertThat(nondeterminism.facts.map { it.trace }).containsExactly("b", "c").inOrder()
    assertThat(nondeterminism.facts[1].template).containsExactly("x", null).inOrder()
    assertThat(nondeterminism.screens).containsExactly(VaryingScreen("a", -1, 3))
  }

  @Test
  fun filesOfAnotherRunAreNeverRead() {
    ParallelExplore(dir, TraceShard(0, 2), "old-run").writeDone("replay")
    val current = ParallelExplore(dir, TraceShard(1, 2), "new-run")
    val failure = AtomicReference<Throwable?>(null)
    val waiter =
      Thread {
          try {
            current.awaitDone("replay")
          } catch (t: Throwable) {
            failure.set(t)
          }
        }
        .apply { isDaemon = true }
    waiter.start()
    try {
      waiter.join(STILL_WAITING_MS)
      assertThat(waiter.isAlive).isTrue()
      ParallelExplore(dir, TraceShard(0, 2), "new-run").writeDone("replay")
      waiter.join(DONE_TIMEOUT_MS)
      assertThat(waiter.isAlive).isFalse()
      assertThat(failure.get()).isNull()
    } finally {
      waiter.interrupt()
    }
  }

  @Test
  fun removePartsKeepsTheDoneFiles() {
    val shard0 = ParallelExplore(dir, TraceShard(0, 2), "run-1")
    shard0.writePlan(ParallelExplore.Plan(emptyList(), emptyMap(), emptyMap()))
    shard0.writePart(
      "explore",
      ParallelExplore.Part(emptyList(), emptyList(), LegacyNondeterminism()),
    )
    shard0.writeDone("explore")
    shard0.removeParts("explore")
    val left = File(dir, ParallelExplore.DIR).list().orEmpty().filter { !it.contains(".tmp") }
    assertThat(left).containsExactly("explore_done.json")
  }

  @Test
  fun aShardedExploreCaptureWithoutARunTokenSharesNoFiles() {
    assertThat(VerifierCapture.parallelRun(null)).isNull()
    assertThat(VerifierCapture.parallelRun(" ")).isNull()
    assertThat(VerifierCapture.parallelRun(" t ")).isEqualTo("t")
  }

  private companion object {
    const val STILL_WAITING_MS = 1_500L
    const val DONE_TIMEOUT_MS = 5_000L
  }
}
