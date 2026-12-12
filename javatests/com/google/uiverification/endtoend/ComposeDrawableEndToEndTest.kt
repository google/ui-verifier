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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.CaptureJson
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.Comparison
import com.google.uiverification.aspect.DrawableAspect
import com.google.uiverification.aspect.NodeId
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
    // Only the View-origin DecorView window background remains report-only; the Compose drawable
    // itself is paired and deciding in report.findings.
    assertThat(report.unpairedDrawables.map { it.nodeId }.toSet()).containsExactly(NodeId("0"))
    assertThat(report.findings.map { it.legacy }.filterIsInstance<DrawableAspect>()).hasSize(1)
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

  @Test
  fun backgroundPlusBorderMatchesEquivalentDrawWithCache() {
    val shapes = listOf(RoundedCornerShape(12.dp), CircleShape)
    for (shape in shapes) {
      val report =
        compare(
          base = {
            Box(Modifier.size(300.dp, 200.dp).background(BLUE, shape).border(1.dp, RED, shape))
          },
          candidate = {
            Box(Modifier.size(300.dp, 200.dp).drawFilledAndBordered(BLUE, RED, 1.dp, shape))
          },
        )

      assertWithMessage(ReportText.summary(report))
        .that(report.developerVerdict)
        .isEqualTo(Verdict.MATCHED)
      assertThat(report.verdict).isEqualTo(Verdict.MATCHED)
    }
  }

  @Test
  fun drawWithCacheMatchesEquivalentBackgroundPlusBorder() {
    val shape = RoundedCornerShape(12.dp)
    val report =
      compare(
        base = { Box(Modifier.size(300.dp, 200.dp).drawFilledAndBordered(BLUE, RED, 1.dp, shape)) },
        candidate = {
          Box(Modifier.size(300.dp, 200.dp).background(BLUE, shape).border(1.dp, RED, shape))
        },
      )

    assertWithMessage(ReportText.summary(report))
      .that(report.developerVerdict)
      .isEqualTo(Verdict.MATCHED)
    assertThat(report.verdict).isEqualTo(Verdict.MATCHED)
  }

  @Test
  fun material3OutlinedCardMatchesEquivalentDrawWithCache() {
    val shape = RoundedCornerShape(12.dp)
    val report =
      compare(
        base = {
          MaterialTheme {
            Box(Modifier.fillMaxSize()) {
              OutlinedCard(
                modifier = Modifier.size(300.dp, 200.dp),
                shape = shape,
                colors = CardDefaults.outlinedCardColors(containerColor = Color.White),
                border = BorderStroke(1.dp, RED),
              ) {}
            }
          }
        },
        candidate = {
          MaterialTheme {
            Box(Modifier.fillMaxSize()) {
              Box(
                Modifier.size(300.dp, 200.dp).drawFilledAndBordered(Color.White, RED, 1.dp, shape)
              )
            }
          }
        },
      )

    assertWithMessage(ReportText.summary(report))
      .that(report.developerVerdict)
      .isEqualTo(Verdict.MATCHED)
    assertThat(report.verdict).isEqualTo(Verdict.MATCHED)
  }

  @Test
  fun stackedTranslucentBackgroundsMatchPreBlendedBackground() {
    val bottom = Color(0x801E88E5)
    val top = Color(0x80E53935)
    val preblended = top.compositeOver(bottom)
    val report =
      compare(
        base = { Box(Modifier.size(120.dp, 60.dp).background(bottom).background(top)) },
        candidate = { Box(Modifier.size(120.dp, 60.dp).background(preblended)) },
      )

    assertWithMessage(ReportText.summary(report))
      .that(report.developerVerdict)
      .isEqualTo(Verdict.MATCHED)
    assertThat(report.verdict).isEqualTo(Verdict.MATCHED)
  }

  @Test
  fun borderDeletedMutantIsUnmatchedOnLargeCard() {
    val shape = RoundedCornerShape(12.dp)
    val pairs = listOf(BLUE to RED, Color.White to M3_OUTLINE_VARIANT)
    for ((bg, border) in pairs) {
      val report =
        compare(
          base = {
            Box(Modifier.size(300.dp, 200.dp).background(bg, shape).border(1.dp, border, shape))
          },
          candidate = { Box(Modifier.size(300.dp, 200.dp).background(bg, shape)) },
        )

      assertWithMessage(ReportText.summary(report))
        .that(report.developerVerdict)
        .isEqualTo(Verdict.UNMATCHED)
    }
  }

  @Test
  fun borderDeletedInsideDrawWithCacheMutantIsUnmatchedOnLargeCard() {
    val shape = RoundedCornerShape(12.dp)
    val report =
      compare(
        base = { Box(Modifier.size(300.dp, 200.dp).drawFilledAndBordered(BLUE, RED, 1.dp, shape)) },
        candidate = {
          Box(
            Modifier.size(300.dp, 200.dp).drawWithCache {
              val outline = shape.createOutline(size, layoutDirection, this)
              onDrawBehind { drawOutline(outline, BLUE) }
            }
          )
        },
      )

    assertWithMessage(ReportText.summary(report))
      .that(report.developerVerdict)
      .isEqualTo(Verdict.UNMATCHED)
    assertThat(unmatchedDimensions(report)).contains(ImageDiff.PERIMETER_FINGERPRINT)
  }

  @Test
  fun borderColorAndCornerRadiusMutantsAreUnmatchedOnConsolidatedDrawWithCache() {
    val shape = RoundedCornerShape(12.dp)
    val wrongColor =
      compare(
        base = {
          Box(Modifier.size(300.dp, 200.dp).background(BLUE, shape).border(1.dp, RED, shape))
        },
        candidate = {
          Box(Modifier.size(300.dp, 200.dp).drawFilledAndBordered(BLUE, TEAL, 1.dp, shape))
        },
      )
    assertWithMessage(ReportText.summary(wrongColor))
      .that(wrongColor.developerVerdict)
      .isEqualTo(Verdict.UNMATCHED)

    val wrongRadius =
      compare(
        base = {
          Box(Modifier.size(300.dp, 200.dp).background(BLUE, shape).border(1.dp, RED, shape))
        },
        candidate = {
          Box(
            Modifier.size(300.dp, 200.dp)
              .drawFilledAndBordered(BLUE, RED, 1.dp, RoundedCornerShape(4.dp))
          )
        },
      )
    assertWithMessage(ReportText.summary(wrongRadius))
      .that(wrongRadius.developerVerdict)
      .isEqualTo(Verdict.UNMATCHED)
  }

  @Test
  fun smallCornerBadgeDeletedMutantIsUnmatched() {
    val report =
      compare(
        base = {
          Box(
            Modifier.size(300.dp, 200.dp).background(Color.White).drawBehind {
              drawRect(
                RED,
                topLeft = Offset(size.width - 16.dp.toPx(), 0f),
                size = Size(16.dp.toPx(), 16.dp.toPx()),
              )
            }
          )
        },
        candidate = { Box(Modifier.size(300.dp, 200.dp).background(Color.White)) },
      )

    assertWithMessage(ReportText.summary(report))
      .that(report.developerVerdict)
      .isEqualTo(Verdict.UNMATCHED)
    assertThat(unmatchedDimensions(report)).contains(Finding.MISSING)
  }

  @Test
  fun backgroundWithPaddingAndBorderIsNotMergedAcrossCoordinates() {
    val report =
      compare(
        base = {
          Box(Modifier.size(120.dp, 60.dp).background(BLUE).padding(8.dp).border(1.dp, RED))
        },
        candidate = { Box(Modifier.size(120.dp, 60.dp).background(BLUE)) },
      )

    assertWithMessage(ReportText.summary(report))
      .that(report.developerVerdict)
      .isEqualTo(Verdict.UNMATCHED)
    assertThat(unmatchedDimensions(report)).contains(Finding.MISSING)
  }

  @Test
  fun backgroundWithClickableRippleMatchesItself() {
    val content: @Composable () -> Unit = {
      MaterialTheme {
        val interactionSource = remember { MutableInteractionSource() }
        Box(
          Modifier.size(120.dp, 60.dp).background(BLUE).clickable(
            interactionSource = interactionSource,
            indication = LocalIndication.current,
          ) {}
        )
      }
    }
    val report = compare(base = content, candidate = content)

    assertWithMessage(ReportText.summary(report))
      .that(report.developerVerdict)
      .isEqualTo(Verdict.MATCHED)
    assertThat(report.verdict).isEqualTo(Verdict.MATCHED)
  }

  private fun Modifier.drawFilledAndBordered(
    bg: Color,
    border: Color,
    borderWidth: Dp,
    shape: Shape,
  ): Modifier = drawWithCache {
    val outline = shape.createOutline(size, layoutDirection, this)
    val clip = Path().apply { addOutline(outline) }
    val strokePx = borderWidth.toPx()
    onDrawBehind {
      clipPath(clip) {
        drawRect(bg)
        drawPath(clip, border, style = Stroke(width = strokePx * 2f))
      }
    }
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
    val M3_OUTLINE_VARIANT = Color(0xFFCAC4D0)
  }
}
