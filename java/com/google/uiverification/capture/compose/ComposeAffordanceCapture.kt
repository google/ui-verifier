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

import android.graphics.Rect
import android.os.Build
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import androidx.compose.ui.R as ComposeUiR
import com.google.uiverification.aspect.AffordanceAspect
import com.google.uiverification.capture.view.ViewAffordanceCapture
import com.google.uiverification.capture.view.ViewNode

/**
 * Captures what the user can do with a Compose node, as an [AffordanceAspect], from the same
 * accessibility node info as a View ([ViewAffordanceCapture.read]).
 *
 * A Compose node is a virtual node of the View that hosts it, and the host's
 * `View.getAccessibilityNodeProvider` gives its info; the virtual id is the node's
 * `LayoutInfo.semanticsId`. A node whose semantics are merged into an ancestor (the text in a
 * clickable row, the `Icon` of an `IconButton`) still has an info, which holds only its own
 * semantics and not the ancestor's actions, so the ancestor carries the affordance. The root node
 * is described by the host View.
 *
 * The region is where a tap reaches the node (`AffordanceCaptureTest` taps around every edge): it
 * grows to the minimum touch target (48 dp) around a smaller node, as its touches do, and a clip
 * modifier of an ancestor cuts neither. Touches outside the host never reach Compose, so the region
 * is clipped to the host's visible part.
 *
 * The provider leaves out a node that later siblings with semantics cover entirely (a transparent
 * clickable overlay), and cuts the bounds of one covered in part, while a View keeps its info under
 * any overlay. So a node without an info is read from its semantics by the provider's rules, and
 * every region is the node's uncut touch region, which equals the info's bounds for a node nothing
 * covers ([ComposeSemantics]).
 *
 * Asking the host for an info lays out any pending change of the Compose tree, so a screen must be
 * settled before it is captured, as for every other aspect.
 */
object ComposeAffordanceCapture {

  /**
   * Returns the affordance of [node], hosted by [host], or `null` if it offers no action and cannot
   * be checked.
   *
   * A node that the provider leaves out because siblings drawn above cover it is read from its
   * semantics by the provider's rules ([ComposeSemantics.affordance]), and the region of every node
   * is its uncut touch region ([ComposeSemantics.region]), so that what covers a node changes
   * neither, as for a View.
   *
   * @param info the node's accessibility node info, by default [info].
   * @param semantics the semantics nodes of [host], or `null` to read the provider's info alone.
   */
  fun capture(
    node: ComposeNode,
    host: ViewNode,
    info: AccessibilityNodeInfo? = info(node, host),
    semantics: ComposeSemantics? = null,
  ): AffordanceAspect? {
    val provenance = ComposeTextCapture.provenance(node)
    val entry =
      if (semantics == null || node.layoutInfo.parentInfo == null) null
      else semantics[node.layoutInfo]
    if (semantics == null || entry == null) {
      if (info == null) return null
      val aspect =
        ViewAffordanceCapture.read(info, host.view, host.visibleBounds, node.id, provenance)
          ?: return null
      return withIndeterminateFromInfo(aspect, info, host.view)
    }
    val region = semantics.region(entry, host.visibleBounds) ?: return null
    if (info == null) return semantics.affordance(entry, region, node.id, provenance)
    val aspect =
      ViewAffordanceCapture.read(info, host.view, host.visibleBounds, node.id, provenance, region)
        ?: return null
    return withIndeterminateFromInfo(aspect, info, host.view)
  }

  private fun withIndeterminateFromInfo(
    aspect: AffordanceAspect,
    info: AccessibilityNodeInfo,
    view: View,
  ): AffordanceAspect {
    if (aspect.checked == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return aspect
    val indeterminateLabel = view.resources.getString(ComposeUiR.string.indeterminate)
    return if (info.stateDescription?.toString() == indeterminateLabel) {
      aspect.copy(indeterminate = true)
    } else {
      aspect
    }
  }

  /**
   * Returns the accessibility node info of [node], hosted by [host], or `null` if it has none: the
   * root node, which the host describes, or a node that the provider does not describe, such as one
   * that siblings drawn above cover. For such a node, the provider returns `null`, or an empty info
   * without bounds when no accessibility service is on (as under Robolectric); every info it
   * describes a node with has bounds.
   */
  fun info(node: ComposeNode, host: ViewNode): AccessibilityNodeInfo? {
    if (node.layoutInfo.parentInfo == null) return null
    val provider = host.view.accessibilityNodeProvider ?: return null
    return info(node, provider)
  }

  /**
   * Whether the provider of [host] describes [node], so that a screen reader can reach it: [info]
   * is not `null`. A captured node always has visible bounds, and the provider describes every node
   * with touch bounds left on screen unless later siblings that are important for accessibility
   * cover it, or one of its ancestors, entirely; so a captured node it leaves out is a covered one.
   * A cover that is not important for accessibility (a plain background, a test tag) covers
   * nothing. `ComposeSemanticsTest.coveredNodes_areNotDescribed` checks this against the provider.
   * The root node, which the host describes, and a host without a provider count as described.
   */
  fun isDescribed(node: ComposeNode, host: ViewNode): Boolean {
    if (node.layoutInfo.parentInfo == null) return true
    val provider = host.view.accessibilityNodeProvider ?: return true
    return info(node, provider) != null
  }

  private fun info(node: ComposeNode, provider: AccessibilityNodeProvider): AccessibilityNodeInfo? {
    val info = provider.createAccessibilityNodeInfo(node.layoutInfo.semanticsId) ?: return null
    val bounds = Rect()
    info.getBoundsInScreen(bounds)
    return if (bounds.isEmpty) null else info
  }
}
