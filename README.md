# UI Verification Oracle

**Motivation 1 (Regression testing)**: Code generation is getting cheap—developers
will increasingly use coding agents to generate lots of UI code without checking
every detail. How do we guarantee those changes don't silently break existing UI
business logic? We need a deterministic equivalence check to catch regressions.

**Motivation 2 (UI modernization)**: UI code modernization is an important task
for app quality. With LLM coding agents, the Android View to Jetpack Compose
migration itself is getting cheap, but the bottleneck is verifying equivalence
between the original screen and the migrated one. How do we guarantee that the
migrated screen does not silently break existing UI business logic?

**What it is**: A deterministic, JVM-based system (no emulator, $0 tokens) that
checks equivalence between two UI screens by traversing rendered UI layout trees
and accessibility nodes rather than comparing pixels, across four channels:

1.  Multi-step UI interactions & business-logic side effects
2.  UI component structure
3.  TalkBack accessibility
4.  Visual style

Motion and animation are an optional, experimental channel.

**Implementation-independent aspect decomposition**: The same UI screen can be
implemented in View or Compose in many different ways—with different nested
container layouts and non-isomorphic UI widget trees. Rather than comparing raw
tree nodes, UI Verifier flattens the visible components by decomposing each UI
node into framework-neutral *aspects* (such as texts, input hints, image
fingerprints, interactive affordances/states, and TalkBack focus stops) and
matching them one-to-one within each aspect kind:

*   **One View → multiple Compose elements**: A single View `TextView` with
    `drawableStart` (or a `CheckBox` with built-in label text) is typically
    written in Compose as a `Row` containing a separate `Icon` (or `Checkbox`)
    and `Text`. UI Verifier decomposes both into the same flat aspects—one text
    aspect and one image (or toggle) aspect plus its interactive affordance—so
    they match one-to-one.
*   **One Compose API → multiple Views**: A single Compose
    `OutlinedTextField(label = ..., supportingText = ...)` corresponds in View
    to a nested `TextInputLayout`, an inner `TextInputEditText`, and helper
    `TextView`s. UI Verifier decomposes both into the same editable text/hint
    aspect and supporting text aspect regardless of how many wrapper Views or
    internal nodes exist.
*   **Different container layouts**: Replacing a `ConstraintLayout`,
    `RelativeLayout`, or nested `LinearLayout`s with Compose `Box`, `Column`,
    and `Row` (or splitting and inlining composables during a refactor) changes
    the container hierarchy without changing what the user sees. Because
    invisible layout containers do not emit aspects, different nesting never
    causes spurious differences.

Because UI Verifier checks equivalence based on what the user perceives and
interacts with rather than how the widget tree is structured, we observed zero
false inequivalence alarms from structural or layout differences across our
evaluation of 12 open-source Android apps (Wikipedia, Thunderbird, DuckDuckGo,
NewsBlur, Trail-Sense, Wikimedia Commons, OpenTracks, Home Assistant,
EasyWatermark, LibChecker, ImageToolbox, and KashCal)—including 17
LLM-migrated View-to-Compose screens in our migration benchmark and 1,710
unchanged commit-screen pairs (with 30 Compose refactors) across 20 screens in
500 real commits.

**Use cases** (for teams & coding agents):

1.  Fast presubmit regression testing across day-to-day commits
2.  Post-migration verification (legacy Android View → Jetpack Compose)

This is not an officially supported Google product. Issues and contributions
are handled on a best-effort basis.

## How it works

1.  The oracle captures a settled screen of Views, Compose, or both into a
    toolkit-independent description of what is drawn
    ([Glossary](docs/glossary.md)).
2.  It pairs the elements of the two captures and compares them aspect by
    aspect, within tolerances that come from measurements rather than guesses
    ([Diff](docs/diff.md), [Configuration](docs/config.md)).
3.  Interaction steps are real `MotionEvent`s delivered as on a device
    ([Touch dispatch](docs/touch_dispatch.md)), and every capture waits for the
    screen to settle ([Capture timing](docs/capture_timing.md)).

What the oracle cannot observe, and why, is in
[Limitations](docs/limitation.md).

## Building and testing

Requirements: Gradle 9.6 or later, JDK 17 to 21, and the Android SDK with
platform `android-37.2` in `ANDROID_HOME` or `local.properties`
([Gradle build](docs/gradle.md)).

```shell
gradle check                    # run all JVM, Robolectric, and lint checks
gradle publishToMavenLocal      # publish com.google.uiverification:* to ~/.m2
gradle :core:equivalenceMatcher --args="--reference <dir> --candidate <dir>"
gradle :seamlint:seamLint --args="--seam <file> --reference <dir>"
```

See [Test kit](docs/test_kit.md) for wiring `VerifierSeam`,
`VerifierCaptureTest`, and `VerifierDiffTest` into an Android project.

## Using it in a coding-agent loop

The oracle is deterministic: it runs on Robolectric's virtual clock, so the
same code gives the same captures and the same report every time. A finding is
therefore caused by the change, never by timing, and an agent can rerun the
check after every edit.

1.  **Before the agent starts**, write the seam of the screen once: how to open
    it in a fixed state and which app state to record
    ([Test kit](docs/test_kit.md)). The same seam must work, unchanged, on the
    reference code and on the changed code.
2.  **Capture the reference once**: the legacy View screen for a migration, or
    the base commit for a regression check (`VerifierCaptureTest`). Keep these
    captures where the agent cannot change them.
3.  **In each iteration**, the agent changes the code, captures its screen with
    the same test, and compares the two captures (`VerifierDiffTest`, or the
    command-line matcher, which exits with 0 when they match, 1 when they
    differ, 2 when a step could not be verified, and 64 when the arguments or
    files are wrong; [Diff](docs/diff.md#comparing-capture-files)).
4.  **The agent reads the compact summary first.** The report starts with a
    summary that fits in a few thousand characters
    ([Diff: Compact summary](docs/diff.md#compact-summary)). It fixes the
    behavior findings first, then the component findings; style findings do
    not decide the verdict and come last.
5.  **It stops when the verdict is `MATCHED`.** An `UNVERIFIED` verdict means
    that part of the comparison could not run as on a device, and its reason
    says why.

When the result grades the agent, run the comparison outside the agent's
workspace with the grader's own configuration: pass the configuration
explicitly, and reject a change that sets `ui.verifier.*` system properties.
The report records the configuration it used ([Configuration](docs/config.md)).

A ready-to-use agent skill (using progressive disclosure to keep context small)
that walks a coding agent through setup, seams, traces, and both workflows is in
[skills/ui-verifier/SKILL.md](skills/ui-verifier/SKILL.md) (with on-demand
reference docs under `skills/ui-verifier/references/`).

## Maintenance

The project is maintained on a best-effort basis, with these rules:

*   **One build at a time.** Each release is compiled against the oldest
    Compose version it supports and runs on the versions that are binary
    compatible with it ([Gradle](docs/gradle.md#supported-compose-versions)).
    When apps move past them, the minimum is raised and the oracle is built
    again.
*   **Compose internals stay in one place.** Code that depends on how Compose
    works inside is marked `@ComposeInternalsWorkaround`, and the calls into
    Compose internals are all in `LayoutNodeBridge`, so that a Compose update
    breaks the build or the tests instead of failing silently. A Compose update
    reruns the whole test suite on the new version.
*   **Every rule and tolerance is measured.** A comparison rule or tolerance
    comes with the experiment that measured it, recorded in the document of
    that aspect. A change to what is captured or compared updates that
    document, and a fixed false report or missed difference adds a test with
    an equivalent pair and a mutant.
*   **Nondeterminism is a bug.** Two captures of the same code that differ are
    an error of the oracle, not noise to tolerate.

## Documentation

*   [Overview](overview.md): the motivation and the design.
*   [Diff](docs/diff.md): what is compared, and how differences are reported.
*   [Configuration](docs/config.md): tolerances and options.
*   Capture of [text](docs/text_capture.md), [images](docs/image_capture.md),
    [affordances](docs/affordance_capture.md),
    [visibility](docs/visibility_capture.md), and
    [Material components](docs/material_capture.md).
*   [Limitations](docs/limitation.md), [Maintenance](docs/maintenance.md), and
    [Glossary](docs/glossary.md).

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md).

## License

Apache 2.0; see [LICENSE](LICENSE).
