# Text capture

This document records what the oracle captures about text, the theory behind
each rule, and the decisions taken. It is updated whenever a review or an
experiment changes one of them. Units and text terms (px, dp, sp, em,
baseline, ink, side bearing) are defined in the [glossary](glossary.md). Every
position, size, and font size measured here is in window pixels, which are the
screen pixels of a capture once `ScreenCapture` has moved the window to its
place on the screen ([glossary: screen pixels](glossary.md#screen-pixels));
scenes are written in dp and run at xhdpi (2 px per dp) unless stated otherwise.

## What is measured

| Aspect             | Captured from                                                                                       | Fields                        |
| :----------------- | :-------------------------------------------------------------------------------------------------- | :---------------------------- |
| `TextAspect`       | The `Layout` and the paint of a `TextView`.                                                         | text, lines, baselines, style |
| `HintAspect`       | The hint a `TextView` draws while its text is empty, placed by a layout rebuilt from public values. | hint, lines, baselines, style |
| `UnverifiedAspect` | A `TextView` whose other aspects cannot be observed (see [Theory](#theory)).                        | reason                        |

All carry the node's identity and `visibleBounds` (see
[Visibility capture](visibility_capture.md#rules)). The displayed text is
trimmed; a `TextView` that draws only white space reports nothing.

The style (`TextStyle`) has four properties: color, font size, font weight, and
italic. Color, font weight, and italic are `null` when they cannot be observed
reliably; the font size is always reported. When spans draw parts of the text in
different styles, the whole style is `null` and the style runs
(`TextAspect.styleRuns`) give the style of each run of characters (see
[Text with spans](#text-with-spans)).

## Coverage

**Covered.** Every View that draws its text through a `TextView`, whatever its
class or library:

*   widgets that extend `TextView`: the framework's `Button`, `EditText`,
    `CheckBox`, `RadioButton`, `Switch` (its label), and `CheckedTextView`;
    their AppCompat versions; and Material widgets such as `MaterialButton`,
    `ExtendedFloatingActionButton`, `Chip`, `MaterialTextView`,
    `MaterialCheckBox`, `MaterialRadioButton`, and `SwitchMaterial`;
*   composite widgets that show their text in a child `TextView`, which the
    traversal visits like any other View: for example a `Toolbar` title,
    `TabLayout` tabs, and `BottomNavigationView` labels;
*   custom Views, as long as they extend `TextView` or show their text in a
    child `TextView`.

`ViewTextCoverageTest` checks the widgets named above.

**Not covered.** Text that a View draws on its canvas by itself: custom Views
that call `Canvas.drawText` or draw a `Layout` in `onDraw`, the
`TextInputLayout` label, the `CollapsingToolbarLayout` title, `BadgeDrawable`
numbers, `Slider` value labels, and the `Switch` ON/OFF text. Text inside images
and `WebView` content is not captured either. The consequence and the reasons
are in [Limitations](limitation.md#canvas-drawn-content), which also says how
widely used libraries such as Material are to be supported by adapters.
`ViewTextCoverageTest.textDrawnOnTheCanvasIsNotCaptured` and
`CanvasTextAccessibilityTest` check that such text is not captured.

## Theory

### Why the text is read from the layout

Only `TextView` defines `getLayout()`, the framework object that holds the text
actually drawn. Selecting `TextView` therefore selects a contract ([overview.md
P2]) rather than guessing what a View is from its class.

The text is read from the layout, not from `TextView.getText()`. The layout
holds the text after the `TextView`'s transformations, so all-caps and password
masking are reported as displayed. `getText()` returns the text before them.
A password input type also sets a monospace typeface, so a View password field
draws wider dots than a Compose field in the default font: a migration must
use the same font for the masked text, or the difference is reported.

When the `TextView` ellipsizes, the layout's text has the ellipsis in place of
the characters it hides, and keeps the text's length by filling the rest of
them with U+FEFF (zero width no-break space). The fillers draw nothing and are
removed, so an ellipsized line reports what it displays, for example
"Hello World He…" (`ViewTextCaptureTest.ellipsizedTextIsReportedAsDisplayed`).

### Text that is not laid out yet

A `TextView` whose size wraps its content drops its layout when its text
changes, and builds a new one in the next layout pass. Until then
`getLayout()` returns `null`, and the drawn text cannot be observed:

*   the screen still shows the previous layout, which is no longer available;
*   `getText()` is the new text, before any transformation, so it is not what
    will be drawn either.

`getText()` is therefore used only to tell whether the next layout will draw
any text. If it is empty or blank, nothing is reported, as for any empty
`TextView`. Otherwise the capture reports an `UnverifiedAspect` with the reason
"text is not laid out" (`ViewTextCaptureTest.textNotYetLaidOutIsUnverified`).

### Which lines are drawn

A layout can hold more than the `TextView` draws. `TextView.onDraw` clips the
layout to the area inside its compound paddings (widened by the text shadow);
at the top while the text is scrolled, and at the bottom while it is not
scrolled to its end, the clip is the extended padding, which includes the space
that a maximum line count leaves below the last line it shows. A layout with a
maximum line count and no ellipsis keeps every line, and the lines past the
count are clipped away.

The capture therefore reports only the lines drawn inside that clip: their
text, their number, and their baselines and extent. A line is drawn when the
paint's integer ascent and descent around its baseline are inside the clip, and
not drawn when they are outside. A line between the two is cut through its
glyphs. Which of its glyphs are visible is not observed, so the text is
reported with every character of the lines drawn whole or in part, marked
`clipped` (`TextAspect.clipped`, JSON `"clipped": true`), and with its
positions and line count declared unobservable (`TextAspect.CLIPPED_GEOMETRY`):
the diff compares it on its characters and style (see
[diff.md](diff.md#cut-text)). Text cut at the side (for example a single line
that scrolls horizontally) is reported the same way, with every character of
the line. The text of the drawn lines is read from the layout, from the start
of the first line to the end of the last.

This section is about the `TextView`'s own clip. A text that an ancestor clips
away entirely is not captured, since the traversal does not report its node
(see [Visibility capture](visibility_capture.md)); a text that an ancestor cuts
in part is not cut yet, on either toolkit, and is captured whole (see
[TODO][cut-text-todo]).

`ViewTextInkTest` checks these against the ink: a maximum line count without an
ellipsis, a long third line hidden by a maximum of two lines (it must not widen
the extent), an ellipsis on one line and on the last of two lines, a fixed
height that cuts a line and one that hides whole lines, text scrolled
vertically inside the `TextView`, and a single line wider than the `TextView`.

### Where aligned lines are drawn

`Layout.draw` starts a line that is not aligned to its paragraph's start at its
aligned edge minus the line's width truncated to whole pixels (centered lines:
half of that, rounded down). `Layout.getLineLeft` and `getLineRight` place the
line by its exact width instead, and for a `BoringLayout` by its width rounded
up, so they differ from the drawn line by up to a pixel. The selection path of
a line's characters (`Layout.getSelectionPath`) is computed by the same code
that draws the line, so the capture takes each line's horizontal extent from
the bounds of that path. This holds for every alignment and direction,
including lines that mix directions.

An absolute comparison with the ink needs a tolerance for side bearings, which
would hide an error of a pixel. `alignedLinesMoveAsTheirInkMoves` in
`ViewTextInkTest` therefore compares each aligned line with the same line
aligned to the start: the glyphs are the same, so the extent must move as the
ink moves, within half a pixel. It does so for end, centered, and right-to-left
lines of each text of `ALIGNMENT_TEXTS` ("Hello World", "Hi", "W", "l1l",
"Typography"). Their widths end in different fractions of a pixel, so the
truncation and the rounding above happen at different phases. Each text is
placed in a box of an even and of an odd number of pixels.

### Where scaled text is drawn

A View draws its content with the canvas moved to its position, then
transformed by its matrix (`View.getMatrix`: `scaleX`/`scaleY` and
`translationX`/`translationY` around the pivot, and rotations), then moved by
its own scroll offset. Each ancestor does the same. A scale therefore scales
everything the `TextView` draws: the distance between the line ends, the
baselines, and the glyphs themselves.

`ViewToWindow` composes these steps from the `TextView` up to the root into one
transformation, in the order `View.getLocationInWindow` uses. The framework's
`View.transformMatrixToGlobal` does the same, but only from API 29, and the
minimum is API 24. Above the root, `getLocationInWindow` also subtracts the
window's own scroll (used to pan the window for the soft keyboard), which no
public API exposes; it is a whole number of pixels, so it is recovered as the
difference between `getLocationInWindow` and the rounded image of the View's
origin.

The line ends and baselines are mapped through the transformation, and the
font size used for the top of the bounds is multiplied by the vertical scale.
`ViewTextInkTest` checks the result against the drawn pixels for a scaled
`TextView`, a scaled ancestor, a non-uniform scale around a moved pivot,
nested scales with a translation, multi-line text, and a scaled and scrolled
ancestor.

A transformation that is not a positive scale followed by a translation
(rotation, skew, perspective from a 3D rotation, or mirroring) makes the lines
slanted or reversed, which an axis-aligned `TextAspect` cannot describe. Such
text is reported as unverified with the reason "text is rotated, skewed, or
mirrored"; supporting it is a
[TODO](TODO.md#locate-rotated-skewed-or-mirrored-text).

The intermediate pixel types (`PxRange`, `PxScaleTranslate`) are in the
`capture` package, shared with the Compose capture (`PxPoint` is shared from
`aspect`): they hold local pixels on the way to window pixels, which are the
only coordinates of the aspect schema.

### Hints

`TextView.onDraw` draws its hint instead of its text when the hint is set and
the text is empty, with the same paint, in `getCurrentHintTextColor()`. The
capture reads the hint from `TextView.getHint()` when the text layout is
empty. A library can override `getHint()`: a Material `TextInputEditText`
inside a `TextInputLayout` returns the layout's label, although the layout has
cleared the field's own hint and draws the label itself. Such a library's
adapter declares that it owns the hint (`ViewCaptureAdapter.ownsHint`), and the
general hint capture skips the field (see
[Material capture](material_capture.md#hints-of-fields)).

The hint is reported whatever its color, also when it is transparent: the
`TextView` draws it like any hint, a Compose placeholder in the same color is
drawn and captured alike, and the diff compares the color (see
[Text style](#text-style)). Nothing is drawn to decide whether there is a hint,
so the capture neither depends on how the hint's color compares with the
background nor changes the `TextView`.

The layout the hint is drawn with is private, so the capture builds the same
layout from public values, as `TextView.makeNewLayout` builds it:

*   The paint (`getPaint()`), and the width and the alignment of the text
    layout, which is laid out at the same width, also when a single-line field
    scrolls horizontally and its layouts are much wider than the field.
*   The text direction (`getTextDirectionHeuristic()`, public from API 29; on
    older versions the hint is unverified), the line spacing, the font padding,
    the fallback line spacing, the break strategy, the hyphenation, and the
    justification.
*   The maximum line count when it is set in lines, and the ellipsis when the
    `TextView` ellipsizes and takes no key input, as `TextView` does.

It places the layout where `onDraw` draws it: at the compound padding on the
left, and on the top at the extended padding plus the vertical gravity offset,
which `TextView` computes from the hint layout's height within the box between
the compound paddings. The empty text has one line, so the extended padding is
the compound padding. A parent that lays the `TextView` out by its optical
bounds also subtracts optical insets from that box; that case is not checked,
and such a hint is unverified. From there the hint is reported as text is: its
lines through `ViewTextCapture.layoutAspect`, mapped to the window (see
[Where scaled text is drawn](#where-scaled-text-is-drawn)).

`ViewHintInkTest` checks the reported extent and every baseline against the
drawn ink as follows:

*   `EditText` and `TextView`, with padding, wrapping their content (also when
    the hint is wider than the empty text), and filling their parent.
*   Gravity: centered, bottom and end, centered vertically only, and
    `textAlignment` center (top and start are the default of the other cases).
*   Several lines: explicit line breaks, wrapped paragraphs, line spacing,
    centered and bottom in a tall field, a maximum line count with and without
    an ellipsis, and a one-line ellipsis.
*   Single-line fields, which scroll horizontally: at the start, centered, and
    at the end.
*   Compound drawables on all four sides with drawable padding, no font
    padding, text scale, and letter spacing.
*   Direction: a Hebrew hint in a left-to-right layout, and the reverse (a
    Latin hint in a right-to-left layout with `textAlignment` `VIEW_START`; the
    other cases use a Latin hint in a left-to-right layout).
*   A scaled ancestor and a scrolled ancestor.

All match within the tolerances of `ViewTextInkTest`. With letter spacing, the
reported extent is the advance, which exceeds the ink by half the spacing on
each side, as it does for text. A maximum line count without an ellipsis does
not cut the hint: the layout keeps every line and the `TextView` grows to show
them.

What is reported:

*   **Content.** The hint, trimmed.
*   **Lines and baselines.** As for text ([TextAspect](#what-is-measured)).
*   **Style.** As for text ([Text style](#text-style)), in the hint color.
    `hint_drawsWhatTheSameTextDraws` checks that a `TextView` with a hint draws
    exactly the pixels of a `TextView` with the same text in that color, and
    that both report the same style.

A `TextView` with no layout and an empty `getText()` reports an
`UnverifiedAspect` with the reason "hint is not laid out", for the reason given
in [Text that is not laid out yet](#text-that-is-not-laid-out-yet): until the
next layout pass, the screen shows the previous frame. A rotated, skewed, or
mirrored hint is unverified, as text is.

### The drawn layout of Compose text

`ComposeTextCapture` reads Compose text from the `TextLayoutResult` that a
node reports through the `GetTextLayoutResult` semantics action. `BasicText`
with an `AnnotatedString` reports the layout it draws. `BasicText` with a
`String` (and so Material `Text` with a `String`) reports a second layout of
its input, which differs from the drawn paragraph in its direction, its width,
and its line limit; the `drawnLayout` comment in `ComposeTextCapture` lists the
differences. They are the same in every supported Compose version.

The capture does not lay the text out again from the reported input: the
settings a layout is made with differ between Compose versions (Compose 1.13
adds the soft wrap and a default locale list to the paragraph measurements), so
a new layout would differ from the drawn one on some version. It breaks the
paragraph measurements that Compose made for the reported layout
(`MultiParagraph.intrinsics`) into lines again, at the drawn width and line
limit, with the public `MultiParagraph` constructor, which is the same in every
version. The measurements keep every setting the node measured its text with.

The direction is part of the measurements. When the drawn direction would give
another paragraph direction than the reported one on some line (Hebrew in a
left-to-right layout, Latin in a right-to-left layout, a paragraph without a
strongly directional character), the text is measured again by the public
`TextMeasurer`, which resolves the direction as the drawn paragraph does. The
measurer is trusted only if it reproduces the reported lines exactly from the
reported input, with the direction taken from the text; otherwise the text is
unverified with the reason "drawn text layout cannot be reproduced". This
happens, for example, when an app provides a default locale list to its
composition (Compose 1.13), which the measurer does not see.

Checked on Compose at tip of tree against the earlier capture, which laid the
text out again with every setting of the reported input: 4,324 `BasicText`
nodes (`String` and `AnnotatedString`; left-to-right and right-to-left layouts;
Latin, Hebrew, Arabic, mixed, Chinese, digits, several paragraphs, and empty
text; three alignments; with and without soft wrap; clipped and ellipsized; one,
two, and any number of lines; fixed, unbounded, and bounded widths) gave the
same lines, line bounds, baselines, size, overflow, and line ink bounds; 2,164
of them went through the measurer. `ComposeTextInkTest` checks the drawn lines
against the ink on every Compose version the Gradle build tests.

### Compose text fields

`ComposeTextCapture` reads the text of a text field from its reported layout as
well. A text field (a node whose own semantics hold `EditableText`) reports its
layout the same way, but it does not draw the text at its own position: the
node with the semantics is the root of the field's decoration (padding,
Material 3 label, icons, prefix), and the text is drawn further down, inside
the field's clip and moved by its scroll. Placed at the semantics node, the
text of a Material 3 `TextField` with a leading icon is off by 106 px
horizontally and 53 px vertically (53 dp and 26.5 dp).

**The layout is used as it is.** Unlike `BasicText` with a `String`, which
reports a second layout of its input (see the `drawnLayout` comment in
`ComposeTextCapture`), both text field implementations (`TextFieldState` and
value based) report the very layout they paint. Its text is the displayed text,
after the output transformation, the visual transformation, and the password
mask, so a password is reported masked, as on the View side. The field's
`EditableText` and `InputText` semantics are not used: they hold the raw
value, and for a `TextFieldState` secure field `EditableText` is the unmasked
text.

**Locating the drawing node.** No public contract names the node the text is
drawn at, so it is identified by what a text field does with its layout. Both
implementations measure an innermost node to exactly the layout's size and
place it at the origin of the scrolled frame in which its parent paints the
layout; that parent publishes the layout's first baseline, rounded to a pixel,
as its `FirstBaseline` alignment line. The capture therefore looks for
descendants of the field that:

*   are placed and have no placed children;
*   are not inside another text node (a node with its own
    `GetTextLayoutResult`, such as the label, the placeholder, the prefix, or
    the suffix; such a subtree is skipped);
*   have exactly the layout's size;
*   have a parent whose `FirstBaseline` is where the layout's first baseline
    is when the layout is placed at the candidate. The parent is used because
    the `TextFieldState` field publishes the line from the candidate's own
    modifier, which the candidate's inner coordinates do not see.

The size alone could match a leaf of a custom decoration; the baseline ties
the candidate to a parent that lays out this text. Exactly one node must
qualify; otherwise the text is unverified with the reason "text field drawing
node not found". The rule uses only public values (`LayoutInfo`, its
coordinates, alignment lines) and the children that the traversal already
reads; it does not look at class names.

**Placing and clipping the lines.** The lines are placed at the drawing node's
window position, which already includes the field's scroll. The field clips its
text to its text area; the clip is the part of the drawing node left visible by
the clips between it and the field node (`localBoundingBoxOf`). Clips outside
the field are handled by the traversal, as for any text. The field's layout
never reports a visual overflow, so the clip cannot be read from the layout.
The drawn lines, their text, and their extent then follow the rules of
`BasicText` ([Which lines are drawn](#which-lines-are-drawn) has the View
counterpart):

*   A line cut by the clip at the top or the bottom (a multi-line field
    scrolled by part of a line) makes the text `clipped`, with the characters
    of every line drawn whole or in part.
*   A line that does not fit the clip horizontally (a long single line, at the
    start, scrolled, or scrolled to its end) makes the text `clipped`, with all
    the characters of the line, as for a single-line `TextView`.
*   Lines entirely outside the clip are not reported, and whole lines inside
    it are reported where the scroll put them.
*   A scaled or rotated field is unverified, as any text is.
*   A zero alpha on the drawing node's parent or above hides the text, which
    is then not reported.

The style is read as for any Compose text; a span (for example the
composition underline while typing) makes it non-uniform (`null`).

**Empty fields.** A field whose layout text is blank draws no text and reports
nothing, as an empty `EditText` without a hint does. The label, the
placeholder, and the supporting text of a Material 3 field are ordinary text
nodes and are captured as `TextAspect`s. Compose has no public marker for a
placeholder (`SemanticsProperties.HintText` is set by neither foundation nor
Material 3), so a placeholder is a `TextAspect`, while an `EditText` hint is a
`HintAspect`; the diff pairs them by their text (see
[Diff](diff.md#text-of-any-kind)).

**Prefix and suffix.** With a prefix or a suffix, Material 3 puts the field's
displayed text as `Text` semantics on the node that wraps the drawing node, so
that accessibility reads the prefix, the text, and the suffix in order. That
node has no layout, so it would be reported as "text has no layout result". It
draws nothing itself, and the text is captured from the field, so a node with
text semantics but no layout is not reported when the drawing node of its
nearest enclosing text field is that node or one of its descendants. Any other
text semantics without a layout, inside a field or not, stay unverified.

The cursor is drawn by the same node as the text, after it, only while the
field is focused, and it blinks. It is not text and is not captured; ink-based
tests use unfocused fields or a transparent cursor.

`ComposeTextFieldInkTest` compares each field with a `BasicText` that draws the
captured text in the same style: the ink must lie around the field's aspect
exactly as it lies around the reference's aspect (left and right side bearings,
ink top and bottom against the baselines) within half a pixel. In all located
cases the offsets are identical, for example +2.00, -1.52, -24.00, and 0.00 px
for "Hello World" at 16 sp. It covers both `BasicTextField` implementations,
decoration padding, a fixed box, centered text, several lines, a focused field,
Material 3 `TextField` and `OutlinedTextField` with a label, icons, a prefix and
a suffix, `minLines`, and passwords, the masked and transformed texts,
horizontal and vertical scrolling, empty fields, labels, placeholders and
supporting text, a field hidden by the decoration, and a scaled field.
`ViewComposeTextFieldEquivalenceTest` checks that an `EditText` and an
equivalent `BasicTextField`, Material 3 `TextField`, or `OutlinedTextField`
capture equal text aspects, and that an `EditText` hint and an equivalent
placeholder capture the same content, style, and geometry.

### What one capture cannot show

A hint is drawn only while its field is empty: typing into the field removes
it, and clearing the field brings it back. A capture of one state shows the
hint's text, style, and position, but not this behavior. Because a Compose
placeholder is a `TextAspect` and the diff pairs it with an `EditText`'s
`HintAspect` by text and position, nothing in one capture tells a placeholder
from a text that is always drawn there. For example, a migration that draws
`Text("Name of this list")` over an empty field matches the `EditText` hint
exactly, and only shows its bug once text is entered: the hint stays and
overlaps the entered text.

Keeping the kind of the aspect would not help: Compose has no public marker for
a placeholder, so a Compose `HintAspect` would be a guess, and the only evidence
that a hint disappears is what is drawn after the field's text changes. The
same holds for anything else drawn depending on whether a field is empty, such
as a floating label or a clear button.

The capture therefore records a second state of every screen, with the
emptiness of every text field flipped (see [The text probe](#the-text-probe)).
What depends on focus, such as a `TextInputLayout` placeholder that is shown
only while its empty field is focused, is not covered by that state and needs
an interaction that focuses each field.

### The text probe

`TextProbe` captures a screen as it is (state A), sets a probe text into every
empty field and clears every non-empty one, captures it again (state B, in
`CaptureResult.probed`), and sets the fields back. An experiment on 28 pairs
of equivalent View and Compose scenes (hints and placeholders, Material labels,
filters, disabled and read-only fields, passwords, clearing, focused fields)
measured how to make both toolkits react the same way:

*   **Selection.** A View is a field when its accessibility node offers
    `ACTION_SET_TEXT`, is focusable, and has an input type other than
    `TYPE_NULL`; a Compose node is a field when its own semantics hold
    `SetText` and `RequestFocus`. `isEditable` is not used: a disabled
    `EditText` reports it. The View read-only idioms (`focusable=false`, no key
    listener, `TYPE_NULL`) still offer `ACTION_SET_TEXT`, so the other two
    conditions exclude them, as Compose leaves `SetText` out for disabled and
    read-only fields. The two rules selected the same fields in all 28 scenes.
    The fields of every window of the screen are probed, so a field inside a
    dialog is probed like one of the activity (`fieldInsideADialogIsProbed`).
*   **Setting.** Neither toolkit's action focuses the field:

    *   **View:** `performAccessibilityAction(ACTION_SET_TEXT)`, which applies
        input filters and refuses a disabled field (`TextView.setText` does
        neither).
    *   **Compose:** the `SetText` action, which applies the input
        transformation or `onValueChange`.
*   **Probe text.** `1`, `11` for a password field, and the empty text to
    clear. Letters are not used: a View `DigitsKeyListener` does not filter
    text set this way, while a Compose digits-only transformation rejects it.
    A longer text is not used: a View `LengthFilter` truncates it, while
    Compose `maxLength` rejects it. A password field gets two characters
    because a state-based Compose secure field shows a single new character
    unmasked, and its hide timer never fires on Robolectric's clock.
*   **Read-back.** A field that is still on the screen in state B and did not
    take its probe, or whose action returned `false`, is reported
    (`ProbedField.accepted`), and state B is then unverified as a whole. A
    field is found in state B by its node, or, when that node is gone, by a
    new node at its position: a field drawn again by another call site (an
    error branch, for example) is still on the screen. A field found neither
    way left the screen in state B because probing another field hid or
    removed its section, and is accepted when its action succeeded. On a View
    the length is read from `TextView.getText`: the accessibility text is the
    hint while the field is empty, is masked for passwords, and is changed by
    `TextInputLayout`.
*   **Settling.** The caller passes a settle function, normally
    `ScreenSettle.settle`, called before state A, after setting, and after
    restoring. Without it, Compose fields were captured with the old text, no
    text, or a label at the wrong baseline. A value-based field needs a second
    draw, which `ScreenSettle` does. A screen that does not settle leaves
    state B unverified.
*   **Restoring.** The fields are set back to their state A texts, and
    `ProbedState.restored` says whether a new capture equals state A. When
    restoring one field brings a Compose field that had left the composition in
    state B back onto the screen, a second restore pass sets the re-attached
    field back to its state A text and settles again. The diff reports a screen
    that was not restored as the `probe restored` screen check, `UNVERIFIED`
    (see [Diff](diff.md#probed-state)).

The diff compares the legacy screen's state B with the migrated screen's state B
(see [Diff](diff.md#probed-state)). `TextProbeTest` checks these rules:

*   An `EditText` hint and a `BasicTextField` placeholder agree in both states.
*   A placeholder drawn whatever the field holds differs only in state B (and so
    does its ink).
*   A `TextInputLayout` label and a Material 3 label both move up.
*   Disabled and read-only fields are not probed.
*   Password fields get two characters.
*   Digit and length filters accept the probe.
*   Non-empty fields are cleared in state B and restored to state A.
*   A password field limited to one character rejects the probe on both sides
    and makes state B unverified.

### Text style

`TextView.onDraw` draws its layout with `TextView.getPaint()`, after setting the
paint's color to `getCurrentTextColor()`. The style is read from these two. Each
property is checked against the drawn pixels in `ViewTextStyleTest`: where the
property can be read off the pixels (the color, the height of the glyphs), the
captured value is compared with them; where it cannot be read (a weight, for
example, is not a number in the pixels), texts that report the same value must
draw the same pixels and texts that report different values must draw different
pixels. The Compose capture must report the same values for equivalent text;
that is a [TODO](TODO.md#check-the-text-style-against-compose).

#### Color

The color is `getCurrentTextColor()`: for a `ColorStateList`, the color of the
current state (for example the disabled color). It includes the color's alpha:
`#80` blue over white draws `#7F7FFF`, half of the background showing through.

It does not include the alpha of the `TextView` or of its ancestors. That alpha
fades everything the node draws, its background included, and how it combines
with the text color depends on whether the node draws through an offscreen
layer (see [Experiment: offscreen layers][offscreen-layers]). It is a property
of the node, not of the text, and is captured apart from the color (see
[Opacity](#opacity)).

The color is dropped when the paint does not draw the glyphs in that color: a
shader (for example a gradient), a color filter, or a transfer mode that blends
the glyphs with what is below them. `colorFilter_dropsTheColor` checks that the
ink of such text is not the text color.

#### Font size

The font size is the height of the [em](glossary.md#em), the square the glyphs
are designed in and scaled to, in [window pixels](glossary.md#window-pixels):
`getTextSize()`, which is already in pixels after font scaling (non-linear from
API 34), times the vertical scale of the composed View matrices (see [Where
scaled text is drawn](#where-scaled-text-is-drawn)). A scale enlarges the
glyphs on screen, so text at 10 sp scaled by 2 draws the same glyphs as text at
20 sp, and both report 40 px at xhdpi. Compose reports its font size converted
to pixels with the layout's own density and font scale. The size stays in
pixels rather than in dp or sp because it is the size the paint draws the
glyphs with on both toolkits: equal sizes compare equal without a division that
could round differently on each side, and a capture at another density is not
compared at all (see [Diff](diff.md#capture-conditions)).

The tests compare the height of the ink of an "H" with the ink of an unscaled
`TextView` whose font size is the reported size: they are within 1 pixel, and a
size 2 px larger draws taller ink. This holds at 16 sp, at 20 sp with a font
scale of 1.5, for a `TextView` scaled by 2, and for an ancestor scaled by 2.5.

#### Font weight

The font weight is `Typeface.getWeight()` (API 28 and later): the weight the
text asks the font system for. The font system then draws the font of the
family nearest to that weight, and emboldens it when the family has no font
bold enough. The same request draws the same glyphs: `setTypeface(null, BOLD)`
and `Typeface.create(DEFAULT, 700, false)` both report 700 and draw identical
pixels, and 400, 500, and 700 draw different pixels.

The requested weight is not always the drawn weight. Robolectric's default
family has no font of weight 450, so a request for 450 is drawn with the nearest
font, 400: it draws exactly the pixels of a request for 400, but still reports
450 (`fontWeight_withoutAFontOfThatWeight_drawsTheNearestFont`). Two equivalent
screens differ there only if one asks for a weight the family does not have and
the other asks for the weight that is drawn instead. Evaluation tasks are
expected to use weights that the family has (most often 400, 500, and 700), so
the requested weight is captured ([overview.md R3]). Compose is expected to
resolve a `FontWeight` through the same font system; the
[TODO](TODO.md#check-the-text-style-against-compose) checks it. The font
actually drawn is available from API 31 (`TextRunShaper` and
`PositionedGlyphs.getFont`), and the same TODO decides whether to use it.

When the paint emboldens the glyphs itself (`Paint.isFakeBoldText`), as Markdown
spans (for example Markwon's `HeadingSpan` and `StrongEmphasisSpan`) and
Android's bold fallback for typefaces without a bold face do, the capture
reports at least weight 700 (`maxOf(typeface.weight, 700)`). Compose has no
fake-bold flag and expresses bold via `FontWeight.Bold` (700), so reporting at
least 700 lets equivalent View and Compose text match and catches regressions
where bold is dropped (`fakeBold_reportsAtLeastBoldWeight`). From API 28
`TextView.setTypeface(typeface, BOLD)` asks for weight 700 directly and leaves
fake bold off; `boldStyle_asksForWeight700` checks this for the default, serif,
and monospace families.

The weight is dropped:

*   below API 28, which has no `Typeface.getWeight()`: only `Typeface.isBold()`
    is known, and a typeface that is not bold can have any weight below bold,
    for example `sans-serif-medium`;
*   when the paint sets font variation axes (`Paint.getFontVariationSettings`),
    which can change the weight of a variable font independently of the
    typeface.

#### Italic

Italic is `Typeface.isItalic()`, the slant the text asks for. As for the
weight, the same request draws the same glyphs (`setTypeface(null, ITALIC)` and
`Typeface.create(DEFAULT, 400, true)`), and it is dropped when the paint slants
the glyphs itself (`Paint.getTextSkewX`) or sets font variation axes.

#### Text with spans

A span that changes how part of the text is drawn extends `CharacterStyle`:
color, size, typeface, style, underline, and links. Both captures read the
effective style of every run of characters between span boundaries, whatever
spans give it, and normalize the runs the same way (`TextStyleRun.normalize`):

*   **View.** A copy of the `TextView`'s paint in the text color is updated by
    every span that covers the run (`CharacterStyle.updateDrawState`), in the
    order the text gives them, as `onDraw` does; color, size (scaled to the
    window), weight, and slant are then read, or dropped, by the rules above.
    No span class is named: `ForegroundColorSpan`, `AbsoluteSizeSpan`,
    `RelativeSizeSpan`, `StyleSpan`, `TypefaceSpan`, `TextAppearanceSpan`, and
    links all act through the paint.
*   **Compose.** The text's resolved style with every `SpanStyle` that covers
    the run merged into it, in order; a size in `em` is relative to the text's
    size, and a brush drops only the color, as a shader does on the View side.
*   **Normalized.** Offsets count from the first character that is not
    whitespace, a whitespace character takes the style of the character
    before it (it draws no ink), and adjacent runs in one style are merged. A
    `StyleSpan(BOLD)` and a `ForegroundColorSpan` over one word and one
    `SpanStyle` with both give the same single run.

Spans that leave the text in one style (an underline, a span in the text's own
color) give that style and no runs. Otherwise the style is `null` and the runs,
at least two, are reported (see [Text with spans](diff.md#text-with-spans)).
The hint capture does not read runs: a hint with spans has no style.

#### Opacity

`TextAspect.opacity` is the opacity the node that draws the text appears with:
the product of its own alpha and the alphas of its ancestors. It fades
everything the node draws, its background included, so it is not folded into
the color: whether the background shows through the glyphs depends on whether
the node draws through an offscreen layer, which the color alone cannot tell.

*   **View.** `View.getAlpha()` times `View.getTransitionAlpha()`, for the
    `TextView` and each of its ancestors (`ViewNode.opacity`), the product that
    the framework draws the View with (see
    [Visibility capture](visibility_capture.md)). A View that Compose embeds
    also takes the opacity of the embedding Compose node.
*   **Compose.** The opacity of the hosting View times the alpha of every
    graphics layer of the text's node and of its ancestors
    (`ComposeNode.opacity`). Compose has no public API that returns a layer's
    alpha (`LayoutNodeBridge.layerAlpha`):
    *   **Compose 1.13 and later.** The alpha of every layer is read from
        Compose's internal `NodeCoordinator.alpha`, the alpha the layer was
        last given (or that of its explicit `GraphicsLayer`). That covers the
        layers configured by the block form `Modifier.graphicsLayer { alpha =
        ... }` (which `AnimatedVisibility` fades with, and to which the common
        performance change from `Modifier.alpha(a)` moves) and the layers that
        a parent layout places a child with (`placeWithLayer`), such as the
        items of `LazyColumn` and `LazyRow`.
    *   **Compose 1.11 and 1.12.** That member does not exist. The alpha is
        read from the inspectable values of the `Modifier.graphicsLayer(...)`
        with parameters that configured the layer, which `Modifier.alpha` is
        built on, as the layer clips are. The layer that the root of a
        composition places its children with has default values, so an alpha
        of 1. The alpha of any other layer, one configured by the block form
        or one that a parent layout places a child with, cannot be read
        reliably. The text then declares its opacity unobservable
        (`TextDimension.OPACITY`) instead of reporting a value that may be
        wrong. A lazy list places each of its items with such a layer, so the
        texts of `LazyColumn` and `LazyRow` items have no opacity: on a
        migrated screen built from lazy lists, almost every text declares it,
        and only the legacy side reports one.

    The build compiles the reading for the Compose version it is compiled
    against
    ([Gradle build](gradle.md#members-that-only-newer-compose-versions-have)).
    Whether such a layer cuts its content off is not read on any version
    ([Limitations][unknown-compose-layers]).

For example, a disabled button whose text is dimmed with `alpha = 0.5f` on the
View side and with `Modifier.alpha(0.5f)` on the Compose side reports 0.5 on
both. `TextOpacityCaptureTest` checks the opacities on both toolkits and that
equal opacities draw equal pixels. A window's own alpha
(`WindowManager.LayoutParams.alpha`) is not captured. Images take the same
opacity of their node ([Image capture: Opacity](image_capture.md#opacity)).

#### What is not captured

Underline and strike-through, letter spacing, horizontal text scale
(`setTextScaleX`), shadows, and the font family are not part of the style. The
font family is not comparable across toolkits by name; the others are not
needed by an evaluation task yet.

## Decisions

| \#  | Decision                                                                                                                                                                   | Reason                                                                                                                                                                                                                         |
| :-- | :------------------------------                                                                                                                                            | :-----------------------------------                                                                                                                                                                                           |
| D1  | Text is read from the `TextView`'s `Layout`, not from `getText()`.                                                                                                         | It is the text as drawn, after all-caps and password masking.                                                                                                                                                                  |
| D2  | A `TextView` with no layout is unverified if `getText()` has text, and reports nothing otherwise.                                                                          | The drawn text cannot be observed, and reporting `getText()` would report text that is not on screen ([overview.md P5]).                                                                                                       |
| D3  | Text drawn on the canvas is not captured.                                                                                                                                  | No contract exposes it, and neither intercepting drawing nor the accessibility node recovers it reliably.                                                                                                                      |
| D4  | Scaled text is located by mapping its lines through the composed View matrices. Rotated, skewed, or mirrored text is unverified.                                           | A scale scales every drawn length, so the mapped lines are where the ink is (`ViewTextInkTest`). Rotated lines do not fit the axis-aligned `TextAspect`.                                                                       |
| D5  | Color, weight, and italic are nullable and `null` when they cannot be observed; the style is `null`, with style runs given, when spans restyle parts of the text.          | A guessed value would make the diff report a difference that is not drawn, or miss one that is ([overview.md R2]).                                                                                                             |
| D6  | The color is the paint color, without the alpha of the node and its ancestors.                                                                                             | Node alpha fades the whole node and combines with the text color differently with and without an offscreen layer.                                                                                                              |
| D7  | The font size is `getTextSize()`, which already includes font scaling, times only the vertical scale of the View matrices.                                                 | The drawn glyphs are that size: the ink matches an unscaled text of the reported size.                                                                                                                                         |
| D8  | The weight and italic are the requested ones, from the typeface.                                                                                                           | The same request draws the same glyphs. The drawn font is not exposed below API 31.                                                                                                                                            |
| D9  | Fake bold reports at least weight 700 (`maxOf(typeface.weight, 700)`); text skew drops italic.                                                                             | Markdown spans (e.g. Markwon `HeadingSpan`/`StrongEmphasisSpan`) and Android's bold fallback use `isFakeBoldText` where Compose uses `FontWeight.Bold` (`700`), while text skew draws a sheared slant rather than an italic face. |
| D10 | A View hint is read from `getHint()`, unless a library adapter owns it.                                                                                                    | The framework draws `mHint`, which `getHint()` returns unless a library overrides it; the library's adapter knows the override. Detecting the hint by drawing misses hints in the background color and changes the `TextView`. |
| D11 | The hint is placed by a layout rebuilt from public values, and its baselines are compared.                                                                                 | `ViewHintInkTest` matches its extent and baselines with the ink in every case; the hint layout is private.                                                                                                                     |
| D12 | A Compose text field's layout is used as reported and placed at the one descendant leaf of its size whose parent publishes its first baseline; otherwise it is unverified. | The field reports the layout it paints; the drawing node is the only node sized to it whose parent publishes its baseline. Otherwise the position would be guessed ([overview.md R2]).                                         |
| D13 | A node with text semantics but no layout that wraps a field's drawing node is not reported.                                                                                | Material 3 repeats the field's text there for accessibility; the text is captured from the field.                                                                                                                              |

D3 is explained in [Limitations](limitation.md#canvas-drawn-content).

[cut-text-todo]: TODO.md#compare-cut-text-by-its-visible-edge-and-include-ancestor-clips
[offscreen-layers]: visibility_capture.md#experiment-offscreen-layers
[overview.md P2]: ../overview.md#design-principles
[overview.md P5]: ../overview.md#design-principles
[overview.md R2]: ../overview.md#r2-give-up-any-dimension-that-cannot-reach-995-diff-accuracy
[overview.md R3]: ../overview.md#r3-when-in-doubt-optimize-for-the-evaluation-tasks
[unknown-compose-layers]: limitation.md#compose-layers-whose-settings-cannot-be-read
