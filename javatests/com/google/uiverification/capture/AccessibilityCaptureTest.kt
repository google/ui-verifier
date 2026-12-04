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

package com.google.uiverification.capture

import android.app.AlertDialog
import android.content.Context
import android.os.Looper
import android.text.InputType
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button as ComposeButton
import androidx.compose.material3.RadioButton as ComposeRadioButton
import androidx.compose.material3.Switch as ComposeSwitch
import androidx.compose.material3.Tab as ComposeTab
import androidx.compose.material3.Text
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.editableText
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.password
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.material.chip.Chip
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.A11yAction
import com.google.uiverification.aspect.A11yNode
import com.google.uiverification.aspect.AccessibilitySnapshot
import com.google.uiverification.aspect.CaptureJson
import com.google.uiverification.aspect.ComposeRole
import com.google.uiverification.aspect.LiveRegion
import com.google.uiverification.aspect.NodeOrigin
import org.json.JSONObject
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
class AccessibilityCaptureTest {

  private lateinit var activity: ComponentActivity

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
  }

  @Test
  fun viewButtonRecordsClassTextClickable() {
    val snapshot = viewScreen { context ->
      Button(context).apply {
        isAllCaps = false
        text = "Log in"
      }
    }
    val node = snapshot.nodes.find { it.text == "Log in" }
    assertThat(node).isNotNull()
    assertThat(node?.className).isEqualTo("android.widget.Button")
    assertThat(node?.clickable).isTrue()
    assertThat(node?.compose).isFalse()
    assertThat(node?.enabled).isTrue()
  }

  @Test
  fun viewRoleDescriptionIsReadFromCompatExtras() {
    val snapshot = viewScreen { context ->
      View(context).apply {
        ViewCompat.setAccessibilityDelegate(
          this,
          object : AccessibilityDelegateCompat() {
            override fun onInitializeAccessibilityNodeInfo(
              host: View,
              info: AccessibilityNodeInfoCompat,
            ) {
              super.onInitializeAccessibilityNodeInfo(host, info)
              info.roleDescription = "Tab"
            }
          },
        )
      }
    }
    val node = snapshot.nodes.find { it.roleDescription != null }
    assertThat(node).isNotNull()
    assertThat(node?.roleDescription).isEqualTo("Tab")
  }

  @Test
  fun viewHeadingAndLiveRegionFlags() {
    val snapshot = viewScreen { context ->
      TextView(context).apply {
        text = "Heading"
        ViewCompat.setAccessibilityHeading(this, true)
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
      }
    }
    val node = snapshot.nodes.find { it.text == "Heading" }
    assertThat(node).isNotNull()
    assertThat(node?.heading).isTrue()
    assertThat(node?.liveRegion).isEqualTo(LiveRegion.POLITE)
  }

  @Test
  fun viewLabelForSetsLabeledByText() {
    val inputId = View.generateViewId()
    val snapshot = viewScreen { context ->
      LinearLayout(context).apply {
        addView(
          TextView(context).apply {
            text = "Username"
            labelFor = inputId
          }
        )
        addView(EditText(context).apply { id = inputId })
      }
    }
    val inputNode = snapshot.nodes.find { it.editable }
    assertThat(inputNode).isNotNull()
    assertThat(inputNode?.labeledByText).isEqualTo("Username")
  }

  @Test
  fun textInputLayoutEmptyFieldShowsHintThenError() {
    val themed = ContextThemeWrapper(activity, R.style.Theme_Material3_Light_NoActionBar)
    val layout = TextInputLayout(themed).apply { hint = "Email" }
    val editText = TextInputEditText(themed)
    layout.addView(editText)

    val snapshot1 = viewScreenWithRoot(layout)
    val field1 = snapshot1.nodes.find { it.editable }
    assertThat(field1).isNotNull()
    assertThat(field1?.hintText).isEqualTo("Email")
    assertThat(field1?.showingHintText).isTrue()

    layout.isErrorEnabled = true
    layout.error = "Invalid email"
    shadowOf(Looper.getMainLooper()).idle()
    val snapshot2 = viewScreenWithRoot(layout)
    val errorNode = snapshot2.nodes.find { it.contentInvalid }
    assertThat(errorNode).isNotNull()
    assertThat(errorNode?.error).isEqualTo("Invalid email")
  }

  @Test
  fun viewCustomActionAndClickLabel() {
    val snapshot = viewScreen { context ->
      Button(context).apply {
        isAllCaps = false
        text = "Action test"
        ViewCompat.replaceAccessibilityAction(
          this,
          AccessibilityActionCompat.ACTION_CLICK,
          "Open",
          null,
        )
        ViewCompat.addAccessibilityAction(this, "Delete") { _, _ -> true }
        // Standard actions other than click and long click are not recorded in A11yAction.
        ViewCompat.replaceAccessibilityAction(
          this,
          AccessibilityActionCompat.ACTION_SCROLL_FORWARD,
          "Scroll",
          null,
        )
      }
    }
    val node = snapshot.nodes.find { it.text == "Action test" }
    assertThat(node).isNotNull()
    assertThat(node?.actions)
      .containsExactly(
        A11yAction(A11yAction.Kind.CLICK, "Open"),
        A11yAction(A11yAction.Kind.CUSTOM, "Delete"),
      )
      .inOrder()
  }

  @Test
  fun viewChipHasVirtualChildren() {
    val themed = ContextThemeWrapper(activity, R.style.Theme_Material3_Light_NoActionBar)
    val chip =
      Chip(themed).apply {
        text = "Chip"
        isCloseIconVisible = true
        setOnCloseIconClickListener {}
      }
    val textView = TextView(themed).apply { text = "Text" }
    val composeView = ComposeView(themed).apply { setContent { Text("Compose") } }

    val root =
      FrameLayout(activity).apply {
        addView(
          LinearLayout(themed).apply {
            addView(chip)
            addView(textView)
            addView(composeView)
          }
        )
      }
    activity.setContentView(root)
    check(ScreenSettle.settle(root, idle = { shadowOf(Looper.getMainLooper()).idle() }))
    val state = ScreenCapture.capture(root, extras = CaptureExtras(accessibility = true)).state
    val snapshot = checkNotNull(state.accessibility) { "No accessibility snapshot" }
    val chipNode = snapshot.nodes.find { it.text == "Chip" }
    val textNode = snapshot.nodes.find { it.text == "Text" }
    val hostId =
      checkNotNull(state.nodes.find { it.origin == NodeOrigin.HOST }) {
          "Compose host node not captured"
        }
        .id
    val hostNode =
      checkNotNull(snapshot.nodes.find { it.nodeId == hostId }) {
        "Compose host node missing from accessibility snapshot"
      }

    assertThat(chipNode?.virtualChildren).isTrue()
    assertThat(textNode?.virtualChildren).isFalse()
    assertThat(hostNode.virtualChildren).isFalse()
  }

  @Test
  fun composeButtonRecordsRoleMergedClick() {
    val snapshot = composeScreen { ComposeButton(onClick = {}) { Text("Submit") } }
    val buttonNode = snapshot.nodes.find { it.composeRole == ComposeRole.BUTTON }
    assertThat(buttonNode).isNotNull()
    assertThat(buttonNode?.compose).isTrue()
    assertThat(buttonNode?.mergesDescendants).isTrue()
    assertThat(buttonNode?.clickable).isTrue()
  }

  @Test
  fun composeToggleableSelectableTriState() {
    val snapshot = composeScreen {
      Column {
        ComposeSwitch(checked = true, onCheckedChange = {})
        ComposeRadioButton(selected = true, onClick = {})
        ComposeTab(selected = true, onClick = {})
        TriStateCheckbox(state = ToggleableState.Indeterminate, onClick = {})
      }
    }
    val switchNode = snapshot.nodes.find { it.composeRole == ComposeRole.SWITCH }
    assertThat(switchNode).isNotNull()
    assertThat(switchNode?.checkable).isTrue()
    assertThat(switchNode?.checked).isTrue()

    val radioNode = snapshot.nodes.find { it.composeRole == ComposeRole.RADIO_BUTTON }
    assertThat(radioNode).isNotNull()
    assertThat(radioNode?.checked).isTrue()
    assertThat(radioNode?.clickable).isFalse()

    val tabNode = snapshot.nodes.find { it.composeRole == ComposeRole.TAB }
    assertThat(tabNode).isNotNull()
    assertThat(tabNode?.selected).isTrue()
    assertThat(tabNode?.checked).isFalse()

    val triNode = snapshot.nodes.find { it.composeRole == ComposeRole.CHECKBOX }
    assertThat(triNode).isNotNull()
    assertThat(triNode?.partial).isTrue()
    assertThat(triNode?.checkable).isTrue()
  }

  @Test
  fun composeTextFieldEditableErrorPassword() {
    val snapshot = composeScreen {
      Box(
        Modifier.size(50.dp).semantics {
          set(SemanticsProperties.IsEditable, true)
          editableText = AnnotatedString("secret")
          error("Bad input")
          password()
        }
      )
    }
    val fieldNode = snapshot.nodes.find { it.editable }
    assertThat(fieldNode).isNotNull()
    assertThat(fieldNode?.editable).isTrue()
    assertThat(fieldNode?.contentInvalid).isTrue()
    assertThat(fieldNode?.error).isEqualTo("Bad input")
    assertThat(fieldNode?.password).isTrue()
    assertThat(fieldNode?.text).isEqualTo("<non-empty>")
  }

  /** An empty Compose password field, and one that only has a placeholder, have no value. */
  @Test
  fun composeEmptyPasswordFieldHasNoValue() {
    val snapshot = composeScreen {
      Column {
        Box(
          Modifier.size(50.dp).semantics {
            set(SemanticsProperties.IsEditable, true)
            editableText = AnnotatedString("")
            password()
          }
        )
        Box(
          Modifier.size(50.dp).semantics {
            set(SemanticsProperties.IsEditable, true)
            text = AnnotatedString("Password")
            password()
          }
        )
      }
    }
    val fields = snapshot.nodes.filter { it.editable }
    assertThat(fields).hasSize(2)
    assertThat(fields.map { it.text }).containsExactly("", "")
  }

  /**
   * A View password field is masked when it has text, and has no value when it is empty and shows
   * its hint, which is no typed value.
   */
  @Test
  fun viewPasswordFieldIsMaskedAndAnEmptyOneHasNoValue() {
    val passwordType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
    val filled = viewScreen { context ->
      EditText(context).apply {
        inputType = passwordType
        setText("secret")
      }
    }
    val filledField = filled.nodes.single { it.editable }
    assertThat(filledField.password).isTrue()
    assertThat(filledField.text).isEqualTo(A11yNode.MASKED_PASSWORD_TEXT)

    val empty = viewScreen { context ->
      EditText(context).apply {
        inputType = passwordType
        hint = "Password"
      }
    }
    val emptyField = empty.nodes.single { it.editable }
    assertThat(emptyField.password).isTrue()
    assertThat(emptyField.text).isEqualTo("")
  }

  @Test
  fun composeClearAndSetSemanticsHidesDescendants() {
    val snapshot = composeScreen { Box(Modifier.clearAndSetSemantics {}) { Text("Hidden") } }
    assertThat(snapshot.nodes.none { it.text == "Hidden" }).isTrue()
  }

  @Test
  fun composeCustomActions() {
    val snapshot = composeScreen {
      Box(
        Modifier.size(50.dp).semantics {
          customActions = listOf(CustomAccessibilityAction("Archive") { true })
        }
      )
    }
    val node = snapshot.nodes.find { it.actions.any { a -> a.label == "Archive" } }
    assertThat(node).isNotNull()
    assertThat(node?.actions).containsExactly(A11yAction(A11yAction.Kind.CUSTOM, "Archive"))
  }

  @Test
  fun recordsMatchProviderForUncoveredLeaves() {
    val button =
      Button(activity).apply {
        isAllCaps = false
        text = "Provider match"
        contentDescription = "Described"
      }
    val snapshot = viewScreen { _ -> button }
    val node = snapshot.nodes.single { it.text == "Provider match" }
    val info = button.createAccessibilityNodeInfo()

    assertThat(node.clickable).isEqualTo(info.isClickable)
    assertThat(node.longClickable).isEqualTo(info.isLongClickable)
    assertThat(node.checkable).isEqualTo(info.isCheckable)
    @Suppress("DEPRECATION") assertThat(node.checked).isEqualTo(info.isChecked)
    assertThat(node.enabled).isEqualTo(info.isEnabled)
    assertThat(node.contentDescription).isEqualTo(info.contentDescription?.toString())
    assertThat(node.text).isEqualTo(info.text?.toString())
  }

  @Test
  fun captureWithoutFlagHasNoSnapshot() {
    val root =
      FrameLayout(activity).apply { addView(Button(activity).apply { text = "Flag test" }) }
    activity.setContentView(root)
    check(ScreenSettle.settle(root, idle = { shadowOf(Looper.getMainLooper()).idle() }))

    val withoutFlag = ScreenCapture.capture(root, extras = CaptureExtras.NONE)
    assertThat(withoutFlag.state.accessibility).isNull()
  }

  @Test
  fun captureWithFlagLeavesOtherAspectsIdentical() {
    val root =
      FrameLayout(activity).apply { addView(Button(activity).apply { text = "Flag test" }) }
    activity.setContentView(root)
    check(ScreenSettle.settle(root, idle = { shadowOf(Looper.getMainLooper()).idle() }))

    val withoutFlag = ScreenCapture.capture(root, extras = CaptureExtras.NONE)
    val withFlag = ScreenCapture.capture(root, extras = CaptureExtras(accessibility = true))
    assertThat(withFlag.state.accessibility).isNotNull()

    assertThat(withFlag.state.aspects).isEqualTo(withoutFlag.state.aspects)
    assertThat(withFlag.state.nodes).isEqualTo(withoutFlag.state.nodes)
    assertThat(withFlag.state.windows).isEqualTo(withoutFlag.state.windows)
    assertThat(withFlag.state.gate).isEqualTo(withoutFlag.state.gate)

    val jsonWithout = CaptureJson.write(withoutFlag)
    val jsonWith = CaptureJson.write(withFlag)
    val objWith = JSONObject(jsonWith)
    objWith.remove("accessibility")
    val objWithout = JSONObject(jsonWithout)
    assertThat(objWith.toString()).isEqualTo(objWithout.toString())
  }

  @Test
  fun snapshotMovesWithDialogWindow() {
    val root = FrameLayout(activity)
    activity.setContentView(root)
    val dialog =
      AlertDialog.Builder(activity).setTitle("Dialog Title").setMessage("Dialog Message").create()
    dialog.show()
    check(ScreenSettle.settle(root, idle = { shadowOf(Looper.getMainLooper()).idle() }))

    val capture = ScreenCapture.capture(root, extras = CaptureExtras(accessibility = true))
    val snapshot = checkNotNull(capture.state.accessibility) { "No accessibility snapshot" }
    val dn =
      checkNotNull(snapshot.nodes.find { it.text == "Dialog Title" }) {
        "Dialog title node not found in accessibility snapshot"
      }
    val dw =
      checkNotNull(capture.state.windows.find { it.index > 0 }) {
        "Dialog window not found in capture"
      }
    val contained =
      dn.bounds.left >= dw.bounds.left &&
        dn.bounds.right <= dw.bounds.right &&
        dn.bounds.top >= dw.bounds.top &&
        dn.bounds.bottom <= dw.bounds.bottom
    assertThat(contained).isTrue()
    dialog.dismiss()
  }

  private fun viewScreen(content: (Context) -> View): AccessibilitySnapshot {
    val root = FrameLayout(activity)
    root.addView(content(activity))
    return viewScreenWithRoot(root)
  }

  private fun viewScreenWithRoot(root: View): AccessibilitySnapshot {
    activity.setContentView(root)
    check(ScreenSettle.settle(root, idle = { shadowOf(Looper.getMainLooper()).idle() }))
    val result = ScreenCapture.capture(root, extras = CaptureExtras(accessibility = true))
    return checkNotNull(result.state.accessibility) { "No accessibility snapshot" }
  }

  private fun composeScreen(content: @Composable () -> Unit): AccessibilitySnapshot {
    val root = ComposeView(activity).apply { setContent { Box { content() } } }
    activity.setContentView(root)
    check(ScreenSettle.settle(root, idle = { shadowOf(Looper.getMainLooper()).idle() }))
    val result = ScreenCapture.capture(root, extras = CaptureExtras(accessibility = true))
    return checkNotNull(result.state.accessibility) { "No accessibility snapshot" }
  }
}
