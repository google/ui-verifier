# Visibility capture

This document records which UI elements the capture reports as visible, the
reasons behind each rule, and the decisions taken. It is updated whenever a
review or an experiment changes one of them.

## Rules

The capture reports an element only if it can draw on screen. On the View side,
`ViewTraversal` applies these rules; the Compose traversal applies their
counterparts.

| Rule       | An element is not reported when                                 |
| :--------- | :-------------------------------------------------------------- |
| Visibility | it or an ancestor is not `View.VISIBLE` (Compose: not placed).  |
| Alpha      | the product of its alpha and all ancestor alphas is zero.       |
| Clipping   | nothing of it is left after the clips of its ancestors.         |

An element that is covered by another element drawn on top of it (occluded) is
still reported.

For a reported element, the capture records two rectangles in window pixels:

*   `bounds`: the full layout rectangle, ignoring clipping, as the View is
    drawn: mapped by its own and its ancestors' scale, rotation, and
    translation, then the smallest box around it (`ViewToWindow.bounds`). A
    View turned by 180 degrees has the same bounds as unturned; its
    `getLocationInWindow` alone is its far corner.
*   `visibleBounds`: the part of `bounds` left after ancestor clipping.

**Hardware rendering is the reference.** Robolectric can draw a View tree in
two ways: with the native hardware renderer (as `PixelCopy` does), which is how
devices draw, or in software (`View.draw(Canvas)` into a bitmap). When the two
disagree, the capture follows hardware rendering, because that is what users
see. Any part of the oracle that observes pixels in software must check that
its observation does not depend on a case where the two modes differ.

## Screens that mix Views and Compose

`ScreenCapture` is the capture entry point for both screens. It walks the View
tree, and continues inside each View that hosts Compose with the Compose
traversal, starting from the host's visible part. The Views that Compose embeds
(`AndroidView`) are children of the host in the View tree, but Compose places,
clips, and draws them, so the View rules alone report them wrongly: a View
placed outside a Compose clip is reported, and so is a View under
`Modifier.alpha(0f)`. They are therefore captured under the Compose node that
places them, clipped to that node's visible part, and with that node's
uncertain visibility, if any. Compose's own Views under a host draw nothing of
their own and are not reported. `ScreenCaptureTest` checks these cases against
the drawn pixels.

**Captures are taken on settled screens.** Compose lays out a change that does
not resize its host only while the host is drawn, and Robolectric never draws,
so an idle looper is not enough. `ScreenSettle` draws the window in software
until no View asks for a layout or a draw. In `ScreenSettle.settle` the drawing
only runs the pending work and no pixel of it is observed;
`ScreenSettle.settleBounded` compares window pixels across frames only to detect
a frame loop whose screen no longer changes, never to capture an aspect. See
[Capture timing](capture_timing.md) for the order of a capture and what
settling guarantees.

## Clipping and occlusion

The two words describe different things, and the capture treats them
differently.

*   **Clipping**: an ancestor cuts off what an element draws, so the cut-off
    part is never drawn. Examples: a row scrolled out of a `ScrollView`
    viewport; a child placed outside a parent that clips its children.
*   **Occlusion**: an element is drawn, but another element drawn later (higher
    in the Z-order) covers it. Examples: the content under a dialog; a button
    under a full-screen scrim.

## Decision 1: clipped elements are not captured

Only the part of an element that is left after clipping is captured. An element
with nothing left is not reported. Its descendants are still visited, because a
descendant can draw outside it (for example, the child of a zero-size container
whose parent does not clip its children).

### Why

**The oracle compares what the user sees, not the node tree.** What exists
outside the visible area depends on how a screen is implemented, not on what the
user sees:

| Implementation                         | Rows outside the viewport          |
| :------------------------------------- | :--------------------------------- |
| `ScrollView` with a `LinearLayout`     | all laid out                       |
| `RecyclerView`                         | only a few near the viewport exist |
| `Column(Modifier.verticalScroll(...))` | all composed and placed            |
| `LazyColumn`                           | only those near the viewport exist |

Replacing a `ScrollView` of 100 rows with a `LazyColumn` is a correct migration.
If clipped elements were captured, the View capture would have 100 rows and the
Compose capture about 12, and the diff would report the other 88 rows as
unmatched, although the user sees the same screen. The diff would in effect
require the migration to keep the old implementation strategy.

**Capturing clipped elements would hide differences the user does see.** The
two toolkits clip differently by default:

*   View: `clipChildren` and `clipToPadding` are on by default. A child that
    extends beyond its parent is cut off.
*   Compose: a layout does not clip its children unless asked to
    (`Modifier.clipToBounds`, `Modifier.clip`, or a scrolling container, which
    clips to its viewport). A child that extends beyond its parent is drawn.

For example, a badge placed 4 dp outside its parent is cut off in the View
screen and fully drawn in a Compose screen that does not clip. The user sees a
difference. If clipping were ignored, both captures would contain the full badge
and the diff would pass. Capturing `visibleBounds` exposes the difference.

**Content outside the viewport is still verified, by interaction traces.** An
interaction trace that scrolls brings the rows into view, and Steps 1 to 6 of
the [overview](../overview.md) run again on the new screens. This is also the
only way the user can see those rows.

### What to consider

*   **Same viewport on both sides.** Which elements are clipped depends on the
    window size, density, and scroll position. Both screens must be captured
    with the same device configuration and the same scroll state, or clipping
    alone produces differences.
*   **Partially clipped elements.** A row cut in half at the viewport edge is
    reported with a `visibleBounds` smaller than its `bounds`. Both sides must
    compute the visible part with the same rules, which is why the View side
    uses `View.getGlobalVisibleRect` and the Compose traversal uses
    `boundsInWindow` intersected with the visible part of the hosting View.
*   **Rectangles only.** Both computations clip with rectangles. A
    rounded-corner clip (`View.setClipToOutline`,
    `Modifier.clip(RoundedCornerShape(...))`) is treated as its bounding
    rectangle, so the cut-off corners still count as visible on both sides.
    Rotation by an angle that is not a multiple of 90 degrees makes the visible
    part a polygon, and the View side reports its bounding box: never less than
    is drawn, but sometimes more, and a View whose drawn shape is entirely cut
    off can still be reported. See
    [Experiment: rotation](#experiment-rotation); fixing it is a
    [TODO](TODO.md#clip-rotated-elements-with-their-drawn-shape).
*   **Offscreen layers.** Some elements are drawn first into an offscreen
    buffer as large as the element, which cuts off descendants drawn outside
    it although no clip was requested, and the clip computations above do not
    know about it. The View traversal applies this cut-off; see
    [Experiment: offscreen layers](#experiment-offscreen-layers). The Compose
    traversal applies the same cut; see [Experiment: offscreen layers in
    Compose](#experiment-offscreen-layers-in-compose).

## Decision 2: occluded elements are captured

An element covered by another element is reported with its full
`visibleBounds`; occlusion by siblings or by later elements is not subtracted
at capture time.

### Why

**Occluded elements exist symmetrically.** The content under a dialog or a
scrim exists in both the View tree and the Compose tree, unlike the rows of a
lazy list outside its viewport. Capturing it does not create one-sided
elements, so it does not cause the false differences that clipped elements
would.

**Deciding that an element is hidden needs more than geometry.** An element
under another element can still be seen: a translucent scrim lets the content
show through, and a container with no background or a transparent background
hides nothing. Deciding occlusion at capture time would require knowing the
opacity and the actual ink of everything drawn on top. That is error-prone and
would make the capture depend on pixel details that the aspect diffs already
compare in a more targeted way.

**Occlusion matters most for interaction, which is left to interaction
traces.** Whether a covered button can be tapped is decided by Z-order. The
affordance findings do not subtract covered regions and do not decide the
verdict (Step 6 of the [overview](../overview.md)); a trace that taps the
button shows whether it reacts.

### What to consider

*   **Visual differences hidden under an overlay.** If an element under an
    opaque overlay differs between the two screens, the diff still reports the
    difference, although the user cannot see it. This is a false difference, but
    it shows up only for screens captured with an opaque overlay, and the
    element becomes visible once a trace dismisses the overlay.
*   **Z-order must agree with drawing order.** The affordance diff takes the
    Z-order from the tree order: children above parents, later siblings above
    earlier ones. View elevation (`elevation`, `translationZ`) and Compose
    `Modifier.zIndex` change the drawing order among siblings without changing
    the tree order. Such screens are not handled yet.

## Experiment: offscreen layers

### Research question

Decision 1 says an element that is cut off is not captured. Besides explicit
clips, an element can be cut off by an offscreen layer: some elements are drawn
first into a buffer as large as the element and then blended onto the screen,
and whatever their descendants draw outside the element does not fit in the
buffer. Neither `View.getGlobalVisibleRect` nor Compose `boundsInWindow` knows
about this. The questions are:

1.  Does such a layer really cut off descendants drawn outside the element, or
    are they still drawn? If they are cut off, the capture must not report
    them.
2.  Is this Compose-only, or does it happen to Views as well?
3.  Exactly when is an element drawn through such a layer, and where is the
    cut?

### Purpose

Replace an assumption ("an alpha between 0 and 1 cuts off children, in
Compose") with measured rules, and make the View traversal report exactly what
is drawn. The Compose side is measured in [Experiment: offscreen layers in
Compose](#experiment-offscreen-layers-in-compose).

### Design

`ViewTraversalLayerPixelTest` builds small View trees and checks both what is
drawn and what the traversal reports.

**Base scene.** A 50x50 px red child sits at x = 80..130 in a 100x100 px
parent, under a root that does not clip its children. The part of the child at
x = 100..130 is outside the parent; without a layer it is drawn. Each case
changes one thing in this scene.

**Measurements.**

*   **On screen**: whether the part of the child outside the parent is drawn,
    by checking for red just inside (x = 99) and just outside (x = 100) the
    parent's edge.
*   **Reported**: the width of the child's `visibleBounds`. 50 px is the whole
    child; 20 px is only the part inside the parent.

Pixels are taken in both rendering modes that Robolectric supports:

*   **Hardware**: `PixelCopy` of the window, rendered by the native hardware
    renderer (`robolectric.pixelCopyRenderMode=hardware`, the default). This is
    how devices draw, so it is the reference.
*   **Software**: `View.draw(Canvas)` into a bitmap, as the older
    `ViewTraversalPixelTest` does.

**Overlapping rendering.** `View.getHasOverlappingRendering()` is a hint a View
gives about its own drawing. Applying an alpha to each drawing command
separately is wrong when the commands overlap: for a button with a gray
background and black text at alpha 0.5, the background would show through the
text and the overlap would come out darker. So by default (`true`) the
framework draws the whole View opaque into an offscreen buffer and blends the
buffer once at alpha 0.5; that buffer is the layer this experiment is about. A
View whose drawing never overlaps, such as a single image with no background,
can return `false` (or be forced with `forceHasOverlappingRendering(false)`) to
skip the buffer, since the result is the same.

**Cases.** Each case changes one thing in the base scene. They are grouped
by the research question above that their measurements answer:

*   Is the part outside cut off at all (questions 1 and 2): no change (the
    control), and the parent's alpha set to 0.5.
*   When is a layer used (question 3): the parent's transition alpha set to
    0.5; the parent's layer type set to hardware or software at alpha 1; the
    parent's alpha set to 0.5 with `forceHasOverlappingRendering(false)`.
*   Whose layer cuts (question 3): a layer on the child itself (alpha 0.5, or a
    hardware layer type); a grandchild under a parent with alpha 0.5; a 200 px
    ancestor with alpha 0.5 that still contains the whole child.
*   Where the cut is (question 3): the child outside the parent's left edge
    (parent at x = 100..200, child at x = 70..120); a parent scrolled by 40 px
    (child at x = 120..170 in the parent's content, shown at x = 80..130).
*   Whether the cut follows the parent's transform (question 3): the parent
    scaled by 0.5 from its left edge (covering x = 0..50, child at x =
    40..65); the parent rotated by 90 degrees around its center (child moved to
    x = 50..100, y = 80..130); the parent rotated by 45 degrees.

### Results

`View.getGlobalVisibleRect` alone gives 50 px in every case, because it does not
know about layers. The traversal therefore intersects it with the visible
rectangles of the ancestors drawn through a layer (see [Implementation and
spec](#implementation-and-spec)); the "Reported" column is the result.

In the table, "Hardware" and "Software" say whether the part of the child
outside the parent is drawn on screen in that rendering mode. The software
column was recorded with a temporary probe; only the case where the two modes
disagree is kept as a test.

| Change to the base scene         | Hardware  | Software  | Reported       |
| :------------------------------- | :-------- | :-------- | :------------- |
| None (control)                   | drawn     | drawn     | 50 px (whole)  |
| Parent alpha 0.5                 | not drawn | not drawn | 20 px (inside) |
| Parent transition alpha 0.5      | not drawn | not drawn | 20 px (inside) |
| Parent alpha 0.5, no overlapping | drawn     | not drawn | 50 px (whole)  |
| Parent hardware layer, alpha 1   | not drawn | not drawn | 20 px (inside) |
| Parent software layer, alpha 1   | not drawn | not drawn | 20 px (inside) |
| Child's own alpha 0.5            | drawn     | drawn     | 50 px (whole)  |
| Child's own hardware layer       | drawn     | drawn     | 50 px (whole)  |
| Grandchild, parent alpha 0.5     | not drawn | not drawn | 20 px (inside) |
| 200 px ancestor alpha 0.5        | drawn     | drawn     | 50 px (whole)  |
| Parent alpha 0.5, child on left  | not drawn | not drawn | 20 px (inside) |
| Parent alpha 0.5, scrolled 40 px | not drawn | not drawn | 20 px (inside) |

With a transformed parent the edge that cuts moves, so these cases are checked
against the drawn pixels directly:

| Change to the base scene     | Drawn (hardware)    | Reported           |
| :--------------------------- | :------------------ | :----------------- |
| Parent scale 0.5, alpha 0.5  | x = 40..50          | x = 40..50 (10 px) |
| Parent rotated 90, alpha 0.5 | 50..100 x 80..100   | 50..100 x 80..100  |
| Parent rotated 45, alpha 0.5 | in a rotated square | its bounding box   |

At 45 degrees the reported box contains every drawn pixel and extends more than
10 px below them.

Computing the layer rectangle from the View's position and unscaled size, as a
first version did, got the first two wrong: it reported x = 40..65 for the
scaled parent and dropped the child entirely for the rotated one.

The two modes disagree only with no overlapping rendering
(`forceHasOverlappingRendering(false)`): hardware rendering draws the part
outside the parent, and software rendering does not.

Answers:

1.  Yes. The layer cuts off descendants exactly at the edge of the element
    that has the layer, on every side.
2.  Not Compose-only: Views are cut the same way. It is rare on the View side
    only because `clipChildren`, on by default, already keeps descendants
    inside their parents; the cut matters when an ancestor turns it off.
3.  With hardware rendering, a View is drawn through a layer when its layer
    type is not `LAYER_TYPE_NONE` (at any alpha), or when its own alpha times
    its transition alpha is below 1 and `getHasOverlappingRendering()` is true.
    The cut is the View's own area on screen, after scrolling, scaling, and
    rotation. A layer on
    a child does not cut that child, because the child draws only inside
    itself; only the layer of an ancestor cuts. Software rendering differs in
    one case: it uses a layer even when `getHasOverlappingRendering()` is
    false.

### Implementation and spec

*   **Spec.** An element drawn through an offscreen layer clips its descendants
    to its own rectangle, as an explicit clip would. Decision 1 applies: the
    cut-off part is not captured.
*   **View traversal.** `ViewTraversal` keeps, for each View, the intersection
    of the visible rectangles (`View.getGlobalVisibleRect`) of its ancestors
    that are drawn through a layer, and intersects the View's own
    `getGlobalVisibleRect` with it. `getGlobalVisibleRect` applies scale and
    rotation, so the cut follows a transformed layer. A View with nothing left
    is not reported. The layer condition is the hardware one in
    answer 3, read from public framework state (`getLayerType`, `getAlpha`,
    `getTransitionAlpha`, `getHasOverlappingRendering`), never from the class.
*   **Hardware is the reference** (see [Rules](#rules)). With no overlapping
    rendering the traversal follows hardware rendering. Parts of the oracle that
    render Views in software (for example to observe images) can see a cut that
    hardware does not make in that case.
*   **Compose.** See [Experiment: offscreen layers in
    Compose](#experiment-offscreen-layers-in-compose) below.

### Not covered

*   Rotation other than multiples of 90 degrees: the cut is a rotated
    rectangle, and the traversal uses its bounding box, like the rest of the
    traversal. It reports every drawn pixel and some area that is not drawn
    (checked at 45 degrees). See [Experiment: rotation](#experiment-rotation).
*   Views that apply alpha themselves (`onSetAlpha` returning true) skip the
    layer. They are leaf Views such as an `ImageView` without a background, so
    they have no descendants to cut, and the traversal does not need to know.
*   Alpha animations: a running alpha animation can draw through a layer
    (`ViewPropertyAnimator.withLayer` sets a hardware layer type, which the
    rule covers). Captures are taken on settled screens.

## Experiment: offscreen layers in Compose

### Research question

Compose elements are not clipped to their parents by default (`clipToBounds` is
off). However, a graphics layer (for example from `Modifier.alpha` or
`Modifier.graphicsLayer`) creates an offscreen buffer when blending is needed.
`LayoutCoordinates.boundsInWindow` does not know whether a layer is allocated as
an offscreen buffer and does not clip unless `clip = true` was explicitly set.
The questions are:

1.  Does a Compose graphics layer cut off descendants drawn outside the node,
    and under what exact conditions?
2.  How do the different `CompositingStrategy` options (`Auto`, `Offscreen`,
    `ModulateAlpha`) affect the hardware cut?
3.  Whose layer cuts: does a layer cut the node it is on, or only that node's
    descendants?
4.  Does software rendering differ from hardware rendering in Compose?
5.  Where is the cut, and does it follow transforms (scale, rotation)?

### Design

`ComposeTraversalLayerPixelTest` builds Compose trees and checks both what is
drawn and what `ComposeTraversal` reports, following the same base scene as
`ViewTraversalLayerPixelTest`.

**Base scene.** A 50x50 px (25x25 dp at xhdpi) red child sits at x = 80..130 px
(40..65 dp) in a 100x100 px (50x50 dp) parent, under a 100x100 dp root. The
part of the child at x = 100..130 px is outside the parent. Without a layer,
Compose draws it.

**Measurements.**

*   **On screen**: whether the part of the child outside the parent is drawn,
    by checking for red just inside (x = 99 px) and just outside (x = 100 px)
    the parent's edge.
*   **Reported**: the width of the child's `visibleBounds`. 50 px is the whole
    child; 20 px is only the part inside the parent.

Pixels are taken with native hardware rendering (`PixelCopy` of the window, the
reference) and with software rendering (`View.draw(Canvas)` on the Compose host
View).

### Results

`LayoutCoordinates.boundsInWindow` alone reports 50 px (the whole child) in all
cases where `clip = true` is not explicitly set, because it does not model
implicit offscreen layer buffers. `ComposeTraversal` intersects it with the
bounds of ancestor offscreen layers.

| Change to the base scene                        | Hardware  | Software  | Reported          |
| :---------------------------------------------- | :-------- | :-------- | :---------------- |
| None (control)                                  | drawn     | drawn     | 50 px (whole)     |
| Parent `Modifier.alpha(0.5f)`                   | not drawn | not drawn | 20 px (inside)    |
| Parent `graphicsLayer(alpha = 0.5f)`            | not drawn | not drawn | 20 px (inside)    |
| Parent `graphicsLayer { alpha = 0.5f }`         | not drawn | not drawn | 50 px, unverified |
| Parent `Auto` strategy, alpha 0.5               | not drawn | not drawn | 20 px (inside)    |
| Parent `ModulateAlpha`, alpha 0.5               | drawn     | not drawn | 50 px (whole)     |
| Parent `ModulateAlpha` (lambda), alpha 0.5      | drawn     | not drawn | 50 px, unverified |
| Parent `Offscreen`, alpha 1.0                   | not drawn | not drawn | 20 px (inside)    |
| Parent `Offscreen` (lambda), alpha 1.0          | not drawn | not drawn | 50 px, unverified |
| Parent `Auto`, alpha 1.0                        | drawn     | drawn     | 50 px (whole)     |
| Child's own alpha 0.5                           | drawn     | drawn     | 50 px (whole)     |
| Child's own `Offscreen` strategy                | drawn     | drawn     | 50 px (whole)     |
| Grandchild, parent alpha 0.5                    | not drawn | not drawn | 20 px (inside)    |
| 100 dp ancestor alpha 0.5                       | drawn     | drawn     | 50 px (whole)     |
| Parent alpha 0.5, child on left (-15 dp offset) | not drawn | not drawn | 20 px (inside)    |
| Parent identity color filter, alpha 1.0         | not drawn | -         | 20 px (inside)    |
| ... with `ModulateAlpha`, alpha 0.5             | not drawn | -         | 20 px (inside)    |
| ... in a lambda                                 | not drawn | -         | 20 px (inside)    |
| Parent `BlendMode.Src`, alpha 1.0               | not drawn | -         | 20 px (inside)    |
| Parent render effect (blur 1 px), alpha 1.0     | not drawn | -         | 20 px (inside)    |
| Parent lambda whose alpha reads `size`          | not drawn | -         | 20 px (inside)    |

Software rendering was not measured for the cases marked "-".
Only hardware was measured there, because hardware rendering is the reference.

Layers whose settings cannot be read (see "Layer detection" below):

| Change to the base scene                                               | Hardware  | Reported                 |
| :--------------------------------------------------------------------- | :-------- | :----------------------- |
| Parent placed by its layout with a layer, alpha 0.5                    | not drawn | 50 px, unverified        |
| Parent with a custom layout modifier placing with an `Offscreen` layer | not drawn | 50 px, unverified        |
| Same layout layer, child inside the parent                             | drawn     | 50 px, verified          |
| Text overflowing a layout layer                                        | -         | text reported unverified |

With a transformed parent:

| Change to the base scene     | Drawn (hardware)    | Reported           |
| :--------------------------- | :------------------ | :----------------- |
| Parent scale 0.5, alpha 0.5  | x = 40..50          | x = 40..50 (10 px) |
| Parent rotated 90, alpha 0.5 | 50..100 x 80..100   | 50..100 x 80..100  |
| Parent rotated 45, alpha 0.5 | in a rotated square | its bounding box   |

Answers:

1.  **Yes.** A Compose node drawn through an offscreen layer cuts off
    descendants outside its bounds, exactly like a View layer. Because Compose
    defaults to unclipped children, this cut is even more important than in
    Views.
2.  **When is an offscreen layer used in hardware rendering?**

    *   `CompositingStrategy.Offscreen`: always uses an offscreen buffer (even
        at full alpha 1.0f) and cuts descendants.
    *   `CompositingStrategy.Auto` (the default for `Modifier.alpha` and
        `Modifier.graphicsLayer`): uses an offscreen buffer whenever
        `alpha < 1f` (or a non-default blend mode, color filter, or render
        effect is set).
    *   `CompositingStrategy.ModulateAlpha`: modulates alpha directly into draw
        calls without an offscreen buffer, so descendants outside the node are
        drawn, unless a blend mode, color filter, or render effect is set,
        which needs an offscreen buffer under every strategy.
3.  **Whose layer cuts?** Only ancestor layers cut descendants. A layer on a
    child itself does not cut that child, because the child draws inside its own
    layer buffer.
4.  **Hardware vs. software rendering.** Software rendering differs when
    `ModulateAlpha` is used: on a software canvas, Compose falls back to
    `Canvas.saveLayer` for any alpha < 1.0f, cutting off children that hardware
    rendering draws. The traversal follows hardware rendering.
5.  **Where is the cut?** The cut is the node's bounds in window coordinates,
    after applying scale and rotation. Like the View traversal, rotation other
    than right angles is approximated by its bounding box.

### Implementation and spec

*   **Spec.** An element drawn through an offscreen layer clips its descendants
    to its own rectangle.
*   **Compose traversal.** `ComposeTraversal` maintains a `layerClip: PxRect?`
    accumulating the intersection of ancestor offscreen layers. Each node's
    `visibleBounds` is intersected with `layerClip`. A node's own offscreen
    layer is passed down to its children, not applied to the node itself.
*   **Layer detection.** `LayoutNodeBridge.layerClips` walks the
    `NodeCoordinator` chain of each `LayoutNode`. A coordinator's layer does
    not expose its settings, so they are read from what configured the layer,
    without reflection, for `Modifier.graphicsLayer(...)` with parameters, and
    `Modifier.alpha`, `rotate`, and `scale` built on it: the placing modifier,
    found with the public `LayoutInfo.getModifierInfo()`, has the same type as
    the element that the public `Modifier.graphicsLayer(alpha = 0.5f)` returns.
    Its compositing strategy, blend mode, color filter, and render effect are
    read from its public inspectable values, matched by type, and its alpha by
    the name of the value, `alpha`, since several values are `Float`s.

    The decision mirrors `androidx.compose.ui.graphics.layer.GraphicsLayerV29`,
    the internal Compose class that implements graphics layers on Android 10
    (API 29) and later with a platform `RenderNode`: an offscreen buffer is
    used when the strategy is `Offscreen`, when a blend mode, color filter, or
    render effect is set, or when the alpha is below 1 and the strategy is not
    `ModulateAlpha`.
*   **Unknown layers.** Any other layer is unknown: one a parent layout or a
    custom layout modifier places with `placeWithLayer`, and one configured by
    the block form `Modifier.graphicsLayer { ... }`. The block could be run
    again, as Compose does for semantics, but whether the layer still holds
    its result cannot be checked: a block can read a value that is not
    snapshot state, and the alpha the layer was last given, which would show
    such a change, is private in Compose 1.11 and 1.12. Compose 1.13 added the
    internal `NodeCoordinator.alpha`, which the capture reads there for the
    opacity of the texts and images under every layer
    ([Text capture: Opacity](text_capture.md#opacity)); it does not make the
    layer known here, because the alpha alone does not decide the cut (an alpha
    of 0.5 does not cut under `ModulateAlpha`, and an alpha of 1 cuts under
    `Offscreen`), and the strategy, blend mode, color filter, and render effect
    stay private. The capture does not guess `Auto` for them. The
    traversal keeps a second clip for unknown layers. A node whose visible part
    differs with and without that clip is reported with its uncut visible part
    and `ComposeNode.visibilityUnverified`, and its text is reported unverified.
    See
    [Limitations](limitation.md#compose-layers-whose-settings-cannot-be-read).
*   **Recomputed layers (Compose-to-Compose comparisons only).** When the
    capture asserts `compose-to-compose`
    ([diff.md](diff.md#compose-to-compose-comparisons)), the block of
    `Modifier.graphicsLayer { ... }` is run again
    (`LayoutNodeBridge.layerClips(recomputeBlocks = true)`): the block is read
    from its element's inspectable values (`block`, of an element of the same
    type as the public function returns, never of another modifier), and runs
    on a scope that records every value it sets, starting from the defaults and
    sized as the layer. The layer is then decided by the rule above. The
    answer is not trusted, and the layer stays unknown, when the block throws,
    when it sets a value outside the model (the outsets of Compose 1.13), or,
    on Compose 1.13 and later, when the alpha it gives now differs from the
    alpha the layer was last given (`NodeCoordinator.alpha`). Both captures of
    such a comparison run the same code on the same virtual clock, so a block
    that reads a value other than snapshot state reads the same on both sides;
    a migration cannot assume that, and never runs a block. A node that such a
    layer cuts is marked `ComposeNode.layerRecomputed`, written as
    `"layerRecomputed": true` on its capture node, for reports; the diff does
    not read it. A layer that a parent places with `placeWithLayer` has no
    block to read and stays unknown. `ComposeTraversalLayerPixelTest` checks
    the recomputed layers against pixels.

### Why layer detection is a workaround

Compose has no API, public or internal, that returns the compositing settings
of a node's layer. The layer object that holds them
(`GraphicsLayerOwnerLayer.graphicsLayer`) is private, and the block a
coordinator configures its layer with (`NodeCoordinator.layerBlock`) is
protected. Reading either would need reflection, which the UI Verification
Oracle does not allow. The settings are therefore read again from the modifier
that configured the layer, as described above. This depends on two things
that Compose does not promise:

1.  Every call of the public `Modifier.graphicsLayer(...)` with parameters
    returns an element of the same class, and that element lists its values as
    inspectable values.
2.  The layer of a layer modifier is on the coordinator that the modifier's own
    coordinator wraps.

The rest of the bridge only reaches internal members, and the compiler checks
those against the Compose version in use. These two points are behavior, so
a Compose update can break them without breaking the build.
`ComposeTraversalLayerPixelTest` checks each of them against pixels and must be
run after every Compose update. In the code, the functions that rely on them
are marked `@ComposeInternalsWorkaround`, an opt-in annotation, so every caller
states that it relies on a workaround (see
[Compose internals bridge](compose_internals_bridge.md) for the full boundary
and experimental trade-offs).

How common Compose code is handled. In the "Layer settings" column, "read
(point N)" means that the settings are read and that reading them relies on
point N of the two things listed above that Compose does not promise:

| Compose code on the parent                                                      | Layer settings | Child outside the parent |
| :------------------------------------------------------------------------------ | :------------- | :----------------------- |
| `Modifier.alpha(0.5f)`                                                          | read (point 1) | cut off                  |
| `Modifier.graphicsLayer(renderEffect = BlurEffect(1f, 1f))`                     | read (point 1) | cut off                  |
| `Modifier.graphicsLayer { alpha = 0.5f }`                                       | unknown        | unverified               |
| `Modifier.graphicsLayer { alpha = 0.5f; compositingStrategy = ModulateAlpha }`  | unknown        | unverified               |
| `Modifier.graphicsLayer { colorFilter = ... }`                                  | unknown        | unverified               |
| `Modifier.layout { ... placeable.placeWithLayer(0, 0) { ... } }`                | unknown        | unverified               |
| a custom `Layout` that calls `placeWithLayer`                                   | unknown        | unverified               |
| `LazyColumn { item { ... } }`                                                   | unknown        | unverified               |
| `drawWithContent { drawLayer(layer) }` with `rememberGraphicsLayer()`           | not seen       | not modeled              |

Each row except the last two is a case in `ComposeTraversalLayerPixelTest`. The
last row is listed in
[Limitations](limitation.md#compose-layers-whose-settings-cannot-be-read).

A lazy list places every item with a layer from its placement code, so the
settings of that layer cannot be read. Only content that an item draws outside
its own bounds is affected, for example:

```kotlin
LazyColumn {
  item {
    Box(Modifier.height(48.dp)) {
      // Drawn 8 dp below the item. Whether the item's layer cuts it off is
      // unknown, so this text is reported unverified.
      Text("Below", Modifier.offset(y = 56.dp))
    }
  }
}
```

Content inside the item's bounds is not affected, because a layer cuts off only
what is drawn outside it. In practice, the layers that lazy lists use are not
offscreen, so the unverified result loses precision but does not hide a
difference.

## Experiment: rotation

### Research question

`View.getGlobalVisibleRect` returns one axis-aligned rectangle. When a View or
an ancestor is rotated by an angle that is not a multiple of 90 degrees, the
part of the View that is drawn is a polygon. The questions are:

1.  Does the reported rectangle ever miss drawn pixels, or does it only add
    area where nothing is drawn?
2.  How much area does it add, and does the excess grow with nested rotations?
3.  Can a View whose drawn shape is entirely cut off still be reported?

### Purpose

Know what the View traversal reports for rotated Views from measurements, not
from reading the framework source, and decide whether the rectangle model is
enough for now.

### Design

`ViewTraversalRotationPixelTest` builds a 200x200 px root holding a 100x100 px
parent at x, y = 50..150. The root clips the parent's drawing to the parent's
bounds after the parent's rotation. A red child is placed in the parent, and
each case rotates the parent, the child, or both. Pixels are taken with hardware
rendering (`PixelCopy`), which is the reference (see [Rules](#rules)).

**Measurements.**

*   **Drawn**: the bounding box of the red pixels in the root, and their count.
*   **Reported**: the child's `visibleBounds`, converted to root pixels.

**Cases.**

*   Rotated parent: the parent rotated by 45 degrees, a 50x50 child at x =
    80..130 in it, cut by the parent's rotated edge.
*   Rotated child: the same child rotated by 45 degrees in an unrotated parent,
    cut by the parent's right edge.
*   Nested rotations: the parent rotated by 30 degrees and the child by
    another 30 degrees.
*   Rotated child outside the parent's corner: a 40x40 child at x, y =
    -38..2 in the parent, rotated by 45 degrees, so that its drawn diamond
    stays about 5 px outside the parent's corner while its bounding box reaches
    into the parent.
*   Rotated parent outside the root's corner: a 100x100 parent filled by the
    child, at x, y = -92..8 in the root and rotated by 45 degrees, so that its
    drawn diamond stays about 9 px outside the root, which the activity's
    content view clips.

### Results

Rectangles are in root pixels, right and bottom exclusive.

| Case                         | Drawn box (red px)       | Reported (area)           |
| :--------------------------- | :----------------------- | :------------------------ |
| Rotated parent               | (122,86)-(170,135) (980) | (121,85)-(171,136) (2550) |
| Rotated child                | (120,50)-(150,105) (915) | (119,50)-(150,111) (1891) |
| Nested rotations             | (126,77)-(168,125) (906) | (112,66)-(169,134) (3876) |
| Rotated child outside corner | nothing drawn            | (50,50)-(61,61) (121)     |
| Rotated parent outside root  | nothing drawn            | (0,0)-(29,29) (841)       |

Answers:

1.  In every case the reported rectangle contains every drawn pixel (within
    1 px of rounding). The traversal reports too much, never too little.
2.  `getGlobalVisibleRect` clips exactly in the clipping View's own
    coordinates and then takes the bounding box when it moves the result to the
    next ancestor. With only the parent rotated, the box is tight around the
    drawn part, but less than half of it (980 of 2550 px) is drawn. With a
    rotated child, the child's bounding box is clipped instead of the child,
    so the box also reaches past the drawn part (6 px below it). Each rotated
    level adds a bounding box, so nested rotations add more (906 of 3876 px
    drawn, 14 px of excess on the left).
3.  Yes. In both corner cases nothing is drawn, but the View is reported with a
    small `visibleBounds` (11 px and 29 px square).

### Decision

Keep the rectangle model for now. The measured error is one-sided: a drawn
View is never dropped. We also expect rotations by angles that are not
multiples of 90 degrees to be rare on settled screens (they are mostly
animations, which captures avoid); this is an expectation, not a measurement,
and the evaluation tasks will show whether it holds.
The wrong case is answer 3, where a View that draws nothing is reported, and
the excess area in answer 2, which can lower the overlap used to pair aspects.
Clipping with the drawn polygon instead is a
[TODO](TODO.md#clip-rotated-elements-with-their-drawn-shape), to be done when an
evaluation task needs it. The tests keep the current results so that the fix
shows up as a test change.

The Compose traversal has the same question (`boundsInWindow` also returns a
rectangle); the experiment must be run on it too, see
[TODO](TODO.md#clip-rotated-elements-with-their-drawn-shape).
