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

package com.google.uiverification.testing

import com.google.uiverification.aspect.Argb

/**
 * How much a channel must exceed both others for a pixel to count as ink of that channel in the
 * tests, including anti-aliased glyph edges over a light background ([Argb.DEFAULT_INK_LEAD]).
 */
const val DEFAULT_INK_LEAD = Argb.DEFAULT_INK_LEAD
