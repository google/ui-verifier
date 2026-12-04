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

import com.google.uiverification.aspect.ContentDescriptionAspect

/**
 * Pairs content descriptions and compares the pairs by their characters, exactly: a screen reader
 * speaks them as they are. The region only pairs a description with its counterpart and is not
 * compared; the element it belongs to is compared through what it draws (docs/diff.md, "Content
 * descriptions").
 */
object ContentDescriptionDiff {

  /** The dimension of the check of a paired description. */
  const val DESCRIPTION = "content description"

  /** The content [AspectMatcher] pairs descriptions by: the description itself. */
  fun content(aspect: ContentDescriptionAspect): String = aspect.description

  /**
   * Pairs [legacy] with [migrated] in three rounds: equal descriptions, scoped by [scope] as in
   * [AspectMatcher.match], and then descriptions whose bounds overlap by at least
   * [AspectMatcher.MIN_IOU] ([AspectMatcher.match]); then, of the descriptions left, those whose
   * bounds share any area, with the smallest total distance between their centers. The last round
   * is needed because the node that holds the same description is often of another size on the
   * other toolkit, for example a 48 dp `ImageButton` against the 24 dp `Icon` inside an
   * `IconButton`, so that a changed description is one finding rather than a missing and an
   * unexpected one.
   */
  fun pair(
    legacy: List<ContentDescriptionAspect>,
    migrated: List<ContentDescriptionAspect>,
    scope: AnchorScope = AnchorScope.NONE,
  ): AspectMatcher.Result<ContentDescriptionAspect> {
    val first = AspectMatcher.match(legacy, migrated, scope, ::content)
    val rest =
      AspectMatcher.matchSimilar(first.unmatchedLegacy, first.unmatchedMigrated) { l, m ->
        l.bounds overlaps m.bounds
      }
    return AspectMatcher.Result(
      first.matches + rest.matches,
      rest.unmatchedLegacy,
      rest.unmatchedMigrated,
    )
  }

  fun compare(legacy: ContentDescriptionAspect, migrated: ContentDescriptionAspect): Finding =
    Finding(
      legacy,
      migrated,
      listOf(
        Check(
          DESCRIPTION,
          if (legacy.description == migrated.description) Verdict.MATCHED else Verdict.UNMATCHED,
          legacy.description,
          migrated.description,
        )
      ),
    )
}
