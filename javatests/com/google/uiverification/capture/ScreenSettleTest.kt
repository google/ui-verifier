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

import android.animation.LayoutTransition
import android.animation.ValueAnimator
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.Window
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.ComponentDialog
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.AffordanceAspect
import com.google.uiverification.aspect.Argb
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.testing.TestMainLooper
import java.time.Duration
import kotlin.math.abs
import kotlin.math.roundToInt
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer

/**
 * Checks that [ScreenSettle] brings a screen to its latest state, judged by a hardware rendering of
 * the window, and that it reports a screen that never settles.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenSettleTest {

  private lateinit var activity: ComponentActivity
  private val activities = ArrayList<ComponentActivity>()
  private val dialogs = ArrayList<Dialog>()

  @Before
  fun setUp() {
    activity = newActivity()
  }

  @After
  fun tearDown() {
    // Dismiss any shown dialogs and detach content so no pending Compose frame or animation leaks
    // on the shared main-thread dispatcher when an earlier assertion fails.
    for (dialog in dialogs) {
      if (dialog.isShowing) {
        dialog.dismiss()
      }
    }
    dialogs.clear()
    for (act in activities) {
      act.setContentView(View(act))
    }
    TestMainLooper.idle()
    activities.clear()
  }

  private fun newActivity(): ComponentActivity =
    Robolectric.buildActivity(ComponentActivity::class.java).setup().get().also {
      activities.add(it)
    }

  /**
   * A new text in a node whose size does not change is laid out only when the host is drawn. The
   * host sits inside other Views, so this also checks that its pending draw reaches the flags of
   * the window's root View, which is what [ScreenSettle] reads.
   */
  @Test
  fun composeChangeIsCapturedAfterSettle() {
    val text = mutableStateOf("OLD")
    val composeView =
      ComposeView(activity).apply {
        setContent {
          Box(Modifier.size(300.dp, 50.dp)) {
            BasicText(text.value, style = TextStyle(color = Color.Red, fontSize = 16.sp))
          }
        }
      }
    val root =
      LinearLayout(activity).apply {
        addView(FrameLayout(activity).apply { addView(composeView) }, MATCH_PARENT, MATCH_PARENT)
      }
    activity.setContentView(root)
    assertThat(settle()).isTrue()

    text.value = "NEW TEXT"
    TestMainLooper.idle()

    // The pitfall: an idle looper is not enough under Robolectric. The stale capture shows
    // neither text: the old layout no longer matches the semantics. On Compose versions whose
    // first accessibility query asks the host for a layout, it must also be the first capture of
    // the host.
    assertThat(texts()).doesNotContain("NEW TEXT")
    val decor = activity.window.decorView
    assertThat(decor.isDirty || decor.isLayoutRequested).isTrue()

    assertThat(settle()).isTrue()

    val aspect = capture().single()
    assertThat(aspect.text).isEqualTo("NEW TEXT")
    val ink = redInk()
    // The text has no descenders, so its ink ends on the baseline.
    assertThat(abs(ink.bottom - aspect.lastBaseline)).isAtMost(TOLERANCE_PX)
    assertThat(abs(ink.right - aspect.bounds.right)).isAtMost(TOLERANCE_PX)
  }

  /**
   * Any side effect of querying the host for accessibility node infos does not reach a capture
   * taken in order (action, settle, capture): the scene of
   * composeAnimationStartedByLayoutIsCapturedAtItsEnd gives the same capture whether its host was
   * queried before the tap or not.
   */
  @Test
  fun accessibilityQueryBeforeTheActionDoesNotChangeTheCapture() {
    val withoutQuery = tapAndCapture(queryFirst = false)
    activity = newActivity()
    val withQuery = tapAndCapture(queryFirst = true)

    assertThat(withQuery.aspectsOf<TextAspect>().map { it.text })
      .containsExactly("END", "NEW", "MOVED")
    assertThat(withQuery.aspectsOf<AffordanceAspect>()).isNotEmpty()
    assertThat(withQuery).isEqualTo(withoutQuery)
  }

  /**
   * On some Compose versions, the first accessibility query of a host asks it for a layout, which
   * the next idle or settle runs, not the capture: the affordances, read last, do not change the
   * drawn aspects of the same capture, and a capture taken again right away is the same, even of a
   * stale screen.
   */
  @Test
  fun affordancesReadLastDoNotChangeTheDrawnAspects() {
    val text = mutableStateOf("OLD")
    activity.setContentView(
      ComposeView(activity).apply {
        setContent {
          Box(Modifier.size(300.dp, 50.dp)) { BasicText(text.value, Modifier.clickable {}) }
        }
      }
    )
    val decor = activity.window.decorView
    assertThat(settle()).isTrue()

    val settled = ScreenCapture.capture(decor)
    assertThat(ScreenCapture.capture(decor)).isEqualTo(settled)
    assertThat(settle()).isTrue()
    assertThat(ScreenCapture.capture(decor)).isEqualTo(settled)
    assertThat(decor.isLayoutRequested).isFalse()

    // The pitfall order, on purpose: a change captured without settling.
    text.value = "NEW TEXT"
    TestMainLooper.idle()
    val stale = ScreenCapture.capture(decor)

    assertThat(settled.aspectsOf<AffordanceAspect>()).hasSize(1)
    assertThat(stale.aspectsOf<TextAspect>().map { it.text }).doesNotContain("NEW TEXT")
    assertThat(ScreenCapture.capture(decor)).isEqualTo(stale)
    assertThat(settle()).isTrue()
    assertThat(texts()).containsExactly("NEW TEXT")
  }

  /**
   * A state change that is never recomposed marks no View, so the flags of the window alone would
   * call the stale screen settled. The idle here runs nothing, as when Compose's main thread
   * dispatcher is stuck after an earlier test in the same JVM; the recomposer still has the change
   * pending, so the screen is not settled until an idle that recomposes.
   */
  @Test
  fun composeChangeThatIsNotRecomposedDoesNotSettle() {
    val text = mutableStateOf("OLD")
    val composeView =
      ComposeView(activity).apply {
        setContent {
          Box(Modifier.size(300.dp, 50.dp)) {
            BasicText(text.value, style = TextStyle(color = Color.Red, fontSize = 16.sp))
          }
        }
      }
    activity.setContentView(composeView)
    assertThat(settle()).isTrue()

    text.value = "NEW TEXT"

    assertThat(ScreenSettle.settle(activity.window.decorView, idle = {})).isFalse()
    assertThat(settle()).isTrue()
    assertThat(ScreenCapture.capture(composeView).aspectsOf<TextAspect>().map { it.text })
      .containsExactly("NEW TEXT")
  }

  @Test
  fun viewChangeIsCapturedAfterSettle() {
    val view =
      TextView(activity).apply {
        text = "OLD"
        setTextColor(AndroidColor.RED)
      }
    activity.setContentView(FrameLayout(activity).apply { addView(view) })
    assertThat(settle()).isTrue()

    view.text = "NEW TEXT"

    assertThat(settle()).isTrue()
    assertThat(texts()).containsExactly("NEW TEXT")
  }

  /** Capturing and settling change nothing on a settled screen, so every capture is the same. */
  @Test
  fun settledScreenIsCapturedTheSameEveryTime() {
    val root =
      LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        addView(TextView(activity).apply { text = "VIEW" })
        addView(ComposeView(activity).apply { setContent { BasicText("COMPOSE") } })
      }
    activity.setContentView(root)
    assertThat(settle()).isTrue()

    val first = ScreenCapture.capture(activity.window.decorView)
    val second = ScreenCapture.capture(activity.window.decorView)
    assertThat(settle()).isTrue()
    val third = ScreenCapture.capture(activity.window.decorView)

    assertThat(first.aspectsOf<TextAspect>().map { it.text }).containsExactly("VIEW", "COMPOSE")
    assertThat(second).isEqualTo(first)
    assertThat(third).isEqualTo(first)
  }

  /**
   * The pitfall behind screenshots that show an animation that has not run. Compose starts an
   * animation that follows a measured size (`Modifier.animateContentSize`, the placement of a
   * `LazyColumn` item) when it measures the node, and it measures a change that does not resize its
   * host only when the host is drawn. However long the looper idles, the animation does not start,
   * and the first draw after the tap draws the first frame of the animation: the screen as it was
   * before the tap. The scene must not be captured before the tap (see
   * composeChangeIsCapturedAfterSettle).
   */
  @Test
  fun composeAnimationStartedByLayoutDoesNotRunWhileIdling() {
    val top = showAnimatedComposeScene(atEnd = false)

    tap(top + px(10f))
    for (i in 0 until 20) shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
    val drawn = softwareRendering()

    assertThat(inkRows(drawn, leftHalf(), ::isRed)?.last).isEqualTo(top + px(COLLAPSED_DP) - 1)
    assertThat(inkRows(drawn, rightHalf(), ::isBlue)?.first).isEqualTo(top)
  }

  /**
   * The screenshot of the scene of composeAnimationStartedByLayoutIsCapturedAtItsEnd, taken after
   * the tap and the settle ([Screenshots], docs/screenshots.md), is the screenshot of the same
   * scene shown at its end, and differs from one taken after idling only (the pitfall of
   * composeAnimationStartedByLayoutDoesNotRunWhileIdling): no screenshot shows a frame in the
   * middle of the animation or before it.
   */
  @Test
  fun screenshotAfterSettleShowsTheAnimationAtItsEnd() {
    val top = showAnimatedComposeScene(atEnd = false)
    tap(top + px(10f))
    assertThat(settle()).isTrue()
    val afterTap = checkNotNull(Screenshots.render(activity.window.decorView))

    activity = newActivity()
    assertThat(showAnimatedComposeScene(atEnd = true)).isEqualTo(top)
    val atEnd = checkNotNull(Screenshots.render(activity.window.decorView))

    activity = newActivity()
    assertThat(showAnimatedComposeScene(atEnd = false)).isEqualTo(top)
    tap(top + px(10f))
    for (i in 0 until 20) shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
    val idledOnly = checkNotNull(Screenshots.render(activity.window.decorView))

    assertThat(afterTap.sameAs(atEnd)).isTrue()
    assertThat(idledOnly.sameAs(atEnd)).isFalse()
    afterTap.recycle()
    atEnd.recycle()
    idledOnly.recycle()
  }

  /**
   * [ScreenSettle] draws, so the animations of composeAnimationStartedByLayoutDoesNotRunWhileIdling
   * start and end before the capture: the capture equals that of the same scene shown at its end
   * without an animation.
   */
  @Test
  fun composeAnimationStartedByLayoutIsCapturedAtItsEnd() {
    val top = showAnimatedComposeScene(atEnd = false)

    tap(top + px(10f))
    assertThat(settle()).isTrue()

    val animated = textBounds()
    val rendered = hardwareRendering()
    assertThat(inkRows(rendered, leftHalf(), ::isRed)?.last).isEqualTo(top + px(EXPANDED_DP) - 1)
    assertThat(inkRows(rendered, rightHalf(), ::isBlue)?.first).isEqualTo(top + px(ROW_DP))
    assertThat(showAnimatedComposeScene(atEnd = true)).isEqualTo(top)
    assertThat(animated.keys).containsExactly("END", "NEW", "MOVED")
    assertThat(animated).isEqualTo(textBounds())
  }

  /**
   * The View counterpart of composeAnimationStartedByLayoutIsCapturedAtItsEnd: a `LayoutTransition`
   * starts, during layout, the animation that moves the Views below a View that appears.
   * Robolectric runs layout traversals while the looper idles, so this animation runs without a
   * draw; only Compose needs the draws of [ScreenSettle] for it.
   */
  @Test
  fun viewAnimationStartedByLayoutIsCapturedAtItsEnd() {
    val endTop = showAppearingViewScene(appeared = true)
    val atEnd = textBounds()
    val top = showAppearingViewScene(appeared = false)
    assertThat(top).isEqualTo(endTop)

    tap(top + px(10f))
    for (i in 0 until 20) shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
    assertThat(textBounds()).isEqualTo(atEnd)

    assertThat(settle()).isTrue()
    assertThat(atEnd.keys).containsExactly("TAP", "BELOW")
    assertThat(textBounds()).isEqualTo(atEnd)
  }

  @Test
  fun screenThatAlwaysRedrawsDoesNotSettle() {
    activity.setContentView(FrameLayout(activity).apply { addView(AlwaysRedrawing(activity)) })

    assertThat(settle()).isFalse()
  }

  /** A View that asks for another draw every time it is drawn, like an endless animation. */
  private class AlwaysRedrawing(context: Context) : View(context) {
    override fun onDraw(canvas: Canvas) {
      super.onDraw(canvas)
      invalidate()
    }
  }

  /**
   * A dialog is a window of its own, with its own root View: a Compose change inside it leaves its
   * pending flags on that root, not on the activity's, so settle must draw and check that root.
   */
  @Test
  fun composeChangeInsideADialogIsCapturedAfterSettle() {
    val text = mutableStateOf("OLD")
    // A ComponentDialog gives its View tree the lifecycle owner that a ComposeView needs.
    val dialog = ComponentDialog(activity).also { dialogs.add(it) }
    dialog.setContentView(
      ComposeView(activity).apply {
        setContent {
          Box(Modifier.size(300.dp, 50.dp)) {
            BasicText(text.value, style = TextStyle(color = Color.Red, fontSize = 16.sp))
          }
        }
      }
    )
    dialog.show()
    assertThat(settle()).isTrue()

    text.value = "NEW TEXT"
    TestMainLooper.idle()

    val dialogWindow = checkNotNull(dialog.window) { "Dialog has no window" }
    val dialogRoot = dialogWindow.decorView
    assertThat(dialogRoot.isDirty || dialogRoot.isLayoutRequested).isTrue()
    val decor = activity.window.decorView
    assertThat(decor.isDirty || decor.isLayoutRequested).isFalse()

    assertThat(settle()).isTrue()

    val aspect = capture().single()
    assertThat(aspect.text).isEqualTo("NEW TEXT")
    val ink = redInk(dialogWindow)
    assertThat(abs(ink.bottom - aspect.lastBaseline)).isAtMost(TOLERANCE_PX)
    assertThat(abs(ink.right - aspect.bounds.right)).isAtMost(TOLERANCE_PX)
  }

  /** A dialog that never settles keeps the screen from settling. */
  @Test
  fun dialogThatAlwaysRedrawsDoesNotSettle() {
    activity.setContentView(TextView(activity).apply { text = "BEHIND" })
    assertThat(settle()).isTrue()
    val dialog = Dialog(activity).also { dialogs.add(it) }
    dialog.setContentView(AlwaysRedrawing(activity))
    dialog.show()

    assertThat(settle()).isFalse()
  }

  /**
   * Holding a View with a [RippleDrawable] background and a long-click listener for less than the
   * long-press timeout: [ScreenSettle.settleHeld] with `ShadowChoreographer.setPaused(true)` and
   * `idleFor(Duration.ZERO)` settles a layout change made on `ACTION_DOWN` without advancing
   * [SystemClock.uptimeMillis] or firing the long click, and releasing fires the click. Without
   * pausing `ShadowChoreographer`, drawing the pressed ripple runs the ripple's vsyncs for several
   * seconds inside `idleFor(Duration.ZERO)`, past the long-press timeout, misfiring the long click
   * and making [ScreenSettle.settleHeld] return `false`.
   */
  @Test
  fun viewHeldWithRippleSettlesWithoutMovingClockOrFiringLongClick() {
    var clicks = 0
    var longClicks = 0
    val view =
      TextView(activity).apply {
        text = "IDLE"
        textSize = 16f
        setTextColor(AndroidColor.RED)
        background =
          RippleDrawable(
            ColorStateList.valueOf(AndroidColor.LTGRAY),
            ColorDrawable(AndroidColor.WHITE),
            ColorDrawable(AndroidColor.BLACK),
          )
        setOnTouchListener { v, event ->
          when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> (v as TextView).text = "HELD"
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> (v as TextView).text = "IDLE"
          }
          false
        }
        setOnClickListener { clicks++ }
        setOnLongClickListener {
          longClicks++
          true
        }
      }
    activity.setContentView(FrameLayout(activity).apply { addView(view, px(300f), px(80f)) })
    assertThat(settle()).isTrue()
    val touchY = windowTop(view) + px(40f)

    val downTime = SystemClock.uptimeMillis()
    dispatchTouch(MotionEvent.ACTION_DOWN, downTime, px(150f).toFloat(), touchY.toFloat())
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
    view.requestLayout()
    val heldTime = SystemClock.uptimeMillis()
    assertThat(activity.window.decorView.isLayoutRequested).isTrue()
    assertThat(activity.window.decorView.isDirty).isTrue()

    assertThat(settleHeld()).isTrue()
    assertThat(SystemClock.uptimeMillis()).isEqualTo(heldTime)
    assertThat(longClicks).isEqualTo(0)
    assertThat(texts()).containsExactly("HELD")

    dispatchTouch(MotionEvent.ACTION_UP, downTime, px(150f).toFloat(), touchY.toFloat())
    shadowOf(Looper.getMainLooper()).idleFor(ShadowChoreographer.getFrameDelay())
    assertThat(settle()).isTrue()
    assertThat(longClicks).isEqualTo(0)
    assertThat(clicks).isEqualTo(1)
    assertThat(texts()).containsExactly("IDLE")
  }

  /**
   * Holding a Compose `combinedClickable` with a Material 3 ripple and press-dependent text:
   * [ScreenSettle.settleHeld] lays out the new text inside `dispatchDraw` without advancing
   * [SystemClock.uptimeMillis] or firing `onLongClick`, and releasing fires `onClick`.
   */
  @OptIn(ExperimentalFoundationApi::class)
  @Test
  fun composeCombinedClickableHeldWithRippleSettlesWithoutMovingClock() {
    var clicks = 0
    var longClicks = 0
    val composeView =
      ComposeView(activity).apply {
        setContent {
          MaterialTheme {
            val interactionSource = remember { MutableInteractionSource() }
            val isPressed = interactionSource.collectIsPressedAsState()
            Box(
              Modifier.size(300.dp, 80.dp)
                .combinedClickable(
                  interactionSource = interactionSource,
                  indication = ripple(),
                  onClick = { clicks++ },
                  onLongClick = { longClicks++ },
                )
            ) {
              BasicText(
                if (isPressed.value) "HELD" else "IDLE",
                style = TextStyle(color = Color.Red, fontSize = 16.sp),
              )
            }
          }
        }
      }
    activity.setContentView(composeView)
    assertThat(settle()).isTrue()
    val touchY = windowTop(composeView) + px(40f)

    val downTime = SystemClock.uptimeMillis()
    dispatchTouch(MotionEvent.ACTION_DOWN, downTime, px(150f).toFloat(), touchY.toFloat())
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
    val heldTime = SystemClock.uptimeMillis()
    assertThat(activity.window.decorView.isDirty).isTrue()

    assertThat(settleHeld()).isTrue()
    assertThat(SystemClock.uptimeMillis()).isEqualTo(heldTime)
    assertThat(longClicks).isEqualTo(0)
    assertThat(texts()).containsExactly("HELD")

    dispatchTouch(MotionEvent.ACTION_UP, downTime, px(150f).toFloat(), touchY.toFloat())
    shadowOf(Looper.getMainLooper()).idleFor(ShadowChoreographer.getFrameDelay())
    assertThat(settle()).isTrue()
    assertThat(longClicks).isEqualTo(0)
    assertThat(clicks).isEqualTo(1)
    assertThat(texts()).containsExactly("IDLE")
  }

  /**
   * [ScreenSettle.settleHeld] returns `false` when the caller's idle callback advances
   * [SystemClock.uptimeMillis], including when a pressed [RippleDrawable] is settled without
   * pausing `ShadowChoreographer`.
   */
  @Test
  fun settleHeldReturnsFalseWhenIdleMovesTheClock() {
    var longClicks = 0
    val view =
      TextView(activity).apply {
        text = "RIPPLE"
        background =
          RippleDrawable(
            ColorStateList.valueOf(AndroidColor.LTGRAY),
            ColorDrawable(AndroidColor.WHITE),
            ColorDrawable(AndroidColor.BLACK),
          )
        setOnLongClickListener {
          longClicks++
          true
        }
      }
    activity.setContentView(FrameLayout(activity).apply { addView(view, px(300f), px(80f)) })
    assertThat(settle()).isTrue()
    val touchY = windowTop(view) + px(40f)

    val downTime = SystemClock.uptimeMillis()
    dispatchTouch(MotionEvent.ACTION_DOWN, downTime, px(150f).toFloat(), touchY.toFloat())
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
    val heldTime = SystemClock.uptimeMillis()

    // Pitfall: idleFor(Duration.ZERO) with unpaused ShadowChoreographer runs the ripple's vsyncs
    // for several seconds once draw() starts the ripple animation, misfiring the long click.
    val unpausedSettled =
      ScreenSettle.settleHeld(activity.window.decorView) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ZERO)
      }
    assertThat(unpausedSettled).isFalse()
    assertThat(SystemClock.uptimeMillis() - heldTime).isAtLeast(500L)
    assertThat(longClicks).isEqualTo(1)

    // Guard check on a static screen when idleAtCurrentTime itself advances the clock.
    dispatchTouch(MotionEvent.ACTION_CANCEL, downTime, px(150f).toFloat(), touchY.toFloat())
    assertThat(settle()).isTrue()
    val staticSettled =
      ScreenSettle.settleHeld(activity.window.decorView) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1))
      }
    assertThat(staticSettled).isFalse()
  }

  /**
   * [ScreenSettle.settleBounded] still runs the finite animations of [showAnimatedComposeScene] to
   * their end, and returns `false` in bounded time for an endless Compose animation
   * (`rememberInfiniteTransition`, an indeterminate `CircularProgressIndicator`), where
   * Robolectric's unbounded `TestMainLooper.idle()` never returns, and for a frame loop that
   * changes nothing: a composition with work pending is never taken as a screen that no longer
   * changes.
   */
  @Test
  fun endlessAnimationDoesNotSettleWithBoundedIdleAndFiniteAnimationEnds() {
    val endTop = showAnimatedComposeScene(atEnd = true)
    val expectedEnd = textBounds()
    val top = showAnimatedComposeScene(atEnd = false)
    assertThat(top).isEqualTo(endTop)

    tap(top + px(10f))
    assertThat(settleBounded()).isTrue()
    assertThat(textBounds()).isEqualTo(expectedEnd)
    // A settled screen stays settled.
    assertThat(settleBounded()).isTrue()

    // Endless transition read in composition and layout.
    showCompose {
      val transition = rememberInfiniteTransition(label = "endless")
      val heightDp =
        transition.animateFloat(
          initialValue = 40f,
          targetValue = 120f,
          animationSpec = infiniteRepeatable(tween(500), RepeatMode.Reverse),
          label = "height",
        )
      Box(Modifier.fillMaxWidth().height(heightDp.value.dp)) { BasicText("PULSING") }
    }
    assertEndlessIsBounded()

    // Indeterminate Material 3 CircularProgressIndicator.
    showCompose { MaterialTheme { CircularProgressIndicator() } }
    assertEndlessIsBounded()

    // A frame loop that changes nothing a View records, as a Compose Popup watches its anchor. The
    // loop ends when its composition is disposed: `setContentView` below detaches the ComposeView,
    // which cancels the coroutine of the LaunchedEffect at its next `withFrameNanos`.
    showCompose {
      LaunchedEffect(Unit) { while (true) withFrameNanos {} }
      BasicText("STILL")
    }
    assertEndlessIsBounded()

    // Detach the endless Compose content and idle so no pending Compose frame leaks to later tests.
    activity.setContentView(View(activity))
    assertThat(settleBounded()).isTrue()
  }

  /**
   * [ScreenSettle.settleBounded] runs a finite Compose animation that is longer than the frames of
   * one pass to its end, although its frames change nothing that marks a View until the last one:
   * the windows are clean after the first pass while frames are still requested, and a composition
   * with work pending is never taken as a screen that no longer changes.
   */
  @Test
  fun finiteAnimationLongerThanOnePassSettlesWithBoundedIdle() {
    val text = mutableStateOf("RUNNING")
    showCompose {
      LaunchedEffect(Unit) {
        for (frame in 0 until LONG_ANIMATION_FRAMES) withFrameNanos {}
        text.value = "DONE"
      }
      BasicText(text.value)
    }
    assertThat(settleBounded()).isTrue()
    assertThat(texts()).containsExactly("DONE")
  }

  /**
   * View frames that change nothing for [ScreenSettle.STABLE_FRAMES] frames after an idle that
   * ended with a frame requested leave a screen that no longer changes: the settling ends without
   * running them all, so the clock does not move by the whole animation, and an app timer set when
   * the screen changed has not fired. The ripple of a menu item in a popup that closed before a
   * frame drew it asks for frames this way for about 7 seconds under Robolectric, and a snackbar
   * that times out after 5 seconds then disappeared inside the settling.
   */
  @Test
  fun viewFramesThatChangeNothingEndTheSettlingEarly() {
    val label = TextView(activity).apply { text = "SHOWN" }
    activity.setContentView(FrameLayout(activity).apply { addView(label) })
    assertThat(settleBounded()).isTrue()
    // An animation that draws nothing for 7 seconds, and a timer that changes the text after 5.
    ValueAnimator.ofFloat(0f, 1f).apply { duration = 7_000 }.start()
    label.postDelayed({ label.text = "TIMED OUT" }, 5_000)

    val before = SystemClock.uptimeMillis()
    assertThat(settleBounded()).isTrue()

    assertThat(texts()).containsExactly("SHOWN")
    assertThat(SystemClock.uptimeMillis() - before).isLessThan(5_000)
  }

  /**
   * The scroll bars of a View fade out in its own draws: once the fade starts, each draw computes
   * the alpha from the clock and asks for another draw until the fade's 250 ms are up.
   * Robolectric's frames do not draw, so with one draw per pass the fade moved one frame per pass
   * and the window stayed dirty after the last pass, with no frame requested: a `RecyclerView`
   * whose scroll bars an item animation woke never settled (docs/capture_timing.md, "What settle
   * guarantees"). [ScreenSettle.settleBounded] draws in each frame, as a device does, so the fade
   * ends and the screen settles without its scroll bar.
   */
  @Test
  fun scrollBarFadeRunByDrawsSettlesWithBoundedIdle() {
    val scrollView =
      ScrollView(activity).apply {
        setBackgroundColor(AndroidColor.WHITE)
        isVerticalScrollBarEnabled = true
        isScrollbarFadingEnabled = true
        verticalScrollbarThumbDrawable = ColorDrawable(AndroidColor.RED)
        // A View measured without a bound takes its minimum height.
        addView(View(activity).apply { minimumHeight = px(4000f) })
      }
    val decor = activity.window.decorView
    // Showing the scroll view wakes its scroll bar, which stays shown for a while, then fades.
    activity.setContentView(scrollView)
    assertThat(settleBounded()).isTrue()
    assertThat(redPixels(softwareRendering())).isGreaterThan(0)
    var waitedMs = 0L
    while (!decor.isDirty && waitedMs < MAX_SCROLL_BAR_DELAY_MS) {
      pausedIdleFor(ShadowChoreographer.getFrameDelay())
      waitedMs += ShadowChoreographer.getFrameDelay().toMillis()
    }
    // The fade has started and asked for a draw.
    assertThat(decor.isDirty).isTrue()

    assertThat(settleBounded()).isTrue()
    assertThat(decor.isDirty).isFalse()
    assertThat(redPixels(softwareRendering())).isEqualTo(0)
  }

  /**
   * A View that asks for a draw each time it is drawn but draws the same pixels leaves a screen
   * that no longer changes, and settles ([ScreenSettle.STABLE_FRAMES]).
   */
  @Test
  fun screenThatAlwaysRedrawsTheSamePixelsSettlesWithBoundedIdle() {
    activity.setContentView(FrameLayout(activity).apply { addView(AlwaysRedrawing(activity)) })

    assertStillScreenSettlesSoon()
    activity.setContentView(View(activity))
    assertThat(settleBounded()).isTrue()
  }

  /**
   * The dirty flag of a View that is never drawn is never cleared, and does not keep the screen
   * from settling. A `FrameLayout` that wraps its content and has a minimum height becomes 0 pixels
   * wide when its only child is gone; hiding the child marked it dirty, and a draw skips it, as it
   * covers no pixel. Its mark reached the root once, with the child's request, and the next draw
   * cleared the root. Such Views were reported in a screen that did not settle, but it was the
   * scroll bar fade of [scrollBarFadeRunByDrawsSettlesWithBoundedIdle] that kept it dirty.
   */
  @Test
  fun dirtyViewThatIsNeverDrawnDoesNotKeepTheScreenFromSettling() {
    val image =
      View(activity).apply {
        setBackgroundColor(AndroidColor.RED)
        layoutParams = FrameLayout.LayoutParams(px(40f), px(40f))
      }
    val container =
      FrameLayout(activity).apply {
        minimumHeight = px(48f)
        addView(image)
      }
    activity.setContentView(
      LinearLayout(activity).apply {
        addView(container, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
      }
    )
    assertThat(settleBounded()).isTrue()

    image.visibility = View.GONE

    assertThat(settleBounded()).isTrue()
    assertThat(container.width).isEqualTo(0)
    assertThat(container.height).isEqualTo(px(48f))
    assertThat(container.isDirty).isTrue()
    assertThat(activity.window.decorView.isDirty).isFalse()
    assertThat(redPixels(softwareRendering())).isEqualTo(0)
  }

  private fun showCompose(content: @Composable () -> Unit) {
    activity.setContentView(ComposeView(activity).apply { setContent(content) })
  }

  /** Settles an endless animation: `false`, after at most the frames the bound allows. */
  private fun assertEndlessIsBounded() {
    val before = SystemClock.uptimeMillis()
    assertThat(settleBounded()).isFalse()
    val frameMs = ShadowChoreographer.getFrameDelay().toMillis()
    // Each of the 5 passes idles twice; each idle runs at most MAX_IDLE_FRAMES frames.
    val maxMs = 5L * 2 * ScreenSettle.MAX_IDLE_FRAMES * frameMs
    assertThat(SystemClock.uptimeMillis() - before).isAtMost(maxMs)
  }

  /**
   * Settles a screen that asks for frames and draws the same pixels: `true`, after the first idle
   * and a few idles of [ScreenSettle.STABLE_FRAMES] frames, far fewer than the bound allows.
   */
  private fun assertStillScreenSettlesSoon() {
    val before = SystemClock.uptimeMillis()
    assertThat(settleBounded()).isTrue()
    val frameMs = ShadowChoreographer.getFrameDelay().toMillis()
    // The first idle, then one watched idle per remaining idle of the passes that run.
    val maxMs = (ScreenSettle.MAX_IDLE_FRAMES + 4L * (ScreenSettle.STABLE_FRAMES + 1)) * frameMs
    assertThat(SystemClock.uptimeMillis() - before).isAtMost(maxMs)
  }

  private fun settle(): Boolean =
    ScreenSettle.settle(activity.window.decorView, TestMainLooper::idle)

  private fun settleHeld(): Boolean {
    val wasPaused = ShadowChoreographer.isPaused()
    ShadowChoreographer.setPaused(true)
    return try {
      ScreenSettle.settleHeld(activity.window.decorView) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ZERO)
      }
    } finally {
      ShadowChoreographer.setPaused(wasPaused)
    }
  }

  private fun settleBounded(): Boolean {
    val looper = shadowOf(Looper.getMainLooper())
    val wasPaused = ShadowChoreographer.isPaused()
    ShadowChoreographer.setPaused(true)
    return try {
      ScreenSettle.settleBounded(
        activity.window.decorView,
        idleAtCurrentTime = { looper.idleFor(Duration.ZERO) },
        advanceFrame = { looper.idleFor(ShadowChoreographer.getFrameDelay()) },
        framePending = { ShadowChoreographer.getNextVsyncTimeNanos() > 0 },
      )
    } finally {
      ShadowChoreographer.setPaused(wasPaused)
    }
  }

  private fun dispatchTouch(action: Int, downTime: Long, x: Float, y: Float) {
    val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, y, 0)
    activity.window.decorView.dispatchTouchEvent(event)
    event.recycle()
  }

  private fun capture(): List<TextAspect> =
    ScreenCapture.capture(activity.window.decorView).aspectsOf<TextAspect>()

  private fun texts(): List<String> = capture().map { it.text }

  /** The bounds of each captured text, by text. */
  private fun textBounds(): Map<String, PxRect> = capture().associate { it.text to it.bounds }

  /**
   * Shows a "TAP" header that makes a [EXPANDED_DP] tall View appear below it, and the text "BELOW"
   * under both, in a `LinearLayout` that animates its layout changes.
   *
   * @param appeared shows the View from the start, without animating.
   * @return the top of the scene, in window pixels.
   */
  private fun showAppearingViewScene(appeared: Boolean): Int {
    val appearing = View(activity).apply { visibility = if (appeared) View.VISIBLE else View.GONE }
    val header =
      TextView(activity).apply {
        text = "TAP"
        setOnClickListener { appearing.visibility = View.VISIBLE }
      }
    val column =
      LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        layoutTransition = LayoutTransition()
        addView(header, MATCH_PARENT, px(ROW_DP))
        addView(appearing, MATCH_PARENT, px(EXPANDED_DP))
        addView(TextView(activity).apply { text = "BELOW" })
      }
    activity.setContentView(column)
    assertThat(settle()).isTrue()
    return windowTop(column)
  }

  /** Shows the scene of [showAnimatedComposeScene], taps it, settles, and captures it. */
  private fun tapAndCapture(queryFirst: Boolean): CaptureResult {
    val top = showAnimatedComposeScene(atEnd = false)
    if (queryFirst) {
      assertThat(ScreenCapture.capture(activity.window.decorView).aspectsOf<AffordanceAspect>())
        .isNotEmpty()
    }
    tap(top + px(10f))
    assertThat(settle()).isTrue()
    return ScreenCapture.capture(activity.window.decorView)
  }

  /**
   * Shows, in the left half, a red box that grows from [COLLAPSED_DP] to [EXPANDED_DP] with
   * `animateContentSize`, with the text "END" at its bottom, and in the right half a `LazyColumn`
   * whose blue row "MOVED" moves down one row with `animateItem` when a row is inserted above it. A
   * tap anywhere starts both. The host keeps its size.
   *
   * @return the top of the scene, in window pixels.
   */
  private fun showAnimatedComposeScene(atEnd: Boolean): Int {
    val expanded = mutableStateOf(atEnd)
    val rows = if (atEnd) mutableStateListOf("NEW", "MOVED") else mutableStateListOf("MOVED")
    val composeView =
      ComposeView(activity).apply {
        setContent {
          Row(
            Modifier.fillMaxSize().clickable {
              expanded.value = true
              rows.add(0, "NEW")
            }
          ) {
            Box(Modifier.weight(1f)) {
              Box(
                Modifier.fillMaxWidth()
                  .animateContentSize(tween(DURATION_MS))
                  .background(Color.Red)
                  .height(if (expanded.value) EXPANDED_DP.dp else COLLAPSED_DP.dp)
              ) {
                BasicText("END", Modifier.align(Alignment.BottomStart))
              }
            }
            LazyColumn(Modifier.weight(1f)) {
              items(rows, key = { it }) { row ->
                BasicText(
                  row,
                  Modifier.animateItem(
                      fadeInSpec = null,
                      fadeOutSpec = null,
                      placementSpec = tween(DURATION_MS),
                    )
                    .fillMaxWidth()
                    .height(ROW_DP.dp)
                    .background(if (row == "MOVED") Color.Blue else Color.White),
                )
              }
            }
          }
        }
      }
    activity.setContentView(composeView)
    assertThat(settle()).isTrue()
    return windowTop(composeView)
  }

  /** Taps the left part of the window at [y], in window pixels. */
  private fun tap(y: Int) {
    val time = SystemClock.uptimeMillis()
    for (action in intArrayOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
      val event = MotionEvent.obtain(time, time, action, px(10f).toFloat(), y.toFloat(), 0)
      activity.window.decorView.dispatchTouchEvent(event)
      event.recycle()
    }
  }

  /** The top of [view], in window pixels. */
  private fun windowTop(view: View): Int {
    val location = IntArray(2)
    view.getLocationInWindow(location)
    return location[1]
  }

  private fun px(dp: Float): Int = (dp * density()).roundToInt()

  private fun leftHalf(): IntRange = 0 until activity.window.decorView.width / 2

  private fun rightHalf(): IntRange =
    activity.window.decorView.width / 2 until activity.window.decorView.width

  /** The window drawn in software into a bitmap, as a screenshot of the window's root View is. */
  private fun softwareRendering(): Bitmap {
    val decor = activity.window.decorView
    val bitmap = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
    decor.draw(Canvas(bitmap))
    return bitmap
  }

  private fun hardwareRendering(window: Window = activity.window): Bitmap {
    val decor = window.decorView
    val bitmap = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
    PixelCopy.request(window, bitmap, {}, Handler(Looper.getMainLooper()))
    TestMainLooper.idle()
    return bitmap
  }

  /** The first and last rows, in window pixels, with a pixel in [columns] that is [ink]. */
  private fun inkRows(bitmap: Bitmap, columns: IntRange, ink: (Int) -> Boolean): IntRange? {
    var first = -1
    var last = -1
    for (y in 0 until bitmap.height) {
      for (x in columns) {
        if (ink(bitmap.getPixel(x, y))) {
          if (first < 0) first = y
          last = y
          break
        }
      }
    }
    return if (first < 0) null else first..last
  }

  private fun redPixels(bitmap: Bitmap): Int {
    var count = 0
    for (y in 0 until bitmap.height) {
      for (x in 0 until bitmap.width) {
        if (isRed(bitmap.getPixel(x, y))) count++
      }
    }
    return count
  }

  /** Moves the clock by [duration] with the frames paused, as [settleBounded] runs them. */
  private fun pausedIdleFor(duration: Duration) {
    val wasPaused = ShadowChoreographer.isPaused()
    ShadowChoreographer.setPaused(true)
    try {
      shadowOf(Looper.getMainLooper()).idleFor(duration)
    } finally {
      ShadowChoreographer.setPaused(wasPaused)
    }
  }

  private fun isRed(p: Int): Boolean = Argb(p).isRed()

  private fun isBlue(p: Int): Boolean = Argb(p).isBlue()

  private class Ink(val right: Int, val bottom: Int)

  /** The right and bottom edges, in window pixels, of the red ink in a hardware rendering. */
  private fun redInk(window: Window = activity.window): Ink {
    val bitmap = hardwareRendering(window)
    var right = Int.MIN_VALUE
    var bottom = Int.MIN_VALUE
    for (y in 0 until bitmap.height) {
      for (x in 0 until bitmap.width) {
        if (isRed(bitmap.getPixel(x, y))) {
          right = maxOf(right, x + 1)
          bottom = maxOf(bottom, y + 1)
        }
      }
    }
    check(right > Int.MIN_VALUE) { "no red ink drawn" }
    return Ink(right, bottom)
  }

  private fun density(): Float = activity.resources.displayMetrics.density

  private companion object {
    /** One pixel. */
    const val TOLERANCE_PX = 1f

    const val COLLAPSED_DP = 50f
    const val EXPANDED_DP = 200f
    const val ROW_DP = 50f
    const val DURATION_MS = 300

    /** Three passes of two idles of [ScreenSettle.MAX_IDLE_FRAMES]: longer than one pass. */
    const val LONG_ANIMATION_FRAMES = 3 * 2 * ScreenSettle.MAX_IDLE_FRAMES

    /** Longer than scroll bars woken while hidden stay shown (750 ms, `View.awakenScrollBars`). */
    const val MAX_SCROLL_BAR_DELAY_MS = 2000L
  }
}
