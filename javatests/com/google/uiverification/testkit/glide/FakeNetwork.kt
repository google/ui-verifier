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

import android.content.Context
import android.graphics.Bitmap
import com.bumptech.glide.Glide
import com.bumptech.glide.Priority
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.Options
import com.bumptech.glide.load.data.DataFetcher
import com.bumptech.glide.load.model.GlideUrl
import com.bumptech.glide.load.model.ModelLoader
import com.bumptech.glide.load.model.ModelLoaderFactory
import com.bumptech.glide.load.model.MultiModelLoaderFactory
import com.bumptech.glide.signature.ObjectKey
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * A network for Glide in tests: every [GlideUrl] (Glide makes one of an `http` or `https` string or
 * URI) is served [bytes] from memory, on Glide's thread. A URL with [SLOW] in its path is served
 * after [SLOW_MILLIS]; one with [HELD] is served only after [release], and keeps Glide's thread
 * until then; one with [NEVER] is never served, and keeps no thread, as a request that waits for a
 * server.
 */
class FakeNetwork(private val bytes: ByteArray) : ModelLoaderFactory<GlideUrl, InputStream> {

  private val held = CountDownLatch(1)

  /** Puts this network in front of Glide's own loaders for URLs. Call it after `Glide.init`. */
  fun register(context: Context) {
    Glide.get(context).registry.prepend(GlideUrl::class.java, InputStream::class.java, this)
  }

  /** Serves the URLs with [HELD]. */
  fun release() = held.countDown()

  override fun build(multiFactory: MultiModelLoaderFactory): ModelLoader<GlideUrl, InputStream> =
    object : ModelLoader<GlideUrl, InputStream> {
      override fun buildLoadData(
        model: GlideUrl,
        width: Int,
        height: Int,
        options: Options,
      ): ModelLoader.LoadData<InputStream> = ModelLoader.LoadData(ObjectKey(model), Fetcher(model))

      override fun handles(model: GlideUrl): Boolean = true
    }

  override fun teardown() {}

  private inner class Fetcher(private val url: GlideUrl) : DataFetcher<InputStream> {
    override fun loadData(priority: Priority, callback: DataFetcher.DataCallback<in InputStream>) {
      val text = url.toStringUrl()
      if (NEVER in text) return
      if (SLOW in text) Thread.sleep(SLOW_MILLIS)
      if (HELD in text) held.await(HELD_MAX_SECONDS, TimeUnit.SECONDS)
      callback.onDataReady(ByteArrayInputStream(bytes))
    }

    override fun cleanup() {}

    override fun cancel() {}

    override fun getDataClass(): Class<InputStream> = InputStream::class.java

    override fun getDataSource(): DataSource = DataSource.REMOTE
  }

  companion object {
    const val SLOW = "/slow/"
    const val HELD = "/held/"
    const val NEVER = "/never/"
    const val SLOW_MILLIS = 300L
    private const val HELD_MAX_SECONDS = 30L

    /** The PNG bytes of a [size] by [size] bitmap filled with [color]. */
    fun solidPng(color: Int, size: Int = 48): ByteArray {
      val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
      bitmap.eraseColor(color)
      val out = ByteArrayOutputStream()
      bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
      return out.toByteArray()
    }
  }
}
