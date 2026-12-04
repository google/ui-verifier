# Trace Synthesis and Replay

`TraceSynthesizer` turns the graph that `TraceExplorer` found into a small set
of traces that cover its required edges. The legacy capture writes them to
`autotraces.json`; the migrated capture replays exactly those traces.

## Required edges

Exploration records a graph: each node is an abstract screen state, and each
edge is one action (a click, a swipe, a typed value) from one state to the
state it led to. The *depth* of a state is the number of actions from the opened
screen; the *shallowest source* of a set of edges is the edge whose source state
has the smallest depth. A state is *expanded* when exploration probed the
actions it offers, which it does only when the state shows something that no
state before it showed ([trace_explorer.md](trace_explorer.md), "Novelty"):
each such new thing is a *novelty key*, for example a new action class (a button
that was not there before), a control in a new state (a button that became
enabled), or a new error text next to a field. Other states are *leaves*. The
required edges are:

*   Every edge from the opened screen.
*   Into expanded states (states reached by a kept edit value and its response
    are expanded too, [edit_values.md](edit_values.md)): for each novelty key,
    the edge from the shallowest source into a state that has it; then, for each
    gesture that no required edge has yet, its edge from the shallowest source
    into an expanded state. So each new thing is reached by one trace, not by
    every way of reaching it: a form whose fields can be filled in any order
    would otherwise get a trace per order.
*   Into leaf states: one edge per gesture (the action class without row icon
    variant, target index, or edit value), from the shallowest source.
*   Terminal edges: one per (action class, terminal effect), from the shallowest
    source.

## Greedy chaining

The cover is greedy, not minimal. Each trace starts at the opened screen and
repeats:

1.  Find the nearest state with an uncovered required edge by breadth-first
    search over non-terminal edges (uncovered edges are tried first on the way).
2.  Walk there and take one uncovered edge of that state: a self-loop first,
    then an edge into an expanded state, then into a leaf, then a terminal edge
    (so that retry flows such as edit, submit, edit again stay in one trace).
    Ties break on edge order.

A trace ends at a terminal edge, at a dead end, or at
`TraceSynthesizer.DEFAULT_MAX_LEN` (10) steps. The loop ends when every required
edge is covered (or unreachable within the budget). For each trace, the
synthesizer also records the state each step reached during exploration
(`SynthesizedTraceResult.expected`), which the replay check compares with the
legacy capture.

A tree variant (one trace per required edge: the source's path plus the edge,
prefixes dropped) is written to `autotraces_tree.json` for comparison.

## Storage format

```json
{
 "version": 1,
 "rootHash": "4066b4629f7d",
 "traces": [
  {"name": "auto_00", "actions": [{"kind": "click", "target": {"hint": "Username"}}]}
 ]
}
```

`version` must be 1. The legacy rerun refuses traces whose `rootHash` differs
from the opened screen's hash (the screen changed since exploration); an empty
`rootHash` turns the check off.

## Replay

The migrated capture reads `<baseline dir>/<profile>/autotraces.json`
(`-Dui_verification.baseline_dir`) and runs the traces after the seam's
hand-written traces, with no exploration. Both apps therefore run the same
action sequences, so the diff compares like with like.

## Coverage modes

`SynthesisMode.DEPTH` (the default) implements the depth coverage policy
(`DepthCoverage`); the edge cover and `SynthesisMode.PATHS` below remain
selectable.

### Depth coverage policy

*   The **depth** of an abstract state is the fewest actions from the opened
    screen (depth 0) in the exploration graph (a breadth-first search over the
    edges between states, not the level at which exploration first met the
    state).
*   A **pair** is (abstract state, action offered there): every probed edge, and
    every action of a state that exploration did not probe (`unprobed`), one per
    (state, action class).
*   **depth<=3**: every pair at a state of depth 0..2 (every action prefix of at
    most 3 steps) must be exercised.
*   **depth<=4**: at least half of the pairs at states of depth 0..3 must be
    exercised.
*   Only when both hold, and only while the cap leaves room, up to 20 more
    traces (the edge top-up) take state transitions (`src -> dst`, two different
    states) that no trace takes yet.
*   **Cap**: a profile runs at most 80 traces in all. The seam's hand-written
    traces and the input case traces (`auto_case_*`) count, so the auto traces
    get `cap - hand - cases`.
*   Both numbers are defaults: `VerifierSeam.maxAutoTraces` /
    `-Dui_verification.max_traces` / `UI_VERIFICATION_MAX_TRACES` set the cap
    (any positive number) and `VerifierSeam.edgeTopUpTraces` /
    `-Dui_verification.edge_top_up` / `UI_VERIFICATION_EDGE_TOP_UP` the edge
    top-up (0 or more). `coverage.json` reports the cap in effect (`trace_cap`).
*   **Excluded** from the denominators, and listed with the reason: a pair whose
    action cannot be executed (its target did not resolve during exploration:
    `UNRESOLVED:*`) and a terminal action (it leaves the app or the migrated
    part: `TERMINAL`). Nothing else is excluded. A trace that ends in a state
    that offers an untaken terminal edge takes it as its last step, at no trace
    cost, so that the effects of leaving the screen are still compared.

Traces are chained greedily and deterministically: each starts at the opened
screen, walks by the fewest steps (through untaken targets first) to the nearest
state with a target not yet exercised, takes it, and chains on until no target
is reachable within 10 steps. In a state a self-loop goes first; an action whose
result exploration did not record (unprobed, not settled) and a scroll that
loops back end the trace. When depth<=3 or depth<=4 cannot be met within the
cap, the capture still emits the traces it planned, in the same order, and
reports the policy as not satisfied.

`coverage.json` (`depth_policy`) reports what the captured auto traces
exercised: step `i` of an auto trace counts for its planned pair only if it
resolved and every earlier step reached the state exploration predicted, so it
acted on the planned state. Hand-written traces are not counted (their states
are not tied to the exploration graph). See
[trace_coverage.md](trace_coverage.md) for the schema. `exploration.json`
(`depthPlan`) has what was planned before the replay check.

### Coverage exploration of hand-written traces

A seam whose traces are all hand-written (for example one that must keep a fixed
trace list) can still be held to the policy:
`-Dui_verification.coverage_explore=true` makes its capture explore the screen
once, after every profile is captured (under the first profile, so that the
captures themselves are those of a plain capture), without adding any trace to
the capture, and

*   scores the seam's traces on every profile: a step counts for the pair (state
    it acts on, as observed with the exploration's edit tags; the edge of that
    state with the same action, or else the same action class). A step on a
    state that exploration did not find (an abstraction that differs, or a path
    beyond the explored depth), or with an action the state does not offer in
    the graph, counts for nothing and is listed in `depth_policy.notes`; the
    next steps are scored by their own states. Hand-edited traces are therefore
    scored like any other: what matters is the state each step acts on and its
    action class, not the trace's name or origin;
*   plans the traces the policy still needs, skipping what the seam's traces
    already exercise, within `cap - hand traces`, and writes them to
    `<first profile>/suggested_traces.kt` as seam Kotlin (`cov_NN` for the depth
    targets, `cov_edge_NN` for the edge top-up, numbered after the names the
    seam already has; the seam's `cov_edge_*` traces count toward the edge
    top-up), with `coverage_exploration.json` (the graph);
*   reports `depth_policy` (with `suggested_traces`) in every profile's
    `coverage.json`.

Pasting the suggested traces unchanged and capturing again satisfies the policy
when it fits within the cap: the suggestions are the exploration's own actions
from the opened screen, so they act on the states they were planned for. A
suggestion whose later steps do not run on another profile carries `stepsOn` and
runs only its earlier steps there ([trace
coverage](trace_coverage.md#checking-the-suggested-traces)). The other profiles
are scored by correspondence with the first: step `i` of a trace scores there
what it scored on the first profile when steps `0..i` resolved under that
profile too. Their abstract states are not compared with the first profile's
graph, because another layout changes them (for example, a tablet profile may
show other rows, and no state of its traces is a state of the phone's graph);
what each profile must show is that the same interactions run on it.

### Edge cover and path coverage

The edge cover above takes each novelty key, gesture, and terminal effect once.
Two gestures that reach the same abstract state (a row closed by its button, the
same row swiped away) are one state to it, so an edge out of that state (Undo)
is taken after one of them only; an edge that exploration probed but no required
edge needs, and an action of a state that exploration did not expand, are never
run. A migrated screen that keeps per-gesture state (a dismissed swipe state
restored by Undo) differs only on those paths.

`SynthesisMode.PATHS` adds, after the edge cover and in this order, until a
trace budget is used:

1.  every edge of the graph (every probed (state, action));
2.  round trips: each edge back to a shallower state (undo, cancel, back) right
    after each gesture that leads into its state;
3.  unprobed actions: each action that a state offers but exploration did not
    probe (a leaf of the novelty rule, the depth limit, or a budget), as the
    last step of a trace that walks there by the shortest path; its replay check
    has no prediction for that step;
4.  gesture pairs: each other (gesture into a state, edge out of it).

| Setting | Values | Default |
| :-- | :-- | :-- |
| `VerifierSeam.traceSynthesis`, `-Dui_verification.synthesis`, `UI_VERIFICATION_SYNTHESIS` | `depth`, `edges`, `paths` | `depth` |
| `VerifierSeam.maxAutoTraces`, `-Dui_verification.max_traces`, `UI_VERIFICATION_MAX_TRACES` | positive number of auto traces (paths mode); cap on all traces of a profile (depth mode, coverage exploration) | 80 |
| `VerifierSeam.edgeTopUpTraces`, `-Dui_verification.edge_top_up`, `UI_VERIFICATION_EDGE_TOP_UP` | traces for untaken state transitions after the depth targets (depth mode, coverage exploration); 0 or more | 20 |

The system property wins over the environment variable, which wins over the
seam. The edge cover is always kept whole, even when it alone is larger than the
budget. The legacy capture's `coverage.txt` (and `exploration.json`,
`pathCoverage`) states, for the paths mode, the covered and total edges, round
trips, unprobed actions, and gesture pairs, lists what is uncovered, and says
when the budget ran out, so that a developer who sees low coverage can raise the
budget. The numbers count synthesized traces before the legacy replay check
(which drops a trace whose step does not resolve).
