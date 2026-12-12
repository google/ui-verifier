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

package com.google.uiverification.capture

import android.view.View
import com.google.uiverification.aspect.AffordanceAspect
import com.google.uiverification.aspect.Anchor
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.CaptureNode
import com.google.uiverification.aspect.ContentDescriptionAspect
import com.google.uiverification.aspect.CoveredNodes
import com.google.uiverification.aspect.DrawableAspect
import com.google.uiverification.aspect.HintAspect
import com.google.uiverification.aspect.ImageAspect
import com.google.uiverification.aspect.ImageFingerprint
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.PxPoint
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.TargetResolution
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TextContentAspect
import com.google.uiverification.aspect.UiTarget
import com.google.uiverification.capture.view.ViewCaptureAdapter
import com.google.uiverification.capture.view.material.MaterialAdapters

/**
 * The live screen element that [TargetResolver.resolve] matched for a [UiTarget].
 *
 * @property node the live View or Compose node of the matched element.
 * @property captureNode the node's entry in the screen capture.
 * @property bounds the element's visible bounds in screen pixels.
 * @property containerBounds the visible bounds of the enclosing row, collection item, or scrollable
 *   container in screen pixels, or [bounds] when the element has no distinct enclosing container.
 * @property itemBounds the bounds of the list item that holds the element (the child of a
 *   collection or of a scrolling container), or [containerBounds] when it is in none.
 * @property windowIndex the z-order index of the window that owns [node] (`0` for the base window).
 * @property windowRoot the root [View] of the window that owns [node], where touch and key events
 *   for this target are dispatched.
 * @property windowOffsetX the horizontal screen offset in pixels of [windowRoot].
 * @property windowOffsetY the vertical screen offset in pixels of [windowRoot].
 * @property link the characters of [UiTarget.link] inside the matched text, or `null` when the
 *   target has no link.
 * @property isEditable whether the matched element is an editable text field (by field contract or
 *   [AffordanceAspect.Action.EDIT]).
 */
class ResolvedTarget
internal constructor(
  internal val node: ScreenCapture.Node,
  val captureNode: CaptureNode,
  val bounds: PxRect,
  val containerBounds: PxRect,
  val itemBounds: PxRect = containerBounds,
  val windowIndex: Int,
  val windowRoot: View,
  val windowOffsetX: Int = 0,
  val windowOffsetY: Int = 0,
  val link: LinkRange? = null,
  val isEditable: Boolean = false,
) {
  /** The id of the resolved [captureNode]. */
  val nodeId: NodeId
    get() = captureNode.id

  /** The horizontal center of [bounds] in screen pixels. */
  val centerX: Float
    get() = (bounds.left + bounds.right) / 2f

  /** The vertical center of [bounds] in screen pixels. */
  val centerY: Float
    get() = (bounds.top + bounds.bottom) / 2f

  /**
   * Returns the touch point `(x, y)` in screen pixels for [anchor] inside [bounds], mirroring
   * [Anchor.START] and [Anchor.END] when [windowRoot] is in a right-to-left layout.
   */
  fun point(anchor: Anchor = Anchor.CENTER): PxPoint {
    val isRtl = windowRoot.layoutDirection == View.LAYOUT_DIRECTION_RTL
    val y = centerY
    val x =
      when (anchor) {
        Anchor.CENTER -> centerX
        Anchor.START ->
          if (isRtl) bounds.right - bounds.width * ANCHOR_INSET_FRACTION
          else bounds.left + bounds.width * ANCHOR_INSET_FRACTION
        Anchor.END ->
          if (isRtl) bounds.left + bounds.width * ANCHOR_INSET_FRACTION
          else bounds.right - bounds.width * ANCHOR_INSET_FRACTION
      }
    return PxPoint(x, y)
  }

  /**
   * Returns the touch point `(x, y)` in the window coordinates of [windowRoot] for [anchor] inside
   * [bounds].
   */
  fun windowPoint(anchor: Anchor = Anchor.CENTER): PxPoint {
    val (screenX, screenY) = point(anchor)
    return PxPoint(screenX - windowOffsetX, screenY - windowOffsetY)
  }

  internal companion object {
    /**
     * How far inside a target's bounds an [Anchor.START] or [Anchor.END] touch is, as a fraction.
     */
    const val ANCHOR_INSET_FRACTION = 0.15f
  }
}

/**
 * Where the characters of a [UiTarget.link] are inside the text a target matched.
 *
 * @property text the matched text as the capture records it ([TextAspect.text]: drawn characters,
 *   without leading and trailing whitespace).
 * @property start the offset in [text] of the first occurrence of the link's characters.
 * @property end the offset in [text] just past that occurrence.
 */
data class LinkRange(val text: String, val start: Int, val end: Int) {
  init {
    require(0 <= start && start < end && end <= text.length) { "Bad link range [$start, $end)" }
  }
}

/** What [TargetResolver.resolve] found for a [UiTarget]. */
sealed interface TargetLookup {
  /** The resolution status recorded for the step. */
  val resolution: TargetResolution

  /** The one element the target names, or `null` unless [resolution] is resolved. */
  val target: ResolvedTarget?

  /** Exactly one element matched, or [UiTarget.index] picked one. */
  class Resolved(override val target: ResolvedTarget) : TargetLookup {
    override val resolution: TargetResolution
      get() = TargetResolution.RESOLVED
  }

  /** No visible element matched, or [UiTarget.index] is past the last match. */
  data object Unresolved : TargetLookup {
    override val resolution: TargetResolution
      get() = TargetResolution.UNRESOLVED

    override val target: ResolvedTarget?
      get() = null
  }

  /** [matches] elements matched and the target has no [UiTarget.index]. */
  data class Ambiguous(val matches: Int) : TargetLookup {
    init {
      require(matches > 1) { "An ambiguous target has several matches, not $matches" }
    }

    override val resolution: TargetResolution
      get() = TargetResolution.AMBIGUOUS

    override val target: ResolvedTarget?
      get() = null
  }
}

/**
 * A target that [TargetResolver.proposeTargets] wrote for one element of a screen.
 *
 * @property target a target that resolves to the element on the screen it was proposed from.
 * @property nodeId the element's node in the screen capture.
 */
data class ProposedTarget(val target: UiTarget, val nodeId: NodeId) {
  /**
   * Whether [target] needs [UiTarget.index] because no selector names the element alone. Such a
   * target depends on the reading order of repeated elements, so it is fragile: prefer [within].
   */
  val needsIndex: Boolean
    get() = target.index != null
}

/**
 * Resolves a toolkit-independent [UiTarget] against a settled screen of Views, Compose, or both.
 *
 * Resolution uses [ScreenCapture.visitScreen] and [ScreenCapture.capture] so that only visible
 * (`VISIBLE`, non-zero size, non-zero alpha) nodes are considered, and every selector is evaluated
 * against the same captured aspects (`TextAspect`, `HintAspect`, `TextContentAspect`,
 * `ImageAspect`, `AffordanceAspect`, `ContentDescriptionAspect`) and editable-field contracts
 * ([TextProbe.isViewField], [TextProbe.isComposeField]) that the oracle verifies. Text is matched
 * only as the capture records it, on both toolkits: a View's raw `getText()` or `getHint()` (before
 * all-caps or password masking) is never matched, since the Compose side has no such value. An
 * ellipsized text is matched by its whole text ([TextAspect.fullText], cut nowhere) as well as by
 * the characters drawn, and a proposed target names it by its whole text: where an ellipsis cuts
 * depends on the width of the screen, so a target recorded on one display profile names the same
 * element on every other.
 *
 * A target without [UiTarget.index] must match exactly one element, otherwise it is ambiguous; when
 * it matches several and a finger can touch exactly one of them, because a node drawn later in the
 * same window covers the touch point of every other ([CoveredNodes]), it names that one. Otherwise,
 * for a step that takes an action (a click or a long click, passed to [resolve]), it names the one
 * match among those a finger can touch that takes that action, itself or through an ancestor
 * ([AffordanceAspect.actions], as recorded), when exactly one does: a decorative image and an
 * overflow button of one row both match `hasImage`, and only the button takes a click. A
 * placeholder drawn over a field inside the field's single-field container names the field as a
 * hint does. With an index, the matches are put in reading order, independent of toolkit tree
 * order. Taken from the top, an element joins the current row when its vertical center lies inside
 * the vertical extent of the row's first element and that element's center lies inside its own;
 * otherwise it starts a new row. Rows go from top to bottom, and elements inside a row from left to
 * right. No fixed pixel band is used, so elements whose positions differ by a pixel or two keep
 * their order.
 */
object TargetResolver {

  /**
   * Resolves [target] on the settled screen of [root]: the one element it names, or why there is
   * none (no match, or several matches without [UiTarget.index]).
   *
   * @param excluded the View classes not to verify, as in [ScreenCapture.capture]: by default
   *   [Exclusions.DEFAULT_CLASSES]. Nothing under a View of a listed class is a match, so pass the
   *   list given to the captures of the screen.
   * @param strict ignore every declared exclusion, as in [ScreenCapture.capture]: every visible
   *   element is a match.
   * @param takes the action that the step takes on the target ([AffordanceAspect.Action.CLICK] for
   *   a click, [AffordanceAspect.Action.LONG_CLICK] for a long click), or `null`. When a target
   *   without [UiTarget.index] matches several elements that a finger can touch, it names the one
   *   that takes this action, itself or through an ancestor, if exactly one does.
   */
  fun resolve(
    root: View,
    target: UiTarget,
    adapters: List<ViewCaptureAdapter> = MaterialAdapters.ALL,
    excluded: List<ExcludedClass> = Exclusions.DEFAULT_CLASSES,
    strict: Boolean = false,
    takes: AffordanceAspect.Action? = null,
  ): TargetLookup {
    val context = buildContext(root, adapters, excluded, strict)
    return when (val pick = pick(context, target, takes)) {
      is Pick.Found -> TargetLookup.Resolved(toResolvedTarget(context, pick.candidate, target))
      is Pick.Failed -> pick.failure
    }
  }

  /**
   * Proposes one target for every element of the settled screen of [root] that has a text, a
   * content description, a hint, or an image: the first of these selectors (in that order) that
   * names the element alone, or, when none does, the first selector with the [UiTarget.index] of
   * the element among its matches ([ProposedTarget.needsIndex]). Elements are listed in reading
   * order. Run it on the legacy screen to write the targets of a trace.
   *
   * @param excluded as in [resolve]: by default [Exclusions.DEFAULT_CLASSES].
   * @param strict as in [resolve].
   */
  fun proposeTargets(
    root: View,
    adapters: List<ViewCaptureAdapter> = MaterialAdapters.ALL,
    excluded: List<ExcludedClass> = Exclusions.DEFAULT_CLASSES,
    strict: Boolean = false,
  ): List<ProposedTarget> {
    val context = buildContext(root, adapters, excluded, strict)
    val proposals = ArrayList<ProposedTarget>()
    for (candidate in context.candidates.inReadingOrder()) {
      val target = proposeTarget(context, candidate) ?: continue
      proposals.add(ProposedTarget(target, candidate.id))
    }
    return proposals
  }

  private fun proposeTarget(context: ScreenContext, candidate: Candidate): UiTarget? {
    val selectors = ArrayList<UiTarget>()
    for (text in candidate.nameTexts) selectors.add(UiTarget(text = text))
    for (description in candidate.ownDescriptions) {
      selectors.add(UiTarget(contentDescription = description))
    }
    for (hint in candidate.ownHints) selectors.add(UiTarget(hint = hint))
    for (fingerprint in candidate.imageFingerprints) {
      selectors.add(UiTarget(imageFingerprint = fingerprint))
    }
    // A selector that names the element alone is preferred over every selector that needs an
    // index, so all selectors are tried without an index first. A single loop would return an
    // indexed text selector before trying the content description that names the element alone.
    for (selector in selectors) {
      if (pick(context, selector).candidate === candidate) return selector
    }
    // No selector names the element alone: the first one that matches it, with its index among
    // its matches in reading order.
    for (selector in selectors) {
      val matches = orderedMatches(context, selector).matches
      val index = matches.indexOf(candidate)
      if (index >= 0) return selector.copy(index = index)
    }
    return null
  }

  private fun toResolvedTarget(
    context: ScreenContext,
    chosen: Candidate,
    target: UiTarget,
  ): ResolvedTarget {
    val text = target.text
    val link = target.link
    val linkRange =
      if (text != null && link != null) {
        val start = text.indexOf(link)
        LinkRange(text, start, start + link.length)
      } else {
        null
      }
    return ResolvedTarget(
      node = chosen.liveNode,
      captureNode = chosen.captureNode,
      bounds = chosen.bounds,
      containerBounds = computeContainerBounds(context, chosen),
      itemBounds = computeItemBounds(context, chosen),
      windowIndex = chosen.window.index,
      windowRoot = chosen.window.root,
      windowOffsetX = chosen.window.offsetX,
      windowOffsetY = chosen.window.offsetY,
      link = linkRange,
      isEditable = chosen.isEditable,
    )
  }

  /** The element a target names ([Found]), or the lookup failure when there is none ([Failed]). */
  private sealed interface Pick {
    /** The element, or `null` for a [Failed] pick. */
    val candidate: Candidate?

    class Found(override val candidate: Candidate) : Pick

    class Failed(val failure: TargetLookup) : Pick {
      override val candidate: Candidate?
        get() = null
    }
  }

  private fun pick(
    context: ScreenContext,
    target: UiTarget,
    takes: AffordanceAspect.Action? = null,
  ): Pick {
    val ordered = orderedMatches(context, target)
    if (ordered.failure != null) return Pick.Failed(ordered.failure)
    val matches = ordered.matches
    val index = target.index
    val chosen =
      when {
        index != null -> matches.getOrNull(index)
        matches.size > 1 -> {
          val reachable = reachable(context, matches)
          reachable.singleOrNull()
            ?: takingAction(context, reachable, takes)
            ?: return Pick.Failed(TargetLookup.Ambiguous(matches.size))
        }
        else -> matches.firstOrNull()
      }
    return if (chosen != null) Pick.Found(chosen) else Pick.Failed(TargetLookup.Unresolved)
  }

  /**
   * The one of [matches] that takes the action [takes], itself or through an ancestor in the
   * capture ([AffordanceAspect.actions], as the capture records them for both toolkits), or `null`
   * when there is no action or not exactly one match takes it. A tap on the point of any other
   * match does not do what the step does, so the step names that one.
   */
  private fun takingAction(
    context: ScreenContext,
    matches: List<Candidate>,
    takes: AffordanceAspect.Action?,
  ): Candidate? {
    if (takes == null) return null
    return matches.singleOrNull { match ->
      var current: Candidate? = match
      while (current != null && takes !in current.actions) {
        current = current.parentId?.let { context.byId[it] }
      }
      current != null
    }
  }

  /**
   * The [matches] that a finger can reach: those whose touch point (the center of the visible
   * bounds) no node drawn later in the same window covers ([CoveredNodes]). Only a target without
   * [UiTarget.index] that matches several elements is narrowed this way, so the index of a target
   * keeps counting every match.
   */
  private fun reachable(context: ScreenContext, matches: List<Candidate>): List<Candidate> {
    val reachable = ArrayList<Candidate>()
    for (match in matches) {
      val area = match.bounds.width * match.bounds.height
      if (!context.cover.covered(match.id, match.centerX, match.centerY, area)) reachable.add(match)
    }
    return reachable
  }

  /** The matches of a target in reading order, or the failure of its [UiTarget.within]. */
  private class OrderedMatches(val matches: List<Candidate>, val failure: TargetLookup? = null)

  private fun orderedMatches(context: ScreenContext, target: UiTarget): OrderedMatches {
    val withinTarget = target.within
    var scopeCandidate: Candidate? = null
    if (withinTarget != null) {
      scopeCandidate =
        when (val within = pick(context, withinTarget)) {
          is Pick.Found -> within.candidate
          is Pick.Failed -> return OrderedMatches(emptyList(), within.failure)
        }
    }

    var matches = filterCandidates(context, target, useImageFallbackForDescription = false)
    var fallback = false
    if (matches.isEmpty() && target.contentDescription != null && target.imageFingerprint != null) {
      matches = filterCandidates(context, target, useImageFallbackForDescription = true)
      fallback = true
    }
    if (scopeCandidate != null && matches.isNotEmpty()) {
      matches = restrictToScope(context, matches, scopeCandidate)
    }
    matches = deduplicateHierarchy(context, matches, target, fallback)
    return OrderedMatches(matches.inReadingOrder())
  }

  /** Orders the candidates in rows from top to bottom and from left to right inside a row. */
  private fun List<Candidate>.inReadingOrder(): List<Candidate> {
    val byTop = sortedWith(compareBy({ it.bounds.top }, { it.bounds.left }, { it.id.value }))
    val rows = ArrayList<MutableList<Candidate>>()
    for (candidate in byTop) {
      val row = rows.lastOrNull()
      if (row != null && sameRow(row[0], candidate)) {
        row.add(candidate)
      } else {
        rows.add(arrayListOf(candidate))
      }
    }
    val ordered = ArrayList<Candidate>(size)
    for (row in rows) {
      ordered.addAll(row.sortedWith(compareBy({ it.centerX }, { it.bounds.top }, { it.id.value })))
    }
    return ordered
  }

  /**
   * Whether [other] is in the row that [first] starts: the vertical center of each lies inside the
   * vertical extent of the other. This holds for many pairs of extents, for example `[1, 9]`, `[3,
   * 7]`, and `[4, 6]` (all centered at 5) are pairwise in one row, as are `[0, 10]` and `[4, 12]`,
   * and it is meant to: elements side by side in a row differ in height and are not aligned to the
   * pixel. It does not hold for `[0, 10]` and `[6, 20]` (13 is outside `[0, 10]`), which are on two
   * lines that overlap. It is symmetric, and each element is compared with the first element of the
   * row, so the rows do not drift down the screen.
   */
  private fun sameRow(first: Candidate, other: Candidate): Boolean =
    other.centerY in first.bounds.top..first.bounds.bottom &&
      first.centerY in other.bounds.top..other.bounds.bottom

  private fun filterCandidates(
    context: ScreenContext,
    target: UiTarget,
    useImageFallbackForDescription: Boolean,
  ): List<Candidate> {
    val result = ArrayList<Candidate>()
    for (candidate in context.candidates) {
      if (!matchesTarget(candidate, target, useImageFallbackForDescription)) continue
      result.add(candidate)
    }
    // When matching by hint without an explicit editable=false filter, prefer the editable field
    // itself over an enclosing label container or child placeholder text node.
    if (target.hint != null && target.editable != false && result.any { it.isEditable }) {
      val editableOnly = result.filter { it.isEditable }
      if (editableOnly.isNotEmpty()) return editableOnly
    }
    return result
  }

  private fun matchesTarget(
    candidate: Candidate,
    target: UiTarget,
    useImageFallbackForDescription: Boolean,
  ): Boolean {
    if (target.checkable != null && candidate.isCheckable != target.checkable) return false
    if (target.editable != null && candidate.isEditable != target.editable) return false
    if (target.scrollable != null && candidate.isScrollable != target.scrollable) return false
    if (target.hasImage != null && candidate.hasImage != target.hasImage) return false

    if (target.link != null && target.text !in candidate.drawnTexts) return false
    if (target.text != null) {
      val hasRoleFilter =
        target.checkable == true || target.editable == true || target.scrollable == true
      val textMatched =
        if (hasRoleFilter) {
          target.text in candidate.ownTexts || target.text in candidate.associatedTexts
        } else {
          target.text in candidate.ownTexts
        }
      if (!textMatched) return false
    }

    if (target.hint != null) {
      if (target.hint !in candidate.ownHints && target.hint !in candidate.associatedHints) {
        return false
      }
    }

    if (target.contentDescription != null && !useImageFallbackForDescription) {
      if (
        target.contentDescription !in candidate.ownDescriptions &&
          target.contentDescription !in candidate.associatedDescriptions
      ) {
        return false
      }
    }

    val targetFp = target.imageFingerprint
    if (targetFp != null) {
      if (!matchesFingerprint(candidate, targetFp)) return false
    }

    return true
  }

  private fun matchesFingerprint(candidate: Candidate, targetFp: ImageFingerprint): Boolean {
    for (fp in candidate.imageFingerprints) {
      if (fp.maxDifference(targetFp) <= FINGERPRINT_TOLERANCE_LEVELS) return true
    }
    for (fp in candidate.drawableFingerprints) {
      if (fp.maxDifference(targetFp) <= FINGERPRINT_TOLERANCE_LEVELS) return true
    }
    return false
  }

  /**
   * Restricts [matches] to the row or item container enclosing [scope].
   *
   * Walks up from [scope] through its ancestors in the same window. If [scope] or an ancestor is a
   * `collectionItem`, that item's subtree defines the scope. Otherwise, the nearest ancestor whose
   * subtree contains at least one candidate in [matches] is used; if that ancestor is a multi-row
   * container whose matched candidates sit in different vertical bands, candidates are further
   * filtered to those overlapping [scope]'s vertical band.
   */
  private fun restrictToScope(
    context: ScreenContext,
    matches: List<Candidate>,
    scope: Candidate,
  ): List<Candidate> {
    // 1. Check if scope is inside a declared collectionItem.
    var current: Candidate? = scope
    while (current != null) {
      if (current.captureNode.collectionItem) {
        val subtree = context.subtreeIds(current.id)
        val inItem = matches.filter { it.id in subtree }
        if (inItem.isNotEmpty()) return inItem
      }
      current = current.parentId?.let { context.byId[it] }
    }

    // 2. Walk up from scope to the nearest ancestor whose subtree contains at least one match.
    current = scope
    while (current != null) {
      val subtree = context.subtreeIds(current.id)
      val inSubtree = matches.filter { it.id in subtree }
      if (inSubtree.isNotEmpty()) {
        if (inSubtree.size == 1) return inSubtree
        val verticallyOverlapping = inSubtree.filter { it.bounds overlapsVertically scope.bounds }
        if (verticallyOverlapping.isNotEmpty() && verticallyOverlapping.size < inSubtree.size) {
          return verticallyOverlapping
        }
        return inSubtree
      }
      current = current.parentId?.let { context.byId[it] }
    }

    return emptyList()
  }

  /**
   * Removes redundant ancestor/descendant duplicates when both a parent container and its child
   * match [target].
   * - If an editable field that has the target's names itself ([hasOwnNames]) and its internal
   *   child node both match, keep the editable field.
   * - Otherwise, if an ancestor and a descendant both match, keep the more specific descendant.
   *
   * A field that matches only through the names of a descendant is not kept over it: a Compose
   * field's leading and trailing icons and buttons are layout descendants of the field (a View
   * field's are siblings of it), and the user taps the icon, not the field.
   */
  private fun deduplicateHierarchy(
    context: ScreenContext,
    matches: List<Candidate>,
    target: UiTarget,
    useImageFallbackForDescription: Boolean,
  ): List<Candidate> {
    if (matches.size <= 1) return matches
    val matchById = matches.associateBy { it.id }

    val dropped = HashSet<NodeId>()
    for (m in matches) {
      val subtree = context.subtreeIds(m.id)
      for (descId in subtree) {
        if (descId == m.id) continue
        val desc = matchById[descId] ?: continue
        if (
          m.isEditable &&
            !desc.isEditable &&
            target.editable != false &&
            hasOwnNames(m, target, useImageFallbackForDescription)
        ) {
          dropped.add(desc.id)
        } else {
          dropped.add(m.id)
        }
      }
    }
    return matches.filter { it.id !in dropped }
  }

  /**
   * Whether [candidate] has the [UiTarget.text], [UiTarget.hint], and [UiTarget.contentDescription]
   * of [target] in its own aspects, not only among the attributes associated from other nodes.
   */
  private fun hasOwnNames(
    candidate: Candidate,
    target: UiTarget,
    useImageFallbackForDescription: Boolean,
  ): Boolean {
    if (target.text != null && target.text !in candidate.ownTexts) return false
    if (target.hint != null && target.hint !in candidate.ownHints) return false
    val description = target.contentDescription
    if (description != null && !useImageFallbackForDescription) {
      if (description !in candidate.ownDescriptions) return false
    }
    return true
  }

  /**
   * The bounds of the list item that holds [candidate]: the ancestor (or the candidate) whose
   * parent is a collection or scrolls, as a RecyclerView's or a LazyColumn's child is; or the
   * container bounds when there is none.
   */
  private fun computeItemBounds(context: ScreenContext, candidate: Candidate): PxRect {
    var current: Candidate = candidate
    while (true) {
      val parent = current.parentId?.let { context.byId[it] } ?: break
      if (parent.isScrollable || parent.captureNode.collection) return current.bounds
      current = parent
    }
    return computeContainerBounds(context, candidate)
  }

  /**
   * Computes the enclosing row, collection item, or scrollable container bounds for [candidate].
   */
  private fun computeContainerBounds(context: ScreenContext, candidate: Candidate): PxRect {
    if (candidate.isScrollable || candidate.captureNode.collectionItem) {
      return candidate.bounds
    }
    var current = candidate.parentId?.let { context.byId[it] }
    while (current != null) {
      if (current.captureNode.collectionItem || current.isScrollable) {
        return current.bounds
      }
      current = current.parentId?.let { context.byId[it] }
    }
    // Nearest row-like ancestor that groups candidate with sibling content on the same horizontal
    // band.
    current = candidate.parentId?.let { context.byId[it] }
    while (current != null) {
      val children = context.childrenById[current.id].orEmpty()
      if (children.size > 1) {
        return current.bounds
      }
      current = current.parentId?.let { context.byId[it] }
    }
    return candidate.bounds
  }

  private infix fun PxRect.overlapsVertically(other: PxRect): Boolean =
    maxOf(top, other.top) <= minOf(bottom, other.bottom) + VERTICAL_ROW_TOLERANCE_PX

  private fun buildContext(
    root: View,
    adapters: List<ViewCaptureAdapter>,
    excluded: List<ExcludedClass>,
    strict: Boolean,
  ): ScreenContext {
    val windows = ScreenWindows.of(root)
    val defaultWindow = windows.firstOrNull { it.root === root.rootView } ?: windows.first()
    val windowByIndex = windows.associateBy { it.index }

    val liveNodesById = LinkedHashMap<NodeId, ScreenCapture.Node>()
    ScreenCapture.visitScreen(root, excluded, strict) { liveNode ->
      liveNodesById[liveNode.id] = liveNode
    }

    val capture = ScreenCapture.capture(root, adapters, excluded = excluded, strict = strict)
    val aspectsByNode = HashMap<NodeId, MutableList<Aspect>>()
    for (aspect in capture.state.aspects) {
      val aspects = aspectsByNode.getOrPut(aspect.nodeId) { ArrayList() }
      aspects.add(aspect)
    }

    val childrenById = HashMap<NodeId, MutableList<NodeId>>()
    val candidates = ArrayList<Candidate>()
    val byId = LinkedHashMap<NodeId, Candidate>()

    for (captureNode in capture.state.nodes) {
      val liveNode = liveNodesById[captureNode.id] ?: continue
      val window = windowForNode(captureNode.id, defaultWindow, windowByIndex)
      val rawVisible = liveNode.visibleBounds
      val visibleBounds =
        if (window.offsetX == 0 && window.offsetY == 0) rawVisible
        else rawVisible.moved(window.offsetX.toFloat(), window.offsetY.toFloat())

      val nodeAspects = aspectsByNode[captureNode.id].orEmpty()
      val drawnTexts = LinkedHashSet<String>()
      val ownTexts = LinkedHashSet<String>()
      val nameTexts = LinkedHashSet<String>()
      val ownHints = LinkedHashSet<String>()
      val ownDescriptions = LinkedHashSet<String>()
      val imageFingerprints = ArrayList<ImageFingerprint>()
      val drawableFingerprints = ArrayList<ImageFingerprint>()
      var hasImage = false
      var isCheckable = false
      var hasEditAffordance = false
      var hasScrollAffordance = false
      val actions = HashSet<AffordanceAspect.Action>()

      for (aspect in nodeAspects) {
        when (aspect) {
          is TextAspect -> {
            drawnTexts.add(aspect.text)
            ownTexts.add(aspect.text)
            nameTexts.add(aspect.fullText ?: aspect.text)
            aspect.fullText?.let { ownTexts.add(it) }
          }
          is HintAspect -> {
            ownTexts.add(aspect.hint)
            ownHints.add(aspect.hint)
          }
          is TextContentAspect -> {
            ownTexts.add(aspect.text)
            ownHints.add(aspect.text)
          }
          is ContentDescriptionAspect -> ownDescriptions.add(aspect.description)
          is ImageAspect -> {
            hasImage = true
            imageFingerprints.add(aspect.fingerprint)
          }
          is DrawableAspect -> drawableFingerprints.add(aspect.fingerprint)
          is AffordanceAspect -> {
            actions.addAll(aspect.actions)
            if (aspect.checked != null) isCheckable = true
            if (AffordanceAspect.Action.EDIT in aspect.actions) hasEditAffordance = true
            if (AffordanceAspect.Action.SCROLL in aspect.actions) hasScrollAffordance = true
          }
          else -> {}
        }
      }

      val isEditable =
        when (liveNode) {
          is ScreenCapture.Node.OfView -> TextProbe.isViewField(liveNode.viewNode.view)
          is ScreenCapture.Node.OfCompose -> TextProbe.isComposeField(liveNode.composeNode)
        } || hasEditAffordance
      val isScrollable = captureNode.collection || hasScrollAffordance

      val candidate =
        Candidate(
          id = captureNode.id,
          parentId = captureNode.parentId,
          liveNode = liveNode,
          captureNode = captureNode,
          window = window,
          bounds = visibleBounds,
          drawnTexts = drawnTexts,
          ownTexts = ownTexts,
          nameTexts = nameTexts,
          ownHints = ownHints,
          ownDescriptions = ownDescriptions,
          imageFingerprints = imageFingerprints,
          drawableFingerprints = drawableFingerprints,
          hasImage = hasImage,
          isCheckable = isCheckable,
          isEditable = isEditable,
          isScrollable = isScrollable,
          actions = actions,
        )
      candidates.add(candidate)
      byId[candidate.id] = candidate
      val parentId = captureNode.parentId
      if (parentId != null) {
        val children = childrenById.getOrPut(parentId) { ArrayList() }
        children.add(candidate.id)
      }
    }

    val context =
      ScreenContext(
        candidates,
        byId,
        childrenById,
        CoveredNodes(capture.state.nodes, capture.state.aspects),
      )
    populateAssociatedAttributes(context)
    return context
  }

  private fun populateAssociatedAttributes(context: ScreenContext) {
    // 1. Subtree aggregation: every node collects texts and descriptions from its descendants;
    // editable nodes also collect descendant texts/hints as associated hints/texts.
    for (candidate in context.candidates) {
      val subtree = context.subtreeIds(candidate.id)
      for (descId in subtree) {
        if (descId == candidate.id) continue
        val desc = context.byId[descId] ?: continue
        candidate.associatedTexts.addAll(desc.ownTexts)
        candidate.associatedDescriptions.addAll(desc.ownDescriptions)
        if (candidate.isEditable) {
          candidate.associatedHints.addAll(desc.ownTexts)
          candidate.associatedHints.addAll(desc.ownHints)
        }
      }
    }

    // 2. Enclosing single-field label container (such as View TextInputLayout) -> editable child.
    // The container's texts are the field's hints too, as a label drawn inside a Compose field's
    // decoration is (step 1). So are the texts of the container's other nodes that are drawn
    // inside the field's bounds: a placeholder `Text` that a Compose screen draws over a
    // `BasicTextField` as its sibling. A text beside the field, such as a trailing button's,
    // names nothing.
    for (ancestor in context.candidates) {
      if (ancestor.isEditable) continue
      val subtree = context.subtreeIds(ancestor.id)
      val editableDescendants = ArrayList<Candidate>()
      for (descId in subtree) {
        val desc = context.byId[descId] ?: continue
        if (desc.isEditable) editableDescendants.add(desc)
      }
      if (editableDescendants.size != 1) continue
      val field = editableDescendants[0]
      field.associatedHints.addAll(ancestor.ownHints)
      field.associatedHints.addAll(ancestor.ownTexts)
      field.associatedTexts.addAll(ancestor.ownHints)
      field.associatedTexts.addAll(ancestor.ownTexts)
      val fieldSubtree = context.subtreeIds(field.id)
      for (descId in subtree) {
        if (descId == ancestor.id || descId in fieldSubtree) continue
        val desc = context.byId[descId] ?: continue
        if (desc.ownTexts.isEmpty() || desc.bounds !in field.bounds) continue
        field.associatedHints.addAll(desc.ownTexts)
        field.associatedTexts.addAll(desc.ownTexts)
      }
    }

    // 3. Enclosing single-checkable row container -> unlabeled checkable child.
    for (candidate in context.candidates) {
      if (!candidate.isCheckable) continue
      if (candidate.ownTexts.isNotEmpty() || candidate.associatedTexts.isNotEmpty()) continue
      var ancestor = candidate.parentId?.let { context.byId[it] }
      ancestors@ while (ancestor != null) {
        val subtree = context.subtreeIds(ancestor.id)
        var checkableCount = 0
        val rowTexts = LinkedHashSet<String>()
        for (descId in subtree) {
          val desc = context.byId[descId] ?: continue
          if (desc.isCheckable) {
            checkableCount++
            // The ancestor holds another checkable, so neither it nor an ancestor of it is a row of
            // this checkable alone.
            if (checkableCount > 1) break@ancestors
          }
          rowTexts.addAll(desc.ownTexts)
        }
        if (rowTexts.isNotEmpty()) {
          candidate.associatedTexts.addAll(rowTexts)
          break
        }
        ancestor = ancestor.parentId?.let { context.byId[it] }
      }
    }
  }

  private val ScreenCapture.Node.id: NodeId
    get() =
      when (this) {
        is ScreenCapture.Node.OfView -> viewNode.id
        is ScreenCapture.Node.OfCompose -> composeNode.id
      }

  private val ScreenCapture.Node.visibleBounds: PxRect
    get() =
      when (this) {
        is ScreenCapture.Node.OfView -> viewNode.visibleBounds
        is ScreenCapture.Node.OfCompose -> composeNode.visibleBounds
      }

  private fun windowForNode(
    id: NodeId,
    defaultWindow: ScreenWindow,
    windowByIndex: Map<Int, ScreenWindow>,
  ): ScreenWindow {
    val value = id.value
    if (!value.startsWith("w")) return defaultWindow
    val indexStr = value.substring(1).substringBefore("/")
    val index = indexStr.toIntOrNull() ?: return defaultWindow
    return windowByIndex[index] ?: defaultWindow
  }

  private class Candidate(
    val id: NodeId,
    val parentId: NodeId?,
    val liveNode: ScreenCapture.Node,
    val captureNode: CaptureNode,
    val window: ScreenWindow,
    val bounds: PxRect,
    /** The texts of the node's [TextAspect]s: what a [UiTarget.link] can point into. */
    val drawnTexts: Set<String>,
    val ownTexts: Set<String>,
    /** The texts a proposed target names: each text's whole text when ellipsized, else as drawn. */
    val nameTexts: Set<String>,
    val ownHints: Set<String>,
    val ownDescriptions: Set<String>,
    val imageFingerprints: List<ImageFingerprint>,
    val drawableFingerprints: List<ImageFingerprint>,
    val hasImage: Boolean,
    val isCheckable: Boolean,
    val isEditable: Boolean,
    val isScrollable: Boolean,
    /** What the node's affordances let the user do ([AffordanceAspect.actions]). */
    val actions: Set<AffordanceAspect.Action>,
  ) {
    val associatedTexts = LinkedHashSet<String>()
    val associatedHints = LinkedHashSet<String>()
    val associatedDescriptions = LinkedHashSet<String>()

    val centerX: Float
      get() = (bounds.left + bounds.right) / 2f

    val centerY: Float
      get() = (bounds.top + bounds.bottom) / 2f
  }

  private class ScreenContext(
    val candidates: List<Candidate>,
    val byId: Map<NodeId, Candidate>,
    val childrenById: Map<NodeId, List<NodeId>>,
    val cover: CoveredNodes,
  ) {
    private val subtreeCache = HashMap<NodeId, Set<NodeId>>()

    fun subtreeIds(rootId: NodeId): Set<NodeId> {
      subtreeCache[rootId]?.let {
        return it
      }
      val result = LinkedHashSet<NodeId>()
      val stack = ArrayDeque<NodeId>()
      stack.addLast(rootId)
      while (stack.isNotEmpty()) {
        val current = stack.removeLast()
        if (!result.add(current)) continue
        val children = childrenById[current] ?: continue
        for (child in children) {
          stack.addLast(child)
        }
      }
      subtreeCache[rootId] = result
      return result
    }
  }

  private const val VERTICAL_ROW_TOLERANCE_PX = 4f
  private const val FINGERPRINT_TOLERANCE_LEVELS = 1
}
