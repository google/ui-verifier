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

package com.google.uiverification.aspect

/**
 * The test selectors of one screen state, recorded only with
 * `-Dui_verification.test_selectors=true`.
 */
data class SelectorSnapshot(val entries: List<SelectorEntry>)

/**
 * One test selector of a node: a View id or a Compose test tag.
 *
 * @property nodeId the node that carries the selector.
 * @property name the View id's resource entry name (`login_button`) or the Compose test tag.
 * @property kind whether [name] is a View id or a Compose test tag.
 * @property asResourceId whether UiAutomator sees it as `viewIdResourceName`: always for a View id;
 *   for a tag, when the node or an ancestor sets `testTagsAsResourceId = true`.
 */
data class SelectorEntry(
  val nodeId: NodeId,
  val name: String,
  val kind: Kind,
  val asResourceId: Boolean,
) {
  /** Whether the selector is a View id or a Compose test tag. */
  enum class Kind {
    VIEW_ID,
    TEST_TAG,
  }
}
