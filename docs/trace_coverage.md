# Trace Coverage Report

The Trace Coverage Report measures which UI affordances and interaction paths
are discovered on the captured screens versus which ones are exercised by
interaction traces. It runs purely on the captures written by the UI
Verification Oracle, requiring no LLM, no re-execution of the app, and no class
name heuristics.

## Overview

Differential UI testing requires executing interactive traces. While the oracle
guarantees deterministic, assertion-free verification between legacy View and
migrated Jetpack Compose implementations, test suites can have coverage gaps:
actions or gestures that were never executed on certain controls or list rows.

The trace coverage report computes:

1.  **Discovered Affordances**: On every visited screen (the initial opened
    screen and the settled screen after each trace step), the oracle inspects
    all captured affordances (`CLICK`, `LONG_CLICK`, `EDIT`, `SCROLL`,
    checkable, and collection items).
2.  **Exercised Affordances**: Each executed trace step's action is mapped onto
    the corresponding affordance and abstract state of the screen before the
    step.
3.  **Coverage Metrics**:

    *   **(state, action) coverage**: Discovered vs exercised pairs of
        (abstract state, action class).
    *   **action-class coverage**: Action classes exercised anywhere across all
        visited states.
    *   **gesture coverage**: Action classes merged across list row groups and
        selection indices.

## Action Classes and Row Grouping

*   **Action Kinds**: `click`, `toggle`, `long_click`, `set_text:empty`,
    `set_text:valid`, `ime` (focused field only), `scroll_up`, `scroll_down`,
    `swipe:START`, `swipe:END`, and `back`. Coverage abstracts edit values to
    empty and non-empty: a set-text step with any non-empty value exercises
    `set_text:valid` of its field. Each list row group with a sibling below
    also offers one drag per candidate anchor of the row (`drag:x<NN>`, the 5%
    cell where it starts, dragged down by 1.25 rows; see
    [Anchors](trace_explorer.md#anchors)): a list that can be reordered but was
    never dragged shows them as gaps; on a list that cannot be reordered they
    are expected gaps (exploration keeps a drag only if the app responds,
    [trace_explorer.md](trace_explorer.md)). A drag step of a hand-written trace
    maps onto the `drag:x<NN>` class of its row and start point.
*   **States**: the abstract state of [abstract_state.md](abstract_state.md),
    without edit tags; fields show only `<filled>` / `<obfuscated>`, digits are
    masked.
*   **Target Independence**: Targets are represented by visible text, content
    description, or hint, with optional `within` scopes for list items. No
    class names or resource IDs are inspected.
*   **List Row Grouping**: List rows sharing the same structural affordances
    are grouped into structural signatures. Gestures merge across row groups to
    identify whether an interaction type (such as right-swipe dismiss) was ever
    exercised on any row of the list.

## Report Sections

The coverage report text contains:

1.  **Coverage percentages**: `(state, action)`, `action-class`, and
    `gesture`.
2.  **Headline gaps**: Gestures never exercised on any row of a list or any
    control. List rows appear first to highlight missing gestures (such as
    right-swipe or row action buttons).
3.  **Never exercised in any visited state**: Controls or affordances offered
    by screens that no trace ever interacted with.
4.  **State-specific gaps**: Affordances exercised in some states but missed
    in others (for example, triggering IME on empty input fields).
5.  **Input cases**: Input cases and commit actions (`case x commit`) declared
    by the seam (`VerifierSeam.inputCases`), when non-empty.
6.  **Never offered**: Affordances of a visited screen that no selector names
    (no text, content description, or hint of their own or of a descendant
    that acts differently), so neither exploration nor coverage can offer them
    (`ScreenAnalysis.unnamedAffordances`), with where they are; one line per
    list row group.
7.  **Unmapped steps**: Trace actions whose targets do not resolve to an
    actionable affordance on the screen.

An `INCOMPLETE:` line comes first when the exploration of the legacy app ran
out of budget ([trace_explorer.md](trace_explorer.md#algorithm), "Budget").

Percentages are rounded to the nearest integer. `coverage.json` holds the
counts, the profile, the headline and state-specific gaps, the classes never
exercised, the unmapped steps, the controls never offered (`not_offered`), the
input cases (`input_cases`), and the notes (`notes`).

### Depth coverage policy (`depth_policy`)

A legacy capture that explored with `SynthesisMode.DEPTH`
([trace_synthesis.md](trace_synthesis.md#depth-coverage-policy)) adds
`depth_policy` to the `coverage.json` of every profile, and its summary at the
top of `coverage.txt`. The other profiles of the capture replay the traces
explored on the first one and are checked against the same plan.

```json
"depth_policy": {
  "d3": {"max_state_depth": 2, "discovered": 12, "exercised": 12, "required_fraction": 1.0,
         "satisfied": true,
         "excluded": [{"pair": "click 'Log in' in state: ... (depth 0)", "state": "<hash>",
                       "cls": "<action class>", "depth": 0, "reason": "terminal: FINISH"}],
         "missing": [{"pair": "...", "state": "<hash>", "cls": "...", "depth": 1}]},
  "d4": {"max_state_depth": 3, "discovered": 30, "exercised": 18, "required_fraction": 0.5, ...},
  "edge_traces_added": 4,
  "traces_total": 37,
  "trace_cap": 80,
  "auto_trace_budget": 70,
  "policy_satisfied": true,
  "notes": [],
  "suggested_traces": {"count": 3, "edge_traces": 1, "file": ".../suggested_traces.kt"}
}
```

*   `discovered` excludes the `excluded` pairs: `reason` is
    `terminal: <effect>` or `not actionable: ...` (the target did not resolve
    during exploration). Nothing else is excluded.
*   `exercised` counts the pairs that a captured auto trace executed on the
    planned state (every earlier step reached the predicted state);
    hand-written traces are not counted.
*   `traces_total` is every trace of the profile (hand-written, input cases,
    auto traces), and `policy_satisfied` is
    `d3.satisfied && d4.satisfied && traces_total <= trace_cap`.
*   `suggested_traces` is present on a coverage exploration
    (`-Dui_verification.coverage_explore=true`) and records how many traces
    were suggested, how many are edge top-up traces, and the file written.
*   `notes` say why the policy is not met (the cap, or planned pairs lost in
    the replay check). On another profile than the explored one, a step that
    does not apply there (a scroll whose content fits) scores what it scored on
    the explored profile and is noted.

### Checking the suggested traces

A coverage exploration of a seam with hand-written traces
(`-Dui_verification.coverage_explore=true`) writes the traces that the depth
policy still needs to `<first profile>/suggested_traces.kt`, for the author to
copy into the seam. Each chains edges of the exploration graph, and a chain can
continue from an edge that was explored on another screen that the abstract
state takes for the same one (several text fields holding different values; a
list after different deletions), or rely on a scroll that a taller profile
overshoots
([limitation](limitation.md#scroll-chains-replayed-on-taller-profiles)). Such
a step does not resolve when the trace runs, and a step frozen into a seam that
does not run grades nothing.

Before the file is written, each suggested trace is therefore replayed once on
every captured profile (`SuggestedTraceCheck`), and its first step that did not
run as planned there is found: the trace threw on open, the step's target did
not resolve to exactly one element (`UNRESOLVED`, `AMBIGUOUS`, or not run), the
step threw an app exception, or the executor could not perform its action (an
unverified reason, such as a text action on a field that takes no text). A
scroll that does not apply on a profile where its content fits
(`NOT_APPLICABLE`: the content that names it is shown and nothing that holds it
scrolls; [diff: Interaction traces](diff.md#interaction-traces)) is not such a
step: the trace goes on, and the diff matches the step only with a step that
does not apply on the other app either.

*   **On the first profile**, where the trace was planned, the trace is cut
    before that step, and a trace left without steps is dropped.
*   **On another profile**, the trace keeps its steps and runs only those
    before that step there: the file writes
    `stepsOn = mapOf("<profile>" to <n>)` in the trace (`UiTrace.stepsOn`; 0
    leaves the trace out of that profile). A chain of scrolls that overshoots
    on a taller profile therefore loses its later steps on that profile only
    ([limitation](limitation.md#scroll-chains-replayed-on-taller-profiles)).

Every profile replays the traces as the first profile kept them, so what one
profile limits changes neither what the first profile runs nor what another
runs. A capture runs a trace's `stepsOn` the same way for the legacy and the
migrated app, which hold the same seam traces: on each profile both run the
same steps, and a trace without `stepsOn` runs whole everywhere. The file's
header summary, per-trace comments, `coverage_exploration.json`, and
`depth_policy` all reflect the kept steps after the check. The header lists
every cut
(`<profile>/<trace> step <i> (<action>): <reason>; kept <n> of <m> steps`, or
`...; runs <n> of <m> steps on <profile>` on another profile), the same lines
are written to `suggested_check.txt` next to it, and they are notes of the
first profile's coverage report. `-Dui_verification.check_suggested=false`
turns the check off. It costs one replay of the suggested traces per profile.

## Usage

### In Diff and Capture Reports

*   `VerifierCapture` writes `coverage.json` and `coverage.txt` into each
    profile directory of the capture. An error of the analysis never fails the
    capture; `coverage.txt` then says why the report is unavailable.
*   `EquivalenceMatcher` computes the report of each legacy profile and appends
    it to the summary text; it writes no file. The report never changes a
    verdict, and an error of the analysis leaves the profile without a report.
*   `EquivalenceMatcherMain --coverage-json <file>` writes the reports as one
    JSON object keyed by profile name.

### Command Line

```shell
gradle :core:equivalenceMatcher \
    --args="--legacy <dir> --migrated <dir> [--coverage-json <out.json>]"
```

With Bazel (in `java/com/google/uiverification/diff`):
`bazel run :equivalence_matcher -- ...`.
