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
import android.graphics.Typeface
import android.os.Looper
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.method.PasswordTransformationMethod
import android.text.style.StyleSpan
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.ReportOnly
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.UnverifiedAspect
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Checks which text [ViewTextCapture] reports for a `TextView`: as displayed (all caps, ellipsis,
 * password masking), trimmed, and only for visible, laid-out text.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
class ViewTextCaptureTest {

  private lateinit var activity: Activity

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(Activity::class.java).setup().get()
  }

  @Test
  fun plainText() {
    assertThat(texts(TextView(activity).apply { text = "Hello" })).containsExactly("Hello")
  }

  @Test
  fun textIsReportedPerTextViewInTraversalOrder() {
    val first = TextView(activity).apply { text = "First" }
    val second = TextView(activity).apply { text = "Second" }

    assertThat(texts(first, second)).containsExactly("First", "Second").inOrder()
  }

  @Test
  fun spannedTextIsReportedAsPlainText() {
    val spanned =
      SpannableString("Bold word").apply {
        setSpan(StyleSpan(Typeface.BOLD), 0, 4, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
      }

    assertThat(texts(TextView(activity).apply { text = spanned })).containsExactly("Bold word")
  }

  @Test
  fun allCapsIsReportedAsDisplayed() {
    val view =
      TextView(activity).apply {
        text = "Sign in"
        isAllCaps = true
      }

    assertThat(texts(view)).containsExactly("SIGN IN")
  }

  @Test
  fun ellipsizedTextIsReportedAsDisplayed() {
    // The layout replaces the hidden characters with an ellipsis and U+FEFF fillers, which draw
    // nothing.
    val view =
      TextView(activity).apply {
        text = "Hello World Hello World Hello"
        maxWidth = 240
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
      }

    val text = texts(view).single()
    assertThat(text).startsWith("Hello")
    assertThat(text).endsWith("\u2026")
    assertThat(text).doesNotContain("\uFEFF")
  }

  @Test
  fun ellipsizedText_keepsItsWholeTextForTargets() {
    val cut =
      TextView(activity).apply {
        text = "Hello World Hello World Hello"
        maxWidth = 240
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        isAllCaps = true
      }
    val whole = TextView(activity).apply { text = "Short" }
    val root = column(cut, whole)
    show(root)

    val aspects = ViewCapture.capture(root).aspectsOf<TextAspect>()
    assertThat(aspects[0].text).endsWith("\u2026")
    // Transformed as drawn (all-caps), but not cut.
    assertThat(aspects[0].fullText).isEqualTo("HELLO WORLD HELLO WORLD HELLO")
    assertThat(aspects[1].fullText).isNull()
  }

  @Test
  fun buttonTextIsReportedAsDisplayed() {
    // Material and AppCompat themes set textAllCaps on buttons; the captured text must follow what
    // is drawn, whatever the theme does.
    val button = Button(activity).apply { text = "Ok" }
    show(button)

    val expected = button.layout.text.toString()
    assertThat(ViewCapture.capture(button.rootView).texts()).contains(expected)
  }

  @Test
  fun passwordIsReportedMasked() {
    val view =
      EditText(activity).apply {
        setText("secret")
        transformationMethod = PasswordTransformationMethod.getInstance()
      }

    assertThat(texts(view)).containsExactly("\u2022".repeat(6))
  }

  @Test
  fun editTextContentIsText() {
    assertThat(texts(EditText(activity).apply { setText("typed") })).containsExactly("typed")
  }

  @Test
  fun hintAloneIsNotText() {
    assertThat(texts(EditText(activity).apply { hint = "Search" })).isEmpty()
  }

  @Test
  fun emptyAndBlankTextAreNotReported() {
    val empty = TextView(activity)
    val blank = TextView(activity).apply { text = "   " }

    assertThat(texts(empty, blank)).isEmpty()
  }

  @Test
  fun surroundingWhitespaceIsTrimmedButInnerWhitespaceIsKept() {
    assertThat(texts(TextView(activity).apply { text = "  a  b \n" })).containsExactly("a  b")
  }

  @Test
  fun multiLineTextKeepsLineBreaks() {
    assertThat(texts(TextView(activity).apply { text = "one\ntwo" })).containsExactly("one\ntwo")
  }

  @Test
  fun hiddenTextViewIsNotReported() {
    val gone =
      TextView(activity).apply {
        text = "Gone"
        visibility = View.GONE
      }
    val invisible =
      TextView(activity).apply {
        text = "Invisible"
        visibility = View.INVISIBLE
      }

    assertThat(texts(gone, invisible)).isEmpty()
  }

  @OptIn(ReportOnly::class)
  @Test
  fun aspectCarriesNodeIdAndProvenance() {
    val view =
      TextView(activity).apply {
        text = "Hello"
        id = android.R.id.text1
      }
    val root = column(view)
    show(root)

    val nodes = ViewTraversal.visibleNodes(root)
    val node = nodes.single { it.view === view }
    val aspect = ViewTextCapture.capture(node) as TextAspect

    assertThat(aspect.nodeId).isEqualTo(node.id)
    assertThat(aspect.provenance).isEqualTo("view ${node.id.value} @id/text1")
    // The bounds are the drawn lines, not the node's bounds; ViewTextGeometryTest checks them
    // exactly and ViewTextInkTest checks them against the ink.
  }

  @Test
  fun textNotYetLaidOutIsUnverified() {
    val view = TextView(activity).apply { text = "Short" }
    val root = column(view)
    show(root)

    // A wrap_content TextView drops its layout when the text changes and waits for the next
    // layout pass.
    view.text = "A much longer text"
    assertThat(view.layout).isNull()

    val node = ViewTraversal.visibleNodes(root).single { it.view === view }
    val aspect = ViewTextCapture.capture(node)
    assertThat(aspect).isInstanceOf(UnverifiedAspect::class.java)
  }

  @Test
  fun nonTextViewsAreIgnored() {
    val root = column(View(activity), FrameLayout(activity))
    show(root)

    assertThat(ViewCapture.capture(root).aspects).isEmpty()
  }

  private fun texts(vararg views: View): List<String> {
    val root = column(*views)
    show(root)
    return ViewCapture.capture(root).texts()
  }

  private fun CaptureResult.texts(): List<String> = aspectsOf<TextAspect>().map { it.text }

  private fun column(vararg views: View): LinearLayout =
    LinearLayout(activity).apply {
      orientation = LinearLayout.VERTICAL
      for (view in views) addView(view, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
    }

  private fun show(root: View) {
    activity.setContentView(root)
    shadowOf(Looper.getMainLooper()).idle()
  }
}
