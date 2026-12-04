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

package com.google.uiverification.endtoend

import org.robolectric.annotation.Config

/**
 * [WindowEndToEndTest] at mdpi. Window positions are screen pixels, so every case must also hold
 * where a pixel is a larger part of a dp.
 */
@Config(qualifiers = "w400dp-h800dp-mdpi") class WindowEndToEndMdpiTest : WindowEndToEndTest()

/**
 * [WindowEndToEndTest] on a tablet profile, where a sheet is narrower than the screen (640 dp at
 * most on both toolkits) and a dialog is centered in a wider window.
 */
@Config(qualifiers = "w800dp-h1280dp-mdpi") class WindowEndToEndTabletTest : WindowEndToEndTest()
