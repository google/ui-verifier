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
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.os.Looper
import android.text.SpannableString
import android.text.Spanned
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.AutoCompleteTextView
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.material.textfield.TextInputEditText
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.Argb
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.DrawableAspect
import com.google.uiverification.aspect.HintAspect
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.UnverifiedAspect
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Checks when a hint is captured, and its content and style.
 *
 * A hint is drawn with the TextView's paint in the hint color; [hint_drawsWhatTheSameTextDraws]
 * checks this against the pixels drawn, so that the text style rules checked in `ViewTextStyleTest`
 * hold for hints too. `ViewHintInkTest` checks the hint's position.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ViewHintCaptureTest {

  private lateinit var activity: Activity
  private lateinit var scene: FrameLayout

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(Activity::class.java).setup().get()
  }

  // Whether a hint is drawn.

  @Test
  fun hintOfAnEmptyField_isCaptured() {
    val field =
      EditText(activity).apply {
        hint = "Search"
        setHintTextColor(BLUE)
      }

    val hint = capture(field).aspectsOf<HintAspect>().single()

    assertThat(hint.hint).isEqualTo("Search")
    assertThat(hint.style?.color).isEqualTo(Argb(BLUE))
  }

  @Test
  fun hintIsNotDrawnOnceTextIsEntered() {
    val field =
      EditText(activity).apply {
        hint = "Search"
        setText("cats")
      }

    val result = capture(field)

    assertThat(result.aspectsOf<HintAspect>()).isEmpty()
    assertThat(result.aspectsOf<TextAspect>().map { it.text }).containsExactly("cats")
  }

  @Test
  fun plainTextViewHint_isCaptured() {
    // The hint belongs to TextView, not only to EditText.
    val view = TextView(activity).apply { hint = "Nothing yet" }

    assertThat(hints(capture(view))).containsExactly("Nothing yet")
  }

  @Test
  fun autoCompleteTextViewHint_isCaptured() {
    val field = AutoCompleteTextView(activity).apply { hint = "City" }

    assertThat(hints(capture(field))).containsExactly("City")
  }

  @Test
  fun blankHint_isIgnored() {
    // The field's underline is a drawable, which only pairs images (ViewImageCapture).
    assertThat(
        capture(EditText(activity).apply { hint = "  " }).aspects.filter { it !is DrawableAspect }
      )
      .isEmpty()
  }

  @Test
  fun hint_isTrimmed() {
    val field = EditText(activity).apply { hint = " Name " }

    assertThat(hints(capture(field))).containsExactly("Name")
  }

  /**
   * A transparent hint draws no visible pixels, but the TextView draws it as it draws any hint, and
   * a Compose placeholder in the same color is drawn and captured alike. The capture reports it
   * with its color, so that the diff compares that color rather than the presence of pixels.
   */
  @Test
  fun transparentHint_isReportedWithItsColor() {
    val field =
      EditText(activity).apply {
        hint = "Search"
        setHintTextColor(Color.TRANSPARENT)
      }

    val hint = capture(field).aspectsOf<HintAspect>().single()

    assertThat(hint.style?.color).isEqualTo(Argb(Color.TRANSPARENT))
  }

  /**
   * Without the Material adapters, the general capture reads `getHint()`. Fields whose hint a
   * library draws itself are covered by the adapter's `ownsHint` (see `TextInputLayoutHintTest`).
   */
  @Test
  fun textInputEditTextAlone_drawsItsHint() {
    val field = TextInputEditText(material()).apply { hint = "Email" }

    assertThat(hints(capture(field))).containsExactly("Email")
  }

  // Unverified.

  @Test
  fun hintNotYetLaidOut_isUnverified() {
    val field = TextView(activity).apply { text = "Short" }
    show(field)

    // The TextView drops its layouts when its text changes and waits for the next layout pass.
    // Until then the screen shows the old text, and whether the hint is drawn next is not known.
    field.hint = "Nothing yet"
    field.text = ""
    assertThat(field.layout).isNull()

    val aspect = ViewHintCapture.capture(node(field))
    assertThat(aspect).isInstanceOf(UnverifiedAspect::class.java)
    assertThat((aspect as UnverifiedAspect).reason).isEqualTo("hint is not laid out")
  }

  @Test
  fun rotatedHint_isUnverified() {
    val field = EditText(activity).apply { hint = "Search" }
    show(field)
    field.rotation = 30f

    val aspect = ViewHintCapture.capture(node(field))
    assertThat(aspect).isInstanceOf(UnverifiedAspect::class.java)
    assertThat((aspect as UnverifiedAspect).reason)
      .isEqualTo("hint is rotated, skewed, or mirrored")
  }

  // Style and geometry, against the pixels.

  /**
   * A hint is drawn with the TextView's paint, in the hint color: a TextView whose hint is "Ham"
   * draws the same pixels as one whose text is "Ham" in that color, and both report the same style.
   */
  @Test
  fun hint_drawsWhatTheSameTextDraws() {
    val withHint =
      styled(TextView(activity)).apply {
        hint = CONTENT
        setHintTextColor(BLUE)
      }
    val withText =
      styled(TextView(activity)).apply {
        text = CONTENT
        setTextColor(BLUE)
      }

    show(withHint)
    val hint = capture(withHint).aspectsOf<HintAspect>().single()
    val hintPixels = scenePixels()
    show(withText)
    val text = capture(withText).aspectsOf<TextAspect>().single()
    val textPixels = scenePixels()

    assertThat(hintPixels).isEqualTo(textPixels)
    assertThat(hint.style).isNotNull()
    assertThat(hint.style).isEqualTo(text.style)
  }

  @Test
  fun fontSize_includesTheScaleOfAnAncestor() {
    val field = EditText(activity).apply { hint = CONTENT }
    val parent =
      FrameLayout(activity).apply {
        scaleX = 1.5f
        scaleY = 1.5f
        addView(field, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
      }
    show(parent, leftPx = 200, topPx = 200)

    val hint = capture(field).aspectsOf<HintAspect>().single()
    val style = checkNotNull(hint.style) { "Hint aspect has no style" }
    assertThat(style.fontSize).isWithin(0.01f).of(field.textSize * 1.5f)
  }

  @Test
  fun spannedHint_hasNoStyle() {
    val content =
      SpannableString("bold word").apply {
        setSpan(StyleSpan(Typeface.BOLD), 0, 4, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
      }
    val field = EditText(activity).apply { hint = content }

    val hint = capture(field).aspectsOf<HintAspect>().single()
    assertThat(hint.hint).isEqualTo("bold word")
    assertThat(hint.style).isNull()
  }

  @Test
  fun capture_keepsTheHintColors() {
    val colors =
      ColorStateList(
        arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()),
        intArrayOf(Color.RED, BLUE),
      )
    val field =
      EditText(activity).apply {
        hint = "Search"
        setHintTextColor(colors)
      }

    val hint = capture(field).aspectsOf<HintAspect>().single()

    assertThat(field.hintTextColors).isSameInstanceAs(colors)
    assertThat(hint.style?.color).isEqualTo(Argb(field.currentHintTextColor))
  }

  private fun styled(view: TextView): TextView = view.apply {
    setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
    setTypeface(null, Typeface.BOLD_ITALIC)
  }

  private fun material() = ContextThemeWrapper(activity, R.style.Theme_MaterialComponents_Light)

  private fun hints(result: CaptureResult): List<String> =
    result.aspectsOf<HintAspect>().map { it.hint }

  private fun capture(view: View): CaptureResult {
    if (view.parent == null) show(view)
    return ViewCapture.capture(scene)
  }

  private fun node(view: View): ViewNode =
    ViewTraversal.visibleNodes(scene).single { it.view === view }

  private fun scenePixels(): List<Int> {
    val bitmap = Bitmap.createBitmap(scene.width, scene.height, Bitmap.Config.ARGB_8888)
    scene.draw(Canvas(bitmap))
    val pixels = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    return pixels.toList()
  }

  /** Shows [view] alone on a white scene, at a margin of [leftPx] and [topPx]. */
  private fun show(view: View, leftPx: Int = 0, topPx: Int = 0) {
    (view.parent as? ViewGroup)?.removeView(view)
    scene =
      FrameLayout(activity).apply {
        setBackgroundColor(Color.WHITE)
        addView(
          view,
          FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            leftMargin = leftPx
            topMargin = topPx
          },
        )
      }
    activity.setContentView(scene)
    shadowOf(Looper.getMainLooper()).idle()
  }

  private companion object {
    const val CONTENT = "Hamburgefonstiv"
    val BLUE = Color.rgb(0x15, 0x65, 0xC0)
  }
}
