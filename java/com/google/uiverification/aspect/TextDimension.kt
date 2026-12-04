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

package com.google.uiverification.aspect

/**
 * A dimension of an aspect that shows text, other than its characters, which every such aspect
 * reports.
 *
 * Capture uses it to declare the dimensions that it does not observe by design for one aspect
 * ([TextAspect.unobservable], [TextContentAspect.unobservable]): dimensions that a documented
 * capture decision leaves without a value, as opposed to a value that capture tried to observe and
 * could not. The diff reports a dimension that the legacy aspect declares as unobservable, and
 * keeps every other missing value unverified (docs/diff.md, "Verdicts").
 */
enum class TextDimension {
  LINE_COUNT,
  LEFT,
  RIGHT,
  LINE_TOP,
  FIRST_BASELINE,
  LAST_BASELINE,
  COLOR,
  FONT_SIZE,
  FONT_WEIGHT,
  ITALIC,

  /**
   * The opacity of the node that draws the text ([TextAspect.opacity]). It is not part of the
   * [STYLE]: it fades everything the node draws, not the text alone.
   */
  OPACITY;

  companion object {
    /** The dimensions of a [TextStyle]. */
    val STYLE: Set<TextDimension> = setOf(COLOR, FONT_SIZE, FONT_WEIGHT, ITALIC)
  }
}
