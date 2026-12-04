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
 * Placeholder text drawn in an empty text field.
 *
 * A hint is placed like text: [bounds], [firstBaseline], and [lastBaseline] are defined as for
 * [TextAspect], from the lines the hint is drawn with.
 *
 * @property hint the placeholder characters, with leading and trailing whitespace removed.
 * @property lineCount the number of drawn lines.
 * @property firstBaseline the baseline of the first line, in screen pixels.
 * @property lastBaseline the baseline of the last line, in screen pixels.
 * @property style how the hint is drawn, or `null` if parts of it are drawn in a different style;
 *   see [TextAspect.style].
 */
data class HintAspect(
  override val nodeId: NodeId,
  override val bounds: PxRect,
  @ReportOnly override val provenance: String,
  val hint: String,
  val lineCount: Int,
  val firstBaseline: Float,
  val lastBaseline: Float,
  val style: TextStyle?,
) : Aspect {
  override fun moved(dx: Float, dy: Float): HintAspect =
    copy(
      bounds = bounds.moved(dx, dy),
      firstBaseline = firstBaseline + dy,
      lastBaseline = lastBaseline + dy,
    )
}
