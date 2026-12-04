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

import android.view.View
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsConfiguration
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.roundToIntRect
import com.google.uiverification.aspect.AffordanceAspect
import com.google.uiverification.aspect.AffordanceAspect.Action
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.PxRect
import kotlin.math.ceil
import kotlin.math.floor

/**
 * The semantics nodes of one Compose host, as its accessibility provider walks them, with what the
 * provider would put in their accessibility node infos.
 *
 * **Why.** The provider of a Compose host describes only the nodes that no sibling drawn above
 * covers: it drops a node whose touch bounds a later sibling with semantics (any `clickable`
 * overlay, a scrim that takes taps) covers entirely, and cuts the bounds of a node covered in part
 * to what is left. A View is described whatever covers it. So the same checkbox under the same
 * overlay has an affordance on a View screen and none on a Compose screen, and its region would
 * depend on what is drawn above it. Coverage is not part of an affordance (overview.md, "Compare
 * each content itself, not the composited screen": covered content is compared), so the capture
 * reads a Compose node the provider leaves out from its semantics, by the provider's own rules, and
 * takes every Compose region uncut. The accessibility record alone follows the provider and hides
 * such a node, since TalkBack cannot reach it ([ComposeAffordanceCapture.isDescribed]).
 *
 * **Same as the provider.** Everything here comes from public API: the host's
 * [RootForTest.semanticsOwner], its unmerged semantics tree, each node's configuration (for an
 * unmerged node, [SemanticsNode.config] is its own, not merged with its descendants, which is what
 * the provider reads), and [SemanticsNode.touchBoundsInRoot]. The rules follow the provider's
 * (`AndroidComposeViewAccessibilityDelegateCompat.populateAccessibilityNodeInfoProperties` and
 * `getAllUncoveredSemanticsNodesToIntObjectMap`):
 * - Tree: the unmerged tree, so a node merged into a clickable row keeps its own node; the
 *   descendants of `clearAndSetSemantics` and accessibility-ignored links with their descendants
 *   are left out.
 * - Click: `OnClick`, except on a selected tab or radio button.
 * - Long click: `OnLongClick`.
 * - Scroll: a scroll axis range with a positive maximum and `ScrollBy`.
 * - Edit: `IsEditable`.
 * - Enabled: no `Disabled`.
 * - Toggle: `ToggleableState` (on is checked; off and indeterminate are not), then `Selected` on
 *   anything but a tab.
 * - Collection: the node's `CollectionInfo`, or a `selectableGroup` holding a selectable child.
 * - Collection item: the node's `CollectionItemInfo`, or a selectable child of a `selectableGroup`
 *   that is not a lazy collection.
 * - Content description: the first of the node's own; none on a hidden node (hidden from
 *   accessibility, invisible to the user, or inside a merging node hidden from accessibility where
 *   the provider hides such nodes, see [hidesMergedDescendants]) or a node with empty touch bounds.
 * - Region: the touch bounds rounded to whole pixels and cut to the root, mapped to the window with
 *   the same rounding as the provider's bounds on screen.
 * - Screen-reader focusable: see [isScreenReaderFocusable].
 *
 * `ComposeSemanticsTest` checks that, for nodes no sibling covers, every affordance, description,
 * collection flag, and screen-reader focusable flag built here equals the one read from the
 * provider's info.
 */
class ComposeSemantics
private constructor(
  private val entries: Map<Int, Entry>,
  private val root: LayoutInfo,
  private val rootBounds: IntRect,
  private val hidesMergedDescendants: Boolean,
) {

  /**
   * One semantics node, and whether it is inside a merging node hidden from accessibility, which
   * hides it as well.
   */
  class Entry(val node: SemanticsNode, val inHiddenMergingSubtree: Boolean)

  /** Returns the semantics node of [node], or `null` if the provider would never describe it. */
  operator fun get(node: LayoutInfo): Entry? = entries[node.semanticsId]

  /**
   * Returns the region of [entry] in window pixels, clipped to [clip], the visible part of the
   * host, or `null` if nothing is left.
   */
  fun region(entry: Entry, clip: PxRect): PxRect? {
    val touch = entry.node.touchBoundsInRoot.roundToIntRect().intersect(rootBounds)
    if (touch.width <= 0 || touch.height <= 0) return null
    val coordinates = root.coordinates
    val topLeftInWindow =
      coordinates.localToWindow(Offset(touch.left.toFloat(), touch.top.toFloat()))
    val bottomRightInWindow =
      coordinates.localToWindow(Offset(touch.right.toFloat(), touch.bottom.toFloat()))
    // Order the mapped corners, round outward to whole window pixels as the provider does, and
    // intersect with the visible part of the host.
    val left = maxOf(floor(minOf(topLeftInWindow.x, bottomRightInWindow.x)), clip.left)
    val top = maxOf(floor(minOf(topLeftInWindow.y, bottomRightInWindow.y)), clip.top)
    val right = minOf(ceil(maxOf(topLeftInWindow.x, bottomRightInWindow.x)), clip.right)
    val bottom = minOf(ceil(maxOf(topLeftInWindow.y, bottomRightInWindow.y)), clip.bottom)
    if (right <= left || bottom <= top) return null
    return PxRect(left, top, right, bottom)
  }

  /**
   * Returns the affordance the provider's info of [entry] would give, with [region] as its region,
   * or `null` if it offers no action and cannot be checked.
   */
  fun affordance(
    entry: Entry,
    region: PxRect,
    nodeId: NodeId,
    provenance: String,
  ): AffordanceAspect? {
    val config = entry.node.config
    val role = config.getOrNull(SemanticsProperties.Role)
    val selected = config.getOrNull(SemanticsProperties.Selected)
    // A single semantics node can expose multiple actions at once (e.g., combinedClickable has
    // CLICK and LONG_CLICK; an editable field has CLICK, LONG_CLICK, and EDIT).
    val actions = HashSet<Action>()
    if (SemanticsActions.OnClick in config) {
      val tabOrRadio = role == Role.Tab || role == Role.RadioButton
      if (!tabOrRadio || selected != true) actions += Action.CLICK
    }
    if (SemanticsActions.OnLongClick in config) actions += Action.LONG_CLICK
    if (isScrollable(entry)) actions += Action.SCROLL
    if (config.getOrNull(SemanticsProperties.IsEditable) == true) actions += Action.EDIT
    // Match populateAccessibilityNodeInfoProperties: ToggleableState sets isChecked first, and
    // Selected (for any role other than Role.Tab) runs right after and overwrites it.
    var checked: Boolean? = null
    var indeterminate = false
    config.getOrNull(SemanticsProperties.ToggleableState)?.let {
      checked = it == ToggleableState.On
      indeterminate = it == ToggleableState.Indeterminate
    }
    if (selected != null && role != Role.Tab) {
      checked = selected
      indeterminate = false
    }
    if (actions.isEmpty() && checked == null) return null
    val enabled = SemanticsProperties.Disabled !in config
    // What the provider gives as isFocused: the Focused property of the node.
    val focused = config.getOrNull(SemanticsProperties.Focused) == true
    val password = SemanticsProperties.Password in config
    return AffordanceAspect(
      nodeId,
      region,
      provenance,
      actions,
      enabled,
      checked,
      focused,
      password,
      indeterminate,
    )
  }

  /**
   * Whether the provider would hide [entry] from accessibility services (the rule of
   * [description]).
   */
  fun isHidden(entry: Entry): Boolean =
    (entry.inHiddenMergingSubtree && hidesMergedDescendants) ||
      isHiddenItself(entry.node.config) ||
      entry.node.touchBoundsInRoot.isEmpty

  /**
   * Returns whether the provider's info of [entry] would be screen-reader focusable
   * (`isScreenReaderFocusable` in `AndroidComposeViewAccessibilityDelegateCompat`): a node that is
   * not hidden and either merges its descendants, or is a leaf that no ancestor merges and that
   * speaks. A node speaks when it has its own content description, text or editable text, state
   * description, toggle state, selection (on anything but a tab), or progress.
   * `ComposeSemanticsTest` checks this against the provider's info.
   */
  fun isScreenReaderFocusable(entry: Entry): Boolean {
    val node = entry.node
    val config = node.config
    if (isHidden(entry) || LayoutNodeBridge.isTransparent(node.layoutInfo)) return false
    if (config.isMergingSemanticsOfDescendants) return true
    if (providerChildren(node).isNotEmpty()) return false
    var ancestor = node.parent
    while (ancestor != null) {
      if (ancestor.config.isMergingSemanticsOfDescendants) return false
      ancestor = ancestor.parent
    }
    val role = config.getOrNull(SemanticsProperties.Role)
    return config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull() != null ||
      SemanticsProperties.EditableText in config ||
      config.getOrNull(SemanticsProperties.Text)?.firstOrNull() != null ||
      SemanticsProperties.StateDescription in config ||
      SemanticsProperties.ToggleableState in config ||
      (SemanticsProperties.Selected in config && role != Role.Tab) ||
      SemanticsProperties.ProgressBarRangeInfo in config
  }

  /** Returns whether [entry] has scroll actions and positive scroll range. */
  fun isScrollable(entry: Entry): Boolean {
    val config = entry.node.config
    if (SemanticsActions.ScrollBy !in config) return false
    val horizontal = config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange)
    val vertical = config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)
    return (horizontal != null && horizontal.maxValue() > 0f) ||
      (vertical != null && vertical.maxValue() > 0f)
  }

  /** Returns the content description the provider's info of [entry] would give, or `null`. */
  fun description(entry: Entry): String? {
    if (isHidden(entry)) return null
    return entry.node.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()
  }

  /**
   * Returns whether the provider's info of [entry] would describe a collection: the node's
   * `CollectionInfo`, or a `selectableGroup` with a selectable child (`setCollectionInfo`).
   */
  fun isCollection(entry: Entry): Boolean {
    val config = entry.node.config
    if (SemanticsProperties.CollectionInfo in config) return true
    if (SemanticsProperties.SelectableGroup !in config) return false
    for (child in providerChildren(entry.node)) {
      if (SemanticsProperties.Selected in child.config) return true
    }
    return false
  }

  /**
   * Returns whether the provider's info of [entry] would describe an item of a collection: the
   * node's `CollectionItemInfo`, or a selectable child of a `selectableGroup` that is not a lazy
   * collection (`setCollectionItemInfo`).
   */
  fun isCollectionItem(entry: Entry): Boolean {
    val config = entry.node.config
    if (SemanticsProperties.CollectionItemInfo in config) return true
    val parent = entry.node.parent ?: return false
    val parentConfig = parent.config
    if (SemanticsProperties.SelectableGroup !in parentConfig) return false
    val collection = parentConfig.getOrNull(SemanticsProperties.CollectionInfo)
    // Compose lazy lists pass -1 for an unknown row or column count
    // (CollectionInfo.isLazyCollection).
    if (collection != null && (collection.rowCount < 0 || collection.columnCount < 0)) return false
    return SemanticsProperties.Selected in config
  }

  companion object {
    /** Returns the semantics nodes of the Compose tree [host] holds, or `null` if it holds none. */
    fun of(host: View): ComposeSemantics? {
      val owner = (host as? RootForTest)?.semanticsOwner ?: return null
      val root = LayoutNodeBridge.root(host) ?: return null
      val rootNode = owner.unmergedRootSemanticsNode
      val entries = HashMap<Int, Entry>()
      collect(rootNode, hidden = false, entries)
      return ComposeSemantics(
        entries,
        root,
        rootNode.boundsInRoot.roundToIntRect(),
        hidesMergedDescendants(host, rootNode, entries),
      )
    }

    /**
     * Whether [config] hides its node itself: hidden from accessibility or invisible to the user.
     */
    // InvisibleToUser is deprecated for HideFromAccessibility; the provider still reads both.
    @Suppress("DEPRECATION")
    private fun isHiddenItself(config: SemanticsConfiguration): Boolean =
      SemanticsProperties.HideFromAccessibility in config ||
        SemanticsProperties.InvisibleToUser in config

    /**
     * Whether the provider of [host] hides the nodes inside a merging node hidden from
     * accessibility, which depends on the Compose version: Compose 1.13 hides them (unless an app
     * turns off `AndroidComposeUiFlags.isPropagateHideFromAccessibilityToMergingChildrenEnabled`),
     * and earlier versions describe them. No API tells which, so it is read from the provider's own
     * info of such a node that is not hidden for another reason: the provider hides it if the info
     * is not visible to the user. When the provider describes no such node (they are all covered),
     * they are taken as hidden, so that their descriptions are left out rather than guessed.
     */
    private fun hidesMergedDescendants(
      host: View,
      rootNode: SemanticsNode,
      entries: Map<Int, Entry>,
    ): Boolean {
      val provider = host.accessibilityNodeProvider ?: return true
      for ((id, entry) in entries) {
        val node = entry.node
        if (!entry.inHiddenMergingSubtree || node === rootNode) continue
        // Hidden for another reason: hidden itself, or drawn with zero opacity.
        if (isHiddenItself(node.config) || LayoutNodeBridge.isTransparent(node.layoutInfo)) continue
        val info = provider.createAccessibilityNodeInfo(id) ?: continue
        return !info.isVisibleToUser
      }
      return true
    }

    /**
     * The children the provider walks under [node]: none under `clearAndSetSemantics`, otherwise
     * the node's unmerged children.
     */
    private fun providerChildren(node: SemanticsNode): List<SemanticsNode> =
      if (node.config.isClearingSemantics) emptyList() else node.children

    private fun collect(node: SemanticsNode, hidden: Boolean, out: MutableMap<Int, Entry>) {
      val config = node.config
      if (SemanticsProperties.LinkTestMarker in config) return
      val nodeHidden =
        hidden ||
          (config.isMergingSemanticsOfDescendants &&
            SemanticsProperties.HideFromAccessibility in config)
      out[node.id] = Entry(node, nodeHidden)
      for (child in providerChildren(node)) collect(child, nodeHidden, out)
    }
  }
}
