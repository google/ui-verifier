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

// The internal members of Compose UI that only some Compose versions have. This file is for
// Compose 1.13 and later; before_compose_1_13/LayoutNodeBridgeCompat.kt is the same object for
// Compose 1.11 and 1.12. A build compiles exactly one of them (docs/gradle.md, "Members that only
// newer Compose versions have"), and only LayoutNodeBridge calls them.
@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE", "ERROR_SUPPRESSION")

package com.google.uiverification.capture.compose

/** The members of [LayoutNodeBridge] that differ by Compose version: Compose 1.13 and later. */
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
}
