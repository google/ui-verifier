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

import android.app.Dialog
import android.graphics.Color
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.PopupWindow
import androidx.activity.ComponentActivity
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Checks that a screenshot ([Screenshots.render]) shows every window of the screen at its screen
 * position, dims what a dimming window covers, and leaves the settled screen as it was.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenshotsTest {

  private lateinit var activity: ComponentActivity

  @Before
  fun setUp() {
    val controller = Robolectric.buildActivity(ComponentActivity::class.java)
    controller.get().setTheme(android.R.style.Theme_Material_Light_NoActionBar)
    activity = controller.setup().get()
    activity.setContentView(FrameLayout(activity).apply { setBackgroundColor(Color.WHITE) })
    settle()
  }

  @Test
  fun activityAloneIsTheDisplayInItsColors() {
    val shot = checkNotNull(Screenshots.render(activity.window.decorView))

    val metrics = activity.resources.displayMetrics
    assertThat(shot.width).isEqualTo(metrics.widthPixels)
    assertThat(shot.height).isEqualTo(metrics.heightPixels)
    assertThat(shot.getPixel(shot.width / 2, shot.height / 2)).isEqualTo(Color.WHITE)
    shot.recycle()
  }

  @Test
  fun popupIsDrawnAtItsScreenPosition() {
    val content = View(activity).apply { setBackgroundColor(Color.BLUE) }
    val popup = PopupWindow(content, px(100), px(50))
    popup.showAtLocation(activity.window.decorView, Gravity.TOP or Gravity.START, px(25), px(150))
    settle()

    val shot = checkNotNull(Screenshots.render(activity.window.decorView))

    assertThat(shot.getPixel(px(25) + px(50), px(150) + px(25))).isEqualTo(Color.BLUE)
    assertThat(shot.getPixel(px(25) + px(1), px(150) + px(1))).isEqualTo(Color.BLUE)
    // Just outside the popup: the activity's window.
    assertThat(shot.getPixel(px(25) - px(2), px(150) + px(25))).isEqualTo(Color.WHITE)
    assertThat(shot.getPixel(px(25) + px(50), px(150) + px(52))).isEqualTo(Color.WHITE)
    shot.recycle()
    popup.dismiss()
  }

  @Test
  fun dimmingDialogDarkensTheWindowsBelowIt() {
    val dialog = Dialog(activity)
    dialog.setContentView(View(activity).apply { setBackgroundColor(Color.GREEN) })
    val window = checkNotNull(dialog.window)
    window.setGravity(Gravity.TOP or Gravity.START)
    window.setBackgroundDrawable(null)
    window.setLayout(px(100), px(100))
    window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
    window.setDimAmount(0.5f)
    window.attributes =
      window.attributes.apply {
        x = px(10)
        y = px(10)
      }
    dialog.show()
    settle()

    val shot = checkNotNull(Screenshots.render(activity.window.decorView))

    // The activity's white, half covered by black.
    val dimmed = shot.getPixel(shot.width - px(20), shot.height - px(20))
    assertThat(Color.red(dimmed)).isAtLeast(126)
    assertThat(Color.red(dimmed)).isAtMost(129)
    assertThat(Color.green(dimmed)).isEqualTo(Color.red(dimmed))
    assertThat(Color.blue(dimmed)).isEqualTo(Color.red(dimmed))
    // The dialog itself is not dimmed.
    val inDialog = shot.getPixel(px(10) + px(50), px(10) + px(50))
    assertThat(inDialog).isEqualTo(Color.GREEN)
    shot.recycle()
    dialog.dismiss()
  }

  @Test
  fun screenshotOfASettledScreenLeavesNothingPending() {
    activity.setContentView(
      FrameLayout(activity).apply {
        setBackgroundColor(Color.WHITE)
        addView(View(activity).apply { setBackgroundColor(Color.RED) }, px(40), px(40))
      }
    )
    settle()
    val decor = activity.window.decorView

    val first = checkNotNull(Screenshots.render(decor))
    val second = checkNotNull(Screenshots.render(decor))

    assertThat(decor.isDirty).isFalse()
    assertThat(decor.isLayoutRequested).isFalse()
    assertThat(first.sameAs(second)).isTrue()
    first.recycle()
    second.recycle()
  }

  @Test
  fun fileNameKeepsSafeCharactersOnly() {
    assertThat(Screenshots.fileName("type_query-2.b")).isEqualTo("type_query-2.b")
    assertThat(Screenshots.fileName("open / close: é")).isEqualTo("open___close___")
    assertThat(Screenshots.fileName("")).isEqualTo("_")
    assertThat(Screenshots.fileName("..")).isEqualTo("_")
  }

  private fun settle() {
    assertThat(ScreenSettle.settle(activity.window.decorView, ::idle)).isTrue()
  }

  private fun px(dp: Int): Int = (dp * activity.resources.displayMetrics.density).toInt()

  private fun idle() = shadowOf(Looper.getMainLooper()).idle()
}
