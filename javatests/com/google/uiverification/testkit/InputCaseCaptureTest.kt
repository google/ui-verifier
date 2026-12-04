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
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.CaptureFiles
import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TraceCapture
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.diff.EquivalenceMatcher
import com.google.uiverification.diff.Verdict
import java.io.File
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/**
 * Seam-declared input cases on a login form whose outcome depends on a fake server: the capture
 * generates a trace per case and commit, each case with its own server answer, and a migrated form
 * that maps a server answer wrong differs on that case.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InputCaseCaptureTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
  @get:Rule val folder = TemporaryFolder()

  @After
  fun clearProperties() {
    System.clearProperty(VerifierCapture.AUTOTRACES_PROPERTY)
    System.clearProperty(VerifierCapture.BASELINE_DIRECTORY_PROPERTY)
    System.clearProperty(ExplorationBudget.MAX_PROBES_PROPERTY)
  }

  @Test
  fun eachCaseGetsATracePerCommitWithItsOwnServerAnswer() {
    val capture = VerifierCapture(rule)
    val profile = DisplayProfile.PHONE_COMPACT
    val legacy = File(folder.root, "legacy")
    val migrated = File(folder.root, "migrated")

    System.setProperty(VerifierCapture.AUTOTRACES_PROPERTY, VerifierCapture.EXPLORE)
    // The client-side exploration of this test is kept small; the cases do not depend on it.
    System.setProperty(ExplorationBudget.MAX_PROBES_PROPERTY, "40")
    val unusedLegacy = capture.capture(LoginSeam(LoginFixtureActivity.LEGACY), legacy)

    val traces = CaptureFiles.read(legacy).getValue(profile).traces
    val byName = traces.associateBy { it.name }
    // The form's commit actions: the button, and the IME action of the focused password field.
    for (case in listOf("success", "wrong-id", "wrong-password", "empty-id")) {
      assertThat(byName.keys.filter { it.startsWith("auto_case_${case}_") }).isNotEmpty()
    }
    fun shown(name: String): List<String> {
      val trace = traces.first { it.name.startsWith("auto_case_${name}_") && clicksLogIn(it) }
      val settled = checkNotNull(trace.steps.last().settled) { "Last step has no settled screen" }
      return settled.state.aspects.filterIsInstance<TextAspect>().map { it.text }
    }
    assertThat(shown("success")).contains("Welcome alice")
    assertThat(shown("wrong-id")).contains("No such user")
    assertThat(shown("wrong-password")).contains("Wrong password")
    // Client-side validation, decided without the server.
    assertThat(shown("empty-id")).contains("Enter a username")
    val coverage = File(File(legacy, profile.name), "coverage.txt").readText()
    assertThat(coverage).contains("Input cases (case x commit")
    assertThat(coverage).contains("wrong-id: click 'Log in'")

    // A migrated form that shows "Wrong password" for an unknown user differs on that case only.
    System.clearProperty(VerifierCapture.AUTOTRACES_PROPERTY)
    System.setProperty(VerifierCapture.BASELINE_DIRECTORY_PROPERTY, legacy.path)
    val unusedMigrated =
      capture.capture(LoginSeam(LoginFixtureActivity.WRONG_UNKNOWN_USER), migrated)
    val report = EquivalenceMatcher.match(legacy, migrated)
    assertThat(report.verdict).isEqualTo(Verdict.UNMATCHED)
    val unmatched =
      report.traces.getValue(profile).reports.filter { it.developerVerdict == Verdict.UNMATCHED }
    assertThat(unmatched.map { it.name.substringBeforeLast('_') }.toSet())
      .containsExactly("auto_case_wrong-id")
  }

  @Test
  fun duplicateInputCaseNamesFailFast() {
    val capture = VerifierCapture(rule)
    val dir = File(folder.root, "dup")
    val user = UiTarget(hint = "Username")
    val dupSeam =
      customLoginSeam(
        cases =
          listOf(InputCase("dup", mapOf(user to "alice")), InputCase("dup", mapOf(user to "bob")))
      )

    System.setProperty(VerifierCapture.AUTOTRACES_PROPERTY, VerifierCapture.EXPLORE)
    val captureError =
      assertThrows(IllegalArgumentException::class.java) { capture.capture(dupSeam, dir) }
    assertThat(captureError).hasMessageThat().contains("Two input cases are named dup")

    val exploreError =
      assertThrows(IllegalArgumentException::class.java) { capture.explore(dupSeam) }
    assertThat(exploreError).hasMessageThat().contains("Two input cases are named dup")
  }

  @Test
  fun missingInputCaseOnReplayFailsFast() {
    val capture = VerifierCapture(rule)
    val legacy = File(folder.root, "legacy_missing")
    val migrated = File(folder.root, "migrated_missing")
    val user = UiTarget(hint = "Username")
    val pass = UiTarget(hint = "Password")
    val withCase =
      customLoginSeam(cases = listOf(InputCase("vip", mapOf(user to "alice", pass to "secret"))))
    val withoutCase = customLoginSeam(cases = emptyList())

    System.setProperty(VerifierCapture.AUTOTRACES_PROPERTY, VerifierCapture.EXPLORE)
    System.setProperty(ExplorationBudget.MAX_PROBES_PROPERTY, "4")
    val unusedLegacy = capture.capture(withCase, legacy)

    System.clearProperty(VerifierCapture.AUTOTRACES_PROPERTY)
    System.setProperty(VerifierCapture.BASELINE_DIRECTORY_PROPERTY, legacy.path)
    val error =
      assertThrows(IllegalArgumentException::class.java) { capture.capture(withoutCase, migrated) }
    assertThat(error).hasMessageThat().contains("requires input case 'vip'")
  }

  @Test
  fun distinctSeedsWithSameActionsAndUnseededPrefixAreNeverPruned() {
    val capture = VerifierCapture(rule)
    val profile = DisplayProfile.PHONE_COMPACT
    val legacy = File(folder.root, "legacy_seeds")
    val migrated = File(folder.root, "migrated_seeds")
    val user = UiTarget(hint = "Username")
    val pass = UiTarget(hint = "Password")
    val credentials = mapOf(user to "alice", pass to "secret")

    fun seamFor(variant: String): VerifierSeam =
      customLoginSeam(
        variant = variant,
        traces = listOf(UiTrace("fill_user", listOf(UiAction.SetText(user, "alice")))),
        cases =
          listOf(
            InputCase("known", credentials) { FakeServer.passwords["alice"] = "secret" },
            InputCase("unknown", credentials) { FakeServer.passwords.clear() },
          ),
      )

    System.setProperty(VerifierCapture.AUTOTRACES_PROPERTY, VerifierCapture.EXPLORE)
    System.setProperty(ExplorationBudget.MAX_PROBES_PROPERTY, "4")
    val unusedLegacy = capture.capture(seamFor(LoginFixtureActivity.LEGACY), legacy)

    val captured = CaptureFiles.read(legacy).getValue(profile)
    assertThat(captured.pruned).doesNotContain("fill_user")
    assertThat(captured.traces.map { it.name }).contains("fill_user")

    val knownClick =
      captured.traces.first { it.name.startsWith("auto_case_known_") && clicksLogIn(it) }
    val unknownClick =
      captured.traces.first { it.name.startsWith("auto_case_unknown_") && clicksLogIn(it) }
    val knownTexts =
      checkNotNull(knownClick.steps.last().settled)
        .state
        .aspects
        .filterIsInstance<TextAspect>()
        .map { it.text }
    val unknownTexts =
      checkNotNull(unknownClick.steps.last().settled)
        .state
        .aspects
        .filterIsInstance<TextAspect>()
        .map { it.text }
    assertThat(knownTexts).contains("Welcome alice")
    assertThat(unknownTexts).contains("No such user")

    System.clearProperty(VerifierCapture.AUTOTRACES_PROPERTY)
    System.setProperty(VerifierCapture.BASELINE_DIRECTORY_PROPERTY, legacy.path)
    val unusedMigrated = capture.capture(seamFor(LoginFixtureActivity.WRONG_UNKNOWN_USER), migrated)
    val report = EquivalenceMatcher.match(legacy, migrated)
    assertThat(report.verdict).isEqualTo(Verdict.UNMATCHED)
    val unmatchedNames =
      report.traces
        .getValue(profile)
        .reports
        .filter { it.developerVerdict == Verdict.UNMATCHED }
        .map { it.name.substringBeforeLast('_') }
        .toSet()
    assertThat(unmatchedNames).containsExactly("auto_case_unknown")
  }

  @Test
  fun inputCaseWithNoCommitActionsCapturesFilledScreen() {
    val capture = VerifierCapture(rule)
    val profile = DisplayProfile.PHONE_COMPACT
    val legacy = File(folder.root, "legacy_nocommit")
    val handle = UiTarget(hint = "Handle")

    val liveSeam =
      object : VerifierSeam() {
        override val autoTraces = true
        override val traceSynthesis = SynthesisMode.EDGES

        override fun seed() {
          FakeServer.passwords.clear()
        }

        override fun launchIntent(context: Context): Intent =
          Intent(context, LoginFixtureActivity::class.java)
            .putExtra(LoginFixtureActivity.VARIANT, LoginFixtureActivity.LEGACY)

        override fun onLaunched(activity: Activity) {
          val status = TextView(activity)
          val root =
            LinearLayout(activity).apply {
              orientation = LinearLayout.VERTICAL
              setBackgroundColor(Color.WHITE)
            }
          val field = EditText(activity).apply { hint = "Handle" }
          field.addTextChangedListener(
            object : TextWatcher {
              override fun beforeTextChanged(
                s: CharSequence?,
                start: Int,
                count: Int,
                after: Int,
              ) {}

              override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

              override fun afterTextChanged(s: Editable?) {
                val v = s?.toString().orEmpty()
                if (v.isNotEmpty()) {
                  status.text =
                    if (FakeServer.passwords.containsKey(v)) "Handle taken" else "Handle free"
                  field.visibility = View.GONE
                }
              }
            }
          )
          root.addView(field)
          root.addView(status)
          activity.setContentView(root)
        }

        override fun migrationTargets(activity: Activity): List<View> =
          listOf(activity.findViewById(android.R.id.content))

        override fun profiles(): List<DisplayProfile> = listOf(DisplayProfile.PHONE_COMPACT)

        override fun inputCases(): List<InputCase> =
          listOf(
            InputCase("taken", mapOf(handle to "alice")) {
              FakeServer.passwords["alice"] = "reserved"
            },
            InputCase("free", mapOf(handle to "alice")) { FakeServer.passwords.clear() },
          )
      }

    System.setProperty(VerifierCapture.AUTOTRACES_PROPERTY, VerifierCapture.EXPLORE)
    System.setProperty(ExplorationBudget.MAX_PROBES_PROPERTY, "4")
    val unusedCapture = capture.capture(liveSeam, legacy)

    val byName = CaptureFiles.read(legacy).getValue(profile).traces.associateBy { it.name }
    assertThat(byName.keys).containsAtLeast("auto_case_taken_0", "auto_case_free_0")
    val takenTexts =
      checkNotNull(byName.getValue("auto_case_taken_0").steps.single().settled)
        .state
        .aspects
        .filterIsInstance<TextAspect>()
        .map { it.text }
    val freeTexts =
      checkNotNull(byName.getValue("auto_case_free_0").steps.single().settled)
        .state
        .aspects
        .filterIsInstance<TextAspect>()
        .map { it.text }
    assertThat(takenTexts).contains("Handle taken")
    assertThat(freeTexts).contains("Handle free")

    val coverage = File(File(legacy, profile.name), "coverage.txt").readText()
    assertThat(coverage).contains("taken: nothing")
    assertThat(coverage).contains("free: nothing")
  }

  private fun customLoginSeam(
    variant: String = LoginFixtureActivity.LEGACY,
    traces: List<UiTrace> = emptyList(),
    cases: List<InputCase> = emptyList(),
  ): VerifierSeam =
    object : VerifierSeam() {
      override val autoTraces = true
      override val traceSynthesis = SynthesisMode.EDGES

      override fun seed() {
        FakeServer.passwords.clear()
      }

      override fun launchIntent(context: Context): Intent =
        Intent(context, LoginFixtureActivity::class.java)
          .putExtra(LoginFixtureActivity.VARIANT, variant)

      override fun migrationTargets(activity: Activity): List<View> =
        listOf(activity.findViewById(android.R.id.content))

      override fun profiles(): List<DisplayProfile> = listOf(DisplayProfile.PHONE_COMPACT)

      override fun traces(): List<UiTrace> = traces

      override fun inputCases(): List<InputCase> = cases
    }

  private fun clicksLogIn(trace: TraceCapture): Boolean {
    val last = trace.steps.last().action
    return last is UiAction.Click && last.target.text == "Log in"
  }

  /** The login form with its four input cases; the fake server knows alice's password. */
  private class LoginSeam(private val variant: String) : VerifierSeam() {
    override val autoTraces = true

    // The edge cover: the test is about the case traces, which the deeper traces of the depth
    // policy would join in catching the wrong message.
    override val traceSynthesis = SynthesisMode.EDGES

    override fun seed() {
      FakeServer.passwords.clear()
    }

    override fun launchIntent(context: Context): Intent =
      Intent(context, LoginFixtureActivity::class.java)
        .putExtra(LoginFixtureActivity.VARIANT, variant)

    override fun migrationTargets(activity: Activity): List<View> =
      listOf(activity.findViewById(android.R.id.content))

    override fun profiles(): List<DisplayProfile> = listOf(DisplayProfile.PHONE_COMPACT)

    override fun inputCases(): List<InputCase> {
      val user = UiTarget(hint = "Username")
      val pass = UiTarget(hint = "Password")
      val alice = { FakeServer.passwords["alice"] = "secret" }
      return listOf(
        InputCase("success", mapOf(user to "alice", pass to "secret"), alice),
        InputCase("wrong-id", mapOf(user to "bob", pass to "secret"), alice),
        InputCase("wrong-password", mapOf(user to "alice", pass to "nope"), alice),
        InputCase("empty-id", mapOf(user to "", pass to "secret"), alice),
      )
    }
  }
}

/** The server of [LoginFixtureActivity]: the passwords it knows, set by each input case. */
object FakeServer {
  /** Known credentials keyed by username, reset before each scenario. */
  val passwords = LinkedHashMap<String, String>()
}

/** A login form: a missing username is checked on the client, the rest by [FakeServer]. */
class LoginFixtureActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val variant = intent.getStringExtra(VARIANT)
    val user = EditText(this).apply { hint = "Username" }
    val pass = EditText(this).apply { hint = "Password" }
    val status = TextView(this)
    val login =
      Button(this).apply {
        text = "Log in"
        isAllCaps = false
      }
    login.setOnClickListener {
      val u = user.text.toString()
      val known = FakeServer.passwords[u]
      status.text =
        when {
          u.isEmpty() -> "Enter a username"
          known == null && variant == WRONG_UNKNOWN_USER -> "Wrong password"
          known == null -> "No such user"
          known != pass.text.toString() -> "Wrong password"
          else -> "Welcome $u"
        }
    }
    setContentView(
      LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(Color.WHITE)
        addView(user)
        addView(pass)
        addView(login)
        addView(status)
      }
    )
  }

  companion object {
    /** Intent extra key selecting the form implementation variant. */
    const val VARIANT = "variant"

    /** Variant value for the legacy login form. */
    const val LEGACY = "legacy"

    /** Variant value for the mutant that reports an unknown user as a wrong password. */
    const val WRONG_UNKNOWN_USER = "wrong_unknown_user"
  }
}
