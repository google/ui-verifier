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

package com.google.uiverification.capture.compose

import org.robolectric.annotation.Config

// [ViewComposeTextFieldEquivalenceTest] at mdpi and xxhdpi. Positions are captured in pixels, and
// the captures must follow the ink within one pixel at every density, where a pixel is a larger
// (mdpi) or a smaller (xxhdpi) part of a dp.

@Config(qualifiers = "w400dp-h800dp-mdpi")
class ViewComposeTextFieldEquivalenceMdpiTest : ViewComposeTextFieldEquivalenceTest()

@Config(qualifiers = "w400dp-h800dp-xxhdpi")
class ViewComposeTextFieldEquivalenceXxhdpiTest : ViewComposeTextFieldEquivalenceTest()
