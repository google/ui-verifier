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
 * A region of the screen that responds to the user, as described to accessibility services.
 *
 * Both toolkits describe every interactive element to accessibility services with an
 * `AccessibilityNodeInfo`, which TalkBack relies on, so it says what the user can do without the
 * capture having to know what the element is (overview.md P2). The aspect holds only what that
 * contract says; it has no widget kind, role, or class, which differ between equivalent screens
 * (overview.md, "Verification Scope"). The diff reports affordances without deciding the verdict on
 * their actions and regions (docs/limitation.md, "Affordances do not decide the verdict"); the
 * toggle state of the elements that can be checked (docs/diff.md, "Toggle state") and the enabled
 * and focused states (docs/diff.md, "Enabled and focused state") decide.
 *
 * @property bounds the region that responds, in screen pixels.
 * @property actions what the user can do there, as the node info reports it (`isClickable`,
 *   `isLongClickable`, `isScrollable`, `isEditable`), also while the element is disabled.
 * @property enabled whether the element accepts the actions now (`isEnabled`).
 * @property checked the toggle state (`isChecked`) of an element that can be checked
 *   (`isCheckable`), or `null` for an element that cannot.
 * @property focused whether the element has the input focus (`isFocused`), for example a field that
 *   the screen focuses when it opens.
 * @property password whether the element is a password field (`isPassword`, Compose
 *   `SemanticsProperties.Password`). Exploration uses it to choose the values it types
 *   (`EditValueDictionary.forField`); the diff does not compare it here.
 * @property indeterminate whether a checkable element is in the tri-state indeterminate state
 *   (Compose `ToggleableState.Indeterminate`), distinct from both `checked = true` and `checked =
 *   false`.
 * @property inputConstraint character-level input restriction declared by a legacy View field's
 *   `InputType` (`AccessibilityNodeInfo.getInputType()`), or `null` for unconstrained text fields
 *   and non-editable elements. Exploration uses it to synthesize invalid/boundary inputs that
 *   exercise character filtering (`EditValueDictionary.constraintValues`); the diff does not
 *   compare it here.
 */
data class AffordanceAspect(
  override val nodeId: NodeId,
  override val bounds: PxRect,
  @ReportOnly override val provenance: String,
  val actions: Set<Action>,
  val enabled: Boolean,
  val checked: Boolean?,
  val focused: Boolean = false,
  val password: Boolean = false,
  val indeterminate: Boolean = false,
  val inputConstraint: InputConstraint? = null,
) : Aspect {
  override fun moved(dx: Float, dy: Float): AffordanceAspect = copy(bounds = bounds.moved(dx, dy))

  /** Something the user can do with an element. */
  enum class Action {
    CLICK,
    LONG_CLICK,
    SCROLL,
    EDIT,
  }

  /** Character-level input restriction declared on an editable field via Android `InputType`. */
  enum class InputConstraint {
    /** Unsigned integer (`TYPE_CLASS_NUMBER`). */
    NUMBER,

    /** Signed integer (`TYPE_CLASS_NUMBER | TYPE_NUMBER_FLAG_SIGNED`). */
    NUMBER_SIGNED,

    /** Unsigned decimal (`TYPE_CLASS_NUMBER | TYPE_NUMBER_FLAG_DECIMAL`). */
    NUMBER_DECIMAL,

    /** Signed decimal (`TYPE_CLASS_NUMBER | TYPE_NUMBER_FLAG_SIGNED | TYPE_NUMBER_FLAG_DECIMAL`). */
    NUMBER_SIGNED_DECIMAL,

    /** Phone number (`TYPE_CLASS_PHONE`). */
    PHONE,
  }
}
