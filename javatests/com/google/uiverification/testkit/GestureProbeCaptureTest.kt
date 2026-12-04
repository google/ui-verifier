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
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.CaptureFiles
import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.aspect.DragOrigin
import com.google.uiverification.aspect.DragSpec
import com.google.uiverification.aspect.Fact
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.capture.CaptureExtras
import com.google.uiverification.diff.EquivalenceReport
import com.google.uiverification.diff.EquivalenceMatcher
import com.google.uiverification.diff.Verdict
import java.io.File
import kotlin.math.roundToInt
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/**
 * Gesture probes ([VerifierCapture.GESTURE_PROBES_PROPERTY], docs/trace_explorer.md "Gesture
 * probes"): only when the property is set does the capture replay, and the diff compare with
 * deciding findings, how a target responds to the gestures its trace does not send.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GestureProbeCaptureTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
  @get:Rule val folder = TemporaryFolder()

  @After
  fun clearProperties() {
    System.clearProperty(VerifierCapture.GESTURE_PROBES_PROPERTY)
    System.clearProperty(VerifierCapture.BASELINE_DIRECTORY_PROPERTY)
    System.clearProperty(VerifierCapture.AUTOTRACES_PROPERTY)
    System.clearProperty(ExplorationBudget.MAX_PROBES_PROPERTY)
  }

  /**
   * The legacy reorder handle of a row takes every touch (a drag reorders, a tap or a long press
   * does nothing); the migrated handle only detects drags inside the row's click area, so a tap
   * there opens the row and a long press selects it. The trace drags the row from the handle's
   * place in the row (a `DragOrigin.CONTAINER` anchor: the handle has no name of its own, as every
   * row has one).
   */
  @Test
  fun aHandleInsideTheRowsClickAreaDiffersOnlyWithProbes() {
    val legacy = capture(ListSeam(GestureProbeActivity.LEGACY), probes = false)
    val consuming = capture(ListSeam(GestureProbeActivity.MIGRATED), probes = false, legacy)
    val inRow = capture(ListSeam(GestureProbeActivity.MUTANT), probes = false, legacy)

    // Without the property both migrations reorder like the legacy list, and nothing else runs.
    assertMatched(diff(legacy, consuming))
    assertMatched(diff(legacy, inRow))
    assertThat(File(File(legacy, PHONE), GestureProbes.FILE).exists()).isFalse()

    val probedLegacy = capture(ListSeam(GestureProbeActivity.LEGACY), probes = true)
    val probes = AutoTracesJson.read(File(File(probedLegacy, PHONE), GestureProbes.FILE).readText())
    val handle = UiTarget(text = "Alpha")
    assertThat(probes.traces)
      .containsExactly(
        UiTrace("probe_00", listOf(UiAction.Click(handle, fx = HANDLE_FX))),
        UiTrace("probe_01", listOf(UiAction.LongClick(handle, HANDLE_FX))),
      )
      .inOrder()
    assertThat(File(File(probedLegacy, PHONE), GestureProbes.SUMMARY_FILE).readText())
      .startsWith("gesture probes: 2 extra traces, 2 extra steps, ")
    val probeCaptures =
      CaptureFiles.read(probedLegacy).getValue(DisplayProfile.PHONE_COMPACT).traces
    // The legacy handle does nothing on a tap or a long press; the probes are kept all the same.
    for (name in listOf("probe_00", "probe_01")) {
      val step = probeCaptures.single { it.name == name }.steps.single()
      assertThat(step.stateProbes).containsExactly(Fact("status", ""))
    }

    val probedConsuming =
      capture(ListSeam(GestureProbeActivity.MIGRATED), probes = true, probedLegacy)
    val probedInRow = capture(ListSeam(GestureProbeActivity.MUTANT), probes = true, probedLegacy)
    assertMatched(diff(probedLegacy, probedConsuming))
    val report = diff(probedLegacy, probedInRow)
    val summary = EquivalenceMatcher.summary(report)
    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(summary).contains("opened Alpha")
    assertThat(summary).contains("selected Alpha")
  }

  /**
   * A tooltip (`View.setTooltipText`, M3 `TooltipBox`) answers a long press, which no trace sends
   * to a button that only clicks: the legacy button shows its tooltip and does not click, a
   * migrated button without one clicks when the finger lifts.
   */
  @Test
  fun aTooltipThatTheMigrationDroppedDiffersOnlyWithProbes() {
    val legacy = capture(TooltipSeam(GestureProbeActivity.LEGACY), probes = false)
    val plain = capture(TooltipSeam(GestureProbeActivity.MUTANT), probes = false, legacy)
    assertMatched(diff(legacy, plain))

    val probedLegacy = capture(TooltipSeam(GestureProbeActivity.LEGACY), probes = true)
    val probedPlain = capture(TooltipSeam(GestureProbeActivity.MUTANT), probes = true, probedLegacy)
    val report = diff(probedLegacy, probedPlain)
    val summary = EquivalenceMatcher.summary(report)
    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(summary).contains("deleted")
  }

  /** The same button in an M3 `TooltipBox`: its long press shows the tooltip and does not click. */
  @Test
  fun aTooltipKeptByTheMigrationMatchesWithProbes() {
    val probedLegacy = capture(TooltipSeam(GestureProbeActivity.LEGACY), probes = true)
    val probedTooltip =
      capture(TooltipSeam(GestureProbeActivity.MIGRATED), probes = true, probedLegacy)
    assertMatched(diff(probedLegacy, probedTooltip))
  }

  /** A migrated capture whose legacy capture has no probes says so and replays none. */
  @Test
  fun aMigratedCaptureWithoutLegacyProbesReplaysNone() {
    val legacy = capture(TooltipSeam(GestureProbeActivity.LEGACY), probes = false)
    val migrated = capture(TooltipSeam(GestureProbeActivity.MIGRATED), probes = true, legacy)
    val names =
      CaptureFiles.read(migrated).getValue(DisplayProfile.PHONE_COMPACT).traces.map { it.name }
    assertThat(names).containsExactly("delete")
    assertThat(File(File(migrated, PHONE), "coverage.txt").readText())
      .contains("the legacy capture has no")
  }

  /**
   * Probes derived from `auto_case_<name>_*` traces run with that case's seed on both captures, and
   * probes dropped as untested clean up their screenshot directories.
   */
  @Test
  fun gestureProbesFromInputCaseTracesReplayWithCaseSeedAndCleanDroppedScreenshots() {
    var seededRole = "guest"
    val codeTarget = UiTarget(hint = "Code")
    val checkTarget = UiTarget(text = "Check")

    fun caseSeam(variant: String): VerifierSeam =
      object : ProbeSeam(variant, GestureProbeActivity.BUTTON) {
        override val autoTraces = true
        override val traceSynthesis = SynthesisMode.EDGES

        override fun seed() {
          super.seed()
          seededRole = "guest"
        }

        override fun onLaunched(activity: Activity) {
          val field = EditText(activity).apply { hint = "Code" }
          val check =
            Button(activity).apply {
              text = "Check"
              isAllCaps = false
              setOnClickListener { GestureProbeActivity.status = "click:$seededRole" }
              setOnLongClickListener {
                GestureProbeActivity.status =
                  if (variant == GestureProbeActivity.MUTANT) "long:guest" else "long:$seededRole"
                true
              }
            }
          activity.setContentView(
            LinearLayout(activity).apply {
              orientation = LinearLayout.VERTICAL
              setBackgroundColor(AndroidColor.WHITE)
              addView(field)
              addView(check)
            }
          )
        }

        override fun inputCases(): List<InputCase> =
          listOf(InputCase("vip", mapOf(codeTarget to "42")) { seededRole = "vip" })
      }

    System.setProperty(VerifierCapture.AUTOTRACES_PROPERTY, VerifierCapture.EXPLORE)
    System.setProperty(ExplorationBudget.MAX_PROBES_PROPERTY, "10")
    val probedLegacy = capture(caseSeam(GestureProbeActivity.LEGACY), probes = true)
    val savedProbes =
      AutoTracesJson.read(File(File(probedLegacy, PHONE), GestureProbes.FILE).readText()).traces
    val vipProbe = savedProbes.single {
      it.inputCase == "vip" && it.actions.last() == UiAction.LongClick(checkTarget)
    }
    val legacyCapture =
      CaptureFiles.read(probedLegacy).getValue(DisplayProfile.PHONE_COMPACT).traces.single {
        it.name == vipProbe.name
      }
    assertThat(legacyCapture.steps.last().stateProbes).containsExactly(Fact("status", "long:vip"))

    System.clearProperty(VerifierCapture.AUTOTRACES_PROPERTY)
    val replayedEquivalent =
      capture(caseSeam(GestureProbeActivity.LEGACY), probes = true, baseline = probedLegacy)
    val replayedMutant =
      capture(caseSeam(GestureProbeActivity.MUTANT), probes = true, baseline = probedLegacy)
    assertThat(
        diff(probedLegacy, replayedEquivalent)
          .traces
          .getValue(DisplayProfile.PHONE_COMPACT)
          .reports
          .single { it.name == vipProbe.name }
          .developerVerdict
      )
      .isEqualTo(Verdict.MATCHED)
    assertThat(
        diff(probedLegacy, replayedMutant)
          .traces
          .getValue(DisplayProfile.PHONE_COMPACT)
          .reports
          .single { it.name == vipProbe.name }
          .developerVerdict
      )
      .isEqualTo(Verdict.UNMATCHED)

    // A probe that throws on the legacy app is dropped and its screenshot directory is removed.
    val fragileSeam =
      object : ProbeSeam(GestureProbeActivity.LEGACY, GestureProbeActivity.BUTTON) {
        override fun onLaunched(activity: Activity) {
          val fragile =
            Button(activity).apply {
              text = "Fragile"
              isAllCaps = false
              setOnClickListener { GestureProbeActivity.status = "fragile-click" }
              setOnLongClickListener { throw IllegalStateException("unsupported long press") }
            }
          val safe =
            Button(activity).apply {
              text = "Safe"
              isAllCaps = false
              setOnClickListener { GestureProbeActivity.status = "safe-click" }
              setOnLongClickListener {
                GestureProbeActivity.status = "safe-long"
                true
              }
            }
          activity.setContentView(
            LinearLayout(activity).apply {
              orientation = LinearLayout.VERTICAL
              setBackgroundColor(AndroidColor.WHITE)
              addView(fragile)
              addView(safe)
            }
          )
        }

        override fun traces(): List<UiTrace> =
          listOf(
            UiTrace("click_fragile", listOf(UiAction.Click(UiTarget(text = "Fragile")))),
            UiTrace("click_safe", listOf(UiAction.Click(UiTarget(text = "Safe")))),
          )
      }

    System.setProperty(VerifierCapture.GESTURE_PROBES_PROPERTY, "true")
    System.clearProperty(VerifierCapture.BASELINE_DIRECTORY_PROPERTY)
    val shotDir = folder.newFolder("capture_${captured++}")
    val unusedShots =
      VerifierCapture(rule)
        .capture(fragileSeam, shotDir, extras = CaptureExtras(screenshots = true))
    val shotProfileDir = File(shotDir, PHONE)
    val keptProbes = AutoTracesJson.read(File(shotProfileDir, GestureProbes.FILE).readText()).traces
    assertThat(keptProbes.map { it.name }).containsExactly("probe_01")
    assertThat(File(shotProfileDir, GestureProbes.SUMMARY_FILE).readText()).contains("1 dropped")
    val shotSubdirs = checkNotNull(File(shotProfileDir, "screenshots").list()).toList()
    assertThat(shotSubdirs.filter { it.startsWith("probe_00") }).isEmpty()
    assertThat(shotSubdirs.filter { it.startsWith("probe_01") }).hasSize(1)
  }

  private var captured = 0

  private fun capture(seam: VerifierSeam, probes: Boolean, baseline: File? = null): File {
    if (probes) {
      System.setProperty(VerifierCapture.GESTURE_PROBES_PROPERTY, "true")
    } else {
      System.clearProperty(VerifierCapture.GESTURE_PROBES_PROPERTY)
    }
    if (baseline != null) {
      System.setProperty(VerifierCapture.BASELINE_DIRECTORY_PROPERTY, baseline.path)
    } else {
      System.clearProperty(VerifierCapture.BASELINE_DIRECTORY_PROPERTY)
    }
    val dir = folder.newFolder("capture_${captured++}")
    val unused = VerifierCapture(rule).capture(seam, dir)
    return dir
  }

  private fun diff(legacy: File, migrated: File): EquivalenceReport =
    object : VerifierDiffTest() {
        override fun legacyDirectory(): File = legacy

        override fun migratedDirectory(): File = migrated
      }
      .compare()

  private fun assertMatched(report: EquivalenceReport) {
    assertWithMessage(EquivalenceMatcher.summary(report)).that(report.verdict).isEqualTo(Verdict.MATCHED)
  }

  private companion object {
    val PHONE = DisplayProfile.PHONE_COMPACT.name

    /** The handle's center in its row: the last quarter of the row's width. */
    const val HANDLE_FX = 0.88f
  }

  /** The list of [GestureProbeActivity], with a trace that drags the first row by its handle. */
  private class ListSeam(variant: String) : ProbeSeam(variant, GestureProbeActivity.LIST) {
    override fun traces(): List<UiTrace> =
      listOf(
        UiTrace(
          "reorder",
          listOf(
            UiAction.Drag(
              UiTarget(text = "Alpha"),
              DragSpec(origin = DragOrigin.CONTAINER, fx = HANDLE_FX, dyRows = 1.25f),
            )
          ),
        )
      )
  }

  /** The button of [GestureProbeActivity], with a trace that clicks it. */
  private class TooltipSeam(variant: String) : ProbeSeam(variant, GestureProbeActivity.BUTTON) {
    override fun traces(): List<UiTrace> =
      listOf(UiTrace("delete", listOf(UiAction.Click(UiTarget(contentDescription = "Delete")))))
  }

  /** Opens [GestureProbeActivity] with [variant] and [screen]; the state probe is its status. */
  private abstract class ProbeSeam(private val variant: String, private val screen: String) :
    VerifierSeam() {
    override fun seed() {
      GestureProbeActivity.status = ""
    }

    override fun launchIntent(context: Context): Intent =
      Intent(context, GestureProbeActivity::class.java)
        .putExtra(GestureProbeActivity.VARIANT, variant)
        .putExtra(GestureProbeActivity.SCREEN, screen)

    override fun migrationTargets(activity: Activity): List<View> =
      listOf(activity.findViewById(android.R.id.content))

    override fun profiles(): List<DisplayProfile> = listOf(DisplayProfile.PHONE_COMPACT)

    override fun stateProbe(): List<Fact> = listOf(Fact("status", GestureProbeActivity.status))
  }
}

/**
 * The screens of [GestureProbeCaptureTest], picked by [SCREEN]: a list whose rows have a reorder
 * handle in their last quarter ([LIST]), or a `Delete` button ([BUTTON]). [VARIANT] picks the app.
 * [status] records what the rows and the button did.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
class GestureProbeActivity : ComponentActivity() {

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val variant = checkNotNull(intent.getStringExtra(VARIANT))
    val list = intent.getStringExtra(SCREEN) == LIST
    if (variant == LEGACY) {
      setContentView(if (list) legacyList() else legacyButton())
      return
    }
    setContentView(
      ComposeView(this).apply {
        setContent {
          Box(Modifier.fillMaxSize().background(Color.White)) {
            if (list) Rows(variant) else DeleteButton(variant)
          }
        }
      }
    )
  }

  /**
   * Rows in a `ListView` that open on a click and are selected on a long click; the handle takes
   * every touch of its own, and moves its row down by one when dragged down by 1.2 rows.
   */
  private fun legacyList(): View {
    val names = ArrayList(NAMES)
    val list = ListView(this)
    list.divider = null
    list.dividerHeight = 0
    list.setBackgroundColor(AndroidColor.WHITE)
    val adapter =
      object : BaseAdapter() {
        override fun getCount(): Int = names.size

        override fun getItem(position: Int): Any = names[position]

        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
          legacyRow(names, position, this)
      }
    list.adapter = adapter
    list.setOnItemClickListener { _, _, position, _ -> status = "opened ${names[position]}" }
    list.setOnItemLongClickListener { _, _, position, _ ->
      status = "selected ${names[position]}"
      true
    }
    return list
  }

  private fun legacyRow(names: ArrayList<String>, position: Int, adapter: BaseAdapter): View {
    val row = LinearLayout(this)
    row.orientation = LinearLayout.HORIZONTAL
    row.layoutParams = AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(ROW_DP))
    val text =
      TextView(this).apply {
        text = names[position]
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        setTextColor(AndroidColor.RED)
        includeFontPadding = false
        gravity = Gravity.CENTER_VERTICAL
      }
    row.addView(text, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 3f))
    val handle = View(this)
    handle.setBackgroundColor(AndroidColor.BLUE)
    val rowPx = px(ROW_DP).toFloat()
    var downY = 0f
    var moved = false
    handle.setOnTouchListener { v, event ->
      when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
          downY = event.rawY
          moved = false
          // As ItemTouchHelper's handle, so that the list does not take the drag as a scroll.
          v.parent.requestDisallowInterceptTouchEvent(true)
        }
        MotionEvent.ACTION_MOVE -> {
          if (!moved && event.rawY - downY >= rowPx * 1.2f && position + 1 < names.size) {
            names.add(position + 1, names.removeAt(position))
            moved = true
            adapter.notifyDataSetChanged()
          }
        }
        else -> {}
      }
      true
    }
    row.addView(handle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
    return row
  }

  @Composable
  private fun Rows(variant: String) {
    val names = remember { mutableStateListOf<String>().apply { addAll(NAMES) } }
    val rowPx = with(LocalDensity.current) { ROW_DP.dp.toPx() }
    LazyColumn(Modifier.fillMaxSize()) {
      items(names.size) { index ->
        Row(
          Modifier.fillMaxWidth()
            .height(ROW_DP.dp)
            .combinedClickable(
              onLongClick = { status = "selected ${names[index]}" },
              onClick = { status = "opened ${names[index]}" },
            )
        ) {
          Box(Modifier.weight(3f).fillMaxHeight(), contentAlignment = Alignment.CenterStart) {
            BasicText(names[index], style = STYLE)
          }
          val handle = Modifier.weight(1f).fillMaxHeight().background(Color.Blue)
          if (variant == MIGRATED) {
            Box(handle.then(consumingHandle(names, index, rowPx)))
          } else {
            Box(handle.then(dragOnlyHandle(names, index, rowPx)))
          }
        }
      }
    }
  }

  /** A handle that takes every touch of its own, as the legacy one. */
  private fun consumingHandle(
    names: SnapshotStateList<String>,
    index: Int,
    rowPx: Float,
  ): Modifier =
    Modifier.pointerInput(index) {
      awaitEachGesture {
        awaitFirstDown().consume()
        var dy = 0f
        var moved = false
        var pressed = true
        while (pressed) {
          val event = awaitPointerEvent()
          pressed = false
          for (change in event.changes) {
            if (change.pressed) pressed = true
            dy += change.positionChange().y
            change.consume()
          }
          if (!moved && dy >= rowPx * 1.2f && index + 1 < names.size) {
            names.add(index + 1, names.removeAt(index))
            moved = true
          }
        }
      }
    }

  /**
   * The mutant handle: it detects drags only, so the row's click area gets taps and long presses.
   */
  private fun dragOnlyHandle(names: SnapshotStateList<String>, index: Int, rowPx: Float): Modifier =
    Modifier.pointerInput(index) {
      var dy = 0f
      var moved = false
      detectDragGestures(
        onDragStart = {
          dy = 0f
          moved = false
        }
      ) { change, amount ->
        change.consume()
        // detectDragGestures reports the move after the touch slop, which the legacy row counts.
        dy += amount.y
        if (!moved && dy + viewConfiguration.touchSlop >= rowPx * 1.2f && index + 1 < names.size) {
          names.add(index + 1, names.removeAt(index))
          moved = true
        }
      }
    }

  /** A `Delete` image button with a tooltip of the same text. */
  private fun legacyButton(): View {
    val button = ImageButton(this)
    button.contentDescription = "Delete"
    button.tooltipText = "Delete"
    button.background = null
    button.scaleType = ImageView.ScaleType.CENTER
    button.setImageBitmap(icon())
    button.setOnClickListener { status = "deleted" }
    return LinearLayout(this).apply {
      setBackgroundColor(AndroidColor.WHITE)
      addView(button, LinearLayout.LayoutParams(px(48), px(48)))
    }
  }

  /** The migrated `Delete` button: in a `TooltipBox` ([MIGRATED]), or without a tooltip. */
  @Composable
  private fun DeleteButton(variant: String) {
    val painter = remember { BitmapPainter(icon().asImageBitmap()) }
    val button =
      @Composable {
        IconButton(onClick = { status = "deleted" }) {
          Icon(painter, "Delete", tint = Color.Unspecified)
        }
      }
    Column {
      if (variant == MIGRATED) {
        TooltipBox(
          positionProvider =
            TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
          tooltip = { PlainTooltip { Text("Delete") } },
          state = rememberTooltipState(),
        ) {
          button()
        }
      } else {
        button()
      }
    }
  }

  /** A 24 dp blue square. */
  private fun icon(): Bitmap {
    val size = px(24)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    bitmap.eraseColor(AndroidColor.BLUE)
    return bitmap
  }

  private fun px(dp: Int): Int = (dp * resources.displayMetrics.density).roundToInt()

  companion object {
    /** The intent extra that picks the app. */
    const val VARIANT = "variant"

    /** The intent extra that picks the screen: [LIST] or [BUTTON]. */
    const val SCREEN = "screen"

    /** Value of [SCREEN] for the reorderable list screen. */
    const val LIST = "list"

    /** Value of [SCREEN] for the delete button screen. */
    const val BUTTON = "button"

    /** The legacy View implementation. */
    const val LEGACY = "legacy"

    /** The equivalent migration: a handle that takes its touches, a button in a `TooltipBox`. */
    const val MIGRATED = "migrated"

    /** A mutant: a handle that detects drags only inside the row's click area; no tooltip. */
    const val MUTANT = "mutant"

    /** What the rows and the button did, read by the seam's state probe. */
    @JvmStatic var status = ""

    /** Height of each list row, in dp. */
    const val ROW_DP = 56

    private val NAMES = listOf("Alpha", "Beta", "Gamma")

    private val STYLE = TextStyle(color = Color.Red, fontSize = 16.sp)
  }
}
