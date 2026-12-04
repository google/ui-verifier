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

package com.google.uiverification.diff

import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.testing.RepoFiles
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/**
 * Checks that only the files allowed to read report-only values opt in to them.
 *
 * `@ReportOnly` makes reading a value such as `Aspect.provenance` a compile error without an
 * opt-in, but an opt-in can be added anywhere. This test fails if one appears outside the files
 * that write captures or reports, for example in code that decides verdicts, or on an aspect
 * property that overrides `provenance` (which would make the value readable without an opt-in
 * wherever that aspect class is used).
 */
@RunWith(JUnit4::class)
class ReportOnlyAllowlistTest {

  @Test
  fun onlyAllowedFilesOptInToReportOnlyValues() {
    var scanned = 0
    for (pkg in PACKAGES) {
      val dir = RepoFiles.file("$ROOT/$pkg")
      val files = dir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
      assertWithMessage("sources of $pkg in $dir").that(files).isNotEmpty()
      for (file in files) {
        scanned++
        val path = "$pkg/${file.relativeTo(dir).invariantSeparatorsPath}"
        if (path in ALLOWED) continue
        val content = file.readText()
        assertWithMessage("$path aliases ReportOnly; use ReportOnly directly")
          .that(ALIAS.containsMatchIn(content))
          .isFalse()
        assertWithMessage("$path opts in to report-only values; only $ALLOWED may")
          .that(OPT_IN.containsMatchIn(content))
          .isFalse()
      }
    }
    assertWithMessage("scanned files").that(scanned).isAtLeast(PACKAGES.size)
  }

  private companion object {
    const val ROOT = "java/com/google/uiverification"

    /** The packages that define aspects (and read/write their JSON) or compare them. */
    val PACKAGES = listOf("aspect", "diff")

    val ALLOWED =
      setOf(
        // Defines the marker; its documentation shows the opt-in.
        "aspect/ReportOnly.kt",
        // Writes captures.
        "aspect/CaptureJson.kt",
        // Writes reports.
        "diff/ReportText.kt",
      )

    /**
     * An opt-in to `ReportOnly`, also as `@file:OptIn(...)` or with its arguments across lines: the
     * match stays inside the parentheses of one `OptIn(...)`.
     */
    val OPT_IN = Regex("""OptIn\([^)]*\bReportOnly\b""")

    /** An import or type alias of `ReportOnly`, which would hide an `@OptIn(...)` from [OPT_IN]. */
    val ALIAS = Regex("""(?:import\s+[^\n]*\bReportOnly\s+as\b|typealias\s+[^\n]*\bReportOnly\b)""")
  }
}
