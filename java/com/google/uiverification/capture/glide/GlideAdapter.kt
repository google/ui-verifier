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

import android.annotation.SuppressLint
import android.content.res.Resources
import android.graphics.drawable.Drawable
import android.net.Uri
import android.view.View
import android.widget.ImageView
import androidx.compose.runtime.State
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.load.model.GlideUrl
import com.bumptech.glide.request.Request
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.target.Target
import com.bumptech.glide.request.target.ViewTarget
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.capture.compose.ComposeCaptureAdapter
import com.google.uiverification.capture.view.ViewCaptureAdapter
import com.google.uiverification.capture.view.ViewNode
import java.io.File
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * Names the source of the images that Glide loads, on both toolkits, from what Glide was asked to
 * load (the model), for reports only (`ImageAspect.source`).
 *
 * Neither toolkit shows the model: Glide's `Request` does not expose it, and the painter of
 * `GlideImage` is internal. Glide does hand it to a global [RequestListener], with the resource it
 * delivered and the target, so the app's test setup registers [listener] with
 * `GlideBuilder.addGlobalRequestListener` (for example through `GlideIdling.install` of the test
 * kit), and the adapter records what each load delivered:
 * - **View:** an `ImageView`'s drawable is named by the model of the load that delivered that very
 *   drawable; otherwise by the last load whose [ViewTarget] ([ViewTarget.getView]) is the View, as
 *   long as that load's request is not cleared, which names an error image, or a resource that a
 *   transition wraps, by the model that was asked for.
 * - **Compose:** `GlideImage` puts the drawable it shows in the semantics of its image node, as a
 *   [State] of a [Drawable]. The capture passes the node's semantics values
 *   ([ComposeCaptureAdapter.imageSource]), and the drawable is matched, by identity, against the
 *   resources that loads delivered.
 *
 * Both read Glide's public API and public types; no class name, key name, or reflection. The model
 * is named by its type ([describe]). There is no source while a load is in progress, since Glide
 * calls the listener only when a load ends; in Compose there is none for an error image either. An
 * app request that sets its listeners with `RequestBuilder.listener` replaces the global one, so
 * its images have no source; `RequestBuilder.addListener` keeps it. Pass the adapter once among the
 * adapters of `ScreenCapture.capture`; it captures nothing else.
 *
 * @param resources the app's resources, which name a resource id model.
 */
class GlideAdapter(private val resources: Resources) : ViewCaptureAdapter, ComposeCaptureAdapter {

  // Weak keys, so that the adapter does not keep what Glide releases. Drawables and Bitmaps do not
  // override equals, so their keys compare by identity.
  private val modelByResource = WeakHashMap<Any, Any>()
  private val loadByView = WeakHashMap<View, Load>()

  /**
   * A load that ended on a View. The request is held weakly: a Glide request holds its target,
   * which holds the View, and a value of a [WeakHashMap] that holds its own key keeps the entry,
   * and so the View and its activity, for as long as the adapter lives. The View itself holds its
   * current request ([ViewTarget.getRequest]), so a weak reference loses only a request that the
   * View no longer has.
   */
  private class Load(val model: Any, request: Request?) {
    private val request = request?.let { WeakReference(it) }

    /** Whether the request of this load is still there and not cleared. */
    val isActive: Boolean
      get() = request?.get()?.isCleared == false
  }

  /** The listener to register with `GlideBuilder.addGlobalRequestListener`. */
  // RequestBuilder.into(ImageView) still instantiates ImageViewTarget, a subclass of ViewTarget.
  @Suppress("DEPRECATION")
  val listener: RequestListener<Any> =
    object : RequestListener<Any> {
      override fun onResourceReady(
        resource: Any,
        model: Any,
        target: Target<Any>,
        dataSource: DataSource,
        isFirstResource: Boolean,
      ): Boolean {
        synchronized(this@GlideAdapter) {
          modelByResource[resource] = model
          if (target is ViewTarget<*, *>) loadByView[target.view] = Load(model, target.request)
        }
        return false
      }

      override fun onLoadFailed(
        e: GlideException?,
        model: Any?,
        target: Target<Any>,
        isFirstResource: Boolean,
      ): Boolean {
        if (model != null && target is ViewTarget<*, *>) {
          synchronized(this@GlideAdapter) { loadByView[target.view] = Load(model, target.request) }
        }
        return false
      }
    }

  override fun capture(node: ViewNode): List<Aspect> = emptyList()

  override fun imageSource(node: ViewNode, drawable: Drawable): String? {
    val view = node.view
    if (view !is ImageView || drawable !== view.drawable) return null
    val model =
      synchronized(this) {
        modelByResource[drawable] ?: loadByView[view]?.takeIf { it.isActive }?.model
      }
    return describe(model)
  }

  override fun readsModifierValues(): Boolean = false

  override fun imageSource(values: List<Any?>): String? = null

  override fun imageSource(values: List<Any?>, semanticsValues: List<Any?>): String? {
    for (value in semanticsValues) {
      val drawable = (value as? State<*>)?.value as? Drawable ?: continue
      val model = synchronized(this) { modelByResource[drawable] } ?: continue
      return describe(model)
    }
    return null
  }

  /**
   * Names [model], what Glide was asked to load, by its type, as `CoilAdapter.describe` does:
   * - a string with an `http` or `https` scheme as `url:<url>`, one with another scheme as
   *   `uri:<uri>`, and an absolute path as `file:<path>`;
   * - a [Uri] or a [GlideUrl] as `url:<uri>` when its scheme is `http` or `https`, otherwise as
   *   `uri:<uri>`;
   * - a [File] as `file:<path>`;
   * - a resource id as `@<type>/<entry name>`, for example `@drawable/ic_star`.
   *
   * Anything else, such as a bitmap, a drawable, or bytes, is `null`: it does not say where the
   * image came from.
   */
  fun describe(model: Any?): String? =
    when (model) {
      is String -> describeString(model)
      is Uri -> describeUri(model.scheme, model.toString())
      is GlideUrl -> model.toStringUrl().let { describeUri(Uri.parse(it).scheme, it) }
      is File -> "file:${model.path}"
      is Int -> resourceName(model)
      else -> null
    }

  @SuppressLint("UseKtx") // Avoids a core-ktx dependency: compiled into the app under test.
  private fun describeString(model: String): String? {
    val scheme = Uri.parse(model).scheme
    return when {
      scheme != null -> describeUri(scheme, model)
      model.startsWith("/") -> "file:$model"
      else -> null
    }
  }

  private fun describeUri(scheme: String?, uri: String): String =
    if (scheme.equals("http", ignoreCase = true) || scheme.equals("https", ignoreCase = true)) {
      "url:$uri"
    } else {
      "uri:$uri"
    }

  private fun resourceName(id: Int): String? =
    try {
      "@${resources.getResourceTypeName(id)}/${resources.getResourceEntryName(id)}"
    } catch (e: Resources.NotFoundException) {
      null
    }
}
