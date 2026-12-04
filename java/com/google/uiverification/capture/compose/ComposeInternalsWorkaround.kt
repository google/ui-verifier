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

/**
 * Marks code that works around a missing Compose API by depending on how Compose works inside.
 *
 * Such code is correct for the Compose version it was written and tested against, but nothing in
 * Compose promises that it stays correct. A Compose update can change the behavior it depends on
 * without breaking the build, so the code needs to be checked again, with its tests, whenever
 * Compose is updated.
 *
 * Every use must say in its KDoc, or link to a KDoc that says, which API is missing, what the code
 * depends on instead, and why there is no better way, so that the limitation is read next to the
 * annotation. Callers must opt in with `@OptIn(ComposeInternalsWorkaround::class)`, so that every
 * place that relies on a workaround is visible in the code.
 *
 * See "Why layer detection is a workaround" in docs/visibility_capture.md.
 */
@RequiresOptIn(
  message = "Depends on how Compose works inside, not on a public contract. See its documentation.",
  level = RequiresOptIn.Level.ERROR,
)
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY)
@MustBeDocumented
annotation class ComposeInternalsWorkaround
