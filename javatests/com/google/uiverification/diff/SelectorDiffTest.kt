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
import com.google.uiverification.aspect.AffordanceAspect
import com.google.uiverification.aspect.CaptureNode
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.ScreenState
import com.google.uiverification.aspect.SelectorEntry
import com.google.uiverification.aspect.SelectorSnapshot
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class SelectorDiffTest {

  private val bounds = PxRect(0f, 0f, 100f, 50f)
  private val otherBounds = PxRect(200f, 200f, 300f, 250f)
  private val config = DiffConfig()

  @Test
  fun viewIdMatchesTestTag() {
    val legacy = screenWithEntry("0/1", "login_btn", SelectorEntry.Kind.VIEW_ID, bounds = bounds)
    val migrated = screenWithEntry("c/1", "login_btn", SelectorEntry.Kind.TEST_TAG, bounds = bounds)
    val res = SelectorDiff.compare(legacy, migrated, config, emptyList())
    assertThat(res.findings).hasSize(1)
    val check = res.findings.single().checks.single()
    assertThat(check.dimension).isEqualTo(SelectorDiff.FOUND)
    assertThat(check.verdict).isEqualTo(Verdict.MATCHED)
  }

  @Test
  fun viewIdMatchesPackagedTestTag() {
    val legacy = screenWithEntry("0/1", "login_btn", SelectorEntry.Kind.VIEW_ID, bounds = bounds)
    val migrated =
      screenWithEntry(
        "c/1",
        "com.example.app:id/login_btn",
        SelectorEntry.Kind.TEST_TAG,
        bounds = bounds,
      )
    val res = SelectorDiff.compare(legacy, migrated, config, emptyList())
    assertThat(res.findings).hasSize(1)
    assertThat(res.findings.single().checks.single().dimension).isEqualTo(SelectorDiff.FOUND)
  }

  @Test
  fun caseDiffersIsMissing() {
    val legacy = screenWithEntry("0/1", "login_btn", SelectorEntry.Kind.VIEW_ID, bounds = bounds)
    val migrated = screenWithEntry("c/1", "Login_Btn", SelectorEntry.Kind.TEST_TAG, bounds = bounds)
    val res = SelectorDiff.compare(legacy, migrated, config, emptyList())
    assertThat(res.findings).hasSize(1)
    val check = res.findings.single().checks.single()
    assertThat(check.dimension).isEqualTo(SelectorDiff.MISSING)
    assertThat(check.verdict).isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun ambiguous() {
    val legacy = screenWithEntry("0/1", "item", SelectorEntry.Kind.VIEW_ID, bounds = bounds)
    val migrated =
      ScreenState(
        aspects = emptyList(),
        nodes =
          listOf(
            CaptureNode(NodeId("c/1"), null, bounds),
            CaptureNode(NodeId("c/2"), null, otherBounds),
          ),
        selectors =
          SelectorSnapshot(
            listOf(
              SelectorEntry(
                NodeId("c/1"),
                "item",
                SelectorEntry.Kind.TEST_TAG,
                asResourceId = false,
              ),
              SelectorEntry(
                NodeId("c/2"),
                "item",
                SelectorEntry.Kind.TEST_TAG,
                asResourceId = false,
              ),
            )
          ),
      )
    val res = SelectorDiff.compare(legacy, migrated, config, emptyList())
    // The legacy item pairs with the candidate at its place; the second one is the surplus that a
    // test finding the legacy item by its id would also find.
    assertThat(res.findings.map { it.checks.single().dimension })
      .containsExactly(SelectorDiff.FOUND, SelectorDiff.AMBIGUOUS)
      .inOrder()
    val surplus = res.findings[1]
    assertThat(surplus.legacy).isNull()
    assertThat(surplus.migrated?.nodeId).isEqualTo(NodeId("c/2"))
    assertThat(surplus.verdict).isEqualTo(Verdict.UNMATCHED)
  }

  /**
   * A row id that every legacy list row repeats is reproduced by a test tag on every migrated row:
   * each row's id pairs with its own row's tag, and nothing is ambiguous. Before, each of the N
   * legacy entries saw all N candidates and was reported AMBIGUOUS.
   */
  @Test
  fun repeatedRowIds_pairRowByRow() {
    val legacy = rows("0", "title", SelectorEntry.Kind.VIEW_ID, count = 3)
    val migrated = rows("c", "title", SelectorEntry.Kind.TEST_TAG, count = 3)
    val res = SelectorDiff.compare(legacy, migrated, config, emptyList())
    assertThat(res.findings).hasSize(3)
    for ((i, finding) in res.findings.withIndex()) {
      assertThat(finding.checks.single().dimension).isEqualTo(SelectorDiff.FOUND)
      assertThat(finding.legacy?.nodeId).isEqualTo(NodeId("0/$i"))
      assertThat(finding.migrated?.nodeId).isEqualTo(NodeId("c/$i"))
    }
  }

  /** The same rows, moved down by one row height on the migrated side: every pair is moved. */
  @Test
  fun repeatedRowIds_shiftedRows_pairEachRowWithItself() {
    val legacy = rows("0", "title", SelectorEntry.Kind.VIEW_ID, count = 3)
    val migrated = rows("c", "title", SelectorEntry.Kind.TEST_TAG, count = 3, top = ROW_HEIGHT)
    val res = SelectorDiff.compare(legacy, migrated, config, emptyList())
    assertThat(res.findings).hasSize(3)
    for ((i, finding) in res.findings.withIndex()) {
      assertThat(finding.checks.single().dimension).isEqualTo(SelectorDiff.MOVED)
      assertThat(finding.migrated?.nodeId).isEqualTo(NodeId("c/$i"))
    }
  }

  /** Mutant: the migrated list drops the tag from its last row, which is missing; no other row. */
  @Test
  fun repeatedRowIds_oneRowWithoutTheTag_isMissing() {
    val legacy = rows("0", "title", SelectorEntry.Kind.VIEW_ID, count = 3)
    val migrated = rows("c", "title", SelectorEntry.Kind.TEST_TAG, count = 2)
    val res = SelectorDiff.compare(legacy, migrated, config, emptyList())
    assertThat(res.findings.map { it.checks.single().dimension })
      .containsExactly(SelectorDiff.FOUND, SelectorDiff.FOUND, SelectorDiff.MISSING)
      .inOrder()
    assertThat(res.findings[2].legacy?.nodeId).isEqualTo(NodeId("0/2"))
    assertThat(res.findings[2].verdict).isEqualTo(Verdict.UNMATCHED)
  }

  /**
   * Mutant: one migrated row more answers to the id than legacy rows: the extra one is ambiguous.
   */
  @Test
  fun repeatedRowIds_oneMoreMigratedRow_isAmbiguous() {
    val legacy = rows("0", "title", SelectorEntry.Kind.VIEW_ID, count = 2)
    val migrated = rows("c", "title", SelectorEntry.Kind.TEST_TAG, count = 3)
    val res = SelectorDiff.compare(legacy, migrated, config, emptyList())
    assertThat(res.findings.map { it.checks.single().dimension })
      .containsExactly(SelectorDiff.FOUND, SelectorDiff.FOUND, SelectorDiff.AMBIGUOUS)
      .inOrder()
    assertThat(res.findings[2].migrated?.nodeId).isEqualTo(NodeId("c/2"))
  }

  /**
   * Accessibility pairs decide before positions: with the migrated rows in the reverse order at the
   * same places, rows paired by their stops are found with their partners even though each is at
   * another row's place.
   */
  @Test
  fun repeatedRowIds_followAccessibilityPairs() {
    val legacy = rows("0", "title", SelectorEntry.Kind.VIEW_ID, count = 2)
    val migrated = rows("c", "title", SelectorEntry.Kind.TEST_TAG, count = 2)
    val a11yPairs = listOf(NodeId("0/0") to NodeId("c/1"), NodeId("0/1") to NodeId("c/0"))
    val res = SelectorDiff.compare(legacy, migrated, config, a11yPairs)
    assertThat(res.findings.map { it.checks.single().dimension })
      .containsExactly(SelectorDiff.FOUND, SelectorDiff.FOUND)
    assertThat(res.findings.map { it.migrated?.nodeId })
      .containsExactly(NodeId("c/1"), NodeId("c/0"))
      .inOrder()
  }

  @Test
  fun movedToOtherElement() {
    val legacy = screenWithEntry("0/1", "login_btn", SelectorEntry.Kind.VIEW_ID, bounds = bounds)
    val migrated =
      screenWithEntry("c/1", "login_btn", SelectorEntry.Kind.TEST_TAG, bounds = otherBounds)
    val res = SelectorDiff.compare(legacy, migrated, config, emptyList())
    assertThat(res.findings).hasSize(1)
    val check = res.findings.single().checks.single()
    assertThat(check.dimension).isEqualTo(SelectorDiff.MOVED)
    assertThat(check.verdict).isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun uiAutomatorRequiresResourceIdFlag() {
    val uiConfig = config.copy(testSelectorsUiAutomator = true)
    val legacy = screenWithEntry("0/1", "btn", SelectorEntry.Kind.VIEW_ID, bounds = bounds)

    val withoutFlag =
      screenWithEntry(
        "c/1",
        "btn",
        SelectorEntry.Kind.TEST_TAG,
        asResourceId = false,
        bounds = bounds,
      )
    val res1 = SelectorDiff.compare(legacy, withoutFlag, uiConfig, emptyList())
    assertThat(res1.findings.single().checks.single().dimension).isEqualTo(SelectorDiff.MISSING)

    val withFlag =
      screenWithEntry(
        "c/1",
        "btn",
        SelectorEntry.Kind.TEST_TAG,
        asResourceId = true,
        bounds = bounds,
      )
    val res2 = SelectorDiff.compare(legacy, withFlag, uiConfig, emptyList())
    assertThat(res2.findings.single().checks.single().dimension).isEqualTo(SelectorDiff.FOUND)
  }

  @Test
  fun defaultUniverseSkipsPureContainers() {
    // Pure container: no affordance, no text, no a11y stop
    val pureContainerState =
      ScreenState(
        aspects = emptyList(),
        nodes = listOf(CaptureNode(NodeId("0/1"), null, bounds)),
        selectors =
          SelectorSnapshot(
            listOf(SelectorEntry(NodeId("0/1"), "container", SelectorEntry.Kind.VIEW_ID, true))
          ),
      )
    val migrated =
      ScreenState(
        aspects = emptyList(),
        nodes = emptyList(),
        selectors = SelectorSnapshot(emptyList()),
      )
    val res = SelectorDiff.compare(pureContainerState, migrated, config, emptyList())
    assertThat(res.findings).isEmpty()
  }

  @Test
  fun idsFileRestrictsUniverse() {
    val idsConfig = config.copy(testSelectorIds = setOf("wanted"))
    val legacy =
      ScreenState(
        aspects =
          listOf(
            AffordanceAspect(
              NodeId("0/1"),
              bounds,
              "view 0/1",
              emptySet(),
              enabled = true,
              checked = null,
            ),
            AffordanceAspect(
              NodeId("0/2"),
              bounds,
              "view 0/2",
              emptySet(),
              enabled = true,
              checked = null,
            ),
          ),
        nodes =
          listOf(
            CaptureNode(NodeId("0/1"), null, bounds),
            CaptureNode(NodeId("0/2"), null, bounds),
          ),
        selectors =
          SelectorSnapshot(
            listOf(
              SelectorEntry(NodeId("0/1"), "unwanted", SelectorEntry.Kind.VIEW_ID, true),
              SelectorEntry(NodeId("0/2"), "wanted", SelectorEntry.Kind.VIEW_ID, true),
            )
          ),
      )
    val migrated =
      ScreenState(
        aspects = emptyList(),
        nodes = emptyList(),
        selectors = SelectorSnapshot(emptyList()),
      )
    val res = SelectorDiff.compare(legacy, migrated, idsConfig, emptyList())
    assertThat(res.findings).hasSize(1)
    assertThat(res.findings.single().checks.single().legacy).isEqualTo("\"wanted\"")
    val legacyAspect = res.findings.single().legacy as SelectorDiff.SelectorAspect
    assertThat(legacyAspect.isCandidate).isFalse()
  }

  @Test
  fun strictModeRequiresTestSelectorIds() {
    val strictConfig = DiffConfig(testSelectors = DiffConfig.Mode.STRICT, testSelectorIds = null)
    val legacy = screenWithEntry("0/1", "btn", SelectorEntry.Kind.VIEW_ID, bounds = bounds)
    val migrated = screenWithEntry("c/1", "btn", SelectorEntry.Kind.TEST_TAG, bounds = bounds)
    val res = SelectorDiff.compare(legacy, migrated, strictConfig, emptyList())
    assertThat(res.screenChecks).hasSize(1)
    val check = res.screenChecks.single()
    assertThat(check.verdict).isEqualTo(Verdict.UNVERIFIED)
    assertThat(check.dimension).isEqualTo("test selector ids required")
  }

  @Test
  fun reportModeWithoutIdsFileLabelsCandidates() {
    val legacy = screenWithEntry("0/1", "btn", SelectorEntry.Kind.VIEW_ID, bounds = bounds)
    val migrated = screenWithEntry("c/1", "btn", SelectorEntry.Kind.TEST_TAG, bounds = bounds)
    val res = SelectorDiff.compare(legacy, migrated, config, emptyList())
    assertThat(res.findings).hasSize(1)
    val legacyAspect = res.findings.single().legacy as SelectorDiff.SelectorAspect
    assertThat(legacyAspect.isCandidate).isTrue()
  }

  /** A screen of [count] rows of [ROW_HEIGHT] from [top], each with the selector [name]. */
  private fun rows(
    prefix: String,
    name: String,
    kind: SelectorEntry.Kind,
    count: Int,
    top: Float = 0f,
  ): ScreenState {
    val aspects = ArrayList<AffordanceAspect>()
    val nodes = ArrayList<CaptureNode>()
    val entries = ArrayList<SelectorEntry>()
    for (i in 0 until count) {
      val nodeId = NodeId("$prefix/$i")
      val rowBounds = PxRect(0f, top + i * ROW_HEIGHT, 100f, top + (i + 1) * ROW_HEIGHT)
      aspects.add(
        AffordanceAspect(nodeId, rowBounds, "row $i", emptySet(), enabled = true, checked = null)
      )
      nodes.add(CaptureNode(nodeId, null, rowBounds))
      entries.add(SelectorEntry(nodeId, name, kind, true))
    }
    return ScreenState(aspects = aspects, nodes = nodes, selectors = SelectorSnapshot(entries))
  }

  private fun screenWithEntry(
    id: String,
    name: String,
    kind: SelectorEntry.Kind,
    asResourceId: Boolean = true,
    bounds: PxRect,
  ): ScreenState {
    val nodeId = NodeId(id)
    return ScreenState(
      aspects =
        listOf(
          AffordanceAspect(
            nodeId,
            bounds,
            "provenance $id",
            emptySet(),
            enabled = true,
            checked = null,
          )
        ),
      nodes = listOf(CaptureNode(nodeId, null, bounds)),
      selectors = SelectorSnapshot(listOf(SelectorEntry(nodeId, name, kind, asResourceId))),
    )
  }

  private companion object {
    const val ROW_HEIGHT = 50f
  }
}
