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

package com.google.uiverification.diff

import com.google.uiverification.aspect.AffordanceAspect
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.ContentDescriptionAspect
import com.google.uiverification.aspect.DrawableAspect
import com.google.uiverification.aspect.ExcludedRegionAspect
import com.google.uiverification.aspect.HintAspect
import com.google.uiverification.aspect.ImageAspect
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.ScreenState
import com.google.uiverification.aspect.SemanticsAspect
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TextContentAspect
import com.google.uiverification.aspect.UnverifiedAspect
import java.util.Collections
import java.util.IdentityHashMap

/**
 * Leaves out of the verdict what the capture could not observe outside the part of the screen the
 * migration owns (docs/diff.md, "Unobserved nodes outside the migration").
 *
 * A screen under test holds more than the migrated Views: the activity's toolbar, a navigation bar,
 * a host fragment's header. Neither the legacy app nor the migration changes them, and they are
 * captured only so that a migration that does change them is seen. When capture cannot observe one
 * of them (an unverified aspect, for example a toolbar icon whose drawable cannot be recolored and
 * restored), the node is unverified on both screens, and the screens could never match, although
 * the migration did not touch it: a false alarm that nothing in the migration can fix.
 *
 * A finding is therefore report-only when it is [Verdict.UNVERIFIED] and nothing more (no check of
 * it is unmatched), each of its aspects lies outside the migration's regions on both screens (its
 * bounds meet no migrated root, `GateFacts.roots`, and no other window, `GateFacts.windows`, a
 * dialog or menu, which the migration may own), and the node is unverified on both screens: a
 * finding with one aspect only is report-only only with a finding of the other screen at the same
 * place, with one aspect of the same kind, which is report-only with it. A node that is unverified
 * on one screen and gone from the other (a toolbar icon that the migration dropped) still decides.
 * It is kept as a finding when either screen has no migrated root with bounds, since nothing then
 * says where the migration is, unless the caller knows that the screens left the migration
 * (`migrationLeft`: a trace that opened on migrated roots reached screens without any, such as
 * another activity): then nothing on them is the migration's. A finding that is unmatched outside
 * the migration still decides: a migration that changes the toolbar, or navigates elsewhere, is
 * wrong.
 */
internal object MigrationScope {

  /**
   * Returns [findings] without the unverified ones outside the migration of [legacy] and
   * [migrated], which are added to [outside].
   */
  fun split(
    legacy: ScreenState,
    migrated: ScreenState,
    findings: List<Finding>,
    outside: MutableList<Finding>,
    migrationLeft: Boolean = false,
  ): List<Finding> {
    val none = if (migrationLeft) emptyList<PxRect>() else null
    val legacyRegions = regions(legacy) ?: none ?: return findings
    val migratedRegions = regions(migrated) ?: none ?: return findings
    val regions = legacyRegions + migratedRegions
    val candidates = findings.filter {
      it.verdict == Verdict.UNVERIFIED &&
        outsideAll(it.legacy, regions) &&
        outsideAll(it.migrated, regions)
    }
    val relaxed = Collections.newSetFromMap(IdentityHashMap<Finding, Boolean>())
    val migratedOnly = candidates.filter { it.legacy == null }.toMutableList()
    for (finding in candidates) {
      val l = finding.legacy
      if (l == null) continue
      if (finding.migrated != null) {
        relaxed += finding
        continue
      }
      // One aspect only: report-only with its counterpart on the other screen.
      val counterpart =
        migratedOnly.firstOrNull { other ->
          val m = checkNotNull(other.migrated) { "A finding names at least one aspect" }
          aspectKind(m) == aspectKind(l) && m.bounds overlaps l.bounds
        } ?: continue
      migratedOnly.remove(counterpart)
      relaxed += finding
      relaxed += counterpart
    }
    val kept = ArrayList<Finding>(findings.size)
    for (finding in findings) {
      if (finding in relaxed) outside += finding else kept += finding
    }
    return kept
  }

  internal fun aspectKind(aspect: Aspect): String =
    when (aspect) {
      is TextAspect -> "text"
      is HintAspect -> "hint"
      is TextContentAspect -> "textContent"
      is ImageAspect -> "image"
      is DrawableAspect -> "drawable"
      is AffordanceAspect -> "affordance"
      is ContentDescriptionAspect -> "description"
      is SemanticsAspect -> "semantics"
      is UnverifiedAspect -> "unverified"
      is ExcludedRegionAspect -> "excluded"
      is FocusStop -> "focusStop"
      is SelectorDiff.SelectorAspect -> "selector"
      else -> "aspect"
    }

  /**
   * The migrated roots and other windows of [state], or `null` when no migrated root has bounds.
   */
  private fun regions(state: ScreenState): List<PxRect>? {
    val gate = state.gate ?: return null
    val rootBounds = gate.roots.mapNotNull { it.bounds }
    if (rootBounds.isEmpty()) return null
    return rootBounds + gate.windows.mapNotNull { it.bounds }
  }

  /** Whether [aspect] is absent or its bounds meet none of [regions]. */
  private fun outsideAll(aspect: Aspect?, regions: List<PxRect>): Boolean =
    aspect == null || regions.none { aspect.bounds overlaps it }
}
