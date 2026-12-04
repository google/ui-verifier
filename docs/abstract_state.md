# State Abstraction and Structural Row Grouping

Exploration ([trace_explorer.md](trace_explorer.md)) and the coverage report
([trace_coverage.md](trace_coverage.md)) model screens as **abstract states**,
so that equivalent screens count once.

## Abstract state

An `AbstractState` is a 12-character SHA-1 over sorted tokens:

1.  **Windows**: the number of open windows (dialogs, popups, sheets).
2.  **Outside list rows**: the visible texts and content descriptions of
    non-editable nodes; for each editable field its hints and a fill token,
    `<filled>` or `<obfuscated>` (none when empty), never the typed text; for
    each affordance its actions, enabled, checked, focused, and associated
    labels.
3.  **List rows**: a multiset of row signatures, without row texts. A row alone
    in its group of a declared, scrollable collection keeps its texts (for
    example a list header's stats).

Digits in hashed texts are masked (`ScreenAnalysis.stable`): counters, dates,
and times are data, and would otherwise split states and make two runs differ.
Positions are excluded.

The associated labels of a container are those of its descendants, except
descendants inside a list row other than its own: a list container is not
identified by its rows' data (`ScreenAnalysis.ownAssociations`). An editable
field's labels include the texts of its labelled ancestor (a
`TextInputLayout`-like container with exactly one field), so an error or helper
text shown there belongs to the field.

During exploration only, a field that holds an edit value that behaves
differently from the other values of that field gets `<filled:TAG>`
([edit_values.md](edit_values.md), `ScreenAnalysis.editTags`).

`ScreenAnalysis.responseKey` is the same hash with every field reduced to
empty / obfuscated / filled and the typed values masked where texts echo them;
exploration compares edit values by it.

## Structural row grouping

Following [R4](../overview.md#r4-no-reflection-avoid-case-by-case-hacks),
nothing here inspects class names. Rows are:

*   declared collection items (`collectionItem`), and the children of a
    declared collection;
*   children of a scrollable container that share their group signature with
    at least one sibling.

The **group signature** (`rowGroupSignature`) is a hash of the sorted
affordance action sets of the nodes in the row, each marked when checkable. The
**row signature** (`rowSignature`) adds a hash of the distinct image
fingerprints in the row, so that rows with different state icons (downloaded or
not) are separate representatives. Texts never enter either.

## Novelty keys

Exploration expands a new state only if its `noveltyKeys` contain a key no
earlier state had:

*   an action class it offers (a menu, dialog, action mode item, snackbar
    action, row icon state);
*   the state of an offered control outside rows (actions, labels, enabled,
    checked, focused, fill state);
*   for a field with associated text beyond its labels (an error), that text
    with the states of the window's fields and buttons.

States that differ only in other non-interactive text are leaves.
