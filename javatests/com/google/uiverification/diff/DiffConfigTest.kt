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
import com.google.uiverification.diff.DiffConfig.Value
import java.io.File
import java.io.IOException
import java.util.Properties
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class DiffConfigTest {

  @get:Rule val folder = TemporaryFolder()

  @Test
  fun defaults_areTheMeasuredValues() {
    val config = DiffConfig()

    assertThat(config.positionTolerance).isEqualTo(Tolerance(px = 2f, dp = 1f))
    assertThat(config.fontSizeTolerance).isEqualTo(Tolerance(px = 3f, percent = 8f))
    assertThat(config.entries())
      .containsExactly(
        DiffConfig.Entry("position_tolerance", "2px or 1dp", "2px or 1dp", DiffConfig.DEFAULT),
        DiffConfig.Entry("font_size_tolerance", "3px or 8%", "3px or 8%", DiffConfig.DEFAULT),
        DiffConfig.Entry("accessibility", "off", "off", DiffConfig.DEFAULT),
        DiffConfig.Entry("test_selectors", "off", "off", DiffConfig.DEFAULT),
        DiffConfig.Entry("test_selectors_uiautomator", "false", "false", DiffConfig.DEFAULT),
        DiffConfig.Entry("test_selector_ids", "", "", DiffConfig.DEFAULT),
        DiffConfig.Entry("held", "report", "report", DiffConfig.DEFAULT),
        DiffConfig.Entry("frames", "report", "report", DiffConfig.DEFAULT),
      )
      .inOrder()
  }

  @Test
  fun parse_skipsCommentsAndBlankLinesAndTrimsWhitespace() {
    val text =
      """
      # Tolerances of the grader.

        position_tolerance   =  3.5px or 1dp   # indented on purpose, to test the trimming
      font_size_tolerance=4px
      """
        .trimIndent()

    assertThat(DiffConfig.parse(text, "file a.conf"))
      .containsExactly(
        "position_tolerance",
        Value("3.5px or 1dp", "file a.conf, line 3"),
        "font_size_tolerance",
        Value("4px", "file a.conf, line 4"),
      )
      .inOrder()
  }

  @Test
  fun parse_rejectsALineWithoutAKeyAndValue() {
    val e =
      assertThrows(IllegalArgumentException::class.java) {
        DiffConfig.parse("\nposition_tolerance 3", "file a.conf")
      }

    assertThat(e).hasMessageThat().contains("file a.conf, line 2")
  }

  @Test
  fun parse_rejectsAnEmptyKey() {
    val e =
      assertThrows(IllegalArgumentException::class.java) { DiffConfig.parse(" = 3", "file a.conf") }

    assertThat(e).hasMessageThat().contains("Empty key in file a.conf, line 1")
  }

  @Test
  fun parse_rejectsAKeyGivenTwice() {
    val text =
      """
      position_tolerance = 3
      position_tolerance = 4
      """
        .trimIndent()
    val e =
      assertThrows(IllegalArgumentException::class.java) { DiffConfig.parse(text, "file a.conf") }

    assertThat(e).hasMessageThat().contains("'position_tolerance' given twice in file a.conf")
  }

  @Test
  fun load_withoutProperties_isTheDefault() {
    assertThat(DiffConfig.load(Properties())).isEqualTo(DiffConfig())
  }

  @Test
  fun load_ignoresPropertiesWithOtherPrefixes() {
    val properties = properties("java.version" to "21", "ui.verifierx" to "1")

    assertThat(DiffConfig.load(properties)).isEqualTo(DiffConfig())
  }

  @Test
  fun load_propertyOverFileOverDefault() {
    val file =
      file(
        """
        position_tolerance = 3
        font_size_tolerance = 0.5px or 5%
        """
          .trimIndent()
      )
    val properties =
      properties("ui.verifier.config" to file.path, "ui.verifier.position_tolerance" to "4 or 2dp")

    val config = DiffConfig.load(properties)

    assertThat(config.positionTolerance).isEqualTo(Tolerance(px = 4f, dp = 2f))
    assertThat(config.fontSizeTolerance).isEqualTo(Tolerance(px = 0.5f, percent = 5f))
    assertThat(config.entries())
      .containsExactly(
        DiffConfig.Entry(
          "position_tolerance",
          "4px or 2dp",
          "2px or 1dp",
          "property ui.verifier.position_tolerance",
        ),
        DiffConfig.Entry(
          "font_size_tolerance",
          "0.5px or 5%",
          "3px or 8%",
          "file ${file.path}, line 2",
        ),
        DiffConfig.Entry("accessibility", "off", "off", DiffConfig.DEFAULT),
        DiffConfig.Entry("test_selectors", "off", "off", DiffConfig.DEFAULT),
        DiffConfig.Entry("test_selectors_uiautomator", "false", "false", DiffConfig.DEFAULT),
        DiffConfig.Entry("test_selector_ids", "", "", DiffConfig.DEFAULT),
        DiffConfig.Entry("held", "report", "report", DiffConfig.DEFAULT),
        DiffConfig.Entry("frames", "report", "report", DiffConfig.DEFAULT),
      )
      .inOrder()
  }

  @Test
  fun load_aValueEqualToTheDefault_keepsItsSource() {
    val properties = properties("ui.verifier.position_tolerance" to "1dp or 2px")

    val entry = DiffConfig.load(properties).entries()[0]

    assertThat(entry.isDefault).isTrue()
    assertThat(entry.source).isEqualTo("property ui.verifier.position_tolerance")
  }

  @Test
  fun load_rejectsAnUnknownKeyInAProperty() {
    val properties = properties("ui.verifier.position_tolerance_px" to "3")

    val e = assertThrows(IllegalArgumentException::class.java) { DiffConfig.load(properties) }

    assertThat(e)
      .hasMessageThat()
      .isEqualTo(
        "Unknown key 'position_tolerance_px' in property ui.verifier.position_tolerance_px; " +
          "did you mean 'position_tolerance'?"
      )
  }

  @Test
  fun load_rejectsAnUnknownKeyInAFile() {
    val file = file("\nposition_tolerance_dp = 1\n")

    val e =
      assertThrows(IllegalArgumentException::class.java) {
        DiffConfig.load(properties("ui.verifier.config" to file.path))
      }

    assertThat(e)
      .hasMessageThat()
      .isEqualTo(
        "Unknown key 'position_tolerance_dp' in file ${file.path}, line 2; " +
          "did you mean 'position_tolerance'?"
      )
  }

  @Test
  fun load_rejectsAnUnknownKeyFarFromEveryKey_withoutASuggestion() {
    val properties = properties("ui.verifier.speed" to "3")

    val e = assertThrows(IllegalArgumentException::class.java) { DiffConfig.load(properties) }

    assertThat(e).hasMessageThat().isEqualTo("Unknown key 'speed' in property ui.verifier.speed")
  }

  @Test
  fun load_rejectsAValueThatIsNotATolerance() {
    for (value in listOf("", "two", "2 px px", "2px or 3px", "NaN", "Infinity", "2em", "-1")) {
      val properties = properties("ui.verifier.font_size_tolerance" to value)

      val e = assertThrows(IllegalArgumentException::class.java) { DiffConfig.load(properties) }

      assertThat(e)
        .hasMessageThat()
        .startsWith(
          "Invalid value '$value' for 'font_size_tolerance' in property " +
            "ui.verifier.font_size_tolerance"
        )
    }
  }

  @Test
  fun load_rejectsANegativeValueInAFile() {
    val file = file("font_size_tolerance = -1\n")

    val e =
      assertThrows(IllegalArgumentException::class.java) {
        DiffConfig.load(properties("ui.verifier.config" to file.path))
      }

    assertThat(e)
      .hasMessageThat()
      .startsWith("Invalid value '-1' for 'font_size_tolerance' in file ${file.path}, line 1")
  }

  @Test
  fun load_rejectsAFileThatCannotBeRead() {
    val missing = File(folder.root, "missing.conf").path

    assertThrows(IOException::class.java) {
      DiffConfig.load(properties("ui.verifier.config" to missing))
    }
  }

  @Test
  fun constructor_rejectsANegativeTolerance() {
    assertThrows(IllegalArgumentException::class.java) { Tolerance(px = -1f) }
    assertThrows(IllegalArgumentException::class.java) { Tolerance(dp = Float.NaN) }
    assertThrows(IllegalArgumentException::class.java) { Tolerance(percent = -0.1f) }
  }

  @Test
  fun aValueSetInCode_isMarkedAsSo() {
    val entry = DiffConfig(positionTolerance = Tolerance(px = 3f)).entries()[0]

    assertThat(entry.isDefault).isFalse()
    assertThat(entry.source).isEqualTo("code")
  }

  @Test
  fun selectorIdsSetInCodeWithoutAFile_areMarkedAsSo() {
    val config = DiffConfig(testSelectorIds = setOf("login_button", "password_field"))
    val entry = config.entries().first { it.key == "test_selector_ids" }

    assertThat(entry.value).isEqualTo("2 ids set in code")
    assertThat(entry.isDefault).isFalse()
    assertThat(entry.source).isEqualTo("code")
  }

  @Test
  fun accessibilityDefaultsToOff() {
    val config = DiffConfig()
    assertThat(config.accessibility).isEqualTo(DiffConfig.Mode.OFF)
    assertThat(config.testSelectors).isEqualTo(DiffConfig.Mode.OFF)
    assertThat(config.testSelectorsUiAutomator).isFalse()
    assertThat(config.testSelectorIds).isNull()
  }

  @Test
  fun loadsAccessibilityModeFromProperty() {
    val properties = properties("ui.verifier.accessibility" to "strict")
    val config = DiffConfig.load(properties)
    assertThat(config.accessibility).isEqualTo(DiffConfig.Mode.STRICT)
  }

  @Test
  fun loadsFromFile() {
    val file = folder.newFile()
    file.writeText(
      """
      accessibility = report
      test_selectors = strict
      test_selectors_uiautomator = true
      """
        .trimIndent()
    )
    val properties = properties(DiffConfig.CONFIG_FILE_PROPERTY to file.path)
    val config = DiffConfig.load(properties)
    assertThat(config.accessibility).isEqualTo(DiffConfig.Mode.REPORT)
    assertThat(config.testSelectors).isEqualTo(DiffConfig.Mode.STRICT)
    assertThat(config.testSelectorsUiAutomator).isTrue()
  }

  @Test
  fun rejectsUnknownMode() {
    val properties = properties("ui.verifier.accessibility" to "unknown")
    val e = assertThrows(IllegalArgumentException::class.java) { DiffConfig.load(properties) }
    assertThat(e.message).contains("accessibility")
    assertThat(e.message).contains("expected off, report, or strict")
  }

  @Test
  fun heldAndFramesReportByDefaultAndLoadStrict() {
    assertThat(DiffConfig().held).isEqualTo(DiffConfig.Mode.REPORT)
    assertThat(DiffConfig().frames).isEqualTo(DiffConfig.Mode.REPORT)

    val config =
      DiffConfig.load(properties("ui.verifier.held" to "strict", "ui.verifier.frames" to "off"))

    assertThat(config.held).isEqualTo(DiffConfig.Mode.STRICT)
    assertThat(config.frames).isEqualTo(DiffConfig.Mode.OFF)
    assertThat(config.entries().first { it.key == "held" }.source)
      .isEqualTo("property ui.verifier.held")
    val e =
      assertThrows(IllegalArgumentException::class.java) {
        DiffConfig.load(properties("ui.verifier.frames" to "decide"))
      }
    assertThat(e.message).contains("frames")
  }

  @Test
  fun rejectsNonBooleanUiAutomator() {
    val properties = properties("ui.verifier.test_selectors_uiautomator" to "yes")
    val e = assertThrows(IllegalArgumentException::class.java) { DiffConfig.load(properties) }
    assertThat(e.message).contains("test_selectors_uiautomator")
    assertThat(e.message).contains("expected true or false")
  }

  @Test
  fun loadsSelectorIdsFileSkippingBlankAndComments() {
    val file = folder.newFile()
    file.writeText(
      """
      # Header comment
      login_button

      # Another comment
        password_field
      """
        .trimIndent()
    )
    val properties = properties("ui.verifier.test_selector_ids" to file.path)
    val config = DiffConfig.load(properties)
    assertThat(config.testSelectorIds).containsExactly("login_button", "password_field")
  }

  @Test
  fun missingSelectorIdsFileIsAnError() {
    val properties = properties("ui.verifier.test_selector_ids" to "/no/such/file")
    val e = assertThrows(IllegalArgumentException::class.java) { DiffConfig.load(properties) }
    assertThat(e.message).contains("test_selector_ids")
  }

  @Test
  fun entriesListNewKeysWithDefaults() {
    val config = DiffConfig()
    val entries = config.entries().map { it.key to it.value }
    assertThat(entries)
      .containsAtLeast(
        "accessibility" to "off",
        "test_selectors" to "off",
        "test_selectors_uiautomator" to "false",
        "test_selector_ids" to "",
      )
  }

  private fun properties(vararg values: Pair<String, String>): Properties {
    val properties = Properties()
    for ((name, value) in values) properties.setProperty(name, value)
    return properties
  }

  private fun file(text: String): File {
    val file = folder.newFile("verifier.conf")
    file.writeText(text)
    return file
  }
}
