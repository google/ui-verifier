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

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.CaptureJson
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.Comparison
import com.google.uiverification.aspect.DrawableAspect
import com.google.uiverification.capture.CaptureExtras
import com.google.uiverification.capture.ScreenSettle
import com.google.uiverification.capture.TextProbe
import com.google.uiverification.diff.Diff
import com.google.uiverification.diff.DiffReport
import com.google.uiverification.diff.Finding
import com.google.uiverification.diff.ImageDiff
import com.google.uiverification.diff.ReportText
import com.google.uiverification.diff.Verdict
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * End-to-end tests of deciding drawables in Compose-to-Compose comparisons (docs/diff.md,
 * "Drawables" and "Compose-to-Compose comparisons"): an equivalent `Modifier.background` against
 * `Modifier.drawBehind` / `Modifier.drawWithCache` matches, while mutants that change the color,
 * shape, inset, or drop the background are `UNMATCHED` on the developer verdict.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComposeDrawableEndToEndTest {

  private lateinit var activity: ComponentActivity

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
  }

  @Test
  fun backgroundMatchesEquivalentDrawBehind() {
    val report =
      compare(
        base = { Box(Modifier.size(80.dp).background(BLUE, CircleShape)) },
        candidate = {
          Box(
            Modifier.size(80.dp).drawBehind {
              drawOutline(CircleShape.createOutline(size, layoutDirection, this), BLUE)
            }
          )
        },
      )

    assertWithMessage(ReportText.summary(report))
      .that(report.developerVerdict)
      .isEqualTo(Verdict.MATCHED)
    assertThat(report.verdict).isEqualTo(Verdict.MATCHED)
    assertThat(report.unpairedDrawables).isEmpty()
    assertThat(report.findings.map { it.legacy }.filterIsInstance<DrawableAspect>()).isNotEmpty()
  }

  @Test
  fun gradientBackgroundMatchesEquivalentDrawWithCache() {
    val shape = RoundedCornerShape(12.dp)
    val colors = listOf(BLUE, TEAL)
    val report =
      compare(
        base = {
          Box(Modifier.size(120.dp, 60.dp).background(Brush.linearGradient(colors), shape))
        },
        candidate = {
          Box(
            Modifier.size(120.dp, 60.dp).drawWithCache {
              val outline = shape.createOutline(size, layoutDirection, this)
              val brush = Brush.linearGradient(colors)
              onDrawBehind { drawOutline(outline, brush) }
            }
          )
        },
      )

    assertWithMessage(ReportText.summary(report))
      .that(report.developerVerdict)
      .isEqualTo(Verdict.MATCHED)
    assertThat(report.verdict).isEqualTo(Verdict.MATCHED)
  }

  @Test
  fun wrongColorMutantIsUnmatched() {
    val report =
      compare(
        base = { Box(Modifier.size(80.dp).background(BLUE, CircleShape)) },
        candidate = {
          Box(
            Modifier.size(80.dp).drawBehind {
              drawOutline(CircleShape.createOutline(size, layoutDirection, this), RED)
            }
          )
        },
      )

    assertWithMessage(ReportText.summary(report))
      .that(report.developerVerdict)
      .isEqualTo(Verdict.UNMATCHED)
    assertThat(unmatchedDimensions(report)).contains(ImageDiff.FINGERPRINT)
  }

  @Test
  fun wrongShapeMutantIsUnmatched() {
    val report =
      compare(
        base = { Box(Modifier.size(80.dp).background(BLUE, CircleShape)) },
        candidate = { Box(Modifier.size(80.dp).drawBehind { drawRect(BLUE) }) },
      )

    assertWithMessage(ReportText.summary(report))
      .that(report.developerVerdict)
      .isEqualTo(Verdict.UNMATCHED)
    assertThat(unmatchedDimensions(report)).contains(ImageDiff.FINGERPRINT)
  }

  @Test
  fun insetMutantIsUnmatched() {
    val report =
      compare(
        base = { Box(Modifier.size(80.dp).background(BLUE, CircleShape)) },
        candidate = {
          Box(
            Modifier.size(80.dp).padding(4.dp).drawBehind {
              drawOutline(CircleShape.createOutline(size, layoutDirection, this), BLUE)
            }
          )
        },
      )

    assertWithMessage(ReportText.summary(report))
      .that(report.developerVerdict)
      .isEqualTo(Verdict.UNMATCHED)
    assertThat(unmatchedDimensions(report)).containsAtLeast("left", "top", "right", "bottom")
  }

  @Test
  fun missingBackgroundMutantIsUnmatched() {
    val report =
      compare(
        base = { Box(Modifier.size(80.dp).background(BLUE, CircleShape)) },
        candidate = { Box(Modifier.size(80.dp)) },
      )

    assertWithMessage(ReportText.summary(report))
      .that(report.developerVerdict)
      .isEqualTo(Verdict.UNMATCHED)
    assertThat(unmatchedDimensions(report)).contains(Finding.MISSING)
  }

  @Test
  fun migrationModeLeavesDrawablesReportOnly() {
    val report =
      compare(
        base = { Box(Modifier.size(80.dp).background(BLUE, CircleShape)) },
        candidate = { Box(Modifier.size(80.dp).drawBehind { drawRect(RED) }) },
        composeToCompose = false,
      )

    assertWithMessage(ReportText.summary(report))
      .that(report.developerVerdict)
      .isEqualTo(Verdict.MATCHED)
    assertThat(report.unpairedDrawables).isNotEmpty()
  }

  private fun compare(
    base: @Composable () -> Unit,
    candidate: @Composable () -> Unit,
    composeToCompose: Boolean = true,
  ): DiffReport {
    val extras =
      CaptureExtras(comparison = if (composeToCompose) Comparison.COMPOSE_TO_COMPOSE else null)
    val left = capture(base, extras)
    val right = capture(candidate, extras)
    return Diff.diff(left, right)
  }

  private fun capture(content: @Composable () -> Unit, extras: CaptureExtras): CaptureResult {
    activity.setContentView(ComposeView(activity).apply { setContent(content) })
    val root = activity.window.decorView
    val captured =
      TextProbe.capture(root, extras = extras) {
        ScreenSettle.settle(root, { shadowOf(Looper.getMainLooper()).idle() })
      }
    return CaptureJson.read(CaptureJson.write(captured))
  }

  private fun unmatchedDimensions(report: DiffReport): Set<String> {
    val dimensions = LinkedHashSet<String>()
    for (finding in report.findings) {
      for (check in finding.checks) {
        if (check.verdict == Verdict.UNMATCHED) dimensions += check.dimension
      }
    }
    return dimensions
  }

  private companion object {
    val BLUE = Color(0xFF1E88E5)
    val RED = Color(0xFFE53935)
    val TEAL = Color(0xFF00897B)
  }
}
