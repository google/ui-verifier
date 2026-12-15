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

import com.google.uiverification.aspect.AffordanceAspect.InputConstraint

/**
 * Canonical dictionary of candidate edit values used by automatic exploration to discover input
 * validation edge cases (errors, icons, helper text, disabled buttons).
 */
object EditValueDictionary {

  /** An empty string, exercising required-field and cleared-input states. */
  const val EMPTY = ""

  /** A typical valid alphanumeric string. */
  const val VALID = "Alice123"

  /** A single-character input, exercising minimum-length validation. */
  const val SHORT = "a"

  /**
   * A 252-character string of `'A'`s, exercising maximum-length limits, character counters, and
   * multi-line wrapping or truncation.
   */
  const val LONG =
    "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
      "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
      "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
      "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"

  /** A string of ASCII digits, exercising numeric-only validation. */
  const val DIGITS = "1234567890"

  /** Whitespace-only input, exercising blank/trim validation. */
  const val SPACES = "   "

  /** Punctuation and symbol characters, exercising character-class filters. */
  const val SPECIAL = "!@#$"

  /** Non-ASCII characters, exercising Unicode handling and encoding. */
  const val UNICODE = "こんにちは"

  /** A syntactically valid email address, exercising format validation. */
  const val EMAIL = "alice@example.com"

  /** A named candidate edit [value] and its canonical [tag]. */
  data class Entry(val tag: String, val value: String)

  /** Canonical `(tag, value)` entries in exploration order. */
  val CANONICAL_ENTRIES: List<Entry> =
    listOf(
      Entry("empty", EMPTY),
      Entry("valid", VALID),
      Entry("special", SPECIAL),
      Entry("spaces", SPACES),
      Entry("short", SHORT),
      Entry("digits", DIGITS),
      Entry("unicode", UNICODE),
      Entry("email", EMAIL),
      Entry("long", LONG),
    )

  /** All canonical candidate edit strings in [CANONICAL_ENTRIES] order. */
  val DEFAULT_VALUES: List<String> = CANONICAL_ENTRIES.map { it.value }

  /** Returns the canonical tag for [text] or "custom". */
  fun tagFor(text: String): String {
    for (entry in CANONICAL_ENTRIES) {
      if (entry.value == text) return entry.tag
    }
    return "custom"
  }

  /**
   * The text to set for [value] into a field that is a password field when [password] is true:
   * [value] itself, except that a value of one character is typed twice (`a` -> `aa`).
   *
   * The exploration sets text as an accessibility service would (ActionExecutor: `ACTION_SET_TEXT`
   * on unconstrained and password Views, `editableText.replace` on non-password `InputType`-
   * constrained Views so `KeyListener` filters run, and the `SetText` semantics action on Compose),
   * and the two toolkits mask a one-character set differently. A View password field reveals the
   * last typed character only from the span watcher of `PasswordTransformationMethod` on an edit of
   * its existing text; `TextView.setText` makes a new text and removes the revealed spans, so a set
   * never reveals, on a device as under Robolectric (numeric password fields are excluded from
   * `inputConstraint` so they keep the `ACTION_SET_TEXT` path). A Compose secure field
   * (`BasicSecureTextField`, `TextObfuscationMode.RevealLastTyped`) reveals the character of any
   * change that inserts exactly one character, until a timer hides it, which a settled screen does
   * not wait for. Two characters set at once are one change of length 2, which neither toolkit
   * reveals, so both screens show the whole value masked. TextProbe probes a password field with
   * two characters for the same reason.
   */
  fun forField(value: String, password: Boolean): String =
    if (password && value.codePointCount(0, value.length) == 1) value + value else value

  /**
   * Pure-invalid inputs tailored to [constraint] (from a legacy View field's `InputType`), so
   * automatic exploration catches unfiltered Compose fields without requiring manual `inputCases()`
   * and without causing false alarms on idiomatic Compose reject-on-invalid guards.
   *
   * Every probe contains only characters that the corresponding View `DigitsKeyListener` /
   * `DialerKeyListener` strips completely to `""` AND that idiomatic Compose guards
   * (`toDoubleOrNull()`, regex, or `InputTransformation { revertAllChanges() }`) reject to `""`.
   *
   * Returns an empty list for unconstrained fields (`null`).
   */
  fun constraintValues(constraint: InputConstraint?): List<String> =
    when (constraint) {
      null -> emptyList()
      InputConstraint.NUMBER -> listOf("abc", ".", "-")
      InputConstraint.NUMBER_SIGNED -> listOf("abc", ".")
      InputConstraint.NUMBER_DECIMAL -> listOf("abc", "-")
      InputConstraint.NUMBER_SIGNED_DECIMAL -> listOf("abc")
      InputConstraint.PHONE -> listOf("xyz")
    }
}
