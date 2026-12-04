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

package com.google.uiverification.capture.glide

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.activity.ComponentActivity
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
import com.bumptech.glide.Glide
import com.bumptech.glide.GlideBuilder
import com.bumptech.glide.RequestBuilder
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import com.bumptech.glide.integration.compose.GlideImage
import com.bumptech.glide.integration.compose.placeholder
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.load.model.GlideUrl
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.target.Target
import com.google.common.truth.Truth.assertThat
import com.google.uiverification.aspect.ImageAspect
import com.google.uiverification.aspect.ReportOnly
import com.google.uiverification.capture.ScreenCapture
import com.google.uiverification.capture.ScreenSettle
import com.google.uiverification.testkit.glide.FakeNetwork
import com.google.uiverification.testkit.glide.GlideIdling
import java.io.File
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Checks that [GlideAdapter] names what Glide was asked to load, the same way on both toolkits: an
 * `ImageView` that Glide loads into and a `GlideImage`, each with a URL, a [Uri], a [File], and a
 * resource id. A bitmap, a load in progress, and a request that replaces the global listener have
 * no source, and a name of an earlier load is never given to another image.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ReportOnly::class, ExperimentalGlideComposeApi::class)
class GlideAdapterTest {

  private lateinit var activity: ComponentActivity
  private lateinit var adapter: GlideAdapter
  private lateinit var file: File
  private val png = FakeNetwork.solidPng(AndroidColor.RED)
  private val network = FakeNetwork(png)

  @Before
  fun setUp() {
    activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    adapter = GlideAdapter(activity.resources)
    GlideIdling.install(activity, GlideBuilder().addGlobalRequestListener(adapter.listener))
    network.register(activity)
    file = File(activity.cacheDir, "photo.png").apply { writeBytes(png) }
  }

  @After
  fun tearDown() {
    network.release()
    Glide.tearDown()
  }

  @Test
  fun url_isNamedOnBothToolkits() {
    assertNamedOnBothToolkits(URL, "url:$URL")
  }

  @Test
  fun uri_isNamedOnBothToolkits() {
    val uri = Uri.fromFile(file)

    assertNamedOnBothToolkits(uri, "uri:$uri")
  }

  @Test
  fun file_isNamedOnBothToolkits() {
    assertNamedOnBothToolkits(file, "file:${file.path}")
  }

  @Test
  fun resourceId_isNamedOnBothToolkits() {
    assertNamedOnBothToolkits(R.drawable.ic_star, "@drawable/ic_star")
  }

  @Test
  fun bitmap_hasNoSource_evenWithThePixelsOfANamedLoad() {
    assertNamedOnBothToolkits(URL, "url:$URL")
    val bitmap = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
    bitmap.eraseColor(AndroidColor.RED)

    assertNamedOnBothToolkits(bitmap, null)
  }

  @Test
  fun loadInProgress_hasNoSource() {
    val view = viewImage(NEVER_URL) { it.placeholder(bluePlaceholder()) }
    val compose = composeImage {
      GlideImage(NEVER_URL, null, SIZE, loading = placeholder(bluePlaceholder())) { noCache(it) }
    }

    assertThat(view.source).isNull()
    assertThat(compose.source).isNull()
  }

  @Test
  fun view_aNewLoadInProgress_doesNotKeepTheNameOfTheLastLoad() {
    val image = ImageView(activity)
    show(FrameLayout(activity).apply { addView(image, 48, 48) })
    noCache(Glide.with(image).load(URL)).into(image)
    assertThat(captureImage(image.rootView).source).isEqualTo("url:$URL")

    noCache(Glide.with(image).load(NEVER_URL)).placeholder(bluePlaceholder()).into(image)

    assertThat(captureImage(image.rootView).source).isNull()
  }

  @Test
  fun failedLoad_namesWhatWasAskedForOnViewOnly() {
    val missing = File(activity.cacheDir, "missing.png")

    val view = viewImage(missing) { it.error(bluePlaceholder()) }
    val compose = composeImage {
      GlideImage(missing, null, SIZE, failure = placeholder(bluePlaceholder())) { noCache(it) }
    }

    assertThat(view.source).isEqualTo("file:${missing.path}")
    assertThat(compose.source).isNull()
  }

  @Test
  fun requestListener_replacesTheGlobalListener_andAddListenerKeepsIt() {
    val other = PassingListener()

    assertThat(viewImage(URL) { it.listener(other) }.source).isNull()
    assertThat(composeImage { GlideImage(URL, null, SIZE) { noCache(it).listener(other) } }.source)
      .isNull()
    assertThat(viewImage(URL) { it.addListener(other) }.source).isEqualTo("url:$URL")
    assertThat(
        composeImage { GlideImage(URL, null, SIZE) { noCache(it).addListener(other) } }.source
      )
      .isEqualTo("url:$URL")
  }

  @Test
  fun withoutTheAdapter_theSourceIsUnknown() {
    assertThat(viewImage(URL, withAdapter = false).source).isNull()
    assertThat(composeImage(withAdapter = false) { GlideImage(URL, null, SIZE) }.source).isNull()
  }

  @Test
  fun describe_namesTheModelByItsType() {
    assertThat(adapter.describe("http://a/b.png")).isEqualTo("url:http://a/b.png")
    assertThat(adapter.describe("file:///sdcard/a.png")).isEqualTo("uri:file:///sdcard/a.png")
    assertThat(adapter.describe("/sdcard/a.png")).isEqualTo("file:/sdcard/a.png")
    assertThat(adapter.describe(Uri.parse("https://a/b.png"))).isEqualTo("url:https://a/b.png")
    assertThat(adapter.describe(Uri.parse("content://media/7"))).isEqualTo("uri:content://media/7")
    assertThat(adapter.describe(GlideUrl("https://a/b.png"))).isEqualTo("url:https://a/b.png")
    assertThat(adapter.describe("relative.png")).isNull()
    assertThat(adapter.describe(0x7f7f7f7f)).isNull()
    assertThat(adapter.describe(ByteArray(1))).isNull()
    assertThat(adapter.describe(null)).isNull()
  }

  private fun assertNamedOnBothToolkits(model: Any, expected: String?) {
    assertThat(viewImage(model).source).isEqualTo(expected)
    assertThat(composeImage { GlideImage(model, null, SIZE) { noCache(it) } }.source)
      .isEqualTo(expected)
  }

  /** Loads [model] with Glide into a 48 px `ImageView` and returns its captured image. */
  private fun viewImage(
    model: Any,
    withAdapter: Boolean = true,
    options: (RequestBuilder<Drawable>) -> RequestBuilder<Drawable> = { it },
  ): ImageAspect {
    val image = ImageView(activity)
    val root = FrameLayout(activity).apply { setBackgroundColor(AndroidColor.WHITE) }
    root.addView(image, FrameLayout.LayoutParams(48, 48))
    show(root)
    options(noCache(Glide.with(image).load(model))).into(image)
    return captureImage(root, withAdapter)
  }

  /** Shows [content] and returns its captured image. */
  private fun composeImage(
    withAdapter: Boolean = true,
    content: @Composable () -> Unit,
  ): ImageAspect {
    val root =
      ComposeView(activity).apply {
        setContent { Box(Modifier.fillMaxSize().background(Color.White)) { content() } }
      }
    show(root)
    return captureImage(root, withAdapter)
  }

  private fun show(root: View) = activity.setContentView(root)

  private fun captureImage(root: View, withAdapter: Boolean = true): ImageAspect {
    check(ScreenSettle.settle(root, { GlideIdling.awaitIdle() }))
    val adapters = if (withAdapter) listOf(adapter) else emptyList()
    return ScreenCapture.capture(root, adapters).aspects.filterIsInstance<ImageAspect>().single()
  }

  private fun bluePlaceholder(): Drawable {
    val bitmap = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
    bitmap.eraseColor(AndroidColor.BLUE)
    return BitmapDrawable(activity.resources, bitmap)
  }

  private fun <T> noCache(request: RequestBuilder<T>): RequestBuilder<T> =
    request.diskCacheStrategy(DiskCacheStrategy.NONE).skipMemoryCache(true)

  /** A listener that lets Glide deliver every result. */
  private class PassingListener : RequestListener<Drawable> {
    override fun onLoadFailed(
      e: GlideException?,
      model: Any?,
      target: Target<Drawable>,
      isFirstResource: Boolean,
    ): Boolean = false

    override fun onResourceReady(
      resource: Drawable,
      model: Any,
      target: Target<Drawable>,
      dataSource: DataSource,
      isFirstResource: Boolean,
    ): Boolean = false
  }

  private companion object {
    const val URL = "https://example.com/photo.png"
    const val NEVER_URL = "https://example.com${FakeNetwork.NEVER}photo.png"
    val SIZE = Modifier.size(24.dp)
  }
}
