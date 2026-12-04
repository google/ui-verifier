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

package com.google.uiverification.capture.compose

/**
 * Tells where the images of a library's composables came from, which their pixels cannot tell, as
 * `ViewCaptureAdapter.imageSource` does for Views.
 *
 * Adapters live in a package per library, so that the general capture does not depend on any
 * library. An adapter for a library with both toolkits implements both interfaces and is passed
 * once among the View adapters of `ScreenCapture.capture`, which hands the ones that implement this
 * interface to [ComposeImageCapture].
 */
fun interface ComposeCaptureAdapter {

  /**
   * Returns where an image came from, as `ImageAspect.source`, or `null` when the adapter cannot
   * tell.
   *
   * [values] are the inspectable values (`InspectableValue.inspectableElements`) of the modifier
   * element that created the image's node, for example the `Painter` of `Image` or the request of
   * an image library's composable. An adapter reads them by their public types, never by a name.
   * The source is for reports only: the diff never reads it. The first adapter that returns a
   * source names it.
   */
  fun imageSource(values: List<Any?>): String?

  /**
   * Whether this adapter inspects modifier element values ([imageSource] `values`), rather than
   * only the node's semantics properties (`semanticsValues`). Returning `false` avoids inspecting
   * modifier elements when only semantics-based adapters (such as Glide's) are installed.
   */
  fun readsModifierValues(): Boolean = true

  /**
   * Returns where an image came from, as [imageSource] with [values] does, which it calls by
   * default. [semanticsValues] are the values of the semantics properties set on the image's node
   * (its unmerged semantics configuration), for an image library that puts what it shows there
   * rather than in its modifier element. An adapter reads them by their public types, never by the
   * name of their key.
   */
  fun imageSource(values: List<Any?>, semanticsValues: List<Any?>): String? = imageSource(values)
}
