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

import com.google.errorprone.annotations.CanIgnoreReturnValue
import java.io.File
import java.io.PrintStream
import java.util.IdentityHashMap
import java.util.Properties

/**
 * The configuration file of the verifier (docs/config.md, config/example.config): one file, named
 * by the system property `ui.verifier.config`, that holds both the tolerances and modes of the diff
 * ([DiffConfig]) and the options of the capture and diff tests, which are otherwise system
 * properties named `ui_verification.<name>`.
 *
 * A key of the file is either a key of [DiffConfig] (for example `position_tolerance`), which
 * [DiffConfig.load] reads, or the full name of a run option ([RunKey], for example
 * `ui_verification.autotraces`), which [install] sets as a system property unless the property is
 * already set: a `-D` property on the command line wins over the file, and the file wins over the
 * built-in default. Every key is checked when the file is installed, so a typo fails the first test
 * that reads the file, not a later one.
 *
 * A relative path in the file (a run option of kind [Kind.PATH], or the diff key
 * `test_selector_ids`) is resolved against the directory of the file, so that the file means the
 * same thing whatever the working directory of the test JVM (Gradle runs unit tests in the module
 * directory).
 */
object VerifierConfigFile {

  /** The prefix of the run options' system properties and of their keys in the file. */
  const val RUN_PREFIX = "ui_verification."

  /** The diff key whose value is a path, resolved against the directory of the file. */
  internal const val TEST_SELECTOR_IDS = "test_selector_ids"

  /** What a run option's value must be. */
  enum class Kind {
    /** `true` or `false`. */
    BOOLEAN,

    /** A positive integer. */
    POSITIVE_INT,

    /** Zero or a positive integer. */
    NON_NEGATIVE_INT,

    /** A file or directory; relative paths are resolved against the directory of the file. */
    PATH,

    /** One of [RunKey.choices]. */
    CHOICE,

    /** A comma-separated list of names. */
    NAMES,
  }

  /**
   * A run option that the file may set: its system property [property], what its value must be (
   * [kind], and [choices] for [Kind.CHOICE], given as comma-separated [choiceNames]), and its
   * default as the example file writes it.
   */
  enum class RunKey(
    val property: String,
    val kind: Kind,
    val default: String,
    private val choiceNames: String = "",
  ) {
    OUTPUT_DIR("ui_verification.output_dir", Kind.PATH, ""),
    BASELINE_DIR("ui_verification.baseline_dir", Kind.PATH, ""),
    AUTOTRACES("ui_verification.autotraces", Kind.CHOICE, "replay", "explore,replay"),
    EXPLORE_EVERY_PROFILE("ui_verification.explore_every_profile", Kind.BOOLEAN, "false"),
    EXPLORE_MAX_PROBES("ui_verification.explore_max_probes", Kind.POSITIVE_INT, "1500"),
    EXPLORE_MAX_SECONDS("ui_verification.explore_max_seconds", Kind.POSITIVE_INT, "1200"),
    SYNTHESIS("ui_verification.synthesis", Kind.CHOICE, "depth", "depth,edges,paths"),
    MAX_TRACES("ui_verification.max_traces", Kind.POSITIVE_INT, ""),
    EDGE_TOP_UP("ui_verification.edge_top_up", Kind.NON_NEGATIVE_INT, ""),
    COVERAGE_EXPLORE("ui_verification.coverage_explore", Kind.BOOLEAN, "false"),
    CHECK_SUGGESTED("ui_verification.check_suggested", Kind.BOOLEAN, "true"),
    PROFILES("ui_verification.profiles", Kind.NAMES, ""),
    STRICT("ui_verification.strict", Kind.BOOLEAN, "false"),
    ACCESSIBILITY("ui_verification.accessibility", Kind.BOOLEAN, "false"),
    TEST_SELECTORS("ui_verification.test_selectors", Kind.BOOLEAN, "false"),
    SCREENSHOTS("ui_verification.screenshots", Kind.BOOLEAN, "false"),
    FRAMES("ui_verification.frames", Kind.BOOLEAN, "false"),
    FRAMES_INTERVAL_MS("ui_verification.frames.interval_ms", Kind.POSITIVE_INT, "48"),
    FRAMES_MAX("ui_verification.frames.max", Kind.POSITIVE_INT, "20"),
    FRAMES_INFINITE("ui_verification.frames.infinite", Kind.BOOLEAN, "true"),
    FRAMES_STEP_PERIOD_MS("ui_verification.frames.step_period_ms", Kind.NON_NEGATIVE_INT, ""),
    COMPARISON("ui_verification.comparison", Kind.CHOICE, "", "compose-to-compose"),
    SETTLE_DURATION_MS("ui_verification.settle_duration_ms", Kind.NON_NEGATIVE_INT, ""),
    REAL_VIEW_ANIMATIONS("ui_verification.real_view_animations", Kind.BOOLEAN, "false"),
    GESTURE_PROBES("ui_verification.gesture_probes", Kind.BOOLEAN, "false"),
    LEGACY_DIR("ui_verification.legacy_dir", Kind.PATH, ""),
    MIGRATED_DIR("ui_verification.migrated_dir", Kind.PATH, ""),
    REPORT_FILE("ui_verification.report_file", Kind.PATH, ""),
    HTML_FILE("ui_verification.html_file", Kind.PATH, ""),
    HIDE_UNGRADED("ui_verification.hide_ungraded", Kind.BOOLEAN, "false");

    /** The values of a [Kind.CHOICE] option. */
    val choices: List<String>
      get() = if (choiceNames.isEmpty()) emptyList() else choiceNames.split(',')

    companion object {
      fun of(property: String): RunKey? = entries.firstOrNull { it.property == property }
    }
  }

  /**
   * Run options that only make sense for one process or one Gradle invocation, so that a shared
   * file must not set them: the shard of a test JVM, the token of one sharded capture, and the
   * number of test JVMs, which the Gradle build script reads before any test runs.
   */
  val COMMAND_LINE_ONLY: Set<String> =
    setOf("ui_verification.shard", "ui_verification.parallel_run", "ui_verification.parallel_forks")

  /** The run options that [install] set from the file at [path] (canonical), by name. */
  private class Installed(val path: String, val values: Map<String, String>)

  /**
   * What [install] set in each [Properties] it was given, by identity: a [Properties] is a mutable
   * map, so its own hash changes with every property set. Guarded by [install]'s lock.
   */
  private val installed = IdentityHashMap<Properties, Installed>()

  /** Whether [key] of a file is a run option rather than a key of [DiffConfig]. */
  fun isRunKey(key: String): Boolean = key.startsWith(RUN_PREFIX)

  /**
   * Installs the file named by `ui.verifier.config` in [properties], if any: checks every key and
   * value, and sets each run option of the file whose system property is not set yet. Returns the
   * properties it set, by name. It is idempotent (a second call finds the properties set), and does
   * nothing without the property. A file that cannot be read, an unknown key, or a bad value throws
   * an [IllegalArgumentException] that names the key and the line, and sets nothing.
   *
   * It remembers what it set in [properties], from which file: when a later call names another file
   * (a reused test JVM, or a test that points `ui.verifier.config` elsewhere), the values the
   * earlier file set and that nobody changed since are removed first, so that they are not taken
   * for `-D` options that win over the new file.
   *
   * The capture test, the diff test, and `equivalence_matcher` call it before they read any option;
   * code that reads the options elsewhere calls it first too.
   */
  @CanIgnoreReturnValue
  @Synchronized
  fun install(
    properties: Properties = System.getProperties(),
    log: PrintStream? = System.out,
  ): Map<String, String> {
    val path = properties.getProperty(DiffConfig.CONFIG_FILE_PROPERTY) ?: return emptyMap()
    val file = File(path)
    require(file.isFile) {
      "Cannot read the configuration file '$path' of ${DiffConfig.CONFIG_FILE_PROPERTY} (working" +
        " directory ${File("").absolutePath}); give an absolute path"
    }
    val values = DiffConfig.parse(file.readText(), "file $path")
    // Check the diff keys now, so that a typo fails the capture too, not only the later diff.
    val unused = DiffConfig().withValues(diffValues(values, file))
    // Every run value is checked before any is set, so that a bad value sets nothing.
    val checked = LinkedHashMap<String, String>()
    for ((name, value) in values) {
      if (!isRunKey(name)) continue
      checked[name] = checkRunValue(name, value, file) ?: continue
    }
    val canonical = file.canonicalPath
    val previous = installed[properties]
    if (previous != null && previous.path != canonical) {
      for ((name, text) in previous.values) {
        if (properties.getProperty(name) == text) properties.remove(name)
      }
    }
    val set = LinkedHashMap<String, String>()
    for ((name, text) in checked) {
      if (properties.getProperty(name) == null) {
        properties.setProperty(name, text)
        set[name] = text
      }
    }
    val kept = if (previous != null && previous.path == canonical) previous.values else emptyMap()
    installed[properties] = Installed(canonical, kept + set)
    if (set.isNotEmpty() && log != null) {
      log.println(
        "ui verifier config: ${file.path} set " +
          set.entries.joinToString { "${it.key}=${it.value}" }
      )
    }
    return set
  }

  /**
   * The diff keys of [values], read from [file]: every key that is not a run option, with a
   * relative `test_selector_ids` resolved against the directory of [file].
   */
  internal fun diffValues(
    values: Map<String, DiffConfig.Value>,
    file: File,
  ): Map<String, DiffConfig.Value> {
    val result = LinkedHashMap<String, DiffConfig.Value>()
    for ((name, value) in values) {
      if (isRunKey(name)) continue
      result[name] =
        if (name == TEST_SELECTOR_IDS && value.text.isNotEmpty()) {
          value.copy(text = resolve(value.text, file))
        } else {
          value
        }
    }
    return result
  }

  /**
   * The value of the run option [name] as the system property gets it, or `null` when the file
   * leaves it empty (the same as not setting it). Throws for an unknown or command-line-only key,
   * and for a value of the wrong kind.
   */
  private fun checkRunValue(name: String, value: DiffConfig.Value, file: File): String? {
    require(name !in COMMAND_LINE_ONLY) {
      "Key '$name' in ${value.source} can only be set on the command line (-D$name=...)"
    }
    val key =
      requireNotNull(RunKey.of(name)) {
        "Unknown key '$name' in ${value.source}; known: " +
          RunKey.entries.joinToString { it.property }
      }
    val text = value.text
    if (text.isEmpty()) return null
    fun bad(expected: String): Nothing =
      throw IllegalArgumentException(
        "Invalid value '$text' for '$name' in ${value.source}: expected $expected"
      )
    return when (key.kind) {
      Kind.BOOLEAN -> if (text == "true" || text == "false") text else bad("true or false")
      Kind.POSITIVE_INT -> if ((text.toIntOrNull() ?: 0) > 0) text else bad("a positive integer")
      Kind.NON_NEGATIVE_INT ->
        if ((text.toIntOrNull() ?: -1) >= 0) text else bad("zero or a positive integer")
      Kind.CHOICE -> if (text in key.choices) text else bad(key.choices.joinToString(" or "))
      Kind.NAMES -> {
        val names = text.split(',').map { it.trim() }
        if (names.any { it.isEmpty() }) bad("comma-separated names") else names.joinToString(",")
      }
      Kind.PATH -> resolve(text, file)
    }
  }

  /** [path] as written in [file]: absolute, or relative to the directory of [file]. */
  private fun resolve(path: String, file: File): String {
    val written = File(path)
    if (written.isAbsolute) return written.path
    val base = file.absoluteFile.parentFile ?: File("").absoluteFile
    return File(base, path).normalize().path
  }
}
