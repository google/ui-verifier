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
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.ReportOnly
import com.google.uiverification.aspect.ScreenState
import com.google.uiverification.aspect.SelectorEntry
import com.google.uiverification.aspect.TextAspect
import java.util.Collections
import java.util.IdentityHashMap

/**
 * Compares legacy View resource IDs against migrated View IDs and Compose `testTag`s
 * (docs/accessibility.md).
 *
 * When [DiffConfig.testSelectorIds] is configured, checks every legacy `VIEW_ID` entry whose name
 * is in that allowlist; otherwise (in [DiffConfig.Mode.REPORT]), derives candidate legacy `VIEW_ID`
 * entries from accessibility focus-stop roots and nodes with text or affordance aspects. The legacy
 * selectors of one name are paired one to one with the migrated `VIEW_ID`s or `TEST_TAG`s of that
 * name (optionally requiring `testTagsAsResourceId` when [DiffConfig.testSelectorsUiAutomator] is
 * enabled): by accessibility stop ([AccessibilityDiff.Result.pairs]) first, then as repeated
 * content ([AspectMatcher.match] scoped by [AnchorScope]), so a row id that every list row repeats
 * pairs row by row. A pair is found when its stops are paired or it is co-located
 * ([AccessibilityDiff.coLocated]), and moved otherwise; a legacy selector left over is missing, and
 * a migrated one left over (more migrated elements answer to the name than legacy ones) is
 * ambiguous.
 */
object SelectorDiff {
  /** Screen check dimension when a test-selector snapshot is missing on either side. */
  const val CAPTURE = "test selectors capture"

  /** Check dimension when a legacy selector has no matching migrated candidate. */
  const val MISSING = "selector missing"

  /** Check dimension when more migrated elements answer to a selector name than legacy ones. */
  const val AMBIGUOUS = "selector ambiguous"

  /** Check dimension when a legacy selector pairs with a candidate at a different place/stop. */
  const val MOVED = "selector moved"

  /** Check dimension when a legacy selector pairs with a candidate at the same stop or place. */
  const val FOUND = "selector found"

  /**
   * What [compare] found.
   *
   * @property findings deciding in strict mode, report-only in report mode.
   * @property screenChecks screen-level checks when snapshots or required selector IDs are missing.
   */
  class Result(val findings: List<Finding>, val screenChecks: List<Check>)

  /**
   * An [Aspect] wrapper around a [SelectorEntry] so selector findings carry node IDs, bounds, and
   * report-only provenance.
   *
   * @property entry the underlying captured selector record.
   * @property bounds screen bounds of [entry]'s node.
   * @property isCandidate whether [entry] is only a candidate selector: the run declared no
   *   `test_selector_ids`, so every captured id or tag is compared, and reports call it a
   *   "candidate selector". It is set on both sides; it is not the migrated entries that may match
   *   a legacy one, which [compare] calls its candidates.
   */
  class SelectorAspect(
    val entry: SelectorEntry,
    override val bounds: PxRect,
    val isCandidate: Boolean = false,
  ) : Aspect {
    override val nodeId: NodeId
      get() = entry.nodeId

    @ReportOnly
    override val provenance: String
      get() = if (isCandidate) "candidate selector ${entry.name}" else "selector ${entry.name}"

    override fun moved(dx: Float, dy: Float): SelectorAspect =
      SelectorAspect(entry, bounds.moved(dx, dy), isCandidate)
  }

  /**
   * Compares test selectors between [legacy] and [migrated] under [config], using [a11yPairs] (node
   * pairs matched by accessibility stop name) alongside [AccessibilityDiff.coLocated].
   */
  fun compare(
    legacy: ScreenState,
    migrated: ScreenState,
    config: DiffConfig,
    a11yPairs: Collection<Pair<NodeId, NodeId>>,
  ): Result {
    val legSel = legacy.selectors
    val migSel = migrated.selectors
    if (legSel == null || migSel == null) {
      fun present(s: ScreenState) =
        if (s.selectors != null) "recorded"
        else "not recorded (capture with -Dui_verification.test_selectors=true)"

      return Result(
        emptyList(),
        listOf(
          Check(
            CAPTURE,
            Verdict.UNVERIFIED,
            present(legacy),
            present(migrated),
            Category.TEST_SELECTOR,
          )
        ),
      )
    }

    if (config.testSelectors == DiffConfig.Mode.STRICT && config.testSelectorIds == null) {
      return Result(
        emptyList(),
        listOf(
          Check(
            "test selector ids required",
            Verdict.UNVERIFIED,
            "not set",
            "strict test-selector mode requires ui.verifier.test_selector_ids",
            Category.TEST_SELECTOR,
          )
        ),
      )
    }

    val legacyEntries = legSel.entries
    val migratedEntries = migSel.entries
    val isCandidate = config.testSelectorIds == null

    val universe: List<SelectorEntry> =
      if (config.testSelectorIds != null) {
        legacyEntries.filter {
          it.kind == SelectorEntry.Kind.VIEW_ID && it.name in config.testSelectorIds
        }
      } else {
        val stopRoots = AccessibilityStops.build(legacy).map { it.nodeId }.toSet()
        val hasAffordanceOrText =
          legacy.aspects
            .filter { it is AffordanceAspect || it is TextAspect }
            .map { it.nodeId }
            .toSet()
        legacyEntries.filter {
          it.kind == SelectorEntry.Kind.VIEW_ID &&
            (it.nodeId in stopRoots || it.nodeId in hasAffordanceOrText)
        }
      }

    fun bounds(state: ScreenState, id: NodeId): PxRect =
      state.nodes.find { it.id == id }?.bounds ?: PxRect(0f, 0f, 0f, 0f)

    val inUniverse = universe.toSet()
    val a11yPaired = a11yPairs.toSet()
    val scope = AnchorScope.of(legacy, migrated)
    val findings = ArrayList<Finding>()
    for (name in universe.map { it.name }.distinct()) {
      // Every legacy entry of the name takes part in the pairing, also one that the universe
      // leaves out, so that it keeps its own migrated counterpart instead of leaving it to another
      // entry or to the surplus below; only the entries of the universe are reported.
      val legacyGroup =
        legacyEntries
          .filter { it.kind == SelectorEntry.Kind.VIEW_ID && it.name == name }
          .map { SelectorAspect(it, bounds(legacy, it.nodeId), isCandidate = isCandidate) }
      val candidates =
        migratedEntries
          .filter { matchesName(it, name) }
          .filter { !config.testSelectorsUiAutomator || it.asResourceId }
          .map { SelectorAspect(it, bounds(migrated, it.nodeId), isCandidate = isCandidate) }
      val pairing = pair(name, legacyGroup, candidates, a11yPaired, scope)
      for (legacyAspect in legacyGroup) {
        if (legacyAspect.entry !in inUniverse) continue
        val cand = pairing.partners[legacyAspect]
        val check =
          when {
            cand == null ->
              Check(
                MISSING,
                Verdict.UNMATCHED,
                AccessibilityDiff.quote(name),
                null,
                Category.TEST_SELECTOR,
              )
            (legacyAspect.nodeId to cand.nodeId) in a11yPaired ||
              AccessibilityDiff.coLocated(legacyAspect.bounds, cand.bounds) ->
              Check(
                FOUND,
                Verdict.MATCHED,
                AccessibilityDiff.quote(name),
                AccessibilityDiff.quote(cand.entry.name),
                Category.TEST_SELECTOR,
              )
            else ->
              Check(
                MOVED,
                Verdict.UNMATCHED,
                AccessibilityDiff.quote(name),
                AccessibilityDiff.quote(cand.entry.name),
                Category.TEST_SELECTOR,
              )
          }
        findings.add(Finding(legacyAspect, cand, listOf(check)))
      }
      // More migrated elements answer to the name than legacy ones: a test that finds the legacy
      // elements by it finds one more on the migrated screen.
      for (cand in pairing.surplus) {
        val check =
          Check(
            AMBIGUOUS,
            Verdict.UNMATCHED,
            "${legacyGroup.size} legacy ${AccessibilityDiff.quote(name)}",
            "${candidates.size} candidates",
            Category.TEST_SELECTOR,
          )
        findings.add(Finding(null, cand, listOf(check)))
      }
    }

    return Result(findings, emptyList())
  }

  /** Whether the migrated [cand] answers to the legacy View id [name]. */
  private fun matchesName(cand: SelectorEntry, name: String): Boolean =
    when (cand.kind) {
      SelectorEntry.Kind.VIEW_ID -> cand.name == name
      // A test-tag string, not a class name
      SelectorEntry.Kind.TEST_TAG -> cand.name == name || cand.name.endsWith(":id/$name")
    }

  /**
   * How [pair] paired the legacy entries of one name with its migrated candidates.
   *
   * @property partners the candidate of each paired legacy entry, by identity.
   * @property surplus the candidates left over, in input order; empty unless there are more
   *   candidates than legacy entries.
   */
  private class Pairing(
    val partners: Map<SelectorAspect, SelectorAspect>,
    val surplus: List<SelectorAspect>,
  )

  /**
   * Pairs the [legacy] entries of one name with its migrated [candidates], one to one. A legacy
   * entry and a candidate whose nodes the accessibility diff paired ([a11yPairs]) pair first, when
   * neither has another such partner among them. The rest pair as every repeated content does
   * ([AspectMatcher.match] with [scope]): within the rows that [AnchorScope] pairs first, then by
   * the least total distance between their centers. So the `title` id of each of N list rows pairs
   * with the `title` of its own row, and a name that legacy shows once pairs with its one candidate
   * however far it moved. All of them have the content [name], so the matcher's overlap round,
   * which pairs different contents, pairs nothing.
   */
  private fun pair(
    name: String,
    legacy: List<SelectorAspect>,
    candidates: List<SelectorAspect>,
    a11yPairs: Set<Pair<NodeId, NodeId>>,
    scope: AnchorScope,
  ): Pairing {
    val partners = IdentityHashMap<SelectorAspect, SelectorAspect>()
    val taken = Collections.newSetFromMap(IdentityHashMap<SelectorAspect, Boolean>())
    for (l in legacy) {
      val cand = candidates.singleOrNull { (l.nodeId to it.nodeId) in a11yPairs } ?: continue
      if (legacy.count { (it.nodeId to cand.nodeId) in a11yPairs } != 1) continue
      partners[l] = cand
      taken.add(cand)
    }
    val rest =
      AspectMatcher.match(
        legacy.filter { it !in partners },
        candidates.filter { it !in taken },
        scope,
      ) { _ ->
        name
      }
    for (match in rest.matches) {
      partners[match.legacy] = match.migrated
      taken.add(match.migrated)
    }
    return Pairing(partners, candidates.filter { it !in taken })
  }
}
