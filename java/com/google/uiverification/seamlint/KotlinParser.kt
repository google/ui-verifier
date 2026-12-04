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

package com.google.uiverification.seamlint

import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import org.jetbrains.kotlin.CoreEnvironmentDeprecation
import org.jetbrains.kotlin.cli.create
import org.jetbrains.kotlin.cli.jvm.compiler.EnvironmentConfigFiles
import org.jetbrains.kotlin.cli.jvm.compiler.KotlinCoreEnvironment
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtPsiFactory

/**
 * Parses Kotlin source files into the Kotlin compiler's syntax tree (PSI), as ktfmt does: no
 * analysis, no class path, no code generation, only the parser.
 *
 * The parser recovers from syntax errors: a file that does not parse still gives a tree, in which
 * each error is a `PsiErrorElement` ([SeamSource.syntaxErrors]).
 */
internal object KotlinParser {

  /**
   * The project that the files are parsed in. It is made once and never disposed: an environment
   * registers application-wide services, and making and disposing one per file leaks more than
   * keeping one (see ktfmt's `Parser`).
   */
  private val project: Project by lazy {
    // Do not let the IntelliJ platform probe native file system helpers on Windows.
    System.setProperty("idea.use.native.fs.for.win", "false")
    // The environment API is to be reworked; parsing is the stable part ktfmt also relies on.
    @OptIn(CoreEnvironmentDeprecation::class)
    val environment =
      KotlinCoreEnvironment.createForProduction(
        Disposer.newDisposable("SeamLint"),
        CompilerConfiguration.create(),
        EnvironmentConfigFiles.JVM_CONFIG_FILES,
      )
    environment.project
  }

  /**
   * Parses [text] as the Kotlin file [name]. Line breaks must be `\n`; [SeamSource] converts the
   * others first.
   */
  @Synchronized
  fun parse(name: String, text: String): KtFile =
    KtPsiFactory(project, markGenerated = false).createFile(name, text)
}
