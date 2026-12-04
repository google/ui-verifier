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
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.aspect.StepCapture
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import java.util.concurrent.Executor
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/**
 * Checks [VerifierSeam.awaitIdle]: the work of a screen's background executor, which completes only
 * when the hook drains it, is captured on the screen as it opens and after a step.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AwaitIdleCaptureTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
  @get:Rule val folder = TemporaryFolder()

  @Test
  fun backgroundWorkDrainedByTheHookIsCaptured() {
    val captures = VerifierCapture(rule).capture(LoadingSeam(drains = true), folder.root)

    val profile = captures.getValue(DisplayProfile.PHONE_COMPACT)
    assertThat(texts(profile.screen)).containsExactly("Loaded", "Reload").inOrder()
    val settled = settledScreen(profile.traces.single().steps.single())
    assertThat(texts(settled)).containsExactly("Reloaded", "Reload").inOrder()
  }

  @Test
  fun withoutTheHookTheWorkIsNotDone() {
    val captures = VerifierCapture(rule).capture(LoadingSeam(drains = false), folder.root)

    val profile = captures.getValue(DisplayProfile.PHONE_COMPACT)
    assertThat(texts(profile.screen)).containsExactly("Loading", "Reload").inOrder()
    val settled = settledScreen(profile.traces.single().steps.single())
    assertThat(texts(settled)).containsExactly("Loading", "Reload").inOrder()
  }

  private fun settledScreen(step: StepCapture): CaptureResult =
    checkNotNull(step.settled) { "The step has no settled screen" }

  private fun texts(capture: CaptureResult): List<String> =
    capture.aspectsOf<TextAspect>().map { it.text }
}

/**
 * An executor that runs nothing until it is drained, as a background thread pool seen from a test.
 */
object QueuedExecutor : Executor {
  private val queue = ArrayDeque<Runnable>()

  override fun execute(command: Runnable) {
    queue.addLast(command)
  }

  /** Runs every queued task, and those they queue. */
  fun drain() {
    while (true) {
      val next = queue.removeFirstOrNull() ?: return
      next.run()
    }
  }

  /** Drops every queued task without running it. */
  fun clear() = queue.clear()
}

/**
 * A screen that loads its text on [QueuedExecutor]: it shows `Loading` until the result is posted
 * back to the main thread, and `Reload` loads again.
 */
class LoadingActivity : ComponentActivity() {
  private val main = Handler(Looper.getMainLooper())

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val status = TextView(this).apply { text = "Loading" }
    val reload =
      Button(this).apply {
        text = "Reload"
        isAllCaps = false
      }
    reload.setOnClickListener {
      status.text = "Loading"
      load(status, "Reloaded")
    }
    setContentView(
      LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(Color.WHITE)
        addView(status)
        addView(reload)
      }
    )
    load(status, "Loaded")
  }

  private fun load(status: TextView, result: String) {
    QueuedExecutor.execute { main.post { status.text = result } }
  }
}

/** Opens [LoadingActivity]; drains [QueuedExecutor] in [awaitIdle] when [drains]. */
class LoadingSeam(private val drains: Boolean) : VerifierSeam() {
  override fun seed() = QueuedExecutor.clear()

  override fun launchIntent(context: Context): Intent = Intent(context, LoadingActivity::class.java)

  override fun awaitIdle() {
    if (drains) QueuedExecutor.drain()
  }

  override fun migrationTargets(activity: Activity): List<View> =
    listOf(activity.findViewById(android.R.id.content))

  override fun profiles(): List<DisplayProfile> = listOf(DisplayProfile.PHONE_COMPACT)

  override fun traces(): List<UiTrace> =
    listOf(UiTrace("reload", listOf(UiAction.Click(UiTarget(text = "Reload")))))
}
