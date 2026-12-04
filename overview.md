# UI Migration and UI Verification

*Author: Jaebaek Seo*

Recently, with the widespread adoption of the **declarative UI** paradigm—which
replaces static markup files with modern programming languages like Kotlin and
Swift—modern mobile UI platforms such as Jetpack Compose and SwiftUI are
receiving strong industry support. Consequently, verifying UI parity and
migrating legacy UIs to these modern frameworks (UI migration and verification)
has become an important programming task for app developers modernizing their
codebases.

However, as seen in large open-source projects like Wikipedia and Thunderbird
that are still in the process of migrating their legacy XML layouts to Jetpack
Compose, UI migration and verification is an exceptionally demanding task that
even highly skilled developers cannot finish in a short time. Furthermore, as
reported in recent software engineering benchmarks (e.g.,
[*ScarfBench: A Benchmark for Cross-Framework Application Migration in
Enterprise Java*](https://arxiv.org/abs/2605.06754)), state-of-the-art coding
agents struggle significantly with migration tasks. In ScarfBench, the strongest
of five coding agents passed only 12.2% of the behavioral tests, in aggregate,
on whole-application migrations, and only 1 of the 204 migration tasks passed
its full test suite.

This difficulty arises because migration is not a simple syntax translation of
the same logic into another language. Instead, it requires advanced software
design—restructuring the code around entirely new APIs, reactive lifecycles, and
modern language features (e.g., state hoisting and coroutines in Compose).
Current LLMs often generate locally correct code, but struggle with this level
of holistic architectural refactoring.

## Limitations of Existing Verification and Migration Benchmarks

The core bottleneck preventing both automated tools and AI models from mastering
UI verification and migration is the absence of an automated, reliable
verification oracle.

Currently, the industry and research community rely almost exclusively on crude
screenshot comparisons (e.g., pixel diffing, SSIM) or multi-modal LLM-as-a-judge
approaches to evaluate UI equivalence. These approaches suffer from fundamental
shortcomings:

1.  **Lack of Fine-Grained, Diagnosable Equivalence Reporting:** Existing visual
    comparison methods (SSIM, pixel diffing, or vision LLM evaluation) treat the
    UI as an opaque pixel block. When a divergence occurs, they produce only a
    coarse similarity score or high-level natural language critique. There is
    currently NO automated oracle capable of rigorously isolating, identifying,
    and reporting EXACTLY what went wrong and how:

    *   **Component Match:** Whether all UI elements visible to the user are
        present without extraneous or missing nodes.
    *   **Style Match:** Whether individual elements precisely preserve
        typography, text colors, font metrics, image content, and geometry.
    *   **Affordance Match:** Whether interactive affordances (clickable,
        scrollable, toggleable, editable) are strictly preserved across platform
        representations.
    *   **Precise Root-Cause Attribution:** Without structured, aspect-by-aspect
        discrepancy reports, neither human developers nor iterative agentic
        training loops (e.g., RLVR) can pinpoint what code modification is
        required to achieve parity.

2.  **Complete Inability to Rigorously Verify Interactive Behavior and
    Downstream Side Effects:** A UI implementation cannot be declared equivalent
    based on static visual snapshots alone; it must respond identically to user
    interactions and trigger identical business logic and dataflow transitions
    (e.g., updating UI state and mutating persistent SQLite/Room databases).
    Today, testing interaction equivalence is fundamentally broken:

    *   **Lack of a Cross-Paradigm Interaction Harness:** Manually writing
        separate instrumentation tests for both legacy View and modern Compose
        to simulate the exact same user journey is prohibitively expensive and
        unscalable across hundreds of screens.
    *   **Unreliability of LLM-Driven Autonomous Testing (e.g., Android
        Journeys):** Relying on autonomous vision LLM agents to explore and
        control UIs is an unsolved, open research challenge. State-of-the-art
        vision LLMs frequently misidentify coordinates, hallucinate tap targets,
        and exhibit high flakiness. They cannot be trusted to execute strict,
        deterministic, and identical sequences of UI actions across both legacy
        and migrated screens to reliably verify and report side-effect
        divergences.

3.  **Inherent Technical Obstacles of Naive Inspection Tools:** Attempting to
    build a cross-paradigm oracle by directly comparing the output of standard
    OS inspection APIs (such as UI Automator or `AccessibilityNodeInfo`)
    does not work, because the two toolkits are structured differently. (UVO
    still reads the few values these APIs *guarantee*, such as checked/enabled
    state and action bounds; see P2 below.)

    *   **Conflation of Layout Envelopes with Content:** Comparing raw outer
        bounding boxes (`View.getWidth()`) conflates intrinsic text/vector
        glyphs with padding modifier chains and 48dp minimum touch targets.
    *   **The Flattening vs. Scoping Dilemma:** Declarative Compose nodes lack
        compiled Android View resource IDs (`R.id.*`). Flattening the whole tree
        mixes up elements that belong to different parents (e.g., pairing the
        action button of one list item with that of another), while strict tree
        diffing fails when containers are restructured.
    *   **Graphics Pipeline Anti-Aliasing Noise:** Skia C++ and Compose Canvas
        apply differing sub-pixel anti-aliasing curves along curved vector
        graphics, causing brittle pixel diffing to report differences on
        identical assets.
    *   **Type Mismatch Between Paradigms:** One Material View (e.g., `Chip`,
        `MaterialButton`) is often expressed by several composables, and custom
        Views/composables can have arbitrary class names. Deciding what a node
        *is* from its class name, `Role`, or `testTag` produces false reports
        and is trivially exploitable (reward hacking).
    *   **The "No-Op" Risk:** Without explicit migration gate checks,
        candidate patches that leave legacy XML layouts untouched falsely score
        100% equivalence.

--------------------------------------------------------------------------------

# Design Rules

UVO is only useful as a reward signal and as a diagnostic tool if its verdicts
can be trusted. The following rules take precedence over every other design
choice. A change that breaks one of them is rejected.

### R1. Verify Every Hypothesis With a Test, Not With Knowledge

Do not rely on prior knowledge, documentation, or an AI assistant's explanation
of how a toolkit behaves. Every case the oracle handles must be backed by a
**verification test** that checks the hypothesis on real rendering, with both an
equivalent View/Compose pair (must be reported as matched) and mutants (must be
reported as unmatched).

A hypothesis is any assumption the oracle relies on about how a toolkit draws or
reports something. For example: "a `TextView` and a Compose `Text` with the same
font size draw their first baseline at the same height". A verification test
renders both and compares where the text is drawn. With default settings this
hypothesis is false: Compose text is drawn about 2 dp higher, because a
`TextView` adds font padding above the text. The oracle must therefore not
assume it, and has to report the difference as real.

### R2. Give Up Any Dimension That Cannot Reach 99.5% Diff Accuracy

A dimension (an aspect or an attribute) is compared only if its diff accuracy is
**at least 99.5%**. If it cannot get there, drop it from the comparison entirely
instead of comparing it approximately. For every dimension the oracle does
compare, accuracy must be as close to 100% as possible: a false report on a
verified dimension is an oracle bug, not an acceptable cost.

### R3. When in Doubt, Optimize for the Evaluation Tasks

No oracle can handle every possible app. When a decision is hard, accept that,
and choose the option that keeps diff accuracy at 99.5% or higher **on the cases
that are turned into evaluation tasks**. What falls outside is documented as a
limitation rather than handled by a guess.

### R4. No Reflection; Avoid Case-by-Case Hacks

*   Do not use reflection to read framework or library internals.
*   Avoid solutions that fix one case at a time. The typical example is deciding
    what a node is by matching its class name as a string (`"Button"`,
    `endsWith("ImageView")`). As soon as a custom View or custom composable
    appears, this breaks, and it opens a direct path to **reward hacking**: a
    candidate can be judged matched or unmatched just by how its classes are
    named.
*   A case that seems to need such a check is a sign that the abstraction is
    wrong. Keep looking for the root-cause solution.
*   **Exception: library adapters.** Some widely used libraries, such as
    Material Components, draw part of what users see directly on the canvas,
    where no general contract exposes it (see
    [Limitations](docs/limitation.md#canvas-drawn-content)). These libraries
    are supported by adapters, much as each compiler pass handles only the
    constructs it matches. An adapter is allowed only if it follows R6.
    Canvas drawing in arbitrary custom Views stays a limitation.
*   **Exception: declared exclusions.** A project may list View classes that
    it does not want verified, such as `WebView` and `MapView`
    ([diff: Declared exclusions](docs/diff.md#declared-exclusions)). The
    oracle only checks whether a node's class, or one of its superclasses, has
    exactly a listed name (`Class.getName`); it never decides from a name what
    a node is. Entries are exact names chosen by the project (the harness in
    an evaluation), never inferred, applied to both screens, honored only
    where both screens declare overlapping regions with shared categories (an
    unpaired or disjoint declaration is `UNMATCHED`), and always listed in the
    report. In strict mode, for automated grading where markers must not count,
    every declaration is ignored and listed as a violation.
*   **Exception: the test environment on API 34.** Neither `aspect`, `capture`,
    nor `diff` uses `java.lang.reflect`. In the test kit only, on API 34 only,
    `TouchModeWindowManager` wraps Robolectric's null-proxy
    `WindowManagerGlobal.sWindowManagerService` in a dynamic proxy so that
    windows open in touch mode as on API 33 and 35+
    ([Test kit: Touch mode](docs/test_kit.md#touch-mode);
    [Maintenance guide](docs/maintenance.md)). It patches the Robolectric host
    environment, reads nothing that a verdict depends on, and is no precedent
    for capture code.

### R5. The Compose Side Is the Performance Budget

In practice the legacy View screen is captured **once**, while every Compose
candidate has to be captured and diffed **again**. The legacy screen does not
change, so its capture is reused. Every candidate migration (each attempt by a
developer or a model, each iteration of an agent or RL loop) is a new Compose
screen, so it is captured and diffed every time. Compose-side cost therefore
dominates and every mechanism is judged by it.

*   Images are compared through an extremely low-resolution **fingerprint** for
    this reason.
*   Background and border are not compared: re-rendering each node's own drawing
    to verify them is too expensive (and their parameters cannot be extracted
    reliably, see R2).
*   More expensive observation is acceptable on the legacy View side, because it
    runs only once.

### R6. Support a Library by Measured Formulas, Not by Redrawing

This rule applies to every aspect (text, image, hint, glyph) that a library
draws outside a general contract.

1.  **Inventory the library.** Find every path by which the library draws the
    aspect on the canvas, and group the paths by the mechanism they share (for
    example one internal helper used by several widgets), so that a few
    adapters cover the whole library. Confirm the inventory with an experiment
    (R1), not only by reading the source.
2.  **Typed and public only.** An adapter checks a widget's type at compile
    time (`is TextInputLayout`) and reads only the widget's public API. No
    reflection, no class names as strings, no internal or `@RestrictTo` API.
3.  **List hypotheses.** Write down candidate formulas that compute, from
    public values, whether the aspect is drawn and where. For a
    `TextInputLayout` label: whether a hint is set, whether the label is
    expanded or collapsed, the box mode, the position of the `EditText`, the
    hint text appearance.
4.  **List cases.** Cover common cases first and then corner cases. For the same
    label: empty, focused, with input; then helper text, prefix, disabled,
    right-to-left, large font scale, scrolled.
5.  **Measure.** In a scene with no other Views or backgrounds that could
    overlap, compare each formula with the drawn ink under hardware rendering,
    and keep a formula that matches in every case.
6.  **Apply the formula only.** The capture uses the formula and does not
    redraw the widget or change its rendering in the app under test. Redrawing
    a real screen with something changed risks false reports from siblings,
    backgrounds, and animations. Text positions are already captured this way:
    from the text layout, with formulas checked against the drawn ink.
7.  **Fall back by dropping.** If no formula matches in every case, the
    dimension it was meant to give (for example the position) is not compared
    for that widget (R2); what can still be read exactly, such as the text, is.
8.  **Compose too.** Apply the same steps to Compose libraries. When a Compose
    library draws the aspect as nodes that the general capture already sees
    (for example Material 3 drawing labels and badges as `Text`), confirm this
    with an experiment; no adapter is needed then.
9.  **Keep adapters apart.** Adapters live in one package per library (for
    example `capture/view/material`), each with the experiments that back it.

## Other Rules

Detailed rules, smaller than R1-R6, that every change must keep. Each has its
reason here and its details where it is applied.

### Compare each content itself, not the composited screen

A capture describes the content of each window: text values come from the
toolkit's values, not from composited pixels, and images are drawn alone.
Window compositing is not part of any aspect: not the dim behind a dialog, not
a scrim, not a window above. The dim amount depends on the theme and the
component and differs between equivalent dialogs (a framework `AlertDialog`
and a Compose `Dialog` dim by 0.6, a View `Dialog` in a Material 3 theme by
0.32, and a Material 3 `ModalBottomSheet` draws a scrim inside its own window
instead); it is a window attribute that the device composites and that
Robolectric does not render, so it is recorded for reports and never
compared. Content covered by another window, or by another View in
the same window, is captured and compared like visible content; the traversal
already keeps siblings that cover each other. The reason: an extra hidden
element is a defect a developer has to clean up later ("why is this here?"),
and a missing hidden element shows up as a real gap once another layout change
uncovers it. Removing occluded content would also be expensive to verify and
impossible to get fully right. One consequence is intended: a full-screen
dialog migrated as a separate Compose destination reports the content behind
it as missing ([diff: Windows](docs/diff.md#windows)).

One narrow exception, in the accessibility channel only: a Compose node that its
host's accessibility provider leaves out because siblings drawn above cover it
is no focus stop and adds no words to one, since TalkBack cannot reach it. The
verifier asks the provider itself, through public API, and every other channel
still captures and compares the node
([accessibility: Covered Compose nodes][covered-compose-nodes]).

### Capture under the display profiles of the task, and compare like with like

Each screen is captured under the configured display profiles (by default
`phone_compact`, `phone_tall`, and `tablet`), and a legacy capture is compared
only with a migrated capture of the same profile: pixel positions are
comparable only then, and converting them would round them differently on each
side. A profile captured on one side only, or a capture taken under other
conditions than its profile names, is not compared and is reported as an error
of the harness ([diff: Display profiles](docs/diff.md#display-profiles)). Each
capture records the conditions that change what the same code draws (density,
screen size, font scale, layout direction, night mode, window placement), and
the diff compares them first; when one differs it compares nothing
and says so, since the captures were not taken under the same conditions, which
is an error of the harness and not a verdict
([diff: Capture conditions](docs/diff.md#capture-conditions)). The SDK level
and the Compose version are not recorded: the spec is what the page drew, and
the legacy screen has no Compose.

### Aspects of all windows are paired as one set

A screen is every window shown at once, captured in screen pixels. The aspects
of all windows are paired as one set by content and screen position; each
aspect keeps its window, and the number and types of windows are report-only
([diff: Windows](docs/diff.md#windows)). No layer or window-structure check
decides, because every static signal tried was false on equivalent UIs whose
window structure differs: the window index (an inline sheet or a hand-made
inline dialog against a windowed one), the touch-modal flags (which even
change when TalkBack is on), `FLAG_DIM_BEHIND` (a Material 3
`ModalBottomSheet` draws its scrim in its own window), and the Compose
`IsDialog`/`IsPopup` semantics (no View counterpart). Whether the content
behind an overlay is blocked, and whether back closes the overlay, is
behavior, checked by interaction traces
([diff: Interaction traces](docs/diff.md#interaction-traces)).

### Rules decided elsewhere

*   Positions are compared in pixels, never scaled by the density; the
    tolerance is 2 px or 1 dp, whichever is more, so that the same migration
    gets the same verdict at every density
    ([diff: Tolerances](docs/diff.md#tolerances)).
*   Affordances are report-only, except the toggle state and the enabled and
    focused states of paired actionable elements, which decide
    ([diff: Affordances](docs/diff.md#affordances),
    [Toggle state](docs/diff.md#toggle-state),
    [Enabled and focused state](docs/diff.md#enabled-and-focused-state)).
*   A drawable pairs an image that the other screen draws as such and never
    makes a finding of its own ([diff: Drawables](docs/diff.md#drawables)).
*   Content descriptions are report-only; a description is compared only
    with a description of the other screen, never with drawn text
    ([diff: Content descriptions](docs/diff.md#content-descriptions)).
*   State B, the screen with the emptiness of its fields flipped, is compared
    only when it can be trusted
    ([diff: Probed state](docs/diff.md#probed-state)).

## Design Principles

These follow from the rules and are each backed by experiments.

*   **P1. Observe what was drawn, do not infer it from what a node is.** Whether
    an image exists, where, and how big comes from observing the actual
    rendering, not from the node's type. A component API may name a *candidate*
    (e.g., the drawable of an `ImageView`), but whether and where it was drawn
    is taken from the observed result. No fallback values, no spec constants.
*   **P2. Read only contracts the toolkit guarantees.** Allowed: values the
    toolkit *always* provides when a component is used, such as text layout
    (`TextView.getLayout()`, `TextLayoutResult`), accessibility state
    (`isCheckable`, `isChecked`, `isEnabled`, actions and their bounds), and
    `LayoutNode` geometry. A [`LayoutNode`][layout-node] is the internal Compose
    node for one element of the layout tree, the Compose counterpart of a
    `View`. Not allowed for classification: hints a developer may or may not
    add, such as `Role`, `testTag`, and resource names.
*   **P3. Extract each aspect symmetrically.** The same aspect is extracted by
    equivalent mechanisms on both toolkits. Asymmetric mechanisms produce diffs
    that come from the oracle, not from the UI.
*   **P4. Split aspects at capture time.** Capture emits toolkit-neutral
    aspects, each with its provenance and minimal structural context (node
    identity, bounds, parent chain). The diff never needs to know which toolkit,
    widget, or class produced an aspect. (In the optional accessibility channel,
    `A11yNode` records the raw accessibility tree values as published to OS
    accessibility services so `AccessibilityStops` can reconstruct TalkBack
    focus stops offline in `diff`; see [Maintenance](docs/maintenance.md).)
*   **P5. Four verdicts.** `MATCHED`, `UNMATCHED`, `UNVERIFIED`, and
    `UNOBSERVABLE`. `UNVERIFIED` is reported when an in-scope aspect could not
    be observed on at least one side (e.g., an image that did not load under
    Robolectric). `UNOBSERVABLE` marks a check whose dimension a side's aspect
    does not have by design (such as the style of mixed-style text); it is
    listed in reports without preventing a finding from matching. The oracle
    never reports `MATCHED` for something it did not actually check.
*   **P6. Declared scope.** The oracle verifies only what is listed as in scope
    (see *Verification Scope*). Everything else is dropped on **both** sides.
*   **P7. One bridge to Compose internals.** `LayoutNode` internals are accessed
    only through one small, compile-time bridge (no reflection); see
    [Compose internals bridge](docs/compose_internals_bridge.md) for the
    experiments and trade-offs behind this boundary. The capture code is
    compiled inside each evaluation app with that app's own Compose version, so
    version-sensitive code must stay small and in one place.

--------------------------------------------------------------------------------

# UVO: System Architecture & Verification Pipeline

> [!NOTE]
> **UVO** stands for **UI Verification Oracle** and provides a fully automated,
> multi-modal differential testing framework executing natively on the JVM at
> millisecond speed.

```mermaid
flowchart TD
    subgraph Capture["Steps 1-3: Aspect, Affordance & Structure Capture"]
        V[Legacy View Screen] -->|"Robolectric JVM, once per task"| VC["View Capture: aspects, affordances, nodes with parent chains and collection flags"]
        C[Migrated Compose Screen] -->|"Robolectric JVM, every candidate"| CC["Compose Capture: aspects, affordances, nodes with parent chains and collection flags"]
    end

    subgraph Pair["Step 4: Pairing & Aspect Diff"]
        VC & CC --> AS["AnchorScope: pair rows by the unique texts they hold"]
        AS --> AM["AspectMatcher: equal content by least total distance, then overlap"]
        AM --> VD[Visibility & Style Diff]
    end

    subgraph Groups["Step 5: Group Checks"]
        AM -->|"paired texts and images"| LP["Collections: pair lists by shared pairs, entries by position"]
        LP --> GC["list (decides), list entry (report-only), list order (decides)"]
    end

    subgraph Aff["Step 6: Affordance Diff"]
        VC & CC -->|"paired by actions, then overlap"| AD["Toggle, enabled, and focused state decide; actions and areas report-only"]
    end

    subgraph Interact["Step 7: Interaction Trace & Side-Effect Engine"]
        TR["UI Action Traces defined in advance for the migrated page"] --> EXE["Run each action of a trace, in order, on both screens"]
        EXE -->|Compose Idling Sync| SETTLE[State Settling]
        SETTLE -->|"capture both screens again"| REDIFF["Steps 1-6 on the new screens"]
        SETTLE -->|Delta Probing| MUT[Side-Effect Diff: DB Mutations]
    end

    VD & GC & AD & REDIFF & MUT --> REP["Structured Report: MATCHED / UNMATCHED / UNVERIFIED per aspect"]
```

UVO operates through a 7-step verification and execution pipeline:

## 1. Capture Visible UI Components and Their Styles

The oracle launches the UI screen inside a native local JVM test harness (via
Robolectric) without emulator overhead and emits toolkit-neutral **aspects**
(P4). Every aspect records where it came from (which contract or observation)
and minimal structural context (node identity, bounds, parent chain).

*   **Aspects Split at Capture Time:** Compound components are decomposed into
    atomic aspects already during capture: displayed text (`text`), images,
    input placeholders (`hint`), and accessibility descriptions
    (`content-description`). For example, a Material View that draws a text
    and an icon produces the same set of aspects as several composables that
    draw the same text and icon. Therefore, the diff never needs to know which
    widget produced them.
*   **Text from Layout Contracts:** Text content, style, and geometry come from
    the toolkit's text layout (`TextView.getLayout()` on View,
    `TextLayoutResult` on Compose), not from outer bounding boxes, isolating
    glyphs from padding and layout stretch envelopes.
*   **Images from Observed Drawing (P1, P3):**

    *   *View:* a component API may name a candidate drawable (an `ImageView`
        drawable, a compound drawable, a `MaterialButton` icon, a `Chip` icon).
        Whether and where it was actually drawn is observed by rendering the
        owning View with and without that drawable ("differential hide"). No
        spec constants or fallback positions.
    *   *Compose:* an image node is a modifier node that both draws and decides
        its own size (`DrawModifierNode` + `LayoutModifierNode`, e.g., `Image`,
        `Icon`, Coil `AsyncImage`). Text nodes, which also draw and size
        themselves, are excluded through their framework-guaranteed text
        semantics. Only that node's own drawing is rendered, excluding
        backgrounds and children. No reflection over modifier fields, no
        `testTag`.
    *   Size and position on both sides are the ink bounding box of the rendered
        result.
    *   *Drawables:* the other drawing that each side can observe the same way
        (a View's background or checkbox button drawable, a Compose
        background or `Canvas`) is captured as drawables, which only pair an
        image that the other screen draws as such and never make a finding of
        their own ([drawable tier](docs/image_capture.md#drawable-tier)).

*   **Image Perceptual Fingerprinting:** The rendered image is reduced to a
    visual fingerprint (`image-fingerprint`):

    *   The pixels of the image's ink box are divided into a 6 x 6 grid of 36
        cells of equal area, whatever the box's size; a pixel cut by a cell
        edge counts in each cell by its area, in exact integer arithmetic.
    *   Each cell's average RGBA channel values, with colors premultiplied by
        alpha, are quantized into 4-bit numbers (0 to 15), generating a
        compact 36 x 4 = 144-character hexadecimal signature. Size and
        position are compared from the ink box, not from the fingerprint.
    *   Resource names are not captured for comparison: they are unavailable or
        developer-dependent on the Compose side (R4, P2).

*   **One Entry Point for Mixed Screens:** Both screens are captured by the
    same code (`ScreenCapture`), which follows the View tree into every Compose
    host and every View that Compose embeds, so a screen that is half migrated
    is captured as one tree. The screen must be settled and drawn first
    (`ScreenSettle`): under Robolectric, an idle looper does not lay out every
    Compose change.
*   **Every Window, in Screen Pixels:** A screen is every window shown at once.
    A dialog, a bottom sheet dialog, a popup menu, a dropdown, and the Compose
    `Dialog`, `Popup`, `DropdownMenu`, and windowed `ModalBottomSheet` are each
    a window of their own. `ScreenCapture` enumerates the windows of the
    process in z-order (`WindowInspector.getGlobalWindowViews`, a public API),
    captures each, and moves its positions by the window's position on the
    screen, so all positions in a capture are screen pixels and a dialog on one
    side pairs with the same content drawn inline on the other. Each capture
    lists its windows for reports; the diff never pairs by window
    ([diff: Windows](docs/diff.md#windows)).
*   **Canonical Serialization:** Captures are serialized into canonical JSON
    files (`screen.json`, `traces.json`, and `profile.json` via `CaptureJson`,
    `TraceJson`, and `CaptureFiles`).

## 2. Capture Affordances of UI Components

Alongside visual aspects, the oracle extracts interactive user affordances from
the accessibility contract, which both toolkits must fulfill (P2):

*   Captured affordance values are the actions (`CLICK`, `LONG_CLICK`, `SCROLL`,
    `EDIT`), `enabled`, `checked` (non-null when checkable), `focused`, and
    `password` (`AffordanceAspect`).
*   The exact bounding envelope over which each affordance is active is recorded
    symmetrically across View and Compose representations.
*   For a toggle widget (checkbox, switch, radio), this contract is used to
    compare its checked state with the checkable of the other screen nearest to
    it (and to flag an unpaired legacy checkable), which decides the verdict.
    The enabled and focused states of paired actionable elements also decide
    (`AffordanceDiff.compareState`), while action sets and touch areas are
    report-only; a toggle's label is captured as text, and the appearance of the
    toggle glyph itself is out of scope (see *Verification Scope*).

## 3. Capture Parent Chains and Container Boundaries

In mobile UIs the same content often repeats inside collections (e.g.,
`RecyclerView`, `ListView`, `ViewPager`), and a migration must keep each piece
of content in its group: an agent must not, for example, put the titles of
several list items into one container and their descriptions into another.
The capture records the structure that the diff needs for this, without a
collection-specific API, an adapter position, or a class name (R4, P2):

*   **Parent Chains:** Every visible node, whatever it is, becomes a
    `CaptureNode` that names its nearest visible ancestor
    (`CaptureNode.parentId`), on both toolkits. Containers that draw nothing
    are kept too (non-pruning invariant): without an empty row wrapper, the
    nearest container of a row's label would be the whole list, so the
    anchors and neighborhoods of Step 4 would no longer tell rows apart.
*   **Container Boundaries from the Collection Contract:** Each node also
    records whether it declares itself to accessibility services as a
    collection (`getCollectionInfo`, `CaptureNode.collection`) or as an item
    of one (`getCollectionItemInfo`, `CaptureNode.collectionItem`). Both
    toolkits declare these for lists, grids, tab rows, navigation bars, and
    radio groups ([diff: Lists and their entries][lists-and-entries]).
*   **No Tags or Indices:** The capture adds no row tags or indices, and the
    diff reads no View id, `testTag`, or `Role`: composables have no compiled
    View ids (`R.id.*`), and forcing artificial test tags on Compose code
    violates idiomatic programming.

## 4. Visibility Differential Testing (View vs. Compose)

The differential engine compares canonical View aspect dumps against Compose
aspect dumps:

*   **Aspect-by-Aspect Diffing:** Aspects (Text, Hint, Image, ...) arrive
    already split from capture and are diffed independently.
*   **No Type Normalization:** Because aspects are toolkit-neutral, the diff has
    no class-name or role mapping (R4). Two nodes are never matched or rejected
    because of what they are called.
*   **Pairing by Content and Position (`AspectMatcher`):** Texts are paired
    with texts and images with images by what they show and where
    ([diff: Pairing](docs/diff.md#pairing)):

    *   **Repeated Content First (`AnchorScope`):** A text is *unique* on a
        screen when no other text of that screen shows the same characters.
        The *anchor* of an aspect is its nearest node, itself or an ancestor
        in the parent chain, whose subtree holds a unique text; in a row with
        a unique title and a "Delete" label, the label's anchor is the row.
        A legacy anchor and a migrated anchor are paired when a unique text
        belongs to both and to no other anchor of the other screen. Equal
        content of paired anchors is paired first, so each row's "Delete"
        label pairs with its own row's label wherever the row moved. Anchors
        only decide which of several equal aspects pair; they make no
        finding of their own
        ([diff: Repeated content](docs/diff.md#repeated-content)).
    *   **Round 1 (Equal Content):** Aspects that show the same characters,
        or images with similar fingerprints, are paired however far apart
        they are, by the assignment with the smallest total distance between
        their centers (the Hungarian algorithm), capture order breaking ties.
        When all rows of a list move by the same offset, each row still
        pairs with its own. Two fingerprints are similar when no value
        differs by more than 1, or, on a small image, when they differ only
        in the coverage of anti-aliased edges, by at most 3 levels of alpha
        ([diff: Images](docs/diff.md#images)).
    *   **Whole Text:** Texts left over are paired by their text before an
        ellipsis cut it, so a text that one screen ellipsizes and the other
        wraps is one finding.
    *   **Round 2 (Overlap):** Aspects left over are paired, larger overlap
        first, when their bounds overlap by at least half (intersection over
        union: the area where two boxes overlap divided by the area the two
        cover together). A legacy text is also tried moved by the median
        shift of the texts already paired in its nearest container
        (`AspectMatcher.Neighborhood`), so a changed button text on a card
        that moved is one finding. Such a pair always differs in its
        content, so this round changes how a difference is reported (one
        `UNMATCHED` finding instead of a missing and an unexpected aspect),
        never whether it is.

    Pairing does not decide whether a position matches: once paired, each
    edge of an aspect is compared within the position tolerance, which must
    be small enough that real shifts (e.g., a 2dp icon offset) are still
    reported
    ([diff: Tolerances](docs/diff.md#tolerances)).

*   **Granular Reporting and Verdicts:** Unmatched View aspects are reported as
    `missing`, unmatched Compose aspects as `unexpected`, and style deviations
    as checks that name the dimension and both values. Each aspect ends as
    `MATCHED`, `UNMATCHED`, or `UNVERIFIED`, with `UNOBSERVABLE` checks listed
    where a dimension does not exist by design (P5).
*   **Configurable Tolerances:** The tolerances default to measured values and
    can be set by system properties or a file; the report lists every value
    that is not the default (see [Configuration](docs/config.md)).

## 5. Group Match Check (Lists, Entries, and Order)

Once texts and images are paired, the diff checks that each pair stays in its
group, using only the groups that both toolkits declare through the
accessibility collection contract (Step 3; `Collections`, `CollectionCheck`,
[diff: Lists and their entries][lists-and-entries]):

*   **Lists Paired by Content:** A legacy list and a migrated list share a pair
    when the legacy text or image is inside the legacy list and its partner
    inside the migrated list. Lists are paired best first, each once: the most
    shared pairs, then the fewest pairs that only one of the two holds, then
    the nearest centers. A list whose best candidates tie while holding
    different pairs, or that shares no pair, stays unpaired. Position never
    pairs lists on its own. The entries of paired lists, slots of one list in
    one window, are paired by position.
*   **`list` (Decides):** When every list that holds either aspect of a pair
    has a partner, the legacy aspect must be inside a legacy list if and only
    if its partner is inside that list's partner; otherwise the pair is
    `UNMATCHED` on `list`. When any of those lists has no partner (a
    `RecyclerView` against a `Column`), nothing is checked, since whether the
    other aspect is in the same group is unknown.
*   **`list entry` (Report-Only):** When the lists agree, the same is checked
    for their entries. A crossing is reported (`DiffReport.entryCrossings`)
    but does not decide: the entries of a list without declared items are its
    child nodes, and a lazy item that emits two root nodes is two entries on
    one side for one item on the other. Entry crossings decide only once an
    experiment covers such lists
    ([TODO](docs/TODO.md#validate-the-list-entry-crossing-check)).
*   **`list order` (Decides):** Two paired texts, each unique on both screens,
    that one screen draws in two entries of one of its lists, and that the
    two screens draw in the opposite order along an axis, are `UNMATCHED` on
    `list order`. The list needs no partner, so a migration that replaces a
    `RecyclerView` with a `Column` and drops the sort is still found
    ([diff: The order of list entries][list-order]).

`CollectionExperimentTest` and `ListOrderEndToEndTest` back these checks
(R1). The one known false report is a sticky header that a View library draws
outside its `RecyclerView`, against a Compose `stickyHeader` inside the
`LazyColumn` ([Limitations][sticky-header]).

> [!NOTE]
> **Future work.** Groups without the collection contract are not checked:
> scroll containers, cards, dialogs drawn inline, and a `LinearLayout` of rows
> against a `Column`. Content that moves between such groups is found only
> when its position changes (a style finding) or when `list order` sees it,
> because one screen draws it in a list. A group scope check for these groups,
> for example from the parent chains of Step 3, is still to be designed
> ([TODO: Group content beyond the collection contract][group-todo]).

## 6. Affordance Differential Testing

Affordances (Step 2) are captured on both sides, paired by their action sets,
and compared as report-only findings: equivalent View and Compose screens often
report different action sets or bounds, so whether an element reacts to touch is
left to the interaction traces of Step 7 (see
[Affordances do not decide the verdict][affordances-limitation]). Two affordance
comparisons do decide the verdict (`Category.COMPONENT`): the toggle state of
checkables paired by position, and of any unpaired legacy checkable
([Toggle state](docs/diff.md#toggle-state)), and the `enabled` and `focused`
states of actionable elements paired by position
([Enabled and focused state](docs/diff.md#enabled-and-focused-state)).

## 7. UI Interaction Trace Testing and Side-Effect Verification

To verify dynamic behavioral equivalence beyond static layouts
([diff: Interaction traces](docs/diff.md#interaction-traces)):

*   **UI Action Traces (`TraceRunner`, `UiAction`):** Action traces are defined
    for the migrated page and executed step by step (`Click`, `LongClick`,
    `Toggle`, `SetText`, `PerformImeAction`, `Swipe`, `Drag`, and `PressBack`)
    on both screens. `TraceRunner.runSuite` prunes traces that are prefixes of
    longer traces (`TracePrefixCheck`) and runs each kept trace on an isolated
    screen instance.
*   **Semantic Target Resolution (`UiTarget`, `TargetResolver`):** Each action's
    target is resolved right before the action runs against the live settled
    screen by matching visible aspects and accessibility contracts (`text`,
    `link` inside `text`, `contentDescription` with an `imageFingerprint`
    fallback for a description whose wording changed, `hint`, `hasImage`,
    `checkable`, `editable`, `scrollable`, `index`, and `within`), ordered by
    visual screen position. A trace names targets by what the user sees,
    without View IDs or test tags.
*   **Multi-Window Routing, Held Captures, and Side Effects (`ActionExecutor`,
    `TouchSimulator`, `SideEffectCollector`, `TraceDiff`):** `ActionExecutor`
    sends each touch as real `MotionEvent`s to the window a device would pick
    and calls no click handler or semantics action
    ([Touch dispatch](docs/touch_dispatch.md)). For `Swipe` and `Drag`,
    `TouchSimulator` pauses before `ACTION_UP` so `ScreenSettle.settleHeld`
    captures the mid-gesture `held` state; after the action completes,
    `ScreenSettle.settle` settles the screen for the `settled` capture.
    `SideEffectCollector` records canonical OS boundary facts (started
    `Intent`s, activity finish and result, `Toast`s, clipboard) alongside the
    harness's `stateProbe` facts (view-model, repository, or database state),
    and `TraceDiff` compares the initial and per-step captures and facts with
    state-pair memoization and cross-step finding deduplication.

--------------------------------------------------------------------------------

# Verification Scope

Following R2 and P6, the oracle verifies only the dimensions below. Out-of-scope
dimensions are dropped on **both** sides, so they can never produce a diff.
Visual checks of out-of-scope dimensions (e.g., per-interaction screenshots
judged by pixel diff or an LLM) may be added later as a separate layer; they are
not part of the oracle's verdict.

| In scope (verified)                                                                                  | Source                                                     |
| :--------------------------------------------------------------------------------------------------- | :--------------------------------------------------------- |
| Text content, style, position                                                                        | Text layout contract                                       |
| Images: content, position, size                                                                      | Observed drawing, fingerprint                              |
| Group integrity: a text or an image stays in its list, and list entries keep their order             | Accessibility collection contract, lists paired by content |
| Toggle state (paired and legacy checkables); enabled and focused state of paired actionable elements | Accessibility contract, paired by position                 |
| Interaction results and side effects                                                                 | Action traces, UI and DB state                             |

| Out of scope (limitation)                                                                                                | Why                                                                                                                                                                                              |
| :----------------------------------------------------------------------------------------------------------------------- | :----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Background, border, corner radius                                                                                        | Parameters cannot be extracted reliably (R2); per-node re-rendering is too expensive (R5). Translucent colors are therefore compared as set, not as composited (see [limitation.md][limitation]) |
| Elevation, shadow                                                                                                        | Same as above                                                                                                                                                                                    |
| Custom `onDraw` / `Canvas` drawing                                                                                       | No contract exposes what was drawn (R4); widely used libraries are supported by adapters (R6)                                                                                                    |
| Appearance of toggle glyphs (checkbox box, switch track)                                                                 | Idiomatic View and Compose glyphs differ by design (e.g., an 18dp vs a 20dp checkbox box); state is reported through the accessibility contract instead (see the affordance row)                 |
| Affordances in the verdict: click, long-click, scroll, and edit areas; an unpaired migrated checkable                    | The toolkits record the same behavior with different flags and merges; they are captured and reported only, and left to the action traces                                                        |
| Widget kind (checkbox vs switch vs radio)                                                                                | Accessibility class names disagree across toolkits                                                                                                                                               |
| Groups without the collection contract (scroll containers, cards, inline dialogs); `list entry` crossings in the verdict | No contract that both toolkits declare marks these groups (see [TODO][group-todo]); entry crossings are report-only until an experiment covers lists whose items split into several entries      |
| Content descriptions in the verdict                                                                                      | The wording is free per implementation ("Navigate up" against "Back"), and equivalent screens put content descriptions in different places; reported only                                        |
| A hint set on a field after a library took over its hint                                                                 | A library's `getHint()` override returns another text, and no public value shows the field's own hint                                                                                            |
| Compose text ellipsized at its start or in its middle                                                                    | Compose does not expose which characters the ellipsis hides                                                                                                                                      |
| Visibility of a Compose node that only a layout's layer may cut (a layer not set up by `Modifier.graphicsLayer`)         | The layer's settings are in placement code that cannot be read without reflection                                                                                                                |
| Motion that changes only pixels: a fade through a graphics layer, a ripple                                               | The value exists only in drawing (R4), and the ripple runs on the RenderThread; checked by screenshot tests (see [limitation.md][limitation])                                                    |
| Responses to gestures that no trace sends (a tap on a drag handle, a long press on a button with a tooltip)              | Off by default for the presubmit budget; opt-in gesture probes send a tap and a long press to each traced target (see [limitation.md][limitation])                                               |
| Lifecycle changes in a trace (rotation, process death, the background and back)                                          | Not in the action model; applying one to both apps alike is not designed (see [limitation.md][limitation])                                                                                       |
| Haptics, the keyboard a field asks for, caret and selection                                                              | Outside what the capture reads (see [limitation.md][limitation])                                                                                                                                 |
| Gestures other than the one shape per action (partial swipes, touch slop, other fling velocities)                        | One shape per action keeps both apps under the same input (see [limitation.md][limitation])                                                                                                      |

--------------------------------------------------------------------------------

# Multi-Profile Equivalence & Migration Gate Checking

## Multi-Profile Pairwise Verification

Because vertically centered elements move with the display height
(`y = H / 2 - c`, where `H` is the display height) and responsive layouts
reflow across display dimensions, diffing across different screen sizes causes
false positives. UVO therefore compares the two screens only on the same
profile: for every standardized profile P (`phone_compact`, `phone_tall`,
`tablet`), the legacy screen on P must match the Compose screen on P
(`ProfileDiff`). The profiles are set with Robolectric qualifiers
(`DisplayProfile.qualifiers`, with `@Config` or
`RuntimeEnvironment.setQualifiers`); see
[diff: Display profiles](docs/diff.md#display-profiles).

## Migration Gate

A matched diff does not show that the screen was migrated: a candidate that
leaves the legacy layout in place, or wraps it in `AndroidView`, draws the
same screen. The migration gate checks the migrated screen against one rule:
**under the migrated root there is only Compose, in every captured state**
([diff: Migration gate](docs/diff.md#migration-gate)).

*   The caller gives the migrated root, a View that exists on both screens
    (a fragment container, `android.R.id.content`); an evaluation task
    declares it. The root itself is not judged, and at least one Compose host
    must be under it.
*   The capture walks the whole subtree, Views of any visibility and every
    layout node, by structure only: a View is Compose when it holds a root
    layout node or when all its children do; every View that a layout node
    embeds is not Compose. Compose's own Views are never reached.
*   A View declared excluded with `Skip.ALL` (by the class list or by a
    `verifierSkip` marker) is allowed and listed only when the reference and
    candidate screens both declare `Skip.ALL` on overlapping regions; a
    one-sided or partial (`Skip.STYLE`) marker fails the gate.
*   Windows that code opens (dialogs, popups, menus) are listed with their
    verdict without deciding, unless the caller declares them gated.
*   The gate's verdict (PASS, FAIL, UNVERIFIED) is reported before the diff
    and kept apart from it; the harness combines them. Whether the legacy
    layout files are gone is a fact of the candidate's source tree, which the
    harness checks; the oracle has no switch to skip the gate.

## Test Kit

A project checks a migration in two steps, with one `VerifierSeam` per screen
that serves both apps: how to seed and open the screen, which Views the
migration replaces, and the traces to run
([Test kit](docs/test_kit.md)).

*   **Capture.** `VerifierCaptureTest` captures the screen and its traces under
    each display profile and writes them to files: once on the legacy app
    before the migration, once on the migrated app after it.
*   **Compare.** `VerifierDiffTest`, or the `equivalence_matcher` command line
    tool, compares the two directories without either app: the screen diff, the
    trace diff, and the migration gate.
*   **Strict mode.** For automated grading where markers must not count, the
    captures and the comparison ignore every declared exclusion.
*   **Seam check.** Before any candidate is compared, SeamLint checks the seam
    source (no UI reflection, symmetric idling, neutral host anchors, probes
    of written storage) and the captures of the reference screen (two captures
    match, the seed shows content) ([SeamLint](docs/seam_lint.md)).

[covered-compose-nodes]: docs/accessibility.md#covered-compose-nodes
[layout-node]: https://cs.android.com/androidx/platform/frameworks/support/+/androidx-main:compose/ui/ui/src/commonMain/kotlin/androidx/compose/ui/node/LayoutNode.kt
[affordances-limitation]: docs/limitation.md#affordances-do-not-decide-the-verdict
[lists-and-entries]: docs/diff.md#lists-and-their-entries
[list-order]: docs/diff.md#the-order-of-list-entries
[sticky-header]: docs/limitation.md#a-sticky-header-outside-its-list-is-reported
[group-todo]: docs/TODO.md#group-content-beyond-the-collection-contract
[limitation]: docs/limitation.md
