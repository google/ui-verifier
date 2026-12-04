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
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.CaptureFiles
import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.aspect.Fact
import com.google.uiverification.aspect.LegacyNondeterminism
import com.google.uiverification.aspect.TraceShard
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.diff.EquivalenceMatcher
import com.google.uiverification.diff.EquivalenceReport
import com.google.uiverification.diff.TraceCoverage
import com.google.uiverification.diff.Verdict
import java.io.File
import kotlin.math.roundToInt
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/**
 * The auto-trace capture end to end on the sample: the legacy app is explored once (in shard 0 of a
 * sharded capture), its baseline is a replay checked by a second one, and the migrated app's replay
 * is sharded and merged with every auto trace.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AutoTraceCaptureTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
  @get:Rule val folder = TemporaryFolder()

  /**
   * The sample with auto traces and a state probe that counts the launches of the JVM, as a
   * database id does: it differs between any two replays.
   */
  private open class AutoSeam(private val variant: String) : VerifierSeam() {
    override val autoTraces = true

    // The edge cover: these tests are about exploring and replaying, and the legacy and migrated
    // samples differ on a second click of Show, which the depth policy takes.
    override val traceSynthesis = SynthesisMode.EDGES

    override fun seed() {
      launches++
    }

    override fun launchIntent(context: Context): Intent =
      Intent(context, SampleActivity::class.java).putExtra(SampleActivity.VARIANT, variant)

    override fun migrationTargets(activity: Activity): List<View> =
      listOf(activity.findViewById(android.R.id.content))

    override fun traces(): List<UiTrace> = listOf(SampleSeam.SHOW_DETAILS)

    override fun profiles(): List<DisplayProfile> = listOf(DisplayProfile.PHONE_COMPACT)

    override fun stateProbe(): List<Fact> = listOf(Fact("launch", "launch number $launches"))
  }

  /** The sample under two profiles. */
  private class TwoProfileSeam(variant: String) : AutoSeam(variant) {
    override fun profiles(): List<DisplayProfile> =
      listOf(DisplayProfile.PHONE_COMPACT, DisplayProfile.TABLET)
  }

  @Before
  fun resetLaunches() {
    launches = 0
  }

  @After
  fun clearProperties() {
    System.clearProperty(VerifierCapture.AUTOTRACES_PROPERTY)
    System.clearProperty(VerifierCapture.BASELINE_DIRECTORY_PROPERTY)
    System.clearProperty(VerifierCapture.EXPLORE_EVERY_PROFILE_PROPERTY)
    System.clearProperty(VerifierCapture.COVERAGE_EXPLORE_PROPERTY)
    System.clearProperty(ExplorationBudget.MAX_PROBES_PROPERTY)
  }

  @Test
  fun exploreTheFirstProfileAndReplayItsTracesOnTheOthers() {
    val capture = VerifierCapture(rule)
    val legacy = File(folder.root, "legacy")
    val migrated = File(folder.root, "migrated")

    System.setProperty(VerifierCapture.AUTOTRACES_PROPERTY, VerifierCapture.EXPLORE)
    val unusedLegacy = capture.capture(TwoProfileSeam(SampleActivity.LEGACY), legacy)
    val first = File(legacy, DisplayProfile.PHONE_COMPACT.name)
    val other = File(legacy, DisplayProfile.TABLET.name)
    assertThat(File(first, AutoTracesJson.EXPLORATION_FILE).isFile).isTrue()
    // The tablet replays the phone's auto traces: no exploration of its own.
    assertThat(File(other, AutoTracesJson.EXPLORATION_FILE).exists()).isFalse()
    assertThat(File(other, VerifierCapture.TIMINGS_FILE).readText())
      .contains("\"exploredOn\": \"${DisplayProfile.PHONE_COMPACT.name}\"")
    val traces = { dir: File ->
      AutoTracesJson.read(File(dir, AutoTracesJson.AUTOTRACES_FILE).readText()).traces
    }
    assertThat(traces(other)).isNotEmpty()
    assertThat(traces(other)).isEqualTo(traces(first))
    val captures = CaptureFiles.read(legacy)
    assertThat(captures.getValue(DisplayProfile.TABLET).traces.map { it.name })
      .isEqualTo(captures.getValue(DisplayProfile.PHONE_COMPACT).traces.map { it.name })
    // Its baseline is checked by a second replay, as the explored profile's is.
    assertThat(
        checkNotNull(captures.getValue(DisplayProfile.TABLET).nondeterminism).facts.map { it.kind }
      )
      .contains("launch")
    assertThat(File(other, TraceCoverage.COVERAGE_TEXT_FILE).readText())
      .contains("explored on phone_compact")

    System.clearProperty(VerifierCapture.AUTOTRACES_PROPERTY)
    System.setProperty(VerifierCapture.BASELINE_DIRECTORY_PROPERTY, legacy.path)
    val unusedMigrated = capture.capture(TwoProfileSeam(SampleActivity.MIGRATED), migrated)
    assertThat(EquivalenceMatcher.match(legacy, migrated).verdict).isEqualTo(Verdict.MATCHED)

    // With the flag, every profile is explored.
    System.clearProperty(VerifierCapture.BASELINE_DIRECTORY_PROPERTY)
    System.setProperty(VerifierCapture.AUTOTRACES_PROPERTY, VerifierCapture.EXPLORE)
    System.setProperty(VerifierCapture.EXPLORE_EVERY_PROFILE_PROPERTY, "true")
    val unusedEveryProfile = capture.capture(TwoProfileSeam(SampleActivity.LEGACY), legacy)
    assertThat(File(other, AutoTracesJson.EXPLORATION_FILE).isFile).isTrue()
  }

  /** [TwoProfileSeam] with the default synthesis mode, the depth coverage policy. */
  private class DepthSeam(variant: String) : AutoSeam(variant) {
    override val traceSynthesis = SynthesisMode.DEPTH

    override fun profiles(): List<DisplayProfile> =
      listOf(DisplayProfile.PHONE_COMPACT, DisplayProfile.TABLET)
  }

  @Test
  fun depthPolicyIsReportedOnTheExploredProfileAndOnTheProfilesThatReplayIt() {
    val capture = VerifierCapture(rule)
    val legacy = File(folder.root, "legacy")

    System.setProperty(VerifierCapture.AUTOTRACES_PROPERTY, VerifierCapture.EXPLORE)
    val unusedLegacy = capture.capture(DepthSeam(SampleActivity.LEGACY), legacy)

    for (profile in listOf(DisplayProfile.PHONE_COMPACT, DisplayProfile.TABLET)) {
      val dir = File(legacy, profile.name)
      val policy =
        Json.parseToJsonElement(File(dir, TraceCoverage.COVERAGE_JSON_FILE).readText())
          .let { it as JsonObject }
          .getValue("depth_policy")
          .toString()
      assertThat(policy).contains("\"policy_satisfied\":true")
      assertThat(policy).contains("\"trace_cap\":80")
      // Show, Show again, and back from the details are the pairs of depth<=3; back on the opened
      // screen leaves the app.
      assertThat(policy).contains("\"discovered\":3,\"exercised\":3")
      assertThat(File(dir, TraceCoverage.COVERAGE_TEXT_FILE).readText())
        .contains("depth policy: SATISFIED")
    }
    assertThat(
        File(File(legacy, DisplayProfile.PHONE_COMPACT.name), AutoTracesJson.EXPLORATION_FILE)
          .readText()
      )
      .contains("depthPlan")
  }

  /** The sample with hand-written traces only, without auto traces. */
  private class HandSeam(private val hand: List<UiTrace>) : VerifierSeam() {
    override fun seed() {}

    override fun launchIntent(context: Context): Intent =
      Intent(context, SampleActivity::class.java)
        .putExtra(SampleActivity.VARIANT, SampleActivity.LEGACY)

    override fun migrationTargets(activity: Activity): List<View> =
      listOf(activity.findViewById(android.R.id.content))

    override fun traces(): List<UiTrace> = hand

    override fun profiles(): List<DisplayProfile> =
      listOf(DisplayProfile.PHONE_COMPACT, DisplayProfile.TABLET)
  }

  private fun depthPolicyOf(dir: File): JsonObject =
    (Json.parseToJsonElement(File(dir, TraceCoverage.COVERAGE_JSON_FILE).readText()) as JsonObject)
      .getValue("depth_policy") as JsonObject

  @Test
  fun coverageExplorationScoresHandWrittenTracesAndSuggestsTheMissingOnes() {
    val capture = VerifierCapture(rule)
    val first = File(folder.root, "first")
    val second = File(folder.root, "second")
    val phone = DisplayProfile.PHONE_COMPACT.name

    System.setProperty(VerifierCapture.COVERAGE_EXPLORE_PROPERTY, "true")
    try {
      val unusedFirst = capture.capture(HandSeam(listOf(SampleSeam.SHOW_DETAILS)), first)
      val policy = depthPolicyOf(File(first, phone)).toString()
      // Show is exercised; Show again and back from the details are not.
      assertThat(policy).contains("\"discovered\":3,\"exercised\":1")
      assertThat(policy).contains("\"policy_satisfied\":false")
      assertThat(policy).contains("\"file\":\"$phone/${SuggestedTraces.FILE}\"")
      val kotlin = File(File(first, phone), SuggestedTraces.FILE).readText()
      assertThat(kotlin).contains("UiTrace(\n      \"cov_00\",")
      assertThat(kotlin).contains("UiAction.Click(UiTarget(text = \"Show\"))")
      // The traces stay the seam's own: no auto traces are captured or persisted.
      assertThat(
          CaptureFiles.read(first).getValue(DisplayProfile.PHONE_COMPACT).traces.map { it.name }
        )
        .containsExactly(SampleSeam.SHOW_DETAILS.name)
      assertThat(File(File(first, phone), AutoTracesJson.AUTOTRACES_FILE).exists()).isFalse()
      assertThat(File(File(first, phone), VerifierCapture.COVERAGE_EXPLORATION_FILE).isFile)
        .isTrue()
      // Every suggested trace was replayed on every profile and ran whole.
      assertThat(File(File(first, phone), VerifierCapture.SUGGESTED_CHECK_FILE).readText())
        .contains(": 0 traces cut, 0 steps dropped")
      // The tablet is scored by correspondence with the phone and gets no file of its own.
      assertThat(depthPolicyOf(File(first, DisplayProfile.TABLET.name)).toString())
        .contains("\"discovered\":3,\"exercised\":1")
      assertThat(File(File(first, DisplayProfile.TABLET.name), SuggestedTraces.FILE).exists())
        .isFalse()

      // The suggested traces, frozen into the seam as the file has them, satisfy the policy.
      val exploration = capture.explore(HandSeam(emptyList()))
      val plan = DepthCoverage.plan(exploration, reservedTraces = 0)
      val steps = DepthCoverage.edgesOf(exploration)
      val names = SuggestedTraces.names(SuggestedTraces.DEPTH_PREFIX, plan.steps.size, emptyList())
      val frozen = plan.steps.mapIndexed { k, st -> UiTrace(names[k], st.map { steps[it].action }) }
      val unusedSecond = capture.capture(HandSeam(frozen), second)
      for (profile in listOf(DisplayProfile.PHONE_COMPACT, DisplayProfile.TABLET)) {
        val again = depthPolicyOf(File(second, profile.name)).toString()
        assertThat(again).contains("\"policy_satisfied\":true")
        assertThat(again).contains("\"discovered\":3,\"exercised\":3")
      }
      assertThat(depthPolicyOf(File(second, phone)).toString()).contains("\"count\":0")
    } finally {
      System.clearProperty(VerifierCapture.COVERAGE_EXPLORE_PROPERTY)
    }
  }

  @Test
  fun exploreOnceShardTheReplayAndMergeEveryAutoTrace() {
    val capture = VerifierCapture(rule)
    val profile = DisplayProfile.PHONE_COMPACT
    val legacy = File(folder.root, "legacy")
    val migrated = File(folder.root, "migrated")

    System.setProperty(VerifierCapture.AUTOTRACES_PROPERTY, VerifierCapture.EXPLORE)
    // Shard 1 of a sharded explore capture does nothing; shard 0 explores, unsharded.
    assertThat(capture.capture(AutoSeam(SampleActivity.LEGACY), legacy, shard = TraceShard(1, 2)))
      .isEmpty()
    assertThat(File(legacy, profile.name).exists()).isFalse()
    val unusedShard0 =
      capture.capture(AutoSeam(SampleActivity.LEGACY), legacy, shard = TraceShard(0, 2))
    val legacyDir = File(legacy, profile.name)
    assertThat(File(legacyDir, CaptureFiles.TRACES_FILE).isFile).isTrue()
    assertThat(File(legacyDir, AutoTracesJson.AUTOTRACES_FILE).isFile).isTrue()
    val legacyFiles = checkNotNull(legacyDir.list()) { "Legacy directory listing is null" }
    assertThat(legacyFiles.filter { it.startsWith(CaptureFiles.SHARD_FILE_PREFIX) }).isEmpty()
    // The wall time of each phase, for the cost of the second replay.
    assertThat(File(legacyDir, VerifierCapture.TIMINGS_FILE).readText()).contains("replay2Ms")

    val baseline = CaptureFiles.read(legacy).getValue(profile)
    val names = baseline.traces.map { it.name }
    assertThat(names.first()).isEqualTo(SampleSeam.SHOW_DETAILS.name)
    assertThat(names.filter { it.startsWith(VerifierCapture.AUTO_TRACE_PREFIX) }).isNotEmpty()
    // The launch counter differs between the two legacy replays: it is legacy nondeterminism.
    val nondeterminism = checkNotNull(baseline.nondeterminism)
    assertThat(File(legacyDir, LegacyNondeterminism.FILE).isFile).isTrue()
    assertThat(nondeterminism.facts.map { it.kind }.toSet()).containsExactly("launch")
    // The capture says so where the developer looks, instead of only masking the value.
    assertThat(File(legacyDir, TraceCoverage.COVERAGE_TEXT_FILE).readText())
      .contains("WARNING: legacy state probe launch[0] of trace")

    System.clearProperty(VerifierCapture.AUTOTRACES_PROPERTY)
    System.setProperty(VerifierCapture.BASELINE_DIRECTORY_PROPERTY, legacy.path)
    for (index in 0 until 2) {
      capture.capture(AutoSeam(SampleActivity.MIGRATED), migrated, shard = TraceShard(index, 2))
    }
    CaptureFiles.mergeShards(migrated)

    val replayed = CaptureFiles.read(migrated).getValue(profile)
    assertThat(replayed.traces.map { it.name }).isEqualTo(names)
    val report = EquivalenceMatcher.match(legacy, migrated)
    assertThat(report.verdict).isEqualTo(Verdict.MATCHED)
  }

  @Test
  fun coverageExplorationUpdatesSuggestedSummaryCommentsAndPlanAfterReplayCut() {
    val capture = VerifierCapture(rule)
    val dir = File(folder.root, "coverage_cut")
    val phone = DisplayProfile.PHONE_COMPACT.name
    val crashingDetailsSeam =
      object : VerifierSeam() {
        override fun seed() {}

        override fun launchIntent(context: Context): Intent =
          Intent(context, SampleActivity::class.java)
            .putExtra(SampleActivity.VARIANT, SampleActivity.LEGACY)

        override fun onLaunched(activity: Activity) {
          val root = FrameLayout(activity).apply { setBackgroundColor(AndroidColor.WHITE) }

          fun render(stage: String) {
            root.removeAllViews()
            val col = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            when (stage) {
              "init" -> col.addView(sampleButton(activity, "Open") { render("details") })
              "details" -> {
                col.addView(sampleButton(activity, "Safe") { render("saved") })
                col.addView(sampleButton(activity, "Boom") { throw IllegalStateException("boom") })
              }
              else -> col.addView(sampleLabel(activity, "Saved"))
            }
            root.addView(col, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
          }

          render("init")
          activity.setContentView(root)
        }

        override fun migrationTargets(activity: Activity): List<View> =
          listOf(activity.findViewById(android.R.id.content))

        override fun profiles(): List<DisplayProfile> = listOf(DisplayProfile.PHONE_COMPACT)
      }

    System.setProperty(VerifierCapture.COVERAGE_EXPLORE_PROPERTY, "true")
    val unused = capture.capture(crashingDetailsSeam, dir)

    val phoneDir = File(dir, phone)
    val checkText = File(phoneDir, VerifierCapture.SUGGESTED_CHECK_FILE).readText()
    assertThat(checkText).contains("1 traces cut, 1 steps dropped")

    val kotlin = File(phoneDir, SuggestedTraces.FILE).readText()
    // Of the 4 depth<=3 pairs ("Open", "Safe", "back", "Boom"), "Boom" is lost when cov_01 is cut.
    assertThat(kotlin).contains("depth<=3 3/4")
    assertThat(kotlin).doesNotContain("depth<=3 4/4")
    val commentLines = kotlin.lines().filter { it.trimStart().startsWith("// pairs:") }
    assertThat(commentLines).isNotEmpty()
    for (line in commentLines) {
      assertThat(line).doesNotContain("Boom")
    }

    val explorationJson = File(phoneDir, VerifierCapture.COVERAGE_EXPLORATION_FILE).readText()
    assertThat(explorationJson).contains("\"d3Planned\": 3")
    val policy = depthPolicyOf(phoneDir).toString()
    assertThat(policy).contains("1 lost to cut steps")
  }

  @Test
  fun replayedSecondaryProfileDropsUnresolvedAutoTracesAndMatchesEquivalentMigration() {
    val capture = VerifierCapture(rule)
    val legacy = File(folder.root, "legacy_profiles")
    val migrated = File(folder.root, "migrated_profiles")

    fun responsiveSeam(variant: String): VerifierSeam =
      object : VerifierSeam() {
        override val autoTraces = true
        override val traceSynthesis = SynthesisMode.EDGES

        override fun seed() {}

        override fun launchIntent(context: Context): Intent =
          Intent(context, SampleActivity::class.java).putExtra(SampleActivity.VARIANT, variant)

        override fun onLaunched(activity: Activity) {
          val compact = activity.resources.configuration.screenWidthDp < 600
          if (variant == SampleActivity.LEGACY) {
            val column = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            column.addView(
              sampleButton(activity, "Common") { column.addView(sampleLabel(activity, "COMMON")) }
            )
            if (compact) {
              column.addView(
                sampleButton(activity, "CompactOnly") {
                  column.addView(sampleLabel(activity, "COMPACT"))
                }
              )
            }
            activity.setContentView(
              FrameLayout(activity).apply {
                setBackgroundColor(AndroidColor.WHITE)
                addView(column, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
              }
            )
          } else {
            activity.setContentView(
              ComposeView(activity).apply {
                setContent {
                  var commonShown by remember { mutableStateOf(false) }
                  var compactShown by remember { mutableStateOf(false) }
                  Box(Modifier.fillMaxSize().background(Color.White)) {
                    Column {
                      Box(
                        Modifier.size(120.dp, 48.dp).clickable { commonShown = true },
                        contentAlignment = Alignment.CenterStart,
                      ) {
                        BasicText("Common", style = SAMPLE_STYLE)
                      }
                      if (compact) {
                        Box(
                          Modifier.size(120.dp, 48.dp).clickable { compactShown = true },
                          contentAlignment = Alignment.CenterStart,
                        ) {
                          BasicText("CompactOnly", style = SAMPLE_STYLE)
                        }
                      }
                      if (commonShown) BasicText("COMMON", style = SAMPLE_STYLE)
                      if (compactShown) BasicText("COMPACT", style = SAMPLE_STYLE)
                    }
                  }
                }
              }
            )
          }
        }

        override fun migrationTargets(activity: Activity): List<View> =
          listOf(activity.findViewById(android.R.id.content))

        override fun profiles(): List<DisplayProfile> =
          listOf(DisplayProfile.PHONE_COMPACT, DisplayProfile.TABLET)
      }

    System.setProperty(VerifierCapture.AUTOTRACES_PROPERTY, VerifierCapture.EXPLORE)
    val unusedLegacy = capture.capture(responsiveSeam(SampleActivity.LEGACY), legacy)

    val phoneDir = File(legacy, DisplayProfile.PHONE_COMPACT.name)
    val tabletDir = File(legacy, DisplayProfile.TABLET.name)
    val phoneAuto = AutoTracesJson.read(File(phoneDir, AutoTracesJson.AUTOTRACES_FILE).readText())
    val tabletAuto = AutoTracesJson.read(File(tabletDir, AutoTracesJson.AUTOTRACES_FILE).readText())
    val compactClick = UiAction.Click(UiTarget(text = "CompactOnly"))
    assertThat(phoneAuto.traces.any { compactClick in it.actions }).isTrue()
    assertThat(tabletAuto.traces.any { compactClick in it.actions }).isFalse()
    assertThat(tabletAuto.traces).isNotEmpty()
    assertThat(File(tabletDir, TraceCoverage.COVERAGE_TEXT_FILE).readText())
      .contains("did not resolve on tablet and were dropped")

    System.clearProperty(VerifierCapture.AUTOTRACES_PROPERTY)
    System.setProperty(VerifierCapture.BASELINE_DIRECTORY_PROPERTY, legacy.path)
    val unusedMigrated = capture.capture(responsiveSeam(SampleActivity.MIGRATED), migrated)

    val report: EquivalenceReport = EquivalenceMatcher.match(legacy, migrated)
    assertThat(report.verdict).isEqualTo(Verdict.MATCHED)
    assertThat(report.traces.keys)
      .containsExactly(DisplayProfile.PHONE_COMPACT, DisplayProfile.TABLET)
  }

  @Test
  fun droppedUnresolvedAutoTraceDoesNotPruneShorterHandTrace() {
    val capture = VerifierCapture(rule)
    val dir = File(folder.root, "prefix_keep")
    val openPathB = UiTrace("open_path_b", listOf(UiAction.Click(UiTarget(text = "PathB"))))
    val aliasSeam =
      object : VerifierSeam() {
        override val autoTraces = true
        override val traceSynthesis = SynthesisMode.EDGES

        override fun seed() {}

        override fun launchIntent(context: Context): Intent =
          Intent(context, SampleActivity::class.java)
            .putExtra(SampleActivity.VARIANT, SampleActivity.LEGACY)

        override fun onLaunched(activity: Activity) {
          val root = FrameLayout(activity).apply { setBackgroundColor(AndroidColor.WHITE) }

          fun render(stage: String) {
            root.removeAllViews()
            val col = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            when (stage) {
              "init" -> {
                // Digit masking merges ("First 1", "Second 1") and ("First 2", "Second 2") into
                // one abstract state. Under SynthesisMode.EDGES, PathA chains into "First 1" and
                // PathB chains into "Second 1" (the only auto trace starting with PathB); when
                // PathB -> Second 1 fails to resolve at step 1 and is dropped, the 1-step hand
                // trace open_path_b = [Click("PathB")] must be unpruned and executed.
                col.addView(sampleButton(activity, "PathA") { render("claim1") })
                col.addView(sampleButton(activity, "PathB") { render("claim2") })
              }
              "claim1" -> {
                col.addView(sampleButton(activity, "First 1") { render("done") })
                col.addView(sampleButton(activity, "Second 1") { render("done") })
              }
              "claim2" -> {
                col.addView(sampleButton(activity, "First 2") { render("done") })
                col.addView(sampleButton(activity, "Second 2") { render("done") })
              }
              else -> col.addView(sampleLabel(activity, "Done"))
            }
            root.addView(col, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
          }

          render("init")
          activity.setContentView(root)
        }

        override fun migrationTargets(activity: Activity): List<View> =
          listOf(activity.findViewById(android.R.id.content))

        override fun traces(): List<UiTrace> = listOf(openPathB)

        override fun profiles(): List<DisplayProfile> = listOf(DisplayProfile.PHONE_COMPACT)
      }

    System.setProperty(VerifierCapture.AUTOTRACES_PROPERTY, VerifierCapture.EXPLORE)
    val captures = capture.capture(aliasSeam, dir)

    val phone = DisplayProfile.PHONE_COMPACT
    val phoneDir = File(dir, phone.name)
    assertThat(File(phoneDir, AutoTracesJson.EXPLORATION_FILE).readText())
      .contains("\"unresolvedStep\": 1")
    val phoneCaptures = captures.getValue(phone)
    assertThat(phoneCaptures.pruned).doesNotContain("open_path_b")
    val handCapture = phoneCaptures.traces.single { it.name == "open_path_b" }
    assertThat(handCapture.steps.single().targetResolved).isTrue()
  }

  private fun sampleLabel(activity: Activity, value: String): TextView =
    TextView(activity).apply {
      text = value
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
      setTextColor(AndroidColor.RED)
      includeFontPadding = false
    }

  private fun sampleButton(activity: Activity, value: String, onClick: () -> Unit): TextView =
    sampleLabel(activity, value).apply {
      layoutParams = LinearLayout.LayoutParams(samplePx(activity, 120), samplePx(activity, 48))
      gravity = Gravity.CENTER_VERTICAL
      setOnClickListener { onClick() }
    }

  private fun samplePx(activity: Activity, dp: Int): Int =
    (dp * activity.resources.displayMetrics.density).roundToInt()

  private companion object {
    var launches = 0
    val SAMPLE_STYLE = TextStyle(color = Color.Red, fontSize = 16.sp)
  }
}
