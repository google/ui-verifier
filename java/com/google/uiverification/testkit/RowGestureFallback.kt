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

package com.google.uiverification.testkit

import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.Fact
import com.google.uiverification.aspect.StepCapture
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.capture.GestureFallback
import com.google.uiverification.diff.ScreenAnalysis

/**
 * The gesture fallback of the captures (docs/trace_explorer.md, "Anchors"): a drag of a list row
 * that the app did not respond to (no side effect, the rows in the same order) is tried from the
 * row's other candidate anchors ([ScreenAnalysis.otherDragAnchors]). A drag that no anchor gets a
 * response to stays as it ran, so an inert handle still differs from a legacy reorder.
 */
object RowGestureFallback : GestureFallback {

  override fun responded(action: UiAction, before: CaptureResult, step: StepCapture): Boolean {
    if (action !is UiAction.Drag) return true
    for (e in step.sideEffects) {
      if (e.kind != Fact.CONNECTION) return true
    }
    val settled = step.settled ?: return true
    return ScreenAnalysis.reordered(
      ScreenAnalysis(before).rowContents(),
      ScreenAnalysis(settled).rowContents(),
    )
  }

  override fun alternatives(action: UiAction, before: CaptureResult): List<UiAction> {
    if (action !is UiAction.Drag) return emptyList()
    return ScreenAnalysis(before).otherDragAnchors(action)
  }
}
