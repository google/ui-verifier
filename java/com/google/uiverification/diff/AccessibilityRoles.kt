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

package com.google.uiverification.diff

import com.google.uiverification.aspect.A11yNode
import com.google.uiverification.aspect.ComposeRole

/** What TalkBack speaks as the role of a stop (docs/accessibility.md, "Role tokens"). */
enum class RoleToken(val spokenEn: String?) {
  NONE(null),
  BUTTON("Button"),
  CHECKBOX("Checkbox"),
  SWITCH("Switch"),
  TOGGLE_BUTTON("Toggle button"),
  RADIO_BUTTON("Radio button"),
  EDIT_TEXT("Edit box"),
  IMAGE("Image"),
  DROP_DOWN_LIST("Drop down list"),
  TAB("Tab"),
  UNKNOWN(null),
}

/** Maps an accessibility record ([A11yNode]) from either toolkit to its spoken [RoleToken]. */
object AccessibilityRoles {
  /**
   * Returns the [RoleToken] that TalkBack speaks for [node]: from [A11yNode.composeRole] (and
   * clickability or editability) for a Compose node, or from [A11yNode.className] (and
   * clickability) for a View node.
   */
  fun tokenOf(node: A11yNode): RoleToken {
    if (node.compose) {
      val role = node.composeRole
      return when (role) {
        ComposeRole.BUTTON -> RoleToken.BUTTON
        ComposeRole.CHECKBOX -> RoleToken.CHECKBOX
        ComposeRole.SWITCH -> RoleToken.SWITCH
        ComposeRole.RADIO_BUTTON -> RoleToken.RADIO_BUTTON
        ComposeRole.TAB -> RoleToken.TAB
        ComposeRole.DROPDOWN_LIST -> RoleToken.DROP_DOWN_LIST
        ComposeRole.IMAGE -> if (node.clickable) RoleToken.BUTTON else RoleToken.IMAGE
        ComposeRole.OTHER -> RoleToken.UNKNOWN
        null -> if (node.editable) RoleToken.EDIT_TEXT else RoleToken.NONE
      }
    }
    return when (node.className) {
      "android.widget.Button",
      "android.widget.ImageButton",
      "android.widget.ZoomButton" -> RoleToken.BUTTON
      "android.widget.ImageView",
      "android.widget.QuickContactBadge" ->
        if (node.clickable) RoleToken.BUTTON else RoleToken.IMAGE
      "android.widget.CheckBox" -> RoleToken.CHECKBOX
      "android.widget.Switch" -> RoleToken.SWITCH
      "android.widget.ToggleButton" -> RoleToken.TOGGLE_BUTTON
      "android.widget.RadioButton" -> RoleToken.RADIO_BUTTON
      "android.widget.EditText",
      "android.widget.AutoCompleteTextView",
      "android.widget.MultiAutoCompleteTextView" -> RoleToken.EDIT_TEXT
      "android.widget.Spinner" -> RoleToken.DROP_DOWN_LIST
      "android.widget.SeekBar",
      "android.widget.AbsSeekBar",
      "android.widget.RatingBar",
      "android.widget.ProgressBar",
      "android.widget.NumberPicker",
      "android.widget.CompoundButton",
      "android.widget.CheckedTextView" -> RoleToken.UNKNOWN
      else -> RoleToken.NONE
    }
  }
}
