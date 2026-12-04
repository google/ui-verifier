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

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.uiverification.diff.VerifierConfigFile.RunKey
import com.google.uiverification.testing.RepoFiles
import java.io.File
import java.util.Properties
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class VerifierConfigFileTest {

  @get:Rule val folder = TemporaryFolder()

  private fun file(text: String, name: String = "verifier.config"): File =
    folder.newFile(name).apply { writeText(text.trimIndent()) }

  private fun properties(file: File, vararg pairs: Pair<String, String>): Properties {
    val properties = Properties()
    properties.setProperty(DiffConfig.CONFIG_FILE_PROPERTY, file.path)
    for ((k, v) in pairs) properties.setProperty(k, v)
    return properties
  }

  @Test
  fun install_setsTheRunOptionsOfTheFile() {
    val config =
      file(
        """
        # capture of the original app
        ui_verification.autotraces = explore   # explore once
        ui_verification.screenshots = true
        ui_verification.profiles = phone_compact , tablet
        position_tolerance = 3px
        """
      )
    val properties = properties(config)

    val set = VerifierConfigFile.install(properties, log = null)

    assertThat(set)
      .containsExactly(
        "ui_verification.autotraces",
        "explore",
        "ui_verification.screenshots",
        "true",
        "ui_verification.profiles",
        "phone_compact,tablet",
      )
      .inOrder()
    assertThat(properties.getProperty("ui_verification.autotraces")).isEqualTo("explore")
    // Diff keys are left to DiffConfig.load, which reads the same file.
    assertThat(properties.getProperty("position_tolerance")).isNull()
    assertThat(DiffConfig.load(properties).positionTolerance).isEqualTo(Tolerance(px = 3f))
  }

  @Test
  fun install_doesNotOverrideACommandLineProperty() {
    val config = file("ui_verification.autotraces = explore")
    val properties = properties(config, "ui_verification.autotraces" to "replay")

    val set = VerifierConfigFile.install(properties, log = null)

    assertThat(set).isEmpty()
    assertThat(properties.getProperty("ui_verification.autotraces")).isEqualTo("replay")
  }

  @Test
  fun install_isIdempotentAndDoesNothingWithoutAFile() {
    val config = file("ui_verification.strict = true")
    val properties = properties(config)

    assertThat(VerifierConfigFile.install(properties, log = null)).hasSize(1)
    assertThat(VerifierConfigFile.install(properties, log = null)).isEmpty()
    assertThat(VerifierConfigFile.install(Properties(), log = null)).isEmpty()
  }

  @Test
  fun install_ofAnotherFileReplacesWhatTheEarlierFileSet() {
    val first = file("ui_verification.autotraces = explore\nui_verification.strict = true")
    val second = file("ui_verification.autotraces = replay", name = "second.config")
    val properties = properties(first)
    val unused = VerifierConfigFile.install(properties, log = null)
    properties.setProperty("ui_verification.screenshots", "true") // As a -D would.

    properties.setProperty(DiffConfig.CONFIG_FILE_PROPERTY, second.path)
    val set = VerifierConfigFile.install(properties, log = null)

    assertThat(set).containsExactly("ui_verification.autotraces", "replay")
    assertThat(properties.getProperty("ui_verification.autotraces")).isEqualTo("replay")
    // What only the first file set is gone; what was set by hand stays.
    assertThat(properties.getProperty("ui_verification.strict")).isNull()
    assertThat(properties.getProperty("ui_verification.screenshots")).isEqualTo("true")
  }

  @Test
  fun install_resolvesRelativePathsAgainstTheDirectoryOfTheFile() {
    val config =
      file("ui_verification.output_dir = captures/legacy\nui_verification.report_file = /tmp/r.txt")
    val properties = properties(config)

    val unused = VerifierConfigFile.install(properties, log = null)

    assertThat(properties.getProperty("ui_verification.output_dir"))
      .isEqualTo(File(folder.root, "captures/legacy").path)
    assertThat(properties.getProperty("ui_verification.report_file")).isEqualTo("/tmp/r.txt")
  }

  @Test
  fun install_treatsAnEmptyValueAsNotSet() {
    val config = file("ui_verification.baseline_dir =\nui_verification.max_traces =")
    val properties = properties(config)

    assertThat(VerifierConfigFile.install(properties, log = null)).isEmpty()
    assertThat(properties.getProperty("ui_verification.baseline_dir")).isNull()
  }

  @Test
  fun install_rejectsAnUnknownRunOption() {
    val config = file("ui_verification.screenshot = true")

    val e =
      assertThrows(IllegalArgumentException::class.java) {
        VerifierConfigFile.install(properties(config), log = null)
      }

    assertThat(e).hasMessageThat().contains("Unknown key 'ui_verification.screenshot' in file")
    assertThat(e).hasMessageThat().contains("line 1")
  }

  @Test
  fun install_rejectsAnUnknownDiffKeyBeforeTheDiff() {
    val config = file("position_tolerance_px = 3")

    val e =
      assertThrows(IllegalArgumentException::class.java) {
        VerifierConfigFile.install(properties(config), log = null)
      }

    assertThat(e).hasMessageThat().contains("Unknown key 'position_tolerance_px'")
  }

  @Test
  fun install_rejectsBadValues() {
    for ((line, expected) in
      listOf(
        "ui_verification.screenshots = yes" to "expected true or false",
        "ui_verification.explore_max_probes = 0" to "expected a positive integer",
        "ui_verification.autotraces = explored" to "expected explore or replay",
        "ui_verification.synthesis = bfs" to "expected depth or edges or paths",
        "ui_verification.profiles = phone_compact,,tablet" to "expected comma-separated names",
      )) {
      val config = folder.newFile().apply { writeText(line) }
      val e =
        assertThrows(IllegalArgumentException::class.java) {
          VerifierConfigFile.install(properties(config), log = null)
        }
      assertThat(e).hasMessageThat().contains(expected)
    }
  }

  @Test
  fun install_acceptsAnEdgeTopUpOfZero() {
    val config = file("ui_verification.edge_top_up = 0")
    val properties = properties(config)

    val set = VerifierConfigFile.install(properties, log = null)

    assertThat(set).containsExactly("ui_verification.edge_top_up", "0")
    assertThat(properties.getProperty("ui_verification.edge_top_up")).isEqualTo("0")
  }

  @Test
  fun install_setsNothingWhenAValueIsBad() {
    val config = file("ui_verification.screenshots = true\nui_verification.explore_max_probes = 0")
    val properties = properties(config)

    assertThrows(IllegalArgumentException::class.java) {
      VerifierConfigFile.install(properties, log = null)
    }

    assertThat(properties.getProperty("ui_verification.screenshots")).isNull()
  }

  @Test
  fun install_rejectsCommandLineOnlyOptions() {
    for (name in VerifierConfigFile.COMMAND_LINE_ONLY) {
      val config = folder.newFile().apply { writeText("$name = 1") }
      val e =
        assertThrows(IllegalArgumentException::class.java) {
          VerifierConfigFile.install(properties(config), log = null)
        }
      assertThat(e).hasMessageThat().contains("can only be set on the command line")
    }
  }

  @Test
  fun install_rejectsAFileThatCannotBeRead() {
    val properties = Properties()
    properties.setProperty(DiffConfig.CONFIG_FILE_PROPERTY, File(folder.root, "none").path)

    val e =
      assertThrows(IllegalArgumentException::class.java) {
        VerifierConfigFile.install(properties, log = null)
      }

    assertThat(e).hasMessageThat().contains("Cannot read the configuration file")
  }

  @Test
  fun load_skipsTheRunOptionsOfTheFile() {
    val config = file("ui_verification.hide_ungraded = true\nfont_size_tolerance = 4px")

    val loaded = DiffConfig.load(properties(config))

    assertThat(loaded.fontSizeTolerance).isEqualTo(Tolerance(px = 4f))
  }

  @Test
  fun load_resolvesTestSelectorIdsAgainstTheDirectoryOfTheFile() {
    folder.newFile("ids.txt").writeText("login_button\n")
    val config = file("test_selector_ids = ids.txt")

    val loaded = DiffConfig.load(properties(config))

    assertThat(loaded.testSelectorIds).containsExactly("login_button")
    assertThat(loaded.testSelectorIdsPath).isEqualTo(File(folder.root, "ids.txt").path)
  }

  /**
   * The example file lists every run option and every diff key with its default, so that it is a
   * complete and correct reference: installed, it sets exactly the defaults it writes, and the diff
   * it loads is the default configuration.
   */
  @Test
  fun exampleFile_listsEveryOptionWithItsDefault() {
    val example = RepoFiles.file("config/example.config")
    assertThat(example.isFile).isTrue()
    val values = DiffConfig.parse(example.readText(), "example")

    val runKeys = values.keys.filter { VerifierConfigFile.isRunKey(it) }
    assertThat(runKeys).containsExactlyElementsIn(RunKey.entries.map { it.property })
    for (key in RunKey.entries) {
      assertWithKey(key.property, values.getValue(key.property).text, key.default)
    }
    val diffKeys = DiffConfig().entries().map { it.key }
    for (key in diffKeys) {
      // test_selector_ids has no default value, so the example only shows it in a comment.
      if (key == VerifierConfigFile.TEST_SELECTOR_IDS) {
        assertThat(example.readText()).contains("# $key = ")
      } else {
        assertThat(values.keys).contains(key)
      }
    }

    val properties = properties(example)
    val unused = VerifierConfigFile.install(properties, log = null)
    val loaded = DiffConfig.load(properties)
    for (entry in loaded.entries()) {
      assertWithKey(entry.key, entry.value, entry.default)
    }
  }

  private fun assertWithKey(key: String, actual: String, expected: String) {
    assertWithMessage(key).that(actual).isEqualTo(expected)
  }
}
