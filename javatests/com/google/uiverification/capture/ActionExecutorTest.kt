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
import android.app.Dialog
import android.content.Context
import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.os.Looper
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.view.ContextThemeWrapper
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog as M3AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog as ComposeDialog
import androidx.compose.ui.window.DialogProperties
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.errorprone.annotations.CanIgnoreReturnValue
import com.google.uiverification.aspect.Anchor
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.DragSpec
import com.google.uiverification.aspect.SwipeDirection
import com.google.uiverification.aspect.TargetResolution
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TouchDelivery
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.capture.view.ViewCapture
import com.google.uiverification.capture.view.material.MaterialAdapters
import com.google.uiverification.diff.Diff
import com.google.uiverification.diff.Verdict
import com.google.uiverification.testing.TestMainLooper
import java.time.Duration
import kotlin.math.abs
import kotlin.math.roundToInt
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowViewRootImpl

/**
 * Checks what [ActionExecutor] does on a device-like screen: every touch step is a real touch, and
 * the tests assert what the app's own handlers did, never which handler the oracle called.
 *
 * Runs with the system property `robolectric.windowManager.useRequestedSize=true` (`jvm_flags` in
 * the Bazel build, a separate `Test` task in the Gradle build), so floating windows are placed as
 * on a device, and under a v2 `createAndroidComposeRule` whose `mainClock` the executor's clock
 * moves with Robolectric's (the combined clock of docs/touch_dispatch.md), so Compose gesture
 * timers fire. Every scene is set on the rule's activity.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ActionExecutorTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

  private val activity: ComponentActivity
    get() = rule.activity

  private val decor: View
    get() = activity.window.decorView

  private val shownDialogs = ArrayList<Dialog>()

  private val combinedClock =
    TraceClock(
      advance = { ms -> TestMainLooper.advance(rule.mainClock, ms) },
      idleAtCurrentTime = ::idleZero,
      drivesComposeTimers = true,
      deliverWindowFocus = ::deliverWindowFocus,
    )

  @After
  fun tearDown() {
    closeWindows()
  }

  // Resolution.

  /**
   * The decision table of [ActionExecutor.entersNewLine], over the `EditorInfo` an input method
   * reads: no Enter action asked for, a multi-line text field with or without an explicit action,
   * and a number class whose decimal flag shares the multi-line flag's bit.
   */
  @Test
  fun entersNewLine_followsTheEditorInfo() {
    fun info(inputType: Int, imeOptions: Int) =
      EditorInfo().apply {
        this.inputType = inputType
        this.imeOptions = imeOptions
      }
    val text = InputType.TYPE_CLASS_TEXT
    val multiLine = text or InputType.TYPE_TEXT_FLAG_MULTI_LINE

    // A single-line field that asks for no Enter action gets a new line.
    assertThat(ActionExecutor.entersNewLine(info(text, EditorInfo.IME_FLAG_NO_ENTER_ACTION)))
      .isTrue()
    // A multi-line field without an action (Compose ImeAction.None, or unspecified) too.
    assertThat(ActionExecutor.entersNewLine(info(multiLine, EditorInfo.IME_ACTION_NONE))).isTrue()
    assertThat(ActionExecutor.entersNewLine(info(multiLine, EditorInfo.IME_ACTION_UNSPECIFIED)))
      .isTrue()
    // A multi-line field with an explicit action (Compose ImeAction.Send) keeps the action.
    assertThat(ActionExecutor.entersNewLine(info(multiLine, EditorInfo.IME_ACTION_SEND))).isFalse()
    // A single-line field with an action, and a decimal number field, run the action.
    assertThat(ActionExecutor.entersNewLine(info(text, EditorInfo.IME_ACTION_SEARCH))).isFalse()
    val decimal = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
    assertThat(ActionExecutor.entersNewLine(info(decimal, EditorInfo.IME_ACTION_UNSPECIFIED)))
      .isFalse()
  }

  @Test
  fun unresolvedAndAmbiguousTargets_runNothing() {
    var clicks = 0
    setView { ctx ->
      LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        addView(redText(ctx, "Row").apply { setOnClickListener { clicks++ } })
        addView(redText(ctx, "Row").apply { setOnClickListener { clicks++ } })
      }
    }

    val missing = execute(UiAction.Click(UiTarget(text = "Missing")))
    val ambiguous = execute(UiAction.Click(UiTarget(text = "Row")))
    assertThat(missing.resolution).isEqualTo(TargetResolution.UNRESOLVED)
    assertThat(ambiguous.resolution).isEqualTo(TargetResolution.AMBIGUOUS)
    assertThat(ambiguous.delivery).isNull()
    assertThat(clicks).isEqualTo(0)

    val indexed = execute(UiAction.Click(UiTarget(text = "Row", index = 1)))
    assertThat(indexed.resolution).isEqualTo(TargetResolution.RESOLVED)
    assertThat(clicks).isEqualTo(1)
  }

  // Click.

  @Test
  fun click_isARealTapOnViewAndComposeButtons_andDisabledOnesDoNothing() {
    var viewClicks = 0
    var viewDisabledClicks = 0
    setView { ctx ->
      LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        addView(redText(ctx, "Save").apply { setOnClickListener { viewClicks++ } }, box(200, 48))
        addView(
          redText(ctx, "Delete").apply {
            setOnClickListener { viewDisabledClicks++ }
            isEnabled = false
          },
          box(200, 48),
        )
      }
    }
    val viewResult = execute(UiAction.Click(UiTarget(text = "Save")))
    execute(UiAction.Click(UiTarget(text = "Delete")))
    assertThat(viewClicks).isEqualTo(1)
    assertThat(viewDisabledClicks).isEqualTo(0)
    assertThat(viewResult.unverifiedReason).isNull()
    val saveTarget =
      checkNotNull(TargetResolver.resolve(decor, UiTarget(text = "Save")).target) {
        "Save target not resolved"
      }
    val (saveX, saveY) = saveTarget.point()
    assertThat(viewResult.delivery)
      .isEqualTo(TouchDelivery(windowIndex = 0, inside = true, x = saveX, y = saveY))

    var composeClicks = 0
    var composeDisabledClicks = 0
    setCompose {
      Column {
        Box(Modifier.size(200.dp, 48.dp).clickable { composeClicks++ }) { RedText("Save") }
        Box(Modifier.size(200.dp, 48.dp).clickable(enabled = false) { composeDisabledClicks++ }) {
          RedText("Delete")
        }
      }
    }
    val composeResult = execute(UiAction.Click(UiTarget(text = "Save")))
    execute(UiAction.Click(UiTarget(text = "Delete")))
    assertThat(composeClicks).isEqualTo(1)
    assertThat(composeDisabledClicks).isEqualTo(0)
    assertThat(composeResult.unverifiedReason).isNull()
    assertThat(composeResult.delivery?.windowIndex).isEqualTo(0)
    assertThat(composeResult.delivery?.inside).isTrue()
  }

  /** An anchor moves the touch to the start or the end of the target, where another node is. */
  @Test
  fun click_atAnAnchor_touchesThatEdgeOfTheTarget() {
    var start = 0
    var end = 0
    setView { ctx ->
      LinearLayout(ctx).apply {
        addView(redText(ctx, "").apply { setOnClickListener { start++ } }, box(150, 48))
        addView(redText(ctx, "").apply { setOnClickListener { end++ } }, box(150, 48))
      }
    }
    // The label spans both halves; it draws over them without taking touches.
    activity.addContentView(
      redText(activity, "Split row label").apply { gravity = Gravity.CENTER },
      FrameLayout.LayoutParams(px(300f).roundToInt(), px(48f).roundToInt()),
    )
    settle()

    execute(UiAction.Click(UiTarget(text = "Split row label"), Anchor.START))
    assertThat(start).isEqualTo(1)
    assertThat(end).isEqualTo(0)
    execute(UiAction.Click(UiTarget(text = "Split row label"), Anchor.END))
    assertThat(start).isEqualTo(1)
    assertThat(end).isEqualTo(1)
  }

  /**
   * A label that is not clickable, in a list whose rows have a clickable button: a touch on the
   * label does nothing on either toolkit. A search for a clickable node near the target would have
   * pressed a row's button.
   */
  @Test
  fun click_onANonClickableLabelInAList_doesNothing() {
    val viewDeletes = ArrayList<Int>()
    setView { ctx -> deleteRecycler(ctx, viewDeletes) }
    val viewResult = execute(UiAction.Click(UiTarget(text = "Item 2")))
    assertThat(viewResult.delivery).isNotNull()
    assertThat(viewDeletes).isEmpty()
    execute(UiAction.Click(UiTarget(text = "Delete", within = UiTarget(text = "Item 2"))))
    assertThat(viewDeletes).containsExactly(2)

    val composeDeletes = ArrayList<Int>()
    setCompose {
      LazyColumn(Modifier.size(400.dp, 600.dp)) {
        items(6) { i ->
          Row(Modifier.fillMaxWidth().height(60.dp)) {
            Box(Modifier.size(200.dp, 60.dp)) { RedText("Item $i") }
            Box(Modifier.size(100.dp, 60.dp).clickable { composeDeletes += i }) {
              RedText("Delete")
            }
          }
        }
      }
    }
    val composeResult = execute(UiAction.Click(UiTarget(text = "Item 2")))
    assertThat(composeResult.delivery).isNotNull()
    assertThat(composeDeletes).isEmpty()
    execute(UiAction.Click(UiTarget(text = "Delete", within = UiTarget(text = "Item 2"))))
    assertThat(composeDeletes).containsExactly(2)
  }

  /**
   * A clickable View whose action is in a `GestureDetector`, against `detectTapGestures(onTap)`.
   */
  @Test
  fun click_reachesHandlersThatOnlyATouchRuns() {
    var viewTaps = 0
    setView { ctx ->
      val detector =
        GestureDetector(
          ctx,
          object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onSingleTapUp(e: MotionEvent): Boolean {
              viewTaps++
              return true
            }
          },
        )
      redText(ctx, "Tap me").apply {
        isClickable = true
        setOnTouchListener { _, event -> detector.onTouchEvent(event) }
      }
    }
    execute(UiAction.Click(UiTarget(text = "Tap me")))
    assertThat(viewTaps).isEqualTo(1)

    var composeTaps = 0
    setCompose {
      Box(Modifier.pointerInput(Unit) { detectTapGestures(onTap = { composeTaps++ }) }) {
        RedText("Tap me")
      }
    }
    execute(UiAction.Click(UiTarget(text = "Tap me")))
    assertThat(composeTaps).isEqualTo(1)
  }

  // Toggle.

  /**
   * `Toggle` on the text of a row is a touch on that text: the row that takes it toggles, and only
   * that row, for `CheckBox` rows and for `Row(toggleable)` in a `LazyColumn`.
   */
  @Test
  fun toggle_onTheTextOfAToggleableRow_togglesThatRow() {
    val viewBoxes = ArrayList<CheckBox>()
    setView { ctx ->
      LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        for (i in 0 until 3) {
          val check = CheckBox(ctx).apply { isClickable = false }
          viewBoxes += check
          addView(
            LinearLayout(ctx).apply {
              isClickable = true
              setOnClickListener { check.toggle() }
              addView(redText(ctx, "Option $i"), box(200, 56))
              addView(check)
            }
          )
        }
      }
    }
    execute(UiAction.Toggle(UiTarget(text = "Option 1")))
    assertThat(viewBoxes.map { it.isChecked }).containsExactly(false, true, false).inOrder()

    val composeChecked = mutableStateListOf(false, false, false)
    setCompose {
      LazyColumn {
        items(3) { i ->
          Row(
            Modifier.fillMaxWidth().height(56.dp).toggleable(composeChecked[i]) {
              composeChecked[i] = it
            }
          ) {
            Box(Modifier.size(200.dp, 56.dp)) { RedText("Option $i") }
            Checkbox(checked = composeChecked[i], onCheckedChange = null)
          }
        }
      }
    }
    execute(UiAction.Toggle(UiTarget(text = "Option 1")))
    assertThat(composeChecked).containsExactly(false, true, false).inOrder()
  }

  // Links.

  /**
   * A link at the end of a text, which a touch at the text's center misses: with [UiTarget.link]
   * the touch goes to the link's characters, and a `ClickableSpan` with `LinkMovementMethod` and a
   * `LinkAnnotation` both fire. The same touch on a migrated text without the link does nothing.
   */
  @Test
  fun click_onALink_touchesItsCharacters() {
    val target = UiTarget(text = LINK_TEXT, link = "Terms")
    var spanClicks = 0
    setView { ctx -> spanText(ctx, withMovementMethod = true) { spanClicks++ } }
    val center = execute(UiAction.Click(UiTarget(text = LINK_TEXT)))
    assertThat(spanClicks).isEqualTo(0)
    assertThat(center.linkIsLink).isNull()
    val view = execute(UiAction.Click(target))
    assertThat(spanClicks).isEqualTo(1)
    assertThat(view.linkIsLink).isTrue()

    var annotationClicks = 0
    setCompose {
      val text = buildAnnotatedString {
        append(LINK_TEXT.removeSuffix("Terms"))
        withLink(LinkAnnotation.Clickable("terms") { annotationClicks++ }) { append("Terms") }
      }
      BasicText(text, style = TEXT_STYLE)
    }
    val compose = execute(UiAction.Click(target))
    assertThat(annotationClicks).isEqualTo(1)
    assertThat(compose.linkIsLink).isTrue()
    val viewDelivery = checkNotNull(view.delivery) { "View click produced no delivery" }
    val composeDelivery = checkNotNull(compose.delivery) { "Compose click produced no delivery" }
    assertThat(composeDelivery.x).isWithin(px(16f)).of(viewDelivery.x)

    // Mutant: the migrated text lost its link; the touch reaches the same characters, a plain text.
    setCompose { RedText(LINK_TEXT) }
    val plain = execute(UiAction.Click(target))
    assertThat(plain.linkIsLink).isFalse()
    val plainDelivery = checkNotNull(plain.delivery) { "Plain text click produced no delivery" }
    assertThat(plainDelivery.x).isWithin(px(16f)).of(viewDelivery.x)
  }

  /** A `ClickableSpan` without `LinkMovementMethod` is never followed on a device. */
  @Test
  fun click_onASpanWithoutLinkMovementMethod_doesNothing() {
    var spanClicks = 0
    setView { ctx -> spanText(ctx, withMovementMethod = false) { spanClicks++ } }
    val result = execute(UiAction.Click(UiTarget(text = LINK_TEXT, link = "Terms")))
    assertThat(result.linkIsLink).isTrue()
    assertThat(spanClicks).isEqualTo(0)
  }

  // Overlays.

  /**
   * Tapping behind an overlay is a `Click` on a target behind it. A View scrim that dismisses on
   * touch and a Compose `Dialog` (a window, centered) both take the touch and dismiss; the target
   * behind is not clicked. A Compose scrim without a handler lets the touch through: a mutant that
   * a semantic click could not catch.
   */
  @Test
  fun click_behindAnInlineScrimOrADialog_goesToTheOverlay() {
    var viewDismissed = 0
    var viewBackground = 0
    setView { ctx ->
      FrameLayout(ctx).apply {
        addView(background(ctx) { viewBackground++ })
        addView(
          FrameLayout(ctx).apply {
            setBackgroundColor(SCRIM)
            setOnTouchListener { v, event ->
              if (event.actionMasked == MotionEvent.ACTION_UP) {
                v.visibility = View.GONE
                viewDismissed++
              }
              true
            }
            addView(
              redText(ctx, "Dialog"),
              FrameLayout.LayoutParams(px(200), px(120), Gravity.CENTER),
            )
          },
          FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT),
        )
      }
    }
    val view = execute(UiAction.Click(UiTarget(text = "Background")))
    assertThat(viewDismissed).isEqualTo(1)
    assertThat(viewBackground).isEqualTo(0)
    assertThat(view.delivery?.windowIndex).isEqualTo(0)

    var composeDismissed = 0
    var composeBackground = 0
    setCompose {
      var show by remember { mutableStateOf(true) }
      ComposeBackground { composeBackground++ }
      if (show) {
        ComposeDialog(
          onDismissRequest = {
            show = false
            composeDismissed++
          }
        ) {
          Box(Modifier.size(200.dp, 120.dp).background(Color.White)) { RedText("Dialog") }
        }
      }
    }
    assertThat(windowCount()).isEqualTo(2)
    val compose = execute(UiAction.Click(UiTarget(text = "Background")))
    assertThat(composeDismissed).isEqualTo(1)
    assertThat(composeBackground).isEqualTo(0)
    assertThat(compose.delivery?.windowIndex).isEqualTo(1)
    assertThat(compose.delivery?.inside).isFalse()
    assertThat(compose.unverifiedReason).isNull()
    assertThat(windowCount()).isEqualTo(1)

    // Mutant: an inline Compose scrim without a handler.
    var mutantBackground = 0
    setCompose {
      Box(Modifier.fillMaxSize()) {
        ComposeBackground { mutantBackground++ }
        Box(Modifier.fillMaxSize().background(Color(SCRIM)), Alignment.Center) {
          Box(Modifier.size(200.dp, 120.dp).background(Color.White)) { RedText("Dialog") }
        }
      }
    }
    execute(UiAction.Click(UiTarget(text = "Background")))
    assertThat(mutantBackground).isEqualTo(1)
  }

  /**
   * A tap behind an `AlertDialog` and an M3 `AlertDialog` cancels them exactly when they are
   * cancelable on a touch outside, and never reaches the target behind.
   */
  @Test
  fun click_behindAnAlertDialog_cancelsItOnlyWhenItCancelsOnTouchOutside() {
    for (outside in listOf(true, false)) {
      var viewCanceled = 0
      var viewBackground = 0
      setView { ctx -> background(ctx) { viewBackground++ } }
      showDialog(
        AlertDialog.Builder(activity)
          .setMessage("Dialog")
          .setPositiveButton("OK", null)
          .setOnCancelListener { viewCanceled++ }
          .create()
          .apply { setCanceledOnTouchOutside(outside) }
      )
      val view = execute(UiAction.Click(UiTarget(text = "Background")))
      assertThat(viewCanceled).isEqualTo(if (outside) 1 else 0)
      assertThat(viewBackground).isEqualTo(0)
      assertThat(view.delivery?.windowIndex).isEqualTo(1)
      assertThat(view.delivery?.inside).isFalse()

      var composeDismissed = 0
      var composeBackground = 0
      setCompose {
        var show by remember { mutableStateOf(true) }
        ComposeBackground { composeBackground++ }
        if (show) {
          M3AlertDialog(
            onDismissRequest = {
              show = false
              composeDismissed++
            },
            confirmButton = { TextButton(onClick = {}) { Text("OK") } },
            text = { Text("Dialog") },
            properties = DialogProperties(dismissOnClickOutside = outside),
          )
        }
      }
      val compose = execute(UiAction.Click(UiTarget(text = "Background")))
      assertThat(composeDismissed).isEqualTo(if (outside) 1 else 0)
      assertThat(composeBackground).isEqualTo(0)
      assertThat(compose.delivery?.windowIndex).isEqualTo(1)
      assertThat(compose.delivery?.inside).isFalse()
    }
  }

  /**
   * A tap behind a `PopupMenu` and a `DropdownMenu` dismisses the menu once and does not reach the
   * target behind it: the menu window is touch-modal and watches outside touches, and the touch is
   * routed once.
   */
  @Test
  fun click_behindAPopupMenuOrADropdownMenu_dismissesItOnce() {
    var viewDismissed = 0
    var viewBackground = 0
    lateinit var anchor: View
    setView { ctx ->
      FrameLayout(ctx).apply {
        addView(background(ctx) { viewBackground++ })
        anchor = redText(ctx, "Menu")
        addView(anchor, FrameLayout.LayoutParams(px(120), px(48), Gravity.CENTER))
      }
    }
    val popup =
      PopupMenu(activity, anchor).apply {
        menu.add(0, 1, 0, "Item 1")
        setOnDismissListener { viewDismissed++ }
        show()
      }
    settle()
    assertThat(windowCount()).isEqualTo(2)
    execute(UiAction.Click(UiTarget(text = "Background")))
    assertThat(viewDismissed).isEqualTo(1)
    assertThat(viewBackground).isEqualTo(0)
    popup.dismiss()

    var composeDismissed = 0
    var composeBackground = 0
    setCompose {
      var expanded by remember { mutableStateOf(true) }
      ComposeBackground { composeBackground++ }
      Box(Modifier.fillMaxSize(), Alignment.Center) {
        Box(Modifier.size(120.dp, 48.dp)) {
          RedText("Menu")
          DropdownMenu(
            expanded = expanded,
            onDismissRequest = {
              expanded = false
              composeDismissed++
            },
          ) {
            DropdownMenuItem(text = { Text("Item 1") }, onClick = { expanded = false })
          }
        }
      }
    }
    assertThat(windowCount()).isEqualTo(2)
    execute(UiAction.Click(UiTarget(text = "Background")))
    assertThat(composeDismissed).isEqualTo(1)
    assertThat(composeBackground).isEqualTo(0)
  }

  /**
   * A popup that does not take the focus is not touch-modal: a tap beside it reaches the target
   * behind it, and the popup, which watches outside touches, gets `ACTION_OUTSIDE` and dismisses.
   */
  @Test
  fun click_besideANonModalPopup_reachesTheTargetAndTellsThePopup() {
    var background = 0
    setView { ctx -> background(ctx) { background++ } }
    val popup =
      PopupWindow(redText(activity, "Popup"), px(150), px(80), false).apply {
        isOutsideTouchable = true
        setBackgroundDrawable(ColorDrawable(AndroidColor.WHITE))
      }
    popup.showAtLocation(decor, Gravity.NO_GRAVITY, px(100), px(300))
    settle()
    assertThat(windowCount()).isEqualTo(2)

    val result = execute(UiAction.Click(UiTarget(text = "Background")))
    assertThat(background).isEqualTo(1)
    assertThat(result.delivery?.windowIndex).isEqualTo(0)
    assertThat(popup.isShowing).isFalse()
  }

  // Long click.

  /**
   * `LongClick` holds the finger past the long-press timeout: under the combined clock it fires an
   * `OnLongClickListener`, `combinedClickable(onLongClick)`, and `detectTapGestures(onLongPress)`,
   * and none of them also clicks.
   */
  @OptIn(ExperimentalFoundationApi::class)
  @Test
  fun longClick_firesViewAndComposeLongPresses() {
    var viewLong = 0
    var viewClick = 0
    setView { ctx ->
      redText(ctx, "Hold me").apply {
        setOnClickListener { viewClick++ }
        setOnLongClickListener {
          viewLong++
          true
        }
      }
    }
    val view = execute(UiAction.LongClick(UiTarget(text = "Hold me")))
    assertThat(viewLong).isEqualTo(1)
    assertThat(viewClick).isEqualTo(0)
    assertThat(view.unverifiedReason).isNull()

    var combinedLong = 0
    var combinedClick = 0
    setCompose {
      Box(Modifier.combinedClickable(onLongClick = { combinedLong++ }) { combinedClick++ }) {
        RedText("Hold me")
      }
    }
    val combined = execute(UiAction.LongClick(UiTarget(text = "Hold me")))
    assertThat(combinedLong).isEqualTo(1)
    assertThat(combinedClick).isEqualTo(0)
    assertThat(combined.unverifiedReason).isNull()

    var detectedLong = 0
    var detectedTap = 0
    setCompose {
      Box(
        Modifier.pointerInput(Unit) {
          detectTapGestures(onLongPress = { detectedLong++ }, onTap = { detectedTap++ })
        }
      ) {
        RedText("Hold me")
      }
    }
    execute(UiAction.LongClick(UiTarget(text = "Hold me")))
    assertThat(detectedLong).isEqualTo(1)
    assertThat(detectedTap).isEqualTo(0)
  }

  // Window focus.

  /**
   * A long click whose listener opens a focusable popup and returns `false` does not also click:
   * the popup takes the window focus while the finger is down, and the View gives up its press, as
   * on a device. A popup that cannot take the focus (`FLAG_NOT_FOCUSABLE`) leaves the press, and
   * the release clicks, also as on a device.
   */
  @Test
  fun longClick_thatOpensAFocusablePopup_doesNotClick_andANonFocusableOneDoes() {
    for (focusable in listOf(true, false)) {
      var long = 0
      var click = 0
      var popup: PopupWindow? = null
      setView { ctx ->
        redText(ctx, "Hold me").apply {
          setOnClickListener { click++ }
          setOnLongClickListener { anchor ->
            long++
            popup =
              PopupWindow(redText(ctx, "Menu"), px(120), px(48), focusable).apply {
                showAsDropDown(anchor)
              }
            false
          }
        }
      }
      val result = execute(UiAction.LongClick(UiTarget(text = "Hold me")))
      val shown = checkNotNull(popup) { "Popup was not shown on long click" }
      assertWithMessage("focusable=$focusable")
        .that(long to click)
        .isEqualTo(1 to if (focusable) 0 else 1)
      assertThat(result.delivery?.windowIndex).isEqualTo(0)
      assertThat(shown.isShowing).isTrue()
      assertThat(decor.hasWindowFocus()).isEqualTo(!focusable)
      assertThat(shown.contentView.rootView.hasWindowFocus()).isEqualTo(focusable)
      shown.dismiss()
    }
  }

  /**
   * A dialog takes the window focus from the activity when it appears and gives it back when it
   * goes away, and each window gets each change once: the activity's View sees `false`, then
   * `true`, after the focus that the activity got when it started.
   */
  @Test
  fun windowFocus_movesToADialogAndBack_once() {
    val changes = ArrayList<Boolean>()
    setView { ctx ->
      object : TextView(ctx) {
          override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
            super.onWindowFocusChanged(hasWindowFocus)
            changes.add(hasWindowFocus)
          }
        }
        .apply {
          text = "Open"
          textSize = 16f
          setOnClickListener {
            val dialog = AlertDialog.Builder(activity).setMessage("Dialog").create()
            shownDialogs += dialog
            dialog.show()
          }
        }
    }
    assertThat(decor.hasWindowFocus()).isTrue()
    changes.clear()

    execute(UiAction.Click(UiTarget(text = "Open")))
    assertThat(decor.hasWindowFocus()).isFalse()
    val dialogWindow = checkNotNull(shownDialogs.single().window) { "Dialog has no window" }
    assertThat(dialogWindow.decorView.hasWindowFocus()).isTrue()
    execute(UiAction.PressBack)
    assertThat(shownDialogs.single().isShowing).isFalse()
    assertThat(decor.hasWindowFocus()).isTrue()
    assertThat(changes).containsExactly(false, true).inOrder()
  }

  /**
   * Compose sees the focus move too (`LocalWindowInfo.isWindowFocused`), and a long press that
   * opens a Compose `Dialog` never clicks, with or without the focus move: Compose does not end a
   * press when its window loses the focus.
   */
  @OptIn(ExperimentalFoundationApi::class)
  @Test
  fun longClick_thatOpensAComposeDialog_movesTheFocus_andDoesNotClick() {
    var long = 0
    var click = 0
    val focused = ArrayList<Boolean>()
    setCompose {
      var show by remember { mutableStateOf(false) }
      val windowFocused = LocalWindowInfo.current.isWindowFocused
      SideEffect { focused.add(windowFocused) }
      Box(
        Modifier.combinedClickable(
          onLongClick = {
            long++
            show = true
          }
        ) {
          click++
        }
      ) {
        RedText("Hold me")
      }
      if (show) {
        ComposeDialog(onDismissRequest = { show = false }) {
          Box(Modifier.size(200.dp, 120.dp).background(Color.White)) { RedText("Dialog") }
        }
      }
    }
    execute(UiAction.LongClick(UiTarget(text = "Hold me")))
    assertThat(long).isEqualTo(1)
    assertThat(click).isEqualTo(0)
    assertThat(decor.hasWindowFocus()).isFalse()
    assertThat(focused.last()).isFalse()

    execute(UiAction.PressBack)
    assertThat(decor.hasWindowFocus()).isTrue()
    assertThat(focused.last()).isTrue()
  }

  /**
   * Without a clock that drives Compose gesture timers, every touch step on a screen with Compose
   * content is unverified (the touch is still sent); a screen of Views only is not affected.
   */
  @Test
  fun touchStepsOnComposeScreens_withoutAComposeClock_areUnverified() {
    val looperOnly =
      TraceClock(
        advance = { ms -> shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms)) },
        idleAtCurrentTime = ::idleZero,
        drivesComposeTimers = false,
        deliverWindowFocus = ::deliverWindowFocus,
      )
    var viewClicks = 0
    setView { ctx -> redText(ctx, "Save").apply { setOnClickListener { viewClicks++ } } }
    val view = execute(UiAction.Click(UiTarget(text = "Save")), looperOnly)
    assertThat(view.unverifiedReason).isNull()
    assertThat(viewClicks).isEqualTo(1)

    var composeClicks = 0
    setCompose { Box(Modifier.clickable { composeClicks++ }) { RedText("Save") } }
    val actions =
      listOf(
        UiAction.Click(UiTarget(text = "Save")),
        UiAction.Toggle(UiTarget(text = "Save")),
        UiAction.LongClick(UiTarget(text = "Save")),
        UiAction.Drag(UiTarget(text = "Save"), DragSpec(dxDp = 10f)),
      )
    for (action in actions) {
      val result = execute(action, looperOnly)
      assertThat(result.unverifiedReason).isEqualTo(ActionExecutor.COMPOSE_TIMERS_ON_WALL_CLOCK)
    }
    assertThat(composeClicks).isAtLeast(2)
  }

  /**
   * Without `useRequestedSize`, a dialog that asks to be centered has no known device position: a
   * touch on a target behind it is unverified, and a touch on the dialog's own content is not.
   */
  @Test
  fun touchBehindACenteredDialog_withoutRequestedSize_isUnverified() {
    var ok = 0
    setView { ctx -> background(ctx) {} }
    showDialog(
      AlertDialog.Builder(activity)
        .setMessage("Dialog")
        .setPositiveButton("OK") { _, _ -> ok++ }
        .setCancelable(false)
        .create()
    )
    val property = ViewCapture.REQUESTED_WINDOW_SIZE_PROPERTY
    val previous = System.getProperty(property)
    System.clearProperty(property)
    try {
      val behind = execute(UiAction.Click(UiTarget(text = "Background")))
      assertThat(behind.unverifiedReason).isEqualTo(ActionExecutor.UNKNOWN_WINDOW_PLACEMENT)
      val inside = execute(UiAction.Click(UiTarget(text = "OK")))
      assertThat(inside.unverifiedReason).isNull()
      assertThat(ok).isEqualTo(1)
    } finally {
      if (previous != null) System.setProperty(property, previous)
    }
  }

  // Text fields.

  /**
   * `PerformImeAction` sends the editor action that an input method sends: `IME_ACTION_NEXT` on a
   * View field with a field after it and `IME_ACTION_DONE` on the last one, and the action of
   * `KeyboardOptions` on Compose fields, whose `KeyboardActions` then run.
   */
  @Test
  fun performImeAction_sendsTheActionThatAnInputMethodSends() {
    val viewActions = ArrayList<Int>()
    setView { ctx ->
      LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        for (label in listOf("First", "Last")) {
          addView(
            EditText(ctx).apply {
              hint = label
              setSingleLine()
              setOnEditorActionListener { _, actionId, _ ->
                viewActions += actionId
                false
              }
            },
            box(300, 56),
          )
        }
      }
    }
    execute(UiAction.PerformImeAction(UiTarget(hint = "First")))
    execute(UiAction.PerformImeAction(UiTarget(hint = "Last")))
    assertThat(viewActions)
      .containsExactly(EditorInfo.IME_ACTION_NEXT, EditorInfo.IME_ACTION_DONE)
      .inOrder()

    val composeActions = ArrayList<String>()
    setCompose {
      MaterialTheme {
        Column {
          for ((label, action) in listOf("First" to ImeAction.Next, "Last" to ImeAction.Done)) {
            var value by remember { mutableStateOf("") }
            // The value and callback overload, which most apps call.
            @Suppress("DEPRECATION")
            OutlinedTextField(
              value = value,
              onValueChange = { value = it },
              label = { Text(label) },
              singleLine = true,
              keyboardOptions = KeyboardOptions(imeAction = action),
              keyboardActions =
                KeyboardActions(
                  onNext = { composeActions += "next" },
                  onDone = { composeActions += "done" },
                ),
            )
          }
        }
      }
    }
    execute(UiAction.PerformImeAction(UiTarget(hint = "First")))
    execute(UiAction.PerformImeAction(UiTarget(hint = "Last")))
    assertThat(composeActions).containsExactly("next", "done").inOrder()
  }

  @Test
  fun setText_replacesTheTextOfViewAndComposeFields_andNeedsAField() {
    lateinit var editText: EditText
    setView { ctx ->
      val themed = ContextThemeWrapper(ctx, R.style.Theme_Material3_Light_NoActionBar)
      val layout = TextInputLayout(themed).apply { hint = "Search query" }
      editText = TextInputEditText(layout.context).apply { setSingleLine() }
      layout.addView(editText)
      LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        addView(layout, box(300, 72))
        addView(redText(ctx, "Label"))
      }
    }
    val view = execute(UiAction.SetText(UiTarget(hint = "Search query"), "penguins"))
    assertThat(view.unverifiedReason).isNull()
    assertThat(editText.text.toString()).isEqualTo("penguins")
    val notAField = execute(UiAction.SetText(UiTarget(text = "Label"), "x"))
    assertThat(notAField.unverifiedReason).isEqualTo(ActionExecutor.NOT_A_FIELD)

    var composeText = ""
    setCompose {
      var value by remember { mutableStateOf("") }
      composeText = value
      MaterialTheme {
        // The value and callback overload, which most apps call.
        @Suppress("DEPRECATION")
        OutlinedTextField(
          value = value,
          onValueChange = { value = it },
          label = { Text("Search query") },
          singleLine = true,
        )
      }
    }
    val compose = execute(UiAction.SetText(UiTarget(hint = "Search query"), "penguins"))
    assertThat(compose.unverifiedReason).isNull()
    assertThat(composeText).isEqualTo("penguins")
  }

  /**
   * A text action types only into the window with the input focus, as an input method does: a field
   * behind a focusable dialog and a field in a popup that cannot take the focus get nothing.
   */
  @Test
  fun setText_onAFieldOutsideTheFocusedWindow_typesNothing() {
    lateinit var behind: EditText
    setView { ctx -> EditText(ctx).apply { hint = "Behind" }.also { behind = it } }
    showDialog(AlertDialog.Builder(activity).setMessage("Dialog").create())
    val behindResult = execute(UiAction.SetText(UiTarget(hint = "Behind"), "x"))
    assertThat(behindResult.unverifiedReason).isEqualTo(ActionExecutor.FIELD_BEHIND_FOCUSED_WINDOW)
    assertThat(behind.text.toString()).isEmpty()

    setView { ctx -> background(ctx) {} }
    val inPopup = EditText(activity).apply { hint = "In popup" }
    val popup = PopupWindow(inPopup, px(200), px(80), false)
    popup.showAtLocation(decor, Gravity.NO_GRAVITY, px(100), px(300))
    settle()
    try {
      val popupResult = execute(UiAction.SetText(UiTarget(hint = "In popup"), "x"))
      assertThat(popupResult.unverifiedReason).isEqualTo(ActionExecutor.FIELD_WINDOW_NOT_FOCUSABLE)
      assertThat(inPopup.text.toString()).isEmpty()
    } finally {
      popup.dismiss()
    }
  }

  // Back.

  @Test
  fun pressBack_dismissesAFocusablePopupFirst_thenReachesTheBackDispatcher() {
    var backPressedCount = 0
    setView { ctx -> redText(ctx, "Main") }
    activity.onBackPressedDispatcher.addCallback(
      activity,
      object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
          backPressedCount++
        }
      },
    )
    val popup =
      PopupWindow(redText(activity, "Popup Content"), px(150), px(80), true).apply {
        setBackgroundDrawable(ColorDrawable(AndroidColor.WHITE))
      }
    popup.showAtLocation(decor, Gravity.NO_GRAVITY, 20, 20)
    settle()
    assertThat(popup.isShowing).isTrue()

    assertThat(execute(UiAction.PressBack).targetResolved).isTrue()
    assertThat(popup.isShowing).isFalse()
    assertThat(backPressedCount).isEqualTo(0)
    assertThat(execute(UiAction.PressBack).targetResolved).isTrue()
    assertThat(backPressedCount).isEqualTo(1)

    var composeBackCount = 0
    setCompose {
      BackHandler { composeBackCount++ }
      RedText("Compose Main")
    }
    assertThat(execute(UiAction.PressBack).targetResolved).isTrue()
    assertThat(composeBackCount).isEqualTo(1)
  }

  // Gestures.

  @OptIn(ExperimentalMaterial3Api::class)
  @Test
  fun swipe_commitsSwipeToDismissInViewAndCompose_withMatchingSettledCapturesAndNoHeld() {
    var viewDismissed = 0
    setView { ctx -> buildSwipeToDismissRecyclerView(ctx) { viewDismissed++ } }
    val viewResult = execute(UiAction.Swipe(UiTarget(text = "Row 1"), SwipeDirection.START))
    val viewSettled = captureSettled(decor)

    var composeDismissed = 0
    setCompose { ComposeSwipeToDismissList { composeDismissed++ } }
    val composeResult = execute(UiAction.Swipe(UiTarget(text = "Row 1"), SwipeDirection.START))
    val composeSettled = captureSettled(decor)

    // A row swipe is a fling, released while the finger moves: it has no held capture
    // (docs/touch_dispatch.md, "Swipe and Drag").
    assertThat(viewResult.targetResolved).isTrue()
    assertThat(viewResult.holdSettled).isTrue()
    assertThat(viewResult.held).isNull()
    assertThat(composeResult.targetResolved).isTrue()
    assertThat(composeResult.holdSettled).isTrue()
    assertThat(composeResult.held).isNull()

    assertThat(viewDismissed).isEqualTo(1)
    assertThat(composeDismissed).isEqualTo(1)
    assertThat(textsOf(viewSettled)).containsExactly("Row 0", "Row 2")
    assertThat(textsOf(composeSettled)).containsExactly("Row 0", "Row 2")
    assertThat(Diff.diff(viewSettled, composeSettled).verdict).isEqualTo(Verdict.MATCHED)
  }

  @Test
  fun drag_commitsCustomHorizontalDragGestureInViewAndCompose_withMatchingHeldAndSettled() {
    // The label sits at the left edge of the row, so the drag moves right: a drag ends inside the
    // window (TouchSimulator.clampToWindow), and one to the left would stop at the screen's edge,
    // short of the 120 dp commit distance.
    var viewCommitted = false
    setView { ctx -> buildCustomSwipeRowView(ctx, onCommit = { viewCommitted = true }) }
    val viewResult =
      execute(UiAction.Drag(UiTarget(text = "Swipe Row"), DragSpec(dxDp = 160f, dyDp = 0f)))
    val viewSettled = captureSettled(decor)

    var composeCommitted = false
    setCompose { ComposeCustomSwipeRow(onCommit = { composeCommitted = true }) }
    val composeResult =
      execute(UiAction.Drag(UiTarget(text = "Swipe Row"), DragSpec(dxDp = 160f, dyDp = 0f)))
    val composeSettled = captureSettled(decor)

    assertThat(viewCommitted).isTrue()
    assertThat(composeCommitted).isTrue()
    val viewHeld = checkNotNull(viewResult.held) { "View drag produced no held capture" }
    val composeHeld = checkNotNull(composeResult.held) { "Compose drag produced no held capture" }
    assertThat(Diff.diff(viewHeld, composeHeld).verdict).isEqualTo(Verdict.MATCHED)
    assertThat(Diff.diff(viewSettled, composeSettled).verdict).isEqualTo(Verdict.MATCHED)
  }

  @Test
  fun drag_updatesSeekBarAndSliderAndFiresCommitCallback() {
    var viewStopTracking = 0
    lateinit var seekBar: SeekBar
    setView { ctx ->
      seekBar =
        SeekBar(ctx).apply {
          max = 100
          progress = 50
          contentDescription = "Volume"
          setPadding(0, 0, 0, 0)
          layoutParams = FrameLayout.LayoutParams(dpToPx(240f).toInt(), dpToPx(48f).toInt())
          setOnSeekBarChangeListener(
            object : SeekBar.OnSeekBarChangeListener {
              override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {}

              override fun onStartTrackingTouch(sb: SeekBar) {}

              override fun onStopTrackingTouch(sb: SeekBar) {
                viewStopTracking++
              }
            }
          )
        }
      seekBar
    }
    val viewResult =
      execute(
        UiAction.Drag(UiTarget(contentDescription = "Volume"), DragSpec(dxDp = 80f, dyDp = 0f))
      )
    assertThat(viewResult.targetResolved).isTrue()
    assertThat(viewStopTracking).isEqualTo(1)
    assertThat(seekBar.progress).isGreaterThan(75)

    var composeFinished = 0
    var composeValue = 50f
    setCompose {
      var sliderVal by remember { mutableFloatStateOf(50f) }
      composeValue = sliderVal
      MaterialTheme {
        Box(Modifier.size(240.dp, 48.dp), contentAlignment = Alignment.Center) {
          // The value and callback overload, which most apps call.
          @Suppress("DEPRECATION")
          Slider(
            value = sliderVal,
            onValueChange = { sliderVal = it },
            onValueChangeFinished = { composeFinished++ },
            valueRange = 0f..100f,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Volume" },
          )
        }
      }
    }
    val composeResult =
      execute(
        UiAction.Drag(UiTarget(contentDescription = "Volume"), DragSpec(dxDp = 80f, dyDp = 0f))
      )
    assertThat(composeResult.targetResolved).isTrue()
    assertThat(composeFinished).isEqualTo(1)
    assertThat(composeValue).isGreaterThan(75f)
  }

  @Test
  fun drag_scrollsScrollViewAndComposeScrollWithZeroResidualFling() {
    setView { ctx -> buildScrollViewScene(ctx) }
    val viewResult =
      execute(UiAction.Drag(UiTarget(scrollable = true), DragSpec(dxDp = 0f, dyDp = -120f)))
    val viewSettled = captureSettled(decor)

    setCompose { ComposeScrollScene() }
    val composeResult =
      execute(UiAction.Drag(UiTarget(scrollable = true), DragSpec(dxDp = 0f, dyDp = -120f)))
    val composeSettled = captureSettled(decor)

    val viewHeld = checkNotNull(viewResult.held) { "View drag produced no held capture" }
    val composeHeld = checkNotNull(composeResult.held) { "Compose drag produced no held capture" }
    val viewHeldTop = itemTop(viewHeld, "Item 2")
    val viewSettledTop = itemTop(viewSettled, "Item 2")
    val composeHeldTop = itemTop(composeHeld, "Item 2")
    val composeSettledTop = itemTop(composeSettled, "Item 2")

    assertThat(viewHeldTop).isEqualTo(viewSettledTop)
    assertThat(composeHeldTop).isEqualTo(composeSettledTop)
    assertThat(Diff.diff(viewHeld, composeHeld).verdict).isEqualTo(Verdict.MATCHED)
    assertThat(Diff.diff(viewSettled, composeSettled).verdict).isEqualTo(Verdict.MATCHED)
  }

  @OptIn(ExperimentalFoundationApi::class)
  @Test
  fun drag_onALongClickableRow_holdsLessThanTheLongPressTimeout() {
    var viewLongClicks = 0
    var viewClicks = 0
    setView { ctx ->
      TextView(ctx).apply {
        text = "RESTING"
        textSize = 16f
        setTextColor(AndroidColor.RED)
        includeFontPadding = false
        setOnClickListener {
          viewClicks++
          text = "CLICKED"
        }
        setOnLongClickListener {
          viewLongClicks++
          text = "LONG_CLICKED"
          true
        }
        layoutParams = FrameLayout.LayoutParams(dpToPx(300f).toInt(), dpToPx(80f).toInt())
      }
    }
    val viewResult =
      execute(UiAction.Drag(UiTarget(text = "RESTING"), DragSpec(dxDp = 60f, dyDp = 0f)))
    val viewSettled = captureSettled(decor)

    var composeLongClicks = 0
    var composeClicks = 0
    setCompose {
      var label by remember { mutableStateOf("RESTING") }
      Box(
        Modifier.size(300.dp, 80.dp)
          .combinedClickable(
            onClick = {
              composeClicks++
              label = "CLICKED"
            },
            onLongClick = {
              composeLongClicks++
              label = "LONG_CLICKED"
            },
          )
      ) {
        BasicText(label, style = TEXT_STYLE)
      }
    }
    val composeResult =
      execute(UiAction.Drag(UiTarget(text = "RESTING"), DragSpec(dxDp = 60f, dyDp = 0f)))
    val composeSettled = captureSettled(decor)

    assertThat(viewLongClicks).isEqualTo(0)
    assertThat(composeLongClicks).isEqualTo(0)
    assertThat(viewClicks).isEqualTo(1)
    assertThat(composeClicks).isEqualTo(1)
    val viewHeld = checkNotNull(viewResult.held) { "View drag produced no held capture" }
    val composeHeld = checkNotNull(composeResult.held) { "Compose drag produced no held capture" }
    assertThat(Diff.diff(viewHeld, composeHeld).verdict).isEqualTo(Verdict.MATCHED)
    assertThat(Diff.diff(viewSettled, composeSettled).verdict).isEqualTo(Verdict.MATCHED)
  }

  private fun captureSettled(root: View): CaptureResult =
    TextProbe.capture(root, MaterialAdapters.ALL) { ScreenSettle.settle(root, ::idle) }

  private fun textsOf(capture: CaptureResult): List<String> =
    capture.state.aspects.filterIsInstance<TextAspect>().map { it.text }

  private fun itemTop(capture: CaptureResult, text: String): Float {
    for (aspect in capture.state.aspects) {
      if (aspect is TextAspect && aspect.text == text) {
        return aspect.bounds.top
      }
    }
    error("No text '$text' in capture")
  }

  private fun buildScrollViewScene(context: Context): ScrollView {
    val content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    for (i in 0 until 15) {
      val row =
        FrameLayout(context).apply {
          layoutParams = LinearLayout.LayoutParams(dpToPx(300f).toInt(), dpToPx(60f).toInt())
        }
      val tv =
        TextView(context).apply {
          text = "Item $i"
          textSize = 16f
          setTextColor(AndroidColor.RED)
          includeFontPadding = false
          layoutParams =
            FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER_VERTICAL)
        }
      row.addView(tv)
      content.addView(row)
    }
    return ScrollView(context).apply {
      isVerticalScrollBarEnabled = false
      overScrollMode = View.OVER_SCROLL_NEVER
      layoutParams = FrameLayout.LayoutParams(dpToPx(300f).toInt(), dpToPx(360f).toInt())
      addView(content)
    }
  }

  @Composable
  private fun ComposeScrollScene() {
    val scrollState = rememberScrollState()
    Column(Modifier.size(300.dp, 360.dp).verticalScroll(scrollState)) {
      for (i in 0 until 15) {
        Box(Modifier.size(300.dp, 60.dp), contentAlignment = Alignment.CenterStart) {
          BasicText("Item $i", style = TEXT_STYLE)
        }
      }
    }
  }

  private fun buildSwipeToDismissRecyclerView(
    context: Context,
    onDismissed: () -> Unit,
  ): RecyclerView {
    val items = mutableListOf("Row 0", "Row 1", "Row 2")
    val rv =
      RecyclerView(context).apply {
        layoutManager = LinearLayoutManager(context)
        itemAnimator = null
        overScrollMode = View.OVER_SCROLL_NEVER
        layoutParams = FrameLayout.LayoutParams(dpToPx(300f).toInt(), dpToPx(180f).toInt())
      }
    val rvAdapter =
      object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
          val row =
            FrameLayout(parent.context).apply {
              layoutParams = RecyclerView.LayoutParams(MATCH_PARENT, dpToPx(60f).toInt())
            }
          val tv =
            TextView(parent.context).apply {
              textSize = 16f
              setTextColor(AndroidColor.RED)
              includeFontPadding = false
              layoutParams =
                FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER_VERTICAL)
            }
          row.addView(tv)
          return object : RecyclerView.ViewHolder(row) {}
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
          val row = holder.itemView as FrameLayout
          (row.getChildAt(0) as TextView).text = items[position]
        }

        override fun getItemCount() = items.size
      }
    rv.adapter = rvAdapter
    val touchHelper =
      ItemTouchHelper(
        object : ItemTouchHelper.SimpleCallback(0, ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT) {
          override fun onMove(
            recyclerView: RecyclerView,
            viewHolder: RecyclerView.ViewHolder,
            target: RecyclerView.ViewHolder,
          ): Boolean = false

          override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {
            val pos = viewHolder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) {
              items.removeAt(pos)
              rvAdapter.notifyItemRemoved(pos)
              onDismissed()
            }
          }
        }
      )
    touchHelper.attachToRecyclerView(rv)
    return rv
  }

  @OptIn(ExperimentalMaterial3Api::class)
  @Composable
  private fun ComposeSwipeToDismissList(onDismissed: () -> Unit) {
    val items = remember { mutableStateListOf("Row 0", "Row 1", "Row 2") }
    LazyColumn(Modifier.size(300.dp, 180.dp)) {
      items(items, key = { it }) { item ->
        // The callback overload, which lets confirmValueChange dismiss the item synchronously.
        @Suppress("DEPRECATION")
        val dismissState =
          rememberSwipeToDismissBoxState(
            confirmValueChange = { value ->
              if (value != SwipeToDismissBoxValue.Settled) {
                items.remove(item)
                onDismissed()
                true
              } else {
                false
              }
            }
          )
        SwipeToDismissBox(
          state = dismissState,
          backgroundContent = {},
          modifier = Modifier.size(300.dp, 60.dp),
        ) {
          Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
            BasicText(item, style = TEXT_STYLE)
          }
        }
      }
    }
  }

  private fun buildCustomSwipeRowView(context: Context, onCommit: () -> Unit): View {
    val container =
      FrameLayout(context).apply {
        layoutParams = FrameLayout.LayoutParams(dpToPx(300f).toInt(), dpToPx(60f).toInt())
      }
    val row =
      TextView(context).apply {
        text = "Swipe Row"
        textSize = 16f
        setTextColor(AndroidColor.RED)
        includeFontPadding = false
        layoutParams = FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER_VERTICAL)
      }
    val touchSurface =
      FrameLayout(context).apply {
        layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)
        addView(row)
      }
    var downX = 0f
    var dragging = false
    val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    touchSurface.setOnTouchListener { v, event ->
      when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
          downX = event.rawX
          dragging = false
          true
        }
        MotionEvent.ACTION_MOVE -> {
          val dx = event.rawX - downX
          if (!dragging && abs(dx) >= touchSlop) {
            dragging = true
          }
          if (dragging) {
            val adjustedDx = if (dx < 0f) dx + touchSlop else dx - touchSlop
            v.translationX = adjustedDx
          }
          true
        }
        MotionEvent.ACTION_UP -> {
          if (dragging && abs(v.translationX) >= dpToPx(120f)) {
            v.translationX = 0f
            row.text = "Dismissed"
            onCommit()
          } else {
            v.translationX = 0f
          }
          true
        }
        else -> false
      }
    }
    container.addView(touchSurface)
    return container
  }

  @Composable
  private fun ComposeCustomSwipeRow(onCommit: () -> Unit) {
    var offsetX by remember { mutableFloatStateOf(0f) }
    var text by remember { mutableStateOf("Swipe Row") }
    val thresholdPx = dpToPx(120f)
    Box(Modifier.size(300.dp, 60.dp)) {
      Box(
        Modifier.fillMaxSize()
          .offset { IntOffset(offsetX.roundToInt(), 0) }
          .pointerInput(Unit) {
            detectHorizontalDragGestures(
              onDragEnd = {
                if (abs(offsetX) >= thresholdPx) {
                  offsetX = 0f
                  text = "Dismissed"
                  onCommit()
                } else {
                  offsetX = 0f
                }
              },
              onHorizontalDrag = { change, dragAmount ->
                change.consume()
                offsetX += dragAmount
              },
            )
          },
        contentAlignment = Alignment.CenterStart,
      ) {
        BasicText(text, style = TEXT_STYLE)
      }
    }
  }

  private fun dpToPx(dp: Float): Float = dp * activity.resources.displayMetrics.density

  private fun setView(build: (Context) -> View) {
    closeWindows()
    val root = FrameLayout(activity).apply { setBackgroundColor(AndroidColor.WHITE) }
    val view = build(activity)
    root.addView(view, view.layoutParams ?: FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
    activity.setContentView(root)
    settle()
  }

  private fun setCompose(content: @Composable () -> Unit) {
    closeWindows()
    val root =
      ComposeView(activity).apply {
        setContent { Box(Modifier.fillMaxSize().background(Color.White)) { content() } }
      }
    activity.setContentView(root)
    settle()
  }

  private fun showDialog(dialog: Dialog) {
    shownDialogs += dialog
    dialog.show()
    settle()
    assertThat(windowCount()).isEqualTo(2)
  }

  /** Dismisses the dialogs a scene showed and replaces the content, so no window leaks. */
  private fun closeWindows() {
    for (dialog in shownDialogs) dialog.dismiss()
    shownDialogs.clear()
    activity.setContentView(View(activity))
    idle()
  }

  private fun windowCount(): Int = ScreenCapture.capture(decor).state.windows.size

  private fun settle() {
    assertThat(ScreenSettle.settle(decor, ::idle)).isTrue()
  }

  /**
   * Executes [action] and settles the screen. A test that checks only what the app's handlers did
   * ignores the result.
   */
  @CanIgnoreReturnValue
  private fun execute(action: UiAction, clock: TraceClock = combinedClock): ActionExecutionResult {
    val result =
      ActionExecutor.execute(
        root = decor,
        action = action,
        adapters = MaterialAdapters.ALL,
        clock = clock,
        settleHeld = { view ->
          val wasPaused = ShadowChoreographer.isPaused()
          ShadowChoreographer.setPaused(true)
          try {
            ScreenSettle.settleHeld(view, ::idleZero)
          } finally {
            ShadowChoreographer.setPaused(wasPaused)
          }
        },
      )
    // Settles as the trace runner does, moving the window focus after each idle.
    val followed = {
      idle()
      WindowFocus.sync(decor, ::deliverWindowFocus, ::idle)
    }
    assertThat(ScreenSettle.settle(decor, followed)).isTrue()
    return result
  }

  private fun redText(context: Context, value: String): TextView =
    TextView(context).apply {
      text = value
      textSize = 16f
      setTextColor(AndroidColor.RED)
      includeFontPadding = false
    }

  @Composable
  private fun RedText(value: String) {
    BasicText(value, style = TEXT_STYLE)
  }

  /** A clickable "Background" text at the top left, behind the overlay of a scene. */
  private fun background(context: Context, onClick: () -> Unit): View =
    redText(context, "Background").apply {
      setOnClickListener { onClick() }
      layoutParams = FrameLayout.LayoutParams(px(200), px(56), Gravity.TOP or Gravity.START)
    }

  @Composable
  private fun ComposeBackground(onClick: () -> Unit) {
    Box(Modifier.fillMaxSize(), Alignment.TopStart) {
      Box(Modifier.size(200.dp, 56.dp).clickable { onClick() }) { RedText("Background") }
    }
  }

  /** [LINK_TEXT] with a `ClickableSpan` on its last word, "Terms". */
  private fun spanText(context: Context, withMovementMethod: Boolean, onClick: () -> Unit): View =
    redText(context, "").apply {
      val spannable = SpannableString(LINK_TEXT)
      spannable.setSpan(
        object : ClickableSpan() {
          override fun onClick(widget: View) {
            onClick()
          }
        },
        LINK_TEXT.length - "Terms".length,
        LINK_TEXT.length,
        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
      )
      text = spannable
      if (withMovementMethod) movementMethod = LinkMovementMethod.getInstance()
    }

  /** Six rows of a non-clickable "Item i" label and a clickable "Delete". */
  private fun deleteRecycler(context: Context, deletes: MutableList<Int>): RecyclerView =
    RecyclerView(context).apply {
      layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, px(600))
      layoutManager = LinearLayoutManager(context)
      adapter =
        object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
          override fun onCreateViewHolder(
            parent: ViewGroup,
            viewType: Int,
          ): RecyclerView.ViewHolder {
            val row =
              LinearLayout(context).apply {
                layoutParams = RecyclerView.LayoutParams(MATCH_PARENT, px(60))
                addView(redText(context, ""), LinearLayout.LayoutParams(px(200), px(60)))
                addView(redText(context, "Delete"), LinearLayout.LayoutParams(px(100), px(60)))
              }
            return object : RecyclerView.ViewHolder(row) {}
          }

          override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val row = holder.itemView as LinearLayout
            (row.getChildAt(0) as TextView).text = "Item $position"
            row.getChildAt(1).setOnClickListener { deletes += position }
          }

          override fun getItemCount() = 6
        }
    }

  private fun box(widthDp: Int, heightDp: Int) = ViewGroup.LayoutParams(px(widthDp), px(heightDp))

  private fun px(dp: Int): Int = (dp * activity.resources.displayMetrics.density).roundToInt()

  private fun px(dp: Float): Float = dp * activity.resources.displayMetrics.density

  private fun idle() {
    rule.waitForIdle()
  }

  private fun idleZero() {
    TestMainLooper.idleAtCurrentTime(rule.mainClock)
  }

  private fun deliverWindowFocus(root: View, hasFocus: Boolean) {
    Shadow.extract<ShadowViewRootImpl>(root.parent).callWindowFocusChanged(hasFocus)
  }

  private companion object {
    val TEXT_STYLE = TextStyle(color = Color.Red, fontSize = 16.sp)
    const val LINK_TEXT = "By continuing you accept the Terms"

    /** The translucent black of an inline scrim behind a dialog. */
    const val SCRIM = 0x66000000
  }
}
