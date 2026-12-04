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
import com.google.uiverification.aspect.AffordanceAspect
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.CaptureConditions
import com.google.uiverification.aspect.CaptureNode
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.CaptureWindow
import com.google.uiverification.aspect.DragOrigin
import com.google.uiverification.aspect.DragSpec
import com.google.uiverification.aspect.Fact
import com.google.uiverification.aspect.GateFacts
import com.google.uiverification.aspect.GateRoot
import com.google.uiverification.aspect.HintAspect
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.ScreenState
import com.google.uiverification.aspect.StepCapture
import com.google.uiverification.aspect.TargetResolution
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TraceCapture
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.diff.EditValueDictionary
import com.google.uiverification.diff.ScreenAnalysis
import java.util.Collections
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Exploration and synthesis on small fake apps, without Android: each fake turns an action list
 * into screens, as [TraceExplorer.exploreWith] needs.
 */
@RunWith(AndroidJUnit4::class)
class AutoTraceGenerationTest {

  /** A form validated on submit: usernames must be letters and digits. */
  private class FormApp(
    private val fields: List<String>,
    private val immediateError: Boolean = false,
    private val enableWhenFilled: Boolean = false,
  ) {
    var runs = 0

    fun screen(values: Map<String, String>, focus: String?, error: String?): CaptureResult {
      val nodes = mutableListOf(CaptureNode(NodeId("0"), null, PxRect(0f, 0f, 400f, 800f)))
      val aspects = mutableListOf<Aspect>()
      var y = 10f
      for ((i, f) in fields.withIndex()) {
        val id = NodeId("0/$i")
        val b = PxRect(10f, y, 390f, y + 50f)
        nodes.add(CaptureNode(id, NodeId("0"), b))
        aspects.add(HintAspect(id, b, "p", f, 1, y + 30f, y + 30f, null))
        val v = values[f].orEmpty()
        if (v.isNotEmpty()) {
          val shown =
            if (f == "Password") ScreenAnalysis.PASSWORD_MASK.toString().repeat(v.length) else v
          aspects.add(TextAspect(id, b, "p", shown, 1, y + 30f, y + 30f, null))
        }
        aspects.add(
          AffordanceAspect(
            id,
            b,
            "p",
            setOf(AffordanceAspect.Action.CLICK, AffordanceAspect.Action.EDIT),
            enabled = true,
            checked = null,
            focused = focus == f,
          )
        )
        y += 60f
      }
      val button = NodeId("0/${fields.size}")
      val bb = PxRect(10f, y, 390f, y + 50f)
      nodes.add(CaptureNode(button, NodeId("0"), bb))
      aspects.add(TextAspect(button, bb, "p", "Log in", 1, y + 30f, y + 30f, null))
      val enabled = !enableWhenFilled || fields.all { !values[it].isNullOrEmpty() }
      aspects.add(
        AffordanceAspect(button, bb, "p", setOf(AffordanceAspect.Action.CLICK), enabled, null)
      )
      if (error != null) {
        val e = NodeId("0/${fields.size + 1}")
        val eb = PxRect(10f, y + 60f, 390f, y + 100f)
        nodes.add(CaptureNode(e, NodeId("0"), eb))
        aspects.add(TextAspect(e, eb, "p", error, 1, y + 80f, y + 80f, null))
      }
      return capture(nodes, aspects)
    }

    private fun invalid(v: String) = v.any { !it.isLetterOrDigit() }

    fun run(name: String, actions: List<UiAction>): TraceCapture {
      runs++
      val values = LinkedHashMap<String, String>()
      var focus: String? = null
      var error: String? = null
      val steps = mutableListOf<StepCapture>()
      for (a in actions) {
        var effects = emptyList<Fact>()
        when (a) {
          is UiAction.SetText -> {
            val f = a.target.hint
            if (f == null || f !in fields) {
              steps.add(StepCapture(a, TargetResolution.UNRESOLVED))
              break
            }
            values[f] = a.text
            focus = f
            if (immediateError) error = if (invalid(a.text)) "Invalid characters" else null
          }
          is UiAction.Click -> {
            val disabled = enableWhenFilled && fields.any { values[it].isNullOrEmpty() }
            when {
              a.target.text == "Log in" && disabled -> {
                // A disabled button does nothing.
              }
              a.target.text == "Log in" -> {
                val username = values[fields[0]].orEmpty()
                error =
                  when {
                    fields.any { values[it].isNullOrEmpty() } -> "Required"
                    invalid(username) -> "Invalid characters"
                    else -> null
                  }
                if (error == null) effects = listOf(Fact("intent", "login $username"))
              }
              a.target.hint in fields -> {
                focus = a.target.hint
              }
              else -> {
                steps.add(StepCapture(a, TargetResolution.UNRESOLVED))
                break
              }
            }
          }
          is UiAction.PerformImeAction -> {
            val i = fields.indexOf(a.target.hint)
            focus = if (i + 1 < fields.size) fields[i + 1] else focus
          }
          is UiAction.PressBack -> effects = listOf(Fact("activity.finished", "back"))
          else -> {
            steps.add(StepCapture(a, TargetResolution.UNRESOLVED))
            break
          }
        }
        steps.add(
          StepCapture(
            a,
            TargetResolution.RESOLVED,
            settled = screen(values, focus, error),
            sideEffects = effects,
          )
        )
      }
      return TraceCapture(name, screen(emptyMap(), null, null), steps = steps)
    }

    fun suite(probes: List<Pair<String, List<UiAction>>>): List<TraceCapture> =
      probes.map { (n, a) ->
        run(n, a)
      }
  }

  /** A search field above a list of fruits, filtered as the user types. */
  private class SearchApp {
    val items = listOf("Apple", "Banana", "Cherry", "Grape", "Mango", "Peach")

    fun screen(query: String?): CaptureResult {
      val nodes = mutableListOf(CaptureNode(NodeId("0"), null, PxRect(0f, 0f, 400f, 800f)))
      val aspects = mutableListOf<Aspect>()
      val field = NodeId("0/0")
      val fb = PxRect(10f, 10f, 390f, 60f)
      nodes.add(CaptureNode(field, NodeId("0"), fb))
      aspects.add(HintAspect(field, fb, "p", "Search", 1, 40f, 40f, null))
      if (!query.isNullOrEmpty()) aspects.add(TextAspect(field, fb, "p", query, 1, 40f, 40f, null))
      aspects.add(
        AffordanceAspect(
          field,
          fb,
          "p",
          setOf(AffordanceAspect.Action.CLICK, AffordanceAspect.Action.EDIT),
          true,
          null,
          focused = query != null,
        )
      )
      val list = NodeId("0/1")
      nodes.add(CaptureNode(list, NodeId("0"), PxRect(0f, 70f, 400f, 800f), collection = true))
      aspects.add(
        AffordanceAspect(
          list,
          PxRect(0f, 70f, 400f, 800f),
          "p",
          setOf(AffordanceAspect.Action.SCROLL),
          true,
          null,
        )
      )
      val q = query.orEmpty().trim()
      var y = 70f
      for ((i, item) in
        items.filter { q.isEmpty() || it.contains(q, ignoreCase = true) }.withIndex()) {
        val row = NodeId("0/1/$i")
        val rb = PxRect(0f, y, 400f, y + 50f)
        nodes.add(CaptureNode(row, list, rb, collectionItem = true))
        aspects.add(TextAspect(row, rb, "p", item, 1, y + 30f, y + 30f, null))
        aspects.add(
          AffordanceAspect(row, rb, "p", setOf(AffordanceAspect.Action.CLICK), true, null)
        )
        y += 50f
      }
      return capture(nodes, aspects)
    }

    fun suite(probes: List<Pair<String, List<UiAction>>>): List<TraceCapture> {
      val out = mutableListOf<TraceCapture>()
      for ((name, actions) in probes) {
        var query: String? = null
        val steps = mutableListOf<StepCapture>()
        for (a in actions) {
          var effects = emptyList<Fact>()
          when (a) {
            is UiAction.SetText -> query = a.text
            is UiAction.Click ->
              if (a.target.hint == "Search") {
                query = query ?: ""
              } else {
                effects = listOf(Fact("intent", "open ${a.target.text}"))
              }
            is UiAction.PressBack -> effects = listOf(Fact("activity.finished", "back"))
            else -> {}
          }
          steps.add(
            StepCapture(
              a,
              TargetResolution.RESOLVED,
              settled = screen(query),
              sideEffects = effects,
            )
          )
        }
        out.add(TraceCapture(name, screen(null), steps = steps))
      }
      return out
    }
  }

  @Test
  fun invalidValueOfASingleFieldFormIsKeptByItsSubmitResponse() {
    val app = FormApp(listOf("Username"))
    val result =
      TraceExplorer.exploreWith(app.screen(emptyMap(), null, null), emptyList()) { app.suite(it) }

    val special = decision(result, "Username", EditValueDictionary.SPECIAL)
    assertThat(special.kept).isTrue()
    assertThat(special.reason).isEqualTo("differs after click 'Log in'")
    // Values the app answers like the valid one are dropped: no response class, no edge.
    val digits = decision(result, "Username", EditValueDictionary.DIGITS)
    assertThat(digits.kept).isFalse()
    assertThat(digits.reason).startsWith("same response as \"Alice123\"")
    assertThat(result.editTags.values).contains("special")
    assertThat(result.replayMismatches).isEmpty()
    // The traces reach the validation error with the invalid value.
    val synthesized =
      TraceSynthesizer.cover(result, options = SynthesisOptions(SynthesisMode.EDGES))
    var reachesError = false
    for (t in synthesized.chained) {
      val texts = t.actions.filterIsInstance<UiAction.SetText>().map { it.text }
      val clicks = t.actions.filterIsInstance<UiAction.Click>().map { it.target.text }
      if (EditValueDictionary.SPECIAL in texts && "Log in" in clicks) reachesError = true
    }
    assertThat(reachesError).isTrue()
  }

  @Test
  fun invalidValueOfATwoFieldFormIsCheckedWithTheOtherFieldValid() {
    val app = FormApp(listOf("Username", "Password"))
    val result =
      TraceExplorer.exploreWith(app.screen(emptyMap(), null, null), emptyList()) { app.suite(it) }

    assertThat(decision(result, "Username", EditValueDictionary.SPECIAL).kept).isTrue()
    // Any password is accepted, so no password value differs from the valid one.
    for (d in result.editDecisions) {
      if (d.field.contains("Password") && d.value != "" && d.value != EditValueDictionary.VALID) {
        assertThat(d.kept).isFalse()
      }
    }
    // The state where the field holds the invalid value with the password filled is expanded.
    var expanded = false
    for (s in result.states.values) {
      if (s.novelKeys.any { it.startsWith("edit value \"!@#$\"") }) expanded = true
    }
    assertThat(expanded).isTrue()
  }

  @Test
  fun immediateErrorKeepsTheValueWithoutDeferredProbes() {
    val app = FormApp(listOf("Username"), immediateError = true)
    val result =
      TraceExplorer.exploreWith(app.screen(emptyMap(), null, null), emptyList()) { app.suite(it) }

    assertThat(decision(result, "Username", EditValueDictionary.SPECIAL).reason)
      .isEqualTo("new response")
    assertThat(result.editTags).isEmpty()
  }

  @Test
  fun everySeamValueIsTriedAndJudgedByItsResponse() {
    val app = FormApp(listOf("Username"))
    val result =
      TraceExplorer.exploreWith(app.screen(emptyMap(), null, null), listOf("admin", "x#y")) {
        app.suite(it)
      }

    assertThat(decision(result, "Username", "admin").kept).isFalse()
    assertThat(decision(result, "Username", "x#y").kept).isTrue()
  }

  @Test
  fun searchEditsAreKeptOncePerDistinctResponse() {
    val app = SearchApp()
    val result = TraceExplorer.exploreWith(app.screen(null), emptyList()) { app.suite(it) }

    val kept = mutableListOf<String>()
    for (d in result.editDecisions) {
      if (d.state == result.rootHash && d.kept) kept.add(d.value)
    }
    // Empty (all rows), the valid value (no rows), spaces (all rows, field filled), "a" (some
    // rows); the other values repeat the response of the valid value.
    assertThat(kept)
      .containsExactly(
        EditValueDictionary.EMPTY,
        EditValueDictionary.VALID,
        EditValueDictionary.SPACES,
        EditValueDictionary.SHORT,
      )
      .inOrder()
  }

  @Test
  fun actionThatRemovesTheMigrationTargetsIsTerminal() {
    // Two tabs; only the History tab shows the migration target, which covers the two tab buttons
    // but not the third button.
    fun screen(tab: String): CaptureResult {
      val nodes = mutableListOf(CaptureNode(NodeId("0"), null, PxRect(0f, 0f, 400f, 800f)))
      val aspects = mutableListOf<Aspect>()
      for ((i, name) in listOf("History", "Home", "Inside $tab").withIndex()) {
        val id = NodeId("0/$i")
        val b = PxRect(10f, 10f + 60f * i, 390f, 60f + 60f * i)
        nodes.add(CaptureNode(id, NodeId("0"), b))
        aspects.add(TextAspect(id, b, "p", name, 1, b.top + 30f, b.top + 30f, null))
        aspects.add(AffordanceAspect(id, b, "p", setOf(AffordanceAspect.Action.CLICK), true, null))
      }
      val root =
        GateRoot(if (tab == "History") PxRect(0f, 0f, 400f, 150f) else null, "list", 0, emptyList())
      val c = capture(nodes, aspects)
      return c.copy(state = c.state.copy(gate = GateFacts(listOf(root))))
    }
    val suite = { probes: List<Pair<String, List<UiAction>>> ->
      probes.map { (name, actions) ->
        var tab = "History"
        val steps = mutableListOf<StepCapture>()
        for (a in actions) {
          if (a is UiAction.Click) {
            val targetText = a.target.text
            if (targetText == "History" || targetText == "Home") {
              tab = targetText
            }
          }
          steps.add(StepCapture(a, TargetResolution.RESOLVED, settled = screen(tab)))
        }
        TraceCapture(name, screen("History"), steps = steps)
      }
    }
    val result = TraceExplorer.exploreWith(screen("History"), emptyList(), runSuite = suite)

    val home = result.edges.first { it.label == "click 'Home'" }
    assertThat(home.dst).isEqualTo("TERMINAL")
    assertThat(home.terminalEffect).isEqualTo(TraceExplorer.LEFT_MIGRATION_TARGETS)
    for (e in result.edges) {
      assertThat(e.label).doesNotContain("Inside")
    }
    // With the whole screen in scope, the third button is explored too.
    val whole =
      TraceExplorer.exploreWith(
        screen("History"),
        emptyList(),
        scopeToMigrationTargets = false,
        runSuite = suite,
      )
    assertThat(whole.edges.map { it.label }).contains("click 'Inside History'")
  }

  @Test
  fun dragIsKeptOnlyWhereTheAppReorders() {
    // A list whose rows move down by one when dragged from their handle (an unnamed region at the
    // row's end), and that scrolls when dragged from anywhere else.
    fun screen(order: List<String>): CaptureResult {
      val nodes = mutableListOf(CaptureNode(NodeId("0"), null, PxRect(0f, 0f, 400f, 800f)))
      val aspects = mutableListOf<Aspect>()
      val list = NodeId("0/0")
      nodes.add(CaptureNode(list, NodeId("0"), PxRect(0f, 0f, 400f, 800f), collection = true))
      for ((i, item) in order.withIndex()) {
        val row = NodeId("0/0/$i")
        val rb = PxRect(0f, 50f * i, 400f, 50f * i + 50f)
        nodes.add(CaptureNode(row, list, rb, collectionItem = true))
        val name = NodeId("0/0/$i/0")
        val nb = PxRect(0f, rb.top, 300f, rb.bottom)
        nodes.add(CaptureNode(name, row, nb))
        aspects.add(TextAspect(name, nb, "p", item, 1, rb.top + 30f, rb.top + 30f, null))
        nodes.add(CaptureNode(NodeId("0/0/$i/1"), row, PxRect(340f, rb.top, 400f, rb.bottom)))
      }
      return capture(nodes, aspects)
    }
    val suite = { probes: List<Pair<String, List<UiAction>>> ->
      probes.map { (name, actions) ->
        val order = mutableListOf("English", "Deutsch", "Français")
        val steps = mutableListOf<StepCapture>()
        for (a in actions) {
          when {
            a is UiAction.Drag && (a.drag.fx ?: 0f) > 0.8f -> {
              val i = order.indexOf(a.target.text)
              if (i >= 0 && i + 1 < order.size) {
                Collections.swap(order, i, i + 1)
              }
            }
            a is UiAction.Drag -> {
              // Elsewhere a press-and-move scrolls the list: another row comes into view.
              order.removeAt(0)
              order.add("Español")
            }
          }
          steps.add(StepCapture(a, TargetResolution.RESOLVED, settled = screen(order)))
        }
        TraceCapture(name, screen(listOf("English", "Deutsch", "Français")), steps = steps)
      }
    }
    val result =
      TraceExplorer.exploreWith(
        screen(listOf("English", "Deutsch", "Français")),
        emptyList(),
        runSuite = suite,
      )

    val root = result.dragDecisions.filter { it.state == result.rootHash }
    // The candidate anchors are the row's regions: the title (named by its text) and the handle
    // (unnamed: a position in the row).
    assertThat(root.map { it.label to it.kept })
      .containsExactly(
        "drag 'English' (row 'English')" to false,
        "drag row 'English' at x=0.93" to true,
      )
      .inOrder()
    val edgeLabels = result.edges.map { it.label }
    assertThat(edgeLabels).contains("drag row 'English' at x=0.93")
    assertThat(edgeLabels).doesNotContain("drag 'English' (row 'English')")
    // The kept drag is in the synthesized traces, so a migrated list that cannot be reordered
    // differs.
    val traces = TraceSynthesizer.cover(result, options = SynthesisOptions(SynthesisMode.EDGES))
    val dragged = traces.chained.any { t -> t.actions.any { it is UiAction.Drag } }
    assertThat(dragged).isTrue()
  }

  @Test
  fun dragIsKeptWhenTheRowsShowTheirPosition() {
    // Each row shows its position, then its language, and the list is renumbered after a move:
    // the first text of every row stays "1", "2", "3", and only the rest moves.
    fun screen(order: List<String>): CaptureResult {
      val nodes = mutableListOf(CaptureNode(NodeId("0"), null, PxRect(0f, 0f, 400f, 800f)))
      val aspects = mutableListOf<Aspect>()
      val list = NodeId("0/0")
      nodes.add(CaptureNode(list, NodeId("0"), PxRect(0f, 0f, 400f, 800f), collection = true))
      for ((i, item) in order.withIndex()) {
        val row = NodeId("0/0/$i")
        val rb = PxRect(0f, 50f * i, 400f, 50f * i + 50f)
        nodes.add(CaptureNode(row, list, rb, collectionItem = true))
        val pos = NodeId("0/0/$i/0")
        val pb = PxRect(0f, rb.top, 40f, rb.bottom)
        nodes.add(CaptureNode(pos, row, pb))
        aspects.add(TextAspect(pos, pb, "p", "${i + 1}", 1, rb.top + 30f, rb.top + 30f, null))
        val name = NodeId("0/0/$i/1")
        val nb = PxRect(50f, rb.top, 300f, rb.bottom)
        nodes.add(CaptureNode(name, row, nb))
        aspects.add(TextAspect(name, nb, "p", item, 1, rb.top + 30f, rb.top + 30f, null))
        nodes.add(CaptureNode(NodeId("0/0/$i/2"), row, PxRect(340f, rb.top, 400f, rb.bottom)))
      }
      return capture(nodes, aspects)
    }
    val start = listOf("English", "Deutsch", "Français")
    val suite = { probes: List<Pair<String, List<UiAction>>> ->
      probes.map { (name, actions) ->
        val order = start.toMutableList()
        val steps = mutableListOf<StepCapture>()
        for (a in actions) {
          if (a is UiAction.Drag && (a.drag.fx ?: 0f) > 0.8f) {
            val targetText = checkNotNull(a.target.text) { "Drag target has no text" }
            val i = targetText.toInt() - 1
            if (i + 1 < order.size) Collections.swap(order, i, i + 1)
          }
          steps.add(StepCapture(a, TargetResolution.RESOLVED, settled = screen(order)))
        }
        TraceCapture(name, screen(start), steps = steps)
      }
    }
    val result = TraceExplorer.exploreWith(screen(start), emptyList(), runSuite = suite)

    val root = result.dragDecisions.filter { it.state == result.rootHash }
    assertThat(root.map { it.label to it.kept })
      .containsExactly(
        "drag '1' (row '1')" to false,
        "drag 'English' (row '1')" to false,
        "drag row '1' at x=0.93" to true,
      )
      .inOrder()
    // A scroll shows another row: other texts, not a reorder.
    assertThat(
        ScreenAnalysis.reordered(
          listOf(listOf("1", "English"), listOf("2", "Deutsch")),
          listOf(listOf("1", "Deutsch"), listOf("2", "Español")),
        )
      )
      .isFalse()
    // Two rows merged into one keep their texts but are no reorder.
    assertThat(ScreenAnalysis.reordered(listOf(listOf("A"), listOf("B")), listOf(listOf("A", "B"))))
      .isFalse()
  }

  @Test
  fun rowGestureFallbackJudgesReordersAndOffersTheRowsOtherAnchors() {
    fun screen(order: List<String>): CaptureResult {
      val nodes = mutableListOf(CaptureNode(NodeId("0"), null, PxRect(0f, 0f, 400f, 800f)))
      val aspects = mutableListOf<Aspect>()
      val list = NodeId("0/0")
      nodes.add(CaptureNode(list, NodeId("0"), PxRect(0f, 0f, 400f, 800f), collection = true))
      for ((i, item) in order.withIndex()) {
        val row = NodeId("0/0/$i")
        val rb = PxRect(0f, 50f * i, 400f, 50f * i + 50f)
        nodes.add(CaptureNode(row, list, rb, collectionItem = true))
        val name = NodeId("0/0/$i/0")
        val nb = PxRect(0f, rb.top, 300f, rb.bottom)
        nodes.add(CaptureNode(name, row, nb))
        aspects.add(TextAspect(name, nb, "p", item, 1, rb.top + 30f, rb.top + 30f, null))
        nodes.add(CaptureNode(NodeId("0/0/$i/1"), row, PxRect(0f, rb.top, 40f, rb.bottom)))
      }
      return capture(nodes, aspects)
    }
    val before = screen(listOf("English", "Deutsch"))
    val atEnd =
      UiAction.Drag(
        UiTarget(text = "English"),
        DragSpec(dyDp = 50f, origin = DragOrigin.CONTAINER, fx = 0.93f),
      )
    val still = StepCapture(atEnd, TargetResolution.RESOLVED, settled = before)
    val swapped = screen(listOf("Deutsch", "English"))
    val moved = StepCapture(atEnd, TargetResolution.RESOLVED, settled = swapped)

    assertThat(RowGestureFallback.responded(atEnd, before, still)).isFalse()
    assertThat(RowGestureFallback.responded(atEnd, before, moved)).isTrue()
    // The row's regions: the handle at its start (unnamed, a position) and the title (named alone).
    val others = RowGestureFallback.alternatives(atEnd, before).map { it as UiAction.Drag }
    assertThat(others.map { it.drag.fx }).contains(0.05f)
    assertThat(others.map { it.target.text }).contains("English")
    for (o in others) assertThat(o.drag.dyDp).isEqualTo(50f)
    // Not a row drag: nothing to try.
    assertThat(RowGestureFallback.alternatives(UiAction.PressBack, before)).isEmpty()
  }

  @Test
  fun explorationIsDeterministic() {
    val first = FormApp(listOf("Username", "Password"))
    val second = FormApp(listOf("Username", "Password"))
    val a =
      TraceExplorer.exploreWith(first.screen(emptyMap(), null, null), emptyList()) {
        first.suite(it)
      }
    val b =
      TraceExplorer.exploreWith(second.screen(emptyMap(), null, null), emptyList()) {
        second.suite(it)
      }

    assertThat(a.states.keys.toList()).isEqualTo(b.states.keys.toList())
    assertThat(a.edges).isEqualTo(b.edges)
    assertThat(a.editDecisions).isEqualTo(b.editDecisions)
    val sa = TraceSynthesizer.cover(a, options = SynthesisOptions(SynthesisMode.EDGES))
    val sb = TraceSynthesizer.cover(b, options = SynthesisOptions(SynthesisMode.EDGES))
    assertThat(AutoTracesJson.write(sa.chained, a.rootHash))
      .isEqualTo(AutoTracesJson.write(sb.chained, b.rootHash))
    assertThat(AutoTracesJson.writeExploration(a, sa, emptyList()))
      .isEqualTo(AutoTracesJson.writeExploration(b, sb, emptyList()))
  }

  @Test
  fun aPathThatDoesNotReachItsStateIsAReplayMismatch() {
    val app = FormApp(listOf("Username"))
    var calls = 0
    // From the second suite on, the app forgets the first action of every path.
    val result =
      TraceExplorer.exploreWith(app.screen(emptyMap(), null, null), emptyList(), maxDepth = 2) {
        probes ->
        calls++
        if (calls == 1) {
          app.suite(probes)
        } else {
          val lost = app.screen(emptyMap(), null, "Lost")
          app.suite(probes).map { t ->
            if (t.steps.size < 2) {
              t
            } else {
              t.copy(steps = listOf(t.steps[0].copy(settled = lost)) + t.steps.drop(1))
            }
          }
        }
      }

    assertThat(result.replayMismatches).isNotEmpty()
    for (m in result.replayMismatches) {
      assertThat(m.expected).isNotEqualTo(m.got)
    }
  }

  @Test
  fun validationDropsUnresolvedTracesAndReportsMispredictions() {
    val app = FormApp(listOf("Username"))
    val ok = app.run("auto_00", listOf(UiAction.Click(UiTarget(text = "Log in"))))
    val unresolved = app.run("auto_01", listOf(UiAction.Click(UiTarget(text = "Missing"))))
    val okHash = AutoTraceValidation.outcome(ok.steps[0], emptyMap())
    val validations =
      AutoTraceValidation.check(
        listOf(ok, unresolved),
        mapOf("auto_00" to listOf("not_$okHash"), "auto_01" to listOf("x")),
        emptyMap(),
      )

    assertThat(validations[0].kept).isTrue()
    assertThat(validations[0].mismatchedSteps).containsExactly(0)
    assertThat(validations[1].kept).isFalse()
    assertThat(validations[1].unresolvedStep).isEqualTo(0)
  }

  @Test
  fun probeBudgetStopsExplorationWithAPartialDeterministicResult() {
    val first = FormApp(listOf("Username", "Password"))
    val unbounded =
      TraceExplorer.exploreWith(first.screen(emptyMap(), null, null), emptyList()) {
        first.suite(it)
      }
    assertThat(unbounded.budgetExhausted).isNull()

    fun bounded(): Pair<ExplorationResult, Int> {
      val app = FormApp(listOf("Username", "Password"))
      val r =
        TraceExplorer.exploreWith(
          app.screen(emptyMap(), null, null),
          emptyList(),
          budget = ExplorationBudget(maxProbes = 20),
        ) {
          app.suite(it)
        }
      return Pair(r, app.runs)
    }
    val (a, runs) = bounded()
    val (b, _) = bounded()

    assertThat(runs).isAtMost(20)
    assertThat(first.runs).isGreaterThan(20)
    assertThat(a.budgetExhausted).startsWith("probe budget of 20 probes reached at level")
    assertThat(a.edges).isNotEmpty()
    assertThat(a.edges.size).isLessThan(unbounded.edges.size)
    // Traces are synthesized from what was explored, the same way every time.
    val sa = TraceSynthesizer.cover(a, options = SynthesisOptions(SynthesisMode.EDGES))
    assertThat(sa.chained).isNotEmpty()
    assertThat(AutoTracesJson.write(sa.chained, a.rootHash))
      .isEqualTo(
        AutoTracesJson.write(
          TraceSynthesizer.cover(b, options = SynthesisOptions(SynthesisMode.EDGES)).chained,
          b.rootHash,
        )
      )
    assertThat(AutoTracesJson.writeExploration(a, sa, emptyList())).contains("\"budgetExhausted\"")
    val full = TraceSynthesizer.cover(unbounded, options = SynthesisOptions(SynthesisMode.EDGES))
    assertThat(AutoTracesJson.writeExploration(unbounded, full, emptyList()))
      .doesNotContain("budgetExhausted")
  }

  @Test
  fun timeBudgetIsCheckedBetweenBatches() {
    val app = FormApp(listOf("Username", "Password"))
    var clock = 0L
    val result =
      TraceExplorer.exploreWith(
        app.screen(emptyMap(), null, null),
        emptyList(),
        budget = ExplorationBudget(maxMillis = 2_500),
        now = { clock.also { clock += 1_000 } },
      ) {
        app.suite(it)
      }

    assertThat(result.budgetExhausted).startsWith("time budget of 2 s reached at level 1")
    // The checks before the first two batches see 1 s and 2 s; the third check stops.
    assertThat(app.runs).isGreaterThan(TraceExplorer.PROBE_BATCH)
    assertThat(app.runs).isAtMost(2 * TraceExplorer.PROBE_BATCH)
  }

  @Test
  fun budgetIsReadFromSystemProperties() {
    val props =
      mapOf(
        ExplorationBudget.MAX_PROBES_PROPERTY to "300",
        ExplorationBudget.MAX_SECONDS_PROPERTY to "90",
      )
    assertThat(ExplorationBudget.fromSystemProperties { props[it] })
      .isEqualTo(ExplorationBudget(maxProbes = 300, maxMillis = 90_000))
    assertThat(ExplorationBudget.fromSystemProperties { null }).isEqualTo(ExplorationBudget())
    assertThrows(IllegalArgumentException::class.java) {
      ExplorationBudget.fromSystemProperties {
        if (it == ExplorationBudget.MAX_PROBES_PROPERTY) "x" else null
      }
    }
  }

  @Test
  fun laterStatesKeepOnlyEditsTheAppAnswersBeyondTheFieldsOwnText() {
    // Validated on submit, the button always enabled: filling or clearing a field changes nothing
    // but the field, so later states keep no edit, and the form's states do not multiply.
    val app = FormApp(listOf("Username", "Password", "Email"))
    val result =
      TraceExplorer.exploreWith(app.screen(emptyMap(), null, null), emptyList()) { app.suite(it) }

    val later = result.editDecisions.filter { it.state != result.rootHash }
    assertThat(later).isNotEmpty()
    for (d in later) {
      assertThat(d.kept).isFalse()
      assertThat(d.reason).isEqualTo("changes only its own field")
    }
    // Both outcomes of the validation are in the traces: the error for the invalid username and
    // the login of the valid form (the representative of the decision).
    val synthesized =
      TraceSynthesizer.cover(result, options = SynthesisOptions(SynthesisMode.EDGES))
    var error = false
    var login = false
    for (t in synthesized.chained) {
      val texts = t.actions.filterIsInstance<UiAction.SetText>().map { it.text }
      val clicks = t.actions.filterIsInstance<UiAction.Click>().map { it.target.text }
      if ("Log in" !in clicks) continue
      if (EditValueDictionary.SPECIAL in texts) error = true
      val valid = texts.count { it == EditValueDictionary.VALID }
      if (EditValueDictionary.SPECIAL !in texts && valid >= 3) login = true
    }
    assertThat(error).isTrue()
    assertThat(login).isTrue()
    assertThat(result.edges.map { it.terminalEffect }).contains("intent login Alice123")
  }

  @Test
  fun aLaterEditThatEnablesTheSubmitButtonIsKept() {
    val app = FormApp(listOf("Username", "Password"), enableWhenFilled = true)
    val result =
      TraceExplorer.exploreWith(app.screen(emptyMap(), null, null), emptyList()) { app.suite(it) }

    val kept =
      result.editDecisions.filter {
        it.state != result.rootHash && it.kept && it.value == EditValueDictionary.VALID
      }
    assertThat(kept.map { it.reason }).contains("new response beyond its own field")
    assertThat(result.edges.map { it.terminalEffect }).contains("intent login Alice123")
  }

  @Test
  fun probeBudgetCutoffMidStatePreservesOnlyUnexecutedActionsWhileNoveltySkippedStayCovered() {
    // 1. Normal exploration on SearchApp (6 rows, repsPerGroup = 1): list-row actions skipped by
    // novelty/group filtering must NEVER appear in unprobed on expanded states; only unexpanded
    // leaf states contribute unprobed edges.
    val searchApp = SearchApp()
    val normal =
      TraceExplorer.exploreWith(searchApp.screen(null), emptyList()) { searchApp.suite(it) }
    assertThat(normal.budgetExhausted).isNull()
    var leafUnprobed = 0
    for ((hash, st) in normal.states) {
      val expanded = st.depth == 0 || st.novelKeys.isNotEmpty()
      val stateUnprobed = normal.unprobed.filter { it.src == hash }
      if (expanded) {
        assertThat(stateUnprobed).isEmpty()
      } else {
        leafUnprobed += stateUnprobed.size
      }
    }
    assertThat(leafUnprobed).isGreaterThan(0)

    // 2. Mid-state probe budget cutoff on a 4-button screen ("A", "B", "C", "D" + back = 5 probes):
    // with maxProbes = 2, "A" and "B" execute, leaving ONLY "C", "D", and back in unprobed.
    fun fourButtons(lastClicked: String?): CaptureResult {
      val nodes = mutableListOf(CaptureNode(NodeId("0"), null, PxRect(0f, 0f, 400f, 800f)))
      val aspects = mutableListOf<Aspect>()
      for ((i, label) in listOf("A", "B", "C", "D").withIndex()) {
        val id = NodeId("0/$i")
        val b = PxRect(10f, 10f + 60f * i, 390f, 60f + 60f * i)
        nodes.add(CaptureNode(id, NodeId("0"), b))
        aspects.add(TextAspect(id, b, "p", label, 1, b.top + 30f, b.top + 30f, null))
        aspects.add(AffordanceAspect(id, b, "p", setOf(AffordanceAspect.Action.CLICK), true, null))
      }
      if (lastClicked != null) {
        val statusId = NodeId("0/4")
        val sb = PxRect(10f, 260f, 390f, 300f)
        nodes.add(CaptureNode(statusId, NodeId("0"), sb))
        aspects.add(TextAspect(statusId, sb, "p", "Picked $lastClicked", 1, 285f, 285f, null))
      }
      return capture(nodes, aspects)
    }

    val partialButtons =
      TraceExplorer.exploreWith(
        fourButtons(null),
        emptyList(),
        budget = ExplorationBudget(maxProbes = 2),
      ) { probes ->
        probes.map { (name, actions) ->
          var picked: String? = null
          val steps = actions.map { a ->
            if (a is UiAction.Click) picked = a.target.text
            StepCapture(a, TargetResolution.RESOLVED, settled = fourButtons(picked))
          }
          TraceCapture(name, fourButtons(null), steps = steps)
        }
      }
    assertThat(partialButtons.budgetExhausted)
      .isEqualTo("probe budget of 2 probes reached at level 1")
    assertThat(
        partialButtons.unprobed.filter { it.src == partialButtons.rootHash }.map { it.action }
      )
      .containsExactly(
        UiAction.Click(UiTarget(text = "C")),
        UiAction.Click(UiTarget(text = "D")),
        UiAction.PressBack,
      )
      .inOrder()

    // 3. Batch-boundary cutoff on FormApp("Username", "Password") (18 edit probes + "Log in" +
    // back = 20 probes): after one PROBE_BATCH (16 edit probes), "Log in" and back remain unprobed.
    val formApp = FormApp(listOf("Username", "Password"))
    val partialForm =
      TraceExplorer.exploreWith(
        formApp.screen(emptyMap(), null, null),
        emptyList(),
        budget = ExplorationBudget(maxProbes = TraceExplorer.PROBE_BATCH),
      ) {
        formApp.suite(it)
      }
    assertThat(partialForm.unprobed.filter { it.src == partialForm.rootHash }.map { it.action })
      .containsExactly(UiAction.Click(UiTarget(text = "Log in")), UiAction.PressBack)
      .inOrder()
  }

  @Test
  fun deferredEditTagReKeysEarlierStatesAvoidingSelfInflictedReplayMismatch() {
    // The screen opens with Username pre-filled with "!@#$" and a "Help" button that toggles a
    // help banner. At level 1, clicking "Help" reaches a state where Username still holds "!@#$",
    // initially hashed as generic <filled>. At the end of level 1, the deferred check on "!@#$"
    // discovers that "Log in" rejects "!@#$" with an error, adding editTags["... !@#$"] =
    // "special". Earlier states (including rootHash and the "Help" state) must be re-keyed under
    // the updated editTags so level-2 probes from the "Help" state do not fail with ReplayMismatch
    // and AutoTraceValidation sees matching predicted hashes.
    class PrefilledDraftForm {
      fun screen(username: String, helpShown: Boolean, error: String?): CaptureResult {
        val nodes = mutableListOf(CaptureNode(NodeId("0"), null, PxRect(0f, 0f, 400f, 800f)))
        val aspects = mutableListOf<Aspect>()
        val fieldId = NodeId("0/0")
        val fb = PxRect(10f, 10f, 390f, 60f)
        nodes.add(CaptureNode(fieldId, NodeId("0"), fb))
        aspects.add(HintAspect(fieldId, fb, "p", "Username", 1, 40f, 40f, null))
        if (username.isNotEmpty()) {
          aspects.add(TextAspect(fieldId, fb, "p", username, 1, 40f, 40f, null))
        }
        aspects.add(
          AffordanceAspect(
            fieldId,
            fb,
            "p",
            setOf(AffordanceAspect.Action.CLICK, AffordanceAspect.Action.EDIT),
            enabled = true,
            checked = null,
          )
        )
        val helpId = NodeId("0/1")
        val hb = PxRect(10f, 70f, 390f, 120f)
        nodes.add(CaptureNode(helpId, NodeId("0"), hb))
        aspects.add(TextAspect(helpId, hb, "p", "Help", 1, 100f, 100f, null))
        aspects.add(
          AffordanceAspect(helpId, hb, "p", setOf(AffordanceAspect.Action.CLICK), true, null)
        )
        val loginId = NodeId("0/2")
        val lb = PxRect(10f, 130f, 390f, 180f)
        nodes.add(CaptureNode(loginId, NodeId("0"), lb))
        aspects.add(TextAspect(loginId, lb, "p", "Log in", 1, 160f, 160f, null))
        aspects.add(
          AffordanceAspect(loginId, lb, "p", setOf(AffordanceAspect.Action.CLICK), true, null)
        )
        if (helpShown) {
          val bannerId = NodeId("0/3")
          val bb = PxRect(10f, 190f, 390f, 230f)
          nodes.add(CaptureNode(bannerId, NodeId("0"), bb))
          aspects.add(TextAspect(bannerId, bb, "p", "Letters and digits only", 1, 215f, 215f, null))
        }
        if (error != null) {
          val errId = NodeId("0/4")
          val eb = PxRect(10f, 240f, 390f, 280f)
          nodes.add(CaptureNode(errId, NodeId("0"), eb))
          aspects.add(TextAspect(errId, eb, "p", error, 1, 265f, 265f, null))
        }
        return capture(nodes, aspects)
      }

      fun run(name: String, actions: List<UiAction>): TraceCapture {
        val opened = screen(EditValueDictionary.SPECIAL, helpShown = false, error = null)
        var username = EditValueDictionary.SPECIAL
        var helpShown = false
        var error: String? = null
        val steps = mutableListOf<StepCapture>()
        for (action in actions) {
          var effects = emptyList<Fact>()
          when {
            action is UiAction.SetText && action.target.hint == "Username" -> {
              username = action.text
            }
            action is UiAction.Click && action.target.hint == "Username" -> {}
            action is UiAction.Click && action.target.text == "Help" -> {
              helpShown = !helpShown
            }
            action is UiAction.Click && action.target.text == "Log in" -> {
              val bad = username.isEmpty() || username.any { !it.isLetterOrDigit() }
              error = if (bad) "Invalid username" else null
              if (error == null) effects = listOf(Fact("intent", "login $username"))
            }
            action is UiAction.PressBack -> {
              effects = listOf(Fact("activity.finished", "back"))
            }
            else -> {
              steps.add(StepCapture(action, TargetResolution.UNRESOLVED))
              break
            }
          }
          steps.add(
            StepCapture(
              action,
              TargetResolution.RESOLVED,
              settled = screen(username, helpShown, error),
              sideEffects = effects,
            )
          )
        }
        return TraceCapture(name, opened, steps = steps)
      }
    }

    val app = PrefilledDraftForm()
    val opened = app.screen(EditValueDictionary.SPECIAL, helpShown = false, error = null)
    val result =
      TraceExplorer.exploreWith(opened, emptyList(), maxDepth = 2) { probes ->
        probes.map { (n, a) -> app.run(n, a) }
      }

    assertThat(result.editTags).isNotEmpty()
    assertThat(result.rootHash)
      .isEqualTo(ScreenAnalysis(opened, result.editTags).abstractState().hash)
    assertThat(result.replayMismatches).isEmpty()
    for (decision in result.editDecisions) {
      assertThat(result.states).containsKey(decision.state)
    }

    val synthesized = TraceSynthesizer.cover(result)
    val captures = synthesized.chained.map { app.run(it.name, it.actions) }
    val validations = AutoTraceValidation.check(captures, synthesized.expected, result.editTags)
    for (validation in validations) {
      assertThat(validation.kept).isTrue()
      assertThat(validation.mismatchedSteps).isEmpty()
    }
  }

  private fun decision(result: ExplorationResult, field: String, value: String): EditDecision =
    result.editDecisions.first {
      it.field.contains("\"$field\"") && it.value == value && it.state == result.rootHash
    }

  private companion object {
    fun capture(nodes: List<CaptureNode>, aspects: List<Aspect>): CaptureResult =
      CaptureResult(
        density = 1f,
        conditions = CaptureConditions(360, 640, 1f, CaptureConditions.LayoutDirection.LTR, false),
        state =
          ScreenState(
            aspects = aspects,
            nodes = nodes,
            windows = listOf(CaptureWindow(0, PxRect(0f, 0f, 400f, 800f), null, null)),
          ),
      )
  }
}
