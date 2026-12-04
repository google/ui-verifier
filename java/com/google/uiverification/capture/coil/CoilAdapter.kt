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

import android.annotation.SuppressLint
import android.content.res.Resources
import android.graphics.drawable.Drawable
import android.net.Uri
import android.widget.ImageView
import coil3.Uri as CoilUri
import coil3.compose.AsyncImagePainter
import coil3.request.ImageRequest
import coil3.util.CoilUtils
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.capture.compose.ComposeCaptureAdapter
import com.google.uiverification.capture.view.ViewCaptureAdapter
import com.google.uiverification.capture.view.ViewNode
import java.io.File

/**
 * Names the source of the images that Coil loads, on both toolkits, from what Coil was asked to
 * load ([ImageRequest.data]), for reports only (`ImageAspect.source`).
 *
 * - **View:** the drawable of an `ImageView` that Coil loaded into is named by the request of
 *   [CoilUtils.result] for that View.
 * - **Compose:** `AsyncImage` lists its [ImageRequest] among the inspectable values of its modifier
 *   element, and `Image(rememberAsyncImagePainter(...))` lists the [AsyncImagePainter], whose input
 *   holds the request.
 *
 * Both read Coil's public API by type; no class name is read. The request's data is named by its
 * type ([describe]). The source is what was requested, also when Coil draws the placeholder or the
 * error image instead. Pass this adapter once among the adapters of `ScreenCapture.capture`; it
 * captures nothing else.
 */
object CoilAdapter : ViewCaptureAdapter, ComposeCaptureAdapter {

  override fun capture(node: ViewNode): List<Aspect> = emptyList()

  override fun imageSource(node: ViewNode, drawable: Drawable): String? {
    val view = node.view
    if (view !is ImageView || drawable !== view.drawable) return null
    val request = CoilUtils.result(view)?.request ?: return null
    return describe(request.data, view.resources)
  }

  override fun imageSource(values: List<Any?>): String? {
    for (value in values) {
      val request =
        when (value) {
          is ImageRequest -> value
          is AsyncImagePainter -> value.input.value.request
          else -> null
        } ?: continue
      return describe(request.data, request.context.resources)
    }
    return null
  }

  /**
   * Names [data], what Coil was asked to load, by its type:
   * - a string with an `http` or `https` scheme as `url:<url>`, one with another scheme as
   *   `uri:<uri>`, and an absolute path as `file:<path>`;
   * - a [Uri] or a Coil `Uri` as `url:<uri>` when its scheme is `http` or `https`, otherwise as
   *   `uri:<uri>` (for example `file:`, `content:`, or `android.resource:`);
   * - a [File] as `file:<path>`;
   * - a resource id as `@<type>/<entry name>`, for example `@drawable/ic_star`, through
   *   [Resources.getResourceTypeName] and [Resources.getResourceEntryName].
   *
   * Anything else, such as a bitmap, a drawable, or bytes, is `null`: it does not say where the
   * image came from.
   */
  fun describe(data: Any?, resources: Resources): String? =
    when (data) {
      is String -> describeString(data)
      is Uri -> describeUri(data.scheme, data.toString())
      is CoilUri -> describeUri(data.scheme, data.toString())
      is File -> "file:${data.path}"
      is Int -> resourceName(data, resources)
      else -> null
    }

  @SuppressLint("UseKtx") // Avoids a core-ktx dependency: compiled into the app under test.
  private fun describeString(data: String): String? {
    val scheme = Uri.parse(data).scheme
    return when {
      scheme != null -> describeUri(scheme, data)
      data.startsWith("/") -> "file:$data"
      else -> null
    }
  }

  private fun describeUri(scheme: String?, uri: String): String =
    if (scheme.equals("http", ignoreCase = true) || scheme.equals("https", ignoreCase = true)) {
      "url:$uri"
    } else {
      "uri:$uri"
    }

  private fun resourceName(id: Int, resources: Resources): String? =
    try {
      "@${resources.getResourceTypeName(id)}/${resources.getResourceEntryName(id)}"
    } catch (e: Resources.NotFoundException) {
      null
    }
}
