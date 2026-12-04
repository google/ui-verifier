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

package com.google.uiverification.testing

import com.google.uiverification.aspect.CaptureConditions

/** The capture conditions that the tests use. */
object TestCaptureConditions {
  /**
   * A 400 by 800 dp screen at font scale 1, left to right, not in night mode: what a Robolectric
   * test with the qualifiers `w400dp-h800dp` captures.
   */
  val CONDITIONS =
    CaptureConditions(
      screenWidthDp = 400,
      screenHeightDp = 800,
      fontScale = 1f,
      layoutDirection = CaptureConditions.LayoutDirection.LTR,
      night = false,
    )
}
