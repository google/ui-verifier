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

import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.A11yNode
import com.google.uiverification.aspect.ComposeRole
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.PxRect
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class AccessibilityRolesTest {

  private val bounds = PxRect(0f, 0f, 10f, 10f)

  @Test
  fun composeRoles() {
    assertThat(roleOf(composeNode(role = ComposeRole.BUTTON))).isEqualTo(RoleToken.BUTTON)
    assertThat(roleOf(composeNode(role = ComposeRole.CHECKBOX))).isEqualTo(RoleToken.CHECKBOX)
    assertThat(roleOf(composeNode(role = ComposeRole.SWITCH))).isEqualTo(RoleToken.SWITCH)
    assertThat(roleOf(composeNode(role = ComposeRole.RADIO_BUTTON)))
      .isEqualTo(RoleToken.RADIO_BUTTON)
    assertThat(roleOf(composeNode(role = ComposeRole.TAB))).isEqualTo(RoleToken.TAB)
    assertThat(roleOf(composeNode(role = ComposeRole.DROPDOWN_LIST)))
      .isEqualTo(RoleToken.DROP_DOWN_LIST)
    assertThat(roleOf(composeNode(role = ComposeRole.IMAGE, clickable = true)))
      .isEqualTo(RoleToken.BUTTON)
    assertThat(roleOf(composeNode(role = ComposeRole.IMAGE, clickable = false)))
      .isEqualTo(RoleToken.IMAGE)
    assertThat(roleOf(composeNode(role = ComposeRole.OTHER))).isEqualTo(RoleToken.UNKNOWN)
    assertThat(roleOf(composeNode(role = null, editable = true))).isEqualTo(RoleToken.EDIT_TEXT)
    assertThat(roleOf(composeNode(role = null, editable = false))).isEqualTo(RoleToken.NONE)
  }

  @Test
  fun viewRoles() {
    for (cls in
      listOf("android.widget.Button", "android.widget.ImageButton", "android.widget.ZoomButton")) {
      assertThat(roleOf(viewNode(cls))).isEqualTo(RoleToken.BUTTON)
    }

    for (cls in listOf("android.widget.ImageView", "android.widget.QuickContactBadge")) {
      assertThat(roleOf(viewNode(cls, clickable = true))).isEqualTo(RoleToken.BUTTON)
      assertThat(roleOf(viewNode(cls, clickable = false))).isEqualTo(RoleToken.IMAGE)
    }

    assertThat(roleOf(viewNode("android.widget.CheckBox"))).isEqualTo(RoleToken.CHECKBOX)
    assertThat(roleOf(viewNode("android.widget.Switch"))).isEqualTo(RoleToken.SWITCH)
    assertThat(roleOf(viewNode("android.widget.ToggleButton"))).isEqualTo(RoleToken.TOGGLE_BUTTON)
    assertThat(roleOf(viewNode("android.widget.RadioButton"))).isEqualTo(RoleToken.RADIO_BUTTON)

    for (cls in
      listOf(
        "android.widget.EditText",
        "android.widget.AutoCompleteTextView",
        "android.widget.MultiAutoCompleteTextView",
      )) {
      assertThat(roleOf(viewNode(cls))).isEqualTo(RoleToken.EDIT_TEXT)
    }

    assertThat(roleOf(viewNode("android.widget.Spinner"))).isEqualTo(RoleToken.DROP_DOWN_LIST)

    for (cls in
      listOf(
        "android.widget.SeekBar",
        "android.widget.AbsSeekBar",
        "android.widget.RatingBar",
        "android.widget.ProgressBar",
        "android.widget.NumberPicker",
        "android.widget.CompoundButton",
        "android.widget.CheckedTextView",
      )) {
      assertThat(roleOf(viewNode(cls))).isEqualTo(RoleToken.UNKNOWN)
    }

    for (cls in
      listOf(
        "com.example.FancyButton",
        "android.widget.ButtonBar",
        "x.android.widget.Button",
        "android.widget.TextView",
        null,
      )) {
      assertThat(roleOf(viewNode(cls))).isEqualTo(RoleToken.NONE)
    }
  }

  private fun roleOf(node: A11yNode): RoleToken = AccessibilityRoles.tokenOf(node)

  private fun composeNode(
    role: ComposeRole?,
    clickable: Boolean = false,
    editable: Boolean = false,
  ) =
    A11yNode(
      nodeId = NodeId("0/1"),
      bounds = bounds,
      provenance = "compose 0/1",
      compose = true,
      composeRole = role,
      clickable = clickable,
      editable = editable,
    )

  private fun viewNode(className: String?, clickable: Boolean = false) =
    A11yNode(
      nodeId = NodeId("0/1"),
      bounds = bounds,
      provenance = "view 0/1",
      compose = false,
      className = className,
      clickable = clickable,
    )
}
