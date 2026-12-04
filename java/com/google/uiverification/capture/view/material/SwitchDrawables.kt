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

package com.google.uiverification.capture.view.material

import android.graphics.drawable.Drawable
import androidx.appcompat.widget.SwitchCompat
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.capture.view.ViewCaptureAdapter
import com.google.uiverification.capture.view.ViewNode

/**
 * Names the drawables that a [SwitchCompat] (including `SwitchMaterial` and [MaterialSwitch])
 * draws, so that the image capture observes them as drawables (docs/image_capture.md, "Drawable
 * tier").
 *
 * `SwitchCompat` is an AppCompat class rather than a framework `Switch`, so the general capture
 * does not find its thumb and track drawables; [MaterialSwitch] adds `thumbIconDrawable` and
 * `trackDecorationDrawable`. All are drawables and not images, since a switch's glyph is out of
 * scope (overview.md, Verification Scope): they only pair an image of the other screen, such as an
 * `Icon` drawn over a Compose `Switch`.
 */
internal object SwitchDrawables : ViewCaptureAdapter {

  override fun capture(node: ViewNode): List<Aspect> = emptyList()

  override fun drawableCandidates(node: ViewNode): List<Drawable> =
    when (val view = node.view) {
      is MaterialSwitch ->
        listOfNotNull(
          view.thumbDrawable,
          view.thumbIconDrawable,
          view.trackDrawable,
          view.trackDecorationDrawable,
        )
      is SwitchCompat -> listOfNotNull(view.thumbDrawable, view.trackDrawable)
      else -> emptyList()
    }
}
