# Seam declarations: drawing the oracle cannot see

How a project tells the oracle about content that a View screen draws but that
no public contract exposes, without the oracle reading framework or library
internals ([overview.md R4]). Status: proposal (2026-10-26); one instance exists
(`ExpandableListIndicatorAdapter`,
[image_capture.md](image_capture.md#drawing-declared-by-the-seam)). This page
specifies the general API.

## The problem

The View capture reads public contracts: a `TextView`'s layout, the drawables a
View names through getters, accessibility nodes. Content that a View draws on
its canvas with no such contract has no owner that the capture can ask about:

| Source | Example | Today |
| :-- | :-- | :-- |
| Framework widget, setter only | `ExpandableListView` group indicators (`setGroupIndicator`, `setIndicatorBounds`, no getters); `ListView` dividers | not seen |
| Library widget drawing on the canvas | Material `TextInputLayout` label, `Chip` icons | library adapters ([overview.md R6]) |
| `RecyclerView.ItemDecoration` | dividers, section headers, `ItemTouchHelper` swipe backgrounds drawn in `onDraw`/`onChildDraw` | not seen |
| App custom View | an icon or text drawn in `onDraw` | limitation |

The Compose side does not have this problem: every element that a user sees is
a node with semantics or an image node. So a faithful migration that draws the
element as a node is reported as an unexpected image or text, and a migration
that drops it is not caught. This is not specific to `ExpandableListView`; it
is the general class "drawing without an owner".

The oracle may not solve this by reflection ([overview.md R4]) or by class
names. Three layers solve it instead:

1.  **Library adapters (exists).** For widely used libraries, typed adapters
    with measured formulas over public values ([overview.md R6]).
2.  **Seam declarations (this page).** For framework widgets and app Views,
    the app, which knows what it set, declares it. Only the app has this
    knowledge without reading internals.
3.  **A generic fallback (to measure).** Ink that a ViewGroup draws over its
    children could be found by comparing the window's rendering with a
    reconstruction from the children's own drawing (public `View.draw`). It
    would cover dividers and item decorations without declarations, but it
    redraws parts of the screen ([overview.md R6] step 6 risk) and must be
    measured ([overview.md R1]) before it decides anything; until then it can
    only report.

## API

A seam returns declarations next to its adapters:

```kotlin
override fun declarations(): List<Declaration> = listOf(
  Declaration.image<ExpandableListView>(
    name = "contact expand chevron",
    entries = { list -> list.groupRows() },          // public API only
    region = { list, row -> list.endRange(row, chevronWidth) },
  ),
)
```

`ExpandableListIndicatorAdapter` is today's hand-written form of exactly this
declaration; the API generalizes it so that a project writes data, not capture
code.

### Normative rules

1.  **Capture facts only.** A declaration adds aspects to the screen that
    draws the element. It never removes or hides a captured aspect, never
    changes a verdict directly, and never waives a finding. Hiding content is
    the separate, strict-mode-ignored mechanism of declared exclusions.
2.  **Typed selector.** A declaration names a View type checked at compile time
    (`Declaration.image<ExpandableListView>`) and may filter by public state.
    No class names as strings. A screen with no View of that type (a Compose
    screen) is unaffected.
3.  **Public inputs.** Region and content are computed from the View's public
    API or from the app's own constants (resources, the values the app passed
    to the setter). The oracle supplies no internal values.
4.  **Attachment.** The aspect belongs to the node a user perceives as its
    owner: the list entry a list overlay is drawn over, not the list, so that
    the diff's list-entry check stays meaningful
    ([diff.md](diff.md#lists-and-their-entries)).
5.  **Kinds.** `image` (pixels unobservable, or named by a drawable the app
    provides, whose pixels are then observed like any candidate), `text` (the
    string the app knows it drew), and `drawable` (decoration; pairs only
    images of the other screen). No other kinds.
6.  **Pixel self-check.** At capture, the oracle checks that the declared
    region of the legacy screen holds ink that no captured aspect explains. If
    it does not, the declaration produces an `UNVERIFIED` aspect with the
    reason "declared drawing not found" instead of the declared one. A stale or
    wrong declaration therefore cannot invent an element.
7.  **Visible.** Every applied declaration is listed in the report header with
    the number of aspects it produced, and each aspect records its
    declaration's `name`.
8.  **Grading.** Declarations live in the seam, which is test code. In an
    evaluation the seam is hidden from the candidate, so a candidate cannot add
    declarations; strict mode keeps them (unlike exclusions) because they only
    add facts and are self-checked by rule 6.
9.  **Deterministic.** A declaration is a pure function of the View's state at
    capture time.

### What a project sees

The first capture reports an unexpected image or text on the Compose side that
the developer can see on the View screen. The report says where the View screen
draws ink with no owner (once rule 6 or the fallback exists) and points to this
page. The developer adds one declaration to the seam, recaptures the View
screen, and the element is compared from then on.

## Open questions

*   Rule 6 needs a definition of "ink that no captured aspect explains" that is
    robust to backgrounds and ripples; measure it ([overview.md R1]) on the
    benchmark tasks.
*   Whether layer 3 can make most declarations unnecessary (dividers, item
    decorations), and at what capture cost ([overview.md R5] allows it on the
    View side).
*   Compose has the mirror case only for `Canvas`/`drawBehind` drawing without
    semantics; whether declarations should apply there too.

## TODO entries

Tracked in [TODO.md](TODO.md), "When the oracle is used beyond migrations".

[overview.md R1]: ../overview.md#r1-verify-every-hypothesis-with-a-test-not-with-knowledge
[overview.md R4]: ../overview.md#r4-no-reflection-avoid-case-by-case-hacks
[overview.md R5]: ../overview.md#r5-the-compose-side-is-the-performance-budget
[overview.md R6]: ../overview.md#r6-support-a-library-by-measured-formulas-not-by-redrawing
