# Screenshots

The capture can take a screenshot of every settled screen of every trace, and
`equivalence_matcher --html` shows the screenshots of the legacy and the
migrated capture side by side. Screenshots are for developers reviewing a diff.
The diff reads none of them, and no verdict depends on them
([overview.md](../overview.md#verification-scope)).

## Turning them on

Screenshots are off by default, since they take space: one PNG for the initial
screen of each trace and one for each settled step, under each display profile.

*   **System property.** `-Dui_verification.screenshots=true`
    (`VerifierCaptureTest.SCREENSHOTS_PROPERTY`), read by
    `VerifierCaptureTest.defaultExtras()`. In a Bazel `android_local_test`, put
    it in the target's `jvm_flags`; `bazel test --jvmopt` does not reach the
    Robolectric JVM.
*   **Code.** `VerifierCapture(rule).capture(seam, dir, extras =
    CaptureExtras(screenshots = true))`, or override `extras()` in a
    `VerifierCaptureTest`.

Turning screenshots on changes nothing else in the capture: `traces.json` gets
the paths of the screenshots and is otherwise the same.

To see them, run `equivalence_matcher --html <file>`, or the diff test with
`-Dui_verification.html_file=<file>` (`VerifierDiffTest.HTML_FILE_PROPERTY`):
both write the same page. Both options can also be set in the configuration
file ([Configuration](config.md#run-options)).

## What is taken, and when

*   **The initial screen of each trace.** The screen on which the trace's steps
    run, after it settled, before step 0: `TraceCapture.initialScreenshot`.
*   **Every settled step.** Right after the step's settled capture, with nothing
    run in between: `StepCapture.screenshot`.
*   **Sampled frames.** When frame sampling is enabled
    ([Motion in regression checks](regression_motion.md)), screenshots are also
    taken for sampled opening, settling, and gesture frames.
*   **Nothing else.** A step that did not settle, did not run, or threw gets no
    screenshot. Neither do held moments of a gesture, the screen as it opens
    (`screen.json`), explorations, the second replay of an explore capture, or
    suggested-trace checks.

A screenshot is taken only after `ScreenSettle` returned `true`. The settle
draws every window until nothing asks for a layout or a draw, so the draw of the
screenshot finds nothing pending and changes nothing. Taken before settling, a
screenshot would start the animations that Compose starts while it measures
(`animateContentSize`, `animateItem`) with its own draw, and show their first
frame: the screen before the action ([Capture timing][why-settle-draws]).
`ScreenshotsTest.screenshotOfASettledScreenLeavesNothingPending` checks that a
screenshot leaves the screen settled.

## How it is drawn

`Screenshots.render` draws every window of the screen (`ScreenWindows`), lowest
first, into one bitmap of the display's size, each at the window's screen
position. A dialog, a bottom sheet, or a popup is therefore on the screenshot
where the capture placed it (with
`-Drobolectric.windowManager.useRequestedSize=true`, as on a device). Before a
window that dims what is behind it (`FLAG_DIM_BEHIND`), the screen drawn so far
is darkened by its `dimAmount`, as the window manager does. The framework's text
toolbar is drawn too: a screenshot shows what the user sees, while the state
capture leaves the toolbar out.

The windows are drawn in software with Robolectric's native graphics, which the
capture requires anyway. Not drawn: what only the RenderThread draws on a device
(elevation shadows, the hardware ripple), the status and navigation bars, and
the soft keyboard.

## Where they go

```
<capture dir>/<profile>/screenshots/<trace>/initial.png
<capture dir>/<profile>/screenshots/<trace>/<step index>.png
<capture dir>/<profile>/screenshots/<trace>/<step index>_f<NN>.png   (frames, when sampled)
<capture dir>/<profile>/screenshots/<trace>/<step index>_g<NN>.png   (gesture frames, when sampled)
<capture dir>/<profile>/screenshots/<trace>/initial_f<NN>.png        (frames of the opening)
```

`<trace>` is the trace name with every character other than ASCII letters,
digits, `.`, `-`, and `_` replaced by `_`, followed by `_` and eight hex digits
of a hash of the name when that replacement changed it: two traces whose names
differ only in such characters get different directories, the same in every
shard and in any order. The path is recorded in `traces.json` relative to the
profile directory, and the report reads that path. An unsharded capture deletes
the `screenshots/` directory an earlier capture left; the shards of one capture
write into the same directory, and each trace's directory is cleared before
its first screenshot. The screenshots of frames that a step does not keep
(those after its screen stopped moving) are removed again.

## The side-by-side page

```
equivalence_matcher --reference <dir> --candidate <dir> --html <file>
```

The page has one section per display profile. The traces of a suite share their
first steps (`swipe item1, long click item2` and `swipe item1, click item2` both
start with `swipe item1`), so the page shows each distinct prefix of actions
once, as a tree. The root is the initial screen, each node is the screen after
one more action, and an arrow leads from a node to each action that follows it
in some trace. Siblings are listed one below the other.

Each node shows:

*   the legacy screenshot on the left and the migrated one on the right, or why
    a side has no screenshot (not taken, did not settle, did not run, threw);
*   the verdicts of its step (behavior, component, style), as the diff decided
    them;
*   the checks of the step that did not match;
*   the full diff of its settled screens, on demand;
*   the traces that end at it.

A node is the step of the first trace, in suite order, that reaches it. The
other traces that pass through it ran the same actions from the same screen.
The images are linked by their path relative to the page, so the page and the
two capture directories can be moved together.

## Not done

*   Boxes over the screenshots for the nodes that a finding names (for example,
    matched, missing, unexpected, and style-mismatched nodes in four colors).

[why-settle-draws]: capture_timing.md#why-settle-draws
