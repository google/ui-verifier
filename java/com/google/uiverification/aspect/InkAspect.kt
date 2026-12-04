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
 * Something drawn that capture observed as pixels of its own: an ink box in screen pixels and the
 * fingerprint of the pixels in it, without what is drawn under it.
 *
 * [ImageAspect]s are images and decide the verdict; [DrawableAspect]s are other drawing, which the
 * diff uses only to pair an image that the other screen draws as such (docs/diff.md, "Drawables").
 */
sealed interface InkAspect : Aspect {
  /** What the pixels inside [bounds] look like. */
  val fingerprint: ImageFingerprint
}
