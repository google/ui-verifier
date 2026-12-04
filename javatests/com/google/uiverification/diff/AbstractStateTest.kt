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
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.CaptureConditions
import com.google.uiverification.aspect.CaptureNode
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.CaptureWindow
import com.google.uiverification.aspect.DragSpec
import com.google.uiverification.aspect.ImageAspect
import com.google.uiverification.aspect.ImageFingerprint
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.ProfileCaptures
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.ScreenState
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TraceCapture
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.aspect.takenAction
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Checks [ScreenAnalysis] abstract states, action classes, and response keys. */
@RunWith(JUnit4::class)
class AbstractStateTest {

  /**
   * The explorer names a target for an action kind by the action that its target must take, and the
   * runner resolves the step it writes by the step's own: the two rules are one.
   */
  @Test
  fun actionKindTakesTheActionOfTheStepItBuilds() {
    val target = UiTarget(text = "Row")
    for (kind in ActionKind.entries) {
      if (kind == ActionKind.DRAG) continue
      val step = ScreenAnalysis.toAction(kind, target, customText = "x")
      assertThat(kind.takenAction).isEqualTo(step.takenAction())
    }
    assertThat(ActionKind.CLICK.takenAction).isEqualTo(AffordanceAspect.Action.CLICK)
    assertThat(ActionKind.LONG_CLICK.takenAction).isEqualTo(AffordanceAspect.Action.LONG_CLICK)
  }

  @Test
  fun determinismProducesIdenticalHashes() {
    val screen1 = makeListScreen(listOf("Article Alpha", "Article Beta"))
    val screen2 = makeListScreen(listOf("Article Alpha", "Article Beta"))

    val state1 = ScreenAnalysis(screen1).abstractState()
    val state2 = ScreenAnalysis(screen2).abstractState()

    assertThat(state1.hash).isEqualTo(state2.hash)
    assertThat(state1.tokens).isEqualTo(state2.tokens)
    assertThat(state1.totalRows).isEqualTo(2)
  }

  @Test
  fun rowContentVariationMergesIntoSameAbstractState() {
    // List item title differences must merge into the same abstract state hash
    val screenA = makeListScreen(listOf("Article 1", "Article 2"))
    val screenB = makeListScreen(listOf("Different Title", "Another Story"))

    val stateA = ScreenAnalysis(screenA).abstractState()
    val stateB = ScreenAnalysis(screenB).abstractState()

    assertThat(stateA.tokens).isEqualTo(stateB.tokens)
    assertThat(stateA.hash).isEqualTo(stateB.hash)
  }

  @Test
  fun structuralDifferenceInRowSplitsAbstractState() {
    val screenNormal = makeListScreen(listOf("Article 1", "Article 2"))
    val screenWithCheckbox =
      makeListScreen(listOf("Article 1", "Article 2"), addCheckboxToFirst = true)

    val stateNormal = ScreenAnalysis(screenNormal).abstractState()
    val stateModified = ScreenAnalysis(screenWithCheckbox).abstractState()

    assertThat(stateNormal.hash).isNotEqualTo(stateModified.hash)
  }

  @Test
  fun stateIconDifferenceSplitsRowSignature() {
    val fingerprintA = "0".repeat(144)
    val fingerprintB = "f".repeat(144)

    val screenDownloaded = makeListScreen(listOf("Article 1"), iconFingerprint = fingerprintA)
    val screenNotDownloaded = makeListScreen(listOf("Article 1"), iconFingerprint = fingerprintB)

    val analysisA = ScreenAnalysis(screenDownloaded)
    val analysisB = ScreenAnalysis(screenNotDownloaded)

    val sigA = analysisA.rowSignature(analysisA.order.first { it.id.value == "0/1/0" })
    val sigB = analysisB.rowSignature(analysisB.order.first { it.id.value == "0/1/0" })

    assertThat(sigA).isNotEqualTo(sigB)
  }

  @Test
  fun noveltyKeysDetectsControlStateChange() {
    val keys1 = ScreenAnalysis(makeScreenWithField(text = "Hello", focused = false)).noveltyKeys()
    val keys2 = ScreenAnalysis(makeScreenWithField(text = "Hello", focused = true)).noveltyKeys()
    val keys3 = ScreenAnalysis(makeScreenWithField(text = "", focused = true)).noveltyKeys()

    // Only the focus changes: a new control-state key, and the IME action of the focused field.
    val added = (keys2 - keys1).toList()
    assertThat(added).hasSize(2)
    assertThat(added[0]).endsWith(" ime")
    assertThat(added[1]).contains("fTrue filledfilled")
    // Only the fill changes.
    assertThat((keys3 - keys2).first()).contains("filledempty")
  }

  @Test
  fun describeCapturesAddedAndRemovedContent() {
    val screen1 = makeScreenWithHeader("Welcome")
    val screen2 = makeScreenWithHeader("Welcome to Settings")

    val analysis1 = ScreenAnalysis(screen1)
    val analysis2 = ScreenAnalysis(screen2)

    val desc = analysis2.describe(analysis1.abstractState())
    assertThat(desc).isEqualTo("shows \"Welcome to Settings\"; gone \"Welcome\"")
  }

  @Test
  fun rowTitlesStayOutOfTheListContainerToken() {
    // Without any header, the list container's affordance token must not carry the row titles.
    val state = ScreenAnalysis(makeListScreen(listOf("Article 1", "Article 2"))).abstractState()
    for (t in state.tokens) {
      assertThat(t).doesNotContain("Article")
    }
    assertThat(state.tokens.joinToString("\n")).contains("My list")
  }

  @Test
  fun digitsAreMaskedInTheStateHash() {
    val three = ScreenAnalysis(makeScreenWithHeader("3 tabs, 12:05")).abstractState()
    val four = ScreenAnalysis(makeScreenWithHeader("4 tabs, 12:06")).abstractState()
    val other = ScreenAnalysis(makeScreenWithHeader("No tabs")).abstractState()

    assertThat(three.hash).isEqualTo(four.hash)
    assertThat(three.tokens).contains("w0 t:# tabs, #:#")
    assertThat(three.hash).isNotEqualTo(other.hash)
  }

  @Test
  fun editTagsGiveAValueItsOwnFillToken() {
    val screen = makeScreenWithField(text = "!@#$", focused = true)
    val plain = ScreenAnalysis(screen)
    val field = plain.fieldKey(plain.order.first { it.editable })
    val tagged =
      ScreenAnalysis(screen, mapOf(ScreenAnalysis.editTagKey(field, "!@#$") to "special"))

    assertThat(plain.abstractState().tokens).contains("w0 t:<filled>")
    assertThat(tagged.abstractState().tokens).contains("w0 t:<filled:special>")
    assertThat(tagged.abstractState().hash).isNotEqualTo(plain.abstractState().hash)
    // The typed text itself never enters the state.
    assertThat(plain.abstractState().tokens.joinToString()).doesNotContain("!@#$")
    // The response key ignores tags.
    assertThat(tagged.responseKey(listOf("!@#$"))).isEqualTo(plain.responseKey(listOf("!@#$")))
  }

  @Test
  fun responseKeyMasksTheEchoOfTheInput() {
    val a = makeScreenWithField(text = "Alice123", focused = true, label = "Results for Alice123")
    val b = makeScreenWithField(text = "!@#$", focused = true, label = "Results for !@#$")
    val error = makeScreenWithField(text = "!@#$", focused = true, label = "Invalid characters")

    assertThat(ScreenAnalysis(a).responseKey(listOf("Alice123")))
      .isEqualTo(ScreenAnalysis(b).responseKey(listOf("!@#$")))
    assertThat(ScreenAnalysis(error).responseKey(listOf("!@#$")))
      .isNotEqualTo(ScreenAnalysis(b).responseKey(listOf("!@#$")))
    // A typed value is masked only where it stands as a word.
    assertThat(ScreenAnalysis.maskTyped("login a; Banana", listOf("a")))
      .isEqualTo("login \u2039input\u203a; Banana")
    assertThat(ScreenAnalysis.maskTyped("user=!@#$ id=42", listOf("!@#$", "Alice123")))
      .isEqualTo("user=\u2039input\u203a id=#")
  }

  @Test
  fun hintlessFieldKeepsItsActionClassesWhenItsTextChanges() {
    val hello = ScreenAnalysis(makeScreenWithField(text = "Hello", focused = true)).actions()
    val world = ScreenAnalysis(makeScreenWithField(text = "World", focused = true)).actions()

    assertThat(hello.map { it.cls }).isEqualTo(world.map { it.cls })
    assertThat(hello.map { it.cls }.joinToString()).doesNotContain("Hello")
    assertThat(world.map { it.cls }.joinToString()).doesNotContain("World")
  }

  @Test
  fun aClickableControlThatNothingNamesIsListedAsNeverOffered() {
    // An outer card, clickable, with no text of its own; inside it a button that is clickable too
    // and is named by its text. The card cannot be named (its only text acts like it), so the
    // explorer never offers it, and the coverage report says so.
    val window = CaptureWindow(0, PxRect(0f, 0f, 400f, 800f), null, null)
    val card = PxRect(0f, 0f, 400f, 200f)
    val button = PxRect(16f, 16f, 384f, 184f)
    val nodes =
      listOf(
        CaptureNode(NodeId("0"), null, PxRect(0f, 0f, 400f, 800f)),
        CaptureNode(NodeId("0/1"), NodeId("0"), card),
        CaptureNode(NodeId("0/1/0"), NodeId("0/1"), button),
      )
    val click = setOf(AffordanceAspect.Action.CLICK)
    val aspects =
      listOf(
        AffordanceAspect(NodeId("0/1"), card, "p", click, true, null),
        AffordanceAspect(NodeId("0/1/0"), button, "p", click, true, null),
        TextAspect(NodeId("0/1/0"), button, "p", "Inner", 1, 100f, 100f, null),
      )
    val screen =
      CaptureResult(
        density = 1f,
        conditions = CaptureConditions(360, 640, 1f, CaptureConditions.LayoutDirection.LTR, false),
        state = ScreenState(aspects = aspects, nodes = nodes, windows = listOf(window)),
      )
    val analysis = ScreenAnalysis(screen)

    assertThat(analysis.actions().map { it.label }).contains("click 'Inner'")
    assertThat(analysis.unnamedAffordances())
      .containsExactly("click on an unnamed control at [0,0,400,200]")
    val coverage = TraceCoverage.analyze(ProfileCaptures(screen, listOf(TraceCapture("t", screen))))
    assertThat(coverage.notOffered).containsExactly("click on an unnamed control at [0,0,400,200]")
    assertThat(coverage.summary()).contains("Never offered")
    assertThat(coverage.toJson()).contains("not_offered")
  }

  @Test
  fun nestedRowsOfferEachActionOnce() {
    // A row that holds a nested list: both the outer and the inner row are named by the inner text.
    val window = CaptureWindow(0, PxRect(0f, 0f, 400f, 800f), null, null)
    val b = PxRect(0f, 0f, 400f, 100f)
    val nodes =
      listOf(
        CaptureNode(NodeId("0"), null, PxRect(0f, 0f, 400f, 800f)),
        CaptureNode(NodeId("0/1"), NodeId("0"), PxRect(0f, 0f, 400f, 800f), collection = true),
        CaptureNode(NodeId("0/1/0"), NodeId("0/1"), b, collectionItem = true),
        CaptureNode(NodeId("0/1/0/0"), NodeId("0/1/0"), b, collection = true),
        CaptureNode(NodeId("0/1/0/0/0"), NodeId("0/1/0/0"), b, collectionItem = true),
      )
    val aspects = listOf(TextAspect(NodeId("0/1/0/0/0"), b, "p", "Inner", 1, 50f, 50f, null))
    val screen =
      CaptureResult(
        density = 1f,
        conditions = CaptureConditions(360, 640, 1f, CaptureConditions.LayoutDirection.LTR, false),
        state = ScreenState(aspects = aspects, nodes = nodes, windows = listOf(window)),
      )
    // Two reps per class: both rows have the same class, so only the check of the resolved
    // action keeps the inner row's swipe out.
    val offered = ScreenAnalysis(screen).actions(repsPerGroup = 2)

    assertThat(offered.map { it.action }.toSet()).hasSize(offered.size)
    assertThat(offered.count { it.kind == ActionKind.SWIPE_START }).isEqualTo(1)
  }

  @Test
  fun dragIsProbedFromEachRegionOfARowWithASiblingBelow() {
    val offered = ScreenAnalysis(makeListScreen(listOf("Article 1", "Article 2"))).actions()
    val drags = offered.filter { it.kind == ActionKind.DRAG }
    // One row group: the first row is dragged down by 1.25 rows (of the row it acts on) from each
    // candidate anchor of the row: here its only region, the title, which its text names alone, so
    // the drag targets it; the last row has no sibling below.
    assertThat(drags.map { it.action })
      .containsExactly(UiAction.Drag(UiTarget(text = "Article 1"), DragSpec(dyRows = 1.25f)))
    assertThat(drags.single().cls).endsWith(" drag:x40")
    val single = ScreenAnalysis(makeListScreen(listOf("Article 1"))).actions()
    assertThat(single.count { it.kind == ActionKind.DRAG }).isEqualTo(0)
    assertThrows(IllegalArgumentException::class.java) {
      ScreenAnalysis.toAction(ActionKind.DRAG, UiTarget(text = "Article 1"))
    }
    // A drag step of a hand-written trace is classified as a drag, not as a click.
    val cls =
      ScreenAnalysis(makeListScreen(listOf("Article 1", "Article 2")))
        .classifyStep(UiAction.Drag(UiTarget(text = "Article 1"), DragSpec(dyDp = 40f)))
    // Classified by where in the row it starts: the title's center, 40% of the row.
    assertThat(cls).endsWith(" drag:x40")
    assertThat(cls).startsWith("row")
  }

  @Test
  fun eachRowOfAListAboveTheBaseWindowIsItsOwnAction() {
    val commands = listOf("Open", "Save", "Share")
    val inPopup = ScreenAnalysis(makeCommandList(commands, popup = true)).actions()
    val inBase = ScreenAnalysis(makeCommandList(commands, popup = false)).actions()

    // A popup menu: each command is offered, under its own class.
    val popupClicks = inPopup.filter { it.kind == ActionKind.CLICK }
    assertThat(popupClicks.map { it.label })
      .containsExactly("click 'Open'", "click 'Save'", "click 'Share'")
      .inOrder()
    assertThat(popupClicks.map { it.cls }.toSet()).hasSize(3)
    // The same rows in the base window are data rows: one stands for the group.
    assertThat(inBase.count { it.kind == ActionKind.CLICK }).isEqualTo(1)
  }

  /**
   * A list of clickable rows named by [texts], in a popup window above an empty base window when
   * [popup] is true, else in the base window.
   */
  private fun makeCommandList(texts: List<String>, popup: Boolean): CaptureResult {
    val windows = mutableListOf(CaptureWindow(0, PxRect(0f, 0f, 400f, 800f), null, null))
    val nodes = mutableListOf(CaptureNode(NodeId("0"), null, PxRect(0f, 0f, 400f, 800f)))
    val root =
      if (popup) {
        windows.add(CaptureWindow(1, PxRect(200f, 100f, 400f, 400f), null, null))
        nodes.add(CaptureNode(NodeId("w1"), null, PxRect(200f, 100f, 400f, 400f)))
        "w1"
      } else {
        "0"
      }
    val left = if (popup) 200f else 0f
    val list = "$root/0"
    nodes.add(
      CaptureNode(NodeId(list), NodeId(root), PxRect(left, 100f, 400f, 400f), collection = true)
    )
    val aspects = mutableListOf<Aspect>()
    val click = setOf(AffordanceAspect.Action.CLICK)
    for ((i, text) in texts.withIndex()) {
      val b = PxRect(left, 100f + i * 100f, 400f, 200f + i * 100f)
      val row = NodeId("$list/$i")
      nodes.add(CaptureNode(row, NodeId(list), b, collectionItem = true))
      aspects.add(AffordanceAspect(row, b, "p", click, true, null))
      aspects.add(TextAspect(row, b, "p", text, 1, b.bottom, b.bottom, null))
    }
    return CaptureResult(
      density = 1f,
      conditions = CaptureConditions(360, 640, 1f, CaptureConditions.LayoutDirection.LTR, false),
      state = ScreenState(aspects = aspects, nodes = nodes, windows = windows),
    )
  }

  @Test
  fun ellipsizedText_isNamedByItsWholeText_andTheStateKeepsTheDrawnText() {
    val cut = "Hello World He\u2026"
    val whole = "Hello World Hello World"
    val analysis = ScreenAnalysis(makeScreenWithHeader(cut, fullText = whole))
    val header = analysis.order.first { it.id.value == "0/1" }

    assertThat(analysis.selectors(header)).contains(UiTarget(text = whole))
    assertThat(analysis.selectors(header)).doesNotContain(UiTarget(text = cut))
    assertThat(analysis.resolve(UiTarget(text = whole))?.id).isEqualTo(header.id)
    assertThat(analysis.resolve(UiTarget(text = cut))?.id).isEqualTo(header.id)
    assertThat(analysis.abstractState().hash)
      .isEqualTo(ScreenAnalysis(makeScreenWithHeader(cut)).abstractState().hash)
  }

  private fun makeScreenWithHeader(headerText: String, fullText: String? = null): CaptureResult {
    val window = CaptureWindow(0, PxRect(0f, 0f, 400f, 800f), null, null)
    val rootId = NodeId("0")
    val headerId = NodeId("0/1")
    val nodes =
      listOf(
        CaptureNode(rootId, null, PxRect(0f, 0f, 400f, 800f)),
        CaptureNode(headerId, rootId, PxRect(0f, 0f, 400f, 60f)),
      )
    val aspects =
      listOf(
        TextAspect(
          headerId,
          PxRect(0f, 0f, 400f, 60f),
          "p",
          headerText,
          1,
          30f,
          30f,
          null,
          ellipsized = fullText != null,
          fullText = fullText,
        )
      )
    return CaptureResult(
      density = 1f,
      conditions = CaptureConditions(360, 640, 1f, CaptureConditions.LayoutDirection.LTR, false),
      state = ScreenState(aspects = aspects, nodes = nodes, windows = listOf(window)),
    )
  }

  private fun makeScreenWithField(
    text: String,
    focused: Boolean,
    label: String? = null,
  ): CaptureResult {
    val window = CaptureWindow(0, PxRect(0f, 0f, 400f, 800f), null, null)
    val rootId = NodeId("0")
    val fieldId = NodeId("0/1")
    val labelId = NodeId("0/2")
    val nodes =
      mutableListOf(
        CaptureNode(rootId, null, PxRect(0f, 0f, 400f, 800f)),
        CaptureNode(fieldId, rootId, PxRect(10f, 10f, 300f, 60f)),
      )
    val aspects = mutableListOf<Aspect>()
    if (label != null) {
      nodes.add(CaptureNode(labelId, rootId, PxRect(10f, 100f, 300f, 140f)))
      aspects.add(
        TextAspect(labelId, PxRect(10f, 100f, 300f, 140f), "p", label, 1, 120f, 120f, null)
      )
    }
    aspects.add(
      AffordanceAspect(
        fieldId,
        PxRect(10f, 10f, 300f, 60f),
        "aff",
        setOf(AffordanceAspect.Action.CLICK, AffordanceAspect.Action.EDIT),
        enabled = true,
        checked = null,
        focused = focused,
      )
    )
    if (text.isNotEmpty()) {
      aspects.add(TextAspect(fieldId, PxRect(10f, 10f, 300f, 60f), "p", text, 1, 30f, 30f, null))
    }
    return CaptureResult(
      density = 1f,
      conditions = CaptureConditions(360, 640, 1f, CaptureConditions.LayoutDirection.LTR, false),
      state = ScreenState(aspects = aspects, nodes = nodes, windows = listOf(window)),
    )
  }

  private fun makeListScreen(
    titles: List<String>,
    addCheckboxToFirst: Boolean = false,
    iconFingerprint: String? = null,
  ): CaptureResult {
    val window = CaptureWindow(0, PxRect(0f, 0f, 400f, 800f), null, null)
    val rootId = NodeId("0")
    val listId = NodeId("0/1")

    val nodes = mutableListOf<CaptureNode>()
    nodes.add(CaptureNode(rootId, null, PxRect(0f, 0f, 400f, 800f)))
    nodes.add(CaptureNode(listId, rootId, PxRect(0f, 0f, 400f, 800f), collection = true))

    val aspects = mutableListOf<Aspect>()
    aspects.add(
      AffordanceAspect(
        listId,
        PxRect(0f, 0f, 400f, 800f),
        "list_aff",
        setOf(AffordanceAspect.Action.SCROLL),
        enabled = true,
        checked = null,
      )
    )
    val headerId = NodeId("0/1/header")
    nodes.add(CaptureNode(headerId, listId, PxRect(0f, 0f, 400f, 50f)))
    aspects.add(
      TextAspect(headerId, PxRect(0f, 0f, 400f, 50f), "header_1", "My list", 1, 25f, 25f, null)
    )

    for ((i, title) in titles.withIndex()) {
      val rowId = NodeId("0/1/$i")
      val textId = NodeId("0/1/$i/0")
      val y = i * 80f
      nodes.add(CaptureNode(rowId, listId, PxRect(0f, y, 400f, y + 80f), collectionItem = true))
      nodes.add(CaptureNode(textId, rowId, PxRect(10f, y + 10f, 300f, y + 50f)))

      aspects.add(
        AffordanceAspect(
          rowId,
          PxRect(0f, y, 400f, y + 80f),
          "row_aff",
          setOf(AffordanceAspect.Action.CLICK),
          enabled = true,
          checked = null,
        )
      )
      aspects.add(
        TextAspect(
          textId,
          PxRect(10f, y + 10f, 300f, y + 50f),
          "p",
          title,
          1,
          y + 30f,
          y + 30f,
          null,
        )
      )

      if (i == 0 && addCheckboxToFirst) {
        val chkId = NodeId("0/1/$i/1")
        nodes.add(CaptureNode(chkId, rowId, PxRect(310f, y + 10f, 350f, y + 50f)))
        aspects.add(
          AffordanceAspect(
            chkId,
            PxRect(310f, y + 10f, 350f, y + 50f),
            "chk_aff",
            setOf(AffordanceAspect.Action.CLICK),
            enabled = true,
            checked = false,
          )
        )
      }

      if (iconFingerprint != null) {
        val iconId = NodeId("0/1/$i/icon")
        nodes.add(CaptureNode(iconId, rowId, PxRect(360f, y + 10f, 390f, y + 50f)))
        aspects.add(
          ImageAspect(
            iconId,
            PxRect(360f, y + 10f, 390f, y + 50f),
            "icon",
            ImageFingerprint(iconFingerprint),
          )
        )
      }
    }

    return CaptureResult(
      density = 1f,
      conditions = CaptureConditions(360, 640, 1f, CaptureConditions.LayoutDirection.LTR, false),
      state = ScreenState(aspects = aspects, nodes = nodes, windows = listOf(window)),
    )
  }
}
