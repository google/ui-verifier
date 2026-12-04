# Glossary

Terms used across the oracle's documents and code comments. Each entry says
what the term means here and, where it helps, where it is used.

## Units

### px

A pixel: one physical dot on the screen. Positions and sizes read back from a
laid-out View or Compose node are in pixels, and captures keep them in pixels
(see `PxRect`): the ink the oracle checks against is made of pixels, so a
tolerance in pixels means the same at every density. Pixel positions of two
captures are comparable only when both ran at the same density, which each
capture records (`CaptureResult.density`) and the diff checks, with the other
capture conditions (`CaptureResult.conditions`: screen size, font scale,
layout direction, night mode, window placement, strict mode, time zone,
locales; [Diff](diff.md#capture-conditions)).

### dp

A density-independent pixel: a length that looks the same size on every screen.
By definition, 1 dp is 1 px on a 160 dpi screen. The conversion factor is the
screen's density, the number of pixels per dp (`DisplayMetrics.density`, that
is, `densityDpi / 160`): `px = dp * density`. For example, a 48 dp button is
48 px tall at density 1, 96 px at density 2, and 144 px at density 3. Apps and
tests write sizes in dp; captures are not in dp.

### Window pixels

A length in pixels measured in the window's coordinates, after every scale and
translation of the node and of its ancestors has been applied. A node scaled by
2 that is 10 px wide in its own coordinates is 20 window pixels wide. The
capture of one window (the text, image, and affordance captures) works in
window pixels.

### Screen pixels

Window pixels moved by the window's position on the screen. A screen is every
window shown at once: the activity's window and any dialog, bottom sheet,
popup, or dropdown over it, each a window of its own. `ScreenCapture` captures
them all and moves the positions of each window by its offset, so every
position in a capture (`CaptureResult`) is in screen pixels and the aspects of
two windows share one coordinate system. For the activity's window the offset
is zero, so its window pixels and screen pixels are the same. Under
Robolectric, a window is placed at the `x` and `y` it asks for, without its
gravity, so a centered dialog is at the top left; see `ScreenWindows`.

### sp

A scale-independent pixel: the unit of font sizes. 1 sp is 1 dp times the
user's font scale (a system setting); from API 34 large font sizes are scaled
less than small ones (non-linear font scaling). Capture reports font sizes in
window pixels, after the font scale has been applied: the text size both
toolkits give the paint that draws the glyphs.

## Text metrics

### Em

The square that the glyphs of a font are designed in. The font size is the
height of this square: a font at 32 px draws its glyphs scaled so that the em
is 32 px tall. The visible glyphs are smaller than the em; for example a
capital "H" is about 70% of it. See
[Em (typography)](https://en.wikipedia.org/wiki/Em_\(typography\)).

### Baseline

The line the glyphs of a text line sit on. Letters such as "g" and "p" descend
below it. Capture reports the baselines of the first and the last drawn line,
which do not depend on which glyphs the text has.

### Ascent and descent

How far the font's glyphs can reach above (ascent) and below (descent) the
baseline. A line's height is at least its ascent plus its descent.

### Font padding

Extra space a `TextView` adds above the first line and below the last line
(`includeFontPadding`, on by default), so that tall glyphs of other scripts are
not cut. Compose text has no font padding by default. With the same font size,
font padding moves the first baseline down.

### Ink

The pixels that the glyphs actually color. Tests render text in a pure color
and find the bounding box of those pixels, the ink box, to check a capture
against what was drawn.

### Side bearing

The empty space between a glyph's ink and the edge of the advance the font
assigns to it. Because of side bearings, the ink of a line starts slightly to
the right of the line's left edge and ends slightly to the left of its right
edge, by an amount that depends on the first and last glyphs. Tests therefore
compare how far an edge moves with how far the ink moves, instead of comparing
the edge with the ink directly.

## Verification

### Aspect

One observable property of the screen that capture reports, such as the text
of a node and where its lines are drawn (`TextAspect`). The diff pairs and
compares aspects of the original and the migrated screen.

### Unverified

A dimension that capture cannot observe reliably is reported as unverified
(`UnverifiedAspect`, or a `null` field) instead of being guessed. The diff never
reports such a dimension as equal or as different.

### Unobservable

A dimension that the legacy aspect does not have by the design of its kind,
such as the line count of a collapsed `TextInputLayout` label, or that its
capture declares unobservable by a documented decision, such as the weight of
an expanded `TextInputLayout` label (`TextDimension`). The diff lists
it but, unlike an unverified dimension, it does not keep a finding from
matching (see [Diff](diff.md#verdicts)).

### Mutant

A variant of an equivalent pair that changes one property on purpose, such as
the font size. A verification test expects the captures of a mutant to differ
in exactly that property; otherwise the capture would miss a real difference.
