# Capture timing

When a capture is taken decides what it shows. Under Robolectric, the screen
that a user would see after an action is reached only by drawing it, and this
page says how the capture gets there and what it can rely on.

## The order of a capture

Every capture is preceded by the same two steps:

1.  **Action.** A tap, a text input, or any other change of the screen.
2.  **Settle.** `ScreenSettle.settle` brings the screen to the state it shows
    after the action. If it returns `false`, the screen is not captured.

Then `ScreenCapture.capture` reads the screen. Nothing reads the screen between
the action and the settle: no capture, no screenshot, and no accessibility
query. The screen is captured once per state.

## Why settle draws

Robolectric never runs a draw traversal, and Compose lays out a change that
does not resize its host only inside `dispatchDraw` of the host. Idling the main
looper runs recomposition and the frames of the Choreographer, but not that
layout, so a capture after an idle can show the old text or the old position.
`ScreenSettle` draws the root View of every window of the screen (the
activity's and any dialog or popup over it, see `ScreenWindows`) into a
full-size bitmap, idles, and repeats until no View of any window asks for a
layout or a draw. A dialog has a root View of its own: a change inside it marks
that root, not the activity's, so the activity's flags alone would report a
screen as settled while the dialog still has work pending
(`composeChangeInsideADialogIsCapturedAfterSettle`). The windows are listed
again on every pass, since a draw can show a new one.

The same cause delays the animations that Compose starts while it measures a
node: `Modifier.animateContentSize` and the placement animation of a
`LazyColumn` item (`Modifier.animateItem`). An experiment tapped such a scene
(300 ms animations), idled the looper without drawing (20 times
`idleFor(50 ms)`, then `idle()`), and drew the window once in software:

*   **`animateContentSize`, from 50 dp to 200 dp.** After idling, the box was
    not measured again. The first draw drew it 50 dp tall, its old size; a
    second draw, one second later, drew it 200 dp tall.
*   **A `LazyColumn` row moved down by an insertion.** After idling, the row
    was not placed again. The first draw drew it at its old position; a second
    draw drew it at the new one.
*   **`AnimatedVisibility`, `AnimatedContent` with a `SizeTransform`, and the
    label of a Material 3 text field.** The first draw drew the end.
*   **A `LayoutTransition` and a `ValueAnimator` on the height of a View.** The
    first draw drew the end.

However long the looper idles, an animation started by measuring does not
start, and the first draw after the action starts it and draws its first frame,
which is the screen before the action. A screenshot taken by drawing the window
after idling therefore shows an animation that has not run. Animations that a
`Transition` drives run on the frame clock during idling and are at their end,
and so are View animations, because Robolectric runs layout traversals while it
idles. With `ScreenSettle`, every scene above is captured at its end.

Under a `ComposeTestRule`, the clock moves only when the test advances it.
There the screen is laid out on every frame, and advancing a fixed 21 frames
(336 ms) ends a 300 ms tween, but not the default springs:
`animateContentSize()` was at 395 of 400 px and a `LazyColumn` row at 494 of
500 px; both ended at 432 ms. Both causes give screenshots of unfinished
animations.

## What settle guarantees

When `settle` returns `true`:

*   No View of any window of the screen asks for a layout, and either no View
    asks for a draw or, under `settleBounded`, every dirty window has drawn the
    same pixels for `STABLE_FRAMES` (32) frames in a row; the last draw ran
    after every change, so the capture reads the latest layout.
*   Every animation that the frame clock of the window runs, including those
    started by the draws of `settle`, has ended: the idle between the draws
    runs the frames, and Robolectric advances the clock by one frame (15 ms)
    each time a frame is requested. Settling after a 300 ms animation advanced
    the clock by 165 ms to 450 ms in two or three passes.
*   With `settleBounded`, every finite animation that a View runs in its own
    draw has ended, or its drawn pixels no longer change. See
    [Animations run by draws](#animations-run-by-draws).
*   No recomposer of a window has work pending, after the state changes made
    outside a composition were sent to it: a change that is not recomposed marks
    no View, so the flags alone would call a stale screen settled. Under
    Robolectric this happens when Compose's main thread dispatcher
    (`AndroidUiDispatcher.Main`, shared by the tests that run in one Robolectric
    sandbox) is stuck because an earlier test ended with a dispatch of it still
    in the main looper, which Robolectric drops; every later test in that
    sandbox then settles with `false`, and its probe and trace steps are
    unverified, instead of capturing stale screens.
*   Capturing again, or settling again, gives the same capture.

## What settle does not guarantee

*   **The idle must run the clock of the animations.** Under a
    `ComposeTestRule`, Compose animations run on the rule's clock, which
    `shadowOf(Looper.getMainLooper()).idle()` does not advance. With that idle,
    `settle` returned `true` with `animateContentSize` not started and its old
    size drawn, since a pending frame of the rule's clock does not mark any View
    dirty. Under a rule, pass `rule::waitForIdle`, which advances the clock
    until Compose is idle; with it the capture showed the end.
*   **An endless animation needs a bounded idle.** A View that asks for a
    draw every time it is drawn makes `settle` return `false`. An endless
    Compose animation on the frame clock (`rememberInfiniteTransition`, or an
    indeterminate Material 3 `CircularProgressIndicator`) never lets
    Robolectric's unbounded `idle()` return, because each frame requests the
    next one and Robolectric advances the clock for it. A Compose `Popup` (and
    so `DropdownMenu`) is such a case: it watches its anchor's position on
    every frame with `withInfiniteAnimationFrameNanos`, although nothing
    changes. Without a `ComposeTestRule`, settle with
    `ScreenSettle.settleBounded`, which cannot hang: each idle runs the frames
    one at a time, at most `MAX_IDLE_FRAMES` (60) of them, and a pass ends the
    settling when every window is settled and no frame is requested after its
    last idle, or when an idle watching the screen sees `STABLE_FRAMES` (32
    frames, 512 ms) in a row with no pending recomposition, no requested layout,
    and unchanged window pixels. Finite animations (`animateContentSize`,
    `animateItem`, `LayoutTransition`, the ripple of a pressed `PopupMenu` item)
    still run to their end across the idles and passes, also while their frames
    mark no View (`finiteAnimationLongerThanOnePassSettlesWithBoundedIdle`); an
    endless Compose animation or frame loop keeps recomposition work pending, so
    it is never taken as unchanged and gives `false` after at most 5 passes of
    two idles of 60 frames, 600 frames (`ScreenSettleTest`,
    `endlessAnimationDoesNotSettleWithBoundedIdleAndFiniteAnimationEnds`). Under
    Robolectric, pause `ShadowChoreographer` around the call and pass
    `idleFor(Duration.ZERO)`, `idleFor(ShadowChoreographer.getFrameDelay())`,
    and `ShadowChoreographer.getNextVsyncTimeNanos() > 0`. Under a
    `ComposeTestRule` the rule's clock skips infinite animations, and
    `rule::waitForIdle` returns (`PopupEndToEndTest`), so `settle` with it is
    bounded for them. With frame sampling, the trace runner lets them run from
    an action until the settle and stops them for the settle
    ([regression_motion.md](regression_motion.md#infinite-animations)).
    Robolectric runs an endless View `ValueAnimator` only once, so it ends.
*   **The trace runner always settles with a bounded idle.** A frame loop that
    is not an infinite animation (a `withFrameNanos` loop in an effect, a
    `LaunchedEffect { while (true) { animatable.animateTo(...) } }` loop, or a
    View that asks for a frame each time it is drawn) is never idle, so neither
    Robolectric's `idle()` nor the rule's `waitForIdle`, which waits until
    Compose is idle, returns normally. `TraceRunner` therefore settles each
    step, and the probe of the initial screen, with `settleBounded`, moving
    only its `TraceClock`: `idleAtCurrentTime`, then one 16 ms frame of
    `advance` at a time while a frame is pending. In a Compose-to-Compose
    regression capture (`ui_verification.comparison=compose-to-compose`), an
    opt-in fixed settle duration (`ui_verification.settle_duration_ms`,
    `ScreenSettle.settleForDuration`) advances the virtual clock by that fixed
    duration and flushes layout and drawing at the resulting timestamp so both
    sides are compared at equal virtual time instead of failing as unsettled
    ([regression_motion.md](regression_motion.md#continuous-animations)). A frame is pending when the
    harness says so (`ShadowChoreographer.getNextVsyncTimeNanos() > 0` with
    `ShadowChoreographer` paused for the whole test) or when a running Compose
    `Recomposer` has pending work (`Recomposer.runningRecomposers`,
    `hasPendingWork`, which includes an animation waiting for a frame). Under a
    `ComposeTestRule`, Compose frames come from the rule's clock, not from the
    `Choreographer`, so the second signal is what keeps an animation running
    to its end. A step settles within 5 passes, at most 600 frames (9.6 s of
    the clock). A step whose screen is still not settled is unverified ("the
    screen did not settle after the action"), and the run goes on to the next
    trace (`TraceEndToEndTest`, `endlessAnimation_isUnverified_andTheRunEnds`).
*   **A test must not end with Compose work pending.** Compose schedules its
    work on one dispatcher per thread, which outlives a Robolectric test. A
    test that ends right after a change (a dialog with Compose content
    dismissed without an idle) leaves a dispatch scheduled on a looper that
    Robolectric then clears, and the dispatcher waits for it forever: the
    recompositions of every later test in the class never run, and their
    captures show the old text. Idle after the last change of a test
    (`ScreenSettleTest`, `composeChangeInsideADialogIsCapturedAfterSettle`).
*   **Settling moves the clock.** Every frame that an animation requests
    advances the virtual clock, so callbacks that wait for a time can run while
    the screen settles. After an action that has ended (the finger is up), this
    is what a user would see after waiting. During a held gesture it changes the
    gesture; use `ScreenSettle.settleHeld` instead (see
    [Settling during a held gesture](#settling-during-a-held-gesture)).
*   **Pixel stability in `settleBounded`.** `settle` and `settleHeld` do not
    observe pixels; their drawing only runs pending work. In `settleBounded`,
    once an idle ends with a frame still requested, later idles watch the
    windows' software drawings and count the screen as settled if no composition
    has work pending, no window requests a layout, and every dirty window draws
    the same pixels for `STABLE_FRAMES` (32 frames, 512 ms) in a row. Hardware
    ripples and other RenderThread press indications are not drawn into the
    software bitmap, so they do not keep the pixels changing.

## Animations run by draws

Some animations of Views run in their own draws: each draw computes the state
from the clock and calls `invalidate()` until the time is up. The fade of the
scroll bars is one (`View.onDrawScrollBars`): the scroll bars of a
`RecyclerView` that an item animation or a scroll woke stay shown for 750 ms,
then fade for 250 ms, and every draw during the fade asks for the next one. On
a device, each frame draws the window, so the fade runs to its end.
Robolectric's frames lay the window out but do not draw it, and the drawing of
`settle` was its only draw: the fade moved one frame per pass.

This kept a screen of an app from settling after a tap on "Undo" in
a snackbar or on "Share" in a bottom sheet: the snackbar's animations moved the
clock past the start of the fade, and after the last of the 5 passes the
window's root was still dirty, with no frame requested, since the frame that
the last draw asked for had run. The Views reported dirty below the root were
the path to the list, plus `FrameLayout`s 0 pixels wide whose only children
were gone; those are never drawn, so their flags stay set, but their marks did
not reach the root
(`dirtyViewThatIsNeverDrawnDoesNotKeepTheScreenFromSettling`).
Drawing the windows after each frame settled all three traces that had failed.

So the idle of `settleBounded` draws, after each frame it runs, every window
whose root asks for a draw, as a device's frame does. The scroll bars then fade
in about 16 frames, and the screen settles without them
(`scrollBarFadeRunByDrawsSettlesWithBoundedIdle`; with one draw per pass, it
does not settle). A View that asks for a draw on every draw without changing its
pixels settles once `STABLE_FRAMES` frames draw the same pixels
(`screenThatAlwaysRedrawsTheSamePixelsSettlesWithBoundedIdle`), while an
animation whose drawn pixels keep changing gives `false` within the frame bound.
`settle` and `settleHeld` take an idle from the caller and do not draw between
its frames.

## Settling during a held gesture

A capture while a pointer is held down (in the middle of a swipe or a drag)
must lay out the held state without advancing `SystemClock.uptimeMillis()`.
Advancing the clock during a hold misfires long-press timers
(`ViewConfiguration.getLongPressTimeout`) or decays gesture velocity.

Under Robolectric (`LooperMode.PAUSED`), passing `idleFor(Duration.ZERO)` to
`ScreenSettle.settle` is not enough when a pressed `RippleDrawable` View or a
Material 3 Compose clickable (`RippleHostView`) is drawn:

*   When `ShadowChoreographer.isPaused()` is `false` (the default), every call
    to `scheduleVsync()` in `ShadowDisplayEventReceiver` synchronously advances
    `ShadowSystemClock` by 15 ms (`ShadowChoreographer.getFrameDelay()`) and
    posts `MSG_DO_FRAME` with zero delay.
*   Drawing a pressed `RippleDrawable` View in software starts its 469-frame
    press animation, so `idleFor(Duration.ZERO)` drains all 469 frames,
    advancing `SystemClock.uptimeMillis()` by 7,035 ms and firing
    `OnLongClickListener` during a 100 ms hold. Drawing a pressed Material 3
    Compose clickable starts 7 ripple frames (105 ms).

`ScreenSettle.settleHeld(root, idleAtCurrentTime)` settles the held screen at
the current timestamp:

1.  It records `startTime = SystemClock.uptimeMillis()`.
2.  On each pass (up to 5), it calls `idleAtCurrentTime()`, lays out every
    window whose root has a View layout pending, draws the root View of every
    window in software (running Compose `dispatchDraw` and `measureAndLayout`
    synchronously at `startTime`), and calls `idleAtCurrentTime()` again. The
    layout measures the root in its current window size with the spec that
    `ViewRootImpl` gives for the root's layout parameters, as the traversal of
    the next frame does on a device while the finger is still down; Robolectric
    runs a traversal only in a frame, which needs the clock to move. Without
    it, a `SwipeRefreshLayout` that pulls its spinner on its own touch events
    (over a Compose list, which it does not see through nested scrolling)
    requested a layout on every move, the held ones included
    (`View.bringToFront`), and the held screen never settled
    (`TracePullToRefreshEndToEndTest`).
3.  It stops early when no window requests a layout or a draw, or after 5
    passes if no window has `isLayoutRequested` (since a pressed drawable may
    stay dirty while its clock is paused), and returns `true` only if no window
    has `isLayoutRequested` and `SystemClock.uptimeMillis() == startTime`.
    When it returns `false`, the trace runner records no held screen and a
    report-only note (`StepCapture.heldNote`); held screens decide nothing.

Callers under Robolectric hold `ShadowChoreographer.setPaused(true)` around
`settleHeld` and pass `shadowOf(Looper.getMainLooper()).idleFor(Duration.ZERO)`
as `idleAtCurrentTime`. After releasing the gesture (`ACTION_UP`), advancing
one frame (`idleFor(ShadowChoreographer.getFrameDelay())`) flushes any vsync
scheduled while `ShadowChoreographer` was paused before running the post-release
`ScreenSettle.settle`.

## The accessibility query is not read-only

A capture reads the affordances of Compose nodes from the host's
`AccessibilityNodeProvider` ([Affordance capture](affordance_capture.md)). On
Compose versions that create `AndroidViewsHandler` on the first accessibility
query, that first query asks the host for a layout: right after the first
capture of a settled screen, the window's root View reports
`isLayoutRequested`, and the next idle or settle runs that layout along with
whatever the Compose tree changed by then. Newer Compose versions delay creating
`AndroidViewsHandler` until an `AndroidView` is attached, so the query asks for
nothing.

Either way, this cannot make a capture wrong:

*   **Within a capture.** Any requested layout waits for the next idle, so the
    drawn aspects of the capture are those of the screen before the query, and a
    capture taken again right away is the same, even of a stale screen.
    `ScreenCapture` still reads the affordances after every drawn aspect, so
    that a layout caused by the query could not reach the drawn aspects of the
    same capture.
*   **Across captures.** A capture is taken only after a settle, which draws and
    runs every pending layout whether the query asked for one or not, so the
    result of action, settle, and capture does not depend on an earlier query.

## App exceptions

An app that throws while a trace runs crashed: a device would stop it, and it
takes no more input. Under Robolectric, an exception of a task of the main
looper (a View's touch handler, layout, or draw, a posted runnable) reaches the
code that idled the looper, where `TraceRunner` catches it. Three kinds are
handed to an uncaught exception handler instead. A Compose test rule keeps the
first two until the end of the test, which then fails after every trace was
written, and the trace shows only the symptoms (for example a lazy grid keyed
by an object that a `Bundle` cannot hold throws `IllegalArgumentException` at
`SaveableStateHolder.kt:74` while it composes its items in measure). While a
trace runs, `AppExceptions` records them:

*   **The measure, layout, or draw of a Compose root** goes to the root's
    `RootForTest.UncaughtExceptionHandler`. Every Compose root created during
    the trace gets the recorder as its handler, through
    `ViewRootForTest.onViewCreatedCallback`.
*   **A coroutine of a composition** (`LaunchedEffect`,
    `rememberCoroutineScope`) goes to the coroutine exception handler of the
    rule's effect context. The rule passes it to
    `AppExceptions.coroutineHandler` when it is created with it
    (`createAndroidComposeRule(effectContext = AppExceptions.coroutineHandler)`,
    as `VerifierCaptureTest` does).
*   **Another thread** goes to the JVM's default uncaught exception handler,
    which is replaced during the trace, chained to the one before, and put
    back.

**The app's exceptions, not the verifier's.** Under Robolectric the app's code
runs on the runner's own stack, so an exception that reaches the runner is not
the app's because of where it is caught. Only the calls through which the
verifier hands control to the app run in `AppExceptions.app`: dispatching input
(touches, keys, an input method's focus, text, and actions, the window focus),
moving the clock and idling the looper (`TraceClock`, the seam's `awaitIdle`),
settling, laying out, and drawing the screen (the settle, the held settle,
screenshots), building a screen (the factory), and the text changes of
`TextProbe`. An exception of such a call reaches the runner wrapped in an
`AppExceptions.AppException`, and only those, with the ones the handlers above
record, are the app's. Any other exception is the verifier's own (resolving a
target, building a gesture, validating a `UiTarget`, capturing a screen): the
run fails with it as it was thrown, and it is never reported as an exception of
the app (an `UNMATCHED` migrated trace or a legacy trace error). Outside a
trace, `AppExceptions.app` passes exceptions through unchanged.

Each exception belongs to the step that ran when it was thrown or recorded
(`StepCapture.exception`), as one the step threw. One before step 0, while the
factory built a screen, while `TextProbe` set the fields, or while the screen
first settled, is the trace's `TraceCapture.openingException`: no step runs
(each is `NOT_RUN`), and the initial capture is what could be captured of the
probe screen, or empty. The diff reports both like a step's exception
([Diff: Interaction traces](diff.md#interaction-traces)). An exception while a
screen closes (the activity's pause, stop, or saved state, after the last step
or after the probe) is not attributed: it still fails the capture, as before,
including one that a handler recorded.

Limits:

*   **The rule's registry.** The rule registers its Compose roots only while
    `ViewRootForTest.onViewCreatedCallback` is its own, so the roots created
    during a trace are not registered: the rule's `onNode` and `waitForIdle`
    do not see them, and fail with "Test not setup properly" if called during
    a trace. The runner uses only the rule's `mainClock`, and a seam must not
    move a clock (`VerifierSeam.awaitIdle`).
*   **Another effect context.** A rule created without
    `AppExceptions.coroutineHandler` keeps the exceptions of coroutines of
    compositions until the end of the test, which fails as before: they are not
    attributed, but never lost.
*   **The app's code inside the verifier's.** An exception of the app's code
    that the verifier's own code calls outside those calls (a custom View's
    getter that a capture reads, a seam's state probe or side-effect source)
    fails the run as the verifier's.

`TraceAppExceptionEndToEndTest`: a View `GridView` of tab cards against a
Compose `LazyVerticalGrid` keyed by the tab's id is `MATCHED`; keyed by the tab
object it is `UNMATCHED` with the `IllegalArgumentException` named (opening);
so are an exception of the migrated factory, a grid that loses its saveable
keys on a click, an effect that throws, a dialog whose grid throws when it
opens, and a thread that dies on a click (at the step). An exception of the
legacy factory, alone or with one of the migrated app, is a trace error. The
rule finds its own composables again after a trace, and the default handler is
put back. A capture adapter that throws (a bug of the verifier, injected through
its extension point) fails the run with its own exception, while the screen
opens and during a step (the held capture of a swipe), instead of being
reported as the app's.

## Tests

`ScreenSettleTest`:

*   `composeChangeIsCapturedAfterSettle` and `viewChangeIsCapturedAfterSettle`:
    a change is captured after settling; for Compose, an idle looper is not
    enough, and the capture matches the hardware rendering.
*   `settledScreenIsCapturedTheSameEveryTime`: captures without a change, and
    with a settle between them, are equal.
*   `composeAnimationStartedByLayoutDoesNotRunWhileIdling`: the pitfall. After
    a tap and one second of idling, the first draw shows the box and the row as
    they were before the tap.
*   `composeAnimationStartedByLayoutIsCapturedAtItsEnd`: after a tap and a
    settle, the capture equals that of the same scene shown at its end, and the
    hardware rendering shows the end.
*   `viewAnimationStartedByLayoutIsCapturedAtItsEnd`: the View counterpart with
    a `LayoutTransition`, which also ends while idling.
*   `screenThatAlwaysRedrawsDoesNotSettle` and
    `dialogThatAlwaysRedrawsDoesNotSettle`: a screen, or a dialog over it,
    that always asks for a draw does not settle.
*   `composeChangeInsideADialogIsCapturedAfterSettle`: a Compose change inside
    a dialog marks the dialog's root only, not the activity's, and is captured
    after settling, matching the hardware rendering of the dialog's window.
*   `accessibilityQueryBeforeTheActionDoesNotChangeTheCapture`: the scene of
    the animation tests gives the same capture whether its host was queried
    before the tap or not.
*   `affordancesReadLastDoNotChangeTheDrawnAspects`: affordances read last do
    not change the drawn aspects; captures taken again right away are equal,
    also of a stale screen.
*   `viewHeldWithRippleSettlesWithoutMovingClockOrFiringLongClick` and
    `composeCombinedClickableHeldWithRippleSettlesWithoutMovingClock`:
    `settleHeld` with `ShadowChoreographer.setPaused(true)` and
    `idleFor(Duration.ZERO)` settles held View and Compose changes with 0 ms
    clock delta and 0 spurious long-clicks, and releasing fires the click.
*   `settleHeldReturnsFalseWhenIdleMovesTheClock`: `settleHeld` returns `false`
    when `idleAtCurrentTime` advances `SystemClock.uptimeMillis()`, including
    when a pressed `RippleDrawable` is settled with an unpaused
    `ShadowChoreographer`.
*   `endlessAnimationDoesNotSettleWithBoundedIdleAndFiniteAnimationEnds`:
    `settleBounded` still ends finite animations (`true`) and returns `false`
    within its frame bound for `rememberInfiniteTransition`, an indeterminate
    `CircularProgressIndicator`, and a frame loop that changes nothing.
*   `finiteAnimationLongerThanOnePassSettlesWithBoundedIdle`: `settleBounded`
    goes on past a pass whose windows are clean while a frame is still
    requested, and runs a 360-frame animation to its end (`true`).
*   `scrollBarFadeRunByDrawsSettlesWithBoundedIdle`: the fade of scroll bars,
    which runs in the View's own draws, ends within `settleBounded`, and the
    window is clean and drawn without the scroll bar.
*   `screenThatAlwaysRedrawsTheSamePixelsSettlesWithBoundedIdle`: a View that
    asks for a draw each time it is drawn but draws the same pixels settles
    within `settleBounded` (`STABLE_FRAMES`).
*   `dirtyViewThatIsNeverDrawnDoesNotKeepTheScreenFromSettling`: a View 0
    pixels wide stays dirty after its child is gone, and the screen settles.
