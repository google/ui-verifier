# Regression mode: gestures and motion

How the oracle could check what a screen shows while a gesture is held and
while an animation runs, when it compares two versions of the same screen
instead of a legacy View screen with its Compose migration.

Status (2026-10-26): frame sampling, its frame diff (`report` by default,
`strict` to decide), and deciding held screens (`strict`) are implemented (see
"Held screens may decide" and "What is implemented"). Motivation: teams that
already ship Compose want the oracle as a regression test for every change, and
say that motion is what they cannot test today.

## Why the migration check does not decide on these

A migration compares a View screen with a Compose screen. Two correct
implementations of the same screen differ in the middle of a gesture and in the
middle of an animation:

*   An `ItemTouchHelper` row and a `SwipeToDismissBox` row are at different
    offsets and show different backgrounds while the finger is down, while their
    settled outcome matches ([diff.md](diff.md), "Held screens").
*   The two toolkits take different virtual times for the same step (a View
    long press with a ripple takes longer than its Compose counterpart), so an
    animation is at a different point at the same time after the action
    ([diff.md](diff.md), "Timed transients").

Making a migration match there would force the Compose screen into
non-idiomatic code. So the held screen is diffed but report-only, and only
settled screens decide.

A regression compares two versions of the same screen in the same toolkit. The
reasons above disappear: the same components, the same gesture handling, and
the same virtual clock produce the same held screen and the same animation
frames. A difference there is a change of the app.

## Held screens may decide

`StepCapture.held` (the screen captured before `ACTION_UP` of a swipe or drag)
is captured and diffed. Implemented: a diff setting lets it decide.

*   `DiffConfig.held`: `report` (default, or `off`) or `strict`, read like
    `accessibility` (`ui.verifier.held`, or `equivalence_matcher --held`).
    `strict` adds a `held screen` step check for each of behavior and component
    whose held findings do not match, and an unverified one when only one side
    held the gesture; style findings stay report-only as on settled screens.
*   Use `strict` for a regression (the same toolkit on both sides), `report`
    for a migration. The configuration lines of the report name the setting,
    and when a strict channel (`held`, `frames`, `accessibility`, or
    `test_selectors`) compared 0 items in the run, the compact summary prints a
    `note:` line naming the vacuous channel (for example
    `note: held (strict) compared 0 held screens`).
*   No capture change.

This supersedes the TODO item "Decide whether held captures can decide on their
content" for regressions; that item stays open for migrations.

For a regression of a Compose screen, also capture both sides with
`ui_verification.comparison = compose-to-compose`: the affordances and content
descriptions then decide on every screen, step, held screen, and frame, since
the same components are on both sides
([diff.md: Compose-to-Compose comparisons][compose-to-compose]).

## Frames while a step settles

`ScreenSettle.settleBounded` already draws every window of the screen on every
frame until the screen has not changed for `STABLE_FRAMES` frames (512 ms), and
stops after a bound, so an endless animation cannot hang a capture. Sampling
captures some of those frames.

### Capture

*   Settings: `ui_verification.frames.interval_ms` (default 48) and
    `ui_verification.frames.max` (default 20, about one second), off unless
    `ui_verification.frames=true`. A seam may set them per screen.
*   Start: the clock of the action's dispatch (`ACTION_UP` for a touch, the
    commit for a text input), so frame `i` is at `start + i * interval` on both
    sides. Under the same toolkit the virtual clock makes this reproducible.
*   Frames are captured only for a step whose screen changed after the action;
    a step whose first settle pass already finds nothing to do records none.
    Otherwise the capture grows by steps x profiles x frames.
*   Sampling stops at the cap or when the screen settles, whichever comes first.
    An endless animation (a spinner, a pulsing badge) is therefore captured for
    `max` frames and then settles by the existing bound, as today.
*   Each frame is a `ScreenCapture` of the windows (the same aspects as a
    settled screen) stored in `StepCapture.frames` with its clock offset. The
    frames of a step are written to `traces.json` like `held`.

Why not 200 ms x 20 as the default: most Material motion lasts 150–300 ms, so a
200 ms interval sees one or two frames of it. Frame-by-frame golden tests of
app animations commonly step by 50 ms.

### Diff

*   Same toolkit (regression): frame `i` against frame `i`, with the screen diff
    of settled screens (`Diff.diff`), on bounds, alpha, text, images, and
    visibility. A frame on one side only (one side settled earlier) is a
    finding: the animation got shorter or longer. Decides like `held` under a
    `DiffConfig.frames` setting (`report` default, `strict` for regressions, or
    `off`).
*   Different toolkits (migration): frame-by-frame never decides. Only
    invariants that hold for any correct implementation may be checked, each
    report-only until measured on idiomatic pairs: a node that exists before and
    after the step does not move against its final direction and back (no jump),
    a fading node's alpha is monotone, two nodes that do not overlap before and
    after do not overlap in between. Example: a chat screen's hand-written
    animation test that checks that the previous message does not jump down
    when a new one is sent checks the first of these.
*   Reports name the frame by its offset (`+150 ms`) so that a person or an
    agent can act on it: "at +100 ms 'test message' moved down from y=420 to
    y=468, then back to y=420 at +150 ms".

### What it cannot see

Two kinds of motion stay outside it for good, as background, border, and
custom `onDraw` do: a fade of what a graphics layer draws other than texts and
images, and a ripple or another RenderThread animation. They change only
pixels; screenshot tests at fixed frames check them (see
[Limitations: Motion that frames cannot show][motion-limits]). A fade of texts
and images through a graphics layer is seen as their opacity in each frame
where the layer's alpha can be read: through `Modifier.alpha` or
`Modifier.graphicsLayer(alpha = ...)` on every Compose version, and through the
block form `Modifier.graphicsLayer { alpha = ... }` (as `AnimatedVisibility`
fades) or a layer a parent places with on Compose 1.13 and later
([Text capture: Opacity](text_capture.md#opacity)).
Compose animations and `ValueAnimator`-based View animations are driven by the
clock and are seen. Other limits:

*   Motion inside a gesture is sampled at the moves the trace runner sends
    (a move just past the touch slop, then 12 moves of 16 ms for a swipe or
    drag, 20 for a fling), not at a real finger's rate.
*   It checks motion; it does not make motion easier to build. An app whose
    components cannot be animated across each other needs a different
    structure, which this does not provide.

## What is implemented

A first version of the frame sampling, enough to show it on a real screen:

*   **Capture.** `CaptureExtras.frames = FrameSampling(intervalMs, max)`, or
    `-Dui_verification.frames=true` with `ui_verification.frames.interval_ms`
    and `ui_verification.frames.max`. Defaults: 48 ms (every third frame of
    16 ms) and 20 frames. Right after the action, `TraceRunner` moves the clock
    frame by frame as the settle does (drawing the windows that ask for a draw,
    idling with the seam's `awaitIdle`), captures the screen at the first frame
    at or after each interval, and stops when nothing is pending (no frame
    requested, no composition with work pending, no window asking for a layout
    or a draw) or at the cap; then the step settles as before. A step that
    leaves nothing pending right after its action records no frame, and the
    frames at the end that already show the settled screen are dropped: the
    screen had stopped moving, and only something that draws nothing new (the
    ripple of a click, the blink of a text cursor) kept a frame pending. So the
    frames are the motion, whatever phase those timers had. A step left with a
    single frame changed at once, with no motion, and keeps none. Frames go to
    `StepCapture.frames` (`traces.json`), with their screenshots
    (`screenshots/<trace>/<step>_fNN.png`) when screenshots are on.
*   **Gestures.** A swipe or drag also records frames while the finger moves
    (`StepCapture.gestureFrames`, screenshots `<step>_gNN.png`): after each
    moving `ACTION_MOVE` (16 ms apart), at each interval of the clock since
    `ACTION_DOWN`, the screen is laid out without moving the clock, as for the
    held capture, and captured. `FrameDiff` reports them as `step <n>
    gesture`; the HTML page shows them as a film strip of their own.
*   **Opening.** The screen on which a trace's steps run is sampled the same
    way from its launch until it first settles (`TraceCapture.initialFrames`),
    so an entry transition is checked too; `FrameDiff` reports it as the
    trace's `opening`, and the HTML page shows it on the root of the tree.
    Frames start once the window is attached (its first traversal).
*   **Diff.** `FrameDiff` compares frame `i` with frame `i` of the same step
    (`Diff.diff`, style included) and a frame on one side only.
    `equivalence_matcher` prints it after the report as "motion (report-only)",
    with the first differing frame by its offset and its concrete differing
    aspects and numeric deltas (`at +48 ms: 'PANEL' left: 200.0 -> 150.0 (-50)`),
    naming non-text nodes by their content description when present; `--html`
    shows each step's frames as a film strip, both sides one above the other,
    with the differing frames outlined.
*   **Trajectories.** Within each side, unique texts are tracked across frames
    by their text (so list reorders stay continuous), while repeated texts and
    all non-text aspects are tracked by their stable `(aspectKind, nodeId,
    occurrenceOnNode)` identity so removing a sibling or changing a node's
    `contentDescription` mid-animation never teleports or fragments a
    trajectory. Across sides, tracks pair first by identical tracking key and
    then by `(aspectKind, displayLabel)` for remaining unpaired tracks
    (supporting migrations and Compose refactors that wrap a node in an extra
    container). `FrameDiff.trajectories` gives each element's x, y, size,
    opacity (of a text, image, or drawable), and semantics progress
    (`SemanticsAspect.progress`) in every frame on both sides. The text report
    says how a changed element moved on each side ("'Images': x 540->54 over
    frames 0..5; now x 180->54 over frames 0..3"), followed by the first
    differing frame's concrete differences, and the HTML page shows a table of
    the positions per frame with the differing cells marked.
*   **Faults.** `FrameDiff.invariantFaults` reports, for each element, a motion
    fault that one side has and the other does not: moving back against its
    direction along x or y (by more than 1 px in a migration, or by any pixel
    — 0 px slack — in a Compose-to-Compose comparison, so a 1 px backward jump
    is caught), reversing direction in semantics `progress` (catching sub-pixel
    slider overshoots), or disappearing and coming back (a flicker). They hold
    for any correct implementation, so they apply to migrations too, where
    frames are never the same one by one. A spring that overshoots also
    reverses, so a reversal is reported only when the other side does not have
    it. Report-only; the text report prints them as `fault:` and the HTML page
    lists them.
*   **Deciding.** `DiffConfig.frames`: `report` (default), `strict`, or `off`
    (`ui.verifier.frames`, `equivalence_matcher --frames`). Under `strict`, each
    step whose motion changed is a component check `motion <profile> <trace>
    step <n>` that is UNMATCHED and includes the first differing frame's offset
    and differing aspects, so a regression check fails on a motion change with
    actionable details. Use it only when both sides are the same toolkit.
*   **Step start alignment.** `FrameSampling.stepPeriodMs` defaults to `0`
    (disabled, opt-in via `-Dui_verification.frames.step_period_ms=<ms>`):
    `ComposeTestRule`'s `MainTestClock` shares a single `TestCoroutineScheduler`
    between animation frames and `delay()` timers, so advancing the clock
    between steps would expire transient timers such as Material 3 `Snackbar`s
    (`Short` = 4 s, `Long` = 10 s), tooltips, and `DelayedOnsets` (`1000 ms`).
    Standard Compose animations (`rememberInfiniteTransition`,
    `CircularProgressIndicator`, `AnimatedVisibility`, and `LaunchedEffect`
    loops under `settleDurationMs`) anchor to their own start frame or advance
    equal virtual time on both sides, so they do not drift when alignment is
    disabled. For screens whose animations read absolute virtual clock time
    (`withFrameNanos` / `SystemClock.uptimeMillis`), opt in with
    `FrameSampling.DEFAULT_STEP_PERIOD_MS` (`15_000 ms`, comfortably above the
    ~11.5 s maximum of touch/gesture + default frame sampling + 9.6 s bounded
    settle so settling steps do not split across a slot boundary).

*   **Scaled text & 2D-rotated drawables/images.** `ComposeTextCapture`
    supports uniform positive screen scaling (`scaleX == scaleY > 0` without
    rotation or skew), scaling bounds, baselines, and font sizes so
    `graphicsLayer { scaleX = s; scaleY = s }` animations verify cleanly instead
    of reporting false `UNVERIFIED` on intermediate frames. In Compose-to-Compose
    mode, `ComposeImageCapture.transformedAspect` rasterizes non-90°-rotated 2D
    affine drawables and images (`graphicsLayer { rotationZ = angle }`) into
    their window-space bounding box via `android.graphics.Matrix`, so smooth
    rotation animations match identically and catch angle/duration/color
    mutants. Non-uniform text scaling, rotated text, and 3D perspective
    transforms remain `UNVERIFIED`.
*   **Mid-flight interruption & retargeting (`UiAction.Interrupt`).** A trace
    step wrapped in `UiAction.Interrupt(afterMs, action)` dispatches `action`
    exactly `afterMs` milliseconds after the preceding step (or after launch for
    step 0) without waiting for the preceding animation to settle, skipping
    `alignStepStart` and double-tap `touchWait` so both sides interrupt and
    retarget at the exact same virtual timestamp (`TraceRunner.advanceForInterrupt`).

Tests: `MotionEndToEndTest` (a Compose slide and fade, a View `ValueAnimator`,
a step that moves nothing, an endless View animation, a rerun, a motion-only
change) and `AnimationCornerCaseExperimentTest` (22 R1 corner-case tests
covering under-damped `spring`, `AnimatedContent`, `Crossfade`,
`animateContentSize`, `updateTransition` with `animateDp` + `animateColor`,
`SeekableTransitionState`, `LazyColumn` + `animateItem`, `repeatable`, `snap`,
`HorizontalPager`, `SwipeToDismissBox`, `Canvas` `drawArc`, `graphicsLayer`
scale/rotationZ/3D rotationX, repeated/dynamic `FrameDiff` identity, mixed
finite + continuous animations, `LookaheadScope` + `animateBounds`, and
`UiAction.Interrupt` mid-flight retargeting).

Demo: a Compose search screen whose results slide out sideways when the user
goes back. Changing how far the results slide (from 0.75 to 0.25 of the
screen's width) leaves every settled screen the same (MATCHED, no style
finding) and changes the frames of the steps that slide the results out: first
difference at +48 ms, and the motion ends two frames earlier. A rerun of the
unchanged screen gives the same frames.

Known limits of this version:

*   The capture of a frame runs the same capture as a settled screen, which
    queries accessibility and may ask for a layout. Both sides of a regression
    get the same, so the comparison holds, but a frame is not exactly what a
    device shows between two vsyncs.
*   Ripples, and fades through a graphics layer of anything but texts and
    images (or of those too before Compose 1.13, when the layer is configured
    by a block or placed by a parent), are not seen (see "What it cannot
    see"). Endless View animators run, and the sampling stops at the
    cap.
*   An infinite Compose animation runs only until the screen settles (see
    "Infinite animations"), so it moves in the frames of the step it starts in
    (or of the opening), not in the frames of later steps.
*   Frames of steps that the gesture fallback replays or replaces are not
    sampled while they settle; a replacing swipe or drag still records the
    frames of its gesture.
*   The faults are checked on the frames sampled every 48 ms; a jump shorter
    than that can fall between two frames.

## Infinite animations

A Compose test rule cancels infinite animations (`rememberInfiniteTransition`,
an indeterminate progress indicator, or a `withInfiniteAnimationFrameNanos`
loop) at their next frame while its clock may advance by itself
(`mainClock.autoAdvance`), and lets them run while it may not. The capture
moves the clock itself and never waits on the rule, so with frame sampling
(`FrameSampling.infiniteAnimations`, on by default;
`-Dui_verification.frames.infinite=false` turns it off) the runner turns
`autoAdvance` off from the launch of the screen on which the steps run and from
each step's action, and back on when the screen settles
(`TraceClock.runInfiniteAnimations`):

*   **Frames.** The animation moves on the virtual clock, and the sampling
    records it until its cap (20 frames, about a second), as for an endless
    View animator. The clock is the same on every run, so a regression check
    of the same screen gets the same frames; the trajectories show the
    animation going back and forth.
*   **Settle.** The rule then stops the animation at its next frame, so the
    settle ends as it did before, without a longer bound or an unsettled
    step, and the settled screen shows the animation where it stopped. An
    animation that stopped stays there until it is composed again: it moves in
    the frames of the step it starts in (or of the opening), not in those of
    later steps.
*   **Migrations.** A View and a Compose implementation of the same loop are at
    different points of it in a frame, so for a migration these frames stay
    report-only, as all frames do by default.
*   **Pixels only.** An animation that changes only pixels (the arc of a
    spinner, the brush of a shimmer) gives frames with the same capture, which
    the moving-part trimming drops; the screenshots of the frames still show
    it.

A Compose `Popup` (and so `DropdownMenu`) follows its anchor with an infinite
frame loop, so a step that leaves one open samples up to the cap although
nothing moves; those frames equal the settled screen and are dropped.

Tests: `MotionEndToEndTest`
(`infiniteComposeAnimationRunsWhileFramesAreSampledAndStopsToSettle`,
`infiniteComposeAnimationGivesTheSameFramesOnARerun`,
`infiniteComposeAnimationStaysStoppedWhenTurnedOff`).

## Continuous animations

Some screens run an app-driven infinite loop (for example
`LaunchedEffect { while (true) { animatable.animateTo(...) } }`) that does not
go through `InfiniteAnimationPolicy`. A Compose test rule does not cancel such
a loop, so `ScreenSettle.settleBounded` runs to its 600-frame bound and leaves
every step `UNVERIFIED: the screen did not settle after the action`.

In a Compose-to-Compose comparison (`ui_verification.comparison =
compose-to-compose`), both sides run on the same virtual clock, so an opt-in
fixed settle duration (`CaptureExtras.settleDurationMs`, or
`-Dui_verification.settle_duration_ms=<ms>`, also supported in
`ui.verifier.config`) advances the virtual clock by that many milliseconds in
16 ms frame steps and flushes layout and drawing at the resulting timestamp
without moving the clock further (`ScreenSettle.settleForDuration`). Both sides
are then captured and compared at the same virtual time rather than waiting for
every animation to stop. The option is rejected unless
`comparison = compose-to-compose`: two different toolkits do not stay in lock
step on the virtual clock.

Tests: `MotionEndToEndTest`
(`continuousAnimatableLoop_capturesAtEqualVirtualTimeInComposeToCompose`).

## Animation verification taxonomy (target coverage)

Frame sampling, `FrameDiff`, and `settleDurationMs` are the initial prototype
for motion verification. To graduate animation equivalence to full corner-case
coverage (tracked in [TODO.md](TODO.md#graduate-animation-equivalence-from-prototype-to-full-corner-case-coverage)),
every animation mechanism below—drawn from the official Jetpack Compose
animation guides and real open-source apps (`ImageToolbox`, `Home Assistant`,
`Trail Sense`, `Wikipedia`)—needs explicit R1 verification tests (equivalent
pairs + mutants) and clearly documented observability boundaries.

### 1. High-level composable transitions

1.  **`AnimatedVisibility` — fade (`fadeIn` / `fadeOut`)**: alpha curve via
    block `graphicsLayer` (requires Compose 1.13+ `NodeCoordinator.alpha` for
    text/image/drawable opacity).
2.  **`AnimatedVisibility` — slide (`slideIn` / `slideOut`,
    `slideInHorizontally` / `slideInVertically`)**: bounds translation during
    enter/exit.
3.  **`AnimatedVisibility` — expand/shrink (`expandIn` / `shrinkOut`,
    `expandHorizontally` / `expandVertically`)**: animated clip envelope and
    layout size.
4.  **`AnimatedVisibility` — scale (`scaleIn` / `scaleOut` with
    `transformOrigin`)**: scaled bounds and pivot verification.
5.  **`AnimatedVisibility` with `MutableTransitionState`**: enter animation
    triggered on initial composition before any user action.
6.  **`Modifier.animateEnterExit`**: child-specific staggered enter/exit specs
    inside a shared `AnimatedVisibilityScope`.
7.  **`AnimatedContent`** (`ContentTransform`, `SizeTransform`, `slideIntoContainer`):
    simultaneous outgoing/incoming content swap and container size interpolation
    (389 uses in `ImageToolbox`).
8.  **`Crossfade`**: alpha cross-transition between mutually exclusive content
    trees (28 uses in `ImageToolbox`).

### 2. Value-based and state-driven animations

9.  **`animateFloatAsState`**: single-property float interpolation (alpha,
    rotation, progress, scale; 194 uses in `ImageToolbox`).
10. **`animateDpAsState`**: layout dimension, padding, elevation, corner radius,
    and offset animation (136 uses in `ImageToolbox`; `LocationTrackingView` in
    `Home Assistant`).
11. **`animateColorAsState`**: background, text color, icon tint, and container
    color transitions (170 uses in `ImageToolbox`).
12. **`animateIntAsState` / `animateIntOffsetAsState` / `animateIntSizeAsState`**:
    discrete integer and pixel-snapped geometry transitions.
13. **`animateOffsetAsState` / `animateSizeAsState` / `animateRectAsState`**:
    2D float geometry interpolation.
14. **`animateValueAsState` (custom `TwoWayConverter`)**: app-defined animated
    value types (e.g., `ImageToolbox`'s `animateFloatingRangeAsState`).
15. **`updateTransition` & `createChildTransition`**: multi-property
    synchronized state machines (8 uses in `ImageToolbox`).
16. **`SeekableTransitionState`**: programmatically or gesture-scrubbed
    transition progress (`seekTo`, `animateTo`).
17. **`rememberInfiniteTransition`**: continuous pulsing, rotation, and shimmer
    phase loops (`BlockInsecureScreen` in `Home Assistant`; 12 uses in
    `ImageToolbox`).
18. **Suspend `animate` / `animateDecay` (`androidx.compose.animation.core`)**:
    direct coroutine value animation outside state wrappers.

### 3. Low-level and coroutine-driven animations

19. **`Animatable.animateTo`**: imperative one-shot animation with velocity
    carry-over (72 uses in `ImageToolbox`; `BlockInsecureScreen` in
    `Home Assistant`).
20. **`Animatable.animateDecay`**: momentum/friction fling decay after touch
    release.
21. **Continuous `LaunchedEffect { while (true) { animatable.animateTo(...) } }`
    loops**: app-driven infinite loops bypassing `InfiniteAnimationPolicy`
    (verified with `settleDurationMs`).
22. **`TargetBasedAnimation`**: stateless manual `getValueFromNanos` evaluation.
23. **`DecayAnimation`**: stateless physics decay calculation.
24. **`withFrameNanos` / `withInfiniteAnimationFrameNanos` frame loops**:
    custom per-frame physics, particle, or clock-driven animations.

### 4. `AnimationSpec` and timing-curve variations

25. **`spring` (under-damped bounce / overshoot)**: must distinguish intentional
    spring overshoot from unintended backward-jump regressions in
    `FrameDiff.invariantFaults`.
26. **`tween` (duration, `delayMillis`, `Easing` / `CubicBezierEasing`)**:
    verifying timing curve and start-delay parity.
27. **`keyframes`**: multi-stop timestamped value curves with per-segment
    easing.
28. **`keyframesWithSpline`**: smooth 2D spline trajectories across waypoints.
29. **`repeatable`**: finite repeat count (`RepeatMode.Restart` / `Reverse`,
    `StartOffset`) that must settle after `N` cycles.
30. **`infiniteRepeatable`**: infinite `Restart` / `Reverse` loops with
    `StartOffset` phase shifts.
31. **`snap` (`delayMillis`)**: delayed instant state jump (zero intermediate
    frames before `delayMillis`, sudden jump at `delayMillis`).

### 5. Layout, list, and shared-element animations

32. **`Modifier.animateContentSize`**: automatic container bounds animation on
    child size change (112 uses in `ImageToolbox`; `LocationTrackingView` in
    `Home Assistant`).
33. **`LazyItemScope.animateItem`** (`fadeInSpec`, `placementSpec`,
    `fadeOutSpec`): item insertion, removal, and reordering in `LazyColumn`,
    `LazyRow`, and `LazyVerticalGrid` (69 uses in `ImageToolbox`; `SsidView` in
    `Home Assistant`).
34. **`LookaheadScope` + `Modifier.animateBounds`**: lookahead-driven layout
    repositioning and size morphing.
35. **`SharedTransitionLayout` + `Modifier.sharedElement`**: hero element
    position/size/clip morph across destinations or `AnimatedContent` states.
36. **`SharedTransitionLayout` + `Modifier.sharedBounds`**: container transform
    morphing bounds and crossfading content.
37. **`NavHost` screen transitions** (`enterTransition`, `exitTransition`,
    `popEnterTransition`, `popExitTransition`): full-screen route transitions.

### 6. Graphics-layer and draw-phase animations

38. **`Modifier.graphicsLayer { alpha = ... }`**: draw-phase fade without
    recomposition (e.g., `ImageToolbox`'s `PickFontFamilySheet`, `AlphaNoClip`).
39. **`Modifier.graphicsLayer { translationX/Y = ... }`**: draw-phase slide,
    parallax, or shake feedback (`ImageToolbox`'s `SwipeToReveal`, `ToastHost`).
40. **`Modifier.graphicsLayer { scaleX/Y = ...; transformOrigin = ... }`**:
    zoom/press-scale feedback.
41. **`Modifier.graphicsLayer { rotationZ = ... }`**: 2D rotation (compass dial
    in `Trail Sense`, refresh spinner in `Home Assistant`, image rotation handle
    in `ImageToolbox`; note rotated drawable observability).
42. **`Modifier.graphicsLayer { rotationX/Y = ...; cameraDistance = ... }`**:
    3D perspective flip/tilt.
43. **`Modifier.graphicsLayer { clip = true; shape = ... }`**: animated corner
    radius / shape clipping.
44. **Custom `Canvas` / `drawBehind` / `drawWithCache` / `drawWithContent`
    animations**: animated brushes, gradients, shimmers, wave/arc strokes, and
    custom controls (`ImageToolbox`'s `LiquidToggle`, `FluentSwitch`,
    `OneUISwitch`, `HyperOSSwitch`, `GradientEdge`, `AppBackground`).

### 7. Material 3 and Foundation component motion

45. **`ModalBottomSheet` / `BottomSheetScaffold`**: windowed sheet slide-in,
    partial-to-full expand, drag-dismiss, and scrim fade (216 uses in
    `ImageToolbox`; `HAModalBottomSheet` in `Home Assistant`).
46. **`SnackbarHost` / custom `ToastHost`**: enter/exit transition plus timed
    auto-dismiss (`Short` 4 s / `Long` 10 s).
47. **`CircularProgressIndicator` & `LinearProgressIndicator`**: determinate
    progress transitions and indeterminate continuous rotation/sweep (93 uses in
    `ImageToolbox`; `ManageControlsView`, `TagReaderScreen` in `Home Assistant`).
48. **`PullToRefreshBox` / `SwipeRefreshLayout`**: pull-distance indicator
    scaling/rotation, release snap, and active refresh spinner.
49. **`SwipeToDismissBox` / `SwipeToReveal` / `AnchoredDraggable`**:
    gesture-driven anchored drag, threshold crossing, and snap-back/dismiss
    settle.
50. **`HorizontalPager` / `VerticalPager`**: swipe drag, fling settle, and
    page-offset `graphicsLayer` transforms (`ImageToolbox`'s `ImagePager`,
    `ColorPager`; 14 uses).
51. **`TopAppBar` / `NestedScroll` collapsing headers**: scroll-coupled height,
    title scale, and container color interpolation (`TopAppBarScrollBehavior`).
52. **`Switch` / `Checkbox` / `RadioButton` / `Slider` state animations**: thumb
    translation, checkmark path draw, and track progress interpolation.
53. **`TextField` / `OutlinedTextField` & `IndicationNodeFactory` (`ripple`)**:
    floating label transition, focus indicator width/color, blinking cursor, and
    touch ripple feedback.

### 8. Vector, asset, interruption, and platform animations

54. **`AnimatedImageVector` / `rememberAnimatedVectorPainter`**: XML
    `AnimatedVectorDrawable` path morphing and trim-path animations inside
    Compose.
55. **Lottie / external vector animation frames**: third-party keyframe assets
    driven by Compose frame clocks or progress state.
56. **Mid-flight interruption and retargeting**: triggering a second action
    while a `spring` or `tween` is still in flight and verifying smooth velocity
    preservation without flicker or teleportation.
57. **Predictive Back (`PredictiveBackHandler`)**: gesture-scrubbed back
    preview scale/translation/corner-radius transitions.
58. **Hybrid legacy View animations**: `ValueAnimator`, `ObjectAnimator`,
    `ViewPropertyAnimator`, `TransitionManager`, and `RecyclerView.ItemAnimator`
    coexisting with Compose animations on mixed screens.

## TODO entries

Tracked in [TODO.md](TODO.md), "When the oracle is used beyond migrations".

[compose-to-compose]: diff.md#compose-to-compose-comparisons
[motion-limits]: limitation.md#motion-that-frames-cannot-show
