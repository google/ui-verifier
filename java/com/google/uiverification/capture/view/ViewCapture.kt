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

package com.google.uiverification.capture.view

import android.content.res.Configuration
import android.icu.util.TimeZone as IcuTimeZone
import android.view.View
import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.CaptureConditions
import com.google.uiverification.aspect.CaptureNode
import com.google.uiverification.aspect.CaptureResult
import com.google.uiverification.capture.ImageCandidates
import java.util.Locale
import java.util.TimeZone

/**
 * Captures a legacy View screen.
 *
 * A screen that may contain Compose is captured with `capture.ScreenCapture` instead, which uses
 * [aspects] for its Views.
 */
object ViewCapture {

  /**
   * Captures every aspect drawn under [root], which must be attached and laid out.
   *
   * @param adapters capture what libraries draw on the canvas (see [ViewCaptureAdapter]). Pass the
   *   adapters of every supported library the screen uses, for example
   *   `capture.view.material.MaterialAdapters.ALL`; without them, that content is not captured, and
   *   a hint that a library draws itself is reported as the field's own (see
   *   [ViewCaptureAdapter.ownsHint]).
   */
  fun capture(root: View, adapters: List<ViewCaptureAdapter> = emptyList()): CaptureResult {
    val captured = mutableListOf<Aspect>()
    val nodes = ViewTraversal.visibleNodes(root)
    for (node in nodes) {
      captured.addAll(aspects(node, adapters))
    }
    return CaptureResult(
      density = root.resources.displayMetrics.density,
      conditions = conditions(root.resources.configuration),
      aspects = captured,
      nodes = nodes.map { CaptureNode(it.id, it.parentId, it.bounds) },
    )
  }

  /**
   * Reads the conditions of a capture from [configuration]: the values of the configuration that
   * change what the same code draws (see [CaptureConditions]).
   */
  fun conditions(configuration: Configuration): CaptureConditions =
    CaptureConditions(
      screenWidthDp = configuration.screenWidthDp,
      screenHeightDp = configuration.screenHeightDp,
      fontScale = configuration.fontScale,
      layoutDirection =
        if (configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL) {
          CaptureConditions.LayoutDirection.RTL
        } else {
          CaptureConditions.LayoutDirection.LTR
        },
      night =
        configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
          Configuration.UI_MODE_NIGHT_YES,
      windowsAtRequestedSize = windowsAtRequestedSize(),
      timeZone = timeZone(),
      locales = locales(configuration),
    )

  /**
   * The default time zone, followed by the default zone of Android's ICU classes when it is another
   * one ([CaptureConditions.timeZone]). ICU reads the default zone once and keeps it, and no public
   * API sets it again, so a zone set with `TimeZone.setDefault` after that does not reach it.
   */
  fun timeZone(): String {
    val zone = TimeZone.getDefault().id
    val icuZone = IcuTimeZone.getDefault().id
    return if (icuZone == zone) zone else "$zone, ICU $icuZone"
  }

  /**
   * The locales of [configuration], followed by the default locale when it is not the first of them
   * ([CaptureConditions.locales]).
   */
  fun locales(configuration: Configuration): String {
    val tags = configuration.locales.toLanguageTags()
    val default = Locale.getDefault()
    return if (!configuration.locales.isEmpty && configuration.locales[0] == default) tags
    else "$tags, default ${default.toLanguageTag()}"
  }

  /**
   * The system property that makes Robolectric give a window its measured size and apply its
   * gravity, as a device does; without it, a floating window is placed at its `x` and `y` and a
   * centered dialog is drawn at the top left (docs/touch_dispatch.md, "Window placement").
   */
  const val REQUESTED_WINDOW_SIZE_PROPERTY = "robolectric.windowManager.useRequestedSize"

  /** Whether [REQUESTED_WINDOW_SIZE_PROPERTY] is set to `true`. */
  fun windowsAtRequestedSize(): Boolean =
    System.getProperty(REQUESTED_WINDOW_SIZE_PROPERTY)?.toBoolean() == true

  /**
   * Returns the aspects that the View of [node] draws, with [adapters] as in [capture], naming
   * images that no adapter names by [candidates] if given ([ViewImageCapture.capture]).
   */
  fun aspects(
    node: ViewNode,
    adapters: List<ViewCaptureAdapter>,
    candidates: ImageCandidates? = null,
    composeToCompose: Boolean = false,
  ): List<Aspect> {
    val aspects = mutableListOf<Aspect>()
    val text = ViewTextCapture.capture(node)
    if (text != null) aspects.add(text)
    if (adapters.none { it.ownsHint(node) }) {
      val hint = ViewHintCapture.capture(node)
      if (hint != null) aspects.add(hint)
    }
    for (adapter in adapters) {
      aspects.addAll(adapter.capture(node))
    }
    aspects.addAll(ViewImageCapture.capture(node, adapters, candidates, composeToCompose))
    return aspects
  }
}
