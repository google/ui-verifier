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

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.Comparison
import com.google.uiverification.aspect.UnverifiedAspect
import com.google.uiverification.capture.CaptureExtras
import com.google.uiverification.capture.ScreenCapture
import com.google.uiverification.capture.view.ViewNode
import com.google.uiverification.capture.view.ViewTraversal
import kotlin.math.roundToInt
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Checks against real pixels when an offscreen layer cuts off descendants drawn outside a Compose
 * node, and that [ComposeTraversal] reports only the part that is left.
 *
 * Modeled after `ViewTraversalLayerPixelTest`. See `docs/visibility_capture.md`, "Experiment:
 * offscreen layers in Compose".
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComposeTraversalLayerPixelTest {

  @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

  // Base scene: 50x50 px (25x25 dp) red child at x = 80..130 px in a 100x100 px (50x50 dp) parent,
  // so x = 100..130 px is outside the parent. Without a layer, Compose does not clip children.

  @Test
  fun withoutLayerChildOutsideParentIsDrawn() {
    val scene = overflowingChild()

    assertThat(scene.isRed(99, 25)).isTrue()
    assertThat(scene.isRed(100, 25)).isTrue()
    assertThat(scene.childVisibleWidthPx()).isEqualTo(50f)
  }

  @Test
  fun parentAlphaCutsChildAtParentEdge() {
    val scene = overflowingChild(parentModifier = Modifier.alpha(0.5f))

    assertThat(scene.isRed(99, 25)).isTrue()
    assertThat(scene.isRed(100, 25)).isFalse()
    assertThat(scene.childVisibleWidthPx()).isEqualTo(20f)
  }

  @Test
  fun parentGraphicsLayerAlphaCutsChildAtParentEdge() {
    val scene = overflowingChild(parentModifier = Modifier.graphicsLayer(alpha = 0.5f))

    assertThat(scene.isRed(99, 25)).isTrue()
    assertThat(scene.isRed(100, 25)).isFalse()
    assertThat(scene.childVisibleWidthPx()).isEqualTo(20f)
  }

  @Test
  fun parentGraphicsLayerLambdaAlphaCutsChildButIsUnverified() {
    val scene = overflowingChild(parentModifier = Modifier.graphicsLayer { alpha = 0.5f })

    assertThat(scene.isRed(99, 25)).isTrue()
    assertThat(scene.isRed(100, 25)).isFalse()
    // The block form is an unknown layer: the child is reported uncut and unverified.
    assertThat(scene.childVisibleWidthPx()).isEqualTo(50f)
    assertThat(scene.childVisibilityUnverified()).isEqualTo(ComposeTraversal.UNKNOWN_LAYER)
  }

  @Test
  fun parentGraphicsLayerAutoStrategyAtHalfAlphaCutsChild() {
    val scene =
      overflowingChild(
        parentModifier =
          Modifier.graphicsLayer(alpha = 0.5f, compositingStrategy = CompositingStrategy.Auto)
      )

    assertThat(scene.isRed(99, 25)).isTrue()
    assertThat(scene.isRed(100, 25)).isFalse()
    assertThat(scene.childVisibleWidthPx()).isEqualTo(20f)
  }

  @Test
  fun parentGraphicsLayerModulateAlphaDoesNotCutChild() {
    val scene =
      overflowingChild(
        parentModifier =
          Modifier.graphicsLayer(
            alpha = 0.5f,
            compositingStrategy = CompositingStrategy.ModulateAlpha,
          )
      )

    assertThat(scene.isRed(99, 25)).isTrue()
    assertThat(scene.isRed(100, 25)).isTrue()
    assertThat(scene.childVisibleWidthPx()).isEqualTo(50f)
  }

  @Test
  fun parentGraphicsLayerModulateAlphaLambdaDoesNotCutChildButIsUnverified() {
    val scene =
      overflowingChild(
        parentModifier =
          Modifier.graphicsLayer {
            alpha = 0.5f
            compositingStrategy = CompositingStrategy.ModulateAlpha
          }
      )

    assertThat(scene.isRed(99, 25)).isTrue()
    assertThat(scene.isRed(100, 25)).isTrue()
    assertThat(scene.childVisibleWidthPx()).isEqualTo(50f)
    assertThat(scene.childVisibilityUnverified()).isEqualTo(ComposeTraversal.UNKNOWN_LAYER)
  }

  @Test
  fun softwareRenderingCutsChildEvenWithModulateAlpha() {
    // Records where software rendering differs from hardware rendering. The traversal follows
    // hardware rendering, so it reports the whole child.
    val scene =
      overflowingChild(
        parentModifier =
          Modifier.graphicsLayer(
            alpha = 0.5f,
            compositingStrategy = CompositingStrategy.ModulateAlpha,
          )
      )

    assertThat(scene.isRedInSoftware(99, 25)).isTrue()
    assertThat(scene.isRedInSoftware(100, 25)).isFalse()
    assertThat(scene.childVisibleWidthPx()).isEqualTo(50f)
  }

  @Test
  fun parentGraphicsLayerOffscreenAtFullAlphaCutsChild() {
    val scene =
      overflowingChild(
        parentModifier =
          Modifier.graphicsLayer(alpha = 1.0f, compositingStrategy = CompositingStrategy.Offscreen)
      )

    assertThat(scene.isRed(99, 25)).isTrue()
    assertThat(scene.isRed(100, 25)).isFalse()
    assertThat(scene.childVisibleWidthPx()).isEqualTo(20f)
  }

  @Test
  fun parentGraphicsLayerOffscreenLambdaCutsChildButIsUnverified() {
    val scene =
      overflowingChild(
        parentModifier =
          Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
      )

    assertThat(scene.isRed(99, 25)).isTrue()
    assertThat(scene.isRed(100, 25)).isFalse()
    // The block form is an unknown layer: the child is reported uncut and unverified.
    assertThat(scene.childVisibleWidthPx()).isEqualTo(50f)
    assertThat(scene.childVisibilityUnverified()).isEqualTo(ComposeTraversal.UNKNOWN_LAYER)
  }

  @Test
  fun parentGraphicsLayerAutoAtFullAlphaDoesNotCutChild() {
    val scene =
      overflowingChild(
        parentModifier =
          Modifier.graphicsLayer(alpha = 1.0f, compositingStrategy = CompositingStrategy.Auto)
      )

    assertThat(scene.isRed(99, 25)).isTrue()
    assertThat(scene.isRed(100, 25)).isTrue()
    assertThat(scene.childVisibleWidthPx()).isEqualTo(50f)
  }

  @Test
  fun childsOwnAlphaDoesNotCutTheChild() {
    val scene = overflowingChild(childModifier = Modifier.alpha(0.5f))

    assertThat(scene.isRed(115, 25)).isTrue()
    assertThat(scene.childVisibleWidthPx()).isEqualTo(50f)
  }

  @Test
  fun childsOwnGraphicsLayerOffscreenDoesNotCutTheChild() {
    val scene =
      overflowingChild(
        childModifier = Modifier.graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
      )

    assertThat(scene.isRed(115, 25)).isTrue()
    assertThat(scene.childVisibleWidthPx()).isEqualTo(50f)
  }

  @Test
  fun parentAlphaCutsGrandchild() {
    val scene = render {
      Box(Modifier.size(100.dp)) {
        Box(Modifier.size(50.dp).alpha(0.5f)) {
          Box(Modifier.size(25.dp)) {
            Box(Modifier.offset(x = 40.dp, y = 0.dp).size(25.dp).background(Color.Red))
          }
        }
      }
    }

    assertThat(scene.isRed(99, 25)).isTrue()
    assertThat(scene.isRed(100, 25)).isFalse()
    assertThat(scene.childVisibleWidthPx()).isEqualTo(20f)
  }

  @Test
  fun ancestorLayerCutsAtTheAncestorsEdgeNotTheParents() {
    val scene = render {
      Box(Modifier.size(100.dp).alpha(0.5f)) {
        Box(Modifier.size(50.dp)) {
          Box(Modifier.offset(x = 40.dp, y = 0.dp).size(25.dp).background(Color.Red))
        }
      }
    }

    assertThat(scene.isRed(115, 25)).isTrue()
    assertThat(scene.childVisibleWidthPx()).isEqualTo(50f)
  }

  @Test
  fun parentAlphaCutsChildOnTheLeftSide() {
    // Parent covers x = 50..100 dp (100..200 px), child at x = 35..60 dp (70..120 px).
    val scene =
      overflowingChild(
        parentModifier = Modifier.offset(x = 50.dp, y = 0.dp).alpha(0.5f),
        childOffset = (-15).dp,
      )

    assertThat(scene.isRed(99, 25)).isFalse()
    assertThat(scene.isRed(100, 25)).isTrue()
    assertThat(scene.childVisibleWidthPx()).isEqualTo(20f)
  }

  @Test
  fun scaledParentLayerCutsAtTheScaledEdge() {
    // Scaled by 0.5 from left edge, parent covers x = 0..25 dp (0..50 px) and child x = 20..32.5 dp
    // (40..65 px).
    val scene =
      overflowingChild(
        parentModifier =
          Modifier.graphicsLayer(
            scaleX = 0.5f,
            transformOrigin = TransformOrigin(0f, 0f),
            alpha = 0.5f,
          )
      )

    assertThat(scene.isRed(49, 25)).isTrue()
    assertThat(scene.isRed(50, 25)).isFalse()
    assertThat(scene.childVisibleWidthPx()).isEqualTo(10f)
  }

  @Test
  fun rotatedParentLayerCutsAtTheRotatedEdge() {
    // Rotated by 90 degrees around center (pivot 25, 25 dp), parent still covers 0..50 x 0..50 dp
    // (0..100 x 0..100 px).
    // Child (offset 40, 0 dp, size 25x25 dp) moves to x = 25..50 dp (50..100 px), y = 40..65 dp
    // (80..130 px).
    val scene =
      overflowingChild(parentModifier = Modifier.graphicsLayer(rotationZ = 90f, alpha = 0.5f))

    assertThat(scene.isRed(75, 99)).isTrue()
    assertThat(scene.isRed(75, 100)).isFalse()
    assertThat(scene.childVisibleRectPx()).isEqualTo(Rect(50, 80, 100, 100))
  }

  @Test
  fun obliquelyRotatedParentLayerIsApproximatedByItsBoundingBox() {
    val scene =
      overflowingChild(parentModifier = Modifier.graphicsLayer(rotationZ = 45f, alpha = 0.5f))

    val drawn = scene.redBoxPx()
    val reported = scene.childVisibleRectPx()
    assertThat(reported.contains(drawn)).isTrue()
    assertThat(reported.bottom - drawn.bottom).isGreaterThan(10)
  }

  @Test
  fun parentColorFilterAtFullAlphaCutsChild() {
    val scene =
      overflowingChild(
        parentModifier =
          Modifier.graphicsLayer(colorFilter = ColorFilter.colorMatrix(ColorMatrix()))
      )

    assertThat(scene.isRed(99, 25)).isTrue()
    assertThat(scene.isRed(100, 25)).isFalse()
    assertThat(scene.childVisibleWidthPx()).isEqualTo(20f)
  }

  @Test
  fun parentColorFilterCutsChildEvenWithModulateAlpha() {
    val scene =
      overflowingChild(
        parentModifier =
          Modifier.graphicsLayer(
            alpha = 0.5f,
            compositingStrategy = CompositingStrategy.ModulateAlpha,
            colorFilter = ColorFilter.colorMatrix(ColorMatrix()),
          )
      )

    assertThat(scene.isRed(99, 25)).isTrue()
    assertThat(scene.isRed(100, 25)).isFalse()
    assertThat(scene.childVisibleWidthPx()).isEqualTo(20f)
  }

  @Test
  fun parentBlendModeAtFullAlphaCutsChild() {
    val scene = overflowingChild(parentModifier = Modifier.graphicsLayer(blendMode = BlendMode.Src))

    assertThat(scene.isRed(99, 25)).isTrue()
    assertThat(scene.isRed(100, 25)).isFalse()
    assertThat(scene.childVisibleWidthPx()).isEqualTo(20f)
  }

  @Test
  fun parentLambdaColorFilterCutsChildButIsUnverified() {
    val scene =
      overflowingChild(
        parentModifier =
          Modifier.graphicsLayer { colorFilter = ColorFilter.colorMatrix(ColorMatrix()) }
      )

    assertThat(scene.isRed(99, 25)).isTrue()
    assertThat(scene.isRed(100, 25)).isFalse()
    // The block form is an unknown layer: the child is reported uncut and unverified.
    assertThat(scene.childVisibleWidthPx()).isEqualTo(50f)
    assertThat(scene.childVisibilityUnverified()).isEqualTo(ComposeTraversal.UNKNOWN_LAYER)
  }

  @Test
  fun parentRenderEffectCutsChild() {
    val scene =
      overflowingChild(parentModifier = Modifier.graphicsLayer(renderEffect = BlurEffect(1f, 1f)))

    assertThat(scene.isRed(90, 25)).isTrue()
    assertThat(scene.isRed(115, 25)).isFalse()
    assertThat(scene.childVisibleWidthPx()).isEqualTo(20f)
  }

  @Test
  fun parentLambdaReadingItsSizeCutsChildButIsUnverified() {
    val scene =
      overflowingChild(
        parentModifier = Modifier.graphicsLayer { alpha = if (size.width == 100f) 0.5f else 1f }
      )

    assertThat(scene.isRed(99, 25)).isTrue()
    assertThat(scene.isRed(100, 25)).isFalse()
    // The block form is an unknown layer: the child is reported uncut and unverified.
    assertThat(scene.childVisibleWidthPx()).isEqualTo(50f)
    assertThat(scene.childVisibilityUnverified()).isEqualTo(ComposeTraversal.UNKNOWN_LAYER)
  }

  // In a Compose-to-Compose comparison, the block of `Modifier.graphicsLayer { ... }` runs again
  // and decides the layer by the rule of the parameter form; the pixels are the same as above.

  @Test
  fun lambdaAlphaCutsChildWhenItsBlockRunsAgain() {
    val scene = overflowingChild(parentModifier = Modifier.graphicsLayer { alpha = 0.5f })

    assertThat(scene.isRed(100, 25)).isFalse()
    val child = scene.recomputedChild()
    assertThat(child.visibleBounds.width).isEqualTo(20f)
    assertThat(child.visibilityUnverified).isNull()
    assertThat(child.layerRecomputed).isTrue()
  }

  @Test
  fun lambdaModulateAlphaDoesNotCutChildWhenItsBlockRunsAgain() {
    val scene =
      overflowingChild(
        parentModifier =
          Modifier.graphicsLayer {
            alpha = 0.5f
            compositingStrategy = CompositingStrategy.ModulateAlpha
          }
      )

    assertThat(scene.isRed(100, 25)).isTrue()
    val child = scene.recomputedChild()
    assertThat(child.visibleBounds.width).isEqualTo(50f)
    assertThat(child.visibilityUnverified).isNull()
    assertThat(child.layerRecomputed).isFalse()
  }

  @Test
  fun lambdaOffscreenCutsChildWhenItsBlockRunsAgain() {
    assertCutWhenTheBlockRunsAgain { compositingStrategy = CompositingStrategy.Offscreen }
  }

  @Test
  fun lambdaColorFilterCutsChildWhenItsBlockRunsAgain() {
    assertCutWhenTheBlockRunsAgain { colorFilter = ColorFilter.colorMatrix(ColorMatrix()) }
  }

  /** The block runs on a scope of the layer's size, as Compose's own scope is. */
  @Test
  fun lambdaReadingItsSizeCutsChildWhenItsBlockRunsAgain() {
    assertCutWhenTheBlockRunsAgain { alpha = if (size.width == 100f) 0.5f else 1f }
  }

  private fun assertCutWhenTheBlockRunsAgain(block: GraphicsLayerScope.() -> Unit) {
    val scene = overflowingChild(parentModifier = Modifier.graphicsLayer(block))

    assertThat(scene.isRed(100, 25)).isFalse()
    val child = scene.recomputedChild()
    assertThat(child.visibleBounds.width).isEqualTo(20f)
    assertThat(child.visibilityUnverified).isNull()
    assertThat(child.layerRecomputed).isTrue()
  }

  /**
   * A capture runs layer blocks again only when it asserts a Compose-to-Compose comparison, and
   * then marks the node that a recomputed layer cut.
   */
  @Test
  fun onlyAComposeToComposeCaptureRunsBlocksAgainAndMarksTheNode() {
    overflowingChild(parentModifier = Modifier.graphicsLayer { alpha = 0.5f })
    val decor = composeRule.activity.window.decorView
    val extras = CaptureExtras(comparison = Comparison.COMPOSE_TO_COMPOSE)

    assertThat(ScreenCapture.capture(decor).nodes.none { it.layerRecomputed }).isTrue()
    assertThat(ScreenCapture.capture(decor, extras = extras).nodes.count { it.layerRecomputed })
      .isEqualTo(1)
  }

  /** A layer that a parent layout places with has no block to run: it stays unknown. */
  @Test
  fun layerPlacedByParentLayoutStaysUnverifiedWhenBlocksRunAgain() {
    val scene = render {
      Box(Modifier.size(100.dp)) {
        PlaceWithLayer(Modifier.size(50.dp), { alpha = 0.5f }) {
          Box(Modifier.size(50.dp)) {
            Box(Modifier.offset(x = 40.dp, y = 0.dp).size(25.dp).background(Color.Red))
          }
        }
      }
    }

    val child = scene.recomputedChild()
    assertThat(child.visibleBounds.width).isEqualTo(50f)
    assertThat(child.visibilityUnverified).isEqualTo(ComposeTraversal.UNKNOWN_LAYER)
    assertThat(child.layerRecomputed).isFalse()
  }

  @Test
  fun layerPlacedByParentLayoutIsUnverified() {
    // A layout that places its child with a layer: the layer's settings are in the layout's
    // placement code, which cannot be read.
    val scene = render {
      Box(Modifier.size(100.dp)) {
        PlaceWithLayer(Modifier.size(50.dp), { alpha = 0.5f }) {
          Box(Modifier.size(50.dp)) {
            Box(Modifier.offset(x = 40.dp, y = 0.dp).size(25.dp).background(Color.Red))
          }
        }
      }
    }

    assertThat(scene.isRed(99, 25)).isTrue()
    assertThat(scene.isRed(100, 25)).isFalse()
    assertThat(scene.childVisibleWidthPx()).isEqualTo(50f)
    assertThat(scene.childVisibilityUnverified()).isEqualTo(ComposeTraversal.UNKNOWN_LAYER)
  }

  @Test
  fun layerFromCustomLayoutModifierIsUnverified() {
    val scene =
      overflowingChild(
        parentModifier =
          Modifier.layout { measurable, constraints ->
            val placeable = measurable.measure(constraints)
            layout(placeable.width, placeable.height) {
              placeable.placeWithLayer(0, 0) { compositingStrategy = CompositingStrategy.Offscreen }
            }
          }
      )

    assertThat(scene.isRed(99, 25)).isTrue()
    assertThat(scene.isRed(100, 25)).isFalse()
    assertThat(scene.childVisibleWidthPx()).isEqualTo(50f)
    assertThat(scene.childVisibilityUnverified()).isEqualTo(ComposeTraversal.UNKNOWN_LAYER)
  }

  @Test
  fun unknownLayerDoesNotAffectChildInsideIt() {
    val scene = render {
      Box(Modifier.size(100.dp)) {
        PlaceWithLayer(Modifier.size(50.dp), { alpha = 0.5f }) {
          Box(Modifier.size(50.dp)) {
            Box(Modifier.offset(x = 10.dp, y = 0.dp).size(25.dp).background(Color.Red))
          }
        }
      }
    }

    assertThat(scene.isRed(40, 25)).isTrue()
    assertThat(scene.childVisibleWidthPx()).isEqualTo(50f)
    assertThat(scene.childVisibilityUnverified()).isNull()
  }

  @Test
  fun textCutByUnknownLayerIsUnverified() {
    composeRule.setContent {
      Box(Modifier.size(100.dp)) {
        PlaceWithLayer(Modifier.size(50.dp), { alpha = 0.5f }) {
          Box(Modifier.size(50.dp)) {
            BasicText(
              "overflow",
              Modifier.offset(x = 40.dp, y = 0.dp).wrapContentSize(unbounded = true),
            )
          }
        }
      }
    }
    shadowOf(Looper.getMainLooper()).idle()
    val host =
      ViewTraversal.visibleNodes(composeRule.activity.window.decorView).single {
        LayoutNodeBridge.root(it.view) != null
      }

    val aspects = ComposeTraversal.visibleNodes(host).mapNotNull { ComposeTextCapture.capture(it) }

    val aspect = aspects.single() as UnverifiedAspect
    assertThat(aspect.reason).isEqualTo(ComposeTraversal.UNKNOWN_LAYER)
  }

  /**
   * Reproduces the Thunderbird SettingsScreen drag-to-reorder pattern: a `LazyColumn` item whose
   * own `Modifier.graphicsLayer { translationY; scaleX; scaleY; shadowElevation }` shifts a child
   * past the item's un-translated `LazyColumn` slot.
   *
   * Hardware rendering draws the shifted child unclipped (because `LazyColumn`'s `placeWithLayer`
   * uses `DefaultLayerBlock`, which does not draw offscreen). However, `LazyColumn`'s
   * `placeWithLayer` places an unreadable layer on the item's `outerCoordinator`, so the child
   * stays `UNKNOWN_LAYER` even when `recomputeLayerBlocks = true` (proving the root cause is
   * `LazyColumn`'s `placeWithLayer`, not `Modifier.graphicsLayer { ... }`).
   */
  @Test
  fun lazyColumnDraggedItemTranslatedOutsideSlotIsUnverified() {
    val scene = render {
      LazyColumn(Modifier.size(100.dp)) {
        item {
          Box(
            Modifier.size(width = 100.dp, height = 50.dp).graphicsLayer {
              translationY = 30f
              scaleX = 1.02f
              scaleY = 1.02f
              shadowElevation = 8f
            }
          ) {
            // 25x25 dp (50x50 px) child at y = 25..50 dp (50..100 px) before translation; after
            // translationY = +30 px, its bottom extends to ~131 px, past the 100 px LazyColumn
            // item slot.
            Box(Modifier.offset(x = 10.dp, y = 25.dp).size(25.dp).background(Color.Red))
          }
        }
      }
    }

    // Hardware rendering draws the translated child past the 100 px LazyColumn slot edge.
    assertThat(scene.isRed(45, 115)).isTrue()
    // Both migration (recomputeLayerBlocks = false) and Compose-to-Compose
    // (recomputeLayerBlocks = true) report UNKNOWN_LAYER due to LazyColumn's placeWithLayer.
    assertThat(scene.childVisibilityUnverified()).isEqualTo(ComposeTraversal.UNKNOWN_LAYER)
    assertThat(scene.recomputedChild().visibilityUnverified)
      .isEqualTo(ComposeTraversal.UNKNOWN_LAYER)
  }

  /**
   * Outside `LazyColumn`, a child inside `Modifier.graphicsLayer { translationY; scaleX; scaleY;
   * shadowElevation }` lies completely within the layer's transformed bounds and is never marked
   * `UNKNOWN_LAYER`, even in View-to-Compose migrations (`recomputeLayerBlocks = false`).
   */
  @Test
  fun lambdaTranslationScaleShadowDoesNotAffectChildInsideIt() {
    val scene = render {
      Box(Modifier.size(100.dp)) {
        Box(
          Modifier.size(width = 100.dp, height = 50.dp).graphicsLayer {
            translationY = 30f
            scaleX = 1.02f
            scaleY = 1.02f
            shadowElevation = 8f
          }
        ) {
          Box(Modifier.offset(x = 10.dp, y = 25.dp).size(25.dp).background(Color.Red))
        }
      }
    }

    assertThat(scene.isRed(45, 115)).isTrue()
    assertThat(scene.childVisibilityUnverified()).isNull()
  }

  /**
   * A block-form `Modifier.graphicsLayer { translationY; scaleX; scaleY; shadowElevation }` does
   * not draw through an offscreen buffer; when blocks are recomputed (Compose-to-Compose), an
   * overflowing child is verified cleanly with `visibilityUnverified == null`.
   */
  @Test
  fun lambdaTranslationScaleShadowOverflowingChildIsKnownWhenRecomputed() {
    val scene =
      overflowingChild(
        parentModifier =
          Modifier.graphicsLayer {
            translationY = 10f
            scaleX = 1.02f
            scaleY = 1.02f
            shadowElevation = 8f
          }
      )

    assertThat(scene.isRed(105, 35)).isTrue()
    val child = scene.recomputedChild()
    assertThat(child.visibilityUnverified).isNull()
    assertThat(child.layerRecomputed).isFalse()
  }

  /** Places its single child at the origin with a layer configured by [layerBlock]. */
  @Composable
  private fun PlaceWithLayer(
    modifier: Modifier,
    layerBlock: GraphicsLayerScope.() -> Unit,
    content: @Composable () -> Unit,
  ) {
    Layout(content, modifier) { measurables, constraints ->
      val placeable = measurables.single().measure(constraints)
      layout(constraints.maxWidth, constraints.maxHeight) {
        placeable.placeWithLayer(0, 0, layerBlock = layerBlock)
      }
    }
  }

  /**
   * Renders the base scene: a 25 dp red child at x = [childOffset] in a 50 dp parent, in a 100 dp
   * root. With the default offset, the child spans x = 40..65 dp, so its part at x = 50..65 dp
   * ("out") is outside the parent. [parentModifier] and [childModifier] add to the parent and the
   * child.
   *
   * ```
   * 0               40  50    65            100 dp
   * +---------------+---+-----+-------------+
   * | parent        |in | out |             |
   * |               +---+-----+ <- child    |
   * |                   |                   |
   * +-------------------+                   |
   * |                                       |
   * |                 root                  |
   * |                                       |
   * +---------------------------------------+
   * ```
   */
  private fun overflowingChild(
    parentModifier: Modifier = Modifier,
    childModifier: Modifier = Modifier,
    childOffset: Dp = 40.dp,
  ): Scene {
    return render {
      Box(Modifier.size(100.dp)) {
        Box(Modifier.size(50.dp).then(parentModifier)) {
          Box(
            Modifier.offset(x = childOffset, y = 0.dp)
              .size(25.dp)
              .background(Color.Red)
              .then(childModifier)
          )
        }
      }
    }
  }

  private fun render(content: @Composable () -> Unit): Scene {
    composeRule.setContent { content() }
    shadowOf(Looper.getMainLooper()).idle()
    val host =
      ViewTraversal.visibleNodes(composeRule.activity.window.decorView).single {
        LayoutNodeBridge.root(it.view) != null
      }
    return Scene(host)
  }

  private inner class Scene(val host: ViewNode) {
    private val activity = composeRule.activity
    private val hardware: Bitmap = hardwareScreenshot()
    private val hostLocationX: Int
    private val hostLocationY: Int

    init {
      val location = IntArray(2)
      host.view.getLocationInWindow(location)
      hostLocationX = location[0]
      hostLocationY = location[1]
    }

    fun isRed(x: Int, y: Int): Boolean =
      isRedPixel(hardware.getPixel(hostLocationX + x, hostLocationY + y))

    fun isRedInSoftware(x: Int, y: Int): Boolean {
      val bitmap = Bitmap.createBitmap(host.view.width, host.view.height, Bitmap.Config.ARGB_8888)
      host.view.draw(Canvas(bitmap))
      return isRedPixel(bitmap.getPixel(x, y))
    }

    fun childVisibleWidthPx(): Float = childNode().visibleBounds.width

    fun childVisibilityUnverified(): String? = childNode().visibilityUnverified

    fun childVisibleRectPx(): Rect {
      val bounds = childNode().visibleBounds
      return Rect(
        bounds.left.roundToInt() - hostLocationX,
        bounds.top.roundToInt() - hostLocationY,
        bounds.right.roundToInt() - hostLocationX,
        bounds.bottom.roundToInt() - hostLocationY,
      )
    }

    fun redBoxPx(): Rect {
      val box = Rect()
      for (y in 0 until host.view.height) {
        for (x in 0 until host.view.width) {
          if (isRed(x, y)) box.union(x, y, x + 1, y + 1)
        }
      }
      return box
    }

    /** The child as a Compose-to-Compose capture finds it, running layer blocks again. */
    fun recomputedChild(): ComposeNode = childNode(recomputeLayerBlocks = true)

    private fun childNode(recomputeLayerBlocks: Boolean = false): ComposeNode =
      ComposeTraversal.visibleNodes(host, recomputeLayerBlocks = recomputeLayerBlocks).single {
        LayoutNodeBridge.children(it.layoutInfo).isEmpty() &&
          it.layoutInfo.width == 50 &&
          it.layoutInfo.height == 50
      }

    private fun hardwareScreenshot(): Bitmap {
      val decor = activity.window.decorView
      val bitmap = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
      var result = PixelCopy.ERROR_UNKNOWN
      PixelCopy.request(activity.window, bitmap, { result = it }, Handler(Looper.getMainLooper()))
      shadowOf(Looper.getMainLooper()).idle()
      check(result == PixelCopy.SUCCESS) { "PixelCopy failed: $result" }
      return bitmap
    }
  }

  private fun isRedPixel(pixel: Int): Boolean =
    AndroidColor.alpha(pixel) > 0 && AndroidColor.red(pixel) - AndroidColor.green(pixel) > 64
}
