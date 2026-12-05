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

// The members of Compose UI that only some Compose versions have. This file is for
// Compose 1.13 and later; before_compose_1_13/LayoutNodeBridgeCompat.kt is the same object for
// Compose 1.11 and 1.12. A build compiles exactly one of them (docs/gradle.md, "Members that only
// newer Compose versions have"), and only LayoutNodeBridge calls them.
@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE", "ERROR_SUPPRESSION")

package com.google.uiverification.capture.compose

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.DefaultCameraDistance
import androidx.compose.ui.graphics.DefaultShadowColor
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.LayerOutsets

/**
 * The members of [LayoutNodeBridge] that differ by Compose version: Compose 1.13 and later. They
 * call the internal members of Compose UI that only some versions have, and implement its public
 * interfaces whose members differ by version.
 */
internal object LayoutNodeBridgeCompat {

  /** Whether [layerAlpha] reads the alpha of every layer. */
  const val READS_EVERY_LAYER_ALPHA = true

  /**
   * Returns the alpha that the layer of [coordinator] draws with, or `null` if this Compose version
   * cannot tell; [coordinator] must have a layer.
   *
   * Compose 1.13 added the internal `NodeCoordinator.alpha`: the alpha of the coordinator's
   * explicit `GraphicsLayer` when it has one, and otherwise the alpha that its layer was last given
   * when the layer's parameters were updated, whatever configured them: `Modifier.graphicsLayer`
   * with parameters or with a block, or a parent's `placeWithLayer` (the items of a lazy list, the
   * content of `AnimatedVisibility`).
   */
  fun layerAlpha(coordinator: androidx.compose.ui.node.NodeCoordinator): Float? = coordinator.alpha

  /**
   * A [GraphicsLayerScope] that records what a layer block sets, for [LayoutNodeBridge.layerClips]
   * to run the block of `Modifier.graphicsLayer { ... }` again. It starts from the values a layer
   * has by default, as Compose's own scope does before it runs a block, and overrides every member,
   * also those with a default implementation, which would drop what the block sets.
   */
  class RecordingScope(
    override val density: Float,
    override val fontScale: Float,
    override val size: Size,
  ) : GraphicsLayerScope {
    override var scaleX = 1f
    override var scaleY = 1f
    override var alpha = 1f
    override var translationX = 0f
    override var translationY = 0f
    override var shadowElevation = 0f
    override var ambientShadowColor = DefaultShadowColor
    override var spotShadowColor = DefaultShadowColor
    override var rotationX = 0f
    override var rotationY = 0f
    override var rotationZ = 0f
    override var cameraDistance = DefaultCameraDistance
    override var transformOrigin = TransformOrigin.Center
    override var shape: Shape = RectangleShape
    override var clip = false
    override var renderEffect: RenderEffect? = null
    override var blendMode = BlendMode.SrcOver
    override var colorFilter: ColorFilter? = null
    override var compositingStrategy = CompositingStrategy.Auto
    override var outsets = LayerOutsets.Zero

    /**
     * Whether every value the block set is one that decides the offscreen buffer as
     * [LayoutNodeBridge.layerClips] models it: not the outsets that Compose 1.13 added, which grow
     * the buffer beyond the layer's bounds.
     */
    val modelsEveryValue: Boolean
      get() = outsets == LayerOutsets.Zero
  }
}
