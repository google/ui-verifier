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

// Exercises both TextFieldState and value-callback TextField/OutlinedTextField overloads.
@file:Suppress("DEPRECATION")

package com.google.uiverification.capture

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.text.TextUtils
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.AffordanceAspect
import com.google.uiverification.aspect.Anchor
import com.google.uiverification.aspect.ImageAspect
import com.google.uiverification.aspect.TargetResolution
import com.google.uiverification.aspect.UiTarget
import java.time.Duration
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
class TargetResolverTest {

  private lateinit var activity: ComponentActivity

  @Before
  fun setUp() {
    activity = newActivity()
  }

  private fun newActivity(): ComponentActivity {
    val controller = Robolectric.buildActivity(ComponentActivity::class.java)
    controller.get().setTheme(R.style.Theme_Material3_Light_NoActionBar)
    return controller.setup().get()
  }

  @Test
  fun resolvesByText_andTappingResolvedCenterClicksBothToolkits() {
    var viewClicked = false
    val viewRoot = viewScreen { context ->
      LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(button(context, "Cancel"))
        addView(button(context, "Save").apply { setOnClickListener { viewClicked = true } })
      }
    }
    val viewTarget = requireResolve(viewRoot, UiTarget(text = "Save"))
    tap(viewTarget)
    assertThat(viewClicked).isTrue()

    var composeClicked = false
    val composeRoot = composeScreen {
      Column {
        Box(Modifier.size(100.dp, 48.dp).clickable {}) { BasicText("Cancel") }
        Box(Modifier.size(100.dp, 48.dp).clickable { composeClicked = true }) { BasicText("Save") }
      }
    }
    val composeTarget = requireResolve(composeRoot, UiTarget(text = "Save"))
    tap(composeTarget)
    assertThat(composeClicked).isTrue()
  }

  @Test
  fun resolvesEditableByHint_onEditTextAndTextInputLayoutAndComposeTextField() {
    val viewRoot = viewScreen { context ->
      LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(EditText(context).apply { hint = "Search query" })
        addView(
          TextInputLayout(context).apply {
            hint = "Email address"
            addView(TextInputEditText(this.context))
          }
        )
      }
    }
    val viewPlain = requireResolve(viewRoot, UiTarget(hint = "Search query"))
    val viewMaterial = requireResolve(viewRoot, UiTarget(hint = "Email address"))
    val viewByEditableAndText =
      requireResolve(viewRoot, UiTarget(text = "Email address", editable = true))
    assertThat(viewMaterial.nodeId).isEqualTo(viewByEditableAndText.nodeId)
    assertThat(viewMaterial.nodeId).isNotEqualTo(viewPlain.nodeId)

    val composeRoot = composeScreen {
      MaterialTheme {
        Column {
          BasicTextField(
            state = rememberTextFieldState(),
            decorator = { inner ->
              Box {
                BasicText("Search query")
                inner()
              }
            },
          )
          OutlinedTextField(value = "", onValueChange = {}, label = { Text("Email address") })
        }
      }
    }
    val composePlain = requireResolve(composeRoot, UiTarget(hint = "Search query"))
    val composeMaterial = requireResolve(composeRoot, UiTarget(hint = "Email address"))
    val composeByEditableAndText =
      requireResolve(composeRoot, UiTarget(text = "Email address", editable = true))
    assertThat(composeMaterial.nodeId).isEqualTo(composeByEditableAndText.nodeId)
    assertThat(composeMaterial.nodeId).isNotEqualTo(composePlain.nodeId)
  }

  @Test
  fun resolvesAPasswordToggleInsideAField_toTheToggle_andTheFieldByItsLabel_onBothToolkits() {
    lateinit var layout: TextInputLayout
    lateinit var viewField: TextInputEditText
    val viewRoot = viewScreen { context ->
      TextInputLayout(context).apply {
        layout = this
        hint = "Password"
        endIconMode = TextInputLayout.END_ICON_PASSWORD_TOGGLE
        viewField =
          TextInputEditText(this.context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText("secret")
          }
        addView(viewField)
      }
    }
    val description = layout.endIconContentDescription.toString()
    val viewToggle = requireResolve(viewRoot, UiTarget(contentDescription = description))
    val viewByLabel = requireResolve(viewRoot, UiTarget(hint = "Password"))
    // The View toggle is a sibling of the field, next to it.
    assertThat(viewToggle.nodeId).isNotEqualTo(viewByLabel.nodeId)
    tap(viewToggle)
    assertThat(viewField.transformationMethod).isNull()

    var checked by mutableStateOf(false)
    val composeRoot = composeScreen {
      MaterialTheme {
        TextField(
          value = "secret",
          onValueChange = {},
          label = { Text("Password") },
          trailingIcon = {
            IconToggleButton(checked = checked, onCheckedChange = { checked = it }) {
              Icon(ColorPainter(ComposeColor.Black), contentDescription = description)
            }
          },
        )
      }
    }
    val composeToggle = requireResolve(composeRoot, UiTarget(contentDescription = description))
    val composeByLabel = requireResolve(composeRoot, UiTarget(hint = "Password"))
    val composeByEditableAndText =
      requireResolve(composeRoot, UiTarget(text = "Password", editable = true))
    assertThat(composeByLabel.nodeId).isEqualTo(composeByEditableAndText.nodeId)
    assertInside(composeToggle, composeByLabel)
    tap(composeToggle)
    assertThat(checked).isTrue()
  }

  @Test
  fun resolvesLeadingIconsAndTrailingButtonsInsideComposeFields_whereAUserTaps() {
    var query by mutableStateOf("query")
    var filterClicked = false
    val root = composeScreen {
      MaterialTheme {
        Column {
          OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("Search") },
            leadingIcon = {
              Icon(ColorPainter(ComposeColor.Red), contentDescription = "Search icon")
            },
            trailingIcon = {
              IconButton(onClick = { query = "" }) {
                Icon(ColorPainter(ComposeColor.Black), contentDescription = "Clear text")
              }
            },
          )
          TextField(
            value = "",
            onValueChange = {},
            placeholder = { Text("Filter") },
            trailingIcon = {
              Box(
                Modifier.size(48.dp)
                  .clickable { filterClicked = true }
                  .semantics { contentDescription = "Filter options" }
              ) {
                Icon(ColorPainter(ComposeColor.Blue), contentDescription = null)
              }
            },
          )
        }
      }
    }
    val searchField = requireResolve(root, UiTarget(hint = "Search"))
    val filterField = requireResolve(root, UiTarget(hint = "Filter"))
    assertThat(searchField.nodeId).isNotEqualTo(filterField.nodeId)

    val leading = requireResolve(root, UiTarget(contentDescription = "Search icon"))
    assertInside(leading, searchField)
    assertThat(leading.centerX).isLessThan(searchField.centerX)

    val clear = requireResolve(root, UiTarget(contentDescription = "Clear text"))
    assertInside(clear, searchField)
    tap(clear)
    assertThat(query).isEmpty()

    val filter = requireResolve(root, UiTarget(contentDescription = "Filter options"))
    assertInside(filter, filterField)
    tap(filter)
    assertThat(filterClicked).isTrue()
  }

  /** Asserts that [inner] is an element inside the field [field], not the field itself. */
  private fun assertInside(inner: ResolvedTarget, field: ResolvedTarget) {
    assertThat(inner.nodeId).isNotEqualTo(field.nodeId)
    assertThat(inner.bounds.left).isAtLeast(field.bounds.left)
    assertThat(inner.bounds.top).isAtLeast(field.bounds.top)
    assertThat(inner.bounds.right).isAtMost(field.bounds.right)
    assertThat(inner.bounds.bottom).isAtMost(field.bounds.bottom)
    assertThat(inner.bounds.width).isLessThan(field.bounds.width / 2)
  }

  @Test
  fun resolvesByContentDescription_andFallsBackToImageFingerprintWhenWordingDiffers() {
    var viewClicked = false
    val viewRoot = viewScreen { context ->
      LinearLayout(context).apply {
        addView(
          ImageView(context).apply {
            setImageDrawable(ColorDrawable(Color.RED))
            contentDescription = "Navigate up"
            setOnClickListener { viewClicked = true }
          },
          LinearLayout.LayoutParams(px(24), px(24)),
        )
        addView(
          ImageView(context).apply {
            setImageDrawable(ColorDrawable(Color.BLUE))
            contentDescription = "Settings"
          },
          LinearLayout.LayoutParams(px(24), px(24)),
        )
      }
    }
    val redFingerprint =
      ScreenCapture.capture(viewRoot).aspects.filterIsInstance<ImageAspect>().first().fingerprint
    val targetWithFallback =
      UiTarget(contentDescription = "Navigate up", imageFingerprint = redFingerprint)
    val resolvedView = requireResolve(viewRoot, targetWithFallback)
    tap(resolvedView)
    assertThat(viewClicked).isTrue()

    var composeClicked = false
    val composeRoot = composeScreen {
      Row {
        Image(
          painter = ColorPainter(ComposeColor.Red),
          // Wording differs ("Back" instead of "Navigate up"), but the icon is the same.
          contentDescription = "Back",
          modifier = Modifier.size(24.dp).clickable { composeClicked = true },
        )
        Image(
          painter = ColorPainter(ComposeColor.Blue),
          contentDescription = "Settings",
          modifier = Modifier.size(24.dp),
        )
      }
    }

    val resolvedCompose = requireResolve(composeRoot, targetWithFallback)
    tap(resolvedCompose)
    assertThat(composeClicked).isTrue()

    assertThat(resolve(composeRoot, UiTarget(hasImage = true, index = 1))).isNotNull()
  }

  @Test
  fun resolvesCheckables_forLabeledAndRowCheckablesOnBothToolkits() {
    var viewChecked = false
    val viewRoot = viewScreen { context ->
      LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(
          LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(TextView(context).apply { text = "Wi-Fi" })
            addView(CheckBox(context))
          }
        )
        addView(
          LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(TextView(context).apply { text = "Bluetooth" })
            addView(
              CheckBox(context).apply {
                setOnCheckedChangeListener { _, isChecked -> viewChecked = isChecked }
              }
            )
          }
        )
      }
    }
    val viewByText = requireResolve(viewRoot, UiTarget(text = "Bluetooth", checkable = true))
    tap(viewByText)
    assertThat(viewChecked).isTrue()

    var composeChecked = false
    val composeRoot = composeScreen {
      var bluetooth by remember { mutableStateOf(false) }
      Column {
        Row(Modifier.toggleable(value = false, role = Role.Checkbox, onValueChange = {})) {
          BasicText("Wi-Fi")
        }
        Row(
          Modifier.toggleable(
            value = bluetooth,
            role = Role.Checkbox,
            onValueChange = {
              bluetooth = it
              composeChecked = it
            },
          )
        ) {
          BasicText("Bluetooth")
        }
      }
    }
    val composeByText = requireResolve(composeRoot, UiTarget(text = "Bluetooth", checkable = true))
    tap(composeByText)
    assertThat(composeChecked).isTrue()
  }

  @Test
  fun disambiguatesRepeatedRowsWithWithinSelector() {
    val target = UiTarget(text = "Delete", within = UiTarget(text = "Row 2"))
    var deletedRow = -1
    val viewRoot = viewScreen { context ->
      LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        for (i in 1..3) {
          addView(
            LinearLayout(context).apply {
              orientation = LinearLayout.HORIZONTAL
              addView(TextView(context).apply { text = "Row $i" })
              addView(button(context, "Delete").apply { setOnClickListener { deletedRow = i } })
            }
          )
        }
      }
    }
    val resolvedView = requireResolve(viewRoot, target)
    tap(resolvedView)
    assertThat(deletedRow).isEqualTo(2)

    var composeDeletedRow = -1
    val composeRoot = composeScreen {
      Column {
        for (i in 1..3) {
          Row {
            BasicText("Row $i")
            Box(Modifier.size(64.dp, 36.dp).clickable { composeDeletedRow = i }) {
              BasicText("Delete")
            }
          }
        }
      }
    }
    val resolvedCompose = requireResolve(composeRoot, target)
    tap(resolvedCompose)
    assertThat(composeDeletedRow).isEqualTo(2)
  }

  @Test
  fun ordersCandidatesByVisualReadingOrder_evenWhenTreeOrderIsReversed() {
    // View adds the top item first (y=0) and bottom item second (y=100dp).
    val viewRoot = viewScreen { context ->
      FrameLayout(context).apply {
        addView(
          TextView(context).apply { text = "Action" },
          FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = 0 },
        )
        addView(
          TextView(context).apply { text = "Action" },
          FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = px(100) },
        )
      }
    }
    val viewFirst = requireResolve(viewRoot, UiTarget(text = "Action", index = 0))
    val viewSecond = requireResolve(viewRoot, UiTarget(text = "Action", index = 1))
    assertThat(viewFirst.centerY).isLessThan(viewSecond.centerY)

    // Compose emits the bottom item first in tree order (offset y=100.dp) and top item second
    // (offset y=0.dp).
    val composeRoot = composeScreen {
      Box {
        BasicText("Action", Modifier.offset(y = 100.dp))
        BasicText("Action", Modifier.offset(y = 0.dp))
      }
    }
    val composeFirst = requireResolve(composeRoot, UiTarget(text = "Action", index = 0))
    val composeSecond = requireResolve(composeRoot, UiTarget(text = "Action", index = 1))
    assertThat(composeFirst.centerY).isLessThan(composeSecond.centerY)
  }

  @Test
  fun ignoresGoneInvisibleAndZeroAlphaElements() {
    val viewRoot = viewScreen { context ->
      LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(
          TextView(context).apply {
            text = "Hidden"
            visibility = View.GONE
          }
        )
        addView(
          TextView(context).apply {
            text = "Invisible"
            visibility = View.INVISIBLE
          }
        )
        addView(
          TextView(context).apply {
            text = "Transparent"
            alpha = 0f
          }
        )
      }
    }
    assertThat(resolve(viewRoot, UiTarget(text = "Hidden"))).isNull()
    assertThat(resolve(viewRoot, UiTarget(text = "Invisible"))).isNull()
    assertThat(resolve(viewRoot, UiTarget(text = "Transparent"))).isNull()

    val composeRoot = composeScreen {
      Column {
        BasicText("Transparent", Modifier.alpha(0f))
        Checkbox(checked = false, onCheckedChange = {}, modifier = Modifier.alpha(0f))
      }
    }
    assertThat(resolve(composeRoot, UiTarget(text = "Transparent"))).isNull()
    assertThat(resolve(composeRoot, UiTarget(checkable = true))).isNull()
  }

  @Test
  fun resolvesScrollableContainers_andComputesAnchors() {
    val viewRoot = viewScreen { context ->
      ScrollView(context).apply { addView(View(context).apply { minimumHeight = px(1000) }) }
    }
    val composeRoot = composeScreen {
      Column(Modifier.size(200.dp, 200.dp).verticalScroll(rememberScrollState())) {
        Spacer(Modifier.height(1000.dp))
      }
    }

    val viewScroll = resolve(viewRoot, UiTarget(scrollable = true))
    val composeScroll = requireResolve(composeRoot, UiTarget(scrollable = true))
    assertThat(viewScroll).isNotNull()

    val (startX, _) = composeScroll.point(Anchor.START)
    val (centerX, _) = composeScroll.point(Anchor.CENTER)
    val (endX, _) = composeScroll.point(Anchor.END)
    assertThat(startX).isLessThan(centerX)
    assertThat(centerX).isLessThan(endX)
  }

  @Test
  fun matchesDrawnTextOnly_notRawViewTextBeforeAllCapsOrMasking() {
    val viewRoot = viewScreen { context ->
      LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(
          Button(context).apply {
            text = "Save"
            isAllCaps = true
          }
        )
        addView(
          EditText(context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText("secret")
          }
        )
      }
    }
    val composeRoot = composeScreen {
      Column {
        Box(Modifier.size(100.dp, 48.dp).clickable {}) { BasicText("SAVE") }
        BasicText("••••••")
      }
    }

    for (root in listOf(viewRoot, composeRoot)) {
      assertThat(resolve(root, UiTarget(text = "SAVE"))).isNotNull()
      assertThat(TargetResolver.resolve(root, UiTarget(text = "Save")))
        .isEqualTo(TargetLookup.Unresolved)
      assertThat(TargetResolver.resolve(root, UiTarget(text = "secret")))
        .isEqualTo(TargetLookup.Unresolved)
    }
  }

  @Test
  fun reportsAmbiguityWithoutIndex_onBothToolkits() {
    val viewRoot = viewScreen { context ->
      LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        for (i in 1..2) {
          addView(
            LinearLayout(context).apply {
              addView(TextView(context).apply { text = "Row" })
              addView(button(context, "Delete"))
            }
          )
        }
      }
    }
    val composeRoot = composeScreen {
      Column {
        for (i in 1..2) {
          Row {
            BasicText("Row")
            Box(Modifier.size(64.dp, 36.dp).clickable {}) { BasicText("Delete") }
          }
        }
      }
    }

    for (root in listOf(viewRoot, composeRoot)) {
      val ambiguous = TargetResolver.resolve(root, UiTarget(text = "Delete"))
      assertThat(ambiguous).isEqualTo(TargetLookup.Ambiguous(2))
      assertThat(ambiguous.resolution).isEqualTo(TargetResolution.AMBIGUOUS)
      assertThat(ambiguous.target).isNull()
      assertThat(
          TargetResolver.resolve(root, UiTarget(text = "Delete", within = UiTarget(text = "Row")))
        )
        .isEqualTo(TargetLookup.Ambiguous(2))
      assertThat(TargetResolver.resolve(root, UiTarget(text = "Delete", index = 2)))
        .isEqualTo(TargetLookup.Unresolved)
      val second = TargetResolver.resolve(root, UiTarget(text = "Delete", index = 1))
      assertThat(second.resolution).isEqualTo(TargetResolution.RESOLVED)
    }
  }

  @Test
  fun ordersSideBySideElementsLeftToRight_whenTheirVerticalCentersDiffer() {
    // The left element sits 6 px lower than the right one: a fixed 4 px band would put the right
    // element first, although both are on one row.
    val viewRoot = viewScreen { context ->
      LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        isBaselineAligned = false
        addView(
          TextView(context).apply { text = "Pick" },
          LinearLayout.LayoutParams(px(80), px(40)).apply { topMargin = 6 },
        )
        addView(
          TextView(context).apply { text = "Pick" },
          LinearLayout.LayoutParams(px(80), px(40)),
        )
      }
    }
    val composeRoot = composeScreen {
      Row {
        BasicText("Pick", Modifier.offset { IntOffset(0, 6) }.size(80.dp, 40.dp))
        BasicText("Pick", Modifier.size(80.dp, 40.dp))
      }
    }

    for (root in listOf(viewRoot, composeRoot)) {
      val first = requireResolve(root, UiTarget(text = "Pick", index = 0))
      val second = requireResolve(root, UiTarget(text = "Pick", index = 1))
      assertThat(first.centerX).isLessThan(second.centerX)
      assertThat(first.centerY).isGreaterThan(second.centerY)
    }
  }

  @Test
  fun resolvesALinkToItsCharactersInsideTheDrawnText() {
    val viewRoot = viewScreen { context ->
      LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(TextView(context).apply { text = "Read the terms" })
        addView(EditText(context).apply { hint = "Search terms" })
      }
    }
    val composeRoot = composeScreen { BasicText("Read the terms") }

    for (root in listOf(viewRoot, composeRoot)) {
      val resolved = requireResolve(root, UiTarget(text = "Read the terms", link = "terms"))
      assertThat(resolved.link).isEqualTo(LinkRange("Read the terms", 9, 14))
      assertThat(requireResolve(root, UiTarget(text = "Read the terms")).link).isNull()
    }
    // A View hint is a HintAspect, not text a link can point into.
    assertThat(TargetResolver.resolve(viewRoot, UiTarget(text = "Search terms", link = "terms")))
      .isEqualTo(TargetLookup.Unresolved)
  }

  @Test
  fun proposesUniqueTargetsAndAnIndexOnlyForRepeatedElements() {
    val viewRoot = viewScreen { context ->
      LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(button(context, "Save"))
        addView(button(context, "Delete"))
        addView(button(context, "Delete"))
        addView(
          ImageView(context).apply {
            setImageDrawable(ColorDrawable(Color.RED))
            contentDescription = "Navigate up"
          },
          LinearLayout.LayoutParams(px(24), px(24)),
        )
      }
    }
    val composeRoot = composeScreen {
      Column {
        Box(Modifier.size(100.dp, 48.dp).clickable {}) { BasicText("Save") }
        Box(Modifier.size(100.dp, 48.dp).clickable {}) { BasicText("Delete") }
        Box(Modifier.size(100.dp, 48.dp).clickable {}) { BasicText("Delete") }
        Image(
          painter = ColorPainter(ComposeColor.Red),
          contentDescription = "Navigate up",
          modifier = Modifier.size(24.dp),
        )
      }
    }

    for (root in listOf(viewRoot, composeRoot)) {
      val proposals = TargetResolver.proposeTargets(root)

      assertThat(proposals.map { it.target })
        .containsAtLeast(
          UiTarget(text = "Save"),
          UiTarget(text = "Delete", index = 0),
          UiTarget(text = "Delete", index = 1),
          UiTarget(contentDescription = "Navigate up"),
        )
        .inOrder()
      for (proposal in proposals) {
        val resolved = TargetResolver.resolve(root, proposal.target)
        assertThat(resolved.target?.nodeId).isEqualTo(proposal.nodeId)
        assertThat(proposal.needsIndex).isEqualTo(proposal.target.text == "Delete")
      }
    }
  }

  /**
   * An ellipsized text is named by its whole text, which no screen width cuts, and still resolves
   * by the characters drawn.
   */
  @Test
  fun ellipsizedText_isNamedByItsWholeText() {
    val whole = "Hello World Hello World Hello"
    val viewRoot = viewScreen { context ->
      TextView(context).apply {
        text = whole
        maxWidth = 240
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
      }
    }
    val composeRoot = composeScreen {
      BasicText(whole, Modifier.width(120.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }

    for (root in listOf(viewRoot, composeRoot)) {
      val proposal = TargetResolver.proposeTargets(root).single()
      assertThat(proposal.target).isEqualTo(UiTarget(text = whole))
      assertThat(TargetResolver.resolve(root, UiTarget(text = whole)).target?.nodeId)
        .isEqualTo(proposal.nodeId)
    }
  }

  /**
   * A header button and the background of every swipeable row carry one description. A View list
   * swiped with `ItemTouchHelper` draws that background only while a row is swiped, so the button
   * alone has the description; a Compose `SwipeToDismissBox` composes the background of every row
   * and draws the row over it. The target resolves to what a finger can touch on both toolkits, the
   * button; with an index, every match still counts. Without the button, the covered backgrounds
   * stay ambiguous.
   */
  @Test
  fun resolvesAmongCoveredMatches_theOneAFingerCanTouch_onBothToolkits() {
    val name = "Clear history"
    var viewClicked = false
    val viewRoot = viewScreen { context ->
      LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(
          ImageView(context).apply {
            setImageDrawable(ColorDrawable(Color.RED))
            contentDescription = name
            setOnClickListener { viewClicked = true }
          },
          LinearLayout.LayoutParams(px(48), px(48)),
        )
        for (i in 1..3) {
          addView(
            TextView(context).apply {
              text = "Row $i"
              setBackgroundColor(Color.WHITE)
              setOnClickListener {}
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, px(48)),
          )
        }
      }
    }
    var composeClicked = false
    val swipeList: @Composable (Boolean) -> Unit = { withButton ->
      MaterialTheme {
        Column {
          if (withButton) {
            IconButton(onClick = { composeClicked = true }) {
              Icon(ColorPainter(ComposeColor.Red), contentDescription = name)
            }
          }
          for (i in 1..3) {
            SwipeToDismissBox(
              state = rememberSwipeToDismissBoxState(),
              backgroundContent = {
                Box(Modifier.fillMaxSize().background(ComposeColor.Red)) {
                  Icon(
                    ColorPainter(ComposeColor.White),
                    contentDescription = name,
                    modifier = Modifier.align(Alignment.CenterEnd).size(24.dp),
                  )
                }
              },
            ) {
              Box(
                Modifier.fillMaxWidth().height(48.dp).background(ComposeColor.White).clickable {}
              ) {
                Text("Row $i")
              }
            }
          }
        }
      }
    }

    val viewTarget = requireResolve(viewRoot, UiTarget(contentDescription = name))
    tap(viewTarget)
    assertThat(viewClicked).isTrue()

    val composeRoot = composeScreen { swipeList(true) }
    val composeTarget = requireResolve(composeRoot, UiTarget(contentDescription = name))
    assertThat(TargetResolver.proposeTargets(composeRoot).map { it.target })
      .contains(UiTarget(contentDescription = name))
    assertThat(TargetResolver.resolve(composeRoot, UiTarget(contentDescription = name, index = 3)))
      .isInstanceOf(TargetLookup.Resolved::class.java)
    tap(composeTarget)
    assertThat(composeClicked).isTrue()

    // Mutant: the button is gone, and only the covered backgrounds carry the description.
    val mutantRoot = composeScreen { swipeList(false) }
    assertThat(TargetResolver.resolve(mutantRoot, UiTarget(contentDescription = name)))
      .isEqualTo(TargetLookup.Ambiguous(3))
  }

  /**
   * A Compose field named by a placeholder `Text` drawn over a `BasicTextField` as its sibling
   * resolves by that hint, as an `EditText` does by its own hint. A trailing button's text, which
   * lies outside the field, names no field on either toolkit.
   */
  @Test
  fun resolvesAFieldByAPlaceholderDrawnOverIt_notByATextBesideIt() {
    val hint = "Share comment"
    val viewRoot = viewScreen { context ->
      LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        addView(
          EditText(context).apply { this.hint = hint },
          LinearLayout.LayoutParams(0, px(96), 1f),
        )
        addView(button(context, "Post"))
      }
    }
    val composeRoot = composeScreen {
      MaterialTheme {
        Row(Modifier.fillMaxWidth()) {
          Box(Modifier.weight(1f).height(96.dp).clickable {}.padding(12.dp)) {
            Text(hint)
            BasicTextField(state = rememberTextFieldState(), modifier = Modifier.fillMaxSize())
          }
          Box(Modifier.size(64.dp, 48.dp).clickable {}) { Text("Post") }
        }
      }
    }

    for (root in listOf(viewRoot, composeRoot)) {
      val byHint = requireResolve(root, UiTarget(hint = hint))
      assertThat(byHint.nodeId).isEqualTo(requireResolve(root, UiTarget(editable = true)).nodeId)
      assertThat(TargetResolver.resolve(root, UiTarget(hint = "Post")))
        .isEqualTo(TargetLookup.Unresolved)
      assertThat(TargetResolver.resolve(root, UiTarget(text = "Post", editable = true)))
        .isEqualTo(TargetLookup.Unresolved)
    }
  }

  /**
   * A row of an allow list with a decorative image, a domain, and an overflow image that opens a
   * menu. `hasImage` within the row matches both images, which a finger can both touch. For a
   * click, the target names the overflow, the one match that takes a click itself (View) or through
   * its clickable parent (Compose); without an action, or for a long click that neither takes, it
   * stays ambiguous. Mutant: an image that takes a click too keeps a click ambiguous.
   */
  @Test
  fun resolvesAmongMatchesAFingerCanTouch_theOneThatTakesTheAction_onBothToolkits() {
    val domain = "alpha.example.com"
    val target = UiTarget(hasImage = true, within = UiTarget(text = domain))
    var viewClicked = false
    val viewRow: (Boolean) -> View = { imageClicks ->
      viewScreen { context ->
        LinearLayout(context).apply {
          orientation = LinearLayout.HORIZONTAL
          addView(
            ImageView(context).apply {
              setImageDrawable(ColorDrawable(Color.RED))
              if (imageClicks) setOnClickListener {}
            },
            LinearLayout.LayoutParams(px(24), px(24)),
          )
          addView(TextView(context).apply { text = domain })
          addView(
            ImageView(context).apply {
              setImageDrawable(ColorDrawable(Color.BLACK))
              contentDescription = "More options"
              setOnClickListener { viewClicked = true }
            },
            LinearLayout.LayoutParams(px(24), px(24)),
          )
        }
      }
    }
    var composeClicked = false
    val composeRow: (Boolean) -> View = { imageClicks ->
      composeScreen {
        Row {
          val image = if (imageClicks) Modifier.clickable {} else Modifier
          Image(ColorPainter(ComposeColor.Red), null, image.size(24.dp))
          BasicText(domain)
          Box(Modifier.size(24.dp).clickable { composeClicked = true }) {
            Image(ColorPainter(ComposeColor.Black), "More options", Modifier.size(24.dp))
          }
        }
      }
    }

    // Each screen is built just before its checks.
    for ((index, build) in listOf(viewRow, composeRow).withIndex()) {
      val root = build(false)
      assertThat(TargetResolver.resolve(root, target)).isEqualTo(TargetLookup.Ambiguous(2))
      assertThat(TargetResolver.resolve(root, target, takes = AffordanceAspect.Action.LONG_CLICK))
        .isEqualTo(TargetLookup.Ambiguous(2))
      val click = TargetResolver.resolve(root, target, takes = AffordanceAspect.Action.CLICK)
      assertThat(click).isInstanceOf(TargetLookup.Resolved::class.java)
      val clickTarget = checkNotNull(click.target) { "Click target was not resolved" }
      tap(clickTarget)
      assertThat(if (index == 0) viewClicked else composeClicked).isTrue()
    }

    for (build in listOf(viewRow, composeRow)) {
      assertThat(TargetResolver.resolve(build(true), target, takes = AffordanceAspect.Action.CLICK))
        .isEqualTo(TargetLookup.Ambiguous(2))
    }
  }

  /** A button that draws [text] as given (the theme's button style draws it in capitals). */
  private fun button(context: Context, text: String): Button =
    Button(context).apply {
      this.text = text
      isAllCaps = false
    }

  private fun resolve(root: View, target: UiTarget): ResolvedTarget? =
    TargetResolver.resolve(root, target).target

  private fun requireResolve(root: View, target: UiTarget): ResolvedTarget =
    checkNotNull(resolve(root, target)) { "Failed to resolve $target" }

  /**
   * Shows the View content of [build] in an activity of its own, so that a View screen and a
   * Compose screen built in one test stay apart: each keeps its own window and decor view.
   */
  private fun viewScreen(build: (Context) -> View): View {
    val screen = newActivity()
    val root = FrameLayout(screen)
    root.addView(build(screen))
    screen.setContentView(root)
    val decor = screen.window.decorView
    check(ScreenSettle.settle(decor, ::idle))
    return decor
  }

  /** Shows [content] in an activity of its own; see [viewScreen]. */
  private fun composeScreen(content: @Composable () -> Unit): View {
    val screen = newActivity()
    val host = ComposeView(screen).apply { setContent { Box { content() } } }
    screen.setContentView(host)
    val decor = screen.window.decorView
    check(ScreenSettle.settle(decor, ::idle))
    return decor
  }

  private fun tap(target: ResolvedTarget) {
    val (x, y) = target.windowPoint()
    val time = SystemClock.uptimeMillis()
    for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
      val properties =
        MotionEvent.PointerProperties().apply {
          id = 0
          toolType = MotionEvent.TOOL_TYPE_FINGER
        }
      val coords =
        MotionEvent.PointerCoords().apply {
          this.x = x
          this.y = y
          pressure = 1f
          size = 1f
        }
      val event =
        MotionEvent.obtain(
          time,
          time,
          action,
          1,
          arrayOf(properties),
          arrayOf(coords),
          0,
          0,
          1f,
          1f,
          0,
          0,
          InputDevice.SOURCE_TOUCHSCREEN,
          0,
        )
      target.windowRoot.dispatchTouchEvent(event)
      event.recycle()
    }
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
    check(ScreenSettle.settle(target.windowRoot, ::idle))
  }

  private fun idle() {
    shadowOf(Looper.getMainLooper()).idle()
  }

  private fun px(dp: Int): Int = (dp * activity.resources.displayMetrics.density).toInt()
}
