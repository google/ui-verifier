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
import com.google.uiverification.aspect.DisplayProfile

/**
 * Compares the captures of one screen taken under several display profiles: each legacy capture
 * with the migrated capture of the same profile, by [Diff] (docs/diff.md, "Display profiles").
 *
 * Captures are never compared across profiles. Before a pair is compared, each capture must have
 * been taken under every condition its profile names ([DisplayProfile.matches]); otherwise the pair
 * is not compared, as when [Diff] finds that the conditions differ. A profile captured on one
 * screen only is not compared either. Both are errors of the harness, not verdicts about the
 * migration, so each is one [Verdict.UNVERIFIED] check of [ProfileReport.checks], and the screens
 * can neither match nor differ on that profile.
 */
object ProfileDiff {

  /** The dimension of the checks of [ProfileReport.checks], followed by the profile's name. */
  const val PROFILE = "display profile"

  /** Compares each profile of [legacy] with [migrated]; [config] and [strict] as in [Diff.diff]. */
  fun diff(
    legacy: Map<DisplayProfile, CaptureResult>,
    migrated: Map<DisplayProfile, CaptureResult>,
    config: DiffConfig = DiffConfig(),
    strict: Boolean = false,
  ): ProfileReport {
    val legacyByKey = LinkedHashMap<DisplayProfile, CaptureResult>()
    val canonicalByKey = LinkedHashMap<DisplayProfile, DisplayProfile>()
    for ((profile, capture) in legacy) {
      val key = profile.displayKey()
      require(key !in legacyByKey) { "Two profiles are named ${profile.name}" }
      legacyByKey[key] = capture
      canonicalByKey[key] = profile
    }
    val migratedByKey = LinkedHashMap<DisplayProfile, CaptureResult>()
    for ((profile, capture) in migrated) {
      val key = profile.displayKey()
      require(key !in migratedByKey) { "Two profiles are named ${profile.name}" }
      migratedByKey[key] = capture
      val existing = canonicalByKey[key]
      if (existing == null) {
        canonicalByKey[key] = profile
      } else if (existing.screenOnly != profile.screenOnly) {
        canonicalByKey[key] = key
      }
    }
    val names = HashSet<String>()
    for (profile in canonicalByKey.values) {
      require(names.add(profile.name)) { "Two profiles are named ${profile.name}" }
    }
    val reports = LinkedHashMap<DisplayProfile, DiffReport>()
    val checks = ArrayList<Check>()
    for ((key, profile) in canonicalByKey) {
      val l = legacyByKey[key]
      val m = migratedByKey[key]
      val legacyValue = describe(profile, l)
      val migratedValue = describe(profile, m)
      val comparable = l != null && m != null && profile.matches(l) && profile.matches(m)
      val verdict = if (comparable) Verdict.MATCHED else Verdict.UNVERIFIED
      checks += Check("$PROFILE ${profile.name}", verdict, legacyValue, migratedValue)
      if (comparable) reports[profile] = Diff.diff(l, m, config, strict)
    }
    return ProfileReport(reports, checks)
  }

  /** Describes what was captured for [profile]: nothing, its conditions, or other conditions. */
  private fun describe(profile: DisplayProfile, capture: CaptureResult?): String =
    when {
      capture == null -> "not captured"
      profile.matches(capture) -> "captured on ${profile.description}"
      else -> "captured on ${DisplayProfile.describe(capture)}, not on ${profile.description}"
    }
}

/**
 * The result of comparing the captures of one screen under several display profiles.
 *
 * @property reports the report of each profile captured on both screens on its display, in the
 *   order of the profiles of the legacy screen and then of the migrated screen.
 * @property checks one check per profile, in the same order: [Verdict.MATCHED] when the profile was
 *   compared, [Verdict.UNVERIFIED] when it was captured on one screen only or on another display.
 */
class ProfileReport(val reports: Map<DisplayProfile, DiffReport>, val checks: List<Check>) {

  /**
   * The verdict of the screen over all profiles: [Verdict.UNMATCHED] if any profile's report is,
   * otherwise [Verdict.UNVERIFIED] if any report or check is, or if no profile was given;
   * [Verdict.MATCHED] only if every profile was compared and matched.
   */
  val verdict: Verdict =
    if (checks.isEmpty()) {
      Verdict.UNVERIFIED
    } else {
      Verdict.combine(reports.values.map { it.verdict } + checks.map { it.verdict })
    }

  /** The verdict of the checks of [category], over the same parts as [verdict]. */
  fun verdict(category: Category): Verdict {
    if (checks.isEmpty()) {
      return if (category == Category.COMPONENT) Verdict.UNVERIFIED else Verdict.MATCHED
    }
    return Verdict.combineCategory(
      reports.values.map { it.verdict(category) } +
        checks.filter { it.category == category }.map { it.verdict }
    )
  }

  /** The verdict for the developer: behavior and component, without style. */
  val developerVerdict: Verdict
    get() = Verdict.developer(::verdict)

  override fun toString(): String = "ProfileReport($verdict, $checks, $reports)"
}
