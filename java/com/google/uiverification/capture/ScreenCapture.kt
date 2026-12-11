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

import android.graphics.Rect
import android.view.View
import android.widget.TextView
import androidx.compose.ui.layout.LayoutInfo
import com.google.uiverification.aspect.A11yNode
import com.google.uiverification.aspect.AccessibilitySnapshot
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.CaptureNode
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.aspect.Comparison
import com.google.uiverification.aspect.DrawableAlternative
import com.google.uiverification.aspect.DrawableAspect
import com.google.uiverification.aspect.ExcludedRegionAspect
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.NodeOrigin
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.ReportOnly
import com.google.uiverification.aspect.ScreenState
import com.google.uiverification.aspect.SelectorEntry
import com.google.uiverification.aspect.SelectorSnapshot
import com.google.uiverification.aspect.UnverifiedAspect
import com.google.uiverification.capture.compose.ComposeAccessibilityCapture
import com.google.uiverification.capture.compose.ComposeAffordanceCapture
import com.google.uiverification.capture.compose.ComposeBridgeLinkageException
import com.google.uiverification.capture.compose.ComposeCaptureAdapter
import com.google.uiverification.capture.compose.ComposeContentDescriptionCapture
import com.google.uiverification.capture.compose.ComposeImageCapture
import com.google.uiverification.capture.compose.ComposeNode
import com.google.uiverification.capture.compose.ComposeSemantics
import com.google.uiverification.capture.compose.ComposeSemanticsCapture
import com.google.uiverification.capture.compose.ComposeTextCapture
import com.google.uiverification.capture.compose.ComposeTraversal
import com.google.uiverification.capture.compose.LayoutNodeBridge
import com.google.uiverification.capture.view.ViewAccessibilityCapture
import com.google.uiverification.capture.view.ViewAffordanceCapture
import com.google.uiverification.capture.view.ViewCapture
import com.google.uiverification.capture.view.ViewCaptureAdapter
import com.google.uiverification.capture.view.ViewContentDescriptionCapture
import com.google.uiverification.capture.view.ViewNode
import com.google.uiverification.capture.view.ViewTraversal
import com.google.uiverification.marker.Skip
import com.google.uiverification.marker.VerifierSkip
import com.google.uiverification.marker.of
import java.util.IdentityHashMap
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Captures a screen made of Views, Compose, or both. It is the entry point for both screens that
 * the oracle compares: the legacy screen and the migrated one.
 *
 * **Windows.** A screen is every window shown: the activity's window and, over it, any dialog,
 * bottom sheet, popup menu, or dropdown, each a window of its own on at least one toolkit
 * ([ScreenWindows]). The capture takes them all, in z-order, and moves the positions of each window
 * from window pixels to screen pixels by the window's position on the screen, so that a text of a
 * dialog and a text drawn inline at the same place of the screen compare equal. The window of the
 * given View is captured from that View; every other window from its root View, with the ids of its
 * nodes under `w<index>` (see [CaptureWindow.index]). What a higher window covers of a lower one is
 * still captured; see docs/diff.md, "Windows".
 *
 * A migrated screen is rarely Compose alone: a View hosts the Compose tree, Views can surround the
 * host, and Compose can embed Views (`AndroidView`). The capture walks the View tree with
 * [ViewTraversal] and captures each View as [ViewCapture] does. A View that hosts Compose
 * ([LayoutNodeBridge.root] is not `null`) is followed by its Compose tree, found by
 * [ComposeTraversal] and captured by [ComposeTextCapture] and [ComposeImageCapture]. All nodes of a
 * window form one tree:
 * - The first Compose nodes of a host have the host as their parent, and their ids extend the
 *   host's id (see [ComposeNode.id]).
 * - The Views under a host in the View tree belong to Compose. Compose places and draws them, so
 *   they are not visited there; Compose's own Views among them draw nothing of their own. A View
 *   that Compose embeds ([LayoutNodeBridge.interopView]) is captured instead under the Compose node
 *   that places it: it is that node's child, its id is the node's id followed by `v`, and it is
 *   clipped to that node's visible part, which includes the Compose clips that the View tree does
 *   not know about. If that visible part is uncertain ([ComposeNode.visibilityUnverified]), the
 *   aspects of the embedded Views are reported as unverified. Each View is therefore captured once,
 *   and Compose inside an embedded View is captured the same way.
 *
 * Ids depend only on the tree structure and the window order, so the same screen gives the same ids
 * every time, and they are unique because each part extends a unique id with its own separator.
 *
 * Each node records its origin ([CaptureNode.origin]) from where the walk reached it, never from
 * its class: a View that hosts Compose is [NodeOrigin.HOST], a Compose node [NodeOrigin.COMPOSE], a
 * View reached through [LayoutNodeBridge.interopView] or under such a View
 * [NodeOrigin.EMBEDDED_VIEW], and any other View [NodeOrigin.VIEW]. Compose inside an embedded View
 * is [NodeOrigin.COMPOSE] again. Compose's own Views are never reached, so they have no origin.
 *
 * **Declared exclusions.** A View whose class or a superclass is in the caller's list
 * ([ExcludedClass], by default [Exclusions.DEFAULT_CLASSES]), and a View or composable marked with
 * `verifierSkip`, is recorded as an [ExcludedRegionAspect] with its bounds. When it skips
 * everything (`Skip.ALL`), the node is kept without any other aspect and nothing under it is
 * visited, so neither its Views nor the Views that a node under it embeds are captured; otherwise
 * it is captured as usual and the diff leaves out what it skips (docs/diff.md, "Declared
 * exclusions").
 *
 * Every node's affordance, content description, and collection flags ([CaptureNode.collection],
 * [CaptureNode.collectionItem]) are read after all drawn aspects of all windows, from one
 * accessibility node info per node ([ViewAffordanceCapture], [ComposeAffordanceCapture],
 * [ViewContentDescriptionCapture], [ComposeContentDescriptionCapture]), and added after them. A
 * screen of one window without Compose gives the same nodes, apart from their origin, and drawn
 * aspects as [ViewCapture.capture], which captures neither.
 */
object ScreenCapture {

  /**
   * Captures every aspect drawn under [root] and in every other window of the screen, in screen
   * pixels.
   *
   * **Precondition: the screen is settled and drawn.** [root] must be attached and laid out, and
   * the latest state of the screen must have been drawn. Waiting until the main looper is idle is
   * not enough: Compose lays out a change that does not resize its host only when the host is
   * drawn, and Robolectric never draws, so a capture right after a state change can show the old
   * text or an old position. Call [ScreenSettle.settle] first, and do not capture if it returns
   * `false`.
   *
   * @param adapters capture what libraries draw on the canvas of Views, as in
   *   [ViewCapture.capture]. Those that also implement [ComposeCaptureAdapter] name the sources of
   *   Compose images, so an adapter for a library with both toolkits is passed once.
   * @param imageCandidates resource ids of drawables, such as `R.drawable.ic_star`, that an image
   *   is named after when it draws the same and no adapter names it (`ImageAspect.source`, for
   *   reports only; see [ImageCandidates]). The app's resources are never enumerated.
   * @param excluded the View classes not to verify on this screen; pass the same list for both
   *   screens. By default [Exclusions.DEFAULT_CLASSES]: `WebView`, Play services `MapView`,
   *   `SurfaceView`, `TextureView`, CameraX `PreviewView`, and Play services `AdView` and
   *   `BaseAdView`, with their subclasses, which draw nothing the capture can read and have no
   *   Compose equivalent. A View of a listed class, like a View or composable marked with
   *   `verifierSkip`, is recorded as an [ExcludedRegionAspect]; with `Skip.ALL` its subtree is not
   *   captured. The diff honors a region only where both screens declare one, lists every region in
   *   the report, and the migration gate allows an embedded View declared excluded. To add a class,
   *   pass `Exclusions.DEFAULT_CLASSES + ExcludedClass(name)`; see [Exclusions] and docs/diff.md,
   *   "Declared exclusions".
   * @param migratedRoots the Views the migration replaced the content of, for the migration gate:
   *   each root's whole subtree is walked and recorded ([ScreenState.gate], [GateCapture]); a
   *   `null` root, a target that was not found, is recorded as not on the screen. Empty by default,
   *   for a legacy screen or when no gate is wanted. A View under a root that is not Compose is
   *   allowed only when it is declared excluded: its class is in [excluded], or it, or the
   *   composable that embeds it, is marked with `verifierSkip`.
   * @param strict ignore every declared exclusion (strict mode, for automated grading where markers
   *   must not count): every subtree is captured, each declared region is still recorded as an
   *   [ExcludedRegionAspect] so that the report lists it as ignored, the gate allows no View, and
   *   `CaptureConditions.strict` is set, so that the diff ignores the regions too and compares this
   *   capture only with another strict one (docs/diff.md, "Strict mode").
   * @param extras what the capture records besides the aspects: an accessibility snapshot
   *   ([CaptureExtras.accessibility]) and test selectors ([CaptureExtras.testSelectors]); none by
   *   default.
   */
  fun capture(
    root: View,
    adapters: List<ViewCaptureAdapter> = emptyList(),
    imageCandidates: List<Int> = emptyList(),
    excluded: List<ExcludedClass> = Exclusions.DEFAULT_CLASSES,
    migratedRoots: List<View?> = emptyList(),
    strict: Boolean = false,
    extras: CaptureExtras = CaptureExtras.NONE,
  ): CaptureResult {
    val candidates =
      if (imageCandidates.isEmpty()) null
      else ImageCandidates(root.resources, root.context.theme, imageCandidates)
    val composeAdapters = adapters.filterIsInstance<ComposeCaptureAdapter>()
    val windows = capturedWindows(root)
    val aspects = mutableListOf<Aspect>()
    val drawableAlternatives = mutableListOf<DrawableAlternative>()
    val nodes = mutableListOf<CaptureNode>()
    val visited = mutableListOf<Pair<Node, ScreenWindow>>()
    // Running layer blocks again is safe only when both sides run the same code (docs/
    // visibility_capture.md, "Unknown layers").
    val recomputeLayerBlocks = extras.comparison == Comparison.COMPOSE_TO_COMPOSE
    for (window in windows) {
      visitWindow(root, window, excluded, strict, recomputeLayerBlocks) { node ->
        visited.add(node to window)
        val exclusion = node.exclusion
        if (exclusion != null) aspects.add(onScreen(region(node, exclusion), window))
        // A node whose subtree is not captured has no aspect of its own either.
        if (exclusion?.dropsSubtree == true) {
          nodes.add(onScreen(captureNode(node), window))
          return@visitWindow
        }
        when (node) {
          is Node.OfView -> {
            val viewAspects =
              ViewCapture.aspects(
                node.viewNode,
                adapters,
                candidates,
                composeToCompose = extras.comparison == Comparison.COMPOSE_TO_COMPOSE,
              )
            var emitted = false
            for (aspect in viewAspects) {
              // A drawable never makes a finding, so one that cannot be trusted is left out, as
              // for a Compose node whose visibility is uncertain.
              if (node.unverified != null && aspect is DrawableAspect) continue
              val captured =
                if (node.unverified == null) aspect else unverified(aspect, node.unverified)
              aspects.add(onScreen(captured, window))
              emitted = true
            }
            if (!emitted && node.origin == NodeOrigin.HOST && node.unverified != null) {
              aspects.add(
                onScreen(
                  UnverifiedAspect(
                    node.viewNode.id,
                    node.viewNode.visibleBounds,
                    COMPOSE_BRIDGE_PROVENANCE,
                    node.unverified,
                  ),
                  window,
                )
              )
            }
          }
          is Node.OfCompose -> {
            try {
              ComposeTextCapture.capture(node.composeNode)?.let {
                aspects.add(onScreen(it, window))
              }
              val baseIndex = aspects.size
              val composeToCompose = extras.comparison == Comparison.COMPOSE_TO_COMPOSE
              val imageCapture =
                ComposeImageCapture.captureWithAlternatives(
                  node.composeNode,
                  composeAdapters,
                  candidates,
                  recomputeLayerBlocks = composeToCompose,
                  reportDrawableUnverified = composeToCompose,
                  composeToCompose = composeToCompose,
                )
              for (aspect in imageCapture.aspects) {
                aspects.add(onScreen(aspect, window))
              }
              for (alt in imageCapture.drawableAlternatives) {
                val shiftedIndices = ArrayList<Int>(alt.memberIndices.size)
                for (localIndex in alt.memberIndices) {
                  shiftedIndices += baseIndex + localIndex
                }
                drawableAlternatives.add(
                  DrawableAlternative(
                    shiftedIndices,
                    onScreen(alt.composite, window) as DrawableAspect,
                  )
                )
              }
            } catch (e: ComposeBridgeLinkageException) {
              aspects.add(
                onScreen(
                  UnverifiedAspect(
                    node.composeNode.id,
                    node.composeNode.visibleBounds,
                    COMPOSE_BRIDGE_PROVENANCE,
                    e.message ?: COMPOSE_BRIDGE_REASON,
                  ),
                  window,
                )
              )
            }
          }
        }
        nodes.add(onScreen(captureNode(node), window))
      }
    }
    // Affordances and content descriptions come last: on some Compose versions, the first
    // accessibility query of a Compose host asks it for a layout, which must not reach the drawn
    // aspects of the capture (see docs/capture_timing.md).
    val collections = HashMap<NodeId, Pair<Boolean, Boolean>>()
    val semantics = HashMap<View, ComposeSemantics?>()
    val labels = HashMap<View, String>()
    if (extras.accessibility) {
      for ((visitedNode, _) in visited) {
        if (visitedNode.exclusion?.dropsSubtree == true) continue
        if (visitedNode is Node.OfView) {
          val view = visitedNode.viewNode.view
          if (view.labelFor != View.NO_ID) {
            val target = labeledView(view)
            if (target != null) {
              val text = (view as? TextView)?.text?.toString()
              val cd = view.contentDescription?.toString()
              val label =
                when {
                  !text.isNullOrBlank() -> text
                  !cd.isNullOrBlank() -> cd
                  else -> null
                }
              if (label != null) {
                labels.putIfAbsent(target, label)
              }
            }
          }
        }
      }
    }
    val a11yNodes = if (extras.accessibility) ArrayList<A11yNode>() else null
    val selectorEntries = if (extras.testSelectors) ArrayList<SelectorEntry>() else null

    for ((visitedNode, window) in visited) {
      if (visitedNode.exclusion?.dropsSubtree == true) continue
      when (visitedNode) {
        is Node.OfView -> {
          val viewNode = visitedNode.viewNode
          val info = ViewAffordanceCapture.nodeInfo(viewNode.view)
          collections[viewNode.id] =
            Pair(info.collectionInfo != null, info.collectionItemInfo != null)
          ViewAffordanceCapture.capture(viewNode, info)?.let { aspects.add(onScreen(it, window)) }
          ViewContentDescriptionCapture.capture(viewNode, info)?.let {
            aspects.add(onScreen(it, window))
          }
          if (a11yNodes != null) {
            val a11yNode =
              ViewAccessibilityCapture.capture(
                viewNode,
                info,
                labels[viewNode.view],
                visitedNode.origin == NodeOrigin.HOST,
              )
            a11yNodes.add(onScreen(a11yNode, window))
          }
          if (selectorEntries != null) {
            SelectorCapture.ofView(viewNode)?.let { selectorEntries.add(it) }
          }
        }
        is Node.OfCompose -> {
          val composeNode = visitedNode.composeNode
          val hostView = visitedNode.host.view
          if (hostView !in semantics) semantics[hostView] = ComposeSemantics.of(hostView)
          val hostSemantics = semantics[hostView]
          val info = ComposeAffordanceCapture.info(composeNode, visitedNode.host)
          // The semantics entry of a node that is not the root of its composition.
          val entry =
            if (hostSemantics == null || composeNode.layoutInfo.parentInfo == null) null
            else hostSemantics[composeNode.layoutInfo]
          when {
            info != null -> {
              collections[composeNode.id] =
                Pair(info.collectionInfo != null, info.collectionItemInfo != null)
            }
            hostSemantics != null && entry != null -> {
              // A node that siblings drawn above cover has no info; see ComposeSemantics.
              collections[composeNode.id] =
                Pair(hostSemantics.isCollection(entry), hostSemantics.isCollectionItem(entry))
            }
          }
          ComposeAffordanceCapture.capture(composeNode, visitedNode.host, info, hostSemantics)
            ?.let { aspects.add(onScreen(it, window)) }
          ComposeContentDescriptionCapture.capture(composeNode, info, hostSemantics)?.let {
            aspects.add(onScreen(it, window))
          }
          // Compared only when both captures are of Compose screens (docs/diff.md, "Compose
          // semantics"), so captured only then.
          if (extras.comparison == Comparison.COMPOSE_TO_COMPOSE) {
            ComposeSemanticsCapture.capture(
                composeNode,
                entry = entry,
                hasHostSemantics = hostSemantics != null,
              )
              ?.let { aspects.add(onScreen(it, window)) }
          }
          if (a11yNodes != null && hostSemantics != null) {
            val described = ComposeAffordanceCapture.isDescribed(composeNode, visitedNode.host)
            ComposeAccessibilityCapture.capture(composeNode, entry, hostSemantics, described)?.let {
              a11yNodes.add(onScreen(it, window))
            }
          }
          if (selectorEntries != null) {
            SelectorCapture.ofCompose(composeNode, entry)?.let { selectorEntries.add(it) }
          }
        }
      }
    }
    val captureWindows = windows.map { it.toCaptureWindow() }
    val nodesWithCollections = ArrayList<CaptureNode>()
    for (node in nodes) {
      val (collection, collectionItem) = collections[node.id] ?: Pair(false, false)
      nodesWithCollections += node.copy(collection = collection, collectionItem = collectionItem)
    }
    val viewNodeIds = IdentityHashMap<View, NodeId>()
    if (migratedRoots.isNotEmpty()) {
      for ((visitedNode, _) in visited) {
        if (visitedNode is Node.OfView) {
          viewNodeIds[visitedNode.viewNode.view] = visitedNode.viewNode.id
        }
      }
    }
    return CaptureResult(
      root.resources.displayMetrics.density,
      ViewCapture.conditions(root.resources.configuration).copy(strict = strict),
      ScreenState(
        aspects,
        nodesWithCollections,
        captureWindows,
        if (migratedRoots.isEmpty()) null
        else GateCapture.facts(migratedRoots, excluded, strict, viewNodeIds),
        accessibility = a11yNodes?.let { AccessibilitySnapshot(it) },
        selectors = selectorEntries?.let { SelectorSnapshot(it) },
        drawableAlternatives = drawableAlternatives,
      ),
      // A screen without Compose content (neither Compose nodes nor a Compose host) cannot be
      // compared as a Compose screen. Keeping HOST preserves the assertion when a Compose screen's
      // content is hidden or empty so that a blank-screen regression is reported as UNMATCHED.
      comparison =
        extras.comparison?.takeIf { _ ->
          nodesWithCollections.any {
            it.origin == NodeOrigin.COMPOSE || it.origin == NodeOrigin.HOST
          }
        },
    )
  }

  /**
   * The windows of the screen of [root] that a capture holds: every window but the framework's
   * floating text toolbar ([ScreenWindows.isFrameworkTextToolbar]), which is the platform's UI and
   * shows at different moments for each toolkit (docs/limitation.md, "Windows"). The windows keep
   * their z-order indices, so that the ids of their nodes (`w<index>/...`) stay those of
   * [visitScreen], which target resolution pairs them by; an index may be skipped.
   */
  internal fun capturedWindows(root: View): List<ScreenWindow> {
    val out = ArrayList<ScreenWindow>()
    for (window in ScreenWindows.of(root)) {
      if (!ScreenWindows.isFrameworkTextToolbar(window)) out.add(window)
    }
    return out
  }

  /** Visits the visible nodes of every window of the screen of [root], window by window. */
  internal fun visitScreen(
    root: View,
    excluded: List<ExcludedClass> = Exclusions.DEFAULT_CLASSES,
    strict: Boolean = false,
    recomputeLayerBlocks: Boolean = false,
    visit: (Node) -> Unit,
  ) {
    for (window in ScreenWindows.of(root)) {
      visitWindow(root, window, excluded, strict, recomputeLayerBlocks, visit)
    }
  }

  /**
   * Visits the visible nodes of [window]: those under [root] when it is [root]'s window, and
   * otherwise those under the window's root View, with ids under `w<index>`.
   */
  private fun visitWindow(
    root: View,
    window: ScreenWindow,
    excluded: List<ExcludedClass>,
    strict: Boolean,
    recomputeLayerBlocks: Boolean,
    visit: (Node) -> Unit,
  ) {
    val (start, rootPath) =
      if (window.root === root.rootView) {
        root to null
      } else {
        window.root to "$WINDOW_PATH${window.index}"
      }
    visitViews(
      start,
      rootPath,
      null,
      null,
      null,
      excluded,
      visit,
      strict = strict,
      recomputeLayerBlocks = recomputeLayerBlocks,
    )
  }

  /** The node of [node] for the capture, in window pixels. */
  private fun captureNode(node: Node): CaptureNode =
    when (node) {
      is Node.OfView ->
        CaptureNode(
          node.viewNode.id,
          node.viewNode.parentId,
          node.viewNode.bounds,
          origin = node.origin,
        )
      is Node.OfCompose ->
        CaptureNode(
          node.composeNode.id,
          node.composeNode.parentId,
          node.composeNode.bounds,
          origin = NodeOrigin.COMPOSE,
          layerRecomputed = node.composeNode.layerRecomputed,
        )
    }

  /** The aspect of the region that [exclusion] declares on [node], in window pixels. */
  private fun region(node: Node, exclusion: Exclusion): ExcludedRegionAspect {
    val captured = captureNode(node)
    val toolkit = if (node is Node.OfView) "view" else "compose"
    return ExcludedRegionAspect(
      captured.id,
      captured.bounds,
      "$toolkit ${captured.id.value} excluded",
      exclusion.declaredBy,
      exclusion.className,
      exclusion.skip,
    )
  }

  /**
   * A region declared not to be verified on one node: by the class list for a View, or by a
   * `verifierSkip` marker. The class list wins over a marker on the same View, since the harness
   * owns it.
   */
  internal class Exclusion(
    val declaredBy: ExcludedRegionAspect.DeclaredBy,
    val className: String?,
    val skip: Skip,
    val strict: Boolean,
  ) {
    /** Whether the node's subtree is left out: it skips everything, and not in strict mode. */
    val dropsSubtree: Boolean
      get() = !strict && skip == Skip.ALL
  }

  /** The exclusion of [view], from [excluded] or from its marker, or `null`. */
  private fun exclusionOf(view: View, excluded: List<ExcludedClass>, strict: Boolean): Exclusion? {
    val listed = Exclusions.match(view, excluded)
    if (listed != null) {
      return Exclusion(ExcludedRegionAspect.DeclaredBy.CLASS, listed.className, listed.skip, strict)
    }
    val marker = VerifierSkip.of(view) ?: return null
    return Exclusion(ExcludedRegionAspect.DeclaredBy.MARKER, null, marker, strict)
  }

  /** The exclusion that the marker of [node] declares, or `null`. */
  private fun exclusionOf(node: LayoutInfo, strict: Boolean): Exclusion? {
    val configuration = LayoutNodeBridge.semanticsConfiguration(node) ?: return null
    val marker = VerifierSkip.of(configuration) ?: return null
    return Exclusion(ExcludedRegionAspect.DeclaredBy.MARKER, null, marker, strict)
  }

  /** Moves [aspect] from the window pixels of [window] to screen pixels. */
  private fun onScreen(aspect: Aspect, window: ScreenWindow): Aspect =
    if (window.offsetX == 0 && window.offsetY == 0) aspect
    else aspect.moved(window.offsetX.toFloat(), window.offsetY.toFloat())

  private fun onScreen(node: CaptureNode, window: ScreenWindow): CaptureNode =
    if (window.offsetX == 0 && window.offsetY == 0) node
    else node.copy(bounds = node.bounds.moved(window.offsetX.toFloat(), window.offsetY.toFloat()))

  private fun onScreen(node: A11yNode, window: ScreenWindow): A11yNode =
    if (window.offsetX == 0 && window.offsetY == 0) node
    else node.moved(window.offsetX.toFloat(), window.offsetY.toFloat())

  /** One visible node of a screen, in the order the capture visits it. */
  internal sealed interface Node {
    /** What declares this node not to be verified, or `null`. */
    val exclusion: Exclusion?

    /**
     * @property unverified why the visibility of the View is uncertain, or `null` if it is not: the
     *   reason of the Compose node that embeds it.
     * @property origin [NodeOrigin.HOST] for a View that hosts Compose, [NodeOrigin.EMBEDDED_VIEW]
     *   for a View that Compose embeds or one under it, and [NodeOrigin.VIEW] otherwise.
     */
    class OfView(
      val viewNode: ViewNode,
      val unverified: String?,
      val origin: NodeOrigin,
      override val exclusion: Exclusion? = null,
    ) : Node

    /** @property host the View that hosts the Compose tree of [composeNode]. */
    class OfCompose(
      val composeNode: ComposeNode,
      val host: ViewNode,
      override val exclusion: Exclusion? = null,
    ) : Node
  }

  /**
   * Visits the visible nodes under [root] in pre-order, parents before children.
   *
   * The View tree of a Compose screen looks like this:
   * ```
   * DecorView > content > ComposeView > AndroidComposeView (the host)
   *                                       > LayoutNode tree (not Views)
   *                                       > AndroidViewsHandler > ViewFactoryHolder > embedded View
   *                                       > Compose's own Views (ViewLayer, ...)
   * ```
   *
   * The two toolkits nest in each other, so the capture is two functions that call each other: this
   * one collects the Views of a View tree, and hands each Compose host to [visitCompose]. The View
   * traversal visits the host but not its View children: Compose places and clips them, which the
   * View tree does not know about. [visitCompose] reaches an embedded View through the Compose node
   * that places it and hands it back here, clipped by that node's visible part.
   *
   * @param rootPath the id of [root], or `null` for the default View root id.
   * @param parentId the id of the node that embeds [root], or `null` for a window root.
   * @param clip the visible part of the Compose node that embeds [root], or `null`.
   * @param unverified why the visibility of [root] is uncertain, or `null`.
   * @param excluded the classes not to verify; a View of one, or a marked View, whose exclusion
   *   skips everything is visited without its descendants.
   * @param visit callback invoked in pre-order for each visible node.
   * @param embedded whether a Compose node embeds [root] ([LayoutNodeBridge.interopView]).
   * @param strict whether declared exclusions are ignored.
   * @param parentOpacity the opacity of the Compose node that embeds [root], or `null` if it is not
   *   known ([ViewTraversal.visibleNodes]).
   * @param recomputeLayerBlocks whether Compose layers of the block form are decided by running
   *   their block again ([ComposeTraversal.visibleNodes]).
   */
  internal fun visitViews(
    root: View,
    rootPath: String?,
    parentId: NodeId?,
    clip: PxRect?,
    unverified: String?,
    excluded: List<ExcludedClass>,
    visit: (Node) -> Unit,
    embedded: Boolean = false,
    strict: Boolean = false,
    parentOpacity: Float? = 1f,
    recomputeLayerBlocks: Boolean = false,
  ) {
    val clipPx = clip?.let(::toRectOutward)
    val descendInto = { view: View ->
      !isComposeHostSafe(view) && exclusionOf(view, excluded, strict)?.dropsSubtree != true
    }
    val views =
      if (rootPath == null) ViewTraversal.visibleNodes(root, descendInto = descendInto)
      else ViewTraversal.visibleNodes(root, rootPath, parentId, clipPx, descendInto, parentOpacity)
    for (node in views) {
      val exclusion = exclusionOf(node.view, excluded, strict)
      val hostCheck =
        try {
          isComposeHost(node.view)
        } catch (e: ComposeBridgeLinkageException) {
          visit(Node.OfView(node, e.message ?: COMPOSE_BRIDGE_REASON, NodeOrigin.HOST, exclusion))
          continue
        }
      val origin =
        when {
          hostCheck -> NodeOrigin.HOST
          embedded -> NodeOrigin.EMBEDDED_VIEW
          else -> NodeOrigin.VIEW
        }
      if (hostCheck && exclusion?.dropsSubtree != true) {
        val composeDescend = { child: LayoutInfo ->
          exclusionOf(child, strict)?.dropsSubtree != true
        }
        val composeNodes =
          try {
            ComposeTraversal.visibleNodes(node, composeDescend, recomputeLayerBlocks)
          } catch (e: ComposeBridgeLinkageException) {
            visit(Node.OfView(node, e.message ?: COMPOSE_BRIDGE_REASON, NodeOrigin.HOST, exclusion))
            continue
          }
        visit(Node.OfView(node, unverified, origin, exclusion))
        visitComposeNodes(
          node,
          composeNodes,
          unverified,
          excluded,
          strict,
          recomputeLayerBlocks,
          visit,
        )
      } else {
        visit(Node.OfView(node, unverified, origin, exclusion))
      }
    }
  }

  /**
   * Visits the visible [composeNodes] of [host] in pre-order, parents before children, and hands
   * each View that a node embeds ([LayoutNodeBridge.interopView]) to [visitViews], under that node
   * and clipped by its visible part.
   *
   * @param unverified why the visibility of [host] is uncertain, or `null` if it is not.
   */
  private fun visitComposeNodes(
    host: ViewNode,
    composeNodes: List<ComposeNode>,
    unverified: String?,
    excluded: List<ExcludedClass>,
    strict: Boolean,
    recomputeLayerBlocks: Boolean,
    visit: (Node) -> Unit,
  ) {
    for (composeNode in composeNodes) {
      val exclusion = exclusionOf(composeNode.layoutInfo, strict)
      visit(Node.OfCompose(composeNode, host, exclusion))
      if (exclusion?.dropsSubtree == true) continue
      val embedded =
        try {
          LayoutNodeBridge.interopView(composeNode.layoutInfo)
        } catch (_: ComposeBridgeLinkageException) {
          null
        } ?: continue
      if (!embedded.isAttachedToWindow) continue
      visitViews(
        embedded,
        "${composeNode.id.value}/$EMBEDDED_VIEW_PATH",
        composeNode.id,
        composeNode.visibleBounds,
        composeNode.visibilityUnverified ?: unverified,
        excluded,
        visit,
        embedded = true,
        strict = strict,
        parentOpacity = composeNode.opacity,
        recomputeLayerBlocks = recomputeLayerBlocks,
      )
    }
  }

  /**
   * Whether [view] hosts a Compose tree: it is the `AndroidComposeView` that a `ComposeView`
   * creates. The host itself is a View, but its content is not: it is the Compose tree.
   */
  private fun isComposeHost(view: View): Boolean = LayoutNodeBridge.root(view) != null

  /**
   * Safe Compose-host check for `ViewTraversal.descendInto`: if `LayoutNodeBridge` fails with a
   * [ComposeBridgeLinkageException], treat the View as a non-descending leaf so internal children
   * of `AndroidComposeView` are not walked as ordinary Views before [visitViews] reports the error.
   */
  private fun isComposeHostSafe(view: View): Boolean =
    try {
      isComposeHost(view)
    } catch (_: ComposeBridgeLinkageException) {
      true
    }

  /**
   * The smallest whole-pixel rectangle that contains [rect], so that the clip never cuts drawn
   * pixels.
   */
  private fun toRectOutward(rect: PxRect): Rect =
    Rect(
      floor(rect.left).toInt(),
      floor(rect.top).toInt(),
      ceil(rect.right).toInt(),
      ceil(rect.bottom).toInt(),
    )

  @OptIn(ReportOnly::class)
  private fun unverified(aspect: Aspect, reason: String): Aspect =
    aspect as? UnverifiedAspect
      ?: UnverifiedAspect(aspect.nodeId, aspect.bounds, aspect.provenance, reason)

  private const val EMBEDDED_VIEW_PATH = "v"
  private const val COMPOSE_BRIDGE_PROVENANCE = "LayoutNodeBridge"
  private const val COMPOSE_BRIDGE_REASON =
    "Compose runtime binary is incompatible with LayoutNodeBridge"

  /** The prefix of the root id of a window other than the given View's, followed by its index. */
  private const val WINDOW_PATH = "w"

  /**
   * The View that [label] labels ([View.getLabelFor]), looked up from the inside out as the
   * framework does: in [label]'s own subtree, then in each ancestor's, so that the label of a row
   * inflated from a shared layout finds the field of its own row, not the first one of the window.
   */
  private fun labeledView(label: View): View? {
    var scope: View? = label
    while (scope != null) {
      scope.findViewById<View>(label.labelFor)?.let {
        return it
      }
      scope = scope.parent as? View
    }
    return null
  }
}
