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

package com.google.uiverification.aspect

/**
 * A display a screen is captured under, by name: its screen size in dp, its density, and the user
 * settings that change what the same code draws (font scale, layout direction, night mode).
 *
 * A project captures each screen under several profiles and compares a legacy capture only with the
 * migrated capture of the same profile (overview.md, "Other rules"; docs/diff.md, "Display
 * profiles"): positions are pixels, which are comparable only on the same display, and a layout can
 * reflow on another one. The profile names every condition the capture records
 * ([CaptureResult.density], [CaptureConditions]) except the window placement, which belongs to the
 * harness, not to the display; the diff checks that each capture was taken under all of them
 * ([matches]), so a profile named for a large font is not passed by captures at font scale 1.
 *
 * @property name the name that labels the captures, for example in file names
 *   (`<screen>.<name>.legacy.json`); it must be unique within the profiles of a project.
 * @property screenWidthDp the screen width in dp (`Configuration.screenWidthDp`).
 * @property screenHeightDp the screen height in dp (`Configuration.screenHeightDp`).
 * @property densityQualifier the density as a resource qualifier: `mdpi`, `hdpi`, `xhdpi`,
 *   `xxhdpi`, or `xxxhdpi`.
 * @property fontScale the user's font scale (`Configuration.fontScale`). No resource qualifier sets
 *   it: a test sets it with `RuntimeEnvironment.setFontScale(profile.fontScale)`.
 * @property layoutDirection the layout direction (`Configuration.getLayoutDirection()`), part of
 *   [qualifiers].
 * @property night whether night mode is on (`Configuration.uiMode`), part of [qualifiers].
 * @property screenOnly whether this profile captures only the opening screen without running
 *   interaction traces or auto-exploration (Tier 2 in [TWO_TIER]). Defaults to `false`.
 * @property popupTracesOnly whether this profile replays only hand-written traces plus explored
 *   auto traces that open a secondary window (popup, dropdown, or dialog), keeping runtime low on
 *   secondary host profiles such as `ConstrainedHeightHost.POPUP_PROFILE`. Mutually exclusive with
 *   [screenOnly]. Defaults to `false`.
 */
data class DisplayProfile(
  val name: String,
  val screenWidthDp: Int,
  val screenHeightDp: Int,
  val densityQualifier: String,
  val fontScale: Float = 1f,
  val layoutDirection: CaptureConditions.LayoutDirection = CaptureConditions.LayoutDirection.LTR,
  val night: Boolean = false,
  val screenOnly: Boolean = false,
  val popupTracesOnly: Boolean = false,
) {
  init {
    require(NAME.matches(name)) { "A profile name must be lower case letters, digits, or _: $name" }
    require(screenWidthDp > 0 && screenHeightDp > 0) {
      "The screen size must be positive: $screenWidthDp x $screenHeightDp dp"
    }
    require(densityQualifier in DENSITIES) { "Unknown density qualifier: $densityQualifier" }
    require(fontScale.isFinite() && fontScale > 0f) {
      "The font scale must be positive: $fontScale"
    }
    require(!(screenOnly && popupTracesOnly)) {
      "A profile cannot set both screenOnly and popupTracesOnly: $name"
    }
  }

  /** The density in pixels per dp (`DisplayMetrics.density`). */
  val density: Float
    get() = checkNotNull(DENSITIES[densityQualifier]) { "Unknown density $densityQualifier" }

  /**
   * The resource qualifiers that set this display, in the order Android requires, for example
   * `w360dp-h640dp-xhdpi` or `ldrtl-w360dp-h640dp-night-xhdpi`, for Robolectric's
   * `@Config(qualifiers = ...)` or `RuntimeEnvironment.setQualifiers`. They do not set [fontScale].
   */
  val qualifiers: String
    get() {
      val rtl = if (layoutDirection == CaptureConditions.LayoutDirection.RTL) "ldrtl-" else ""
      val nightMode = if (night) "night-" else ""
      return "${rtl}w${screenWidthDp}dp-h${screenHeightDp}dp-$nightMode$densityQualifier"
    }

  /**
   * The conditions this profile names, as resource qualifiers ([qualifiers]) plus a non-default
   * [fontScale].
   */
  val description: String
    get() = if (fontScale == 1f) qualifiers else "$qualifiers at font scale $fontScale"

  /**
   * This profile's display identity without execution-tier flags ([screenOnly], [popupTracesOnly]),
   * used to pair captures of the same display across sides or shards even when one ran screen-only.
   */
  internal fun displayKey(): DisplayProfile =
    if (screenOnly || popupTracesOnly) copy(screenOnly = false, popupTracesOnly = false) else this

  /**
   * Whether [capture] was taken under this profile: the same screen size, density, font scale,
   * layout direction, and night mode.
   */
  fun matches(capture: CaptureResult): Boolean =
    capture.density == density &&
      capture.conditions.screenWidthDp == screenWidthDp &&
      capture.conditions.screenHeightDp == screenHeightDp &&
      capture.conditions.fontScale == fontScale &&
      capture.conditions.layoutDirection == layoutDirection &&
      capture.conditions.night == night

  companion object {
    // Declared before the profiles below, whose constructors read them.
    private val NAME = Regex("[a-z0-9_]+")

    private val DENSITIES =
      mapOf("mdpi" to 1f, "hdpi" to 1.5f, "xhdpi" to 2f, "xxhdpi" to 3f, "xxxhdpi" to 4f)

    /** The qualifiers of [PHONE_COMPACT], as a constant for annotations. */
    const val PHONE_COMPACT_QUALIFIERS = "w360dp-h640dp-xhdpi"

    /** The qualifiers of [PHONE_COMPACT_DARK], as a constant for annotations. */
    const val PHONE_COMPACT_DARK_QUALIFIERS = "w360dp-h640dp-night-xhdpi"

    /** The qualifiers of [PHONE_TALL], as a constant for annotations. */
    const val PHONE_TALL_QUALIFIERS = "w360dp-h960dp-xhdpi"

    /** The qualifiers of [TABLET], as a constant for annotations. */
    const val TABLET_QUALIFIERS = "w800dp-h1280dp-mdpi"

    /** A small phone: little room on both axes. */
    val PHONE_COMPACT = DisplayProfile("phone_compact", 360, 640, "xhdpi")

    /** A small phone in dark mode (`Configuration.UI_MODE_NIGHT_YES`). */
    val PHONE_COMPACT_DARK = DisplayProfile("phone_compact_dark", 360, 640, "xhdpi", night = true)

    /**
     * A small phone at 2.0× accessibility font scale (`Configuration.fontScale = 2.0f`), catching
     * text clipping, overlapping controls, and non-scaling font sizes.
     */
    val PHONE_LARGE_FONT =
      DisplayProfile("phone_large_font", 360, 640, "xhdpi", fontScale = 2.0f)

    /**
     * A tall phone: the width and density of [PHONE_COMPACT] with half again the height, so that
     * what is centered or placed from the bottom moves, while nothing else changes.
     */
    val PHONE_TALL = DisplayProfile("phone_tall", 360, 960, "xhdpi")

    /** A tablet: a wide screen at another density, where layouts may reflow. */
    val TABLET = DisplayProfile("tablet", 800, 1280, "mdpi")

    /**
     * Describes the conditions [capture] was taken under, in the terms of a profile: screen size,
     * density, layout direction, night mode, and font scale.
     */
    fun describe(capture: CaptureResult): String {
      val c = capture.conditions
      val mode = if (c.night) "night" else "day"
      return "w${c.screenWidthDp}dp-h${c.screenHeightDp}dp at density ${capture.density}, " +
        "${c.layoutDirection}, $mode, at font scale ${c.fontScale}"
    }

    /** The standard profiles, in report order. */
    val STANDARD: List<DisplayProfile> = listOf(PHONE_COMPACT, PHONE_TALL, TABLET)

    /** The standard profiles plus dark mode, in report order. */
    val STANDARD_WITH_DARK: List<DisplayProfile> =
      listOf(PHONE_COMPACT, PHONE_COMPACT_DARK, PHONE_TALL, TABLET)

    /**
     * Orthogonal two-tier profiles, in report order: [PHONE_COMPACT] runs full multi-step traces
     * and auto-exploration (Tier 1), while [PHONE_COMPACT_DARK], [PHONE_LARGE_FONT], [PHONE_TALL],
     * and [TABLET] capture only the opening screen ([screenOnly] = `true`, Tier 2) to verify dark
     * mode, large-font accessibility scaling, and layout reflow without multiplying trace execution
     * time.
     */
    val TWO_TIER: List<DisplayProfile> =
      listOf(
        PHONE_COMPACT,
        PHONE_COMPACT_DARK.copy(screenOnly = true),
        PHONE_LARGE_FONT.copy(screenOnly = true),
        PHONE_TALL.copy(screenOnly = true),
        TABLET.copy(screenOnly = true),
      )
  }
}
