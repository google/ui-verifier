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

package com.google.uiverification.capture.coil

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.ImageLoader
import coil3.asImage
import coil3.compose.AsyncImage
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import coil3.request.target
import coil3.test.FakeImageLoaderEngine
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.ImageAspect
import com.google.uiverification.aspect.ReportOnly
import com.google.uiverification.capture.ScreenCapture
import com.google.uiverification.capture.ScreenSettle
import com.google.uiverification.testing.TestMainLooper
import java.io.File
import kotlinx.coroutines.Dispatchers
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Checks that [CoilAdapter] names what Coil was asked to load, the same way on both toolkits: an
 * `ImageView` that Coil loads into, `AsyncImage`, and `Image(rememberAsyncImagePainter(...))`, each
 * with a URL, a [Uri], a [File], and a resource id. A fake engine gives every request the same red
 * bitmap, so the image is drawn whatever the data.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ReportOnly::class)
class CoilAdapterTest {

  private lateinit var activity: ComponentActivity
  private lateinit var loader: ImageLoader

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    val bitmap =
      Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888).apply { eraseColor(AndroidColor.RED) }
    val engine =
      FakeImageLoaderEngine.Builder()
        .default(BitmapDrawable(activity.resources, bitmap).asImage())
        .build()
    loader =
      ImageLoader.Builder(activity)
        .components { add(engine) }
        .coroutineContext(Dispatchers.Unconfined)
        .build()
  }

  @Test
  fun url_isNamedOnBothToolkits() {
    assertNamedOnBothToolkits(URL, "url:$URL")
  }

  @Test
  fun uri_isNamedOnBothToolkits() {
    val uri = Uri.parse("content://media/external/images/7")

    assertNamedOnBothToolkits(uri, "uri:content://media/external/images/7")
  }

  @Test
  fun file_isNamedOnBothToolkits() {
    assertNamedOnBothToolkits(File("/data/photos/a.png"), "file:/data/photos/a.png")
  }

  @Test
  fun resourceId_isNamedOnBothToolkits() {
    assertNamedOnBothToolkits(R.drawable.ic_star, "@drawable/ic_star")
  }

  @Test
  fun withoutTheAdapter_theSourceIsUnknown() {
    assertThat(viewImage(URL, adapter = false).source).isNull()
    assertThat(composeImage(adapter = false) { AsyncImage(URL, null, loader, SIZE) }.source)
      .isNull()
  }

  @Test
  fun describe_namesTheDataByItsType() {
    val resources = activity.resources

    assertThat(CoilAdapter.describe("http://a/b.png", resources)).isEqualTo("url:http://a/b.png")
    assertThat(CoilAdapter.describe("file:///sdcard/a.png", resources))
      .isEqualTo("uri:file:///sdcard/a.png")
    assertThat(CoilAdapter.describe("/sdcard/a.png", resources)).isEqualTo("file:/sdcard/a.png")
    assertThat(CoilAdapter.describe(Uri.parse("https://a/b.png"), resources))
      .isEqualTo("url:https://a/b.png")
    assertThat(CoilAdapter.describe(Uri.parse("android.resource://p/drawable/x"), resources))
      .isEqualTo("uri:android.resource://p/drawable/x")
    assertThat(CoilAdapter.describe("relative.png", resources)).isNull()
    assertThat(CoilAdapter.describe(0x7f7f7f7f, resources)).isNull()
    assertThat(CoilAdapter.describe(ByteArray(1), resources)).isNull()
    assertThat(CoilAdapter.describe(null, resources)).isNull()
  }

  private fun assertNamedOnBothToolkits(data: Any, expected: String) {
    assertThat(viewImage(data).source).isEqualTo(expected)
    assertThat(composeImage { AsyncImage(data, null, loader, SIZE) }.source).isEqualTo(expected)
    assertThat(composeImage { Image(rememberAsyncImagePainter(data, loader), null, SIZE) }.source)
      .isEqualTo(expected)
  }

  /** Loads [data] with Coil into a 24 dp `ImageView` and returns its captured image. */
  private fun viewImage(data: Any, adapter: Boolean = true): ImageAspect {
    val image = ImageView(activity)
    val root = FrameLayout(activity).apply { setBackgroundColor(AndroidColor.WHITE) }
    root.addView(image, FrameLayout.LayoutParams(48, 48))
    activity.setContentView(root)
    loader.enqueue(ImageRequest.Builder(activity).data(data).target(image).build())
    return capture(root, adapter)
  }

  /** Shows [content] and returns its captured image. */
  private fun composeImage(adapter: Boolean = true, content: @Composable () -> Unit): ImageAspect {
    val root =
      ComposeView(activity).apply {
        setContent { Box(Modifier.fillMaxSize().background(Color.White)) { content() } }
      }
    activity.setContentView(root)
    return capture(root, adapter)
  }

  private fun capture(root: View, adapter: Boolean): ImageAspect {
    check(ScreenSettle.settle(root, TestMainLooper::idle))
    val adapters = if (adapter) listOf(CoilAdapter) else emptyList()
    return ScreenCapture.capture(root, adapters).aspects.filterIsInstance<ImageAspect>().single()
  }

  private companion object {
    const val URL = "https://example.com/avatar.png"
    val SIZE = Modifier.size(24.dp)
  }
}
