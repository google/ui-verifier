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
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import com.bumptech.glide.Glide
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import com.bumptech.glide.integration.compose.GlideImage
import com.bumptech.glide.integration.compose.placeholder
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.testkit.VerifierSeam
import org.robolectric.RuntimeEnvironment

/** The URL that the screens of this file load, from their intent. */
const val EXTRA_URL = "url"

/** The size of the images, in pixels. */
const val IMAGE_PX = 48

/** A blue [IMAGE_PX] square, which the screens show while their image loads. */
fun bluePlaceholder(context: Context): Drawable {
  val bitmap = Bitmap.createBitmap(IMAGE_PX, IMAGE_PX, Bitmap.Config.ARGB_8888)
  bitmap.eraseColor(Color.BLUE)
  return BitmapDrawable(context.resources, bitmap)
}

/** An `ImageView` into which Glide loads the URL of the intent, with [bluePlaceholder]. */
class GlideViewActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val image = ImageView(this)
    val root = FrameLayout(this).apply { setBackgroundColor(Color.WHITE) }
    root.addView(image, FrameLayout.LayoutParams(IMAGE_PX, IMAGE_PX))
    setContentView(root)
    Glide.with(image)
      .load(intent.getStringExtra(EXTRA_URL))
      .placeholder(bluePlaceholder(this))
      .diskCacheStrategy(DiskCacheStrategy.NONE)
      .into(image)
  }
}

/** A `GlideImage` that loads the URL of the intent, with [bluePlaceholder]. */
class GlideComposeActivity : ComponentActivity() {
  @OptIn(ExperimentalGlideComposeApi::class)
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val url = intent.getStringExtra(EXTRA_URL)
    val placeholder = bluePlaceholder(this)
    val root = ComposeView(this)
    root.setContent {
      val size = with(LocalDensity.current) { IMAGE_PX.toDp() }
      Box(Modifier.fillMaxSize().background(ComposeColor.White)) {
        GlideImage(url, null, Modifier.size(size), loading = placeholder(placeholder)) {
          it.diskCacheStrategy(DiskCacheStrategy.NONE)
        }
      }
    }
    setContentView(root)
  }
}

/**
 * Opens [activity] on [url] after [GlideIdling.install] and [FakeNetwork.register]; waits for Glide
 * in [awaitIdle] when [awaitsGlide].
 */
class GlideSeam(
  private val activity: Class<out Activity>,
  private val url: String,
  private val network: FakeNetwork,
  private val awaitsGlide: Boolean,
) : VerifierSeam() {
  override fun seed() {
    val app = RuntimeEnvironment.getApplication()
    GlideIdling.install(app)
    network.register(app)
  }

  override fun launchIntent(context: Context): Intent =
    Intent(context, activity).putExtra(EXTRA_URL, url)

  override fun awaitIdle() {
    if (awaitsGlide) GlideIdling.awaitIdle()
  }

  override fun migrationTargets(activity: Activity): List<View> =
    listOf(activity.findViewById(android.R.id.content))

  override fun profiles(): List<DisplayProfile> = listOf(DisplayProfile.PHONE_COMPACT)
}
