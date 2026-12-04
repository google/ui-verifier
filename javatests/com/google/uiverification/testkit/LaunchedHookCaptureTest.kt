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
import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.animation.AlphaAnimation
import android.view.inspector.WindowInspector
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.window.Popup
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import java.lang.ref.WeakReference
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog

/**
 * Checks [VerifierSeam.onLaunched]: a seam that opens an empty shell activity and shows the screen,
 * a dialog, from the hook gets the dialog captured, on every launch.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LaunchedHookCaptureTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
  @get:Rule val folder = TemporaryFolder()

  @Test
  fun dialogShownFromTheHookIsCaptured() {
    val seam = ShellDialogSeam()

    val captures = VerifierCapture(rule).capture(seam, folder.root)

    val profile = captures.getValue(DisplayProfile.PHONE_COMPACT)
    assertThat(texts(profile.screen)).containsExactly("Dialog text", "Close")
    val trace = profile.traces.single()
    val settled = checkNotNull(trace.steps.single().settled) { "The step has no settled screen" }
    assertThat(texts(settled)).isEmpty()
    // Two scenarios for the screen capture (its text probe and the screen itself) and two for the
    // single trace (its text probe and its steps) each showed the dialog from onLaunched.
    assertThat(seam.launched).isEqualTo(SCENARIOS_PER_CAPTURE)
    assertThat(seam.launched).isEqualTo(seam.seeded)
  }

  @Test
  fun closedScenarioReleasesActivityWithOpenDialogAndPopupWindow() {
    val activities = mutableListOf<WeakReference<Activity>>()
    val seam =
      object : ShellDialogSeam() {
        override fun onLaunched(activity: Activity) {
          super.onLaunched(activity)
          activities.add(WeakReference(activity))
          val anchor = activity.findViewById<View>(android.R.id.content)
          PopupWindow(TextView(activity).apply { text = "Popup" }, 100, 40)
            .showAtLocation(anchor, Gravity.TOP or Gravity.START, 0, 0)
        }

        override fun traces(): List<UiTrace> = emptyList()
      }

    val unused = VerifierCapture(rule).capture(seam, folder.root)
    // Prompt GC so unreferenced WeakReferences to closed activities are cleared before asserting.
    for (attempt in 0 until 5) {
      if (activities.all { it.get() == null }) break
      System.gc()
      Thread.sleep(10)
    }

    assertThat(activities).isNotEmpty()
    for (ref in activities) {
      assertThat(ref.get()).isNull()
    }
    assertThat(WindowInspector.getGlobalWindowViews())
      .containsExactly(rule.activity.window.decorView)
  }

  /**
   * A Compose popup open when a scenario closes removes its own window when the activity is
   * destroyed; the cleanup must not remove it first, which made that removal throw.
   */
  @Test
  fun composePopupOpenAtCloseClosesWithoutError() {
    val activities = mutableListOf<WeakReference<Activity>>()
    val seam =
      object : ShellDialogSeam() {
        override fun onLaunched(activity: Activity) {
          activities.add(WeakReference(activity))
          val content = activity.findViewById<FrameLayout>(android.R.id.content)
          val popup = ComposeView(activity)
          popup.setContent { Popup { BasicText("Popup") } }
          content.addView(popup)
        }

        override fun traces(): List<UiTrace> = emptyList()
      }

    val unused = VerifierCapture(rule).capture(seam, folder.root)

    // Compose keeps a reference to the last closed activity even without a popup, so only the
    // windows are checked here; the leak across scenarios is checked by the test above.
    assertThat(activities).isNotEmpty()
    assertThat(WindowInspector.getGlobalWindowViews())
      .containsExactly(rule.activity.window.decorView)
  }

  /**
   * Closing a scenario runs no app callback that the app itself does not run: a dialog left open is
   * removed without calling its dismiss listener, which a Compose dialog would not call either.
   */
  @Test
  fun closingScenarioDoesNotCallDismissListenerOfOpenDialog() {
    var dismissed = 0
    val seam =
      object : ShellDialogSeam() {
        override fun onLaunched(activity: Activity) {
          AlertDialog.Builder(activity)
            .setMessage("Message")
            .setOnDismissListener { dismissed++ }
            .show()
        }

        override fun traces(): List<UiTrace> = emptyList()
      }

    val unused = VerifierCapture(rule).capture(seam, folder.root)

    assertThat(dismissed).isEqualTo(0)
    assertThat(WindowInspector.getGlobalWindowViews())
      .containsExactly(rule.activity.window.decorView)
  }

  @Test
  fun eachScenarioStartsWithoutTheLogsOfTheScenariosBefore() {
    var launches = 0
    val seam =
      object : ShellDialogSeam() {
        override fun onLaunched(activity: Activity) {
          launches++
          Log.i(LOG_TAG, "launch $launches")
        }
      }

    val unused = VerifierCapture(rule).capture(seam, folder.root)

    assertThat(launches).isEqualTo(SCENARIOS_PER_CAPTURE)
    assertThat(ShadowLog.getLogsForTag(LOG_TAG).map { it.msg }).containsExactly("launch $launches")
  }

  /**
   * By default Robolectric runs a View animation that the app starts without calling the View's
   * `onAnimationStart` and `onAnimationEnd` (docs/limitation.md, "Callbacks at the end of a View
   * animation").
   */
  @Test
  fun viewAnimation_byDefault_callsNoAnimationCallbackOfTheView() {
    val views = mutableListOf<AnimatedView>()

    val unused = VerifierCapture(rule).capture(AnimatingSeam(views), folder.root)

    assertThat(views).isNotEmpty()
    for (view in views) {
      assertThat(view.starts).isEqualTo(0)
      assertThat(view.ends).isEqualTo(0)
    }
  }

  /**
   * With `-Dui_verification.real_view_animations=true` a View animation that the app starts runs as
   * on a device: the View's `onAnimationStart` and `onAnimationEnd` are called, in every scenario
   * (docs/test_kit.md, "View animations"). On a Robolectric that does not run Android's own draw
   * (before 4.17) the capture fails and says why, and the test is skipped.
   */
  @Test
  fun viewAnimation_withRealViewAnimations_callsOnAnimationEndOfTheView() {
    val views = mutableListOf<AnimatedView>()
    val property = VerifierCapture.REAL_VIEW_ANIMATIONS_PROPERTY
    System.setProperty(property, "true")
    val result =
      try {
        runCatching { VerifierCapture(rule).capture(AnimatingSeam(views), folder.root) }
      } finally {
        System.clearProperty(property)
      }

    val failure = result.exceptionOrNull()
    if (failure != null) {
      assertThat(failure).isInstanceOf(IllegalStateException::class.java)
      assertThat(failure).hasMessageThat().contains("Robolectric 4.17")
      assumeTrue("Robolectric does not run Android's own draw (needs 4.17)", false)
    }
    assertThat(views).isNotEmpty()
    for (view in views) {
      assertThat(view.starts).isEqualTo(1)
      assertThat(view.ends).isEqualTo(1)
    }
  }

  /** Starts a 300 ms alpha animation on a new [AnimatedView] in every scenario. */
  private class AnimatingSeam(private val views: MutableList<AnimatedView>) : ShellDialogSeam() {
    override fun onLaunched(activity: Activity) {
      val view = AnimatedView(activity)
      views.add(view)
      activity.findViewById<FrameLayout>(android.R.id.content).addView(view, 100, 100)
      view.startAnimation(AlphaAnimation(0f, 1f).apply { duration = 300 })
    }

    override fun traces(): List<UiTrace> = emptyList()
  }

  /** A View that counts the calls of its animation callbacks. */
  private class AnimatedView(context: Context) : View(context) {
    var starts = 0
    var ends = 0

    override fun onAnimationStart() {
      super.onAnimationStart()
      starts++
    }

    override fun onAnimationEnd() {
      super.onAnimationEnd()
      ends++
    }
  }

  private fun texts(capture: CaptureResult): List<String> =
    capture.aspectsOf<TextAspect>().map { it.text }
}

/** An empty activity, which shows nothing by itself. */
class ShellActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    setContentView(FrameLayout(this).apply { setBackgroundColor(Color.WHITE) })
  }
}

/** A dialog with a text and a `Close` button that dismisses it. */
private fun showDialog(activity: Activity) {
  val dialog = Dialog(activity)
  val content =
    LinearLayout(activity).apply {
      orientation = LinearLayout.VERTICAL
      addView(TextView(activity).apply { text = "Dialog text" })
      addView(
        Button(activity).apply {
          text = "Close"
          isAllCaps = false
        }
      )
    }
  content.getChildAt(1).setOnClickListener { dialog.dismiss() }
  dialog.setContentView(content)
  dialog.show()
}

/** Opens [ShellActivity] and shows a dialog from [onLaunched]. */
open class ShellDialogSeam : VerifierSeam() {
  /** Number of times [seed] ran across scenarios. */
  var seeded = 0
    private set

  /** Number of times [onLaunched] ran across scenarios. */
  var launched = 0
    private set

  override fun seed() {
    seeded++
  }

  override fun launchIntent(context: Context): Intent = Intent(context, ShellActivity::class.java)

  override fun onLaunched(activity: Activity) {
    launched++
    showDialog(activity)
  }

  override fun migrationTargets(activity: Activity): List<View> =
    listOf(activity.findViewById(android.R.id.content))

  override fun profiles(): List<DisplayProfile> = listOf(DisplayProfile.PHONE_COMPACT)

  override fun traces(): List<UiTrace> =
    listOf(UiTrace("close", listOf(UiAction.Click(UiTarget(text = "Close")))))
}

private const val LOG_TAG = "LaunchedHookCaptureTest"
private const val SCENARIOS_PER_CAPTURE = 4
