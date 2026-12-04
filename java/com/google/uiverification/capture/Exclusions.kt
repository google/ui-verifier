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

import android.view.View
import com.google.uiverification.marker.Skip

/**
 * A View class that the project declares not to verify, or to verify only in part ([skip]), on both
 * screens: every View of this class or of a subclass, with its descendants.
 *
 * The name is matched exactly against the View's class and each of its superclasses
 * (`Class.getName`), so `android.webkit.WebView` covers an app's `class ArticleWebView :
 * WebView()`; no pattern, so that an entry cannot cover more than the classes it names. This is the
 * one place where the oracle reads a class name (overview.md R4, "Exception: declared exclusions"):
 * the project names the classes, the oracle never infers what a node is from them.
 *
 * @property className the fully qualified class name, as `Class.getName` gives it (`$` for nested
 *   classes).
 * @property skip what is skipped; by default everything, and the View's subtree is not captured.
 */
data class ExcludedClass(val className: String, val skip: Skip = Skip.ALL) {
  init {
    require(className.isNotBlank()) { "An excluded class needs a name" }
    require(!skip.isEmpty) { "An excluded class must skip at least one category" }
  }
}

/**
 * The declared exclusions of a capture: which View classes are not verified ([ExcludedClass]).
 * Composables and Views can also be marked one by one with `verifierSkip` (the marker artifact).
 *
 * **Excluded by default** ([DEFAULT_CLASSES]): `android.webkit.WebView`,
 * `com.google.android.gms.maps.MapView`, `android.view.SurfaceView`, `android.view.TextureView`,
 * `androidx.camera.view.PreviewView`, `com.google.android.gms.ads.AdView`, and
 * `com.google.android.gms.ads.BaseAdView`, each with its subclasses. They draw web pages, maps,
 * video, camera frames, and ads on their own surface or canvas, where the capture reads nothing,
 * and Compose has no equivalent of its own: the idiomatic migration embeds the same View
 * (`AndroidView`). What happens to them (docs/diff.md, "Declared exclusions"):
 * - Capture: the View is recorded as an `ExcludedRegionAspect` with its bounds; with [Skip.ALL],
 *   its subtree is not captured. Other [Skip] categories capture as usual.
 * - Diff: the region is honored only where both screens declare overlapping regions (symmetric),
 *   and only for the categories both declare; it is then neither matched nor unmatched. The two
 *   regions' rectangles are compared unless both skip [Skip.FRAME]. A region declared on one screen
 *   only is compared as usual and reported as a warning.
 * - Migration gate: an embedded View declared excluded, by this list or by a marker, is allowed,
 *   whatever its [Skip].
 * - Report: every declared region, paired or not, is listed above the findings.
 * - Strict mode (`strict = true` on the capture, the diff, and the gate, for automated grading
 *   where markers must not count): every declaration, this list included, is ignored and listed as
 *   a violation; everything is captured and checked.
 *
 * The test passes the list to every capture of both screens; it defaults to [DEFAULT_CLASSES]. To
 * add a class, pass `Exclusions.DEFAULT_CLASSES + ExcludedClass("com.example.Chart")`; to replace
 * the list, pass another list. In an evaluation the harness owns the list, outside what a candidate
 * edits.
 */
object Exclusions {

  /** The classes excluded by default, with everything skipped; see [Exclusions]. */
  val DEFAULT_CLASSES: List<ExcludedClass> =
    listOf(
      ExcludedClass("android.webkit.WebView"),
      ExcludedClass("com.google.android.gms.maps.MapView"),
      ExcludedClass("android.view.SurfaceView"),
      ExcludedClass("android.view.TextureView"),
      ExcludedClass("androidx.camera.view.PreviewView"),
      ExcludedClass("com.google.android.gms.ads.AdView"),
      // The superclass of AdView, so that AdManagerAdView is covered too.
      ExcludedClass("com.google.android.gms.ads.BaseAdView"),
    )

  /**
   * Returns the entry of [classes] that names the class of [view] or its nearest superclass that
   * one names, or `null` if none does. Reads `Class.getName` and `Class.getSuperclass` only.
   */
  internal fun match(view: View, classes: List<ExcludedClass>): ExcludedClass? {
    if (classes.isEmpty()) return null
    var type: Class<*>? = view.javaClass
    while (type != null) {
      for (entry in classes) {
        if (entry.className == type.name) return entry
      }
      type = type.superclass
    }
    return null
  }
}
