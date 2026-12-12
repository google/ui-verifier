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

import com.google.uiverification.aspect.SemanticsAspect
import kotlin.math.abs

/**
 * Compares the Compose semantics of two Compose screens ([SemanticsAspect]), in a
 * Compose-to-Compose comparison only (docs/diff.md, "Compose semantics").
 *
 * The aspects are paired by their role and actions ([content]), and then by overlap
 * ([AspectMatcher]), so that a node whose actions changed is one finding. Every value is compared
 * exactly, as a [Category.COMPONENT] check: both screens are the same components, so a value that
 * differs is a change of what the screen offers, for example the progress of a slider whose
 * position a change reads differently, or a custom action that a change dropped.
 */
object SemanticsDiff {

  /** The dimension of the check of the role (`SemanticsProperties.Role`). */
  const val ROLE = "role"

  /** The dimension of the check of the state description. */
  const val STATE_DESCRIPTION = "state description"

  /** The dimension of the check of the progress (`ProgressBarRangeInfo`). */
  const val PROGRESS = "progress"

  /** The dimension of the check of the semantics actions other than the custom actions. */
  const val ACTIONS = "semantics actions"

  /** The dimension of the check of the labels of the custom actions. */
  const val CUSTOM_ACTIONS = "custom actions"

  /** The dimension of the check of whether the node merges the semantics of its descendants. */
  const val MERGES_DESCENDANTS = "merges descendants"

  /** The dimension of the check of the selected state (`SemanticsProperties.Selected`). */
  const val SELECTED = "selected"

  /** The dimension of the check of whether the node clears descendant semantics. */
  const val CLEARS_SEMANTICS = "clears semantics"

  /** The content [AspectMatcher] pairs the aspects by: the role and the actions. */
  fun content(aspect: SemanticsAspect): String = "${aspect.role} ${aspect.actions}"

  fun compare(legacy: SemanticsAspect, migrated: SemanticsAspect): Finding =
    Finding(
      legacy,
      migrated,
      listOf(
        check(ROLE, legacy.role, migrated.role),
        check(STATE_DESCRIPTION, legacy.stateDescription, migrated.stateDescription),
        progressCheck(legacy.progress, migrated.progress),
        check(ACTIONS, legacy.actions.toString(), migrated.actions.toString()),
        check(CUSTOM_ACTIONS, legacy.customActions.toString(), migrated.customActions.toString()),
        check(
          MERGES_DESCENDANTS,
          legacy.mergesDescendants.toString(),
          migrated.mergesDescendants.toString(),
        ),
        check(SELECTED, legacy.selected?.toString(), migrated.selected?.toString()),
        check(
          CLEARS_SEMANTICS,
          legacy.isClearingSemantics.toString(),
          migrated.isClearingSemantics.toString(),
        ),
      ),
    )

  /**
   * Computes the effective merged semantics of a merging [root] (`mergesDescendants == true`,
   * `isClearingSemantics == false`) combined with its non-clearing, non-merging [descendants] in
   * capture order, following Compose's `SemanticsConfiguration.mergeChild` rules:
   * - Scalar properties (`role`, `stateDescription`, `progress`, `selected`): parent wins, else the
   *   first descendant that sets one.
   * - `actions`: sorted union of action names.
   * - `customActions`: concatenation of parent's and descendants' custom actions in capture order.
   */
  internal fun merge(root: SemanticsAspect, descendants: List<SemanticsAspect>): SemanticsAspect {
    var role = root.role
    var stateDescription = root.stateDescription
    var progress = root.progress
    var selected = root.selected
    val actions = LinkedHashSet<String>(root.actions)
    val customActions = ArrayList<String>(root.customActions)
    for (child in descendants) {
      if (role == null) role = child.role
      if (stateDescription == null) stateDescription = child.stateDescription
      if (progress == null) progress = child.progress
      if (selected == null) selected = child.selected
      actions.addAll(child.actions)
      customActions.addAll(child.customActions)
    }
    val sortedActions = ArrayList(actions)
    sortedActions.sort()
    return root.copy(
      role = role,
      stateDescription = stateDescription,
      progress = progress,
      actions = sortedActions,
      customActions = customActions,
      selected = selected,
    )
  }

  /** Describes a progress as `current in start..end`, with its steps when it has any. */
  private fun describe(progress: SemanticsAspect.ProgressRange): String {
    val range = "${progress.current} in ${progress.start}..${progress.end}"
    return if (progress.steps == 0) range else "$range, ${progress.steps} steps"
  }

  private fun progressCheck(
    legacy: SemanticsAspect.ProgressRange?,
    migrated: SemanticsAspect.ProgressRange?,
  ): Check {
    val same =
      when {
        legacy == null && migrated == null -> true
        legacy == null || migrated == null -> false
        else ->
          abs(legacy.current - migrated.current) <= PROGRESS_EPSILON &&
            abs(legacy.start - migrated.start) <= PROGRESS_EPSILON &&
            abs(legacy.end - migrated.end) <= PROGRESS_EPSILON &&
            legacy.steps == migrated.steps
      }
    return Check(
      PROGRESS,
      if (same) Verdict.MATCHED else Verdict.UNMATCHED,
      legacy?.let(::describe) ?: NONE,
      migrated?.let(::describe) ?: NONE,
    )
  }

  private fun check(dimension: String, legacy: String?, migrated: String?) =
    Check(
      dimension,
      if (legacy == migrated) Verdict.MATCHED else Verdict.UNMATCHED,
      legacy ?: NONE,
      migrated ?: NONE,
    )

  private const val NONE = "none"
  private const val PROGRESS_EPSILON = 1e-4f
}
