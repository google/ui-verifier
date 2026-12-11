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

package com.google.uiverification.capture.compose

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.Comparison
import com.google.uiverification.aspect.DrawableAspect
import com.google.uiverification.capture.CaptureExtras
import com.google.uiverification.capture.ScreenCapture
import com.google.uiverification.capture.ScreenSettle
import com.google.uiverification.testing.TestMainLooper
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Verifies Compose OR-alternative drawable capture ([ComposeImageCapture.captureWithAlternatives]
 * and [ScreenCapture.capture]) on real Robolectric NATIVE rendering.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComposeDrawableAlternativeCaptureTest {

  private lateinit var activity: ComponentActivity

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
  }

  @Test
  fun backgroundAndBorder_emitsIndividualDrawablesAndMatchingCompositeAlternative() {
    val shape = RoundedCornerShape(12.dp)
    val split =
      capture(Comparison.COMPOSE_TO_COMPOSE) {
        Box(
          Modifier.size(300.dp, 200.dp)
            .background(BG_COLOR, shape)
            .border(1.dp, BORDER_COLOR, shape)
        )
      }
    val unified =
      capture(Comparison.COMPOSE_TO_COMPOSE) {
        Box(
          Modifier.size(300.dp, 200.dp).drawWithCache {
            val outline = shape.createOutline(size, layoutDirection, this)
            val clip = Path().apply { addOutline(outline) }
            val strokePx = 1.dp.toPx()
            onDrawBehind {
              clipPath(clip) {
                drawRect(BG_COLOR)
                drawPath(clip, BORDER_COLOR, style = Stroke(width = strokePx * 2f))
              }
            }
          }
        )
      }

    val splitDrawables = split.aspectsOf<DrawableAspect>()
    assertThat(splitDrawables).hasSize(2)
    for (drawable in splitDrawables) {
      assertThat(drawable.perimeterFingerprint).isNotNull()
    }

    assertThat(split.state.drawableAlternatives).hasSize(1)
    val alt = split.state.drawableAlternatives.single()
    assertThat(alt.memberIndices).hasSize(2)
    for (index in alt.memberIndices) {
      assertThat(split.aspects[index]).isInstanceOf(DrawableAspect::class.java)
    }

    val unifiedDrawable = unified.aspectsOf<DrawableAspect>().single()
    assertThat(unified.state.drawableAlternatives).isEmpty()
    assertThat(unifiedDrawable.perimeterFingerprint).isNotNull()

    assertThat(alt.composite.bounds).isEqualTo(unifiedDrawable.bounds)
    assertThat(alt.composite.fingerprint.maxDifference(unifiedDrawable.fingerprint)).isAtMost(1)
    assertThat(
        alt.composite.perimeterFingerprint!!.maxDifference(unifiedDrawable.perimeterFingerprint!!)
      )
      .isAtMost(1)
  }

  @Test
  fun material3OutlinedCard_compositePreservesBorderOverBackground() {
    val outlined =
      capture(Comparison.COMPOSE_TO_COMPOSE) {
        MaterialTheme {
          OutlinedCard(
            modifier = Modifier.size(300.dp, 200.dp),
            colors = CardDefaults.outlinedCardColors(containerColor = Color.White),
            border = BorderStroke(1.dp, BORDER_COLOR),
          ) {}
        }
      }
    val borderless =
      capture(Comparison.COMPOSE_TO_COMPOSE) {
        MaterialTheme {
          Card(
            modifier = Modifier.size(300.dp, 200.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White),
          ) {}
        }
      }

    assertThat(outlined.state.drawableAlternatives).hasSize(1)
    val composite = outlined.state.drawableAlternatives.single().composite
    val borderlessDrawable = borderless.aspectsOf<DrawableAspect>().single()

    assertThat(composite.perimeterFingerprint).isNotNull()
    assertThat(borderlessDrawable.perimeterFingerprint).isNotNull()
    // Border must be painted ON TOP of the white container fill, not overwritten by it.
    assertThat(
        composite.perimeterFingerprint!!.maxDifference(borderlessDrawable.perimeterFingerprint!!)
      )
      .isAtLeast(2)
  }

  @Test
  fun paddingBetweenBackgroundAndBorder_emitsNoAlternative() {
    val result =
      capture(Comparison.COMPOSE_TO_COMPOSE) {
        Box(
          Modifier.size(120.dp, 60.dp).background(BG_COLOR).padding(8.dp).border(1.dp, BORDER_COLOR)
        )
      }

    assertThat(result.aspectsOf<DrawableAspect>()).hasSize(2)
    assertThat(result.state.drawableAlternatives).isEmpty()
  }

  @Test
  fun backgroundAndSmallCornerBadge_emitsNoAlternative() {
    val result =
      capture(Comparison.COMPOSE_TO_COMPOSE) {
        Box(
          Modifier.size(300.dp, 200.dp).background(Color.White).drawBehind {
            drawRect(
              Color.Red,
              topLeft = Offset(size.width - 16.dp.toPx(), 0f),
              size = Size(16.dp.toPx(), 16.dp.toPx()),
            )
          }
        )
      }

    assertThat(result.aspectsOf<DrawableAspect>()).hasSize(2)
    assertThat(result.state.drawableAlternatives).isEmpty()
  }

  @Test
  fun backgroundAndClickableIdleRipple_emitsSingleDrawableAndNoAlternative() {
    val result =
      capture(Comparison.COMPOSE_TO_COMPOSE) {
        MaterialTheme {
          val interactionSource = remember { MutableInteractionSource() }
          Box(
            Modifier.size(120.dp, 60.dp).background(BG_COLOR).clickable(
              interactionSource = interactionSource,
              indication = LocalIndication.current,
            ) {}
          )
        }
      }

    assertThat(result.aspectsOf<DrawableAspect>()).hasSize(1)
    assertThat(result.state.drawableAlternatives).isEmpty()
  }

  @Test
  fun migrationMode_emitsNoAlternativesAndNoPerimeterFingerprint() {
    val shape = RoundedCornerShape(12.dp)
    val result =
      capture(comparison = null) {
        Box(
          Modifier.size(120.dp, 60.dp).background(BG_COLOR, shape).border(1.dp, BORDER_COLOR, shape)
        )
      }

    val drawables = result.aspectsOf<DrawableAspect>()
    assertThat(drawables).hasSize(2)
    for (drawable in drawables) {
      assertThat(drawable.perimeterFingerprint).isNull()
    }
    assertThat(result.state.drawableAlternatives).isEmpty()
  }

  private fun capture(comparison: Comparison?, content: @Composable () -> Unit): CaptureResult {
    val root =
      ComposeView(activity).apply { setContent { Box(Modifier.fillMaxSize()) { content() } } }
    activity.setContentView(root)
    check(ScreenSettle.settle(root, TestMainLooper::idle))
    return ScreenCapture.capture(root, extras = CaptureExtras(comparison = comparison))
  }

  private companion object {
    val BG_COLOR = Color(0xFF1E88E5)
    val BORDER_COLOR = Color(0xFFE53935)
  }
}
