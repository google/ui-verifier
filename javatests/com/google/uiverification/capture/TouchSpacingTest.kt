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
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.capture.view.material.MaterialAdapters
import com.google.uiverification.testing.TestMainLooper
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Two touch steps in a row are two separate gestures, not a double tap: [ActionExecutor.execute]
 * starts each touch after the double-tap timeout of the touch before it, on both toolkits
 * (docs/touch_dispatch.md, "Separate gestures"). Each step is settled as the trace runner does,
 * which can take only a few frames of the clock.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TouchSpacingTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

  private val clock =
    TraceClock(
      advance = { ms -> TestMainLooper.advance(rule.mainClock, ms) },
      idleAtCurrentTime = { TestMainLooper.idleAtCurrentTime(rule.mainClock) },
      drivesComposeTimers = true,
      deliverWindowFocus = null,
    )

  private val doubleTapTimeout = ViewConfiguration.getDoubleTapTimeout().toLong()

  @Test
  fun consecutiveClicksOnAView_areTwoTaps_notADoubleTap() {
    var taps = 0
    var doubleTaps = 0
    val activity = rule.activity
    val detector =
      GestureDetector(
        activity,
        object : GestureDetector.SimpleOnGestureListener() {
          override fun onDown(e: MotionEvent): Boolean = true

          override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            taps++
            return true
          }

          override fun onDoubleTap(e: MotionEvent): Boolean {
            doubleTaps++
            return true
          }
        },
      )
    val label =
      TextView(activity).apply {
        text = "Tap me"
        textSize = 20f
        setTextColor(AndroidColor.RED)
        setOnTouchListener { _, event -> detector.onTouchEvent(event) }
      }
    val root = FrameLayout(activity).apply { setBackgroundColor(AndroidColor.WHITE) }
    root.addView(label, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
    rule.runOnUiThread { activity.setContentView(root) }
    settle()

    click("Tap me")
    click("Tap me")
    clock.advance(doubleTapTimeout)

    assertThat(taps to doubleTaps).isEqualTo(2 to 0)
  }

  @OptIn(ExperimentalFoundationApi::class)
  @Test
  fun consecutiveClicksOnCompose_areTwoClicks_notADoubleClick() {
    var clicks = 0
    var doubleClicks = 0
    val activity = rule.activity
    val root =
      ComposeView(activity).apply {
        setContent {
          Box(Modifier.fillMaxSize().background(Color.White)) {
            Box(
              Modifier.size(200.dp, 48.dp).combinedClickable(onDoubleClick = { doubleClicks++ }) {
                clicks++
              }
            ) {
              BasicText("Tap me")
            }
          }
        }
      }
    rule.runOnUiThread { activity.setContentView(root) }
    settle()

    click("Tap me")
    click("Tap me")
    clock.advance(doubleTapTimeout)

    assertThat(clicks to doubleClicks).isEqualTo(2 to 0)
  }

  @Test
  fun touchWait_isWhatRemainsOfTheDoubleTapTimeout() {
    assertThat(ActionExecutor.touchWait(null, 1_000)).isEqualTo(doubleTapTimeout)
    assertThat(ActionExecutor.touchWait(1_000, 1_100)).isEqualTo(doubleTapTimeout - 100)
    assertThat(ActionExecutor.touchWait(1_000, 1_000 + doubleTapTimeout)).isEqualTo(0)
    assertThat(ActionExecutor.touchWait(1_000, 5_000)).isEqualTo(0)
    // A clock that went back (another test) waits the whole timeout.
    assertThat(ActionExecutor.touchWait(5_000, 1_000)).isEqualTo(doubleTapTimeout)
  }

  /** Clicks [text] and settles in frames of the clock, as the trace runner settles a step. */
  private fun click(text: String) {
    val result =
      ActionExecutor.execute(
        root = decor(),
        action = UiAction.Click(UiTarget(text = text)),
        adapters = MaterialAdapters.ALL,
        clock = clock,
      )
    assertThat(result.targetResolved).isTrue()
    clock.advance(TraceRunner.FRAME_MS)
  }

  private fun settle() {
    rule.waitForIdle()
  }

  private fun decor(): View = rule.activity.window.decorView
}
