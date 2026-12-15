# Diff

The diff compares the capture of a legacy View screen with the capture of its
migrated Compose screen, aspect by aspect, and reports every aspect as
`MATCHED`, `UNMATCHED`, or `UNVERIFIED` ([overview.md P5]), and lists the
dimensions that the legacy capture does not observe as `UNOBSERVABLE`. It is
pure Kotlin over the aspect schema (`java/.../diff`) and never needs to know
which toolkit, widget, or class produced an aspect ([overview.md P4]).

## Verdicts

A finding is a legacy aspect paired with a migrated one, or an aspect found on
one screen only. It holds one check per compared dimension, such as the first
baseline of a text, and each check has its own verdict:

*   `MATCHED`: both screens report the dimension, and the values agree within
    its tolerance.
*   `UNMATCHED`: both screens report it and the values differ, or the aspect is
    on one screen only (`missing` from the migrated screen, or `unexpected` on
    it).
*   `UNVERIFIED`: at least one screen does not report a value for it.
*   `UNOBSERVABLE`: the legacy aspect does not have the dimension by the
    design of its kind, for example the line count of a collapsed
    `TextInputLayout` label, whose capture knows where the label starts but
    not how its lines break (see
    [Material capture](material_capture.md#decisions), D2 and D3), or the
    legacy capture declares it unobservable for that aspect, for example the
    style of an expanded `TextInputLayout` label.

A finding is `UNMATCHED` if any of its checks is, otherwise `UNVERIFIED` if any
is, and `MATCHED` only if every check is matched or unobservable and at least
one is matched; a finding with only unobservable checks is `UNVERIFIED`. The
screen's verdict combines its findings the same way. An unverified finding
therefore does not make two screens differ, but it keeps them from matching: the
oracle never reports as matched what it did not check.

**Unobservable is not unverified.** The legacy screen is the reference. When
its capture does not observe a dimension by a documented decision, the
migrated screen has nothing to agree with, and keeping every such finding
unverified would keep a correct migration from ever matching. Only the legacy
side counts, and only what its capture decided by design:

*   A value that capture tried to observe and could not (a skipped
    measurement, the color of a text drawn with a shader) is a `null` that is
    not declared, and stays `UNVERIFIED`.
*   A dimension that the migrated side lacks or declares, or an
    `UnverifiedAspect` on the migrated side, stays `UNVERIFIED`: the reference
    has a value that nobody checked.
*   The one exception on either side is the style of a text that mixes styles,
    which no toolkit's capture can give as one value: it is compared run by
    run, or, when a side has no runs, not compared and listed as one
    `UNOBSERVABLE` check (see [Text with spans](#text-with-spans)).

The diff decides this from the aspect alone, and no list of widgets is
involved. Each aspect kind has the dimensions listed in
[Dimensions of text](#dimensions-of-text), and capture declares the others
that it does not observe for one aspect in its `unobservable` set
(`TextDimension`), only where a documented capture decision leaves them
without a value. A declared dimension must have no value, and the JSON dump
keeps the set. The declarations are:

| Aspect                                                  | Declared                                                     | Decision                                               |
| :------------------------------------------------------ | :----------------------------------------------------------- | :----------------------------------------------------- |
| Expanded `TextInputLayout` label (`TextAspect`)         | font weight, italic; color when no public value gives it     | [Material capture][mc] ("Style of the expanded label") |
| Collapsed `TextInputLayout` label (`TextContentAspect`) | font size, first baseline                                    | [Material capture][mc] (D3)                            |
| Ellipsized text (`TextAspect.ellipsized`)               | the end of its lines (right, or left for right-to-left text) | "Ellipsized text"                                      |

The style properties that the general text capture drops (a shader or color
filter, skew, font variations, the weight below API 28; see
[Text style](text_capture.md#text-style)) are not declared: they depend on how
the app draws one text, and the difference may be the one the migration
introduced.

Reports always list unobservable checks, also in matched findings, and the
summary line counts them, for example
`MATCHED (MATCHED 3, UNMATCHED 0, UNVERIFIED 0; UNOBSERVABLE checks 6)`.

**A text needs its position.** A text finding is `MATCHED` only if its
characters, at least one horizontal position (left or right end), and at least
one vertical position (line top, first or last baseline) were compared. When
no position on an axis was, `TextDiff` adds an `UNVERIFIED` check, such as
`no vertical position compared`. Unobservable dimensions do not keep a finding
from matching, so without this rule a text whose capture skipped a position
would pass while drawn anywhere on that axis. The one exception is a legacy
text that declares its first baseline unobservable, such as the collapsed
`TextInputLayout` label in the filled box
([Material capture](material_capture.md#collapsed-label-in-the-filled-box)):
its capture observes no vertical position by design, so the missing vertical
position is `UNOBSERVABLE` and the label is checked on its characters and its
horizontal edge.

## Result categories

Every check has a category (`Check.category`), which its producer sets from
the kind of aspect or fact it compares, never from a class name:

| Category        | Checks                                                                                                                                                                                                          |
| :-------------- | :-------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `BEHAVIOR`      | trace steps: target resolution, step execution, exceptions, side effects (intents, finish/result, toasts), state probes, connections, trace and step alignment                                                  |
| `COMPONENT`     | missing and unexpected aspects, the characters of a text, an image's fingerprint, toggle state, enabled and focused state, unverified areas, `list` and `list order`, `root background` (opaque root fill added over a transparent legacy root), `root height` (migrated root height diverging beyond `max(48 dp, 20%)` under `AT_MOST` / `WRAP_CONTENT`), `root scroll` (non-editable scrollable affordance introduced when legacy root had none), screen checks (probe, capture conditions) |
| `STYLE`         | text positions, baselines, line count, color, font size, weight, slant, style runs, the vertical and horizontal position rules of text, and image bounds                                                        |
| `ACCESSIBILITY` | focus stops (label, role, state, enabled, actions, heading, live region, editable field name/value/password/error, focus grouping, virtual nodes); touch targets are report-only                                |
| `TEST_SELECTOR` | test-selector presence, ambiguity, and placement                                                                                                                                                                |

A check that no producer marks is `COMPONENT`, so a new check decides the
verdict until someone decides otherwise. The image fingerprint is the image's
identity and includes its colors: a tint change is a `COMPONENT` difference.

Each report has a verdict per category (`verdict(Category)`): the checks of
that category combined, where a category with only `UNOBSERVABLE` checks or
none is `MATCHED`. The developer verdict (`developerVerdict`) combines
`BEHAVIOR`, `COMPONENT` and, in strict accessibility or strict test-selector
mode, `ACCESSIBILITY` or `TEST_SELECTOR`; style does not decide it. A style
`UNVERIFIED`, such as `no vertical position compared`, stays `UNVERIFIED` in the
style verdict; it is a minor finding, not dropped. `EquivalenceReport.verdict`,
its `overall` (with the gate), the exit code of `equivalence_matcher`, and
`VerifierDiffTest` use the developer verdict; `EquivalenceReport.styleVerdict`
is reported next to it. The verdict over every category (`verdict` of a
`DiffReport` or a trace report) stays available for tests that check one
dimension.

The text reports print the developer verdict and the style verdict on every
verdict line, for example `trace login: MATCHED (behavior: MATCHED; component:
MATCHED); style: UNMATCHED`. A finding whose behavior and component checks all
matched is not printed inline: it is listed, with its style verdict, under
`style details (N findings; they do not decide the verdict):` at the end of the
screen or trace report.

## Pairing

`AspectMatcher` pairs the aspects that may be compared with each other, by what
they show and where:

1.  Aspects that show the same characters are paired with the smallest total
    distance between the centers of their bounds; capture order breaks ties.
    When all rows of a list move by the same offset, pairing each row with its
    own row is never farther in total than any other pairing, however large the
    offset.
2.  The aspects left over are paired when their bounds overlap by at least half
    (intersection over union), so that a changed text at one place is one
    `UNMATCHED` finding rather than a missing and an unexpected one. Such a pair
    differs in its characters, so it is always `UNMATCHED`.

Texts take two more steps between and in these rounds, with the same property
(each pair they make differs in its characters, so they change how a difference
is reported, never whether it is):

*   **Whole text.** Before round 2, the texts left over are paired by their
    whole text (`TextDiff.wholeContent`): the text before an ellipsis cut it
    (`TextAspect.fullText`), or the characters of a text that is not cut. A
    text that one screen ellipsizes and the other wraps, or cuts at another
    point, is one pair, unmatched on its characters and its line count (see
    [Ellipsized text](#ellipsized-text)).
*   **Moved with its neighbors.** In round 2, a legacy text is also tried
    moved by the shift of its neighbors (`AspectMatcher.Neighborhood`): the
    texts paired in round 1 inside its nearest legacy node, its own or an
    ancestor, that holds any, and their median shift on each axis from each
    legacy center to its partner's. The larger of the two overlaps counts. A
    button whose text changed while its card moved by more than half a line
    is one text change, not a missing and an unexpected text. Case is never
    folded: `I AM NOT SURE` and `I am not sure` differ in their characters.
    `TextEndToEndTest` runs a moved card (every text pairs with its own), the
    same card with a changed button text (one text change), and a mutant
    whose changed text moved alone (missing and unexpected).

Content that repeats, such as the same label on every row of a list, is first
paired within the rows it belongs to (see
[Repeated content](#repeated-content)); a text or an image must stay in its list
and its list entry (see [Lists and their entries](#lists-and-their-entries)).

Images are paired the same way, with similar fingerprints in place of the same
characters (see [Images](#images)). Texts and images are never paired with
each other.

## Repeated content

Pairing by the smallest total distance keeps the rows of a list on their own
rows when all rows move by the same offset, but not when rows are reordered,
inserted, or removed: the "Delete" label of one row then pairs with the label
now at its place, which belongs to another row, and the difference is reported
on the wrong row or not at all. `AnchorScope` is a pairing aid only: it decides
which of several equal aspects pair, from the node tree and the texts alone,
and no finding comes from it. Whether an aspect stays in its list and its list
entry is checked from the accessibility collection contract instead (see
[Lists and their entries](#lists-and-their-entries)). The anchors stay as a
pairing aid because the lists do not cover what they do: a list built without
the collection contract (a `LinearLayout` of rows, a `Column`) has no entries,
and entries paired by position pair the labels of two swapped rows with each
other's, as matching without anchors does (see the experiment there):

1.  A text is **unique** on a screen when no other text of that screen shows
    the same characters.
2.  The **anchor** of an aspect is its nearest node, itself or an ancestor in
    the capture's parent chain (`CaptureNode.parentId`), whose subtree holds a
    unique text; the node of a unique text itself is not an anchor. For example,
    in a row with a unique title and a "Delete" label, the label's anchor is the
    row node.
3.  A unique text **belongs** to its nearest anchor, so that a node over the
    whole screen, which is the anchor of a background, does not hold the
    titles of the rows below it.
4.  A legacy anchor and a migrated anchor are **paired** when a unique text
    belongs to both and neither shares a unique text with another anchor of
    the other screen. An anchor that would pair with several, such as a layer
    of labels over a whole list against the rows of the other screen, is not
    paired.

`AspectMatcher` then pairs the equal texts and the similar images of each pair
of anchors with each other first, by the smallest total distance, and
everything left as before. Two screens with the
same rows pair as before; scoping changes only which of several equal aspects
pair. Toggle states are not scoped: their pairing decides by position based on
its own experiment (see [Toggle state](#toggle-state)), and affordances are
report-only.

**Experiment.** `ScopingExperimentTest` (manual) ran lists whose rows each show
a unique title and the label "Delete", at mdpi, xhdpi, and xxhdpi, with the same
results at every density. Each pair of labels was checked against its row (the
title on its line), across 9 equivalent scenes and 9 mutants:

*   **9 equivalent scenes:**

    1.  `LinearLayout` against `Column`;
    2.  `RecyclerView` against `LazyColumn`;
    3.  `RecyclerView` against `Column`;
    4.  shifted by 16 dp;
    5.  alternating row heights 1 px apart;
    6.  a label in a nested container on one side;
    7.  six rows (`LinearLayout` against `LazyColumn`);
    8.  labels in an overlay layer over the list on the View side (no scope);
    9.  rows with the same title (no scope).
*   **9 mutant scenes:**

    1.  rows 0 and 1 swapped;
    2.  all rows reversed;
    3.  a row removed (`Column`);
    4.  a row removed (`LazyColumn`);
    5.  a row inserted;
    6.  a label missing;
    7.  a label moved 40 dp;
    8.  rows 0 and 1 swapped with a label missing;
    9.  a label missing among rows with the same title.

| Scenes       | Without anchors              | With anchors                 |
| :----------- | :--------------------------- | :--------------------------- |
| 9 equivalent | 0 false reports, 0 mis-pairs | 0 false reports, 0 mis-pairs |
| 9 mutants    | 6 mutants mis-paired         | 0 mutants mis-paired         |

All mutants are `UNMATCHED` with both rules, since the titles moved; with
anchors each label is compared with its own row's label, so that two swapped
rows report both labels as moved rather than matching them with each other's.
Rows without a unique text, such as rows of the same title or of a thumbnail
and a "Delete" button, are not scoped and pair as before.

## Lists and their entries

The diff checks that a text or an image stays in its list, and in its list
entry, using only groups that both toolkits declare to accessibility services,
without a class name (`Collections`, `CollectionCheck`):

*   **List.** A node whose node info has a collection info
    (`getCollectionInfo`, `CaptureNode.collection`). On the View side these are
    a `RecyclerView`, a `ListView`, a `GridView`, a `TabLayout`, the menu of a
    `BottomNavigationView`, and a `RadioGroup`; on the Compose side a
    `LazyColumn`, a `LazyRow`, a `LazyVerticalGrid`, and every
    `selectableGroup`, which is how a `TabRow` and a `NavigationBar` declare
    themselves. A navigation bar, a tab row, and a radio group are lists by
    this contract; no separate group is needed for them.
*   **Entry.** A node whose node info has a collection item info
    (`getCollectionItemInfo`, `CaptureNode.collectionItem`) and whose nearest
    list is that list: the tabs, the navigation items, the radio buttons, the
    items of a `selectableGroup`, and the rows of a `ListView` and the cells of
    a `GridView`, which the capture describes as the list does with
    accessibility on (`ViewAffordanceCapture.nodeInfo`); those rows and cells
    are the list's child nodes. The items of a `RecyclerView` and a lazy list
    declare nothing while no accessibility service runs, on both toolkits, so
    the entries of a list none of whose nodes declares itself are its child
    nodes.
*   **Pairing lists by their content.** Texts and images are paired first, as
    before; nothing in their pairing reads a list. A legacy list and a
    migrated list then share a pair when the legacy text or image is inside
    the legacy list and its partner inside the migrated list. Only texts and
    images paired with each other count: a drawable is paired with an image by
    overlap, which is position. The candidate pairs of lists are taken best
    first, each list paired once: the most shared pairs; then the fewest pairs
    that only one of the two lists holds, so that of nested lists holding the
    same pairs the one holding nothing else wins (the list of a pager's page,
    not the pager); then the nearest centers and capture order. A list whose
    best candidates tie while holding different pairs (one `LazyColumn` that
    holds as many rows of each of two `RecyclerView`s) is ambiguous and stays
    unpaired, and so does a list that shares no pair with any list, such as an
    empty one. Position never pairs lists on its own: a dialog's list overlaps
    the activity's list behind it, and the same list can be a window on one
    side and inline on the other (see [Windows](#windows)), while paired
    content follows each list into its window.
*   **Pairing entries by their position.** The entries of paired lists are
    paired by position (the smallest total distance between centers, capture
    order breaking ties, only entries whose bounds share an area). Within a
    pair of lists, the entries are slots of one list in one window, so their
    position says which row is which; pairing them by content would follow a
    text into the row it moved to, which the entry check exists to catch.
*   **Crossing check.** For a paired text or image, the diff collects every
    list that holds the legacy aspect on the legacy screen: every list above
    its node. The list node itself is excluded: an aspect on the list node is
    not inside the list, such as a background that a `LazyColumn` draws on its
    own node. It collects the lists that hold the migrated aspect likewise. If
    any of those lists, on either side, has no partner on the other screen, the
    pair gets no `list` check: whether the other aspect is in the same group is
    unknown. Otherwise, for every pair of paired lists, the legacy aspect is
    inside the legacy list if and only if the migrated aspect is inside the
    migrated list, and any violation gives the check `list`, `UNMATCHED`.
*   **Entry check.** If the lists agree, the same is checked for the entries of
    each paired list that holds the two aspects (an entry holds itself): the
    legacy aspect is in a legacy entry if and only if the migrated aspect is in
    that entry's partner, or the pair gets the check `list entry`, `UNMATCHED`.
    If the entry that holds either aspect has no partner, that list's entries
    are not checked.
*   **`list` decides, `list entry` is report-only.** The `list` check is part
    of the finding and decides the verdict. A `list entry` crossing is a
    report-only finding (`DiffReport.entryCrossings`, and
    `probedEntryCrossings` for state B), printed with `report-only:`. The
    entries of a list without declared items are its child nodes, and these
    can split: a lazy item that emits two root nodes
    (`item { Text(title); Text(subtitle) }`) or a header is two entries on one
    side for one item holder on the other, so a one-to-one map of entries
    would report a crossing on equivalent screens. Entry crossings decide only
    once an experiment covers such lists (see
    [TODO](TODO.md#validate-the-list-entry-crossing-check)).
*   **A group on one side only checks nothing.** A list that the other screen
    builds without the contract (a `RecyclerView` against a `Column`, a
    `LinearLayout` of rows against a `LazyColumn`, a carousel `RecyclerView`
    inside a row against a `Row` with `horizontalScroll`, two `RecyclerView`s
    against one `LazyColumn`) has no partner, so no aspect inside it is checked
    against any list; neither is an aspect in an entry without a partner, for
    example a row that one list shows and the other does not. The order of the
    entries is checked apart and needs no partner (see
    [The order of list entries](#the-order-of-list-entries)).
*   **What it cannot tell apart.** A sticky header that a View library draws
    as an overlay outside the `RecyclerView`, against a Compose `stickyHeader`
    inside the `LazyColumn`, is `UNMATCHED` on `list`: in a static capture it
    is the same as a row's text moved out of the list at the same place (see
    [Limitations](limitation.md#a-sticky-header-outside-its-list-is-reported)).
    A list that holds no paired content on one side, such as a carousel whose
    only card moved out of it, cannot be paired, so content that left it is
    not checked (see [Limitations][lists-limitation]).

**Experiment.** `CollectionExperimentTest` (manual) ran 22 equivalent pairs and
7 mutants through the whole oracle at mdpi, xhdpi, and xxhdpi, and judged the
crossing check by the diff's own findings: "L" counts the `list` checks of the
findings, which decide, and "E" the report-only `list entry` crossings, in both
states. On an equivalent pair every count is a false report; on a mutant a
count is a mutant found. The groups and counts were the same at every density.
"Other" names a pair that is `UNMATCHED` on other dimensions as well, since
that scene does not draw the same pixels on both sides; its counts still show
what the crossing check did, but it is not evidence that equivalent screens
match.

| Pair                                                                                 | Groups (View / Compose)              | L   | E   | Other |
| :----------------------------------------------------------------------------------- | :----------------------------------- | :-- | :-- | :---- |
| `RecyclerView` / `LazyColumn`                                                        | list of 3 children / same            | 0   | 0   |       |
| `ListView` / `LazyColumn`                                                            | list of 3 items / list of 3 children | 0   | 0   |       |
| `GridView` / `LazyVerticalGrid`                                                      | list of 4 items / list of 4 children | 0   | 0   |       |
| `TabLayout` / `TabRow`                                                               | list of 3 items / same               | 0   | 0   | yes   |
| `BottomNavigationView` / `NavigationBar`                                             | list of 3 items / same               | 0   | 0   | yes   |
| `RadioGroup` / `selectableGroup`                                                     | list of 3 items / same               | 0   | 0   | yes   |
| rows of a thumbnail and "Delete"                                                     | list of 3 children / same            | 0   | 0   | yes   |
| a carousel inside a vertical list                                                    | 2 lists / 2 lists                    | 0   | 0   |       |
| a carousel `RecyclerView` in a row / a `Row` with `horizontalScroll`                 | 2 lists / 1 list                     | 0   | 0   |       |
| a `HorizontalScrollView` in a row / a `LazyRow`                                      | 1 list / 2 lists                     | 0   | 0   |       |
| two `RecyclerView`s in a `ScrollView` / one `LazyColumn`                             | 2 lists / 1 list                     | 0   | 0   |       |
| an image behind a `RecyclerView` / an image painted on the `LazyColumn`              | list / list                          | 0   | 0   |       |
| a list in a dialog window                                                            | list / list                          | 0   | 0   | yes   |
| a dialog's list over the activity's list / same                                      | 2 lists / 2 lists                    | 0   | 0   | yes   |
| a dialog's list over the activity's list / an inline list over it                    | 2 lists / 2 lists                    | 0   | 0   |       |
| `ViewPager2` with a `RecyclerView` page / `HorizontalPager` with a `LazyColumn` page | 3 lists / 2 lists                    | 0   | 0   |       |
| a header as the first item                                                           | list of 4 children / same            | 0   | 0   |       |
| `LinearLayout` rows / `Column`                                                       | none / none                          | 0   | 0   |       |
| `ScrollView` / `verticalScroll`                                                      | none / none                          | 0   | 0   |       |
| `RecyclerView` / `Column`                                                            | list / none                          | 0   | 0   |       |
| `LinearLayout` rows / `LazyColumn`                                                   | none / list                          | 0   | 0   |       |
| known false report: a sticky header overlaid above the list / `stickyHeader`         | list / list of 4                     | 1   | 0   |       |
| mutant: a subtitle moved to another row                                              | list / list                          | 0   | 1   | yes   |
| mutant: a footer moved into the list, same place                                     | list / list of 4                     | 1   | 0   |       |
| mutant: a row's action moved out of the list, same place                             | list / list                          | 1   | 0   |       |
| mutant: two rows swapped                                                             | list / list                          | 0   | 4   | yes   |
| mutant: a tab moved out of the navigation bar, same place                            | list of 3 / list of 2                | 1   | 0   | yes   |
| mutant: a card moved out of its carousel into its row, same place                    | 2 lists / 2 lists                    | 1   | 0   |       |
| mutant: a row's label of a dialog's list moved out of that list, same place          | 2 lists / 2 lists                    | 1   | 0   | yes   |

The sticky header is the one false report, kept as a known limitation (see
[Limitations](limitation.md#a-sticky-header-outside-its-list-is-reported)).
Every mutant was found. The subtitle moved to another row and the swapped rows
are `list entry` crossings, which are only reported; their texts also moved, so
the screens are still `UNMATCHED`. The footer moved into the list, the action
and the card moved out of their lists, and the tab moved out of the navigation
bar keep every text at its place, and every list is paired, so `list` decides;
so does the label moved out of the dialog's list.
With the earlier check, which compared only the nearest list of each aspect and
counted the list node as inside its list, the carousel against a scrolling
`Row`, the reverse, the two lists against one, and the image on the list node
were `UNMATCHED` on `list` (`CollectionEndToEndTest` fails on these four with
that check).

Lists are paired by their content, not by position. In every scene above the
lists that hold the same rows pair, the dialog's with the dialog's (also when
the migrated dialog's list is inline, and when the two dialogs are placed
apart), and the `ViewPager2`'s page list with the `LazyColumn`, leaving the
pager's inner `RecyclerView` unpaired. The two `RecyclerView`s against one
`LazyColumn` now pair nothing, since the `LazyColumn` holds as many rows of
each. `CollectionsTest` has the cases where pairing by position failed, each
`UNMATCHED` on `list` with it: a dialog's list over the activity's list whose
nearest list by center is the other screen's activity list, the same against an
inline list, nested lists with equal bounds where the extra list of a
`ViewPager2` paired with the page's list, and a header moved into a list that
holds two lists' rows.

As a pairing aid, the experiment also counted mis-paired "Delete" labels:
with entries paired by position (P) and when matching without anchors, the
labels of the two swapped rows paired with each other's at every density; the
anchors paired them with their own rows. The label of the row that got the moved
subtitle counted as mis-paired at mdpi and xxhdpi under all three rules.

### The order of list entries

Texts pair by their characters, so two rows that swap places pair each title
with its own and differ only in position, which is style. The order check
(`CollectionCheck.order`) makes such a swap a `COMPONENT` difference:

*   **Which texts.** Only paired texts that show the same characters on both
    screens, and that no other text of either screen shows (unique, as in
    [Repeated content](#repeated-content)): their pairing does not depend on
    position. A text with zero width or height takes no part.
*   **Which pairs of texts.** Two such texts are compared when one screen
    draws them in two different entries of one of its lists (see
    [Lists and their entries](#lists-and-their-entries)). The list may be on
    either screen and needs no partner: the check reads only where the paired
    texts are, not which list holds them on the other screen. For example, a
    reading-list migration that replaces a `RecyclerView` with a `Column`
    declares no list on the migrated side, so its lists are not paired and the
    crossing check checks nothing there; without the order check, a migration
    that also dropped the sort was `MATCHED` with only style findings.
*   **Inverted.** Along each axis, two texts are in order when one ends where
    the other starts or before, and they share an extent on the other axis:
    the same column for the vertical axis, the same row for the horizontal
    one. A pair is inverted when both screens draw it in order on one axis, the
    opposite way. Each text of an inverted pair gets the check `list order`,
    `UNMATCHED` (for example `above "Bravo" -> below "Bravo"`); a text in
    several inverted pairs names the first. Texts that overlap on the axis, or
    that share no column (row) on either screen, are not compared.
*   **What stays equivalent.** The rule reads positions on screen, so a
    reverse layout is compared by what it shows. A grid whose number of
    columns differs, on one profile or between the two screens, keeps its
    reading order but moves cells between rows and columns: two cells of one
    row can end up in two rows, or two cells of one column in one row, and
    neither is in order on the same axis on both screens. A sticky header stays
    above its rows on both sides whether it is pinned or not. Lists scrolled
    by different amounts move every row by the same offset. A row on one side
    only is `missing` or `unexpected`, as before; the rows around it keep
    their order.
*   **What it does not see.** A swap of two texts that are not unique (rows
    that show the same title), a swap inside one entry (two texts of one row),
    and a list on neither screen (a `LinearLayout` of rows against a `Column`)
    are not checked. A lazy item that emits several root nodes makes its texts
    entries of their own on that side, so a title and subtitle swapped inside
    one such item are an order difference.

**Experiment.** `ListOrderEndToEndTest` (R1) renders each case on both
toolkits at xhdpi (and a reflowing grid also at 600 dp wide). `MATCHED`: a
`RecyclerView` against a `LazyColumn` and against a `Column`; a grid whose
span count follows the screen width against `LazyVerticalGrid` with
`GridCells.Adaptive`, at 400 and 600 dp; a header row against a
`stickyHeader`; `reverseLayout` against `reverseLayout`, and against the rows
reversed; lists scrolled by one and a half rows; a horizontal `RecyclerView`
against a `LazyRow`. No `list order` (other dimensions differ): a grid of 4
columns against one of 3, a pinned sticky header overlaid above a scrolled
`RecyclerView` against a pinned `stickyHeader` (the known `list` report), and
lists scrolled half a row apart. `UNMATCHED` on `list order`: two rows swapped
in a `Column` against a `RecyclerView`, rows reversed in a `LazyColumn` against
a `LinearLayout`, a reverse layout against the rows in order, two cells of a
grid row and of a grid column swapped, two rows of a scrolled list swapped, and
two cards of a horizontal list swapped. A removed row is `missing` only.

Across 144 legacy and migrated captures of 18 real-world screens (20 of them
reference migrations, every profile and trace step), the check changed one
verdict: a reading-list migration that dropped its sort is now `UNMATCHED`
(component, every profile). It also fires on a language-list migration that
disabled drag reordering, which was already `UNMATCHED`. No reference migration
gets a `list order` check.

## Text of any kind

The same visible text is reported as different aspect kinds on the two sides.
An `EditText` hint is a `HintAspect`, but a `TextInputLayout` placeholder is a
`TextAspect`, and Compose has no public marker for a placeholder or a label, so
a Compose placeholder is a `TextAspect` (see
[Compose text fields](text_capture.md#compose-text-fields)). A collapsed
`TextInputLayout` label is a `TextContentAspect`; the Material 3 label is a
`TextAspect`.

The diff therefore pairs `TextAspect`, `HintAspect`, and `TextContentAspect`
with each other by their characters and never reports a difference of kind.
This is safe: an experiment built equivalent View and Compose screens per box
mode (plain field, filled and outlined `TextInputLayout` against `TextField`
and `OutlinedTextField`, with labels expanded and collapsed, placeholders,
supporting text, prefix, and suffix). Where both sides report a dimension, the
captured difference matched the ink difference within one pixel in all 13
pairs. Pairing by kind instead gave false differences in 9 of the measured
states. The real differences found (for example a `TextInputLayout` hint drawn
15 px lower than the Material 3 placeholder at xhdpi) are kept, because geometry
and style are still compared.

## Dimensions of text

`TextDiff` compares a dimension only when both sides report a value for it. A
dimension that the legacy kind does not have, or that the legacy aspect
declares unobservable, is `UNOBSERVABLE` (see [Verdicts](#verdicts)). A
dimension that only the migrated kind does not have or declares, or that
either side reports as `null` without declaring it, is `UNVERIFIED`, never
`MATCHED` ([overview.md R2]).

| Dimension           | `TextAspect`, `HintAspect`                                                                                                               | `TextContentAspect`                              |
| :------------------ | :--------------------------------------------------------------------------------------------------------------------------------------- | :----------------------------------------------- |
| text                | the characters                                                                                                                           | the characters                                   |
| line count          | yes                                                                                                                                      | does not have                                    |
| left, right         | the ends of the lines                                                                                                                    | the aligned edge; none when the text is centered |
| line top            | does not have                                                                                                                            | yes                                              |
| first baseline      | yes                                                                                                                                      | declared                                         |
| last baseline       | yes                                                                                                                                      | does not have                                    |
| font size           | `null` when capture drops the property; declared for an expanded `TextInputLayout` label; compared run by run when the text mixes styles | declared                                         |
| color               | same as font size                                                                                                                        | does not have                                    |
| font weight, italic | same as font size                                                                                                                        | does not have                                    |
| opacity             | `TextAspect` only; see [Opacity](#opacity)                                                                                               | does not have                                    |

A `TextAspect` has no line top: its top is the first baseline minus the font
size, which does not include the font's ascent. The line top is therefore
compared only between two `TextContentAspect`s, and not listed otherwise. This
is the one exception to the rule that a dimension only the migrated kind lacks
is unverified: the line top is the first baseline minus the font's ascent, so
against a `TextAspect` the first baseline and the font size, which are
compared, already decide it. A legacy label is then neither kept from
matching by a line top that the migrated kind cannot report, nor credited
with a vertical position for it.

For example, a collapsed `TextInputLayout` label (see
[Material capture](material_capture.md#decisions), D2 and D3) against a
migrated text matches on its characters and its edge, and is unobservable on
what its kind does not have, on its baseline and font size, which it declares,
and on its vertical position; against a migrated text five times larger it
still matches, in every box mode.

## Opacity

The opacity of a text's node (`TextAspect.opacity`, see
[Text capture: Opacity](text_capture.md#opacity)) is a style check (`opacity`),
so it never decides the verdict. It is compared only between two
`TextAspect`s, and only when both report it: a text whose capture cannot read
the opacity declares it, and the check is then left out on either side, not
unverified. An opacity that depends on Compose layers whose alpha no stable
public value gives is a framework detail that the oracle treats as unobservable
([Verification scope](../overview.md#verification-scope)). Two opacities match
when they round to the same of the 256 levels of a pixel's alpha
(`round(opacity * 255)`), since they then draw the same pixels.

So a disabled button that lost its dimming (`alpha = 0.5f` on the legacy
screen, none on the migrated one) is reported as a style difference
`opacity 0.5 -> 1.0` on its text, while its `enabled` state is compared as
before ([Enabled and focused state](#enabled-and-focused-state)).

The opacity of an image's node (`ImageAspect.opacity`, see
[Image capture: Opacity](image_capture.md#opacity)) is compared the same way,
as the `opacity` check of `ImageDiff`: between two `ImageAspect`s only (a
`DrawableAspect` records no opacity), only when both report it (`null` when
capture cannot read it), and by the same 256 levels. An image is drawn alone
for its fingerprint, without that opacity, so without this check an icon faded
with `View.setAlpha(0.38f)` would match the same icon not faded. An alpha that
the image draws with itself, such as the alpha of its tint, is in the
fingerprint instead. `ImageEndToEndTest` checks that an `ImageView` at alpha
0.38 matches an `Icon` with `Modifier.alpha(0.38f)`, also when the alpha is on
a parent, and that the same `Icon` at alpha 1 differs only on `opacity`.

## Ellipsized text

Where the ellipsis of a cut line ends depends on how each toolkit measures the
characters it keeps and the ellipsis: a `TextView` (`BoringLayout`,
`StaticLayout`) and a Compose `Text` with `TextOverflow.Ellipsis` that keep the
same characters can end a subpixel to a pixel apart. Both captures therefore
mark a text with an ellipsized line (`TextAspect.ellipsized`) and declare the
end of its lines unobservable: the right end for left-to-right text, the left
end for right-to-left text. The end stays in the bounds for pairing.

Where a toolkit cuts a line right after a space, whether it keeps that space
before the ellipsis is the same kind of detail: a `TextView` shows
`you have…` where a Compose `Text` at the same width shows `you have …`. The
characters of an ellipsized text are therefore paired and compared without the
one space or tab directly before each ellipsis (`TextDiff.content`), on either
side, and its style runs count the characters without it; the report shows the
characters as captured. A text that is not ellipsized, a second space, a line
break, or whitespace anywhere else is compared as captured. Both ellipses that
the toolkits draw count: `…` (U+2026), and `‥` (U+2025), which a `TextView`
draws for `TruncateAt.END_SMALL`, as a single-line marquee declared in a layout
does while it does not scroll (a `PopupMenu` item; `setEllipsize` alone keeps
the clipped whole line). The two are different characters, so `reading‥`
against `reading…` differs in its characters.

A text that one screen ellipsizes and the other does not, or cuts at another
point, pairs by its whole text (`TextAspect.fullText`, see
[Pairing](#pairing)): one finding, unmatched on its characters and, when the
other screen wraps it, on its line count. `EllipsisTextEndToEndTest` runs a
marquee `TextView` against a Compose `Text` that wraps the same title.

Nothing visible is hidden by this: the captured text is what the line displays,
with the ellipsis (see [Text
capture](text_capture.md#why-the-text-is-read-from-the-layout)), so a text cut
at another point, a text cut on one side only, and a text with other characters
all differ in their characters, and the other end, the baselines, the line
count, and the style are compared as before. `EllipsisTextEndToEndTest` runs
equivalent ellipsized texts (`MATCHED`, with the right end `UNOBSERVABLE`) and
mutants of the kept characters, of the ellipsis, of the weight, and of the line
count (`UNMATCHED`).

## Cut text

A text whose own clip cuts a drawn line, above, below, or at a side
(`TextAspect.clipped`, see
[Text capture](text_capture.md#which-lines-are-drawn)), shows only part of its
glyphs, and which part is not observed. Both captures report every character
of the lines drawn whole or in part, and declare the positions and the line
count unobservable (`TextAspect.CLIPPED_GEOMETRY`). The diff compares such a
text on its characters and style: the characters decide, as for any text, and
the positions, the line count, and the missing horizontal and vertical
positions are `UNOBSERVABLE` rather than `UNVERIFIED`. A migrated text that is
cut while the legacy one is not is compared the same way, since its geometry
is as unknown. A text cut at another point (other lines drawn, other
characters) differs in its characters; how far into a line the cut falls, a
style detail of the clip, is not compared.

## Text with spans

A text whose spans draw parts of it in another style (a bold word, a link, a
colored run; `Html.fromHtml` output) has no single style; its capture gives the
style of each run of characters instead (`TextAspect.styleRuns`; see
[Text with spans](text_capture.md#text-with-spans)). Both captures read the
effective style of each character, whatever spans give it, and normalize the
runs the same way, so a View `StyleSpan(BOLD)` plus `ForegroundColorSpan` and a
Compose `SpanStyle(fontWeight, color)` over the same word give the same run.

When the text of either side has runs, the four style checks are replaced by
the comparison of the runs, a text in one style being one run:

*   `style runs`: whether the runs cover the same characters. A bold word that
    lost its weight (one run against two) or a span over other characters is
    `UNMATCHED` here.
*   `run color`, `run font size`, `run font weight`, `run italic`: each
    property over all runs, `UNMATCHED` if it differs in a run (the check shows
    the first such run), `UNVERIFIED` if a side dropped it in a run. The font
    size is compared within the font size tolerance.

When a side has no runs to compare, the finding lists one `UNOBSERVABLE`
check, `style not compared: the text mixes styles`, in place of the style
checks, and it can still match: a hint with spans, whose capture gives no
style, a `TextContentAspect`, whose font size is then not compared either, and
a text whose capture declares a style property unobservable. The characters,
the line count, and the positions decide as before.

Links count too: a View `ClickableSpan` or `URLSpan` draws in the `TextView`'s
link color, and a Compose `LinkAnnotation` draws in its `TextLinkStyles`, none
by default. A migrated link that drops the legacy link color is `UNMATCHED` on
`style runs` or `run color`, as a user sees it.

`SpannedTextEndToEndTest` runs `Html.fromHtml` bold against a Compose bold
span, a bold and a color span over one word against one `SpanStyle`, size
spans in pixels and in `em`, and italic: all `MATCHED` on their runs; and the
bold dropped (`style runs`), the bold over the other word (`run font
weight`), another color, another size,
and the italic dropped, each `UNMATCHED` on its check. `TextEndToEndTest` runs
a span in the text's own red, which leaves the text in one style, `MATCHED` on
its style against the same span and against plain text.

## Images

An `ImageAspect` is what an image drew: its ink box and the fingerprint of the
pixels in it, without what is under the image (see *Images from Observed
Drawing* in the [overview](../overview.md)). `ImageDiff` compares five
dimensions, which capture always observes on both sides:

*   **fingerprint**: matched when no channel of any cell differs by more than
    one level (`ImageDiff.FINGERPRINT_TOLERANCE_LEVELS`), or when the two
    differ only in coverage, as the anti-aliasing of edges makes them differ
    on a small image (see *Anti-aliased edges of small images* below). The
    total over all cells is not compared.
*   **left, top, right, bottom**: the edges of the ink box, each within the
    position tolerance, as the edges of a text. The size of the image is
    decided by its edges, since the fingerprint does not depend on the size.

A sixth dimension, **opacity**, is compared as style between two images when
capture reads it on both sides (see [Opacity](#opacity)): the image is drawn
alone, without the alpha of its node and its ancestors, so the fingerprint
does not tell a faded icon from an opaque one.

`AspectMatcher.matchSimilar` pairs images whose fingerprints match, as many as
it can, with the smallest total distance between their centers; the images left
over are paired when their bounds overlap by at least half, so that another
image at the same place is one finding unmatched on its fingerprint. An image
on one screen only is missing or unexpected, unless it overlaps a node that the
other screen could not observe (see [Unobserved nodes](#unobserved-nodes)).

**Naming an image in the report.** A fingerprint in hex does not tell a person
which image a finding is about. The report therefore names each image of a
finding by its provenance, which holds the View id name when there is one, by
its bounds, and by its `source` when capture knows it, for example `legacy view
0/2 @id/avatar (image at [10.0, 20.0, 58.0, 68.0]; source matches
@drawable/ic_star)`. `ImageAspect.source` is `@ReportOnly`: `ImageDiff`, the
pairing, and the verdict never read it, so a capture with sources and one
without give the same findings. Its forms are `url:`, `uri:`, `file:`, or a
resource name such as `@drawable/ic_star` when a library adapter knows what was
loaded, and `matches <names>` when the image looks like one of the resources the
caller listed. It is `null` otherwise; the provenance and bounds still locate
the image. When the image's node has a content description, the report adds it,
for example `; description "Like"`.

**Measured threshold.** An experiment rendered equivalent View and Compose
images and took the ink box and fingerprint of each image's own pixels, at mdpi,
xhdpi, and xxhdpi. The scenes were:

*   the same vector icon in an `ImageView` and in `Image` or `Icon`: tinted,
    scaled to fit (also at sizes that center it on half a pixel), and over a
    colored background;
*   a compound drawable against a row of an `Icon` and a text;
*   a `MaterialButton` icon against a Material 3 `Button` icon;
*   a `Chip` icon against an `AssistChip` icon;
*   a bitmap drawn as it is, cropped, and scaled with filtering.

Of the 57 measurements, 55 had a largest difference of 0 levels and 2 had a
largest difference of 1 level: a subpixel fit and a filtered bitmap, both at
mdpi, with totals of 20 and 6 levels. The ink boxes were identical in 54
measurements and one pixel apart in 3. The total is therefore not a usable
threshold: a total limit of 16 would report the equivalent subpixel fit. Mutants
of the same scenes:

| Mutant                              | Largest difference | Reported by                  |
| :---------------------------------- | :----------------- | :--------------------------- |
| Another icon                        | 15                 | fingerprint                  |
| Half the alpha                      | 8                  | fingerprint                  |
| Tint `#6750A4` for `#6200EE`        | 5                  | fingerprint                  |
| Tint `#CC0000` for red              | 3                  | fingerprint                  |
| 20 dp for 24 dp                     | 0 to 3             | edges                        |
| 1 dp and 2 dp shifts                | 0                  | edges, when larger than 2 px |
| Tint `#EE0000` or `#F00000` for red | 1                  | not reported                 |

A color that changes by less than about 16 in 255 in one channel is below the
resolution of the fingerprint's levels and is not reported. As for text, a
2 dp shift at mdpi is 2 px, within the position tolerance (see
[Tolerances](#tolerances)).

**Clipped images.** An image is the node's own drawing after the node's own
clip on both sides (see
[Image capture](image_capture.md#the-images-own-clip)). Measured over 366
equivalent pairs of a `ShapeableImageView` and an `Image(Modifier.clip(...))`
(circle, rounded 8 dp and 16 dp, cut 8 dp; 24 to 96 dp and one pixel more;
photo-like, flat, scaled, and vector contents; three densities), the largest
difference is 0 levels in 306 pairs and 1 in 60, never 2: within the same
one-level rule. Before the clip was applied, a circle differed by 15 levels in
12 of the 36 cells at every size and density, and a rounded 8 dp corner by 1
to 11 levels. Mutants of a 40 dp avatar with the clip applied:

| Mutant                         | Largest difference | Cells over 1 level |
| :----------------------------- | :----------------- | :----------------- |
| Square image against a disc    | 15                 | 12                 |
| Rounded 16 dp against 12 dp    | 4                  | 12                 |
| Status dot of 6 dp added       | 2 or more          | 1                  |
| Status dot of 8 dp added       | 2 or more          | 2                  |
| Count badge added              | 2 or more          | 6                  |
| Dark ring of 1 dp added        | 2 or more          | 2                  |
| Light ring of 1 dp added       | 1                  | 0 (not reported)   |
| Photo cropped by one cell      | 2 or more          | 18                 |

**Anti-aliased edges of small images.** Compose draws a vector drawable with
its own path renderer (`painterResource`, `VectorPainter`), and the framework
with `VectorDrawable`; the two cover the pixels along an edge differently. On a
small image a cell is only a few pixels wide, so that difference moves a cell's
alpha by more than one level: three vertical dots of 6 x 34 px
(`ic_menu_vertical_24` at xhdpi) differ by 2 levels in 2 cells, and two
`<clip-path>` icons of 40 px rows by 2 and 3 levels. Such a pair still matches
when it differs only in coverage
(`ImageFingerprint.differsOnlyInCoverage`, `ImageDiff.coverageLevels`):

*   in every cell, alpha differs by at most `1 + floor(16 * 6 / s)` levels,
    where `s` is the smaller side of the smaller ink box in pixels, and never by
    more than 3 (`ImageDiff.COVERAGE_LEVELS_MAX`). Anti-aliasing changes each
    pixel along an edge by less than the whole pixel, so an edge across a cell
    of `s / 6` px changes its alpha by less than `6 / s` of full alpha, `16 * 6
    / s` levels; one level more is for rounding. An image larger than 96 px
    gets no more than the one level of the rule above; more than 48 up to 96 px
    get 2; 48 px and smaller get 3. The same icon whose ink boxes differ by one
    pixel can exceed it ([limitation][small-icon-ink]).
*   in every cell, each color channel differs by at most the cell's alpha
    difference plus one level. Colors are premultiplied by alpha, so coverage
    alone moves them no more than alpha. Another tint or color keeps the alpha:
    it is reported as before, on an image of any size.

Measured on the captures of golden migrations of the evaluation dataset: of 837
distinct legacy/migrated pairs of images at the same place in golden migrations,
792 matched by the one-level rule; of the other 45, the rule accepts exactly the
four pairs of the same vector icon drawn by the two toolkits (largest difference
2, 2, 2, 3). It rejects the other 41: 15 differ only in color, alpha unchanged
(such as a gray tint of a drag handle), and 26 by 3 to 15 levels of alpha with
color differences beyond it (other images that the script paired by overlap,
such as favicons of reordered tabs). Of 1,463 pairs of different images of the
same size in one app and one display profile (one toolkit, so different pixels
mean a different image or state), 25 match by the one-level rule as before and
the coverage rule accepts none; the closest it rejects are a folder indicator
turned by 180 degrees (alpha 4 levels) and tints (alpha unchanged). Across apps,
13 of 5,263 such pairs are accepted, all the same symbol from two apps' icon
sets (star, plus, search, navigate up, a dot). The mutants above that add ink
inside an opaque image (a status dot, a ring, a cropped photo) keep the alpha
and are still reported; a 1 dp thicker stroke changes a cell's alpha by about 4
levels at every density and is still reported.

**Why no cell-count tolerance.** Letting up to K of the 36 cells differ
arbitrarily, instead of or beside the one-level rule, was measured as a way to
accept the unclipped pairs. A circle needs K = 12 and rounded 16 dp corners
K = 12 to 20, since the clip changes every boundary cell, while K = 1 already
lets a 6 dp status dot on a 40 dp avatar pass, K = 2 an 8 dp dot and a 1 dp
dark ring, K = 4 a badge dot on a 24 dp icon, K = 6 a count badge, and K = 8 an
outline against a filled star and a 1 dp thicker stroke. Such a tolerance
makes wrong things pass long before it accepts an equivalent clipped pair, so
the clip is applied in the capture and the rule is unchanged. A 1 dp light ring
and a color change of 6 in 255 stay below the fingerprint's resolution, as
before.

## Drawables

A `DrawableAspect` is other drawing that capture observed as an image is, such
as a background or a `Canvas` (see
[Image capture](image_capture.md#drawable-tier)). In a migration, drawables
never make a finding of their own: they only give an image left unpaired a
second chance, because a screen may draw an image as something else. After
images are paired with images:

1.  The images of each screen left over are paired with the drawables of the
    other screen by `AspectMatcher.matchSimilar`, first those that `ImageDiff`
    matches in every dimension (fingerprint and edges), then those whose bounds
    overlap by at least half. Each pair is a finding compared by `ImageDiff`:
    matched in the first round, and unmatched on what differs in the second,
    so that an icon set as a background on one screen and drawn with another
    tint by `Modifier.paint` on the other is one finding on its fingerprint
    rather than a missing and an unexpected image.
2.  The images still unpaired are missing or unexpected, or
    unverified next to an unobserved node, as before.
3.  In a migration, the drawables still unpaired are checked for an opaque
    root fill (`Diff.ROOT_BACKGROUND`, report-only in
    `DiffReport.reportOnlyChecks`): when a legacy root (each migrated root in
    `GateFacts.roots`, checking strict descendants of each host container so
    neither ancestor window backgrounds such as `DecorView` nor the host
    container's own background masks an opaque fill added inside it, or the
    primary capture root when no gate facts are present; secondary
    popup/tooltip windows in `GateFacts.windows` are excluded) has no opaque
    drawable covering it, and the migrated root's subtree has an unpaired
    opaque drawable (opaque interior in `ImageFingerprint.isOpaqueInterior()`,
    node opacity at least 0.95) covering at least 95% of the root's area, the
    diff emits a report-only `root background` diagnostic (`transparent ->
    opaque`). Because idiomatic Compose `Scaffold`/`Surface(fillMaxSize)`
    migrations paint an opaque background over a legacy XML root that omitted
    `android:background` (and overview.md R5 excludes backgrounds from deciding
    verdicts), `ROOT_BACKGROUND` never fails `developerVerdict` or
    `MigrationGate`. Similarly, `Diff.ROOT_HEIGHT` and `Diff.ROOT_SCROLL` are
    emitted as report-only diagnostics in `DiffReport.reportOnlyChecks` so
    `wrap_content` vs `MATCH_PARENT` root sizing and `LazyColumn` / 1 px
    overflow scroll affordances do not cause false alarms. All remaining
    unpaired drawables are listed in `DiffReport.unpairedDrawables` (and
    `probedUnpairedDrawables` for state B) for debugging and do not change the
    verdict or the counts.
4.  In a Compose-to-Compose comparison (see
    [Compose-to-Compose comparisons](#compose-to-compose-comparisons)), the
    drawables still left over are paired and compared by `ImageDiff` with their
    edges in `Category.COMPONENT`, so that a changed color, shape, inset, or
    dropped background decides the developer verdict; an unpaired drawable is
    missing or unexpected (or unverified next to an unobserved node), and
    `unpairedDrawables` is empty.
    *   **Perimeter-band fingerprint (`PerimeterFingerprint`).** Each
        `DrawableAspect` also carries a 4-edge × 6-segment perimeter-band
        fingerprint of thickness `ceil(1.dp)` (`maxDifference <= 1`), so thin
        `1.dp` borders (including low-contrast Material 3 `outlineVariant`) and
        corner-radius changes on large cards are not diluted by the 6×6
        interior grid.
    *   **OR-alternative drawable groups (`DrawableAlternative`).** Consecutive
        non-measuring draw nodes on the same `LayoutCoordinates` whose
        individual ink boxes each overlap their union box with IoU ≥ 0.80 are
        also composited onto one bitmap by chaining `ContentDrawScope.drawContent()`
        in modifier order (preserving z-order for Material 3 `OutlinedCard` /
        `Surface`, `background + border`, and stacked translucent backgrounds
        while keeping small localized `drawBehind` badges separate and skipping
        0-pixel idle ripples). Diffing runs Round 1 (similar 1:1) first, then
        resolves eligible `1-or-N` OR alternatives before Round 2 overlap
        fallback, so refactoring `background + border` ↔ `drawWithCache`
        matches while border/color/radius/badge mutants fail.

A drawable matches an image in the first round only when both have the same
ink at the same place, so it can pair the wrong drawable only if the other
screen draws that ink there. An image that the other screen draws as one
drawable among several, such as one star of a `RatingBar` against five `Icon`s,
is not paired (see
[Limitations](limitation.md#one-drawable-that-draws-several-images)).

**Experiment.** Equivalent View and Compose scenes were captured and compared
at mdpi, xhdpi, and xxhdpi, with the drawables of both screens:

*   12 common screens without images (buttons, a card, a chip, a list row with
    a background and a ripple, a switch, a checkbox, a radio button, a divider,
    a progress indicator, a slider, a text): no finding at any density, as
    without drawables, although both screens have drawables (backgrounds and
    toggle glyphs) that differ.
*   15 screens with icons in idiomatic widgets (an icon button, a toolbar,
    bottom navigation, tabs, text field icons, chips, a Material button): the
    same findings as without drawables, which are differences of the default
    pixels of the two toolkits.
*   Rescued at every density: an icon set as a View's background against
    `Modifier.paint`, and an `ImageView` against a `Canvas` that draws the same
    icon. A custom `CheckBox` button against an `Icon` in a toggleable row
    whose ink was placed to coincide matched at mdpi; at xhdpi and xxhdpi the
    placement was off by a few pixels and the pair was one finding on its
    edges. A `MaterialSwitch` thumb icon against an `Icon` in the thumb of a
    Compose `Switch` was paired as one finding on its fingerprint: the default
    tints of the two thumb icons differ.
*   Still reported: another icon, another tint, a 2 dp shift (at xhdpi and
    xxhdpi), a smaller icon, a missing icon, a background icon replaced by
    another icon drawn with `Modifier.paint` (one finding on the fingerprint),
    a `RatingBar` of 4 stars against 5 `Icon`s, and an icon that a custom View
    draws in `onDraw` (unexpected, see
    [Limitations](limitation.md#icons-drawn-without-a-drawable)).

## Tolerances

Positions are in pixels (see [Capture conditions](#capture-conditions)). A
tolerance is the largest of up to three terms, written `2px or 1dp`: a number
of pixels, a number of dp, which the diff converts with the density of the
captures, and a share of the legacy element's size along the compared axis
(its width for a horizontal position, its height for a vertical one, the font
size for a font size). These are the defaults; each tolerance can be
configured (see [Configuration](config.md)), and the report lists the values
that are not the default.

*   **Edges and baselines: 2 px or 1 dp** (`position_tolerance`). Equivalent
    View and Compose screens do not always draw their text at the same pixel,
    because the toolkits round fractional positions differently: a text button
    label is drawn 2 px apart at xxhdpi, and the expanded label of an outlined
    `TextInputLayout` 2 px above that of an `OutlinedTextField` at xhdpi. The
    2 px accept these differences. The dp term gives the same migration the
    same verdict at every density: the toolkits' defaults differ by distances
    in dp (the default filled `TextInputLayout` draws its collapsed label
    1.15 dp lower than the Material 3 field), and 2 px alone accepted that at
    xhdpi and reported it at xxhdpi. No share of the size by default: a shift
    is a shift whatever the element's size; a grader that wants one, for
    example 1% of a wide element, adds it (`2px or 1dp or 1%`).
*   **Font size: 3 px or 8%** (`font_size_tolerance`). Both captures compute
    the size in pixels as a size times a scale, and the equivalence tests find
    equal sizes equal to their last bits, so the tolerance is not for the
    capture: it is for how much a size may differ before the text reads as
    another size. A step of the type scale is at least 2 sp (14 to 16), 4 px
    at xhdpi and 12.5% of 16 sp, above both terms; a 1 sp change at xhdpi,
    2 px, is not reported, as a 1 dp shift of a position is not.
*   **Image edges** use the position tolerance too, with the legacy ink box's
    width and height as the size, and **image fingerprints** match within one
    level (see [Images](#images)).
*   **Everything else** (characters, line count, color, weight, italic) is
    compared exactly. The overlap that pairs aspects (intersection over union)
    and the overlap of affordance regions are ratios, not distances, and have
    no tolerance.

The effective defaults per density, for a 16 sp font:

| Density | px per dp | Position (2 px or 1 dp) | Font size (3 px or 8%)      |
| :------ | :-------- | :---------------------- | :-------------------------- |
| mdpi    | 1         | 2 px                    | 3 px (16 px font)           |
| hdpi    | 1.5       | 2 px                    | 3 px (24 px font)           |
| xhdpi   | 2         | 2 px                    | 3 px (32 px font)           |
| xxhdpi  | 3         | 3 px                    | 3.84 px (48 px font)        |
| xxxhdpi | 4         | 4 px                    | 5.12 px (64 px font)        |

The mutants of the end-to-end suites stay reported under these defaults at
mdpi, xhdpi, and xxhdpi (a 3 dp shift is at least 3 px; a 4 sp larger font is
at least 4 px; a 6 dp lower label is at least 6 px; a 24 dp icon drawn at 28 dp
moves its right and bottom edges by 4 dp).

There is no allowance for a shift shared by many aspects (see
[Material capture](material_capture.md#decisions), D4).

The tolerance of the diff is not how closely a capture follows the ink. That
is checked separately by `ViewComposeTextEquivalenceTest` and
`ViewComposeTextFieldEquivalenceTest`, which run at mdpi, xhdpi, and xxhdpi:
in every case, the captured edges and baselines of the two screens differ by
what their ink differs by, within 1 px. The largest measured disagreement:

| Test       | Density | Left | Right | First baseline | Last baseline |
| :--------- | :------ | :--- | :---- | :------------- | :------------ |
| Text       | mdpi    | 1    | 1     | 0              | 0             |
| Text       | xhdpi   | 1    | 0.48  | 1              | 1             |
| Text       | xxhdpi  | 1    | 1     | 0              | 0             |
| Text field | mdpi    | 0    | 0.46  | 0              | 0             |
| Text field | xhdpi   | 0    | 0.08  | 0              | 0             |
| Text field | xxhdpi  | 0    | 0.38  | 0              | 0             |

All values are in pixels. When a change of the text or the font size changes
the glyph that ends the widest line, the right side bearing changes, and the
right edge moves by up to 1.7 px more or less than the ink; the tests check
only the direction of the right edge in these cases.

### Measured values

Capture computes values from public values. A capture that measures a value
from the drawn pixels instead records a precision with the value: how far, in
pixels, the value may be from the drawn one, which an experiment on that
capture establishes. `TextContentAspect` has the fields
(`firstBaselinePrecisionPx`, `fontSizePrecisionPx`), but no capture measures a
value now, so every precision is 0. The diff compares a measured value within
its configured tolerance plus the precision of each side, by the same rule for
every dimension; there is no tolerance or configuration key of its own. The
report shows the precision next to the value, for example
`41.76864 (measured, precision 1.0 px)`.

## Capture conditions

Each capture records the conditions it was taken under that change what the
same code draws: the display density (`CaptureResult.density`) and, in
`CaptureResult.conditions`, the screen width and height in dp, the font scale,
the layout direction, and night mode (the values of the `Configuration` an
app's layout reads), and whether windows were placed as on a device
(`windowsAtRequestedSize`: Robolectric's
`robolectric.windowManager.useRequestedSize`; without it a centered dialog is
drawn at the top left, see
[Touch dispatch](touch_dispatch.md#window-placement)), whether declared
exclusions were ignored ([Strict mode](#strict-mode)), the default time zone
(`timeZone`), and the locales (`locales`).
The diff compares them first, as one screen check each: `display density`,
`screen width`, `screen height`, `font scale`, `layout direction`,
`night mode`, `window placement`, `strict mode`, `time zone`, and `locales`
(`Diff.CONDITIONS`).

The time zone formats the dates and times that a screen shows, and Robolectric
leaves it at the host's zone. The value is the id of `TimeZone.getDefault()`,
followed by `, ICU <id>` when the default zone of Android's ICU classes
(`android.icu.util.TimeZone`, which `android.icu.text` formats with) is
another one: ICU reads the default zone once and keeps it, and no public API
sets it again, so a zone that a test sets later does not reach it. The locales
are those of the `Configuration`, which choose the resources, followed by
`, default <tag>` when `Locale.getDefault()`, which formats numbers and dates,
is not the first of them. The test kit sets both before every scenario
([Test kit: Time zone and locale](test_kit.md#time-zone-and-locale)).

When any differs, nothing else is compared: that check is `UNVERIFIED`, the
others are matched, and the report has no findings, so the screens can neither
match nor differ ([overview.md R2]). The captures were not taken under the same
conditions, which is an error of the harness, not a verdict about the
migration, and the report says so:
`UNVERIFIED screen: font scale 1.0 -> 1.3 (the captures were not taken under
the same conditions; nothing was compared)`. Pairing, the aspects next to an
unobserved node, and every position check read pixels, which are comparable
only at the same density. Converting them to dp would round them differently
on each side, so the diff does not scale anything by the density; the screens
have to be captured again under the same conditions
(`CaptureConditionsTest`, which captures one scene under a font scale of 1.3,
right-to-left, night mode, a width of 411 dp, another time zone, and another
locale against the same scene at the defaults; `DiffTest`).

Not recorded, by decision: the SDK level and the Compose version. The spec is
what the page drew; a toolkit version that draws the same ink is the same
spec, and the legacy screen has no Compose at all. Where an SDK level keeps a
value from being read, the `UnverifiedAspect` reason says so.

## Compose-to-Compose comparisons

A capture may assert what it is compared with, in the optional `comparison`
of its JSON (`CaptureResult.comparison`, next to `conditions`). The one value,
`compose-to-compose`, says that both captures are of the Compose screens of
one app, before and after a change: a regression check, such as the check of a
performance fix, rather than a legacy View screen against its migration.

*   **Capture.** The test asserts it with `ui_verification.comparison =
    compose-to-compose` (`CaptureExtras.comparison`), for both captures. Each
    capture of a screen with a Compose node records it, the screen as it opens
    and every step, held screen, and frame of a trace; a capture of a screen
    without Compose content (a step that opens a View screen) records nothing,
    on both sides alike, so it is compared as a migration would be.
*   **Diff.** When either capture asserts a comparison, the diff adds the
    screen check `comparison` after the capture conditions above
    (`Diff.COMPARISON`). It matches when both assert the same, and is
    `UNVERIFIED` otherwise, with nothing compared, as for a condition: one side
    asserted something about the comparison that the other did not, which is
    an error of the harness. The report says so: `UNVERIFIED screen:
    comparison compose-to-compose -> not asserted (the captures do not assert
    the same comparison; nothing was compared)`.
*   **Format.** The field is optional: a capture without it, any capture taken
    before it existed included, reads as asserting nothing, and the format
    version stays 10 (`CaptureJson`). The diff never reads which toolkit drew
    a node ([overview.md P4]); the assertion is about the comparison, made by
    the test, and the capture checks only that the screen has Compose content.

When both captures assert `compose-to-compose`, the checks that are
report-only only because the reference of a migration is a View screen decide:

| Check | Report-only in a migration because | Compose-to-Compose |
| --- | --- | --- |
| Affordances ([Affordances](#affordances)) | View flags are not effects (`isClickable` set to swallow touches), and the toolkits merge semantics differently | the same semantics on both sides: actions, enabled state, and region decide |
| Content descriptions ([Content descriptions](#content-descriptions)) | the wording differs per toolkit ("Navigate up" against "Back"), and descriptions sit on different nodes | the same components: the descriptions decide, paired or not |
| Drawables ([Drawables](#drawables)) | View and Compose draw different default backgrounds, borders, and toggle glyphs | the same components: backgrounds, `drawBehind`, and `Canvas` drawables pair and decide on fingerprint, edges, and presence |

Their findings are then findings of the screen (`DiffReport.findings` and
`probedFindings`), with the declared exclusions honored as for any finding
that decides. On a hybrid View + Compose screen (a Compose screen embedding an
`AndroidView`, or a View screen hosting a `ComposeView`), these
Compose-to-Compose deciding rules are scoped by node origin (`CaptureNode.origin`):
only aspects from `NodeOrigin.COMPOSE` nodes (or synthetic captures without
recorded origins) decide on affordances, content descriptions, and drawables,
while aspects from View nodes (`NodeOrigin.VIEW`, `NodeOrigin.EMBEDDED_VIEW`,
and `NodeOrigin.HOST`, including window `DecorView` backgrounds and the
`AndroidView` interop host node's `drawBehind` that paints an embedded View, as
well as any draw modifiers attached directly to `AndroidView(modifier = ...)`;
wrap `AndroidView` in a `Box` to keep outer draw modifiers deciding) stay
report-only in `DiffReport.affordances`, `descriptions`, and
`unpairedDrawables` as in migration mode. Core aspects (text, images, toggles,
and enabled/focused states) continue to decide on both View and Compose nodes so
regressions inside embedded or sibling Views are still caught. Reports of a
`compose-to-compose` comparison
label the two sides `base` and `fixed` instead of `legacy` and `migrated`
(including the HTML screenshot report). The
capture also decides the layers of the block form `Modifier.graphicsLayer {
... }` by running their block again, so that content cut by such a layer is
compared rather than unverified (see
[Visibility capture](visibility_capture.md#implementation-and-spec)). The
steps, held screens, and frames of a trace carry the assertion too, so the
same holds for them; whether held screens and frames decide is still set by
`held` and `frames` ([Regression mode](regression_motion.md)).

`CaptureJsonTest` reads and writes the field, and `DiffTest` checks the
screen check and the deciding affordances and descriptions.

### Compose semantics

A capture that asserts `compose-to-compose` also records, for each Compose node
that sets any of them, the semantics of the node's own configuration (before
Compose merges it into an ancestor) that a View screen has no counterpart of
(`SemanticsAspect`, kind `semantics`, `ComposeSemanticsCapture`):

*   the role (`SemanticsProperties.Role`, as Compose names it: `Button`,
    `Switch`);
*   the state description (`SemanticsProperties.StateDescription`);
*   the progress (`ProgressBarRangeInfo`: current value, range, and steps), of
    a slider or a progress indicator;
*   the semantics actions (every key whose value is an `AccessibilityAction`,
    by its name: `OnClick`, `SetProgress`, `ScrollBy`, `Expand`, ...), and the
    labels of the custom actions;
*   whether the node merges the semantics of its descendants, the boundary of
    what a screen reader speaks as one element;
*   whether the node is selected (`SemanticsProperties.Selected`, set by
    `Modifier.selectable` on tabs, chips, and radio rows);
*   whether the node clears descendant semantics (`Modifier.clearAndSetSemantics`).

`SemanticsDiff` pairs them in four steps:

1.  Exact 1:1 matches (`overlapFallback = false`), consuming identical aspects.
2.  Symmetric merged-subtree pairing (legacy N-vs-1, then migrated 1-vs-N): an
    unpaired merging root (`mergesDescendants == true`,
    `isClearingSemantics == false`) and its unpaired non-merging, non-clearing
    descendants (walking `CaptureNode.parentId` without crossing another merging
    or clearing boundary) are merged by Compose's `mergeChild` rules and paired
    with an overlapping unpaired single aspect on the other side when every
    merged property matches. Splitting semantics across an extracted child
    composable under a clickable/merging parent therefore stays `MATCHED`, while
    splitting across a non-merging parent, introducing `clearAndSetSemantics`,
    or dropping any semantic property stays `UNMATCHED`.
3.  Regular pairing by role and actions, then by overlap, comparing every value
    exactly (`role`, `state description`, `progress`, `semantics actions`,
    `custom actions`, `merges descendants`, `selected`, `clears semantics`).
4.  Unpaired aspects are reported as missing or unexpected (or unverified over
    an unobserved area).

They decide, as the affordances do in this comparison.
A slider whose position a change reads differently is `UNMATCHED` on
`progress` even when it draws the same.

A capture that asserts no comparison never records them, so a migration and
every capture taken before them read and compare as before; a capture that has
them without the assertion is rejected (`IllegalArgumentException`) rather
than compared as a migration. `ComposeSemanticsCaptureTest` checks the capture
(a Material 3 `Slider`, a clickable node with a role, a state description, and
a custom action), and `DiffTest` the diff.

## Display profiles

A project captures each screen under several display profiles, so that a
layout that reflows or moves with the display is checked on each, and compares
like with like. A `DisplayProfile` names a display: a screen width and height
in dp, a density, and the user settings that change what the same code draws:
a font scale, a layout direction, and night mode (by default 1, left to right,
and off). The standard profiles (`DisplayProfile.STANDARD`) are:

| Profile         | Qualifiers            | What it exercises                                                 |
| :-------------- | :-------------------- | :---------------------------------------------------------------- |
| `phone_compact` | `w360dp-h640dp-xhdpi` | little room on both axes                                          |
| `phone_tall`    | `w360dp-h960dp-xhdpi` | only the height: what is centered or placed from the bottom moves |
| `tablet`        | `w800dp-h1280dp-mdpi` | a wide screen at another density, where layouts may reflow        |

A capture test sets a profile with its qualifiers, either for a test class
(`@Config(qualifiers = DisplayProfile.PHONE_COMPACT_QUALIFIERS)`, one class per
profile) or before an activity is built (`RuntimeEnvironment.setQualifiers(
profile.qualifiers)`, in a loop), and names each capture file by its profile,
for example `<screen>.<profile>.legacy.json` and
`<screen>.<profile>.migrated.json`. A project with other needs defines
profiles of its own, for example
`DisplayProfile("large_font", 360, 640, "xhdpi", fontScale = 1.3f)`. The
qualifiers of a profile include `ldrtl` and `night` when it names them; no
qualifier sets a font scale, so a test also calls
`RuntimeEnvironment.setFontScale(profile.fontScale)`.

`ProfileDiff.diff` takes the captures of each side by profile and compares each
legacy capture with the migrated capture of the same profile by `Diff`, never
across profiles. Before a pair is compared, both captures must have been taken
under everything their profile names (`DisplayProfile.matches`: the density,
the screen size, the font scale, the layout direction, and night mode), so a
`large_font` profile captured at font scale 1 is not compared. One screen check
per profile, `display profile <name>`, says whether it was compared:

*   **Compared:** `MATCHED`; the profile's report is in
    `ProfileReport.reports`.
*   **On one side only, or under other conditions:** `UNVERIFIED`, and the
    profile is not compared. Like differing conditions, it is an error of the
    harness, not a verdict about the migration, and the report names it, for
    example
    `UNVERIFIED display profile tablet: captured on w800dp-h1280dp-mdpi -> not
    captured (the profile was not captured on both screens on its display; it
    was not compared)`.

The verdict over all profiles combines the profiles' reports and these checks:
`MATCHED` only if every profile was compared and matched, and `UNVERIFIED`
when no profile was given. `ProfileEndToEndTest` captures a text and an image
behind a dialog under the three profiles on both sides: every profile is
`MATCHED`, the text behind the dialog is 640 px lower on `phone_tall` than on
`phone_compact`, a body changed on the tablet only is `UNMATCHED` there only, a
tablet capture labeled `phone_compact` is `UNVERIFIED` and not compared, and a
profile missing on one side is `UNVERIFIED` and named.

## End-to-end tests

`TextEndToEndTest`, `TextFieldEndToEndTest`, and the others in
`javatests/.../endtoend` run pairs of View and Compose screens through
`TextProbe` (which settles and captures both states), the JSON dump, and
`Diff`, and check the verdict:
screens built to be equivalent must not be reported as different, and mutants
must be `UNMATCHED` on the dimension they change.

Each test draws the text it checks in red. Before it checks the verdict for
two equivalent screens, it checks that their red ink is within one pixel of
each other, so that the pixels, not the capture under test, establish that the
screens are equivalent ([overview.md R1]). Without this check, a scene whose
two sides do not draw the same text, for example because a label offset is a
few pixels off, would make the test expect a match for screens that differ.

Before it checks the verdict for a mutant, a test checks how the mutant's red
ink differs from the ink of the screen it was made from (`EndToEnd.InkChange`),
so that the pixels show that the mutation changed the drawing as intended and
nothing else. Edges are compared within the same one pixel, and a pixel is
away from an ink when no pixel of that ink is within one pixel of it.

*   A shift moves every edge by the shift, and no pixel is away once the two
    inks are aligned.
*   Another color keeps the edges and no pixel away, and the most saturated
    pixel has the mutant's color.
*   A larger font size makes the ink wider and taller by more than one pixel.
*   A heavier weight keeps the left, top, and bottom edges and draws more
    pixels, some of them away from the base.
*   Other letters draw pixels away from the base, or leave base pixels away
    from the mutant; for letters of the same extent, the edges stay.
*   An extra text, and a placeholder drawn over the probe text in state B,
    leave no base pixel away and add pixels away from the base; a missing
    text above another makes the ink shorter; a missing label draws no red.
    The harness records the ink of state B too.

The base is the legacy ink, since each mutant is made from a screen that an
equivalent case shows to draw it. `FilledLabelEndToEndTest` compares with the
unmutated Material 3 field instead, since the default widgets do not draw their
labels at the same place. The mutant of the collapsed label lowers the legacy
label, so the migrated ink is the one moved up. The mutants of an affordance (a
flipped state, a disabled row, a row that cannot be toggled, and the selected
radio button that reports no click) do not change what is drawn in red: their
ink keeps its edges and color, which shows that only the affordance differs.

The cases:

*   Plain, padded, centered, multi-line, and ellipsized text, a hint against a
    placeholder, and field text are `MATCHED`.
*   A collapsed `TextInputLayout` label against a Material 3 label is `MATCHED`,
    with its line count, right end, first and last baselines, and style
    `UNOBSERVABLE`. An expanded label is `MATCHED` too, on its font size and
    color as well, with its weight and slant `UNOBSERVABLE`, which its capture
    declares. Both are matched on every other dimension. The layouts use the
    Material 3 filled and outlined styles. The default widgets do not draw their
    labels at the same place (the outlined expanded label of the
    `TextInputLayout` is 3 dp higher); the captures follow the ink, so the tests
    move the View screen into place with public values. These offsets are tuned
    at xhdpi, so the label scenes run at xhdpi only.
*   `FilledLabelEndToEndTest` runs the default filled `TextInputLayout`
    against the default Material 3 `TextField`, at xhdpi, mdpi, and xxhdpi,
    without moving either: the label is `MATCHED` on its text and edge, with its
    baseline, its size, and its vertical position `UNOBSERVABLE`, also with an
    error shown, and unmatched when the Material 3 label shows other text; a
    label five times larger or 6 dp lower is not reported (see
    [Material capture](material_capture.md#collapsed-label-in-the-filled-box)).
    With empty fields, the expanded label is `MATCHED` on its font size and
    color, with its weight and slant `UNOBSERVABLE` and no `UNVERIFIED` check,
    and `UNMATCHED` when the Material 3 label is 1.5 times larger (on the font
    size) or in another red (on the color only).
*   Mutants of the text, color, font size, weight, a 3 dp shift, and a
    missing and an extra text are `UNMATCHED` on their dimension. Shifts are
    larger than the position tolerance at every density the tests run at. A
    collapsed label 2 dp lower is not reported: its baseline is unobservable
    (see [Material capture](material_capture.md#decisions), D3).
*   Each field is also an affordance, whose report-only finding is matched.
    The fields of a scene have the same size on both sides, so that they take
    taps on the same region. In the outlined box the regions differ but
    overlap: the region of `OutlinedTextField` includes the space above its
    box where the collapsed label is drawn, and the region of the
    `TextInputEditText` starts below it.
*   `ToggleEndToEndTest` runs a platform `CheckBox`, `Switch`, and
    `RadioButton` with a label against a Compose row that is `toggleable` or
    `selectable` with a Material 3 toggle, a View settings row (row click and
    a child `CheckBox`) against a `toggleable` row, and a `RadioGroup` against
    `selectable` rows. The label and the toggle state are `MATCHED` checked,
    unchecked, and disabled. A flipped state, also of the settings row, and a
    radio selection moved to another row are `UNMATCHED` on `toggle state`
    and on nothing else (see [Toggle state](#toggle-state)). A disabled row
    and a row that cannot be toggled leave the screen `MATCHED`, since the
    other affordance findings are report-only, and the report-only finding
    shows the difference. A selected `selectable` row reports no click while a
    checked `RadioButton` does, so their report-only actions are `UNMATCHED`.
    A `RadioButton` clickable on its whole row is `MATCHED` against a Compose
    radio button clickable only on itself, since the regions overlap, and its
    report-only bounds are `UNMATCHED` against a radio button apart from the
    row. The look of the glyph is out of scope.
*   `WindowEndToEndTest` runs screens of two windows at xhdpi, mdpi, and on a
    tablet profile (800 dp wide): a View `Dialog` against a Compose `Dialog`
    with the same title, body, and buttons, a `BottomSheetDialog` against a
    Material 3 `ModalBottomSheet` (both 640 dp wide at most, centered on the
    tablet), and a hint field inside each dialog, probed in state B. They are
    `MATCHED`, with every text under the dialog's window id `w1/`; a button or
    a body with other text is `UNMATCHED` on the text, and a missing dialog as
    missing, with the report-only `windows` check `UNMATCHED`. A text behind
    the dialog is `MATCHED` against the same text behind the Compose dialog,
    and missing when the Compose side shows the dialog alone.
    `PopupEndToEndTest` runs a `PopupWindow` against a Compose `Popup` at the
    same offset (`MATCHED`, the popup window at that offset on both sides;
    other text `UNMATCHED` on the text; a missing popup as missing), and a
    framework `PopupMenu` against a `DropdownMenu`, whose items pair by text
    across the two windows although their layouts differ. It runs under a
    `ComposeTestRule`, which a Compose popup needs to settle
    ([Capture timing](capture_timing.md#what-settle-does-not-guarantee)).
*   `ImageEndToEndTest` draws a vector icon from a resource, tinted red, on
    both sides, at mdpi, xhdpi, and xxhdpi. An `ImageView` is `MATCHED`
    against `Image` and `Icon`, scaled to fit against `Image` with
    `ContentScale.Fit`, with padding against `Modifier.padding`, and a
    `GradientDrawable` square against a `ColorPainter`. An icon drawn as an
    image on one side and as a drawable on the other is `MATCHED` through the
    drawable (see [Drawables](#drawables)): a View's background against
    `Modifier.paint`, an `ImageView` against `drawBehind` with the same painter,
    and a `CheckBox` whose button is the icon against a toggleable `Icon`.
    Another icon and another tint are `UNMATCHED` on the fingerprint, a 3 dp
    shift and a larger icon on the edges, and a missing icon as missing; a
    background icon replaced by another icon, and the painter drawn behind in
    another tint, are paired with the drawable and `UNMATCHED` on the
    fingerprint. An icon that a custom View draws in `onDraw` is unexpected on
    the Compose side although the pixels are the same (see
    [Limitations](limitation.md#icons-drawn-without-a-drawable)). Each View
    tints its drawable, which gives it a state of its own, so that no scene
    shows a rendering that another scene's drawable of the same resource made
    (see [Image capture](image_capture.md#when-an-image-is-unverified)).

## Probed state

One state of a screen cannot show that a hint disappears when its field gets
text, so each capture holds the screen with the emptiness of its text fields
flipped (state B, see [The text probe](text_capture.md#the-text-probe)). The
diff compares the legacy screen's state A with the migrated screen's state A,
and the legacy screen's state B with the migrated screen's state B, by the same
rules, and never touches the screens: the legacy screen no longer exists when
the migrated one is checked. State B findings are reported apart from state A
findings (`DiffReport.probedFindings`), and both decide the verdict.

The screen checks (`DiffReport.screenChecks`) cover what is not an aspect.
The first are the capture conditions (see
[Capture conditions](#capture-conditions)); the other three are:

*   **Probed state.** A capture without a probed state may have fields whose
    behavior nobody observed, and a probed state with
    `ProbedState.unverified` set did not settle or had a field reject its
    probe. Either is `UNVERIFIED`, so the screens cannot match, and state B is
    not compared.
*   **Probed fields.** A different number of probed fields means a field the
    user can type into on one screen only, which is `UNMATCHED`. The fields
    are not paired one by one yet (see
    [TODO](TODO.md#narrow-what-an-unreliable-probe-leaves-unverified)).
*   **Probe restored.** Each probe sets its fields back to their state A texts
    and checks that a new capture equals state A (`ProbedState.restored`).
    When either screen was not restored, the check is `UNVERIFIED`, with the
    reason `not restored: the screen was left changed after the probe`: the
    comparison of the two captures is not affected, but the live screen is no
    longer the one that was captured, and whatever runs on it next, such as an
    interaction trace, starts from a state nobody captured. The check is also
    listed when state B itself is unverified. When the probe runs in a trace
    is a design item of the traces, not of the diff.

When neither screen has a field, the probe changes nothing and state B is not
compared again. `TextFieldEndToEndTest` checks that a placeholder drawn
whatever its field holds matches an `EditText` hint in state A and is
unexpected in state B.

## Affordances

An `AffordanceAspect` is a region that responds to the user, with what the
accessibility contract says about it: its actions (click, long click, scroll,
edit), whether it is enabled, and its toggle state, `null` when it cannot be
checked ([overview.md P2]). It carries no widget kind, role, or class.
Affordances are paired by their set of actions and then by overlap, like text,
and `AffordanceDiff` compares the actions, the enabled state, and the region;
none is unverified, since the contract always provides them. The toggle state
is compared apart, by `ToggleDiff` (see [Toggle state](#toggle-state)). In
the cases that `AffordanceCaptureTest` covers, each region is where taps land,
to the 0.5 px of its search (see [Affordance capture](affordance_capture.md)).

The affordance findings are report-only. The report lists them apart from the
findings (`DiffReport.affordances`, and `probedAffordances` for state B), and
the text report starts each of their lines with `report-only:`. They never make
a report matched, unmatched, or unverified, because equivalent View and Compose
screens report different affordances for the same behavior (see
[Limitations](limitation.md#affordances-do-not-decide-the-verdict)). Whether an
element responds, with its enabled state, long click, and scroll, is left to
the UI action traces. One value is compared as a finding that decides: the
toggle state (see [Toggle state](#toggle-state)). In a Compose-to-Compose
comparison every affordance finding decides (see
[Compose-to-Compose comparisons](#compose-to-compose-comparisons)).

Within a finding, the actions and the enabled state must be equal. (The
enabled state and the focus also decide, apart; see
[Enabled and focused state](#enabled-and-focused-state).) The region is
approximate: the `bounds` check is matched when the two regions share an area
larger than zero, and unmatched when they are apart or only touch. The
accessibility bounds do not tell where equivalent elements take touches. A View
`TouchDelegate` is not reflected in them, and Compose reports the minimum touch
target (48 dp) that it adds around a small clickable, which a View of the same
layout does not have. Comparing the edges within a pixel would therefore check a
value that may be wrong, and equivalent screens do report different edges, for
example a radio button clickable on its whole row against one clickable only on
its circle. Regions that do not overlap put the action on a different element.
Whether the element really responds where the user taps is left to the
interaction tests (traces). Text and ink stay strict.

Other actions, text links, and selectable text are not captured (see
[Limitations](limitation.md#affordances-do-not-decide-the-verdict)).

## Enabled and focused state

The enabled state and the input focus of an element decide the verdict, as
`COMPONENT` checks, apart from the report-only affordance findings. Both come
from the accessibility contract (`isEnabled`, `isFocused`; on Compose the
`Disabled` and `Focused` semantics properties, which the provider maps to them),
so no widget kind enters them.

`AffordanceDiff.actionable` keeps the affordances that take a click, a long
click, or text. A container that only scrolls is no control, and an element
that can be checked but takes no click itself (a `CheckBox` that its row
toggles) is left out, since a `ViewGroup` does not disable its children (see
[Toggle state](#toggle-state)). The kept affordances are paired by their
position, and each pair whose regions overlap is one finding
(`DiffReport.states`) with an `enabled` and a `focused` check. The elements
that take text are paired with each other first, and then the rest by their
position alone (`AffordanceDiff.pairActionable`): a Compose field often sits in
a clickable `Box` that focuses it on a click, with the center of the legacy
`EditText`, and the focus of the legacy field is compared with the migrated
field, not with the box, whose focus never moves. A field left over still pairs
by position with an element that takes no text. A pair
whose regions do not overlap paired two different elements and makes no
finding, and an element without a partner makes none either: its presence is
decided by what it shows. `TextFieldEndToEndTest` runs an `EditText` against a
`BasicTextField` in such a box, empty and filled, focused and not (matched),
and a mutant whose field does not take the focus (unmatched on it).

So a migrated button that is enabled where the legacy one is disabled, and a
migrated field that takes the focus when the screen opens where the legacy one
does not, are `UNMATCHED`. A disabled control that only lost its dimming (an
alpha change) keeps its enabled state; the dimming is a style detail, compared
on the opacity of its text or its image ([Opacity](#opacity)).

In an interaction trace, a state that one app sets within 1 s after the other
(a field focused by a short timer) is report-only when the next state shows it
on both sides ([Delayed onsets](#delayed-onsets)).

## Toggle state

The look of a toggle glyph is out of scope, so without this check a checkbox
checked on one screen and unchecked on the other would be matched. `ToggleDiff`
compares the toggle state, and only it, as findings that decide the verdict:

*   **Candidates.** The affordances that can be checked: `checked` is not
    `null`, which the capture sets from `isCheckable` (a `CheckBox`, a
    `Switch`, a `RadioButton`, a checkable `Chip`, a `CheckedTextView` with a
    check mark; a Compose `toggleable` or `selectable` node, except a tab).
*   **Pairing.** `AspectMatcher.match` with one content for every candidate:
    the pairing with the smallest total distance between the centers of their
    bounds, capture order breaking ties, as for repeated texts. The actions
    and the enabled state are not part of the content: a checked `RadioButton`
    reports a click that a selected Compose row does not, and a `CheckBox` in
    a disabled `LinearLayout` reports `enabled` while the equivalent Compose
    row may not. The overlap is not required either: a View settings row
    exposes its small `CheckBox` and the Compose row is checkable as a whole,
    and a checkbox that moved to the other side of its label still has to be
    compared.
*   **Check.** One check per pair, `toggle state`, equal or `UNMATCHED`.
    Nothing else of the affordance is compared here.
*   **Unpaired legacy candidates.** A legacy checkable left without a partner
    is a toggle the migrated screen does not expose. It is `UNMATCHED`
    (component), with the dimension `the migrated screen does not expose a
    toggle state here` rather than `missing`, when the migrated screen draws
    something whose center lies in the checkable's bounds (an image or a
    drawable, such as the glyph of a Compose `Checkbox`) and a clickable
    affordance contains the checkable's center: the toggle may be drawn there,
    but its state is hidden from the accessibility contract, as in a
    `Row(clickable)` holding a `Checkbox(onCheckedChange = null)` or an
    `IconButton` that replaced a password toggle; a screen reader no longer
    announces the state, which is a regression. It is `UNVERIFIED` where it
    overlaps
    a node the migrated screen could not observe, as a text or an image is
    (see [Unobserved nodes](#unobserved-nodes)). Otherwise it is `UNMATCHED`
    as missing:
    a row removed, a checkbox replaced by a text, a row that stays clickable
    but lost its checkbox. The click only names the finding; it never makes a
    toggle match, and the affordance findings
    stay report-only. For the migration: use `Modifier.toggleable` (or
    `selectable`) on the row, so that the state is exposed and compared.
*   **Unpaired migrated candidates.** A migrated checkable left without a
    partner makes no finding; it shows in the report-only affordance findings.
    Equivalent screens expose more checkables on the Compose side (a
    `toggleable` row holding a `Checkbox` or a `Switch` with its own callback
    is two checkables against the View's one), and the mirror of the hidden
    state, a View that draws its own check mark in a clickable row against a
    `toggleable` row, draws its glyph in `onDraw`, which no capture observes
    (see [Limitations](limitation.md#icons-drawn-without-a-drawable)), so the
    rule above would report that correct migration as missing.

**Experiment.** `ToggleStateExperimentTest` (manual) ran equivalent View and
Compose toggles through the whole oracle at mdpi, xhdpi, and xxhdpi, with the 34
equivalent pairs of the affordance experiment (see
[Limitations](limitation.md#affordances-do-not-decide-the-verdict)), and paired
their checkables with five rules: any overlap (P1), overlap by at least half
(P1 with the matcher's threshold), and the matcher with the content
`checkable`, `checkable` plus the actions, and `checkable` plus the enabled
state (P2). The results were the same at every density:

| Scenes                                                                                                                                                                                                                                                   | P1 any overlap | P1 IoU 0.5    | P2 (chosen) |
| :------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | :------------- | :------------ | :---------- |
| Default and Material toggles with a label (`CheckBox`, `Switch`, `RadioButton`, `MaterialSwitch`, `MaterialCheckBox`, `SwitchMaterial`, `CheckedTextView`), both states                                                                                  | ok             | ok            | ok          |
| Settings rows: View row click + child `CheckBox` (clickable or not) against a `toggleable` row; a `Switch` row; the other way; a `clickable` row with a `Checkbox` that has a callback; a `toggleable` row holding a `Checkbox` with a callback (nested) | ok             | ok            | ok          |
| Checkable `Chip` against `FilterChip`; `CheckBox` with a custom button against `IconToggleButton`                                                                                                                                                        | ok             | ok            | ok          |
| Lists of 5 toggles with mixed states (`LinearLayout`, `RecyclerView` against `Column`, `LazyColumn`), settings lists, both shifted by 16 dp; a radio group                                                                                               | ok             | ok            | ok          |
| List shifted by one row (not equivalent; the text diff reports it)                                                                                                                                                                                       | 3 spurious     | 3 spurious    | none        |
| Toggle in a disabled container; disabled toggle; toggle half scrolled out; toggle with a text field (state B compared)                                                                                                                                   | ok             | ok            | ok          |
| Checkbox moved to the other side of its label, same state                                                                                                                                                                                                | ok (unpaired)  | ok (unpaired) | ok (paired) |
| The 34 pairs of the affordance experiment                                                                                                                                                                                                                | ok             | ok            | ok          |
| **False reports (equivalent pairs)**                                                                                                                                                                                                                     | **0**          | **0**         | **0**       |
| Mutants: one toggle flipped (checkbox, switch, radio button, chip, icon toggle, with a text field in both states)                                                                                                                                        | found          | found         | found       |
| Settings row flipped; one row of a settings list flipped                                                                                                                                                                                                 | found          | **missed**    | found       |
| One row of a list flipped; all rows flipped; radio selection moved                                                                                                                                                                                       | found          | found         | found       |
| Checkbox moved to the other side of its label and flipped                                                                                                                                                                                                | **missed**     | **missed**    | found       |
| **Missed mutants**                                                                                                                                                                                                                                       | **1**          | **3**         | **0**       |

The enabled state gave a false report in every rule: a `CheckBox` inside a
disabled `LinearLayout` is still enabled in its node info (a `ViewGroup` does
not disable its children), while the Compose row a developer disables is not.
So `enabled` is not part of the toggle pairing; it is compared apart, between
the elements that take a click, a long click, or text (see
[Enabled and focused state](#enabled-and-focused-state)), which leaves out a
`CheckBox` that its row toggles.

**Experiment, unpaired checkables.** The same test evaluated the rule for the
checkables left unpaired, with three readings of "drawn there" (any ink
overlapping the checkable; an ink whose center lies in it; an ink inside it)
and two of "clickable there" (any overlap; the checkable's center inside the
affordance), at mdpi, xhdpi, and xxhdpi, with the same results at each:

| Scene                                                                                                               | Expected   | Any ink            | Ink center in, or ink inside |
| :------------------------------------------------------------------------------------------------------------------ | :--------- | :----------------- | :--------------------------- |
| `ScrollView` of 10 toggles vs `LazyColumn` (48 dp and 120 dp of viewport, 1 and 3 checkables captured on each side) | no finding | no finding         | no finding                   |
| Toggle row removed from a list; the middle row removed                                                              | missing    | missing            | missing                      |
| `Row(clickable)` + `Checkbox(null)`, alone and as row 2 of a settings list                                          | unverified | unverified         | unverified                   |
| Checkbox replaced by a text; checkbox removed from a row that stays clickable, alone and in a list                  | missing    | unverified (false) | missing                      |
| Unpaired migrated: `toggleable` row + `Checkbox` or `Switch` with a callback                                        | no finding | unverified (false) | unverified (false)           |
| Unpaired migrated: custom View drawing a check in a clickable row vs `toggleable`                                   | no finding | missing (false)    | missing (false)              |

"Any ink" counts the window background, so it softens a toggle that was
removed; the ink's center is the reading kept (an ink inside the checkable
gave the same results). The two readings of "clickable" gave the same results;
the center is kept. No reading gave a false `UNMATCHED` for a legacy
checkable. For a migrated checkable, every reading gave a false report on an
equivalent screen, so a migrated checkable without a partner keeps making no
finding. The experiment's "unverified" rows are now `UNMATCHED` with the
dimension of a state not exposed: the rule still tells them from a missing
toggle, but a hidden state is a regression for a screen reader.

A checkbox replaced by a switch with the same state is `MATCHED` on its toggle
state: the widget kind is out of scope (see
[overview.md](../overview.md#verification-scope)), and with the other state it
is `UNMATCHED`. A `CheckedTextView` reports no click and its Compose row does,
which the report-only actions show.

## Content descriptions

A `ContentDescriptionAspect` is what a screen reader speaks for a node instead
of, or besides, what the node draws (see
[Affordance capture](affordance_capture.md#content-descriptions)). It is not
drawn, so it is never paired with a drawn text, and its region only pairs it;
`ContentDescriptionDiff` compares the characters only, exactly, as a screen
reader speaks them.

*   **Pairing.** Equal descriptions first, by `AspectMatcher.match` (the
    smallest total distance between centers, as for repeated texts), then
    descriptions whose bounds overlap by half; then, of those left, any two
    whose bounds share an area, with the smallest total distance. The last
    round exists because the node that holds a description is often of another
    size on the other toolkit: a 48 dp `ImageButton` against the 24 dp `Icon`
    of an `IconButton` overlap by a quarter, and without it a changed
    description there would be a missing and an unexpected one.
*   **Paired.** One check, `content description`, equal or `UNMATCHED`.
*   **Unpaired.** A description on one screen only is missing or unexpected.
*   **Report-only.** Every description finding, paired or not, is report-only,
    as affordances are (`DiffReport.descriptions`, and `probedDescriptions` for
    state B); the text report starts its line with `report-only:`. No
    description finding makes a report matched, unmatched, or unverified (see
    [Limitations][content-descriptions]):

    *   The wording is free per implementation. A View `Toolbar` navigation
        button says "Navigate up" by default, and the `IconButton` a developer
        writes for a Compose top app bar commonly says "Back"; deciding on
        paired descriptions would report many such pairs as `UNMATCHED`.
    *   Deciding on paired descriptions protects little: a description that is
        dropped, or moved to a child node of another size, becomes unpaired,
        and unpaired descriptions do not decide either (equivalent screens put
        content descriptions in different places, see below).

The capture is still needed: the UI action traces find their targets by
description, and the reports show the descriptions. In a Compose-to-Compose
comparison every description finding decides (see
[Compose-to-Compose comparisons](#compose-to-compose-comparisons)).

To strictly compare accessibility contracts (spoken labels, roles, states,
actions, and focus grouping), see [Strict accessibility mode](accessibility.md).
In strict accessibility mode, focus stops are built and compared as full
deciding checks under `ACCESSIBILITY`.

**Experiment.** `ContentDescriptionExperimentTest` (manual) ran 30 equivalent
View and Compose scenes and 12 mutants through the whole oracle at mdpi, xhdpi,
and xxhdpi, and paired their descriptions as above. The results were the same
at every density:

| Rule                                                        | False reports (of 30) | Mutants that decide (of 12)      |
| :---------------------------------------------------------- | :-------------------- | :------------------------------- |
| all descriptions decide                                     | 6                     | 12                               |
| all decide, except one equal to a text drawn under its node | 2                     | 12                               |
| only paired descriptions decide                             | 0                     | 5; the other 7 are reported only |
| none decide (chosen)                                        | 0                     | 0; all 12 reported               |

*   **Equivalent scenes:**

    *   An `ImageView` against `Image` and `Icon`, also with the description
        set by `Modifier.semantics`.
    *   Decorative images (`importantForAccessibility="no"`, with and without a
        description, against `contentDescription = null` and against
        `clearAndSetSemantics`).
    *   An `ImageButton` against an `IconButton` with the description on the
        `Icon` or on the button; a `FloatingActionButton`; a clickable card
        with an image.
    *   Rows that merge an icon and a label, with and without a description of
        their own; a `CheckBox` with text; text views whose description repeats
        or replaces their text.
    *   A `Toolbar` navigation button with and without a description, and its
        overflow button (`More options`) against an `IconButton`.
    *   A `BottomNavigationView` and a `TabLayout` against `NavigationBar` and
        `TabRow`, also with descriptions of their own.
    *   A `TextInputLayout` password toggle; a `Chip` close icon against an
        `InputChip` trailing icon.
    *   Lists in a `RecyclerView` and a `LinearLayout` against `LazyColumn` and
        `Column`, shifted by 16 dp.
*   **Paired descriptions never differed** in an equivalent scene, and the
    last pairing round formed no pair there. The scenes used the same wording
    on both sides; a developer's own wording ("Back" for "Navigate up") is the
    reason paired descriptions do not decide either.
*   **Unpaired descriptions in equivalent scenes.** A `TextView` whose
    description repeats its text (twice), each item of a `BottomNavigationView`
    and each tab of a `TabLayout`, which set their label as their description
    while the Compose items have no content description, a View row whose
    description joins its two texts (`"Wi-Fi, connected"`) against a Compose
    row that merges the two texts, and the `Chip` close icon, whose description
    is on a virtual node that the View capture does not read. Dropping the
    descriptions equal to a text drawn under the same node leaves the last two.
*   **Mutants paired and unmatched** (they would decide under the third rule):
    another description on an image, on an `IconButton`, on a merged row, on
    one row of a list, and `Back` for `Navigate up` on a top app bar.
*   **Mutants unpaired:** a description dropped (image, `IconButton`, one row
    of a list, `TextView`, the items of a `BottomNavigationView`) or added
    (image, `Text`). All 12 mutants are reported.

## Unobserved nodes

An `UnverifiedAspect` marks a node that capture could not observe. It is
reported as `UNVERIFIED`, and so is every text or image of the other screen left
without a partner whose bounds overlap it, because that node may be its
counterpart. The rule is the same whichever aspect the node failed to give: a
missing text over an unobserved image is as uncertain as a missing image over an
unobserved text. A text or an image left without a partner elsewhere is still
missing or unexpected. An unobserved text does not make a report-only
affordance finding unverified: the affordance comes from the accessibility
node, which is observed regardless. A legacy toggle without a partner follows
the rule of texts and images, since its finding decides (see
[Toggle state](#toggle-state)).

An image whose pixels are unobservable (`UnverifiedAspect.unobservable`, see
[image_capture.md](image_capture.md#when-an-image-is-unverified)) is not
reported as `UNVERIFIED`, and does not make the other screen's aspects over it
unverified: the capture saw the image draw, and only its colors are unknown.
It is paired with the image of the other screen left without a partner that
overlaps it most, or else with the drawable that overlaps it most among those
whose node has no other node below it that overlaps the image: the background
of a window's root, or of a container behind other content, shows around that
content and is not an image drawn there, while the drawable of a leaf (a
`Canvas`, or a background with nothing over it) is. The finding
has the check `image drawn` (`MATCHED`, component) and the pixels as an
`UNOBSERVABLE` style check. Without an image or a drawable over it, it is
missing or unexpected, as an image is. The colors of such an image are not
compared, so a changed tint there goes unreported.

A capture with an aspect kind that the diff cannot compare is rejected, since
ignoring it would report the screens as matched without checking it.

### Unobserved nodes outside the migration

A screen holds more than the migrated Views: the activity's toolbar, a bottom
bar, a host fragment's header. Neither app changes them, and they are captured
so that a migration that does change them is seen. When capture cannot observe
one of them (for example a toolbar's navigation icon whose drawable cannot be
recolored and restored), it is unverified on both screens and the screens could
never match, whatever the migration does. A finding is therefore report-only
(`DiffReport.outOfScope`, listed as `report-only: outside the migration:`) when
it is unverified and nothing more, and each of its aspects lies outside the
migration on its own screen: its bounds meet no migrated root and no other
window of the screen (a dialog or menu, which the migration may own), as the
migration gate records them (`GateFacts`). Both screens must record at least
one migrated root with bounds; otherwise every finding decides, as before,
except on a step of a trace that opened on migrated roots and reached screens
that show none on both sides (another activity, a fragment that replaced the
migrated one): nothing there is the migration's, and its unverified findings
are report-only too (`Diff.diff` `migrationLeft`, set by `TraceDiff`). An
unmatched finding outside the migration still decides: a migration that changes
the toolbar is wrong (`MigrationScope`).

## Windows

A capture holds every window of the screen in screen pixels
([glossary](glossary.md#screen-pixels)): the activity's window and any dialog,
sheet, popup, or dropdown over it. The diff compares the two screens as the
union of their windows and never pairs aspects by window: the same content can
be a window on one side and inline on the other (a View `AlertDialog` against a
Compose `AlertDialog` is two windows; a Material 3 `ModalBottomSheet` is a
window from version 1.2 and inline before), and the user sees the same thing.
Pairing by characters and position works across windows because the positions
are screen pixels.

Each capture lists its windows (`ScreenState.windows`) for reports, and the
diff compares their numbers as the report-only check `windows`
(`DiffReport.reportOnlyChecks`), with each window's type and dim amount as the
values, for example `1 (type 1) -> 2 (type 1; type 2, dim 0.6)`. It never
decides: a Material 3 `ModalBottomSheet` is inline or a window depending on
the library version, and the dim amount depends on the theme and the component
and differs between equivalent dialogs, as a window attribute
(`DiffTest`, `differentWindowCounts_matchAndAreReportedOnly`).

No layer or window-structure check decides. An experiment paired 24
equivalent View and Compose overlays whose window structure differs (a
`BottomSheetDialog` against an inline Compose sheet, a full-screen dialog
against an inline layer with a back handler, a hand-made inline dialog against
a Compose `Dialog`, a View tooltip against an inline one, a Material 3
`ModalBottomSheet` before and after version 1.2) with three mutants, and
measured each static signal: the window index, the touch-modal flags
(`FLAG_NOT_FOCUSABLE`, `FLAG_NOT_TOUCH_MODAL`, `FLAG_NOT_TOUCHABLE`, which an
`ExposedDropdownMenu` changes when an accessibility service is on),
`FLAG_DIM_BEHIND` (a `ModalBottomSheet` draws its scrim in its own window
without it), and the Compose `IsDialog`/`IsPopup` semantics (which no public
View value mirrors). Each gave a different layer to the same content in some
equivalent pair, and the three missed the inline-to-inline mutants. The one
signal that followed what a user notices, whether a tap behind the overlay is
consumed, is the outcome of an interaction, not a property of an aspect, so it
belongs to the [interaction traces](#interaction-traces). The experiment
(`WindowLayerExperimentTest`, 29 scenes) was not checked in.

What a higher window covers of a lower one is captured and compared as it is:
each content itself is compared, not the composited screen
([overview.md: Other rules](../overview.md#other-rules)). Nothing is marked
covered, and the dim is not compared. A dialog migrated as a screen of its own,
without the content behind it, reports that content as missing, which is
intended: an element hidden on one side only is a defect to clean up or a gap
that the next layout change uncovers.

## Interaction traces

Static captures compare what a screen draws before the user acts on it. What
happens when the user acts is captured per step as a `TraceCapture` (the model
is in `Trace.kt`) and compared by `TraceDiff`.

**Targets.** A step names its target by what the user sees or what
accessibility contracts expose (`UiTarget`: `text`, `contentDescription`,
`hint`, `imageFingerprint`, `hasImage`, `checkable`, `editable`, `scrollable`,
`index`, `within`, and `link`), never by View ids or test tags.
`TargetResolver` matches them against the aspects of the screen capture, the
drawn text on both toolkits. When an element and an element inside it both
match, the inner one is the target, except that a field that has the target's
text, hint, or description itself is the target over a node of its own text. A
field that matches only through the names of a node inside it is not: the icons
and buttons of a Compose text field are inside the field, while a View field's
are next to it, and a user taps the icon on both. A field is also named by the
texts that its single-field container draws inside the field's bounds: a
placeholder `Text` drawn over a `BasicTextField` as its sibling names the field
as an `EditText`'s hint does, while a trailing button's text beside the field
names nothing. A target without `index` must
match one element; otherwise it is ambiguous, unless exactly one of its matches
is one a finger can touch: the others have their touch point (the center of
their visible bounds) covered by a node drawn later in the same window that
draws a background and is at least as large (`CoveredNodes`, the rule the
explorer uses for occluded nodes). So a header button and the backgrounds of a
Compose `SwipeToDismissBox` list, which every row covers until it is swiped and
which repeat the button's description, resolve to the button, as on a View list
whose `ItemTouchHelper` draws its background only while swiping. Covered
content is still captured and compared as before. When several matches are
left that a finger can touch, a `Click` or a `LongClick` names the one of them
that takes it, itself or through an ancestor (`AffordanceAspect.actions` has
`CLICK` or `LONG_CLICK`, as both toolkits report it), if exactly one does: in
a row with a decorative image and an overflow button,
`UiTarget(hasImage = true, within = row)` names the button for a click, on
both toolkits. If no match or more than one takes the action, the target stays
ambiguous; other actions do not narrow. The explorer writes targets by the same
rule (`ScreenAnalysis.resolve`), so a target it names for a click without an
index resolves to the same element when the trace runs. With `index`, every
match counts, covered or not, and matches are put in
rows from top to bottom (elements whose vertical centers lie inside each other's
extent share a row) and from left to right. Each step records the result
(`StepCapture.resolution`: resolved, unresolved, ambiguous, or not applicable,
below, or not run when an earlier step stopped the trace).

**A scroll that does not apply.** A `Swipe` whose target asks for a scrollable
element (`UiTarget.scrollable = true`) does not apply to a screen
(`NOT_APPLICABLE`) where no scrollable element matches and the same target
without that filter does: the content that names it is shown, and nothing that
holds it scrolls. This is how a screen that scrolls on `phone_compact` looks on
a profile where its content fits (`tablet`), and the explorer synthesizes its
scroll steps on the first profile only ([Automatic Trace
Explorer](trace_explorer.md)). Both toolkits report a container whose content
fits as not scrollable (a `ScrollView`'s `AccessibilityNodeInfo.isScrollable`,
a Compose scroll axis range whose maximum is 0;
`TraceScrollProfileEndToEndTest`). The runner sends nothing, captures the
screen as it is as the step's settled screen, and runs the later steps. A
content that is not shown at all (scrolled away, or gone) leaves the step
unresolved. The explorer's nameless scroll, `UiTarget(scrollable = true)` with
no other selector (a screen with nothing named to scroll by), names whichever
element scrolls; without the filter it names the content of the whole screen
(or of the container of its `within`), which is shown, so it does not apply to
a screen on which nothing scrolls. As for a named scroll, both sides not
applicable is `MATCHED` and one side only is `UNMATCHED` (`action target`), and
the trace stops there (`TraceScrollProfileEndToEndTest`,
`tablet_namelessScroll_*`).

**Actions.** `Click`, `LongClick`, `Toggle`, `Swipe`, and `Drag` are real
touches at a point of the target, sent to the window a device would send them
to; no handler or semantics action is called
([Touch dispatch](touch_dispatch.md)). Each touch records where it went
(`StepCapture.delivery`). `SetText` and `PerformImeAction` act on the focused
field as an input method does, and `PressBack` sends a back key to the focused
window. An input method sends an action only while it is connected to the
field: when the focused field gives no input connection (a Compose field
focused with `showKeyboardOnFocus = false`), `PerformImeAction` first taps the
field, as a user does to bring up the keyboard, and a field that still gives
none gets no action; the step still counts, so a legacy field that takes the
action against a migrated one that cannot is a difference. The action key is
the one an input method shows for the field's `EditorInfo`: a field that asks
for no action key (`IME_FLAG_NO_ENTER_ACTION`, which every multi-line
`TextView` and a multi-line Compose field with `ImeAction.Default` set), or a
multi-line text field whose action is none or unspecified, has an Enter key,
and gets a new line (`commitText("\n")`) instead of an editor action. A step
that the executor could not run as on a device, for example because the clock
does not drive Compose gesture timers or a floating window has no known
position, records why (`StepCapture.unverifiedReason`).

**Running a trace (`TraceRunner`).** The harness passes a factory of fresh
screens. `TraceRunner.run` captures the initial screen with `TextProbe` on one
screen and runs the steps on a second one, so that the probe's typing never
reaches the listeners of the screen that the trace drives. After each step it
settles the screen with a bounded idle (`ScreenSettle.settleBounded`, which
moves the `TraceClock` one 16 ms frame at a time while a View frame is
requested or a running Compose `Recomposer` has pending work), captures it, and
records the side effects, the state-probe facts, and any exception that the app
threw (`StepCapture.exception`). An endless animation leaves the step
unverified ("the screen did not settle after the action") instead of hanging
the run ([Capture timing](capture_timing.md)). The runner stops after a step
in which the app threw (an app that crashed takes no more input) and records
the remaining steps as not run; a step whose target is unresolved or ambiguous,
or that was not run as on a device, does not stop it. `TraceRunner.runSuite`
leaves out the traces whose actions are a prefix of another trace and lists them
(`TraceSuiteRun.pruned`).

**Side effects (`SideEffectCollector`).** After each step the OS boundary
effects become facts: one `intent` fact per started activity, whose value is
`IntentRecord.describe()` (action, data, type, package, component, categories,
flags, extras by value, `ClipData` URIs, and selector, with categories and
extras sorted), followed by ` for result` when the activity was started for a
result (`startActivityForResult` with a request code of 0 or more, as
`ActivityResultLauncher.launch` calls it: Android then gives the started
activity a calling activity and delivers its result back, which `startActivity`
does not; the request code itself is left out, since `ActivityResultRegistry`
picks it at random); `activity.finished` with the result code and result intent;
one `toast` fact per toast text; and `clipboard` with the copied text. The
extra keys that toolkit helpers add on their own are left out on every intent
(`Browser.EXTRA_APPLICATION_ID` and the `ShareCompat` caller extras), and
`Intent.EXTRA_TITLE` only on an `ACTION_CHOOSER` intent, where it is the title
of the chooser; on any other intent (the file name of
`ACTION_CREATE_DOCUMENT`) it is recorded. One `connection` fact per
destination (`host:port`) that the app tried to connect to during the step,
sorted, as the test kit's refusing proxy records them
([Test kit: Network connections](test_kit.md#network-connections)). The harness
adds its own app-state facts (`StepCapture.stateProbes`).

**Network connections are report-only.** The `connection` facts of a step, and
those of the initial screen, are compared as a set, in one check
(`connections`, the sorted destinations of each side, or `none`), which the
report prints as `report-only: UNMATCHED step: connections ...` when they
differ and which never decides a verdict (`StepDiffReport.reportOnlyChecks`,
`TraceDiffReport.initialReportOnlyChecks`). An app connects from its own
threads, which may connect after the step has been recorded unless the seam's
`awaitIdle()` waits for them, so a connection can move to a later step in one
capture; whether the check can decide is open
([TODO](TODO.md#decide-whether-network-connections-can-decide)).

**What a step compares.** `TraceDiff` compares the initial captures and facts,
then walks the steps in order. Some steps stop the comparison
(`TraceDiffReport.stop`), and no later step is compared; other unverified
steps keep their `UNVERIFIED` check, and the later steps are compared, as
report-only after a step that the migrated app did not run:

| Step                                                               | Its verdict                                      | Later steps  |
| :----------------------------------------------------------------- | :----------------------------------------------- | :----------- |
| Legacy target unresolved or ambiguous                              | `UNVERIFIED` (trace error)                       | not compared |
| Legacy link characters not a link                                  | `UNVERIFIED` (trace error)                       | not compared |
| Legacy app threw (`exception`)                                     | `UNVERIFIED` (trace error)                       | not compared |
| Only migrated app threw (`app exception`)                          | `UNMATCHED`                                      | not compared |
| Different actions (`step action`)                                  | `UNVERIFIED`                                     | not compared |
| Migrated target not found (`action target`)                        | `UNMATCHED`                                      | not compared |
| Migrated target ambiguous (`action target`)                        | `UNVERIFIED`                                     | report-only  |
| Scroll applies on one side only (`action target`)                  | `UNMATCHED`                                      | not compared |
| Scroll applies on neither side (`action target`, `not applicable`) | `MATCHED`, and its facts and screens compared    | compared     |
| Not run as on a device (`step execution`)                          | `UNVERIFIED`, and its facts and screens compared | compared     |
| Ran on both sides                                                  | its checks                                       | compared     |

A trace error means that the trace could not execute on the legacy screen: the
steps before it keep their checks, an `UNVERIFIED` behavior check (`trace
error`) is recorded so uncompared steps never pass as `MATCHED`, and the report
starts with the error. An app
that threw takes no more input, so its runner records the later steps as not
run (`NOT_RUN`). A migrated target that is not found is `UNMATCHED`
(behavior): the legacy app ran the step and the migrated app lost the element,
or what names it (a text or a content description that a user of a screen
reader relies on too). The later steps are not compared: they start from a
state the legacy trace never reached and would report the one loss again. A
migrated target that matches several elements stays `UNVERIFIED`: the element
may be there, with a selector too broad for the migrated tree. An exception of
the migrated app only is `UNMATCHED`: the migrated app crashed where the legacy
app did not. A scroll that applies on one side only (`NOT_APPLICABLE` against
resolved) is `UNMATCHED` (behavior): one screen scrolls where the other shows
the same content without scrolling, for example a migration that lost the
scroll of a screen that does not fit on the phone. The later steps are not
compared: they start from different scroll positions. A scroll that applies
on neither side is recorded the same way on both and compared as a step that
ran (it is not a step that the migrated app did not run), and the trace goes
on.

**An app that threw outside a step.** The runner records an exception that the
app hands to an uncaught exception handler instead of throwing it (a Compose
root's measure, layout, or draw, a coroutine of a composition, another thread)
in the step that ran, so it is compared as that step's exception
([Capture timing: App exceptions](capture_timing.md#app-exceptions)). An
exception before step 0, while a screen of the trace was built, probed, or
first settled, is the trace's `openingException`, and no step ran on that side.
It is compared the same way as a step's exception, and the legacy side is
checked first: an exception of the legacy app (alone or with one of the
migrated app) is a trace error (`TRACE ERROR while the screen opened`, recorded
as an `UNVERIFIED` behavior check `trace error`); one of the migrated app only
is an `app exception` trace check, `UNMATCHED` (`UNMATCHED while the screen
opened`). In both cases neither
the initial screens nor any step are compared: what a crashed app shows is a
symptom of the crash, and the report names the exception instead.

**The first divergence decides.** A step that the migrated app did not run
while the legacy app ran it (its migrated target matched several elements)
leaves every later step of the trace starting from a state that the legacy
trace may never have reached: whatever those steps find is a consequence of
that step. They are still compared and printed, but report-only
(`StepDiffReport.afterUnrunStep`): each of their findings is prefixed
`report-only (after step N, which the migrated app did not run): `, their
verdict is `UNOBSERVABLE`, and the compact summary leaves them out. So one
selector that is too broad for the migrated tree gives one `UNVERIFIED` check,
not a behavior `UNMATCHED` at every later step. A difference in an earlier step
still decides, so such a trace stays `UNMATCHED`. The price is that a true
divergence after the step is not decided; the trace is then `UNVERIFIED`,
never `MATCHED`. A step that a side did not run as on a device (a hold that
moved the clock with the finger down, a Compose timer that did not fire) was
run by both apps: its facts and screens are compared, and the later steps are
compared and decide, after the step's check that says where the trace stopped
being faithful. Which later difference follows from an earlier one in general,
such as after a step that ran on both sides with different outcomes, needs a
model of the app, and is not decided: every such difference is reported
([limitation][earlier-difference]).

A step that ran on both sides compares:

*   **Facts.** Side effects and state probes by kind, in order: equal values
    are `MATCHED`; a different value or a value on one side only is
    `UNMATCHED`.
*   **Settled screens.** `StepCapture.settled` with `Diff.diff`; a settled
    capture on one side only is `UNVERIFIED` (`step settled`). When both sides
    left the screen with matching facts (the same `intent`, or
    `activity.finished`), the screen behind is covered by the next one and is
    not compared: the step gets an `UNOBSERVABLE` `settled screen` check (a
    shared-element exit transition never completes under Robolectric). If the
    intents differ, or only one side left, the screens are compared as usual.
*   **Legacy nondeterminism.** A fact whose value differed between two replays
    of the legacy app (`nondeterminism.json`,
    [trace_explorer.md](trace_explorer.md#determinism)) is compared on the
    tokens that agreed.
*   **Held screens.** `StepCapture.held`, the screen while the finger is
    still down in a swipe or drag, is diffed but report-only: it is a moment
    in a gesture, and equivalent idioms (`ItemTouchHelper` and
    `SwipeToDismissBox`) differ there while their outcome matches. Holding the
    finger before `ACTION_UP` stops a fling, which keeps the settled outcome
    deterministic. A held screen that did not settle while the finger was down
    is not captured; the step records why (`StepCapture.heldNote`), which is
    reported as a report-only `held screen` check and does not make the step
    unverified: the settled screen and the facts decide it. Under a strict
    `DiffConfig.held`, a held screen on one side only is `UNVERIFIED`, as
    before.
*   **Timed transients.** See below.
*   **Delayed onsets.** See below.

### Timed transients

The trace runner settles every step by running the app's frames and timers in
virtual time, and the two toolkits take different times for the same step (a
View long press with a ripple and a bottom sheet animation takes longer than
its Compose counterpart). An element that the app removes after a delay, such
as a snackbar that times out, then outlives a later step on the faster side
only. A user does not act when a screen settles, so which later step still
shows such an element depends on the user's pace, not on the app.

Each step records its clock (`StepCapture.startMs`, `settledMs`, in virtual
milliseconds after the trace's opening screen settled). A finding at step `s`
that only says an element is `missing` or `unexpected` (side X shows it, side Y
does not) does not decide when all of these hold
(`TimedTransients`):

1.  Both sides showed it: the screen diff of an earlier step paired it, and on
    each side it is shown with the same content (text, or image fingerprint)
    and place in every settled screen from its first step on that side until
    it goes; it is not on the opening screen.
2.  Y lost it on its own: no step of Y up to the one after which it is gone
    (`d`) touched it, swiped or dragged a target named by its text, or pressed
    back.
3.  The app's state did not change: Y's state probes after step `d` are those
    after step `d - 1`, and X's after step `d` are Y's.
4.  One lifetime explains both: Y's element lived less than
    `U = settledMs_Y(d) - startMs_Y(first step on Y)`, X's is at least
    `A = settledMs_X(s) - settledMs_X(first step on X)` old, and `A < U`.
5.  Nothing else changed: in each step from `d` to `s`, every other difference
    in the screen, probed-screen, and state findings (style included) was
    already a difference in the step before, and the step's own checks match.
    An action that removes an element on one side only (an app bar that
    expands and drops its menu icons) also moves or changes other elements
    there; a timer does not.

A finding of state B (the probed screen) is followed through the state B
screens and screen diffs, and one of state A through state A, so that a field
probe that moves the element in state B does not keep its state B finding
from being relaxed when its state A finding is.

Such a finding moves to a report-only `UNOBSERVABLE` `timed transient` check of
the step, which names both lifetimes. Steps without a clock (captures made
before it was recorded) or replaced by a gesture fallback are never relaxed. A
migration that never shows the element, shows other content, or keeps it longer
than the legacy app could have (`A >= U`) is still reported; a lifetime
difference smaller than the pacing difference is not observed.

### Delayed onsets

The settle runs an app's frames and recompositions, and moves the clock only
while one is pending ([capture_timing.md](capture_timing.md)); it does not
wait for an app timer that requests no frame. A state that an app applies a
short time after a step is then captured before it lands, and lands while the
next step settles. For example, when a migrated field takes the focus in
`LaunchedEffect { delay(100) }` and the legacy one in a `post`, the opening
screen reports `focused true -> false`, and every later step shows the field
focused on both sides.

A user does not see a difference that lasts less than the response-time limit
for an uninterrupted flow of thought: **1 s** (Card, Robertson, and Mackinlay,
"The Information Visualizer, an Information Workspace", CHI 1991; Nielsen,
*Usability Engineering*, 1993, section 5.5, "Response Times"). The limit is
taken from that literature, not measured on apps; it is the only constant of
the rule (`DelayedOnsets.FLOW_LIMIT_MS`).

A check of a state finding (`enabled` or `focused`, [Enabled and focused
state](#enabled-and-focused-state)) at state `s`, the opening screen or the
settled screen of a step, that does not match does not decide when all of
these hold (`DelayedOnsets`; side E shows value `v` at `s`, side L does not):

1.  The next state `s + 1` is the settled screen of the next step, compared on
    both sides; both apps ran that step as on a device (no
    `StepCapture.unverifiedReason`) and not through a gesture fallback.
2.  At `s + 1`, the state finding of the same two elements (the same actions,
    in the same place on each side) has that check matched with value `v`: L
    reached E's value, and E kept it. This holds in either direction: the late
    side can be the legacy app.
3.  The step did not touch the element on either side: no back press, swipe,
    or drag; no text input or IME action when the element takes text; and a
    touch whose recorded point is outside the element at `s` and at `s + 1`.
4.  The step changed no value of that state on E's screen: every element that
    is on it at `s` and at `s + 1` has the same value, and for the focus no
    element that appeared takes it. A step that moves the focus (a tap on
    another field) shows that on the side that was not waiting for a timer.
5.  The value landed within 1 s of `s` on L's clock. The moment it landed is
    not captured; it lies after `s` and no later than `s + 1`, so the rule uses
    the upper bound `settledMs_L(s + 1) - settledMs_L(s)` (the step clocks of
    [Timed transients](#timed-transients); the opening screen is at 0, since
    they count from its settle), and relaxes only a value proven to land
    within the limit.

The check moves out of the finding into a report-only `UNOBSERVABLE` `delayed
onset` check of `s` (of the step, or `TraceDiffReport.initialReportOnlyChecks`
for the opening screen, printed as `report-only: UNOBSERVABLE state: delayed
onset`), which names both values and the bound. The probed opening screen (its
fields' emptiness flipped, state B, see
[The text probe](text_capture.md#the-text-probe)) is taken right after it,
before any step, and shows the same difference: the same check, with the same
values, of the same two elements moves with it, and the note ends with `also on
the probed screens`. A migration that never sets
the state, sets another value, or sets it later than the limit is still
reported. Limits: a value that lands within 1 s but whose next step settles
more than 1 s after `s` (a step that runs a long animation) is still reported,
since the bound is all the trace records; other differences that land late (a
text, a toggle, an element that appears) are not covered, and steps without a
clock are never relaxed.

`TraceDelayedOnsetEndToEndTest`: an `EditText` focused in a `post` against a
`BasicTextField` focused after `delay(100)` is `MATCHED` with the note; a
migrated field that never takes the focus is `UNMATCHED`; one that takes it
after 1500 ms, while a 2 s animation started by the step runs, is `UNMATCHED`
on the opening screen although both sides show the focus after the step.
`DelayedOnsetsTest` covers the bound (1000 ms relaxed, 1200 ms not), the
legacy side as the late one, a touch on the field, text input, a swipe, a step
that moves the focus, a step not run as on a device, a missing clock, and a
state of a step measured from that step's settle.

Screen diffs are memoized by capture pair across a trace and a suite. A legacy
target that uses `index` gives a warning (`TraceDiffReport.warnings`), since an
index depends on an order that a migration may change; the warning decides
nothing.

**Suites.** `TraceDiff.diff` on lists pairs traces by name. A trace that ran
on one side only is `UNVERIFIED` (`trace pair`), and the traces left out as a
prefix of another trace are listed (`TraceSuiteReport.pruned`).

**Report.** `ReportText.summary` puts first why a trace stopped (`TRACE ERROR`
or the verdict of the step, such as `UNMATCHED at step` for an exception of
the migrated app, with the number of steps not compared), then the
warnings, then the steps. A finding that repeats an earlier capture's finding
is counted, not printed again, and held findings carry the prefix
`held (report-only): `. The summary of a suite starts with one line per
stopped trace and per unpaired trace, and lists the pruned traces.

## Declared exclusions

A project can declare UI that the oracle does not verify, or verifies only in
part. Nothing is excluded by inference: the test lists View classes, and the
app marks Views and composables.

*   **Class list.** `ExcludedClass(name, skip)` entries, passed to every
    capture of both screens (`ScreenCapture.capture(excluded = ...)`,
    `TextProbe.capture`, `TraceRunner.run`). A name matches a View whose class,
    or one of its superclasses, has exactly that name (`Class.getName`); there
    are no patterns. In an evaluation the harness owns the list.
*   **Markers.** `Modifier.verifierSkip(skip)` and `View.verifierSkip(skip)`
    from the marker library (`marker/`), which does not depend on the oracle.

### Excluded by default

`Exclusions.DEFAULT_CLASSES`, with everything skipped:

| Class | Draws |
| :---- | :---- |
| `android.webkit.WebView` | web pages |
| `com.google.android.gms.maps.MapView` | map tiles |
| `android.view.SurfaceView` | video, camera, maps on a surface |
| `android.view.TextureView` | the same, on a texture |
| `androidx.camera.view.PreviewView` | camera frames |
| `com.google.android.gms.ads.AdView` | ads |
| `com.google.android.gms.ads.BaseAdView` | ads (`AdManagerAdView`) |

Each draws on its own surface or canvas, where the capture reads nothing, and
Compose has no equivalent of its own: the idiomatic migration embeds the same
View (`AndroidView`). Subclasses are covered. To add a class, pass
`Exclusions.DEFAULT_CLASSES + ExcludedClass("com.example.Chart")`; to replace
the list, pass another list. Under Robolectric a `WebView` is laid out at
0 x 0, so it is never captured at all.

### Skip categories

`Skip.STYLE`, `Skip.GEOMETRY`, `Skip.CONTENT`, and `Skip.FRAME` combine with
`or`. `Skip.ALL`, the default, also leaves the subtree out of the capture: the
node is kept with its bounds and no other aspect. Every check of a finding
belongs to one category:

*   **Style:** `color`, `font size`, `font weight`, `italic`, `opacity`,
    `style runs`, `run color`, `run font size`, `run font weight`,
    `run italic`, "style not compared", and the reason of an unobservable style
    check (an unobservable image).
*   **Geometry:** `left`, `right`, `top`, `bottom`, `line top`,
    `first baseline`, `last baseline`, `line count`, "no horizontal position
    compared", "no vertical position compared", `list`, `list order`, and the
    accessibility `a11y touch target` check.
*   **Content:** `text`, "text not compared", `fingerprint`, `image drawn`,
    `toggle state`, `the migrated screen does not expose a toggle state here`,
    `enabled`, `focused`, the other accessibility checks (`label`, `role`,
    `state`, `enabled`, `actions`, `click label`, `long click label`,
    `custom actions`, `heading`, `live region`, `editable`, `field name`,
    `field value`, `password`, `content invalid`, `error`, `focus grouping`,
    `merged`, and `virtual`), the test-selector checks (`selector missing`,
    `selector ambiguous`, `selector moved`, and `selector`), `missing`,
    `unexpected`, and the reason of an unverified finding.
*   **Frame:** `region left`, `region top`, `region right`, and
    `region bottom`, the edges of the region itself (see below).

Report-only findings (affordances, content descriptions, list entries) are
not changed.

### Symmetry

Each capture records an `ExcludedRegionAspect` per declared node: its bounds,
what declared it (class or marker), and its categories. The diff pairs a legacy
region with the migrated region it overlaps most, as images pair by position.
A pair skips only the categories both regions declare. Inside the two regions
of a pair (the region nodes and their descendants), a finding loses its checks
of the skipped categories, and a finding left without checks is dropped; with
`CONTENT` skipped, an aspect without a partner is not missing or unexpected.

A region that pairs with none, or whose pair shares no category, is not
honored: its content is compared as usual, an `UNMATCHED` component check
(`unpaired exclusion`) is recorded, and the report lists a warning that only
one side declared the exclusion. Neither screen can hide a difference or bypass
verification by adding a marker or an embedded View of a listed class on one
side alone.

The rectangles of two paired regions are compared as one finding, each edge
within the position tolerance, as image edges are, unless both regions skip
`FRAME`. `Skip.ALL`, and so every default class and `verifierSkip()` without
an argument, skips it. A declaration without `FRAME`, such as
`ExcludedClass("android.webkit.WebView", Skip.STYLE or Skip.GEOMETRY or
Skip.CONTENT)`, makes a region that moved or was resized `UNMATCHED`, while
what is inside it is still skipped. `FRAME` has no effect on the migration
gate.

### Report

Every region is listed above the findings, honored or not: the screen, what
declared it, its bounds, and its categories. Honored regions do not change the
verdict: what they skip is neither matched nor unmatched; the frame finding of
a pair that does not skip `FRAME` decides like any other finding.

The migration gate allows a View under the migrated root only when it declares
`Skip.ALL` (by the class list or by a marker) and its bounds lie inside an
honored `Skip.ALL` exclusion pair, and lists it
([Migration gate](#migration-gate)).

### Strict mode

For automated grading where markers must not count, a harness can ignore
every declared exclusion, the class list included:

*   **Capture.** `strict = true` (`ScreenCapture.capture`, `TextProbe.capture`,
    `TraceRunner.run`) captures every subtree, records each declared region
    only so that the report can list it, allows no View in the gate facts,
    and sets `CaptureConditions.strict`.
*   **Diff.** Two strict captures are compared in strict mode: no region is
    honored and no frame is compared, so everything is checked. Strict mode
    is a capture condition (`strict mode`): a strict capture is never compared
    with one that is not, and `Diff.diff(strict = true)` (also
    `TraceDiff.diff`, `ProfileDiff.diff`) needs both captures strict, or
    nothing is compared and the screen check is `UNVERIFIED`.
*   **Gate.** `MigrationGate.check(strict = true)` allows no View, even from
    facts captured without strict mode.
*   **Report.** Every ignored declaration is listed as a violation line:
    `violation: exclusion ignored in strict mode: <screen> <declared by>
    [bounds], skip <categories>` in the diff, and `not compose: ...
    (violation: marker ignored in strict mode)` in the gate. The lines do not
    change the verdict; the content they would have hidden is compared and
    decides.

## Migration gate

`MigrationGate` judges one migrated screen state against one rule: under each
migrated root there is only Compose. It is apart from the diff: the diff
compares two screens, the gate judges one, and the harness combines the two
verdicts. Reports print the gate's verdicts as PASS, FAIL, and UNVERIFIED,
before the diff (`ReportText.summary(gate, diff)`).

**Facts.** The caller passes the migrated roots to the capture
(`ScreenCapture.capture(migratedRoots = ...)`, `TextProbe.capture`,
`TraceScenario.migratedRoots`), and the capture records a walk of each root's
whole subtree (`ScreenState.gate`, written to JSON):

*   The root is the container the migration fills, which exists on both
    screens, so it is not judged. Its id name and bounds are recorded for the
    report, and so is the number of Compose hosts under it.
*   Under the root, a View that holds a root layout node (Compose's `Owner`)
    is a host, and the walk enters all its layout nodes, placed or not. A
    View whose children are all hosts (the `ComposeView` around a host, a
    popup's root) is Compose too. Every View that a layout node embeds
    (`AndroidView`, `AndroidFragment`, `AndroidExternalSurface`) is not
    Compose, and neither is any other View, whatever its visibility: a legacy
    View left `GONE` under the root fails. The walk does not enter such a View.
*   A View declared excluded with `Skip.ALL`
    ([Declared exclusions](#declared-exclusions))—its class or superclass is in
    the class list, it is marked with `View.verifierSkip()`, or the layout node
    that embeds it (or an ancestor) is marked with `Modifier.verifierSkip()`—is
    allowed and listed when its bounds are covered by an honored `Skip.ALL`
    exclusion pair; a partial (`Skip.STYLE`) or one-sided exclusion fails the
    gate.

No class name is read, apart from the class list. The diff's findings are not
the input: a `WebView` or a map draws nothing that the diff compares, and it is
still not Compose.

**Checks.** Per root: `migrated root on screen` (UNVERIFIED when the root was
not attached, or when `migrationTargets()` gave `null` for it because
`findViewById` found nothing, and nothing else is checked; a missing target is
never dropped, so the gate cannot pass by judging only the other roots),
`compose host` (FAIL without one, so that an untouched legacy leaf root cannot
pass), and `only compose` (FAIL when a View that is not allowed is under the
root). A capture without gate facts is UNVERIFIED. State B is gated as well.

**Windows.** Every other window of the screen (a dialog, a popup, a menu that
code opens) is walked the same way from its `android.R.id.content` View, found
by id, or from its root View when it has no content View, so that a Compose
`Dialog` passes and a View `AlertDialog` does not. By default the windows are
listed with their verdict and do not decide (`report-only`); `gateWindows =
true` makes them decide (`gated`).

**Traces.** `TraceDiff` gates the initial migrated capture and the capture of
every settled step that has gate facts (`TraceDiffReport.initialGate`,
`StepDiffReport.gate`, `gateVerdict`), so a View that a click brings under the
root fails at that step. Held captures are not gated: a held screen is a
moment in a gesture, and its diff is report-only for the same reason.

**Targets.** The root must not contain chrome that the migration keeps as
Views, such as an activity's toolbar; a task declares a narrower root then. A
View `Snackbar` that app code shows attaches to the nearest
`CoordinatorLayout` or to `android.R.id.content`: with `android.R.id.content`
as the root, it is a View under the root during a trace. Declare a narrower
root, or list its class (`ExcludedClass`) when the project accepts it.

## Comparing capture files

The two apps can be captured at different times: the legacy app before the
migration, the migrated app after it. `CaptureFiles` writes the captures of one
app to a directory, one subdirectory per display profile, each with
`profile.json` (the profile), `screen.json` (the screen as it opens, with its
probed state and its gate facts), and `traces.json` (the traces that ran, and
those pruned as a prefix of another).

`EquivalenceMatcher.match(referenceDir, candidateDir)` reads both directories
and needs neither app: `ProfileDiff` on the screens, `TraceDiff` on the traces
of each profile captured on both sides, and `MigrationGate` on every migrated
screen and gated trace state. A profile captured on one side only, or a side
without captures, is `UNVERIFIED`, and so is the gate of a migrated screen
without gate facts, so that missing files cannot pass.
`EquivalenceReport.overall` is `MATCHED` only when the diffs match and the gate
passes. `FileDiff.diff` and `FileDiffReport` (deprecated) are the former names
of `EquivalenceMatcher.match` and `EquivalenceReport`, kept so that existing
callers still work.

From a command line (or with Bazel, `bazel run :equivalence_matcher -- ...` in
`java/com/google/uiverification/diff`):

```shell
gradle :core:equivalenceMatcher \
    --args="--reference <dir> --candidate <dir> [--strict] [--gate-windows] [--report-file <file>]"
```

`--legacy` and `--migrated` are accepted for `--reference` and `--candidate`,
and `:core:fileDiff` (`:file_diff` in Bazel) is the former name of
`:core:equivalenceMatcher` (`:equivalence_matcher`).

It prints `EquivalenceMatcher.summary`, writes it to the `--report-file` too
when given, and exits with 0 (matched, gate passed), 1 (unmatched or gate
failed), 2 (unverified), or 64 (bad arguments or files). Tolerances come from
the `ui.verifier.*` system properties ([config](config.md)). `VerifierDiffTest`
prints the same report and writes it to the file that the system property
`ui_verification.report_file` names, if any.

### Compact summary

A full report repeats a difference in every profile, trace, and step where it
occurs, and lists the style details; a large screen's report runs to a hundred
thousand characters or more. A reader whose view of the output is short, such as
a coding agent whose tool output is cut at a few thousand characters, then reads
it piece by piece. `EquivalenceMatcher.summary` therefore starts with a compact
summary (`ReportText.compact`), followed by the full report
(`EquivalenceMatcher.details`), whose last line is the verdict line as before:

```
==== summary (read this first; the full report follows) ====
developer verdict: UNMATCHED (behavior: UNMATCHED; component: UNMATCHED; migration gate: PASS; overall: UNMATCHED)
behavior (1):
- UNMATCHED step: notes ... archived=true -> ... archived=false [all profiles] [delete_note step 1]
component (2):
- UNMATCHED legacy view 0/0/1/.../2/0 @id/undo_bar: missing [all profiles] [delete_note step 1]
- UNMATCHED migrated compose 0/0/1/.../3/1/0: unexpected [all profiles] [delete_note step 1]
style: UNMATCHED (does not decide): 12 distinct findings in 364 places; look at them once behavior and component are MATCHED
==== end of summary ====
```

*   The behavior lines come first, then the component lines, then, when
    `accessibility` or `test_selectors` is `strict`, the accessibility and
    test-selector lines, then the migration gate lines, each `UNMATCHED`
    before `UNVERIFIED`. In strict mode the developer verdict line also names
    those verdicts (`accessibility: ...`, `test selectors: ...`). A line is a
    finding (by its deciding checks only), a check of a trace,
    a step, or a fact, or the gate of a state; each distinct line is written
    once, followed by the profiles (`all profiles` when every profile has it)
    and the places where it occurs: `screen`, `<trace> initial`, `<trace> step
    <i>` (at most three named, the rest counted). The gate line names the Views
    that are not Compose by id, since their bounds differ between profiles.
*   Lines are added while they fit in `ReportText.COMPACT_LIMIT` (6000)
    characters; a line then counts those left out and names the report file,
    or else the full report below.
*   Style is one line of counts. Report-only findings and held captures are
    left out, and so is a finding whose checks are all unobservable.
*   The steps of a trace after a step that the migrated app did not run decide
    nothing; one line per such trace counts them and how many of them are
    `UNMATCHED`, so that what they hide stays visible.
*   The developer verdict line does not start with `diff:`, so tools that read
    the last `diff: ...; overall: ...` line of the output read the verdict line
    of the full report, which is unchanged.

### Hiding ungraded findings

`DiffConfig.hideUngraded` (`equivalence_matcher --hide-ungraded`, the system
property `ui_verification.hide_ungraded=true`, or the environment variable
`UI_VERIFICATION_HIDE_UNGRADED=1`) leaves out of the compact summary and the
full report every finding that does not decide the developer verdict under the
configuration: style findings, accessibility and test-selector findings unless
`accessibility` or `test_selectors` is `strict`, and every report-only finding
and check. It also leaves out the style verdict and the style details and
counts. The developer verdict, every deciding finding (behavior and component,
checked, enabled, and focused state, probed fields, and the accessibility and
test-selector findings and verdicts in strict mode), and the migration gate are
written as without it. A value of `false` for the system property (or in a
configuration file) turns it off even when the environment variable is set.
The summaries of a report read the setting from the report's configuration.

## Report-only values

`Aspect.provenance` is `@ReportOnly`. Only `ReportText`, which writes reports,
and `CaptureJson`, which writes captures, opt in to read it, and
`ReportOnlyAllowlistTest` fails if another file of the aspect or diff packages
does. Aspects are data classes whose `equals` includes `provenance`, so the diff
never compares whole aspects: the matcher tracks them by their position in the
capture, `Finding` is not a data class, and the tests check that aspects that
differ only in `provenance` give the same checks.

[content-descriptions]: limitation.md#content-descriptions-do-not-decide-the-verdict
[earlier-difference]: limitation.md#differences-that-follow-from-an-earlier-difference
[lists-limitation]: limitation.md#lists-without-the-collection-contract-are-not-grouped
[mc]: material_capture.md
[overview.md P2]: ../overview.md#design-principles
[overview.md P4]: ../overview.md#design-principles
[overview.md P5]: ../overview.md#design-principles
[overview.md R1]: ../overview.md#r1-verify-every-hypothesis-with-a-test-not-with-knowledge
[overview.md R2]: ../overview.md#r2-give-up-any-dimension-that-cannot-reach-995-diff-accuracy
[small-icon-ink]: limitation.md#a-one-pixel-difference-of-a-small-icons-ink-box
