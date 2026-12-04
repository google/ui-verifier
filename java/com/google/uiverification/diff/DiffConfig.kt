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
import java.util.Properties

/**
 * The tolerances of the diff (docs/config.md).
 *
 * A configuration is immutable and passed to [Diff.diff]; the diff itself reads no global state,
 * except that constructing a default [DiffConfig] initializes [hideUngraded] from
 * [HIDE_UNGRADED_PROPERTY] and [HIDE_UNGRADED_ENV] ([hideUngradedByDefault]). The entry point that
 * runs the diff resolves it once with [load], from the highest precedence to the lowest:
 * 1. the system property `ui.verifier.<key>`;
 * 2. the file named by the system property `ui.verifier.config` (see [parse]);
 * 3. the default, the measured value documented on each `DEFAULT_` constant.
 *
 * Each tolerance is a [Tolerance]: the largest of a number of pixels, a number of dp, and a share
 * of the element's size, written `2px or 1dp`. The diff resolves them for the density of the
 * captures ([at], [Tolerances]). No value switches a check off. An unknown key or a value that is
 * not a tolerance is rejected with an exception that names the key and where it came from, never
 * ignored. [sources] records where each value that was loaded came from, and the report lists the
 * configuration ([DiffReport.config]).
 *
 * @property positionTolerance the largest difference in an edge or a baseline of a text, or in an
 *   edge of an image, that counts as the same ([DEFAULT_POSITION_TOLERANCE]).
 * @property fontSizeTolerance the largest difference in font size that counts as the same
 *   ([DEFAULT_FONT_SIZE_TOLERANCE]).
 * @property accessibility how accessibility semantics and focus stops ([AccessibilityDiff]) are
 *   checked: [Mode.OFF] (default), [Mode.REPORT], or [Mode.STRICT].
 * @property testSelectors how test-selector parity ([SelectorDiff]) is checked: [Mode.OFF]
 *   (default), [Mode.REPORT], or [Mode.STRICT].
 * @property testSelectorsUiAutomator whether Compose `testTag` selectors must also expose
 *   `testTagsAsResourceId = true` for UI Automator parity ([SelectorDiff]).
 * @property testSelectorIds the test selector names that the diff checks ([SelectorDiff]), or
 *   `null` when no allowlist was configured. `null` and an empty set mean two different things:
 *   `null` makes [Mode.STRICT] report `UNVERIFIED` ("test selector ids required") and makes
 *   [Mode.REPORT] derive candidates from the accessibility stops, whereas an empty set (for example
 *   from an allowlist file with only comments) checks zero selectors.
 * @property testSelectorIdsPath the file from which [testSelectorIds] was read, if any.
 * @property sources where each loaded value came from, by key, for example `property
 *   ui.verifier.position_tolerance`.
 * @property hideUngraded whether reports leave out every finding that does not decide the developer
 *   verdict (style findings, accessibility and test-selector findings unless their mode is strict,
 *   and report-only findings and checks) and the style verdicts ([ReportText]); the verdicts are
 *   the same either way. By default it follows the system property [HIDE_UNGRADED_PROPERTY] when
 *   that is `true` or `false`, and is otherwise on when the environment variable
 *   [HIDE_UNGRADED_ENV] is `1` or `true`.
 * @property held how the screens captured while a gesture is held decide: [Mode.REPORT] (the
 *   default, for migrations: two correct toolkits differ in the middle of a gesture) or
 *   [Mode.STRICT] (for regressions of one toolkit against itself: a held screen's behavior and
 *   component findings decide like a settled screen's); [Mode.OFF] is the same as [Mode.REPORT].
 *   Key `held` (docs/regression_motion.md).
 * @property frames how the frames sampled while a step moves decide ([FrameDiff]): [Mode.REPORT]
 *   (the default: compared and reported apart), [Mode.STRICT] (for regressions: a step whose motion
 *   changed makes the component verdict UNMATCHED), or [Mode.OFF] (not compared). Key `frames`.
 */
data class DiffConfig(
  val positionTolerance: Tolerance = DEFAULT_POSITION_TOLERANCE,
  val fontSizeTolerance: Tolerance = DEFAULT_FONT_SIZE_TOLERANCE,
  val accessibility: Mode = Mode.OFF,
  val testSelectors: Mode = Mode.OFF,
  val testSelectorsUiAutomator: Boolean = false,
  @Suppress("NullableCollection") val testSelectorIds: Set<String>? = null,
  val testSelectorIdsPath: String? = null,
  val sources: Map<String, String> = emptyMap(),
  val hideUngraded: Boolean = hideUngradedByDefault(),
  val held: Mode = Mode.REPORT,
  val frames: Mode = Mode.REPORT,
) {

  init {
    for (key in sources.keys) {
      require(DiffConfigKey.of(key) != null) { "Unknown key '$key' in sources" }
    }
  }

  /** How the diff treats an optional check (docs/accessibility.md). */
  enum class Mode(val configValue: String) {
    OFF("off"),
    REPORT("report"),
    STRICT("strict"),
  }

  /** The tolerances resolved for captures at [density], in pixels per dp. */
  fun at(density: Float): Tolerances = Tolerances(this, density)

  /** One value of a configuration, as a report lists it, each tolerance as written. */
  data class Entry(val key: String, val value: String, val default: String, val source: String) {
    val isDefault: Boolean
      get() = value == default
  }

  /**
   * Every value, in a fixed order, with its default and its source: a loaded value names where it
   * came from, a default value is `default`, and any other value was set in `code`.
   */
  fun entries(): List<Entry> {
    val defaults = DiffConfig()
    val entries = ArrayList<Entry>()
    for (key in DiffConfigKey.entries) {
      val value = key.textOf(this)
      val default = key.textOf(defaults)
      entries += Entry(key.configName, value, default, sourceOf(key.configName, value, default))
    }
    return entries
  }

  /** Where the [value] of the key [name] came from, as [entries] lists it. */
  private fun sourceOf(name: String, value: String, default: String): String =
    when {
      name in sources -> sources.getValue(name)
      value == default -> DEFAULT
      else -> CODE
    }

  /** Returns this configuration with [values] applied, each a text value and its source. */
  internal fun withValues(values: Map<String, Value>): DiffConfig {
    var config = this
    for ((name, value) in values) {
      val key = DiffConfigKey.of(name) ?: throw IllegalArgumentException(unknownKey(name, value))
      val updated =
        try {
          key.withText(config, value.text)
        } catch (e: IllegalArgumentException) {
          throw IllegalArgumentException(
            "Invalid value '${value.text}' for '$name' in ${value.source}: ${e.message}",
            e,
          )
        }
      config = updated.copy(sources = config.sources + (name to value.source))
    }
    return config
  }

  /** A value as written, with where it was written. */
  data class Value(val text: String, val source: String)

  companion object {

    /** The system property that turns [hideUngraded] on. */
    const val HIDE_UNGRADED_PROPERTY = "ui_verification.hide_ungraded"

    /** The environment variable that turns [hideUngraded] on. */
    const val HIDE_UNGRADED_ENV = "UI_VERIFICATION_HIDE_UNGRADED"

    /**
     * The default of [hideUngraded]: the value of [HIDE_UNGRADED_PROPERTY] when it is `true` or
     * `false` (so that `false`, from a configuration file or `-D`, turns it off), else whether
     * [HIDE_UNGRADED_ENV] is `1` or `true`.
     */
    fun hideUngradedByDefault(
      property: String? = System.getProperty(HIDE_UNGRADED_PROPERTY),
      env: String? = System.getenv(HIDE_UNGRADED_ENV),
    ): Boolean =
      when (property) {
        "true" -> true
        "false" -> false
        else -> env == "1" || env == "true"
      }

    /** The prefix of the system properties that configure the diff. */
    const val PROPERTY_PREFIX = "ui.verifier."

    /** The system property that names a configuration file. */
    const val CONFIG_FILE_PROPERTY = "ui.verifier.config"

    /** The source of a value that was not configured. */
    const val DEFAULT = "default"

    /** The source of a value that was not loaded and is not the default. */
    private const val CODE = "code"

    /**
     * The message for the unknown key [name] given as [value], with the closest key as a suggestion
     * when one is close.
     */
    private fun unknownKey(name: String, value: Value): String {
      val closest = DiffConfigKey.closestTo(name)
      val suggestion = if (closest == null) "" else "; did you mean '${closest.configName}'?"
      return "Unknown key '$name' in ${value.source}$suggestion"
    }

    /**
     * Two pixels, or one dp where that is more (2 px up to xhdpi, 3 px at xxhdpi, 4 px at xxxhdpi).
     * Positions are captured in pixels, and the diff compares only captures taken at the same
     * density ([Diff]). Equivalent View and Compose screens do not always draw their text at the
     * same pixel: the toolkits round fractional positions differently, so their ink differs by up
     * to two pixels in measured cases (for example a text button label at xxhdpi, and the expanded
     * label of an outlined `TextInputLayout` against that of an `OutlinedTextField` at xhdpi). The
     * two pixels accept these differences. The dp term makes the same migration get the same
     * verdict at every density: the toolkits' defaults differ by distances in dp (the default
     * filled `TextInputLayout` draws its collapsed label 1.15 dp lower than the Material 3 field),
     * and two pixels alone accepted them at xhdpi and reported them at xxhdpi. No share of the
     * element's size by default: a shift is a shift whatever the element's size.
     *
     * This is not how closely a capture follows the ink: the View-Compose text and text field
     * equivalence tests check that, within one pixel at mdpi, xhdpi, and xxhdpi, with their own
     * `TOLERANCE_PX`.
     */
    val DEFAULT_POSITION_TOLERANCE = Tolerance(px = 2f, dp = 1f)

    /**
     * Three pixels, or 8% of the legacy font size where that is more (3 px up to a 37.5 px font, or
     * 18.75 sp at xhdpi; 16 sp is 32 px at xhdpi, 2.56 px by the share, so 3 px; 3.84 px for 16 sp
     * at xxhdpi). Both captures compute the size in pixels as a size times a scale, and the
     * equivalence tests find equal sizes equal to their last bits, so the tolerance is not for the
     * capture: it is for how much a font size may differ before the text reads as another size. A
     * step of the type scale is at least 2 sp (14 to 16), which is 4 px at xhdpi and 12.5% of 16
     * sp, above both terms; a 1 sp change at xhdpi, 2 px, is not reported, as a 1 dp shift of a
     * position is not.
     */
    val DEFAULT_FONT_SIZE_TOLERANCE = Tolerance(px = 3f, percent = 8f)

    /**
     * Resolves a configuration from system [properties]: each `ui.verifier.<key>` property, over
     * the file named by `ui.verifier.config`, over the defaults. A file that cannot be read is an
     * error, like an unknown key or an invalid value. The run options of the file
     * (`ui_verification.<name>`, [VerifierConfigFile]) are not keys of this configuration and are
     * skipped here; [VerifierConfigFile.install] checks and sets them.
     */
    fun load(properties: Properties): DiffConfig {
      val path = properties.getProperty(CONFIG_FILE_PROPERTY)
      val fromFile =
        if (path == null) {
          emptyMap()
        } else {
          val file = File(path)
          VerifierConfigFile.diffValues(parse(file.readText(), "file $path"), file)
        }
      val fromProperties = LinkedHashMap<String, Value>()
      // Properties is a hash table, whose order is not specified. Sorted, so that of several
      // invalid properties the same one is reported on every run.
      for (name in properties.stringPropertyNames().sorted()) {
        if (!name.startsWith(PROPERTY_PREFIX) || name == CONFIG_FILE_PROPERTY) continue
        // The property was listed with a value, but another thread may have removed it since.
        val value = properties.getProperty(name) ?: continue
        fromProperties[name.removePrefix(PROPERTY_PREFIX)] = Value(value, "property $name")
      }
      val hide = hideUngradedByDefault(properties.getProperty(HIDE_UNGRADED_PROPERTY))
      return DiffConfig(hideUngraded = hide).withValues(fromFile).withValues(fromProperties)
    }

    /**
     * Parses the [text] of a configuration file read from [source]. Each line is `key = value`;
     * text after `#` is a comment, whitespace around keys and values is trimmed, and blank lines
     * are skipped. A line without `=`, with an empty key, or with a key given before is rejected.
     */
    fun parse(text: String, source: String): Map<String, Value> {
      val values = LinkedHashMap<String, Value>()
      for ((index, raw) in text.lines().withIndex()) {
        val line = raw.substringBefore('#').trim()
        if (line.isEmpty()) continue
        val where = "$source, line ${index + 1}"
        require('=' in line) { "Expected 'key = value' in $where: '$raw'" }
        val key = line.substringBefore('=').trim()
        require(key.isNotEmpty()) { "Empty key in $where: '$raw'" }
        require(key !in values) { "Key '$key' given twice in $source, again in line ${index + 1}" }
        values[key] = Value(line.substringAfter('=').trim(), where)
      }
      return values
    }
  }
}
