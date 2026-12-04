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

package com.google.uiverification.capture.view.material

import com.google.uiverification.capture.view.ViewCaptureAdapter

/**
 * The adapters for Material Components (text, image, and drawable candidates drawn on the canvas):
 * the default `adapters` of `TraceRunner.run` and `ActionExecutor.execute`, and what to pass to
 * `ScreenCapture.capture` and `ViewCapture.capture`, which use none by default.
 *
 * The Material inventory (`docs/limitation.md`, "Experiment: Material inventory") lists the public
 * entry points that draw on the canvas. Each has an adapter here once its formulas are measured;
 * the others are still a limitation (see `docs/TODO.md`).
 */
object MaterialAdapters {

  /** Every Material adapter. */
  val ALL: List<ViewCaptureAdapter> =
    listOf(TextInputLayoutLabelCapture, ChipIcons, SwitchDrawables)
}
