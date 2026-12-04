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

import com.google.uiverification.aspect.LiveRegion
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.ScreenState
import java.util.Collections
import java.util.IdentityHashMap
import java.util.Locale

object AccessibilityDiff {
  const val CAPTURE = "accessibility capture"
  const val LABEL = "a11y label"
  const val ROLE = "a11y role"
  const val STATE = "a11y state"
  const val ENABLED = "a11y enabled"
  const val ACTIONS = "a11y actions"
  const val CLICK_LABEL = "a11y click label"
  const val LONG_CLICK_LABEL = "a11y long click label"
  const val CUSTOM_ACTIONS = "a11y custom actions"
  const val HEADING = "a11y heading"
  const val LIVE_REGION = "a11y live region"
  const val EDITABLE = "a11y editable"
  const val FIELD_NAME = "a11y field name"
  const val FIELD_VALUE = "a11y field value"
  const val PASSWORD = "a11y password"
  const val CONTENT_INVALID = "a11y content invalid"
  const val ERROR = "a11y error"
  const val FOCUS_GROUPING = "a11y focus grouping"
  const val MERGED = "a11y merged into"
  const val VIRTUAL = "a11y legacy virtual node not observed"
  const val TOUCH_TARGET = "a11y touch target"

  /**
   * The live regions of the first text spoken by both [a] and [b] whose effective live region
   * differs between the two stops, as `(of a, of b)`, or `null` if every shared spoken text has the
   * same effective live region. A stop may speak the same text more than once (for example once as
   * static text and once as an announcement); its effective live region for that text is the
   * strongest [LiveRegion] among those fragments (R12, R15). Iterating over shared texts in sorted
   * order makes the result symmetric: `liveRegionMismatch(b, a)` is always the swapped pair of
   * `liveRegionMismatch(a, b)`.
   */
  private fun liveRegionMismatch(a: FocusStop, b: FocusStop): Pair<LiveRegion, LiveRegion>? {
    val shared = a.fragments.map { it.text }.intersect(b.fragments.map { it.text }.toSet()).sorted()
    for (text in shared) {
      val regionA = a.fragments.filter { it.text == text }.maxOf { it.liveRegion }
      val regionB = b.fragments.filter { it.text == text }.maxOf { it.liveRegion }
      if (regionA != regionB) return regionA to regionB
    }
    return null
  }

  /**
   * What [compare] found.
   *
   * @property findings deciding in strict mode, report-only in report mode.
   * @property notes always report-only (touch target).
   * @property screenChecks the capture check, if a snapshot is missing.
   * @property pairs the node ids of the stops paired by their names (fields, role and words, or
   *   words), not by their place alone, for [SelectorDiff].
   */
  class Result(
    val findings: List<Finding>,
    val notes: List<Finding>,
    val screenChecks: List<Check>,
    val pairs: Set<Pair<NodeId, NodeId>> = emptySet(),
  )

  fun compare(
    legacy: ScreenState,
    migrated: ScreenState,
    legacyLocales: String?,
    migratedLocales: String?,
    density: Float,
  ): Result {
    if (legacy.accessibility == null || migrated.accessibility == null) {
      fun present(s: ScreenState) =
        if (s.accessibility != null) "recorded"
        else "not recorded (capture with -Dui_verification.accessibility=true)"

      return Result(
        emptyList(),
        emptyList(),
        listOf(
          Check(
            CAPTURE,
            Verdict.UNVERIFIED,
            present(legacy),
            present(migrated),
            Category.ACCESSIBILITY,
          )
        ),
      )
    }

    val en = isEn(legacyLocales) && isEn(migratedLocales)
    val l = AccessibilityStops.build(legacy)
    val m = AccessibilityStops.build(migrated)

    // Fields first, by their names (hint, label, description, and spoken words): an empty legacy
    // field speaks no words and keeps its hint as its name, while an empty Compose field speaks
    // its placeholder. The rounds below would pair the legacy field by its place (the overlap
    // round of AspectMatcher.match, or r3) with a clickable box that wraps the Compose field and
    // has its bounds. Fields that share no name and overlap still pair with each other.
    val rf =
      AspectMatcher.matchSimilar(l.filter { it.editable }, m.filter { it.editable }) { a, b ->
        a.nameCandidates.any { it in b.nameCandidates }
      }
    val fieldsL = Collections.newSetFromMap(IdentityHashMap<FocusStop, Boolean>())
    val fieldsM = Collections.newSetFromMap(IdentityHashMap<FocusStop, Boolean>())
    for (match in rf.matches) {
      fieldsL += match.legacy
      fieldsM += match.migrated
    }

    val r1 =
      AspectMatcher.match(l.filter { it !in fieldsL }, m.filter { it !in fieldsM }) {
        "${it.roleDescription ?: it.role.name}|${it.words.joinToString(" ")}|${it.clickable}"
      }
    val r2 =
      AspectMatcher.match(
        r1.unmatchedLegacy.filter { it.words.isNotEmpty() },
        r1.unmatchedMigrated.filter { it.words.isNotEmpty() },
      ) {
        it.words.joinToString(" ")
      }

    val restL = r1.unmatchedLegacy.filter { it.words.isEmpty() } + r2.unmatchedLegacy
    val restM = r1.unmatchedMigrated.filter { it.words.isEmpty() } + r2.unmatchedMigrated

    val r3 = AspectMatcher.matchSimilar(restL, restM) { a, b -> coLocated(a.bounds, b.bounds) }

    val pairs = rf.matches + r1.matches + r2.matches + r3.matches
    val unL = r3.unmatchedLegacy.toMutableList()
    val unM = r3.unmatchedMigrated.toMutableList()

    val findings = ArrayList<Finding>()
    val notes = ArrayList<Finding>()

    for (match in pairs) {
      val lu = match.legacy
      val mu = match.migrated
      findings.add(comparePair(lu, mu, en, m))
      touchNote(lu, mu, density)?.let { notes.add(it) }
    }

    // Absorption (R12)
    val partner = IdentityHashMap<FocusStop, FocusStop>()
    for (match in pairs) {
      partner[match.legacy] = match.migrated
      partner[match.migrated] = match.legacy
    }
    unL.removeAll(absorb(unL, m, partner, findings, stopsAreLegacy = true))
    unM.removeAll(absorb(unM, l, partner, findings, stopsAreLegacy = false))

    // Focus grouping
    val (groupedL, partsM) = group(unL, unM, findings, stopsAreLegacy = true)
    unL.removeAll(groupedL)
    unM.removeAll(partsM)
    val (groupedM, partsL) = group(unM, unL, findings, stopsAreLegacy = false)
    unM.removeAll(groupedM)
    unL.removeAll(partsL)

    // Virtual (R13)
    val virtualM = HashSet<FocusStop>()
    val legacyVirtualNodes =
      legacy.accessibility?.nodes?.filter { !it.hidden && it.virtualChildren } ?: emptyList()
    for (y in unM) {
      val center = y.bounds.center
      val inVirtual = legacyVirtualNodes.any { it.bounds.containsInclusive(center) }
      if (inVirtual) {
        findings.add(
          Finding(
            null,
            y,
            listOf(Check(VIRTUAL, Verdict.UNVERIFIED, null, null, Category.ACCESSIBILITY)),
          )
        )
        virtualM.add(y)
      }
    }
    unM.removeAll(virtualM)

    // Missing and unexpected
    for (x in unL) {
      findings.add(
        Finding(
          x,
          null,
          listOf(Check(Finding.MISSING, Verdict.UNMATCHED, null, null, Category.ACCESSIBILITY)),
        )
      )
    }
    for (y in unM) {
      findings.add(
        Finding(
          null,
          y,
          listOf(Check(Finding.UNEXPECTED, Verdict.UNMATCHED, null, null, Category.ACCESSIBILITY)),
        )
      )
    }

    val namedPairs =
      (rf.matches + r1.matches + r2.matches).map { it.legacy.nodeId to it.migrated.nodeId }.toSet()
    return Result(findings, notes, emptyList(), namedPairs)
  }

  private fun comparePair(
    l: FocusStop,
    m: FocusStop,
    en: Boolean,
    migratedStops: List<FocusStop>,
  ): Finding {
    fun c(dim: String, equal: Boolean, lv: String?, mv: String?) =
      Check(dim, if (equal) Verdict.MATCHED else Verdict.UNMATCHED, lv, mv, Category.ACCESSIBILITY)

    fun uo(dim: String, lv: String?, mv: String?) =
      Check(dim, Verdict.UNOBSERVABLE, lv, mv, Category.ACCESSIBILITY)

    val checks = ArrayList<Check>()

    // 1. Label (only when neither is editable)
    if (!l.editable && !m.editable) {
      checks.add(c(LABEL, l.words == m.words, quote(l.label), quote(m.label)))
    }

    // 2. Role (R5, R6)
    if (l.role == RoleToken.UNKNOWN || m.role == RoleToken.UNKNOWN) {
      checks.add(uo(ROLE, word(l.role), word(m.role)))
    } else {
      val ls = l.roleDescription
      val ms = m.roleDescription
      when {
        ls == null && ms == null -> {
          checks.add(c(ROLE, l.role == m.role, word(l.role), word(m.role)))
        }
        ls != null && ms != null -> {
          checks.add(c(ROLE, ls.equals(ms, ignoreCase = true), quote(ls), quote(ms)))
        }
        else -> {
          val (desc, token) =
            if (ls != null) {
              Pair(ls, m.role)
            } else {
              Pair(checkNotNull(ms) { "One side has a role description" }, l.role)
            }
          if (!en) {
            checks.add(uo(ROLE, ls?.let(::quote) ?: word(l.role), ms?.let(::quote) ?: word(m.role)))
          } else {
            val matches = token.spokenEn != null && desc.equals(token.spokenEn, ignoreCase = true)
            checks.add(
              c(ROLE, matches, ls?.let(::quote) ?: word(l.role), ms?.let(::quote) ?: word(m.role))
            )
          }
        }
      }
    }

    // 3. State (R7)
    val ls =
      if (l.state == StateToken.FALSE_FROM_SELECTED) {
        if (m.state == StateToken.NONE) StateToken.NONE else StateToken.FALSE
      } else l.state
    val ms =
      if (m.state == StateToken.FALSE_FROM_SELECTED) {
        if (l.state == StateToken.NONE) StateToken.NONE else StateToken.FALSE
      } else m.state
    checks.add(c(STATE, ls == ms, ls.name.lowercase(Locale.ROOT), ms.name.lowercase(Locale.ROOT)))

    // 4. Enabled
    checks.add(c(ENABLED, l.enabled == m.enabled, l.enabled.toString(), m.enabled.toString()))

    // 5. Actions (R8)
    val radioOrTabOn =
      (l.role == RoleToken.RADIO_BUTTON ||
        l.role == RoleToken.TAB ||
        m.role == RoleToken.RADIO_BUTTON ||
        m.role == RoleToken.TAB) && (l.state == StateToken.TRUE || m.state == StateToken.TRUE)
    val actionsMatch =
      (radioOrTabOn || l.clickable == m.clickable) && l.longClickable == m.longClickable
    checks.add(c(ACTIONS, actionsMatch, describeActions(l), describeActions(m)))

    // 6. Action labels (if both enabled)
    if (l.enabled && m.enabled) {
      if (l.clickLabel != null || m.clickLabel != null) {
        checks.add(
          c(
            CLICK_LABEL,
            l.clickLabel == m.clickLabel,
            quoteOrNone(l.clickLabel),
            quoteOrNone(m.clickLabel),
          )
        )
      }
      if (l.longClickLabel != null || m.longClickLabel != null) {
        checks.add(
          c(
            LONG_CLICK_LABEL,
            l.longClickLabel == m.longClickLabel,
            quoteOrNone(l.longClickLabel),
            quoteOrNone(m.longClickLabel),
          )
        )
      }
    }

    // 7. Custom actions
    if (l.customActions.isNotEmpty() || m.customActions.isNotEmpty()) {
      checks.add(
        c(
          CUSTOM_ACTIONS,
          l.customActions == m.customActions,
          l.customActions.toString(),
          m.customActions.toString(),
        )
      )
    }

    // 8. Heading
    checks.add(c(HEADING, l.heading == m.heading, l.heading.toString(), m.heading.toString()))

    // 9. Live region: of the roots, then of the fragments both stops speak (R15), so that a live
    // region on a merged child is compared too.
    val fragmentRegions = liveRegionMismatch(l, m)
    val (lRegion, mRegion) =
      if (l.liveRegion != m.liveRegion || fragmentRegions == null) l.liveRegion to m.liveRegion
      else fragmentRegions
    checks.add(
      c(
        LIVE_REGION,
        lRegion == mRegion,
        lRegion.name.lowercase(Locale.ROOT),
        mRegion.name.lowercase(Locale.ROOT),
      )
    )

    // 10. Editable
    checks.add(c(EDITABLE, l.editable == m.editable, l.editable.toString(), m.editable.toString()))
    if (l.editable && m.editable) {
      val nameMatch =
        l.fieldName == m.fieldName ||
          (l.fieldName != null &&
            m.fieldName != null &&
            l.fieldName in m.nameCandidates &&
            m.fieldName in l.nameCandidates)
      checks.add(c(FIELD_NAME, nameMatch, quoteOrNone(l.fieldName), quoteOrNone(m.fieldName)))
      checks.add(c(FIELD_VALUE, l.value == m.value, quoteOrNone(l.value), quoteOrNone(m.value)))
      checks.add(
        c(PASSWORD, l.password == m.password, l.password.toString(), m.password.toString())
      )
      checks.add(
        c(
          CONTENT_INVALID,
          l.contentInvalid == m.contentInvalid,
          l.contentInvalid.toString(),
          m.contentInvalid.toString(),
        )
      )
      if (l.contentInvalid && l.error != null) {
        val errorMatch =
          l.error == m.error ||
            m.fragments.any { it.text == l.error } ||
            migratedStops.any { it.label == l.error }
        checks.add(c(ERROR, errorMatch, quote(l.error), quoteOrNone(m.error)))
      }
    }

    return Finding(l, m, checks)
  }

  /** Android's 48 dp minimum touch target size. */
  private const val MIN_TOUCH_TARGET_DP = 48f

  /** Rounding slack (1 dp) subtracted from [MIN_TOUCH_TARGET_DP] so sub-dp rounding is ignored. */
  private const val TOUCH_TARGET_ROUNDING_DP = 1f

  private fun touchNote(l: FocusStop, m: FocusStop, density: Float): Finding? {
    if (l.touchRegion == null || m.touchRegion == null) return null
    if (!l.clickable && !l.longClickable && !l.editable) return null
    val minL = minOf(l.touchRegion.width, l.touchRegion.height)
    val minM = minOf(m.touchRegion.width, m.touchRegion.height)
    val limit = (MIN_TOUCH_TARGET_DP - TOUCH_TARGET_ROUNDING_DP) * density
    if (minL >= limit && minM < limit) {
      return Finding(
        l,
        m,
        listOf(
          Check(TOUCH_TARGET, Verdict.UNMATCHED, "${minL}px", "${minM}px", Category.ACCESSIBILITY)
        ),
      )
    }
    return null
  }

  /** ([legacy], [migrated]) of [own], a value of the side [ownIsLegacy] says, and [other]. */
  private fun <T> sides(own: T, other: T, ownIsLegacy: Boolean): Pair<T, T> =
    if (ownIsLegacy) own to other else other to own

  /**
   * Absorption (R12): merges each text-only stop of [stops] into the first stop of [others] that
   * holds its center and speaks all its texts, with a [MERGED] check, or a [LIVE_REGION] check if a
   * fragment changes its live region. A stop is not merged into a stop whose [partner] (the stop it
   * is paired with on the side of [stops]) already speaks those texts: that side then speaks them
   * twice. [stopsAreLegacy] says which side [stops] are. Returns the merged stops.
   */
  private fun absorb(
    stops: List<FocusStop>,
    others: List<FocusStop>,
    partner: Map<FocusStop, FocusStop>,
    findings: MutableList<Finding>,
    stopsAreLegacy: Boolean,
  ): Set<FocusStop> {
    val absorbed = HashSet<FocusStop>()
    for (x in stops) {
      if (!textOnly(x)) continue
      val center = x.bounds.center
      fun speaksAll(stop: FocusStop): Boolean =
        x.fragments.all { xf -> stop.fragments.any { yf -> yf.text == xf.text } }
      val y =
        others.firstOrNull { cand ->
          cand.bounds.containsInclusive(center) &&
            speaksAll(cand) &&
            partner[cand]?.let { speaksAll(it) } != true
        } ?: continue
      val (legacy, migrated) = sides(x, y, stopsAreLegacy)
      val mismatch = liveRegionMismatch(x, y)
      val check =
        if (mismatch == null) {
          Check(
            MERGED,
            Verdict.MATCHED,
            quote(legacy.label),
            quote(migrated.label),
            Category.ACCESSIBILITY,
          )
        } else {
          val (legacyRegion, migratedRegion) =
            sides(mismatch.first, mismatch.second, stopsAreLegacy)
          Check(
            LIVE_REGION,
            Verdict.UNMATCHED,
            legacyRegion.name.lowercase(Locale.ROOT),
            migratedRegion.name.lowercase(Locale.ROOT),
            Category.ACCESSIBILITY,
          )
        }
      findings.add(Finding(legacy, migrated, listOf(check)))
      absorbed.add(x)
    }
    return absorbed
  }

  private fun describeActions(s: FocusStop): String {
    val list = ArrayList<String>()
    if (s.clickable) list.add("CLICK")
    if (s.longClickable) list.add("LONG_CLICK")
    return list.toString()
  }

  /**
   * Focus grouping: each stop of [stops] whose words are those of two or more stops of [others]
   * centered inside it, in reading order, is one stop where the other side has several, with a
   * [FOCUS_GROUPING] finding. [stopsAreLegacy] says which side [stops] are. Returns the grouped
   * stops of [stops] and their parts of [others].
   */
  private fun group(
    stops: List<FocusStop>,
    others: List<FocusStop>,
    findings: MutableList<Finding>,
    stopsAreLegacy: Boolean,
  ): Pair<Set<FocusStop>, Set<FocusStop>> {
    val grouped = HashSet<FocusStop>()
    val parts = HashSet<FocusStop>()
    for (x in stops) {
      if (x.words.isEmpty()) continue
      val inside =
        others
          .filter { cand ->
            cand !in parts &&
              cand.words.isNotEmpty() &&
              x.bounds.containsInclusive(cand.bounds.center)
          }
          .sortedWith(compareBy({ it.bounds.top }, { it.bounds.left }))
      if (inside.size < 2 || x.words != inside.flatMap { it.words }) continue
      val one = "1 stop: \"${x.label}\""
      val several = "${inside.size} stops: " + inside.joinToString(" | ") { "\"${it.label}\"" }
      val (legacy, migrated) = sides<FocusStop?>(x, null, stopsAreLegacy)
      val (legacyValue, migratedValue) = sides(one, several, stopsAreLegacy)
      findings.add(
        Finding(
          legacy,
          migrated,
          listOf(
            Check(
              FOCUS_GROUPING,
              Verdict.UNMATCHED,
              legacyValue,
              migratedValue,
              Category.ACCESSIBILITY,
            )
          ),
        )
      )
      grouped.add(x)
      parts.addAll(inside)
    }
    return grouped to parts
  }

  /**
   * Whether [u] speaks text and nothing else. A stop that speaks nothing is not text-only: every
   * stop would speak all of its (no) texts, so it could be merged anywhere.
   */
  private fun textOnly(u: FocusStop): Boolean =
    u.fragments.isNotEmpty() &&
      u.role == RoleToken.NONE &&
      !u.clickable &&
      !u.longClickable &&
      u.customActions.isEmpty() &&
      u.state == StateToken.NONE &&
      !u.heading &&
      !u.editable

  private fun word(role: RoleToken): String = role.spokenEn ?: "none"

  internal fun quote(s: String): String = "\"$s\""

  internal fun quoteOrNone(s: String?): String = if (s == null) "none" else quote(s)

  private fun isEn(s: String?): Boolean =
    s != null && (s == "en" || s.startsWith("en-") || s.startsWith("en_") || s.startsWith("en,"))

  /**
   * Whether [a] and [b] are co-located: they overlap and each holds the other's center (distinct
   * from [Tolerances.samePlace], which compares all four edges within pixel tolerance). Also used
   * by [SelectorDiff].
   */
  internal fun coLocated(a: PxRect, b: PxRect): Boolean =
    a overlaps b && a.containsInclusive(b.center) && b.containsInclusive(a.center)
}
