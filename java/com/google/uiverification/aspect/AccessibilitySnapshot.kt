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
 * What the accessibility API of each toolkit says about every captured node of one screen state,
 * recorded only with `-Dui_verification.accessibility=true`. Raw values; the diff builds focus
 * stops from them (docs/accessibility.md).
 *
 * @property nodes one record per captured node with accessibility data, in the order of
 *   [ScreenState.nodes].
 */
data class AccessibilitySnapshot(val nodes: List<A11yNode>) {
  /** Returns a copy with every node's bounds shifted by `([dx], [dy])` pixels. */
  fun moved(dx: Float, dy: Float): AccessibilitySnapshot =
    AccessibilitySnapshot(nodes.map { it.moved(dx, dy) })
}

/** A Compose `Role`, mapped by the capture with `when` (never via `Role.toString()`). */
enum class ComposeRole {
  BUTTON,
  CHECKBOX,
  SWITCH,
  RADIO_BUTTON,
  TAB,
  IMAGE,
  DROPDOWN_LIST,
  OTHER,
}

/** How accessibility services announce changes to a node's content while it stays on screen. */
enum class LiveRegion {
  /** Updates are not announced automatically. */
  NONE,

  /** Updates are announced when the user is idle. */
  POLITE,

  /** Updates interrupt current speech immediately. */
  ASSERTIVE,
}

/** One action of the closed v1 set. */
data class A11yAction(val kind: Kind, val label: String? = null) {
  /** Which action: a click, a long click, or a custom action named by [label]. */
  enum class Kind {
    CLICK,
    LONG_CLICK,
    CUSTOM,
  }
}

/**
 * The accessibility record of one node. Strings as the toolkit reports them; `null` if absent.
 *
 * @property compose whether the node comes from a Compose tree rather than a View.
 * @property hidden a screen reader does not reach the node: it is hidden from accessibility, or it
 *   is a Compose node that its host's provider does not describe because siblings drawn above cover
 *   it (docs/accessibility.md, "Covered Compose nodes").
 * @property mergesDescendants whether the node merges the semantics of its unmerged descendants
 *   (`SemanticsConfiguration.isMergingSemanticsOfDescendants`).
 * @property screenReaderFocusable whether the node explicitly asks to be a screen-reader focus stop
 *   (`AccessibilityNodeInfo.isScreenReaderFocusable`).
 * @property virtualChildren whether the View exposes its own `AccessibilityNodeProvider` (excluding
 *   Compose hosts, whose virtual nodes are captured directly).
 * @property showingHintText whether [text] currently holds the field's hint rather than user text.
 * @property labeledByText the text or content description of a View that names this View via
 *   `labelFor`, or `null`.
 * @property contentInvalid whether the node is marked invalid or carries a non-blank [error].
 * @property composeRole the node's Compose `Role`, or `null` for Views and nodes without a role.
 * @property partial whether a tri-state toggle is in its indeterminate state
 *   (`ToggleableState.Indeterminate`).
 * @property checkedFromSelected whether [checkable] and [checked] were derived from Compose
 *   `SemanticsProperties.Selected` on a non-tab node without `ToggleableState`.
 * @property liveRegion how updates to this node are announced ([LiveRegion]).
 * @property actions the click, long-click, and custom accessibility actions offered on this node.
 */
data class A11yNode(
  val nodeId: NodeId,
  val bounds: PxRect,
  @ReportOnly val provenance: String,
  val compose: Boolean = false,
  val hidden: Boolean = false,
  val mergesDescendants: Boolean = false,
  val screenReaderFocusable: Boolean = false,
  val virtualChildren: Boolean = false,
  val text: String? = null,
  val contentDescription: String? = null,
  val hintText: String? = null,
  val showingHintText: Boolean = false,
  val labeledByText: String? = null,
  val error: String? = null,
  val contentInvalid: Boolean = false,
  val className: String? = null,
  val roleDescription: String? = null,
  val composeRole: ComposeRole? = null,
  val checkable: Boolean = false,
  val checked: Boolean = false,
  val partial: Boolean = false,
  val selected: Boolean = false,
  val checkedFromSelected: Boolean = false,
  val enabled: Boolean = true,
  val clickable: Boolean = false,
  val longClickable: Boolean = false,
  val focusable: Boolean = false,
  val editable: Boolean = false,
  val scrollable: Boolean = false,
  val password: Boolean = false,
  val heading: Boolean = false,
  val liveRegion: LiveRegion = LiveRegion.NONE,
  val actions: List<A11yAction> = emptyList(),
) {
  /** Returns a copy with [bounds] shifted by `([dx], [dy])` pixels. */
  fun moved(dx: Float, dy: Float): A11yNode = copy(bounds = bounds.moved(dx, dy))

  companion object {
    /** The text recorded for a password field that holds text, in place of the text. */
    const val MASKED_PASSWORD_TEXT = "<non-empty>"
  }
}
