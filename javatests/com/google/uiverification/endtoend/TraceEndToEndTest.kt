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
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.os.Looper
import android.os.SystemClock
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.Fact
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.capture.ActionExecutor
import com.google.uiverification.capture.ScreenSettle
import com.google.uiverification.capture.SideEffectCollector
import com.google.uiverification.capture.TraceClock
import com.google.uiverification.capture.TraceRunner
import com.google.uiverification.capture.TraceScenario
import com.google.uiverification.diff.ReportText
import com.google.uiverification.diff.TraceDiff
import com.google.uiverification.diff.Verdict
import java.time.Duration
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * End-to-end tests of the trace runner ([TraceRunner]) through [TraceDiff] and [ReportText]: the
 * fresh screen of the text probe, the clock of Compose gesture timers in activities that the test
 * builds, the bounded settle, app exceptions, and suites.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TraceEndToEndTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

  private val harness = TraceHarness(rule)

  @Before
  fun setUp() {
    harness.setUp()
  }

  @After
  fun tearDown() {
    harness.tearDown()
  }

  // Form: SetText, a click, intent and finish side effects, state probes.

  @Test
  fun form_equivalentViewAndCompose_matchesAllStepsAndFacts() {
    val report = harness.runAndDiff("form", FORM, { legacyForm(it) }, { composeForm(it) })

    val summary = ReportText.summary(report)
    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.MATCHED)
    assertWithMessage(summary).that(report.steps).hasSize(3)
    val submit = report.steps[2].checks.associateBy { it.dimension }
    assertThat(submit["saved_email"]?.legacy).isEqualTo("alice@example.com")
    assertThat(submit[SideEffectCollector.INTENT]?.verdict).isEqualTo(Verdict.MATCHED)
    assertThat(submit[SideEffectCollector.ACTIVITY_FINISHED]?.verdict).isEqualTo(Verdict.MATCHED)
  }

  @Test
  fun form_mutants_areUnmatchedOnTheirFacts() {
    val noSave =
      harness.runAndDiff("form", FORM, { legacyForm(it) }, { composeForm(it, save = false) })
    val wrongExtra =
      harness.runAndDiff("form", FORM, { legacyForm(it) }, { composeForm(it, extra = "user") })
    val noError =
      harness.runAndDiff("form", FORM, { legacyForm(it) }, { composeForm(it, validate = false) })

    assertWithMessage(ReportText.summary(noSave)).that(noSave.verdict).isEqualTo(Verdict.UNMATCHED)
    assertThat(noSave.steps[2].checks.single { it.dimension == "saved_email" }.verdict)
      .isEqualTo(Verdict.UNMATCHED)
    assertThat(
        wrongExtra.steps[2].checks.single { it.dimension == SideEffectCollector.INTENT }.verdict
      )
      .isEqualTo(Verdict.UNMATCHED)
    assertWithMessage(ReportText.summary(noError))
      .that(noError.steps[0].verdict)
      .isEqualTo(Verdict.UNMATCHED)
  }

  // Toasts: every toast a step shows is a fact.

  @Test
  fun toasts_everyToastOfAStepIsCompared() {
    val actions = listOf(UiAction.Click(UiTarget(text = "Save")))
    val both = listOf("Saved", "Synced")

    val equivalent =
      harness.runAndDiff("toasts", actions, { legacyToasts(it, both) }, { composeToasts(it, both) })
    val lastOnly =
      harness.runAndDiff(
        "toasts",
        actions,
        { legacyToasts(it, both) },
        { composeToasts(it, listOf("Synced")) },
      )

    assertWithMessage(ReportText.summary(equivalent))
      .that(equivalent.verdict)
      .isEqualTo(Verdict.MATCHED)
    val toasts =
      equivalent.steps[0].checks.filter { it.dimension.startsWith(SideEffectCollector.TOAST) }
    assertThat(toasts.map { it.legacy }).containsExactly("Saved", "Synced").inOrder()
    assertWithMessage(ReportText.summary(lastOnly))
      .that(
        lastOnly.steps[0]
          .checks
          .single { it.dimension == "${SideEffectCollector.TOAST}[0]" }
          .verdict
      )
      .isEqualTo(Verdict.UNMATCHED)
  }

  // The text probe runs on a screen of its own.

  @Test
  fun textProbe_runsOnAFreshScreen_notOnTheScreenThatTheTraceDrives() {
    var screens = 0
    val capture =
      harness.run("probe", listOf(UiAction.Click(UiTarget(text = "Submit")))) { activity ->
        screens++
        legacyForm(activity)
      }

    // One screen for the probe, one for the steps.
    assertThat(screens).isEqualTo(2)
    val probed = checkNotNull(capture.initial.probed) { "Initial capture has no probed screen" }
    assertThat(probed.fields).isNotEmpty()
    // The probe typed into the field of the first screen; the listener of the second never ran.
    assertThat(capture.initialStateProbes).contains(Fact("edits", "0"))
    assertThat(capture.steps.single().stateProbes).contains(Fact("edits", "0"))
  }

  // Compose gesture timers run on the rule's clock in an activity that the test builds.

  @Test
  fun longClick_composeTimerRunsOnTheRuleClock_inAnActivityThatTheTestBuilds() {
    val actions = listOf(UiAction.LongClick(UiTarget(text = "Hold me")))
    val report = harness.runAndDiff("hold", actions, { legacyHold(it) }, { composeHold(it) })
    val mutant =
      harness.runAndDiff("hold", actions, { legacyHold(it) }, { composeHold(it, onLong = false) })

    assertWithMessage(ReportText.summary(report)).that(report.verdict).isEqualTo(Verdict.MATCHED)
    assertThat(report.steps.single().checks.single { it.dimension == "long_presses" }.legacy)
      .isEqualTo("1")
    assertWithMessage(ReportText.summary(mutant)).that(mutant.verdict).isEqualTo(Verdict.UNMATCHED)

    // Control: the same hold with a clock that moves Robolectric's looper but not mainClock never
    // fires the Compose long press, which shows that mainClock is what fires it.
    val looperOnly =
      TraceClock(
        advance = { ms -> shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms)) },
        idleAtCurrentTime = { shadowOf(Looper.getMainLooper()).idleFor(Duration.ZERO) },
        drivesComposeTimers = true,
        deliverWindowFocus = harness.clock.deliverWindowFocus,
      )
    val stale = harness.run("hold", actions, looperOnly) { composeHold(it) }
    assertThat(stale.steps.single().stateProbes).containsExactly(Fact("long_presses", "0"))

    // Without a clock that drives Compose timers the step is unverified.
    val wallClock =
      TraceClock(
        harness.clock.advance,
        harness.clock.idleAtCurrentTime,
        drivesComposeTimers = false,
        harness.clock.deliverWindowFocus,
      )
    val unverified = harness.run("hold", actions, wallClock) { composeHold(it) }
    assertThat(unverified.steps.single().unverifiedReason)
      .isEqualTo(ActionExecutor.COMPOSE_TIMERS_ON_WALL_CLOCK)
  }

  // An endless animation leaves each step unverified in bounded time.

  @Test
  fun endlessAnimation_isUnverified_andTheRunEnds() {
    val actions =
      listOf(UiAction.Click(UiTarget(text = "Load")), UiAction.Click(UiTarget(text = "Load")))
    val start = SystemClock.uptimeMillis()

    val report = harness.runAndDiff("spin", actions, { legacySpinner(it) }, { composeSpinner(it) })

    val summary = ReportText.summary(report)
    assertWithMessage(summary).that(report.verdict).isEqualTo(Verdict.UNVERIFIED)
    // A step that did not settle is unverified and does not stop the run: both clicks run.
    assertThat(report.stop).isNull()
    assertThat(report.steps).hasSize(2)
    for (step in report.steps) {
      val execution = step.checks.first()
      assertThat(execution.dimension).isEqualTo(TraceDiff.STEP_EXECUTION)
      assertThat(execution.legacy).isEqualTo(TraceRunner.STEP_DID_NOT_SETTLE)
      assertThat(execution.migrated).isEqualTo(TraceRunner.STEP_DID_NOT_SETTLE)
    }
    // Robolectric's virtual clock advances at most MAX_SETTLES settles across both runs, each
    // bounded by SETTLE_PASSES passes of IDLES_PER_PASS idles of MAX_IDLE_FRAMES frames.
    assertThat(SystemClock.uptimeMillis() - start)
      .isLessThan(
        MAX_SETTLES *
          TraceRunner.SETTLE_PASSES *
          IDLES_PER_PASS *
          ScreenSettle.MAX_IDLE_FRAMES *
          TraceRunner.FRAME_MS
      )
  }

  // App exceptions.

  @Test
  fun appException_legacyIsATraceError_migratedOnlyIsUnmatched() {
    val actions = listOf(UiAction.Click(UiTarget(text = "Submit")), UiAction.PressBack)
    val legacyThrows =
      harness.runAndDiff("throws", actions, { legacyForm(it, throws = true) }, { composeForm(it) })
    val migratedThrows =
      harness.runAndDiff("throws", actions, { legacyForm(it) }, { composeForm(it, throws = true) })

    val stop = checkNotNull(legacyThrows.stop) { "Expected legacyThrows to stop" }
    assertThat(stop.traceError).isTrue()
    assertThat(legacyThrows.warnings.single()).contains("IllegalStateException: no account")
    assertThat(legacyThrows.steps).isEmpty()
    assertThat(migratedThrows.verdict).isEqualTo(Verdict.UNMATCHED)
    val check = migratedThrows.steps.single().checks.single()
    assertThat(check.dimension).isEqualTo(TraceDiff.APP_EXCEPTION)
    assertThat(check.migrated).isEqualTo("java.lang.IllegalStateException: no account")
    assertThat(ReportText.summary(migratedThrows).lines()[1]).startsWith("UNMATCHED at step 0")
  }

  // Suites.

  @Test
  fun suite_prunesPrefixes_listsThem_andReportsUnpairedTraces() {
    val traces =
      listOf(
        "type_only" to listOf(FORM[1]),
        "type_and_submit" to listOf(FORM[1], FORM[2]),
        "submit_empty" to listOf(FORM[0]),
      )
    val legacy = harness.runSuite(traces) { legacyForm(it) }
    val migrated = harness.runSuite(traces.drop(2)) { composeForm(it) }

    assertThat(legacy.pruned).containsExactly("type_only")
    assertThat(legacy.traces.map { it.name }).containsExactly("type_and_submit", "submit_empty")
    val suite = TraceDiff.diff(legacy.traces, migrated.traces, pruned = legacy.pruned)
    val summary = ReportText.summary(suite)
    assertWithMessage(summary).that(suite.reports.single().verdict).isEqualTo(Verdict.MATCHED)
    assertThat(suite.unpaired.single().legacy).isEqualTo("type_and_submit")
    assertThat(suite.verdict).isEqualTo(Verdict.UNVERIFIED)
    assertThat(summary).contains("pruned (a prefix of another trace, not run): type_only")
  }

  // Screens.

  private fun legacyForm(activity: ComponentActivity, throws: Boolean = false): TraceScenario {
    var savedEmail = ""
    var edits = 0
    val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    val field = editField(activity, "Email")
    val error =
      harness.text(activity, "Email is required").apply {
        visibility = View.GONE
        layoutParams =
          LinearLayout.LayoutParams(harness.px(activity, 200), harness.px(activity, 32))
        gravity = Gravity.CENTER_VERTICAL
      }
    field.addTextChangedListener(
      object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

        override fun afterTextChanged(s: Editable?) {
          edits++
          if (!s.isNullOrEmpty()) error.visibility = View.GONE
        }
      }
    )
    val submit =
      harness.text(activity, "Submit").apply {
        layoutParams =
          LinearLayout.LayoutParams(harness.px(activity, 120), harness.px(activity, 48))
        gravity = Gravity.CENTER_VERTICAL
        setOnClickListener {
          check(!throws) { "no account" }
          val email = field.text?.toString().orEmpty()
          if (email.isEmpty()) {
            error.visibility = View.VISIBLE
          } else {
            savedEmail = email
            activity.startActivity(Intent("com.example.CONFIRM").putExtra("email", email))
            activity.setResult(Activity.RESULT_OK, Intent().putExtra("submitted", email))
            activity.finish()
          }
        }
      }
    root.addView(field)
    root.addView(error)
    root.addView(submit)
    return TraceScenario(
      root = harness.mountView(activity, root),
      sideEffectSource = harness.sideEffects(activity),
      stateProbe = { listOf(Fact("saved_email", savedEmail), Fact("edits", edits.toString())) },
    )
  }

  private fun composeForm(
    activity: ComponentActivity,
    save: Boolean = true,
    extra: String = "email",
    validate: Boolean = true,
    throws: Boolean = false,
  ): TraceScenario {
    var savedEmail = ""
    var edits = 0
    val root =
      harness.mountCompose(activity) {
        var email by remember { mutableStateOf("") }
        var showError by remember { mutableStateOf(false) }
        Column {
          // The value and callback overload, which most apps call.
          @Suppress("DEPRECATION")
          BasicTextField(
            value = email,
            onValueChange = {
              edits++
              email = it
              if (it.isNotEmpty()) showError = false
            },
            modifier = Modifier.size(FIELD_WIDTH_DP.dp, FIELD_HEIGHT_DP.dp),
            textStyle = RED,
            singleLine = true,
            cursorBrush = NO_CURSOR,
            decorationBox = { inner ->
              Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                if (email.isEmpty()) BasicText("Email", style = RED)
                inner()
              }
            },
          )
          if (showError) {
            Box(Modifier.size(200.dp, 32.dp), contentAlignment = Alignment.CenterStart) {
              BasicText("Email is required", style = RED)
            }
          }
          Box(
            Modifier.size(120.dp, 48.dp).clickable {
              check(!throws) { "no account" }
              if (email.isEmpty()) {
                if (validate) showError = true
              } else {
                if (save) savedEmail = email
                activity.startActivity(Intent("com.example.CONFIRM").putExtra(extra, email))
                activity.setResult(Activity.RESULT_OK, Intent().putExtra("submitted", email))
                activity.finish()
              }
            },
            contentAlignment = Alignment.CenterStart,
          ) {
            BasicText("Submit", style = RED)
          }
        }
      }
    return TraceScenario(
      root = root,
      sideEffectSource = harness.sideEffects(activity),
      stateProbe = { listOf(Fact("saved_email", savedEmail), Fact("edits", edits.toString())) },
    )
  }

  private fun legacyToasts(activity: ComponentActivity, toasts: List<String>): TraceScenario {
    val save =
      harness.text(activity, "Save").apply {
        layoutParams =
          LinearLayout.LayoutParams(harness.px(activity, 120), harness.px(activity, 48))
        gravity = Gravity.CENTER_VERTICAL
        setOnClickListener {
          for (toast in toasts) Toast.makeText(activity, toast, Toast.LENGTH_SHORT).show()
        }
      }
    val root = LinearLayout(activity).apply { addView(save) }
    return TraceScenario(
      root = harness.mountView(activity, root),
      sideEffectSource = harness.sideEffects(activity),
    )
  }

  private fun composeToasts(activity: ComponentActivity, toasts: List<String>): TraceScenario {
    val root =
      harness.mountCompose(activity) {
        Box(
          Modifier.size(120.dp, 48.dp).clickable {
            for (toast in toasts) Toast.makeText(activity, toast, Toast.LENGTH_SHORT).show()
          },
          contentAlignment = Alignment.CenterStart,
        ) {
          BasicText("Save", style = RED)
        }
      }
    return TraceScenario(root = root, sideEffectSource = harness.sideEffects(activity))
  }

  private fun legacyHold(activity: ComponentActivity): TraceScenario {
    var longPresses = 0
    val view =
      harness.text(activity, "Hold me").apply {
        layoutParams =
          LinearLayout.LayoutParams(harness.px(activity, 200), harness.px(activity, 48))
        gravity = Gravity.CENTER_VERTICAL
        setOnClickListener {}
        setOnLongClickListener {
          longPresses++
          true
        }
      }
    val root = LinearLayout(activity).apply { addView(view) }
    return TraceScenario(
      root = harness.mountView(activity, root),
      stateProbe = { listOf(Fact("long_presses", longPresses.toString())) },
    )
  }

  @OptIn(ExperimentalFoundationApi::class)
  private fun composeHold(activity: ComponentActivity, onLong: Boolean = true): TraceScenario {
    var longPresses = 0
    val root =
      harness.mountCompose(activity) {
        Box(
          Modifier.size(200.dp, 48.dp)
            .combinedClickable(
              onClick = {},
              onLongClick = if (onLong) ({ longPresses++ }) else null,
            ),
          contentAlignment = Alignment.CenterStart,
        ) {
          BasicText("Hold me", style = RED)
        }
      }
    return TraceScenario(
      root = root,
      stateProbe = { listOf(Fact("long_presses", longPresses.toString())) },
    )
  }

  /** A button that starts a spinner that asks for a new frame every time it is drawn. */
  private fun legacySpinner(activity: ComponentActivity): TraceScenario {
    val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    val spinner =
      object : View(activity) {
        override fun onDraw(canvas: Canvas) {
          super.onDraw(canvas)
          rotation = (rotation + 6f) % 360f
          postInvalidateOnAnimation()
        }
      }
    spinner.visibility = View.GONE
    spinner.setBackgroundColor(AndroidColor.RED)
    val load =
      harness.text(activity, "Load").apply {
        layoutParams =
          LinearLayout.LayoutParams(harness.px(activity, 120), harness.px(activity, 48))
        gravity = Gravity.CENTER_VERTICAL
        setOnClickListener { spinner.visibility = View.VISIBLE }
      }
    root.addView(load)
    root.addView(
      spinner,
      LinearLayout.LayoutParams(harness.px(activity, 24), harness.px(activity, 24)),
    )
    return TraceScenario(root = harness.mountView(activity, root))
  }

  private fun composeSpinner(activity: ComponentActivity): TraceScenario {
    val root =
      harness.mountCompose(activity) {
        var loading by remember { mutableStateOf(false) }
        Column {
          Box(
            Modifier.size(120.dp, 48.dp).clickable { loading = true },
            contentAlignment = Alignment.CenterStart,
          ) {
            BasicText("Load", style = RED)
          }
          if (loading) {
            var frame by remember { mutableLongStateOf(0L) }
            LaunchedEffect(Unit) { while (true) withFrameNanos { frame = it } }
            Box(Modifier.offset { IntOffset((frame / 16_000_000L % 4).toInt(), 0) }.size(24.dp)) {
              BasicText("·", style = RED)
            }
          }
        }
      }
    return TraceScenario(root = root)
  }

  private fun editField(context: Context, hint: String): EditText =
    EditText(context).apply {
      layoutParams =
        LinearLayout.LayoutParams(
          harness.px(context, FIELD_WIDTH_DP),
          harness.px(context, FIELD_HEIGHT_DP),
        )
      gravity = Gravity.TOP or Gravity.START
      background = null
      setPadding(
        harness.px(context, 16),
        harness.px(context, 12),
        harness.px(context, 16),
        harness.px(context, 12),
      )
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
      setTextColor(AndroidColor.RED)
      setHintTextColor(AndroidColor.RED)
      this.hint = hint
      includeFontPadding = false
      isCursorVisible = false
      setSingleLine(true)
    }

  private companion object {
    val FORM =
      listOf(
        UiAction.Click(UiTarget(text = "Submit")),
        UiAction.SetText(UiTarget(hint = "Email"), "alice@example.com"),
        UiAction.Click(UiTarget(text = "Submit")),
      )
    const val FIELD_WIDTH_DP = 200
    const val FIELD_HEIGHT_DP = 48
    /** Upper bound on total settle calls across the legacy and migrated trace runs. */
    const val MAX_SETTLES = 60L
    /** Maximum frame-advancing idles per pass in [ScreenSettle.settleBounded]. */
    const val IDLES_PER_PASS = 2L
    val RED = TextStyle(color = Color.Red, fontSize = 16.sp)
    val NO_CURSOR = SolidColor(Color.Transparent)
  }
}
