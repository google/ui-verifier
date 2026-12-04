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

import android.os.Looper
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import java.time.Duration
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Every touch that [TouchSimulator] synthesizes is a finger on the touch screen, as a device sends
 * it (docs/touch_dispatch.md, "Finger touches"): a View sees `TOOL_TYPE_FINGER` from
 * `SOURCE_TOUCHSCREEN`, and Compose sees `PointerType.Touch`, for taps, long presses, held and
 * flung gestures, and `ACTION_OUTSIDE`.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
class TouchSimulatorTest {

  private lateinit var activity: ComponentActivity

  @Before
  fun setUp() {
    val controller = Robolectric.buildActivity(ComponentActivity::class.java)
    activity = controller.setup().get()
  }

  @Test
  fun everyTouch_isAFingerOnTheTouchScreen_forAView() {
    val events = ArrayList<String>()
    val content =
      View(activity).apply {
        setOnTouchListener { _, event ->
          events.add(describe(event))
          true
        }
      }
    activity.setContentView(FrameLayout(activity).apply { addView(content) })
    val root = settled()

    touchEverywayAt(root)

    assertThat(events).isNotEmpty()
    assertThat(events.toSet()).containsExactly("finger from touchscreen")
  }

  @Test
  fun outsideTouch_isAFingerOnTheTouchScreen() {
    val events = ArrayList<String>()
    activity.setContentView(View(activity))
    val root = settled()
    root.setOnTouchListener { _, event ->
      events.add("${event.actionMasked} ${describe(event)}")
      true
    }

    TouchSimulator.sendOutside(root, 10f, 10f)

    assertThat(events).containsExactly("${MotionEvent.ACTION_OUTSIDE} finger from touchscreen")
  }

  @Test
  fun everyTouch_isATouchPointer_forCompose() {
    val types = ArrayList<PointerType>()
    activity.setContentView(
      ComposeView(activity).apply {
        setContent {
          Box(
            Modifier.fillMaxSize().pointerInput(Unit) {
              awaitPointerEventScope {
                while (true) {
                  val event = awaitPointerEvent(PointerEventPass.Initial)
                  for (change in event.changes) types.add(change.type)
                }
              }
            }
          )
        }
      }
    )
    val root = settled()

    touchEverywayAt(root)

    assertThat(types).isNotEmpty()
    assertThat(types.toSet()).containsExactly(PointerType.Touch)
  }

  // Gesture shape (docs/touch_dispatch.md, "Gesture shape"): the first move lands one pixel past
  // the touch slop one frame after ACTION_DOWN, then the interpolation goes on unchanged.

  @Test
  fun heldSwipe_firstMoveLandsJustPastTheSlop_thenTheInterpolationUnchanged() {
    val (root, events) = recordingRoot()
    val slop = ViewConfiguration.get(activity).scaledTouchSlop
    val x = root.width / 2f
    val y = 1300f

    TouchSimulator.performGesture(root, x, y, x, y - 900f, { ms -> idleFor(ms) })

    val moves = events.filter { it.action == MotionEvent.ACTION_MOVE }
    assertThat(events.first().action).isEqualTo(MotionEvent.ACTION_DOWN)
    assertThat(moves[0].dy).isEqualTo(-(slop + 1f))
    assertThat(moves[0].dt).isEqualTo(TouchSimulator.FRAME_DURATION_MS)
    // The 12 points of the interpolation, 75 px apart, each one frame after the last.
    val steps = TouchSimulator.SWIPE_STEPS
    for (step in 1..steps) {
      assertThat(moves[step].dy).isWithin(0.01f).of(-900f * step / steps)
      assertThat(moves[step].dt).isEqualTo((step + 1) * TouchSimulator.FRAME_DURATION_MS)
    }
    assertThat(moves).hasSize(1 + steps + TouchSimulator.HOLD_FRAMES)
    val up = events.last()
    assertThat(up.action).isEqualTo(MotionEvent.ACTION_UP)
    // 432 ms, less than the long-press timeout.
    assertThat(up.dt).isEqualTo((1 + steps + TouchSimulator.HOLD_FRAMES) * 16L)
    assertThat(up.dt).isLessThan(ViewConfiguration.getLongPressTimeout().toLong())
  }

  @Test
  fun fling_keepsItsReleaseVelocity_withoutThePointsThatTheSlopMovePassed() {
    val (root, events) = recordingRoot()
    val slop = ViewConfiguration.get(activity).scaledTouchSlop
    val x = 700f
    val y = root.height / 2f
    // 20 px a frame: the first point of the interpolation (20 px) is short of the slop.
    val distance = 400f

    TouchSimulator.performGesture(
      root,
      x,
      y,
      x - distance,
      y,
      { ms -> idleFor(ms) },
      release = TouchSimulator.GestureRelease.FLING,
    )

    val moves = events.filter { it.action == MotionEvent.ACTION_MOVE }
    assertThat(moves[0].dx).isEqualTo(-(slop + 1f))
    assertThat(moves[1].dx).isWithin(0.01f).of(-40f)
    assertThat(moves).hasSize(TouchSimulator.FLING_STEPS)
    // The last 100 ms that the velocity trackers read move at the speed of the interpolation.
    for (i in moves.size - 7 until moves.size) {
      assertThat(moves[i].dx - moves[i - 1].dx).isWithin(0.01f).of(-distance / 20f)
      assertThat(moves[i].dt - moves[i - 1].dt).isEqualTo(TouchSimulator.FRAME_DURATION_MS)
    }
    val up = events.last()
    assertThat(up.action).isEqualTo(MotionEvent.ACTION_UP)
    assertThat(up.dt).isEqualTo(moves.last().dt)
  }

  @Test
  fun gestureNoLongerThanTheSlop_hasNoSlopMove() {
    val (root, events) = recordingRoot()
    val x = root.width / 2f
    val y = root.height / 2f

    TouchSimulator.performGesture(root, x, y, x, y - 24f, { ms -> idleFor(ms) })

    val moves = events.filter { it.action == MotionEvent.ACTION_MOVE }
    assertThat(moves[0].dy).isWithin(0.01f).of(-2f)
    assertThat(moves).hasSize(TouchSimulator.SWIPE_STEPS + TouchSimulator.HOLD_FRAMES)
  }

  /** One event, at its offset from the gesture's `ACTION_DOWN` in place and time. */
  private class Recorded(val action: Int, val dx: Float, val dy: Float, val dt: Long)

  /** A settled window whose content records every touch event it gets. */
  private fun recordingRoot(): Pair<View, List<Recorded>> {
    val events = ArrayList<Recorded>()
    var downX = 0f
    var downY = 0f
    val content =
      View(activity).apply {
        setOnTouchListener { _, event ->
          if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            downX = event.x
            downY = event.y
          }
          val dt = event.eventTime - event.downTime
          events.add(Recorded(event.actionMasked, event.x - downX, event.y - downY, dt))
          true
        }
      }
    activity.setContentView(FrameLayout(activity).apply { addView(content) })
    return Pair(settled(), events)
  }

  /** A tap, a long press, a held drag, and a fling in the middle of [root]. */
  private fun touchEverywayAt(root: View) {
    val x = root.width / 2f
    val y = root.height / 2f
    val advance = { ms: Long -> idleFor(ms) }
    TouchSimulator.tap(root, x, y)
    idleFor(500)
    TouchSimulator.hold(root, x, y, advance)
    idleFor(500)
    TouchSimulator.performGesture(root, x, y, x, y - 200f, advance)
    idleFor(500)
    TouchSimulator.performGesture(
      root,
      x,
      y,
      x - 200f,
      y,
      advance,
      release = TouchSimulator.GestureRelease.FLING,
    )
    idleFor(500)
  }

  private fun describe(event: MotionEvent): String {
    val tool = if (event.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER) "finger" else "other tool"
    val source =
      if (event.source == InputDevice.SOURCE_TOUCHSCREEN) "touchscreen"
      else "source ${event.source}"
    return "$tool from $source"
  }

  private fun settled(): View {
    val decor = activity.window.decorView
    check(ScreenSettle.settle(decor, ::idle))
    return decor
  }

  private fun idle() {
    shadowOf(Looper.getMainLooper()).idle()
  }

  private fun idleFor(ms: Long) {
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
  }
}
