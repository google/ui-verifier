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
import android.view.View
import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.aspect.Fact
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.capture.ExcludedClass
import com.google.uiverification.capture.Exclusions
import com.google.uiverification.capture.SideEffectCollector
import com.google.uiverification.capture.SideEffectSource
import com.google.uiverification.capture.view.ViewCaptureAdapter
import com.google.uiverification.capture.view.material.MaterialAdapters
import com.google.uiverification.diff.TraceCoverage
import java.util.Collections
import java.util.IdentityHashMap
import java.util.Locale
import java.util.TimeZone
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowToast

/**
 * One named interaction trace: the [actions] run, in order, on a fresh screen.
 *
 * @property name the trace's name, unique in the seam; the legacy and the migrated traces are
 *   paired by it.
 * @property stepsOn for a display profile named here ([DisplayProfile.name]), how many of the first
 *   [actions] run under it; a profile not named runs them all, and 0 leaves the trace out of that
 *   profile. A coverage exploration writes it for a suggested trace whose later steps do not run on
 *   a profile other than the one it was planned on (docs/trace_coverage.md, "Checking the suggested
 *   traces"). The legacy and the migrated captures of a profile run the same steps.
 * @property inputCase the [InputCase.name] whose [InputCase.seed] opens the screen before this
 *   trace runs (set on `auto_case_<name>_<k>` traces and gesture probes derived from them), or
 *   `null` when the trace uses [VerifierSeam.seed] alone.
 */
data class UiTrace(
  val name: String,
  val actions: List<UiAction>,
  val stepsOn: Map<String, Int> = emptyMap(),
  val inputCase: String? = null,
) {
  init {
    for ((profile, steps) in stepsOn) {
      require(steps in 0..actions.size) {
        "Trace $name runs $steps steps on $profile, but has ${actions.size}"
      }
    }
    if (inputCase != null) {
      require(InputCase.NAME.matches(inputCase)) {
        "Trace $name has invalid input case name '$inputCase'"
      }
    }
  }

  /**
   * This trace as it runs under the profile named [profile] ([stepsOn]), or `null` when it does not
   * run there.
   */
  fun on(profile: String): UiTrace? {
    val steps = stepsOn[profile] ?: return UiTrace(name, actions, inputCase = inputCase)
    if (steps == 0) return null
    return UiTrace(name, actions.subList(0, steps), inputCase = inputCase)
  }
}

/**
 * One input case of a form that the seam declares (docs/edit_values.md, "Input cases"): an outcome
 * that depends on the app's data or server, which no explorer can guess (the right credentials, a
 * locked account), as the values of the form's fields and an optional setup.
 *
 * @property name the case's name, letters, digits, and `-`: the generated traces are named
 *   `auto_case_<name>_<k>`.
 * @property values the value of each field, the field named by a selector as in traces (never by
 *   position).
 * @property seed what the case needs set up before the screen opens, after [VerifierSeam.seed] (a
 *   mock server's answer), or `null`.
 */
class InputCase(
  val name: String,
  val values: Map<UiTarget, String>,
  val seed: (() -> Unit)? = null,
) {
  init {
    require(NAME.matches(name)) { "An input case name is letters, digits, and '-': '$name'" }
    require(values.isNotEmpty()) { "Input case $name has no values" }
  }

  companion object {
    internal val NAME = Regex("[A-Za-z0-9-]+")

    /** Returns [cases] keyed by [name]; fails when two cases share a name. */
    fun byName(cases: List<InputCase>): Map<String, InputCase> {
      val out = LinkedHashMap<String, InputCase>(cases.size)
      for (case in cases) {
        require(out.put(case.name, case) == null) { "Two input cases are named ${case.name}" }
      }
      return out
    }

    /**
     * Returns the [InputCase.name] encoded in an `auto_case_<name>_<k>` trace name, or `null` when
     * [traceName] does not have that prefix and numeric suffix.
     */
    fun caseNameFromTraceName(traceName: String): String? {
      if (!traceName.startsWith(TraceCoverage.CASE_TRACE_PREFIX)) return null
      val rest = traceName.removePrefix(TraceCoverage.CASE_TRACE_PREFIX)
      val sep = rest.lastIndexOf('_')
      if (sep <= 0) return null
      val indexPart = rest.substring(sep + 1)
      if (indexPart.isEmpty() || !indexPart.all { it.isDigit() }) return null
      return rest.substring(0, sep)
    }
  }
}

/**
 * Everything the UI Verification Oracle needs to know about one screen, written once and used for
 * both the legacy app and the migrated app: how to open the screen, which part the migration
 * replaces, and what to do on it. [VerifierCaptureTest] captures the screen with it, under each
 * display profile, and writes the captures to files; [VerifierDiffTest] or `FileDiffMain` compares
 * the files of the two apps (docs/test_kit.md).
 *
 * A seam must open the same screen in the same state every time: [seed] runs before each launch.
 *
 * ## Declared exclusions
 *
 * [excludedClasses] lists the View classes that are not verified. By default it is
 * [Exclusions.DEFAULT_CLASSES], each with everything skipped:
 *
 * | Class                                   | Draws                            |
 * |-----------------------------------------|----------------------------------|
 * | `android.webkit.WebView`                | web pages                        |
 * | `com.google.android.gms.maps.MapView`   | map tiles                        |
 * | `android.view.SurfaceView`              | video, camera, maps on a surface |
 * | `android.view.TextureView`              | the same, on a texture           |
 * | `androidx.camera.view.PreviewView`      | camera frames                    |
 * | `com.google.android.gms.ads.AdView`     | ads                              |
 * | `com.google.android.gms.ads.BaseAdView` | ads (`AdManagerAdView` too)      |
 *
 * **Why.** Each draws on its own surface or canvas, where the capture reads nothing, and Compose
 * has no equivalent of its own: the idiomatic migration embeds the same View with `AndroidView`.
 * Without the exclusion such a View would be compared as nothing, and its embedding would fail the
 * migration gate.
 *
 * **Matching.** A name matches a View whose class, or any superclass, has exactly that name
 * (`Class.getName`), so an app's `class ArticleWebView : WebView` is covered by
 * `android.webkit.WebView`. There are no patterns, and nothing is inferred from a name.
 *
 * **Symmetry.** An excluded region is honored only where both screens declare one and the two
 * regions overlap, and then only for the `Skip` categories both declare. A region on one screen
 * only is compared as usual and reported as a warning, so neither side can hide a difference by
 * declaring a region alone.
 *
 * **Report.** Every region, honored or not, is listed above the findings: the screen, what declared
 * it (class or marker), its bounds, and its categories. In the migration gate, a View declared
 * excluded, by this list or by a marker, is allowed under the migrated root and listed.
 *
 * **Skip flags.** `Skip.STYLE` (font size, weight, italic, color), `Skip.GEOMETRY` (positions and
 * sizes inside the region), `Skip.CONTENT` (characters, images, toggle state, and whether an
 * element is missing or unexpected), and `Skip.FRAME` (the region's own rectangle: a region moved
 * or resized is unmatched unless both skip it) combine with `or`. `Skip.ALL`, the default of each
 * entry and of a marker, skips all four and leaves the region's subtree out of the capture. App
 * code can also mark one View or composable with `View.verifierSkip(skip)` or
 * `Modifier.verifierSkip(skip)` from the marker library.
 *
 * **Strict mode.** For automated grading where markers must not count, the harness runs the capture
 * and the diff in strict mode: every marker and every entry of this list is ignored, everything is
 * captured and checked, no View passes the gate by a declaration, and the report lists each ignored
 * declaration as a violation.
 *
 * **Override.** To add another View class to the default list, return the combined list
 * `Exclusions.DEFAULT_CLASSES + ExcludedClass("com.example.Chart")`; to compare a listed View's
 * position too, return the entry with `Skip.STYLE or Skip.GEOMETRY or Skip.CONTENT`; to verify
 * everything, return an empty list. Return the same list for both apps: a list that differs makes
 * regions one-sided.
 */
abstract class VerifierSeam {

  /** Puts the app's data in the state the screen opens with: database rows, preferences. */
  abstract fun seed()

  /**
   * Configures app-specific state for [profile] (for example, an app theme preference such as dark
   * or pure-black theme) before each launch under that profile; runs on the main thread right after
   * [seed] and before [launchIntent]. Nothing by default.
   */
  open fun onProfileSetup(profile: DisplayProfile) {}

  /** The intent that opens the activity of the screen. */
  abstract fun launchIntent(context: Context): Intent

  /**
   * Runs on the main thread after each launch of the [launchIntent] activity, before the screen is
   * settled and captured or a trace runs on it; nothing by default. It finishes opening a screen
   * that the activity does not show by itself: it shows a fragment or a dialog in a shell activity.
   * Whatever it posts runs when the screen settles.
   */
  open fun onLaunched(activity: Activity) {}

  /**
   * Runs on the main thread while the screen settles, before every idle of the looper: when the
   * screen opens, in each state of the text probe, and after each step of a trace; nothing by
   * default. It runs many times per settle, so it returns quickly when there is no work. It waits
   * until the work the app runs off the main thread is done, such as its background executors
   * drained or idling resources idle, so that the results are posted before the screen settles. It
   * must not move a clock (the looper, `mainClock`, or a fake clock of the app): the capture moves
   * the clock itself, and a clock moved here would run animations and timeouts that the other app
   * does not run.
   */
  open fun awaitIdle() {}

  /**
   * The Views whose content the migration replaces, looked up in [activity] before every capture: a
   * fragment container, or `android.R.id.content` for the whole screen. They exist in both apps.
   * The migration gate checks that only Compose is under them in every captured state of the
   * migrated app. A target may be `null` (`findViewById` found nothing): the gate then reports that
   * root as not on the screen (`MigrationGate.ROOT_ON_SCREEN` is UNVERIFIED), never as passing.
   */
  abstract fun migrationTargets(activity: Activity): List<View?>

  /** The interaction traces to run on the screen, each on a fresh screen. */
  open fun traces(): List<UiTrace> = emptyList()

  /**
   * Whether the capture also runs automatically generated traces (docs/trace_explorer.md), after
   * [traces]. With `-Dui_verification.autotraces=explore` the capture explores the screen (the
   * legacy app) and writes the synthesized traces to `<profile>/autotraces.json`; otherwise it
   * replays them from the directory named by `-Dui_verification.baseline_dir` (the migrated app),
   * or from its own output directory (a rerun of the legacy capture).
   */
  open val autoTraces: Boolean = false

  /**
   * Where exploration offers actions (docs/trace_explorer.md, "Scope"): by default only inside the
   * [migrationTargets] and in the windows above the main one; [ExplorationScope.SCREEN] offers the
   * whole screen (the toolbar and navigation around the migrated part too).
   */
  open val explorationScope: ExplorationScope = ExplorationScope.MIGRATION_TARGETS

  /**
   * What the auto traces cover (docs/trace_synthesis.md, "Coverage modes"): the depth coverage
   * policy ([SynthesisMode.DEPTH], the default: every action prefix of at most 3 steps, half of
   * those of 4 steps, within 80 traces per profile), each required edge once
   * ([SynthesisMode.EDGES]), or also every edge, round trips, actions of unprobed states, and
   * gesture pairs within [maxAutoTraces] ([SynthesisMode.PATHS]). The system property
   * `ui_verification.synthesis` (or the environment variable `UI_VERIFICATION_SYNTHESIS`) overrides
   * it.
   */
  open val traceSynthesis: SynthesisMode = SynthesisMode.DEPTH

  /**
   * The most auto traces [SynthesisMode.PATHS] synthesizes; `null` is
   * [SynthesisOptions.DEFAULT_PATH_MAX_TRACES]. In [SynthesisMode.DEPTH] (and in a coverage
   * exploration), the cap on all the traces of a profile, hand-written ones included; `null` is
   * [DepthCoverage.TRACE_CAP] (80). Overridden by `ui_verification.max_traces` (or
   * `UI_VERIFICATION_MAX_TRACES`).
   */
  open val maxAutoTraces: Int? = null

  /**
   * The most traces [SynthesisMode.DEPTH] (and a coverage exploration) adds for state transitions
   * no trace takes yet, once its coverage targets are met; 0 adds none, `null` is
   * [DepthCoverage.EDGE_TOP_UP] (20). Overridden by `ui_verification.edge_top_up` (or
   * `UI_VERIFICATION_EDGE_TOP_UP`).
   */
  open val edgeTopUpTraces: Int? = null

  /**
   * Edit values of the app's domain for exploration to try in editable fields, besides the
   * `EditValueDictionary` (docs/edit_values.md): each value is tried in every explored state where
   * a field appears, and kept if the app responds to it differently from the values tried before
   * it.
   */
  open fun editValues(): List<String> = emptyList()

  /**
   * The input cases of the screen's form (docs/edit_values.md, "Input cases"). With [autoTraces],
   * the capture generates, for each case, a trace per commit action of the filled form (its
   * optional seed, every value typed, then one commit: a click of a button, or the IME action of
   * the focused field), or one commit-less fill trace (`auto_case_<name>_0`) when the filled form
   * offers no commit action, named `auto_case_<name>_<k>`. Each case name must be unique, and
   * replaying a trace whose case is absent from [inputCases] fails the capture. Client-side
   * validation is explored without them; outcomes that depend on data or a server must be declared
   * here. The first case's values are also the valid values that exploration fills the other fields
   * with while it checks one.
   */
  open fun inputCases(): List<InputCase> = emptyList()

  /**
   * The side effects of [activity] at the OS boundary after each step: started intents, finish and
   * result, toasts, and the clipboard, by default as Robolectric's shadows record them, and the
   * destinations of network connections, as the capture's [RefusingProxy] records them. A source
   * that delegates to this one keeps them.
   */
  open fun sideEffects(activity: Activity): SideEffectSource = ShadowSideEffects(activity)

  /** Facts about the app's state after each step (view model, repository, preferences). */
  open fun stateProbe(): List<Fact> = emptyList()

  /** The View classes not verified; see "Declared exclusions" above. */
  open fun excludedClasses(): List<ExcludedClass> = Exclusions.DEFAULT_CLASSES

  /** Drawable resource ids that images are named after in reports, such as `R.drawable.ic_star`. */
  open fun imageCandidates(): List<Int> = emptyList()

  /** The display profiles to capture the screen under. */
  open fun profiles(): List<DisplayProfile> = DisplayProfile.STANDARD

  /**
   * The default time zone of the app, set before every scenario, so that the dates and times a
   * screen shows do not depend on the host: by default UTC. The capture records it
   * (`CaptureConditions.timeZone`). Android's ICU classes read the default zone once, before the
   * capture can set it; to have them use it too, run the test with `-Duser.timezone=<zone>`.
   */
  open fun timeZone(): TimeZone = TimeZone.getTimeZone("UTC")

  /**
   * The locale of the app, set before every scenario as the locale of the configuration, which
   * chooses the resources, and as the default locale, which formats numbers and dates: by default
   * `Locale.US`, Robolectric's default. The capture records it (`CaptureConditions.locales`).
   */
  open fun locale(): Locale = Locale.US

  /** The capture adapters of libraries that draw on a View's canvas. */
  open fun adapters(): List<ViewCaptureAdapter> = MaterialAdapters.ALL
}

/** The side effects of [activity] as Robolectric's shadows record them. */
internal class ShadowSideEffects(private val activity: Activity) : SideEffectSource, AutoCloseable {
  private val shadowActivity = shadowOf(activity)
  private val clipboardDrain = SideEffectCollector.ClipboardDrain(activity)

  /** The intents of the last drain that were started for a result, by identity. */
  private val forResult = Collections.newSetFromMap(IdentityHashMap<Intent, Boolean>())

  // Robolectric records every started activity twice, in the same order: as an intent, and as an
  // intent with its request code (-1 for `startActivity`). The second list is drained, for the
  // request code, and the first is cleared with it so that the two stay in step.
  override fun drainStartedIntents(): List<Intent> {
    val list = ArrayList<Intent>()
    forResult.clear()
    while (true) {
      val next = shadowActivity.nextStartedActivityForResult ?: break
      list.add(next.intent)
      if (next.requestCode >= 0) {
        forResult.add(next.intent)
      }
    }
    shadowActivity.clearNextStartedActivities()
    return list
  }

  override fun startedForResult(intent: Intent): Boolean = intent in forResult

  override val isFinishing: Boolean
    get() = activity.isFinishing

  override val resultCode: Int
    get() = shadowActivity.resultCode

  override val resultIntent: Intent?
    get() = shadowActivity.resultIntent

  // Every toast shown since the last drain, in order. `ShadowToast` reads the text of the latest
  // toast only, so each recorded toast is made the latest in turn.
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

  override fun drainClipboard(): List<String> = clipboardDrain.drain()

  override val context: Context
    get() = activity

  override fun drainConnections(): List<String> = RefusingProxy.installed?.drain().orEmpty()

  override fun close() {
    clipboardDrain.close()
  }
}

/** Where automatic exploration offers actions ([VerifierSeam.explorationScope]). */
enum class ExplorationScope {
  /** Inside the seam's migration targets and in windows above the main one. */
  MIGRATION_TARGETS,

  /** Everywhere on the screen. */
  SCREEN,
}
