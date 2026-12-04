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
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Looper
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.CheckBox
import android.widget.CheckedTextView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.Switch
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.chip.Chip
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import com.google.android.material.radiobutton.MaterialRadioButton
import com.google.android.material.switchmaterial.SwitchMaterial
import com.google.android.material.tabs.TabLayout
import com.google.android.material.textview.MaterialTextView
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.TextAspect
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Checks which widgets' text [ViewTextCapture] captures: every widget that draws its text through a
 * `TextView`, and no text that a View draws directly on the canvas.
 *
 * Expected strings are the displayed text. The Material theme sets `textAllCaps` on buttons and
 * tabs, so their text is expected in capitals.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
class ViewTextCoverageTest {

  private lateinit var activity: Activity
  private lateinit var material: Context

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    material = ContextThemeWrapper(activity, R.style.Theme_MaterialComponents_Light)
  }

  // Framework widgets that extend TextView.

  @Test
  fun frameworkWidgetsThatExtendTextView() {
    val views =
      listOf(
        Button(activity).apply { text = "button" },
        CheckBox(activity).apply { text = "checkbox" },
        RadioButton(activity).apply { text = "radio" },
        Switch(activity).apply { text = "switch" },
        CheckedTextView(activity).apply { text = "checked" },
      )

    // The platform theme may set textAllCaps on buttons, so case is not compared here.
    assertThat(texts(*views.toTypedArray()).map { it.lowercase() })
      .containsExactly("button", "checkbox", "radio", "switch", "checked")
      .inOrder()
  }

  // Material widgets that extend TextView.

  @Test
  fun materialButton() {
    assertThat(texts(MaterialButton(material).apply { text = "Save" })).containsExactly("SAVE")
  }

  @Test
  fun extendedFloatingActionButton() {
    assertThat(texts(ExtendedFloatingActionButton(material).apply { text = "Compose" }))
      .containsExactly("COMPOSE")
  }

  @Test
  fun chip() {
    assertThat(texts(Chip(material).apply { text = "Filter" })).containsExactly("Filter")
  }

  @Test
  fun materialTextView() {
    assertThat(texts(MaterialTextView(material).apply { text = "Body" })).containsExactly("Body")
  }

  @Test
  fun materialCheckBoxRadioButtonAndSwitch() {
    val views =
      arrayOf<View>(
        MaterialCheckBox(material).apply { text = "Remember me" },
        MaterialRadioButton(material).apply { text = "Option" },
        SwitchMaterial(material).apply { text = "Wi-Fi" },
      )

    assertThat(texts(*views)).containsExactly("Remember me", "Option", "Wi-Fi").inOrder()
  }

  // Material widgets that show their text in a child TextView.

  @Test
  fun toolbarTitle() {
    assertThat(texts(MaterialToolbar(material).apply { title = "Settings" }))
      .containsExactly("Settings")
  }

  @Test
  fun tabLabels() {
    val tabs =
      TabLayout(material).apply {
        addTab(newTab().setText("Songs"))
        addTab(newTab().setText("Albums"))
      }

    // Widget.MaterialComponents.TabLayout draws tab text with ?attr/textAppearanceButton, which
    // sets textAllCaps, and the layout holds the transformed text.
    assertThat(texts(tabs)).containsExactly("SONGS", "ALBUMS").inOrder()
  }

  @Test
  fun bottomNavigationLabels() {
    val navigation =
      BottomNavigationView(material).apply {
        menu.add(0, 1, 0, "Home")
        menu.add(0, 2, 1, "Search")
      }

    assertThat(texts(navigation)).containsExactly("Home", "Search").inOrder()
  }

  // Text drawn directly on the canvas.

  @Test
  fun textDrawnOnTheCanvasIsNotCaptured() {
    val custom =
      object : View(activity) {
        private val paint = Paint().apply { color = Color.BLACK }

        override fun onDraw(canvas: Canvas) {
          canvas.drawText("drawn", 0f, 20f, paint)
        }
      }
    val root = column(custom)
    show(root)

    assertThat(ViewCapture.capture(root).aspects).isEmpty()
  }

  private fun texts(vararg views: View): List<String> {
    val root = column(*views)
    show(root)
    return ViewCapture.capture(root).aspectsOf<TextAspect>().map { it.text }
  }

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
