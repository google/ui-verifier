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
 * The [UnverifiedAspect.reason] values that both the View and the Compose text captures report, so
 * that the same cause reads the same in a report on either toolkit.
 */
object TextUnverifiedReason {
  /** The text has no layout yet, so what is drawn cannot be observed. */
  const val NOT_LAID_OUT = "text is not laid out"

  /** A line of the text is partly above or below its clip. */
  const val CUT_BY_CLIP = "text is cut by its clip"

  /** A drawn line of the text extends past the left or right edge of its clip. */
  const val CUT_AT_SIDE_OF_CLIP = "text is cut at the side of its clip"
}
