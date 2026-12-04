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

package com.google.uiverification.capture.view

import android.annotation.SuppressLint
import android.os.Build
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import com.google.uiverification.aspect.A11yAction
import com.google.uiverification.aspect.A11yNode
import com.google.uiverification.aspect.LiveRegion

/**
 * Captures the accessibility record ([A11yNode]) of a View from the [AccessibilityNodeInfo] already
 * created by the affordance pass, when accessibility snapshot recording is enabled
 * (`CaptureExtras.accessibility`).
 */
object ViewAccessibilityCapture {
  /** The androidx key under which `AccessibilityNodeInfoCompat.setRoleDescription` stores it. */
  const val ROLE_DESCRIPTION_KEY = "AccessibilityNodeInfo.roleDescription"

  private val STANDARD_ACTION_IDS: Set<Int> = buildSet {
    add(AccessibilityNodeInfo.AccessibilityAction.ACTION_FOCUS.id)
    add(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLEAR_FOCUS.id)
    add(AccessibilityNodeInfo.AccessibilityAction.ACTION_SELECT.id)
    add(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLEAR_SELECTION.id)
    add(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK.id)
    add(AccessibilityNodeInfo.AccessibilityAction.ACTION_LONG_CLICK.id)
    add(AccessibilityNodeInfo.AccessibilityAction.ACTION_ACCESSIBILITY_FOCUS.id)
    add(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLEAR_ACCESSIBILITY_FOCUS.id)
    add(AccessibilityNodeInfo.AccessibilityAction.ACTION_NEXT_AT_MOVEMENT_GRANULARITY.id)
    add(AccessibilityNodeInfo.AccessibilityAction.ACTION_PREVIOUS_AT_MOVEMENT_GRANULARITY.id)
    add(AccessibilityNodeInfo.AccessibilityAction.ACTION_NEXT_HTML_ELEMENT.id)
    add(AccessibilityNodeInfo.AccessibilityAction.ACTION_PREVIOUS_HTML_ELEMENT.id)
    add(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD.id)
    add(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD.id)
    add(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id)
    add(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id)
    add(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT.id)
    add(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.id)
    add(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_TO_POSITION.id)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      add(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_IN_DIRECTION.id)
    }
    add(AccessibilityNodeInfo.AccessibilityAction.ACTION_COPY.id)
    add(AccessibilityNodeInfo.AccessibilityAction.ACTION_PASTE.id)
    add(AccessibilityNodeInfo.AccessibilityAction.ACTION_CUT.id)
    add(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_SELECTION.id)
    add(AccessibilityNodeInfo.AccessibilityAction.ACTION_EXPAND.id)
    add(AccessibilityNodeInfo.AccessibilityAction.ACTION_COLLAPSE.id)
    add(AccessibilityNodeInfo.AccessibilityAction.ACTION_DISMISS.id)
    add(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_TEXT.id)
    add(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
    add(AccessibilityNodeInfo.AccessibilityAction.ACTION_CONTEXT_CLICK.id)
    add(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      add(AccessibilityNodeInfo.AccessibilityAction.ACTION_MOVE_WINDOW.id)
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      add(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_TOOLTIP.id)
      add(AccessibilityNodeInfo.AccessibilityAction.ACTION_HIDE_TOOLTIP.id)
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      add(AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_UP.id)
      add(AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_DOWN.id)
      add(AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_LEFT.id)
      add(AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_RIGHT.id)
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      add(AccessibilityNodeInfo.AccessibilityAction.ACTION_PRESS_AND_HOLD.id)
      add(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S_V2) {
      add(AccessibilityNodeInfo.AccessibilityAction.ACTION_DRAG_START.id)
      add(AccessibilityNodeInfo.AccessibilityAction.ACTION_DRAG_DROP.id)
      add(AccessibilityNodeInfo.AccessibilityAction.ACTION_DRAG_CANCEL.id)
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      add(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_TEXT_SUGGESTIONS.id)
    }
  }

  /**
   * Returns the record of the View of [node] from [info], the info the affordance pass already
   * created (never create a second one).
   *
   * @param labeledByText text or content description of a View that points to [node]'s View via
   *   `labelFor`, or `null`.
   * @param isComposeHost whether [node]'s View hosts a Compose tree (whose virtual children are
   *   captured directly rather than flagged as [A11yNode.virtualChildren]).
   */
  fun capture(
    node: ViewNode,
    info: AccessibilityNodeInfo,
    labeledByText: String?,
    isComposeHost: Boolean,
  ): A11yNode {
    val v = node.view
    val isHidden = !v.isImportantForAccessibility || !info.isVisibleToUser
    val screenReaderFocusable =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.isScreenReaderFocusable else false
    val virtualChildren = !isComposeHost && v.accessibilityNodeProvider != null
    val password = info.isPassword
    val hintText =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) info.hintText?.toString() else null
    val showingHintText =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) info.isShowingHintText else false
    val rawText = info.text?.toString()
    val text =
      if (password) {
        if (rawText.isNullOrEmpty() || showingHintText) "" else A11yNode.MASKED_PASSWORD_TEXT
      } else {
        rawText
      }
    val contentDescription = info.contentDescription?.toString()
    val contentInvalid = info.isContentInvalid || !info.error.isNullOrBlank()
    val error = if (contentInvalid) info.error?.toString() else null
    val className = info.className?.toString()
    val roleDescription = info.extras?.getCharSequence(ROLE_DESCRIPTION_KEY)?.toString()
    val checkable = info.isCheckable
    @Suppress("DEPRECATION") val checked = if (checkable) info.isChecked else false
    val selected = info.isSelected
    val enabled = info.isEnabled
    val clickable = info.isClickable
    val longClickable = info.isLongClickable
    val focusable = info.isFocusable
    val editable = info.isEditable
    val scrollable = info.isScrollable
    val heading = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.isHeading else false
    // The `AccessibilityNodeInfo.LIVE_REGION_MODE_*` constants are hidden; the public `View` ones
    // have the same values.
    @SuppressLint("SwitchIntDef")
    val liveRegion =
      when (info.liveRegion) {
        View.ACCESSIBILITY_LIVE_REGION_POLITE -> LiveRegion.POLITE
        View.ACCESSIBILITY_LIVE_REGION_ASSERTIVE -> LiveRegion.ASSERTIVE
        else -> LiveRegion.NONE
      }

    val actions = ArrayList<A11yAction>()
    val seenActions = HashSet<A11yAction>()
    val actionList = info.actionList
    if (actionList != null) {
      for (action in actionList) {
        val label = action.label?.toString()
        val a11yAction =
          when (action.id) {
            AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK.id ->
              A11yAction(A11yAction.Kind.CLICK, label)
            AccessibilityNodeInfo.AccessibilityAction.ACTION_LONG_CLICK.id ->
              A11yAction(A11yAction.Kind.LONG_CLICK, label)
            else ->
              if (action.id !in STANDARD_ACTION_IDS && !label.isNullOrBlank()) {
                A11yAction(A11yAction.Kind.CUSTOM, label)
              } else {
                null
              }
          }
        if (a11yAction != null && seenActions.add(a11yAction)) {
          actions.add(a11yAction)
        }
      }
    }

    return A11yNode(
      nodeId = node.id,
      bounds = node.visibleBounds,
      provenance = ViewTextCapture.provenance(node),
      compose = false,
      hidden = isHidden,
      mergesDescendants = false,
      screenReaderFocusable = screenReaderFocusable,
      virtualChildren = virtualChildren,
      text = text,
      contentDescription = contentDescription,
      hintText = hintText,
      showingHintText = showingHintText,
      labeledByText = labeledByText,
      error = error,
      contentInvalid = contentInvalid,
      className = className,
      roleDescription = roleDescription,
      composeRole = null,
      checkable = checkable,
      checked = checked,
      partial = false,
      selected = selected,
      checkedFromSelected = false,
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
