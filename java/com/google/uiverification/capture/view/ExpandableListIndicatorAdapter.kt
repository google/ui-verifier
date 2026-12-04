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

import android.widget.ExpandableListView
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.UnverifiedAspect

/**
 * Captures the group indicators of an [ExpandableListView] where the app declares them.
 *
 * The list draws the indicator of each group row (the expand or collapse chevron) itself in
 * `dispatchDraw`, over the row, between its indicator bounds. The framework has a setter for those
 * bounds (`setIndicatorBounds`) and for the drawable (`setGroupIndicator`) but no getter, so the
 * general capture cannot see the indicator (docs/image_capture.md, "Drawing declared by the seam"),
 * and the oracle reads no framework internals (overview.md R4). The app knows where it puts them:
 * it passes [indicatorBounds], the same horizontal range in the list's pixels that it gives
 * `setIndicatorBounds` (for example `list.width - indicatorWidth until list.width`).
 *
 * The adapter runs on each row of an [ExpandableListView]. For a group row (public
 * `getExpandableListPosition` of the row's position), it captures one image on the row's node whose
 * pixels are unobservable ([UnverifiedAspect.unobservable]): the indicator's drawable has no
 * getter, so its pixels cannot be named, and the diff checks only that the other screen draws an
 * image there (docs/image_capture.md, "When an image is unverified"). It belongs to the row's node,
 * so that it is inside the list entry as an icon of the row is. Child rows get none: child
 * indicators are not declared.
 *
 * A seam adds it to its `VerifierSeam.adapters`; it is part of the seam, not a default, because
 * only the app knows the bounds.
 */
class ExpandableListIndicatorAdapter(
  private val indicatorBounds: (ExpandableListView) -> IntRange
) : ViewCaptureAdapter {

  override fun capture(node: ViewNode): List<Aspect> {
    val row = node.view
    val list = row.parent as? ExpandableListView ?: return emptyList()
    val index = list.indexOfChild(row)
    if (index < 0) return emptyList()
    val packed = list.getExpandableListPosition(list.firstVisiblePosition + index)
    if (
      ExpandableListView.getPackedPositionType(packed) !=
        ExpandableListView.PACKED_POSITION_TYPE_GROUP
    ) {
      return emptyList()
    }
    val range = indicatorBounds(list)
    if (range.isEmpty()) return emptyList()
    // The row's left edge in window pixels is node.bounds.left; the list draws the indicator at
    // the declared range from its own left edge, over the full height of the row.
    val listLeft = node.bounds.left - row.left
    val rect =
      PxRect(listLeft + range.first, node.bounds.top, listLeft + range.last + 1, node.bounds.bottom)
        .intersect(node.visibleBounds) ?: return emptyList()
    return listOf(
      UnverifiedAspect(
        node.id,
        rect,
        ViewTextCapture.provenance(node) + " group indicator",
        REASON,
        unobservable = true,
      )
    )
  }

  companion object {
    const val REASON = "group indicator drawn by the ExpandableListView, declared by the seam"
  }
}
