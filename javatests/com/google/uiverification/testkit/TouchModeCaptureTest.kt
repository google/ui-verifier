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
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewTreeObserver
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.ComposeView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.AffordanceAspect
import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.aspect.Fact
import com.google.uiverification.aspect.ProfileCaptures
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Checks that [VerifierCapture] opens its screens in touch mode, as on a device that the user
 * touches: a window gives no View the focus at launch unless the app requests it, and a View that
 * the app focuses at launch keeps the focus. Each case launches its screen through
 * `ActivityScenario` (the capture's own launch) and checks the focus twice: with a state probe of
 * the app's own fields, and in the capture (`AffordanceAspect.focused`).
 *
 * The class extends [VerifierCaptureTest] and declares no shadow of its own, as the capture tests
 * of apps do. On API 34 the windows read their touch mode through
 * `TouchModeWindowManager.ensureInstalled`; without it every window focused its first field at
 * launch there (the plain form, the Compose field, and both windows of the dialog cases). API 33
 * and 35 run without the gap and must give the same results. It runs in the Gradle and the Bazel
 * build, since it needs no custom shadow.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [33, 34, 35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TouchModeCaptureTest : VerifierCaptureTest() {

  @get:Rule val folder = TemporaryFolder()

  private val output: File
    get() = folder.root

  override fun seam(): VerifierSeam = FocusSeam(FocusMode.PLAIN)

  override fun outputDirectory(): File = output

  @Test
  fun aFormThatRequestsNoFocus_opensWithNoFocus_andATapFocusesTheField() {
    val profile = capture(FocusMode.PLAIN, tapField = true)

    assertThat(focusedNodes(profile)).isEqualTo(0)
    val (initial, tap) = profile.traces
    assertThat(initial.initialStateProbes).containsExactly(Fact("focused", "none"))
    assertThat(tap.steps.single().stateProbes).containsExactly(Fact("focused", "field"))
  }

  @Test
  fun aFieldFocusedInOnCreate_keepsTheFocus() {
    val profile = capture(FocusMode.ON_CREATE)

    assertThat(focusedNodes(profile)).isEqualTo(1)
    assertThat(profile.traces.single().initialStateProbes).containsExactly(Fact("focused", "field"))
  }

  @Test
  fun aFieldFocusedFromAGlobalLayoutListenerDuringTheFirstLayout_keepsTheFocus() {
    val profile = capture(FocusMode.GLOBAL_LAYOUT)

    assertThat(focusedNodes(profile)).isEqualTo(1)
    assertThat(profile.traces.single().initialStateProbes).containsExactly(Fact("focused", "field"))
  }

  @Test
  fun aDialogThatRequestsNoFocus_opensWithNoFocus() {
    val profile = capture(FocusMode.DIALOG)

    assertThat(focusedNodes(profile)).isEqualTo(0)
    assertThat(profile.traces.single().initialStateProbes).containsExactly(Fact("focused", "none"))
  }

  @Test
  fun aDialogFieldFocusedBeforeTheDialogShows_keepsTheFocus() {
    val profile = capture(FocusMode.DIALOG_REQUEST)

    assertThat(focusedNodes(profile)).isEqualTo(1)
    assertThat(profile.traces.single().initialStateProbes)
      .containsExactly(Fact("focused", "dialog field"))
  }

  @Test
  fun aComposeFieldThatRequestsNoFocus_opensWithNoFocus() {
    val profile = capture(FocusMode.COMPOSE)

    assertThat(focusedNodes(profile)).isEqualTo(0)
    assertThat(profile.traces.single().initialStateProbes).containsExactly(Fact("focused", "none"))
  }

  @Test
  fun aComposeFieldFocusedFromALaunchedEffect_keepsTheFocus() {
    val profile = capture(FocusMode.COMPOSE_LAUNCHED_EFFECT)

    assertThat(focusedNodes(profile)).isEqualTo(1)
    assertThat(profile.traces.single().initialStateProbes)
      .containsExactly(Fact("focused", "compose field"))
  }

  private fun capture(mode: FocusMode, tapField: Boolean = false): ProfileCaptures {
    val dir = File(output, mode.name)
    return VerifierCapture(composeRule)
      .capture(FocusSeam(mode, tapField), dir)
      .getValue(DisplayProfile.PHONE_COMPACT)
  }

  /** The number of nodes that the capture of the screen as it opens records as focused. */
  private fun focusedNodes(profile: ProfileCaptures): Int =
    profile.screen.aspectsOf<AffordanceAspect>().count { it.focused }
}

/** What [FieldActivity] shows and what it focuses at launch. */
enum class FocusMode {
  /** A form (a field and a button) that requests no focus. */
  PLAIN,
  /** The form, whose field requests the focus in `onCreate`. */
  ON_CREATE,
  /** The form, whose field requests the focus from a global layout listener (first layout). */
  GLOBAL_LAYOUT,
  /** The form under a dialog with a field and a button, which requests no focus. */
  DIALOG,
  /** The form under the dialog, whose field requests the focus before the dialog shows. */
  DIALOG_REQUEST,
  /** A Compose field and a button, which request no focus. */
  COMPOSE,
  /** The Compose field, which requests the focus from a `LaunchedEffect`. */
  COMPOSE_LAUNCHED_EFFECT,
}

/** The fields of the open screen by name, read by [FocusSeam.stateProbe]. */
object FocusFields {
  val isFocused = LinkedHashMap<String, () -> Boolean>()
}

/** An activity that shows the screen of the [FocusMode] named by its intent's [MODE] extra. */
class FieldActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val mode = FocusMode.valueOf(checkNotNull(intent.getStringExtra(MODE)))
    when (mode) {
      FocusMode.COMPOSE,
      FocusMode.COMPOSE_LAUNCHED_EFFECT -> setContentView(composeForm(mode))
      else -> setContentView(viewForm(mode))
    }
    if (mode == FocusMode.DIALOG || mode == FocusMode.DIALOG_REQUEST) {
      showDialog(requestFocus = mode == FocusMode.DIALOG_REQUEST)
    }
  }

  private fun viewForm(mode: FocusMode): View {
    val field = EditText(this).apply { hint = "Name" }
    FocusFields.isFocused["field"] = field::isFocused
    val form =
      LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(field)
        addView(button())
      }
    when (mode) {
      FocusMode.ON_CREATE -> field.requestFocus()
      FocusMode.GLOBAL_LAYOUT ->
        field.viewTreeObserver.addOnGlobalLayoutListener(
          object : ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
              field.viewTreeObserver.removeOnGlobalLayoutListener(this)
              field.requestFocus()
            }
          }
        )
      else -> {}
    }
    return form
  }

  private fun composeForm(mode: FocusMode): View {
    var focused = false
    FocusFields.isFocused["compose field"] = { focused }
    val content =
      ComposeView(this).apply {
        setContent {
          val requester = remember { FocusRequester() }
          BasicTextField(
            state = rememberTextFieldState(),
            modifier = Modifier.focusRequester(requester).onFocusChanged { focused = it.isFocused },
          )
          if (mode == FocusMode.COMPOSE_LAUNCHED_EFFECT) {
            LaunchedEffect(Unit) { requester.requestFocus() }
          }
        }
      }
    return LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      addView(content)
      addView(button())
    }
  }

  private fun showDialog(requestFocus: Boolean) {
    val field = EditText(this).apply { hint = "Dialog name" }
    FocusFields.isFocused["dialog field"] = field::isFocused
    val dialog = Dialog(this)
    dialog.setContentView(
      LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(field)
        addView(button("Dialog OK"))
      }
    )
    if (requestFocus) field.requestFocus()
    dialog.show()
  }

  private fun button(label: String = "OK"): Button =
    Button(this).apply {
      text = label
      isAllCaps = false
    }

  companion object {
    const val MODE = "mode"
  }
}

/**
 * Opens [FieldActivity] in [mode] and probes which of its fields has the focus. Its trace taps the
 * `OK` button (of the dialog if there is one), which takes no focus in touch mode, or with
 * [tapField] also the field.
 */
class FocusSeam(private val mode: FocusMode, private val tapField: Boolean = false) :
  VerifierSeam() {
  override fun seed() {
    FocusFields.isFocused.clear()
  }

  override fun launchIntent(context: Context): Intent =
    Intent(context, FieldActivity::class.java).putExtra(FieldActivity.MODE, mode.name)

  override fun migrationTargets(activity: Activity): List<View> =
    listOf(activity.findViewById(android.R.id.content))

  override fun profiles(): List<DisplayProfile> = listOf(DisplayProfile.PHONE_COMPACT)

  override fun stateProbe(): List<Fact> {
    val focused = FocusFields.isFocused.filterValues { it() }.keys
    return listOf(Fact("focused", if (focused.isEmpty()) "none" else focused.joinToString()))
  }

  override fun traces(): List<UiTrace> {
    val dialog = mode == FocusMode.DIALOG || mode == FocusMode.DIALOG_REQUEST
    val button = if (dialog) "Dialog OK" else "OK"
    val ok = UiTrace("ok", listOf(UiAction.Click(UiTarget(text = button))))
    if (!tapField) return listOf(ok)
    return listOf(ok, UiTrace("tap_field", listOf(UiAction.Click(UiTarget(hint = "Name")))))
  }
}
