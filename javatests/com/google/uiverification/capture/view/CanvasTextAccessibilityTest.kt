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

import android.app.Activity
import android.content.Context
import android.os.Looper
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.material.appbar.CollapsingToolbarLayout
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.badge.BadgeDrawable
import com.google.android.material.badge.BadgeUtils
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.slider.LabelFormatter
import com.google.android.material.slider.Slider
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.TextAspect
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Records what Material widgets that draw text on the canvas expose through `AccessibilityNodeInfo`
 * when the app writes no accessibility code.
 *
 * Hypothesis: such a widget puts the text it draws into its accessibility node by itself, so the
 * node could replace the missing text aspect. It holds only if the node carries (1) without app
 * code, (2) exactly the drawn text, and (3) follows state changes. See `docs/limitation.md`,
 * "Experiment: accessibility as a source of canvas-drawn text".
 *
 * Every test also checks that [ViewCapture] captures no text aspect for the canvas-drawn text. The
 * drawn text is the value the widget's public API documents as drawn (the hint, the title, the
 * badge number, the label formatter's output); pixels are not read.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
class CanvasTextAccessibilityTest {

  private lateinit var activity: Activity
  private lateinit var material: Context

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    material = ContextThemeWrapper(activity, R.style.Theme_MaterialComponents_Light)
  }

  // TextInputLayout: the label is drawn by the layout (CollapsingTextHelper).

  @Test
  fun textInputLayoutEmptyFieldExposesTheLabelExactly() {
    val (root, field) = textField()

    val node = field.createAccessibilityNodeInfo()
    assertThat(node.text.toString()).isEqualTo(LABEL)
    assertThat(node.hintText.toString()).isEqualTo(LABEL)
    assertThat(texts(root)).isEmpty()
  }

  @Test
  fun textInputLayoutJoinsHelperTextToTheLabel() {
    val (root, field) = textField { layout, _ -> layout.helperText = "Required" }

    val node = field.createAccessibilityNodeInfo()
    // Material Components at head (the Bazel build) and 1.14.0 join the helper text to the label;
    // 1.13.0 (the Gradle build) does not. Either way the label is in the node's text, not drawn by
    // a View.
    assertThat(node.text.toString()).isAnyOf("$LABEL, Required", LABEL)
    assertThat(node.hintText.toString()).isEqualTo(node.text.toString())
    // The helper text is a TextView and is captured; the label is not.
    assertThat(texts(root)).containsExactly("Required")
  }

  @Test
  fun textInputLayoutJoinsThePlaceholderToTheLabelInText() {
    val (root, field) = textField { layout, _ -> layout.placeholderText = "you@example.com" }
    field.requestFocus()
    idle()

    val node = field.createAccessibilityNodeInfo()
    assertThat(node.text.toString()).isEqualTo("$LABEL, you@example.com")
    assertThat(node.hintText.toString()).isEqualTo(LABEL)
    assertThat(texts(root)).containsExactly("you@example.com")
  }

  @Test
  fun textInputLayoutWithInputJoinsTheLabelAfterTheInput() {
    val (root, field) = textField { _, editText -> editText.setText("me@example.com") }

    val node = field.createAccessibilityNodeInfo()
    // Text and hint text. Material Components at head, which the Bazel build builds from source,
    // joins the label to the input and sets no hint text; releases 1.13.0 (the Gradle build) and
    // 1.14.0 keep the label as the hint text.
    assertThat(listOf(node.text?.toString(), node.hintText?.toString()))
      .isAnyOf(listOf("me@example.com, $LABEL", null), listOf("me@example.com", LABEL))
    assertThat(texts(root)).containsExactly("me@example.com")
  }

  // CollapsingToolbarLayout: the title is drawn by the layout (CollapsingTextHelper).

  @Test
  fun collapsingToolbarTitleIsTheLayoutContentDescriptionAndFollowsChanges() {
    val toolbar = MaterialToolbar(material)
    val collapsing = CollapsingToolbarLayout(material).apply { title = "Settings" }
    collapsing.addView(toolbar, LinearLayout.LayoutParams(MATCH_PARENT, 150))
    val root = column(collapsing)
    show(root)

    assertThat(collapsing.createAccessibilityNodeInfo().contentDescription.toString())
      .isEqualTo("Settings")
    assertThat(toolbar.createAccessibilityNodeInfo().text).isNull()
    assertThat(texts(root)).isEmpty()

    collapsing.title = "Profile"
    idle()
    assertThat(collapsing.createAccessibilityNodeInfo().contentDescription.toString())
      .isEqualTo("Profile")
  }

  // BadgeDrawable: the number is drawn by the drawable in the anchor's overlay.

  @Test
  fun badgeOnAPlainAnchorExposesNothing() {
    val anchor = ImageView(material)
    val root = column(anchor)
    show(root)
    val badge = BadgeDrawable.create(material).apply { number = 3 }
    BadgeUtils.attachBadgeDrawable(badge, anchor)
    idle()

    assertThat(anchor.createAccessibilityNodeInfo().contentDescription).isNull()
    assertThat(anchor.createAccessibilityNodeInfo().text).isNull()
    assertThat(texts(root)).isEmpty()
  }

  @Test
  fun badgeOnANavigationItemExposesASentenceNotTheDrawnNumber() {
    assertThat(navigationItemDescription(3)).isEqualTo("Home, 3 new notifications")
    // The badge draws "999+".
    assertThat(navigationItemDescription(1000)).isEqualTo("Home, More than 999 new notifications")
  }

  // Slider: the value label is a TooltipDrawable in the content view's overlay.

  @Test
  fun sliderExposesTheFormattedValueInsideASentence() {
    val slider =
      Slider(material).apply {
        valueFrom = 0f
        valueTo = 10f
        value = 5f
        labelBehavior = LabelFormatter.LABEL_VISIBLE
        setLabelFormatter { "$${it.toInt()}" }
      }
    val root = column(slider)
    show(root)

    // The thumb is a virtual view; ExploreByTouchHelper numbers thumbs from 0.
    assertThat(thumbDescription(slider)).isEqualTo("Value, $5")
    assertThat(slider.createAccessibilityNodeInfo().contentDescription).isNull()
    assertThat(texts(root)).isEmpty()

    slider.value = 7f
    idle()
    assertThat(thumbDescription(slider)).isEqualTo("Value, $7")
  }

  @Test
  fun sliderExposesTheValueAlsoWhenNoLabelIsDrawn() {
    val slider =
      Slider(material).apply {
        valueFrom = 0f
        valueTo = 10f
        value = 5f
        labelBehavior = LabelFormatter.LABEL_GONE
      }
    show(column(slider))

    assertThat(thumbDescription(slider)).isEqualTo("Value, 5")
  }

  private fun textField(
    configure: (TextInputLayout, TextInputEditText) -> Unit = { _, _ -> }
  ): Pair<View, TextInputEditText> {
    val field = TextInputEditText(material)
    val layout = TextInputLayout(material).apply { hint = LABEL }
    layout.addView(field, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    configure(layout, field)
    val root = column(layout)
    show(root)
    return root to field
  }

  private fun navigationItemDescription(number: Int): String {
    val navigation =
      BottomNavigationView(material).apply {
        menu.add(0, 1, 0, "Home")
        menu.add(0, 2, 1, "Search")
      }
    val root = column(navigation)
    show(root)
    navigation.getOrCreateBadge(1).number = number
    idle()
    // The badge number is not captured; the item labels are TextViews.
    assertThat(texts(root)).containsExactly("Home", "Search").inOrder()
    return navigation
      .findViewById<View>(1)
      .createAccessibilityNodeInfo()
      .contentDescription
      .toString()
  }

  private fun thumbDescription(slider: Slider): String {
    val provider =
      checkNotNull(slider.accessibilityNodeProvider) { "Slider has no accessibilityNodeProvider" }
    val nodeInfo =
      checkNotNull(provider.createAccessibilityNodeInfo(0)) {
        "Slider accessibility node 0 is missing"
      }
    return nodeInfo.contentDescription.toString()
  }

  private fun texts(root: View): List<String> =
    ViewCapture.capture(root).aspectsOf<TextAspect>().map { it.text }

  private fun column(vararg views: View): LinearLayout =
    LinearLayout(activity).apply {
      orientation = LinearLayout.VERTICAL
      for (view in views) addView(view, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

  private fun show(root: View) {
    activity.setContentView(root)
    idle()
  }

  private fun idle() {
    shadowOf(Looper.getMainLooper()).idle()
  }

  private companion object {
    const val LABEL = "Email"
  }
}
