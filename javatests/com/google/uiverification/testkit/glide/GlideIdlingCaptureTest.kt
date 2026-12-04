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

package com.google.uiverification.testkit.glide

import android.app.Activity
import android.graphics.Color
import android.os.Looper
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.bumptech.glide.Glide
import com.bumptech.glide.GlideBuilder
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.aspect.ImageAspect
import com.google.uiverification.aspect.ImageFingerprint
import com.google.uiverification.capture.ScreenCapture
import com.google.uiverification.capture.ScreenSettle
import com.google.uiverification.testkit.VerifierCapture
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

/**
 * Checks [GlideIdling]: with it in the seam's `awaitIdle`, an image that Glide loads slower than
 * the settle is captured loaded, on an `ImageView` and in a `GlideImage`; without it the capture
 * does not wait, and the placeholder is captured. It fails, rather than returning, when a load does
 * not finish or when Glide's executors are not the ones it counts.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GlideIdlingCaptureTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
  @get:Rule val folder = TemporaryFolder()

  private val network = FakeNetwork(FakeNetwork.solidPng(Color.RED, IMAGE_PX))

  @After
  fun tearDown() {
    network.release()
    Glide.tearDown()
  }

  @Test
  fun view_slowLoad_isCapturedLoaded() {
    assertThat(capture(GlideViewActivity::class.java, SLOW_URL, awaitsGlide = true)).isEqualTo(RED)
  }

  @Test
  fun compose_slowLoad_isCapturedLoaded() {
    assertThat(capture(GlideComposeActivity::class.java, SLOW_URL, awaitsGlide = true))
      .isEqualTo(RED)
  }

  @Test
  fun view_withoutTheHelper_aLoadInProgressIsCapturedAsThePlaceholder() {
    assertThat(capture(GlideViewActivity::class.java, HELD_URL, awaitsGlide = false))
      .isEqualTo(BLUE)
  }

  @Test
  fun compose_withoutTheHelper_aLoadInProgressIsCapturedAsThePlaceholder() {
    assertThat(capture(GlideComposeActivity::class.java, HELD_URL, awaitsGlide = false))
      .isEqualTo(BLUE)
  }

  @Test
  fun moreLoadsThanThreads_areQueuedAndAllCapturedLoaded() {
    val activity = rule.activity
    GlideIdling.install(activity)
    network.register(activity)
    val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    for (index in 0 until 8) {
      val image = ImageView(activity)
      root.addView(image, IMAGE_PX, IMAGE_PX)
      Glide.with(image)
        .load("$SLOW_URL?index=$index")
        .placeholder(bluePlaceholder(activity))
        .diskCacheStrategy(DiskCacheStrategy.NONE)
        .into(image)
    }
    activity.setContentView(root)

    check(ScreenSettle.settle(root, { GlideIdling.awaitIdle() }))

    val images = ScreenCapture.capture(root).aspects.filterIsInstance<ImageAspect>()
    assertThat(images.map { it.fingerprint }).containsExactlyElementsIn(List(8) { RED })
  }

  @Test
  fun aLoadThatDoesNotFinish_failsAfterTheTimeout() {
    val activity = rule.activity
    GlideIdling.install(activity)
    network.register(activity)
    val image = ImageView(activity)
    activity.setContentView(FrameLayout(activity).apply { addView(image, IMAGE_PX, IMAGE_PX) })
    Glide.with(image).load(HELD_URL).diskCacheStrategy(DiskCacheStrategy.NONE).into(image)

    val error =
      assertThrows(IllegalStateException::class.java) { GlideIdling.awaitIdle(timeoutMillis = 300) }

    assertThat(error)
      .hasMessageThat()
      .matches("Glide still runs \\d+ task\\(s\\) after 300 ms; a load does not finish\\.")
  }

  @Test
  fun glideInitializedAfterInstall_fails() {
    val activity = rule.activity
    GlideIdling.install(activity)
    Glide.init(activity, GlideBuilder())

    val error = assertThrows(IllegalStateException::class.java) { GlideIdling.awaitIdle() }

    assertThat(error).hasMessageThat().contains("initialized after GlideIdling.install")
  }

  @Test
  fun glideTornDownAfterInstall_fails() {
    GlideIdling.install(rule.activity)
    Glide.tearDown()

    assertThrows(IllegalStateException::class.java) { GlideIdling.awaitIdle() }
  }

  @Test
  fun noLoad_returnsAtOnce() {
    GlideIdling.install(rule.activity)

    GlideIdling.awaitIdle(timeoutMillis = 300)

    assertThat(shadowOf(Looper.getMainLooper()).isIdle).isTrue()
  }

  /** Captures [activity] on [url] and returns the fingerprint of its only image. */
  private fun capture(
    activity: Class<out Activity>,
    url: String,
    awaitsGlide: Boolean,
  ): ImageFingerprint {
    val seam = GlideSeam(activity, url, network, awaitsGlide)
    val captures = VerifierCapture(rule).capture(seam, folder.root)
    val screen = captures.getValue(DisplayProfile.PHONE_COMPACT).screen
    return screen.aspectsOf<ImageAspect>().single().fingerprint
  }

  private companion object {
    const val SLOW_URL = "https://example.com/slow/photo.png"
    const val HELD_URL = "https://example.com/held/photo.png"
    val RED = solid(Color.RED)
    val BLUE = solid(Color.BLUE)

    fun solid(color: Int): ImageFingerprint = ImageFingerprint.of(IntArray(16) { color }, 4, 4)
  }
}
