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

/**
 * Marks a value that only reports may read, such as [Aspect.provenance].
 *
 * The diff must never read such a value to make a decision. The compiler enforces this: reading a
 * marked property is a compile error unless the reading code opts in with
 * `@OptIn(ReportOnly::class)`. Creating an aspect with such a value needs no opt-in, so capture can
 * fill it in, and code that writes captures or reports (for example a JSON dump) opts in to read
 * it. The diff never opts in.
 *
 * An override of a marked property must carry the marker again (`@ReportOnly override val ...`).
 * Opting in on the override instead would remove the marker from the overriding class, and its
 * value could then be read anywhere without opting in.
 */
@RequiresOptIn(
  message = "This value is for reports only. The diff must not read it.",
  level = RequiresOptIn.Level.ERROR,
)
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.PROPERTY)
annotation class ReportOnly
