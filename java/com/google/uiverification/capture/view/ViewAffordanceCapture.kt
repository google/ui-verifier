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

import android.graphics.Rect
import android.os.Build
import android.text.InputType
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.AbsListView
import android.widget.AdapterView
import com.google.uiverification.aspect.AffordanceAspect
import com.google.uiverification.aspect.AffordanceAspect.Action
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.PxRect

/**
 * Captures what the user can do with a View, as an [AffordanceAspect].
 *
 * Both toolkits describe a node to accessibility services with an [AccessibilityNodeInfo], and the
 * affordance is read from it alone ([read], which the Compose capture shares): the actions from
 * `isClickable`, `isLongClickable`, `isScrollable`, and `isEditable`, the enabled state from
 * `isEnabled`, the input focus from `isFocused`, and the toggle state from `isCheckable` and
 * `isChecked`. What kind of widget the node is never enters the reading. A View whose input type is
 * `TYPE_NULL` does not offer EDIT, although it reports itself editable: it takes no typed text.
 *
 * A View gives its info through [View.createAccessibilityNodeInfo] ([nodeInfo]). The region is the
 * info's bounds in the window, which are clipped by the View's ancestors as its touches are
 * (`AffordanceCaptureTest` taps around every edge). A View that Compose embeds is clipped by the
 * View that holds it in place of the Compose node, which takes the taps there.
 */
object ViewAffordanceCapture {

  /**
   * Returns the affordance of the View of [node], or `null` if it offers no action and cannot be
   * checked.
   *
   * @param info the View's accessibility node info, by default a new one.
   */
  fun capture(
    node: ViewNode,
    info: AccessibilityNodeInfo = nodeInfo(node.view),
  ): AffordanceAspect? {
    val aspect =
      read(info, node.view, null, node.id, ViewTextCapture.provenance(node)) ?: return null
    if (Action.EDIT !in aspect.actions || info.inputType != InputType.TYPE_NULL) return aspect
    // An EditText reports itself editable whatever its input type (API 34 reads the buffer type),
    // but one whose input type is TYPE_NULL (`inputType="none"`, or no key listener) takes no
    // typed text: the user can select its text, not edit it, and a text action cannot reach it
    // (TextProbe.isViewField). It does not offer EDIT, so that no trace types into it.
    val actions = aspect.actions - Action.EDIT
    if (actions.isEmpty() && aspect.checked == null) return null
    return aspect.copy(actions = actions)
  }

  /**
   * The accessibility node info of [view] as an accessibility service gets it.
   *
   * An item of an [AbsListView] (a row of a `ListView`, the choices of a popup menu, a spinner's
   * drop-down, or a dialog's list) is clicked through the list, not through a listener of its own:
   * the list describes the item, its click, long click, enabled state, and place in the collection,
   * with [AbsListView.onInitializeAccessibilityNodeInfoForItem], through a delegate that it gives
   * the item only while accessibility is enabled. A capture runs with accessibility disabled, so
   * the item has no such delegate; the list's public method gives the same description here. An
   * item that has a delegate of its own (the list's or the app's) keeps it, as the list does.
   */
  fun nodeInfo(view: View): AccessibilityNodeInfo {
    val info = view.createAccessibilityNodeInfo()
    val list = view.parent as? AbsListView ?: return info
    // Before API 29 a View does not tell its delegate; an item then gets the list's description.
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && view.accessibilityDelegate != null) {
      return info
    }
    val position = list.getPositionForView(view)
    if (position != AdapterView.INVALID_POSITION) {
      list.onInitializeAccessibilityNodeInfoForItem(view, position, info)
    }
    return info
  }

  /**
   * Returns the affordance that [info] describes, or `null` if it offers no action and cannot be
   * checked.
   *
   * @param view the View that gave [info], which converts its screen bounds to the window.
   * @param clip the visible part that touches can reach, or `null` if the info's bounds are already
   *   clipped.
   * @param region the region in window pixels, already clipped, in place of the info's bounds, or
   *   `null` to use the info's bounds (the Compose capture passes the uncut region of a node that a
   *   sibling covers in part; see `ComposeSemantics`).
   */
  fun read(
    info: AccessibilityNodeInfo,
    view: View,
    clip: PxRect?,
    nodeId: NodeId,
    provenance: String,
    region: PxRect? = null,
  ): AffordanceAspect? {
    val actions = HashSet<Action>()
    if (info.isClickable) actions += Action.CLICK
    if (info.isLongClickable) actions += Action.LONG_CLICK
    if (info.isScrollable) actions += Action.SCROLL
    if (info.isEditable) actions += Action.EDIT
    // isChecked is deprecated on API 36 for the tri-state getChecked(), which API levels below 36,
    // including the API 34 the tests run at, do not have.
    @Suppress("DEPRECATION") val checked = if (info.isCheckable) info.isChecked else null
    if (actions.isEmpty() && checked == null) return null
    val bounds = region ?: windowBounds(info, view, clip) ?: return null
    return AffordanceAspect(
      nodeId,
      bounds,
      provenance,
      actions,
      info.isEnabled,
      checked,
      focused = info.isFocused,
      password = info.isPassword,
      inputConstraint = if (Action.EDIT in actions) inputConstraint(info.inputType) else null,
    )
  }

  /**
   * Maps a public Android [InputType] bitmask from `AccessibilityNodeInfo.getInputType()` to its
   * toolkit-neutral [AffordanceAspect.InputConstraint], or `null` when the input type does not
   * restrict characters at the key-listener level.
   */
  internal fun inputConstraint(inputType: Int): AffordanceAspect.InputConstraint? {
    val inputClass = inputType and InputType.TYPE_MASK_CLASS
    return when (inputClass) {
      InputType.TYPE_CLASS_NUMBER -> {
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        if (variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD) return null
        val flags = inputType and InputType.TYPE_MASK_FLAGS
        val signed = (flags and InputType.TYPE_NUMBER_FLAG_SIGNED) != 0
        val decimal = (flags and InputType.TYPE_NUMBER_FLAG_DECIMAL) != 0
        when {
          signed && decimal -> AffordanceAspect.InputConstraint.NUMBER_SIGNED_DECIMAL
          signed -> AffordanceAspect.InputConstraint.NUMBER_SIGNED
          decimal -> AffordanceAspect.InputConstraint.NUMBER_DECIMAL
          else -> AffordanceAspect.InputConstraint.NUMBER
        }
      }
      InputType.TYPE_CLASS_PHONE -> AffordanceAspect.InputConstraint.PHONE
      else -> null
    }
  }

  /**
   * Returns the bounds of [info] in window pixels, clipped to [clip], or `null` if nothing is left.
   * The bounds of an info are on the screen; [view], which gave the info, converts them.
   */
  private fun windowBounds(info: AccessibilityNodeInfo, view: View, clip: PxRect?): PxRect? {
    val px = Rect()
    info.getBoundsInScreen(px)
    val onScreen = IntArray(2)
    val inWindow = IntArray(2)
    view.getLocationOnScreen(onScreen)
    view.getLocationInWindow(inWindow)
    px.offset(inWindow[0] - onScreen[0], inWindow[1] - onScreen[1])
    var left = px.left.toFloat()
    var top = px.top.toFloat()
    var right = px.right.toFloat()
    var bottom = px.bottom.toFloat()
    if (clip != null) {
      left = maxOf(left, clip.left)
      top = maxOf(top, clip.top)
      right = minOf(right, clip.right)
      bottom = minOf(bottom, clip.bottom)
    }
    if (right <= left || bottom <= top) return null
    return PxRect(left, top, right, bottom)
  }
}
