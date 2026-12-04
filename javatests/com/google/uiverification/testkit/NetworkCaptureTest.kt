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
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.aspect.Fact
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.diff.EquivalenceMatcher
import com.google.uiverification.diff.TraceDiff
import com.google.uiverification.diff.Verdict
import java.io.File
import java.io.IOException
import java.net.URL
import java.util.Collections
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/**
 * Checks the network side effects of a capture: the destinations that a screen connects to from a
 * background thread are recorded for the step, the connections fail as without a network, and a
 * migrated screen that connects elsewhere is reported without deciding the verdict.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NetworkCaptureTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
  @get:Rule val folder = TemporaryFolder()

  @After
  fun drainWorkers() {
    while (true) {
      val worker =
        synchronized(NetworkActivity.workers) { NetworkActivity.workers.removeFirstOrNull() }
          ?: return
      worker.join()
    }
  }

  @Test
  fun destinationsAreRecordedForTheStepThatConnected() {
    val captures = VerifierCapture(rule).capture(NetworkSeam(NetworkActivity.API_HOST), folder.root)

    val trace = captures.getValue(DisplayProfile.PHONE_COMPACT).traces.single()
    assertThat(trace.initialSideEffects)
      .containsExactly(Fact(Fact.CONNECTION, "${NetworkActivity.CONFIG_HOST}:443"))
    val step = trace.steps.single()
    assertThat(step.sideEffects)
      .containsExactly(Fact(Fact.CONNECTION, "${NetworkActivity.API_HOST}:443"))
    val settled = checkNotNull(step.settled) { "The step has no settled screen" }
    assertThat(settled.aspectsOf<TextAspect>().map { it.text }).contains(NetworkActivity.OFFLINE)
  }

  @Test
  fun anotherDestinationIsReportedAndDecidesNothing() {
    val legacy = capture(NetworkSeam(NetworkActivity.API_HOST))
    val same = capture(NetworkSeam(NetworkActivity.API_HOST))
    val other = capture(NetworkSeam(NetworkActivity.SYNC_HOST))

    val matching = diff(legacy, same)
    val step = matching.traces.values.single().reports.single().steps.single()
    assertThat(step.reportOnlyChecks.single().verdict).isEqualTo(Verdict.MATCHED)
    assertThat(EquivalenceMatcher.summary(matching)).doesNotContain("report-only: UNMATCHED")

    val report = diff(legacy, other)
    val summary = EquivalenceMatcher.summary(report)
    // Both apps are Views, so the migration gate fails; the diff decides here.
    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.MATCHED)
    assertThat(summary)
      .contains(
        "report-only: UNMATCHED step: ${TraceDiff.CONNECTIONS} " +
          "${NetworkActivity.API_HOST}:443 -> ${NetworkActivity.SYNC_HOST}:443"
      )
  }

  private var captured = 0

  private fun capture(seam: NetworkSeam): File {
    val dir = folder.newFolder("capture_${captured++}")
    val unused = VerifierCapture(rule).capture(seam, dir)
    return dir
  }

  private fun diff(legacy: File, migrated: File) =
    object : VerifierDiffTest() {
        override fun legacyDirectory(): File = legacy

        override fun migratedDirectory(): File = migrated
      }
      .compare()
}

/**
 * A screen that loads its configuration from [CONFIG_HOST] as it opens, and syncs with the host
 * named by the [HOST] extra when [SYNC] is tapped, each on a thread of its own; it shows [OFFLINE]
 * when the sync failed.
 */
class NetworkActivity : ComponentActivity() {
  private val main = Handler(Looper.getMainLooper())

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val status = TextView(this).apply { text = "Idle" }
    val host = checkNotNull(intent.getStringExtra(HOST))
    val sync =
      Button(this).apply {
        text = SYNC
        isAllCaps = false
        setOnClickListener { connect("https://$host/sync") { main.post { status.text = OFFLINE } } }
      }
    setContentView(
      LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(Color.WHITE)
        addView(status)
        addView(sync)
      }
    )
    connect("https://$CONFIG_HOST/config") {}
  }

  private fun connect(url: String, onFailure: () -> Unit) {
    val thread = Thread {
      try {
        URL(url).openConnection().connect()
      } catch (e: IOException) {
        onFailure()
      }
    }
    workers.add(thread)
    thread.start()
  }

  companion object {
    /** Intent extra key naming the sync destination host. */
    const val HOST = "host"

    /** Default API host used in sync tests. */
    const val API_HOST = "api.example.invalid"

    /** Alternate sync host used to check report-only connection diffs. */
    const val SYNC_HOST = "sync.example.invalid"

    /** Configuration host contacted when the screen opens. */
    const val CONFIG_HOST = "config.example.invalid"

    /** Label of the sync button. */
    const val SYNC = "Sync"

    /** Status text shown when a sync connection fails. */
    const val OFFLINE = "Offline"

    /** The threads that the screens started, which the seam waits for. */
    val workers: MutableList<Thread> = Collections.synchronizedList(ArrayList())
  }
}

/** Opens [NetworkActivity] syncing with [host]; [awaitIdle] waits for its threads. */
class NetworkSeam(private val host: String) : VerifierSeam() {
  override fun seed() {}

  override fun launchIntent(context: Context): Intent =
    Intent(context, NetworkActivity::class.java).putExtra(NetworkActivity.HOST, host)

  override fun awaitIdle() {
    while (true) {
      val worker =
        synchronized(NetworkActivity.workers) { NetworkActivity.workers.removeFirstOrNull() }
          ?: return
      worker.join()
    }
  }

  override fun migrationTargets(activity: Activity): List<View> =
    listOf(activity.findViewById(android.R.id.content))

  override fun profiles(): List<DisplayProfile> = listOf(DisplayProfile.PHONE_COMPACT)

  override fun traces(): List<UiTrace> =
    listOf(UiTrace("sync", listOf(UiAction.Click(UiTarget(text = NetworkActivity.SYNC)))))
}
