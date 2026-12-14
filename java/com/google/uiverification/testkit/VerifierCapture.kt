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
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.os.Build
import android.os.LocaleList
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.AnimationUtils
import android.view.inspector.WindowInspector
import android.widget.ListPopupWindow
import android.widget.PopupWindow
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.google.uiverification.aspect.CaptureFiles
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.Comparison
import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.aspect.LegacyNondeterminism
import com.google.uiverification.aspect.ProfileCaptures
import com.google.uiverification.aspect.TraceCapture
import com.google.uiverification.aspect.TracePrefixCheck
import com.google.uiverification.aspect.TraceShard
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.capture.AppExceptions
import com.google.uiverification.capture.CaptureExtras
import com.google.uiverification.capture.FrameSampling
import com.google.uiverification.capture.ScreenshotSink
import com.google.uiverification.capture.Screenshots
import com.google.uiverification.capture.TraceClock
import com.google.uiverification.capture.TraceRunner
import com.google.uiverification.capture.TraceScenario
import com.google.uiverification.capture.TraceSuiteRun
import com.google.uiverification.capture.view.ViewCapture
import com.google.uiverification.diff.DepthPolicyReport
import com.google.uiverification.diff.LegacyReplays
import com.google.uiverification.diff.ScreenAnalysis
import com.google.uiverification.diff.TraceCoverage
import com.google.uiverification.diff.VerifierConfigFile
import com.google.uiverification.testkit.touchmode.TouchModeWindowManager
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.time.Duration
import java.util.Locale
import java.util.TimeZone
import java.util.logging.Logger
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import org.robolectric.config.ConfigurationRegistry
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLog
import org.robolectric.shadows.ShadowPendingIntent
import org.robolectric.shadows.ShadowPopupMenu
import org.robolectric.shadows.ShadowToast
import org.robolectric.shadows.ShadowView
import org.robolectric.shadows.ShadowViewRootImpl

/**
 * Captures the screens of [VerifierSeam]s under a compose test rule and writes them to files (
 * [CaptureFiles]): under each display profile, the screen as it opens and every trace.
 *
 * The rule must be a v2 `createAndroidComposeRule`, whose `mainClock` drives the Compose content of
 * every activity of the test: the clock of the traces moves Robolectric's looper and `mainClock`
 * together, so Compose gesture timers fire as on a device (docs/touch_dispatch.md). Create it with
 * `effectContext = AppExceptions.coroutineHandler`, so that an exception of a coroutine of a
 * composition is recorded in the step or the opening of the trace where it happened
 * (docs/capture_timing.md, "App exceptions"); with another effect context the rule keeps it until
 * the end of the test, which then fails. `ShadowChoreographer` is paused during a capture, so that
 * View frames run only when the clock moves (docs/capture_timing.md). The test must run with
 * `-Drobolectric.windowManager.useRequestedSize=true`, or dialogs are drawn at the wrong place, and
 * with Robolectric's native graphics, or no text is measured and nothing is drawn; [capture] fails
 * without either.
 *
 * Every scenario (each launch of the screen) starts at the next multiple of [SCENARIO_PERIOD_MS] of
 * the clock, so that it starts at the same virtual time in both apps however long the earlier
 * scenarios ran (docs/test_kit.md, "Clocks"), under the seam's time zone and locale. During the
 * capture a [RefusingProxy] refuses every network connection and records where it was going.
 * Robolectric never moves the window focus after an activity starts, so the clock delivers it
 * through Robolectric's `ShadowViewRootImpl` as a device's window manager would: a dialog, a bottom
 * sheet, or a focusable popup takes it from the window below, which gives up a press in progress
 * (docs/touch_dispatch.md, "Window focus").
 */
class VerifierCapture(private val rule: ComposeTestRule) {

  private val looper = shadowOf(Looper.getMainLooper())

  /** The virtual time at which the last scenario started, or `null` before the first one. */
  private var scenarioStart: Long? = null

  /**
   * A scenario that runs legacy View animations in the draw ([REAL_VIEW_ANIMATIONS_PROPERTY]): the
   * draws of its window that ran Android's own draw (none means that Robolectric did not turn its
   * real draw traversals on), and whether it gave back its use of real View animations. Each
   * scenario has its own, since two scenarios can be open at once (the gesture fallback's retry).
   */
  private class RealAnimations {
    var draws = 0
    private var released = false

    init {
      useRealViewAnimations(true)
    }

    /** Gives back this scenario's use of real View animations, once. */
    fun release() {
      if (released) return
      released = true
      useRealViewAnimations(false)
    }
  }

  /** The scenarios open now: two at once while the gesture fallback tries a retry. */
  private var openScenarios = 0

  /** The display profile currently being captured, or `null` outside [capture]. */
  private var currentProfile: DisplayProfile? = null

  /** Per profile, why its exploration covers less than the screen offers, for its coverage. */
  private val coverageNotes = LinkedHashMap<DisplayProfile, List<String>>()

  /**
   * Per profile of an explore capture, the depth coverage policy of its traces, for its coverage.
   */
  private val depthReports = LinkedHashMap<DisplayProfile, DepthPolicyReport>()

  /**
   * The auto traces explored on the first profile of the running explore capture, which the other
   * profiles replay ([EXPLORE_EVERY_PROFILE_PROPERTY]), or `null` before it is explored.
   */
  private var explored: Explored? = null

  /**
   * What a capture or an exploration changes for the whole JVM and puts back when it ends: the
   * default time zone, locale, and locale list (a seam's screens may set them), whether
   * Robolectric's frames are paused, and the Compose rule's `autoAdvance` (the runner turns it off
   * and on to run infinite animations), so that a test that runs other code afterwards sees what it
   * set before.
   */
  private class HostState(
    val zone: TimeZone,
    val locale: Locale,
    val locales: LocaleList,
    val paused: Boolean,
    val autoAdvance: Boolean,
  ) {
    fun restore(rule: ComposeTestRule) {
      ShadowChoreographer.setPaused(paused)
      rule.mainClock.autoAdvance = autoAdvance
      TimeZone.setDefault(zone)
      Locale.setDefault(locale)
      LocaleList.setDefault(locales)
    }

    companion object {
      fun save(rule: ComposeTestRule) =
        HostState(
          TimeZone.getDefault(),
          Locale.getDefault(),
          LocaleList.getDefault(),
          ShadowChoreographer.isPaused(),
          rule.mainClock.autoAdvance,
        )
    }
  }

  /**
   * Auto traces kept from the exploration of [profile], with what the other profiles need to report
   * the depth coverage policy: the plan, the predicted states, and the edit tags.
   */
  private class Explored(
    val profile: DisplayProfile,
    val traces: List<UiTrace>,
    val depthPlan: DepthPlan? = null,
    val expected: Map<String, List<String>> = emptyMap(),
    val editTags: Map<String, String> = emptyMap(),
    val popupTraceNames: Set<String> = emptySet(),
  )

  private fun opensSecondaryWindow(trace: TraceCapture): Boolean {
    val base = maxOf(1, trace.initial.state.windows.size)
    for (step in trace.steps) {
      val settledWindows = step.settled?.state?.windows
      if (settledWindows != null && settledWindows.size > base) return true
      val heldWindows = step.held?.state?.windows
      if (heldWindows != null && heldWindows.size > base) return true
    }
    return false
  }

  /** The combined clock: Robolectric's looper and the rule's `mainClock`. */
  val clock =
    TraceClock(
      advance = { ms ->
        looper.idleFor(Duration.ofMillis(ms))
        rule.mainClock.advanceTimeBy(ms, ignoreFrameDuration = true)
      },
      idleAtCurrentTime = {
        looper.idleFor(Duration.ZERO)
        rule.mainClock.advanceTimeBy(0, ignoreFrameDuration = true)
      },
      drivesComposeTimers = true,
      deliverWindowFocus = { root, hasFocus ->
        Shadow.extract<ShadowViewRootImpl>(root.parent).callWindowFocusChanged(hasFocus)
      },
      // The rule cancels infinite animations while its clock may advance by itself
      // (autoAdvance); the capture moves the clock only through advance and never waits on the
      // rule, so autoAdvance matters to nothing else.
      runInfiniteAnimations = { run -> rule.mainClock.autoAdvance = !run },
    )

  /**
   * Captures the screen of [seam] under each profile in [profiles], writes the captures under [dir]
   * (one subdirectory per profile), and returns them.
   *
   * @param strict ignore every declared exclusion (strict mode, for automated grading where markers
   *   must not count); the diff then needs strict captures of both apps.
   * @param profiles the display profiles to capture; by default (`null`)
   *   [VerifierCaptureTest.defaultProfiles] with the profiles of [seam], read after the
   *   configuration file is installed, so that its `ui_verification.profiles` counts.
   * @param shard the trace shard to capture; by default [VerifierCaptureTest.defaultShard].
   */
  fun capture(
    seam: VerifierSeam,
    dir: File,
    strict: Boolean = false,
    profiles: List<DisplayProfile>? = null,
    shard: TraceShard? = VerifierCaptureTest.defaultShard(),
    extras: CaptureExtras = CaptureExtras.NONE,
  ): Map<DisplayProfile, ProfileCaptures> {
    VerifierConfigFile.install()
    check(ViewCapture.windowsAtRequestedSize()) {
      "Run the capture with -D${ViewCapture.REQUESTED_WINDOW_SIZE_PROPERTY}=true"
    }
    graphicsError()?.let { error(it) }
    // Validate up front that no two input cases share a name.
    val unusedCases = InputCase.byName(seam.inputCases())
    val names = HashSet<String>()
    val probing = gestureProbes()
    for (trace in seam.traces()) {
      require(names.add(trace.name)) { "Two traces are named ${trace.name}" }
      require(!seam.autoTraces || !trace.name.startsWith(AUTO_TRACE_PREFIX)) {
        "A hand-written trace of a seam with autoTraces may not be named $AUTO_TRACE_PREFIX*"
      }
      require(!probing || !trace.name.startsWith(GestureProbes.PREFIX)) {
        "A hand-written trace may not be named ${GestureProbes.PREFIX}* with" +
          " -D$GESTURE_PROBES_PROPERTY=true"
      }
    }
    check(!probing || shard == null) {
      "-D$GESTURE_PROBES_PROPERTY=true needs an unsharded capture: the probes are derived from" +
        " every legacy trace of a profile (shard $shard)"
    }
    val result = LinkedHashMap<DisplayProfile, ProfileCaptures>()
    explored = null
    coverageNotes.clear()
    depthReports.clear()
    // A coverage exploration explores after every profile is captured, so that the captures are
    // those of a plain capture; the coverage reports wait for it.
    val coverageExploring =
      !seam.autoTraces && shard == null && System.getProperty(COVERAGE_EXPLORE_PROPERTY) == "true"
    val profiles = profiles ?: VerifierCaptureTest.defaultProfiles(seam.profiles())
    val host = HostState.save(rule)
    val proxy = RefusingProxy.start()
    try {
      ShadowChoreographer.setPaused(true)
      for (profile in profiles) {
        if (shard != null && shard.index != 0 && exploring(seam) && parallelRun() == null) {
          // Without a run token the shards share no files (Bazel shards each write their own
          // directory): exploration and its replays run once, unsharded, in shard 0.
          continue
        }
        RuntimeEnvironment.setQualifiers(profile.qualifiers)
        RuntimeEnvironment.setFontScale(profile.fontScale)
        currentProfile = profile
        // null: a shard of an explore capture other than shard 0, whose replays shard 0 wrote.
        val traced =
          try {
            captureProfile(seam, dir, profile, strict, shard, extras)
          } catch (e: Throwable) {
            // The other shards of a parallel capture would wait for this one's files.
            parallelExplore(File(dir, profile.name), shard)?.writeFailed(e)
            throw e
          } ?: continue
        val run =
          if (gestureProbes() && !profile.screenOnly) {
            withProbes(seam, dir, profile, traced, strict, extras)
          } else {
            traced
          }
        CaptureFiles.write(
          dir,
          profile,
          run.captures,
          run.shard,
          run.suiteTraceNames,
          runToken = parallelRun(),
        )
        val profileDir = File(dir, profile.name)
        val replayWarnings = replayWarnings(run.captures)
        for (line in replayWarnings) logger.warning("ui_verification ${profile.name} $line")
        when {
          profile.screenOnly -> {
            // Screen-only profiles run no traces, so there is no trace coverage to report.
          }
          coverageExploring -> {
            // Written after the coverage exploration, below.
          }
          run.shard == null -> {
            writeCoverage(
              profileDir,
              run.captures,
              profile.name,
              coverageNotes[profile].orEmpty(),
              depthReports[profile],
            )
          }
          else -> {
            // A shard holds part of the traces; the coverage of all of them is in the diff report
            // (FileDiff), which reads the merged captures.
            File(profileDir, TraceCoverage.COVERAGE_TEXT_FILE)
              .writeText(
                replayWarnings.joinToString("") { "$it\n" } +
                  "coverage: in the diff report of the merged shards\n"
              )
          }
        }
        result[profile] = run.captures
      }
      val traceProfiles = result.keys.filter { !it.screenOnly }
      if (coverageExploring && traceProfiles.isNotEmpty()) {
        val first = traceProfiles.first()
        RuntimeEnvironment.setQualifiers(first.qualifiers)
        RuntimeEnvironment.setFontScale(first.fontScale)
        currentProfile = first
        val t0 = monotonicMillis()
        val exploration = exploreInCapture(seam, strict)
        logger.info("ui_verification coverage exploration: ${monotonicMillis() - t0} ms")
        var exploredScore: HandScore? = null
        var firstSuggested: SuggestedCheckState? = null
        for (profile in traceProfiles) {
          val captures = result.getValue(profile)
          val profileDir = File(dir, profile.name)
          // The first profile is scored on the graph; the others by correspondence with it. The
          // policy scores the seam's traces, not the gesture probes derived from them.
          val seamTraces =
            if (probing) {
              captures.traces.filter { !it.name.startsWith(GestureProbes.PREFIX) }
            } else {
              captures.traces
            }
          val score =
            exploredScore?.let { DepthCoverage.scoreLike(it, seamTraces, profile.name) }
              ?: DepthCoverage.scoreHand(exploration, seamTraces).also { exploredScore = it }
          val suggested =
            coverageExplore(
              seam,
              profileDir,
              profile,
              exploration,
              score,
              profile == first,
              traceProfiles,
              strict,
              extras,
              firstSuggested,
            )
          if (profile == first) firstSuggested = suggested
          writeCoverage(
            profileDir,
            captures,
            profile.name,
            coverageNotes[profile].orEmpty(),
            depthReports[profile],
          )
        }
      }
    } finally {
      currentProfile = null
      explored = null
      try {
        host.restore(rule)
      } finally {
        proxy.close()
      }
    }
    return result
  }

  /**
   * Explores the interaction states of [seam] using BFS up to [maxDepth] levels with novelty
   * pruning, outside a capture. It sets up what [capture] sets up around its own exploration: the
   * same preconditions, a [RefusingProxy] that refuses every network connection, and paused frames;
   * it restores the host's time zone and frame pacing afterwards.
   */
  fun explore(
    seam: VerifierSeam,
    strict: Boolean = false,
    maxDepth: Int = TraceExplorer.DEFAULT_MAX_DEPTH,
    repsPerGroup: Int = TraceExplorer.DEFAULT_REPS_PER_GROUP,
  ): ExplorationResult {
    VerifierConfigFile.install()
    check(ViewCapture.windowsAtRequestedSize()) {
      "Run the capture with -D${ViewCapture.REQUESTED_WINDOW_SIZE_PROPERTY}=true"
    }
    graphicsError()?.let { error(it) }
    // Validate up front that no two input cases share a name.
    val unusedCases = InputCase.byName(seam.inputCases())
    val host = HostState.save(rule)
    val proxy = RefusingProxy.start()
    try {
      ShadowChoreographer.setPaused(true)
      return exploreInCapture(seam, strict, maxDepth, repsPerGroup)
    } finally {
      try {
        host.restore(rule)
      } finally {
        proxy.close()
      }
    }
  }

  /**
   * Explores [seam] inside [capture], which has set up the environment: a second [RefusingProxy]
   * would replace the capture's as [RefusingProxy.installed] and clear it when closed.
   */
  private fun exploreInCapture(
    seam: VerifierSeam,
    strict: Boolean,
    maxDepth: Int = TraceExplorer.DEFAULT_MAX_DEPTH,
    repsPerGroup: Int = TraceExplorer.DEFAULT_REPS_PER_GROUP,
  ): ExplorationResult =
    TraceExplorer.explore(
      seam = seam,
      capture = this,
      strict = strict,
      maxDepth = maxDepth,
      repsPerGroup = repsPerGroup,
    )

  /**
   * The warnings of the facts that differed between the two legacy replays of [captures] (
   * [LegacyReplays.warnings]), or none when the capture made no second replay.
   */
  private fun replayWarnings(captures: ProfileCaptures): List<String> =
    captures.nondeterminism?.let { LegacyReplays.warnings(it) }.orEmpty()

  /**
   * Writes the trace coverage report of [captures] (docs/trace_coverage.md) into [profileDir],
   * after the warnings of the facts that differed between the two legacy replays ([replayWarnings]
   * ), so that a developer sees them instead of only their mask in the diff. The report never fails
   * a capture: an error of the analysis is written to `coverage.txt` instead.
   */
  private fun writeCoverage(
    profileDir: File,
    captures: ProfileCaptures,
    profileName: String,
    notes: List<String> = emptyList(),
    depthPolicy: DepthPolicyReport? = null,
  ) {
    val text =
      try {
        val coverage =
          TraceCoverage.analyze(
              captures,
              capdir = profileDir.parentFile?.name.orEmpty(),
              profileName = profileName,
              notes = notes,
            )
            .copy(depthPolicy = depthPolicy)
        File(profileDir, TraceCoverage.COVERAGE_JSON_FILE).writeText(coverage.toJson())
        coverage.summary()
      } catch (e: Exception) {
        "coverage unavailable: ${e.javaClass.name}: ${e.message}\n"
      }
    val warnings = replayWarnings(captures).joinToString("") { "$it\n" }
    File(profileDir, TraceCoverage.COVERAGE_TEXT_FILE).writeText(warnings + text)
  }

  /** Whether a capture of [seam] explores (rather than replays) its auto traces. */
  private fun exploring(seam: VerifierSeam): Boolean =
    seam.autoTraces && System.getProperty(AUTOTRACES_PROPERTY).orEmpty() == EXPLORE

  /**
   * The captures of one profile, the shard to write them as ([CaptureFiles.write]; `null` for the
   * whole suite), and the names of the whole suite in order, hand-written and auto traces, so that
   * a shard merge knows every trace.
   */
  private class ProfileRun(
    val captures: ProfileCaptures,
    val shard: TraceShard?,
    val suiteTraceNames: List<String>,
  )

  /**
   * The hand-written traces of [seam] as they run under [profile] ([UiTrace.on]): a trace limited
   * to its first steps there ([UiTrace.stepsOn]) runs only those, in the legacy and in the migrated
   * capture alike, and one limited to none is left out.
   */
  private fun handTraces(seam: VerifierSeam, profile: DisplayProfile): List<UiTrace> {
    val out = ArrayList<UiTrace>()
    for (trace in seam.traces()) trace.on(profile.name)?.let { out.add(it) }
    return out
  }

  /**
   * Captures one profile. The replays of the legacy rerun and of the migrated app shard the
   * combined list of hand-written and auto traces. An explore capture explores once, in shard 0,
   * over the whole suite; when it is sharded with a run token ([PARALLEL_RUN_PROPERTY]), every
   * shard replays its part of the synthesized traces and shard 0 merges the parts and writes the
   * unsharded files ([ParallelExplore]); without one, shard 0 replays them all and the other shards
   * skip the profile. Returns `null` in the other shards of a sharded explore capture, whose
   * replays shard 0 wrote.
   */
  private fun captureProfile(
    seam: VerifierSeam,
    dir: File,
    profile: DisplayProfile,
    strict: Boolean,
    shard: TraceShard? = null,
    extras: CaptureExtras = CaptureExtras.NONE,
  ): ProfileRun? {
    val factory = { scenario(seam) }
    val screenRun =
      TraceRunner.run(
        SCREEN,
        emptyList(),
        seam.adapters(),
        clock,
        framePending = ::framePending,
        excluded = seam.excludedClasses(),
        strict = strict,
        extras = extras,
        imageCandidates = seam.imageCandidates(),
        awaitIdle = seam::awaitIdle,
        scenarioFactory = factory,
      )
    val screen = screenRun.initial
    val screenOpeningException = screenRun.openingException
    if (profile.screenOnly) {
      return ProfileRun(
        ProfileCaptures(screen, emptyList(), screenOpeningException = screenOpeningException),
        shard = null,
        suiteTraceNames = emptyList(),
      )
    }
    val rootHash = ScreenAnalysis(screen).abstractState().hash
    val handTraces = handTraces(seam, profile)
    val shots = screenshotSink(File(dir, profile.name), extras, shard)
    if (!seam.autoTraces) {
      val suite = runSuite(seam, handTraces, strict, shard, extras, factory, shots)
      return ProfileRun(
        ProfileCaptures(
          screen,
          suite.traces,
          suite.pruned,
          screenOpeningException = screenOpeningException,
        ),
        shard,
        handTraces.map { it.name },
      )
    }
    val profileDir = File(dir, profile.name)
    val baselineDir =
      System.getProperty(BASELINE_DIRECTORY_PROPERTY)?.takeIf { it.isNotEmpty() }?.let { File(it) }
    if (System.getProperty(AUTOTRACES_PROPERTY).orEmpty() != EXPLORE) {
      // Replay: the traces explored on the legacy app, from the baseline directory, or else from
      // this capture directory (a rerun of the legacy capture), where the root hash must match.
      val baselineTraceFile =
        File(File(baselineDir ?: dir, profile.name), AutoTracesJson.AUTOTRACES_FILE)
      check(baselineTraceFile.isFile) {
        "autoTraces requires baseline traces from a legacy capture. Expected persisted traces at" +
          " ${baselineTraceFile.path}. Run the legacy capture with" +
          " -D$AUTOTRACES_PROPERTY=$EXPLORE first, and capture the migrated app with" +
          " -D$BASELINE_DIRECTORY_PROPERTY=<dir>."
      }
      val expectedHash = if (baselineDir != null) null else rootHash
      val auto =
        AutoTracesJson.read(baselineTraceFile.readText(), expectedRootHash = expectedHash).traces
      val all = handTraces + auto
      val suite = runSuite(seam, all, strict, shard, extras, factory, shots)
      val captures =
        ProfileCaptures(
          screen,
          suite.traces,
          suite.pruned,
          screenOpeningException = screenOpeningException,
        )
      return ProfileRun(captures, shard, all.map { it.name })
    }
    check(baselineDir == null) {
      "Cannot explore with -D$AUTOTRACES_PROPERTY=$EXPLORE when a baseline directory is specified" +
        " ($baselineDir)."
    }
    val parallel = parallelExplore(profileDir, shard)
    val reuse = explored
    if (reuse != null && System.getProperty(EXPLORE_EVERY_PROFILE_PROPERTY) != "true") {
      return replayExplored(
        seam,
        profileDir,
        profile,
        reuse,
        screen,
        screenOpeningException,
        rootHash,
        strict,
        extras,
        factory,
        shots,
        shard,
        parallel,
      )
    }
    if (parallel != null && shard != null && shard.index != 0) {
      // Shard 0 explores; this shard replays its part of the synthesized traces.
      val plan = parallel.awaitPlan()
      replayPart(EXPLORE, seam, handTraces, plan, strict, shard, extras, factory, shots, parallel)
      val popupNames = parallel.awaitDone(EXPLORE)
      val kept =
        AutoTracesJson.read(File(profileDir, AutoTracesJson.AUTOTRACES_FILE).readText()).traces
      if (explored == null) {
        explored = Explored(profile, kept, null, plan.expected, plan.editTags, popupNames)
      }
      return null
    }
    val t0 = monotonicMillis()
    val exploration = exploreInCapture(seam, strict)
    val t1 = monotonicMillis()
    val notes = mutableListOf<String>()
    exploration.budgetExhausted?.let {
      notes.add("exploration stopped early ($it): the auto traces cover only what was explored")
    }
    val cases = caseTraces(seam, strict, extras)
    // The hand-written and input-case traces count toward the trace cap of the depth policy.
    val options = SynthesisOptions.of(seam).copy(reservedTraces = handTraces.size + cases.size)
    val synthesized = TraceSynthesizer.cover(exploration, options = options)
    synthesized.pathCoverage?.let { notes.addAll(it.summaryLines()) }
    if (notes.isNotEmpty()) coverageNotes[profile] = notes
    val generated = synthesized.chained + cases
    val plan = ParallelExplore.Plan(generated, synthesized.expected, exploration.editTags)
    val runWithScreenshots = { delta: List<UiTrace> ->
      runSuite(seam, delta, strict, extras = extras, factory = factory, screenshots = shots).traces
    }
    val replayForNondeterminism = { delta: List<UiTrace> ->
      runSuite(seam, delta, strict, extras = extras, factory = factory).traces
    }
    val settled: AutoSuiteResult
    val nondeterminism: LegacyNondeterminism
    val t2: Long
    val t3: Long
    if (parallel != null && shard != null) {
      // Every shard replays its part of the traces twice; this shard merges the parts.
      parallel.writePlan(plan)
      replayPart(EXPLORE, seam, handTraces, plan, strict, shard, extras, factory, shots, parallel)
      t2 = monotonicMillis()
      val merged =
        ParallelExplore.merge(
          parallel.awaitParts(EXPLORE),
          (handTraces + generated).map { it.name },
        )
      parallel.removeParts(EXPLORE)
      settled = settleAutoSuite(handTraces, plan, merged.traces, shots, runWithScreenshots)
      nondeterminism = filterNondeterminism(settled, merged.nondeterminism, replayForNondeterminism)
      t3 = monotonicMillis()
    } else {
      val first = runWithScreenshots(handTraces + generated)
      settled = settleAutoSuite(handTraces, plan, first, shots, runWithScreenshots)
      t2 = monotonicMillis()
      // The baseline is this replay of the synthesized traces, not the exploration's probes. A
      // second replay shows what the legacy app does not reproduce itself (database ids, random
      // tokens): the diff does not hold those against the migrated app (LegacyNondeterminism).
      val second = replayForNondeterminism(handTraces + settled.keptAuto)
      t3 = monotonicMillis()
      nondeterminism = LegacyReplays.compare(settled.baseline, second)
    }
    val popupNames = LinkedHashSet<String>()
    for (trace in settled.baseline) {
      if (opensSecondaryWindow(trace)) popupNames.add(trace.name)
    }
    val handNames = handTraces.map { it.name }.toSet()
    val keptAuto =
      if (profile.popupTracesOnly) {
        settled.keptAuto.filter { it.name in popupNames }
      } else {
        settled.keptAuto
      }
    val baseline =
      if (profile.popupTracesOnly) {
        settled.baseline.filter { it.name in handNames || it.name in popupNames }
      } else {
        settled.baseline
      }
    val validations =
      if (profile.popupTracesOnly) {
        settled.validations.filter { it.name in handNames || it.name in popupNames }
      } else {
        settled.validations
      }
    val suitePruned = settled.pruned
    if (profile.popupTracesOnly) {
      notes.add(
        "popup-only explore kept ${keptAuto.size} of ${settled.keptAuto.size} auto traces"
      )
      coverageNotes[profile] = notes
    }
    profileDir.mkdirs()
    // Wall times of the phases, apart from the deterministic reports: the second replay is the cost
    // of the nondeterminism check, once per legacy baseline.
    val timings =
      "{\"exploreMs\": ${t1 - t0}, \"replay1Ms\": ${t2 - t1}, \"replay2Ms\": ${t3 - t2}}\n"
    File(profileDir, TIMINGS_FILE).writeText(timings)
    logger.info("ui_verification ${profile.name} timings: $timings")
    File(profileDir, AutoTracesJson.AUTOTRACES_FILE)
      .writeText(AutoTracesJson.write(keptAuto, rootHash = rootHash))
    File(profileDir, AutoTracesJson.AUTOTRACES_TREE_FILE)
      .writeText(AutoTracesJson.write(synthesized.tree, rootHash = rootHash))
    File(profileDir, AutoTracesJson.EXPLORATION_FILE)
      .writeText(AutoTracesJson.writeExploration(exploration, synthesized, validations))
    if (!profile.popupTracesOnly) {
      synthesized.depthPlan?.let {
        depthReports[profile] = it.evaluate(baseline, validations, (handTraces + keptAuto).size)
      }
    }
    if (explored == null) {
      explored =
        Explored(
          profile,
          settled.keptAuto,
          synthesized.depthPlan,
          synthesized.expected,
          exploration.editTags,
          popupNames,
        )
    }
    parallel?.writeDone(EXPLORE, popupNames)
    return ProfileRun(
      ProfileCaptures(
        screen,
        baseline,
        suitePruned,
        nondeterminism,
        screenOpeningException = screenOpeningException,
      ),
      shard = null,
      suiteTraceNames = (handTraces + keptAuto).map { it.name },
    )
  }

  /**
   * The traces of an explore capture that are not kept: those whose replay did not resolve every
   * step the exploration predicted ([validations]), and the case traces whose step does not resolve
   * on the legacy app, which test nothing.
   */
  private fun dropped(validations: List<TraceValidation>, traces: List<TraceCapture>): Set<String> {
    val dropped = LinkedHashSet<String>()
    for (v in validations) {
      if (!v.kept) dropped.add(v.name)
    }
    for (t in traces) {
      if (!t.name.startsWith(CASE_TRACE_PREFIX)) continue
      if (t.openingException != null) dropped.add(t.name)
      for (step in t.steps) {
        if (!step.targetResolved) dropped.add(t.name)
      }
    }
    return dropped
  }

  /**
   * [run] with the gesture probes of [profile] ([GESTURE_PROBES_PROPERTY], [GestureProbes]) after
   * its traces. The legacy capture (no baseline directory) derives them from its own traces, drops
   * those that test nothing ([GestureProbes.untested]), and writes the rest to
   * `<profile>/probes.json`; an explore capture replays them a second time for its nondeterminism,
   * as its other traces. The migrated capture replays `<baseline>/<profile>/probes.json`, and says
   * so when there is none.
   */
  private fun withProbes(
    seam: VerifierSeam,
    dir: File,
    profile: DisplayProfile,
    run: ProfileRun,
    strict: Boolean,
    extras: CaptureExtras,
  ): ProfileRun {
    val t0 = monotonicMillis()
    val profileDir = File(dir, profile.name)
    val factory = { scenario(seam) }
    val shots = if (extras.screenshots) PngScreenshots(profileDir) else null
    val baselineDir =
      System.getProperty(BASELINE_DIRECTORY_PROPERTY)?.takeIf { it.isNotEmpty() }?.let { File(it) }
    val probes: List<UiTrace>
    val captured: List<TraceCapture>
    val prunedProbes: List<String>
    var nondeterminism = run.captures.nondeterminism
    var dropped = 0
    if (baselineDir != null) {
      val file = File(File(baselineDir, profile.name), GestureProbes.FILE)
      if (!file.isFile) {
        val note =
          "gesture probes: -D$GESTURE_PROBES_PROPERTY=true, but the legacy capture has no" +
            " ${file.path}; no probe replayed (capture the legacy app with the property too)"
        logger.warning("ui_verification ${profile.name} $note")
        coverageNotes[profile] = coverageNotes[profile].orEmpty() + note
        return run
      }
      probes = AutoTracesJson.read(file.readText()).traces
      val suite =
        runSuite(seam, probes, strict, extras = extras, factory = factory, screenshots = shots)
      captured = suite.traces
      prunedProbes = suite.pruned
    } else {
      val remaining = ArrayList(GestureProbes.derive(run.captures.traces))
      val capturedByName = LinkedHashMap<String, TraceCapture>()
      var toRun = unprunedSplit(remaining).first
      while (true) {
        if (toRun.isNotEmpty()) {
          val ran =
            runSuite(seam, toRun, strict, extras = extras, factory = factory, screenshots = shots)
          for (c in ran.traces) capturedByName[c.name] = c
        }
        val untested = GestureProbes.untested(remaining, capturedByName.values.toList())
        if (untested.isEmpty()) break
        dropped += untested.size
        for (name in untested) {
          capturedByName.remove(name)
          shots?.discardTrace(name)
        }
        remaining.removeAll { it.name in untested }
        toRun = unprunedSplit(remaining).first.filter { it.name !in capturedByName }
      }
      probes = remaining
      val (keptProbes, prunedNames) = unprunedSplit(probes)
      captured = keptProbes.map { capturedByName.getValue(it.name) }
      prunedProbes = prunedNames
      if (nondeterminism != null) {
        // An explore capture checks its baseline with a second replay; the probes are part of it.
        val second = runSuite(seam, probes, strict, extras = extras, factory = factory)
        val varying = LegacyReplays.compare(captured, second.traces)
        nondeterminism =
          LegacyNondeterminism(
            nondeterminism.facts + varying.facts,
            nondeterminism.screens + varying.screens,
          )
      }
      profileDir.mkdirs()
      File(profileDir, GestureProbes.FILE).writeText(AutoTracesJson.write(probes))
    }
    var steps = 0
    for (probe in probes) steps += probe.actions.size
    val line =
      "gesture probes: ${probes.size} extra traces, $steps extra steps" +
        (if (dropped > 0) ", $dropped dropped (they test nothing on the legacy app)" else "") +
        ", ${monotonicMillis() - t0} ms"
    logger.info("ui_verification ${profile.name} $line")
    profileDir.mkdirs()
    File(profileDir, GestureProbes.SUMMARY_FILE).writeText(line + "\n")
    val captures =
      run.captures.copy(
        traces = run.captures.traces + captured,
        pruned = run.captures.pruned + prunedProbes,
        nondeterminism = nondeterminism,
      )
    return ProfileRun(captures, run.shard, run.suiteTraceNames + probes.map { it.name })
  }

  /**
   * The files the shards of this explore capture share, or `null` when it is not sharded or has no
   * run token ([PARALLEL_RUN_PROPERTY]); shard 0 then explores and replays alone.
   */
  private fun parallelExplore(profileDir: File, shard: TraceShard?): ParallelExplore? {
    if (shard == null || shard.total <= 1) return null
    val token = parallelRun() ?: return null
    return ParallelExplore(profileDir, shard, token)
  }

  /**
   * Replays this shard's part of the hand-written and synthesized traces of [plan] twice, for the
   * baseline and its nondeterminism, as the serial explore capture replays all of them, and writes
   * the part. Only the first replay takes screenshots ([shots]), as in a serial capture.
   */
  private fun replayPart(
    phase: String,
    seam: VerifierSeam,
    handTraces: List<UiTrace>,
    plan: ParallelExplore.Plan,
    strict: Boolean,
    shard: TraceShard,
    extras: CaptureExtras,
    factory: () -> TraceScenario,
    shots: PngScreenshots?,
    parallel: ParallelExplore,
  ) {
    val all = handTraces + plan.generated
    val suite = runSuite(seam, all, strict, shard, extras, factory, shots)
    val validations = AutoTraceValidation.check(suite.traces, plan.expected, plan.editTags)
    val dropped = dropped(validations, suite.traces)
    for (name in dropped) shots?.discardTrace(name)
    val baseline = suite.traces.filter { it.name !in dropped }
    val byName = all.associateBy { it.name }
    // Each trace starts from a fresh launch, so replaying a trace again alone is replaying it again
    // within the whole suite (LegacyReplays compares trace by trace).
    val again = baseline.mapNotNull { byName[it.name] }
    val second = runSuite(seam, again, strict, shard = null, extras = extras, factory = factory)
    val nondeterminism = LegacyReplays.compare(baseline, second.traces)
    parallel.writePart(phase, ParallelExplore.Part(suite.traces, validations, nondeterminism))
  }

  private class SuggestedCheckState(
    val rawPlan: DepthPlan,
    val initialNames: List<String>,
    val keptByName: Map<String, UiTrace>,
  )

  /**
   * The coverage exploration of a seam whose traces are all hand-written (
   * [COVERAGE_EXPLORE_PROPERTY]): reports [score] (of the seam's traces under [profile], against
   * [exploration] of the first profile) and, for the [first] profile, writes the exploration and
   * the traces the depth policy still needs, each cut before its first step that does not run on
   * one of [profiles] ([checkSuggested]).
   */
  private fun coverageExplore(
    seam: VerifierSeam,
    profileDir: File,
    profile: DisplayProfile,
    exploration: ExplorationResult,
    score: HandScore,
    first: Boolean,
    profiles: List<DisplayProfile>,
    strict: Boolean,
    extras: CaptureExtras,
    firstSuggested: SuggestedCheckState? = null,
  ): SuggestedCheckState? {
    val handTraces = seam.traces()
    val names = handTraces.map { it.name }
    val edgeSoFar = names.count { it.startsWith(SuggestedTraces.EDGE_PREFIX) }
    val options = SynthesisOptions.of(seam)
    val cap = options.depthTraceCap()
    val plan =
      DepthCoverage.plan(
        exploration,
        reservedTraces = handTraces.size,
        cap = cap,
        already = score,
        edgeTracesSoFar = edgeSoFar,
        edgeTopUp = options.depthEdgeTopUp(),
      )
    val rawPlan = firstSuggested?.rawPlan ?: plan
    val cappedBeforeCut = rawPlan.plannedD3 < rawPlan.d3.size
    val cappedD4BeforeCut = rawPlan.plannedD4 < DepthCoverage.d4Required(rawPlan.d4.size)
    var effectivePlan = plan
    var suggestedState: SuggestedCheckState? = null
    var file: String? = null
    if (first) {
      val steps = DepthCoverage.edgesOf(exploration)
      val depthCount = plan.steps.size - plan.edgeTraceIndices.size
      val depthNames =
        SuggestedTraces.names(
          SuggestedTraces.DEPTH_PREFIX,
          depthCount,
          names,
          exclude = SuggestedTraces.EDGE_PREFIX,
        )
      val edgeNames =
        SuggestedTraces.names(SuggestedTraces.EDGE_PREFIX, plan.edgeTraceIndices.size, names)
      val initialNames = ArrayList<String>(plan.steps.size)
      val traces = mutableListOf<UiTrace>()
      var d = 0
      var e = 0
      for ((k, st) in plan.steps.withIndex()) {
        val name = if (k in plan.edgeTraceIndices) edgeNames[e++] else depthNames[d++]
        initialNames.add(name)
        traces.add(UiTrace(name, st.map { steps[it].action }))
      }
      profileDir.mkdirs()
      val checkLines = mutableListOf<String>()
      if (System.getProperty(CHECK_SUGGESTED_PROPERTY) != "false" && traces.isNotEmpty()) {
        val check = checkSuggested(seam, traces, profiles, strict, extras)
        val keptByName = check.kept.associateBy { it.name }
        val keptLengths = initialNames.map { keptByName[it]?.actions?.size ?: 0 }
        effectivePlan =
          DepthCoverage.trimPlan(plan, exploration, already = score, keptLengths = keptLengths)
        suggestedState = SuggestedCheckState(plan, initialNames, keptByName)
        traces.clear()
        traces.addAll(check.kept)
        val line =
          "replay check on ${profiles.joinToString(", ") { it.name }}: ${check.cuts.size} traces" +
            " cut, ${check.droppedSteps} steps dropped, ${check.limitedSteps} steps not run on" +
            " other profiles (UNRESOLVED, AMBIGUOUS, or not performed)"
        checkLines.add(line)
        checkLines.addAll(check.cuts)
        coverageNotes[profile] = coverageNotes[profile].orEmpty() + checkLines
        File(profileDir, SUGGESTED_CHECK_FILE)
          .writeText(checkLines.joinToString("\n", postfix = "\n"))
      }
      val expected = LinkedHashMap<String, List<String>>()
      val comments = LinkedHashMap<String, String>()
      for ((k, trace) in traces.withIndex()) {
        val st = effectivePlan.steps[k]
        expected[trace.name] = st.map { DepthCoverage.expectedOf(steps[it]) }
        val prefix = if (k in effectivePlan.edgeTraceIndices) "state transitions: " else "pairs: "
        comments[trace.name] = prefix + st.joinToString(" > ") { steps[it].label }.take(200)
      }
      val summary =
        mutableListOf(
          "${handTraces.size} hand-written traces; ${traces.size} suggested within the cap of" +
            " $cap (depth<=3 ${effectivePlan.plannedD3}/${effectivePlan.d3.size}, depth<=4" +
            " ${effectivePlan.plannedD4}/${effectivePlan.d4.size} with them)"
        )
      summary.addAll(checkLines)
      File(profileDir, SuggestedTraces.FILE)
        .writeText(SuggestedTraces.kotlin(traces, comments, summary))
      val synthesized =
        SynthesizedTraceResult(traces, emptyList(), expected, depthPlan = effectivePlan)
      File(profileDir, COVERAGE_EXPLORATION_FILE)
        .writeText(AutoTracesJson.writeExploration(exploration, synthesized, emptyList()))
      file = "${profile.name}/${SuggestedTraces.FILE}"
    }
    if (!first && firstSuggested != null) {
      val keptLengths =
        firstSuggested.initialNames.map { name ->
          val trace = firstSuggested.keptByName[name]
          if (trace == null) 0 else (trace.stepsOn[profile.name] ?: trace.actions.size)
        }
      effectivePlan =
        DepthCoverage.trimPlan(
          firstSuggested.rawPlan,
          exploration,
          already = score,
          keptLengths = keptLengths,
        )
    }
    depthReports[profile] =
      effectivePlan.evaluateHand(score, names, file, cappedBeforeCut, cappedD4BeforeCut)
    return suggestedState
  }

  /**
   * Replays the suggested [traces] once on each of [profiles] and finds each one's first step that
   * did not run as planned there ([SuggestedTraceCheck]). On the first profile, where the traces
   * were planned, a trace is cut before that step; every other profile replays the traces as the
   * first profile kept them, and limits a trace to the steps before that step there (
   * [UiTrace.stepsOn]), so that what runs on the first profile does not depend on the others. The
   * qualifiers are set back to the first profile's afterwards.
   */
  internal fun checkSuggested(
    seam: VerifierSeam,
    traces: List<UiTrace>,
    profiles: List<DisplayProfile>,
    strict: Boolean,
    extras: CaptureExtras,
  ): SuggestedTraceCheck.Result {
    val activeProfiles = profiles.filter { !it.screenOnly }
    if (activeProfiles.isEmpty()) {
      return SuggestedTraceCheck.Result(traces, emptyList(), 0, 0)
    }
    var kept = traces
    val cuts = ArrayList<String>()
    var dropped = 0
    var limited = 0
    val previousProfile = currentProfile
    try {
      for ((index, profile) in activeProfiles.withIndex()) {
        if (kept.isEmpty()) break
        RuntimeEnvironment.setQualifiers(profile.qualifiers)
        RuntimeEnvironment.setFontScale(profile.fontScale)
        currentProfile = profile
        // The steps of every trace, whatever another profile limits: runSuite ignores stepsOn.
        val run = runSuite(seam, kept, strict, extras = extras, factory = { scenario(seam) })
        val result =
          if (index == 0) {
            SuggestedTraceCheck.cut(kept, run.traces, profile.name)
          } else {
            SuggestedTraceCheck.limit(kept, run.traces, profile.name)
          }
        kept = result.kept
        cuts.addAll(result.cuts)
        dropped += result.droppedSteps
        limited += result.limitedSteps
      }
    } finally {
      currentProfile = previousProfile
      val first = activeProfiles.first()
      RuntimeEnvironment.setQualifiers(first.qualifiers)
      RuntimeEnvironment.setFontScale(first.fontScale)
    }
    return SuggestedTraceCheck.Result(kept, cuts, dropped, limited)
  }

  /**
   * The legacy baseline of [profile] in an explore capture whose auto traces were explored on
   * another profile ([reuse]): the traces target controls by identity (text, description, hint,
   * role), not by position, so they are replayed here, validated, and replayed a second time for
   * nondeterminism, as on the explored profile. An auto trace whose step does not resolve on this
   * profile's legacy screen tests nothing here and is dropped from this profile's baseline (and
   * noted in its coverage report); a scroll whose content fits here does not apply
   * (`TargetResolution.NOT_APPLICABLE`) and the trace goes on. The coverage of this profile (from
   * its own screens) lists what it shows that no trace exercises.
   */
  private fun replayExplored(
    seam: VerifierSeam,
    profileDir: File,
    profile: DisplayProfile,
    reuse: Explored,
    screen: CaptureResult,
    screenOpeningException: String?,
    rootHash: String,
    strict: Boolean,
    extras: CaptureExtras,
    factory: () -> TraceScenario,
    shots: PngScreenshots?,
    shard: TraceShard? = null,
    parallel: ParallelExplore? = null,
  ): ProfileRun? {
    val handTraces = handTraces(seam, profile)
    val replayedAuto =
      if (profile.popupTracesOnly) {
        reuse.traces.filter { it.name in reuse.popupTraceNames }
      } else {
        reuse.traces
      }
    val all = handTraces + replayedAuto
    val plan = ParallelExplore.Plan(replayedAuto, reuse.expected, reuse.editTags)
    val runWithScreenshots = { delta: List<UiTrace> ->
      runSuite(seam, delta, strict, extras = extras, factory = factory, screenshots = shots).traces
    }
    val replayForNondeterminism = { delta: List<UiTrace> ->
      runSuite(seam, delta, strict, extras = extras, factory = factory).traces
    }
    val t0 = monotonicMillis()
    val settled: AutoSuiteResult
    val nondeterminism: LegacyNondeterminism
    val t1: Long
    val t2: Long
    if (parallel != null && shard != null) {
      replayPart(REPLAY, seam, handTraces, plan, strict, shard, extras, factory, shots, parallel)
      if (shard.index != 0) {
        parallel.awaitDone(REPLAY)
        return null
      }
      t1 = monotonicMillis()
      val merged = ParallelExplore.merge(parallel.awaitParts(REPLAY), all.map { it.name })
      parallel.removeParts(REPLAY)
      settled = settleAutoSuite(handTraces, plan, merged.traces, shots, runWithScreenshots)
      nondeterminism = filterNondeterminism(settled, merged.nondeterminism, replayForNondeterminism)
      t2 = monotonicMillis()
    } else {
      val first = runWithScreenshots(all)
      settled = settleAutoSuite(handTraces, plan, first, shots, runWithScreenshots)
      t1 = monotonicMillis()
      val second = replayForNondeterminism(handTraces + settled.keptAuto)
      t2 = monotonicMillis()
      nondeterminism = LegacyReplays.compare(settled.baseline, second)
    }
    val keptSuite = handTraces + settled.keptAuto
    if (!profile.popupTracesOnly) {
      reuse.depthPlan?.let {
        // The plan of the explored profile, checked against this profile's replay of its traces.
        depthReports[profile] = it.evaluate(settled.baseline, settled.validations, keptSuite.size)
      }
    }
    profileDir.mkdirs()
    val timings =
      "{\"exploreMs\": 0, \"replay1Ms\": ${t1 - t0}, \"replay2Ms\": ${t2 - t1}," +
        " \"exploredOn\": \"${reuse.profile.name}\"}\n"
    File(profileDir, TIMINGS_FILE).writeText(timings)
    logger.info("ui_verification ${profile.name} timings: $timings")
    File(profileDir, AutoTracesJson.AUTOTRACES_FILE)
      .writeText(AutoTracesJson.write(settled.keptAuto, rootHash = rootHash))
    // The exploration files of an earlier capture of this profile describe traces it no longer has.
    File(profileDir, AutoTracesJson.AUTOTRACES_TREE_FILE).delete()
    File(profileDir, AutoTracesJson.EXPLORATION_FILE).delete()
    val replayNotes =
      mutableListOf(
        if (profile.popupTracesOnly) {
          "popup-only replay of ${replayedAuto.size} of ${reuse.traces.size} auto traces explored" +
            " on ${reuse.profile.name}"
        } else {
          "auto traces explored on ${reuse.profile.name} and replayed here" +
            " (-D$EXPLORE_EVERY_PROFILE_PROPERTY=true explores every profile)"
        }
      )
    if (settled.droppedAuto.isNotEmpty()) {
      replayNotes.add(
        "${settled.droppedAuto.size} auto trace(s) from ${reuse.profile.name} did not resolve on" +
          " ${profile.name} and were dropped: ${settled.droppedAuto.joinToString(", ")}"
      )
    }
    coverageNotes[profile] = replayNotes
    parallel?.writeDone(REPLAY)
    return ProfileRun(
      ProfileCaptures(
        screen,
        settled.baseline,
        settled.pruned,
        nondeterminism,
        screenOpeningException = screenOpeningException,
      ),
      shard = null,
      suiteTraceNames = keptSuite.map { it.name },
    )
  }

  private class AutoSuiteResult(
    val keptAuto: List<UiTrace>,
    val droppedAuto: List<String>,
    val baseline: List<TraceCapture>,
    val pruned: List<String>,
    val validations: List<TraceValidation>,
    val newlyRan: List<UiTrace>,
  )

  private fun settleAutoSuite(
    handTraces: List<UiTrace>,
    plan: ParallelExplore.Plan,
    initialTraces: List<TraceCapture>,
    shots: PngScreenshots?,
    runDelta: (List<UiTrace>) -> List<TraceCapture>,
  ): AutoSuiteResult {
    val captured = initialTraces.associateByTo(LinkedHashMap()) { it.name }
    val valsByName = LinkedHashMap<String, TraceValidation>()
    val droppedSet = LinkedHashSet<String>()
    val newlyRanNames = LinkedHashSet<String>()
    var batch = initialTraces
    while (true) {
      val vals = AutoTraceValidation.check(batch, plan.expected, plan.editTags)
      for (v in vals) valsByName[v.name] = v
      for (name in dropped(vals, batch)) {
        if (droppedSet.add(name)) {
          captured.remove(name)
          newlyRanNames.remove(name)
          shots?.discardTrace(name)
        }
      }
      val keptAuto = plan.generated.filter { it.name !in droppedSet }
      val (unpruned, pruned) = unprunedSplit(handTraces + keptAuto)
      val delta = unpruned.filter { it.name !in captured }
      if (delta.isEmpty()) {
        return AutoSuiteResult(
          keptAuto = keptAuto,
          droppedAuto = plan.generated.map { it.name }.filter { it in droppedSet },
          baseline = unpruned.map { captured.getValue(it.name) },
          pruned = pruned,
          validations = plan.generated.mapNotNull { valsByName[it.name] },
          newlyRan = unpruned.filter { it.name in newlyRanNames },
        )
      }
      batch = runDelta(delta)
      for (c in batch) {
        captured[c.name] = c
        newlyRanNames.add(c.name)
      }
    }
  }

  private fun filterNondeterminism(
    settled: AutoSuiteResult,
    merged: LegacyNondeterminism,
    replayForNondeterminism: (List<UiTrace>) -> List<TraceCapture>,
  ): LegacyNondeterminism {
    val keptNames = settled.baseline.map { it.name }.toSet()
    val base =
      LegacyNondeterminism(
        merged.facts.filter { it.trace in keptNames },
        merged.screens.filter { it.trace in keptNames },
      )
    if (settled.newlyRan.isEmpty()) return base
    val byName = settled.baseline.associateBy { it.name }
    val extraNd =
      LegacyReplays.compare(
        settled.newlyRan.map { byName.getValue(it.name) },
        replayForNondeterminism(settled.newlyRan),
      )
    return ParallelExplore.merge(
        listOf(
          ParallelExplore.Part(emptyList(), emptyList(), base),
          ParallelExplore.Part(emptyList(), emptyList(), extraNd),
        ),
        settled.baseline.map { it.name },
      )
      .nondeterminism
  }

  private fun unprunedSplit(traces: List<UiTrace>): Pair<List<UiTrace>, List<String>> {
    val kept =
      TracePrefixCheck.unprunedIndices(traces.map { it.actions }, traces.map { caseNameOf(it) })
    val unpruned = ArrayList<UiTrace>(kept.size)
    val pruned = ArrayList<String>(traces.size - kept.size)
    for ((index, trace) in traces.withIndex()) {
      if (index in kept) unpruned.add(trace) else pruned.add(trace.name)
    }
    return Pair(unpruned, pruned)
  }

  private fun runSuite(
    seam: VerifierSeam,
    traces: List<UiTrace>,
    strict: Boolean,
    shard: TraceShard? = null,
    extras: CaptureExtras = CaptureExtras.NONE,
    factory: () -> TraceScenario,
    screenshots: ScreenshotSink? = null,
  ): TraceSuiteRun {
    val cases = InputCase.byName(seam.inputCases())
    val names = HashSet<String>()
    for (trace in traces) {
      require(names.add(trace.name)) { "Two traces are named ${trace.name}" }
      val caseName = caseNameOf(trace)
      if (caseName != null) {
        require(caseName in cases) {
          "Trace ${trace.name} requires input case '$caseName', which is not declared by" +
            " inputCases() (declared: ${cases.keys.joinToString(", ").ifEmpty { "none" }})"
        }
      }
    }
    val (unprunedTraces, pruned) = unprunedSplit(traces)
    val tracesToRun =
      if (shard != null) {
        val shardList = ArrayList<UiTrace>()
        for ((index, trace) in unprunedTraces.withIndex()) {
          if (index % shard.total == shard.index) {
            shardList.add(trace)
          }
        }
        shardList
      } else {
        unprunedTraces
      }
    val executedTraces = ArrayList<TraceCapture>(tracesToRun.size)
    for (trace in tracesToRun) {
      val caseName = caseNameOf(trace)
      // The trace of an input case (or a gesture probe derived from one) opens the screen after
      // the case's own seed.
      val seed = if (caseName == null) null else cases.getValue(caseName).seed
      // `{ -> ... }` is a lambda without parameters; without the arrow, `else { ... }` would be a
      // block that opens the scenario at once.
      val traceFactory = if (seed == null) factory else { -> scenario(seam, seed) }
      val runResult =
        TraceRunner.run(
          trace.name,
          trace.actions,
          seam.adapters(),
          clock,
          framePending = ::framePending,
          excluded = seam.excludedClasses(),
          strict = strict,
          extras = extras,
          imageCandidates = seam.imageCandidates(),
          awaitIdle = seam::awaitIdle,
          gestureFallback = RowGestureFallback,
          screenshots = screenshots,
          scenarioFactory = traceFactory,
        )
      executedTraces.add(runResult)
    }
    return TraceSuiteRun(executedTraces, pruned)
  }

  /**
   * The traces of the input cases of [seam] ([VerifierSeam.inputCases]): for each case, its values
   * typed on a fresh screen (after its seed), then each commit action of the filled form (
   * [TraceExplorer.commitActions]: clicks and toggles outside list rows, the IME action of the
   * focused field), one trace per commit, named `auto_case_<name>_<k>`, or a single commit-less
   * trace `auto_case_<name>_0` when the filled form offers no commit action. A case whose values do
   * not all resolve gets no trace.
   */
  private fun caseTraces(
    seam: VerifierSeam,
    strict: Boolean,
    extras: CaptureExtras,
  ): List<UiTrace> {
    val cases = InputCase.byName(seam.inputCases()).values
    val out = mutableListOf<UiTrace>()
    val scope = seam.explorationScope == ExplorationScope.MIGRATION_TARGETS
    for (case in cases) {
      val fills = mutableListOf<UiAction>()
      for ((target, value) in case.values) {
        fills.add(UiAction.SetText(target, value))
      }
      val probe =
        TraceRunner.run(
          "${CASE_TRACE_PREFIX}${case.name}",
          fills,
          seam.adapters(),
          clock,
          framePending = ::framePending,
          excluded = seam.excludedClasses(),
          strict = strict,
          extras = extras,
          awaitIdle = seam::awaitIdle,
          scenarioFactory = { scenario(seam, case.seed) },
        )
      var resolved = probe.openingException == null && probe.steps.size == fills.size
      for (step in probe.steps) {
        if (!step.targetResolved) resolved = false
      }
      val filled = probe.steps.lastOrNull()?.settled
      if (!resolved || filled == null) {
        // A configuration problem of the seam, not a result: to standard error, as a warning.
        logger.warning("ui_verification: input case ${case.name} does not resolve; no trace")
        continue
      }
      val commits =
        TraceExplorer.commitActions(ScreenAnalysis(filled, scopeToMigrationTargets = scope))
      if (commits.isEmpty()) {
        out.add(UiTrace("${CASE_TRACE_PREFIX}${case.name}_0", fills, inputCase = case.name))
      } else {
        for ((k, commit) in commits.withIndex()) {
          out.add(
            UiTrace(
              "${CASE_TRACE_PREFIX}${case.name}_$k",
              fills + commit.action,
              inputCase = case.name,
            )
          )
        }
      }
    }
    return out
  }

  /** The [InputCase.name] associated with [trace], or `null` when [trace] uses no case seed. */
  internal fun caseNameOf(trace: UiTrace): String? =
    trace.inputCase ?: InputCase.caseNameFromTraceName(trace.name)

  /**
   * Opens the screen of [seam] in a new activity, after [VerifierSeam.seed], and runs
   * [VerifierSeam.onLaunched].
   */
  internal fun scenario(seam: VerifierSeam, caseSeed: (() -> Unit)? = null): TraceScenario {
    // A device that the user touches is in touch mode, where the window gives no View the focus at
    // launch unless the app requests it. Robolectric is already in touch mode under native
    // graphics, which the capture needs, so this only keeps it there if an earlier test or scenario
    // left it; on API 34 the windows read it through TouchModeWindowManager. Both the legacy and
    // the migrated screens open here.
    InstrumentationRegistry.getInstrumentation().setInTouchMode(true)
    TouchModeWindowManager.ensureInstalled()
    val real = if (realViewAnimations()) RealAnimations() else null
    try {
      return openScenario(seam, caseSeed, real)
    } catch (e: Throwable) {
      // A seed, a launch, or an onLaunched that throws leaves no scenario to close: give back the
      // JVM-wide switches here.
      real?.release()
      throw e
    }
  }

  private fun openScenario(
    seam: VerifierSeam,
    caseSeed: (() -> Unit)?,
    real: RealAnimations?,
  ): TraceScenario {
    if (real != null) rebaseAnimationClock()
    alignClock()
    setTimeZoneAndLocale(seam)
    resetWindowShadows()
    // Robolectric keeps every Log call of the test (ShadowLog), hundreds of thousands in a long
    // exploration; nothing in the capture reads them.
    ShadowLog.clear()
    // Connections of the scenarios before, which belong to none of this one's steps.
    val unused = RefusingProxy.installed?.drain()
    seam.seed()
    currentProfile?.let { seam.onProfileSetup(it) }
    caseSeed?.invoke()
    val context = RuntimeEnvironment.getApplication()
    // ActivityScenario needs the window's first traversal to run during the launch, which a paused
    // Choreographer delays until the clock moves; a frame left pending by the last screen would
    // hold it back too. Frames are paused again for the capture.
    ShadowChoreographer.setPaused(false)
    clock.advance(TraceRunner.FRAME_MS)
    val launched =
      try {
        ActivityScenario.launch<Activity>(seam.launchIntent(context))
      } finally {
        ShadowChoreographer.setPaused(true)
      }
    var opened: Activity? = null
    launched.onActivity { opened = it }
    val activity = checkNotNull(opened) { "The seam's activity did not open" }
    openScenarios++
    if (real != null) countRealDraws(activity.window.decorView, real)
    try {
      seam.onLaunched(activity)
    } catch (e: Throwable) {
      closeScenario(launched, activity, real)
      throw e
    }
    val sideEffects = seam.sideEffects(activity)
    return TraceScenario(
      root = activity.window.decorView,
      sideEffectSource = sideEffects,
      stateProbe = seam::stateProbe,
      close = {
        try {
          (sideEffects as? AutoCloseable)?.close()
        } finally {
          closeScenario(launched, activity, real, checkRealDraws = true)
        }
      },
      // A seam's findViewById may give null once the target is gone (another tab replaced it), or
      // because it names the wrong id. Either way the target is not on the screen, and the gate
      // records it as such (ROOT_ON_SCREEN is UNVERIFIED) rather than judging the other roots only.
      migratedRoots = { seam.migrationTargets(activity) },
    )
  }

  /**
   * Counts in [real] the draws of the window of [decor] that run Android's own draw, which
   * dispatches `ViewTreeObserver.OnDrawListener` (Robolectric's default draw does not), and asks
   * for one.
   */
  private fun countRealDraws(decor: View, real: RealAnimations) {
    real.draws = 0
    decor.viewTreeObserver.addOnDrawListener { real.draws++ }
    decor.invalidate()
  }

  /**
   * Resets the JVM-wide window shadows and replaces any latest popup references held by
   * `ShadowApplication` using public APIs, so closed activities and their windows are released
   * without reflection and without invoking app dismiss listeners.
   */
  private fun clearSharedShadows() {
    val app = RuntimeEnvironment.getApplication()
    val shadowApp = shadowOf(app)
    ShadowPopupMenu.setLatestPopupMenu(null)
    if (shadowApp.latestPopupWindow != null) {
      val anchor = View(app)
      val shell = PopupWindow(View(app), 1, 1)
      shell.showAtLocation(anchor, Gravity.NO_GRAVITY, 0, 0)
      shell.dismiss()
    }
    if (shadowApp.latestListPopupWindow != null) {
      val shell = ListPopupWindow(app)
      shell.anchorView = View(app)
      shell.show()
      shell.dismiss()
      shell.anchorView = null
    }
    resetWindowShadows()
  }

  private fun resetWindowShadows() {
    ShadowAlertDialog.reset()
    ShadowDialog.reset()
    ShadowPendingIntent.reset()
    ShadowToast.reset()
  }

  /**
   * Closes [launched] (running the app's own `onPause`/`onStop`/`onDestroy` with the Choreographer
   * paused), then removes any leaked sub-windows and replaces JVM-wide Robolectric shadow
   * references that would retain [activity] across scenarios.
   *
   * Nothing here runs app code: windows that the app left open after its activity was destroyed (a
   * dialog or popup window that `onDestroy` did not dismiss) are removed from the window manager
   * directly, which calls no dismiss listener, so both apps see the same callbacks as without this
   * cleanup.
   */
  private fun closeScenario(
    launched: ActivityScenario<Activity>,
    activity: Activity,
    real: RealAnimations?,
    checkRealDraws: Boolean = false,
  ) {
    val drewForReal = real == null || real.draws > 0
    val decor = activity.window?.decorView
    // Read before the close, which detaches the decor and clears its tokens.
    val decorToken = decor?.windowToken ?: decor?.applicationWindowToken
    try {
      launched.close()
    } finally {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val wm = RuntimeEnvironment.getApplication().getSystemService(WindowManager::class.java)
        // A window anchored to a window of the activity (a popup over one of its dialogs) belongs
        // to it too: its token is that window's.
        val roots = ArrayList(WindowInspector.getGlobalWindowViews())
        val owned = roots.filter { windowBelongsTo(it, activity, decorToken) }.toMutableSet()
        var grew = true
        while (grew) {
          val tokens = owned.mapNotNull { it.windowToken }.toSet()
          val anchored = roots.filter {
            it !in owned && (it.layoutParams as? WindowManager.LayoutParams)?.token in tokens
          }
          grew = owned.addAll(anchored)
        }
        for (root in owned) {
          try {
            wm?.removeViewImmediate(root)
          } catch (ignored: IllegalArgumentException) {
            // Already detached during close.
          }
        }
      }
      openScenarios--
      // The shadows below are JVM-wide: while another scenario is open (the gesture fallback's
      // retry), they hold its dialogs, popups, pending intents, and toasts, so they are reset only
      // when the last one closes (every scenario also resets them when it opens).
      if (openScenarios == 0) clearSharedShadows()
      real?.release()
    }
    check(!checkRealDraws || drewForReal) {
      "-D$REAL_VIEW_ANIMATIONS_PROPERTY=true, but Robolectric did not run Android's own draw: it" +
        " needs Robolectric 4.17 or later, which honors robolectric.useRealDrawTraversals" +
        " (docs/config.md, \"Capture properties\")"
    }
  }

  /** Whether the window [root] was opened by [activity] or attached to its window [decorToken]. */
  private fun windowBelongsTo(root: View, activity: Activity, decorToken: Any?): Boolean {
    var ctx: Context? = root.context
    while (ctx is ContextWrapper) {
      if (ctx === activity) return true
      val base = ctx.baseContext
      if (base === ctx) break
      ctx = base
    }
    if (ctx === activity) return true
    val lp = root.layoutParams as? WindowManager.LayoutParams ?: return false
    return decorToken != null && lp.token === decorToken
  }

  /**
   * Moves the clock to the next multiple of [SCENARIO_PERIOD_MS]. The move runs what the apps
   * scheduled until then, as any move of the clock does, the same way in both apps. A scenario that
   * ran for a whole period fails the capture: the next one could start at another time in the other
   * app.
   */
  private fun alignClock() {
    val now = SystemClock.uptimeMillis()
    val last = scenarioStart
    if (last != null) {
      check(now - last < SCENARIO_PERIOD_MS) {
        "A scenario ran for ${now - last} ms of the clock, longer than the $SCENARIO_PERIOD_MS ms" +
          " between the starts of two scenarios"
      }
    }
    val start = (now / SCENARIO_PERIOD_MS + 1) * SCENARIO_PERIOD_MS
    clock.advance(start - now)
    scenarioStart = start
  }

  /**
   * Sets the default time zone to [VerifierSeam.timeZone], and the locale of the configuration and
   * the default locale to [VerifierSeam.locale], which the app or an earlier scenario may have
   * changed.
   */
  private fun setTimeZoneAndLocale(seam: VerifierSeam) {
    TimeZone.setDefault(seam.timeZone())
    val locale = seam.locale()
    val locales = RuntimeEnvironment.getApplication().resources.configuration.locales
    if (locales.size() != 1 || locales[0] != locale) {
      // Some Robolectric versions set the default locales from the qualifiers too; others do not,
      // so they are set below.
      RuntimeEnvironment.setQualifiers("+b+" + locale.toLanguageTag().replace('-', '+'))
    }
    if (LocaleList.getDefault() != LocaleList(locale)) LocaleList.setDefault(LocaleList(locale))
  }

  /**
   * Where the screenshots of a profile go when [extras] asks for them ([CaptureExtras.screenshots]
   * ), or `null`. Only the traces whose captures are written take screenshots: the screen as it
   * opens, the second replay of an explore capture, explorations, and suggested-trace checks take
   * none. An unsharded capture first deletes the screenshots that an earlier capture left in
   * [profileDir]; the shards of one capture write into the same directory and leave each other's
   * alone.
   */
  private fun screenshotSink(
    profileDir: File,
    extras: CaptureExtras,
    shard: TraceShard?,
  ): PngScreenshots? {
    if (!extras.screenshots) return null
    if (shard == null) File(profileDir, Screenshots.DIRECTORY).deleteRecursively()
    return PngScreenshots(profileDir)
  }

  /**
   * Writes each screenshot as a PNG at `screenshots/<trace>/<step>.png` under [profileDir], with
   * `initial` for the screen before the first step (docs/screenshots.md). Two traces whose names
   * give the same file name ([Screenshots.fileName]) get distinct directories: the later one gets a
   * `_2`, `_3`... suffix. The path is what the trace records, so the report finds the file whatever
   * the suffix.
   */
  private class PngScreenshots(private val profileDir: File) : ScreenshotSink {
    private val directories = HashMap<String, String>()

    override fun write(trace: String, step: Int?, frame: String?, image: Bitmap): String {
      val directory =
        directories.getOrPut(trace) {
          val name = directoryOf(trace)
          // What an earlier capture left for this trace (a shard does not clear the directory).
          File(profileDir, "${Screenshots.DIRECTORY}/$name").deleteRecursively()
          name
        }
      val stepName = step?.toString() ?: Screenshots.INITIAL
      val frameName = frame?.let { "_$it" }.orEmpty()
      val file = stepName + frameName
      val path = "${Screenshots.DIRECTORY}/$directory/$file.png"
      val target = File(profileDir, path)
      target.parentFile?.mkdirs()
      FileOutputStream(target).use { out ->
        check(image.compress(Bitmap.CompressFormat.PNG, 100, out)) { "Could not write $target" }
      }
      return path
    }

    override fun discard(path: String) {
      val unused = File(profileDir, path).delete()
    }

    /** Deletes the entire screenshot directory recorded for [trace], if any. */
    fun discardTrace(trace: String) {
      val directory = directories.remove(trace) ?: directoryOf(trace)
      File(profileDir, "${Screenshots.DIRECTORY}/$directory").deleteRecursively()
    }

    /**
     * The directory of [trace]'s screenshots: its file name ([Screenshots.fileName]), followed by a
     * hash of the name when that changed it, so that two traces whose names differ only in
     * characters a file name cannot hold get different directories, the same in every shard and in
     * any order of the traces.
     */
    private fun directoryOf(trace: String): String {
      val base = Screenshots.fileName(trace)
      return if (base == trace) base else "${base}_" + "%08x".format(Locale.ROOT, trace.hashCode())
    }
  }

  /** Whether a View frame is requested and has not run. */
  internal fun framePending(): Boolean = ShadowChoreographer.getNextVsyncTimeNanos() > 0

  companion object {
    /** The name of the run that captures the screen as it opens. */
    const val SCREEN = "screen"

    /**
     * Fails with a clear [AssertionError] when, for any profile in [captures], either every
     * captured trace threw an exception while opening (`TraceCapture.openingException`), or the
     * profile has no traces and the screen capture itself threw while opening
     * ([ProfileCaptures.screenOpeningException]).
     *
     * [VerifierCaptureTest.capture] calls this automatically; tests that invoke
     * [VerifierCapture.capture] directly (for example Hilt tests) can call this helper after
     * capturing so a broken classpath or seam does not report a green capture run.
     */
    fun checkOpened(captures: Map<DisplayProfile, ProfileCaptures>) {
      val failedProfiles = ArrayList<String>()
      var sample: String? = null
      var totalFailedTraces = 0
      var failedScreenOnly = false
      for ((profile, capture) in captures) {
        if (capture.traces.isNotEmpty() && capture.traces.all { it.openingException != null }) {
          failedProfiles += "${profile.name} (${capture.traces.size} trace(s))"
          totalFailedTraces += capture.traces.size
          if (sample == null) sample = capture.traces.first().openingException
        } else if (capture.traces.isEmpty() && capture.screenOpeningException != null) {
          failedProfiles += "${profile.name} (screen)"
          failedScreenOnly = true
          if (sample == null) sample = capture.screenOpeningException
        }
      }
      if (failedProfiles.isNotEmpty()) {
        val summary =
          if (totalFailedTraces > 0) "all $totalFailedTraces trace(s) threw while opening"
          else if (failedScreenOnly) "screen capture threw while opening" else "opening failed"
        throw AssertionError(
          "Capture failed: $summary in ${failedProfiles.joinToString(", ")} (first: $sample)"
        )
      }
    }

    /**
     * The system property that selects the auto-trace mode of a seam with [VerifierSeam.autoTraces]
     * : [EXPLORE] explores the (legacy) screen and writes `autotraces.json`; any other value
     * replays persisted traces (docs/trace_explorer.md).
     */
    const val AUTOTRACES_PROPERTY = "ui_verification.autotraces"

    /** The value of [AUTOTRACES_PROPERTY] that explores. */
    const val EXPLORE = "explore"

    /**
     * The system property that, set to `true`, explores the screen under every profile of an
     * explore capture. By default only the first profile is explored, and the others replay its
     * auto traces (exploration costs minutes per profile; the traces name their targets by
     * identity, so they replay under any profile).
     */
    const val EXPLORE_EVERY_PROFILE_PROPERTY = "ui_verification.explore_every_profile"

    /**
     * The system property that, set to `true`, makes the capture of a seam without
     * [VerifierSeam.autoTraces] also explore the screen (once, under the first profile) and score
     * the seam's hand-written traces by the depth coverage policy (docs/trace_synthesis.md, "Depth
     * coverage policy"): `coverage.json` gets `depth_policy` on every profile, and the first
     * profile's directory gets `coverage_exploration.json` and [SuggestedTraces.FILE], the traces
     * the policy still needs as seam Kotlin. The captured traces stay the seam's own.
     */
    const val COVERAGE_EXPLORE_PROPERTY = "ui_verification.coverage_explore"

    /**
     * The system property that turns off the replay check of the traces a coverage exploration
     * suggests ([SuggestedTraceCheck]) when set to `false`; it is on by default.
     */
    const val CHECK_SUGGESTED_PROPERTY = "ui_verification.check_suggested"

    /** The file, next to the suggested traces, that lists what their replay check cut. */
    const val SUGGESTED_CHECK_FILE = "suggested_check.txt"

    /** What [COVERAGE_EXPLORE_PROPERTY] writes next to the captures of the first profile. */
    const val COVERAGE_EXPLORATION_FILE = "coverage_exploration.json"

    /**
     * The system property that names the capture directory of the legacy app, whose
     * `<profile>/autotraces.json` the replay of auto traces reads.
     */
    const val BASELINE_DIRECTORY_PROPERTY = "ui_verification.baseline_dir"

    /**
     * The system property that identifies one sharded explore capture: the same value in every
     * shard of it, a new one for every capture (docs/test_kit.md, "Parallel capture"). The shards
     * of an explore capture share their work through files that carry it, in the output directory
     * that they share. Without it shard 0 explores and replays alone, which shards that write
     * separate directories (Bazel's) need.
     */
    const val PARALLEL_RUN_PROPERTY = "ui_verification.parallel_run"

    /**
     * The run token of a sharded explore capture, the value of [PARALLEL_RUN_PROPERTY], or `null`
     * when it is unset or blank: the shards then share no files, and shard 0 explores and replays
     * every trace alone while the other shards skip the explored profiles.
     */
    internal fun parallelRun(token: String? = System.getProperty(PARALLEL_RUN_PROPERTY)): String? =
      token?.trim()?.takeIf { it.isNotEmpty() }

    /** The phase names of the files of a sharded explore capture ([ParallelExplore]). */
    private const val REPLAY = "replay"

    /**
     * The time between the starts of two scenarios, in ms of the clock ([SystemClock.uptimeMillis]
     * ): one hour, longer than any scenario runs (a step settles within 9.6 s).
     */
    const val SCENARIO_PERIOD_MS = 3_600_000L

    /**
     * The wall times of an explore capture's phases, next to its other files (not deterministic).
     */
    const val TIMINGS_FILE = "timings.json"

    private val logger = Logger.getLogger(VerifierCapture::class.java.name)

    /** The prefix of the names of the traces of input cases ([VerifierSeam.inputCases]). */
    const val CASE_TRACE_PREFIX = TraceCoverage.CASE_TRACE_PREFIX

    /** The prefix of the names of synthesized traces. */
    const val AUTO_TRACE_PREFIX = "auto_"

    /**
     * The system property that, set to `true`, runs the legacy View animations of every scenario in
     * the View's draw, as a device does, so that `View.onAnimationStart` and `View.onAnimationEnd`
     * are called (a `SwipeRefreshLayout` calls its `OnRefreshListener` there; docs/test_kit.md,
     * "View animations"). Off by default: Robolectric's own View animation runner calls neither
     * (docs/limitation.md, "Callbacks at the end of a View animation"). Below API 33 or under
     * legacy graphics it changes nothing; on a Robolectric before 4.17, which cannot run Android's
     * own draw, the scenario fails when it closes. Capture both apps with the same setting.
     */
    const val REAL_VIEW_ANIMATIONS_PROPERTY = "ui_verification.real_view_animations"

    /**
     * `true` adds the gesture probes of each profile to the capture ([GestureProbes];
     * docs/config.md, docs/trace_explorer.md "Gesture probes"): the legacy capture derives them
     * from its traces and writes them to `<profile>/probes.json`, and the migrated capture replays
     * them from its baseline directory ([BASELINE_DIRECTORY_PROPERTY]). Off by default: the
     * captures are those without it.
     */
    const val GESTURE_PROBES_PROPERTY = "ui_verification.gesture_probes"

    /** Whether [GESTURE_PROBES_PROPERTY] is `true`. */
    fun gestureProbes(): Boolean = System.getProperty(GESTURE_PROBES_PROPERTY) == "true"

    /**
     * Whether [REAL_VIEW_ANIMATIONS_PROPERTY] is `true` and the test runs on API 33 or later under
     * native graphics, where Robolectric can run View animations in the draw.
     */
    fun realViewAnimations(): Boolean =
      System.getProperty(REAL_VIEW_ANIMATIONS_PROPERTY) == "true" &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ConfigurationRegistry.get(GraphicsMode.Mode::class.java) == GraphicsMode.Mode.NATIVE

    /**
     * Runs the legacy View animations (`View.startAnimation`) of the windows as a device does ([on]
     * ), or as Robolectric does by default (not [on]), with [REAL_VIEW_ANIMATIONS_PROPERTY].
     *
     * By default Robolectric steps such an animation on its own Choreographer callbacks
     * (`ShadowView.AnimationRunner`) and clears it at its end without calling
     * `View.onAnimationStart` and `View.onAnimationEnd`, where Views such as `SwipeRefreshLayout`'s
     * spinner act (it calls the `OnRefreshListener` there). On a device a View animation runs in
     * the View's draw, which calls both. Robolectric's own switches, its real draw traversals (
     * [REAL_DRAW_TRAVERSALS_PROPERTY]) and real View animations
     * (`ShadowView.setUseRealViewAnimations`), draw every window on each frame and run the
     * animation there, as a device does; real View animations alone draw nothing.
     * [realViewAnimations] checks the API level and the graphics they need, and the scenario's
     * close checks that Android's own draw ran (`countRealDraws`).
     */
    private fun useRealViewAnimations(on: Boolean) {
      // Counted, so that the switches stay on while any scenario that turned them on is open, and
      // the property gets back the value it had before the first one.
      if (on) {
        if (realAnimationScenarios++ > 0) return
        realDrawTraversalsBefore = System.setProperty(REAL_DRAW_TRAVERSALS_PROPERTY, "true")
        ShadowView.setUseRealDrawTraversals(true)
      } else {
        if (realAnimationScenarios == 0 || --realAnimationScenarios > 0) return
        val before = realDrawTraversalsBefore
        if (before == null) {
          System.clearProperty(REAL_DRAW_TRAVERSALS_PROPERTY)
        } else {
          System.setProperty(REAL_DRAW_TRAVERSALS_PROPERTY, before)
        }
        ShadowView.setUseRealDrawTraversals(before == "true")
      }
      ShadowView.setUseRealViewAnimations(on)
    }

    /** The open scenarios that run real View animations ([useRealViewAnimations]). */
    private var realAnimationScenarios = 0

    /**
     * Robolectric's own system property that turns its real draw traversals on, as
     * `ShadowView.setUseRealDrawTraversals(true)` does. Robolectric 4.17 and later read it in
     * `ShadowView.areRealDrawTraversalsEnabled()` (shadows/framework, org.robolectric.shadows) on
     * API 33 and later under native graphics; older versions do not know it, and the capture then
     * fails ([REAL_VIEW_ANIMATIONS_PROPERTY]). The property, not the method, keeps the oracle on
     * the Robolectric version of its Gradle build, which has no such method.
     */
    private const val REAL_DRAW_TRAVERSALS_PROPERTY = "robolectric.useRealDrawTraversals"

    /** The value of [REAL_DRAW_TRAVERSALS_PROPERTY] before a scenario set it, to restore it. */
    private var realDrawTraversalsBefore: String? = null

    /**
     * Sets the animation clock of the main thread (`AnimationUtils.currentAnimationTimeMillis`) to
     * the clock, outside a frame, before a scenario's first frame.
     *
     * Inside a Choreographer frame that clock is locked to the frame's time but never runs back: it
     * returns the later of the frame's time and the last time it reported outside a frame, which a
     * thread-local of `AnimationUtils` keeps. Robolectric moves the clock back to its start for
     * each test (`ShadowPausedSystemClock.reset`) and does not reset that thread-local, so in the
     * frames of a later test of the same class it returns the end time of an earlier test until
     * something reads it outside a frame. Under real draw traversals a ripple then starts at that
     * time (`RippleAnimationSession`) and keeps frames coming until the clock reaches it; frames
     * that move the clock themselves (at a launch) run it up to that time, more than a scenario
     * period (`ClockAlignmentRealViewAnimationsCaptureTest`). Reading the clock outside a frame
     * records the current time there, as any read on a device does between frames, so the frames of
     * the scenario run on its own clock.
     */
    private fun rebaseAnimationClock() {
      // Read for its side effect; its replacement, `getAnimationTimeNanos`, is newer than API 34.
      @Suppress("DEPRECATION") val unused = AnimationUtils.currentAnimationTimeMillis()
    }

    /**
     * Why the capture cannot run under the graphics of the test, or null if it can. Robolectric's
     * legacy graphics measure text with a fake and draw nothing into bitmaps, so neither the text
     * nor the ink of a screen could be captured; its native graphics need API 26. [mode] is the
     * graphics mode Robolectric configured for the test (`@GraphicsMode`, the system property
     * `robolectric.graphicsMode`, or `robolectric.properties`), read from Robolectric's public
     * configuration registry.
     */
    internal fun graphicsError(
      mode: GraphicsMode.Mode? = ConfigurationRegistry.get(GraphicsMode.Mode::class.java),
      sdk: Int = Build.VERSION.SDK_INT,
    ): String? =
      when {
        mode != GraphicsMode.Mode.NATIVE ->
          "Robolectric runs with $mode graphics, which measure no text and draw nothing; run the" +
            " capture with native graphics: annotate the test class with" +
            " @GraphicsMode(GraphicsMode.Mode.NATIVE), or set -Drobolectric.graphicsMode=NATIVE"
        sdk < Build.VERSION_CODES.O ->
          "Robolectric's native graphics need API 26, and the capture runs on API $sdk; run it" +
            " with @Config(sdk = 26) or later"
        else -> null
      }
  }
}

/**
 * The capture step of a migration check: a test that captures the screen of [seam] and writes the
 * captures to [outputDirectory]. Run it on the legacy app before the migration, and again on the
 * migrated app, into another directory; then compare the two directories with [VerifierDiffTest] or
 * `FileDiffMain` (docs/test_kit.md).
 *
 * A subclass runs under Robolectric with `-Drobolectric.windowManager.useRequestedSize=true` and
 * only returns its seam:
 * ```
 * @RunWith(AndroidJUnit4::class)
 * @GraphicsMode(GraphicsMode.Mode.NATIVE)
 * class ArticleCaptureTest : VerifierCaptureTest() {
 *   override fun seam() = ArticleSeam()
 * }
 * ```
 *
 * **Rules.** The compose rule launches an activity when it starts, so the rules that an app needs
 * before a launch (dependency injection, feature flags) must run around it. JUnit runs a rule of a
 * lower `order` around a rule of a higher one, and the compose rule runs at [COMPOSE_RULE_ORDER]:
 * every rule of a subclass with a lower order, the default `-1` included, runs around it. A
 * subclass that needs another order returns its own chain from [ruleChain]. A test class that
 * cannot extend this class calls [VerifierCapture] with its own rule (docs/test_kit.md).
 *
 * **Touch mode.** The class registers no custom Robolectric shadow: on API 34 the windows that
 * [VerifierCapture] opens read their touch mode through [TouchModeWindowManager.ensureInstalled],
 * in every test that calls it (docs/test_kit.md, "Touch mode").
 */
abstract class VerifierCaptureTest {

  /** The compose rule that the capture runs under; JUnit runs it as part of [ruleChain]. */
  @Suppress("DEPRECATION") // Its replacement takes a `ComposeUiTestConfig`, not in Compose 1.11.
  val composeRule =
    createAndroidComposeRule<ComponentActivity>(effectContext = AppExceptions.coroutineHandler)

  /**
   * The rules to run at [COMPOSE_RULE_ORDER], as one rule that contains [composeRule] once: by
   * default [composeRule] alone. Override it to place rules around or inside [composeRule], for
   * example `RuleChain.outerRule(flagRule).around(composeRule)`. It is called once per test, after
   * the subclass is constructed.
   */
  protected open fun ruleChain(): TestRule = composeRule

  /** [ruleChain], which JUnit runs at [COMPOSE_RULE_ORDER]. */
  @get:Rule(order = COMPOSE_RULE_ORDER) val rules: TestRule by lazy { ruleChain() }

  /** The screen to capture. */
  abstract fun seam(): VerifierSeam

  /** Where to write the captures; by default [defaultOutputDirectory]. */
  open fun outputDirectory(): File = defaultOutputDirectory()

  /** Whether to capture in strict mode; by default [defaultStrict]. */
  open fun strict(): Boolean = defaultStrict()

  /** The display profiles to capture; by default [defaultProfiles] with the profiles of [seam]. */
  open fun profiles(): List<DisplayProfile> = defaultProfiles(seam().profiles())

  /**
   * The trace shard to capture: by default [defaultShard], or else this class's shard of a parallel
   * capture ([shardIndex]); `null` captures every trace.
   */
  open fun shard(): TraceShard? = defaultShard() ?: parallelShard()

  /**
   * The total number of shard classes declared for a parallel capture (docs/test_kit.md, "Parallel
   * capture"): 1 by default (unsharded), or `N` when an open capture test declares nested shard
   * subclasses `0 until N`.
   */
  open fun shardCount(): Int = 1

  /**
   * The index of this class among the [shardCount] shard classes of a parallel capture: 0 for the
   * base capture test itself, `k` for a subclass that overrides it to return `k`. Gradle runs the
   * classes in parallel JVMs (`maxParallelForks`).
   */
  open fun shardIndex(): Int = 0

  /** Extra capture options; by default [defaultExtras]. */
  open fun extras(): CaptureExtras = defaultExtras()

  /**
   * Whether [capture] fails the test when every captured trace threw an exception while opening
   * (`TraceCapture.openingException`), which usually indicates a broken harness or classpath
   * mismatch rather than a usable capture. Default `true`.
   */
  open fun failWhenAllTracesFailToOpen(): Boolean = true

  @Test
  fun capture() {
    // The configuration file sets the options that the methods below read.
    VerifierConfigFile.install()
    val totalDeclared = shardCount().coerceAtLeast(1)
    require(shardIndex() in 0 until totalDeclared) {
      "shardIndex() ${shardIndex()} must be in 0 until shardCount() $totalDeclared"
    }
    // A shard class past the number of forks (or when defaultShard() pins one shard) skips.
    if (defaultShard() != null && shardIndex() > 0) return
    if (shardIndex() >= parallelTotal()) return
    val captures =
      VerifierCapture(composeRule)
        .capture(seam(), outputDirectory(), strict(), profiles(), shard(), extras())
    if (failWhenAllTracesFailToOpen()) checkOpened(captures)
  }

  /**
   * The number of active shards of a parallel capture: [parallelForks], at most [shardCount]; 1 (no
   * class-level sharding) when [shardCount] is 1 or when [defaultShard] names the shard explicitly.
   */
  private fun parallelTotal(): Int {
    if (defaultShard() != null) return 1
    return minOf(parallelForks(), shardCount().coerceAtLeast(1))
  }

  private fun parallelShard(): TraceShard? {
    val total = parallelTotal()
    return if (total <= 1) null else TraceShard(shardIndex(), total)
  }

  companion object {
    /**
     * Fails with a clear [AssertionError] when, for any profile in [captures], either every
     * captured trace threw an exception while opening (`TraceCapture.openingException`), or the
     * profile has no traces and the screen capture itself threw while opening
     * ([ProfileCaptures.screenOpeningException]), so a broken classpath or seam does not report a
     * green capture run.
     */
    internal fun checkOpened(captures: Map<DisplayProfile, ProfileCaptures>) =
      VerifierCapture.checkOpened(captures)

    /** The system property that names the directory to write the captures to. */
    const val OUTPUT_DIRECTORY_PROPERTY = "ui_verification.output_dir"

    /** The system property that turns strict mode on. */
    const val STRICT_PROPERTY = "ui_verification.strict"

    /** The system property that records accessibility data. */
    const val ACCESSIBILITY_PROPERTY = "ui_verification.accessibility"

    /** The system property that records test selectors. */
    const val TEST_SELECTORS_PROPERTY = "ui_verification.test_selectors"

    /**
     * The system property that, set to `true`, takes a screenshot of each trace's initial screen
     * and of every settled step ([CaptureExtras.screenshots], docs/screenshots.md).
     */
    const val SCREENSHOTS_PROPERTY = "ui_verification.screenshots"

    /**
     * The system property that, set to `true`, samples frames of every step's screen while it moves
     * ([CaptureExtras.frames], docs/regression_motion.md), every [FRAMES_INTERVAL_PROPERTY] ms of
     * the clock, at most [FRAMES_MAX_PROPERTY] frames.
     */
    const val FRAMES_PROPERTY = "ui_verification.frames"

    /** The clock between two sampled frames, in ms ([FrameSampling.intervalMs]). */
    const val FRAMES_INTERVAL_PROPERTY = "ui_verification.frames.interval_ms"

    /** The most frames sampled per step ([FrameSampling.max]). */
    const val FRAMES_MAX_PROPERTY = "ui_verification.frames.max"

    /**
     * `false` to keep infinite Compose animations stopped while frames are sampled (
     * [FrameSampling.infiniteAnimations]); they run by default.
     */
    const val FRAMES_INFINITE_PROPERTY = "ui_verification.frames.infinite"

    /**
     * Step start alignment period in ms ([FrameSampling.stepPeriodMs]); unset or `0` disables
     * alignment (default), and `15000` ([FrameSampling.DEFAULT_STEP_PERIOD_MS]) is the recommended
     * opt-in value for screens with absolute-clock animations.
     */
    const val FRAMES_STEP_PERIOD_MS_PROPERTY = "ui_verification.frames.step_period_ms"

    /**
     * The system property that asserts what every capture is compared with (
     * [CaptureExtras.comparison]): `compose-to-compose` for a regression check of a Compose screen
     * against itself (docs/diff.md, "Compose-to-Compose comparisons"); unset for a migration.
     */
    const val COMPARISON_PROPERTY = "ui_verification.comparison"

    /**
     * The system property that, set to a non-negative number of milliseconds in a
     * `compose-to-compose` capture, advances the virtual clock by that fixed duration instead of
     * waiting for every animation to settle ([CaptureExtras.settleDurationMs],
     * docs/regression_motion.md, "Continuous animations").
     */
    const val SETTLE_DURATION_MS_PROPERTY = "ui_verification.settle_duration_ms"

    /**
     * The system property that selects a comma-separated subset of display profiles by name, e.g.
     * `phone_compact,tablet`. When unset or empty, every profile of the seam is captured.
     */
    const val PROFILES_PROPERTY = "ui_verification.profiles"

    /**
     * The system property that specifies trace sharding as `index/total` (e.g. `0/4`). When unset
     * or empty, all traces are captured.
     */
    const val SHARD_PROPERTY = "ui_verification.shard"

    /**
     * The system property with the number of parallel shards of a capture test that declares shard
     * classes ([shardIndex]); by default [DEFAULT_PARALLEL_FORKS]. The Gradle build runs that many
     * test JVMs (`maxParallelForks`).
     */
    const val PARALLEL_FORKS_PROPERTY = "ui_verification.parallel_forks"

    /** The default of [PARALLEL_FORKS_PROPERTY]. */
    const val DEFAULT_PARALLEL_FORKS = 4

    /** [PARALLEL_FORKS_PROPERTY], at least 1. */
    fun parallelForks(): Int =
      (System.getProperty(PARALLEL_FORKS_PROPERTY)?.trim()?.toIntOrNull() ?: DEFAULT_PARALLEL_FORKS)
        .coerceAtLeast(1)

    /**
     * The `order` of the rule that runs the compose rule: rules of a lower order run around it, as
     * JUnit orders rules.
     */
    const val COMPOSE_RULE_ORDER = 1000

    /**
     * Where to write the captures: the system property [OUTPUT_DIRECTORY_PROPERTY], or else
     * `ui_verification` in the test's undeclared outputs (`TEST_UNDECLARED_OUTPUTS_DIR`).
     */
    fun defaultOutputDirectory(): File {
      val dir = System.getProperty(OUTPUT_DIRECTORY_PROPERTY)?.takeIf { it.isNotEmpty() }
      if (dir != null) return File(dir)
      val outputs =
        checkNotNull(System.getenv("TEST_UNDECLARED_OUTPUTS_DIR")) {
          "Set -D$OUTPUT_DIRECTORY_PROPERTY=<dir>"
        }
      return File(outputs, "ui_verification")
    }

    /** Whether to capture in strict mode: the system property [STRICT_PROPERTY] is `true`. */
    fun defaultStrict(): Boolean = System.getProperty(STRICT_PROPERTY) == "true"

    /**
     * Resolves the trace shard to run from [SHARD_PROPERTY], or from Bazel test sharding
     * environment variables (`TEST_SHARD_INDEX` and `TEST_TOTAL_SHARDS`), or `null` if unsharded.
     *
     * When `TEST_TOTAL_SHARDS > 1` and `TEST_SHARD_STATUS_FILE` is set, also touches that status
     * file as required by Bazel's test sharding protocol (ignoring I/O errors if the status path is
     * unwritable).
     */
    fun defaultShard(
      property: String? = System.getProperty(SHARD_PROPERTY),
      env: (String) -> String? = System::getenv,
    ): TraceShard? {
      val raw = property?.trim()
      if (!raw.isNullOrEmpty()) return TraceShard.parse(raw)
      val indexStr = env("TEST_SHARD_INDEX")?.trim()
      val totalStr = env("TEST_TOTAL_SHARDS")?.trim()
      if (!indexStr.isNullOrEmpty() && !totalStr.isNullOrEmpty()) {
        val index = requireNotNull(indexStr.toIntOrNull()) { "Bad TEST_SHARD_INDEX '$indexStr'" }
        val total = requireNotNull(totalStr.toIntOrNull()) { "Bad TEST_TOTAL_SHARDS '$totalStr'" }
        if (total > 1) {
          touchShardStatusFile(env("TEST_SHARD_STATUS_FILE"))
          return TraceShard(index, total)
        }
      }
      return null
    }

    private fun touchShardStatusFile(statusPath: String?) {
      if (statusPath.isNullOrEmpty()) return
      try {
        val statusFile = File(statusPath)
        statusFile.parentFile?.mkdirs()
        statusFile.createNewFile()
      } catch (ignored: IOException) {
        // Unwritable status paths do not fail shard parsing.
      }
    }

    /**
     * Resolves the profiles to capture from [available]: the comma-separated names in
     * [PROFILES_PROPERTY] if set, or [available] if not set.
     */
    fun defaultProfiles(available: List<DisplayProfile>): List<DisplayProfile> {
      val raw = System.getProperty(PROFILES_PROPERTY)?.trim()
      if (raw.isNullOrEmpty()) return available
      val names = raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
      if (names.isEmpty()) return available
      val byName = available.associateBy { it.name }
      val unknown = ArrayList<String>()
      val selected = ArrayList<DisplayProfile>()
      val seen = HashSet<String>()
      for (name in names) {
        if (!seen.add(name)) continue
        val match = byName[name]
        if (match != null) {
          selected.add(match)
        } else {
          unknown.add(name)
        }
      }
      require(unknown.isEmpty()) {
        "Unknown profile(s) ${unknown.joinToString(", ")} in $PROFILES_PROPERTY; available: " +
          available.joinToString(", ") { it.name }
      }
      return selected
    }

    fun defaultExtras() =
      CaptureExtras(
        accessibility = System.getProperty(ACCESSIBILITY_PROPERTY) == "true",
        testSelectors = System.getProperty(TEST_SELECTORS_PROPERTY) == "true",
        screenshots = System.getProperty(SCREENSHOTS_PROPERTY) == "true",
        frames =
          if (System.getProperty(FRAMES_PROPERTY) != "true") {
            null
          } else {
            FrameSampling(
              System.getProperty(FRAMES_INTERVAL_PROPERTY)?.let { value ->
                requireNotNull(value.trim().toLongOrNull()) {
                  "-D$FRAMES_INTERVAL_PROPERTY='$value' is not a number of milliseconds"
                }
              } ?: FrameSampling.DEFAULT_INTERVAL_MS,
              System.getProperty(FRAMES_MAX_PROPERTY)?.let { value ->
                requireNotNull(value.trim().toIntOrNull()) {
                  "-D$FRAMES_MAX_PROPERTY='$value' is not a number of frames"
                }
              } ?: FrameSampling.DEFAULT_MAX,
              infiniteAnimations = System.getProperty(FRAMES_INFINITE_PROPERTY) != "false",
              stepPeriodMs =
                System.getProperty(FRAMES_STEP_PERIOD_MS_PROPERTY)
                  ?.trim()
                  ?.takeIf { it.isNotEmpty() }
                  ?.let { value ->
                    requireNotNull(value.toLongOrNull()) {
                      "-D$FRAMES_STEP_PERIOD_MS_PROPERTY='$value' is not a number of milliseconds"
                    }
                  },
            )
          },
        comparison =
          System.getProperty(COMPARISON_PROPERTY)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { value ->
              requireNotNull(Comparison.of(value)) {
                "-D$COMPARISON_PROPERTY='$value' is not one of " +
                  Comparison.entries.joinToString(", ") { it.jsonName }
              }
            },
        settleDurationMs =
          System.getProperty(SETTLE_DURATION_MS_PROPERTY)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { value ->
              requireNotNull(value.toLongOrNull()) {
                "-D$SETTLE_DURATION_MS_PROPERTY='$value' is not a number of milliseconds"
              }
            },
      )
  }
}
