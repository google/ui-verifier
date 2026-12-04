# Affordance capture

An `AffordanceAspect` says what the user can do with a node and where. The
capture reads it from the accessibility node info that both toolkits give to
accessibility services ([overview.md P2]), and from nothing else: no class
name, role, or listener decides it.

*   **Values.** The actions come from `isClickable`, `isLongClickable`,
    `isScrollable`, and `isEditable`, the enabled state from `isEnabled`, and
    the toggle state from `isCheckable` and `isChecked`. A node with no action
    that cannot be checked has no affordance. A View whose input type is
    `TYPE_NULL` does not offer EDIT, although an `EditText` reports itself
    editable whatever its input type: an `EditText` with `inputType="none"`
    or without a key listener, such as a select-only field that opens a picker,
    takes no typed text, and a text action cannot reach it (the trace executor
    requires a field whose input type is not `TYPE_NULL`), so no explored trace
    types into it.
*   **Views.** `ViewAffordanceCapture` reads `View.createAccessibilityNodeInfo`.
*   **Compose.** `ComposeAffordanceCapture` asks the host's
    `AccessibilityNodeProvider` for the virtual node whose id is the node's
    `semanticsId`, and reads a node that siblings drawn above cover from its
    semantics instead (see [Limits](#limits)). A node merged into an ancestor
    (the text of a clickable row, the `Icon` of an `IconButton`) still has an
    info of its own, but it holds only the node's own semantics, without the
    actions that the ancestor offers, so the ancestor carries the affordance,
    as it does for accessibility services. The root node is described by the
    host.
*   **Order.** `ScreenCapture` reads the affordances after every drawn aspect,
    and lists them last, so that a layout caused by the query (see
    [Side effect](#side-effect)) cannot reach the drawn aspects.

## Region

The region is the info's bounds in the window, and for a Compose node its
touch bounds, which equal the info's bounds unless a sibling covers the node
(see [Limits](#limits)). `AffordanceCaptureTest` checks
each clickable region against the region where taps with a finger click, found
by bisection around every edge to 0.5 px:

*   A View's region is its bounds, clipped by its ancestors.
*   A Compose node's region grows to the minimum touch target (48 dp) around a
    smaller node, and a clip modifier of an ancestor cuts neither the region
    nor the taps. Taps outside the host never reach Compose, so the region is
    clipped to the host's visible part. Where the grown regions of two
    clickable nodes overlap, a tap goes to the nearer node; the region keeps
    the overlap, as the provider reports it, and only the touch target of a
    focus stop is cut there (see
    [Report-only properties](accessibility.md#report-only-properties)).
*   A View that Compose embeds is clipped by the View that holds it.

So a 16 dp clickable `View` and a 16 dp clickable `Box` that draw the same
take taps on different regions. The diff does not report it, since it only
checks that two regions overlap (see [Affordances](diff.md#affordances)).
Equivalent screens (a clickable box, a clickable row with a text, a disabled
and a long-clickable box, a scrolling container, a text field) give regions
that the diff matches, and the same values. The diff only reports affordances
and does not decide the verdict on them (see
[Limitations](limitation.md#affordances-do-not-decide-the-verdict)).

## Side effect

On some Compose versions, the first query of a host asks the host for a layout,
which the next idle or settle runs (`ScreenSettleTest`). Even then, the side
effect cannot make a capture wrong, since affordances are read after every drawn
aspect and a capture is taken only after a settle; see
[Capture timing](capture_timing.md#the-accessibility-query-is-not-read-only).

## Limits

*   A `TouchDelegate`, which extends where an ancestor takes taps for a View,
    is not reflected in the region, which stays the View's own bounds; no test
    covers it. The extra touch target that Compose adds around a small
    clickable is in the region, but a View of the same layout adds no extra
    touch target. Both are why the diff compares regions only by their overlap,
    and leaves where the element really responds to the interaction tests.
*   Equivalent screens can report different flags and a different number of
    nodes for the same behavior: a View that is clickable only to swallow
    touches, or a settings row that Compose merges into one toggleable node.
    The capture records what the contract says and does not decide which node
    is the control; this is why affordance findings are report-only (see
    [Limitations](limitation.md#affordances-do-not-decide-the-verdict)).
*   The capture visits only nodes that are visible. A Compose node whose drawn
    part is entirely clipped away may still take taps, since a clip did not
    cut them in the tests, but it has no affordance.
*   A node covered by another one has its full region and its values, on both
    toolkits; which of the two a tap reaches is left to the diff
    ([Visibility capture](visibility_capture.md)). A View keeps its info under
    any overlay. The provider of a Compose host does not: it leaves out a node
    that later siblings with semantics (a transparent clickable overlay, a
    scrim that takes taps) cover entirely, and cuts the bounds of one covered
    in part. `ComposeSemantics` therefore builds the affordance, the
    description, and the collection flags of a node the provider leaves out
    from the node's semantics, by the provider's rules, and takes every Compose
    region uncut, from the node's touch bounds. `ComposeSemanticsTest` checks
    that all of them equal the provider's for nodes nothing covers;
    `AffordanceCaptureTest`, `ContentDescriptionCaptureTest`,
    `CollectionCaptureTest`, and `ToggleEndToEndTest` check covered and partly
    covered nodes.

## Content descriptions

A `ContentDescriptionAspect` is the description a screen reader speaks for a
node. It is read from the same accessibility node info as the affordance, in
the same pass, and holds the description and the node's visible bounds. It is
an accessibility aspect only: it never decides what a node is, and the diff
never pairs it with drawn text (see
[Content descriptions](diff.md#content-descriptions)).

*   **Views.** `ViewContentDescriptionCapture` reads the info's
    `getContentDescription`, so a widget that sets its own description (the
    navigation button of a `Toolbar`, the overflow button of a menu, the end
    icon of a `TextInputLayout`) is read as a screen reader reads it. No
    `ContentDescriptionAspect` is captured for a View that is not important for
    accessibility (which also covers an ancestor that hides its descendants) or
    not visible to the user.
*   **Compose.** `ComposeContentDescriptionCapture` reads the node's info,
    except for a node that merges its descendants (a clickable row, an
    `IconButton`): Compose moves such a node's description out of its info
    into an extra node that it adds for screen readers and that no layout node
    holds, so the capture reads the node's own `contentDescription`, not merged
    with its descendants, which keep theirs. No `ContentDescriptionAspect` is
    captured for a node without an info, not visible to the user, or whose
    description an ancestor's `clearAndSetSemantics` removed.
    `ContentDescriptionCaptureTest` checks this behavior, which Compose does not
    document.
*   **Blank.** `null`, empty, and blank descriptions are not captured (a screen
    reader ignores them too).
*   **Not captured.** The state description (`getStateDescription`): the
    toggle state is compared from `isChecked` instead (see
    [Toggle state](diff.md#toggle-state)), and no experiment has compared the
    state descriptions of the two toolkits. Descriptions of virtual nodes that
    a View adds with its own accessibility node provider
    (`ExploreByTouchHelper`, for example the close icon of a Material `Chip`):
    the capture reads one info per View (see
    [Limitations][content-descriptions]).

[content-descriptions]: limitation.md#content-descriptions-do-not-decide-the-verdict
[overview.md P2]: ../overview.md#design-principles
