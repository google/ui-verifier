# Capture backends: Robolectric and devices

How the oracle could capture on an emulator or a device as well as under
Robolectric, chosen by configuration. Nothing on this page is implemented; it
records the agreed design.

Status: proposal (2026-10-26). Motivation: some behavior differs under
Robolectric from a device (RenderThread animations, the window manager, the
IME, focus on API 34 in the Bazel build; [limitation.md](limitation.md),
[TODO.md](TODO.md)). A second backend would let a team check, on demand, that a
Robolectric result holds on a device, and would measure where the two differ.

## Recommendation

Keep Robolectric as the default backend and add a device backend as an
opt-in second mode, not a replacement:

*   **Robolectric (default):** presubmit and every agent loop. Deterministic
    (virtual clock; a rerun gives zero findings), fast (about a minute per
    screen with three profiles), no device.
*   **Device (opt-in):** periodic or pre-release runs of the same seams on an
    emulator, to find where a Robolectric capture differs from a device — in
    particular real `InputMethodManager` / `adjustResize` focus-loss cycles
    when tapping Compose text fields (`OutlinedTextField`) inside a
    `ViewPager2` or `BottomSheetDialogFragment`
    ([limitation.md](limitation.md#soft-keyboard-ime-and-focus-handoff-inside-viewpager2-and-bottomsheet)).
    Its findings are a fidelity report first; they decide only after the
    differences between the backends are measured.

The determinism that the virtual clock gives is the oracle's main advantage
over screenshot and instrumentation tests; a device backend gives it up. The
device backend is therefore for fidelity, not for gating every change.

## What depends on Robolectric today

Only four source files import `org.robolectric` directly (`VerifierCapture`,
`VerifierSeam`, `GlideIdling`, `TouchModeShadowViewRootImpl`), out of all
production sources. The capture of Views and Compose semantics, the diff, trace
synthesis, and the reports use Android APIs only. The clock is already injected
(`TraceClock`: `advance`, `idleAtCurrentTime`, `drivesComposeTimers`,
`deliverWindowFocus`).

The implicit dependencies are larger than the imports:

| Concern | Robolectric backend | Device backend |
| :-- | :-- | :-- |
| Clock | Virtual: `ShadowLooper.idleFor` with the compose rule's `mainClock`; `ShadowChoreographer` paused ([capture_timing.md](capture_timing.md)) | Real time; animator duration scale 0, Espresso idling resources, Compose `mainClock` only for Compose content |
| Settle | Draws every window each frame until nothing changes (`ScreenSettle`) | `waitForIdle` plus a stable-screenshot check through `UiAutomation` |
| Touch | `MotionEvent`s dispatched to the window that a device would pick ([touch_dispatch.md](touch_dispatch.md)) | `UiAutomation.injectInputEvent` with the same event streams |
| Windows, focus | `ShadowWindowManager`, `ShadowViewRootImpl` (window focus delivered by the clock) | The real window manager |
| Side effects | `ShadowApplication` started intents, `ShadowToast`, results | Espresso-Intents (`intending`/`intended`), toast and result hooks |
| Display profiles | `RuntimeEnvironment.setQualifiers` and font scale | One emulator configuration (AVD or `wm size`/`density`/font scale) per profile |
| Network | `RefusingProxy` | Emulator network policy or a test proxy |
| Images | Robolectric native graphics bitmaps | Real rendering; fingerprints compared only within a backend |

## Structure

1.  **Extract a `CaptureBackend` interface** without changing behavior: clock
    and settle, touch injection, window enumeration and focus, side-effect
    source, profile setup, and network policy. The Robolectric implementation
    is today's code moved behind it. All unit tests stay green.
2.  **Instrumentation backend prototype** in an androidTest source set and an
    `android_instrumentation_test` target, running the same `VerifierSeam`.
    Seams that call Robolectric shadows directly (for example
    `ShadowContentResolver.registerInputStreamSupplier`) need a backend-neutral
    seed hook or a device-side equivalent.
3.  **Configuration:** `ui_verification.backend=robolectric|device` (default
    `robolectric`); the capture files record the backend, and the diff refuses
    to compare captures of different backends unless asked to
    (`--cross-backend`, report-only).
4.  **Fidelity measurement:** run the same seams on both backends for the
    benchmark tasks and the demo screens, and classify every
    difference (Robolectric gap, device nondeterminism, oracle bug). Publish
    the table in [limitation.md](limitation.md).

## Costs and risks

*   Capture time grows by several times (emulator boot, real-time waits).
*   Device runs are not deterministic: timed transients, held screens, and frame
    sampling ([regression_motion.md](regression_motion.md)) cannot decide there.
*   Image fingerprints differ between backends; they are compared only within
    one backend.

## Post-settle IME focus-retention smoke check

On a real device or emulator, tapping a Compose text field
(`OutlinedTextField` / `BasicTextField`) inside a `ViewPager2` or
`BottomSheetDialogFragment` can trigger an `InputMethodManager` /
`adjustResize` relayout cycle that immediately clears focus and dismisses the
soft keyboard ([limitation.md](limitation.md#soft-keyboard-ime-and-focus-handoff-inside-viewpager2-and-bottomsheet)).
Robolectric does not run a real IME service and therefore cannot reproduce the
dismissal cycle on its own.

The oracle defines a backend-neutral contract for this probe that works
identically on a device backend and under Robolectric when simulated
`WindowInsets` are attached:

1.  **Trigger:** any resolved `UiAction.Click` or `UiAction.SetText` whose
    resolved target is an editable field (`ActionExecutionResult.targetEditable`).
2.  **Post-settle wait (device backend):** after the action completes and the
    screen settles, wait 300–500 ms of real time so any `adjustResize` relayout
    and focus handoff between `ViewPager2` / `BottomSheetDialogFragment` and
    `AndroidComposeView` finishes before sampling.
3.  **Observed signals:**
    *   **Focus retention (`isFocused`):** captured automatically on the settled
        screen as `AffordanceAspect.focused` and compared by
        `AffordanceDiff.FOCUSED` (editable fields are paired with each other
        first in `AffordanceDiff.pairActionable`).
    *   **IME visibility (`StepCapture.imeVisible`):** read on API 30+ via
        `rootWindowInsets.isVisible(WindowInsets.Type.ime())` on the top
        focusable window (falling back to the root view). Enabled automatically
        on real devices and emulators (`Build.FINGERPRINT != "robolectric"`)
        and omitted (`null`) by default under Robolectric (where no real IME
        service runs and synthetic `rootWindowInsets` always report `false`),
        keeping existing Robolectric captures byte-identical; Robolectric tests
        that attach simulated `WindowInsets` opt in with
        `CaptureExtras(imeVisibility = true)`.
4.  **Diagnostic (`TraceDiff.IME_VISIBLE`):** when both legacy and migrated
    steps record a non-null `imeVisible` and they differ (for example `true ->
    false` when legacy keeps the keyboard open and migrated dismisses it),
    `TraceDiff` emits a report-only check (`ime visible`) in
    `StepDiffReport.reportOnlyChecks`, surfacing the signal in the report
    without causing flaky cross-process IME animation or View/Compose `SetText`
    focus-asymmetry false alarms.

## Environment toggles and crash verification

In addition to IME focus retention, a device/emulator smoke run should exercise
runtime configuration changes and verify that no uncaught crash occurred:

*   **Dark mode toggle:** switch between day and night (`adb shell cmd uimode
    night yes` / `no`) and verify the screen survives configuration recreation
    without losing state or painting opaque backgrounds over the host surface.
*   **Font-scale toggle:** switch between default (`1.0`) and large (`2.0`)
    accessibility font scale (`adb shell settings put system font_scale 2.0`,
    restored to `1.0` in cleanup) to confirm no text clipping or overlapping
    controls on real font rendering.
*   **Rotation toggle:** disable accelerometer rotation (`settings put system
    accelerometer_rotation 0`), toggle portrait (`user_rotation 0`) and
    landscape (`user_rotation 1`), and restore `accelerometer_rotation 1` in
    cleanup to verify state preservation across configuration changes.
*   **Crash log check (`logcat -b crash`):** clear the crash buffer before the
    smoke run (`adb -s "$SERIAL" logcat -b crash -c`) and inspect
    `adb -s "$SERIAL" logcat -b crash -d` afterwards; any `FATAL EXCEPTION` or
    `Fatal signal` (native crash) fails the smoke check.

## TODO entries

Tracked in [TODO.md](TODO.md), "When the oracle is used beyond migrations".
