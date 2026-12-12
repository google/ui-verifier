# TODO

Open work and open decisions for the UI Verification Oracle. Each section
heading says when its items have to be done: "Next changes" holds the work
planned to be done next, and every other heading names the event that makes its
items necessary. An item may say more precisely when in its own **When.** entry.

## P0: Known verifier errors

Errors of the oracle itself found by evaluating agent-written migrations on real
apps. The fixed items have been removed; the items left are deferred or wait for
a decision. Items are in order of impact. Each is marked **Ready** (no
design-rule risk), **Needs a decision** (the question is stated), or
**Deferred** (documented in [limitation.md](limitation.md) until what it names
is done).

### Let a focusable View without children be a focus stop

*   R14 ("focusable alone does not group a View") also drops focusable *leaves*
    and focusable non-scrolling containers, which TalkBack is expected to
    focus:

    *   in a site-permissions screen, a legacy focusable `ImageButton` with no
        listener is folded into the header stop, so the migrated button has no
        partner and is reported as a new unlabeled element;
    *   in a watchlist screen, a focusable, non-clickable log row is split into
        three stops on legacy and is one merged stop on Compose.
*   **Deferred: waits for the TalkBack check.** R14 is kept, and the gap is
    documented
    ([limitation](limitation.md#a-focusable-view-that-groups-nothing)), until a
    TalkBack run on an emulator confirms that TalkBack focuses both kinds. The
    change is then ready: it refines R14 with its own test, and the scroll
    container case that R14 exists for is unchanged.
*   **What to do.** In `AccessibilityStops.build::groups`, let a non-hidden View
    that is `focusable` group when it is not a scroll container with recorded
    descendants (the existing exclusion).
*   **What to check.** `scrollViewWithFittingContentGivesOneStopPerText` still
    passes. [overview.md R1] pair: a focusable `LinearLayout` row of texts
    against a merged Compose row is `MATCHED`. A mutant that splits the Compose
    row is `UNMATCHED`.

### Keep suggested scroll chains on profiles that scroll further

*   On `phone_tall` a swipe moves the content by half of a taller viewport, so
    a chain of scrolls synthesized on `phone_compact` scrolls its next target
    off the screen there. The trace keeps all its steps on the profile where
    it was planned, but on the taller profile only the steps before the
    unresolved target run (`UiTrace.stepsOn`), and the steps after the
    overshoot are not compared. Cases involving a row of another height on
    `phone_tall`, dialog steps, and a click on typed text are cut by the same
    replay check and are not diagnosed.
*   **Deferred: limitation documented**
    ([limitation](limitation.md#scroll-chains-replayed-on-taller-profiles)).
    Open question: synthesize the scroll steps per profile, or name the next
    target independently of how far the previous scroll went.
*   **What to check.** A chain of two scrolls on a long screen keeps its steps
    on `phone_tall`; a migration that loses the scroll is still `UNMATCHED`.

### Tolerate a one-pixel difference of a small image's ink box

*   A fingerprint is taken over each side's own ink box. The same vector icon
    drawn 19 px and 18 px wide rescales the grid, and one edge cell differs by
    4 alpha levels, above `COVERAGE_LEVELS_MAX` (3), as seen on a bookmark edit
    icon (style).
*   **Deferred: limitation documented** ([limitation][small-icon-ink]).
    The fix is ready if the cap is kept, apart from the capture change below.
*   **What to do.** When the ink boxes differ by at most 1 px per edge,
    fingerprint both over the common box (the union). Or allow a measured
    edge-shift bound on the cells of the moved edges only.
*   **What to check.** [overview.md R1]: ink boxes 1 px apart on 16-24 px icons
    are `MATCHED`. A turn by 180 degrees stays `UNMATCHED`.
*   **Measured**: a 24 dp vector edit icon (`ic_edit_24`) drawn 24 px by
    `ImageView` and `Icon` reproduces the case exactly (box 19 px against 18 px,
    top +1 and right -1, alpha 4 levels) at mdpi, hdpi 16 dp, and xhdpi 12 dp.
    Over 7 icons x 7 sizes x 4 integer densities, equivalent pairs never had
    boxes more than 1 px apart per edge. Taking the fingerprints over the union
    box (each side padded with transparent pixels) accepts the 3 failing pairs
    (largest difference 1), and accepts none of 266 mutants (turns by 90 and
    180 degrees, another icon) whose boxes are within 1 px. As the only rule it
    would reject 18 pairs at tvdpi that the own-box rule accepts, so the rule
    is "own box OR union".
*   **Needs a decision.** The diff has only fingerprints, so the union needs a
    capture change: each image would also record the fingerprints of its
    pixels padded by one transparent pixel on each subset of its edges (15
    more, about 2 KB per image in JSON, and 15 more passes over the pixels on
    the Compose side, [overview.md R5]). Whether to limit them to small images,
    and by which measured size, is open.

### Decide how a seam lets a debounce pass on both sides

*   A seam's `awaitIdle` must not move a clock, and the settle does not wait
    for app delays (a debounce, `ScreenSettle`), so no sanctioned way exists
    to let a 500 ms search debounce pass. The workarounds, reading a legacy
    field by reflection or moving the looper for one app only, are rejected
    by the seam lint ([S1](seam_lint.md#s1-no-ui-reflection),
    [S2](seam_lint.md#s2-symmetric-idling)). `DelayedOnsets` relaxes only an
    enabled or focused state that lands within 1 s on one side
    ([Delayed onsets](diff.md#delayed-onsets)); it does not wait for content
    such as search results.
*   **Needs a decision.** Should there be a trace action `UiAction.Wait(ms)`, or
    a seam-declared quiescence time? Either would be applied through
    `TraceClock.advance` to both apps alike.
*   **What to do.** Add the chosen primitive, and document it with rule S2.
*   **What to check.** [overview.md R1] pair: a View debounce on
    `lifecycleScope` against a Compose `LaunchedEffect` debounce: both show
    results after the wait. A mutant without results is `UNMATCHED`.

## Next changes

### Graduate animation equivalence from prototype to full corner-case coverage

Frame sampling, `FrameDiff`, `settleDurationMs`, and step-start alignment are
the initial prototype for motion verification, and currently cover only a small
subset of real-world Compose animations. The next milestone is to systematically
verify and harden animation equivalence across all 58 animation categories
cataloged in
[regression_motion.md: Animation verification taxonomy](regression_motion.md#animation-verification-taxonomy-target-coverage)
(every official Jetpack Compose animation API plus animations observed in
`ImageToolbox`, `Home Assistant`, `Trail Sense`, and `Wikipedia`).

*   **Key corner cases to design and verify with R1 experiments:**
    1.  **Under-damped `spring` overshoot vs. regression jumps**: distinguish
        intentional spring bounce from unintended backward-jump regressions when
        `slackPx = 0`.
    2.  **Mid-flight interruption & retargeting**: support dispatching a second
        action while an earlier animation is still in progress (before settle)
        and comparing the retargeted trajectory.
    3.  **Rotated and 3D-transformed animations** (`rotationZ`, `rotationX/Y`,
        `scaleX/Y`): avoid false `UNVERIFIED` drops on smoothly rotating
        drawables/images (e.g., compass needles, spinners, image rotation
        handles).
    4.  **Draw-phase and `Canvas` / `AnimatedImageVector` motion**: determine
        which pixel-only animations (shimmers, custom switches, progress arcs,
        `AnimatedVectorDrawable`) are verifiable via `DrawableAspect`
        fingerprints vs. require a documented limitation or targeted formula
        (R2, R5).
    5.  **Mixed finite + continuous animations on one screen and step-start
        virtual-clock alignment**:
        *   *Problem*: A finite transition (e.g., `ModalBottomSheet` enter or
            `AnimatedVisibility`) running alongside an indeterminate
            `CircularProgressIndicator` or `LaunchedEffect` loop can freeze
            mid-transition under `settleDurationMs`. Separately, advancing the
            virtual clock to a fixed period (`stepPeriodMs = 10_000L`) between
            steps expires Material 3 `Snackbar`s (`Short` = 4 s, `Long` = 10 s),
            tooltips, `delay()` timers, and `DelayedOnsets` (`FLOW_LIMIT_MS =
            1000L`), which is why `stepPeriodMs` currently defaults to `0L`
            (opt-in). Even when opted in, if one side's step takes 9.9 s and
            the other takes 10.1 s, `(elapsed / periodMs + 1) * periodMs`
            snaps them into different slots (10 s vs. 20 s).
        *   *How to solve once animation synchronization is ready*: Replace the
            blind 10 s jump with clock alignment that activates only for active
            continuous/infinite animations (or rebases only the animation's
            phase clock without firing unrelated finite timers) and avoids
            slot-boundary splits.
        *   *R1 experiment*: Multi-step trace where Step 0 opens a 4 s
            Material 3 `Snackbar` while an infinite `rememberInfiniteTransition`
            runs and Step 1 clicks `"Undo"` (must `MATCHED` even when Step 0
            settles faster on one side); mutant that changes the infinite
            animation's period or drops `"Undo"` (must `UNMATCHED`).
    6.  **`SharedTransitionLayout`, `LookaheadScope`, `LazyItemScope.animateItem`,
        `HorizontalPager`, and `SeekableTransitionState`**: build small
        isolated experiments and end-to-end pairs + mutants for each.
    7.  **Repeated / dynamic element identity in `FrameDiff`**: pair moving
        trajectories robustly when items enter, exit, reorder, or change their
        `contentDescription` mid-animation.
*   **What to check.** For every category in the taxonomy, add a real-rendering
    R1 verification test (equivalent pair `MATCHED` + mutant `UNMATCHED` or
    explicitly documented limitation under R2/R5) and validate zero false
    alarms on `ImageToolbox` and `Home Assistant` screens.

### Support OR-alternative drawable groups with per-candidate ink boxes

*   **Motivation.** `ComposeImageCapture` currently emits one `DrawableAspect`
    per non-measuring `DrawModifierNode`. Consolidating
    `Modifier.background(bg, shape).border(1.dp, stroke, shape)` (2 draw nodes)
    into a single `Modifier.drawWithCache { onDrawBehind { ... } }` (1 draw
    node) produces identical pixels yet fails Compose-to-Compose diffing with
    `UNMATCHED missing`. Always merging every draw node on a `LayoutNode` is
    unsafe: it dilutes small `drawBehind` badges into a large background's 6×6
    fingerprint, loses `drawContent()` foreground/background z-order, and lets
    `RippleNode` or a failing draw node contaminate a valid background.
*   **Proposed design: OR-alternative groups (`{ "or": [...] }`).** Instead of
    forcing either 1:1 or always-merged matching, allow a capture to emit an
    OR group of alternative representations (for example
    `[ [bg, border], [composite(bg + border)] ]`), where **each candidate keeps
    its own ink box, fingerprint, and style info** (bounds, opacity, and
    optional perimeter fingerprint). Diffing succeeds if any compatible pair of
    branches matches, preserving 1:1 matching when both sides keep the same
    structure while accepting equivalent consolidations/splits.
*   **Guarding against false negatives (dilution) without compiler analysis.**
    Because OR is strictly more permissive, a mutant that deletes
    `.border(1.dp, stroke)` or a small `16.dp` `drawBehind` badge could falsely
    match a diluted 6×6 4-bit composite branch. Prevent this purely at the
    observation level (preserving P1/R4):
    1.  **Ink-box overlap gate**: only form a composited OR candidate from draw
        nodes whose individual ink boxes strongly overlap (for example, an
        IoU threshold such as 0.8 as an initial hypothesis), so a small corner
        badge is never absorbed into a large background. The exact IoU
        threshold must be determined empirically via R1/R2 experiments across
        real-world pairs and mutants rather than chosen by guesswork.
    2.  **Perimeter/edge-band fingerprint on composited branches**: in
        Compose-to-Compose (same Skia renderer on both sides), attach a compact
        outer-ring perimeter fingerprint (for example, a 2 dp band as an
        initial hypothesis) to composited candidates so deleting a `1.dp`
        border causes a large quantized difference and is caught as
        `UNMATCHED`. The exact ring width and quantization/tolerance must
        likewise be determined experimentally across densities and border
        widths (R1/R2).
*   **Avoiding combinatorial explosion ($2^{N-1}$ partitions for $N$ chained draw
    modifiers).**
    1.  **Tight grouping scope**: group only consecutive static `onDrawBehind`
        draw nodes that share the exact same `coordinates` (no intervening
        `padding`/`offset`/`clip` `LayoutModifierNode`), excluding `RippleNode`
        and `drawWithContent` foreground overlays. In real apps (`ImageToolbox`,
        `Home Assistant`), this keeps $N \le 2$ (occasionally 3) on almost
        every node.
    2.  **`1-or-N` default ($O(1)$ capture cost)**: emit only two branches —
        all $N$ individual drawables OR the single full composite of all $N$ —
        adding at most 1 extra draw pass per multi-draw node (respecting
        [overview.md R5]).
    3.  **Optional contiguous-interval table ($O(N^2)$) if partial merges
        matter** (e.g., 3 modifiers → `2 + 1`): because painter's algorithm is
        order-sensitive, only contiguous intervals $[i..j]$ are valid
        ($N(N-1)/2$ composites, i.e., 3 for $N=3$; fall back to `1-or-N` for
        $N > 4$), matched by interval partitioning at diff time rather than
        enumerating $2^{N-1}$ trees in JSON.
*   **Additional problems and limitations that OR can unlock** (once the OR
    representation is ready, these problems can also be handled and should be
    addressed with R1 experiments):
    1.  **Multi-modifier consolidation/splitting** — directly solves
        refactoring `Modifier.background(bg, shape).border(1.dp, stroke, shape)`
        (2 `DrawModifierNode`s) into a single `Modifier.drawWithCache {
        onDrawBehind { ... } }` (1 `DrawModifierNode`), as well as stacked
        `background` modifiers on the same `coordinates`.
    2.  **Thin `1.dp` borders and subtle color shifts under 6×6 4-bit
        fingerprints** — a `1.dp` border on a large card (`300.dp × 200.dp`)
        covers ~3% of each 6×6 cell (below the 1-level ~16/255 tolerance), so
        dropping it can pass as `MATCHED`. Attaching a perimeter/edge-band
        fingerprint to composited OR branches directly closes this gap; verify
        with R1 pairs (`1.dp` border matched across densities) and mutants
        (dropped `1.dp` border or changed stroke color -> `UNMATCHED`).
    3.  **Unmerged `SemanticsAspect` splitting across extracted child
        composables (and additional semantic properties)**:
        *   *Problem*: Extracting a child composable (a common Compose
            skippability refactor) that moves `Modifier.semantics {
            stateDescription = "On" }` from a clickable parent onto a child
            splits 1 unmerged `SemanticsAspect` into 2, causing a false
            `UNMATCHED` even though the merged TalkBack semantics tree is
            identical. Separately, properties such as `Selected` (for
            `Modifier.selectable` tabs/chips), `Heading`, `LiveRegion`, `Error`,
            and `isClearingSemantics` are not yet captured in `SemanticsAspect`
            (some are checked only when `accessibility=strict`).
        *   *How to solve once OR groups are ready*: Generalize OR groups to
            semantics (or pair unmerged `SemanticsAspect`s with the merged
            `AccessibilityDiff` channel) so a parent + extracted child whose
            merged semantics match can pair cleanly, and decide which remaining
            semantic properties belong in `SemanticsAspect` vs.
            `AccessibilityDiff`.
        *   *R1 experiment*: Matched pair where a clickable parent with
            `stateDescription` / `Role` is refactored by extracting a child
            composable (must `MATCHED`); mutants that drop `stateDescription`,
            `Role`, `Selected`, or `CustomAccessibilityAction` (must
            `UNMATCHED`).
    4.  **[limitation.md: One drawable that draws several images](limitation.md#one-drawable-that-draws-several-images)**
        (e.g., `RatingBar`'s single progress drawable vs. a Compose `Row` of 5
        `Icon` stars, or View `LayerDrawable` / XML `<shape>` vs. Compose
        stacked draw modifiers) — an OR group offering `[Icon_1..Icon_5]` OR
        `[composited Row ink]` enables pairing multi-node Compose drawings with
        a single View drawable.
    5.  **[TODO: Tolerate a one-pixel difference of a small image's ink box](#tolerate-a-one-pixel-difference-of-a-small-images-ink-box)**
        ([limitation.md](limitation.md#a-one-pixel-difference-of-a-small-icons-ink-box))
        — the "own box OR 1 px-padded union box" rule fits directly into the
        same per-candidate ink-box OR schema instead of ad-hoc side fields.
    6.  **[limitation.md: Translucent colors are compared as set](limitation.md#translucent-colors-are-compared-as-set)**
        (partial) — stacked translucent backgrounds (`background(A).background(B)`
        vs. pre-blended `background(composite(A, B))`) naturally match via the
        composited branch.
    7.  **Material 3 `Surface` / `Card` vs. `Box(Modifier.background().border())`**
        — reduces structural chrome false positives when the rendered pixels
        are identical.
*   **Status (Compose-to-Compose `1-or-N` drawable OR implemented).** The core
    Compose-to-Compose `1-or-N` drawable OR pipeline is implemented and backed
    by `DrawableAlternativeExperimentTest`, `ComposeDrawableAlternativeCaptureTest`,
    `DiffTest`, and `ComposeDrawableEndToEndTest`:
    1.  `LayoutNodeBridge.drawNodes` recursively unwraps `DelegatingNode`s
        (`BorderModifierNode`, `ClickableNode`).
    2.  `ComposeImageCapture.captureWithAlternatives` computes a
        density-invariant `ceil(1.dp)` `PerimeterFingerprint` (4 edges × 6
        segments, `maxDifference <= 1`) on every Compose-to-Compose
        `DrawableAspect` and emits a `DrawableAlternative` (via chained
        `ContentDrawScope.drawContent()`, preserving Material 3 `OutlinedCard`
        z-order) for same-coordinates runs of ≥ 2 non-empty draw nodes whose
        individual ink boxes all satisfy IoU ≥ 0.80 against their union box.
    3.  `Diff.compareComposeDrawables` runs Round 1 (similar 1:1) → symmetric
        OR-alternative resolution (`N-vs-1` and `1-vs-N`) → Round 2 overlap
        fallback → unpaired reporting.
    4.  **Budget (R5, verified)**: measured on Robolectric `GraphicsMode.NATIVE`
        (`w400dp-h800dp-xhdpi`, 5 warmup + 20 timed captures) and across 76 real
        OSS capture JSONs (`Home Assistant`, `Thunderbird`, `Trail Sense`,
        `Wikipedia`, 1,718 states):
        *   View-to-Compose (`comparison = null`): **0 ms / 0 B** OR and
            perimeter overhead (`+0.22 ms` / `+0.4%` for `BorderModifierNode`
            unwrapping on a typical settings screen).
        *   Typical Compose-to-Compose settings screen (5 multi-draw nodes):
            `+3.56 ms` (`+4.3%`, `83.20 ms -> 86.76 ms`) capture median,
            `+7.2 KB` (`+25.6%`) JSON; `PerimeterFingerprint` alone adds
            `+4.94%` on real OSS `screen.json` and `+5.12%` on `traces.json`.
        *   Dense 24-card Compose-to-Compose stress screen (24 multi-draw
            cards): `+25.43 ms` total (`+15.78 ms` pure OR + perimeter,
            `~0.66 ms` per multi-draw card), `+26.4 KB` JSON — well within R5.
*   **Remaining future extensions (low priority — deferred until real-world
    demand appears):**
    Empirical survey across 5 real-world Android OSS apps (`Home Assistant`,
    `Thunderbird`, `Trail Sense`, `Wikipedia`, `ImageToolbox` — 10,203 `.kt`
    files, 548 XML layouts, 915 XML drawables, and 9 real `report.txt` runs)
    found **0 occurrences** (or 0 actual diffs) for each of the items below,
    so they are intentionally deferred to avoid unnecessary complexity, R5
    overhead, and false-negative risk:
    1.  **N-vs-M composite-vs-composite / partial contiguous intervals** (e.g.,
        3 modifiers refactored into `2 + 1` or `2` refactored into `2` different
        splits) — **0 occurrences** of `N >= 3` chained draw modifiers across
        all 10,203 Kotlin files (`N == 2` only: 30 occurrences, 100% covered by
        `1-or-N`).
    2.  **Remaining optional semantic properties (`Heading`, `LiveRegion`,
        `Error`)** — **0 occurrences** across all 5 OSS apps. (`Selected`,
        `isClearingSemantics`, and symmetric merged-subtree pairing `1-vs-N` /
        `N-vs-1` for unmerged `SemanticsAspect`s split across extracted child
        composables under a merging parent are implemented in `SemanticsAspect`,
        `ComposeSemanticsCapture`, `CaptureJson`, `SemanticsDiff`, and
        `Diff.compareComposeSemantics`.)
    3.  **[limitation.md: One drawable that draws several images](limitation.md#one-drawable-that-draws-several-images)**
        (e.g., `RatingBar`'s single progress drawable vs. a Compose `Row` of 5
        `Icon` stars) — **0 `<RatingBar>`** and **0 views with `>= 2` compound
        drawables** across all 548 XML layouts (only 4 multi-drawable
        `<layer-list>` files, mostly splash screens).
    4.  **[TODO: Tolerate a one-pixel difference of a small image's ink box](#tolerate-a-one-pixel-difference-of-a-small-images-ink-box)**
        ([limitation.md](limitation.md#a-one-pixel-difference-of-a-small-icons-ink-box))
        via per-candidate 1 px-padded union box OR — **0 actual ink-box or
        fingerprint diffs** across all 9 real OSS `report.txt` runs (and would
        add ~15 extra pixel passes and ~2 KB JSON per icon under R5).
    5.  **`Modifier.animateBounds` / `SharedTransitionLayout` / `LookaheadScope`
        and 3D `rotationX`/`rotationY` / `AnimatedImageVector`** — **0
        occurrences** across all 5 OSS apps (only 4 Lottie calls in 1 Wikipedia
        onboarding activity).

### Scope Compose-to-Compose strictness on hybrid View + Compose screens

*   **Problem.** `CaptureResult.comparison = Comparison.COMPOSE_TO_COMPOSE` is
    currently a screen-wide flag (`ScreenCapture.kt`). On a hybrid screen —
    such as a Compose screen embedding an `AndroidView` (e.g., Home Assistant's
    `HAWebView`, camera preview, or maps) or a legacy View screen containing a
    single `ComposeView` banner — strict Compose-to-Compose rules (deciding
    affordances, descriptions, and drawables) apply to the `NodeOrigin.VIEW`
    subtrees on that screen as well, unless those Views are explicitly excluded
    via `Exclusions.DEFAULT_CLASSES` or `verifierSkip`.
*   **Status (implemented).** `Diff.kt` scopes Compose-to-Compose deciding rules
    for drawables (`compareImages` / `compareComposeDrawables`), affordances,
    and content descriptions (`compareSemantics`) by `CaptureNode.origin`:
    aspects from `NodeOrigin.VIEW`, `NodeOrigin.EMBEDDED_VIEW`, and
    `NodeOrigin.HOST` remain report-only in `unpairedDrawables`, `affordances`,
    and `descriptions` (matching migration mode), while `NodeOrigin.COMPOSE`
    (and synthetic states without node origins) decide as before and core
    aspects (text, images, toggles, enabled/focused states) continue deciding on
    both toolkits. Verified in `DiffTest` (including `DrawableAlternative`
    member-index resolution with preceding View drawables) and real-rendering
    Robolectric tests in `ComposeToComposeEndToEndTest` (embedded `AndroidView`
    and sibling View + `ComposeView`).

### Parameterize remaining internal `"legacy"`/`"migrated"` prose in Compose-to-Compose reports

*   **Problem.** Top-level `ReportText` summaries, `VerifierDiffTest`, and
    `EquivalenceMatcherMain` HTML reports use `base`/`fixed` labels when
    comparing Compose-to-Compose captures, but several internal diagnostic
    strings constructed inside `Diff.kt`, `TraceDiff.kt`, `FrameDiff.kt`,
    `ScreenshotReport.kt`, and `EquivalenceMatcher.kt` still hardcode
    `"legacy"`, `"migrated"`, `"left/right side"`, or `"migration gate"`.
*   **How to solve.** Thread the resolved side labels (or comparison mode)
    through internal check descriptions and HTML cell notes, or reword those
    diagnostics into toolkit-neutral phrasing.
*   **What to check.** Unit tests in `ReportTextTest`, `TraceDiffTest`, and
    `ScreenshotReportTest` asserting that Compose-to-Compose failure reports
    (crashes, unresolved targets, unobserved areas, motion faults) contain no
    `"legacy"` or `"migrated"` wording while migration reports keep their
    existing wording.

### Turn real View animations on by default

*   `-Dui_verification.real_view_animations=true` runs legacy View animations
    in the draw, so `View.onAnimationEnd` is called and a `SwipeRefreshLayout`
    refreshes ([View animations](test_kit.md#view-animations)). It is off by
    default so that existing measurements stay comparable; by default the gap
    stays
    ([limitation](limitation.md#callbacks-at-the-end-of-a-view-animation)).
*   **Next step.** Both builds now run on Robolectric 4.17 and call
    `ShadowView.setUseRealDrawTraversals`; consider making real View animations
    the default after re-measuring the reference baselines.
*   **Upstream.** Robolectric does not reset `AnimationUtils`' thread-local
    animation clock between tests (`VerifierCapture.rebaseAnimationClock` works
    around it); report it to Robolectric.

### Compare cut text by its visible edge, and include ancestor clips

Two gaps in how a cut text is captured, found by the wrapper experiment
(equivalent View and Compose screens with extra Compose structure, through the
end-to-end path, at mdpi and xhdpi):

*   **Ancestor clips are not applied.** Both text captures cut a text only by
    its own clip (`ComposeTextCapture.capture`, the layout's overflow clip;
    `ViewTextCapture.textClip`, the clip of `TextView.onDraw`), not by the
    visible part of its node. A text that an ancestor cuts in half is captured
    whole on both toolkits, so a Compose screen whose `Box(clipToBounds)` cuts
    a title in half matches a View screen that draws the whole title (a missed
    difference; the experiment's ink had 683 red pixels against 1599).
*   **The own-clip rule judges a line by the font, not the glyphs.** A line is
    cut when the font's ascent and descent around its baseline cross the clip,
    which reach beyond the glyphs, so a clip that takes only the empty space
    above the glyphs declares its geometry unobservable (a cut text is
    compared on its characters, see [diff.md](diff.md#cut-text)). The two
    toolkits also judge differently: the View capture by the paint's integer
    ascent and descent, the Compose capture by the layout's line top and bottom.
    A four-line text in a 56 dp row is compared on its characters only today.

*   **What to do.**

    1.  Decide whether a line is cut by its glyph ink bounds on both toolkits,
        and ignore a cut smaller than the position tolerance.
    2.  For a vertical cut, keep comparing the characters and the horizontal
        positions, and compare the visible edge (the clip line) as a position
        instead of declaring it unobservable: the same cut on both sides
        matches; a cut on one side only is `UNMATCHED`.
    3.  Apply the same rule to the text's own clip and to its ancestors' clips
        (the node's visible part).
    4.  Keep a horizontal cut (at the side) compared on its characters only:
        which characters are visible is not observed.
*   **What to check.** A text cut in half on one side only is `UNMATCHED`; the
    same cut on both sides, and a clip that takes only space above the
    glyphs, are `MATCHED`; a row half scrolled out of a `ScrollView` and of a
    `verticalScroll` column gives the same verdict on both toolkits; every
    equivalent scene of the end-to-end suites stays `MATCHED`.

### Rename the project to UI verifier

The project will be called "UI verifier", without the word "oracle". The
system property prefix already is `ui.verifier`. Every use of "oracle" is
renamed in one batch, not one change at a time: package and build target names,
class names, the docs and KDoc, and the titles of changes. Until then, new code
and docs keep the word "oracle", so that the batch finds every use. The test
kit's names (`VerifierSeam`, `VerifierCaptureTest`, `VerifierDiffTest`) and the
marker (`verifierSkip`) already use "verifier".

*   **When.** In a dedicated refactoring change, at a time when no other change
    is in review.
*   **What to do.** Rename the packages, the build targets, the class names,
    the docs, the KDoc, and the project directory (`ui_verification_oracle`).

### Support widely used libraries that draw on the canvas

Canvas-drawn content is not captured, and neither intercepting drawing nor the
accessibility node recovers it reliably (see
[Canvas-drawn content](limitation.md#canvas-drawn-content)). Arbitrary custom
Views stay a limitation, but widely used libraries are to be supported by
library adapters, one library per change, starting with Material Components,
following [overview.md R6].

*   **Material entry points.** The Material inventory (see
    [Experiment: Material inventory][material-inventory])
    finds the following public entry points for canvas-drawn text:

    1.  the `TextInputLayout` label,
    2.  the `CollapsingToolbarLayout` title,
    3.  its subtitle,
    4.  `BadgeDrawable`,
    5.  the `Slider` and `RangeSlider` value labels, and
    6.  a standalone `ChipDrawable`.

    The ON/OFF text of `SwitchCompat`, which both Material switches extend,
    comes from AppCompat. Inventory canvas-drawn images and glyphs the same way.
*   **Adapters.** The `TextInputLayout` label is supported (see
    [Material capture](material_capture.md)), and `ChipIcons` and
    `SwitchDrawables` name the icons of a `Chip` and the drawables of a
    `MaterialSwitch` for the image capture. Add an adapter for each remaining
    text entry point (2 to 6 above) the same way: it reads the text from the
    widget's public API, and computes whether and where the text is drawn
    with a formula over public values. The formula is found by experiment:
    list candidate formulas, list cases from common ones to corner cases, and
    keep a formula that matches the drawn ink in every case, in a scene with
    no other Views. The capture then uses the formula and does not redraw the
    widget. If no formula always matches, drop that dimension and report the
    rest ([overview.md R2]), as `TextContentAspect` does for the collapsed
    `TextInputLayout` label.
*   **Compose.** Check that Compose Material 3 draws the same texts (text field
    labels, badges, slider labels) as `Text` nodes, so that the general capture
    covers them and no Compose adapter is needed.

### Group the line fields of text aspects into one type

`TextAspect` lists `lineCount`, `firstBaseline`, and `lastBaseline` as flat
fields. Group them into one type (for example `TextLines`), shared by every
aspect that has the same three fields, as `TextStyle` groups the style.

*   **When.** In one mechanical change; the fields are used by the captures,
    the JSON dump, the diff, and many tests.
*   **To decide there.** Whether the JSON keys stay flat.

## Text style

### Check the text style against Compose

The View side reads the style from the `TextView`'s paint and checks it against
the drawn pixels (see [Text style](text_capture.md#text-style)). The Compose
capture must report the same values for equivalent text, and that is a
hypothesis until a verification test checks it ([overview.md R1]).

*   **When.** Before a task depends on font weights that the default family does
    not have.
*   **How.** Render pairs of a `TextView` and a Compose `Text` with the same
    color (including a `ColorStateList` against a state-dependent color), font
    size (with font scaling and with a scale of the node and of an ancestor),
    weight, and italic, and check that both sides report the same style and
    draw the same glyphs; mutants of each property must report a difference.
    Check that `FontWeight` and `FontStyle` are resolved like a `Typeface`
    request: a weight the family does not have (450) and a family without a
    bold or italic font, where Compose synthesizes them (`FontSynthesis`).
*   **Hints.** A Compose placeholder (a `Text` in the decoration of an empty
    text field) is captured as a `TextAspect`, because Compose has no public
    marker for it (see
    [Compose text fields](text_capture.md#compose-text-fields)).
    `ViewComposeTextFieldEquivalenceTest` checks that an `EditText` hint and
    an equivalent placeholder report the same content, style, and baselines.
    The diff pairs a `HintAspect` with such a `TextAspect` by their text (see
    [Diff](diff.md#text-of-any-kind)).
*   **Decide.** If the requested weight gives different values for the same
    drawn glyphs on the two sides, capture the font actually drawn instead,
    from `TextRunShaper` and `PositionedGlyphs.getFont` (API 31), on both
    sides.

## Capture refinements

### Place the expandable list indicator on padded and right-to-left lists

`ExpandableListIndicatorAdapter` declares the group indicator unobservable at
the indicator range measured from the list's left edge. `ExpandableListView`
also adds the list's left padding and mirrors the range in a right-to-left
layout, so on a padded or right-to-left list the declared region misses the
drawn indicator and may not pair with the migrated icon.

*   **What to do.** Add the left padding, mirror the range in a right-to-left
    layout, map the region through the list's own transform rather than the
    row's, and test both cases.

### Multiply the alpha layers inside a Compose text field

`ComposeTextCapture` reports the opacity of a text field's text as the field
node's opacity. A partial alpha layer between the field and the node that
paints the text (a decorator that wraps the text in `Modifier.alpha(0.38f)`)
is ignored: the text reports 1.0, which differs from an equivalent `EditText`
at 0.38, and a migration that drops such an alpha is not reported.

*   **What to do.** Multiply the layer alphas from the field down to the node
    that paints the text, or declare the opacity unobservable when one of them
    cannot be read.

### Stream the traces when merging shards

`CaptureFiles.mergeShards` and `CaptureFiles.merge` build the merged
`traces.json` as one JSON value in memory (`merge` also reads every shard
first), and `ParallelExplore.writePart` builds each part the same way, while
`CaptureFiles.writeTraces` already writes one trace at a time. A long sharded
suite can exhaust the test heap while it merges.

*   **What to do.** Read each shard's traces one at a time and write them
    through the streaming writer.

## Diff and probe refinements

### Close the gaps of the probe

`TextProbe` captures each screen twice: state A as the screen is found, and
state B with the emptiness of every editable text field flipped (setting a
probe text into empty fields and clearing non-empty ones; see
[The text probe](text_capture.md#the-text-probe)).

*   **Fields that cannot be focused by touch.** The selection rules miss that
    a user cannot type into a Compose field under
    `focusProperties { canFocus = false }`, nor into a View with
    `focusableInTouchMode=false` or under `descendantFocusability=blocks`:
    both expose the actions and flags the rules read, so these fields are
    probed on both sides. The gap is symmetric for these idioms, but an idiom
    on one side and a typeable field on the other gives a false difference in
    state B. Fix only when an evaluation task needs it: tapping the field's
    center and checking that it gets focus separated the typeable fields in
    the experiment, on both toolkits, but it changes focus and needs a check
    that clearing the focus restores state A. Never use `ACTION_FOCUS`: it
    leaves touch mode for the whole process.
*   **`TYPE_NULL` with a key listener.** A hardware keyboard can still type
    into such a View, but the probe skips it.
*   **Restoring.** Whether a non-empty Compose secure field can be restored
    from `SemanticsProperties.EditableText`, and whether spans and the
    selection come back, is checked only through `ProbedState.restored`.

### Report a shift shared by many aspects as one difference

When one element changes size, everything laid out after it moves by the same
offset, and each moved aspect fails on its own (see
[Material capture](material_capture.md#decisions), D4). This is correct, but a
report of many unrelated failures hides the one cause.

*   **What to do.** Keep the verdict per aspect, with no allowance for a shared
    shift. In the report, group the failing aspects whose position differs by
    the same offset (within the tolerance) and that follow one another in
    layout order, and name the first aspect whose size differs as the likely
    cause.
*   **What to check.** A screen where one text above a column of fields is 10
    dp taller: every field fails, and the report shows one group with the text
    as its cause.

### Validate the list entry crossing check

A `list entry` crossing is report-only (see
[Diff](diff.md#lists-and-their-entries)): the entries of a list without
declared items are its child nodes, paired one to one by position, and a lazy
item that emits several root nodes, a header, or a divider splits one entry
into several.

*   **When.** Before entry crossings decide the verdict.
*   **How.** Run equivalent lists with multi-root lazy items, headers, sticky
    headers, and dividers against single-holder View items, and mutants that
    move content between rows. Compare a one-to-one entry map with a check
    that accepts a split (one legacy entry to several migrated entries, or
    several to one) and rejects mixing (entries that share content with
    several entries on both sides, a bipartite N:M check), and decide from the
    false reports and missed mutants.

### Group content beyond the collection contract

Lists, their entries, navigation bars, tab rows, and radio groups are grouped
by the accessibility collection contract (see
[Diff](diff.md#lists-and-their-entries)). Nothing else is.

*   **Scroll containers.** A `ScrollView` or a `Column` with `verticalScroll`
    holds content that scrolls together, but declares no collection; whether
    a text moved into or out of it can be checked needs a contract that both
    toolkits give (for example the scroll action of the node), and an
    experiment.
*   **Other boundaries.** Groups like a `RadioGroup` that are not collections
    on one toolkit, cards, and dialogs drawn inline are not grouped.
*   **Toggles and affordances.** Toggle states are paired by position from
    their own experiment and affordances are report-only; neither is checked
    for crossing a list or an entry.
*   **The group scope check** of [overview.md step 5] for groups without the
    contract is still to be designed.

### Run the text field label scenes at other densities

Positions are captured in pixels and compared within the position tolerance
(2 px or 1 dp, see [Tolerances](diff.md#tolerances)), and the equivalence and
end-to-end tests run at mdpi, xhdpi, and xxhdpi. The label scenes of
`TextFieldEndToEndTest` run at xhdpi only: they move the View label into place
with pixel offsets measured at xhdpi, which do not put it in place at other
densities.

*   **When.** Before a capture profile runs at a density other than xhdpi with
    `TextInputLayout` labels.
*   **How.** Compute the offsets from public values at each density, or measure
    them per density, and remove the xhdpi assumption from the label scenes.

### Measure the expanded TextInputLayout label's weight and slant from its ink

The capture reports the expanded label's font size and color, and declares
its weight and slant unobservable: the layout copies the field's typeface when
the field is added and does not follow a later change, which no public value
reveals (see
[Material capture](material_capture.md#style-of-the-expanded-label)). The
ink tells the weights apart. Comparing the label's ink mask with the label
drawn at the reported size, the pixels in one mask and not the other were 108
to 286 for the drawn typeface, against 213 to 935 for the other weight and 292
to 648 for the other slant (about 1.5 to 3 times as many). With the field set
to bold after it was added, the drawn regular label was 140 pixels off regular
and 253 off bold. With a letter spacing of 0.1 the reference text did not
reproduce the label's width (87 px against 85 px), and the other weight came
closer (231) than the drawn one (272), so letter spacing needs work first.

*   **When.** Before an evaluation task depends on the weight or slant of an
    expanded `TextInputLayout` label.
*   **How.** Measure the weight and slant from the ink, with a declared
    precision from a study at several densities, typefaces, and letter
    spacings; keep the declaration when the margin is too small.

### Keep a one-sided unverified finding outside the migration

`MigrationScope.split` moves every paired `UNVERIFIED` finding outside the
migrated roots into report-only, whichever side is unverified. A change that
makes a toolbar icon around the migrated screen draw nothing (observed on the
legacy side, unverified on the migrated side) is therefore not reported.

*   **What to do.** Relax a paired finding outside the roots only when its
    legacy aspect is unverified too.

## Screenshot overlays

### Draw the findings over the screenshots

The capture takes screenshots of every settled screen and
`equivalence_matcher --html` shows them side by side
([Screenshots](screenshots.md)), each taken only after `ScreenSettle.settle`
returned `true` (checked by `ScreenSettleTest`). The page does not yet mark the
nodes that a finding names (for example, matched, missing, unexpected, and
style-mismatched nodes in four colors).

*   **When.** When developers reviewing a migration need to find a finding on the
    screenshot rather than in the text of the diff.
*   **What to do.** Give each node of the page the bounds of the aspects that
    the findings of its step name, on each side, and draw them over the
    screenshot in the color of the finding's verdict, in screen pixels scaled to
    the image.

## Interaction trace refinements

### Capture intermediate states while typing into a search field

`UiAction.SetText` replaces the text of an editable field with the full string
and settles once after the step. A screen that updates its suggestions or its
validation state on each character as the user types is therefore checked only
at the final string, unless the trace lists one `SetText` step per prefix. The
[test kit guide](test_kit.md) does not yet say how to test live
search-as-you-type results either, which depend on deterministic data in the
test harness so that typing a query produces the same filtered list and the
same state facts on both toolkits.

*   **When.** When an evaluation task depends on intermediate states while
    typing character by character into a search or filter field, or when
    search-as-you-type seam guidance is added to the test kit guide.
*   **How.** Add an option or action that types a string one character (or one
    prefix) at a time, settling and capturing after each prefix, and compare
    the intermediate captures step by step. A debounced search also needs the
    wait primitive of
    [the debounce item](#decide-how-a-seam-lets-a-debounce-pass-on-both-sides).
*   **Document.** In [test_kit.md](test_kit.md), how to seed deterministic
    local items in `seed()`, type representative queries with `SetText`
    (including a query that narrows the list and a query with no results), and
    record the filtered result count or top item ids in `stateProbe()`
    alongside the screen capture.

### Decide whether held captures can decide on their content

`TraceDiff` diffs the screens held before `ACTION_UP` (`StepCapture.held`).
With `held = strict` (`--held strict`) they decide, which suits a regression
between two builds on the same toolkit
([Held screens may decide](regression_motion.md#held-screens-may-decide)).
Between two toolkits they stay report-only (`held = report`, the default;
[Diff](diff.md#interaction-traces)): equivalent idioms differ in the middle of
a gesture (an `ItemTouchHelper` row and a `SwipeToDismissBox` row are at
different offsets and show different backgrounds while the finger is down),
while their settled outcome matches. A migration that shows nothing while the
finger is down (no row moving, no background revealed) is therefore not
reported.

*   **When.** When a migration task depends on what a gesture shows while the
    finger is down.
*   **How.** Run idiomatic View and Compose pairs of swipe, drag, and pull
    gestures, and measure which held values agree on every equivalent pair
    while catching the mutants: for example the content present (the texts and
    images, without their positions), or whether anything moved at all. Let
    only those decide in a migration, and keep positions and offsets
    report-only.

### Check that the probe's screen and the trace's screen start the same

`TraceRunner` probes the initial screen on one screen from the harness's
factory and runs the steps on a second one, and assumes that both start the
same. A factory that does not build the same screen each time (a random order,
a clock read, state shared between instances) makes `TraceCapture.initial`
describe a screen that the steps do not start from. `VerifierCapture` also
captures the screen as it opens with `TraceRunner.run` and no actions, which
builds a second screen for steps that never run.

*   **When.** When a harness builds its screens from state that can change
    between two calls, or when the capture of a seam with many profiles is
    too slow.
*   **How.** Capture state A of the second screen before step 0 and compare it
    with the probe's state A; when they differ, mark the initial capture
    unverified. For the screen as it opens, let `TraceRunner` probe a screen
    without building the second one, or take the screen capture from the
    probe of the first trace.

### Match hints only from a field's own decoration

`TargetResolver` gives a Compose field the texts of every node inside it as
hints, so `UiTarget(hint = ...)` with the text of a trailing button or a
supporting text names the field. A View field has only its own hint and the
label of its `TextInputLayout`, so the same target names nothing there.

*   **When.** When a trace names a field by a text drawn inside the Compose
    field that is not its label, placeholder, or hint.
*   **How.** Take the hints of a Compose field from the nodes of its label and
    placeholder only, which needs a contract that tells them from the other
    nodes inside the field.

### Relax a timed transient together with its button and focus stop

`TimedTransients` relaxes a transient that disappears one step earlier on one
side only when nothing else changed in the steps between. It counts the
transient's own clickable affordance (the "Undo" button of a `Snackbar`), its
content description, and, under `--accessibility strict`, its focus stop as
other changes, and it relaxes only the screen findings, not the focus stops.
Such a transient is therefore still `UNMATCHED`.

*   **What to do.** Treat the affordances, content descriptions, focus stops,
    and test selectors of the transient's own nodes as part of the transient,
    and relax them with it.
*   **What to check.** A `Snackbar` with an "Undo" action that disappears one
    step earlier on one side is `MATCHED`, also under
    `--accessibility strict`; one that never shows is `UNMATCHED`.

### Relax the focus stop of a delayed onset

`DelayedOnsets` moves an enabled state that lands within 1 s on one side into
a report-only check, but leaves the `a11y enabled` check of the element's
focus stop (and the action checks it gates) as it is. Under
`--accessibility strict` such an onset is still `UNMATCHED`.

*   **What to do.** Relax the focus stop checks of the same element, on the
    screen and on the probed screen, under the same rules.

### Stop grading frames at a trace stop

Under `frames = strict`, `EquivalenceMatcher` adds a deciding motion check for
each step whose frames differ (`FrameDiff`), and skips only the steps from the
one that the migrated app did not run (`afterUnrunStep`). A trace that stopped
earlier (`TraceStop`: a legacy trace error, a lost migrated target, a scroll
on one side only) still has its frames graded at and after the stop, which
turns an unverified trace into an `UNMATCHED` one.

*   **What to do.** Also skip the steps at and after the trace's stop.

### Relax the migration gate where both sides left the migration

On a step where neither screen shows a migrated root (a trace that navigated
away from the migrated screen), the diff relaxes the findings outside the
migration (`migrationLeft`), but `MigrationGate` still judges the step: the
root has no bounds, `migrated root on screen` is `UNVERIFIED`, and the trace
can never be `MATCHED`.

*   **What to do.** Relax the step's gate when both sides left the migration,
    as the diff does, and test a root without bounds.

### Skip unverified steps when validating auto traces

`AutoTraceValidation` keeps an auto trace whose steps all ran as written,
even when a step could not be run as on a device
(`StepCapture.unverifiedReason`) or the legacy app threw in it
(`StepCapture.exception`), and `DepthCoverage` counts such steps as
exercised. The trace is written to `autotraces.json` and stops the diff with
a trace error later, and the coverage is overstated. `SuggestedTraceCheck`
already rejects these steps.

*   **What to do.** Apply the step checks of `SuggestedTraceCheck` in both.

### Probe gestures only where the screen allows them

`GestureProbes` leaves a swipe unprobed only when its target says
`scrollable = true`, so a scroll swipe written without it is probed with a
click and a long click at the center of the scroll container, on whatever row
is there. The set of gestures already compared is also shared by all input
cases, so a gesture compared under one `InputCase` is not probed under
another.

*   **What to do.** Resolve the swipe's target on the screen before the step
    and leave it unprobed when the node scrolls; key the set by input case and
    gesture.

## Seam lint refinements

### Count hints and labels as a seeded surface

`ReferenceLint.seededSurface` (rule
[R2](seam_lint.md#r2-non-vacuous-seed)) counts only texts and images inside
the migrated roots. An empty form or search bar whose only texts are hints or
collapsed `TextInputLayout` labels fails with "shows no text or image". It
also reports "only error texts" when images are shown next to them (an
offline illustration with a "No connection" banner).

*   **What to do.** Count hints and `TextContentAspect`s as texts, and report
    only error texts when no image is shown.

### Tell reads from writes in Room queries, and find `::Fact`

The persistence guard ([S4](seam_lint.md#s4-persistence-guard)) treats a
Room `@Query` as a write when, after an optional `WITH` clause, it reaches
`INSERT`, `UPDATE`, `DELETE`, or `REPLACE` (`SeamLint.WRITING_SQL`). The
`WITH` part matches up to any of these words, so a read-only
`WITH ... SELECT REPLACE(title, '_', ' ') ...` is reported as a write. Its
count of `Fact` constructions (`factSites`) sees only calls, so a
`stateProbe()` that builds its facts with `map(::Fact)` is reported as
emitting none.

*   **What to do.** Skip the `WITH` clause by its balanced parentheses and
    read the first keyword of the main statement; count callable references
    to `Fact` too.

## When an evaluation task needs it

### Read the virtual nodes of a View's accessibility provider

A View that adds virtual nodes with its own accessibility node provider
(`ExploreByTouchHelper`: the close icon of a Material `Chip`, the thumbs of a
`Slider`, calendar days) exposes their descriptions only there, and the capture
reads one node info per View, so a Compose counterpart's description is
unexpected (report-only; see
[Limitations](limitation.md#content-descriptions-do-not-decide-the-verdict)).

*   **When.** When a page with such a View needs its descriptions compared.
*   **How.** Find a public way to list the provider's virtual nodes and read
    their infos and bounds, without hidden API; check it on a `Chip` close icon
    against an `InputChip` trailing icon.

### Let content descriptions decide

With `--accessibility strict` the label of each TalkBack focus stop decides,
and a content description replaces a node's text in that label
([Accessibility](accessibility.md#rules-r1r16)). In the default mode
(`accessibility = off`) every content description finding
(`ContentDescriptionDiff`) is report-only (see
[Content descriptions](diff.md#content-descriptions)), so a migration that
drops or changes the description of an icon passes.

*   **When.** When captures of real screens are available to measure.
*   **How.** Measure on them how often paired descriptions differ only in
    wording a developer chose ("Back" for "Navigate up") and how often an
    unpaired content description comes from an equivalent screen (a repeated
    text, a widget label, joined child texts), and decide whether some
    description can decide with a rule that has no false report there.

### Order sub-windows above the window they are attached to

`ScreenWindows` lists the windows in the order they were added, which is the
z-order for the usual sequence (an activity, then a dialog, then a popup). The
window manager places a sub-window (a popup, a menu, a dropdown) right above
the window it is attached to, so a dialog shown while a popup of the activity
is open is above the popup on a device and below it in the capture.

*   **When.** When a trace opens a dialog from a page that keeps a popup open,
    or when the window index is used for more than the report.
*   **How.** Place each sub-window (type between `FIRST_SUB_WINDOW` and
    `LAST_SUB_WINDOW`) after the last window of the group its token names, and
    check with a scene that shows a popup and then a dialog.

### Capture windows below API 29

`WindowInspector.getGlobalWindowViews` exists from API 29, and the capture
reads no framework internals, so below it only the given View's window is
captured.

*   **When.** When an evaluation runs its Robolectric tests below API 29.
*   **How.** The windows of a test are also the dialogs it shows
    (`ShadowDialog.getShownDialogs`) and the popups it opens; a capture that
    is given them explicitly needs no registry. Decide then whether the
    capture takes a list of roots.

### Show a Spinner dropdown against a DropdownMenu

`PopupEndToEndTest` pairs a `PopupMenu` with a `DropdownMenu`; a `Spinner`
opens its dropdown only on a click, which the static capture tests do not
perform.

*   **When.** When an evaluation task uses a `Spinner`.
*   **How.** Click the spinner in the trace, settle, and check that its
    dropdown window (`TYPE_APPLICATION_SUB_PANEL`) pairs with the
    `DropdownMenu` the migrated page opens on the same click.

### Narrow what an unreliable probe leaves unverified

The diff compares the probed states (see [Diff](diff.md#probed-state)), but a
field that rejects its probe, or a screen that does not settle, leaves all of
state B unverified, and a different number of probed fields is one difference
for the whole screen.

*   **When.** When an evaluation task has a field that rejects the probe, or
    when a report must say which field differs.
*   **How.** Pair the probed fields of the two screens by their editable
    affordances, which the diff pairs by region, and leave unverified only the
    aspects that depend on a field that rejected its probe. The field's node
    and its descendants are not enough to find them, because a
    `TextInputLayout` label belongs to the field's parent.

### Clip rotated elements with their drawn shape

The View traversal clips with `View.getGlobalVisibleRect`, and the Compose
traversal clips with `boundsInWindow`, both of which return the axis-aligned
bounding box of a rotated area. With a rotation that is not a multiple of 90
degrees they report more than is drawn, and can report a node whose drawn shape
is entirely cut off (see
[Experiment: rotation](visibility_capture.md#experiment-rotation) and
[Experiment: offscreen layers in Compose][offscreen-layers-compose]). This is
not a limit of what can be observed: the drawn part of an element clipped by
rotated rectangles is a convex polygon, which can be computed exactly.

*   **When.** When an evaluation task has a rotated element or a rotated
    ancestor and a verdict depends on it: an element reported although it draws
    nothing, or two aspects not paired because the excess area lowers their
    overlap.
*   **How.** Map each clipping ancestor's rectangle to window coordinates and
    intersect the resulting convex polygons (for example Sutherland-Hodgman).
    Use the polygon only to decide whether anything is left; keep
    `visibleBounds` as its bounding box so that the aspect schema does not
    change.
*   **First, on Compose.** Run
    [Experiment: rotation](visibility_capture.md#experiment-rotation) on the
    Compose side too: `Modifier.rotate` (or `graphicsLayer`) on a clipping
    parent, on the child, and on both, with a child partly outside the clip,
    and a rotated child just outside a clipping parent's corner. Compare
    `boundsInWindow` with hardware pixels, and check whether the View and
    Compose sides report the same rectangle for equivalent screens.
*   **What to check.** On the View side, this replaces `getGlobalVisibleRect`
    with code of our own, reproducing its clipping rules (scroll offsets,
    `clipToPadding`, `clipChildren`, offscreen layers); on the Compose side, it
    replaces `boundsInWindow` clipping. `ViewTraversalRotationPixelTest` records
    the current results; the fix changes the corner cases to "not reported" and
    makes the reported area match the drawn pixels.

### Locate rotated, skewed, or mirrored text

Text that the `TextView` or an ancestor scales is located through the composed
View matrices (see
[Where scaled text is drawn](text_capture.md#where-scaled-text-is-drawn)). Text
that is rotated, skewed, or mirrored (a negative scale, which includes a
rotation by 180 degrees) is reported as unverified: its lines are no longer
horizontal, or run from right to left on screen, and `TextAspect` describes
only horizontal lines in an axis-aligned box.

*   **When.** When an evaluation task has such text and a verdict depends on
    it.
*   **How.** Decide first what the diff should compare for rotated text, for
    example the baselines as line segments in the window and the rotation
    angle. That changes the aspect schema, so it needs the same change on the
    Compose side. The View side can map the line ends and baselines through the
    same composed matrix that is used for scale.
*   **What to check.** Ink tests with rotations of 10, 90, and 180 degrees, a
    mirror, and a skew from a 3D rotation (`rotationX`), on the `TextView` and
    on an ancestor.

### Reuse large drawable captures across the captures of an interaction trace

Window-sized backgrounds dominate the cost of the image capture: a View screen
takes about 24 ms and a Compose screen 15 ms at xhdpi, 55 and 33 ms at xxhdpi,
most of it drawing the background drawable into a bitmap for its fingerprint.
A trace of 40 captures then spends seconds on backgrounds that did not change.

*   **When.** When a trace is captured step by step and its captures take too
    long. Measure on real traces first; this is low priority until then.
*   **How.** Within one trace, keep the ink box and fingerprint of a drawable
    object from the previous capture, and reuse them when the same drawable
    object is drawn again with the same bounds. A drawable whose state or
    level changed must be drawn again, so the cache must be keyed on what the
    capture reads (bounds, state, level, and alpha) and dropped when the
    drawable invalidates itself.

### Switch a check off explicitly

A negative tolerance is rejected; no value switches a check off. If a grader
needs to switch a check off, add an explicit boolean key whose checks become
`UNVERIFIED`, never `MATCHED`, so that the report shows them.

*   **When.** When an evaluation task needs a check switched off.

### Report the color of the collapsed TextInputLayout label

`TextContentAspect` reports no color for the collapsed label. Public getters
give it: the collapsed text color is resolved from the hint colors
(`getHintTextColor`, `getDefaultHintTextColor`) for the current state, with
the same exceptions as the expanded label (an error, a counter overflow, a
disabled field).

*   **When.** Low priority; when a verdict depends on the color of a collapsed
    label.

### Check the font size at other font scales

The font size is compared within `font_size_tolerance` (default 3 px or 8% of
the legacy size, see [Tolerances](diff.md#tolerances)). Above a font scale of
1.0 on API 34 the platform scales fonts non-linearly (`FontScaleConverter`), and
Compose has its own converter, so equivalent text may differ in size; check
whether any difference exceeds that tolerance.

*   **When.** Before a project's captures use a font scale other than 1.0.
*   **How.** Run the View-Compose text equivalence tests at font scales 1.3
    and 2.0 (`RuntimeEnvironment.setFontScale`), measure the differences of
    size and baseline against the ink, and decide the tolerance from the data.

## When the oracle is given to a coding agent

### Declare known toolkit differences per verified project

Some differences come from the default widgets of the two toolkits, not from
the migration: for example, the default outlined `TextInputLayout` draws its
expanded label 3 dp higher than `OutlinedTextField`. A project could declare
such accepted differences in its own diff configuration.

*   **What to do.** Read the declarations from a properties file, or from a
    property that the test class extending the verifier's diff test
    overrides. An accepted difference must be a distinct state that the
    report shows, never a silent `MATCHED`. As with the tolerances (see the
    [README](../README.md#using-it-in-a-coding-agent-loop)), a grader reads
    the declarations from its own configuration, never from the migrated
    repository.
*   **Prerequisite.** Done: the position tolerance is 2 px or 1 dp (see
    [Tolerances](diff.md#tolerances)).
*   **What to check.** A screen with the outlined label pair: without the
    declaration it fails, and with it the report shows the label as an
    accepted difference.

## When network side effects must decide

### Decide whether network connections can decide

The `connections` check of a step is report-only
([Diff](diff.md#interaction-traces)): a connection that an app makes from its
own threads after the step's facts were collected moves to a later step, or to
no step, in one capture and not in the other.

*   **When.** When a migration can drop or add a request without any other
    difference that the diff decides on.
*   **How.** Capture apps that connect from their threads several times each,
    legacy against legacy and legacy against an equivalent migration, and count
    the steps whose sets differ. Let the check decide only with no difference
    in those runs, or compare the union over a whole trace, which no timing
    within the trace can move.

### Capture the requests, not only their destinations

Low priority. The test kit records only where a connection was going
(`host:port`). A migration that sends another method, path, query, or body to
the same host is not reported.

*   **When.** When a migration changes what a screen requests and nothing on
    the screen shows it.
*   **How.** Answer the requests with a local server instead of refusing them,
    record the method, the path, the query, and the body, and normalize what
    differs between two equivalent apps (the order of query parameters, headers
    added by the client, times and random identifiers in a body). HTTPS needs
    a certificate that the app trusts in its tests.

## When the oracle is used beyond migrations

Proposals for teams that already ship Compose and want the oracle as a
regression test. Designs:
[regression_motion.md](regression_motion.md),
[device_backend.md](device_backend.md),
[seam_declarations.md](seam_declarations.md). Held screens and frame sampling in
regression mode (`held = strict`, `frames = strict`, `48 ms x 20`) are
implemented; see [Configuration](config.md) and
[regression_motion.md](regression_motion.md).

### Name the two sides of a regression

`equivalence_matcher` takes `--reference` and `--candidate` (`--legacy` and
`--migrated` remain aliases), and `--html-labels <left>,<right>` names the two
sides of the HTML page. The text report (`ReportText`) still names them
"legacy" and "migrated".

*   **When.** With the first regression-mode report.
*   **How.** Let `ReportText` take the same two labels as the HTML page.

### Seam declarations

*   **When.** Before declarations reach other teams.
*   **How.** Generalize `ExpandableListIndicatorAdapter` into
    `Declaration.image/text/drawable`, implement the pixel self-check, and
    measure the generic overlay fallback on `ListView` dividers and
    `RecyclerView` item decorations
    ([seam_declarations.md](seam_declarations.md)).

### A device capture backend

*   **When.** When a team asks for device fidelity.
*   **How.** Extract `CaptureBackend` without behavior change, prototype an
    instrumentation backend, add `ui_verification.backend`, and measure the
    Robolectric-versus-device differences
    ([device_backend.md](device_backend.md)).

### A JUnit rule for apps that forbid test superclasses

*   **When.** For apps whose test conformance rules forbid JUnit
    superclasses.
*   **How.** Such rules forbid JUnit superclasses, so
    `VerifierCaptureTest` cannot be extended there; tests call
    `VerifierCapture(composeRule)` directly today. Offer a `VerifierCaptureRule`
    that owns the compose rule and the defaults.

### Deterministic test-state restoration for interactive dev loops

Whenever an app restarts during development (after a rebuild or a Live Edit
restart), manually repopulating test data (for example, filling a Wikipedia
reading list), navigating to the target screen, and driving UI actions into the
test-ready state can take several minutes per iteration.

*   **When.** When the device capture backend
    ([device_backend.md](device_backend.md)) is available, or when an
    interactive dev loop (Live Edit, Android CLI) needs fast state restoration
    after app restarts.
*   **How.** Reuse `VerifierSeam`'s structure (`seed()`, `launchIntent()`,
    `UiTrace` with `UiTarget` selectors, and `AbstractState` hashes) as a saved
    *scenario* recipe:
    1.  **Authoring and repair (LLM, once):** an LLM writes a seed routine
        against the app's own DAO/repository APIs (or a network mock) and a
        `UiTrace` to reach the target state, and records an app-data snapshot
        (`/data/data/<pkg>`) plus the `AbstractState` hash after each step.
    2.  **Replay (deterministic, on every restart):** restore the data snapshot
        (re-running the seed routine only when the database schema changes),
        launch the intent, and replay the `UiTrace` with no LLM in the loop.
        Check each step's `AbstractState` hash; if a code edit changed the
        screen so a checkpoint mismatches, stop and report the diff (with
        optional LLM repair) instead of tapping the wrong target.
*   **What to check.** Replaying the same scenario 10 times on an emulator
    reaches the same `AbstractState` hash every time; setup on a realistic
    screen (such as Wikipedia reading lists) drops from minutes to seconds; the
    same scenario file runs under both the device backend and Robolectric as a
    regression test.

[material-inventory]: limitation.md#experiment-material-inventory
[offscreen-layers-compose]: visibility_capture.md#experiment-offscreen-layers-in-compose
[overview.md R1]: ../overview.md#r1-verify-every-hypothesis-with-a-test-not-with-knowledge
[overview.md R2]: ../overview.md#r2-give-up-any-dimension-that-cannot-reach-995-diff-accuracy
[overview.md R5]: ../overview.md#r5-the-compose-side-is-the-performance-budget
[overview.md R6]: ../overview.md#r6-support-a-library-by-measured-formulas-not-by-redrawing
[overview.md step 5]: ../overview.md#5-group-match-check-lists-entries-and-order
[small-icon-ink]: limitation.md#a-one-pixel-difference-of-a-small-icons-ink-box
