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
import android.content.pm.ApplicationInfo
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TextContentAspect
import com.google.uiverification.aspect.UnverifiedAspect
import com.google.uiverification.capture.view.ViewCapture
import com.google.uiverification.capture.view.ViewToWindow
import kotlin.math.abs
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Experiment: checks the formulas of [TextInputLayoutLabelCapture] against the label's drawn ink.
 *
 * Each case renders one [TextInputLayout] alone on a white window, with the label in pure red and
 * everything else in other colors, and finds the red ink in a hardware rendering (`PixelCopy`). It
 * then captures the screen with the Material adapters and checks that the reported label matches
 * the ink. Every case runs in each box mode it allows (filled, outlined, none) and in both label
 * states (expanded inside the field, collapsed above it). `docs/material_capture.md` describes the
 * cases and the results.
 *
 * The hints contain no letters with descenders, so that the bottom of the ink is the baseline.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TextInputLayoutLabelExperimentTest {

  private lateinit var activity: Activity

  /**
   * One scene.
   *
   * @property hostScaleX the horizontal scale of the layout's parent, around its top left corner.
   * @property hostScaleY the vertical scale of the layout's parent, around its top left corner.
   * @property layoutScale the scale of the layout itself, around its top left corner.
   * @property beforeAttach runs on the field before it is added to the layout.
   * @property setup runs after the field is added to the layout.
   */
  private class Case(
    val name: String,
    val defStyleAttr: Int = 0,
    val rtl: Boolean = false,
    val scroll: Boolean = false,
    val layoutWidth: Int = MATCH_PARENT,
    val fieldHeight: Int = WRAP_CONTENT,
    val hint: String = LATIN,
    val dropdown: Boolean = false,
    val hintOnField: Boolean = false,
    val collapseByFocus: Boolean = false,
    val hostScaleX: Float = 1f,
    val hostScaleY: Float = 1f,
    val layoutScale: Float = 1f,
    val beforeAttach: (EditText) -> Unit = {},
    val setup: (TextInputLayout, EditText) -> Unit = { _, _ -> },
  )

  /** The red ink of the label, in window pixels. */
  private data class Ink(val left: Int, val top: Int, val right: Int, val bottom: Int)

  /** One render: the label's ink, the label aspect, and any unverified aspects captured. */
  private data class Render(
    val ink: Ink?,
    val label: Aspect?,
    val fieldTextSizePx: Float,
    val unverified: List<UnverifiedAspect> = emptyList(),
  )

  @Before
  fun setUp() {
    val controller = Robolectric.buildActivity(Activity::class.java)
    controller.get().setTheme(R.style.Theme_Material3_Light_NoActionBar)
    activity = controller.setup().get()
    // Views ignore a right-to-left layout direction unless the app declares RTL support.
    activity.applicationInfo.flags =
      activity.applicationInfo.flags or ApplicationInfo.FLAG_SUPPORTS_RTL
  }

  @Test
  fun everyCase_reportsTheDrawnLabel() {
    val gray = ColorStateList.valueOf(Color.GRAY)
    val cases =
      listOf(
        Case("base"),
        Case("rtl layout, Latin hint", rtl = true),
        Case("ltr layout, Hebrew hint", hint = HEBREW),
        Case("rtl layout, Hebrew hint", rtl = true, hint = HEBREW),
        Case("start icon", setup = { l, _ -> startIcon(l, gray) }),
        Case(
          "start icon, rtl layout, Hebrew hint",
          rtl = true,
          hint = HEBREW,
          setup = { l, _ -> startIcon(l, gray) },
        ),
        Case(
          "password toggle",
          // A password input type switches the field to a monospace typeface. Inflation sets it
          // before the field is added to the layout, which copies the typeface then.
          beforeAttach = { f ->
            f.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
          },
          setup = { l, _ ->
            l.endIconMode = TextInputLayout.END_ICON_PASSWORD_TOGGLE
            l.setEndIconTintList(gray)
          },
        ),
        Case(
          "custom end icon",
          setup = { l, _ ->
            l.endIconMode = TextInputLayout.END_ICON_CUSTOM
            l.endIconDrawable = icon()
            l.setEndIconTintList(gray)
          },
        ),
        Case("dense filled style", defStyleAttr = R.attr.textInputFilledDenseStyle),
        Case("dense outlined style", defStyleAttr = R.attr.textInputOutlinedDenseStyle),
        Case("long hint, ellipsized", layoutWidth = 240, hint = LONG),
        Case(
          "long hint, hintMaxLines 2",
          layoutWidth = 240,
          hint = LONG,
          setup = { l, _ -> l.hintMaxLines = 2 },
        ),
        Case("scrolled", scroll = true),
        Case("prefix", setup = { l, _ -> prefix(l, gray) }),
        Case(
          "prefix and start icon",
          setup = { l, _ ->
            prefix(l, gray)
            startIcon(l, gray)
          },
        ),
        Case("suffix", setup = { l, _ -> suffix(l, gray) }),
        Case(
          "suffix, rtl layout, Hebrew hint",
          rtl = true,
          hint = HEBREW,
          setup = { l, _ -> suffix(l, gray) },
        ),
        Case(
          "helper text",
          setup = { l, _ ->
            l.helperText = "Helper"
            l.setHelperTextColor(gray)
          },
        ),
        Case(
          "counter",
          setup = { l, _ ->
            l.isCounterEnabled = true
            l.counterMaxLength = 40
            l.counterTextColor = gray
          },
        ),
        Case(
          "error",
          setup = { l, _ ->
            // The label takes the error color, so it stays red. The error text below the field is
            // red too, but the ink is only searched above the bottom of the field.
            l.setErrorTextColor(ColorStateList.valueOf(Color.RED))
            l.error = "Invalid"
            l.errorIconDrawable = null
            l.boxStrokeErrorColor = ColorStateList.valueOf(Color.BLUE)
          },
        ),
        Case("disabled", setup = { l, _ -> l.isEnabled = false }),
        Case("collapsed by focus", collapseByFocus = true),
        Case("expanded hint disabled", setup = { l, _ -> l.isExpandedHintEnabled = false }),
        Case(
          "placeholder",
          setup = { l, _ ->
            l.placeholderText = "name"
            l.placeholderTextColor = gray
          },
        ),
        Case("field text size 24sp", setup = { _, f -> f.textSize = 24f }),
        Case("field typeface serif", beforeAttach = { f -> f.typeface = Typeface.SERIF }),
        Case("layout typeface serif", setup = { l, _ -> l.typeface = Typeface.SERIF }),
        Case(
          "field padding top 40px",
          setup = { _, f -> f.setPadding(f.paddingLeft, 40, f.paddingRight, f.paddingBottom) },
        ),
        Case("field without font padding", setup = { _, f -> f.includeFontPadding = false }),
        Case("tall field", fieldHeight = 300),
        Case("field gravity top", setup = { _, f -> f.gravity = Gravity.TOP or Gravity.START }),
        Case(
          "field gravity bottom",
          setup = { _, f -> f.gravity = Gravity.BOTTOM or Gravity.START },
        ),
        Case(
          "field gravity end",
          setup = { _, f -> f.gravity = Gravity.CENTER_VERTICAL or Gravity.END },
        ),
        Case("field gravity center", setup = { _, f -> f.gravity = Gravity.CENTER }),
        Case(
          "multi-line field",
          setup = { _, f ->
            f.minLines = 3
            f.gravity = Gravity.TOP or Gravity.START
          },
        ),
        Case(
          "large hint text appearance",
          setup = { l, _ ->
            l.setHintTextAppearance(R.style.TextAppearance_Material3_HeadlineSmall)
            l.hintTextColor = ColorStateList.valueOf(Color.RED)
          },
        ),
        Case("boxCollapsedPaddingTop 20px", setup = { l, _ -> l.boxCollapsedPaddingTop = 20 }),
        Case("layout padding 30px", setup = { l, _ -> l.setPadding(30, 30, 30, 30) }),
        Case("hint animation disabled", setup = { l, _ -> l.isHintAnimationEnabled = false }),
        Case("hint set on the field", hintOnField = true),
        Case(
          "exposed dropdown",
          dropdown = true,
          setup = { l, _ ->
            l.endIconMode = TextInputLayout.END_ICON_DROPDOWN_MENU
            l.setEndIconTintList(gray)
          },
        ),
      )
    assertNoFailures(runCases(cases))
  }

  @Test
  @Config(fontScale = 1.5f)
  fun largeFontScale_reportsTheDrawnLabel() {
    val cases =
      listOf(
        Case("font scale 1.5"),
        Case(
          "font scale 1.5, hintMaxLines 2",
          layoutWidth = 240,
          hint = LONG,
          setup = { l, _ -> l.hintMaxLines = 2 },
        ),
      )
    assertNoFailures(runCases(cases))
  }

  /**
   * The layout computes the label's position in its own pixels and draws the label on its own
   * canvas, so a scale of the layout or of an ancestor scales the label with everything else. A
   * translation of the field moves the field's rectangle that the label is placed from.
   */
  @Test
  fun scaledOrTranslated_reportsTheDrawnLabel() {
    val cases =
      listOf(
        Case("ancestor scale 0.75", hostScaleX = 0.75f, hostScaleY = 0.75f),
        Case("ancestor scale 1.5", layoutWidth = 400, hostScaleX = 1.5f, hostScaleY = 1.5f),
        Case("ancestor scale 1.25 x 0.8", layoutWidth = 400, hostScaleX = 1.25f, hostScaleY = 0.8f),
        Case("layout scale 0.75", layoutScale = 0.75f),
        Case("layout scale 1.5", layoutWidth = 400, layoutScale = 1.5f),
        Case(
          "layout scale 1.5, prefix",
          layoutWidth = 400,
          layoutScale = 1.5f,
          setup = { l, _ -> prefix(l, ColorStateList.valueOf(Color.GRAY)) },
        ),
        Case(
          "layout scale 1.5, rtl layout, Hebrew hint",
          layoutWidth = 400,
          rtl = true,
          hint = HEBREW,
          layoutScale = 1.5f,
          // The layout sits on the right of a right-to-left parent; scale it toward the left.
          setup = { l, _ -> l.pivotX = 400f },
        ),
        Case(
          "ancestor scale 1.5, long hint, hintMaxLines 2",
          layoutWidth = 240,
          hint = LONG,
          hostScaleX = 1.5f,
          hostScaleY = 1.5f,
          setup = { l, _ -> l.hintMaxLines = 2 },
        ),
        Case(
          "ancestor scale 1.5, scrolled",
          scroll = true,
          layoutWidth = 400,
          hostScaleX = 1.5f,
          hostScaleY = 1.5f,
        ),
        Case(
          "field translated by 30, 12 px",
          setup = { _, f ->
            f.translationX = 30f
            f.translationY = 12f
          },
        ),
      )
    assertNoFailures(runCases(cases))
  }

  /** The layout's formulas are not checked for a scaled field, so its label is unverified. */
  @Test
  fun scaledField_isUnverified() {
    val case =
      Case(
        "field scale 1.5",
        setup = { _, f ->
          f.scaleX = 1.5f
          f.scaleY = 1.5f
        },
      )
    for ((modeName, mode) in MODES) {
      for (collapsed in listOf(false, true)) {
        val result = render(case, mode, collapsed)
        assertWithMessage("$modeName, collapsed=$collapsed: label").that(result.label).isNull()
        assertWithMessage("$modeName, collapsed=$collapsed: unverified")
          .that(result.unverified.map { it.reason })
          .contains("field is scaled or rotated inside the layout")
      }
    }
  }

  /**
   * The layout copies the field's typeface when the field is added, and does not follow later
   * changes; no public value tells which typeface it copied. The capture uses the field's current
   * typeface, so after a change the expanded label's position and baseline are still right, but its
   * width is off: here the label is drawn in the default typeface and reported with the width of
   * the serif one, about 20 percent wider. This test records that limitation.
   */
  @Test
  fun fieldTypefaceChangedAfterAttach_onlyTheWidthIsOff() {
    val case =
      Case("field typeface serif after attach", setup = { _, f -> f.typeface = Typeface.SERIF })
    for ((modeName, mode) in MODES) {
      val (ink, label) = render(case, mode, collapsed = false)
      val aspect = label as TextAspect
      val nonNullInk = checkNotNull(ink) { "$modeName: expected label ink" }
      val reportedWidth = aspect.bounds.right - aspect.bounds.left
      val inkWidth = (nonNullInk.right - nonNullInk.left).toFloat()
      assertWithMessage("$modeName: left")
        .that(aspect.bounds.left - nonNullInk.left)
        .isWithin(EDGE_TOLERANCE_PX)
        .of(0f)
      assertWithMessage("$modeName: baseline")
        .that(aspect.lastBaseline - nonNullInk.bottom)
        .isWithin(BASELINE_TOLERANCE_PX)
        .of(0f)
      assertWithMessage("$modeName: width ratio").that(reportedWidth / inkWidth).isGreaterThan(1.1f)
    }
  }

  private fun runCases(cases: List<Case>): List<String> {
    val failures = mutableListOf<String>()
    for (case in cases) {
      for ((modeName, mode) in MODES) {
        // Dense styles set their own box mode, and the dropdown is not allowed without a box.
        if (case.defStyleAttr != 0 && mode != TextInputLayout.BOX_BACKGROUND_FILLED) continue
        if (case.dropdown && mode == TextInputLayout.BOX_BACKGROUND_NONE) continue
        for (collapsed in listOf(false, true)) {
          val name = "${case.name} / $modeName / ${if (collapsed) "collapsed" else "expanded"}"
          val result = render(case, mode, collapsed)
          failures.addAll(check(name, case, collapsed, result))
        }
      }
    }
    return failures
  }

  /** Returns the failures of one render, each described with the case. */
  private fun check(name: String, case: Case, collapsed: Boolean, result: Render): List<String> {
    val failures = mutableListOf<String>()
    val ink = result.ink
    val label = result.label
    if (ink == null) return listOf("$name: no label ink")
    if (label == null) return listOf("$name: no label aspect")
    // Side bearings and antialiasing grow with the scale the label is drawn with.
    val scale = maxOf(1f, case.hostScaleX, case.hostScaleY) * maxOf(1f, case.layoutScale)
    val edgeTolerancePx = EDGE_TOLERANCE_PX * scale
    val baselineTolerancePx = BASELINE_TOLERANCE_PX * scale
    val expandedHintDisabled = case.name == "expanded hint disabled"
    val expectCollapsed = collapsed || expandedHintDisabled
    fun near(what: String, reportedPx: Float, inkPx: Int, tolerancePx: Float) {
      val diff = reportedPx - inkPx
      if (abs(diff) > tolerancePx) {
        failures.add("$name: $what off by ${diff}px (reported $reportedPx, ink $inkPx)")
      }
    }
    if (!expectCollapsed) {
      if (label !is TextAspect) return listOf("$name: expected a TextAspect, got $label")
      // The space beside the first and last letters grows with the text size.
      val edgeTolerance = maxOf(edgeTolerancePx, BEARING_PER_SIZE * result.fieldTextSizePx * scale)
      near("left", label.bounds.left, ink.left, edgeTolerance)
      near("right", label.bounds.right, ink.right, edgeTolerance)
      near("last baseline", label.lastBaseline, ink.bottom, baselineTolerancePx)
      return failures
    }
    if (label !is TextContentAspect) {
      return listOf("$name: expected a TextContentAspect, got $label")
    }
    val edge = label.alignedEdge
    when {
      edge == null -> {
        if (case.name != "field gravity center") failures.add("$name: no aligned edge")
      }
      label.alignedRight -> near("aligned right edge", edge, ink.right, edgeTolerancePx)
      else -> near("aligned left edge", edge, ink.left, edgeTolerancePx)
    }
    // The ink starts below the top of the line by the space between the font's ascent and the
    // tallest letter, which is less than half the height of the ink.
    val lineTopPx = label.lineTop
    val gap = ink.top - lineTopPx
    if (gap < -scale || gap > (ink.bottom - ink.top) / 2f) {
      failures.add("$name: ink top ${ink.top} is not just below the line top $lineTopPx")
    }
    // The collapsed label's baseline is declared unobservable in every mode.
    if (label.firstBaseline != null) failures.add("$name: a collapsed-label baseline was reported")
    val b = label.bounds
    if (
      ink.left < b.left - edgeTolerancePx ||
        ink.right > b.right + edgeTolerancePx ||
        ink.bottom > b.bottom + baselineTolerancePx
    ) {
      failures.add(
        "$name: ink $ink is outside the bounds ${b.left}, ${b.top}, ${b.right}, ${b.bottom}"
      )
    }
    return failures
  }

  /** Renders [case] and returns the label's ink and the label aspect the capture reports. */
  private fun render(case: Case, mode: Int, collapsed: Boolean): Render {
    val layout =
      if (case.defStyleAttr != 0) {
        TextInputLayout(activity, null, case.defStyleAttr)
      } else {
        TextInputLayout(activity).apply { boxBackgroundMode = mode }
      }
    // Inflation creates children with the parent's context, which carries the layout's theme
    // overlay; create the field the same way.
    val context: Context = layout.context
    val field: EditText =
      if (case.dropdown) MaterialAutoCompleteTextView(context) else TextInputEditText(context)
    field.setTextColor(Color.BLACK)
    case.beforeAttach(field)
    if (case.hintOnField) field.hint = case.hint else layout.hint = case.hint
    layout.defaultHintTextColor = ColorStateList.valueOf(Color.RED)
    layout.hintTextColor = ColorStateList.valueOf(Color.RED)
    layout.addView(field, LinearLayout.LayoutParams(MATCH_PARENT, case.fieldHeight))
    layout.pivotX = 0f
    layout.pivotY = 0f
    layout.scaleX = case.layoutScale
    layout.scaleY = case.layoutScale
    case.setup(layout, field)
    if (collapsed && !case.collapseByFocus) field.setText("me")
    val host =
      FrameLayout(activity).apply {
        setBackgroundColor(Color.WHITE)
        setPadding(20, 40, 20, 0)
        if (case.rtl) layoutDirection = View.LAYOUT_DIRECTION_RTL
        addView(layout, FrameLayout.LayoutParams(case.layoutWidth, WRAP_CONTENT))
        pivotX = 0f
        pivotY = 0f
        scaleX = case.hostScaleX
        scaleY = case.hostScaleY
      }
    var scrollView: ScrollView? = null
    val root: ViewGroup =
      if (case.scroll) {
        val column =
          LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            addView(View(activity), LinearLayout.LayoutParams(MATCH_PARENT, 700))
            addView(host, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(View(activity), LinearLayout.LayoutParams(MATCH_PARENT, 2000))
          }
        ScrollView(activity).apply { addView(column) }.also { scrollView = it }
      } else {
        host
      }
    activity.setContentView(root)
    idle()
    scrollView?.scrollTo(0, 333)
    if (collapsed && case.collapseByFocus) field.requestFocus()
    idle()
    // The bottom of the field in the window, scale included.
    val fieldTransform =
      checkNotNull(ViewToWindow.transform(field)) { "${case.name}: field has no window transform" }
    val fieldBottom = fieldTransform.mapY(field.height.toFloat())
    val ink = redInk(limitBottom = fieldBottom.toInt())
    val aspects = ViewCapture.capture(root, MaterialAdapters.ALL).aspects
    val text = case.hint.trim()
    val labels = aspects.filter {
      (it is TextAspect && it.text == text) || (it is TextContentAspect && it.text == text)
    }
    assertWithMessage("${case.name}: label aspects in $aspects").that(labels.size).isAtMost(1)
    return Render(
      ink,
      labels.firstOrNull(),
      field.textSize,
      unverified = aspects.filterIsInstance<UnverifiedAspect>(),
    )
  }

  private fun startIcon(layout: TextInputLayout, tint: ColorStateList) {
    layout.startIconDrawable = icon()
    layout.setStartIconTintList(tint)
  }

  private fun prefix(layout: TextInputLayout, color: ColorStateList) {
    layout.prefixText = "$"
    layout.setPrefixTextColor(color)
  }

  private fun suffix(layout: TextInputLayout, color: ColorStateList) {
    layout.suffixText = "kg"
    layout.setSuffixTextColor(color)
  }

  private fun icon(): GradientDrawable =
    GradientDrawable().apply {
      setSize(48, 48)
      setColor(Color.GRAY)
    }

  /** Finds the pure red pixels above [limitBottom] in a hardware rendering of the window. */
  private fun redInk(limitBottom: Int): Ink? {
    val window = activity.window
    val decor = window.decorView
    val bitmap = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
    try {
      var result = PixelCopy.ERROR_UNKNOWN
      PixelCopy.request(window, bitmap, { result = it }, Handler(Looper.getMainLooper()))
      idle()
      check(result == PixelCopy.SUCCESS) { "PixelCopy failed: $result" }
      var left = Int.MAX_VALUE
      var top = Int.MAX_VALUE
      var right = Int.MIN_VALUE
      var bottom = Int.MIN_VALUE
      for (y in 0 until minOf(limitBottom, bitmap.height)) {
        for (x in 0 until bitmap.width) {
          val pixel = bitmap.getPixel(x, y)
          if (Color.red(pixel) - maxOf(Color.green(pixel), Color.blue(pixel)) < RED_MARGIN) continue
          left = minOf(left, x)
          top = minOf(top, y)
          right = maxOf(right, x + 1)
          bottom = maxOf(bottom, y + 1)
        }
      }
      return if (left > right) null else Ink(left, top, right, bottom)
    } finally {
      bitmap.recycle()
    }
  }

  private fun assertNoFailures(failures: List<String>) {
    assertWithMessage(failures.joinToString("\n")).that(failures).isEmpty()
  }

  private fun idle() {
    shadowOf(Looper.getMainLooper()).idle()
  }

  private companion object {
    const val LATIN = "Email"
    const val HEBREW = "שם משתמש"
    const val LONG = "Email address held on this account"

    val MODES =
      listOf(
        "filled" to TextInputLayout.BOX_BACKGROUND_FILLED,
        "outlined" to TextInputLayout.BOX_BACKGROUND_OUTLINE,
        "none" to TextInputLayout.BOX_BACKGROUND_NONE,
      )

    /** A pixel counts as label ink when its red exceeds its green and blue by this much. */
    const val RED_MARGIN = 100

    /** The space beside the first and last letters, between their advance and their ink. */
    const val EDGE_TOLERANCE_PX = 4f

    /** The same space as a fraction of the text size, for large text. */
    const val BEARING_PER_SIZE = 0.12f

    /** Antialiasing and whole-pixel rounding of the baseline. */
    const val BASELINE_TOLERANCE_PX = 2f
  }
}
