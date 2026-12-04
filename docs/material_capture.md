# Material capture

How the oracle captures what Material Components draw on the canvas, which the
general View capture cannot see (see
[Canvas-drawn content](limitation.md#canvas-drawn-content)). Each supported
entry point follows [overview.md R6]: its content comes from the widget's typed
public API, and where it is drawn comes from a formula over public values that
an experiment checks against the drawn pixels. The adapters never redraw or
change a widget; what no public value reveals, such as the baseline of the
collapsed label of a filled-box `TextInputLayout`, is declared unobservable
(see [Collapsed label in the filled box](#collapsed-label-in-the-filled-box)).
For images, an adapter only names the drawables that a widget draws itself, and
the general image capture observes them (see [Chip icons](#chip-icons) and
[Switch drawables](#switch-drawables)).

The adapters are in `capture/view/material`. Pass `MaterialAdapters.ALL` to
`ViewCapture.capture`; without it, Material's canvas-drawn text, `Chip` icons,
and `MaterialSwitch` drawables are not captured, and a `TextInputEditText`
reports the label as its hint.

## Entry points

The [Material inventory](limitation.md#experiment-material-inventory) found six
public entry points that draw text on the canvas.

| Entry point                                                   | Status    |
| :------------------------------------------------------------ | :-------- |
| `TextInputLayout` label (including the exposed dropdown menu) | supported |
| `CollapsingToolbarLayout` title and subtitle                  | not yet   |
| `BadgeDrawable`                                               | not yet   |
| `Slider` and `RangeSlider` value labels                       | not yet   |
| Standalone `ChipDrawable`                                     | not yet   |

The remaining entry points are listed in
[TODO](TODO.md#support-widely-used-libraries-that-draw-on-the-canvas).

## TextInputLayout label

### What is captured

A `TextInputLayout` draws its floating label (the hint) itself and clears the
field's own hint. `TextInputLayoutLabelCapture` reads the label from
`TextInputLayout.getHint()`, which is `null` when the hint is disabled.

The label is in one of two states, and which one is fully decided by public
state:

*   **Collapsed** (above the field) when the field has text, when
    `isExpandedHintEnabled()` is false, or when the layout is enabled and the
    field has focus. A disabled field with focus keeps the label expanded.
*   **Expanded** (inside the field) otherwise.

While the label animates between the two, it is in between; the capture assumes
that animations have finished.

| State     | Aspect              | Reported geometry                                                                         |
| :-------- | :------------------ | :---------------------------------------------------------------------------------------- |
| Expanded  | `TextAspect`        | everything: line count, horizontal extent, first and last baselines                       |
| Collapsed | `TextContentAspect` | aligned edge, top of the line; baseline and font size declared unobservable in every mode |

A scale of the layout or of an ancestor is supported (see
[Scale and translation](#scale-and-translation)). The label is reported as
unverified when the layout or an ancestor is rotated, skewed, or mirrored, and
when the field (or a View between it and the layout) is scaled or rotated.

The expanded label's style has its font size and, when public values give it,
its color; its weight and slant are declared unobservable
(`TextAspect.unobservable`), so the diff lists them and matches the label on
the rest ([Diff](diff.md#verdicts)). See
[Style of the expanded label](#style-of-the-expanded-label). A text with
spans, whose style is `null`, declares nothing; its style is not compared at
all (see [Text with spans](diff.md#text-with-spans)).

### Formulas

All values are public. "Field" is the `EditText` of the layout. Positions are
in the layout's own pixels: the field's position relative to the layout,
including translations and scroll offsets between them, before the layout and
its ancestors transform anything.

**Direction.** The label reads right to left when its first strong character is
right to left, whatever the layout direction: a Latin label in a right-to-left
layout starts on the left, and a Hebrew label in a left-to-right layout starts
on the right. The layout direction only decides labels without strong
characters. The label is aligned to the side that the field's horizontal
gravity names for the label's own direction (`START` is the right side for a
Hebrew label).

**Expanded label.**

*   Paint: the field's text size, typeface, and letter spacing;
    `TextInputLayout.getTypeface()` replaces the typeface when set.
*   Lines: laid out across the field's content width (between the compound
    paddings), up to `getHintMaxLines()` lines, ellipsized at the end, without
    font padding.
*   Vertical band:

    *   Filled box with a single-line field (`minLines <= 1`): a band as tall as
        the label (its ascent for a single-line hint, its full line height times
        the line count otherwise), centered on the whole field.
    *   Otherwise: the field's content area between the compound paddings,
        raised by half an ascent in the no-box mode with a multi-line hint.
*   Inside the band, gravity `TOP` puts the top of the first line at the top of
    the band, `BOTTOM` puts the last baseline at the bottom of the band, and
    anything else centers the lines.

**Collapsed label.**

*   Edges:

    *   Outlined box: the field's edges inside its padding, not its compound
        padding, so the label starts over the outline even with a start icon.
    *   Filled box and no box: the field's edges inside its compound padding,
        except that the edge on the layout's start side is where the prefix
        text starts when there is a prefix, and the edge on the layout's end
        side is where the suffix text ends when there is a suffix.
*   Top of the line: the field's top plus `getBoxCollapsedPaddingTop()` in the
    filled box; the layout's top inside its padding otherwise. The filled and
    outlined boxes place the line from the field's top, so it follows a
    translation of the field; the no-box mode places it from the layout's
    padding, so it does not.
*   Baseline: not reported, in any mode (see
    [Collapsed label in the filled box](#collapsed-label-in-the-filled-box)).
    In the outlined and no-box modes the layout moves the field down by the
    label's ascent, which would give it, but its vertical position is a style
    detail that the oracle does not check.

#### Scale and translation

The layout computes where the label goes in its own pixels, from the
rectangles of the field and of the prefix and suffix, and draws the label on
its own canvas. The formulas above are therefore computed in the layout's own
pixels, and the results are mapped to the window through the layout's
transformation (`ViewToWindow`), which includes the scales of the layout and
of its ancestors. The font size used for the top of the expanded label's
bounds is multiplied by the vertical scale.

### Experiment: label geometry

#### Research question

Can public values tell, in every case, where the label is drawn, in both
states and in the three box modes? Where they cannot, which dimension has to be
dropped?

#### Design

`TextInputLayoutLabelExperimentTest` renders one `TextInputLayout` alone on a
white window, with the label in pure red and everything else in other colors,
and finds the red pixels in a hardware rendering (`PixelCopy`). It captures the
screen with `MaterialAdapters.ALL` and checks the reported label against the
ink:

*   Edges: within 4 px, or 0.12 times the text size for large text (the space
    beside the first and last letters).
*   Baselines: within 2 px of the bottom of the ink (the hints have no letters
    with descenders).
*   Top of the collapsed line: the ink starts at most half the ink height below
    it.
*   A baseline is reported exactly when the formulas above say so.

The field is created with the layout's context, as inflation does, so that it
carries the layout's theme overlay. Each case runs in the filled, outlined, and
no-box modes, expanded and collapsed (dense styles set their own mode; the
dropdown is not allowed without a box). The screen is xhdpi.

Cases:

*   Direction: right-to-left layout with a Latin hint, the reverse
    (left-to-right layout with a Hebrew hint), and right-to-left layout with a
    Hebrew hint (the other cases use a left-to-right layout with a Latin hint).
*   Icons and affixes: start icon (also right to left), password toggle, custom
    end icon, prefix, prefix with a start icon, suffix (also right to left).
*   Styles: dense filled, dense outlined, large hint text appearance
    (`TextAppearance.Material3.HeadlineSmall`), `boxCollapsedPaddingTop` of 20
    px, layout padding of 30 px, font scale 1.5.
*   Hint: long hint ellipsized, long hint with `hintMaxLines` 2 (also at font
    scale 1.5), hint set on the field instead of the layout.
*   Field: text size 24sp, serif typeface, layout typeface serif, padding top 40
    px, no font padding, height 300 px, gravity top, bottom, end, and center,
    multi-line field (`minLines` 3).
*   State: helper text, counter, error, disabled, collapsed by focus instead of
    text, expanded hint disabled, placeholder, hint animation disabled.
*   Context: scrolled in a `ScrollView`, exposed dropdown menu.
*   Scale and translation (`scaledOrTranslated_reportsTheDrawnLabel`):
    ancestor scaled by 0.75, 1.5, and 1.25 x 0.8; layout scaled by 0.75 and
    1.5, also with a prefix and in a right-to-left layout with a Hebrew hint;
    ancestor scaled by 1.5 with `hintMaxLines` 2 and when scrolled; field
    translated by 30, 12 px. Tolerances grow with the scale. A field scaled by
    1.5 is reported as unverified (`scaledField_isUnverified`).

#### Results

Every case matches in every mode and state with the formulas above. The
candidates that the experiment rejected:

| Candidate                                                                    | Fails in                                                                                     | By              |
| :--------------------------------------------------------------------------- | :------------------------------------------------------------------------------------------- | :-------------- |
| Center the expanded label on the content area in the filled box too          | dense filled; font scale 1.5                                                                 | 17 px           |
| Center the expanded label on the whole field in every mode                   | outlined and no box with extra top padding                                                   | 3 px            |
| Same vertical rule for every gravity in the filled box as in the other modes | filled with gravity top or bottom                                                            | 4 px            |
| Single-line rule for a multi-line hint                                       | `hintMaxLines` 2                                                                             | 18-27 px        |
| Align by the layout direction                                                | Latin hint in a right-to-left layout and the reverse (Hebrew hint in a left-to-right layout) | the whole width |
| Draw without the field's letter spacing                                      | Hebrew hint (8 letters)                                                                      | 8 px            |
| Take `Layout.getLineRight` of an ellipsized line                             | long hint                                                                                    | 26 px           |
| Collapsed edge at the compound padding in the outlined box                   | outlined with a start icon                                                                   | 70 px           |
| Collapsed edge at the compound padding with a prefix                         | prefix                                                                                       | 21 px           |
| Collapsed baseline from the field's translated top                           | field translated; outlined and no box                                                        | 12 px           |
| Collapsed line top at the layout padding in the outlined box                 | field translated; outlined                                                                   | 12 px           |

Two things cannot be computed from public values:

*   **The collapsed label's size.** It comes from the hint text appearance,
    which has no public getter. With a large text appearance the label is twice
    as tall (36 px of ink instead of 18 px) while every public value stays the
    same. In the filled box the field does not move either: the label only
    overlaps the area above the input text, and neither the field's position
    nor its paddings change. The size and the baseline are declared
    unobservable (see
    [Collapsed label in the filled box](#collapsed-label-in-the-filled-box)).
*   **A typeface or letter spacing changed after the field is added.** The
    layout copies both when the field is added and does not follow later
    changes. The capture uses the field's current values, so after a change the
    expanded label's width is off (19 percent for a change from the default
    typeface to serif) while its position and baseline stay right.
    `fieldTypefaceChangedAfterAttach_onlyTheWidthIsOff` records this. Inflation
    sets the field's attributes, including a password input type, which
    switches to a monospace typeface, before the field is added, so this only
    happens when code changes them later.

### Style of the expanded label

The layout draws the label with a paint of its own. Reading
`TextInputLayout` and its helper `CollapsingTextHelper` gives which public
values decide that paint, and `TextInputLayoutExpandedLabelStyleTest` checks
them against the drawn pixels:

*   **Font size:** the field's text size, scaled with the layout. The layout
    sets it when the field is added and again on each layout, so a later
    change of the field's size is followed. The hint text appearance sizes
    only the collapsed label.
*   **Color**, picked from the layout's state in this order:

    *   Disabled: the color of `getDefaultHintTextColor()` for a disabled state.
    *   An error shown (`getError()` is not empty):
        `getErrorCurrentTextColors()`. The layout reads the error colors for
        its own state and the getter for the error text's state; they agree
        while the label is expanded and the layout is enabled, since the
        field then has no focus.
    *   Otherwise: the color of `getDefaultHintTextColor()` for the layout's
        drawable state. Focus changes only the collapsed label's color.
*   **Weight and slant** are not reported. The layout copies the field's
    typeface when the field is added and does not follow a later change (see
    [Formulas](#formulas)); no public value gives the copy, so the field's
    current typeface can have another weight or slant than the one drawn.

The color is declared unobservable instead of reported when:

*   The layout is disabled and its hint colors have no color for a disabled
    state: the layout then uses a disabled color of its own, which has no
    public getter. The capture asks the list for the state with two different
    defaults; when the answers differ, the list has no such color.
*   There are no default hint colors: the layout keeps colors that no public
    value gives.
*   The counter counts the field's text as longer than its maximum: the label
    takes the counter's colors, which have no public getter. An empty field
    goes over the maximum only with a custom length counter; the layout counts
    again only when the text changes, so a counter set after the last change
    is not followed.

Measured with the label drawn twice (with its text and with one space, which
draws nothing) on Robolectric at xhdpi, in the Material 3 light theme:

| Scene                                | Reported         | Drawn            |
| :----------------------------------- | :--------------- | :--------------- |
| Filled, outlined, no box; red hint   | 32 px, #FF0000   | the same         |
| Theme hint color                     | #49454F          | #49454F          |
| Hint text appearance HeadlineSmall   | 32 px            | 32 px            |
| Hint colors with states, enabled     | blue             | blue             |
| Hint color #80FF0000                 | #80FF0000        | #FF7F7F on white |
| Field 24 sp, before or after adding  | 48 px            | 48 px            |
| Disabled, theme hint color           | #611D1B20        | within 1 step    |
| Disabled, hint colors with states    | green            | green            |
| Disabled, no disabled color in list  | unobservable     | #A9A8AA          |
| Error shown, theme or custom color   | #B3261E, magenta | the same         |
| Counter over its maximum             | unobservable     | counter's color  |

The size is checked by comparing the label's ink with the label drawn at the
reported size, one pixel smaller, and one pixel larger, in the field's
typeface: the reported size is the closest. In the experiment, the pixels in
one mask and not in the other were 108 to 286 at the reported size and 428
to 944 at one pixel off. A typeface set on the field after it was added is
not drawn: with the field set to bold, the ink is closer to the regular
weight (140 pixels off) than to bold (253), which is why the weight is
declared rather than taken from the field. Measuring the weight from the ink
is in the [TODO](TODO.md).

Not checked: the API 31 font weight adjustment, which the layout applies to
the copied typeface, and a shadow set through a text appearance.

### Collapsed label in the filled box

In the filled box the field does not move for the collapsed label, so no public
value gives the label's baseline, and the hint text appearance that gives its
size has no public getter in any mode. The capture declares both unobservable
(`TextContentAspect.unobservable`) in every box mode, also where the outlined
and no-box layouts would reveal the baseline, and does not redraw the layout
to measure them. The diff then compares the
label on its characters and its aligned edge; its missing vertical position is
`UNOBSERVABLE` rather than `UNVERIFIED` (see
[A text needs its position](diff.md#verdicts)).

The exact vertical position and size of a collapsed label are style details
that the oracle does not check (see [overview.md R2]), and measuring them from
the ink needed redrawing the widget with its hint colors changed, which was the
most fragile code of the oracle and failed whenever an error or an overflowing
counter colored the label. What the label says, and the field's text, hint,
error, helper text, enabled state, and presence, are still compared: a label
with other text, a missing or other error or helper text, other input, and a
disabled field are `UNMATCHED` (`FilledLabelEndToEndTest`,
`TextInputLayoutLargeScaleExperimentTest`). A collapsed label drawn larger or
lower is not reported.

### Other TextInputLayout styles

`TextInputLayoutStylesEndToEndTest` runs other styles against the Compose
field a developer would write for each, at xhdpi and mdpi, without moving
either screen. M2 and M3 below are Material Design 2 and Material Design 3,
the two versions of Google's Material Design guidelines, which differ in
shapes, colors, type sizes, and spacing. Both toolkits implement each version
separately: on Views, Material Components with a `Theme.MaterialComponents`
theme draws M2 and with a `Theme.Material3` theme draws M3; in Compose, the
`androidx.compose.material` library draws M2 and
`androidx.compose.material3` draws M3. An app migrated from one View theme is
expected to use the Compose library of the same version.

*   **M2:** the filled and outlined layouts of a `Theme.MaterialComponents`
    theme against the Compose M2 `TextField` and `OutlinedTextField`
    (`androidx.compose.material`).
*   **M3 dense:** `Widget.Material3.TextInputLayout.FilledBox.Dense` and
    `OutlinedBox.Dense` against a `BasicTextField` decorated by
    `TextFieldDefaults.decorator` or
    `OutlinedTextFieldDefaults.decorator`. The dense styles differ from the
    default ones only in the field's vertical padding (Material
    `textfield/res/values/styles.xml`, lines 181-203): filled 24 dp and 8 dp
    instead of 24 dp and 10 dp, a 54 dp field; outlined 13 dp and 13 dp
    instead of 17 dp and 17 dp. The Compose paddings change by the same
    amounts: filled bottom 6 dp instead of 8 dp, outlined top and bottom 12 dp
    instead of 16 dp. The outlined field also gets the top padding that
    `OutlinedTextField` adds for its label (half the label's line height);
    without it, the collapsed label is cut off at the top of the window, and
    the oracle reports it 7 dp off at xhdpi.

Each scene has an empty field or a field with text, and the probe flips it, so
every style is checked with its label expanded and collapsed. The label is red,
and each state checks the label's ink offset, that the captured baseline offset
follows it within 1 px where the label's capture gives a baseline (not for a
collapsed label), and the unmatched dimensions; the field's text is checked
against its own red ink in scenes with a blue label. A mutant per style draws
the Compose label 6 dp lower. The collapsed label has no baseline to compare
(see
[Collapsed label in the filled box](#collapsed-label-in-the-filled-box)), so
the mutant is unmatched on the expanded label: in state A for M2 filled (M2
places its collapsed label by its baseline, which an offset does not move),
in the probed state for the other styles.

"Default" is the Compose field a developer writes first (see above); "Tuned"
is the field of the tuned tests (see
[Tuned Compose fields](#tuned-compose-fields)). "M3 filled" and "M3 outlined"
are the default Material 3 pairs, for comparison. The table reads as follows:

*   **Values:** the offset, migrated minus legacy, in pixels, from the ink,
    with the captured baseline offset in parentheses (`(-)` on `col` rows, since
    the collapsed label has no captured baseline). Positive means that Compose
    draws lower.
*   **Second column:** `exp` is the expanded label, `col` the collapsed label,
    and `txt` the field's text.
*   **Column headers:** `xh` is xhdpi and `md` is mdpi.
*   **Star (`*`):** the oracle reports the dimension as unmatched. A value
    without a star is matched.

| Pair              |     | Default xh | Default md | Tuned xh   | Tuned md   |
| :---------------- | :-- | :--------- | :--------- | :--------- | :--------- |
| M2 filled         | exp | +3 (+2)    | 0 (+0.5)   | +1 (0)     | -1 (-0.5)  |
| M2 filled         | col | -2 (-)     | -1 (-)     | 0 (-)      | 0 (-)      |
| M2 filled         | txt | -3 (-3)*   | -2 (-2)    | -1 (-1)    | -1 (-1)    |
| M2 outlined       | exp | +7 (+6)*   | +2 (+2.5)* | +1 (0)     | -1 (-0.5)  |
| M2 outlined       | col | +2 (-)     | +1 (-)     | +2 (-)     | +1 (-)     |
| M2 outlined       | txt | +4 (+4)*   | +2 (+2)    | 0 (0)      | 0 (0)      |
| M3 filled dense   | exp | +4 (+4)*   | +1 (+1.5)  | 0 (0)      | -1 (-0.5)  |
| M3 filled dense   | col | -2 (-)     | -1 (-)     | -2 (-)     | -1 (-)     |
| M3 filled dense   | txt | +1 (+1)    | 0 (0)      | +1 (+1)    | 0 (0)      |
| M3 outlined dense | exp | +7 (+6)*   | +2 (+2.5)* | +1 (0)     | -1 (-0.5)  |
| M3 outlined dense | col | +2 (-)     | +1 (-)     | +2 (-)     | +1 (-)     |
| M3 outlined dense | txt | +4 (+4)*   | +2 (+2)    | 0 (0)      | 0 (0)      |
| M3 filled         | exp | +2 (+2)    | 0 (+0.5)   |            |            |
| M3 outlined       | exp | +7 (+6)*   | +2 (+2.5)* |            |            |

Every unmatched row is a difference of the toolkits, which the ink shows:

*   **Outlined (M2, M3 dense, M3 default):** the layout draws its expanded
    label 3 dp higher than Compose, and its text 2 dp higher. Compose draws
    the expanded label on the text's baseline; the layout draws it 1 dp above
    its text. At mdpi the ink offset of the expanded label is 2 px, the
    tolerance, while the capture gives 2.5 px: the layout draws the label at a
    half pixel (38.5 px), and the drawn glyphs fall on whole pixels (39 px).
*   **M2 filled:** the layout draws its text 1.5 dp lower.
*   **M3 filled dense:** the layout centers its expanded label on the field
    (`calculateExpandedTextBounds`), which the dense style makes 2 dp shorter,
    so the label moves 1 dp up. Compose places the expanded label of a
    multi-line field from its top padding, so the shorter field does not move
    it, and the two labels are 2 dp apart.

A layout without a box (`BOX_BACKGROUND_NONE`) has no idiomatic Compose
counterpart: it draws its collapsed label above the field, outside any
container, while it expands the label into the empty field. The closest
field, a Material 3 `TextField` with a transparent container, draws its labels
inside a 56 dp box: 17.5 dp higher expanded and 9 dp lower collapsed at xhdpi.
`TextInputLayoutStylesEndToEndTest` therefore has no scene for this style.

#### Tuned Compose fields

The tuned tests in `TextInputLayoutStylesEndToEndTest` change only the Compose
side, with public APIs, until each style is matched in both states at both
densities, with every ink offset within 2 px:

*   **M2 filled:** `BasicTextField` with `TextFieldDecorationBox` and
    `textFieldWithLabelPadding(top = 21.dp)` instead of 20 dp (the layout's
    collapsed label baseline measures 20.9 dp, and the text follows it), and
    the expanded label 1 dp higher.
*   **M2 outlined:** `OutlinedTextFieldDecorationBox` with
    `outlinedTextFieldPadding(top = 14.dp)` instead of 16 dp (the layout's text
    is 2 dp higher), and the expanded label 1 dp higher (the layout draws it
    1 dp above its text).
*   **M3 filled dense:** the expanded label 2 dp higher (the measured offset).
*   **M3 outlined dense:** `contentPaddingWithoutLabel(top = 10.dp)` instead of
    12 dp (the text is 2 dp higher), and the expanded label 1 dp higher.

The expanded label moves alone. In Material 3 the `TextFieldState` decorators
(`TextFieldDefaults.decorator`, `OutlinedTextFieldDefaults.decorator`) give the
label its expansion progress, `TextFieldLabelScope.labelMinimizedProgress`, so
an offset scaled by one minus the progress moves only the expanded label and
follows the animation. M2 gives no progress: the label reads the field's
emptiness and focus, and its offset jumps when the label starts to move. M2
deprecated its decoration boxes, which are the only M2 API for the content
padding. No style needs a dimension that public APIs cannot reach.

### Decisions

*   **D1. The expanded label is a `TextAspect`.** Its full geometry is
    computed, so the diff compares it like any other text. Its font size and
    color are reported; its weight and slant are declared unobservable, since
    a typeface changed after the field is added is not drawn and no public
    value reveals that change
    ([Style of the expanded label](#style-of-the-expanded-label)).
*   **D2. The collapsed label is a `TextContentAspect`.** It carries the text,
    the aligned edge and the top of the line. The diff compares what is
    reported and reports what is `null` as unverified ([overview.md R2], see
    [Diff](diff.md#dimensions-of-text)). What the kind does not have by this
    decision (the line count, the other end, the last baseline, and the style)
    is unobservable. The capture also declares the font size and the baseline
    unobservable (D3, `TextContentAspect.unobservable`). Unobservable
    dimensions are listed but do not keep the label from matching
    ([Diff](diff.md#verdicts)). A separate
    aspect type, rather than nullable fields on `TextAspect`, keeps the
    full-geometry aspect free of special cases.
*   **D3. The collapsed label has no baseline or size.** No public value
    reveals its size. Reading the theme's default hint text appearance would be
    wrong whenever a style or the app overrides it, and the experiment shows
    that nothing tells when that happens. Its baseline is not revealed in the
    filled box, since the field does not move, and is a style detail in the
    other modes. Both are declared unobservable in every mode rather than
    measured from the pixels (see
    [Collapsed label in the filled box](#collapsed-label-in-the-filled-box)),
    so no text capture redraws a widget.
*   **D4. A dropped dimension does not hide a layout shift.** Every other
    element is still compared in window coordinates. When the migrated label is
    larger in the outlined or no-box mode, the field moves, and the field's own
    aspects differ. Tolerances stay per aspect; there is no allowance for a
    shift shared by many elements. Grouping the failures that share one offset
    into one report is a TODO for the diff.
*   **D5. A scaled layout or ancestor is supported; a scaled field is not.**
    The layout places and draws the label in its own pixels, so its own
    transformation and its ancestors' carry the label like any other content,
    and the experiment confirms it. A scaled field changes the field's
    rectangle that the layout places the label from without scaling the label,
    which the formulas do not model; it is reported as unverified until an
    evaluation task needs it.

## Chip icons

A `Chip` draws its chip icon, its checked icon, and its close icon from the
`ChipDrawable` that is its background, not as compound drawables (it rejects
compound drawables), so the general image capture finds no candidate in it.
`ChipIcons` names the three drawables through the chip's public getters
(`getChipIcon`, `getCheckedIcon`, `getCloseIcon`), as an image candidate
adapter (`ViewCaptureAdapter.imageCandidates`). Whether and where each is drawn
is observed by the image capture's differential drawing (see
[Image capture](image_capture.md#differential-drawing)): no formula is needed,
and nothing about the chip's layout is computed.

`MaterialImageCaptureTest` checks the icons against the red ink of a hardware
rendering: a chip icon, a checked icon of a checked filter chip, and a close
icon are each one image at their ink; a chip icon hidden with
`isChipIconVisible`, and the checked icon of a chip that is not checked, give
no image. The Material 3 close icon is tinted, and the tint is part of the
image. The icon of a `MaterialButton` is a compound drawable and needs no
adapter.

## Switch drawables

A `MaterialSwitch` draws its thumb, thumb icon, track, and track decoration as
layers of the drawables it gives `SwitchCompat`, which is not a framework class,
so the general drawable tier finds none of them. `SwitchDrawables` names the
four through the switch's public getters (`getThumbDrawable`,
`getThumbIconDrawable`, `getTrackDrawable`, `getTrackDecorationDrawable`) as
drawable candidates (`ViewCaptureAdapter.drawableCandidates`). They are
drawables, not images: a switch's glyph is out of scope, and a drawable only
pairs an image of the other screen, such as an `Icon` drawn over a Compose
`Switch` (see [Image capture](image_capture.md#drawable-tier)).
`MaterialImageCaptureTest` checks a red thumb icon against the red ink of a
hardware rendering.

## Hints of fields

The general hint capture reads `TextView.getHint()` (see
[Hints](text_capture.md#hints)). While a `TextInputLayout` provides the label,
`TextInputEditText.getHint()` returns the label, which the field does not draw.
`TextInputLayoutLabelCapture.ownsHint` tells the general capture to skip a
field when the field is the `EditText` of a `TextInputLayout` whose hint is
enabled and the field's `getHint()` equals the layout's `getHint()`.

### Experiment: hints of fields

`TextInputLayoutHintTest` draws the field's own hint in red and the label in
green, so red ink appears exactly when the field draws its hint and green ink
exactly when the layout draws its label. It checks that the capture with
`MaterialAdapters.ALL` reports a hint for the field exactly when there is red
ink, and the label (expanded or collapsed) exactly when there is green ink, so
that no drawn hint is lost or reported twice:

| Case                                     | Red ink | Field hint | Label    |
| :--------------------------------------- | :------ | :--------- | :------- |
| Label set on the layout                  | no      | no         | reported |
| Hint set on the field before it is added | no      | no         | reported |
| Focused field                            | no      | no         | reported |
| Expanded hint disabled, with placeholder | no      | no         | reported |
| Label disabled before the field is added | yes     | reported   | none     |
| Label disabled afterwards                | yes     | reported   | none     |
| Plain `EditText`, hint set afterwards    | yes     | reported   | reported |
| `TextInputEditText`, hint set afterwards | yes     | missed     | reported |

The placeholder is a `TextView` of the layout, so the general text capture
reports it as text.

When the label is enabled, the layout moves the field's hint into the label and
clears the field's own hint; when it is disabled, the layout gives the hint
back. A plain `EditText` reports its own hint, so a hint set on it later is
captured.

The last row is a known gap: a hint set on a `TextInputEditText` after the
layout took over its hint is drawn under the label, but `getHint()` still
returns the label, and no public value tells the two apart. Apps rarely do
this, because the layout's documentation asks for the hint to be set on the
layout. The capture misses that hint (see
[Limitations](limitation.md#hints-hidden-behind-an-overridden-gethint)).

[overview.md R2]: ../overview.md#r2-give-up-any-dimension-that-cannot-reach-995-diff-accuracy
[overview.md R6]: ../overview.md#r6-support-a-library-by-measured-formulas-not-by-redrawing
