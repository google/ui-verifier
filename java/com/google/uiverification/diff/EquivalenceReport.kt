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

import com.google.uiverification.aspect.DisplayProfile

/**
 * Everything [EquivalenceMatcher] found for the captures of a reference
 * and a candidate screen.
 *
 * @property screens the diff of the screen as it opens, profile by profile ([ProfileDiff]).
 * @property gates the migration gate of the migrated screen as it opens, per profile captured on
 *   the migrated side.
 * @property traces the diff of the trace suites, per profile captured on both sides ([TraceDiff]),
 *   with the gate of every settled state.
 * @property checks one [Verdict.UNVERIFIED] check per profile captured on one side only, whose
 *   traces were therefore not compared, and, under [DiffConfig.frames] strict, one
 *   [Category.COMPONENT] check per step whose motion changed ([EquivalenceMatcher.MOTION]).
 * @property config the configuration that the diff ran with.
 * @property coverage the trace coverage report per profile ([TraceCoverage]); report-only.
 * @property motion the frames of the steps that sampled them, compared frame by frame per profile
 *   ([FrameDiff]); empty when [DiffConfig.frames] is off or no frames were sampled.
 */
class EquivalenceReport(
  val screens: ProfileReport,
  val gates: Map<DisplayProfile, GateReport>,
  val traces: Map<DisplayProfile, TraceSuiteReport>,
  val checks: List<Check>,
  val config: DiffConfig = DiffConfig(),
  val coverage: Map<DisplayProfile, TraceCoverageReport> = emptyMap(),
  val motion: Map<DisplayProfile, List<StepFrames>> = emptyMap(),
) {
  /**
   * The verdict of the checks of [category] over the screens, the traces, and [checks] ([Category],
   * docs/diff.md, "Result categories").
   */
  fun verdict(category: Category): Verdict =
    Verdict.combineCategory(
      listOf(screens.verdict(category)) +
        traces.values.map { it.verdict(category) } +
        checks.filter { it.category == category }.map { it.verdict }
    )

  /**
   * The verdict of the diffs for the developer: behavior and component, over the screens, the
   * traces, and [checks]. Style does not decide it; it is [styleVerdict].
   */
  val verdict: Verdict = Verdict.developer(::verdict)

  /** The verdict of the style checks, reported apart from [verdict] and [overall]. */
  val styleVerdict: Verdict = verdict(Category.STYLE)

  /**
   * The verdict of the migration gate over the screens and every gated trace state;
   * [Verdict.UNVERIFIED] when no migrated screen was captured.
   */
  val gateVerdict: Verdict =
    if (gates.isEmpty()) {
      Verdict.UNVERIFIED
    } else {
      Verdict.combine(
        gates.values.map { it.verdict } +
          traces.values.flatMap { suite -> suite.reports.mapNotNull { it.gateVerdict } }
      )
    }

  /** [Verdict.MATCHED] only when both [verdict] and [gateVerdict] are. */
  val overall: Verdict = Verdict.combine(listOf(verdict, gateVerdict))
}
