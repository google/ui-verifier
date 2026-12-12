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
 * Identifies the UI node an aspect was extracted from, unique within one [CaptureResult].
 *
 * Several aspects may share a node id, for example the text and the image drawn by the same node.
 * The value is opaque: the diff only compares ids for equality and never parses them.
 */
@JvmInline value class NodeId(val value: String)

/**
 * One toolkit-neutral fact observed on screen, such as a run of text or an image.
 *
 * Capture emits aspects; the diff compares aspects of the same kind between a View capture and a
 * Compose capture. Nothing in an aspect tells the diff which toolkit, widget, or class produced it.
 */
interface Aspect {
  /** The node this aspect was extracted from. */
  val nodeId: NodeId

  /** Where the aspect was drawn, in screen pixels (see [PxRect]). */
  val bounds: PxRect

  /**
   * Returns this aspect moved by [dx] and [dy] pixels: [bounds] and every other position it holds.
   * `ScreenCapture` moves the aspects of each window from window pixels to screen pixels with it.
   */
  fun moved(dx: Float, dy: Float): Aspect

  /**
   * A human-readable description of where the aspect came from, for reports only.
   *
   * The diff must never read this value to make a decision; [ReportOnly] makes reading it a compile
   * error without an explicit opt-in.
   */
  @ReportOnly val provenance: String
}

/**
 * One node of the captured tree that can draw on screen.
 *
 * Nodes give aspects their structural context: [parentId] chains let the diff find the common
 * ancestor of several aspects, and the collection flags let it find the lists, and their entries,
 * that the aspects belong to (docs/diff.md, "Lists and their entries").
 *
 * @property parentId the nearest ancestor that is also a node, or `null` for the top node of its
 *   window.
 * @property bounds the node's full bounds in screen pixels.
 * @property collection whether the node describes itself to accessibility services as a collection
 *   (`AccessibilityNodeInfo.getCollectionInfo` is not `null`): a list, a grid, a tab row, a
 *   navigation bar, a radio group.
 * @property collectionItem whether the node describes itself as an item of a collection
 *   (`AccessibilityNodeInfo.getCollectionItemInfo` is not `null`).
 * @property origin which toolkit draws the node, as the capture found it by structure (see
 *   [NodeOrigin]), or `null` for a node built without one, as in tests. In migration mode the diff
 *   never reads it (overview.md P4); reports, the migration gate, and Compose-to-Compose hybrid
 *   scoping do.
 * @property layerRecomputed whether the visible part of the node, and so of its aspects, depends on
 *   a Compose graphics layer whose settings the capture recomputed by running the layer's block
 *   again, as it does only in a Compose-to-Compose comparison (docs/visibility_capture.md, "Unknown
 *   layers"). For reports; the diff never reads it.
 */
data class CaptureNode(
  val id: NodeId,
  val parentId: NodeId?,
  val bounds: PxRect,
  val collection: Boolean = false,
  val collectionItem: Boolean = false,
  val origin: NodeOrigin? = null,
  val layerRecomputed: Boolean = false,
)

/**
 * Which toolkit draws a [CaptureNode], decided by where the capture reached the node, never by its
 * class. The node id cannot tell: Compose nested in an embedded View has the same id segments as a
 * View embedded in Compose.
 */
enum class NodeOrigin {
  /** A View reached through the View tree, with no Compose node above it. */
  VIEW,

  /** A View that hosts a Compose tree: it holds a root layout node (Compose's `Owner`). */
  HOST,

  /** A Compose layout node. */
  COMPOSE,

  /**
   * A View that a Compose node embeds (`AndroidView` and the APIs built on it), or a View under it
   * that no nested host holds.
   */
  EMBEDDED_VIEW,
}

/**
 * One window of a captured screen, for reports: a dialog, a popup, or the activity's window.
 *
 * The diff never pairs aspects by their window: a dialog on one screen can be drawn inline on the
 * other, and the user sees the same thing (docs/diff.md, "Windows").
 *
 * @property index the position of the window in z-order, 0 for the lowest window of the capture.
 * @property bounds the window's root View, in screen pixels: where the aspects of the window can
 *   be.
 * @property type the window type (`WindowManager.LayoutParams.type`), or `null` when the window's
 *   root View has no window parameters.
 * @property dimBehind how much the window dims what is behind it (`dimAmount`), or `null` when it
 *   does not ask for a dim (`FLAG_DIM_BEHIND`).
 */
data class CaptureWindow(val index: Int, val bounds: PxRect, val type: Int?, val dimBehind: Float?)

/**
 * One state of a captured screen: what it draws and the nodes that draw it.
 *
 * @property aspects the aspects, in capture order: the windows in z-order, the lowest first.
 * @property nodes the visible nodes the aspects refer to, parents before children.
 * @property windows the windows the aspects were captured from, in z-order (see [CaptureWindow]).
 * @property gate what the migration gate needs, when the caller gave the capture migrated roots, or
 *   `null` (see [GateFacts]).
 * @property accessibility the accessibility snapshot, recorded only when enabled
 *   (`-Dui_verification.accessibility=true`), or `null`.
 * @property selectors the test selector snapshot, recorded only when enabled
 *   (`-Dui_verification.test_selectors=true`), or `null`.
 * @property drawableAlternatives optional OR-alternative drawable groupings referencing
 *   [DrawableAspect]s in [aspects] (see [DrawableAlternative]).
 */
data class ScreenState(
  val aspects: List<Aspect>,
  val nodes: List<CaptureNode> = emptyList(),
  val windows: List<CaptureWindow> = emptyList(),
  val gate: GateFacts? = null,
  val accessibility: AccessibilitySnapshot? = null,
  val selectors: SelectorSnapshot? = null,
  val drawableAlternatives: List<DrawableAlternative> = emptyList(),
) {
  init {
    val claimed = HashSet<Int>()
    for (alternative in drawableAlternatives) {
      for (index in alternative.memberIndices) {
        require(index in aspects.indices) {
          "DrawableAlternative member index $index out of range 0..${aspects.lastIndex}"
        }
        require(aspects[index] is DrawableAspect) {
          "DrawableAlternative member index $index is not a DrawableAspect: ${aspects[index]}"
        }
        require(claimed.add(index)) {
          "DrawableAlternative member index $index belongs to more than one alternative"
        }
      }
    }
  }

  /** Returns the aspects of type [T], in capture order. */
  inline fun <reified T : Aspect> aspectsOf(): List<T> = aspects.filterIsInstance<T>()

  /** Returns the parent id of each node in [nodes], keyed by node id. */
  fun parentIds(): Map<NodeId, NodeId?> = nodes.associate { node -> node.id to node.parentId }
}

/**
 * The aspects extracted from one screen capture.
 *
 * Every position and size in the capture is in screen pixels (see [PxRect]): a screen is made of
 * every window shown, such as the activity's window and a dialog over it.
 *
 * @property density the display density the screen was captured at, in pixels per dp
 *   (`DisplayMetrics.density`). It is recorded only so that the diff can tell whether two captures
 *   were taken with the same display profile, since their pixel positions are comparable only then
 *   (docs/diff.md, "Capture conditions"). Nothing is converted or scaled with it.
 * @property conditions the other conditions the screen was captured under that change what the same
 *   code draws, recorded for the same reason (see [CaptureConditions]).
 * @property state the screen as it is (state A).
 * @property probed the same screen with the emptiness of its text fields flipped, or `null` if it
 *   was not probed (see [ProbedState]).
 * @property comparison what the capture asserts about the screen it is compared with, or `null` for
 *   no assertion, the default: a legacy View screen and its Compose migration (see [Comparison]).
 */
data class CaptureResult(
  val density: Float,
  val conditions: CaptureConditions,
  val state: ScreenState,
  val probed: ProbedState? = null,
  val comparison: Comparison? = null,
) {
  init {
    require(density.isFinite() && density > 0f) { "density must be positive: $density" }
  }

  /** A capture of state A only, made of [aspects] and [nodes]. */
  constructor(
    density: Float,
    conditions: CaptureConditions,
    aspects: List<Aspect>,
    nodes: List<CaptureNode> = emptyList(),
  ) : this(density, conditions, ScreenState(aspects, nodes))

  /** The aspects of state A, in capture order. */
  val aspects: List<Aspect>
    get() = state.aspects

  /** The visible nodes of state A, parents before children. */
  val nodes: List<CaptureNode>
    get() = state.nodes

  /** Returns the aspects of type [T] in state A, in capture order. */
  inline fun <reified T : Aspect> aspectsOf(): List<T> = state.aspectsOf<T>()
}

/**
 * What a capture asserts about the comparison it is taken for, so that the diff can apply the rules
 * that hold only there (docs/diff.md, "Compose-to-Compose comparisons"). The test that takes the
 * capture asserts it (`ui_verification.comparison`); the capture records it only on a screen that
 * has Compose content.
 *
 * @property jsonName the value in a capture's JSON (`"comparison"`).
 */
enum class Comparison(val jsonName: String) {
  /**
   * Both captures are of the Compose screens of one app, before and after a change: a regression
   * check of the same components against themselves, not a View screen against its Compose
   * migration. The differences that two toolkits make for the same behavior cannot occur, so the
   * checks that are report-only only because of them decide.
   */
  COMPOSE_TO_COMPOSE("compose-to-compose");

  companion object {
    /** The comparison written as [jsonName], or `null` if there is none. */
    fun of(jsonName: String): Comparison? = entries.firstOrNull { it.jsonName == jsonName }
  }
}

/**
 * The conditions a screen was captured under, besides [CaptureResult.density], that change what the
 * same code draws: the configuration values an app's layout reads. Two captures are compared only
 * when all of them are equal; a difference means the captures were not taken under the same
 * conditions, which is an error of the harness, not a verdict about the migration (docs/diff.md,
 * "Capture conditions"). The SDK level and the Compose version are not recorded: the spec is what
 * the page drew, and the legacy screen has no Compose.
 *
 * @property screenWidthDp the width of the screen in dp (`Configuration.screenWidthDp`).
 * @property screenHeightDp the height of the screen in dp (`Configuration.screenHeightDp`).
 * @property fontScale the user's font scale (`Configuration.fontScale`).
 * @property layoutDirection the layout direction (`Configuration.getLayoutDirection()`).
 * @property night whether night mode is on (`Configuration.uiMode & UI_MODE_NIGHT_MASK`).
 * @property windowsAtRequestedSize whether windows were placed as on a device: Robolectric's
 *   `robolectric.windowManager.useRequestedSize` was `true`, so a floating window has its measured
 *   size and its gravity applied. Without it a centered dialog is drawn at the top left, so the
 *   window positions of two captures are comparable only when both have the same value.
 * @property strict whether the capture ignored every declared exclusion (strict mode, for automated
 *   grading where markers must not count): everything was captured, a declared region was recorded
 *   only to be listed, and the gate allowed no View (docs/diff.md, "Strict mode").
 * @property timeZone the default time zone (`TimeZone.getDefault()`), which dates and times are
 *   formatted in, followed by `, ICU <id>` when the default zone of Android's ICU classes
 *   (`android.icu.util.TimeZone.getDefault()`) is another one; `null` when not recorded.
 * @property locales the locales of the configuration (`Configuration.getLocales()`), which choose
 *   the resources, followed by `, default <tag>` when the default locale (`Locale.getDefault()`),
 *   which formats numbers and dates, is not the first of them; `null` when not recorded.
 */
data class CaptureConditions(
  val screenWidthDp: Int,
  val screenHeightDp: Int,
  val fontScale: Float,
  val layoutDirection: LayoutDirection,
  val night: Boolean,
  val windowsAtRequestedSize: Boolean = false,
  val strict: Boolean = false,
  val timeZone: String? = null,
  val locales: String? = null,
) {
  init {
    require(screenWidthDp > 0 && screenHeightDp > 0) {
      "The screen size must be positive: $screenWidthDp x $screenHeightDp dp"
    }
    require(fontScale.isFinite() && fontScale > 0f) { "fontScale must be positive: $fontScale" }
  }

  /** The direction a layout flows in. */
  enum class LayoutDirection {
    LTR,
    RTL,
  }
}
