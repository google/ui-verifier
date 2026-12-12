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

package com.google.uiverification.endtoend

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.animation.AnimationUtils
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.TraceCapture
import com.google.uiverification.aspect.TraceJson
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.capture.CaptureExtras
import com.google.uiverification.capture.GestureFallback
import com.google.uiverification.capture.ScreenSettle
import com.google.uiverification.capture.SideEffectSource
import com.google.uiverification.capture.TraceClock
import com.google.uiverification.capture.TraceRunner
import com.google.uiverification.capture.TraceScenario
import com.google.uiverification.capture.TraceSuiteRun
import com.google.uiverification.diff.Finding
import com.google.uiverification.diff.TraceDiff
import com.google.uiverification.diff.TraceDiffReport
import com.google.uiverification.diff.Verdict
import com.google.uiverification.testing.TestMainLooper
import com.google.uiverification.testkit.touchmode.TouchModeWindowManager
import kotlin.math.roundToInt
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowToast
import org.robolectric.shadows.ShadowView
import org.robolectric.shadows.ShadowViewRootImpl

/**
 * Runs interaction traces on screens that each test builds in activities of its own, under a v2
 * `createAndroidComposeRule`.
 *
 * The rule's recomposer and `mainClock` drive the Compose content of every activity of the test, so
 * [clock] moves Robolectric's clock and `mainClock` together and drives Compose gesture timers
 * (docs/touch_dispatch.md). `ShadowChoreographer` is paused for the whole test, so that a frame
 * request does not move the clock by itself and View frames are pending until [clock] advances
 * (docs/capture_timing.md); [framePending] reports them to the runner. [clock] moves the window
 * focus through Robolectric's `ShadowViewRootImpl`, as `VerifierCapture` does.
 */
@TestOnly
class TraceHarness(private val rule: ComposeTestRule) {

  private val controllers = ArrayList<ActivityController<ComponentActivity>>()
  private val dialogs = ArrayList<Dialog>()

  /** The combined clock: Robolectric's looper and the rule's `mainClock`. */
  val clock =
    TraceClock(
      advance = { ms -> TestMainLooper.advance(rule.mainClock, ms) },
      idleAtCurrentTime = ::idleAtCurrentTime,
      drivesComposeTimers = true,
      deliverWindowFocus = { root, hasFocus ->
        Shadow.extract<ShadowViewRootImpl>(root.parent).callWindowFocusChanged(hasFocus)
      },
      runInfiniteAnimations = { run -> rule.mainClock.autoAdvance = !run },
    )

  /**
   * The seam's `awaitIdle` that [run] passes to the runner, as `VerifierCapture` passes
   * `VerifierSeam.awaitIdle`: waits for the app's work off the main thread. Nothing by default.
   */
  var awaitIdle: () -> Unit = {}

  /** Whether a View frame is requested and has not run. */
  val framePending: () -> Boolean = { ShadowChoreographer.getNextVsyncTimeNanos() > 0 }

  /** Call from `@Before`. */
  fun setUp() {
    ShadowChoreographer.setPaused(true)
    ShadowToast.reset()
  }

  /** Call from `@After`. */
  fun tearDown() {
    awaitIdle = {}
    try {
      closeAll()
    } finally {
      ShadowChoreographer.setPaused(false)
      if (viewAnimationsInDraw) {
        val before = realDrawTraversalsBefore
        if (before == null) {
          System.clearProperty(REAL_DRAW_TRAVERSALS_PROPERTY)
        } else {
          System.setProperty(REAL_DRAW_TRAVERSALS_PROPERTY, before)
        }
        realDrawTraversalsBefore = null
        ShadowView.setUseRealViewAnimations(false)
        viewAnimationsInDraw = false
      }
    }
  }

  private var viewAnimationsInDraw = false
  private var realDrawTraversalsBefore: String? = null

  /**
   * Runs legacy View animations in the View's draw for the rest of the test, as a device does and
   * as `VerifierCapture` runs them with `-Dui_verification.real_view_animations=true`:
   * Robolectric's real draw traversals (its property [REAL_DRAW_TRAVERSALS_PROPERTY], honored from
   * 4.17 on API 33 and later under native graphics) and real View animations. It also reads the
   * animation clock outside a frame: Robolectric resets the clock for each test but not the
   * animation clock's last reading (`VerifierCapture.rebaseAnimationClock`).
   */
  fun runViewAnimationsInDraw() {
    if (!viewAnimationsInDraw) {
      realDrawTraversalsBefore = System.setProperty(REAL_DRAW_TRAVERSALS_PROPERTY, "true")
      viewAnimationsInDraw = true
    } else {
      System.setProperty(REAL_DRAW_TRAVERSALS_PROPERTY, "true")
    }
    ShadowView.setUseRealViewAnimations(true)
    // Read for its side effect; its replacement, `getAnimationTimeNanos`, is newer than API 34.
    @Suppress("DEPRECATION") val unused = AnimationUtils.currentAnimationTimeMillis()
  }

  /** Records [dialog] so that it is dismissed when its scenario closes. */
  fun track(dialog: Dialog) {
    dialogs.add(dialog)
  }

  /** Runs one trace on screens built by [build], each in a fresh activity. */
  fun run(
    name: String,
    actions: List<UiAction>,
    clock: TraceClock = this.clock,
    gestureFallback: GestureFallback? = null,
    extras: CaptureExtras = CaptureExtras.NONE,
    awaitIdle: () -> Unit = this.awaitIdle,
    build: (ComponentActivity) -> TraceScenario,
  ): TraceCapture =
    TraceRunner.run(
      name = name,
      actions = actions,
      clock = clock,
      framePending = framePending,
      extras = extras,
      awaitIdle = awaitIdle,
      gestureFallback = gestureFallback,
      scenarioFactory = { scenario(build) },
    )

  /** Runs a suite of traces on screens built by [build], each in a fresh activity. */
  fun runSuite(
    traces: List<Pair<String, List<UiAction>>>,
    build: (ComponentActivity) -> TraceScenario,
  ): TraceSuiteRun =
    TraceRunner.runSuite(
      traces = traces,
      clock = clock,
      framePending = framePending,
      scenarioFactory = { scenario(build) },
    )

  /**
   * Runs [actions] on the legacy and migrated screens, checks that each capture survives a JSON
   * round trip, and diffs them.
   */
  fun runAndDiff(
    name: String,
    actions: List<UiAction>,
    legacy: (ComponentActivity) -> TraceScenario,
    migrated: (ComponentActivity) -> TraceScenario,
  ): TraceDiffReport = runAndDiff(name, actions, CaptureExtras.NONE, legacy, migrated)

  fun runAndDiff(
    name: String,
    actions: List<UiAction>,
    extras: CaptureExtras,
    legacy: (ComponentActivity) -> TraceScenario,
    migrated: (ComponentActivity) -> TraceScenario,
  ): TraceDiffReport {
    val legacyCapture = run(name, actions, extras = extras, build = legacy)
    val migratedCapture = run(name, actions, extras = extras, build = migrated)
    val legacyRead = TraceJson.read(TraceJson.write(legacyCapture))
    val migratedRead = TraceJson.read(TraceJson.write(migratedCapture))
    assertThat(legacyRead).isEqualTo(legacyCapture)
    assertThat(migratedRead).isEqualTo(migratedCapture)
    return TraceDiff.diff(legacyRead, migratedRead)
  }

  /** Shows [content] in [activity] on a white background and returns the decor View. */
  fun mountView(activity: ComponentActivity, content: View): View {
    val frame =
      FrameLayout(activity).apply {
        setBackgroundColor(AndroidColor.WHITE)
        addView(
          content,
          content.layoutParams ?: FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT),
        )
      }
    activity.setContentView(frame)
    return activity.window.decorView
  }

  /** Shows [content] in [activity] in a `MaterialTheme` on a white background. */
  fun mountCompose(activity: ComponentActivity, content: @Composable () -> Unit): View {
    val view =
      ComposeView(activity).apply {
        setContent {
          MaterialTheme { Box(Modifier.fillMaxSize().background(Color.White)) { content() } }
        }
      }
    activity.setContentView(view)
    return activity.window.decorView
  }

  /** The side effects of [activity] as Robolectric's shadows record them. */
  fun sideEffects(activity: ComponentActivity): SideEffectSource {
    val shadowActivity = shadowOf(activity)
    return object : SideEffectSource {
      override fun drainStartedIntents(): List<Intent> {
        val list = ArrayList<Intent>()
        while (true) {
          val next = shadowActivity.nextStartedActivity ?: break
          list.add(next)
        }
        return list
      }

      override val isFinishing: Boolean
        get() = activity.isFinishing

      override val resultCode: Int
        get() = shadowActivity.resultCode

      override val resultIntent: Intent?
        get() = shadowActivity.resultIntent

      // Every toast shown since the last drain, in order. `ShadowToast` reads the text of the
      // latest toast only, so each recorded toast is made the latest in turn.
      override fun drainToasts(): List<String> {
        val shown = shadowOf(activity.application).shownToasts
        val toasts = ArrayList(shown)
        val texts = ArrayList<String>()
        for (toast in toasts) {
          shown.clear()
          shown.add(toast)
          ShadowToast.getTextOfLatestToast()?.let { texts.add(it) }
        }
        shown.clear()
        return texts
      }

      override val context: Context
        get() = activity
    }
  }

  /** The Compose text style of the scenes: 16 sp red. */
  val redStyle = TextStyle(color = Color.Red, fontSize = TEXT_SP.sp)

  /** A 16 sp red text, the text style of the scenes. */
  fun text(context: Context, value: String): TextView =
    TextView(context).apply {
      text = value
      setTextSize(TypedValue.COMPLEX_UNIT_SP, TEXT_SP.toFloat())
      setTextColor(AndroidColor.RED)
      includeFontPadding = false
    }

  /** [dp] in pixels on the display of [context]. */
  fun px(context: Context, dp: Int): Int =
    (dp * context.resources.displayMetrics.density).roundToInt()

  private fun idleAtCurrentTime() {
    TestMainLooper.idleAtCurrentTime(rule.mainClock)
  }

  /**
   * A screen built by [build] in a fresh activity, as [run] passes to the runner's factory; for a
   * test that calls `TraceRunner.run` itself with arguments that [run] does not take.
   */
  fun scenario(build: (ComponentActivity) -> TraceScenario): TraceScenario {
    // In touch mode, as VerifierCapture opens its screens.
    InstrumentationRegistry.getInstrumentation().setInTouchMode(true)
    TouchModeWindowManager.ensureInstalled()
    val controller = Robolectric.buildActivity(ComponentActivity::class.java)
    controller.get().setTheme(R.style.Theme_Material3_Light_NoActionBar)
    controller.setup()
    controllers.add(controller)
    val inner = build(controller.get())
    return TraceScenario(
      root = inner.root,
      sideEffectSource = inner.sideEffectSource,
      stateProbe = inner.stateProbe,
      // Closes its own activity only: the runner may open another scenario (a gesture fallback)
      // before it closes this one.
      close = {
        inner.close()
        close(controller)
      },
      migratedRoots = inner.migratedRoots,
    )
  }

  private fun closeAll() {
    for (controller in ArrayList(controllers)) close(controller)
    for (dialog in dialogs) {
      if (dialog.isShowing) dialog.dismiss()
    }
    dialogs.clear()
  }

  /** Dismisses the tracked dialogs of [controller] and destroys its activity. */
  private fun close(controller: ActivityController<ComponentActivity>) {
    val activity = controller.get()
    val iter = dialogs.iterator()
    while (iter.hasNext()) {
      val dialog = iter.next()
      val owner = owningActivity(dialog)
      if (owner == null || owner === activity) {
        if (dialog.isShowing) dialog.dismiss()
        iter.remove()
      }
    }
    if (!controllers.remove(controller)) return
    activity.setContentView(View(activity))
    settleDetached(activity.window.decorView)
    controller.pause().stop().destroy()
    settleDetached(activity.window.decorView)
  }

  private fun owningActivity(dialog: Dialog): Activity? {
    dialog.ownerActivity?.let {
      return it
    }
    var current: Context? = dialog.context
    while (current != null) {
      if (current is Activity) return current
      current = if (current is ContextWrapper) current.baseContext else null
    }
    return null
  }

  /**
   * Runs the work that detaching content leaves, so that no Compose frame leaks to a later test.
   */
  private fun settleDetached(root: View) {
    val unused =
      ScreenSettle.settleBounded(
        root,
        idleAtCurrentTime = ::idleAtCurrentTime,
        advanceFrame = { clock.advance(TraceRunner.FRAME_MS) },
        framePending = framePending,
      )
  }

  companion object {
    private const val TEXT_SP = 16

    /** Robolectric's system property for its real draw traversals (Robolectric 4.17 and later). */
    const val REAL_DRAW_TRAVERSALS_PROPERTY = "robolectric.useRealDrawTraversals"

    /** The dimensions of checks with [verdict] on [report]'s settled screens. */
    fun settledDimensions(report: TraceDiffReport, verdict: Verdict): List<String> {
      val dimensions = ArrayList<String>()
      for (step in report.steps) {
        val settled = step.settledReport ?: continue
        for (finding in settled.findings) {
          for (check in finding.checks) {
            if (check.verdict == verdict) dimensions.add(check.dimension)
          }
        }
      }
      return dimensions
    }

    /** Dimensions of findings for content present on one side only. */
    val PRESENCE = listOf(Finding.MISSING, Finding.UNEXPECTED)
  }
}
