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

import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.GateRoot
import com.google.uiverification.aspect.GateView
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.ScreenState
import com.google.uiverification.marker.Skip

/**
 * The migration gate of one migrated root: whether only Compose is under it.
 *
 * @property root the facts the capture recorded for the root.
 * @property checks [MigrationGate.ROOT_ON_SCREEN], [MigrationGate.COMPOSE_HOST], and
 *   [MigrationGate.ONLY_COMPOSE], or only the first when the root was not on the screen.
 * @property violations the Views under the root that are not Compose and not allowed.
 * @property allowed the Views under the root that are declared excluded; listed, never deciding.
 * @property strict whether this root was judged in strict mode.
 */
class RootGate(
  val root: GateRoot,
  val checks: List<Check>,
  val violations: List<GateView>,
  val allowed: List<GateView>,
  val strict: Boolean = false,
) {
  val verdict: Verdict = Verdict.combine(checks.map { it.verdict })
}

/**
 * The migration gate of one migrated screen state, apart from its diff ([DiffReport]): the gate
 * judges one screen against a rule, the diff compares two screens. Reports print its verdicts as
 * PASS ([Verdict.MATCHED]), FAIL ([Verdict.UNMATCHED]), and UNVERIFIED.
 *
 * @property roots the gate of each migrated root.
 * @property checks the checks of the state as a whole: [MigrationGate.FACTS] when the capture has
 *   no gate facts, or gate facts without a migrated root.
 * @property probed the gate of the same screen with the emptiness of its fields flipped (state B),
 *   or `null` when the capture has no state B.
 * @property windows the gate of each other window of the screen (dialogs, popups, menus that code
 *   opens), judged by the same rule from the window's content; listed only, unless [windowsGated].
 * @property windowsGated whether the caller declared the other windows gated, so that [windows]
 *   decide too.
 */
class GateReport(
  val roots: List<RootGate>,
  val checks: List<Check> = emptyList(),
  val probed: GateReport? = null,
  val windows: List<RootGate> = emptyList(),
  val windowsGated: Boolean = false,
) {
  /**
   * [Verdict.UNMATCHED] if any root, or any window when [windowsGated], is, otherwise
   * [Verdict.UNVERIFIED] if any is.
   */
  val verdict: Verdict =
    Verdict.combine(
      roots.map { it.verdict } +
        checks.map { it.verdict } +
        listOfNotNull(probed?.verdict) +
        (if (windowsGated) windows.map { it.verdict } else emptyList())
    )
}

/**
 * Judges the migration gate of a migrated screen: under each migrated root that the caller gave the
 * capture, there is only Compose, in every captured state (docs/diff.md, "Migration gate"). It
 * reads only the gate facts that the capture recorded ([ScreenState.gate]) and never the diff's
 * findings: a View that draws nothing the diff compares, such as a `WebView` or a map, is not
 * Compose either.
 *
 * Per root:
 * - [ROOT_ON_SCREEN]: [Verdict.UNVERIFIED] when the root was not attached, or not found at all (the
 *   seam's target was `null`), and nothing else is checked.
 * - [COMPOSE_HOST]: [Verdict.UNMATCHED] when no Compose host is under the root, so that an
 *   untouched legacy root with no children does not pass.
 * - [ONLY_COMPOSE]: [Verdict.UNMATCHED] when any View under the root is not Compose and is not
 *   declared excluded ([RootGate.violations]). A View declared excluded, by the class list or by a
 *   `verifierSkip` marker with any categories, is allowed and listed ([RootGate.allowed]).
 */
object MigrationGate {

  /** The check of whether the capture recorded gate facts with at least one migrated root. */
  const val FACTS = "gate facts"

  /** The check of whether the migrated root was on the screen. */
  const val ROOT_ON_SCREEN = "migrated root on screen"

  /** The check of whether a Compose host is under the migrated root. */
  const val COMPOSE_HOST = "compose host"

  /** The check of whether only Compose is under the migrated root. */
  const val ONLY_COMPOSE = "only compose"

  /**
   * Judges state A of [capture] and, when it has one, state B.
   *
   * @param gateWindows whether the other windows of the screen decide too; by default they are
   *   listed only, since a dialog or a menu that code opens is not under the migrated root.
   * @param strict ignore every declaration (strict mode, for automated grading where markers must
   *   not count): a View declared excluded is a violation like any other, listed with what declared
   *   it. A capture taken in strict mode already allows no View.
   * @param exclusions the paired exclusions of state A when comparing against a legacy screen, or
   *   `null` when checking a single capture alone; when provided, a visible excluded View is
   *   allowed only when an honored [Skip.ALL] pair covers it on both screens.
   * @param probedExclusions the paired exclusions of state B when comparing against a legacy
   *   screen, or `null` when state B was not compared or when checking a single capture alone.
   */
  fun check(
    capture: CaptureResult,
    gateWindows: Boolean = false,
    strict: Boolean = false,
    exclusions: List<ExclusionPair>? = null,
    probedExclusions: List<ExclusionPair>? = null,
  ): GateReport {
    val strictMode = strict || capture.conditions.strict
    val probed =
      capture.probed?.let { probedCapture ->
        val bExclusions =
          if (probedCapture.fields.isNotEmpty()) probedExclusions ?: exclusions else exclusions
        check(probedCapture.state, gateWindows, strictMode, bExclusions)
      }
    val stateA = check(capture.state, gateWindows, strictMode, exclusions)
    return GateReport(stateA.roots, stateA.checks, probed, stateA.windows, gateWindows)
  }

  /** Judges [state]; see [check]. */
  fun check(
    state: ScreenState,
    gateWindows: Boolean = false,
    strict: Boolean = false,
    exclusions: List<ExclusionPair>? = null,
  ): GateReport {
    val facts =
      state.gate
        ?: return GateReport(
          emptyList(),
          listOf(Check(FACTS, Verdict.UNVERIFIED, null, "the capture has no gate facts")),
        )
    val roots = facts.roots.map { judge(it, strict, exclusions) }
    val windows = facts.windows.map { judge(it, strict, exclusions) }
    // Gate facts without a root judge nothing, so they cannot pass (the capture records facts only
    // for at least one migrated root).
    val checks =
      if (roots.isEmpty()) {
        listOf(Check(FACTS, Verdict.UNVERIFIED, null, "the gate facts have no migrated root"))
      } else {
        emptyList()
      }
    return GateReport(roots, checks, windows = windows, windowsGated = gateWindows)
  }

  private fun judge(root: GateRoot, strict: Boolean, exclusions: List<ExclusionPair>?): RootGate {
    if (root.bounds == null) {
      val check = Check(ROOT_ON_SCREEN, Verdict.UNVERIFIED, null, "not attached")
      return RootGate(root, listOf(check), emptyList(), emptyList(), strict = strict)
    }
    val (allowed, violations) = root.views.partition { isAllowed(it, strict, exclusions) }
    val checks =
      listOf(
        Check(ROOT_ON_SCREEN, Verdict.MATCHED, null, "attached"),
        Check(
          COMPOSE_HOST,
          if (root.hosts > 0) Verdict.MATCHED else Verdict.UNMATCHED,
          null,
          root.hosts.toString(),
        ),
        Check(
          ONLY_COMPOSE,
          if (violations.isEmpty()) Verdict.MATCHED else Verdict.UNMATCHED,
          null,
          "${violations.size} other Views",
        ),
      )
    return RootGate(root, checks, violations, allowed, strict = strict)
  }

  private fun isAllowed(
    view: GateView,
    strict: Boolean,
    exclusions: List<ExclusionPair>?,
  ): Boolean {
    if (strict || !view.allowed || view.declaredSkip != Skip.ALL) return false
    if (exclusions == null) return true
    if (!view.visible || view.bounds.width <= 0f || view.bounds.height <= 0f) return true
    return exclusions.any { pair ->
      val migrated = pair.migrated
      pair.honored &&
        Skip.ALL in pair.skipped &&
        migrated != null &&
        containsBounds(migrated.bounds, view.bounds)
    }
  }

  private const val BOUNDS_EPSILON_PX = 1f

  private fun containsBounds(outer: PxRect, inner: PxRect): Boolean =
    inner.left >= outer.left - BOUNDS_EPSILON_PX &&
      inner.top >= outer.top - BOUNDS_EPSILON_PX &&
      inner.right <= outer.right + BOUNDS_EPSILON_PX &&
      inner.bottom <= outer.bottom + BOUNDS_EPSILON_PX
}
