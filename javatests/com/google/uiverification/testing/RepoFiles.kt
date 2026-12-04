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

import java.io.File

/**
 * The checked-in files of this repository that a test reads, such as captures and the example
 * configuration file.
 *
 * The Gradle build passes the root of the repository in the [ROOT_PROPERTY] system property. Bazel
 * puts the files that a test declares as data in its runfiles, under the directory of this
 * repository inside the workspace directory; [file] finds that directory by the file it looks for.
 */
object RepoFiles {
  /** The system property that names the root of the repository. */
  const val ROOT_PROPERTY = "uiverifier.repo_root"

  /** How deep below the workspace directory of the runfiles the repository may be. */
  private const val MAX_DEPTH = 4

  /** The file or directory at [path], relative to the root of the repository. */
  fun file(path: String): File {
    val root = System.getProperty(ROOT_PROPERTY)?.takeIf { it.isNotEmpty() }
    if (root != null) return File(root, path)
    val srcDir =
      checkNotNull(System.getenv("TEST_SRCDIR")) { "neither $ROOT_PROPERTY nor TEST_SRCDIR is set" }
    val workspace = File(srcDir, System.getenv("TEST_WORKSPACE").orEmpty())
    val dir =
      workspace.walkTopDown().maxDepth(MAX_DEPTH).firstOrNull {
        it.isDirectory && File(it, path).exists()
      }
    return File(checkNotNull(dir) { "no $path in the runfiles under $workspace" }, path)
  }
}
