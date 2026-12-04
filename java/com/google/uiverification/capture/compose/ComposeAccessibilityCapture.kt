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

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import com.google.uiverification.aspect.A11yAction
import com.google.uiverification.aspect.A11yNode
import com.google.uiverification.aspect.ComposeRole
import com.google.uiverification.aspect.LiveRegion

/**
 * Captures the accessibility record ([A11yNode]) of a Compose node from its [ComposeSemantics]
 * entry when accessibility snapshot recording is enabled (`CaptureExtras.accessibility`).
 */
object ComposeAccessibilityCapture {
  /**
   * Returns the record of [node] from its semantics [entry] by the provider's rules
   * (`AndroidComposeViewAccessibilityDelegateCompat.populateAccessibilityNodeInfoProperties`), or
   * `null` when [entry] is `null`.
   *
   * The record is hidden when the provider leaves [node] out ([described] is `false`, see
   * [ComposeAffordanceCapture.isDescribed]): TalkBack reaches only the nodes that the provider
   * describes, so such a node is no focus stop and adds no words to one. This is the accessibility
   * channel only; every other aspect of the node is still captured (docs/accessibility.md, "Covered
   * Compose nodes").
   *
   * @param described whether the provider of the node's host describes [node].
   */
  fun capture(
    node: ComposeNode,
    entry: ComposeSemantics.Entry?,
    semantics: ComposeSemantics,
    described: Boolean = true,
  ): A11yNode? {
    if (entry == null) return null
    val c = entry.node.config
    val role = c.getOrNull(SemanticsProperties.Role)
    val semanticsSelected = c.getOrNull(SemanticsProperties.Selected)
    val toggle = c.getOrNull(SemanticsProperties.ToggleableState)

    val composeRole =
      when (role) {
        Role.Button -> ComposeRole.BUTTON
        Role.Checkbox -> ComposeRole.CHECKBOX
        Role.Switch -> ComposeRole.SWITCH
        Role.RadioButton -> ComposeRole.RADIO_BUTTON
        Role.Tab -> ComposeRole.TAB
        Role.DropdownList -> ComposeRole.DROPDOWN_LIST
        Role.Image ->
          if (entry.node.children.isEmpty() || c.isMergingSemanticsOfDescendants) {
            ComposeRole.IMAGE
          } else {
            null
          }
        null -> null
        else -> ComposeRole.OTHER
      }

    val checkable = toggle != null || (semanticsSelected != null && role != Role.Tab)
    val checked = toggle == ToggleableState.On || (role != Role.Tab && semanticsSelected == true)
    val partial = toggle == ToggleableState.Indeterminate
    val selected = role == Role.Tab && semanticsSelected == true
    val checkedFromSelected = semanticsSelected != null && role != Role.Tab && toggle == null
    val enabled = SemanticsProperties.Disabled !in c
    val clickable =
      SemanticsActions.OnClick in c &&
        !((role == Role.Tab || role == Role.RadioButton) && semanticsSelected == true)
    val longClickable = SemanticsActions.OnLongClick in c
    val focusable = SemanticsProperties.Focused in c
    val editable = c.getOrNull(SemanticsProperties.IsEditable) == true
    val scrollable = semantics.isScrollable(entry)
    val password = SemanticsProperties.Password in c
    val heading = SemanticsProperties.Heading in c
    val liveRegion =
      when (c.getOrNull(SemanticsProperties.LiveRegion)) {
        LiveRegionMode.Polite -> LiveRegion.POLITE
        LiveRegionMode.Assertive -> LiveRegion.ASSERTIVE
        else -> LiveRegion.NONE
      }

    val actions = ArrayList<A11yAction>()
    if (clickable) {
      val clickAction = c.getOrNull(SemanticsActions.OnClick)
      actions.add(A11yAction(A11yAction.Kind.CLICK, clickAction?.label))
    }
    if (longClickable) {
      val longClickAction = c.getOrNull(SemanticsActions.OnLongClick)
      actions.add(A11yAction(A11yAction.Kind.LONG_CLICK, longClickAction?.label))
    }
    val custom = c.getOrNull(SemanticsActions.CustomActions)
    if (custom != null) {
      for (ca in custom) {
        actions.add(A11yAction(A11yAction.Kind.CUSTOM, ca.label))
      }
    }

    val editableText = c.getOrNull(SemanticsProperties.EditableText)?.text
    val text =
      if (password) {
        // Only what was typed counts: the placeholder or label of an empty custom password node
        // (its Text) is not a typed value.
        if (editableText.isNullOrEmpty()) "" else A11yNode.MASKED_PASSWORD_TEXT
      } else {
        // The first entry, as the accessibility provider takes it.
        editableText ?: c.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text
      }
    val contentDescription = c.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()
    val contentInvalid = SemanticsProperties.Error in c
    val error = c.getOrNull(SemanticsProperties.Error)

    return A11yNode(
      nodeId = node.id,
      bounds = node.visibleBounds,
      provenance = ComposeTextCapture.provenance(node),
      compose = true,
      hidden = semantics.isHidden(entry) || !described,
      mergesDescendants = c.isMergingSemanticsOfDescendants,
      screenReaderFocusable = semantics.isScreenReaderFocusable(entry),
      virtualChildren = false,
      text = text,
      contentDescription = contentDescription,
      hintText = null,
      showingHintText = false,
      labeledByText = null,
      error = error,
      contentInvalid = contentInvalid,
      className = null,
      roleDescription = null,
      composeRole = composeRole,
      checkable = checkable,
      checked = checked,
      partial = partial,
      selected = selected,
      checkedFromSelected = checkedFromSelected,
      enabled = enabled,
      clickable = clickable,
      longClickable = longClickable,
      focusable = focusable,
      editable = editable,
      scrollable = scrollable,
      password = password,
      heading = heading,
      liveRegion = liveRegion,
      actions = actions,
    )
  }
}
