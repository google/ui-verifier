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

// LayoutNode is internal to Compose UI, and there is no public API that lists a node's children.
// This file is the only place that reaches into Compose internals, and it does so at compile time
// so that a Compose version change breaks the build instead of failing silently at run time.
@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE", "ERROR_SUPPRESSION")

package com.google.uiverification.capture.compose

import android.annotation.SuppressLint
import android.view.View
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.paint
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.layout.ModifierInfo
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.InteroperableComposeUiNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.Nodes
import androidx.compose.ui.platform.InspectableValue
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.ValueElementSequence
import androidx.compose.ui.semantics.SemanticsConfiguration
import androidx.compose.ui.unit.Density
import com.google.uiverification.aspect.PxRect

/**
 * Thrown when the host app's Compose UI runtime binary is incompatible with the compile-time
 * internal signatures called by [LayoutNodeBridge]. `ScreenCapture` catches this and reports the
 * Compose host as unverified rather than crashing the test run.
 */
class ComposeBridgeLinkageException(cause: LinkageError) :
  RuntimeException("Compose runtime binary is incompatible with LayoutNodeBridge: $cause", cause)

/**
 * Compile-time access to the Compose layout tree.
 *
 * Everything else in the capture code goes through this object, so the internal surface stays
 * small: [root], [children], [semanticsConfiguration], [isTransparent], [layerAlpha], [layerClips],
 * [ownClips], [painter], and [drawNodes] are internal to Compose, and [interopView] is a public API
 * marked for use inside Compose UI only. The internal members that only some Compose versions have
 * are in [LayoutNodeBridgeCompat], of which a build compiles the source for its Compose version.
 * See `docs/compose_internals_bridge.md` for the experiments and trade-offs behind this boundary.
 */
object LayoutNodeBridge {

  private inline fun <T> bridgeCall(block: () -> T): T =
    try {
      block()
    } catch (e: LinkageError) {
      throw ComposeBridgeLinkageException(e)
    }

  /**
   * Returns the root layout node hosted by [view], or `null` if [view] does not host Compose.
   *
   * Every View that hosts a Compose layout tree implements Compose's `Owner` interface, which holds
   * the root node.
   */
  fun root(view: View): LayoutInfo? = bridgeCall { (view as? androidx.compose.ui.node.Owner)?.root }

  /** Returns the children of [node] in placement order, with virtual nodes unfolded. */
  fun children(node: LayoutInfo): List<LayoutInfo> = bridgeCall {
    (node as androidx.compose.ui.node.LayoutNode).children
  }

  /**
   * Returns the semantics properties set directly on [node], not merged with its descendants, or
   * `null` if it has none.
   */
  fun semanticsConfiguration(node: LayoutInfo): SemanticsConfiguration? = bridgeCall {
    (node as androidx.compose.ui.node.LayoutNode).semanticsConfiguration
  }

  /**
   * Returns whether the content of [node] is drawn with zero opacity, because a graphics layer on
   * [node] or on one of its ancestors has `alpha` 0 (for example `Modifier.alpha(0f)`).
   *
   * The check starts at the node's innermost modifier, where its content and its children are
   * drawn, and walks outward through every modifier of the node and its ancestors. Compose runs the
   * same check, from the node's outermost modifier, to hide nodes from accessibility and autofill.
   */
  fun isTransparent(node: LayoutInfo): Boolean = bridgeCall {
    (node as androidx.compose.ui.node.LayoutNode).innerCoordinator.isTransparent()
  }

  /**
   * The graphics layers on one node that cut off what its descendants draw outside them.
   *
   * @property offscreen the intersection of the window bounds of the layers known to draw through
   *   an offscreen buffer, or `null` if there are none.
   * @property unknown the intersection of the window bounds of the layers whose offscreen buffer
   *   cannot be determined, or `null` if there are none.
   * @property recomputed the intersection of the window bounds of the layers found to draw through
   *   an offscreen buffer by running their block again (see [layerClips]), or `null` if there are
   *   none.
   */
  class LayerClips(val offscreen: PxRect?, val unknown: PxRect?, val recomputed: PxRect? = null)

  /**
   * Returns the graphics layers on [node] that may cut off its descendants, or `null` if there are
   * none.
   *
   * A layer that draws through an offscreen buffer the size of its coordinator cuts off whatever is
   * drawn outside that buffer. Whether a layer uses such a buffer depends on its compositing
   * strategy, alpha, blend mode, color filter, and render effect; see [drawsOffscreen]. The layer
   * object itself does not expose these values, so they are read from what configured the layer:
   * `Modifier.graphicsLayer(...)` with parameters, and the modifiers built on it such as
   * `Modifier.alpha`, list them as public inspectable values.
   *
   * A layer configured in any other way is reported in [LayerClips.unknown]: one placed by a parent
   * layout or a custom layout modifier calling `placeWithLayer`, and one configured by the block
   * form `Modifier.graphicsLayer { ... }`. The block could be run again, as Compose does for
   * semantics, but its result can differ from what the layer was last given (a block that reads a
   * value other than snapshot state), and nothing tells whether it does: the alpha the layer was
   * last given, which the bridge compared with the block's before, is private in Compose 1.11 and
   * 1.12 (`NodeCoordinator.lastLayerAlpha`). Compose 1.13 added the internal
   * `NodeCoordinator.alpha`, which [layerAlpha] reads there, but it gives only the alpha: whether
   * the layer draws offscreen also depends on its compositing strategy, blend mode, color filter,
   * and render effect, which stay private, so such a layer stays in [LayerClips.unknown] on every
   * Compose version.
   *
   * **Why this is a workaround.** Compose has no API, public or internal, that returns the
   * compositing settings of a node's layer: the layer object that holds them
   * (`GraphicsLayerOwnerLayer.graphicsLayer`) is private, and the block a coordinator configures
   * its layer with (`NodeCoordinator.layerBlock`) is protected. Reading the private field would
   * need reflection, which the UI Verification Oracle does not allow. The settings are therefore
   * read again from the modifier that configured the layer, which depends on two things Compose
   * does not promise:
   * - The element of `Modifier.graphicsLayer(...)` is the same class for every call of the public
   *   function, and lists its values as inspectable values.
   * - A layer modifier's layer is on the coordinator that its own coordinator wraps.
   *
   * The rest of this object only reaches internal members, which the compiler checks against the
   * Compose version in use. The two points above are behavior, so a Compose update can break them
   * without breaking the build; `ComposeTraversalLayerPixelTest` checks each of them against
   * pixels.
   *
   * **Running the block again, for regressions.** With [recomputeBlocks], which the capture sets
   * only in a Compose-to-Compose comparison, the block of `Modifier.graphicsLayer { ... }` is run
   * again on a scope that records what it sets ([recomputedDrawsOffscreen]), and the layer is then
   * decided by the same rule as the parameter form, in [LayerClips.recomputed] instead of
   * [LayerClips.unknown]. Both captures of such a comparison run the same code on the same virtual
   * clock, so a block that reads a value other than snapshot state reads the same on both sides,
   * which a migration cannot assume. A layer that a parent places with `placeWithLayer` stays
   * unknown: its block is a local value of the parent's placement code.
   */
  @ComposeInternalsWorkaround
  fun layerClips(node: LayoutInfo, recomputeBlocks: Boolean = false): LayerClips? = bridgeCall {
    val layoutNode = node as androidx.compose.ui.node.LayoutNode
    var offscreen: PxRect? = null
    var unknown: PxRect? = null
    var recomputed: PxRect? = null
    var modifierInfo: List<ModifierInfo>? = null
    val inner = layoutNode.innerCoordinator
    var coordinator: androidx.compose.ui.node.NodeCoordinator? = layoutNode.outerCoordinator
    while (coordinator != null) {
      if (coordinator.layer != null) {
        var byBlock = false
        val drawn =
          when {
            coordinator === layoutNode.outerCoordinator ->
              if (placedByRoot(layoutNode)) false else null
            else -> {
              val placer =
                coordinator.wrappedBy as? androidx.compose.ui.node.LayoutModifierNodeCoordinator
              if (placer == null) {
                null
              } else {
                // Read once per node, and only when a layer needs it.
                if (modifierInfo == null) {
                  modifierInfo = layoutNode.getModifierInfo()
                }
                val element = ownerElement(modifierInfo, placer)
                elementDrawsOffscreen(element)
                  ?: if (recomputeBlocks) {
                    recomputedDrawsOffscreen(element, coordinator, layoutNode.density)?.also {
                      byBlock = true
                    }
                  } else {
                    null
                  }
              }
            }
          }
        if (drawn != false) {
          val px = coordinator.boundsInWindow()
          val rect = PxRect(px.left, px.top, px.right, px.bottom)
          when {
            drawn == null -> unknown = ComposeTraversal.clipTo(unknown, rect)
            byBlock -> recomputed = ComposeTraversal.clipTo(recomputed, rect)
            else -> offscreen = ComposeTraversal.clipTo(offscreen, rect)
          }
        }
      }
      if (coordinator === inner) break
      coordinator = coordinator.wrapped
    }
    if (offscreen == null && unknown == null && recomputed == null) {
      null
    } else {
      LayerClips(offscreen, unknown, recomputed)
    }
  }

  /**
   * Returns whether the layer that [element], the block form `Modifier.graphicsLayer { ... }`,
   * configures on [coordinator] draws through an offscreen buffer, by running its block again, or
   * `null` if [element] is not that form or the answer cannot be trusted.
   *
   * The element's type is private to Compose and recognized as in [elementDrawsOffscreen], by being
   * of the same type as an element built with the public function; its inspectable values list the
   * block, by the name `block`, and nothing reads its fields. The block runs on a
   * [LayoutNodeBridgeCompat.RecordingScope] of the layer's size and [density], which starts from
   * the default values as Compose's own scope does, and the settings it records are decided by
   * [drawsOffscreen]. The answer is `null` when the block throws, when it sets a value that the
   * model does not cover (the outsets of Compose 1.13), or, on Compose 1.13 and later, when the
   * alpha it sets now differs from the alpha the layer was last given
   * ([LayoutNodeBridgeCompat.layerAlpha]): the layer no longer holds what the block gives.
   *
   * Workaround: relies on the first point under "Why this is a workaround" in [layerClips] for the
   * block form, and on the block giving the layer the same values when it runs again.
   */
  @ComposeInternalsWorkaround
  private fun recomputedDrawsOffscreen(
    element: Modifier?,
    coordinator: androidx.compose.ui.node.NodeCoordinator,
    density: Density,
  ): Boolean? {
    if (element == null || element.javaClass !== blockGraphicsLayerElementType) return null
    var block: Function1<*, *>? = null
    for (property in inspectorProperties(element as ModifierNodeElement<*>)) {
      if (property.name == BLOCK) block = property.value as? Function1<*, *>
    }
    @Suppress("UNCHECKED_CAST") val run = block as? (GraphicsLayerScope) -> Unit ?: return null
    val size = coordinator.size
    val scope =
      LayoutNodeBridgeCompat.RecordingScope(
        density.density,
        density.fontScale,
        Size(size.width.toFloat(), size.height.toFloat()),
      )
    try {
      run(scope)
    } catch (e: RuntimeException) {
      return null
    }
    if (!scope.modelsEveryValue) return null
    val given = LayoutNodeBridgeCompat.layerAlpha(coordinator)
    val clampedAlpha = if (scope.alpha.isNaN()) 0f else scope.alpha.coerceIn(0f, 1f)
    if (given != null && given.coerceIn(0f, 1f) != clampedAlpha) return null
    return drawsOffscreen(
      scope.compositingStrategy,
      clampedAlpha,
      scope.blendMode,
      scope.colorFilter,
      scope.renderEffect,
    )
  }

  /**
   * Returns the product of the alphas of the graphics layers on [node], or `null` if the alpha of
   * one of them cannot be read. 1 when the node has no layer.
   *
   * On Compose 1.13 and later, the alpha of every layer is read from Compose's internal
   * `NodeCoordinator.alpha` ([LayoutNodeBridgeCompat.layerAlpha]), the alpha the layer was last
   * given, so it covers the block form `Modifier.graphicsLayer { ... }` and the layers a parent
   * places its children with (`placeWithLayer`, as a lazy list does for its items) too.
   *
   * Before Compose 1.13, that member does not exist, and the alpha the layer was last given is
   * private. The layers are then found as in [layerClips], and the alpha of each is read the same
   * way, from the inspectable values of the `Modifier.graphicsLayer(...)` with parameters that
   * configured it (`Modifier.alpha` is built on it). The alpha of any other layer, one placed by a
   * parent layout or configured by the block form, cannot be read, for the reasons given there, and
   * the result is then `null`: an opacity that may be wrong is not reported. One exception: the
   * root of a composition places each of its children with a layer that it gives no values, so of
   * alpha 1 (`RootMeasurePolicy`, which every Compose owner, a `ComposeView`, a dialog, or a popup,
   * measures its root with); without it, every text of a screen would lose its opacity.
   *
   * Workaround: on Compose 1.13 and later, relies on `NodeCoordinator.alpha` being the alpha the
   * layer draws with. Before, relies on both points under "Why this is a workaround" in
   * [layerClips], and on `RootMeasurePolicy` placing the root's children with a layer of default
   * values. `TextOpacityCaptureTest` checks the opacities against pixels.
   */
  @ComposeInternalsWorkaround
  fun layerAlpha(node: LayoutInfo): Float? = bridgeCall {
    val layoutNode = node as androidx.compose.ui.node.LayoutNode
    var product = 1f
    var modifierInfo: List<ModifierInfo>? = null
    val inner = layoutNode.innerCoordinator
    var coordinator: androidx.compose.ui.node.NodeCoordinator? = layoutNode.outerCoordinator
    while (coordinator != null) {
      if (coordinator.layer != null) {
        val read = LayoutNodeBridgeCompat.layerAlpha(coordinator)
        when {
          read != null -> product *= clampAlpha(read)
          // A layer the parent placed the node with. Only the root's is known: see above.
          coordinator === layoutNode.outerCoordinator -> if (!placedByRoot(layoutNode)) return null
          else -> {
            val placer =
              coordinator.wrappedBy as? androidx.compose.ui.node.LayoutModifierNodeCoordinator
                ?: return null
            if (modifierInfo == null) {
              modifierInfo = layoutNode.getModifierInfo()
            }
            val a = elementAlpha(ownerElement(modifierInfo, placer)) ?: return null
            product *= clampAlpha(a)
          }
        }
      }
      if (coordinator === inner) break
      coordinator = coordinator.wrapped
    }
    product
  }

  /**
   * Whether [layerAlpha] reads the alpha of every layer, including the block form of
   * `Modifier.graphicsLayer` and the layers a parent places its children with: on Compose 1.13 and
   * later ([LayoutNodeBridgeCompat.layerAlpha]).
   */
  val readsEveryLayerAlpha: Boolean
    get() = LayoutNodeBridgeCompat.READS_EVERY_LAYER_ALPHA

  /** Whether the parent of [node] is the root of its composition. */
  private fun placedByRoot(node: androidx.compose.ui.node.LayoutNode): Boolean {
    val parent = node.parentInfo ?: return false
    return parent.parentInfo == null
  }

  /**
   * Returns the alpha of the layer placed by [element], or `null` if [element] is not
   * `Modifier.graphicsLayer(...)` with parameters. The alpha is matched by its name, as in
   * [elementDrawsOffscreen].
   *
   * Workaround: relies on the first point under "Why this is a workaround" in [layerClips].
   */
  @ComposeInternalsWorkaround
  private fun elementAlpha(element: Modifier?): Float? {
    if (element == null || element.javaClass !== graphicsLayerElementType) return null
    for (property in inspectorProperties(element as ModifierNodeElement<*>)) {
      if (property.name == "alpha") return property.value as? Float
    }
    return null
  }

  /**
   * Returns the modifier that placed the coordinator wrapped by [placer]: the layout modifier that
   * owns [placer].
   *
   * Modifiers that are not layout modifiers share the coordinator of the next layout modifier after
   * them, so among the modifiers on [placer], the owner is the last one.
   *
   * Workaround: relies on the second point under "Why this is a workaround" in [layerClips].
   */
  @ComposeInternalsWorkaround
  @SuppressLint("ModifierFactoryExtensionFunction") // Looks up an existing element; builds none.
  private fun ownerElement(
    infos: List<ModifierInfo>,
    placer: androidx.compose.ui.node.NodeCoordinator,
  ): Modifier? = infos.findLast { it.coordinates === placer }?.modifier

  /**
   * Returns whether the layer placed by [element] draws through an offscreen buffer, or `null` if
   * [element] is not `Modifier.graphicsLayer(...)` with parameters.
   *
   * The element's type is private to Compose. It is recognized by being of the same type as an
   * element built with the public function, so other modifiers are never inspected: inspecting a
   * modifier that does not list its own values makes Compose read its fields by reflection. The
   * values are matched by their types, which are distinct among the element's values, except the
   * alpha, which is one of several `Float` values and is matched by its name, the parameter's name.
   * The element's alpha is the alpha its layer is given.
   *
   * Workaround: relies on the first point under "Why this is a workaround" in [layerClips].
   */
  @ComposeInternalsWorkaround
  private fun elementDrawsOffscreen(element: Modifier?): Boolean? {
    if (element == null || element.javaClass !== graphicsLayerElementType) return null
    var alpha: Float? = null
    var strategy: CompositingStrategy? = null
    var blendMode = BlendMode.SrcOver
    var colorFilter: ColorFilter? = null
    var renderEffect: RenderEffect? = null
    for (property in inspectorProperties(element as ModifierNodeElement<*>)) {
      if (property.name == "alpha") {
        alpha = property.value as? Float ?: return null
        continue
      }
      when (val value = property.value) {
        is CompositingStrategy -> {
          if (strategy != null) return null
          strategy = value
        }
        is BlendMode -> blendMode = value
        is ColorFilter -> colorFilter = value
        is RenderEffect -> renderEffect = value
      }
    }
    return drawsOffscreen(
      strategy ?: return null,
      alpha ?: return null,
      blendMode,
      colorFilter,
      renderEffect,
    )
  }

  /**
   * Reads the properties populated by [element]'s explicit
   * [ModifierNodeElement.inspectableProperties] implementation directly, bypassing
   * `ModifierNodeElement.inspectableElements` (which queries `KClass.simpleName`). Call ONLY on
   * element types verified to override `inspectableProperties` without falling back to Compose's
   * reflective `tryPopulateReflectively`.
   */
  private fun inspectorProperties(element: ModifierNodeElement<*>): ValueElementSequence =
    InspectorInfo().apply { with(element) { inspectableProperties() } }.properties

  /**
   * The class of the element that `Modifier.graphicsLayer(...)` with parameters returns, which is
   * private to Compose.
   *
   * Workaround: relies on the first point under "Why this is a workaround" in [layerClips].
   */
  @ComposeInternalsWorkaround
  private val graphicsLayerElementType: Class<*> = Modifier.graphicsLayer(alpha = 0.5f).javaClass

  /**
   * The class of the element that the block form `Modifier.graphicsLayer { ... }` returns, which is
   * private to Compose and lists its block as an inspectable value, explicitly and without
   * reflection.
   *
   * Workaround: relies on the first point under "Why this is a workaround" in [layerClips], for the
   * block form.
   */
  @ComposeInternalsWorkaround
  private val blockGraphicsLayerElementType: Class<*> = Modifier.graphicsLayer {}.javaClass

  /** The name of the inspectable value of the block form's element that holds the block. */
  private const val BLOCK = "block"

  /**
   * The class of the element that `Modifier.paint(...)`, `Image`, and `Icon` return, which is
   * private to Compose and overrides `inspectableProperties` explicitly without reflection.
   */
  @ComposeInternalsWorkaround
  private val painterElementType: Class<*> = Modifier.paint(EmptyPainter).javaClass

  private object EmptyPainter : Painter() {
    override val intrinsicSize: Size
      get() = Size.Unspecified

    override fun DrawScope.onDraw() {}
  }

  /**
   * Returns whether a layer with these values draws through an offscreen buffer under hardware
   * rendering.
   *
   * This mirrors `androidx.compose.ui.graphics.layer.GraphicsLayerV29`, the internal Compose class
   * that implements graphics layers on Android 10 (API 29) and later with a platform `RenderNode`.
   * It gives the render node a compositing layer, which is an offscreen buffer, when the strategy
   * is [CompositingStrategy.Offscreen] or when a blend mode, color filter, or render effect is set
   * (its `requiresCompositingLayer`). Otherwise the render node is marked as having overlapping
   * rendering, so the platform draws it through an offscreen buffer when its alpha is below 1;
   * [CompositingStrategy.ModulateAlpha] turns this off and applies the alpha to each draw call.
   */
  private fun drawsOffscreen(
    strategy: CompositingStrategy,
    alpha: Float,
    blendMode: BlendMode,
    colorFilter: ColorFilter?,
    renderEffect: RenderEffect?,
  ): Boolean =
    strategy == CompositingStrategy.Offscreen ||
      blendMode != BlendMode.SrcOver ||
      colorFilter != null ||
      renderEffect != null ||
      (strategy != CompositingStrategy.ModulateAlpha && alpha < 1f)

  /**
   * A modifier node that draws, with the area it draws in.
   *
   * @property coordinates the area the node draws in: the size of its drawing and where it is.
   * @property measures whether the node also decides the size of its content, as a layout modifier
   *   does. `Image`, `Icon`, `Modifier.paint`, and Coil's `AsyncImage` draw with such a node;
   *   `Modifier.background`, `drawBehind`, and `Canvas` do not.
   */
  class DrawNode(
    val node: DrawModifierNode,
    val coordinates: LayoutCoordinates,
    val measures: Boolean,
  )

  /**
   * Returns the modifier nodes of [node] that draw, from the outermost to the innermost.
   *
   * **Why this is a workaround.** No API lists a layout node's modifier nodes. The chain and the
   * node kinds are read from Compose's internal `NodeChain`; the kinds are the ones Compose
   * dispatches drawing and measuring with, so that a modifier written with the older `Modifier`
   * element API (wrapped in a node that implements every interface) counts only for what it does.
   * The compiler checks these members, but not their meaning, so `ComposeImageCaptureTest` checks
   * against pixels that the nodes reported here are the ones that draw.
   */
  @ComposeInternalsWorkaround
  fun drawNodes(node: LayoutInfo): List<DrawNode> = bridgeCall {
    val chain = (node as androidx.compose.ui.node.LayoutNode).nodes
    val result = ArrayList<DrawNode>()
    var current: Modifier.Node? = chain.head
    while (current != null && current !== chain.tail) {
      collectDrawNodes(current, outerMeasures = false, result)
      current = current.child
    }
    result
  }

  /**
   * Collects attached [DrawModifierNode]s from [node], recursively unwrapping [DelegatingNode]s
   * (such as `BorderModifierNode`) without double-emitting a [DelegatingNode] that itself
   * implements [DrawModifierNode].
   */
  private fun collectDrawNodes(
    node: Modifier.Node,
    outerMeasures: Boolean,
    out: MutableList<DrawNode>,
  ) {
    if (!node.isAttached) return
    if ((node.kindSet and Nodes.Draw.mask) == 0) return
    val coordinator = node.coordinator ?: return
    if (node is DrawModifierNode) {
      val measures = outerMeasures || (node.kindSet and Nodes.Layout.mask) != 0
      out += DrawNode(node, coordinator, measures)
    } else if (node is DelegatingNode) {
      val nextOuterMeasures = outerMeasures || node is androidx.compose.ui.node.LayoutModifierNode
      var delegate: Modifier.Node? = node.delegate
      while (delegate != null) {
        collectDrawNodes(delegate, nextOuterMeasures, out)
        delegate = delegate.child
      }
    }
  }

  /**
   * A clip that a node's own modifier chain sets outside one of its draw nodes.
   *
   * @property shape the shape of the clip.
   * @property coordinates the area the clip applies to: the shape's outline is built for its size,
   *   and its position gives where the outline lies relative to the draw node.
   */
  class OwnClip(val shape: Shape, val coordinates: LayoutCoordinates)

  /**
   * Returns the clips that the modifiers of [node] before [drawNode] set with
   * `Modifier.graphicsLayer(...)` (which `Modifier.clip` and `clipToBounds` are built on), from the
   * outermost inward. A clip after the draw node clips the node's content, not the draw node.
   *
   * **Why this is a workaround.** Which modifiers lie outside the draw node is read from the public
   * [LayoutInfo.getModifierInfo], whose entries are in chain order and name the coordinator each
   * modifier draws in: the draw node's own modifier is the last entry with the draw node's
   * coordinator, since the modifiers that are not layout modifiers share the coordinator of the
   * next layout modifier after them (see [ownerElement]). The clip and the shape are read from the
   * element's inspectable values, by type, as [elementDrawsOffscreen] reads the compositing values:
   * the only `Boolean` among them is `clip` and the only [Shape] is `shape`. An element with more
   * than one `Boolean` or more than one [Shape], which a later Compose could add, is not read
   * rather than read as the wrong value. A clip set with the block form `graphicsLayer { clip =
   * true }` is not read (docs/limitation.md).
   */
  @ComposeInternalsWorkaround
  fun ownClips(
    node: LayoutInfo,
    drawNode: DrawNode,
    recomputeBlocks: Boolean = false,
  ): List<OwnClip> = bridgeCall {
    val layoutNode = node as androidx.compose.ui.node.LayoutNode
    val infos = node.getModifierInfo()
    var last = -1
    for ((i, info) in infos.withIndex()) {
      if (info.coordinates === drawNode.coordinates) last = i
    }
    val clips = ArrayList<OwnClip>()
    for (i in 0 until last) {
      val element = infos[i].modifier
      if (element.javaClass === graphicsLayerElementType) {
        var clip: Boolean? = null
        var shape: Shape? = null
        var ambiguous = false
        for (value in inspectorProperties(element as ModifierNodeElement<*>)) {
          when (val v = value.value) {
            is Boolean -> {
              if (clip != null) ambiguous = true
              clip = v
            }
            is Shape -> {
              if (shape != null) ambiguous = true
              shape = v
            }
          }
        }
        if (!ambiguous && clip == true && shape != null) {
          clips += OwnClip(shape, infos[i].coordinates)
        }
      } else if (recomputeBlocks && element.javaClass === blockGraphicsLayerElementType) {
        val scope = recordBlockLayer(element, infos[i].coordinates.size, layoutNode.density)
        if (scope != null && scope.modelsEveryValue && scope.clip) {
          clips += OwnClip(scope.shape, infos[i].coordinates)
        }
      }
    }
    clips
  }

  private fun clampAlpha(alpha: Float): Float = if (alpha.isNaN()) 0f else alpha.coerceIn(0f, 1f)

  private fun recordBlockLayer(
    element: Modifier,
    size: androidx.compose.ui.unit.IntSize,
    density: Density,
  ): LayoutNodeBridgeCompat.RecordingScope? {
    var block: Function1<*, *>? = null
    for (property in inspectorProperties(element as ModifierNodeElement<*>)) {
      if (property.name == BLOCK) block = property.value as? Function1<*, *>
    }
    @Suppress("UNCHECKED_CAST") val run = block as? (GraphicsLayerScope) -> Unit ?: return null
    val scope =
      LayoutNodeBridgeCompat.RecordingScope(
        density.density,
        density.fontScale,
        Size(size.width.toFloat(), size.height.toFloat()),
      )
    return try {
      run(scope)
      scope
    } catch (e: RuntimeException) {
      null
    }
  }

  /**
   * Returns the [Painter] of the built-in paint modifier (`Image`, `Icon`, or `Modifier.paint`)
   * laid out in [coordinates] on [node], or `null` if the modifier is not Compose's paint element.
   *
   * Checking [painterElementType] before calling [inspectorProperties] ensures custom
   * `ModifierNodeElement` subclasses are never inspected and Compose's reflective
   * `tryPopulateReflectively` fallback never runs.
   */
  @ComposeInternalsWorkaround
  fun painter(node: LayoutInfo, coordinates: LayoutCoordinates): Painter? = bridgeCall {
    val element =
      node.getModifierInfo().lastOrNull { it.coordinates === coordinates }?.modifier
        ?: return@bridgeCall null
    if (element.javaClass !== painterElementType) return@bridgeCall null
    for (property in inspectorProperties(element as ModifierNodeElement<*>)) {
      val value = property.value
      if (value is Painter) return@bridgeCall value
    }
    null
  }

  /**
   * Returns the inspectable property values of the modifier element laid out in [coordinates] on
   * [node], for opt-in library adapters that declare [ComposeCaptureAdapter.readsModifierValues]
   * (such as Coil's `AsyncImage`, whose `ContentPainterElement` overrides `inspectableProperties`
   * explicitly).
   */
  @ComposeInternalsWorkaround
  fun modifierValues(node: LayoutInfo, coordinates: LayoutCoordinates): List<Any?> = bridgeCall {
    val element =
      node.getModifierInfo().lastOrNull { it.coordinates === coordinates }?.modifier
        ?: return@bridgeCall emptyList()
    when (element) {
      is ModifierNodeElement<*> -> inspectorProperties(element).map { it.value }.toList()
      is InspectableValue -> element.inspectableElements.map { it.value }.toList()
      else -> emptyList()
    }
  }

  /** Returns the Android View embedded at [node] (for example by `AndroidView`), if any. */
  @OptIn(InternalComposeUiApi::class)
  fun interopView(node: LayoutInfo): View? = bridgeCall {
    (node as? InteroperableComposeUiNode)?.getInteropView()
  }
}
