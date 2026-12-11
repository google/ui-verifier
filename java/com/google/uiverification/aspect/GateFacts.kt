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

import com.google.uiverification.marker.Skip

/**
 * What the migration gate needs from one state of the migrated screen, recorded by the capture from
 * a walk of the whole subtree of each migrated root that the caller gave (docs/diff.md, "Migration
 * gate"). The diff never reads it; the gate judges it.
 *
 * @property roots one entry per migrated root, in the caller's order.
 * @property windows one entry per other window of the screen, those that no migrated root is in
 *   (dialogs, popups, menus that code opens), walked the same way from the window's
 *   `android.R.id.content` View, or from its root View when it has none, in z-order. The gate lists
 *   them without deciding, unless the caller asks it to gate them.
 */
data class GateFacts(val roots: List<GateRoot>, val windows: List<GateRoot> = emptyList())

/**
 * The walk of one root: every View under it that is not Compose.
 *
 * The root itself is the container that the migration fills, which exists on both screens (a
 * fragment container, `android.R.id.content`), so it is not judged; everything under it is. Under
 * the root, a View is Compose when it hosts a Compose tree (it holds a root layout node) or when
 * all its children do (the `ComposeView` around a host, a popup's root); the walk enters every
 * host's layout nodes, all of them and not only the visible ones, and every View that a layout node
 * embeds (`LayoutNodeBridge.interopView`) is not Compose. Any other View is not Compose, whether it
 * is visible or not, and the walk does not enter it.
 *
 * @property bounds the root's bounds in screen pixels, or `null` when the root is not attached to a
 *   window, so that nothing was walked.
 * @property idName the resource entry name of the root's id, for reports only, or `null`.
 * @property hosts the number of Compose hosts under the root, the root included.
 * @property views every View under the root that is not Compose, in walk order: those declared
 *   excluded ([GateView.allowed]) and the others.
 * @property window the z-order index of the window, for an entry of [GateFacts.windows], or `null`
 *   for a migrated root.
 * @property nodeId the [CaptureNode.id] of this root in the capture's node tree, or `null` when not
 *   recorded or not visible.
 */
data class GateRoot(
  val bounds: PxRect?,
  @ReportOnly val idName: String?,
  val hosts: Int,
  val views: List<GateView>,
  val window: Int? = null,
  val nodeId: NodeId? = null,
)

/**
 * A View under a migrated root that is not Compose (see [GateRoot]).
 *
 * @property bounds its bounds in screen pixels.
 * @property origin [NodeOrigin.EMBEDDED_VIEW] when a layout node embeds it, otherwise
 *   [NodeOrigin.VIEW].
 * @property visible whether it is shown and has a visible part; for reports only, since a View that
 *   draws nothing is not Compose either.
 * @property allowed whether it is declared excluded with [Skip.ALL] ([declaredBy]): its class or a
 *   superclass is in the capture's class list (`ExcludedClass`), or it (or the layout node that
 *   embeds it, or an ancestor of that node) is marked with `verifierSkip(Skip.ALL)`. Partial
 *   markers (for example `Skip.STYLE`) do not exclude a non-Compose View from the migration gate.
 * @property idName the resource entry name of its id, for reports only, or `null`.
 * @property className the listed name it matched, for [ExcludedRegionAspect.DeclaredBy.CLASS], for
 *   reports only, or `null`.
 * @property declaredBy what declared it excluded, or `null` when nothing did.
 * @property declaredSkip the [Skip] categories declared on it (`Skip.ALL` for a listed class, or
 *   the categories of its marker), or `null` when nothing declared it.
 */
data class GateView(
  val bounds: PxRect,
  val origin: NodeOrigin,
  val visible: Boolean,
  val allowed: Boolean,
  @ReportOnly val idName: String?,
  @ReportOnly val className: String?,
  val declaredBy: ExcludedRegionAspect.DeclaredBy? = null,
  val declaredSkip: Skip? = if (declaredBy != null && allowed) Skip.ALL else null,
)
