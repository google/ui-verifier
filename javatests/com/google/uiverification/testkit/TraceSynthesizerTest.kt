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
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.CaptureConditions
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.aspect.ScreenState
import com.google.uiverification.aspect.StepCapture
import com.google.uiverification.aspect.SwipeDirection
import com.google.uiverification.aspect.TargetResolution
import com.google.uiverification.aspect.TraceCapture
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.diff.AbstractState
import java.io.File
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/** Tests [TraceSynthesizer], [AutoTracesJson], [SynthesisOptions], and [DepthCoverage]. */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(AndroidJUnit4::class)
class TraceSynthesizerTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
  @get:Rule val folder = TemporaryFolder()

  private val capture = VerifierCapture(rule)

  @Test
  fun autoTracesJsonRoundTrip() {
    val traces =
      listOf(
        UiTrace(
          name = "trace_0",
          actions =
            listOf(
              UiAction.Click(UiTarget(text = "Submit")),
              UiAction.SetText(UiTarget(hint = "Email"), "user@test.com"),
              UiAction.PerformImeAction(UiTarget(hint = "Email")),
              UiAction.Toggle(UiTarget(contentDescription = "Remember")),
              UiAction.Swipe(UiTarget(scrollable = true), SwipeDirection.UP),
              UiAction.PressBack,
            ),
        ),
        UiTrace(name = "trace_1", actions = listOf(UiAction.LongClick(UiTarget(text = "Item")))),
      )

    val json = AutoTracesJson.write(traces)
    val read = AutoTracesJson.read(json)

    assertThat(read.traces).isEqualTo(traces)
  }

  @Test
  fun staleAutoTracesAreDetectedAndRejected() {
    val traces = listOf(UiTrace("trace_0", listOf(UiAction.PressBack)))
    val json = AutoTracesJson.write(traces, rootHash = "initial_hash_old")
    val error =
      assertThrows(IllegalStateException::class.java) {
        AutoTracesJson.read(json, expectedRootHash = "initial_hash_new")
      }
    assertThat(error.message).contains("Stale autotraces")
  }

  @Test
  fun synthesizerCoversRequiredEdges() {
    val rootHash = "root_hash_00"
    val stateBHash = "state_b_hash"
    val stateCHash = "state_c_hash"

    val stateA = AbstractState(rootHash, emptyList())
    val stateB = AbstractState(stateBHash, emptyList())
    val stateC = AbstractState(stateCHash, emptyList())

    val states =
      mapOf(
        rootHash to ExploredState(rootHash, emptyList(), 0, stateA, "root", listOf("novel_1")),
        stateBHash to
          ExploredState(
            stateBHash,
            listOf(UiAction.Click(UiTarget(text = "Next"))),
            1,
            stateB,
            "step1",
            listOf("novel_2"),
          ),
        stateCHash to
          ExploredState(
            stateCHash,
            listOf(
              UiAction.Click(UiTarget(text = "Next")),
              UiAction.Click(UiTarget(text = "Finish")),
            ),
            2,
            stateC,
            "step2",
            emptyList(),
          ),
      )

    val edges =
      listOf(
        ExploredEdge(
          src = rootHash,
          dst = stateBHash,
          cls = "{\"text\": \"Next\"} click",
          label = "click 'Next'",
          action = UiAction.Click(UiTarget(text = "Next")),
          level = 1,
        ),
        ExploredEdge(
          src = stateBHash,
          dst = "TERMINAL",
          cls = "{\"text\": \"Exit\"} click",
          label = "click 'Exit'",
          action = UiAction.Click(UiTarget(text = "Exit")),
          level = 2,
          terminalEffect = "intent Exit",
        ),
      )

    val exploration =
      ExplorationResult(
        rootHash = rootHash,
        states = states,
        edges = edges,
        exploreDurationMs = 100,
      )

    val synthesis =
      TraceSynthesizer.cover(
        exploration,
        maxLen = 8,
        options = SynthesisOptions(SynthesisMode.EDGES),
      )

    assertThat(synthesis.chained).isNotEmpty()
    assertThat(synthesis.tree).isNotEmpty()

    // Chained trace takes the edge into B and then the terminal edge
    val firstChained = synthesis.chained[0]
    assertThat(firstChained.actions).hasSize(2)
    assertThat(firstChained.actions[0]).isEqualTo(UiAction.Click(UiTarget(text = "Next")))
    assertThat(firstChained.actions[1]).isEqualTo(UiAction.Click(UiTarget(text = "Exit")))
  }

  @Test
  fun pathModeTakesTheReturnEdgeAfterEveryGestureThatLeadsIntoItsState() {
    // A row closed by its button or swiped either way reaches the same state (row gone, snackbar);
    // Undo returns. The edge cover takes Undo once; each other gesture gets its own round trip.
    val root = "root"
    val closed = "closed"
    val close =
      UiAction.Click(UiTarget(contentDescription = "Close", within = UiTarget(text = "Row")))
    val swipeStart = UiAction.Swipe(UiTarget(text = "Row"), SwipeDirection.START)
    val swipeEnd = UiAction.Swipe(UiTarget(text = "Row"), SwipeDirection.END)
    val undo = UiAction.Click(UiTarget(text = "Undo"))
    val states =
      mapOf(
        root to ExploredState(root, emptyList(), 0, AbstractState(root, emptyList()), "root"),
        closed to
          ExploredState(
            closed,
            listOf(close),
            1,
            AbstractState(closed, emptyList()),
            "closed",
            listOf("undo"),
          ),
      )
    val edges =
      listOf(
        ExploredEdge(root, closed, "row/0 click", "click 'Close'", close, 1),
        ExploredEdge(root, closed, "row swipe:START", "swipe:START 'Row'", swipeStart, 1),
        ExploredEdge(root, closed, "row swipe:END", "swipe:END 'Row'", swipeEnd, 1),
        ExploredEdge(closed, root, "{\"text\": \"Undo\"} click", "click 'Undo'", undo, 2),
      )

    val exploration = ExplorationResult(root, states, edges, 0)
    fun pairsOf(r: SynthesizedTraceResult): Set<Pair<UiAction, UiAction>> {
      val pairs = LinkedHashSet<Pair<UiAction, UiAction>>()
      for (t in r.chained) {
        for (k in 1 until t.actions.size) pairs.add(Pair(t.actions[k - 1], t.actions[k]))
      }
      return pairs
    }

    val edgeMode =
      TraceSynthesizer.cover(exploration, options = SynthesisOptions(SynthesisMode.EDGES))
    val pathMode =
      TraceSynthesizer.cover(exploration, options = SynthesisOptions(SynthesisMode.PATHS))

    assertThat(edgeMode.pathCoverage).isNull()
    assertThat(pairsOf(pathMode))
      .containsAtLeast(Pair(close, undo), Pair(swipeStart, undo), Pair(swipeEnd, undo))
    val pathCoverage = checkNotNull(pathMode.pathCoverage) { "Expected pathCoverage" }
    assertThat(pathCoverage.roundTrips).isEqualTo(PathCoverage.Covered(3, 3))
    assertThat(pathCoverage.edges).isEqualTo(PathCoverage.Covered(4, 4))
  }

  @Test
  fun pathModeEndsTracesWithTheActionsOfUnprobedStatesWithinTheBudget() {
    val root = "root"
    val leaf = "leaf"
    val open = UiAction.Click(UiTarget(text = "Open"))
    val states =
      mapOf(
        root to ExploredState(root, emptyList(), 0, AbstractState(root, emptyList()), "root"),
        leaf to ExploredState(leaf, listOf(open), 1, AbstractState(leaf, emptyList()), "leaf"),
      )
    val edges =
      listOf(ExploredEdge(root, leaf, "{\"text\": \"Open\"} click", "click 'Open'", open, 1))
    val unprobed =
      List(3) { i ->
        val a = UiAction.Click(UiTarget(text = "Item $i"))
        ExploredEdge(
          leaf,
          TraceExplorer.UNPROBED,
          "{\"text\": \"Item $i\"} click",
          "click 'Item $i'",
          a,
          2,
        )
      }
    val exploration = ExplorationResult(root, states, edges, 0, unprobed = unprobed)

    val unlimited =
      TraceSynthesizer.cover(exploration, options = SynthesisOptions(SynthesisMode.PATHS))
    val budget2 =
      TraceSynthesizer.cover(
        exploration,
        options = SynthesisOptions(SynthesisMode.PATHS, maxTraces = 2),
      )

    assertThat(
        TraceSynthesizer.cover(exploration, options = SynthesisOptions(SynthesisMode.EDGES)).chained
      )
      .hasSize(1)
    assertThat(unlimited.chained.map { it.actions.last() })
      .containsAtLeastElementsIn(unprobed.map { it.action })
    assertThat(unlimited.expected.values.flatten()).contains(TraceExplorer.UNPROBED)
    val unlimitedCoverage =
      checkNotNull(unlimited.pathCoverage) { "Expected pathCoverage for unlimited" }
    assertThat(unlimitedCoverage.unprobed).isEqualTo(PathCoverage.Covered(3, 3))
    assertThat(budget2.chained).hasSize(2)
    val budget2Coverage = checkNotNull(budget2.pathCoverage) { "Expected pathCoverage for budget2" }
    assertThat(budget2Coverage.unprobed).isEqualTo(PathCoverage.Covered(1, 3))
    assertThat(budget2Coverage.summaryLines().joinToString("\n")).contains("trace budget ran out")
  }

  @Test
  fun synthesisOptionsComeFromTheSeamThenTheEnvironmentThenSystemProperties() {
    val seam =
      object : VerifierSeam() {
        override fun seed() {}

        override fun launchIntent(context: Context) = Intent()

        override fun migrationTargets(activity: Activity) = emptyList<View>()

        override val traceSynthesis = SynthesisMode.PATHS
        override val maxAutoTraces = 30
      }
    val none = { _: String -> null as String? }
    assertThat(SynthesisOptions.of(seam, none, none))
      .isEqualTo(SynthesisOptions(SynthesisMode.PATHS, 30))
    val env = mapOf(SynthesisOptions.MODE_ENV to "edges", SynthesisOptions.MAX_TRACES_ENV to "12")
    assertThat(SynthesisOptions.of(seam, none, env::get))
      .isEqualTo(SynthesisOptions(SynthesisMode.EDGES, 12))
    val props =
      mapOf(SynthesisOptions.MODE_PROPERTY to "PATHS", SynthesisOptions.MAX_TRACES_PROPERTY to "7")
    assertThat(SynthesisOptions.of(seam, props::get, env::get))
      .isEqualTo(SynthesisOptions(SynthesisMode.PATHS, 7))
    assertThat(SynthesisOptions(SynthesisMode.EDGES).effectiveMaxTraces()).isEqualTo(Int.MAX_VALUE)
    assertThat(SynthesisOptions(SynthesisMode.PATHS).effectiveMaxTraces())
      .isEqualTo(SynthesisOptions.DEFAULT_PATH_MAX_TRACES)
    // The edge top-up of the depth policy: seam, then environment, then system property.
    val topUpSeam =
      object : VerifierSeam() {
        override fun seed() {}

        override fun launchIntent(context: Context) = Intent()

        override fun migrationTargets(activity: Activity) = emptyList<View>()

        override val edgeTopUpTraces = 3
      }
    assertThat(SynthesisOptions.of(topUpSeam, none, none).depthEdgeTopUp()).isEqualTo(3)
    assertThat(SynthesisOptions.of(seam, none, none).depthEdgeTopUp())
      .isEqualTo(DepthCoverage.EDGE_TOP_UP)
    val topUpEnv = mapOf(SynthesisOptions.EDGE_TOP_UP_ENV to "0")
    assertThat(SynthesisOptions.of(topUpSeam, none, topUpEnv::get).depthEdgeTopUp()).isEqualTo(0)
    val topUpProps =
      mapOf(
        SynthesisOptions.EDGE_TOP_UP_PROPERTY to "7",
        SynthesisOptions.MAX_TRACES_PROPERTY to "120",
      )
    val fromProps = SynthesisOptions.of(topUpSeam, topUpProps::get, topUpEnv::get)
    assertThat(fromProps.depthEdgeTopUp()).isEqualTo(7)
    assertThat(fromProps.depthTraceCap()).isEqualTo(120)
    assertThrows(IllegalArgumentException::class.java) {
      SynthesisOptions.of(topUpSeam, mapOf(SynthesisOptions.EDGE_TOP_UP_PROPERTY to "x")::get, none)
    }
    assertThrows(IllegalArgumentException::class.java) { SynthesisOptions(edgeTopUp = -1) }
  }

  @Test
  fun pathModeAddsNoTraceForAReturnEdgeAlreadyTakenAfterTheOnlyGesture() {
    val root = "root"
    val open = "open"
    val click = UiAction.Click(UiTarget(text = "Open"))
    val back = UiAction.PressBack
    val states =
      mapOf(
        root to ExploredState(root, emptyList(), 0, AbstractState(root, emptyList()), "root"),
        open to
          ExploredState(
            open,
            listOf(click),
            1,
            AbstractState(open, emptyList()),
            "open",
            listOf("dialog"),
          ),
      )
    val edges =
      listOf(
        ExploredEdge(root, open, "{\"text\": \"Open\"} click", "click 'Open'", click, 1),
        ExploredEdge(open, root, "back", "back", back, 2),
      )

    val synthesis =
      TraceSynthesizer.cover(
        ExplorationResult(root, states, edges, 0),
        options = SynthesisOptions(SynthesisMode.PATHS),
      )

    // The round trip is the edge cover's own trace; only the gesture pair (back, reopen) is added.
    assertThat(synthesis.chained[0].actions).isEqualTo(listOf(click, back))
    val pathCoverage = checkNotNull(synthesis.pathCoverage) { "Expected pathCoverage" }
    assertThat(pathCoverage.roundTrips).isEqualTo(PathCoverage.Covered(1, 1))
    assertThat(synthesis.chained.map { it.actions })
      .containsExactly(listOf(click, back), listOf(click, back, click))
  }

  @Test
  fun eachNoveltyKeyAndGestureIntoExpandedStatesIsCoveredOnce() {
    // Two fields filled in either order reach the same expanded state B (novelty key "both filled")
    // by two edges each from A1 and A2; one edge into B covers its key, so one path is synthesized.
    fun st(h: String, depth: Int, keys: List<String>) =
      ExploredState(
        h,
        List(depth) { UiAction.PressBack },
        depth,
        AbstractState(h, emptyList()),
        h,
        keys,
      )
    val a1 = UiAction.SetText(UiTarget(hint = "User"), "Alice123")
    val a2 = UiAction.SetText(UiTarget(hint = "Pass"), "Alice123")
    val states =
      mapOf(
        "root" to st("root", 0, emptyList()),
        "A1" to st("A1", 1, listOf("user filled")),
        "A2" to st("A2", 1, listOf("pass filled")),
        "B" to st("B", 2, listOf("both filled")),
      )
    fun edge(src: String, dst: String, cls: String, a: UiAction) =
      ExploredEdge(src, dst, cls, cls, a, 1)
    val edges =
      listOf(
        edge("root", "A1", "user set_text:valid", a1),
        edge("root", "A2", "pass set_text:valid", a2),
        edge("A1", "B", "pass set_text:valid", a2),
        edge("A2", "B", "user set_text:valid", a1),
      )

    val synthesis =
      TraceSynthesizer.cover(
        ExplorationResult("root", states, edges, 0),
        options = SynthesisOptions(SynthesisMode.EDGES),
      )

    var intoB = 0
    for (t in synthesis.chained) {
      if (t.actions.size >= 2) intoB++
    }
    assertThat(intoB).isEqualTo(1)
    // Both root edges are still exercised.
    val first = synthesis.chained.map { it.actions.first() }.toSet()
    assertThat(first).containsExactly(a1, a2)
  }

  @Test
  fun selfLoopIsChainedBeforeLeavingTheState() {
    // An edit that stays in the state (a validation retry) is chained first.
    val root = "root"
    val form = "form"
    val stateRoot = ExploredState(root, emptyList(), 0, AbstractState(root, emptyList()), "root")
    val stateForm =
      ExploredState(
        form,
        listOf(UiAction.Click(UiTarget(text = "Open"))),
        1,
        AbstractState(form, emptyList()),
        "form",
        listOf("novel"),
      )
    val open = UiAction.Click(UiTarget(text = "Open"))
    val retry = UiAction.SetText(UiTarget(hint = "Name"), "")
    val submit = UiAction.Click(UiTarget(text = "Submit"))
    val edges =
      listOf(
        ExploredEdge(root, form, "{\"text\": \"Open\"} click", "click 'Open'", open, 1),
        ExploredEdge(
          form,
          "TERMINAL",
          "{\"text\": \"Submit\"} click",
          "click 'Submit'",
          submit,
          2,
          terminalEffect = "intent x",
        ),
        ExploredEdge(
          form,
          form,
          "{\"hint\": \"Name\"} set_text:empty",
          "set_text:empty 'Name'",
          retry,
          2,
        ),
      )
    val result =
      TraceSynthesizer.cover(
        ExplorationResult(root, mapOf(root to stateRoot, form to stateForm), edges, 0),
        options = SynthesisOptions(SynthesisMode.EDGES),
      )

    assertThat(result.chained).hasSize(1)
    assertThat(result.chained[0].actions).containsExactly(open, retry, submit).inOrder()
    assertThat(result.expected["auto_00"]).containsExactly(form, form, "TERMINAL").inOrder()
  }

  @Test
  fun scrollThatLoopsBackEndsItsTrace() {
    // A list that scrolls without changing its abstract state, and a long click into a menu: the
    // long click is not chained after the scrolls, which move the row it targets.
    val root = "root"
    val menu = "menu"
    val stateRoot = ExploredState(root, emptyList(), 0, AbstractState(root, emptyList()), "root")
    val longClick = UiAction.LongClick(UiTarget(text = "Row"))
    val stateMenu =
      ExploredState(
        menu,
        listOf(longClick),
        1,
        AbstractState(menu, emptyList()),
        "menu",
        listOf("novel"),
      )
    val list = UiTarget(text = "Row", scrollable = true)
    val up = UiAction.Swipe(list, SwipeDirection.UP)
    val down = UiAction.Swipe(list, SwipeDirection.DOWN)
    val open = UiAction.Click(UiTarget(text = "Open"))
    val edges =
      listOf(
        ExploredEdge(root, root, "list scroll_up", "scroll_up 'Row'", up, 1),
        ExploredEdge(root, root, "list scroll_down", "scroll_down 'Row'", down, 1),
        ExploredEdge(root, menu, "row long_click", "long_click 'Row'", longClick, 1),
        ExploredEdge(
          menu,
          "TERMINAL",
          "{\"text\": \"Open\"} click",
          "click 'Open'",
          open,
          2,
          terminalEffect = "intent x",
        ),
      )
    val result =
      TraceSynthesizer.cover(
        ExplorationResult(root, mapOf(root to stateRoot, menu to stateMenu), edges, 0),
        options = SynthesisOptions(SynthesisMode.EDGES),
      )

    assertThat(result.chained.map { it.actions })
      .containsExactly(listOf(longClick, open), listOf(up), listOf(down))
      .inOrder()
  }

  @Test
  fun gestureKeyDropsIndexAndEditValue() {
    assertThat(TraceSynthesizer.gestureKey("{\"index\": 1, \"text\": \"More\"} click"))
      .isEqualTo("{\"text\": \"More\"} click")
    assertThat(TraceSynthesizer.gestureKey("{\"hint\": \"Name\"} set_text:custom:0a1b2c3d"))
      .isEqualTo("{\"hint\": \"Name\"} set_text:valid")
    assertThat(TraceSynthesizer.gestureKey("{\"hint\": \"Name\"} set_text:empty"))
      .isEqualTo("{\"hint\": \"Name\"} set_text:empty")
  }

  @Test
  fun autoTracesOfAnotherFormatVersionAreRejected() {
    val error =
      assertThrows(IllegalStateException::class.java) {
        AutoTracesJson.read("{\"version\": 99, \"rootHash\": \"\", \"traces\": []}")
      }
    assertThat(error.message).contains("format version 99")
  }

  @Test
  fun migratedCaptureReplaysPersistedBaselineTraces() {
    val baseDir = folder.newFolder("baseline_capture")
    val migratedDir = folder.newFolder("migrated_capture")

    val legacySeam =
      object : VerifierSeam() {
        override val autoTraces = true

        override fun seed() {}

        override fun launchIntent(context: Context) =
          Intent(context, SampleActivity::class.java)
            .putExtra(SampleActivity.VARIANT, SampleActivity.LEGACY)

        override fun migrationTargets(activity: Activity) = emptyList<View>()

        override fun profiles() = listOf(DisplayProfile.PHONE_COMPACT)
      }

    // 1. Capture baseline: generates and persists autotraces.json
    System.setProperty(VerifierCapture.AUTOTRACES_PROPERTY, VerifierCapture.EXPLORE)
    val legacyCaptures =
      try {
        capture.capture(legacySeam, baseDir)
      } finally {
        System.clearProperty(VerifierCapture.AUTOTRACES_PROPERTY)
      }
    val baselineTraces = legacyCaptures.values.first().traces
    assertThat(baselineTraces).isNotEmpty()

    val persistedFile =
      File(File(baseDir, DisplayProfile.PHONE_COMPACT.name), AutoTracesJson.AUTOTRACES_FILE)
    assertThat(persistedFile.isFile).isTrue()

    // 2. Capture migrated pointing to baselineDir: replays exact baseline traces without exploring
    val migratedSeam =
      object : VerifierSeam() {
        override val autoTraces = true

        override fun seed() {}

        override fun launchIntent(context: Context) =
          Intent(context, SampleActivity::class.java)
            .putExtra(SampleActivity.VARIANT, SampleActivity.MIGRATED)

        override fun migrationTargets(activity: Activity) =
          listOf(activity.findViewById<View>(android.R.id.content))

        override fun profiles() = listOf(DisplayProfile.PHONE_COMPACT)
      }

    System.setProperty(VerifierCapture.BASELINE_DIRECTORY_PROPERTY, baseDir.path)
    val migratedCaptures =
      try {
        capture.capture(migratedSeam, migratedDir)
      } finally {
        System.clearProperty(VerifierCapture.BASELINE_DIRECTORY_PROPERTY)
      }
    val migratedTraces = migratedCaptures.values.first().traces

    assertThat(migratedTraces.map { it.name }).isEqualTo(baselineTraces.map { it.name })
  }

  // Depth coverage policy (SynthesisMode.DEPTH, DepthCoverage).

  private fun depthState(h: String, depth: Int = 0) =
    ExploredState(h, List(depth) { UiAction.PressBack }, depth, AbstractState(h, emptyList()), h)

  private fun click(text: String) = UiAction.Click(UiTarget(text = text))

  private fun depthEdge(src: String, dst: String, text: String, terminalEffect: String? = null) =
    ExploredEdge(
      src,
      dst,
      "{\"text\": \"$text\"} click",
      "click '$text'",
      click(text),
      1,
      terminalEffect,
    )

  private fun depthGraph(
    states: List<String>,
    edges: List<ExploredEdge>,
    unprobed: List<ExploredEdge> = emptyList(),
  ): ExplorationResult {
    val map = LinkedHashMap<String, ExploredState>()
    for (h in states) map[h] = depthState(h)
    return ExplorationResult(states.first(), map, edges, 0, unprobed = unprobed)
  }

  private fun unprobedEdge(src: String, text: String) =
    ExploredEdge(
      src,
      TraceExplorer.UNPROBED,
      "{\"text\": \"$text\"} click",
      "click '$text'",
      click(text),
      2,
    )

  @Test
  fun depthIsTheFewestActionsFromTheOpenedScreenInTheGraph() {
    // Exploration first reached C through A and B (its recorded depth is 3), but root -> C is one
    // action.
    val g =
      depthGraph(
        listOf("root", "A", "B", "C", "D"),
        listOf(
          depthEdge("root", "A", "a"),
          depthEdge("A", "B", "b"),
          depthEdge("B", "C", "c"),
          depthEdge("root", "C", "shortcut"),
          depthEdge("C", "root", "home"),
        ),
      )

    assertThat(DepthCoverage.stateDepths(g))
      .containsExactly("root", 0, "A", 1, "C", 1, "B", 2)
      .inOrder()
  }

  @Test
  fun depthPolicyCoversEveryShortPrefixAndExcludesOnlyTerminalAndUnresolvedActions() {
    val g =
      depthGraph(
        listOf("root", "A", "B", "C", "D"),
        listOf(
          depthEdge("root", "A", "open"),
          depthEdge("root", "TERMINAL", "finish", terminalEffect = "FINISH"),
          depthEdge("root", "UNRESOLVED:NOT_FOUND", "disabled"),
          depthEdge("A", "root", "back"),
          depthEdge("A", "B", "next"),
          depthEdge("B", "B", "toggle"),
          depthEdge("B", "C", "deeper"),
          depthEdge("C", "D", "x"),
        ),
        unprobed = listOf(unprobedEdge("C", "y"), unprobedEdge("C", "z"), unprobedEdge("D", "w")),
      )

    val result = TraceSynthesizer.cover(g)
    val plan = checkNotNull(result.depthPlan) { "Expected depthPlan" }

    // Pairs at depth 0..2: open, back, next, toggle, deeper; depth 3 adds x, y, z (D is depth 4).
    assertThat(plan.d3.map { it.label })
      .containsExactly(
        "click 'open'",
        "click 'back'",
        "click 'next'",
        "click 'toggle'",
        "click 'deeper'",
      )
    assertThat(plan.d4).hasSize(8)
    assertThat(plan.excluded.map { Pair(it.pair.label, it.reason.substringBefore(':')) })
      .containsExactly(
        Pair("click 'finish'", "terminal"),
        Pair("click 'disabled'", "not actionable"),
      )
    assertThat(plan.plannedD3).isEqualTo(5)
    // One chained trace covers depth<=3 and already half of depth<=4 (5 of 8): the edge top-up adds
    // one trace for C -> D, the only state transition not taken yet.
    assertThat(result.chained.map { it.actions })
      .containsExactly(
        listOf(
          click("open"),
          click("back"),
          click("open"),
          click("next"),
          click("toggle"),
          click("deeper"),
        ),
        listOf(click("open"), click("next"), click("deeper"), click("x")),
      )
      .inOrder()
    assertThat(plan.edgeTraces).containsExactly("auto_01")
  }

  @Test
  fun depthPolicyAddsDepthFourTracesUntilHalfIsCovered() {
    val g =
      depthGraph(
        listOf("root", "A", "B", "C"),
        listOf(
          depthEdge("root", "A", "open"),
          depthEdge("A", "B", "next"),
          depthEdge("B", "C", "go"),
        ),
        unprobed = List(6) { unprobedEdge("C", "u$it") },
      )

    val result = TraceSynthesizer.cover(g)
    val plan = checkNotNull(result.depthPlan) { "Expected depthPlan" }

    // depth<=4 has 9 pairs (3 + the 6 actions of C): 5 are needed, so 2 traces end with one of C's.
    assertThat(plan.d4).hasSize(9)
    assertThat(result.chained.map { it.actions.last() })
      .containsExactly(click("go"), click("u0"), click("u1"))
      .inOrder()
    assertThat(result.expected.getValue("auto_01").last()).isEqualTo(TraceExplorer.UNPROBED)
    assertThat(plan.plannedD4).isEqualTo(5)
    assertThat(plan.edgeTraces).isEmpty()
  }

  @Test
  fun depthPolicyEndsATraceWithAnUntakenTerminalEdgeAtNoTraceCost() {
    val g =
      depthGraph(
        listOf("root", "A"),
        listOf(
          depthEdge("root", "A", "open"),
          depthEdge("A", "TERMINAL", "done", terminalEffect = "FINISH"),
        ),
      )

    val result = TraceSynthesizer.cover(g)

    assertThat(result.chained.map { it.actions })
      .containsExactly(listOf(click("open"), click("done")))
    assertThat(result.expected.getValue("auto_00")).containsExactly("A", "TERMINAL").inOrder()
  }

  @Test
  fun depthPolicyNeverExceedsTheTraceCapCountingHandWrittenTraces() {
    // 100 actions of the opened screen that exploration did not probe: one trace each.
    val g =
      depthGraph(
        listOf("root"),
        emptyList(),
        unprobed = List(100) { unprobedEdge("root", "item $it") },
      )

    val alone = TraceSynthesizer.cover(g)
    val withSeam = TraceSynthesizer.cover(g, options = SynthesisOptions(reservedTraces = 30))
    val lowerCap =
      TraceSynthesizer.cover(g, options = SynthesisOptions(maxTraces = 10, reservedTraces = 4))
    val noRoom = TraceSynthesizer.cover(g, options = SynthesisOptions(reservedTraces = 85))

    assertThat(alone.chained).hasSize(DepthCoverage.TRACE_CAP)
    assertThat(withSeam.chained).hasSize(DepthCoverage.TRACE_CAP - 30)
    val withSeamPlan = checkNotNull(withSeam.depthPlan) { "Expected depthPlan for withSeam" }
    assertThat(withSeamPlan.plannedD3).isEqualTo(50)
    assertThat(lowerCap.chained).hasSize(6)
    assertThat(noRoom.chained).isEmpty()
    // 80 is only the default: a larger cap is honored.
    val raised = TraceSynthesizer.cover(g, options = SynthesisOptions(maxTraces = 95))
    assertThat(raised.chained).hasSize(95)
    val raisedPlan = checkNotNull(raised.depthPlan) { "Expected depthPlan for raised" }
    assertThat(raisedPlan.traceCap).isEqualTo(95)
    assertThat(SynthesisOptions(maxTraces = 200).effectiveMaxTraces()).isEqualTo(200)
    assertThat(SynthesisOptions(reservedTraces = 30).effectiveMaxTraces()).isEqualTo(50)
  }

  @Test
  fun depthPolicyTopsUpAtMostTwentyEdgeTracesAndOnlyAfterBothTargets() {
    // 30 branches root -a_i-> S_i -b-> T_i -c-> U_i -d-> V_i -e-> W_i, no way back: depth<=3 takes
    // one trace per branch (30), depth<=4 is then 90 of 120, and each untaken transition U_i -> V_i
    // needs its own trace: the top-up stops at 20.
    val states = mutableListOf("root")
    val edges = mutableListOf<ExploredEdge>()
    for (i in 0 until 30) {
      states.addAll(listOf("S$i", "T$i", "U$i", "V$i", "W$i"))
      edges.add(depthEdge("root", "S$i", "a$i"))
      edges.add(depthEdge("S$i", "T$i", "b$i"))
      edges.add(depthEdge("T$i", "U$i", "c$i"))
      edges.add(depthEdge("U$i", "V$i", "d$i"))
      edges.add(depthEdge("V$i", "W$i", "e$i"))
    }
    val g = depthGraph(states, edges)

    val full = TraceSynthesizer.cover(g)
    val tight = TraceSynthesizer.cover(g, options = SynthesisOptions(reservedTraces = 55))

    val fullPlan = checkNotNull(full.depthPlan) { "Expected depthPlan for full" }
    assertThat(fullPlan.plannedD3).isEqualTo(90)
    assertThat(fullPlan.edgeTraces).hasSize(DepthCoverage.EDGE_TOP_UP)
    assertThat(full.chained).hasSize(30 + DepthCoverage.EDGE_TOP_UP)
    // 25 auto traces cannot cover depth<=3: no edge traces then.
    assertThat(tight.chained).hasSize(25)
    val tightPlan = checkNotNull(tight.depthPlan) { "Expected depthPlan for tight" }
    assertThat(tightPlan.plannedD3).isEqualTo(75)
    assertThat(tightPlan.edgeTraces).isEmpty()
    // The edge top-up is configurable: 5 traces, or none.
    val edgeTopUpPlan =
      checkNotNull(TraceSynthesizer.cover(g, options = SynthesisOptions(edgeTopUp = 5)).depthPlan) {
        "Expected depthPlan for edgeTopUp"
      }
    assertThat(edgeTopUpPlan.edgeTraces).hasSize(5)
    assertThat(TraceSynthesizer.cover(g, options = SynthesisOptions(edgeTopUp = 0)).chained)
      .hasSize(30)
  }

  @Test
  fun depthPolicyReportCountsOnlyStepsThatActedOnThePlannedState() {
    val g =
      depthGraph(
        listOf("root", "A", "B", "C"),
        listOf(
          depthEdge("root", "A", "open"),
          depthEdge("A", "B", "next"),
          depthEdge("B", "C", "go"),
          depthEdge("root", "TERMINAL", "finish", terminalEffect = "FINISH"),
        ),
      )
    val result = TraceSynthesizer.cover(g)
    val plan = checkNotNull(result.depthPlan) { "Expected depthPlan" }
    val screen =
      CaptureResult(
        density = 1f,
        conditions = CaptureConditions(360, 640, 1f, CaptureConditions.LayoutDirection.LTR, false),
        state = ScreenState(aspects = emptyList()),
      )
    val trace = result.chained.single()
    val steps = trace.actions.map { StepCapture(it, TargetResolution.RESOLVED) }
    val captured = listOf(TraceCapture(trace.name, screen, steps = steps))

    val clean = plan.evaluate(captured, listOf(TraceValidation(trace.name, null, emptyList())), 5)
    // Step 1 reached another state than predicted: step 2 acted on an unplanned state.
    val mismatch = plan.evaluate(captured, listOf(TraceValidation(trace.name, null, listOf(1))), 5)
    val unresolved = plan.evaluate(captured, listOf(TraceValidation(trace.name, 1, emptyList())), 5)
    val overCap =
      plan.evaluate(captured, listOf(TraceValidation(trace.name, null, emptyList())), 81)

    assertThat(clean.d3.exercised).isEqualTo(3)
    assertThat(clean.policySatisfied).isTrue()
    assertThat(clean.d3.excluded.single().reason).isEqualTo("terminal: FINISH")
    assertThat(mismatch.d3.exercised).isEqualTo(2)
    assertThat(mismatch.d3.missing.single().label).isEqualTo("click 'go'")
    assertThat(mismatch.policySatisfied).isFalse()
    assertThat(unresolved.d3.exercised).isEqualTo(1)
    assertThat(overCap.policySatisfied).isFalse()
    val json = clean.toJson().toString()
    assertThat(json).contains("\"policy_satisfied\":true")
    assertThat(json).contains("\"trace_cap\":80")
    assertThat(json).contains("\"reason\":\"terminal: FINISH\"")
  }

  @Test
  fun suggestedTracesAreSeamKotlinWithFreshNames() {
    val traces =
      listOf(
        UiTrace(
          "cov_02",
          listOf(
            UiAction.Click(UiTarget(text = "Say \"hi\" \$x")),
            UiAction.SetText(UiTarget(hint = "Email", within = UiTarget(text = "Row")), "a\\b"),
            UiAction.Swipe(UiTarget(scrollable = true), SwipeDirection.UP),
            UiAction.Toggle(UiTarget(checkable = true, index = 1)),
            UiAction.PressBack,
          ),
        )
      )

    val kotlin = SuggestedTraces.kotlin(traces, mapOf("cov_02" to "pairs: x"), listOf("summary"))

    assertThat(kotlin).contains("val SUGGESTED_TRACES: List<UiTrace> =")
    assertThat(kotlin).contains("    // pairs: x\n    UiTrace(\n      \"cov_02\",")
    assertThat(kotlin).contains("UiAction.Click(UiTarget(text = \"Say \\\"hi\\\" \\\$x\"))")
    assertThat(kotlin)
      .contains(
        "UiAction.SetText(UiTarget(hint = \"Email\", within = UiTarget(text = \"Row\"))," +
          " \"a\\\\b\")"
      )
    assertThat(kotlin).contains("UiAction.Swipe(UiTarget(scrollable = true), SwipeDirection.UP)")
    assertThat(kotlin).contains("UiAction.Toggle(UiTarget(checkable = true, index = 1))")
    assertThat(kotlin).contains("        UiAction.PressBack,\n")
    // Numbered after the suggestions a seam already holds; edge traces are numbered apart.
    val existing = listOf("login", "cov_00", "cov_01", "cov_edge_00")
    assertThat(
        SuggestedTraces.names(
          SuggestedTraces.DEPTH_PREFIX,
          2,
          existing,
          exclude = SuggestedTraces.EDGE_PREFIX,
        )
      )
      .containsExactly("cov_02", "cov_03")
      .inOrder()
    assertThat(SuggestedTraces.names(SuggestedTraces.EDGE_PREFIX, 1, existing))
      .containsExactly("cov_edge_01")
  }

  @Test
  fun depthPlanSkipsWhatHandWrittenTracesAlreadyExercise() {
    val g =
      depthGraph(
        listOf("root", "A", "B"),
        listOf(
          depthEdge("root", "A", "open"),
          depthEdge("A", "root", "back"),
          depthEdge("root", "B", "other"),
        ),
      )
    val cls = { text: String -> "{\"text\": \"$text\"} click" }
    val hand =
      HandScore(
        pairs = setOf(Pair("root", cls("open")), Pair("A", cls("back"))),
        transitions = setOf(Pair("root", "A"), Pair("A", "root")),
        terminals = emptySet(),
        notes = emptyList(),
      )

    val plan =
      DepthCoverage.plan(
        g,
        reservedTraces = 3,
        already = hand,
        edgeTracesSoFar = DepthCoverage.EDGE_TOP_UP,
      )
    val report =
      plan.evaluateHand(hand, listOf("a", "b", "cov_edge_00"), "phone_compact/suggested_traces.kt")

    // Only "other" is left; the edge top-up is already used up by the seam's edge traces.
    val all = DepthCoverage.edgesOf(g)
    assertThat(plan.steps.map { st -> st.map { all[it].label } })
      .containsExactly(listOf("click 'other'"))
    assertThat(plan.edgeTraceIndices).isEmpty()
    assertThat(report.d3.exercised).isEqualTo(2)
    assertThat(report.d3.discovered).isEqualTo(3)
    assertThat(report.tracesTotal).isEqualTo(3)
    assertThat(report.edgeTracesAdded).isEqualTo(1)
    assertThat(report.suggestedTraces).isEqualTo(1)
    assertThat(report.toJson().toString())
      .contains("\"suggested_traces\":{\"count\":1,\"edge_traces\":0,")
  }

  @Test
  fun anotherProfileScoresTheStepsThatResolveThereAsOnTheExploredProfile() {
    val a = Pair("root", "open")
    val b = Pair("A", "next")
    val explored =
      HandScore(
        pairs = setOf(a, b),
        transitions = setOf(Pair("root", "A")),
        terminals = emptySet(),
        notes = emptyList(),
        steps =
          mapOf(
            "t" to
              listOf(ScoredStep(pair = a, transition = Pair("root", "A")), ScoredStep(pair = b))
          ),
      )
    val screen =
      CaptureResult(
        density = 1f,
        conditions = CaptureConditions(360, 640, 1f, CaptureConditions.LayoutDirection.LTR, false),
        state = ScreenState(aspects = emptyList()),
      )
    fun step(r: TargetResolution) = StepCapture(click("x"), r)
    val ok = TargetResolution.RESOLVED
    val missing = TargetResolution.entries.first { it != ok }

    val all =
      DepthCoverage.scoreLike(
        explored,
        listOf(TraceCapture("t", screen, steps = listOf(step(ok), step(ok)))),
        "tablet",
      )
    val half =
      DepthCoverage.scoreLike(
        explored,
        listOf(TraceCapture("t", screen, steps = listOf(step(ok), step(missing)))),
        "tablet",
      )

    assertThat(all.pairs).containsExactly(a, b)
    assertThat(half.pairs).containsExactly(a)
    assertThat(half.notes.single()).contains("t step 1")
  }
}
