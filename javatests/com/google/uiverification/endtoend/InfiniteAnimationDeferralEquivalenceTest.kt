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

import androidx.activity.ComponentActivity
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.Comparison
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.capture.CaptureExtras
import com.google.uiverification.capture.FrameSampling
import com.google.uiverification.capture.TraceScenario
import com.google.uiverification.diff.Category
import com.google.uiverification.diff.Diff
import com.google.uiverification.diff.TraceDiff
import com.google.uiverification.diff.Verdict
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Verifies Compose-to-Compose equivalence when deferring animation state reads from composition to
 * draw/graphicsLayer phases, including infinite animations without an explicit [settleDurationMs].
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InfiniteAnimationDeferralEquivalenceTest {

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

  private val defaultMotionExtras =
    CaptureExtras(
      comparison = Comparison.COMPOSE_TO_COMPOSE,
      frames = FrameSampling(intervalMs = 64L, max = 8, infiniteAnimations = true),
      settleDurationMs = 500L,
    )

  private fun runCompose(
    name: String,
    actions: List<UiAction>,
    content: @Composable () -> Unit,
  ) =
    harness.run(name, actions, extras = defaultMotionExtras) { activity ->
      TraceScenario(harness.mountCompose(activity, content))
    }

  private fun assertMatched(
    name: String,
    actions: List<UiAction> = emptyList(),
    before: @Composable () -> Unit,
    after: @Composable () -> Unit,
  ) {
    val base = runCompose(name, actions, before)
    val fixed = runCompose(name, actions, after)
    val screenReport = Diff.diff(base.initial, fixed.initial)
    val traceReport = TraceDiff.diff(base, fixed)
    assertThat(screenReport.verdict(Category.COMPONENT)).isEqualTo(Verdict.MATCHED)
    assertThat(traceReport.verdict(Category.COMPONENT)).isEqualTo(Verdict.MATCHED)
    assertThat(traceReport.verdict(Category.BEHAVIOR)).isEqualTo(Verdict.MATCHED)
  }

  @Test
  fun infiniteRotate_deferredToGraphicsLayer_matches() {
    assertMatched(
      name = "infinite_rotate",
      before = {
        val t = rememberInfiniteTransition(label = "rot")
        val angle by
          t.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(1000, easing = LinearEasing)),
            label = "angle",
          )
        Box(Modifier.padding(24.dp).size(64.dp).rotate(angle).background(Color.Blue))
      },
      after = {
        val t = rememberInfiniteTransition(label = "rot")
        val angle =
          t.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(1000, easing = LinearEasing)),
            label = "angle",
          )
        Box(
          Modifier.padding(24.dp)
            .size(64.dp)
            .graphicsLayer { rotationZ = angle.value }
            .background(Color.Blue)
        )
      },
    )
  }

  @Test
  fun infiniteScale_deferredToGraphicsLayer_matches() {
    assertMatched(
      name = "infinite_scale",
      before = {
        val t = rememberInfiniteTransition(label = "scale")
        val s by
          t.animateFloat(
            initialValue = 0.8f,
            targetValue = 1.2f,
            animationSpec =
              infiniteRepeatable(tween(800, easing = LinearEasing), RepeatMode.Reverse),
            label = "s",
          )
        Box(Modifier.padding(24.dp).size(48.dp).scale(s).background(Color.Green))
      },
      after = {
        val t = rememberInfiniteTransition(label = "scale")
        val s =
          t.animateFloat(
            initialValue = 0.8f,
            targetValue = 1.2f,
            animationSpec =
              infiniteRepeatable(tween(800, easing = LinearEasing), RepeatMode.Reverse),
            label = "s",
          )
        Box(
          Modifier.padding(24.dp)
            .size(48.dp)
            .graphicsLayer {
              scaleX = s.value
              scaleY = s.value
            }
            .background(Color.Green)
        )
      },
    )
  }

  @Test
  fun infiniteAlphaBackground_deferredToDrawBehind_matches() {
    assertMatched(
      name = "infinite_shimmer_bg",
      before = {
        val t = rememberInfiniteTransition(label = "shimmer")
        val a by
          t.animateFloat(
            initialValue = 0.2f,
            targetValue = 0.9f,
            animationSpec =
              infiniteRepeatable(tween(1000, easing = LinearEasing), RepeatMode.Reverse),
            label = "a",
          )
        Box(Modifier.padding(16.dp).size(64.dp).background(Color.Gray.copy(alpha = a)))
      },
      after = {
        val t = rememberInfiniteTransition(label = "shimmer")
        val a =
          t.animateFloat(
            initialValue = 0.2f,
            targetValue = 0.9f,
            animationSpec =
              infiniteRepeatable(tween(1000, easing = LinearEasing), RepeatMode.Reverse),
            label = "a",
          )
        Box(
          Modifier.padding(16.dp).size(64.dp).drawBehind {
            drawRect(Color.Gray.copy(alpha = a.value))
          }
        )
      },
    )
  }

  @Test
  fun launchedEffectAnimatableLoop_deferredToDrawBehind_matches() {
    assertMatched(
      name = "launched_animatable_loop",
      before = {
        val anim = remember { Animatable(0.2f) }
        LaunchedEffect(Unit) {
          anim.animateTo(
            targetValue = 0.9f,
            animationSpec =
              infiniteRepeatable(tween(1000, easing = LinearEasing), RepeatMode.Reverse),
          )
        }
        Box(Modifier.padding(16.dp).size(64.dp).background(Color.Red.copy(alpha = anim.value)))
      },
      after = {
        val anim = remember { Animatable(0.2f) }
        LaunchedEffect(Unit) {
          anim.animateTo(
            targetValue = 0.9f,
            animationSpec =
              infiniteRepeatable(tween(1000, easing = LinearEasing), RepeatMode.Reverse),
          )
        }
        Box(
          Modifier.padding(16.dp).size(64.dp).drawBehind {
            drawRect(Color.Red.copy(alpha = anim.value))
          }
        )
      },
    )
  }

  @Test
  fun finiteAnimateFloatAsState_deferredToGraphicsLayer_matches() {
    assertMatched(
      name = "finite_alpha",
      actions = listOf(UiAction.Click(UiTarget(text = "Toggle"))),
      before = {
        var dim by remember { mutableStateOf(false) }
        val a by animateFloatAsState(targetValue = if (dim) 0.2f else 1f, tween(200), label = "a")
        Column(Modifier.padding(16.dp)) {
          Text("Toggle", modifier = Modifier.clickable { dim = !dim })
          Box(Modifier.size(48.dp).alpha(a).background(Color.Magenta))
        }
      },
      after = {
        var dim by remember { mutableStateOf(false) }
        val a = animateFloatAsState(targetValue = if (dim) 0.2f else 1f, tween(200), label = "a")
        Column(Modifier.padding(16.dp)) {
          Text("Toggle", modifier = Modifier.clickable { dim = !dim })
          Box(Modifier.size(48.dp).graphicsLayer { alpha = a.value }.background(Color.Magenta))
        }
      },
    )
  }

  @Test
  fun infiniteRotate_whenCallerLeftAutoAdvanceFalse_stillMatches() {
    rule.mainClock.autoAdvance = false
    try {
      infiniteRotate_deferredToGraphicsLayer_matches()
    } finally {
      rule.mainClock.autoAdvance = true
    }
  }

  @Test
  fun negativeControl_wrongDeferredColor_isUnmatched() {
    val base =
      runCompose("neg_color", emptyList()) {
        val t = rememberInfiniteTransition(label = "shimmer")
        val a by
          t.animateFloat(
            initialValue = 0.2f,
            targetValue = 0.9f,
            animationSpec =
              infiniteRepeatable(tween(1000, easing = LinearEasing), RepeatMode.Reverse),
            label = "a",
          )
        Box(Modifier.padding(16.dp).size(64.dp).background(Color.Red.copy(alpha = a)))
      }
    val broken =
      runCompose("neg_color", emptyList()) {
        val t = rememberInfiniteTransition(label = "shimmer")
        val a =
          t.animateFloat(
            initialValue = 0.2f,
            targetValue = 0.9f,
            animationSpec =
              infiniteRepeatable(tween(1000, easing = LinearEasing), RepeatMode.Reverse),
            label = "a",
          )
        Box(
          Modifier.padding(16.dp).size(64.dp).drawBehind {
            drawRect(Color.Blue.copy(alpha = a.value))
          }
        )
      }
    val screenReport = Diff.diff(base.initial, broken.initial)
    assertThat(screenReport.verdict(Category.COMPONENT)).isEqualTo(Verdict.UNMATCHED)
  }
}
