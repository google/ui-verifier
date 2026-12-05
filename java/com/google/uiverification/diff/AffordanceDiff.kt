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
import com.google.uiverification.aspect.PxRect
import java.util.Collections
import java.util.IdentityHashMap

/**
 * Compares paired affordances: what the user can do, whether it is enabled, and where it responds.
 * Every value comes from the accessibility contract, so every one is compared; none is unverified.
 * The toggle state is not compared here: [ToggleDiff] compares it between the elements that can be
 * checked, paired by position, and its findings decide the verdict.
 *
 * The actions and the enabled state are compared exactly. The region is only checked to overlap,
 * because accessibility bounds do not tell where equivalent elements take touches: a View
 * `TouchDelegate` is not reflected in them, and Compose reports the minimum touch target it adds
 * around a small clickable, which a View of the same layout does not have. Equivalent screens can
 * therefore report regions with different edges, for example a radio button clickable on its whole
 * row against one clickable only on its circle. Regions that do not overlap put the action on a
 * different element. Whether the element really responds is left to the interaction tests
 * (docs/diff.md, "Affordances").
 *
 * The findings are report-only ([DiffReport.affordances]) and never decide the verdict: equivalent
 * screens report different affordances for the same behavior (docs/limitation.md, "Affordances do
 * not decide the verdict").
 *
 * The enabled and focused states decide, apart ([compareState]): the affordances that take a click,
 * a long click, or text, or can be checked ([actionable]), are paired by their position, the
 * elements that take text with each other first ([pairActionable]), and each pair whose regions
 * overlap is one finding with an [ENABLED] and a [FOCUSED] check, both [Category.COMPONENT]. An
 * element left without a partner makes no finding here: its presence is decided by what it shows
 * (docs/diff.md, "Enabled and focused state").
 */
object AffordanceDiff {

  /** The dimension of the check of whether a paired element accepts its actions now. */
  const val ENABLED = "enabled"

  /** The dimension of the check of whether a paired element has the input focus. */
  const val FOCUSED = "focused"

  /** The content [AspectMatcher] pairs actionable affordances by: the same for all of them. */
  const val STATE_CONTENT = "actionable"

  /**
   * Pairs the [actionable] affordances of two screens for [compareState], in two steps:
   * 1. the elements that take text ([AffordanceAspect.Action.EDIT]) with each other, by their
   *    position ([STATE_CONTENT]);
   * 2. the elements left on both screens, whatever they take, by their position alone.
   *
   * A Compose field often sits in a clickable wrapper (a `Box` that focuses it on a click) with the
   * same center, or nearly so; by position alone a legacy `EditText` could pair with the wrapper,
   * whose focus never moves. Step 1 compares a field's focus with the other screen's field. Step 2
   * still pairs a field with an element that takes no text, so a field that became a plain
   * clickable is compared as before. Returns the pairs of step 1, then of step 2.
   */
  fun pairActionable(
    legacy: List<AffordanceAspect>,
    migrated: List<AffordanceAspect>,
  ): List<AspectMatcher.Match<AffordanceAspect>> {
    val fields =
      AspectMatcher.match(legacy.filter(::takesText), migrated.filter(::takesText)) {
        STATE_CONTENT
      }
    // Tracked by identity, as AspectMatcher does by index: equals includes report-only values.
    val pairedLegacy = Collections.newSetFromMap(IdentityHashMap<AffordanceAspect, Boolean>())
    val pairedMigrated = Collections.newSetFromMap(IdentityHashMap<AffordanceAspect, Boolean>())
    for (match in fields.matches) {
      pairedLegacy += match.legacy
      pairedMigrated += match.migrated
    }
    val rest =
      AspectMatcher.match(
        legacy.filter { it !in pairedLegacy },
        migrated.filter { it !in pairedMigrated },
      ) {
        STATE_CONTENT
      }
    return fields.matches + rest.matches
  }

  private fun takesText(aspect: AffordanceAspect): Boolean =
    AffordanceAspect.Action.EDIT in aspect.actions

  /**
   * Returns the affordances among [aspects] whose enabled and focused states decide: those that
   * take a click, a long click, or text, in order. An element that only scrolls is no control a
   * user enables or focuses, and an element that can be checked but takes no click itself is left
   * out too: a `CheckBox` that a clickable row toggles stays enabled in its node info when the row
   * is disabled, while a Compose row reports the state on the row (docs/diff.md, "Toggle state").
   */
  fun actionable(aspects: List<Aspect>): List<AffordanceAspect> {
    val actionable = ArrayList<AffordanceAspect>()
    for (aspect in aspects) {
      if (aspect !is AffordanceAspect) continue
      val acts =
        AffordanceAspect.Action.CLICK in aspect.actions ||
          AffordanceAspect.Action.LONG_CLICK in aspect.actions ||
          AffordanceAspect.Action.EDIT in aspect.actions
      if (acts) actionable += aspect
    }
    return actionable
  }

  /**
   * Compares the enabled and focused states of two paired actionable affordances, or returns `null`
   * when their regions do not overlap: the pairing by position alone then paired two different
   * elements, which says nothing about either state.
   */
  fun compareState(legacy: AffordanceAspect, migrated: AffordanceAspect): Finding? {
    if (!(legacy.bounds overlaps migrated.bounds)) return null
    val checks =
      listOf(
        check(ENABLED, legacy.enabled == migrated.enabled, legacy.enabled, migrated.enabled),
        check(FOCUSED, legacy.focused == migrated.focused, legacy.focused, migrated.focused),
      )
    return Finding(legacy, migrated, checks)
  }

  /** The dimension of the check of the actions of an affordance. */
  const val ACTIONS = "actions"

  /** The dimension of the check of whether the regions of paired affordances overlap. */
  const val BOUNDS = "bounds"

  /** The content [AspectMatcher] pairs affordances by: their actions, in a fixed order. */
  fun content(aspect: AffordanceAspect): String = describe(aspect.actions)

  fun compare(legacy: AffordanceAspect, migrated: AffordanceAspect): Finding {
    val checks = ArrayList<Check>()
    val sameActions = legacy.actions == migrated.actions
    checks += check(ACTIONS, sameActions, describe(legacy.actions), describe(migrated.actions))
    checks += check(ENABLED, legacy.enabled == migrated.enabled, legacy.enabled, migrated.enabled)
    checks +=
      check(
        BOUNDS,
        legacy.bounds overlaps migrated.bounds,
        describe(legacy.bounds),
        describe(migrated.bounds),
      )
    return Finding(legacy, migrated, checks)
  }

  /** Describes [actions] in a fixed order, for example `[CLICK, LONG_CLICK]`. */
  fun describe(actions: Set<AffordanceAspect.Action>): String = actions.sorted().toString()

  /** Describes a region by its edges, as `[left, top, right, bottom]`. */
  private fun describe(bounds: PxRect): String =
    "[${bounds.left}, ${bounds.top}, ${bounds.right}, ${bounds.bottom}]"

  private fun check(dimension: String, same: Boolean, legacy: Any, migrated: Any) =
    Check(
      dimension,
      if (same) Verdict.MATCHED else Verdict.UNMATCHED,
      legacy.toString(),
      migrated.toString(),
    )
}
