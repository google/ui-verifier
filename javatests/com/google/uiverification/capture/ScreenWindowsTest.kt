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
import android.graphics.Color
import android.graphics.Rect
import android.util.TypedValue
import android.view.ActionMode
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.PopupWindow
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.CaptureWindow
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.testing.RedInk
import com.google.uiverification.testing.TestMainLooper
import kotlin.math.abs
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Checks that a screen is captured with every window it shows: the windows are found in z-order,
 * each with its position on the screen, and the aspects of every window are in screen pixels, where
 * the ink of a hardware rendering of that window is once it is placed on the screen.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenWindowsTest {

  private lateinit var activity: ComponentActivity

  @Before
  fun setUp() {
    val controller = Robolectric.buildActivity(ComponentActivity::class.java)
    // No action bar: its title would be a text of the activity's window.
    controller.get().setTheme(android.R.style.Theme_Material_Light_NoActionBar)
    activity = controller.setup().get()
    show(redTextView("BEHIND"))
  }

  @Test
  fun activityAloneIsOneWindow() {
    val decor = activity.window.decorView

    val windows = ScreenWindows.of(decor)

    assertThat(windows).hasSize(1)
    val window = windows.single()
    assertThat(window.root).isSameInstanceAs(decor)
    assertThat(window.toCaptureWindow())
      .isEqualTo(
        CaptureWindow(
          0,
          PxRect.of(0, 0, decor.width, decor.height),
          WindowManager.LayoutParams.TYPE_BASE_APPLICATION,
          dimBehind = null,
        )
      )
    assertThat(capture().state.windows).containsExactly(window.toCaptureWindow())
  }

  @Test
  fun aViewInsideTheWindowGivesTheSameWindows() {
    val content = activity.findViewById<View>(android.R.id.content)

    assertThat(ScreenWindows.of(content).map { it.toCaptureWindow() })
      .isEqualTo(ScreenWindows.of(activity.window.decorView).map { it.toCaptureWindow() })
  }

  @Test
  fun dialogIsAWindowAboveTheActivity() {
    val dialog = AlertDialog.Builder(activity).setTitle("TITLE").create()
    dialog.show()
    settle()

    val windows = ScreenWindows.of(activity.window.decorView)
    val window = checkNotNull(dialog.window) { "Dialog has no window" }

    assertThat(windows.map { it.root })
      .containsExactly(activity.window.decorView, window.decorView)
      .inOrder()
    val dialogWindow = windows[1].toCaptureWindow()
    assertThat(dialogWindow.index).isEqualTo(1)
    assertThat(dialogWindow.type).isEqualTo(WindowManager.LayoutParams.TYPE_APPLICATION)
    assertThat(window.attributes.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND)
      .isNotEqualTo(0)
    assertThat(dialogWindow.dimBehind).isEqualTo(window.attributes.dimAmount)
    assertThat(dialogWindow.dimBehind).isGreaterThan(0f)

    dialog.dismiss()
    TestMainLooper.idle()

    assertThat(ScreenWindows.of(activity.window.decorView).map { it.root })
      .containsExactly(activity.window.decorView)
  }

  @Test
  fun dialogTextsAreCapturedUnderTheirOwnWindowRoot() {
    val dialog = AlertDialog.Builder(activity).setTitle("TITLE").create()
    dialog.show()
    settle()

    val result = capture()

    assertThat(result.aspectsOf<TextAspect>().map { it.text }).containsExactly("BEHIND", "TITLE")
    assertThat(result.state.windows).hasSize(2)
    val title = result.aspectsOf<TextAspect>().single { it.text == "TITLE" }
    assertThat(title.nodeId.value).startsWith("w1/")
    val windowRoot = result.nodes.single { it.id.value == "w1" }
    assertThat(windowRoot.parentId).isNull()
    assertThat(windowRoot.bounds).isEqualTo(result.state.windows[1].bounds)
    assertThat(result.nodes.map { it.id }).containsNoDuplicates()
    dialog.dismiss()
  }

  @Test
  fun popupIsPlacedWhereItAsked() {
    val popup = PopupWindow(redTextView("POPUP"), px(100), px(50))
    popup.showAtLocation(activity.window.decorView, Gravity.TOP or Gravity.START, px(25), px(150))
    settle()

    val windows = ScreenWindows.of(activity.window.decorView)
    val result = capture()

    assertThat(windows).hasSize(2)
    val popupWindow = windows[1].toCaptureWindow()
    assertThat(popupWindow.type).isEqualTo(WindowManager.LayoutParams.TYPE_APPLICATION_PANEL)
    assertThat(popupWindow.bounds)
      .isEqualTo(PxRect.of(px(25), px(150), px(25) + px(100), px(150) + px(50)))
    assertThat(popupWindow.dimBehind).isNull()
    val text = result.aspectsOf<TextAspect>().single { it.text == "POPUP" }
    assertThat(text.nodeId.value).startsWith("w1/")
    assertThat(text.bounds.left).isAtLeast(popupWindow.bounds.left)
    assertThat(text.bounds.top).isAtLeast(popupWindow.bounds.top)
    popup.dismiss()
  }

  @Test
  fun aspectsOfAMovedWindowAreInScreenPixels() {
    // A dialog placed by its window parameters, as a popup is: Robolectric places a window at the
    // x and y it asks for.
    val dialog = Dialog(activity)
    dialog.setContentView(redTextView("MOVED"))
    val dialogWindow = checkNotNull(dialog.window) { "Dialog has no window" }
    dialogWindow.setGravity(Gravity.TOP or Gravity.START)
    dialogWindow.attributes =
      dialogWindow.attributes.apply {
        x = px(25)
        y = px(150)
      }
    dialog.show()
    settle()

    val windows = ScreenWindows.of(activity.window.decorView)
    val result = capture()

    assertThat(windows).hasSize(2)
    val window = windows[1]
    assertThat(window.root).isSameInstanceAs(dialogWindow.decorView)
    assertThat(window.offsetX).isEqualTo(px(25))
    assertThat(window.offsetY).isEqualTo(px(150))
    // The text is where the ink of the dialog window is, once the window is placed on the screen.
    val ink = redInkBox(dialogWindow, window)
    val text = result.aspectsOf<TextAspect>().single { it.text == "MOVED" }
    assertWithMessage("ink=$ink text=$text")
      .that(abs(ink.bottom - text.lastBaseline))
      .isAtMost(TOLERANCE_PX)
    assertWithMessage("ink=$ink text=$text").that(text.bounds.left).isAtMost(ink.left)
    assertWithMessage("ink=$ink text=$text").that(text.bounds.right).isAtLeast(ink.right)
    assertThat(ink.top).isAtLeast(px(150).toFloat())
    assertThat(ink.left).isAtLeast(px(25).toFloat())
    // The nodes of the window moved with it.
    val windowRoot = result.nodes.single { it.id.value == "w1" }
    assertThat(windowRoot.bounds.left).isEqualTo(px(25).toFloat())
    assertThat(windowRoot.bounds.top).isEqualTo(px(150).toFloat())
    assertThat(windowRoot.bounds).isEqualTo(result.state.windows[1].bounds)
    dialog.dismiss()
  }

  @Test
  fun windowOfAnotherActivityIsNotPartOfTheScreen() {
    val other = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    other.setContentView(TextView(other).apply { text = "OTHER" })
    TestMainLooper.idle()
    assertThat(ScreenWindows.of(other.window.decorView).map { it.root })
      .containsExactly(other.window.decorView)

    assertThat(ScreenWindows.of(activity.window.decorView).map { it.root })
      .containsExactly(activity.window.decorView)
    assertThat(capture().aspectsOf<TextAspect>().map { it.text }).containsExactly("BEHIND")
  }

  @Test
  fun popupOfADialogBelongsToTheScreen() {
    val dialog = AlertDialog.Builder(activity).setTitle("TITLE").create()
    dialog.show()
    TestMainLooper.idle()
    val dialogWindow = checkNotNull(dialog.window) { "Dialog has no window" }
    val popup = PopupWindow(redTextView("POPUP"), px(100), px(50))
    popup.showAtLocation(dialogWindow.decorView, Gravity.TOP or Gravity.START, 0, 0)
    settle()

    assertThat(ScreenWindows.of(activity.window.decorView).map { it.root })
      .containsExactly(
        activity.window.decorView,
        dialogWindow.decorView,
        popup.contentView.rootView,
      )
      .inOrder()
    assertThat(capture().aspectsOf<TextAspect>().map { it.text })
      .containsExactly("BEHIND", "TITLE", "POPUP")
      .inOrder()
    popup.dismiss()
    dialog.dismiss()
  }

  @Test
  fun dismissedPopupIsNoWindow() {
    val popup = PopupWindow(redTextView("POPUP"), px(100), px(50))
    popup.showAtLocation(activity.window.decorView, Gravity.TOP or Gravity.START, 0, 0)
    settle()
    assertThat(ScreenWindows.of(activity.window.decorView)).hasSize(2)

    popup.dismiss()
    TestMainLooper.idle()

    assertThat(ScreenWindows.of(activity.window.decorView)).hasSize(1)
    assertThat(capture().aspectsOf<TextAspect>().map { it.text }).containsExactly("BEHIND")
  }

  @Test
  fun frameworkTextToolbarIsAWindowButIsNotCaptured() {
    val field = EditText(activity).apply { setText("FIELD") }
    show(field)
    field.requestFocus()
    val mode =
      checkNotNull(
        field.startActionMode(toolbarCallback("TOOLBAR ITEM"), ActionMode.TYPE_FLOATING)
      ) {
        "ActionMode failed to start"
      }
    settle()

    val windows = ScreenWindows.of(activity.window.decorView)
    val toolbars = windows.filter { ScreenWindows.isFrameworkTextToolbar(it) }
    // Still a window of the screen, so that touches on it reach it, as on a device.
    assertThat(toolbars).hasSize(1)
    assertThat(toolbars[0].params?.type).isEqualTo(TYPE_ABOVE_SUB_PANEL)
    assertThat(windows[0].root).isSameInstanceAs(activity.window.decorView)
    assertThat(ScreenWindows.isFrameworkTextToolbar(windows[0])).isFalse()

    val result = capture()

    assertThat(result.aspectsOf<TextAspect>().map { it.text }).doesNotContain("TOOLBAR ITEM")
    assertThat(result.aspectsOf<TextAspect>().map { it.text }).contains("FIELD")
    assertThat(result.state.windows.map { it.index })
      .containsExactlyElementsIn(
        windows.filter { !ScreenWindows.isFrameworkTextToolbar(it) }.map { it.index }
      )
    val toolbarPath = "w${toolbars[0].index}"
    assertThat(
        result.nodes.filter {
          it.id.value == toolbarPath || it.id.value.startsWith("$toolbarPath/")
        }
      )
      .isEmpty()

    mode.finish()
    TestMainLooper.idle()
  }

  @Test
  fun appPopupOfTheToolbarWindowTypeIsCaptured() {
    val popup = PopupWindow(redTextView("POPUP"), px(100), px(50))
    popup.windowLayoutType = TYPE_ABOVE_SUB_PANEL
    popup.showAtLocation(activity.window.decorView, Gravity.TOP or Gravity.START, 0, 0)
    settle()

    val windows = ScreenWindows.of(activity.window.decorView)

    assertThat(windows).hasSize(2)
    assertThat(windows[1].params?.type).isEqualTo(TYPE_ABOVE_SUB_PANEL)
    assertThat(ScreenWindows.isFrameworkTextToolbar(windows[1])).isFalse()
    assertThat(capture().aspectsOf<TextAspect>().map { it.text }).containsExactly("BEHIND", "POPUP")
    popup.dismiss()
  }

  /** A floating action mode with one menu item titled [title], anchored on the whole view. */
  private fun toolbarCallback(title: String): ActionMode.Callback =
    object : ActionMode.Callback2() {
      override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
        menu.add(title)
        return true
      }

      override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean = false

      override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean = false

      override fun onDestroyActionMode(mode: ActionMode) {}

      override fun onGetContentRect(mode: ActionMode, view: View, outRect: Rect) {
        outRect.set(0, 0, view.width, view.height)
      }
    }

  /**
   * The box of the red ink of a hardware rendering of [target], in screen pixels: its own pixels
   * moved by the screen offset of [window].
   */
  private fun redInkBox(target: Window, window: ScreenWindow): PxRect {
    val box = RedInk.box(target, minRedness = MIN_REDNESS)
    check(box.left <= box.right) { "no red ink drawn in the window" }
    return box.moved(window.offsetX.toFloat(), window.offsetY.toFloat())
  }

  private fun capture(): CaptureResult = ScreenCapture.capture(activity.window.decorView)

  private fun show(view: View) {
    val root = FrameLayout(activity).apply { setBackgroundColor(Color.WHITE) }
    root.addView(view)
    activity.setContentView(root)
    settle()
  }

  private fun settle() {
    assertThat(ScreenSettle.settle(activity.window.decorView, TestMainLooper::idle)).isTrue()
  }

  private fun redTextView(text: String): TextView =
    TextView(activity).apply {
      this.text = text
      setTextColor(Color.RED)
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
    }

  private fun px(dp: Int): Int = (dp * activity.resources.displayMetrics.density).toInt()

  private companion object {
    /** The hidden `TYPE_APPLICATION_ABOVE_SUB_PANEL` the framework gives its text toolbar. */
    const val TYPE_ABOVE_SUB_PANEL = WindowManager.LayoutParams.FIRST_SUB_WINDOW + 5

    /**
     * Minimum redness for anti-aliased glyph strokes in a dialog or popup window, lower than
     * [RedInk.MIN_REDNESS] so thin edge strokes still count.
     */
    const val MIN_REDNESS = 60

    /** One pixel. */
    const val TOLERANCE_PX = 1f
  }
}
