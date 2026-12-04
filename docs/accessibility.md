# Accessibility Verification and Test Selector Parity

The UI verifier provides strict accessibility verification and test-selector
parity checks between legacy Android Views and Jetpack Compose screens.

## Why Focus Stops and Not Raw Nodes

A screen reader such as TalkBack does not read a screen node by node. It moves
through **focus stops**: each swipe lands on one stop and speaks one sentence
built from that stop and the content merged into it ("Wi-Fi, On, Switch"). What
a blind user experiences is that list of sentences, so that is what the verifier
compares.

Comparing the raw node trees, even "flattened" into a list of nodes with their
texts, would be wrong in both directions:

*   **Equivalent screens have different nodes.** A View `Button` is one node
    with the text "Log in". A Compose `Button` is a clickable surface node plus
    a separate `Text` node. A `TextInputLayout` puts the label into the edit
    text's hint, while a Compose `TextField` has a label node inside the field.
    Material bottom navigation items store labels twice (description and text).
    Node lists differ in all these cases although TalkBack speaks the same
    sentence.
*   **Different screens can have the same nodes.** Merging decides what is
    spoken together and what can be reached. Remove `mergeDescendants` from a
    row, or put `clearAndSetSemantics {}` on a link, and every node and text is
    still there and still drawn, yet TalkBack now speaks the row as two stops,
    or cannot reach the link at all.

Building the stops with each toolkit's documented grouping rules removes false
alarms and catches real regressions.

## Focus Stop Model

Captured raw only with `-Dui_verification.accessibility=true` (`A11yNode`). The
diff builds focus stops (`FocusStop`) per screen state:

*   **View:** A non-hidden View groups its descendants when it is `clickable`,
    `longClickable`, `screenReaderFocusable`, or `editable`, unless it is a
    scroll container with recorded descendants. (R14: `focusable` alone does not
    group a View; for a focusable leaf or a focusable container that does not
    scroll, this is a documented gap until a TalkBack check, see
    [limitation](limitation.md#a-focusable-view-that-groups-nothing)).
*   **Compose:** A non-hidden node groups when its provider marks it
    screen-reader focusable, when it is `editable`, or when it has its own click
    or long click. The capture records `screenReaderFocusable` by the provider's
    rule (`isScreenReaderFocusable` in
    `AndroidComposeViewAccessibilityDelegateCompat`), from public semantics: a
    node that merges its descendants, or a leaf that no ancestor merges and that
    speaks (its own content description, text, editable text, state description,
    toggle state, selection on anything but a tab, or progress).
    `ComposeSemanticsTest.screenReaderFocusable_matchesTheProvider` checks the
    rule against the provider's info. So a speaking Compose leaf is a stop of
    its own even inside a clickable View (a header `Text` in a `ComposeView`
    inside a clickable container), and a `Text` with its own `semantics {
    onClick }` inside a clickable row is a stop whose click is compared. The
    content of a Material 3 `Button` or `IconButton` is inside a merging node,
    has no click of its own, and stays in the button's stop.
*   **Both:** A node is a stop root if it groups, or if it is not inside a
    grouping root and it speaks (has text or description), is checkable, or is
    clickable/long-clickable.

`StrictAccessibilityEndToEndTest` checks the Compose rules with equivalent pairs
(`composeHeaderInsideClickableViewVsHeaderOutside`, `rowWithClickableTitle`,
`buttonVsMaterialButtonWithIconAndText`) and mutants that drop a stop
(`mutantViewHeaderInsideClickableView`, `mutantTitleWithoutItsOwnClick`).

## Covered Compose Nodes

TalkBack reaches only the nodes that a toolkit's accessibility provider
describes. The provider of a Compose host describes no node whose touch bounds
later siblings cover entirely, nor the descendants of such a node
(`getAllUncoveredSemanticsNodesToIntObjectMap` in androidx `SemanticsOwner.kt`).
So a Compose node that its provider leaves out because siblings drawn above
cover it is **hidden** in the accessibility record (`A11yNode.hidden`): it is no
focus stop and adds no words to any stop, neither to a merging Compose node nor
to an enclosing View stop.

*   **How.** The verifier does not re-implement the coverage walk; it asks the
    provider through public API:
    `host.accessibilityNodeProvider.createAccessibilityNodeInfo(semanticsId)`
    (`ComposeAffordanceCapture.isDescribed`). A captured node always has visible
    bounds, so a node the provider does not describe is a covered one. The
    provider returns `null` for such a node, or an info without bounds when no
    accessibility service is on (as under Robolectric).
*   **What covers.** Only a sibling that is important for accessibility covers:
    a clickable node, a text, a description, a merging node. A plain background
    or a test tag covers nothing. A node covered in part is described. A merging
    node lists only its described children and its own info holds no text of
    theirs, so the sentence TalkBack builds from those children leaves the
    covered text out. `ComposeSemanticsTest.coveredNodes_areNotDescribed` checks
    each of these against the provider.
*   **Narrow exception.** Everywhere else covered content is captured and
    compared ([overview.md][overview.md composited]): the node keeps its text,
    image, affordance, and description aspects. Only the focus stops follow what
    TalkBack reads.
*   **Views are not dropped (asymmetry).** A View that a sibling drawn above
    covers stays reachable: `View.isVisibleToUser(Rect)` checks that the View is
    attached, visible with its ancestors, not transparent, and not clipped
    entirely by its ancestors, but not whether siblings cover it
    (`frameworks/base/core/java/android/view/View.java`). So the View side keeps
    every covered View as before.
*   **Why it matters.** A Compose `SwipeToDismissBox` composes the background of
    every row and draws the row over it, while a View list swiped with
    `ItemTouchHelper` draws the background only while a row is swiped. Without
    the rule, the covered background icons of the Compose list were extra stops
    that no user hears (for example a "Clear reading history" swipe background
    in a history list).

`StrictAccessibilityEndToEndTest` checks the rule with equivalent pairs
(`swipeBackgroundsCoveredByTheirRows_areNoStops`,
`coveredTextInsideAMergingRow_isNotSpoken`) and mutants
(`mutantSwipeBackgroundsShowing`: the rows cover half their width, so the icons
show; `mutantExtraVisibleButton`; `mutantCoveredTextSpokenOnLegacy`). The tap
target of the shared description stays the header button on both toolkits
(`resolvesAmongCoveredMatches_theOneAFingerCanTouch_onBothToolkits` in
`TargetResolverTest`).

## Rules (R1–R16)

Each rule removes a documented false alarm between equivalent toolkit
implementations and is tested with an equivalent pair (MATCHED) and a mutant
(UNMATCHED); the tests are in `AccessibilityDiffTest` unless the table names
another class:

| Rule | Description | Equivalent Test | Mutant Check |
| :--- | :---------- | :---------------------------------------- | :----------- |
| **R1** | Blank is absent; whitespace and NBSP collapse | `r1BlankAndWhitespace` | `LABEL` |
| **R2** | Consecutive identical fragments collapse | `r2BottomNavLabelAsDescription` | `LABEL` |
| **R3** | Labels compared as word sequences | `r3JoinedTexts` | `LABEL` |
| **R4** | Per node, description replaces text | `r4DescriptionReplacesText` | `LABEL` |
| **R5** | Role tokens from a closed table, exact equality | `r5ImageButtonVsIconButton` | `ROLE` |
| **R6** | `roleDescription` compared against English spoken role | `r6RoleDescriptionTabEnOnly` | `ROLE` (unobservable in non-en) |
| **R7** | Tri-state, checked, and selected mapping | `r7RadioSelectedAndNotSelected` | `STATE` |
| **R8** | Click presence compared from flags; click labels when enabled | `r8DisabledAndSelectedRadioClick` | `ACTIONS`, `CLICK_LABEL` |
| **R9** | Field name matched against candidates (hint, labelFor, description) | `r9FieldName` | `FIELD_NAME` |
| **R10** | Field value: empty when hint is shown; password masked | `r10FieldValue` | `FIELD_VALUE` |
| **R11** | Error: content invalid compared; legacy message spoken on migrated side | `r11ErrorSpokenAsSupportingText` | `ERROR`, `CONTENT_INVALID` |
| **R12** | Absorption: text-only stops spoken inside another stop match, unless they speak nothing or the other side's paired stop already speaks them | `r12ErrorTextAbsorbed` | `LIVE_REGION`, `r12EmptyStopIsNotAbsorbed`, `r12TextSpokenTwiceOnOneSide_isNotAbsorbed` |
| **R13** | Migrated stop inside legacy virtual host is unverified | `r13VirtualHostUnverified` | `VIRTUAL` (UNVERIFIED) |
| **R14** | Focusable alone does not group a View | `AccessibilityStopsTest.scrollViewWithFittingContentGivesOneStopPerText` | none: a migrated stop that merges the texts absorbs them (R12) |
| **R15** | Live regions: a stop keeps its root's; paired and absorbed stops also compare the live regions of the fragments both speak | `r15StopComparesRootLiveRegionOnly`, `r15LiveRegionOnAMergedChild_isComparedForPairedStops` | `LIVE_REGION` |
| **R16** | Fields pair first with fields, by a shared name (hint, label, description, or spoken words), then by overlap: an empty `EditText` speaks no words while an empty Compose field speaks its placeholder, and neither pairs with a clickable box that wraps the field at its place | `emptyFieldPairsWithTheFieldNamedAlike_notWithAWrapperAtItsPlace`, `TextFieldEndToEndTest.fieldInAClickableWrapper_isComparedWithTheField` | `FIELD_NAME` |

## Role Tokens

Role tokens map public toolkit roles into a closed enum (`RoleToken`):

*   `BUTTON`: `android.widget.Button`, `ImageButton`, `ZoomButton`, clickable
    `ImageView` and `QuickContactBadge`, Compose `Role.Button`, clickable
    Compose `Role.Image`
*   `CHECKBOX`: `android.widget.CheckBox`, Compose `Role.Checkbox`
*   `SWITCH`: `android.widget.Switch`, Compose `Role.Switch`
*   `TOGGLE_BUTTON`: `android.widget.ToggleButton`
*   `RADIO_BUTTON`: `android.widget.RadioButton`, Compose `Role.RadioButton`
*   `EDIT_TEXT`: `android.widget.EditText`, `AutoCompleteTextView`,
    `MultiAutoCompleteTextView`, Compose editable text field
*   `IMAGE`: non-clickable `android.widget.ImageView` and `QuickContactBadge`,
    Compose non-clickable `Role.Image`
*   `DROP_DOWN_LIST`: `android.widget.Spinner`, Compose `Role.DropdownList`
*   `TAB`: Compose `Role.Tab`
*   `UNKNOWN`: `SeekBar`, `ProgressBar`, `RatingBar`, etc. (unobservable role
    comparison in v1)
*   `NONE`: other layout containers and plain text

## Test Selector Parity

Captured with `-Dui_verification.test_selectors=true` (`SelectorSnapshot`). In
strict mode (`--test-selectors strict`), verifies that legacy `VIEW_ID`s exist
on the migrated screen as matching `VIEW_ID` or Compose `TEST_TAG` (`testTag` or
`testTagResource`).

The legacy entries of one id are paired one to one with the migrated entries
that answer to it, as any repeated content is: first the entries whose
accessibility stops are paired, then within paired list rows ("Repeated
content" in [diff.md](diff.md)), then by the least total distance between their
centers (`AspectMatcher.match`). So the `title` id that every row of a list
repeats pairs row by row, and a migration that tags every row the same way
matches.

*   `FOUND` (MATCHED): The paired candidate is at the same place, or its stop
    is paired with the legacy entry's stop.
*   `MOVED` (UNMATCHED): The paired candidate is on a different element.
*   `MISSING` (UNMATCHED): The legacy entry has no candidate left to pair with.
*   `AMBIGUOUS` (UNMATCHED): A candidate is left over: more migrated elements
    answer to the id than legacy ones, so a test that finds the legacy elements
    by it finds one more.

With `ui.verifier.test_selectors_uiautomator=true`, only test tags exposed as
resource IDs (`testTagsAsResourceId = true`) are considered.

## Report-Only Properties

*   **Touch target size (`a11y touch target`):** If a clickable, long-clickable,
    or editable element is at least 48 dp on legacy but shrinks below 48 dp on
    migrated (each measured with 1 dp of rounding slack, so the limit is 47 dp),
    a report-only note is recorded. It never decides the verdict. The touch
    region of a stop is the region of its root's affordance, with one cut:
    Compose grows the region of a small clickable node to 48 dp, and where the
    grown regions of two clickable nodes of one host overlap, a tap goes to the
    node whose bounds are nearer. So a Compose region is cut halfway to each
    clickable node of the same host (not an ancestor or a descendant) whose
    bounds face one of its sides and whose region overlaps it, or at that
    region's edge if it is farther (`AccessibilityStops.touchRegion`). A
    neighbor diagonal to the node cuts nothing, since the boundary there is not
    a straight line.
    `AffordanceCaptureTest.stackedSmallRows_splitTheirTouchTargetsHalfway`
    checks the cut against where taps reach stacked 24 dp and 48 dp rows, and
    `StrictAccessibilityEndToEndTest.stackedRowsTouchTargets` that 48 dp rows
    give no note and stacked 24 dp rows do. The affordance keeps the uncut
    region, as the provider reports it.

## Configuration

*   Diff mode: `ui.verifier.accessibility = off | report | strict`
*   Selector mode: `ui.verifier.test_selectors = off | report | strict`
*   UI Automator flag: `ui.verifier.test_selectors_uiautomator = true | false`
*   Selector subset: `ui.verifier.test_selector_ids = <path>` (required in
    strict test-selector mode)

[overview.md composited]: ../overview.md#compare-each-content-itself-not-the-composited-screen
