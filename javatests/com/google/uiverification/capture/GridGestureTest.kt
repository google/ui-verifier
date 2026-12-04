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
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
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
 * Where [TouchSimulator] puts the finger for a swipe on a card of a `RecyclerView` grid. Apart from
 * [GestureGeometryTest] so that only this test depends on `RecyclerView` and `ItemTouchHelper`.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GridGestureTest {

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
  fun swipeOnACardOfAGrid_touchesThatCardOnly() {
    // Three cards side by side in a grid that is wider than they are: a swipe of the middle card's
    // title starts on the middle card, never on its neighbor to the end.
    val touched = mutableListOf<String>()
    val names = listOf("A", "B", "C")
    val grid =
      RecyclerView(activity).apply {
        layoutManager = GridLayoutManager(activity, 3)
        adapter =
          object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount() = names.size

            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
              object :
                RecyclerView.ViewHolder(
                  FrameLayout(activity).apply {
                    layoutParams = RecyclerView.LayoutParams(MATCH_PARENT, px(120f))
                    addView(text(), FrameLayout.LayoutParams(px(40f), px(24f)))
                  }
                ) {}

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
              val card = holder.itemView as FrameLayout
              (card.getChildAt(0) as TextView).text = names[position]
              card.setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) touched.add(names[position])
                true
              }
            }
          }
      }
    setContent(grid)

    val swipe = UiAction.Swipe(UiTarget(text = "B"), SwipeDirection.START)
    assertThat(execute(swipe).targetResolved).isTrue()

    assertThat(touched).containsExactly("B")
  }

  @Test
  fun swipeOfACard_flingsItAwayWhereADragThatStopsCannot() {
    // Four cards in a row of an 800 px grid: ItemTouchHelper dismisses a card that stops past half
    // the grid's width (400 px), which no finger that starts on the second card can reach on the
    // screen; a user flicks it, and so does the swipe.
    val swiped = mutableListOf<String>()
    val names = listOf("A", "B", "C", "D")
    val grid =
      RecyclerView(activity).apply {
        layoutManager = GridLayoutManager(activity, 4)
        adapter =
          object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount() = names.size

            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
              object :
                RecyclerView.ViewHolder(
                  FrameLayout(activity).apply {
                    layoutParams = RecyclerView.LayoutParams(MATCH_PARENT, px(120f))
                    addView(text(), FrameLayout.LayoutParams(px(40f), px(24f)))
                  }
                ) {}

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
              ((holder.itemView as FrameLayout).getChildAt(0) as TextView).text = names[position]
            }
          }
      }
    val callback =
      object : ItemTouchHelper.SimpleCallback(0, ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT) {
        override fun onMove(
          recyclerView: RecyclerView,
          viewHolder: RecyclerView.ViewHolder,
          target: RecyclerView.ViewHolder,
        ) = false

        override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {
          swiped.add(names[viewHolder.bindingAdapterPosition])
        }
      }
    ItemTouchHelper(callback).attachToRecyclerView(grid)
    setContent(grid)

    val swipe = UiAction.Swipe(UiTarget(text = "B"), SwipeDirection.START)
    assertThat(execute(swipe).targetResolved).isTrue()

    assertThat(swiped).containsExactly("B")
  }

  private fun text(): TextView =
    TextView(activity).apply {
      textSize = 16f
      setTextColor(AndroidColor.RED)
      includeFontPadding = false
      gravity = Gravity.CENTER_VERTICAL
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
}
