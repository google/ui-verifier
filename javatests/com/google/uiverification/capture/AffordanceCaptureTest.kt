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

package com.google.uiverification.capture

import android.content.Context
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.AffordanceAspect
import com.google.uiverification.aspect.AffordanceAspect.Action.CLICK
import com.google.uiverification.aspect.AffordanceAspect.Action.EDIT
import com.google.uiverification.aspect.AffordanceAspect.Action.LONG_CLICK
import com.google.uiverification.aspect.AffordanceAspect.Action.SCROLL
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.diff.AccessibilityStops
import com.google.uiverification.diff.AffordanceDiff
import com.google.uiverification.diff.Verdict
import java.time.Duration
import kotlin.math.abs
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Checks the affordances that [ScreenCapture] reads from the accessibility node infos of Views and
 * Compose nodes against what a finger does: each clickable region is compared with the region where
 * taps click, found by tapping around every edge. Equivalent View and Compose screens are compared
 * with [AffordanceDiff].
 *
 * Density is 2, so 1 dp is 2 px. Every scene starts its content at (50 dp, 50 dp), which is (100
 * px, 100 px); captured bounds and taps are in window pixels.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
class AffordanceCaptureTest {

  private lateinit var activity: ComponentActivity
  private var clicks = 0
  private var clickedRow = -1

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
  }

  @Test
  fun clickableRegions_areWhereTapsClick_andAgree() {
    val view = viewScreen { context -> clickableView(context) }
    assertThat(view.single().actions).containsExactly(CLICK)
    assertThat(view.single().bounds).isEqualTo(PxRect(100f, 100f, 300f, 196f))
    assertTouchRegions(view)

    val compose = composeScreen { ClickableBox(100, 48) }
    assertTouchRegions(compose)
    assertEquivalent(view, compose)
  }

  /**
   * Compose takes taps up to the minimum touch target (48 dp) around a smaller clickable node and
   * reports that region; a View takes taps on its own bounds only. Screens that look the same can
   * therefore differ in where they take taps, and the capture tells them apart.
   */
  @Test
  fun smallComposeClickable_takesTapsOnTheMinimumTouchTarget() {
    val view = viewScreen(width = 16, height = 16) { context -> clickableView(context) }
    assertThat(view.single().bounds).isEqualTo(PxRect(100f, 100f, 132f, 132f))
    assertTouchRegions(view)

    val compose = composeScreen { ClickableBox(16, 16) }
    assertThat(compose.single().bounds).isEqualTo(PxRect(68f, 68f, 164f, 164f))
    assertTouchRegions(compose)
  }

  /**
   * The items of a ListView (the choices of a popup menu, a spinner, or a dialog's list) are
   * clicked through the list's item listener: they take taps as an accessibility service is told,
   * though the capture runs with accessibility disabled.
   */
  @Test
  fun listViewItems_areWhereTapsClickThroughTheList() {
    val view =
      viewScreen(height = 150) { context ->
        ListView(context).apply {
          adapter = ArrayAdapter(context, android.R.layout.simple_list_item_1, listOf("A", "B"))
          setOnItemClickListener { _, _, _, _ -> clicks++ }
        }
      }

    assertThat(view).hasSize(2)
    for (item in view) {
      assertThat(item.actions).containsExactly(CLICK)
      assertThat(item.enabled).isTrue()
    }
    // One item alone, so that the taps that click are those of that item.
    val single =
      viewScreen(height = 150) { context ->
        ListView(context).apply {
          adapter = ArrayAdapter(context, android.R.layout.simple_list_item_1, listOf("A"))
          setOnItemClickListener { _, _, _, _ -> clicks++ }
        }
      }
    assertTouchRegions(single)
  }

  /** A clip modifier cuts what Compose draws, not where it takes taps. */
  @Test
  fun composeClip_doesNotCutTheRegion() {
    val compose = composeScreen {
      Box(Modifier.padding(50.dp).size(100.dp, 20.dp).clipToBounds()) {
        Box(Modifier.requiredSize(100.dp, 48.dp).clickable { clicks++ })
      }
    }

    assertThat(compose.single().bounds).isEqualTo(PxRect(100f, 72f, 300f, 168f))
    assertTouchRegions(compose)
  }

  /** Taps outside the View that hosts Compose never reach Compose. */
  @Test
  fun composeRegion_isClippedToTheHost() {
    val host = ComposeView(activity)
    host.setContent {
      Box(Modifier.fillMaxSize()) {
        Box(Modifier.padding(start = 50.dp).size(16.dp).clickable { clicks++ })
      }
    }
    val root = FrameLayout(activity)
    root.addView(host, FrameLayout.LayoutParams(MATCH_PARENT, 80).apply { topMargin = 100 })
    activity.setContentView(root)

    val compose = capture()
    assertThat(compose.single().bounds).isEqualTo(PxRect(68f, 100f, 164f, 164f))
    assertTouchRegions(compose)
  }

  /** A View that Compose embeds takes taps on the bounds of its holder, which clips it. */
  @Test
  fun embeddedView_isWhereTapsClick() {
    val compose = composeScreen {
      Box(Modifier.padding(50.dp).size(100.dp, 20.dp).clipToBounds()) {
        AndroidView(
          factory = { context -> View(context).apply { setOnClickListener { clicks++ } } },
          modifier = Modifier.requiredSize(100.dp, 48.dp),
        )
      }
    }

    assertTouchRegions(compose)
  }

  @Test
  fun textAlone_hasNoAffordance() {
    val view = viewScreen { context -> TextView(context).apply { text = "label" } }
    val compose = composeScreen { BasicText("label", Modifier.padding(50.dp)) }

    assertThat(view).isEmpty()
    assertThat(compose).isEmpty()
  }

  /** The text inside a clickable row is described by the row, on both toolkits. */
  @Test
  fun clickableRowWithText_isOneAffordance() {
    val view = viewScreen { context ->
      LinearLayout(context).apply {
        setOnClickListener { clicks++ }
        addView(TextView(context).apply { text = "Wi-Fi" }, LinearLayout.LayoutParams(200, 96))
      }
    }
    val compose = composeScreen {
      Row(Modifier.padding(50.dp).clickable { clicks++ }) {
        BasicText("Wi-Fi", Modifier.size(100.dp, 48.dp))
      }
    }

    assertThat(view.single().actions).containsExactly(CLICK)
    assertThat(compose.single().actions).containsExactly(CLICK)
    assertTouchRegions(view)
    assertTouchRegions(compose)
    assertEquivalent(view, compose)
  }

  @Test
  fun disabledClickable_keepsItsActionAndIsNotEnabled() {
    val view = viewScreen { context -> clickableView(context).apply { isEnabled = false } }
    val compose = composeScreen {
      Box(Modifier.padding(50.dp).size(100.dp, 48.dp).clickable(enabled = false) {})
    }

    assertThat(view.single().actions).containsExactly(CLICK)
    assertThat(view.single().enabled).isFalse()
    assertEquivalent(view, compose)
  }

  @OptIn(ExperimentalFoundationApi::class)
  @Test
  fun longClickable_hasBothActions() {
    val view = viewScreen { context ->
      clickableView(context).apply { setOnLongClickListener { true } }
    }
    val compose = composeScreen {
      Box(
        Modifier.padding(50.dp)
          .size(100.dp, 48.dp)
          .combinedClickable(onLongClick = {}, onClick = { clicks++ })
      )
    }

    assertThat(view.single().actions).containsExactly(CLICK, LONG_CLICK)
    assertEquivalent(view, compose)
  }

  @Test
  fun scrollingContainer_isScrollable() {
    val view = viewScreen { context ->
      ScrollView(context).apply { addView(View(context).apply { minimumHeight = 2000 }) }
    }
    val compose = composeScreen {
      Column(Modifier.padding(50.dp).size(100.dp, 48.dp).verticalScroll(rememberScrollState())) {
        Spacer(Modifier.height(1000.dp))
      }
    }

    assertThat(view.single().actions).containsExactly(SCROLL)
    assertEquivalent(view, compose)
  }

  @Test
  fun textField_isEditable() {
    val view = viewScreen { context -> EditText(context).apply { background = null } }
    val compose = composeScreen {
      BasicTextField(rememberTextFieldState(), Modifier.padding(50.dp).size(100.dp, 48.dp))
    }

    assertThat(view.single().actions).contains(EDIT)
    assertEquivalent(view, compose)
  }

  /**
   * A selection-only title field: an `EditText` with `inputType="none"` and `textIsSelectable`
   * reports itself editable, but takes no typed text.
   */
  @Test
  fun selectOnlyTextField_doesNotOfferEdit() {
    val view = viewScreen { context ->
      EditText(context).apply {
        background = null
        setText("AI Revolution in Android Tech")
        setTextIsSelectable(true)
        inputType = InputType.TYPE_NULL
      }
    }

    // Selectable text still takes taps and long presses, so only EDIT is left out.
    assertThat(view.flatMap { it.actions }).doesNotContain(EDIT)
  }

  /** The same with the key listener removed, which sets the input type to TYPE_NULL too. */
  @Test
  fun textFieldWithoutKeyListener_doesNotOfferEdit() {
    val view = viewScreen { context ->
      EditText(context).apply {
        background = null
        setTextIsSelectable(true)
        keyListener = null
      }
    }

    // Selectable text still takes taps and long presses, so only EDIT is left out.
    assertThat(view.flatMap { it.actions }).doesNotContain(EDIT)
  }

  @Test
  fun passwordField_isAPasswordAffordance() {
    val view = viewScreen { context ->
      EditText(context).apply {
        background = null
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
      }
    }
    val compose = composeScreen {
      BasicSecureTextField(rememberTextFieldState(), Modifier.padding(50.dp).size(100.dp, 48.dp))
    }
    val plain = viewScreen { context -> EditText(context).apply { background = null } }

    assertThat(view.single().password).isTrue()
    assertThat(compose.single().password).isTrue()
    assertThat(plain.single().password).isFalse()
  }

  /**
   * A sibling with semantics drawn above, such as a transparent clickable overlay, makes Compose's
   * accessibility provider leave out the nodes it covers entirely. The capture reads them from
   * their semantics, with the values and the region they have uncovered, as a View under an overlay
   * keeps its info. Which of the two takes a tap is left to the diff.
   */
  @Test
  fun coveredNodes_keepTheirAffordances() {
    val uncovered = composeScreen {
      Column(Modifier.padding(50.dp)) {
        Checkbox(true, onCheckedChange = {})
        Box(Modifier.size(100.dp, 48.dp).clickable(enabled = false) {})
      }
    }
    val covered = composeScreen {
      Column(Modifier.padding(50.dp)) {
        Checkbox(true, onCheckedChange = {})
        Box(Modifier.size(100.dp, 48.dp).clickable(enabled = false) {})
      }
      Box(Modifier.fillMaxSize().clickable {})
    }

    assertThat(uncovered.map { it.checked }).containsExactly(true, null).inOrder()
    assertThat(uncovered[1].enabled).isFalse()
    assertThat(covered.subList(0, 2)).containsExactlyElementsIn(uncovered).inOrder()
  }

  /**
   * The provider cuts the bounds of a node that a sibling covers in part to what is left. The
   * capture keeps the whole region, so that what is drawn above a node does not change it.
   */
  @Test
  fun partlyCoveredNode_keepsItsWholeRegion() {
    val covered = composeScreen {
      ClickableBox(100, 48)
      Box(Modifier.padding(50.dp).size(50.dp, 48.dp).clickable {})
    }

    assertThat(covered.map { it.bounds })
      .containsExactly(PxRect(100f, 100f, 300f, 196f), PxRect(100f, 100f, 200f, 196f))
      .inOrder()
  }

  /**
   * Where the grown touch targets of stacked 24 dp rows 0.5 dp apart overlap, a tap goes to the row
   * whose bounds are nearer: each row takes taps up to halfway to its neighbor. The region of each
   * row still grows to 48 dp, as the provider reports it; the touch region of its focus stop is cut
   * halfway, and equals where taps reach the row. A row 48 dp tall does not grow and is not cut.
   */
  @Test
  fun stackedSmallRows_splitTheirTouchTargetsHalfway() {
    for (height in listOf(24, 48)) {
      activity.setContent {
        Box(Modifier.fillMaxSize()) {
          Column(Modifier.padding(50.dp), verticalArrangement = Arrangement.spacedBy(0.5.dp)) {
            for (row in 0 until 3) {
              Box(
                Modifier.size(100.dp, height.dp).clickable {
                  clickedRow = row
                  clicks++
                }
              )
            }
          }
        }
      }
      val root = activity.window.decorView
      check(ScreenSettle.settle(root, ::idle))
      val state = ScreenCapture.capture(root, extras = CaptureExtras(accessibility = true)).state
      val stops = AccessibilityStops.build(state).filter { it.clickable }
      assertThat(stops).hasSize(3)
      for ((row, stop) in stops.withIndex()) {
        val region = checkNotNull(stop.touchRegion)
        val x = (region.left + region.right) / 2
        val y = (stop.bounds.top + stop.bounds.bottom) / 2
        val taps =
          PxRect(
            x - reach(x, y, -1f, 0f) { clicksRow(row, it) },
            y - reach(x, y, 0f, -1f) { clicksRow(row, it) },
            x + reach(x, y, 1f, 0f) { clicksRow(row, it) },
            y + reach(x, y, 0f, 1f) { clicksRow(row, it) },
          )
        val edges =
          listOf(
            taps.left - region.left,
            taps.top - region.top,
            taps.right - region.right,
            taps.bottom - region.bottom,
          )
        for (edge in edges) {
          assertWithMessage("$height dp row $row: region $region, taps $taps")
            .that(abs(edge))
            .isAtMost(SEARCH_STEP_PX)
        }
      }
      val affordances = state.aspects.filterIsInstance<AffordanceAspect>()
      assertThat(affordances).hasSize(3)
      for (affordance in affordances) {
        assertThat(affordance.bounds.height).isEqualTo(96f)
      }
      val middle = checkNotNull(stops[1].touchRegion)
      assertThat(middle.height).isEqualTo(if (height == 24) 49f else 96f)
    }
  }

  /** Places what [build] makes at (50 dp, 50 dp), [width] x [height] dp, and captures it. */
  private fun viewScreen(
    width: Int = 100,
    height: Int = 48,
    build: (Context) -> View,
  ): List<AffordanceAspect> {
    val root = FrameLayout(activity)
    root.addView(
      build(activity),
      FrameLayout.LayoutParams((width * DENSITY).toInt(), (height * DENSITY).toInt()).apply {
        leftMargin = 100
        topMargin = 100
      },
    )
    activity.setContentView(root)
    return capture()
  }

  private fun composeScreen(content: @Composable () -> Unit): List<AffordanceAspect> {
    activity.setContent { Box(Modifier.fillMaxSize()) { content() } }
    return capture()
  }

  private fun capture(): List<AffordanceAspect> {
    val root = activity.window.decorView
    check(ScreenSettle.settle(root, ::idle))
    return ScreenCapture.capture(root).aspects.filterIsInstance<AffordanceAspect>()
  }

  private fun clickableView(context: Context): View =
    View(context).apply { setOnClickListener { clicks++ } }

  @Composable
  private fun ClickableBox(width: Int, height: Int) {
    Box(Modifier.padding(50.dp).size(width.dp, height.dp).clickable { clicks++ })
  }

  private fun assertEquivalent(view: List<AffordanceAspect>, compose: List<AffordanceAspect>) {
    assertWithMessage("$view\n$compose").that(compose).hasSize(view.size)
    for ((index, legacy) in view.withIndex()) {
      val finding = AffordanceDiff.compare(legacy, compose[index])
      assertWithMessage("$legacy\n${compose[index]}\n${finding.checks}")
        .that(finding.verdict)
        .isEqualTo(Verdict.MATCHED)
    }
  }

  /** Checks that every clickable region is where taps click, to the 0.5 px of the search. */
  private fun assertTouchRegions(affordances: List<AffordanceAspect>) {
    assertWithMessage("no clickable affordance")
      .that(affordances.any { CLICK in it.actions })
      .isTrue()
    for (affordance in affordances) {
      if (CLICK !in affordance.actions) continue
      val bounds = affordance.bounds
      val touch =
        checkNotNull(
          touchRegion((bounds.left + bounds.right) / 2, (bounds.top + bounds.bottom) / 2)
        ) {
          "Tap at center of $affordance did not click"
        }
      val edges =
        listOf(
          touch.left - bounds.left,
          touch.top - bounds.top,
          touch.right - bounds.right,
          touch.bottom - bounds.bottom,
        )
      for (edge in edges) {
        assertWithMessage("$affordance taps $touch").that(abs(edge)).isAtMost(SEARCH_STEP_PX)
      }
    }
  }

  /** The region around ([x], [y]) px where a tap clicks, or `null` if a tap there does not. */
  private fun touchRegion(x: Float, y: Float): PxRect? {
    if (!clicksAt(x, y)) return null
    return PxRect(
      x - reach(x, y, -1f, 0f),
      y - reach(x, y, 0f, -1f),
      x + reach(x, y, 1f, 0f),
      y + reach(x, y, 0f, 1f),
    )
  }

  /** How far from ([x], [y]) taps still click in the direction ([dx], [dy]), by bisection. */
  private fun reach(
    x: Float,
    y: Float,
    dx: Float,
    dy: Float,
    clicks: (Pair<Float, Float>) -> Boolean = { clicksAt(it.first, it.second) },
  ): Float {
    var inside = 0f
    var outside = 400f
    while (outside - inside > SEARCH_STEP_PX) {
      val middle = (inside + outside) / 2
      if (clicks(Pair(x + dx * middle, y + dy * middle))) inside = middle else outside = middle
    }
    return (inside + outside) / 2
  }

  /** Taps at [point] px in the window, and returns whether it clicked the row [row]. */
  private fun clicksRow(row: Int, point: Pair<Float, Float>): Boolean {
    clickedRow = -1
    return clicksAt(point.first, point.second) && clickedRow == row
  }

  /** Taps at ([x], [y]) px in the window with a finger, and returns whether it clicked. */
  private fun clicksAt(x: Float, y: Float): Boolean {
    val before = clicks
    val time = SystemClock.uptimeMillis()
    val root = activity.window.decorView
    for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
      val event = finger(time, action, x, y)
      root.dispatchTouchEvent(event)
      event.recycle()
    }
    // Lets the tap end before the next one, so that two taps are never a double tap.
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
    return clicks > before
  }

  /** A touch screen event of one finger; Compose grows touch targets only for touch events. */
  private fun finger(downTime: Long, action: Int, x: Float, y: Float): MotionEvent {
    val properties = MotionEvent.PointerProperties()
    properties.id = 0
    properties.toolType = MotionEvent.TOOL_TYPE_FINGER
    val coords = MotionEvent.PointerCoords()
    coords.x = x
    coords.y = y
    coords.pressure = 1f
    coords.size = 1f
    return MotionEvent.obtain(
      downTime,
      downTime,
      action,
      1,
      arrayOf(properties),
      arrayOf(coords),
      0,
      0,
      1f,
      1f,
      0,
      0,
      InputDevice.SOURCE_TOUCHSCREEN,
      0,
    )
  }

  private fun idle() {
    shadowOf(Looper.getMainLooper()).idle()
  }

  private companion object {
    const val DENSITY = 2f
    const val SEARCH_STEP_PX = 0.5f
  }
}
