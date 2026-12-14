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

package com.google.uiverification.diff

import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.Argb
import com.google.uiverification.aspect.CaptureConditions
import com.google.uiverification.aspect.CaptureFiles
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.aspect.DragOrigin
import com.google.uiverification.aspect.DragSpec
import com.google.uiverification.aspect.FrameCapture
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.ProbedState
import com.google.uiverification.aspect.ProfileCaptures
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.ScreenState
import com.google.uiverification.aspect.StepCapture
import com.google.uiverification.aspect.SwipeDirection
import com.google.uiverification.aspect.TargetResolution
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TextStyle
import com.google.uiverification.aspect.TraceCapture
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/**
 * Checks [ScreenshotReport]: traces that share their first actions are one tree, each node shows
 * both sides' screenshots by their path relative to the page, and `equivalence_matcher --html`
 * writes it.
 */
@RunWith(JUnit4::class)
class ScreenshotReportTest {

  @get:Rule val folder = TemporaryFolder()

  private val dir: File
    get() = folder.root

  @Test
  fun tracesThatShareAPrefixAreOneBranch() {
    val tree =
      ScreenshotReport.tree(
        listOf(
          trace("swipe_then_long_click", SWIPE, LONG_CLICK),
          trace("swipe_then_click", SWIPE, CLICK),
          trace("back", UiAction.PressBack),
        )
      )

    assertThat(tree.action).isNull()
    assertThat(tree.children.keys).containsExactly(SWIPE, UiAction.PressBack).inOrder()
    val swipe = tree.children.getValue(SWIPE)
    assertThat(swipe.trace).isEqualTo("swipe_then_long_click")
    assertThat(swipe.step).isEqualTo(0)
    assertThat(swipe.ends).isEmpty()
    assertThat(swipe.children.keys).containsExactly(LONG_CLICK, CLICK).inOrder()
    assertThat(swipe.children.getValue(CLICK).trace).isEqualTo("swipe_then_click")
    assertThat(swipe.children.getValue(CLICK).step).isEqualTo(1)
    assertThat(swipe.children.getValue(CLICK).ends).containsExactly("swipe_then_click")
    assertThat(tree.children.getValue(UiAction.PressBack).ends).containsExactly("back")
  }

  @Test
  fun pageShowsBothSidesOfEveryNodeOnce() {
    val legacy = write("legacy", side())
    val migrated = write("migrated", side())
    val page = File(dir, "report/page.html")

    val code =
      EquivalenceMatcherMain.run(
        arrayOf("--legacy", legacy.path, "--migrated", migrated.path, "--html", page.path),
        PrintStream(ByteArrayOutputStream()),
        PrintStream(ByteArrayOutputStream()),
      )

    // No migration gate facts in these captures, so the gate is unverified; the diff matched.
    assertThat(code).isNotEqualTo(EquivalenceMatcherMain.EXIT_USAGE)
    assertThat(code).isNotEqualTo(EquivalenceMatcherMain.EXIT_UNMATCHED)
    val html = page.readText()
    // The shared swipe is one node: its screenshot appears once per side.
    val swipeShot = "${PROFILE.name}/screenshots/swipe_then_long_click/0.png"
    assertThat(occurrences(html, "../legacy/$swipeShot")).isEqualTo(2) // link and image
    assertThat(occurrences(html, "../migrated/$swipeShot")).isEqualTo(2)
    assertThat(html).contains("../legacy/${PROFILE.name}/screenshots/swipe_then_click/1.png")
    assertThat(html)
      .contains("../migrated/${PROFILE.name}/screenshots/swipe_then_long_click/initial.png")
    assertThat(occurrences(html, "swipe start &#39;Item 1&#39;")).isEqualTo(1)
    assertThat(html).contains("long click &#39;Item 2&#39;")
    assertThat(html).contains("click &#39;Item 2&#39;")
    assertThat(html).contains("end of swipe_then_click")
  }

  @Test
  fun aNodeWithoutAScreenshotSaysWhy() {
    val legacy = write("legacy", side())
    val unsettled = side { name, steps ->
      val edited = steps.toMutableList()
      if (name == "swipe_then_click") {
        edited[1] = steps[1].copy(settled = null, screenshot = null, unverifiedReason = UNSETTLED)
      }
      edited
    }
    val migrated = write("migrated", unsettled)
    val report = EquivalenceMatcher.match(legacy, migrated)

    val html =
      ScreenshotReport.html(
        report,
        CaptureFiles.read(legacy),
        CaptureFiles.read(migrated),
        legacy,
        migrated,
        File(dir, "page.html"),
      )

    assertThat(html).contains(UNSETTLED)
  }

  @Test
  fun framesAreComparedOneByOne() {
    val frames = listOf(FrameCapture(0L, capture()), FrameCapture(48L, capture()))
    val moved = listOf(FrameCapture(0L, capture()), FrameCapture(48L, capture(left = 40f)))
    val longer = frames + FrameCapture(96L, capture())

    val same = FrameDiff.diff(listOf(withFrames(frames)), listOf(withFrames(frames)))
    val changed = FrameDiff.diff(listOf(withFrames(frames)), listOf(withFrames(moved)))
    val extra = FrameDiff.diff(listOf(withFrames(frames)), listOf(withFrames(longer)))

    assertThat(same.single().firstDifference).isNull()
    val first = checkNotNull(changed.single().firstDifference) { "Expected a frame difference" }
    assertThat(first.offsetMs).isEqualTo(48L)
    assertThat(FrameDiff.differences(first).joinToString()).contains("'Title'")
    val extraFirst =
      checkNotNull(extra.single().firstDifference) { "Expected an extra frame difference" }
    assertThat(extraFirst.report).isNull()
    assertThat(FrameDiff.differences(extraFirst).single()).contains("moves longer")
    assertThat(FrameDiff.summary(mapOf(PROFILE to changed))).contains("MOTION CHANGED")
  }

  @Test
  fun trajectoriesTellHowAnElementMovedOnEachSide() {
    val before =
      listOf(FrameCapture(0L, capture(left = 100f)), FrameCapture(48L, capture(left = 10f)))
    val after =
      listOf(FrameCapture(0L, capture(left = 40f)), FrameCapture(48L, capture(left = 10f)))

    val step = FrameDiff.diff(listOf(withFrames(before)), listOf(withFrames(after))).single()
    val title = FrameDiff.trajectories(step).single { it.element == "'Title'" }

    assertThat(title.changed).isTrue()
    assertThat(title.legacy.map { it?.left }).containsExactly(100, 10).inOrder()
    assertThat(title.migrated.map { it?.left }).containsExactly(40, 10).inOrder()
    assertThat(title.describe(title.legacy)).isEqualTo("x 100->10 over frames 0..1")
    assertThat(FrameDiff.summary(mapOf(PROFILE to listOf(step))))
      .contains("'Title': x 100->10 over frames 0..1; now x 40->10 over frames 0..1")
    // An element that does not move on either side is not a trajectory.
    val still = FrameDiff.diff(listOf(withFrames(after)), listOf(withFrames(after))).single()
    assertThat(FrameDiff.trajectories(still).single().changed).isFalse()
  }

  @Test
  fun changedMotionDecidesOnlyUnderStrictFrames() {
    val before = listOf(FrameCapture(0L, capture()), FrameCapture(48L, capture()))
    val after = listOf(FrameCapture(0L, capture()), FrameCapture(48L, capture(left = 40f)))
    val legacy = mapOf(PROFILE to ProfileCaptures(capture(), listOf(withFrames(before))))
    val migrated = mapOf(PROFILE to ProfileCaptures(capture(), listOf(withFrames(after))))

    val report = EquivalenceMatcher.match(legacy, migrated, DiffConfig())
    val strict =
      EquivalenceMatcher.match(legacy, migrated, DiffConfig(frames = DiffConfig.Mode.STRICT))
    val off = EquivalenceMatcher.match(legacy, migrated, DiffConfig(frames = DiffConfig.Mode.OFF))

    assertThat(report.motion.getValue(PROFILE).single().firstDifference).isNotNull()
    assertThat(report.verdict(Category.COMPONENT)).isEqualTo(Verdict.MATCHED)
    assertThat(strict.verdict(Category.COMPONENT)).isEqualTo(Verdict.UNMATCHED)
    assertThat(strict.checks.single { it.dimension.startsWith(EquivalenceMatcher.MOTION) }.migrated)
      .contains("first difference at +48 ms")
    assertThat(off.motion).isEmpty()
  }

  @Test
  fun heldScreensDecideOnlyUnderStrictHeld() {
    val step = { held: CaptureResult ->
      StepCapture(
        action = UiAction.PressBack,
        resolution = TargetResolution.RESOLVED,
        held = held,
        settled = capture(),
      )
    }
    val legacy = TraceCapture("t", capture(), steps = listOf(step(capture())))
    val migrated = TraceCapture("t", capture(), steps = listOf(step(capture(text = "Other"))))

    val report = TraceDiff.diff(legacy, migrated, DiffConfig())
    val strict = TraceDiff.diff(legacy, migrated, DiffConfig(held = DiffConfig.Mode.STRICT))

    assertThat(report.steps.single().verdict(Category.COMPONENT)).isEqualTo(Verdict.MATCHED)
    assertThat(strict.steps.single().verdict(Category.COMPONENT)).isEqualTo(Verdict.UNMATCHED)
    assertThat(strict.steps.single().checks.map { it.dimension }).contains(TraceDiff.HELD_SCREEN)
  }

  @Test
  fun aJumpOrAFlickerOnOneSideIsAFault() {
    val smooth = listOf(capture(left = 100f), capture(left = 60f), capture(left = 10f))
    val jump = listOf(capture(left = 100f), capture(left = 40f), capture(left = 70f), capture())
    val flicker = listOf(capture(left = 100f), capture(text = "Gone"), capture(left = 10f))
    fun frames(captures: List<CaptureResult>) = captures.mapIndexed { i, c ->
      FrameCapture(i * 48L, c)
    }

    val jumped =
      FrameDiff.diff(listOf(withFrames(frames(smooth))), listOf(withFrames(frames(jump)))).single()
    val flickered =
      FrameDiff.diff(listOf(withFrames(frames(smooth))), listOf(withFrames(frames(flicker))))
        .single()
    val same =
      FrameDiff.diff(listOf(withFrames(frames(jump))), listOf(withFrames(frames(jump)))).single()

    assertThat(FrameDiff.invariantFaults(jumped))
      .containsExactly("'Title' moves back and forth along x on the right side only")
    assertThat(FrameDiff.invariantFaults(flickered))
      .contains("'Title' disappears and comes back on the right side only")
    // A motion that both sides share is not a fault, overshoot or not.
    assertThat(FrameDiff.invariantFaults(same)).isEmpty()
  }

  private fun withFrames(frames: List<FrameCapture>): TraceCapture =
    TraceCapture(
      "t",
      capture(),
      steps =
        listOf(
          StepCapture(
            action = UiAction.PressBack,
            resolution = TargetResolution.RESOLVED,
            settled = capture(),
            frames = frames,
          )
        ),
    )

  @Test
  fun escapesAndRelativePaths() {
    assertThat(ScreenshotReport.escape("<a href=\"x\">'&'</a>"))
      .isEqualTo("&lt;a href=&quot;x&quot;&gt;&#39;&amp;&#39;&lt;/a&gt;")
    assertThat(ScreenshotReport.relative(File("/a/b"), File("/a/c/d.png"))).isEqualTo("../c/d.png")
  }

  @Test
  fun screenshotUrlsAreEncodedAndNeverAScheme() {
    assertThat(ScreenshotReport.src(File("/a/b"), File("/a/c/d.png"))).isEqualTo("../c/d.png")
    assertThat(ScreenshotReport.src(File("/a"), File("/a/s 1/x#2?y%3.png")))
      .isEqualTo("./s%201/x%232%3Fy%253.png")
    // A first segment with ':' would otherwise be a scheme, such as javascript:.
    assertThat(ScreenshotReport.src(File("/a"), File("/a/javascript:alert(1)/p.png")))
      .isEqualTo("./javascript%3Aalert%281%29/p.png")
  }

  @Test
  fun aDragByRowsSaysRows() {
    val target = UiTarget(text = "Item 1")
    val rows = DragSpec(origin = DragOrigin.CONTAINER, fx = 0.9f, dyRows = 2f)

    assertThat(ScreenshotReport.label(UiAction.Drag(target, rows)))
      .isEqualTo("drag 'Item 1' by 2.0 rows")
    assertThat(ScreenshotReport.label(UiAction.Drag(target, DragSpec(dxDp = 10f, dyDp = 48f))))
      .isEqualTo("drag 'Item 1' by (10.0, 48.0) dp")
  }

  @Test
  fun aProfileWithoutTracesShowsTheScreenAsItOpens() {
    val legacy = write("legacy", mapOf(PROFILE to ProfileCaptures(capture())))
    val migrated = write("migrated", mapOf(PROFILE to ProfileCaptures(capture(text = "Other"))))
    val report = EquivalenceMatcher.match(legacy, migrated)

    val html =
      ScreenshotReport.html(
        report,
        CaptureFiles.read(legacy),
        CaptureFiles.read(migrated),
        legacy,
        migrated,
        File(dir, "page.html"),
      )

    val screen = report.screens.reports.getValue(PROFILE)
    assertThat(screen.verdict).isNotEqualTo(Verdict.MATCHED)
    assertThat(html).contains("Screen as it opens")
    assertThat(html).contains("none is taken of the screen as it opens")
    assertThat(html).contains(ScreenshotReport.escape(ReportText.summary(screen)))
    assertThat(html).doesNotContain("the trace did not run on this side")
  }

  @Test
  fun htmlPathDisplayDefaultsToRelativeAndSupportsAbsoluteAndHide() {
    val legacy = write("legacy", side())
    val migrated = write("migrated", side())
    val report = EquivalenceMatcher.match(legacy, migrated)
    val legacyCaptures = CaptureFiles.read(legacy)
    val migratedCaptures = CaptureFiles.read(migrated)
    val page = File(dir, "page.html")

    val defaultHtml =
      ScreenshotReport.html(report, legacyCaptures, migratedCaptures, legacy, migrated, page)
    assertThat(defaultHtml).contains("legacy: legacy &nbsp; migrated: migrated")
    assertThat(defaultHtml).doesNotContain(legacy.path)
    assertThat(defaultHtml).doesNotContain(migrated.path)

    val absoluteHtml =
      ScreenshotReport.html(
        report,
        legacyCaptures,
        migratedCaptures,
        legacy,
        migrated,
        page,
        pathDisplay = ScreenshotReport.PathDisplay.ABSOLUTE,
      )
    assertThat(absoluteHtml).contains("legacy: ${legacy.path}")
    assertThat(absoluteHtml).contains("migrated: ${migrated.path}")

    val hiddenHtml =
      ScreenshotReport.html(
        report,
        legacyCaptures,
        migratedCaptures,
        legacy,
        migrated,
        page,
        pathDisplay = ScreenshotReport.PathDisplay.HIDE,
      )
    assertThat(hiddenHtml).doesNotContain("<div class=\"meta muted\">")
    assertThat(hiddenHtml).doesNotContain(legacy.path)
    assertThat(hiddenHtml).doesNotContain(migrated.path)
  }

  @Test
  fun cliHtmlPathsFlagParsesModesAndRejectsInvalidValues() {
    val legacy = write("legacy", side())
    val migrated = write("migrated", side())
    val page = File(dir, "cli_page.html")
    val out = java.io.ByteArrayOutputStream()
    val err = java.io.ByteArrayOutputStream()

    val hideExit =
      EquivalenceMatcherMain.run(
        arrayOf(
          "--reference",
          legacy.path,
          "--candidate",
          migrated.path,
          "--html",
          page.path,
          "--html-paths",
          "hide",
        ),
        java.io.PrintStream(out),
        java.io.PrintStream(err),
      )
    assertThat(hideExit).isNotEqualTo(EquivalenceMatcherMain.EXIT_USAGE)
    assertThat(page.readText()).doesNotContain("<div class=\"meta muted\">")
    assertThat(page.readText()).doesNotContain(legacy.path)

    val badExit =
      EquivalenceMatcherMain.run(
        arrayOf(
          "--reference",
          legacy.path,
          "--candidate",
          migrated.path,
          "--html",
          page.path,
          "--html-paths",
          "bogus",
        ),
        java.io.PrintStream(out),
        java.io.PrintStream(err),
      )
    assertThat(badExit).isEqualTo(EquivalenceMatcherMain.EXIT_USAGE)
  }

  private fun occurrences(text: String, part: String): Int =
    text.windowed(part.length).count { it == part }

  /**
   * One side with three traces: `swipe_then_long_click` and `swipe_then_click`, which share their
   * first step, and `back`. Every step settled and has a screenshot path; [edit] changes the steps
   * of a trace.
   */
  private fun side(
    edit: (String, List<StepCapture>) -> List<StepCapture> = { _, steps -> steps }
  ): Map<DisplayProfile, ProfileCaptures> {
    val traces =
      listOf(
        trace("swipe_then_long_click", SWIPE, LONG_CLICK),
        trace("swipe_then_click", SWIPE, CLICK),
        trace("back", UiAction.PressBack),
      )
    val edited = traces.map { it.copy(steps = edit(it.name, it.steps)) }
    return mapOf(PROFILE to ProfileCaptures(capture(), edited))
  }

  private fun trace(name: String, vararg actions: UiAction): TraceCapture =
    TraceCapture(
      name,
      capture(),
      steps =
        actions.mapIndexed { i, action ->
          StepCapture(
            action = action,
            resolution = TargetResolution.RESOLVED,
            settled = capture(),
            screenshot = "screenshots/$name/$i.png",
          )
        },
      initialScreenshot = "screenshots/$name/initial.png",
    )

  private var written = 0

  private fun write(name: String, side: Map<DisplayProfile, ProfileCaptures>): File {
    val sideDir = File(dir, name).let { if (it.exists()) File(dir, "${name}_${written++}") else it }
    check(sideDir.mkdirs())
    for ((profile, captures) in side) CaptureFiles.write(sideDir, profile, captures)
    return sideDir
  }

  private fun capture(left: Float = 10f, text: String = "Title"): CaptureResult {
    val aspect =
      TextAspect(
        NodeId("0/0"),
        PxRect(left, 10f, left + 200f, 40f),
        "text 0/0",
        text = text,
        lineCount = 1,
        firstBaseline = 34f,
        lastBaseline = 34f,
        style = TextStyle(color = RED, fontSize = 32f, fontWeight = 400, italic = false),
      )
    val state = ScreenState(listOf(aspect))
    val conditions = CaptureConditions(360, 640, 1f, CaptureConditions.LayoutDirection.LTR, false)
    return CaptureResult(2f, conditions, state, ProbedState(state, emptyList(), null, true))
  }

  private companion object {
    val PROFILE = DisplayProfile("compact", 360, 640, "xhdpi")
    val RED = Argb(0xFFFF0000.toInt())
    val SWIPE = UiAction.Swipe(UiTarget(text = "Item 1"), SwipeDirection.START)
    val LONG_CLICK = UiAction.LongClick(UiTarget(text = "Item 2"))
    val CLICK = UiAction.Click(UiTarget(text = "Item 2"))
    const val UNSETTLED = "the screen did not settle after the action"
  }
}
