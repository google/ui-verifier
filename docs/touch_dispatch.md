# Touch dispatch for interaction traces

This document records how a trace step that touches the screen (`Click`,
`LongClick`, `Toggle`) is executed, why, and what the experiments behind the
decision measured. `Swipe` and `Drag` follow the same routing from their start
point. The code is in `ActionExecutor`, `TouchRouter`, `TouchSimulator`,
`WindowFocus`, and `LinkPoint.kt`; the trace model in `Trace.kt`; the tests in
`ActionExecutorTest`.

## Decision

A touch step is a **real touch at the target point**, delivered to the window a
device would deliver it to. The oracle never calls a click handler, a
semantics action, or a span directly, and never looks for another node to act
on.

1.  **Resolution.** The target is resolved on the screen (all windows). A target
    that resolves to no node, or to more than one node, is not executed (see
    [Unresolved targets](#unresolved-targets)).
2.  **Point.** The center of the resolved node, or its start or end edge for
    `Anchor.START` and `Anchor.END`. A target with a `link` uses the point of
    the link's characters (see [Links inside a text](#links-inside-a-text)).
    `Toggle` is a touch on the resolved node, like `Click`. A `Click` or
    `LongClick` with `fx` touches the list row that holds the target at the
    fraction `fx` of the row's width, at the target's vertical center: where a
    row drag from the same anchor (`DragOrigin.CONTAINER`) starts. Gesture
    probes use it ([Trace explorer][gesture-probes]).
3.  **Routing.** One rule over the windows of the screen, from the top window
    down:

    *   a window with `FLAG_NOT_TOUCHABLE` is skipped;
    *   the first window that contains the point gets the touch, in its own
        coordinates;
    *   a touch-modal window above it (neither `FLAG_NOT_TOUCH_MODAL` nor
        `FLAG_NOT_FOCUSABLE`) that does not contain the point gets it instead,
        at outside coordinates;
    *   a skipped window with `FLAG_WATCH_OUTSIDE_TOUCH` gets one
        `ACTION_OUTSIDE` first.

    Nothing else touches the screen: no corner taps, no taps at fixed outside
    points, no guess of what covers the target inside a window. Inline scrims
    and windowed dialogs follow the same rule, and the toolkit decides what the
    touch does.
4.  **Click.** `DOWN` and `UP` at the point, then the normal settle.
5.  **LongClick.** `DOWN`, then the clock advances in 16 ms frames past
    `ViewConfiguration.getLongPressTimeout()` plus one frame and 240 ms more
    (500 ms + 16 ms + 240 ms under Robolectric), then `UP`, at the same point
    and to the same window: a user lifts the finger once the long press has
    shown its result (see [Window focus](#window-focus)).
6.  **Window focus.** The top window that can take focus has the window
    focus, and it moves when windows appear or go away, during a touch and
    while the screen settles (see [Window focus](#window-focus)).
7.  **Swipe and Drag (gesture model).** `DOWN` at the start point, one `MOVE`
    one frame later just past the touch slop, `MOVE` events in 16 ms frames to
    the end point, then `UP` (see [Gesture shape](#gesture-shape)). The start is
    inside the target (or at a place of the list item that holds it, for a row
    swipe or drag from the row); the end stays on the screen, and when the
    screen's edge would cut a sweep short the start moves back inside that list
    item, never onto a neighbor. How the finger lets go depends on what the
    gesture is for:

    *   **Swipe to the start or end** (a row swipe: dismiss, reveal, page) is a
        **fling**: 20 frames at a constant speed (less the frames that the move
        past the slop passed), released at the last one with
        that velocity and no hold (`TouchSimulator.GestureRelease.FLING`). This
        is how users dismiss rows, and both toolkits act on the release
        velocity (`ItemTouchHelper`'s escape velocity, the velocity threshold
        of Compose's anchored dragging). Whether a slow drag that stops is far
        enough to dismiss is a framework-internal distance (half the
        RecyclerView's width for `ItemTouchHelper`, a fixed distance for
        Compose's `SwipeToDismissBox`) that no user sees: the verifier treats it
        as unobservable, not as behavior. The event timing is fixed, so the
        release velocity is the same for both apps. A fling has no held
        capture.
    *   **Swipe up or down** (a scroll) and **Drag** (a reorder) are **held**:
        12 frames of motion after the move past the slop, then 14 still frames
        (224 ms) that bring the velocity to zero, a held capture, and `UP`, so
        that the content ends where the finger stops and no fling momentum
        follows.
8.  **Delivery is recorded.** Each step records the window that got the touch,
    whether it was inside or outside, and the point
    (`ActionExecutionResult.delivery`, `StepCapture.delivery`), never only
    "target resolved".
9.  **A finger.** Every synthesized event is one finger on the touch screen
    (`TOOL_TYPE_FINGER`, `SOURCE_TOUCHSCREEN`), so each toolkit takes it as a
    touch (see [Finger touches](#finger-touches)).

Tapping behind an overlay is a `Click` on a target behind it: the routing rule
delivers it to the overlay as a real user's tap would.

## Why the oracle does not call handlers

A design that calls the handler of the target, or of its nearest ancestor that
has one (`performClick`, `performLongClick`, `AdapterView.performItemClick`,
`SemanticsActions.OnClick` and `OnLongClick`), looks simpler and needs no clock.
It was tried, with fallbacks for targets without a handler: a search for a
clickable node in the target's container, the first `ClickableSpan` of a text,
a guess of whether a scrim covers the target, and a tap at a corner of a modal
window. It fails in three ways that no fix removes, because each comes from
skipping the touch pipeline.

1.  **Handlers that only a touch reaches are skipped.** `performClick` does
    not run an `OnTouchListener`, a `GestureDetector`, or a
    `LinkMovementMethod`. A clickable View whose action is in a gesture
    detector does nothing on the View side while `detectTapGestures(onTap)`
    acts on the Compose side: a false report. A link in a `TextView` is never
    followed, so a migration that loses the link is not caught.
2.  **"Blocked" is not "delivered".** When an overlay covers the target, the
    handler design can only refuse the click. A device delivers the tap to the
    overlay, which may dismiss itself (`setCanceledOnTouchOutside`, a sheet's
    scrim, a popup menu). Outside-dismiss never happens, so a migration that
    drops it is not caught.
3.  **Fallbacks act on what the user did not touch.** A non-clickable label in
    a list row has no handler; the container search finds the first clickable
    node in the list and deletes row 0. With `LinearLayout` rows against a
    `LazyColumn`, the View side deleted row 2 and the Compose side row 0, while
    a real tap does nothing on both. A `Toggle` on the text of a
    `Row(toggleable)` in a `LazyColumn` toggled another row. A text with a
    `ClickableSpan` but without `LinkMovementMethod` fired the span, which a
    device never does. A Compose scrim that consumes touches with
    `pointerInput` exposes no semantics, so the semantic click went through it.

A real touch reproduces each of these as a device does, with one rule, and has
no fallbacks that can pick the wrong node.

## Experiments

Robolectric SDK 34, native graphics, 800 x 1600 px at xhdpi. Each scene builds
a fresh activity per side and per design, captures the settled screen before
and after the step, and counts the app's handler calls. A **false report** is
an equivalent pair whose handler counts differ or whose step adds unmatched
checks; a **missed mutant** is a non-equivalent pair that does not. A
**no-op side** did nothing where a device acts; a **wrong side** did something
other than a device.

Three designs ran on the same 81 rows (69 equivalent pairs, 12 mutants):

*   **Handler with fallbacks**: the handler design above, with the container,
    span, scrim, and corner fallbacks.
*   **Handler**: the handler design without the fallbacks, with a real tap only
    when no handler is found.
*   **Touch**: the decision above.

The columns count different things and do not add up. False reports are out of
the 69 equivalent pairs and missed mutants out of the 12 mutants. No-op and
wrong sides are out of the 162 sides (two per row), each checked against what a
device does, so a row can have a side counted there and also be a false report,
or neither when both sides are wrong in the same way.

| Design                 | False reports | Missed mutants | No-op sides | Wrong sides |
| :--------------------- | ------------: | -------------: | ----------: | ----------: |
| Handler with fallbacks | 9             | 2              | 2           | 14          |
| Handler                | 8             | 5              | 17          | 10          |
| Touch                  | 4             | 2              | 8           | 2           |

The four false reports and two missed mutants of the touch design have three
causes, each removed by a rule of this document:

| Cause                                   | Rows                               | Fix                                                       |
| :-------------------------------------- | :--------------------------------- | :-------------------------------------------------------- |
| Compose gesture timers on the wall clock | long press on `combinedClickable`, `detectTapGestures(onLongPress)` | [Compose gesture timers](#compose-gesture-timers) |
| Robolectric places dialogs at (0, 0)    | inline scrim vs dialog, dialog outside-dismiss | [Window placement](#window-placement)           |
| A center tap misses a link              | link at the end of a text          | [Links inside a text](#links-inside-a-text)               |

With window placement as on a device, the overlay scenes (12 equivalent pairs,
6 mutants) give:

| Design                 | False reports | Missed mutants | No-op sides | Wrong sides |
| :--------------------- | ------------: | -------------: | ----------: | ----------: |
| Handler with fallbacks | 2             | 2              | 0           | 4           |
| Handler                | 4             | 4              | 10          | 6           |
| Touch                  | 0             | 0              | 0           | 0           |

The touch design has no false report, missed mutant, no-op side, or wrong side
on these scenes.

Selected rows (equivalent pairs unless marked as a mutant):

| Scene                                                       | Handler with fallbacks | Handler        | Touch            |
| :---------------------------------------------------------- | :--------------------- | :------------- | :--------------- |
| Label in `LinearLayout` rows vs `LazyColumn`                | false report           | ok             | ok               |
| `Toggle` on a `CheckBox` row vs `Row(toggleable)` in a list | false report           | ok             | ok               |
| Clickable View with `GestureDetector` vs `onTap`            | false report           | false report   | ok               |
| `ClickableSpan` with `LinkMovementMethod` vs `LinkAnnotation` | ok                   | false report   | ok               |
| `ClickableSpan` without `LinkMovementMethod` vs plain text  | false report           | ok             | ok               |
| View scrim that dismisses on touch vs Compose `Dialog`      | false report           | false report   | ok               |
| Mutant: Compose scrim without a handler                     | missed                 | missed         | caught           |
| Mutant: dialog cancelable outside vs not                    | caught                 | missed         | caught           |
| `PopupMenu` vs `DropdownMenu`, tap behind                   | false report (dismissed twice) | ok     | ok               |
| 33 common affordance pairs (buttons, rows, chips, toolbars, tabs, fields) | ok      | 2 false reports | 1 false report (long press, fixed by the clock rule) |

## Compose gesture timers

`combinedClickable` waits for a long press and a double tap with `delay`, and
`detectTapGestures` with `withTimeout`, in the coroutine scope of the
composition. Outside a Compose test rule that scope's dispatcher has no
virtual time, so the wait runs on a background thread on the wall clock:
advancing the Robolectric clock by 600 ms never fires a long press (0 of 20
runs), and a real 400 ms sleep fires a double-tap wait.

Under `createAndroidComposeRule` (v1 or v2) the composition runs on the rule's
test dispatcher, and the waits run on `mainClock`. A long press then fires at
exactly the timeout, in 20 of 20 runs, also for a `ComposeView` that the
activity creates itself. The clock that a touch step advances must therefore
move both clocks:

```kotlin
val advance = { ms: Long ->
  shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
  rule.mainClock.advanceTimeBy(ms, ignoreFrameDuration = true)
}
val idleAtCurrentTime = {
  shadowOf(Looper.getMainLooper()).idleFor(Duration.ZERO)
  rule.mainClock.advanceTimeBy(0, ignoreFrameDuration = true)
}
val idle = rule::waitForIdle
```

The executor never calls `waitForIdle`, so during a touch `mainClock` moves
only by `advance` and `idleAtCurrentTime`, and a wait cannot fire during a hold
or a held settle; the screen is settled after the step with `idle`, as after a
user's wait. The clock is an explicit input of a trace run, `TraceClock`
(`advance`, `idleAtCurrentTime`, `drivesComposeTimers`, `deliverWindowFocus`),
and `drivesComposeTimers` says whether `advance` moves the Compose clock too.

Without it, the outcome of a touch on Compose may depend on a timer that never
fires or fires at a wall-clock time: a `LongClick` on a Compose target, and any
step after a single tap on a `combinedClickable` with `onDoubleClick`, whose
click waits for a second tap. Whether a node waits for a double tap cannot be
told through public API, so the rule is simple: **when the clock does not drive
Compose gesture timers, every touch step (`Click`, `LongClick`, `Toggle`,
`Swipe`, `Drag`) on a screen with Compose content is `UNVERIFIED`**, with the
reason "Compose gesture timers run on the wall clock". The touch is still sent.
A screen has Compose content when the capture traversal finds a visible Compose
node in any of its windows, that is, a host that `LayoutNodeBridge.root` finds;
no class name is read.

## Separate gestures

Each touch step of a trace (`Click`, `LongClick`, `Toggle`, `Swipe`, `Drag`) is
a gesture of its own, as two taps of a user are. The settle after a step can
move the clock by only a few 16 ms frames, and a tap sends `ACTION_DOWN` and
`ACTION_UP` at the same time, so without a pause two touch steps in a row land
within the double-tap window, and both toolkits read them as a double tap: a
View `GestureDetector` calls `onDoubleTap`, a Compose `combinedClickable`
calls `onDoubleClick`, and a Compose text field (`TextFieldSelectionState`)
takes a second tap on an empty field as a double tap at a blank spot and shows
its text toolbar, while a single tap sets the toolbar to none. The executor
therefore moves the clock, before every touch step, by what remains of
`ViewConfiguration.getDoubleTapTimeout()` (300 ms) since the last touch step
ended (`TraceClock.lastTouchEndMs`): nothing after a settle at least that long,
so the clock moves no more than the steps need (an app timer, such as a
snackbar's timeout, keeps the time it had). It moves through the trace's clock,
so that Robolectric's clock and the Compose clock both move and what is due in
that time runs on both screens (`TouchSpacingTest`,
`consecutiveClicksOnAView_areTwoTaps_notADoubleTap` and
`consecutiveClicksOnCompose_areTwoClicks_notADoubleClick`). Text and IME steps
and Back are not touches and are not delayed. A trace that needs a double tap
would need an action of its own.

## Gesture shape

A swipe or drag (`TouchSimulator.performGesture`) sends:

1.  `DOWN` at the start point;
2.  one frame (16 ms) later, one `MOVE` along the gesture's direction,
    `ViewConfiguration.getScaledTouchSlop() + 1` px from the start (33 px at
    xhdpi under Robolectric), the smallest whole move past the touch slop;
3.  the moves of the interpolation, one a frame, unchanged: point `k` of 12
    (20 for a fling) at `k / 12` of the way, without the points that the move
    past the slop already reached (none for a scroll; one or two for a row
    swipe or a short drag);
4.  for a held gesture 14 still frames and `UP`, for a fling `UP` at the last
    move ([Decision](#decision), item 7).

A gesture no longer than the slop plus one pixel has no move past the slop.
Taps and long presses do not move and are unchanged.

**Why.** Both toolkits start a drag only once the finger has moved past the
touch slop, and both read the same value: Compose's
`ViewConfiguration.touchSlop` is
`android.view.ViewConfiguration.getScaledTouchSlop()`
(`AndroidViewConfiguration`, Compose UI 1.11), the slop of a `PointerType.Touch`
pointer (`pointerSlop`). What happens to the move that crosses the slop differs:

*   A View container that gets `DOWN` itself drops exactly the slop:
    `ScrollView.onTouchEvent` subtracts it from the first move past it
    (AOSP android-34 `ScrollView.java` L809-L819, `deltaY -= mTouchSlop`);
    `AbsListView` (`ListView`, `GridView`) does the same in
    `startScrollIfNeeded` (`mMotionCorrection`, L3632-L3641).
*   A View container whose child takes `DOWN` (a clickable row) starts its drag
    in `onInterceptTouchEvent` and drops the **whole** move that crossed the
    slop: `ScrollView.java` L666-L670 (`if (yDiff > mTouchSlop ...) {
    mIsBeingDragged = true; mLastMotionY = y;`); `RecyclerView` 1.4.0 and
    `NestedScrollView` set `mLastTouchY = y` / `mLastMotionY = y` the same way.
*   Compose's `scrollable` and `draggable` drop exactly the slop and pass the
    rest of that move on (`awaitTouchSlopOrCancellation`, the over-slop).

A real finger starts at rest and speeds up, so the first move that a toolkit
sees past the slop lands a few pixels past it, and the three behave almost
alike. The simulator used to move at a constant speed from `DOWN`, so its first
move jumped a whole step: 75 px on `phone_compact`, 112 px on `phone_tall` for
a scroll. An intercepting View container then scrolled by the travel less that
whole step, while Compose scrolled by the travel less the slop: 43 / 80 px
less, measured on one swipe up over a `ScrollView` with clickable rows against
a `verticalScroll` `Column` (821 against 864 px, 1232 against 1312 px), enough
for a row at the edge of the screen to show on one side only. With the move
past the slop the intercepting `ScrollView` scrolls 863 / 1311 px and Compose
864 / 1312 px: one pixel apart (`TraceScrollDistanceEndToEndTest`; the
event shape is in `TouchSimulatorTest`).

**Fling release.** The velocity trackers read the last 100 ms of a fling
(Android's `VelocityTracker`, Compose's `VelocityTracker`), and those frames
are the interpolation's, at its constant speed, so the release velocity is the
same as without the move past the slop. A row swipe sweeps at least half the
window, so the move past the slop passes at most one point of the
interpolation, and a fling still sends at least 20 events, enough to overwrite
Robolectric's velocity ring buffer. Row swipes keep the move past the slop
too: a `ViewPager2` (a `RecyclerView`) intercepts a page swipe as above, and
one gesture shape keeps every gesture alike.

**What remains.** A real finger's first move past the slop lands a few
pixels past it, not exactly one, and an intercepting View container drops
those few pixels while Compose does not. This genuine difference, a few pixels
of scroll on a device, is not modeled
([limitation: Touch slop and fling velocity][touch-slop]).
The gesture holds the finger down for at most 432 ms (1 + 12 + 14 frames),
less than the long-press timeout.

## Finger touches

Every event that the oracle synthesizes is one finger on the touch screen, as a
device sends it: pointer 0 with tool type `TOOL_TYPE_FINGER`, from source
`SOURCE_TOUCHSCREEN` (`TouchSimulator.fingerEvent`), for taps, long presses,
held and flung gestures, and `ACTION_OUTSIDE`, on both toolkits. The short
`MotionEvent.obtain(downTime, eventTime, action, x, y, metaState)` that the
simulator used before leaves the tool type `TOOL_TYPE_UNKNOWN` and the source
`SOURCE_CLASS_POINTER`, which is no device's touch, and both toolkits branch on
these values:

*   Compose reads the tool type as the pointer type. A Material 3 `TooltipBox`
    shows its tooltip on a long press of a `PointerType.Touch` or `Stylus`
    pointer only; with `Unknown` the long press showed nothing, and its release
    clicked the control inside, while a View with `setTooltipText` showed its
    tooltip and did not click. Compose also grows the minimum touch target
    (48 dp) around a small clickable for touch pointers only, which the
    affordance capture already assumes
    ([affordance_capture.md](affordance_capture.md)).
*   A View marks a finger as down (`PFLAG3_FINGER_DOWN`) only for
    `SOURCE_TOUCHSCREEN`, and places a long-press tooltip as for a touch (above
    the finger) only then.

`TouchSimulatorTest` checks the tool type and source that a View and the pointer
type that Compose see for every kind of touch; `TraceTooltipEndToEndTest` checks
that a long press shows the tooltip of a `TooltipBox` as of a View tooltip
(MATCHED) and that a migrated control without a tooltip is UNMATCHED. Pressure
and size stay `1`, as before; one pointer is enough, since no trace action
uses more than one finger.

## Window placement

By default, Robolectric ignores the gravity of a window and places it at the `x`
and `y` of its layout parameters: a dialog that asks to be centered is drawn at
its wrap size at the top left of the screen, while a device centers it. The size
of that rectangle differs by toolkit (760 x 272 px for an `AlertDialog`, 400 x
240 for a Compose `Dialog`, 560 x 280 for an M3 `AlertDialog`), and an inline
scrim has no window at all, so a point behind a dialog hits the dialog on one
side and the content behind it on the other. That gave the false report and the
missed mutant of the dialog rows.

With the system property `robolectric.windowManager.useRequestedSize=true`,
Robolectric gives a window its measured size and applies its gravity, as a
device does. It changes only floating windows that are not full screen: the
activity window, popups placed by `x` and `y`, bottom sheets, and full-width
dialogs keep their frames. Both toolkits are affected the same way, since a
Compose `Dialog` is a platform dialog window. The property is read on every
relayout, so a test can set it in `jvm_flags` or before it shows a window.

The oracle requires the property. The capture records it in the capture
conditions (`CaptureConditions.windowsAtRequestedSize`, the screen check
`window placement`), so that captures made with different placement are never
compared. When the property is not set, a touch whose target has a touchable
floating window above it, one that does not fill the display and whose gravity
does not put it at its `x` and `y` (a centered dialog, but not a popup placed
at the top left of its position), is `UNVERIFIED`: that window has no known
device position, so the point may fall inside it on a device and outside it
here, or the other way around. A target inside such a window itself is not
affected, since its point is taken from the window's own frame.

## Window focus

On a device, the window manager gives the window focus to the top window that
can take it: one without `FLAG_NOT_FOCUSABLE` in its
`WindowManager.LayoutParams`. A dialog, a bottom sheet, a `PopupMenu`, or a
focusable `PopupWindow` or Compose `Popup` takes it from the window below once
it is drawn, and gives it back when it goes away. The window that loses it calls
`onWindowFocusChanged(false)` on its Views, and a View that is pressed gives up
the press there: it clears its pressed state and removes its pending tap and
long-press callbacks. The finger stays with the window that got `DOWN`, so the
`UP` reaches the View, which then clicks nothing.

That decides what a long press does when its listener opens such a window and
returns `false`, which says that the long click was not consumed. On an API 34
emulator, list rows of an open-source app whose long-click listeners open a
bottom sheet or a `PopupMenu` and return `false`, held for 1 s, never ran their
click listeners (4 rows, 5 runs each), and the focused window during the hold
was always the sheet or the popup. Robolectric gives the focus to an activity's
window when the activity starts and never moves it, so a dialog never takes it
and the release clicked: the oracle reported a click that no device makes.

The oracle therefore moves the focus itself (`WindowFocus`): after every
advance and idle of a touch step and of every settle, it takes the focus from
every window that has it and should not, then gives it to the top window that
can take it, through `TraceClock.deliverWindowFocus`. Under Robolectric that is
the real `ViewRootImpl.windowFocusChanged` (`ShadowViewRootImpl`
`.callWindowFocusChanged`, the call Robolectric uses when an activity starts),
so `View.hasWindowFocus`, `ViewTreeObserver` listeners, and Compose's
`LocalWindowInfo.isWindowFocused` all see the change. A window that already has
the state it should have, from Robolectric or from the oracle, gets nothing. On
a device `deliverWindowFocus` is `null`, and the window manager does it. Flags
decide which windows can take the focus; no class name is read.

The focus change runs in the frame after the window is shown, since the new
window's first layout holds back the focus message until then. A device takes
a few frames more: it gives the focus once the window has drawn. A `LongClick`
therefore holds the finger 240 ms past the timeout and its frame, as a user who
lifts the finger once the long press has shown its result; with the release one
frame after the timeout, the release came before the focus change in the
end-to-end test, and the row clicked.

On a device the app's work off the main thread goes on while the finger is
down. A long press whose menu waits for a load on a background thread (a
database query) shows the menu, which takes the focus, before the finger lifts.
So every frame of a held finger (a long click's hold, and the frames of a swipe
or drag) runs the seam's `awaitIdle` before the clock moves, as every idle of a
settle does; with the load finished only after the release, the View row
clicked as well (`TraceWindowFocusEndToEndTest`, a popup menu after a
background load).

Compose does not end a press when its window loses the focus
(`AndroidComposeView.onWindowFocusChanged` only updates `WindowInfo`), and
`combinedClickable` and `detectTapGestures` never click after a long press, so
an idiomatic Compose row opens the same window and nothing else, with or without
the focus change (`TraceWindowFocusEndToEndTest`, `ActionExecutorTest`).

The text steps (`SetText` and `PerformImeAction`) follow the same focus. An
input method types only into the window with the focus, so a text step acts only
on a field in that window, the top window that can take the focus. A field
behind a focusable window, or in a window that cannot take the focus (a
`PopupWindow` or Compose `Popup` that is not focusable), gets nothing, and the
step is `UNVERIFIED`.

## Links inside a text

A `UiTarget(text = ...)` matches a whole drawn text, and the touch goes to its
center. A link that is only part of the text is hit only when it covers the
center: in the experiment, 2 of 6 links. `UiTarget.link` names the characters
of a link inside the matched text; the touch goes to those characters:

*   **View**: from the `TextView`'s `Layout`, the first line of the range: `x`
    in the middle of the selection path of its characters on that line, `y` in
    the middle of the line, plus the total padding and minus the scroll, as
    `LinkMovementMethod` hit-tests.
*   **Compose**: the drawn `TextLayoutResult` of the node (from
    `SemanticsActions.GetTextLayoutResult`, as the text capture places it), the
    middle of `getPathForRange` of the first line of the range, at the node's
    `positionInWindow`.

The range is found in the drawn text, where the capture's trimmed text begins.
A point outside the target's visible bounds, or characters that the layout does
not have, leave the target unresolved.

That point hit the link in 6 of 6 cases. On the legacy screen the characters
must be a link (one `ClickableSpan` or `LinkAnnotation` covers them all,
reported as `ActionExecutionResult.linkIsLink`), or the trace has an error. On
the migrated screen the touch goes to the same characters whether they are a
link or not, so a migration that drops the link does nothing where the legacy
app acts, and the step's side effects differ.

`link` is a separate field rather than a substring meaning of `text`: every
target is resolved by an exact match of `text`, and a substring match would
make many targets match more than one node.

## Unresolved targets

*   A target that does not resolve on the legacy screen, or resolves to more
    than one node there, means that the trace is wrong. The rest of the trace
    is not executed, and the report carries a warning instead of a verdict.
    Among several matches, a target names the one that a finger can touch, or,
    for a click or a long click, the one that takes that action, when exactly
    one does ([Diff: Interaction traces](diff.md#interaction-traces)).
*   A target that resolves on the legacy screen but is not found on the
    migrated screen makes the step `UNMATCHED`, reported as an unresolved UI
    action, and the rest of the trace is not compared. One that matches
    several migrated nodes makes the step `UNVERIFIED`; the migrated app does
    not run it, so the rest of the trace is compared report-only
    ([Diff: Interaction traces](diff.md#interaction-traces)).
*   A scroll whose content is shown and does not scroll (it fits, as on a
    taller display profile) is not applicable: nothing is sent, and the step
    matches only a step that does not apply on the other side either
    ([Diff: Interaction traces](diff.md#interaction-traces)).

## Limitations

*   The point of a target is its center. A target whose center is covered by
    another node of the same window gets the touch that a device would give at
    that point, which may not be the target: the trace should then name the
    covering node.
*   Long press and double tap on Compose need the combined clock above.
*   The window focus moves one frame after a window is shown, sooner than on a
    device, and windows of other processes (the soft keyboard, a system
    dialog) never take it.
*   Window placement needs `useRequestedSize`.
*   A drag holds the finger down for less than the long-press timeout. A
    longer hold long-presses on both toolkits, on Compose only under the
    combined clock.
*   Each gesture has one shape and amplitude, and no gesture tests the touch
    slop or another fling velocity
    ([limitation: A fixed set of gestures][fixed-gestures],
    [Touch slop and fling velocity][touch-slop]).

[fixed-gestures]: limitation.md#a-fixed-set-of-gestures-each-with-one-amplitude
[gesture-probes]: trace_explorer.md#gesture-probes
[touch-slop]: limitation.md#touch-slop-and-fling-velocity
