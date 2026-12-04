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

import android.graphics.Color as AndroidColor
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.Anchor
import com.google.uiverification.aspect.DragOrigin
import com.google.uiverification.aspect.DragSpec
import com.google.uiverification.aspect.PxPoint
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.SwipeDirection
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.capture.view.material.MaterialAdapters
import com.google.uiverification.testing.TestMainLooper
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer

/**
 * Where [TouchSimulator] puts the finger for gestures: the geometry as pure functions, and its
 * effect on a screen whose controls sit where the geometry matters.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GestureGeometryTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

  private val activity: ComponentActivity
    get() = rule.activity

  private val decor: View
    get() = activity.window.decorView

  private val clock =
    TraceClock(
      advance = { ms -> TestMainLooper.advance(rule.mainClock, ms) },
      idleAtCurrentTime = ::idleZero,
      drivesComposeTimers = true,
      deliverWindowFocus = null,
    )

  @Test
  fun containerPoint_isAFractionOfTheRowAtTheTargetsCenter() {
    // Pure arithmetic on fixed rectangles, so every expected value is exact and nothing can flake:
    // x = row.left + fx * row.width = 0 + 0.9 * 720 = 648, and y is the target's vertical center,
    // (item.top + item.bottom) / 2 = (315 + 347) / 2 = 331.
    val item = PxRect(28f, 315f, 253f, 347f)
    val row = PxRect(0f, 281f, 720f, 437f)

    assertThat(TouchSimulator.containerPoint(item, row, Anchor.CENTER, fx = 0.9f))
      .isEqualTo(PxPoint(648f, 331f))
    // Without a fraction, the anchor as in a target: 15% in from an edge, or the center. END is
    // row.right - 0.15 * row.width = 720 - 108 = 612, START is row.left + 0.15 * row.width = 108,
    // and CENTER is (row.left + row.right) / 2 = 360. Right to left swaps START and END.
    assertThat(TouchSimulator.containerPoint(item, row, Anchor.END, fx = null).x)
      .isWithin(0.01f)
      .of(612f)
    assertThat(TouchSimulator.containerPoint(item, row, Anchor.START, fx = null).x)
      .isWithin(0.01f)
      .of(108f)
    assertThat(TouchSimulator.containerPoint(item, row, Anchor.CENTER, fx = null))
      .isEqualTo(PxPoint(360f, 331f))
    // In a right-to-left layout the leading edge is on the right.
    assertThat(TouchSimulator.containerPoint(item, row, Anchor.END, fx = null, isRtl = true).x)
      .isWithin(0.01f)
      .of(108f)
    assertThat(TouchSimulator.containerPoint(item, row, Anchor.START, fx = null, isRtl = true).x)
      .isWithin(0.01f)
      .of(612f)
  }

  @Test
  fun dragAtTheHandlesPlaceInTheRow_reachesAReorderHandleOutsideTheTextThatNamesTheRow() {
    // Each row shows its position (the first text, which names the row in a trace), a title, and
    // a reorder handle at the row's end, as a list of languages does. The handle moves its row
    // down by one when it is dragged down by half a row; nothing else reorders. The row is named
    // by its position text; where the drag starts in the row decides.
    val rowDrag =
      UiAction.Drag(
        UiTarget(text = "1"),
        // The handle's center: 28 dp from the end of a 400 dp row.
        DragSpec(dyDp = ROW_DP, origin = DragOrigin.CONTAINER, fx = 0.93f),
      )
    val fromRow = mutableListOf("English", "Deutsch", "Français")
    setContent(reorderList(fromRow))
    assertThat(execute(rowDrag).targetResolved).isTrue()

    // The same drag by rows of the row it acts on.
    val byRows = mutableListOf("English", "Deutsch", "Français")
    setContent(reorderList(byRows))
    val rowsDrag =
      UiAction.Drag(
        UiTarget(text = "1"),
        DragSpec(origin = DragOrigin.CONTAINER, fx = 0.93f, dyRows = 1.25f),
      )
    assertThat(execute(rowsDrag).targetResolved).isTrue()
    assertThat(byRows).containsExactly("Deutsch", "English", "Français").inOrder()

    val textDrag = UiAction.Drag(UiTarget(text = "1"), DragSpec(dyDp = ROW_DP, from = Anchor.END))
    val fromText = mutableListOf("English", "Deutsch", "Français")
    setContent(reorderList(fromText))
    assertThat(execute(textDrag).targetResolved).isTrue()

    assertThat(fromRow).containsExactly("Deutsch", "English", "Français").inOrder()
    // The end edge of the position text is far from the handle: the row does not move.
    assertThat(fromText).containsExactly("English", "Deutsch", "Français").inOrder()
  }

  @Test
  fun swipeGesture_endsInsideTheWindowWhenTheTargetTextIsNarrow() {
    // A news row of a 720 px window: the text that names the row is narrow, so a swipe that starts
    // on it and sweeps half the window would end 251 px left of the screen. The end stops at the
    // screen's edge and the start moves right in the row by what the edge cut.
    val item = PxRect(28f, 315f, 253.7f, 347f)
    val row = PxRect(0f, 281f, 720f, 437f)
    val window = PxRect(0f, 0f, 720f, 1280f)

    val start = swipeGesture(item, row, window, false, SwipeDirection.START)
    val end = swipeGesture(item, row, window, false, SwipeDirection.END)

    // The sweep is at least max(0.70 * row.width, 0.50 * window.width) = 504 px. To the start: the
    // finger starts at row.left + 0.85 * row.width = 612, clamped to 1 px inside the text, so at
    // 252.7, and would end at 252.7 - 504 = -251.3. The window edge (inset by 1 px) cuts
    // 1 - (-251.3) = 252.3 px, so the start moves right by that much, to 252.7 + 252.3 = 505, and
    // the end stops at 1.
    // To the end: the finger starts at row.left + 0.15 * row.width = 108, inside the text, and
    // ends at max(0.85 * row.width, 108 + 504) = 612, inside the window.
    assertThat(start.startX).isWithin(0.01f).of(505f)
    assertThat(start.endX).isWithin(0.01f).of(1f)
    assertThat(start.endY).isWithin(0.01f).of(331f)
    assertThat(end.startX).isWithin(0.01f).of(108f)
    assertThat(end.endX).isWithin(0.01f).of(612f)
    // In a window that does not start at the screen's origin (a dialog), its own edges bound it.
    val dialog = PxRect(100f, 200f, 620f, 900f)
    val inDialog =
      swipeGesture(
        PxRect(130f, 300f, 200f, 330f),
        PxRect(100f, 290f, 620f, 340f),
        dialog,
        false,
        SwipeDirection.START,
      )
    assertThat(inDialog.endX).isWithin(0.01f).of(101f)
    assertThat(swipeGesture(item, row, window, false, SwipeDirection.UP).endY)
      .isWithin(0.01f)
      .of(1f)
    assertThat(swipeGesture(item, row, window, false, SwipeDirection.DOWN).endY)
      .isWithin(0.01f)
      .of(956f)
  }

  @Test
  fun swipeGesture_onANarrowTextOfAWideTabletRow_stillSweepsHalfTheWindow() {
    // A tab row of a 1600 px tablet window: the title is short and near the row's left edge.
    val item = PxRect(120f, 400f, 260f, 440f)
    val row = PxRect(40f, 380f, 1560f, 460f)
    val window = PxRect(0f, 0f, 1600f, 2560f)

    val start = swipeGesture(item, row, window, false, SwipeDirection.START)

    // Without moving the start, the sweep from x=260 would stop at the screen edge after 259 px,
    // a sixth of the row: under the half-row threshold of a swipe-to-dismiss.
    assertThat(start.endX).isWithin(0.01f).of(1f)
    assertThat(start.startX - start.endX).isAtLeast(row.width * 0.70f)
    assertThat(start.startX).isAtMost(row.right - 1f)
    assertThat(start.startY).isWithin(0.01f).of(420f)
    // The start moves no further than the row: a sweep the row cannot hold stays short.
    val short =
      TouchSimulator.keepSpanInWindow(TouchSimulator.Gesture(150f, 420f, -2000f, 420f), row, window)
    assertThat(short.startX).isWithin(0.01f).of(1559f)
    // A gesture that ends inside the window is not moved.
    val inside =
      TouchSimulator.keepSpanInWindow(TouchSimulator.Gesture(150f, 420f, 1400f, 420f), row, window)
    assertThat(inside.startX).isWithin(0.01f).of(150f)
  }

  @Test
  fun swipeGesture_onACardOfAGrid_startsInsideTheCard() {
    // The second card of a four-column grid on an 800 px tablet: the sweep starts on its title and
    // may move right only within the card, never onto the next card, which the swipe would act on.
    val title = PxRect(219f, 76f, 366f, 95f)
    val card = PxRect(203f, 64f, 400f, 244f)
    val window = PxRect(0f, 0f, 800f, 1280f)

    val start = swipeGesture(title, card, window, false, SwipeDirection.START)

    assertThat(start.startX).isAtMost(card.right - 1f)
    assertThat(start.startX).isAtLeast(card.left)
    assertThat(start.endX).isWithin(0.01f).of(1f)
  }

  @Test
  fun swipeGesture_fromTheRowSweepsTheWholeRow() {
    val item = PxRect(28f, 315f, 253.7f, 347f)
    val row = PxRect(0f, 281f, 720f, 437f)
    val window = PxRect(0f, 0f, 720f, 1280f)

    val start = swipeGesture(item, row, window, false, SwipeDirection.START, DragOrigin.CONTAINER)

    // From the row's far side, not moved into the narrow text.
    assertThat(start.startX).isWithin(0.01f).of(612f)
    assertThat(start.endX).isWithin(0.01f).of(108f)
  }

  @Test
  fun clampToWindow_dropsAGestureThatIsTooShortInsideTheWindow() {
    val window = PxRect(0f, 0f, 720f, 1280f)

    val clamped = TouchSimulator.clampToWindow(TouchSimulator.Gesture(3f, 10f, -300f, 10f), window)

    assertThat(clamped).isNull()
  }

  @Test
  fun swipeStartOnANarrowTextOfAWideRow_staysOnTheScreen() {
    var minRawX = Float.MAX_VALUE
    var events = 0
    val row =
      LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        setBackgroundColor(AndroidColor.WHITE)
        addView(text().apply { text = "Mariana Trench" })
        setOnTouchListener { _, event ->
          events++
          minRawX = minOf(minRawX, event.rawX)
          true
        }
      }
    setContent(row)

    val swipe = UiAction.Swipe(UiTarget(text = "Mariana Trench"), SwipeDirection.START)
    assertThat(execute(swipe).targetResolved).isTrue()

    assertThat(events).isGreaterThan(2)
    assertThat(minRawX).isAtLeast(0f)
  }

  /** Rows of [items], each with its position, the item, and a reorder handle at its end. */
  private fun reorderList(items: MutableList<String>): View {
    val list = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    val rows = ArrayList<LinearLayout>()
    fun bind() {
      for ((i, row) in rows.withIndex()) {
        (row.getChildAt(0) as TextView).text = (i + 1).toString()
        (row.getChildAt(1) as TextView).text = items[i]
      }
    }
    for (i in items.indices) {
      val row =
        LinearLayout(activity).apply {
          orientation = LinearLayout.HORIZONTAL
          setBackgroundColor(AndroidColor.WHITE)
        }
      row.addView(text(), LinearLayout.LayoutParams(px(48f), MATCH_PARENT))
      row.addView(text(), LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
      val handle = View(activity).apply { setBackgroundColor(AndroidColor.BLUE) }
      var downY = Float.NaN
      handle.setOnTouchListener { _, event ->
        when (event.actionMasked) {
          MotionEvent.ACTION_DOWN -> downY = event.rawY
          MotionEvent.ACTION_MOVE -> {
            if (!downY.isNaN() && event.rawY - downY >= px(ROW_DP) / 2f && i + 1 < items.size) {
              items.add(i + 1, items.removeAt(i))
              bind()
              downY = Float.NaN
            }
          }
          else -> downY = Float.NaN
        }
        true
      }
      row.addView(handle, LinearLayout.LayoutParams(px(56f), MATCH_PARENT))
      list.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, px(ROW_DP)))
      rows.add(row)
    }
    bind()
    return list
  }

  private fun text(): TextView =
    TextView(activity).apply {
      textSize = 16f
      setTextColor(AndroidColor.RED)
      includeFontPadding = false
      gravity = Gravity.CENTER_VERTICAL
    }

  private fun swipeGesture(
    item: PxRect,
    container: PxRect,
    window: PxRect,
    isRtl: Boolean,
    direction: SwipeDirection,
    origin: DragOrigin = DragOrigin.TARGET,
  ): TouchSimulator.Gesture =
    checkNotNull(TouchSimulator.swipeGesture(item, container, window, isRtl, direction, origin)) {
      "Expected a swipe gesture for $direction"
    }

  private fun px(dp: Float): Int = (dp * activity.resources.displayMetrics.density).toInt()

  private fun setContent(view: View) {
    val root = FrameLayout(activity).apply { setBackgroundColor(AndroidColor.WHITE) }
    root.addView(view, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    activity.setContentView(root)
    assertThat(ScreenSettle.settle(decor, ::idle)).isTrue()
  }

  private fun execute(action: UiAction): ActionExecutionResult {
    val result =
      ActionExecutor.execute(
        root = decor,
        action = action,
        adapters = MaterialAdapters.ALL,
        clock = clock,
        settleHeld = { view ->
          val wasPaused = ShadowChoreographer.isPaused()
          ShadowChoreographer.setPaused(true)
          try {
            ScreenSettle.settleHeld(view, ::idleZero)
          } finally {
            ShadowChoreographer.setPaused(wasPaused)
          }
        },
      )
    assertThat(ScreenSettle.settle(decor, ::idle)).isTrue()
    return result
  }

  private fun idle() {
    rule.waitForIdle()
  }

  private fun idleZero() {
    TestMainLooper.idleAtCurrentTime(rule.mainClock)
  }

  private companion object {
    const val ROW_DP = 60f
  }
}
