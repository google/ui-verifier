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

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.insert
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.Argb
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.UnverifiedAspect
import com.google.uiverification.capture.view.ViewNode
import com.google.uiverification.capture.view.ViewTraversal
import com.google.uiverification.testing.WindowPixels
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Checks the text that Compose text fields draw against the pixels it is drawn with.
 *
 * A text field draws its text in a node below the one that holds its semantics, inside its
 * decoration and scrolled by the field, and the capture locates that node (see
 * `ComposeTextCapture.textFieldDrawingNode`). Each case draws the field's text in red, everything
 * else in other colors, and compares the captured aspect with the red pixels (the ink).
 *
 * The comparison is against a reference: the same captured text drawn by a plain `BasicText` with
 * the same style, whose capture is checked by `ComposeTextInkTest`. The ink must lie around the
 * field's aspect exactly as it lies around the reference's aspect (same side bearings, same
 * baseline-to-ink offsets) within half a pixel, so a field located even one pixel off fails.
 *
 * The cursor is drawn by the same node as the text, so the fields are unfocused or use a
 * transparent cursor.
 *
 * The value-based overloads of `BasicTextField`, `TextField`, and `OutlinedTextField` (a `String`
 * or `TextFieldValue` and an `onValueChange`), and `PasswordVisualTransformation` with them, are
 * deprecated in favor of `TextFieldState`. Apps still draw their fields with them, so the cases
 * cover both kinds, and each value-based call suppresses its own deprecation.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComposeTextFieldInkTest {

  @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

  // BasicTextField, both implementations.

  @Test
  fun stateBased() {
    show {
      BasicTextField(
        TextFieldState(SHORT),
        PLACED.width(200.dp),
        textStyle = RED,
        cursorBrush = NO_CURSOR,
      )
    }
    assertThat(locatedAspect().text).isEqualTo(SHORT)
  }

  @Test
  fun valueBased() {
    show {
      @Suppress("DEPRECATION")
      BasicTextField(SHORT, {}, PLACED.width(200.dp), textStyle = RED, cursorBrush = NO_CURSOR)
    }
    assertThat(locatedAspect().text).isEqualTo(SHORT)
  }

  @Test
  fun decoratorPaddingMovesTheText() {
    show {
      BasicTextField(
        TextFieldState(SHORT),
        PLACED.width(200.dp),
        textStyle = RED,
        cursorBrush = NO_CURSOR,
        decorator =
          TextFieldDecorator { inner ->
            Box(Modifier.padding(start = 17.dp, top = 11.dp)) { inner() }
          },
      )
    }
    assertLocated()
  }

  /** A decoration box padded by 16 and 12 dp in a 200x48 dp field. */
  @Test
  fun decorationBoxPaddingMovesTheText() {
    show {
      @Suppress("DEPRECATION")
      BasicTextField(
        "Alice Smith",
        {},
        Modifier.size(200.dp, 48.dp),
        textStyle = RED,
        cursorBrush = NO_CURSOR,
        decorationBox = { inner -> Box(Modifier.padding(start = 16.dp, top = 12.dp)) { inner() } },
      )
    }
    assertThat(locatedAspect().text).isEqualTo("Alice Smith")
  }

  @Test
  fun fieldInAFixedBox() {
    show {
      Box(Modifier.size(200.dp, 50.dp)) {
        @Suppress("DEPRECATION")
        BasicTextField("Search articles", {}, textStyle = RED, cursorBrush = NO_CURSOR)
      }
    }
    assertThat(locatedAspect().text).isEqualTo("Search articles")
  }

  @Test
  fun centeredText() {
    val style = RED.copy(fontSize = 14.sp, textAlign = TextAlign.Center)
    show {
      @Suppress("DEPRECATION")
      BasicTextField(
        "Centered",
        {},
        Modifier.size(300.dp, 50.dp),
        textStyle = style,
        cursorBrush = NO_CURSOR,
      )
    }
    val aspect = locatedAspect(style, referenceWidth = 300.dp)
    // The line is centered in the field, not drawn at its start: beyond 100 dp, which is 200 px.
    assertThat(aspect.bounds.left).isGreaterThan(200f)
  }

  @Test
  fun multipleLines() {
    show {
      BasicTextField(
        TextFieldState(LONG),
        PLACED.width(100.dp),
        textStyle = RED,
        cursorBrush = NO_CURSOR,
      )
    }
    val aspect = locatedAspect(referenceWidth = 100.dp)
    assertThat(aspect.text).isEqualTo(LONG)
    assertThat(aspect.lineCount).isEqualTo(3)
  }

  @Test
  fun focusedWithATransparentCursor() {
    val focus = FocusRequester()
    show {
      BasicTextField(
        TextFieldState(SHORT),
        PLACED.width(200.dp).focusRequester(focus),
        textStyle = RED,
        cursorBrush = NO_CURSOR,
      )
    }
    onUi { focus.requestFocus() }
    assertLocated()
  }

  // Scrolling. The field clips its text to its text area; a text with a line cut by that clip
  // shows every character of its drawn lines and declares its geometry unobservable, as for a
  // TextView, and whole lines inside it are located wherever the scroll puts them.

  @Test
  fun longSingleLineCutAtTheEnd_isClippedWithAllItsCharacters() {
    show {
      BasicTextField(
        TextFieldState(LONG),
        PLACED.width(120.dp),
        textStyle = RED,
        cursorBrush = NO_CURSOR,
        lineLimits = TextFieldLineLimits.SingleLine,
      )
    }
    assertClipped(LONG)
  }

  @Test
  fun longSingleLineScrolledToItsEnd_isClippedWithAllItsCharacters() {
    val scroll = ScrollState(0)
    show {
      BasicTextField(
        TextFieldState(LONG),
        PLACED.width(120.dp),
        textStyle = RED,
        cursorBrush = NO_CURSOR,
        lineLimits = TextFieldLineLimits.SingleLine,
        scrollState = scroll,
      )
    }
    scrollBy(scroll, 10_000f)
    assertThat(scroll.value).isEqualTo(scroll.maxValue)
    assertClipped(LONG)
  }

  /** The value-based field scrolls to its selection even while it is not focused. */
  @Test
  fun valueBasedSingleLineScrolledToItsSelection_isClipped() {
    show {
      @Suppress("DEPRECATION")
      BasicTextField(
        TextFieldValue(LONG, selection = TextRange(LONG.length)),
        {},
        PLACED.width(120.dp),
        textStyle = RED,
        cursorBrush = NO_CURSOR,
        singleLine = true,
      )
    }
    assertClipped(LONG)
  }

  @Test
  fun singleLineThatFitsIsLocated() {
    show {
      BasicTextField(
        TextFieldState(SHORT),
        PLACED.width(200.dp),
        textStyle = RED,
        cursorBrush = NO_CURSOR,
        lineLimits = TextFieldLineLimits.SingleLine,
      )
    }
    assertLocated()
  }

  @Test
  fun verticalScroll() {
    val scroll = ScrollState(0)
    show {
      BasicTextField(
        TextFieldState(LONG),
        PLACED.width(100.dp),
        textStyle = RED,
        cursorBrush = NO_CURSOR,
        lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 2),
        scrollState = scroll,
      )
    }
    val top = locatedAspect(referenceWidth = 100.dp)
    assertThat(top.text).isEqualTo(LONG_FIRST_TWO_LINES)
    assertThat(top.lineCount).isEqualTo(2)

    // Nine pixels cut the first line at the top and show part of the third at the bottom.
    scrollBy(scroll, 9f)
    assertClipped()

    scrollBy(scroll, 10_000f)
    val end = locatedAspect(referenceWidth = 100.dp)
    assertThat(end.text).isEqualTo(LONG_LAST_TWO_LINES)
    assertThat(end.lineCount).isEqualTo(2)
    // The second line is drawn where the first was: one line height higher than unscrolled.
    assertThat(end.firstBaseline).isEqualTo(top.firstBaseline)
  }

  /** The layout holds all three lines; the field shows the first two. */
  @Test
  fun valueBasedMaxLines() {
    show {
      @Suppress("DEPRECATION")
      BasicTextField(
        LONG,
        {},
        PLACED.width(100.dp),
        textStyle = RED,
        cursorBrush = NO_CURSOR,
        maxLines = 2,
      )
    }
    val aspect = locatedAspect(referenceWidth = 100.dp)
    assertThat(aspect.text).isEqualTo(LONG_FIRST_TWO_LINES)
    assertThat(aspect.lineCount).isEqualTo(2)
  }

  // Displayed text: masks and transformations are captured as drawn, as on the View side.

  @Test
  fun secureFieldIsCapturedMasked() {
    show {
      BasicSecureTextField(
        TextFieldState("secret"),
        PLACED.width(200.dp),
        textStyle = RED,
        cursorBrush = NO_CURSOR,
        textObfuscationMode = TextObfuscationMode.Hidden,
      )
    }
    assertThat(locatedAspect().text).isEqualTo(MASKED)
  }

  @Test
  fun passwordTransformationIsCapturedMasked() {
    show {
      @Suppress("DEPRECATION")
      BasicTextField(
        "secret",
        {},
        PLACED.width(200.dp),
        textStyle = RED,
        cursorBrush = NO_CURSOR,
        visualTransformation = PasswordVisualTransformation(),
      )
    }
    assertThat(locatedAspect().text).isEqualTo(MASKED)
  }

  @Test
  fun outputTransformationIsCapturedAsDisplayed() {
    show {
      BasicTextField(
        TextFieldState("5551234"),
        PLACED.width(200.dp),
        textStyle = RED,
        cursorBrush = NO_CURSOR,
        outputTransformation = OutputTransformation { insert(3, "-") },
      )
    }
    assertThat(locatedAspect().text).isEqualTo("555-1234")
  }

  // Material 3.

  @Test
  fun materialTextFieldWithALabel() {
    show {
      @Suppress("DEPRECATION") TextField(SHORT, {}, textStyle = RED, label = { Text("Label") })
    }
    assertLocated()
    assertThat(texts()).containsExactly("Label", SHORT)
  }

  @Test
  fun materialTextFieldWithIcons() {
    show {
      @Suppress("DEPRECATION")
      TextField(
        SHORT,
        {},
        textStyle = RED,
        label = { Text("Label") },
        leadingIcon = { Box(Modifier.size(24.dp).background(Color.Blue)) },
        trailingIcon = { Box(Modifier.size(24.dp).background(Color.Blue)) },
      )
    }
    assertLocated()
  }

  /**
   * Material 3 puts the field's text on the node around the drawn text when the field has a prefix
   * or a suffix; that repetition is not reported.
   */
  @Test
  fun materialTextFieldWithAPrefixAndASuffix() {
    show {
      @Suppress("DEPRECATION")
      TextField(
        SHORT,
        {},
        textStyle = RED,
        label = { Text("Label") },
        prefix = { Text("$") },
        suffix = { Text("kg") },
      )
    }
    assertLocated()
    assertThat(texts()).containsExactly("$", "kg", "Label", SHORT)
  }

  @Test
  fun materialStateBasedTextField() {
    show { TextField(TextFieldState(SHORT), textStyle = RED, label = { Text("Label") }) }
    assertLocated()
  }

  @Test
  fun materialTextFieldWithMinLines() {
    show { @Suppress("DEPRECATION") TextField(SHORT, {}, textStyle = RED, minLines = 3) }
    assertLocated()
  }

  @Test
  fun materialPasswordIsCapturedMasked() {
    show {
      @Suppress("DEPRECATION")
      TextField(
        "secret",
        {},
        textStyle = RED,
        label = { Text("Label") },
        visualTransformation = PasswordVisualTransformation(),
      )
    }
    assertThat(locatedAspect().text).isEqualTo(MASKED)
  }

  @Test
  fun outlinedTextField() {
    show { @Suppress("DEPRECATION") OutlinedTextField(SHORT, {}, textStyle = RED) }
    assertLocated()
  }

  @Test
  fun outlinedTextFieldWithALeadingIcon() {
    show {
      @Suppress("DEPRECATION")
      OutlinedTextField(
        SHORT,
        {},
        textStyle = RED,
        leadingIcon = { Box(Modifier.size(24.dp).background(Color.Blue)) },
      )
    }
    val aspect = locatedAspect()
    // The text starts after the icon: beyond 40 dp, which is 80 px.
    assertThat(aspect.bounds.left).isGreaterThan(80f)
  }

  /** The label, collapsed on the outline, and the input are both captured where they are drawn. */
  @Test
  fun outlinedTextFieldLabelAndInput() {
    show {
      @Suppress("DEPRECATION")
      OutlinedTextField(
        "user@domain.com",
        {},
        textStyle = TextStyle(color = Color.Blue, fontSize = 16.sp),
        label = { Text("Email Address", color = Color.Red) },
      )
    }
    val label = textAspect("Email Address")
    assertMatchesInk(label, requireRedInk())
    val input = textAspect("user@domain.com")
    assertThat(input.firstBaseline).isGreaterThan(label.lastBaseline)
    assertThat(aspects().filterIsInstance<UnverifiedAspect>()).isEmpty()
  }

  // Empty fields draw no text; their labels and placeholders are ordinary text.

  @Test
  fun emptyFieldsHaveNoAspect() {
    show {
      Column {
        BasicTextField(TextFieldState(""), Modifier.width(200.dp))
        @Suppress("DEPRECATION") BasicTextField("", {}, Modifier.width(200.dp))
        @Suppress("DEPRECATION") TextField("", {})
        @Suppress("DEPRECATION") OutlinedTextField("", {})
      }
    }
    assertThat(aspects()).isEmpty()
  }

  @Test
  fun emptyOutlinedTextFieldReportsOnlyItsLabel() {
    show {
      @Suppress("DEPRECATION")
      OutlinedTextField("", {}, label = { Text("Language", color = Color.Red) })
    }
    val label = aspects().single() as TextAspect
    assertThat(label.text).isEqualTo("Language")
    assertMatchesInk(label, requireRedInk())
  }

  @Test
  fun placeholderOfAnEmptyFieldIsText() {
    show {
      @Suppress("DEPRECATION")
      TextField("", {}, placeholder = { Text("Search catalog", color = Color.Red) })
    }
    val placeholder = aspects().single() as TextAspect
    assertThat(placeholder.text).isEqualTo("Search catalog")
    assertMatchesInk(placeholder, requireRedInk())
  }

  @Test
  fun supportingText() {
    show {
      @Suppress("DEPRECATION")
      TextField(
        SHORT,
        {},
        label = { Text("PIN") },
        supportingText = { Text("PIN must be 4 digits", color = Color.Red) },
      )
    }
    val supporting = textAspect("PIN must be 4 digits")
    assertMatchesInk(supporting, requireRedInk())
    assertThat(supporting.firstBaseline).isGreaterThan(textAspect(SHORT).lastBaseline)
  }

  /** An error colors the supporting text with the theme's error color, which is captured. */
  @Test
  fun errorSupportingTextHasTheErrorColor() {
    var errorColor = Color.Unspecified
    show {
      errorColor = MaterialTheme.colorScheme.error
      @Suppress("DEPRECATION")
      TextField(
        "invalid-email",
        {},
        isError = true,
        supportingText = { Text("Invalid email address format") },
      )
    }
    val error = textAspect("Invalid email address format")
    val errorStyle = checkNotNull(error.style) { "Error supporting text has no style" }
    val inputStyle = checkNotNull(textAspect("invalid-email").style) { "Input text has no style" }
    assertThat(errorStyle.color).isEqualTo(Argb(errorColor.toArgb()))
    assertThat(inputStyle.color).isNotEqualTo(errorStyle.color)
  }

  /**
   * Text semantics without a layout that do not wrap the field's drawn text stay unverified, inside
   * the decoration or around the whole field.
   */
  @Test
  fun otherTextSemanticsWithoutALayoutStayUnverified() {
    show {
      Box(Modifier.semantics { text = AnnotatedString("around") }) {
        BasicTextField(
          TextFieldState(SHORT),
          PLACED.width(200.dp),
          textStyle = RED,
          cursorBrush = NO_CURSOR,
          decorator =
            TextFieldDecorator { inner ->
              Box {
                Box(Modifier.size(10.dp).semantics { text = AnnotatedString("badge") })
                inner()
              }
            },
        )
      }
    }
    assertLocated()
    val reasons = aspects().filterIsInstance<UnverifiedAspect>().map { it.reason }
    assertThat(reasons)
      .containsExactly(ComposeTextCapture.NO_LAYOUT_RESULT, ComposeTextCapture.NO_LAYOUT_RESULT)
  }

  // Text that is not drawn, or not drawn as laid out.

  @Test
  fun textHiddenByTheDecorationIsNotReported() {
    show {
      BasicTextField(
        TextFieldState(SHORT),
        PLACED.width(200.dp),
        textStyle = RED,
        cursorBrush = NO_CURSOR,
        decorator = TextFieldDecorator { inner -> Box(Modifier.alpha(0f)) { inner() } },
      )
    }
    assertThat(redInk()).isNull()
    assertThat(aspects()).isEmpty()
  }

  @Test
  fun nonUniformlyScaledFieldIsUnverified() {
    show {
      BasicTextField(
        TextFieldState(SHORT),
        PLACED.width(200.dp).scale(scaleX = 1.5f, scaleY = 1f),
        textStyle = RED,
        cursorBrush = NO_CURSOR,
      )
    }
    assertUnverified(ComposeTextCapture.SCALED_OR_ROTATED)
  }

  @Test
  fun uniformlyScaledFieldReportsScaledGeometryAndFontSize() {
    show {
      androidx.compose.foundation.layout.Column {
        BasicTextField(
          TextFieldState(SHORT),
          PLACED.width(200.dp),
          textStyle = RED,
          cursorBrush = NO_CURSOR,
        )
        BasicTextField(
          TextFieldState(SHORT),
          PLACED.width(200.dp).scale(1.5f),
          textStyle = RED,
          cursorBrush = NO_CURSOR,
        )
      }
    }
    val texts = aspects().filterIsInstance<TextAspect>()
    assertThat(texts).hasSize(2)
    val unscaled = texts[0]
    val scaled = texts[1]
    assertThat(scaled.text).isEqualTo(SHORT)
    assertThat(scaled.style?.fontSize).isWithin(0.5f).of(unscaled.style!!.fontSize * 1.5f)
    assertThat(scaled.bounds.width).isWithin(1f).of(unscaled.bounds.width * 1.5f)
  }

  // Harness.

  /** A plain `BasicText` that draws [text] with [style], to compare the field's ink with. */
  private data class Reference(val text: String, val style: TextStyle, val width: Dp?)

  private var reference by mutableStateOf<Reference?>(null)

  /** Shows [content], or the current [reference] instead of it while one is set. */
  private fun show(content: @Composable () -> Unit) {
    composeRule.setContent {
      MaterialTheme {
        Box(Modifier.fillMaxSize()) {
          val shown = reference
          if (shown == null) {
            content()
          } else {
            val width = shown.width
            BasicText(
              shown.text,
              if (width == null) PLACED else PLACED.width(width),
              style = shown.style,
            )
          }
        }
      }
    }
    composeRule.waitForIdle()
  }

  /**
   * Checks that the text field's aspect lies in its ink exactly as a `BasicText` drawing the same
   * text with [style] lies in its own ink, and returns the field's aspect. [referenceWidth] makes
   * the reference wrap like a multi-line field.
   */
  private fun locatedAspect(style: TextStyle = RED, referenceWidth: Dp? = null): TextAspect {
    composeRule.waitForIdle()
    val field = fieldAspect()
    assertWithMessage("$field").that(field).isInstanceOf(TextAspect::class.java)
    field as TextAspect
    val fieldInk = checkNotNull(redInk()) { "no red ink drawn" }

    reference = Reference(field.text, style, referenceWidth)
    composeRule.waitForIdle()
    val shown = aspects().single() as TextAspect
    val shownInk = checkNotNull(redInk()) { "no red ink drawn by the reference" }
    reference = null
    composeRule.waitForIdle()

    val message = "field=$field\nfieldInk=$fieldInk\nreference=$shown\nreferenceInk=$shownInk"
    assertWithMessage(message).that(field.lineCount).isEqualTo(shown.lineCount)
    assertWithMessage(message).that(field.style).isEqualTo(shown.style)
    assertOffset(
      message,
      "left",
      fieldInk.left - field.bounds.left,
      shownInk.left - shown.bounds.left,
    )
    assertOffset(
      message,
      "right",
      fieldInk.right - field.bounds.right,
      shownInk.right - shown.bounds.right,
    )
    assertOffset(
      message,
      "top vs first baseline",
      fieldInk.top - field.firstBaseline,
      shownInk.top - shown.firstBaseline,
    )
    assertOffset(
      message,
      "bottom vs last baseline",
      fieldInk.bottom - field.lastBaseline,
      shownInk.bottom - shown.lastBaseline,
    )
    return field
  }

  /** [locatedAspect] for cases that check nothing else. */
  private fun assertLocated(style: TextStyle = RED, referenceWidth: Dp? = null) {
    val unused = locatedAspect(style, referenceWidth)
  }

  private fun assertOffset(message: String, what: String, field: Float, reference: Float) {
    assertWithMessage("$message\n$what").that(field).isWithin(HALF_PX).of(reference)
  }

  /**
   * Checks a label, placeholder, or supporting text (ordinary `Text`, whose capture
   * `ComposeTextInkTest` checks) against its ink, with the tolerances of that test.
   */
  private fun assertMatchesInk(aspect: TextAspect, ink: InkBox) {
    val message = "aspect=$aspect\nink=$ink"
    assertWithMessage(message).that(ink.left).isWithin(SIDE_BEARING_PX).of(aspect.bounds.left)
    assertWithMessage(message).that(ink.right).isWithin(SIDE_BEARING_PX).of(aspect.bounds.right)
    assertWithMessage(message).that(ink.top).isAtLeast(aspect.bounds.top - SIDE_BEARING_PX)
    // Descenders reach below the baseline by less than a third of the font size.
    assertWithMessage(message).that(ink.bottom).isAtLeast(aspect.lastBaseline - BASELINE_PX)
    val style = checkNotNull(aspect.style) { "Text aspect has no style" }
    assertWithMessage(message).that(ink.bottom).isAtMost(aspect.lastBaseline + style.fontSize / 3)
  }

  /** Asserts that the field's text is cut by its clip and shows [text], if not `null`. */
  private fun assertClipped(text: String? = null) {
    composeRule.waitForIdle()
    val aspect = fieldAspect()
    assertWithMessage("$aspect").that(aspect).isInstanceOf(TextAspect::class.java)
    aspect as TextAspect
    assertThat(aspect.clipped).isTrue()
    assertThat(aspect.unobservable).containsAtLeastElementsIn(TextAspect.CLIPPED_GEOMETRY)
    if (text != null) assertThat(aspect.text).isEqualTo(text)
  }

  private fun assertUnverified(reason: String) {
    composeRule.waitForIdle()
    val aspect = fieldAspect()
    assertWithMessage("$aspect").that(aspect).isInstanceOf(UnverifiedAspect::class.java)
    assertThat((aspect as UnverifiedAspect).reason).isEqualTo(reason)
  }

  /** The aspect of the single node whose semantics hold editable text. */
  private fun fieldAspect(): Aspect? {
    val field =
      ComposeTraversal.visibleNodes(hostNode()).single {
        val config = LayoutNodeBridge.semanticsConfiguration(it.layoutInfo)
        config != null && SemanticsProperties.EditableText in config
      }
    return ComposeTextCapture.capture(field)
  }

  private fun aspects(): List<Aspect> =
    ComposeTraversal.visibleNodes(hostNode()).mapNotNull { ComposeTextCapture.capture(it) }

  /** The texts of all aspects; fails if any aspect is not a text. */
  private fun texts(): List<String> = aspects().map { (it as TextAspect).text }

  private fun textAspect(text: String): TextAspect =
    aspects().filterIsInstance<TextAspect>().single { it.text == text }

  private fun scrollBy(scroll: ScrollState, px: Float) {
    onUi {
      val unused = scroll.dispatchRawDelta(px)
    }
    composeRule.waitForIdle()
  }

  private fun onUi(block: () -> Unit) {
    val unused = composeRule.runOnUiThread(block)
    composeRule.waitForIdle()
  }

  private data class InkBox(val left: Float, val top: Float, val right: Float, val bottom: Float)

  /** Returns what the window shows in [host]'s area once the screen is idle ([WindowPixels]). */
  private fun hostPixels(host: View): Bitmap {
    composeRule.waitForIdle()
    return WindowPixels.of(composeRule.activity.window, host)
  }

  private fun requireRedInk(): InkBox = checkNotNull(redInk()) { "No red ink drawn" }

  /** The box of the red pixels in window pixels, or `null` if nothing red is drawn. */
  private fun redInk(): InkBox? {
    val host = hostNode()
    val bitmap = hostPixels(host.view)
    val origin = IntArray(2).also { host.view.getLocationInWindow(it) }
    var left = Int.MAX_VALUE
    var top = Int.MAX_VALUE
    var right = Int.MIN_VALUE
    var bottom = Int.MIN_VALUE
    for (y in 0 until bitmap.height) {
      for (x in 0 until bitmap.width) {
        val p = bitmap.getPixel(x, y)
        val red = AndroidColor.red(p) - maxOf(AndroidColor.green(p), AndroidColor.blue(p))
        if (red < RED_THRESHOLD) continue
        left = minOf(left, x)
        top = minOf(top, y)
        right = maxOf(right, x + 1)
        bottom = maxOf(bottom, y + 1)
      }
    }
    if (left > right) return null
    return InkBox(
      (origin[0] + left).toFloat(),
      (origin[1] + top).toFloat(),
      (origin[0] + right).toFloat(),
      (origin[1] + bottom).toFloat(),
    )
  }

  private fun hostNode(): ViewNode =
    ViewTraversal.visibleNodes(composeRule.activity.window.decorView).single {
      LayoutNodeBridge.root(it.view) != null
    }

  private companion object {
    const val RED_THRESHOLD = 60

    /** 1.5 dp at the test density (xhdpi, 2 pixels per dp). */
    const val SIDE_BEARING_PX = 3f

    /** 1 dp at the test density. */
    const val BASELINE_PX = 2f

    /** Half a pixel. */
    const val HALF_PX = 0.5f

    val RED = TextStyle(color = Color.Red, fontSize = 16.sp)
    val NO_CURSOR = SolidColor(Color.Transparent)

    /** Where fields and references without other placement are drawn. */
    val PLACED = Modifier.padding(start = 13.dp, top = 9.dp)

    /** Text without descenders. */
    const val SHORT = "Hello World"

    /** Wraps at 100 dp into "Hello World", "Hello World", and "Hello". */
    const val LONG = "Hello World Hello World Hello"

    /** The first two lines of [LONG] at 100 dp, which a two-line field shows unscrolled. */
    const val LONG_FIRST_TWO_LINES = "Hello World Hello World"

    /** The last two lines of [LONG] at 100 dp, which a two-line field shows scrolled to its end. */
    const val LONG_LAST_TWO_LINES = "Hello World Hello"

    /** "secret" behind a password mask. */
    const val MASKED = "\u2022\u2022\u2022\u2022\u2022\u2022"
  }
}
