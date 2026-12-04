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

import android.content.res.ColorStateList
import android.graphics.Color as AndroidColor
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.painterResource
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.ImageAspect
import com.google.uiverification.aspect.ReportOnly
import com.google.uiverification.testing.TestMainLooper
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Checks that [ImageCandidates] names an image by the listed resources that draw the same, the same
 * way on both toolkits: an `ImageView` with `setImageResource` and `Image(painterResource(...))`.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ReportOnly::class)
class ImageCandidatesTest {

  private lateinit var activity: ComponentActivity

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
  }

  @Test
  fun sameDrawing_isNamedAfterTheResource() {
    val candidates = listOf(R.drawable.ic_heart, R.drawable.ic_star)

    assertSourceOnBothToolkits(R.drawable.ic_star, candidates, "matches @drawable/ic_star")
  }

  @Test
  fun noCandidateDrawsTheSame_noSource() {
    assertSourceOnBothToolkits(R.drawable.ic_heart, listOf(R.drawable.ic_star), null)
  }

  @Test
  fun withoutCandidates_noSource() {
    assertSourceOnBothToolkits(R.drawable.ic_star, emptyList(), null)
  }

  @Test
  fun severalCandidatesDrawTheSame_allAreListed() {
    val candidates = listOf(R.drawable.ic_star_copy, R.drawable.ic_heart, R.drawable.ic_star)

    assertSourceOnBothToolkits(
      R.drawable.ic_star,
      candidates,
      "matches @drawable/ic_star|@drawable/ic_star_copy",
    )
  }

  /** The 48 dp copy draws the same shape but has another intrinsic size, so it is left out. */
  @Test
  fun candidateOfAnotherIntrinsicSize_isLeftOut() {
    val candidates = listOf(R.drawable.ic_star_large, R.drawable.ic_star)

    assertSourceOnBothToolkits(R.drawable.ic_star, candidates, "matches @drawable/ic_star")
  }

  @Test
  fun tintedImage_isNamedByItsShape() {
    val candidates = listOf(R.drawable.ic_heart, R.drawable.ic_star)
    val expected = "matches @drawable/ic_star (tinted)"

    assertThat(viewImage(R.drawable.ic_star, candidates, tinted = true).source).isEqualTo(expected)
    assertThat(composeImage(R.drawable.ic_star, candidates, tinted = true).source)
      .isEqualTo(expected)
  }

  @Test
  fun names_listAtMostFourByDistanceThenName() {
    val matches = listOf(2 to "@drawable/f", 0 to "@drawable/b", 0 to "@drawable/a")

    assertThat(ImageCandidates.names(matches)).isEqualTo("@drawable/a|@drawable/b|@drawable/f")
    assertThat(ImageCandidates.names(('a'..'f').map { 1 to "@drawable/$it" }))
      .isEqualTo("@drawable/a|@drawable/b|@drawable/c|@drawable/d|…+2")
  }

  @Test
  fun candidates_doNotChangeWhatIsCaptured() {
    val plain = viewImage(R.drawable.ic_star, emptyList())
    val named = viewImage(R.drawable.ic_star, listOf(R.drawable.ic_star))

    assertThat(named.copy(source = null)).isEqualTo(plain)
  }

  private fun assertSourceOnBothToolkits(id: Int, candidates: List<Int>, expected: String?) {
    assertThat(viewImage(id, candidates).source).isEqualTo(expected)
    assertThat(composeImage(id, candidates).source).isEqualTo(expected)
  }

  /** Shows the resource [id] in an `ImageView` and captures it with [candidates]. */
  private fun viewImage(id: Int, candidates: List<Int>, tinted: Boolean = false): ImageAspect {
    val image =
      ImageView(activity).apply {
        setImageResource(id)
        if (tinted) imageTintList = ColorStateList.valueOf(AndroidColor.RED)
      }
    val root = FrameLayout(activity).apply { setBackgroundColor(AndroidColor.WHITE) }
    root.addView(
      image,
      FrameLayout.LayoutParams(
        FrameLayout.LayoutParams.WRAP_CONTENT,
        FrameLayout.LayoutParams.WRAP_CONTENT,
      ),
    )
    activity.setContentView(root)
    return capture(root, candidates)
  }

  /**
   * Shows the resource [id] with `Image(painterResource(id))` and captures it with [candidates].
   */
  private fun composeImage(id: Int, candidates: List<Int>, tinted: Boolean = false): ImageAspect {
    val root =
      ComposeView(activity).apply {
        setContent {
          Box(Modifier.fillMaxSize().background(Color.White)) {
            Image(
              painterResource(id),
              null,
              colorFilter = if (tinted) ColorFilter.tint(Color.Red) else null,
            )
          }
        }
      }
    activity.setContentView(root)
    return capture(root, candidates)
  }

  private fun capture(root: View, candidates: List<Int>): ImageAspect {
    check(ScreenSettle.settle(root, TestMainLooper::idle))
    val aspects = ScreenCapture.capture(root, imageCandidates = candidates).aspects
    return aspects.filterIsInstance<ImageAspect>().single()
  }
}
