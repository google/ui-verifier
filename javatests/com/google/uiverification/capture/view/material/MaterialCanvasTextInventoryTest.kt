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
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.fonts.Font
import android.graphics.text.MeasuredText
import android.os.Looper
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.appbar.CollapsingToolbarLayout
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.badge.BadgeDrawable
import com.google.android.material.badge.BadgeUtils
import com.google.android.material.bottomappbar.BottomAppBar
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.card.MaterialCardView
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipDrawable
import com.google.android.material.chip.ChipGroup
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.navigation.NavigationView
import com.google.android.material.navigationrail.NavigationRailView
import com.google.android.material.radiobutton.MaterialRadioButton
import com.google.android.material.search.SearchBar
import com.google.android.material.slider.LabelFormatter
import com.google.android.material.slider.RangeSlider
import com.google.android.material.slider.Slider
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.switchmaterial.SwitchMaterial
import com.google.android.material.tabs.TabLayout
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.android.material.textview.MaterialTextView
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.capture.view.ViewCapture
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Finds every text that Material Components draws outside the text layout of a `TextView`.
 *
 * Each test shows Material widgets with their text options set, draws the content view into a
 * canvas that records all text-drawing calls, and compares the recorded text with the text aspects
 * that [ViewCapture] reports. Recorded text that no text aspect contains is drawn on the canvas, or
 * is the hint of an empty `TextView`, which hint capture covers. See `docs/limitation.md`,
 * "Experiment: Material inventory".
 *
 * The recording canvas is test-only: it needs a second, software draw, which the capture does not
 * do (see `docs/limitation.md`, "Why drawing is not intercepted").
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MaterialCanvasTextInventoryTest {

  private lateinit var activity: Activity
  private lateinit var material: Context

  @Before
  fun setUp() {
    // The activity itself has the Material theme, because a Snackbar inflates its layout with the
    // context of the content view.
    val controller = Robolectric.buildActivity(Activity::class.java)
    controller.get().setTheme(R.style.Theme_Material3_Light_NoActionBar)
    activity = controller.setup().get()
    material = ContextThemeWrapper(activity, R.style.Theme_Material3_Light_NoActionBar)
  }

  // Text drawn through TextViews only.

  @Test
  fun toolbars() {
    val toolbar =
      MaterialToolbar(material).apply {
        title = "Title"
        subtitle = "Subtitle"
      }
    val bottomAppBar = BottomAppBar(material).apply { title = "Bottom" }

    assertThat(uncaptured(toolbar, bottomAppBar)).isEmpty()
  }

  @Test
  fun buttons() {
    val toggleGroup =
      MaterialButtonToggleGroup(material).apply {
        addView(MaterialButton(material).apply { text = "Day" })
        addView(MaterialButton(material).apply { text = "Week" })
      }

    assertThat(
        uncaptured(
          MaterialButton(material).apply { text = "Save" },
          ExtendedFloatingActionButton(material).apply { text = "Compose" },
          FloatingActionButton(material),
          toggleGroup,
        )
      )
      .isEmpty()
  }

  @Test
  fun selectionControls() {
    assertThat(
        uncaptured(
          MaterialCheckBox(material).apply { text = "Remember me" },
          MaterialRadioButton(material).apply { text = "Option" },
          MaterialSwitch(material).apply { text = "Wi-Fi" },
          SwitchMaterial(material).apply { text = "Bluetooth" },
        )
      )
      .isEmpty()
  }

  @Test
  fun chips() {
    val group =
      ChipGroup(material).apply {
        addView(Chip(material).apply { text = "Filter" })
        addView(
          Chip(material).apply {
            text = "Closable"
            isCloseIconVisible = true
          }
        )
      }

    assertThat(uncaptured(group)).isEmpty()
  }

  @Test
  fun navigation() {
    val bottomNavigation =
      BottomNavigationView(material).apply {
        menu.add(0, 1, 0, "Home")
        menu.add(0, 2, 1, "Search")
      }
    val rail =
      NavigationRailView(material).apply {
        menu.add(0, 1, 0, "Mail")
        menu.add(0, 2, 1, "Chat")
      }
    val tabs =
      TabLayout(material).apply {
        addTab(newTab().setText("Songs"))
        addTab(newTab().setText("Albums"))
      }

    assertThat(uncaptured(bottomNavigation, rail, tabs)).isEmpty()
  }

  @Test
  fun navigationView() {
    val navigationView =
      NavigationView(material).apply {
        menu.add(0, 1, 0, "Inbox")
        menu.add(0, 2, 1, "Outbox")
        addHeaderView(MaterialTextView(material).apply { text = "Header" })
      }

    assertThat(uncaptured(navigationView, height = 600)).isEmpty()
  }

  @Test
  fun textViewAndCard() {
    val card =
      MaterialCardView(material).apply {
        addView(MaterialTextView(material).apply { text = "In card" })
      }

    assertThat(uncaptured(MaterialTextView(material).apply { text = "Body" }, card)).isEmpty()
  }

  @Test
  fun snackbar() {
    val root = column()
    show(root)
    Snackbar.make(root, "Saved", Snackbar.LENGTH_INDEFINITE).setAction("Undo") {}.show()
    idle()

    assertThat(inventory()).isEmpty()
  }

  @Test
  fun searchBarHintIsATextViewHint() {
    val searchBar = SearchBar(material).apply { hint = "Search mail" }

    // The hint is drawn by the SearchBar's own TextView, as the hint of an empty TextView. Hint
    // capture, not this inventory, covers it.
    assertThat(uncaptured(searchBar)).containsExactly("Search mail")
    assertThat(searchBar.textView.hint.toString()).isEqualTo("Search mail")
    assertThat(searchBar.textView.text.toString()).isEmpty()
  }

  // Text drawn on the canvas.

  @Test
  fun textInputLayoutLabelInEveryState() {
    val states: List<Pair<String, (TextInputLayout, TextInputEditText) -> Unit>> =
      listOf(
        "empty" to { _, _ -> },
        "with input" to { _, field -> field.setText("me@example.com") },
        "helper text" to { layout, _ -> layout.helperText = "Required" },
        "error" to { layout, _ -> layout.error = "Invalid" },
        "counter" to
          { layout, _ ->
            layout.isCounterEnabled = true
            layout.counterMaxLength = 20
          },
        "prefix and suffix" to
          { layout, field ->
            layout.prefixText = "$"
            layout.suffixText = "USD"
            field.setText("5")
          },
        "outlined" to
          { layout, _ ->
            layout.boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
          },
        "disabled" to { layout, _ -> layout.isEnabled = false },
      )

    for ((state, configure) in states) {
      val field = TextInputEditText(material)
      val layout = TextInputLayout(material).apply { hint = "Email" }
      layout.addView(field, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
      configure(layout, field)

      assertWithMessage(state).that(uncaptured(layout)).containsExactly("Email")
    }
  }

  @Test
  fun textInputLayoutPlaceholderIsATextView() {
    val field = TextInputEditText(material)
    val layout =
      TextInputLayout(material).apply {
        hint = "Email"
        placeholderText = "you@example.com"
      }
    layout.addView(field, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    val root = column(layout)
    show(root)
    field.requestFocus()
    idle()

    assertThat(field.hasFocus()).isTrue()
    assertThat(inventory()).containsExactly("Email")
    // The placeholder is shown, as a TextView, and captured.
    assertThat(ViewCapture.capture(root).aspectsOf<TextAspect>().map { it.text })
      .contains("you@example.com")
  }

  @Test
  fun exposedDropdownMenuLabel() {
    val field = MaterialAutoCompleteTextView(material).apply { setText("Apple") }
    val layout = TextInputLayout(material).apply { hint = "Fruit" }
    layout.addView(field, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

    assertThat(uncaptured(layout)).containsExactly("Fruit")
  }

  @Test
  fun collapsingToolbarTitleAndSubtitle() {
    val collapsing =
      CollapsingToolbarLayout(material).apply {
        title = "Settings"
        subtitle = "Account"
        addView(MaterialToolbar(material), LinearLayout.LayoutParams(MATCH_PARENT, 150))
      }
    val appBar =
      AppBarLayout(material).apply {
        addView(collapsing, LinearLayout.LayoutParams(MATCH_PARENT, 400))
      }

    assertThat(uncaptured(appBar)).containsExactly("Settings", "Account")
  }

  @Test
  fun badgeOnAPlainView() {
    for ((label, configure) in
      listOf<Pair<String, (BadgeDrawable) -> Unit>>(
        "number" to { it.number = 3 },
        "text" to { it.text = "New" },
      )) {
      // A View of size zero is not drawn at all, so the anchor needs a size.
      val anchor = ImageView(material)
      val root = column(anchor, height = 100)
      show(root)
      val badge = BadgeDrawable.create(material).apply(configure)
      BadgeUtils.attachBadgeDrawable(badge, anchor)
      idle()

      assertWithMessage(label)
        .that(inventory())
        .containsExactly(if (label == "number") "3" else "New")
    }
  }

  @Test
  fun badgesOnNavigationItems() {
    val bottomNavigation =
      BottomNavigationView(material).apply {
        menu.add(0, 1, 0, "Home")
        menu.add(0, 2, 1, "Search")
      }
    val rail =
      NavigationRailView(material).apply {
        menu.add(0, 1, 0, "Mail")
        menu.add(0, 2, 1, "Chat")
      }
    show(column(bottomNavigation, rail))
    bottomNavigation.getOrCreateBadge(1).number = 3
    rail.getOrCreateBadge(2).number = 7

    assertThat(inventory()).containsExactly("3", "7")
  }

  @Test
  fun badgeOnATab() {
    val tabs =
      TabLayout(material).apply {
        addTab(newTab().setText("Songs"))
        addTab(newTab().setText("Albums"))
      }
    show(column(tabs))
    val firstTab = checkNotNull(tabs.getTabAt(0)) { "First tab is missing" }
    firstTab.orCreateBadge.number = 12

    assertThat(inventory()).containsExactly("12")
  }

  @Test
  fun standaloneChipDrawable() {
    val chip =
      ChipDrawable.createFromAttributes(material, null, 0, R.style.Widget_Material3_Chip_Assist)
        .apply { text = "Drawn chip" }
    val image = ImageView(material).apply { setImageDrawable(chip) }

    assertThat(uncaptured(image)).containsExactly("Drawn chip")
  }

  @Test
  fun sliderLabels() {
    val visible =
      Slider(material).apply {
        valueFrom = 0f
        valueTo = 10f
        value = 5f
        labelBehavior = LabelFormatter.LABEL_VISIBLE
      }
    val range =
      RangeSlider(material).apply {
        valueFrom = 0f
        valueTo = 10f
        values = listOf(2f, 8f)
        labelBehavior = LabelFormatter.LABEL_VISIBLE
      }

    assertThat(uncaptured(visible, range)).containsExactly("5", "2", "8")
  }

  @Test
  fun floatingSliderLabelIsNotDrawnWhileIdle() {
    val slider =
      Slider(material).apply {
        valueFrom = 0f
        valueTo = 10f
        value = 5f
      }

    assertThat(uncaptured(slider)).isEmpty()
  }

  // The ON/OFF text of a switch comes from AppCompat's SwitchCompat, which both switches extend.

  @Test
  fun switchOnOffText() {
    val switches =
      arrayOf<View>(
        SwitchMaterial(material).apply {
          showText = true
          textOn = "ON"
          textOff = "OFF"
        },
        MaterialSwitch(material).apply {
          showText = true
          textOn = "YES"
          textOff = "NO"
        },
      )

    assertThat(uncaptured(*switches)).containsExactly("OFF", "NO")
  }

  private fun uncaptured(vararg views: View, height: Int = WRAP_CONTENT): Set<String> {
    val root = column(*views, height = height)
    show(root)
    return inventory()
  }

  /**
   * Draws the content view into a recording canvas and returns the recorded text that no text
   * aspect contains.
   */
  private fun inventory(): Set<String> {
    idle()
    // The content view, not the decor view: the decor view also draws the window title. The content
    // view's overlay holds the Slider labels, and a Snackbar is added to the content view.
    val content = activity.findViewById<View>(android.R.id.content)
    val canvas =
      TextRecordingCanvas(
        Bitmap.createBitmap(content.width, content.height, Bitmap.Config.ARGB_8888)
      )
    assertWithMessage("Views drawn through a layer escape the recording canvas")
      .that(layeredViews(content))
      .isEmpty()
    content.draw(canvas)

    val captured = ViewCapture.capture(content).aspectsOf<TextAspect>().map { it.text }
    val runs = canvas.runs.map { it.trim() }.filter { it.isNotEmpty() }
    for (text in captured) {
      assertWithMessage("captured text \"$text\" was not recorded; recording misses calls")
        .that(runs.any { text.contains(it) })
        .isTrue()
    }
    val uncaptured = mutableSetOf<String>()
    for (run in runs) {
      if (captured.none { it.contains(run) }) uncaptured.add(run)
    }
    return uncaptured
  }

  private fun layeredViews(view: View): List<View> {
    val layered = mutableListOf<View>()
    if (view.layerType != View.LAYER_TYPE_NONE) layered.add(view)
    if (view is ViewGroup) {
      for (index in 0 until view.childCount) layered.addAll(layeredViews(view.getChildAt(index)))
    }
    return layered
  }

  private fun column(vararg views: View, height: Int = WRAP_CONTENT): LinearLayout =
    LinearLayout(material).apply {
      orientation = LinearLayout.VERTICAL
      for (view in views) addView(view, LinearLayout.LayoutParams(MATCH_PARENT, height))
    }

  private fun show(root: View) {
    activity.setContentView(root)
    idle()
  }

  private fun idle() {
    shadowOf(Looper.getMainLooper()).idle()
  }

  /** A canvas that records the characters of every text-drawing call. */
  private class TextRecordingCanvas(bitmap: Bitmap) : Canvas(bitmap) {
    val runs = mutableListOf<String>()

    override fun drawText(
      text: CharArray,
      index: Int,
      count: Int,
      x: Float,
      y: Float,
      paint: Paint,
    ) {
      runs.add(String(text, index, count))
      super.drawText(text, index, count, x, y, paint)
    }

    override fun drawText(text: String, x: Float, y: Float, paint: Paint) {
      runs.add(text)
      super.drawText(text, x, y, paint)
    }

    override fun drawText(text: String, start: Int, end: Int, x: Float, y: Float, paint: Paint) {
      runs.add(text.substring(start, end))
      super.drawText(text, start, end, x, y, paint)
    }

    override fun drawText(
      text: CharSequence,
      start: Int,
      end: Int,
      x: Float,
      y: Float,
      paint: Paint,
    ) {
      runs.add(text.subSequence(start, end).toString())
      super.drawText(text, start, end, x, y, paint)
    }

    override fun drawTextRun(
      text: CharArray,
      index: Int,
      count: Int,
      contextIndex: Int,
      contextCount: Int,
      x: Float,
      y: Float,
      isRtl: Boolean,
      paint: Paint,
    ) {
      runs.add(String(text, index, count))
      super.drawTextRun(text, index, count, contextIndex, contextCount, x, y, isRtl, paint)
    }

    override fun drawTextRun(
      text: CharSequence,
      start: Int,
      end: Int,
      contextStart: Int,
      contextEnd: Int,
      x: Float,
      y: Float,
      isRtl: Boolean,
      paint: Paint,
    ) {
      runs.add(text.subSequence(start, end).toString())
      super.drawTextRun(text, start, end, contextStart, contextEnd, x, y, isRtl, paint)
    }

    override fun drawTextRun(
      text: MeasuredText,
      start: Int,
      end: Int,
      contextStart: Int,
      contextEnd: Int,
      x: Float,
      y: Float,
      isRtl: Boolean,
      paint: Paint,
    ) {
      // MeasuredText exposes no characters; record a marker so that such a call is not missed.
      runs.add(MEASURED_TEXT)
      super.drawTextRun(text, start, end, contextStart, contextEnd, x, y, isRtl, paint)
    }

    override fun drawTextOnPath(
      text: CharArray,
      index: Int,
      count: Int,
      path: Path,
      hOffset: Float,
      vOffset: Float,
      paint: Paint,
    ) {
      runs.add(String(text, index, count))
      super.drawTextOnPath(text, index, count, path, hOffset, vOffset, paint)
    }

    override fun drawTextOnPath(
      text: String,
      path: Path,
      hOffset: Float,
      vOffset: Float,
      paint: Paint,
    ) {
      runs.add(text)
      super.drawTextOnPath(text, path, hOffset, vOffset, paint)
    }

    override fun drawGlyphs(
      glyphIds: IntArray,
      glyphIdOffset: Int,
      positions: FloatArray,
      positionOffset: Int,
      glyphCount: Int,
      font: Font,
      paint: Paint,
    ) {
      // Glyph IDs carry no characters; record a marker so that such a call is not missed.
      runs.add(GLYPHS)
      super.drawGlyphs(glyphIds, glyphIdOffset, positions, positionOffset, glyphCount, font, paint)
    }
  }

  private companion object {
    const val MEASURED_TEXT = "<MeasuredText>"
    const val GLYPHS = "<glyphs>"
  }
}
