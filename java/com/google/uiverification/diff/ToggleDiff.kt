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
import com.google.uiverification.aspect.InkAspect

/**
 * Compares the toggle state of the elements that can be checked, the one affordance check that
 * decides the verdict.
 *
 * A toggle is an [AffordanceAspect] whose [AffordanceAspect.checked] is not `null`: the
 * accessibility node is checkable (a `CheckBox`, a `Switch`, a `RadioButton`, a checkable `Chip`; a
 * Compose `toggleable` or `selectable` node that is not a tab). The toggles of the two screens are
 * paired by [AspectMatcher.match] with one content for all of them ([CONTENT]), so that the pairing
 * is the one with the smallest total distance between their centers, capture order breaking ties:
 * the same rule that pairs repeated texts. The actions and the enabled state are not part of the
 * content, since a checked `RadioButton` reports a click that a selected Compose row does not, and
 * the position alone pairs a checkbox that moved to the other side of its label.
 *
 * Each pair is one finding with one check, [TOGGLE_STATE]: the two states must be equal. Nothing
 * else of the affordance is compared here; the actions, the enabled state, and the region stay
 * report-only in [AffordanceDiff].
 *
 * A legacy toggle left without a partner is a toggle the migrated screen does not expose
 * ([unpaired]). When the migrated screen draws something at the toggle's center and takes a click
 * there, the toggle may be there with its state hidden from the accessibility contract (a Compose
 * `Row(clickable)` holding a `Checkbox(onCheckedChange = null)`): [Verdict.UNMATCHED] with the
 * dimension [STATE_NOT_EXPOSED] rather than missing, since a user of a screen reader can no longer
 * tell the state, which is a component regression. Otherwise the toggle is missing:
 * [Verdict.UNMATCHED]. The click only names the finding, never makes it match. A migrated toggle
 * left without a partner makes no finding: equivalent screens expose more checkables on the Compose
 * side (a `toggleable` row holding a `Checkbox` or a `Switch` with its own callback is two), and a
 * View that draws its state itself exposes none (docs/diff.md, "Toggle state").
 *
 * An experiment ran equivalent View and Compose toggles (default and Material toggles, settings
 * rows both ways, chips, icon toggles, lists with mixed states, a radio group, nested checkables, a
 * checkable moved to the other side of its label, a toggle half scrolled out, and the 34 equivalent
 * pairs of the affordance experiment) at mdpi, xhdpi, and xxhdpi: no equivalent pair differed in
 * the state of a paired toggle, and every mutant with a flipped state or a moved selection was
 * found. Pairing by overlap instead missed the flipped checkable that moved to the other side of
 * its label, or, with the matcher's overlap threshold, the settings rows; pairing on the enabled
 * state too gave a false report for a `CheckBox` inside a disabled `LinearLayout`, which the View
 * still reports as enabled. For the unpaired legacy toggles, "drawn there" has to be an ink whose
 * center lies in the toggle's bounds: any overlapping ink would count the window background and
 * soften a toggle that was removed from a row that stays clickable.
 */
object ToggleDiff {

  /** The dimension of the one check of a toggle finding. */
  const val TOGGLE_STATE = "toggle state"

  /** The content [AspectMatcher] pairs toggles by: the same for every toggle. */
  const val CONTENT = "checkable"

  /** The dimension of the finding of a legacy toggle whose place is drawn and clickable. */
  const val STATE_NOT_EXPOSED = "the migrated screen does not expose a toggle state here"

  /** Returns the toggles among [aspects]: the affordances that can be checked, in order. */
  fun toggles(aspects: List<Aspect>): List<AffordanceAspect> =
    aspects.filterIsInstance<AffordanceAspect>().filter { it.checked != null }

  /**
   * The finding of a legacy toggle without a partner, always [Verdict.UNMATCHED]: a toggle whose
   * state is not exposed ([STATE_NOT_EXPOSED]) when an ink of [migrated] has its center in the
   * toggle's bounds and a clickable affordance of [migrated] contains the toggle's center,
   * otherwise missing.
   */
  fun unpaired(legacy: AffordanceAspect, migrated: List<Aspect>): Finding {
    val bounds = legacy.bounds
    val center = bounds.center
    var drawn = false
    var clickable = false
    for (aspect in migrated) {
      when (aspect) {
        is InkAspect -> {
          if (aspect.bounds.center in bounds) drawn = true
        }
        is AffordanceAspect -> {
          if (AffordanceAspect.Action.CLICK in aspect.actions && center in aspect.bounds) {
            clickable = true
          }
        }
        else -> {}
      }
    }
    return if (drawn && clickable) {
      val check = Check(STATE_NOT_EXPOSED, Verdict.UNMATCHED, stateLabel(legacy), null)
      Finding(legacy, null, listOf(check))
    } else {
      Finding.missing(legacy)
    }
  }

  /** Compares the toggle states of [legacy] and [migrated], both toggles. */
  fun compare(legacy: AffordanceAspect, migrated: AffordanceAspect): Finding {
    val l = stateLabel(legacy)
    val m = stateLabel(migrated)
    val verdict = if (l == m) Verdict.MATCHED else Verdict.UNMATCHED
    return Finding(legacy, migrated, listOf(Check(TOGGLE_STATE, verdict, l, m)))
  }

  private fun stateLabel(aspect: AffordanceAspect): String {
    val checked = checkNotNull(aspect.checked) { "The aspect is not a toggle: $aspect" }
    return if (aspect.indeterminate) "indeterminate" else checked.toString()
  }
}
