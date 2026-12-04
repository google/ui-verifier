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

package com.google.uiverification.marker

import android.view.View
import java.util.WeakHashMap

/**
 * Marks UI that the UI Verification Oracle should not verify, or verify only in part: the region of
 * the marked View (or composable, with the `:marker` artifact), with everything under it. This
 * library does not depend on Compose or on the oracle, so pure-View app modules at API 21+ can use
 * it directly.
 *
 * A marker is honored only where both screens mark overlapping regions, and then only for the
 * categories of [Skip] that both declare; a marker on one screen only fails with an `unpaired
 * exclusion` finding and a warning. Every region is listed in the report. A View marked with
 * [Skip.ALL] (or embedded in a composable marked with [Skip.ALL]) is allowed by the migration gate
 * only when covered by an honored [Skip.ALL] pair (see docs/diff.md, "Declared exclusions"). In
 * strict mode, for automated grading, every marker is ignored and listed as a violation.
 */
object VerifierSkip {

  /**
   * What each marked View skips, by View identity. The keys are weak, so a marker does not keep its
   * View alive.
   *
   * The markers are kept here rather than in View tags: a tag key must be an id resource, and the
   * `R` class of a library is not generated for an app's unit tests when the app depends on the
   * library only with `testImplementation`. Without resources, this library also works under any
   * dependency configuration.
   */
  private val viewMarkers = WeakHashMap<View, Skip>()

  /** Returns what [view] skips, as set by [verifierSkip], or `null` if it is not marked. */
  fun of(view: View): Skip? = synchronized(viewMarkers) { viewMarkers[view] }

  internal fun mark(view: View, skip: Skip) {
    synchronized(viewMarkers) { viewMarkers[view] = skip }
  }
}

/**
 * Marks this View, with its descendants, for the UI Verification Oracle to skip [skip] (see
 * [VerifierSkip]). Without an argument, everything is skipped and the View's subtree is not
 * captured.
 */
fun View.verifierSkip(skip: Skip = Skip.ALL) {
  require(!skip.isEmpty) { "A marker must skip at least one category" }
  VerifierSkip.mark(this, skip)
}
