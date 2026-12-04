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

import com.google.uiverification.aspect.Aspect
import com.google.uiverification.aspect.HintAspect
import com.google.uiverification.aspect.PxRect
import com.google.uiverification.aspect.TextAspect
import com.google.uiverification.aspect.TextContentAspect
import com.google.uiverification.aspect.TextDimension
import com.google.uiverification.aspect.TextStyle
import com.google.uiverification.aspect.TextStyleRun
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Compares paired aspects that show text: [TextAspect], [HintAspect], and [TextContentAspect].
 *
 * The three kinds are interchangeable: the same visible text is a hint on one toolkit and a text on
 * the other, so a pair is compared by what both sides report and never by its kind (docs/diff.md,
 * "Text of any kind").
 *
 * Each kind has a set of dimensions by design, and capture may declare more of them unobservable
 * for one aspect ([TextAspect.unobservable], [TextContentAspect.unobservable]). Any other dimension
 * may be reported without a value when capture could not observe it at run time (a `null` in the
 * aspect). A dimension is compared only when both sides report a value for it (docs/diff.md,
 * "Verdicts"):
 * - The legacy kind does not have it, or the legacy aspect declares it unobservable:
 *   [Verdict.UNOBSERVABLE]. The legacy screen is the reference, and its capture does not observe
 *   this dimension by design.
 * - Either side has it without a value, or only the migrated side lacks it or declares it:
 *   [Verdict.UNVERIFIED], never matched (overview.md R2, P5).
 * - Neither kind has it: not listed.
 *
 * When the text of either side mixes styles (spans draw parts of it differently, so capture gives
 * no single style; [TextAspect.style] is `null`), the four style checks are replaced by the
 * comparison of the style runs of both sides ([TextAspect.styleRuns]; a text in one style is one
 * run): [STYLE_RUNS], whether the runs cover the same characters, then one check per style property
 * over all runs. When a side has no runs to compare (a hint whose spans capture does not read, or a
 * [TextContentAspect]), the finding lists one [Verdict.UNOBSERVABLE] check, [STYLE_NOT_COMPARED],
 * instead, and it can still match (docs/diff.md, "Text with spans").
 *
 * The dimensions of each kind:
 * - [TextAspect] and [HintAspect]: the characters, the line count, the left and right ends of the
 *   lines, the first and last baselines, and the style (color, font size, font weight, italic); a
 *   [TextAspect] also its opacity ([TextAspect.opacity]), compared only between two texts and only
 *   when both capture it: an opacity that capture cannot read is not compared, on either side,
 *   since it cannot be measured with stable public values (docs/diff.md, "Opacity").
 * - [TextContentAspect]: the characters, the aligned edge (as the left or right end of the lines;
 *   neither end when the text is centered), the top of the first line, the first baseline, and the
 *   font size.
 *
 * The top of the first line is compared only between two [TextContentAspect]s, and is not listed
 * otherwise: it is the first baseline minus the font's ascent, so the first baseline and the font
 * size, which are compared, already decide it.
 *
 * A finding can match only if its text, at least one horizontal position (left or right end), and
 * at least one vertical position (line top, first or last baseline) were compared. When no position
 * on an axis was, the finding gets an [Verdict.UNVERIFIED] check that says so: a text whose
 * vertical position nobody checked must not pass because its other dimensions are unobservable. One
 * exception: when the legacy aspect declares its first baseline unobservable, its capture observes
 * no vertical position by design, and the missing vertical position is [Verdict.UNOBSERVABLE]
 * instead; so is the missing horizontal position when it declares both ends. A text cut by its clip
 * ([TextAspect.clipped]) declares both, on either side: it is compared on its characters and style,
 * since which of its glyphs show is not observed.
 *
 * Positions and font sizes are compared within the tolerances of a [DiffConfig] resolved for the
 * captures' density ([Tolerances]): a position within the position tolerance for the legacy
 * aspect's width (left and right) or height (line top and baselines), and a font size within the
 * font size tolerance for the legacy size. A value that capture measured from the drawn pixels,
 * rather than computed, carries the precision capture declared for it; the tolerance is then
 * widened by the precision of each side (docs/diff.md, "Measured values"), and the report shows the
 * precision next to the value.
 */
object TextDiff {

  /** The check that replaces the style checks when the text of either side mixes styles. */
  const val STYLE_NOT_COMPARED = "style not compared: the text mixes styles"

  /** The check of whether the style runs of two texts cover the same characters. */
  const val STYLE_RUNS = "style runs"

  /** The check of the color of each style run. */
  const val RUN_COLOR = "run color"

  /** The check of the font size of each style run. */
  const val RUN_FONT_SIZE = "run font size"

  /** The check of the font weight of each style run. */
  const val RUN_FONT_WEIGHT = "run font weight"

  /** The check of the slant of each style run. */
  const val RUN_ITALIC = "run italic"

  /**
   * Returns the characters [aspect] shows, as the diff compares and pairs them, or `null` if it is
   * not an aspect that shows text.
   *
   * The characters of an [ellipsized][TextAspect.ellipsized] text are compared without the
   * whitespace directly before an ellipsis ([comparedEllipsized]); every other text is compared as
   * captured.
   */
  fun content(aspect: Aspect): String? =
    when (aspect) {
      is TextAspect -> if (aspect.ellipsized) comparedEllipsized(aspect.text) else aspect.text
      is HintAspect -> aspect.hint
      is TextContentAspect -> aspect.text
      else -> null
    }

  /**
   * Returns the whole text of [aspect] that the diff pairs texts by when their characters differ,
   * or `null` if it is not an aspect that shows text: the text before an ellipsis cut it
   * ([TextAspect.fullText]) for an ellipsized text, else its [content]. A text that one screen
   * ellipsizes and the other wraps, or ellipsizes at another point, has the same whole text on
   * both, so it is one pair whose characters and line count are compared (docs/diff.md, "Ellipsized
   * text").
   */
  fun wholeContent(aspect: Aspect): String? =
    if (aspect is TextAspect && aspect.fullText != null) aspect.fullText else content(aspect)

  /**
   * The ellipses that the toolkits draw where they cut a line: `…` (U+2026), and `‥` (U+2025, two
   * dots), which a `TextView` draws for `TruncateAt.END_SMALL`, as a marquee that is not running
   * does.
   */
  private val ELLIPSES = charArrayOf('\u2026', '\u2025')

  /**
   * Returns [text], the characters of an ellipsized text, without the one space or tab directly
   * before each ellipsis. Line breaks and further spaces are kept and compared: only the single
   * space at a cut is a detail of the toolkit.
   *
   * Whether a toolkit keeps a space before the ellipsis where it cuts a line after that space is a
   * detail of how it measures the cut, like the end of the ellipsis (docs/diff.md, "Ellipsized
   * text"): a `TextView` that shows "some text you have…" and a Compose `Text` that shows "some
   * text you have …" at the same width keep the same characters. The characters kept and the place
   * of the ellipsis are still compared.
   */
  private fun comparedEllipsized(text: String): String {
    val removed = spaceBeforeEllipsis(text)
    if (removed.isEmpty()) return text
    val compared = StringBuilder(text.length - removed.size)
    for ((index, char) in text.withIndex()) {
      if (index !in removed) compared.append(char)
    }
    return compared.toString()
  }

  /**
   * The offsets of the spaces or tabs of [text] that come directly before an ellipsis, one each.
   */
  private fun spaceBeforeEllipsis(text: String): Set<Int> {
    val removed = HashSet<Int>()
    for ((index, char) in text.withIndex()) {
      if (char !in ELLIPSES || index == 0) continue
      val before = text[index - 1]
      if (before == ' ' || before == '\t') removed += index - 1
    }
    return removed
  }

  /** Compares two aspects for which [content] is not `null`, within [tolerances]. */
  fun compare(legacy: Aspect, migrated: Aspect, tolerances: Tolerances): Finding {
    // What the legacy aspect declares unobservable is, for the diff, a dimension it does not have.
    // A migrated text cut by its clip has no position either: it is compared on its characters.
    val declared = unobservable(legacy) + clippedGeometry(migrated)
    val mixed = mixesStyles(legacy) || mixesStyles(migrated)
    val legacyDimensions =
      dimensions(legacy).filterKeys {
        (it.declaredAs == null || it.declaredAs !in declared) && !(mixed && it.isStyle)
      }
    // An opacity that capture cannot read is not compared, on either side (TextAspect.opacity).
    val migratedDimensions =
      dimensions(migrated).filterKeys {
        !(mixed && it.isStyle) &&
          !(it == Dimension.OPACITY && TextDimension.OPACITY in unobservable(migrated))
      }
    val checks = ArrayList<Check>()
    val comparedAxes = HashSet<Axis>()
    for (dimension in Dimension.entries) {
      val inLegacy = dimension in legacyDimensions
      val inMigrated = dimension in migratedDimensions
      if (!inLegacy && !inMigrated) continue
      if (dimension.onlyWhenBothHaveIt && !(inLegacy && inMigrated)) continue
      val legacyValue = legacyDimensions[dimension]
      val migratedValue = migratedDimensions[dimension]
      val verdict =
        when {
          !inLegacy -> Verdict.UNOBSERVABLE
          legacyValue == null || migratedValue == null -> Verdict.UNVERIFIED
          dimension.same(legacyValue, migratedValue, tolerances, legacy.bounds) -> Verdict.MATCHED
          else -> Verdict.UNMATCHED
        }
      checks +=
        Check(
          dimension.label,
          verdict,
          legacyValue?.toString(),
          migratedValue?.toString(),
          dimension.category,
        )
      val axis = dimension.axis
      if (axis != null && (verdict == Verdict.MATCHED || verdict == Verdict.UNMATCHED)) {
        comparedAxes += axis
      }
    }
    val legacyRuns = styleRuns(legacy)
    val migratedRuns = styleRuns(migrated)
    when {
      mixed && legacyRuns.isNotEmpty() && migratedRuns.isNotEmpty() -> {
        checks += compareRuns(legacyRuns, migratedRuns, tolerances)
      }
      mixed -> {
        checks += Check(STYLE_NOT_COMPARED, Verdict.UNOBSERVABLE, null, null, Category.STYLE)
      }
    }
    for (axis in Axis.entries) {
      if (axis !in comparedAxes) {
        // A declared first baseline means that capture observes no vertical position by design;
        // this is meant for the collapsed TextInputLayout label (TextInputLayoutLabelCapture).
        // A text cut by its clip declares both ends (TextAspect.clipped).
        val verdict =
          when {
            axis == Axis.VERTICAL && TextDimension.FIRST_BASELINE in declared ->
              Verdict.UNOBSERVABLE
            axis == Axis.HORIZONTAL &&
              TextDimension.LEFT in declared &&
              TextDimension.RIGHT in declared -> Verdict.UNOBSERVABLE
            else -> Verdict.UNVERIFIED
          }
        checks += Check(axis.notCompared, verdict, null, null, axis.category)
      }
    }
    return Finding(legacy, migrated, checks)
  }

  /**
   * The style runs of [aspect] for [compareRuns]: its [TextAspect.styleRuns] when non-empty, or one
   * run over all its characters when it has a single style (and, for a [TextAspect], declares no
   * style dimension unobservable). Empty when it has neither (a text whose spans capture could not
   * read, or a [TextContentAspect]) or when a single-style [TextAspect] declares a style dimension
   * unobservable: the runs of a text that has a style are never empty, even for an empty text.
   */
  private fun styleRuns(aspect: Aspect): List<TextStyleRun> =
    when (aspect) {
      is TextAspect -> {
        val style = aspect.style
        when {
          aspect.styleRuns.isNotEmpty() ->
            if (aspect.ellipsized) comparedRuns(aspect.text, aspect.styleRuns) else aspect.styleRuns
          style == null || aspect.unobservable.any { it in TextDimension.STYLE } -> emptyList()
          else ->
            listOf(
              TextStyleRun(
                0,
                checkNotNull(content(aspect)) { "$aspect shows no text" }.length,
                style,
              )
            )
        }
      }
      is HintAspect ->
        aspect.style?.let { listOf(TextStyleRun(0, aspect.hint.length, it)) }.orEmpty()
      else -> emptyList()
    }

  /**
   * The [runs] of the ellipsized [text] over the characters that the diff compares
   * ([comparedEllipsized]): each offset moves back by the whitespace removed before it. A run
   * starts at a character that is not whitespace ([TextStyleRun.normalize]), so no run becomes
   * empty.
   */
  private fun comparedRuns(text: String, runs: List<TextStyleRun>): List<TextStyleRun> {
    val removed = spaceBeforeEllipsis(text)
    if (removed.isEmpty()) return runs
    val offset = { at: Int -> at - removed.count { it < at } }
    return runs.map { TextStyleRun(offset(it.start), offset(it.end), it.style) }
  }

  /**
   * Compares the style runs of two texts of which at least one mixes styles, in place of the four
   * style checks: [STYLE_RUNS], whether the runs cover the same characters, and, when they do, one
   * check per style property ([RUN_COLOR], [RUN_FONT_SIZE], [RUN_FONT_WEIGHT], [RUN_ITALIC]) over
   * all runs. A property is unmatched if it differs in a run (the check shows the first such run),
   * and unverified if a side dropped it in a run.
   */
  private fun compareRuns(
    legacy: List<TextStyleRun>,
    migrated: List<TextStyleRun>,
    tolerances: Tolerances,
  ): List<Check> {
    val legacyRanges = ranges(legacy)
    val migratedRanges = ranges(migrated)
    if (legacyRanges != migratedRanges) {
      return listOf(
        Check(STYLE_RUNS, Verdict.UNMATCHED, legacyRanges, migratedRanges, Category.STYLE)
      )
    }
    val checks =
      arrayListOf(Check(STYLE_RUNS, Verdict.MATCHED, legacyRanges, migratedRanges, Category.STYLE))
    checks += compareRunProperty(RUN_COLOR, legacy, migrated) { it.color }
    val sameSize = { a: Any, b: Any -> abs((a as Float) - (b as Float)) <= tolerances.fontSize(a) }
    checks += compareRunProperty(RUN_FONT_SIZE, legacy, migrated, sameSize) { it.fontSize }
    checks += compareRunProperty(RUN_FONT_WEIGHT, legacy, migrated) { it.fontWeight }
    checks += compareRunProperty(RUN_ITALIC, legacy, migrated) { it.italic }
    return checks
  }

  /** The character ranges of [runs], for example `[0, 5) [5, 11)`. */
  private fun ranges(runs: List<TextStyleRun>): String =
    runs.joinToString(" ") { "[${it.start}, ${it.end})" }

  /** Compares [property] of the paired runs of [legacy] and [migrated]; see [compareRuns]. */
  private fun compareRunProperty(
    label: String,
    legacy: List<TextStyleRun>,
    migrated: List<TextStyleRun>,
    same: (Any, Any) -> Boolean = { a, b -> a == b },
    property: (TextStyle) -> Any?,
  ): Check {
    var unverified = false
    for ((index, legacyRun) in legacy.withIndex()) {
      val legacyValue = property(legacyRun.style)
      val migratedValue = property(migrated[index].style)
      if (legacyValue == null || migratedValue == null) {
        unverified = true
        continue
      }
      if (!same(legacyValue, migratedValue)) {
        val range = "[${legacyRun.start}, ${legacyRun.end})"
        return Check(
          label,
          Verdict.UNMATCHED,
          "$range $legacyValue",
          "$range $migratedValue",
          Category.STYLE,
        )
      }
    }
    return Check(
      label,
      if (unverified) Verdict.UNVERIFIED else Verdict.MATCHED,
      legacy.joinToString(" ") { property(it.style).toString() },
      migrated.joinToString(" ") { property(it.style).toString() },
      Category.STYLE,
    )
  }

  /**
   * Whether [aspect] is a text whose capture gives no style because spans draw parts of it in
   * another style, as opposed to a text whose style dimensions are declared unobservable.
   */
  private fun mixesStyles(aspect: Aspect): Boolean =
    when (aspect) {
      is TextAspect ->
        aspect.style == null && aspect.unobservable.none { it in TextDimension.STYLE }
      is HintAspect -> aspect.style == null
      else -> false
    }

  /**
   * What a finding must have compared to match: the characters and a position on each axis. Each
   * axis names the check that a finding gets when none of its dimensions was compared.
   */
  private enum class Axis(val notCompared: String, val category: Category) {
    TEXT("text not compared", Category.COMPONENT),
    HORIZONTAL("no horizontal position compared", Category.STYLE),
    VERTICAL("no vertical position compared", Category.STYLE),
  }

  /**
   * A dimension of text, in report order, with how two observed values are compared, given the
   * tolerances and the bounds of the legacy aspect, whose size the tolerances may depend on.
   *
   * @property declaredAs how capture names the dimension when it declares it unobservable; the
   *   characters are always observed.
   * @property axis the axis whose position the dimension gives, if any.
   * @property onlyWhenBothHaveIt whether the dimension is compared only when both kinds of the pair
   *   have it, and not listed otherwise.
   */
  private enum class Dimension(
    val label: String,
    val same: (Any, Any, Tolerances, PxRect) -> Boolean,
    val declaredAs: TextDimension?,
    val axis: Axis? = null,
    val onlyWhenBothHaveIt: Boolean = false,
  ) {
    TEXT("text", ::equal, null, Axis.TEXT),
    LINE_COUNT("line count", ::equal, TextDimension.LINE_COUNT),
    LEFT("left", ::sameHorizontalPosition, TextDimension.LEFT, Axis.HORIZONTAL),
    RIGHT("right", ::sameHorizontalPosition, TextDimension.RIGHT, Axis.HORIZONTAL),
    LINE_TOP(
      "line top",
      ::sameVerticalPosition,
      TextDimension.LINE_TOP,
      Axis.VERTICAL,
      onlyWhenBothHaveIt = true,
    ),
    FIRST_BASELINE(
      "first baseline",
      ::sameVerticalPosition,
      TextDimension.FIRST_BASELINE,
      Axis.VERTICAL,
    ),
    LAST_BASELINE(
      "last baseline",
      ::sameVerticalPosition,
      TextDimension.LAST_BASELINE,
      Axis.VERTICAL,
    ),
    COLOR("color", ::equal, TextDimension.COLOR),
    FONT_SIZE("font size", ::sameFontSize, TextDimension.FONT_SIZE),
    FONT_WEIGHT("font weight", ::equal, TextDimension.FONT_WEIGHT),
    ITALIC("italic", ::equal, TextDimension.ITALIC),
    OPACITY("opacity", ::sameOpacity, TextDimension.OPACITY, onlyWhenBothHaveIt = true);

    /** What the dimension's check is about: the characters are a component, the rest style. */
    val category: Category
      get() = if (this == TEXT) Category.COMPONENT else Category.STYLE

    /** Whether the dimension is one of the style ([TextDimension.STYLE]). */
    val isStyle: Boolean
      get() = declaredAs != null && declaredAs in TextDimension.STYLE
  }

  /** The geometry that [aspect] declares when it is a text cut by its clip, else nothing. */
  private fun clippedGeometry(aspect: Aspect): Set<TextDimension> =
    if (aspect is TextAspect && aspect.clipped) TextAspect.CLIPPED_GEOMETRY else emptySet()

  /** Returns the dimensions that capture declared unobservable for [aspect]. */
  private fun unobservable(aspect: Aspect): Set<TextDimension> =
    when (aspect) {
      is TextAspect -> aspect.unobservable
      is TextContentAspect -> aspect.unobservable
      else -> emptySet()
    }

  /**
   * Returns the dimensions that [aspect] has by the design of its kind, each with its value or
   * `null` if capture did not observe it.
   */
  private fun dimensions(aspect: Aspect): Map<Dimension, Any?> =
    when (aspect) {
      is TextAspect ->
        lines(
          Characters(aspect.text, checkNotNull(content(aspect)) { "$aspect shows no text" }),
          aspect.lineCount,
          aspect.bounds,
          aspect.firstBaseline,
          aspect.lastBaseline,
          aspect.style,
        ) + (Dimension.OPACITY to aspect.opacity)
      is HintAspect ->
        lines(
          Characters(aspect.hint, aspect.hint),
          aspect.lineCount,
          aspect.bounds,
          aspect.firstBaseline,
          aspect.lastBaseline,
          aspect.style,
        )
      is TextContentAspect -> {
        val map = LinkedHashMap<Dimension, Any?>()
        map[Dimension.TEXT] = Characters(aspect.text, aspect.text)
        // A centered text has no aligned edge: its ends depend on its width.
        if (aspect.alignedEdge != null) {
          map[if (aspect.alignedRight) Dimension.RIGHT else Dimension.LEFT] = aspect.alignedEdge
        }
        map[Dimension.LINE_TOP] = aspect.lineTop
        map[Dimension.FIRST_BASELINE] =
          measured(aspect.firstBaseline, aspect.firstBaselinePrecisionPx)
        map[Dimension.FONT_SIZE] = measured(aspect.fontSize, aspect.fontSizePrecisionPx)
        map
      }
      else -> throw IllegalArgumentException("Not an aspect that shows text: ${aspect.nodeId}")
    }

  /** The dimensions of text whose lines are fully known ([TextAspect.bounds] spans the lines). */
  private fun lines(
    text: Characters,
    lineCount: Int,
    bounds: PxRect,
    firstBaseline: Float,
    lastBaseline: Float,
    style: TextStyle?,
  ): Map<Dimension, Any?> =
    mapOf(
      Dimension.TEXT to text,
      Dimension.LINE_COUNT to lineCount,
      Dimension.LEFT to bounds.left,
      Dimension.RIGHT to bounds.right,
      Dimension.FIRST_BASELINE to firstBaseline,
      Dimension.LAST_BASELINE to lastBaseline,
      Dimension.COLOR to style?.color,
      Dimension.FONT_SIZE to style?.fontSize,
      Dimension.FONT_WEIGHT to style?.fontWeight,
      Dimension.ITALIC to style?.italic,
    )

  /**
   * The characters of a text: equal to other characters when the diff compares them as equal
   * ([compared], from [content]), and reported as captured ([shown]).
   */
  private class Characters(val shown: String, val compared: String) {
    override fun equals(other: Any?) = other is Characters && other.compared == compared

    override fun hashCode() = compared.hashCode()

    override fun toString() = shown
  }

  @Suppress("UNUSED_PARAMETER") // Every dimension takes the tolerances and the legacy bounds.
  private fun equal(a: Any, b: Any, tolerances: Tolerances, legacy: PxRect): Boolean = a == b

  /**
   * Whether two opacities draw the same: a pixel's alpha has 256 levels, so opacities that round to
   * the same level are drawn alike (docs/diff.md, "Opacity").
   */
  @Suppress("UNUSED_PARAMETER") // Every dimension takes the tolerances and the legacy bounds.
  private fun sameOpacity(a: Any, b: Any, tolerances: Tolerances, legacy: PxRect): Boolean =
    sameAlphaLevel(a as Float, b as Float)

  private const val MAX_ALPHA_LEVEL = 255f

  /**
   * Whether opacities [a] and [b] draw with the same of the 256 alpha levels of a pixel; texts and
   * images compare opacity by this rule (docs/diff.md).
   */
  internal fun sameAlphaLevel(a: Float, b: Float): Boolean =
    (a * MAX_ALPHA_LEVEL).roundToInt() == (b * MAX_ALPHA_LEVEL).roundToInt()

  private fun sameHorizontalPosition(a: Any, b: Any, tolerances: Tolerances, legacy: PxRect) =
    within(a, b, tolerances.position(legacy.width))

  private fun sameVerticalPosition(a: Any, b: Any, tolerances: Tolerances, legacy: PxRect) =
    within(a, b, tolerances.position(legacy.height))

  @Suppress("UNUSED_PARAMETER") // The font size tolerance depends on the legacy size, not bounds.
  private fun sameFontSize(a: Any, b: Any, tolerances: Tolerances, legacy: PxRect) =
    within(a, b, tolerances.fontSize(valueOf(a)))

  /** Whether [a] and [b] differ by at most [tolerance] plus the precision of each. */
  private fun within(a: Any, b: Any, tolerance: Float): Boolean =
    abs(valueOf(a) - valueOf(b)) <= tolerance + precisionOf(a) + precisionOf(b)

  /**
   * A value in pixels that capture measured from the drawn pixels, with the precision it declared:
   * the drawn value is within [precisionPx] of [value].
   */
  private data class Measured(val value: Float, val precisionPx: Float) {
    override fun toString() = "$value (measured, precision $precisionPx px)"
  }

  /** [value] as a dimension value: a [Measured] when its precision is not 0. */
  private fun measured(value: Float?, precisionPx: Float): Any? =
    when {
      value == null -> null
      precisionPx > 0f -> Measured(value, precisionPx)
      else -> value
    }

  private fun valueOf(v: Any): Float = if (v is Measured) v.value else v as Float

  private fun precisionOf(v: Any): Float = if (v is Measured) v.precisionPx else 0f
}
