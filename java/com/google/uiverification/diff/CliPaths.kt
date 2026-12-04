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

import java.io.File

/** How the command line tools of the verifier read the paths given to them. */
object CliPaths {
  /** The environment variable in which `bazel run` names the directory it was called from. */
  const val BUILD_WORKING_DIRECTORY = "BUILD_WORKING_DIRECTORY"

  /**
   * Returns [path] as the caller meant it: an absolute path as it is, and a relative one against
   * [workingDirectory] when that is set. `bazel run` starts a tool in its runfiles tree and names
   * the directory it was called from in [BUILD_WORKING_DIRECTORY], so without this a relative path
   * would name a file of the runfiles tree.
   */
  fun resolve(
    path: String,
    workingDirectory: String? = System.getenv(BUILD_WORKING_DIRECTORY),
  ): String {
    if (workingDirectory.isNullOrEmpty() || File(path).isAbsolute) return path
    return File(workingDirectory, path).path
  }
}
