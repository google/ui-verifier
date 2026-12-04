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

package com.google.uiverification.capture.view.material

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.view.ContextThemeWrapper
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.HintAspect
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TextContentAspect
import com.google.uiverification.capture.view.ViewCapture
import com.google.uiverification.testing.TestMainLooper
import java.time.Duration
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Experiment: when does the field of a [TextInputLayout] draw a hint of its own?
 *
 * `TextInputEditText.getHint()` returns the layout's label while the layout provides it, so the
 * general hint capture cannot tell from it whether the field draws a hint;
 * [TextInputLayoutLabelCapture.ownsHint] decides instead. Each case draws the field's own hint in
 * pure red and the layout's label in pure green, so that red ink appears exactly when the field
 * draws its hint and green ink exactly when the layout draws its label. It checks that the capture
 * with the Material adapters reports a hint for the field exactly when there is red ink, and the
 * label exactly when there is green ink, so that no drawn hint is lost or reported twice.
 * `docs/material_capture.md` ("Hints of fields") lists the results.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TextInputLayoutHintTest {

  private lateinit var activity: Activity
  private lateinit var material: Context

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    material = ContextThemeWrapper(activity, R.style.Theme_MaterialComponents_Light)
  }

  @Test
  fun labelSetOnTheLayout_fieldDrawsNoHint() =
    assertFieldHint(TextInputEditText(material), expected = null) { layout, _ ->
      layout.hint = "Email"
    }

  @Test
  fun hintSetOnTheFieldBeforeItIsAdded_becomesTheLabel() =
    assertFieldHint(TextInputEditText(material).apply { hint = "Email" }, expected = null) { _, _ ->
    }

  @Test
  fun focusedField_drawsNoHint() =
    assertFieldHint(TextInputEditText(material), expected = null) { layout, field ->
      layout.hint = "Email"
      field.requestFocus()
    }

  @Test
  fun labelThatDoesNotExpand_fieldDrawsNoHint() =
    assertFieldHint(
      TextInputEditText(material),
      expected = null,
      // The placeholder is a TextView of the layout, which the general text capture reports.
      otherTexts = listOf("name@example.com"),
    ) { layout, _ ->
      layout.hint = "Email"
      layout.isExpandedHintEnabled = false
      layout.placeholderText = "name@example.com"
    }

  @Test
  fun labelDisabledBeforeTheFieldIsAdded_fieldDrawsItsHint() =
    assertFieldHint(
      TextInputEditText(material).apply { hint = "Email" },
      expected = "Email",
      hintEnabled = false,
    ) { _, _ ->
    }

  @Test
  fun labelDisabledAfterwards_givesTheHintBackToTheField() =
    assertFieldHint(TextInputEditText(material).apply { hint = "Email" }, expected = "Email") {
      layout,
      _ ->
      layout.isHintEnabled = false
    }

  @Test
  fun plainEditTextWithAHintSetAfterItIsAdded_drawsItsHint() =
    assertFieldHint(EditText(material), expected = "Search") { layout, field ->
      layout.hint = "Email"
      field.hint = "Search"
    }

  /**
   * A known gap. A hint set on a `TextInputEditText` after the layout took over its hint is drawn
   * by the field, under the label, but `getHint()` still returns the label, and no other public
   * value tells the two apart. The capture misses this hint (docs/material_capture.md).
   */
  @Test
  fun textInputEditTextWithAHintSetAfterItIsAdded_drawsAHintThatIsNotCaptured() {
    val field = TextInputEditText(material)
    val layout =
      show(field, hintEnabled = true) { layout, _ ->
        layout.hint = "Email"
        field.hint = "Search"
      }

    assertWithMessage("red ink").that(hasInk(layout, ::isRed)).isTrue()
    assertWithMessage("captured hints").that(fieldHints()).isEmpty()
    assertWithMessage("captured texts").that(texts(layout)).containsExactly("Email")
  }

  /**
   * Shows [field] in a [TextInputLayout], runs [setup], and checks that the field draws red ink
   * exactly when [expected] is not `null`, and that the capture reports [expected] as its hint.
   */
  private fun assertFieldHint(
    field: EditText,
    expected: String?,
    hintEnabled: Boolean = true,
    otherTexts: List<String> = emptyList(),
    setup: (TextInputLayout, EditText) -> Unit,
  ) {
    val layout = show(field, hintEnabled, setup)
    val message = "field hint=${field.hint}, layout hint=${layout.hint}"
    assertWithMessage("$message: red ink").that(hasInk(layout, ::isRed)).isEqualTo(expected != null)
    val hints = fieldHints()
    if (expected == null) {
      assertWithMessage(message).that(hints).isEmpty()
    } else {
      assertWithMessage(message).that(hints).containsExactly(expected)
    }
    val labelDrawn = hasInk(layout, ::isGreen)
    assertWithMessage("$message: green ink").that(labelDrawn).isEqualTo(layout.isHintEnabled)
    val label = layout.hint?.toString()
    val drawnTexts = if (labelDrawn && label != null) otherTexts + label else otherTexts
    assertWithMessage(message).that(texts(layout)).containsExactlyElementsIn(drawnTexts)
  }

  private fun show(
    field: EditText,
    hintEnabled: Boolean,
    setup: (TextInputLayout, EditText) -> Unit,
  ): TextInputLayout {
    field.setHintTextColor(Color.RED)
    val layout =
      TextInputLayout(material).apply {
        isHintEnabled = hintEnabled
        defaultHintTextColor = ColorStateList.valueOf(Color.GREEN)
        hintTextColor = ColorStateList.valueOf(Color.GREEN)
        addView(field, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
      }
    val root =
      FrameLayout(activity).apply {
        setBackgroundColor(Color.WHITE)
        addView(layout, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
      }
    activity.setContentView(root)
    TestMainLooper.idle()
    setup(layout, field)
    TestMainLooper.idle()
    // Let any label animation finish.
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
    return layout
  }

  private fun aspects() =
    ViewCapture.capture(activity.window.decorView, MaterialAdapters.ALL).aspects

  private fun fieldHints(): List<String> = aspects().filterIsInstance<HintAspect>().map { it.hint }

  /** The texts captured under [layout]: the label, expanded or collapsed, and any other text. */
  private fun texts(layout: TextInputLayout): List<String> =
    ViewCapture.capture(layout, MaterialAdapters.ALL).aspects.mapNotNull {
      when (it) {
        is TextAspect -> it.text
        is TextContentAspect -> it.text
        else -> null
      }
    }

  private fun isRed(p: Int) = Color.red(p) - maxOf(Color.green(p), Color.blue(p)) >= INK_THRESHOLD

  private fun isGreen(p: Int) = Color.green(p) - maxOf(Color.red(p), Color.blue(p)) >= INK_THRESHOLD

  /** Whether the window draws any pixel of a color; only the hint is red and the label green. */
  private fun hasInk(layout: TextInputLayout, isInk: (Int) -> Boolean): Boolean {
    val window = layout.rootView
    val bitmap = Bitmap.createBitmap(window.width, window.height, Bitmap.Config.ARGB_8888)
    val pixels = IntArray(bitmap.width * bitmap.height)
    try {
      window.draw(Canvas(bitmap))
      bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    } finally {
      bitmap.recycle()
    }
    for (p in pixels) {
      if (isInk(p)) return true
    }
    return false
  }

  private companion object {
    const val INK_THRESHOLD = 60
  }
}
