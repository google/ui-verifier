# Automatic Trace Explorer

`TraceExplorer` explores the legacy screen breadth first, up to depth 4, and
records the abstract states it reaches ([abstract_state.md](abstract_state.md))
and the actions between them. `TraceSynthesizer` turns the graph into traces
([trace_synthesis.md](trace_synthesis.md)); the migrated app replays them.

## Turning it on

```kotlin
class MyScreenSeam : VerifierSeam() {
  override val autoTraces = true
  // traces() may also return hand-written traces; the capture runs them
  // first, then the generated ones (named auto_NN, a name that
  // hand-written traces may not use).
}
```

Two system properties select the mode of a capture
(`VerifierCapture.AUTOTRACES_PROPERTY`,
`VerifierCapture.BASELINE_DIRECTORY_PROPERTY`):

| Capture | Properties | What happens |
| :-- | :-- | :-- |
| Legacy, explore | `-Dui_verification.autotraces=explore` | Explores the first profile, synthesizes traces, runs them, writes `<profile>/autotraces.json`, `autotraces_tree.json`, `exploration.json`; every other profile replays those traces (twice, for its baseline and nondeterminism) and writes its own `autotraces.json`. With `-Dui_verification.explore_every_profile=true` every profile is explored. Fails if a baseline directory is also given. |
| Legacy, rerun | none | Replays `<output dir>/<profile>/autotraces.json`; fails if the screen's root state hash changed since exploration (stale traces). |
| Migrated | `-Dui_verification.baseline_dir=<legacy capture dir>` | Replays `<baseline>/<profile>/autotraces.json` without exploring. No root-hash check: the migrated toolkit gives another hash. |

**Sharding** (`-Dui_verification.shard=i/n`, or Bazel test sharding) applies to
the replay only. An explore capture explores once, in shard 0, over the whole
suite, and writes the unsharded `traces.json`; the other shards skip the
profile. A replay capture (legacy rerun or migrated) shards the combined list of
hand-written and auto traces, and every shard file names that whole list
(`suite_trace_names`), so that merging the shards (`CaptureFiles.mergeShards` /
`merge`) keeps every auto trace in suite order (a trace the list does not name
is appended, never dropped). A shard writes no coverage report; the diff of the
merged captures has it.

Nothing tells a migrated app from a legacy one; the properties decide.
Exploration costs minutes (one fresh launch per probe), so by default it runs
once, on the first profile: a trace names its targets by identity (text, content
description, hint, role), not by position, and replays under any profile. On
another profile of an explore capture, an auto trace whose step does not
resolve on that profile's legacy screen tests nothing there and is dropped from
that profile's `autotraces.json` and baseline (and listed in its
`coverage.txt`); a scroll whose content fits on another profile does not apply
there (`NOT_APPLICABLE`, [diff: Interaction
traces](diff.md#interaction-traces)): nothing is sent, the trace goes on, and
the step matches only a step that does not apply on the other app either. A
chain of scrolls moves the content further on a taller profile and can leave a
later target off the screen there
([limitation](limitation.md#scroll-chains-replayed-on-taller-profiles)): an auto
trace that fails to resolve there is dropped for that profile, and a suggested
trace of a coverage exploration runs only its steps before that step there, and
all of them on the first profile ([trace
coverage](trace_coverage.md#checking-the-suggested-traces)). That profile's
coverage report, computed from its own screens, lists what it shows that no
trace exercises, and notes where its traces were explored.

## Algorithm

1.  **Opened screen.** The capture of the screen as it opens is the root state.
2.  **Levels 1 to 4.** For each state of the frontier, every action that
    `ScreenAnalysis.actions` offers becomes a probe: a fresh launch, the state's
    recorded path, and the action. One trace suite runs all probes of a level. A
    probe that the suite prunes as the prefix or duplicate of another is read
    from the longer capture.
3.  **Replay check.** Each probe checks that its path reached the state it was
    planned from (the settled screen before its last step). If not, the probe is
    a `ReplayMismatch` and its edge is not recorded.
4.  **Novelty.** A new state is expanded only if it offers a new action class or
    a new state of an offered control (enabled, checked, focused, field empty /
    filled / obfuscated), or a field shows new associated text (an error or
    helper text in its labelled container). Other new states are leaves.
5.  **Scope.** By default (`VerifierSeam.explorationScope = MIGRATION_TARGETS`)
    actions are offered only on nodes whose center lies inside one of the seam's
    migration targets (as the capture records them), and on every node of a
    window above the main one (a dialog, menu, or popup), so dialogs, menus, and
    bottom sheets opened from inside the targets are explored; back is always
    offered. Toolbar actions and navigation outside the migrated region are out
    of scope on purpose: they are not what the migration changes, and following
    them leaves the screen under test (a screen with bottom navigation tabs). A
    snackbar drawn in the main window is in scope where it lies over a migration
    target. A seam that wants the toolbar and navigation around the migrated
    part explored sets `ExplorationScope.SCREEN`. A migration target that the
    seam cannot find (`findViewById` gives null) is simply not on the screen.
6.  **Terminal actions.** An action that starts an intent, finishes the
    activity, or leaves the seam's migration targets (they are on the opened
    screen and gone after the action: another tab or fragment replaced them) is
    a terminal edge; exploration does not follow it.
7.  **Edit values.** See [edit_values.md](edit_values.md): each value is kept
    only if the app responds to it differently, immediately or after a commit
    action, except concise `InputType`-derived constraint probes on
    character-restricted legacy fields (`AffordanceAspect.inputConstraint`),
    which are kept once as end-of-trace leaf edges without expanding the
    frontier.
8.  **Budget.** `ExplorationBudget` bounds one exploration: at most 1500 probes
    (checked before each batch of 16, so the result stays deterministic) and at
    most 20 minutes of wall time (checked between batches; a safety net whose
    result depends on the machine). System properties
    `ui_verification.explore_max_probes` and
    `ui_verification.explore_max_seconds` override them. When a budget runs out,
    exploration stops, keeps what it found, and the traces are synthesized from
    that: `exploration.json` has `budgetExhausted`, and the coverage report of
    the capture and of the diff starts with an `INCOMPLETE:` line. A large
    screen gives a partial result, never none.

## Action model

| Action | Offered |
| :-- | :-- |
| click / toggle | every clickable (checkable: toggle) in the top window, outside occluded areas; a disabled control gets one click (it must stay inert) |
| long click | every long-clickable that is not a field |
| set text | see [edit_values.md](edit_values.md) |
| IME action | only on the focused field (a user cannot press the IME key of an unfocused field) |
| scroll up / down | every scrollable that is not a field |
| swipe start / end | one representative row per row signature, main window only |
| back | once per state |
| drag | a probe, not an affordance: no accessibility action tells a reorder handle apart, and the oracle never guesses from class names. A list row with a sibling of its group below it is dragged down by 1.25 rows (past the next row's far edge, where `ItemTouchHelper` swaps, and short of 1.5 rows, where a list that snaps to the nearest slot would move it twice) from each **candidate anchor** of the row (see "Anchors"); a probe is kept only if the app reorders (the same texts in another order; a scroll shows other texts) or has a side effect, and every probe's decision is in `exploration.json` (`dragDecisions`). A press-and-move gesture: a list reordered only after a long press is not reached. Coverage offers the same drags per row group, so a seam that never drags a reorderable list shows drag gaps. |

## Anchors

A gesture on a list row has an **identity**, the row, named by a text in it as
any target, and an **anchor**, where in the row the finger goes. The candidate
anchors of a row are the center of each distinct leaf region of the row in the
capture (a text, an image, a handle, a check box; at most 6, 5% of the row's
width apart), in reading order (`ScreenAnalysis.dragAnchors`). A region that a
selector names alone becomes the drag's own target (a semantic sub-target); any
other is a position in the row,
`DragSpec(origin = CONTAINER, fx = <fraction of the row's width>)`. No offset is
assumed and no class name is read: the handle is whichever region the app
responds to. The drag class is the row group and the 5% cell where the drag
starts (`drag:x95`).

**Replay fallback.** A capture's trace runner (`RowGestureFallback`) checks
every drag of a list row: when the app did not respond (no side effect, the rows
in the same order), it tries the same drag from each other candidate anchor of
that row on the screen it is replaying, at most 4, each on a fresh launch with
the earlier steps replayed. The first anchor the app responds to replaces the
step (`StepCapture.anchorFallback`); the diff compares what the gesture did as
for any step and reports the change of anchor as a report-only `gesture anchor`
check naming both anchors. When no anchor gets a response, the step stays as it
ran, so an inert handle differs from a legacy reorder. A hand-written trace may
name only the row (a drag from its center): the same fallback finds the anchor.

**Swipes.** A row swipe (`swipe:START` / `swipe:END`) has the row as both
identity and anchor: `UiAction.Swipe(origin = CONTAINER)` sweeps the whole row
from its far side, instead of starting inside the text that names it. Swipes get
no fallback: the swipe idioms (`ItemTouchHelper`, `SwipeToDismissBox`) answer
anywhere in the row.

## Gesture probes

A trace step compares how both apps respond to the gesture it sends. A target
may respond to other gestures as well, on one app only: for example, in a list
whose legacy reorder handle takes every touch, a tap on it does nothing, while
the migrated handle detects drags inside the row's click area, so a tap on it
opens the row. A View with a tooltip (`setTooltipText`) shows it on a long
press and does not click; a migrated button without one clicks when the finger
lifts (the touches are finger touches, so a Material 3 `TooltipBox` answers a
long press as the View does; [Touch
dispatch](touch_dispatch.md#finger-touches)). No trace taps the handle or
long-presses the button, and the explorer offers actions only where a node
declares them, at its center; it offers no long press on tooltips, which
androidx `Toolbar` buttons have on many screens.

With `-Dui_verification.gesture_probes=true`
(`VerifierCapture.GESTURE_PROBES_PROPERTY`; off by default) the capture adds
**probe traces** (`GestureProbes`). Which handler took a touch cannot be
observed across toolkits, so a probe compares what the input did, including that
nothing happened, like any trace step:

*   **Derivation.** For each step of a legacy trace (hand-written, suggested, or
    auto) whose earlier steps ran as written and whose own target resolved, a
    probe trace is the steps before it and one gesture of the fixed set {tap,
    long press} that the step does not send, at the point where the step's
    gesture touches: the target's center, or for a row drag from a point in the
    row (`DragOrigin.CONTAINER`, see "Anchors") that point (`UiAction.Click.fx`,
    `UiAction.LongClick.fx`; [Touch dispatch](touch_dispatch.md)). Where the
    replay fell back to another anchor of the row, the anchor it used is probed.
    A click gets a long press, a long click a tap, a toggle a long press, and a
    row swipe or a drag both. A probe derived from an `auto_case_<name>_*` trace
    keeps that input case and runs after its `seed` on both apps.
*   **Not probed.** Swipes and drags are never probe gestures: they move
    content, and what they do depends on how far they go. Fields (set text, IME
    action, a target named by a hint or as editable, or one that is a field on
    the legacy screen before its step) are not probed: a long press on a field
    opens the toolkit's own text toolbar. Scrolls are not probed: the center of
    a scrolling container is not an element of its own. A click at an edge
    anchor and a drag from an edge of its target are not probed, and neither are
    traces that failed on open or steps at or after a step that threw an app
    exception or could not be verified on the legacy app.
*   **Once.** Each (target, point, gesture) is probed once, at its first step in
    suite order, and not at all when a trace already sends that gesture to that
    target at that point.
*   **Kept when nothing happens.** A probe trace is kept whatever the legacy app
    does, also nothing: that the migrated app does nothing too is what it
    checks. It is dropped only when it tests nothing on the legacy app: a step
    before the probe did not run as written, the probe's target did not resolve,
    or a step could not be verified.
*   **Files.** The legacy capture (no baseline directory) derives and runs the
    probes after the profile's other traces, writes them to
    `<profile>/probes.json` (the format of `autotraces.json`), and adds their
    captures, named `probe_NN`, to the profile's traces. An explore capture
    replays them a second time with its other traces, for `nondeterminism.json`
    (see "Baseline"). The migrated capture, given
    `-Dui_verification.baseline_dir`, replays `<baseline>/<profile>/probes.json`
    after its own traces; this holds for seams with hand-written traces only
    too, which otherwise do not need the baseline directory. A migrated capture
    whose baseline has no `probes.json` replays none and says so in its output
    and in `coverage.txt`; a legacy capture with probes against a migrated
    capture without them gives an unpaired trace (`UNVERIFIED`) for each probe.
*   **Verdict.** The trace diff compares a probe trace as any trace: a probe
    step whose results differ is `UNMATCHED`. It decides because it compares the
    effects of real input, not declared flags or touch regions, which stay
    report-only ([Affordances do not decide the
    verdict](limitation.md#affordances-do-not-decide-the-verdict)).
*   **Cost.** The capture prints the number of probe traces and steps and their
    wall time per profile, and writes it to `<profile>/probes.txt`. Each probe
    is a fresh launch with its prefix replayed, so the extra steps grow with the
    length of the traces. A hand-written trace may not be named `probe_*` while
    the property is on, and the capture must not be sharded: the probes are
    derived from every legacy trace of a profile.

Capture both apps with the same setting. Without the property, the captures,
`autotraces.json`, `exploration.json`, and the reports are those without it
([limitation](limitation.md#gestures-that-a-trace-does-not-send)).

## Determinism

The same deterministic legacy app gives the same `autotraces.json` and
`exploration.json` byte for byte: probes run in a fixed order, every collection
keeps insertion order, ties break on order, digits in hashed texts are masked
(counters, dates, and times do not split states), and the reports hold no
timings. The replay check catches paths that do not reproduce. After exploration
the capture runs the synthesized traces once more on the legacy app
(`AutoTraceValidation`): a trace with a step that does not resolve is dropped
from `autotraces.json` and from the capture; a trace whose steps reach other
states than predicted is kept and listed in `exploration.json`
(`traceValidation`).

## Baseline

The legacy baseline (`traces.json` of the explore capture) is that replay of the
synthesized traces, never the exploration's probes. The capture then replays the
kept traces a second time and compares the two replays (`LegacyReplays`): a fact
(side effect or state probe) whose value differs is legacy nondeterminism, such
as a database id that depends on how many scenarios ran before in the JVM, or a
random token. It is written to `<profile>/nondeterminism.json`
(`LegacyNondeterminism`) and the trace diff applies it: the fact is compared on
the tokens that agreed between the replays (`FactTemplate`; the varying tokens
show as `<varies>`), next to an `UNOBSERVABLE` check with both values; a fact
that only one replay had is `UNOBSERVABLE` as a whole. A fact that both replays
had, with values of other token structures, is `UNOBSERVABLE` when the migrated
app emits it too and `UNMATCHED` when it does not (`VaryingFact.bothPresent`): a
value that varies does not let a migration drop the `Intent` or the state that
carries it. A legacy app should do the same thing twice when its fixtures,
clock, and random sources are fixed, so the capture prints a `WARNING:` line
for each fact that varied, side effects first, to the standard error and at the
top of `<profile>/coverage.txt`, for the developer to fix the source instead of
relying on the mask. A settled screen that
differs between the two replays decides nothing extra: the trace report carries
a warning that differences at that step may be legacy nondeterminism. A replay
of the legacy app into the same directory keeps the file.

The cost of the second replay is capture time (the oracle runs no model, so
there are no tokens to pay): the legacy capture replays every kept trace once
more, which it does once per legacy baseline, never per diff. `timings.json`
next to the captures has the wall time of exploration and of each replay. A
harness that wants the two replays in parallel captures them as two processes
(two legacy reruns into two directories) and runs `LegacyReplays`
(`gradle :core:legacyReplays --args="<replay 1> <replay 2> <baseline>"`, or
`bazel run :legacy_replays -- <replay 1> <replay 2> <baseline>` in
`java/com/google/uiverification/diff`), which writes the same
`nondeterminism.json` and prints the same warnings. It fails when the replays
hold different profiles, when the baseline has no capture of a profile, or when
the two replays and the baseline do not hold the same traces with the same
actions. The replays must be taken the same way as the baseline: two fresh
processes start per-process counters (autoincrement ids, launch counts) from the
same value, so a value that only advances within one process does not differ
between them, while the in-process second replay of an explore capture sees it.

## Outputs

*   `autotraces.json`: the kept chained traces and the root state hash.
*   `autotraces_tree.json`: one trace per required edge, for comparison.
*   `nondeterminism.json`: what differed between the two legacy replays (see
    "Baseline").
*   `probes.json`, `probes.txt`: the gesture probes of the profile and their
    number and wall time, with `-Dui_verification.gesture_probes=true` only (see
    "Gesture probes").
*   `exploration.json`: budgets, states (description, depth, expanded, novelty
    keys), edges, edit value decisions, replay mismatches, the replay check of
    each trace, and the gestures that are not generated.
