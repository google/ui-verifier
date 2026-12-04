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
import android.content.Intent
import android.view.View
import com.google.uiverification.aspect.DisplayProfile
import com.google.uiverification.aspect.UiAction
import com.google.uiverification.aspect.UiTarget

/**
 * The seam of [SampleActivity]: the same seam serves the legacy app and the migrated app, which the
 * sample tells apart by [variant] only because both live in one test. With [missingTarget], it
 * names a second migration target that `findViewById` does not find.
 */
class SampleSeam(
  private val variant: String,
  private val profiles: List<DisplayProfile> = listOf(DisplayProfile.PHONE_COMPACT),
  private val traces: List<UiTrace> = listOf(SHOW_DETAILS),
  private val missingTarget: Boolean = false,
) : VerifierSeam() {

  var seeded = 0
    private set

  override fun seed() {
    seeded++
  }

  override fun launchIntent(context: Context): Intent =
    Intent(context, SampleActivity::class.java).putExtra(SampleActivity.VARIANT, variant)

  override fun migrationTargets(activity: Activity): List<View?> {
    val content = activity.findViewById<View>(android.R.id.content)
    // A second target that the screen does not have, as a seam with a wrong id names one.
    return if (missingTarget) listOf(content, activity.findViewById(View.NO_ID))
    else listOf(content)
  }

  override fun traces(): List<UiTrace> = traces

  override fun profiles(): List<DisplayProfile> = profiles

  companion object {
    /** Clicks `Show`, which adds the details. */
    val SHOW_DETAILS = UiTrace("show details", listOf(UiAction.Click(UiTarget(text = "Show"))))
  }
}
