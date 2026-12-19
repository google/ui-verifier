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
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.aspect.Fact
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.capture.SideEffectCollector
import com.google.uiverification.capture.SideEffectSource
import com.google.uiverification.diff.EquivalenceMatcher
import com.google.uiverification.diff.Verdict
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/**
 * Checks that a started activity's fact tells whether it was started for a result: an app that
 * launches a screen for its result and one that only starts it differ in what Android does when
 * that screen finishes, so a migration that drops the result is reported.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StartForResultCaptureTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
  @get:Rule val folder = TemporaryFolder()

  @Test
  fun anActivityStartedForAResultIsRecordedSo() {
    val forResult = startedIntent(StartForResultSeam(forResult = true))
    val plain = startedIntent(StartForResultSeam(forResult = false))

    val expected = "Intent(component=$joinComponent)"
    assertThat(forResult)
      .isEqualTo(Fact(SideEffectCollector.INTENT, expected + SideEffectCollector.FOR_RESULT))
    assertThat(plain).isEqualTo(Fact(SideEffectCollector.INTENT, expected))
  }

  @Test
  fun aSourceThatChangesTheIntentsInPlaceKeepsTheAnswer() {
    val fact = startedIntent(StartForResultSeam(forResult = true, stampIntents = true))

    assertThat(fact.value)
      .isEqualTo(
        "Intent(component=$joinComponent, extras={stamp=int:0})" + SideEffectCollector.FOR_RESULT
      )
  }

  @Test
  fun aDelegatingSideEffectSourceClosesTheUnderlyingClipboardListener() {
    val seam = StartForResultSeam(forResult = true, stampIntents = true)
    val unused = VerifierCapture(rule).capture(seam, folder.newFolder("capture_${captured++}"))

    assertThat(seam.createdShadows).isNotEmpty()
    val clipboard = rule.activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("probe", "after-close"))
    for (shadow in seam.createdShadows) {
      assertThat(shadow.drainClipboard()).isEmpty()
    }
  }

  @Test
  fun aMigrationThatNoLongerWaitsForTheResultIsUnmatched() {
    val legacy = capture(StartForResultSeam(forResult = true))
    val same = capture(StartForResultSeam(forResult = true))
    val plain = capture(StartForResultSeam(forResult = false))

    assertThat(diff(legacy, same).verdict).isEqualTo(Verdict.MATCHED)
    val report = diff(legacy, plain)
    val summary = EquivalenceMatcher.summary(report)
    // Both apps are Views, so the migration gate fails; the diff decides here.
    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(summary).contains(SideEffectCollector.FOR_RESULT.trim())
  }

  private fun startedIntent(seam: StartForResultSeam): Fact {
    val captures = VerifierCapture(rule).capture(seam, folder.newFolder("capture_${captured++}"))
    val step = captures.getValue(DisplayProfile.PHONE_COMPACT).traces.single().steps.single()
    return step.sideEffects.single { it.kind == SideEffectCollector.INTENT }
  }

  private var captured = 0

  private fun capture(seam: StartForResultSeam): File {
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

  /** [JoinActivity] as `package/class`; the package differs between the Gradle and Bazel builds. */
  private val joinComponent: String
    get() = "${rule.activity.packageName}/${JoinActivity::class.java.name}"
}

/**
 * A screen with a `Join` button that starts [JoinActivity], for its result through an
 * `ActivityResultLauncher` when [StartForResultActivity.FOR_RESULT] is set, with `startActivity`
 * otherwise.
 */
class StartForResultActivity : ComponentActivity() {
  private val join = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {}

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val forResult = intent.getBooleanExtra(FOR_RESULT, false)
    val button =
      Button(this).apply {
        text = "Join"
        isAllCaps = false
        setOnClickListener {
          val target = Intent().setClassName(packageName, JoinActivity::class.java.name)
          if (forResult) join.launch(target) else startActivity(target)
        }
      }
    setContentView(
      LinearLayout(this).apply {
        setBackgroundColor(Color.WHITE)
        addView(button)
      }
    )
  }

  companion object {
    const val FOR_RESULT = "for_result"
  }
}

/** The screen that [StartForResultActivity] starts; never launched by Robolectric. */
class JoinActivity : Activity()

/**
 * Opens [StartForResultActivity] and taps `Join`. With [stampIntents], the side effects come from a
 * source that delegates to the default one and adds an extra to each started intent in place, as a
 * seam that clears a timestamp does.
 */
class StartForResultSeam(
  private val forResult: Boolean,
  private val stampIntents: Boolean = false,
) : VerifierSeam() {
  override fun seed() {}

  override fun launchIntent(context: Context): Intent =
    Intent(context, StartForResultActivity::class.java)
      .putExtra(StartForResultActivity.FOR_RESULT, forResult)

  override fun migrationTargets(activity: Activity): List<View> =
    listOf(activity.findViewById(android.R.id.content))

  override fun profiles(): List<DisplayProfile> = listOf(DisplayProfile.PHONE_COMPACT)

  override fun traces(): List<UiTrace> =
    listOf(UiTrace("join", listOf(UiAction.Click(UiTarget(text = "Join")))))

  val createdShadows = ArrayList<SideEffectSource>()

  override fun sideEffects(activity: Activity): SideEffectSource {
    val shadow = super.sideEffects(activity)
    createdShadows.add(shadow)
    if (!stampIntents) return shadow
    return object : SideEffectSource by shadow {
      override fun drainStartedIntents(): List<Intent> {
        val intents = shadow.drainStartedIntents()
        for (intent in intents) {
          intent.putExtra("stamp", 0)
        }
        return intents
      }
    }
  }
}
