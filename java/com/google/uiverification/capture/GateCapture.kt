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

import android.annotation.SuppressLint
import android.content.res.Resources
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.layout.LayoutInfo
import com.google.uiverification.aspect.ExcludedRegionAspect.DeclaredBy
import com.google.uiverification.aspect.GateFacts
import com.google.uiverification.aspect.GateRoot
import com.google.uiverification.aspect.GateView
import com.google.uiverification.aspect.NodeId
import com.google.uiverification.aspect.NodeOrigin
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.capture.compose.LayoutNodeBridge
import com.google.uiverification.capture.view.ViewToWindow
import com.google.uiverification.marker.Skip
import com.google.uiverification.marker.VerifierSkip
import com.google.uiverification.marker.of

/**
 * Walks the whole subtree of each migrated root for the migration gate ([GateFacts], docs/diff.md,
 * "Migration gate").
 *
 * The walk is structural and never reads what a node is called: a host is a View that holds a root
 * layout node ([LayoutNodeBridge.root], Compose's `Owner`), and an embedded View is what a layout
 * node returns from [LayoutNodeBridge.interopView]. It does not enter a host's View children:
 * Compose's own Views (`AndroidViewsHandler`, ripple hosts) are never reached, and a View that app
 * code adds to a host directly is neither placed nor drawn by Compose (docs/limitation.md). Unlike
 * the capture, it walks Views of any visibility and every layout node, placed or not: a legacy View
 * left `GONE` under the root, or an `AndroidView` composed out of sight, is not Compose either.
 *
 * A View declared excluded is allowed, with its subtree, and listed: its class or a superclass is
 * in the class list, which is the only name the walk reads (overview.md R4, "Exception: declared
 * exclusions"), or it is marked with `View.verifierSkip`, or the layout node that embeds it, or an
 * ancestor of that node, is marked with `Modifier.verifierSkip`, whatever the categories. In strict
 * mode no declaration counts: a declared View that is not Compose is judged like any other, and
 * keeps what declared it for the report.
 */
internal object GateCapture {

  /**
   * Returns the facts of every root of [roots], and of every other window of their screen, with the
   * classes of [excluded] and the marked Views allowed; with [strict], no View is allowed, and the
   * declared Views that are not Compose keep what declared them for the report.
   *
   * A window that no root is in is walked from its `android.R.id.content` View (found by id, not by
   * class), or from its root View when it has none, so that the frame a dialog window puts around
   * its content is not judged: a Compose `Dialog` passes, a View `AlertDialog` does not.
   */
  fun facts(
    roots: List<View?>,
    excluded: List<ExcludedClass>,
    strict: Boolean = false,
    nodeIds: Map<View, NodeId> = emptyMap(),
  ): GateFacts {
    val result = ArrayList<GateRoot>()
    for (root in roots) {
      // A target that the seam did not find is not on the screen: it is recorded, so that the gate
      // reports it, and not dropped, which would let the gate judge only the other roots.
      result +=
        if (root == null) GateRoot(null, null, 0, emptyList())
        else walk(root, excluded, strict, nodeIds[root])
    }
    val windows = ArrayList<GateRoot>()
    val attached = roots.firstOrNull { it?.isAttachedToWindow == true }
    if (attached != null) {
      for (window in ScreenWindows.of(attached)) {
        if (roots.any { it?.isAttachedToWindow == true && it.rootView === window.root }) continue
        // The platform's text toolbar is not code of the app (ScreenCapture.capturedWindows).
        if (ScreenWindows.isFrameworkTextToolbar(window)) continue
        val content = window.root.findViewById<View>(android.R.id.content) ?: window.root
        windows += walk(content, excluded, strict, nodeIds[content]).copy(window = window.index)
      }
    }
    return GateFacts(result, windows)
  }

  private fun walk(
    root: View,
    excluded: List<ExcludedClass>,
    strict: Boolean,
    nodeId: NodeId? = null,
  ): GateRoot {
    if (!root.isAttachedToWindow)
      return GateRoot(null, idName(root), 0, emptyList(), nodeId = nodeId)
    val walk = Walk(root, excluded, strict)
    when {
      isHost(root) -> {
        walk.hosts++
        walk.layoutNodes(root)
      }
      root is ViewGroup -> {
        for (index in 0 until root.childCount) walk.judge(root.getChildAt(index), embedded = false)
      }
    }
    return GateRoot(walk.screenBounds(root), idName(root), walk.hosts, walk.views, nodeId = nodeId)
  }

  /** One walk under [root], in the window pixels of [root]'s window moved to the screen. */
  private class Walk(
    root: View,
    private val excluded: List<ExcludedClass>,
    private val strict: Boolean,
  ) {
    var hosts = 0
    val views = ArrayList<GateView>()
    private val window = ScreenWindows.of(root).firstOrNull { it.root === root.rootView }

    /**
     * Judges [view] and, when it is Compose, walks what is under it.
     *
     * @param skipAbove the union of `Modifier.verifierSkip` categories on the layout node that
     *   embeds [view] and its Compose ancestors, or `null` when none is marked.
     */
    fun judge(view: View, embedded: Boolean, skipAbove: Skip? = null) {
      val origin = if (embedded) NodeOrigin.EMBEDDED_VIEW else NodeOrigin.VIEW
      val listed = Exclusions.match(view, excluded)
      val markerSkip = combineSkip(skipAbove, VerifierSkip.of(view))
      val declaredBy =
        when {
          listed != null -> DeclaredBy.CLASS
          markerSkip != null -> DeclaredBy.MARKER
          else -> null
        }
      val declaredSkip =
        when {
          listed != null -> Skip.ALL
          else -> markerSkip
        }
      when {
        // In strict mode a declaration changes nothing but the report; outside strict mode only a
        // full exclusion (Skip.ALL) allows a non-Compose View in the gate.
        declaredSkip == Skip.ALL && !strict ->
          views += gateView(view, origin, listed?.className, declaredBy, declaredSkip)
        isHost(view) -> {
          hosts++
          layoutNodes(view)
        }
        !embedded && wrapsHosts(view) -> {
          val group = view as ViewGroup
          for (index in 0 until group.childCount) judge(group.getChildAt(index), embedded = false)
        }
        else -> views += gateView(view, origin, listed?.className, declaredBy, declaredSkip)
      }
    }

    /**
     * Walks every layout node of [host] and judges each View a node embeds, carrying the union of
     * `Modifier.verifierSkip` categories declared on the node and its ancestors.
     */
    fun layoutNodes(host: View) {
      val stack = ArrayList<Pair<LayoutInfo, Skip?>>()
      stack += Pair(LayoutNodeBridge.root(host) ?: return, null)
      while (stack.isNotEmpty()) {
        val (node, skipAbove) = stack.removeAt(stack.size - 1)
        val effectiveSkip = combineSkip(skipAbove, skipOf(node))
        val interop = LayoutNodeBridge.interopView(node)
        if (interop != null) judge(interop, embedded = true, effectiveSkip)
        val children = LayoutNodeBridge.children(node)
        for (index in children.indices.reversed()) stack += Pair(children[index], effectiveSkip)
      }
    }

    private fun skipOf(node: LayoutInfo): Skip? {
      val configuration = LayoutNodeBridge.semanticsConfiguration(node) ?: return null
      return VerifierSkip.of(configuration)
    }

    private fun combineSkip(a: Skip?, b: Skip?): Skip? =
      when {
        a == null -> b
        b == null -> a
        else -> a or b
      }

    /**
     * [view]'s bounds on the screen: the box it covers as drawn, with its and its ancestors'
     * transforms ([ViewToWindow.bounds], as for the captured nodes), moved by the window's offset.
     */
    fun screenBounds(view: View): PxRect {
      val box = ViewToWindow.bounds(view)
      val dx = window?.offsetX ?: 0
      val dy = window?.offsetY ?: 0
      return PxRect.of(box.left + dx, box.top + dy, box.right + dx, box.bottom + dy)
    }

    private fun gateView(
      view: View,
      origin: NodeOrigin,
      className: String?,
      declaredBy: DeclaredBy?,
      declaredSkip: Skip?,
    ): GateView {
      val visible = view.isShown && view.getGlobalVisibleRect(Rect())
      val allowed = declaredSkip == Skip.ALL && !strict
      return GateView(
        screenBounds(view),
        origin,
        visible,
        allowed,
        idName(view),
        className,
        declaredBy,
        declaredSkip,
      )
    }
  }

  /** Whether [view] holds a Compose tree. */
  private fun isHost(view: View): Boolean = LayoutNodeBridge.root(view) != null

  /** Whether [view] has children and every one is a host: a `ComposeView`, a popup's root. */
  @SuppressLint("UseKtx") // Avoids a core-ktx dependency: compiled into the app under test.
  private fun wrapsHosts(view: View): Boolean {
    if (view !is ViewGroup || view.childCount == 0) return false
    for (index in 0 until view.childCount) {
      if (!isHost(view.getChildAt(index))) return false
    }
    return true
  }

  /** The resource entry name of [view]'s id, for reports, or `null`. */
  private fun idName(view: View): String? {
    if (view.id == View.NO_ID) return null
    return try {
      view.resources.getResourceEntryName(view.id)
    } catch (e: Resources.NotFoundException) {
      null
    }
  }
}
