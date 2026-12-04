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

import android.content.res.Resources
import android.view.View
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsPropertiesAndroid
import androidx.compose.ui.semantics.getOrNull
import com.google.uiverification.aspect.SelectorEntry
import com.google.uiverification.capture.compose.ComposeNode
import com.google.uiverification.capture.compose.ComposeSemantics
import com.google.uiverification.capture.view.ViewNode

/**
 * Captures the test selector ([SelectorEntry]) of a View or Compose node when test selector
 * recording is enabled (`CaptureExtras.testSelectors`).
 */
object SelectorCapture {
  /**
   * Returns the resource entry name of [node]'s View id as a [SelectorEntry.Kind.VIEW_ID] entry, or
   * `null` when the View has no id, its id belongs to the `android` package, or its resource name
   * cannot be resolved.
   */
  fun ofView(node: ViewNode): SelectorEntry? {
    val id = node.view.id
    if (id == View.NO_ID) return null
    val resources = node.view.resources
    val (name, packageName) =
      try {
        resources.getResourceEntryName(id) to resources.getResourcePackageName(id)
      } catch (e: Resources.NotFoundException) {
        return null
      }
    if (packageName == "android") return null
    return SelectorEntry(node.id, name, SelectorEntry.Kind.VIEW_ID, asResourceId = true)
  }

  /**
   * Returns the `SemanticsProperties.TestTag` of [entry] on [node] as a
   * [SelectorEntry.Kind.TEST_TAG] entry, inheriting `asResourceId` from the nearest ancestor that
   * sets `testTagsAsResourceId`, or `null` when [entry] carries no test tag.
   */
  fun ofCompose(node: ComposeNode, entry: ComposeSemantics.Entry?): SelectorEntry? {
    val tag = entry?.node?.config?.getOrNull(SemanticsProperties.TestTag) ?: return null
    var asResourceId = false
    var semanticsNode: SemanticsNode? = entry.node
    while (semanticsNode != null) {
      val flag = semanticsNode.config.getOrNull(SemanticsPropertiesAndroid.TestTagsAsResourceId)
      if (flag != null) {
        asResourceId = flag
        break
      }
      semanticsNode = semanticsNode.parent
    }
    return SelectorEntry(node.id, tag, SelectorEntry.Kind.TEST_TAG, asResourceId)
  }
}
