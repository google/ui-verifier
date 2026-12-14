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

import android.app.Activity
import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.View.MeasureSpec
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import com.google.uiverification.aspect.DisplayProfile
import kotlin.math.roundToInt

/**
 * Helpers for hosting a View, Fragment, or Compose tree inside a constrained-height (`AT_MOST` /
 * `WRAP_CONTENT`) container such as a `BottomSheetDialogFragment`.
 *
 * Launching a reused Fragment standalone inside a full-screen `MATCH_PARENT` `FragmentActivity`
 * hides three classes of migration regressions:
 * 1. A Compose migration using `Modifier.fillMaxSize()` expands to the full `AT_MOST` bound instead
 *    of wrapping content like a legacy `WRAP_CONTENT` layout, shifting or clipping sibling/sheet
 *    content (flagged by `Diff.ROOT_HEIGHT`).
 * 2. A Compose migration adding `Modifier.verticalScroll(...)` when the legacy layout had no
 *    `ScrollView` scrolls internally instead of expanding the host (flagged by `Diff.ROOT_SCROLL`).
 * 3. A Compose migration adding an opaque root `Surface` / `Modifier.background(...)` paints over
 *    the sheet's surface background instead of inheriting it transparently (flagged by
 *    `Diff.ROOT_BACKGROUND`).
 */
object ConstrainedHeightHost {

  /**
   * Default Tier-2 (`screenOnly = true`) [DisplayProfile] for verifying `AT_MOST` / `WRAP_CONTENT`
   * sizing (such as a `BottomSheetDialogFragment` or embedded card) without running full traces.
   *
   * Add to [VerifierSeam.profiles] (for example `DisplayProfile.TWO_TIER +
   * ConstrainedHeightHost.PROFILE`), track [isConstrainedProfile] in
   * [VerifierSeam.onProfileSetup], and install [ConstrainedHeightHost.install] in
   * [VerifierSeam.onLaunched] when active.
   */
  val PROFILE: DisplayProfile =
    DisplayProfile("phone_compact_wrap", 360, 640, "xhdpi", screenOnly = true)

  /**
   * Low-overhead interactive [DisplayProfile] (`popupTracesOnly = true`) for screens hosted inside
   * a bottom sheet (`Gravity.BOTTOM`, where the host starts at `y > 0` in window coordinates) that
   * open popups, dropdowns, or dialogs.
   *
   * When paired with `DisplayProfile.TWO_TIER` (for example `DisplayProfile.TWO_TIER +
   * ConstrainedHeightHost.POPUP_PROFILE`), it verifies the constrained-height opening screen and
   * replays only hand-written traces plus explored traces that opened a secondary window
   * (`windows.size > 1`), catching popup height collapse bugs caused by mixing local `ComposeView`
   * height with window coordinates (`rootView.height - anchorTopPx`) without replaying every trace.
   */
  val POPUP_PROFILE: DisplayProfile =
    DisplayProfile("phone_compact_wrap_popups", 360, 640, "xhdpi", popupTracesOnly = true)

  /**
   * Full interactive [DisplayProfile] (`screenOnly = false`) for verifying all hand-written and
   * auto traces under a constrained-height host (`Gravity.BOTTOM`, `y > 0`).
   *
   * When paired after `DisplayProfile.PHONE_COMPACT`, it reuses `PHONE_COMPACT`'s explored traces
   * without re-running exploration.
   */
  val INTERACTIVE_PROFILE: DisplayProfile =
    DisplayProfile("phone_compact_wrap_interactive", 360, 640, "xhdpi", screenOnly = false)

  /**
   * Returns `true` when [profile] is one of [ConstrainedHeightHost]'s built-in profiles
   * ([PROFILE], [POPUP_PROFILE], or [INTERACTIVE_PROFILE]).
   */
  fun isConstrainedProfile(profile: DisplayProfile): Boolean =
    profile.name == PROFILE.name ||
      profile.name == POPUP_PROFILE.name ||
      profile.name == INTERACTIVE_PROFILE.name

  /**
   * Installs a full-screen outer container on [activity] holding an inner [FrameLayout] whose
   * height wraps its content up to [maxHeightDp] (`MeasureSpec.AT_MOST`), anchored at [gravity]
   * (default [Gravity.BOTTOM], like a bottom sheet), and returns the inner container.
   *
   * Call from [VerifierSeam.onLaunched] before committing a Fragment or adding content, and return
   * the container (or look it up by [containerId]) from [VerifierSeam.migrationTargets].
   */
  fun install(
    activity: Activity,
    maxHeightDp: Int,
    backgroundColor: Int? = null,
    gravity: Int = Gravity.BOTTOM,
    containerId: Int = View.NO_ID,
  ): FrameLayout {
    require(maxHeightDp > 0) { "maxHeightDp must be positive: $maxHeightDp" }
    val maxHeightPx = (maxHeightDp * activity.resources.displayMetrics.density).roundToInt()
    val outer = FrameLayout(activity)
    val sheet =
      create(activity, maxHeightPx, backgroundColor).apply {
        if (containerId != View.NO_ID) id = containerId
      }
    outer.addView(sheet, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, gravity))
    activity.setContentView(outer)
    return sheet
  }

  /**
   * Creates a [FrameLayout] that caps its measured height to [maxHeightPx] using
   * [MeasureSpec.AT_MOST], letting children wrap their natural height up to the bound.
   */
  fun create(context: Context, maxHeightPx: Int, backgroundColor: Int? = null): FrameLayout {
    require(maxHeightPx > 0) { "maxHeightPx must be positive: $maxHeightPx" }
    return MaxHeightFrameLayout(context, maxHeightPx).apply {
      if (backgroundColor != null) setBackgroundColor(backgroundColor)
    }
  }

  private class MaxHeightFrameLayout(context: Context, private val maxHeightPx: Int) :
    FrameLayout(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
      val mode = MeasureSpec.getMode(heightMeasureSpec)
      val size = MeasureSpec.getSize(heightMeasureSpec)
      val cappedHeight =
        when (mode) {
          MeasureSpec.UNSPECIFIED -> maxHeightPx
          else -> minOf(size, maxHeightPx)
        }
      super.onMeasure(
        widthMeasureSpec,
        MeasureSpec.makeMeasureSpec(cappedHeight, MeasureSpec.AT_MOST),
      )
    }
  }
}
