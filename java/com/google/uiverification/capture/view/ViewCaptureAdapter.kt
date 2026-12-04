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

package com.google.uiverification.capture.view

import android.graphics.drawable.Drawable
import com.google.uiverification.aspect.Aspect

/**
 * Captures what a library draws directly on the canvas, which the general View capture cannot see.
 *
 * The general capture reads framework contracts (for example `TextView.getLayout`), so it misses
 * text and images that a widget draws itself in `onDraw`. For widely used libraries, an adapter
 * fills this gap for the library's public entry points, following overview.md R6: it reads the
 * content from the widget's typed public API, and computes where it is drawn with a formula over
 * public values that an experiment has checked against the drawn pixels. It never redraws the
 * widget; for images it names candidate drawables ([imageCandidates]), which the general image
 * capture observes.
 *
 * Adapters live in a package per library, for example `capture.view.material`, so that the View
 * capture (`capture.view`) does not depend on any library; the trace capture uses
 * `MaterialAdapters.ALL` by default. Pass them to [ViewCapture.capture].
 */
fun interface ViewCaptureAdapter {

  /** Returns the aspects that the View of [node] draws on the canvas, or an empty list. */
  fun capture(node: ViewNode): List<Aspect>

  /**
   * Returns whether the library has taken over the hint of the `TextView` of [node], so that the
   * `TextView` does not draw what `TextView.getHint()` returns. The general hint capture
   * ([ViewHintCapture]) then skips the node; the adapter captures what the library draws instead.
   */
  fun ownsHint(node: ViewNode): Boolean = false

  /**
   * Returns the drawables that the widget of [node] may draw itself and that its public API names,
   * for example the icons of a Material `Chip`. The adapter only names them: [ViewImageCapture]
   * observes whether and where each is drawn, as for the drawables that framework contracts name
   * (overview.md P1).
   */
  fun imageCandidates(node: ViewNode): List<Drawable> = emptyList()

  /**
   * Returns where [drawable], which the View of [node] draws as an image, came from, as
   * `ImageAspect.source`, or `null` when the adapter cannot tell. An adapter of an image library
   * returns what the library was asked to load, read from the library's public API. The source is
   * for reports only: the diff never reads it, so a wrong or missing source cannot change a
   * verdict. The first adapter that returns a source names it.
   */
  fun imageSource(node: ViewNode, drawable: Drawable): String? = null

  /**
   * Returns the other drawables that the widget of [node] may draw and that its public API names,
   * for example the thumb icon of a Material switch. [ViewImageCapture] observes them as drawables
   * (`DrawableAspect`), which only pair images of the other screen (docs/image_capture.md,
   * "Drawable tier").
   */
  fun drawableCandidates(node: ViewNode): List<Drawable> = emptyList()
}
