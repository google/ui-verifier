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
import com.google.android.material.chip.Chip
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.capture.view.ViewCaptureAdapter
import com.google.uiverification.capture.view.ViewNode

/**
 * Names the icons that a [Chip] draws, so that the image capture observes them.
 *
 * A `Chip` draws its chip icon, its checked icon, and its close icon itself, from the
 * `ChipDrawable` that is its background, rather than as compound drawables (it rejects compound
 * drawables), so the general image capture does not find them. Its public getters name them.
 * Whether and where each is drawn is observed like every image candidate (overview.md P1): a chip
 * icon hidden with `isChipIconVisible`, the checked icon of a chip that is not checked, and a close
 * icon that is not shown draw nothing and give no image. Nothing is computed from the chip's
 * layout, and the adapter draws nothing itself.
 */
internal object ChipIcons : ViewCaptureAdapter {

  override fun capture(node: ViewNode): List<Aspect> = emptyList()

  override fun imageCandidates(node: ViewNode): List<Drawable> {
    val chip = node.view as? Chip ?: return emptyList()
    return listOfNotNull(chip.chipIcon, chip.checkedIcon, chip.closeIcon)
  }
}
