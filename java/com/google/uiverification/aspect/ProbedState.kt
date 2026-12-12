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
 * The screen captured with the emptiness of every text field flipped (state B), next to the screen
 * as it is (state A, [CaptureResult.state]).
 *
 * The diff compares the legacy screen's state A with the migrated screen's state A, and the legacy
 * screen's state B with the migrated screen's state B. A capture without a probed state leaves what
 * the fields draw depending on their emptiness unverified.
 *
 * @property state state B, of the same type as state A.
 * @property fields the fields that were probed, in capture order. The diff compares only their
 *   number across the two screens: a field probed on one screen only makes the `probed fields`
 *   screen check `UNMATCHED`, and when neither screen probed a field, state B is not compared.
 *   [ProbedField.accepted] sets [unverified]. The fields are written to the JSON dump with their
 *   node ids in state A, so that a reader can tell which fields were probed; the diff does not use
 *   the ids to look up aspects.
 * @property unverified why state B as a whole is not reliable, or `null` if it is: the screen did
 *   not settle, or a field did not accept its probe text. The diff must then report state B as
 *   unverified rather than compare it.
 * @property restored whether the screen was set back to state A after the capture, judged by a
 *   capture equal to state A. It concerns the live screen (for example before an interaction
 *   trace), not the comparison.
 * @property restoreFailureReason why [restored] is `false` (for example a popup window left open,
 *   changed text, or failure to settle), or `null` when [restored] is `true` or when no detail was
 *   recorded.
 */
data class ProbedState(
  val state: ScreenState,
  val fields: List<ProbedField>,
  val unverified: String?,
  val restored: Boolean,
  val restoreFailureReason: String? = null,
) {
  init {
    if (restored) {
      require(restoreFailureReason == null) {
        "restoreFailureReason must be null when restored is true: $restoreFailureReason"
      }
    }
  }
}

/**
 * One text field of a probed screen.
 *
 * @property nodeId the field's node in state A.
 * @property probe the text set into the field: a probe text into an empty field, or the empty text
 *   to clear a non-empty field.
 * @property accepted whether the field took [probe] exactly.
 */
data class ProbedField(val nodeId: NodeId, val probe: String, val accepted: Boolean)
