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
import kotlin.math.min

/**
 * A key of a [DiffConfig]: a name in a configuration file, or in a system property after the
 * `ui.verifier.` prefix (docs/config.md), and how to read and set the value it names.
 *
 * A value is read and set as text, as a file writes it and as the report lists it. A key has no
 * default of its own: the defaults are those of the [DiffConfig] constructor.
 *
 * @property configName the name of the key, for example `position_tolerance`.
 */
internal enum class DiffConfigKey(val configName: String) {
  POSITION_TOLERANCE("position_tolerance") {
    override fun textOf(config: DiffConfig): String = config.positionTolerance.toString()

    override fun withText(config: DiffConfig, text: String): DiffConfig =
      config.copy(positionTolerance = Tolerance.parse(text))
  },
  FONT_SIZE_TOLERANCE("font_size_tolerance") {
    override fun textOf(config: DiffConfig): String = config.fontSizeTolerance.toString()

    override fun withText(config: DiffConfig, text: String): DiffConfig =
      config.copy(fontSizeTolerance = Tolerance.parse(text))
  },
  ACCESSIBILITY("accessibility") {
    override fun textOf(config: DiffConfig): String = config.accessibility.configValue

    override fun withText(config: DiffConfig, text: String): DiffConfig =
      config.copy(accessibility = modeOf(text))
  },
  TEST_SELECTORS("test_selectors") {
    override fun textOf(config: DiffConfig): String = config.testSelectors.configValue

    override fun withText(config: DiffConfig, text: String): DiffConfig =
      config.copy(testSelectors = modeOf(text))
  },
  TEST_SELECTORS_UIAUTOMATOR("test_selectors_uiautomator") {
    override fun textOf(config: DiffConfig): String = config.testSelectorsUiAutomator.toString()

    override fun withText(config: DiffConfig, text: String): DiffConfig {
      val flag =
        when (text) {
          "true" -> true
          "false" -> false
          else -> throw IllegalArgumentException("expected true or false")
        }
      return config.copy(testSelectorsUiAutomator = flag)
    }
  },
  TEST_SELECTOR_IDS("test_selector_ids") {
    /** The file the ids were read from, or how many ids the code set without a file. */
    override fun textOf(config: DiffConfig): String =
      config.testSelectorIdsPath
        ?: config.testSelectorIds?.let { "${it.size} ids set in code" }
        ?: ""

    /** Reads the ids from the file named by [text], one per line, skipping comments and blanks. */
    override fun withText(config: DiffConfig, text: String): DiffConfig {
      val lines =
        try {
          File(text).readLines()
        } catch (e: Exception) {
          throw IllegalArgumentException("cannot read file: ${e.message}", e)
        }
      val ids = ArrayList<String>()
      for (raw in lines) {
        val line = raw.substringBefore('#').trim()
        if (line.isNotEmpty()) {
          ids.add(line)
        }
      }
      return config.copy(testSelectorIds = ids.toSet(), testSelectorIdsPath = text)
    }
  },
  HELD("held") {
    override fun textOf(config: DiffConfig): String = config.held.configValue

    override fun withText(config: DiffConfig, text: String): DiffConfig =
      config.copy(held = modeOf(text))
  },
  FRAMES("frames") {
    override fun textOf(config: DiffConfig): String = config.frames.configValue

    override fun withText(config: DiffConfig, text: String): DiffConfig =
      config.copy(frames = modeOf(text))
  };

  /** Returns the value of this key in [config], as text. */
  abstract fun textOf(config: DiffConfig): String

  /**
   * Returns [config] with the value of this key read from [text].
   *
   * @throws IllegalArgumentException with the reason if [text] is not a value of this key.
   */
  abstract fun withText(config: DiffConfig, text: String): DiffConfig

  companion object {
    /** Returns the key named [configName], or `null` if there is none. */
    fun of(configName: String): DiffConfigKey? = entries.firstOrNull { it.configName == configName }

    /**
     * Returns the key whose name is closest to [name] by edit distance, or `null` if none is close:
     * within a third of the key's name, for example `position_tolerance` for
     * `position_tolerance_px`.
     */
    fun closestTo(name: String): DiffConfigKey? {
      var closest: DiffConfigKey? = null
      var closestDistance = Int.MAX_VALUE
      for (key in entries) {
        val distance = editDistance(name, key.configName)
        if (distance <= key.configName.length / 3 && distance < closestDistance) {
          closest = key
          closestDistance = distance
        }
      }
      return closest
    }

    private fun modeOf(text: String): DiffConfig.Mode =
      DiffConfig.Mode.entries.firstOrNull { it.configValue == text }
        ?: throw IllegalArgumentException("expected off, report, or strict")

    /** The Levenshtein distance: the fewest insertions, deletions, and substitutions. */
    private fun editDistance(a: String, b: String): Int {
      var previous = IntArray(b.length + 1) { it }
      for (i in 1..a.length) {
        val current = IntArray(b.length + 1)
        current[0] = i
        for (j in 1..b.length) {
          val substitution = previous[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1
          current[j] = min(substitution, min(previous[j], current[j - 1]) + 1)
        }
        previous = current
      }
      return previous[b.length]
    }
  }
}
