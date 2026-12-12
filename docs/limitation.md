# Limitations

This document records what the oracle deliberately does not capture, why, and
what the experiments behind each decision showed. The out-of-scope list in
[overview.md](../overview.md#verification-scope) names each limitation; this
document explains it.

## Canvas-drawn content

### What is not captured

The capture reads what a View draws only through contracts the toolkit
guarantees ([overview.md P2]), such as the `Layout` of a `TextView`. Anything a
View draws on its `Canvas` by itself, outside such a contract, is not captured:

*   drawing in `onDraw`, `dispatchDraw`, or `draw` with Canvas calls such as
    `drawText`, `drawPath`, `drawBitmap`, or `Layout.draw`;
*   drawables that a View or a library draws by itself, for example in the
    View's overlay.

The rule applies to every aspect. Text is the first aspect where it shows. Text
drawn this way includes:

*   custom Views that draw text in `onDraw`;
*   Material widgets that draw text with an internal helper rather than a
    `TextView`: the `TextInputLayout` label, the `CollapsingToolbarLayout`
    title, `BadgeDrawable` numbers, and `Slider` value labels;
*   the ON/OFF text of a framework `Switch` with `showText`.

### Consequence

An out-of-scope dimension is dropped on both sides, so it cannot produce a diff
([overview.md P6]). Canvas-drawn content is different: it is a way of drawing,
not a dimension. When one side draws a text on the canvas and the other draws
the same text through a contract (a `TextView` or a Compose `Text`), only the
second side has a text aspect. The diff then reports a missing or an unexpected
text for two screens that look the same.

When both sides draw the same content on the canvas, neither side has an aspect
and nothing is compared, so a difference there is not reported.

### Why drawing is not intercepted

Drawing a View into a `Canvas` that records the calls was considered and
rejected:

*   **A second draw.** On devices and under Robolectric's native graphics, Views
    are drawn through the hardware renderer, whose recording canvas cannot be
    replaced. A recording canvas therefore needs a second, software draw
    (`View.draw(Canvas)`), which does not always draw what hardware rendering
    draws (see the rule "Hardware rendering is the reference" in
    [Visibility capture](visibility_capture.md#rules)). A View whose `onDraw`
    has side effects, such as starting an animation, may also change.
*   **No attribution.** `View.draw` draws the background, `onDraw`, the
    children, the foreground, and the overlay into the same canvas. There is no
    public way to run only `onDraw` (it is protected, and reflection is not
    allowed, [overview.md R4]), and no hook tells which calls come from a child.
*   **No reliable content.** A `Layout` draws its text in calls split by line
    and by run (`drawTextRun`), and a View can also draw shaped glyph IDs that
    carry no characters (`drawGlyphs`). Rebuilding the displayed text from the
    calls means re-implementing text layout, which cannot reach the accuracy
    the oracle requires ([overview.md R2]).

Even the weakest use, reporting a View as unverified when it issues text-drawing
calls, keeps the first two problems. It would also need a Compose counterpart
for draw lambdas, which would run on every candidate ([overview.md R5]).

### Experiment: accessibility as a source of canvas-drawn text

#### Research question

Widely used library widgets draw some of their text on the canvas (see
[What is not captured](#what-is-not-captured)). Accessibility services must
still read that text, so a library may put it into the widget's
`AccessibilityNodeInfo`, an OS contract that both toolkits have. Can the
accessibility node replace the missing text aspect? It can only if the node
carries the text:

1.  without any accessibility code written by the app;
2.  exactly as drawn, not inside a sentence or joined with other text;
3.  following state changes.

#### Design

`CanvasTextAccessibilityTest` builds each widget with a Material theme and no
app accessibility code, reads the accessibility node of the widget (or of the
virtual view, for a `Slider` thumb), and checks that `ViewCapture` reports no
text aspect for the canvas-drawn text. The drawn text is the value the widget's
API documents as drawn: the hint, the title, the badge number, the label
formatter's output. Pixels are not read.

Cases:

*   `TextInputLayout` with `hint = "Email"`: empty; with helper text; focused
    with a placeholder; with input text.
*   `CollapsingToolbarLayout` with `title = "Settings"`, then retitled.
*   `BadgeDrawable` with number 3 attached to a plain `ImageView`; on a
    `BottomNavigationView` item with numbers 3 and 1000.
*   `Slider` from 0 to 10 at value 5 with a label formatter (`"$5"`) and
    `LABEL_VISIBLE`, then moved to 7; the same slider with `LABEL_GONE`.

#### Results

| Widget and state                       | Drawn                      | Accessibility node                                                                               |
| :------------------------------------- | :------------------------- | :----------------------------------------------------------------------------------------------- |
| `TextInputLayout`, empty               | `Email`                    | field text `Email`, hint text `Email`                                                            |
| ... with helper text                   | `Email`                    | text and hint text `Email, Required`                                                             |
| ... focused, with a placeholder        | `Email`                    | text `Email, you@example.com`, hint text `Email`                                                 |
| ... with input text                    | `Email`, above the input   | text `me@example.com, Email`, no hint text (in 1.14.0, text `me@example.com`, hint text `Email`) |
| `CollapsingToolbarLayout`              | `Settings`, then `Profile` | layout content description `Settings`, then `Profile`                                            |
| `BadgeDrawable` on a plain `ImageView` | `3`                        | nothing                                                                                          |
| ... on a navigation item               | `3`                        | item content description `Home, 3 new notifications`                                             |
| ... number 1000                        | `999+`                     | `Home, More than 999 new notifications`                                                          |
| `Slider` with formatter                | `$5`, then `$7`            | thumb content description `Value, $5`, then `Value, $7`                                          |
| `Slider`, `LABEL_GONE`                 | nothing                    | thumb content description `Value, 5`                                                             |

None of the drawn texts is captured as a text aspect.

Answers:

1.  Every widget fills its node without app code, except a badge attached to a
    plain View, whose node gets nothing.
2.  Only the `CollapsingToolbarLayout` title is exposed exactly as drawn, and
    the `TextInputLayout` label only while the field has no helper text and is
    empty (or, with the Material Components 1.14.0 release, holds input, as the
    hint text). Otherwise the drawn text is joined with other text (helper text,
    placeholder, input), wrapped in a localized sentence (`3 new
    notifications`, `Value, $5`), or not present at all. The slider exposes its
    value even when no label is drawn.
3.  Where the text is exposed, it follows state changes.

#### Decision

Accessibility is not used as a source of canvas-drawn text:

*   It does not satisfy condition 2 in general, and recovering the drawn text
    from a sentence or a joined string means parsing each widget's format, a
    case-by-case hack ([overview.md R4]).
*   Even where it is exact, the capture cannot tell from the node that a content
    description is drawn text: the same field holds descriptions that apps
    write and that are never drawn. Telling them apart needs to know the widget.
*   It gives no position beyond the node's bounds.

### Widely used libraries

What stays a limitation is canvas drawing in arbitrary custom Views. Widely used
libraries that draw on the canvas, such as Material Components, are supported by
library adapters (see [Material capture](material_capture.md)). An adapter
checks a widget's type at compile time (`is TextInputLayout`, not a class name
string) and reads the widget's public API (for example
`TextInputLayout.getHint()`). Each library is first measured to find every path
by which it draws on the canvas, and adapters cover those paths; see
[TODO](TODO.md#support-widely-used-libraries-that-draw-on-the-canvas).

### Experiment: Material inventory

#### Research question

Material Components is the first library to support with adapters (see
[Widely used libraries](#widely-used-libraries)). A search of the Material
source finds two internal helpers that draw text on the canvas,
`CollapsingTextHelper` and `TextDrawableHelper`. Both are `@RestrictTo`, so an
adapter cannot use them; it has to use the public widgets that draw through
them. The questions are:

1.  Which public widgets and options draw text that the capture does not
    report (the "Not captured" column below), and is each of them explained by
    one of the two helpers?
2.  Is there any other path, inside Material or inherited from a library that
    Material builds on?

#### Design

`MaterialCanvasTextInventoryTest` shows Material widgets with their text options
set, under the Material 3 theme. For each scene it draws the content view into a
canvas that records the characters of every text-drawing call (`drawText`,
`drawTextRun`, `drawTextOnPath`, and markers for `MeasuredText` and
`drawGlyphs`, which carry no characters). The recorded text that no captured
text aspect contains is the result: text drawn outside the text layout of a
`TextView`.

The recording canvas needs a software draw, which can differ from hardware
rendering. Two checks guard the method: every captured text must also be
recorded, so the canvas sees what `TextView`s draw, and no View in the scene
may be drawn through a layer, whose drawing would bypass the canvas. Both hold
in every scene. The recording canvas is used only in this experiment, not by
the capture.

#### Results

| Scene                                                                                                                                      | Not captured               | Drawn by                                   |
| :----------------------------------------------------------------------------------------------------------------------------------------- | :------------------------- | :----------------------------------------- |
| `MaterialToolbar` title and subtitle, `BottomAppBar` title                                                                                 | nothing                    |                                            |
| `MaterialButton`, extended and plain FAB, `MaterialButtonToggleGroup`                                                                      | nothing                    |                                            |
| `MaterialCheckBox`, `MaterialRadioButton`, `MaterialSwitch`, `SwitchMaterial` labels                                                       | nothing                    |                                            |
| `Chip`, closable `Chip`, `ChipGroup`                                                                                                       | nothing                    |                                            |
| `BottomNavigationView`, `NavigationRailView`, `TabLayout`, `NavigationView` menu and header                                                | nothing                    |                                            |
| `MaterialTextView`, `MaterialCardView`, `Snackbar` text and action                                                                         | nothing                    |                                            |
| `SearchBar` hint                                                                                                                           | `Search mail`              | the hint of the SearchBar's own `TextView` |
| `TextInputLayout` label: empty, with input, helper text, error, counter, prefix and suffix, outlined, disabled, focused with a placeholder | `Email` in every state     | `CollapsingTextHelper`                     |
| Exposed dropdown menu label                                                                                                                | `Fruit`                    | `CollapsingTextHelper`                     |
| `CollapsingToolbarLayout` title and subtitle                                                                                               | `Settings`, `Account`      | `CollapsingTextHelper` (one for each)      |
| `BadgeDrawable` on a plain View (number, text), on navigation items, on a tab                                                              | `3`; `New`; `3`, `7`; `12` | `TextDrawableHelper`                       |
| Standalone `ChipDrawable`                                                                                                                  | `Drawn chip`               | `TextDrawableHelper`                       |
| `Slider` and `RangeSlider` labels with `LABEL_VISIBLE`                                                                                     | `5`; `2`, `8`              | `TooltipDrawable`, `TextDrawableHelper`    |
| `Slider` with the default floating label, not touched                                                                                      | nothing                    |                                            |
| ON/OFF text of `SwitchMaterial` and `MaterialSwitch` with `showText`                                                                       | `OFF`; `NO`                | AppCompat `SwitchCompat`                   |

The placeholder of a focused `TextInputLayout`, its helper text, error,
counter, prefix, and suffix are `TextView`s and are captured.

Answers:

1.  Every Material text that the capture misses is drawn by one of the two
    helpers, through six public entry points: 1) the `TextInputLayout` label
    (including the exposed dropdown menu), 2) the `CollapsingToolbarLayout`
    title, 3) its subtitle, 4) `BadgeDrawable`, 5) the `Slider` and
    `RangeSlider` value labels, and 6) a standalone `ChipDrawable`. A `Chip`
    View turns its drawable's text off and draws it in its `TextView`.
2.  One more path is inherited: both Material switches extend AppCompat's
    `SwitchCompat`, which draws the ON/OFF text itself. It belongs to an
    AppCompat adapter, not a Material one. No `MeasuredText` or glyph calls
    were recorded.

A side finding for hint capture: `TextInputEditText.getHint()` returns the
`TextInputLayout` label, although the field does not draw it, so hint capture
must not trust `getHint()` for such a field. The Material adapter declares that
it owns that hint (see
[Material capture](material_capture.md#hints-of-fields)).

#### Not covered

*   Dialogs and pickers in their own windows (`MaterialAlertDialogBuilder`,
    `MaterialDatePicker`, `MaterialTimePicker`, bottom sheet dialogs) were not
    shown; the source search finds no other canvas text in them.
*   Containers whose text is in child Views (`SearchView`, carousel, lists,
    docked and floating toolbars, side sheets) were not shown separately.
*   Canvas-drawn images and glyphs are not inventoried yet.

### What covers it instead

For canvas drawing that no adapter covers, screenshots taken during interaction
tests can be given to a multimodal model that is asked what looks different.
This is a separate layer outside the oracle's verdict
([overview.md Verification Scope](../overview.md#verification-scope)), and it
covers canvas-drawn content of every kind, which the capture does not.

## Hints hidden behind an overridden `getHint()`

### What is not captured

The hint capture reads `TextView.getHint()`, which a library may override. A
Material `TextInputEditText` inside a `TextInputLayout` whose label is enabled
returns the layout's label, which the field does not draw; the Material adapter
therefore owns that field's hint (see
[Material capture](material_capture.md#hints-of-fields)). If the app sets a
hint on such a field after the layout took over its hint, the field draws that
hint under the label, but `getHint()` still returns the label. The hint is not
captured.

### Why

The framework draws the field's own hint, which only `TextView.getHint()`
returns, and the override hides it. The other sources do not show it either:
the accessibility node reports the label, and the field the framework draws
from is private ([overview.md R4]). Observing the drawing instead, by drawing
the field with and without its hint color, misses hints drawn in the background
color, changes the `TextView`, and costs a render per field
([text_capture.md](text_capture.md#decisions), D10).

### Consequence

`TextInputLayoutHintTest` records the case
(`textInputEditTextWithAHintSetAfterItIsAdded_drawsAHintThatIsNotCaptured`).
The `TextInputLayout` documentation asks for the hint to be set on the layout,
so apps rarely do this. When the legacy screen does it and the migrated screen
draws the same placeholder, the diff sees it only on the migrated side.

## Compose text ellipsized at its start or in its middle

### What is not captured

A Compose text laid out with `TextOverflow.StartEllipsis` or
`TextOverflow.MiddleEllipsis` that is ellipsized hides some of its characters
behind an ellipsis at its start or in its middle. Its text is reported as
unverified with the reason "text is ellipsized at its start or in its middle".
Text ellipsized at its end (`TextOverflow.Ellipsis`) is captured, and so is
every ellipsis of a `TextView`.

### Why

The text that such a line displays depends on which characters the ellipsis
hides. `TextLayoutResult` tells whether a line is ellipsized
(`isLineEllipsized`), and for an ellipsis at the end, where the visible
characters end (`getLineEnd` with `visibleEnd`). For an ellipsis at the start or
in the middle, the hidden range is known only to the `android.text.Layout` that
Compose draws with (`getEllipsisStart` and `getEllipsisCount`), which Compose
does not expose ([overview.md R4]). Guessing the range from the line's width
would report text that may not be drawn ([overview.md R2]). A `TextView` exposes
its `Layout`, whose text already has the ellipsis in place, so the View side
has no such limit.

### Consequence

`ComposeTextInkTest.startEllipsisIsUnverified` records the case. When the
legacy and the migrated screens both ellipsize a text at its start or in its
middle, the diff cannot compare the text's content and position. This
limitation is to be removed when a public way to observe the hidden range is
found.

## Compose layers whose settings cannot be read

### What is not captured

A Compose graphics layer drawn through an offscreen buffer cuts off whatever
its descendants draw outside it (see
[Experiment: offscreen layers in Compose][offscreen-layers-compose]).
Whether a layer uses an offscreen buffer depends on its compositing strategy,
alpha, blend mode, color filter, and render effect. The capture reads them only
for layers set up by `Modifier.graphicsLayer(...)` with parameters and by the
modifiers built on it (`alpha`, `rotate`, `scale`, `clip`, `blur`). For any
other layer it does not know whether the layer cuts:

*   a layer set up by the block form `Modifier.graphicsLayer { ... }`, which
    includes the layers of many Material and animation components;
*   a layer a parent layout places a child with (`placeWithLayer` in a
    `Layout`'s placement), which includes every item of a lazy list
    (`LazyListMeasuredItem.place` places each item with a layer);
*   a layer a custom layout modifier places its content with
    (`Modifier.layout { ... placeWithLayer(...) }`);
*   an explicit `GraphicsLayer` passed to `placeWithLayer`.

A node whose visible part differs depending on whether such a layer cuts it is
reported with its uncut visible part and `ComposeNode.visibilityUnverified`, and
its text aspect is reported as unverified with the reason "visibility depends on
a graphics layer whose offscreen buffer is unknown". A node that lies inside
the layer is not affected, because the cut would not change it.

The alpha of such a layer, which the opacity of the texts and images in it
needs, is a different matter. On Compose 1.13 and later the capture reads it
for every layer, from Compose's internal `NodeCoordinator.alpha` (the alpha the
layer was last given), so the opacity of a text or an image under a block-form
layer, under a layer a parent placed it with, or in a lazy list item is
captured. Before Compose 1.13 it is read only for the layers whose settings are
read, and the opacity is otherwise unobservable ([text_capture.md][opacity]).
The alpha alone does not tell whether the layer cuts, so the visibility stays
unverified as described above on every Compose version: the capture does not
assume `CompositingStrategy.Auto` for a layer whose strategy it cannot read.

In a Compose-to-Compose comparison only, the capture runs the block of
`Modifier.graphicsLayer { ... }` again and decides the layer from what the
block sets, marking the nodes it cuts as recomputed (see
[Visibility capture: Implementation and spec][recomputed-layers]). The other
kinds of layers above stay unknown there too.

Not covered at all: a `GraphicsLayer` that a modifier records and draws itself
(`drawWithContent { layer.record { drawContent() }; drawLayer(layer) }`). It is
not a layer of the layout tree, so the traversal does not see it, and a cut by
its offscreen buffer is not modeled.

### Why

The layer object (`OwnedLayer`, implemented by `GraphicsLayerOwnerLayer`) holds
its `GraphicsLayer` in a private field. The bridge reads only what is reachable
at compile time ([overview.md P7]); private members cannot be, and reflection is
not allowed ([overview.md R4]). The following were tried:

*   **The layer's `GraphicsLayer`.** The field is private in
    `GraphicsLayerOwnerLayer`. Reading it was the earlier reflective
    implementation, which this design replaces.
*   **The coordinator's layer block.** `NodeCoordinator.layerBlock` is
    protected, and `explicitLayer` and the shared `graphicsLayerScope` are
    private. Alpha alone cannot decide: alpha 0.5 does not cut with
    `ModulateAlpha`, and alpha 1 cuts with `Offscreen` or a color filter.
*   **Running the block of `Modifier.graphicsLayer { ... }` again.** The
    block is reachable from its modifier (`BlockGraphicsLayerModifier`), and
    Compose runs it again itself for semantics. Its result can differ from
    what the layer was last given when the block reads a value that is not
    snapshot state. The alpha the layer was last given would show most such
    changes, but it is private in Compose 1.11 and 1.12
    (`NodeCoordinator.lastLayerAlpha`); the internal `NodeCoordinator.alpha`
    exists only from Compose 1.13, where the capture reads it for the opacity,
    but the other settings the block gives stay unchecked there too. In an
    experiment on Compose at tip of tree, 17
    screens of Material components and animations (181 aspects) had 18 such
    layers; treating them as unknown changed no aspect, since nothing was drawn
    outside them.
*   **The node of `Modifier.graphicsLayer(...)` with parameters.**
    `SimpleGraphicsLayerModifier` is a private class, compiled package-private,
    so its fields cannot be read even through the bridge. Its element is read
    instead through the public `InspectableValue` contract.
*   **Inspectable values of every placing modifier.** A modifier element that
    does not list its own inspectable values gets them from Compose's default,
    which reads its fields by reflection (`tryPopulateReflectively`). The
    capture therefore inspects only an element of the same type as the one the
    public `Modifier.graphicsLayer(alpha = 0.5f)` returns, and never other
    modifiers.
*   **Placement code of a layout.** A layer block passed to `placeWithLayer`
    inside a `Layout` or a layout modifier is a local value of that code; no
    API keeps it apart from the coordinator's protected `layerBlock`.
*   **The rendered `RenderNode`.** A `GraphicsLayer` records into a
    `RenderNode` that is drawn into the parent's display list. No public API
    lists the render nodes under a View.

Even for the layers whose settings are read, the reading is a workaround: it
depends on how Compose behaves, not on a contract, as explained in
[Why layer detection is a workaround][layer-workaround].

Assuming the default (`Auto`, no effects) for unknown layers, as the earlier
fallback did with `alpha < 1`, would be a guess. Whichever way the guess is
wrong, the error reaches the diff: a wrong cut drops or trims a node that is
drawn, and the diff reports its text as missing; a missed cut keeps a node that
is not drawn, and the diff reports its text as unexpected. Neither direction is
safe, so the dimension is dropped for the affected nodes ([overview.md R2],
[P5]).

### Consequence

`ComposeTraversalLayerPixelTest` records the cases
(the `...ButIsUnverified` cases of the block form,
`layerPlacedByParentLayoutIsUnverified`,
`layerFromCustomLayoutModifierIsUnverified`,
`lazyColumnDraggedItemTranslatedOutsideSlotIsUnverified`,
`unknownLayerDoesNotAffectChildInsideIt`, `textCutByUnknownLayerIsUnverified`).
Only content that extends outside such a layer is affected; for a lazy list
item, that is content drawn outside the item's bounds (for example, a
drag-to-reorder row translated past its `LazyColumn` slot via
`Modifier.graphicsLayer { translationY = ... }`). The limitation can be
removed if Compose exposes a layer's compositing settings, or the layer block
a layout placed a child with.

## Affordances do not decide the verdict

### What is not checked

Affordances are captured, paired, and compared (see
[Affordances](diff.md#affordances)), but their findings are report-only: the
report lists them apart (`DiffReport.affordances`), and no affordance finding
makes a report `MATCHED`, `UNMATCHED`, or `UNVERIFIED` (unless strict
accessibility mode is on; see [Accessibility](accessibility.md), or both
captures assert a Compose-to-Compose comparison; see
[Compose-to-Compose comparisons][compose-to-compose]). Three values
decide apart from them: the `enabled` and `focused` state of overlapping
actionable elements that take a click, a long click, or text (see
[Enabled and focused state](diff.md#enabled-and-focused-state)), and the toggle
state of checkables (see [Toggle state](diff.md#toggle-state)). So the following
are not checked unless a UI action trace exercises them:

*   a click target that disappears, or one that appears;
*   the enabled state of an element without an overlapping actionable partner,
    or of a non-clickable child toggle inside a disabled `ViewGroup`;
*   a migrated checkable without a legacy partner (for example nested Compose
    checkables, or a custom View that draws its check in `onDraw`): it makes no
    deciding finding, whereas an unpaired legacy checkable is `UNMATCHED`
    (either as missing, or as `the migrated screen does not expose a toggle
    state here` when the migrated screen draws and takes a click at its place;
    `UNVERIFIED` over an unobserved node; see
    [Toggle state](diff.md#toggle-state));
*   the kind of a toggle: a checkbox replaced by a switch with the same state
    is matched;
*   long click, scroll, and edit.

Some interactions are not captured at all, so they are not even reported:

*   Actions other than click, long click, scroll, and edit. The capture reads
    only `isClickable`, `isLongClickable`, `isScrollable`, and `isEditable`, so
    swipe to dismiss, drag and drop (`ACTION_DRAG_*`), and custom accessibility
    actions are out of scope.
*   Text links (a `ClickableSpan`, a `LinkAnnotation`) and selectable text
    (`textIsSelectable`, `SelectionContainer`). Neither side captures them as
    affordances, so a migration that drops a link or text selection is not
    reported.

### Why

This is a limitation of matching affordances across two toolkits. The
accessibility contract records flags and a merge structure, and these differ
between the toolkits for the same behavior:

*   **A View flag is not an effect.** `View.isClickable` is set to swallow
    touches (a scrim, a card, a fragment root) and by platform defaults (an
    `ImageButton` without a listener). The Compose idioms for the same behavior
    (`pointerInput`, a Material 3 `Card` or `Surface` without `onClick`) set no
    click semantics. The View screen then has a click affordance that the
    Compose screen does not have, and a sighted user sees no difference.
*   **Merging differs.** A View settings row with a listener and a child
    `CheckBox` reports two nodes: the row, with a click and no toggle state, and
    the checkable `CheckBox`. The idiomatic Compose row is `toggleable` and
    merges both into one node. The report-only diff then lists the `CheckBox`
    as missing. The toggle state check pairs checkables with checkables only,
    so there the `CheckBox` meets the row.

Which element is the control (the row or its `CheckBox`; a scrim that swallows
taps or one that lets them through) cannot be decided from the two node trees
without inferring roles from widget kinds, which the capture does not do
([overview.md P2]). Whether an element responds is left to the UI action
traces, which act on both screens and compare what follows.

### Experiment

*   **Equivalent pairs.** Of 34 pairs of idiomatic, equivalent View and Compose
    screens (scrims, cards, settings rows, buttons, links, text fields, lists,
    toolbars, tabs, and selectable text), 11 had an affordance `UNMATCHED`. None
    of the 11 differs for a sighted user on the captured screen. In two of them,
    where the Compose screen draws only a background in place of a clickable
    View, the screens differ only if content below would take the tap, which
    only a trace that taps there can tell.
*   **Real-world pages.** In 230 real-world app screens surveyed, 67% have at
    least one of these patterns in their accessibility trees.
*   **Pairs of real-world captures.** Of the 34 page profiles with both a View
    and a Compose capture, 22 report different numbers of affordances.
*   **Toggle state.** A later experiment paired the checkables of 30 pairs of
    equivalent toggles (lists, settings rows, radio groups, chips, nested and
    moved checkables) and of the 34 pairs above by their position alone and
    compared their states: no false report at mdpi, xhdpi, and xxhdpi, and
    every flipped state found. That check therefore decides (see
    [Toggle state](diff.md#toggle-state)). The enabled state is not part of
    toggle pairing (a `CheckBox` inside a disabled `LinearLayout` is still
    enabled in its node info); it is compared apart on actionable elements that
    take a click, a long click, or text (see
    [Enabled and focused state](diff.md#enabled-and-focused-state)). Not tested:
    `ToggleButton` and `MaterialButtonToggleGroup` against `SegmentedButton`. A
    legacy checkable without a partner is `UNMATCHED` (as missing, or as an
    unexposed toggle state where the migrated screen draws and takes a click at
    its place; `UNVERIFIED` over an unobserved node): no reading of the rule
    gave a false `UNMATCHED`; for a migrated checkable every reading gave a
    false report (nested Compose checkables; a custom View that draws its check
    in `onDraw`), so it keeps making no finding.

## Content descriptions do not decide the verdict

### What is not checked

Content descriptions are captured, paired, and compared, but every finding is
report-only (see [Content descriptions](diff.md#content-descriptions), unless
strict accessibility mode is on; see [Accessibility](accessibility.md), or both
captures assert a Compose-to-Compose comparison; see
[Compose-to-Compose comparisons][compose-to-compose]). So a
migration that changes, drops, or adds the description of an element is not
`UNMATCHED` for it; the report shows the difference.

Not captured at all:

*   Descriptions of virtual nodes that a View adds with its own accessibility
    node provider (`ExploreByTouchHelper`), such as the close icon of a
    Material `Chip`, the thumbs of a `Slider`, or the days of a calendar. The
    capture reads one node info per View (see
    [TODO](TODO.md#read-the-virtual-nodes-of-a-views-accessibility-provider)).
*   The state description, and the text a screen reader builds from a merged
    node's children. (In a Compose-to-Compose comparison the state description
    of each Compose node is captured and decides; see
    [Compose semantics](diff.md#compose-semantics).)

### Why

*   **The wording is free per implementation.** A View `Toolbar` navigation
    button says "Navigate up" by default, while the `IconButton` a developer
    writes for a Compose top app bar commonly says "Back". Both are correct,
    and deciding on paired descriptions would report such pairs as `UNMATCHED`
    on many screens.
*   **Deciding on paired descriptions protects little.** A description that is
    dropped, or moved to a child node of another size, has no partner, and a
    description without a partner cannot decide: the two toolkits put content
    descriptions in different places. A View widget often sets its label as its
    description (each item of a `BottomNavigationView`, each tab of a
    `TabLayout`), a developer repeats a text as its description while the
    Compose item has no content description and a screen reader speaks its
    text, and a View row may carry the joined texts of its children where
    Compose merges the children. Comparing what is spoken would need the text a
    screen reader builds from each tree, which neither toolkit exposes as a
    contract.

### Experiment

Of 30 equivalent scenes, 6 had a description on one screen only, and a rule
that drops descriptions equal to a text drawn under their node left 2 of them
(see [Content descriptions](diff.md#content-descriptions)). Paired descriptions
never differed in an equivalent scene, which used the same wording on both
sides; 7 of the 12 mutants changed descriptions only through unpaired ones.

## Images turned by other angles

An image that its View, its node, or an ancestor turns by an angle that is not
a multiple of 90 degrees (`android:rotation="45"`, `Modifier.rotate(45f)`), or
skews, or shows in perspective (`rotationX`, `rotationY`) is unverified
("image is rotated by an angle that is not a multiple of 90 degrees"): its
pixels do not fall on the window's pixel grid, and the aspect is an
axis-aligned box. Turns by multiples of 90 degrees and mirrors are captured as
shown ([Image capture: Turned and mirrored images][turned-images]).

## Icons drawn without a drawable

### What is not captured

An icon that a custom View draws in `onDraw`, with `Canvas.drawPath` or a
bitmap that no public getter names, has no candidate in either tier of the
image capture (see [Image capture](image_capture.md#drawable-tier)). Nor does
an icon that a `ViewGroup` draws as its foreground or through another getter
than its background: only a `ViewGroup`'s background can be drawn without
drawing the `ViewGroup`, which draws its children and may make a Compose host
among them lay out.

### Why

The View capture observes drawables that the View's API names, by changing
them and drawing the View again ([P1]); a View that draws on the canvas directly
gives it nothing to change. Intercepting the canvas is not done, as for text
(see [Canvas-drawn content](#canvas-drawn-content)).

### Consequence

When the Compose screen draws such an icon with `Icon` or `Image`, the diff
reports an unexpected image, which keeps the screens from matching: a reviewer
sees the difference rather than a silent match.

## Windows

### What is captured

A screen is every window that belongs to the activity of the captured View:
its own window, dialogs shown from the activity, and popups attached to any of
them (`ScreenWindows`). Positions are screen pixels
([glossary](glossary.md#screen-pixels)).

### What is not captured

*   **Windows of other processes.** The capture lists only the windows that
    the app's own process added (`WindowInspector.getGlobalWindowViews`); it
    does not look at process ids. A `Toast` and the soft keyboard (IME) are
    drawn by other processes on a device and are not Views of the app under
    Robolectric, so they never appear in that list. Static screen capture
    (`ScreenCapture`) does not include toasts; during an interaction trace,
    toast texts are recorded as side-effect facts by `SideEffectCollector`
    ([Interaction traces](diff.md#interaction-traces)).
*   **The framework's floating text toolbar.** The popup of a floating
    `ActionMode` (Cut, Copy, Paste, Select all, Autofill...) is the platform's
    UI, and each toolkit decides on its own when it shows: a tap on a focused
    `EditText` only moves the cursor, while the same tap on a focused Compose
    text field opens the toolbar through Compose's platform `TextToolbar`; its
    items depend on the clipboard and the autofill service. The capture leaves
    out a sub-window whose content holds the View that the framework tags
    `floating_toolbar` (`ScreenWindows.isFrameworkTextToolbar`), and the
    migration gate does not judge it. It is still a window for touches and
    focus, as on a device, and its window index is skipped in the capture, so
    node ids stay those of target resolution. Compose Foundation's own context
    menu (a Compose `Popup`) is not the framework toolbar and is captured.
*   **Windows of another activity.** A window whose token is not the activity's
    is left out, so a window left behind by an earlier activity of the same
    test process does not enter the capture. An activity shown over another
    is captured from its own window only.
*   **Below API 29.** `WindowInspector.getGlobalWindowViews` exists from
    API 29, and the capture does not reach into the framework's
    `WindowManagerGlobal` ([overview.md R4]). Below API 29, only the window of
    the given View is captured; the evaluation runs at API 34.

### Where Robolectric differs from a device

*   **Window placement.** Robolectric places a window at the `x` and `y` of
    its parameters and ignores its gravity, so a dialog that asks to be
    centered is at `(0, 0)`, the top left of the screen, at its wrap-content
    size, on both toolkits (a View `AlertDialog` and a Compose `Dialog` alike,
    `ScreenWindowsTest`). Two captures taken under Robolectric stay
    comparable, but a capture does not place a dialog where a device would. A
    window as wide as the screen centers its content itself, as a Compose
    `Dialog` without the platform default width and a sheet do, and that
    centering is captured (`WindowEndToEndTabletTest`: a 640 dp sheet on an
    800 dp screen).
*   **Sub-window order.** The window manager raises a popup right above the
    window it is attached to. The capture keeps the order windows were added
    in, so a dialog shown while a popup of the activity is open is listed under
    the popup. The order only sets the window index; nothing is decided from
    it.
*   **Dim.** A dialog window asks the window manager to dim what is behind it
    (`FLAG_DIM_BEHIND`); nothing renders that dim under Robolectric, so the
    ink of the activity behind a dialog is undimmed there.

### What is compared behind a window

The content behind a dialog, a sheet, or a popup is captured and compared as it
is ([overview.md: Other rules](../overview.md#other-rules): each content itself
is compared, not the composited screen). Nothing is marked covered, and the dim
is not compared: `WindowEndToEndTest` checks that a text behind a dialog matches
the same text behind a Compose dialog, and that a dialog migrated without the
screen behind it reports that screen as missing. Interactions reach only the top
window, which is what a user can touch; that is a concern of interaction traces,
not of the capture.

### Consequence

Dialogs, sheets, menus, and dropdowns are compared with the rest of the screen,
and so is what is behind them; toasts are not part of static screen captures,
and are compared instead as side-effect facts in interaction traces. A
`BottomSheetDialogFragment` shows a `BottomSheetDialog`, which is what the
tests show, since the fragment needs a `FragmentActivity`.

## A clip on an ancestor of an image

### What is not captured

An image is the node's own drawing after the node's own clip (see
[Image capture](image_capture.md#the-images-own-clip)). A clip that an
ancestor sets is not part of the image: `Box(Modifier.clip(CircleShape)) {
Image(...) }` gives a square image although the screen shows a disc, and so
does an `ImageView` inside a `CardView` or a `ViewGroup` with
`clipToOutline`. The visible part of the node still cuts the image's ink box,
with rectangles (see [Visibility capture][clipped-elements]).

### Why

The renderer clips the image either way, but the capture cannot tell which
ancestors' clips the other toolkit expresses on the image itself. Applying
every ancestor's clip to every image would make the same `ShapeableImageView`
match both a clipped `Image` and a square `Image` in a clipped `Box`, while a
`Box` clip usually clips more than the image. Which is right cannot be read
from the pixels without guessing ([overview.md R2]).

### Consequence

A `ShapeableImageView` migrated to a square `Image` in a clipped `Box` is
reported on the fingerprint, although the screens look the same;
`ImageEndToEndTest.clipOnAParentOfTheImage_isUnmatchedOnTheFingerprint` pins
it. Migration advice: when the View clips the image (`ShapeableImageView`,
`clipToOutline` on the `ImageView`), clip the `Image` with `Modifier.clip`,
not its container.

## A clip set by a `graphicsLayer` block

### What is not captured

The Compose capture reads a node's own clip from `Modifier.graphicsLayer(...)`
with parameters, which `Modifier.clip` and `clipToBounds` are built on. A clip
set with the block form, `Modifier.graphicsLayer { clip = true; shape =
CircleShape }`, is not read, and the image is captured unclipped.

### Why

The block's values are reachable only by running the block again on a scope of
the capture's own, as the visibility capture does for the compositing values
(see [Compose layers whose settings cannot be read][unknown-compose-layers]).
The alpha from the block can be checked against the layer's last alpha, but no
public or internal value tells whether the layer is clipping, so a block whose
clip changed since the last frame could not be caught.
`Modifier.clip` is the idiom for clipping an image; the block form can be read
later if a check becomes available.

### Consequence

`ComposeImageClipTest.clipSetByAGraphicsLayerBlock_isNotRead` pins it. A
`ShapeableImageView` migrated to an `Image` clipped by a `graphicsLayer` block
is reported on the fingerprint. Migration advice: use `Modifier.clip(shape)`.

## Images that stay unverified around a clip

*   **`CircleImageView`** (de.hdodenhof) and similar Views draw a
    `BitmapShader` circle in `onDraw`; hiding the drawable changes nothing, so
    the image is unverified ("image view draws nothing"). Migrate the drawable,
    not the View: the Compose `Image` of the same bitmap with `Modifier.clip`
    is captured, and the View side stays unverified rather than matched.
*   **`ShapeableImageView` with a stroke.** The stroke is drawn over the
    drawable with an anti-aliased edge, which the color-filter model of the
    differential drawing rejects: the image is unverified ("image does not
    draw as its color filters predict").
*   **A path outline.** An `ImageView` with `clipToOutline` whose outline is
    a path (`Outline.setPath`) is unverified ("image is clipped by an outline
    that cannot be read"); the public API gives only rectangles and round
    rectangles.
*   **A clip rotated or scaled relative to the image.**
    `Modifier.clip(CircleShape).scale(0.5f)` places the clip's outline in
    another frame than the paint node's; the image is unverified ("image clip
    is rotated or scaled").

## A `drawWithContent` modifier that records into a `GraphicsLayer`

### What is not observed

A Compose `DrawModifierNode` that records its content into a remembered
`GraphicsLayer` during `drawWithContent` — for example
`backdrop.layer.record { this@drawWithContent.drawContent() }; drawLayer(backdrop.layer)`
(used for backdrop blur / glassmorphism effects such as ImageToolbox's
`AppBackground`, or shareable screenshot cards such as Wikipedia's
`YearInReviewShareCard`).

### Why

`ComposeImageCapture` isolates each `DrawModifierNode`'s own drawing by running
`draw()` on `OwnDrawingScope`, whose `drawContent()` is a no-op so children are
excluded. Because a draw lambda is opaque and cannot be inspected before
execution without reflection ([overview.md R4]), re-running `draw()` during
capture invokes `layer.record { drawContent() }` with an empty `drawContent()`,
overwriting the remembered `GraphicsLayer` with blank pixels. Nearly every
standard Compose draw modifier (`background`, `border`, `drawBehind`,
`drawWithCache`) also calls `drawContent()`, so skipping modifiers that call
`drawContent()` is not viable.

### Consequence

Capture does not crash (`ComposeToComposeEndToEndTest.imageToolboxRecordLayerDrawWithContent_doesNotCrashCapture`),
and texts, images, affordances, and semantics remain unaffected. In
Compose-to-Compose comparisons, both sides observe the same blank layer so no
false positive is produced, but visual regressions inside the recorded backdrop
layer itself are not observed (backdrop blur and translucent compositing are
already out of scope). Screens that depend on preserving a remembered
`GraphicsLayer` across capture steps can exclude that subtree with
`verifierSkip`.

## One drawable that draws several images

### What is not paired

One drawable may draw what the other screen draws as several images: the
progress drawable of a `RatingBar` draws all its stars, which a Compose screen
usually draws as one `Icon` per star. The pairing of images and drawables pairs
each aspect with at most one other aspect, and a drawable's fingerprint
describes all its ink, so none of the `Icon`s pairs with it.

### Consequence

The Compose stars are reported as unexpected images. A migration that changes
the number of stars is still reported, but an equivalent one is not matched.
Splitting a drawable into the images it draws would need to know where one
image ends, which the pixels do not tell without guessing ([overview.md R2]).

## A one-pixel difference of a small icon's ink box

### What is not matched

The same vector icon drawn by both toolkits whose ink boxes differ by one pixel
at an edge, on a small icon. A fingerprint is taken over each side's own ink
box, so a box one pixel wider or taller rescales the 6 x 6 grid, and the cells
along the far edges move by about a third of a cell on an icon of 18 px. In a
tablet bookmark screen, `ic_edit_24` has a box of 19 px on the View screen and
18 px on the Compose screen, one pixel lower at the top and one to the left at
the right; one corner cell differs by 4 levels of alpha, the colors by none. The
coverage rule for anti-aliased edges allows at most 3 levels on a small image
(`ImageDiff.COVERAGE_LEVELS_MAX`; see [Diff: Images](diff.md#images)), so the
fingerprint is `UNMATCHED`, a component difference of two images that look the
same.

### Why

The cap of 3 levels keeps an icon turned by 180 degrees, which differs by 4
levels, from matching (`ImageDiff.COVERAGE_LEVELS_MAX` and the measurements in
[Diff: Images](diff.md#images)); raising it is not an option. Comparing over a
common box needs fingerprints that the capture does not record yet: each image
padded with transparent pixels on each subset of its edges, more data and more
passes over the pixels on the Compose side ([overview.md R5]). A scratch
experiment found a rule that would accept these pairs and none of its mutants;
it is kept with the open decision in the
[TODO](TODO.md#tolerate-a-one-pixel-difference-of-a-small-images-ink-box).

### Consequence

Rare, and seen on small vector icons only: over 7 icons at 7 sizes and 4
integer densities, the scratch experiment found 3 such pairs of 196. Each is
one fingerprint finding on an icon that a reviewer sees as the same on both
sides.

## Translucent colors are compared as set

### What is not compared

A translucent text or image is composited with what is below it on the
device: `#DE000000` (87% black, the `textColorPrimary` of AppCompat) over a
white page draws the same pixels as the opaque `#FF212121`. The capture does
not read the background. It reports the text color as the code sets it (the
`TextView`'s current text color, the resolved Compose color, each with its
alpha; see [Color](text_capture.md#color)) and an image's own pixels, without
what is under them (see [Image capture](image_capture.md)). The diff therefore
compares two texts with different alphas by their set colors, and reports
`#DE000000` against `#FF212121` as `UNMATCHED` on the color although their ink
over white is the same; the same holds for an image's fingerprint at another
alpha.

### Why

*   Backgrounds are out of scope (see
    [overview.md](../overview.md#verification-scope)): the oracle does not
    capture what a text or an image is drawn over, so it cannot composite the
    set color with it. Reading the backdrop would need a rendering of the
    screen without the text, per text, which is the per-node re-rendering the
    scope rules out ([overview.md R5]).
*   The set color is what the code declares, on both toolkits, and it is what
    the color compares equal to on every backdrop: a translucent color kept
    as translucent draws the same over a white page, a gray card, and a dark
    theme, while its opaque composite does only over the backdrop it was
    computed for. A migration that keeps the declared color is matched
    everywhere; one that bakes in a backdrop is reported.

### Consequence

A migration that replaces a translucent color by its composite over the page
is reported on the color, though a sighted user sees no difference on that
page; a migration should keep a translucent color as it is declared. The
reverse case, the same color over a different backdrop, is not reported, since
the backdrop is a background.

## Lists without the collection contract are not grouped

### What is not checked

The crossing check (see
[Lists and their entries](diff.md#lists-and-their-entries)) knows a list only
when the node declares itself a collection to accessibility services. A list
built from plain containers (a `LinearLayout` of rows, a `ScrollView`, a
`Column`, a `Column` with `verticalScroll`) declares nothing, so moving a text
between its rows, or into or out of it, is reported only through the text's
position. A list on one screen only checks nothing either: a `RecyclerView`
migrated to a `Column` is not grouped on the Compose side, and a text inside a
list without a partner is not checked against any list, even one that is
paired (a carousel `RecyclerView` inside a row against a `Row` with
`horizontalScroll`, or two `RecyclerView`s against one `LazyColumn`).

Lists are paired by the texts and images they hold, so a list that holds none
of the paired content on one side has no partner: a carousel whose only card
moved out of it into its row is not paired, and the card is not checked on
`list`. A `LazyColumn` that holds as many rows of each of two `RecyclerView`s
is not paired either, so a header moved into it is not checked.

A text moved from one entry of a list to another is reported only, on
`list entry`, and does not decide: the entries of a list without declared items
are its child nodes, which a lazy item with two root nodes or a header splits
(see [Lists and their entries](diff.md#lists-and-their-entries)).

### Why

The collection contract is the only structural signal that both toolkits give
for the same kind of group without a class name. Pairing a list that holds no
paired content would rest on position alone, which pairs a dialog's list with
the activity's list behind it; an unpaired list checks nothing, which cannot be
a false report. Grouping by container type
(any `LinearLayout`, any scrolling container) would read what a node is, not
what it declares ([overview.md R4]), and a group on one side only cannot be told
from a migration that chose another container for the same rows, which
equivalent screens do.

## A sticky header outside its list is reported

### What is reported

Many View libraries draw a sticky header as an overlay View above the
`RecyclerView`, in the list's parent, outside the list. The Compose equivalent,
`stickyHeader` in a `LazyColumn`, is inside the list. Both pin the header while
the rows scroll, and the two screens draw the same pixels, but the diff reports
the header's text as `UNMATCHED` on `list` (see
[Lists and their entries](diff.md#lists-and-their-entries)): both lists are
paired, and the text is inside the list on one screen only. An empty-state text
overlaid on an empty `RecyclerView` against an `item` of a `LazyColumn` is the
same case.

### Why

In a static capture, the overlay cannot be told apart from a row's text or
button moved out of the list at the same place, which the check exists to
catch: that text no longer scrolls with its row. No special rule is added for
headers, since telling them apart would read what a node is ([overview.md R4])
rather than what it declares. `CollectionsTest` and `CollectionEndToEndTest`
keep the case as an expected difference, and `CollectionExperimentTest` counts
it as a false report.

## Migration gate

### What is not judged

*   **The root's own drawing.** The migrated root is the container the
    migration fills, so it is not judged. A background, or canvas drawing of
    a root that is a custom ViewGroup, is not seen by the gate (backgrounds
    are out of scope for the diff as well).
*   **Views added to a Compose host outside the composition.** App code can
    reach the host as a plain `ViewGroup` (`LocalView.current`, the child of a
    `ComposeView`) and call `addView`. Such a View is attached but never laid
    out or drawn by Compose: in an experiment a `TextView` added this way stayed
    0 x 0 after settling, and after the app laid it out itself it still drew no
    pixel, since the host draws only its layout nodes. The gate does not enter a
    host's View children (Compose's own Views are there), so it does not report
    such a View; reporting it would report pixels that are not drawn.
*   **Held captures of a trace.** A held screen is a moment in a gesture, and
    its diff is report-only; it is not gated. A held screen that does not
    settle while the finger is down is not captured, and only a report-only
    note says so ([diff: Interaction traces](diff.md#interaction-traces)).
*   **Windows that code opens.** Dialogs, popups, and menus are listed with
    their verdict without deciding unless the caller declares them gated,
    since they are not under the migrated root.

### Where the root matters

A View `Snackbar` that app code shows (for example from a shared utility)
attaches to the nearest `CoordinatorLayout` or to `android.R.id.content`.
With `android.R.id.content` as the root, it is a View under the root while it
is shown, and the gate fails at that step. A task declares a narrower root,
or lists the Snackbar's class as a declared exclusion when the project
accepts it. The same holds for chrome that the migration keeps as Views, such
as a toolbar inside the root.

## Declared exclusions under Robolectric

Under Robolectric a `WebView` is laid out at 0 x 0, so the capture never sees
it and records no excluded region for it; a `WebView` against
`AndroidView(WebView)` therefore matches without being listed. The migration
gate walks Views of any size, so it still reaches the embedded `WebView` and
allows it by the class list. Play services `MapView` and `AdView` are not
available to the tests of this repository's Bazel build; their default entries
are checked by name, and the matching by `SurfaceView`, `TextureView`, CameraX
`PreviewView`, and app subclasses.

## Accessibility traversal order is not compared

TalkBack's exact reading order depends on complex, undocumented framework
heuristics, Android OS version, and user accessibility settings. The verifier in
v1 compares focus stops flattened by content and position rather than enforcing
strict traversal index sequences (see [Accessibility](accessibility.md)).

## A focusable View that groups nothing

### What is not checked

The focus stops of a View screen never start at a View that is only
`focusable` (R14, [Accessibility: Focus Stop Model][focus-stop-model]):
it groups nothing, its words go to the stop that encloses it, and its children
that speak are stops of their own. Two kinds of such Views are expected to be
stops for TalkBack:

*   **A focusable leaf**: in a site-permissions screen, a focusable legacy
    button without a click is folded into the header's stop, so the migrated
    button, which clicks, has no partner and is reported as a new element;
*   **A focusable container that does not scroll**: in a watchlist screen, a
    focusable, non-clickable log row is three stops on the View screen, one per
    text, against one merged stop on the Compose screen.

TalkBack's source counts a focusable node as actionable, as it does a clickable
one, so TalkBack is expected to focus both, but this is not confirmed: no
TalkBack run on an emulator has checked these cases yet.

### Why

R14 exists for focusable scroll containers: a `ScrollView` is focusable, and
the texts inside it are stops of their own
(`scrollViewWithFittingContentGivesOneStopPerText`). Letting other focusable
Views group would rest on TalkBack's behavior for them, which no test has
measured ([overview.md R1]). R14 is kept until the emulator check; the change
is ready in the
[TODO](TODO.md#let-a-focusable-view-without-children-be-a-focus-stop).

### Consequence

Focus stops are captured only with `-Dui_verification.accessibility=true` and
decide the verdict only in strict accessibility mode
([Accessibility](accessibility.md)). There, a migration that keeps such a View
focusable as a merged Compose node, or replaces it with a clickable one, can
be reported as a stop difference although TalkBack may read both screens the
same.

## Motion that frames cannot show

Frame sampling ([Regression checks of motion](regression_motion.md)) captures
the screen at fixed offsets of the virtual clock while a step settles, with the
same capture as a settled screen. It therefore sees motion only in what that
capture reads: the position, size, and presence of each element, and the
opacity of texts and images (set through `Modifier.graphicsLayer(...)`
arguments, or on Compose 1.13 and later through any layer). Two kinds of
motion stay outside it for good. A project that needs them checks them with
screenshot tests at fixed frames, next to the verifier.

Infinite Compose animations are not among them: they run while frames are
sampled (see
[Regression checks of motion: Infinite animations][infinite-animations]).
What such an animation changes only in pixels (the arc of an indeterminate
`CircularProgressIndicator`, the brush of a shimmer placeholder) stays unseen
for the reason of the fades below.

### Fades through a graphics layer

#### What is not captured

Before Compose 1.13, the alpha of a fade that runs through the block form of a
graphics layer: `AnimatedVisibility` with `fadeIn` or `fadeOut`, `Crossfade`,
`Modifier.graphicsLayer { alpha = ... }`. On every Compose version, how such a
fade shows on what is neither a text nor an image (a background, a border, a
custom drawing), and View alpha drawn into a hardware layer that a parent
changes. The positions, sizes, and presence of the faded elements are captured
in every frame; only how transparent they are is not.

On Compose 1.13 and later, the opacity of the texts and images under such a
layer is captured in every frame, from the alpha the layer was last given
(`NodeCoordinator.alpha`, see [Text capture: Opacity][opacity]), so a fade of
texts or images is seen and a changed fade of them is reported.

#### Why

It is the same case as background, border, and custom `onDraw`: the value
exists only inside the drawing. A block-form layer keeps its alpha in a lambda
that runs at draw time; before Compose 1.13, the alpha it last gave the layer
is private, and reading it would need reflection ([overview.md R4]). Rendering
each node to measure its alpha is too expensive per frame ([overview.md R5])
and is a pixel check ([overview.md R2]).

#### Consequence

A fade alone of what the capture has no opacity for, with nothing moving or
appearing, gives frames that are all the same, so a step that only fades keeps
no frames and a changed fade is not reported. A fade combined with a slide or a
size change is checked through the slide or the size.

### Ripples and other RenderThread animations

#### What is not captured

Animations that run on the RenderThread rather than on the UI thread's clock:
the hardware ripple of a click (`RippleDrawable` on a hardware canvas,
`RenderNodeAnimator`), and Compose ripples drawn through it.

#### Why

Robolectric does not run a RenderThread, so these animations do not advance
with the virtual clock; on a device they run outside the views the capture
reads. A ripple also changes only pixels, never a position, size, or text, so
even a device capture would see it only as a screenshot.

#### Consequence

A ripple keeps a frame pending without drawing anything the capture reads;
frame sampling drops those frames because they equal the settled screen. A
missing or changed ripple is not reported.

## Callbacks at the end of a View animation

### What is not run

By default, `View.onAnimationStart` and `View.onAnimationEnd` of a View that
runs a legacy `android.view.animation.Animation`. Robolectric steps such an
animation on its own frames (`ShadowView`) and clears it at its end without
calling these methods; a listener set on the `Animation` itself is called. What
an app or a library does there does not happen: `SwipeRefreshLayout` reports
that its spinner reached the refreshing position from its spinner's
`onAnimationEnd`, so its `OnRefreshListener` is never called after a pull,
though the spinner shows (`TracePullToRefreshEndToEndTest`).

`-Dui_verification.real_view_animations=true` runs these animations in the
View's draw, as a device does, and both methods are called
([View animations](test_kit.md#view-animations)). It needs API 33 or later,
native graphics, and Robolectric 4.17 or later, and is off by default so that
the default captures stay as they were.

### Why

The methods are protected framework methods, and calling them would need
reflection ([overview.md R4]); the animation is run by Robolectric, not by the
oracle. Robolectric runs Android's own draw (its real draw traversals) only from
API 33 and from Robolectric 4.17.

### Consequence

Without the property, a pull to refresh in a `SwipeRefreshLayout` is compared
by its spinner only: the content that the refresh would load never comes on the
legacy screen, nor on a migrated screen that keeps the layout. A migrated
screen that refreshes by other means (a Compose `PullToRefreshBox`, whose
`onRefresh` runs) shows the refreshed content against a legacy screen that does
not. Capture both apps with the property to compare it.

## Gestures that a trace does not send

### What is not compared

A trace step compares how both apps respond to its own gesture, at its
target's center (or at a row drag's anchor). By default nothing else is sent
to a target: a reorder handle that takes every touch in the legacy row and
lets a tap through to the migrated row's click area, or a View tooltip
(`setTooltipText`, which the explorer does not offer as a long press) that the
migration dropped so that a long press clicks instead, differ on gestures that
no trace sends.

`-Dui_verification.gesture_probes=true`
([Gesture probes](trace_explorer.md#gesture-probes)) sends them: each target of
the legacy traces also gets the tap or the long press that its step does not
send, and the response decides. Even with it:

*   only the targets of the traces are probed, at the point where their step
    touches them (the target's center, or a row drag's anchor); other points,
    and elements that no trace names, are never probed;
*   only taps and long presses are probes; swipes and drags, which move
    content by an amplitude, are not, and neither are fields, scrolls, a click
    at an edge anchor, or a drag from an edge of its target;
*   a capture with probes cannot be sharded.

### Why

What a target responds to is compared by real input, not by its declared
flags or touch regions, which are report-only
([Affordances do not decide the verdict][affordances-limitation]).
Each probe is a fresh launch with its trace's earlier steps replayed, which
the default presubmit budget (about 80 traces) does not leave room for, so
the probes are opt-in and the default captures are those without them.

### Consequence

Without the property, a migration that answers a tap or a long press that no
trace sends differently is not reported. Capture both apps with the property
to compare it.

## Differences that follow from an earlier difference

### What is not decided

Which difference of a trace follows from an earlier one. Once a step ran on
both sides with different outcomes, the later steps start from different
states, and each difference they show is reported and decides as its own
finding, also when it is only a consequence of the first one. For example, in a
notes app a long press opens the editor on the migrated app only (a real
difference); the next swipe then lands on the editor's field and focuses it,
which is reported as well. The diff narrows this in two kinds of steps only
([Diff: Interaction traces](diff.md#interaction-traces)):

*   a migrated target that is not found, a scroll that applies on one side
    only, different actions, or an exception of the migrated app only stops
    the comparison: the later steps are not compared;
*   after a step that the migrated app did not run (its target matched several
    elements), the later steps are report-only (**the first divergence
    decides**).

### Why

Telling a consequence from a second, independent change needs a model of the
app: which state each step reads and writes. The verifier has no model of the
app; it compares what both apps show and do after each step.

### Consequence

The verdict of a trace is not changed: the first difference already makes it
`UNMATCHED`. What is overstated is the count of findings and of `UNMATCHED`
steps, which a reader of the report has to trace back to the earliest step
that differs.

## A fixed set of gestures, each with one amplitude

### What is not compared

A trace sends only the actions of `UiAction`: a tap (`Click`, `Toggle`), a long
press, text set into a field, the field's IME action, a swipe in one of four
directions, a drag, and a back press ([Touch dispatch](touch_dispatch.md)).
Each gesture has one shape:

*   a swipe sweeps at least 70% of its container and half of the window along
    its direction; a swipe to the start or end is flung, a swipe up or down is
    held still before the finger lifts;
*   a long press holds past the long-press timeout by 256 ms, and a scroll or
    a drag keeps the finger down for at most 432 ms, less than that timeout;
*   a drag moves by the vector of its `DragSpec`; the explorer drags a list row
    down by 1.25 rows only ([Trace explorer: Action
    model](trace_explorer.md#action-model)).

So a partial swipe (a row swiped part of the way to reveal its actions, a
swipe that stops before a dismiss threshold), a short scroll, a drag after a
long press, a double tap, a pinch or any gesture of two fingers, and input
from a keyboard, a D-pad, a mouse, or a stylus are not sent, and a migration
that answers them differently is not reported. Gesture probes
([Gestures that a trace does not send](#gestures-that-a-trace-does-not-send))
add a tap and a long press on the traced targets, no other gesture or
amplitude.

### Why

One shape per gesture keeps both apps under the same input, and each shape is
the one a user makes for the action's purpose (a row swipe is a flick, a
scroll ends where the finger stops). How far a swipe that stops must go to
dismiss a row is a framework-internal distance (half the `RecyclerView`'s width
for `ItemTouchHelper`, a fixed distance for `SwipeToDismissBox`) that no user
sees: equivalent screens differ there, so it is treated as unobservable
([Touch dispatch: Decision](touch_dispatch.md#decision), item 7).

### Consequence

A hand-written trace chooses the target, the direction, and a drag's vector;
it cannot choose a swipe's amplitude or speed. A threshold of a migrated
gesture handler is compared only on whether the one shape crosses it.

## Touch slop and fling velocity

### What is not compared

*   **Touch slop.** A tap and a long press send `DOWN` and `UP` at one point,
    a swipe sweeps most of its container, and the explorer's drags move by
    more than a row. No synthesized gesture moves by about the touch slop, so
    a finger that drifts during a tap, and a migrated handler whose slop
    differs from the toolkit's, are not compared.
*   **How far past the slop a drag starts.** Every swipe and drag first moves
    one pixel past the touch slop, one frame after `DOWN`
    ([Touch dispatch: Gesture shape](touch_dispatch.md#gesture-shape)). A View
    container whose child takes `DOWN` (`ScrollView`, `RecyclerView`,
    `NestedScrollView` with clickable rows) drops the whole move that crosses
    the slop, Compose's `scrollable` and a container that takes `DOWN` itself
    drop only the slop, so after the move past the slop they scroll one pixel
    apart. A real finger's first move past the slop lands a few pixels past it
    (more for a fast flick), and on a device the intercepting View container
    scrolls those few pixels less than Compose; this is not reproduced.
*   **Fling velocity.** A row swipe is released at one velocity, its distance
    over 20 frames of 16 ms, with `UP` right after the last `MOVE` and no idle
    frame between them (`TouchSimulator.GestureRelease.FLING`). That velocity
    is above the escape velocity of `ItemTouchHelper` and the velocity
    threshold of Compose's anchored dragging. Scrolls and drags hold the finger
    still until the velocity is zero, so no fling momentum follows them: how
    far a list flings, and where it snaps after a fling, are not compared.

### Why

The touch slop and the fling thresholds are framework constants and internal
state, which equivalent screens may differ in without a user noticing; one
fixed timing gives both apps the same velocity. Holding scrolls still keeps
their settled position deterministic
([Diff: Interaction traces](diff.md#interaction-traces), held screens). The
move just past the slop is the start of a finger at rest: a constant speed
from `DOWN` jumped a whole step (75 px on `phone_compact`) in the first frame,
and the intercepting View container scrolled 43 to 80 px less than an
equivalent Compose list, a difference made by the simulator, not by the apps.
How many pixels past the slop a real finger's first move lands depends on the
finger's speed, which no trace models.

### Consequence

A migration whose fling threshold differs is reported only when the one
row-swipe velocity falls between the two thresholds; a slower or a faster
fling, and a fling of a scrolling list, are never sent. A migration from an
intercepting View list to Compose scrolls one pixel further in a trace, within
the position tolerance, where a device shows a few pixels more. A release
within the frame of the last move happens on a device too, so a race that it
exposes is a real one (for example, a queued `snapTo` canceling a swiped row's
return animation).

## Lifecycle changes are not in the traces

### What is not compared

A trace has no action for a change of the activity's lifecycle: rotation or
another configuration change, process death and restore from the saved state,
going to the background and back, or a resize in multi-window. Each display
profile is a separate launch under its own qualifiers, not a change during a
trace ([Display profiles](diff.md#display-profiles)). A migration that loses
state on recreation (a `remember` where the legacy View saved its state, a
dropped `onSaveInstanceState`) is therefore not reported.

### Why

`UiAction` holds what a user does on the screen: touches, text, the IME action,
and back. A lifecycle change goes through the seam's activity scenario, not
through the screen, and how to apply it to both apps alike has not been
designed or measured.

### Consequence

State that only a recreation or a return from the background tests is
outside the verdict; a project checks it with its own lifecycle tests next to
the verifier.

## Outputs that no capture observes

### What is not compared

The facts of a step are started intents, the activity's finish and result,
toasts, clipboard text, network connections (report-only), the seam's state
probes, and exceptions ([Diff: Interaction traces](diff.md#interaction-traces)).
Other outputs are not recorded:

*   **Haptic feedback** (`View.performHapticFeedback`, Compose
    `LocalHapticFeedback`).
*   **The keyboard a field asks for**: its action key (Search, Done, Next,
    Go: `EditorInfo.imeOptions`, Compose `KeyboardOptions.imeAction`) and its
    keyboard type (`inputType`, `KeyboardOptions.keyboardType`), except
    whether it is a password field. `PerformImeAction` sends the field's own
    action, so what the app does on it is compared, not which key shows it.
*   **The caret and the selection** of a field: where the cursor is after a
    tap, and which characters are selected. The field's text and whether it is
    focused are compared.

### Why

None of them reaches what the capture reads: haptics and the keyboard are
system services outside the app's screen, and the caret is drawn by the text
field without a value that the screen capture records.

### Consequence

A migration that drops a vibration, shows Done where the legacy field showed
Search with the same handler, or places the caret elsewhere matches.

## Scroll chains replayed on taller profiles

### What is not compared

Traces that the explorer synthesizes, auto traces and the traces that a
coverage exploration suggests, are planned on the first display profile (the
reference) and replayed on the other profiles
([Trace explorer](trace_explorer.md); [Trace coverage: Checking the suggested
traces](trace_coverage.md#checking-the-suggested-traces)). A scroll swipe
sweeps a share of its container and of the window, so on a taller viewport
(`phone_tall` against `phone_compact`) it moves the content further. After a
chain of scroll steps, a later step's target can then be scrolled off the
screen on that profile:

*   an auto trace replayed there has a legacy step whose target does not
    resolve: a trace error on that profile. The steps before it keep their
    verdict, and the later steps are not compared on that profile;
*   a suggested trace is replayed on every profile before it is written
    (`SuggestedTraceCheck`). It keeps its steps, and on that profile only the
    steps before such a step run (`stepsOn`, for the legacy and the migrated
    app alike); the reference profile runs the whole trace.

A scroll whose content fits on a profile is not this case: it does not apply
there (`NOT_APPLICABLE`), and the trace goes on
([Diff: Interaction traces](diff.md#interaction-traces)).

### Why

A trace names its targets by identity, not by position, so that it replays
under any profile; how far a scroll moves the content depends on the profile,
and a trace is planned on one. Exploring every profile
(`-Dui_verification.explore_every_profile=true`, auto traces only) costs one
exploration per profile.

### Consequence

Neither kind of trace is cut this way on the reference profile, where it was
planned. On a taller profile, a cut trace compares only its steps before the
cut: an auto trace with a trace error, a suggested trace without one. The steps
after the cut are not compared on that profile
([TODO](TODO.md#keep-suggested-scroll-chains-on-profiles-that-scroll-further)).

## Soft keyboard (IME) and focus handoff inside `ViewPager2` and `BottomSheet`

### What is not captured

Under the Robolectric backend, tapping an editable field focuses it in the
app's window, and `SetText` / `PerformImeAction` deliver text and editor
actions directly. Real Android soft-keyboard (`InputMethodManager`) lifecycles
are not simulated:

*   no IME window opens or resizes the activity window (`adjustResize` window
    insets);
*   no `InputMethodManager` focus-handoff / window-relayout cycle runs when
    tapping a Compose text field (`OutlinedTextField` / `BasicTextField`)
    inside a `ViewPager2` (which wraps an internal `RecyclerView`) or a
    `BottomSheetDialogFragment`.

### Why

On a device, the IME runs in a separate process and coordinates window insets
and focus with the window manager and `InputMethodManager`. Robolectric does
not run a system IME process or dispatch real `adjustResize` relayout passes
when focus moves to an `AndroidComposeView`. In addition, hosting a child
fragment standalone inside a full-screen `FragmentActivity` (rather than inside
its real parent `ViewPager2` or `BottomSheetDialogFragment`) does not exercise
parent-container focus or measurement interactions.

### Consequence

A migration where an `OutlinedTextField` briefly opens the soft keyboard and
immediately loses focus on the first tap inside a settled `ViewPager2` page or
`BottomSheetDialogFragment` will still pass under Robolectric.

**Recommended practice:**

*   When migrating a child fragment that is reused across multiple hosts (such
    as a `ViewPager2` tab and a `BottomSheetDialogFragment`), prefer testing it
    inside its real parent host (or using `ConstrainedHeightHost` for
    `AT_MOST` / `WRAP_CONTENT` sheet containers) rather than only in a
    standalone `MATCH_PARENT` shell activity.
*   Whenever a migrated screen contains an editable text field inside a
    `ViewPager2` or `BottomSheet`, run a quick focus smoke check on a real
    device or emulator (see [Capture backends](device_backend.md)) to verify
    that the first tap keeps focus and keeps the soft keyboard open.

[P1]: ../overview.md#design-principles
[P5]: ../overview.md#design-principles
[affordances-limitation]: #affordances-do-not-decide-the-verdict
[clipped-elements]: visibility_capture.md#decision-1-clipped-elements-are-not-captured
[compose-to-compose]: diff.md#compose-to-compose-comparisons
[focus-stop-model]: accessibility.md#focus-stop-model
[infinite-animations]: regression_motion.md#infinite-animations
[layer-workaround]: visibility_capture.md#why-layer-detection-is-a-workaround
[offscreen-layers-compose]: visibility_capture.md#experiment-offscreen-layers-in-compose
[opacity]: text_capture.md#opacity
[recomputed-layers]: visibility_capture.md#implementation-and-spec
[overview.md P2]: ../overview.md#design-principles
[overview.md P6]: ../overview.md#design-principles
[overview.md P7]: ../overview.md#design-principles
[overview.md R1]: ../overview.md#r1-verify-every-hypothesis-with-a-test-not-with-knowledge
[overview.md R2]: ../overview.md#r2-give-up-any-dimension-that-cannot-reach-995-diff-accuracy
[overview.md R4]: ../overview.md#r4-no-reflection-avoid-case-by-case-hacks
[overview.md R5]: ../overview.md#r5-the-compose-side-is-the-performance-budget
[turned-images]: image_capture.md#turned-and-mirrored-images
[unknown-compose-layers]: #compose-layers-whose-settings-cannot-be-read
