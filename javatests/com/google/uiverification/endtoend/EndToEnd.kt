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

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Rect
import android.os.Build
import android.os.Looper
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inspector.WindowInspector
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.Argb
import com.google.uiverification.aspect.CaptureJson
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.capture.CaptureExtras
import com.google.uiverification.capture.ScreenSettle
import com.google.uiverification.capture.TextProbe
import com.google.uiverification.capture.view.material.MaterialAdapters
import com.google.uiverification.diff.Diff
import com.google.uiverification.diff.DiffConfig
import com.google.uiverification.diff.DiffReport
import com.google.uiverification.diff.ReportText
import com.google.uiverification.diff.Verdict
import kotlin.math.abs
import org.robolectric.Shadows.shadowOf

/**
 * Runs a legacy View screen and a migrated Compose screen through the whole oracle, as an
 * evaluation does: each screen is shown alone on a white window, captured as it is and with the
 * emptiness of its text fields flipped ([TextProbe], which settles each state with [ScreenSettle]
 * and captures it with `ScreenCapture` and the Material adapters), written to JSON and read back
 * ([CaptureJson]), and the two captures are diffed ([Diff]).
 *
 * It also records the red ink of a hardware rendering of each screen, so that a test can check that
 * a case really draws the same text on both sides (overview.md R1). This class sets no color: each
 * test draws the text it checks in red ([redInk]). The ink is that of every window of the screen,
 * composed in z-order at each window's position, as the capture is.
 *
 * Both screens are captured with the default class list of `Exclusions.DEFAULT_CLASSES`: `WebView`,
 * Play services `MapView`, `SurfaceView`, `TextureView`, CameraX `PreviewView`, and Play services
 * `AdView` and `BaseAdView`, with their subclasses, which draw nothing the capture can read and
 * have no Compose equivalent. A View of a listed class, or one marked with `verifierSkip`, is an
 * excluded region: the diff honors it only where both screens declare overlapping regions, for the
 * categories both declare, and the report lists every region (docs/diff.md, "Declared exclusions").
 * A test that needs another list passes it to `TextProbe.capture(excluded = ...)`.
 *
 * Test only ([TestOnly]): this harness exists for the end-to-end tests in this directory and is
 * compiled only into their test targets; it is not an API of the oracle. An evaluation runs the
 * same steps from its own code. Showing both screens one after the other in one Robolectric
 * activity, and recording red ink, are choices of these tests.
 *
 * @param idle waits until the screen's work is done, as `ScreenSettle.settle` needs it: by default
 *   Robolectric's looper idle; a test with a Compose `Popup` or `DropdownMenu` passes its
 *   `ComposeTestRule.waitForIdle`, since the popup's frame polling never lets the looper idle (see
 *   docs/capture_timing.md).
 */
@TestOnly
internal class EndToEnd(
  private val activity: ComponentActivity,
  private val idle: () -> Unit = { shadowOf(Looper.getMainLooper()).idle() },
  private val extras: CaptureExtras = defaultExtras(),
) {

  /**
   * One screen: its capture after the JSON round trip, its red ink, and its red ink with the
   * emptiness of its fields flipped (state B).
   */
  class Screen(val capture: CaptureResult, val ink: Ink?, val probedInk: Ink?)

  /** The diff of two screens. */
  class Result(val legacy: Screen, val migrated: Screen, val report: DiffReport) {
    val summary: String
      get() =
        "${ReportText.summary(report)}\nlegacyInk=${legacy.ink}\nmigratedInk=${migrated.ink}" +
          "\nlegacy=${legacy.capture.aspects}\nmigrated=${migrated.capture.aspects}" +
          "\nprobedLegacy=${legacy.capture.probed}\nprobedMigrated=${migrated.capture.probed}" +
          "\nprobedLegacyInk=${legacy.probedInk}\nprobedMigratedInk=${migrated.probedInk}"

    /** The dimensions of every deciding check with [verdict]. */
    fun dimensions(verdict: Verdict): Set<String> {
      val dimensions = LinkedHashSet<String>()
      val all = report.findings + report.probedFindings + report.states + report.probedStates
      for (finding in all) {
        for (check in finding.checks) {
          if (check.verdict == verdict) dimensions += check.dimension
        }
      }
      for (check in report.screenChecks) {
        if (check.verdict == verdict) dimensions += check.dimension
      }
      return dimensions
    }

    /**
     * The dimensions of every check with [verdict] of the report-only affordance findings, in both
     * states. They do not decide [DiffReport.verdict], so the tests read them here.
     */
    fun affordanceDimensions(verdict: Verdict): Set<String> {
      val dimensions = LinkedHashSet<String>()
      for (finding in report.affordances + report.probedAffordances) {
        for (check in finding.checks) {
          if (check.verdict == verdict) dimensions += check.dimension
        }
      }
      return dimensions
    }
  }

  /**
   * The box of the red pixels in window pixels, and the bottom of the first band of rows with red
   * pixels, which is the bottom of the first line's ink.
   *
   * It also keeps the red pixels themselves, so that a mutant can check where its ink changed
   * ([pixelsOutside], [pixelsDifferentFrom]), and [color], the most saturated red pixel, which is
   * the text color where the text covers a whole pixel.
   */
  class Ink(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val firstLineBottom: Float,
    val color: Int,
    private val pixels: Set<Int>,
  ) {
    /** The number of red pixels. */
    val pixelCount: Int
      get() = pixels.size

    /** Whether every edge is within one pixel of [other]'s. */
    fun isNear(other: Ink?): Boolean {
      if (other == null) return false
      val pairs =
        listOf(
          left to other.left,
          top to other.top,
          right to other.right,
          bottom to other.bottom,
          firstLineBottom to other.firstLineBottom,
        )
      for ((a, b) in pairs) {
        if (abs(a - b) > INK_TOLERANCE_PX) return false
      }
      return true
    }

    /**
     * The one-sided count of red pixels of `this` ink that have no red pixel of [other] (shifted by
     * [dxPx] and [dyPx] window pixels) within one pixel in each direction.
     *
     * Because this check is directional (`this \ other`), `base.pixelsOutside(changed) == 0` means
     * every pixel of `base` is still covered by `changed`, while `changed.pixelsOutside(base) > 0`
     * means `changed` drew additional pixels outside `base`. For a symmetric comparison of both
     * directions, see [pixelsDifferentFrom].
     */
    fun pixelsOutside(other: Ink, dxPx: Int = 0, dyPx: Int = 0): Int {
      var outside = 0
      for (pixel in pixels) {
        val x = pixel % KEY_STRIDE - dxPx
        val y = pixel / KEY_STRIDE - dyPx
        if (!other.hasPixelNear(x, y)) outside++
      }
      return outside
    }

    /**
     * The symmetric count of red pixels of either ink that have no red pixel of the other within
     * one pixel in each direction (`pixelsOutside(other) + other.pixelsOutside(this)`). Two
     * drawings of the same glyphs at the same place have none.
     */
    fun pixelsDifferentFrom(other: Ink): Int = pixelsOutside(other) + other.pixelsOutside(this)

    /**
     * The number of pixels of either ink outside the other's once the two are aligned by the top
     * left corners of their boxes, in both directions.
     */
    fun pixelsAwayAligned(other: Ink): Int {
      val dxPx = pixelLeft() - other.pixelLeft()
      val dyPx = pixelTop() - other.pixelTop()
      return pixelsOutside(other, dxPx, dyPx) + other.pixelsOutside(this, -dxPx, -dyPx)
    }

    private fun hasPixelNear(x: Int, y: Int): Boolean {
      for (ny in y - 1..y + 1) {
        for (nx in x - 1..x + 1) {
          if (nx >= 0 && ny >= 0 && key(nx, ny) in pixels) return true
        }
      }
      return false
    }

    private fun pixelLeft(): Int = pixels.minOf { it % KEY_STRIDE }

    private fun pixelTop(): Int = pixels.minOf { it / KEY_STRIDE }

    override fun toString(): String =
      "Ink(left=$left, top=$top, right=$right, bottom=$bottom, " +
        "firstLineBottom=$firstLineBottom, color=#${Integer.toHexString(color)}, " +
        "pixels=$pixelCount)"
  }

  /**
   * How a mutant changes the red ink of the screen it mutates, compared with the ink of the screen
   * it was made from. A mutant checks it before its verdict, so that the pixels show that the
   * mutation changed the drawing as intended and nothing else (overview.md R1). Edges are compared
   * within the ink tolerance, the one of [Ink.isNear].
   */
  sealed class InkChange {
    /** Whether [changed], the mutant's ink, differs from [base] as this change says. */
    abstract fun holds(base: Ink, changed: Ink?): Boolean

    /**
     * The mutation draws nothing in red: the edges within the tolerance and the same color, for a
     * mutant of what is not drawn in red, such as an affordance.
     */
    data object Same : InkChange() {
      override fun holds(base: Ink, changed: Ink?): Boolean =
        base.isNear(changed) && base.color == changed?.color
    }

    /**
     * The ink moved by [dx] and [dy] pixels: every edge moved by that within the tolerance, the
     * same pixels once the boxes are aligned, and the same color.
     */
    data class Moved(val dx: Int, val dy: Int) : InkChange() {
      override fun holds(base: Ink, changed: Ink?): Boolean {
        if (changed?.color != base.color) return false
        val edges =
          listOf(
            changed.left - base.left to dx,
            changed.right - base.right to dx,
            changed.top - base.top to dy,
            changed.bottom - base.bottom to dy,
          )
        for ((moved, expected) in edges) {
          if (abs(moved - expected) > INK_TOLERANCE_PX) return false
        }
        return changed.pixelsAwayAligned(base) == 0
      }
    }

    /** The same pixels within one pixel, drawn in [color] instead of the color of the base. */
    data class Recolored(val color: Int) : InkChange() {
      override fun holds(base: Ink, changed: Ink?): Boolean =
        changed != null &&
          changed.isNear(base) &&
          changed.pixelsDifferentFrom(base) == 0 &&
          base.color != color &&
          changed.color == color
    }

    /**
     * Other glyphs in the same color: one ink has pixels outside the other's. If [sameBox], the
     * edges are within the tolerance, as for a text of the same extent with other letters.
     */
    data class OtherGlyphs(val sameBox: Boolean) : InkChange() {
      override fun holds(base: Ink, changed: Ink?): Boolean =
        changed != null &&
          (!sameBox || changed.isNear(base)) &&
          changed.color == base.color &&
          changed.pixelsDifferentFrom(base) > 0
    }

    /**
     * Larger glyphs: the width and the height each larger by more than the tolerance. The left edge
     * may move, since the side bearing of the first glyph grows with the size.
     */
    data object Larger : InkChange() {
      override fun holds(base: Ink, changed: Ink?): Boolean =
        changed != null &&
          (changed.right - changed.left) - (base.right - base.left) > INK_TOLERANCE_PX &&
          (changed.bottom - changed.top) - (base.bottom - base.top) > INK_TOLERANCE_PX
    }

    /**
     * Heavier glyphs: the left, top, and bottom edges within the tolerance, the right edge not
     * farther left, more red pixels, and some of them outside the base. A heavier weight thickens
     * the strokes more than it widens the text, which is 1 px wider at xhdpi.
     */
    data object Heavier : InkChange() {
      override fun holds(base: Ink, changed: Ink?): Boolean =
        changed != null &&
          abs(changed.left - base.left) <= INK_TOLERANCE_PX &&
          abs(changed.top - base.top) <= INK_TOLERANCE_PX &&
          abs(changed.bottom - base.bottom) <= INK_TOLERANCE_PX &&
          changed.right >= base.right - INK_TOLERANCE_PX &&
          changed.pixelCount > base.pixelCount &&
          changed.pixelsOutside(base) > 0
    }

    /**
     * Ink added: every pixel of the base is still drawn within one pixel, and some pixels are
     * outside it. The colors are not compared: a thin glyph may cover no whole pixel, so that its
     * most saturated pixel is not the text color.
     */
    data object Added : InkChange() {
      override fun holds(base: Ink, changed: Ink?): Boolean =
        changed != null && base.pixelsOutside(changed) == 0 && changed.pixelsOutside(base) > 0
    }

    /**
     * A shorter ink, as when a text above another is removed and the other moves up: the height is
     * smaller by more than the tolerance, and the bottom edge higher by more than it.
     */
    data object Shorter : InkChange() {
      override fun holds(base: Ink, changed: Ink?): Boolean =
        changed != null &&
          (base.bottom - base.top) - (changed.bottom - changed.top) > INK_TOLERANCE_PX &&
          base.bottom - changed.bottom > INK_TOLERANCE_PX
    }

    /** Nothing red is drawn any more. */
    data object Gone : InkChange() {
      override fun holds(base: Ink, changed: Ink?): Boolean = changed == null
    }
  }

  /** Checks that [base] is drawn and that [changed] differs from it as [change] says. */
  fun assertInk(summary: String, change: InkChange, base: Ink?, changed: Ink?) {
    assertWithMessage("$summary\nthe screen the mutant is made from must draw red ink")
      .that(base)
      .isNotNull()
    val drawnBase = checkNotNull(base) { "Base screen drew no red ink" }
    val away =
      if (changed == null) {
        ""
      } else {
        "\npixels outside: mutant ${changed.pixelsOutside(drawnBase)}, " +
          "base ${drawnBase.pixelsOutside(changed)}"
      }
    assertWithMessage(
        "$summary\nbase=$drawnBase\nmutant=$changed$away\nthe ink must change as $change"
      )
      .that(change.holds(drawnBase, changed))
      .isTrue()
  }

  /**
   * Shows [legacy] and then [migrated], and diffs their captures.
   *
   * @param dismissLegacy closes what [legacy] opened besides its View, such as a dialog or a popup,
   *   before the migrated screen is shown. A Compose dialog or popup closes with its composition
   *   when the next screen replaces the content.
   */
  fun diff(
    legacy: (Context) -> View,
    migrated: @Composable () -> Unit,
    dismissLegacy: () -> Unit = {},
    config: DiffConfig = DiffConfig.load(System.getProperties()),
  ): Result {
    val legacyRoot = mountView(legacy)
    val legacyScreen =
      try {
        capture(legacyRoot)
      } finally {
        dismissLegacy()
        idle()
      }
    val migratedScreen = showCompose(migrated)
    return Result(
      legacyScreen,
      migratedScreen,
      Diff.diff(legacyScreen.capture, migratedScreen.capture, config = config),
    )
  }

  /**
   * Diffs [legacy] against [migrated] and checks that the two screens draw the same red ink, that
   * the diff matches them, and that the report-only affordance findings are unmatched on exactly
   * [reportOnly], by default on nothing. [also] checks more of the result.
   */
  fun assertMatched(
    legacy: (Context) -> View,
    migrated: @Composable () -> Unit,
    reportOnly: Set<String> = emptySet(),
    dismissLegacy: () -> Unit = {},
    also: (Result) -> Unit = {},
  ) {
    val result = diff(legacy, migrated, dismissLegacy)
    assertWithMessage("${result.summary}\nthe screens must draw the same ink")
      .that(result.migrated.ink?.isNear(result.legacy.ink))
      .isTrue()
    assertWithMessage(result.summary).that(result.report.verdict).isEqualTo(Verdict.MATCHED)
    assertWithMessage("${result.summary}\nthe report-only affordances must differ only as expected")
      .that(result.affordanceDimensions(Verdict.UNMATCHED))
      .containsExactlyElementsIn(reportOnly)
    also(result)
  }

  /**
   * Diffs [legacy] against [migrated], a mutant of it, and checks that the mutant's red ink differs
   * from the legacy ink as [ink] says, that the screen is unmatched, and that every dimension in
   * [dimensions] is among the unmatched checks. If [only], no other dimension may be unmatched.
   * [also] checks more of the result.
   *
   * The legacy ink stands for the ink of the screen the mutant was made from: each mutant is made
   * from a migrated screen that an equivalent case shows to draw the legacy ink.
   */
  fun assertUnmatched(
    legacy: (Context) -> View,
    migrated: @Composable () -> Unit,
    dimensions: Set<String>,
    ink: InkChange,
    only: Boolean = false,
    dismissLegacy: () -> Unit = {},
    also: (Result) -> Unit = {},
  ) {
    val result = diff(legacy, migrated, dismissLegacy)
    assertInk(result.summary, ink, base = result.legacy.ink, changed = result.migrated.ink)
    assertWithMessage(result.summary).that(result.report.verdict).isEqualTo(Verdict.UNMATCHED)
    val unmatched = result.dimensions(Verdict.UNMATCHED)
    if (only) {
      assertWithMessage(result.summary).that(unmatched).containsExactlyElementsIn(dimensions)
    } else {
      assertWithMessage(result.summary).that(unmatched).containsAtLeastElementsIn(dimensions)
    }
    also(result)
  }

  /**
   * Diffs [legacy] against [migrated], a mutant of it that changes only an affordance, and checks
   * that the mutant's red ink differs from the legacy ink as [ink] says, that the screen is still
   * matched, since affordance findings are report-only, and that the report-only affordance
   * findings are unmatched on exactly [dimensions]. [also] checks more of the result.
   */
  fun assertAffordanceUnmatched(
    legacy: (Context) -> View,
    migrated: @Composable () -> Unit,
    dimensions: Set<String>,
    ink: InkChange,
    also: (Result) -> Unit = {},
  ) {
    val result = diff(legacy, migrated)
    assertInk(result.summary, ink, base = result.legacy.ink, changed = result.migrated.ink)
    assertWithMessage(result.summary).that(result.report.verdict).isEqualTo(Verdict.MATCHED)
    assertWithMessage(result.summary)
      .that(result.affordanceDimensions(Verdict.UNMATCHED))
      .containsExactlyElementsIn(dimensions)
    also(result)
  }

  fun showView(content: (Context) -> View): Screen = capture(mountView(content))

  private fun mountView(content: (Context) -> View): FrameLayout {
    val root = FrameLayout(activity).apply { setBackgroundColor(AndroidColor.WHITE) }
    val view = content(activity)
    root.addView(view, view.layoutParams ?: FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
    activity.setContentView(root)
    return root
  }

  fun showCompose(content: @Composable () -> Unit): Screen {
    val root =
      ComposeView(activity).apply {
        setContent { Box(Modifier.fillMaxSize().background(Color.White)) { content() } }
      }
    activity.setContentView(root)
    return capture(root)
  }

  private fun capture(root: View): Screen {
    // TextProbe settles state A, then state B, then the restored state A.
    var settles = 0
    var probedInk: Ink? = null
    val capture =
      TextProbe.capture(root, MaterialAdapters.ALL, extras = extras) {
        val settled = ScreenSettle.settle(root, idle)
        settles++
        if (settles == 2) probedInk = redInk()
        settled
      }
    return Screen(CaptureJson.read(CaptureJson.write(capture)), redInk(), probedInk)
  }

  /**
   * The red ink of a hardware rendering of the screen, or `null` if nothing red is drawn: every
   * window of the process that is attached, visible, and has a size, each rendered with `PixelCopy`
   * and drawn at its position on the screen, in the order the windows were added (the z-order for
   * an activity, then a dialog, then a popup).
   *
   * Red is the color of the text under test, set by each test in its own screens (for example
   * `setTextColor(Color.RED)` and `TextStyle(color = Color.Red)`). Nothing else that the tests draw
   * on the white window is red, so the red pixels are the ink of the text under test.
   */
  private fun redInk(): Ink? {
    val decor = activity.window.decorView
    val bitmap = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    for (root in WindowInspector.getGlobalWindowViews()) {
      if (!root.isAttachedToWindow || root.visibility != View.VISIBLE) continue
      if (root.width <= 0 || root.height <= 0) continue
      val window = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
      copyWindow(root, window)
      val location = IntArray(2)
      root.getLocationOnScreen(location)
      canvas.drawBitmap(window, location[0].toFloat(), location[1].toFloat(), null)
      window.recycle()
    }
    val width = bitmap.width
    val height = bitmap.height
    val argb = IntArray(width * height)
    bitmap.getPixels(argb, 0, width, 0, 0, width, height)
    bitmap.recycle()
    var left = Int.MAX_VALUE
    var top = Int.MAX_VALUE
    var right = Int.MIN_VALUE
    var bottom = Int.MIN_VALUE
    var inFirstLine = false
    var firstLineBottom: Int? = null
    var color = 0
    var colorRedness = Int.MIN_VALUE
    val pixels = HashSet<Int>()
    for (y in 0 until height) {
      var rowHasInk = false
      for (x in 0 until width) {
        val p = argb[y * width + x]
        val redness = Argb(p).redLead
        if (redness < INK_LEAD) continue
        rowHasInk = true
        left = minOf(left, x)
        top = minOf(top, y)
        right = maxOf(right, x + 1)
        bottom = maxOf(bottom, y + 1)
        pixels += key(x, y)
        if (redness > colorRedness) {
          colorRedness = redness
          color = p
        }
      }
      // The first line ends at the first row without ink after a row with ink.
      if (rowHasInk && firstLineBottom == null) inFirstLine = true
      if (!rowHasInk && inFirstLine) {
        inFirstLine = false
        firstLineBottom = y
      }
    }
    if (left > right) return null
    return Ink(
      left.toFloat(),
      top.toFloat(),
      right.toFloat(),
      bottom.toFloat(),
      (firstLineBottom ?: bottom).toFloat(),
      color,
      pixels,
    )
  }

  /**
   * Renders the window of [root] into [bitmap]. `PixelCopy.Request.ofWindow` (API 34, the level the
   * tests run at) takes any window's root View; the older `PixelCopy.request(Window, ...)` needs a
   * `Window`, which a popup does not have.
   */
  private fun copyWindow(root: View, bitmap: Bitmap) {
    check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      "The end-to-end tests render windows with PixelCopy.Request, API 34"
    }
    val request =
      PixelCopy.Request.Builder.ofWindow(root)
        .setSourceRect(Rect(0, 0, root.width, root.height))
        .setDestinationBitmap(bitmap)
        .build()
    var status = -1
    PixelCopy.request(request, { it.run() }, { status = it.status })
    idle()
    check(status == PixelCopy.SUCCESS) { "PixelCopy failed: $status" }
  }

  fun px(dp: Int): Int = (dp * activity.resources.displayMetrics.density).toInt()

  internal companion object {
    /** One pixel. */
    const val INK_TOLERANCE_PX = 1f

    /**
     * How much redder than green and blue a pixel must be to count as red ink, including
     * anti-aliased glyph edges over a light background.
     */
    const val INK_LEAD = 60

    /** A red distinct from `Color.RED` (`0xFFFF0000`) whose [Argb.redLead] is above [INK_LEAD]. */
    const val OTHER_RED = 0xFFCC0000.toInt()

    fun defaultExtras(): CaptureExtras =
      CaptureExtras(
        accessibility = System.getProperty("ui_verification.accessibility") == "true",
        testSelectors = System.getProperty("ui_verification.test_selectors") == "true",
      )

    /** Larger than any window dimension in pixels, to key a pixel by its position. */
    const val KEY_STRIDE = 1 shl 15

    fun key(x: Int, y: Int): Int = y * KEY_STRIDE + x
  }
}
