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

package com.google.uiverification.marker

import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsConfiguration
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.semantics

private val verifierSkipKey: SemanticsPropertyKey<Skip> = SemanticsPropertyKey("VerifierSkip")

/**
 * The semantics property that [Modifier.verifierSkip] sets. It is a typed key, not a `testTag`, so
 * it cannot collide with an app's tags, and it stays valid when the test is reused after the
 * migration.
 */
val VerifierSkip.Key: SemanticsPropertyKey<Skip>
  get() = verifierSkipKey

/** Returns what the semantics properties set directly on a node skip, or `null` if none. */
fun VerifierSkip.of(configuration: SemanticsConfiguration): Skip? =
  configuration.getOrElseNullable(verifierSkipKey) { null }

/**
 * Marks this composable, with its content, for the UI Verification Oracle to skip [skip] (see
 * [VerifierSkip]). Without an argument, everything is skipped and the content is not captured.
 */
fun Modifier.verifierSkip(skip: Skip = Skip.ALL): Modifier {
  require(!skip.isEmpty) { "A marker must skip at least one category" }
  return semantics { this[verifierSkipKey] = skip }
}
